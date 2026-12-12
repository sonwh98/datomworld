Created-GMT: 2026-12-12 07:19:36 GMT
Created-Local: 2026-12-12 14:19:36 Asia/Ho_Chi_Minh
Coding-Agent: qwen
Session-ID: a9de88fa-836e-40c5-b126-b0b34a1789f3

# Task: Review Option A for dao.space incremental publication

Role: Adversarial Code Reviewer and Security Auditor

Implementers:
- Model: qwen3.8-max | Assigned: 2026-12-12 14:18:50 Asia/Ho_Chi_Minh | Status: active | Rationale: Cross-family review of the Gemini/Codex-authored change as authorized by the owner.
- Status-Event: 2026-12-12 14:19:36 Asia/Ho_Chi_Minh | Model: qwen3.8-max | Status: failed | Rationale: Token Plan returned HTTP 401 before review. Prior session 911d043b-331f-4f4f-9a26-731a4be928e1.
- Model: qwen4-max | Assigned: 2026-12-12 14:19:36 Asia/Ho_Chi_Minh | Status: active | Rationale: Qwen subscription route verified with a content-free smoke check.

Completed-GMT: 2026-12-12 07:23:19 GMT
Completed-Local: 2026-12-12 14:23:19 Asia/Ho_Chi_Minh

The local input files contain exactly the prompt's diffs and excerpts — no additional source (notably `recording-content-handle`, `dao.stream.flow` emission semantics, `bt/store-tree` mark mechanics, and the REPL round-intake lifecycle are absent). Review is therefore based on the supplied evidence.

## Review verdict

**Approve with reservations.** The migration preserves manifest-last ordering, policy refusal → bulk fallback in the REPL, HEAD promotion gated on read-back (an improvement over the base Commerce indexer), and cursor advancement only after acceptance. The Commerce indexer's new `pending-publication` gate correctly serializes folds behind undelivered payloads and resumes at the first unaccepted payload. No P0/P1 regression is demonstrable from the supplied evidence. The findings below are latent invariant weakenings, a portability test gap, and a diagnostics regression.

## Findings

**P2 | src/cljc/dao/space/index.cljc:1283–1317 | Recorder drained and tree marks committed before delivery; refusal mutates the shared recorder before the policy check.**
Evidence: `publish` calls `bt/store-tree` (which records blobs into the session's shared recorder atom and sets stored-address marks on tree nodes) *before* evaluating `:policy-certified`/oversize (lines 1289–1309), and on `:ok` resets the recorder (line 1317) while returning a `:state` that is structurally indistinguishable from a delivered state. The old API made folding past an undelivered publication impossible (`ready?` false, `publish!` throws while staged); the new API enforces nothing — the docstring's "must retain them until accepted before publishing the next delta" is a caller obligation with no state marker. In the Commerce indexer refusal path (indexer.cljc:118–122) the folded state is discarded but the live `:index-session`'s recorder atom has already absorbed the dirty blobs; if `recording-content-handle`'s `:order` appends per store call rather than deduping by address, each retry inflates the payload list and the oversize measurement. The REPL and flow callers discard or never declare ceilings, so this is latent today, but it is a concrete weakening of the recording-handle invariant the design previously guaranteed mechanically.
Concrete fix: evaluate `:policy-certified` before any `store-tree` call; on oversize refusal, snapshot the recorder's `{:content :order}` before storing and restore it on refusal (or measure via a dry-run walk). Optionally carry an undelivered-publication marker in `:state` that `fold-batch`/`publish` reject, restoring the old mechanical guard for compositions that don't implement their own pending gate.

**P2 | test/dao/commerce/main_test.clj:112–140 | Backpressure-resumption coverage for the new cljc indexer is JVM-only.**
Evidence: `append-publication!` and the pending-publication gate in `src/cljc/dao/commerce/indexer.cljc` are reader-portable cljc, but the only test exercising full→resume (`paused?` reify intake, two `step!` calls, prefix-not-repeated assertion) lives in a `.clj` JVM test. The deleted `publication-ok-full-full-ok`, terminal-outcome, and resumed-then-read-failure tests in `index_test.cljc` were cross-platform; their replacements cover only happy path, refusal, and delta size. Node and Dart have zero coverage of the indexer's retry-progress logic, and the orchestrator's "three focused namespaces on JVM, Node, Dart" does not include this path.
Concrete fix: add a cljc test (e.g. in a shared commerce test namespace) that drives `indexer/step!` against a scripted full-then-ok intake and asserts `:next` resumption, cursor/HEAD deferral until acceptance, and no re-append of the accepted prefix.

**P3 | src/cljc/yin/repl/index.cljc:541–542 | Append-failure throw loses refusal diagnostics.**
Evidence: the old `:else` branch threw with `{:status status :reason reason :oversize oversize}`; the new `doseq` throw carries only `{:result result}`. The round-failure record (`:failure {:stage :publish :message …}`) no longer distinguishes backpressure from terminal intake outcomes or oversize, reducing operability of the replay path.
Concrete fix: include `:payload-index` and, when available, the publication's `:status`/`:reason` in the ex-data; keep the message stable for existing consumers.

**P3 | src/cljc/dao/commerce/indexer.cljc:108–126 | Pending-publication window extends exposure to silent ingress gaps.**
Evidence: while a publication is pending, `step!` skips draining entirely; `drain-stream` (lines 25–32) treats every non-ok outcome as end-of-drain with no gap accounting. On ringbuffer-backed streams, records evicted during a multi-step backpressure window are skipped silently when draining resumes. The hazard existed at base whenever step cadence lagged, but the new gate widens the window deterministically under sustained `:full`.
Concrete fix: have `drain-stream` distinguish `blocked`/`end` from `transport-error`/eviction and surface a gap count or defect, or document the retention requirement for streams attached to the replay indexer.

## Evidence limits

- `recording-content-handle`'s dedup/order semantics, `bt/store-tree`'s mark mutability, and `dao.stream.flow`'s emission delivery/backpressure contract are not in the supplied excerpts; the P2 recorder finding and any flow-delivery concern are conditional on those implementations. I verified the flow reducer's old collector always accepted, so its reliance on flow's emission contract is **not** a regression introduced here.
- The REPL comment "a fresh round has exactly one intake" is asserted but the intake lifecycle isn't shown; partial-prefix safety on failed rounds relies on that freshness plus content-address dedup at `jing/materialize!`.
- The pre-existing unresolved `Exception` lint in the Commerce indexer was confirmed present at base and is not attributed to this change.
- No commands were run; passing-test claims are taken as reported, not as correctness evidence.
