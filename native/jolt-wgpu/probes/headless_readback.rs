// Include the shim to keep the production crate-types exactly staticlib + cdylib.
// cfg(test) enables the same readback implementation as feature test-readback.
#[path = "../src/lib.rs"]
mod shim;
use shim::*;
fn context_cfg() -> Vec<u8> {
    let mut b = 1u32.to_le_bytes().to_vec();
    b.resize(24, 0);
    b
}
fn error() -> String {
    unsafe {
        let n = jolt_wgpu_last_error(std::ptr::null_mut(), 0);
        let mut b = vec![0; n as usize + 1];
        jolt_wgpu_last_error(b.as_mut_ptr(), b.len());
        String::from_utf8_lossy(&b[..n as usize]).into_owned()
    }
}
fn check(name: &str, cases: usize) {
    println!("W0A_CHECK {{\"check\":\"{name}\",\"status\":\"pass\",\"cases\":{cases}}}");
}
fn ok(rc: i64) {
    assert_eq!(rc, 0, "{}", error());
}
fn header(req: u64) -> Vec<u8> {
    let mut b = 1u32.to_le_bytes().to_vec();
    b.extend(req.to_le_bytes());
    b
}
fn pass(b: &mut Vec<u8>, color: [f32; 4]) {
    b.extend(1u16.to_le_bytes());
    b.extend(0i64.to_le_bytes());
    b.extend((-1i64).to_le_bytes());
    b.extend([1, 0, 1, 0]);
    for n in color {
        b.extend(n.to_le_bytes());
    }
    b.extend(1f32.to_le_bytes());
}
const SHADER: &str = r#"
@vertex fn vs_main(@builtin(vertex_index) i:u32)->@builtin(position) vec4<f32> {
    var p=array<vec2<f32>,3>(vec2(-0.75,-0.75),vec2(0.75,-0.75),vec2(0.0,0.75));
    return vec4(p[i],0.0,1.0);
}
@fragment fn fs_main()->@location(0) vec4<f32> {return vec4(0.8,0.4,0.2,1.0);}
"#;
// One serialized fixture: the ABI's last_error contract is process-scoped.
#[test]
fn abi_and_headless_readback() {
    unsafe {
        assert_eq!(
            jolt_wgpu_layout_version(),
            if cfg!(feature = "layout-2") { 2 } else { 1 }
        );
        let cfg = context_cfg();
        assert_eq!(jolt_wgpu_create_context(cfg.as_ptr(), 3), -7);
        assert!(error().contains("descriptor"));
        let mut tiny = [255u8; 4];
        let full = jolt_wgpu_last_error(tiny.as_mut_ptr(), tiny.len());
        assert!(full > 3);
        assert_eq!(tiny[3], 0);
        let saved = error();
        assert_eq!(jolt_wgpu_last_error(std::ptr::null_mut(), 8), -1);
        assert_eq!(error(), saved);
        assert_eq!(jolt_wgpu_destroy_context(-123), -1);
        assert!(error().contains("invalid context"));
        check("layout_and_diagnostics", 4);
        #[cfg(feature = "test-panic")]
        {
            let mut p = cfg.clone();
            p[4..8].copy_from_slice(&0x50414e49u32.to_le_bytes());
            assert_eq!(jolt_wgpu_create_context(p.as_ptr(), p.len()), -99);
            assert!(error().contains("injected ABI panic"));
            check("panic_boundary", 1);
        }
        let ctx = jolt_wgpu_create_context(cfg.as_ptr(), cfg.len());
        assert!(ctx > 0, "{}", error());
        struct Guard(i64);
        impl Drop for Guard {
            fn drop(&mut self) {
                unsafe {
                    jolt_wgpu_destroy_context(self.0);
                }
            }
        }
        let _guard = Guard(ctx);
        ok(jolt_wgpu_attach_surface(
            ctx,
            2,
            64,
            64,
            std::ptr::null(),
            0,
        ));
        let mut caps = [0u8; 37];
        assert_eq!(
            jolt_wgpu_query_capabilities(ctx, caps.as_mut_ptr(), caps.len()),
            37
        );
        assert_eq!(&caps[..4], &1u32.to_le_bytes());
        assert_eq!(jolt_wgpu_poll(ctx, 1, std::ptr::null_mut(), 0), 27);
        let mut short = [0u8; 26];
        assert_eq!(jolt_wgpu_poll(ctx, 0, short.as_mut_ptr(), 26), 27);
        assert_eq!(short, [0; 26]);
        let mut events = [0u8; 128];
        assert_eq!(jolt_wgpu_poll(ctx, 0, events.as_mut_ptr(), 128), 27);
        assert_eq!(&events[..2], &2u16.to_le_bytes());
        assert_eq!(shim::test_reject_corpus(ctx), 272);
        assert_eq!(jolt_wgpu_poll(ctx, 0, events.as_mut_ptr(), events.len()), 0);
        check("validator_zero_submission", 272);
        // Unknown opcodes and all incomplete/nested pass forms must have zero submission.
        let mut invalid = header(1);
        invalid.extend(0xffffu16.to_le_bytes());
        assert_eq!(
            jolt_wgpu_submit_frame(ctx, invalid.as_ptr(), invalid.len()),
            -7
        );
        let mut nested = header(1);
        pass(&mut nested, [0.; 4]);
        pass(&mut nested, [0.; 4]);
        assert_eq!(
            jolt_wgpu_submit_frame(ctx, nested.as_ptr(), nested.len()),
            -7
        );
        let mut incomplete = header(1);
        pass(&mut incomplete, [0.; 4]);
        for end in 13..incomplete.len() + 1 {
            assert_eq!(
                jolt_wgpu_submit_frame(ctx, incomplete.as_ptr(), end),
                -7,
                "truncation at {end}"
            );
        }
        assert_eq!(jolt_wgpu_poll(ctx, 0, events.as_mut_ptr(), 128), 0);
        assert_eq!(shim::test_submission_count(ctx), 0);
        let mut pipeline = 1u32.to_le_bytes().to_vec();
        pipeline.extend(0u32.to_le_bytes());
        pipeline.extend([1, 0, 0, 0, 0, 0, 0, 0]);
        pipeline.extend(SHADER.as_bytes());
        ok(jolt_wgpu_create_pipeline(
            ctx,
            1,
            pipeline.as_ptr(),
            pipeline.len(),
        ));
        let mut frame = header(7);
        pass(&mut frame, [0.1, 0.2, 0.3, 1.]);
        frame.extend(2u16.to_le_bytes());
        let second = frame.len();
        pass(&mut frame, [0.1, 0.2, 0.3, 1.]);
        frame[second + 18] = 0; // LOAD preserves the clear from the preceding pass.
        frame.extend(5u16.to_le_bytes());
        frame.extend(1u64.to_le_bytes());
        frame.extend(11u16.to_le_bytes());
        frame.extend(3u32.to_le_bytes());
        frame.extend(0u32.to_le_bytes());
        frame.extend(1u32.to_le_bytes());
        frame.extend(2u16.to_le_bytes());
        ok(jolt_wgpu_submit_frame(ctx, frame.as_ptr(), frame.len()));
        assert_eq!(shim::test_submission_count(ctx), 1);
        assert_eq!(jolt_wgpu_poll(ctx, 1, events.as_mut_ptr(), 128), 14);
        assert_eq!(&events[2..10], &7u64.to_le_bytes());
        let mut pixels = vec![0u8; 64 * 64 * 4];
        assert_eq!(
            jolt_wgpu_test_readback(ctx, 0, 0, 0, 0, 64, 64, pixels.as_mut_ptr(), pixels.len()),
            pixels.len() as i64,
            "{}",
            error()
        );
        let close = |pixel: &[u8], expected: [u8; 4]| {
            for (actual, want) in pixel.iter().zip(expected) {
                assert!(
                    (*actual as i16 - want as i16).abs() <= 1,
                    "actual={pixel:?}, expected={expected:?}"
                );
            }
        };
        close(
            &pixels[(32 * 64 + 32) * 4..(32 * 64 + 32) * 4 + 4],
            [204, 102, 51, 255],
        );
        close(&pixels[..4], [26, 51, 77, 255]);
        println!(
            "center {:?}, corner {:?}; tolerance ±1/255",
            &pixels[(32 * 64 + 32) * 4..(32 * 64 + 32) * 4 + 4],
            &pixels[..4]
        );
        check("ordered_pass_readback_pixels", 2);
        // A later malformed record cannot execute an earlier valid clear/pass.
        let mut broken = frame.clone();
        broken.extend(0xffffu16.to_le_bytes());
        assert_eq!(
            jolt_wgpu_submit_frame(ctx, broken.as_ptr(), broken.len()),
            -7
        );
        assert_eq!(shim::test_submission_count(ctx), 1);
        let mut after = vec![0; pixels.len()];
        jolt_wgpu_test_readback(ctx, 0, 0, 0, 0, 64, 64, after.as_mut_ptr(), after.len());
        assert_eq!(after, pixels);
        // Uniform bind group with a real dynamic offset, not a mocked upload.
        ok(jolt_wgpu_create_buffer(ctx, 2, 9, 512));
        let mut uniform = vec![0u8; 192];
        for (i, n) in [0.2f32, 0.6, 0.8, 1.0].iter().enumerate() {
            uniform[i * 4..i * 4 + 4].copy_from_slice(&n.to_le_bytes());
        }
        ok(jolt_wgpu_write_buffer(
            ctx,
            2,
            256,
            uniform.as_ptr(),
            uniform.len(),
        ));
        let bound_source = format!(
            "struct Uniforms {{ data: array<vec4<f32>,12> }}; @group(0) @binding(0) var<uniform> u:Uniforms;\n{}",
            SHADER.replace("return vec4(0.8,0.4,0.2,1.0);", "return u.data[0];")
        );
        let mut bound_pipeline = pipeline[..16].to_vec();
        bound_pipeline.extend(bound_source.as_bytes());
        ok(jolt_wgpu_create_pipeline(
            ctx,
            3,
            bound_pipeline.as_ptr(),
            bound_pipeline.len(),
        ));
        let mut bound = header(8);
        pass(&mut bound, [0.1, 0.2, 0.3, 1.]);
        bound.extend(5u16.to_le_bytes());
        bound.extend(3u64.to_le_bytes());
        bound.extend(8u16.to_le_bytes());
        bound.extend(2u64.to_le_bytes());
        bound.extend(256u32.to_le_bytes());
        bound.extend(11u16.to_le_bytes());
        bound.extend(3u32.to_le_bytes());
        bound.extend(0u32.to_le_bytes());
        bound.extend(1u32.to_le_bytes());
        bound.extend(2u16.to_le_bytes());
        ok(jolt_wgpu_submit_frame(ctx, bound.as_ptr(), bound.len()));
        assert_eq!(
            jolt_wgpu_test_readback(ctx, 0, 0, 0, 0, 64, 64, after.as_mut_ptr(), after.len()),
            after.len() as i64
        );
        close(
            &after[(32 * 64 + 32) * 4..(32 * 64 + 32) * 4 + 4],
            [51, 153, 204, 255],
        );
        check("dynamic_uniform_offset", 1);
        // Texture uploads, explicit views, sampler creation, and resource retirement.
        let mut desc = 1u32.to_le_bytes().to_vec();
        desc.extend(4u32.to_le_bytes());
        desc.extend(4u32.to_le_bytes());
        desc.extend(1u16.to_le_bytes());
        desc.extend(7u16.to_le_bytes());
        desc.extend(1u32.to_le_bytes());
        desc.extend(1u32.to_le_bytes());
        ok(jolt_wgpu_create_texture(ctx, 4, desc.as_ptr(), desc.len()));
        let texels = vec![128u8; 64];
        ok(jolt_wgpu_write_texture(
            ctx,
            4,
            0,
            texels.as_ptr(),
            texels.len(),
        ));
        let mut read = vec![0u8; 64];
        assert_eq!(
            jolt_wgpu_test_readback(ctx, 4, 0, 0, 0, 4, 4, read.as_mut_ptr(), read.len()),
            64
        );
        assert_eq!(read, texels);
        let mut view = 1u32.to_le_bytes().to_vec();
        view.extend(0u32.to_le_bytes());
        view.extend(1u32.to_le_bytes());
        view.extend([0; 4]);
        ok(jolt_wgpu_create_texture_view(
            ctx,
            5,
            4,
            view.as_ptr(),
            view.len(),
        ));
        let mut sampler = 1u32.to_le_bytes().to_vec();
        sampler.resize(14, 0);
        ok(jolt_wgpu_create_sampler(
            ctx,
            6,
            sampler.as_ptr(),
            sampler.len(),
        ));
        // Leave the existing pending presentation untouched by running the mesh
        // probe only after the legacy resize assertions below.
        // Out-of-range mips are malformed input, not an enabled-device refusal.
        let mut bad_view = view.clone();
        bad_view[4..8].copy_from_slice(&1u32.to_le_bytes());
        assert_eq!(
            jolt_wgpu_create_texture_view(ctx, 7, 4, bad_view.as_ptr(), bad_view.len()),
            -7
        );
        bad_view[4..8].copy_from_slice(&u32::MAX.to_le_bytes());
        assert_eq!(
            jolt_wgpu_create_texture_view(ctx, 8, 4, bad_view.as_ptr(), bad_view.len()),
            -7
        );
        assert_eq!(
            jolt_wgpu_create_texture_view(ctx, 9, 999, view.as_ptr(), view.len()),
            -2
        );
        let mut depth_desc = desc.clone();
        depth_desc[12..14].copy_from_slice(&5u16.to_le_bytes());
        depth_desc[14..16].copy_from_slice(&6u16.to_le_bytes());
        ok(jolt_wgpu_create_texture(
            ctx,
            10,
            depth_desc.as_ptr(),
            depth_desc.len(),
        ));
        let mut depth_view = view.clone();
        depth_view[12..14].copy_from_slice(&1u16.to_le_bytes());
        ok(jolt_wgpu_create_texture_view(
            ctx,
            11,
            10,
            depth_view.as_ptr(),
            depth_view.len(),
        ));
        assert_eq!(
            jolt_wgpu_write_texture(ctx, 10, 0, texels.as_ptr(), texels.len()),
            -8
        );
        assert_eq!(
            jolt_wgpu_write_texture(ctx, 10, 0, texels.as_ptr(), texels.len()),
            -2
        );
        assert_eq!(
            jolt_wgpu_create_texture_view(ctx, 12, 10, depth_view.as_ptr(), depth_view.len()),
            -2
        );
        let mut poisoned = header(9);
        pass(&mut poisoned, [0.; 4]);
        poisoned[14..22].copy_from_slice(&(-1i64).to_le_bytes());
        poisoned[22..30].copy_from_slice(&11i64.to_le_bytes());
        poisoned.extend(2u16.to_le_bytes());
        let submissions = shim::test_submission_count(ctx);
        assert_eq!(
            jolt_wgpu_submit_frame(ctx, poisoned.as_ptr(), poisoned.len()),
            -2
        );
        assert_eq!(shim::test_submission_count(ctx), submissions);
        check("view_ranges_and_depth_poisoning", 7);
        for id in 1..=6 {
            ok(jolt_wgpu_destroy_resource(ctx, id));
        }
        assert_eq!(jolt_wgpu_destroy_resource(ctx, 2), -2);
        assert_eq!(jolt_wgpu_create_buffer(ctx, 2, 9, 512), -2); // never reuse a logical ID
        ok(jolt_wgpu_resize(ctx, 32, 32));
        assert_eq!(
            jolt_wgpu_poll(ctx, 1, events.as_mut_ptr(), events.len()),
            41
        );
        assert_eq!(&events[28..32], &1u32.to_le_bytes()); // resize preserves surface epoch
        ok(jolt_wgpu_resize(ctx, 64, 64));
        gpu_drain(ctx);
        mesh_sphere_probe(ctx);
        ok(jolt_wgpu_detach_surface(ctx));
        check("resources_and_resize", 1);
    }
    unsafe {
        layout_two_readback();
        layout_two_phase3_readback();
        layout_two_phase4_readback();
    }
}

