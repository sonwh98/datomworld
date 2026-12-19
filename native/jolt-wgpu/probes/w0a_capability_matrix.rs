// Pre-freeze W0a native capability fixture matrix (docs/design/dao.postgraphics.wgpu.md §9).
// Includes the shim source directly to keep production crate-types strictly staticlib + cdylib.
// Production exports (18 ABI + 4 objc2 runtime globals) remain completely untouched.
#[allow(dead_code)]
#[path = "../src/lib.rs"]
mod shim;
use shim::*;
use std::{
    ops::RangeInclusive,
    sync::{Mutex, MutexGuard, OnceLock},
    time::Duration,
};

const WEBGPU_FEATURE_FLOAT32_FILTERABLE: u64 = 1 << 12;
const WEBGPU_FEATURE_FLOAT32_BLENDABLE: u64 = 1 << 13;

// One ABI context per feature set, shared by every test in this binary: a single wgpu
// Instance + Device + Queue created on first use and never destroyed. NVIDIA 580.196.07
// intermittently faults `vkCreateDevice` itself (kernel Xid 32/13/31, surfaced by the ABI as
// -5 "Parent device is lost") once a process starts cycling device lifetimes; per-test
// contexts paid 8 cycles per run here, and 14 of 40 measured runs on shiva went red. A
// `wgpu::Device` cannot change `required_features`, so the HDR matrix's FLOAT32_BLENDABLE /
// FLOAT32_FILTERABLE phases own one more shared context each. `ctx == -4` remembers a feature
// set the adapter refused. The contexts live in the shim's process-scoped registry until exit:
// no test thread ever drops a Device, so none can race NVIDIA's `atexit` teardown
// (gfx-rs/wgpu#8365).
struct Shared {
    features: u64,
    ctx: i64,
    w: u32,
    h: u32,
    attached: bool,
    // Cleared by `finish`; still set when that holder panicked before getting there.
    leased: bool,
}
static GPUS: OnceLock<Mutex<Vec<Shared>>> = OnceLock::new();

// Retries tolerated per context creation: a lost parent device is retried on a fresh Instance.
const CREATE_RETRIES: u32 = 3;

