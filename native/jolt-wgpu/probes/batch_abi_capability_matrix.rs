// P3 U0: the native capability matrix driven through the batch-ABI shape
// (docs/design/dao.nao.wgpu.md §6.1).
//
// Every exercise below is one capability of the w0a matrix, re-targeted: the test builds
// command records, hands a batch to `submit_batch` and reads facts back through
// `poll_facts`. It never calls a per-object seam entry. The façade it calls is
// `src/batch.rs`; the real FFI stays U2's work.
//
// Device discipline is the w0a fix's: one context per feature set for the whole binary,
// opened on first use and never closed (closing devices is what driver 580.196.07 faults
// on), a whole-test lease, and a poll-to-completion finish that releases exactly its IDs.
// `batch_abi_lifecycle.rs` exercises `close` in a process of its own.
#![allow(dead_code)]
#[path = "batch_abi_kit.rs"]
mod kit;
#[allow(dead_code)]
#[path = "../src/lib.rs"]
mod shim;

use kit::*;
use shim::batch;
use std::sync::{Mutex, MutexGuard, OnceLock};
use std::time::{Duration, Instant};

const DOWNSAMPLE_WGSL: &str = r#"
@group(1) @binding(0) var src_tex: texture_2d<f32>;
@group(1) @binding(1) var src_sampler: sampler;
struct VsOut { @builtin(position) pos: vec4<f32>, @location(0) uv: vec2<f32> };
@vertex fn vs_main(@builtin(vertex_index) i: u32) -> VsOut {
    var p = array<vec2<f32>, 3>(vec2(-1.0, -1.0), vec2(3.0, -1.0), vec2(-1.0, 3.0));
    var uv = array<vec2<f32>, 3>(vec2(0.0, 1.0), vec2(2.0, 1.0), vec2(0.0, -1.0));
    return VsOut(vec4(p[i], 0.0, 1.0), uv[i]);
}
@fragment fn fs_main(in: VsOut) -> @location(0) vec4<f32> {
    return textureSample(src_tex, src_sampler, in.uv);
}
"#;

const FULLSCREEN_WGSL_VS: &str = r#"
struct VsOut { @builtin(position) pos: vec4<f32>, @location(0) uv: vec2<f32> };
@vertex fn vs_main(@builtin(vertex_index) i: u32) -> VsOut {
    var p = array<vec2<f32>, 3>(vec2(-1.0, -1.0), vec2(3.0, -1.0), vec2(-1.0, 3.0));
    var uv = array<vec2<f32>, 3>(vec2(0.0, 1.0), vec2(2.0, 1.0), vec2(0.0, -1.0));
    return VsOut(vec4(p[i], 0.0, 1.0), uv[i]);
}
"#;

const DEPTH_WRITE_WGSL: &str = r#"
@vertex fn vs_main(@builtin(vertex_index) i: u32) -> @builtin(position) vec4<f32> {
    var v = array<vec3<f32>, 24>(
        // Quad 0: left band, z = 0.25
        vec3(-1.0, -1.0, 0.25), vec3(-0.34, -1.0, 0.25), vec3(-0.34, 0.5, 0.25),
        vec3(-1.0, -1.0, 0.25), vec3(-0.34,  0.5, 0.25), vec3(-1.0,  0.5, 0.25),
        // Quad 1: center band, z = 0.50
        vec3(-0.34, -1.0, 0.50), vec3(0.34, -1.0, 0.50), vec3(0.34, 0.5, 0.50),
        vec3(-0.34, -1.0, 0.50), vec3(0.34,  0.5, 0.50), vec3(-0.34, 0.5, 0.50),
        // Quad 2: right band, z = 0.75
        vec3(0.34, -1.0, 0.75), vec3(1.0, -1.0, 0.75), vec3(1.0, 0.5, 0.75),
        vec3(0.34, -1.0, 0.75), vec3(1.0,  0.5, 0.75), vec3(0.34, 0.5, 0.75),
        // Quad 3: occluded behind the left band, z = 0.90 (must NOT overwrite 0.25)
        vec3(-1.0, -1.0, 0.90), vec3(-0.34, -1.0, 0.90), vec3(-0.34, 0.0, 0.90),
        vec3(-1.0, -1.0, 0.90), vec3(-0.34,  0.0, 0.90), vec3(-1.0,  0.0, 0.90)
    );
    return vec4<f32>(v[i], 1.0);
}
"#;

const DEPTH_SAMPLE_WGSL: &str = r#"
@group(1) @binding(0) var depth_tex: texture_depth_2d;
@group(1) @binding(1) var depth_sampler: sampler;
struct VsOut { @builtin(position) pos: vec4<f32>, @location(0) uv: vec2<f32> };
@vertex fn vs_main(@builtin(vertex_index) i: u32) -> VsOut {
    var p = array<vec2<f32>, 3>(vec2(-1.0, -1.0), vec2(3.0, -1.0), vec2(-1.0, 3.0));
    var uv = array<vec2<f32>, 3>(vec2(0.0, 1.0), vec2(2.0, 1.0), vec2(0.0, -1.0));
    return VsOut(vec4(p[i], 0.0, 1.0), uv[i]);
}
@fragment fn fs_main(in: VsOut) -> @location(0) vec4<f32> {
    let d = textureSample(depth_tex, depth_sampler, in.uv);
    return vec4<f32>(d, 0.0, 0.0, 1.0);
}
"#;

const DEPTH_BLIT_WGSL: &str = r#"
@group(1) @binding(0) var depth_tex: texture_depth_2d;
@group(1) @binding(1) var depth_sampler: sampler;
struct VsOut { @builtin(position) pos: vec4<f32>, @location(0) uv: vec2<f32> };
@vertex fn vs_main(@builtin(vertex_index) i: u32) -> VsOut {
    var p = array<vec2<f32>, 3>(vec2(-1.0, -1.0), vec2(3.0, -1.0), vec2(-1.0, 3.0));
    var uv = array<vec2<f32>, 3>(vec2(0.0, 1.0), vec2(2.0, 1.0), vec2(0.0, -1.0));
    return VsOut(vec4(p[i], 0.0, 1.0), uv[i]);
}
// The fallback path: depth24plus is sampled in a fragment and its bits land in r32uint.
@fragment fn fs_main(in: VsOut) -> @location(0) vec4<u32> {
    let d = textureSample(depth_tex, depth_sampler, in.uv);
    return vec4<u32>(bitcast<u32>(d), 0u, 0u, 1u);
}
"#;

const DYN_UNIFORM_WGSL: &str = r#"
struct Snapshot192 {
    mvp: mat4x4<f32>,
    mid: array<vec4<f32>, 7>,
    tail_color: vec4<f32>,
};
@group(0) @binding(0) var<uniform> u: Snapshot192;
@vertex fn vs_main(@builtin(vertex_index) i: u32) -> @builtin(position) vec4<f32> {
    var q = array<vec2<f32>, 6>(
        vec2(-1.0, -1.0), vec2( 1.0, -1.0), vec2( 1.0,  1.0),
        vec2(-1.0, -1.0), vec2( 1.0,  1.0), vec2(-1.0,  1.0)
    );
    return u.mvp * vec4<f32>(q[i], 0.0, 1.0);
}
@fragment fn fs_main() -> @location(0) vec4<f32> {
    return u.tail_color;
}
"#;

const HALF_WHITE_WGSL: &str = r#"
@vertex fn vs_main(@builtin(vertex_index) i: u32) -> @builtin(position) vec4<f32> {
    var p = array<vec2<f32>, 3>(vec2(-1.0, -1.0), vec2(3.0, -1.0), vec2(-1.0, 3.0));
    return vec4<f32>(p[i], 0.0, 1.0);
}
@fragment fn fs_main() -> @location(0) vec4<f32> {
    return vec4<f32>(1.0, 1.0, 1.0, 0.5);
}
"#;

const HALF_RED_WGSL: &str = r#"
@vertex fn vs_main(@builtin(vertex_index) i: u32) -> @builtin(position) vec4<f32> {
    var p = array<vec2<f32>, 3>(vec2(-1.0, -1.0), vec2(3.0, -1.0), vec2(-1.0, 3.0));
    return vec4<f32>(p[i], 0.0, 1.0);
}
@fragment fn fs_main() -> @location(0) vec4<f32> {
    return vec4<f32>(1.0, 0.0, 0.0, 0.5);
}
"#;

const HDR_BLEND_WGSL: &str = r#"
@vertex fn vs_main(@builtin(vertex_index) i: u32) -> @builtin(position) vec4<f32> {
    var p = array<vec2<f32>, 3>(vec2(-1.0, -1.0), vec2(3.0, -1.0), vec2(-1.0, 3.0));
    return vec4<f32>(p[i], 0.0, 1.0);
}
@fragment fn fs_main() -> @location(0) vec4<f32> {
    return vec4<f32>(4.0, 2.0, 0.5, 0.5);
}
"#;

const HDR_SOLID_WGSL: &str = r#"
@vertex fn vs_main(@builtin(vertex_index) i: u32) -> @builtin(position) vec4<f32> {
    var p = array<vec2<f32>, 3>(vec2(-1.0, -1.0), vec2(3.0, -1.0), vec2(-1.0, 3.0));
    return vec4<f32>(p[i], 0.0, 1.0);
}
@fragment fn fs_main() -> @location(0) vec4<f32> {
    return vec4<f32>(3.5, 1.25, 0.125, 1.0);
}
"#;

const HDR_SAMPLE_SCALE_WGSL: &str = r#"
@group(1) @binding(0) var hdr_tex: texture_2d<f32>;
@group(1) @binding(1) var hdr_sampler: sampler;
struct VsOut { @builtin(position) pos: vec4<f32>, @location(0) uv: vec2<f32> };
@vertex fn vs_main(@builtin(vertex_index) i: u32) -> VsOut {
    var p = array<vec2<f32>, 3>(vec2(-1.0, -1.0), vec2(3.0, -1.0), vec2(-1.0, 3.0));
    var uv = array<vec2<f32>, 3>(vec2(0.0, 1.0), vec2(2.0, 1.0), vec2(0.0, -1.0));
    return VsOut(vec4(p[i], 0.0, 1.0), uv[i]);
}
@fragment fn fs_main(in: VsOut) -> @location(0) vec4<f32> {
    let t = textureSample(hdr_tex, hdr_sampler, in.uv);
    return vec4<f32>(t.rgb * 0.25, 1.0);
}
"#;

// ============================================================================
// Harness: shared contexts, one lease per test, one crossing per batch
// ============================================================================
const SETTLE: Duration = Duration::from_secs(10);
const QUIET: usize = 4;
/// copy-src, copy-dst, sampled, render-attachment.
const COLOR_USAGE: u32 =
    batch::TEX_COPY_SRC | batch::TEX_COPY_DST | batch::TEX_SAMPLED | batch::TEX_RENDER;
/// copy-src, render-attachment.
const TARGET_USAGE: u32 = batch::TEX_COPY_SRC | batch::TEX_RENDER;
/// A fullscreen triangle over a target, cleared to `clear`.
fn fullscreen(program_id: u64, fs: &'static str, target: u64, clear: [f32; 4]) -> Vec<u8> {
    step(
        Some(color(false, target, 0, CLEAR, STORE, clear)),
        None,
        vec![op(program_id, "vs_main", fs).vertices(3)],
    )
}

/// One context per feature set, opened on first use and kept for the process. The
/// submission sequence lives with the context, so it carries across tests: a refusal or
/// a control batch in one test cannot advance what the next test observes.
struct Held {
    words: [u64; 2],
    ctx: u64,
    leased: bool,
    ready: Option<Ready>,
    sequence: u64,
    /// The whole-test lease of this one context.
    lease: &'static Mutex<()>,
}

static GPUS: OnceLock<Mutex<Vec<Held>>> = OnceLock::new();

fn held() -> MutexGuard<'static, Vec<Held>> {
    GPUS.get_or_init(|| Mutex::new(Vec::new()))
        .lock()
        .unwrap_or_else(|e| e.into_inner())
}

/// A whole-test lease on ONE context: no two tests interleave on a context whatever
/// `--test-threads` says. Contexts are independent, so a test may hold leases on several.
/// The guard drops with the `Lease`.
struct Lease {
    _lease: MutexGuard<'static, ()>,
    ctx: u64,
    ready: Ready,
    completed: u64,
    buffer: Vec<u8>,
    index: usize,
    crossings: usize,
    bytes: usize,
    polls: usize,
}

impl Lease {
    fn acquire_optional(feature: wgpu::Features, supported: [u64; 2]) -> Option<Lease> {
        if supports(supported, feature) {
            let lease = Lease::acquire(feature);
            assert_eq!(lease.ready.features, feature_words(feature));
            return Some(lease);
        }
        let [low, high] = feature_words(feature);
        let mut descriptor = Vec::new();
        descriptor
            .u32(batch::ABI_VERSION)
            .u32(0)
            .pair(low)
            .pair(high);
        let mut ctx = 0;
        let status = unsafe { batch::open(descriptor.as_ptr(), descriptor.len(), &mut ctx) };
        let detail = diagnostic();
        assert_eq!(status, batch::UNAVAILABLE, "{detail}");
        assert_eq!(ctx, 0);
        assert!(detail.contains("unsupported features"), "{detail}");
        println!("P3U4_OPTIONAL_OPEN {status}: {detail}");
        None
    }

    /// Leases the shared context for a feature set. A holder that panicked leaves its
    /// leftovers behind: they are absorbed here instead of cascading.
    fn acquire(features: wgpu::Features) -> Lease {
        let words = feature_words(features);
        // The guard of a match scrutinee lives until the match ends, and the mutex is not
        // reentrant: release it before the arm that locks again.
        // Find or insert the feature set's row under one lock hold: threads that
        // start together must not each insert a row and open a device of their own.
        let index = {
            let mut held = held();
            match held.iter().position(|s| s.words == words) {
                Some(index) => index,
                None => {
                    held.push(Held {
                        words,
                        ctx: 0,
                        leased: false,
                        ready: None,
                        sequence: 0,
                        lease: Box::leak(Box::new(Mutex::new(()))),
                    });
                    held.len() - 1
                }
            }
        };
        // The lease mutex is process-lived, like the context it guards. Its address is
        // copied out first: waiting for it must not hold the context-table lock, which
        // the lease's current holder needs to poll.
        let lease = held()[index].lease;
        let guard = lease.lock().unwrap_or_else(|e| e.into_inner());
        let (ctx, was_leased, ready, sequence) = {
            let mut held = held();
            let slot = &mut held[index];
            let state = (slot.ctx, slot.leased, slot.ready.clone(), slot.sequence);
            slot.leased = true;
            state
        };
        if was_leased {
            println!("P3U0_NOTE {{\"event\":\"earlier_holder_panicked\",\"features\":{words:?}}}");
        }
        let mut lease = match ready {
            Some(ready) => Lease {
                _lease: guard,
                ctx,
                ready,
                completed: sequence,
                buffer: vec![0; 4096],
                index,
                crossings: 0,
                bytes: 0,
                polls: 0,
            },
            None => Lease::open(guard, index, words),
        };
        // The earlier holder may have left work in flight. Poll until the context is
        // quiet and discard what arrives, keeping the submission sequence current. A
        // device that no longer answers is replaced; the dead context stays open for
        // the process lifetime.
        std::thread::sleep(Duration::from_millis(50));
        let started = Instant::now();
        let (mut quiet, mut lost) = (0, false);
        while quiet < QUIET {
            let got = lease.drain();
            lost |= got.iter().any(|f| f.kind == batch::FACT_LOST);
            if let Some(last) = got
                .iter()
                .filter(|f| f.kind == batch::FACT_COMPLETED)
                .map(Fact::sequence)
                .max()
            {
                lease.completed = last;
                held()[index].sequence = last;
            }
            quiet = if got.is_empty() { quiet + 1 } else { 0 };
            assert!(
                started.elapsed() < SETTLE,
                "the shared context never went quiet"
            );
            std::thread::sleep(Duration::from_millis(1));
        }
        if lost {
            println!("P3U0_NOTE {{\"event\":\"shared_context_replaced\",\"features\":{words:?}}}");
            lease = Lease::open(lease._lease, index, words);
        }
        lease
    }

