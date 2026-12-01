Created-GMT: 2026-12-01 04:32:52 GMT
Created-Local: 2026-12-01 11:32:52 +07
Coding-Agent: interactive
Session-ID: not-applicable (interactive seat)

# Task: Revise docs/design/yang.scheme.md to fix VM/control-flow mismatches and R7RS-small compiler/runtime gaps

Role: Lead Engineering Orchestrator

Implementers:
- Model: pending (assigned on pickup) | Assigned: 2026-12-01 11:32:52 +07 | Status: active | Rationale: Initial assignment for yang.scheme.md design revision

Coordinate the design revision of `docs/design/yang.scheme.md` in `/Users/sto/workspace/datomworld`.

Read first:
- `/Users/sto/workspace/datomworld/docs/design/yang.scheme.md` (target document to revise)
- `/Users/sto/workspace/datomworld/src/cljc/yang/rt/effect.cljc` (actual `yrt.effect` implementation — verify one-shot `pending?`, `outer-k` dispatch, and `:finally` unwinding on `raise`)
- `/Users/sto/workspace/datomworld/src/cljc/yang/clojure/prelude.cljc` (actual `clj/dsg__run-body` and `clj/invoke-known` TCO/callable patterns)
- `/Users/sto/workspace/datomworld/docs/design/yang.preludes.md` (three-tier hybrid prelude contract, Layer-2a/2b boundaries, D10)
- `docs/agents/routing-status.md` (current owner-relayed delegate availability and budget status)
- `docs/agents/delegate-invocation-reference.md` (session-ID mechanics, CLI flags, and recipes)

Every claim in this brief, in any prior orchestrator log, and in
routing-status.md is something the outgoing seat believed at handoff time, not
verified fact — re-derive tree state yourself from `git log`, `git status`, and
the real diff before acting on any of it, as required by the Work log section.

Scope & required fixes to `docs/design/yang.scheme.md` (docs-only; no source code edits):

1. **Fix §7.3 (`with-exception-handler`, `raise`, `raise-continuable`, `guard`) — remove `yrt.effect/perform` for Scheme exceptions:**
   - Verified defect: `yrt.effect/_dispatch` jumps to `outer-k` outside `yrt.effect/handle` before invoking the handler (violating R7RS §6.11, which requires handlers to run in the dynamic extent of `raise`/`raise-continuable` with intermediate `parameterize` bindings intact and `dynamic-wind` `after` thunks NOT yet run), and guards resumption with a one-shot `pending?` cell (crashing under multi-shot `call/cc`).
   - Fix: Model Scheme exception handlers as a persistent stack in `scm.rt` (or dynamic parameter) captured/restored by `call/cc` and `dynamic-wind`. `raise-continuable` pops the top handler, invokes it directly in the current dynamic extent, and if it returns (preserving `:values`), restores the handler and returns the value(s). `raise` does the same and raises a secondary non-continuable error if the handler returns. Reserve `yrt.effect/perform` strictly for Tier-1 cold policy traps (`:math/*`, `:int/*`).

2. **Fix §7.1–§7.2 (`call/cc` and `dynamic-wind`) — decouple from `yrt.effect` `:finally` frames and capture full task context:**
   - Remove the §7.2 note coordinating `dynamic-wind` with `yrt.effect` `:finally` frames (`yrt.effect/raise` unwinds `:finally` frames immediately, causing premature/double `after` execution or missed cleanup under `call/cc`). Keep `dynamic-wind` exclusively on `scm.rt/wind`; translate uncaught exceptions only at the top-level `scm/run-unit` / `yang.call` boundary.
   - Update §7.1 so `call/cc` snapshots and restores `scm.rt/ctx` (`yrt.effect` handler stack) alongside `scm.rt/wind`, `scm.rt/params`, and the exception-handler stack.
   - Specify that `call/cc` continuation procedures accept arbitrary arity (`0`, `1`, or `N` args), passing single values directly and wrapping `0` or `>= 2` values in the `:values` carrier.

3. **Fix §6.1 (Higher-order TCO across Scheme procedures):**
   - Do not copy `clj/dsg__run-body`'s per-call `yrt.effect/call-ec` + `try-value` (2x `%capture` + 2x `cell/new` per call) for Scheme-to-Scheme calls; higher-order and cross-library tail calls are the hot path in SRFI-1, miniKanren, and CPS.
   - Give every authentic `scm` procedure cell an internal direct-call entry (`:scm/direct-entry`) alongside `:yang.call/entry`. In `scm/invoke-callable`, fast-path authentic `scm` procedures directly with `:tail? true` (zero `%capture` overhead) and fall back to the `yang.call` + `call-ec` bridge only for non-Scheme foreign callables.

