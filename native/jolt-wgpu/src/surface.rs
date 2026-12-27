//! Platform window ownership and display-independent surface policy.
//!
//! The 40-byte little-endian window descriptor contains:
//! - bytes `0..4`: `u32 version` (2)
//! - bytes `4..8`: `u32 platform` (1 AppKit, 2 UIKit, 3 Android, 4 Xlib,
//!   5 Wayland, 6 Win32)
//! - bytes `8..16`: `u64 object` (nonzero native pointer or handle bits)
//! - bytes `16..24`: `u64 display` (zero for AppKit/UIKit/Android,
//!   required for Xlib/Wayland, optional HINSTANCE for Win32)
//! - bytes `24..28`: `u32 alpha_mode` (0 Opaque, 1 PreMultiplied, 2 PostMultiplied)
//! - bytes `28..32`: `u32 surface_slot` (1 through 255, matching the batch slot)
//! - bytes `32..40`: `u64 reserved` (zero)
use super::*;

pub(super) const WINDOW_DESCRIPTOR_SIZE: usize = 40;

pub(super) struct WindowSurface {
    // Drop the surface before releasing the retained view/window it was created from.
    pub surface: wgpu::Surface<'static>,
    pub config: wgpu::SurfaceConfiguration,
    #[cfg(target_os = "macos")]
    _view: AppKitView,
    #[cfg(target_os = "ios")]
    _view: UIKitView,
    #[cfg(target_os = "android")]
    _window: AndroidWindow,
}

#[cfg_attr(not(any(test, target_os = "macos")), allow(dead_code))]
pub(super) fn appkit_pointer(b: &[u8]) -> Result<usize> {
    window_descriptor_alpha(b)?;
    if u32at(b, 4) != 1 || u64at(b, 8) == 0 || u64at(b, 16) != 0 {
        return fail(-7, "expected AppKit NSView handle with zero display slot");
    }
    usize::try_from(u64at(b, 8)).map_err(|_| (-7, "NSView pointer overflow".into()))
}

#[cfg_attr(not(any(test, target_os = "android")), allow(dead_code))]
pub(super) fn android_pointer(b: &[u8]) -> Result<usize> {
    window_descriptor_alpha(b)?;
    if u32at(b, 4) != 3 || u64at(b, 8) == 0 || u64at(b, 16) != 0 {
        return fail(
            -7,
            "expected Android ANativeWindow handle with zero display slot",
        );
    }
    usize::try_from(u64at(b, 8)).map_err(|_| (-7, "ANativeWindow pointer overflow".into()))
}

#[cfg_attr(not(target_os = "ios"), allow(dead_code))]
pub(super) fn uikit_pointer(b: &[u8]) -> Result<usize> {
    window_descriptor_alpha(b)?;
    if u32at(b, 4) != 2 || u64at(b, 8) == 0 || u64at(b, 16) != 0 {
        return fail(-7, "expected UIKit UIView handle with zero display slot");
    }
    usize::try_from(u64at(b, 8)).map_err(|_| (-7, "UIView pointer overflow".into()))
}

#[cfg_attr(not(any(test, target_os = "windows")), allow(dead_code))]
pub(super) fn win32_handles(b: &[u8]) -> Result<(isize, Option<isize>)> {
    let (hwnd, hinstance) = win32_handles_for_pointer::<usize>(b)?;
    Ok((hwnd as isize, hinstance.map(|value| value as isize)))
}

fn win32_handles_for_pointer<Pointer: TryFrom<u64>>(
    b: &[u8],
) -> Result<(Pointer, Option<Pointer>)> {
    window_descriptor_alpha(b)?;
    let hwnd = u64at(b, 8);
    let hinstance = u64at(b, 16);
    if u32at(b, 4) != 6 || hwnd == 0 {
        return fail(-7, "expected Win32 HWND handle (platform=6)");
    }
    let hwnd = Pointer::try_from(hwnd).map_err(|_| (-7, "HWND overflow".into()))?;
    let hinst_opt = if hinstance == 0 {
        None
    } else {
        Some(Pointer::try_from(hinstance).map_err(|_| (-7, "HINSTANCE overflow".into()))?)
    };
    Ok((hwnd, hinst_opt))
}