    /// Opens a fresh context and stores it under `index`.
    fn open(guard: MutexGuard<'static, ()>, index: usize, words: [u64; 2]) -> Lease {
        let ctx = open_with_retry(words);
        let mut buffer = vec![0; 4096];
        let (facts, _) = drain(ctx, &mut buffer);
        let ready = facts
            .iter()
            .find(|f| f.kind == batch::FACT_READY)
            .unwrap_or_else(|| panic!("open deposited no ready fact: {facts:?}"));
        let ready = parse_ready(ready);
        assert!(
            facts.len() == 1,
            "a fresh context holds only its ready fact: {facts:?}"
        );
        let mut held = held();
        held[index].ctx = ctx;
        held[index].ready = Some(ready.clone());
        held[index].sequence = 0;
        println!("batch abi adapter: {}", ready.name);
        Lease {
            _lease: guard,
            ctx,
            ready,
            completed: 0,
            buffer,
            index,
            crossings: 0,
            bytes: 0,
            polls: 0,
        }
    }

    fn epoch(&self) -> u32 {
        self.ready.epoch
    }

    /// One crossing. The caller's buffer is scribbled over as soon as the call returns,
    /// before any fact is polled: whatever the facts say came from the façade's own copy.
    fn crossing(&mut self, records: Vec<Vec<u8>>) -> i64 {
        let mut bytes = assemble(records);
        self.crossings += 1;
        self.bytes += bytes.len();
        let rc = unsafe { batch::submit_batch(self.ctx, bytes.as_ptr(), bytes.len()) };
        bytes.fill(0xFF);
        rc
    }

    fn drain(&mut self) -> Vec<Fact> {
        let (facts, calls) = drain(self.ctx, &mut self.buffer);
        self.polls += calls;
        facts
    }

    /// Tracks the completion watermark from a polled range the test does not keep.
    fn absorb(&mut self, bytes: &[u8]) {
        self.see(&parse_facts(bytes));
    }

    fn see(&mut self, facts: &[Fact]) {
        if let Some(last) = facts
            .iter()
            .filter(|f| f.kind == batch::FACT_COMPLETED)
            .map(Fact::sequence)
            .max()
        {
            self.completed = last;
            held()[self.index].sequence = last;
        }
    }

    /// Polls until the queue answers empty `QUIET` times in a row.
    fn quiet(&mut self) -> Vec<Fact> {
        let mut facts = Vec::new();
        let mut quiet = 0;
        while quiet < QUIET {
            let got = self.drain();
            if got.is_empty() {
                quiet += 1;
            } else {
                quiet = 0;
                facts.extend(got);
            }
            assert!(facts.len() < 8192, "facts keep arriving without queue work");
        }
        facts
    }

    /// A batch with no queue work: accepted, and it raises no fact of its own.
    fn control(&mut self, records: Vec<Vec<u8>>) {
        let before = self.completed;
        let rc = self.crossing(records);
        assert_eq!(rc, batch::OK, "submit_batch refused: {}", diagnostic());
        let facts = self.quiet();
        assert!(
            facts.iter().all(|f| f.kind == batch::FACT_DIAGNOSTIC),
            "a control batch raises no fact: {facts:?}"
        );
        assert_eq!(self.completed, before, "a control batch submits nothing");
    }

    /// Submits and polls, bounded, until the batch's completion watermark is delivered
    /// and the queue goes quiet. One accepted batch is exactly one queue submission.
    fn expect_ok(&mut self, records: Vec<Vec<u8>>) -> Vec<Fact> {
        let before = self.completed;
        let rc = self.crossing(records);
        assert_eq!(rc, batch::OK, "submit_batch refused: {}", diagnostic());
        let started = Instant::now();
        let mut facts = Vec::new();
        let mut quiet = 0;
        let mut advanced = false;
        loop {
            let got = self.drain();
            for fact in &got {
                if fact.kind == batch::FACT_COMPLETED {
                    assert!(
                        fact.sequence() > self.completed,
                        "the completion watermark only advances"
                    );
                    self.completed = fact.sequence();
                    held()[self.index].sequence = self.completed;
                    advanced = true;
                }
            }
            if got.is_empty() {
                quiet += 1;
            } else {
                quiet = 0;
                facts.extend(got);
            }
            if advanced && quiet >= QUIET {
                break;
            }
            assert!(
                started.elapsed() < SETTLE,
                "the context did not settle: completion watermark {} never passed {before}",
                self.completed
            );
            std::thread::sleep(Duration::from_millis(1));
        }
        assert_eq!(
            self.completed,
            before + 1,
            "one accepted batch is exactly one queue submission"
        );
        let kinds = kinds(&facts);
        let sequences: Vec<u64> = facts
            .iter()
            .filter(|f| f.kind == batch::FACT_SUBMITTED)
            .map(Fact::sequence)
            .collect();
        assert!(
            !sequences.is_empty(),
            "an accepted batch with queue work reports its submission: {kinds:?}"
        );
        assert!(
            sequences.iter().all(|s| *s == self.completed),
            "every request of a batch carries the batch's one submission index: {sequences:?}"
        );
        assert!(
            facts.iter().all(|f| f.epoch == self.epoch()),
            "facts carry the active epoch"
        );
        facts
    }

    /// A definite pre-dispatch rejection: one `refused` fact, nothing submitted.
    fn expect_refused(&mut self, records: Vec<Vec<u8>>, reason: u8, needle: &str) -> String {
        let before = self.completed;
        let rc = self.crossing(records);
        assert_eq!(
            rc,
            batch::REFUSED,
            "expected REFUSED, got {rc}: {}",
            diagnostic()
        );
        let facts = self.quiet();
        println!(
            "P3U0_TRACE {{\"event\":\"refused\",\"facts\":{:?}}}",
            facts
                .iter()
                .map(|f| (f.kind, f.request, f.reason(), f.detail()))
                .collect::<Vec<_>>()
        );
        let refused: Vec<&Fact> = facts
            .iter()
            .filter(|f| f.kind == batch::FACT_REFUSED)
            .collect();
        assert_eq!(
            refused.len(),
            1,
            "a refused batch reports exactly one refusal: {:?}",
            kinds(&facts)
        );
        assert_eq!(
            refused[0].reason(),
            reason,
            "request {}: {}",
            refused[0].request,
            refused[0].detail()
        );
        let detail = refused[0].detail();
        assert!(
            detail.contains(needle),
            "refusal detail {detail:?} lacks {needle:?}"
        );
        assert!(
            facts
                .iter()
                .all(|f| matches!(f.kind, batch::FACT_REFUSED | batch::FACT_DIAGNOSTIC)),
            "a refused batch submits nothing and raises nothing else: {:?}",
            kinds(&facts)
        );
        assert_eq!(self.completed, before);
        detail
    }

    /// End of a test on this context: release exactly `ids`, then leave nothing pending.
    fn finish(&mut self, ids: &[u64]) {
        let epoch = self.epoch();
        let records = ids
            .iter()
            .enumerate()
            .map(|(i, id)| release(epoch, 9_000 + i as u64, *id))
            .collect();
        self.control(records);
        let (rc, written) = poll(self.ctx, &mut self.buffer);
        self.polls += 1;
        assert_eq!(
            (rc, written),
            (batch::OK, 0),
            "the context holds no pending fact for the next holder"
        );
        println!(
            "P3U0_TRACE {{\"event\":\"finish\",\"ctx\":{},\"released\":{},\"crossings\":{},\"batch_bytes\":{},\"polls\":{}}}",
            self.ctx,
            ids.len(),
            self.crossings,
            self.bytes,
            self.polls
        );
        held()[self.index].leased = false;
    }
}

fn kinds(facts: &[Fact]) -> Vec<(u16, u64)> {
    facts.iter().map(|f| (f.kind, f.request)).collect()
}

/// The `readback-ready` payload of `request` as `(format, row pitch, bytes)`. The pitch is
/// the delivered row width in bytes: staging padding is stripped, and `reported_stride`
/// tells what the device required.
fn delivered(facts: &[Fact], request: u64) -> (u8, usize, &[u8]) {
    let fact = facts
        .iter()
        .find(|f| f.kind == batch::FACT_READBACK_READY && f.request == request)
        .unwrap_or_else(|| panic!("no readback-ready fact for {request}: {:?}", kinds(facts)));
    let (format, _, width, _, _, bytes) = fact.readback();
    let texel = match format {
        RGBA8 => 4,
        RGBA16F => 8,
        RGBA32F => 16,
        R8 => 1,
        RG8 | R16U => 2,
        R32U | DEPTH32F | R32F => 4,
        _ => 1,
    };
    (format, width as usize * texel, bytes)
}

/// The padded staging stride a `readback-ready` fact reports.
fn reported_stride(facts: &[Fact], request: u64) -> u32 {
    let fact = facts
        .iter()
        .find(|f| f.kind == batch::FACT_READBACK_READY && f.request == request)
        .unwrap_or_else(|| panic!("no readback-ready fact for {request}"));
    fact.readback().1
}

/// The first 16 bytes of the texel at `(x, y)` of a readback with `bpp` bytes per texel
/// and rows of `pitch` bytes.
fn texel(bytes: &[u8], pitch: usize, bpp: usize, x: usize, y: usize) -> [u8; 16] {
    let at = y * pitch + x * bpp;
    let mut texel = [0u8; 16];
    texel[..bpp].copy_from_slice(&bytes[at..at + bpp]);
    texel
}

fn rgba(bytes: &[u8], pitch: usize, x: usize, y: usize) -> [u8; 4] {
    let t = texel(bytes, pitch, 4, x, y);
    [t[0], t[1], t[2], t[3]]
}

fn assert_close(actual: [u8; 4], expected: [u8; 4], tolerance: i16, label: &str) {
    for (c, (a, e)) in actual.iter().zip(expected).enumerate() {
        assert!(
            (i16::from(*a) - i16::from(e)).abs() <= tolerance,
            "{label} channel {c}: actual={actual:?} expected={expected:?} tolerance=±{tolerance}"
        );
    }
}

fn f16_to_f32(bits: u16) -> f32 {
    let sign = (u32::from(bits & 0x8000)) << 16;
    let exponent = u32::from((bits >> 10) & 0x1f);
    let fraction = u32::from(bits & 0x03ff);
    let f32_bits = if exponent == 0 {
        if fraction == 0 {
            sign
        } else {
            let mut mantissa = fraction;
            let mut e: i32 = -14;
            while mantissa & 0x0400 == 0 {
                mantissa <<= 1;
                e -= 1;
            }
            sign | (((e + 127) as u32) << 23) | ((mantissa & 0x03ff) << 13)
        }
    } else if exponent == 31 {
        sign | 0x7f80_0000 | (fraction << 13)
    } else {
        sign | ((exponent + 112) << 23) | (fraction << 13)
    };
    f32::from_bits(f32_bits)
}

fn floats_le(values: &[f32]) -> Vec<u8> {
    values.iter().flat_map(|v| v.to_le_bytes()).collect()
}

// ============================================================================
// ABI shape without a device: version and diagnostic before any context, thread-local
// diagnostics, the decoder's closed tables and the fact queue's short-buffer contract
// ============================================================================
#[test]
fn abi_version_and_diagnostic_before_any_context() {
    assert_eq!(batch::abi_version(), 1);
    // A fresh thread has never opened a context and holds no diagnostic.
    std::thread::spawn(|| {
        let mut buffer = [0u8; 64];
        let need = unsafe { batch::last_error(buffer.as_mut_ptr(), 0) };
        assert_eq!(need, 0, "an empty diagnostic measures zero");
        let mut ctx = 0u64;
        let rc = unsafe { batch::open(std::ptr::null(), batch::OPEN_DESCRIPTOR, &mut ctx) };
        assert_eq!(rc, batch::INVALID_ARGUMENT);
        assert_eq!(ctx, 0, "a failed open leaves the out parameter zeroed");
        let need = unsafe { batch::last_error(buffer.as_mut_ptr(), buffer.len()) } as usize;
        assert_eq!(&buffer[..need], &b"open: null descriptor"[..]);
        // A null buffer with a positive capacity is refused and preserves the diagnostic.
        let rc = unsafe { batch::last_error(std::ptr::null_mut(), 8) };
        assert_eq!(rc, batch::INVALID_ARGUMENT);
        assert_eq!(batch::error_text(), "open: null descriptor");
        // A short buffer is NUL-terminated inside its capacity and still reports the length.
        let mut small = [0xAAu8; 8];
        let need = unsafe { batch::last_error(small.as_mut_ptr(), small.len()) };
        assert_eq!(need as usize, "open: null descriptor".len());
        assert_eq!(&small[..], b"open: n\0");
    })
    .join()
    .unwrap();
    // This thread's diagnostic was not touched by what the other thread saved.
    assert_eq!(batch::error_text(), "");
}

#[test]
fn abi_diagnostic_is_thread_local() {
    std::thread::spawn(|| {
        let rc = unsafe { batch::submit_batch(9999, std::ptr::null(), 4) };
        assert_eq!(rc, batch::INVALID_CONTEXT);
        assert!(batch::error_text().contains("invalid context"));
    })
    .join()
    .unwrap();
    std::thread::spawn(|| {
        let rc = unsafe { batch::poll_facts(9999, std::ptr::null_mut(), 16, std::ptr::null_mut()) };
        assert_eq!(rc, batch::INVALID_ARGUMENT);
        assert!(batch::error_text().contains("out parameter is null"));
    })
    .join()
    .unwrap();
    assert_eq!(
        batch::error_text(),
        "",
        "batch diagnostics must remain local to the calling thread"
    );
}

/// `(status, reason, detail)` of a batch the decoder refuses.
fn refusal(bytes: &[u8]) -> (i64, u8, String) {
    match shim::batch::decode::decode(bytes) {
        Ok(commands) => panic!("decoded {} commands from a malformed batch", commands.len()),
        Err(refusal) => (refusal.rc, refusal.reason, refusal.detail),
    }
}

