# U7 hold for inline viewport geometry

On `feat/u7-retirement` at `3a53f89f0`, the prior rich-text probe passed with both authored characters, the coverage quad and underline. A separate existing consumer case lost its geometry. The same failure reproduced after reversing the partial batch and Flutter trial and verifying a clean worktree.

```sh
clj -Sdeps '{:aliases {:gui-probe {:extra-paths ["test"]}}}' -M:gui-probe -i collab/dao-postgraphics/1798080584000-u7-gui-parity.clj collab/dao-postgraphics/1798081067000-u7-viewport.clj
```

The probe varies one endpoint in `dao.gui.interaction-test/viewport-reserves-layout-and-scopes-3d-ops`. Flat frames differ at [1 0 -2] versus [2 0 -2]. The entire Worlds compare equal. Both have empty structural diagnostics and only [:portal/portal-2] in their definitions. No scene is provided by the caller.

In `src/cljc/dao/gui/compiler.cljc`, `world-lower-portal` selects a root and camera ID from viewport ops. Without an explicit scene it generates a root from the portal ID. Neither the line vertices nor a reference to geometry derived from them survives. The compiler World test supplies an explicit :root/hangar and checks the portal reference. It does not exercise this inline scene. GUI v2 §viewport behavior needs a scene producer and resolvable reference for the inline case or an explicit change to that contract and migration of its callers. Raw draw ops cannot simply be inserted into a semantic World.

Held production and tests at the baseline. Dependency analysis via `clj ./bin/analyze-deps.clj` reports the existing dao.stream.flow self-edge as its only cycle. All 31 retirement paths remain, so the retirement audit cannot report a cutover LOC delta. No new Metal, standalone build or focused suite pass claimed.
