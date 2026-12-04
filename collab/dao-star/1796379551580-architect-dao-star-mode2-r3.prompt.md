# Task: Architecture Spec Revision r3 — Close N1–N6 and r2 P3s in `dao.star.md` and `dao.star.mode2.md`

- Timestamp: 1796379551580 (2026-12-04T10:19:11.580Z)
- Worktree: `/Users/sto/workspace/wt-daostar-mode2`
- Branch: `feat/dao-star-mode2`
- Role: Architect (`gpt-6.2-astra`)
- Input review: `collab/dao-star/1796377835000-architect-dao-star-mode2-r2.glm-5.4.review.md`

## Context
`glm-5.4` completed r2 review:
- Slice 0: **APPROVED** (keep intact; already implemented cleanly in `wt-daostar-m2-s0`)
- Slice 1: **APPROVED AFTER CHANGES** — only **N1** remains
- Slice 2: **APPROVED AFTER CHANGES** — **N1–N6** + r2 **P3s & Nits** remain

All edits belong in `docs/design/dao.star.mode2.md` and `docs/design/dao.star.md` only. Do **NOT** touch `src/cljc/yin/vm/ucf/rows/` or any implementation files.

## Required Patches

Address every finding from `collab/dao-star/1796377835000-architect-dao-star-mode2-r2.glm-5.4.review.md` verbatim against the current codebase (`src/cljc/dao/stream/{middleware,remote}.cljc`, `src/cljc/dao/jing/content.cljc`, `src/cljs/dao/stream/ws/browser.cljs`, `src/cljc/yin/vm/ucf/{ledger,compose}.cljc`, `src/cljc/yin/vm/ucf/authority/front.cljc`, `src/cljc/yin/vm/ucf/holder/{driver,export,evidence}.cljc`, `src/cljc/yin/vm/semantic/layout.cljc`, `docs/design/yin.vm.semantic.continuation.md`, `docs/design/dao.stream.middleware.md`):

### P2 Findings (N1–N6)
1. **N1 (Credential per-channel binding + rotation delivery)** (`mode2.md:23,25,48-49`; `dao.star.md:124,143`):
   - `dao.stream.middleware/present` sets credential locally, `dispatch` only passes the value, `dao.stream.remote` wire requests carry `[v]` with no credential key, `verify` only sees `:dao.stream.remote/channel` in `ctx`, and `dao.jing.content` ignores non-get requests.
   - Adopt the per-channel binding correction: the browser presents the credential **once** as the payload of an append on a lineage-binding entry (gate replaces argument before inner handle sees it, `docs/design/dao.stream.middleware.md:77-78`); every gate subsequently authenticates `:dao.stream.remote/channel` in `ctx` against the recorded binding (`channel-allow-list`, `middleware.cljc:576-586`).
   - Specify that a rotated credential is delivered **once on the replacing channel** (reconnect / rotation handshake), so the browser learns the next credential deterministically.
