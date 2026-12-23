Completed-GMT: 2026-12-21 06:57:11 GMT
Completed-Local: 2026-12-21 13:57:11 +07
Coding-Agent: qwen4-max
Session-ID: n/a

# Three-role review: five concurrent-dispatch bootstrap gap briefs (yang.clojure)

Scope: adversarial pre-dispatch review of briefs 1797823255001–1797823255005 in
`collab/yang-clojure/`, pinned to `master@7938a6d2c` (verified: HEAD =
`7938a6d2ce11e648d6ece2b898781ea294d48850`). Three hats: Lead System Architect
(`docs/agents/roles/architect.md`), Yin.VM Runtime Engineer
(`docs/agents/roles/vm-engineer.md`, confirmed byte-identical to the r3-fix-wt
copy), DaoStream & Distributed Protocol Engineer
(`docs/agents/roles/stream-engineer.md`), plus format conformance against
`docs/agents/roles/orchestrator.md` and the Compiler Engineer template
(`docs/agents/roles/compiler-engineer.md`). Read-only review; no source edits,
no commits. All line anchors below are against the working tree at 7938a6d2c.

This is a pre-dispatch brief review, not a commit sign-off; no sign-off is
issued or implied.

## 1. Per-brief verdict table

| # | Brief | Verdict | One-line reason |
|---|-------|---------|-----------------|
| 1 | gap1-jolt-reader-and-conditionals | FIX-FIRST | Anchors largely accurate, but the ns boundary misses the actual `:jolt []` edit line (:31), the suggested `:features` default selects wrong branches for the self-read goal, and the primary Jolt gate (`bb test:jolt-core`) is suite-scale and does not include the new namespace. |
| 2 | gap2-map-destructuring | FIX-FIRST | Core anchors correct (:508, :498–631), but map binders in `fn`/`defn` params (acceptance 5, direct mode) require edits inside `lower-fn-params` — Gap 3's exclusive region — and the boundary wording is ambiguous about it; vm-side count (49) not reproducible (actual 243). |
| 3 | gap3-variadic-fn-params | FIX-FIRST | Rejection sites verified (:640, :1131), but `av-let` (:1088–1103), essential for variadic binding/recur, lies outside the claimed :1106–1230 region; `compile-av-defn` is a phantom anchor (no such function); region edges cut mid-function. |
| 4 | gap4-control-and-ns-forms | FIX-FIRST | `compile-form*` anchor correct (:1745) and forms genuinely missing, but `declare`/`ns` integration needs `program-env`/`top-level-names` edits outside the declared boundary, the helper-namespace option collides with Gap 1's ns-require region, and usage counts are materially wrong (condp: 0 uses in the scanned codebases). |
| 5 | gap5-effects-and-state | FIX-FIRST | P0 concurrency collision: idiomatic `(binding [x v] body)` forces special-form dispatch inside Gap 4's exclusive `compile-form*` region; the claim that no sibling touches `core_impl.cljc` is false (Gap 4 scopes `run!` there); double-resume "structured error" contradicts the landed sentinel behavior in `effect.cljc:167`, a file outside its edit list. |

No brief is GO as written: each has at least one boundary or gate defect that
would mislead its implementer or collide with a sibling. All are fixable with
brief amendments; none requires redesign of the underlying feature.

## 2. Role 1 — Lead System Architect findings

Format: severity | file:line | evidence | recommended correction.

