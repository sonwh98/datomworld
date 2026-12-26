Completed-GMT: 2026-12-25 23:16:59 GMT
Completed-Local: 2026-12-26 06:16:59 ICT

No P0 or P1. Both architect r1 P1s are closed in the code, and the amendment is correct for its narrow scope; what remains is one owed doc update and hardening notes.

**P2 | `docs/design/dao.stream.flow.md:92–107,379,386` (outside the diff's three files)** — The governing flow doc is not amended; the only requirement text is `dao.postgraphics.v11.md:291`. It still needs:
- the `:single-writer?` stream field, and its inclusion in the alias-equality rule;
- the transport-entry `:writers` binding (canonical ID to pre-fenced handle);
- `::flow/multiple-writers` and `::flow/missing-writer-authority`;
- the rule that a stale-epoch refusal must be terminal (next finding).

**P3 | `src/cljc/dao/stream/flow.cljc:785–794,936,1259–1273`** — "Stale authority faults cleanly" holds only if the injected writer omits `:dao.stream/retry?`.
- With `retry? true`, `append-class` returns `:retry`, the stage spins through the 1024-step pump and the 64-step drain, then settles `:interrupted` instead of faulting with `:dao.stream/refused`.
- Nothing is written either way, but the fault is masked. Pin the terminal-refusal contract in the doc and a test.

**P3 | `src/cljc/dao/stream/flow.cljc:598,668`** — An injected handle without the descriptor surface skips identity binding at both the pre- and post-acquisition checks.
- `acquire!` (`:644`) calls `stream/descriptor` unconditionally, so authority handles are held to a weaker standard than acquired ones.
- Suggest `(check! (stream/descriptor? injected) ::invalid-handle path)` when `single-writer?`.

**P3 | `src/cljc/dao/stream/flow.cljc:593–594,670,1635`; `test/dao/stream/pipe_test.cljc:708–713`** — A `:create`-mode `:single-writer?` stream with an in-topology writer is nearly unusable.
- Authority is required, yet the injected identity must equal the freshly acquired handle's, and stock `create!` mints a fresh identity (`memory_log.cljc:73`).
- The pipe test only passes by swapping the envelope type and overriding `:dao.stream/create`; `evaluate` has no injection path at all.
- Confirm this is intended, or scope the authority requirement to `:attach`/`:open`, the cross-topology cases v11 names.

**P3 | `test/dao/stream/flow_test.cljc:1022–1216`, `test/dao/stream/pipe_test.cljc:607–718`** — Untested paths:
- post-acquisition `::identity-mismatch` and unwind (`flow.cljc:668–671`);
- `:single-writer? false` being equivalent to absent across aliases (`:82,219`);
- a non-boolean flag at IR level (`:393`; only covered through `normalize`);
- an accepted prefix followed by a mid-batch refusal.

**P3 | `src/cljc/dao/stream/flow.cljc:595,661`** — A `:writers` entry keyed by an unknown or non-canonical alias ID is silently ignored on non-`:single-writer?` streams. On `:single-writer?` streams it fails closed as `::missing-writer-authority`. The name is also easily confused with `:boundary-writers`.

**P3 | `test/dao/stream/pipe_test.cljc:349–590`; `src/cljc/dao/stream/flow.cljc:1646–1647`** — 14 lines of format-only churn unrelated to the amendment.

**Verified against the checklist**
1. **Writer multiplicity:** `output-writer-counts` counts every `:out` port on canonical IDs, and ingress adds one (`flow.cljc:295–321`).
   - A mismatched `:single-writer?` between aliases yields `::alias-conflict`; `false` normalizes to absent; a non-boolean flag yields `::invalid-stream`.
   - The flag cannot be smuggled in at port level (`:106–107`).
2. **Boot authority:** `validate-host!` runs before any `acquire!`.
   - Missing authority yields `::missing-writer-authority`; a non-writer yields `::invalid-handle`; an attach-identity mismatch yields `::identity-mismatch`.
   - Zero-acquisition assertions are at `flow_test.cljc:1120,1123,1129,1136`; the read-only observer boots without authority.
3. **Routing:** every append onto a topology stream goes through `:writer-handle` (`:506`, `:932`, via `:1434`), and the `@fenced` guard still precedes delegation.
   - Lifecycle and host-sink appends are untouched.
   - Existing flows without `:writers` behave identically; public vars remain at nine.
4. **Fixtures and portability:** both fencing fixtures make the closure check, epoch check and commit one `swap!` transition (`flow_test.cljc:993–1019`, `pipe_test.cljc:690–707`).
   - They mirror the `memory_log.cljc` atom pattern, so I see no cross-host concern; brackets balance in all three files.

Static read-only review. Tests were not executed.

VERDICT: APPROVE-WITH-NOTES
