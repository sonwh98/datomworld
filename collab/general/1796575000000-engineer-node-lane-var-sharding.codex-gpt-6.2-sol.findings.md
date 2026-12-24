# Node nightly var sharding

The shiva 20261218-0454 receipt recorded a 34,619 s (9.62 h) test-job wall. Replaying its 54 measured jobs as 66 child jobs on 16 workers projects **8,267 s (2.30 h)**, a 76% reduction. The next nightly will measure the actual wall.

## Split and reconciliation

Shadow's compiled `--list` inventory supplies the fully qualified test vars. Each of the six heavy TypeScript corpus vars gets its own process. The remaining discovered corpus vars run together in a residual child. The planner expands selectors to var identities and verifies exactly one assignment per discovered var in the selected scope. Missing configured corpus vars and overlapping assignments fail planning. The uncovered residual still enumerates against the full subsystem registry on split hosts.

`yin.vm` and `yang.python` each get four groups. Within each subsystem the planner assigns the next heaviest namespace to the lightest group. Shiva's receipt has subsystem-level measurements only. The balancing proxies use the measured JVM namespace walls in `nightly.clj`, with fallback proxies of 300 for VM and 150 for Python, scaled to the shiva Node subsystem walls. Corpus ratios use the existing JVM var estimates, scaled to the observed Node corpus wall.

Node defaults to 16 workers on shiva's 24 cores. `--node-par N` overrides that setting in the nightly launcher. The standalone driver has an optional positional worker count. The shared nightly positional count applies to JVM and Dart. Node workers are capped by available CPUs and 24.

## Dry plan on shiva

I ran `bb node_shard.clj "$PWD" --plan` in a scratch directory with the saved 20261218-0454 compiled bundle, source trees from the Node clone at `4b8bb4ea`, this branch's planner and `mise.toml`, and the mise environment. The plan reconciled 66 jobs and reported two lane exclusions, `dao.data.sorted-user-type-test` and `dao.gui.compiler-cljd-test`.

The nightly Node lane launches through `mise exec`. The driver checks that `mise which node` resolves inside the installation from `mise where node` and that `node --version` matches the repository pin. Each shard logs the version using the same executable that runs its tests. The split commands below abbreviate that executable as `$node`.

