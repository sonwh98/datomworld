// P3 U0: `close` and reopen of the batch-ABI shape model, in a process of its own.
//
// The capability matrix never closes a context: dropping devices is what driver
// 580.196.07 faults on. Closing is part of the ABI, so it is exercised here, where the
// process owns exactly two device lifecycles.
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
fn open(words: [u32; 2]) -> (u64, Ready) {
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

/// `version u32, flags u32, feature_word0 u32, feature_word1 u32, reserved u32 x2`. Each
/// wgpu feature word is 64 bits and `open` takes its low half.
fn descriptor(version: u32, flags: u32, words: [u64; 2]) -> Vec<u8> {
    let mut descriptor = Vec::new();
    descriptor
        .u32(version)
        .u32(flags)
        .u32(words[0] as u32)
        .u32(words[1] as u32)
        .u32(0)
        .u32(0);
    descriptor
}

fn attach(ctx: u64, slot: u8, kind: u8) -> i64 {
    let mut blob = Vec::new();
    blob.u32(batch::ABI_VERSION).u8(slot).u8(kind).u32(0);
    blob.truncate(batch::SURFACE_DESCRIPTOR);
    unsafe { batch::attach_surface(ctx, blob.as_ptr(), blob.len()) }
}

/// Polls, bounded, collecting every fact until `closed` for the context arrives.
fn collect_until_closed(ctx: u64, buffer: &mut Vec<u8>) -> Vec<Fact> {
    let started = Instant::now();
    let mut facts = Vec::new();
    loop {
        let (rc, written) = poll(ctx, buffer);
        assert!(rc >= 0, "poll_facts failed ({rc}): {}", diagnostic());
        let got = parse_facts(&buffer[..written]);
        let closed = got.iter().any(|f| f.kind == batch::FACT_CLOSED);
        facts.extend(got);
        if closed {
            return facts;
        }
        if rc as usize > buffer.len() {
            buffer.resize(rc as usize, 0);
        }
        assert!(
            started.elapsed() < SETTLE,
            "no closed fact: {:?}",
            facts
                .iter()
                .map(|f| (f.kind, f.request))
                .collect::<Vec<_>>()
        );
        std::thread::sleep(Duration::from_millis(1));
    }
}

#[test]
fn abi_close_settles_fences_and_reopens() {
    assert_eq!(batch::abi_version(), 1);
    let words = feature_words(wgpu::Features::empty());
    let full_words = [u64::from(words[0]), u64::from(words[1])];
    // The open descriptor is validated before any device is requested.
    let mut ctx = 0u64;
    let bad_version = descriptor(2, 0, full_words);
    let rc = unsafe { batch::open(bad_version.as_ptr(), bad_version.len(), &mut ctx) };
    assert_eq!((rc, ctx), (batch::BAD_VERSION, 0));
    let short = descriptor(1, 0, full_words);
    let rc = unsafe { batch::open(short.as_ptr(), 7, &mut ctx) };
    assert_eq!(rc, batch::INVALID_ARGUMENT);
    let full = descriptor(1, 0, full_words);
    let rc = unsafe { batch::open(full.as_ptr(), full.len(), std::ptr::null_mut()) };
    assert_eq!(rc, batch::INVALID_ARGUMENT);
    // A WebGPU-word bit that names no feature; `open` refuses it before touching the
    // adapter. (The native word is nearly full: bit 62 is a real feature this adapter
    // even has, so the bit is found rather than assumed.)
    let undefined = (0..32)
        .map(|bit| 1u64 << bit)
        .find(|bit| {
            let mut bits = wgpu::Features::empty().bits();
            bits.0 = [0, *bit];
            wgpu::Features::from_bits(bits).is_none()
        })
        .expect("the WebGPU feature word has undefined bits");
    let unknown = descriptor(1, 0, [0, undefined]);
    let rc = unsafe { batch::open(unknown.as_ptr(), unknown.len(), &mut ctx) };
    assert_eq!((rc, ctx), (batch::INVALID_ARGUMENT, 0), "{}", diagnostic());
    let flagged = descriptor(1, 1, full_words);
    let rc = unsafe { batch::open(flagged.as_ptr(), flagged.len(), &mut ctx) };
    assert_eq!(rc, batch::INVALID_ARGUMENT, "flags are reserved");
    // EXTERNAL_TEXTURE (native word bit 31) is a defined feature. Whether this adapter
    // has it is the plane-versus-external datum: no device is requested when it lacks it.
    let external = descriptor(1, 0, [1 << 31, 0]);
    let external_rc = unsafe { batch::open(external.as_ptr(), external.len(), &mut ctx) };
    let external_status = match external_rc {
        batch::OK => {
            assert_eq!(unsafe { batch::close(ctx) }, batch::OK, "{}", diagnostic());
            let mut sink = vec![0; 4096];
            assert_eq!(
                collect_until_closed(ctx, &mut sink)
                    .iter()
                    .map(|f| f.kind)
                    .collect::<Vec<_>>(),
                [batch::FACT_READY, batch::FACT_CLOSED]
            );
            "adapter_has_external_texture_feature"
        }
        batch::UNAVAILABLE => "adapter_lacks_external_texture_feature",
        other => panic!(
            "open with EXTERNAL_TEXTURE answered {other}: {}",
            diagnostic()
        ),
    };

    // Lifecycle 1.
    let (first, ready) = open(words);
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
    // A presenting pass and a surface readback are in flight when the handle is closed.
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
    assert_eq!(
        unsafe { batch::close(first) },
        batch::OK,
        "{}",
        diagnostic()
    );
    // Close settles what is in flight: every owed fact arrives before `closed`.
    let facts = collect_until_closed(first, &mut sink);
    let order: Vec<(u16, u64)> = facts.iter().map(|f| (f.kind, f.request)).collect();
    assert_eq!(order.last(), Some(&(batch::FACT_CLOSED, 0)), "{order:?}");
    for owed in [
        (batch::FACT_SUBMITTED, 4),
        (batch::FACT_SUBMITTED, 5),
        (batch::FACT_PRESENTED, 4),
        (batch::FACT_READBACK_READY, 5),
        (batch::FACT_COMPLETED, 0),
    ] {
        assert!(
            order.contains(&owed),
            "{owed:?} is delivered before closed: {order:?}"
        );
    }
    let (rc, written) = poll(first, &mut sink);
    assert_eq!((rc, written), (batch::OK, 0), "nothing follows closed");
    // A closed handle fences writes with CLOSED, which is not INVALID_CONTEXT.
    let writes = vec![buffer(e, 1, 1, batch::BUF_VERTEX, 64, &[])];
    assert_eq!(submit(first, writes.clone()), batch::CLOSED);
    assert_eq!(attach(first, 2, 1), batch::CLOSED);
    assert_eq!(unsafe { batch::detach_surface(first, 1) }, batch::CLOSED);
    assert_eq!(unsafe { batch::close(first) }, batch::INVALID_CONTEXT);
    assert_eq!(submit(9999, writes), batch::INVALID_CONTEXT);

    // Lifecycle 2: a fresh identity with a strictly greater epoch.
    let (second, again) = open(words);
    assert_ne!(second, first);
    assert!(
        again.epoch > e,
        "recovery is `ready` with epoch' > epoch: {e} then {}",
        again.epoch
    );
    let e2 = again.epoch;
    assert_eq!(
        submit(second, vec![buffer(e2, 1, 1, batch::BUF_VERTEX, 64, &[])]),
        batch::OK
    );
    // A name from the closed context does not carry over.
    assert_eq!(
        submit(
            second,
            vec![pass(
                e2,
                2,
                0,
                0,
                0,
                vec![],
                vec![step(
                    Some(color(false, 3, 0, CLEAR, STORE, [0.0; 4])),
                    None,
                    vec![op(3, "vs_main", "fs_main").vertices(3)]
                )]
            )]
        ),
        batch::REFUSED,
        "{}",
        diagnostic()
    );
    assert!(
        batch::error_text().contains("unknown resource 3"),
        "{}",
        diagnostic()
    );
    assert_eq!(
        unsafe { batch::close(second) },
        batch::OK,
        "{}",
        diagnostic()
    );
    let facts = collect_until_closed(second, &mut sink);
    // The refusal that was still queued comes first; `closed` is last.
    assert_eq!(
        facts.iter().map(|f| f.kind).collect::<Vec<_>>(),
        [batch::FACT_REFUSED, batch::FACT_CLOSED]
    );
    println!(
        "P3U0_CHECK {{\"check\":\"abi_close_reopen\",\"status\":\"pass\",\"epochs\":{e},\"lifecycles\":2,\"facts_before_closed\":{}}}",
        order.len() - 1
    );
    println!(
        "P3U0_CHECK {{\"check\":\"open_external_texture_feature\",\"status\":\"observed\",\"external_texture\":\"{external_status}\"}}"
    );
}