#[test]
fn abi_decoder_refuses_a_malformed_batch_whole() {
    use shim::batch::decode::decode;
    let (invalid, capacity) = (batch::REASON_INVALID, batch::REASON_CAPACITY);
    let good = assemble(vec![buffer(7, 1, 1, batch::BUF_VERTEX, 64, &[])]);
    assert_eq!(decode(&good).unwrap().len(), 1);
    let total = good.len() as u32;
    // Envelope: an edit of the one good batch refuses the whole batch.
    #[allow(clippy::type_complexity)]
    let envelope: [(&str, i64, u8, Box<dyn Fn(&mut [u8])>); 8] = [
        (
            "bad-header: magic",
            batch::REFUSED,
            invalid,
            Box::new(|b| b[0] = b'X'),
        ),
        (
            "bad-version",
            batch::BAD_VERSION,
            invalid,
            Box::new(|b| b[4] = 2),
        ),
        (
            "reserved header bytes",
            batch::REFUSED,
            invalid,
            Box::new(|b| b[6] = 1),
        ),
        (
            "bytes beyond the declared",
            batch::REFUSED,
            invalid,
            Box::new(move |b| b[8..12].copy_from_slice(&(total - 1).to_le_bytes())),
        ),
        (
            "declared batch size exceeds",
            batch::REFUSED,
            invalid,
            Box::new(move |b| b[8..12].copy_from_slice(&(total + 1).to_le_bytes())),
        ),
        (
            "commands exceeds",
            batch::REFUSED,
            capacity,
            Box::new(|b| b[12..16].copy_from_slice(&4097u32.to_le_bytes())),
        ),
        (
            "record ends early",
            batch::REFUSED,
            invalid,
            Box::new(|b| b[12..16].copy_from_slice(&2u32.to_le_bytes())),
        ),
        (
            "leftover bytes after the last command",
            batch::REFUSED,
            invalid,
            Box::new(|b| b[12..16].copy_from_slice(&0u32.to_le_bytes())),
        ),
    ];
    let mut cases = envelope.len() + 5;
    for (needle, rc, reason, edit) in envelope {
        let mut bytes = good.clone();
        edit(&mut bytes);
        let (got_rc, got_reason, detail) = refusal(&bytes);
        assert_eq!((got_rc, got_reason), (rc, reason), "{needle}: {detail}");
        assert!(detail.contains(needle), "{needle}: {detail}");
    }
    // Records: closed enum tables, the ID domain, finite floats and bounded counts.
    let mut nan = Vec::new();
    nan.u8(1)
        .id(1)
        .u8(0)
        .u8(CLEAR)
        .u8(STORE)
        .f32(0.0)
        .f32(f32::NAN)
        .f32(0.0)
        .f32(1.0);
    let mut short_blob = Vec::new();
    short_blob
        .u8(0x02)
        .u32(7)
        .pair(1)
        .id(1)
        .u32(batch::BUF_VERTEX)
        .pair(64)
        .u32(8);
    let mut too_many = Vec::new();
    too_many
        .u8(0x06)
        .u32(7)
        .pair(1)
        .u8(0)
        .u8(0)
        .u32(0)
        .count(65);
    let mut unknown_tag = Vec::new();
    unknown_tag.u8(0x7f).u32(7).pair(1);
    let mut leftover = buffer(7, 1, 1, batch::BUF_VERTEX, 64, &[]);
    leftover.push(0);
    let records: [(Vec<u8>, &str); 10] = [
        (
            buffer(7, 0, 1, batch::BUF_VERTEX, 64, &[]),
            "safe-integer domain",
        ),
        (
            buffer(7, 1, 0, batch::BUF_VERTEX, 64, &[]),
            "safe-integer domain",
        ),
        (
            program(7, 1, 1, "noop", &[[0, 0, 9, 3, 0, 0]], &[]),
            "bad-enum: binding kind 9",
        ),
        (
            texture(7, 1, 1, 13, 4, 4, 1, COLOR_USAGE, 16, &[]),
            "bad-enum: format 13",
        ),
        (
            texture(7, 1, 1, RGBA8, 4, 4, 0, COLOR_USAGE, 16, &[]),
            "bad-enum: mip count 0",
        ),
        (
            surface(7, 1, 0, 1, 1, 4, 4, RGBA8),
            "bad-enum: surface slot 0",
        ),
        (
            surface(7, 1, 1, 3, 1, 4, 4, RGBA8),
            "bad-enum: surface action 3",
        ),
        (too_many, "bounds: 65 exceeds the limit of 64"),
        (leftover, "leftover bytes inside a command record"),
        (
            pass(
                7,
                1,
                0,
                0,
                0,
                vec![],
                vec![step(
                    Some(color(false, 1, 0, CLEAR, STORE, [0.0; 4])),
                    None,
                    vec![op(1, "vs_main", "fs_main").bind(bind_sampler(1, 1, 7, 0, 0, 0, 1))],
                )],
            ),
            "bad-enum: filter 7",
        ),
    ];
    cases += records.len();
    for (record, needle) in records {
        let bytes = assemble_record(record);
        let (rc, reason, detail) = refusal(&bytes);
        let expected = if needle.starts_with("bounds") {
            (batch::REFUSED, capacity)
        } else {
            (batch::REFUSED, invalid)
        };
        assert_eq!((rc, reason), expected, "{needle}: {detail}");
        assert!(detail.contains(needle), "{needle}: {detail}");
    }
    let (rc, _, detail) = refusal(&assemble_record(unknown_tag));
    assert_eq!(rc, batch::REFUSED);
    assert!(detail.contains("command tag 0x7f"), "{detail}");
    // A record whose declared length cuts it inside the request pair, and one whose blob
    // declares more bytes than the record holds.
    let (rc, reason, detail) = refusal(&assemble_record_with_length(short_blob.clone(), 9));
    assert_eq!((rc, reason), (batch::REFUSED, invalid));
    assert!(detail.contains("truncated: record ends early"), "{detail}");
    let (rc, reason, detail) = refusal(&assemble_record(short_blob.clone()));
    assert_eq!((rc, reason), (batch::REFUSED, invalid));
    assert!(detail.contains("truncated: record ends early"), "{detail}");
    let (rc, _, detail) = refusal(&assemble(vec![pass(
        7,
        1,
        0,
        0,
        0,
        vec![],
        vec![step(Some(nan), None, vec![])],
    )]));
    assert_eq!(rc, batch::REFUSED);
    assert!(detail.contains("non-finite float"), "{detail}");
    let (rc, _, detail) = refusal(&good[..good.len() - 1]);
    assert_eq!(rc, batch::REFUSED);
    assert!(detail.contains("declared batch size exceeds"), "{detail}");
    // A decoder refusal is pure: the good batch still decodes afterwards.
    assert_eq!(decode(&good).unwrap().len(), 1);
    println!(
        "P3U0_CHECK {{\"check\":\"abi_decoder_whole_batch\",\"status\":\"pass\",\"cases\":{cases}}}",
    );
}

/// Frames one record under a 16-byte `DWG0` header.
fn assemble_record(record: Vec<u8>) -> Vec<u8> {
    assemble(vec![record])
}

/// Frames one record but declares `length` for it instead of its true size.
fn assemble_record_with_length(record: Vec<u8>, length: u32) -> Vec<u8> {
    let mut batch = assemble_record(record);
    batch[16..20].copy_from_slice(&length.to_le_bytes());
    batch
}

#[test]
fn abi_fact_queue_saturates_diagnostics_but_never_loss_or_completion() {
    use shim::batch::{Fact, FactQueue, MAX_PENDING_BYTES};
    let (completed, diagnostic, lost) = (
        batch::FACT_COMPLETED,
        batch::FACT_DIAGNOSTIC,
        batch::FACT_LOST,
    );
    let mut queue = FactQueue::default();
    let mut pushed = 0;
    while queue.dropped == 0 {
        queue.push(Fact::text(diagnostic, pushed, 1, 8, &"d".repeat(1000)));
        pushed += 1;
        assert!(pushed < 100_000);
    }
    assert!(queue.bytes <= MAX_PENDING_BYTES);
    // Completion only advances; loss latches once.
    queue.completed(5, 1);
    queue.completed(3, 1);
    queue.completed(5, 1);
    assert!(queue.lost(2, 1, "device destroyed".into()));
    assert!(!queue.lost(2, 1, "again".into()));
    let mut sink = Vec::new();
    let (written, needed) = queue.drain(usize::MAX, |at, record| land(&mut sink, at, record));
    assert_eq!((written, needed), (sink.len(), None));
    let facts = parse_facts(&sink);
    assert_eq!(
        facts.iter().filter(|f| f.kind == diagnostic).count(),
        (pushed - 1) as usize
    );
    let tail: Vec<u16> = facts.iter().rev().take(2).map(|f| f.kind).collect();
    assert_eq!(
        tail,
        [lost, completed],
        "loss and completion survive saturation"
    );
    let lost = facts.iter().find(|f| f.kind == batch::FACT_LOST).unwrap();
    assert_eq!(lost.lost_detail(), "device destroyed");
    // The watermark is emitted once per advance; then the queue is empty.
    queue.completed(9, 1);
    let (written, needed) = queue.drain(usize::MAX, |_, _| {});
    assert_eq!((written, needed), (batch::FACT_HEADER + 8, None));
    assert!(queue.is_empty());
    // Sequences are `[lo hi]` pairs: the high word carries past 2^32.
    let carried = parse_facts(&{
        let mut record = Vec::new();
        record.extend(completed.to_le_bytes());
        record.extend(0u16.to_le_bytes());
        record.u32(9).u32(0).u32(1).u32(8).u32(0xFFFF_FFFF).u32(1);
        record
    });
    assert_eq!(carried[0].sequence(), 1 << 32 | 0xFFFF_FFFF);
    println!(
        "P3U0_CHECK {{\"check\":\"abi_fact_queue_non_saturable\",\"status\":\"pass\",\"saturated_after\":{}}}",
        pushed - 1
    );
}

/// Lays a record into a sink at the offset `drain` names, as a caller's buffer would.
fn land(sink: &mut Vec<u8>, at: usize, record: &[u8]) {
    if sink.len() < at + record.len() {
        sink.resize(at + record.len(), 0);
    }
    sink[at..at + record.len()].copy_from_slice(record);
}

#[test]
fn abi_short_output_reports_the_required_length_and_consumes_nothing() {
    use shim::batch::{Fact, FactQueue};
    let refused = batch::FACT_REFUSED;
    let mut queue = FactQueue::default();
    queue.push(Fact::text(refused, 10, 1, 1, "abc"));
    queue.push(Fact::text(refused, 11, 1, 1, "de"));
    let (first, second) = (batch::FACT_HEADER + 6, batch::FACT_HEADER + 5);
    let mut sink = Vec::new();
    let mut all = Vec::new();
    // A caller bounds the valid range by `written`; the helper mimics that and keeps
    // what each call delivered.
    fn pull(
        queue: &mut shim::batch::FactQueue,
        sink: &mut Vec<u8>,
        all: &mut Vec<u8>,
        cap: usize,
    ) -> (usize, Option<usize>) {
        let (written, needed) = queue.drain(cap, |at, record| land(sink, at, record));
        sink.truncate(written);
        all.extend_from_slice(sink);
        (written, needed)
    }
    // Capacity zero measures the first record and copies nothing.
    assert_eq!(pull(&mut queue, &mut sink, &mut all, 0), (0, Some(first)));
    assert!(sink.is_empty());
    // One byte short of the first record: nothing of it is copied or consumed.
    assert_eq!(
        pull(&mut queue, &mut sink, &mut all, first - 1),
        (0, Some(first))
    );
    assert!(sink.is_empty());
    // Room for the first but not the second: whole records only.
    assert_eq!(
        pull(&mut queue, &mut sink, &mut all, first + 3),
        (first, Some(second))
    );
    assert_eq!(queue.pending.len(), 1);
    assert_eq!(
        pull(&mut queue, &mut sink, &mut all, second),
        (second, None)
    );
    assert!(queue.is_empty());
    let facts = parse_facts(&all);
    assert_eq!(
        facts.iter().map(|f| f.request).collect::<Vec<_>>(),
        [10, 11]
    );
    assert_eq!(
        (facts[0].detail(), facts[1].detail()),
        ("abc".into(), "de".into())
    );
    // Several records in one call each land at their own offset: none overwrites another.
    let mut queue = FactQueue::default();
    for (request, detail) in [(20u64, "first"), (21, "second-record"), (22, "t")] {
        queue.push(Fact::text(refused, request, 1, 1, detail));
    }
    sink.clear();
    let mut all = Vec::new();
    assert_eq!(
        pull(&mut queue, &mut sink, &mut all, usize::MAX),
        (sink.len(), None)
    );
    assert_eq!(sink, all, "one call, one contiguous range");
    let facts = parse_facts(&sink);
    assert_eq!(
        facts.iter().map(|f| f.request).collect::<Vec<_>>(),
        [20, 21, 22]
    );
    assert_eq!(
        facts.iter().map(kit::Fact::detail).collect::<Vec<_>>(),
        ["first", "second-record", "t"]
    );
    println!(
        "P3U0_CHECK {{\"check\":\"abi_short_output\",\"status\":\"pass\",\"cases\":5,\"records\":5}}"
    );
}

