Created-GMT: 2026-12-20 19:10:00 GMT
Created-Local: 2026-12-21 02:10:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (qwen CLI)

# Task: Android launcher — relay hardening (review P2-1/P2-2; P3-1..P3-4 optional)

Role: Android Systems Engineer
Implementers:
- Model: qwen4-max (qwen CLI) | Status: active | Rationale: scoped C fixes prescribed verbatim by the reviewer

## Context
The Android launcher app (feat/android-launcher-app, merged 0a496a347) passed cross-family review (Gemini) with two P2 relay-hardening items — BOTH mandatory before any real-device rollout. The review prescribes concrete fixes.

## Read-first
- Review findings: /Users/sto/workspace/datomworld/collab/dao-postgraphics/1797730100000-reviewer-android-launcher.gemini-4-neon-high.findings.md (P2-1, P2-2 with the exact prescribed fixes; P3-1..P3-4 optional hardening)
- The code: tools/earth-moon-launcher-app/native/host_shim.c (relay serve_client, surfaceDestroyed timeout, listen socket)

## Fix list (reviewer-prescribed)
1. P2-1 | host_shim.c serve_client — before dispatch, cross-check the relay length slot against the delivered payload length: `if (relay_slots[fn].in >= 0 && (size_t)a[relay_slots[fn].in_len] != in_len) { refuse; }` — closes the malicious-client OOB read (a client claiming in_len=4 with the length slot at 2^31 currently builds a 2 GiB slice over 4 bytes in Rust).
2. P2-2 | host_shim.c:857-883 surfaceDestroyed — on the 10 s pthread_cond_timedwait ETIMEDOUT, abort() (crash cleanly rather than present to a freed surface; an ABI-respecting detach cannot happen off the attaching thread). Disclose the behavior change in findings.
3. P3-1 (optional, include if trivial): close the listen fd after the first successful accept and/or verify SO_PEERCRED.pid == S.child.
4. P3-2 (optional): chmod(S.sock_path, 0600) after bind.
5. P3-3 (optional): on spawn_child failure, set stopping=1 + wake_render() before returning -1.
6. P3-4 (optional): zip-slip prefix → root + File.separator comparison in MainActivity.

## Verify
- cargo test --features test-readback (the JNI shim's Rust side) — the existing batch tests still pass
- The full APK builds (gradle assembleDebug via mise flutter per the established path)
- JVM: the three earth-moon namespaces still green
- The relay tests in the findings' verification section still pass (mocked launcher checks)

## Deliver
Worktree /Users/sto/workspace/datomworld-android-app, branch feat/android-launcher-app (already merged to master — commit on the branch, push; I merge after review-confirm). Findings -> collab/dao-postgraphics/1797730400000-engineer-relay-hardening.qwen.findings.md
(header + per-fix diff summary + test results). NO master ops.
