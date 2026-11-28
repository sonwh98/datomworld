# yin.repl 25F attribution

Head: `cc36015333de24a5c4a57a912c9e0d37e2c62312` (`origin/master` at start). Branch: `fix/yinrepl-25f`. Fresh `bb gen:antlr` succeeded at both heads. The exact requested three-namespace command at head returned **rc 1, 85 tests, 1204 assertions, 33 failures, 0 errors**. On `bab7640f`, the same command returned **rc 0, 85 tests, 1204 assertions, 0 failures, 0 errors**. Both include slow tests; the extra eight failures below were absent from the supplied quick-shard record.

| Original test location | Instances | Classification | Evidence / change |
|---|---:|---|---|
| query_test.cljc:137 | 8 | (a) stale golden | Body name symbols in result sets render quoted. |
| query_test.cljc:285 | 4 | (a) stale golden | `#{[inc]}` becomes `#{['inc]}`. |
| ast_query_e2e_test.cljc:97 | 4 | (a) stale golden | Join succeeds; only `i` display changes. |
| ast_query_e2e_test.cljc:247,258 | 8 | (a) stale golden | `+` displays as `['+]`; reset/vm absence assertions were updated too to prevent false positives. |
| dht_test.cljc:975 | 1 | (a) stale golden | Plain query contains `[4242]`; compare its REPL-formatted value instead of `pr-str`. |
| ast_query_e2e_test.cljc:508 | 4 | (a) stale golden | Additional full-run row: same `+` formatting. |
| query_test.cljc:594 | 4 | (a) stale golden | Additional full-run row: compare symbol row to REPL display. |

Contract/causality: `src/cljc/yin/repl.cljc:618-630` applies quoting to unquoted symbols recursively in vectors and sets; `:646-651` uses that transformation for `format-value`. `test/yin/repl_test.cljc:795-800,810-813` illustrates quoted-form and symbol display expectations. The set traversal was introduced by `a0329ed9` in `src/cljc/yin/repl.cljc`; `bab7640f` has the same symbol and vector rendering but no set traversal. This identifies the display change rather than a query or descriptor pin change; no claim is made that the bisect ran at every intervening commit.

The DHT test explicitly uses an in-process mesh (`test/yin/repl/dht_test.cljc:12-16,924-938`); it neither launches nor requires the standalone `dao.jing.dht.peer` CLI. No peer build step is needed for this test. The failure is rendering, not a missing peer setup.

## Verification

- Unmodified head, individual namespace runs: `yin.repl.query-test`: rc 1, 25 tests / 400 assertions / 16 failures / 0 errors; `yin.repl.ast-query-e2e-test`: rc 1, 10 / 232 / 16 / 0; `yin.repl.dht-test`: rc 1, 50 / 572 / 1 / 0.
- After edits: `clojure -M:test -n yin.repl.query-test`: rc 0, 25 tests / 400 assertions; `clojure -M:test -n yin.repl.ast-query-e2e-test`: rc 0, 10 / 232. `clojure -M:test -n yin.repl.dht-test -v yin.repl.dht-test/the-repl-queries-a-remote-index-through-the-same-plain-path`: rc 0, 1 / 10. All had zero failures and errors.
- `clojure -M:kondo --lint` on all three edited test files: rc 0, 0 errors, 0 warnings. `git diff --check`: clean.
- An intermediate query namespace run started before the additional :594 expectation was corrected returned rc 1 (four :594 failures); the targeted rerun and final full namespace rerun above both passed.

## Unmodified head failure output (verbatim)

