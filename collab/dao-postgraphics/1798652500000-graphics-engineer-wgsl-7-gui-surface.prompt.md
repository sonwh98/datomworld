# Engineering Task — `wgsl-7`: Complete `:gui/surface` Fragment & Compute Contributors (`star3-4` Contract)

You are acting as a **senior graphics & systems engineer** implementing slice **`wgsl-7`** of `docs/design/yang.postgraphics.wgsl.md` in worktree `/Users/sto/workspace/datomworld-wgsl-7` (branch `feat/wgsl-7-gui-surface`, base `master@e54e3dfd4`).

**Do NOT commit, merge, or push.** Leave all changes uncommitted in `/Users/sto/workspace/datomworld-wgsl-7` and write your findings report to:
`/Users/sto/workspace/datomworld-wgsl-7/collab/dao-postgraphics/1798652500000-graphics-engineer-wgsl-7-gui-surface.gemini-4-neon-high.findings.md`

---

## Authoritative Specification & Required Reading
Read these files thoroughly before writing code:
1. `/Users/sto/workspace/datomworld-wgsl-7/docs/design/yang.postgraphics.wgsl.md` — specifically **§7.4 (Four Shader Domains — `:gui/surface` Pixel & Compute Contributors)**, **§5.2 (Two-Stage Provenance)**, **§9 (Negative Contract)**, and **§10 (`wgsl-7` deliverable & falsifiable acceptance gate)**.
2. `/Users/sto/workspace/datomworld-wgsl-7/docs/design/dao.star.v3.md` — lines 90–210 (`:gui/surface`, `star3-4` contract: separate verified semantic & lowering manifests, single-owner sealed-revision assembly, presentation revision correlation, lease retirement, delayed-reader recovery, `yang.html` declarative fallback).
3. `/Users/sto/workspace/datomworld-wgsl-7/src/cljc/yang/postgraphics/surface.cljc` — READ THE ENTIRE FILE (658 lines)! It already implements the `star3-4` foundation (`manifest-id`, `seal-uast-revision`, `lower-uast-wgpu`, `evaluate-uast-software`, `verify-sdr-parity`, `create-pixel-buffer`, `seal-pixel-buffer-tick`, `assemble-pixel-buffer-frame`, `local-position->texel`).
4. `/Users/sto/workspace/datomworld-wgsl-7/test/yang/postgraphics/surface_test.cljc` — READ THE ENTIRE FILE! All existing `surface_test.cljc` tests MUST continue passing 100% (preserving existing public function signatures and behavior!).
5. `/Users/sto/workspace/datomworld-wgsl-7/src/cljc/yang/postgraphics/wgpu/uast.cljc` and `/Users/sto/workspace/datomworld-wgsl-7/src/cljc/yang/postgraphics/software.cljc` — reuse `wgpu-uast/lower-wgsl`, `wgpu-uast/compile-wgsl`, `wgpu-uast/pack-uniforms`, and `software/prepare-visual-program` / `software/evaluate-visual-pixel` / `software/evaluate-visual-compute`.
6. `/Users/sto/workspace/datomworld-wgsl-7/src/cljc/yang/wgsl.cljc` and `/Users/sto/workspace/datomworld-wgsl-7/src/cljc/yang/postgraphics/wgpu/shaders/source.cljc` — emit ALL WGSL in `surface.cljc` through `yang.wgsl/emit` (ZERO raw WGSL strings!).
7. `/Users/sto/workspace/datomworld-wgsl-7/src/cljc/yang/html.cljc` and `/Users/sto/workspace/datomworld-wgsl-7/src/cljc/dao/lease.cljc` (if present) — inspect declarative fallback and lease retirement conventions.

---

## Authorized Files (Strict Scope)
You may ONLY create or modify:
1. **MODIFY:** `src/cljc/yang/postgraphics/surface.cljc` — upgrade and complete the `:gui/surface` contributor contract for `wgsl-7` while keeping 100% of existing public APIs (`manifest-id`, `seal-uast-revision`, `lower-uast-wgpu`, `evaluate-uast-software`, `verify-sdr-parity`, `create-pixel-buffer`, `seal-pixel-buffer-tick`, `assemble-pixel-buffer-frame`, `local-position->texel`) backwards-compatible.
2. **MODIFY (only if needed for existing `surface_test.cljc`):** `test/yang/postgraphics/surface_test.cljc` — keep all existing tests green (avoid modifying unless strictly needed for formatting).
3. **NEW:** `test/yang/postgraphics/surface_wgsl7_test.cljc` — comprehensive 4-runtime portable `.cljc` test suite (CLJ, CLJS, CLJD, Jolt) verifying every single `wgsl-7` acceptance gate!

**Do NOT modify:** `dao/gui/*` (Layer 2 must remain 100% free of WGSL/pixel fields!), `dao/nao/wgpu/*` (zero host ABI changes!), `dao/postgraphics/uast.cljc`, `yang/wgsl.cljc`, `yang/postgraphics/wgpu/uast.cljc`, `yang/postgraphics/software.cljc`, or `yang/html.cljc`.

