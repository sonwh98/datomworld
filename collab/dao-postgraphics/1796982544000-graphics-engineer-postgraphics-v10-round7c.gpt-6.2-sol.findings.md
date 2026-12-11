Completed-GMT: 2026-12-11 09:52:11 GMT  
Completed-Local: 2026-12-11 16:52:11 Asia/Ho_Chi_Minh

Canvas2D now rejects invalid circle radii before blitting. The painter is unchanged. Lowering implements the check inline, so the preflight repeats the same condition and message.

```clojure
(when (and (#{:draw/fill-circle :draw/stroke-circle} kind)
           (not (and (v/finite-number? (:radius op)) (> (:radius op) 0.0))))
  (v/reject! (str kind " :radius must be > 0")))
```

`submit-software-refuses-invalid-circle-radius-before-blitting` covers NaN, positive infinity, zero, and a negative radius for both circle kinds. Each case asserts `:validation-failure` and an unchanged canvas call log.

| Verification | Result |
|---|---|
| `git diff --check` | Passed |
| `git diff --quiet -- native/; echo $?` | `0` |
| `git diff --quiet 4148cad9 -- assets/shaders/simple_mesh.shaderbundle; echo $?` | `0` |
| Requested `cljstyle check` | Passed |
| Requested `clj -M:kondo --lint` | 0 errors, 0 warnings |
| `bb test:sub:cljs dao.postgraphics` | 17 namespaces, 405 tests, 53,486 assertions, 0 failures, 0 errors |
| Headless Chrome, both browser test namespaces | 53 tests, 343 assertions, all passed |

**Files changed**

- [src/cljs/dao/postgraphics/web/canvas.cljs](/Users/sto/workspace/wt-postgraphics-v10-mergefix/src/cljs/dao/postgraphics/web/canvas.cljs:424)
- [test/dao/postgraphics/web/canvas_test.cljs](/Users/sto/workspace/wt-postgraphics-v10-mergefix/test/dao/postgraphics/web/canvas_test.cljs:509)

---
Session-ID: codex thread 01a26314-55cd-7963-aa67-57ca83433e0f
Usage: {"input_tokens": 62907500, "cached_input_tokens": 61948928, "cache_write_input_tokens": 0, "output_tokens": 90125, "reasoning_output_tokens": 20897}
