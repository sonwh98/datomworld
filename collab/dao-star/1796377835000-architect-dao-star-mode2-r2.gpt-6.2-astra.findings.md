Completed-GMT: 2026-12-04 09:52:34 GMT
Completed-Local: 2026-12-04 16:52:34 +07
Coding-Agent: codex
Session-ID: 01a24077-0d82-7a23-b53f-a380224011eb

Revised `docs/design/dao.star.mode2.md` and `docs/design/dao.star.md` to incorporate the December 4 owner rulings. `git diff --check` passed with no whitespace issues. Only the design documents changed.

| Finding | Design resolution |
|---|---|
| S0-1 | The host adapter owns the scheduled pump. Each pass deposits and drains a tick before processing input. |
| S0-2 | The controller retains the consumed token and running transition across yields, then rotates the token on successor publication. A forced-yield replay must produce one increment and one successor. |
| S0-3 | Slice 0 proves controller behavior with a Node CLJS DOM shim. Slice 2 requires a release build and a real-browser cart assertion. |
| S1-1 | The lineage gate admits the exported pack and its pinned module addresses. The integration gate requires a browser missing a module to fetch it and lower successfully. |
| S1-2 | The client correlates source append outcomes from `:dao.stream.remote/events` with request IDs, distinguishing refusal from a delayed answer. |
| S1-3 | Both documents use a private credential separate from the occurrence token. The slice specifies minting, bootstrap delivery, channel binding, rotation, gate decision visibility and clear-text exposure. |
| S1-4 | The server retains both served entries under the lineage lease and reclaims both on lapse. |
| S2-1 | Mode 2 lineages and the cart use register by default. The holder composition selects lift, lower and step operations for register, stack or semantic. The acceptance matrix covers all nine kernel pairs and records the layout limits for install children and ambiguous images. `rows/` was untouched. |
| S2-2 | An authority-tick window defers server candidacy while fronts, arbitration and renewals continue. The browser-win test uses ordinary tick order. Decline and expiry release the deferral. |
| S2-3, S2-5 | The served journal redacts foreign payloads while preserving transaction identity and dense `t`. A retained cursor and verified prefix support incremental polling. The design accounts for control traffic, one authority round trip per gesture and separate effect admission. |
| S2-4, S2-6 | The bound credential admits browser returns for its lineage. The server hosts remote-holder media and a front. The browser assembles `driver/initial` with a non-durable progress journal. The durable authority ledger enforces exclusivity. |
| S2-7 | Browser-resident tasks may carry only server-resident streams. `:serve!` returns an existing served descriptor or `nil`, including for pending-call endpoints. |
| S2-8 | The export fact links the public token to the driver-minted custody occurrence. Return uses a fresh server candidate and durable journal. Token rotation follows successor admission and grant. Lineage lapse stops its holders. |
| S2-9 | A successor offer receives `:awaiting-completion` while its origin lease is live. Otherwise the predecessor closure must record the successor under the closing lease, or the offer receives `:orphan`. |
| S2-10 | Page mode travels in projection data. `pagehide` requests hand-back, and custody expiry covers interrupted renewal. The browser proof explicitly assumes a trusted `ws://` network. |
| S2-11 | An unheld exchange retains its input until grant and token recheck, bounded by exchange expiry. The gate exercises delivery and expiry. |

The remaining P3 edits specify the shared HTTP egress grammar, error appenders and committed-park reprojection source, pair retention and get reissue, session authority pinning and the remote arbitration descriptor, the ingress frame bound, fenced `:yin.k/admit` writes, pending remote reads, the browser clock and attempt lease, and the JVM, Node CLJS and Dart test matrix. The parent document also updates its status header and return-admission wording.
