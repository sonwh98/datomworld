# Fix round 7c — one alignment in the Canvas2D preflight: circle radius

You are the graphics engineer (`docs/agents/roles/graphics-engineer.md`) who did rounds 1 to 7b on this branch. In round 7 you added a circle-radius check to the `submit-software!` preflight. It does not match the rule that lowering applies, and it leaves one case open. This round aligns it. One small change.

## Where to work

- Worktree: `/Users/sto/workspace/wt-postgraphics-v10-mergefix`
- Branch: `fix/postgraphics-v10-merge-review`, HEAD `4148cad9`. Rounds 3 to 7b are uncommitted on top, plus one doc sentence by the orchestrator. Touch only `src/cljs/dao/postgraphics/web/canvas.cljs` and `test/dao/postgraphics/web/canvas_test.cljs`.

## Hard constraints

- Do not commit, stage, stash, reset, or otherwise touch git state. Do not edit files outside this worktree.
- Do not add, move or delete anything under `.jolt/`.
- Do not change `native/`, the shader sources, `assets/`, `bin/compile-shaders.sh`, or anything under `src/` except `web/canvas.cljs`.
- Do not change `lowering.cljc` or `validation.cljc`.
- Do not run the Dart lane or any Flutter or Chrome command that opens a window.

## What round 7 did, and what is off

The preflight in `submit-software!` has, for `:draw/fill-circle` and `:draw/stroke-circle`:

```clojure
(when (and (#{:draw/fill-circle :draw/stroke-circle} kind)
           (v/finite-number? (:radius op))
           (neg? (:radius op)))
  (v/reject! (str kind " :radius must be non-negative")))
```

Lowering's rule is at `src/cljc/dao/postgraphics/lowering.cljc`, around lines 538 and 539: the radius must be a finite number greater than `0.0`, and the message is `":radius must be > 0"`.

Two differences:

1. A non-finite radius passes the preflight, because `v/finite-number?` guards the rejection. The painter then calls `ctx.arc` with it, and the browser throws a DOM exception there, after the blit. That call is older than these rounds, so it is not the regression the finder found. It is still the property round 7 was written for: every refusal before `putImageData`.
2. A zero radius passes the Canvas2D preflight and is refused by lowering, so a direct submission and a lowered frame follow different rules.

## Required

1. Make the preflight apply lowering's rule for a circle radius: reject unless the radius is a finite number greater than `0.0`. Use the same condition, so the two cannot drift, if that is possible without changing `lowering.cljc`: for example by calling the same check that lowering calls, if it is a public function. If it is not public, repeat the condition and say so in the report.
2. Keep the rejection reason `:validation-failure`, as the other preflight rejections have it.
3. Do not change what the painter does.

## Tests

In `test/dao/postgraphics/web/canvas_test.cljs`, in the same style as `submit-software-refuses-negative-circle-radius-before-blitting`:

- a non-finite radius: `##NaN`, `##Inf`;
- a zero radius;
- and keep a negative one.

Each asserts the rejection reason and an unchanged canvas call log.

## Verification

Run these from the worktree and report real output. Put `export PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"` first.

1. `git diff --check`
2. `git diff --quiet -- native/; echo $?` — must print `0`.
3. `git diff --quiet 4148cad9 -- assets/shaders/simple_mesh.shaderbundle; echo $?` — must print `0`.
4. `cljstyle check src/cljs/dao/postgraphics test/dao/postgraphics/web`
5. `clj -M:kondo --lint src/cljs/dao/postgraphics test/dao/postgraphics/web`. No new warning.
6. `bb test:sub:cljs dao.postgraphics`. The baseline after round 7 is 17 namespaces, 405 tests, 0 failures.
7. Headless Chrome on the two browser test namespaces. The baseline after round 7 is 53 tests, 322 assertions, all passed.

## Report

Show the final radius lines of the preflight, say whether they call the same check as lowering, name the tests, and give the verification output. End with the files you changed in this round.
