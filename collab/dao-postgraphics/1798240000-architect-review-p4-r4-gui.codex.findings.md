Completed-GMT: 2026-12-25 22:56:51 GMT  
Completed-Local: 2026-12-26 05:56:51 Asia/Ho_Chi_Minh

## P1 — Blocking findings

| Location | Finding |
|---|---|
| `ui.cljc:1251–1257`, `profile.cljc:1242–1268` | **Fail-open capability admission.** Missing sink evidence grants coverage. GUI coverage also ignores required feature levels and output-space compatibility. Enforce resolved-profile coverage before lowering. |
| `ui.cljc:1419–1451` | **Outside-root bleed.** A prefix belonging to a different isolation root is accepted and reported as `:outside-root-bleed? false`. Reproduced directly. Validate prefix ownership against the active isolation root. |
| `ui.cljc:1696–1712` | **Stale prefix alias.** Nested non-isolated groups discard their final prefix revision. Reproduced identical snapshot keys for the second nested backdrop and the following sibling. Propagate the resulting revision through recursion. |
| `ui.cljc:1686–1722` | **Incorrect composition.** Group transforms are ignored, layer blur disappears, and clip bounds are not propagated to descendants. A translated, blurred group returned unchanged clip coordinates and no blur plan. |
| `ui.cljc:1473–1552` | **Styled-run contract violated.** Missing shaping evidence defaults to success. Estimated per-character advances fabricate cluster and caret maps. Path placement, bidi, ligatures and shaping features are discarded. Consume pinned shaping results or refuse. |
| `ui.cljc:1637–1645` | **Silent paint loss and color-space corruption.** The §3.1 gradient example produces no fill pass. Encoded colors lose their space tag without conversion. Implement the declared semantics or refuse unsupported paint. |
| `ui.cljc:1747–1755`, `gui_composition_test.cljc:120–124` | **CPU-oracle parity invalid.** A non-isolated group composites its destination twice. A transparent child over alpha `0.5` produced `0.75`. The parity test compares two paths using the same blend implementation, without evaluating lowered output. |

## P2 — Additional findings

- `ui.cljc:1555–1592` — Projective clipping rejects any corner behind the homogeneous plane instead of clipping before division. The fixture exercises affine translation only.
- `ui.cljc:1724–1732` — Portal isolation keys omit content and prefix dependencies. Different-camera fixtures do not establish safe reuse under changing content.
- `profile.cljc:995–1011` — Gaussian kernel allocation is unbounded for finite sigma, including during semantic validation. Large valid inputs can exhaust memory.

## Verified

- Layer 1 semantic definitions contain no identified §2.2 device vocabulary leaks.
- Explicit mandatory-isolation disablement and missing isolation capability are refused by the profile helpers.
- `native/jolt-wgpu/` unchanged. No host ABI additions.
- Reader conditionals correctly prioritize `:cljd` over `:clj`.
- JVM tests passed **12 tests, 326 assertions, zero failures**. Independent probes exposed the blocking defects above. CLJS, CLJD and device execution remain unverified.
- Review completed read-only.

COMMIT SIGN-OFF: REJECT