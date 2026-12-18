Completed-GMT: 2026-12-18 12:11:34 GMT
Completed-Local: 2026-12-18 19:11:34 +07 (Indochina Time)
Coding-Agent: deepseek-v4-pro (confirming reviewer — same role/model as the D1 review at 1797593393000)
Session-ID: continuation of the D1 reviewer session (1797593393000)
# Wave D1 confirmation round — P2-1 fix verification (commit c2878486)

**VERDICT: CONFIRMED-READY** — with one recorded coverage-placement deviation, accepted below.

The D1 blocker was P2-1: the texture branch of `upload` (the single shared path serving both
`:resource :patch` and pass `:dao.nao.wgpu/uploads`) admitted and dispatched patches/uploads into
4×-multisampled textures, publishing dispositions no real host could honor. Commit `c2878486d01f`
on `feat/postgraphics-v11-p2-wave-d1` (worktree `/Users/sto/workspace/datomworld-p2-wave-d1`) adds
the one-line check to that shared path. I re-ran my own probe cases against the new tip on JVM and
spot-checked the five-file diff only where my green areas could regress. Read-only except this
findings file.

## Fix verification (my disposition re-checked)

| Disposition item | Status |
|---|---|
| `(check! (= 1 (:samples desc)) :validation)` on the shared `upload` texture branch | **LANDED** as `(and (= 1 (:samples desc)) layout (word/<=? …))` at `src/cljc/dao/nao/wgpu/boundary.cljc:154` — same reason class `:validation`, on the single branch that serves `:patch` and pass `:uploads` (both reach it via `upload` → `reference` with `:copy-dst`) |
| One mutation-matrix row (patch into samples-4) in `metadata-pitch-attachment-and-stale-version-mutation-matrix` | **NOT added.** Delivered instead as the dedicated deftest `multisampled-target-refuses-patch-and-inline-upload` (see deviation note) |

## Probe re-runs against new tip (JVM, this review's own harness)

State: 4× texture (`:samples 4`, `:usage #{:copy-dst :render-attachment}`, extent 4×4×1) and a
matching 1× texture, each put→dispatched→submitted→completed. Payload: 1×1 sub-rect, rgba8unorm,
4-byte data, pitch {bytes-per-row 4, rows-per-image 1}.

| Probe | Expected | Result |
|---|---|---|
| P3b — `:patch` into 4×, valid pitch/size | refuse, correlated fact | ✓ `:dao.nao.wgpu/refused` `:validation`, fact request `[2 0]`, **no dispatch**, ledger+backings unchanged, `:pending` empty |
| P14 — pass `:uploads` into 4× | refuse | ✓ identical correlated refusal, no dispatch |
| P15 — `:put` with data, samples-4 | still refused | ✓ `:validation` |
| Control — `:put` with data, samples-1 | admitted | ✓ `:dispatch` effect |
| Control — `:patch` into 1× | admitted | ✓ `:dispatch` effect |
| Control — pass `:uploads` into 1× | admitted | ✓ `:dispatch` effect |
| P7 — copy step into 4× (green area) | still refused | ✓ correlated `:validation`, no dispatch |
| Control — copy 1×→1× | admitted | ✓ `:dispatch` effect |
| Control — copy with 4× source | refused | ✓ `:validation` |
| Refusal replay (same digest twice) | same facts, no re-effect | ✓ `:duplicate?` true, facts equal, state `identical?` |

The former failure modes are gone: neither path publishes a `:submitted`/`:completed` disposition
for 4× copy destinations, and the refusals carry the request-correlated fact producers need for
settlement. Two apparent probe anomalies were my own harness bugs, resolved and re-verified: the
first 1× put-data control used an under-pitched layout for a 4×4 texture (`bytes-per-row` 4 <
row-bytes 16 — correctly refused by `pitched-size`), and the first copy probe named `:generation 1`
for the second put, whose per-device generation counter is 2.

## Five-file diff spot-check (green-area regression surface only)

`boundary.cljc` +223/−100, `command.cljc` +10/−1, `mock.cljc` +19/−0, `boundary_test.cljc`
+200/−26, `composer_test.cljc` +13/−5 — nothing outside these five files.

