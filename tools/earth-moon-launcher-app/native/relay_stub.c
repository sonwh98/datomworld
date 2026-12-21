/*
 * Earth/Moon launcher app: the jolt-side half of the Android transport.
 *
 * Built as libjolt_wgpu_relay.so and loaded by dao.postgraphics.wgpu through
 * JOLT_WGPU_LIBRARY. It exports the cdylib's 23 jolt_wgpu_* symbols with their
 * exact signatures and two host calls, and does nothing but frame each call
 * over the relay socket described in relay_protocol.h. The GPU work happens in
 * the app process (host_shim.c), which owns the ANativeWindow.
 */
#include <errno.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <time.h>
#include <unistd.h>

#include "relay_protocol.h"

#define RELAY_API __attribute__((visibility("default")))

static int g_sock = -1;
static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
/* The last transport-level failure, served when the real library is unreachable. */
static char g_error[512] = "relay: no call has failed";

static void set_error(const char *prefix, const char *detail) {
    snprintf(g_error, sizeof g_error, "%s%s", prefix, detail ? detail : "");
}

static void sleep_ms(long ms) {
    struct timespec ts;
    ts.tv_sec = ms / 1000;
    ts.tv_nsec = (ms % 1000) * 1000000L;
    nanosleep(&ts, NULL);
}

/* Caller holds g_lock. Retries while the host is still coming up (~10 s). */
static int connect_locked(void) {
    struct sockaddr_un addr;
    const char *path;
    int attempt;

    if (g_sock >= 0) {
        return 0;
    }
    path = getenv("EARTHMOON_RELAY_SOCKET");
    if (path == NULL || *path == '\0') {
        set_error("relay: EARTHMOON_RELAY_SOCKET is not set", NULL);
        return -1;
    }
    memset(&addr, 0, sizeof addr);
    addr.sun_family = AF_UNIX;
    if (strlen(path) >= sizeof addr.sun_path) {
        set_error("relay: socket path too long: ", path);
        return -1;
    }
    strcpy(addr.sun_path, path);
    for (attempt = 0; attempt < 500; attempt++) {
        int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
        int saved;
        if (fd < 0) {
            set_error("relay: socket: ", strerror(errno));
            return -1;
        }
        if (connect(fd, (struct sockaddr *)&addr, sizeof addr) == 0) {
            g_sock = fd;
            return 0;
        }
        saved = errno;
        close(fd);
        if (saved != ECONNREFUSED && saved != ENOENT) {
            set_error("relay: connect: ", strerror(saved));
            return -1;
        }
        sleep_ms(20);
    }
    set_error("relay: host did not answer on ", path);
    return -1;
}

static int send_all(int fd, const uint8_t *hdr, size_t hdr_len, const void *in, size_t in_len) {
    size_t sent_hdr = 0;
    size_t sent_in = 0;

    while (sent_hdr < hdr_len || sent_in < in_len) {
        /* MSG_NOSIGNAL: a vanished host is reported as an error, not SIGPIPE. */
        struct iovec iov[2];
        struct msghdr msg;
        int count = 0;
        size_t hdr_left = hdr_len - sent_hdr;
        ssize_t written;
        if (hdr_left > 0) {
            iov[count].iov_base = (void *)(hdr + sent_hdr);
            iov[count].iov_len = hdr_left;
            count++;
        }
        if (sent_in < in_len) {
            iov[count].iov_base = (void *)((const uint8_t *)in + sent_in);
            iov[count].iov_len = in_len - sent_in;
            count++;
        }
        memset(&msg, 0, sizeof msg);
        msg.msg_iov = iov;
        msg.msg_iovlen = (size_t)count;
        written = sendmsg(fd, &msg, MSG_NOSIGNAL);
        if (written < 0) {
            if (errno == EINTR) {
                continue;
            }
            return -1;
        }
        if ((size_t)written < hdr_left) {
            sent_hdr += (size_t)written;
        } else {
            sent_in += (size_t)written - hdr_left;
            sent_hdr = hdr_len;
        }
    }
    return 0;
}

static int recv_all(int fd, void *buf, size_t len) {
    uint8_t *p = buf;

    while (len > 0) {
        ssize_t got = recv(fd, p, len, 0);
        if (got < 0) {
            if (errno == EINTR) {
                continue;
            }
            return -1;
        }
        if (got == 0) {
            return -1;
        }
        p += got;
        len -= (size_t)got;
    }
    return 0;
}

/*
 * Caller holds g_lock and g_sock is connected. A broken exchange leaves the
 * stream out of step and the program's GPU state in the host, so the only
 * sound continuation is to end the process.
 */
