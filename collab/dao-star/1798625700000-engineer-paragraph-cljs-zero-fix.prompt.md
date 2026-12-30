Created-GMT: 2026-12-30 10:15:00 GMT
Created-Local: 2026-12-30 17:15:00 +07
Coding-Agent: glm
Session-ID: e859158a-c962-4e72-a164-a05aafb502b1
# Task: engineer-paragraph-cljs-zero-fix
Role: Engineer
Implementers:
- Model: glm-5.3 | Assigned: 1798625700000 | Status: active | Rationale: Fix cross-runtime +0.0 assertion in test/dao/gui/layout_paragraph_test.cljc:362 for CLJS compatibility

# Task: Fix CLJS `-0.0` Canonicalization Test Assertion in `test/dao/gui/layout_paragraph_test.cljc`

## Problem
During full CLJS/Node verification on `master@3bf3622c3`, `dao.gui.layout-paragraph-test` failed with 1 failure on ClojureScript/Node:

```
FAIL in (malformed-options-items-and-unavailable-shaping) (dao/gui/layout_paragraph_test.cljc:362:9)
expected: (= "0.0" (pr-str (:width line)))
  actual: (not (= "0.0" "0"))
```

On JVM, CLJD, and Jolt, `(pr-str 0.0)` returns `"0.0"`, whereas in JavaScript/ClojureScript, `(pr-str 0.0)` returns `"0"` (while `-0.0` is negative zero).

## Authorized Scope
- Edit ONLY `test/dao/gui/layout_paragraph_test.cljc` (around line 361–362).
- Do NOT touch any other file.

## Requirements
1. Replace the JVM-specific `(= "0.0" (pr-str (:width line)))` check with a portable IEEE-754 check that proves `(:width line)` is canonical positive zero (`+0.0`, NOT `-0.0`) across JVM, CLJS, CLJD, and Jolt:
   - e.g., `(is (== 0.0 (:width line)))` AND `(is (= ##Inf (/ 1.0 (:width line))))` (since `(/ 1.0 -0.0)` is `##-Inf` and `(/ 1.0 0.0)` is `##Inf` in IEEE-754 across all 4 runtimes; also confirm `(= 0.0 (:width line))` or `==` behaves identically across JVM/CLJS/CLJD/Jolt).
2. Run verification (FOREGROUND only, no backgrounding):
   - JVM: `bb test:clj -n dao.gui.layout-paragraph-test` (or `clojure -M:test -n dao.gui.layout-paragraph-test`)
   - Jolt: `bb test:jolt test/dao/gui/layout_paragraph_test.cljc` (if available; report exact command and result)
   - CLJS/Node: verify with `node target/node-tests.js --test=dao.gui.layout-paragraph-test` only if already compiled or via `bb` targeted CLJS check — DO NOT run the 90-minute full `shadow-cljs compile test` autorun!
3. Report exact diff and test results cleanly to stdout.
