Created-GMT: 2026-11-28 18:07:30 GMT
Created-Local: 2026-11-29 01:07:30 +07
Coding-Agent: glm
Session-ID: 2645c259-c451-4418-b046-6f2638a1b813
# Adversarial review of docs/design/jolt.host.ffi.md (r1) — findings (recovered from plan file)

Note: the reviewer delivered its final response while in plan-mode; the stdout log captured only
the summary tail. This findings file is reconstructed from the reviewer's own plan record at
/Users/sto/.claude-glm/plans/read-collab-dao-postgraphics-17958887830-jazzy-clock.md (its durable
findings record), preserved verbatim below.

**Verdict: FEASIBLE AS WRITTEN** (3 P3 findings, 0 P1/P2, none blocking).

## Verification results
- Signature fidelity (lens A): all 18 EDN rows match r4 §4.2 byte-for-byte — names, arg vectors
  in order, ret types, and exactly the 4 blocking flags (create-context, create-pipeline,
  submit-frame, poll). Test-readback handled as separate feature table/allowlist; its 9-arg
  shape is expressible in the schema.
- Chez carrier honesty (lens B): every "Grounded" claim verified in ffi.clj / ffi.ss /
  scheme-adapter-runtime.ss (:blocking→collect-safe at ffi.clj:1550–1570; alloc zeroed/16-align
  at 789–817; load-library nil = process symbols at ffi.ss:33–51; RTLD_LOCAL scoping;
  write-array/read-array checked).
- Entry-set completeness (lens C): adequate for the wgpu floor; errno/unload/presence-probes
  explicitly deferred or table-level; file.jolt's :void-return shapes correctly excluded and
  flagged as needing broader schema.
- :blocking contract (lens D): Gambit refusal + green-thread-dispatch rejection grounded
  (single-threaded 4.9.8 README; stage-2 note); Guile no-op inference forbidden (U1); consistent
  with TARGET-CONTRACT's conditional collapse rule.
- Profile discipline (lens E): local non-migratable carrier rests on host-boundary I4 amendment;
  table A untouched; no native tokens cross dao.stream.
- Migration checklist (lens F): grep jolt.ffi|defcfn|Sforeign_symbol|Chez over r4 yields exactly
  the lines the 12 groups enumerate (12,18,25,49,105,268–290,474,488,510–525,529–536,544–560,
  556,588,608); r4 is 616 lines as claimed.
- Slices/gates (lens G): ordered, falsifiable, negative controls present; nothing gates on an
  unqualified backend.

## Findings (3 P3; no P1/P2)
1. P3 §3.1 `with-native` trusts the alloc-throws law; Chez's `ffi/alloc` answers NULL
   (file.jolt:127–130 null-checks for this reason). Add a carrier-conformance negative control
   to F1.
2. P3 D1 closure owner inconsistent (F0: "adversarial review resolves D1" vs ledger:
   "Architecture review accepts"). D1 must remain open past this review.
3. P3 §4.3 Guile manual claims (scm_without_guile, §6.6.12.5) are literature-recalled with
   fetches unavailable — label them explicitly or fold into U1.
