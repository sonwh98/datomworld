# R8 Fix Prompt: `yang-html-1` — Replace Executable `::verified-ref` with Non-Executable `deftype`

Codex (`gpt-6.2-sol`) verified the surface fix and found **1 single remaining item** in `collab/dao-star/1798581016000-reviewer-yang-html-1-r7.gpt-6.2-sol.findings.md`:

- **MAJOR — Extent admission must NEVER execute caller-supplied code (`html.cljc:937, 947`):**
  - Remove `::verified-ref` and `make-verified-ref` completely! Never call `(fn? ...)` or invoke any value from an incoming extent-index map during admission.
  - Instead, define an immutable, non-associative, non-executable `deftype`:
    ```clojure
    (deftype VerifiedExtentToken [seal tree cnt total])
    ```
    (with `verified-extent-seal` kept `^:private` and never invoked).
  - In `build-extent-index` / `update-extent-index` / `admit-extent-index`, attach `::verified-token (->VerifiedExtentToken verified-extent-seal tree cnt total)`.
  - In `verified-extent-match?`, check purely via non-executable type + field checks:
    ```clojure
    (let [tok (::verified-token idx)]
      (and (instance? VerifiedExtentToken tok)
           (identical? (.-seal ^VerifiedExtentToken tok) verified-extent-seal)
           (identical? (:tree idx) (.-tree ^VerifiedExtentToken tok))
           (= (:count idx) (.-cnt ^VerifiedExtentToken tok))
           (= (:total idx) (.-total ^VerifiedExtentToken tok))))
    ```
    (Ensure `^VerifiedExtentToken` hints or portable field access work cleanly across `:cljd`, `:jolt`, `:cljs`, and `:clj` — check how `deftype` fields are accessed in `src/cljc/yin/vm/effect.cljc` or `src/cljc/yin/vm/values.cljc` so Jolt, CLJS, CLJD, and JVM all compile and run cleanly!).
  - Add a regression test passing a caller-supplied function (with a side-effect counter/flag or throwing function) as `::verified-token` (and `::verified-ref`) in an extent index map and asserting it is **NEVER invoked** (counter remains `0`).

## Verification Requirements
1. Run `clojure -M:test -n yang.html-test` (0 failures, 0 errors).
2. Run `git diff --check` (exit 0).
3. Keep changes strictly in `src/cljc/yang/html.cljc` and `test/yang/html_test.cljc`.
4. Report exact test counts.
