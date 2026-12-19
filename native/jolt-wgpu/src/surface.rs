//! Platform window ownership and display-independent surface policy.
//!
//! `SURF_WINDOW` handle descriptor layout (32 bytes, little-endian, per
//! `docs/design/dao.postgraphics.wgpu.md` §5.4):
//! - bytes `0..4`:   `u32 version`  (must be `1`)
//! - bytes `4..8`:   `u32 platform` (`1` = macOS AppKit `NSView*`, `2` = iOS UIKit `UIView*`,
//!   `3` = Android `ANativeWindow*`, `4` = Xlib, `5` = Wayland,
//!   `6` = Windows Win32 `HWND` + optional `HINSTANCE`)
//! - bytes `8..16`:  `u64 object`   (nonzero native pointer/handle bits)
//! - bytes `16..24`: `u64 display`  (must be `0` for AppKit/UIKit/Android; optional `HINSTANCE` for Win32)
//! - bytes `24..32`: `u64 reserved` (must be `0`)
//!
//! Layout 2 retains the platform, window and display fields. It instead
//! carries alpha mode at `24..28`, surface slot at `28..32`, and reserved
//! zero bytes at `32..40`.
use super::*;

pub(super) struct WindowSurface {
    // Drop the surface before releasing the retained view/window it was created from.
    pub surface: wgpu::Surface<'static>,
    pub config: wgpu::SurfaceConfiguration,
    #[allow(dead_code)] // Read only by the isolated layout-2 seam.
    pub lost: bool,
    #[cfg(target_os = "macos")]
    _view: AppKitView,
    #[cfg(target_os = "ios")]
    _view: UIKitView,
    #[cfg(target_os = "android")]
    _window: AndroidWindow,
}

#[cfg_attr(not(any(test, target_os = "macos")), allow(dead_code))]
pub(super) fn appkit_pointer(b: &[u8]) -> Result<usize> {
    descriptor(b, 32)?;
    if u32at(b, 4) != 1 || u64at(b, 8) == 0 || u64at(b, 16) != 0 || u64at(b, 24) != 0 {
        return fail(
            -7,
            "expected AppKit NSView handle with zero display/reserved slots",
        );
    }
    usize::try_from(u64at(b, 8)).map_err(|_| (-7, "NSView pointer overflow".into()))
}

#[cfg_attr(not(any(test, target_os = "android")), allow(dead_code))]
pub(super) fn android_pointer(b: &[u8]) -> Result<usize> {
    descriptor(b, 32)?;
    if u32at(b, 4) != 3 || u64at(b, 8) == 0 || u64at(b, 16) != 0 || u64at(b, 24) != 0 {
        return fail(
            -7,
            "expected Android ANativeWindow handle with zero display/reserved slots",
        );
    }
    usize::try_from(u64at(b, 8)).map_err(|_| (-7, "ANativeWindow pointer overflow".into()))
}

#[cfg_attr(not(target_os = "ios"), allow(dead_code))]
pub(super) fn uikit_pointer(b: &[u8]) -> Result<usize> {
    descriptor(b, 32)?;
    if u32at(b, 4) != 2 || u64at(b, 8) == 0 || u64at(b, 16) != 0 || u64at(b, 24) != 0 {
        return fail(
            -7,
            "expected UIKit UIView handle with zero display/reserved slots",
        );
    }
    usize::try_from(u64at(b, 8)).map_err(|_| (-7, "UIView pointer overflow".into()))
}

#[cfg_attr(not(any(test, target_os = "windows")), allow(dead_code))]
pub(super) fn win32_handles(b: &[u8]) -> Result<(isize, Option<isize>)> {
    descriptor(b, 32)?;
    let hwnd = u64at(b, 8);
    let hinstance = u64at(b, 16);
    if u32at(b, 4) != 6 || hwnd == 0 || u64at(b, 24) != 0 {
        return fail(
            -7,
            "expected Win32 HWND handle (platform=6) with zero reserved slot",
        );
    }
    let hwnd_isize = hwnd as isize;
    if hwnd_isize == 0 {
        return fail(-7, "invalid zero Win32 HWND");
    }
    let hinst_opt = if hinstance == 0 {
        None
    } else {
        Some(hinstance as isize)
    };
    Ok((hwnd_isize, hinst_opt))
}

#[cfg_attr(not(any(test, target_os = "linux")), allow(dead_code))]
pub(super) fn xlib_handles(b: &[u8]) -> Result<(std::ffi::c_ulong, usize)> {
    descriptor(b, 32)?;
    let window = u64at(b, 8);
    let display = u64at(b, 16);
    if u32at(b, 4) != 4 || window == 0 || display == 0 || u64at(b, 24) != 0 {
        return fail(
            -7,
            "expected Xlib Window+Display handle (platform=4) with nonzero handles and zero reserved slot",
        );
    }
    let window =
        std::ffi::c_ulong::try_from(window).map_err(|_| (-7, "Xlib Window XID overflow".into()))?;
    let display =
        usize::try_from(display).map_err(|_| (-7, "Xlib Display pointer overflow".into()))?;
    Ok((window, display))
}

