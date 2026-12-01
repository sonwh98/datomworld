Created-GMT: 2026-12-01 04:36:07 GMT
Created-Local: 2026-12-01 11:36:07 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)

# Task: Revise docs/design/yang.scheme.md per orchestrator brief (8 fix items)

Role: Compiler Engineer (design-doc revision; docs-only)

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-01 11:36:07 +07 | Status: active | Rationale: Subtle Scheme semantics + spec/template fidelity on a docs-only revision; codex is the designated implementation lane

Repository: `/Users/sto/workspace/datomworld` (absolute paths below — use them as given).

Revise **`/Users/sto/workspace/datomworld/docs/design/yang.scheme.md`** ONLY. This is a
docs-only task: **do not edit any file under `src/`** or any other doc. The target file
is currently untracked; edit it in place with your file tools.

Read first:
- `/Users/sto/workspace/datomworld/docs/design/yang.scheme.md` (target; apply the fixes below)
- `/Users/sto/workspace/datomworld/src/cljc/yang/rt/effect.cljc` (ground truth for yrt.effect:
  note `yrt.effect/_dispatch` jumps to `outer-k` OUTSIDE `yrt.effect/handle` before invoking
  the handler and guards resumption with a one-shot `pending?` cell; `yrt.effect/raise` runs
  `:finally` thunks immediately; these defects motivate items 1 and 2)
- `/Users/sto/workspace/datomworld/src/cljc/yang/clojure/prelude.cljc` (ground truth for
  `clj/dsg__run-body` — per-call `yrt.effect/call-ec` + `try-value`, i.e. 2x `%capture` + 2x
  `cell/new` per tail call — and `clj/invoke-known`; motivates item 3)
- `/Users/sto/workspace/datomworld/docs/design/yang.preludes.md` (three-tier hybrid prelude
  contract, Layer-2a/2b boundary, D10 default-profile decision)

Apply ALL EIGHT fix items. Keep the document's existing voice, section numbering, and
front-matter style; update the Status line to reflect the revision date (2026-12-01) while
still claiming no implementation. Where a fix supersedes an existing sentence, rewrite that
sentence — do not leave contradicting text behind.

**1. §7.3 — exceptions must NOT go through `yrt.effect/perform`:**
- Replace the current `perform :scm/exception` modeling (verified broken: `_dispatch`
  resumes via `outer-k` outside `handle`, so the handler does not run in the dynamic extent
  of `raise`, intermediate `parameterize` bindings are not visible per R7RS §6.11,
  `dynamic-wind` `after` thunks would already have run, and the one-shot `pending?` cell
  crashes under multi-shot `call/cc`).
- Model Scheme exception handlers as a **persistent handler stack in `scm.rt`** (a new
  task-local cell, e.g. `scm.rt/handlers`), captured/restored by `call/cc` and
  `dynamic-wind` alongside `scm.rt/wind` and `scm.rt/params`.
- `raise-continuable` pops the top handler, invokes it **directly in the current dynamic
  extent**; if the handler returns with value(s) (preserving `:values`), restore the
  handler and return the value(s) to the `raise-continuable` call site.
- `raise` does the same, and raises a secondary non-continuable error if the handler
  returns.
- `guard` still lowers via `call/cc` + `with-exception-handler` but over this stack.
- Reserve `yrt.effect/perform` strictly for Tier-1 cold policy traps (`:math/*`, `:int/*`).

**2. §7.1–§7.2 — decouple `call/cc`/`dynamic-wind` from `yrt.effect` `:finally` frames:**
- DELETE the §7.2 parenthetical note coordinating `dynamic-wind` with `yrt.effect`
  `:finally` frames (`yrt.effect/raise` unwinds `:finally` frames immediately → premature
  or double `after` execution / missed cleanup under `call/cc`). Keep `dynamic-wind`
  exclusively on `scm.rt/wind`; translate uncaught exceptions only at the top-level
  `scm/run-unit` / `yang.call` boundary (which must run remaining `after` thunks).
- §7.1: `call/cc` snapshots and restores `scm.rt/ctx` (the `yrt.effect` handler stack used
  by policy traps) alongside `scm.rt/wind`, `scm.rt/params`, AND the new Scheme
  exception-handler stack from item 1.
- Specify that `call/cc` continuation procedures accept **arbitrary arity** (`0`, `1`, or
  N args): a single argument passes directly; 0 or ≥2 arguments are wrapped in the
  `:values` carrier.

**3. §6.1 — higher-order TCO across Scheme procedures:**
- Do NOT copy `clj/dsg__run-body`'s per-call `call-ec` + `try-value` (2x `%capture` + 2x
  `cell/new`) for Scheme→Scheme calls; higher-order and cross-library tail calls are the
  hot path in SRFI-1, miniKanren, and CPS.
