// dao_ios.c — the host boundary's C half: a raw-fact queue, the surface
// handoff slot, and the counters the tests and the evidence log read.
//
// Everything here is main-thread (UIKit delivers touches on main and the render
// loop runs on main); the lock only makes the queue honest if that ever changes.
#include "dao_ios.h"
#include "dao_ios_native.h"

#include <os/lock.h>
#include <stddef.h>
#include <stdio.h>
#include <string.h>
#include <time.h>

// The Jolt driver reads dao_ios_pointer_fact by byte offset (see the fact-*
// constants in demo/earth_moon_ios.jolt). These assertions turn any layout
// change into a compile error here instead of a silent misread there.
_Static_assert(sizeof(dao_ios_pointer_fact) == 56, "dao_ios_pointer_fact size");
_Static_assert(offsetof(dao_ios_pointer_fact, id) == 0, "fact.id offset");
_Static_assert(offsetof(dao_ios_pointer_fact, time_us) == 8, "fact.time_us offset");
_Static_assert(offsetof(dao_ios_pointer_fact, x) == 16, "fact.x offset");
_Static_assert(offsetof(dao_ios_pointer_fact, y) == 24, "fact.y offset");
_Static_assert(offsetof(dao_ios_pointer_fact, pressure) == 32, "fact.pressure offset");
_Static_assert(offsetof(dao_ios_pointer_fact, major_radius) == 40, "fact.major_radius offset");
_Static_assert(offsetof(dao_ios_pointer_fact, phase) == 48, "fact.phase offset");
_Static_assert(offsetof(dao_ios_pointer_fact, buttons) == 52, "fact.buttons offset");

#define QUEUE_CAPACITY 1024u

static os_unfair_lock g_lock = OS_UNFAIR_LOCK_INIT;
static dao_ios_pointer_fact g_queue[QUEUE_CAPACITY];
static uint32_t g_head, g_tail; // next to pop / next to push; count = tail - head

static struct {
    int32_t state; // 0 none, 1 set
    void *view;
    uint32_t width, height;
    double scale;
    uint64_t epoch;
} g_surface;

static int32_t g_activity = DAO_IOS_ACTIVE;

static int64_t g_presented, g_pushed, g_dropped;
static double g_last_seconds, g_last_tick_ms;

// The last gesture dao.gui.event delivered to the controller, exactly as the
// driver relayed it (kind, phase, and the payload delta the RECOGNIZER
// computed). Tests read these; nothing renders from them.
static int64_t g_gestures;
static char g_gesture_kind[24], g_gesture_phase[16];
static double g_gesture_dx, g_gesture_dy, g_gesture_seconds;
// The controller's orbit camera as last relayed by the driver.
static double g_camera_yaw, g_camera_pitch;
static int g_exit_valid = 0, g_exit_code = -1;
// The host asks the loop to end at its next tick. A bounded test run ends by
// what it has observed instead of by a frame count it cannot time in advance.
static int32_t g_stop_requested;

static double monotonic_ms(void) {
    return (double)clock_gettime_nsec_np(CLOCK_UPTIME_RAW) / 1000000.0;
}

// ---- Swift -> native --------------------------------------------------------

bool dao_ios_pointer_push(const dao_ios_pointer_fact *fact) {
    os_unfair_lock_lock(&g_lock);
    bool ok = (uint32_t)(g_tail - g_head) < QUEUE_CAPACITY;
    if (ok) {
        g_queue[g_tail & (QUEUE_CAPACITY - 1u)] = *fact;
        g_tail++;
    }
    g_pushed++;
    if (!ok) g_dropped++;
    os_unfair_lock_unlock(&g_lock);
    return ok;
}

void dao_ios_set_surface(void *view, uint32_t pixel_width, uint32_t pixel_height, double scale) {
    os_unfair_lock_lock(&g_lock);
    g_surface.view = view;
    g_surface.width = pixel_width;
    g_surface.height = pixel_height;
    g_surface.scale = scale > 0.0 ? scale : 1.0;
    g_surface.state = (view != NULL && pixel_width > 0 && pixel_height > 0) ? 1 : 0;
    g_surface.epoch++;
    os_unfair_lock_unlock(&g_lock);
    fprintf(stdout, "DAO_IOS_SURFACE state=%d pixels=%ux%u scale=%.3f epoch=%llu\n",
            g_surface.state, (unsigned)pixel_width, (unsigned)pixel_height, g_surface.scale,
            (unsigned long long)g_surface.epoch);
    fflush(stdout);
}

void dao_ios_clear_surface(void) {
    os_unfair_lock_lock(&g_lock);
    g_surface.state = 0;
    g_surface.view = NULL;
    g_surface.epoch++;
    os_unfair_lock_unlock(&g_lock);
    fprintf(stdout, "DAO_IOS_SURFACE cleared epoch=%llu\n", (unsigned long long)g_surface.epoch);
    fflush(stdout);
}

