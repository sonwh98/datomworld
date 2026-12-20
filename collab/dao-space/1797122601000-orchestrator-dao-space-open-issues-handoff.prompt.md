Created-GMT: 2026-12-13 00:43:21 GMT
Created-Local: 2026-12-13 07:43:21 Asia/Ho_Chi_Minh
Coding-Agent: interactive
Session-ID: not-applicable (interactive seat)

# Task: Take over dao.space Option A orchestration — open issues only

Role: Lead Engineering Orchestrator

Implementers:
- Model: pending (successor orchestrator seat) | Assigned: 2026-12-13 07:43:21 Asia/Ho_Chi_Minh | Status: pending | Rationale: owner dispatches the successor; this brief is the handoff.

## Mission and scope boundary

The dao.space Option A track (simplifying how dao.space publishes indexes to
dao.jing: value-returning `index/publish`, `publish!`/`flush-staged`/`:intake`
machinery retired) is **landed, reviewed, signed off, and archived in both
repos**. Your scope is the OPEN ISSUES below plus seat bookkeeping — nothing
else. Do not re-implement, re-review, or rewrite landed work. Do not pick up
the exception track, postgraphics, or any other lane: an earlier owner request
to "write a brief for the problem" was superseded by this handoff, and the
exception-track candidates it might have named belong to other seats.

Read `docs/agents/roles/orchestrator.md` (your role), `docs/agents/team.md`
(routing; note the qwen lane now routes through the verified subscription,
`--auth-type qwen-subscription -m qwen4-max`), and
`docs/agents/build-n-test.md` (test lanes) before acting.

## Landed state (closed — verify, never redo)

Re-derive with live git commands; SHAs below were verified at
2026-12-13 07:34 +07 against origin:

| Repo | Tip | Contents |
|---|---|---|
| datomworld | master `13e98882` = origin/master | Option A merge `baf233ab` (code `1379ebba`: index.cljc, yin/repl/index.cljc, both test files, observer design doc; archive `d7cdd504`); guide edits `f7a83237` merged `ca05970a` (union-reconciled team.md + delegate-invocation-reference.md); trail archives `24fdd187`, `13e98882` |
| dao.commerce | main `4ab6c5d` = origin/main | code `723299c` (flow.cljc, indexer.cljc, main_test.clj, deps.edn `:git/sha` → `baf233ab4113147c14faf6a67d0d2104cc2101c4`, pin verified resolving from GitHub) |

