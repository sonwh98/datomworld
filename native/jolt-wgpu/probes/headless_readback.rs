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
        assert_eq!(jolt_wgpu_layout_version(), 1);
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
                -z * 0.5,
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
        0., 0., 0., 1., 1., 1., 0.9, -1., 0., -0.25, 0., 1., 0., 0., 0.,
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
