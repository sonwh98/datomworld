Fixed and verified. Report:

## The 1-line change

`test/datomworld/demo/earth_moon_host_test.cljc:1513`

```clojure
;; before
               interpret! (fn [h {:keys [op metrics]}]
;; after
               interpret! (fn interpret! [h {:keys [op metrics]}]
```

**Root cause:** my earlier claim that a `let` binding is visible inside its own `fn` body was wrong — `let` bindings are not in scope inside their own init expression (that's `letfn`/named-`fn` territory). The self-reference at line 1522 (`:interpret! interpret!` inside the attempted attach) now resolves via the named `fn`'s own name; the outer `:interpret! interpret!` in `open-connection` opts (line 1531) still resolves to the `let` binding. No delimiter change — only the name symbol inserted.

**Static verification (no shell in this session):** re-read of lines 1510–1535 confirms the named `fn` and both reference sites; grep shows exactly one `(fn interpret!` form. Swept the other new tests: the R3 `:on-reply` references `interpret!` from a *later* binding expression (legal — prior `let` bindings are visible there), and no other `fn` references its own binding name, so this was the only occurrence.

Re-run to confirm:

```sh
clojure -M:test -n datomworld.demo.earth-moon-host-test
clojure -M:test -n datomworld.demo.earth-moon-host-test \
  -v datomworld.demo.earth-moon-host-test/r4-handoff-busy-guard-and-cursor-holder-validation
```

No commits/merges/pushes; only the one test file touched.