```text
workers= 16 node= /home/sto/.local/share/mise/installs/node/26.12.1/bin/node node --version= v26.12.1
uncovered.yang.typescript.antlr.corpus-test.t1-linked-matches-node-test (8059s) $node target/node-tests.js --test=yang.typescript.antlr.corpus-test/t1-linked-matches-node-test
uncovered.yang.typescript.antlr.corpus-test.t3-linked-matches-node-test (8059s) $node target/node-tests.js --test=yang.typescript.antlr.corpus-test/t3-linked-matches-node-test
uncovered.yang.typescript.antlr.corpus-test.t2-linked-matches-node-test (8044s) $node target/node-tests.js --test=yang.typescript.antlr.corpus-test/t2-linked-matches-node-test
yin.vm.2 (6144s) $node target/node-tests.js --test=yin.vm-test,yin.vm.attach-image-test,yin.vm.code-entry-test,yin.vm.debruijn-code-test,yin.vm.debruijn-test,yin.vm.debruijn.stack-parity-test,yin.vm.effect-forgery-test,yin.vm.engine-test,yin.vm.ffi.remote-serve.responder-test,yin.vm.host-typed-values-test,yin.vm.linker-authority-ingestion-test,yin.vm.linker-require-test,yin.vm.linker.admission-test,yin.vm.linker.head-board-test,yin.vm.linker.publish-test,yin.vm.macro-test,yin.vm.parity-test,yin.vm.rule-r-test,yin.vm.semantic-stream-observer-test,yin.vm.semantic.effects-test,yin.vm.semantic.linearize-test,yin.vm.semantic.vm-test,yin.vm.semantic.scan-test
yin.vm.4 (6143s) $node target/node-tests.js --test=yin.vm.semantic.safepoint-harness-test,yin.vm.semantic.parity-test,yin.vm.telemetry-test
yin.vm.1 (6081s) $node target/node-tests.js --test=yin.vm.ast-walker-test,yin.vm.bytes-to-str-test,yin.vm.continuation-invoke-test,yin.vm.debruijn-register-code-test,yin.vm.debruijn.register-test,yin.vm.debruijn.stack-tail-completion-test,yin.vm.encoder-test,yin.vm.ffi-test,yin.vm.float-test,yin.vm.integer-test,yin.vm.linker-authority-test,yin.vm.linker-step-test,yin.vm.linker.closure-test,yin.vm.linker.head-follow-test,yin.vm.linker.remote-transfer-test,yin.vm.mint-test,yin.vm.pipeline-test,yin.vm.semantic-engine-test,yin.vm.semantic.analysis-test,yin.vm.semantic.frame-test,yin.vm.semantic.link-test,yin.vm.semantic.walker-trace-test,yin.vm.linker-test,yin.vm.linker.dht-end-to-end-test
yin.vm.3 (6063s) $node target/node-tests.js --test=yin.vm.semantic.derive-test,yin.vm.cell-test,yin.vm.data-test,yin.vm.debruijn-register-effects-test,yin.vm.debruijn.stack-effects-test,yin.vm.debruijn.stack-test,yin.vm.engine-gate-test,yin.vm.ffi.remote-serve-test,yin.vm.heap-reclamation-test,yin.vm.ledger-test,yin.vm.linker-manifest-test,yin.vm.linker.admission-doc-test,yin.vm.linker.dht-test,yin.vm.linker.head-test,yin.vm.linker.sign-test,yin.vm.module-test,yin.vm.provenance-test,yin.vm.semantic-ffi-test,yin.vm.semantic.code-test,yin.vm.semantic.layout-test,yin.vm.semantic.load-paths-test,yin.vm.stream-poll-test
yang.python.3 (5427s) $node target/node-tests.js --test=yang.python.antlr.c3-gate-test,yang.python.antlr.linked-safepoint-test,yang.python.antlr.publication-test,yang.python.antlr.call-entry-test,yang.python.antlr.oracle-parity-test
yang.python.1 (5406s) $node target/node-tests.js --test=yang.python.antlr.safepoint-test,yang.python.antlr.int-ops-test,yang.antlr.packet-test,yang.python.antlr.lower-portable-test,yang.python.antlr.int-contract-test
yang.python.4 (5398s) $node target/node-tests.js --test=yang.python.antlr.import-test,yang.python.antlr.siteset-test,yang.python.antlr.prelude-parity-test,yang.python.antlr.cst-export-test,yang.python.antlr.int-heap-test,yang.python.antlr.int-literal-test
yang.python.2 (5371s) $node target/node-tests.js --test=yang.python.antlr.int-conv-test,yang.python.antlr.dht-import-test,yang.python.antlr.linked-prelude-test,yang.python.antlr.descriptor-profile-test,yang.python.antlr.float-address-test,yang.python.antlr.float-text-test
uncovered.yang.typescript.antlr.corpus-test.t2-bundled-matches-node-test (3520s) $node target/node-tests.js --test=yang.typescript.antlr.corpus-test/t2-bundled-matches-node-test
uncovered.yang.typescript.antlr.corpus-test.t1-bundled-matches-node-test (3467s) $node target/node-tests.js --test=yang.typescript.antlr.corpus-test/t1-bundled-matches-node-test
uncovered.yang.typescript.antlr.corpus-test.t3-bundled-matches-node-test (3467s) $node target/node-tests.js --test=yang.typescript.antlr.corpus-test/t3-bundled-matches-node-test
uncovered.yang.typescript.antlr.corpus-test.residual (30s) $node target/node-tests.js --test=yang.typescript.antlr.corpus-test/fixtures-agree-test,yang.typescript.antlr.corpus-test/t3-packets-parse-test,yang.typescript.antlr.corpus-test/no-entry-is-pending-test,yang.typescript.antlr.corpus-test/t3-units-fixture-test
```

## Replay

At 12 workers the original replay reproduces 34,619 s. The new replay retains measured walls for unchanged jobs. Within each split job it scales the children's planned weights proportionally so their total equals the observed parent wall. It feeds the resulting jobs in dry-plan order to the first available of 16 worker slots. The projected wall is 8,267 s. The 7,946 s `yin.repl` job remains a major contributor. The projection covers test-job wall and excludes prep, compilation, additional process startup and changes in contention with concurrent Dart jobs.

## Verification

| Check | Result |
|---|---|
| `bb -cp src/dev src/dev/nightly_test.clj` | rc=0, 2 tests, 14 assertions |
| `bb -cp src/dev src/dev/node_shard_test.clj` | rc=0, 1 test, 7 assertions |
| `clj-kondo --lint src/dev/node_shard.clj src/dev/node_shard_test.clj src/dev/nightly.clj` | rc=0, 0 warnings, 0 errors |
| `git diff --check` | rc=0 |
| shiva dry plan with saved bundle | rc=0, 66 jobs, mise Node v26.12.1 |
| shiva shard launcher, `corpus-test/fixtures-agree-test` | rc=0, 1 test, 24 assertions, 16 s, shard log starts with `v26.12.1` |
| Replay | rc=0, all 54 original jobs accounted for |

