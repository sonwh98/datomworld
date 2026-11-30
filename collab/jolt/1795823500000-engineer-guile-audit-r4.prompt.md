Created-GMT: 2026-11-27 23:52:30 GMT
Created-Local: 2026-11-28 06:52:30 +0700 (+07)
Coding-Agent: agy
Session-ID: 289c59b6-b26f-4014-a8e2-cb58bce46901

# Task: guile-audit-r4

Role: VM & Host Adapter Engineer

Implementers:
- Model: gemini-4-hydrogen-high | Assigned: 2026-11-28 06:52:30 +0700 (+07) | Status: active | Rationale: Fix codex (gpt-6.2-sol) REJECT findings on 24dc684d

Cross-family review (`codex` `gpt-6.2-sol`, `build/review-findings-r3.md`) REJECTED `24dc684d` with 1 P1, 7 P2, and 3 P3 findings. Read `build/review-findings-r3.md` in full.

Fix every finding in a NEW commit on `guile/audit` (do not amend):
1. **P1 (`w3-escape.scm:43`):** Drop `call/cc` as a Phase 2b option (commit to `call-with-prompt` with per-call tag + `spent` invalidated on every exit) OR invalidate `k` on every exit (`dynamic-wind` out-guard), and add regression cases for a thrown exception and an outer escape.
2. **P2 (`w3-escape.scm:118`):** Keep capture live while child invokes raw continuation and assert the barrier condition; keep thread/fiber ownership in the host layer.
3. **P2 (`w8-files.scm:63,91` & P3 `w8-files.scm:240`):** Construct `struct flock` in a C shim or size/validate against native ABI (32-byte x86-64 `struct flock`); capture errno at the shim boundary and accept only lock-conflict errors (`EACCES`/`EAGAIN`) for exit 42, require parent unlock to succeed; read `time_t` as signed and add a pre-epoch mtime case.
4. **P2 (`AUDIT.md:350`):** Record `sa-compile-file` and `sa-make-boot-file` as degraded under `CONTRACT.txt:312-319` (or clarify `.go` caching/JIT as Guile capabilities without contradicting `CONTRACT.txt`).
5. **P2 (`AUDIT.md:279`):** Validate a live-heap estimate (e.g. occupied heap from one `gc-stats` snapshot) with retained allocations across a collection for `sa-bytes-allocated`.
6. **P2 (`w5-blocking-gc.scm:87`):** Assert elapsed time and C return value; use a C-side handshake to delimit the blocked interval and drain any in-flight worker round before sampling the negative control.
7. **P2 (`w2-threads.scm:296`):** Test the proposed standalone fence operations in the host's publication pattern, or qualify T6 as evidence for atomic-box message passing.
8. **P3 (`w12-perf.scm:34`, `w10-compile.scm:76`):** Require successful child exits before including timings in median; assert cache entry absence before `compile-file` and presence afterward.

Re-run `sh host/guile/witnesses/run-all.sh` (`RUN-ALL: PASS`, 13/13), update `host/guile/AUDIT.md` citations, and commit on `guile/audit` (imperative message, no AI attribution).

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Report per-finding disposition, commit SHA, and `run-all.sh` result.
