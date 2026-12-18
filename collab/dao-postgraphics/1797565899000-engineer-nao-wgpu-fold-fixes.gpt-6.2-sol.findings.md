Completed-GMT: 2026-12-18 03:55:12 GMT
Completed-Local: 2026-12-18 10:55:12 +07 (Indochina Time)
Coding-Agent: codex (gpt-6.2-sol)
Session-ID: 01a28730-94c2-76c0-9a43-6cee1d8f5489 (resumed Codex thread, verified in stdout JSONL thread.started)
# Fold fidelity fixes F1–F4 completed

Pushed docs-only commit `164ab2271ba224d07f064ad31c0fe83f3b896e34` to
`origin/docs/nao-wgpu-stream-fold`. The round changes three design Markdown files,
84 insertions and 36 deletions. Existing untracked task prompts were excluded.

The before refs use `6b83ef6e`; the after refs use `164ab227`.
NW = `docs/design/dao.nao.wgpu.md`, D = `docs/design/dao.stream.wgpu.md`,
V = `docs/design/dao.postgraphics.v11.md`.

| Finding | Before | After |
|---|---|---|
| F1 / errata Fix 2 | NW 129–135 listed the separate pass vector key. NW 175–198 and 255–296 lacked explicit write expectations, namespaced inline uploads or namespaced stencil reference. NW 379–390 listed 12 facts. NW 850–860 had a differential gate without an explicit errata vocabulary list for goldens. | NW 127–136 inventories `steps`, `uploads`, `stencil-reference`, `revision`, `expected-revision` and `next-revision`. NW 172–232 and 272–330 show allocations, a patch and inline uploads with the appropriate expected/next fields. NW 396–419 enumerates 14 facts, including `dispatched` and `evicted`. NW 495 and 585 use those identities in progress and eviction. NW 888–908 requires the namespaced forms and checked u64 pairs in pre-Wave-D golden vectors. |
| F2 | D 5–6 claimed Git preservation of a never-committed draft. | D 5–6 identifies the untracked 447-line owner-session draft and schedules collab archival at merge. The draft still exists untracked in the sibling checkout, so the pointer makes no completed-archive claim. |
| F3 | V 374–375 omitted the terminal-purity sentence. | V 374–377 restores the reviewer’s exact terminal-purity sentence and retains the 22-export audit. |
| F4 / errata Fix 1 | NW 795–813 and V 492 put browser evidence in the atomic cutover’s deletion gate. NW 868–871 left cross-host parity open to P3. | NW 822–849 scopes the atomic cutover and deletion to Unit 1, with four-runtime mock custody parity, migrated B/C suites, pinned Jolt eight-suite lane and CPU-oracle pixel parity. NW 836–838, NW 916–917 and V 494 place the three-workload ≤2/255 SDR Chrome proof in Unit 2 and keep cross-host parity open until the P3 native leg. |

The reviewer’s proposed `dispatched` row listed zero-effect `refused` as a possible
post-dispatch resolution. The owner errata authorizes the provisional fact and preserves
ratified G1. NW 407 therefore uses `execution-failed` for a correlated post-dispatch failure,
and NW 415 continues to reserve `refused` for known pre-dispatch rejection. Revision key
spellings make expected and next revision explicit. Concrete canonical vectors remain the
pre-Wave-D schema deliverable identified in the review.

## Attestations

- `git diff --check` and the staged whitespace check passed. The remote branch and local
  commit matched after push.
- `rg -n ':dao\.stream\.wgpu/|deprecated[-]until' docs/design` returned zero matches.
- The frame-provenance and post-submit refusal residue checks returned zero matches.
  The sole `requestAnimationFrame` mention remains in the no-callbacks context.
  The same-task texture-lifetime rule remains in NW §4.2.
- The vocabulary check found five commands, 14 facts, the namespaced errata keys in
  canonical golden requirements and no obsolete pass-vector identity.
- Errata Fix 3 remains clean. The two full references to `dao.nao.wgpu.schema` name the
  retired Slice B implementation. Errata Fix 4 remains clean. Requests, sequences, byte
  totals and wide offsets retain checked u64 `[lo hi]` pairs. Epochs and generations retain
  exact u32. The v11 safe-integer references concern Jing semantic values.
- The documentation checks verified 12 custody invariants, all 22 exports in the native
  coverage audit, 57 predecessor record kinds and 1,367 custodian lines. Both W2 bounds
  remain. V §9, including the per-runtime admission conditions, is byte-identical to the
  round-1 branch tip.
- Runtime and JVM tests were skipped for this docs-only round. Tracker, Wave D briefs and
  the draft archive move remain with the orchestrator’s landing sequence.