#[cfg_attr(not(any(test, target_os = "linux")), allow(dead_code))]
pub(super) fn xlib_handles(b: &[u8]) -> Result<(std::ffi::c_ulong, usize)> {
    xlib_handles_for_xid(b)
}

// Exercise 32-bit XIDs and pointers on hosts where the native types are wider.
fn xlib_handles_for_xid<Xid: TryFrom<u64>, Pointer: TryFrom<u64>>(
    b: &[u8],
) -> Result<(Xid, Pointer)> {
    window_descriptor_alpha(b)?;
    let window = u64at(b, 8);
    let display = u64at(b, 16);
    if u32at(b, 4) != 4 || window == 0 || display == 0 {
        return fail(
            -7,
            "expected Xlib Window+Display handle (platform=4) with nonzero handles",
        );
    }
    let window = Xid::try_from(window).map_err(|_| (-7, "Xlib Window XID overflow".into()))?;
    let display =
        Pointer::try_from(display).map_err(|_| (-7, "Xlib Display pointer overflow".into()))?;
    Ok((window, display))
}

#[cfg_attr(not(any(test, target_os = "linux")), allow(dead_code))]
pub(super) fn wayland_handles(b: &[u8]) -> Result<(usize, usize)> {
    wayland_handles_for_pointer(b)
}

fn wayland_handles_for_pointer<Pointer: TryFrom<u64>>(b: &[u8]) -> Result<(Pointer, Pointer)> {
    window_descriptor_alpha(b)?;
    let surface = u64at(b, 8);
    let display = u64at(b, 16);
    if u32at(b, 4) != 5 || surface == 0 || display == 0 {
        return fail(
            -7,
            "expected Wayland surface+display handle (platform=5) with nonzero handles",
        );
    }
    let surface =
        Pointer::try_from(surface).map_err(|_| (-7, "Wayland surface pointer overflow".into()))?;
    let display =
        Pointer::try_from(display).map_err(|_| (-7, "Wayland display pointer overflow".into()))?;
    Ok((surface, display))
}

pub(super) fn window_descriptor_alpha(b: &[u8]) -> Result<wgpu::CompositeAlphaMode> {
    if b.len() != WINDOW_DESCRIPTOR_SIZE || u32at(b, 0) != 2 {
        return fail(-7, "expected a 40-byte version 2 window descriptor");
    }
    if !(1..=255).contains(&u32at(b, 28)) {
        return fail(-7, "invalid window surface slot");
    }
    if u64at(b, 32) != 0 {
        return fail(-7, "nonzero reserved window bytes");
    }
    match u32at(b, 24) {
        0 => Ok(wgpu::CompositeAlphaMode::Opaque),
        1 => Ok(wgpu::CompositeAlphaMode::PreMultiplied),
        2 => Ok(wgpu::CompositeAlphaMode::PostMultiplied),
        _ => fail(-7, "invalid surface alpha mode"),
    }
}

fn configuration(
    caps: &wgpu::SurfaceCapabilities,
    w: u32,
    h: u32,
    alpha_mode: wgpu::CompositeAlphaMode,
) -> Result<wgpu::SurfaceConfiguration> {
    let format = [
        wgpu::TextureFormat::Bgra8Unorm,
        wgpu::TextureFormat::Rgba8Unorm,
    ]
    .into_iter()
    .find(|f| caps.formats.contains(f))
    .ok_or_else(|| (-8, "surface has no non-sRGB UNORM format".into()))?;
    if !caps.alpha_modes.contains(&alpha_mode) {
        return fail(-8, "requested surface alpha mode unavailable");
    }
    if !caps.present_modes.contains(&wgpu::PresentMode::Fifo)
        || !caps.usages.contains(wgpu::TextureUsages::RENDER_ATTACHMENT)
    {
        return fail(
            -8,
            format!(
                "surface does not support FIFO render attachments (alpha={:?} present={:?} usages={:?})",
                caps.alpha_modes, caps.present_modes, caps.usages
            ),
        );
    }
    Ok(wgpu::SurfaceConfiguration {
        color_space: Default::default(),
        usage: wgpu::TextureUsages::RENDER_ATTACHMENT,
        format,
        width: w,
        height: h,
        present_mode: wgpu::PresentMode::Fifo,
        desired_maximum_frame_latency: 2,
        alpha_mode,
        view_formats: vec![],
    })
}

