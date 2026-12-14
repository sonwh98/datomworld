**Revision 2.1 completed** — [dao.postgraphics.v11.md](docs/design/dao.postgraphics.v11.md), 547 lines.

All Round-2 minor notes and NITs are incorporated. The three-tier architecture now reads `dao.postgraphics` → `yang.postgraphics.*` → `dao.nao.wgpu.*`.

## Change map

| Change | Sections and lines |
|---|---|
| Layer 3 namespace migration and compute-umbrella dependency isolation | §§1–2, 11–52; §5, 308–310, 364; §6, 366–449; §§7–9, 490–521 |
| Authoritative Jing hashing versus lazy ephemeral snapshot identity | §2.1, 75–81 |
| Owner-local transient assembly and immutable heterogeneous pose fields | §2.1, 79–81; §3.2, 190–192 |
| Media policy, conversion ownership and NV12/P010 lowering | §3.3, 236–238; §5.2, 360 |
| Frozen attempt selection and geometry correlation | §4, 244–269; §5.2, 348–350 |
| Explicit in-band `:seal` for static compilation generations | §5.0, 329–331 |
| Neutral presentation outcomes and opaque external-import custody | §6.2, 420; §6.3, 445 |
| Shader-module and compiled-pipeline residency accounting | §6.1, 376; §6.3, 429 |
| P2 baseline isolation and explicit Owner ratification of Android GPU retirement | §7, 484–498; §8, 508–509 |
| Extended dependency, sealing, cadence and VRAM verification | §9, 521–523, 532 |

## New performance gates

| Workload | Warm admission requirement |
|---|---|
| 10,000-node UI, three changed leaves | p95 **< 1.5 ms** |
| 10,000-node game scene, 2,000 moving entities and 100 skinned rigs | p95 **< 2.0 ms** |

Both gates specify 120 Hz over 10,000 frames. The game gate additionally checks immutable publication, lazy-digest parity and bounded GC growth (§9, lines 525–526).

## Verification

- **12/12** EDN examples parsed.
- **18/18** relative Markdown links resolved.
- Yang frontend manifest validation passed.
- **Zero** stray `dao.wgpu` or `dao/wgpu` occurrences.
- Round-1 resolutions and Yang compiler framing preserved.
- No Git write commands executed.

The requested workspace check returned exactly the expected two entries:

```text
 M test/yang/call/depth_probe.edn
?? docs/design/dao.postgraphics.v11.md
```

The pre-existing test modification retained its original checksum. Only the v11 specification was edited.

Revision 2.1 is ready for Owner ratification. Performance and hardware gates remain future implementation checks.