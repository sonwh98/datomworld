# Earth/Moon Mac stale recovery

Branch `fix/stale-resync-semantics` from `ceed657c3`. The original demo reproduced the cascade from the main checkout directory with the worktree entry script.

```text
EARTH_MOON_STALE_SKIP seq=[18 0]
Unhandled exception: GPU command failed
  ex-data: {:op :dao.nao.wgpu/resource, :id :depth, :result {:dao.stream/outcome :dao.stream/ok}, :facts [{:dao.nao.wgpu/reason :stale, :dao.nao.wgpu/device :earth-moon, :dao.nao.wgpu/epoch 1, :dao.nao.wgpu/event :dao.nao.wgpu/refused, :dao.nao.wgpu/request [20 0]}]}
```

## Cause and recovery

In `earth_moon_batch.jolt`, building render steps called `write-ref!` on live refs before admission. An occlusion refusal therefore left depth ahead of the boundary. The next pass could fail the expected-revision check even with a valid surface. Dropping depth from the local refs then made the replacement look like a first put.

In `src/cljc/dao/nao/wgpu/boundary.cljc`:

- `reference` checks the backing generation and readability. A write must name the committed revision (or the preceding step's revision) and advance by one. Only `publish` on submission commits the writes.
- `cancel-reservation` releases writer claims, pending work and presentation credit. It cancels provisional ledger rows and quarantines realized provisional creates for destruction. `rejected-reservation` also cancels waiting atlas successors where applicable. Neither removes committed depth, output, mesh or texture resources. Ordinary refusal retains the configured surface.
- Native acquisition in `native/jolt-wgpu/src/replay.rs` distinguishes occlusion from outdated acquisition. The latter reaches `event` via `batch_abi.cljc` as `:surface-outdated`. For the matching reservation it retires the surface backing and removes the slot, retaining its generation history. A presenting pass emits `:presented` with result `:outdated`. A non-presenting surface pass emits `:refused :stale` with detail `:outdated`. The mock exercises the presenting path and a subsequent stale pass. The existing `expired-non-presenting-surface-settles-admission` covers the direct refusal.
- `surface-plan` accepts a higher generation in the same epoch once presentation credit is free. `resource-plan` requires the live generation, committed expected revision and its successor for replacement. An ordinary fresh put requires absent generation and expected revision with next revision one. Evicted restores have separate rules.

The demo now stages attachment writes locally and commits them on submission. Occlusion can retry immediately. A stale window pass or outdated presentation reconfigures with the next surface generation and replaces depth using its committed ref. Other resources remain live. No epoch reset or bulk upload is needed. Offscreen passes retain output and avoid window reconfiguration. The frame limit counts successful window presentations and the report counts attempts separately, excluding oracle retries.

## Verification

`clj -M:test -n dao.nao.wgpu.boundary-test -n datomworld.demo.windowed-refusals-test -n datomworld.demo.windowed-skip-test -n datomworld.demo.earth-moon-mac-test` passed 78 tests and 694 assertions with zero failures or errors.

The new mock test forces both acquisition outcomes. It reproduces stale pass 18, accepted configure 19 and refused fresh put 20. Owned replacement 21 advances depth from generation 1 revision 1 to generation 2 revision 2. Pass 22 presents and commits revision 3. A separate retry from the occlusion snapshot succeeds without reconfiguration.

Native runs used the main checkout as working directory, its Jolt environment, Metal library and assets, with the worktree script and absolute source paths. Verified the three roots with `-Spath -A:jolt`. Equivalent command from the main directory under `mise exec -- bash` follows.

```sh
source build/tools/jolt-env.sh
export JOLT_WGPU_LIBRARY="$PWD/build/native/macos/jolt-wgpu/lib/demo/libjolt_wgpu.dylib"
w=/Users/sto/workspace/datomworld-stale-resync
"$JOLT_HOME/bin/jolt" -Srepro -Sdeps "{:aliases {:jolt {:replace-deps {} :replace-paths [\"$w/src/jolt\" \"$w/src/cljc\" \"$w/src/clj\"]}}}" -M:jolt "$w/demo/earth_moon_mac.jolt" --frames 5 --auto-close
```

Four unmodified demo runs each skipped a single occlusion and presented five frames. The stale cascade disappeared before a stale skip was necessary. The first run printed its success line before the surrounding zsh wrapper failed assigning the reserved variable `status`. The next three runs exited successfully under `set -e`.

```text
EARTH_MOON_MAC frames=6 presented=5 skipped=1 occluded=1 avg-present-ms=235.0 pixel=PASS readback=offscreen-identical-scene hemisphere=PASS texture-tint=PASS textures=real
EARTH_MOON_MAC frames=6 presented=5 skipped=1 occluded=1 avg-present-ms=140.4 pixel=PASS readback=offscreen-identical-scene hemisphere=PASS texture-tint=PASS textures=real
EARTH_MOON_MAC frames=6 presented=5 skipped=1 occluded=1 avg-present-ms=138.8 pixel=PASS readback=offscreen-identical-scene hemisphere=PASS texture-tint=PASS textures=real
EARTH_MOON_MAC frames=6 presented=5 skipped=1 occluded=1 avg-present-ms=135.4 pixel=PASS readback=offscreen-identical-scene hemisphere=PASS texture-tint=PASS textures=real
```

A separate native fault-injection run used a temporary copy of the entry script with only `_ (when (= n 1) (swap! state update :surface-generation inc))` inserted immediately before the window-loop `step!`. This deliberately made the second command reference the wrong surface generation. The real boundary refused request 18, and the unmodified batch implementation recovered. The temporary script is outside the repository.

```text
EARTH_MOON_STALE_SKIP seq=[18 0]
EARTH_MOON_MAC frames=7 presented=5 skipped=2 occluded=1 avg-present-ms=144.4 pixel=PASS readback=offscreen-identical-scene hemisphere=PASS texture-tint=PASS textures=real
```