static int64_t exchange_locked(uint32_t fn, const uint64_t *args, const void *in, uint32_t in_len,
                               void *out, uint64_t cap, uint64_t *out_len) {
    uint8_t req[RELAY_REQ_HDR_BYTES];
    uint8_t rsp[RELAY_RSP_HDR_BYTES];
    int i;
    uint32_t n;

    memset(req, 0, sizeof req);
    relay_put_u32(req, RELAY_REQ_MAGIC);
    relay_put_u32(req + 4, fn);
    for (i = 0; i < RELAY_ARGS; i++) {
        relay_put_u64(req + 8 + 8 * i, args[i]);
    }
    relay_put_u32(req + 88, in_len);
    if (send_all(g_sock, req, sizeof req, in, in_len) != 0) {
        goto lost;
    }
    if (recv_all(g_sock, rsp, sizeof rsp) != 0) {
        goto lost;
    }
    if (relay_get_u32(rsp) != RELAY_RSP_MAGIC) {
        set_error("relay: bad response from host", NULL);
        goto lost;
    }
    n = relay_get_u32(rsp + 12);
    if (n > cap) {
        set_error("relay: host returned more bytes than requested", NULL);
        goto lost;
    }
    if (n > 0 && recv_all(g_sock, out, n) != 0) {
        goto lost;
    }
    *out_len = n;
    return (int64_t)relay_get_u64(rsp + 4);

lost:
    if (g_sock >= 0) {
        set_error("relay: host connection lost", NULL);
        close(g_sock);
        g_sock = -1;
    }
    fprintf(stderr, "jolt-wgpu relay: %s; exiting\n", g_error);
    fflush(stderr);
    _exit(70);
    return -1;
}

static int64_t relay(uint32_t fn, uint64_t *args, const void *in, uint32_t in_len, void *out,
                     uint64_t cap, uint64_t *out_len) {
    uint64_t sink = 0;
    int64_t rc;
    pthread_mutex_lock(&g_lock);
    rc = connect_locked() == 0
             ? exchange_locked(fn, args, in, in_len, out, cap, out_len ? out_len : &sink)
             : -1;
    pthread_mutex_unlock(&g_lock);
    return rc;
}

#define RELAY_ARGS0 uint64_t a[RELAY_ARGS] = {0}
#define RELAY_SET(slot, value) a[slot] = (uint64_t)(value)

/* Argument slots of each ABI function, from the same table the shim dispatches
 * from: a pointer argument itself is 0 on the wire, and its length or capacity
 * travels in the slot the table names. */
enum { SLOT_IN = 0, SLOT_IN_LEN = 1, SLOT_OUT = 2, SLOT_OUT_CAP = 3 };
static const int8_t relay_slots[RELAY_ABI_COUNT][4] = {
#define RELAY_SLOTS(id, name, in, in_len, out, out_cap, call) {in, in_len, out, out_cap},
    RELAY_ABI_FUNCS(RELAY_SLOTS)
#undef RELAY_SLOTS
};
#define RELAY_IN_LEN(fn, value) RELAY_SET(relay_slots[fn][SLOT_IN_LEN], value)
#define RELAY_OUT_CAP(fn, value) RELAY_SET(relay_slots[fn][SLOT_OUT_CAP], value)

RELAY_API uint32_t jolt_wgpu_layout_version(void) {
    RELAY_ARGS0;
    return (uint32_t)relay(RELAY_FN_0, a, NULL, 0, NULL, 0, NULL);
}

RELAY_API uint64_t jolt_wgpu_extension_bits(void) {
    RELAY_ARGS0;
    return (uint64_t)relay(RELAY_FN_1, a, NULL, 0, NULL, 0, NULL);
}

RELAY_API int64_t jolt_wgpu_enable_extensions(int64_t ctx, uint64_t mask) {
    RELAY_ARGS0;
    RELAY_SET(0, ctx);
    RELAY_SET(1, mask);
    return relay(RELAY_FN_2, a, NULL, 0, NULL, 0, NULL);
}

RELAY_API uint32_t jolt_wgpu_device_epoch(int64_t ctx) {
    RELAY_ARGS0;
    RELAY_SET(0, ctx);
    return (uint32_t)relay(RELAY_FN_3, a, NULL, 0, NULL, 0, NULL);
}

/*
 * The length query (cap 0) and the copy are relayed like any call, so the text
 * is the real library's, or a refusal the host itself raised. Only a failure
 * of the transport is described here.
 */
