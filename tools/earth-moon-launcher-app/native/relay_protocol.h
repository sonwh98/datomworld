/*
 * Earth/Moon launcher app: the wire contract between the two native halves of
 * the Android transport.
 *
 *   libjolt_wgpu_relay.so  (relay_stub.c) is loaded by the jolt child process in
 *                          place of the real jolt-wgpu cdylib. It exports the
 *                          same 23 jolt_wgpu_* symbols and frames every call.
 *   libearthmoon_host.so   (host_shim.c) lives in the app process. It owns the
 *                          real libjolt_wgpu.so, the ANativeWindow and the
 *                          render thread, and executes each framed call there.
 *
 * This is a v1 transport accommodation: the jolt Android release is a PIE
 * executable, not a shared library, so the portable program runs as a child
 * process and reaches the GPU through this socket. Nothing here interprets a
 * frame, a pixel or a gesture; it moves bytes and return codes.
 *
 * Everything is little-endian. A request is
 *
 *   u32 magic (RELAY_REQ_MAGIC)
 *   u32 function id (RELAY_FN_*); ids >= RELAY_FN_HOST_BASE are host calls
 *   u64 argument[RELAY_ARGS]   the C arguments in declaration order, narrower
 *                              ones zero-extended; pointer arguments are 0
 *   u32 in_len
 *   u32 reserved (0)
 *   u8  in[in_len]             the bytes behind the call's one input pointer
 *
 * and a response is
 *
 *   u32 magic (RELAY_RSP_MAGIC)   bytes 0..3
 *   i64 result                    bytes 4..11, the real call's return value
 *   u32 out_len                   bytes 12..15
 *   u32 reserved (0)              bytes 16..19
 *   u8  out[out_len]              the bytes the real call wrote into its one
 *                                output buffer, never more than the caller's
 *                                cap
 */
#ifndef EARTHMOON_RELAY_PROTOCOL_H
#define EARTHMOON_RELAY_PROTOCOL_H

#include <stdint.h>

#define RELAY_REQ_MAGIC 0x4a575251u /* "JWRQ" */
#define RELAY_RSP_MAGIC 0x4a575253u /* "JWRS" */
#define RELAY_ARGS 10
#define RELAY_REQ_HDR_BYTES 96u
#define RELAY_RSP_HDR_BYTES 20u
/* 64 MiB: the largest single payload is a 1024x512 RGBA texture write (2 MiB). */
#define RELAY_MAX_PAYLOAD (64u * 1024u * 1024u)

#define RELAY_FN_HOST_BASE 100u

/* The sizes follow from the field layouts documented above. */
_Static_assert(RELAY_REQ_HDR_BYTES == 4u + 4u + RELAY_ARGS * 8u + 4u + 4u,
               "request header size must match its field layout");
_Static_assert(RELAY_RSP_HDR_BYTES == 4u + 8u + 4u + 4u,
               "response header size must match its field layout");

/*
 * Function id, symbol, and the argument slots of the call's one input pointer
 * and length and of its one output pointer and capacity (-1 when absent), plus
 * the call of the real function in terms of a (the argument array), in (the
 * input payload or NULL) and out (the output buffer or NULL). The order is the
 * cdylib's export list; ids are part of the wire contract.
 */
