// dao_chez.c — the archive-link shape: the Chez tpb64l runtime is linked into
// the executable, and the batch ABI plus the host boundary are bound through
// Chez's static foreign-symbol table rather than a dlopen'd library.
//
// This is the registration proven by tools/chez-ios.md's 2026-12-01 simulator
// gates (Sforeign_symbol for every jolt_wgpu_* export, then the Jolt handler's
// defcfn declarations resolve by name), without that harness's test-only GC
// coordinator and fixtures.
#include "scheme.h"

#include "dao_ios.h"
#include "dao_ios_native.h"
#include "jolt_wgpu_abi.h"

#include <copyfile.h>
#include <errno.h>
#include <limits.h>
#include <sys/stat.h>
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>

#define REGISTER(symbol) Sforeign_symbol(#symbol, (void *)(symbol))

void dao_ios_register_symbols(void) {
    // The layout-1 batch ABI: exports-legacy.darwin plus the test-readback gate.
    REGISTER(jolt_wgpu_layout_version);
    REGISTER(jolt_wgpu_extension_bits);
    REGISTER(jolt_wgpu_device_epoch);
    REGISTER(jolt_wgpu_enable_extensions);
    REGISTER(jolt_wgpu_last_error);
    REGISTER(jolt_wgpu_create_context);
    REGISTER(jolt_wgpu_destroy_context);
    REGISTER(jolt_wgpu_attach_surface);
    REGISTER(jolt_wgpu_detach_surface);
    REGISTER(jolt_wgpu_resize);
    REGISTER(jolt_wgpu_query_capabilities);
    REGISTER(jolt_wgpu_create_buffer);
    REGISTER(jolt_wgpu_create_texture);
    REGISTER(jolt_wgpu_create_texture_view);
    REGISTER(jolt_wgpu_create_sampler);
    REGISTER(jolt_wgpu_create_pipeline);
    REGISTER(jolt_wgpu_write_buffer);
    REGISTER(jolt_wgpu_write_texture);
    REGISTER(jolt_wgpu_write_texture_region);
    REGISTER(jolt_wgpu_destroy_resource);
    REGISTER(jolt_wgpu_submit_frame);
    REGISTER(jolt_wgpu_poll);
    REGISTER(jolt_wgpu_test_readback);
    // The host boundary the portable program reads.
    REGISTER(dao_ios_surface_get);
    REGISTER(dao_ios_surface_scale);
    REGISTER(dao_ios_pointer_pop);
    REGISTER(dao_ios_activity);
    REGISTER(dao_ios_now_ms);
    REGISTER(dao_ios_pump);
    REGISTER(dao_ios_note_presented);
    REGISTER(dao_ios_note_tick);
    REGISTER(dao_ios_note_camera);
    REGISTER(dao_ios_note_gesture);
    REGISTER(dao_ios_finish);
    REGISTER(dao_ios_stop_requested);
}

static int fail(const char *what, int code) {
    fprintf(stderr, "DAO_IOS_BOOT FAIL %s (errno=%d)\n", what, errno);
    fflush(stderr);
    dao_ios_record_exit(code);
    return code;
}

extern const char *dao_ios_bundle_root(void);
extern const char *dao_ios_executable_path(void);

