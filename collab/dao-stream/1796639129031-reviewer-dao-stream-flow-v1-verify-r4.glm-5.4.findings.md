Created-GMT: 2026-12-07 10:30:34 GMT
Created-Local: 2026-12-07 17:30:34 +07
Coding-Agent: glm
Session-ID: 881d4fc1-a1a1-490d-aa68-7b49a81292a8

# Task: Final Verification & Consensus Sign-Off of dao.stream.flow v1 Spec Suite (r4)

Role: Independent Reviewer

Implementers:
- Model: glm-5.4 | Assigned: 2026-12-07 17:25:29 +07 | Status: completed | Rationale: Resumed same GLM-5.4 reviewer session for final consensus sign-off after GPT-6.2-Astra r5 resolution.

Completed-GMT: 2026-12-07 10:30:34 GMT
Completed-Local: 2026-12-07 17:30:34 +07

# Final verification r4: dao.stream.flow v1 spec suite

**Verdict: READY WITH MINOR FIXES.** All 3 P2s and all 14 P3s from r3 are resolved, and no P1 or P2 remains. Four P3s are left: one regression in rewritten text and three small gaps or nits. None blocks implementation.

The specs are unchanged since the r5 reconciliation (modified 17:24). I created or edited no file.

Paths: `flow.md` is `docs/design/dao.stream.flow.md`, `durable.md` is `docs/design/dao.stream.flow.durable.md`, `literal.md` is `docs/design/dao.stream.literal.md`, `stream.md` is `docs/design/dao.stream.md`.

## 1. The 3 P2s: all resolved

| # | Item | Status | Evidence |
| --- | --- | --- | --- |
| 1 | `:transports` contract keys | Resolved | flow.md:378 reuses the existing host dispatch table with `:dao.stream/create` and `:dao.stream/attach`. Those are the keys `host-dispatch-create!` and `-attach!` read (src/cljc/dao/stream.cljc:378, 392). `:dao.stream/open` is the named open key, and `:backends` names the backend factories (flow.md:379). |
| 2 | Finite producerless `:mode :open` journal | Resolved | flow.md:380 allows `{:finite true}`. Boot mints the tail cursor from its own opened handle before enabling producers, so the host never fabricates a cursor. The signal carries that cursor and identity (flow.md:389-392). External writers now need bindings in every mode. |
| 3 | Read `transport-error` branching | Resolved | flow.md:402-403: `:read-stalled` only with `:dao.stream/retry? true`, otherwise `:faulted`. This matches stream.md:117-124 and the remote channel-gone answer (remote.cljc:547-553). |

## 2. The 14 P3s: all resolved

| # | Item | Location |
| --- | --- | --- |
| 1 | Alias order is now unsigned UTF-8 bytewise, which is host-independent | flow.md:89-91 |
| 2 | `close!` names the `:dao.stream.flow/pending` outcome with `:runtime`, and the phase table agrees | flow.md:353, 414 |
| 3 | Host teardown uses reason `:interrupted` | flow.md:413 |
| 4 | Reader release is the adapter closing its forwarding reader handle | flow.md:414 |
| 5 | Retention is scoped to streams read in-topology, and the delta class permits only `:await-snapshot` | flow.md:213 (see finding 1) |
| 6 | The owner writes `:evicted`; `:on-partial-upstream` is named with both values | flow.md:251 |
| 7 | Port statuses are enumerated | flow.md:406-407 |
| 8 | `:logical-t` consumers wait for a watermark or producer settlement; no idle watermarks | durable.md:64 |
| 9 | Every external writer needs a settlement binding | flow.md:380 |
| 10 | `read-literal` and `payload` are marked private; six public operations | literal.md:186, 190 |
| 11 | Checklist rejects metadata and unqualified refs, and the round-trip uses per-host reads | literal.md:216-218, 233 |
| 12 | Keys are named: `:pipeline-index`, `:hop-index`, `:anchor`, `:backends`, the three budgets, `:run-id`, `:code-versions` | flow.md:370-383 |
| 13 | "Admission" is now "Control-stream claim"; "source progress" is now "input cursor progress" | durable.md:5, 229-230 |
| 14 | Stale wording is corrected | literal.md:29, 165, 227-229 |

## 3. Regression checks

- All 11 fenced `edn` blocks parse (flow 4, durable 1, literal 6).
- Zero `^{` metadata and zero forbidden `:runner`/`:exec` keys.
- No leftover vocabulary, including `:create!`, `:attach!`, `:open!`, `stream-identity` and `gaps-observed`.
- Both cross-doc anchors and all relative links resolve.
- `datom.world.md` and `stream.md` are content-identical to HEAD. The `stream.md` mtime changed to 17:20:48, but `git diff` is empty.
- One regression in rewritten text: finding 1 below.

## 4. Remaining findings (all P3)

P3 | flow.md:213 | **Regression.** The r5 rewrite of this line dropped clauses I verified in r3. The surface key `:dao.stream.flow/retention` (lowered to `:retention`) is now spelled nowhere in the suite. Also gone: "`validate-ir` rejects omissions" for streams outside memory logs and journals, and "the three core policies are the only valid policies for their classes". | Restore the three clauses alongside the new scoping sentence.

P3 | flow.md:380, 394 | The `{:finite true}` guard is incomplete in three ways.
- It says "no external writer", but an opened journal written in-topology also has no external writer. Its boot tail would be stale once topology writers append, and readers would settle early.
- The return channel for boot-supplied cursor and identity is unnamed; `:boundary` covers only ingress and egress.
- "A finite preloaded journal can signal its boot tail" (394) now duplicates the `:finite true` path.

| Require `:finite true` to be producerless and reject it otherwise. Name the returned binding. Delete or merge the sentence at 394.

P3 | flow.md:413 vs 251 | `:interrupted` appears only in the `close!` table. The reason list at 251 has the other three. | Add `:interrupted` at 251.

P3 | literal.md:159, 165, 167 | Three wording leftovers. "extension keys lives" has a subject-verb slip from the rename. "consumer metadata" was not renamed. "topology `<exec-ref>` maps" cites a concept the rescope retired. | Use "extension keys live", "consumer keys", and "stage option maps".

**Observations, not findings**
- literal.md has six public symbols, one above the 2–5 target (docs/agents/malleability.md:74).
- `:dao.stream/open` sits in the contract's key namespace but has no definition in `stream.md`. It can ride with the deferred landing pointers.

## 5. Final verdict

**READY WITH MINOR FIXES.** The four P3s can go into the same edit that adds the deferred landing pointers.