RELAY_API int64_t jolt_wgpu_last_error(uint8_t *buf, size_t cap) {
    RELAY_ARGS0;
    int64_t rc;
    pthread_mutex_lock(&g_lock);
    RELAY_OUT_CAP(RELAY_FN_4, cap);
    if (g_sock >= 0 || connect_locked() == 0) {
        rc = exchange_locked(RELAY_FN_4, a, NULL, 0, buf, cap, &(uint64_t){0});
    } else {
        size_t n = strlen(g_error);
        if (cap > 0) {
            size_t k = n < cap - 1 ? n : cap - 1;
            if (buf == NULL) {
                pthread_mutex_unlock(&g_lock);
                return -1; /* preserve the diagnostic being queried */
            }
            memcpy(buf, g_error, k);
            buf[k] = 0;
        }
        rc = (int64_t)n;
    }
    pthread_mutex_unlock(&g_lock);
    return rc;
}

RELAY_API int64_t jolt_wgpu_create_context(const uint8_t *cfg, size_t cfg_len) {
    RELAY_ARGS0;
    RELAY_IN_LEN(RELAY_FN_5, cfg_len);
    return relay(RELAY_FN_5, a, cfg, (uint32_t)cfg_len, NULL, 0, NULL);
}

RELAY_API int64_t jolt_wgpu_destroy_context(int64_t ctx) {
    RELAY_ARGS0;
    RELAY_SET(0, ctx);
    return relay(RELAY_FN_6, a, NULL, 0, NULL, 0, NULL);
}

RELAY_API int64_t jolt_wgpu_attach_surface(int64_t ctx, uint32_t kind, uint32_t width, uint32_t height,
                                            const uint8_t *handle, size_t handle_len) {
    RELAY_ARGS0;
    RELAY_SET(0, ctx);
    RELAY_SET(1, kind);
    RELAY_SET(2, width);
    RELAY_SET(3, height);
    RELAY_IN_LEN(RELAY_FN_7, handle_len);
    return relay(RELAY_FN_7, a, handle, (uint32_t)handle_len, NULL, 0, NULL);
}

RELAY_API int64_t jolt_wgpu_detach_surface(int64_t ctx) {
    RELAY_ARGS0;
    RELAY_SET(0, ctx);
    return relay(RELAY_FN_8, a, NULL, 0, NULL, 0, NULL);
}

RELAY_API int64_t jolt_wgpu_resize(int64_t ctx, uint32_t width, uint32_t height) {
    RELAY_ARGS0;
    RELAY_SET(0, ctx);
    RELAY_SET(1, width);
    RELAY_SET(2, height);
    return relay(RELAY_FN_9, a, NULL, 0, NULL, 0, NULL);
}

RELAY_API int64_t jolt_wgpu_query_capabilities(int64_t ctx, uint8_t *buf, size_t cap) {
    RELAY_ARGS0;
    RELAY_SET(0, ctx);
    RELAY_OUT_CAP(RELAY_FN_10, cap);
    return relay(RELAY_FN_10, a, NULL, 0, buf, cap, NULL);
}

RELAY_API int64_t jolt_wgpu_create_buffer(int64_t ctx, uint64_t res_id, uint32_t usage, uint64_t size) {
    RELAY_ARGS0;
    RELAY_SET(0, ctx);
    RELAY_SET(1, res_id);
    RELAY_SET(2, usage);
    RELAY_SET(3, size);
    return relay(RELAY_FN_11, a, NULL, 0, NULL, 0, NULL);
}

RELAY_API int64_t jolt_wgpu_create_texture(int64_t ctx, uint64_t res_id, const uint8_t *desc, size_t desc_len) {
    RELAY_ARGS0;
    RELAY_SET(0, ctx);
    RELAY_SET(1, res_id);
    RELAY_IN_LEN(RELAY_FN_12, desc_len);
    return relay(RELAY_FN_12, a, desc, (uint32_t)desc_len, NULL, 0, NULL);
}

RELAY_API int64_t jolt_wgpu_create_texture_view(int64_t ctx, uint64_t view_id, uint64_t texture_id,
                                                 const uint8_t *desc, size_t desc_len) {
    RELAY_ARGS0;
    RELAY_SET(0, ctx);
    RELAY_SET(1, view_id);
    RELAY_SET(2, texture_id);
    RELAY_IN_LEN(RELAY_FN_13, desc_len);
    return relay(RELAY_FN_13, a, desc, (uint32_t)desc_len, NULL, 0, NULL);
}

RELAY_API int64_t jolt_wgpu_create_sampler(int64_t ctx, uint64_t res_id, const uint8_t *desc, size_t desc_len) {
    RELAY_ARGS0;
    RELAY_SET(0, ctx);
    RELAY_SET(1, res_id);
    RELAY_IN_LEN(RELAY_FN_14, desc_len);
    return relay(RELAY_FN_14, a, desc, (uint32_t)desc_len, NULL, 0, NULL);
}

