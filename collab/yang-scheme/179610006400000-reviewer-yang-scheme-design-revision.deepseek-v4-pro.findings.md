[claude-code:unrecognized_model] {"model":"deepseek-v4-pro","query_source":"sdk"}
We're changing auto mode to no longer charge for classifier requests in Claude Code. However, this session isn't eligible because your requests go through api.deepseek.com, which isn't compatible with this update. Nothing breaks: auto mode keeps working, and its classifier requests are billed as before. To fix it and access the new version of auto mode, ask your gateway to implement: https://code.claude.com/docs/en/auto-mode-classifier-billing
Completed-GMT: 2026-12-01 04:41:00 GMT
Completed-Local: 2026-12-01 11:41:00 +07

# Adversarial review — `docs/design/yang.scheme.md` (revision 2026-12-01)

I read the full revised document plus the three ground-truth sources (`src/cljc/yang/rt/effect.cljc`, `src/cljc/yang/clojure/prelude.cljc`, `docs/design/yang.preludes.md`). I verified each of the eight items against repository evidence rather than the implementer's summary.

**Summary:** The eight fixes are substantially landed and internally consistent. No leftover `:scm/exception` text and no `yrt.effect`-coordinated `dynamic-wind` survive anywhere in the document; §7.2 is explicitly "driven exclusively by `scm.rt/wind`". The `clj/dsg__run-body` cost claim (two `%capture` + two `cell/new` per tail call) is correct against `prelude.cljc:75-105` (one `%capture` + one `cell/new` in `call-ec`, one more of each in the nested `try-value`→`try-orelse`). The numeric claims in §10/§3 are all R7RS-faithful. The S1–S4 gates assert most fixes but under-pin a few. One revised claim in §10 misdescribes `perform`'s actual control flow.

---

## Findings

**P2 | `docs/design/yang.scheme.md:314` | §10 misdescribes `perform` delivery: "returns" vs. one-shot resume**
- **Evidence:** `src/cljc/yang/rt/effect.cljc:144-176` (`_dispatch`) invokes the policy handler as `(handler payload (fn [v] … (k v) …))` (lines 161-166). For the value to reach the `(perform …)` call site, the handler must invoke the **resume continuation** `k` — and it may do so exactly once (`pending?` cell, line 150; a second call yields `:yrt.effect/used-resumption`, line 167). If the handler instead *returns* its result, the `try-finally` cleanup at lines 168-174 runs, `restore!`s to `outside`, and aborts to `outer-k` — control transfers to the continuation *outside the `handle` body*, and the operation site never regains control.
- The design text states: "…`yrt.effect/perform`, which the `scm` policy handler **returns** as a trap outcome **to the operation site**. That site can raise an R7RS error object … in the operation's dynamic extent." A plain `return` cannot deliver to the operation site; only `(k outcome)` does. Taken literally, an implementer writing a `return`-ing policy handler gets the abort path and the "raise in the operation's dynamic extent" claim silently breaks.
- **Fix:** Reword to state the policy handler delivers the outcome by invoking the resume continuation (`(resume-k outcome)`, i.e. one-shot `(k v)`), so `(perform …)` returns the outcome at the operation site; note that a plain return aborts to the outer extent. Add a risk-register row capturing the abort-vs-resume distinction, since §13.2 currently has no row for it.

**P3 | `docs/design/yang.scheme.md:351` (S2 gate) | Fix-6 numeric matrix is only ~2/6 asserted**
- **Evidence:** Item 6 requires `(= 0.0 -0.0)` → `#t`, `(eqv? 0.0 -0.0)` → `#f`, `(= +nan.0 +nan.0)` → `#f`, `#e1e-2` → `1/100`, and order-independent `#e#x`/`#x#e`. §10:312-313 claims all of these, but the S2 acceptance gate pins only `(= 9007199254740993 9007199254740992.0)` → `#f` and `#e0.1` → `1/10`.
- **Fix:** Add the omitted assertions to the S2 gate so the claimed `-0.0`/`+nan.0`/`eqv?`/exponent/prefix behaviors are actually regression-gated.

**P3 | §12 (S1–S4) | Fix 5 (`:access :value`/`:cell`) and parts of fix 7 (Fixing Letrec, code-point string mutation) have no dedicated gate**
- **Evidence:** §4.3:149 defines per-export `:access :value` vs `:access :cell` and `compile-program` `mutated-vars`, but no gate asserts the cross-library case: an importer reading a cell-backed export via `cell/get` after the exporter mutates it. §6.2's Fixing Letrec tie/`letrec*` classification and §8:273's Unicode-code-point string mutation are likewise only named in prose ("4-host parity on … mutable pairs" names pairs, not code-point string indexing).
- **Fix:** Add targeted gate assertions (e.g. an exporter mutating an exported binding observed through an importer's `cell/get`; a `letrec` group exercising the pure-`lambda` tie path; a supplementary-plane code-point string index/mutate across JVM/Node/Dart/Jolt).

**P3 | §7.2:240-242 | Wind frames record `:params`/`:handlers` but not `:ctx` during intermediate winding**
- **Evidence:** `call/cc` snapshots and restores `scm.rt/ctx` wholesale (§7.1:232, "restores all four snapshots"), so the *final* transfer installs the target `:ctx`. But the *intermediate* winding transition (§7.2 step 2) restores only "the frame's parameters and Scheme handler stack" per frame. A `before`/`after` thunk that triggers a cold policy trap during a jump would therefore execute against the *source* `:ctx`, not the frame's surrounding context. This is R7RS-defensible (before/after run in their own extent) but is unstated, so it is a latent ambiguity rather than a hard contradiction.
- **Fix:** Add one sentence clarifying which `scm.rt/ctx` is current while `before`/`after` thunks run during a winding transition (or record `:ctx` per frame if traps must bind to the frame's context).

---

No `P0`/`P1` findings: the core redesign (persistent `scm.rt/handlers` stack, `call/cc` snapshot set, direct-entry fast path, dyadic-rational `=`, two-pass expansion, `:values` sentinel, `'()`-truthiness, three writers) is correct against the ground-truth sources and free of leftover contradictory text.
