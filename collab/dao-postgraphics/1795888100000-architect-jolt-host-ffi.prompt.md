Created-GMT: 2026-11-28 17:48:20 GMT
Created-Local: 2026-11-29 00:48:20 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: author the dao.host.ffi backend-abstraction contract (Jolt on Chez/Gambit/Guile)

Role: Lead System Architect

Implementers:
- Model: gpt-6.1-sol | Assigned: 2026-11-29 00:48 +07 | Status: active | Rationale: architectural authoring; argon dark until ~12-03, glm reserved as adversarial reviewer for this doc (owner just restored glm credits)

## Task

Author a NEW design document, **`docs/design/jolt.host.ffi.md`** (status: design/plan), defining
the common `dao.host.ffi` backend-abstraction contract that lets the SAME higher-level native
bindings — including `dao.postgraphics.wgpu`'s 18-symbol `native/jolt-wgpu` binding — run
unchanged on every jolt backend: **Chez Scheme 10.4.1, Gambit, and Guile**.

Context: r4 (`docs/design/dao.postgraphics.wgpu.md`, 616 lines, sign-off ready) binds the
18-symbol C ABI through Chez's `jolt.ffi/defcfn`. The owner wants jolt backends (chez, gambit,
guile) to share ONE common FFI abstraction so per-backend porting is a mechanical checklist.
The reviewer-assessed basis: the ABI's type vocabulary (integers, pointers, (ptr,len) slices,
integer returns) is the lowest common denominator of all three FFIs; the poll model means NO
callbacks (the hardest FFI portability feature) are ever needed; and `packing.cljc`'s injected
`:f32-bits` writer seam (per-host implementation, shared pure-CLJC consumer) is the established
pattern to generalize.

Read first:
- docs/design/dao.postgraphics.wgpu.md (§4.2 ABI table, §7 jolt.ffi integration, §8 build matrix,
  §3.5 transport contract — v5's §7 layout=2 uses the same symbols)
- docs/design/yin.repl-jolt-implementation.md (jolt.ffi mechanics, §935 blocking-FFI GC progress)
- build/tools/jolt/stdlib/jolt/ffi.clj (the Chez carrier being abstracted: defcfn, :blocking
  collect-safety, with-native, layout gates)
- src/jolt/dao/posix/file.jolt, src/jolt/dao/host/hash.jolt (carrier precedents)
- src/cljc/dao/postgraphics/packing.cljc:104-110 (the injected-writer seam to generalize)
- docs/design/dao.stream.host-boundary.md (profile/manifest discipline — what a `dao.host.*`
  profile entry may and may not do; pure/deterministic/synchronous = internal linkage)

## Required content for jolt.host.ffi.md

1. **The `dao.host.ffi` profile contract**: the fixed minimal entry set each backend implements —
   propose approximately: `load-library`, `resolve-symbol`, `call` / `call-blocking` (or a
   `:blocking` HINT parameter on one call entry), `alloc`, `free`, `last-error` (or equivalent),
   `layout-gate` support — with exact EDN signature-table syntax describing the 18 symbols once,
   declaratively, in shared portable CLJC. Show the concrete wgpu binding example (one or two
   symbols from r4 §4.2 encoded in the table + the shared wrapper code shape).
2. **`:blocking` hint semantics**: the COMMON contract ("this call may take long; the stream
   owner must stay responsive; collect-safety is the backend's obligation") and the PER-BACKEND
   interpretation: Chez (collect-safe marking per ffi.clj), Gambit (scheduler/threads story —
   what actually happens to green threads during a blocking C call, and the required dispatch
   discipline), Guile (Boehm-DW GC + OS threads story). Ground each in the real backend docs/
   sources as far as this repo's vendored material allows; mark what needs a backend spike.
3. **Per-backend carrier requirements**: for each of Chez/Gambit/Guile — how `load-library` /
   static registration (iOS story per backend: Chez Sforeign_symbol vs Gambit C-compilation
   static linking vs Guile dynamic-pointer on loaded symbols), memory alloc/free ownership,
   bytevector->pointer copying (with-native equivalent), and the `:f32-bits` writer per backend
   (Chez bytevector-ieee-single-set!, Gambit macro/r5rs equivalent, Guile equivalent — name the
   actual primitives where known, Open-mark where not).
4. **Thread/step-owner contract**: the common requirement (single drain thread; stream owner
   responsiveness) restated backend-neutrally, replacing the Chez-only justification.
5. **What r4 and other consumers must reword**: the list of places
   `docs/design/dao.postgraphics.wgpu.md` (and any other doc/code) references `jolt.ffi`/
   `defcfn`/`Sforeign_symbol` directly and should instead reference `dao.host.ffi` — as a
   migration checklist (do NOT edit r4; list the changes).
6. **Guile/Gambit jolt-hosting prerequisite**: state explicitly that a jolt (Clojure) host must
   exist per backend before this contract is exercisable there (the Guile-port track is in
   flight), and what this contract assumes from such a host.
7. **Slice plan + acceptance gates** (falsifiable, mock-first where possible) and **Open
   decisions & risks** ledger.

Style: match existing design docs (status line, authorities, tables, EDN examples, code fences).
Ground every claim in r4/ffi.clj/packing.cljc mechanics; mark backend facts you cannot verify
from this repo as explicit `Open:` items needing a backend spike — do not invent API names.

Constraints:
- Create ONLY `docs/design/jolt.host.ffi.md`. Do not edit any other file.
- design/plan status; will be adversarially reviewed before implementation.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then report: the document outline, the profile entry set, per-backend verdicts (grounded / needs
spike), the r4 migration checklist size, and what you could NOT ground.
