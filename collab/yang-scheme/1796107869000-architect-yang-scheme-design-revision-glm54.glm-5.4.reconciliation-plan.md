# Architect review — docs/design/yang.scheme.md (2026-12-01) — NO-SIGN-OFF, reconciliation plan

## Context

Lead System Architect read-only review of `docs/design/yang.scheme.md` (398 lines, untracked) as the
commit sign-off gate. Every load-bearing claim was checked against ground truth: `src/cljc/yang/rt/effect.cljc`,
`src/cljc/yang/clojure/prelude.cljc`, `docs/design/yang.preludes.md`, `src/cljc/yin/vm/docs/{state,ast}.md`,
`src/cljc/yang/core/prelude_admission.cljc`, `src/cljc/dao/jing/cbor.cljc`, `src/jolt/README.md`.
The deepseek-v4-pro findings/confirm were read as claims and independently re-verified (all four closed).

Verdict: architecture is sound (stream-composed reader→expand→lower→publish, Layer-2b `scm` owning
Scheme control, snapshot/restore over a verified multi-shot `%capture`), but one architectural omission
violates a non-negotiable invariant and two contract holes leave stated claims unverifiable. Not commit-ready
as it stands. Fixes are bounded text edits + gate lines in one file.

## Blocking (must land before commit)

