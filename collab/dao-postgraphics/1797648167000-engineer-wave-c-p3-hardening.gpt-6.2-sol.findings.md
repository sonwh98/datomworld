Completed-GMT: 2026-12-19 02:47:48 GMT
Completed-Local: 2026-12-19 09:47:48 +0700 (Indochina Time)
Coding-Agent: codex (gpt-6.2-sol)
Session-ID: 01a28c2e-44e5-7e51-8570-668a1abc2c70
# Wave C deferred test hardening

Implemented P3-2, P3-4 and P3-5 from review `1797373800000`. Commit `5364562e80345fdf83004491835bf4f52ee3b3c4` was pushed to `origin/feat/postgraphics-v11-p3-hardening` from base `b9b85b75c`.

| Review item | Fixture in `yang.postgraphics.wgpu.composer-test` | Assertion |
|---|---|---|
| P3-2 | `snapshot-byte-cap` | Two individually admissible 32 MiB tracking samples fill the ring's 64 MiB budget. A third sample pushes occupancy one byte over budget and returns `[:fault :snapshot]`. The two retained samples survive the refusal. The `remember` docstring records the driver's obligation to supply `:bytes`. |
| P3-4 | `sealed-render-target-hazards`, `:aliased-target` and `:simultaneous-use` cases | Two seals supply the setup and the render step. The boundary refuses the pass when two color attachments name one physical target or when a shader samples the attached texture at the same mip. Each refusal returns `:validation`, emits no effects and preserves custody. The paired controls dispatch with two independent textures or with sampling at a different mip. |
| P3-5 | `tracking-ring-overflow-adopts-latest-complete` | Five complete samples leave positions 83–86 in the four-slot ring. Latching selects position 86 and its exact pose and sample time. An explicit incomplete sample returns `[:fault :snapshot]`. |
| P3-5 | `backward-request-after-receipt-eviction` | A composer proposal with ID `[1 0]` is appended after the boundary advances to `[2 0]` and evicts the earlier receipt. The boundary returns a correlated `:stale` refusal with identical state and no effects. A freshly linked probe with the same payload dispatches. |

Wave D1 moved the render hazards into `dao.nao.wgpu.boundary`, which exposes one `:validation` reason for both cases. The historical composer fault names label the fixtures. Backward ID coverage uses the boundary's request floor after receipt eviction. No product behavior change was needed.

| Composer namespace lane | Tests | Assertions | Failures | Errors |
|---|---:|---:|---:|---:|
| JVM | 17 | 105 | 0 | 0 |
| CLJS (Node) | 17 | 105 | 0 | 0 |
| CLJD (Dart via Flutter) | 17 | 105 | 0 | 0 |
| Jolt (Chez, `45fe5194b76c25bb94175b9eb3bff122916c82a8`) | 17 | 105 | 0 | 0 |

The four new tests account for 28 assertions within each namespace run. The standard Dart run passed all 17 tests. A disposable copy of the generated Dart suite measured 105 successful assertion calls, including 5 for the byte cap, 10 for the two render hazards, 6 for tracking overflow and 7 for backward requests. Jolt reported zero namespace load failures. clj-kondo passed with zero warnings or errors, and both working-tree and committed-diff whitespace checks passed.
