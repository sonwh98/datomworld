/*
 * Earth/Moon launcher app: the jolt-side half of the Android transport.
 *
 * Built as libjolt_wgpu_relay.so and loaded by dao.nao.wgpu.native through
 * JOLT_WGPU_LIBRARY. It exports the cdylib's eight jolt_wgpu_* symbols with their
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

#include "jolt_wgpu_abi.h"

RELAY_API uint32_t jolt_wgpu_abi_version(void) {
    RELAY_ARGS0;
    return (uint32_t)relay(RELAY_FN_0, a, NULL, 0, NULL, 0, NULL);
}

RELAY_API int64_t jolt_wgpu_last_error(uint8_t *out, uint32_t cap) {
    uint64_t a[RELAY_ARGS] = {0, cap};
    return relay(RELAY_FN_1, a, NULL, 0, out, cap, NULL);
}

RELAY_API int64_t jolt_wgpu_open(const uint8_t *in, uint32_t len, uint64_t *ctx) {
    uint64_t a[RELAY_ARGS] = {0, len, 0, sizeof *ctx};
    uint64_t n = 0;
    if (!ctx) return -1;
    int64_t rc = relay(RELAY_FN_2, a, in, len, ctx, sizeof *ctx, &n);
    return rc == 0 && n != sizeof *ctx ? -1 : rc;
}

RELAY_API int64_t jolt_wgpu_close(uint64_t ctx) {
    uint64_t a[RELAY_ARGS] = {ctx};
    return relay(RELAY_FN_3, a, NULL, 0, NULL, 0, NULL);
}

RELAY_API int64_t jolt_wgpu_attach_surface(uint64_t ctx, const uint8_t *in, uint32_t len) {
    uint64_t a[RELAY_ARGS] = {ctx, 0, len};
    return relay(RELAY_FN_4, a, in, len, NULL, 0, NULL);
}

RELAY_API int64_t jolt_wgpu_detach_surface(uint64_t ctx, uint32_t slot) {
    uint64_t a[RELAY_ARGS] = {ctx, slot};
    return relay(RELAY_FN_5, a, NULL, 0, NULL, 0, NULL);
}

RELAY_API int64_t jolt_wgpu_submit_batch(uint64_t ctx, const uint8_t *in, uint32_t len) {
    uint64_t a[RELAY_ARGS] = {ctx, 0, len};
    return relay(RELAY_FN_6, a, in, len, NULL, 0, NULL);
}

RELAY_API int64_t jolt_wgpu_poll_facts(uint64_t ctx, uint8_t *out, uint32_t cap, uint32_t *written) {
    uint64_t a[RELAY_ARGS] = {ctx, 0, cap};
    uint64_t n = 0;
    if (!written) return -1;
    int64_t rc = relay(RELAY_FN_7, a, NULL, 0, out, cap, &n);
    *written = (uint32_t)n;
    return rc;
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
