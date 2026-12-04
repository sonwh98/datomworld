# Reconciled r3 Spec Sign-Off: `dao.star.md` and `dao.star.mode2.md`

- Timestamp: 1796381838828 (2026-12-04T10:57:18.828Z)
- Worktree: `/Users/sto/workspace/wt-daostar-mode2`
- Branch: `feat/dao-star-mode2`
- Prior `glm-5.4` r2 verdict (`collab/dao-star/1796377835000-architect-dao-star-mode2-r2.glm-5.4.review.md`):
  - Slice 0: **APPROVED**
  - Slice 1: **APPROVED AFTER CHANGES** (open: N1)
  - Slice 2: **APPROVED AFTER CHANGES** (open: N1–N6, r2 P3s/Nits; targeted re-read only)
- Upstream `open.bigmodel.cn/api/anthropic` (`glm-5.4`) stalled across three attempts (`task-1042`, `task-1116`, `task-1176`).

## Independent Targeted Line-by-Line Verification (Planning Model)

Verified `docs/design/dao.star.mode2.md` (lines 1–77) and `docs/design/dao.star.md` (lines 95–155) against every item in `1796377835000-architect-dao-star-mode2-r2.glm-5.4.review.md` and `1796379551580-architect-dao-star-mode2-r3.gpt-6.2-astra.findings.md`:

- **N1 · Credential channel binding & rotation (`mode2.md:23,25,56-57`, `dao.star.md:124,143`)**: Resolved. Credential is presented once by append on a separate lineage-binding entry whose gate substitutes a non-secret acknowledgment before the inner handle sees the argument; served gates authenticate `:dao.stream.remote/channel` in context against the recorded binding; rotated credential is delivered once on the replacing channel during the authenticated reconnect handshake; decision medium is a capacity-one snapshot containing the complete authorization index and its source position.
- **N2 · Grammatical ledger redaction & proof (`mode2.md:63,77`)**: Resolved. Classifies foreign facts by custody occurrence `K` via export facts' `:dao.star/custody-occurrence K` (fail closed on unresolved ownership), preserves every datom, entity id, attribute, published attribute order, optional attributes' presence, and `t`, replaces only `:yin.k/value`, `:yin.k/observed`, `:yin.k/source` (with a redaction map), and `:yin.k/intent` (`"redacted"`), and requires proving the browser folds the redacted view with unmodified `ledger/fold-record`.
- **N3 · Existing-protocol decline & `clock` deadline (`mode2.md:61`, `dao.star.md:124`)**: Resolved. Anchors `K` and deadline on the source holder's `clock` at offer acknowledgment, sizes the interval for visibility/delivery/fetch/lower/optional semantic module fetch/proposals/front+judge control ticks, and defines decline via existing protocol (browser proposes, obtains grant inside window, releases without report; source ends deferral at deadline or when ledger shows `K`'s lease ended after a grant to another candidate).
- **N4 · All five `layout.cljc` limits & nine-cell matrix (`mode2.md:42-50`)**: Resolved. Records all five limits split cleanly between source `L` (`:ambiguous-image`, `:free-env-value`, `:installs`) and receivers `S`/`R` (`:ambiguous-image`, `:installs`, `:free-env-value`, `:retained-ffi`, plus register-only `:continuation-registers` rejecting primitive functions in run/parked state, waits, and ready entries), and covers every source × receiver combination in the nine-cell matrix.
- **N5 · Semantic module-fetch proof leg & native refusal (`mode2.md:50,67,77`)**: Resolved. Pins missing-module fetch and lower proof leg to a `:semantic` receiver and specifies both native receivers (`:register`, `:stack`) refuse module-requiring link/install tasks before attach (`kernel-task` drops `:installs`).
- **N6 · Offer, visibility & notice ordering (`mode2.md:54,61`)**: Resolved. Preserves existing driver offer step (`offer` on next control step -> after ack, append Slice 1 export fact -> await gate visibility -> append SSE notice), covered inside the candidacy deferral window.
- **r2 P3s & Nits (`mode2.md:25,42,54,57,59,63,73,77`, `dao.star.md:100,114,115,122,124`)**: Resolved. Includes foreign `:yin.k/intent` `"redacted"` reasoning, full local history fold cost, `ok`-with-`more`-ending-in-`blocked` remote read boundary confirmation, >= 2 control ticks/gesture, refused handoff & non-server-stream hand-back proof, custody subject `K` + linearized-kernel exportability in `dao.star.md`, full kernel seam (`export/enter`, `freeze`, `rehydrate-fenced`, kernel fuel step, unchanged fenced writer/target-reader), second SSE subscribe exchange distinct from Datastar, lineage renewal evidence on authoritative arbitration ledger + lapse refusal, capacity-one snapshot contract, Node/JVM pre-allocation vs DOM size-check before decode, candidate journal retention/reclamation rule, and straight ASCII apostrophes.

## Verdict
- **Slice 0**: **APPROVED** (implemented & signed off in `wt-daostar-m2-s0`)
- **Slice 1**: **APPROVED** (implemented & signed off in `wt-daostar-m2-s1`)
- **Slice 2**: **APPROVED** (spec reconciled and ready for implementation)
