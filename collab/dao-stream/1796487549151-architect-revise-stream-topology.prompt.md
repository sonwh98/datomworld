Created-GMT: 2026-12-05 16:19:09 GMT
Created-Local: 2026-12-05 23:19:09 Asia/Ho_Chi_Minh
Coding-Agent: interactive
Session-ID: not-applicable (interactive seat)

# Task: Revise the DaoStream topology specification

Role: Lead System Architect

Implementers:
- Assignment pending | Intended role: Lead System Architect | Rationale: Resolve lifecycle, replay, and portability decisions across stream and VM boundaries.

Revise the topology draft as a documentation-only change. Preserve explicit stream edges,
independent observers, runtime-owned cursor stepping, and host-owned dispatch. Own the
design decisions below and record the rationale for each. The proposed corrections are
starting points for architectural judgment.

Read first:
- Target: [dao.stream.topology.md](/Users/sto/workspace/datomworld/docs/design/dao.stream.topology.md), in the shared checkout. It was untracked at
  handoff, so a fresh worktree will not contain it. Reviewed SHA-256: `ae6101781b037fadf25a00736212e4186e9c632760a3254988d251e39bf9c4fc`.
  Check for later edits before preparing a revision from the current draft.
- `docs/agents/roles/architect.md`, `docs/design/datom.world.md`,
  `docs/design/dao.stream.md`, and `docs/design/datom.world.abi.md`.
- `src/cljc/dao/space/index.cljc` (staged publication) and
  `test/dao/stream/{memory_log,ringbuffer}_test.cljc` (retention and lifecycle).

## Findings to resolve

| Priority | Draft lines | Required outcome |
| --- | --- | --- |
| High | 380–395, 445–446 | Define close authority for logical streams versus attachments. One producer finishing must leave a shared output writable by other producers. Specify when the owner can close after outstanding work settles. |
| High | 365–370, 441–450 | Define fan-out publication progress and recovery after partial acceptance. Specify handling for transient, terminal, and ambiguous append outcomes, and distinguish in-memory resume from crash recovery. Define what a commerce confirmation witnesses. If a mutation requires atomic visibility, use one authoritative transaction record with downstream projections or justify an equivalent boundary. |
| High | 350–356, 438–440 | State edge retention and replay requirements. A bounded incremental fragment stream can lose its only update or tombstone, and a fresh oldest cursor can start after silent eviction. Require complete history or an explicit snapshot and resume protocol wherever the view depends on history. |
| High | 62–119, 144–218, 287–299 | Define an inert normalized grammar with stable IDs, ports, source and sink arities, stream-reference resolution, and executable references. Describe validation and host or guest resolution at boot. Use portable component references and arguments across encoding boundaries. Correct the `#dao.stream` typo and make all examples satisfy the grammar. |
| High | 253–257, 423–430, 479–487 | Specify bounded and fair owner-loop work, including resumption. Reject feedback cycles in the initial contract or define their visibility and progress rules. Declare fan-in ordering per interpreter. Explain whether replay reproduces projected emissions or only final state when ticks group inputs differently. |
| Medium | 301–318 | Define merge laws per slot type, including equal versions, tombstone precedence, and event-ID deduplication. The same admissible facts must converge under reordering and repeated delivery. |

## Acceptance criteria

- Supply a versioned normalized example and a corrected commerce topology. State which
  parts are portable across CLJ, CLJS, and CLJD and how unsupported host seams are reported.
- Walk through shared-writer shutdown, a successful append followed by a full or ambiguous
  append and restart, eviction before and after cursor minting, and a continuously ready
  input alongside another input. State the expected outputs and retained runtime state.
- Give a merge example with tied versions, a tombstone, and repeated delivery. Show the
  same final view under different arrival orders.
- Record the disposition of OD-1 through OD-3. Any deferred decision needs an explicit
  initial scope and must leave the normative examples implementable. Identify runtime
  conformance tests for later implementation.
- Return the revised document and a short disposition for each finding with updated
  line references. Start the report with actual `Completed-GMT` and `Completed-Local`
  timestamps, and identify any remaining owner decisions or verification gaps.
