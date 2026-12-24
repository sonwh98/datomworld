Created-GMT: 2026-12-24 16:35:00 GMT
Coding-Agent: codex (after reset) or qwen code cli

# Task: Android emulator gate — provision dao.host.hash for linux-aarch64-android

Role: Jolt Platform Engineer

## Evidence (reproduced 2026-12-24, emulator myandroid, emulator-5554)
`bb demo:earth-moon-android --tick 4 --frames 6 --auto-close` fails at render tick 4:
`FileNotFoundException: /data/local/tmp/w5e-e3/jolt-toolchain.edn` during ns-require.

Chain: wgpu.cljc -> dao.host.hash (blake3/sha256) -> hash.jolt reads `<cwd>/jolt-toolchain.edn`
(src/jolt/dao/host/hash.jolt:60,78) and refuses without a qualifying :native :libcrypto entry
for the CURRENT platform. The toolchain file qualifies darwin-arm64 and linux-x86_64 only —
no android entry. The emulator staging (tools/earth-moon-android/run.sh sync loop) pushes only
src/jolt, src/cljc, src/clj files — never jolt-toolchain.edn — and no libjolt_crypto exists for
android (only build/native/darwin-arm64/jolt-crypto/lib/libjolt_crypto.dylib).

## Deliver
1. Diagnose the INTENDED android story for dao.host.hash (git log/blame hash.jolt + the
   android demo round history; check whether an android jolt fork build ships jolt_crypto
   natively — the stdlib exports jolt_crypto_blake3 per the G2 probes — and whether the
   loader can qualify from the emulator's w5e-lib dir instead of build/native).
2. Choose the minimal correct fix from: (a) run.sh provisioning only (sync toolchain edn +
   prebuilt android libjolt_crypto.so if one can be built per the existing darwin recipe),
   (b) hash.jolt platform qualification for linux-aarch64-android following the EXISTING
   qualification procedure (pin changes go through qualify gates — document the qualify run),
   or (c) a documented fallback that keeps the strict refusal semantics for unqualified
   platforms. Do NOT weaken refusal semantics.
3. Build whatever artifact is needed (android jolt-crypto .so), provision, and re-run
   `bb demo:earth-moon-android --tick 4 --frames 6 --auto-close` until
   EARTH_MOON_ANDROID passes; quote the full READBACK/PASS lines.
4. Owner directive 2026-12-24: emulator evidence is sufficient; no physical device needed.

## Deliver (cont.)
Findings -> collab/dao-postgraphics/1798156000000-engineer-android-hash-provisioning.findings.md.
Commit on a fix branch (worktree your choice); NO master ops. Hold-baseline if the gate
cannot pass after genuine attempts — record verbatim.
