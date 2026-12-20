Completed-GMT: 2026-12-19 14:03:26 GMT
Completed-Local: 2026-12-19 21:03:26 +0700
Coding-Agent: Codex (assigned gpt-6.2-sol)
Session-ID: 01a28e9b-6364-7371-b984-7137560b2f11 (`rollout-2026-12-19T21-01-20-01a28e9b-6364-7371-b984-7137560b2f11.jsonl`)

# Wave D2 exactness gate fixes

Pushed `eca755c58b5618f7948f0b93d179f763065fd6ae` to `origin/feat/postgraphics-v11-p2-wave-d2` after both targeted JVM suites and kondo passed. The commit contains only the two test files.

## Store-write audit

Each verified literal contributes one `:map` site. The five demo sites construct WGPU render-pass color attachment descriptors. The browser site constructs a descriptor field mapping. All six uses are GPU descriptor data.

| Source and enclosing form | Quoted source line | What `:store` controls |
| --- | --- | --- |
| `src/dev/dao/postgraphics/p2_fox.clj:187` · `commands` | `:load :clear :store :store :clear (mapv #(/ % 255.0) background)}]` | Retains `:fox/color` for readback. |
| `src/dev/dao/postgraphics/p2_trace.cljc:70` · `trace` | `color {:load :clear :store :store :clear [0 0 0 1]}` | Sets the shared color store operation for the surface and the offscreen readback target. |
| `src/dev/dao/postgraphics/p2_stage.clj:117` · `commands` | `color (fn [target] {:target target :clear [0 0 0 1] :load :clear :store :store})` | Retains the linear attachment for sampling and the SDR attachment for readback. |
| `src/dev/dao/postgraphics/p2_media.cljc:72` · `trace` | `:load :clear :store :store :clear [0 0 0 1]}]` | Retains the converted media planes' RGBA output for readback. |
| `src/dev/dao/postgraphics/p2_stencil.clj:117` · `commands` | `:load :clear :store :store :clear (rgba background)}]` | Retains the text color target for readback. |
| `src/cljs/dao/nao/wgpu/web/encode.cljs:289` · `color-attachment` | `(cond-> (assoc (fields color {:load :loadOp :store :storeOp :clear :clearValue})` | Translates the descriptor field to `storeOp` for the browser render pass. |

## Host gate

`src/cljc/dao/jing/cbor.cljc` had eight `:m-entry` calls listed and six observed. The list now has six, matching the observation after the W2 fragment-cache change. The test comment cites collab findings `1797661549000` and ruling `1797665655000`. The byte-parity evidence at `338e8d577` included the independent Rust reader and the 263-case differential.

## Local verification

- `clojure -M:test -n yin.vm.store-write-audit-test` passed, with 3 tests and 129 assertions.
- `clojure -M:test -n dao.host.gate-test` passed, with 14 tests and 193 assertions.
- `clojure -M:kondo --lint test/yin/vm/store_write_audit_test.clj test/dao/host/gate_test.clj` reported zero errors and warnings.
- `git diff --check HEAD^ HEAD` passed.
