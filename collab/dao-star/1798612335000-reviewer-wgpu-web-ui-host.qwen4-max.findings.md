Completed-GMT: 2026-12-30 ~06:50:00 GMT (estimated — see clock note)
Completed-Local: 2026-12-30 ~13:50:00 Asia/Ho_Chi_Minh (+07, estimated)
Coding-Agent: qwen
Session-ID: bbe87931-3dee-40f5-bcd1-ba51c3b1b79f

**Clock note (honesty gate):** no authoritative clock was reachable in this session — there is no shell tool, and the `web_fetch` fallback to timeapi.io was refused by the runtime (it requires interactive confirmation this non-interactive run cannot give). The date is anchored to the runtime date (2026-12-30); the time is estimated from the dispatch epoch `1798612335000` = 2026-12-30 06:32:15 GMT (which matches the brief's `Created-GMT` exactly — no drift) plus elapsed review time across the interrupted first run (~10 min wall) and this continuation. Treat the HH:MM:SS as approximate, not a measured reading.

# Review: `wgpu-web-host` (OD-5A) — `dao.nao.wgpu.web-ui`

Branch `feat/wgpu-web-ui-host`, worktree `/Users/sto/workspace/datomworld-wgpu-web-host`. Read-only cross-family review of the Gemini + GLM-5.3 implementation.

## Method & evidence boundary

**Read in full:** the review brief; the engineer brief (`1798606045000`); the GLM continuation findings (`1798607000000…findings.md`); `src/cljs/dao/nao/wgpu/web_ui.cljs` (1980 lines); `test/dao/nao/wgpu/web_ui_test.cljs` (1086 lines, 27 `deftest`s counted); `docs/design/dao.star.v3.md` (§2.5, §3 negative contract, §5 gates) and the relevant `dao.gui.v2.md` / `dao.gui.event.v2.md` passages. Note: the `OD-1A/OD-3A/OD-4/OD-5A` labels are orchestrator-internal — they do not appear verbatim in `dao.star.v3.md`; I reviewed against the brief's checklist, which faithfully restates the design invariants (Layer 1 logical World, bounded terminal-local ephemeral state, on-demand vs explicit cadence, canonical `:dao.star/input`).

**Upstream contracts verified against source** (not assumed): `dao.star.ui/snapshot` + `invocation` (`src/cljc/dao/star/ui.cljc:107,146`); `yang.gui/compile` 6-arity with `:dpi-scale` → `{:world :physical-placements :cache-out :diagnostics}` (`src/cljc/yang/gui.cljc:2878`); `stage1/expand` `{:tree :diagnostics}` + `resolve-theme` ctx (`stage1.cljc:316,429`); `draw2d/lower-ui-fragment` opts/return + `slice-programs` `[solid glyph]` order (`draw2d.cljc:4841,4625`); `geometry/project` region keying (`:node-id` or node id), `:inverse`/`:homography`, `local-point` 16-vec/9-vec dispatch, `to-event-space` (`geometry.cljc:346,451,181`); `hit/aabb-contains?` half-open (`hit.cljc:140`); `command/normalize` + `valid?` (`command.cljc:512,549`); `word/u32?/from-number/one/pair?`; `stream/writer?` + `IDaoStreamClosable` + `close!` (`stream.cljc:183,203`); `web/open-stream` options and `configure!`'s `#{:rgba8unorm :bgra8unorm}` + `:srgb` + `alphaMode` gate (`web.cljs:218,39-57`); editor db reads `(get-in *snapshot* [:gui/state id])` and `text/display`'s `:preedit {:text :range}` shape (`gui.cljc:1959,2004`; `text.cljc:340`). Every call site in `web_ui.cljs` matches these contracts, including the sRGB→browser-format target adaptation and the `:gui/state`-keyed focus/preedit overlay.

**Not run by me (stated plainly):** I executed no tests, no kondo, no git — plan mode with no shell. The green gate (27 tests / 331 assertions / 0 failures / 0 errors, kondo 0/0, `git diff --check` clean, only the two owned files in `git status`) is the orchestrator's independent verification cited in the brief, corroborated by the GLM report. I confirmed the 27 `deftest` count statically. I did not read any peer reviewer logs.

## Checklist verdicts

**1. Purity, lifecycle & scope — PASS.** Zero `array-map` (grep hits only the section comment), zero `defonce`; the only atoms/`swap!` live in the adapter section (lines 1720–1980), one per returned handle. All six core transitions are pure result-map functions; `compile-frame`/`ingest-ui-snapshot`/`handle-dom-event`/`tick-frame` wrap bodies in `try`/`catch :default` → diagnostics. `mount-web-ui!` records every `[target name handler]` triple; `unmount-web-ui!` (1958) flips `mounted?`, cancels rAF+timer, detaches all listeners, closes owned backend, and is idempotent — all asserted by tests (`web_ui_test.cljs:688,985`). Two-mount independence tested. File ownership rests on the orchestrator/GLM `git status` evidence (not re-verified by me).

**2. Vertical pipeline & Layer 1 purity — PASS.** `ingest-ui-snapshot` (415) runs `stage1/expand` before `star-ui/snapshot` admission (monotonic tx, distinct occurrence, target-leakage refusal all tested at `:607`). `compile-frame` (660) → `resolve-theme` → `gui/compile` with `:dpi-scale` → `geometry/project` → `lower-ui-fragment` consuming `:physical-placements` → normalized command batch. Tests assert world extent stays logical (`[800 600]` at dpi 1.25/2.0), no `:physical-placements` on the world, `command/valid?` on every command, surface configure first with physical extent, program dedup, and prior-resource release after the pass (`:112,178`). Resize/DPI bumps `:surface-generation`, clears `:surface-configured?` and the memo cache (`:565,592`). The browser-format adaptation matches `web/configure!`'s exact gate.

**3. OD-4 scheduling — PASS.** Clean `:on-demand` submits zero frames on repeated ticks (`:218`); snapshot/resize/DPI/ephemeral are the triggers (`:240`); `:cadence`/animation-active drives vsync rAF; `:hz` paces with correct wait/delay math at both pure (`:257`) and mounted (`:881,897`) levels. `next-cadence-action` (277) is a pure query; the shell schedules nothing when idle.

**4. OD-3A ephemeral vs committed — PASS.** Hover, 120-wheel accumulation, and IME preedit emit zero `:dao.star/input` (`:296,396`); scroll FIFO eviction bounded with `subvec` results wrapped in `vec` (no backing-vector retention, 198–216); preedit clamped to 4096; keys-down capped at 64 (`:518`). Tap/focus/blur/key-action/text-commit are canonical and round-trip `star-ui/invocation` (`:346,529,1068`); disabled actions refuse taps; cancel/away pointers never tap; keys during composition never leak as `:key-action` (`:396`). Hit-testing goes through `geometry/project` with `:event/intercept`, hidden/unmanaged, and precedence/paint-order ordering (864).

**5. Negative contract & degradation — PASS.** Malformed snapshots, invalid events, non-finite coords/DPI, compile errors, lowering refusal (non-ASCII atlas), and backend fail/throw/missing/invalid-shape all degrade with diagnostics and never throw (`:607,636,661,944`); failures clear dirty so the scheduler doesn't spin. Stream-writer submission and refusal paths tested (`:1024`).

## Findings

No BLOCKER. No MAJOR. Five MINOR and eight NIT — all strictly optional against the checklist.

**MINOR-1 — Submit failure leaves state believing the surface is configured and resources are live.** `src/cljs/dao/nao/wgpu/web_ui.cljs:1774-1797` (`flush-frame!`), with `tick-frame:787` and `build-wgpu-commands:578`. The handle's state is swapped to the post-compile state (`:surface-configured? true`, new `:active-resources`, advanced `:request-seq`) *before* `submit-frame-to-backend!`; on `:error` nothing rolls back. The next frame skips surface configure and releases resources the GPU may never have received; recovery requires remount. The contract ("degrade cleanly with diagnostics, never throw") is met, and the real `web` backend reports GPU validation failures via facts while `append!` still returns `:dao.stream/ok`, so the window is narrow (transport error / mock failure) — hence MINOR. Fix: on submit error, reset `:surface-configured?` to `false` (and optionally restore prior `:active-resources` or mark dirty `:retry`) so the next frame reconfigures.

**MINOR-2 — Pointer-driven focus clear emits no `:dao.gui/blur` and silently cancels IME.** `web_ui.cljs:1183-1203`. Clicking a non-focusable area sets `next-focus nil`; when `prev-focus` existed, `focus-changed?` triggers `cancel-ime` and clears focus, but `focus-input` (1197) only fires when `next-focus` is non-nil. The app's canonical focus model goes stale and an in-flight preedit is discarded with no commit/cancel signal. Fix: emit a `:dao.gui/blur` `:focus-commit` (mirroring `handle-focus-event:1504`) when focus changes to nil. Related edge: `ingest-ui-snapshot`'s `:dao.gui/focus` override (415) also doesn't cancel IME on focus change.

**MINOR-3 — `pointerup` ignores `:pointer-id`; single active-pointer slot is overwritten.** `web_ui.cljs:1186-1190,1205-1235`. `:active-pointer` stores `:pointer-id` but the up branch never matches it; a second pointerdown overwrites the slot, so pointer B's up on pointer A's down-node fires A's tap. Single-pointer semantics (the tested contract) are correct; multi-touch is not in the checklist. Fix: require `(= pid (:pointer-id active))` on up; ignore or separately track secondary pointers.

**MINOR-4 — `:input` commits `:text-commit` to a focused non-editable node.** `web_ui.cljs:1465-1502` (commit at 1491). `target-node` falls back to `:focus-node-id` without an editability check, and `star-ui/invocation` doesn't check editability either, so a synthetic `:input` while a button is focused commits text on the button node. Fix: guard the commit with `(get-in tree-index [:by-node-id target-node :editable?])` (or require an explicit editable `:node-id`).

**MINOR-5 — Real-browser integration prerequisites unhandled (follow-up, not a contract breach).** `web_ui.cljs:1853-1956` (`mount-web-ui!`). The adapter never calls `.preventDefault` (Tab will move DOM focus; wheel — passive by default on modern browsers — will scroll the page), a plain `<canvas>` without `tabindex` won't receive key/composition events, and browser IME needs a hidden editable element to fire composition at all. The brief prescribes canvas/window listeners and the injected-event contract is fully met and tested, so this is live-host follow-up work. Fix: add `tabindex`/focus management, a hidden input shim for IME, and `preventDefault` on consumed Tab/wheel/arrow events (with a non-passive wheel listener).

**NIT-1 — Zero-delta wheel can FIFO-evict another target's offset without marking dirty.** `web_ui.cljs:1272-1276` + `198-216`. `changed?` compares only the hit target's offset; eviction silently changes the evicted node's rendered overlay. Fix: compare the whole `:scroll-offsets` map (or dirty on eviction).

**NIT-2 — `find-scrollable-target` falls back to the hit node-id when nothing scrollable is in the path.** `web_ui.cljs:1100-1112`. Dead offset entries accumulate under non-scrollable keys (bounded, never rendered). Prefer `:viewport` when no scrollable ancestor resolves.

**NIT-3 — `:raw-snapshot` retained but never read.** `web_ui.cljs:359,463`. Dead state weight; drop it or use it.

**NIT-4 — `:ephemeral-rev` incremented at 12 sites but never consumed.** `web_ui.cljs:195` et al. Use it (e.g., memo invalidation key) or remove it.

**NIT-5 — `clamp-preedit` truncates by UTF-16 units and can split a surrogate pair.** `web_ui.cljs:218-224`. Use scalar-aware truncation (`js/Array.from` + join) at the 4096 boundary.

**NIT-6 — Right/middle-click fires focus/tap like primary.** `web_ui.cljs:1129` — `dom-event->clj` captures `:button` but the pointer handlers ignore it. Filter to primary button if desired.

**NIT-7 — `default-shape-text` is single-line.** `web_ui.cljs:131-165` always emits one `:lines` entry `[0 n]`; multi-line `:gui/text-area` caret/IME geometry would be wrong. Adequate for this slice (embedded atlas refuses non-ASCII anyway); document or extend later.

**NIT-8 — Pending `:wait` timer isn't cancelled when a dirty snapshot schedules a rAF; `init-host-state` doesn't validate `:clear`/`:surface-slot`.** `web_ui.cljs:1732-1765,328-378`. The former costs one extra wakeup (tick rechecks pacing, so no redundant frame); the latter degrades downstream at lowering/boundary rather than at init. Both cosmetic.

## Upstream gaps acknowledged (not owned-file defects)

- Confirmed GLM's finding: `yang.gui/interaction` (`gui.cljc:572,664`) attaches `:scroll/can-scroll` only to non-scroll wheel nodes; `:gui/scroll`'s ancestor path entries lack it, so `find-scrollable-target`'s tree-index `:scrollable?` fallback is what makes wheel targeting work. Verified in source; covered by test `:329`.
- Confirmed: the embedded alpha atlas refuses non-ASCII paragraphs at lowering; preedit degrades with a diagnostic, never throws, and still commits canonically (`:396`).
- `collect-tree-index`'s `(or :node-id :gui/id)` keying is consistent with region keying: editors default `:node-id` to `:gui/id` (`gui.cljc:2519`), scroll falls back to `:gui/id` (`:572`), and other interactive nodes without `:node-id` fail compile with `:missing-node-id` — no silent mismatch.
- Attempt-seq reuse on lowering refusal is safe: refused attempts emit zero commands, so no device-side identity collision.

## Verification handback (for the orchestrator — I ran none of these)

```
npx shadow-cljs compile node-tests   # or the worktree's :test build per GLM's recipe
node target/node-tests.js --test=dao.nao.wgpu.web-ui-test
clj-kondo --lint src/cljs/dao/nao/wgpu/web_ui.cljs test/dao/nao/wgpu/web_ui_test.cljs
git diff --check
```
Expected: 27 tests / 331 assertions / 0 failures / 0 errors; kondo 0/0; diff clean. If any MINOR fix is applied, re-run the same lane; the merge bar for this slice is the owned namespace green, not a suite climb.

## Verdict

All five checklist items pass on the evidence above; the five MINOR and eight NIT items are optional hardening/integration follow-ups, none violating an enumerated contract or a tested invariant. Zero BLOCKER, zero MAJOR.

**CONFIRM: CLEAN**