// ============================================================================
// Exercise 1: disjoint-mip passes over one texture; a sampled subresource that
// overlaps one the same pass writes is a definite refusal
// ============================================================================
#[test]
fn abi_disjoint_mip_same_texture_passes() {
    let mut lease = Lease::acquire(wgpu::Features::empty());
    let e = lease.epoch();
    const QUADRANTS: [[u8; 4]; 4] = [
        [200, 40, 20, 255],
        [40, 200, 20, 255],
        [20, 40, 200, 255],
        [180, 180, 180, 255],
    ];
    let mut mip0 = Vec::with_capacity(16 * 16 * 4);
    for y in 0..16 {
        for x in 0..16 {
            let quadrant = match (x < 8, y < 8) {
                (true, true) => 0,
                (false, true) => 1,
                (true, false) => 2,
                _ => 3,
            };
            mip0.extend(QUADRANTS[quadrant]);
        }
    }
    // Crossing 1: the texture with its mip-0 bytes, and a readback of the unwritten levels.
    let facts = lease.expect_ok(vec![
        texture(e, 1, 1, RGBA8, 16, 16, 3, COLOR_USAGE, 64, &mip0),
        readback(e, 2, SOURCE_TEXTURE, 0, 1, 1, 0, [0, 0, 8, 8], 0, 0, RGBA8),
        readback(e, 3, SOURCE_TEXTURE, 0, 1, 2, 0, [0, 0, 4, 4], 0, 0, RGBA8),
    ]);
    assert!(
        delivered(&facts, 2).2.iter().all(|&b| b == 0),
        "mip 1 starts zeroed"
    );
    assert!(
        delivered(&facts, 3).2.iter().all(|&b| b == 0),
        "mip 2 starts zeroed"
    );
    // Crossing 2: the program, two passes chained across disjoint mips of the SAME
    // texture, and both readbacks travel in one batch and one queue submission.
    let sample = |mip: u8| {
        op(8, "vs_main", "fs_main")
            .bind(bind_texture(1, 0, 1, mip, 1, 0))
            .bind(bind_sampler(1, 1, 1, 1, 0, 0, 1))
            .vertices(3)
    };
    let facts = lease.expect_ok(vec![
        program(
            e,
            4,
            8,
            DOWNSAMPLE_WGSL,
            &[[1, 0, 4, 2, 0, 0], [1, 1, 5, 2, 1, 0]],
            &[],
        ),
        pass(
            e,
            101,
            0,
            0,
            0,
            vec![],
            vec![
                step(
                    Some(color(false, 1, 1, CLEAR, STORE, [0.0; 4])),
                    None,
                    vec![sample(0)],
                ),
                step(
                    Some(color(false, 1, 2, CLEAR, STORE, [0.0; 4])),
                    None,
                    vec![sample(1)],
                ),
            ],
        ),
        readback(
            e,
            102,
            SOURCE_TEXTURE,
            0,
            1,
            1,
            0,
            [0, 0, 8, 8],
            0,
            0,
            RGBA8,
        ),
        readback(
            e,
            103,
            SOURCE_TEXTURE,
            0,
            1,
            2,
            0,
            [0, 0, 4, 4],
            0,
            0,
            RGBA8,
        ),
    ]);
    let (_, stride, bytes) = delivered(&facts, 102);
    assert_eq!(
        (stride, reported_stride(&facts, 102)),
        (32, 256),
        "delivery strips the 256-byte staging padding; the fact reports both"
    );
    assert_close(rgba(bytes, stride, 1, 1), QUADRANTS[0], 1, "mip1 TL");
    assert_close(rgba(bytes, stride, 6, 1), QUADRANTS[1], 1, "mip1 TR");
    assert_close(rgba(bytes, stride, 1, 6), QUADRANTS[2], 1, "mip1 BL");
    assert_close(rgba(bytes, stride, 6, 6), QUADRANTS[3], 1, "mip1 BR");
    let (_, stride, bytes) = delivered(&facts, 103);
    assert_close(rgba(bytes, stride, 0, 0), QUADRANTS[0], 1, "mip2 TL");
    assert_close(rgba(bytes, stride, 3, 0), QUADRANTS[1], 1, "mip2 TR");
    assert_close(rgba(bytes, stride, 0, 3), QUADRANTS[2], 1, "mip2 BL");
    assert_close(rgba(bytes, stride, 3, 3), QUADRANTS[3], 1, "mip2 BR");
    // Sampling a subresource the same pass writes refuses before dispatch.
    let overlaps = [
        (102u64, 1u8, 1u8, "the written mip itself"),
        (103, 0, 3, "a superset mip range"),
        (104, 0, 2, "a partially overlapping mip range"),
    ];
    for (request, base, mips, label) in overlaps {
        let detail = lease.expect_refused(
            vec![pass(
                e,
                request,
                0,
                0,
                0,
                vec![],
                vec![step(
                    Some(color(false, 1, 1, CLEAR, STORE, [0.0; 4])),
                    None,
                    vec![op(8, "vs_main", "fs_main")
                        .bind(bind_texture(1, 0, 1, base, mips, 0))
                        .bind(bind_sampler(1, 1, 1, 1, 0, 0, 1))
                        .vertices(3)],
                )],
            )],
            batch::REASON_VALIDATION,
            "overlapping sampled and writable",
        );
        println!("P3U0_TRACE {{\"event\":\"overlap_refused\",\"case\":\"{label}\",\"detail\":{detail:?}}}");
    }
    lease.finish(&[1, 8]);
    println!(
        "P3U0_CHECK {{\"check\":\"disjoint_mip_same_texture\",\"status\":\"pass\",\"cases\":5,\"disjoint_passes\":2,\"overlap_rejects\":3}}"
    );
}

// ============================================================================
// Exercise 2: depth-texture sampling round trip through a depth-only view
// ============================================================================
#[test]
fn abi_depth_texture_sampling_round_trip() {
    let mut lease = Lease::acquire(wgpu::Features::empty());
    let e = lease.epoch();
    let sample_depth = |target: u64| {
        op(14, "vs_main", "fs_main")
            .bind(bind_texture(1, 0, target, 0, 1, 1))
            .bind(bind_sampler(1, 1, 0, 0, 0, 0, 2))
            .vertices(3)
    };
    // Crossing 1: two textures and two programs, no queue work.
    lease.control(vec![
        texture(
            e,
            1,
            10,
            DEPTH24,
            64,
            64,
            1,
            batch::TEX_RENDER | batch::TEX_SAMPLED,
            256,
            &[],
        ),
        texture(e, 2, 16, RGBA8, 64, 64, 1, TARGET_USAGE, 256, &[]),
        program(e, 3, 13, DEPTH_WRITE_WGSL, &[], &[]),
        program(
            e,
            4,
            14,
            DEPTH_SAMPLE_WGSL,
            &[[1, 0, 4, 2, 2, 0], [1, 1, 5, 2, 2, 0]],
            &[],
        ),
    ]);
    // The active depth attachment cannot be sampled in the step that writes it.
    lease.expect_refused(
        vec![pass(
            e,
            200,
            0,
            0,
            0,
            vec![],
            vec![step(
                Some(color(false, 16, 0, CLEAR, STORE, [0.0; 4])),
                Some(depth(10, CLEAR, STORE, 1.0)),
                vec![sample_depth(10)],
            )],
        )],
        batch::REASON_VALIDATION,
        "overlapping sampled and writable",
    );
    // Crossing 2: the depth write, the depth sample into color and the readback.
    let facts = lease.expect_ok(vec![
        pass(
            e,
            201,
            0,
            0,
            0,
            vec![],
            vec![
                step(
                    None,
                    Some(depth(10, CLEAR, STORE, 1.0)),
                    vec![op(13, "vs_main", "").depth_state(2, 1).vertices(24)],
                ),
                step(
                    Some(color(false, 16, 0, CLEAR, STORE, [0.0, 0.0, 0.0, 1.0])),
                    None,
                    vec![sample_depth(10)],
                ),
            ],
        ),
        readback(
            e,
            202,
            SOURCE_TEXTURE,
            0,
            16,
            0,
            0,
            [0, 0, 64, 64],
            0,
            0,
            RGBA8,
        ),
    ]);
    let (_, stride, bytes) = delivered(&facts, 202);
    // Row 0 is the top of the framebuffer.
    let recovered = [
        rgba(bytes, stride, 32, 6),
        rgba(bytes, stride, 10, 24),
        rgba(bytes, stride, 10, 50),
        rgba(bytes, stride, 32, 40),
        rgba(bytes, stride, 54, 40),
    ];
    for (pixel, label) in recovered.iter().zip([
        "cleared top strip z=1.0",
        "left upper z=0.25",
        "left lower occluded z=0.25",
        "center z=0.50",
        "right z=0.75",
    ]) {
        let expected = [
            match label {
                l if l.contains("z=1.0") => 255,
                l if l.contains("0.25") => 64,
                l if l.contains("0.50") => 128,
                _ => 191,
            },
            0,
            0,
            255,
        ];
        assert_close(*pixel, expected, 1, label);
    }
    lease.finish(&[10, 13, 14, 16]);
    println!(
        "P3U0_CHECK {{\"check\":\"depth_texture_sampling\",\"status\":\"pass\",\"cases\":6,\"recovered_r\":{:?}}}",
        recovered.map(|p| p[0])
    );
}

// ============================================================================
// Exercise 3: dynamic uniform offsets, two draws in one submission, zero bleed
// ============================================================================
fn align_up(value: u32, alignment: u32) -> u32 {
    value.div_ceil(alignment) * alignment
}

fn write_snapshot(dst: &mut [u8], tx: f32, rgba: [f32; 4]) {
    // Column-major MVP: scale (0.3, 0.5, 1.0), translate (tx, 0, 0). The tail colour
    // sits at bytes 176..192, the end of the 192-byte snapshot.
    let mvp = [
        0.3, 0.0, 0.0, 0.0, 0.0, 0.5, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, tx, 0.0, 0.0, 1.0,
    ];
    dst[0..64].copy_from_slice(&floats_le(&mvp));
    dst[176..192].copy_from_slice(&floats_le(&rgba));
}

#[test]
fn abi_dynamic_uniform_offsets_two_draws() {
    let mut lease = Lease::acquire(wgpu::Features::empty());
    let e = lease.epoch();
    // The alignment arrives as a fact: `ready` carries the device limits.
    let min_uniform = lease.ready.uniform;
    assert!(
        min_uniform >= 32 && min_uniform.is_power_of_two(),
        "min_uniform_buffer_offset_alignment {min_uniform}"
    );
    let stride = align_up(192, min_uniform);
    let arena_size = u64::from(stride) * 2;
    let mut arena = vec![0u8; arena_size as usize];
    write_snapshot(&mut arena[0..192], -0.55, [0.9, 0.2, 0.1, 1.0]);
    let at = stride as usize;
    write_snapshot(&mut arena[at..at + 192], 0.55, [0.1, 0.8, 0.9, 1.0]);
    // Crossing 1: the arena holds both snapshots before anything samples it.
    lease.expect_ok(vec![
        buffer(
            e,
            1,
            20,
            batch::BUF_COPY_DST | batch::BUF_UNIFORM,
            arena_size,
            &arena,
        ),
        texture(e, 2, 22, RGBA8, 64, 64, 1, TARGET_USAGE, 256, &[]),
        program(e, 3, 21, DYN_UNIFORM_WGSL, &[[0, 0, 1, 3, 0, 1]], &[]),
    ]);
    let draw = |dynamic: u32| {
        op(21, "vs_main", "fs_main")
            .bind(bind_buffer(0, 0, 20, 0, dynamic, 192))
            .vertices(6)
    };
    let clear = [10.0 / 255.0, 20.0 / 255.0, 30.0 / 255.0, 1.0];
    let target =
        |draws: Vec<kit::Op>| step(Some(color(false, 22, 0, CLEAR, STORE, clear)), None, draws);
    // A misaligned dynamic offset is refused before dispatch.
    lease.expect_refused(
        vec![pass(e, 300, 0, 0, 0, vec![], vec![target(vec![draw(4)])])],
        batch::REASON_VALIDATION,
        "misaligned dynamic offset",
    );
    // Crossing 2: two draws in one step and one submission over one dynamic uniform.
    let facts = lease.expect_ok(vec![
        pass(
            e,
            301,
            0,
            0,
            0,
            vec![],
            vec![target(vec![draw(0), draw(stride)])],
        ),
        readback(
            e,
            302,
            SOURCE_TEXTURE,
            0,
            22,
            0,
            0,
            [0, 0, 64, 64],
            0,
            0,
            RGBA8,
        ),
    ]);
    let (_, stride_px, bytes) = delivered(&facts, 302);
    let pixels = [
        (
            rgba(bytes, stride_px, 14, 32),
            [230, 51, 26, 255],
            "draw0 left box",
        ),
        (
            rgba(bytes, stride_px, 50, 32),
            [26, 204, 230, 255],
            "draw1 right box",
        ),
        (
            rgba(bytes, stride_px, 32, 32),
            [10, 20, 30, 255],
            "untouched center gap",
        ),
    ];
    for (pixel, expected, label) in pixels {
        assert_close(pixel, expected, 1, label);
    }
    lease.finish(&[20, 21, 22]);
    println!(
        "P3U0_CHECK {{\"check\":\"dynamic_uniform_offsets_two_draws\",\"status\":\"pass\",\"cases\":4,\"stride\":{stride},\"draw0\":{:?},\"draw1\":{:?}}}",
        pixels[0].0, pixels[1].0
    );
}

// ============================================================================
// Exercise 4: a storage-buffer light list of 12 lights against a CPU Blinn-Phong oracle
// ============================================================================
#[derive(Clone, Copy)]
struct CpuLight {
    color: [f32; 3],
    intensity: f32,
    vector: [f32; 3],
    range: f32,
    /// 0 ambient, 1 directional, 2 point.
    kind: f32,
}

fn srgb_to_linear(c: [f32; 3]) -> [f32; 3] {
    c.map(|v| {
        if v <= 0.04045 {
            v / 12.92
        } else {
            ((v + 0.055) / 1.055).powf(2.4)
        }
    })
}

fn linear_to_srgb(c: [f32; 3]) -> [f32; 3] {
    c.map(|v| {
        let clamped = v.clamp(0.0, 1.0);
        if clamped <= 0.0031308 {
            12.92 * clamped
        } else {
            1.055 * clamped.powf(1.0 / 2.4) - 0.055
        }
    })
}

fn normalize3(v: [f32; 3]) -> [f32; 3] {
    let len = (v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).sqrt().max(1e-6);
    [v[0] / len, v[1] / len, v[2] / len]
}

fn dot3(a: [f32; 3], b: [f32; 3]) -> f32 {
    a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
}

fn cpu_shade_lights(
    world: [f32; 3],
    normal: [f32; 3],
    camera: [f32; 3],
    ks: [f32; 3],
    shininess: f32,
    lights: &[CpuLight],
) -> [u8; 4] {
    let n = normalize3(normal);
    let view = normalize3([
        camera[0] - world[0],
        camera[1] - world[1],
        camera[2] - world[2],
    ]);
    let mut diffuse = [0.0f32; 3];
    let mut specular = [0.0f32; 3];
    for l in lights {
        let lin = srgb_to_linear(l.color);
        let energy = [
            lin[0] * l.intensity,
            lin[1] * l.intensity,
            lin[2] * l.intensity,
        ];
        if l.kind == 0.0 {
            for k in 0..3 {
                diffuse[k] += energy[k];
            }
        } else {
            let (dir, atten) = if l.kind == 1.0 {
                (normalize3(l.vector), 1.0f32)
            } else {
                let delta = [
                    l.vector[0] - world[0],
                    l.vector[1] - world[1],
                    l.vector[2] - world[2],
                ];
                let dist = (delta[0] * delta[0] + delta[1] * delta[1] + delta[2] * delta[2]).sqrt();
                let falloff = (1.0 - dist / l.range.max(1e-6)).max(0.0);
                (normalize3(delta), falloff * falloff)
            };
            let ndl = dot3(n, dir).max(0.0);
            let half = normalize3([dir[0] + view[0], dir[1] + view[1], dir[2] + view[2]]);
            let spec = dot3(n, half).max(0.0).powf(shininess);
            for k in 0..3 {
                diffuse[k] += energy[k] * ndl * atten;
                specular[k] += energy[k] * spec * atten;
            }
        }
    }
    // Base albedo is white and emissive is off.
    let linear = [
        diffuse[0] + ks[0] * specular[0],
        diffuse[1] + ks[1] * specular[1],
        diffuse[2] + ks[2] * specular[2],
    ];
    let srgb = linear_to_srgb(linear);
    [
        (srgb[0] * 255.0).round() as u8,
        (srgb[1] * 255.0).round() as u8,
        (srgb[2] * 255.0).round() as u8,
        255,
    ]
}

