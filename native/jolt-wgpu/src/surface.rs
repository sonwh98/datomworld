//! AppKit ownership and display-independent surface policy.
use super::*;

pub(super) struct WindowSurface {
    // Drop the surface before releasing the retained view it was created from.
    pub surface: wgpu::Surface<'static>,
    pub config: wgpu::SurfaceConfiguration,
    pub lost: bool,
    #[cfg(target_os = "macos")]
    _view: AppKitView,
}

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

pub(super) fn configuration(
    caps: &wgpu::SurfaceCapabilities,
    w: u32,
    h: u32,
) -> Result<wgpu::SurfaceConfiguration> {
    let format = [
        wgpu::TextureFormat::Bgra8Unorm,
        wgpu::TextureFormat::Rgba8Unorm,
    ]
    .into_iter()
    .find(|f| caps.formats.contains(f))
    .ok_or_else(|| (-8, "surface has no non-sRGB UNORM format".into()))?;
    if !caps.alpha_modes.contains(&wgpu::CompositeAlphaMode::Opaque)
        || !caps.present_modes.contains(&wgpu::PresentMode::Fifo)
        || !caps.usages.contains(wgpu::TextureUsages::RENDER_ATTACHMENT)
    {
        return fail(
            -8,
            "surface does not support opaque FIFO render attachments",
        );
    }
    Ok(wgpu::SurfaceConfiguration {
        usage: wgpu::TextureUsages::RENDER_ATTACHMENT,
        format,
        width: w,
        height: h,
        present_mode: wgpu::PresentMode::Fifo,
        desired_maximum_frame_latency: 2,
        alpha_mode: wgpu::CompositeAlphaMode::Opaque,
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

pub(super) fn main_thread() -> Result<()> {
    #[cfg(target_os = "macos")]
    if unsafe { pthread_main_np() } != 0 {
        return Ok(());
    }
    fail(
        -1,
        "AppKit surface operations require the macOS main thread",
    )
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
impl WindowSurface {
    pub fn new(
        instance: &wgpu::Instance,
        adapter: &wgpu::Adapter,
        w: u32,
        h: u32,
        b: &[u8],
    ) -> Result<Self> {
        let pointer = appkit_pointer(b)?;
        #[cfg(target_os = "macos")]
        {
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
            let config = configuration(&surface.get_capabilities(adapter), w, h)?;
            Ok(Self {
                surface,
                config,
                lost: false,
                _view: view,
            })
        }
        #[cfg(not(target_os = "macos"))]
        {
            let _ = (pointer, instance, adapter, w, h);
            fail(-8, "SURF_WINDOW is implemented only for macOS AppKit")
        }
    }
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
pub(super) struct AcquiredFrame<'a> {
    pub context: &'a mut Context,
    pub texture: Option<wgpu::SurfaceTexture>,
    pub suboptimal: bool,
}
impl Drop for AcquiredFrame<'_> {
    fn drop(&mut self) {
        if self.texture.is_some() {
            self.context.target = None;
        }
    }
}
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
        self.context.record(1, req);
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
        let c = configuration(&caps, 320, 200).unwrap();
        assert_eq!(c.format, wgpu::TextureFormat::Bgra8Unorm);
        assert_eq!(c.width, 320);
        assert_eq!(c.height, 200);
        assert_eq!(c.alpha_mode, wgpu::CompositeAlphaMode::Opaque);
        caps.formats = vec![wgpu::TextureFormat::Bgra8UnormSrgb];
        assert_eq!(configuration(&caps, 1, 1).unwrap_err().0, -8);
        caps.formats = vec![wgpu::TextureFormat::Rgba8Unorm];
        caps.alpha_modes.clear();
        assert_eq!(configuration(&caps, 1, 1).unwrap_err().0, -8);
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
}