#[cfg_attr(not(any(test, target_os = "linux")), allow(dead_code))]
pub(super) fn wayland_handles(b: &[u8]) -> Result<(usize, usize)> {
    descriptor(b, 32)?;
    let surface = u64at(b, 8);
    let display = u64at(b, 16);
    if u32at(b, 4) != 5 || surface == 0 || display == 0 || u64at(b, 24) != 0 {
        return fail(
            -7,
            "expected Wayland surface+display handle (platform=5) with nonzero handles and zero reserved slot",
        );
    }
    let surface =
        usize::try_from(surface).map_err(|_| (-7, "Wayland surface pointer overflow".into()))?;
    let display =
        usize::try_from(display).map_err(|_| (-7, "Wayland display pointer overflow".into()))?;
    Ok((surface, display))
}

pub(super) fn normalize_window_descriptor<'a>(
    b: &'a [u8],
    legacy: &'a mut [u8; 32],
) -> Result<(&'a [u8], Option<wgpu::CompositeAlphaMode>)> {
    if b.len() == 40 && u32at(b, 0) == 2 {
        let alpha = match u32at(b, 24) {
            0 => wgpu::CompositeAlphaMode::Opaque,
            1 => wgpu::CompositeAlphaMode::PreMultiplied,
            2 => wgpu::CompositeAlphaMode::PostMultiplied,
            _ => return fail(-7, "invalid surface alpha mode"),
        };
        legacy[..24].copy_from_slice(&b[..24]);
        legacy[..4].copy_from_slice(&1u32.to_le_bytes());
        Ok((legacy.as_slice(), Some(alpha)))
    } else {
        Ok((b, None))
    }
}

fn configuration(
    caps: &wgpu::SurfaceCapabilities,
    w: u32,
    h: u32,
    requested_alpha: Option<wgpu::CompositeAlphaMode>,
) -> Result<wgpu::SurfaceConfiguration> {
    let format = [
        wgpu::TextureFormat::Bgra8Unorm,
        wgpu::TextureFormat::Rgba8Unorm,
    ]
    .into_iter()
    .find(|f| caps.formats.contains(f))
    .ok_or_else(|| (-8, "surface has no non-sRGB UNORM format".into()))?;
    let alpha_mode = if let Some(requested) = requested_alpha {
        if !caps.alpha_modes.contains(&requested) {
            return fail(-8, "requested surface alpha mode unavailable");
        }
        requested
    } else if caps.alpha_modes.contains(&wgpu::CompositeAlphaMode::Opaque) {
        wgpu::CompositeAlphaMode::Opaque
    } else if cfg!(target_os = "android")
        && caps
            .alpha_modes
            .contains(&wgpu::CompositeAlphaMode::Inherit)
    {
        // Android Vulkan surfaces (VK_KHR_android_surface / SurfaceFlinger) commonly
        // advertise INHERIT rather than OPAQUE; opacity is controlled by the native window.
        wgpu::CompositeAlphaMode::Inherit
    } else {
        return fail(
            -8,
            format!(
                "surface does not support opaque FIFO render attachments (alpha={:?} present={:?} usages={:?})",
                caps.alpha_modes, caps.present_modes, caps.usages
            ),
        );
    };
    if !caps.present_modes.contains(&wgpu::PresentMode::Fifo)
        || !caps.usages.contains(wgpu::TextureUsages::RENDER_ATTACHMENT)
    {
        return fail(
            -8,
            format!(
                "surface does not support opaque FIFO render attachments (alpha={:?} present={:?} usages={:?})",
                caps.alpha_modes, caps.present_modes, caps.usages
            ),
        );
    }
    Ok(wgpu::SurfaceConfiguration {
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
        let mut legacy = [0; 32];
        let (b, alpha) = normalize_window_descriptor(b, &mut legacy)?;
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
                lost: false,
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
                lost: false,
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
                lost: false,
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
            Ok(Self {
                surface,
                config,
                lost: false,
            })
        }
        #[cfg(target_os = "linux")]
        {
            let platform = if b.len() >= 8 { u32at(b, 4) } else { 0 };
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
            Ok(Self {
                surface,
                config,
                lost: false,
            })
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
    #[cfg(any(
        test,
        target_os = "windows",
        feature = "legacy-abi",
        feature = "test-readback",
        feature = "legacy-headless-readback"
    ))]
    pub fn format_code(&self) -> u8 {
        match self.config.format {
            wgpu::TextureFormat::Rgba8Unorm => 1,
            wgpu::TextureFormat::Bgra8Unorm => 2,
            _ => unreachable!("validated UNORM surface format"),
        }
    }
}

