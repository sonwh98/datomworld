Created-GMT: 2026-11-28 00:13:30 GMT
Created-Local: 2026-11-28 07:13:30 +0700 (+07)
Coding-Agent: agy
Session-ID: ad51a1f5-ce4e-4622-a2d2-8ab85ecd7abe

# Task: guile-toolchain-r4

Role: Build & Toolchain Engineer

Implementers:
- Model: gemini-4-hydrogen-high | Assigned: 2026-11-28 07:13:30 +0700 (+07) | Status: active | Rationale: Fix codex (gpt-6.2-sol) REJECT findings on 459af61e

`codex` (`gpt-6.2-sol`) REJECTED `459af61e` with 2 P2 and 3 P3 findings:
1. **P2 (`jolt-toolchain.edn:116`):** Having the 5 Guile Debian packages in `:os-packages :debian :required` makes `bb bootstrap:jolt` fail for existing Debian users before reaching `check-guile`. Move them to `:guile-required` (or under `:os-packages :debian :guile-required`) and enforce them in `jolt_bootstrap.clj` only when `:guile :warning-only` is false (Phase 4+). Add a regression test verifying `bb bootstrap:jolt` (or `check-os-packages`) passes with only the original 6 packages when `:warning-only true`.
2. **P2 (`src/dev/jolt_bootstrap.clj:135`):** Catch `Exception` around `p/shell` in `check-guile` so a launch error (e.g. `IOException` on missing executable) routes through `bail!` instead of escaping the warning-only path. Cover the launch-error case in a test.
3. **P3 (`src/dev/jolt_bootstrap.clj:433`):** Emit `unset JOLT_GUILE` in `build/tools/jolt-env.sh` when `guile` is nil/absent, and test sourcing it with `JOLT_GUILE` pre-set.
4. **P3 (`jolt-toolchain.edn:111`):** Update the comment to record that `shiva` (`linux-x86_64`) `mise install guile@3.0.11` and `bb bootstrap:jolt` both passed on 2026-11-28. (Note: `mise.toml` does not need `LDFLAGS=-Wl,-rpath,/opt/homebrew/lib` since both platforms built cleanly without it.)

Commit on `guile/toolchain` (imperative message, no AI attribution) and push.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Report per-finding disposition, commit SHA, and test outputs.
