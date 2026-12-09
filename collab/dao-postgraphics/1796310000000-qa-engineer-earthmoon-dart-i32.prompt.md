Created-GMT: 2026-12-05 04:3x GMT
Created-Local: 2026-12-05 11:3x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on jupiter (the dart red reproduces there)
Task-ID: 1796310000000-qa-engineer-earthmoon-dart-i32

# Task: attribute the earth-moon demo dart-only i32 red (1F, frame-encode)

Role: QA, TDD and Verification Engineer

## Evidence of record (tip 8cf33bfb, jupiter dart leg)

`bb test:sub:cljd demo world` → 10 namespaces / 73 tests / **1 failure**:

```
datomworld.demo.earth-moon-mac-test/frame-encode-is-deterministic-and-decodable [E]
  #error {:message "i32 out of range", :data {:code -7}}
  lib/cljd-out/dao/postgraphics/binary.dart 1944  i32
  lib/cljd-out/dao/postgraphics/binary.dart 1723  encode_commands.<fn>.<fn>
```

JVM (`test:sub:clj demo world`) → 12ns / 89t / **0F** — dart-only.

## Prior art (read before diagnosing — this is the SAME bug family)

Three identical-shape reds were just fixed on master:
- `fix/wgpu-renderer-dart-i32` (c7222d57): scissor clamp could select the
  double-valued viewport width → integer pixel bounds supplied at source.
- `fix/image-vertices-assoc` (3c194708): ClojureDart multi-pair vector `assoc`
  appended a map to each vertex → two single-pair assocs preserve the flat row.
- `46d3407e`: the `:f32-bits` test adapter (unrelated to this).

The common mechanism: **ClojureDart `/` yields a double (and multi-pair `assoc`
can append a map), so a value destined for an `:i32` field arrives non-integer.**
The `i32` encoder's range check is the CONTRACT — do NOT weaken it.

## Mission (attribute first)

1. Fresh worktree at `origin/master` (8cf33bfb+); `bb gen:antlr`, `bb deps:npm`,
   `bb build:yin-repl-peer`. Reproduce the row:
   `bb src/dev/cljd_agg.clj --only datomworld.demo.earth-moon-mac-test`.
   Capture the exact field + the value/type reaching `i32` (dart-safe printing:
   `(int? x)` / `(double? x)` tests, not pr-str on raw dart values).
2. Trace the field to its producing site (the earth-moon frame construction, or
   the shared postgraphics encode the demo reuses).
3. Classify:
   - (a) stale golden — only if the demo's frame bytes legitimately changed and
     the encode is correct (unlikely for an i32 out-of-range throw).
   - (c) production defect — a double/map reaching i32 at a producing site.
     Fix AT THE PRODUCING SITE (integer coercion or correct construction),
     mirroring the two landed precedents. This is the expected class.
   - (d) dart environment.
4. Fix authority: (c) fix at the producing site in `src/` (or the demo's frame
   construction); minimal diff. If the true fix must change the shared
   postgraphics encode broadly, STOP and report (route to the owning seat).

## Verification (scoped only)

`bb src/dev/cljd_agg.clj --only datomworld.demo.earth-moon-mac-test` → 0F,
TWICE (fresh builds); JVM `clojure -M:test -n datomworld.demo.earth-moon-mac-test`
→ 0F (no regression); kondo clean on edited files.

## Deliverables

Branch `fix/earthmoon-dart-i32`, push. Findings
`collab/dao-postgraphics/1796310000000-qa-engineer-earthmoon-dart-i32.codex-gpt-6.1-terra.findings.md`
(the field, the producing site, the fix, every rc). Never merge to master
yourself — the master-green seat countersigns and lands.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
