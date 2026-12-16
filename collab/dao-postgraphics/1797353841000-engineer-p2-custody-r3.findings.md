Completed-GMT: 2026-12-15 18:46:39 GMT
Completed-Local: 2026-12-16 01:46:39 +07
Coding-Agent: codex
Session-ID: 01a27a8a-4169-7831-9fca-8524b666c57c

## Review dispositions

1. **Duplicate leases fixed.** `src/cljc/dao/nao/wgpu/custodian.cljc:750` checks the lease at op 101 index 3. A duplicate returns `:capacity` before issue, including during the interval between append and acknowledgement. The cap counts pending and acknowledged leases. Tests at `test/dao/nao/wgpu/custodian_test.cljc:397` and `:422` cover distinct providers sharing a lease, single release, lease credit recovery and the 32-import cap.
2. **Ratified namespace restored.** `src/cljc/dao/nao/wgpu/custodian.cljc:1` defines `dao.nao.wgpu.custodian`, and `test/dao/nao/wgpu/custodian_test.cljc:1` defines `dao.nao.wgpu.custodian-test`. The mock require changed at `src/cljc/dao/nao/wgpu/mock.cljc:3`. The source-closure test still discovers the renamed namespace and checks all four target closures.
3. **Requirement admission implemented.** `src/cljc/dao/nao/wgpu/custodian.cljc:488` derives actual per-command references from the validated shadow table. It expands pipeline, group, view and attachment dependencies and incorporates bound state consumed by draws and dispatch. `:609` checks all seven operands, resolves plan-local symbols, verifies canonical descriptor keys and lease identity, matches inclusive intervals against actual uses, and enforces the revision/write rules before `activate`. Malformed plans emit a typed refusal with the same device state. Canonical bytes at `src/cljc/dao/nao/wgpu/schema.cljc:535` preserve provider and lease words as local tokens. Tests at `test/dao/nao/wgpu/custodian_test.cljc:449`, `:499`, and `:546` cover each field class, missing transitive references, unreferenced inline definitions, ordered successors, fresh dependencies and provider/lease confusion.
4. **Native boundary remains open in P3.** The §9 Rust-reader and wgpu-rs 29 ABI rows and the native Jolt dispatch probe remain unproven. The focused Jolt suite exercises the portable reducer, codec and mock. No gate tracker or native source was edited.

## Files changed in r3

- Renamed `src/cljc/dao/nao/wgpu/custody.cljc` to `src/cljc/dao/nao/wgpu/custodian.cljc` (1,367 lines).
- Renamed `test/dao/nao/wgpu/custody_test.cljc` to `test/dao/nao/wgpu/custodian_test.cljc` (558 lines).
- Updated `src/cljc/dao/nao/wgpu/mock.cljc` (104 lines) and `src/cljc/dao/nao/wgpu/schema.cljc` (800 lines).
- Added the canonical import regression to `test/dao/nao/wgpu/schema_test.cljc` (222 lines).
- Created this findings file. All changes remain uncommitted on `feat/postgraphics-v11-p2-custody` at `81c9a588`.

## Targeted verification

### Formatting, lint and JVM

| Command | Final observed result |
| --- | --- |
| `cljstyle check src/cljc/dao/nao/wgpu/ test/dao/nao/wgpu/` | Exit 0, no output |
| `clj -M:kondo --lint src/cljc/dao/nao/wgpu/ test/dao/nao/wgpu/` | `linting took 3747ms, errors: 0, warnings: 0` |
| `clj -M:test -r '^dao\.nao\.wgpu\..*-test$'` | 27 tests, 294 assertions |
| `clojure -M:test -n dao.nao.wgpu.schema-test` | 7 tests, 74 assertions |
| `clojure -M:test -n dao.nao.wgpu.custodian-test` | 19 tests, 195 assertions |
| `clojure -M:test -n dao.nao.wgpu.dependency-test` | 1 test, 25 assertions |

All JVM runs reported `0 failures, 0 errors.` The source audit found zero upward dependencies and zero cycles.

### Node ClojureScript

Ran with JDK 21 in the r2 scratch checkout. Its focused Shadow entry uses the existing node-test runner filtered to the portable Layer 3 namespaces.

```text
bb build:yin-repl-node
[:yin-repl] Build completed. (278 files, 8 compiled, 0 warnings, 6.90s)

clojure -M:cljs -m shadow.cljs.devtools.cli compile wgpu-test
[:wgpu-test] Build completed. (65 files, 6 compiled, 0 warnings, 3.30s)

node target/wgpu-node-tests.js --test=dao.nao.wgpu.schema-test
Ran 7 tests containing 74 assertions.
0 failures, 0 errors.

node target/wgpu-node-tests.js --test=dao.nao.wgpu.custodian-test
Ran 19 tests containing 195 assertions.
0 failures, 0 errors.
```

### ClojureDart

Used the isolated Flutter SDK and offline Pub cache from r2 and allowed the Flutter test runner's loopback bind. The first run exposed a ClojureDart difference in multi-pair `assoc` on vectors. Replaced those calls with single-index updates in import descriptor serialization and in the ordered revision fixture. The canonical import regression checks both tokens and the exclusion of the assigned ID.

```sh
env -u HTTP_PROXY -u HTTPS_PROXY -u ALL_PROXY -u http_proxy -u https_proxy -u all_proxy NO_PROXY=localhost,127.0.0.1,::1 no_proxy=localhost,127.0.0.1,::1 bb src/dev/cljd_agg.clj --only dao.nao.wgpu.schema-test
env -u HTTP_PROXY -u HTTPS_PROXY -u ALL_PROXY -u http_proxy -u https_proxy -u all_proxy NO_PROXY=localhost,127.0.0.1,::1 no_proxy=localhost,127.0.0.1,::1 bb src/dev/cljd_agg.clj --only dao.nao.wgpu.custodian-test
```

Final output was `00:00 +7: All tests passed!` for schema and `00:03 +19: All tests passed!` for custody. Both commands exited 0. Flutter reports test counts and omits assertion counts.

### Jolt

Used Jolt 0.8.3 with the main checkout as working directory for its existing native BLAKE3 wrapper. All WGPU source and tests came from the custody worktree.

```sh
repo=/Users/sto/workspace/datomworld-pg-v11-p2-custody
jolt -Scp "$repo/src/jolt:$repo/src/cljc:$repo/test" -e '(require (quote dao.nao.wgpu.custodian-test)) (clojure.test/run-tests (quote dao.nao.wgpu.schema-test) (quote dao.nao.wgpu.custodian-test))'
```

```text
Ran 26 tests. 269 assertions passed, 0 failures, 0 errors.
{:type :summary, :test 26, :pass 269, :fail 0, :error 0}
```

### Packet E

The upstream BLAKE3 C executable was rerun against the 256 WGSL bytes at `[896,1152)`. It again returned `786384e469794afba51f0dafd03fd0648d4bdefad58a667519af23cfd4011101`, identical to Packet E's bytes at `[56,88)`.

## Remaining boundaries

- The plan controller supplies the resolved flat batch and its epoch-local `:bindings` map alongside `:requirements`. The proof expects one binding per used physical object and explicit committed revisions for existing mutable buffers and textures. General symbolic lowering and alias attribution before physical resolution remain outside this change. The raw wire/control entry retains its existing `:claims` behavior.
- Requirements establish command-reference coverage and conservative write access. They rely on validated descriptor layouts for storage write modes. The broader r2 gaps in GPU validation, shared transient suballocation and per-consumer fence tracking remain.
- Full `bb test` was excluded. Native interoperability, browser parity, GPU milestones and W2 timing were left for their existing gates.
