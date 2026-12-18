Completed-GMT: 2026-12-16 17:30:48 GMT
Completed-Local: 2026-12-17 00:30:49 +0700 (Indochina Time)
Coding-Agent: qwen (qwen4-max adversarial-review delegate)
Session-ID: sess_3401617a-1c78-4567-b598-5e6559323051 (resume-by-state; r2 reviewer lineage)
Role: Adversarial Code Reviewer and Security Auditor (docs/agents/roles/reviewer.md)
Brief: collab/dao-postgraphics/1797377400000-reviewer-jolt-perf-r3.prompt.md
Implementer findings (UNTRUSTED, audited): 1797377400000-engineer-jolt-perf-r3.gpt-6.2-sol.findings.md
Seam context: 1797376200000-reviewer-jolt-perf-r2.qwen4-max.findings.md

# Adversarial review — Jolt perf track r3 (canonical byte emission)

Scope: working-tree diff ON TOP of `d4efc310` in `/Users/sto/workspace/datomworld-jolt-perf`
(branch `perf/jolt-host-admission`, HEAD == base). Diff: `src/cljc/dao/jing/cbor.cljc`
(+52/−135 net across 3 files), `src/jolt/dao/host/bytes.jolt`, `src/jolt/dao/host/text.jolt`,
plus new untracked `tools/jolt-admission-r3/{breakdown.jolt,prepare-reference.sh,dao/jing/cbor_differential_test.cljc}`.
Read-only on all tracked files; targeted runs only (no full `bb test`). Reference baseline
regenerated from `d4efc310` via `prepare-reference.sh` into `target/jolt-admission-r3/reference`.

**Bottom line: no P0/P1. Byte-identity holds for every input class I could attack.** The ONE
question — does `dao.jing/canonical-bytes` emit identical bytes for ALL inputs — is answered
affirmatively by (a) code-level proof that the sort domain, frame assembly and refusal precedence
are unchanged, (b) an independent differential rerun on JVM (2017 assertions) and Jolt (2004
assertions), both green, (c) the common canonical manifest digest `8268b4d3…c9c299` reproduced on
both hosts, and (d) 38 independent spot checks including hand-built width-crossing keys and an
independent re-assembly of the spec's unsigned-bytewise order. The Jolt surrogate-validation
removal is sound: I empirically confirmed on the fork's actual Chez 10.4.1 that no intake path can
smuggle a lone surrogate. One P2 hardening note (the surrogate-free invariant had no Jolt-side
regression net) was **addressed by the implementer during this review** and re-verified green; two
P3 informational notes remain. None blocks. All three verdicts READY.

**Concurrent-edit note (review integrity):** the implementer session was active and edited the
working tree mid-review. `src/jolt/dao/host/text.jolt` (mtime 22:30) gained the P2-1 prohibition
docstring at `utf8-encode` and a new canary `test/dao/host/text_jolt_test.jolt`; `cbor.cljc`
(mtime 22:35) was re-saved with its **functional diff intact** (verified line-for-line: sort domain,
`named-frame-bytes`, adjacent `bytes=` dup check, `collapse?` order, string arm all unchanged; the
`utf8-encode` body `(byte-array (chez-string->utf8 s))` is unchanged — docstring only). I re-ran the
full differential against the **current** tree on both hosts (JVM 2017/0, Jolt 2004/0) and the new
canary (15/0) after the edits, so every conclusion below reflects the final state, not a stale one.

---

## Mandate 1 — Sorted-encoded-keys membership: SOUND, sort domain matches the normative rule

**Normative rule** (`docs/design/dao.jing.cbor.md:173-176`): "Sort map keys and set elements
lexicographically by unsigned canonical encoded bytes (a proper prefix sorts first), **not
length-first**." The sort domain is the full encoded member bytes, unsigned bytewise, prefix-first.

