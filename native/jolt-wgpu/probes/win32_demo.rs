//! Standalone Win32 / D3D12 live window demo exercising the exact 18-symbol
//! `jolt_wgpu_*` C ABI (`SURF_WINDOW` platform = 6, Win32 `HWND` + `HINSTANCE`).
//!
//! Renders the shared Earth / Moon / Rings scene (`datomworld.demo.earth-moon-scene`)
//! using the built-in `jolt-wgpu` lit mesh pipeline (`kind = 2`, Packed12F vertices,
//! indexed draws, dynamic uniform + lighting storage buffers, real Earth/Moon JPEG
//! textures loaded via Win32 GDI+ with procedural fallback, and procedural rings).
//!
//! Usage on Windows:
//!   win32-wgpu-demo.exe [--frames N]

#[path = "../src/lib.rs"]
mod shim;

#[cfg(not(target_os = "windows"))]
fn main() {
    eprintln!("win32-wgpu-demo is Windows-only");
    std::process::exit(1);
}

#[cfg(target_os = "windows")]
fn main() {
    win32::run();
}

#[cfg(target_os = "windows")]
mod win32 {
    use super::shim::*;
    use std::ffi::c_void;
    use std::path::{Path, PathBuf};
    use std::ptr::{null, null_mut};
    use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};
    use std::time::Instant;

    type HWND = isize;
    type HINSTANCE = isize;
    type HICON = isize;
    type HCURSOR = isize;
    type HBRUSH = isize;
    type HMENU = isize;
    type WPARAM = usize;
    type LPARAM = isize;
    type LRESULT = isize;

    const WS_OVERLAPPEDWINDOW: u32 = 0x00CF0000;
    const WS_VISIBLE: u32 = 0x10000000;
    const CW_USEDEFAULT: i32 = -2147483648;
    const SW_SHOW: i32 = 5;
    const PM_REMOVE: u32 = 0x0001;
    const WM_DESTROY: u32 = 0x0002;
    const WM_SIZE: u32 = 0x0005;
    const WM_CLOSE: u32 = 0x0010;
    const WM_QUIT: u32 = 0x0012;
    const WM_KEYDOWN: u32 = 0x0100;
    const VK_ESCAPE: usize = 0x1B;
    const CS_HREDRAW: u32 = 0x0002;
    const CS_VREDRAW: u32 = 0x0001;
    const IDC_ARROW: *const u16 = 32512 as *const u16;

    const IMAGE_LOCK_MODE_READ: u32 = 0x0001;
    const PIXEL_FORMAT_32BPP_ARGB: i32 = 0x0026_200A;

    #[repr(C)]
    struct WNDCLASSEXW {
        cb_size: u32,
        style: u32,
        lpfn_wnd_proc: unsafe extern "system" fn(HWND, u32, WPARAM, LPARAM) -> LRESULT,
        cb_cls_extra: i32,
        cb_wnd_extra: i32,
        h_instance: HINSTANCE,
        h_icon: HICON,
        h_cursor: HCURSOR,
        hbr_background: HBRUSH,
        lpsz_menu_name: *const u16,
        lpsz_class_name: *const u16,
        h_icon_sm: HICON,
    }

    #[repr(C)]
    struct POINT {
        x: i32,
        y: i32,
    }

    #[repr(C)]
    struct MSG {
        hwnd: HWND,
        message: u32,
        w_param: WPARAM,
        l_param: LPARAM,
        time: u32,
        pt: POINT,
        l_private: u32,
    }

    #[repr(C)]
    struct RECT {
        left: i32,
        top: i32,
        right: i32,
        bottom: i32,
    }

    #[repr(C)]
    struct GdiplusStartupInput {
        gdiplus_version: u32,
        debug_event_callback: *const c_void,
        suppress_background_thread: i32,
        suppress_external_codecs: i32,
    }

    #[repr(C)]
    struct GpRect {
        x: i32,
        y: i32,
        width: i32,
        height: i32,
    }

    #[repr(C)]
    struct BitmapData {
        width: u32,
        height: u32,
        stride: i32,
        pixel_format: i32,
        scan0: *mut u8,
        reserved: usize,
    }

    #[link(name = "kernel32")]
    extern "system" {
        fn GetModuleHandleW(lpModuleName: *const u16) -> HINSTANCE;
    }

    #[link(name = "user32")]
    extern "system" {
        fn LoadCursorW(hInstance: HINSTANCE, lpCursorName: *const u16) -> HCURSOR;
        fn RegisterClassExW(lpwcx: *const WNDCLASSEXW) -> u16;
        fn CreateWindowExW(
            dwExStyle: u32,
            lpClassName: *const u16,
            lpWindowName: *const u16,
            dwStyle: u32,
            x: i32,
            y: i32,
            nWidth: i32,
            nHeight: i32,
            hWndParent: HWND,
            hMenu: HMENU,
            hInstance: HINSTANCE,
            lpParam: *mut c_void,
        ) -> HWND;
        fn ShowWindow(hWnd: HWND, nCmdShow: i32) -> i32;
        fn UpdateWindow(hWnd: HWND) -> i32;
        fn PeekMessageW(
            lpMsg: *mut MSG,
            hWnd: HWND,
            wMsgFilterMin: u32,
            wMsgFilterMax: u32,
            wRemoveMsg: u32,
        ) -> i32;
        fn TranslateMessage(lpMsg: *const MSG) -> i32;
        fn DispatchMessageW(lpMsg: *const MSG) -> LRESULT;
        fn DefWindowProcW(hWnd: HWND, msg: u32, wParam: WPARAM, lParam: LPARAM) -> LRESULT;
        fn PostQuitMessage(nExitCode: i32);
        fn DestroyWindow(hWnd: HWND) -> i32;
        fn GetClientRect(hWnd: HWND, lpRect: *mut RECT) -> i32;
    }

    #[link(name = "gdiplus")]
    extern "system" {
        fn GdiplusStartup(
            token: *mut usize,
            input: *const GdiplusStartupInput,
            output: *mut c_void,
        ) -> i32;
        fn GdiplusShutdown(token: usize);
        fn GdipLoadImageFromFile(filename: *const u16, image: *mut *mut c_void) -> i32;
        fn GdipDisposeImage(image: *mut c_void) -> i32;
        fn GdipGetImageWidth(image: *mut c_void, width: *mut u32) -> i32;
        fn GdipGetImageHeight(image: *mut c_void, height: *mut u32) -> i32;
        fn GdipBitmapLockBits(
            bitmap: *mut c_void,
            rect: *const GpRect,
            flags: u32,
            format: i32,
            locked_bitmap_data: *mut BitmapData,
        ) -> i32;
        fn GdipBitmapUnlockBits(
            bitmap: *mut c_void,
            locked_bitmap_data: *mut BitmapData,
        ) -> i32;
    }

    static SHOULD_CLOSE: AtomicBool = AtomicBool::new(false);
    static RESIZE_W: AtomicU32 = AtomicU32::new(0);
    static RESIZE_H: AtomicU32 = AtomicU32::new(0);
    static RESIZED: AtomicBool = AtomicBool::new(false);

    unsafe extern "system" fn wnd_proc(
        hwnd: HWND,
        msg: u32,
        w_param: WPARAM,
        l_param: LPARAM,
    ) -> LRESULT {
        match msg {
            WM_CLOSE => {
                SHOULD_CLOSE.store(true, Ordering::Relaxed);
                DestroyWindow(hwnd);
                0
            }
            WM_DESTROY => {
                SHOULD_CLOSE.store(true, Ordering::Relaxed);
                PostQuitMessage(0);
                0
            }
            WM_KEYDOWN if w_param == VK_ESCAPE => {
                SHOULD_CLOSE.store(true, Ordering::Relaxed);
                PostQuitMessage(0);
                0
            }
            WM_SIZE => {
                let w = (l_param & 0xFFFF) as u32;
                let h = ((l_param >> 16) & 0xFFFF) as u32;
                if w > 0 && h > 0 {
                    RESIZE_W.store(w, Ordering::Relaxed);
                    RESIZE_H.store(h, Ordering::Relaxed);
                    RESIZED.store(true, Ordering::Release);
                }
                0
            }
            _ => DefWindowProcW(hwnd, msg, w_param, l_param),
        }
    }

    fn wide(s: &str) -> Vec<u16> {
        s.encode_utf16().chain(std::iter::once(0)).collect()
    }

    fn wide_path(p: &Path) -> Vec<u16> {
        use std::os::windows::ffi::OsStrExt;
        p.as_os_str()
            .encode_wide()
            .chain(std::iter::once(0))
            .collect()
    }

    fn last_error() -> String {
        unsafe {
            let n = jolt_wgpu_last_error(null_mut(), 0);
            if n <= 0 {
                return String::new();
            }
            let mut b = vec![0u8; n as usize + 1];
            jolt_wgpu_last_error(b.as_mut_ptr(), b.len());
            String::from_utf8_lossy(&b[..n as usize]).into_owned()
        }
    }

    fn check(label: &str, rc: i64) {
        if rc != 0 {
            eprintln!("{label} failed (rc={rc}): {}", last_error());
            std::process::exit(1);
        }
    }

    fn floats(values: &[f32]) -> Vec<u8> {
        values.iter().flat_map(|v| v.to_le_bytes()).collect()
    }

    fn mat4_mul(a: [f32; 16], b: [f32; 16]) -> [f32; 16] {
        let mut out = [0.0f32; 16];
        for col in 0..4 {
            for row in 0..4 {
                out[col * 4 + row] = a[0 * 4 + row] * b[col * 4 + 0]
                    + a[1 * 4 + row] * b[col * 4 + 1]
                    + a[2 * 4 + row] * b[col * 4 + 2]
                    + a[3 * 4 + row] * b[col * 4 + 3];
            }
        }
        out
    }

    fn mat4_perspective(fov_y: f32, aspect: f32, near: f32, far: f32) -> [f32; 16] {
        let f = 1.0 / (fov_y * 0.5).tan();
        let z_range = near - far;
        [
            f / aspect,
            0.0,
            0.0,
            0.0,
            0.0,
            f,
            0.0,
            0.0,
            0.0,
            0.0,
            far / z_range,
            -1.0,
            0.0,
            0.0,
            (far * near) / z_range,
            0.0,
        ]
    }

    fn mat4_translate(x: f32, y: f32, z: f32) -> [f32; 16] {
        [
            1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, x, y, z, 1.0,
        ]
    }

    fn mat4_scale(s: f32) -> [f32; 16] {
        [
            s, 0.0, 0.0, 0.0, 0.0, s, 0.0, 0.0, 0.0, 0.0, s, 0.0, 0.0, 0.0, 0.0, 1.0,
        ]
    }

    fn mat4_rot_x(angle: f32) -> [f32; 16] {
        let (s, c) = angle.sin_cos();
        [
            1.0, 0.0, 0.0, 0.0, 0.0, c, s, 0.0, 0.0, -s, c, 0.0, 0.0, 0.0, 0.0, 1.0,
        ]
    }

    fn mat4_rot_y(angle: f32) -> [f32; 16] {
        let (s, c) = angle.sin_cos();
        [
            c, 0.0, -s, 0.0, 0.0, 1.0, 0.0, 0.0, s, 0.0, c, 0.0, 0.0, 0.0, 0.0, 1.0,
        ]
    }

    fn mat4_rot_z(angle: f32) -> [f32; 16] {
        let (s, c) = angle.sin_cos();
        [
            c, s, 0.0, 0.0, -s, c, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0,
        ]
    }

    /// Model matrix matching `earth_moon_scene/transform-sphere`:
    /// scale(radius) -> rot_x(rx) -> rot_y(ry) -> rot_z(rz) -> translate(t)
    fn model_and_inverse(
        radius: f32,
        translate: [f32; 3],
        rotate: [f32; 3],
    ) -> ([f32; 16], [f32; 16]) {
        let [tx, ty, tz] = translate;
        let [rx, ry, rz] = rotate;
        let model = mat4_mul(
            mat4_translate(tx, ty, tz),
            mat4_mul(
                mat4_rot_z(rz),
                mat4_mul(mat4_rot_y(ry), mat4_mul(mat4_rot_x(rx), mat4_scale(radius))),
            ),
        );
        let inv_model = mat4_mul(
            mat4_scale(1.0 / radius),
            mat4_mul(
                mat4_rot_x(-rx),
                mat4_mul(
                    mat4_rot_y(-ry),
                    mat4_mul(mat4_rot_z(-rz), mat4_translate(-tx, -ty, -tz)),
                ),
            ),
        );
        (model, inv_model)
    }

    /// Sphere mesh matching `datomworld.demo.earth-moon-scene/sphere-mesh`.
    fn build_sphere(lat_count: u32, lon_count: u32) -> (Vec<u8>, Vec<u8>, u32) {
        let lon_stride = lon_count + 1;
        let mut vertices = Vec::with_capacity(((lat_count + 1) * lon_stride * 48) as usize);
        let mut indices = Vec::with_capacity((lat_count * lon_count * 6 * 4) as usize);
        for lat in 0..=lat_count {
            let v = lat as f32 / lat_count as f32 - 0.5;
            let theta = v * std::f32::consts::PI;
            let ct = theta.cos();
            let st = theta.sin();
            for lon in 0..=lon_count {
                let phi = std::f32::consts::TAU * (lon as f32 / lon_count as f32);
                let x = ct * phi.cos();
                let y = st;
                let z = ct * phi.sin();
                let u = lon as f32 / lon_count as f32;
                let tv = 1.0 - (lat as f32 / lat_count as f32);
                vertices.extend(floats(&[
                    x, y, z, u, tv, x, y, z, 1.0, 1.0, 1.0, 1.0,
                ]));
            }
        }
        for lat in 0..lat_count {
            for lon in 0..lon_count {
                let a = lat * lon_stride + lon;
                let b = a + 1;
                let c = (lat + 1) * lon_stride + lon;
                let d = c + 1;
                for i in [a, c, b, b, c, d] {
                    indices.extend(i.to_le_bytes());
                }
            }
        }
        (vertices, indices, lat_count * lon_count * 6)
    }

    /// Ring mesh matching `datomworld.demo.earth-moon-scene/ring-mesh`.
    fn build_ring(inner_radius: f32, outer_radius: f32, segments: u32) -> (Vec<u8>, Vec<u8>, u32) {
        let mut vertices = Vec::with_capacity(((segments + 1) * 2 * 48) as usize);
        let mut indices = Vec::with_capacity((segments * 6 * 4) as usize);
        for i in 0..=segments {
            let theta = std::f32::consts::TAU * (i as f32 / segments as f32);
            let cx = theta.cos();
            let sz = theta.sin();
            let u = i as f32 / segments as f32;
            for (r, v) in [(inner_radius, 0.0f32), (outer_radius, 1.0f32)] {
                vertices.extend(floats(&[
                    r * cx,
                    0.0,
                    r * sz,
                    u,
                    v,
                    0.0,
                    1.0,
                    0.0,
                    1.0,
                    1.0,
                    1.0,
                    1.0,
                ]));
            }
        }
        for i in 0..segments {
            let a = i * 2;
            let b = a + 1;
            let c = a + 2;
            let d = a + 3;
            for idx in [a, b, d, a, d, c] {
                indices.extend(idx.to_le_bytes());
            }
        }
        (vertices, indices, segments * 6)
    }

    struct TextureData {
        width: u32,
        height: u32,
        rgba: Vec<u8>,
        source: String,
    }

    fn find_repo_file(rel: &str) -> Option<PathBuf> {
        let direct = PathBuf::from(rel);
        if direct.is_file() {
            return Some(direct);
        }
        if let Ok(exe) = std::env::current_exe() {
            for ancestor in exe.ancestors().skip(1) {
                let candidate = ancestor.join(rel);
                if candidate.is_file() {
                    return Some(candidate);
                }
            }
        }
        None
    }

    fn load_image_gdiplus(path: &Path) -> Option<(u32, u32, Vec<u8>)> {
        unsafe {
            let input = GdiplusStartupInput {
                gdiplus_version: 1,
                debug_event_callback: null(),
                suppress_background_thread: 0,
                suppress_external_codecs: 0,
            };
            let mut token: usize = 0;
            if GdiplusStartup(&mut token, &input, null_mut()) != 0 {
                return None;
            }
            let wpath = wide_path(path);
            let mut image: *mut c_void = null_mut();
            let status = GdipLoadImageFromFile(wpath.as_ptr(), &mut image);
            if status != 0 || image.is_null() {
                GdiplusShutdown(token);
                return None;
            }
            let mut w: u32 = 0;
            let mut h: u32 = 0;
            if GdipGetImageWidth(image, &mut w) != 0
                || GdipGetImageHeight(image, &mut h) != 0
                || w == 0
                || h == 0
            {
                GdipDisposeImage(image);
                GdiplusShutdown(token);
                return None;
            }
            let rect = GpRect {
                x: 0,
                y: 0,
                width: w as i32,
                height: h as i32,
            };
            let mut bd = std::mem::zeroed::<BitmapData>();
            let lock_rc = GdipBitmapLockBits(
                image,
                &rect,
                IMAGE_LOCK_MODE_READ,
                PIXEL_FORMAT_32BPP_ARGB,
                &mut bd,
            );
            if lock_rc != 0 || bd.scan0.is_null() {
                GdipDisposeImage(image);
                GdiplusShutdown(token);
                return None;
            }
            let mut rgba = vec![0u8; (w * h * 4) as usize];
            for y in 0..h {
                let src_row = if bd.stride >= 0 {
                    bd.scan0.offset((y as isize) * (bd.stride as isize))
                } else {
                    bd.scan0
                        .offset(((h - 1 - y) as isize) * ((-bd.stride) as isize))
                };
                let dst_row = &mut rgba[((y * w * 4) as usize)..(((y + 1) * w * 4) as usize)];
                for x in 0..w as usize {
                    let px = src_row.add(x * 4);
                    // GDI+ PixelFormat32bppARGB in memory (little-endian): B, G, R, A
                    dst_row[x * 4] = *px.add(2);
                    dst_row[x * 4 + 1] = *px.add(1);
                    dst_row[x * 4 + 2] = *px;
                    dst_row[x * 4 + 3] = *px.add(3);
                }
            }
            GdipBitmapUnlockBits(image, &mut bd);
            GdipDisposeImage(image);
            GdiplusShutdown(token);
            Some((w, h, rgba))
        }
    }

    fn load_rgba_or_jpg(
        raw_rel: &str,
        raw_w: u32,
        raw_h: u32,
        jpg_rel: &str,
        fallback: impl FnOnce() -> (u32, u32, Vec<u8>),
    ) -> TextureData {
        if let Some(p) = find_repo_file(raw_rel) {
            if let Ok(bytes) = std::fs::read(&p) {
                if bytes.len() == (raw_w * raw_h * 4) as usize {
                    return TextureData {
                        width: raw_w,
                        height: raw_h,
                        rgba: bytes,
                        source: p.display().to_string(),
                    };
                }
            }
        }
        if let Some(p) = find_repo_file(jpg_rel) {
            if let Some((w, h, rgba)) = load_image_gdiplus(&p) {
                return TextureData {
                    width: w,
                    height: h,
                    rgba,
                    source: p.display().to_string(),
                };
            }
        }
        let (w, h, rgba) = fallback();
        TextureData {
            width: w,
            height: h,
            rgba,
            source: "procedural".to_string(),
        }
    }

    fn procedural_earth(w: u32, h: u32) -> (u32, u32, Vec<u8>) {
        let mut out = Vec::with_capacity((w * h * 4) as usize);
        for y in 0..h {
            for x in 0..w {
                let u = x as f32 / w as f32;
                let v = y as f32 / h as f32;
                let noise = ((x * 37 + y * 73 + x * y * 11) % 31) as u8;
                let land = 0.4 * (v * 37.0).sin()
                    + 0.3 * (u * 31.0 + v * 13.0).cos()
                    + (noise as f32 / 100.0)
                    > 0.25;
                if land {
                    out.extend([30, 105 + noise, 55, 255]);
                } else {
                    out.extend([18, 65 + noise, 185 + noise, 255]);
                }
            }
        }
        (w, h, out)
    }

    fn procedural_moon(w: u32, h: u32) -> (u32, u32, Vec<u8>) {
        let mut out = Vec::with_capacity((w * h * 4) as usize);
        for y in 0..h {
            for x in 0..w {
                let noise = ((x * 37 + y * 73 + x * y * 11) % 31) as i32;
                let crater = if ((x * 13 + y * 7) % 43) < 7 { -45 } else { 15 };
                let c = (105 + noise + crater).clamp(0, 255) as u8;
                out.extend([c, c, c, 255]);
            }
        }
        (w, h, out)
    }

    /// Radial brightness profile matching `datomworld.demo.earth-moon-runner/ring-darkness`.
    fn ring_darkness(v: f32) -> f32 {
        let edge_fade = 4.0 * v * (1.0 - v);
        let body = 0.55 + 0.45 * edge_fade;
        let gap = if (v - 0.18).abs() < 0.025 {
            0.45
        } else if (v - 0.50).abs() < 0.035 {
            0.30
        } else if (v - 0.78).abs() < 0.020 {
            0.55
        } else {
            1.0
        };
        body * gap
    }

    fn procedural_ring(w: u32, h: u32) -> TextureData {
        let mut out = Vec::with_capacity((w * h * 4) as usize);
        for y in 0..h {
            let v = y as f32 / h as f32;
            let d = ring_darkness(v);
            let r = (224.0 * d).clamp(0.0, 255.0) as u8;
            let g = (195.0 * d).clamp(0.0, 255.0) as u8;
            let b = (144.0 * d).clamp(0.0, 255.0) as u8;
            for _x in 0..w {
                out.extend([r, g, b, 255]);
            }
        }
        TextureData {
            width: w,
            height: h,
            rgba: out,
            source: "procedural".to_string(),
        }
    }

    fn upload_texture(
        ctx: i64,
        tex_id: u64,
        view_id: u64,
        tex: &TextureData,
        label: &str,
    ) {
        let mut desc = 1u32.to_le_bytes().to_vec();
        desc.extend(tex.width.to_le_bytes());
        desc.extend(tex.height.to_le_bytes());
        desc.extend(1u16.to_le_bytes()); // RGBA8
        desc.extend(4u16.to_le_bytes()); // SAMPLED (COPY_DST is implicit for samples=1)
        desc.extend(1u32.to_le_bytes()); // mips = 1
        desc.extend(1u32.to_le_bytes()); // samples = 1
        unsafe {
            check(
                &format!("create_texture_{label}"),
                jolt_wgpu_create_texture(ctx, tex_id, desc.as_ptr(), desc.len()),
            );
            check(
                &format!("write_texture_{label}"),
                jolt_wgpu_write_texture(ctx, tex_id, 0, tex.rgba.as_ptr(), tex.rgba.len()),
            );
            let mut view = 1u32.to_le_bytes().to_vec();
            view.extend(0u32.to_le_bytes());
            view.extend(1u32.to_le_bytes());
            view.extend([0; 4]);
            check(
                &format!("create_view_{label}"),
                jolt_wgpu_create_texture_view(ctx, view_id, tex_id, view.as_ptr(), view.len()),
            );
        }
    }

    /// Encode lighting storage payload matching `earth_moon_mac/light-floats` and `mesh.wgsl`.
    fn encode_lighting(
        camera_pos: [f32; 3],
        specular: [f32; 3],
        shininess: f32,
    ) -> Vec<u8> {
        let mut payload = floats(&[
            // camera_count: vec4(cam_x, cam_y, cam_z, light_count)
            camera_pos[0],
            camera_pos[1],
            camera_pos[2],
            2.0,
            // specular: vec4(spec_r, spec_g, spec_b, shininess)
            specular[0],
            specular[1],
            specular[2],
            shininess,
            // emissive_enabled: vec4(emissive_r, emissive_g, emissive_b, lighting_enabled)
            0.0,
            0.0,
            0.0,
            1.0,
            // light 0: ambient [0.08, 0.1, 0.14], intensity 1.0, kind 0
            0.08,
            0.10,
            0.14,
            1.0,
            0.0,
            0.0,
            0.0,
            0.0,
            0.0,
            0.0,
            0.0,
            0.0,
            // light 1: directional, color [1.0, 0.96, 0.86], intensity 1.55,
            // negated direction [-(-0.4), -(0.7), -(0.9)] = [0.4, -0.7, -0.9], kind 1
            1.0,
            0.96,
            0.86,
            1.55,
            0.4,
            -0.7,
            -0.9,
            0.0,
            1.0,
            0.0,
            0.0,
            0.0,
        ]);
        payload.resize(256, 0);
        payload
    }

    pub fn run() {
        let mut max_frames: Option<u64> = None;
        let args: Vec<String> = std::env::args().collect();
        let mut i = 1;
        while i < args.len() {
            if args[i] == "--frames" && i + 1 < args.len() {
                max_frames = args[i + 1].parse().ok();
                i += 2;
            } else {
                i += 1;
            }
        }

        unsafe {
            let hinstance = GetModuleHandleW(null());
            let class_name = wide("DaoPostgraphicsWgpuWin32");
            let title = wide("dao.postgraphics Earth/Moon — Win32 / D3D12 (ESC to quit)");
            let wc = WNDCLASSEXW {
                cb_size: std::mem::size_of::<WNDCLASSEXW>() as u32,
                style: CS_HREDRAW | CS_VREDRAW,
                lpfn_wnd_proc: wnd_proc,
                cb_cls_extra: 0,
                cb_wnd_extra: 0,
                h_instance: hinstance,
                h_icon: 0,
                h_cursor: LoadCursorW(0, IDC_ARROW),
                hbr_background: 0,
                lpsz_menu_name: null(),
                lpsz_class_name: class_name.as_ptr(),
                h_icon_sm: 0,
            };
            assert!(RegisterClassExW(&wc) != 0, "RegisterClassExW failed");

            let hwnd = CreateWindowExW(
                0,
                class_name.as_ptr(),
                title.as_ptr(),
                WS_OVERLAPPEDWINDOW | WS_VISIBLE,
                CW_USEDEFAULT,
                CW_USEDEFAULT,
                960,
                640,
                0,
                0,
                hinstance,
                null_mut(),
            );
            assert!(hwnd != 0, "CreateWindowExW failed");
            ShowWindow(hwnd, SW_SHOW);
            UpdateWindow(hwnd);

            let mut rect = RECT {
                left: 0,
                top: 0,
                right: 960,
                bottom: 640,
            };
            GetClientRect(hwnd, &mut rect);
            let mut width = (rect.right - rect.left).max(1) as u32;
            let mut height = (rect.bottom - rect.top).max(1) as u32;

            let mut ctx_cfg = 1u32.to_le_bytes().to_vec();
            ctx_cfg.resize(24, 0);
            let ctx = jolt_wgpu_create_context(ctx_cfg.as_ptr(), ctx_cfg.len());
            if ctx <= 0 {
                eprintln!("jolt_wgpu_create_context failed ({ctx}): {}", last_error());
                std::process::exit(1);
            }

            // SURF_WINDOW (kind = 1), Win32 platform = 6 (object = HWND, display = HINSTANCE)
            let mut win_blob = 1u32.to_le_bytes().to_vec();
            win_blob.extend(6u32.to_le_bytes());
            win_blob.extend((hwnd as u64).to_le_bytes());
            win_blob.extend((hinstance as u64).to_le_bytes());
            win_blob.resize(32, 0);
            check(
                "attach_surface",
                jolt_wgpu_attach_surface(ctx, 1, width, height, win_blob.as_ptr(), win_blob.len()),
            );

            // Drain initial surface-reconfigured event
            let mut events = [0u8; 256];
            let _ = jolt_wgpu_poll(ctx, 0, events.as_mut_ptr(), events.len());

            // Upload shared unit sphere (Earth & Moon) and ring meshes
            let (sphere_v, sphere_i, sphere_idx_count) = build_sphere(35, 70);
            check(
                "create_sphere_vbuf",
                jolt_wgpu_create_buffer(ctx, 20, 3, sphere_v.len() as u64),
            );
            check(
                "write_sphere_vbuf",
                jolt_wgpu_write_buffer(ctx, 20, 0, sphere_v.as_ptr(), sphere_v.len()),
            );
            check(
                "create_sphere_ibuf",
                jolt_wgpu_create_buffer(ctx, 21, 5, sphere_i.len() as u64),
            );
            check(
                "write_sphere_ibuf",
                jolt_wgpu_write_buffer(ctx, 21, 0, sphere_i.as_ptr(), sphere_i.len()),
            );

            let (ring_v, ring_i, ring_idx_count) = build_ring(2.6, 3.8, 96);
            check(
                "create_ring_vbuf",
                jolt_wgpu_create_buffer(ctx, 28, 3, ring_v.len() as u64),
            );
            check(
                "write_ring_vbuf",
                jolt_wgpu_write_buffer(ctx, 28, 0, ring_v.as_ptr(), ring_v.len()),
            );
            check(
                "create_ring_ibuf",
                jolt_wgpu_create_buffer(ctx, 29, 5, ring_i.len() as u64),
            );
            check(
                "write_ring_ibuf",
                jolt_wgpu_write_buffer(ctx, 29, 0, ring_i.as_ptr(), ring_i.len()),
            );

            // Uniform arena: 3 draws x 256-byte aligned slices (Earth=0, Moon=256, Ring=512)
            check("create_uniform_buf", jolt_wgpu_create_buffer(ctx, 22, 9, 256 * 3));

            // Lighting storage arena: 3 draws x 256-byte aligned slices
            let camera_pos = [0.0f32, 2.8, 11.0];
            let mut lights = Vec::with_capacity(256 * 3);
            lights.extend(encode_lighting(camera_pos, [0.2, 0.26, 0.32], 20.0)); // Earth
            lights.extend(encode_lighting(camera_pos, [0.08, 0.08, 0.08], 8.0)); // Moon
            lights.extend(encode_lighting(camera_pos, [0.06, 0.06, 0.04], 4.0)); // Ring
            check(
                "create_light_buf",
                jolt_wgpu_create_buffer(ctx, 23, 17, lights.len() as u64),
            );
            check(
                "write_light_buf",
                jolt_wgpu_write_buffer(ctx, 23, 0, lights.as_ptr(), lights.len()),
            );

            // Load Earth, Moon, and Ring textures (real JPEG/RGBA with procedural fallback)
            let earth_tex = load_rgba_or_jpg(
                "build/assets/earth_1024.rgba",
                1024,
                512,
                "assets/images/earth_land_ocean_ice_1024.jpg",
                || procedural_earth(128, 64),
            );
            let moon_tex = load_rgba_or_jpg(
                "build/assets/moon_512.rgba",
                512,
                256,
                "assets/images/moon_texture_512.jpg",
                || procedural_moon(128, 64),
            );
            let ring_tex = procedural_ring(128, 64);

            upload_texture(ctx, 24, 25, &earth_tex, "earth");
            upload_texture(ctx, 30, 31, &moon_tex, "moon");
            upload_texture(ctx, 32, 33, &ring_tex, "ring");

            let mut sampler = 1u32.to_le_bytes().to_vec();
            sampler.extend(1u16.to_le_bytes()); // linear mag
            sampler.extend(1u16.to_le_bytes()); // linear min
            sampler.extend(0u16.to_le_bytes()); // nearest mipmap
            sampler.extend(0u16.to_le_bytes()); // clamp-to-edge address
            sampler.extend(0u16.to_le_bytes()); // reserved
            check(
                "create_sampler",
                jolt_wgpu_create_sampler(ctx, 26, sampler.as_ptr(), sampler.len()),
            );

            // Built-in lit textured mesh pipeline (kind = 2, format = surface, depth test+write)
            let mut pipe = 1u32.to_le_bytes().to_vec();
            pipe.extend(2u32.to_le_bytes());
            pipe.extend([0, 1, 3, 0, 0, 0, 0, 0]);
            check(
                "create_pipeline",
                jolt_wgpu_create_pipeline(ctx, 27, pipe.as_ptr(), pipe.len()),
            );

            println!(
                "win32-wgpu-demo running ({width}x{height}, D3D12 via jolt_wgpu ABI). Earth: {} ({}x{}), Moon: {} ({}x{}). Press ESC or close window to exit.",
                earth_tex.source, earth_tex.width, earth_tex.height,
                moon_tex.source, moon_tex.width, moon_tex.height,
            );

            let start = Instant::now();
            let mut frame_no: u64 = 1;
            let mut msg = std::mem::zeroed::<MSG>();

            // Camera: pos=[0, 2.8, 11.0], rot=[-0.24, 0, 0] -> view = Rx(+0.24) * T(0, -2.8, -11.0)
            let view_m = mat4_mul(
                mat4_rot_x(0.24),
                mat4_translate(-camera_pos[0], -camera_pos[1], -camera_pos[2]),
            );

            while !SHOULD_CLOSE.load(Ordering::Relaxed) {
                while PeekMessageW(&mut msg, 0, 0, 0, PM_REMOVE) != 0 {
                    if msg.message == WM_QUIT {
                        SHOULD_CLOSE.store(true, Ordering::Relaxed);
                        break;
                    }
                    TranslateMessage(&msg);
                    DispatchMessageW(&msg);
                }
                if SHOULD_CLOSE.load(Ordering::Relaxed) {
                    break;
                }
                if RESIZED.swap(false, Ordering::AcqRel) {
                    width = RESIZE_W.load(Ordering::Relaxed).max(1);
                    height = RESIZE_H.load(Ordering::Relaxed).max(1);
                    let _ = jolt_wgpu_resize(ctx, width, height);
                    let _ = jolt_wgpu_poll(ctx, 0, events.as_mut_ptr(), events.len());
                }

                // Match datomworld.demo.earth-moon-scene/animation-seconds-per-second
                let seconds = start.elapsed().as_secs_f32() * 1.134375;
                let aspect = width as f32 / height.max(1) as f32;
                let proj = mat4_perspective(48.0_f32.to_radians(), aspect, 0.1, 80.0);
                let vp = mat4_mul(proj, view_m);

                // Earth: radius=2.0, translate=[0,0,0], rotate=[-0.41, seconds, 0]
                let (earth_model, earth_inv) =
                    model_and_inverse(2.0, [0.0, 0.0, 0.0], [-0.41, seconds, 0.0]);
                let earth_mvp = mat4_mul(vp, earth_model);

                // Moon: radius=0.54, orbit_a=seconds*0.82, rotate=[0, seconds*1.3, 0]
                let orbit_a = seconds * 0.82;
                let moon_pos = [
                    4.7 * orbit_a.cos(),
                    0.42 * orbit_a.sin(),
                    2.0 * orbit_a.sin(),
                ];
                let (moon_model, moon_inv) =
                    model_and_inverse(0.54, moon_pos, [0.0, seconds * 1.3, 0.0]);
                let moon_mvp = mat4_mul(vp, moon_model);

                // Rings: radius=1.0, translate=[0,0,0], rotate=[0, 0, 1.4]
                let (ring_model, ring_inv) =
                    model_and_inverse(1.0, [0.0, 0.0, 0.0], [0.0, 0.0, 1.4]);
                let ring_mvp = mat4_mul(vp, ring_model);

                let mut ubuf = Vec::with_capacity(256 * 3);
                for (mvp, model, inv) in [
                    (earth_mvp, earth_model, earth_inv),
                    (moon_mvp, moon_model, moon_inv),
                    (ring_mvp, ring_model, ring_inv),
                ] {
                    ubuf.extend(floats(&mvp));
                    ubuf.extend(floats(&model));
                    ubuf.extend(floats(&inv));
                    ubuf.resize(ubuf.len() + 64, 0);
                }
                check(
                    "write_uniform",
                    jolt_wgpu_write_buffer(ctx, 22, 0, ubuf.as_ptr(), ubuf.len()),
                );

                // Encode frame command stream
                let mut cmd = 1u32.to_le_bytes().to_vec();
                cmd.extend(frame_no.to_le_bytes());
                // PASS_BEGIN (1): target=0 (window), depth=0 (surface depth), clear color+depth
                cmd.extend(1u16.to_le_bytes());
                cmd.extend(0i64.to_le_bytes());
                cmd.extend(0i64.to_le_bytes());
                cmd.extend([1, 0, 1, 0]);
                for c in [0.015f32, 0.018, 0.04, 1.0] {
                    cmd.extend(c.to_le_bytes());
                }
                cmd.extend(1.0f32.to_le_bytes());
                // SET_PIPELINE (5)
                cmd.extend(5u16.to_le_bytes());
                cmd.extend(27u64.to_le_bytes());

                let mut emit_draw =
                    |vbuf: u64, ibuf: u64, idx_count: u32, slice_offset: u32, view_id: u64| {
                        // SET_VERTEX_BUFFER (6)
                        cmd.extend(6u16.to_le_bytes());
                        cmd.extend(vbuf.to_le_bytes());
                        cmd.extend(0u64.to_le_bytes());
                        // SET_INDEX_BUFFER (7)
                        cmd.extend(7u16.to_le_bytes());
                        cmd.extend(ibuf.to_le_bytes());
                        cmd.push(1); // u32 indices
                        cmd.extend(0u64.to_le_bytes());
                        // SET_UNIFORM (8)
                        cmd.extend(8u16.to_le_bytes());
                        cmd.extend(22u64.to_le_bytes());
                        cmd.extend(slice_offset.to_le_bytes());
                        // SET_LIGHTS (10)
                        cmd.extend(10u16.to_le_bytes());
                        cmd.extend(23u64.to_le_bytes());
                        cmd.extend(slice_offset.to_le_bytes());
                        cmd.extend(2u32.to_le_bytes());
                        // SET_TEXTURE (9)
                        cmd.extend(9u16.to_le_bytes());
                        cmd.push(0);
                        cmd.extend(view_id.to_le_bytes());
                        cmd.extend(26u64.to_le_bytes());
                        // DRAW_INDEXED (12)
                        cmd.extend(12u16.to_le_bytes());
                        for n in [idx_count, 0u32, 0u32, 1u32] {
                            cmd.extend(n.to_le_bytes());
                        }
                    };

                // Draw order matches earth_moon_scene: Moon/Earth then Rings
                if moon_pos[2] < 0.0 {
                    emit_draw(20, 21, sphere_idx_count, 256, 31); // Moon
                    emit_draw(20, 21, sphere_idx_count, 0, 25); // Earth
                } else {
                    emit_draw(20, 21, sphere_idx_count, 0, 25); // Earth
                    emit_draw(20, 21, sphere_idx_count, 256, 31); // Moon
                }
                emit_draw(28, 29, ring_idx_count, 512, 33); // Rings

                // PASS_END (2)
                cmd.extend(2u16.to_le_bytes());

                let rc = jolt_wgpu_submit_frame(ctx, cmd.as_ptr(), cmd.len());
                if rc == -10 || rc == -12 || rc == -13 {
                    let _ = jolt_wgpu_poll(ctx, 0, events.as_mut_ptr(), events.len());
                    continue;
                }
                check("submit_frame", rc);
                let _ = jolt_wgpu_poll(ctx, 1, events.as_mut_ptr(), events.len());

                if let Some(limit) = max_frames {
                    if frame_no >= limit {
                        println!("Rendered {frame_no} frames cleanly.");
                        break;
                    }
                }
                frame_no += 1;
            }

            let _ = jolt_wgpu_detach_surface(ctx);
            let _ = jolt_wgpu_destroy_context(ctx);
        }
    }
}