#[test]
fn abi_storage_buffer_lights_gt8() {
    let mut lease = Lease::acquire(wgpu::Features::empty());
    let e = lease.epoch();
    let storage_align = lease.ready.storage as usize;
    assert!(
        storage_align >= 32 && storage_align.is_power_of_two(),
        "min_storage_buffer_offset_alignment {storage_align}"
    );
    // A flat quad in Packed12F layout facing +Z at z = 0 with a white vertex colour.
    let verts = floats_le(&[
        -1.0, -1.0, 0.0, 0.0, 1.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0, 1.0, //
        1.0, -1.0, 0.0, 1.0, 1.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0, 1.0, //
        1.0, 1.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0, 1.0, //
        -1.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0, 1.0,
    ]);
    let indices: Vec<u8> = [0u32, 1, 2, 0, 2, 3]
        .into_iter()
        .flat_map(|i| i.to_le_bytes())
        .collect();
    // Three identity matrices (MVP, model, inverse model).
    let mut matrices = vec![0u8; 256];
    for m in 0..3 {
        for diag in 0..4 {
            let at = m * 64 + diag * 20;
            matrices[at..at + 4].copy_from_slice(&1.0f32.to_le_bytes());
        }
    }
    let (camera, ks, shininess) = ([0.0f32, 0.0, 3.0], [0.3f32, 0.3, 0.3], 16.0f32);
    let mut lights = vec![CpuLight {
        color: [0.2, 0.2, 0.2],
        intensity: 0.15,
        vector: [0.0, 0.0, 0.0],
        range: 0.0,
        kind: 0.0,
    }];
    for _ in 0..7 {
        lights.push(CpuLight {
            color: [1.0, 0.0, 0.0],
            intensity: 0.03,
            vector: [0.0, 0.0, 1.0],
            range: 0.0,
            kind: 1.0,
        });
    }
    // Lights 8..11 sit past the legacy eight-light ceiling.
    lights.extend([
        CpuLight {
            color: [0.0, 1.0, 0.0],
            intensity: 0.35,
            vector: [0.3, 0.2, 1.0],
            range: 0.0,
            kind: 1.0,
        },
        CpuLight {
            color: [0.0, 0.2, 1.0],
            intensity: 0.65,
            vector: [-0.5, 0.0, 0.8],
            range: 2.5,
            kind: 2.0,
        },
        CpuLight {
            color: [0.0, 0.8, 0.9],
            intensity: 0.55,
            vector: [0.6, 0.3, 0.9],
            range: 2.5,
            kind: 2.0,
        },
        CpuLight {
            color: [0.9, 0.6, 0.1],
            intensity: 0.25,
            vector: [-0.2, -0.4, 1.0],
            range: 0.0,
            kind: 1.0,
        },
    ]);
    // The light segment starts at a nonzero aligned byte offset.
    let mut light_buf = vec![0u8; storage_align];
    light_buf.extend(floats_le(&[
        camera[0],
        camera[1],
        camera[2],
        lights.len() as f32,
        ks[0],
        ks[1],
        ks[2],
        shininess,
        0.0,
        0.0,
        0.0,
        // The shader lights only when this last header word is set.
        1.0,
    ]));
    for l in &lights {
        light_buf.extend(floats_le(&[
            l.color[0],
            l.color[1],
            l.color[2],
            l.intensity,
            l.vector[0],
            l.vector[1],
            l.vector[2],
            l.range,
            l.kind,
            0.0,
            0.0,
            0.0,
        ]));
    }
    let white = vec![255u8; 4 * 4 * 4];
    let wgsl = include_str!("../../../test/fixtures/postgraphics/p1/mesh-manual.wgsl");
    // One crossing: five resources, the program, the lit indexed draw and the readback.
    let lit = op(37, "vs_main", "fs_main")
        .depth_state(2, 1)
        .bind(bind_buffer(0, 0, 32, 0, 0, 192))
        .bind(bind_texture(1, 0, 34, 0, 1, 0))
        .bind(bind_sampler(1, 1, 1, 1, 0, 0, 1))
        .bind(bind_buffer(
            2,
            0,
            33,
            storage_align as u64,
            0,
            48 + 48 * lights.len() as u32,
        ))
        .vertex_buffer(vertex(0, 30, 0, verts.len() as u32))
        .indices(index(31, 0, indices.len() as u32), 4)
        .vertices(6);
    let facts = lease.expect_ok(vec![
        buffer(
            e,
            1,
            30,
            batch::BUF_COPY_SRC | batch::BUF_COPY_DST | batch::BUF_VERTEX,
            verts.len() as u64,
            &verts,
        ),
        buffer(
            e,
            2,
            31,
            batch::BUF_COPY_DST | batch::BUF_INDEX,
            indices.len() as u64,
            &indices,
        ),
        buffer(
            e,
            3,
            32,
            batch::BUF_COPY_DST | batch::BUF_UNIFORM,
            256,
            &matrices,
        ),
        buffer(
            e,
            4,
            33,
            batch::BUF_COPY_SRC | batch::BUF_COPY_DST | batch::BUF_STORAGE,
            light_buf.len() as u64,
            &light_buf,
        ),
        texture(
            e,
            5,
            34,
            RGBA8,
            4,
            4,
            1,
            batch::TEX_COPY_DST | batch::TEX_SAMPLED,
            16,
            &white,
        ),
        texture(e, 6, 38, DEPTH24, 64, 64, 1, batch::TEX_RENDER, 256, &[]),
        texture(e, 7, 39, RGBA8, 64, 64, 1, TARGET_USAGE, 256, &[]),
        program(
            e,
            8,
            37,
            &wgsl,
            &[
                [0, 0, 1, 3, 0, 0],
                [1, 0, 4, 2, 0, 0],
                [1, 1, 5, 2, 1, 0],
                [2, 0, 3, 3, 0, 0],
            ],
            &[VertexSpec::per_vertex(
                48,
                &[(0, 0, 3), (1, 12, 2), (2, 20, 3), (3, 32, 4)],
            )],
        ),
        pass(
            e,
            401,
            0,
            0,
            0,
            vec![],
            vec![step(
                Some(color(false, 39, 0, CLEAR, STORE, [0.0, 0.0, 0.0, 1.0])),
                Some(depth(38, CLEAR, STORE, 1.0)),
                vec![lit],
            )],
        ),
        readback(
            e,
            402,
            SOURCE_TEXTURE,
            0,
            39,
            0,
            0,
            [0, 0, 64, 64],
            0,
            0,
            RGBA8,
        ),
        // The uploads come back byte for byte: the bytes the GPU executed came from the
        // seam's own copy, not from anything the caller still holds.
        readback(
            e,
            403,
            SOURCE_BUFFER,
            0,
            30,
            0,
            0,
            [0, 0, 0, 0],
            0,
            verts.len() as u32,
            0,
        ),
        readback(
            e,
            404,
            SOURCE_BUFFER,
            0,
            33,
            0,
            0,
            [0, 0, 0, 0],
            0,
            light_buf.len() as u32,
            0,
        ),
    ]);
    assert_eq!(delivered(&facts, 403).2, verts.as_slice(), "vertex bytes");
    assert_eq!(
        delivered(&facts, 404).2,
        light_buf.as_slice(),
        "light bytes"
    );
    let (_, stride, bytes) = delivered(&facts, 402);
    let samples = [(16usize, 32usize), (32, 32), (48, 32), (48, 20), (16, 48)];
    let mut rows = Vec::new();
    for (px, py) in samples {
        // NDC y = +1 is framebuffer row 0.
        let world = [
            (px as f32 + 0.5) / 64.0 * 2.0 - 1.0,
            1.0 - (py as f32 + 0.5) / 64.0 * 2.0,
            0.0,
        ];
        let normal = [0.0, 0.0, 1.0];
        rows.push((
            (px, py),
            rgba(bytes, stride, px, py),
            cpu_shade_lights(world, normal, camera, ks, shininess, &lights),
            cpu_shade_lights(world, normal, camera, ks, shininess, &lights[..8]),
        ));
    }
    println!(
        "P3U0_TRACE {{\"event\":\"lights_samples\",\"rows\":{:?}}}",
        rows
    );
    let mut max_err = 0i16;
    for ((px, py), actual, full, eight) in rows {
        for c in 0..4 {
            max_err = max_err.max((i16::from(actual[c]) - i16::from(full[c])).abs());
        }
        assert_close(actual, full, 2, &format!("12-light shading at ({px},{py})"));
        // Falsifiability: lights 8..11 must have materially contributed.
        let green = (i16::from(actual[1]) - i16::from(eight[1])).abs();
        let blue = (i16::from(actual[2]) - i16::from(eight[2])).abs();
        assert!(
            green >= 50 || blue >= 50,
            "lights past 8 did not materially affect ({px},{py}): actual={actual:?} eight={eight:?}"
        );
    }
    lease.finish(&[30, 31, 32, 33, 34, 37, 38, 39]);
    println!(
        "P3U0_CHECK {{\"check\":\"storage_buffer_lights_gt8\",\"status\":\"pass\",\"lights\":12,\"samples\":5,\"max_channel_err\":{max_err}}}"
    );
}

// ============================================================================
// Exercise 5: non-sRGB UNORM blending on an 8-bit target
// ============================================================================
#[test]
fn abi_non_srgb_unorm_blending() {
    let mut lease = Lease::acquire(wgpu::Features::empty());
    let e = lease.epoch();
    // One crossing: both programs, both targets, the two blended passes and both readbacks.
    let facts = lease.expect_ok(vec![
        program(e, 1, 40, HALF_WHITE_WGSL, &[], &[]),
        program(e, 2, 41, HALF_RED_WGSL, &[], &[]),
        texture(e, 3, 42, RGBA8, 16, 16, 1, TARGET_USAGE, 64, &[]),
        texture(e, 4, 55, RGBA8, 64, 64, 1, TARGET_USAGE, 256, &[]),
        pass(
            e,
            501,
            0,
            0,
            0,
            vec![],
            vec![
                // Half white over opaque black.
                step(
                    Some(color(false, 55, 0, CLEAR, STORE, [0.0, 0.0, 0.0, 1.0])),
                    None,
                    vec![op(40, "vs_main", "fs_main").blending(1).vertices(3)],
                ),
                // Half red over transparent black: checks the alpha source factor.
                step(
                    Some(color(false, 42, 0, CLEAR, STORE, [0.0; 4])),
                    None,
                    vec![op(41, "vs_main", "fs_main").blending(1).vertices(3)],
                ),
            ],
        ),
        readback(
            e,
            502,
            SOURCE_TEXTURE,
            0,
            55,
            0,
            0,
            [0, 0, 64, 64],
            0,
            0,
            RGBA8,
        ),
        readback(
            e,
            503,
            SOURCE_TEXTURE,
            0,
            42,
            0,
            0,
            [0, 0, 16, 16],
            0,
            0,
            RGBA8,
        ),
    ]);
    let (_, stride, bytes) = delivered(&facts, 502);
    let white = rgba(bytes, stride, 32, 32);
    for (c, &channel) in white[..3].iter().enumerate() {
        let normalized = f32::from(channel) / 255.0;
        assert!(
            (normalized - 0.5).abs() <= 1.0 / 255.0 + 1e-6,
            "half-white UNORM channel {c}: got {channel} ({normalized:.4}), expected 0.5 +/- 1/255, not ~0.735"
        );
    }
    assert_eq!(
        white[3], 255,
        "opaque destination alpha stays 255: {white:?}"
    );
    let (_, stride, bytes) = delivered(&facts, 503);
    let red = rgba(bytes, stride, 8, 8);
    assert_close(red, [128, 0, 0, 128], 1, "alpha source factor is One");
    assert!(
        red[3] > 100,
        "alpha source factor must be One (~128), not SrcAlpha (~64): {red:?}"
    );
    lease.finish(&[40, 41, 42, 55]);
    println!(
        "P3U0_CHECK {{\"check\":\"non_srgb_unorm_blending\",\"status\":\"pass\",\"cases\":2,\"half_white_over_black\":{white:?},\"half_red_over_transparent\":{red:?}}}"
    );
}

// ============================================================================
// Exercise 6: the HDR format matrix. Missing float32 features are `ready` capability
// data, so the refusals are `unsupported` and never a silent substitution
// ============================================================================
fn cap(formats: &[(u8, u8); 12], format: u8) -> u8 {
    formats.iter().find(|(code, _)| *code == format).unwrap().1
}