- **The comparator is UNCHANGED by r3.** `compare-canonical-bytes`
  (`src/cljc/dao/jing/cbor.cljc:674-691`) is pure unsigned bytewise lexicographic with the
  prefix rule (`(< nx ny) -1`). `bytes/get` returns 0–255 on every host
  (`src/cljc/dao/host/bytes.cljc:98-103` `byte-at` masks `0xff`; `src/jolt/dao/host/bytes.jolt:68-71`
  likewise), so the order is unsigned, not signed. It returns `0` **iff** the arrays are byte-equal
  and is a total order. r3 only moves *when* the sort runs and drops the hex carrier; the ordering
  function itself is byte-for-byte the same code. Spec compliance is therefore a preserved
  pre-existing property, and old==new ordering is guaranteed.
- **Adjacent-equality dup detection ≡ set-of-hex detection.** Old: `(set (map second wired))` over
  hex strings, count compare. New (`cbor.cljc:771-778`): sort by `compare-canonical-bytes`, then
  walk adjacent pairs with `bytes=` (= `bytes/equal?`, exact length+content equality,
  `bytes.cljc:117-127` / `bytes.jolt:100-108`). Because the comparator is a total order consistent
  with byte equality, equal encodings are necessarily adjacent after sorting (no element can sort
  strictly between two `cmp=0` keys without violating transitivity). Hence the adjacent walk
  detects exactly the duplicates the hex-set detected. The code comment at `:772-773` states this
  invariant. Confirmed empirically by the `:duplicate-byte-key` / `:duplicate-byte-element`
  fixtures (`cbor_differential_test.cljc:142-145`) passing on both hosts.
- **Nothing else depended on the hex form.** `bytes-hex` is still defined and used for byte-payload
  hashing (`cbor.cljc:437`), the portable content key (`:553`), decoded ordering tiebreak (`:914`)
  and float-from-bits (`:1143`). The duplicate refusal itself never carried hex: old and new both
  call `(refuse dup-class)` with no detail (`:777`), so the diagnostic is unchanged.
