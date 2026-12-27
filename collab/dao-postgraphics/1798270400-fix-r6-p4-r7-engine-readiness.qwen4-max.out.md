Fixed. **Exact change — `test/dao/engine_test.cljc`, the failed-readback retry block (~line 1674):**

```clojure
;; before
          _ (is (some? (mock-fact traces1 :dao.nao.wgpu/readback-failed)))
;; after
          _ (is (some? (mock-fact traces1 :dao.nao.wgpu/execution-failed)))
```
(plus a 3-line comment explaining why, and a reworded comment above the `apply-result-fact` call).

**Why this event:** `{:submit :reject}` emits `dispatched → execution-failed → completed → readback-failed`. The `execution-failed` puts the readback pending in `:failed` *before* `:submitted` (so no `:unmap` blocker). On the certified prefix, `settle-prefix` retires it and `settle-readback`'s `(= :failed status)` branch calls `retire-readback-staging`, dissoc-ing the pending — so the trailing `readback-failed` evidence finds no pending and is inert. The terminal fact that actually surfaces is `:dao.nao.wgpu/execution-failed` (`:reason :validation`). The no-`:refused` assertion (1675–1676) remains valid.

**`:status` at the `apply-result-fact` call: deliberately unchanged (`:dao.nao.wgpu/readback-failed`).** The compute *pass* submitted successfully and committed `buf/b` at `[2 0]`; the host correlates the rejected readback to the engine as a post-submission readback failure, which is exactly what triggers the P1 #2 revision reconciliation. Switching it to `:execution-failed` would take the pre-submission path (no revision advance) and make the fresh retry hit `:stale`, defeating the regression. The new comment documents this correlation.

No commits/merges/pushes. Gate not executed here — please re-run:
```
clojure -M:test -n dao.engine-test
clojure -M:kondo --lint src/cljc/dao/engine.cljc test/dao/engine_test.cljc
cljstyle check src/cljc/dao/engine.cljc test/dao/engine_test.cljc
```
This was the last failing assertion (531/532); the suite should now be fully green, pending your gate. Send any remaining output and I'll fix from it.