Scratch setup initially omitted `~/.local/bin` (rc=1), and a symlinked source discovery attempt returned empty subsystem groups (rc=0). The verified plan used copied source trees and the corrected PATH. The first smoke command had a quoting error (rc=1). The first replay grouped `yin.vm.ucf` with `yin.vm` (rc=1); the corrected replay treats it as its own job. Mise warned about the absent Flutter pin in scratch. Verification used the saved bundle and did not run the full nightly.

## 20261218-0454 baseline receipt

```text
start 20261218-0454 requested-par=12 par=12
npm-ci rc=0
build-yin-repl-node rc=0
build-yin-repl-peer rc=0
gen-antlr rc=0
all=340 covered=299 uncovered=41
compile-all rc=0 secs=61
lane-excluded dao.gui: dao.gui.compiler-cljd-test
lane-excluded dao.data: dao.data.sorted-user-type-test
dao.base rc=0 secs=49
dao.data rc=0 secs=65
dao.gui rc=0 secs=52
dao.jing rc=0 secs=73
dao.postgraphics rc=0 secs=1808
dao.space rc=0 secs=1940
dao.stream rc=0 secs=228
demo rc=0 secs=55
uncovered.dao.host.bytes-test rc=0 secs=26
uncovered.dao.host.conformance-test rc=0 secs=25
uncovered.dao.host.float-test rc=0 secs=27
uncovered.dao.host.hash-test rc=0 secs=26
uncovered.dao.host.text-test rc=0 secs=30
uncovered.dao.nao.wgpu.custodian-test rc=0 secs=32
uncovered.dao.nao.wgpu.schema-test rc=0 secs=26
uncovered.dao.star.browser-test rc=0 secs=27
uncovered.dao.star.content-test rc=0 secs=28
uncovered.dao.star.custody-test rc=0 secs=28
uncovered.dao.star.mode2-integration-test rc=0 secs=28
uncovered.yang.php.antlr.class-model-test rc=0 secs=80
uncovered.yang.php.antlr.descriptor-profile-test rc=0 secs=2272
uncovered.yang.php.antlr.float-address-test rc=0 secs=28
uncovered.yang.php.antlr.lower-portable-test rc=0 secs=706
uncovered.yang.php.antlr.prelude-test rc=0 secs=263
uncovered.yang.postgraphics.catalog-test rc=0 secs=28
uncovered.yang.postgraphics.generic-test rc=0 secs=26
uncovered.yang.postgraphics.stage-test rc=0 secs=27
uncovered.yang.postgraphics.wgpu-test rc=0 secs=27
uncovered.yang.postgraphics.wgpu.composer-test rc=0 secs=27
uncovered.yang.postgraphics.wgpu.math-test rc=0 secs=28
uncovered.yang.postgraphics.wgpu.packing-test rc=0 secs=27
uncovered.yang.postgraphics.wgpu.raster-test rc=0 secs=27
uncovered.yang.postgraphics.wgpu.text-test rc=0 secs=29
uncovered.yang.postgraphics.wgpu.ui-test rc=0 secs=151
uncovered.yang.rt.effect-test rc=0 secs=440
uncovered.yang.typescript-callsite-test rc=0 secs=113
uncovered.yang.typescript.antlr.class-prelude-test rc=0 secs=428
uncovered.yang.typescript.antlr.corpus-test rc=0 secs=34619
uncovered.yang.typescript.antlr.descriptor-profile-test rc=0 secs=1891
uncovered.yang.typescript.antlr.float-address-test rc=0 secs=143
uncovered.yang.typescript.antlr.global-write-test rc=0 secs=173
uncovered.yang.typescript.antlr.linked-prelude-test rc=0 secs=2180
uncovered.yang.typescript.antlr.lower-portable-test rc=0 secs=33
uncovered.yang.typescript.antlr.object-parity-test rc=0 secs=239
uncovered.yang.typescript.antlr.prelude-module-test rc=0 secs=37
uncovered.yang.typescript.antlr.prelude-parity-test rc=0 secs=669
uncovered.yang.typescript.antlr.prelude-test rc=0 secs=772
uncovered.yang.typescript.antlr.source-call-test rc=0 secs=5300
uncovered.yang.typescript.antlr.string-forms-test rc=0 secs=233
yang.base rc=0 secs=4307
yang.python rc=0 secs=21603
yin.repl rc=0 secs=7946
yin.vm rc=0 secs=24432
yin.vm.ucf rc=0 secs=1576
node-sharded lanes=54 red-lanes=0 wall=34619s
done rc=0
```
