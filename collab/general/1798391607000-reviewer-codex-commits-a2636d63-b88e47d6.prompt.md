Created-GMT: 2026-12-27 17:13:27 GMT
Created-Local: 2026-12-28 00:13:27 +07
Coding-Agent: agy
Session-ID: pending (provider-generated)

# Task: Cross-Family Adversarial Review — Codex Commits `a2636d63f` & `b88e47d66`

Role: Review (Cross-Family Adversarial Code Review)

Implementers:
- Model: gemini-4-neon-high | Assigned: 2026-12-28 00:13:27 +07 | Status: active | Rationale: Cross-family adversarial review (Gemini) of two local unpushed Codex (GPT) commits on `master` above `origin/master` (`6dbf061e8..b88e47d66`).

## Commits Under Review (Read-Only — Do Not Edit Any Files)

Inspect both commits in `/Users/sto/workspace/datomworld`:
1. **`a2636d63f`** — *Share bounded ordered publication between Flow and stream writers*
   - `docs/design/dao.stream.flow.md`
   - `src/cljc/dao/stream/flow.cljc`
   - `src/cljc/dao/stream/forward.cljc`
   - `test/dao/stream/flow_test.cljc`
   - `test/dao/stream/forward_test.cljc`
2. **`b88e47d66`** — *Validate native window handle widths and reserved descriptor bytes*
   - `native/jolt-wgpu/src/surface.rs`

## Review Criteria

Perform an adversarial review of BOTH commits:
1. **Commit `a2636d63f` (Clojure `.cljc` — `dao.stream.flow` / `dao.stream.forward`):**
   - Check bounded ordered publication semantics, backpressure, retry/drop/fault behavior, cursor/writer ownership, and any edge cases (empty batches, partial delivery, concurrent/shared outputs, close/settlement interaction, `dao.stream.pipe` compatibility).
   - Check four-runtime `.cljc` portability (`:cljd` before `:jolt`/`:cljs`/`:clj`, no `array-map`, no hidden mutable state, no callbacks) and `malleability.md` public/private hygiene.
   - Verify `docs/design/dao.stream.flow.md` matches the implementation accurately.
2. **Commit `b88e47d66` (Rust — `native/jolt-wgpu/src/surface.rs`):**
   - Check `win32_handles`, `xlib_handles` / `xlib_handles_for_xid`, `wayland_handles`, and `normalize_window_descriptor` for integer width/sign/truncation bugs (e.g., `usize::try_from(hwnd)` on 32-bit vs 64-bit, `as isize` with high-bit set, zero-handle validation before/after conversion, `legacy[24..].fill(0)` slice bounds, reserved byte offsets 24..40 including bytes 28..31!).
   - Check whether any layout-2 reserved bytes (e.g., bytes 28..31 between alpha at 24..28 and u64 at 32..40!) are left unvalidated!
   - Check test coverage for all boundary cases.
3. Separate findings clearly by commit (`a2636d63f` vs `b88e47d66`) using:
   `severity | commit | file:line | issue | recommended fix`
4. State explicitly for each commit whether you issue **CONFIRM: CLEAN** or **HOLD** (with concrete findings).

Begin your final response exactly with:
```text
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: agy
Session-ID: pending
```