// Uses only the public ABI: Packed12F, u32 indices, dynamic uniform offset,
// aligned nonzero light segment, procedural texture and the built-in mesh kind.
unsafe fn mesh_sphere_probe(ctx: i64) {
    let upload = |id, usage, data: &[u8]| {
        ok(jolt_wgpu_create_buffer(ctx, id, usage, data.len() as u64));
        ok(jolt_wgpu_write_buffer(
            ctx,
            id,
            0,
            data.as_ptr(),
            data.len(),
        ));
    };
    let floats = |values: &[f32]| {
        values
            .iter()
            .flat_map(|v| v.to_le_bytes())
            .collect::<Vec<_>>()
    };
    let mut vertices = Vec::new();
    let mut indices = Vec::new();
    let (rows, cols) = (32u32, 64u32);
    for row in 0..=rows {
        let theta = row as f32 * std::f32::consts::PI / rows as f32;
        for col in 0..=cols {
            let phi = col as f32 * std::f32::consts::TAU / cols as f32;
            let [x, y, z] = [
                theta.sin() * phi.cos(),
                theta.cos(),
                theta.sin() * phi.sin(),
            ];
            vertices.extend(floats(&[
                x * 0.85,
                y * 0.85,
                0.5 - z * 0.25, // The whole sphere lies inside [0,w].
                col as f32 / cols as f32,
                row as f32 / rows as f32,
                x,
                y,
                z,
                1.,
                1.,
                1.,
                1.,
            ]));
            if row < rows && col < cols {
                let a = row * (cols + 1) + col;
                let b = a + cols + 1;
                for i in [a, b, a + 1, a + 1, b, b + 1] {
                    indices.extend(i.to_le_bytes());
                }
            }
        }
    }
    upload(20, 3, &vertices);
    upload(21, 5, &indices);
    let mut matrices = vec![0u8; 512];
    for matrix in 0..3 {
        for i in 0..4 {
            let offset = 256 + matrix * 64 + i * 20;
            matrices[offset..offset + 4].copy_from_slice(&1f32.to_le_bytes());
        }
    }
    upload(22, 9, &matrices);
    let mut lights = vec![0u8; 256];
    lights.extend(floats(&[
        0., 0., 3., 2., 0.2, 0.2, 0.2, 32., 0., 0., 0., 1., 1., 1., 1., 0.08, 0., 0., 0., 0., 0.,
        0., 0., 0., 1., 1., 1., 0.9, 1., 0., 0.25, 0., 1., 0., 0., 0.,
    ]));
    upload(23, 17, &lights);
    let mut desc = 1u32.to_le_bytes().to_vec();
    desc.extend(8u32.to_le_bytes());
    desc.extend(8u32.to_le_bytes());
    desc.extend(1u16.to_le_bytes());
    desc.extend(5u16.to_le_bytes());
    desc.extend(1u32.to_le_bytes());
    desc.extend(1u32.to_le_bytes());
    ok(jolt_wgpu_create_texture(ctx, 24, desc.as_ptr(), desc.len()));
    let texels: Vec<u8> = (0..64)
        .flat_map(|i| {
            if i % 8 < 4 {
                [20, 80, 220, 255]
            } else {
                [30, 110, 240, 255]
            }
        })
        .collect();
    ok(jolt_wgpu_write_texture(
        ctx,
        24,
        0,
        texels.as_ptr(),
        texels.len(),
    ));
    let mut view = 1u32.to_le_bytes().to_vec();
    view.extend(0u32.to_le_bytes());
    view.extend(1u32.to_le_bytes());
    view.extend([0; 4]);
    ok(jolt_wgpu_create_texture_view(
        ctx,
        25,
        24,
        view.as_ptr(),
        view.len(),
    ));
    let mut sampler = 1u32.to_le_bytes().to_vec();
    sampler.resize(14, 0);
    ok(jolt_wgpu_create_sampler(
        ctx,
        26,
        sampler.as_ptr(),
        sampler.len(),
    ));
    let mut cfg = 1u32.to_le_bytes().to_vec();
    cfg.extend(2u32.to_le_bytes());
    cfg.extend([1, 1, 3, 0, 0, 0, 0, 0]);
    ok(jolt_wgpu_create_pipeline(ctx, 27, cfg.as_ptr(), cfg.len()));
    let mut frame = header(100);
    pass(&mut frame, [0., 0., 0., 1.]);
    frame[22..30].copy_from_slice(&0u64.to_le_bytes());
    for (op, id) in [(5u16, 27u64), (6, 20), (7, 21), (8, 22), (10, 23)] {
        frame.extend(op.to_le_bytes());
        frame.extend(id.to_le_bytes());
        match op {
            6 => frame.extend(0u64.to_le_bytes()),
            7 => {
                frame.push(1);
                frame.extend(0u64.to_le_bytes());
            }
            8 => frame.extend(256u32.to_le_bytes()),
            10 => {
                frame.extend(256u32.to_le_bytes());
                frame.extend(2u32.to_le_bytes());
            }
            _ => {}
        }
    }
    frame.extend(9u16.to_le_bytes());
    frame.push(0);
    frame.extend(25u64.to_le_bytes());
    frame.extend(26u64.to_le_bytes());
    frame.extend(12u16.to_le_bytes());
    for n in [rows * cols * 6, 0, 0, 1] {
        frame.extend(n.to_le_bytes());
    }
    frame.extend(2u16.to_le_bytes());
    ok(jolt_wgpu_submit_frame(ctx, frame.as_ptr(), frame.len()));
    let mut pixels = vec![0; 64 * 64 * 4];
    assert_eq!(
        jolt_wgpu_test_readback(ctx, 0, 0, 0, 0, 64, 64, pixels.as_mut_ptr(), pixels.len()),
        pixels.len() as i64,
        "{}",
        error()
    );
    let pixel = |x: usize| &pixels[(32 * 64 + x) * 4..(32 * 64 + x) * 4 + 4];
    let (shadow, lit) = (pixel(16), pixel(48));
    assert!(lit[2] > shadow[2] + 40, "lit={lit:?} shadow={shadow:?}");
    assert!(
        lit[2] > lit[0] + 60 && lit[2] > lit[1] + 30,
        "texture tint {lit:?}"
    );
    println!("MESH_READBACK lit={lit:?} shadow={shadow:?} hemisphere=PASS texture-tint=PASS");
    let mut events = [0u8; 128];
    assert_eq!(
        jolt_wgpu_poll(ctx, 1, events.as_mut_ptr(), events.len()),
        14
    );
    check("lit_textured_indexed_sphere", 2);
}

unsafe fn gpu_drain(ctx: i64) {
    let mut events = [0u8; 128];
    assert_eq!(
        jolt_wgpu_poll(ctx, 1, events.as_mut_ptr(), events.len()),
        27
    );
}

