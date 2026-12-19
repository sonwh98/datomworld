//! C transport. The numeric return type is shared by statuses and size queries.
use super::*;

#[cfg_attr(not(feature = "legacy-abi"), unsafe(no_mangle))]
pub extern "C" fn jolt_wgpu_abi_version() -> u32 {
    abi_version()
}

#[cfg_attr(not(feature = "legacy-abi"), unsafe(no_mangle))]
pub unsafe extern "C" fn jolt_wgpu_last_error(out: *mut u8, cap: u32) -> i64 {
    catch_unwind(AssertUnwindSafe(|| unsafe {
        last_error(out, cap as usize)
    }))
    .unwrap_or(PANIC)
}

#[cfg_attr(not(feature = "legacy-abi"), unsafe(no_mangle))]
pub unsafe extern "C" fn jolt_wgpu_open(desc: *const u8, len: u32, out: *mut u64) -> i64 {
    unsafe { open(desc, len as usize, out) }
}

#[cfg_attr(not(feature = "legacy-abi"), unsafe(no_mangle))]
pub extern "C" fn jolt_wgpu_close(ctx: u64) -> i64 {
    unsafe { close(ctx) }
}

#[cfg_attr(not(feature = "legacy-abi"), unsafe(no_mangle))]
pub unsafe extern "C" fn jolt_wgpu_attach_surface(ctx: u64, desc: *const u8, len: u32) -> i64 {
    unsafe { attach_surface(ctx, desc, len as usize) }
}

#[cfg_attr(not(feature = "legacy-abi"), unsafe(no_mangle))]
pub extern "C" fn jolt_wgpu_detach_surface(ctx: u64, slot: u32) -> i64 {
    unsafe { detach_surface(ctx, slot) }
}

#[cfg_attr(not(feature = "legacy-abi"), unsafe(no_mangle))]
pub unsafe extern "C" fn jolt_wgpu_submit_batch(ctx: u64, data: *const u8, len: u32) -> i64 {
    unsafe { submit(ctx, data, len as usize, true, flat::commands) }
}

#[cfg_attr(not(feature = "legacy-abi"), unsafe(no_mangle))]
pub unsafe extern "C" fn jolt_wgpu_poll_facts(
    ctx: u64,
    out: *mut u8,
    cap: u32,
    written: *mut u32,
) -> i64 {
    unsafe { poll_facts(ctx, out, cap as usize, written) }
}
