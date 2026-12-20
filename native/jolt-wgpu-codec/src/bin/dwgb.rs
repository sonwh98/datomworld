//! `dwgb`: transcript and throughput tools for the independent reader.
//!
//! No decoder lives here. Both subcommands call the production `decode`:
//!
//! * `dwgb transcript FILE` decodes one flat command batch and prints its
//!   transcript v1, a canonical line form of the decoded records. A refused
//!   batch prints one `refusal <reason>` line. `bench/postgraphics/p3_u6.cljc`
//!   prints the same form from the portable decoder, so the two decoders can
//!   be compared on one batch.
//! * `dwgb bench FILE [--warm N] [--iters N]` times `decode` on one batch and
//!   reports the per-decode distribution and the decode rate.
//!
//! Transcript v1 has one value per line, in UTF-8 with `\n` endings:
//!
//! * `nil`, `bool 0|1`, `num <integer>`, `float <16 hex bits>`,
//!   `str <escaped>`, `kw [<ns>/]<name>`
//! * `seq <n>`, then n `item` blocks
//! * `set <n>`, then n `item` blocks sorted as text
//! * `map <n>`, then n entries in key order, each a key block then its value
//!   block
//!
//! A block is its head line followed by the blocks of its children. The two
//! decoders expose one wire datum differently, so the form compares what they
//! agree on: an integer-valued binary64 field is one integer (the portable
//! decoder returns a long), a u64 pair is a two-element sequence, and a blob,
//! a digest and a text are all the text the portable decoder returns (padded
//! Base64, lowercase hex, the text itself).

use jolt_wgpu_codec::{decode, Refusal, Value};
use std::collections::BTreeMap;
use std::env;
use std::error::Error;
use std::fs;
use std::hint::black_box;
use std::path::Path;
use std::process::ExitCode;
use std::time::Instant;

const BASE64: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
const HEX: &[u8; 16] = b"0123456789abcdef";
const MAX_SAFE_INTEGER: f64 = 9_007_199_254_740_991.0;

fn escape(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    for c in text.chars() {
        match c {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if (c as u32) < 0x20 => out.push_str(&format!("\\u00{:02x}", c as u32)),
            c => out.push(c),
        }
    }
    out
}

/// Padded standard Base64, the text the portable decoder returns for a blob.
fn base64(bytes: &[u8]) -> String {
    let mut out = String::with_capacity(bytes.len().div_ceil(3) * 4);
    for unit in bytes.chunks(3) {
        let second = unit.get(1).copied();
        let third = unit.get(2).copied();
        let triple = (u32::from(unit[0]) << 16)
            | (u32::from(second.unwrap_or(0)) << 8)
            | u32::from(third.unwrap_or(0));
        let digit = |shift: u32| BASE64[(triple >> shift & 63) as usize] as char;
        out.push(digit(18));
        out.push(digit(12));
        out.push(if second.is_some() { digit(6) } else { '=' });
        out.push(if third.is_some() { digit(0) } else { '=' });
    }
    out
}

fn hex(bytes: &[u8]) -> String {
    bytes
        .iter()
        .flat_map(|byte| [HEX[(byte >> 4) as usize], HEX[(byte & 15) as usize]])
        .map(char::from)
        .collect()
}

fn item(value: &Value) -> String {
    format!("item {}", block(value))
}

/// A `map` block over entries that are already in key order.
fn map_block<'a>(entries: impl Iterator<Item = (&'a String, &'a Value<'a>)>) -> String {
    let mut out = String::new();
    let mut count = 0;
    for (key, value) in entries {
        out.push_str("str ");
        out.push_str(&escape(key));
        out.push('\n');
        out.push_str(&block(value));
        count += 1;
    }
    format!("map {count}\n{out}")
}

/// A record's block: its fields by escaped key text, in byte order.
fn record_block(fields: &BTreeMap<String, Value<'_>>) -> String {
    let mut rows: Vec<(&String, &Value)> = fields.iter().collect();
    rows.sort_by_key(|row| escape(row.0));
    map_block(rows.iter().copied())
}

