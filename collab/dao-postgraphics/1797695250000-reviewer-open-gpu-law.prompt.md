Created-GMT: $(date -u '+%F %T') GMT
Created-Local: $(date '+%F %T %z')
Coding-Agent: qwen
Session-ID: pending (qwen CLI)
# Task: Design-law conformance review of open-gpu! facade (READ-ONLY, max 25 tool calls, answer <=80 lines)
Owner law (verbatim): "the web implementation and the native implementation should share as much cljc code as possible. make sure there isnt redundant divergent implementations for the same features/functionalities. The difference between the web and the native version should be on the host boundary by algebraic effects"
Read: /Users/sto/workspace/datomworld-open-gpu/src/cljc/dao/nao/wgpu.cljc + test/dao/nao/wgpu/open_gpu_test.cljc; contract docs/design/dao.nao.wgpu.md §1.2/§5.1/§4.1; core APIs src/cljc/dao/nao/wgpu/{command,boundary,mock}.cljc (signatures only).
Classify every decision point in the facade: SHARED-DELEGATED (calls into core), COMPOSITION-ONLY (arg assembly, selection dispatch, stream creation/retention policy), or DIVERGENT (policy/logic that belongs in core: admission, epoch/identity, eviction bounds semantics, close ordering beyond stream plumbing). For each DIVERGENT: cite path:line, failure scenario (esp. what breaks when the P3 NATIVE host needs the same rule), and the core function/location it should live in instead.
Output ends with verdict: LAW-CLEAN | LAW-FIXES(list of ≤5, each one-line). Write nothing; stdout is the deliverable; NO file edits, NO suites.
