// dao_ios.h — the iOS host boundary (C ABI).
//
// Two-column boundary (owner law, iOS launcher round):
//
//   Swift (host effects ONLY)              |  WGPU (ALL rendering)
//   ---------------------------------------|--------------------------------------
//   app/scene lifecycle, launcher icon,    |  every pixel of the earth-moon
//   fullscreen view hosting CAMetalLayer   |  scene, every frame
//   view handoff into the native path      |  swapchain/present to that layer
//   UITouch -> raw :input/pointer facts    |  camera/scene response computed by
//   archive/process loading, loop ownership|  the portable program from the facts
//
// This header is the only surface between those columns. Swift calls the
// *_push / *_set_surface / *_set_activity / *_run entry points to deliver host
// effects. The portable program (Jolt on Chez, demo/earth_moon_ios.jolt) calls
// the remaining dao_ios_* accessors through defcfn to read those facts and to
// pace its loop. Nothing here interprets a gesture, a camera, or the scene:
// pointer facts are raw (identity, phase, position, time, pressure), and
// dao.gui.event inside the portable program does all recognition.
#ifndef DAO_IOS_H
#define DAO_IOS_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

// Pointer phases, in dao.gui.event's pointer vocabulary.
enum {
    DAO_IOS_POINTER_DOWN = 0,
    DAO_IOS_POINTER_MOVE = 1,
    DAO_IOS_POINTER_UP = 2,
    DAO_IOS_POINTER_CANCEL = 3,
};

// App activity, as the host reports it to the render loop.
enum {
    DAO_IOS_INACTIVE = 0,
    DAO_IOS_ACTIVE = 1,
    DAO_IOS_BACKGROUND = 2,
};

// One raw touch fact. Coordinates are pixels with the origin at the top-left
// of the render view; the portable program owns the y-up logical transform.
// The layout is fixed: the Jolt driver reads it by byte offset.
typedef struct dao_ios_pointer_fact {
    int64_t id;           // host pointer id, unique among live pointers
    int64_t time_us;      // monotonic microseconds
    double x;             // pixel x
    double y;             // pixel y
    double pressure;      // normalized [0,1]; 0.0 when hardware reports none
    double major_radius;  // contact radius in logical points; 0.0 when unknown
    int32_t phase;        // DAO_IOS_POINTER_*
    int32_t buttons;      // 1 while in contact, 0 for up/cancel
} dao_ios_pointer_fact;

// ---- Swift -> native --------------------------------------------------------

// Queue one raw pointer fact (FIFO). Returns false (and counts a drop) only if
// the queue is full; a drop is reported, never silently swallowed.
bool dao_ios_pointer_push(const dao_ios_pointer_fact *fact);

// The fullscreen render view and its current pixel extent. Called whenever the
// view's drawable size changes; the render loop reattaches on the next tick.
void dao_ios_set_surface(void *view, uint32_t pixel_width, uint32_t pixel_height, double scale);

// The view is gone or the app is backgrounded: the render loop detaches.
void dao_ios_clear_surface(void);

// DAO_IOS_ACTIVE / DAO_IOS_BACKGROUND.
void dao_ios_set_activity(int32_t state);

// Ask a running loop to end at its next tick with status 0, the same way a
// --frames budget ends it. Loop ownership is the host's.
void dao_ios_request_stop(void);

// Enter the archive-linked Chez + Jolt runtime on the calling thread, which
// must be the main thread (the UIKit surface ABI requires it), and run the
// driver in argv. Returns the driver's exit status after the loop ends: a
// fatal error, or a --frames budget in tests. argv[0] is the program name.
int dao_ios_run(int argc, const char **argv);

// ---- Observation (tests and evidence); none of these drive rendering --------

int64_t dao_ios_presented_count(void);
int64_t dao_ios_pointer_pushed_count(void);
int64_t dao_ios_pointer_dropped_count(void);
double dao_ios_last_seconds(void);
double dao_ios_last_tick_ms(void);
int32_t dao_ios_surface_state(void);  // 0 none, 1 set
int32_t dao_ios_activity_state(void); // DAO_IOS_ACTIVE / DAO_IOS_BACKGROUND, as last set

// The last gesture dao.gui.event delivered to the controller, as the portable
// program relayed it: the kind and phase names, and the payload delta the
// recognizer computed. Count is the number of gesture events relayed.
int64_t dao_ios_gesture_count(void);
double dao_ios_gesture_dx(void);
double dao_ios_gesture_dy(void);
void dao_ios_gesture_name(char *buf, size_t cap);
/// The controller's orbit camera (radians) as last relayed: a {:yaw :pitch} pair.
void dao_ios_camera(double *yaw, double *pitch);
/// Pops the oldest raw fact (observation/tests). False when the queue is empty.
bool dao_ios_pop_fact(dao_ios_pointer_fact *out);
int64_t dao_ios_exit_code(void);      // last dao_ios_run result
int32_t dao_ios_stop_requested(void); // 1 once dao_ios_request_stop was called

#ifdef __cplusplus
}
#endif
#endif // DAO_IOS_H
