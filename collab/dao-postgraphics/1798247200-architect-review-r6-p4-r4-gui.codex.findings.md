Completed-GMT: 2026-12-26 05:44:48 GMT  
Completed-Local: 2026-12-26 12:44:48 Asia/Ho_Chi_Minh

## Round-6 findings

All four original Round-5 counterexamples pass. Independent probes identified three remaining §3.1 violations.

| Severity | File:line | Finding |
|---|---|---|
| **P1** | `ui.cljc:2650–2659` | **Affine clip bleed.** A shear transform retains only rectangular bounding-box geometry. Pixel `[150 20]` incorrectly renders red outside the transformed clip. An equivalent homogeneous matrix correctly clips it. |
| **P1** | `ui.cljc:1834–1837,1872–1874` | **Affine gradient distortion.** Under shear, the transformed local midpoint evaluates to `0.7` instead of `0.5`. The equivalent homogeneous matrix produces the correct value. Apply inverse-local sampling consistently. |
| **P1** | `ui.cljc:1587–1592` | **Partially visible paths incorrectly refused.** An open segment from `[10 10]` to `[10 -200]` under `w = 1 + 0.01y` returns `:clipped-behind-near-plane`. Clip crossing segments before division instead of discarding individual endpoints. |

## Independent verification

- Requested Clojure command passed **16 tests, 1,443 assertions, 0 failures, 0 errors**.
- Projective rounded clipping, perspective-correct gradients, untagged gradient source-space conversion and fully behind-plane refusals verified.
- Diff against `cc1771b37` and both untracked test files inspected.
- `native/jolt-wgpu/` remains untouched.
- No source files edited.

Equivalent transformations producing different observable results remain a D3 semantic correctness blocker.

COMMIT SIGN-OFF: REJECT