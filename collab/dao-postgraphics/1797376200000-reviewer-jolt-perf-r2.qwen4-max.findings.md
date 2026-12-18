Completed-GMT: 2026-12-16 14:58:57 GMT
Completed-Local: 2026-12-16 21:58:57 +0700 (Indochina Time)
Coding-Agent: qwen (qwen4-max adversarial-review delegate)
Session-ID: ZCode qwen4-max review session (r2 reviewer; provider id not exposed to delegate)
Role: Adversarial Code Reviewer and Security Auditor (docs/agents/roles/reviewer.md)
Brief: collab/dao-postgraphics/1797376200000-reviewer-jolt-perf-r2.prompt.md
Implementer findings (UNTRUSTED, audited): 1797376200000-engineer-jolt-perf-r2.gpt-6.2-sol.findings.md

# Adversarial review — Jolt perf track r2 (hash fast-path + bulk float scan)

Scope: uncommitted working tree in `/Users/sto/workspace/datomworld-jolt-perf`, branch
`perf/jolt-host-admission`, HEAD == base `037dff54` (diff is the working tree: 6 files
+97/−20, plus 2 new untracked sources `src/dev/jolt_admission_direction.jolt` and
`test/dao/host/number_jolt_test.jolt`). Fork adapter sources read in place under
`build/tools/jolt/host/chez/…`. Read-only on all files; targeted runs only (no full `bb test`).

**Bottom line: no P0/P1.** The ≤4 KiB single-call fast path is GC-sound against the fork's
actual adapter code, the cap/fallback and failure paths are clean, the bulk float predicate is
semantics-preserving, and the parity corpus is anchored to an independent pinned digest. Three
P2/P3 hardening notes below; none blocks the branch. All three verdicts READY (with conditions
on the canonical-bytes lead brief and on r3 owning the gate).

---

## Mandate 1 — Fast-path GC-exclusion soundness (PRIORITIZED): SOUND

Verified against the fork's actual adapter code, not the implementer's citation.

