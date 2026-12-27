Round-6 Lead System Architect read-only review of `feat/p4-r7-engine-readiness` in `/Users/sto/workspace/datomworld-p4-r7-readiness` against `f9a2075de`.
Do NOT edit any files.

Your Round-5 review (`collab/dao-postgraphics/1798328000-architect-review-r5-p4-r7-engine-readiness.codex.findings.md`) returned REJECT with P1-A closed and one remaining P1-B: "Unknown flag values still allow stale retries" (contains? accepts nil-valued keys; boolean conversions interpret nil as definite negative and any keyword as definite positive; four rows: readback validation-failed nil/false -> [1 0] stale; readback reject nil/false -> [1 0] stale; compute reject false/nil -> [1 0] stale; compute validation-failed :unknown/false -> [2 0] stale).

Fix applied (engine.cljc:974-992 definite-failure branch of apply-result-fact):
  resolved?    (or (not gpu?) (and (boolean? compute-submitted?) (boolean? write-failed?)))
  quarantine?  (and gpu? (or (not resolved?) write-failed?))
  custody'     (if quarantine? (quarantine-write-buffer ... :failed-write) (release-write-buffer ... (and gpu? compute-submitted?)))
Both WGPU evidence flags must be booleans; missing, nil and any other non-boolean value take the existing quarantine path (:failed-write + :halted-quarantine); the masking boolean wrappers were removed; :cpu failures still resolve regardless of evidence; boolean false still resolves. Docstring updated; dead :as fact binding removed.

Regression: new deftest `r7-regression-non-boolean-failure-evidence-quarantines` (engine_test.cljc:2087-2302, 253 assertions): 11 unknown-evidence rows (your four plus yes/false, 1/false, nil/nil, true/nil, false/"false", false/0, false/true control), each asserting quarantine with :failed-write, :halted-quarantine, revision stays [1 0], same-epoch reset refused, no same-epoch dispatch; recovery liveness via recover-device epoch 2 -> confirm-restore -> retry without :stale; 3 explicit-boolean controls (true/false twice, false/false); 4 CPU controls retryable. Against the unfixed engine 8 of 11 unknown-evidence rows failed (your four reproduced exactly).

Orchestrator verification:
- `clojure -M:test -n dao.engine-test`: 30 tests, 916 assertions, 0 failures, 0 errors (was 29/663 at R5).
- `clj-kondo` both files: 0 errors, 0 warnings; `cljstyle check` both files: exit 0; `git diff --check`: exit 0; `git diff --exit-code f9a2075de -- native/jolt-wgpu/`: exit 0.

Please inspect the diff vs f9a2075de (src/cljc/dao/engine.cljc, src/cljc/yang/postgraphics/wgpu/compute.cljc, test/dao/engine_test.cljc), independently verify P1-B is resolved with zero regressions (run your own adversarial probes — include the nil/false, false/nil, :unknown/false rows), and conclude with `COMMIT SIGN-OFF: APPROVE` or `COMMIT SIGN-OFF: REJECT`. Write findings to `collab/dao-postgraphics/1798333000-architect-review-r6-p4-r7-engine-readiness.codex.findings.md` (allowed; read-only otherwise).
