#![allow(dead_code)]
#[path = "batch_abi_kit.rs"]
mod kit;
#[allow(dead_code)]
#[path = "../src/lib.rs"]
mod shim;

use kit::*;
use shim::batch;
use std::time::{Duration, Instant};

const SETTLE: Duration = Duration::from_secs(10);

const HALF_WHITE_WGSL: &str = r#"
@vertex fn vs_main(@builtin(vertex_index) i: u32) -> @builtin(position) vec4<f32> {
    var p = array<vec2<f32>, 3>(vec2(-1.0, -1.0), vec2(3.0, -1.0), vec2(-1.0, 3.0));
    return vec4<f32>(p[i], 0.0, 1.0);
}
@fragment fn fs_main() -> @location(0) vec4<f32> {
    return vec4<f32>(1.0, 1.0, 1.0, 0.5);
}
"#;

/// One crossing; the caller's buffer is scribbled over as soon as the call returns.
fn submit(ctx: u64, records: Vec<Vec<u8>>) -> i64 {
    let mut bytes = assemble(records);
    let rc = unsafe { batch::submit_batch(ctx, bytes.as_ptr(), bytes.len()) };
    bytes.fill(0xFF);
    rc
}

/// Opens a context and reads its `ready` fact.
fn open(words: [u64; 2]) -> (u64, Ready) {
    let ctx = open_with_retry(words);
    let mut buffer = vec![0; 4096];
    let (facts, _) = drain(ctx, &mut buffer);
    assert_eq!(
        facts.len(),
        1,
        "a fresh context holds only its ready fact: {facts:?}"
    );
    let ready = parse_ready(&facts[0]);
    assert_eq!(facts[0].kind, batch::FACT_READY);
    println!("batch abi adapter: {}", ready.name);
    (ctx, ready)
}

fn attach(ctx: u64, slot: u8, kind: u8) -> i64 {
    let mut blob = Vec::new();
    blob.u32(batch::ABI_VERSION).u8(slot).u8(kind).u32(0);
    blob.truncate(batch::SURFACE_DESCRIPTOR);
    unsafe { batch::attach_surface(ctx, blob.as_ptr(), blob.len()) }
}

#[test]
fn abi_and_headless_readback() {
    let (first, ready) = open([0; 2]);

    let e = ready.epoch;
    let mut sink = vec![0u8; 4096];
    assert_eq!(attach(first, 1, 1), batch::OK);
    assert_eq!(
        attach(first, 0, 1),
        batch::INVALID_ARGUMENT,
        "slot 0 is no slot"
    );
    assert_eq!(
        attach(first, 2, 7),
        batch::INVALID_ARGUMENT,
        "only the offscreen kind is modelled"
    );
    let rc = submit(
        first,
        vec![
            surface(e, 1, 1, 1, 1, 16, 16, RGBA8),
            program(e, 2, 3, HALF_WHITE_WGSL, &[], &[]),
        ],
    );
    assert_eq!(rc, batch::OK, "{}", diagnostic());
    // A presenting pass and a surface readback are in flight until the completion fact arrives.
    let rc = submit(
        first,
        vec![
            pass(
                e,
                4,
                PRESENT,
                1,
                1,
                vec![],
                vec![step(
                    Some(color(true, 0, 0, CLEAR, STORE, [0.0; 4])),
                    None,
                    vec![op(3, "vs_main", "fs_main").vertices(3)],
                )],
            ),
            readback(e, 5, 0, 1, 0, 0, 0, [0, 0, 16, 16], 0, 0, RGBA8),
        ],
    );
    assert_eq!(rc, batch::OK, "{}", diagnostic());

    let deadline = Instant::now() + SETTLE;
    loop {
        let (facts, _) = drain(first, &mut sink);
        if let Some(fact) = facts.iter().find(|f| f.kind == batch::FACT_READBACK_READY && f.request == 5) {
            let (format, _, width, height, _, bytes) = fact.readback();
            assert_eq!((format, width, height), (RGBA8, 16, 16));
            assert_eq!(bytes.len(), 16 * 16 * 4);
            for pixel in bytes.chunks_exact(4) {
                assert_eq!(&pixel[..3], &[255; 3]);
                assert!((127..=128).contains(&pixel[3]));
            }
            break;
        }
        assert!(Instant::now() < deadline, "readback timeout: {facts:?}");
        std::thread::sleep(Duration::from_millis(1));
    }
    assert_eq!(batch::ffi::jolt_wgpu_close(first), batch::OK);
}
