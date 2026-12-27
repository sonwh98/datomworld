Completed-GMT: 2026-12-26 15:08:15 GMT
Completed-Local: 2026-12-26 22:08:15 +07

# Stream-Engineer review: `feat/earth-moon-flow-dsl` vs `f9a2075de`

**Verdict: REJECT.** The flow wiring itself is sound, but the refactor replaces fail-fast error handling with silent failure in both drivers. That is one P1; there are four P2s in the audited areas.

## What was reviewed

- **Blobs:** `earth_moon_host.cljc` `686cb2361` and `earth_moon_host_test.cljc` `7984d6c67` (working tree, uncommitted). Both hashes were unchanged from dispatch to the end of this review.
- **Method:** static reading only; I executed nothing (read-only, plan mode). I read the host, `dao.stream.flow`, the ringbuffer and memory-log transports, `earth_moon_session`, `earth_moon_vm`, the VM engine's stream ops, and the JVM, CLJS, CLJD and Jolt shell consumers.
- **Test evidence:** the JVM suite is green on these same blobs — 68 tests, 4898 assertions, 0 failures, 0 errors — per the concurrent architect session's run (`clojure -M:test -n …` across the seven Earth/Moon namespaces).
- **Dynamic quotes:** the "reproduced" lines below come from that session's `clojure -M -e` probes. I read its commands and outputs, not its findings.
- **CLJS and CLJD:** no lane evidence exists in the worktree, and I found no host-specific hazard in the changed conditionals. These lanes are unverified.
- **Native:** `git diff f9a2075de -- native/` is empty.

## Findings

**P1-1 — Stage exceptions are swallowed and the pipeline wedges silently**
`earth_moon_host.cljc:328-343`, `:149-156`, `:177`; `flow.cljc:760-771`
- **Evidence:**
  - `flow/invoke` reduces any stage exception to `::callable-exception` and marks the stage terminally `:faulted`.
  - `step-flow!` reads only `:runtime` and `:busy?`. It never reads `:diagnostics` or the interpreter's `:status`/`:fault`.
  - Only the `:commands` arm catches and rethrows (`:flow/error`, `:670`). The `:facts` arm and the VM stage do not.
  - Before this change both paths threw to the caller (`session/emit!` plus `swap! session session/drain!`; `em-vm/publish-fact!` plus `swap! vm* step-vm`).
  - Reproduced: `(h/tick! x "bad")` returned normally with `:tick 1` while the stage read `{:status :faulted :fault {… ::flow/callable-exception}}`. The next `tick!` also returned `:tick 1`.
  - After that, every `publish!`, `tick!`, `input!` and `surface!` appends a fact nobody reads. `exchange!` then fails with an unrelated "Earth/Moon request read failed".
  - Realistic triggers:
    - unknown `:drag-action` on open (`earth_moon_input.cljc:271`), leaving the session stuck in `:opening`;
    - `dao.gui.event diagnostic error` (`earth_moon_input.cljc:479`);
    - under `:yin-vm`, `Stream append failed` (`engine.cljc:515`), via P2-2.
- **Fix:**
  1. Wrap both stage callables in try/catch that records the exception in a host-owned volatile and rethrows.
  2. In `step-flow!`, after the loop, if the interpreter is `:faulted`, throw an ex-info carrying `{:fault … :cause …}` on every call.
  3. Test both drivers.

**P2-1 — Close-time drain consumes facts and discards their effects**
`earth_moon_host.cljc:473-486`; `flow.cljc:1291-1292`
- **Evidence:**
  - `flow/close!` drains first and returns `::ok` without `:runtime`. `close-flow!` then syncs `session` from the pre-drain runtime.
  - Reproduced: appending a `:status :failed` reply for request 1 to `(:facts x)` and closing gives `::flow/ok` with the session still `:phase :opening` and `:pending {1 …}`. The old code ended at `:phase :failed` with an empty `:pending`.
  - This needs facts in the ring that were never stepped, meaning appends that bypass the boundary writer.
- **Fix:** step until idle and sync `session` before calling `flow/close!`, or have flow return the final runtime on `::ok`. Add a regression test.

**P2-2 — Closing a migrated sender replays the receiver's facts into its stale VM**
`earth_moon_host.cljc:346-375`, `:302-308`, `:455-492`; `flow.cljc:1214-1226` (static trace, not executed)
- **Evidence:**
  - The sender flow keeps a reader on the shared facts ring. `flow/close!` drains it and resumes the sender's pre-lift VM once per receiver fact.
  - Traced through the existing "P1.2" test (`earth_moon_host_test.cljc:1203-1247`): after h2 closes the shared rings, `(close-connection! h1)` drives VM1 to a `put!` on the closed requests ring. That throws and is swallowed, and the test still passes.
  - If the rings are open, the stale VM appends duplicate requests with the same id lineage, which a live receiver's `pump!` will interpret.
  - If no remaining fact triggers a put and the facts stream has ended, the session loop spins on `nil` forever (`earth_moon_vm.cljc:57-58`, `engine.cljc:647`), so `close-connection!` hangs.
  - Ownership: attach mode is handed owner ring handles, so release performs an owner close. `dao.stream.flow.md:303-305` says the composition closes only its own attachments. A boot unwind would likewise owner-close the caller's rings.
  - During handoff two flows each hold a boundary writer for the same `:earth-moon/facts` identity. `::flow/single-writer?` is validated within one topology only.
  - The old close touched neither the VM nor another participant's streams.