### P1 — §7.1/§6.1 (lines 243-259, 203-205): continuation transfers crossing a foreign `yang.call` entry corrupt the foreign runtime's `yrt.effect` record
- Evidence: every `clj/make-callable` body runs under `yrt.effect/try-value` (`prelude.cljc:105`, `95-104`),
  pushing a `:handler` frame only `restore!` removes. `scm` `call/cc` is a raw `%capture` transfer restoring
  only `scm.rt/{wind,params,handlers,ctx}`. `(call/cc (lambda (k) (clojure-core/map (lambda (x) (k x)) coll)))`
  — a plain single-shot escape — leaves a stale frame; the next Clojure `throw` unwinds into an abandoned `try`.
  Violates `yang.preludes.md` §2.2.1 (no corrupting another language's stack). Not in D1–D5 or §13.2.
- Edit §7.1: add a confinement rule. The `yang.call` entry into `scm` installs a `:scm/foreign-entry`
  wind frame (with `:id`). Invoking `k` whose capture stack's innermost foreign-entry `:id` ≠ the current one
  either (a) fails closed `:scm/continuation-crosses-foreign-entry`, or (b) is translated at the entry boundary
  into a protocol transfer through the caller's `:yang.call/raise` exit so the foreign handler path runs its own
  `restore!`. Pick one; (a) is the conservative default.
- Edit §13.2: add risk row. Edit S3 gate: "a Scheme continuation invoked inside a Clojure higher-order
  function leaves `clj.rt/ctx` frame-identical; a subsequent Clojure `throw` reaches its own handler."

### P2 — §8 (line 290) / §9: `clojure-core-v1` control row leaves `raise-continuable` unmappable
- Evidence: `yrt.effect/raise` delivers via the frame's captured `r` (`effect.cljc:36-49`) — abortive;
  `try-orelse` handler runs post-`restore!` (line 63). `raise-continuable` must return to the raise site in the
  raise-site extent. `(scheme base)` is one library; its control forms must be profile-dispatched.
- Edit §8 table: `raise-continuable`/returning handlers → `:refused` (`:control/raise-continuable`);
  `guard`→`try-orelse`, `dynamic-wind`→`try-finally`, `parameterize`→swap+`try-finally` (single pass);
  add capability keys `:control/call-cc :full|:escape-only`, `:mutation/pairs|vectors|strings :cell|:refused`.
- Edit S5 gate: refusal fixture for `raise-continuable` under `clojure-core-v1`.

### P2 — §5.1-5.3 / §9 (lines 160-167, 189, 307): `(scheme base)` bootstrap source unspecified; §5.3.3 "zero host compiler state" hangs on it
- Evidence: §6 core calculus excludes `let`, `let*`, `cond`, `case`, `and`, `or`, `when`, `unless`, `do`,
  `let-values`, `let*-values`, `quasiquote`, `delay` — all must be `syntax-rules` in `(scheme base)`'s
  `:yang.scheme/syntax-interface`. §9 names `(scheme cxr)`/`(scheme r5rs)` as self-compiled, silent on base.
- Edit §5.2: `(scheme base)` is compiled by `yang.scheme` from a pinned R7RS source bundle; its syntax interface
  ships in the frontend closure. Expander built-ins = primitive-syntax list (`define-syntax`, `let-syntax`,
  `letrec-syntax`, `syntax-rules`, `cond-expand`, `include`/`include-ci`, `syntax-error`, `_`, `...`, `=>`, `else`)
  + §6 core — nothing else.
- Edit S1 gate: "no hard-coded derived-form transformer in `expand.cljc` (grep gate)".

## Non-blocking (ride along; precision/editorial)

- P3 §5.3.4/§9 (190, 310): `:modules/dynamic-eval` is a *descriptor capability* (implemented `:modules/*`
  convention, python/ts `contract.cljc`+`lower.cljc`, preludes §6.4.5 → lowering-time refusal). Drop the
  separate "runtime gate" wording; enabling obliges the composition to bind the intake interpreter. Add
  "introduce capability key, default `:refused`" to S5 deliverables.
- P3 §2.5 (69): `scm.rt/globals` named once, never defined — state its role or drop.
- P3 §1.2 (53) vs §9/D3: "Zero VM or schema changes" beside `yin.vm.float` export additions + new syntax-interface
  schema. Reword: no opcode/tag/revision; extends `yin.vm.float` (preludes §4.1 class); one new companion
  artifact schema. Note host modules are name-admitted → no profile re-pin.
- P3 §6.1 (203): "`:tail? true`" conflates static tail marking (`yang.tails/remark-tails`, `tails.cljc:12-33`)
  with a runtime argument. Reword.
- P3 §3 (83)/S0: `#!fold-case` is R6RS/R7RS-large, not R7RS-small — label superset, drop "identically".
- P3 §13.1 D2: `dao.jing.cbor/ratio` keeps rational kind at denominator 1 (`cbor.cljc:290-296`) → `scm` must
  demote `(/ 4 2)` → integer `2` explicitly; use `ratio-numerator`/`ratio-denominator`, never host type checks.
  Add to S2.
- P3 §11.1: state why `scm` owns doors instead of delegating to `clj` (preludes §7.4): `clj`'s bridge is bound to
  the `clj.rt/ctx` domain + `:yin.k/ok` protocol (`prelude.cljc:82-85, 155-171`); `clj.scm` delegates, zero doors.
- P3 §9/ADR-0004: multi-shot `call/cc` re-executes extents → re-deposits external effects; ADR-0004 requires
  compensation stories for non-idempotent surfaces. One sentence + S5 re-entry fixture.
- P3 S0: no injectivity gate for library-name → `scm.lib.*` encoding (`(a.b)` vs `(a b)`); add fixture.
- P3 §11.2: add Jolt host conventions (`src/jolt/README.md`: `#?(:cljd … :jolt …)` arm order, narrow `.jolt`
  whole-file overrides only, `.jolt` not kondo-linted) that the S0 "byte-identical … Jolt" gate relies on.
- P3 S3: add wrong-number-of-values-in-single-value-context assertion (§6.4 claim ungated).

## Verification (re-review scope is narrow)

1. Re-read the three edited sections + S1/S3/S5 gate rows; confirm P1 rule stated with mechanism chosen.
2. Confirm no new contradiction: P1 rule vs §6.1 "zero `%capture` per Scheme→Scheme call" (foreign-entry frame
   is pushed only at `yang.call` entries, not Scheme→Scheme — must stay true); vs §7.2 LCA (marker frames have
   no thunks).
3. Confirm §8 capability keys validate through `yang.core.semantics/validate-descriptor` shape (preludes §6.3).