```text
FAIL in (reset-and-vm-selection-clear-ast-relations-fresh-eval-repopulates) (ast_query_e2e_test.cljc:247)
:ast-walker
+ is present in $ast before reset
expected: (str/includes? before "[+]")
  actual: (not (str/includes? "#{['dao.space.query/q] ['+] ['require]}" "[+]"))

FAIL in (reset-and-vm-selection-clear-ast-relations-fresh-eval-repopulates) (ast_query_e2e_test.cljc:258)
:ast-walker
fresh evaluation repopulates the AST relations
expected: (str/includes? repop "[+]")
  actual: (not (str/includes? "#{['dao.space.query/q] ['+] ['require]}" "[+]"))

FAIL in (reset-and-vm-selection-clear-ast-relations-fresh-eval-repopulates) (ast_query_e2e_test.cljc:247)
:semantic
+ is present in $ast before reset
expected: (str/includes? before "[+]")
  actual: (not (str/includes? "#{['dao.space.query/q] ['+] ['require]}" "[+]"))

FAIL in (reset-and-vm-selection-clear-ast-relations-fresh-eval-repopulates) (ast_query_e2e_test.cljc:258)
:semantic
fresh evaluation repopulates the AST relations
expected: (str/includes? repop "[+]")
  actual: (not (str/includes? "#{['dao.space.query/q] ['+] ['require]}" "[+]"))

FAIL in (reset-and-vm-selection-clear-ast-relations-fresh-eval-repopulates) (ast_query_e2e_test.cljc:247)
:stack
+ is present in $ast before reset
expected: (str/includes? before "[+]")
  actual: (not (str/includes? "#{['dao.space.query/q] ['+] ['require]}" "[+]"))

FAIL in (reset-and-vm-selection-clear-ast-relations-fresh-eval-repopulates) (ast_query_e2e_test.cljc:258)
:stack
fresh evaluation repopulates the AST relations
expected: (str/includes? repop "[+]")
  actual: (not (str/includes? "#{['dao.space.query/q] ['+] ['require]}" "[+]"))

FAIL in (reset-and-vm-selection-clear-ast-relations-fresh-eval-repopulates) (ast_query_e2e_test.cljc:247)
:register
+ is present in $ast before reset
expected: (str/includes? before "[+]")
  actual: (not (str/includes? "#{['dao.space.query/q] ['+] ['require]}" "[+]"))

FAIL in (reset-and-vm-selection-clear-ast-relations-fresh-eval-repopulates) (ast_query_e2e_test.cljc:258)
:register
fresh evaluation repopulates the AST relations
expected: (str/includes? repop "[+]")
  actual: (not (str/includes? "#{['dao.space.query/q] ['+] ['require]}" "[+]"))

FAIL in (join-dollar-ast-and-occ-via-yin-address) (ast_query_e2e_test.cljc:97)
:ast-walker
the variable i in $ joins to $ast and $occ via its :yin/address
expected: (= (pr-str (quote #{[i [[3 1] 3 [3 0]]]})) res)
  actual: (not (= "#{[i [[3 1] 3 [3 0]]]}" "#{['i [[3 1] 3 [3 0]]]}"))

FAIL in (join-dollar-ast-and-occ-via-yin-address) (ast_query_e2e_test.cljc:97)
:semantic
the variable i in $ joins to $ast and $occ via its :yin/address
expected: (= (pr-str (quote #{[i [[3 1] 3 [3 0]]]})) res)
  actual: (not (= "#{[i [[3 1] 3 [3 0]]]}" "#{['i [[3 1] 3 [3 0]]]}"))

FAIL in (join-dollar-ast-and-occ-via-yin-address) (ast_query_e2e_test.cljc:97)
:stack
the variable i in $ joins to $ast and $occ via its :yin/address
expected: (= (pr-str (quote #{[i [[3 1] 3 [3 0]]]})) res)
  actual: (not (= "#{[i [[3 1] 3 [3 0]]]}" "#{['i [[3 1] 3 [3 0]]]}"))

FAIL in (join-dollar-ast-and-occ-via-yin-address) (ast_query_e2e_test.cljc:97)
:register
the variable i in $ joins to $ast and $occ via its :yin/address
expected: (= (pr-str (quote #{[i [[3 1] 3 [3 0]]]})) res)
  actual: (not (= "#{[i [[3 1] 3 [3 0]]]}" "#{['i [[3 1] 3 [3 0]]]}"))

FAIL in (vector-and-map-forms-arity-errors-and-result-limits) (ast_query_e2e_test.cljc:508)
:ast-walker
the variable + is returned in the answer
expected: (str/includes? vec-res "[+]")
  actual: (not (str/includes? "#{['dao.space.query/q] ['+] ['require]}" "[+]"))

FAIL in (vector-and-map-forms-arity-errors-and-result-limits) (ast_query_e2e_test.cljc:508)
:semantic
the variable + is returned in the answer
expected: (str/includes? vec-res "[+]")
  actual: (not (str/includes? "#{['dao.space.query/q] ['+] ['require]}" "[+]"))

FAIL in (vector-and-map-forms-arity-errors-and-result-limits) (ast_query_e2e_test.cljc:508)
:stack
the variable + is returned in the answer
expected: (str/includes? vec-res "[+]")
  actual: (not (str/includes? "#{['dao.space.query/q] ['+] ['require]}" "[+]"))

FAIL in (vector-and-map-forms-arity-errors-and-result-limits) (ast_query_e2e_test.cljc:508)
:register
the variable + is returned in the answer
expected: (str/includes? vec-res "[+]")
  actual: (not (str/includes? "#{['dao.space.query/q] ['+] ['require]}" "[+]"))

Testing yin.repl.dht-test

FAIL in (the-repl-queries-a-remote-index-through-the-same-plain-path) (dht_test.cljc:975)
the host function answers exactly what the plain path does
expected: (= (pr-str expected) answer)
  actual: (not (= "#{[answer] [4242]}" "#{[4242] ['answer]}"))

Testing yin.repl.query-test

FAIL in (a-collection-binding-walks-the-operands-vector) (query_test.cljc:285)
:ast-walker
the literal operands of yin/def, one binding per operand
expected: (= "#{[inc]}" literals)
  actual: (not (= "#{[inc]}" "#{['inc]}"))

FAIL in (a-collection-binding-walks-the-operands-vector) (query_test.cljc:285)
:semantic
the literal operands of yin/def, one binding per operand
expected: (= "#{[inc]}" literals)
  actual: (not (= "#{[inc]}" "#{['inc]}"))

FAIL in (a-collection-binding-walks-the-operands-vector) (query_test.cljc:285)
:stack
the literal operands of yin/def, one binding per operand
expected: (= "#{[inc]}" literals)
  actual: (not (= "#{[inc]}" "#{['inc]}"))

FAIL in (a-collection-binding-walks-the-operands-vector) (query_test.cljc:285)
:register
the literal operands of yin/def, one binding per operand
expected: (= "#{[inc]}" literals)
  actual: (not (= "#{[inc]}" "#{['inc]}"))

FAIL in (ast-and-occ-are-supplied-when-named-in-in) (query_test.cljc:594)
:ast-walker
the variable rows of (defn inc ...) are $ast rows
expected: (every? (fn* [p1__47104#] (str/includes? names (pr-str [p1__47104#]))) (quote [yin/def + i]))
  actual: (not (every? #object[yin.repl.query_test$fn__47105$fn__47106$fn__47147$fn__47154$fn__47155 0x60ab538f "yin.repl.query_test$fn__47105$fn__47106$fn__47147$fn__47154$fn__47155@60ab538f"] [yin/def + i]))

FAIL in (ast-and-occ-are-supplied-when-named-in-in) (query_test.cljc:594)
:semantic
the variable rows of (defn inc ...) are $ast rows
expected: (every? (fn* [p1__47104#] (str/includes? names (pr-str [p1__47104#]))) (quote [yin/def + i]))
  actual: (not (every? #object[yin.repl.query_test$fn__47105$fn__47106$fn__47147$fn__47154$fn__47155 0x6d1351b1 "yin.repl.query_test$fn__47105$fn__47106$fn__47147$fn__47154$fn__47155@6d1351b1"] [yin/def + i]))

FAIL in (ast-and-occ-are-supplied-when-named-in-in) (query_test.cljc:594)
:stack
the variable rows of (defn inc ...) are $ast rows
expected: (every? (fn* [p1__47104#] (str/includes? names (pr-str [p1__47104#]))) (quote [yin/def + i]))
  actual: (not (every? #object[yin.repl.query_test$fn__47105$fn__47106$fn__47147$fn__47154$fn__47155 0x374ce2e9 "yin.repl.query_test$fn__47105$fn__47106$fn__47147$fn__47154$fn__47155@374ce2e9"] [yin/def + i]))

FAIL in (ast-and-occ-are-supplied-when-named-in-in) (query_test.cljc:594)
:register
the variable rows of (defn inc ...) are $ast rows
expected: (every? (fn* [p1__47104#] (str/includes? names (pr-str [p1__47104#]))) (quote [yin/def + i]))
  actual: (not (every? #object[yin.repl.query_test$fn__47105$fn__47106$fn__47147$fn__47154$fn__47155 0x68e1da8 "yin.repl.query_test$fn__47105$fn__47106$fn__47147$fn__47154$fn__47155@68e1da8"] [yin/def + i]))

FAIL in (a-def-is-queryable-by-its-name-and-facts) (query_test.cljc:137)
:memory :ast-walker
the definition's body facts are indexed
expected: (every? (fn* [p1__46013#] (str/includes? names p1__46013#)) ["[x]" "[+]" "[yin/def]"])
  actual: (not (every? #object[yin.repl.query_test$fn__46014$fn__46053$fn__46054$fn__46065$fn__46066 0x69a87036 "yin.repl.query_test$fn__46014$fn__46053$fn__46054$fn__46065$fn__46066@69a87036"] ["[x]" "[+]" "[yin/def]"]))

FAIL in (a-def-is-queryable-by-its-name-and-facts) (query_test.cljc:137)
:memory :semantic
the definition's body facts are indexed
expected: (every? (fn* [p1__46013#] (str/includes? names p1__46013#)) ["[x]" "[+]" "[yin/def]"])
  actual: (not (every? #object[yin.repl.query_test$fn__46014$fn__46053$fn__46054$fn__46065$fn__46066 0xc9220f7 "yin.repl.query_test$fn__46014$fn__46053$fn__46054$fn__46065$fn__46066@c9220f7"] ["[x]" "[+]" "[yin/def]"]))

FAIL in (a-def-is-queryable-by-its-name-and-facts) (query_test.cljc:137)
:memory :stack
the definition's body facts are indexed
expected: (every? (fn* [p1__46013#] (str/includes? names p1__46013#)) ["[x]" "[+]" "[yin/def]"])
  actual: (not (every? #object[yin.repl.query_test$fn__46014$fn__46053$fn__46054$fn__46065$fn__46066 0x53477143 "yin.repl.query_test$fn__46014$fn__46053$fn__46054$fn__46065$fn__46066@53477143"] ["[x]" "[+]" "[yin/def]"]))

FAIL in (a-def-is-queryable-by-its-name-and-facts) (query_test.cljc:137)
:memory :register
the definition's body facts are indexed
expected: (every? (fn* [p1__46013#] (str/includes? names p1__46013#)) ["[x]" "[+]" "[yin/def]"])
  actual: (not (every? #object[yin.repl.query_test$fn__46014$fn__46053$fn__46054$fn__46065$fn__46066 0x861f5ed "yin.repl.query_test$fn__46014$fn__46053$fn__46054$fn__46065$fn__46066@861f5ed"] ["[x]" "[+]" "[yin/def]"]))

FAIL in (a-def-is-queryable-by-its-name-and-facts) (query_test.cljc:137)
:file :ast-walker
the definition's body facts are indexed
expected: (every? (fn* [p1__46013#] (str/includes? names p1__46013#)) ["[x]" "[+]" "[yin/def]"])
  actual: (not (every? #object[yin.repl.query_test$fn__46014$fn__46053$fn__46054$fn__46065$fn__46066 0x68d3fd3c "yin.repl.query_test$fn__46014$fn__46053$fn__46054$fn__46065$fn__46066@68d3fd3c"] ["[x]" "[+]" "[yin/def]"]))

FAIL in (a-def-is-queryable-by-its-name-and-facts) (query_test.cljc:137)
:file :semantic
the definition's body facts are indexed
expected: (every? (fn* [p1__46013#] (str/includes? names p1__46013#)) ["[x]" "[+]" "[yin/def]"])
  actual: (not (every? #object[yin.repl.query_test$fn__46014$fn__46053$fn__46054$fn__46065$fn__46066 0x4a9107d3 "yin.repl.query_test$fn__46014$fn__46053$fn__46054$fn__46065$fn__46066@4a9107d3"] ["[x]" "[+]" "[yin/def]"]))

FAIL in (a-def-is-queryable-by-its-name-and-facts) (query_test.cljc:137)
:file :stack
the definition's body facts are indexed
expected: (every? (fn* [p1__46013#] (str/includes? names p1__46013#)) ["[x]" "[+]" "[yin/def]"])
  actual: (not (every? #object[yin.repl.query_test$fn__46014$fn__46053$fn__46054$fn__46065$fn__46066 0x46801240 "yin.repl.query_test$fn__46014$fn__46053$fn__46054$fn__46065$fn__46066@46801240"] ["[x]" "[+]" "[yin/def]"]))

FAIL in (a-def-is-queryable-by-its-name-and-facts) (query_test.cljc:137)
:file :register
the definition's body facts are indexed
expected: (every? (fn* [p1__46013#] (str/includes? names p1__46013#)) ["[x]" "[+]" "[yin/def]"])
  actual: (not (every? #object[yin.repl.query_test$fn__46014$fn__46053$fn__46054$fn__46065$fn__46066 0x48ba4ffb "yin.repl.query_test$fn__46014$fn__46053$fn__46054$fn__46065$fn__46066@48ba4ffb"] ["[x]" "[+]" "[yin/def]"]))
```
