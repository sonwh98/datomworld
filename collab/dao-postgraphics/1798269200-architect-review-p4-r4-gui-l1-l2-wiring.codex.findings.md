# Lead System Architect — Read-only review

**COMMIT SIGN-OFF: REJECT**

Reviewed the complete four-file diff against `f9a2075de`. No P0 or P1 defects identified. **Three P2 findings remain**, confirmed through independent JVM probes.

## P2 findings

### 1. Sink coverage remains inconsistent between layers

`profile.cljc:1407–1433`, `ui.cljc:3298–3313`

The §3.1 card passes, but the coverage bridge still produces both false acceptance and false refusal.

| Probe | Layer 1 | Layer 2 |
|---|---|---|
| Shadow without `:vector/rich-styling` | Refused | `:ok` |
| Opacity 0.5 with only `:shadow` combination | Refused | `:ok` |
| Multiply blend with `:multiply` combination | Covered | Refused |

The bridge treats unrelated isolation combinations as interchangeable and omits rich-styling requirements for shadows and backdrops.

**Required fix:** Derive coverage from `world/node-descriptors` and `world/node-combinations`, enforcing the specific requested combinations.

### 2. Scoped references discard root identity

`ui.cljc:3224–3235`

`resolve-node-ref` extracts only the second element of `[root-addr node-id]`.

Independent probe against a `:root/a` World returned:

```clojure
[:root/b :x] → {:id :x, :status :ok}
```

This violates the root-matching invariant enforced by `world.cljc:2176–2178` and can silently render the wrong node.

**Required fix:** Validate the reference root against the owning World and refuse mismatches.

### 3. Unsupported paint diagnostics can still be masked

`ui.cljc:3302–3315`

A `:conic` fill combined with a dashed stroke under a sink lacking rich styling produces:

```clojure
{:status :refused, :reason :effect-unsupported}
```

Expected `:unsupported-paint`. The new predicate excludes unsupported gradients from coverage requests, but another effect can still trigger coverage refusal first.

**Required fix:** Validate paint kinds before evaluating effect coverage.

## Original finding disposition

| Finding | Assessment |
|---|---|
| Canonical Jing digest | Closed on code inspection and JVM |
| Unified sink coverage | Partially closed |
| Gradient source/interpolation separation | Closed |
| Scoped World dereferencing | Partially closed |
| Paragraph `:id` preservation | Closed |

Cross-host digest execution remains unverified outside the JVM.

## Independent verification

| Check | Result |
|---|---|
| Requested JVM command | 44 tests, 1,924 assertions, 0 failures, 0 errors |
| Actual dependency-test namespace | 2 tests, 57 assertions, 0 failures, 0 errors |
| Native WGPU diff | Exit 0, unchanged |
| Tracked diff scope | Exactly four requested files |

The requested command silently skips `dao.postgraphics.dependency-test`. The existing namespace is `yang.postgraphics.dependency-test`, which I ran separately.

No files edited, committed, or staged.

**COMMIT SIGN-OFF: REJECT**