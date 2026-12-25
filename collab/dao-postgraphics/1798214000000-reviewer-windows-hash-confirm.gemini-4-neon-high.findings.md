# Confirm: Windows dao.host.hash platform fix

Created-GMT: 2026-12-25 15:55:18 GMT
Created-Local: 2026-12-25 22:55:18 +07

# Task: CONFIRM round — fix/windows-hash-platform @ 5248fd481 (Windows dao.host.hash platform fix)

Role: Adversarial Code Reviewer and Security Auditor (Independent Cross-family Reviewer)

Implementers:
- Model: agy gemini-4-neon-high | Assigned: 2026-12-25 22:5x +07 | Status: active | Rationale: independent cross-family confirm of the engineer's Windows hash-platform fix, per orchestrator brief

Resume session 1798213000000 (engineer-windows-hash-platform) for the 7-file branch
`fix/windows-hash-platform` @ 5248fd481 off master 8306a2937. All verification below is
code-level against the tip blobs (this host cannot execute Windows); the working tree was
left at master and no files other than this report were written. Prior reports treated as
untrusted: every claim below was re-derived from repository evidence.

## Verification items

1. Canonical hash + refusal surface
   - (a) `src/jolt/dao/host/hash.jolt` is UNTOUCHED by the branch: `git diff
     8306a2937..5248fd481 -- src/jolt/dao/host/hash.jolt` is empty (blob 7be7ad50 at tip).
     Its platform derivation (lines 48-54) is exactly the reported bug:
     `(if (str/includes? os "mac") "darwin" "linux")` → Windows resolves the
     linux-x86_64 libjolt_crypto.so path. No refusal there was weakened (nothing changed).
   - (b) Windows overlay `tools/earth-moon-mobile/dao/host/hash.jolt` (tip: docstring-only
     change vs master; body identical). Refusals, quoted:
     - sha256 by name: `sha256-bytes` (lines 35-37) delegates to `qualified-library`
       (lines 29-32) which throws `ex-info "jolt-crypto refused: no qualified mobile libcrypto"`.
     - sign: `src/jolt/dao/host/sign.jolt:36` binds `(def ^:private library
       (hash/qualified-library))` at load → `(require 'dao.host.sign)` throws with that
       same message on this classpath.
     - random: `src/jolt/dao/posix/random.jolt:11`, same load-time call.
     - ws: `src/jolt/dao/stream/ws/crypto.jolt:28`, same load-time call.
     The overlay carries a load-time BLAKE3 self-test against the published empty-input
     vector (lines 40-43) and its C wrapper (`tools/earth-moon-mobile/blake3.c`) exposes
     exactly one entry, `earth_moon_blake3_v1` — "No EVP, signing or RNG entry points".
   - (c) Pure session `src/cljc/datomworld/demo/earth_moon_session.cljc` (and its test
     file) are not in the branch's name-status list → untouched.
   - (d) GATE MECHANISM VERIFIED as real, three links checked in source:
     - `tools/earth-moon-mobile/probe.jolt:15-24`: the four refusal operations each must
       throw containing `#"no qualified mobile libcrypto"`, else the probe itself throws
       `"Expected mobile libcrypto refusal"`; the exact string
       `EARTH_MOON_HASH PASS blake3=abc sha256=refused sign=refused random=refused ws=refused`
       prints (line 24) only after all assertions pass on the happy path.
     - `build/tools/jolt/host/chez/cli-core.ss` `jolt-report-uncaught` ends in `(exit 1)`,
       and the whole dispatch runs inside `(guard (v (#t (jolt-report-uncaught v))) ...)`
       (cli-core.ss ~427-440): any assert/throw → Chez exit 1.
     - `src/dev/jolt_win_demo.clj` (tip lines 64-75) propagates it:
       `(System/exit (:exit res))` on the shell result, so bb exits non-zero, and
       `tools/earth-moon-windows/run.ps1:42-43` then throws
       `"Earth/Moon hash probe failed"` under `$ErrorActionPreference = 'Stop'`, before
       the tick loop. Rendering is genuinely gated on the refusals.

2. Overlay actually selected (this is the make-or-break for the whole fix):
   `src/dev/jolt_win_demo.clj:33-36` marks the three Earth/Moon scripts + the probe by
   normalized path and composes `-M:jolt:earth-moon-hash` (line 73). Jolt's own path
   ordering — `build/tools/jolt/jolt-core/jolt/deps.clj:1414-1429`
   (`project-paths-for`: `:extra-paths` FIRST, then `:replace-paths`) — puts
   `tools/earth-moon-mobile` ahead of `src/jolt`, so the overlay wins for
   `dao.host.hash`. `deps.edn:97` adds exactly that alias
   (`:earth-moon-hash {:extra-paths ["tools/earth-moon-mobile"]}`). Confirmed by code,
   not just by the Kraken output.

