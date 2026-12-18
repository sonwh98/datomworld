Completed-GMT: 2026-12-16 16:03:50 GMT
Completed-Local: 2026-12-16 23:03:50 +07 (Indochina Time)
Coding-Agent: deepseek
Session-ID: ZCode reviewer-deep continuation-by-state (prior report on disk: 1797378000000; original review session closed)

# Task: Consensus confirmation — Wave A r5 closure of the five review findings

Role: Adversarial Code Reviewer and Security Auditor

Implementers:
- Model: deepseek-v4-pro | Assigned: 2026-12-16 23:10:00 +07 | Status: active | Rationale: re-verify the r5 fixes to my own prior findings with independent reruns

Worktree: /Users/sto/workspace/datomworld-pg-v11-p2-wave-a, branch `feat/postgraphics-v11-p2-wave-a`, HEAD `3e83f56e`. Prior reports (orchestrator summary + engineer r5 report) treated as untrusted; every disposition below re-derived from the committed source and my own spot reruns.

## Dispositions

1. **P1 decimal normalization** — CONFIRMED FIXED.
   Evidence: `world.cljc:109` now `(safe-integer (integer/quot-trunc num den) raw path)` (was `(safe-integer num raw path)`). JVM probe: `1.0M→1`, `2.0M→2`, `1.00M→1`, `10.0M→10`, `-2.0M→-2`, `-1.0M→-1`, `-1.00M→-1`, `100.00M→100`; non-integral path unchanged (`2.50M→2.5`, `1.5M→1.5`, `0.1M→0.1`, `-2.5M→-2.5`, `22/7→3.142857142857143`); all digest-equalities true (`digest 1.0M == digest 1`, `2.0M == 2`, `1.00M == 1`, `-2.0M == -2`, `10.0M == 10`). Non-reduced carrier defense-in-depth: `(cbor/ratio 4 2)→2`, `10/5→2`, `6/3→2`, `-4/2→-2` (quotient, not numerator). Ratios do genuinely reduce on the Clojure/Jing reader (`world_test.cljc:141` `(digest 4/2)==(digest 2)`), but the quotient computation is now correct even for a non-reduced carrier, so the "ratios unreachable" assumption is no longer load-bearing. Regression `world_test.cljc:147` `scaled-integral-decimals-have-the-digest-of-their-integer-value` covers five integral decimal spellings + `2.50M` preservation. `world-test` 65/1189 green.
   Remaining action: none.

2. **P1 `:local`** — CONFIRMED FIXED.
   Evidence: `profile.cljc:136` adds `:local :geometry-and-batching-planner` to `excluded-values`. `profile_test.cljc:414` `scan-negative-refuses-local-under-an-unrelated-key` (`{:op/kind :ui/group :m :local}` → refusal at `[:m]`) and `world_test.cljc:1012` `stage-1-refuses-realized-geometry-and-atlas-fields` (bare `:local` under `:m`) both pass. Cross-checked no legitimate Layer 1 value is `:local`: grep of `src/cljc/dao/postgraphics` shows `:local` as a value only in `view.cljc:256` (`:spaces #{:local :stage :view}`, an observation concept, never inside a World node or profile manifest so never scanned), as a map key in `query.cljc:647`/`geometry.cljc:267` (separate namespaces, not scanned), and as `:transform-mode :local`/`:local tm` (already key-excluded). The scanner walks map keys too, but `:local` is not a key in any World node (closed `node-keys`) or profile field, so no over-rejection. `profile-test` 32/699 green.
   Remaining action: none.

3. **P2 atlas vocabulary** — CONFIRMED FIXED.
   Evidence: `profile.cljc:107-124` now owns all eleven reported atlas keys — `:atlas/width|height|ascent|em-size|line-height|fallback|glyphs|texture|id|generation|expected-revision` — mapped to `:text-realization`, alongside the three pre-existing (`:atlas/kind|px-range|pad-px`) and four glyph keys, total 46. `profile_test.cljc:359` `excluded-keys-are-the-negative-contract-table` asserts `(= 46 (count profile/excluded-keys))` and each of the eleven keys → `:text-realization`. `world_test.cljc:1012` `:atlas/width` node refusal passes. All green in the 32/699 profile and 65/1189 world reruns.
   Remaining action: none.

4. **P3 envelope** — CONFIRMED FIXED.
   Evidence: `profile.cljc:426-429` `validate` now applies `(scan-negative manifest)` over the whole manifest (not just the `profile-key` body), reporting manifest-relative paths. `profile_test.cljc:419` `validate-refuses-excluded-keys-in-the-manifest-envelope` (`:wgpu/unsupported true` sibling → single diagnostic, `:node-path [:wgpu/unsupported]`, `:reason :excluded-key`) passes. Green in 32/699 rerun.
   Remaining action: none.