#[test]
fn abi_hdr_format_matrix() {
    const ALL: u8 = batch::CAP_RENDER | batch::CAP_BLEND | batch::CAP_FILTER;
    // --- Phase A: the default-feature context ---
    let (f16_caps, f32_caps, supported);
    {
        let mut lease = Lease::acquire(wgpu::Features::empty());
        let e = lease.epoch();
        let formats = lease.ready.formats;
        supported = lease.ready.supported;
        f16_caps = cap(&formats, RGBA16F);
        f32_caps = cap(&formats, RGBA32F);
        assert_eq!(
            f16_caps & ALL,
            ALL,
            "rgba16float is renderable, blendable and filterable"
        );
        assert_eq!(
            f32_caps & ALL,
            batch::CAP_RENDER,
            "rgba32float without float32 features is renderable only"
        );
        assert_eq!(
            lease.ready.features,
            [0, 0],
            "the default context enables no optional feature"
        );
        // Crossing 1: both HDR textures, the 8-bit target, three programs, a two-step pass and two readbacks.
        let facts = lease.expect_ok(vec![
            texture(e, 1, 50, RGBA16F, 16, 16, 1, COLOR_USAGE, 64, &[]),
            texture(e, 2, 51, RGBA32F, 16, 16, 1, COLOR_USAGE, 64, &[]),
            texture(e, 3, 59, RGBA8, 16, 16, 1, TARGET_USAGE, 64, &[]),
            program(e, 4, 55, HDR_BLEND_WGSL, &[], &[]),
            program(
                e,
                5,
                56,
                HDR_SAMPLE_SCALE_WGSL,
                &[[1, 0, 4, 2, 0, 0], [1, 1, 5, 2, 1, 0]],
                &[],
            ),
            program(e, 6, 58, HDR_SOLID_WGSL, &[], &[]),
            pass(
                e,
                601,
                0,
                0,
                0,
                vec![],
                vec![
                    step(
                        Some(color(false, 50, 0, CLEAR, STORE, [0.0, 0.0, 0.0, 1.0])),
                        None,
                        vec![op(55, "vs_main", "fs_main").blending(1).vertices(3)],
                    ),
                    step(
                        Some(color(false, 59, 0, CLEAR, STORE, [0.0, 0.0, 0.0, 1.0])),
                        None,
                        vec![op(56, "vs_main", "fs_main")
                            .bind(bind_texture(1, 0, 50, 0, 1, 0))
                            .bind(bind_sampler(1, 1, 1, 1, 0, 0, 1))
                            .vertices(3)],
                    ),
                ],
            ),
            readback(
                e,
                602,
                SOURCE_TEXTURE,
                0,
                50,
                0,
                0,
                [0, 0, 16, 16],
                0,
                0,
                RGBA16F,
            ),
            readback(
                e,
                603,
                SOURCE_TEXTURE,
                0,
                59,
                0,
                0,
                [0, 0, 16, 16],
                0,
                0,
                RGBA8,
            ),
        ]);
        let (format, stride, bytes) = delivered(&facts, 602);
        assert_eq!(format, RGBA16F);
        // (4, 2, 0.5) at alpha 0.5 over opaque black is (2.0, 1.0, 0.25, 1.0), read back as f16.
        let f16 = texel(bytes, stride, 8, 8, 8);
        let blended: Vec<f32> = [0, 2, 4, 6]
            .iter()
            .map(|o| f16_to_f32(u16::from_le_bytes([f16[*o], f16[*o + 1]])))
            .collect();
        for (a, expected) in blended.iter().zip([2.0f32, 1.0, 0.25, 1.0]) {
            assert!(
                (a - expected).abs() <= 0.01,
                "rgba16f blend mismatch: {blended:?}"
            );
        }
        let (_, stride, bytes) = delivered(&facts, 603);
        assert_close(
            rgba(bytes, stride, 8, 8),
            [128, 64, 16, 255],
            1,
            "filtered rgba16f keeps HDR > 1.0",
        );
        // Blending rgba32float without FLOAT32_BLENDABLE refuses, and names the feature.
        lease.expect_refused(
            vec![pass(
                e,
                604,
                0,
                0,
                0,
                vec![],
                vec![step(
                    Some(color(false, 51, 0, CLEAR, STORE, [0.0; 4])),
                    None,
                    vec![op(55, "vs_main", "fs_main").blending(1).vertices(3)],
                )],
            )],
            batch::REASON_UNSUPPORTED,
            "FLOAT32_BLENDABLE",
        );
        // Without blending the same target renders and keeps exact f32 HDR.
        let facts = lease.expect_ok(vec![
            pass(
                e,
                605,
                0,
                0,
                0,
                vec![],
                vec![fullscreen(58, "fs_main", 51, [0.0, 0.0, 0.0, 1.0])],
            ),
            readback(
                e,
                606,
                SOURCE_TEXTURE,
                0,
                51,
                0,
                0,
                [0, 0, 16, 16],
                0,
                0,
                RGBA32F,
            ),
        ]);
        let (_, stride, bytes) = delivered(&facts, 606);
        let exact: Vec<f32> = [0, 4, 8, 12]
            .iter()
            .map(|o| {
                f32::from_le_bytes(
                    texel(bytes, stride, 16, 8, 8)[*o..*o + 4]
                        .try_into()
                        .unwrap(),
                )
            })
            .collect();
        for (a, expected) in exact.iter().zip([3.5f32, 1.25, 0.125, 1.0]) {
            assert!(
                (a - expected).abs() <= 1e-5,
                "rgba32f render mismatch: {exact:?}"
            );
        }
        // Filtering rgba32float without FLOAT32_FILTERABLE refuses, and names the feature.
        lease.expect_refused(
            vec![pass(
                e,
                607,
                0,
                0,
                0,
                vec![],
                vec![step(
                    Some(color(false, 59, 0, CLEAR, STORE, [0.0; 4])),
                    None,
                    vec![op(56, "vs_main", "fs_main")
                        .bind(bind_texture(1, 0, 51, 0, 1, 0))
                        .bind(bind_sampler(1, 1, 1, 1, 0, 0, 1))
                        .vertices(3)],
                )],
            )],
            batch::REASON_UNSUPPORTED,
            "FLOAT32_FILTERABLE",
        );
        lease.finish(&[50, 51, 55, 56, 58, 59]);
    }
    // --- Phase B: FLOAT32_BLENDABLE ---
    let blend_status = match Lease::acquire_optional(wgpu::Features::FLOAT32_BLENDABLE, supported) {
        Some(mut lease) => {
            let e = lease.epoch();
            let formats = lease.ready.formats;
            assert_eq!(
                cap(&formats, RGBA32F) & (batch::CAP_RENDER | batch::CAP_BLEND),
                batch::CAP_RENDER | batch::CAP_BLEND,
                "`ready` advertises rgba32float blendable"
            );
            let facts = lease.expect_ok(vec![
                texture(e, 1, 1, RGBA32F, 16, 16, 1, TARGET_USAGE, 64, &[]),
                program(e, 2, 2, HDR_BLEND_WGSL, &[], &[]),
                pass(
                    e,
                    701,
                    0,
                    0,
                    0,
                    vec![],
                    vec![step(
                        Some(color(false, 1, 0, CLEAR, STORE, [0.0, 0.0, 0.0, 1.0])),
                        None,
                        vec![op(2, "vs_main", "fs_main").blending(1).vertices(3)],
                    )],
                ),
                readback(
                    e,
                    702,
                    SOURCE_TEXTURE,
                    0,
                    1,
                    0,
                    0,
                    [0, 0, 16, 16],
                    0,
                    0,
                    RGBA32F,
                ),
            ]);
            let (_, stride, bytes) = delivered(&facts, 702);
            let blended: Vec<f32> = [0, 4, 8, 12]
                .iter()
                .map(|o| {
                    f32::from_le_bytes(
                        texel(bytes, stride, 16, 8, 8)[*o..*o + 4]
                            .try_into()
                            .unwrap(),
                    )
                })
                .collect();
            for (a, expected) in blended.iter().zip([2.0f32, 1.0, 0.25, 1.0]) {
                assert!(
                    (a - expected).abs() <= 1e-4,
                    "FLOAT32_BLENDABLE blend mismatch: {blended:?}"
                );
            }
            lease.finish(&[1, 2]);
            "enabled_and_verified"
        }
        None => "adapter_unsupported",
    };
    // --- Phase C: FLOAT32_FILTERABLE ---
    let filter_status = match Lease::acquire_optional(wgpu::Features::FLOAT32_FILTERABLE, supported)
    {
        Some(mut lease) => {
            let e = lease.epoch();
            let formats = lease.ready.formats;
            assert_eq!(
                cap(&formats, RGBA32F) & (batch::CAP_RENDER | batch::CAP_FILTER),
                batch::CAP_RENDER | batch::CAP_FILTER,
                "`ready` advertises rgba32float filterable"
            );
            let facts = lease.expect_ok(vec![
                texture(e, 1, 1, RGBA32F, 16, 16, 1, COLOR_USAGE, 64, &[]),
                texture(e, 2, 2, RGBA8, 16, 16, 1, TARGET_USAGE, 64, &[]),
                program(e, 3, 3, HDR_SOLID_WGSL, &[], &[]),
                program(
                    e,
                    4,
                    4,
                    HDR_SAMPLE_SCALE_WGSL,
                    &[[1, 0, 4, 2, 0, 0], [1, 1, 5, 2, 1, 0]],
                    &[],
                ),
                pass(
                    e,
                    801,
                    0,
                    0,
                    0,
                    vec![],
                    vec![
                        fullscreen(3, "fs_main", 1, [0.0; 4]),
                        step(
                            Some(color(false, 2, 0, CLEAR, STORE, [0.0; 4])),
                            None,
                            vec![op(4, "vs_main", "fs_main")
                                .bind(bind_texture(1, 0, 1, 0, 1, 0))
                                .bind(bind_sampler(1, 1, 1, 1, 0, 0, 1))
                                .vertices(3)],
                        ),
                    ],
                ),
                readback(
                    e,
                    802,
                    SOURCE_TEXTURE,
                    0,
                    2,
                    0,
                    0,
                    [0, 0, 16, 16],
                    0,
                    0,
                    RGBA8,
                ),
            ]);
            let (_, stride, bytes) = delivered(&facts, 802);
            // (3.5, 1.25, 0.125) * 0.25 = (0.875, 0.3125, 0.03125).
            assert_close(
                rgba(bytes, stride, 8, 8),
                [223, 80, 8, 255],
                1,
                "FLOAT32_FILTERABLE sample",
            );
            lease.finish(&[1, 2, 3, 4]);
            "enabled_and_verified"
        }
        None => "adapter_unsupported",
    };
    println!(
        "P3U0_CHECK {{\"check\":\"hdr_format_matrix\",\"status\":\"pass\",\"rgba16f_caps\":{f16_caps},\"rgba32f_default_caps\":{f32_caps},\"float32_blendable\":\"{blend_status}\",\"float32_filterable\":\"{filter_status}\"}}"
    );
}

// ============================================================================
// Context isolation: names and epochs are scoped to one opaque context
// ============================================================================
#[test]
fn abi_contexts_are_isolated() {
    let mut first = Lease::acquire(wgpu::Features::empty());
    let e1 = first.epoch();
    first.control(vec![texture(
        e1,
        1,
        500,
        RGBA8,
        4,
        4,
        1,
        TARGET_USAGE,
        16,
        &[],
    )]);
    let second_features = [
        wgpu::Features::FLOAT32_BLENDABLE,
        wgpu::Features::FLOAT32_FILTERABLE,
        wgpu::Features::DEPTH_CLIP_CONTROL,
        wgpu::Features::INDIRECT_FIRST_INSTANCE,
    ]
    .into_iter()
    .find(|feature| supports(first.ready.supported, *feature))
    .expect("context isolation needs a second supported feature set");
    let mut second = Lease::acquire(second_features);
    let e2 = second.epoch();
    assert_ne!(e1, e2, "each context is its own epoch");
    // The name 500 exists only in the first context's table.
    second.expect_refused(
        vec![pass(
            e2,
            1,
            0,
            0,
            0,
            vec![],
            vec![step(
                Some(color(false, 500, 0, CLEAR, STORE, [0.0; 4])),
                None,
                vec![op(1, "vs_main", "fs_main")],
            )],
        )],
        batch::REASON_INVALID,
        "unknown resource 500",
    );
    // The epoch is a fact, not a caller choice: a command from another epoch is stale.
    second.expect_refused(
        vec![texture(e1, 2, 501, RGBA8, 4, 4, 1, TARGET_USAGE, 16, &[])],
        batch::REASON_STALE,
        "epoch",
    );
    first.expect_refused(
        vec![texture(e2, 2, 502, RGBA8, 4, 4, 1, TARGET_USAGE, 16, &[])],
        batch::REASON_STALE,
        "epoch",
    );
    first.finish(&[500]);
    second.finish(&[]);
    println!(
        "P3U0_CHECK {{\"check\":\"context_isolation\",\"status\":\"pass\",\"cases\":3,\"epochs\":{e1}}}"
    );
}

// ============================================================================
// Path choice, planes versus external: NV12 as R8 + RG8 planes and P010 as R16Uint
// planes, uploaded and converted on the device against an independent binary64 oracle
// ============================================================================
const NV12_WGSL: &str = r#"
@group(0) @binding(0) var y_tex: texture_2d<f32>;
@group(0) @binding(1) var uv_tex: texture_2d<f32>;
@group(0) @binding(2) var bilinear: sampler;
struct VsOut { @builtin(position) pos: vec4<f32>, @location(0) uv: vec2<f32> };
@vertex fn vs_main(@builtin(vertex_index) i: u32) -> VsOut {
    var p = array<vec2<f32>, 3>(vec2(-1.0, -1.0), vec2(3.0, -1.0), vec2(-1.0, 3.0));
    var uv = array<vec2<f32>, 3>(vec2(0.0, 1.0), vec2(2.0, 1.0), vec2(0.0, -1.0));
    return VsOut(vec4(p[i], 0.0, 1.0), uv[i]);
}
fn expand(v: f32) -> f32 { return (v - 16.0 / 255.0) * (255.0 / 219.0); }
fn neutral(v: f32) -> f32 { return (v - 128.0 / 255.0) * (255.0 / 224.0); }
@fragment fn fs_main(in: VsOut) -> @location(0) vec4<f32> {
    let y = expand(textureSample(y_tex, bilinear, in.uv).r);
    // Center-sited chroma: a sample sits between the four luma pixels it covers. That is
    // exactly a bilinear fetch of the chroma plane at the luma pixel centre, because a
    // texel's centre is half a texel in from its corner.
    let chroma = textureSample(uv_tex, bilinear, in.uv).rg;
    let cb = neutral(chroma.x);
    let cr = neutral(chroma.y);
    let rgb = vec3<f32>(y + 1.5748 * cr, y - 0.1873 * cb - 0.4681 * cr, y + 1.8556 * cb);
    return vec4<f32>(clamp(rgb, vec3<f32>(0.0), vec3<f32>(1.0)), 1.0);
}
"#;

const P010_WGSL: &str = r#"
@group(0) @binding(0) var y_tex: texture_2d<u32>;
@group(0) @binding(1) var uv_tex: texture_2d<u32>;
struct VsOut { @builtin(position) pos: vec4<f32>, @location(0) uv: vec2<f32> };
@vertex fn vs_main(@builtin(vertex_index) i: u32) -> VsOut {
    var p = array<vec2<f32>, 3>(vec2(-1.0, -1.0), vec2(3.0, -1.0), vec2(-1.0, 3.0));
    var uv = array<vec2<f32>, 3>(vec2(0.0, 1.0), vec2(2.0, 1.0), vec2(0.0, -1.0));
    return VsOut(vec4(p[i], 0.0, 1.0), uv[i]);
}
// A 10-bit code rides in bits 15:6 of each u16 word.
fn expand(v: u32) -> f32 { return (f32(v >> 6u) - 64.0) * (1023.0 / 876.0); }
@fragment fn fs_main(in: VsOut) -> @location(0) vec4<f32> {
    let size = textureDimensions(y_tex);
    let scaled = in.uv * vec2<f32>(size);
    let px = vec2<i32>(floor(scaled));
    let y = expand(textureLoad(y_tex, px, 0).r);
    // Top-left siting: one chroma sample covers the 2x2 luma block. Cb and Cr are
    // adjacent u16 texels of the same plane.
    let block = px / vec2<i32>(2, 2);
    let c = block * vec2<i32>(2, 1);
    let next = vec2<i32>(1, 0);
    let cb = f32(textureLoad(uv_tex, c, 0).r >> 6u) - 512.0;
    let cr = f32(textureLoad(uv_tex, c + next, 0).r >> 6u) - 512.0;
    let rgb = vec3<f32>(y + 1.5748 * cr, y - 0.1873 * cb - 0.4681 * cr, y + 1.8556 * cb);
    return vec4<f32>(clamp(rgb / 1023.0, vec3<f32>(0.0), vec3<f32>(1.0)), 1.0);
}
"#;

/// Bilinear reconstruction of an interleaved two-channel plane at a fractional texel.
fn bilinear(plane: &[u8], width: usize, height: usize, tx: f64, ty: f64) -> (f64, f64) {
    let clamp = |v: isize, n: usize| v.clamp(0, n as isize - 1) as usize;
    let (x0, y0) = (tx.floor() as isize, ty.floor() as isize);
    let (fx, fy) = (tx - x0 as f64, ty - y0 as f64);
    let at = |x: isize, y: isize| -> [f64; 2] {
        let i = (clamp(y, height) * width + clamp(x, width)) * 2;
        [f64::from(plane[i]), f64::from(plane[i + 1])]
    };
    let (a, b, c, d) = (
        at(x0, y0),
        at(x0 + 1, y0),
        at(x0, y0 + 1),
        at(x0 + 1, y0 + 1),
    );
    let mix = |k: usize| {
        (a[k] * (1.0 - fx) + b[k] * fx) * (1.0 - fy) + (c[k] * (1.0 - fx) + d[k] * fx) * fy
    };
    (mix(0), mix(1))
}

/// Center-sited chroma of luma pixel `(x, y)`: the bilinear fetch at its centre lands
/// at `(v - 0.5) / 2` chroma texels, which is where the shader filters the plane.
fn chroma(plane: &[u8], width: usize, height: usize, x: usize, y: usize) -> (f64, f64) {
    let t = |v: usize| (f64::from(v as u32) - 0.5) / 2.0;
    bilinear(plane, width, height, t(x), t(y))
}