---

## Core Requirements (Design §7.4, §9 & §10 `wgsl-7`)

### 1. Eliminate ALL Raw WGSL String Templates in `surface.cljc`
- Currently `surface.cljc` contains raw WGSL strings (`vertex-source`, `pixel-fragment`, `(str (:wgsl compiled) "\n" (vertex-source ...))`, `(str (vertex-source false) "\n" pixel-fragment)`).
- Migrate `vertex-source` and `pixel-fragment` completely onto closed v1 `yang.wgsl` EDN:
  - For `lower-uast-wgpu`: compose the fragment `wgsl-edn` from `(wgpu-uast/lower-wgsl admitted basis)` with the vertex entry-point EDN declarations into a single `[:wgsl/module ...]` and emit ONCE via `(yang.wgsl/emit combined-edn {:library source/srgb-library})`!
  - For `assemble-pixel-buffer-frame`: construct the full `[:wgsl/module ...]` EDN (vertex + `pixel-fragment` using `textureLoad` / `vec4<f32>`) and emit via `(yang.wgsl/emit ...)`!
- **Zero raw WGSL string literals and zero `(str ...)` WGSL concatenation may remain in `surface.cljc`!**

### 2. Upgrade Fragment Contributor to Use `yang.postgraphics.software` (`wgsl-4`)
- Route `evaluate-uast-software` through `yang.postgraphics.software` (`prepare-visual-program` + `evaluate-visual-pixel` / `render-visual-surface`) so that:
  - Derivative-bearing (`:dpdx`/`:dpdy`/`:fwidth`) and implicit-LOD `:sample` shaders are refused statically BEFORE any pixel evaluation (`:derivative-unevaluable`).
  - Software evaluation produces verified Stage-1 + Stage-2 software derivation provenance (`:dao.postgraphics.derivation/backend :software`, omitting `:wgsl-hash`, passing `uast/derivation-record?`).
  - Existing `evaluate-uast-software` return shape and `surface_test.cljc` assertions remain 100% intact!

### 3. Add Compute-Generated `[field-id tick]` Buffer Contributor Path (Both `dao.nao.wgpu` & Software Peer!)
Design §10 `wgsl-7` explicitly requires **both** fragment-shader AND **compute-generated `[field-id tick]` buffer** contributors to pass §9 SDR parity tiers on `dao.nao.wgpu` AND `yang.postgraphics.software` independently, through separate verified semantic and lowering manifests!
Implement clean, pure, single-owner functions in `yang.postgraphics.surface`:
- **`seal-compute-surface-revision`** (or extend `seal-uast-revision` / `seal-pixel-buffer-tick` cleanly): seals a `[field-id tick]` compute surface snapshot (binding `:field-id`, strictly monotonic `:tick`, `:slot`, `:pixel-size`, `:definition`, `:semantic` pin, optional `:workgroup-size`) into a verifiable seal.
- **`lower-compute-surface-wgpu`**:
  - Validates separate verified semantic & lowering manifests (role-checked for `:compute` / `:wgpu`), single-owner sealed `[field-id tick]` revision, local `uast/admit` (`:stage :compute`), workgroup bounds (`1 <= X <= 256`, `Y = Z = 1`), and local approval pins!
  - Compiles the compute kernel via `wgpu-uast/compile-wgsl` (`:stage :compute`, `:workgroup-size [X 1 1]`, `:output-length (* w h)` or `:count-param`), packs uniforms via `wgpu-uast/pack-uniforms`, and emits a valid normalized `dao.nao.wgpu` command batch (`command/valid?`, zero host ABI changes!) dispatching the compute kernel + blitting/presenting the generated pixel buffer onto the `:gui/surface` target (with its `yang.wgsl`-emitted blit/present shader!).
  - Returns `:batch`, `:program`, `:content-hash`, `:specialization-key`, `:derivation` (`:backend :wgpu`, `uast/derivation-record?`), `:revision`, `:field-id`, `:tick`, `:manifest-id`.
- **`evaluate-compute-surface-software`**:
  - Evaluates the exact same locally re-admitted compute definition independently via `yang.postgraphics.software/evaluate-visual-compute` across all `(* w h)` elements, producing RGBA8 pixels + verified Stage-2 software derivation provenance (`:backend :software`, omitting `:wgsl-hash`), and sealing the resulting `[field-id tick]` pixel buffer!
  - Verified against `lower-compute-surface-wgpu` (and `verify-sdr-parity`) within `v11.md` §9 SDR parity tiers!

