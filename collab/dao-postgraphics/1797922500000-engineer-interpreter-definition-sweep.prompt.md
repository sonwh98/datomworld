Created-GMT: 2026-12-22 07:40:00 GMT
Created-Local: 2026-12-22 14:40:00 +07
Coding-Agent: codex
Session-ID: pending

# Task: Define "interpreter" exactly and align every use across docs/ + public/ (.md, .blog, .chp)

Role: Documentation Engineer

## Owner directive
"Interpreter" is mentioned across all design docs and site content but never defined exactly. We now HAVE the exact definition (ratified spec A9 + owner statement). Sweep and align.

## THE EXACT DEFINITION (canonical text — add to docs/design/dao.stream.flow.v2.md near A9, and cross-reference it from docs/design/dao.stream.md and AGENTS.md/datom.world.md if a glossary exists)

> **An interpreter is a curried function.** Applied to a value it answers a value. A
> partially-applied n-ary function is an interpreter for its remaining argument. Placed in a
> pipe, an interpreter interprets a dao.stream: flow delivers each value of the stream to it
> and publishes the state the pipe reaches at settlement. That final state is interpreted as
> an algebraic effect only at the boundary (never inside flow or pipe). Returning nil drops
> the value (filter form). Stateful or aggregating interpreters take the declared reducer
> form `(state, item) → {state, emit}` as the escape hatch (A9); control items (:seal,
> :complete) are visible only to reducer-form interpreters.
> Instances: `inc` is an interpreter; a partially-applied parser awaiting its input is one;
> the Jolt runtime is one (program → state → input → next state + boundary effects) — the
> runtime executes interpreters; it is not a different concept.

## Sweep rules (204 files / ~1582 occurrences under docs/ and public/ with --include="*.md" --include="*.blog" --include="*.chp")
1. Grep every occurrence; classify: (a) pipeline-stage sense → align to the definition (usually no change needed if consistent); (b) the Jolt RUNTIME sense ("the interpreter executes the program") → keep the term but, where the surrounding sentence is ambiguous, disambiguate as "the Jolt interpreter (the runtime)" on first use per file — it IS an instance of the definition, so do NOT rename it; (c) loose/vague uses ("interpreter-specific", "interpreter boundary") → fine as-is (they refer to the definition now that one exists); (d) places that READ as defining interpreter differently → correct to the canonical definition or rephrase to avoid the collision.
2. Add the canonical definition ONCE (flow.v2.md) + short cross-references (one sentence + link) at: docs/design/dao.stream.md, docs/design/dao.postgraphics.v11.md §5.0 area (if it uses the term), AGENTS.md glossary if present. Do NOT paste the full definition everywhere.
3. Do NOT rewrite history, do NOT rename jolt, do NOT mass-replace words. The sweep is definitional alignment, not terminology replacement. Minimal diffs: aim for <60 changed lines total outside the definition insertion.
4. .blog/.chp files: same rules; these are website content — keep voice, don't restructure.

## Verify
- grep -ric "interpreter" before/after counts reported
- The definition appears exactly once in full (flow.v2.md) + short cross-refs
- git diff --stat (aim small); no code files touched

## Deliver
Commit on branch feat/interpreter-definition (worktree /Users/sto/workspace/datomworld-interp-def, create it); push; findings -> collab/dao-postgraphics/1797922500000-engineer-interpreter-definition-sweep.gpt-6.2-sol.findings.md (the classification table summary: counts per sense, files touched, notable fixes). NO master ops.
