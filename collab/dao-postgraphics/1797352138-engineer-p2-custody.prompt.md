# Task: Phase P2 Track B — Pure Layer 3 `dao.nao.wgpu` Custody, Schema, Ledger & Mock

You are a Senior Systems/Clojure Engineer implementing **Track P2-B (Layer 3 pure custody & stream layer)** inside worktree `/Users/sto/workspace/datomworld-pg-v11-p2-custody` on branch `feat/postgraphics-v11-p2-custody`.

## Scope & Hard Boundaries
- **Source of Truth**: `docs/design/dao.nao.wgpu.md` (already updated with Track 3 P2/P3 polish) and `docs/design/dao.postgraphics.v11.md` (§§2, 4, 5, 8 P2).
- **Zero Upper-Layer Dependencies**: Namespaces under `src/cljc/dao/nao/wgpu/` MUST have **zero** dependencies on `dao.postgraphics.*`, `yang.*`, `dao.gui.*`, or `yin.vm`. Check `clj -M:kondo --lint` and verify no circular/upward requires exist.
- **Strict File Ownership**:
  - Only create/modify files under `src/cljc/dao/nao/wgpu/` and `test/dao/nao/wgpu/` (plus your findings file `collab/dao-postgraphics/1797352138-engineer-p2-custody.findings.md`).
  - Do **NOT** modify `src/cljc/dao/postgraphics/`, `src/cljs/dao/postgraphics/`, `src/cljd/dao/postgraphics/`, `src/jolt/dao/postgraphics/`, `native/jolt-wgpu/`, `bench/`, `bb.edn`, or `docs/`.
  - Do **NOT** commit or push. Leave all changes cleanly in the worktree for cross-family review.

## Existing Invariants & Tests to Inspect First
Read carefully before designing:
1. `docs/design/dao.nao.wgpu.md` (full — flat schema, 40-byte binary codec, golden Packets A–F, 17 rejection cases, VRAM/pipeline residency rules, surface caps, transient arena cap 16, atlas R->R+1 barrier, manifest schemas).
2. `docs/design/dao.postgraphics.v11.md` (§§2, 4, 5, 8 P2).
3. `test/dao/postgraphics/wgpu_renderer_test.cljc` (existing custodian/image pan/surface/residency invariants).
4. `test/dao/postgraphics/terminal_async_accounting_test.cljc` (deferred/async terminal release accounting invariants).
5. `test/dao/postgraphics/binary_test.cljc` and `src/cljc/dao/postgraphics/binary.cljc` (portable CLJC binary encoding patterns across CLJ/CLJS/CLJD/Jolt).

## Required Implementation (`src/cljc/dao/nao/wgpu/`)
Implement clean, idiomatic `.cljc` modules portable across JVM Clojure, ClojureScript, ClojureDart, and Jolt:
1. `dao.nao.wgpu.schema` (`src/cljc/dao/nao/wgpu/schema.cljc`):
   - Flat `dao.nao.wgpu.stream` command & fact datom/record schemas matching `docs/design/dao.nao.wgpu.md` verbatim.
   - Manifest validation helpers (`dao.postgraphics` & `yang.postgraphics` manifests) where specified in `docs/design/dao.nao.wgpu.md`.
   - 40-byte fixed-record binary codec (`encode` / `decode` + strict validation) matching golden Packets A–F and all 17 documented rejection cases.
   - **Important Spec Audit Note**: Independently compute and cross-check Packet E's BLAKE3 digest against a standard BLAKE3 reference implementation (e.g., via Python `blake3` or Rust/standard test vector check if installed, or check our BLAKE3 math explicitly). If the spec's Packet E digest differs from canonical BLAKE3, report the exact discrepancy in your findings (and document clearly which bytes the test checks while flagging the spec fix!).
2. `dao.nao.wgpu.ledger` (`src/cljc/dao/nao/wgpu/ledger.cljc`):
   - Pure VRAM + pipeline residency budget accounting rules per `docs/design/dao.nao.wgpu.md`.
   - Deterministic eviction policies, 2-surface cap, 16-image pan budget, transient arena cap 16, explicit budget-exceeded rejection facts (never silent overshoot).
3. `dao.nao.wgpu.custody` (`src/cljc/dao/nao/wgpu/custody.cljc`):
   - Pure single-writer custodian state machine over flat stream commands -> deterministic state transitions + emitted fact records.
   - Covers resource lifecycle, surface/swapchain epoch invalidation, transient arenas (cap 16), atlas `R -> R+1` publish/barrier discipline, deferred/async terminal release accounting, and uniform explicit error/rejection facts.
4. `dao.nao.wgpu.mock` (`src/cljc/dao/nao/wgpu/mock.cljc`):
   - Pure deterministic mock executor consuming `dao.nao.wgpu.stream` batches through `custody` + `ledger`, producing verifiable execution trace facts & accounting summaries.

## Required Tests (`test/dao/nao/wgpu/`)
Port and expand tests so every invariant has runnable coverage across CLJ, CLJS, CLJD, and Jolt:
- Golden binary codec tests for Packets A–F + all 17 rejection cases.
- Ported custodian invariants from `wgpu_renderer_test.cljc` and `terminal_async_accounting_test.cljc` (plus 16-image pan, 2-surface VRAM/pipeline cap, transient arena cap 16, atlas `R -> R+1` barrier, epoch invalidation, double-free / unknown-id / use-after-free rejections).
- Upper-layer dependency check (verify `dao.nao.wgpu.*` requires zero `dao.postgraphics.*`, `yang.*`, `dao.gui.*`, `yin.vm`).

## Required Local Verification (Run All & Report Exact Output)
1. Format & lint:
   - `cljstyle check src/cljc/dao/nao/wgpu/ test/dao/nao/wgpu/`
   - `clj -M:kondo --lint src/cljc/dao/nao/wgpu/ test/dao/nao/wgpu/`
2. CLJ tests: `clj -M:test -r '^dao\.nao\.wgpu\..*-test$'`
3. CLJD tests (unset proxy vars!):
   `env -u HTTP_PROXY -u HTTPS_PROXY -u ALL_PROXY -u http_proxy -u https_proxy -u all_proxy NO_PROXY=localhost,127.0.0.1,::1 no_proxy=localhost,127.0.0.1,::1 bb src/dev/cljd_agg.clj --only dao.nao.wgpu.<each-test-ns>`
4. CLJS tests (`bb test:sub:cljs` or node shadow runner for `dao.nao.wgpu.*` — check `bb.edn` for how CLJS subsystem/focused tests run).
5. Jolt check if Jolt CLI/runner supports loading `dao.nao.wgpu` `.cljc` files cleanly (check `bb.edn` / `src/dev/jolt_j2_lane.clj`; do not edit shared runners).
6. Write concise findings to `/Users/sto/workspace/datomworld-pg-v11-p2-custody/collab/dao-postgraphics/1797352138-engineer-p2-custody.findings.md` listing files created, design choices, any spec audit findings (especially Packet E BLAKE3), and exact observed test/lint counts.
