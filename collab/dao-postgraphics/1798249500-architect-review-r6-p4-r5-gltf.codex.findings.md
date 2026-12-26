### P1 — Blocking

`src/cljc/yang/postgraphics/wgpu/scene.cljc:2436–2445` — `resolve-attachment-target` retains `:revision` when converting a read reference into a writable attachment. This violates the closed command schema at `src/cljc/dao/nao/wgpu/command.cljc:188–201`.

Independently reproduced with `{:resource :test/color :generation 1 :revision [1 0]}` through both lowering entry points. Both generated passes fail `command/valid?`. Removing `:revision` from the resolved write reference makes both valid.

Remove `:revision` when constructing writable attachment references and add regression coverage for color and depth targets.

### Verified

- Requested JVM suites passed **30 tests / 359 assertions / 0 failures / 0 errors**.
- Two-frame Fox replay passed. Independent four-frame replay using `:versions` completed without refusals.
- All six reported P2 fixes are present. Jolt math expressions were checked directly in Chez Scheme. Full Jolt execution remains unverified.
- `native/jolt-wgpu/` is untouched against `cc1771b37`. No source files edited.

COMMIT SIGN-OFF: REJECT