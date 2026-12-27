Created-GMT: 2026-12-27 17:44:11 GMT
Created-Local: 2026-12-28 00:44:11 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)

# Task: Fix Cross-Family Review Findings on `a2636d63f` (`dao.stream.{flow,forward}`) & `b88e47d66` (`native/jolt-wgpu/src/surface.rs`)

Role: Stream & Graphics Engineer

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-28 00:44:11 +07 | Status: active | Rationale: Fix all P1/P2/P3 findings from cross-family Gemini Neon High adversarial review (`88983aa6-3544-4d08-a8de-7e6147af84b1`) in isolated worktree `../datomworld-codex-review-fixes` before re-review and landing.

## Working Directory & Scope

Work strictly inside `/Users/sto/workspace/datomworld-codex-review-fixes` (branch `fix/codex-stream-and-surface-review` @ `b88e47d66`). Do **NOT** run `git commit`, `git push`, or `git merge`.

## Findings to Fix

### Part 1 — `a2636d63f` (`src/cljc/dao/stream/forward.cljc`, `src/cljc/dao/stream/flow.cljc`, tests)
1. **P1 (`forward.cljc:274–286`) — Invalid / `nil` / out-of-bounds `:accepted` in `emit-step`:**
   - `(get progress :accepted 0)` returns `nil` when `:accepted nil` is present (crashing `(nth items accepted)`).
   - `(= accepted (count items))` fails to guard `:accepted < 0`, `> (count items)`, or non-integer `:accepted` (throws raw `IndexOutOfBoundsException` or returns bogus `:continue` past batch end at `write-budget = 0`).
   - Calling `(count items)` / `(nth items accepted)` inside the loop is $O(n^2)$ for non-vector seqs.
   - **Fix:** Validate/coerce `progress` up front before entering `loop`: require sequential `:items` (coerce to `(vec items)` and cache `n = (count items)`), default `nil`/absent `:accepted` to `0`, and reject negative, non-integer, or `> n` `:accepted` with structured `ex-info` (e.g., `{:code :dao.stream.forward/invalid-progress ...}`). Add unit tests for `:accepted nil`, omitted `:accepted`, `< 0`, `> (count items)`, non-vector seq, and `options = nil`/`{}` + negative `:write-budget`.
2. **P2 (`forward.cljc:165–170, 199–208`) — Thrown host exceptions classified as `:terminal` ("known, unaccepted") on `:clean-failure? true` transports:**
   - `attempt` folds uncaught exceptions from `stream/append!` into `{:dao.stream/outcome :dao.stream/transport-error}`, which `append-class` then classifies as `:terminal` when `clean?` is `true` — even though an unexpected host throw may occur *after* the write already landed.
   - **Fix:** Tag thrown exceptions distinctly (e.g., `:dao.stream.forward/thrown? true`) and classify thrown exceptions unconditionally as `:uncertain` (updating `forward_test.cljc:290` and any affected `flow_test.cljc` expectation to match the sound `:uncertain` semantics).
3. **P2 (`forward.cljc:200–208, 295`) — Missing `(map? r)` guard and non-boolean `clean?` check:**
   - Guard `(let [outcome (when (map? r) (:dao.stream/outcome r))] ...)` in both `append-class` and `emit-step`'s return map (preventing set-return bugs like `#{:dao.stream/outcome}`), and use `(not (true? clean?))` instead of `(not clean?)`.
4. **P2 (`flow.cljc:907–911, 928–933`) — Stale `:retrying? true` left on `:pending` when a retrying stage faults with `forwarded = 0`:**
   - `stage` only clears `[:pending :retrying?]` when `(and advanced? (not= status :complete))`. When item `k` retries on tick 1 (`:retrying? true`) and then faults (`:terminal` / `:uncertain`) on tick 2 with `forwarded = 0`, `:retrying? true` remains stale on `:pending`.
   - **Fix:** Clear `:retrying?` on `:pending` unconditionally whenever `(not= status :retry)` and `(not= status :complete)`, and add a regression test for retry → 0-forwarded fault.
5. **P3 (`forward.cljc:4–9, 218, 274`) — Minor API/doc polish:**
   - Clarify namespace docstring that `append-class` is shared by `emit-step` and `dao.stream.flow` (distinct from `forward-step`'s `observe/step`).
   - In `destination-writer`, use `(if (contains? destination :writer-handle) writer-handle handle)` (so explicit `:writer-handle false` fails with `:invalid-destination` instead of silently falling back to `:handle`).
   - Optionally add 2-arity `[destinations progress]` to `emit-step` using `emit-defaults`.

### Part 2 — `b88e47d66` (`native/jolt-wgpu/src/surface.rs`, and `native/jolt-wgpu/src/batch.rs` if needed)
6. **P1 (`surface.rs:126–147`, `batch.rs:1028`) — Layout-2 bytes `28..32` (`u32 surface_slot`) are unvalidated and silently wiped:**
   - Inspect `surface.rs:13–15`, `batch.rs:1028`, and `docs/design/dao.postgraphics.v10.md:62` (plus all callers of `attach_surface` / layout-2 descriptors in `src/` and `test/`).
   - Enforce an explicit contract on bytes `28..32`: either (a) validate `surface_slot` (`1..=255`, rejecting `0` or `> 255` with `-7`) in `normalize_window_descriptor` and verify it matches `u32::from(slot)` in `batch::attach_surface`, OR (b) if bytes `28..32` are reserved zeros under the batch ABI (and no existing caller sets them nonzero), reject `u32at(b, 28) != 0` with `-7` and update the doc comment at `surface.rs:14`. Pick the option that matches existing callers & tests (check `git grep` across the repo first!), and add unit tests covering bytes `28..31`.
7. **P2 (`surface.rs:536–556, 615–662`) — Missing boundary test coverage for width/overflow checks:**
   - Add tests for `win32_handles` (32-bit overflow at `u32::MAX + 1` via a width-parameterized helper like `xlib_handles_for_xid`, `u32::MAX` acceptance, high-bit `0x8000_0000_0000_0001u64`, and 40B layout-2 Win32 normalization).
   - Add boundary tests for `xlib_handles_for_xid::<u32>` at `u32::MAX` (valid), `xlib` `display` pointer overflow, and `wayland_handles` pointer overflow.

## Verification (Foreground Only)

Run and report exact outputs:
- `clojure -M:test -n dao.stream.flow-test -n dao.stream.forward-test -n dao.stream.pipe-test`
- `cargo test --manifest-path native/jolt-wgpu/Cargo.toml`
- `git diff --check` and `git status --short`

Begin your final response with:
```text
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: codex
Session-ID: <exact thread_id if known>
```
