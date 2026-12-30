Created-GMT: 2026-12-30 04:47:25 GMT
Created-Local: 2026-12-30 11:47:25 +07
Coding-Agent: codex
Session-ID: pending
# Task: engineer-star3-driver-peer-decoupling
Role: Software Engineer
Implementers:
- Model: gpt-6.2-sol | Assigned: 1798606045000 | Status: active | Rationale: Decouple dao.star.driver from SSE-only projection so Peer View A (dao.postgraphics/wgpu) and Peer View B (yang.html) plug cleanly onto the same Mode 1 driver over dao.stream

# Engineer Prompt: `star3-driver` — Decouple `dao.star.driver` for Pluggable Multi-Peer Views

You are implementing **`star3-driver`** in this worktree (`/Users/sto/workspace/datomworld-star3-driver`, branch `feat/star3-driver-peer-decoupling`).

## Authoritative Specs & Existing Code (Read First)
1. `docs/design/dao.star.v3.md` (specifically peer-view architecture, `:dao.star/ui` snapshots, `:dao.star/input` actions, Peer View A `yang.gui`/`yang.postgraphics.wgpu`, Peer View B `yang.html`/`yang.html.router`)
2. `docs/design/dao.star.md` (Mode 1 driver flow, liveness, lease custody, append-before-publish)
3. `src/cljc/dao/star/driver.cljc` and existing tests (`test/dao/star/driver_test.cljc`, `test/dao/star/cart_test.cljc`, `test/dao/star/standalone_test.cljc`)
4. `src/cljc/dao/star/ui.cljc` (versioned `:dao.star/ui` snapshot schema & `snapshot->datoms`)
5. `src/cljc/yang/gui.cljc`, `src/cljc/yang/postgraphics/wgpu.cljc`, `src/cljc/yang/html.cljc`, `src/cljc/yang/html/router.cljc`

## Strict File Ownership (DO NOT Touch Other Files)
You may ONLY modify/create:
- `src/cljc/dao/star/driver.cljc`
- `test/dao/star/driver_peer_test.cljc` (new)

Do NOT modify `dao/star/ui.cljc`, `yang/gui/*`, `yang/html/*`, `yang/postgraphics/*`, `src/cljs/dao/nao/wgpu/*`, or `native/`.

## Requirements
1. **100% Backward Compatibility with Existing Mode 1 Driver Tests:**
   - Every existing test in `dao.star.driver-test`, `dao.star.cart-test`, `dao.star.standalone-test` (and any other `dao.star.*` test) MUST continue passing with zero behavioral regressions!
2. **Decouple Projection from SSE Wire Strings (`:peers` / `:projectors` / `:ui-egress`):**
   - Today `dao.star.driver` assumes a single `(project-fn occurrence-id model)` producing SSE wire text on a single HTTP egress medium.
   - Extend `dao.star.driver` cleanly (without breaking existing callers!) so a driver composition can:
     - Project a model into a canonical `:dao.star/ui` snapshot (`dao.star.ui`) and fan out to **zero, one, or multiple pluggable peer sinks/projectors** (e.g., Peer View A `yang.gui`/`yang.postgraphics.wgpu` GPU command-fragment stream AND Peer View B `yang.html` HTML/SSE stream) ONLY AFTER the authoritative consumption fact append succeeds (`:dao.stream/ok`) and while lease authority holds!
     - Support peer-specific projection adapters (e.g. a pure `:peer/id` + `:project-fn` + `:egress` stream descriptor) so Peer View A receives compiled GPU command fragments (or World/snapshot payloads) on its `dao.stream` while Peer View B receives HTML/SSE frames on its HTTP/SSE egress — from the **exact same `yin.vm` continuation step and occurrence ID**!
     - Support re-projecting the latest `{:occurrence O :model m}` on subscribe/stale for any registered peer without resuming the parked VM.
     - Preserve all lease-custody, append-before-publish, and one-shot occurrence consumption invariants identically across all attached peers!
3. **Pure Functional Portable `.cljc`:**
   - Zero `atom`, `volatile!`, `array-map`, or hidden mutable state inside `dao.star.driver` (streams are passed explicitly as `dao.stream` values, matching existing `driver.cljc` style).
   - Any reader conditionals must place `:cljd` before `:jolt` / `:cljs` / `:clj`.
4. **Comprehensive Tests (`test/dao/star/driver_peer_test.cljc`):**
   - Single parked `yin.vm` session driving BOTH:
     - Peer View A (`yang.gui/compile` + `yang.postgraphics.wgpu/lower-ui-fragment` on a `dao.stream.ringbuffer`), AND
     - Peer View B (`yang.html/render` + `yang.html/format-sse-patch` / `format-sse-signals` on HTTP egress)
     from the exact same `:dao.star/ui` model transition!
   - Verify append-before-publish: if fact append fails, NEITHER peer receives the new projection.
   - Verify lease expiry/lapse gates projection to ALL attached peers.
   - Verify subscribe/stale re-projects the latest occurrence to a reconnecting peer without re-stepping the VM.
   - Verify input from either peer (normalized to `:dao.star/input`) advances the VM and updates BOTH peers in lockstep.

## Verification Requirements
1. Run `clojure -M:test -n dao.star.driver-peer-test -n dao.star.driver-test -n dao.star.cart-test -n dao.star.standalone-test` (all 0 failures, 0 errors).
2. Run `jolt -Srepro -M:jolt:test -n dao.star.driver-peer-test` if available (keep `.jolt/` clean).
3. Run `git diff --check` (exit 0).
4. Include Completed-GMT, Completed-Local, Coding-Agent, Session-ID, and exact test/assertion counts.
