You are fixing the 2 tiny P1s and 1 P2 from Codex Architect Round-3 (`1798265200-architect-review-r3-earth-moon-flow-dsl.codex.findings.md`) in `/Users/sto/workspace/datomworld-earth-moon-flow`.

CRITICAL:
- Work ONLY inside `/Users/sto/workspace/datomworld-earth-moon-flow`.
- Do NOT commit, merge, or push. Do NOT touch `native/jolt-wgpu/`.
- `:cljd` MUST come before `:clj` in all `.cljc` reader conditionals.
- Read `collab/dao-postgraphics/1798265200-architect-review-r3-earth-moon-flow-dsl.codex.findings.md` first.
- Scope files ONLY: `src/cljc/datomworld/demo/earth_moon_host.cljc`, `test/datomworld/demo/earth_moon_host_test.cljc`.

Fix all 3 items cleanly (~20 lines total):
1. **Codex P1 #1 (`earth_moon_host.cljc:794-821`) — Recheck retirement before every drain/dispatch inside `pump!`**:
   - Currently `pump!` calls `ensure-not-retired!` once at entry, so if a UCF handoff retires the sender inside `interpret!` or `:on-reply`, the rest of the `pump!` loop continues draining and dispatching requests (consuming requests 2 and 3 that belong to the receiver!).
   - Fix: Inside the request-drain loop of `pump!`, check `(retired? host)` BEFORE each `stream/next` / `interpret!` AND before publishing any follow-up reply/step. If `(retired? host)` becomes true mid-batch, stop immediately without reading/consuming the next request (so undispatched requests remain on `:earth-moon/requests` for the receiver's transferred cursor!).
2. **Codex P1 #2 (`earth_moon_host.cljc:397-404, 553-562`) — Atomic single-use ownership transfer (`retire-connection!`)**:
   - Currently `retire-connection!` uses `(reset! retired?* true)`, so attaching a second receiver to an already-retired `:predecessor` succeeds and creates two live receivers sharing the same streams!
   - Fix: Use `(compare-and-set! retired?* false true)` in `retire-connection!` (or an atomic claim helper called after `boot-flow!`, plus an early check `(when (retired? predecessor) (throw (ex-info ... {:reason :predecessor-already-retired})))` before booting). If `compare-and-set!` returns `false`, clean up ONLY the failed receiver's private resources and throw `ex-info` `{:reason :predecessor-already-retired}`!
3. **Codex P2 (`earth_moon_host.cljc:541-555`) — Validate supplied `:request-cursor` against `requests` before committing retirement**:
   - Currently supplying a foreign cursor (e.g. a facts-stream cursor) as `:request-cursor` succeeds at attach time and retires the predecessor, then fails with `:dao.stream/cursor-mismatch` on the first receiver `pump!`.
   - Fix: Before booting / committing retirement in `attach-vm-connection`, validate any supplied `:request-cursor` (read `src/cljc/dao/stream/ringbuffer.cljc` to verify the exact cursor identity keys and how `stream/next` checks mismatch!) against `requests` WITHOUT advancing it. Reject invalid/mismatched cursors with `ex-info` `{:reason :invalid-request-cursor}` without retiring the predecessor!

Add targeted regression tests in `test/datomworld/demo/earth_moon_host_test.cljc` for ALL 3 findings:
- Mid-batch UCF handoff inside `:on-reply` during `pump!`: sender stops immediately after `:earth-moon/open`, does NOT dispatch `:earth-moon/read-asset :earth` / `:moon`, and the receiver's transferred cursor receives and dispatches them cleanly.
- Attaching a second receiver to an already-retired `:predecessor` throws `{:reason :predecessor-already-retired}` and leaves the first receiver live and unaffected.
- Attaching with a mismatched `:request-cursor` (e.g. a cursor opened on `facts`) throws `{:reason :invalid-request-cursor}` without retiring the predecessor.

Report exact file/line changes.