- **Independent order proof (my own comparator, not the encoder's).** I re-assembled expected
  map/set bytes by sorting individually-encoded keys with a freshly written unsigned bytewise
  prefix-first comparator and concatenating head+members, then compared to `jing/canonical-bytes`.
  All 6 order cases matched, including the two that distinguish bytewise from numeric/length-first:
  - `set-negatives` `#{-1 -24 -25 -256}` → `d90102 84 20 37 3818 38ff` (−1,−24,−25,−256:
    **bytewise ascending = numeric descending**, not numeric order).
  - `map-int-widths` `{23 24 255 256 65535 65536}` → `17 1818 18ff 190100 19ffff 1a00010000`
    (prefix order across the 24/256/65536 width heads).
  - `map-int-vs-bytes` `{24 bytes[18] bytes[18,18]}` → `1818 … 4118 … 421818` (cross-type
    bytewise on full encoded bytes, int 24 before byte-string keys).
  - `map-prefix-bytes`, `map-negatives`, `set-int-widths` likewise matched.

## Mandate 2 — One-pass fragment assembly: BYTE-IDENTICAL, refusal order preserved

`named-frame-bytes` (`cbor.cljc:665-671`) concatenates `[head6 27, head4 2, head3 len(name),
name-bytes] + payload-buffers` in one `concat-buffers`. Concatenation is associative, so folding
the old two-stage `frame-content`/outer concat into one pass yields the identical byte sequence.
Verified per frame type against the `d4efc310` source:

- **float64** (`:725-729`): old `[head6 27 | head4 2, head3 len, tag, head2 len, payload]` == new
  `named-frame-bytes tag [head2 len, payload]`. ✓
- **with-meta** (`:804-826`): old outer `[head6 27 | head4 2, head3 len, name, [head4 2, mb, vb]]`
  == new `named-frame-bytes name [head4 2, mb, vb]`. ✓
- **identifier** (`:829-841`): old `inner-arr=[head4 2, ns-bytes, name-bytes]` then frame; new
  `payload=(into [head4 2] ns-buffers)` then `(conj payload head3 len(name) name-bytes)`. ns nil →
  `[0xf6]`, ns present → `[head3 len, ub]`. Identical sequence; host call order (ns then name)
  preserved. ✓
- **list** (`:844-850`), **set** (`:792-801`), **map** (`:784-789`): `mapcat identity` over
  `[kb vb]` pairs == old `mapcat (fn [[kb _ vb]] [kb vb])`; set heads `[head6 258, head4 count]`
  then sorted keys. ✓
- **concat-buffers reduce** (`:654`): `(reduce (fn [n b] (+ n (bytes/length b))) 0 buffers)` ==
  old `(reduce + 0 (map bytes/length buffers))`; same sum, same overflow/`alloc` refusal behavior.
- **Depth checks unchanged at original depths**: identifier `deep! (+ d 3)` (`:832`), list
  `deep! (+ d 2)` (`:847`), set `deep! (inc d)` + members `(+ d 2)` (`:795,799`), map `deep! d` +
  members `(inc d)` (`:787-788`), meta build `(+ d 2)` (`:824-825`). `max-depth` 128 (`:597`).
- **Refusal precedence preserved.** Member encoding (`mapv` over keys AND values, `:766-770`)
  still runs first, so a value refusal wins over a duplicate check; the duplicate check still
  precedes portable-equality collapse (`:774-780`, comment `:772-773`). `collapse?` still operates
  on the original `(map first pairs)` (`:779`), unchanged. Precedence fixtures exist and pass:
  `:value-refusal-before-duplicate` (`cbor_differential_test.cljc:146`, equal byte keys with an
  `identity` value → `:unsupported-value` wins) and `:duplicate-byte-key` (equal byte keys →
  `:duplicate-key` wins over the collapse that equal keys would also trigger). The differential
  compares refusal **class and detail** old-vs-new, so any precedence drift would fail.
- **Size/depth boundaries exercised**: the differential's `randomized-datoms-differential`
  (`:135-149`) covers depth 123–130 and text/identifier lengths 23/24/25/255/256/257/65535/65536
  (the `write-head` width heads), plus empty/1-byte payloads via the frozen `coll/empty-*`,
  `uni/empty-string`, `uni/nul` rows. All green on JVM and Jolt.

## Mandate 3 — Removed UTF-16 surrogate validation: SOUND on every host

**Shared `check-text` removal (JVM/Node/Dart).** The removed `cbor.cljc/check-text` scanned
`text/unit-count`/`text/code-unit` (UTF-16 view) and refused `:unpaired-surrogate` with detail
`"unpaired high surrogate at i"` / `"unpaired low surrogate at i"`. The host
`text.cljc/check-surrogates!` (`src/cljc/dao/host/text.cljc:114-128`) uses the **same** functions,
**same** class, **same** detail strings, **same** UTF-16 index, and runs inside `utf8-encode`
(`:131-141`) before any host encoder. The codec `host` wrapper (`cbor.cljc:91-101`) re-throws a
`:dao.host/refusal` as `::refusal` with the **same class and detail**. So removing the duplicate
cbor-side scan and relying on the host scan is class- and diagnostic-identical. **Empirically
proven:** the frozen corpus has 13 `unpaired-surrogate` refusal rows; the JVM skip set
(`cbor_conformance_test.cljc:450`) does NOT skip them, so the differential's `check-value!`
exercised all 13 on JVM comparing class+detail — 2017 assertions, 0 fail. Java `getBytes`/JS
`TextEncoder`/Dart `utf8.encode` would silently substitute, but `check-surrogates!` refuses first.

**Jolt removal — attacked every intake path; none can smuggle a lone surrogate.** The claim
(`text.jolt:7-13`) is "no Chez string can hold a surrogate code point (`integer->char` refuses
`#xD800`)". I verified this on the fork's actual Chez 10.4.1 (`$JOLT_CHEZ`), not the citation:

| Intake path | Probe result |
| --- | --- |
| `integer->char #xD800 / #xDC00 / #xDFFF` | **RAISED** "is not a valid unicode scalar value" |
| `integer->char #xD7FF / #xE000 / #x10FFFF` | OK (scalar boundaries); `#x110000` RAISED |
| reader `"\\xD800;"` / `"\\xDC00;"` literals | **RAISED** (reader rejects surrogate escapes) |
| `list->string` of a surrogate char | RAISED (via `integer->char`) |
| `utf8->string #vu8(#xED #xA0 #x80)` (WTF-8) | substitutes **U+FFFD**, never a surrogate char |
| `string->utf8` of astral U+1F600 | correct `F0 9F 98 80` |

