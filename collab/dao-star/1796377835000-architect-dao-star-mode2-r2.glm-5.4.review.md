Command exited with code 0.

Command output:
[claude-code:unrecognized_model] {"model":"glm-5.4","query_source":"sdk"}
Completed-GMT: 2026-12-04, time not readable in this session (no clock or shell tool), so not stated
Completed-Local: 2026-12-04 (+07), time unknown

# Architecture re-review (r2): `dao.star.md` and `dao.star.mode2.md`

This was a static, read-only review: nothing was executed and no files were edited. `mode2.md` below means `docs/design/dao.star.mode2.md`.

All 18 numbered r1 findings and all 11 r1 P3 bullets are resolved, or resolved in substance. No P0 or P1 remains. Six new P2 findings came out of checking the revised text against the code it now relies on.

| Slice | r1 verdict | r2 verdict | Open |
|---|---|---|---|
| 0 | approved with changes | **APPROVED** | none |
| 1 | approved after changes | **APPROVED AFTER CHANGES** (targeted re-read of `mode2.md:23-25`) | N1 |
| 2 | not approved | **APPROVED AFTER CHANGES** (targeted re-read of `mode2.md:42,46,49,53,55`) | N1–N6, P3s |

"Approved after changes" means approval holds once the listed corrections are written in and those paragraphs are read once more.

## r1 findings

| Finding | Status | Where |
|---|---|---|
| S0-1 pump | Resolved | `mode2.md:7`, order asserted at `:17` |
| S0-2 same-token replay | Resolved | `:17` |
| S0-3 DOM harness | Resolved | Node shim at `:7`; real browser moved to Slice 2's gate at `:69` |
| S1-1 module fetch | Resolved | export fact carries modules `:21`; closure admitted `:23`; `dao.star.md:124`; test `:69` |
| S1-2 refused unobservable | Resolved | events correlated by request id `:27`; matches `src/cljc/dao/stream/remote.cljc:697-698` |
| S1-3 credential | Resolved in substance | `:23,25`; `dao.star.md:124,143`; residual N1 |
| S1-4 lease regime | Resolved | `:27` |
| S2-1 AST walker | Resolved by ruling | `:42`; residual N4, N5 |
| S2-2 lost fresh export | Resolved by ruling | `:53`; `dao.star.md:124`; residual N3 |
| S2-3 ledger disclosure | Resolved in principle | `:55`; residual N2 |
| S2-4 allow-list | Resolved by ruling | `:49`; `dao.star.md:143`; shares N1 |
| S2-5 cost model | Resolved | `:55`; P3 below |
| S2-6 remote holder path | Resolved | `:44,51` |
| S2-7 browser cannot serve | Resolved | `:49`; unverifiable clause dropped |
| S2-8 token vs custody chain | Resolved | `:21,46,49,51,65` |
| S2-9 completion wording | Resolved | `dao.star.md:134` matches UCF `:2580-2589` |
| S2-10 liveness | Resolved | `:67` |
| S2-11 input while unheld | Resolved | `:46`, both outcomes tested |
| r1 P3s (11) | Resolved | `:15,27,49,51,55,61,67,69`; `dao.star.md:3-9,132` |

## New findings

**N1 · P2 · `mode2.md:23,25,48-49`; `dao.star.md:124,143` — the credential cannot travel per operation, and rotation has no delivery path**
- Evidence:
  - `present` puts the credential on the local operation map only (`src/cljc/dao/stream/middleware.cljc:501-512`), and `dispatch` hands the inner handle only the argument (`:25-38`).
  - The reflection wires `[v]` and the wire request has no credential key (`src/cljc/dao/stream/remote.cljc:924-947,412-422`).
  - The mirror's `verify` context carries only the channel (`:234-235`).
  - A `next` has no value to carry a credential, and a request that is not exactly `{:jing/request r :jing/get A}` is dropped silently (`src/cljc/dao/jing/content.cljc:52-55,115-116`).
  - A browser that reconnects in the proof at `:69` therefore holds a rotated-out credential with no stated way to learn the next one.
- Correction: bind once per channel.
  - The browser presents the credential one time as the payload of an append on a lineage-binding entry; the gate may replace that argument before the inner handle sees it (`docs/design/dao.stream.middleware.md:77-78`).
  - Every gate then checks `:dao.stream.remote/channel` in `ctx` against the recorded binding, the pattern `channel-allow-list` already ships (`middleware.cljc:576-586`).
  - State that the rotated credential is returned once on the replacing channel.
  - If per-operation presentation is wanted, name the `dao.stream.remote` wire change and its test as Slice 1 work.

