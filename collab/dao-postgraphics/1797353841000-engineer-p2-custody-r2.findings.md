Completed-GMT: 2026-12-15 17:26:07 GMT
Completed-Local: 2026-12-16 00:26:07 +07
Coding-Agent: codex
Session-ID: 01a27a8a-4169-7831-9fca-8524b666c57c

## Worktree

Branch `feat/postgraphics-v11-p2-custody` at `81c9a588`. Changes are uncommitted. The r1 prompt and logs and the r2 prompt and log were already present.

| File | Lines | Delivered |
| --- | ---: | --- |
| `src/cljc/dao/nao/wgpu/word.cljc` | 78 | Checked u64 pairs with carry, borrow and limb multiplication |
| `src/cljc/dao/nao/wgpu/schema.cljc` | 797 | Positional record dictionary, codec, descriptor hash inputs and manifest shape checks |
| `src/cljc/dao/nao/wgpu/ledger.cljc` | 193 | Overlapping residency budgets, rounded footprints, reservation phases and eviction order |
| `src/cljc/dao/nao/wgpu/custody.cljc` | 1210 | Admission, reference validation, surface and epoch fencing, realization, claims and asynchronous settlement |
| `src/cljc/dao/nao/wgpu/mock.cljc` | 102 | Deterministic command replay, evidence and accounting |
| `test/dao/nao/wgpu/schema_test.cljc` | 213 | Goldens, all 17 mutations, standalone D, truncation, trailing bytes, strict UTF-8, pairs and manifests |
| `test/dao/nao/wgpu/custody_test.cljc` | 388 | Packet F replay, 16-image pan across 1,000 frames, two surfaces at budget, standalone compute, atlas, transient and async lifecycle evidence |
| `test/dao/nao/wgpu/dependency_test.clj` | 68 | Recursive source import audit for CLJ, CLJS, CLJD and Jolt, plus cycle checks |

R1 left the pair arithmetic, structural schema and codec, ledger primitives, and the first half of custody through resource and transfer validation. R2 finished the reducer and the mock, extended the codec with canonical descriptor bytes and inline products, and added the tests and verification.

## Packet E BLAKE3 audit

Compiled the upstream BLAKE3 v1.8.7 C reference from the local vendor cache using the portable backend. Hashed the exact 256 bytes at packet offsets `[896,1152)`. These bytes exclude the entry-point names, specialization constant name and blob padding. The reference returned `786384e469794afba51f0dafd03fd0648d4bdefad58a667519af23cfd4011101`, identical to the published bytes at `[56,88)`. The same executable returned `af1349b9f5f9a1a6a0404dea36dcc9499bcb25c9adc112b7cc9a93cae41f3262` for empty input. The portable test checks the source slice, published digest slice and each host's BLAKE3 result. Packet E needs no digest correction.

## Contract decisions and remaining gaps

- The two-surface task cap applies to custody, including pending attachments. The codec preserves the ratified header and accepts positive u32 slot IDs. Image pan coverage uses 16 separately bound images and geometry buffers without allocating during 1,000 frames of 16 draws each.
- The reducer accepts resolved physical batches under the requested `dao.nao.wgpu.custody` namespace. A local controller supplies append disposition, compiled shader reflection, atlas claims and write results, provider fences and synchronous reclaim evidence. The mock models one device and returns trace data separately from state.
- Structural residency keys combine BLAKE3 over canonical descriptor bytes with full normalized descriptor equality, including dependencies. Mutable storage identity includes epoch and physical ID. Provider/device footprint overrides are explicit inputs. Eviction uses synchronous child-before-parent evidence, and a drain-only reclaim path preserves charges and pins on failure.
- **Remaining contract gaps.** Symbolic-plan lowering and full per-command proof of declared access intervals are absent. Mock admission handles the implemented shader, binding, attachment and copy checks, but does not establish full WebGPU initialization, shader-interface or hazard validation. Reflection is checked against supplied entry/constant evidence when configured. Transient storage uses independently charged immutable entries and explicit credits. Suballocation in a shared arena and full no-proof reuse policy are absent. External fencing uses a single composed provider fence rather than tracking a set of consumer fences. The mock leaves readback mapping and result delivery as explicit events. The tests cover the portable custody scenarios above, not each legacy renderer test or every negative WebGPU case.
- The semantic and frontend checks validate manifest shape. The client owns actual address resolution, closure verification and immutable catalog installation.

## Targeted verification

