use jolt_wgpu_codec::{decode, Record, Refusal, Value};

macro_rules! fixture {
    ($name:literal) => {
        include_bytes!(concat!(
            "../../../test/fixtures/postgraphics/v11/p3-u1/",
            $name,
            ".bin"
        ))
    };
}

fn record<'a, 'b>(value: &'b Value<'a>) -> &'b Record<'a> {
    match value {
        Value::Record(record) => record,
        other => panic!("expected record, got {other:?}"),
    }
}

fn sequence<'a, 'b>(value: &'b Value<'a>) -> &'b [Value<'a>] {
    match value {
        Value::Sequence(sequence) => sequence,
        other => panic!("expected sequence, got {other:?}"),
    }
}

#[test]
fn decodes_jvm_goldens() {
    assert!(decode(fixture!("empty")).unwrap().is_empty());

    let commands = decode(fixture!("mixed")).unwrap();
    let operations = [
        "resource", "program", "pass", "readback", "surface", "resource", "resource",
    ];
    assert_eq!(commands.len(), operations.len());
    for (command, op) in commands.iter().zip(operations) {
        assert_eq!(
            command["dao.nao.wgpu/op"],
            Value::Keyword(Some("dao.nao.wgpu"), op)
        );
        assert_eq!(command["dao.nao.wgpu/epoch"], Value::Unsigned(7));
    }
    assert_eq!(
        commands[0]["dao.nao.wgpu/request"],
        Value::Pair {
            lo: u32::MAX,
            hi: 0
        }
    );
    assert_eq!(
        commands[2]["dao.nao.wgpu/request"],
        Value::Pair { lo: 0, hi: 1 }
    );
    assert_eq!(
        commands[0]["dao.nao.wgpu/lease"],
        Value::Sequence(vec![
            Value::Keyword(Some("camera"), "main"),
            Value::Unsigned(7)
        ])
    );
    assert_eq!(
        commands[1]["dao.nao.wgpu/wgsl"],
        Value::Text("@compute @workgroup_size(1) fn main() {}")
    );
    let declarations = sequence(&commands[1]["dao.nao.wgpu/bindings"]);
    let first_binding = sequence(&declarations[0]);
    assert_eq!(first_binding[1], Value::Keyword(None, "uniform"));
    assert_eq!(
        first_binding[2],
        Value::Set(vec![
            Value::Keyword(None, "vertex"),
            Value::Keyword(None, "compute")
        ])
    );
    assert_eq!(
        record(&first_binding[3])["min-size"],
        Value::Pair { lo: 0, hi: 1 }
    );

    let steps = sequence(&commands[2]["dao.nao.wgpu/steps"]);
    let uploads = sequence(&commands[2]["dao.nao.wgpu/uploads"]);
    assert_eq!(record(&uploads[0])["data"], Value::Blob(&[1, 2, 3, 4]));
    let draw = record(&sequence(&record(&steps[0])["ops"])[0]);
    assert_eq!(draw["dao.nao.wgpu/stencil-reference"], Value::Unsigned(3));
    assert_eq!(sequence(&draw["viewport"])[4], Value::Float(0.25));
    assert_eq!(
        record(&steps[1])["op"],
        Value::Keyword(None, "texture-to-texture")
    );
    let compute = record(&sequence(&record(&steps[2])["ops"])[0]);
    let Value::Dictionary(constants) = &compute["constants"] else {
        panic!("constants")
    };
    assert_eq!(constants[0].0, Value::Text("a"));
    assert_eq!(record(&constants[0].1)["value"], Value::Float(-0.5));
    assert_eq!(record(&constants[1].1)["value"], Value::Signed(i32::MIN));

    assert_eq!(
        sequence(&record(&commands[3]["dao.nao.wgpu/source"])["rect"])[2],
        Value::Unsigned(4)
    );
    assert_eq!(commands[4]["dao.nao.wgpu/generation"], Value::Unsigned(4));
    assert_eq!(commands[5]["dao.nao.wgpu/mips"], Value::Unsigned(1));
    assert_eq!(commands[5]["dao.nao.wgpu/samples"], Value::Unsigned(1));
    assert_eq!(
        commands[6]["dao.nao.wgpu/id"],
        Value::Sequence(vec![Value::Text("mésh🎨"), Value::Unsigned(3)])
    );
    assert_eq!(
        commands[6]["dao.nao.wgpu/offset"],
        Value::Pair {
            lo: u32::MAX,
            hi: 1
        }
    );
    assert_eq!(
        commands[6]["dao.nao.wgpu/data"],
        Value::Blob(&[0, 255, 1, 2])
    );
    assert_eq!(
        decode(fixture!("blob")).unwrap()[0]["dao.nao.wgpu/data"],
        Value::Blob(&[1, 2, 3, 4])
    );
}

#[test]
fn refuses_malformed_batches() {
    for (bytes, expected) in [
        (fixture!("truncated").as_slice(), Refusal::Truncated),
        (fixture!("bad-version").as_slice(), Refusal::BadVersion),
        (fixture!("bad-enum").as_slice(), Refusal::BadEnum),
        (fixture!("blob-bounds").as_slice(), Refusal::Bounds),
    ] {
        assert_eq!(decode(bytes), Err(expected));
    }
    let bytes = fixture!("mixed");
    for end in 0..bytes.len() {
        assert_eq!(decode(&bytes[..end]), Err(Refusal::Truncated), "end={end}");
    }
    let mut late_corruption = bytes.to_vec();
    let mut frame = 16;
    for _ in 0..6 {
        let len = u32::from_le_bytes(bytes[frame..frame + 4].try_into().unwrap()) as usize;
        frame += 4 + len;
    }
    late_corruption[frame + 4 + 12] = 255; // Seventh operation, after epoch and request.
    assert_eq!(decode(&late_corruption), Err(Refusal::BadEnum));
}
