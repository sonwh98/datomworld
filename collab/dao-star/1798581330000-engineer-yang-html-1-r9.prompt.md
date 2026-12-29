# R9 Fix Prompt: `yang-html-1` — Replace `deftype` Public Fields with Constructorless `reify` on Private Protocol

Codex (`gpt-6.2-sol`) verified R8's non-executable fix and found one subtle JVM loophole in `collab/dao-star/1798581257000-reviewer-yang-html-1-r8.gpt-6.2-sol.findings.md`:
- `deftype VerifiedExtentToken [seal tree cnt total]` exposes a public `->VerifiedExtentToken` constructor AND a readable `(.-seal tok)` field on the JVM, allowing someone to read `(.-seal tok)` from a real index and construct `(->VerifiedExtentToken (.-seal tok) bad-tree 5 100)`.

Fix this permanently in `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`:

1. **Remove `VerifiedExtentToken` `deftype` and `verified-extent-seal` completely.**
2. **Define a `^:private` protocol declared in `yang.html` and instantiate it ONLY via `reify` inside `make-verified-token`:**
   ```clojure
   (defprotocol ^:private IVerifiedExtent
     (-verified-extent-snapshot [this]))

   (defn- make-verified-token [tree cnt total]
     (reify IVerifiedExtent
       (-verified-extent-snapshot [_]
         {:tree tree :count cnt :total total})))
   ```
   - Zero public constructor (`->VerifiedExtentToken` does not exist).
   - Zero public fields (no `.-seal` to read).
   - Non-associative (cannot `assoc` new fields onto it).
   - Never executes caller-supplied functions (check `(satisfies? IVerifiedExtent tok)` BEFORE calling `(-verified-extent-snapshot tok)` — a caller-supplied `fn` does not satisfy `IVerifiedExtent` and is NEVER invoked).
   - Still bound to the exact `(tree, cnt, total)` via `(identical? (:tree idx) (:tree snap))`, `(= (:count idx) (:count snap))`, and `(sums-match? (:total idx) (:total snap))`.
3. **Update the regression test in `test/yang/html_test.cljc`:**
   - Test with a real token obtained from `(html/build-extent-index [20 20 20 20 20])`:
     - copying that real token onto a map with a malformed `:tree` (or tampered `:total` / `:count`) is rejected with `:yang.html/invalid-extent-index` and never throws `NullPointerException`;
     - attempting to `assoc` onto the real token fails;
     - passing a caller-supplied counting/throwing function as `::verified-token` never invokes it (`@fn-invocations == 0`).

## Verification Requirements
1. Run `clojure -M:test -n yang.html-test` (0 failures, 0 errors).
2. Run `git diff --check` (exit 0).
3. Keep changes strictly in `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`.
4. Report exact test counts.