4. **Fix §4.2 and §5.2 (Two-pass partial expansion & Flatt scope-set hygiene):**
   - Specify two-pass partial expansion for library bodies and internal `lambda` bodies: expand head forms just enough to uncover `begin`, `define`, `define-values`, `define-record-type`, `define-syntax`, and R7RS splicing `let-syntax`/`letrec-syntax`; register all bindings and transformers in scope before expanding deferred RHS expressions and body expressions (giving internal `define`s `letrec*` semantics and allowing forward references).
   - Add Flatt **use-site scopes** (for macros expanding into binding forms), `(... <template>)` ellipsis escaping, `(syntax-error <msg> <arg> ...)` in `(scheme base)`, self-evaluating vector literals `#(...)` (R7RS §6.8), and library-init hoisting + immutability for `quote`d compound literals (refusing `set-car!`/`vector-set!`/`string-set!` on constants in `r7rs-v1`).

5. **Fix §4.3 (Exported mutable bindings ABI):**
   - Record `:access :value` vs `:access :cell` per export in `:yang.scheme/syntax-interface` so importing libraries know when to emit `(cell/get target/x)`.
   - Note that `compile-program` runs the same `mutated-vars` + `letrec*` analysis over top-level program definitions.

6. **Fix §3 and §10 (Numeric tower & reader precision):**
   - Specify exact-vs-inexact `=` by converting finite IEEE-754 `float64` to its exact dyadic rational (`m * 2^e`) and comparing in exact arithmetic — never convert exact bignums to `float64` (`(= 9007199254740993 9007199254740992.0)` must be `#f`).
   - Specify `(= 0.0 -0.0)` -> `#t`, `(eqv? 0.0 -0.0)` -> `#f`, and `(= +nan.0 +nan.0)` -> `#f`.
   - Specify order-independent radix/exactness prefixes (`#e#x10` and `#x#e10`) and exact decimal/scientific parsing (`#e0.1` -> `1/10`, `#e1e-2` -> `1/100`) without passing through host `float64`.

7. **Fix §6.2, §6.4, §8, and §9 (Remaining R7RS & profile precision fixes):**
   - §6.2: Add a lightweight *Fixing Letrec* (Waddell/Sarkar/Dybvig) static classification pass separating pure `lambda` initializers from complex expressions to avoid `:scm/uninit` checks on recursive function calls.
   - §6.4: Use a private per-task generative sentinel cell `(cell/new :scm/values-tag)` allocated in `scm/init!` so user maps cannot forge `:values` carriers, and explicitly specify that non-final `begin` expressions accept 0 or N values while single-value contexts handle/reject leaked carriers deterministically.
   - §8 (`r7rs-v1`): Specify mutable strings as cells holding vectors of Unicode code points (avoiding UTF-16 surrogate indexing bugs on JVM/Node/Dart), and document the explicit `scm/eq?` value-vs-identity partition (symbols, booleans, chars, `:scm/nil` by value; mutable cells, procedures, records, parameters by identity).
   - §8 (`clojure-core-v1`): Map `'()` strictly to Clojure's truthy empty list `()`, not `nil` (so `(if '() ...)` stays truthy in both profiles while Clojure interop `nil` remains falsy).
   - §9: Note SRFI-45 iterative constant-space `delay-force` in `(scheme lazy)` and all three `(scheme write)` writers (`write`, `write-shared`, `write-simple`).

8. **Update §12 (Acceptance gates) & §13 (Open decisions):**
   - Add concrete gate assertions to S1–S4 covering: splicing `let-syntax` + macro-generated `define`; 100k higher-order CPS tail calls without `%capture`; multi-shot `call/cc` inside `with-exception-handler`/`raise-continuable`; `parameterize` visibility inside exception handlers and non-premature `dynamic-wind` `after`; `(= 9007199254740993 9007199254740992.0)` -> `#f` and `#e0.1` -> `1/10`; multi-value `call/cc` with `call-with-values`.
   - Record recommended options on D1–D5 (flagging D1 as still requiring owner confirmation if not yet ruled) and update the Risk Register if any risk is now closed by the design fixes.

Required workflow:
- Follow `docs/agents/roles/orchestrator.md#workflow` in order.
- Create a new session log at `orchestrator-logs/<unix-time-stamp>-<coding-agent>-<model>-yang-scheme-design-revision.md`; never append to any prior session's log.
- Route the design revision and independent Architect review per `docs/agents/team.md`; preserve all prompts and findings in `collab/yang-scheme/`.
- Verify that every modified claim in `docs/design/yang.scheme.md` matches the actual code in `src/cljc/yang/rt/effect.cljc`, `src/cljc/yang/clojure/prelude.cljc`, and `docs/design/yang.preludes.md`, and run markdown/link sanity checks on the diff.

Keep scope bounded to `docs/design/yang.scheme.md` (and `collab/yang-scheme/` + session log artifacts) and follow the Coordination contract for staging, commits, merges, pushes, and history changes. Inspect direct evidence tied to the tested revision; a delegate summary is not verification. Follow Failure and handoff procedures for quiet, failed, or blocked delegates.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: <same coding agent used for the run>
Session-ID: <exact initial Session-ID value, with provider-generated value promoted after capture>

Then report delegated roles/models, prompts and session IDs, verified findings,
reconciliation status for all 8 fix items, unresolved risks (including D1 owner
ruling status), and whether the revision is ready to commit.
Append the final handoff entry to this session's new log before responding.