- Specify: every authentic `scm` procedure cell carries an internal direct-call entry
  (`:scm/direct-entry`) alongside `:yang.call/entry`. In `scm/invoke-callable`,
  fast-path authentic `scm` procedures directly with `:tail? true` (zero `%capture`
  overhead); fall back to the `yang.call` + `call-ec` bridge only for non-Scheme foreign
  callables.

**4. §4.2 & §5.2 — two-pass partial expansion & Flatt scope-set hygiene:**
- Two-pass partial expansion for library bodies and internal `lambda` bodies: expand head
  forms just enough to uncover `begin`, `define`, `define-values`, `define-record-type`,
  `define-syntax`, and R7RS **splicing** `let-syntax`/`letrec-syntax`; register all
  bindings and transformers in scope before expanding deferred RHS/body expressions
  (giving internal `define`s `letrec*` semantics and allowing forward references).
- Add Flatt **use-site scopes** (for macros expanding into binding forms), `(... <template>)`
  ellipsis escaping, `(syntax-error <msg> <arg> ...)` in `(scheme base)`, self-evaluating
  vector literals `#(...)` (R7RS §6.8 — update the §3 reader table accordingly), and
  library-init hoisting + immutability for `quote`d compound literals (refusing
  `set-car!`/`vector-set!`/`string-set!` on constants in `r7rs-v1`).

**5. §4.3 — exported mutable bindings ABI:**
- Record `:access :value` vs `:access :cell` per export in `:yang.scheme/syntax-interface`
  so importing libraries know when to emit `(cell/get target/x)`.
- Note that `compile-program` runs the same `mutated-vars` + `letrec*` analysis over
  top-level program definitions.

**6. §3 & §10 — numeric tower & reader precision:**
- Exact-vs-inexact `=` converts a finite IEEE-754 float64 to its exact dyadic rational
  (`m * 2^e`) and compares in exact arithmetic; NEVER convert exact bignums to float64 —
  `(= 9007199254740993 9007199254740992.0)` must be `#f`.
- `(= 0.0 -0.0)` → `#t`; `(eqv? 0.0 -0.0)` → `#f`; `(= +nan.0 +nan.0)` → `#f`.
- Order-independent radix/exactness prefixes (`#e#x10` and `#x#e10`); exact decimal and
  scientific parsing (`#e0.1` → `1/10`, `#e1e-2` → `1/100`) without passing through host
  float64.

**7. §6.2, §6.4, §8, §9 — remaining precision fixes:**
- §6.2: add a lightweight **Fixing Letrec** (Waddell/Sarkar/Dybvig) static classification
  pass separating pure `lambda` initializers from complex expressions, avoiding
  `:scm/uninit` checks on recursive function calls.
- §6.4: use a private per-task generative sentinel cell `(cell/new :scm/values-tag)`
  allocated in `scm/init!` so user maps cannot forge `:values` carriers; specify that
  non-final `begin` expressions accept 0 or N values while single-value contexts
  handle/reject leaked carriers deterministically.
- §8 (`r7rs-v1`): mutable strings are cells holding vectors of Unicode code points
  (avoiding UTF-16 surrogate indexing bugs on JVM/Node/Dart); document the explicit
  `scm/eq?` value-vs-identity partition (symbols, booleans, chars, `:scm/nil` compared by
  value; mutable cells, procedures, records, parameters compared by identity).
- §8 (`clojure-core-v1`): map `'()` strictly to Clojure's truthy empty list `()`, NOT
  `nil` (so `(if '() ...)` is truthy in both profiles while interop `nil` stays falsy).
  Update the §8 table's empty-list row accordingly.
- §9: note SRFI-45 iterative constant-space `delay-force` in `(scheme lazy)` and all three
  `(scheme write)` writers (`write`, `write-shared`, `write-simple`).

**8. §12 & §13:**
- Add concrete gate assertions to S1–S4: splicing `let-syntax` + macro-generated `define`;
  100k higher-order CPS tail calls without `%capture`; multi-shot `call/cc` inside
  `with-exception-handler`/`raise-continuable`; `parameterize` visibility inside exception
  handlers and non-premature `dynamic-wind` `after`; `(= 9007199254740993
  9007199254740992.0)` → `#f` and `#e0.1` → `1/10`; multi-value `call/cc` with
  `call-with-values`.
- §13: record recommended options on D1–D5 (flag D1 as still requiring owner
  confirmation unless an owner ruling already exists — treat it as NOT ruled); update the
  Risk Register, removing or annotating any risk now closed by these design fixes (e.g.
  the `guard` re-raise dynamic-extent risk is addressed by the new handler-stack design —
  mark the mitigation as the §7.3 redesign).

Final deliverable: the revised `/Users/sto/workspace/datomworld/docs/design/yang.scheme.md`.
Run `git diff --stat -- docs/design/yang.scheme.md` (it will be empty — file is untracked)
and instead report a per-item summary in your final message confirming where in the doc
each of the 8 items landed (section + subsection). Do not run builds or tests; this is a
design document revision.