#define RELAY_ABI_FUNCS(X)                                                                              \
    X(0, jolt_wgpu_layout_version, -1, -1, -1, -1, ())                                              \
    X(1, jolt_wgpu_extension_bits, -1, -1, -1, -1, ())                                              \
    X(2, jolt_wgpu_enable_extensions, -1, -1, -1, -1, ((int64_t)(a)[0], (a)[1]))                         \
    X(3, jolt_wgpu_device_epoch, -1, -1, -1, -1, ((int64_t)(a)[0]))                                      \
    X(4, jolt_wgpu_last_error, -1, -1, 0, 1, ((out), (size_t)(a)[1]))                                    \
    X(5, jolt_wgpu_create_context, 0, 1, -1, -1, ((in), (size_t)(a)[1]))                                 \
    X(6, jolt_wgpu_destroy_context, -1, -1, -1, -1, ((int64_t)(a)[0]))                                   \
    X(7, jolt_wgpu_attach_surface, 4, 5, -1, -1,                                                        \
      ((int64_t)(a)[0], (uint32_t)(a)[1], (uint32_t)(a)[2], (uint32_t)(a)[3], (in), (size_t)(a)[5]))      \
    X(8, jolt_wgpu_detach_surface, -1, -1, -1, -1, ((int64_t)(a)[0]))                                    \
    X(9, jolt_wgpu_resize, -1, -1, -1, -1, ((int64_t)(a)[0], (uint32_t)(a)[1], (uint32_t)(a)[2]))        \
    X(10, jolt_wgpu_query_capabilities, -1, -1, 1, 2, ((int64_t)(a)[0], (out), (size_t)(a)[2]))          \
    X(11, jolt_wgpu_create_buffer, -1, -1, -1, -1,                                                      \
      ((int64_t)(a)[0], (a)[1], (uint32_t)(a)[2], (a)[3]))                                               \
    X(12, jolt_wgpu_create_texture, 2, 3, -1, -1, ((int64_t)(a)[0], (a)[1], (in), (size_t)(a)[3]))       \
    X(13, jolt_wgpu_create_texture_view, 3, 4, -1, -1,                                                  \
      ((int64_t)(a)[0], (a)[1], (a)[2], (in), (size_t)(a)[4]))                                           \
    X(14, jolt_wgpu_create_sampler, 2, 3, -1, -1, ((int64_t)(a)[0], (a)[1], (in), (size_t)(a)[3]))       \
    X(15, jolt_wgpu_create_pipeline, 2, 3, -1, -1, ((int64_t)(a)[0], (a)[1], (in), (size_t)(a)[3]))      \
    X(16, jolt_wgpu_write_buffer, 3, 4, -1, -1,                                                         \
      ((int64_t)(a)[0], (a)[1], (a)[2], (in), (size_t)(a)[4]))                                           \
    X(17, jolt_wgpu_write_texture, 3, 4, -1, -1,                                                        \
      ((int64_t)(a)[0], (a)[1], (uint32_t)(a)[2], (in), (size_t)(a)[4]))                                 \
    X(18, jolt_wgpu_write_texture_region, 7, 8, -1, -1,                                                 \
      ((int64_t)(a)[0], (a)[1], (uint32_t)(a)[2], (uint32_t)(a)[3], (uint32_t)(a)[4], (uint32_t)(a)[5],  \
       (uint32_t)(a)[6], (in), (size_t)(a)[8]))                                                          \
    X(19, jolt_wgpu_destroy_resource, -1, -1, -1, -1, ((int64_t)(a)[0], (a)[1]))                         \
    X(20, jolt_wgpu_submit_frame, 1, 2, -1, -1, ((int64_t)(a)[0], (in), (size_t)(a)[2]))                 \
    X(21, jolt_wgpu_poll, -1, -1, 2, 3, ((int64_t)(a)[0], (uint32_t)(a)[1], (out), (size_t)(a)[3]))      \
    X(22, jolt_wgpu_test_readback, -1, -1, 7, 8,                                                        \
      ((int64_t)(a)[0], (a)[1], (uint32_t)(a)[2], (uint32_t)(a)[3], (uint32_t)(a)[4], (uint32_t)(a)[5],  \
       (uint32_t)(a)[6], (out), (size_t)(a)[8]))

#define RELAY_ABI_COUNT 23u

enum relay_fn {
#define RELAY_ENUM(id, name, in, in_len, out, out_cap, call) RELAY_FN_##id = id,
    RELAY_ABI_FUNCS(RELAY_ENUM)
#undef RELAY_ENUM
    /* Host calls are not ABI functions: the shim answers them itself. */
    RELAY_FN_HOST_FACTS = RELAY_FN_HOST_BASE, /* jolt_relay_host_facts */
    RELAY_FN_HOST_INPUT = RELAY_FN_HOST_BASE + 1 /* jolt_relay_input_poll */
};

/* jolt_relay_host_facts: one record of what the host knows about the surface.
 * Eight u32 fields: size, version, pixel width, pixel height, dpi * 1000,
 * surface state, attached, reserved. */
#define RELAY_FACTS_BYTES 32u
_Static_assert(RELAY_FACTS_BYTES == 8u * 4u, "facts record: eight u32 fields");
enum {
    RELAY_FACTS_VERSION = 1,
    RELAY_SURFACE_NONE = 0, /* no window: nothing can be presented */
    RELAY_SURFACE_READY = 1 /* a window exists; the host attaches on demand */
};

/* jolt_relay_input_poll: zero or more raw pointer packets, RELAY_INPUT_BYTES
 * each. One packet: u32 phase, u32 pointer id, i32 x * 1000, i32 y * 1000,
 * u32 pressure * 1000, u64 time_us, u32 reserved. */
#define RELAY_INPUT_BYTES 32u
_Static_assert(RELAY_INPUT_BYTES == 6u * 4u + 8u, "input record: six u32 and one u64");
enum {
    RELAY_PHASE_DOWN = 1,
    RELAY_PHASE_MOVE = 2,
    RELAY_PHASE_UP = 3,
    RELAY_PHASE_CANCEL = 4
};

static inline void relay_put_u32(uint8_t *p, uint32_t v) {
    p[0] = (uint8_t)v;
    p[1] = (uint8_t)(v >> 8);
    p[2] = (uint8_t)(v >> 16);
    p[3] = (uint8_t)(v >> 24);
}

static inline void relay_put_u64(uint8_t *p, uint64_t v) {
    relay_put_u32(p, (uint32_t)v);
    relay_put_u32(p + 4, (uint32_t)(v >> 32));
}

static inline uint32_t relay_get_u32(const uint8_t *p) {
    return (uint32_t)p[0] | ((uint32_t)p[1] << 8) | ((uint32_t)p[2] << 16) |
           ((uint32_t)p[3] << 24);
}

static inline uint64_t relay_get_u64(const uint8_t *p) {
    return (uint64_t)relay_get_u32(p) | ((uint64_t)relay_get_u32(p + 4) << 32);
}

#endif /* EARTHMOON_RELAY_PROTOCOL_H */