// Whole-test lease on the shared contexts: no two GPU tests interleave whatever
// `--test-threads` says (the ABI's `jolt_wgpu_last_error` diagnostic is process-scoped).
struct Gpu(MutexGuard<'static, Vec<Shared>>);

fn last_error() -> String {
    unsafe {
        let n = jolt_wgpu_last_error(std::ptr::null_mut(), 0);
        if n <= 0 {
            return String::new();
        }
        let mut b = vec![0u8; n as usize + 1];
        jolt_wgpu_last_error(b.as_mut_ptr(), b.len());
        String::from_utf8_lossy(&b[..n as usize]).into_owned()
    }
}

fn ok(rc: i64) {
    assert_eq!(rc, 0, "unexpected ABI error {rc}: {}", last_error());
}

fn context_cfg(features: u64) -> Vec<u8> {
    let mut b = Vec::with_capacity(24);
    b.extend(1u32.to_le_bytes()); // version = 1
    b.extend(0u32.to_le_bytes()); // flags = 0
    b.extend(features.to_le_bytes());
    b.extend(0u64.to_le_bytes()); // reserved = 0
    b
}

fn texture_desc(w: u32, h: u32, format: u16, usage: u16, mips: u32) -> Vec<u8> {
    let mut b = Vec::with_capacity(24);
    b.extend(1u32.to_le_bytes());
    b.extend(w.to_le_bytes());
    b.extend(h.to_le_bytes());
    b.extend(format.to_le_bytes());
    b.extend(usage.to_le_bytes());
    b.extend(mips.to_le_bytes());
    b.extend(1u32.to_le_bytes()); // sample_count = 1
    b
}

fn view_desc(base_mip: u32, mip_count: u32, aspect: u16) -> Vec<u8> {
    let mut b = Vec::with_capacity(16);
    b.extend(1u32.to_le_bytes());
    b.extend(base_mip.to_le_bytes());
    b.extend(mip_count.to_le_bytes());
    b.extend(aspect.to_le_bytes());
    b.extend(0u16.to_le_bytes()); // dimension = 2D
    b
}

fn sampler_desc(mag: u16, min: u16, mip: u16, address: u16) -> Vec<u8> {
    let mut b = Vec::with_capacity(14);
    b.extend(1u32.to_le_bytes());
    b.extend(mag.to_le_bytes());
    b.extend(min.to_le_bytes());
    b.extend(mip.to_le_bytes());
    b.extend(address.to_le_bytes());
    b.extend(0u16.to_le_bytes());
    b
}

fn pipeline_cfg(
    kind: u32,
    color_format: u8,
    depth_attachment: u8,
    depth_state: u8,
    texture_sample_kind: u8,
    wgsl: &str,
) -> Vec<u8> {
    let mut b = Vec::with_capacity(16 + wgsl.len());
    b.extend(1u32.to_le_bytes());
    b.extend(kind.to_le_bytes());
    b.extend([
        color_format,
        depth_attachment,
        depth_state,
        texture_sample_kind,
        0,
        0,
        0,
        0,
    ]);
    b.extend(wgsl.as_bytes());
    b
}

fn frame_header(req_id: u64) -> Vec<u8> {
    let mut b = Vec::with_capacity(12);
    b.extend(1u32.to_le_bytes());
    b.extend(req_id.to_le_bytes());
    b
}

#[allow(clippy::too_many_arguments)]
fn push_begin_pass(
    b: &mut Vec<u8>,
    color_id: i64,
    depth_id: i64,
    color_load: u8,
    color_store: u8,
    depth_load: u8,
    depth_store: u8,
    clear_rgba: [f32; 4],
    clear_depth: f32,
) {
    b.extend(1u16.to_le_bytes());
    b.extend(color_id.to_le_bytes());
    b.extend(depth_id.to_le_bytes());
    b.extend([color_load, color_store, depth_load, depth_store]);
    for c in clear_rgba {
        b.extend(c.to_le_bytes());
    }
    b.extend(clear_depth.to_le_bytes());
}

fn push_end_pass(b: &mut Vec<u8>) {
    b.extend(2u16.to_le_bytes());
}

fn push_bind_pipeline(b: &mut Vec<u8>, id: u64) {
    b.extend(5u16.to_le_bytes());
    b.extend(id.to_le_bytes());
}

fn push_bind_vertex(b: &mut Vec<u8>, id: u64, offset: u64) {
    b.extend(6u16.to_le_bytes());
    b.extend(id.to_le_bytes());
    b.extend(offset.to_le_bytes());
}

fn push_bind_index(b: &mut Vec<u8>, id: u64, fmt: u8, offset: u64) {
    b.extend(7u16.to_le_bytes());
    b.extend(id.to_le_bytes());
    b.push(fmt);
    b.extend(offset.to_le_bytes());
}

fn push_bind_uniforms(b: &mut Vec<u8>, id: u64, arena_offset: u32) {
    b.extend(8u16.to_le_bytes());
    b.extend(id.to_le_bytes());
    b.extend(arena_offset.to_le_bytes());
}

fn push_bind_texture(b: &mut Vec<u8>, slot: u8, view_id: u64, sampler_id: u64) {
    b.extend(9u16.to_le_bytes());
    b.push(slot);
    b.extend(view_id.to_le_bytes());
    b.extend(sampler_id.to_le_bytes());
}

fn push_bind_lights(b: &mut Vec<u8>, id: u64, offset: u32, count: u32) {
    b.extend(10u16.to_le_bytes());
    b.extend(id.to_le_bytes());
    b.extend(offset.to_le_bytes());
    b.extend(count.to_le_bytes());
}

fn push_draw(b: &mut Vec<u8>, vertex_count: u32, first_vertex: u32, instance_count: u32) {
    b.extend(11u16.to_le_bytes());
    b.extend(vertex_count.to_le_bytes());
    b.extend(first_vertex.to_le_bytes());
    b.extend(instance_count.to_le_bytes());
}

fn push_draw_indexed(
    b: &mut Vec<u8>,
    index_count: u32,
    first_index: u32,
    vertex_offset: i32,
    instance_count: u32,
) {
    b.extend(12u16.to_le_bytes());
    b.extend(index_count.to_le_bytes());
    b.extend(first_index.to_le_bytes());
    b.extend(vertex_offset.to_le_bytes());
    b.extend(instance_count.to_le_bytes());
}

fn lost(diagnostic: &str) -> bool {
    diagnostic.to_ascii_lowercase().contains("device is lost")
}

// `jolt_wgpu_create_context` on a fresh wgpu Instance. -4 = the adapter refused the feature
// set. A lost parent device is the driver fault described at `Shared`, not a test result.
unsafe fn create_context(features: u64) -> i64 {
    let cfg = context_cfg(features);
    let mut retries = 0;
    loop {
        let ctx = jolt_wgpu_create_context(cfg.as_ptr(), cfg.len());
        let diagnostic = last_error();
        if ctx > 0 || ctx == -4 || !lost(&diagnostic) || retries == CREATE_RETRIES {
            assert!(
                ctx > 0 || ctx == -4,
                "create_context failed ({ctx}): {diagnostic} (after {retries} device-lost retries)"
            );
            return ctx;
        }
        retries += 1;
        println!(
            r#"W0A_NOTE {{"event":"create_context_device_lost","features":{features:#x},"retry":{retries}/{CREATE_RETRIES}}}"#
        );
        std::thread::sleep(Duration::from_millis(250 * u64::from(retries)));
    }
}

// Wait until every submission retired, then prove the context holds no pending event. `wait`
// is the shim's `PollType::Wait` drain (capped at 30 s); `Err` carries its diagnostic.
fn settle(ctx: i64) -> Result<(), String> {
    let mut events = [0u8; 128];
    let rc = unsafe { jolt_wgpu_poll(ctx, 1, events.as_mut_ptr(), events.len()) };
    if rc < 0 {
        return Err(last_error());
    }
    assert_eq!(
        rc, 0,
        "context {ctx} still holds {rc} bytes of events; a test consumes every record it raises"
    );
    Ok(())
}

// Discard whatever a panicked holder left on `ctx`. `None` when its device no longer answers.
fn drain(ctx: i64) -> Option<i64> {
    let mut events = [0u8; 128];
    for _ in 0..1024 {
        match unsafe { jolt_wgpu_poll(ctx, 1, events.as_mut_ptr(), events.len()) } {
            0 => return Some(ctx),
            n if n < 0 => return None,
            _ => {}
        }
    }
    None
}

fn query_caps(ctx: i64) -> [u8; 37] {
    let mut caps = [0u8; 37];
    assert_eq!(
        unsafe { jolt_wgpu_query_capabilities(ctx, caps.as_mut_ptr(), caps.len()) },
        37
    );
    caps
}

impl Gpu {
    fn lock() -> Self {
        Self(
            GPUS.get_or_init(|| Mutex::new(Vec::new()))
                .lock()
                .unwrap_or_else(|e| e.into_inner()),
        )
    }

    // Headless `w` x `h` surface on the shared context for `features`. The holder ends with
    // `finish`.
    fn headless(&mut self, features: u64, w: u32, h: u32) -> i64 {
        let ctx = self.acquire(features);
        assert!(ctx > 0, "adapter refused feature set {features:#x} with -4");
        self.surface(ctx, w, h)
    }

    // `headless` for an optional feature set: `None` (remembered) when the adapter refuses -4.
    fn optional(&mut self, features: u64, w: u32, h: u32) -> Option<i64> {
        let ctx = self.acquire(features);
        (ctx > 0).then(|| self.surface(ctx, w, h))
    }

    // Lease the shared context for `features`. One whose device died under the earlier holder
    // is replaced (the dead context stays in the registry, never destroyed): that holder
    // already reported the loss, later tests still get a device.
    fn acquire(&mut self, features: u64) -> i64 {
        let held = self
            .0
            .iter()
            .find(|s| s.features == features)
            .map(|s| (s.ctx, s.leased));
        let ctx = match held {
            None => None,
            Some((refused, _)) if refused <= 0 => return refused,
            // The earlier holder panicked: absorb its leftovers instead of cascading.
            Some((ctx, true)) => drain(ctx),
            // A finished holder leaves an idle, event-clean context behind.
            Some((ctx, false)) => settle(ctx).is_ok().then_some(ctx),
        };
        if ctx.is_none() && held.is_some() {
            println!(
                r#"W0A_NOTE {{"event":"shared_context_replaced","features":{features:#x}}}"#
            );
        }
        let ctx = match ctx {
            Some(ctx) => ctx,
            None => unsafe { create_context(features) },
        };
        self.0.retain(|s| s.features != features);
        self.0.push(Shared {
            features,
            ctx,
            w: 0,
            h: 0,
            attached: false,
            leased: true,
        });
        ctx
    }

    // (Re)attach the headless target at `w` x `h` unless the inherited one already matches, and
    // consume the surface_reconfigured record the attach raises.
    fn surface(&mut self, ctx: i64, w: u32, h: u32) -> i64 {
        let s = self.0.iter().find(|s| s.ctx == ctx).expect("leased context");
        let same = s.attached && (s.w, s.h) == (w, h);
        if !same {
            unsafe {
                ok(jolt_wgpu_attach_surface(ctx, 2, w, h, std::ptr::null(), 0));
                let mut events = [0u8; 128];
                let n = jolt_wgpu_poll(ctx, 1, events.as_mut_ptr(), events.len());
                assert_eq!(n, 27, "expected initial surface_reconfigured record");
            }
        }
        let s = self
            .0
            .iter_mut()
            .find(|s| s.ctx == ctx)
            .expect("leased context");
        s.w = w;
        s.h = h;
        s.attached = true;
        ctx
    }

    // End of a test on `ctx`: the device drains idle, exactly `expected` of `ids` are released
    // (a negative check's refused ID was never admitted), and the device drains once more so
    // the registry retires them before the next holder.
    fn finish(&mut self, ctx: i64, ids: RangeInclusive<u64>, expected: usize) {
        settle(ctx).unwrap_or_else(|d| panic!("context {ctx} did not quiesce: {d}"));
        let mut released = 0;
        for id in ids.clone() {
            match unsafe { jolt_wgpu_destroy_resource(ctx, id) } {
                0 => released += 1,
                -2 => {}
                rc => panic!("destroy_resource({id}) failed ({rc}): {}", last_error()),
            }
        }
        assert_eq!(
            released, expected,
            "resources released in {ids:?} on context {ctx}"
        );
        settle(ctx).unwrap_or_else(|d| panic!("context {ctx} did not settle after cleanup: {d}"));
        let s = self
            .0
            .iter_mut()
            .find(|s| s.ctx == ctx)
            .expect("leased context");
        s.leased = false;
    }
}

unsafe fn poll_presented(ctx: i64, expected_req: u64) {
    let mut events = [0u8; 128];
    let n = jolt_wgpu_poll(ctx, 1, events.as_mut_ptr(), events.len());
    assert_eq!(n, 14, "expected 14-byte frame_presented record, got {n}");
    assert_eq!(u16::from_le_bytes([events[0], events[1]]), 1);
    assert_eq!(
        u64::from_le_bytes(events[2..10].try_into().unwrap()),
        expected_req
    );
}

unsafe fn readback_bytes(ctx: i64, res_id: u64, mip: u32, w: u32, h: u32, bpp: usize) -> Vec<u8> {
    let mut buf = vec![0u8; w as usize * h as usize * bpp];
    let rc = jolt_wgpu_test_readback(ctx, res_id, mip, 0, 0, w, h, buf.as_mut_ptr(), buf.len());
    assert_eq!(
        rc,
        buf.len() as i64,
        "readback failed ({rc}): {}",
        last_error()
    );
    buf
}

fn assert_rgba8_close(actual: &[u8], expected: [u8; 4], tol: i16, label: &str) {
    for (c, (a, e)) in actual.iter().zip(expected).enumerate() {
        assert!(
            (*a as i16 - e as i16).abs() <= tol,
            "{label} channel {c}: actual={actual:?} expected={expected:?} tol=±{tol}"
        );
    }
}

fn u32_le(b: &[u8], offset: usize) -> u32 {
    u32::from_le_bytes(b[offset..offset + 4].try_into().unwrap())
}

fn u64_le(b: &[u8], offset: usize) -> u64 {
    u64::from_le_bytes(b[offset..offset + 8].try_into().unwrap())
}

fn align_up(value: u32, align: u32) -> u32 {
    value.div_ceil(align) * align
}

fn f16_to_f32(bits: u16) -> f32 {
    let sign = ((bits & 0x8000) as u32) << 16;
    let exp = ((bits >> 10) & 0x1f) as u32;
    let frac = (bits & 0x03ff) as u32;
    let f32_bits = if exp == 0 {
        if frac == 0 {
            sign
        } else {
            let mut m = frac;
            let mut e: i32 = -14;
            while (m & 0x0400) == 0 {
                m <<= 1;
                e -= 1;
            }
            m &= 0x03ff;
            sign | (((e + 127) as u32) << 23) | (m << 13)
        }
    } else if exp == 31 {
        sign | 0x7f80_0000 | (frac << 13)
    } else {
        sign | ((exp + 112) << 23) | (frac << 13)
    };
    f32::from_bits(f32_bits)
}

fn floats_le(values: &[f32]) -> Vec<u8> {
    values.iter().flat_map(|v| v.to_le_bytes()).collect()
}

// ============================================================================
// Probe 1: Disjoint-mip same-texture passes + overlapping subresource -7
// ============================================================================
#[test]
fn w0a_disjoint_mip_same_texture_passes() {
    let mut gpu = Gpu::lock();
    unsafe {
        let ctx = gpu.headless(0, 64, 64);

        // One 16x16 RGBA8_UNORM texture with 3 mip levels (16x16, 8x8, 4x4).
        let tex_id = 1u64;
        let desc = texture_desc(16, 16, 1, 7, 3); // COPY_SRC | RENDER_ATTACHMENT | TEXTURE_BINDING
        ok(jolt_wgpu_create_texture(
            ctx,
            tex_id,
            desc.as_ptr(),
            desc.len(),
        ));

        // Upload 4 distinct solid quadrants to mip 0 (16x16).
        let q_tl = [200u8, 40, 20, 255];
        let q_tr = [40u8, 200, 20, 255];
        let q_bl = [20u8, 40, 200, 255];
        let q_br = [180u8, 180, 180, 255];
        let mut mip0 = Vec::with_capacity(16 * 16 * 4);
        for y in 0..16 {
            for x in 0..16 {
                let c = match (x < 8, y < 8) {
                    (true, true) => q_tl,
                    (false, true) => q_tr,
                    (true, false) => q_bl,
                    (false, false) => q_br,
                };
                mip0.extend_from_slice(&c);
            }
        }
        ok(jolt_wgpu_write_texture(
            ctx,
            tex_id,
            0,
            mip0.as_ptr(),
            mip0.len(),
        ));
        // Confirm mips 1 and 2 start zeroed before rendering.
        assert!(readback_bytes(ctx, tex_id, 1, 8, 8, 4).iter().all(|&b| b == 0));
        assert!(readback_bytes(ctx, tex_id, 2, 4, 4, 4).iter().all(|&b| b == 0));

        // Explicit views: disjoint single-mip views + overlapping multi-mip views.
        for (vid, base, count) in [(2, 0, 1), (3, 1, 1), (4, 2, 1), (5, 0, 3), (6, 0, 2)] {
            let vd = view_desc(base, count, 0);
            ok(jolt_wgpu_create_texture_view(
                ctx,
                vid,
                tex_id,
                vd.as_ptr(),
                vd.len(),
            ));
        }
        let samp = sampler_desc(1, 1, 1, 0); // linear clamp
        ok(jolt_wgpu_create_sampler(ctx, 7, samp.as_ptr(), samp.len()));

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
        let pipe = pipeline_cfg(6, 1, 0, 0, 0, DOWNSAMPLE_WGSL);
        ok(jolt_wgpu_create_pipeline(ctx, 8, pipe.as_ptr(), pipe.len()));

        // ONE submission with TWO passes chained across disjoint mips of the SAME texture:
        // Pass 1: sample mip 0 (view 2) -> render mip 1 (view 3)
        // Pass 2: sample mip 1 (view 3) -> render mip 2 (view 4)
        let mut frame = frame_header(101);
        push_begin_pass(&mut frame, 3, -1, 1, 0, 1, 1, [0.0; 4], 1.0);
        push_bind_pipeline(&mut frame, 8);
        push_bind_texture(&mut frame, 0, 2, 7);
        push_draw(&mut frame, 3, 0, 1);
        push_end_pass(&mut frame);

        push_begin_pass(&mut frame, 4, -1, 1, 0, 1, 1, [0.0; 4], 1.0);
        push_bind_pipeline(&mut frame, 8);
        push_bind_texture(&mut frame, 0, 3, 7);
        push_draw(&mut frame, 3, 0, 1);
        push_end_pass(&mut frame);

        let before = shim::test_submission_count(ctx);
        ok(jolt_wgpu_submit_frame(ctx, frame.as_ptr(), frame.len()));
        assert_eq!(shim::test_submission_count(ctx), before + 1);
        poll_presented(ctx, 101);

        let mip1 = readback_bytes(ctx, tex_id, 1, 8, 8, 4);
        let px1 = |x: usize, y: usize| &mip1[(y * 8 + x) * 4..(y * 8 + x) * 4 + 4];
        assert_rgba8_close(px1(1, 1), q_tl, 1, "mip1 TL");
        assert_rgba8_close(px1(6, 1), q_tr, 1, "mip1 TR");
        assert_rgba8_close(px1(1, 6), q_bl, 1, "mip1 BL");
        assert_rgba8_close(px1(6, 6), q_br, 1, "mip1 BR");

        let mip2 = readback_bytes(ctx, tex_id, 2, 4, 4, 4);
        let px2 = |x: usize, y: usize| &mip2[(y * 4 + x) * 4..(y * 4 + x) * 4 + 4];
        assert_rgba8_close(px2(0, 0), q_tl, 1, "mip2 TL");
        assert_rgba8_close(px2(3, 0), q_tr, 1, "mip2 TR");
        assert_rgba8_close(px2(0, 3), q_bl, 1, "mip2 BL");
        assert_rgba8_close(px2(3, 3), q_br, 1, "mip2 BR");

        // Overlapping sampled/writable ranges on the same texture MUST reject with -7 and zero submission:
        // (a) identical mip (write mip 1, sample mip 1)
        // (b) superset view (write mip 1, sample mips 0..3)
        // (c) partial overlap (write mip 1, sample mips 0..2)
        let after_valid = shim::test_submission_count(ctx);
        for (req, sampled_view, label) in [
            (102u64, 3u64, "exact-same-mip"),
            (103u64, 5u64, "superset-mip-range"),
            (104u64, 6u64, "partial-overlap-mip-range"),
        ] {
            let mut bad = frame_header(req);
            push_begin_pass(&mut bad, 3, -1, 1, 0, 1, 1, [0.0; 4], 1.0);
            push_bind_pipeline(&mut bad, 8);
            push_bind_texture(&mut bad, 0, sampled_view, 7);
            push_draw(&mut bad, 3, 0, 1);
            push_end_pass(&mut bad);
            assert_eq!(
                jolt_wgpu_submit_frame(ctx, bad.as_ptr(), bad.len()),
                -7,
                "expected -7 for {label}, got err={}",
                last_error()
            );
            assert!(
                last_error().contains("overlapping"),
                "unexpected diagnostic for {label}: {}",
                last_error()
            );
            assert_eq!(
                shim::test_submission_count(ctx),
                after_valid,
                "zero submission violated for {label}"
            );
        }
        gpu.finish(ctx, 1..=8, 8);

        println!(
            r#"W0A_CHECK {{"check":"disjoint_mip_same_texture","status":"pass","cases":5,"disjoint_passes":2,"overlap_rejects":3}}"#
        );
    }
}

// ============================================================================
// Probe 2: Depth-texture sampling round-trip
// ============================================================================
#[test]
fn w0a_depth_texture_sampling() {
    let mut gpu = Gpu::lock();
    unsafe {
        let ctx = gpu.headless(0, 64, 64);

        // DEPTH24_PLUS texture (format = 5) with RENDER_ATTACHMENT | TEXTURE_BINDING (2 | 4 = 6).
        let depth_tex = 10u64;
        let ddesc = texture_desc(64, 64, 5, 6, 1);
        ok(jolt_wgpu_create_texture(
            ctx,
            depth_tex,
            ddesc.as_ptr(),
            ddesc.len(),
        ));
        let depth_view = 11u64;
        let dvdesc = view_desc(0, 1, 1); // aspect = 1 (DepthOnly)
        ok(jolt_wgpu_create_texture_view(
            ctx,
            depth_view,
            depth_tex,
            dvdesc.as_ptr(),
            dvdesc.len(),
        ));
        let nn_sampler = 12u64;
        let sdesc = sampler_desc(0, 0, 0, 0); // Nearest + ClampToEdge (non-filtering)
        ok(jolt_wgpu_create_sampler(
            ctx,
            nn_sampler,
            sdesc.as_ptr(),
            sdesc.len(),
        ));

        // DEPTH_ONLY pipeline (kind=5, color_format=255, depth_attachment=1, depth_state=3 (<= + write)).
        // Draws 4 quads in bottom 75% (y in [-1.0, 0.5]), leaving top strip (y in [0.5, 1.0]) at clear depth 1.0:
        // - Left band   x in [-1.0, -0.34]: z = 0.25
        // - Center band x in [-0.34, 0.34]: z = 0.50
        // - Right band  x in [ 0.34, 1.0 ]: z = 0.75
        // - Occluded quad over bottom-left x in [-1.0, -0.34], y in [-1.0, 0.0]: z = 0.90 (must fail <= test!)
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
        // Quad 3: occluded behind left band, z = 0.90 (must NOT overwrite 0.25)
        vec3(-1.0, -1.0, 0.90), vec3(-0.34, -1.0, 0.90), vec3(-0.34, 0.0, 0.90),
        vec3(-1.0, -1.0, 0.90), vec3(-0.34,  0.0, 0.90), vec3(-1.0,  0.0, 0.90)
    );
    return vec4<f32>(v[i], 1.0);
}
"#;
        let depth_pipe = pipeline_cfg(5, 255, 1, 3, 0, DEPTH_WRITE_WGSL);
        ok(jolt_wgpu_create_pipeline(
            ctx,
            13,
            depth_pipe.as_ptr(),
            depth_pipe.len(),
        ));

        // Depth-sampling pipeline (texture_sample_kind = 1 -> TextureSampleType::Depth + NonFiltering sampler).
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
        let sample_pipe = pipeline_cfg(1, 1, 0, 0, 1, DEPTH_SAMPLE_WGSL);
        ok(jolt_wgpu_create_pipeline(
            ctx,
            14,
            sample_pipe.as_ptr(),
            sample_pipe.len(),
        ));

        // Negative check: sampling the active depth attachment in the same pass rejects with -7.
        let sample_with_depth_pipe = pipeline_cfg(1, 1, 1, 0, 1, DEPTH_SAMPLE_WGSL);
        ok(jolt_wgpu_create_pipeline(
            ctx,
            15,
            sample_with_depth_pipe.as_ptr(),
            sample_with_depth_pipe.len(),
        ));
        let before = shim::test_submission_count(ctx);
        let mut overlap = frame_header(200);
        push_begin_pass(&mut overlap, 0, depth_view as i64, 1, 0, 1, 0, [0.0; 4], 1.0);
        push_bind_pipeline(&mut overlap, 15);
        push_bind_texture(&mut overlap, 0, depth_view, nn_sampler);
        push_draw(&mut overlap, 3, 0, 1);
        push_end_pass(&mut overlap);
        assert_eq!(
            jolt_wgpu_submit_frame(ctx, overlap.as_ptr(), overlap.len()),
            -7
        );
        assert_eq!(shim::test_submission_count(ctx), before);

        // Positive round-trip: Pass 1 writes depth pattern -> Pass 2 samples depth into color target 0.
        let mut frame = frame_header(201);
        push_begin_pass(&mut frame, -1, depth_view as i64, 1, 1, 1, 0, [0.0; 4], 1.0);
        push_bind_pipeline(&mut frame, 13);
        push_draw(&mut frame, 24, 0, 1);
        push_end_pass(&mut frame);

        push_begin_pass(&mut frame, 0, -1, 1, 0, 1, 1, [0.0, 0.0, 0.0, 1.0], 1.0);
        push_bind_pipeline(&mut frame, 14);
        push_bind_texture(&mut frame, 0, depth_view, nn_sampler);
        push_draw(&mut frame, 3, 0, 1);
        push_end_pass(&mut frame);

        ok(jolt_wgpu_submit_frame(ctx, frame.as_ptr(), frame.len()));
        poll_presented(ctx, 201);

        let pixels = readback_bytes(ctx, 0, 0, 64, 64, 4);
        let px = |x: usize, y: usize| &pixels[(y * 64 + x) * 4..(y * 64 + x) * 4 + 4];
        // Note: y=0 is top (NDC y=+1.0), y=63 is bottom (NDC y=-1.0).
        assert_rgba8_close(px(32, 6), [255, 0, 0, 255], 1, "cleared top strip z=1.0");
        assert_rgba8_close(px(10, 24), [64, 0, 0, 255], 1, "left upper z=0.25");
        assert_rgba8_close(px(10, 50), [64, 0, 0, 255], 1, "left lower occluded z=0.25");
        assert_rgba8_close(px(32, 40), [128, 0, 0, 255], 1, "center z=0.50");
        assert_rgba8_close(px(54, 40), [191, 0, 0, 255], 1, "right z=0.75");

        gpu.finish(ctx, 10..=15, 6);

        println!(
            r#"W0A_CHECK {{"check":"depth_texture_sampling","status":"pass","cases":6,"recovered_r":[{},{},{},{},{}]}}"#,
            px(32, 6)[0],
            px(10, 24)[0],
            px(10, 50)[0],
            px(32, 40)[0],
            px(54, 40)[0]
        );
    }
}

