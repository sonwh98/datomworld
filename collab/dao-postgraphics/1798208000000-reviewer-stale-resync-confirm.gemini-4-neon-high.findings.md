# CONFIRM round: earth-moon Mac stale-resync — ceed657c3..2eda614b4 on master 2eda614b4

## Verdict: CONFIRMED-FIXED

Report written to /Users/sto/workspace/datomworld/collab/dao-postgraphics/1798208000000-reviewer-stale-resync-confirm.gemini-4-neon-high.findings.md (only file I created; otherwise read-only).

## 1. Diff verification — all five scope files explained

The range touches exactly 5 files, none unexplained:
- `collab/dao-postgraphics/1798200000000-engineer-stale-resync.findings.md` (team artifact added by the merge)
- `demo/earth_moon_mac.jolt` (frame accounting)
- `src/cljc/datomworld/demo/windowed_refusals.cljc` (docstring only; predicate body lines 34–44 byte-identical, refuse classification unchanged)
- `src/jolt/datomworld/demo/earth_moon_batch.jolt` (the fix)
- `test/dao/nao/wgpu/boundary_test.cljc` (+44 lines)
`src/cljc/dao/nao/wgpu/boundary.cljc` is NOT in the range — no semantic loosening is possible from this diff.

**Commit-on-submission — exact change found:** /Users/sto/workspace/datomworld/src/jolt/datomworld/demo/earth_moon_batch.jolt:125 stages `(planned (atom @refs))`, lines 146/148 call `write-ref!` on `planned` instead of `refs`, and lines 156-159 commit only when facts contain `:dao.nao.wgpu/submitted`: `(when (some #(= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %)) facts) (reset! refs @planned))`. Boundary-side corroboration: `publish` (boundary.cljc:1077-1098) commits backing revisions only on `:submitted` (event handler 1353-1359), and `cancel-reservation` (1216-1228) leaves committed resources untouched.

**Ownership preserved across re-configure:** `configure!` (earth_moon_batch.jolt:80-90) re-puts `:depth` with the same id carrying the committed ref chain; boundary `resource-plan` accepts exactly that via `owned-version?` (boundary.cljc:385) and still refuses a plain fresh re-put (424-428). Surface configure still requires generation strictly greater than `:surface-generations` (line 770), which advances only on submitted configure — strictness intact.

**Same-epoch recovery:** the stale path (earth_moon_batch.jolt:167-177) reconfigures without dissoc'ing depth/output, without epoch reset, and without re-uploading any other resource. Offscreen passes skip reconfiguration (`when-not offscreen`), matching "output retained."

## 2. Regression test — genuinely reproduces configure→refused→stale→recover

/Users/sto/workspace/datomworld/test/dao/nao/wgpu/boundary_test.cljc:1250-1293 (`rejected-pass-keeps-committed-depth-for-same-epoch-reconfigure`): for both `:occluded` and `:outdated` refusals it forces pass 15 refused → asserts depth still committed (resources :depth [1 1], backing [1 1] revision [1 0], empty writer-claims) → pass 18 refused `:stale` → configure 19 surface gen 2 accepted → plain fresh put 20 refused `:stale` (strictness pinned) → same-epoch replacement 21 accepted → pass 22 presents `:ok` → final backing [1 2] revision [3 0]. The occlusion variant additionally proves retry-from-committed-revision needs no reconfiguration. It drives the real `boundary/append!` + `mock/event` paths (mock dispatches dispatched→submitted→presented with `:result :ok/:outdated`, mirroring native).

**Mock suite:** `clojure -M:test -n dao.nao.wgpu.boundary-test` → `Ran 63 tests containing 583 assertions. 0 failures, 0 errors.` (expected 63/583 exactly). I additionally ran the other three claimed namespaces (`-n datomworld.demo.windowed-refusals-test -n datomworld.demo.windowed-skip-test -n datomworld.demo.earth-moon-mac-test`) → `15 tests, 111 assertions, 0 failures/errors`, reproducing the engineer's 78/694 exactly.

## 3. Live verification — this host (macOS 26.7.3 arm64), 3/3 runs

`cd /Users/sto/workspace/datomworld && mise exec -- bash -c 'source build/tools/jolt-env.sh; bb demo:earth-moon-mac --frames 6 --auto-close'`:

```
run 1: EARTH_MOON_MAC frames=7 presented=6 skipped=1 occluded=1 avg-present-ms=121.0 pixel=PASS readback=offscreen-identical-scene hemisphere=PASS texture-tint=PASS textures=real
run 2: EARTH_MOON_MAC frames=7 presented=6 skipped=1 occluded=1 avg-present-ms=116.5 pixel=PASS readback=offscreen-identical-scene hemisphere=PASS texture-tint=PASS textures=real
run 3: EARTH_MOON_MAC frames=7 presented=6 skipped=1 occluded=1 avg-present-ms=118.0 pixel=PASS readback=offscreen-identical-scene hemisphere=PASS texture-tint=PASS textures=real
```

Expectations met: presented>=5 (6), skipped<=2 (1), occluded>=1 (1), no crash, deterministic across runs. My host DID reproduce the startup occlusion each run (occluded=1), matching the prior reviewer-host reproduction. No natural `EARTH_MOON_STALE_SKIP` occurred in my 3 runs; the stale-recovery path's confirmation rests on the regression test above (plus the engineer's quoted native fault-injection) — I do not claim otherwise. frames=7 under `--frames 6` is the new documented accounting (6 presented + 1 skip; report counts attempts).

## Findings (severity-ranked)

No P0/P1/P2 findings.

**P3 | src/jolt/datomworld/demo/earth_moon_batch.jolt:67-74 (with src/cljc/dao/nao/wgpu/boundary.cljc:385,408-409) | evidence:** same-epoch depth replacement relies on undocumented counter lockstep — the demo's shared `:generation` atom must equal boundary `:last-generation` for `owned-version?` to accept the replacement; it holds today (both advance exactly once per committed resource put in the same stream order), and a desync would be loud (50-cap crash), not silent. **fix:** derive the generation for re-puts from boundary-echoed resource state instead of a local global counter, or document the invariant on `put!` with a test that injects a `send!`-only put.

**P3 | demo/earth_moon_mac.jolt:148,207 | evidence:** the `frames=` report field now means attempts, diverging from the `--frames` argument whenever skips occur (`--frames 6` prints frames=7); intentional and documented, but mis-parsable by automation comparing against the CLI flag. **fix (optional):** print attempts separately (`attempts=7 frames=6`) or rename the field.

## Honesty

Coverage is macOS-only (this host, arm64, windowed Metal path). No physical-device, Windows, or non-macOS coverage is claimed. My 3 live runs exercised occlusion-skip + recovery; the stale-skip path was confirmed via the boundary regression test, not live here.

## READY-TO-COMMIT

Yes — the change as merged on master is confirmed fixed. Both findings are P3 and non-blocking.