/// BT.709 limited range: the affine chain the shaders perform, in binary64.
fn yuv_to_rgb(y: f64, cb: f64, cr: f64, scale: f64) -> [u8; 4] {
    let rgb = [
        y + 1.5748 * cr,
        y - 0.1873 * cb - 0.4681 * cr,
        y + 1.8556 * cb,
    ];
    let mut out = [255u8; 4];
    for (channel, value) in out.iter_mut().zip(rgb) {
        *channel = (value / scale * 255.0).clamp(0.0, 255.0).round() as u8;
    }
    out
}

/// Repacks rows into `stride`-byte rows, the padded layout a fixture ships.
fn padded(rows: &[Vec<u8>], stride: usize) -> Vec<u8> {
    let mut data = vec![0u8; rows.len() * stride];
    for (r, row) in rows.iter().enumerate() {
        data[r * stride..r * stride + row.len()].copy_from_slice(row);
    }
    data
}

fn max_delta(actual: [u8; 4], expected: [u8; 4]) -> i16 {
    (0..4)
        .map(|c| (i16::from(actual[c]) - i16::from(expected[c])).abs())
        .max()
        .unwrap()
}

#[test]
fn abi_planes_nv12_and_p010() {
    let lease = Lease::acquire(wgpu::Features::empty());
    let supported = lease.ready.supported;
    check_planes(lease);
    if let Some(lease) =
        Lease::acquire_optional(wgpu::Features::UNRESTRICTED_BYTES_PER_ROW, supported)
    {
        check_planes(lease);
    }
}

fn check_planes(mut lease: Lease) {
    let tolerance = if std::env::var("JOLT_WGPU_EXPECT_WARP").as_deref() == Ok("1") {
        1
    } else {
        2
    };
    if std::env::var("JOLT_WGPU_EXPECT_WARP").as_deref() == Ok("1") {
        assert_eq!(
            lease.ready.backend, 3,
            "JOLT_WGPU_EXPECT_WARP set on a non-DX12 adapter"
        );
    }
    let e = lease.epoch();
    let external = lease.ready.external;
    let (w, h) = (8usize, 4usize);
    let plane_usage = batch::TEX_COPY_DST | batch::TEX_SAMPLED;
    // NV12: luma is R8 with tight 8-byte rows; chroma is interleaved RG8, 4x2.
    let luma: Vec<u8> = (0..h)
        .flat_map(|y| (0..w).map(move |x| (16 + (29 * x + 7 * y) % 200) as u8))
        .collect();
    let mut uv = Vec::new();
    for cy in 0..h / 2 {
        for cx in 0..w / 2 {
            uv.extend([(96 + 11 * cx + 5 * cy) as u8, (160 - 9 * cx + 6 * cy) as u8]);
        }
    }
    // One crossing: both planes, the target, the program, the conversion pass and the readback.
    let facts = lease.expect_ok(vec![
        texture(e, 1, 1, R8, 8, 4, 1, plane_usage, 8, &luma),
        texture(e, 2, 4, RG8, 4, 2, 1, plane_usage, 8, &uv),
        texture(e, 3, 2, RGBA8, 8, 4, 1, TARGET_USAGE, 32, &[]),
        program(
            e,
            4,
            3,
            NV12_WGSL,
            &[[0, 0, 4, 2, 0, 0], [0, 1, 4, 2, 0, 0], [0, 2, 5, 2, 1, 0]],
            &[],
        ),
        pass(
            e,
            5,
            0,
            0,
            0,
            vec![],
            vec![step(
                Some(color(false, 2, 0, CLEAR, STORE, [0.0; 4])),
                None,
                vec![op(3, "vs_main", "fs_main")
                    .bind(bind_texture(0, 0, 1, 0, 1, 0))
                    .bind(bind_texture(0, 1, 4, 0, 1, 0))
                    .bind(bind_sampler(0, 2, 1, 1, 0, 0, 1))
                    .vertices(3)],
            )],
        ),
        readback(e, 6, SOURCE_TEXTURE, 0, 2, 0, 0, [0, 0, 8, 4], 0, 0, RGBA8),
    ]);
    let (format, stride, bytes) = delivered(&facts, 6);
    assert_eq!(format, RGBA8);
    let mut nv12_worst = 0i16;
    let mut nv12_where = (0usize, 0usize, [0u8; 4], [0u8; 4]);
    for y in 0..h {
        for x in 0..w {
            let (cb, cr) = chroma(&uv, w / 2, h / 2, x, y);
            let expected = yuv_to_rgb(
                (f64::from(luma[y * w + x]) - 16.0) * 255.0 / 219.0,
                (cb - 128.0) * 255.0 / 224.0,
                (cr - 128.0) * 255.0 / 224.0,
                255.0,
            );
            let actual = rgba(bytes, stride, x, y);
            if max_delta(actual, expected) > nv12_worst {
                nv12_worst = max_delta(actual, expected);
                nv12_where = (x, y, actual, expected);
            }
        }
    }
    println!(
        "P3U0_TRACE {{\"event\":\"nv12_worst\",\"at\":{:?}}}",
        nv12_where
    );
    assert!(
        nv12_worst <= tolerance,
        "NV12 planes: max channel delta {nv12_worst} exceeds {tolerance}/255"
    );
    // P010: both planes are R16Uint with 10-bit codes in bits 15:6 and 256-byte padded rows.
    let y_codes: Vec<Vec<u16>> = (0..h)
        .map(|y| {
            (0..w)
                .map(|x| (64 + (97 * x + 31 * y) % 800) as u16)
                .collect()
        })
        .collect();
    let uv_codes: Vec<Vec<u16>> = (0..h / 2)
        .map(|cy| {
            (0..w / 2)
                .flat_map(|cx| {
                    let cb = 512 + (53 * cx + 29 * cy) % 300 - 150;
                    let cr = 512 + (41 * cx + 67 * cy) % 300 - 150;
                    [cb as u16, cr as u16]
                })
                .collect()
        })
        .collect();
    let packed = |codes: &[Vec<u16>]| -> Vec<Vec<u8>> {
        codes
            .iter()
            .map(|row| {
                row.iter()
                    .flat_map(|code| (code << 6).to_le_bytes())
                    .collect()
            })
            .collect()
    };
    let (y_rows, uv_rows) = (packed(&y_codes), packed(&uv_codes));
    let facts = lease.expect_ok(vec![
        texture(
            e,
            7,
            10,
            R16U,
            8,
            4,
            1,
            plane_usage,
            256,
            &padded(&y_rows, 256),
        ),
        texture(
            e,
            8,
            11,
            R16U,
            8,
            2,
            1,
            plane_usage,
            256,
            &padded(&uv_rows, 256),
        ),
        texture(e, 9, 12, RGBA8, 8, 4, 1, TARGET_USAGE, 32, &[]),
        program(
            e,
            10,
            13,
            P010_WGSL,
            &[[0, 0, 4, 2, 4, 0], [0, 1, 4, 2, 4, 0]],
            &[],
        ),
        pass(
            e,
            11,
            0,
            0,
            0,
            vec![],
            vec![step(
                Some(color(false, 12, 0, CLEAR, STORE, [0.0; 4])),
                None,
                vec![op(13, "vs_main", "fs_main")
                    .bind(bind_texture(0, 0, 10, 0, 1, 0))
                    .bind(bind_texture(0, 1, 11, 0, 1, 0))
                    .vertices(3)],
            )],
        ),
        readback(
            e,
            12,
            SOURCE_TEXTURE,
            0,
            12,
            0,
            0,
            [0, 0, 8, 4],
            0,
            0,
            RGBA8,
        ),
    ]);
    let (_, stride, bytes) = delivered(&facts, 12);
    let mut p010_worst = 0i16;
    for y in 0..h {
        for x in 0..w {
            let expected = yuv_to_rgb(
                (f64::from(y_codes[y][x]) - 64.0) * 1023.0 / 876.0,
                f64::from(uv_codes[y / 2][2 * (x / 2)]) - 512.0,
                f64::from(uv_codes[y / 2][2 * (x / 2) + 1]) - 512.0,
                1023.0,
            );
            p010_worst = p010_worst.max(max_delta(rgba(bytes, stride, x, y), expected));
        }
    }
    assert!(
        p010_worst <= tolerance,
        "P010 planes: max channel delta {p010_worst} exceeds {tolerance}/255"
    );
    lease.finish(&[1, 2, 3, 4, 10, 11, 12, 13]);
    println!(
        "P3U0_CHECK {{\"check\":\"planes_nv12_p010\",\"status\":\"pass\",\"nv12_max_delta\":{nv12_worst},\"p010_max_delta\":{p010_worst},\"external\":{external},\"external_texture_feature\":{},\"nv12_format_feature\":{},\"p010_format_feature\":{}}}",
        external & batch::EXT_EXTERNAL_TEXTURE != 0,
        external & batch::EXT_NV12_FEATURE != 0,
        external & batch::EXT_P010_FEATURE != 0
    );
}

// ============================================================================
// Path choice, depth readback: depth32float is a copy source on both backends, and a
// fragment blit of depth24plus into r32uint is the fallback that also works
// ============================================================================
#[test]
fn abi_depth_readback_paths() {
    let mut lease = Lease::acquire(wgpu::Features::empty());
    let e = lease.epoch();
    // depth24plus is a legal copy source for texture copies (wgpu's format table allows
    // COPY_SRC), but its depth aspect is opaque to the CPU. The seam refuses the readback
    // before dispatch, naming the capability that is missing, for either aspect.
    lease.control(vec![texture(
        e,
        1,
        60,
        DEPTH24,
        64,
        64,
        1,
        batch::TEX_COPY_SRC | batch::TEX_RENDER | batch::TEX_SAMPLED,
        256,
        &[],
    )]);
    for aspect in [0u8, 1] {
        lease.expect_refused(
            vec![readback(
                e,
                3,
                SOURCE_TEXTURE,
                0,
                60,
                0,
                aspect,
                [0, 0, 64, 64],
                0,
                0,
                DEPTH24,
            )],
            batch::REASON_UNSUPPORTED,
            "not CPU-readable",
        );
    }
    // Probe hook: hand the very copy to wgpu. Its own validator refuses it as well, on
    // this backend, which is the evidence behind the seam's up-front refusal.
    batch::RAW_DEPTH_COPY.store(true, std::sync::atomic::Ordering::Relaxed);
    let backend_refusal = lease.expect_refused(
        vec![readback(
            e,
            3,
            SOURCE_TEXTURE,
            0,
            60,
            0,
            0,
            [0, 0, 64, 64],
            0,
            0,
            DEPTH24,
        )],
        batch::REASON_VALIDATION,
        "wgpu rejected the batch",
    );
    batch::RAW_DEPTH_COPY.store(false, std::sync::atomic::Ordering::Relaxed);
    println!("P3U0_TRACE {{\"event\":\"depth24plus_copy_refused_by_wgpu\",\"detail\":{backend_refusal:?}}}");
    // Path A: depth32float, copied depth aspect to a staging buffer.
    let bands = |depth_id: u64| {
        step(
            None,
            Some(depth(depth_id, CLEAR, STORE, 1.0)),
            vec![op(13, "vs_main", "").depth_state(2, 1).vertices(24)],
        )
    };
    let facts = lease.expect_ok(vec![
        texture(
            e,
            4,
            61,
            DEPTH32F,
            64,
            64,
            1,
            batch::TEX_COPY_SRC | batch::TEX_RENDER,
            256,
            &[],
        ),
        program(e, 5, 13, DEPTH_WRITE_WGSL, &[], &[]),
        pass(e, 800, 0, 0, 0, vec![], vec![bands(61)]),
        readback(
            e,
            801,
            SOURCE_TEXTURE,
            0,
            61,
            0,
            1,
            [0, 0, 64, 64],
            0,
            0,
            DEPTH32F,
        ),
    ]);
    let (format, stride, bytes) = delivered(&facts, 801);
    assert_eq!(format, DEPTH32F);
    assert_eq!(reported_stride(&facts, 801), 256);
    let depth_at = |x: usize, y: usize| {
        f32::from_le_bytes(texel(bytes, stride, 4, x, y)[..4].try_into().unwrap())
    };
    let samples: [(usize, usize, f32, &str); 5] = [
        (32, 6, 1.0, "cleared top strip"),
        (10, 24, 0.25, "left band"),
        (10, 50, 0.25, "occluded quad keeps 0.25"),
        (32, 40, 0.5, "center band"),
        (54, 40, 0.75, "right band"),
    ];
    let mut worst32 = 0f32;
    for (x, y, expected, label) in samples {
        let actual = depth_at(x, y);
        worst32 = worst32.max((actual - expected).abs());
        assert!(
            (actual - expected).abs() <= 1e-6,
            "depth32float readback, {label}: {actual} vs {expected}"
        );
    }
    // Path B, the fallback: depth24plus sampled by a fragment, its bits written to r32uint.
    lease.control(vec![
        texture(
            e,
            6,
            62,
            DEPTH24,
            64,
            64,
            1,
            batch::TEX_RENDER | batch::TEX_SAMPLED,
            256,
            &[],
        ),
        texture(e, 7, 63, R32U, 64, 64, 1, TARGET_USAGE, 256, &[]),
        program(
            e,
            8,
            64,
            DEPTH_BLIT_WGSL,
            &[[1, 0, 4, 2, 2, 0], [1, 1, 5, 2, 2, 0]],
            &[],
        ),
    ]);
    let facts = lease.expect_ok(vec![
        pass(
            e,
            810,
            0,
            0,
            0,
            vec![],
            vec![
                bands(62),
                step(
                    Some(color(false, 63, 0, CLEAR, STORE, [0.0; 4])),
                    None,
                    vec![op(64, "vs_main", "fs_main")
                        .bind(bind_texture(1, 0, 62, 0, 1, 1))
                        .bind(bind_sampler(1, 1, 0, 0, 0, 0, 2))
                        .vertices(3)],
                ),
            ],
        ),
        readback(
            e,
            811,
            SOURCE_TEXTURE,
            0,
            63,
            0,
            0,
            [0, 0, 64, 64],
            0,
            0,
            R32U,
        ),
    ]);
    let (format, stride, bytes) = delivered(&facts, 811);
    assert_eq!(format, R32U);
    let mut worst24 = 0f32;
    for (x, y, expected, label) in samples {
        let bits = u32::from_le_bytes(texel(bytes, stride, 4, x, y)[..4].try_into().unwrap());
        let actual = f32::from_bits(bits);
        worst24 = worst24.max((actual - expected).abs());
        // depth24plus has no mandated representation: 24-bit UNORM quantizes to 6e-8.
        assert!(
            (actual - expected).abs() <= 1e-5,
            "depth24plus blit readback, {label}: {actual} vs {expected}"
        );
    }
    lease.finish(&[13, 60, 61, 62, 63, 64]);
    println!(
        "P3U0_CHECK {{\"check\":\"depth_readback_paths\",\"status\":\"pass\",\"depth32float_copy\":true,\"depth24plus_blit_r32uint\":true,\"depth24plus_copy\":false,\"max_abs_error_32float\":{worst32},\"max_abs_error_24plus_blit\":{worst24}}}"
    );
}

