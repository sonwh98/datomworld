Created-GMT: 2026-12-28 18:25:53 GMT
Created-Local: 2026-12-29 01:25:53 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)

# Task: `star3-2e` — Transactional `dao.gui.text` Edit Coalescing, `DocumentFilter` & `NavigationFilter`

Role: Compiler & UI Engineer

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-29 01:25:53 +07 | Status: active | Rationale: Implement `star3-2e` (Gate G5) in `src/cljc/dao/gui/text.cljc` and `test/dao/gui/text_test.cljc` (strictly disjoint from concurrent `star3-2b`, `star3-2d`, `yang-html-1`).

## Authorities (Read First)

- `docs/design/datom.world.md` & `docs/design/datom.world.abi.md`
- `docs/design/dao.star.v3.md` (§2.3 Text editing, §5 `star3-2e`, Gate G5)
- `docs/design/dao.gui.v2.md` (§4 transactional `dao.gui.text`)
- Existing source:
  - `src/cljc/dao/gui/text.cljc`
  - Any existing tests referencing `dao.gui.text` (find via `git grep "dao\.gui\.text"`)

## Working Directory & Bounded File Ownership

Work strictly inside `/Users/sto/workspace/datomworld-star3-2e` (branch `feat/star3-2e-text-editing` off `master@3ab8f67fe`).
- **Authorized files to create/edit:**
  - `src/cljc/dao/gui/text.cljc`
  - `test/dao/gui/text_test.cljc` (new)
- **Do NOT touch:** `src/cljc/dao/gui/layout*`, `src/cljc/yang/gui.cljc`, `src/cljc/yang/html.cljc`, `native/jolt-wgpu/`.
- **Preserve backward compatibility** with existing `dao.gui.text` callers/tests!
- **Do NOT** run `git commit`, `git push`, or `git merge`.

## Requirements (`dao.star.v3.md` §2.3 & Gate G5)

1. **Explicit Editing Transaction Pipeline (`src/cljc/dao/gui/text.cljc`):**
   - Pipeline order: proposed edit or navigation → `DocumentFilter` / `NavigationFilter` → accepted canonical transition → undo-group update → paragraph invalidation metadata (earliest affected scalar offset for incremental greedy reflow!).
   - **`DocumentFilter` (declarative policy map or admitted pure function — NEVER stored as a host callback in editor state!):**
     - Supports declarative rules (e.g., `{:kind :digits-only}`, `{:kind :max-length :max n}`, `{:kind :allowed-chars :chars ...}`, or pure predicate/transform passed as an argument at step time) that accept, reject, or transform a proposed replacement before commitment.
     - Rejected edits leave committed `:value`, `:selection`, `:undo-stack`, and `:redo-stack` completely unchanged.
   - **`NavigationFilter` (declarative policy or pure argument function — never stored in state):**
     - Accepts or adjusts proposed `[anchor focus]` changes (pointer selection and keyboard movement), e.g., preventing entry into a protected scalar range `[start end)`.
   - **Edit Coalescing & Undo-Group Boundaries:**
     - Adjacent same-direction insertions (typing a word) or adjacent same-direction deletions (consecutive backspaces or consecutive forward-deletes) coalesce into **one** semantic `:undo-stack` entry preserving the earliest undo snapshot.
     - Explicit group breaks (starting a fresh undo entry): `:paste` (preserving clipboard origin so paste never merges into typing!), `:cut`, newline (`\n`), explicit selection movement, replacing a non-empty selection, deletion-direction reversal (`:backspace` ↔ `:delete-forward`), IME composition commit, `:undo`/`:redo`, and `:focus-lost`.
   - **IME Preedit & Composition:**
     - Live IME `:preedit` updates remain provisional and push **zero** `:undo-stack` entries.
     - Composition commit creates **one** undo entry (and passes through `DocumentFilter`).
     - Focus loss / cancel clears `:preedit` cleanly without synthesizing commits.
   - **Unicode Scalar Coordinates & Incremental Invalidation:**
     - Retain Unicode scalar offsets as canonical logical coordinates; return `:invalidated-from <scalar-offset>` on every accepted text transition so downstream incremental greedy line-breakers know the exact earliest affected offset.
2. **Purity & Four-Runtime Portability:**
   - Pure persistent `.cljc`, `:cljd` before `:jolt`/`:cljs`/`:clj`, zero `array-map`, zero callbacks stored in state, zero hidden mutable state, clean `defn-` private hygiene.
3. **Gate G5 Tests (`test/dao/gui/text_test.cljc`):**
   - Typing a word (`"h"`, `"e"`, `"l"`, `"l"`, `"o"`) produces **1** undo entry; undo restores `""`.
   - Every declared break boundary (`:paste`, `:cut`, `\n`, selection move, selection replacement, backspace↔delete reversal, IME commit, undo/redo, focus-lost) starts a distinct undo group.
   - Declarative numeric `DocumentFilter` rejects non-digits pre-commit leaving text, selection, and undo/redo stacks untouched.
   - Declarative `NavigationFilter` prevents caret/selection from entering a protected range.
   - IME preedit pushes 0 undo entries; composition commit pushes 1 entry; cancel/focus-lost clears preedit without committing.
   - Verify `:invalidated-from` tracks the earliest affected scalar offset accurately (so preceding lines remain frozen).

## Verification (Foreground Only)

Run and report exact outputs:
- `clojure -M:test -n dao.gui.text-test` (plus any existing test namespaces that require `dao.gui.text`)
- `git diff --check` and `git status --short`

Begin your final response with:
```text
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: codex
Session-ID: <exact thread_id if known>
```
