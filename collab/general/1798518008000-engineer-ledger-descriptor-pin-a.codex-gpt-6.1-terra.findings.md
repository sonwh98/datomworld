# Ledger / descriptor pin findings

Status: verification in progress. Base `3ab8f67f`; fix `f6191f39`, branch `fix/ledger-descriptor-pin`.

## Cause and semantics

The frontend descriptor and REPL failures are (a), stale production pins. `a6cf25a3` adds the intentional `clojure.set/intersection` implementation to `yang.clojure.core-impl` and exposes it to guest code, but leaves the downstream frontend profile locks at the old `clojure.core.impl` address. The candidate commits `a2636d63f`, `22eb89ad4`, and `b88e47d66` touch stream publication and native window handling, not this module. The current publisher reconstructs the changed module as `9b1a3d34…`, while all three profiles pinned `b985b7a1…`. The facade's changed exports/tree and the bridge's dependency closure carry that change forward. `yin.vm.linker.publish/publish-module!`, supplied dependency-first with the profile's module specs and the addresses just produced, is the publication entry point; `profiles.cljc` stores the locks and reconstructs/verifies their manifests. Revision descriptor and runtime keys are then calculated from the newly published closure.

The Python capability red was masked by that refusal. `docs/design/yang.preludes.md` §6.4.5 requires an unsupported-capability refusal for the guarded constructs, while §6.4.3 requires an address-verified closure for descriptor validation before lowering. The correct ordering retains validation of a descriptor before trusting its capability map; after a valid profile is admitted, lowering refuses unsupported constructs. The unchanged capability test passes after the pin fix; bypassing descriptor validation would violate the latter requirement.

The reported Dart VM reds are not reproduced: the named tests have no error markers in the cited nightly log; a fresh-master Dart run and both fixed-branch Dart and JVM runs passed. They are not attributed to the descriptor pin without contrary evidence.

## Re-mint and comparison

The current-tip JVM publisher was run dependency-first, storing each manifest and deriving descriptors/runtime values from its actual closure. Python: 8 modules and 2 revisions executed, 52 pin fields compared, 15 mismatched; an independent fresh-clone JVM publication reproduced the complete generated EDN byte-for-byte (`cmp` rc=0). PHP: 8 modules and 2 revisions executed, 53 pin fields compared, 15 mismatched. TypeScript: 8 modules and 2 revisions executed, 12 pin fields compared, 5 mismatched. The mismatches are precisely the shared implementation/facade and dependent bridge plus their revision, as listed below. Derivation and index old/new values are visible in the commit diff.

| Module | Old address | New address |
|---|---|---|
| clojure.core.impl (all three) | `blake3-b985b7a158746b0f487825c890741d14b6ae80dd81bf87ceee16aa85b71254a4` | `blake3-9b1a3d3429791684cb01ec317caa5dc85461dcd0817e2608b0a226d98c801f13` |
| clojure.core (all three) | `blake3-cd4f4616373b7039d0c8f55f82cf2d1eb6098378c115e7b1c76ef01cf91fc8ce` | `blake3-45f393db814463365d8500642f068f8b4027c906c3c76e43b145dfbd7096c879` |
| clj.py | `blake3-f426fff9675b2a3579d70be03919963c74f417da9c187ae283d3033005e106f6` | `blake3-600fa4069388d0a0e9b8fbc9057c33a7bcd55a7439dcf7ec31e98c2405d424b7` |
| clj.php | `blake3-9ee7a5ce3b98c33face2ae73eaa32e758036640e74d798da8732b2493143681e` | `blake3-5d63a57f176b694440f3479f44030cecf4ab487f82fac4dcf71dd899d2005f73` |
| clj.ts | `blake3-34fb98a50c1f2df972892b144b057f6cb5ae43e62b4826474923946b9e077ee0` | `blake3-7c55d1411bc1c321834df27dc3e7daaab320b8fedfb5fe0a73a52f1d2942580c` |


The default revision pins also changed:

| Revision field | Old | New |
|---|---|---|
| Python descriptor | `40e7c28f50d14baafc3dd73269d92023f3c664b743d5b7eb510859c98ecbdea4` | `edb881d5db26d1dac25c2a271e36b1e1fbda8c82205a4eaad6c641b75ba16e22` |
| Python runtime | `a2cb190a9c0f659dcf8a7c48023cfb49d3c87a5d883948fd815bfc0e55205b50` | `4d51efa5a7b0c9059d3ed897f279f2169350b5288b4457a78ce50d00e98b4c97` |
| PHP descriptor | `bc75caa02f68b3b028c9fa542d20aaf43c20a549c2403bd28dfa133ac2ee988e` | `f759304c03be18b47d7a88d933145abe25d7c2645b2e1c6dbcc65506f76e8fd0` |
| PHP runtime | `04faf634533bb4533fe016b02cf6b0146ba6503667af9df65c36d2c6404fd81b` | `7d17db7dc78ae59343b37159757d6da4f734ec0ab57735180bf3df33ebe86d45` |
| TypeScript descriptor | `62302e924c8b29c6f2cb0be89152072f91d2b43c6abca29a82cd0ab702b7a096` | `64999f21b338b6338477e9245ba75fa69f44218ff3ee628d491c610e180f0da5` |
| TypeScript runtime | `c27bd3dbde6cfa683c610e2437541ae1ff1e0fd5328ec33649d80030db199c45` | `b3bd449318cb7de768ad327c99c984faea6fa438088afade24c632a7ef4c65bb` |

