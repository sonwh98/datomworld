Created-GMT: 2026-11-30 00:00:00 GMT
Created-Local: 2026-11-30 07:00:00 +0700 (Asia/Ho_Chi_Minh)
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: Phase 5a — `guile/ffi`, public FFI qualification on Guile

Role: Engineer (implementation)

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-11-30 07:00 +07 | Status: active | Rationale: primary coding agent; Phases 3a/3b/3c/4 rounds delivered and reviewed green on this track

## Governing documents

1. `/Users/sto/workspace/jolt-guile-ffi/host/guile/DESIGN.md` — the ruling.
   Slice 5a row, "Native interface, GC and files", "Yin and stores", and the
   capability/degradation matrix govern. The 3c review's own finding noted
   the `free-callable` quiescence protocol and the two-concurrent-foreign-
   pthread Phase 5 test as qualification items — they land here.
2. `host/guile/AUDIT.md` + witnesses (w4 errno, w5 GC-during-C-call, w7
   foreign-thread entry, w11 crypto) — the capability matrix is law. A
   capability whose witness fails refuses with a documented message and a
   known-gaps row candidate; nothing in between.
3. Gambit precedent: `host/gambit/ffi/**` (shapes.json ABI manifest,
   generated shims, bridge, typed C shims, per-install toolchain
   provenance) and the Gambit lane's refusal pattern
   ("blocking ffi is unsupported on the gambit target" asserted by name in
   its session gate).

## Your sandbox

Worktree `/Users/sto/workspace/jolt-guile-ffi`, branch `guile/ffi`, base
`guile/repl@86911e22`. Work and commit here only; push `guile/ffi` at slice
end. mise tools; pass CHEZ=/GAMBIT_PREFIX=/GUILE_PREFIX=/JOLT_CHEZ=
explicitly; record the worktree's Gambit FFI provenance if the digest
check fires.

## Scope (slice 5a, per the design)

- Public FFI on Guile: named/scoped calls through the audited shapes
  (errno captured at the boundary per W4, non-blocking semantics, pointer
  types the audit proved), backed by the fixed-signature C wrappers the
  design requires for any POSIX variadic site (`c-ioctl`/`c-fcntl` class —
  never bare variadics; the W8 darwin arm64 ABI finding shows why).
- `free-callable` quiescence protocol exactly per the design: detach,
  wait outside the registry mutex until every caller has returned OUT of
  the trampoline, synchronous reclamation, catchable in-use refusal on
  self-free; then the Phase 5 test: invoke the returned entry address from
  two concurrent foreign pthreads, survive forced GC with Scheme-local
  references dropped, check distinct results, detach, join, free.
- C-callable/collect-safe surface per the audit: W7's `scm_with_guile`
  attachment requirement; capabilities the witnesses did not prove refuse
  with documented messages.
- Crypto surfaces (SHA-256/Ed25519/randomness) through the audited
  libcrypto probe order (w11 + the r4 fix), and BLAKE3 through the vendored
  portable C per the design.
- Gate `guileffi`: watchdogged content assertions — each qualified call,
  each refusal message asserted BY NAME, the two-pthread callable test,
  GC-during-call (W5 pattern), errno capture; plus the socket `:varargs`
  audit (3c review P3-8): route through fixed-signature wrappers or refuse.
- Extend `guileyinrepl`'s transcript per the design's Phase 5 rows (the
  qualified FFI call and refusal rows already there stay; add what the
  design lists for 5a).

## Pre-work (first commit)

D4/D6 completeness: run `guileyinrepl` on linux-x86_64 (shiva,
~/ci scratch clone of your branch once pushed, or run in tmux there) —
the Phase 4 verification was darwin-only. Record both platforms' output
paths in your report. This closes D4's both-platforms requirement.

## Milestone (slice exit criteria, per the design)

On darwin-arm64 AND linux-x86_64 (12.2: a result on one platform is
reported as one platform):

1. `guileffi` green with every qualified/refused capability asserted by
   name.
2. The two-pthread callable test green (or the capability honestly
   refused per the matrix with the gate asserting that refusal).
3. `guileyinrepl` extended transcript green on both platforms.
4. Regressions: `guilecheck` 141/0, `adaptercheck` both legs,
   `gambitffi`/`gambitcheck`, `deadhost`, `emittedheads` green.

## Method rules

Unchanged from your previous briefs: foreground only, explicit timeouts
(give the foreign-pthread and GC tests generous windows), watchdogs on
everything hangable, doc-first for Guile behavior, refusals are
message-carrying never fake-success, no DESIGN/AUDIT edits, conventional
commits, no owner questions (6.13 conservative-choice + record).

## Deliverable

Final message: header fields; the capability-by-capability disposition
(qualified / refused-with-message / deferred-to-5b, each with its gate
row), both platforms' evidence paths, the free-callable protocol test
outcome, commands, commit SHAs, decisions, unfinished work.
