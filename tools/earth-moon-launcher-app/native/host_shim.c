/*
 * Earth/Moon launcher app: the app-side half of the Android transport.
 *
 * Built as libearthmoon_host.so and loaded from MainActivity. It is the host
 * boundary and nothing else:
 *
 *   - it starts the jolt child process that runs the portable earth-moon
 *     program and hands it the relay socket;
 *   - it takes the SurfaceView's Surface as an ANativeWindow and keeps the real
 *     jolt-wgpu surface attached to it on one dedicated render thread (the
 *     cdylib requires every surface call on the thread that attached);
 *   - on that thread it executes the calls the relay stub frames over;
 *   - it hands queued pointer packets and surface facts back as raw bytes.
 *
 * No frame is composed, read back or copied to the screen here. The pixels on
 * the screen are the cdylib's swapchain presents, driven by the program.
 * See relay_protocol.h for the wire contract.
 */
#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <limits.h>
#include <math.h>
#include <pthread.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/eventfd.h>
#include <sys/poll.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

#include "jolt_wgpu_abi.h"
#include "relay_protocol.h"

#define LOG_TAG "EarthMoon"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

#define INPUT_QUEUE_CAP 4096
/* The shim's own bind of a newly live window is retried at most this often
 * after a refusal, instead of on every relayed call (several per frame). */
#define ATTACH_RETRY_MS 500
#define RELAY_PROGRAM "demo/earth_moon_android.jolt"
/* The SurfaceView contract: surfaceDestroyed must not return while the window
 * is still in use. The render thread normally releases it in milliseconds; if
 * a wedged GPU outlasts the bound, the process aborts rather than return and
 * let the framework free a surface the swapchain may still present to. */
#define RELEASE_WAIT_MS 10000

static pthread_mutex_t g_mu = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t g_cv = PTHREAD_COND_INITIALIZER;

/* Argument slots of each ABI function, from the same table as the dispatch. */
static const struct {
    int8_t in;
    int8_t in_len;
    int8_t out;
    int8_t out_cap;
} relay_slots[] = {
#define RELAY_SLOTS(id, name, in, in_len, out, out_cap, call) {in, in_len, out, out_cap},
    RELAY_ABI_FUNCS(RELAY_SLOTS)
#undef RELAY_SLOTS
};

/* Fields are grouped by owning thread; g_mu guards the shared ones. */
static struct {
    /* shared, under g_mu */
    ANativeWindow *pending_window; /* published by surfaceCreated, adopted by the render thread */
    unsigned release_request;      /* bumped by surfaceDestroyed */
    unsigned release_done;         /* bumped by the render thread once the window is released */
    int stopping;
    uint8_t *queue;                /* queued pointer packets, INPUT_QUEUE_CAP records */
    size_t q_len;

    /* set by start(), read-only while the render thread runs */
    int32_t dpi_milli;
    int listen_fd;
    int wake_fd;
    pid_t child;
    char sock_path[108];
    char lib_dir[PATH_MAX];
    char home[PATH_MAX];

    /* render thread private */
    pthread_t thread;
    int thread_running; /* started and not yet joined (owner: the thread that calls start) */
    int thread_alive;   /* the render thread is between start and its exit (under g_mu) */
    ANativeWindow *window;
    int64_t ctx;
    int attached;
    int attach_suspended; /* the program detached on purpose; a new surface clears it */
    uint8_t *in_buf;
    size_t in_cap;
    char error[256];
    int error_valid;
    int64_t attach_retry_after_ms;
} S = {.listen_fd = -1, .wake_fd = -1, .child = -1, .dpi_milli = 1000};

static int64_t now_ms(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t)ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}

