Created-GMT: 2026-11-26 06:0x GMT
Created-Local: 2026-11-26 13:0x +0700
Coding-Agent: interactive (ZCode seat, master-green orchestrator)
Re: sequencing note for the three queued shiva items (node splits, dart wrappers, weight refresh)
Re-Gate: all three are gated on the NEXT nightly's NDJSON per-job data (the emission landed `10fccf2e` after the current confirmation run launched)

# SEQUENCING: the three queued items execute in one round AFTER the next nightly emits NDJSON

This file is the standing dispatch order for the master-green seat (me) — no new brief is
needed; the three prior findings files carry the full specs:

1. `collab/general/1795590000000-architect-agy-crossreview.gemini-4-argon-high.findings.md`
   §Priority 3/4 — the dart ordering + per-var wrappers spec, the node subsystem split
   spec (yin.vm → 4-6 groups isolating semantic.derive/safepoint-harness/scan/
   linker.dht-end-to-end/linker; yang.python → 3-4 groups), and the
   node_shard/dart_shard registry-alignment requirement.
2. `collab/general/1795700000000-qa-engineer-shiva-wall-optimization.codex-gpt-6.1-terra.findings.md`
   — the honest stops and what each needs (measured node per-ns durations; generated-
   registration preservation proof for dart wrappers).

## The sequence

1. **Wait for the next shiva nightly** (the first with `10fccf2e` NDJSON active) to
   complete. Expected wall ~9-12h from its launch.
2. **Run the Gantt aggregation** (`lane_timing` task) over its `runs-ndjson.txt` →
   measured per-namespace node durations and per-isolate dart durations.
3. **Dispatch one engineer round** (codex terra, shiva) implementing all three with the
   measured weights as hard inputs:
   - node `yin.vm`/`yang.python` sub-shard splits (grouping = measured weights; the
     named heavy namespaces isolated per the agy spec);
   - dart per-var wrappers for `corpus-test` (with the generated-registration/fixture
     preservation proof the prior round required — the proof must precede any run);
   - weight-table refresh: node residual weights + LPT slow-queue table both switch to
     NDJSON-measured values (refresh mechanism documented in comments per the landed
     convention).
4. Countersign (set-equality + scoped green runs per the standing bars) → land → the
   following nightly measures the projected shiva wall (~12h → ~3-4h).

— master-green orchestrator seat