### 4. Lease Retirement, Delayed-Reader Recovery & Presented-Revision Correlation
Ensure `yang.postgraphics.surface` provides complete, falsifiable, pure-data custody for `[field-id tick]` pixel-buffer and compute-surface revisions:
- **Single-owner sealed-revision assembly:** Reject out-of-order / non-monotonic ticks, unverified seals, and mismatched `[field-id slot]` owners.
- **Presented-revision correlation & exact texel hit-mapping:** `local-position->texel` (and presented-revision correlation helper) MUST correlate hit-testing against the **presented** revision geometry (rejecting stale/mismatched revision IDs!) under logical dimensions, pixel dimensions, origin convention, DPI/scaling, crop/fit, boundary inclusion, nearest/linear sampling, and degenerate transforms.
- **Lease retirement & delayed-reader recovery:** Implement explicit pure lease-bookkeeping / retirement & delayed-reader recovery helpers (e.g., `acquire-surface-lease`, `release-surface-lease`, `retire-surface-revisions`, `read-surface-revision`):
  - Active reader leases pin their `[field-id tick]` revision so retirement NEVER reclaims a revision while an active lease holds it.
  - Once all leases on an older revision are released, retirement reclaims old revisions while keeping the current presented revision authoritative.
  - If a delayed reader requests a retired/evicted `[field-id tick]` revision (after its lease expired or without holding a lease), `read-surface-revision` refuses cleanly with a structured `:revision-retired` / `:delayed-reader-recovery` diagnostic carrying the current authoritative presented `[field-id tick]` seal so the reader can recover cleanly without tearing or stale reads!

### 5. Comprehensive 4-Runtime Portable Test Suite (`test/yang/postgraphics/surface_wgsl7_test.cljc`)
Remember 4-runtime portability rules (no vector-constant `case`, no `re-matches` in portable sections, `#?(:cljd nil :clj ...)` for JVM-only static audits):
1. **Negative-contract audit (`dao.gui` + `surface.cljc`):**
   - Confirm ZERO WGSL / pixel / GPU / foreign-surface fields admitted in `dao.gui` (`gui/compile` on `:gui/surface`).
   - JVM static audit confirming ZERO raw `(str ...)` WGSL templates or raw WGSL strings remain in `src/cljc/yang/postgraphics/surface.cljc`.
2. **Fragment-shader contributor path (both `dao.nao.wgpu` + `yang.postgraphics.software`):**
   - Separate verified semantic & lowering manifests (rejecting swapped/unpinned/forged manifests), verified Stage-2 provenance (`:wgpu` with `:wgsl-hash`, `:software` without `:wgsl-hash`), §9 SDR parity pass, and pre-flight `:derivative-unevaluable` refusal on derivative-bearing shaders.
3. **Compute-generated `[field-id tick]` buffer contributor path (both `dao.nao.wgpu` + `yang.postgraphics.software`):**
   - Compiles a compute UAST pixel generator (`:stage :compute`) through `lower-compute-surface-wgpu` (`command/valid?`, pinned cross-runtime SHA-256 `content-hash` digest!) AND independently evaluates it through `evaluate-compute-surface-software`, passing `verify-sdr-parity` (§9 SDR parity tiers), with separate verified semantic & lowering manifests and Stage-2 provenance!
   - Rejects untrusted WGSL/EDN, mismatched manifests, non-monotonic ticks, invalid workgroups (`[64 2 1]`, `[257 1 1]`), and derivative-bearing compute definitions.
4. **Presented-revision texel hit-mapping, single-owner assembly, lease retirement & delayed-reader recovery:**
   - Exact `local-position->texel` across DPI/scale, crop/fit, origin conventions, boundary inclusion, degenerate transforms, and stale presented-revision refusal.
   - Lease acquire → retire (pinned revision retained!) → lease release → retire (old revision reclaimed!) → delayed reader requesting retired revision gets structured recovery pointing to current authoritative presented revision.
5. **`yang.html` declarative fallback:**
   - `:gui/surface` renders its declarative `:fallback` cleanly through `yang.html` without error or GPU dependencies.

---

## Mandatory Verification Before Finishing
1. `clj -M:kondo --lint src/cljc/yang/postgraphics/surface.cljc test/yang/postgraphics/surface_wgsl7_test.cljc test/yang/postgraphics/surface_test.cljc` (0 errors, 0 warnings).
2. `clj -M:test -e :slow -n yang.postgraphics.surface-test -n yang.postgraphics.surface-wgsl7-test -n yang.html-test -n yang.postgraphics.software-test -n yang.postgraphics.wgpu.uast-test -n yang.postgraphics.dependency-test` (0 failures, 0 errors).
3. `PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:$PATH" clojure -M:clojuredart:cljd compile yang.postgraphics.surface-test yang.postgraphics.surface-wgsl7-test && dart test test/cljd-out/yang/postgraphics/surface-test_test.dart test/cljd-out/yang/postgraphics/surface-wgsl7-test_test.dart` (0 failures, 0 errors; restore `.flutter-plugins-dependencies` afterward).
4. `clj ./bin/analyze-deps.clj` (0 SCCs, 0 layer violations, zero upward `dao.* → yang.*` deps).
5. `git status --short` confirming only authorized files were modified/created.