- [P0] | collab/yang-clojure/1797823255005-…prompt.md:27 vs 1797823255004-…prompt.md:33 | Gap 5 claims `clojure.cljc` edits "only the new form dispatch hooks for `handle`/`perform`/`binding` if lowered as special forms"; Gap 4 claims exclusive dispatch clauses in `compile-form*` (`src/cljc/yang/clojure.cljc:1745-1865`). The actual dispatch `case` is one form at `src/cljc/yang/clojure.cljc:1790-1850`. Gap 5's required surface `(binding [sym1 val1 …] body…)` (brief :51) has unevaluated binders and a delayed body — it cannot be a plain guest function or a guest `defmacro` (`initial-macro-env` is `{}`, `src/cljc/yang/clojure.cljc:391-394`; runtime modules do not feed the expander), so it lowers as a special form into Gap 4's region. Two concurrent editors adding clauses to the same `case` is a guaranteed textual merge conflict and an ownership violation. | Resolve before dispatch: either (a) serialize Gap 5 after Gap 4 lands (recommended), or (b) restrict Gap 5 to a function-based surface (`handle`/`perform` over thunks, `binding` over a quoted map + thunk) with zero `compile-form*` edits and document the syntax deviation, or (c) move the three dispatch hooks into Gap 4's scope with Gap 5 supplying runtime functions only. "Minimal and cleanly isolated" is not a boundary.
- [P1] | 1797823255005-…prompt.md:27; src/cljc/yang/clojure/core_impl.cljc:1-10,384,433; 1797823255004-…prompt.md:44 | Gap 5 asserts `core_impl.cljc` / `core_module.cljc` are files "which no other gap brief touches". Gap 4 scope explicitly includes `core_impl.cljc` for `run!` ("and `core_impl.cljc` for `run!` if it belongs as a guest core function"). Both would edit the `entries` list (`core_impl.cljc:384`) and `public-names` (:433); `core_module.cljc` derives `source-names` from `impl/public-names` (:24-27) so export registration couples them too. | Strike the false exclusivity claim; name `core_impl.cljc` a shared file with an append-only entries discipline (each gap appends its own entries block; merge resolves to union) and land Gap 4's `run!` before Gap 5's state functions, or vice versa, with rebase.
- [P1] | 1797823255002-…prompt.md:25,47; src/cljc/yang/clojure.cljc:632-649 | Gap 2 acceptance 5 requires map destructuring in `defn` params "both `:arg-vector` and direct modes". In direct mode `lower-fn-params` (:632-649) only special-cases `(vector? p)` (:642); a map pattern admitted by the new `check-binder!` would fall through to `(update acc :params conj p)` (:647) and land as a map in a UAST lambda param list — broken. The fix lives in `lower-fn-params`, which Gap 3 claims (:632-660) and Gap 2's boundary ambiguously forbids ("Do NOT touch `av-dispatch`, `lower-fn-params` variadic checks, …" — reads as either "the variadic checks of lower-fn-params" or "lower-fn-params, variadic checks"). Under `:arg-vector`, `check-av-params!` (:1125-1132) delegates to `check-binder!` and `av-let` (:1088-1103) binds params through `let`, so map params may flow through `expand-bindings` without edits — but direct mode cannot. | Assign the map-pattern branch of `lower-fn-params` to exactly one brief (recommend Gap 2, as a named exception to Gap 3's region, with Gap 3 rebasing), or explicitly defer direct-mode map params to a follow-up and amend acceptance 5. Remove the ambiguous boundary wording.
- [P1] | 1797823255004-…prompt.md:31-34,47,58; src/cljc/yang/clojure.cljc:1920-1926,2157-2159,2185-2192 | Gap 4's boundary is "new helper section + dispatch clauses :1745-1865". But `declare` must register names in `::defined`, which `program-env` computes by a static scan of `def/defn/defn-/defmacro` heads (:1920-1926) before compilation; and in linked units `top-defining-operators` (:2157-2159) / `top-level-names` (:2185-2192) drive `publish-to-globals` (:2206-2256) — a declared name absent from that set compiles as a store variable, not a `clj/global-get`, breaking forward references in linked mode. `ns` alias resolution must intercept the symbol branch of `compile-form*` (:1764-1772, inside region — feasible) before `native-name?` (:894-903) treats any qualified symbol as native. | Explicitly authorize the `program-env` scan extension and (if linked-mode `declare` is in scope) `top-defining-operators`/`top-level-names` edits — note :2157-2159 sits 3 lines above Gap 1's `read-forms` region, a merge-context hazard — or restrict `declare`/`ns` acceptance to bundled mode and name linked-mode integration as deferred. Specify alias rewrite as compile-time symbol rewriting (syntax side), not runtime module consultation.
- [P1] | 1797823255004-…prompt.md:32; src/cljc/yang/clojure.cljc:31-44 | Gap 4's option "a new helper namespace `src/cljc/yang/clojure/forms.cljc` required by `yang.clojure`" requires editing the ns `:require` form (:31-44) — Gap 1's exclusive region (its boundary says :33-34; the real form is :31-34). Two siblings editing one ns form conflict. | Forbid the new-namespace option for this round (helpers go in a marked section of `clojure.cljc`), or route any ns-form addition through the orchestrator at merge time. Prefer minimal diff as the brief itself urges.
- [P1] | 1797823255001-…prompt.md:45 | Suggested default `:features` `#{:yin :yang :default}` is architecturally wrong for the stated goal (brief :17: read own `.cljc` sources "with identical … reader-conditional selection"). The codebase's conditionals use `:clj/:cljs/:cljd/:jolt` (e.g. `src/cljc/yang/clojure.cljc:31-34,2177-2182`); with `#{:yin :yang :default}` the ns `#?@` splices nothing (no `:default` branch) and `read-forms` selects `:default` on every host — read forms would diverge from what each host compiles. Jolt's own features are `("jolt" "clj" "default")` (`docs/design/yin.repl-jolt-implementation.md:260-264,2139`). | Default `:features` must be host-derived (`#?(:clj #{:clj :default} :cljs #{:cljs :default} :jolt #{:jolt :clj :default})` in the reader's host branches) or caller-supplied with no silent nonstandard default. Add an acceptance assertion that reading `clojure.cljc`'s ns form selects the same branch the host compiles.
- [P1] | 1797823255005-…prompt.md:50-52,66; src/cljc/yang/clojure/prelude.cljc:35-39; src/cljc/yang/clojure.cljc:784-787 | `binding` acceptance ("dynamic rebinding visible across called functions", restoration after throw/abort) needs read-side interception. In linked mode `clj/global-get` (prelude.cljc:35-39) can consult a dynamic-env cell — inside Gap 5's files. In bundled mode, variables resolve through the VM store (`compile-variable` emits `{:type :variable}`, clojure.cljc:784-787); making binding visible there requires either compile-time rewriting of free reads inside the dynamic extent (a `compile-form*` symbol-branch change — beyond "dispatch hooks", and in Gap 4's region) or VM store support (out of scope, yin.vm territory). The brief does not choose. | Specify the mechanism and mode: recommend linked-mode `binding` via a task-local dynamic-env cell consulted by `clj/global-get`, bundled-mode behavior documented (either compile-time rewrite with an explicitly authorized symbol-branch region, or an honest capability refusal). Add acceptance for the bundled-mode decision.
- [P2] | 1797823255005-…prompt.md:46-49; docs/design/yang.preludes.md:92,98 | Guest `atom`/`volatile!`/dynamic-env over `cell/*` is invariant-compatible only under the prelude discipline: task-local cells allocated in an idempotent `init!` under a private `*.rt/*` namespace; `clojure.core.impl` owns zero cells (it may create caller-owned cells, as `yrt.effect` does); no source-facing projection may expose `cell/dsg__*`, `dsg__*`, `*.rt/*`. The brief names no cell namespace, no `init!` discipline, and no projection exclusion. | Name the namespace (e.g. `clojure.core.rt/*` via existing `clj.rt` conventions), require idempotent task-local initialization, and state that atom/dynamic-env cells never appear in descriptor projections. Document that cell-backed guest state is task-local and non-migratable (continuation-portability envelope, yang.preludes.md:205).
- [P2] | 1797823255005-…prompt.md:43; src/cljc/yang/rt/effect.cljc:163-167 | Acceptance demands "double-resume raises a clear structured error", but the landed `_dispatch` returns the sentinel value `(:yrt.effect/used-resumption v)` on second resume (effect.cljc:167) — it does not throw. `effect.cljc` is not in Gap 5's edit list, and Gaps 1–4 explicitly exclude `yrt.effect`. | Either authorize a bounded `effect.cljc` edit (sentinel → structured `ex-info`, with `test/yang/rt/effect_test.cljc` regression) or specify surface-level translation of the sentinel into an error in the guest wrapper, and say which.
- [P2] | 1797823255004-…prompt.md:58; docs/design/datom.world.md:76 | Minimal `ns` "records … alias/refer map in the compiler environment so qualified calls resolve … against provided/linked module bindings". If resolution happens at runtime by consulting modules, it risks collapsing the syntax/execution boundary ("Macros are stream topology … expansion happens on the syntax side … upstream of any evaluator"; the evaluator must not learn about expansion). | Rule: `ns` is compile-time only — record aliases/refers in the compiler env and rewrite qualified/referred symbols during lowering; emit no runtime module-loading effect from `ns` itself. `:import`/`:gen-class` cleanly rejected as the brief allows.
- [P2] | all five briefs, Working Tree sections; docs/agents/roles/compiler-engineer.md:44-47 | None of the briefs carries the role template's expansion protocol: "Work only in named files. If a required dependency demands expansion, stop and request authorization before editing it." Given the boundary defects above (P1s), an implementer hitting `lower-fn-params`/`av-let`/`program-env`/`compile-form*` needs an explicit stop-and-escalate rule, not improvisation. | Add the template sentence verbatim to each brief, plus "do not weaken tests; inspect the final diff".
- [P3] | 1797823255004-…prompt.md:49 | `letfn` via `cell/new` + `cell/set!` backpatching is explicit task-local mutation, consistent with the guest effect layer (yang.preludes.md:88-92) — no invariant violation; "UAST recursive bindings" alternative must be proven on all four VMs before use. | Keep cell backpatching as the primary design; require the four-evaluator parity gate before accepting any UAST letrec alternative.
- [P3] | 1797823255001-…prompt.md:47 vs :61 | Scope says unmatched `#?` "returns omitted/no-op sentinel"; acceptance 2 correctly says "produces no form (skipped …)". A sentinel value leaking into read forms would violate reader semantics (the top-level loop already models omission via `:discard`, reader.cljc:1308-1311). | Strike "sentinel" from scope; omission is skipping, matching the `:discard` path.

