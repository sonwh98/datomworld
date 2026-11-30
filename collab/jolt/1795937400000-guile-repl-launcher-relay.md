# Relay to the Yin REPL track

`bb yin-repl --backend jolt-guile` consumes the Guile 3.0.11 executable
exported by `bb bootstrap:jolt`. Bootstrap now requires the pinned
interpreter. The launcher checks child identity and dispatches to the
fork's source-backed memory-store session. For paired-checkout verification,
set `JOLT_GUILE_FORK` to the candidate fork path. Pin advancement follows
the Phase 6 landing checks.
