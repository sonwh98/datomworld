# Concise P4-R3 Remote Session Fencing Implementation Spec (1-Page Brief)

- Role: Architect (read-only, keep output concise — ~60–90 lines max)
- Repo: `/Users/sto/workspace/datomworld` (`master` @ `cc1771b37`)
- Read ONLY:
  1. `src/cljc/dao/stream/remote.cljc` (scan key entrypoints)
  2. `src/cljc/dao/nao/wgpu/boundary.cljc` (epoch/device/refusal conventions)
  3. `collab/dao-postgraphics/1798238500-architect-p4-second-opinion.gpt-6.3-astra.findings.md` (D2 tightening)

## Deliverable (Concise 1-Page Blueprint for the P4-R3 Engineer)
Provide a crisp, concrete implementation plan for **P4-R3 (Remote Session Fencing over `dao.stream.remote`, zero host ABI additions)**:
1. **Files to add/edit** (e.g. `src/cljc/dao/nao/wgpu/remote.cljc` + `test/dao/nao/wgpu/remote_test.cljc`, zero edits to `native/jolt-wgpu/`).
2. **Negotiation-before-compile handshake** (contract version, limits, features, surface slots, provider bindings).
3. **Executing-device epoch authority**: how epoch increments on reconnect, how stale-epoch commands/writes are rejected atomically, why physical IDs never cross epochs, and why uncertain submissions (`:acceptance-unknown`) are never retried.
4. **5 must-have regression tests** proving the V:521 Terminal Portability P4 falsifiers.
