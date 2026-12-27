# Architect Design Round — Peer View A Stream Adapter (`dao.star` → `dao.gui` datoms on `dao.stream` → `dao.postgraphics`)

Role: Lead System Architect (Gemini Neon High, read-only analysis except the findings artifact).

## Context
The unified `dao.star` architecture (public/chp/blog/daostar-unified-app-development.blog) describes a terminal-agnostic application core (`yin.vm` continuations + domain datoms) that projects UI state into semantic `dao.gui` datoms on `dao.stream`, observed by two peer views on the SAME stream:
- **Peer View A**: `dao.postgraphics` (Layer 1 semantic visual IR) → `yang.postgraphics.*` stream compilers (Layer 2) → `dao.nao.wgpu` (Layer 3 stream substrate + single-writer custodian) → thin wgpu terminals (desktop/mobile/browser WebGPU/gaming/VR).
- **Peer View B**: `dao.html` (semantic HTML5/ARIA + Datastar SSE over `dao.stream.http.server`) → browser DOM.

The `dao.postgraphics` v11 stack itself is implemented through Phase 4 (P0–P4 landed on master; P4 exit gate 276 tests / 5,747 assertions, zero host ABI additions; 5-platform Earth/Moon demos green). `dao.gui.compiler/compile-world` emits the World; `dao.gui.event` normalizes semantic input; `yang.postgraphics.wgpu` + `composer_flow` lower and compose; `dao.nao.wgpu` custodies.

**The gap**: the peer-view adapter itself does not exist. There is no stream-level interpreter that reads `dao.gui` datoms from a `dao.stream` cursor and drives `compile-world` → `World` → `yang.postgraphics.*` → command streams/effects; `dao.gui` today is a compiler API driven by `dao.gui.runtime` (atom-watching, function-call, not stream). `src/cljc/dao/star/*` has zero references to `dao.gui`/`dao.postgraphics`. `dao.html.md` is design/proposed. `dao.gui.v2.md` §"Peer-view architecture" states the target; the glue is missing.

Read before designing:
- public/chp/blog/daostar-unified-app-development.blog (Peer View A/B, the claims)
- docs/design/dao.postgraphics.v11.md (Layers 1–3, §2.2 negative contract, §4, §5, §6)
- docs/design/dao.gui.v2.md (semantic UI model, peer-view architecture note, compile-world/compile semantics)
- docs/design/dao.html.md (Peer View B interpreter design — asymmetry to mirror)
- docs/design/dao.stream.flow.v2.md (flow/pipe/evaluate — the stream DSL the adapter would use)
- docs/design/dao.star.md + dao.star.mode2.md (core, modes, stream layout)
- src/cljc/dao/gui/compiler.cljc (compile-world / compile signatures), src/cljc/dao/gui/runtime.cljc (today's reactive runtime), src/cljc/dao/gui/event.cljc (input normalization output streams)
- src/cljc/datomworld/demo/earth_moon_host.cljc + earth_moon_session.cljc (the Boundary-1 unified host-effects pattern already proven on the Earth/Moon demos — the closest existing example of the shape)
- src/cljc/yang/postgraphics/wgpu/composer_flow.cljc (cadence composer over dao.stream.flow)

## Deliverable (design only — no code edits; READ-ONLY otherwise)
Write `collab/dao-postgraphics/1798317000-architect-peer-view-a-adapter.gemini-4-neon-high.findings.md` containing an implementable design proposal:
1. **What "dao.gui datoms on dao.stream" are** — pin the concrete representation: what is published (Immutable UI tree / World? per-node records? versioned snapshot per frame/transaction?), by whom (the app core / `dao.gui.runtime` / a projection function), and the cursor/settlement contract on `dao.stream` (use flow/evaluate, multi-cursor observers, no destructive reads; the blog's claim that A and B can attach simultaneously).
2. **Peer View A adapter contract** — the stream interpreter: cursor of dao.gui datoms → `compile-world` (measured layout needs: shaping/metrics capabilities — where they come from on a stream; capability/epoch handling) → World → `yang.postgraphics.*` lowering and/or `composer_flow` → `dao.nao.wgpu` command/custodian effects → terminal. Include: where effects live (algebraic host boundary, per the Boundary-1 pattern), settlement/commit gates (provisional until complete?), backpressure/flow control, input path back (`dao.gui.event` outputs → `dao.stream` → app core).
3. **Peer View B symmetry** — the dao.html interpreter on the same stream (link dao.html.md; state what's already designed there vs missing).
4. **What exists vs what is missing** — concrete cite of the modules that already do the hard work (compile-world, composer_flow, flow/evaluate, earth_moon_host Boundary-1, dao.nao.wgpu.boundary/command, custodian) and the exact adapter layer to build, with a **minimal first slice** (smallest end-to-end path: e.g. a dao.gui form/datoms → World → wgpu command stream on the mock boundary, JVM, testable) plus acceptance gate and risks.
5. **Open decisions for the owner** — any contract choice needing ratification (e.g. datom representation, snapshot vs delta, cadence binding, which runtime hosts first).

Keep it ruling-shaped: decisions + contracts + gates + cites (file:line or doc section). Do not implement.