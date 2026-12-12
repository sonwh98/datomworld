Created-GMT: 2026-12-12 07:23:19 GMT
Created-Local: 2026-12-12 14:23:19 Asia/Ho_Chi_Minh
Coding-Agent: qwen
Session-ID: a9de88fa-836e-40c5-b126-b0b34a1789f3

# Task: Reconcile independent review of Option A for dao.space publication

Role: Adversarial Code Reviewer and Security Auditor

Implementers:
- Model: qwen4-max | Assigned: 2026-12-12 14:23:19 Asia/Ho_Chi_Minh | Status: active | Rationale: Reconcile the four findings using the local source evidence supplied below.

Completed-GMT: 2026-12-12 07:24:22 GMT
Completed-Local: 2026-12-12 14:24:22 Asia/Ho_Chi_Minh

Reconciliation against the supplied excerpts. No tools used; this is a read-only disposition.

## Per-finding dispositions

**1. Recorder P2 — Withdrawn (not a regression; proposed fix was unsound).**
- `recording-content-handle` (index.cljc:508–531) deduplicates by address: duplicates answer `:present` and `:order` is first-insertion order. The retry-inflation premise is factually refuted; the refusal test (1717–1730) confirms identical result and recorder content on retry.
- The base `publish!` excerpt (1396–1413) shows the same store-then-check-policy structure, so side effects before refusal are unchanged, not introduced.
- My "snapshot/restore recorder on refusal" fix would have been harmful: stored-address marks persist on the shared btree nodes, so clearing the recorder while marks remain would make a retry emit a manifest naming blobs it can no longer reconstruct. Retention on refusal is the correct invariant.
- Delivery ownership is the owner-approved contract. The REPL excerpts confirm the round-local intake (`open-publication` creates a fresh `memory-log` per round; `step` dissocs `:publication`), so whole-round replay from the verified frontier is sound; the indexer gates folds behind `pending-publication`; the flow reducer's reliance on flow emission is identical to base (its collector always accepted). My claim that the old API "made folding past an undelivered publication impossible" overstated the guard: `ready?` gated the run loop, `fold-batch` itself never had a readiness check. Residual: the obligation is docstring-enforced only — acceptable under the approved contract, no action.

**2. Coverage P2 — Residual host-coverage limitation, not a blocking defect.**
The shadow config defines only a `:browser-test` node build scoped to `dao.commerce.browser-test`; `main_test.clj` is JVM-only and there is no Dart alias. The Commerce harness never had Node/Dart coverage of the indexer, so the JVM-only backpressure test is a pre-existing harness boundary, not a regression introduced by this change. The deleted cross-platform tests covered removed machinery; their cljc replacements run on all three hosts. Within the agreed porting scope (API migration, not harness expansion), this is non-blocking. Recommended follow-up, outside this commit: a portable full→resume test for `append-publication!`/pending-gate, or a Commerce cljc test build.

**3. Diagnostics P3 — Mostly withdrawn; one narrow informational delta remains.**
Correct that both base and current store only `ex-message` in `:failure`, and ex-data (`:result`, `:status`, `:next`) was discarded in both — no ex-data regression. Oversize took the bulk fallback in both versions, never the throw path. The one observable delta: base terminal outcomes surfaced the distinct message "index publication cannot continue from this intake outcome" (via `publication-terminal`), while `:full` surfaced "complete-retention publication intake refused"; current code emits the latter for every non-ok outcome, so `:failure :message` no longer distinguishes terminal failure from backpressure. Informational only; optional one-line fix is to include the outcome keyword in the throw message. Non-blocking.

**4. Replay gap P3 — Withdrawn as a regression.**
`drain-stream` returns the last accepted cursor on every non-ok outcome, so a stalled or errored read never advances past unread records — my "silently skipped" characterization was wrong. The in-scope domain logs are caller-created complete-retention append-only logs (`create-empty-domain-streams`), where eviction cannot occur. Deferring folds while a publication is pending is required by the new delivery boundary, not an added hazard. Any exposure with arbitrary evicting inputs is a pre-existing limitation of `drain-stream`, out of scope; a docstring note on the retention requirement is optional.

## Commit readiness

**No remaining work required within the agreed scope.** Two findings withdrawn on evidence (recorder, replay gap), one reclassified as a pre-existing host-coverage limitation with a recommended follow-up (Commerce Node/Dart backpressure test), one reduced to an optional informational diagnostics tweak. No P0–P2 regression stands against the changed code. This recommendation is advisory; the process's separate landing authority decides the commit.
