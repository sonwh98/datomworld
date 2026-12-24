// Batch v1 C signatures from native/jolt-wgpu/src/batch/ffi.rs.
#pragma once
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif
uint32_t jolt_wgpu_abi_version(void);
int64_t jolt_wgpu_last_error(uint8_t *, uint32_t);
int64_t jolt_wgpu_open(const uint8_t *, uint32_t, uint64_t *);
int64_t jolt_wgpu_close(uint64_t);
int64_t jolt_wgpu_attach_surface(uint64_t, const uint8_t *, uint32_t);
int64_t jolt_wgpu_detach_surface(uint64_t, uint32_t);
int64_t jolt_wgpu_submit_batch(uint64_t, const uint8_t *, uint32_t);
int64_t jolt_wgpu_poll_facts(uint64_t, uint8_t *, uint32_t, uint32_t *);
#ifdef __cplusplus
}
#endif
