/*
 * Earth/Moon launcher app: prototypes of the jolt-wgpu legacy ABI the host
 * shim links against. They mirror native/jolt-wgpu/src/legacy.rs (feature
 * `legacy-abi`), which is the source of truth; relay_protocol.h carries the
 * same function list with its argument-slot table.
 *
 * Every function is `pub unsafe extern "C" fn ... -> i64` except the three
 * epoch/version queries. Values >= 0 are results; values < 0 are refusal codes
 * described by jolt_wgpu_last_error. Surface calls must all come from one
 * thread, the one that attached the window (the shim's render thread).
 */
#ifndef EARTHMOON_JOLT_WGPU_ABI_H
#define EARTHMOON_JOLT_WGPU_ABI_H

#include <stddef.h>
#include <stdint.h>

uint32_t jolt_wgpu_layout_version(void);
uint64_t jolt_wgpu_extension_bits(void);
int64_t jolt_wgpu_enable_extensions(int64_t ctx, uint64_t mask);
uint32_t jolt_wgpu_device_epoch(int64_t ctx);
int64_t jolt_wgpu_last_error(uint8_t *buf, size_t cap);
int64_t jolt_wgpu_create_context(const uint8_t *cfg, size_t cfg_len);
int64_t jolt_wgpu_destroy_context(int64_t ctx);
int64_t jolt_wgpu_attach_surface(int64_t ctx, uint32_t kind, uint32_t width, uint32_t height,
                                 const uint8_t *handle, size_t handle_len);
int64_t jolt_wgpu_detach_surface(int64_t ctx);
int64_t jolt_wgpu_resize(int64_t ctx, uint32_t width, uint32_t height);
int64_t jolt_wgpu_query_capabilities(int64_t ctx, uint8_t *buf, size_t cap);
int64_t jolt_wgpu_create_buffer(int64_t ctx, uint64_t res_id, uint32_t usage, uint64_t size);
int64_t jolt_wgpu_create_texture(int64_t ctx, uint64_t res_id, const uint8_t *desc, size_t desc_len);
int64_t jolt_wgpu_create_texture_view(int64_t ctx, uint64_t view_id, uint64_t texture_id,
                                      const uint8_t *desc, size_t desc_len);
int64_t jolt_wgpu_create_sampler(int64_t ctx, uint64_t res_id, const uint8_t *desc, size_t desc_len);
int64_t jolt_wgpu_create_pipeline(int64_t ctx, uint64_t res_id, const uint8_t *cfg, size_t cfg_len);
int64_t jolt_wgpu_write_buffer(int64_t ctx, uint64_t res_id, uint64_t offset, const uint8_t *data,
                               size_t len);
int64_t jolt_wgpu_write_texture(int64_t ctx, uint64_t res_id, uint32_t mip, const uint8_t *data,
                                size_t len);
int64_t jolt_wgpu_write_texture_region(int64_t ctx, uint64_t res_id, uint32_t mip, uint32_t x,
                                       uint32_t y, uint32_t w, uint32_t h, const uint8_t *data,
                                       size_t len);
int64_t jolt_wgpu_destroy_resource(int64_t ctx, uint64_t res_id);
int64_t jolt_wgpu_submit_frame(int64_t ctx, const uint8_t *cmd, size_t cmd_len);
int64_t jolt_wgpu_poll(int64_t ctx, uint32_t wait, uint8_t *buf, size_t cap);
int64_t jolt_wgpu_test_readback(int64_t ctx, uint64_t res_id, uint32_t mip, uint32_t x, uint32_t y,
                                uint32_t w, uint32_t h, uint8_t *buf, size_t cap);

#endif /* EARTHMOON_JOLT_WGPU_ABI_H */