pub(super) fn acquisition_failure(
    status: &wgpu::CurrentSurfaceTexture,
) -> Option<(i64, &'static str)> {
    use wgpu::CurrentSurfaceTexture::*;
    match status {
        Success(_) | Suboptimal(_) => None,
        Timeout => Some((-12, "surface acquisition timeout")),
        Occluded => Some((-13, "surface occluded")),
        Outdated => Some((-10, "surface outdated; reconfigured")),
        Lost => Some((-9, "surface lost; detach/attach required")),
        Validation => Some((-7, "surface acquisition validation failure")),
    }
}

#[cfg(target_os = "macos")]
#[link(name = "objc")]
extern "C" {
    fn objc_retain(object: *mut std::ffi::c_void) -> *mut std::ffi::c_void;
    fn objc_release(object: *mut std::ffi::c_void);
}
#[cfg(target_os = "macos")]
extern "C" {
    fn pthread_main_np() -> std::ffi::c_int;
}
#[cfg(target_os = "android")]
#[link(name = "android")]
extern "C" {
    fn ANativeWindow_acquire(window: *mut std::ffi::c_void);
    fn ANativeWindow_release(window: *mut std::ffi::c_void);
}
#[cfg(target_os = "ios")]
#[link(name = "objc")]
extern "C" {
    fn objc_retain(object: *mut std::ffi::c_void) -> *mut std::ffi::c_void;
    fn objc_release(object: *mut std::ffi::c_void);
    fn pthread_main_np() -> std::ffi::c_int;
}

