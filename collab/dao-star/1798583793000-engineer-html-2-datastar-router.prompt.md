# Engineer Prompt: `html-2` — Peer View B Datastar SSE Router & `:dao.star/input` Normalizer (`yang.html.router`)

You are implementing **`html-2`** in this worktree (`/Users/sto/workspace/datomworld-html-2`, branch `feat/html-2-datastar-router`).

## Authoritative Specs (Read First)
1. `docs/design/yang.html.md` (specifically `html-2` gate: HTTP/SSE router, `/k/<occurrence>?action=<target>` dispatch, Datastar SSE patch & signal framing, observation normalization to `:dao.star/input`, session/occurrence custody, browser-edge focus restoration & scroll correction handoff, security boundaries)
2. `docs/design/dao.star.v3.md` (`:dao.star/ui` snapshots, `:dao.star/input` semantic events, bounded terminal-local ephemeral state OD-3A)
3. `src/cljc/yang/html.cljc` (the newly-landed pure Peer View B compiler — inspect `render`, `decode-action-url`, `decode-target-id`, `format-sse-patch`, `format-sse-signals`, `tab-step`, `restore-focus-target`, `:signals` keys `daoFocusId` / `daoFocusOrder` / `daoActiveTrap` / `daoScrollCorrections`, and typed observation bindings!)
4. `src/cljc/dao/stream/http.cljc` and `src/cljc/dao/stream/http/wire.cljc` (existing pure HTTP/SSE stream primitives)

## Strict File Ownership (DO NOT Touch Other Files)
You may ONLY create/edit:
- `src/cljc/yang/html/router.cljc` (new)
- `test/yang/html/router_test.cljc` (new)

Do NOT modify `yang/html.cljc`, `yang/gui.cljc`, `dao/gui/*`, `dao/stream/http*`, `dao/star/*`, or `native/`.

## Requirements (`html-2` Gate)
1. **Pure Functional Portable `.cljc` (Zero Socket/DOM Side Effects):**
   - Pure request/state/stream transformation functions that compose directly over `dao.stream` / `dao.stream.http` request/response maps (zero `atom`, `volatile!`, `array-map`, callbacks, or blocking socket I/O).
   - Any reader conditionals must place `:cljd` before `:jolt` / `:cljs` / `:clj`.
   - Zero dependency on `dao.postgraphics`, `yang.postgraphics.*`, or `dao.nao.wgpu`.
2. **Session & Occurrence Custody (`/k/<occurrence>?action=<target>`):**
   - Manage immutable session state (`init-session`, `render-snapshot`, `handle-request`):
     - Track active `:occurrence-id`, current `:yang.html/render` result (`:html`, `:signals`, `:focus-model`, `:focus-order`, `:diagnostics`), `:mounted-slots`, bounded terminal-local ephemeral state (scroll offsets, hover/IME preedit per OD-3A), and valid interactive target set for the current occurrence.
     - **Occurrence validation & CSRF/replay protection:** Reject stale, unknown, or malformed `/k/<occurrence>` requests with HTTP `409 Conflict` / `400 Bad Request` / `403 Forbidden` (as appropriate per `yang.html.md`) and zero `:dao.star/input` emission; reject forged/unknown `:action` targets not present in the rendered occurrence's interactive target set!
3. **Typed Observation Normalization → Canonical `:dao.star/input`:**
   - Decode `/k/<occurrence>?action=<pct-encoded-target>` using `yang.html/decode-action-url` / `yang.html/decode-target-id` (preserving exact typed targets: keywords, strings, vectors, integers!).
   - Normalize incoming Datastar POST bodies / query params for every observation emitted by `yang.html`:
     - Click/tap activation (`:click` / `:activate`) → canonical `:dao.star/input` action event.
     - Focus / blur / Tab / Shift-Tab navigation → uses `yang.html/tab-step` & `yang.html/restore-focus-target` respecting active modal traps, updating session focus state and emitting `:dao.gui.event/focus` / `:dao.gui.event/blur`.
     - Text input / change & IME composition (`compositionstart`, `compositionupdate`, `compositionend`) → keeps IME preedit in bounded terminal-local ephemeral state and emits canonical text commit / preedit events.
     - Scroll / viewport observation → updates bounded terminal-local scroll offset/anchor and emits scroll observation without corrupting unrelated views.
     - Reject malformed payloads, oversized bodies, or control-char injection deterministically with `400` + diagnostic (total function, never throws!).
4. **Datastar SSE Streaming & Diff Patch Framing:**
   - Implement `render-sse-events` / `handle-sse-connect` / `apply-ui-snapshot`:
     - Initial GET `/` (or configured mount path) returns a complete safe HTML5 document shell (including CSP-friendly bootstrap, Datastar root container, and rendered HTML + initial signals).
     - SSE updates emit properly framed Datastar `datastar-patch-elements` and `datastar-patch-signals` events via `yang.html/format-sse-patch` & `yang.html/format-sse-signals` (preserving multiline framing and zero SSE header injection).
     - Include structured focus-restoration (`daoFocusId`, `daoFocusOrder`, `daoActiveTrap`) and scroll-anchor correction (`daoScrollCorrections`) signals across patches, plus explicit clears when modals close or focus clears.
5. **Comprehensive Tests (`test/yang/html/router_test.cljc`):**
   - Full round-trip: `init-session` → `apply-ui-snapshot` → GET HTML shell → POST `/k/<occ>?action=<encoded>` (keyword, string, vector targets) → normalized `:dao.star/input` → next snapshot → framed Datastar SSE patch + signals!
   - Modal trap & focus restoration across patches (open modal → background action rejected → close modal → focus restored via `restore-focus-target` + explicit `daoActiveTrap: nil` clear in SSE signals).
   - Text editor input + IME composition provisional ephemeral state + commit.
   - Virtualized scroll observation + anchor correction handoff in SSE signals.
   - Security & negative contract: stale occurrence rejection (`409`), unknown/forged action target rejection, malformed percent-encoding, SSE CRLF header-injection attempt, malformed JSON/EDN request bodies, oversized payload -> clean HTTP error + zero `:dao.star/input`, never throws.

## Verification Requirements
1. Run `clojure -M:test -n yang.html.router-test -n yang.html-test` (0 failures, 0 errors).
2. Also verify `jolt -Srepro -M:jolt:test -n yang.html.router-test` if available (do NOT commit `.jolt/`).
3. Run `git diff --check` (exit 0).
4. Include Completed-GMT, Completed-Local, Coding-Agent, and exact test/assertion counts in your final report.
