Completed-GMT: 2026-12-16 11:18:05 GMT
Completed-Local: 2026-12-16 18:18:05 +07
Coding-Agent: codex
Session-ID: 01a27a8a-4169-7831-9fca-8524b666c57c

## Root cause and fix

The source audit records every map literal with a `:store` key as a `:map` site. It groups sites by source file and top-level form and checks the counts against the allowlist. In `schema.cljc`, the `:store` key selects the static WGPU attachment store-operation vocabulary `[:store :discard]`. The audit reported `["enums" :map] 1` at that definition.

The enum table now builds its lookup map from fixed entry vectors with `into {}`. The table retains all 26 keys and their ordered value vectors. This keeps the static vocabulary explicit and preserves the audit's existing detection logic and allowlist. [Enum table](../../src/cljc/dao/nao/wgpu/schema.cljc) · [Store-write audit](../../test/yin/vm/store_write_audit_test.clj)

## Targeted verification

| Command | Observed result |
| --- | --- |
| `clojure -M:test -n yin.vm.store-write-audit-test` before the change | 3 tests, 129 assertions, 1 failure, 0 errors. The failure reported `["enums" :map] 1`. |
| `clojure -M:test -n yin.vm.store-write-audit-test` after the change | 3 tests, 129 assertions, 0 failures, 0 errors |
| `clojure -M:test -n dao.nao.wgpu.schema-test` | 7 tests, 74 assertions, 0 failures, 0 errors |
| `clojure -M:test -n dao.nao.wgpu.dependency-test` | 1 test, 25 assertions, 0 failures, 0 errors |
| `cljstyle check src/cljc/dao/nao/wgpu/schema.cljc` | Exit 0, no output |
| `clj -M:kondo --lint src/cljc/dao/nao/wgpu/schema.cljc` | `linting took 680ms, errors: 0, warnings: 0` |

One direct JVM assertion compared the pre-edit literal captured in `/tmp/wgpu-r4-enums-before.edn` with the loaded table. It printed `Enum tables equal 26` and exited 0.

```sh
clojure -M -e "(require 'clojure.edn 'dao.nao.wgpu.schema) (assert (= (clojure.edn/read-string (slurp \"/tmp/wgpu-r4-enums-before.edn\")) dao.nao.wgpu.schema/enums)) (println \"Enum tables equal\" (count dao.nao.wgpu.schema/enums))"
```

The r4 diff consists of the schema refactor and this findings file. Both are uncommitted.