unsafe fn layout_two_readback() {
    let mut cfg = context_cfg();
    cfg[..4].copy_from_slice(&2u32.to_le_bytes());
    let ctx = jolt_wgpu_create_context(cfg.as_ptr(), cfg.len());
    assert!(ctx > 0, "{}", error());
    struct Guard(i64);
    impl Drop for Guard {
        fn drop(&mut self) {
            unsafe {
                jolt_wgpu_destroy_context(self.0);
            }
        }
    }
    let _guard = Guard(ctx);
    ok(jolt_wgpu_attach_surface(
        ctx,
        2,
        16,
        16,
        std::ptr::null(),
        0,
    ));

    let texture = |id, format: u16, usage: u16, samples: u32| {
        let mut desc = 2u32.to_le_bytes().to_vec();
        desc.extend(16u32.to_le_bytes());
        desc.extend(16u32.to_le_bytes());
        desc.extend(format.to_le_bytes());
        desc.extend(usage.to_le_bytes());
        desc.extend(1u32.to_le_bytes());
        desc.extend(samples.to_le_bytes());
        jolt_wgpu_create_texture(ctx, id, desc.as_ptr(), desc.len())
    };
    let view = |id, parent| {
        let mut desc = [0; 16];
        desc[0] = 1;
        desc[8] = 1;
        ok(jolt_wgpu_create_texture_view(
            ctx,
            id,
            parent,
            desc.as_ptr(),
            desc.len(),
        ));
    };
    let frame = |id, color| {
        let mut cmd = header(90);
        cmd[0] = 2;
        pass(&mut cmd, color);
        cmd[14..22].copy_from_slice(&u64::to_le_bytes(id));
        cmd
    };
    let pipeline = |id, samples: u32| {
        let mut desc = vec![0; 48];
        desc[0] = 2;
        desc[8] = 1;
        desc[12..16].copy_from_slice(&samples.to_le_bytes());
        desc[24..28].copy_from_slice(&(SHADER.len() as u32).to_le_bytes());
        desc.extend(SHADER.as_bytes());
        ok(jolt_wgpu_create_pipeline(
            ctx,
            id,
            desc.as_ptr(),
            desc.len(),
        ));
    };
    let finish = |mut cmd: Vec<u8>| {
        cmd.extend(2u16.to_le_bytes());
        jolt_wgpu_submit_frame(ctx, cmd.as_ptr(), cmd.len())
    };
    let pixel = |id, x, y| {
        let mut rgba = [0; 4];
        assert_eq!(
            jolt_wgpu_test_readback(ctx, id, 0, x, y, 1, 1, rgba.as_mut_ptr(), 4),
            4,
            "{}",
            error()
        );
        rgba
    };

    assert_eq!(texture(1, 10, 4, 1), -8);
    assert_eq!(texture(2, 4, 2, 4), -8);
    ok(texture(3, 1, 6, 4));
    ok(texture(4, 1, 7, 1));
    view(5, 3);
    view(6, 4);
    pipeline(7, 1);
    pipeline(8, 4);
    let mut msaa = frame(5, [0.0, 0.0, 0.0, 1.0]);
    msaa.extend(0x16u16.to_le_bytes());
    msaa.extend(6u64.to_le_bytes());
    msaa.extend(5u16.to_le_bytes());
    let mut wrong = msaa.clone();
    wrong.extend(7u64.to_le_bytes());
    let before = test_submission_count(ctx);
    assert_eq!(finish(wrong), -7);
    assert_eq!(test_submission_count(ctx), before);
    msaa.extend(8u64.to_le_bytes());
    msaa.extend(11u16.to_le_bytes());
    for n in [3u32, 0, 1] {
        msaa.extend(n.to_le_bytes());
    }
    ok(finish(msaa));
    assert_eq!(pixel(4, 8, 8), [204, 102, 51, 255]);
    assert_eq!(pixel(4, 0, 0), [0, 0, 0, 255]);

    ok(texture(70, 1, 19, 1));
    ok(texture(71, 1, 1, 1));
    view(72, 70);
    let mut resolve = frame(5, [0.0, 0.5, 1.0, 1.0]);
    resolve[31] = 1; // Discard the transient MSAA attachment.
    resolve.extend(0x16u16.to_le_bytes());
    resolve.extend(72u64.to_le_bytes());
    resolve.extend(0x17u16.to_le_bytes());
    resolve.extend(0u64.to_le_bytes());
    resolve.extend(1u64.to_le_bytes());
    resolve.extend(2u16.to_le_bytes());
    resolve.extend(0x15u16.to_le_bytes());
    resolve.extend(70u64.to_le_bytes());
    resolve.extend(71u64.to_le_bytes());
    for value in [0u32, 0, 16, 16] {
        resolve.extend(value.to_le_bytes());
    }
    let copy_start = resolve.len() - 34;
    let mut early_copy = resolve[..12].to_vec();
    early_copy.extend(&resolve[copy_start..]);
    early_copy.extend(&resolve[12..copy_start]);
    assert_eq!(
        jolt_wgpu_submit_frame(ctx, early_copy.as_ptr(), early_copy.len()),
        -7
    );
    ok(jolt_wgpu_submit_frame(ctx, resolve.as_ptr(), resolve.len()));
    // Resolve-into-persistent + copy readback of the 0.5-green clear color sits
    // on the 127.5 unorm rounding boundary: Metal yields 128, NVIDIA/Vulkan 127.
    // Use the file's established ±1/255 pixel tolerance, within the documented
    // 2/255 SDR budget (docs/design/dao.nao.wgpu.md §9). This legacy ABI
    // probe is opt-in until the P3 command seam can exercise the same oracle.
    for (actual, expected) in pixel(71, 8, 8).into_iter().zip([0u8, 128, 255, 255]) {
        assert!(actual.abs_diff(expected) <= 1, "depth-poisoning pixel: {actual} vs {expected}");
    }
    ok(jolt_wgpu_destroy_resource(ctx, 70));
    assert_eq!(finish(frame(72, [0.0; 4])), -7);
    ok(jolt_wgpu_destroy_resource(ctx, 72));

    ok(texture(9, 1, 23, 1));
    view(10, 9);
    let revision = |expected: u64, next: u64, load: bool| {
        let mut cmd = frame(10, [0.0, 0.0, 1.0, 1.0]);
        cmd[30] = u8::from(!load);
        cmd.extend(0x17u16.to_le_bytes());
        cmd.extend(expected.to_le_bytes());
        cmd.extend(next.to_le_bytes());
        cmd
    };
    ok(finish(revision(0, 1, false)));
    let mut update = revision(1, 2, true);
    update.extend(4u16.to_le_bytes());
    for n in [7u32, 7, 2, 2] {
        update.extend(n.to_le_bytes());
    }
    update.extend(5u16.to_le_bytes());
    update.extend(7u64.to_le_bytes());
    update.extend(11u16.to_le_bytes());
    for n in [3u32, 0, 1] {
        update.extend(n.to_le_bytes());
    }
    ok(finish(update));
    let before = test_submission_count(ctx);
    assert_eq!(finish(revision(1, 3, true)), -7);
    assert_eq!(test_submission_count(ctx), before);
    assert_eq!(pixel(9, 8, 8), [204, 102, 51, 255]);
    assert_eq!(pixel(9, 8, 6), [0, 0, 255, 255]);
    for kind in 12u32..=23 {
        let mut desc = [0; 48];
        desc[0] = 2;
        desc[4..8].copy_from_slice(&kind.to_le_bytes());
        desc[8] = 1;
        desc[12] = 1;
        if kind == 16 {
            desc[9] = 2;
            desc[17] = 2;
        }
        ok(jolt_wgpu_create_pipeline(
            ctx,
            u64::from(kind) + 20,
            desc.as_ptr(),
            desc.len(),
        ));
    }
    let mut vertices = Vec::new();
    for [x, y] in [
        [-1.0f32, -1.0],
        [1.0, -1.0],
        [1.0, 1.0],
        [-1.0, -1.0],
        [1.0, 1.0],
        [-1.0, 1.0],
    ] {
        for n in [x, y, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0] {
            vertices.extend(n.to_le_bytes());
        }
    }
    let mut uniform = [0u8; 192];
    for (word, value) in [
        (0, 1.0f32),
        (5, 1.0),
        (10, 1.0),
        (15, 1.0),
        (16, -0.75),
        (17, -0.75),
        (18, 1.5),
        (19, 1.5),
        (20, 0.4),
        (21, 0.4),
        (22, 0.4),
        (23, 0.4),
        (25, 1.0),
        (27, 1.0),
    ] {
        uniform[word * 4..word * 4 + 4].copy_from_slice(&value.to_le_bytes());
    }
    ok(jolt_wgpu_create_buffer(ctx, 50, 3, vertices.len() as u64));
    ok(jolt_wgpu_write_buffer(
        ctx,
        50,
        0,
        vertices.as_ptr(),
        vertices.len(),
    ));
    ok(jolt_wgpu_create_buffer(ctx, 51, 9, uniform.len() as u64));
    ok(jolt_wgpu_write_buffer(
        ctx,
        51,
        0,
        uniform.as_ptr(),
        uniform.len(),
    ));
    let mut rrect = frame(0, [0.0, 0.0, 0.0, 1.0]);
    for (op, id) in [(5u16, 33u64), (6, 50), (8, 51)] {
        rrect.extend(op.to_le_bytes());
        rrect.extend(id.to_le_bytes());
        if op == 6 {
            rrect.extend(0u64.to_le_bytes());
        }
        if op == 8 {
            rrect.extend(0u32.to_le_bytes());
        }
    }
    rrect.extend(11u16.to_le_bytes());
    for n in [6u32, 0, 1] {
        rrect.extend(n.to_le_bytes());
    }
    let mut viewport = rrect[..rrect.len() - 14].to_vec();
    viewport.extend(0x19u16.to_le_bytes());
    for value in [0.0f32, 0.0, 4.0, 4.0, 0.0, 1.0] {
        viewport.extend(value.to_le_bytes());
    }
    viewport.extend(&rrect[rrect.len() - 14..]);
    viewport.extend(0x1au16.to_le_bytes());
    viewport.extend(&rrect[rrect.len() - 14..]);
    ok(finish(viewport));
    assert_eq!(pixel(0, 2, 2), [0, 255, 0, 255]);
    assert_eq!(pixel(0, 8, 8), [0, 255, 0, 255]);
    ok(finish(rrect.clone()));
    assert_eq!(pixel(0, 8, 8), [0, 255, 0, 255]);
    assert_eq!(pixel(0, 1, 1), [0, 0, 0, 255]);

    let mut sampler = [0; 14];
    sampler[0] = 1;
    ok(jolt_wgpu_create_sampler(
        ctx,
        73,
        sampler.as_ptr(),
        sampler.len(),
    ));
    // Explicit LOD 1 resolves to the highest visible mip. Use primary
    // colors so the comparison is exact on both linear and sRGB surfaces.
    let mut mip_desc = [0u8; 24];
    mip_desc[0] = 2;
    mip_desc[4] = 2;
    mip_desc[8] = 2;
    mip_desc[12] = 1;
    mip_desc[14] = 4;
    mip_desc[16] = 2;
    mip_desc[20] = 1;
    ok(jolt_wgpu_create_texture(
        ctx,
        200,
        mip_desc.as_ptr(),
        mip_desc.len(),
    ));
    let red = [255, 0, 0, 255].repeat(4);
    let blue = [0, 0, 255, 255];
    ok(jolt_wgpu_write_texture(
        ctx,
        200,
        0,
        red.as_ptr(),
        red.len(),
    ));
    ok(jolt_wgpu_write_texture(
        ctx,
        200,
        1,
        blue.as_ptr(),
        blue.len(),
    ));
    view(201, 200);
    let mut full_view = [0u8; 16];
    full_view[0] = 1;
    full_view[8] = 2;
    ok(jolt_wgpu_create_texture_view(
        ctx,
        202,
        200,
        full_view.as_ptr(),
        full_view.len(),
    ));
    let mip_shader = SHADER.replace(
        "@fragment fn fs_main()->@location(0) vec4<f32> {return vec4(0.8,0.4,0.2,1.0);}",
        r#"
@group(1) @binding(0) var image: texture_2d<f32>;
@group(1) @binding(1) var image_sampler: sampler;
@fragment fn fs_main()->@location(0) vec4<f32> {
    return textureSampleLevel(image, image_sampler, vec2(0.5, 0.5), 1.0);
}
"#,
    );
    let mut mip_pipeline = vec![0u8; 48];
    mip_pipeline[0] = 2;
    mip_pipeline[4] = 1;
    mip_pipeline[12] = 1;
    mip_pipeline[24..28].copy_from_slice(&(mip_shader.len() as u32).to_le_bytes());
    mip_pipeline.extend(mip_shader.as_bytes());
    ok(jolt_wgpu_create_pipeline(
        ctx,
        203,
        mip_pipeline.as_ptr(),
        mip_pipeline.len(),
    ));
    for (texture_view, expected) in [(201u64, [255, 0, 0, 255]), (202, blue)] {
        let mut cmd = frame(0, [0.0, 0.0, 0.0, 1.0]);
        cmd.extend(5u16.to_le_bytes());
        cmd.extend(203u64.to_le_bytes());
        cmd.extend(9u16.to_le_bytes());
        cmd.push(0);
        cmd.extend(texture_view.to_le_bytes());
        cmd.extend(73u64.to_le_bytes());
        cmd.extend(11u16.to_le_bytes());
        for n in [3u32, 0, 1] {
            cmd.extend(n.to_le_bytes());
        }
        ok(finish(cmd));
        assert_eq!(pixel(0, 8, 8), expected);
    }
    check("distinct_mip_view_readback", 2);

    let mut paints = [0u8; 1152];
    paints[28..32].copy_from_slice(&2u32.to_le_bytes());
    paints[..4].copy_from_slice(&(-1.0f32).to_le_bytes());
    for word in [2, 12, 15, 22, 23, 24] {
        paints[word * 4..word * 4 + 4].copy_from_slice(&1.0f32.to_le_bytes());
    }
    ok(jolt_wgpu_create_buffer(ctx, 74, 17, paints.len() as u64));
    ok(jolt_wgpu_write_buffer(
        ctx,
        74,
        0,
        paints.as_ptr(),
        paints.len(),
    ));
    ok(texture(75, 6, 2, 1));
    view(76, 75);
    for (kind, expected) in [
        (12u64, [255, 255, 255, 255]),
        (14, [120, 0, 135, 255]),
        (15, [0, 255, 0, 255]),
        (16, [0, 0, 255, 255]),
        (17, [0, 255, 0, 255]),
        (23, [120, 0, 135, 255]),
    ] {
        let mut cmd = rrect.clone();
        cmd[56..64].copy_from_slice(&(kind + 20).to_le_bytes());
        let draw = cmd.split_off(cmd.len() - 14);
        if matches!(kind, 12 | 17) {
            cmd.extend(9u16.to_le_bytes());
            cmd.push(0);
            cmd.extend(6u64.to_le_bytes());
            cmd.extend(73u64.to_le_bytes());
        }
        if matches!(kind, 14 | 23) {
            cmd.extend(10u16.to_le_bytes());
            cmd.extend(74u64.to_le_bytes());
            cmd.extend(0u32.to_le_bytes());
            cmd.extend(23u32.to_le_bytes());
        }
        if kind == 16 {
            cmd[22..30].copy_from_slice(&76u64.to_le_bytes());
            cmd[42..46].copy_from_slice(&1.0f32.to_le_bytes());
            cmd.extend([0x18, 0, 0]);
        }
        cmd.extend(draw);
        ok(finish(cmd));
        for (actual, expected) in pixel(0, 8, 8).into_iter().zip(expected) {
            assert!(
                actual.abs_diff(expected) <= 1,
                "shader kind {kind}: {actual} vs {expected}"
            );
        }
    }

    let mut taa = revision(2, 3, true);
    taa.extend(5u16.to_le_bytes());
    taa.extend(40u64.to_le_bytes());
    taa.extend(0x1cu16.to_le_bytes());
    for value in [6u64, 0, 0, 0, 0] {
        taa.extend(value.to_le_bytes());
    }
    taa.extend(11u16.to_le_bytes());
    for n in [3u32, 0, 1] {
        taa.extend(n.to_le_bytes());
    }
    ok(finish(taa));
    assert_eq!(pixel(9, 8, 8), [204, 102, 51, 255]);
    assert_eq!(pixel(9, 0, 0), [0, 0, 0, 255]);

    uniform.fill(0);
    for word in [0, 5, 10, 15, 16, 21, 26, 31, 32] {
        uniform[word * 4..word * 4 + 4].copy_from_slice(&1.0f32.to_le_bytes());
    }
    ok(jolt_wgpu_write_buffer(
        ctx,
        51,
        0,
        uniform.as_ptr(),
        uniform.len(),
    ));
    ok(texture(52, 1, 7, 1));
    view(53, 52);
    ok(finish(frame(53, [1.0 / 16.0, 0.0, 0.0, 1.0])));
    ok(texture(77, 1, 4, 1));
    view(78, 77);
    let mut current = [0u8; 16 * 16 * 4];
    for (i, rgba) in current.as_chunks_mut::<4>().0.iter_mut().enumerate() {
        rgba.copy_from_slice(if i % 16 == 7 {
            &[204, 102, 51, 255]
        } else {
            &[0, 0, 0, 255]
        });
    }
    ok(jolt_wgpu_write_texture(
        ctx,
        77,
        0,
        current.as_ptr(),
        current.len(),
    ));
    let mut stripe = revision(0, 4, false);
    stripe[34..46].fill(0);
    stripe.extend(4u16.to_le_bytes());
    for n in [7u32, 7, 1, 3] {
        stripe.extend(n.to_le_bytes());
    }
    stripe.extend(5u16.to_le_bytes());
    stripe.extend(7u64.to_le_bytes());
    stripe.extend(11u16.to_le_bytes());
    for n in [3u32, 0, 1] {
        stripe.extend(n.to_le_bytes());
    }
    ok(finish(stripe));
    uniform[128..132].copy_from_slice(&0.25f32.to_le_bytes());
    ok(jolt_wgpu_write_buffer(
        ctx,
        51,
        0,
        uniform.as_ptr(),
        uniform.len(),
    ));
    ok(texture(54, 1, 23, 1));
    view(55, 54);
    let mut temporal = frame(55, [0.0; 4]);
    temporal.extend(0x17u16.to_le_bytes());
    temporal.extend(0u64.to_le_bytes());
    temporal.extend(1u64.to_le_bytes());
    temporal.extend(5u16.to_le_bytes());
    temporal.extend(41u64.to_le_bytes());
    temporal.extend(8u16.to_le_bytes());
    temporal.extend(51u64.to_le_bytes());
    temporal.extend(0u32.to_le_bytes());
    temporal.extend(0x1cu16.to_le_bytes());
    let expected_offset = temporal.len() + 32;
    for value in [78u64, 0, 10, 53, 3] {
        temporal.extend(value.to_le_bytes());
    }
    temporal.extend(11u16.to_le_bytes());
    for n in [3u32, 0, 1] {
        temporal.extend(n.to_le_bytes());
    }
    let before = test_submission_count(ctx);
    assert_eq!(finish(temporal.clone()), -7);
    assert_eq!(test_submission_count(ctx), before);
    temporal[expected_offset..expected_offset + 8].copy_from_slice(&4u64.to_le_bytes());
    ok(finish(temporal));
    for (actual, expected) in pixel(54, 8, 8).into_iter().zip([153u8, 76, 38, 255]) {
        assert!(actual.abs_diff(expected) <= 1);
    }

    ok(texture(56, 5, 6, 1));
    view(57, 56);
    let mut depth_pass = frame(u64::MAX, [0.0; 4]);
    depth_pass[22..30].copy_from_slice(&57u64.to_le_bytes());
    ok(finish(depth_pass));
    let mut ao = frame(0, [0.0; 4]);
    ao.extend(5u16.to_le_bytes());
    ao.extend(38u64.to_le_bytes());
    ao.extend(8u16.to_le_bytes());
    ao.extend(51u64.to_le_bytes());
    ao.extend(0u32.to_le_bytes());
    ao.extend(0x1cu16.to_le_bytes());
    for value in [0u64, 57, 0, 0, 0] {
        ao.extend(value.to_le_bytes());
    }
    ao.extend(11u16.to_le_bytes());
    for n in [3u32, 0, 1] {
        ao.extend(n.to_le_bytes());
    }
    let mut bilateral = ao.clone();
    bilateral[56..64].copy_from_slice(&39u64.to_le_bytes());
    bilateral[80..88].copy_from_slice(&78u64.to_le_bytes());
    ok(finish(bilateral));
    let [r, g, b, a] = pixel(0, 8, 8);
    assert!((40..=50).contains(&r) && r == g && g == b && a == 255);
    ok(finish(ao));
    assert_eq!(pixel(0, 8, 8), [255; 4]);

    uniform.fill(0);
    for word in [0, 5, 10, 15, 16, 21, 26, 31, 32, 37, 42, 47] {
        uniform[word * 4..word * 4 + 4].copy_from_slice(&1.0f32.to_le_bytes());
    }
    uniform[46 * 4..47 * 4].copy_from_slice(&(-0.5f32).to_le_bytes());
    ok(jolt_wgpu_write_buffer(
        ctx,
        51,
        0,
        uniform.as_ptr(),
        uniform.len(),
    ));
    let mut shadowed = frame(0, [0.0; 4]);
    for (op, id) in [(5u16, 42u64), (6, 50), (8, 51)] {
        shadowed.extend(op.to_le_bytes());
        shadowed.extend(id.to_le_bytes());
        if op == 6 {
            shadowed.extend(0u64.to_le_bytes());
        }
        if op == 8 {
            shadowed.extend(0u32.to_le_bytes());
        }
    }
    shadowed.extend(0x1du16.to_le_bytes());
    shadowed.extend(1u32.to_le_bytes());
    shadowed.extend(57u64.to_le_bytes());
    shadowed.extend(1.0f32.to_le_bytes());
    shadowed.extend(0.0f32.to_le_bytes());
    let mut matrix = [0.0f32; 16];
    for word in [0, 5, 10, 15] {
        matrix[word] = 1.0;
    }
    matrix[14] = 0.5;
    for value in matrix {
        shadowed.extend(value.to_le_bytes());
    }
    shadowed.extend([0; 240]);
    shadowed.extend(11u16.to_le_bytes());
    for n in [6u32, 0, 1] {
        shadowed.extend(n.to_le_bytes());
    }
    ok(finish(shadowed.clone()));
    assert_eq!(pixel(0, 8, 8), [255; 4]);
    let mut occluder = frame(u64::MAX, [0.0; 4]);
    occluder[22..30].copy_from_slice(&57u64.to_le_bytes());
    occluder[50..54].copy_from_slice(&0.0f32.to_le_bytes());
    ok(finish(occluder));
    ok(finish(shadowed));
    assert_eq!(pixel(0, 8, 8), [0, 0, 0, 255]);

    let secondary = [2, 0, 0, 0, 1, 0, 0, 0];
    ok(jolt_wgpu_attach_surface(
        ctx,
        2,
        8,
        8,
        secondary.as_ptr(),
        secondary.len(),
    ));
    let mut clear_secondary = frame(0, [1.0, 0.0, 0.0, 1.0]);
    clear_secondary.splice(12..12, [0x1b, 0, 1, 0, 0, 0]);
    ok(finish(clear_secondary.clone()));
    ok(jolt_wgpu_attach_surface(
        ctx,
        4,
        0,
        0,
        secondary.as_ptr(),
        secondary.len(),
    ));
    assert_eq!(finish(clear_secondary), -11);
    ok(finish(frame(0, [1.0, 0.0, 1.0, 1.0])));
    assert_eq!(pixel(0, 15, 15), [255, 0, 255, 255]);

    let mut copy = header(91);
    copy[0] = 2;
    ok(texture(60, 1, 1, 1));
    copy.extend(0x15u16.to_le_bytes());
    copy.extend(4u64.to_le_bytes());
    copy.extend(60u64.to_le_bytes());
    for value in [7u32, 7, 2, 2] {
        copy.extend(value.to_le_bytes());
    }
    ok(jolt_wgpu_submit_frame(ctx, copy.as_ptr(), copy.len()));
    assert_eq!(pixel(60, 1, 1), [204, 102, 51, 255]);

    let mut secondary_copy = copy.clone();
    secondary_copy.splice(12..12, [0x1b, 0, 1, 0, 0, 0]);
    assert_eq!(
        jolt_wgpu_submit_frame(ctx, secondary_copy.as_ptr(), secondary_copy.len()),
        -11
    );
    let mut secondary_offscreen = frame(6, [0.0; 4]);
    secondary_offscreen.splice(12..12, [0x1b, 0, 1, 0, 0, 0]);
    assert_eq!(finish(secondary_offscreen), -11);
    ok(jolt_wgpu_detach_surface(ctx));
    assert_eq!(finish(frame(6, [0.0; 4])), -11);
    assert_eq!(jolt_wgpu_submit_frame(ctx, copy.as_ptr(), copy.len()), -11);

    cfg[8..16].copy_from_slice(&1u64.to_le_bytes()); // TEXTURE_COMPRESSION_BC
    cfg[16..24].copy_from_slice(&48u64.to_le_bytes());
    let bc = jolt_wgpu_create_context(cfg.as_ptr(), cfg.len());
    if bc == -4 {
        assert!(error().contains("requested features unavailable"));
    } else {
        assert!(bc > 0, "{}", error());
        let _bc_guard = Guard(bc);
        let mut desc = [0u8; 24];
        desc[0] = 2;
        desc[4] = 8;
        desc[8] = 8;
        desc[12] = 13; // BC4, 8 bytes per 4x4 block
        desc[14] = 4; // sampled
        desc[16] = 3;
        desc[20] = 1;
        ok(jolt_wgpu_create_texture(bc, 1, desc.as_ptr(), desc.len()));
        assert_eq!(
            jolt_wgpu_create_texture(bc, 2, desc.as_ptr(), desc.len()),
            -8
        );
        let data = [0u8; 32];
        for (mip, size) in [(0, 32), (1, 8), (2, 8)] {
            ok(jolt_wgpu_write_texture(bc, 1, mip, data.as_ptr(), size));
        }
        let mut capability = [0u8; 72];
        assert_eq!(
            jolt_wgpu_query_capabilities(bc, capability.as_mut_ptr(), capability.len()),
            72
        );
        assert_eq!(u64::from_le_bytes(capability[4..12].try_into().unwrap()), 1);
        assert_eq!(
            u64::from_le_bytes(capability[64..72].try_into().unwrap()),
            48
        );
        assert_eq!(jolt_wgpu_write_texture(bc, 1, 2, data.as_ptr(), 7), -7);
        assert_eq!(jolt_wgpu_write_texture(bc, 1, 2, data.as_ptr(), 8), -2);
        ok(jolt_wgpu_destroy_resource(bc, 1));
        ok(jolt_wgpu_create_texture(bc, 3, desc.as_ptr(), desc.len()));
    }
    check("layout_two_metal_readback", 30);
}