5. **P3 `:ui/image`** — CONFIRMED FIXED, opaque semantics NOT weakened.
   Evidence: closed Layer 1 schema landed — `node-keys` `:ui/image #{:content :orientation :crop :fit :destination}` (`world.cljc:1873`), `required-node-keys` `[:content :orientation :crop :fit :destination]` (`1896`), per-kind validators for orientation/crop/fit/destination (`2395-2403`); `:content` is in `reference-keys` (`1481`), `node-references` (`2380`), and the `cross-root-cycle` edge set `[:root :content]` (`2352`), so image content participates in cycle checks. `node-descriptors` requests `:ui/image` (`1953`). Compiler emits a conforming payload (`compiler.cljc:2241-2253`): bare `:logo`→`:image/logo`, qualified `:root/icon` passes through, defaults orientation `:identity`/crop `:full`/fit `:fill`. Probe: `(w/opaque? {:op/kind :ui/image})` → false; `(w/opaque? {:op/kind :gui/raw-op})` → true. `world_test.cljc:1281` `image-nodes-use-a-closed-semantic-schema` (admission + closed-schema refusals) and `world_test.cljc:1300` `an-opaque-node-round-trips-structurally-and-is-never-proven-covered` (unknown kind still `:opaque-uncovered`, "no sink can declare it observes a kind no schema knows") both pass; `compiler_world_test.cljc:292` covers compiler defaults, named/vector-root refs, stage-2 admission, stage-3 coverage, and `:descriptor-unsupported`/`:definition-unresolved` refusals. `world-test` 65/1189, `compiler-world-test` 10/80 green.
   Remaining action: none.

6. **Blast radius** — CONFIRMED.
   Evidence: `git show --stat 3e83f56e` → 30 files, 15353 insertions(+), 1 deletion(-); all paths within Wave A ownership (`src/cljc/dao/postgraphics/*`, `src/cljc/dao/gui/compiler.cljc`, `test/dao/postgraphics/*`, `test/dao/gui/compiler_world_test.cljc`, `test/fixtures/postgraphics/v11/*`) — grep for out-of-ownership paths returns none. The single deletion is the moved require `[dao.postgraphics.validation :as pgv]` (`compiler.cljc`), consistent with the prior round's hunk-by-hunk tap-isolation verification. Frozen `dao.gui.compiler-test` still 34/113, 0 failures.
   Delta note (non-blocking): my prior on-disk counts sum to 241 tests / 3,110 assertions; this round's nine-suite rerun is 247 / 3,306, i.e. **+6 tests / +196 assertions** (world +3/+102, profile +2/+86, compiler-world +1/+8), not "+5/+188". The prompt's "+5/+188" is an arithmetic off-by-one; the engineer report itself states "+6 tests and +196 assertions" correctly.
   Remaining action: none (documentation-only note about the prompt's arithmetic).

7. **Baseline-mismatch explanation** — CONFIRMED.
   Evidence: the supplied 551/56,923 (commit message 556/57,111) baseline counts the entire `test/dao/postgraphics` namespace set, which at parent `81c9a588` already contained ~29 pre-existing v10 suites (binary, constructed_audit, font, lowering, lowering_ordered_segments, math, packing, path, raster, terminal, terminal_async_accounting, w3_integration, w3_oracle, wgpu_renderer, wgsl, web, flutter, etc. — see `git ls-tree 3e83f56e^ test/dao/postgraphics/`). The nine Wave A suites (world, profile, uast, view, derive, geometry, query, compiler, compiler-world) total 247/3,306; the gap of ~309 tests / ~53,805 assertions is exactly the pre-existing v10 suites. The engineer's per-suite list was correct for its stated scope.
   Remaining action: none (baseline bookkeeping, not a code defect).

## Verdict
**READY** — all five prior findings are confirmed fixed at `3e83f56e` with my own independent JVM reruns (world 65/1189, profile 32/699, compiler-world 10/80, frozen compiler 34/113 — all 0 failures, 0 errors) and direct probes (decimal normalization, non-reduced ratio, opaque semantics, `:local` ownership). No new or unresolved findings.

Merge is clear of code blockers. Remaining gates are operational, outside this confirmation's edit scope and already partly r5-verified: shiva tri-host chain and the Jolt idle-window full-suite lane (Node 107/1,957 and Dart 98 shards already r5-green; Jolt focused World vectors 5/94 green). The earlier-flagged Wave B `valid-semantic-profile?` empty-`:requires` guard (`schema.cljc:771` `ArityException` on `[]`) remains a separate Wave B item recorded on `fix/nao-schema-empty-requires`, not a blocker for Wave A.