#[cfg(target_os = "macos")]
pub(super) fn main_thread() -> Result<()> {
    if unsafe { pthread_main_np() } != 0 {
        return Ok(());
    }
    fail(
        -1,
        "AppKit surface operations require the macOS main thread",
    )
}
#[cfg(not(any(target_os = "macos", target_os = "ios")))]
pub(super) fn main_thread() -> Result<()> {
    Ok(())
}
#[cfg(target_os = "ios")]
pub(super) fn main_thread() -> Result<()> {
    if unsafe { pthread_main_np() } != 0 {
        Ok(())
    } else {
        fail(-1, "UIKit surface operations require the iOS main thread")
    }
}
#[cfg(target_os = "macos")]
struct AppKitView(usize);
#[cfg(target_os = "macos")]
impl Drop for AppKitView {
    fn drop(&mut self) {
        unsafe {
            objc_release(self.0 as *mut std::ffi::c_void);
        }
    }
}
#[cfg(target_os = "android")]
struct AndroidWindow(usize);
#[cfg(target_os = "android")]
impl Drop for AndroidWindow {
    fn drop(&mut self) {
        unsafe {
            ANativeWindow_release(self.0 as *mut std::ffi::c_void);
        }
    }
}
#[cfg(target_os = "ios")]
struct UIKitView(usize);
#[cfg(target_os = "ios")]
impl Drop for UIKitView {
    fn drop(&mut self) {
        unsafe {
            objc_release(self.0 as *mut std::ffi::c_void);
        }
    }
}
impl WindowSurface {
    pub fn new(
        instance: &wgpu::Instance,
        adapter: &wgpu::Adapter,
        w: u32,
        h: u32,
        b: &[u8],
    ) -> Result<Self> {
        let alpha = window_descriptor_alpha(b)?;
        #[cfg(target_os = "macos")]
        {
            let pointer = appkit_pointer(b)?;
            main_thread()?;
            // SAFETY: the ABI caller supplies a live NSView on the AppKit main
            // thread. Retain it before constructing raw handles; the stored owner
            // outlives Surface<'static> and every acquired frame guard.
            let retained = unsafe { objc_retain(pointer as *mut std::ffi::c_void) };
            let retained = std::ptr::NonNull::new(retained)
                .ok_or_else(|| (-1, "NSView retain failed".into()))?;
            let view = AppKitView(retained.as_ptr() as usize);
            let target = wgpu::SurfaceTargetUnsafe::RawHandle {
                raw_display_handle: Some(raw_window_handle::RawDisplayHandle::AppKit(
                    raw_window_handle::AppKitDisplayHandle::new(),
                )),
                raw_window_handle: raw_window_handle::RawWindowHandle::AppKit(
                    raw_window_handle::AppKitWindowHandle::new(retained),
                ),
            };
            let surface = unsafe { instance.create_surface_unsafe(target) }
                .map_err(|e| (-5, e.to_string()))?;
            let config = configuration(&surface.get_capabilities(adapter), w, h, alpha)?;
            Ok(Self {
                surface,
                config,
                _view: view,
            })
        }
        #[cfg(target_os = "android")]
        {
            let pointer = android_pointer(b)?;
            let raw = std::ptr::NonNull::new(pointer as *mut std::ffi::c_void)
                .ok_or_else(|| (-7, "null ANativeWindow pointer".into()))?;
            // SAFETY: the ABI caller supplies a live ANativeWindow* (e.g. from SDL3).
            // Acquire an NDK reference before constructing raw handles so the stored
            // owner outlives Surface<'static> and every acquired frame guard.
            unsafe { ANativeWindow_acquire(raw.as_ptr()) };
            let window = AndroidWindow(pointer);
            let target = wgpu::SurfaceTargetUnsafe::RawHandle {
                raw_display_handle: Some(raw_window_handle::RawDisplayHandle::Android(
                    raw_window_handle::AndroidDisplayHandle::new(),
                )),
                raw_window_handle: raw_window_handle::RawWindowHandle::AndroidNdk(
                    raw_window_handle::AndroidNdkWindowHandle::new(raw),
                ),
            };
            let surface = unsafe { instance.create_surface_unsafe(target) }
                .map_err(|e| (-5, e.to_string()))?;
            let config = configuration(&surface.get_capabilities(adapter), w, h, alpha)?;
            Ok(Self {
                surface,
                config,
                _window: window,
            })
        }
        #[cfg(target_os = "ios")]
        {
            let pointer = uikit_pointer(b)?;
            main_thread()?;
            let retained = unsafe { objc_retain(pointer as *mut std::ffi::c_void) };
            let retained = std::ptr::NonNull::new(retained)
                .ok_or_else(|| (-1, "UIView retain failed".into()))?;
            let view = UIKitView(retained.as_ptr() as usize);
            let target = wgpu::SurfaceTargetUnsafe::RawHandle {
                raw_display_handle: Some(raw_window_handle::RawDisplayHandle::UiKit(
                    raw_window_handle::UiKitDisplayHandle::new(),
                )),
                raw_window_handle: raw_window_handle::RawWindowHandle::UiKit(
                    raw_window_handle::UiKitWindowHandle::new(retained),
                ),
            };
            let surface = unsafe { instance.create_surface_unsafe(target) }
                .map_err(|e| (-5, e.to_string()))?;
            let config = configuration(&surface.get_capabilities(adapter), w, h, alpha)?;
            Ok(Self {
                surface,
                config,
                _view: view,
            })
        }
        #[cfg(target_os = "windows")]
        {
            let (hwnd, hinstance) = win32_handles(b)?;
            let hwnd =
                std::num::NonZeroIsize::new(hwnd).ok_or_else(|| (-7, "null Win32 HWND".into()))?;
            let mut win_handle = raw_window_handle::Win32WindowHandle::new(hwnd);
            win_handle.hinstance = hinstance.and_then(std::num::NonZeroIsize::new);
            let target = wgpu::SurfaceTargetUnsafe::RawHandle {
                raw_display_handle: Some(raw_window_handle::RawDisplayHandle::Windows(
                    raw_window_handle::WindowsDisplayHandle::new(),
                )),
                raw_window_handle: raw_window_handle::RawWindowHandle::Win32(win_handle),
            };
            let surface = unsafe { instance.create_surface_unsafe(target) }
                .map_err(|e| (-5, e.to_string()))?;
            let config = configuration(&surface.get_capabilities(adapter), w, h, alpha)?;
            Ok(Self { surface, config })
        }
        #[cfg(target_os = "linux")]
        {
            let platform = u32at(b, 4);
            let target = match platform {
                4 => {
                    let (window, display) = xlib_handles(b)?;
                    let display = std::ptr::NonNull::new(display as *mut std::ffi::c_void);
                    wgpu::SurfaceTargetUnsafe::RawHandle {
                        raw_display_handle: Some(raw_window_handle::RawDisplayHandle::Xlib(
                            raw_window_handle::XlibDisplayHandle::new(display, 0),
                        )),
                        raw_window_handle: raw_window_handle::RawWindowHandle::Xlib(
                            raw_window_handle::XlibWindowHandle::new(window),
                        ),
                    }
                }
                5 => {
                    let (surface_ptr, display_ptr) = wayland_handles(b)?;
                    let surface_nn = std::ptr::NonNull::new(surface_ptr as *mut std::ffi::c_void)
                        .ok_or_else(|| (-7, "null Wayland surface".into()))?;
                    let display_nn = std::ptr::NonNull::new(display_ptr as *mut std::ffi::c_void)
                        .ok_or_else(|| (-7, "null Wayland display".into()))?;
                    wgpu::SurfaceTargetUnsafe::RawHandle {
                        raw_display_handle: Some(raw_window_handle::RawDisplayHandle::Wayland(
                            raw_window_handle::WaylandDisplayHandle::new(display_nn),
                        )),
                        raw_window_handle: raw_window_handle::RawWindowHandle::Wayland(
                            raw_window_handle::WaylandWindowHandle::new(surface_nn),
                        ),
                    }
                }
                _ => return fail(-7, "expected Linux Xlib (4) or Wayland (5) platform"),
            };
            let surface = unsafe { instance.create_surface_unsafe(target) }
                .map_err(|e| (-5, e.to_string()))?;
            let config = configuration(&surface.get_capabilities(adapter), w, h, alpha)?;
            Ok(Self { surface, config })
        }
        #[cfg(not(any(
            target_os = "macos",
            target_os = "ios",
            target_os = "android",
            target_os = "windows",
            target_os = "linux"
        )))]
        {
            let _ = (instance, adapter, w, h, b, alpha);
            fail(
                -8,
                "SURF_WINDOW is implemented only for macOS AppKit, iOS UIKit, Android ANativeWindow, Windows Win32, and Linux Xlib/Wayland",
            )
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn window_descriptor(platform: u32, object: u64, display: u64) -> [u8; WINDOW_DESCRIPTOR_SIZE] {
        let mut b = [0; WINDOW_DESCRIPTOR_SIZE];
        b[..4].copy_from_slice(&2u32.to_le_bytes());
        b[4..8].copy_from_slice(&platform.to_le_bytes());
        b[8..16].copy_from_slice(&object.to_le_bytes());
        b[16..24].copy_from_slice(&display.to_le_bytes());
        b[28] = 1;
        b
    }

    #[test]
    fn appkit_handle_validation_without_display() {
        let b = window_descriptor(1, 1234, 0);
        assert_eq!(appkit_pointer(&b).unwrap(), 1234);
        assert_eq!(
            appkit_pointer(&window_descriptor(2, 1234, 0))
                .unwrap_err()
                .0,
            -7
        );
        assert_eq!(
            appkit_pointer(&window_descriptor(1, 0, 0)).unwrap_err().0,
            -7
        );
        assert_eq!(
            appkit_pointer(&window_descriptor(1, 1234, 1))
                .unwrap_err()
                .0,
            -7
        );
        println!(
            "{}",
            r#"W0A_CHECK {"check":"window_handle_validation","status":"pass","cases":4,"display_attached":false}"#
        );
    }

    #[test]
    fn android_and_uikit_handle_validation_without_display() {
        for (platform, parse) in [
            (3, android_pointer as fn(&[u8]) -> Result<usize>),
            (2, uikit_pointer),
        ] {
            assert_eq!(
                parse(&window_descriptor(platform, 0x1234_5678, 0)).unwrap(),
                0x1234_5678
            );
            assert_eq!(
                parse(&window_descriptor(1, 0x1234_5678, 0)).unwrap_err().0,
                -7
            );
            assert_eq!(parse(&window_descriptor(platform, 0, 0)).unwrap_err().0, -7);
            assert_eq!(
                parse(&window_descriptor(platform, 0x1234_5678, 1))
                    .unwrap_err()
                    .0,
                -7
            );
        }
    }

    #[test]
    fn win32_handle_validation_without_display() {
        let b = window_descriptor(6, 0x0001_0203, 0x0040_0000);
        assert_eq!(win32_handles(&b).unwrap(), (0x0001_0203, Some(0x0040_0000)));
        assert_eq!(
            win32_handles(&window_descriptor(6, 0x0001_0203, 0)).unwrap(),
            (0x0001_0203, None)
        );
        assert_eq!(
            win32_handles(&window_descriptor(1, 0x0001_0203, 0))
                .unwrap_err()
                .0,
            -7
        );
        assert_eq!(
            win32_handles(&window_descriptor(6, 0, 0)).unwrap_err().0,
            -7
        );
    }

    #[test]
    fn win32_handle_width() {
        let max = u64::from(u32::MAX);
        let mut b = window_descriptor(6, max, max);
        b[24] = 2;
        b[28] = 255;
        assert_eq!(
            window_descriptor_alpha(&b).unwrap(),
            wgpu::CompositeAlphaMode::PostMultiplied
        );
        assert_eq!(
            win32_handles_for_pointer::<u32>(&b).unwrap(),
            (u32::MAX, Some(u32::MAX))
        );
        assert_eq!(
            win32_handles(&b).unwrap(),
            (u32::MAX as isize, Some(u32::MAX as isize))
        );
        for (hwnd, hinstance) in [(max + 1, max), (max, max + 1)] {
            assert_eq!(
                win32_handles_for_pointer::<u32>(&window_descriptor(6, hwnd, hinstance))
                    .unwrap_err()
                    .0,
                -7
            );
        }
        let high_bit = 0x8000_0000_0000_0001u64;
        let high = window_descriptor(6, high_bit, high_bit);
        if usize::BITS == 64 {
            assert_eq!(
                win32_handles(&high).unwrap(),
                (high_bit as isize, Some(high_bit as isize))
            );
        } else {
            assert_eq!(win32_handles(&high).unwrap_err().0, -7);
        }
    }

    #[test]
    fn window_descriptor_validates_version_size_alpha_slot_and_reserved_bytes() {
        let b = window_descriptor(1, 1234, 0);
        assert_eq!(appkit_pointer(&b[..39]).unwrap_err().0, -7);
        let mut version_one = b;
        version_one[0] = 1;
        version_one[28] = 0;
        assert_eq!(appkit_pointer(&version_one[..32]).unwrap_err().0, -7);
        assert_eq!(appkit_pointer(&version_one).unwrap_err().0, -7);

        for (offset, value) in [
            (24, 3),
            (28, 0),
            (29, 1),
            (30, 1),
            (31, 1),
            (32, 1),
            (39, 1),
        ] {
            let mut invalid = b;
            invalid[offset] = value;
            assert_eq!(appkit_pointer(&invalid).unwrap_err().0, -7);
        }
    }

    #[test]
    fn opaque_unorm_configuration_without_display() {
        let mut caps = wgpu::SurfaceCapabilities {
            format_capabilities: vec![],
            formats: vec![
                wgpu::TextureFormat::Bgra8UnormSrgb,
                wgpu::TextureFormat::Bgra8Unorm,
            ],
            present_modes: vec![wgpu::PresentMode::Fifo],
            alpha_modes: vec![wgpu::CompositeAlphaMode::Opaque],
            usages: wgpu::TextureUsages::RENDER_ATTACHMENT,
        };
        let c = configuration(&caps, 320, 200, wgpu::CompositeAlphaMode::Opaque).unwrap();
        assert_eq!(c.format, wgpu::TextureFormat::Bgra8Unorm);
        assert_eq!(c.width, 320);
        assert_eq!(c.height, 200);
        assert_eq!(c.alpha_mode, wgpu::CompositeAlphaMode::Opaque);
        caps.formats = vec![wgpu::TextureFormat::Bgra8UnormSrgb];
        assert_eq!(
            configuration(&caps, 1, 1, wgpu::CompositeAlphaMode::Opaque)
                .unwrap_err()
                .0,
            -8
        );
        caps.formats = vec![wgpu::TextureFormat::Rgba8Unorm];
        caps.alpha_modes.clear();
        assert_eq!(
            configuration(&caps, 1, 1, wgpu::CompositeAlphaMode::Opaque)
                .unwrap_err()
                .0,
            -8
        );
        println!(
            "{}",
            r#"W0A_CHECK {"check":"window_configuration_policy","status":"pass","cases":3,"display_attached":false}"#
        );
    }
    #[test]
    fn metal_transparency_requires_premultiplied_support() {
        use wgpu::CompositeAlphaMode::{PostMultiplied, PreMultiplied};
        let caps = wgpu::SurfaceCapabilities {
            formats: vec![wgpu::TextureFormat::Bgra8Unorm],
            present_modes: vec![wgpu::PresentMode::Fifo],
            alpha_modes: vec![PreMultiplied],
            ..Default::default()
        };
        let config = configuration(&caps, 1, 1, PreMultiplied).unwrap();
        assert_eq!(config.alpha_mode, PreMultiplied);
        assert_eq!(
            configuration(&caps, 1, 1, PostMultiplied).unwrap_err().0,
            -8
        );
    }

    #[test]
    fn acquisition_refusals_without_display() {
        use wgpu::CurrentSurfaceTexture::*;
        for (status, code) in [
            (Timeout, -12),
            (Occluded, -13),
            (Lost, -9),
            (Outdated, -10),
            (Validation, -7),
        ] {
            assert_eq!(acquisition_failure(&status).unwrap().0, code);
        }
        println!(
            "{}",
            r#"W0A_CHECK {"check":"window_acquisition_policy","status":"pass","cases":5,"real_window_e2e":"W2-demo-gated"}"#
        );
    }
    #[test]
    fn linux_xlib_and_wayland_handles() {
        let max = u64::from(u32::MAX);
        let mut xlib = window_descriptor(4, max, 0x7f00_5678);
        xlib[24] = 1;
        xlib[28] = 2;
        assert_eq!(
            window_descriptor_alpha(&xlib).unwrap(),
            wgpu::CompositeAlphaMode::PreMultiplied
        );
        assert_eq!(xlib_handles(&xlib).unwrap(), (u32::MAX.into(), 0x7f00_5678));
        assert_eq!(
            xlib_handles_for_xid::<u32, usize>(&xlib).unwrap().0,
            u32::MAX
        );
        assert_eq!(
            xlib_handles(&window_descriptor(4, max, 0)).unwrap_err().0,
            -7
        );
        let overflow_xid = window_descriptor(4, max + 1, 0x7f00_5678);
        assert_eq!(
            xlib_handles_for_xid::<u32, usize>(&overflow_xid)
                .unwrap_err()
                .0,
            -7
        );
        if std::ffi::c_ulong::BITS == 32 {
            assert_eq!(xlib_handles(&overflow_xid).unwrap_err().0, -7);
        }
        let overflow_display = window_descriptor(4, max, max + 1);
        assert_eq!(
            xlib_handles_for_xid::<u32, u32>(&overflow_display)
                .unwrap_err()
                .0,
            -7
        );

        let wayland = window_descriptor(5, 0x1000_2001, 0x3000_4001);
        assert_eq!(
            window_descriptor_alpha(&wayland).unwrap(),
            wgpu::CompositeAlphaMode::Opaque
        );
        assert_eq!(
            wayland_handles(&wayland).unwrap(),
            (0x1000_2001, 0x3000_4001)
        );
        assert_eq!(wayland_handles(&xlib).unwrap_err().0, -7);
        assert_eq!(xlib_handles(&wayland).unwrap_err().0, -7);
        for offset in [8, 16] {
            let mut bad = wayland;
            bad[offset..offset + 8].fill(0);
            assert_eq!(wayland_handles(&bad).unwrap_err().0, -7);
            bad[offset..offset + 8].copy_from_slice(&(max + 1).to_le_bytes());
            assert_eq!(wayland_handles_for_pointer::<u32>(&bad).unwrap_err().0, -7);
        }
    }

    #[test]
    fn layout2_inherit_only_alpha_returns_minus_8() {
        let caps = wgpu::SurfaceCapabilities {
            format_capabilities: vec![],
            formats: vec![wgpu::TextureFormat::Rgba8Unorm],
            present_modes: vec![wgpu::PresentMode::Fifo],
            alpha_modes: vec![wgpu::CompositeAlphaMode::Inherit],
            usages: wgpu::TextureUsages::RENDER_ATTACHMENT,
        };
        assert_eq!(
            configuration(&caps, 320, 200, wgpu::CompositeAlphaMode::Opaque)
                .unwrap_err()
                .0,
            -8
        );
    }
}
