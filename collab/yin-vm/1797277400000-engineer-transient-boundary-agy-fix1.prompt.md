Created-GMT: 2026-12-14 21:41:00 GMT
Created-Local: 2026-12-15 04:41:00 +0700 (ICT, Asia/Bangkok)
Coding-Agent: agy
Session-ID: ed7f62e0-962d-4a88-8051-1d9ce43956a0 (resume)

# Task: transient-boundary mob — agy lane fix round 1
Role: Yin.VM Runtime Engineer

Implementers:
- Status-Event: 2026-12-15 00:00:27 +0700 | Model: gemini-4-carbon-high | Status: timed-out | Rationale: turn quota-killed at 2h9m (Individual quota reached, resets 02:31 +07) mid-Node-verification; implementation complete and orchestrator-verified green
- Model: gemini-4-carbon-high | Assigned: 2026-12-15 04:41:00 +0700 | Status: active | Rationale: resume the same conversation for the review-driven fix round; quota window reset

Resume in /Users/sto/workspace/datomworld-yinvm-mob-agy. Your patch passed the independent
review's §3 inspection (no escaping transients, multi-shot safe, step1 untouched) and the
orchestrator's gates — but the review found four items to fix. The orchestrator also confirmed
your JVM "regression" is a JIT artifact: with -XX:-DontCompileHugeMethods your register W1 runs
149.1 ms (vs 706.3 interpreted, baseline 592.3) — your loop design is the fastest measured; it
just exceeds HotSpot's 8000-bytecode HugeMethodLimit as a single method.

## Fixes required (all in src/cljc/yin/vm/debruijn/register.cljc, src/cljc/yin/vm/debruijn/stack.cljc, test/yin/vm/debruijn/transient_boundary_test.cljc)

1. **Split the hot loops below HugeMethodLimit.** The register loop is a 326-line single method,
   the stack loop 338 lines; HotSpot refuses to JIT them (evidence: register W1 706.3 ms
   interpreted → 149.1 ms with -XX:-DontCompileHugeMethods). Restructure so the dispatched
   method is comfortably below the 8000-bytecode limit: split the opcode `case` arms into
   small helper fns (grouped per opcode family, taking the live locals as arguments and
   returning the updated locals as one value). Keep the helpers allocation-free on hot paths —
   the win must survive the refactor. Do NOT change the boundary semantics.
2. **GC predicate unification (review P2).** The loop's gc-roots guard is a hand-copied
   predicate reading stale `state` fields while `engine/handle-effect` runs (register.cljc
   998-1003/1248-1260/1616-1618, stack.cljc 966-971/1221-1235 vs engine.cljc 2704-2714).
   Add one shared `engine/allocation-collects?`-style predicate used by `count-allocation` and
   BOTH kernels, plus a comment at the loop entry stating the stale-field contract.
3. **Restore dedup (review P3).** Two live implementations of each restore protocol
   (register.cljc 490 vs 1125, stack.cljc 528 vs 1066): make the originals delegate to the hot
   versions (or add an equivalence test asserting they agree). Same for `hot-image-id` /
   `hot-body-of-pc` duplicating existing helpers.
4. **Test additions (review P3) in transient_boundary_test.cljc:** per-fuel snapshot equality
   against stepping at fuel 1, 2, 3, 50; :park → :resume round-trip; tail host-fn
   :return-result park/resume; the FFI two-step; a require that parks through the lazy builder.

## Verify (foreground, explicit timeouts, laptop-legal individual namespaces only)

JVM: clojure -M:test -n yin.vm.debruijn-test / yin.vm.debruijn.register-test /
yin.vm.debruijn.stack-test / yin.vm.debruijn.stack-effects-test /
yin.vm.debruijn.stack-parity-test / yin.vm.parity-test / yin.vm.continuation-invoke-test /
yin.vm.store-write-audit-test / yin.vm.debruijn.transient-boundary-test
Harness probes with the fuel slicers ENGAGED (the review found the default verify left run-fuel
unexercised):
clojure -Sdeps '{:aliases {:local-bench {:extra-paths ["test"]}}}' -M:local-bench -m yin.vm.bench-runner register verify
clojure -Sdeps '{:aliases {:local-bench {:extra-paths ["test"]}}}' -M:local-bench -m yin.vm.bench-runner stack verify
Node (bb build:yin-repl-node once, then): node target/node-tests.js --test=yin.vm.debruijn.register-test ; --test=yin.vm.debruijn.stack-effects-test
No timed sweeps (orchestrator owns them). No commits/pushes.

## Deliverables

- Updated src files + test file (uncommitted).
- Regenerate: git diff -- src/cljc/yin/vm/debruijn/register.cljc src/cljc/yin/vm/debruijn/stack.cljc test/yin/vm/debruijn/transient_boundary_test.cljc > collab/yin-vm/1797261830000-engineer-transient-boundary-mob.agy.candidate.patch
- Append a fix-round-1 section to collab/yin-vm/1797261830000-engineer-transient-boundary-mob.agy.findings.md (per-fix what/why, verbatim test results).
- Final response begins Completed-GMT / Completed-Local. No invented results.
