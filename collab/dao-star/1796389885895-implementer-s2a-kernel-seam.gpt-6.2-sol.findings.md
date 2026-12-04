Created-GMT: 2026-12-04 13:11:25 GMT
Created-Local: 2026-12-04 20:11:25 Asia/Ho_Chi_Minh
Coding-Agent: codex
Session-ID: not-applicable (interactive seat)
# Task: Finish DAO Star Mode 2 S2a
Role: Implementer
Implementers:
- Model: gpt-6.2-sol | Assigned: parent collaboration dispatch | Status: active | Rationale: Resume S2a WIP and verify the kernel and candidate seams.

Scope: feat/dao-star-mode2-s2 at base 7c0f5421, uncommitted implementation and fixtures.

The initial native failure came from the test fixture creating an empty stack VM with nil instead of its documented empty vector. The stack code append used that nil as its collection and built the instructions in reverse. The resumed PC consequently pointed at stream/next instead of call. Temporary tracing then advanced the underlying mutable stream handles a second time and obscured the first error with a stale lease. The matrix now uses valid empty images and drives each path once.

Added a native active-state predicate to preserve :running across export at an instruction boundary. Fixed file-journal reclamation to return :locked when the underlying directory-lock API throws while acquiring a held lock, and to report deletion failure as data.

The focused namespace covers all nine kernel transfers, a delayed contender, grant and release without report, restart from the fenced snapshot on each kernel, exact deadline expiry, per-kernel step fuel, active native export, refusal before serving or attaching, the register continuation primitive path with successful stack execution, an actual proposal attributed to a remote front, and file and memory journal reclamation. The reclamation seam accepts an external durable-retirement and retry-fencing predicate. DAO Star's durable candidate lifecycle must supply that proof in S2b.

Verification
- clojure -M:test -n yin.vm.ucf.holder-kernels-test — 10 tests, 187 assertions, 0 failures, 0 errors.
- clojure -M:kondo --lint src/cljc/dao/stream/journal/file.cljc src/cljc/yin/vm/semantic/layout.cljc src/cljc/yin/vm/ucf/compose.cljc src/cljc/yin/vm/ucf/holder/{driver,export,kernel}.cljc test/yin/vm/ucf/{compose_test,holder_kernels_test}.cljc — 0 errors, 0 warnings.
- git diff --check — clean.
- git diff --name-only 7bddccd3 -- src/cljc/yin/vm/ucf/rows/ src/cljc/yin/vm/ucf/rows.cljc — empty.

Node, Dart, and broader suite checks belong to the orchestrator. Independent review remains pending.