- **`utf8-decode`** (`text.jolt:191-238`) is the strict RFC 3629 `decode-strict`: the `0xED` lead
  byte restricts the continuation to `0x80–0x9F` (`:209`), excluding encoded surrogates; it never
  uses Chez's substituting `utf8->string`. So decode intake yields only scalar values.
- **`units->string`** (`text.jolt:116-152`) explicitly throws `:jolt/unimplemented` for an unpaired
  surrogate (`:145-150`) and pre-checks unit range; it cannot build a surrogate string.
- **No mutation intake**: `string-set!` appears under `src/` only in the `code-unit-hint` docstring
  (`text.jolt:81`), never as a call. The hint's soundness assumption (strings never mutated) holds.
- **No FFI string intake** in `text.jolt`; the encoder receives Clojure strings, which on Jolt are
  Chez strings built only from scalar chars.
- **Corroboration from the errata**: the 13 surrogate rows are exactly the documented `:jolt`
  not-constructible skips (`cbor_conformance_test.cljc:453-466`: `uni/lone-*`, `uni/reversed-pair`,
  `uni/surrogate-*`, `meta/surrogate-*`). JVM differential 2017 − Jolt differential 2004 = **13**,
  precisely those rows — Jolt cannot even *construct* a surrogate string, let alone encode one.
  The old Jolt `check-surrogates!` was therefore dead code; its removal is behavior-preserving.

Conclusion: the removal is **not** a behavior change on any host. See P2-1 for the latent-hazard
hardening note (the invariant is load-bearing but untested on Jolt).

## Mandate 4 — Differential rerun + independent spot-compare: ALL GREEN

Reran per the brief's `-Sdeps` recipe (reference regenerated from `d4efc310`; `:r3-diff`
extra-paths `tools/jolt-admission-r3` + `target/jolt-admission-r3/reference`). On Jolt the reference
encoder rewires to the OLD host `bytes-r3-reference`/`text-r3-reference` (`prepare-reference.sh:9-15`),
so the Jolt differential genuinely compares old-encoder+old-host vs new-encoder+new-host — not a
tautology. `check-value!` compares `old/encode` against the production `jing/canonical-bytes`
(= `cbor/encode`, `jing.cljc:177-185`) byte-for-byte, or refusal class+detail.

| Run | Result |
| --- | --- |
| JVM differential (`-M:test:r3-diff -d tools/jolt-admission-r3 -d test -n dao.jing.cbor-differential-test`) | **3 tests / 2017 assertions, 0 fail / 0 error** |
| Jolt differential (`-M:jolt:jolt-test:r3-diff … dao.jing.cbor-differential-test`) | **3 tests / 2004 assertions, 2004 pass / 0 fail / 0 error / 0 load-failures** (frozen 355, RFC 120, fuzz+boundary 1529) |
| JVM conformance + host bytes/text | 26 tests / 213 assertions, 0 fail; `CONFORMANCE-DIGEST jvm canonical n=208 8268b4d3…c9c299` |
| Jolt conformance + host bytes/text | 26 tests / 213 assertions, 0 fail / 0 load-failures; `CONFORMANCE-DIGEST jolt canonical n=208 8268b4d3…c9c299` |
| Independent spot-compare (Jolt, my own script) | **38 pass / 0 fail**: 22 tricky frozen rows (old==new==frozen hex), 10 adversarial sort-domain cases (byte-identity or refusal-parity), 6 independent order re-assembly proofs |
| Jolt canary `dao.host.text-jolt-test` (new, P2-1) | **2 tests / 15 assertions, 0 fail / 0 error** |
| **Re-run vs CURRENT tree after concurrent edit** — JVM differential | **3 tests / 2017 assertions, 0 fail / 0 error** |
| **Re-run vs CURRENT tree after concurrent edit** — Jolt differential | **3 tests / 2004 assertions, 0 fail / 0 error / 0 load-failures** |