unsafe fn layout_two_phase3_readback() {
    let mut cfg = context_cfg();
    cfg[..4].copy_from_slice(&2u32.to_le_bytes());
    let ctx = jolt_wgpu_create_context(cfg.as_ptr(), cfg.len());
    assert!(ctx > 0, "{}", error());
    struct Guard(i64);
    impl Drop for Guard {
        fn drop(&mut self) {
            unsafe {
                jolt_wgpu_destroy_context(self.0);
            }
        }
    }
    let _guard = Guard(ctx);
    ok(jolt_wgpu_attach_surface(
        ctx,
        2,
        16,
        16,
        std::ptr::null(),
        0,
    ));

    let mut caps = [0u8; 72];
    assert_eq!(
        jolt_wgpu_query_capabilities(ctx, caps.as_mut_ptr(), caps.len()),
        72
    );
    let min_storage_align = u32::from_le_bytes(caps[21..25].try_into().unwrap()).max(256) as usize;

    let upload_buf = |id, usage, data: &[u8]| {
        ok(jolt_wgpu_create_buffer(ctx, id, usage, data.len() as u64));
        ok(jolt_wgpu_write_buffer(ctx, id, 0, data.as_ptr(), data.len()));
    };
    let floats = |vals: &[f32]| -> Vec<u8> { vals.iter().flat_map(|v| v.to_le_bytes()).collect() };
    let pack_verts = |pts: &[[f32; 3]], color: [f32; 4]| -> Vec<u8> {
        let mut out = Vec::with_capacity(pts.len() * 48);
        for &[x, y, z] in pts {
            out.extend(floats(&[
                x, y, z, 0.0, 0.0, 0.0, 0.0, 1.0, color[0], color[1], color[2], color[3],
            ]));
        }
        out
    };
    let make_pipeline =
        |id, kind: u32, depth_att: u8, depth_state: u8, stencil_mode: u8, wgsl: &str| {
            let mut desc = vec![0u8; 48];
            desc[0] = 2;
            desc[4..8].copy_from_slice(&kind.to_le_bytes());
            desc[8] = 1; // Rgba8Unorm
            desc[9] = depth_att;
            desc[10] = depth_state;
            desc[12..16].copy_from_slice(&1u32.to_le_bytes());
            desc[17] = stencil_mode;
            desc[24..28].copy_from_slice(&(wgsl.len() as u32).to_le_bytes());
            desc.extend(wgsl.as_bytes());
            ok(jolt_wgpu_create_pipeline(ctx, id, desc.as_ptr(), desc.len()));
        };
    let mut ident_uniform = [0f32; 48];
    for w in [0, 5, 10, 15, 16, 21, 26, 31, 32, 37, 42, 47] {
        ident_uniform[w] = 1.0;
    }
    upload_buf(1, 9, &floats(&ident_uniform));

    // White 1x1 texture + nearest sampler for kind 3/4.
    let mut tdesc = [0u8; 24];
    tdesc[0] = 2;
    tdesc[4] = 1;
    tdesc[8] = 1;
    tdesc[12] = 1;
    tdesc[14] = 4;
    tdesc[16] = 1;
    tdesc[20] = 1;
    ok(jolt_wgpu_create_texture(ctx, 2, tdesc.as_ptr(), tdesc.len()));
    ok(jolt_wgpu_write_texture(ctx, 2, 0, [255u8; 4].as_ptr(), 4));
    let mut vdesc = [0u8; 16];
    vdesc[0] = 1;
    vdesc[8] = 1;
    ok(jolt_wgpu_create_texture_view(ctx, 3, 2, vdesc.as_ptr(), vdesc.len()));
    let mut sdesc = [0u8; 14];
    sdesc[0] = 1;
    ok(jolt_wgpu_create_sampler(ctx, 4, sdesc.as_ptr(), sdesc.len()));

    // Depth24PlusStencil8 (format = 6) 16x16 + aspect=0 All view.
    let mut ds_desc = [0u8; 24];
    ds_desc[0] = 2;
    ds_desc[4..8].copy_from_slice(&16u32.to_le_bytes());
    ds_desc[8..12].copy_from_slice(&16u32.to_le_bytes());
    ds_desc[12..14].copy_from_slice(&6u16.to_le_bytes());
    ds_desc[14..16].copy_from_slice(&2u16.to_le_bytes());
    ds_desc[16..20].copy_from_slice(&1u32.to_le_bytes());
    ds_desc[20..24].copy_from_slice(&1u32.to_le_bytes());
    ok(jolt_wgpu_create_texture(ctx, 5, ds_desc.as_ptr(), ds_desc.len()));
    let mut ds_view = [0u8; 16];
    ds_view[0] = 1;
    ds_view[8] = 1;
    ds_view[12] = 0; // TextureAspect::All
    ok(jolt_wgpu_create_texture_view(ctx, 6, 5, ds_view.as_ptr(), ds_view.len()));

    // Scratch offscreen RGBA8 16x16 target.
    let mut off_desc = ds_desc;
    off_desc[12..14].copy_from_slice(&1u16.to_le_bytes());
    off_desc[14..16].copy_from_slice(&7u16.to_le_bytes());
    ok(jolt_wgpu_create_texture(ctx, 7, off_desc.as_ptr(), off_desc.len()));
    ok(jolt_wgpu_create_texture_view(ctx, 8, 7, ds_view.as_ptr(), ds_view.len()));

    let fill_2d_wgsl = r#"
struct Uniforms { mvp: mat4x4<f32>, model: mat4x4<f32>, modelInv: mat4x4<f32>, };
@group(0) @binding(0) var<uniform> u: Uniforms;
struct VSIn { @location(0) position: vec3<f32>, @location(1) uv: vec2<f32>, @location(2) normal: vec3<f32>, @location(3) color: vec4<f32>, };
struct VSOut { @builtin(position) position: vec4<f32>, @location(0) color: vec4<f32>, };
@vertex fn vs_main(input: VSIn) -> VSOut {
  var out: VSOut;
  out.position = u.mvp * vec4<f32>(input.position, 1.0);
  out.color = input.color;
  return out;
}
@fragment fn fs_main(input: VSOut) -> @location(0) vec4<f32> {
  return clamp(input.color, vec4<f32>(0.0), vec4<f32>(1.0));
}"#;
    let instanced_2d_wgsl = r#"
struct Uniforms { mvp: mat4x4<f32>, model: mat4x4<f32>, modelInv: mat4x4<f32>, };
struct InstanceHeader { count: vec4<u32>, reserved0: vec4<f32>, reserved1: vec4<f32>, };
struct Instance2D { pos_scale: vec4<f32>, uv_rect: vec4<f32>, rotation: f32, color_rgba8: u32, pad0: u32, pad1: u32, };
struct InstanceBuffer { header: InstanceHeader, entries: array<Instance2D>, };
@group(0) @binding(0) var<uniform> u: Uniforms;
@group(1) @binding(0) var tex: texture_2d<f32>;
@group(1) @binding(1) var samp: sampler;
@group(2) @binding(0) var<storage, read> inst: InstanceBuffer;
struct VSIn { @location(0) position: vec3<f32>, @location(1) uv: vec2<f32>, @location(2) normal: vec3<f32>, @location(3) color: vec4<f32>, };
struct VSOut { @builtin(position) position: vec4<f32>, @location(0) uv: vec2<f32>, @location(1) color: vec4<f32>, };
@vertex fn vs_main(input: VSIn, @builtin(instance_index) iid: u32) -> VSOut {
  var out: VSOut;
  if (iid >= inst.header.count.x) {
    out.position = vec4<f32>(0.0, 0.0, 2.0, 1.0);
    out.uv = vec2<f32>(0.0);
    out.color = vec4<f32>(0.0);
    return out;
  }
  let item = inst.entries[iid];
  let scaled = input.position.xy * item.pos_scale.zw;
  let c = cos(item.rotation);
  let s = sin(item.rotation);
  let rotated = vec2<f32>(scaled.x * c - scaled.y * s, scaled.x * s + scaled.y * c);
  let world_xy = rotated + item.pos_scale.xy;
  out.position = u.mvp * vec4<f32>(world_xy, input.position.z, 1.0);
  out.uv = item.uv_rect.xy + input.uv * item.uv_rect.zw;
  out.color = input.color * unpack4x8unorm(item.color_rgba8);
  return out;
}
@fragment fn fs_main(input: VSOut) -> @location(0) vec4<f32> {
  let texColor = textureSample(tex, samp, input.uv);
  return clamp(texColor * input.color, vec4<f32>(0.0), vec4<f32>(1.0));
}"#;

    let pixel = |x, y| {
        let mut rgba = [0u8; 4];
        assert_eq!(
            jolt_wgpu_test_readback(ctx, 0, 0, x, y, 1, 1, rgba.as_mut_ptr(), 4),
            4,
            "{}",
            error()
        );
        rgba
    };
    let begin_pass = |cmd: &mut Vec<u8>, color_id: i64, depth_id: i64, c_load: u8, d_load: u8| {
        cmd.extend(1u16.to_le_bytes());
        cmd.extend(color_id.to_le_bytes());
        cmd.extend(depth_id.to_le_bytes());
        cmd.extend([c_load, 0, d_load, 0]);
        for c in [0.0f32, 0.0, 0.0, 1.0] {
            cmd.extend(c.to_le_bytes());
        }
        cmd.extend(1.0f32.to_le_bytes());
    };

    // --- 1. Indexed :draw/mesh-2d: single-triangle Uint16 (6B padded -> 8B) + 65536-vertex Uint32 ---
    make_pipeline(10, 0, 0, 0, 0, fill_2d_wgsl);
    upload_buf(
        11,
        3,
        &pack_verts(&[[-0.9, -0.9, 0.0], [0.9, -0.9, 0.0], [0.0, 0.9, 0.0]], [0.0, 1.0, 0.0, 1.0]),
    );
    // 3 u16 indices = 6B + 2B trailing zero padding = 8B.
    let mut u16_padded = Vec::new();
    for i in [0u16, 1, 2, 0] {
        u16_padded.extend(i.to_le_bytes());
    }
    upload_buf(12, 5, &u16_padded);

    let mut mesh_u16_cmd = header(101);
    mesh_u16_cmd[0] = 2;
    begin_pass(&mut mesh_u16_cmd, 0, -1, 1, 0);
    mesh_u16_cmd.extend(5u16.to_le_bytes());
    mesh_u16_cmd.extend(10u64.to_le_bytes());
    mesh_u16_cmd.extend(6u16.to_le_bytes());
    mesh_u16_cmd.extend(11u64.to_le_bytes());
    mesh_u16_cmd.extend(0u64.to_le_bytes());
    mesh_u16_cmd.extend(7u16.to_le_bytes());
    mesh_u16_cmd.extend(12u64.to_le_bytes());
    mesh_u16_cmd.push(0); // Uint16
    mesh_u16_cmd.extend(0u64.to_le_bytes());
    mesh_u16_cmd.extend(8u16.to_le_bytes());
    mesh_u16_cmd.extend(1u64.to_le_bytes());
    mesh_u16_cmd.extend(0u32.to_le_bytes());
    mesh_u16_cmd.extend(12u16.to_le_bytes());
    for n in [3u32, 0, 0, 1] {
        mesh_u16_cmd.extend(n.to_le_bytes());
    }
    mesh_u16_cmd.extend(2u16.to_le_bytes());
    ok(jolt_wgpu_submit_frame(ctx, mesh_u16_cmd.as_ptr(), mesh_u16_cmd.len()));
    assert_eq!(pixel(8, 8), [0, 255, 0, 255]);
    assert_eq!(pixel(0, 0), [0, 0, 0, 255]);

    let mut verts_u32 = vec![0u8; 65536 * 48];
    let tri_tail = pack_verts(&[[-0.8, 0.0, 0.0], [0.8, 0.0, 0.0], [0.0, 0.9, 0.0]], [0.0, 0.0, 1.0, 1.0]);
    verts_u32[65533 * 48..].copy_from_slice(&tri_tail);
    upload_buf(13, 3, &verts_u32);
    let mut idx_u32 = Vec::new();
    for i in [65533u32, 65534, 65535] {
        idx_u32.extend(i.to_le_bytes());
    }
    upload_buf(14, 5, &idx_u32);
    let mut mesh_u32_cmd = header(102);
    mesh_u32_cmd[0] = 2;
    begin_pass(&mut mesh_u32_cmd, 0, -1, 1, 0);
    mesh_u32_cmd.extend(5u16.to_le_bytes());
    mesh_u32_cmd.extend(10u64.to_le_bytes());
    mesh_u32_cmd.extend(6u16.to_le_bytes());
    mesh_u32_cmd.extend(13u64.to_le_bytes());
    mesh_u32_cmd.extend(0u64.to_le_bytes());
    mesh_u32_cmd.extend(7u16.to_le_bytes());
    mesh_u32_cmd.extend(14u64.to_le_bytes());
    mesh_u32_cmd.push(1); // Uint32
    mesh_u32_cmd.extend(0u64.to_le_bytes());
    mesh_u32_cmd.extend(8u16.to_le_bytes());
    mesh_u32_cmd.extend(1u64.to_le_bytes());
    mesh_u32_cmd.extend(0u32.to_le_bytes());
    mesh_u32_cmd.extend(12u16.to_le_bytes());
    for n in [3u32, 0, 0, 1] {
        mesh_u32_cmd.extend(n.to_le_bytes());
    }
    mesh_u32_cmd.extend(2u16.to_le_bytes());
    ok(jolt_wgpu_submit_frame(ctx, mesh_u32_cmd.as_ptr(), mesh_u32_cmd.len()));
    assert_eq!(pixel(8, 4), [0, 0, 255, 255]);
    assert_eq!(pixel(8, 12), [0, 0, 0, 255]);

    // --- 2. GPU Instancing (kind 4): round-half-up 0.5 -> 128 + multi-chunk aligned storage offset ---
    make_pipeline(15, 4, 0, 0, 0, instanced_2d_wgsl);
    // Local quad covering [-0.25..0.25] x [-0.25..0.25] around origin.
    upload_buf(
        16,
        3,
        &pack_verts(
            &[
                [-0.25, -0.25, 0.0],
                [0.25, -0.25, 0.0],
                [0.25, 0.25, 0.0],
                [-0.25, -0.25, 0.0],
                [0.25, 0.25, 0.0],
                [-0.25, 0.25, 0.0],
            ],
            [1.0, 1.0, 1.0, 1.0],
        ),
    );
    // Chunk 0 at offset 0 (count = 2): left-top red (quantized 128/255) & center-top green.
    // Chunk 1 at offset = min_storage_align (count = 1): right-bottom yellow (r=255, g=128, b=0, a=255).
    let chunk1_off = min_storage_align;
    let mut inst_buf = vec![0u8; chunk1_off + 96];
    let write_inst_hdr = |buf: &mut [u8], off: usize, cnt: u32| {
        buf[off..off + 4].copy_from_slice(&cnt.to_le_bytes());
    };
    let write_inst = |buf: &mut [u8], off: usize, pos_scale: [f32; 4], rgba: [u8; 4]| {
        buf[off..off + 16].copy_from_slice(&floats(&pos_scale));
        buf[off + 16..off + 32].copy_from_slice(&floats(&[0.0, 0.0, 1.0, 1.0]));
        buf[off + 32..off + 36].copy_from_slice(&0.0f32.to_le_bytes());
        buf[off + 36..off + 40].copy_from_slice(&rgba);
    };
    write_inst_hdr(&mut inst_buf, 0, 2);
    write_inst(&mut inst_buf, 48, [-0.5, 0.5, 1.0, 1.0], [128, 0, 0, 255]);
    write_inst(&mut inst_buf, 96, [0.5, 0.5, 1.0, 1.0], [0, 255, 0, 255]);
    write_inst_hdr(&mut inst_buf, chunk1_off, 1);
    write_inst(&mut inst_buf, chunk1_off + 48, [0.5, -0.5, 1.0, 1.0], [255, 128, 0, 255]);
    upload_buf(17, 17, &inst_buf);

    let mut inst_cmd = header(103);
    inst_cmd[0] = 2;
    begin_pass(&mut inst_cmd, 0, -1, 1, 0);
    inst_cmd.extend(5u16.to_le_bytes());
    inst_cmd.extend(15u64.to_le_bytes());
    inst_cmd.extend(6u16.to_le_bytes());
    inst_cmd.extend(16u64.to_le_bytes());
    inst_cmd.extend(0u64.to_le_bytes());
    inst_cmd.extend(8u16.to_le_bytes());
    inst_cmd.extend(1u64.to_le_bytes());
    inst_cmd.extend(0u32.to_le_bytes());
    inst_cmd.extend(9u16.to_le_bytes());
    inst_cmd.push(0);
    inst_cmd.extend(3u64.to_le_bytes());
    inst_cmd.extend(4u64.to_le_bytes());
    // Chunk 0
    inst_cmd.extend(10u16.to_le_bytes());
    inst_cmd.extend(17u64.to_le_bytes());
    inst_cmd.extend(0u32.to_le_bytes());
    inst_cmd.extend(2u32.to_le_bytes());
    inst_cmd.extend(11u16.to_le_bytes());
    for n in [6u32, 0, 2] {
        inst_cmd.extend(n.to_le_bytes());
    }
    // Chunk 1 at nonzero aligned offset
    inst_cmd.extend(10u16.to_le_bytes());
    inst_cmd.extend(17u64.to_le_bytes());
    inst_cmd.extend((chunk1_off as u32).to_le_bytes());
    inst_cmd.extend(1u32.to_le_bytes());
    inst_cmd.extend(11u16.to_le_bytes());
    for n in [6u32, 0, 1] {
        inst_cmd.extend(n.to_le_bytes());
    }
    inst_cmd.extend(2u16.to_le_bytes());
    ok(jolt_wgpu_submit_frame(ctx, inst_cmd.as_ptr(), inst_cmd.len()));
    let [r0, g0, b0, a0] = pixel(4, 4);
    assert!(r0.abs_diff(128) <= 1 && g0 == 0 && b0 == 0 && a0 == 255, "chunk0 inst0: {:?}", [r0, g0, b0, a0]);
    assert_eq!(pixel(12, 4), [0, 255, 0, 255]);
    let [r2, g2, b2, a2] = pixel(12, 12);
    assert!(r2 == 255 && g2.abs_diff(128) <= 1 && b2 == 0 && a2 == 255, "chunk1 inst2: {:?}", [r2, g2, b2, a2]);

    // --- 3. Sequence-planned 3D -> offscreen -> nested stencil 2D -> 3D depth preservation + stencil=0 ---
    make_pipeline(20, 3, 2, 3, 0, ""); // unlit mesh on Depth24PlusStencil8, depth test+write enabled
    make_pipeline(21, 16, 2, 0, 2, ""); // stencil push IncrementClamp
    make_pipeline(22, 16, 2, 0, 3, ""); // stencil pop DecrementClamp
    make_pipeline(23, 0, 2, 0, 1, fill_2d_wgsl); // clipped 2D draw (Equal / Keep)
    make_pipeline(24, 0, 2, 0, 0, fill_2d_wgsl); // unclipped 2D clear test

    // Mesh A (green near depth 0.25): covers left-top+bottom x=[-1..0.2], y=[-1..1]
    upload_buf(
        25,
        3,
        &pack_verts(
            &[
                [-1.0, -1.0, 0.25],
                [0.2, -1.0, 0.25],
                [0.2, 1.0, 0.25],
                [-1.0, -1.0, 0.25],
                [0.2, 1.0, 0.25],
                [-1.0, 1.0, 0.25],
            ],
            [0.0, 1.0, 0.0, 1.0],
        ),
    );
    // Mesh B (yellow far depth 0.75): covers full screen [-1..1] x [-1..1]
    upload_buf(
        26,
        3,
        &pack_verts(
            &[
                [-1.0, -1.0, 0.75],
                [1.0, -1.0, 0.75],
                [1.0, 1.0, 0.75],
                [-1.0, -1.0, 0.75],
                [1.0, 1.0, 0.75],
                [-1.0, 1.0, 0.75],
            ],
            [1.0, 1.0, 0.0, 1.0],
        ),
    );
    // Clip 1 quad: center band x=[-0.5..0.5], y=[-0.5..0.5]
    upload_buf(
        27,
        3,
        &pack_verts(
            &[
                [-0.5, -0.5, 0.0],
                [0.5, -0.5, 0.0],
                [0.5, 0.5, 0.0],
                [-0.5, -0.5, 0.0],
                [0.5, 0.5, 0.0],
                [-0.5, 0.5, 0.0],
            ],
            [1.0, 1.0, 1.0, 1.0],
        ),
    );
    // Clip 2 quad: upper half of Clip 1 x=[-0.5..0.5], y=[0.0..0.5] -> fb_y=[4..7]
    upload_buf(
        28,
        3,
        &pack_verts(
            &[
                [-0.5, 0.0, 0.0],
                [0.5, 0.0, 0.0],
                [0.5, 0.5, 0.0],
                [-0.5, 0.0, 0.0],
                [0.5, 0.5, 0.0],
                [-0.5, 0.5, 0.0],
            ],
            [1.0, 1.0, 1.0, 1.0],
        ),
    );
    // Blue 2D overlay fullscreen quad
    upload_buf(
        29,
        3,
        &pack_verts(
            &[
                [-1.0, -1.0, 0.0],
                [1.0, -1.0, 0.0],
                [1.0, 1.0, 0.0],
                [-1.0, -1.0, 0.0],
                [1.0, 1.0, 0.0],
                [-1.0, 1.0, 0.0],
            ],
            [0.0, 0.0, 1.0, 1.0],
        ),
    );
    // White fullscreen quad
    upload_buf(
        30,
        3,
        &pack_verts(
            &[
                [-1.0, -1.0, 0.0],
                [1.0, -1.0, 0.0],
                [1.0, 1.0, 0.0],
                [-1.0, -1.0, 0.0],
                [1.0, 1.0, 0.0],
                [-1.0, 1.0, 0.0],
            ],
            [1.0, 1.0, 1.0, 1.0],
        ),
    );

    let mut seq_cmd = header(104);
    seq_cmd[0] = 2;
    // Pass 0: Clear color + Depth24PlusStencil8, draw near green Mesh A
    begin_pass(&mut seq_cmd, 0, 6, 1, 1);
    seq_cmd.extend(5u16.to_le_bytes());
    seq_cmd.extend(20u64.to_le_bytes());
    seq_cmd.extend(6u16.to_le_bytes());
    seq_cmd.extend(25u64.to_le_bytes());
    seq_cmd.extend(0u64.to_le_bytes());
    seq_cmd.extend(8u16.to_le_bytes());
    seq_cmd.extend(1u64.to_le_bytes());
    seq_cmd.extend(0u32.to_le_bytes());
    seq_cmd.extend(9u16.to_le_bytes());
    seq_cmd.push(0);
    seq_cmd.extend(3u64.to_le_bytes());
    seq_cmd.extend(4u64.to_le_bytes());
    seq_cmd.extend(11u16.to_le_bytes());
    for n in [6u32, 0, 1] {
        seq_cmd.extend(n.to_le_bytes());
    }
    seq_cmd.extend(2u16.to_le_bytes());

    // Pass 1: Interrupt with offscreen target clear (id = 8)
    begin_pass(&mut seq_cmd, 8, -1, 1, 0);
    seq_cmd.extend(2u16.to_le_bytes());

    // Pass 2: Reload surface color + Depth24PlusStencil8, push clip1 -> push clip2 -> draw blue -> pop clip2 -> pop clip1 -> draw far yellow Mesh B
    begin_pass(&mut seq_cmd, 0, 6, 0, 0);
    let push_pop_stencil = |cmd: &mut Vec<u8>, sref: u8, pid: u64, vbuf: u64| {
        cmd.extend([0x18, 0, sref]);
        cmd.extend(5u16.to_le_bytes());
        cmd.extend(pid.to_le_bytes());
        cmd.extend(6u16.to_le_bytes());
        cmd.extend(vbuf.to_le_bytes());
        cmd.extend(0u64.to_le_bytes());
        cmd.extend(8u16.to_le_bytes());
        cmd.extend(1u64.to_le_bytes());
        cmd.extend(0u32.to_le_bytes());
        cmd.extend(11u16.to_le_bytes());
        for n in [6u32, 0, 1] {
            cmd.extend(n.to_le_bytes());
        }
    };
    push_pop_stencil(&mut seq_cmd, 0, 21, 27); // push clip 1 (0 -> 1)
    push_pop_stencil(&mut seq_cmd, 1, 21, 28); // push clip 2 (1 -> 2)
    // Clipped blue overlay at ref 2
    seq_cmd.extend([0x18, 0, 2]);
    seq_cmd.extend(5u16.to_le_bytes());
    seq_cmd.extend(23u64.to_le_bytes());
    seq_cmd.extend(6u16.to_le_bytes());
    seq_cmd.extend(29u64.to_le_bytes());
    seq_cmd.extend(0u64.to_le_bytes());
    seq_cmd.extend(8u16.to_le_bytes());
    seq_cmd.extend(1u64.to_le_bytes());
    seq_cmd.extend(0u32.to_le_bytes());
    seq_cmd.extend(11u16.to_le_bytes());
    for n in [6u32, 0, 1] {
        seq_cmd.extend(n.to_le_bytes());
    }
    push_pop_stencil(&mut seq_cmd, 2, 22, 28); // pop clip 2 (2 -> 1)
    push_pop_stencil(&mut seq_cmd, 1, 22, 27); // pop clip 1 (1 -> 0)

    // Follow-up far Mesh B (yellow depth 0.75) with stencil_mode=0, depth_state=3
    seq_cmd.extend([0x18, 0, 0]);
    seq_cmd.extend(5u16.to_le_bytes());
    seq_cmd.extend(20u64.to_le_bytes());
    seq_cmd.extend(6u16.to_le_bytes());
    seq_cmd.extend(26u64.to_le_bytes());
    seq_cmd.extend(0u64.to_le_bytes());
    seq_cmd.extend(8u16.to_le_bytes());
    seq_cmd.extend(1u64.to_le_bytes());
    seq_cmd.extend(0u32.to_le_bytes());
    seq_cmd.extend(9u16.to_le_bytes());
    seq_cmd.push(0);
    seq_cmd.extend(3u64.to_le_bytes());
    seq_cmd.extend(4u64.to_le_bytes());
    seq_cmd.extend(11u16.to_le_bytes());
    for n in [6u32, 0, 1] {
        seq_cmd.extend(n.to_le_bytes());
    }
    seq_cmd.extend(2u16.to_le_bytes());
    ok(jolt_wgpu_submit_frame(ctx, seq_cmd.as_ptr(), seq_cmd.len()));

    // Inside clip1 ∩ clip2 (x=6, fb_y=6): blue overlay won over green (and yellow failed depth 0.75 > 0.25).
    assert_eq!(pixel(6, 6), [0, 0, 255, 255]);
    // Inside Mesh A outside clip2 (x=6, fb_y=10): stayed green (yellow failed depth 0.75 > 0.25 -> proves Pass 0 depth survived!).
    assert_eq!(pixel(6, 10), [0, 255, 0, 255]);
    // Outside Mesh A (x=14, fb_y=10): yellow passed depth 0.75 <= 1.0!
    assert_eq!(pixel(14, 10), [255, 255, 0, 255]);

    // Verify stencil-zero invariant across entire 16x16 framebuffer after pass exit:
    // Clear color to black while LOADING Depth24PlusStencil8, draw white with Equal STENCIL_REF 0.
    let mut verify_zero_cmd = header(105);
    verify_zero_cmd[0] = 2;
    begin_pass(&mut verify_zero_cmd, 0, 6, 1, 0);
    verify_zero_cmd.extend([0x18, 0, 0]);
    verify_zero_cmd.extend(5u16.to_le_bytes());
    verify_zero_cmd.extend(23u64.to_le_bytes());
    verify_zero_cmd.extend(6u16.to_le_bytes());
    verify_zero_cmd.extend(30u64.to_le_bytes());
    verify_zero_cmd.extend(0u64.to_le_bytes());
    verify_zero_cmd.extend(8u16.to_le_bytes());
    verify_zero_cmd.extend(1u64.to_le_bytes());
    verify_zero_cmd.extend(0u32.to_le_bytes());
    verify_zero_cmd.extend(11u16.to_le_bytes());
    for n in [6u32, 0, 1] {
        verify_zero_cmd.extend(n.to_le_bytes());
    }
    verify_zero_cmd.extend(2u16.to_le_bytes());
    ok(jolt_wgpu_submit_frame(ctx, verify_zero_cmd.as_ptr(), verify_zero_cmd.len()));
    for y in [2, 6, 10, 14] {
        for x in [2, 6, 10, 14] {
            assert_eq!(pixel(x, y), [255, 255, 255, 255], "stencil != 0 at ({x}, {y})");
        }
    }
    check("layout_two_phase3_metal_readback", 16);

    // Phase 5. Use the same attachments and geometry for the 3D/2D ordering checks.
    let adapter = shim::test_adapter_info(ctx);
    let compare = |case, samples, actual: [u8; 4], expected: [u8; 4]| {
        println!(
            "PHASE5_READBACK [{:?} Rgba8Unorm {samples} {}] {case} actual={actual:?} expected={expected:?} tolerance=2/255",
            adapter.backend, adapter.name
        );
        assert!(
            actual
                .into_iter()
                .zip(expected)
                .all(|(a, e)| a.abs_diff(e) <= 2),
            "{case}"
        );
    };
    let bind_draw = |cmd: &mut Vec<u8>, pipeline: u64, vertex: u64, uniform: u64| {
        for (op, id) in [(5u16, pipeline), (6, vertex), (8, uniform)] {
            cmd.extend(op.to_le_bytes());
            cmd.extend(id.to_le_bytes());
            if op == 6 {
                cmd.extend(0u64.to_le_bytes());
            }
            if op == 8 {
                cmd.extend(0u32.to_le_bytes());
            }
        }
    };
    let bind_albedo = |cmd: &mut Vec<u8>, view: u64| {
        cmd.extend([9, 0, 0]);
        cmd.extend(view.to_le_bytes());
        cmd.extend(4u64.to_le_bytes());
    };
    let draw_quad = |cmd: &mut Vec<u8>| {
        cmd.extend(11u16.to_le_bytes());
        for n in [6u32, 0, 1] {
            cmd.extend(n.to_le_bytes());
        }
    };
    let submit = |cmd: &mut Vec<u8>| {
        cmd.extend(2u16.to_le_bytes());
        ok(jolt_wgpu_submit_frame(ctx, cmd.as_ptr(), cmd.len()));
    };
    let frame = |req| {
        let mut cmd = header(req);
        cmd[0] = 2;
        cmd
    };
    make_pipeline(40, 3, 0, 0, 0, "");
    ok(jolt_wgpu_create_texture(
        ctx,
        41,
        tdesc.as_ptr(),
        tdesc.len(),
    ));
    let tint = [80u8, 120, 200, 255];
    ok(jolt_wgpu_write_texture(
        ctx,
        41,
        0,
        tint.as_ptr(),
        tint.len(),
    ));
    ok(jolt_wgpu_create_texture_view(
        ctx,
        42,
        41,
        vdesc.as_ptr(),
        vdesc.len(),
    ));
    for (req, view, case, expected) in [
        (106, 3, "standalone-unlit-white-albedo", [255; 4]),
        (107, 42, "unlit-textured", tint),
    ] {
        let mut cmd = frame(req);
        begin_pass(&mut cmd, 0, -1, 1, 0);
        bind_draw(&mut cmd, 40, 30, 1);
        bind_albedo(&mut cmd, view);
        draw_quad(&mut cmd);
        submit(&mut cmd);
        compare(case, 1, pixel(8, 8), expected);
    }

    make_pipeline(43, 2, 2, 0, 0, "");
    let mut storage = vec![0; min_storage_align];
    let mut zero = [0f32; 24];
    zero[9] = 1.0; // Green emissive with a zero logical count and one dummy slot.
    zero[11] = 1.0;
    storage.extend(floats(&zero));
    let multi_offset = storage.len().next_multiple_of(min_storage_align);
    storage.resize(multi_offset, 0);
    let mut two = [0f32; 36];
    two[3] = 2.0;
    two[11] = 1.0;
    two[12] = 1.0; // Red ambient.
    two[15] = 1.0;
    two[25] = 1.0; // Green ambient.
    two[27] = 1.0;
    storage.extend(floats(&two));
    let directional_offset = storage.len().next_multiple_of(min_storage_align);
    storage.resize(directional_offset, 0);
    let mut directional = [0f32; 24];
    directional[2] = 10.0; // Camera above the quad.
    directional[3] = 1.0;
    directional[7] = 1.0; // Specular exponent.
    directional[11] = 1.0;
    directional[12..16].fill(1.0);
    directional[18] = 1.0; // Direction +Z, matching the packed vertex normals.
    directional[20] = 1.0; // Directional light.
    storage.extend(floats(&directional));
    let gray_offset = storage.len().next_multiple_of(min_storage_align);
    storage.resize(gray_offset, 0);
    directional[4] = 0.5; // Linear red specular color.
    directional[12..15].fill(0.5); // sRGB mid-gray light.
    storage.extend(floats(&directional));
    upload_buf(44, 17, &storage);
    let bind_lights = |cmd: &mut Vec<u8>, offset: usize, count: u32| {
        cmd.extend(10u16.to_le_bytes());
        cmd.extend(44u64.to_le_bytes());
        cmd.extend((offset as u32).to_le_bytes());
        cmd.extend(count.to_le_bytes());
    };
    for (req, offset, count, case, expected) in [
        (
            108,
            min_storage_align,
            1,
            "lit-zero-light",
            [0, 255, 0, 255],
        ),
        (109, multi_offset, 2, "lit-two-lights", [80, 120, 0, 255]),
    ] {
        let mut cmd = frame(req);
        begin_pass(&mut cmd, 0, 6, 1, 1);
        // Exercise both directions of each group-layout transition in one pass.
        for (pipeline, vertex) in [(43, 30), (20, 25), (21, 27), (43, 30)] {
            bind_draw(&mut cmd, pipeline, vertex, 1);
            if pipeline != 21 {
                bind_albedo(&mut cmd, if pipeline == 20 { 3 } else { 42 });
            }
            if pipeline == 43 {
                bind_lights(&mut cmd, offset, count);
            }
            draw_quad(&mut cmd);
        }
        submit(&mut cmd);
        compare(case, 1, pixel(8, 8), expected);
    }

    let quad_at = |z, color| pack_verts(
        &[
            [-1.0, -1.0, z], [1.0, -1.0, z], [1.0, 1.0, z],
            [-1.0, -1.0, z], [1.0, 1.0, z], [-1.0, 1.0, z],
        ],
        color,
    );
    upload_buf(58, 3, &quad_at(0.5, [0.0, 1.0, 0.0, 1.0]));
    for (req, offset, vertex, case, expected) in [
        (113, directional_offset, 30, "lit-directional-positive-z", [255; 4]),
        // Green diffuse round-trips 0.5 sRGB. Red encodes 0.5 * linear(0.5).
        (114, gray_offset, 58, "lit-mid-gray-with-linear-specular", [92, 128, 0, 255]),
    ] {
        let mut cmd = frame(req);
        begin_pass(&mut cmd, 0, 6, 1, 1);
        bind_draw(&mut cmd, 43, vertex, 1);
        bind_albedo(&mut cmd, 3);
        bind_lights(&mut cmd, offset, 1);
        draw_quad(&mut cmd);
        submit(&mut cmd);
        compare(case, 1, pixel(8, 8), expected);
    }

    make_pipeline(45, 22, 0, 0, 0, "");
    let mut depth_desc = ds_desc;
    depth_desc[12] = 5;
    depth_desc[14] = 6;
    let mut depth_view = ds_view;
    depth_view[12] = 1;
    for (texture, view) in [(46, 47), (48, 49)] {
        ok(jolt_wgpu_create_texture(
            ctx,
            texture,
            depth_desc.as_ptr(),
            depth_desc.len(),
        ));
        ok(jolt_wgpu_create_texture_view(
            ctx,
            view,
            texture,
            depth_view.as_ptr(),
            depth_view.len(),
        ));
    }
    for (uniform, camera_z) in [(50, -1.5), (51, -3.0)] {
        let mut matrices = ident_uniform;
        matrices[46] = camera_z;
        upload_buf(uniform, 9, &floats(&matrices));
    }
    let bind_cascades = |cmd: &mut Vec<u8>, cascades: &[(u64, f32)]| {
        cmd.extend(0x1du16.to_le_bytes());
        cmd.extend((cascades.len() as u32).to_le_bytes());
        for &(view, split) in cascades {
            cmd.extend(view.to_le_bytes());
            cmd.extend(split.to_le_bytes());
            cmd.extend(0f32.to_le_bytes());
            cmd.extend(floats(&ident_uniform[..16]));
        }
        cmd.extend(vec![0; (4 - cascades.len()) * 80]);
    };
    for (req, uniform, case, expected) in [
        (110, 50, "shadowed-first-cascade", [0, 0, 0, 255]),
        (111, 51, "shadowed-after-camera-crosses-split", [255, 255, 0, 255]),
    ] {
        let mut cmd = frame(req);
        for (view, depth) in [(47, 0.25f32), (49, 1.0)] {
            begin_pass(&mut cmd, -1, view, 0, 1);
            let depth_offset = cmd.len() - 4;
            cmd[depth_offset..].copy_from_slice(&depth.to_le_bytes());
            cmd.extend(2u16.to_le_bytes());
        }
        begin_pass(&mut cmd, 0, -1, 1, 0);
        bind_draw(&mut cmd, 45, 26, uniform);
        bind_cascades(&mut cmd, &[(47, 2.0), (49, 4.0)]);
        draw_quad(&mut cmd);
        submit(&mut cmd);
        compare(case, 1, pixel(8, 8), expected);
    }

    let mut caster_pipeline = [0u8; 48];
    caster_pipeline[0] = 2;
    caster_pipeline[4] = 3;
    caster_pipeline[8] = 255; // Depth-only.
    caster_pipeline[9] = 1;
    caster_pipeline[10] = 3;
    caster_pipeline[12] = 1;
    ok(jolt_wgpu_create_pipeline(ctx, 59, caster_pipeline.as_ptr(), caster_pipeline.len()));
    let mut cmd = frame(115);
    begin_pass(&mut cmd, -1, 47, 0, 1);
    bind_draw(&mut cmd, 59, 26, 1); // Identity transforms, caster z=0.75.
    bind_albedo(&mut cmd, 3);
    draw_quad(&mut cmd);
    cmd.extend(2u16.to_le_bytes());
    begin_pass(&mut cmd, -1, 49, 0, 1); // Clear first cascade to fully visible.
    submit(&mut cmd);

    upload_buf(60, 3, &quad_at(0.875, [1.0, 1.0, 0.0, 1.0]));
    let mut past_last = ident_uniform;
    past_last[46] = -6.0;
    upload_buf(61, 9, &floats(&past_last));
    for (req, uniform, vertex, case, expected) in [
        (116, 50, 26, "real-caster-equal-depth-lit", [255, 255, 0, 255]),
        (117, 50, 60, "real-caster-behind-shadowed", [0, 0, 0, 255]),
        (118, 61, 60, "past-last-split-uses-final-cascade", [0, 0, 0, 255]),
    ] {
        let mut cmd = frame(req);
        begin_pass(&mut cmd, 0, -1, 1, 0);
        bind_draw(&mut cmd, 45, vertex, uniform);
        bind_cascades(&mut cmd, &[(49, 0.25), (47, 4.0)]);
        draw_quad(&mut cmd);
        submit(&mut cmd);
        compare(case, 1, pixel(8, 8), expected);
    }

    let mut msaa = ds_desc;
    msaa[12] = 1;
    msaa[20] = 4;
    ok(jolt_wgpu_create_texture(ctx, 52, msaa.as_ptr(), msaa.len()));
    ok(jolt_wgpu_create_texture_view(
        ctx,
        53,
        52,
        ds_view.as_ptr(),
        ds_view.len(),
    ));
    let mut msaa_pipe = [0u8; 48];
    msaa_pipe[0] = 2;
    msaa_pipe[4] = 3;
    msaa_pipe[8] = 1;
    msaa_pipe[12] = 4;
    ok(jolt_wgpu_create_pipeline(
        ctx,
        54,
        msaa_pipe.as_ptr(),
        msaa_pipe.len(),
    ));
    make_pipeline(55, 0, 0, 0, 0, fill_2d_wgsl);
    make_pipeline(56, 12, 0, 0, 0, "");
    let mut cmd = frame(112);
    begin_pass(&mut cmd, 53, -1, 1, 0);
    cmd.extend(0x16u16.to_le_bytes());
    cmd.extend(8u64.to_le_bytes());
    bind_draw(&mut cmd, 54, 26, 1);
    bind_albedo(&mut cmd, 3);
    draw_quad(&mut cmd);
    cmd.extend(2u16.to_le_bytes());
    begin_pass(&mut cmd, 8, -1, 0, 0);
    let overlay = [
        [-1.0, -1.0, 0.0],
        [0.2, -1.0, 0.0],
        [0.2, 1.0, 0.0],
        [-1.0, -1.0, 0.0],
        [0.2, 1.0, 0.0],
        [-1.0, 1.0, 0.0],
    ];
    upload_buf(57, 3, &pack_verts(&overlay, [0.0, 1.0, 0.0, 1.0]));
    bind_draw(&mut cmd, 55, 57, 1);
    draw_quad(&mut cmd);
    bind_draw(&mut cmd, 56, 28, 1);
    bind_albedo(&mut cmd, 3);
    draw_quad(&mut cmd);
    submit(&mut cmd);
    for (x, y, case, expected) in [
        (14, 12, "msaa-resolved-mesh", [255, 255, 0, 255]),
        (2, 12, "2d-overlay-after-resolve", [0, 255, 0, 255]),
        (6, 6, "glyph-overlay-after-2d", [255; 4]),
    ] {
        let mut actual = [0; 4];
        assert_eq!(
            jolt_wgpu_test_readback(ctx, 7, 0, x, y, 1, 1, actual.as_mut_ptr(), 4),
            4,
            "{}",
            error()
        );
        compare(case, 4, actual, expected);
    }
    check("layout_two_phase5_metal_readback", 14);
}