/// Holds the acquired texture through encode/submit, and clears its registry
/// clone on every error/unwind path before the backend frame is discarded.
#[cfg(any(
    test,
    target_os = "windows",
    feature = "legacy-abi",
    feature = "test-readback",
    feature = "legacy-headless-readback"
))]
pub(super) struct AcquiredFrame<'a> {
    pub context: &'a mut Context,
    pub texture: Option<wgpu::SurfaceTexture>,
    pub suboptimal: bool,
}
#[cfg(any(
    test,
    target_os = "windows",
    feature = "legacy-abi",
    feature = "test-readback",
    feature = "legacy-headless-readback"
))]
impl Drop for AcquiredFrame<'_> {
    fn drop(&mut self) {
        if self.texture.is_some() {
            self.context.target = None;
        }
    }
}
#[cfg(any(
    test,
    target_os = "windows",
    feature = "legacy-abi",
    feature = "test-readback",
    feature = "legacy-headless-readback"
))]
impl AcquiredFrame<'_> {
    pub fn present(mut self, req: u64) -> Result<i64> {
        if let Some(texture) = self.texture.take() {
            self.context.target = None;
            let scope = self
                .context
                .device
                .push_error_scope(wgpu::ErrorFilter::Validation);
            texture.present();
            Context::check(scope, -7)?;
        }
        self.context.record_presented(req);
        if self.suboptimal {
            // Presentation already succeeded: never return a retryable failure or
            // acknowledge it twice if the following reconfigure fails.
            if let Err((code, msg)) = self.context.reconfigure_window() {
                lock(&self.context.async_facts).error(self.context.epoch, code as i32, &msg);
            }
        }
        Ok(0)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn appkit_handle_validation_without_display() {
        let mut b = 1u32.to_le_bytes().to_vec();
        b.extend(1u32.to_le_bytes());
        b.extend(1234u64.to_le_bytes());
        b.resize(32, 0);
        assert_eq!(appkit_pointer(&b).unwrap(), 1234);
        for offset in [0, 4, 8, 16, 24] {
            let mut invalid = b.clone();
            invalid[offset] = if offset == 0 || offset == 4 || offset == 8 {
                0
            } else {
                1
            };
            if offset == 8 {
                invalid[8..16].fill(0);
            }
            assert_eq!(appkit_pointer(&invalid).unwrap_err().0, -7);
        }
        assert_eq!(appkit_pointer(&b[..31]).unwrap_err().0, -7);
        println!(
            "{}",
            r#"W0A_CHECK {"check":"window_handle_validation","status":"pass","cases":7,"display_attached":false}"#
        );
    }
    #[test]
    fn android_handle_validation_without_display() {
        let mut b = 1u32.to_le_bytes().to_vec();
        b.extend(3u32.to_le_bytes());
        b.extend(0x1234_5678u64.to_le_bytes());
        b.resize(32, 0);
        assert_eq!(android_pointer(&b).unwrap(), 0x1234_5678);
        // AppKit descriptor must reject Android platform tag and vice versa.
        assert_eq!(appkit_pointer(&b).unwrap_err().0, -7);
        for offset in [0, 4, 8, 16, 24] {
            let mut invalid = b.clone();
            invalid[offset] = if offset == 0 || offset == 4 || offset == 8 {
                0
            } else {
                1
            };
            if offset == 8 {
                invalid[8..16].fill(0);
            }
            assert_eq!(android_pointer(&invalid).unwrap_err().0, -7);
        }
        assert_eq!(android_pointer(&b[..31]).unwrap_err().0, -7);
    }
    #[test]
    fn win32_handle_validation_without_display() {
        let mut b = 1u32.to_le_bytes().to_vec();
        b.extend(6u32.to_le_bytes());
        b.extend(0x0001_0203u64.to_le_bytes());
        b.extend(0x0040_0000u64.to_le_bytes());
        b.resize(32, 0);
        assert_eq!(win32_handles(&b).unwrap(), (0x0001_0203, Some(0x0040_0000)));
        let mut zero_hinst = b.clone();
        zero_hinst[16..24].fill(0);
        assert_eq!(win32_handles(&zero_hinst).unwrap(), (0x0001_0203, None));
        for offset in [0, 4, 8, 24] {
            let mut invalid = b.clone();
            invalid[offset] = if offset == 24 { 1 } else { 0 };
            if offset == 8 {
                invalid[8..16].fill(0);
            }
            assert_eq!(win32_handles(&invalid).unwrap_err().0, -7);
        }
        assert_eq!(win32_handles(&b[..31]).unwrap_err().0, -7);
    }
    #[test]
    fn opaque_unorm_configuration_without_display() {
        let mut caps = wgpu::SurfaceCapabilities {
            formats: vec![
                wgpu::TextureFormat::Bgra8UnormSrgb,
                wgpu::TextureFormat::Bgra8Unorm,
            ],
            present_modes: vec![wgpu::PresentMode::Fifo],
            alpha_modes: vec![wgpu::CompositeAlphaMode::Opaque],
            usages: wgpu::TextureUsages::RENDER_ATTACHMENT,
        };
        let c = configuration(&caps, 320, 200, None).unwrap();
        assert_eq!(c.format, wgpu::TextureFormat::Bgra8Unorm);
        assert_eq!(c.width, 320);
        assert_eq!(c.height, 200);
        assert_eq!(c.alpha_mode, wgpu::CompositeAlphaMode::Opaque);
        caps.formats = vec![wgpu::TextureFormat::Bgra8UnormSrgb];
        assert_eq!(configuration(&caps, 1, 1, None).unwrap_err().0, -8);
        caps.formats = vec![wgpu::TextureFormat::Rgba8Unorm];
        caps.alpha_modes.clear();
        assert_eq!(configuration(&caps, 1, 1, None).unwrap_err().0, -8);
        println!(
            "{}",
            r#"W0A_CHECK {"check":"window_configuration_policy","status":"pass","cases":3,"display_attached":false}"#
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
    fn linux_xlib_and_wayland_handles_32b_and_40b() {
        let mut x32 = 1u32.to_le_bytes().to_vec();
        x32.extend(4u32.to_le_bytes());
        x32.extend(0x0040_0001u64.to_le_bytes());
        x32.extend(0x7f00_1234u64.to_le_bytes());
        x32.resize(32, 0);
        assert_eq!(xlib_handles(&x32).unwrap(), (0x0040_0001, 0x7f00_1234));
        assert_eq!(wayland_handles(&x32).unwrap_err().0, -7);
        let mut bad_disp = x32.clone();
        bad_disp[16..24].fill(0);
        assert_eq!(xlib_handles(&bad_disp).unwrap_err().0, -7);
        let mut x40 = 2u32.to_le_bytes().to_vec();
        x40.extend(4u32.to_le_bytes());
        x40.extend(0x0040_0002u64.to_le_bytes());
        x40.extend(0x7f00_5678u64.to_le_bytes());
        x40.extend(1u32.to_le_bytes());
        x40.extend(2u32.to_le_bytes());
        x40.extend(0u64.to_le_bytes());
        let mut legacy = [0u8; 32];
        let (norm, alpha) = normalize_window_descriptor(&x40, &mut legacy).unwrap();
        assert_eq!(alpha, Some(wgpu::CompositeAlphaMode::PreMultiplied));
        assert_eq!(xlib_handles(norm).unwrap(), (0x0040_0002, 0x7f00_5678));
        let mut w32 = 1u32.to_le_bytes().to_vec();
        w32.extend(5u32.to_le_bytes());
        w32.extend(0x1000_2000u64.to_le_bytes());
        w32.extend(0x3000_4000u64.to_le_bytes());
        w32.resize(32, 0);
        assert_eq!(wayland_handles(&w32).unwrap(), (0x1000_2000, 0x3000_4000));
        assert_eq!(xlib_handles(&w32).unwrap_err().0, -7);
        let mut w40 = 2u32.to_le_bytes().to_vec();
        w40.extend(5u32.to_le_bytes());
        w40.extend(0x1000_2001u64.to_le_bytes());
        w40.extend(0x3000_4001u64.to_le_bytes());
        w40.extend(0u32.to_le_bytes());
        w40.extend(1u32.to_le_bytes());
        w40.extend(0u64.to_le_bytes());
        let (norm_w, alpha_w) = normalize_window_descriptor(&w40, &mut legacy).unwrap();
        assert_eq!(alpha_w, Some(wgpu::CompositeAlphaMode::Opaque));
        assert_eq!(wayland_handles(norm_w).unwrap(), (0x1000_2001, 0x3000_4001));
    }
    #[test]
    fn layout2_inherit_only_alpha_returns_minus_8() {
        let caps = wgpu::SurfaceCapabilities {
            formats: vec![wgpu::TextureFormat::Rgba8Unorm],
            present_modes: vec![wgpu::PresentMode::Fifo],
            alpha_modes: vec![wgpu::CompositeAlphaMode::Inherit],
            usages: wgpu::TextureUsages::RENDER_ATTACHMENT,
        };
        assert_eq!(
            configuration(&caps, 320, 200, Some(wgpu::CompositeAlphaMode::Opaque))
                .unwrap_err()
                .0,
            -8
        );
    }
}
