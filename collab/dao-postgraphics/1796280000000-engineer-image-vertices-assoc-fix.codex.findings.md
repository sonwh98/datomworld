# Image vertex association fix

Base: origin/master `46d3407eadeb67452305dc532c3cdd33eab999b1`; branch `fix/image-vertices-assoc`.

The solid vertex constructor emits 12 numeric fields. Image geometry updates UV slots 3 and 4 on those rows. ClojureDart's multi-pair vector `assoc` appended a map; using two single-pair vector associations preserves the 12-field row. The change is confined to `path/image-vertices`; float serialization is unchanged.

Verification:

- Before fix: `bb src/dev/cljd_agg.clj --only dao.postgraphics.wgpu-renderer-test` — 25 passed, 1 failed, lifecycle expected `[0]`, actual `[2]`.
- After fix: same command twice — 26 passed, 0 failed each time.
- `clojure -M:test -n dao.postgraphics.wgpu-renderer-test` — 26 tests, 537 assertions, 0 failures, 0 errors.
- `clj -M:kondo --lint src/cljc/dao/postgraphics/path.cljc` — 0 errors, 3 warnings at lines 194 and 335, outside the edit. Baseline file has the same three warnings (temporary baseline filename additionally causes the expected namespace/file mismatch). No new warnings; strictly warning-free lint is not met without an out-of-scope edit.
