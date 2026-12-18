Completed-GMT: 2026-12-18 03:34:47 GMT
Completed-Local: 2026-12-18 10:34:47 +07 (Indochina Time)
Coding-Agent: codex (gpt-6.2-sol)
Session-ID: 01a28730-94c2-76c0-9a43-6cee1d8f5489 (Codex stdout JSONL thread.started)
# FINAL PACKET v2 documentation fold completed

Applied the owner-ratified document changes from the tracker’s 10:30 +07 row. The fold commit `203cc025` and a follow-up correcting the v11 transplant row placement
(`6b83ef6e`) are on `origin/docs/nao-wgpu-stream-fold`.

## FIDELITY CHECKLIST

Line numbers refer to the pushed commit. NW is `docs/design/dao.nao.wgpu.md`.
V is `docs/design/dao.postgraphics.v11.md`. D is `docs/design/dao.stream.wgpu.md`.

| Packet item | Application and verification |
|---|---|
| 1. Essence and framing | NW §1, lines 3–41, opens with the owner’s exact essence and identifies the command/fact vocabulary as the API. §1.1, lines 82–125, confines actual device calls to local host seams. V §6, lines 366–380, repeats the framing and links the capability audit. |
| 2. Shape B and pointer | NW §1, lines 3–41, retains the family and stream type and carries the exact datagram mitigation. §§2–3, lines 127–440, carry five command and twelve fact identities. D lines 1–7 match the packet’s pointer block exactly. See the draft provenance note below. |
| 3. Final namespace layout | NW §8.1, lines 767–791, records `word` and `ledger` retention, `command` and `boundary` replacement, command-map `mock`, P2 `web`, P3 `jolt`, and validator relocation. V §7, lines 474–475, retargets the transplant rows. |
| 4. E-edits | E1.1/G1 at NW §§3.1/4, lines 370–480. E1.2/G8 at §§1/4.1, lines 79–80 and 482–491. E1.3/G5 at §2, lines 145–165. E1.4 at §§1.1/6, lines 82–125 and 612–629. E2.1 and E2.3 at §2.1, lines 212–222. E2.2/E2.4/E2.5/E2.6 and G2 at lines 290–324. E3.1 and G3/G4 at §§5–5.1, lines 509–610. E4.1/E4.2 at §4.2, lines 493–507, with driver retry discipline at §7, lines 746–757. D1/D2/D3 at lines 290–294, 736–757 and 326–347 respectively. |
| 5. Round-B dispositions | u64 pairs at NW lines 145–153 and V lines 430–432. Authored Yang mips and deferred indirect at NW lines 220–222 and 319–321. Same-task lifetime at NW lines 493–507. Minimal versioned ABI at NW §6.1, lines 631–656, and V §6.4, lines 423–437. Predecessor counts of 57 record kinds and 1,367 custodian lines at NW lines 761–764, with 18 proposed versus 22 implemented exports at NW lines 621–624. |
| 6. OQ decisions | NW §§4–5 cover late settlement, zero-effect pre-dispatch refusal and explicitly reconstructible resources only. §2.1 and §4.2 cover CPU-encoded direct/dispatch and driver-owned cadence. §§8.2/9 cover the single in-place cutover, Chrome-only browser proof in P2, cross-host parity in P3 and separate Flutter/baseline retirement. W2 is retargeted to final contiguous bytes at NW §9 and V line 521. |
| 7. Atomic cutover | NW §8.2, lines 793–813, stages behavioral migration and composer retargeting before deletion, with all migrated custody invariants and browser-leg workload tolerance required before deletion in the same unit. V §§7–8, lines 474–475 and 492–493, carry the execution and retirement phase split. Implementation is outside this docs-only task. |
| 8. Fold map, registry, caller migration and v11 | NW §§1–9 and D implement the fold; NW §§7/8.1, lines 658–757 and 767–791, record composer and dependency dispositions. V lines 44–52, 309, 366–445, 474–475, 490–492 and 505–521 carry the retargets and A5.1–A5.6. The v11 §9 per-runtime admission policy and sparse/game rows were verified byte for byte against the base, including the pacing decision. Registry and caller implementation changes are outside the docs unit. |
| 9. Coverage audit | NW §8.3, lines 815–850, maps the exact 22-export set to command/fact equivalents or native seam ABI metadata. §9 makes that audit a release gate. Production readback is explicit. |
| 10. Axiom conformance | NW §1.1, lines 82–125, includes append-only portable I/O, hosts-only local non-migratable direct I/O, independent mock/replay/executor interpretations, DW:28 and testable peer requirements. §9 includes multi-observer facts, the four-runtime differential and DaoStar peer proof. |
| 11. Residual dissent | N/A to canonical docs. The packet records and closes the architect’s naming dissent; the fold applies the owner’s Shape-B decision. |

## Scope and source gaps

- The reviewed 447-line draft exists as an untracked file in the sibling checkout, with no
  separate creation metadata block above its title. The branch base lacks that path, and the
  draft body did not appear in the available Git history. The exact ratified stub is retained,
  including its provenance sentence. The sibling copy remains available at
  `/Users/sto/workspace/datomworld/docs/design/dao.stream.wgpu.md`. The stub’s Git-history claim
  could not be verified.
- The packet calls for a versioned field/default/enum/limit schema and a P3 ABI and codec.
  It does not assign the wire version, complete C signatures/status values, wire tags or
  byte layout. The fold preserves the required interface and evidence without assigning
  those values. The packet also leaves exact create/attach error subsets, release/teardown
  evidence fields and the reconstructible-resource eviction payload unspecified.
- The packet enumerates `passes` but its G2 amendment supersedes the pass/copy vectors with
  ordered `:steps`. The text records both the inventory and the active shape. Provisional
  dispatch assigns and owns its sequence and pins in §4. The public fact table follows the
  packet’s twelve names, which do not enumerate a separate dispatch event.

## Diff and attestations

- Three design Markdown files only, 881 insertions and 489 deletions. The pre-existing
  untracked task prompt was excluded. No runtime, tests, build files or registry changed.
- `git diff --cached --check` passed before commit. A documentation-only check confirmed the
  exact stub, five command kinds, twelve facts, twelve invariants and equality between the
  22 audit rows and the checked-in Darwin export list.
- `rg -n ':dao\.stream\.wgpu/|deprecated[-]until' docs/design` returned zero matches, including
  the stub. The three delivered docs have no RAF/frame-callback provenance refusal or
  post-submit zero-effect refusal. Same-task lifetime remains explicit.
- Checked u64 `[lo hi]` pairs appear in NW §2 and v11 §6.4. The source definitions confirm
  57 positional record kinds and 1,367 custodian lines at the committed base.
- Both W2 bounds are present. Admission text matched the base byte for byte. JVM sanity
  and runtime tests were skipped per request. Browser/native parity and W2 are release
  gates for subsequent implementation work.
