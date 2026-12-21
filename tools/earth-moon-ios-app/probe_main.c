// probe_main.c — the command-line probe's whole entry point.
//
// It calls the app's own dao_ios_run: the same Chez boot, the same static
// symbol registration, the same environment and chdir. The executable sits in a
// directory that stage.sh laid out like the app bundle (petite.boot, scheme.boot,
// jolt/, project/), and for a bare executable [NSBundle mainBundle] reports the
// executable's own directory as its resource path, so dao_ios_bundle_root()
// answers exactly as it does inside the .app. What this leaves out is only
// UIKit: no view, no touches, no on-screen presentation.
#include "dao_ios.h"

#include <stddef.h>
#include <stdio.h>

// argv[0] is dropped, as Chez's own --script does; the rest is the Jolt CLI
// argument vector (-Srepro -M:jolt <script> ...), given by the caller.
int main(int argc, char **argv) {
    if (argc < 2) {
        fprintf(stderr, "usage: scheme -Srepro -M:jolt <script> [args]\n");
        return 64;
    }
    return dao_ios_run(argc, (const char **)argv);
}