- **The upload check ordering** (`= 1 samples` first, then pitch/layout) keeps the same
  `:validation` reason class for both failure kinds — no reclassification risk.
- **`reference` scoped-access additions (Qwen P2-2):** `:step-access` exists only inside
  non-`:copy` steps and is dissoc'd at each step boundary before the `uploads` reduce runs, and
  `:patch` never carries it — the upload path I fixed is untouched by the alias machinery.
  Confirmed by the 1× controls above plus the suites.
- **`image-range` creation-dimension tightening (Qwen P2-4):** pinned by the unchanged matrix
  deftest, 93 assertions green.
- **Copy-step samples check** (`boundary.cljc:396`) untouched — P7 re-verified above.
- **`append!` refusal refactor:** refusals of valid well-formed commands now consume the request
  identity and retain digest+refusal (`remember`/`remember-refusals`), per the §5.1 note in the fix
  report. My probes confirm the invariants that matter here: correlated refusal fact, ledger /
  backings / pending untouched, identical-state replay. Pinned by
  `zero-effect-refusals-and-duplicate-disposition` (5 assertions, green) and the new
  `refused-request-replays-and-cannot-be-reused` (green within the 48).
- **`mock.cljc` `stream-handle` refactor (Qwen P2-7):** covered by
  `recovering-mock-handle-closes-current-epoch` (green within the 48). The five mock entry names
  and no-draw-executor honesty are unchanged.
- **`command.cljc` depth-attachment gate (Qwen P2-5):** command tests green.

## Green-area re-runs (targeted, no suites)

| Run | Result |
|---|---|
| `dao.nao.wgpu.boundary-test` | **48 deftests / 448 assertions, 0 failures** (D1 baseline: 39/366 — the nine new regressions are in) |
| `yang.postgraphics.wgpu.composer-test` + `dao.nao.wgpu.command-test` + `dao.nao.wgpu.word-test` | **19 deftests / 106 assertions, 0 failures** (D1 baseline: 13/77 + 6/29 — exactly preserved) |
| `-v multisampled-target-refuses-patch-and-inline-upload` | 8 assertions, 0 failures |
| `-v metadata-pitch-attachment-and-stale-version-mutation-matrix` | 93 assertions, 0 failures |
| `-v early-prefix-and-unknown-acceptance` (my P3-2/P4b completion bridge) | 5 assertions, 0 failures |
| Attestation greps on added lines | no `:dao.stream.wgpu/*`, `deprecated-until`, `NWGP`, or legacy-ns requires; zero live `dao.nao.wgpu.schema|custodian` requires at tip |

## Deviation record — matrix row

My disposition asked for one matrix row (patch into samples-4) inside
`metadata-pitch-attachment-and-stale-version-mutation-matrix`. That deftest is untouched by the
commit; the only `:samples 4` fixture in the test namespace is the new dedicated deftest. I accept
the substitution and do not block on it: `multisampled-target-refuses-patch-and-inline-upload`
pins the exact mutation on **both** shared-path entries with stronger assertions than a matrix row
would carry (ledger equality, empty `:pending`, no effects — beyond the matrix's
`refused-without-effects` helper), and its name states the hazard directly. If the orchestrator
wants the literal row for matrix completeness, it is a non-gating test-only follow-up.

## Unchanged, out of brief (record only)

- My P3-1 (buffer-range underflow → uncorrelated `:dao.stream/invalid-value`) is outside the fix
  brief and behaves exactly as at D1: F6 (offset 300, no `:size`) → `:dao.stream/invalid-value`,
  no facts; F6b (explicit `:size`) → correlated `:refused :validation`. Still non-blocking.
- P3-3 / P3-4 / P3-5: out of brief; no changes in this commit touch their loci.

Bottom line: the P2-1 hazard validation is fixed on the single shared path, independently
re-verified by re-run probes with correlated-fact evidence, and pinned by a dedicated regression.
All D1 green areas re-verify. The Unit-1 gate item is met.
