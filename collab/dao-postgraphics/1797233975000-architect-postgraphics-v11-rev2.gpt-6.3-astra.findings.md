**Revision 2 completed** — [dao.postgraphics.v11.md](docs/design/dao.postgraphics.v11.md), 477 lines.

All 32 findings have been addressed in the specification. The revised architecture separates World, Observation/Composition and Device Custody, with simulation advancing independently of presentation.

## 1. Independent Architect Review — GLM-5.4

| Finding | Resolution | Updated sections / lines |
|---|---|---|
| BLOCKER 1 | Independent physics interpreter and immutable field revisions | §3.2–3.2.1, 165–194; §5.2, 288–304 |
| BLOCKER 2 | Observer-independent World and separate viewing context | §1, 31–33; §3.2, 144–178; §3.2.2, 196–210 |
| BLOCKER 3 | Symbolic surface targets and atomic acquisition | §6.1, 310–339 |
| MAJOR 1 | Profile schema, contributor SPI and confined UAST compilation | §2.1.1–2.1.2, 76–96 |
| MAJOR 2 | Jing canonical encoding and BLAKE3 addressing | §2.1, 65–67 |
| MAJOR 3 | Retention, writer fencing, idle attachment and sink handoff | §4, 228–246; §4.2, 262–273 |
| MAJOR 4 | Graphics composer separated from generic custodian | §5.2, 288–304; §6.2, 345–347 |
| MAJOR 5 | Event geometry, occurrence routing, focus and spatial picking | §4.1, 248–258 |
| MAJOR 6 | Transparency, multiple clocks, portals and media metadata | §2.1, 50–61; §3, 138–222; §5.2, 302–304 |
| MAJOR 7 | GUI migration, peer decoupling and baseline retirement | §7, 420–435; §8, 441–447 |
| MINOR 1 | Authoritative archival versus ephemeral projections | §1, 39–42 |
| MINOR 2 | Root-scoped `dao.space` entities | §2.1, 48 |
| MINOR 3 | Default color space and lighting direction | §2.1.1, 79–87; §3, 138, 178 |
| MINOR 4 | Async readback, structural descriptors and single queue | §6, 312–347, 395 |
| MINOR 5 | Backdrop isolation and nested-group verification | §3.1, 138; §5.2, 304; §9, 461 |
| NIT | Yang link, halo expansion units and ABI queries | §1, 31; §5.1, 285; §6.4, 387 |

## 2. Graphics & Systems Engineer Review — Qwen4-Max

| Finding | Resolution | Updated sections / lines |
|---|---|---|
| MAJOR 1 | Cross-host numeric normalization and golden vectors | §2.1, 65; §9, 455 |
| MAJOR 2 | Merkle sharing and 10k-node admission benchmark | §2.1, 67; §9, 456 |
| MAJOR 3 | Exact cent-boundary halo algorithm | §5.1, 285; §9, 460 |
| MAJOR 4 | 40-byte codec header, surface generation and blob offsets | §6.4, 391; §9, 464 |
| MAJOR 5 | Canonical `[lo hi]` u64 reducer representation | §6.4, 389 |
| MAJOR 6 | Material compilation and specialization cache keys | §2.1.2, 92–96; §6.1, 341–343 |
| MAJOR 7 | Greenfield glTF/video modules and offline fixtures | §7, 423; §9, 466–471 |
| MAJOR 8 | External-texture bindings and color conversion ownership | §3.3, 220–222; §6, 341, 381; §8, 444 |
| MINOR 1 | Explicit 18-symbol native ABI | §6.4, 387 |
| MINOR 2 | Surface presentation and asynchronous versus test readback | §6.1, 339; §6.4, 395 |
| MINOR 3 | Synchronous destroy acknowledgement semantics | §6.3, 374 |
| MINOR 4 | Ping-pong retirement and CPU/GPU precision tolerances | §3.2.1, 190–194; §6.2, 361 |
| MINOR 5 | Per-host shaping providers and cluster verification | §4.1, 260; §9, 459 |
| MINOR 6 | Device-space backdrop extent, format and MSAA | §5.2, 304 |
| NIT 1 | Non-blocking browser LOC target | §6.4, 385; §8, 443 |
| NIT 2 | Accurate existing WGSL inventory | §7, 427 |

## 3. Verification

- Read both reviews in full before editing.
- Parsed all **10 EDN examples** successfully.
- Verified all **15 relative Markdown links** resolve.
- Checked Markdown tables, inline-code delimiters and removal of superseded architectural tokens.
- Confirmed v10 remains unchanged.
- Executed no Git write commands.

The requested status check returned:

```text
 M test/yang/call/depth_probe.edn
?? docs/design/dao.postgraphics.v11.md
```

**Workspace caveat:** `depth_probe.edn` was already modified before this revision. Its checksum remained identical throughout my work. The v11 specification is the only file I edited.

The implementation benchmarks, cross-runtime parity tests and hardware probes remain future execution gates. Revision 2 is ready for independent re-review.