The 22 frozen spot rows span mixed/reversed map keys, signed sets, nested normalization,
slash-keywords, nested sequences, float64 frame, tag/meta frames, astral-from-UTF16-pair,
composed/decomposed NFC, identifier ns/name separation, negative-width ints, bignum tags 2/3,
signed zero, canonical NaN, bignum ratio/decimal, float32 min-subnormal — every one
old==new==frozen. The Jolt host `bytes-test` `copy-test` (6) and
`refusals-leave-the-target-byte-identical` (51) exercise the new `System/arraycopy` `copy!`
including overlap and refusal immutability; `text-test` round-trip/invalid-UTF8/NFC all pass.

## Mandate 5 — Direction numbers: HONEST, no gate-grade claims, p99 disclosure consistent

Cross-checked the findings against the raw capture logs (`target/jolt-admission-r3/{before,after,
before-repeat,after-repeat}.log`) — every number matches exactly:

- Sparse work p50/p95/p99: initial 2.995/3.614/7.724 → 1.140/1.394/1.525; repeat 3.000/3.781/8.299
  → 1.155/1.354/2.115. Game work and all sub-phases match.
- **p99 disclosure consistent**: post-change Sparse work p99 = 1.525 (initial) and 2.115 (repeat),
  both > 1.5 ms; findings state verbatim "Both p99s remain above 1.5 ms." Headroom claim
  "0.106–0.146 ms … to 1.5 ms" = 1.5−1.394 and 1.5−1.354. ✓
- **No gate-grade claims**: "All captures are directional and exceed the quiet-host pre-idle
  limit"; "The short captures make 1.5 ms plausible and leave P2-Pre r3's quiet-host gate open."
  Loads honestly disclosed (profiler 8.18→9.09 / 9.09→9.01; direction captures 16.70–26.36). ✓
- **Nested-row honesty**: "Nested rows overlap. Wrapper dispatch, clocks and accounting increase
  elapsed time, especially for small nested operations." ✓
- **Identity anchors reproduced in every run**: Sparse root
  `93d7001332fc2d91bc5d34e770d926ef4f34c610f337ed639b959f591c3740ec` with `:equal true`; Game
  `2819497…` / payload `06958b…`; BLAKE3 7/8/9 calls; 8757 input bytes. ✓
- **Profiler harness is legitimate**: `breakdown.jolt:53` mounts stages with `:when (resolve sym)`,
  so the removed `dao.jing.cbor/check-text` (`:verify-text` stage, `:24`) is skipped on the new
  code — producing the "101 → 0 eliminated" row honestly, not a crash. The `:fragments`
  (`concat-buffers`) call-count drop 284→120 reflects the one-pass assembly. ✓
- "No owner ruling is needed for this patch" is justified **because byte-identity is preserved**
  (this review confirms it); a canonical-byte *change* would still require a ruling per r2 Mandate 5.

---

## Findings (P0–P3 | file:line | evidence | fix)

**No P0. No P1.**