unsafe fn layout_two_phase4_readback() {
    let mut cfg = context_cfg();
    cfg[..4].copy_from_slice(&2u32.to_le_bytes());
    let ctx = jolt_wgpu_create_context(cfg.as_ptr(), cfg.len());
    assert!(ctx > 0, "{}", error());
    struct Guard(i64);
    impl Drop for Guard {
        fn drop(&mut self) {
            unsafe {
                jolt_wgpu_destroy_context(self.0);
            }
        }
    }
    let _guard = Guard(ctx);
    ok(jolt_wgpu_attach_surface(
        ctx,
        2,
        64,
        64,
        std::ptr::null(),
        0,
    ));

    let upload_buf = |id, usage, data: &[u8]| {
        ok(jolt_wgpu_create_buffer(ctx, id, usage, data.len() as u64));
        ok(jolt_wgpu_write_buffer(ctx, id, 0, data.as_ptr(), data.len()));
    };
    let floats = |vals: &[f32]| -> Vec<u8> { vals.iter().flat_map(|v| v.to_le_bytes()).collect() };
    let pack_glyph_quad = |x0: f32, y0: f32, x1: f32, y1: f32, u0: f32, v0: f32, u1: f32, v1: f32, c: [f32; 4]| -> Vec<u8> {
        let mut out = Vec::with_capacity(6 * 48);
        let pts = [
            (x0, y0, u0, v1),
            (x1, y0, u1, v1),
            (x0, y1, u0, v0),
            (x0, y1, u0, v0),
            (x1, y0, u1, v1),
            (x1, y1, u1, v0),
        ];
        for (px, py, u, v) in pts {
            out.extend(floats(&[px, py, 0.0, u, v, 0.0, 0.0, 1.0, c[0], c[1], c[2], c[3]]));
        }
        out
    };
    let make_glyph_params = |stroke: [f32; 4], mode: f32, px_range: f32, q_g: f32| -> Vec<u8> {
        let mut p = [0f32; 48];
        // Ortho [0..64] x [0..64] -> NDC [-1..1] x [-1..1]
        p[0] = 2.0 / 64.0;
        p[5] = 2.0 / 64.0;
        p[10] = 1.0;
        p[12] = -1.0;
        p[13] = -1.0;
        p[15] = 1.0;
        p[28..32].copy_from_slice(&stroke);
        p[32] = mode;
        p[33] = px_range;
        p[34] = 0.0;
        p[35] = q_g;
        floats(&p)
    };
    let make_glyph_pipeline = |id: u64, blend_mode: u8| {
        let mut desc = vec![0u8; 48];
        desc[0] = 2;
        desc[4..8].copy_from_slice(&12u32.to_le_bytes()); // kind 12: builtin ui.wgsl fs_glyph
        desc[8] = 1; // Rgba8Unorm
        desc[9] = 0; // no depth attachment
        desc[10] = 0; // depth_state 0
        desc[12..16].copy_from_slice(&1u32.to_le_bytes()); // sample_count 1
        desc[16] = blend_mode;
        desc[17] = 0;
        ok(jolt_wgpu_create_pipeline(ctx, id, desc.as_ptr(), desc.len()));
    };
    make_glyph_pipeline(10, 0); // straight-alpha blend, UI_PREMULTIPLY = false
    make_glyph_pipeline(11, 9); // premultiplied blend, UI_PREMULTIPLY = true

    // Linear clamp sampler (id = 4)
    let mut sdesc = [0u8; 14];
    sdesc[0] = 1;
    sdesc[4..6].copy_from_slice(&1u16.to_le_bytes()); // mag = linear
    sdesc[6..8].copy_from_slice(&1u16.to_le_bytes()); // min = linear
    ok(jolt_wgpu_create_sampler(ctx, 4, sdesc.as_ptr(), sdesc.len()));

    // Atlas A (id = 2, view = 3): 4x4 :alpha atlas with magenta RGB + 0 alpha left half, black RGB + 255 alpha right half.
    let mut tdesc_a = [0u8; 24];
    tdesc_a[0] = 2;
    tdesc_a[4..8].copy_from_slice(&4u32.to_le_bytes());
    tdesc_a[8..12].copy_from_slice(&4u32.to_le_bytes());
    tdesc_a[12..14].copy_from_slice(&1u16.to_le_bytes()); // Rgba8Unorm
    tdesc_a[14..16].copy_from_slice(&4u16.to_le_bytes());
    tdesc_a[16..20].copy_from_slice(&1u32.to_le_bytes());
    tdesc_a[20..24].copy_from_slice(&1u32.to_le_bytes());
    ok(jolt_wgpu_create_texture(ctx, 2, tdesc_a.as_ptr(), tdesc_a.len()));
    let mut alpha_rgba = vec![0u8; 4 * 4 * 4];
    for ay in 0..4 {
        for ax in 0..4 {
            let idx = (ay * 4 + ax) * 4;
            if ax < 2 {
                alpha_rgba[idx..idx + 4].copy_from_slice(&[255, 0, 255, 0]);
            } else {
                alpha_rgba[idx..idx + 4].copy_from_slice(&[0, 0, 0, 255]);
            }
        }
    }
    ok(jolt_wgpu_write_texture(ctx, 2, 0, alpha_rgba.as_ptr(), alpha_rgba.len()));
    let mut vdesc = [0u8; 16];
    vdesc[0] = 1;
    vdesc[8] = 1;
    ok(jolt_wgpu_create_texture_view(ctx, 3, 2, vdesc.as_ptr(), vdesc.len()));

    // Atlas B (id = 5, view = 6): 32x32 synthetic analytical MSDF square [10..22) x [10..22), px_range = 8.0, alpha = 255 everywhere trap.
    let mut tdesc_b = tdesc_a;
    tdesc_b[4..8].copy_from_slice(&32u32.to_le_bytes());
    tdesc_b[8..12].copy_from_slice(&32u32.to_le_bytes());
    ok(jolt_wgpu_create_texture(ctx, 5, tdesc_b.as_ptr(), tdesc_b.len()));
    let mut msdf_rgba = vec![0u8; 32 * 32 * 4];
    for ay in 0..32 {
        for ax in 0..32 {
            let px = ax as f32 + 0.5;
            let py = ay as f32 + 0.5;
            let dx = (10.0 - px).max(px - 22.0);
            let dy = (10.0 - py).max(py - 22.0);
            let sd = if dx > 0.0 || dy > 0.0 {
                -(dx.max(0.0).hypot(dy.max(0.0)))
            } else {
                -(dx.max(dy))
            };
            let val = ((0.5 + sd / 8.0).clamp(0.0, 1.0) * 255.0).round() as u8;
            let idx = (ay * 32 + ax) * 4;
            msdf_rgba[idx..idx + 4].copy_from_slice(&[val, val, val, 255]);
        }
    }
    ok(jolt_wgpu_write_texture(ctx, 5, 0, msdf_rgba.as_ptr(), msdf_rgba.len()));
    ok(jolt_wgpu_create_texture_view(ctx, 6, 5, vdesc.as_ptr(), vdesc.len()));

    let pixel = |x, y| {
        let mut rgba = [0u8; 4];
        assert_eq!(
            jolt_wgpu_test_readback(ctx, 0, 0, x, y, 1, 1, rgba.as_mut_ptr(), 4),
            4,
            "{}",
            error()
        );
        rgba
    };
    let assert_near = |actual: [u8; 4], expected: [u8; 4], tol: u8, label: &str| {
        for c in 0..4 {
            let diff = (actual[c] as i32 - expected[c] as i32).abs();
            assert!(
                diff <= tol as i32,
                "{label} channel {c}: actual {:?} expected {:?} (tol {tol})",
                actual,
                expected
            );
        }
    };
    let draw_single = |req_id: u64, pipe_id: u64, vbuf_id: u64, ubuf_id: u64, view_id: u64, clear_c: [f32; 4]| {
        let mut cmd = header(req_id);
        cmd[0] = 2;
        cmd.extend(1u16.to_le_bytes());
        cmd.extend(0i64.to_le_bytes());
        cmd.extend((-1i64).to_le_bytes());
        cmd.extend([1u8, 0, 1, 0]);
        for c in clear_c {
            cmd.extend(c.to_le_bytes());
        }
        cmd.extend(1.0f32.to_le_bytes());
        cmd.extend(5u16.to_le_bytes());
        cmd.extend(pipe_id.to_le_bytes());
        cmd.extend(6u16.to_le_bytes());
        cmd.extend(vbuf_id.to_le_bytes());
        cmd.extend(0u64.to_le_bytes());
        cmd.extend(8u16.to_le_bytes());
        cmd.extend(ubuf_id.to_le_bytes());
        cmd.extend(0u32.to_le_bytes());
        cmd.extend(9u16.to_le_bytes());
        cmd.push(0);
        cmd.extend(view_id.to_le_bytes());
        cmd.extend(4u64.to_le_bytes());
        cmd.extend(11u16.to_le_bytes());
        for n in [6u32, 0, 1] {
            cmd.extend(n.to_le_bytes());
        }
        cmd.extend(2u16.to_le_bytes());
        ok(jolt_wgpu_submit_frame(ctx, cmd.as_ptr(), cmd.len()));
    };

    // 1. :alpha mode preserves transparent interior (ignoring magenta RGB trap & nonzero halo params) and fills opaque alpha green.
    let mut alpha_verts = pack_glyph_quad(0.0, 0.0, 32.0, 64.0, 0.125, 0.125, 0.375, 0.875, [0.0, 1.0, 0.0, 1.0]);
    alpha_verts.extend(pack_glyph_quad(32.0, 0.0, 64.0, 64.0, 0.625, 0.125, 0.875, 0.875, [0.0, 1.0, 0.0, 1.0]));
    upload_buf(20, 3, &alpha_verts);
    upload_buf(21, 9, &make_glyph_params([1.0, 0.0, 0.0, 1.0], 0.0, 8.0, 4.0));
    let mut cmd_alpha = header(201);
    cmd_alpha[0] = 2;
    cmd_alpha.extend(1u16.to_le_bytes());
    cmd_alpha.extend(0i64.to_le_bytes());
    cmd_alpha.extend((-1i64).to_le_bytes());
    cmd_alpha.extend([1u8, 0, 1, 0]);
    for c in [0.1f32, 0.2, 0.3, 1.0] {
        cmd_alpha.extend(c.to_le_bytes());
    }
    cmd_alpha.extend(1.0f32.to_le_bytes());
    cmd_alpha.extend(5u16.to_le_bytes());
    cmd_alpha.extend(10u64.to_le_bytes());
    cmd_alpha.extend(6u16.to_le_bytes());
    cmd_alpha.extend(20u64.to_le_bytes());
    cmd_alpha.extend(0u64.to_le_bytes());
    cmd_alpha.extend(8u16.to_le_bytes());
    cmd_alpha.extend(21u64.to_le_bytes());
    cmd_alpha.extend(0u32.to_le_bytes());
    cmd_alpha.extend(9u16.to_le_bytes());
    cmd_alpha.push(0);
    cmd_alpha.extend(3u64.to_le_bytes());
    cmd_alpha.extend(4u64.to_le_bytes());
    cmd_alpha.extend(11u16.to_le_bytes());
    for n in [12u32, 0, 1] {
        cmd_alpha.extend(n.to_le_bytes());
    }
    cmd_alpha.extend(2u16.to_le_bytes());
    ok(jolt_wgpu_submit_frame(ctx, cmd_alpha.as_ptr(), cmd_alpha.len()));
    assert_near(pixel(8, 32), [26, 51, 77, 255], 2, ":alpha transparent texel stays clear color");
    assert_near(pixel(48, 32), [0, 255, 0, 255], 2, ":alpha opaque texel renders solid fill ignoring black RGB");

    // 2. :msdf no-halo (q_g = 0.0) renders crisp white fill over black background despite alpha=255 everywhere in atlas.
    upload_buf(22, 3, &pack_glyph_quad(0.0, 0.0, 64.0, 64.0, 0.0, 0.0, 1.0, 1.0, [1.0, 1.0, 1.0, 1.0]));
    upload_buf(23, 9, &make_glyph_params([1.0, 0.0, 0.0, 1.0], 1.0, 8.0, 0.0));
    draw_single(202, 10, 22, 23, 6, [0.0, 0.0, 0.0, 1.0]);
    assert_near(pixel(32, 32), [255, 255, 255, 255], 2, ":msdf interior white");
    assert_near(pixel(15, 32), [0, 0, 0, 255], 2, ":msdf outside glyph stays black despite alpha=255");

    // 3. :msdf with red halo (q_g = 6.0): pure white interior, pure red halo ring, black exterior.
    upload_buf(24, 9, &make_glyph_params([1.0, 0.0, 0.0, 1.0], 1.0, 8.0, 6.0));
    draw_single(203, 10, 22, 24, 6, [0.0, 0.0, 0.0, 1.0]);
    assert_near(pixel(32, 32), [255, 255, 255, 255], 2, ":msdf halo interior white");
    assert_near(pixel(16, 32), [255, 0, 0, 255], 2, ":msdf halo ring pure red");
    assert_near(pixel(4, 32), [0, 0, 0, 255], 2, ":msdf outside halo stays black");

    // 4. Semi-transparent green fill [0, 1, 0, 0.5] over opaque blue halo [0, 0, 1, 1] on both straight (10) and premul (11) pipelines.
    upload_buf(25, 3, &pack_glyph_quad(0.0, 0.0, 64.0, 64.0, 0.0, 0.0, 1.0, 1.0, [0.0, 1.0, 0.0, 0.5]));
    upload_buf(26, 9, &make_glyph_params([0.0, 0.0, 1.0, 1.0], 1.0, 8.0, 6.0));
    for (req, pid) in [(204u64, 10u64), (205u64, 11u64)] {
        draw_single(req, pid, 25, 26, 6, [0.0, 0.0, 0.0, 1.0]);
        assert_near(pixel(32, 32), [0, 128, 128, 255], 2, ":msdf semitransparent fill over opaque halo center");
        assert_near(pixel(16, 32), [0, 0, 255, 255], 2, ":msdf halo ring over blue");
    }
    println!("PHASE4_READBACK [Metal Rgba8Unorm 1x] pass tolerance<=2/255");
    check("layout_two_phase4_metal_readback", 11);
}