RELAY_API int64_t jolt_wgpu_create_pipeline(int64_t ctx, uint64_t res_id, const uint8_t *cfg, size_t cfg_len) {
    RELAY_ARGS0;
    RELAY_SET(0, ctx);
    RELAY_SET(1, res_id);
    RELAY_IN_LEN(RELAY_FN_15, cfg_len);
    return relay(RELAY_FN_15, a, cfg, (uint32_t)cfg_len, NULL, 0, NULL);
}

RELAY_API int64_t jolt_wgpu_write_buffer(int64_t ctx, uint64_t res_id, uint64_t offset, const uint8_t *data,
                                          size_t len) {
    RELAY_ARGS0;
    RELAY_SET(0, ctx);
    RELAY_SET(1, res_id);
    RELAY_SET(2, offset);
    RELAY_IN_LEN(RELAY_FN_16, len);
    return relay(RELAY_FN_16, a, data, (uint32_t)len, NULL, 0, NULL);
}

RELAY_API int64_t jolt_wgpu_write_texture(int64_t ctx, uint64_t res_id, uint32_t mip, const uint8_t *data,
                                           size_t len) {
    RELAY_ARGS0;
    RELAY_SET(0, ctx);
    RELAY_SET(1, res_id);
    RELAY_SET(2, mip);
    RELAY_IN_LEN(RELAY_FN_17, len);
    return relay(RELAY_FN_17, a, data, (uint32_t)len, NULL, 0, NULL);
}

RELAY_API int64_t jolt_wgpu_write_texture_region(int64_t ctx, uint64_t res_id, uint32_t mip, uint32_t x, uint32_t y,
                                                  uint32_t w, uint32_t h, const uint8_t *data, size_t len) {
    RELAY_ARGS0;
    RELAY_SET(0, ctx);
    RELAY_SET(1, res_id);
    RELAY_SET(2, mip);
    RELAY_SET(3, x);
    RELAY_SET(4, y);
    RELAY_SET(5, w);
    RELAY_SET(6, h);
    RELAY_IN_LEN(RELAY_FN_18, len);
    return relay(RELAY_FN_18, a, data, (uint32_t)len, NULL, 0, NULL);
}

RELAY_API int64_t jolt_wgpu_destroy_resource(int64_t ctx, uint64_t res_id) {
    RELAY_ARGS0;
    RELAY_SET(0, ctx);
    RELAY_SET(1, res_id);
    return relay(RELAY_FN_19, a, NULL, 0, NULL, 0, NULL);
}

RELAY_API int64_t jolt_wgpu_submit_frame(int64_t ctx, const uint8_t *cmd, size_t cmd_len) {
    RELAY_ARGS0;
    RELAY_SET(0, ctx);
    RELAY_IN_LEN(RELAY_FN_20, cmd_len);
    return relay(RELAY_FN_20, a, cmd, (uint32_t)cmd_len, NULL, 0, NULL);
}

RELAY_API int64_t jolt_wgpu_poll(int64_t ctx, uint32_t wait, uint8_t *buf, size_t cap) {
    RELAY_ARGS0;
    RELAY_SET(0, ctx);
    RELAY_SET(1, wait);
    RELAY_OUT_CAP(RELAY_FN_21, cap);
    return relay(RELAY_FN_21, a, NULL, 0, buf, cap, NULL);
}

RELAY_API int64_t jolt_wgpu_test_readback(int64_t ctx, uint64_t res_id, uint32_t mip, uint32_t x, uint32_t y,
                                           uint32_t w, uint32_t h, uint8_t *buf, size_t cap) {
    RELAY_ARGS0;
    RELAY_SET(0, ctx);
    RELAY_SET(1, res_id);
    RELAY_SET(2, mip);
    RELAY_SET(3, x);
    RELAY_SET(4, y);
    RELAY_SET(5, w);
    RELAY_SET(6, h);
    RELAY_OUT_CAP(RELAY_FN_22, cap);
    return relay(RELAY_FN_22, a, NULL, 0, buf, cap, NULL);
}

/* Host calls: surface facts and queued pointer packets, as raw bytes. The
 * buffer capacity travels in argument slot 0; the result is the byte count. */
RELAY_API int64_t jolt_relay_host_facts(uint8_t *buf, uint64_t cap) {
    RELAY_ARGS0;
    RELAY_SET(0, cap);
    return relay(RELAY_FN_HOST_FACTS, a, NULL, 0, buf, cap, NULL);
}

RELAY_API int64_t jolt_relay_input_poll(uint8_t *buf, uint64_t cap) {
    RELAY_ARGS0;
    RELAY_SET(0, cap);
    return relay(RELAY_FN_HOST_INPUT, a, NULL, 0, buf, cap, NULL);
}