## 3. Role 2 — Yin.VM Runtime Engineer findings

- [P1] | 1797823255001-…prompt.md:71; bb.edn:261-264; src/dev/jolt_j2_lane.clj:412-414,437-446 | The primary Jolt gate `bb test:jolt-core` is the J2 suite lane ("every applicable pure suite … one namespace per process") — suite-scale, which the 2026-11-04 owner ruling reserves for remote hosts (docs/agents/build-n-test.md:195-206; orchestrator.md Workflow step 6), and the brief itself says "do not run full remote suites locally". Worse, the J2 manifest inventory scans `dao/host, dao/jing, dao/data, dao/space, dao/stream, yin/vm, yin/repl, dao/postgraphics` plus exactly two bare yang stems (`yang/clojure_callsite_test`, `yang/clojure_collection_order_test`) — a new `test/yang/clojure/reader_jolt_conditionals_test.cljc` is neither scanned nor run, so the gate is vacuous for the new code. | Make the targeted runner the primary gate: `. build/tools/jolt-env.sh && "$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj yang.clojure.reader-jolt-conditionals-test` (pattern at src/dev/jolt_test_runner.clj:4-6; `:jolt-test` extra-paths include `test`, deps.edn:100). Full J2, if wanted as regression, runs remotely.
- [P1] | 1797823255003-…prompt.md:25,30; src/cljc/yang/clojure.cljc:1088-1103 | Variadic lowering must change how bindings are built: `av-let` (:1088-1103) constructs `[p (data/nth dsg__av i)]` pairs and wraps recur bodies in `loop` with `::fn-loop` meta. Rest-binder binding (`nil` at exact count, seq beyond) and recur rebinding flow through `av-let`, which is OUTSIDE the claimed :1106-1230 region. `lower-function-body` (:1053) and `arity-error-form` (:1071) are adjacent dependencies. | Extend Gap 3's boundary to :1053-1233 (or name `av-let`/`lower-function-body`/`arity-error-form` explicitly), and state that `compile-loop`/`compile-recur` (:1510,:1562) stay untouched — variadic recur should be expressed as ordinary loop bindings in `av-let`.
- [P2] | 1797823255003-…prompt.md:15,25,30 | `compile-av-defn` does not exist (grep: no match in clojure.cljc). Variadic `defn` routes `compile-defn` (:708-730) → `compile-av-fn` (:1154) under `::convention`; multi-arity parsing is `parse-defn`/`fn-arities` (:1178-1188). Also the claimed regions cut mid-function: :632-660 includes the start of `parse-head` (:656-668, "defn headers" section), and :1106-1230 cuts `guest-call-dispatch` (:1229-1233). | Replace the phantom anchor with `compile-defn`→`compile-av-fn` routing; restate boundaries by function name, not line arithmetic (see §6).
- [P2] | 1797823255003-…prompt.md:43-48; src/cljc/yang/clojure.cljc:1206-1217 | `av-dispatch` is shared by `compile-adapter` (native adapters, :1217). Adding a variadic fall-through branch changes the dispatch shape for every native adapter too; a regression there breaks primitive calls across all four evaluators, not just guest fns. | Add an explicit acceptance: native-adapter dispatch (fixed arities, `adapter-variadic-cap` profiles, arity-error outcomes) unchanged; run `yang.clojure.stream-eval-test` plus a native-call regression on all four evaluators.
- [P2] | 1797823255001-…prompt.md:60 | "identical forms (including … regexes …) on JVM, Node, and Jolt" is not objectively verifiable as host-object identity: JVM `Pattern`, JS `RegExp`, and Jolt regex objects are different host types; likewise boxed floats compare by carrier, not host `=`. | Specify the comparison protocol: compare printed/CBOR-canonical representations and `cbor/float64` carrier payloads (reader.cljc:675-680 `numeric-carrier?`), regex by pattern string + flags; pin the cross-host equality predicate in the test harness.
- [P2] | 1797823255001-…prompt.md:37; src/cljc/yang/clojure/reader.cljc:238,519 | The JVM-only call list is accurate but incomplete: `re-pattern` (:238) and the regex literal in `re-matches #"^%[1-9][0-9]*$"` (:519) are also host-dependent. Jolt does provide regex (its own `deps.clj:423` uses `re-pattern`/`re-find` at runtime), but `re-matches` and `#"…"` literal reading on Jolt are unverified. | Add `re-pattern`/`re-matches`/regex-literal reading to the port checklist with a Jolt capability probe first; if Jolt lacks `re-matches`, implement via `re-find` anchoring in a `:jolt` branch.
- [P2] | 1797823255001-…prompt.md:37; src/cljc/yang/clojure/reader.cljc:452-505,528-581 | The `deftype` replacements must preserve identity semantics: `FnArgRef` equality is `identical?` on the `id` token (:462,:491) and `SyntaxGensymRef` on `scope-id` (:538,:567); `read-anon-fn` mints identity via `(Object.)` (:650). A naive map-record replacement with value equality would let distinct `#()` scopes collide and break capture-avoidance. | Require a portable identity token (e.g. a fresh unique keyword/counter per read scope) and acceptance tests for nested/distinct `#()` scopes and syntax-quote gensym uniqueness across hosts.
- [P2] | gaps 2–5 Verification Commands; docs/agents/build-n-test.md:30 | Acceptance criteria say "parity across evaluators" but verification commands cover JVM + Node only; no Jolt run and no ClojureDart compile check. The four-evaluator harness exists and is portable (`test/yang/clojure/stream_eval_test.cljc:26-28`, `[:ast-walker :semantic :stack :register]`), and Jolt runs the VM suites (J2 lane), so Jolt parity is cheap to demand for pure lowering code. New `.cljc` code in `clojure.cljc`/`core_impl`/`prelude` must also keep the Dart compile lane green (CLJD is forms-only for the Clojure frontend, frontends.cljc:70-74,96-98, but the compiler sources still compile on CLJD). | Add to each of gaps 2–5: (a) the targeted Jolt runner invocation for the new namespace (as Gap 1), (b) a CLJD compile check of touched namespaces (or explicit orchestrator-run dart gate), (c) name `stream_eval_test.cljc`'s `vm-types` harness as the parity pattern in Read First.
- [P2] | 1797823255002-…prompt.md:15; 1797823255003-…prompt.md:15; 1797823255004-…prompt.md:16-21; 1797823255005-…prompt.md:17 | Quoted "static scan" counts are not reproducible at 7938a6d2c (method: grep over `src/cljc/yang/clojure.cljc` + `src/cljc/yang/clojure/**` vs `src/cljc/yin/vm/**`, `.cljc`): Gap 2 map-destructuring sigils `{:keys/:strs/:syms}`: yang 10 (matches claim) but vm 243, not 49 (vm.cljc alone: 11). Gap 3 variadic param vectors `[... & x]`: yang 33 vs claimed 18, vm 39 vs claimed 23. Gap 4: letfn vm 33 vs 17; doseq+run! vm 84+3=87 vs 15; ns vm 67 vs 7 (every file has an ns form); declare vm 23 vs 6; for vm 6 vs 3; condp 0 in both scanned trees (actual uses: dao/stream/http.cljc:358, dao/postgraphics/wgpu_renderer.cljc:653, src/dev/host_boundary/closure.clj:243 — outside the claimed scope). Gap 5 atom/swap!/reset!: vm 112 vs 11, yang 8 vs 4. Gap 1's yang-side 33 `#?(`/`#?@(` dispatch forms is exact, but vm-side is 119 dispatch forms (50 top-level), not 16. | Re-run the scan with a stated methodology (which roots, code-only vs comments, guest vs host usage) and correct the numbers, or drop them. Motivation stats do not block implementation, but wrong counts mis-prioritize: `condp` is not a yin.vm/yang.clojure bootstrap blocker at all, and `ns`-form counts conflate file headers with guest usage.
- [P3] | 1797823255003-…prompt.md:17 | "`:convention :arg-vector` (the default calling convention)" — it is the convention of linked units (`unit-opts`, clojure.cljc:2147-2154); bare `compile-form`/`compile-program` without opts is the native/direct path (`program-env`, :1913-1917). | Reword to "the linked-unit convention"; keep the direct-mode decision item (brief :52) as is.
- [P3] | 1797823255002-…prompt.md:30 | Read First names `clj/get`, `clj/contains?`, `clj/hash-map` in prelude.cljc — none exist there. Guest `get`/`contains?` live in `core_impl.cljc:273-274`; capture-safe primitives are `clj/prim-get-default`/`clj/prim-get` (prelude.cljc:40-45) and `dsg__get` (:338-342). `expand-destructure` (brief :25) is also a phantom name; the actual helper is `destructure-sequential` (clojure.cljc:574-598). | Correct the names so the implementer reads the right code; the capture-safety doctrine reference (yang.preludes.md:204,225,559) is otherwise sound.

