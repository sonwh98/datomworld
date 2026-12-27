Fixed and re-verified by form count:

**Exact change — `src/cljc/dao/engine.cljc:1291`** (1 character):
```clojure
;; before
           [s events])))))
;; after
           [s events]))))))
```

**Cause:** when I removed the auto-`confirm-restore` `let` wrapper from `replay-from-checkpoint`, the tail needed to lose exactly one `)` (7 → 6); I wrote 5, leaving the `defn` opened at line 1250 unclosed — hence `EOF while reading, starting at line 1250`.

**Balance recount of the 3-arity body (lines 1266–1291):** the `recur` line's 7 closers end `into`/`->`/`recur`/inner-`if`/`let`/`if`/`let`; the 6 closers after `[s events]` now end `if-let` → `loop` → `if` → `let` → arity → `defn`. The 2-arity and all other edited forms (`submit-tick` gate, terminal-failure `cond->`, digest-gate `cond`, `switch-backend`) were re-checked and are balanced.

No commits/merges/pushes made. Gates still not executed here — please re-run:
```
clojure -M:test -n dao.engine-test
clojure -M:kondo --lint src/cljc/dao/engine.cljc test/dao/engine_test.cljc
cljstyle check src/cljc/dao/engine.cljc test/dao/engine_test.cljc
```
Send me any failing tests/lines and I'll fix from the output.
