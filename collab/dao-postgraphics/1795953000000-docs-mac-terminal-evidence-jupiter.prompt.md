Created-GMT: 2026-11-30 00:45:00 GMT
Created-Local: 2026-11-30 01:45:00 +07
Coding-Agent: agy
Session-ID: pending (capture conversation_id)
# Task: author docs/demo/mac-terminal.md — the mac wGPU terminal build/run guide

Role: Docs engineer. This is a DOCS-ONLY task on a Linux host — you cannot run the mac
demos; do not try. The command verification evidence is SUPPLIED (captured from real mac
runs during this track) and is your source of truth.

## Working directory
Jupiter scratch clone ~/ci/datomworld-input, branch docs-terminal (origin/master
7c1d3d20 — includes everything: the three demos, the assets task, the resize support).

## Source of truth (READ FIRST)
collab/dao-postgraphics/1795953000000-docs-mac-terminal-evidence.md — the verified
command evidence with real captured outputs (bootstrap, dylib build, assets conversion,
all three demos with flags + summary lines, JVM suites, known issues/troubleshooting).

## Deliverable
docs/demo/mac-terminal.md (~150 lines, no marketing):
1. Prerequisites: mise trust; bb bootstrap:jolt; Rust/cargo; macOS + Metal; honest
   platform note (macOS-only demos today; Linux headless build support for CI; the
   agent-sandbox DNS caveat for bootstrap inside agent sandboxes — run bootstrap as
   the user, not inside the agent).
2. Build: bb build:jolt-wgpu (gitignored build/ — fresh clones MUST build first; the
   exact FFI error if forgotten); bb assets:earth-moon-rgba (one-time; sips macOS).
3. Run: the three demos, flags (--frames/--auto-close/--layout-mismatch/--headless/
   --resize-at), expected output summary lines FROM THE EVIDENCE.
4. Troubleshooting from the evidence: stale dylib after merges (the -6 W0a-convention
   error), missing assets (procedural fallback notice), locked-screen skip behavior
   (windowed demos skip/abort per the consecutive-skip cap; use --headless for machine
   gates), fresh-worktree prerequisite chain (bootstrap -> dylib -> bb build:jolt-native
   + antlr-gen for earth_moon).
5. One example expected-output block per demo, verbatim from the evidence.

Constraints: create ONLY docs/demo/mac-terminal.md. Commit on the branch (no push).
Report the file path + line count.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