**P2-1 | src/jolt/dao/host/text.jolt:175-183 | The surrogate-free invariant is load-bearing for persistent identity but had no Jolt-side regression net. — ADDRESSED during review, re-verified green.**
Evidence (as found): `utf8-encode` emits `(byte-array (chez-string->utf8 s))` with no surrogate scan,
correct *only because* no Chez string can hold a lone surrogate. I verified that invariant holds
today (integer->char/reader refuse, decode strict, units->string refuses, no string-set!/FFI). But
the 13 surrogate corpus rows are **skipped** on Jolt (`cbor_conformance_test.cljc:453-466`) and
`text-test/unpaired-surrogates-are-refused-on-encode` runs **0 assertions** on Jolt — so nothing
on Jolt guarded the invariant. A future fork/Chz change letting `integer->char` accept a surrogate,
or a new intake (FFI string, `string-set!`, a char-array→string path carrying a boxed `jsurr`),
would make `string->utf8` silently emit WTF-8 (`ED A0 80`) into canonical bytes →
content-hash/Merkle/cache-key corruption, undetected by the Jolt suite. Latent, not present.
Fix recommended: a Jolt canary asserting `(integer->char #xD800)` raises + `utf8-encode` yields valid
RFC 3629, plus a prohibition comment at `utf8-encode`.
**Resolution (implementer applied it mid-review):** the `utf8-encode` docstring now carries the
PROHIBITION (`text.jolt:178-183`, naming FFI/mutation/boxed intake and "restore a surrogate scan
before canonical emission if that invariant ever changes"), and a new canary
`test/dao/host/text_jolt_test.jolt` (`dao.host.text-jolt-test`) pins it:
`lone-surrogate-codepoints-are-unconstructible` asserts `integer->char` raises across
`0xD800/0xDFFF/0xDBFF/0xDC00/0xDEEE` and accepts adjacent scalars `0xD7FF/0xE000/0xFFFF`;
`boundary-scalars-encode-rfc3629` asserts `utf8-encode` of U+D7FF→`ED 9F BF`, U+E000→`EE 80 80`,
U+FFFF→`EF BF BF`, U+1F600→`F0 9F 98 80` and simple strings. **Reran on Jolt: 2 tests / 15
assertions, 0 fail / 0 error.** The invariant now has a regression net. Closed.

**P3-1 | src/cljc/dao/jing/cbor.cljc:771-778 | Adjacent-equality dup detection is correct but its correctness coupling is implicit.**
Evidence: the walk detects all duplicates iff `compare-canonical-bytes` is a total order consistent
with `bytes=` (it is — `:674-691` returns 0 iff byte-equal). The comment at `:772-773` notes
adjacency but not the comparator-consistency dependency. Verified equivalent to the old hex-set
check and covered by `:duplicate-byte-key`/`:duplicate-byte-element`.
Fix: none required; optionally extend the comment to state "equal encodings are adjacent because
the comparator is a total order with cmp=0 iff bytes=." Recorded for completeness.

**P3-2 | tools/jolt-admission-r3/breakdown.jolt:24 | Profiler `:verify-text` stage names the removed `check-text`.**
Evidence: harmless by design — `:when (resolve sym)` (`:53`) skips it on the new code, which is how
the "eliminated" row is produced. On the old code it profiles the 101-call validation pass.
Fix: none required; a one-line comment noting the stage is before-only would prevent future
confusion. Informational.

---

## Verdict (three-part, per brief)

**(a) r3 commit to branch: READY.** Byte-identity for all inputs is established by code-level proof
(unchanged unsigned-bytewise prefix-first comparator; associative one-pass frame assembly; preserved
depth checks and refusal precedence) and by independent reruns: JVM differential 2017/0, Jolt
differential 2004/0, common canonical digest `8268b4d3…c9c299` on both hosts, and 38 independent
spot checks (22 frozen rows old==new==frozen, 10 adversarial sort-domain cases, 6 independent order
proofs). The Jolt surrogate removal is sound on every intake path (empirically confirmed on the
fork's Chez). No P0/P1. P2-1 was addressed by the implementer mid-review (prohibition comment +
canary `dao.host.text-jolt-test`, 15/0) and re-verified; P3-1/2 are informational, not merge
blockers. All conclusions re-confirmed against the current tree after the concurrent edit.

**(b) Inclusion in the shiva wide-G2 merge qualification: READY.** The change is semantics-preserving
and cross-host parity is verified (identical manifest digest JVM/Jolt; Node/Dart keep host surrogate
validation with identical class+detail). The differential infra (`tools/jolt-admission-r3/`) is a
sound opt-in regression net anchored to the executable `d4efc310` reference and the frozen corpus.
The orchestrator still owns the wide-G2 tri-host testing on shiva before merge; this review supplies
the byte-identity assurance that qualification requires, not a substitute for the tri-host run.

**(c) Handing P2-Pre r3 the quiet-capture mandate with these numbers as expectation: READY —
direction-only, NOT a gate verdict.** The numbers are honestly caveated (loads 8–9 profiler /
16–26 captures; "All captures are directional and exceed the quiet-host pre-idle limit"), the p99
disclosure is consistent (both post-change p99s > 1.5 ms), and the identity anchors reproduce in
every run. They make 1.5 ms p95 plausible (0.106–0.146 ms directional headroom) but are NOT gate
numbers. P2-Pre r3 owns the three-run quiet-host capture and the gate anchor; these findings set the
expectation, not the verdict.