### Formatting and lint

```text
cljstyle check src/cljc/dao/nao/wgpu/ test/dao/nao/wgpu/
[exit 0, no output]

clj -M:kondo --lint src/cljc/dao/nao/wgpu/ test/dao/nao/wgpu/
Loading initial Timbre config from: :default
linting took 1668ms, errors: 0, warnings: 0
```

### JVM

| Command | Observed summary |
| --- | --- |
| `clj -M:test -r '^dao\.nao\.wgpu\..*-test$'` | `Ran 21 tests containing 196 assertions.` |
| `clojure -M:test -n dao.nao.wgpu.schema-test` | `Ran 6 tests containing 71 assertions.` |
| `clojure -M:test -n dao.nao.wgpu.custody-test` | `Ran 14 tests containing 100 assertions.` |
| `clojure -M:test -n dao.nao.wgpu.dependency-test` | `Ran 1 tests containing 25 assertions.` |

Each command reported `0 failures, 0 errors.` The audit found zero upper-layer imports and zero cycles in the target-specific source closures.

### Node ClojureScript

Used JDK 21 and a scratch checkout with the unmodified project build plus a focused Shadow node-test entry named `wgpu-test`, filtered to the two portable namespaces. The focused entry was outside the worktree.

```text
bb build:yin-repl-node
[:yin-repl] Build completed. (278 files, 277 compiled, 0 warnings, 11.40s)

clojure -M:cljs -m shadow.cljs.devtools.cli compile wgpu-test
[:wgpu-test] Build completed. (65 files, 4 compiled, 0 warnings, 2.53s)

node target/wgpu-node-tests.js --test=dao.nao.wgpu.schema-test
Ran 6 tests containing 71 assertions.
0 failures, 0 errors.

node target/wgpu-node-tests.js --test=dao.nao.wgpu.custody-test
Ran 14 tests containing 100 assertions.
0 failures, 0 errors.
```

Babashka's subprocess cleanup printed `Operation not permitted (sysctl failed)` during the sandboxed REPL build. The build and both focused Node runs exited 0.

### ClojureDart

Ran the shared aggregator for each namespace. Used scratch copies of Flutter, the Pub cache and project asset inputs. The local wrapper used offline Pub resolution. The ordinary sandboxed run compiled both namespaces and failed at Flutter test initialization with `Failed to create server socket (OS Error: Operation not permitted, errno = 1), address = 127.0.0.1, port = 0`. Both reruns with loopback access exited 0.

```sh
env -u HTTP_PROXY -u HTTPS_PROXY -u ALL_PROXY -u http_proxy -u https_proxy -u all_proxy NO_PROXY=localhost,127.0.0.1,::1 no_proxy=localhost,127.0.0.1,::1 bb src/dev/cljd_agg.clj --only dao.nao.wgpu.schema-test
env -u HTTP_PROXY -u HTTPS_PROXY -u ALL_PROXY -u http_proxy -u https_proxy -u all_proxy NO_PROXY=localhost,127.0.0.1,::1 no_proxy=localhost,127.0.0.1,::1 bb src/dev/cljd_agg.clj --only dao.nao.wgpu.custody-test
```

The schema run printed `00:00 +6: All tests passed!`. The custody run printed `00:03 +14: All tests passed!`. Flutter reports tests and does not emit an assertion count.

### Jolt

Used Jolt 0.8.3 with only this worktree's Jolt overrides, shared source and tests on the classpath. The existing native BLAKE3 wrapper was loaded with the main checkout as working directory. The shared Jolt runner was inspected and unchanged.

```sh
wgpu_worktree=/Users/sto/workspace/datomworld-pg-v11-p2-custody
jolt -Scp "$wgpu_worktree/src/jolt:$wgpu_worktree/src/cljc:$wgpu_worktree/test" -e '(require (quote dao.nao.wgpu.custody-test)) (clojure.test/run-tests (quote dao.nao.wgpu.schema-test) (quote dao.nao.wgpu.custody-test))'
```

```text
Ran 20 tests. 171 assertions passed, 0 failures, 0 errors.
{:type :summary, :test 20, :pass 171, :fail 0, :error 0}
```

## Unrun checks

Full `bb test` was excluded by the brief. Rust/native reader interoperability, browser/WebGPU parity, platform GPU milestones and W2 timing were outside the pure custody run. No shared runner files, deployment inputs, documentation or baseline postgraphics sources were edited.