int dao_ios_run(int argc, const char **argv) {
    const char *root = dao_ios_bundle_root();
    char jolt_path[PATH_MAX * 2], project_path[PATH_MAX * 2];

    snprintf(jolt_path, sizeof jolt_path, "%s/jolt", root);
    snprintf(project_path, sizeof project_path, "%s/project", root);

    // The environment bin/jolt establishes, reproduced in-process.
    setenv("JOLT_PWD", project_path, 1); // the project directory (deps.edn lives here)
    // dao.postgraphics.wgpu always loads a library by path. Here that library is
    // the running executable itself: the archive is linked into it, so the path
    // names the image that holds the ABI (and dlopen of the running executable
    // is the process handle). Static registration above is the actual resolver.
    setenv("JOLT_WGPU_LIBRARY", dao_ios_executable_path(), 1);
    // The loader's per-namespace AOT cache stays ON (its default): a required
    // namespace is fasl'd on its first load and `load`ed on every later one. On
    // the interpreted portable-bytecode Chez that is the difference between a
    // launch measured in minutes and one measured in seconds. warm.sh warms it
    // once on this same runtime with the driver's own require closure and the
    // bundle ships it under jolt-aot-cache/; it is copied to a writable place
    // so later misses can still be written. With no bundled cache the first
    // launch simply warms one in place. DAO_JOLT_CACHE_DIR overrides the
    // location for build tooling only.
    static char bundled_cache[PATH_MAX * 4], cache[PATH_MAX * 4];
    snprintf(bundled_cache, sizeof bundled_cache, "%s/jolt-aot-cache", root);
    const char *home = getenv("HOME");
    snprintf(cache, sizeof cache, "%s/Library/Caches/dao-jolt-aot", (home && *home) ? home : root);
    struct stat st;
    if (stat(cache, &st) != 0 && stat(bundled_cache, &st) == 0 && S_ISDIR(st.st_mode)) {
        // Best effort: an unwritable cache only means compiling in memory.
        (void)copyfile(bundled_cache, cache, NULL, COPYFILE_ALL | COPYFILE_RECURSIVE);
    }
    const char *override = getenv("DAO_JOLT_CACHE_DIR");
    setenv("JOLT_CACHE_DIR", (override && *override) ? override : cache, 1);
    // iOS apps cannot spawn processes; compile any cache miss in-process.
    setenv("JOLT_AOT_ASYNC", "0", 1);
    // The runtime enables its tail-frame history tracing unless told otherwise
    // (host/chez/compile-eval.ss jolt-trace-init-from-env!): the emitter adds a
    // per-function history push to every function compiled in the run. That is
    // a backtrace diagnostic, not something an app wants in its frame path, so
    // it is off here; its absence is also what names the AOT cache generation
    // the app loads (warm.sh goes through this same dao_ios_run, so it warms
    // the generation the app then loads).
    setenv("JOLT_TRACE", "0", 1);
    // Chez finds petite.boot / scheme.boot next to the executable already; this
    // makes the lookup explicit for the bundle root.
    setenv("SCHEMEHEAPDIRS", root, 1);

    // cli.ss loads the runtime by paths relative to the Jolt repository root.
    if (chdir(jolt_path) != 0) return fail("chdir to the staged Jolt root", 70);
    if (access("host/chez/cli.ss", R_OK) != 0) return fail("host/chez/cli.ss is missing", 70);
    if (access("vendor/irregex/irregex.scm", R_OK) != 0) {
        return fail("Jolt vendor/irregex is missing (submodules not staged)", 70);
    }

    // The interpreter's machine type is the Scheme runtime's to report; the
    // driver prints it from (machine-type) rather than C asserting it here.
    fprintf(stdout, "DAO_IOS_BOOT root=%s\n", root);
    fflush(stdout);

    Sscheme_init(NULL);
    Sregister_boot_file("petite.boot");
    Sregister_boot_file("scheme.boot");
    Sbuild_heap("scheme", dao_ios_register_symbols);

    // Equivalent to: scheme --script host/chez/cli.ss <argv...>, where argv
    // here is the Jolt CLI's own arguments (-Srepro -M:jolt <driver> ...).
    int rc = Sscheme_script("host/chez/cli.ss", argc, argv);
    int status = dao_ios_conclude(rc);
    fprintf(stdout, "DAO_IOS_EXIT code=%d presented=%lld pushed=%lld dropped=%lld\n", status,
            (long long)dao_ios_presented_count(), (long long)dao_ios_pointer_pushed_count(),
            (long long)dao_ios_pointer_dropped_count());
    fflush(stdout);
    return status;
}