- **Fix:**
  1. Retire the sender explicitly, either by passing the predecessor to `attach-vm-connection` or by a retire call that parks its port at newest without draining.
  2. Make the VM session loop halt on `:end`.
  3. Get an architect ruling on who closes rings for attached flows.
  4. Add a test that sender close leaves no stale requests in the shared `requests`.

**P2-3 — Eviction handling is cursor-only**
`earth_moon_host.cljc:332-339`; `flow.cljc:864-868`; `dao.stream.flow.md:234-247`
- **Evidence:**
  - On a gap, flow adopts the recovery cursor and reports `::reason :evicted` only in `step!` `:diagnostics` and an `:evicted?` flag. `step-flow!` drops the former and nothing reads the latter.
  - The retention class requires the consumer to reconcile. The reducer receives no gap event.
  - A lost reply leaves its request `:pending` forever; a lost surface fact strands the epoch.
  - The old `session/drain!` threw "Earth/Moon fact read failed".
  - This is hard to reach through the host API, since every append is followed by a step. It needs more than 64 unread facts, via boundary-writer bypass or P2-2.
- **Fix:** keep diagnostics on the host, mark the session when eviction occurs, and reconcile or fail `:pending` entries that may have lost replies. Test with more than 64 unread facts.

**P2-4 — Test coverage misses the paths that regressed**
`earth_moon_host_test.cljc:1490-1565`
- **Evidence:** the new deftest covers only the happy path. There is no host-level test for exception visibility, eviction, the `:commands` error path (`exchange!` outside the active session), sender close after handoff, or close with unread facts.
- **Fix:** add those five tests.

**P3-1 — Close is one-shot**
`earth_moon_host.cljc:460-461`, `:489-492`
- **Evidence:**
  - The `streams-closed?*` guard flips before the flow settles, so `::flow/pending` can never be resumed through `close-connection!`.
  - The fallback deliberately skips flow-owned rings, and the `:earth-moon/commands` ring is not reachable from the host map.
  - Reproduced with settlements emptied: `pending` and the facts append still `:ok`; a retry via the original host map stays `pending`.
  - I found no route to this with settlements intact.
- **Fix:** flip the guard only on `::ok`, and expose `commands` in the host map.

**P3-2 — `attach-vm-connection` now requires ringbuffers**
`earth_moon_host.cljc:295-308`, `:182-191`
- **Evidence:** only `:dao.stream/ringbuffer` is bound and retention is hardcoded, so attaching to any other stream type fails at boot. Previously any readable and writable handles worked.

**P3-3 — Smaller issues**
- **`:flow/error`:** an Exception object sits in session state until the next event (`:165`) and survives `close-connection!`.
- **`signal-settlement!`:** public and undocumented (`:432`).
- **`earth-moon-flow-surface {:driver :yin-vm}`:** without `:stage-fn` it advertises `session-stage-step` and `(session/initial)`, not the VM wiring `boot-flow!` uses (`:244-250`).
- **`@flow-runtime` after `::ok`:** it is the pre-close snapshot. A later `step-flow!` re-settles it and appends duplicate lifecycle dispositions.
- **Memory-logs:** the lifecycle and settlement logs are never closed.

**P3-4 — Admission check dropped**
`earth_moon_host.cljc:531-537`
- **Evidence:** the `:yin-vm` publish path no longer asserts `vm/machine-data?`. `sanitize-fact` output is machine data by construction, so this is defense-in-depth only.
- **Fix:** restore the assertion.

**Informational — Jolt.** Jolt shells keep the legacy driver (`src/jolt/…/earth_moon_host.jolt` overrides the namespace). Gap handling now differs by host: Jolt fails fast, the others reconcile.

**Process note.** `.flutter-plugins-dependencies` (tracked) was regenerated at 21:31:45 and an un-ignored `node_modules/` appeared at 21:30:42 during the review window, from other sessions. Keep both out of the commit.

## What passed

- **Surface normalization:** both drivers reach `::flow/ok`. Ports are named and anchored; fan-in is `:round-robin` for two inputs and `:single` for one. The IR passes `validate-ir`, including an inert `:init`.
- **`:single-writer?` within one topology:**
  - `:earth-moon/facts` and `:earth-moon/commands` each have only the ingress boundary writer.
  - `:earth-moon/requests` has only the stage out-port.
  - Boot fails closed without writer authority.
  - Under `:yin-vm` that out-port is vacuous: the VM writes requests through its own resource handle (`earth_moon_vm.cljc:53`). There is still one physical writer.
- **Transport binding:** `:complete` is excluded from the retention classes. Capability flags match owner ring handles. Attach resolves by identity and answers `:not-found` otherwise.
- **Settlement signaling:** the signal shape and identity match `poll-writer` validation, and the tail cursor comes from the same handle.
- **Step draining:** bounded at 64 steps of 64 events, one step per event in steady state, and it terminates when idle.
- **Teardown:** fence, drain, settle, release, `::ok`. Rings end closed, override streams close with suppressed-exception aggregation, and it is idempotent.
- **Cursor anchoring:** the facts port attaches at `anchor-newest`, so existing facts are not replayed. The request cursor defaults to newest and honors an explicit `:request-cursor`. The migration tests are green.
- **Portability:** every reader conditional in the diff lists `:cljd` before `:clj`. The `:clj` branch of `vm-fn` stays lazy. The pipeline list is built programmatically, as `dao.stream.flow.md:368` requires. No JVM-only symbol is selected under `#{:cljd :clj}`.

## For the `dao.stream.flow` owners (out of scope)

- `invoke` discards the exception object, which forced the host's `:flow/error` workaround.
- `close!` returns no runtime on `::ok`, which is the root of P2-1.

VERDICT: REJECT