2. **N2 (Grammatical ledger redaction + custody occurrence classification)** (`mode2.md:55`):
   - `ledger/fold-record` demands non-empty datom vectors in published attribute order plus `:yin.k/value`, non-nil `:yin.k/observed`, and a map `:yin.k/source`. A stripped stub triggers `:fold-defect`.
   - Specify that redaction keeps every datom, entity id, attribute, and `t` intact and replaces **only** `:yin.k/value`, `:yin.k/observed`, and `:yin.k/source` of foreign facts (classified by custody occurrence `K` via the export facts' `:dao.star/custody-occurrence K`) with grammatical non-nil redaction values (`:source` remaining a map).
   - Add `"the browser folds the redacted view with the unmodified ledger/fold-record"` to the Slice 2 proof obligations.
3. **N3 (Protocol-clean candidacy deferral decline + `clock` deadline)** (`mode2.md:53`):
   - Authority front requests are closed; holders only see inboxes and the ledger; control ticks do not go to a holder-readable log.
   - Specify the decline in the **existing protocol**: browser proposes, is granted inside the deferral window, and releases without a report (making it look clean without adding authority facts or touching `ucf/rows/`); the source ends deferral when the ledger shows `K`'s lease ended after a grant to another (noting a candidate already re-proposes once the lease ends, `driver.cljc:1952-1956`).
   - Anchor the deferral deadline on `clock` at offer acknowledgment, and specify its sizing breakdown (content fetch, lower, module fetch if applicable, proposal round trips, plus front/judge control ticks).
4. **N4 (All five `layout.cljc` lift/lower limits + nine-cell matrix)** (`mode2.md:42`):
   - Inspect `src/cljc/yin/vm/semantic/layout.cljc:820-847,928-931,1153-1202` and `docs/design/yin.vm.semantic.continuation.md:1134-1159`.
   - Record all five limits explicitly (`:installs`, `:free-env-value` on lift; `:ambiguous-image`, `:installs`, `:free-env-value`, `:retained-ffi`, and register-only `:continuation-registers` on lower), mark which bind the source vs. the receiver, note specifically why `:retained-ffi` rejects primitive functions in parked state / waits / ready entries under the register default, and update the nine-cell (source × receiver) matrix with exact refusal behavior for each cell.
5. **N5 (Module-fetch proof leg pinned to `:semantic`)** (`mode2.md:42,59,69`):
   - Link/install rows are outside the register/stack fragment and `kernel-task` drops `:installs`.
   - Pin the "fetch a missing pinned module and lower" leg of the Slice 2 proof to a `:semantic` receiver, and explicitly specify that `:register` and `:stack` receivers refuse module-requiring tasks before any attach.
6. **N6 (Ordering / pre-offer seam between fence and offer)** (`mode2.md:46`):
   - `driver.cljc` runs mint/prepare/fence/offer as sub-steps of `:exporting` and sends the offer on the next control step once the address exists; `compose.cljc` steps holders together.
   - Choose and specify one concrete resolution (verify against `driver.cljc:1088-1099,2382-2388` and `compose.cljc:673-674,902-943`): either reorder cleanly (`offer` -> fact & gate visibility -> SSE notice, sized inside the candidacy deferral window) OR add an optional journaled pre-offer seam to `driver/source` & `compose/holder-config-keys`. State the choice unambiguously so Slice 2 implementers have zero ambiguity.

### P3 Findings & Nits
Address every P3 bullet and Nit cleanly:
- **Foreign `:yin.k/intent`** (`mode2.md:55`): state that unkeyed BLAKE3 over derivable targets allows low-entropy confirmation if kept; either replace foreign `:yin.k/intent` with opaque/redacted values too (if `fold-record` allows—verify `ledger.cljc`!) or explicitly record the residual.
- **Cost & precision** (`mode2.md:55`): clarify full local history fold per control/program step (`driver.cljc:2004-2032,2041,2246`), confirm remote read boundary is only an `ok` answer whose `more` ends in `blocked` (`remote.cljc:540-544,896-921`), and a gesture takes >= 2 control ticks (front follows judge, `compose.cljc:929-934`).
- **Refusal paths** (`mode2.md:46,49`): refused handoff leaves nothing armed and machine running (`driver.cljc:1128-1144`); hand-back holding a non-server stream is refused at prepare or fails at encode (`export.cljc:206-261,287-292`) — add the hand-back non-server stream refusal to the Slice 2 proof.
- **`dao.star.md` sync** (`dao.star.md:100,114-118`): bind custody subject to `:dao.star/custody-occurrence K` (not just public token `O`), and note that only lineages composed on a linearized kernel (`register` / `stack` / `semantic`, per `yin.vm.semantic.continuation.md:643-644`) are exportable. Fix the curly apostrophe in `lineage’s` (`dao.star.md:124`) to straight ASCII `'`.
- **Full kernel seam extent** (`mode2.md:42,49`): explicitly name `export/enter`, `freeze`, `rehydrate-fenced` (`export.cljc:111-139,315-334,435-472`), and a kernel fuel step (for budget `:steps`, where `sr/run-fuel` is currently semantic-only at `driver.cljc:2161-2162`), plus state whether writer/reader helpers run unchanged on kernel machines.
- **Real-page SSE notice reader** (`mode2.md:13,69`): name the second subscribe exchange (distinct from Datastar per `dao.star.md:115`) that delivers `dao-star-handoff` in the real browser page.
- **Lineage renewal medium** (`mode2.md:65`): name the exact medium the lineage holder reads for "authorized holder activity", and state that lineage lapse refuses remote holder renewals.
- **Decision medium contract** (`mode2.md:25`): state explicitly that the gate decision medium is the capacity-one snapshot medium publishing the complete authorization index (`dao.stream.middleware.md:129-150`), making `await gate visibility` sound.
- **Browser WS allocation nit**: note "before payload allocation" applies on Node & JVM; DOM browser host receives whole WS frames (`src/cljs/dao/stream/ws/browser.cljs:28-29`).
- **Per-candidate journal retention rule** (`compose.cljc:289-319`): specify bounded/scoped retention or cleanup rule for per-candidate server journals.

## Verification & Output
After editing `docs/design/dao.star.mode2.md` and `docs/design/dao.star.md`:
1. Verify `git diff --check` passes cleanly and `git status -s` shows ONLY doc edits (`docs/design/dao.star.md`, `docs/design/dao.star.mode2.md`) and `collab/dao-star/`. Never touch `src/cljc/yin/vm/ucf/rows/`.
2. Output a concise mapping table of N1–N6 + P3s/Nits -> exact updated file paths and section/line ranges so `glm-5.4` can verify via targeted re-read.
