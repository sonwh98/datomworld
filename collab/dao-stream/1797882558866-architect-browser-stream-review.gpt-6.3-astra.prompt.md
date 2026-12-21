# Cross-Family Architecture, Stream & Graphics Review — `dao.stream.browser`

**Role:** Lead System Architect, Stream Engineer & Frontend/Graphics Engineer  
**Reviewer Model:** `gpt-6.3-astra` (independent cross-family review; author: Gemini)  
**Mode:** Read-only design review — do **not** modify repository files.

## Target Artifact

- **File:** `docs/design/dao.stream.browser.md`
- **Commit:** `a069ef76a`
- **Length:** 258 lines
- **SHA-256:** `49425e3487f457ac356f7a35c2e1aa684942200f789ac17525d753f8fc1bb2e3`

## Authority & Codebase Grounding

Read `docs/design/dao.stream.browser.md` in full, then cross-check it against the governing specs and live codebase:

1. **Governing specs:**
   - `docs/design/datom.world.md`
   - `docs/design/dao.stream.md`
   - `docs/design/dao.stream.host-boundary.md`
   - `docs/design/adr/0004-external-effects-are-interpreted-stream-deposits.md`
2. **Adjacent subsystem specs:**
   - `docs/design/dao.nao.wgpu.md`
   - `docs/design/dao.postgraphics.wgpu.md`
   - `docs/design/dao.gui.v2.md`
   - `docs/design/dao.gui.event.v2.md`
   - `docs/design/dao.stream.http.server.md`
3. **Live code:** Inspect the relevant live implementations in `src/` (`dao.stream.*`, `dao.nao.wgpu`, `dao.postgraphics.*`, `dao.gui.*`, `dao.lease` / `Shibi`) and `native/jolt-wgpu/` (where present) so that every contract, opcode shape, `:signal-stream` convention, lease/capability type, texture handle, and SDL3 input/IME assumption is checked against actual code rather than assumed.

## Review Focus

Perform an adversarial design and engineering audit across five dimensions:

1. **Host-Boundary & Architectural Invariants**
   - Compliance with `dao.stream.host-boundary.md` and ADR 0004 (inert streams, no raw callbacks, lifecycle ownership, deterministic replay).
   - Whether `open!` matches existing `dao.nao.wgpu` / `dao.stream.*` constructor patterns and whether the optional SDL3-to-host "low-latency fast path" in `native/jolt-wgpu` violates causal logging, replay, or `Shibi` mediation.
2. **Stream Semantics, Backpressure & Resource Lifetimes**
   - Cursor ownership, `:in`/`:out` framing, `:req-id` correlation, multi-interpreter contention, and stream close/teardown semantics.
   - How bounded frame backpressure ("dropping stale intermediate frames") reconciles with append-only `dao.stream` semantics.
   - Lifetime, synchronization/fencing, and release of `:gpu-handle` shared textures (`IOSurface`, `DMA-BUF`, `DXGI`) and `:rgba-bytes` payloads on `:out`, plus renderer/GPU crash recovery (`:browser.signal/process-crashed`).
3. **Graphics Composition & Input Loop (`dao.nao.wgpu`, `dao.postgraphics`, `dao.gui`)**
   - Compatibility of the `surface-id -> wgpu::Texture` registry, pixel format/sRGB/premultiplied-alpha/Y-flip/dirty-rect contracts, and `:browser/popup` compositing with `dao.nao.wgpu.md` and `dao.postgraphics.wgpu.md`.
   - Compatibility of pointer/wheel/key/IME/cursor/focus events, hit-testing, and pointer capture with `dao.gui.v2.md` and `dao.gui.event.v2.md`.
4. **Security & `Shibi` Capability Model**
   - Concrete enforcement of `Shibi` / `dao.lease` leases, origin/URL allowlists (including redirects, subresources, iframes, and JS-initiated navigations), `:browser/eval`, `:browser/cookies`, `:browser/intercept`, `:browser/drop`, and the `window.dao.emit` / `window.dao.onMessage` page bridge trust boundary.
5. **Commissioning Readiness & Acceptance Gates**
   - Whether Phases 0–3 are independently commissionable and what concrete acceptance criteria, failure-mode contracts, and cross-host tests are missing before implementation starts.

## Required Output Structure

1. **Verdict** — Overall decision (`Approved for commissioning` vs. `Revise before commissioning`) plus a per-phase table (`Phase 0`, `Phase 1`, `Phase 2`, `Phase 3`: `Approved` / `Withheld`).
2. **Findings** — Numbered (`B1-1`, `B1-2`, ...) with Severity (`Blocker` / `High` / `Medium` / `Low`), Phase affected, exact `file:line` citations in `docs/design/dao.stream.browser.md` and governing specs/source files, concrete failure mode, and required spec resolution.
3. **Source & Spec Reconciliation** — Summary of discrepancies found against live code and governing docs.
4. **Verification** — Confirm exact file path, line count, SHA-256 inspected, and repository cleanliness (no files modified).
