//! Native GPU transport.
#![allow(clippy::missing_safety_doc)]
use std::{
    collections::HashMap,
    panic::{catch_unwind, AssertUnwindSafe},
    sync::{Arc, Mutex, MutexGuard, OnceLock},
};
#[allow(dead_code)]
pub(crate) mod batch;
mod events;
mod surface;
type Result<T> = std::result::Result<T, (i64, String)>;
fn fail<T>(code: i64, msg: impl Into<String>) -> Result<T> {
    Err((code, msg.into()))
}
fn lock<T>(m: &Mutex<T>) -> MutexGuard<'_, T> {
    m.lock().unwrap_or_else(|e| e.into_inner())
}
fn gpu_instance() -> wgpu::Instance {
    #[cfg(target_os = "windows")]
    let descriptor = wgpu::InstanceDescriptor::new_without_display_handle_from_env();
    #[cfg(not(target_os = "windows"))]
    let descriptor = wgpu::InstanceDescriptor::new_without_display_handle();
    let mut descriptor = descriptor;
    descriptor
        .flags
        .remove(wgpu::InstanceFlags::STRICT_WEBGPU_COMPLIANCE);
    wgpu::Instance::new(descriptor)
}
#[allow(dead_code)] // Used by ABI fixture readers.
fn u16at(b: &[u8], n: usize) -> u16 {
    u16::from_le_bytes(b[n..n + 2].try_into().unwrap())
}
fn u32at(b: &[u8], n: usize) -> u32 {
    u32::from_le_bytes(b[n..n + 4].try_into().unwrap())
}
fn u64at(b: &[u8], n: usize) -> u64 {
    u64::from_le_bytes(b[n..n + 8].try_into().unwrap())
}
fn descriptor(b: &[u8], len: usize) -> Result<()> {
    if b.len() != len || u32at(b, 0) != 1 {
        return fail(-7, "invalid descriptor size/version");
    }
    Ok(())
}