These are `:segment/blake3-` addresses. The following module addresses were unchanged (old = new):

| Module | Address |
|---|---|
| yang.call | `ef21320944b651140c11dedebd8b443fb91d32f99678f9c274568fbe4d07eea4` |
| yrt.effect | `be28b1773d248e288a5a4347415ed0a15b485725931ad9102eaabcf589254a19` |
| yrt.int | `8fd992e384e0e8b897cc9fef6f780fa4940d82b5f771aad60e5042c84c507728` |
| clj | `78903e4442bfc6ae5e1ad430e11d6f43d416b6836369c8ba6db056898ccf9df7` |
| py | `8fc311fa78b335654c72608dd0d5dab3ff204eb1173eba8773335064b9635136` |
| js | `79a8adf19f8de8d183701a4744a55ab92aaf2700cc3469237e32dada9bbd169b` |
| php | `6959c4df7fe5d8500e5554159bf8fde366d0a8686b729ae71122ce701987948c` |

Python full publication also re-executed and compared unchanged `yang.call`, `yrt.effect`, `yrt.int`, `clj`, and `py`, and both legacy revision pins. PHP full publication confirmed those four unchanged and also its native `php` module and legacy revision. TypeScript full publication confirmed those four unchanged and also its native `js` module and legacy revision.

## Receipts

- Fresh clone at `3ab8f67f`: `bb gen:antlr` rc=0; JVM Python descriptor namespace rc=1, 12 tests / 36 assertions / 22 failures / 10 errors. Original worktree reproduced the same.
- Fresh-clone JVM TypeScript and PHP descriptor namespaces together rc=1, 14 tests / 215 assertions / 109 failures / 10 errors. Fresh-clone JVM `yin.repl-test` rc=1, 52 tests / 268 assertions / 6 failures.
- JVM `yin.vm.ledger-test` plus `yin.vm.host-typed-values-test` twice: each rc=0, 25 tests / 324 assertions / 0 failures / 0 errors.
- Fresh-master Dart `bb src/dev/cljd_agg.clj --only yin.vm.ledger-test,yin.vm.host-typed-values-test`: rc=0, 25 Dart tests passed.
- Dart `bb src/dev/cljd_agg.clj --only yin.vm.ledger-test,yin.vm.host-typed-values-test` twice: each rc=0, 25 Dart tests, all passed.
- JVM Python capability test after pin: rc=0, 1 test / 22 assertions / 0 failures / 0 errors.
- `clj -M:kondo --lint` on all three edited profile files: rc=0, 0 errors / 0 warnings; `git diff --check` rc=0.
- First post-pin JVM Python descriptor run rc=1, 12 tests / 120 assertions / 3 failures / 0 errors, all bundled root goldens. A second independent JVM run also rc=1 with the identical three results; each run compared eight roots. Three bundled roots changed from `d6d83f25…`, `23b3da14…`, `c993472e…` to `7c48a178…`, `97bd582b…`, `c49da764…`; linked and legacy roots unchanged. The three roots were updated and both full reruns passed.
- First post-pin JVM TypeScript descriptor run rc=1, 7 tests / 228 assertions / 4 failures / 0 errors. Eight roots compared; four bundled roots changed (`327e90f3…` → `f7d94260…`, `3162e54c…` → `349dc89b…`, `e8da55d3…` → `e356e06b…`, `ca355b59…` → `2cc2dd50…`); all linked roots and value assertions passed. Updated bundled goldens and both full reruns passed.
- An attempted standalone TypeScript root probe rc=1 due to overriding the source classpath; retried with an extra-path alias: rc=0, 8 roots compared, 0 mismatches against the updated goldens.
- Post-golden JVM TypeScript descriptor namespace, two runs: each rc=0, 7 tests / 228 assertions / 0 failures / 0 errors.
- Post-golden JVM Python descriptor namespace, two runs: each rc=0, 12 tests / 120 assertions / 0 failures / 0 errors.
- Post-fix JVM PHP descriptor namespace, two runs: each rc=0, 7 tests / 370 assertions / 0 failures / 0 errors.
- Post-fix JVM `yin.repl-test` twice: each rc=0, 52 tests / 268 assertions / 0 failures / 0 errors.
- A redundant sequential JVM rerun driver was interrupted after the independent Python golden comparison: its extra TypeScript run rc=130 and PHP run was terminated; the separately recorded full runs supply the required results.
- Test-file kondo initially rc=2 due to an existing unused `testing` refer; removed it and reran rc=0, 0 warnings.
- Shiva Node checks: running; no green result claimed yet. Full PHP and TypeScript publications and baseline comparisons each rc=0.
- Shiva build attempts: initial rc=1 (wrong clone path); second rc=128 (local clone origin lacked branch); third rc=127 (non-login SSH PATH lacked mise); corrected invocation compiled the test bundle then was interrupted (rc=255) on unexpected full autorun; the stray autorun process was terminated; the subsequent scoped build used `--config-merge "{:autorun false}"` and succeeded rc=0. Two scoped Node runs are in progress.
