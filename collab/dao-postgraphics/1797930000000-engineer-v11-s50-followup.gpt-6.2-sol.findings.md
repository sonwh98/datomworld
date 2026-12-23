# v11 §5.0 wgpu settlement follow-up

Design commit `5ae3a1b6` on `feat/v11-s50-followup` changes only §5.0 (9 additions, 3 deletions).

Checked the runner, provisional records and consumer verdicts against `yang.postgraphics.wgpu` and the quotation against Flow v2 A9. The v11 file contained no `prepared` matches before or after the edit. The EOF example now explicitly applies to `yang.stage` transforms.

The text before §5.0 and from §5.1 onward compared byte-for-byte equal, including §9 and all gates and tiers. `git diff --check` passed. No code changed or runtime tests ran.

## Design diff

```diff
diff --git a/docs/design/dao.postgraphics.v11.md b/docs/design/dao.postgraphics.v11.md
index bda12f7cf..ac1ff5327 100644
--- a/docs/design/dao.postgraphics.v11.md
+++ b/docs/design/dao.postgraphics.v11.md
@@ -297 +297 @@ Implement the reducer first. In P4 extend [dao.stream.flow](dao.stream.flow.md)
-The manifest’s `:interpreter` pins the lowering function that serves as the [Flow interpreter](./dao.stream.flow.v2.md#interpreter).
+The manifest’s `:interpreter` pins the lowering function that serves as the [Flow interpreter](./dao.stream.flow.v2.md#interpreter). In the words of A9, “An interpreter is a curried function. Applied to a value it answers a value.”
@@ -317 +317,7 @@ Validate portable data with `yang.frontend/validate`. Resolve fixture aliases to
-Use [yang.stage](../../src/cljc/yang/stage.cljc) for **one lossless input per stage**. Supply all dependencies as resolved values in a work item or pinned initial state. The transform never reads another port or fetches an address. Its signature is `(transform state value) → [state' [[port value] ...]]`. Example return value after one static work item:
+The [wgpu reducer](../../src/cljc/yang/postgraphics/wgpu.cljc) compiles **one lossless input per stage** under the standard [dao.stream.flow settlement rules](./dao.stream.flow.v2.md).
+`yang.postgraphics.wgpu/evaluate` passes a finite collection or ended readable to `dao.stream.pipe/evaluate`, pipes it through optional upstream plain functions or reducers and then the wgpu reducer, and collects output or sends it to a sink.
+
+A `:seal` for accumulated members or a self-contained `:complete` input triggers generation compilation and emits provisional records `[[:artifact a] [:diagnostic d]]`. The reducer keeps reading so any trailing item faults the generation.
+Downstream consumers commit only when the settlement disposition is `:complete` and the record multiset contains exactly one expected artifact and its matching diagnostic, with nothing else. A `:partial` disposition commits nothing, even if both records arrived. On clean `:complete` settlement without an artifact, the consumer reports `:premature-end`.
+
+For stages that still use [yang.stage](../../src/cljc/yang/stage.cljc), keep **one lossless input per stage**. Supply all dependencies as resolved values in a work item or pinned initial state. The transform never reads another port or fetches an address. Its signature is `(transform state value) → [state' [[port value] ...]]`. Example return value after one static work item:
@@ -333 +339 @@ Use [yang.stage](../../src/cljc/yang/stage.cljc) for **one lossless input per st
-A transform either emits one atomic artifact-set record for a self-contained dependency-closed item or accumulates a bounded generation in its own state. In the latter case only an explicit in-band data item such as `{:kind :seal :generation 7 :count 12}` triggers validation of membership, count and closure and emission of the single complete record. Reject duplicate seals or trailing members. `yang.stage/step` flushes emissions after each input and transitions directly to `:status :end` on `:dao.stream/end` without calling `transform`. An unsealed pending generation at end is a driver fault, never a commit.
+A `yang.stage` transform either emits one atomic artifact-set record for a self-contained dependency-closed item or accumulates a bounded generation in its own state. In the latter case only an explicit in-band data item such as `{:kind :seal :generation 7 :count 12}` triggers validation of membership, count and closure and emission of the single complete record. Reject duplicate seals or trailing members. `yang.stage/step` flushes emissions after each input and transitions directly to `:status :end` on `:dao.stream/end` without calling `transform`. An unsealed pending generation at end is a driver fault, never a commit.
```