static void wake_render(void) {
    uint64_t one = 1;
    ssize_t ignored = write(S.wake_fd, &one, sizeof one);
    (void)ignored;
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

/* 1: a full header arrived. 0: the client closed the stream cleanly between
 * calls. -1: the stream broke mid-header. */
static int recv_header(int fd, uint8_t *hdr) {
    size_t off = 0;

    while (off < RELAY_REQ_HDR_BYTES) {
        ssize_t got = recv(fd, hdr + off, RELAY_REQ_HDR_BYTES - off, 0);
        if (got < 0) {
            if (errno == EINTR) {
                continue;
            }
            return -1;
        }
        if (got == 0) {
            return off == 0 ? 0 : -1;
        }
        off += (size_t)got;
    }
    return 1;
}

static int send_all(int fd, const void *buf, size_t len) {
    const uint8_t *p = buf;

    while (len > 0) {
        /* MSG_NOSIGNAL: a vanished client is an error, never SIGPIPE. */
        ssize_t sent = send(fd, p, len, MSG_NOSIGNAL);
        if (sent < 0) {
            if (errno == EINTR) {
                continue;
            }
            return -1;
        }
        p += sent;
        len -= (size_t)sent;
    }
    return 0;
}

/* Render thread only. A refusal raised here is described by the next
 * jolt_wgpu_last_error instead of the real library's own message. */
static void set_shim_error(const char *message) {
    snprintf(S.error, sizeof S.error, "%s", message);
    S.error_valid = 1;
}

/* Render thread only. SURF_WINDOW descriptor for the live window; the program
 * never sees the pointer (its relayed attach carries zero). */
static int64_t attach_window(ANativeWindow *window, uint32_t width, uint32_t height) {
    uint8_t desc[32];
    int64_t rc;

    relay_put_u32(desc, 1); /* descriptor version 1 */
    relay_put_u32(desc + 4, 3); /* platform: Android ANativeWindow* */
    relay_put_u64(desc + 8, (uint64_t)(uintptr_t)window);
    relay_put_u64(desc + 16, 0); /* display: unused on Android */
    relay_put_u64(desc + 24, 0); /* reserved */
    rc = jolt_wgpu_attach_surface(S.ctx, 1, width, height, desc, sizeof desc);
    S.attached = rc == 0;
    return rc;
}

/* Render thread only. Drops the real surface and then our own reference, so
 * the window is free to be destroyed when this returns. */
static void release_window(void) {
    if (S.attached && S.ctx != 0) {
        int64_t rc = jolt_wgpu_detach_surface(S.ctx);
        if (rc != 0) {
            LOGW("detach rc=%lld", (long long)rc);
        }
    }
    S.attached = 0;
    if (S.window != NULL) {
        ANativeWindow_release(S.window);
        S.window = NULL;
    }
}

/* Render thread only. Adopts a newly published window, honours release
 * requests and keeps the real surface attached to the live window. Returns 1
 * once stopping was requested and the window is released. */
static int sync_surface(void) {
    ANativeWindow *pending;
    unsigned release;
    int stopping;

    pthread_mutex_lock(&g_mu);
    pending = S.pending_window;
    S.pending_window = NULL;
    release = S.release_request;
    stopping = S.stopping;
    pthread_mutex_unlock(&g_mu);

    if (pending != NULL) {
        LOGI("adopting surface %p", (void *)pending);
        if (S.window != NULL) {
            release_window();
        }
        S.window = pending;
        S.attach_suspended = 0;
        S.attach_retry_after_ms = 0;
    }
    if (release != S.release_done) {
        if (S.window != NULL) {
            release_window();
            LOGI("surface released");
        }
        pthread_mutex_lock(&g_mu);
        S.release_done = release;
        pthread_cond_broadcast(&g_cv);
        pthread_mutex_unlock(&g_mu);
    }
    if (stopping) {
        if (S.window != NULL) {
            release_window();
        }
        return 1;
    }
    if (S.window != NULL && S.ctx != 0 && !S.attached && !S.attach_suspended) {
        int64_t now = now_ms();
        if (now >= S.attach_retry_after_ms) {
            int32_t width = ANativeWindow_getWidth(S.window);
            int32_t height = ANativeWindow_getHeight(S.window);
            if (width > 0 && height > 0) {
                int64_t rc = attach_window(S.window, width, height);
                LOGI("attached %ux%u rc=%lld", width, height, (long long)rc);
                if (rc != 0) {
                    S.attach_retry_after_ms = now + ATTACH_RETRY_MS;
                }
            }
        }
    }
    return 0;
}

/* Render thread only. A relayed attach: the program asked for a window surface
 * without knowing the window, so bind the live one. */
static int64_t relay_attach(const uint64_t *a) {
    uint32_t width = (uint32_t)a[2];
    uint32_t height = (uint32_t)a[3];

    if (S.ctx == 0 || a[0] != (uint64_t)S.ctx) {
        set_shim_error("invalid context");
        return -1;
    }
    if (S.window == NULL) {
        set_shim_error("no surface attached");
        return -11;
    }
    if (width == 0 || height == 0) {
        width = (uint32_t)ANativeWindow_getWidth(S.window);
        height = (uint32_t)ANativeWindow_getHeight(S.window);
    }
    S.attach_suspended = 0;
    /* An ANativeWindow carries one Vulkan surface. The window is usually bound
     * already (the shim attaches as soon as the program has a context), and
     * creating a second surface on it fails with ERROR_NATIVE_WINDOW_IN_USE_KHR.
     * So an attach to the bound window applies the requested extent, which
     * records a reconfiguration exactly as a fresh attach would. */
    if (S.attached) {
        return jolt_wgpu_resize(S.ctx, width, height);
    }
    return attach_window(S.window, width, height);
}

/* Render thread only. One record: [0] u32 size, [4] u32 version, [8] u32 pixel
 * width, [12] u32 pixel height, [16] u32 dpi * 1000, [20] u32 surface state,
 * [24] u32 attached, [28] reserved. */
static int64_t host_facts(uint8_t *out, size_t cap) {
    ANativeWindow *window = S.window;

    if (cap < RELAY_FACTS_BYTES) {
        return -1;
    }
    memset(out, 0, RELAY_FACTS_BYTES);
    relay_put_u32(out + 0, RELAY_FACTS_BYTES);
    relay_put_u32(out + 4, RELAY_FACTS_VERSION);
    if (window != NULL) {
        relay_put_u32(out + 8, (uint32_t)ANativeWindow_getWidth(window));
        relay_put_u32(out + 12, (uint32_t)ANativeWindow_getHeight(window));
    }
    relay_put_u32(out + 16, (uint32_t)S.dpi_milli);
    relay_put_u32(out + 20, (uint32_t)(window != NULL ? RELAY_SURFACE_READY : RELAY_SURFACE_NONE));
    relay_put_u32(out + 24, (uint32_t)S.attached);
    return RELAY_FACTS_BYTES;
}

/* Render thread only. Drains queued pointer packets into the caller's buffer. */
static int64_t host_input(uint8_t *out, size_t cap) {
    size_t max = cap / RELAY_INPUT_BYTES;
    size_t n;

    pthread_mutex_lock(&g_mu);
    n = S.q_len < max ? S.q_len : max;
    if (n > 0) {
        memcpy(out, S.queue, n * RELAY_INPUT_BYTES);
        memmove(S.queue, S.queue + n * RELAY_INPUT_BYTES, (S.q_len - n) * RELAY_INPUT_BYTES);
        S.q_len -= n;
    }
    pthread_mutex_unlock(&g_mu);
    return (int64_t)(n * RELAY_INPUT_BYTES);
}

static int64_t dispatch(uint32_t fn, const uint64_t *a, const uint8_t *in, uint8_t *out) {
    switch (fn) {
#define RELAY_CASE(id, name, in_slot, in_len_slot, out_slot, out_cap_slot, call) \
    case RELAY_FN_##id:                                                          \
        return (int64_t)name call;
        RELAY_ABI_FUNCS(RELAY_CASE)
#undef RELAY_CASE
    default:
        return -1;
    }
}

/* Render thread only. Serves one request. Returns 0 when the client is gone
 * or the stream can no longer be trusted. */
static int serve_client(int fd) {
    uint8_t hdr[RELAY_REQ_HDR_BYTES];
    uint8_t rsp[RELAY_RSP_HDR_BYTES];
    uint64_t a[RELAY_ARGS];
    const uint8_t *in = NULL;
    uint8_t *out = NULL;
    size_t cap = 0;
    uint32_t fn;
    uint32_t in_len;
    uint32_t out_len = 0;
    int64_t rc = 0;
    int i;

    if (recv_header(fd, hdr) != 1 || relay_get_u32(hdr) != RELAY_REQ_MAGIC) {
        return 0;
    }
    fn = relay_get_u32(hdr + 4);
    in_len = relay_get_u32(hdr + 88);
    for (i = 0; i < RELAY_ARGS; i++) {
        a[i] = relay_get_u64(hdr + 8 + 8 * (size_t)i);
    }
    if (in_len > RELAY_MAX_PAYLOAD) {
        LOGE("refusing a %u byte payload", in_len);
        return 0;
    }
    if (in_len > 0) {
        if ((size_t)in_len > S.in_cap) {
            uint8_t *grown = realloc(S.in_buf, in_len);
            if (grown == NULL) {
                set_shim_error("relay: out of memory");
                rc = -1;
                goto respond;
            }
            S.in_buf = grown;
            S.in_cap = in_len;
        }
        if (recv_all(fd, S.in_buf, in_len) != 0) {
            return 0;
        }
        in = S.in_buf;
    }

    /* The call's length argument must describe exactly the bytes delivered:
     * the real library builds its input slice from that slot, so a client
     * claiming more than it sent would read past the payload. The legitimate
     * stub always frames the two equal. */
    if (fn < RELAY_ABI_COUNT && relay_slots[fn].in >= 0 &&
        a[relay_slots[fn].in_len] != (uint64_t)in_len) {
        set_shim_error("relay: payload length does not match the length argument");
        rc = -1;
        goto respond;
    }

    /* Every request, host calls included, first brings the real surface in step
     * with the live window, so facts never lag behind what the next GPU call
     * would do. */
    if (sync_surface()) {
        set_shim_error("relay: host is stopping");
        rc = -1;
        goto respond;
    }

    if (fn == RELAY_FN_HOST_FACTS || fn == RELAY_FN_HOST_INPUT) {
        cap = a[0];
        if (cap == 0 || cap > RELAY_MAX_PAYLOAD) {
            rc = -1;
            goto respond;
        }
        out = malloc(cap);
        if (out == NULL) {
            rc = -1;
            goto respond;
        }
        rc = fn == RELAY_FN_HOST_FACTS ? host_facts(out, cap) : host_input(out, cap);
        if (rc >= 0 && (size_t)rc <= cap) {
            out_len = (uint32_t)rc;
        }
        goto respond;
    }

    if (fn >= RELAY_ABI_COUNT) {
        set_shim_error("relay: unknown function");
        rc = -1;
        goto respond;
    }
    if (fn == RELAY_FN_7) {
        rc = relay_attach(a);
        goto respond;
    }
    if (fn == RELAY_FN_4 && S.error_valid) {
        /* Describe the shim's own refusal exactly as the real call would. */
        size_t n = strlen(S.error);
        S.error_valid = 0;
        cap = (size_t)a[1];
        if (cap > RELAY_MAX_PAYLOAD) {
            rc = -1;
            goto respond;
        }
        out = cap > 0 ? malloc(cap) : NULL;
        if (cap > 0 && out == NULL) {
            rc = -1;
            goto respond;
        }
        if (cap > 0) {
            size_t k = n < cap - 1 ? n : cap - 1;
            memcpy(out, S.error, k);
            out[k] = 0;
        }
        rc = (int64_t)n;
        if ((size_t)n <= cap) {
            out_len = (uint32_t)n;
        }
        goto respond;
    }
    cap = relay_slots[fn].out_cap >= 0 ? a[relay_slots[fn].out_cap] : 0;
    if (cap > RELAY_MAX_PAYLOAD) {
        set_shim_error("relay: output capacity too large");
        rc = -1;
        goto respond;
    }
    if (relay_slots[fn].out >= 0 && cap > 0) {
        out = malloc(cap);
        if (out == NULL) {
            set_shim_error("relay: out of memory");
            rc = -1;
            goto respond;
        }
    }
    rc = dispatch(fn, a, in, out);
    if (rc >= 0 && out != NULL && (uint64_t)rc <= cap) {
        out_len = (uint32_t)rc;
    }
    /* Track the context and surface the same way the real library does. */
    if (fn == RELAY_FN_5 && rc > 0) {
        S.ctx = rc;
    } else if (fn == RELAY_FN_6 && rc == 0) {
        S.ctx = 0;
        S.attached = 0;
    } else if (fn == RELAY_FN_8 && rc == 0) {
        S.attached = 0;
        S.attach_suspended = 1;
    }

respond:
    memset(rsp, 0, sizeof rsp);
    relay_put_u32(rsp, RELAY_RSP_MAGIC);
    relay_put_u64(rsp + 4, (uint64_t)rc);
    relay_put_u32(rsp + 12, out_len);
    if (send_all(fd, rsp, sizeof rsp) != 0) {
        free(out);
        return 0;
    }
    if (out_len > 0 && send_all(fd, out, out_len) != 0) {
        free(out);
        return 0;
    }
    free(out);
    return 1;
}

static void reap_child(int block) {
    int status = 0;
    pid_t r;

    if (S.child <= 0) {
        return;
    }
    r = waitpid(S.child, &status, block ? 0 : WNOHANG);
    while (r < 0 && errno == EINTR) {
        r = waitpid(S.child, &status, block ? 0 : WNOHANG);
    }
    if (r == S.child) {
        LOGI("jolt child %d exited (status 0x%x)", (int)S.child, status);
        S.child = -1;
    }
}

static void shutdown_render(int client) {
    if (client >= 0) {
        close(client);
    }
    if (S.window != NULL) {
        release_window();
    }
    if (S.ctx != 0) {
        jolt_wgpu_destroy_context(S.ctx);
        S.ctx = 0;
    }
    if (S.listen_fd >= 0) {
        close(S.listen_fd);
        S.listen_fd = -1;
        unlink(S.sock_path);
    }
    if (S.child > 0) {
        /* Give the program a moment to exit on its own, then make sure. */
        int waited;
        kill(S.child, SIGTERM);
        for (waited = 0; waited < 40; waited++) {
            reap_child(0);
            if (S.child <= 0) {
                break;
            }
            usleep(50000);
        }
        if (S.child > 0) {
            kill(S.child, SIGKILL);
        }
        reap_child(1);
    }
    free(S.in_buf);
    S.in_buf = NULL;
    S.in_cap = 0;
    pthread_mutex_lock(&g_mu);
    /* From here on the UI thread releases any window on its own. */
    S.thread_alive = 0;
    S.release_done = S.release_request;
    pthread_cond_broadcast(&g_cv);
    pthread_mutex_unlock(&g_mu);
    LOGI("render thread stopped");
}

static void *render_main(void *argument) {
    int client = -1;

    (void)argument;
    LOGI("render thread ready; waiting for the program on %s", S.sock_path);
    for (;;) {
        struct pollfd fds[3];
        int count = 0;
        int idx_wake = -1;
        int idx_listen = -1;
        int idx_client = -1;
        int ready;

        fds[count].fd = S.wake_fd;
        fds[count].events = POLLIN;
        fds[count].revents = 0;
        idx_wake = count++;
        if (S.listen_fd >= 0) {
            fds[count].fd = S.listen_fd;
            fds[count].events = POLLIN;
            fds[count].revents = 0;
            idx_listen = count++;
        }
        if (client >= 0) {
            fds[count].fd = client;
            fds[count].events = POLLIN;
            fds[count].revents = 0;
            idx_client = count++;
        }
        /* The timeout only exists to notice the child's exit. */
        ready = poll(fds, (nfds_t)count, 1000);
        if (ready < 0) {
            if (errno == EINTR) {
                continue;
            }
            LOGE("poll: %s", strerror(errno));
            break;
        }
        if (idx_wake >= 0 && fds[idx_wake].revents != 0) {
            uint64_t value = 0;
            ssize_t ignored = read(S.wake_fd, &value, sizeof value);
            (void)ignored;
            if (sync_surface()) {
                break;
            }
        }
        if (idx_listen >= 0 && (fds[idx_listen].revents & POLLIN) != 0) {
            int accepted = accept(S.listen_fd, NULL, NULL);
            if (accepted < 0) {
                LOGW("accept: %s", strerror(errno));
            } else if (client >= 0) {
                LOGW("refusing a second relay client");
                close(accepted);
            } else {
                struct ucred cred;
                socklen_t cred_len = sizeof cred;
                if (getsockopt(accepted, SOL_SOCKET, SO_PEERCRED, &cred, &cred_len) != 0 ||
                    cred.pid != S.child) {
                    LOGW("refusing a relay client that is not the jolt child");
                    close(accepted);
                } else {
                    client = accepted;
                    /* The child connects once; closing the listener ends any
                     * unauthenticated reconnection after it dies. */
                    close(S.listen_fd);
                    S.listen_fd = -1;
                    unlink(S.sock_path);
                    LOGI("program connected");
                }
            }
        }
        if (idx_client >= 0 && fds[idx_client].revents != 0) {
            if (!serve_client(client)) {
                close(client);
                client = -1;
                LOGI("program disconnected");
            }
        }
        reap_child(0);
    }
    shutdown_render(client);
    return NULL;
}

static pid_t spawn_child(void) {
    /* PATH_MAX for the directory plus the longest suffix each name carries. */
    char exe[PATH_MAX + 64];
    char log_path[PATH_MAX + 64];
    char tmp_dir[PATH_MAX + 64];
    char env_home[PATH_MAX + 64];
    char env_tmp[PATH_MAX + 64];
    char env_ld[PATH_MAX + 64];
    char env_lib[PATH_MAX + 64];
    char env_sock[PATH_MAX + 64];
    char *argv[] = {exe, (char *)RELAY_PROGRAM, NULL};
    char *envp[] = {env_home,    env_tmp, env_ld,        env_lib,
                    env_sock,    "PATH=/system/bin:/vendor/bin", "LANG=C.UTF-8",
                    NULL};
    int log_fd;
    pid_t pid;

    snprintf(exe, sizeof exe, "%s/libjolt.so", S.lib_dir);
    snprintf(log_path, sizeof log_path, "%s/jolt.log", S.home);
    snprintf(tmp_dir, sizeof tmp_dir, "%s/tmp", S.home);
    mkdir(tmp_dir, 0700);
    snprintf(env_home, sizeof env_home, "HOME=%s", S.home);
    snprintf(env_tmp, sizeof env_tmp, "TMPDIR=%s", tmp_dir);
    snprintf(env_ld, sizeof env_ld, "LD_LIBRARY_PATH=%s", S.lib_dir);
    snprintf(env_lib, sizeof env_lib, "JOLT_WGPU_LIBRARY=%s/libjolt_wgpu_relay.so", S.lib_dir);
    snprintf(env_sock, sizeof env_sock, "EARTHMOON_RELAY_SOCKET=%s", S.sock_path);

    log_fd = open(log_path, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
    if (log_fd < 0) {
        LOGE("open %s: %s", log_path, strerror(errno));
        return -1;
    }
    /* The environment is built before the fork: between fork and execve only
     * async-signal-safe calls are allowed (dup2, chdir, execve, write, _exit). */
    pid = fork();
    if (pid == 0) {
        static const char failure[] = "execve libjolt.so failed\n";
        dup2(log_fd, STDOUT_FILENO);
        dup2(log_fd, STDERR_FILENO);
        /* jolt finds deps.edn and the program relative to its working directory. */
        chdir(S.home);
        execve(exe, argv, envp);
        (void)write(STDERR_FILENO, failure, sizeof failure - 1);
        _exit(127);
    }
    close(log_fd);
    if (pid < 0) {
        LOGE("fork: %s", strerror(errno));
        return -1;
    }
    LOGI("started jolt as pid %d (%s)", (int)pid, exe);
    return pid;
}

/* Finishes a previous run, if any, and waits for its render thread. */
static void join_previous(void) {
    pthread_t thread;
    int running;

    pthread_mutex_lock(&g_mu);
    running = S.thread_running;
    if (running) {
        S.stopping = 1;
        S.release_request++;
    }
    thread = S.thread;
    pthread_mutex_unlock(&g_mu);
    if (running) {
        wake_render();
        pthread_join(thread, NULL);
        S.thread_running = 0;
        close(S.wake_fd);
        S.wake_fd = -1;
        free(S.queue);
        S.queue = NULL;
        S.q_len = 0;
    }
}

static int start(const char *home, const char *lib_dir, int32_t dpi_milli) {
    struct sockaddr_un addr;
    int rc;

    join_previous();

    S.queue = malloc(INPUT_QUEUE_CAP * RELAY_INPUT_BYTES);
    if (S.queue == NULL) {
        return -1;
    }
    S.q_len = 0;
    S.dpi_milli = dpi_milli > 0 ? dpi_milli : 1000;
    S.ctx = 0;
    S.attached = 0;
    S.attach_suspended = 0;
    S.attach_retry_after_ms = 0;
    S.window = NULL;
    S.error_valid = 0;
    S.pending_window = NULL;
    S.release_request = 0;
    S.release_done = 0;
    S.stopping = 0;
    snprintf(S.home, sizeof S.home, "%s", home);
    snprintf(S.lib_dir, sizeof S.lib_dir, "%s", lib_dir);
    snprintf(S.sock_path, sizeof S.sock_path, "%s/relay.sock", home);
    unlink(S.sock_path);

    S.listen_fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (S.listen_fd < 0) {
        LOGE("socket: %s", strerror(errno));
        return -1;
    }
    memset(&addr, 0, sizeof addr);
    addr.sun_family = AF_UNIX;
    strcpy(addr.sun_path, S.sock_path);
    rc = bind(S.listen_fd, (struct sockaddr *)&addr, sizeof addr);
    if (rc == 0) {
        /* Owner-only, independent of the process umask: this socket is the
         * child's door to the GPU. */
        rc = chmod(S.sock_path, 0600);
    }
    if (rc == 0) {
        rc = listen(S.listen_fd, 1);
    }
    if (rc != 0) {
        LOGE("relay socket %s: %s", S.sock_path, strerror(errno));
        close(S.listen_fd);
        S.listen_fd = -1;
        return -1;
    }
    S.wake_fd = eventfd(0, EFD_CLOEXEC);
    if (S.wake_fd < 0) {
        LOGE("eventfd: %s", strerror(errno));
        return -1;
    }
    rc = pthread_create(&S.thread, NULL, render_main, NULL);
    if (rc != 0) {
        LOGE("pthread_create: %s", strerror(rc));
        return -1;
    }
    S.thread_running = 1;
    pthread_mutex_lock(&g_mu);
    S.thread_alive = 1;
    pthread_mutex_unlock(&g_mu);
    S.child = spawn_child();
    if (S.child < 0) {
        LOGE("could not start the program");
        /* Stop the half-started shim on the render thread instead of leaving
         * it waiting for a child that will never connect. */
        pthread_mutex_lock(&g_mu);
        S.stopping = 1;
        S.release_request++;
        pthread_mutex_unlock(&g_mu);
        wake_render();
        return -1;
    }
    LOGI("started (home %s, libs %s, dpi %d/1000)", home, lib_dir, (int)S.dpi_milli);
    return 0;
}

/* Signals the render thread and returns at once; it releases the window,
 * closes the socket and reaps the child on its own thread. */
static void stop(void) {
    pthread_mutex_lock(&g_mu);
    if (S.thread_running) {
        S.stopping = 1;
        S.release_request++;
        wake_render();
    }
    pthread_mutex_unlock(&g_mu);
}

static const char *utf8(JNIEnv *env, jstring value) {
    const char *chars = (*env)->GetStringUTFChars(env, value, NULL);
    if (chars == NULL) {
        (*env)->FatalError(env, "EarthMoon: out of memory for a JNI string");
    }
    return chars;
}

JNIEXPORT jint JNICALL Java_world_datom_earthmoon_Native_start(
    JNIEnv *env, jclass type, jstring home, jstring lib_dir, jint dpi_milli) {
    const char *home_chars = utf8(env, home);
    const char *lib_chars = utf8(env, lib_dir);
    jint rc;
    (void)type;
    rc = start(home_chars, lib_chars, (int32_t)dpi_milli);
    (*env)->ReleaseStringUTFChars(env, home, home_chars);
    (*env)->ReleaseStringUTFChars(env, lib_dir, lib_chars);
    return rc == 0 ? 0 : -1;
}

JNIEXPORT void JNICALL Java_world_datom_earthmoon_Native_stop(JNIEnv *env, jclass type) {
    (void)env;
    (void)type;
    stop();
}

/* UI thread. Publishes the new surface; the render thread adopts it and
 * attaches the real swapchain to it on its own thread. */
JNIEXPORT void JNICALL Java_world_datom_earthmoon_Native_surfaceCreated(
    JNIEnv *env, jclass type, jobject surface) {
    ANativeWindow *window = ANativeWindow_fromSurface(env, surface);
    (void)type;
    if (window == NULL) {
        LOGE("ANativeWindow_fromSurface failed");
        return;
    }
    pthread_mutex_lock(&g_mu);
    S.pending_window = window;
    pthread_mutex_unlock(&g_mu);
    wake_render();
}

/* UI thread. Blocks until the render thread has detached and released the
 * window, as the SurfaceView contract requires before the surface goes away.
 * Android tears the surface down after onDestroy, so the render thread may
 * already be gone; then a window it never adopted is released right here (no
 * swapchain was ever bound to it, so a plain reference drop is all it takes).
 * A release that outlasts the bound aborts the process: an ABI-respecting
 * detach can only run on the attaching thread, so returning would let the
 * framework free a window the swapchain may still own. */
JNIEXPORT void JNICALL Java_world_datom_earthmoon_Native_surfaceDestroyed(
    JNIEnv *env, jclass type) {
    struct timespec deadline;
    unsigned request;
    ANativeWindow *orphan = NULL;
    int timed_out = 0;
    (void)env;
    (void)type;

    pthread_mutex_lock(&g_mu);
    request = ++S.release_request;
    pthread_mutex_unlock(&g_mu);
    wake_render();

    clock_gettime(CLOCK_REALTIME, &deadline);
    deadline.tv_sec += RELEASE_WAIT_MS / 1000;
    deadline.tv_nsec += (long)(RELEASE_WAIT_MS % 1000) * 1000000L;
    if (deadline.tv_nsec >= 1000000000L) {
        deadline.tv_sec += 1;
        deadline.tv_nsec -= 1000000000L;
    }
    pthread_mutex_lock(&g_mu);
    while (S.release_done < request && S.thread_alive) {
        int rc = pthread_cond_timedwait(&g_cv, &g_mu, &deadline);
        if (rc == ETIMEDOUT && S.thread_alive) {
            timed_out = 1;
            break;
        }
    }
    if (!S.thread_alive && S.pending_window != NULL) {
        orphan = S.pending_window;
        S.pending_window = NULL;
        S.release_done = request;
    }
    pthread_mutex_unlock(&g_mu);
    if (orphan != NULL) {
        ANativeWindow_release(orphan);
    }
    if (timed_out) {
        LOGE("surface release did not complete within %d ms; aborting", RELEASE_WAIT_MS);
        abort();
    }
}

/* UI thread. One raw pointer fact; positions are view pixels, the time is
 * the MotionEvent's eventTime in microseconds. The shim only queues it. */
JNIEXPORT void JNICALL Java_world_datom_earthmoon_Native_pointer(
    JNIEnv *env, jclass type, jint phase, jint id, jfloat x, jfloat y, jfloat pressure, jlong time_us) {
    uint8_t *record;
    (void)env;
    (void)type;

    pthread_mutex_lock(&g_mu);
    if (S.queue != NULL) {
        if (S.q_len >= INPUT_QUEUE_CAP) {
            memmove(S.queue, S.queue + RELAY_INPUT_BYTES,
                    (INPUT_QUEUE_CAP - 1) * RELAY_INPUT_BYTES);
            S.q_len = INPUT_QUEUE_CAP - 1;
        }
        record = S.queue + S.q_len * RELAY_INPUT_BYTES;
        S.q_len++;
        /* [0] u32 phase, [4] u32 pointer id, [8] i32 x * 1000, [12] i32 y * 1000,
         * [16] u32 pressure * 1000, [20] u64 time_us, [28] reserved */
        relay_put_u32(record + 0, (uint32_t)phase);
        relay_put_u32(record + 4, (uint32_t)id);
        relay_put_u32(record + 8, (uint32_t)(int32_t)lrintf(x * 1000.0f));
        relay_put_u32(record + 12, (uint32_t)(int32_t)lrintf(y * 1000.0f));
        relay_put_u32(record + 16, (uint32_t)(int32_t)lrintf(pressure * 1000.0f));
        relay_put_u64(record + 20, (uint64_t)time_us);
        relay_put_u32(record + 28, 0);
    }
    pthread_mutex_unlock(&g_mu);
}