// ============================================================================
// Probe 3: Dynamic uniform offsets — two draws in ONE submission, zero bleed
// ============================================================================
#[test]
fn w0a_dynamic_uniform_offsets_two_draws() {
    let mut gpu = Gpu::lock();
    unsafe {
        let ctx = gpu.headless(0, 64, 64);
        let caps = query_caps(ctx);

        let min_uniform_align = u32_le(&caps, 17);
        assert!(min_uniform_align >= 32 && min_uniform_align.is_power_of_two());
        let stride = align_up(192, min_uniform_align);

        // Single arena buffer holding two full 192-byte snapshots at offsets 0 and stride.
        let arena_id = 20u64;
        let arena_size = stride as u64 * 2;
        ok(jolt_wgpu_create_buffer(ctx, arena_id, 9, arena_size)); // COPY_DST | UNIFORM

        let mut arena = vec![0u8; arena_size as usize];
        let write_snapshot = |dst: &mut [u8], tx: f32, rgba: [f32; 4]| {
            // Column-major MVP matrix (bytes 0..64): scale (0.3, 0.5, 1.0), translate (tx, 0, 0).
            let mvp: [f32; 16] = [
                0.3, 0.0, 0.0, 0.0, // col 0
                0.0, 0.5, 0.0, 0.0, // col 1
                0.0, 0.0, 1.0, 0.0, // col 2
                tx, 0.0, 0.0, 1.0, // col 3
            ];
            dst[0..64].copy_from_slice(&floats_le(&mvp));
            // Tail vec4 at bytes 176..192 (the end of the 192-byte snapshot).
            dst[176..192].copy_from_slice(&floats_le(&rgba));
        };
        write_snapshot(&mut arena[0..192], -0.55, [0.9, 0.2, 0.1, 1.0]);
        write_snapshot(
            &mut arena[stride as usize..stride as usize + 192],
            0.55,
            [0.1, 0.8, 0.9, 1.0],
        );
        // Single upload before submission (proves no queue.write_buffer overwrite hazard).
        ok(jolt_wgpu_write_buffer(
            ctx,
            arena_id,
            0,
            arena.as_ptr(),
            arena.len(),
        ));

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
        let pipe = pipeline_cfg(0, 1, 0, 0, 0, DYN_UNIFORM_WGSL);
        ok(jolt_wgpu_create_pipeline(ctx, 21, pipe.as_ptr(), pipe.len()));

        // Negative check: misaligned dynamic offset rejects with -7 and zero submission.
        let before = shim::test_submission_count(ctx);
        let mut misaligned = frame_header(300);
        push_begin_pass(&mut misaligned, 0, -1, 1, 0, 1, 1, [0.0; 4], 1.0);
        push_bind_pipeline(&mut misaligned, 21);
        push_bind_uniforms(&mut misaligned, arena_id, 4);
        push_draw(&mut misaligned, 6, 0, 1);
        push_end_pass(&mut misaligned);
        assert_eq!(
            jolt_wgpu_submit_frame(ctx, misaligned.as_ptr(), misaligned.len()),
            -7
        );
        assert_eq!(shim::test_submission_count(ctx), before);

        // Positive check: TWO draws in ONE pass & ONE submission sharing one uniform bind group.
        let clear = [10.0 / 255.0, 20.0 / 255.0, 30.0 / 255.0, 1.0];
        let mut frame = frame_header(301);
        push_begin_pass(&mut frame, 0, -1, 1, 0, 1, 1, clear, 1.0);
        push_bind_pipeline(&mut frame, 21);
        push_bind_uniforms(&mut frame, arena_id, 0);
        push_draw(&mut frame, 6, 0, 1);
        push_bind_uniforms(&mut frame, arena_id, stride);
        push_draw(&mut frame, 6, 0, 1);
        push_end_pass(&mut frame);

        ok(jolt_wgpu_submit_frame(ctx, frame.as_ptr(), frame.len()));
        assert_eq!(shim::test_submission_count(ctx), before + 1);
        poll_presented(ctx, 301);

        let pixels = readback_bytes(ctx, 0, 0, 64, 64, 4);
        let px = |x: usize, y: usize| &pixels[(y * 64 + x) * 4..(y * 64 + x) * 4 + 4];
        // Left box: NDC x in [-0.85, -0.25] -> px x in [5..24], center ~14.
        // Right box: NDC x in [0.25, 0.85] -> px x in [40..59], center ~50.
        assert_rgba8_close(px(14, 32), [230, 51, 26, 255], 1, "draw0 left box");
        assert_rgba8_close(px(50, 32), [26, 204, 230, 255], 1, "draw1 right box");
        assert_rgba8_close(px(32, 32), [10, 20, 30, 255], 1, "untouched center gap");

        gpu.finish(ctx, 20..=21, 2);

        println!(
            r#"W0A_CHECK {{"check":"dynamic_uniform_offsets_two_draws","status":"pass","cases":4,"stride":{stride},"draw0":{:?},"draw1":{:?}}}"#,
            px(14, 32),
            px(50, 32)
        );
    }
}

