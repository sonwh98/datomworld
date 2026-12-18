Created-GMT: 2026-12-15 16:57:21 GMT
Created-Local: 2026-12-15 23:57:21 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (provider-generated)
# Task: dao.postgraphics v11 — Phase P2 Execution Blueprint (r2)
Role: Lead System Architect
Implementers:
- Model: qwen4-max | Assigned: 2026-12-15 23:57:21 +07 | Status: active | Rationale: r2 re-dispatch via ZCode subagent after r1 headless qwen session (1797352138-architect-p2-blueprint.prompt.md, PID 97658) was killed by harness teardown 16:37Z with no deliverable; fresh session, same brief content re-authorized by incoming orchestrator seat

## Mission

Produce the **Phase P2 execution blueprint** for `docs/design/dao.postgraphics.v11.md` Phase P2 ("Portable custody, browser first", §8 row P2), structured as three parallel implementation waves (A, C, D) plus the P2 visual demo gate. This blueprint is the contract the orchestrator will use to brief and gate wave implementers; it must be directly executable.

## Read first (in this repository, main checkout)
1. `docs/design/dao.postgraphics.v11.md` — §2–§6 (contracts), §7 (transplant/deletion ledger), §8 P2 row + P2–P4 stop conditions, §9 verification matrix rows that bind P2 (Sparse UI admission :525, Heterogeneous game admission :526, Semantic purity, Compiler boundaries, Static stages, Cadence, Model binding, Cache and custody, Atlas and transients, Peer honesty, W2 encode :537), "Review decisions still requiring evidence".
2. `docs/design/dao.nao.wgpu.md` — the ratified Layer 3 device contract (updated with Track A P2/P3 polish at 81dc1331).
3. `collab/dao-postgraphics/1797321046236-architect-p0-pacing-ruling.qwen4-max.findings.md` — **binding** Rulings 1–3 (spin-normative falsifiers, Jolt Sparse spin re-baseline prerequisite, boundary-successor deadline accounting).
4. `collab/dao-postgraphics/1797352138-architect-p2-blueprint.prompt.md` — the original r1 brief (scope to honor).
5. `docs/agents/team.md` + `docs/agents/build-n-test.md` — role/independence rules and the gate ladder you must design wave gates around (G1/G2 remote, no full `bb test` locally).
6. Live tree: `src/cljc/dao/postgraphics/`, `src/cljc/yang/` (existing frontend/stage conventions), `src/cljs/dao/postgraphics/web/`, `src/cljd/dao/postgraphics/`, `native/jolt-wgpu/`, and the P2-B custody work in flight at `/Users/sto/workspace/datomworld-pg-v11-p2-custody/src/cljc/dao/nao/wgpu/` (uncommitted: word/schema/ledger/custody.cljc — read-only inspection for interface shape; do NOT edit that worktree).

## Deliverable (write to `collab/dao-postgraphics/1797353841000-architect-p2-blueprint-r2.qwen4-max.findings.md`)

1. **Wave contracts** — for each of Wave A (Layer 1 profiles + World emission: `dao.postgraphics.{world,view,query,profile,derive,geometry,uast}` greenfield, `dao.gui.compiler` parallel emission, v10 `lowering.cljc` untouched & buildable), Wave C (Layer 2 Yang: catalog entry, static stages, four sibling compilers, cadence composer, manifest handoff to `dao.nao.wgpu.stream`), Wave D (Chrome thin executor, Canvas/Flutter peer migration, custom material contract, `:spin` benchmarks, Chrome visual spot-check demo `bb demo:p2-*`):
   - bounded file ownership list (exact paths, disjoint across waves; name cross-wave interface seams);
   - acceptance criteria as checkable gates (commands + assertion sources, mapped to §9 rows);
   - dependency/handoff points on the other wave (what C consumes from B's custody contract, what D consumes from A/B);
   - model-role fit per `team.md` (implementation vs review family) for each wave.
2. **Interface contracts** — the precise Layer 1 value shapes (admission pipeline, profile, clocks), the Layer 2 stage/manifest/catalog usage against `yang.frontend`/`yang.stage` as they exist, and the `dao.nao.wgpu.stream` command/fact vocabulary as pinned in `dao.nao.wgpu.md` — flag any place the ratified Layer 3 contract and v11 §5/§6 wording still diverge, with your ruling.
3. **Benchmark binding** — how §9 Sparse UI / Game gates run under Rulings 1–3 (spin-normative p95 vs r5 P0 baselines, Jolt Sparse re-baseline prerequisite, boundary-successor dual reporting), including which hardware pins and which driver changes belong to P2-Pre's in-flight track so Wave D doesn't duplicate them.
4. **P2 exit checklist** — every §9 P2-row gate + §8 P2 exit clause, with status columns the orchestrator fills per wave (demo requirement included: a runnable visual spot-check demo at phase exit with exact launch commands).
5. **Risks/deferred** — anything you rule must wait for P3 (retirement, native layout probes, Owner ratifications), each with the §-reference that defers it.

Constraints: read-only; no commits; targeted test runs only if they de-risk a contract; cite file:line for every design claim; where the v11 design is ambiguous, issue a ruling rather than an option menu, and mark it clearly as a ruling subject to Owner override.

Begin your findings report exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS +07>
Coding-Agent: qwen
Session-ID: <your session id>
