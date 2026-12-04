Created-GMT: 2026-12-04 09:50:35 GMT
Created-Local: 2026-12-04 16:50:35 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: Architect r2 Revision of docs/design/dao.star.mode2.md and docs/design/dao.star.md
Role: Lead System Architect
Implementers:
- Model: gpt-6.2-astra | Assigned: 2026-12-04 16:50:35 +07 | Status: active | Rationale: Reconcile glm-5.4 adversarial review findings (1796374829000-architect-dao-star-mode2-scope.glm-5.4.review.md) and incorporate owner rulings (2026-12-04)

You are acting as Lead System Architect (see `docs/agents/roles/architect.md`) in `/Users/sto/workspace/wt-daostar-mode2`.

Read first:
- `collab/dao-star/1796374829000-architect-dao-star-mode2-scope.glm-5.4.review.md`
- `docs/design/dao.star.mode2.md`
- `docs/design/dao.star.md`
- `src/cljc/yin/vm/semantic/layout.cljc` (lines 910-1220)
- `src/cljc/yin/vm/ucf/compose.cljc`, `src/cljc/yin/vm/ucf/holder/driver.cljc`, `src/cljc/yin/vm/ucf/holder/export.cljc`
- `src/cljc/dao/stream/middleware.cljc`, `src/cljc/dao/jing/content.cljc`, `src/cljc/dao/jing/content/step.cljc`
- `src/cljs/dao/stream/ws/browser.cljs`, `test/dao/stream/ws/browser_test.cljs`

Revise `docs/design/dao.star.mode2.md` and `docs/design/dao.star.md` to resolve EVERY finding in `collab/dao-star/1796374829000-architect-dao-star-mode2-scope.glm-5.4.review.md` under these explicit **Owner Rulings (2026-12-04)**:

1. **S2-1 (Kernel choice — owner ruled 2026-12-04)**: Mode 2 supports **all three linearized kernels** — **`yin.vm.debruijn.register`**, **`yin.vm.debruijn.stack`**, and **`yin.vm.semantic`** (including cross-kernel migration between them). Specify a pluggable lift/lower/step seam in `yin.vm.ucf.holder.*` (`export.cljc`, `driver.cljc`, `compose.cljc`) dispatching to `yin.vm.semantic.layout/lift-task` and `layout/lower-task` for register/stack and `rows/lift-task`/`lower-task` for semantic, while leaving `src/cljc/yin/vm/ucf/rows/` completely untouched. Record `layout.cljc`'s current limits (no `:install` children carried, `:ambiguous-image` refusal) explicitly. Port Mode 2 lineages (and the Mode 2 cart demo) to run on a linearized kernel (defaulting to register, tested with stack & semantic too) rather than the AST walker.
2. **S2-2 (Candidacy deferral — owner ruled 2026-12-04)**: Specify a sanctioned candidacy deferral tick window in `yin.vm.ucf.compose` / `holder.driver` so a fresh export defers server reclamation until the tick window expires or the browser declines, ensuring the browser wins a fresh export without artificial tick ordering.
3. **S2-3 & S2-5 (Ledger confidentiality & cost — owner ruled 2026-12-04)**: Specify a lineage-scoped redaction transform at the served authority journal entry (preserving tx identity and `t`-density) so a browser never receives another lineage's input or effect payloads, plus a kept-cursor prefix `read-ledger!` to avoid full-history re-reads over WebSocket on every tick. State the per-tick and per-gesture authority traffic honestly.
4. **S2-4 & S2-6 (Pre-ShiBi browser identity & non-durable browser journal — owner ruled 2026-12-04)**: Rule that the private per-lineage credential on the attributed WebSocket channel serves as the pre-ShiBi allow-list for browser migration back. Specify a server-side "remote holder media and front, no driver" entry and a browser-side `driver/initial` assembly with a non-durable progress journal (documenting that exclusivity rests on the server authority's durable ledger per UCF §7.7).
5. **All remaining P2 and P3 findings** in `1796374829000-architect-dao-star-mode2-scope.glm-5.4.review.md`:
   - **Slice 0**: S0-1 (name the host tick/controller pump), S0-2 (retain in-progress transition across yields + same-token replay test during forced yield), S0-3 (make Slice 0 a DOM-shim proof on Node CLJS and put the real-browser DOM assertion in Slice 2's integration gate), P3 (egress grammar by reference + error medium/appender + fresh-projection source).
   - **Slice 1**: S1-1 (admit `:yin.k/modules` addresses for module fetches in the lineage export gate, or separate gated code service + add missing-module fetch test), S1-2 (compose `:dao.stream.remote/events` to surface `:dao.stream/refused` by request id), S1-3 (align `dao.star.md:124` to the separate private lineage credential; specify mint, delivery, rotation, binding fact, and gate decision medium + clear-text note), S1-4 (clarify served-pair lease regime), P3 (pair retention sizing + re-issue on `full`).
   - **Slice 2**: S2-7 (browser-resident task streams must be server-resident; `:serve!` re-answers served descriptor or returns nil; drop unverifiable "returning peer's own channel" clause), S2-8 (record driver-minted custody occurrence with export fact; state post-return token rotation, per-return candidate/journal policy, and stopping holders on lineage lapse), S2-9 (fix `dao.star.md:134` completion semantics per UCF §7.7.8: `:awaiting-completion` / `:orphan`), S2-10 (browser tab throttling / `pagehide` hand-back, page mode as data in projection, `ws://` explicit limit), S2-11 (define behavior for inputs arriving while exported and unheld), and all P3s (pin authority at session establishment, remote arbitration descriptor, WebSocket frame bound, fenced writer `:yin.k/admit`, remote reflection `blocked` caveat, browser `:clock` source, `dao.star.md` header & line 132 cleanup, `.cljc` host test matrix).

Constraints:
- Do NOT touch `src/cljc/yin/vm/ucf/rows/`.
- Run `git diff --check` and confirm no whitespace issues.

Begin your final response with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS +07>
Coding-Agent: codex
Session-ID: <exact Session-ID>

Then summarize how each finding (S0-1..3, S1-1..4, S2-1..11, and P3s) was resolved.
