Updated [dao.postgraphics.v11.md](docs/design/dao.postgraphics.v11.md) to 534 lines, incorporating the owner-approved Yang compiler framing.

The specification now defines three explicit layers.

| Layer | Namespace | Responsibility |
|---|---|---|
| 1 | `dao.postgraphics.*` | Universal semantic visual IR, World, Observation, spatial queries and simulation |
| 2 | `yang.postgraphics.*` | Pure stream-to-stream compilers, static specialization and cadence-paced composition |
| 3 | `dao.wgpu.*` | Generic command streams, device custody and interchangeable WGPU terminals |

## Updated sections

| Section | Lines | Changes |
|---|---:|---|
| §1 | 9–30 | Expanded Yang charter and compiler architecture |
| §2 | 31–116 | Three-tier diagram, semantic profiles and compiler boundary |
| §3 | 117–229 | Semantic domain ownership, simulation and Observation inputs |
| §4 | 230–282 | Independent sibling compilers and stream retention |
| §5 | 283–353 | `yang.frontend` manifests, lossless `yang.stage` compilation and multi-port real-time composer |
| §6 | 354–460 | Universal WGPU stream contract, custody and terminal portability |
| §7 | 461–489 | Revised namespace inventory and migration ledger |
| §8 | 490–501 | Compiler-aware P0–P4 dependencies and retirement gates |
| §9 | 502–534 | Compiler isolation, static-stage correctness, cadence and terminal-portability verification |

## Verification

- **12/12 EDN examples** parsed successfully.
- **17/17 relative Markdown links** resolve.
- The compiler manifest passed actual `yang.frontend` validation, installation, selection and incompatible-pin refusal checks.
- All **32 Revision 2 resolution checks** passed the document regression audit.
- No obsolete composer namespace, custom-slot token or persistent swapchain-view example remains.
- v10 remains unchanged. No Git write commands were executed.

**Workspace status caveat:** The requested status check still reports the pre-existing modification to `test/yang/call/depth_probe.edn`. Its checksum remained identical throughout this revision. The v11 specification is the only file I edited.

The specification is ready for Round-2 cross-family sign-off. Implementation and hardware verification remain future phase gates.