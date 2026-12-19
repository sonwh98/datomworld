use super::{bound, field, keyword, literal, schema, Value};
use std::path::Path;
use std::process::Command;

fn edn_literal(value: Value<'_>) -> String {
    match value {
        Value::Null => "nil".into(),
        Value::Unsigned(n) => n.to_string(),
        Value::Keyword(Some(ns), name) => format!(":{ns}/{name}"),
        Value::Keyword(None, name) => format!(":{name}"),
        other => panic!("unexpected layout literal {other:?}"),
    }
}

fn edn_arg(op: &str, index: usize, arg: &str) -> String {
    match op {
        "record" => {
            if let Some(layout) = arg.strip_prefix('+') {
                return format!("[:inline :{layout}]");
            }
            let (key, layout) = arg.split_once(':').unwrap();
            let (mode, key) = match key.strip_prefix('?') {
                Some(key) => ("optional", key),
                None => ("required", key),
            };
            format!("[:{mode} :{} :{layout}]", field(key))
        }
        "switch" if index == 0 => format!(":{}", field(arg)),
        "switch" | "choice" => {
            let (label, layout) = arg.split_once(':').unwrap();
            let label = if op == "switch" {
                edn_literal(keyword(label))
            } else {
                assert!(!label.contains(['"', '\\']), "invalid choice selector");
                format!("\"{label}\"")
            };
            format!("[{label} :{layout}]")
        }
        "enum" | "literal" => edn_literal(literal(arg).unwrap()),
        "dict" | "vector" | "text" if index < 2 => bound(arg).unwrap().to_string(),
        "dict" | "vector" | "set" | "tuple" | "binding" => format!(":{arg}"),
        _ => panic!("unknown layout operator or argument: {op} {arg}"),
    }
}

#[test]
fn rust_and_portable_layouts_agree() {
    let root = Path::new(env!("CARGO_MANIFEST_DIR")).join("../..");
    let portable = Command::new("clojure")
        .current_dir(root)
        .args([
            "-M",
            "-e",
            "(require 'dao.nao.wgpu.flat-codec)",
            "-e",
            r#"(do (println "BEGIN LAYOUTS")
                 (doseq [row (sort-by (comp name key)
                               @#'dao.nao.wgpu.flat-codec/layouts)]
                   (prn (vec row)))
                 (println "END LAYOUTS"))"#,
        ])
        .output()
        .expect("layout parity requires the Clojure CLI");
    assert!(
        portable.status.success(),
        "portable layout parser failed: {}",
        String::from_utf8_lossy(&portable.stderr)
    );
    let portable = String::from_utf8(portable.stdout).unwrap();
    let (_, portable) = portable
        .split_once("BEGIN LAYOUTS\n")
        .expect("missing layout output");
    let (portable, _) = portable
        .split_once("END LAYOUTS")
        .expect("incomplete layout output");
    let portable: Vec<_> = portable.lines().collect();

    let mut rows: Vec<_> = schema().iter().collect();
    rows.sort_unstable_by_key(|(name, _)| *name);
    assert!(!rows.is_empty(), "missing layout table");
    assert_eq!(rows.len(), portable.len(), "layout row count");
    for ((name, row), portable) in rows.into_iter().zip(portable) {
        let (op, args) = row.split_first().unwrap();
        let mut layout = vec![format!(":{op}")];
        layout.extend(args.iter().enumerate().map(|(i, arg)| edn_arg(op, i, arg)));
        assert_eq!(
            format!("[:{name} [{}]]", layout.join(" ")),
            portable,
            "layout {name}"
        );
        if *op == "binding" {
            assert_eq!(args.len(), schema()["binding-kind"][1..].len());
        }
    }
    assert_eq!(literal("#128"), Ok(Value::Unsigned(128)));
}