// ============================================================================
// Probe 4: Storage-buffer light lists > 8 lights vs CPU Blinn-Phong oracle
// ============================================================================
#[derive(Clone, Copy)]
struct CpuLight {
    color: [f32; 3],
    intensity: f32,
    vector: [f32; 3],
    range: f32,
    kind: u32, // 0 = ambient, 1 = directional, 2 = point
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
        if l.kind == 0 {
            for k in 0..3 {
                diffuse[k] += energy[k];
            }
        } else {
            let (dir, atten) = if l.kind == 1 {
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
    // Base albedo is white (1, 1, 1), emissive is (0, 0, 0).
    let linear_out = [
        diffuse[0] + ks[0] * specular[0],
        diffuse[1] + ks[1] * specular[1],
        diffuse[2] + ks[2] * specular[2],
    ];
    let srgb_out = linear_to_srgb(linear_out);
    [
        (srgb_out[0] * 255.0).round() as u8,
        (srgb_out[1] * 255.0).round() as u8,
        (srgb_out[2] * 255.0).round() as u8,
        255,
    ]
}

#[test]
fn w0a_storage_buffer_lights_gt8() {
    let mut gpu = Gpu::lock();
    unsafe {
        let ctx = gpu.headless(0, 64, 64);
        let caps = query_caps(ctx);
        let storage_align = u32_le(&caps, 21) as usize;
        assert!(storage_align >= 32 && storage_align.is_power_of_two());

        // Fullscreen flat quad in Packed12F layout facing +Z at z = 0, white vertex color.
        let verts = floats_le(&[
            -1.0, -1.0, 0.0, 0.0, 1.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0, 1.0, // v0
            1.0, -1.0, 0.0, 1.0, 1.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0, 1.0, // v1
            1.0, 1.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0, 1.0, // v2
            -1.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0, 1.0, // v3
        ]);
        let indices: Vec<u8> = [0u32, 1, 2, 0, 2, 3]
            .into_iter()
            .flat_map(|i| i.to_le_bytes())
            .collect();

        ok(jolt_wgpu_create_buffer(ctx, 30, 3, verts.len() as u64)); // COPY_DST | VERTEX
        ok(jolt_wgpu_write_buffer(
            ctx,
            30,
            0,
            verts.as_ptr(),
            verts.len(),
        ));
        ok(jolt_wgpu_create_buffer(ctx, 31, 5, indices.len() as u64)); // COPY_DST | INDEX
        ok(jolt_wgpu_write_buffer(
            ctx,
            31,
            0,
            indices.as_ptr(),
            indices.len(),
        ));

        // 3 identity matrices (MVP, model, inverse_model) at dynamic offset 0.
        let mut matrices = vec![0u8; 256];
        for m in 0..3 {
            for diag in 0..4 {
                let off = m * 64 + diag * 20;
                matrices[off..off + 4].copy_from_slice(&1.0f32.to_le_bytes());
            }
        }
        ok(jolt_wgpu_create_buffer(ctx, 32, 9, matrices.len() as u64));
        ok(jolt_wgpu_write_buffer(
            ctx,
            32,
            0,
            matrices.as_ptr(),
            matrices.len(),
        ));

        // 12 lights (> 8):
        // Lights 0..7 are dim ambient + weak red directionals (almost zero G/B).
        // Lights 8..11 (past the legacy 8-light ceiling) drive strong green/blue/cyan shading.
        let camera = [0.0f32, 0.0, 3.0];
        let ks = [0.3f32, 0.3, 0.3];
        let shininess = 16.0f32;
        let mut lights = vec![CpuLight {
            color: [0.2, 0.2, 0.2],
            intensity: 0.15,
            vector: [0.0, 0.0, 0.0],
            range: 0.0,
            kind: 0,
        }];
        for _ in 0..7 {
            lights.push(CpuLight {
                color: [1.0, 0.0, 0.0],
                intensity: 0.03,
                vector: [0.0, 0.0, 1.0],
                range: 0.0,
                kind: 1,
            });
        }
        // Indices 8..11:
        lights.push(CpuLight {
            color: [0.0, 1.0, 0.0],
            intensity: 0.35,
            vector: [0.3, 0.2, 1.0],
            range: 0.0,
            kind: 1,
        });
        lights.push(CpuLight {
            color: [0.0, 0.2, 1.0],
            intensity: 0.65,
            vector: [-0.5, 0.0, 0.8],
            range: 2.5,
            kind: 2,
        });
        lights.push(CpuLight {
            color: [0.0, 0.8, 0.9],
            intensity: 0.55,
            vector: [0.6, 0.3, 0.9],
            range: 2.5,
            kind: 2,
        });
        lights.push(CpuLight {
            color: [0.9, 0.6, 0.1],
            intensity: 0.25,
            vector: [-0.2, -0.4, 1.0],
            range: 0.0,
            kind: 1,
        });
        assert_eq!(lights.len(), 12);

        // Place light segment at nonzero aligned byte offset = storage_align.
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
                l.kind as f32,
                0.0,
                0.0,
                0.0,
            ]));
        }
        ok(jolt_wgpu_create_buffer(ctx, 33, 17, light_buf.len() as u64)); // COPY_DST | STORAGE
        ok(jolt_wgpu_write_buffer(
            ctx,
            33,
            0,
            light_buf.as_ptr(),
            light_buf.len(),
        ));

        // 4x4 white albedo texture + view + sampler.
        let tdesc = texture_desc(4, 4, 1, 5, 1);
        ok(jolt_wgpu_create_texture(ctx, 34, tdesc.as_ptr(), tdesc.len()));
        let white = vec![255u8; 4 * 4 * 4];
        ok(jolt_wgpu_write_texture(ctx, 34, 0, white.as_ptr(), white.len()));
        let vdesc = view_desc(0, 1, 0);
        ok(jolt_wgpu_create_texture_view(
            ctx,
            35,
            34,
            vdesc.as_ptr(),
            vdesc.len(),
        ));
        let sdesc = sampler_desc(1, 1, 0, 0);
        ok(jolt_wgpu_create_sampler(ctx, 36, sdesc.as_ptr(), sdesc.len()));

        // Built-in MESH_LIT pipeline (kind = 2, empty WGSL tail -> real mesh.wgsl).
        let pipe = pipeline_cfg(2, 1, 1, 3, 0, "");
        ok(jolt_wgpu_create_pipeline(ctx, 37, pipe.as_ptr(), pipe.len()));

        let mut frame = frame_header(401);
        push_begin_pass(&mut frame, 0, 0, 1, 0, 1, 0, [0.0, 0.0, 0.0, 1.0], 1.0);
        push_bind_pipeline(&mut frame, 37);
        push_bind_vertex(&mut frame, 30, 0);
        push_bind_index(&mut frame, 31, 1, 0);
        push_bind_uniforms(&mut frame, 32, 0);
        push_bind_texture(&mut frame, 0, 35, 36);
        push_bind_lights(&mut frame, 33, storage_align as u32, lights.len() as u32);
        push_draw_indexed(&mut frame, 6, 0, 0, 1);
        push_end_pass(&mut frame);

        ok(jolt_wgpu_submit_frame(ctx, frame.as_ptr(), frame.len()));
        poll_presented(ctx, 401);

        let pixels = readback_bytes(ctx, 0, 0, 64, 64, 4);
        let sample_coords = [(16usize, 32usize), (32, 32), (48, 32), (48, 20), (16, 48)];
        let mut max_err = 0i16;
        for (px, py) in sample_coords {
            let world = [
                (px as f32 + 0.5) / 64.0 * 2.0 - 1.0,
                1.0 - (py as f32 + 0.5) / 64.0 * 2.0,
                0.0,
            ];
            let expected_12 =
                cpu_shade_lights(world, [0.0, 0.0, 1.0], camera, ks, shininess, &lights);
            let truncated_8 = cpu_shade_lights(
                world,
                [0.0, 0.0, 1.0],
                camera,
                ks,
                shininess,
                &lights[..8],
            );
            let actual = &pixels[(py * 64 + px) * 4..(py * 64 + px) * 4 + 4];
            for c in 0..4 {
                max_err = max_err.max((actual[c] as i16 - expected_12[c] as i16).abs());
            }
            assert_rgba8_close(
                actual,
                expected_12,
                2,
                &format!("12-light shading at ({px},{py})"),
            );
            // Falsifiability: prove lights 8..11 materially contributed vs an 8-light cap.
            let g_diff = (actual[1] as i16 - truncated_8[1] as i16).abs();
            let b_diff = (actual[2] as i16 - truncated_8[2] as i16).abs();
            assert!(
                g_diff >= 50 || b_diff >= 50,
                "lights > 8 did not materially affect ({px},{py}): actual={actual:?} trunc8={truncated_8:?}"
            );
        }

        gpu.finish(ctx, 30..=37, 8);

        println!(
            r#"W0A_CHECK {{"check":"storage_buffer_lights_gt8","status":"pass","lights":12,"samples":5,"max_channel_err":{max_err}}}"#
        );
    }
}

