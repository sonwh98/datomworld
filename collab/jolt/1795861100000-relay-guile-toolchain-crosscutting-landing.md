Created-GMT: 2026-11-28 10:18:20 GMT
Created-Local: 2026-11-28 17:18:20 +0700 (Asia/Ho_Chi_Minh)
Coding-Agent: interactive (ZCode, glm-5.3-flash)
Session-ID: not-applicable (interactive seat)
# Relay: Guile Phase 1 toolchain changes to the cross-cutting datomworld files

Per the track-authority contract (relay of 2026-11-19,
`collab/jolt/1795105070000-relay-addendum-gambit-slice-delegation-structure.md`),
this note accompanies the landing of branch `guile/toolchain` (`fecd1828`,
pushed to origin) on datomworld `master`. The Guile-port orchestrator seat
(`orchestrator-logs/1795860869-zcode-glm-5.3-flash-guile-port.md`, continuing
`orchestrator-logs/1795770612-agy-gemini-4-hydrogen-guile-port.md`) touched
cross-cutting files. If any seat objects, relay it back; do not wait on a
reply before proceeding.

Files changed (all on `guile/toolchain`, diff vs `origin/master`):

- `mise.toml` — adds the `guile = "3.0.11"` pin through `[plugins]` (plugin
  `mise-plugins/mise-guile` pinned to its full HEAD SHA
  `fc5bbf3e...`), with a darwin-arm64 `[env]` block for the Guile source
  build. Root cause found by the Phase 1 engineer: the macOS 26 SDK declares
  `pipe2` as a macOS 27 symbol, so a freshly built Guile called it through a
  NULL weak import and segfaulted at `scm_i_init_guile` — the
  `ac_cv_func_pipe2=no` override fixes the 2026-11-18 from-source crash that
  motivated Phase 1 route 1 in the governing brief. The `[plugins]` table
  remains the last table in the file.
- `jolt-toolchain.edn` — adds the `:guile` entry (`:version "3.0.11"`,
  `:provider :mise`, `:warning-only true`) mirroring `:gambit`; adds
  `:os-packages :guile-required` (checked only once `:warning-only` is
  false, Phase 4+) and the macOS/unverified Homebrew package notes. The pin
  SHA is unchanged (`:sha` still `25c3a8b7`).
- `src/dev/jolt_bootstrap.clj` — adds `check-guile`: resolves the Guile
  binary through mise at the exact pin, requires `guile --version` to report
  the pin, smokes the interpreter, and exports `JOLT_GUILE` in
  `build/tools/jolt-env.sh`. It is warning-only while
  `:guile :warning-only` is true; the Guile-port Phase 4 commit that first
  consumes `JOLT_GUILE` flips it to fatal (governing brief 6.4). Bootstrap
  still never installs anything.
- `docs/agents/build-n-test.md` — Guile toolchain notes next to the Gambit
  notes (required system libraries on both platforms, the mise-guile build
  behavior, the shiva dpkg preflight record of 2026-11-27/28).

Acceptance evidence (per governing brief Phase 1, on `guile/toolchain@fecd1828`):
- darwin-arm64 (darkstar): fresh `mise install guile@3.0.11` (GPG-verified
  3.0.11 tarball) and `bb bootstrap:jolt` green; `JOLT_GUILE` exported.
- linux-x86_64 (shiva): same, plus the Debian `:guile-required` preflight
  after installing the dev packages.
- Review: codex `gpt-6.2-sol` ACCEPT + Architect sign-off
  (`collab/jolt/1795825095000-reviewer-guile-toolchain-r4.gpt-6.2-sol.findings.md`),
  rounds r1–r4 across glm-5.3, gemini-4-hydrogen-high and gpt-6.2-sol.
- Wide-input gate (brief 6.9 condition 3): full tri-host `bb test` on shiva,
  run `~/ci/logs/guile-toolchain-bbtest-20261128-051726/` — result recorded
  in the landing commit message and the seat log.
