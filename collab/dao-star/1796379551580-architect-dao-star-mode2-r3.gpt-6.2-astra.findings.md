# Architect Findings (r3): `dao.star.md` and `dao.star.mode2.md`

- Timestamp: 1796379551580
- Task: `task-1025` (`gpt-6.2-astra`, Session-ID `01a24090-fecf-7d11-948b-cfaca87c116e`)
- Status: Revised both architecture specs and preserved Slice 0.

For N6, the spec keeps the driver's existing offer step. After acknowledgment, the source publishes the export fact, waits for gate visibility, then sends the SSE notice. The candidacy window covers that sequence.

| Finding | `docs/design/dao.star.mode2.md` | `docs/design/dao.star.md` |
|---|---|---|
| N1 · Channel binding and rotation | 23–25, 56–57 | 124, 143 |
| N2 · Grammatical redaction by custody occurrence and unmodified fold proof | 63, 77 | |
| N3 · Grant/release decline and clock deadline | 61 | 124 |
| N4 · Five layout limits and nine-cell kernel matrix | 42–50 | |
| N5 · Semantic module-fetch proof and native refusal | 50, 67, 77 | |
| N6 · Offer, gate visibility and notice ordering | 54, 61 | |
| P3 · Foreign intent, local fold cost, confirmed read boundary and gesture latency | 63 | |
| P3 · Outbound refusal and non-server stream hand-back proof | 54, 57, 77 | |
| P3 · Custody subject K and exportable kernels | 21, 42–50 | 100, 114 |
| P3 · Kernel entry, freeze, rehydration, fuel and writer/reader behavior | 42 | |
| P3 · Real-page SSE reader | 77 | 115, 122 |
| P3 · Renewal evidence and lineage lapse | 73 | |
| P3 · Complete capacity-one decision snapshot | 25 | |
| Nits · WS allocation boundary, candidate journal retention and ASCII apostrophe | 57, 59 | 124 |

`git diff --check` passed. Untracked Mode 2 spec checked separately for whitespace errors. `git status -s` showed only the two design documents and existing files under `collab/dao-star/`. No implementation files changed.