// ============================================================================
// ABI shape on a live context: pointer and length validation, status classification,
// an injected panic, presentation after acceptance, a capacity stall and release
// ============================================================================
const VERTEXED_WGSL: &str = r#"
@vertex fn vs_main(@location(0) p: vec2<f32>) -> @builtin(position) vec4<f32> {
    return vec4<f32>(p, 0.0, 1.0);
}
@fragment fn fs_main() -> @location(0) vec4<f32> {
    return vec4<f32>(1.0, 1.0, 1.0, 0.5);
}
"#;

/// A step that draws `program` over the texture `target`.
fn over(program: u64, target: u64) -> Vec<u8> {
    step(
        Some(color(false, target, 0, CLEAR, STORE, [0.0; 4])),
        None,
        vec![op(program, "vs_main", "fs_main").vertices(3)],
    )
}

#[test]
fn abi_pointer_length_and_status_classification() {
    let mut lease = Lease::acquire(wgpu::Features::empty());
    let e = lease.epoch();
    let before = lease.completed;
    let bytes = assemble(vec![buffer(e, 1, 1, batch::BUF_VERTEX, 64, &[])]);
    // Pointer and length are validated before anything is decoded.
    let rc = unsafe { batch::submit_batch(lease.ctx, std::ptr::null(), 16) };
    assert_eq!(rc, batch::INVALID_ARGUMENT);
    assert_eq!(
        batch::error_text(),
        "submit_batch: null batch or length out of range"
    );
    let rc = unsafe { batch::submit_batch(lease.ctx, bytes.as_ptr(), 0) };
    assert_eq!(rc, batch::REFUSED);
    assert!(batch::error_text().contains("empty batch"));
    let rc = unsafe { batch::submit_batch(lease.ctx, bytes.as_ptr(), batch::MAX_BATCH_BYTES + 1) };
    assert_eq!(rc, batch::INVALID_ARGUMENT);
    // An unknown handle is its own fault, distinct from a bad pointer.
    let rc = unsafe { batch::submit_batch(9999, bytes.as_ptr(), bytes.len()) };
    assert_eq!(rc, batch::INVALID_CONTEXT);
    // `poll_facts` validates its out parameters the same way. Capacity zero measures the
    // first pending record instead of copying it.
    let mut out = [0u8; 64];
    let mut written = u32::MAX;
    let (rc, copied) = poll(lease.ctx, &mut out[..0]);
    assert!(rc >= 0, "poll_facts failed ({rc}): {}", diagnostic());
    assert_eq!(copied, 0, "capacity zero copies nothing");
    let rc = unsafe { batch::poll_facts(lease.ctx, std::ptr::null_mut(), 16, &mut written) };
    assert_eq!(rc, batch::INVALID_ARGUMENT);
    let rc = unsafe { batch::poll_facts(lease.ctx, out.as_mut_ptr(), 16, std::ptr::null_mut()) };
    assert_eq!(rc, batch::INVALID_ARGUMENT);
    // Nothing but the refused empty batch's `refused` fact is pending, and nothing was submitted.
    let facts = lease.quiet();
    assert!(
        !facts.is_empty()
            && facts
                .iter()
                .all(|f| f.kind == batch::FACT_REFUSED && f.reason() == batch::REASON_INVALID),
        "the refused empty batch reports one refusal: {:?}",
        kinds(&facts)
    );
    assert_eq!(lease.completed, before);
    // Usage and budget faults classify as invalid or capacity before dispatch.
    lease.expect_refused(
        vec![buffer(e, 1, 1, 0, 64, &[])],
        batch::REASON_INVALID,
        "bad-enum: buffer usage",
    );
    lease.expect_refused(
        vec![buffer(e, 1, 1, 128, 64, &[])],
        batch::REASON_INVALID,
        "bad-enum: buffer usage",
    );
    lease.expect_refused(
        vec![texture(e, 1, 1, RGBA8, 4, 4, 1, 0, 16, &[])],
        batch::REASON_INVALID,
        "bad-enum: texture usage",
    );
    lease.expect_refused(
        vec![buffer(e, 1, 1, batch::BUF_VERTEX, 0, &[])],
        batch::REASON_CAPACITY,
        "buffer size is zero",
    );
    lease.expect_refused(
        vec![program(e, 1, 1, "fn broken( {", &[], &[])],
        batch::REASON_INVALID,
        "",
    );
    // A depth texture, a color target and a vertex program, no queue work.
    lease.control(vec![
        texture(
            e,
            1,
            6,
            DEPTH24,
            16,
            16,
            1,
            batch::TEX_COPY_DST | batch::TEX_RENDER,
            64,
            &[],
        ),
        texture(e, 2, 7, RGBA8, 16, 16, 1, TARGET_USAGE, 64, &[]),
        program(
            e,
            3,
            5,
            VERTEXED_WGSL,
            &[],
            &[VertexSpec::per_vertex(8, &[(0, 0, 2)])],
        ),
    ]);
    lease.expect_refused(
        vec![pass(e, 1, 0, 0, 0, vec![], vec![over(77, 7)])],
        batch::REASON_INVALID,
        "unknown resource 77",
    );
    // A depth upload is refused, never silently dropped.
    lease.expect_refused(
        vec![pass(
            e,
            1,
            0,
            0,
            0,
            vec![upload_texture(6, 0, [0, 0], [2, 2], 8, &[0u8; 16])],
            vec![over(5, 7)],
        )],
        batch::REASON_UNSUPPORTED,
        "depth or multisample upload unsupported",
    );
    // Release removes the name at once, even inside the batch that releases it.
    lease.expect_refused(
        vec![
            release(e, 1, 7),
            pass(e, 2, 0, 0, 0, vec![], vec![over(5, 7)]),
        ],
        batch::REASON_INVALID,
        "was released in this batch",
    );
    // ...and the same name can be put again in the same batch.
    lease.control(vec![
        release(e, 1, 5),
        buffer(e, 2, 5, batch::BUF_VERTEX, 64, &[]),
    ]);
    lease.finish(&[5, 6, 7]);
    println!("P3U0_CHECK {{\"check\":\"abi_status_classification\",\"status\":\"pass\"}}");
}

#[test]
fn abi_panic_is_contained_inside_the_boundary() {
    let mut lease = Lease::acquire(wgpu::Features::empty());
    let e = lease.epoch();
    let before = lease.completed;
    // Probe hook, pass flag bit 7: a panic inside the batch executor.
    let rc = lease.crossing(vec![pass(e, 1, PANIC, 0, 0, vec![], vec![over(1, 1)])]);
    assert_eq!(
        rc,
        batch::PANIC,
        "a panic becomes a status, never an unwind"
    );
    let saved = batch::error_text();
    assert!(
        saved.contains("injected batch panic") && saved.len() < batch::ERROR_CAP,
        "bounded diagnostic: {saved:?}"
    );
    // It submitted nothing and left nothing pending.
    assert!(lease.quiet().is_empty());
    assert_eq!(lease.completed, before);
    // The context is usable afterwards.
    lease.control(vec![buffer(e, 2, 1, batch::BUF_VERTEX, 64, &[])]);
    lease.finish(&[1]);
    println!(
        "P3U0_CHECK {{\"check\":\"abi_panic_contained\",\"status\":\"pass\",\"status_code\":{rc},\"diagnostic_bytes\":{}}}",
        saved.len()
    );
}

#[test]
fn abi_presentation_after_acceptance_and_surface_generation() {
    let mut lease = Lease::acquire(wgpu::Features::empty());
    let e = lease.epoch();
    // A host surface is bound to a symbolic slot. Only the offscreen kind is modelled.
    let mut blob = Vec::new();
    blob.u32(batch::ABI_VERSION).u8(1).u8(1).u32(0);
    blob.truncate(batch::SURFACE_DESCRIPTOR);
    assert_eq!(blob.len(), batch::SURFACE_DESCRIPTOR);
    let rc = unsafe { batch::attach_surface(lease.ctx, blob.as_ptr(), blob.len()) };
    assert_eq!(rc, batch::OK, "{}", diagnostic());
    // Attaching twice to one slot is refused.
    let rc = unsafe { batch::attach_surface(lease.ctx, blob.as_ptr(), blob.len()) };
    assert_eq!(rc, batch::INVALID_ARGUMENT);
    // Configure is in-band: `slot, generation, extent, format`.
    lease.control(vec![
        surface(e, 1, 1, 1, 1, 16, 16, RGBA8),
        program(e, 2, 3, HALF_WHITE_WGSL, &[], &[]),
    ]);
    let present = |request: u64, flags: u8, generation: u32| {
        pass(
            e,
            request,
            flags,
            1,
            generation,
            vec![],
            vec![step(
                Some(color(true, 0, 0, CLEAR, STORE, [0.0; 4])),
                None,
                vec![op(3, "vs_main", "fs_main").vertices(3)],
            )],
        )
    };
    // Probe hook, pass flag bit 6: presentation fails after the submit is known accepted.
    let facts = lease.expect_ok(vec![present(3, PRESENT | FAIL_PRESENT, 1)]);
    let shown = facts
        .iter()
        .find(|f| f.kind == batch::FACT_PRESENTED && f.request == 3)
        .expect("a presented fact");
    assert_eq!(shown.presented(), (1, 1, 3), "slot, generation, failed");
    assert!(
        facts
            .iter()
            .any(|f| f.kind == batch::FACT_SUBMITTED && f.request == 3),
        "a known submit stays accepted when presentation then fails: {:?}",
        kinds(&facts)
    );
    // A real present reports ok, and the surface is a readback source.
    let facts = lease.expect_ok(vec![
        present(4, PRESENT, 1),
        readback(e, 5, 0, 1, 0, 0, 0, [0, 0, 16, 16], 0, 0, RGBA8),
    ]);
    let shown = facts
        .iter()
        .find(|f| f.kind == batch::FACT_PRESENTED && f.request == 4)
        .expect("a presented fact");
    assert_eq!(shown.presented(), (1, 1, 1), "slot, generation, ok");
    let (_, stride, bytes) = delivered(&facts, 5);
    assert_close(
        rgba(bytes, stride, 8, 8),
        [255, 255, 255, 128],
        1,
        "surface readback",
    );
    // Reconfiguration strictly advances the generation; a late pass on the old one is stale.
    lease.control(vec![surface(e, 6, 1, 1, 2, 32, 16, RGBA8)]);
    lease.expect_refused(
        vec![present(7, PRESENT, 1)],
        batch::REASON_STALE,
        "generation 1",
    );
    lease.expect_refused(
        vec![surface(e, 8, 1, 1, 2, 32, 16, RGBA8)],
        batch::REASON_STALE,
        "does not exceed",
    );
    // Presenting needs the pass to name its slot and generation, on an attached slot.
    let to_surface =
        |ops: Vec<kit::Op>| step(Some(color(true, 0, 0, CLEAR, STORE, [0.0; 4])), None, ops);
    lease.expect_refused(
        vec![pass(
            e,
            9,
            PRESENT,
            0,
            0,
            vec![],
            vec![to_surface(vec![op(3, "vs_main", "fs_main").vertices(3)])],
        )],
        batch::REASON_INVALID,
        "slot and generation",
    );
    lease.expect_refused(
        vec![pass(e, 10, PRESENT, 7, 1, vec![], vec![to_surface(vec![])])],
        batch::REASON_INVALID,
        "no surface is attached to slot 7",
    );
    // In-band detach leaves the slot bound but unconfigured; the symbol frees the binding.
    lease.control(vec![surface(e, 11, 1, 2, 0, 0, 0, RGBA8)]);
    lease.expect_refused(
        vec![present(12, PRESENT, 2)],
        batch::REASON_STALE,
        "detached",
    );
    assert_eq!(unsafe { batch::detach_surface(lease.ctx, 1) }, batch::OK);
    assert_eq!(
        unsafe { batch::detach_surface(lease.ctx, 1) },
        batch::INVALID_ARGUMENT
    );
    lease.expect_refused(
        vec![surface(e, 13, 1, 1, 3, 16, 16, RGBA8)],
        batch::REASON_INVALID,
        "no surface is attached",
    );
    lease.finish(&[3]);
    println!(
        "P3U0_CHECK {{\"check\":\"abi_presentation_after_acceptance\",\"status\":\"pass\",\"cases\":9,\"failed_present_keeps_submit\":true}}"
    );
}

#[test]
fn abi_capacity_stall_drain_then_retry_the_identical_batch() {
    let mut lease = Lease::acquire(wgpu::Features::empty());
    let e = lease.epoch();
    // One 12 MiB readback is a single fact larger than the 8 MiB stall bound.
    let records = vec![
        texture(e, 1, 1, RGBA8, 2048, 1536, 1, TARGET_USAGE, 8192, &[]),
        readback(
            e,
            2,
            SOURCE_TEXTURE,
            0,
            1,
            0,
            0,
            [0, 0, 2048, 1536],
            0,
            0,
            RGBA8,
        ),
    ];
    let before = lease.completed;
    assert_eq!(
        lease.crossing(records.clone()),
        batch::OK,
        "{}",
        diagnostic()
    );
    // Poll with a small buffer until only the big record is left pending.
    let started = Instant::now();
    let pending_need = loop {
        let (rc, written) = poll(lease.ctx, &mut lease.buffer);
        lease.polls += 1;
        assert!(rc >= 0, "poll_facts failed ({rc}): {}", diagnostic());
        let polled = lease.buffer[..written].to_vec();
        lease.absorb(&polled);
        if rc as usize > 1 << 20 {
            break rc as usize;
        }
        assert!(
            started.elapsed() < SETTLE,
            "the readback never became pending"
        );
        std::thread::sleep(Duration::from_millis(1));
    };
    assert_eq!(
        pending_need,
        batch::FACT_HEADER + 29 + (12 << 20),
        "the pending record is the 12 MiB readback"
    );
    // Admission stalls: no fact is raised. The caller drains, then retries.
    let mut bytes = assemble(vec![release(e, 3, 1)]);
    let rc = unsafe { batch::submit_batch(lease.ctx, bytes.as_ptr(), bytes.len()) };
    bytes.fill(0xFF);
    assert_eq!(rc, batch::CAPACITY, "{}", diagnostic());
    assert!(batch::error_text().contains("retry the identical batch"));
    lease.buffer.resize(pending_need, 0);
    let (facts, _) = drain(lease.ctx, &mut lease.buffer);
    assert_eq!(
        kinds(&facts),
        [(batch::FACT_READBACK_READY, 2), (batch::FACT_COMPLETED, 0)],
        "the stalled call raised no fact of its own"
    );
    assert_eq!(delivered(&facts, 2).2.len(), 12 << 20);
    // The watermark queued behind the big record arrives with it.
    lease.see(&facts);
    // Retrying the identical batch is accepted and is one more submission.
    lease.expect_ok(records);
    assert_eq!(lease.completed, before + 2);
    lease.finish(&[1]);
    println!(
        "P3U0_CHECK {{\"check\":\"abi_capacity_stall\",\"status\":\"pass\",\"pending_bytes\":{},\"stall_bound\":{}}}",
        12 << 20,
        batch::STALL_PENDING_BYTES
    );
}
