Completed-GMT: 2026-12-04 09:04:11 GMT
Completed-Local: 2026-12-04 16:04:11 +07
Coding-Agent: codex
Session-ID: 01a2404a-00a3-7b41-adf0-5690abf1faa8

Updated `docs/design/dao.star.md` to record UCF v1 acceptance at `7bddccd3` and the owner’s December 4 carrier ruling. SSE carries the notice. The browser retrieves the canonical body by content address over WebSocket.

Added `docs/design/dao.star.mode2.md` as a **Proposed** specification. It defines three independently testable slices covering browser-local projection and park/resume, gated per-lineage content retrieval, and exclusive custody transfer through migration back. Each slice identifies implementation files and acceptance criteria. The cart round trip is specified as the integration test and has not been executed.

The proposed private lineage credential binding, renewal of lineage resources from authorized holder activity, and enrolled-target policy remain subject to owner review. The UCF format and `ucf/rows/` were untouched.

`git diff --check` and a separate whitespace check of the new file reported no issues.