**N2 · P2 · `mode2.md:55` — an "inert marker preserving transaction identity and t alone" is a record the accepted fold refuses**
- Evidence:
  - The binding check folds every record (`src/cljc/yin/vm/ucf/holder/evidence.cljc:59-72`; `src/cljc/yin/vm/ucf/holder/driver.cljc:680-698,2004-2032`).
  - `fold-record*` demands a non-empty datom vector and entities in published attribute order (`src/cljc/yin/vm/ucf/ledger.cljc:718-750,235-255`).
  - Per kind it demands `:yin.k/value`, a non-nil `:yin.k/observed` and a map `:yin.k/source` (`:553-571,429-448`).
  - A marker that is not a grammatical record of its kind answers `:fold-defect`: the browser never gets evidence and never runs. That fails closed, but it does not work.
- Correction:
  - Replace only `:yin.k/value`, `:yin.k/observed` and `:yin.k/source` of foreign facts with a non-nil redaction value; keep every datom, entity id, attribute and `t`.
  - Classify foreign by custody occurrence, through the export facts' `:dao.star/custody-occurrence K`.
  - Add "the browser folds the redacted view with the unmodified `ledger/fold-record`" to the proof.

**N3 · P2 · `mode2.md:53` — the decline has no accepted carriage, and the deadline has no reader**
- Evidence:
  - The front's request set is closed (`src/cljc/yin/vm/ucf/authority/front.cljc:114-126`), and a holder sees only its inboxes and the ledger (`driver.cljc:143-146`).
  - Control ticks go to a log the holder does not read (`src/cljc/yin/vm/ucf/compose.cljc:919`).
  - A candidate already re-proposes once the occurrence's lease is gone (`driver.cljc:1952-1956`).
- Correction:
  - Define the decline in existing protocol: the browser proposes, is granted inside the window and releases without a report; the source ends its deferral when the ledger shows K's lease ended after a grant to another.
  - Otherwise name the new authority fact as a change to the accepted protocol and take it to the owner.
  - Express the deadline on `clock` at the offer acknowledgment, and state the sizing: fetch, lower, module fetch and proposal round trips plus the control ticks the front and judge add.

**N4 · P2 · `mode2.md:42` — two of the layout's five documented limits are recorded**
- Evidence:
  - Lift refuses `:installs` and `:free-env-value` (`src/cljc/yin/vm/semantic/layout.cljc:928-931`).
  - Lower refuses `:ambiguous-image`, `:installs`, `:free-env-value`, `:retained-ffi` and, for register only, `:continuation-registers` (`:1153-1202`).
  - The fragment is not widened (`docs/design/yin.vm.semantic.continuation.md:1134-1159`).
  - The register default therefore cannot receive a task whose parked state, wait or ready entry holds a primitive function (`:820-847`), and a program author cannot learn that from this document.
- Correction: record all five, mark which bind the source and which the receiver, and add each refusal to the nine-cell matrix.

**N5 · P2 · `mode2.md:69` (with `:42,59`) — the module-fetch leg cannot run on the default kernel**
- Evidence:
  - Link and install rows are outside the backends' fragment (`yin.vm.semantic.continuation.md:1152-1155,1175-1182`).
  - `kernel-task` carries no `:installs` into the kernel (`layout.cljc:1023-1051`).
  - "Fetch a missing pinned module and lower" in a gate that runs the cart on register is either unsatisfiable or drops the module.
- Correction: pin that leg to a semantic receiver, and state that a register or stack receiver refuses a module-requiring task before any attach.

**N6 · P2 · `mode2.md:46` — duties ordered between the fence and the offer have no place to run**
- Evidence:
  - The driver runs mint, prepare, fence and offer as sub-steps of `:exporting` (`driver.cljc:1088-1099`), and once the address exists the offer leaves on the next control step (`:2382-2388`).
  - `compose` steps every holder together (`compose.cljc:902-905`), and withholding control-step stops renewals, judge and fronts (`:923-943`).
- Correction: either add an optional journaled pre-offer seam to `driver/source` (and to `holder-config-keys`, `compose.cljc:673-674`), or reorder: offer, then fact and gate visibility, then notice, with the window sized to cover them.