// ============================================================================
// Probe 5: Non-sRGB UNORM blending (half-white over opaque black = 0.5 ± 1/255)
// ============================================================================
#[test]
fn w0a_non_srgb_unorm_blending() {
    let mut gpu = Gpu::lock();
    unsafe {
        let ctx = gpu.headless(0, 64, 64);

        // Case 1: half-white source (1, 1, 1, 0.5) over opaque black (0, 0, 0, 1) on RGBA8_UNORM.
        const HALF_WHITE_WGSL: &str = r#"
@vertex fn vs_main(@builtin(vertex_index) i: u32) -> @builtin(position) vec4<f32> {
    var p = array<vec2<f32>, 3>(vec2(-1.0, -1.0), vec2(3.0, -1.0), vec2(-1.0, 3.0));
    return vec4<f32>(p[i], 0.0, 1.0);
}
@fragment fn fs_main() -> @location(0) vec4<f32> {
    return vec4<f32>(1.0, 1.0, 1.0, 0.5);
}
"#;
        // Case 2: half-red (1, 0, 0, 0.5) over transparent black (0, 0, 0, 0) checks alpha src=One.
        const HALF_RED_WGSL: &str = r#"
@vertex fn vs_main(@builtin(vertex_index) i: u32) -> @builtin(position) vec4<f32> {
    var p = array<vec2<f32>, 3>(vec2(-1.0, -1.0), vec2(3.0, -1.0), vec2(-1.0, 3.0));
    return vec4<f32>(p[i], 0.0, 1.0);
}
@fragment fn fs_main() -> @location(0) vec4<f32> {
    return vec4<f32>(1.0, 0.0, 0.0, 0.5);
}
"#;
        let pipe_white = pipeline_cfg(0, 1, 0, 0, 0, HALF_WHITE_WGSL);
        let pipe_red = pipeline_cfg(0, 1, 0, 0, 0, HALF_RED_WGSL);
        ok(jolt_wgpu_create_pipeline(
            ctx,
            40,
            pipe_white.as_ptr(),
            pipe_white.len(),
        ));
        ok(jolt_wgpu_create_pipeline(
            ctx,
            41,
            pipe_red.as_ptr(),
            pipe_red.len(),
        ));

        // Explicit offscreen RGBA8_UNORM texture for Case 2.
        let tdesc = texture_desc(16, 16, 1, 3, 1); // COPY_SRC | RENDER_ATTACHMENT
        ok(jolt_wgpu_create_texture(ctx, 42, tdesc.as_ptr(), tdesc.len()));
        let vdesc = view_desc(0, 1, 0);
        ok(jolt_wgpu_create_texture_view(
            ctx,
            43,
            42,
            vdesc.as_ptr(),
            vdesc.len(),
        ));

        let mut frame = frame_header(501);
        // Pass 1: headless RGBA8_UNORM cleared to opaque black, blend half-white.
        push_begin_pass(&mut frame, 0, -1, 1, 0, 1, 1, [0.0, 0.0, 0.0, 1.0], 1.0);
        push_bind_pipeline(&mut frame, 40);
        push_draw(&mut frame, 3, 0, 1);
        push_end_pass(&mut frame);

        // Pass 2: offscreen RGBA8_UNORM cleared to transparent black, blend half-red.
        push_begin_pass(&mut frame, 43, -1, 1, 0, 1, 1, [0.0, 0.0, 0.0, 0.0], 1.0);
        push_bind_pipeline(&mut frame, 41);
        push_draw(&mut frame, 3, 0, 1);
        push_end_pass(&mut frame);

        ok(jolt_wgpu_submit_frame(ctx, frame.as_ptr(), frame.len()));
        poll_presented(ctx, 501);

        let p1 = readback_bytes(ctx, 0, 0, 64, 64, 4);
        let c1 = &p1[(32 * 64 + 32) * 4..(32 * 64 + 32) * 4 + 4];
        for (idx, &ch) in c1[..3].iter().enumerate() {
            let norm = ch as f32 / 255.0;
            assert!(
                (norm - 0.5).abs() <= 1.0 / 255.0 + 1e-6,
                "half-white UNORM channel {idx}: got {ch} ({norm:.4}), expected 0.5 ± 1/255 (not ~0.735)"
            );
            assert!(ch < 140, "unexpected sRGB-decode blend artifact: {c1:?}");
        }
        assert_eq!(c1[3], 255, "opaque dst alpha must stay 255, got {c1:?}");

        let p2 = readback_bytes(ctx, 42, 0, 16, 16, 4);
        let c2 = &p2[(8 * 16 + 8) * 4..(8 * 16 + 8) * 4 + 4];
        assert_rgba8_close(c2, [128, 0, 0, 128], 1, "alpha src_factor=One check");
        assert!(
            c2[3] > 100,
            "alpha src_factor must be One (~128), not SrcAlpha (~64): {c2:?}"
        );

        gpu.finish(ctx, 40..=43, 4);

        println!(
            r#"W0A_CHECK {{"check":"non_srgb_unorm_blending","status":"pass","cases":2,"half_white_over_black":{c1:?},"half_red_over_transparent":{c2:?}}}"#
        );
    }
}