- **The GC rule is documented in the fork itself.** `build/tools/jolt/host/chez/scheme-adapter-runtime.ss:1013-1016`
  (the plain `u8*` memcpy adapter the implementer cited): *"The bytevector crosses to C BY ADDRESS
  (Chez's u8* argument type). A plain foreign call keeps the calling thread ACTIVE for the collector,
  so the bytevector cannot be moved out from under C for the duration of the call — which is exactly
  why neither of these may ever be made `__collect_safe`."* The new fast path uses the **identical
  call shape**: a raw Chez `foreign-procedure` (built via `scheme/eval-string`, NOT `ffi/defcfn …
  :blocking`), argument types `(u8* size_t u8*)`, no `:blocking`, no `__collect_safe`. It therefore
  inherits the same active-thread/GC-waits mechanism the fork already relies on for every socket read
  and FFI buffer hand-off (`sa-foreign-bytes-ref!/-set!`, scheme-adapter-runtime.ss:1041/1054).
- **Both pointers in one call, both live, C synchronous.** `src/jolt/dao/host/hash.jolt:180-189`
  submits `(digest in (bytevector-length in) (jolt-array-vec output))` — input backing and the fresh
  32-byte result backing in a single call. `in`/`output` are bound across the call (live, not
  collectible). `native/jolt-crypto/jolt_crypto.c:98-106` consumes both synchronously
  (`blake3_hasher_update` reads `in`, `blake3_hasher_finalize` writes `out32`); the hasher is
  stack-local, nothing is retained, no Scheme callback, nothing allocated outlives the call. The new
  C comment (jolt_crypto.c:96-97) states exactly this contract.
- **Fresh result backing is always bytevector-backed.** `(byte-array 32)` → `nb-host-new-bytes` →
  `na-new-bytes` (natives-array.ss:370-376): for n < 65536 a plain `make-bytevector`. A fresh
  zero-filled byte array is never promoted (`ja-promote!` only fires on a bignum store), so
  `(jolt-array-vec output)` is a bytevector at call time. Input is guarded by `(bytevector? in)`;
  boxed backing returns `#f` → blocking fallback (verified by fault probe, below).
- **Resolution-vs-use window: no stale pointer.** Resolution (`ffi/find-symbol` + `foreign-procedure`)
  happens once at load and binds only the stable C entry address (a foreign address, not a Scheme heap
  pointer); the library handle is now retained in `loaded-library` (hash.jolt:79). Bytevector data
  addresses are marshalled at call time, after argument evaluation; GC cannot run between marshalling
  and C's use because the thread stays active and C never reaches a safe point. There is no interval in
  which a collected/moved bytevector pointer is held.
- **Input immutability: TRUSTED at the C boundary, verified by test.** The fast path passes the input's
  actual backing (no defensive copy), so immutability rests on `const uint8_t *in` + BLAKE3's read-only
  contract rather than copy-isolation. This is acceptable (vendored/qualified wrapper, BLAKE3 only reads)
  and is empirically checked: `hash-refusals-and-immutability` (test/dao/host/hash_test.cljc:116-122)
  hashes a 5-byte input (fast-path sized) and asserts it is unchanged — passed on Jolt. See P3-2.
- **Empirical contrast (blocking releases the thread).** `probes/collect.clj` run: a full collection ran
  34→70 ms *inside* a 256 MiB `:blocking` blake3 call (5→354 ms), digest equal through the public entry.
  This confirms the blocking path deactivates the thread (GC proceeds) — the opposite of the plain
  fast-path call — so the 4 KiB cap is what bounds the GC-exclusion window. The fast path itself makes
  **zero native allocations** (fault probe), so it has no native lifetime to leak.

## Mandate 2 — Cap and fallback / mid-call failure: CLEAN

- **Both sides of the transition asserted.** `blake3-chunk-and-direct-call-boundaries`
  (hash_test.cljc:92-102) uses the official BLAKE3 1.8.7 repeating-0..250 vectors at 1024 / 4096 / 4097,
  asserting each digest equals the published hex AND a second fresh call equals it AND the two results
  are not `identical?`. 4096 ≤ cap → fast path; 4097 > cap → blocking. Passed on Jolt (6 assertions) and
  JVM. The fault probe independently pins the path split: `small blake3` (100-byte msg) records
  `{:allocs 0 :frees 0}` even with `:fail-alloc 1` injected (fast path allocates nothing); `blocking
  blake3` uses `(byte-array 4097)` and records the blocking allocation sequence.
- **Boxed fallback parity.** Fault probe `boxed blake3: matches a bytevector-backed input` builds a boxed
  array via `(make-jolt-array (vector 97 98 99) 'byte)`, hashes it (`{:allocs 2 :frees 2}` — blocking),
  and asserts the digest equals the bytevector-backed `[97 98 99]` digest. PASS.
- **Mid-call failure: no leak, no half-written result.** Fast path: no native memory exists to leak; a
  non-zero C status raises via `check-status!` and the fresh `out` array is discarded with the exception
  (never returned), so no partial digest is visible. Blocking path: `blocking blake3: digest allocation
  fails after input` (`:fail-alloc 2`) records `{:allocs 1 :frees 1 :each-freed-once true :outcome {:threw
  :alloc}}` — the input buffer is freed when the digest allocation fails. SHA-256 stays on the blocking
  path (hash.jolt `sha256-bytes` unchanged); its fault legs still pass. Note: a fast-path C error throws
  rather than falling back — consistent with the old path (which also throws), and blake3 can only return
  `JC_ARG` (NULL ptr, unreachable for a valid bytevector) or `JC_OK`, so this is not a practical divergence.

## Mandate 3 — `f32le-finite-in-range?` semantics: SOUND, parity rerun PASS

`src/jolt/dao/host/number.jolt:102-121`. Scheme scan: `(and (fxzero? (fxand n 3)) (loop … (and (flfinite? x)
(fl<= (flabs x) limit) …)))`, limit converted to double once in the Clojure wrapper.

- **Partial final float → false** (`fxand n 3` gate); **empty → pass** (n=0 passes the gate, loop hits
  `fx=? 0 0`). Both tested directly (tails 1/2/3 → `false?`).
- **Inclusive symmetric limit, precision-safe.** `fl<= (flabs x) limit` ≡ `-limit ≤ x ≤ limit` for every
  limit sign incl. negative, `##NaN` (both reject all non-empty), `##Inf` (both accept all finite), and
  `±0.0` (both accept only signed zero). Converting the limit to double once cannot misclassify any
  float32: every float32 is exact in double, and double rounding error (~2^-52 rel) is far below float32
  spacing (~2^-23 rel), so the rounded limit never crosses a float32 value; an exactly-limit float32 is
  represented exactly and stays inclusive. Subnormals (`0x00000001`/`0x80000001`) are finite and pass.
- **Same checks as the Game scan.** `flfinite?` ≡ `validation/finite-number?` on jolt
  (`(zero? (- x x))`, validation.cljc:24) for flonums; the Game `valid?` (bench/postgraphics/p0_game.cljc:86-92)
  uses `(and (finite x) (<= (- limit) x limit) …)` over the same little-endian float32 reads. The bulk adds
  only the multiple-of-4 gate, which Game scratch buffers (`make-bytevector (* 4 n)`) always satisfy — a
  safe strengthening, not a behavior change. Buffer untouched (`bytevector-ieee-single-ref` is a read).
- **457-assertion parity claim rerun, not trusted.** `dao.host.number-jolt-test` on the Jolt launcher:
  **457 pass / 0 fail / 0 error** across signed zeros, subnormals, adjacent floats, boundaries, random raw
  words, NaNs, infinities, and partial words. Matches the claim exactly.

## Mandate 4 — Parity corpus integrity: INDEPENDENT, reruns PASS

- **Manifest digest is an independent constant.** `canonical-digest-pin` (cbor_conformance_test.cljc:676-679)
  is a hardcoded literal `8268b4d3…c9c299`, and `canonical-manifest-digest-equals-the-value-derived-from-the-resource`
  (:805-816) checks the host manifest against BOTH a resource-derived digest (`resource-entries`, from the
  frozen corpus, independent of the changed code) AND the pinned literal. Not computed from the changed path.
- **The new per-vector check is additive, anchored to the frozen resource.** The diff adds
  `(= digest (jing/content-hash v))` (:551) where `digest = (jing/blake3-bytes (cbor/encode v))`; the
  pre-existing `(= (get c "blake3") digest)` (:550) already anchors that digest to the frozen resource's
  `blake3` field. So the fast path is checked against the frozen corpus for every canonical vector.
- **Reruns:** JVM `clj -M:test -n dao.host.hash-test -n dao.jing.cbor-conformance-test` → **20 tests / 64
  assertions, 0 failures, 0 errors** (matches the brief's expected 20/64), `CONFORMANCE-DIGEST jvm canonical
  n=208 8268b4d3…`. Jolt launcher: hash-test 26/26, conformance 46/46 with `CONFORMANCE-DIGEST jolt canonical
  n=208 8268b4d3…` (fast path verified against all 208 frozen vectors), number-jolt-test 457/457. Jolt smoke
  `jing/content-hash {:a 1}` → `084ca53c33f6f8d3f9ce42810e947d7b0d68115edbb13955f723834fa13d2ce0` (matches).

## Mandate 5 — Claims audit: direction-only framing HONEST; Sparse lead SOUND but high-semantic-risk

- **No gate-grade claims sneaked in.** Findings disclose loads 3.04–4.64 (entry/exit, before/after), state
  verbatim *"Both exceeded ruling §5.3's 1.0 pre-idle ceiling. These runs provide direction only. P2-Pre r3
  owns the three-run quiet-host capture and gate anchor."* The isolated p95 (241→93 µs) and Game validation
  (2.902→0.634 ms) are explicitly labeled harness/direction results; Game adoption and quiet-host captures are
  deferred to r3. This matches the r2 engineer prompt's *"small frame counts for DIRECTION only … do not claim
  gate numbers."* (I could not independently re-locate the exact §5.3 sentence in the pacing-ruling file, but the
  brief supplies the ceiling as given and the findings' self-disclosure is consistent with it; not a correctness issue.)
- **Direction harness rerun (new in-scope file) reproduces parity.** `JOLT_ADMISSION_SCAN=bulk
  src/dev/jolt_admission_direction.jolt`: Sparse root `93d700…`, Game topology `2819497…`, motion digest
  `06958b…`, `:sparse-check :equal true`, 8757 input bytes, 7/8/9 calls — all match the findings. Game
  validation p95 **0.634 ms** (exact match). Sparse hash p95 stayed ~3.4 ms on my shared-host run, empirically
  confirming the reframe: the fast path shaved the hash call to ~0.01 ms but the phase is dominated by
  canonical-bytes, so further FFI reduction cannot close the multi-ms Sparse gap.
- **Sparse reframe is correct; the next lead is the right target but carries the content-addressing risk.**
  `canonical-bytes = cbor/encode` (jing.cljc:177-185) is the substrate of `content-hash` (:212-220),
  `segment-key` (:223+) and `canonical-compare` (:188-209, RFC 8949 byte order). Optimizing CBOR emission / map
  ordering is the legitimate next investigation, **but** the frozen-corpus harness (208 vectors) is a regression
  net, not a proof of byte-identity for all inputs. The lead's brief MUST carry:
  1. **Byte-identity invariant for ALL inputs, not just corpus passage.** Canonical encoding is a deterministic
     function; any change must be a semantics-preserving speedup yielding identical RFC 8949 deterministic bytes.
     Passing 208 vectors is necessary, not sufficient — uncovered inputs (unusual key types, nesting, floats,
     bignums, tags) could diverge silently.
  2. **Map ordering is load-bearing.** Canonical map-key order (sorted by encoded key bytes) directly determines
     the digest; any change to key comparison, tie-breaking or sort stability changes every content hash.
  3. **Cross-host parity.** Bytes must stay identical across JVM/Node/Dart/Jolt (the common manifest digest); a
     Jolt-only divergence breaks shared content-addressing.
  4. **Persistent identity is a one-way door.** Digests/segment-keys may be stored/referenced; changing canonical
     bytes invalidates them. Treat any canonical-byte change as a breaking change needing an explicit owner ruling,
     not a perf optimization. Measure-first (as the finding proposes) is the right posture.

## Mandate 6 — Native diff hygiene: CLEAN

`native/jolt-crypto/jolt_crypto.c` adds only a 2-line comment (:96-97); `jolt_crypto_blake3` signature, status
semantics and the exported set are unchanged (`JOLT_CRYPTO_LAYOUT` still 4, ten exports). No ABI/behavior change
visible to other callers (`dao.host.sign`, `dao.stream.ws.crypto`). `CMakeLists.txt` and build wiring are not in the
diff (untouched). The change reuses the existing fork pin and wrapper ABI, as claimed.

---

## Findings (P0–P3 | file:line | evidence | fix)

No P0. No P1.

**P2-1 | src/jolt/dao/host/hash.jolt:180-189 (and native/jolt-crypto/jolt_crypto.c:96-97) | GC-soundness linchpin is undocumented as a prohibition and has no regression net.**
Evidence: the fast path is sound *only because* it is a plain active-thread `foreign-procedure` call. If a future
refactor makes it `:blocking`/`__collect_safe` (e.g. "for consistency with sha256"), GC could move the borrowed
bytevectors mid-call → intermittent corruption. Existing tests would NOT catch this: no test forces a collection
*during a fast-path call* (the collect probe exercises only the blocking path), and a ≤4 KiB call (~6 µs) rarely
overlaps a GC in normal tests. The current code is correct; the hazard is latent.
Fix: add an explicit prohibition at `blake3-direct` and the C comment — "must remain a plain (non-`:blocking`,
non-`__collect_safe`) active-thread call; making it collect-safe/blocking lets GC move the borrowed bytevectors."
Consider a GC-stress probe that forces collection during a small borrowed call to regression-test the invariant.
Non-blocking hardening; does not gate this commit.

**P3-1 | src/jolt/dao/host/hash.jolt:186-188 | output backing not guarded, asymmetric with input.**
Evidence: input is guarded `(bytevector? in)` but `(jolt-array-vec output)` is passed to `u8*` unguarded. Safe today
because `(byte-array 32)` is always bytevector-backed and never mutated before the call; if it were ever boxed,
`foreign-procedure` would raise (loud, not silent) rather than fall back.
Fix: a one-line comment stating the fresh-output invariant, or an explicit `(bytevector? …)` guard/assert for symmetry.

**P3-2 | src/jolt/dao/host/hash.jolt:227-233 | input immutability now trusted, not isolated.**
Evidence: the fast path borrows the caller's actual input backing; immutability rests on C `const` + BLAKE3 read-only
(no defensive copy as in the blocking path). Acceptable and verified by `hash-refusals-and-immutability`, but the
guarantee is now only as strong as the wrapper's const-discipline.
Fix: note the trust boundary in the ns docstring so a future wrapper edit that writes through `in` is understood to
break caller immutability. No code change required.

**P3-3 | src/jolt/dao/host/number.jolt:104-110 | fixnum ops on the bytevector length (theoretical boundary).**
Evidence: `fxand`/`fx+`/`fx=?` assume a fixnum length; a buffer ≥ 2^60 bytes would overflow/raise. Game scratch buffers
are ≤ 204800 bytes, so unreachable in practice.
Fix: none required; optionally document the fixnum-length assumption. Recorded for completeness only.

---

## Targeted runs (all under `build/tools/jolt-env.sh`, PATH per brief; `mise trust` clean)

| Run | Result |
| --- | --- |
| JVM `clj -M:test -n dao.host.hash-test -n dao.jing.cbor-conformance-test` | 20 tests / 64 assertions, 0 fail/0 error; canonical n=208 digest `8268b4d3…` |
| Jolt `dao.host.hash-test` | 6 tests / 26 assertions, all pass (incl. 1024/4096/4097 boundaries) |
| Jolt `dao.jing.cbor-conformance-test` | 14 tests / 46 assertions, all pass; canonical n=208 digest `8268b4d3…` |
| Jolt `dao.host.number-jolt-test` | 1 test / **457 assertions**, all pass (bulk-vs-scalar parity) |
| Jolt smoke `jing/content-hash {:a 1}` | `084ca53c…d2ce0` (matches) |
| `probes/faults.clj` | SUMMARY ok — fast path 0 allocs; boxed fallback parity; blocking cleanup on alloc failure |
| `probes/collect.clj` (256 MiB) | PASS — GC 34→70 ms inside blocking call 5→354 ms; digest equal via public entry |
| `src/dev/jolt_admission_direction.jolt` (bulk) | parity digests reproduced; Game validation p95 0.634 ms; Sparse hash ~3.4 ms (canonical-bytes dominant) |

---

## Verdict (three-part, per brief)

**(a) Committing the branch: READY.** All six mandates verified against the fork's actual adapter code and by
targeted reruns; no P0/P1; parity corpus anchored to an independent pinned digest; ABI/build untouched. P2-1 and
P3-1..3 are hardening notes, not merge blockers (recommend addressing P2-1's prohibition comment in this or a fast
follow-up commit).

**(b) Proceeding to the canonical-bytes lead: READY — conditional on the brief carrying the semantic risk.**
The reframe is correct and the lead targets the real bottleneck, but the brief MUST carry the byte-identity-for-all-
inputs invariant, the load-bearing map ordering, cross-host parity, and the persistent-identity one-way-door warning
(Mandate 5). Measure-first; any canonical-byte change is a breaking change requiring an owner ruling, not a perf tweak.

**(c) Feeding P2-Pre r3 the Game adoption: READY.** The bulk predicate is verified semantics-preserving (457/457
parity; `flfinite?` ≡ `finite-number?`; symmetric ≡ interval bound; the added multiple-of-4 gate is inert for Game
scratch). Direction is positive (0.634 ms vs the 2.0 ms target). r3 owns the actual driver adoption, the same
source-fixture pairing, and the three-run quiet-host gate anchor — these findings are direction-only and are NOT a
gate verdict.