Created-GMT: 2026-12-01 06:05:00 GMT
Created-Local: 2026-12-01 13:05 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: W0b iOS stage 2 — runtime probe on the iOS SIMULATOR (owner-directed substitution:
# no physical iPhone available; record the caveat honestly everywhere)

Role: Rust/Chez/iOS engineer (macOS host, Xcode 27.2, simulators installed:
`xcrun simctl list devices available` shows iPhone 17 Pro etc., iOS 26.2)

## Working directory
Fresh worktree /Users/sto/workspace/datomworld-pt-ios2 (detached at master; check
`git log --oneline -1`). tools/chez-ios.md (merged, 496 lines) holds stage-1's recipe,
manifest, and the probe PLAN — read it first and execute that plan adapted to the
simulator. Rust iOS targets may need installing (`rustup target add ...`).

## Simulator-vs-device substitutions (do these, and DOCUMENT each as a substitution)
- The stage-1 staticlib targeted `aarch64-apple-ios` (device). Simulator needs
  `aarch64-apple-ios-simulator` (same frozen source, new target) — build it the same way
  (`cargo rustc --lib --crate-type staticlib --release --locked --target
  aarch64-apple-ios-simulator`), verify the symbol audit again (18 + 1 gated).
- The Chez interpreter side: simulator processes are plain macOS arm64 userland, so the
  host Chez machine type applies for the probe runtime; the DESIGN's device machine-type
  question (tpb64l, stage-1-CONFIRMED at the source level) stays a device-stage item —
  say so explicitly.
- Metal on the simulator is real Metal (host GPU) — the clear/draw/readback probe is
  meaningful there, NOT a stub.

## Probe scope (execute the falsifiable plan from tools/chez-ios.md)
1. **Runtime symbol resolution**: a minimal harness (small ObjC/Swift-free C main or a
   simulator-runnable executable) that embeds/starts the probe: register the 18+1
   symbols via Chez `Sforeign_symbol` semantics the way the iOS shell will, then have
   the interpreter CALL each exported jolt_wgpu_* symbol through the registration —
   assert every defcfn resolves and returns the expected ABI result. Zero unresolved.
2. **SURF_HEADLESS attach + clear/draw/readback** on the simulator through the
   staticlib: cleared-frame and quad-frame readbacks within ±1/255 (reuse the headless
   probe's oracle — abi_and_headless_readback — driven from the embedded interpreter,
   not from cargo test).
3. **GC-during-blocking-FFI proof (§8.2)**: inside the simulator process, run a long
   blocking native call while forcing a full GC (collection on another thread where the
   host allows; otherwise use the Chez GC hook path the design describes) — assert the
   GC completes and the call returns correct results; strict timestamp ordering per the
   stage-1 plan.
4. **Record everything in tools/chez-ios.md** as a new plain-language section: what was
   substituted (simulator for device), what is proven here vs what remains device-only
   (device machine-type runtime behavior, real-device GPU/lifecycle). Honest boundary —
   do NOT claim device-proven anything.

## Gates (exact outputs)
1. Simulator-target staticlib builds; symbol audit exact (paste diff).
2. Runtime resolution: every registered symbol callable from the interpreter (paste
   probe output).
3. Clear/draw/readback PASS on simulator (paste readback lines, ±1/255).
4. GC-during-blocking-FFI proof PASS (paste the ordering evidence).
5. tools/chez-ios.md extended with substitutions + honest provenance section.

## Constraints
- No C-ABI changes (frozen 18+4); no src/cljc/, demo/, tools/earth-moon-app/, deps.edn
  changes; native/jolt-wgpu untouched unless a cfg for the simulator target is genuinely
  required (minimal, justified).
- FOREGROUND only, explicit timeouts; no backgrounding.
- Commit on the worktree (report SHA); backup diff /tmp/w0b-ios-stage2.patch. No push.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