fn block(value: &Value) -> String {
    match value {
        Value::Null => "nil\n".to_owned(),
        Value::Bool(b) => format!("bool {}\n", u8::from(*b)),
        Value::Unsigned(n) => format!("num {n}\n"),
        Value::Signed(n) => format!("num {n}\n"),
        Value::Pair { lo, hi } => format!("seq 2\nitem num {lo}\nitem num {hi}\n"),
        Value::Float(n) if n.fract() == 0.0 && n.abs() <= MAX_SAFE_INTEGER => {
            format!("num {}\n", *n as i64)
        }
        Value::Float(n) => format!("float {:016x}\n", n.to_bits()),
        Value::Text(text) => format!("str {}\n", escape(text)),
        Value::Keyword(Some(ns), name) => format!("kw {}\n", escape(&format!("{ns}/{name}"))),
        Value::Keyword(None, name) => format!("kw {}\n", escape(name)),
        Value::Blob(bytes) => format!("str {}\n", base64(bytes)),
        Value::Digest(digest) => format!("str {}\n", hex(digest.as_slice())),
        Value::Sequence(items) => {
            let mut out = format!("seq {}\n", items.len());
            out.extend(items.iter().map(item));
            out
        }
        Value::Set(items) => {
            let mut blocks: Vec<String> = items.iter().map(item).collect();
            blocks.sort();
            let mut out = format!("set {}\n", blocks.len());
            out.extend(blocks);
            out
        }
        Value::Record(fields) => record_block(fields),
        Value::Dictionary(entries) => {
            let mut rows: Vec<(String, String)> = entries
                .iter()
                .map(|(key, value)| (block(key), block(value)))
                .collect();
            rows.sort();
            let mut out = format!("map {}\n", rows.len());
            for (key, value) in rows {
                out.push_str(&key);
                out.push_str(&value);
            }
            out
        }
    }
}

fn reason(refusal: Refusal) -> &'static str {
    match refusal {
        Refusal::Truncated => "truncated",
        Refusal::BadHeader => "bad-header",
        Refusal::BadVersion => "bad-version",
        Refusal::BadEnum => "bad-enum",
        Refusal::Bounds => "bounds",
        Refusal::Invalid => "invalid",
    }
}

fn transcript(batch: &[u8]) -> Result<String, Refusal> {
    let records = decode(batch)?;
    let mut out = format!("dwgb-transcript 1\ncommands {}\n", records.len());
    for record in &records {
        out.push_str(&record_block(record));
    }
    Ok(out)
}

