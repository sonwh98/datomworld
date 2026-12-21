// dao_ios_runtime.m — the host boundary's UIKit half: where the bundle and the
// executable live, and the one call that paces the render loop.
#import <Foundation/Foundation.h>
#import <mach-o/dyld.h>

#include "dao_ios.h"
#include "dao_ios_native.h"

// The app bundle root. On iOS every staged runtime resource (Chez boot files,
// the Jolt source tree, the project sources) is copied here flat. Copied into
// static storage: the NSString is autoreleased and this outlives the pool.
const char *dao_ios_bundle_root(void) {
    static char root[PATH_MAX * 2];
    if (root[0] == '\0') {
        strlcpy(root, [[NSBundle mainBundle].resourcePath fileSystemRepresentation], sizeof(root));
    }
    return root;
}

// Path of the running executable. The jolt-wgpu archive is linked statically
// into it, so this is the image whose exported symbols hold the batch ABI.
const char *dao_ios_executable_path(void) {
    static char path[PATH_MAX * 2];
    uint32_t size = (uint32_t)sizeof(path);
    if (_NSGetExecutablePath(path, &size) != 0) return "";
    return path;
}

// Hands the main thread back to UIKit for up to `seconds`. The portable
// program owns the main thread between two ticks (the UIKit surface ABI
// requires the main thread, exactly as the SDL shell's iterate-on-main did);
// this is where touches, lifecycle notifications and timers get delivered, so
// they land as queued raw facts before the next tick reads them.
void dao_ios_pump(double seconds) {
    if (!(seconds > 0.0)) return;
    NSDate *limit = [NSDate dateWithTimeIntervalSinceNow:seconds];
    for (;;) {
        NSTimeInterval left = [limit timeIntervalSinceNow];
        if (left <= 0.0) break;
        // NSDefaultRunLoopMode services UIKit's event source, common-mode
        // timers and display callbacks; it returns after one event or at the date.
        [[NSRunLoop mainRunLoop] runMode:NSDefaultRunLoopMode beforeDate:limit];
    }
}
