Created-GMT: 2026-11-30 03:15:00 GMT
Created-Local: 2026-11-30 10:15:00 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: W5-B spike — Chez Scheme cross-built for aarch64-linux-android (tarm64le)

Role: Systems engineer (the deep Android rung; spike with honest findings)

## Working directory
Jupiter scratch clone ~/ci/datomworld, branch w5b-chez-spike (origin/master — includes the
whole merged postgraphics track + docs). Linux x86_64 host with the Android NDK 27 installed
at ~/.local/share/mise/installs/android-sdk/1.0/ndk/27.0.12077973 (toolchains/llvm/prebuilt/
linux-x86_64/bin/aarch64-linux-android{21..}-clang). Chez Scheme source: fetch the pinned
Chez (the repo's jolt-toolchain.edn pins the scheme version; the Chez SOURCE distribution or
clone is needed for cross-compilation — Chez's configure supports cross builds via
--toolcross/--target).

## Goal (spike — findings over polish)

Determine, by actually building, whether Chez Scheme can be cross-compiled for
aarch64-linux-android (machine type tarm64le) on this Linux host with the NDK toolchain,
and whether the resulting scheme can RUN (JIT question) — this is the deep rung of the
earth_moon-on-Android effort (docs/design/dao.postgraphics.wgpu.md §8 Android row claims
tarm64le native JIT works on Android; the W^X reality on modern Android (API 29+ restricts
writable+executable mappings for untrusted apps) may force a non-JIT boot or a special
allocation strategy).

1. Fetch the Chez Scheme source at the pinned version (github.com/cisco/ChezScheme, the
   version per jolt-toolchain.edn / the mise chezscheme 10.4.1 pin).
2. Cross-compile: Chez's configure with the NDK toolchain (--toolcross or manual CC/FLAGS
   targeting aarch64-linux-android); machine type tarm64le. Build the scheme binary + boot
   files for the target.
3. Push the built scheme + boot files to the booted Android emulator via adb
   (~/Library/Android/sdk is on the mac, but the EMULATOR runs on this Linux host —
   actually the AVD/emulator currently runs on the mac; for THIS spike, run the emulator
   HERE if feasible: the Linux emulator binary is installed (mise android-sdk 1.0/emulator);
   system images: install an x86_64 image via sdkmanager if arm64 images don't run on the
   Linux host — NOTE arm64 images DO run on Linux x86_64 hosts via qemu emulation but
   slowly; prefer installing the x86_64 google_apis image for speed via sdkmanager).
   Then adb-push the cross-built scheme + boot, run a trivial expression, and capture the
   result. Document the JIT outcome: does tarm64le native JIT work on the emulator's
   Android, or does it hit W^X failures (and what's the exact error)?
4. If JIT fails: test Chez's non-JIT options (the pb/twirl boot variants or
   --enable-justify-closures flags — whatever Chez 10.4.1 offers) and document which
   non-JIT mode works on Android.
5. Report: the exact configure/build recipe that worked (or the failures with exact
   errors), the JIT/W^X findings, the artifact locations, and the recommendation for the
   full jolt-toolchain Android materialization (what bb bootstrap:jolt would need for an
   android target).

## Constraints
Spike = findings. Commit any build scripts you create (scripts/ or tools/ — additive) with
the working recipe; do not commit build outputs. Do not touch the merged postgraphics
stack. Long timeouts on builds (Chez cross-builds take a while). If the emulator x86_64
image download is huge/slow, document the command and leave it queued rather than blocking.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
