Created-GMT: 2026-12-04 13:16:20 GMT
Created-Local: 2026-12-04 20:16:20 Asia/Ho_Chi_Minh
Coding-Agent: codex
Session-ID: not-applicable (interactive seat)
# Task: Reconcile DAO Star Mode 2 S2a review
Role: Implementer
Implementers:
- Model: gpt-6.2-sol | Assigned: parent collaboration follow-up | Status: active | Rationale: Fix the reported S2a P1 findings.

1. Journal reclamation now requires the opt-in `compose/file-journals root {:reclaimable? true}` substrate. It places lowercase BLAKE3 digests of typed canonical string, symbol or keyword identities inside candidate-v1, with distinct progress and reply directories. The one-argument substrate still opens existing legacy paths. It has no reclaim operation. The regression reopens legacy abc, typed string abc, typed symbol abc, and uppercase ABC, reclaims only the symbol, and checks the other histories.
2. Exclusive composition assembly checks the logical inbound identity before opening journals in the shared holder-media path. The regression exercises a remote entry on a local inbound, and a second remote and local entry on a distinct attachment of the first remote's inbound.
3. Holder-native export verifies ownership of native procedure values before the layout can remint them under the semantic template. Other shared layout calls retain their existing policy. Regressions use the same valid closure payload with distinct owner tags in the store and live instruction window, in both native kernels. Foreign values are refused before serving, and the source-owned equivalents successfully serve the carried stream.

Verification after all corrections
- clojure -M:test -n yin.vm.ucf.holder-kernels-test — 13 tests, 230 assertions, 0 failures, 0 errors.
- clojure -M:kondo --lint src/cljc/dao/stream/journal/file.cljc src/cljc/yin/vm/semantic/layout.cljc src/cljc/yin/vm/ucf/compose.cljc src/cljc/yin/vm/ucf/holder/{driver,export,kernel}.cljc test/yin/vm/ucf/{compose_test,holder_kernels_test}.cljc — 0 errors, 0 warnings.
- git diff --check — clean.
- git diff --name-only 7bddccd3 -- src/cljc/yin/vm/ucf/rows/ src/cljc/yin/vm/ucf/rows.cljc — empty.

Independent review and cross-host gates remain orchestration work.
