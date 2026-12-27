`clojure -M:test -n dao.engine-test` failed with a 1-character paren mismatch in `src/cljc/dao/engine.cljc`:
`Syntax error reading source at (dao/engine.cljc:1406:1). EOF while reading, starting at line 1250`
Check `replay-from-checkpoint` (lines 1250–1292) — there is 1 missing `)` at line 1291! Fix the paren balance and report the exact line change. Do NOT commit/merge/push.
