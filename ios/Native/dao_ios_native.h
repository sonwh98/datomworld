// dao_ios_native.h — the host-boundary accessors the portable program binds.
//
// demo/earth_moon_ios.jolt declares each of these with defcfn; the Chez heap
// build registers their addresses (see dao_chez.c), so they resolve through
// the same static foreign table as the jolt_wgpu_* archive symbols.
#ifndef DAO_IOS_NATIVE_H
#define DAO_IOS_NATIVE_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

// Writes five uint64 values to `out` and returns the first:
//   [0] state  (0 no surface, 1 surface set)
//   [1] view   (the UIView*, only meaningful when state is 1)
//   [2] pixel width
//   [3] pixel height
//   [4] epoch (bumped on every set/clear, so a re-set or resize is detectable)
int64_t dao_ios_surface_get(void *out);

// Logical points per pixel of the current surface (the content scale factor).
double dao_ios_surface_scale(void);

// Pops the oldest raw pointer fact into `out` (a dao_ios_pointer_fact).
// Returns 1 when a fact was written, 0 when the queue is empty.
int64_t dao_ios_pointer_pop(void *out);

// DAO_IOS_ACTIVE or DAO_IOS_BACKGROUND, as last reported by the host.
int64_t dao_ios_activity(void);

// Monotonic milliseconds (same timebase as the delivered touch timestamps).
double dao_ios_now_ms(void);

// Hands the main thread back to UIKit for up to `seconds`: touch delivery,
// lifecycle notifications and timers run here, between two render ticks.
void dao_ios_pump(double seconds);

// Observation only; none of these feed rendering decisions.
void dao_ios_note_presented(double seconds);
void dao_ios_note_tick(double now_ms);
// The controller's orbit camera this tick, in radians, exactly as the portable
// program holds it (earth-moon-input's :playback :camera). Observation only.
void dao_ios_note_camera(double yaw, double pitch);
void dao_ios_note_gesture(const char *kind, const char *phase, double dx, double dy,
                          double seconds);

// 1 once the host asked the loop to end (dao_ios_request_stop): the driver
// ends its loop at the next tick, as it does for a --frames budget.
int32_t dao_ios_stop_requested(void);

// The driver's outcome, recorded instead of a thrown error: an uncaught error
// would reach the Jolt CLI's handler, which exits the process, and inside an
// app that must not happen. 0 = the loop ended as asked (a --frames budget);
// anything else is a fault the host shows as plain text.
void dao_ios_finish(int64_t code);

// The loop's final status once the script has returned: dao_ios_finish's code
// when the driver recorded one, else the script's own return status.
int dao_ios_conclude(int script_status);

// Records the loop's status (dao_ios_exit_code() reads it back).
void dao_ios_record_exit(int code);

// Registers every symbol above plus the 23 jolt_wgpu_* exports in Chez's static
// foreign table. Passed to Sbuild_heap as its custom init; the command-line
// probe harness (tools/earth-moon-ios-app/probe.sh) hands the same function to
// Chez's own main.c via -DCUSTOM_INIT, so the probe links what the app links.
void dao_ios_register_symbols(void);

#ifdef __cplusplus
}
#endif
#endif // DAO_IOS_NATIVE_H