/// A cheap summary of decoded records, to tell equal decodes apart.
fn shape(records: &[BTreeMap<String, Value<'_>>]) -> usize {
    records.iter().map(BTreeMap::len).sum()
}

fn nearest_rank(sorted: &[u64], percent: u64) -> u64 {
    sorted[((sorted.len() as u128 * percent as u128 - 1) / 100) as usize]
}

fn mean(sorted: &[u64]) -> f64 {
    sorted
        .iter()
        .map::<u128, _>(|n| u128::from(*n))
        .sum::<u128>() as f64
        / sorted.len() as f64
}

fn number(text: Option<&str>, flag: &str) -> Result<usize, Box<dyn Error>> {
    text.ok_or_else(|| format!("{flag} needs a number"))?
        .parse()
        .map_err(|_| format!("{flag} needs a whole number of iterations").into())
}

fn transcript_command(path: &str) -> Result<(), Box<dyn Error>> {
    match transcript(&fs::read(path)?) {
        Ok(text) => print!("{text}"),
        Err(refusal) => println!("refusal {}", reason(refusal)),
    }
    Ok(())
}

fn bench(args: &[String]) -> Result<(), Box<dyn Error>> {
    let mut path = None;
    let mut warm = 200;
    let mut iters = 2000;
    let mut i = 0;
    while i < args.len() {
        match args[i].as_str() {
            "--warm" => {
                warm = number(args.get(i + 1).map(String::as_str), "--warm")?;
                i += 2;
            }
            "--iters" => {
                iters = number(args.get(i + 1).map(String::as_str), "--iters")?;
                i += 2;
            }
            other if path.is_none() => {
                path = Some(other);
                i += 1;
            }
            other => return Err(format!("unexpected argument {other}").into()),
        }
    }
    let path = path.ok_or("bench needs one batch file")?;
    let batch = fs::read(path)?;
    // The library's refusal is data, not an error type; name it if it shows up.
    let decode_all = || decode(&batch).map_err(|refusal| format!("{path}: {refusal:?}"));
    let expected = shape(&decode_all()?);
    for _ in 0..warm {
        black_box(decode_all()?);
    }
    let mut samples = Vec::with_capacity(iters);
    let mut agreeing = 0;
    for _ in 0..iters {
        let start = Instant::now();
        let records = decode(&batch).map_err(|refusal| format!("{path}: {refusal:?}"))?;
        samples.push(start.elapsed().as_nanos() as u64);
        agreeing += usize::from(shape(&records) == expected);
    }
    samples.sort_unstable();
    let rate = |ns: u64| batch.len() as f64 * 1e3 / ns as f64;
    println!("file {}", Path::new(path).display());
    println!(
        "profile {}",
        if cfg!(debug_assertions) {
            "debug"
        } else {
            "release"
        }
    );
    println!("bytes {}", batch.len());
    println!("shape {expected}");
    println!("warm {warm}");
    println!("iterations {iters}");
    println!("agreeing-decodes {agreeing}");
    println!(
        "ns/op p50 {} p95 {} p99 {} min {} max {} mean {:.1}",
        nearest_rank(&samples, 50),
        nearest_rank(&samples, 95),
        nearest_rank(&samples, 99),
        samples[0],
        samples[samples.len() - 1],
        mean(&samples)
    );
    println!(
        "MB/s p50 {:.1} p95 {:.1}",
        rate(nearest_rank(&samples, 50)),
        rate(nearest_rank(&samples, 95))
    );
    Ok(())
}

fn run(args: &[String]) -> Result<(), Box<dyn Error>> {
    match args.split_first() {
        Some((mode, rest)) if mode == "transcript" && rest.len() == 1 => {
            transcript_command(&rest[0])
        }
        Some((mode, rest)) if mode == "bench" => bench(rest),
        _ => Err("usage: dwgb transcript FILE | dwgb bench FILE [--warm N] [--iters N]".into()),
    }
}

fn main() -> ExitCode {
    let args: Vec<String> = env::args().skip(1).collect();
    match run(&args) {
        Ok(()) => ExitCode::SUCCESS,
        Err(error) => {
            eprintln!("dwgb: {error}");
            ExitCode::FAILURE
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    macro_rules! fixture {
        ($name:literal) => {
            include_bytes!(concat!(
                "../../../../test/fixtures/postgraphics/v11/p3-u1/",
                $name,
                ".bin"
            ))
        };
    }

    #[test]
    fn text_forms_are_the_portable_decoder_s() {
        assert_eq!(
            escape("a\"b\\c\nd\re\t\u{1f}"),
            "a\\\"b\\\\c\\nd\\re\\t\\u001f"
        );
        assert_eq!(base64(&[]), "");
        assert_eq!(base64(&[1]), "AQ==");
        assert_eq!(base64(&[1, 2]), "AQI=");
        assert_eq!(base64(&[1, 2, 3, 4]), "AQIDBA==");
        assert_eq!(hex(&[0, 255]), "00ff");
        assert_eq!(block(&Value::Float(26.0)), "num 26\n");
        assert_eq!(block(&Value::Float(-0.5)), "float bfe0000000000000\n");
        assert_eq!(block(&Value::Float(1.0e20)), "float 4415af1d78b58c40\n");
    }

    #[test]
    fn transcripts_the_u1_blob_fixture() {
        assert_eq!(
            transcript(fixture!("empty")).unwrap(),
            "dwgb-transcript 1\ncommands 0\n"
        );
        assert_eq!(
            transcript(fixture!("blob")).unwrap(),
            "dwgb-transcript 1\ncommands 1\n\
             map 11\n\
             str dao.nao.wgpu/action\nkw patch\n\
             str dao.nao.wgpu/data\nstr AQIDBA==\n\
             str dao.nao.wgpu/epoch\nnum 7\n\
             str dao.nao.wgpu/expected-revision\nseq 2\nitem num 1\nitem num 0\n\
             str dao.nao.wgpu/generation\nnum 1\n\
             str dao.nao.wgpu/id\nstr x\n\
             str dao.nao.wgpu/kind\nkw buffer\n\
             str dao.nao.wgpu/next-revision\nseq 2\nitem num 2\nitem num 0\n\
             str dao.nao.wgpu/offset\nseq 2\nitem num 0\nitem num 0\n\
             str dao.nao.wgpu/op\nkw dao.nao.wgpu/resource\n\
             str dao.nao.wgpu/request\nseq 2\nitem num 1\nitem num 0\n"
        );
    }

    #[test]
    fn transcripts_the_u1_mixed_fixture() {
        let mixed = transcript(fixture!("mixed")).unwrap();
        assert!(mixed.starts_with("dwgb-transcript 1\ncommands 7\n"));
        for line in [
            "str dao.nao.wgpu/wgsl\n",
            "str @compute @workgroup_size(1) fn main() {}\n",
            "kw dao.nao.wgpu/pass\n",
            "float 3fd0000000000000\n",
            "num -2147483648\n",
            "float bfe0000000000000\n",
            "kw 2d\n",
            "str mésh🎨\n",
            "str AP8BAg==\n",
            "set 2\n",
        ] {
            assert!(mixed.contains(line), "missing {line:?}");
        }
    }

    #[test]
    fn names_the_u1_refusals() {
        for (batch, refusal, name) in [
            (
                fixture!("truncated").as_slice(),
                Refusal::Truncated,
                "truncated",
            ),
            (
                fixture!("bad-version").as_slice(),
                Refusal::BadVersion,
                "bad-version",
            ),
            (
                fixture!("bad-enum").as_slice(),
                Refusal::BadEnum,
                "bad-enum",
            ),
            (
                fixture!("blob-bounds").as_slice(),
                Refusal::Bounds,
                "bounds",
            ),
        ] {
            assert_eq!(decode(batch), Err(refusal));
            assert_eq!(
                transcript(batch).map(|_| ()).map_err(reason),
                Err(name),
                "{name}"
            );
        }
    }
}