// ============================================================================
// Probe 6: HDR format matrix (rgba16f / rgba32f + caps blob + -8 refusals)
// ============================================================================
#[test]
fn w0a_hdr_format_matrix() {
    let mut gpu = Gpu::lock();
    unsafe {
        // --- Phase A: default-feature context (no FLOAT32_BLENDABLE / FLOAT32_FILTERABLE) ---
        let ctx = gpu.headless(0, 16, 16);
        let caps = query_caps(ctx);
        assert_eq!(u32_le(&caps, 0), 1);
        assert_eq!(u64_le(&caps, 4), 0);
        // Caps rows at bytes 12..17 correspond to formats 1..=5:
        // byte 14 = format 3 (RGBA16_FLOAT), byte 15 = format 4 (RGBA32_FLOAT).
        let f16_caps = caps[14];
        let f32_caps = caps[15];
        assert_eq!(
            f16_caps, 0x07,
            "RGBA16_FLOAT must be renderable|blendable|filterable (0x07), got {f16_caps:#x}"
        );
        assert_eq!(
            f32_caps, 0x01,
            "RGBA32_FLOAT without float32 features must be renderable-only (0x01), got {f32_caps:#x}"
        );

        // Create RGBA16F (format=3) and RGBA32F (format=4) textures + views + linear sampler.
        let desc16 = texture_desc(16, 16, 3, 7, 1);
        let desc32 = texture_desc(16, 16, 4, 7, 1);
        ok(jolt_wgpu_create_texture(
            ctx,
            50,
            desc16.as_ptr(),
            desc16.len(),
        ));
        ok(jolt_wgpu_create_texture(
            ctx,
            51,
            desc32.as_ptr(),
            desc32.len(),
        ));
        let vdesc = view_desc(0, 1, 0);
        ok(jolt_wgpu_create_texture_view(
            ctx,
            52,
            50,
            vdesc.as_ptr(),
            vdesc.len(),
        ));
        ok(jolt_wgpu_create_texture_view(
            ctx,
            53,
            51,
            vdesc.as_ptr(),
            vdesc.len(),
        ));
        let sdesc = sampler_desc(1, 1, 0, 0);
        ok(jolt_wgpu_create_sampler(ctx, 54, sdesc.as_ptr(), sdesc.len()));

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

        // 1. RGBA16F render + blend + filter:
        let pipe16_blend = pipeline_cfg(0, 3, 0, 0, 0, HDR_BLEND_WGSL);
        ok(jolt_wgpu_create_pipeline(
            ctx,
            55,
            pipe16_blend.as_ptr(),
            pipe16_blend.len(),
        ));
        let pipe_filter_to_unorm = pipeline_cfg(6, 1, 0, 0, 0, HDR_SAMPLE_SCALE_WGSL);
        ok(jolt_wgpu_create_pipeline(
            ctx,
            56,
            pipe_filter_to_unorm.as_ptr(),
            pipe_filter_to_unorm.len(),
        ));

        let mut frame16 = frame_header(601);
        push_begin_pass(&mut frame16, 52, -1, 1, 0, 1, 1, [0.0, 0.0, 0.0, 1.0], 1.0);
        push_bind_pipeline(&mut frame16, 55);
        push_draw(&mut frame16, 3, 0, 1);
        push_end_pass(&mut frame16);
        // Pass 2 filters the RGBA16F texture into RGBA8_UNORM scaled by 0.25.
        push_begin_pass(&mut frame16, 0, -1, 1, 0, 1, 1, [0.0, 0.0, 0.0, 1.0], 1.0);
        push_bind_pipeline(&mut frame16, 56);
        push_bind_texture(&mut frame16, 0, 52, 54);
        push_draw(&mut frame16, 3, 0, 1);
        push_end_pass(&mut frame16);
        ok(jolt_wgpu_submit_frame(ctx, frame16.as_ptr(), frame16.len()));
        poll_presented(ctx, 601);

        // Verify RGBA16F HDR values > 1.0 via direct f16 readback: (4,2,0.5)*0.5 = (2.0, 1.0, 0.25, 1.0).
        let raw16 = readback_bytes(ctx, 50, 0, 16, 16, 8);
        let px16_off = (8 * 16 + 8) * 8;
        let f16_rgba = [0, 2, 4, 6]
            .map(|o| f16_to_f32(u16::from_le_bytes([raw16[px16_off + o], raw16[px16_off + o + 1]])));
        for (a, e) in f16_rgba.iter().zip([2.0f32, 1.0, 0.25, 1.0]) {
            assert!(
                (a - e).abs() <= 0.01,
                "RGBA16F blend mismatch: actual={f16_rgba:?} expected=[2.0, 1.0, 0.25, 1.0]"
            );
        }
        // Verify filtered sample preserved HDR > 1.0: (2.0, 1.0, 0.25) * 0.25 = (0.5, 0.25, 0.0625).
        let unorm_from_16 = readback_bytes(ctx, 0, 0, 16, 16, 4);
        let px_u16 = &unorm_from_16[(8 * 16 + 8) * 4..(8 * 16 + 8) * 4 + 4];
        assert_rgba8_close(px_u16, [128, 64, 16, 255], 1, "filtered RGBA16F HDR");

        // 2. RGBA32F missing FLOAT32_BLENDABLE MUST refuse with -8 (never -6, never substitution).
        let pipe32_blend = pipeline_cfg(0, 4, 0, 0, 0, HDR_BLEND_WGSL);
        let rc_blend32 = jolt_wgpu_create_pipeline(
            ctx,
            57,
            pipe32_blend.as_ptr(),
            pipe32_blend.len(),
        );
        assert_eq!(
            rc_blend32,
            -8,
            "RGBA32F blend without FLOAT32_BLENDABLE must yield -8, got {rc_blend32} ({})",
            last_error()
        );
        assert!(
            last_error().contains("FLOAT32_BLENDABLE"),
            "diagnostic should mention FLOAT32_BLENDABLE, got: {}",
            last_error()
        );

        // 3. RGBA32F non-blending render (kind=6, blend=None) succeeds and preserves exact f32 HDR.
        let pipe32_noblend = pipeline_cfg(6, 4, 0, 0, 0, HDR_SOLID_WGSL);
        ok(jolt_wgpu_create_pipeline(
            ctx,
            58,
            pipe32_noblend.as_ptr(),
            pipe32_noblend.len(),
        ));
        let mut frame32 = frame_header(602);
        push_begin_pass(&mut frame32, 53, -1, 1, 0, 1, 1, [0.0, 0.0, 0.0, 1.0], 1.0);
        push_bind_pipeline(&mut frame32, 58);
        push_draw(&mut frame32, 3, 0, 1);
        push_end_pass(&mut frame32);
        ok(jolt_wgpu_submit_frame(ctx, frame32.as_ptr(), frame32.len()));
        poll_presented(ctx, 602);

        let raw32 = readback_bytes(ctx, 51, 0, 16, 16, 16);
        let px32_off = (8 * 16 + 8) * 16;
        let f32_rgba = [0, 4, 8, 12].map(|o| {
            f32::from_le_bytes(raw32[px32_off + o..px32_off + o + 4].try_into().unwrap())
        });
        for (a, e) in f32_rgba.iter().zip([3.5f32, 1.25, 0.125, 1.0]) {
            assert!(
                (a - e).abs() <= 1e-5,
                "RGBA32F render mismatch: actual={f32_rgba:?} expected=[3.5, 1.25, 0.125, 1.0]"
            );
        }

        // 4. RGBA32F filtering without FLOAT32_FILTERABLE MUST refuse with -8 and zero submission.
        let before_filter_refuse = shim::test_submission_count(ctx);
        let mut bad_filter32 = frame_header(603);
        push_begin_pass(&mut bad_filter32, 0, -1, 1, 0, 1, 1, [0.0, 0.0, 0.0, 1.0], 1.0);
        push_bind_pipeline(&mut bad_filter32, 56);
        push_bind_texture(&mut bad_filter32, 0, 53, 54);
        push_draw(&mut bad_filter32, 3, 0, 1);
        push_end_pass(&mut bad_filter32);
        let rc_filter32 =
            jolt_wgpu_submit_frame(ctx, bad_filter32.as_ptr(), bad_filter32.len());
        assert_eq!(
            rc_filter32,
            -8,
            "RGBA32F filter without FLOAT32_FILTERABLE must yield -8, got {rc_filter32} ({})",
            last_error()
        );
        assert_eq!(shim::test_submission_count(ctx), before_filter_refuse);
        // 57 is the -8 refusal above: 8 live resources among 50..=58.
        gpu.finish(ctx, 50..=58, 8);

        // --- Phase B: Request FLOAT32_BLENDABLE (1 << 13) ---
        let f32_blend_status = if let Some(ctx_b) =
            gpu.optional(WEBGPU_FEATURE_FLOAT32_BLENDABLE, 16, 16)
        {
            let caps_b = query_caps(ctx_b);
            assert_ne!(u64_le(&caps_b, 4) & WEBGPU_FEATURE_FLOAT32_BLENDABLE, 0);
            assert_eq!(
                caps_b[15] & 0x03,
                0x03,
                "caps must advertise RGBA32F renderable|blendable when FLOAT32_BLENDABLE is enabled"
            );
            ok(jolt_wgpu_create_texture(
                ctx_b,
                1,
                desc32.as_ptr(),
                desc32.len(),
            ));
            ok(jolt_wgpu_create_texture_view(
                ctx_b,
                2,
                1,
                vdesc.as_ptr(),
                vdesc.len(),
            ));
            let pipe32_b = pipeline_cfg(0, 4, 0, 0, 0, HDR_BLEND_WGSL);
            ok(jolt_wgpu_create_pipeline(
                ctx_b,
                3,
                pipe32_b.as_ptr(),
                pipe32_b.len(),
            ));
            let mut fb = frame_header(701);
            push_begin_pass(&mut fb, 2, -1, 1, 0, 1, 1, [0.0, 0.0, 0.0, 1.0], 1.0);
            push_bind_pipeline(&mut fb, 3);
            push_draw(&mut fb, 3, 0, 1);
            push_end_pass(&mut fb);
            ok(jolt_wgpu_submit_frame(ctx_b, fb.as_ptr(), fb.len()));
            poll_presented(ctx_b, 701);
            let raw = readback_bytes(ctx_b, 1, 0, 16, 16, 16);
            let off = (8 * 16 + 8) * 16;
            let blended = [0, 4, 8, 12]
                .map(|o| f32::from_le_bytes(raw[off + o..off + o + 4].try_into().unwrap()));
            for (a, e) in blended.iter().zip([2.0f32, 1.0, 0.25, 1.0]) {
                assert!(
                    (a - e).abs() <= 1e-4,
                    "FLOAT32_BLENDABLE blend mismatch: actual={blended:?}"
                );
            }
            gpu.finish(ctx_b, 1..=3, 3);
            "enabled_and_verified"
        } else {
            "adapter_unsupported_refused_-4"
        };

        // --- Phase C: Request FLOAT32_FILTERABLE (1 << 12) ---
        let f32_filter_status = if let Some(ctx_f) =
            gpu.optional(WEBGPU_FEATURE_FLOAT32_FILTERABLE, 16, 16)
        {
            let caps_f = query_caps(ctx_f);
            assert_ne!(u64_le(&caps_f, 4) & WEBGPU_FEATURE_FLOAT32_FILTERABLE, 0);
            assert_eq!(
                caps_f[15] & 0x05,
                0x05,
                "caps must advertise RGBA32F renderable|filterable when FLOAT32_FILTERABLE is enabled"
            );
            ok(jolt_wgpu_create_texture(
                ctx_f,
                1,
                desc32.as_ptr(),
                desc32.len(),
            ));
            ok(jolt_wgpu_create_texture_view(
                ctx_f,
                2,
                1,
                vdesc.as_ptr(),
                vdesc.len(),
            ));
            ok(jolt_wgpu_create_sampler(ctx_f, 3, sdesc.as_ptr(), sdesc.len()));
            ok(jolt_wgpu_create_pipeline(
                ctx_f,
                4,
                pipe32_noblend.as_ptr(),
                pipe32_noblend.len(),
            ));
            ok(jolt_wgpu_create_pipeline(
                ctx_f,
                5,
                pipe_filter_to_unorm.as_ptr(),
                pipe_filter_to_unorm.len(),
            ));
            let mut ff = frame_header(801);
            push_begin_pass(&mut ff, 2, -1, 1, 0, 1, 1, [0.0, 0.0, 0.0, 1.0], 1.0);
            push_bind_pipeline(&mut ff, 4);
            push_draw(&mut ff, 3, 0, 1);
            push_end_pass(&mut ff);
            push_begin_pass(&mut ff, 0, -1, 1, 0, 1, 1, [0.0, 0.0, 0.0, 1.0], 1.0);
            push_bind_pipeline(&mut ff, 5);
            push_bind_texture(&mut ff, 0, 2, 3);
            push_draw(&mut ff, 3, 0, 1);
            push_end_pass(&mut ff);
            ok(jolt_wgpu_submit_frame(ctx_f, ff.as_ptr(), ff.len()));
            poll_presented(ctx_f, 801);
            // (3.5, 1.25, 0.125) * 0.25 = (0.875, 0.3125, 0.03125) -> [223, 80, 8, 255].
            let out = readback_bytes(ctx_f, 0, 0, 16, 16, 4);
            let px = &out[(8 * 16 + 8) * 4..(8 * 16 + 8) * 4 + 4];
            assert_rgba8_close(px, [223, 80, 8, 255], 1, "FLOAT32_FILTERABLE sample");
            gpu.finish(ctx_f, 1..=5, 5);
            "enabled_and_verified"
        } else {
            "adapter_unsupported_refused_-4"
        };

        println!(
            r#"W0A_CHECK {{"check":"hdr_format_matrix","status":"pass","cases":7,"rgba16f_caps":"0x{f16_caps:02x}","rgba32f_default_caps":"0x{f32_caps:02x}","missing_float32_blend_code":-8,"missing_float32_filter_code":-8,"float32_blendable":"{f32_blend_status}","float32_filterable":"{f32_filter_status}"}}"#
        );
    }
}
