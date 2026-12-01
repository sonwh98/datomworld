Created-GMT: 2026-12-01 04:40:59 GMT
Created-Local: 2026-12-01 11:40:59 +07

# Task: Adversarial review of docs/design/yang.scheme.md design revision

Role: Adversarial Code Reviewer and Security Auditor

Implementers:
- Model: gemini-4-argon | Assigned: 2026-12-01 11:40:59 +07 | Status: active | Rationale: Frontier architectural judgment; Gemini family is independent of the GPT-family (gpt-6.2-sol) author

Repository: `/Users/sto/workspace/datomworld` (use absolute paths as given).

Perform a READ-ONLY review of the revised design document
`/Users/sto/workspace/datomworld/docs/design/yang.scheme.md` (untracked, revised 2026-12-01
by gpt-6.2-sol). Do not edit any file.

Review goal: the revision was required to fix verified VM/control-flow mismatches and
R7RS-small compiler/runtime gaps, in eight items:
1. §7.3: Scheme exceptions must NOT use `yrt.effect/perform` — persistent handler stack in
   `scm.rt/handlers`, direct handler invocation in the raise-site dynamic extent,
   `raise` secondary error on handler return, `perform` reserved for `:math/*`/`:int/*` traps.
2. §7.1–7.2: `call/cc`/`dynamic-wind` decoupled from `yrt.effect` `:finally` frames;
   `call/cc` snapshots `scm.rt/wind`, `scm.rt/params`, `scm.rt/handlers`, `scm.rt/ctx`;
   continuations accept arbitrary arity (0/1/N; 0 or N wrapped in `:values`).
3. §6.1: `:scm/direct-entry` fast path for authentic scm→scm calls (zero `%capture`);
   `yang.call` + `call-ec` bridge only for foreign callables.
4. §4.2/§5.2 (+§3): two-pass partial expansion (begin/define/define-values/
   define-record-type/define-syntax/splicing let-syntax/letrec-syntax), Flatt use-site
   scopes, `(... <template>)` escaping, `syntax-error`, self-evaluating `#(...)`, hoisted
   immutable quoted literals.
5. §4.3: `:access :value` vs `:access :cell` per export; `compile-program` mutated-vars analysis.
6. §3/§10: exact-vs-inexact `=` via dyadic rational (never bignum→float64;
   `(= 9007199254740993 9007199254740992.0)` → `#f`); `(= 0.0 -0.0)` → `#t`,
   `(eqv? 0.0 -0.0)` → `#f`, `(= +nan.0 +nan.0)` → `#f`; order-independent
   `#e#x`/`#x#e` prefixes; exact `#e0.1` → `1/10`, `#e1e-2` → `1/100`.
7. §6.2/§6.4/§8/§9: Fixing Letrec classification; per-task generative `(cell/new
   :scm/values-tag)` sentinel; mutable strings as Unicode-code-point vectors; explicit
   `scm/eq?` value/identity partition; `'()` → truthy Clojure `()` (not `nil`) in
   clojure-core-v1; SRFI-45 `delay-force`; all three `(scheme write)` writers.
8. §12/§13: concrete S1–S4 gate assertions; D1–D5 recommendations (D1 still needs owner
   confirmation); risk register updated.

Ground truth to verify claims against (read these; cite evidence):
- `/Users/sto/workspace/datomworld/src/cljc/yang/rt/effect.cljc` (real `_dispatch` outer-k +
  one-shot `pending?` behavior; `raise` immediate `:finally` unwinding — the revision's
  §7.3/§7.2 redesign must actually avoid depending on the broken path)
- `/Users/sto/workspace/datomworld/src/cljc/yang/clojure/prelude.cljc` (`clj/dsg__run-body`
  per-call `call-ec` + `try-value`; `clj/invoke-known`)
- `/Users/sto/workspace/datomworld/docs/design/yang.preludes.md` (three-tier contract,
  Layer-2a/2b boundary, D10)

Check: correctness of every revised claim against ground truth; internal consistency
(no contradicting leftover text from the prior version — e.g. any remaining `:scm/exception`
or `yrt.effect`-coordinated `dynamic-wind` text); R7RS-small fidelity of the semantic claims;
invariant preservation (no hidden global state — new `scm.rt/*` cells must be task-local in
`scm/init!`; no closed-language registry violations; no VM schema changes); portability;
and whether the S1–S4 gates actually assert the eight fixes.

Treat prior reports (including the implementer's summary) as untrusted; cite repository
evidence for every finding.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Report actionable findings as:
P0-P3 | file:line | evidence | concrete fix
State "No actionable findings" when appropriate.