3. Kraken claims (treated as orchestrator claims; checked for internal consistency only,
   not re-run):
   - The PASS line quoted in the brief is byte-identical to probe.jolt:24. Consistent.
   - Refusal assertions exist in probe source and assert the exact substring
     `no qualified mobile libcrypto` for all four entries. Consistent.
   - Readback `:pass? true` claim: `demo/earth_moon_headless.jolt:79` runs
     `(b/check! (:pass? oracle) "Earth/Moon pixel oracle failed")` in headless mode and
     prints the oracle only after — an exit-0 run cannot contain a failed oracle, so the
     claimed 0-error exit-0 run is consistent with both readbacks passing.
   - `Get-FileHash` of the two PNGs is the run.ps1 tail (line 53) — distinct hashes are
     produced by render.clj from `earth-moon-gpu-tick{N}.rgba`; consistent.
   - DISCREPANCY (P3 below): the brief's `tick0 lit [29.171…]` matches no lit component
     ever recorded on Kraken (28.971…, 27.356…, 38.327…, 37.100…, 56.844…, 56.846…).
     Likely a transcription slip of 28.971…, but the record should quote verbatim.

4. Scope: all 7 files explained, none unexplained:
   - bb.edn (doc line for demo:earth-moon-win only), deps.edn (one new alias),
     src/dev/jolt_win_demo.clj (selection + env + fail-fast),
     tools/earth-moon-mobile/README.md and dao/host/hash.jolt (docstring), run.ps1
     (BLAKE3 pin read/verify → MSVC DLL build → probe → tick loop + PNG hashes),
     collab findings record. No master ops: the branch is a single linear
     commit whose parent is exactly master 8306a2937 (`git cat-file -p 5248fd481`).

5. Honesty: the engineer's record states "No Windows, MSVC, DX12 or windowed runtime
   claim" and cleanly separates macOS-local verification from the Kraken gate. This
   confirm likewise made no device claims: code-level verification only.
   Toolchain consistency: run.ps1 reads the same `jolt-toolchain.edn :native :blake3`
   pin (version 1.8.7, sha256 c6782a28…, archive-name BLAKE3-1.8.7.tar.gz) that the
   mobile build uses; the wrapper copy is the checked-in `blake3.c`; `JOLT_WGPU_BATCH_LIBRARY`
   matches the reader in `src/jolt/dao/nao/wgpu/library.jolt:6`.

## Findings

No P0/P1/P2 findings. P3 hygiene notes only:

- P3 | brief (orchestrator text) | "tick0 lit [29.171…]" matches no recorded Windows lit
  component in collab logs (all start 28.971/27.356/38.327/37.100/56.844/56.846) |
  quote both EARTH_MOON_READBACK lines verbatim and archive the Kraken stdout (repo
  convention: *.stdout.log) next to the session record.
- P3 | collab/dao-postgraphics/1798213000000… | no Kraken stdout/evidence artifact for
  this run exists in the repo (no file matches EARTH_MOON_HASH or the new lit values) |
  attach the evidence file; the confirm then becomes file-reconcilable.
- P3 | src/dev/jolt_win_demo.clj:33-36, run.ps1:42-43 | only the run.ps1 flow runs the
  refusal probe; a direct `bb demo:earth-moon-win` run gets the DLL existence check and
  the overlay self-test but no sha256/sign/random/ws probe | acceptable (no weakening:
  those refusals exist at load time in the provider itself); optionally fold the probe
  into the bb task later.
- P3 | src/dev/jolt_win_demo.clj:33-36 | overlay selection is an exact membership test
  on three literal paths; a renamed/cased invocation falls back to `-M:jolt` and the
  canonical provider, which on Windows fails loudly at load (no linux-x86_64 .so) |
  fails closed, not silently; no change required, but note in the task doc.

## Verdict

CONFIRMED-FIXED. The fix is correct, minimal, additive to the canonical hash contract,
fails closed on every non-happy path, and renders Windows headless gated on a
mechanically real refusal probe. Ready to commit / merge when the orchestra wants it;
the two P3 evidence-hygiene items should be closed by the orchestrator, not by code.