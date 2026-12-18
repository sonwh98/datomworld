Created-GMT: 2026-12-18 01:10:00 GMT
Created-Local: 2026-12-18 08:10:00 +07 (Indochina Time)
Coding-Agent: codex
Session-ID: pending (new thread at dispatch)
# Task: DaoStar peer-terminal demo slice (Option B — one World, two terminals, headless GPU leg)
Role: Frontend & Graphics Engineer (integration demo, bounded)
Implementers:
- Model: gpt-6.2-sol | Assigned: pending dispatch after Wave A lands | Status: pending | Rationale: cross-stack integration slice exercising dao.star + v11 A/B/C together; informs Wave D's brief (its demo section will absorb this)

## Goal (agreed with owner 2026-12-18, "as recommended")
Demonstrate the DaoStar thesis from `public/chp/blog/daostar-unified-app-development.blog` on TODAY'S merged stack, honestly labeled as the pre-Wave-D shape:

**One application core → one `dao.stream` → two peer terminals, with byte-verifiable semantic identity between them:**
- **Peer A — `dao.html` (HTML/SSE):** the semantic-HTML terminal over `dao.stream.http.server` + `dao.star` driver machinery (SSE patches, POST/interaction events back onto the stream). Runs as a real browser tab at a localhost URL.
- **Peer B — v11 GPU path (headless):** World → `yang.postgraphics` catalog selection → sibling compilers/composer → closed positional plan → `dao.nao.wgpu.schema/encode` (NWGP wire bytes) → `custodian/step` + `dao.nao.wgpu.mock` execution → correlated facts + a deterministic pixel readback cross-checked against the CPU oracle (`dao.postgraphics.raster/render-2d!`) on a small fixed scene.

## Preconditions (all must be true at dispatch)
- master contains Wave A (`feat/postgraphics-v11-p2-wave-a` merged; `compile-world` live) — orchestrator verifies before dispatch.
- Waves B/C + bfix already in master (they are: `03bc13ff`).

## Hard rules
- **This is a demo slice, not a Wave D down payment**: build under `tools/daostar-demo/` (+ at most new files under `demo/` if the repo convention fits); do NOT create `src/cljs/dao/nao/wgpu/web.cljs`, do NOT touch `bb.edn`, `shadow-cljs.edn`, `src/dev/subsystems.edn`, or any Wave D owned path (that's D's exclusive ownership per blueprint §2.3.1 — collision here would poison the wave plan).
- Consume APIs as merged; if an API gap blocks a leg, record it in findings as a Wave D input (that's a primary VALUE of this slice) — do not patch B/C/A sources.
- No commits/pushes; targeted runs only; quiet-host NOT required (functional demo, no timing claims — do not print benchmark numbers).

## Deliverables
1. A one-command runner (`tools/daostar-demo/run.sh` or documented clj/node invocations) starting: app core + HTTP/SSE server on a fixed localhost port + headless GPU leg producing a PNG/EDN readback artifact.
2. `demo.html`-equivalent: minimal semantic HTML page (Datastar-style SSE patches, no JS framework beyond what dao.star already ships) rendering a small shared-notes or counter app: list, input field, button.
3. GPU-leg parity panel: for the same World revision, prints/asserts:
   - identical `:world-addr`/digest across peers;
   - attempt-id + frozen selection equality (composer output vs what the HTML projection consumed);
   - wire round-trip (encode→decode→encode byte-identity — cheap reuse of B's codec tests);
   - CPU-oracle pixel agreement (bounded to the ≤2/255 SDR budget) on 3–5 probe points of a fixed mini-scene (rounded rect + text glyph run + tinted image placeholder is enough);
   - one live interaction loop: POST an action from the HTML peer → World revision N+1 → both peers observably advance (SSE patch + new plan digest), input cursor independence demonstrated (a third passive cursor dumping stream facts).
4. `collab/dao-postgraphics/1797385000000-engineer-daostar-peer-demo.gpt-6.2-sol.findings.md`: what worked first try, every API gap hit (phrased as Wave D requirements!), screenshot/ASCII of the browser tab + readback artifacts, exact launch commands, and a candid "what this cannot yet show" list (live WebGPU tab → Wave D; XR → P3; scoped-HTML projector → future).

## Definition of done
Owner can run one command and see a browser tab and a terminal panel advancing together from one stream, with all five parity assertions passing. Findings file's API-gap list reviewed by the orchestrator as an input to the Wave D brief.
