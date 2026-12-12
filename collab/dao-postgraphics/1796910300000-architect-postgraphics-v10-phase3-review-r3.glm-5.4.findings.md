Created-GMT: 2026-12-10 13:57:26 GMT
Created-Local: 2026-12-10 20:57:26 +07
Coding-Agent: glm
Session-ID: e35f7d37-10e9-4450-a09a-e4911b17eecb
Role: Lead System Architect
Model: glm-5.4
Prompt: collab/dao-postgraphics/1796910300000-architect-postgraphics-v10-phase3-review-r3.prompt.md

Completed-GMT: 2026-12-10 13:56:35 GMT
Completed-Local: 2026-12-10 20:56:35 Asia/Ho_Chi_Minh (+07)

## 1. Verdict

**APPROVED WITH CONDITIONS.** The dash MAJOR is closed and commit on `feat/postgraphics-v10-phase3` is authorized. One condition applies, and it attaches to Phase 4 rather than to the commit.

This was a read-only review. I took the reported suite counts as given, re-ran `git diff --check` and `cljstyle check` (both exit 0), and ran small read-only probes of the dash walker and stroke union against the working tree. The follow-up list is in `/Users/sto/.claude-glm/plans/read-users-sto-workspace-datomworld-coll-cached-wozniak.md`.

## 2. Findings

BLOCKER: none. MAJOR: none.

MINOR | (condition C1) | ClojureDart has not run. Phase 3 changes `flutter.cljd` (new `dart:ui` interop) and adds a deftest in `flutter_test.cljd`. Round 3 also added `.cljc` code to `validation.cljc` and `path.cljc`. | Run `bb test:sub:cljd dao.postgraphics` on jupiter before Phase 4 starts.

MINOR | `src/cljc/dao/postgraphics/path.cljc:626` | The 10,000-piece limit does not bound cost. Measured on the JVM:
- Butt caps cost 1.9–6 ms per piece (132 pieces 0.79 s, 300 pieces 0.56 s).
- Round caps cost about 145–290 ms per piece (80 pieces 11.7 s, 132 pieces 38 s).
- An op just under the limit is accepted after about 19 s and 3.96M vertices.

| Lower or budget the limit by estimated vertices, and add a cheap path for rectangle pieces and disks.

MINOR | `src/cljs/dao/postgraphics/web/gpu/draw.cljs:297` | The WebGPU mesh-2d, instancing and stencil paths still have mock-device tests only. | Run one real-browser smoke before Phase 4.

MINOR | `src/cljc/dao/postgraphics/wgpu_renderer.cljc:1511` | Carried, unaddressed: unbounded buffer growth for dynamic content (instance buffers at 1511, mesh geometry at 1176–1180, clip geometry keyed by transform at 1303). | Retire or ring dynamic buffers.

MINOR | `docs/design/dao.postgraphics.v10.md:109` | Spec drift: `:mesh-2d`, `:stroke-dash`, `MIN_DASH_INTERVAL`, `MIN_DASH_PERIOD` and `:dash-piece-limit-exceeded` are not in the spec. | Amend the spec with the Phase 4 spec work.

NIT | `src/cljc/dao/postgraphics/path.cljc:753` | A numerical stall in the walker is reported as the piece limit. `bb.edn:7` still says eighteen-symbol ABI. | Give the stall its own reason; fix the docstring when `bb.edn` is next touched.

## 3. Confirmation

- **MAJOR-2 (dash truncation): closed.** My probes confirm every case I reported in round 2 now completes:

  | Input | Now | Round 2 |
  | --- | --- | --- |
  | `[8 8]`, line 0..2100 | 132 pieces to x=2100 | stopped at x=2040 |
  | `[4 4]`, line 0..2100 | 263 pieces to x=2100 | stopped at x=1020 |
  | `[1 1]`, line 0..600 | 300 pieces to x=599 | stopped at x=255 |
  | `[100 100]`, 5000-edge polyline | 5 pieces to x=900 | stopped at x=409 |

- **Explicit rejections replace silent behavior.** Tiny patterns now fail with `:validation-failure` (`validation.cljc:89`). Overflow throws `:dash-piece-limit-exceeded` in about 30 ms instead of truncating.
- **Union preserved.** Overlapping pieces with square or round caps give coverage 1.0 along the whole chain and 0.5 for a translucent color, so the disjoint-component fast path has not broken the nonzero union.
- **Canvas2D 3D-under-stencil:** now refused atomically before any painting (`web.cljs:217`), with a test. The README symbol list is fixed.
- **Tri-host portability:** holds by inspection. There is no `case` on sets, new reader conditionals are `:cljd`-first, and the new `sort-by` calls use `compare` on homogeneous numbers. Green on JVM (314 tests), CLJS (746 tests), Jolt (192 tests) and Rust (67 per profile). Dart has not run.
- **Commit:** authorized on `feat/postgraphics-v10-phase3`.
- **Phase 4:** may start once C1 is green on jupiter.