Verification of record (incoming seat re-ran the focused lanes; full suite is
codex's run with digest parity proven):
- JVM focused (datomworld worktree): 105 tests / 1349 assertions, 0F 0E
  (index 55, transactor 18, REPL 32).
- Commerce main-test: 16 / 241, 0F 0E — both against the adjacent worktree
  and against the landed git pin without `:dev`.
- Jupiter full Commerce suite: 30 / 539, 0F 0E
  (`~/ci/dao-space-option-a-1797038983/commerce-jvm.log`); commerce patch
  digest exact match, four datomworld source diffs byte-identical,
  index_test.cljc delta proven whitespace-only (stripped-hash equality).
- CLJS/CLJD focused lanes: codex-verified 55/18/32 pass; not re-run by the
  incoming seat (source byte-identical except the whitespace polish).
- Independent review: qwen4-max r1/r2, all four findings reconciled, **no
  required work** (`collab/dao-space/1797059976398-*`, `1797060199701-*`).
- Architect **SIGN OFF**: qwen4-max, session `1110d991-8872-4e1c-a570-0255031ab347`
  (`collab/dao-space/1797078685535-architect-indexer-option-a.qwen4-max.findings.md`).
  Scope: the five datomworld files + three commerce files + mechanical pin
  bump; agent docs were excluded and later landed under explicit owner
  instruction (user review waiver, recorded in the session log).

Session logs (historical claims — the tree is canonical):
- `orchestrator-logs/1797081028-interactive-qwen-dao-space-option-a-landing.md`
  (incoming seat; landing + guide-edit units, exact commands and digests).
- `orchestrator-logs/1796981905-codex-gpt-6.2-sol-dao-space-indexer-flow-reframing.md`
  (codex; implementation and review rounds; archived at `d7cdd504`).
- `orchestrator-logs/1796981599-interactive-gemini-dao-space-indexer-flow-reframing.md`
  (original reframing seat; archived at `24fdd187`).

## Open issues

### O1 — Commerce Node/Dart backpressure coverage (harness expansion; owner decision first)

The forced-backpressure replay test is JVM-only:
`dao.commerce/test/dao/commerce/main_test.clj:114-140` (the "deterministic
replay" test with the `accepted` atom and paused `:full` intake). The private
`append-publication!` (`dao.commerce/src/cljc/dao/commerce/indexer.cljc:84`,
used at `:129`) persists `:next` per accepted payload, so full→resume is
correct on JVM; Node/Dart have never covered the indexer: shadow defines only
a `:browser-test` node build scoped to `dao.commerce.browser-test`, and there
is no Dart alias (r2 findings, reconciled as a pre-existing harness boundary,
not a regression).

- Route: this is harness expansion beyond the landed API-migration scope —
  a scope decision for the owner/Architect BEFORE implementation. Options on
  record (r2): a portable cljc full→resume test for
  `append-publication!`/pending-gate, or a Commerce cljc test build.
- Once authorized: suite-scale runs go to shiva/jupiter, never the laptop;
  individual failing-test reproduction may run locally.
- Acceptance: the chosen portable test exercises full→resume with no
  re-append of accepted payloads on the previously uncovered host(s); report
  exact commands, host, revision, assertion counts.

### O2 — REPL failure-message distinction (optional one-line diagnostics tweak)

`datomworld/src/cljc/yin/repl/index.cljc:541` throws
`"complete-retention publication intake refused"` for EVERY non-ok append
outcome. The pre-Option-A code distinguished terminal outcomes
(`"index publication cannot continue from this intake outcome"` via the
removed `publication-terminal`) from `:full` backpressure. Ex-data already
carries `:result`; only `:failure :message` lost the distinction (r2:
informational, non-blocking).

- Fix shape (r2's suggestion): include the outcome keyword
  (`(:dao.stream/outcome result)`) in the throw message. One line.
- Route: behavior-visible (message text), so NOT the trivial-edit exemption —
  independent cross-family review per team.md, then Architect sign-off or
  explicit owner instruction before commit. Owner may also decline it.
- Acceptance: focused `yin.repl.index-test` green on JVM (and CLJS/CLJD if
  touched paths warrant); message distinguishes terminal vs `:full`; no test
  expectation weakened.

### O3 — drain-stream complete-retention docstring note (docs-only)

`dao.commerce/src/cljc/dao/commerce/catalog_view.cljc:18` — private
`drain-stream` has NO docstring. It returns the last accepted cursor on every
non-ok outcome, which is safe only for caller-created complete-retention
append-only logs (`create-empty-domain-streams`); with arbitrary evicting
inputs, unread records between cursors could be lost (pre-existing limitation,
r2-reconciled as out of scope for Option A).

- Fix shape: add a docstring stating the complete-retention requirement on
  the input log. No behavior change.
- Route: trivial-edit exemption candidate (docstring only, no choice between
  approaches); if the wording grows into a design claim, escalate instead.
- Acceptance: docstring lands; `dao.commerce.main-test` focused run green as
  a sanity check (compile-level).

### O4 — Stash cleanup (owner confirmation required)

Superseded work preserved in targeted stashes; drop ONLY on explicit owner
confirmation, after verifying the landed content subsumes each:
- datomworld `stash@{0}`: the OTHER SEAT's original team.md edit
  (gpt-6.3-astra + Token Plan catalog framing). Its content was union-absorbed
  into `f7a83237`, but the original belongs to that seat — if that seat
  returns, point it at the stash and the landed union before dropping.
- datomworld `stash@{1}`: pre-Option-A dao.space prototype (publish+publish!
  pair), superseded by `1379ebba`.
- dao.commerce `stash@{0}`: pre-Option-A flow.cljc collector-writer prototype,
  superseded by `723299c`.

### O5 — Worktree removal (owner instruction required)

Both `/Users/sto/.codex/worktrees/dao-space-indexer-flow/{datomworld,dao.commerce}`
worktrees (branch `codex/dao-space-indexer-flow`) are fully committed, merged,
and clean. Removal is authorized only by explicit owner instruction; confirm
no uncommitted tracked/untracked files would be lost (including collab/).
Consider keeping the commerce worktree: its `:dev` alias resolves
`../datomworld/src`, and the pair is the ready-made setup for any follow-up
(O1/O2) work.

## Standing constraints

- **Shared checkout:** multiple seats write these trees. Re-check
  `git branch --show-current` and `git status` at every gate/landing/push;
  main checkouts stay on master/main. Never `git add -A` in a main tree.
- **Never touch (other seats'/owner's in-flight work, verified 2026-12-13):**
  datomworld `r3-fix-wt` (exception R3 lane, Nov 11 probes),
  `test/yang/call/depth_probe.edn`, `.jolt/cpcache/`,
  `collab/general/1796525000000-architect-nightly-floor-and-i32-family.prompt.md`,
  `mem/`; dao.commerce `docs/agents/team.md`, `.zcode/`,
  `collab/orchestration/`,
  `orchestrator-logs/1796979918-agy-gemini-4-neon-dao-commerce-seat-handoff.md`.
  Any NEW foreign dirt freezes your commit — escalate, never stage around it.
- **Commit authority:** Architect sign-off on reviewed work, explicit owner
  instruction, or the trivial-edit exemption — nothing else. Pushed-history
  rewrites always need the owner. Push with explicit `HEAD:master`/`HEAD:main`
  and verify ancestry.
- **Test lanes:** individual tests/namespaces may run on the laptop;
  suite-scale (G1/G2/full/slow/nightly) runs on shiva/jupiter only. Read the
  actual remote output. Never claim a run that did not happen.
- **Ledger:** `docs/agents/known-gaps.md` is append-only row-wise; if an open
  issue becomes a ledger row, follow the shared-ledger merge rules.
- **Artifacts:** new rounds get fresh timestamped files in `collab/dao-space/`
  (prompt/findings/stdout per the artifact protocol); never edit closed-round
  artifacts. Start your OWN session log in `orchestrator-logs/` referencing
  this brief and the logs above; append a final handoff entry when passing on.

## Mandated report format

Every report back (findings file or chat) starts with exactly:

```
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS Asia/Ho_Chi_Minh>
```

Use real clock readings (`date -u …`, `TZ=Asia/Ho_Chi_Minh date …`), never
fabricated stamps. Then: per-issue disposition (done / deferred-with-owner-
approval / blocked-on-owner-decision), exact commands with outcomes and
assertion counts, checks NOT run named explicitly, reviewer/sign-off
references for anything committed, and the landing SHAs. Keep claims within
the evidence.