**P3**
- **`mode2.md:55`, foreign intents.** A foreign `:yin.k/intent` is an unkeyed BLAKE3 over a derivable target (`ledger.cljc:154-165`), so a low-entropy foreign effect value can be confirmed by hashing guesses. Replace foreign intents with opaque values, or record the residual.
- **`mode2.md:55`, cost and precision.**
  - The driver still folds the whole history locally on every control and program step (`driver.cljc:2004-2032,2041,2246`).
  - "Confirmed remote read boundary" has no primitive: a relayed source `blocked` and the reflection's pending `blocked` are the same map (`remote.cljc:540-544,896-921`). Only an `ok` answer whose `more` ends in `blocked` confirms one.
  - A gesture costs a request plus a reply read across at least two control ticks, because fronts follow the judge (`compose.cljc:929-934`), not one round trip.
- **`mode2.md:46,49`, refusal paths.** State the outcome of a refused hand-off (`driver.cljc:1128-1144`: nothing armed, the machine keeps running) and of a hand-back whose task holds a non-server stream (refused at prepare or failed at encode, `src/cljc/yin/vm/ucf/holder/export.cljc:206-261,287-292`). Add the second to the proof.
- **`dao.star.md:100,114-118`, doc sync.** The parent still binds the custody subject to the public token, `{:yin.k/occurrence O}`. Name K there, and record the consequence of the S2-1 ruling: a lineage is exportable only when composed on a linearized kernel (`yin.vm.semantic.continuation.md:643-644`).
- **`mode2.md:42,49`, seam extent.** Name the full kernel operation set.
  - `export/enter`, `freeze` and `rehydrate-fenced` are written against semantic-machine fields (`export.cljc:111-139,315-334,435-472`).
  - `sr/run-fuel` is semantic-only (`driver.cljc:2161-2162`), so budget `:steps` needs a kernel fuel step.
  - Say whether writer and reader run unchanged on kernel machines.
- **`mode2.md:13,69`, notice reader.** Name the SSE reader that delivers `dao-star-handoff` in the real page: a second subscribe exchange, or Datastar's signal channel. `dao.star.md:115` rules out receiving it from Datastar.
- **`mode2.md:65`, lineage renewal.** Name the medium the lineage holder reads for "authorized holder activity", and say that lineage lapse refuses the remote holder's renewals.
- **`mode2.md:25`, decision medium.** State that it is the gate contract's capacity-one snapshot medium and that each published decision is the complete authorization index (`dao.stream.middleware.md:129-150`). The generic gate reads one value per operation (`middleware.cljc:463-479`), so "await gate visibility" is sound only under that contract.
- **Nits.**
  - "Before payload allocation" holds on Node and JVM only; the DOM host judges the whole message (`src/cljs/dao/stream/ws/browser.cljs:28-29`).
  - `lineage’s` at `dao.star.md:124` uses a curly apostrophe among straight ones.
  - Per-candidate server journals accumulate (`compose.cljc:289-319`) and need a retention rule.

## Properties that passed
- **Slice 0:** the pump is owned by the host adapter, the pass drains the tick first, and the running transition is retained across yields. There are no UCF imports.
- **Slice 1:** the `:yin.k/modules` pin map the gate authorizes against is real (`src/cljc/yin/vm/ucf/rows.cljc:1690-1706`), and the source's append outcome does reach the event writer by id.
- **Slice 2:**
  - The exit path carries successor bytes to the authority exactly as the accepted driver does (`driver.cljc:939-945,1191-1195`).
  - The source stays a candidate after a grant to another (`driver.cljc:1952-1956`), so recovery after a browser lapse needs no protocol change.
  - The non-durable browser journal is consistent with replaying from the checkpoint under recorded inputs.
  - The design leaves `ucf/rows/` untouched.

## Not verified
- `git diff --check` was not run; the r2 architect note says it passed.
- No test, build or browser was run.
- Whether the holder namespaces, the journal's memory backend and BLAKE3 load on the CLJS and Dart lanes was not exercised.

## Sign-off
- **Slice 0 — APPROVED.** Commit-ready as written.
- **Slice 1 — APPROVED AFTER CHANGES.** Sign-off waits on N1 in `mode2.md:23-25`.
- **Slice 2 — APPROVED AFTER CHANGES.** The four r1 P1s are closed by the 2026-12-04 rulings and the text recording them, and nothing remaining is architectural. Sign-off waits on N2–N6 and the return-trip half of N1. No full re-review is needed.
- **Slice 2 implementation scope.** I recommend that `custody.cljc`, the server remote-holder entry and the browser `driver/initial` assembly may start. The ledger reader, the deferral, the kernel matrix and the export ordering should wait for the corrected text.