## 4. Role 3 — DaoStream & Distributed Protocol Engineer findings

- [P1] | 1797823255001-…prompt.md:45 (cross-host design) | The `:features`/`:read-cond` design is portable only if feature sets mirror each host's reader features. Jolt reads `("jolt" "clj" "default")` with first-match-wins and `:jolt` before `:clj`/`:default` (docs/design/yin.repl-jolt-implementation.md:260-264,2139); JVM `#{:clj :default}`, Node `#{:cljs :default}`, CLJD `#{:cljd :clj :default}`-style. A nonstandard default (see Role 1 P1) silently changes which branch of every shared `.cljc` is selected — a cross-host behavior break, not just a local bug. `#?@` with no matching branch splices nothing, which can delete requires/definitions from read programs. | Host-derived defaults (reader-conditional on the reader's own host), `:read-cond :allow` default, `:preserve` optional; acceptance must assert per-host branch selection on a real shared `.cljc` (e.g. the ns form of clojure.cljc) and error on top-level `#?@`.
- [P2] | 1797823255001-…prompt.md:42; src/cljc/yin/repl/frontends.cljc:70-74,92-95 | Flipping the Jolt Clojure frontend from `:input :forms` to `:source-text` is a capability-contract change: the manifest declares `:yang.grammar/capability :jolt :forms-only` (:70-74), and the forms-only doctrine for Jolt/CLJD is deliberate (clojure.cljc:2170-2174 docstring; Jolt delegates source reading to remote evaluators). The brief makes the flip optional ("if needed") with a deliverable note about separate sign-off — too loose for a cross-host contract. | Rule the flip OUT of this round: `yang.clojure/read-forms` working on Jolt does not require it. If later wanted, it is a separate brief with manifest update, Jolt REPL regression, and Architect sign-off. Keep `frontends.cljc` untouched by Gap 1 unless a concrete breakage is demonstrated.
- [P2] | gaps 2–5 (all); docs/agents/build-n-test.md:30; src/cljc/yin/repl/frontends.cljc:96-98 | Cross-host isolation per brief: none of gaps 2–5 verifies CLJD or Jolt. Their lowering code is pure UAST construction (portable by construction), but new `.cljc` in shared compiler/runtime files must not introduce host-only calls unguarded (the reader port shows the pattern: every JVM call sits in a `:default` branch that Jolt/CLJD would otherwise execute). The Dart lane runs only nine namespaces, so new test files will not execute there — but the touched source files must still compile on CLJD. | Require: no new unguarded host interop in portable code; `:jolt`/`:cljd` branches where representation differs (design §4.1); a CLJD compile gate on touched namespaces; Jolt targeted-runner gate for the new tests (pure guest code should pass).
- [P2] | 1797823255001-…prompt.md:21-25,68-71; build/tools/jolt-env.sh:1-6; bb.edn:110; docs/agents/build-n-test.md:225-231 | Concurrent local verification hazards: (a) `jolt-env.sh` is worktree-local and generated by `bb bootstrap:jolt`; a fresh worktree has none, and the main tree's env pins `JOLT_HOME` to `/Users/sto/workspace/datomworld/build/tools/jolt` — sourcing it from a sibling worktree shares mutable `build/`, which build-n-test.md forbids across live worktrees. Gap 1's brief never mentions `bb bootstrap:jolt`. (b) Five concurrent `bb test:clj`/`test:cljs` namespace runs are individually permitted, but build-n-test.md:205-206 says "Do not run another lane set concurrently on the laptop either" — five simultaneous JVM+Node runs is a load hazard the briefs do not address. (c) `.cpcache`/prereq caches are per-worktree (safe); ports are ephemeral (build-n-test.md:327, safe); `bin/analyze-deps.clj` writes `dep-graph.dot/svg` per worktree (safe). | Gap 1: add `bb bootstrap:jolt` as an explicit prerequisite (worktree-local, never source the main tree's env). Orchestrator: stagger or serialize the five delegates' verification runs (e.g. a verification token), or accept per-namespace runs with a load cap; state the rule in each brief.
- [P3] | 1797823255004-…prompt.md:58 | `ns` `:require` must not perform ambient module loading or I/O at compile time (stream primacy: no raw bypasses; `:module/require` is a VM effect, yang.preludes.md:72). Recording aliases/refers as compiler-env data and resolving against already-linked bindings keeps `ns` pure syntax-side. | State explicitly: `ns` emits no `:module/require` effect; unresolved requires are a structured compile-time refusal, not a runtime load.
- [P3] | 1797823255005-…prompt.md:39-53 | Guest effects/state introduce no stream bypass: `handle`/`perform` are guest control over `%capture` (Tier 2, yang.preludes.md:139), `atom`/`binding` are task-local cells (Tier 3 `cell/*`), no raw callbacks, no host dynamic vars. Cell-backed state is non-portable across tasks/streams (§4.3:205) — consistent with the brief's out-of-scope list, but guest code must not assume atoms migrate. | Add one sentence to the brief: guest atom/dynamic state is task-local and non-migratable; portable state remains stream/datom-backed.

## 5. Concurrency collision matrix

### 5.1 `src/cljc/yang/clojure.cljc` (2279 lines at base) — claimed regions

| Brief | Claimed region (brief text) | Actual code at base | Verdict |
|---|---|---|---|
| Gap 1 | ns require ":33-34" (scope says :33-35); read-forms ":2162-2180" | ns `#?@` require form :31-34 — the `:jolt []` to change is line 31, OUTSIDE the claimed :33-34; `read-forms` :2162-2182, `#?` host form :2177-2182 — boundary ends mid-form at 2180 | Boundary off by the load-bearing lines; restate as "the ns `:require` `#?@` form (:31-34) and the whole `read-forms` defn (:2162-2182)" |
| Gap 2 | check-binder! + helpers ":498-631" | check-binder! :498-510; parse-sequential-pattern :513-543; cursor/temp helpers :546-571; destructure-sequential :574-598; expand-bindings :601-629 | Accurate and exclusive vs Gaps 1/3/4/5 as written; BUT needs `lower-fn-params` map branch (:642-647) for acceptance 5 direct mode — Gap 3's region (see P1) |
| Gap 3 | lower-fn-params ":632-660"; av region ":1106-1230" | lower-fn-params :632-649 (652+ is the defn-headers section; :656-668 parse-head over-included); av-dispatch :1106-1122 … guest-call-dispatch :1229-1233 (cut mid-function); `av-let` :1088-1103 ESSENTIAL but OUTSIDE; `compile-av-defn` does not exist | Disjoint from Gap 2 as written (:631/:632 seam is clean), but under-covers its own task (av-let) and over-covers neighbors |
| Gap 4 | new helper section (location unspecified) + compile-form* dispatch ":1745-1865" | compile-form* :1745-1855; dispatch case :1790-1850; :1858-1865 is compile-form-1 (over-included); declare/ns likely need program-env :1920-1926 and top-level-names :2185-2192 / top-defining-operators :2157-2159 (outside boundary; :2157-2159 is 3 lines above Gap 1's read-forms) | Overlaps Gap 5 (dispatch hooks); helper-namespace option overlaps Gap 1 (ns form); declare/ns under-covered |
| Gap 5 | "minimal … only new form dispatch hooks … if lowered as special forms" | binding/handle special-form hooks land in the same dispatch case :1790-1850 as Gap 4 | OVERLAP with Gap 4 — P0 as written |

Pairwise overlap summary (clojure.cljc): 1×2 none; 1×3 none; 1×4 conditional (ns-form require if Gap 4 adds a helper namespace; merge-context adjacency at :2157-2162); 1×5 none; 2×3 seam-adjacent, no textual overlap, but semantic ownership gap at `lower-fn-params` map branch; 2×4 none; 2×5 none; 3×4 none; 3×5 none; 4×5 OVERLAP (dispatch case).

### 5.2 Other shared files

| File | Gap 1 | Gap 2 | Gap 3 | Gap 4 | Gap 5 | Risk |
|---|---|---|---|---|---|---|
| src/cljc/yang/clojure/reader.cljc | EDIT (exclusive) | — | — | — | — | none |
| src/cljc/yin/repl/frontends.cljc | optional edit | — | — | — | — | none (recommend: no edit this round) |
| src/cljc/yang/clojure/prelude.cljc | — | read | read | — | EDIT (exclusive) | none |
| src/cljc/yang/clojure/core_impl.cljc | — | — | read | EDIT (run!) | EDIT (atom/state) | COLLISION — Gap 5's exclusivity claim is false; entries/public-names union discipline + merge order needed |
| src/cljc/yang/clojure/core_module.cljc | — | — | — | indirect (exports derive from impl/public-names) | EDIT claimed | coupled to core_impl; same discipline |
| src/cljc/yang/rt/effect.cljc | — | — | — | — | not listed, but double-resume criterion may force edit | unauthorized-expansion risk; decide sentinel-vs-throw up front |
| src/dev/jolt_j2_lane.clj | not mentioned | — | — | — | — | new test/yang/clojure files are NOT scanned by the manifest (dirs list + 2 bare stems, :412-414) → no breakage, but also no Jolt-lane coverage; do NOT add them to the manifest in these briefs |
| test/yang/clojure/{reader_jolt_conditionals,map_destructuring,variadic_fn,bootstrap_forms,effects_and_state}_test.cljc | new | new | new | new | new | all five names distinct and absent at base — no collision |
| findings filenames | gap1 slug | gap2 slug | gap3 slug | gap4 slug | gap5 slug | distinct slugs + sanitized-model suffix — no collision even with one model |
| worktrees/branches | dw-bootstrap-gap1 / feat/bootstrap-gap1-jolt-reader | gap2 / gap2-map-destructuring | gap3 / gap3-variadic-fn | gap4 / gap4-control-and-ns-forms | gap5 / gap5-effects-and-state | all distinct; none exist at base (git worktree list / branch --list checked) |

### 5.3 Line-number drift and merge discipline

Line-number boundaries are stable INSIDE each isolated worktree (all five start
from the same committed base), so they do not drift during implementation —
they drift at MERGE time, when a sibling's landed edits shift every downstream
line. Two consequences: (a) boundaries must be restated by function/section
name (e.g. "the `check-binder!`/`destructure-sequential`/`expand-bindings`
cluster", "the `compile-form*` dispatch case") so a rebasing implementer can
re-locate them; (b) any merge order must rebase each worktree onto the new
master and re-run its focused gates before landing.

Recommended merge order (minimizes conflicts and semantic dependencies):

1. Gap 1 (ns require + read-forms; smallest, unblocks self-reading; no
   dependency on siblings).
2. Gap 2 (binder cluster; disjoint from Gap 1; may merge in parallel with
   Gap 1 — the two regions are far apart).
3. Gap 3 (rebase onto Gap 2: variadic rest destructuring composes with the
   new map rules; the `lower-fn-params` map-branch ownership exception must
   be resolved in the briefs BEFORE dispatch, whichever gap owns it).
4. Gap 4 (rebase onto Gaps 2+3: dispatch case additions; `declare`/`ns`
   integration edits in program-env/top-level-names explicitly authorized;
   `run!` lands in core_impl).
5. Gap 5 LAST (rebase onto Gap 4: its `binding`/`handle` dispatch hooks — if
   special forms remain the chosen surface — extend Gap 4's already-landed
   dispatch case; core_impl state entries append after `run!`; effect.cljc
   double-resume decision executed here if authorized).

If the orchestrator insists on five truly concurrent dispatches with no
serialization, the minimum amendments are: Gap 5 goes function-based (no
compile-form* edits) or its hooks are deferred to a follow-up; Gap 4 drops
the helper-namespace option; Gap 2/3 split `lower-fn-params` ownership
explicitly; core_impl gets an append-only entries discipline.

## 6. Passing confirmations (checked and found sound)

- Base pin: HEAD is exactly 7938a6d2c; the five worktrees would start from a
  committed base, so the main tree's unrelated uncommitted changes
  (`test/yang/call/depth_probe.edn`, `r3-fix-wt` gitlink) cannot leak in
  (orchestrator.md:147-150 concurrent-editor rule satisfied).
- Gap 1 anchors: `read-forms` defn at clojure.cljc:2162-2182 with the
  `{:yang.clojure/reader :unavailable-on-jolt}` map at :2180 (throw starts
  :2179); reader refusal comment :1123, `reader-error!` :1124-1125; host
  branches :52-65, :101-108, :172-251, :446-447, deftypes :452-581, `(Object.)`
  :650, `java.util.regex.Pattern` :692 — all accurate. `yin.repl/read-forms`
  at repl.cljc:1352-1363: no explicit `:jolt` branch, but Jolt's reader
  features `("jolt" "clj" "default")` make the `:clj` branch
  (`clojure.core/read-string`) apply on Jolt — the brief's claim is
  substantively correct (design doc :260-264,2139). frontends.cljc:92-95
  `:jolt {:input :forms :parse identity …}` confirmed.
- Gap 1 count: exactly 33 `#?(`/`#?@(` dispatch forms in yang.clojure*
  (clojure.cljc 3, prelude 2, reader 28 dispatch + docstring mentions excluded)
  — verified. (vm-side 16 is wrong; see Role 2 P2.)
- Gap 2 anchors: `"Map destructuring is not supported"` at clojure.cljc:508;
  check-binder! :498-510; sequential lowering cluster through :629; the
  :498-631 boundary is otherwise accurate. `:or` absent-vs-nil semantics,
  single-evaluation of the source, `:as` binding, capture-safety requirement,
  and canonical-order-for-CBOR requirement are all correct Clojure semantics
  and match the prelude's capture-safe doctrine (yang.preludes.md:204,225,559).
  yang-side `{:keys/:strs/:syms}` count 10 — verified exact.
- Gap 3 anchors: variadic rejection at lower-fn-params :639-640 and
  check-av-params! :1130-1131 (message exact); av-dispatch :1106; multi-arity
  defn routes through compile-av-fn; `check-macro-params!` (:733-743) already
  admits `&` + one binder for defmacro. Arity rules stated (one `&`, one
  variadic arity, no fixed arity larger than variadic fixed count,
  exact-match precedence, nil rest at exact count, recur rest NOT spliced)
  are all correct Clojure semantics.
- Gap 4 anchors: compile-form* :1745; dispatch case :1790-1850 genuinely
  lacks letfn/doseq/for/condp/declare/ns (run! would be an unresolved guest
  application); compile-let :1425, compile-do :1458, compile-loop :1510;
  if-let/when-let/if-some/when-some expand through expand-control
  (:1700-1720) into `let`, so Gap 2's map binders flow through them without
  extra edits. yang-side letfn=1 and declare=7 counts verified.
- Gap 5 anchors: effect.cljc handle :120-134, perform :177-182, try-finally
  :68-75, 5-slot frame `[kind payload rest computed-depth depth]` :28-30;
  one-shot resumption guard :150-176; abortive unwind runs traversed
  `:finally` exactly once (:168-173, :76-83); prelude `clj/throw` :50,
  `clj/try` :51-52, `clj/perform-policy` :220-222; yang.preludes.md §4.3
  :189-206 matches every cited invariant (perform skips `:finally`,
  `%capture` one-shot/task-local, capture-safe `data/nth` frame reads).
  `binding`/`^:dynamic` yang-side count 2 verified. Out-of-scope list
  (no multi-shot, no serializable continuations, no defprotocol/deftype)
  aligns with §4.3:205.
- Four-evaluator parity harness exists and is the right pattern:
  stream_eval_test.cljc:26-28 `[:ast-walker :semantic :stack :register]` via
  the yin.repl shell; all five briefs name the four evaluators correctly.
- No test-file, findings-file, worktree, or branch name collisions (all five
  proposed names checked against the tree and `git worktree list` /
  `git branch --list`); J2 manifest does not scan test/yang/clojure/, so new
  tests cannot break `check-manifest!` for siblings.
- Header epochs consistent: 1797823255 = 2026-12-21 03:20:55 GMT, matching
  every brief's Created-GMT/Local; `bb test:jolt-core`, `bin/analyze-deps.clj`,
  `test/yang/rt/effect_test.cljc`, `test/yang/clojure/stream_eval_test.cljc`,
  `src/cljc/yin/vm/module.cljc`, `docs/design/yin.repl-jolt-implementation.md`
  all exist as cited. vm-engineer.md identical to the r3-fix-wt copy.
- Format: all five briefs carry Created-GMT/Created-Local/Coding-Agent/
  Session-ID headers, Task/Role/Implementers, Read First, Scope, Out of
  Scope, TDD Acceptance Criteria, Verification Commands, Deliverable
  (findings path pattern + `git add -N` + no-commit discipline), and the
  Completed-GMT/Local/Coding-Agent/Session-ID footer block.

## 7. Format conformance notes (per brief, vs orchestrator.md:252-266 and compiler-engineer.md:27-54)

- All five: `Role: Compiler Engineer` is a shorthand; the role constant is
  "Yang Compiler and Universal AST Engineer" (compiler-engineer.md:33). [P3]
- All five: missing the template's expansion-stop clause ("If a required
  dependency demands expansion, stop and request authorization before editing
  it") and "inspect the final diff". [P2 — aggregated in Role 1]
- All five: worktree paths are relative (`../dw-bootstrap-gapN`);
  orchestrator.md:152 requires absolute paths when participants use different
  worktrees. [P3]
- All five: `Created-Local … +07` is an offset, not a named timezone; matches
  established repo convention, acceptable. [P3 nit]
- All five: `Coding-Agent: pending (assign at dispatch)` / `Session-ID:
  pending` are legitimate pre-dispatch placeholders; must be replaced with
  actual values at dispatch (orchestrator.md:258-260). [P3 process note]
- Gap 1 only: Verification Commands contradict the brief's own "do not run
  full remote suites locally" and the owner ruling by listing suite-scale
  `bb test:jolt-core` as a local focused check. [P1 — Role 2]
- Gaps 2–5: no Jolt/CLJD verification despite cross-host acceptance language.
  [P2 — Role 2/3]

## 8. Consolidated FIX-FIRST list (before dispatch)

1. [P0] Gap 4 × Gap 5 `compile-form*` dispatch overlap: serialize Gap 5 after
   Gap 4, or make Gap 5's surface function-based with zero dispatch edits, or
   move the hooks into Gap 4's scope. (Role 1 #1)
2. [P1] Gap 5: strike the false `core_impl.cljc` exclusivity claim; set an
   append-only entries discipline and merge order with Gap 4's `run!`.
3. [P1] Gap 2 × Gap 3: assign the `lower-fn-params` map-pattern branch to
   exactly one brief (or defer direct-mode map params and amend Gap 2
   acceptance 5); disambiguate Gap 2's boundary sentence.
4. [P1] Gap 3: extend the boundary to cover `av-let` (:1088-1103) and name
   `lower-function-body`/`arity-error-form`; delete the phantom
   `compile-av-defn`; restate regions by function name.
5. [P1] Gap 4: authorize (or explicitly defer) `program-env` ::defined scan,
   `top-defining-operators`/`top-level-names` edits for `declare`/`ns`; drop
   the helper-namespace option that collides with Gap 1's ns form; rule `ns`
   compile-time-only.
6. [P1] Gap 1: fix the ns boundary to :31-34 and read-forms to :2162-2182;
   replace the `#{:yin :yang :default}` suggestion with host-derived
   `:features`; add a branch-selection acceptance assertion.
7. [P1] Gap 1: replace local `bb test:jolt-core` with the targeted Jolt runner
   command; add `bb bootstrap:jolt` prerequisite (worktree-local env only).
8. [P1] Gap 5: choose the `binding` read-interception mechanism and mode
   (linked-mode dynamic-env cell via `clj/global-get` recommended); resolve
   double-resume sentinel-vs-error against effect.cljc:167 and authorize the
   file edit or specify surface translation.
9. [P2] All briefs: add the expansion-stop clause; correct non-reproducible
   usage counts (or state the scan methodology); add Jolt targeted-runner +
   CLJD compile gates to gaps 2–5; name the stream_eval_test vm-types harness;
   stagger laptop verification runs; specify cross-host form-comparison
   protocol for Gap 1; name Gap 5's cell namespace/init! discipline and
   non-migratability note.
10. [P3] All briefs: use the full role constant; absolute worktree paths;
    fix `clj/get`/`expand-destructure` phantom names (Gap 2); reword
    ":arg-vector default convention" (Gap 3); drop "sentinel" wording (Gap 1);
    Gap 4 note core_impl export/golden side effects.

Merge order recommendation: Gap 1 ∥ Gap 2 → Gap 3 → Gap 4 → Gap 5, each
rebased onto current master with focused gates re-run before landing;
orchestrator owns staging/commits per the coordination contract.