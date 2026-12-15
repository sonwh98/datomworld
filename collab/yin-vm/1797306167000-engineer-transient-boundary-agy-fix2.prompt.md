Created-GMT: 2026-12-15 03:42:47 GMT
Created-Local: 2026-12-15 10:42:47 +0700 (+07, Asia/Bangkok)

# Task: transient-boundary mob — agy lane fix round 2 (cljd pop! nil-root)
Role: Yin.VM Runtime Engineer

Implementers:
- Model: gemini-4-carbon-high | Assigned: 2026-12-15 10:42:47 +0700 | Status: active | Rationale: resume your conversation (ed7f62e0-962d-4a88-8051-1d9ce43956a0) — the remote cljd lane caught a portability defect in your register hot loop

Resume in /Users/sto/workspace/datomworld-yinvm-mob-agy. Your fix-1 patch passed JVM/Node/Dart
gates locally, but the REMOTE full cljd lane (jupiter, flutter-test runner) caught 3 failures,
all in yin.vm.heap-reclamation-test, all with this stack:

  type 'Null' is not a subtype of type 'VectorNode' in type cast
    lib/cljd-out/cljd/core.dart 44788:33   tv_ensure_editable
    lib/cljd-out/cljd/core.dart 17965:16   TransientVector.$_pop$BANG_$0
    lib/cljd-out/yin/vm/debruijn/register.dart 3646:15  run_active_continuation

1. a-loop-with-one-live-cell-keeps-the-heap-bounded-test [E] — the cast above
2. cell-heavy-programs-agree-at-every-threshold-test — register at threshold 1:
   (not (= :done [:thrown nil])) — the run threw (the same cast) instead of returning :done
3. two-runs-collect-identically-test [E] — same cast

Diagnosis to verify: ClojureDart's TransientVector.pop! cannot pop a transient whose backing
root is nil — i.e. a ONE-element transient vector (root nil, single tail slot). JVM and CLJS
handle this; CLJD casts the nil root and throws. The hot loop pops the register continuation
vector (k) on return; heap-reclamation programs with GC cell reclamation reach a 1-element k.
The stack kernel did not fail — check whether its pop sites differ and align if needed.

Fix in src/cljc/yin/vm/debruijn/register.cljc (and stack.cljc only if inspection shows the
same hazard): guard every pop! on the continuation vector — when (count k) <= 1, produce a
fresh empty transient/persistent vector instead of calling pop! on the nil-root state, keeping
the O(1) boundary behavior for all deeper vectors. Do not change boundary semantics.

Add a regression scenario to test/yin/vm/debruijn/transient_boundary_test.cljc: drive a
continuation that pops down through a 1-element k (heap-reclamation-style: allocate cells,
threshold 1) and assert equality against step1 at every step.

Verify (foreground, explicit timeouts):
- bb src/dev/cljd_agg.clj --only yin.vm.heap-reclamation-test   (the failing suite, local flutter)
- bb src/dev/cljd_agg.clj --only yin.vm.debruijn.transient-boundary-test
- clojure -M:test -n yin.vm.debruijn-test
- clojure -M:test -n yin.vm.heap-reclamation-test
- clojure -M:test -n yin.vm.debruijn.register-test
- the two bench-runner verify probes
Node is unaffected but re-run node --test=yin.vm.debruijn.register-test after the edit.

No timed sweeps. No commits. Regenerate
collab/yin-vm/1797261830000-engineer-transient-boundary-mob.agy.candidate.patch over the same
five files, append a fix-round-2 section to your findings file. Final response begins with
Completed-GMT / Completed-Local. No invented results.
