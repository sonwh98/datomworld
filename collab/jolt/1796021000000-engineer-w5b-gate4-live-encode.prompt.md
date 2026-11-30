Created-GMT: 2026-12-01 03:25:00 GMT
Created-Local: 2026-12-01 10:25 +07
Coding-Agent: codex
Session-ID: resume thread 01a22d1e-a2aa-7330-835b-ddd2f22e212d (by-state: your Chez Android cross-build works)
# Task: W5-B gate 4 — live earth_moon frame encode through on-device Chez

Role: Scheme/Clojure + Android engineer

## Working directory
Fresh worktree /Users/sto/workspace/datomworld-pt-g4 (detached at master — has the landed
tools/chez-android.md recipe). Emulator myandroid is local and RUNNING with the W5-B
artifacts from your previous round still at /data/local/tmp/ (verify; re-push if needed —
recipe: tools/chez-android.md). adb at ~/Library/Android/sdk/platform-tools/adb; mise via
`zsh -ic`. /tmp/chez-android may still hold your cross-built scheme — verify before rebuilding.

## Goal
Round 1 proved Chez runs on the emulator and evaluates Jolt expressions live (gates 1-3).
Gate 4: encode ONE real earth_moon frame on-device through the on-device scheme — the
same lowering/packing the host encoder does (tools/earth-moon-app/encode.clj + the shared
dao.postgraphics CLJC stack), executed by the on-device scheme + Jolt, producing the
layout-1 record bytes, then rendered by the production libjolt_wgpu.so and read back
(W5-E's render/readback path but fed by LIVE on-device encode, not host-pre-encoded files).

## Scope
1. Push/arrange the jolt + dao.postgraphics CLJC sources on-device (they are data; the
   on-device scheme loads them — check what your round-1 push already carried).
2. Drive the earth_moon scene at tick 0 through lowering/encode ON-DEVICE; write the
   record bytes to a file; compare SHA256 (or byte-identity) against the SAME encode run
   on the host for the same tick — determinism gate: on-device encode must match host
   encode byte-for-byte. If floating-point/host-dependence makes exact equality fail,
   fall back to: both renders pass the W5-E readback oracle (hemisphere/texture-tint)
   and report the byte delta honestly.
3. Render the on-device-encoded frame via the production cdylib + readback (reuse the
   W5-E E3 tooling/adapters; test-readback image).
4. Record the whole recipe in tools/chez-android.md (extend the guide's steps; keep it
   plain-language, no slice codenames per the doc's current convention).
5. NOT in scope: APK integration (later slice), >1 frame, animation.

## Constraints
- No C-ABI changes; no src/cljc/ changes (the CLJC stack is consumed as-is; STOP if you
  find a real bug there — report it). No tools/earth-moon-app/ changes.
- FOREGROUND only, explicit timeouts, no backgrounding.
- Commit on the worktree (report SHA); backup diff /tmp/w5b-g4.patch. No push.

## Gates (exact outputs)
1. On-device encode of earth_moon tick 0 produces record bytes (size in report).
2. Determinism: byte-identical to host encode for the same tick, OR the honest
   delta + both-pass-readback fallback evidence.
3. Render + readback PASS on the on-device-encoded frame (paste the
   EARTH_MOON_READBACK line).
4. tools/chez-android.md extended with the working steps.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