void dao_ios_set_activity(int32_t state) {
    g_activity = state;
    fprintf(stdout, "DAO_IOS_ACTIVITY state=%d\n", (int)state);
    fflush(stdout);
}

int64_t dao_ios_presented_count(void) { return g_presented; }
int64_t dao_ios_pointer_pushed_count(void) { return g_pushed; }
int64_t dao_ios_pointer_dropped_count(void) { return g_dropped; }
double dao_ios_last_seconds(void) { return g_last_seconds; }
double dao_ios_last_tick_ms(void) { return g_last_tick_ms; }
int32_t dao_ios_surface_state(void) { return g_surface.state; }
int32_t dao_ios_activity_state(void) { return g_activity; }
int64_t dao_ios_exit_code(void) { return g_exit_valid ? g_exit_code : -1; }
int64_t dao_ios_gesture_count(void) { return g_gestures; }
double dao_ios_gesture_dx(void) { return g_gesture_dx; }
double dao_ios_gesture_dy(void) { return g_gesture_dy; }
/// Copies the last gesture's kind then phase ("pan update") into buf.
void dao_ios_gesture_name(char *buf, size_t cap) {
    snprintf(buf, cap, "%s %s", g_gesture_kind, g_gesture_phase);
}

void dao_ios_record_exit(int code) {
    g_exit_code = code;
    g_exit_valid = 1;
}

void dao_ios_request_stop(void) { g_stop_requested = 1; }
int32_t dao_ios_stop_requested(void) { return g_stop_requested; }

// ---- portable program -> host -----------------------------------------------

int64_t dao_ios_surface_get(void *out) {
    uint64_t *o = (uint64_t *)out;
    os_unfair_lock_lock(&g_lock);
    o[0] = (uint64_t)g_surface.state;
    o[1] = (uint64_t)(uintptr_t)g_surface.view;
    o[2] = g_surface.width;
    o[3] = g_surface.height;
    o[4] = g_surface.epoch;
    int64_t state = g_surface.state;
    os_unfair_lock_unlock(&g_lock);
    return state;
}

double dao_ios_surface_scale(void) {
    os_unfair_lock_lock(&g_lock);
    double scale = g_surface.scale;
    os_unfair_lock_unlock(&g_lock);
    return scale;
}

int64_t dao_ios_pointer_pop(void *out) {
    os_unfair_lock_lock(&g_lock);
    bool ok = g_tail != g_head;
    if (ok) {
        *(dao_ios_pointer_fact *)out = g_queue[g_head & (QUEUE_CAPACITY - 1u)];
        g_head++;
    }
    os_unfair_lock_unlock(&g_lock);
    return ok ? 1 : 0;
}

bool dao_ios_pop_fact(dao_ios_pointer_fact *out) { return dao_ios_pointer_pop(out) == 1; }

int64_t dao_ios_activity(void) { return (int64_t)g_activity; }

double dao_ios_now_ms(void) { return monotonic_ms(); }

void dao_ios_note_presented(double seconds) {
    g_presented++;
    g_last_seconds = seconds;
}

void dao_ios_note_tick(double now_ms) { g_last_tick_ms = now_ms; }

void dao_ios_note_camera(double yaw, double pitch) {
    g_camera_yaw = yaw;
    g_camera_pitch = pitch;
}

void dao_ios_camera(double *yaw, double *pitch) {
    if (yaw) *yaw = g_camera_yaw;
    if (pitch) *pitch = g_camera_pitch;
}

void dao_ios_note_gesture(const char *kind, const char *phase, double dx, double dy,
                          double seconds) {
    g_gestures++;
    snprintf(g_gesture_kind, sizeof g_gesture_kind, "%s", kind ? kind : "?");
    snprintf(g_gesture_phase, sizeof g_gesture_phase, "%s", phase ? phase : "?");
    g_gesture_dx = dx;
    g_gesture_dy = dy;
    g_gesture_seconds = seconds;
    fprintf(stdout, "DAO_IOS_GESTURE kind=%s phase=%s dx=%.3f dy=%.3f seconds=%.6f presented=%lld\n",
            kind ? kind : "?", phase ? phase : "?", dx, dy, seconds, (long long)g_presented);
    fflush(stdout);
}

int dao_ios_conclude(int script_status) {
    // The driver reports its outcome through dao_ios_finish; when it did not,
    // the script's own return status stands.
    if (!g_exit_valid) dao_ios_record_exit(script_status);
    return g_exit_code;
}

void dao_ios_finish(int64_t code) {
    fprintf(stdout, "DAO_IOS_FINISH code=%lld presented=%lld\n", (long long)code,
            (long long)g_presented);
    fflush(stdout);
    dao_ios_record_exit((int)code);
}
