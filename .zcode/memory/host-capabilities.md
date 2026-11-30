# Host capabilities (owner, 2026-12-01)

- **shiva and jupiter can build Android AND iOS apps** (owner-stated). Beyond the
  already-documented Android SDK/NDK/emulator on those hosts, iOS builds (Xcode
  toolchain, staticlib/arm64) are available remotely.
- Orchestration implications:
  - The postgraphics W0b iOS leg (staticlib + Sforeign_symbol + on-device probe) can be
    cross-built on shiva/jupiter; the on-device probe still needs physical hardware
    attached to whichever host runs it — confirm device availability before dispatch.
  - Android cross-builds need not run locally on darkstar; offload NDK builds to
    shiva/jupiter when the local lanes are busy (emulator-dependent verification stays
    on darkstar — the AVD is local).
  - Remote lanes need the jupiter quirks: nvm PATH for codex/agy/qwen
    ($HOME/.nvm/versions/node/v24.13.0/bin), and fresh worktrees need `mise trust`.
