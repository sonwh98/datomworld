Created-GMT: 2026-12-05 18:11:14 GMT
Created-Local: 2026-12-06 01:11:14 Asia/Ho_Chi_Minh
Coding-Agent: agy
Session-ID: pending (provider-generated)

# Task: Reconcile the DaoStream topology reader contract in round 5

Role: Lead System Architect

Implementers:
- Model: Gemini | Assignment: pending via agy | Rationale: Resolve two reader-contract findings after the round 4 review.

Revise only the [topology specification](/Users/sto/workspace/datomworld/docs/design/dao.stream.topology.md) in the shared checkout.
The reviewed file is untracked. Its SHA-256 is `4edfad5b442347bb982e7c1bca9d580ec42a57aa219527a22f0eb685d35cb95e`.
Check the current version before editing and preserve concurrent changes.
The [round 4 review](1796493840645-reviewer-stream-topology-r4.gemini.findings.md)
records eight resolved findings. Keep this revision focused on reader transitions,
their use in scheduling and settlement, and the corresponding conformance cases.

Read the [architect role](../../docs/agents/roles/architect.md),
[foundations](../../docs/design/datom.world.md), and the DaoStream
[result convention](../../docs/design/dao.stream.md#result-convention),
[reading](../../docs/design/dao.stream.md#reading), and
[close](../../docs/design/dao.stream.md#close) contracts.

## 1. High priority — establish when an input is exhausted

The logical-time merge at line 645 treats a handle's `:dao.stream/end` as
evidence that no smaller record can arrive. Reader settlement at line 965
pairs that end with a lifecycle disposition. An attachment freezes at its
own close position. Even after the owner settles, the attachment can still
be missing the suffix appended between the two closes. See
[`close-freezes-attachment`](../../test/dao/stream/ringbuffer_test.cljc#L45).

Define one port-completion rule and use it for merge eligibility and final
draining. Require evidence that this reader reached the settled logical tail.
For an early-ended attachment, preserve its opaque cursor, reattach to the
same logical identity, and drain through an attachment known to cover that
tail. Specify how the reader obtains that evidence, including when settlement
arrives after the first attachment ends. If reattachment fails, the identity
changes, or a gap prevents ordered recovery, specify the suspended or faulted
state. Preserve bounded turns and the existing partial-upstream policy.

**Acceptance case.** A has a readable head at time 10. B has no qualifying
watermark. Close B's attachment, append time 5 through B's owner, then
settle B. Exercise the lifecycle record arriving both before and after the
reader observes attachment end. A must wait until B's earlier head is
accounted for. Successful recovery emits 5 then 10 exactly once. Failed
recovery keeps the saved cursor and withholds 10. Include ordinary owner
exhaustion to show that a clean input can still finish.

## 2. Medium priority — specify failed reads after committed work

Add a compact transition table near the read budget at line 584 covering
every `next` outcome and the forward-compatible unknown-outcome rule.
Identify the valid successor or recovery cursor, port status, diagnostic,
and retry condition. Cover `:refused` with and without `:dao.stream/retry? true`,
transport errors, invalid cursors and identity mismatches. A failed read
supplies no successor. Preserve the last successful progress, including
earlier committed publications and any pending candidate state. Reuse the
existing gap policy and the completion rule above. Specify how a failed
port affects logical-time eligibility and when sibling work can proceed.

**Acceptance case.** Commit output X and its checkpoint S1/C1, then fail
the next read in the same turn. A retryable failure yields and resumes at
C1. The next success emits Y once and leaves the output sequence [X, Y].
A terminal cursor failure preserves S1/C1 and reports the port and outcome.
See the analogous [index regression](../../test/dao/space/index_test.cljc#L1627).
Include an unknown read outcome with and without a retry hint.

## Completion

Update the normative rules, walkthroughs and conformance checklist together.
Cross-reference the single completion rule wherever end affects scheduling.
Return the revised SHA-256, a disposition with line references for each
finding, and the checks performed. Distinguish specification checks from
runtime cases awaiting implementation. Begin the report with actual
`Completed-GMT`, `Completed-Local`, `Coding-Agent` and `Session-ID` fields.
The revised draft goes to an independent reviewer.
