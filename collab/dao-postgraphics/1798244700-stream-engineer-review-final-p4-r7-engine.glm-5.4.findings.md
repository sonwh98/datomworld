No blocking defects: 8 P2 and 8 P3 findings, all new to this round. Static review only — nothing was executed and no files were edited. Both earlier stream-engineer dispatches left empty findings files, and the Architect's round-4 approval covered only its own earlier findings.

## P2

1. **`src/cljc/dao/engine.cljc:531-536`** (same shape at `:576-581`) — Lease release unpins by buffer membership, not by revision.
   - With ticks 1–5 committed on a budget of 2, `[f 3]` and `[f 5]` both name `:buf/b`.
   - Acquiring one lease id on both is accepted. Releasing it on `[f 3]` first removes `:buf/b`'s custody pin.
   - Tick 6 then frees `:buf/b` and tick 7 rewrites it while `:published [f 5] :leases` still holds the lease.
   - No wrong data is served, because `buffer-matches-revision?` refuses later GPU registration, but it is early A/B reuse at the custody level.
   - Fix: key pins by `[revision lease-id]`, or refuse an already-held lease id.

2. **`engine.cljc:862-872`** — Only bare `:ok`, `:completed`, `:failed`, `:error`, `:execution-failed` and `:acceptance-unknown` are terminal.
   - A `:refused` or `:readback-failed` outcome returns `:invalid-completion-status` with the original state, so the step and its `:writing` buffer stay in flight permanently.
   - Namespaced `:dao.nao.wgpu/*` keywords match none of the bare ones.
   - Same-epoch reset, replay and backend switch all refuse `:step-in-flight` (`:1060-1062`, `:1182-1183`). Only a newer epoch clears it, and a plain refusal never produces one.
   - Fix: map definite refusals and readback failures onto the `:execution-failed` path; treat only progress facts as non-terminal.

3. **`engine.cljc:1069-1091,1093-1107`** — After reset or recovery, `:buf/a` is marked `:readable` at a `:buffer-revision` that no write has produced.
   - Same epoch: it physically holds an older tick. New epoch: nothing is uploaded.
   - Leases return `:backing :buffer`, submitted readers register `:ok`, and `submit-tick` dispatches with `:read-buffer :buf/a` (`:786`).
   - `:checkpoint-restored` carries no restore obligation.
   - A compliant boundary refuses that read as stale (`src/cljc/dao/nao/wgpu/boundary.cljc:333`), which feeds finding 2.
   - Fix: a needs-restore custody state, cleared by an explicit confirm.

4. **`engine.cljc:908-912` with `:1200-1223`** — Digest continuity is gated on `(= generation (:generation retained))`.
   - After a visual-mode backend switch (generation 1→2 from checkpoint 1), retained tick 2 is still generation 1.
   - Replaying tick 2 with altered `:inputs` skips the check, publishes, and overwrites the authoritative `:retained-ticks 2`.
   - Fix: compare inputs for every retained tick (they are backend-independent), or invalidate prior-generation retained ticks at the switch.

5. **`engine.cljc:958-959`** — Nothing bounds `:retained-ticks` or `:published` between checkpoints; only `:buffer-budget` exists (`:321-323`).
   - Both grow by one entry per tick until `verify-checkpoint`, `:published` with the full `:values` vector, and there is no backpressure.
   - If checkpoint verification stalls, growth is unbounded, which v11 §4.2 forbids.
   - Fix: a declared history budget that backpressures without skipping, or forces a checkpoint.

6. **`src/cljc/yang/postgraphics/wgpu/compute.cljc:222-241`** — `enqueue` validates only the lane, and `pop-lane` `assoc`s onto whatever is at the head.
   - On the JVM, one non-map entry makes every later `schedule-turn` throw there; because a turn is atomic, both lanes stall.
   - `:236` overwrites rather than checks `:dao.nao.wgpu/epoch`. A command compiled under an older epoch and re-enqueued after recovery is re-tagged and passes the boundary's fence.
   - Fix: validate at enqueue, refuse an epoch mismatch, and add a fence transition that requires a newer epoch and drops the queues.

7. **`engine.cljc:42-50,69-74,87`** — On Jolt, `scheme/eval-string` runs inside `f32-bits` and `bits->f32`, so each call reads and compiles Scheme.
   - `f32` costs two compiles, roughly 45 per particle per tick in `advect-step-cpu`, which is the exact-mode reference and fallback path.
   - Fix: hoist to a `def`, as `src/cljc/datomworld/demo/earth_moon_batch_core.cljc:17-18` does.

8. **`test/dao/engine_test.cljc:74-112,637-686`** — The "WGSL matches CPU bitwise" tests run a hand-written Clojure interpreter, not `advect-wgsl`.
   - The only assertions on the shader text are five `str/includes?` checks.
   - At `:689-790`, compiler output goes straight to the mock and the scheduler only sees `{:kind :compute :id i}`.
   - Compile → enqueue → `schedule-turn` → `valid?`/mock is therefore never exercised.

## P3

- **`engine.cljc:958`** — Publishing overwrites an existing entry with `:leases #{}`. Revisions beyond a rewound cursor stay leaseable (`:492-522`), so a lease taken in that window is silently dropped. After a visual switch the same `[field-id tick]` key is rebound to another generation's bytes.
- **`engine.cljc:617,1048,1247`** — `:epoch` is unvalidated at open, so an explicit non-integer makes the later `>`/`>=` throw instead of refusing. Recovery also accepts epochs above 2^32−1 that the command schema rejects.
- **`engine.cljc:1200-1223`** — A visual switch to `:wgpu` ignores `:wgpu-available?`, which `open-stage` does check.
- **`engine.cljc:844-848,857-860,960-969`** — Outcome events carry no `:request-id` or epoch, unlike `:step-dispatched`.
- **`engine.cljc:642`** — A function value (`:reference-fn`) is stored in continuation state, so that state is no longer portable data.
- **`compute.cljc:114,131,163,187`** — Compilers stamp constant `:epoch 1` / `:request [1 0]`. The boundary assigns these only when absent, so a second default-request command appended directly is refused as stale.
- **`compute.cljc:165-169`** — `:uniform-buffer` and `:wind-buffer` are documented optional, yet the canonical layout declares all four bindings and the boundary refuses an under-bound pass. `merge` also lets `:extra-bindings` override `[0 0]`/`[0 1]`.
- **`engine_test.cljc:752,754`** — `thrown?` has no `:jolt` arm, and `dao.engine-test` is in no Jolt manifest, so the `:jolt` arms of `dao.engine` are unexercised. Only the JVM lane has run evidence.

## Checked and sound

- Tick ordering, duplicate refusal, gap latch, and provenance/rotation checks.
- Quarantine, reader and in-flight gates on same-epoch reset.
- Scheduler fairness (both test schedules traced by hand) and strictly increasing requests within one scheduler.
- Lowered keys stay inside the closed vocabulary, and dependency direction is correct.

Findings 1–6 should be closed before a driver binds the engine to a real boundary.

VERDICT: APPROVE-WITH-NOTES
