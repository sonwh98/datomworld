(ns yang.html.router
  "Peer View B Datastar SSE Router & `:dao.star/input` Normalizer (`html-2`).

   Pure, portable `.cljc` (CLJ, CLJS, CLJD, Jolt) request/state/stream
   transformations composing directly over `dao.stream.http` request/response
   maps, `dao.lease` canonical holder/liveness state, and `yang.html` outbound
   lowering:
   - Zero `atom`, `volatile!`, `array-map`, callbacks, or blocking socket I/O.
   - Zero dependency on `dao.postgraphics`, `yang.postgraphics.*`,
     `dao.nao.wgpu`, or HTTP socket/wire libraries.
   - Total functions: malformed, oversized, forged, stale, or header-injected
     requests return deterministic HTTP errors + diagnostics and zero
     `:dao.star/input`, never throwing.

   Specification authorities:
   - docs/design/yang.html.md (`html-2` gate, §3.1, §3.2, §4)
   - docs/design/dao.star.v3.md (`:dao.star/ui`, `:dao.star/input`, OD-3A)
   - docs/design/dao.lease.md (canonical holder, ticks, bounds, reconciliation)"
  (:require [clojure.string :as str]
            [dao.host.bytes :as host-bytes]
            [dao.host.text :as host-text]
            [dao.lease :as lease]
            [yang.html :as html]
            #?(:cljd [clojure.edn :as edn]
               :jolt [clojure.edn :as edn]
               :cljs [cljs.reader :as edn]
               :clj  [clojure.edn :as edn])))


;; =============================================================================
;; Constants & Portable Numeric / Character Helpers
;; =============================================================================

(def ^:private default-max-body-bytes 65536)
(def ^:private default-max-target-bytes 4096)
(def ^:private default-max-ephemeral-entries 256)
(def ^:private default-max-preedit-chars 4096)
(def ^:private max-json-depth 64)
(def ^:private max-edn-depth 64)
(def ^:private safe-int-min -9007199254740991)
(def ^:private safe-int-max 9007199254740991)

(def default-adapter-script-url
  "Default served path for the CSP-compatible, eval-free browser adapter module."
  "/assets/dao-html-adapter.js")

(def default-csp-header
  "Strict CSP permitting zero inline scripts and zero `unsafe-eval` / `Function`."
  "default-src 'self'; style-src 'self' 'unsafe-inline'; script-src 'self'; object-src 'none'; base-uri 'none'")

(def ^:private allowed-modifiers
  #{:alt :control :meta :shift :caps-lock :num-lock :scroll-lock})

(def ^:private allowed-delta-units
  #{:pixel :line :page})

(def ^:private default-consume-observations
  "Default observations that consume the one-shot Mode 1 occurrence token.
   Terminal observations (`focus`, `blur`, `tab`, `shift-tab`, `scroll`, `wheel`,
   `ime-start`, `ime-preedit`, `ime-end`, `ime-cancel`) preserve the active
   occurrence until an admitted application transition consumes it."
  #{"click" "activate"})

(def ^:private allowed-wheel-phases
  #{:began :changed :ended :momentum :discrete})

(def ^:private hex-digits
  (into {}
        (concat
          (map vector (host-text/code-points "0123456789") (range 10))
          (map vector (host-text/code-points "ABCDEF") (range 10 16))
          (map vector (host-text/code-points "abcdef") (range 10 16)))))


(defn- finite-number?
  [x]
  (and (number? x)
       (let [d (double x)
             diff (- d d)]
         (and (== diff diff) (zero? diff)))))


(defn- safe-int?
  [x]
  (and (integer? x) (<= safe-int-min x safe-int-max)))


(defn- code-point->str
  [cp]
  (if (<= cp 0xFFFF)
    (host-text/units->string [cp])
    (let [u (- cp 0x10000)]
      (host-text/units->string [(+ 0xD800 (quot u 0x400))
                                (+ 0xDC00 (mod u 0x400))]))))


(defn- contains-ascii-control?
  "True if string `s` contains any ASCII control char (0x00-0x1F or 0x7F)."
  [s]
  (and (string? s)
       (boolean (some (fn [cp] (or (< cp 0x20) (= cp 0x7F)))
                      (host-text/code-points s)))))


(defn- contains-crlf-or-null?
  "True if string `s` contains CR, LF, or NUL (header / SSE framing injection)."
  [s]
  (and (string? s)
       (boolean (some (fn [cp] (or (= cp 0x00) (= cp 0x0A) (= cp 0x0D)))
                      (host-text/code-points s)))))


(defn- contains-disallowed-body-control?
  "True if string `s` contains control chars other than TAB (0x09), LF (0x0A), CR (0x0D)."
  [s]
  (and (string? s)
       (boolean (some (fn [cp]
                        (or (and (< cp 0x20)
                                 (not= cp 0x09)
                                 (not= cp 0x0A)
                                 (not= cp 0x0D))
                            (= cp 0x7F)))
                      (host-text/code-points s)))))


(defn- utf8-byte-length
  "Exact UTF-8 byte length of string `s` without allocating host byte arrays."
  [s]
  (reduce (fn [n cp]
            (+ n (cond
                   (<= cp 0x7F) 1
                   (<= cp 0x7FF) 2
                   (<= cp 0xFFFF) 3
                   :else 4)))
          0
          (host-text/code-points s)))


(defn- scalar-count
  "Portable Unicode scalar count."
  [s]
  (if (string? s)
    (count (host-text/code-points s))
    0))


(defn- truncate-scalars
  "Clamp string `s` to at most `max-chars` Unicode scalars."
  [s max-chars]
  (let [cps (host-text/code-points (str s))]
    (if (<= (count cps) max-chars)
      (str s)
      (apply str (map code-point->str (subvec cps 0 max-chars))))))


(defn- unescape-html
  "Exact inverse of `yang.html/escape-html` for decoding emitted HTML attributes."
  [s]
  (if (string? s)
    (-> s
        (str/replace "&quot;" "\"")
        (str/replace "&#39;" "'")
        (str/replace "&lt;" "<")
        (str/replace "&gt;" ">")
        (str/replace "&amp;" "&"))
    ""))


(defn- safe-signal-key
  "Exact mirror of `yang.html`'s `data-bind` signal key for `:gui/id`."
  [id]
  (str "daoVal_" (str/replace (html/encode-dom-key id) "-" "_2D")))


;; =============================================================================
;; CSP-Compatible Fixed Browser Adapter Module (Zero eval / Zero new Function)
;; =============================================================================

(def adapter-script-source
  "Self-contained, CSP-strict (`script-src 'self'`, zero `eval` / `Function`)
   ES module browser adapter for Peer View B (`yang.html` + `yang.html.router`).

   Handles:
   - Datastar SSE consumption (`datastar-patch-elements` multiline framing +
     `datastar-patch-signals` merge-patch with explicit `null` key deletion)
   - Bounded exponential-backoff SSE reconnection on unexpected EOF / fetch
     errors, stopping cleanly on terminal recovery (`[data-dao-stale=\"true\"]`)
     or explicit shutdown (`stop()`)
   - Signal-ordered DOM restoration: defers focus & scroll restoration until
     the matching `datastar-patch-signals` frame arrives and applies explicit
     `daoFocusId: null` clears via `activeElement.blur()`
   - `[data-ignore-morph]` preservation for mounted GPU / foreign slots
   - Strictly ordered sequential observation POST queue (`postQueue`)
   - Fixed DOM delegation for click/tap, scoped `Tab`/`Shift-Tab`, focus/blur,
     text input/change, native IME composition (`compositionstart` /
     `compositionupdate` / `compositionend` sharing `compositionId` + `editId`
     and converting UTF-16 selection offsets to Unicode scalar offsets),
     scroll offsets/anchors, and wheel deltas/modifiers
   - CSRF header forwarding from `<meta name=\"dao-csrf\">` -> `x-dao-csrf`
   - Stale `409` `text/event-stream` reprojection application on POST exchanges."
  (str/join
    "\n"
    ["// yang.html.router CSP-strict browser adapter (zero eval / zero Function)"
     "export const state = {"
     "  signals: {},"
     "  pendingFocusClear: false,"
     "  awaitingSignals: false,"
     "  lastAppliedSeq: 0,"
     "  lastAppliedRevision: -1,"
     "  compSeq: 0,"
     "  activeComp: null,"
     "  lastCompletedEdit: null,"
     "  postQueue: Promise.resolve(),"
     "  sseController: null,"
     "  retryTimer: null,"
     "  retryCount: 0,"
     "  maxRetries: 10,"
     "  baseDelayMs: 250,"
     "  maxDelayMs: 15000,"
     "  stopped: false,"
     "  sseUrl: null"
     "};"
     ""
     "function readCsrfToken() {"
     "  if (typeof document === 'undefined' || !document.querySelector) return null;"
     "  const meta = document.querySelector('meta[name=\"dao-csrf\"]');"
     "  return meta ? meta.getAttribute('content') : null;"
     "}"
     ""
     "function buildHeaders() {"
     "  const h = { 'Content-Type': 'application/json', 'Accept': 'text/event-stream, application/json' };"
     "  const csrf = readCsrfToken();"
     "  if (csrf) h['x-dao-csrf'] = csrf;"
     "  return h;"
     "}"
     ""
     "export function utf16ToScalarOffset(str, utf16Offset) {"
     "  const s = typeof str === 'string' ? str : '';"
     "  const limit = Math.max(0, Math.min(typeof utf16Offset === 'number' ? utf16Offset : 0, s.length));"
     "  let scalars = 0;"
     "  let i = 0;"
     "  while (i < limit) {"
     "    const cp = s.codePointAt(i);"
     "    i += cp > 0xffff ? 2 : 1;"
     "    scalars++;"
     "  }"
     "  return scalars;"
     "}"
     ""
     "function mergeSignals(target, patch) {"
     "  if (!patch || typeof patch !== 'object') return;"
     "  if (Object.prototype.hasOwnProperty.call(patch, 'daoFocusId')) {"
     "    if (patch.daoFocusId === null) {"
     "      state.pendingFocusClear = true;"
     "    } else if (typeof patch.daoFocusId === 'string') {"
     "      state.pendingFocusClear = false;"
     "    }"
     "  }"
     "  for (const [k, v] of Object.entries(patch)) {"
     "    if (v === null) {"
     "      delete target[k];"
     "    } else if (v && typeof v === 'object' && !Array.isArray(v)) {"
     "      if (!target[k] || typeof target[k] !== 'object' || Array.isArray(target[k])) target[k] = {};"
     "      mergeSignals(target[k], v);"
     "    } else {"
     "      target[k] = v;"
     "    }"
     "  }"
     "}"
     ""
     "const cssEscape = (typeof CSS !== 'undefined' && typeof CSS.escape === 'function')"
     "  ? (s) => CSS.escape(s)"
     "  : (s) => String(s).replace(/[\"\\\\]/g, '\\\\$&');"
     ""
     "export function applyFocusAndScrollSignals() {"
     "  if (typeof document === 'undefined') return;"
     "  const root = document.getElementById('dao-root');"
     "  if (!root) return;"
     "  if (state.pendingFocusClear) {"
     "    state.pendingFocusClear = false;"
     "    const active = document.activeElement;"
     "    if (active && root.contains && root.contains(active) && typeof active.blur === 'function') {"
     "      active.blur();"
     "    }"
     "  } else {"
     "    const focusId = state.signals.daoFocusId;"
     "    if (typeof focusId === 'string' && focusId.length > 0) {"
     "      const target = root.querySelector('[data-dao-node=\"' + cssEscape(focusId) + '\"]');"
     "      if (target && document.activeElement !== target && typeof target.focus === 'function') {"
     "        target.focus({ preventScroll: true });"
     "      }"
     "    }"
     "  }"
     "  const corrs = state.signals.daoScrollCorrections;"
     "  if (corrs && typeof corrs === 'object') {"
     "    for (const [key, corr] of Object.entries(corrs)) {"
     "      if (!corr || typeof corr.offset !== 'number') continue;"
     "      const el = root.querySelector('[data-dao-gui-id=\"' + cssEscape(key) + '\"], [data-dao-node=\"' + cssEscape(key) + '\"]');"
     "      if (el) el.scrollTop = corr.offset;"
     "    }"
     "  }"
     "}"
     ""
     "function patchElementTree(target, html, mode) {"
     "  if (!target) return;"
     "  if (typeof html === 'string' && html.includes('data-dao-stale=\"true\"')) {"
     "    state.stopped = true;"
     "  }"
     "  const preserved = new Map();"
     "  if (target.querySelectorAll) {"
     "    for (const slot of target.querySelectorAll('[data-ignore-morph][id]')) {"
     "      preserved.set(slot.id, slot);"
     "    }"
     "  }"
     "  const tpl = document.createElement('template');"
     "  tpl.innerHTML = html;"
     "  if (mode === 'inner') {"
     "    target.replaceChildren(tpl.content);"
     "  } else if (target.id === 'dao-root') {"
     "    const first = tpl.content.firstElementChild;"
     "    if (first && first.id === 'dao-root') {"
     "      target.replaceChildren(...first.childNodes);"
     "    } else {"
     "      target.replaceChildren(tpl.content);"
     "    }"
     "  } else {"
     "    target.replaceWith(tpl.content);"
     "  }"
     "  const root = document.getElementById('dao-root') || document.body;"
     "  if (root && root.querySelector) {"
     "    for (const [id, slot] of preserved.entries()) {"
     "      const fresh = root.querySelector('[id=\"' + cssEscape(id) + '\"][data-ignore-morph]');"
     "      if (fresh && fresh !== slot) fresh.replaceWith(slot);"
     "    }"
     "  }"
     "}"
     ""
     "export function createStreamPairer(streamKind = 'sse') {"
     "  return { streamKind, pendingElements: null, awaitingSignals: false, appliedPairs: 0, droppedStalePairs: 0, droppedIncompletePairs: 0 };"
     "}"
     ""
     "const defaultPairer = createStreamPairer('default');"
     ""
     "function applyElementsSpec(spec) {"
     "  if (!spec) return;"
     "  if (spec.html.includes('data-dao-stale=\"true\"')) state.stopped = true;"
     "  if (typeof document !== 'undefined') {"
     "    const target = document.querySelector(spec.selector) || document.getElementById('dao-root');"
     "    patchElementTree(target, spec.html, spec.mode);"
     "  }"
     "}"
     ""
     "function extractProjectionRevision(patches) {"
     "  let rev = null;"
     "  for (const patch of patches) {"
     "    if (patch && typeof patch === 'object' && typeof patch.daoProjectionRevision === 'number') {"
     "      rev = patch.daoProjectionRevision;"
     "    }"
     "  }"
     "  return rev;"
     "}"
     ""
     "export function dispatchSseFrame(eventName, dataLines, pairer = defaultPairer) {"
     "  const p = pairer || defaultPairer;"
     "  if (eventName === 'datastar-patch-elements') {"
     "    let selector = '#dao-root';"
     "    let mode = 'inner';"
     "    const elemLines = [];"
     "    for (const line of dataLines) {"
     "      if (line.startsWith('selector ')) selector = line.slice(9).trim();"
     "      else if (line.startsWith('mode ')) mode = line.slice(5).trim();"
     "      else if (line.startsWith('elements ')) elemLines.push(line.slice(9));"
     "    }"
     "    const html = elemLines.join('\\n');"
     "    if (html.includes('data-dao-stale=\"true\"')) {"
     "      state.stopped = true;"
     "      applyElementsSpec({ selector, mode, html });"
     "      p.pendingElements = null;"
     "      p.awaitingSignals = false;"
     "      state.awaitingSignals = false;"
     "      return true;"
     "    }"
     "    // Buffer elements per-response until THIS response's matching datastar-patch-signals arrives"
     "    p.pendingElements = { selector, mode, html };"
     "    p.awaitingSignals = true;"
     "    state.awaitingSignals = true;"
     "    return true;"
     "  } else if (eventName === 'datastar-patch-signals') {"
     "    const parsedPatches = [];"
     "    for (const line of dataLines) {"
     "      if (line.startsWith('signals ')) {"
     "        try { parsedPatches.push(JSON.parse(line.slice(8))); } catch (_) {}"
     "      }"
     "    }"
     "    const buffered = p.pendingElements;"
     "    p.pendingElements = null;"
     "    p.awaitingSignals = false;"
     "    state.awaitingSignals = false;"
     "    const rev = extractProjectionRevision(parsedPatches);"
     "    const hasValidRev = typeof rev === 'number' && Number.isFinite(rev);"
     "    // Require a valid revision before morphing any ordinary buffered elements!"
     "    if (buffered && !hasValidRev) {"
     "      p.droppedIncompletePairs++;"
     "      return true;"
     "    }"
     "    // Reject stale delayed pairs BEFORE touching the DOM or merging signals!"
     "    if (hasValidRev && rev < state.lastAppliedRevision) {"
     "      p.droppedStalePairs++;"
     "      return true;"
     "    }"
     "    if (hasValidRev) state.lastAppliedRevision = rev;"
     "    if (buffered) applyElementsSpec(buffered);"
     "    for (const patch of parsedPatches) mergeSignals(state.signals, patch);"
     "    p.appliedPairs++;"
     "    state.lastAppliedSeq++;"
     "    applyFocusAndScrollSignals();"
     "    return true;"
     "  }"
     "  return false;"
     "}"
     ""
     "export function parseSseBuffer(text, pairer = defaultPairer) {"
     "  const blocks = text.replace(/\\r\\n/g, '\\n').replace(/\\r/g, '\\n').split('\\n\\n');"
     "  const remainder = blocks.pop();"
     "  let frames = 0;"
     "  for (const block of blocks) {"
     "    if (!block.trim()) continue;"
     "    let eventName = 'message';"
     "    const dataLines = [];"
     "    for (const rawLine of block.split('\\n')) {"
     "      if (rawLine.startsWith(':')) continue;"
     "      if (rawLine.startsWith('event:')) eventName = rawLine.slice(6).trim();"
     "      else if (rawLine.startsWith('data:')) {"
     "        const rest = rawLine.slice(5);"
     "        dataLines.push(rest.startsWith(' ') ? rest.slice(1) : rest);"
     "      }"
     "    }"
     "    if (dispatchSseFrame(eventName, dataLines, pairer)) frames++;"
     "  }"
     "  return { remainder: remainder || '', frames };"
     "}"
     ""
     "export async function consumeSseResponse(res, onFrame, streamKind = 'sse', customPairer = null) {"
     "  if (!res || !res.body) return false;"
     "  const ct = (res.headers && res.headers.get ? (res.headers.get('content-type') || '') : '').toLowerCase();"
     "  if (!ct.includes('text/event-stream')) return false;"
     "  const pairer = customPairer || createStreamPairer(streamKind);"
     "  const reader = res.body.getReader();"
     "  const dec = new TextDecoder();"
     "  let buf = '';"
     "  let sawFrame = false;"
     "  for (;;) {"
     "    const { value, done } = await reader.read();"
     "    if (done) break;"
     "    const parsed = parseSseBuffer(buf + dec.decode(value, { stream: true }), pairer);"
     "    buf = parsed.remainder;"
     "    if (parsed.frames > 0) {"
     "      sawFrame = true;"
     "      if (onFrame) onFrame();"
     "    }"
     "  }"
     "  if (buf.trim()) {"
     "    const parsed = parseSseBuffer(buf + '\\n\\n', pairer);"
     "    if (parsed.frames > 0) {"
     "      sawFrame = true;"
     "      if (onFrame) onFrame();"
     "    }"
     "  }"
     "  // Discard any incomplete ordinary buffered elements at EOF (never morph without a valid revision)"
     "  if (pairer.pendingElements) {"
     "    pairer.pendingElements = null;"
     "    pairer.awaitingSignals = false;"
     "    state.awaitingSignals = false;"
     "    pairer.droppedIncompletePairs++;"
     "  }"
     "  return sawFrame;"
     "}"
     ""
     "async function executePost(url, payload, fetchImpl) {"
     "  const fn = fetchImpl || fetch;"
     "  const res = await fn(url, {"
     "    method: 'POST',"
     "    headers: buildHeaders(),"
     "    body: JSON.stringify(payload || {})"
     "  });"
     "  await consumeSseResponse(res, null, 'post');"
     "  return res;"
     "}"
     ""
     "export function postObservation(url, payload, fetchImpl) {"
     "  if (!url) return Promise.resolve(null);"
     "  const run = () => executePost(url, payload, fetchImpl);"
     "  const next = state.postQueue.then(run, run);"
     "  state.postQueue = next.catch(() => {});"
     "  return next;"
     "}"
     ""
     "function readPreeditSelection(el, preeditData, compStartUtf16) {"
     "  const data = typeof preeditData === 'string' ? preeditData : '';"
     "  const rawStart = typeof el.selectionStart === 'number' ? el.selectionStart : compStartUtf16 + data.length;"
     "  const rawEnd = typeof el.selectionEnd === 'number' ? el.selectionEnd : rawStart;"
     "  const relStartUtf16 = Math.max(0, Math.min(rawStart - compStartUtf16, data.length));"
     "  const relEndUtf16 = Math.max(relStartUtf16, Math.min(rawEnd - compStartUtf16, data.length));"
     "  const start = utf16ToScalarOffset(data, relStartUtf16);"
     "  const end = utf16ToScalarOffset(data, relEndUtf16);"
     "  return { start, length: Math.max(0, end - start) };"
     "}"
     ""
     "function readValueSelection(el) {"
     "  const val = typeof el.value === 'string' ? el.value : '';"
     "  const rawStart = typeof el.selectionStart === 'number' ? el.selectionStart : val.length;"
     "  const rawEnd = typeof el.selectionEnd === 'number' ? el.selectionEnd : rawStart;"
     "  const start = utf16ToScalarOffset(val, rawStart);"
     "  const end = utf16ToScalarOffset(val, rawEnd);"
     "  return { start, length: Math.max(0, end - start) };"
     "}"
     ""
     "function readModifiers(evt) {"
     "  const mods = [];"
     "  if (evt.altKey) mods.push('alt');"
     "  if (evt.ctrlKey) mods.push('control');"
     "  if (evt.metaKey) mods.push('meta');"
     "  if (evt.shiftKey) mods.push('shift');"
     "  return mods;"
     "}"
     ""
     "function wheelUnit(evt) {"
     "  if (evt.deltaMode === 1) return 'line';"
     "  if (evt.deltaMode === 2) return 'page';"
     "  return 'pixel';"
     "}"
     ""
     "function buildObsUrl(baseUrl, obs) {"
     "  if (!baseUrl) return null;"
     "  const u = new URL(baseUrl, typeof document !== 'undefined' ? document.baseURI : 'http://localhost/');"
     "  u.searchParams.set('obs', obs);"
     "  return u.pathname + u.search;"
     "}"
     ""
     "export function stop() {"
     "  state.stopped = true;"
     "  if (state.retryTimer) { clearTimeout(state.retryTimer); state.retryTimer = null; }"
     "  if (state.sseController) { state.sseController.abort(); state.sseController = null; }"
     "}"
     ""
     "export function connectSse(url, opts = {}) {"
     "  if (!url) return;"
     "  const fetchImpl = opts.fetch || fetch;"
     "  const schedule = opts.setTimeout || setTimeout;"
     "  const maxRetries = typeof opts.maxRetries === 'number' ? opts.maxRetries : state.maxRetries;"
     "  const baseDelayMs = typeof opts.baseDelayMs === 'number' ? opts.baseDelayMs : state.baseDelayMs;"
     "  const maxDelayMs = typeof opts.maxDelayMs === 'number' ? opts.maxDelayMs : state.maxDelayMs;"
     "  if (state.retryTimer) { clearTimeout(state.retryTimer); state.retryTimer = null; }"
     "  if (state.sseController) state.sseController.abort();"
     "  state.stopped = false;"
     "  state.sseUrl = url;"
     "  state.retryCount = 0;"
     ""
     "  const attempt = () => {"
     "    if (state.stopped) return;"
     "    const ac = new AbortController();"
     "    state.sseController = ac;"
     "    const scheduleReconnect = () => {"
     "      if (state.stopped || ac.signal.aborted) return;"
     "      if (state.retryCount >= maxRetries) return;"
     "      const delay = Math.min(maxDelayMs, baseDelayMs * (2 ** state.retryCount));"
     "      state.retryCount++;"
     "      state.retryTimer = schedule(() => { state.retryTimer = null; attempt(); }, delay);"
     "    };"
     "    Promise.resolve()"
     "      .then(() => fetchImpl(url, { method: 'GET', headers: { 'Accept': 'text/event-stream' }, signal: ac.signal }))"
     "      .then(async (res) => {"
     "        if (!res) { scheduleReconnect(); return; }"
     "        if (res.status === 401 || res.status === 403 || res.status === 404 || res.status === 410) {"
     "          state.stopped = true;"
     "          return;"
     "        }"
     "        if (res.status !== 200) { scheduleReconnect(); return; }"
     "        await consumeSseResponse(res, () => { state.retryCount = 0; });"
     "        // Unexpected EOF on long-lived SSE subscription -> reconnect unless terminal recovery stopped it"
     "        scheduleReconnect();"
     "      })"
     "      .catch(() => { scheduleReconnect(); });"
     "  };"
     "  attempt();"
     "}"
     ""
     "export function boot(rootEl) {"
     "  const root = rootEl || document.getElementById('dao-root');"
     "  if (!root) return;"
     "  const initSignals = root.getAttribute('data-signals');"
     "  if (initSignals) {"
     "    try {"
     "      const parsed = JSON.parse(initSignals);"
     "      mergeSignals(state.signals, parsed);"
     "      if (parsed && typeof parsed.daoProjectionRevision === 'number') {"
     "        state.lastAppliedRevision = Math.max(state.lastAppliedRevision, parsed.daoProjectionRevision);"
     "      }"
     "    } catch (_) {}"
     "  }"
     "  const sseUrl = root.getAttribute('data-dao-sse');"
     "  if (sseUrl) connectSse(sseUrl);"
     "  applyFocusAndScrollSignals();"
     ""
     "  root.addEventListener('click', (evt) => {"
     "    const el = evt.target && evt.target.closest ? evt.target.closest('[data-dao-action]') : null;"
     "    if (!el || el.getAttribute('data-dao-ime') === 'true') return;"
     "    if (el.hasAttribute('disabled') || el.closest('[inert]')) return;"
     "    if (el.tagName === 'INPUT' && el.type === 'checkbox') return;"
     "    postObservation(el.dataset.daoAction, { durationUs: 0 });"
     "  });"
     ""
     "  root.addEventListener('keydown', (evt) => {"
     "    if (evt.key !== 'Tab') return;"
     "    const active = document.activeElement && root.contains(document.activeElement) ? document.activeElement : root.querySelector('[data-dao-node]');"
     "    const nodeEl = active && active.closest ? active.closest('[data-dao-node]') : null;"
     "    if (!nodeEl) return;"
     "    const base = nodeEl.dataset.daoObsFocus || nodeEl.dataset.daoAction;"
     "    const url = buildObsUrl(base, evt.shiftKey ? 'shift-tab' : 'tab');"
     "    if (!url) return;"
     "    evt.preventDefault();"
     "    postObservation(url, { key: 'Tab', shiftKey: !!evt.shiftKey });"
     "  });"
     ""
     "  root.addEventListener('focusin', (evt) => {"
     "    const el = evt.target && evt.target.closest ? evt.target.closest('[data-dao-node]') : null;"
     "    if (!el) return;"
     "    const url = el.dataset.daoObsFocus || buildObsUrl(el.dataset.daoAction, 'focus');"
     "    postObservation(url, {});"
     "  });"
     ""
     "  root.addEventListener('focusout', (evt) => {"
     "    const el = evt.target && evt.target.closest ? evt.target.closest('[data-dao-node]') : null;"
     "    if (!el) return;"
     "    if (state.lastCompletedEdit && state.lastCompletedEdit.el === el) state.lastCompletedEdit = null;"
     "    const url = el.dataset.daoObsBlur || buildObsUrl(el.dataset.daoAction, 'blur');"
     "    postObservation(url, {});"
     "  });"
     ""
     "  root.addEventListener('compositionstart', (evt) => {"
     "    const el = evt.target && evt.target.closest ? evt.target.closest('[data-dao-obs-comp-start]') : null;"
     "    if (!el) return;"
     "    const seq = ++state.compSeq;"
     "    const compId = 'c-' + seq;"
     "    const editId = 'e-' + seq;"
     "    const startUtf16 = typeof el.selectionStart === 'number' ? el.selectionStart : 0;"
     "    state.activeComp = { compId, editId, el, startUtf16 };"
     "    state.lastCompletedEdit = null;"
     "    postObservation(el.dataset.daoObsCompStart, { compositionId: compId, editId });"
     "  });"
     ""
     "  root.addEventListener('compositionupdate', (evt) => {"
     "    const el = evt.target && evt.target.closest ? evt.target.closest('[data-dao-obs-comp-update]') : null;"
     "    if (!el || !state.activeComp || state.activeComp.el !== el) return;"
     "    const data = typeof evt.data === 'string' ? evt.data : '';"
     "    postObservation(el.dataset.daoObsCompUpdate, {"
     "      compositionId: state.activeComp.compId,"
     "      editId: state.activeComp.editId,"
     "      data,"
     "      text: data,"
     "      selection: readPreeditSelection(el, data, state.activeComp.startUtf16)"
     "    });"
     "  });"
     ""
     "  root.addEventListener('compositionend', (evt) => {"
     "    const el = evt.target && evt.target.closest ? evt.target.closest('[data-dao-obs-comp-end]') : null;"
     "    if (!el) return;"
     "    const data = typeof evt.data === 'string' ? evt.data : '';"
     "    const fullVal = typeof el.value === 'string' ? el.value : data;"
     "    const active = state.activeComp && state.activeComp.el === el ? state.activeComp : null;"
     "    state.activeComp = null;"
     "    const compId = active ? active.compId : null;"
     "    const editId = active ? active.editId : null;"
     "    if (compId && data.length > 0) {"
     "      state.lastCompletedEdit = { compId, editId, el, value: fullVal, consumedInput: false };"
     "    } else {"
     "      state.lastCompletedEdit = null;"
     "    }"
     "    postObservation(el.dataset.daoObsCompEnd, {"
     "      compositionId: compId,"
     "      editId,"
     "      data,"
     "      text: data,"
     "      value: fullVal,"
     "      aborted: data.length === 0"
     "    });"
     "  });"
     ""
     "  root.addEventListener('input', (evt) => {"
     "    const el = evt.target && evt.target.closest ? evt.target.closest('[data-dao-obs-input]') : null;"
     "    if (!el) return;"
     "    const val = typeof el.value === 'string' ? el.value : '';"
     "    const active = state.activeComp && state.activeComp.el === el ? state.activeComp : null;"
     "    const last = state.lastCompletedEdit;"
     "    const isPairedInput = !active && !evt.isComposing && last && last.el === el && !last.consumedInput && last.value === val;"
     "    let compId = null;"
     "    let editId = null;"
     "    if (active) {"
     "      compId = active.compId;"
     "      editId = active.editId;"
     "    } else if (isPairedInput) {"
     "      compId = last.compId;"
     "      editId = last.editId;"
     "      last.consumedInput = true;"
     "    } else if (last && last.el === el) {"
     "      // Ordinary typing began -> retire post-composition editId immediately!"
     "      state.lastCompletedEdit = null;"
     "    }"
     "    postObservation(el.dataset.daoObsInput, {"
     "      text: val,"
     "      value: val,"
     "      isComposing: !!evt.isComposing,"
     "      compositionId: compId,"
     "      editId,"
     "      selection: active ? readPreeditSelection(el, val, active.startUtf16) : readValueSelection(el)"
     "    });"
     "  });"
     ""
     "  root.addEventListener('change', (evt) => {"
     "    const el = evt.target;"
     "    if (!el) return;"
     "    if (el.tagName === 'INPUT' && el.type === 'checkbox' && el.dataset.daoAction) {"
     "      postObservation(el.dataset.daoAction, { checked: !!el.checked });"
     "      return;"
     "    }"
     "    const editor = el.closest ? el.closest('[data-dao-obs-change]') : null;"
     "    if (!editor) return;"
     "    const val = typeof editor.value === 'string' ? editor.value : '';"
     "    const last = state.lastCompletedEdit;"
     "    const paired = last && last.el === editor && last.value === val ? last : null;"
     "    state.lastCompletedEdit = null;"
     "    postObservation(editor.dataset.daoObsChange, {"
     "      text: val,"
     "      value: val,"
     "      compositionId: paired ? paired.compId : null,"
     "      editId: paired ? paired.editId : null"
     "    });"
     "  });"
     ""
     "  root.addEventListener('scroll', (evt) => {"
     "    const el = evt.target && evt.target.getAttribute && evt.target.hasAttribute('data-dao-obs-scroll') ? evt.target : null;"
     "    if (!el) return;"
     "    postObservation(el.dataset.daoObsScroll, {"
     "      scrollTop: el.scrollTop || 0,"
     "      scrollLeft: el.scrollLeft || 0,"
     "      anchorRow: el.getAttribute('data-dao-anchor-row') || null,"
     "      intraOffset: 0"
     "    });"
     "  }, true);"
     ""
     "  root.addEventListener('wheel', (evt) => {"
     "    const el = evt.target && evt.target.closest ? evt.target.closest('[data-dao-obs-wheel]') : null;"
     "    if (!el) return;"
     "    postObservation(el.dataset.daoObsWheel, {"
     "      delta: { x: evt.deltaX || 0, y: evt.deltaY || 0 },"
     "      position: { x: evt.clientX || 0, y: evt.clientY || 0 },"
     "      deltaUnit: wheelUnit(evt),"
     "      phase: 'discrete',"
     "      modifiers: readModifiers(evt),"
     "      timeUs: Math.round((evt.timeStamp || 0) * 1000)"
     "    });"
     "  }, { passive: true });"
     "}"
     ""
     "if (typeof document !== 'undefined') {"
     "  if (document.readyState === 'loading') {"
     "    document.addEventListener('DOMContentLoaded', () => boot(), { once: true });"
     "  } else {"
     "    boot();"
     "  }"
     "}"]))


(defn adapter-script
  "Return the CSP-strict, eval-free browser adapter ES module source string."
  []
  adapter-script-source)


;; =============================================================================
;; Pure Portable RFC 8259 JSON & Pre-Validated Safe EDN Decoders
;; =============================================================================

(defn- json-ws?
  [cp]
  (or (= cp 0x20) (= cp 0x09) (= cp 0x0A) (= cp 0x0D)))


(defn- skip-ws
  [cps n i]
  (loop [idx i]
    (if (and (< idx n) (json-ws? (nth cps idx)))
      (recur (inc idx))
      idx)))


(defn- parse-hex4
  [cps n i]
  (when (<= (+ i 4) n)
    (let [d0 (get hex-digits (nth cps i))
          d1 (get hex-digits (nth cps (+ i 1)))
          d2 (get hex-digits (nth cps (+ i 2)))
          d3 (get hex-digits (nth cps (+ i 3)))]
      (when (and d0 d1 d2 d3)
        (+ (* d0 4096) (* d1 256) (* d2 16) d3)))))


(defn- parse-json-string
  [cps n i]
  (when (and (< i n) (= 0x22 (nth cps i)))
    (loop [idx (inc i)
           out []]
      (if (>= idx n)
        nil
        (let [cp (nth cps idx)]
          (cond
            (= cp 0x22)
            {:value (apply str out) :next (inc idx)}

            (< cp 0x20)
            nil

            (= cp 0x5C)
            (if (>= (inc idx) n)
              nil
              (let [esc (nth cps (inc idx))]
                (case esc
                  0x22 (recur (+ idx 2) (conj out "\""))
                  0x5C (recur (+ idx 2) (conj out "\\"))
                  0x2F (recur (+ idx 2) (conj out "/"))
                  0x62 (recur (+ idx 2) (conj out "\b"))
                  0x66 (recur (+ idx 2) (conj out "\f"))
                  0x6E (recur (+ idx 2) (conj out "\n"))
                  0x72 (recur (+ idx 2) (conj out "\r"))
                  0x74 (recur (+ idx 2) (conj out "\t"))
                  0x75
                  (when-let [u1 (parse-hex4 cps n (+ idx 2))]
                    (cond
                      (<= 0xD800 u1 0xDBFF)
                      (when (and (<= (+ idx 12) n)
                                 (= 0x5C (nth cps (+ idx 6)))
                                 (= 0x75 (nth cps (+ idx 7))))
                        (when-let [u2 (parse-hex4 cps n (+ idx 8))]
                          (when (<= 0xDC00 u2 0xDFFF)
                            (let [full (+ 0x10000
                                          (* (- u1 0xD800) 0x400)
                                          (- u2 0xDC00))]
                              (recur (+ idx 12) (conj out (code-point->str full)))))))

                      (<= 0xDC00 u1 0xDFFF)
                      nil

                      :else
                      (recur (+ idx 6) (conj out (code-point->str u1)))))
                  nil)))

            :else
            (recur (inc idx) (conj out (code-point->str cp)))))))))


(defn- parse-json-number
  [cps n i]
  (let [start i
        idx (if (and (< i n) (= 0x2D (nth cps i))) (inc i) i)]
    (when (< idx n)
      (let [first-d (nth cps idx)
            int-end
            (cond
              (= first-d 0x30) (inc idx)
              (<= 0x31 first-d 0x39)
              (loop [j (inc idx)]
                (if (and (< j n) (<= 0x30 (nth cps j) 0x39))
                  (recur (inc j))
                  j))
              :else nil)]
        (when int-end
          (let [frac-end
                (if (and (< int-end n) (= 0x2E (nth cps int-end)))
                  (let [after-dot (inc int-end)]
                    (if (and (< after-dot n) (<= 0x30 (nth cps after-dot) 0x39))
                      (loop [j (inc after-dot)]
                        (if (and (< j n) (<= 0x30 (nth cps j) 0x39))
                          (recur (inc j))
                          j))
                      ::invalid))
                  int-end)]
            (when (not= ::invalid frac-end)
              (let [exp-end
                    (if (and (< frac-end n)
                             (or (= 0x65 (nth cps frac-end))
                                 (= 0x45 (nth cps frac-end))))
                      (let [j0 (inc frac-end)
                            j1 (if (and (< j0 n)
                                        (or (= 0x2B (nth cps j0))
                                            (= 0x2D (nth cps j0))))
                                 (inc j0)
                                 j0)]
                        (if (and (< j1 n) (<= 0x30 (nth cps j1) 0x39))
                          (loop [j (inc j1)]
                            (if (and (< j n) (<= 0x30 (nth cps j) 0x39))
                              (recur (inc j))
                              j))
                          ::invalid))
                      frac-end)]
                (when (not= ::invalid exp-end)
                  (let [num-str (apply str (map code-point->str (subvec cps start exp-end)))
                        parsed (try
                                 (edn/read-string num-str)
                                 (catch #?(:cljd Object :jolt Exception :cljs :default :clj Throwable) _
                                   nil))]
                    (when (finite-number? parsed)
                      {:value parsed :next exp-end})))))))))))


(declare parse-json-value)


(defn- parse-json-array
  [cps n i depth]
  (when (<= depth max-json-depth)
    (let [i1 (skip-ws cps n (inc i))]
      (if (and (< i1 n) (= 0x5D (nth cps i1)))
        {:value [] :next (inc i1)}
        (loop [idx i1
               acc []]
          (when-let [{:keys [value next]} (parse-json-value cps n idx depth)]
            (let [after (skip-ws cps n next)
                  acc' (conj acc value)]
              (when (< after n)
                (let [sep (nth cps after)]
                  (cond
                    (= sep 0x5D) {:value acc' :next (inc after)}
                    (= sep 0x2C) (recur (skip-ws cps n (inc after)) acc')
                    :else nil))))))))))


(defn- parse-json-object
  [cps n i depth]
  (when (<= depth max-json-depth)
    (let [i1 (skip-ws cps n (inc i))]
      (if (and (< i1 n) (= 0x7D (nth cps i1)))
        {:value {} :next (inc i1)}
        (loop [idx i1
               acc {}]
          (when-let [{k :value next-k :next} (parse-json-string cps n idx)]
            (let [colon-idx (skip-ws cps n next-k)]
              (when (and (< colon-idx n) (= 0x3A (nth cps colon-idx)))
                (let [val-idx (skip-ws cps n (inc colon-idx))]
                  (when-let [{v :value next-v :next} (parse-json-value cps n val-idx depth)]
                    (let [after (skip-ws cps n next-v)
                          acc' (assoc acc k v)]
                      (when (< after n)
                        (let [sep (nth cps after)]
                          (cond
                            (= sep 0x7D) {:value acc' :next (inc after)}
                            (= sep 0x2C) (recur (skip-ws cps n (inc after)) acc')
                            :else nil))))))))))))))


(defn- match-literal?
  [cps n i target-cps]
  (let [m (count target-cps)]
    (and (<= (+ i m) n)
         (loop [k 0]
           (if (= k m)
             true
             (if (= (nth cps (+ i k)) (nth target-cps k))
               (recur (inc k))
               false))))))


(def ^:private true-cps (host-text/code-points "true"))
(def ^:private false-cps (host-text/code-points "false"))
(def ^:private null-cps (host-text/code-points "null"))


(defn- parse-json-value
  [cps n i depth]
  (when (and (< i n) (<= depth max-json-depth))
    (let [cp (nth cps i)]
      (cond
        (= cp 0x7B) (parse-json-object cps n i (inc depth))
        (= cp 0x5B) (parse-json-array cps n i (inc depth))
        (= cp 0x22) (parse-json-string cps n i)
        (or (= cp 0x2D) (<= 0x30 cp 0x39)) (parse-json-number cps n i)
        (match-literal? cps n i true-cps) {:value true :next (+ i 4)}
        (match-literal? cps n i false-cps) {:value false :next (+ i 5)}
        (match-literal? cps n i null-cps) {:value nil :next (+ i 4)}
        :else nil))))


(defn parse-json
  "Pure, portable RFC 8259 JSON parser with strict byte & nesting-depth caps.
   Returns `{:ok? true :value v}` or `{:ok? false :code ...}`.
   Total function: never throws."
  ([s] (parse-json s default-max-body-bytes))
  ([s max-bytes]
   (cond
     (not (string? s))
     {:ok? false :code :yang.html.router/malformed-json}

     (> (utf8-byte-length s) max-bytes)
     {:ok? false :code :yang.html.router/payload-too-large}

     :else
     (let [cps (host-text/code-points s)
           n (count cps)
           start (skip-ws cps n 0)]
       (if-let [{:keys [value next]} (parse-json-value cps n start 0)]
         (let [end (skip-ws cps n next)]
           (if (= end n)
             {:ok? true :value value}
             {:ok? false :code :yang.html.router/malformed-json}))
         {:ok? false :code :yang.html.router/malformed-json})))))


;; --- Pre-Read EDN Structural Validator (Nesting Cap, Zero Reader Macros, Exact Single-Form EOF) ---

(defn- edn-ws?
  [cp]
  (or (= cp 0x20) (= cp 0x09) (= cp 0x0A) (= cp 0x0D) (= cp 0x2C)))


(defn- edn-delimiter?
  [cp]
  (or (edn-ws? cp)
      (= cp 0x28) (= cp 0x29) ;; ( )
      (= cp 0x5B) (= cp 0x5D) ;; [ ]
      (= cp 0x7B) (= cp 0x7D) ;; { }
      (= cp 0x22)            ;; "
      (= cp 0x3B)))          ;; ;


(defn- skip-edn-ws-and-comments
  [cps n i]
  (loop [idx i]
    (cond
      (>= idx n) idx
      (edn-ws? (nth cps idx)) (recur (inc idx))
      (= 0x3B (nth cps idx)) ;; ';' comment until LF/CR/EOF
      (let [eol (loop [j (inc idx)]
                  (if (or (>= j n) (= 0x0A (nth cps j)) (= 0x0D (nth cps j)))
                    j
                    (recur (inc j))))]
        (recur eol))
      :else idx)))


(defn- scan-edn-form
  "Pure pre-read scanner verifying a single safe EDN form without calling
   `edn/read-string`. Enforces nesting depth `<= max-depth`, rejects all `#`
   dispatch forms except `#{` sets (rejecting `#_`, `#:`, `#uuid`, tagged
   literals, reader aliases), and returns next index or `nil` on violation."
  [cps n i depth max-depth]
  (let [idx (skip-edn-ws-and-comments cps n i)]
    (when (< idx n)
      (let [cp (nth cps idx)]
        (cond
          ;; Opening delimiters: ( [ {
          (or (= cp 0x28) (= cp 0x5B) (= cp 0x7B))
          (when (< depth max-depth)
            (let [close-cp (case cp 0x28 0x29 0x5B 0x5D 0x7B 0x7D)]
              (loop [j (skip-edn-ws-and-comments cps n (inc idx))]
                (when (< j n)
                  (if (= close-cp (nth cps j))
                    (inc j)
                    (when-let [after (scan-edn-form cps n j (inc depth) max-depth)]
                      (recur (skip-edn-ws-and-comments cps n after))))))))

          ;; Unexpected closing delimiter
          (or (= cp 0x29) (= cp 0x5D) (= cp 0x7D))
          nil

          ;; String literal
          (= cp 0x22)
          (loop [j (inc idx)]
            (when (< j n)
              (let [c (nth cps j)]
                (cond
                  (= c 0x22) (inc j)
                  (= c 0x5C) (when (< (inc j) n) (recur (+ j 2)))
                  :else (recur (inc j))))))

          ;; Character literal \x or \newline / \uXXXX
          (= cp 0x5C)
          (when (< (inc idx) n)
            (loop [j (+ idx 2)]
              (if (or (>= j n) (edn-delimiter? (nth cps j)))
                j
                (recur (inc j)))))

          ;; Dispatch '#': ONLY safe set literal '#{' is permitted!
          ;; Rejects '#_', '#:', '#uuid', '#inst', '#foo/bar', '#=', etc.
          (= cp 0x23)
          (when (and (< (inc idx) n)
                     (= 0x7B (nth cps (inc idx)))
                     (< depth max-depth))
            (loop [j (skip-edn-ws-and-comments cps n (+ idx 2))]
              (when (< j n)
                (if (= 0x7D (nth cps j))
                  (inc j)
                  (when-let [after (scan-edn-form cps n j (inc depth) max-depth)]
                    (recur (skip-edn-ws-and-comments cps n after)))))))

          ;; Disallow reader macros: @ ~ ` ' ^ %
          (or (= cp 0x40) (= cp 0x7E) (= cp 0x60) (= cp 0x27) (= cp 0x5E))
          nil

          ;; Atom token (keyword, symbol, number, boolean, nil)
          :else
          (let [end (loop [j idx]
                      (if (or (>= j n) (edn-delimiter? (nth cps j)))
                        j
                        (if (or (= 0x23 (nth cps j)) (= 0x40 (nth cps j)) (= 0x5E (nth cps j)))
                          ::invalid
                          (recur (inc j)))))]
            (when (and (integer? end) (> end idx))
              ;; Reject double-colon alias keywords like `::foo` or `::ns/foo`
              (when-not (and (= 0x3A (nth cps idx))
                             (< (inc idx) end)
                             (= 0x3A (nth cps (inc idx))))
                end))))))))


(defn- validate-single-edn-form
  "Pre-read check: enforces byte limit, nesting depth `<= max-depth`, zero
   reader aliases/tags, and EXACTLY ONE form followed by EOF."
  [s max-bytes max-depth require-map?]
  (cond
    (not (string? s))
    {:ok? false :code :yang.html.router/malformed-edn}

    (> (utf8-byte-length s) max-bytes)
    {:ok? false :code :yang.html.router/payload-too-large}

    (contains-disallowed-body-control? s)
    {:ok? false :code :yang.html.router/control-char-injection}

    :else
    (let [cps (host-text/code-points s)
          n (count cps)
          start (skip-edn-ws-and-comments cps n 0)]
      (cond
        (>= start n)
        {:ok? false :code :yang.html.router/malformed-edn}

        (and require-map? (not= 0x7B (nth cps start)))
        {:ok? false :code :yang.html.router/malformed-edn}

        :else
        (if-let [after (scan-edn-form cps n start 0 max-depth)]
          (let [end (skip-edn-ws-and-comments cps n after)]
            (if (= end n)
              {:ok? true}
              {:ok? false :code :yang.html.router/malformed-edn}))
          {:ok? false :code :yang.html.router/malformed-edn})))))


(defn parse-edn-map
  "Pure, safe EDN map parser with pre-read byte & nesting-depth caps, exact
   single-form + EOF check, reader-alias/tag refusal, and control-char check.
   Total function: never throws."
  ([s] (parse-edn-map s default-max-body-bytes))
  ([s max-bytes]
   (cond
     (not (string? s))
     {:ok? false :code :yang.html.router/malformed-edn}

     (> (utf8-byte-length s) max-bytes)
     {:ok? false :code :yang.html.router/payload-too-large}

     (contains-disallowed-body-control? s)
     {:ok? false :code :yang.html.router/control-char-injection}

     (str/blank? s)
     {:ok? true :value {}}

     :else
     (let [pre (validate-single-edn-form s max-bytes max-edn-depth true)]
       (if-not (:ok? pre)
         pre
         (let [parsed (try
                        (edn/read-string s)
                        (catch #?(:cljd Object :jolt Exception :cljs :default :clj Throwable) _
                          ::failed))]
           (if (map? parsed)
             {:ok? true :value parsed}
             {:ok? false :code :yang.html.router/malformed-edn})))))))


(defn decode-target-id-strict
  "Strictly decode a typed `yang.html` target ID (`k:`, `s:`, `y:`, `n:`, `e:`),
   enforcing byte cap, control-char check, pre-read single-form/nesting-depth/
   no-reader-alias validation on `n:`/`e:`, and exact canonical round-trip
   `(= raw (html/encode-target-id decoded))`. Returns decoded ID or `nil`."
  [raw]
  (when (and (string? raw)
             (>= (count raw) 2)
             (<= (utf8-byte-length raw) default-max-target-bytes)
             (not (contains-ascii-control? raw))
             (= \: (nth raw 1)))
    (let [tag (nth raw 0)
          body (subs raw 2)
          pre-ok? (case tag
                    (\s \k \y) true
                    (\n \e) (:ok? (validate-single-edn-form
                                    body default-max-target-bytes 16 false))
                    false)]
      (when pre-ok?
        (let [decoded (html/decode-target-id raw)]
          (when (and (html/valid-target-id? decoded)
                     (= raw (html/encode-target-id decoded)))
            decoded))))))


;; =============================================================================
;; Pure Request Normalization & Signal Decoding (`yang.html.md` §3.2)
;; =============================================================================

(defn- normalize-headers
  [headers]
  (if (map? headers)
    (reduce (fn [acc [k v]]
              (assoc acc (str/lower-case (if (keyword? k) (name k) (str k)))
                     (if (nil? v) "" (str v))))
            {}
            headers)
    {}))


(defn- normalize-method
  [m]
  (cond
    (keyword? m) (keyword (str/lower-case (name m)))
    (string? m) (keyword (str/lower-case (str/trim m)))
    :else nil))


(defn- split-path-and-query
  [raw-path raw-query explicit-query-invalid?]
  (if (string? raw-path)
    (let [q-idx (str/index-of raw-path "?")]
      (if (some? q-idx)
        [(subs raw-path 0 q-idx)
         (cond
           explicit-query-invalid? raw-query
           (and (string? raw-query) (not (str/blank? raw-query))) raw-query
           :else (subs raw-path (inc q-idx)))]
        [raw-path raw-query]))
    [nil raw-query]))


(defn- normalize-request
  "Accept either `dao.stream.http` (`:http/method`, `:http/path`, `:http/query`,
   `:http/headers`, `:http/body`, `:http/exchange`) or plain HTTP maps
   (`:method`, `:path`, `:query`, `:headers`, `:body`, `:exchange`).
   Validates explicit `:http/query`/`:query`/`:query-string` BEFORE inline URI
   query extraction so a non-string explicit query is never masked."
  [req]
  (when (map? req)
    (let [raw-path (or (:http/path req) (:path req) (:uri req))
          has-explicit-q? (or (contains? req :http/query)
                              (contains? req :query)
                              (contains? req :query-string))
          raw-query (cond
                      (contains? req :http/query) (:http/query req)
                      (contains? req :query) (:query req)
                      (contains? req :query-string) (:query-string req)
                      :else nil)
          explicit-q-invalid? (and has-explicit-q?
                                   (some? raw-query)
                                   (not (string? raw-query)))
          [path query] (split-path-and-query raw-path raw-query explicit-q-invalid?)]
      {:exchange (or (:http/exchange req) (:exchange req))
       :method (normalize-method (or (:http/method req) (:method req) (:request-method req)))
       :raw-path raw-path
       :path path
       :query query
       :query-invalid? explicit-q-invalid?
       :headers (normalize-headers (or (:http/headers req) (:headers req)))
       :body (if (contains? req :http/body) (:http/body req) (:body req))})))


(defn- validate-decoded-value
  "Enforce equivalent depth, node-count, and UTF-8 byte bounds on an already-
   decoded map body BEFORE walking it:
   - Accepts ONLY concrete EDN collections (`map?`, `vector?`, `set?`, `list?`),
     immediately rejecting arbitrary/lazy `seq?` values in O(1).
   - Charges `(count v)` against remaining `max-nodes` BEFORE pushing elements
     onto the work stack so huge collections fail immediately in O(1)."
  [root max-bytes]
  (let [max-nodes (max 16 (quot max-bytes 2))]
    (loop [stack [[root 0]]
           nodes 0
           bytes 0]
      (if (empty? stack)
        {:ok? true}
        (let [[v depth] (peek stack)
              rest-stack (pop stack)
              nodes' (inc nodes)
              queued (count rest-stack)]
          (cond
            (> depth max-json-depth)
            {:ok? false :code :yang.html.router/malformed-body}

            (> nodes' max-nodes)
            {:ok? false :code :yang.html.router/payload-too-large}

            (string? v)
            (let [bytes' (+ bytes (utf8-byte-length v) 2)]
              (if (> bytes' max-bytes)
                {:ok? false :code :yang.html.router/payload-too-large}
                (recur rest-stack nodes' bytes')))

            (or (keyword? v) (symbol? v))
            (let [bytes' (+ bytes (utf8-byte-length (str v)) 2)]
              (if (> bytes' max-bytes)
                {:ok? false :code :yang.html.router/payload-too-large}
                (recur rest-stack nodes' bytes')))

            (map? v)
            (let [bytes' (+ bytes 2)
                  next-depth (inc depth)
                  c (count v)
                  needed (* 2 c)]
              (cond
                (> bytes' max-bytes)
                {:ok? false :code :yang.html.router/payload-too-large}

                (> next-depth max-json-depth)
                {:ok? false :code :yang.html.router/malformed-body}

                (> (+ nodes' queued needed) max-nodes)
                {:ok? false :code :yang.html.router/payload-too-large}

                :else
                (recur (reduce (fn [st [k val]]
                                 (-> st
                                     (conj [k next-depth])
                                     (conj [val next-depth])))
                               rest-stack
                               v)
                       nodes'
                       bytes')))

            (or (vector? v) (set? v) (list? v))
            (let [bytes' (+ bytes 2)
                  next-depth (inc depth)
                  c (count v)]
              (cond
                (> bytes' max-bytes)
                {:ok? false :code :yang.html.router/payload-too-large}

                (> next-depth max-json-depth)
                {:ok? false :code :yang.html.router/malformed-body}

                (> (+ nodes' queued c) max-nodes)
                {:ok? false :code :yang.html.router/payload-too-large}

                :else
                (recur (reduce (fn [st item] (conj st [item next-depth]))
                               rest-stack
                               v)
                       nodes'
                       bytes')))

            ;; Reject arbitrary/lazy seqs immediately without realizing them!
            (seq? v)
            {:ok? false :code :yang.html.router/malformed-body}

            :else
            (let [bytes' (+ bytes 4)]
              (if (> bytes' max-bytes)
                {:ok? false :code :yang.html.router/payload-too-large}
                (recur rest-stack nodes' bytes')))))))))


(defn- decode-body-bytes
  "Check body byte limit and decode UTF-8 string cleanly. Never throws."
  [body max-bytes]
  (cond
    (nil? body)
    {:ok? true :text ""}

    (string? body)
    (let [sz (utf8-byte-length body)]
      (if (> sz max-bytes)
        {:ok? false :code :yang.html.router/payload-too-large :size sz :limit max-bytes}
        {:ok? true :text body}))

    (host-bytes/bytes? body)
    (let [sz (host-bytes/length body)]
      (if (> sz max-bytes)
        {:ok? false :code :yang.html.router/payload-too-large :size sz :limit max-bytes}
        (let [decoded (try
                        (host-text/utf8-decode body)
                        (catch #?(:cljd Object :jolt Exception :cljs :default :clj Throwable) _
                          ::invalid-utf8))]
          (if (= ::invalid-utf8 decoded)
            {:ok? false :code :yang.html.router/invalid-utf8}
            {:ok? true :text decoded}))))

    (map? body)
    (let [vres (validate-decoded-value body max-bytes)]
      (if (:ok? vres)
        {:ok? true :map body}
        vres))

    :else
    {:ok? false :code :yang.html.router/malformed-body}))


(defn- parse-query-params
  "Parse raw query string into `{:ok? true :params {k v}}` with strict RFC 3986
   percent-decoding. Rejects non-string queries, malformed percent escapes, or
   control-char injection."
  [query]
  (cond
    (or (nil? query) (= "" query))
    {:ok? true :params {}}

    (not (string? query))
    {:ok? false :code :yang.html.router/malformed-request}

    (contains-ascii-control? query)
    {:ok? false :code :yang.html.router/control-char-injection}

    :else
    (reduce (fn [acc pair]
              (if-not (:ok? acc)
                acc
                (if (str/blank? pair)
                  acc
                  (let [[rk rv] (str/split pair #"=" 2)
                        dk (html/percent-decode rk)
                        dv (if (some? rv) (html/percent-decode rv) "")]
                    (cond
                      (or (nil? dk) (nil? dv))
                      {:ok? false :code :yang.html.router/malformed-percent-encoding}

                      (or (contains-ascii-control? dk) (contains-ascii-control? dv))
                      {:ok? false :code :yang.html.router/control-char-injection}

                      :else
                      (assoc-in acc [:params dk] dv))))))
            {:ok? true :params {}}
            (str/split query #"&"))))


(defn- char-disallowed-control?
  "True if `v` is a character literal representing a disallowed ASCII control char."
  [v]
  (and #?(:cljd false :jolt (char? v) :cljs false :clj (char? v))
       (contains-disallowed-body-control? (str v))))


(defn- value-contains-disallowed-control?
  "Recursively detect disallowed control chars (such as \\u0000 or \\u0007
   decoded from JSON \\uXXXX escapes or EDN character literals) in strings,
   characters, and keys, bounded by `max-json-depth`."
  ([v] (value-contains-disallowed-control? v 0))
  ([v depth]
   (if (> depth max-json-depth)
     true
     (cond
       (string? v) (contains-disallowed-body-control? v)
       (char-disallowed-control? v) true
       (map? v) (boolean (some (fn [[k val]]
                                 (or (value-contains-disallowed-control? k (inc depth))
                                     (value-contains-disallowed-control? val (inc depth))))
                               v))
       (or (vector? v) (seq? v) (set? v))
       (boolean (some #(value-contains-disallowed-control? % (inc depth)) v))
       :else false))))


(defn decode-signals-strict
  "Pure projection `(decode-signals-strict http-req max-body-bytes)` returning
   `{:ok? true :signals {...}}` or `{:ok? false :code ...}`.
   Never mutates the ingress request and never treats signals as authority."
  ([http-req] (decode-signals-strict http-req default-max-body-bytes))
  ([http-req max-body-bytes]
   (if-let [req (normalize-request http-req)]
     (if (:query-invalid? req)
       {:ok? false :code :yang.html.router/malformed-request}
       (let [limit (if (and (integer? max-body-bytes) (pos? max-body-bytes))
                     max-body-bytes
                     default-max-body-bytes)
             method (:method req)
             content-type (str/lower-case (or (get (:headers req) "content-type") ""))]
       (if (contains? #{:get :delete} method)
         (let [qres (parse-query-params (:query req))]
           (if-not (:ok? qres)
             qres
             (let [raw (get-in qres [:params "datastar"])]
               (cond
                 (or (nil? raw) (str/blank? raw))
                 {:ok? true :signals {}}

                 (> (utf8-byte-length raw) limit)
                 {:ok? false :code :yang.html.router/payload-too-large}

                 :else
                 (let [parsed (parse-json raw limit)]
                   (cond
                     (not (and (:ok? parsed) (map? (:value parsed))))
                     {:ok? false :code (if (= :yang.html.router/payload-too-large (:code parsed))
                                         :yang.html.router/payload-too-large
                                         :yang.html.router/malformed-body)}

                     (value-contains-disallowed-control? (:value parsed))
                     {:ok? false :code :yang.html.router/control-char-injection}

                     :else {:ok? true :signals (:value parsed)}))))))
         (let [bres (decode-body-bytes (:body req) limit)]
           (if-not (:ok? bres)
             bres
             (cond
               (contains? bres :map)
               (if (value-contains-disallowed-control? (:map bres))
                 {:ok? false :code :yang.html.router/control-char-injection}
                 {:ok? true :signals (:map bres)})

               (str/blank? (:text bres))
               {:ok? true :signals {}}

               (contains-disallowed-body-control? (:text bres))
               {:ok? false :code :yang.html.router/control-char-injection}

               (str/starts-with? content-type "application/edn")
               (let [parsed (parse-edn-map (:text bres) limit)]
                 (cond
                   (not (:ok? parsed)) {:ok? false :code (:code parsed)}
                   (value-contains-disallowed-control? (:value parsed))
                   {:ok? false :code :yang.html.router/control-char-injection}
                   :else {:ok? true :signals (:value parsed)}))

               :else
               (let [parsed (parse-json (:text bres) limit)]
                 (cond
                   (not (and (:ok? parsed) (map? (:value parsed))))
                   {:ok? false :code (if (= :yang.html.router/payload-too-large (:code parsed))
                                       :yang.html.router/payload-too-large
                                       :yang.html.router/malformed-body)}

                   (value-contains-disallowed-control? (:value parsed))
                   {:ok? false :code :yang.html.router/control-char-injection}

                   :else {:ok? true :signals (:value parsed)}))))))))
     {:ok? false :code :yang.html.router/malformed-request})))


(defn decode-signals
  "Pure Datastar signals projection per `yang.html.md` §3.2: returns decoded
   signals map or `{}` on missing/malformed inputs. Never throws."
  ([http-req] (decode-signals http-req default-max-body-bytes))
  ([http-req max-body-bytes]
   (let [res (decode-signals-strict http-req max-body-bytes)]
     (if (:ok? res) (:signals res) {}))))


;; =============================================================================
;; Compatible `:dao.star/*` Fact Constructors, Index Folding & Path Classifier
;; =============================================================================

(defn root-fact
  "Canonical Mode 1 root fact compatible with `dao.star.facts/root`."
  [lineage]
  {:dao.star/lineage lineage :dao.star/occurrence lineage})


(defn consumption-fact
  "Canonical Mode 1 consumption fact compatible with `dao.star.facts/consumption`."
  [lineage successor predecessor]
  {:dao.star/lineage lineage
   :dao.star/occurrence successor
   :dao.star/predecessor predecessor})


(defn ended-fact
  "Canonical Mode 1 ended fact compatible with `dao.star.facts/ended`."
  [lineage reason]
  {:dao.star/lineage lineage :dao.star/ended reason})


(defn export-fact
  "Canonical Mode 2 export fact compatible with `dao.star.facts/export`."
  [lineage occurrence address custody-occurrence modules]
  {:dao.star/lineage lineage
   :dao.star/occurrence occurrence
   :dao.star/export address
   :dao.star/custody-occurrence custody-occurrence
   :dao.star/modules modules})


(def empty-facts-index
  "Empty Mode 1 lineage/occurrence index matching `dao.star.facts/empty-index`."
  {:occurrence {}
   :current {}
   :ended #{}
   :leases {}})


(defn- non-empty-str?
  [x]
  (and (string? x) (not (empty? x))))


(defn fold-fact
  "Pure Mode 1 fold matching `dao.star.facts/index-step` verbatim (handles root,
   consumption, ended, Mode 2 export, and `:dao.lease/accepted` / `:dao.lease/lapsed`)."
  [index fact]
  (if-not (map? fact)
    index
    (let [ks (set (keys fact))
          lineage (:dao.star/lineage fact)
          occ (:dao.star/occurrence fact)
          pred (:dao.star/predecessor fact)
          ended-reason (:dao.star/ended fact)]
      (cond
        ;; Root fact: {:dao.star/lineage S :dao.star/occurrence S}
        (and (= ks #{:dao.star/lineage :dao.star/occurrence})
             (non-empty-str? lineage)
             (= lineage occ))
        (if (contains? (:current index) lineage)
          index
          (-> index
              (assoc-in [:current lineage] lineage)
              (assoc-in [:occurrence lineage] lineage)))

        ;; Consumption fact
        (and (= ks #{:dao.star/lineage :dao.star/occurrence :dao.star/predecessor})
             (non-empty-str? lineage)
             (non-empty-str? occ)
             (non-empty-str? pred)
             (not= occ pred))
        (if (and (= pred (get-in index [:current lineage]))
                 (not (contains? (:occurrence index) occ)))
          (-> index
              (assoc-in [:current lineage] occ)
              (assoc-in [:occurrence occ] lineage))
          index)

        ;; Mode 2 export fact (leaves occurrence/current index unchanged, matching dao.star.facts)
        (and (= ks #{:dao.star/lineage :dao.star/occurrence :dao.star/export
                     :dao.star/custody-occurrence :dao.star/modules})
             (non-empty-str? lineage)
             (non-empty-str? occ)
             (non-empty-str? (:dao.star/custody-occurrence fact)))
        index

        ;; Ended fact
        (and (= ks #{:dao.star/lineage :dao.star/ended})
             (non-empty-str? lineage)
             (keyword? ended-reason))
        (update index :ended conj lineage)

        ;; Lineage lease granted
        (and (= :dao.lease/accepted (:dao.lease/status fact))
             (map? (:dao.lease/subject fact))
             (non-empty-str? (get-in fact [:dao.lease/subject :dao.star/lineage]))
             (some? (:dao.lease/lease fact)))
        (assoc-in index [:leases (:dao.lease/lease fact)]
                  (get-in fact [:dao.lease/subject :dao.star/lineage]))

        ;; Lineage lease lapsed
        (= :dao.lease/lapsed (:dao.lease/status fact))
        (if-let [s (get-in index [:leases (:dao.lease/lease fact)])]
          (update index :ended conj s)
          index)

        :else index))))


(defn fold-facts
  "Rebuild the complete-history occurrence/lineage index from a sequence of facts."
  [facts]
  (reduce fold-fact empty-facts-index facts))


(defn resolve-token
  "Resolve `token` against `index` (matching `dao.star.facts/resolve-token`)."
  [index token]
  (if-let [s (get-in index [:occurrence token])]
    (cond
      (contains? (:ended index) s) {:kind :ended :lineage s}
      (= token (get-in index [:current s])) {:kind :current :lineage s}
      :else {:kind :consumed :lineage s})
    {:kind :unknown}))


(defn classify-path
  "Classify an HTTP path under a Mode 1 complete-history facts index per `yang.html.md` §4.2:
   - `/` (or `mount-path`) -> `{:kind :begin}`
   - `/s/<tok>` live -> `{:kind :subscribe :lineage S :token tok}`
   - `/s/<tok>` ended/unknown -> `{:kind :stale-subscribe :token tok}`
   - `/k/<tok>` current -> `{:kind :input :lineage S :token tok}`
   - `/k/<tok>` consumed -> `{:kind :stale :lineage S :token tok}`
   - `/k/<tok>` ended/unknown -> `{:kind :begin :token tok}`
   - anything else -> `{:kind :unrouted}`."
  ([index path] (classify-path index path "/"))
  ([index path mount-path]
   (cond
     (not (string? path)) {:kind :unrouted}
     (= mount-path path) {:kind :begin}
     :else
     (if-let [[_ head raw-tok] (re-matches #"/(s|k)/([^/]+)" path)]
       (let [token (html/percent-decode raw-tok)]
         (if (or (nil? token) (str/blank? token) (contains-ascii-control? token))
           {:kind :malformed}
           (let [tok (resolve-token index token)]
             (case head
               "s" (if (contains? #{:ended :unknown} (:kind tok))
                     {:kind :stale-subscribe :token token}
                     {:kind :subscribe :lineage (:lineage tok) :token token})
               "k" (case (:kind tok)
                     :current {:kind :input :lineage (:lineage tok) :token token}
                     :consumed {:kind :stale :lineage (:lineage tok) :token token}
                     {:kind :begin :token token})))))
       {:kind :unrouted}))))


(defn route-ingress
  "Pure Mode 1 complete-history ingress router step:
   1. Folds drained `session-facts` and `lease-facts` into `:facts-index` BEFORE
      classifying `http-events` (guaranteeing just-published tokens are never
      misclassified as unknown).
   2. Classifies each `:http/request` in ingress order via `classify-path`,
      returning route commands (`:kind` in #{:begin :subscribe :stale-subscribe
      :input :stale :unrouted :malformed}) and forwarding terminal events
      (`:http/ended` / `:http/closed`) only for exchanges recorded in `:routes`."
  [router-state session-facts lease-facts http-events]
  (let [mount-path (or (:mount-path router-state) "/")
        idx1 (reduce fold-fact (or (:facts-index router-state) empty-facts-index) session-facts)
        idx2 (reduce fold-fact idx1 lease-facts)
        init-routes (or (:routes router-state) {})]
    (reduce
      (fn [acc ev]
        (if-not (map? ev)
          acc
          (let [x (:http/exchange ev)]
            (case (:http/event ev)
              :http/request
              (let [raw-path (or (:http/path ev) (:path ev))
                    [path _] (split-path-and-query raw-path (:http/query ev) false)
                    c (classify-path idx2 path mount-path)]
                (update acc :commands conj
                        (assoc c :exchange x :event ev)))

              (:http/ended :http/closed)
              (if-let [target (get-in acc [:router :routes x])]
                (-> acc
                    (update-in [:router :routes] dissoc x)
                    (update :commands conj {:kind :terminal
                                            :target target
                                            :exchange x
                                            :event ev}))
                acc)

              acc))))
      {:router (assoc router-state :facts-index idx2 :routes init-routes)
       :commands []}
      http-events)))


(defn apply-router-forward-outcome
  "Router failed-forward loss (`yang.html.md` §4.3): record a route for
   `exchange -> target` ONLY when forwarding returned `:dao.stream/ok`. A
   non-ok forward is silent loss and records no route so the exchange lapses
   by silence."
  [router-state exchange target append-outcome]
  (if (= :dao.stream/ok (:dao.stream/outcome append-outcome))
    (assoc-in router-state [:routes exchange] target)
    (update router-state :routes dissoc exchange)))


;; =============================================================================
;; Rendered HTML & Tree Target Extraction (Strict Rendered-Binding Permissions)
;; =============================================================================

(defn- scan-html-opening-tags
  "Pure, deterministic scanner extracting opening HTML tag names and unescaped
   attribute maps (including boolean attributes) from `html-str` produced by
   `yang.html/render`. Skips `<style>...</style>` content and closing tags."
  [html-str]
  (if-not (string? html-str)
    []
    (let [n (count html-str)]
      (loop [i 0
             out []]
        (let [lt (str/index-of html-str "<" i)]
          (if (nil? lt)
            out
            (let [next-i (inc lt)]
              (if (>= next-i n)
                out
                (let [c (nth html-str next-i)]
                  (cond
                    (or (= c \/) (= c \!))
                    (let [gt (str/index-of html-str ">" next-i)]
                      (if gt (recur (inc gt) out) out))

                    :else
                    (let [gt (str/index-of html-str ">" next-i)]
                      (if (nil? gt)
                        out
                        (let [inner (subs html-str next-i gt)
                              sp (first (keep-indexed
                                          (fn [k ch] (when (or (= ch \space) (= ch \tab) (= ch \newline)) k))
                                          inner))
                              tag-name (str/lower-case (if sp (subs inner 0 sp) inner))
                              attr-str (if sp (subs inner (inc sp)) "")
                              quoted-attrs (reduce
                                             (fn [m [_ k v]]
                                               (assoc m k (unescape-html v)))
                                             {}
                                             (re-seq #"([a-zA-Z0-9:-]+)=\"([^\"]*)\"" attr-str))
                              stripped (str/replace attr-str #"[a-zA-Z0-9:-]+=\"[^\"]*\"" " ")
                              attrs (reduce
                                      (fn [m [_ k]]
                                        (if (contains? m k) m (assoc m k true)))
                                      quoted-attrs
                                      (re-seq #"(?:^|\s)([a-zA-Z][a-zA-Z0-9:-]*)(?=\s|/|$)" stripped))]
                          (if (= "style" tag-name)
                            (let [close-style (str/index-of html-str "</style>" (inc gt))]
                              (if close-style
                                (recur (+ close-style 8) out)
                                out))
                            (recur (inc gt) (conj out {:tag tag-name :attrs attrs}))))))))))))))))


(defn- parse-space-keywords
  [s]
  (if (and (string? s) (not (str/blank? s)))
    (into #{} (map keyword) (remove str/blank? (str/split (str/trim s) #"\s+")))
    #{}))


(defn- click-binding-present?
  "True ONLY when the rendered element has an actual click/activation binding
   emitted by `yang.html` — explicitly EXCLUDING text editors whose
   `data-dao-action` is metadata without `data-on:click`."
  [tag attrs]
  (let [ime? (= "true" (get attrs "data-dao-ime"))
        checkbox? (and (= "input" tag) (= "checkbox" (get attrs "type")))]
    (and (contains? attrs "data-dao-action")
         (not ime?)
         (or (contains? attrs "data-on:click")
             (and checkbox? (contains? attrs "data-on:change"))
             (contains? attrs "data-dao-a11y-actions")))))


(defn- extract-html-targets
  "Extract the exact set of interactive action targets, observation bindings,
   mounted scroll/text keys, and rendered DOM node metadata emitted by
   `yang.html/render`. Permissions derive STRICTLY from rendered event bindings."
  [html-str]
  (let [tags (scan-html-opening-tags html-str)]
    (reduce
      (fn [acc {:keys [tag attrs]}]
        (let [node-id (when-let [enc (get attrs "data-dao-node")]
                        (html/decode-target-id enc))
              gui-id (when-let [enc (get attrs "data-dao-gui-id")]
                       (html/decode-target-id enc))
              action-id (when-let [enc (get attrs "data-dao-action-id")]
                          (html/decode-target-id enc))
              val-sig (get attrs "data-dao-value-signal")
              ime? (= "true" (get attrs "data-dao-ime"))
              can-scroll (parse-space-keywords (get attrs "data-dao-can-scroll"))
              scroll-axis (when-let [ax (get attrs "data-dao-scroll-axis")]
                            (keyword ax))
              ev-intercept (parse-space-keywords (get attrs "data-dao-event-intercept"))
              ptr-intercepted? (= "true" (get attrs "data-dao-pointer-intercepted"))
              virtual? (= "true" (get attrs "data-dao-virtual"))
              scroll-container? (or (some? scroll-axis) virtual? (contains? attrs "data-dao-obs-scroll"))
              has-click-binding? (click-binding-present? tag attrs)
              action-decoded (when has-click-binding?
                               (html/decode-action-url (get attrs "data-dao-action")))
              obs-decoded (keep (fn [[k v]]
                                  (when (and (string? v) (str/starts-with? k "data-dao-obs-"))
                                    (html/decode-action-url v)))
                                attrs)
              acc1 (if (html/valid-target-id? node-id)
                     (cond-> (update-in acc [:rendered-nodes node-id]
                                        (fn [prev]
                                          (cond-> (merge {:node-id node-id :tag tag} prev)
                                            (some? gui-id) (assoc :gui/id gui-id)
                                            (some? action-id) (assoc :action/id action-id)
                                            (some? val-sig) (assoc :value-signal val-sig)
                                            ime? (assoc :ime? true)
                                            (seq can-scroll) (assoc :scroll/can-scroll can-scroll)
                                            (some? scroll-axis) (assoc :scroll/axis scroll-axis)
                                            (seq ev-intercept) (assoc :event/intercept ev-intercept)
                                            ptr-intercepted? (assoc :pointer-intercepted? true))))
                       scroll-container?
                       (update :active-scroll-keys
                               (fn [ks]
                                 (cond-> (conj ks node-id)
                                   (some? gui-id) (conj gui-id))))
                       ime?
                       (update :active-text-nodes conj node-id))
                     acc)
              acc2 (if (and action-decoded (html/valid-target-id? (:node-id action-decoded)))
                     (let [tid (:node-id action-decoded)]
                       (-> acc1
                           (update :action-targets conj tid)
                           (update-in [:targets tid]
                                      (fn [prev]
                                        (cond-> (merge {:node-id tid :tag tag :obs #{}} prev)
                                          (some? gui-id) (assoc :gui/id gui-id)
                                          (some? action-id) (assoc :action/id action-id)
                                          (some? val-sig) (assoc :value-signal val-sig)
                                          (seq can-scroll) (assoc :scroll/can-scroll can-scroll)
                                          (some? scroll-axis) (assoc :scroll/axis scroll-axis)
                                          true (update :obs into #{"click" "activate"}))))))
                     acc1)]
          (reduce
            (fn [a {:keys [node-id obs]}]
              (if (and (html/valid-target-id? node-id) (string? obs))
                (-> a
                    (update :obs-targets assoc [node-id obs] true)
                    (update-in [:targets node-id]
                               (fn [prev]
                                 (cond-> (merge {:node-id node-id :tag tag :obs #{}} prev)
                                   (some? gui-id) (assoc :gui/id gui-id)
                                   (some? action-id) (assoc :action/id action-id)
                                   (some? val-sig) (assoc :value-signal val-sig)
                                   ime? (assoc :ime? true)
                                   (seq can-scroll) (assoc :scroll/can-scroll can-scroll)
                                   (some? scroll-axis) (assoc :scroll/axis scroll-axis)
                                   true (update :obs conj obs)))))
                a))
            acc2
            obs-decoded)))
      {:targets {}
       :action-targets #{}
       :obs-targets {}
       :rendered-nodes {}
       :active-scroll-keys #{}
       :active-text-nodes #{}}
      tags)))


(defn- normalize-hiccup-node
  [node]
  (let [tag (first node)
        has-attrs? (and (> (count node) 1) (map? (second node)))
        attrs (if has-attrs? (second node) {})
        children (if has-attrs? (subvec node 2) (subvec node 1))]
    [tag attrs children]))


(defn- expand-can-scroll
  "Expand declarative `:scroll/can-scroll` metadata into directional keywords
   `#{:up :down :left :right}` matching `dao.gui.event.pointer/scroll-target`."
  [can-scroll axis]
  (let [base (if (set? can-scroll) can-scroll #{})]
    (cond-> base
      (contains? base :x) (into [:left :right])
      (contains? base :y) (into [:up :down])
      (and (empty? base) (= :y axis)) (into [:up :down])
      (and (empty? base) (= :x axis)) (into [:left :right])
      (and (empty? base) (contains? #{:both :free} axis)) (into [:up :down :left :right]))))


(defn- trap-id-for-attrs
  "Exact mirror of `yang.html`'s structural trap ID resolution."
  [attrs path]
  (let [scope (:focus/scope attrs)
        nid (:node-id attrs)]
    (cond
      (html/valid-target-id? scope) scope
      (html/valid-target-id? nid) nid
      :else [:trap path])))


(defn- walk-tree-metadata
  "Walk the semantic `dao.gui` tree to collect declared `:node-id`s, ancestor
   interaction paths, `:gui/id` / `:action/id` mappings, `:scroll/can-scroll`,
   enclosing structural trap IDs, and inherited `:event/intercept` policies."
  [node ancestor-path tree-path trap-ids wheel-intercepted? acc]
  (cond
    (nil? node) acc

    (seq? node)
    (first
      (reduce (fn [[a idx] ch]
                [(walk-tree-metadata ch ancestor-path (conj tree-path idx)
                                     trap-ids wheel-intercepted? a)
                 (inc idx)])
              [acc 0]
              node))

    (and (vector? node) (seq node) (keyword? (first node)))
    (let [[tag attrs children] (normalize-hiccup-node node)
          nid (:node-id attrs)
          valid-nid? (html/valid-target-id? nid)
          next-path (if valid-nid? (conj ancestor-path nid) ancestor-path)
          this-trap-id (when (and (true? (:focus/trap? attrs))
                                  (not= false (:visible? attrs))
                                  (not= false (:managed? attrs)))
                         (trap-id-for-attrs attrs tree-path))
          next-trap-ids (if (some? this-trap-id) (conj trap-ids this-trap-id) trap-ids)
          intercept (if (set? (:event/intercept attrs)) (:event/intercept attrs) nil)
          self-intercepts-wheel? (boolean (and intercept
                                               (or (contains? intercept :wheel)
                                                   (contains? intercept :all))))
          next-wheel-intercepted? (or wheel-intercepted? self-intercepts-wheel?)
          can-scroll (when (or (contains? attrs :scroll/can-scroll)
                               (= :gui/scroll tag)
                               (and (contains? #{:gui/list :gui/table} tag)
                                    (contains? attrs :item-count)))
                       (expand-can-scroll (:scroll/can-scroll attrs)
                                          (or (:axis attrs) :y)))
          acc1 (if valid-nid?
                 (-> acc
                     (update :all-tree-targets conj nid)
                     (assoc-in [:tree-meta nid]
                               (cond-> {:node-id nid
                                        :tag tag
                                        :target-path next-path
                                        :trap-ids next-trap-ids
                                        :wheel-intercepted? wheel-intercepted?}
                                 (some? (:gui/id attrs)) (assoc :gui/id (:gui/id attrs))
                                 (some? (:action/id attrs)) (assoc :action/id (:action/id attrs))
                                 (seq intercept) (assoc :event/intercept intercept)
                                 (seq can-scroll) (assoc :scroll/can-scroll can-scroll))))
                 acc)]
      (first
        (reduce (fn [[a idx] ch]
                  [(walk-tree-metadata ch next-path (conj tree-path idx)
                                       next-trap-ids next-wheel-intercepted? a)
                   (inc idx)])
                [acc1 0]
                children)))

    :else acc))


;; =============================================================================
;; Bounded Terminal-Local Ephemeral State (OD-3A, True FIFO Release, Unmount Prune)
;; =============================================================================

(defn- bounded-assoc
  "Insert `k -> v` into bounded map `m` tracked by FIFO key vector `order`,
   evicting oldest entries past `max-entries`. Copies remaining keys into a
   fresh vector on eviction so evicted entries are NEVER retained in a backing
   JVM `SubVector`."
  [m order k v max-entries]
  (let [cap (max 1 (if (and (integer? max-entries) (pos? max-entries))
                     max-entries
                     default-max-ephemeral-entries))
        m1 (assoc m k v)
        order1 (if (contains? m k) (vec order) (conj (vec order) k))]
    (if (> (count order1) cap)
      (let [drop-n (- (count order1) cap)
            evict-ks (take drop-n order1)
            retained (into [] (drop drop-n) order1)]
        [(apply dissoc m1 evict-ks) retained])
      [m1 order1])))


(defn- prune-bounded-map
  "Remove all keys from bounded map `m` + FIFO `order` not present in `keep-set`."
  [m order keep-set]
  (let [kept-order (into [] (filter #(contains? keep-set %)) order)
        kept-map (select-keys m kept-order)]
    [kept-map kept-order]))


(defn- update-ephemeral-scroll
  [session scroll-key scroll-entry]
  (let [eph (:ephemeral session)
        [m' ord'] (bounded-assoc (:scroll eph)
                                 (:scroll-order eph)
                                 scroll-key
                                 scroll-entry
                                 (:max-ephemeral-entries session))]
    (-> session
        (assoc-in [:ephemeral :scroll] m')
        (assoc-in [:ephemeral :scroll-order] ord'))))


(defn- update-ephemeral-pending-text
  [session node-id text]
  (let [eph (:ephemeral session)
        bounded-text (truncate-scalars text (:max-preedit-chars session))
        [m' ord'] (bounded-assoc (:pending-text eph)
                                 (:pending-text-order eph)
                                 node-id
                                 bounded-text
                                 (:max-ephemeral-entries session))]
    (-> session
        (assoc-in [:ephemeral :pending-text] m')
        (assoc-in [:ephemeral :pending-text-order] ord'))))


(defn- update-ephemeral-last-commit
  [session node-id commit-rec]
  (let [eph (:ephemeral session)
        [m' ord'] (bounded-assoc (:last-commit eph)
                                 (:last-commit-order eph)
                                 node-id
                                 commit-rec
                                 (:max-ephemeral-entries session))]
    (-> session
        (assoc-in [:ephemeral :last-commit] m')
        (assoc-in [:ephemeral :last-commit-order] ord'))))


(defn- ephemeral-gui-state-defaults
  "Project bounded terminal-local ephemeral scroll offsets/anchors and IME
   preedit into fallback `:gui/state` defaults so `yang.html/render` computes
   scroll corrections and preedit attributes without overriding canonical state."
  [session]
  (let [eph (:ephemeral session)
        from-scroll (reduce (fn [acc [k {:keys [offset viewport-offset scroll-anchor]}]]
                              (assoc acc k (cond-> {}
                                             (some? offset) (assoc :scroll-offset offset)
                                             (some? viewport-offset) (assoc :viewport-offset viewport-offset)
                                             (some? scroll-anchor) (assoc :scroll-anchor scroll-anchor))))
                            {}
                            (:scroll eph))
        ime (:ime eph)
        ime-key (when (and (map? ime) (:composing? ime))
                  (or (:gui/id ime) (:node-id ime)))]
    (if (some? ime-key)
      (update from-scroll ime-key assoc :preedit {:text (or (:text ime) "")
                                                  :selection (:selection ime)})
      from-scroll)))


(defn- merge-gui-state
  "Merge canonical snapshot `:dao.gui/state` ON TOP OF bounded ephemeral
   defaults so application authority always wins over terminal-local state."
  [ephemeral-defaults canonical-state]
  (merge-with (fn [eph canon]
                (if (and (map? eph) (map? canon))
                  (merge eph canon)
                  canon))
              (or ephemeral-defaults {})
              (or canonical-state {})))


;; =============================================================================
;; Canonical `dao.lease` Holder Construction & Helpers
;; =============================================================================

(def ^:private default-renewal-interval {:ms 10000})


(defn- default-lease-resolver
  "Default pure attribution resolver: uses explicit `:dao.lease/author` or
   `:source` when supplied, otherwise defaults to the configured grantor id
   for trusted single-stream composition."
  [grantor]
  (fn [source fact]
    (or (when (map? fact) (:dao.lease/author fact))
        source
        grantor)))


(defn- make-canonical-holder
  [{:keys [self grantor resolver units renewal-interval subject proposal]}]
  (let [g (if (some? grantor) grantor :dao.star/grantor)
        s (if (some? self) self :yang.html/router)
        u (or units lease/default-units)
        ri (if (lease/duration? renewal-interval) renewal-interval default-renewal-interval)
        r (if (fn? resolver) resolver (default-lease-resolver g))]
    (lease/initial-holder (cond-> {:self s
                                   :grantor g
                                   :resolver r
                                   :units u
                                   :renewal-interval ri}
                            (some? subject) (assoc :subject subject)
                            (some? proposal) (assoc :proposal proposal)))))


(defn- normalize-tick-reading
  [x]
  (cond
    (and (map? x) (= :dao.lease/tick (:dao.lease/event x)))
    (:dao.lease/reading x)

    (lease/duration? x) x
    :else nil))


;; =============================================================================
;; Session Initialization, Rendering & Snapshot Application
;; =============================================================================

(defn init-session
  "Initialize an immutable `yang.html.router` session value.
   Options (all optional):
   - `:lineage` / `:dao.star/lineage`   string lineage id (default \"lineage-0\")
   - `:mount-path`                      HTML document root path (default \"/\")
   - `:title`                           HTML `<title>` text (default \"dao.star\")
   - `:adapter-script-url`              served CSP-strict adapter URL (default \"/assets/dao-html-adapter.js\")
   - `:datastar-script-url`             optional additional client script URL
   - `:max-body-bytes`                  max request body size in bytes (default 65536)
   - `:max-ephemeral-entries`           OD-3A cap for scroll/text maps (default 256)
   - `:max-preedit-chars`               OD-3A cap for provisional IME preedit length (default 4096)
   - `:csrf-token`                      optional expected CSRF header token
   - `:origin`                          optional allowed Origin header string (strictly required when set)
   - `:require-lease?`                  enforce canonical `dao.lease` authority (defaults TRUE whenever `:lease-config` or lease options are provided)
   - `:lease-config`                    canonical `dao.lease` config (`:self`, `:grantor`, `:resolver`, `:units`, `:renewal-interval`, `:heartbeat-interval`)
   - `:require-append-ack?`             if true, `apply-ui-snapshot` stages in `:unpublished` until `ack-fact-append` receives `:dao.stream/ok`
   - `:mounted-slots`                   slot mount set/map for `yang.html/render`
   - `:surface-contributors`            declarative surface contributors map
   - `:extent-indices`                  pre-built virtualized extent index map
   - `:viewport-size`                   `[width height]` viewport dimensions"
  ([] (init-session {}))
  ([opts]
   (let [o (if (map? opts) opts {})
         lineage (let [l (or (:lineage o) (:dao.star/lineage o))]
                   (if (non-empty-str? l) l "lineage-0"))
         lcfg (if (map? (:lease-config o)) (:lease-config o) {})
         lease-configured? (or (contains? o :lease-config)
                               (contains? o :holder)
                               (contains? o :grantor)
                               (contains? o :renewal-interval)
                               (contains? o :heartbeat-interval)
                               (true? (:require-lease? o)))
         require-lease? (if (contains? o :require-lease?)
                          (boolean (:require-lease? o))
                          lease-configured?)
         holder-cfg {:self (or (:self lcfg) (:holder o) :yang.html/router)
                     :grantor (or (:grantor lcfg) (:grantor o) :dao.star/grantor)
                     :resolver (or (:resolver lcfg) (:resolver o))
                     :units (or (:units lcfg) (:units o) lease/default-units)
                     :renewal-interval (or (:renewal-interval lcfg)
                                           (:renewal-interval o)
                                           default-renewal-interval)
                     :subject {:dao.star/lineage lineage}
                     :proposal (:proposal lcfg)}
         holder (make-canonical-holder holder-cfg)
         heartbeat-interval (or (:heartbeat-interval lcfg) (:heartbeat-interval o))
         adapter-url (if (and (string? (:adapter-script-url o))
                              (str/starts-with? (:adapter-script-url o) "/"))
                       (:adapter-script-url o)
                       default-adapter-script-url)]
     {:router/version 2
      :lineage lineage
      :mount-path (if (and (string? (:mount-path o)) (str/starts-with? (:mount-path o) "/"))
                    (:mount-path o)
                    "/")
      :title (if (string? (:title o)) (:title o) "dao.star")
      :adapter-script-url adapter-url
      :datastar-script-url (when (string? (:datastar-script-url o))
                             (:datastar-script-url o))
      :max-body-bytes (if (and (integer? (:max-body-bytes o)) (pos? (:max-body-bytes o)))
                        (:max-body-bytes o)
                        default-max-body-bytes)
      :max-ephemeral-entries (if (and (integer? (:max-ephemeral-entries o))
                                      (pos? (:max-ephemeral-entries o)))
                               (:max-ephemeral-entries o)
                               default-max-ephemeral-entries)
      :max-preedit-chars (if (and (integer? (:max-preedit-chars o))
                                  (pos? (:max-preedit-chars o)))
                           (:max-preedit-chars o)
                           default-max-preedit-chars)
      :csrf-token (when (non-empty-str? (:csrf-token o)) (:csrf-token o))
      :origin (when (non-empty-str? (:origin o)) (:origin o))
      :consume-observations (if (set? (:consume-observations o))
                              (into #{} (map #(if (keyword? %) (name %) (str %)))
                                    (:consume-observations o))
                              default-consume-observations)
      :occurrence-id nil
      :occurrence-history []
      :consumed-occurrences #{}
      :append-seq 0
      :unpublished nil
      :ended? false
      :ended-reason nil
      :facts []
      :facts-index empty-facts-index
      :lease {:require-lease? require-lease?
              :holder holder
              :holder-config holder-cfg
              :reading nil
              :heartbeat-interval (when (lease/duration? heartbeat-interval) heartbeat-interval)
              :lineage-activity? false
              :lapsed? false
              :gapped? false
              :retired? false}
      :tx nil
      :snapshot nil
      :render nil
      :html ""
      :css ""
      :signals {}
      :focus-model {:entries [] :traps [] :active-trap nil :active-focus-id nil}
      :focus-order []
      :focus-id nil
      :trap-restore-stack []
      :interactive-targets {}
      :action-targets #{}
      :obs-targets {}
      :rendered-nodes {}
      :active-scroll-keys #{}
      :active-text-nodes #{}
      :all-tree-targets #{}
      :tree-meta {}
      :valid-targets #{}
      :mounted-slots (or (:mounted-slots o) #{})
      :surface-contributors (if (map? (:surface-contributors o))
                              (:surface-contributors o)
                              {})
      :extent-indices (if (map? (:extent-indices o))
                        (:extent-indices o)
                        {})
      :viewport-size (if (and (vector? (:viewport-size o)) (= 2 (count (:viewport-size o))))
                       (:viewport-size o)
                       [800 600])
      :sse-exchanges {}
      :pending-exchange-grants {}
      :projection-revision 0
      :input-seq 0
      :runtime-seq 0
      :comp-seq 0
      :last-cancel-events []
      :ephemeral {:scroll {}
                  :scroll-order []
                  :ime nil
                  :hover nil
                  :pending-text {}
                  :pending-text-order []
                  :last-commit {}
                  :last-commit-order []
                  :closed-compositions {}
                  :closed-compositions-order []}
      :diagnostics []})))


(defn- extract-snapshot-fields
  [ui-snapshot session opts]
  (let [snap-map? (and (map? ui-snapshot) (contains? ui-snapshot :dao.gui/tree))
        tree (if snap-map? (:dao.gui/tree ui-snapshot) ui-snapshot)
        occ (or (:occurrence opts)
                (:dao.star/occurrence opts)
                (when snap-map? (:dao.star/occurrence ui-snapshot))
                (:occurrence-id session)
                (:lineage session))
        occ-str (cond
                  (string? occ) occ
                  (keyword? occ) (if-let [ns-p (namespace occ)]
                                   (str ns-p "/" (name occ))
                                   (name occ))
                  (some? occ) (str occ)
                  :else (:lineage session))
        lineage (or (when snap-map? (:dao.star/lineage ui-snapshot))
                    (:lineage opts)
                    (:lineage session))
        tx (when snap-map? (:dao.gui/tx ui-snapshot))
        canon-state (merge (when snap-map? (:dao.gui/state ui-snapshot))
                           (:dao.gui/state opts)
                           (:gui/state opts))
        explicit-focus-map (or (:focus opts)
                               (:dao.gui/focus opts)
                               (when snap-map? (:dao.gui/focus ui-snapshot)))
        has-explicit-focus? (or (contains? opts :focus-id)
                                (some? explicit-focus-map))
        explicit-focus-id (or (:focus-id opts)
                              (:focus-id explicit-focus-map)
                              (:node-id explicit-focus-map))]
    {:snapshot ui-snapshot
     :snapshot-map? snap-map?
     :tree tree
     :occurrence occ-str
     :lineage lineage
     :tx tx
     :canon-state canon-state
     :has-explicit-focus? has-explicit-focus?
     :explicit-focus-id explicit-focus-id
     :focus-scope (:scope explicit-focus-map)}))


(defn- build-render-ctx
  [session snap-fields focus-id opts]
  (let [eph-defaults (ephemeral-gui-state-defaults session)
        merged-state (merge-gui-state eph-defaults (:canon-state snap-fields))]
    (cond-> {:occurrence (:occurrence snap-fields)
             :gui/state merged-state
             :focus-id focus-id
             :mounted-slots (if (contains? opts :mounted-slots)
                              (:mounted-slots opts)
                              (:mounted-slots session))
             :surface-contributors (if (contains? opts :surface-contributors)
                                     (:surface-contributors opts)
                                     (:surface-contributors session))
             :extent-indices (if (contains? opts :extent-indices)
                               (:extent-indices opts)
                               (:extent-indices session))
             :viewport-size (if (contains? opts :viewport-size)
                              (:viewport-size opts)
                              (:viewport-size session))}
      (some? (:focus-scope snap-fields))
      (assoc :focus {:focus-id focus-id :scope (:focus-scope snap-fields)})

      (map? (:interaction-states opts))
      (assoc :interaction-states (:interaction-states opts))

      (map? (:signals opts))
      (assoc :signals (:signals opts)))))


(defn- finalize-signals
  "Ensure structured browser-edge signals (`daoFocusId`, `daoFocusOrder`,
   `daoActiveTrap`, and `daoScrollCorrections`) include explicit clears:
   - When modals close -> `daoActiveTrap: nil`.
   - When focus clears -> `daoFocusId: nil`.
   - When ALL virtual views unmount -> `daoScrollCorrections: nil`.
   - When ONE virtual view unmounts while another remains -> emit `{removed-key nil}`
     inside `daoScrollCorrections` so Datastar's merge-patch removes only the
     unmounted view's key."
  [prev-signals new-signals]
  (let [prev-corr-raw (when (map? prev-signals) (get prev-signals "daoScrollCorrections"))
        prev-corr-active (when (map? prev-corr-raw)
                           (into {} (remove (fn [[_ v]] (nil? v))) prev-corr-raw))
        new-corr (when (map? new-signals) (get new-signals "daoScrollCorrections"))
        had-active-corr? (and (map? prev-corr-active) (seq prev-corr-active))
        has-new-corr? (and (map? new-corr) (seq new-corr))
        base (merge {"daoFocusId" nil
                     "daoFocusOrder" []
                     "daoActiveTrap" nil}
                    new-signals)]
    (cond
      (and had-active-corr? (not has-new-corr?))
      (assoc base "daoScrollCorrections" nil)

      (and had-active-corr? has-new-corr?)
      (let [removed-keys (remove #(contains? new-corr %) (keys prev-corr-active))]
        (if (seq removed-keys)
          (assoc base "daoScrollCorrections"
                 (reduce (fn [m k] (assoc m k nil)) new-corr removed-keys))
          base))

      :else base)))


(defn- wrap-input
  [session payload]
  {:dao.star/lineage (:lineage session)
   :dao.star/occurrence (:occurrence-id session)
   :dao.star/input payload})


(defn- record-closed-composition
  [session comp-id status]
  (if (some? comp-id)
    (let [eph (:ephemeral session)
          [m' ord'] (bounded-assoc (:closed-compositions eph)
                                   (:closed-compositions-order eph)
                                   comp-id
                                   status
                                   (:max-ephemeral-entries session))]
      (-> session
          (assoc-in [:ephemeral :closed-compositions] m')
          (assoc-in [:ephemeral :closed-compositions-order] ord')))
    session))


(defn- cancel-ephemeral-ime
  "Cancel any active provisional IME preedit cleanly with zero synthesized
   `:text-commit` (`yang.html.md` §3.2) and mark its `compositionId` closed so
   late updates cannot resurrect it."
  [session reason]
  (if-let [ime (get-in session [:ephemeral :ime])]
    (let [next-seq (inc (:input-seq session))
          cid (:composition-id ime)
          cancel-ev (wrap-input session
                                (cond-> {:event/kind :ime-preedit
                                         :event/phase :cancel
                                         :node-id (:node-id ime)
                                         :focus-id (:focus-id ime)
                                         :text (or (:text ime) "")
                                         :reason reason
                                         :input-seq next-seq}
                                  (some? (:gui/id ime)) (assoc :gui/id (:gui/id ime))
                                  (some? cid) (assoc :composition-id cid)))]
      [(-> session
           (assoc :input-seq next-seq)
           (assoc-in [:ephemeral :ime] nil)
           (record-closed-composition cid :cancelled))
       [cancel-ev]])
    [session []]))


(defn- render-with-focus-resolution
  "Compile `snap-fields` through `yang.html/render`, resolving modal trap entry,
   modal trap dismissal + focus restoration (`restore-focus-target`), and active
   focus preservation across patches."
  [session snap-fields opts]
  (let [prev-trap (get-in session [:focus-model :active-trap])
        prev-trap-id (:id prev-trap)
        prev-focus-id (:focus-id session)
        prev-stack (vec (:trap-restore-stack session))
        candidate-focus (if (:has-explicit-focus? snap-fields)
                          (:explicit-focus-id snap-fields)
                          prev-focus-id)
        ctx1 (build-render-ctx session snap-fields candidate-focus opts)
        res1 (html/render (:snapshot snap-fields) ctx1)
        new-model (:focus-model res1)
        new-trap (:active-trap new-model)
        new-trap-id (:id new-trap)
        active-entries (html/scoped-focus-order new-model)
        eligible-ids (into #{} (map :node-id) active-entries)
        trap-dismissed? (and (some? prev-trap-id)
                             (not= new-trap-id prev-trap-id)
                             (or (nil? new-trap-id)
                                 (< (or (:depth new-trap) 0) (or (:depth prev-trap) 0))
                                 (boolean (some #(= new-trap-id (:trap-id %)) prev-stack))))
        [resolved-focus next-stack]
        (cond
          trap-dismissed?
          (let [popped-entry (peek prev-stack)
                remaining-stack (if (nil? new-trap-id)
                                  []
                                  (loop [st (if (seq prev-stack) (pop prev-stack) [])]
                                    (if (or (empty? st) (= new-trap-id (:trap-id (peek st))))
                                      st
                                      (recur (pop st)))))
                restore-candidate (or (:restore-id prev-trap)
                                      (:restore-id popped-entry)
                                      prev-focus-id)
                restored (if (and (:has-explicit-focus? snap-fields)
                                  (contains? eligible-ids (:explicit-focus-id snap-fields)))
                           (:explicit-focus-id snap-fields)
                           (html/restore-focus-target res1 restore-candidate))]
            [restored remaining-stack])

          (and (some? new-trap-id) (not= new-trap-id prev-trap-id))
          (let [restore-target (or (:restore-id new-trap) prev-focus-id)
                pushed-stack (conj prev-stack {:trap-id new-trap-id
                                               :restore-id restore-target})
                initial-in-trap (if (and (:has-explicit-focus? snap-fields)
                                         (contains? eligible-ids (:explicit-focus-id snap-fields)))
                                  (:explicit-focus-id snap-fields)
                                  (html/restore-focus-target res1 nil))]
            [initial-in-trap pushed-stack])

          :else
          (let [kept (when (and (some? candidate-focus)
                                (contains? eligible-ids candidate-focus))
                       candidate-focus)]
            [kept prev-stack]))
        final-res (if (= resolved-focus (:active-focus-id new-model))
                    res1
                    (html/render (:snapshot snap-fields)
                                 (build-render-ctx session snap-fields resolved-focus opts)))
        final-signals (finalize-signals (:signals session) (:signals final-res))
        html-targets (extract-html-targets (:html final-res))
        tree-info (walk-tree-metadata (:tree snap-fields) [] [] #{} false
                                      {:all-tree-targets #{} :tree-meta {}})
        final-focus-ids (into #{} (map :node-id) (html/scoped-focus-order (:focus-model final-res)))
        valid-targets (into (set (keys (:targets html-targets))) final-focus-ids)]
    {:render (assoc final-res :signals final-signals)
     :signals final-signals
     :focus-id resolved-focus
     :trap-restore-stack next-stack
     :html-targets html-targets
     :tree-info tree-info
     :valid-targets valid-targets}))


(defn render-snapshot
  "Purely (re-)render the current (or provided) UI snapshot in `session` via
   `yang.html/render`, updating `:render`, `:html`, `:css`, `:signals`,
   `:focus-model`, `:focus-order`, `:focus-id`, `:valid-targets`, and
   `:interactive-targets`.
   - Prunes unmounted terminal-local scroll/text ephemeral state.
   - Emits a canonical `:ime-preedit :cancel` event (stored in
     `:last-cancel-events`) whenever snapshot-driven focus loss or editor
     unmount terminates an active IME composition."
  ([session] (render-snapshot session nil {}))
  ([session snapshot-or-opts]
   (if (and (map? snapshot-or-opts)
            (not (contains? snapshot-or-opts :dao.gui/tree))
            (some #(contains? snapshot-or-opts %)
                  [:occurrence :dao.star/occurrence :mounted-slots
                   :surface-contributors :extent-indices :viewport-size
                   :focus :focus-id :gui/state :dao.gui/state
                   :interaction-states :signals]))
     (render-snapshot session (:snapshot session) snapshot-or-opts)
     (render-snapshot session snapshot-or-opts {})))
  ([session ui-snapshot opts]
   (let [target-snap (if (some? ui-snapshot) ui-snapshot (:snapshot session))]
     (if (nil? target-snap)
       session
       (let [snap-fields (extract-snapshot-fields target-snap session opts)
             {:keys [render signals focus-id trap-restore-stack
                     html-targets tree-info valid-targets]}
             (render-with-focus-resolution session snap-fields opts)
             active-scroll-keys (:active-scroll-keys html-targets)
             active-text-nodes (:active-text-nodes html-targets)
             ime (get-in session [:ephemeral :ime])
             ime-unmounted? (and (map? ime) (not (contains? active-text-nodes (:node-id ime))))
             ime-focus-lost? (and (map? ime) (not= focus-id (:focus-id ime)))
             cancel-reason (cond
                             ime-unmounted? :unmount
                             ime-focus-lost? :focus-lost
                             :else nil)
             ;; Cancel active IME cleanly with a canonical event before clearing
             session-for-cancel (assoc session :occurrence-id (:occurrence snap-fields))
             [s-after-ime cancel-evs] (if cancel-reason
                                        (cancel-ephemeral-ime session-for-cancel cancel-reason)
                                        [session []])
             ;; Prune unmounted scroll & text ephemeral maps
             eph (:ephemeral s-after-ime)
             [scroll' scroll-ord'] (prune-bounded-map (:scroll eph) (:scroll-order eph) active-scroll-keys)
             [ptext' ptext-ord'] (prune-bounded-map (:pending-text eph) (:pending-text-order eph) active-text-nodes)
             [lcom' lcom-ord'] (prune-bounded-map (:last-commit eph) (:last-commit-order eph) active-text-nodes)
             next-rev (inc (or (:projection-revision session) 0))
             signals-with-rev (assoc signals "daoProjectionRevision" next-rev)
             render-with-rev (assoc render :signals signals-with-rev)]
         (-> s-after-ime
             (assoc :snapshot target-snap
                    :occurrence-id (:occurrence snap-fields)
                    :projection-revision next-rev
                    :tx (or (:tx snap-fields) (:tx session))
                    :render render-with-rev
                    :html (:html render-with-rev)
                    :css (:css render-with-rev)
                    :signals signals-with-rev
                    :focus-model (:focus-model render)
                    :focus-order (:focus-order render)
                    :focus-id focus-id
                    :trap-restore-stack trap-restore-stack
                    :interactive-targets (:targets html-targets)
                    :action-targets (:action-targets html-targets)
                    :obs-targets (:obs-targets html-targets)
                    :rendered-nodes (:rendered-nodes html-targets)
                    :active-scroll-keys active-scroll-keys
                    :active-text-nodes active-text-nodes
                    :all-tree-targets (:all-tree-targets tree-info)
                    :tree-meta (:tree-meta tree-info)
                    :valid-targets valid-targets
                    :last-cancel-events cancel-evs
                    :mounted-slots (if (contains? opts :mounted-slots)
                                     (:mounted-slots opts)
                                     (:mounted-slots session))
                    :surface-contributors (if (contains? opts :surface-contributors)
                                            (:surface-contributors opts)
                                            (:surface-contributors session))
                    :extent-indices (if (contains? opts :extent-indices)
                                      (:extent-indices opts)
                                      (:extent-indices session))
                    :diagnostics (:diagnostics render))
             (assoc-in [:ephemeral :scroll] scroll')
             (assoc-in [:ephemeral :scroll-order] scroll-ord')
             (assoc-in [:ephemeral :pending-text] ptext')
             (assoc-in [:ephemeral :pending-text-order] ptext-ord')
             (assoc-in [:ephemeral :last-commit] lcom')
             (assoc-in [:ephemeral :last-commit-order] lcom-ord')))))))


;; =============================================================================
;; Datastar SSE Framing & CSP-Strict HTML5 Document Shell
;; =============================================================================

(defn- sanitize-sse-selector
  "Validate an optional SSE `data: selector` value. Rejects CR/LF/NUL/control
   chars to prevent SSE header/frame injection."
  [selector]
  (cond
    (nil? selector) {:ok? true :selector nil}
    (not (string? selector)) {:ok? false :code :yang.html.router/sse-header-injection}
    (str/blank? selector) {:ok? true :selector nil}
    (contains-ascii-control? selector)
    {:ok? false :code :yang.html.router/sse-header-injection}
    :else {:ok? true :selector selector}))


(defn render-sse-events
  "Render framed Datastar SSE patch events (`datastar-patch-elements` and
   `datastar-patch-signals`) from a `session` or `yang.html/render` result map.
   Delegates to `yang.html/format-sse-patch` & `yang.html/format-sse-signals`,
   preserving multiline framing and rejecting SSE CRLF header injection."
  ([session-or-render]
   (render-sse-events session-or-render {}))
  ([session-or-render opts]
   (let [o (if (map? opts) opts {})
         strict? (true? (:strict? o))
         sel-res (sanitize-sse-selector (:selector o))
         diags (if (:ok? sel-res)
                 []
                 [{:severity :warning
                   :code (:code sel-res)
                   :field :selector
                   :value (:selector o)}])
         html-str (or (:html session-or-render) "")
         raw-signals (or (:signals session-or-render) {})
         rev (:projection-revision session-or-render)
         signals (if (and (integer? rev)
                          (not (contains? raw-signals "daoProjectionRevision")))
                   (assoc raw-signals "daoProjectionRevision" rev)
                   raw-signals)
         patch-opts (cond-> {}
                      (and (:ok? sel-res) (some? (:selector sel-res)))
                      (assoc :selector (:selector sel-res))
                      (some? (:mode o))
                      (assoc :mode (:mode o)))
         elem-frame (html/format-sse-patch html-str patch-opts)
         sig-frame (when (and (map? signals) (seq signals))
                     (html/format-sse-signals signals))
         sse (str elem-frame sig-frame)]
     (if strict?
       {:ok? (:ok? sel-res) :sse sse :diagnostics diags}
       sse))))


(defn sse-chunk-effect
  "Pure `:http/chunk` effect for an open SSE exchange."
  [exchange sse-payload]
  {:http/exchange exchange
   :http/effect :http/chunk
   :http/body sse-payload})


(defn sse-comment-keepalive
  "Safe SSE keep-alive comment frame (strips/rejects CRLF injection)."
  ([] ":\n\n")
  ([comment-text]
   (if (and (string? comment-text) (not (contains-crlf-or-null? comment-text)))
     (str ": " comment-text "\n\n")
     ":\n\n")))


(defn render-html-document
  "Render a complete, CSP-strict (`script-src 'self'`, zero `unsafe-eval`) HTML5
   document shell embedding `#dao-root`, initial signals, `data-dao-sse` SSE
   subscription endpoint, optional `<meta name=\"dao-csrf\">`, our served
   external adapter module, and rendered `yang.html` content."
  ([session] (render-html-document session {}))
  ([session opts]
   (let [o (if (map? opts) opts {})
         title (if (string? (:title o)) (:title o) (:title session))
         raw-adapter (or (:adapter-script-url o) (:adapter-script-url session) default-adapter-script-url)
         adapter-res (html/sanitize-url raw-adapter :dao-adapter-script [:document :script])
         adapter-tag (if (:ok? adapter-res)
                       (str "<script type=\"module\" src=\""
                            (html/escape-html (:url adapter-res))
                            "\"></script>")
                       "")
         raw-extra (or (:datastar-script-url o) (:datastar-script-url session))
         extra-res (when (some? raw-extra)
                     (html/sanitize-url raw-extra :datastar-script [:document :script]))
         extra-tag (if (and extra-res (:ok? extra-res)
                            (not= (:url extra-res) (:url adapter-res)))
                     (str "<script type=\"module\" src=\""
                          (html/escape-html (:url extra-res))
                          "\"></script>")
                     "")
         occ (:occurrence-id session)
         signals-json (html/encode-json (or (:signals session) {}))
         sse-attr (when (non-empty-str? occ)
                    (str " data-dao-sse=\"/s/" (html/percent-encode occ) "\""))
         csrf-meta (when (non-empty-str? (:csrf-token session))
                     (str "<meta name=\"dao-csrf\" content=\""
                          (html/escape-html (:csrf-token session))
                          "\">"))
         inner-html (or (:html session) "")]
     (str "<!DOCTYPE html>"
          "<html lang=\"en\">"
          "<head>"
          "<meta charset=\"utf-8\">"
          "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
          "<title>" (html/escape-html (or title "dao.star")) "</title>"
          csrf-meta
          adapter-tag
          extra-tag
          "</head>"
          "<body>"
          "<div id=\"dao-root\""
          " data-signals=\"" (html/escape-html signals-json) "\""
          sse-attr
          ">"
          inner-html
          "</div>"
          "</body>"
          "</html>"))))


;; =============================================================================
;; Canonical `dao.lease` Authority, Ticks, Renewals, Heartbeats & Gap Recovery
;; =============================================================================

(defn- effective-reading
  [session opts]
  (or (normalize-tick-reading (:reading opts))
      (normalize-tick-reading (:tick opts))
      (get-in session [:lease :reading])))


(defn lease-holding?
  "True when `session` holds valid authority to consume inputs or project UI
   at the observed tick reading:
   - Always false when `:ended?` or `:lease :retired?` or `:lease :lapsed?`.
   - When `:lease :require-lease?` is true, delegates strictly to canonical
     `dao.lease/holding?` against the lineage holder and observed tick reading
     (failing closed on missing/invalid readings, ungranted leases, gapped
     cursors, or reached bounds)."
  ([session] (lease-holding? session nil))
  ([session reading]
   (let [{:keys [require-lease? holder lapsed? gapped? retired?]
          sess-reading :reading} (:lease session)
         r (or (normalize-tick-reading reading) sess-reading)]
     (and (not (:ended? session))
          (not retired?)
          (not lapsed?)
          (if require-lease?
            (boolean (and (not gapped?)
                          (some? r)
                          (lease/holding? holder r)))
            true)))))


(defn lease-past-bound?
  "True when a lease-enforced session has permanently left its lineage lease
   (lapsed, released, retired, or reached its canonical `dao.lease` bound)."
  ([session] (lease-past-bound? session nil))
  ([session reading]
   (let [{:keys [require-lease? holder lapsed? retired?]
          sess-reading :reading} (:lease session)
         r (or (normalize-tick-reading reading) sess-reading)]
     (boolean
       (or (:ended? session)
           retired?
           lapsed?
           (and require-lease?
                (or (:released? holder)
                    (:bound-reached? holder)
                    (and (some? r)
                         (some? (:grant holder))
                         (lease/at-bound? holder r)))))))))


(defn- exchange-holding?
  "Fail-closed exchange lease check: when leases are required, an exchange MUST
   hold an observed canonical `dao.lease` grant valid at `reading` (a missing
   holder NEVER passes as live)."
  [session ex-entry reading]
  (let [require-lease? (get-in session [:lease :require-lease?])
        holder (:holder ex-entry)]
    (cond
      (or (:lapsed? ex-entry) (:gapped? ex-entry)) false
      require-lease? (boolean (and (some? holder)
                                   (some? reading)
                                   (lease/holding? holder reading)))
      (nil? holder) true
      :else (boolean (and (some? reading) (lease/holding? holder reading))))))


(defn flush-staged-subscriptions
  "Project the current occurrence (`:http/head` + initial `:http/chunk`) to
   every staged SSE subscription whose lineage AND exchange lease holders are
   now holding. Returns `{:session s' :effects [...]}`."
  ([session] (flush-staged-subscriptions session {}))
  ([session opts]
   (let [o (if (map? opts) opts {})
         reading (effective-reading session o)]
     (if-not (and (lease-holding? session reading)
                  (some? (:occurrence-id session)))
       {:session session :effects []}
       (let [sse-payload (render-sse-events session o)
             open-ids (sort (map str (keys (:sse-exchanges session))))
             id-lookup (into {} (map (fn [k] [(str k) k])) (keys (:sse-exchanges session)))]
         (reduce
           (fn [acc sk]
             (let [ex-id (get id-lookup sk)
                   entry (get-in (:session acc) [:sse-exchanges ex-id])]
               (if (and (:staged? entry)
                        (not (:head-sent? entry))
                        (exchange-holding? (:session acc) entry reading))
                 (let [head-eff (html/sse-head-effect ex-id)
                       chunk-eff (sse-chunk-effect ex-id sse-payload)
                       next-entry (cond-> (assoc entry
                                                 :staged? false
                                                 :head-sent? true
                                                 :open? true
                                                 :last-occurrence (:occurrence-id (:session acc)))
                                    (some? reading) (assoc :last-write-reading reading))]
                   (-> acc
                       (assoc-in [:session :sse-exchanges ex-id] next-entry)
                       (update :effects into [head-eff chunk-eff])))
                 acc)))
           {:session session :effects []}
           open-ids))))))


(defn observe-tick
  "Pure tick transition over canonical `dao.lease` holders (lineage + every
   open SSE exchange):
   - Updates `:lease :reading` from drained `:dao.lease/tick` (or duration map).
   - Latches `:bound-reached?` when a holder hits its canonical duration/cap.
   - Flushes staged SSE subscriptions whose exchange lease grant is now held.
   - Emits canonical `(dao.lease/renewal lease-id)` for the lineage ONLY when
     active (at least one held non-staged SSE subscription OR an admitted/
     consumed input since the last renewal — never renewing an idle lineage!).
   - Emits SSE comment keep-alive `:http/chunk` effects for idle open exchanges
     when `:heartbeat-interval` is configured and reached.
   Returns `{:session s' :renewals [...] :heartbeats [...] :flush-effects [...] :effects [...]}`."
  [session tick-or-reading]
  (if-let [reading (normalize-tick-reading tick-or-reading)]
    (let [lease-st (:lease session)
          holder (:holder lease-st)
          units (:units holder)
          hb (:heartbeat-interval lease-st)
          lineage-at-bound? (and (some? (:grant holder)) (lease/at-bound? holder reading))
          holder' (if lineage-at-bound? (assoc holder :bound-reached? true) holder)
          s0 (-> session
                 (assoc-in [:lease :reading] reading)
                 (assoc-in [:lease :holder] holder'))
          {:keys [session effects]} (flush-staged-subscriptions s0 {:reading reading})
          s1 session
          flush-effects effects
          lineage-holding? (lease-holding? s1 reading)
          {:keys [exchanges ex-renewals heartbeats held-sub?]}
          (reduce
            (fn [acc [ex-id entry]]
              (let [eh (:holder entry)
                    e-at-bound? (and (some? eh) (some? (:grant eh)) (lease/at-bound? eh reading))
                    eh' (if e-at-bound? (assoc eh :bound-reached? true) eh)
                    entry1 (if eh' (assoc entry :holder eh') entry)
                    e-ok? (and lineage-holding?
                               (not (:staged? entry1))
                               (exchange-holding? s1 entry1 reading))
                    e-due? (and e-ok? (some? eh') (lease/due-to-renew? eh' reading))
                    last-w (:last-write-reading entry1)
                    hb-due? (and e-ok?
                                 (some? hb)
                                 (some? last-w)
                                 (not (neg? (lease/compare-durations
                                              units
                                              (lease/interval units reading last-w)
                                              hb))))
                    entry2 (if hb-due? (assoc entry1 :last-write-reading reading) entry1)]
                (-> acc
                    (assoc-in [:exchanges ex-id] entry2)
                    (cond-> e-ok? (assoc :held-sub? true))
                    (cond-> e-due?
                      (update :ex-renewals conj
                              (assoc (lease/renewal (get-in eh' [:grant :dao.lease/lease]))
                                     :http/exchange ex-id)))
                    (cond-> hb-due?
                      (update :heartbeats conj (sse-chunk-effect ex-id (sse-comment-keepalive)))))))
            {:exchanges {} :ex-renewals [] :heartbeats [] :held-sub? false}
            (:sse-exchanges s1))
          has-lineage-activity? (or held-sub? (true? (get-in s1 [:lease :lineage-activity?])))
          lineage-due? (and lineage-holding?
                            (:require-lease? lease-st)
                            (not (:gapped? lease-st))
                            has-lineage-activity?
                            (lease/due-to-renew? holder' reading))
          lineage-renewals (if lineage-due?
                             [(assoc (lease/renewal (get-in holder' [:grant :dao.lease/lease]))
                                     :dao.star/lineage (:lineage s1))]
                             [])
          s2 (cond-> (assoc s1 :sse-exchanges exchanges)
               lineage-due? (assoc-in [:lease :lineage-activity?] false))]
      {:session s2
       :renewals (into lineage-renewals ex-renewals)
       :heartbeats heartbeats
       :flush-effects flush-effects
       :effects (into flush-effects heartbeats)})
    {:session session :renewals [] :heartbeats [] :flush-effects [] :effects []}))


(defn apply-lease-event
  "Pure transition for canonical `dao.lease` lifecycle events (`yang.html.md` §4.3):
   - `{:dao.lease/status :dao.lease/accepted ...}`:
     - Matches exact `:dao.lease/subject` (`{:dao.star/lineage L}` for lineage
       grant, `{:http/exchange X}` for exchange grant), `:dao.lease/holder`,
       grantor attribution, and observed tick reading via `dao.lease/observe-grant`.
     - Unrelated lineage/holder grants NEVER grant this session authority!
     - Late renewals/grants after retirement are ignored and NEVER revive!
   - `{:dao.lease/status :dao.lease/lapsed :dao.lease/lease id :dao.lease/cause c}`:
     - Ends this session ONLY when `id` matches this session's active lineage
       lease ID! Unrelated lease lapses NEVER end this session.
     - Drops a matching open SSE exchange when `id` matches that exchange's lease ID.
   - `{:lease/op :retire}`:
     - Retires lineage, stops activity, drops open SSE exchanges."
  ([session event] (apply-lease-event session event {}))
  ([session event opts]
   (if-not (map? event)
     session
     (let [o (if (map? opts) opts {})
           lease-st (:lease session)
           retired? (:retired? lease-st)
           status (:dao.lease/status event)
           source (get o :source (:grantor (:holder lease-st)))
           reading (or (normalize-tick-reading (:reading o))
                       (normalize-tick-reading (:dao.lease/reading event))
                       (:reading lease-st))]
       (cond
         (= :retire (:lease/op event))
         (-> session
             (assoc :ended? true
                    :ended-reason :retired
                    :sse-exchanges {}
                    :pending-exchange-grants {})
             (assoc-in [:lease :retired?] true))

         (= :dao.lease/accepted status)
         (let [subj (:dao.lease/subject event)
               my-lineage-subj {:dao.star/lineage (:lineage session)}
               ex-id (when (map? subj) (:http/exchange subj))
               next-idx (fold-fact (:facts-index session) event)]
           (cond
             ;; Lineage grant targeted at THIS lineage
             (= my-lineage-subj subj)
             (if (or retired? (:ended? session))
               (-> session
                   (assoc :facts-index next-idx)
                   (update :diagnostics conj
                           {:severity :warning
                            :code :yang.html.router/late-renewal-ignored
                            :lease (:dao.lease/lease event)}))
               (let [new-holder (lease/observe-grant (:holder lease-st) source event reading)]
                 (-> session
                     (assoc :facts-index next-idx)
                     (assoc-in [:lease :holder] new-holder)
                     (cond-> (some? reading) (assoc-in [:lease :reading] reading)))))

             ;; Exchange grant targeted at an already-tracked SSE exchange
             (and (some? ex-id) (contains? (:sse-exchanges session) ex-id))
             (let [entry (get-in session [:sse-exchanges ex-id])
                   ex-holder (or (:holder entry)
                                 (make-canonical-holder
                                   (assoc (:holder-config lease-st)
                                          :subject {:http/exchange ex-id})))
                   new-ex-holder (lease/observe-grant ex-holder source event reading)]
               (-> session
                   (assoc-in [:sse-exchanges ex-id :holder] new-ex-holder)
                   (update :pending-exchange-grants dissoc ex-id)
                   (cond-> (some? reading) (assoc-in [:lease :reading] reading))))

             ;; Exchange grant arriving BEFORE handle-sse-connect: join by exchange ID!
             (and (some? ex-id) (not retired?) (not (:ended? session)))
             (let [existing-pending (get-in session [:pending-exchange-grants ex-id])
                   ex-holder (or existing-pending
                                 (make-canonical-holder
                                   (assoc (:holder-config lease-st)
                                          :subject {:http/exchange ex-id})))
                   new-ex-holder (lease/observe-grant ex-holder source event reading)]
               (if (some? (:grant new-ex-holder))
                 (-> session
                     (assoc :facts-index next-idx)
                     (assoc-in [:pending-exchange-grants ex-id] new-ex-holder)
                     (cond-> (some? reading) (assoc-in [:lease :reading] reading)))
                 (assoc session :facts-index next-idx)))

             ;; Unrelated lineage or exchange grant: update facts-index only, NEVER grant this session!
             :else
             (assoc session :facts-index next-idx)))

         (= :dao.lease/lapsed status)
         (let [lapsed-id (:dao.lease/lease event)
               my-lease-id (get-in lease-st [:holder :grant :dao.lease/lease])
               next-idx (fold-fact (:facts-index session) event)
               matching-ex (first (keep (fn [[ex-id entry]]
                                          (when (= lapsed-id (get-in entry [:holder :grant :dao.lease/lease]))
                                            ex-id))
                                        (:sse-exchanges session)))
               matching-pending (first (keep (fn [[ex-id holder]]
                                               (when (= lapsed-id (get-in holder [:grant :dao.lease/lease]))
                                                 ex-id))
                                             (:pending-exchange-grants session)))]
           (cond
             ;; Exact match on THIS session's active lineage lease
             (and (some? my-lease-id) (= lapsed-id my-lease-id))
             (-> session
                 (assoc :facts-index next-idx
                        :ended? true
                        :ended-reason (or (:dao.lease/cause event) :lapsed)
                        :sse-exchanges {}
                        :pending-exchange-grants {})
                 (assoc-in [:lease :lapsed?] true))

             ;; Exact match on one open SSE exchange lease
             (some? matching-ex)
             (-> session
                 (assoc :facts-index next-idx)
                 (update :sse-exchanges dissoc matching-ex)
                 (update :pending-exchange-grants dissoc matching-ex))

             ;; Exact match on a pending (pre-subscribe) exchange grant
             (some? matching-pending)
             (-> session
                 (assoc :facts-index next-idx)
                 (update :pending-exchange-grants dissoc matching-pending))

             ;; Unrelated lease lapse: fold into facts-index only, NEVER end this session!
             :else
             (assoc session :facts-index next-idx)))

         :else session)))))


(defn apply-renewal-outcome
  "Advance a holder's activity basis ONLY on `{:dao.stream/outcome :dao.stream/ok}`
   via canonical `dao.lease/observe-renewal`.
   `target` is `:lineage` or an open SSE exchange ID."
  ([session target outcome] (apply-renewal-outcome session target outcome nil))
  ([session target outcome reading]
   (let [r (or (normalize-tick-reading reading) (get-in session [:lease :reading]))]
     (cond
       (= :lineage target)
       (update-in session [:lease :holder] lease/observe-renewal r outcome)

       (contains? (:sse-exchanges session) target)
       (if (get-in session [:sse-exchanges target :holder])
         (update-in session [:sse-exchanges target :holder] lease/observe-renewal r outcome)
         session)

       :else session))))


(defn apply-egress-outcome
  "Egress-failure rule (`yang.html.md` §4.3): if appending a response or patch
   to egress fails (non-`:dao.stream/ok`) on an open exchange, drop that held
   exchange and stop renewing it so the client cleanly reconnects."
  [session exchange append-outcome]
  (if (= :dao.stream/ok (:dao.stream/outcome append-outcome))
    session
    (-> session
        (update :sse-exchanges dissoc exchange)
        (update :diagnostics conj {:severity :warning
                                   :code :yang.html.router/egress-append-failed
                                   :http/exchange exchange
                                   :outcome append-outcome}))))


(defn reconcile-ingress-gap
  "Two-way ingress `gap` reconciliation (`yang.html.md` §4.3) against the
   boundary's live open-exchange inventory:
   - `live-inventory`: set/seq of currently open exchange IDs from the boundary.
   - `leased-exchanges`: map of `{exchange-id lease-id}` currently leased.
   Returns `{:session s' :grants-to-issue [...] :lapses-to-record [...]}`:
   1. Grants fresh lease requests for every unleased open exchange in inventory.
   2. Records canonical `(dao.lease/lapsed lease-id :policy)` for every leased
      exchange absent from inventory and drops it from `:sse-exchanges`."
  [session live-inventory leased-exchanges]
  (let [inv-set (set live-inventory)
        leased-map (if (map? leased-exchanges) leased-exchanges {})
        unleased (filterv #(not (contains? leased-map %)) inv-set)
        missing (filterv (fn [[ex-id _]] (not (contains? inv-set ex-id))) leased-map)
        grants (mapv (fn [ex-id]
                       {:reconcile/op :grant
                        :dao.lease/subject {:http/exchange ex-id}
                        :http/exchange ex-id})
                     unleased)
        lapses (mapv (fn [[_ lease-id]]
                       (lease/lapsed lease-id :policy))
                     missing)
        s' (reduce (fn [s [ex-id _]]
                     (-> s
                         (update :sse-exchanges dissoc ex-id)
                         (update :pending-exchange-grants dissoc ex-id)))
                   session
                   missing)]
    {:session s'
     :grants-to-issue grants
     :lapses-to-record lapses}))


(defn end-session
  "Purely mark a lineage ended (e.g. `:halted`), appending the canonical
   `:dao.star/ended` fact, stopping the holder (returning optional `:release`),
   and dropping open SSE exchanges."
  ([session] (end-session session :halted))
  ([session reason]
   (let [r (if (keyword? reason) reason :halted)
         fact (ended-fact (:lineage session) r)
         holder (get-in session [:lease :holder])
         stop-res (when (some? (:grant holder))
                    (lease/stop holder))]
     (-> session
         (assoc :ended? true
                :ended-reason r
                :sse-exchanges {}
                :pending-exchange-grants {})
         (update :facts conj fact)
         (update :facts-index fold-fact fact)
         (cond-> stop-res
           (-> (assoc-in [:lease :holder] (:holder stop-res))
               (assoc-in [:lease :pending-release] (:release stop-res))))))))


(defn handle-stream-gap
  "Pure gap recovery (`yang.html.md` §4.3): on any observed gap on a stream the
   router/driver reads, forget all held SSE subscriptions and mark the lease
   gapped so renewals stop and clients cleanly reconnect."
  [session]
  (-> session
      (assoc :sse-exchanges {}
             :pending-exchange-grants {})
      (assoc-in [:lease :gapped?] true)
      (update :diagnostics conj {:severity :warning :code :yang.html.router/stream-gap})))


(defn mark-occurrence-consumed
  "Purely mark `occ` as consumed (serialized Mode 1 occurrence consumption)."
  [session occ]
  (if (non-empty-str? occ)
    (update session :consumed-occurrences conj occ)
    session))


;; =============================================================================
;; Two-Phase Fact-Fold Validated & Append-Acknowledged Snapshot Publication
;; =============================================================================

(defn- prepare-snapshot-transition
  "Validate candidate Mode 1 facts against `fold-fact` BEFORE rendering or
   publishing. Returns `{:ok? true :facts [...] :next-index idx ...}` or
   `{:ok? false :code ...}`."
  [session ui-snapshot opts]
  (let [prev-occ (:occurrence-id session)
        snap-fields (extract-snapshot-fields ui-snapshot session opts)
        new-occ (:occurrence snap-fields)
        new-lineage (:lineage snap-fields)]
    (cond
      (or (not (non-empty-str? new-occ))
          (not (non-empty-str? new-lineage))
          (contains-ascii-control? new-occ)
          (contains-ascii-control? new-lineage))
      {:ok? false :code :yang.html.router/invalid-occurrence}

      (contains? (get-in session [:facts-index :ended]) new-lineage)
      {:ok? false :code :yang.html.router/lineage-ended}

      :else
      (let [first-occ? (nil? prev-occ)
            advancing? (and (some? prev-occ) (not= prev-occ new-occ))
            facts-to-add (cond
                           first-occ?
                           (if (= new-lineage new-occ)
                             [(root-fact new-lineage)]
                             [(root-fact new-lineage)
                              (consumption-fact new-lineage new-occ new-lineage)])
                           advancing?
                           [(consumption-fact new-lineage new-occ prev-occ)]
                           :else [])
            base-idx (:facts-index session)
            next-idx (reduce fold-fact base-idx facts-to-add)
            fold-accepted? (if (or first-occ? advancing?)
                             (and (= new-occ (get-in next-idx [:current new-lineage]))
                                  (= new-lineage (get-in next-idx [:occurrence new-occ]))
                                  (not (contains? (:ended next-idx) new-lineage)))
                             (= prev-occ (get-in next-idx [:current new-lineage])))]
        (if-not fold-accepted?
          {:ok? false
           :code :yang.html.router/fact-fold-rejected
           :occurrence new-occ
           :predecessor prev-occ
           :lineage new-lineage}
          {:ok? true
           :snap-fields snap-fields
           :prev-occ prev-occ
           :new-occ new-occ
           :new-lineage new-lineage
           :first-occ? first-occ?
           :advancing? advancing?
           :facts facts-to-add
           :next-index next-idx})))))


(defn stage-ui-snapshot
  "Stage a new UI snapshot for fenced append-before-publish Mode 1 commitment.
   - Refuses to stage a second snapshot while an append is already outstanding
     (`:yang.html.router/append-already-pending`, never overwriting `:unpublished`).
   - Checks canonical lease authority and fact-fold admissibility BEFORE
     rendering or broadcasting anything.
   - Assigns an immutable `:append-id` (`[seq lineage occurrence]`) that the
     matching `ack-fact-append` acknowledgement MUST carry.
   Returns `{:ok? true :published? false :append-id ... :pending-facts [...] :session s'}`
   or `{:ok? false :published? false :session s' :diagnostics [...]}`."
  ([session ui-snapshot] (stage-ui-snapshot session ui-snapshot {}))
  ([session ui-snapshot opts]
   (let [o (if (map? opts) opts {})
         reading (effective-reading session o)]
     (cond
       ;; Refuse overwrite while an append is already outstanding!
       (some? (:unpublished session))
       (let [existing (:unpublished session)
             diag {:severity :error
                   :code :yang.html.router/append-already-pending
                   :pending-append-id (:append-id existing)
                   :pending-occurrence (:new-occ existing)}]
         {:ok? false
          :published? false
          :session (update session :diagnostics conj diag)
          :append-id (:append-id existing)
          :pending-facts (:facts existing)
          :sse-payload ""
          :effects []
          :diagnostics [diag]})

       (not (lease-holding? session reading))
       (let [diag {:severity :warning
                   :code (if (or (:ended? session) (get-in session [:lease :retired?]) (get-in session [:lease :lapsed?]))
                           :yang.html.router/lineage-ended
                           :yang.html.router/lease-not-granted)
                   :lineage (:lineage session)}]
         {:ok? false
          :published? false
          :session (update session :diagnostics conj diag)
          :append-id nil
          :pending-facts []
          :sse-payload ""
          :effects []
          :diagnostics [diag]})

       :else
       (let [prep (prepare-snapshot-transition session ui-snapshot o)]
         (if-not (:ok? prep)
           (let [diag {:severity :error
                       :code (:code prep)
                       :lineage (:lineage prep)
                       :occurrence (:occurrence prep)
                       :predecessor (:predecessor prep)}]
             {:ok? false
              :published? false
              :session (update session :diagnostics conj diag)
              :append-id nil
              :pending-facts []
              :sse-payload ""
              :effects []
              :diagnostics [diag]})
           (let [next-seq (inc (or (:append-seq session) 0))
                 append-id [next-seq (:new-lineage prep) (:new-occ prep)]
                 ;; Freeze lineage, occurrence & render options at staging time!
                 frozen-opts (-> (dissoc o :reading :tick :fact-append-outcome
                                         :occurrence :dao.star/occurrence :lineage)
                                 (assoc :occurrence (:new-occ prep)
                                        :lineage (:new-lineage prep)))
                 staged {:append-id append-id
                         :snapshot ui-snapshot
                         :frozen-opts frozen-opts
                         :prev-occ (:prev-occ prep)
                         :predecessor (:prev-occ prep)
                         :new-occ (:new-occ prep)
                         :new-lineage (:new-lineage prep)
                         :first-occ? (:first-occ? prep)
                         :advancing? (:advancing? prep)
                         :facts (:facts prep)}]
             {:ok? true
              :published? false
              :append-id append-id
              :session (assoc session
                              :append-seq next-seq
                              :unpublished staged)
              :pending-facts (:facts prep)
              :sse-payload ""
              :effects []
              :diagnostics []})))))))


(defn- ack-matches-staged?
  "True iff `append-outcome` explicitly carries the EXACT `:append-id` of the
   staged transition (and any optional `:dao.star/*` fields it carries match)."
  [staged append-outcome]
  (and (map? append-outcome)
       (contains? append-outcome :append-id)
       (= (:append-id staged) (:append-id append-outcome))
       (or (not (contains? append-outcome :dao.star/lineage))
           (= (:new-lineage staged) (:dao.star/lineage append-outcome)))
       (or (not (contains? append-outcome :dao.star/occurrence))
           (= (:new-occ staged) (:dao.star/occurrence append-outcome)))
       (or (not (contains? append-outcome :dao.star/predecessor))
           (= (:predecessor staged) (:dao.star/predecessor append-outcome)))))


(defn- ack-opts-conflict?
  "True if caller ack `opts` attempts to override frozen `:occurrence`,
   `:dao.star/occurrence`, or `:lineage` with a value differing from `staged`."
  [staged opts]
  (and (map? opts)
       (or (and (contains? opts :occurrence) (not= (:new-occ staged) (:occurrence opts)))
           (and (contains? opts :dao.star/occurrence) (not= (:new-occ staged) (:dao.star/occurrence opts)))
           (and (contains? opts :lineage) (not= (:new-lineage staged) (:lineage opts))))))


(defn ack-fact-append
  "Complete fenced append-before-publish after the session-facts medium answers
   an exact `:append-id`-identified `append-outcome`:
   1. Requires exact `:append-id` match (unqualified or mismatched acks are
      REJECTED without clearing `:unpublished`).
   2. Uses frozen `:lineage`, `:occurrence`, and `:frozen-opts` captured at
      staging — ack `opts` CANNOT override them (conflicting overrides are
      rejected!).
   3. Rechecks active `dao.lease` authority against the session's CURRENT
      observed tick reading (`(get-in session [:lease :reading])`, never a
      stale staging-time reading).
   4. Rechecks predecessor & fact-fold admissibility against the CURRENT
      `:facts-index` at ack time.
   5. ONLY when all gates pass AND `(= :dao.stream/ok (:dao.stream/outcome append-outcome))`
      commits `:facts`/`:facts-index`, renders with frozen staged inputs, and
      broadcasts `:http/chunk` to held non-staged exchanges."
  ([session append-outcome] (ack-fact-append session append-outcome {}))
  ([session append-outcome opts]
   (let [staged (:unpublished session)
         ack-opts (if (map? opts) opts {})
         ;; ALWAYS evaluate lease authority against the session's CURRENT observed tick reading!
         reading (get-in session [:lease :reading])]
     (cond
       (nil? staged)
       {:published? false
        :session session
        :sse-payload ""
        :effects []
        :inputs []
        :cancel-inputs []
        :render (:render session)
        :signals (:signals session)
        :diagnostics []}

       ;; Require exact :append-id match on every acknowledgement
       (not (ack-matches-staged? staged append-outcome))
       (let [unqualified? (and (map? append-outcome)
                               (not (contains? append-outcome :append-id)))
             code (if unqualified?
                    :yang.html.router/unqualified-fact-ack
                    :yang.html.router/mismatched-fact-ack)
             diag {:severity :error
                   :code code
                   :expected-append-id (:append-id staged)
                   :outcome append-outcome}]
         {:published? false
          :session (update session :diagnostics conj diag)
          :append-id (:append-id staged)
          :pending-facts (:facts staged)
          :sse-payload ""
          :effects []
          :inputs []
          :cancel-inputs []
          :render (:render session)
          :signals (:signals session)
          :diagnostics [diag]})

       ;; Refuse conflicting ack-time occurrence/lineage override attempts
       (ack-opts-conflict? staged ack-opts)
       (let [diag {:severity :error
                   :code :yang.html.router/mismatched-fact-ack
                   :expected-occurrence (:new-occ staged)
                   :expected-lineage (:new-lineage staged)
                   :opts (select-keys ack-opts [:occurrence :dao.star/occurrence :lineage])}]
         {:published? false
          :session (update session :diagnostics conj diag)
          :append-id (:append-id staged)
          :pending-facts (:facts staged)
          :sse-payload ""
          :effects []
          :inputs []
          :cancel-inputs []
          :render (:render session)
          :signals (:signals session)
          :diagnostics [diag]})

       (not= :dao.stream/ok (:dao.stream/outcome append-outcome))
       (let [diag {:severity :error
                   :code :yang.html.router/fact-append-failed
                   :append-id (:append-id staged)
                   :outcome append-outcome
                   :occurrence (:new-occ staged)}]
         {:published? false
          :session (update session :diagnostics conj diag)
          :append-id (:append-id staged)
          :pending-facts (:facts staged)
          :sse-payload ""
          :effects []
          :inputs []
          :cancel-inputs []
          :render (:render session)
          :signals (:signals session)
          :diagnostics [diag]})

       ;; Recheck lease authority against CURRENT session reading (reject after retirement/lapse/expiry!)
       (not (lease-holding? session reading))
       (let [diag {:severity :warning
                   :code (if (or (:ended? session) (get-in session [:lease :retired?]) (get-in session [:lease :lapsed?]))
                           :yang.html.router/lineage-ended
                           :yang.html.router/lease-not-granted)
                   :append-id (:append-id staged)
                   :lineage (:new-lineage staged)}]
         {:published? false
          :session (-> session
                       (dissoc :unpublished)
                       (update :diagnostics conj diag))
          :sse-payload ""
          :effects []
          :inputs []
          :cancel-inputs []
          :render (:render session)
          :signals (:signals session)
          :diagnostics [diag]})

       :else
       ;; Recheck predecessor & fact-fold admissibility against CURRENT `:facts-index`!
       (let [{:keys [snapshot frozen-opts prev-occ new-occ new-lineage first-occ? advancing? facts]} staged
             pred-matches? (= prev-occ (:occurrence-id session))
             recomputed-idx (reduce fold-fact (:facts-index session) facts)
             fold-ok? (and pred-matches?
                           (not (contains? (:ended recomputed-idx) new-lineage))
                           (if (or first-occ? advancing?)
                             (and (= new-occ (get-in recomputed-idx [:current new-lineage]))
                                  (= new-lineage (get-in recomputed-idx [:occurrence new-occ])))
                             (= prev-occ (get-in recomputed-idx [:current new-lineage]))))]
         (if-not fold-ok?
           (let [diag {:severity :error
                       :code :yang.html.router/fact-fold-rejected
                       :append-id (:append-id staged)
                       :occurrence new-occ
                       :predecessor prev-occ
                       :current-occurrence (:occurrence-id session)}]
             {:published? false
              :session (-> session
                           (dissoc :unpublished)
                           (update :diagnostics conj diag))
              :sse-payload ""
              :effects []
              :inputs []
              :cancel-inputs []
              :render (:render session)
              :signals (:signals session)
              :diagnostics [diag]})
           (let [session1 (cond-> (-> session
                                      (dissoc :unpublished)
                                      (assoc :lineage new-lineage
                                             :facts-index recomputed-idx))
                            advancing? (update :consumed-occurrences conj prev-occ)
                            (or first-occ? advancing?) (update :occurrence-history conj new-occ)
                            (seq facts) (update :facts into facts))
                 ;; Render STRICTLY with frozen-opts captured at staging (never caller ack opts!)
                 session2 (render-snapshot session1 snapshot frozen-opts)
                 cancel-evs (:last-cancel-events session2)
                 sse-res (render-sse-events session2 (assoc frozen-opts :strict? true))
                 sse-payload (:sse sse-res)
                 open-ids (sort (map str (keys (:sse-exchanges session2))))
                 id-lookup (into {} (map (fn [k] [(str k) k])) (keys (:sse-exchanges session2)))
                 live-open-ids (filterv (fn [sk]
                                          (let [ex-id (get id-lookup sk)
                                                entry (get-in session2 [:sse-exchanges ex-id])]
                                            (and (not (:staged? entry))
                                                 (exchange-holding? session2 entry reading))))
                                        open-ids)
                 effects (mapv (fn [sk]
                                 (sse-chunk-effect (get id-lookup sk) sse-payload))
                               live-open-ids)
                 session3 (reduce (fn [s sk]
                                    (let [ex-id (get id-lookup sk)]
                                      (cond-> (assoc-in s [:sse-exchanges ex-id :last-occurrence] new-occ)
                                        (some? reading)
                                        (assoc-in [:sse-exchanges ex-id :last-write-reading] reading))))
                                  session2
                                  live-open-ids)
                 all-diags (into (vec (:diagnostics session3)) (:diagnostics sse-res))]
             {:published? true
              :append-id (:append-id staged)
              :session (assoc session3 :diagnostics all-diags)
              :sse-payload sse-payload
              :effects effects
              :inputs cancel-evs
              :cancel-inputs cancel-evs
              :render (:render session3)
              :signals (:signals session3)
              :diagnostics all-diags})))))))


(defn apply-ui-snapshot
  "Authoritative Mode 1 UI snapshot application (NEVER fabricates `:dao.stream/ok`):
   1. Stages the transition via `stage-ui-snapshot` (refusing if an append is
      already pending, enforcing `lease-holding?` and `fold-fact` pre-validation).
   2. If `:fact-append-outcome` is supplied in `opts`, validates that qualified
      acknowledgement and commits via `ack-fact-append`.
   3. If `:fact-append-outcome` is NOT supplied, returns the staged pending
      result (`:published? false`, `:append-id ...`, `:pending-facts [...]`) so
      the caller appends `:pending-facts` to the session-facts medium and feeds
      the real outcome into `ack-fact-append`.

   For pure local non-authoritative previews/tests without a facts medium, use
   `preview-ui-snapshot` explicitly."
  ([session ui-snapshot] (apply-ui-snapshot session ui-snapshot {}))
  ([session ui-snapshot opts]
   (let [o (if (map? opts) opts {})
         staged-res (stage-ui-snapshot session ui-snapshot o)]
     (if-not (:ok? staged-res)
       (assoc staged-res
              :inputs []
              :cancel-inputs []
              :render (:render session)
              :signals (:signals session))
       (if (contains? o :fact-append-outcome)
         (ack-fact-append (:session staged-res) (:fact-append-outcome o) o)
         (assoc staged-res
                :inputs []
                :cancel-inputs []
                :render (:render session)
                :signals (:signals session)))))))


(defn preview-ui-snapshot
  "Pure local non-authoritative preview helper (explicitly separate from the
   authoritative `stage-ui-snapshot` / `apply-ui-snapshot` / `ack-fact-append`
   path): stages `ui-snapshot` and immediately commits using its exact staged
   `:append-id` for local rendering/unit-test fixtures."
  ([session ui-snapshot] (preview-ui-snapshot session ui-snapshot {}))
  ([session ui-snapshot opts]
   (let [o (if (map? opts) opts {})
         staged-res (stage-ui-snapshot session ui-snapshot o)]
     (if-not (:ok? staged-res)
       (assoc staged-res
              :inputs []
              :cancel-inputs []
              :render (:render session)
              :signals (:signals session))
       (ack-fact-append (:session staged-res)
                        {:dao.stream/outcome :dao.stream/ok
                         :append-id (:append-id staged-res)}
                        o)))))


;; =============================================================================
;; HTTP Response & Effect Builders
;; =============================================================================

(defn- http-response-bundle
  [exchange status headers body]
  (let [resp {:http/status status
              :http/headers headers
              :http/body body}
        effects (if (some? exchange)
                  (cond-> [{:http/exchange exchange
                            :http/effect :http/head
                            :http/status status
                            :http/headers headers}]
                    (and (string? body) (not (empty? body)))
                    (conj {:http/exchange exchange
                           :http/effect :http/chunk
                           :http/body body})
                    true
                    (conj {:http/exchange exchange
                           :http/effect :http/end}))
                  [])]
    {:response resp :effects effects}))


(defn- error-reply
  [session exchange status code detail]
  (let [diag (merge {:severity :error :code code :http/status status} detail)
        body (html/encode-json {:error (name code) :status status})
        headers {"content-type" "application/json; charset=utf-8"
                 "cache-control" "no-store"
                 "x-content-type-options" "nosniff"}
        {:keys [response effects]} (http-response-bundle exchange status headers body)]
    {:session (update session :diagnostics conj diag)
     :response response
     :effects effects
     :inputs []
     :input nil
     :diagnostics [diag]}))


(defn- stale-reprojection-reply
  "Mode 1 stale `/k/<occ>` reply: HTTP 409 Conflict carrying the framed SSE
   reprojection of the current occurrence directly on the input exchange
   (`text/event-stream` + `:http/head` + `:http/chunk` + `:http/end`), with
   zero `:dao.star/input`."
  [session exchange decoded-occ]
  (let [reproj (render-sse-events session)
        headers {"content-type" "text/event-stream"
                 "cache-control" "no-store"
                 "x-content-type-options" "nosniff"}
        {:keys [response effects]} (http-response-bundle exchange 409 headers reproj)
        diag {:severity :error
              :code :yang.html.router/stale-occurrence
              :http/status 409
              :occurrence decoded-occ
              :current-occurrence (:occurrence-id session)}]
    {:session (update session :diagnostics conj diag)
     :response response
     :effects effects
     :reprojection reproj
     :inputs []
     :input nil
     :diagnostics [diag]}))


;; =============================================================================
;; SSE Subscription Handler (`handle-sse-connect`)
;; =============================================================================

(defn- stale-subscribe-reply
  [session exchange reason]
  (let [recovery-html "<div id=\"dao-root\" data-dao-stale=\"true\"><a href=\"/\">Reload session</a></div>"
        sse-body (html/format-sse-patch recovery-html)
        headers {"content-type" "text/event-stream"
                 "cache-control" "no-cache"
                 "x-content-type-options" "nosniff"}
        {:keys [response effects]} (http-response-bundle exchange 200 headers sse-body)
        diag {:severity :warning
              :code :yang.html.router/stale-subscribe
              :reason reason}]
    {:session (update session :diagnostics conj diag)
     :response response
     :effects effects
     :sse-payload sse-body
     :stale-subscribe? true
     :inputs []
     :input nil
     :diagnostics [diag]}))


(defn handle-sse-connect
  "Handle `GET /s/<pct-occurrence>` SSE subscription connect:
   - Verifies that the decoded token resolves to THIS session's exact `:lineage`
     in complete-history `:facts-index` (foreign tokens return `stale-subscribe`).
   - Idempotent per exchange: rehandling an already-open exchange NEVER emits a
     second `:http/head` (emits `:http/chunk` only).
   - Live lineage token -> emits `:http/head` (`text/event-stream`) ONCE +
     initial `:http/chunk` with framed Datastar patch & signals, leaves exchange
     open (no `:http/end`).
   - Ended/retired/unknown/foreign token -> `stale-subscribe` (`text/event-stream`
     recovery event + `:http/end`, zero new lineage, zero lease renewal, zero
     `:dao.star/input`)."
  ([session http-req] (handle-sse-connect session http-req {}))
  ([session http-req opts]
   (if-let [req (normalize-request http-req)]
     (let [o (if (map? opts) opts {})
           exchange (:exchange req)
           path (:path req)
           headers (:headers req)
           reading (effective-reading session o)]
       (cond
         (not= :get (:method req))
         (error-reply session exchange 405 :yang.html.router/method-not-allowed
                      {:method (:method req)})

         (or (contains-ascii-control? (:raw-path req))
             (some (fn [[k v]] (or (contains-crlf-or-null? k) (contains-crlf-or-null? v))) headers))
         (error-reply session exchange 400 :yang.html.router/control-char-injection
                      {:path path})

         :else
         (let [[_ raw-tok] (re-matches #"/s/([^/]+)" (str path))
               decoded-tok (when raw-tok (html/percent-decode raw-tok))]
           (cond
             (or (nil? raw-tok) (nil? decoded-tok) (str/blank? decoded-tok)
                 (contains-ascii-control? decoded-tok))
             (error-reply session exchange 400 :yang.html.router/malformed-url
                          {:path path})

             (not (lease-holding? session reading))
             (stale-subscribe-reply session exchange :lineage-inactive)

             :else
             (let [c (classify-path (:facts-index session) (str "/s/" raw-tok) (:mount-path session))
                   belongs-to-this-lineage? (and (= :subscribe (:kind c))
                                                 (= (:lineage session) (:lineage c))
                                                 (some? (:occurrence-id session)))]
               (if-not belongs-to-this-lineage?
                 (stale-subscribe-reply session exchange
                                        (if (= :subscribe (:kind c))
                                          :foreign-lineage
                                          :unknown-occurrence))
                 (let [ex-id (or exchange [:sse (inc (count (:sse-exchanges session)))])
                       existing (get-in session [:sse-exchanges ex-id])
                       pending-holder (get-in session [:pending-exchange-grants ex-id])
                       require-lease? (get-in session [:lease :require-lease?])
                       ex-holder (or (:holder existing)
                                     pending-holder
                                     (when require-lease?
                                       (make-canonical-holder
                                         (assoc (get-in session [:lease :holder-config])
                                                :subject {:http/exchange ex-id}))))
                       ex-ready? (if require-lease?
                                   (and (some? ex-holder)
                                        (some? reading)
                                        (lease/holding? ex-holder reading))
                                   true)]
                   (if-not ex-ready?
                     ;; Leases required & exchange grant not yet observed -> stage until grant arrives!
                     (let [staged-entry (merge {:staged? true
                                                :head-sent? false
                                                :open? false
                                                :holder ex-holder}
                                               existing
                                               {:holder ex-holder
                                                :last-occurrence (:occurrence-id session)})
                           next-session (-> session
                                            (assoc-in [:sse-exchanges ex-id] staged-entry)
                                            (update :pending-exchange-grants dissoc ex-id))]
                       {:session next-session
                        :response nil
                        :effects []
                        :sse-payload ""
                        :exchange ex-id
                        :staged? true
                        :idempotent-reopen? (boolean (some? existing))
                        :inputs []
                        :input nil
                        :diagnostics []})
                     (let [sse-res (render-sse-events session (assoc o :strict? true))
                           sse-payload (:sse sse-res)
                           already-open? (true? (:head-sent? existing))
                           head-eff (html/sse-head-effect ex-id)
                           chunk-eff (sse-chunk-effect ex-id sse-payload)
                           effects (if already-open?
                                     [chunk-eff]
                                     [head-eff chunk-eff])
                           next-entry (cond-> (merge {:staged? false
                                                      :head-sent? true
                                                      :open? true}
                                                     existing
                                                     {:staged? false
                                                      :head-sent? true
                                                      :open? true
                                                      :last-occurrence (:occurrence-id session)})
                                        (some? ex-holder) (assoc :holder ex-holder)
                                        (some? reading) (assoc :last-write-reading reading))
                           next-session (-> session
                                            (assoc-in [:sse-exchanges ex-id] next-entry)
                                            (update :pending-exchange-grants dissoc ex-id))]
                       {:session next-session
                        :response {:http/status 200
                                   :http/headers (:http/headers head-eff)
                                   :http/body sse-payload}
                        :effects effects
                        :sse-payload sse-payload
                        :exchange ex-id
                        :staged? false
                        :idempotent-reopen? already-open?
                        :inputs []
                        :input nil
                        :diagnostics (:diagnostics sse-res)})))))))))
     (error-reply session nil 400 :yang.html.router/malformed-request {}))))


;; =============================================================================
;; Typed Observation Normalization -> Canonical `:dao.star/input`
;; =============================================================================

(defn- payload-get
  "Lookup key by string name or keyword in a decoded signals/payload map."
  [m k-str k-kw]
  (cond
    (not (map? m)) nil
    (contains? m k-str) (get m k-str)
    (contains? m k-kw) (get m k-kw)
    :else nil))


(defn- decode-optional-target
  [raw]
  (cond
    (nil? raw) nil
    (string? raw) (decode-target-id-strict raw)
    (html/valid-target-id? raw) raw
    :else nil))


(defn- parse-selection
  "Overflow-safe selection validation matching `dao.gui.event.text/valid-selection?`:
   checks bounds using subtraction (`<= 0 l (- n s)`) so `Long/MAX_VALUE` never
   throws `ArithmeticException`."
  [text raw-sel]
  (let [n (scalar-count text)]
    (if (map? raw-sel)
      (let [s (payload-get raw-sel "start" :start)
            l (payload-get raw-sel "length" :length)]
        (when (and (safe-int? s)
                   (safe-int? l)
                   (<= 0 s n)
                   (<= 0 l (- n s)))
          {:start s :length l}))
      {:start n :length 0})))


(defn- resolve-text-value
  "Extract text payload from explicit fields or Datastar's bound signal key."
  [signals target-meta]
  (let [sig-key (:value-signal target-meta)
        gui-id (:gui/id target-meta)
        gui-enc (when (some? gui-id) (html/encode-target-id gui-id))
        direct (or (payload-get signals "text" :text)
                   (payload-get signals "data" :data)
                   (payload-get signals "value" :value)
                   (payload-get signals "preedit" :preedit)
                   (when sig-key (get signals sig-key))
                   (when (and gui-id (nil? sig-key))
                     (get signals (safe-signal-key gui-id)))
                   (when gui-enc (get signals gui-enc)))]
    (cond
      (nil? direct) ""
      (string? direct) direct
      :else nil)))


(defn- wheel-directions
  "Exact mirror of `dao.gui.event.pointer/wheel-directions`."
  [dx dy]
  (cond-> #{}
    (neg? (double dx)) (conj :left)
    (pos? (double dx)) (conj :right)
    (neg? (double dy)) (conj :up)
    (pos? (double dy)) (conj :down)))


(defn- node-in-active-trap?
  [tree-meta active-trap nid]
  (if (nil? active-trap)
    true
    (let [tids (get-in tree-meta [nid :trap-ids])]
      (and (set? tids) (contains? tids (:id active-trap))))))


(defn- select-wheel-target
  "Select innermost scroll-capable target along `target-path` that:
   1. Covers every direction demanded in `directions` (non-empty),
   2. Resides inside the active modal trap (if any — NEVER escapes trap!), AND
   3. Is NOT blocked by `:event/intercept` (`:wheel` / `:all`).
   Returns `{:matched? false :node-id nil}` when no direction or eligible
   capable target exists (matching `dao.gui.event.pointer/step-wheel` drop)."
  [session target-id directions]
  (if (empty? directions)
    {:matched? false :node-id nil :target-path []}
    (let [tree-meta (:tree-meta session)
          rendered (:rendered-nodes session)
          active-trap (get-in session [:focus-model :active-trap])
          path (or (get-in tree-meta [target-id :target-path]) [target-id])
          eligible-path (if (some? active-trap)
                          (filterv #(node-in-active-trap? tree-meta active-trap %) path)
                          (vec path))
          ;; If target itself is intercepted for :wheel, nothing can receive it
          target-blocked? (or (get-in tree-meta [target-id :wheel-intercepted?])
                              (not (node-in-active-trap? tree-meta active-trap target-id)))
          chosen (when-not target-blocked?
                   (first
                     (keep (fn [nid]
                             (let [tmeta (get tree-meta nid)
                                   intercept (:event/intercept tmeta)
                                   blocked-node? (or (:wheel-intercepted? tmeta)
                                                     (and (set? intercept)
                                                          (or (contains? intercept :wheel)
                                                              (contains? intercept :all))))
                                   can (or (:scroll/can-scroll tmeta)
                                           (expand-can-scroll
                                             (get-in rendered [nid :scroll/can-scroll])
                                             (get-in rendered [nid :scroll/axis])))]
                               (when (and (not blocked-node?)
                                          (set? can)
                                          (every? #(contains? can %) directions))
                                 nid)))
                           (reverse eligible-path))))]
      {:node-id chosen
       :matched? (some? chosen)
       :target-path (vec path)})))


(defn- normalize-modifiers
  [raw]
  (cond
    (nil? raw) #{}
    (set? raw) (into #{} (filter allowed-modifiers) raw)
    (sequential? raw) (into #{}
                            (comp (map #(if (keyword? %) % (keyword (str/lower-case (str %)))))
                                  (filter allowed-modifiers))
                            raw)
    :else nil))


(defn- target-eligible-for-obs?
  "Check whether `target-id` is authorized for `obs-kind` in the current
   rendered occurrence based strictly on rendered event bindings."
  [session target-id obs-kind]
  (let [active-trap (get-in session [:focus-model :active-trap])
        active-focus-ids (into #{} (map :node-id) (html/scoped-focus-order (:focus-model session)))
        action-targets (:action-targets session)
        obs-targets (:obs-targets session)
        in-tree? (contains? (:all-tree-targets session) target-id)
        in-rendered? (contains? (:rendered-nodes session) target-id)
        trapped-block? (and (some? active-trap)
                            (or in-tree? in-rendered?)
                            (not (contains? active-focus-ids target-id))
                            (not (contains? action-targets target-id)))]
    (case obs-kind
      ("click" "activate")
      (cond
        (contains? action-targets target-id) {:ok? true}
        trapped-block? {:ok? false :code :yang.html.router/target-blocked-by-trap}
        :else {:ok? false :code :yang.html.router/unknown-target})

      "focus"
      (cond
        (or (contains? active-focus-ids target-id)
            (contains? obs-targets [target-id "focus"]))
        {:ok? true}
        trapped-block? {:ok? false :code :yang.html.router/target-blocked-by-trap}
        :else {:ok? false :code :yang.html.router/unknown-target})

      "blur"
      (cond
        (or (= target-id (:focus-id session))
            (contains? active-focus-ids target-id)
            (contains? obs-targets [target-id "blur"]))
        {:ok? true}
        trapped-block? {:ok? false :code :yang.html.router/target-blocked-by-trap}
        :else {:ok? false :code :yang.html.router/unknown-target})

      ("tab" "shift-tab")
      (cond
        (or (= target-id (:focus-id session))
            (contains? active-focus-ids target-id)
            (contains? action-targets target-id)
            (and (some? active-trap) (= target-id (:node-id active-trap))))
        {:ok? true}
        trapped-block? {:ok? false :code :yang.html.router/target-blocked-by-trap}
        :else {:ok? false :code :yang.html.router/unknown-target})

      ("keyboard" "keydown")
      (cond
        (or (= target-id (:focus-id session))
            (contains? active-focus-ids target-id)
            (contains? action-targets target-id))
        {:ok? true}
        trapped-block? {:ok? false :code :yang.html.router/target-blocked-by-trap}
        :else {:ok? false :code :yang.html.router/unknown-target})

      ("text-input" "text-commit" "ime-start" "ime-preedit" "ime-end" "ime-cancel")
      (cond
        (or (contains? obs-targets [target-id obs-kind])
            (contains? obs-targets [target-id "text-input"])
            (contains? obs-targets [target-id "ime-preedit"])
            (contains? obs-targets [target-id "ime-end"]))
        {:ok? true}
        trapped-block? {:ok? false :code :yang.html.router/target-blocked-by-trap}
        :else {:ok? false :code :yang.html.router/unknown-target})

      ("scroll" "wheel")
      (cond
        (or (contains? obs-targets [target-id obs-kind])
            (contains? obs-targets [target-id "scroll"])
            (contains? obs-targets [target-id "wheel"]))
        {:ok? true}
        trapped-block? {:ok? false :code :yang.html.router/target-blocked-by-trap}
        :else {:ok? false :code :yang.html.router/unknown-target})

      {:ok? false :code :yang.html.router/unsupported-observation})))


(defn- normalize-click-focus-blur-obs
  [session target-id obs-kind signals gui-id action-id next-seq]
  (case obs-kind
    ("click" "activate")
    (let [dur (let [d (payload-get signals "durationUs" :duration-us)]
                (if (and (safe-int? d) (>= d 0)) d 0))
          raw-args (or (payload-get signals "arguments" :arguments)
                       (when (map? signals) signals)
                       {})
          args (if (map? raw-args) raw-args {})
          ev-payload (cond-> {:event/kind :gesture
                              :gesture/kind :tap
                              :phase :recognized
                              :node-id target-id
                              :arguments args
                              :payload {:count 1 :contacts 1 :duration-us dur}
                              :input-seq next-seq}
                       (some? action-id) (assoc :action/id action-id)
                       (some? gui-id) (assoc :gui/id gui-id))]
      {:ok? true
       :session (assoc session :input-seq next-seq)
       :inputs [(wrap-input session ev-payload)]
       :diagnostics []})

    "focus"
    (let [prev-focus (:focus-id session)
          [s1 cancel-evs] (if (not= prev-focus target-id)
                            (cancel-ephemeral-ime session :focus-lost)
                            [session []])
          focus-entry (first (filter #(= target-id (:node-id %))
                                     (get-in s1 [:focus-model :entries])))
          seq-n (inc (:input-seq s1))
          focus-ev (wrap-input s1
                               (cond-> {:event/kind :dao.gui.event/focus
                                        :node-id target-id
                                        :focus-id target-id
                                        :input-seq seq-n}
                                 (some? (:focus/scope focus-entry))
                                 (assoc :focus/scope (:focus/scope focus-entry))
                                 (some? prev-focus)
                                 (assoc :previous-focus-id prev-focus)))
          s2 (-> s1
                 (assoc :focus-id target-id
                        :input-seq seq-n)
                 (assoc-in [:focus-model :active-focus-id] target-id)
                 (assoc-in [:signals "daoFocusId"] (html/encode-target-id target-id)))]
      {:ok? true
       :session s2
       :inputs (conj cancel-evs focus-ev)
       :diagnostics []})

    "blur"
    (let [is-active? (= target-id (:focus-id session))]
      (if-not is-active?
        {:ok? true
         :session session
         :inputs []
         :diagnostics []}
        (let [[s1 cancel-evs] (cancel-ephemeral-ime session :focus-lost)
              seq-n (inc (:input-seq s1))
              blur-ev (wrap-input s1
                                  {:event/kind :dao.gui.event/blur
                                   :node-id target-id
                                   :focus-id target-id
                                   :input-seq seq-n})
              s2 (-> s1
                     (assoc :focus-id nil
                            :input-seq seq-n)
                     (assoc-in [:focus-model :active-focus-id] nil)
                     (assoc-in [:signals "daoFocusId"] nil))]
          {:ok? true
           :session s2
           :inputs (conj cancel-evs blur-ev)
           :diagnostics []})))))

(defn- normalize-tab-or-key-obs
  [session target-id obs-kind signals next-seq]
  (let [key-str (payload-get signals "key" :key)
        shift? (boolean (or (= "shift-tab" obs-kind)
                            (payload-get signals "shiftKey" :shift-key)
                            (payload-get signals "shift" :shift?)))
        is-tab? (or (= "tab" obs-kind)
                    (= "shift-tab" obs-kind)
                    (= "Tab" key-str)
                    (= :tab key-str))]
    (if is-tab?
      (let [direction (if shift? :reverse :forward)
            prev-focus (:focus-id session)
            next-focus (html/tab-step (:focus-model session) prev-focus direction)
            [s1 cancel-evs] (if (not= prev-focus next-focus)
                              (cancel-ephemeral-ime session :focus-lost)
                              [session []])
            moved? (not= prev-focus next-focus)
            s2 (if moved?
                 (-> s1
                     (assoc :focus-id next-focus)
                     (assoc-in [:focus-model :active-focus-id] next-focus)
                     (assoc-in [:signals "daoFocusId"]
                               (when (some? next-focus) (html/encode-target-id next-focus))))
                 s1)
            [s3 move-evs]
            (if moved?
              (let [seq1 (if (some? prev-focus) (inc (:input-seq s2)) (:input-seq s2))
                    blur-ev (when (some? prev-focus)
                              (wrap-input s2 {:event/kind :dao.gui.event/blur
                                              :node-id prev-focus
                                              :focus-id prev-focus
                                              :input-seq seq1}))
                    seq2 (if (some? next-focus) (inc seq1) seq1)
                    focus-ev (when (some? next-focus)
                               (wrap-input s2 {:event/kind :dao.gui.event/focus
                                               :node-id next-focus
                                               :focus-id next-focus
                                               :previous-focus-id prev-focus
                                               :input-seq seq2}))]
                [(assoc s2 :input-seq seq2)
                 (cond-> []
                   blur-ev (conj blur-ev)
                   focus-ev (conj focus-ev))])
              (let [seq1 (inc (:input-seq s2))
                    kbd-ev (when (some? prev-focus)
                             (wrap-input s2 {:event/kind :keyboard
                                             :event/phase :down
                                             :node-id prev-focus
                                             :focus-id prev-focus
                                             :key {:code :tab
                                                   :logical :tab
                                                   :location :standard}
                                             :modifiers (if shift? #{:shift} #{})
                                             :repeat? false
                                             :input-seq seq1}))]
                [(assoc s2 :input-seq seq1) (if kbd-ev [kbd-ev] [])]))]
        {:ok? true
         :session s3
         :inputs (into cancel-evs move-evs)
         :diagnostics []})
      (let [mods (normalize-modifiers (payload-get signals "modifiers" :modifiers))
            phase (let [p (payload-get signals "phase" :phase)]
                    (cond
                      (= p "up") :up
                      (= p :up) :up
                      :else :down))
            code-raw (or (payload-get signals "code" :code) key-str)
            code-kw (cond
                      (keyword? code-raw) code-raw
                      (and (string? code-raw) (not (str/blank? code-raw)))
                      (keyword (str/lower-case code-raw))
                      :else nil)]
        (if (or (nil? mods) (nil? code-kw))
          {:ok? false :status 400 :code :yang.html.router/malformed-keyboard-payload}
          (let [active-focus (:focus-id session)]
            (if (not= target-id active-focus)
              (let [diag {:severity :warning
                          :code :dao.gui.event/focus-mismatch
                          :focus-id target-id
                          :active-focus-id active-focus
                          :node-id target-id}]
                {:ok? true
                 :session (update session :diagnostics conj diag)
                 :inputs []
                 :diagnostics [diag]})
              {:ok? true
               :session (assoc session :input-seq next-seq)
               :inputs [(wrap-input session
                                    {:event/kind :keyboard
                                     :event/phase phase
                                     :node-id active-focus
                                     :focus-id active-focus
                                     :key {:code code-kw
                                           :logical (if (string? key-str) key-str code-kw)
                                           :location :standard}
                                     :modifiers mods
                                     :repeat? (boolean (payload-get signals "repeat" :repeat?))
                                     :input-seq next-seq})]
               :diagnostics []})))))))


(defn- normalize-text-or-ime-obs
  [session target-id obs-kind signals target-meta gui-id next-seq]
  (let [active-focus (:focus-id session)
            body-focus-raw (or (payload-get signals "focusId" :focus-id)
                               (payload-get signals "focus-id" :focus-id))
            body-focus (when (some? body-focus-raw)
                         (decode-optional-target body-focus-raw))
            body-focus-mismatch? (and (some? body-focus-raw)
                                      (not= body-focus target-id))
            comp-id-raw (payload-get signals "compositionId" :composition-id)
            comp-id (when (or (string? comp-id-raw) (keyword? comp-id-raw) (integer? comp-id-raw))
                      comp-id-raw)
            edit-id-raw (payload-get signals "editId" :edit-id)
            edit-id (when (or (string? edit-id-raw) (keyword? edit-id-raw) (integer? edit-id-raw))
                      edit-id-raw)
            closed-comp? (and (some? comp-id)
                              (contains? (get-in session [:ephemeral :closed-compositions]) comp-id))]
        (if (or (nil? active-focus)
                (not= target-id active-focus)
                body-focus-mismatch?)
          (let [diag {:severity :warning
                      :code :dao.gui.event/focus-mismatch
                      :focus-id target-id
                      :active-focus-id active-focus
                      :node-id target-id}]
            {:ok? true
             :session (update session :diagnostics conj diag)
             :inputs []
             :diagnostics [diag]})
          (case obs-kind
            "ime-start"
            (if closed-comp?
              (let [diag {:severity :warning
                          :code :yang.html.router/stale-ime-composition
                          :node-id target-id
                          :composition-id comp-id}]
                {:ok? true
                 :session (update session :diagnostics conj diag)
                 :inputs []
                 :diagnostics [diag]})
              (let [next-comp (inc (or (:comp-seq session) 0))
                    cid (or comp-id (str "comp-" next-comp))
                    eid (or edit-id (str "edit-" next-comp))
                    ime-state {:node-id target-id
                               :gui/id gui-id
                               :focus-id active-focus
                               :composition-id cid
                               :edit-id eid
                               :text ""
                               :selection {:start 0 :length 0}
                               :composing? true}
                    ev (wrap-input session
                                   (cond-> {:event/kind :ime-preedit
                                            :event/phase :start
                                            :node-id target-id
                                            :focus-id active-focus
                                            :composition-id cid
                                            :edit-id eid
                                            :text ""
                                            :selection {:start 0 :length 0}
                                            :input-seq next-seq}
                                     (some? gui-id) (assoc :gui/id gui-id)))]
                {:ok? true
                 :session (-> session
                              (assoc :input-seq next-seq
                                     :comp-seq next-comp)
                              (assoc-in [:ephemeral :ime] ime-state))
                 :inputs [ev]
                 :diagnostics []}))

            "ime-preedit"
            (let [raw-text (resolve-text-value signals target-meta)
                  existing-ime (get-in session [:ephemeral :ime])
                  cid-mismatch? (and (map? existing-ime)
                                     (= target-id (:node-id existing-ime))
                                     (some? comp-id)
                                     (some? (:composition-id existing-ime))
                                     (not= comp-id (:composition-id existing-ime)))]
              (cond
                (not (string? raw-text))
                {:ok? false :status 400 :code :yang.html.router/malformed-text-payload}

                ;; Reject late updates arriving after cancellation or completion!
                closed-comp?
                (let [diag {:severity :warning
                            :code :yang.html.router/stale-ime-composition
                            :node-id target-id
                            :composition-id comp-id}]
                  {:ok? true
                   :session (update session :diagnostics conj diag)
                   :inputs []
                   :diagnostics [diag]})

                cid-mismatch?
                (let [diag {:severity :warning
                            :code :yang.html.router/unmatched-ime-composition
                            :node-id target-id
                            :composition-id comp-id}]
                  {:ok? true
                   :session (update session :diagnostics conj diag)
                   :inputs []
                   :diagnostics [diag]})

                :else
                (let [bounded-preedit (truncate-scalars raw-text (:max-preedit-chars session))
                      sel (parse-selection bounded-preedit (payload-get signals "selection" :selection))]
                  (if (nil? sel)
                    {:ok? false :status 400 :code :yang.html.router/malformed-text-selection}
                    (let [next-comp (if (map? existing-ime) (or (:comp-seq session) 0) (inc (or (:comp-seq session) 0)))
                          cid (or (:composition-id existing-ime) comp-id (str "comp-" next-comp))
                          eid (or (:edit-id existing-ime) edit-id (str "edit-" next-comp))
                          ime-state {:node-id target-id
                                     :gui/id gui-id
                                     :focus-id active-focus
                                     :composition-id cid
                                     :edit-id eid
                                     :text bounded-preedit
                                     :selection sel
                                     :composing? true}
                          ev (wrap-input session
                                         (cond-> {:event/kind :ime-preedit
                                                  :event/phase :update
                                                  :node-id target-id
                                                  :focus-id active-focus
                                                  :composition-id cid
                                                  :edit-id eid
                                                  :text bounded-preedit
                                                  :selection sel
                                                  :input-seq next-seq}
                                           (some? gui-id) (assoc :gui/id gui-id)))]
                      {:ok? true
                       :session (-> session
                                    (assoc :input-seq next-seq
                                           :comp-seq next-comp)
                                    (assoc-in [:ephemeral :ime] ime-state))
                       :inputs [ev]
                       :diagnostics []})))))

            ;; `ime-end` REQUIRES an active matching composition for this editor;
            ;; records shared edit/composition identity + full editor value for dedup;
            ;; committed text is NEVER truncated by `:max-preedit-chars`!
            "ime-end"
            (let [raw-text (resolve-text-value signals target-meta)
                  full-val (let [v (payload-get signals "value" :value)]
                             (when (string? v) v))
                  aborted? (boolean (or (payload-get signals "aborted" :aborted?)
                                        (payload-get signals "cancelled" :cancelled?)))
                  active-ime (get-in session [:ephemeral :ime])
                  matches-active? (and (not closed-comp?)
                                       (map? active-ime)
                                       (:composing? active-ime)
                                       (= target-id (:node-id active-ime))
                                       (or (nil? comp-id)
                                           (= comp-id (:composition-id active-ime))))]
              (cond
                (not (string? raw-text))
                {:ok? false :status 400 :code :yang.html.router/malformed-text-payload}

                (not matches-active?)
                (let [diag {:severity :warning
                            :code (if closed-comp?
                                    :yang.html.router/stale-ime-composition
                                    :yang.html.router/unmatched-ime-end)
                            :node-id target-id
                            :composition-id comp-id}]
                  {:ok? true
                   :session (update session :diagnostics conj diag)
                   :inputs []
                   :diagnostics [diag]})

                :else
                (let [prev-preedit (or (:text active-ime) "")
                      cid (:composition-id active-ime)
                      eid (or edit-id (:edit-id active-ime))
                      cleared-session (-> session
                                          (assoc :input-seq next-seq)
                                          (assoc-in [:ephemeral :ime] nil))]
                  (if (or aborted? (empty? raw-text))
                    {:ok? true
                     :session (record-closed-composition cleared-session cid :cancelled)
                     :inputs [(wrap-input cleared-session
                                          (cond-> {:event/kind :ime-preedit
                                                   :event/phase :cancel
                                                   :node-id target-id
                                                   :focus-id active-focus
                                                   :composition-id cid
                                                   :text prev-preedit
                                                   :reason :composition-aborted
                                                   :input-seq next-seq}
                                            (some? eid) (assoc :edit-id eid)
                                            (some? gui-id) (assoc :gui/id gui-id)))]
                     :diagnostics []}
                    {:ok? true
                     :session (-> cleared-session
                                  (record-closed-composition cid :committed)
                                  (update-ephemeral-pending-text target-id (or full-val raw-text))
                                  (update-ephemeral-last-commit target-id
                                                                (cond-> {:text raw-text
                                                                         :source :ime
                                                                         :composition-id cid}
                                                                  (some? eid) (assoc :edit-id eid)
                                                                  (some? full-val) (assoc :value full-val))))
                     :inputs [(wrap-input cleared-session
                                          (cond-> {:event/kind :text-commit
                                                   :event/phase :commit
                                                   :node-id target-id
                                                   :focus-id active-focus
                                                   :composition-id cid
                                                   :text raw-text
                                                   :source :ime
                                                   :input-seq next-seq}
                                            (some? eid) (assoc :edit-id eid)
                                            (some? gui-id) (assoc :gui/id gui-id)))]
                     :diagnostics []}))))

            "ime-cancel"
            (let [reason-raw (payload-get signals "reason" :reason)
                  reason (cond
                           (keyword? reason-raw) reason-raw
                           (and (string? reason-raw) (not (str/blank? reason-raw)))
                           (keyword reason-raw)
                           :else :composition-aborted)
                  active-ime (get-in session [:ephemeral :ime])]
              (if (and (map? active-ime) (= target-id (:node-id active-ime)))
                (let [[s1 cancel-evs] (cancel-ephemeral-ime session reason)]
                  {:ok? true
                   :session s1
                   :inputs cancel-evs
                   :diagnostics []})
                {:ok? true :session session :inputs [] :diagnostics []}))

            ;; `text-input`: while composing updates provisional preedit only;
            ;; deduplicates AT MOST ONE paired post-IME `input` whose value
            ;; equals the post-composition value (ordinary typing ALWAYS commits!).
            "text-input"
            (let [raw-text (resolve-text-value signals target-meta)
                  active-ime (get-in session [:ephemeral :ime])
                  composing? (boolean (or (and (map? active-ime)
                                               (:composing? active-ime)
                                               (= target-id (:node-id active-ime)))
                                          (payload-get signals "isComposing" :composing?)))
                  last-c (get-in session [:ephemeral :last-commit target-id])
                  post-ime-val (when (map? last-c) (or (:value last-c) (:text last-c)))
                  dup-after-ime? (and (not composing?)
                                      (map? last-c)
                                      (= :ime (:source last-c))
                                      (not (:input-deduped? last-c))
                                      (= raw-text post-ime-val)
                                      (or (nil? edit-id) (= edit-id (:edit-id last-c)))
                                      (or (nil? comp-id) (= comp-id (:composition-id last-c))))]
              (cond
                (not (string? raw-text))
                {:ok? false :status 400 :code :yang.html.router/malformed-text-payload}

                (and composing? closed-comp?)
                (let [diag {:severity :warning
                            :code :yang.html.router/stale-ime-composition
                            :node-id target-id
                            :composition-id comp-id}]
                  {:ok? true
                   :session (update session :diagnostics conj diag)
                   :inputs []
                   :diagnostics [diag]})

                composing?
                (let [bounded-preedit (truncate-scalars raw-text (:max-preedit-chars session))
                      sel (or (parse-selection bounded-preedit (payload-get signals "selection" :selection))
                              {:start (scalar-count bounded-preedit) :length 0})
                      cid (or (:composition-id active-ime) comp-id)
                      eid (or (:edit-id active-ime) edit-id)
                      ime-state {:node-id target-id
                                 :gui/id gui-id
                                 :focus-id active-focus
                                 :composition-id cid
                                 :edit-id eid
                                 :text bounded-preedit
                                 :selection sel
                                 :composing? true}]
                  {:ok? true
                   :session (-> session
                                (assoc :input-seq next-seq)
                                (assoc-in [:ephemeral :ime] ime-state))
                   :inputs [(wrap-input session
                                        (cond-> {:event/kind :ime-preedit
                                                 :event/phase :update
                                                 :node-id target-id
                                                 :focus-id active-focus
                                                 :text bounded-preedit
                                                 :selection sel
                                                 :input-seq next-seq}
                                          (some? cid) (assoc :composition-id cid)
                                          (some? eid) (assoc :edit-id eid)
                                          (some? gui-id) (assoc :gui/id gui-id)))]
                   :diagnostics []})

                dup-after-ime?
                {:ok? true
                 :session (assoc-in session [:ephemeral :last-commit target-id :input-deduped?] true)
                 :inputs []
                 :diagnostics []}

                :else
                (let [origin-raw (payload-get signals "origin" :origin)
                      origin (when (or (keyword? origin-raw) (string? origin-raw))
                               (keyword (name origin-raw)))]
                  {:ok? true
                   :session (-> session
                                (assoc :input-seq next-seq)
                                (update-ephemeral-pending-text target-id raw-text)
                                (update-ephemeral-last-commit target-id
                                                              {:text raw-text :source :input}))
                   :inputs [(wrap-input session
                                        (cond-> {:event/kind :text-commit
                                                 :event/phase :commit
                                                 :node-id target-id
                                                 :focus-id active-focus
                                                 :text raw-text
                                                 :source :input
                                                 :input-seq next-seq}
                                          (some? gui-id) (assoc :gui/id gui-id)
                                          (some? origin) (assoc :origin origin)))]
                   :diagnostics []})))

            ;; `text-commit` (`change`): suppressed during active IME OR when
            ;; value matches the already-committed value (changed text commits!).
            "text-commit"
            (let [active-ime (get-in session [:ephemeral :ime])
                  composing? (and (map? active-ime)
                                  (:composing? active-ime)
                                  (= target-id (:node-id active-ime)))]
              (if composing?
                {:ok? true :session session :inputs [] :diagnostics []}
                (let [raw-text (resolve-text-value signals target-meta)
                      last-c (get-in session [:ephemeral :last-commit target-id])
                      last-val (when (map? last-c) (or (:value last-c) (:text last-c)))
                      duplicate? (and (map? last-c)
                                      (contains? #{:ime :input} (:source last-c))
                                      (= raw-text last-val))]
                  (cond
                    (not (string? raw-text))
                    {:ok? false :status 400 :code :yang.html.router/malformed-text-payload}

                    duplicate?
                    {:ok? true :session session :inputs [] :diagnostics []}

                    :else
                    (let [origin-raw (payload-get signals "origin" :origin)
                          origin (when (or (keyword? origin-raw) (string? origin-raw))
                                   (keyword (name origin-raw)))]
                      {:ok? true
                       :session (-> session
                                    (assoc :input-seq next-seq)
                                    (update-ephemeral-pending-text target-id raw-text)
                                    (update-ephemeral-last-commit target-id
                                                                  (cond-> {:text raw-text :source :change}
                                                                    (some? edit-id) (assoc :edit-id edit-id))))
                       :inputs [(wrap-input session
                                            (cond-> {:event/kind :text-commit
                                                     :event/phase :commit
                                                     :node-id target-id
                                                     :focus-id active-focus
                                                     :text raw-text
                                                     :source :change
                                                     :input-seq next-seq}
                                              (some? edit-id) (assoc :edit-id edit-id)
                                              (some? gui-id) (assoc :gui/id gui-id)
                                              (some? origin) (assoc :origin origin)))]
                       :diagnostics []})))))))))


(defn- normalize-scroll-obs
  [session target-id signals gui-id next-seq]
  (let [raw-x (or (payload-get signals "scrollLeft" :scroll-left)
                  (payload-get signals "x" :x)
                  0)
        raw-y (or (payload-get signals "scrollTop" :scroll-top)
                  (payload-get signals "viewportOffset" :viewport-offset)
                  (payload-get signals "offset" :offset)
                  (payload-get signals "y" :y)
                  0)
        raw-anchor (payload-get signals "anchorRow" :anchor-row)
        raw-intra (or (payload-get signals "intraOffset" :intra-offset) 0)]
    (if-not (and (finite-number? raw-x) (finite-number? raw-y)
                 (>= (double raw-x) 0.0) (>= (double raw-y) 0.0)
                 (finite-number? raw-intra) (>= (double raw-intra) 0.0))
      {:ok? false :status 400 :code :yang.html.router/malformed-scroll-payload}
      (let [ox (double raw-x)
            oy (double raw-y)
            anchor-id (decode-optional-target raw-anchor)
            anchor (when (html/valid-target-id? anchor-id)
                     [anchor-id (double raw-intra)])
            scroll-key (or gui-id target-id)
            scroll-entry (cond-> {:offset [ox oy]
                                  :viewport-offset oy}
                           (some? anchor) (assoc :scroll-anchor anchor))
            s1 (-> session
                   (assoc :input-seq next-seq)
                   (update-ephemeral-scroll scroll-key scroll-entry))
            ev (wrap-input s1
                           (cond-> {:event/kind :scroll
                                    :node-id target-id
                                    :offset [ox oy]
                                    :viewport-offset oy
                                    :input-seq next-seq}
                             (some? gui-id) (assoc :gui/id gui-id)
                             (some? anchor) (assoc :scroll-anchor anchor)))]
        {:ok? true
         :session s1
         :inputs [ev]
         :diagnostics []}))))


(defn- normalize-wheel-obs
  [session target-id signals next-seq]
  (let [delta-map (payload-get signals "delta" :delta)
        dx (if (map? delta-map)
             (or (payload-get delta-map "x" :x) 0)
             (or (payload-get signals "deltaX" :delta-x) 0))
        dy (if (map? delta-map)
             (or (payload-get delta-map "y" :y) 0)
             (or (payload-get signals "deltaY" :delta-y) 0))
        pos-map (payload-get signals "position" :position)
        px (if (map? pos-map)
             (or (payload-get pos-map "x" :x) 0)
             (or (payload-get signals "x" :x) 0))
        py (if (map? pos-map)
             (or (payload-get pos-map "y" :y) 0)
             (or (payload-get signals "y" :y) 0))
        unit-raw (or (payload-get signals "deltaUnit" :delta/unit)
                     (payload-get signals "unit" :unit)
                     :pixel)
        delta-unit (cond
                     (keyword? unit-raw) unit-raw
                     (string? unit-raw) (keyword (str/lower-case unit-raw))
                     :else nil)
        phase-raw (or (payload-get signals "phase" :phase) :discrete)
        phase (cond
                (keyword? phase-raw) phase-raw
                (string? phase-raw) (keyword (str/lower-case phase-raw))
                :else nil)
        mods (normalize-modifiers (payload-get signals "modifiers" :modifiers))
        gen-id (or (payload-get signals "generationId" :generation-id) 0)
        frame-id (or (payload-get signals "frameId" :frame-id) 0)
        cs-id (or (payload-get signals "coordinateSpaceId" :coordinate-space-id) :viewport)
        time-us (or (payload-get signals "timeUs" :time-us) 0)]
    (if-not (and (finite-number? dx) (finite-number? dy)
                 (finite-number? px) (finite-number? py)
                 (contains? allowed-delta-units delta-unit)
                 (contains? allowed-wheel-phases phase)
                 (some? mods)
                 (safe-int? time-us))
      {:ok? false :status 400 :code :yang.html.router/malformed-wheel-payload}
      (let [dirs (wheel-directions dx dy)
            {:keys [matched? node-id target-path]} (select-wheel-target session target-id dirs)]
        (if-not matched?
          {:ok? true
           :session session
           :inputs []
           :diagnostics []}
          (let [ev (wrap-input session
                               {:event/kind :wheel
                                :phase phase
                                :generation-id gen-id
                                :frame-id frame-id
                                :coordinate-space-id cs-id
                                :input-seq next-seq
                                :time-us time-us
                                :position {:x (double px) :y (double py)}
                                :delta {:x (double dx) :y (double dy)}
                                :delta/unit delta-unit
                                :modifiers mods
                                :node-id node-id
                                :target-path target-path})]
            {:ok? true
             :session (assoc session :input-seq next-seq)
             :inputs [ev]
             :diagnostics []}))))))


(defn- normalize-observation
  "Pure observation normalizer turning a validated `/k/<occ>?action=<target>`
   request + decoded signals into `{:ok? true :session s' :inputs [...] :diagnostics [...]}`
   or `{:ok? false :status 400 :code ...}`."
  [session target-id obs-kind signals]
  (let [target-meta (merge (get-in session [:tree-meta target-id])
                           (get-in session [:rendered-nodes target-id])
                           (get-in session [:interactive-targets target-id]))
        gui-id (:gui/id target-meta)
        action-id (:action/id target-meta)
        next-seq (inc (:input-seq session))]
    (case obs-kind
      ("click" "activate" "focus" "blur")
      (normalize-click-focus-blur-obs session target-id obs-kind signals gui-id action-id next-seq)

      ("tab" "shift-tab" "keyboard" "keydown")
      (normalize-tab-or-key-obs session target-id obs-kind signals next-seq)

      ("ime-start" "ime-preedit" "ime-end" "ime-cancel" "text-input" "text-commit")
      (normalize-text-or-ime-obs session target-id obs-kind signals target-meta gui-id next-seq)

      "scroll"
      (normalize-scroll-obs session target-id signals gui-id next-seq)

      "wheel"
      (normalize-wheel-obs session target-id signals next-seq)

      {:ok? false :status 400 :code :yang.html.router/unsupported-observation})))


;; =============================================================================
;; Terminal Lifecycle Events (Disconnects, Focus Loss, Reset, Input Loss)
;; =============================================================================

(defn handle-terminal-event
  "Pure transition for `dao.stream.http` terminal events (`:http/ended`,
   `:http/closed`) and `dao.gui.event` terminal lifecycle events
   (`:dao.terminal/focus-lost`, `:dao.terminal/reset`, `:dao.terminal/input-loss`,
   `:dao.gui.event/teardown`). Cancels provisional IME preedit once with zero
   synthesized commits."
  [session event]
  (if-not (map? event)
    {:session session :inputs [] :input nil :diagnostics []}
    (let [http-ev (:http/event event)
          msg-kind (or (:message/kind event) (:input/kind event) (:event/kind event))]
      (cond
        (contains? #{:http/ended :http/closed} http-ev)
        {:session (-> session
                      (update :sse-exchanges dissoc (:http/exchange event))
                      (update :pending-exchange-grants dissoc (:http/exchange event)))
         :inputs []
         :input nil
         :diagnostics []}

        (contains? #{:dao.terminal/focus-lost :dao.terminal/reset
                     :dao.terminal/input-loss :dao.gui.event/teardown}
                   msg-kind)
        (let [[s1 cancel-evs] (cancel-ephemeral-ime session msg-kind)
              s2 (-> s1
                     (assoc :focus-id nil)
                     (assoc-in [:focus-model :active-focus-id] nil)
                     (assoc-in [:signals "daoFocusId"] nil))]
          {:session s2
           :inputs cancel-evs
           :input (first cancel-evs)
           :diagnostics []})

        :else
        {:session session :inputs [] :input nil :diagnostics []}))))


;; =============================================================================
;; Main HTTP Request Router (`handle-request`)
;; =============================================================================

(defn- handle-action-post
  [session req opts]
  (let [o (if (map? opts) opts {})
        exchange (:exchange req)
        path (:path req)
        query (:query req)
        headers (:headers req)
        reading (effective-reading session o)
        consume-set (if (set? (:consume-observations o))
                      (into #{} (map #(if (keyword? %) (name %) (str %)))
                            (:consume-observations o))
                      (or (:consume-observations session) default-consume-observations))]
    (cond
      (not= :post (:method req))
      (error-reply session exchange 405 :yang.html.router/method-not-allowed
                   {:method (:method req)})

      (and (some? query) (not (string? query)))
      (error-reply session exchange 400 :yang.html.router/malformed-request
                   {:query query})

      (or (contains-ascii-control? (:raw-path req))
          (contains-ascii-control? query)
          (some (fn [[k v]] (or (contains-crlf-or-null? k) (contains-crlf-or-null? v))) headers))
      (error-reply session exchange 400 :yang.html.router/control-char-injection
                   {:path path})

      ;; Strict Origin check: when `:origin` is configured, Origin MUST be present AND match!
      (and (some? (:origin session))
           (let [req-origin (get headers "origin")]
             (or (nil? req-origin)
                 (str/blank? req-origin)
                 (not= (:origin session) req-origin))))
      (error-reply session exchange 403 :yang.html.router/csrf-origin-mismatch
                   {:origin (get headers "origin")})

      (and (some? (:csrf-token session))
           (let [tok (or (get headers "x-dao-csrf") (get headers "x-csrf-token"))]
             (not= (:csrf-token session) tok)))
      (error-reply session exchange 403 :yang.html.router/csrf-token-mismatch {})

      :else
      (let [[_ raw-occ] (re-matches #"/k/([^/]+)" (str path))
            decoded-occ (when raw-occ (html/percent-decode raw-occ))
            qres (parse-query-params query)]
        (cond
          (or (nil? raw-occ) (nil? decoded-occ) (str/blank? decoded-occ)
              (contains-ascii-control? decoded-occ))
          (error-reply session exchange 400 :yang.html.router/malformed-url
                       {:path path})

          (not (:ok? qres))
          (error-reply session exchange 400 (:code qres) {:query query})

          :else
          (let [params (:params qres)
                raw-action (get params "action")
                target-id (decode-target-id-strict raw-action)
                raw-obs (get params "obs")
                obs-kind (if (or (nil? raw-obs) (str/blank? raw-obs))
                           "click"
                           (str/lower-case (str/trim raw-obs)))
                should-consume? (if (contains? o :consume-occurrence?)
                                  (boolean (:consume-occurrence? o))
                                  (contains? consume-set obs-kind))]
            (cond
              (or (nil? raw-action) (nil? target-id))
              (error-reply session exchange 400 :yang.html.router/malformed-action-target
                           {:action raw-action})

              :else
              (let [sig-res (decode-signals-strict req (:max-body-bytes session))]
                (if-not (:ok? sig-res)
                  (error-reply session exchange 400 (:code sig-res) {:path path})
                  (let [signals (:signals sig-res)
                        current-occ (:occurrence-id session)
                        classified (classify-path (:facts-index session) (str "/k/" raw-occ) (:mount-path session))
                        consumed-here? (contains? (:consumed-occurrences session) decoded-occ)
                        stale-by-facts? (and (= :stale (:kind classified))
                                             (= (:lineage session) (:lineage classified)))
                        current-by-facts? (and (= :input (:kind classified))
                                               (= (:lineage session) (:lineage classified))
                                               (= decoded-occ current-occ))]
                    (cond
                      (not (lease-holding? session reading))
                      (error-reply session exchange 409
                                   (if (or (:ended? session) (get-in session [:lease :retired?]) (get-in session [:lease :lapsed?]))
                                     :yang.html.router/lineage-ended
                                     :yang.html.router/lease-not-granted)
                                   {:occurrence decoded-occ})

                      (nil? current-occ)
                      (error-reply session exchange 409 :yang.html.router/no-active-occurrence
                                   {:occurrence decoded-occ})

                      ;; Serialized consumption recheck: already-consumed occurrence -> 409 + SSE reprojection on input exchange!
                      (or consumed-here? stale-by-facts?)
                      (stale-reprojection-reply session exchange decoded-occ)

                      (not current-by-facts?)
                      (assoc (error-reply session exchange 409 :yang.html.router/unknown-occurrence
                                          {:occurrence decoded-occ
                                           :current-occurrence current-occ})
                             :classification classified)

                      :else
                      (let [auth (target-eligible-for-obs? session target-id obs-kind)]
                        (if-not (:ok? auth)
                          (error-reply session exchange 403 (:code auth)
                                       {:node-id target-id
                                        :obs obs-kind
                                        :active-trap (get-in session [:focus-model :active-trap :id])})
                          (let [norm (normalize-observation session target-id obs-kind signals)]
                            (if-not (:ok? norm)
                              (error-reply session exchange (or (:status norm) 400) (:code norm)
                                           {:node-id target-id :obs obs-kind})
                              (let [inputs (:inputs norm)
                                    admitted? (boolean (seq inputs))
                                    ;; Only admitted consuming transitions consume the one-shot occurrence token!
                                    next-session (cond-> (:session norm)
                                                   (and should-consume? admitted?)
                                                   (mark-occurrence-consumed decoded-occ)
                                                   admitted?
                                                   (assoc-in [:lease :lineage-activity?] true))
                                    headers-out {"content-type" "application/json; charset=utf-8"
                                                 "cache-control" "no-store"
                                                 "x-content-type-options" "nosniff"}
                                    body-out (html/encode-json {:ok true :accepted (count inputs)})
                                    {:keys [response effects]}
                                    (http-response-bundle exchange 200 headers-out body-out)]
                                {:session next-session
                                 :response response
                                 :effects effects
                                 :inputs inputs
                                 :input (first inputs)
                                 :classification classified
                                 :diagnostics (:diagnostics norm)}))))))))))))))))


(defn handle-request
  "Pure top-level HTTP request router over `dao.stream.http` request maps:
   - `GET /` (or configured `:mount-path`) -> complete CSP-strict HTML5 document
     shell (gated on active lineage lease when leases are enabled)
   - `GET /assets/dao-html-adapter.js` (or configured `:adapter-script-url`) ->
     eval-free browser adapter ES module
   - `GET /s/<pct-occurrence>` -> lineage-verified, lease-gated, idempotent
     Datastar SSE subscription (`handle-sse-connect`)
   - `POST /k/<pct-occurrence>?action=<pct-target>[&obs=<kind>]` -> complete-history
     classified occurrence & target custody validation + canonical `:dao.star/input`
     normalization (preserving occurrence across terminal observations; consuming
     one-shot on admitted application transitions)
   - `:http/ended` / `:http/closed` -> delegates to `handle-terminal-event`
   - Any other path -> `404 Not Found` with zero `:dao.star/input`.

   Total function: never throws on malformed, hostile, or oversized inputs."
  ([session http-req] (handle-request session http-req {}))
  ([session http-req opts]
   (if-not (map? http-req)
     (error-reply session nil 400 :yang.html.router/malformed-request {})
     (if (contains? #{:http/ended :http/closed} (:http/event http-req))
       (handle-terminal-event session http-req)
       (let [o (if (map? opts) opts {})
             req (normalize-request http-req)
             exchange (:exchange req)
             method (:method req)
             path (:path req)
             query (:query req)
             headers (:headers req)
             reading (effective-reading session o)
             mount-path (:mount-path session)
             adapter-url (:adapter-script-url session)]
         (cond
           (or (nil? method)
               (not (string? path))
               (and (some? query) (not (string? query))))
           (error-reply session exchange 400 :yang.html.router/malformed-request {})

           (or (contains-ascii-control? (:raw-path req))
               (contains-ascii-control? query)
               (some (fn [[k v]] (or (contains-crlf-or-null? k) (contains-crlf-or-null? v))) headers))
           (error-reply session exchange 400 :yang.html.router/control-char-injection
                        {:path path})

           ;; Served CSP-strict browser adapter asset
           (= adapter-url path)
           (if-not (contains? #{:get :head} method)
             (error-reply session exchange 405 :yang.html.router/method-not-allowed
                          {:method method})
             (let [resp-headers {"content-type" "application/javascript; charset=utf-8"
                                 "cache-control" "no-store"
                                 "x-content-type-options" "nosniff"}
                   body (if (= :head method) "" adapter-script-source)
                   {:keys [response effects]} (http-response-bundle exchange 200 resp-headers body)]
               {:session session
                :response response
                :effects effects
                :inputs []
                :input nil
                :diagnostics []}))

           ;; Document shell root GET / (gated on active lineage lease when leases are enabled!)
           (= mount-path path)
           (cond
             (not (contains? #{:get :head} method))
             (error-reply session exchange 405 :yang.html.router/method-not-allowed
                          {:method method})

             (and (get-in session [:lease :require-lease?])
                  (not (lease-holding? session reading)))
             (error-reply session exchange 409
                          (if (or (:ended? session) (get-in session [:lease :retired?]) (get-in session [:lease :lapsed?]))
                            :yang.html.router/lineage-ended
                            :yang.html.router/lease-not-granted)
                          {:path path})

             :else
             (let [doc (render-html-document session o)
                   resp-headers {"content-type" "text/html; charset=utf-8"
                                 "cache-control" "no-store"
                                 "content-security-policy" default-csp-header
                                 "x-content-type-options" "nosniff"}
                   body (if (= :head method) "" doc)
                   {:keys [response effects]} (http-response-bundle exchange 200 resp-headers body)]
               {:session session
                :response response
                :effects effects
                :classification {:kind :begin}
                :inputs []
                :input nil
                :diagnostics []}))

           ;; SSE subscription stream /s/<occurrence>
           (str/starts-with? path "/s/")
           (handle-sse-connect session http-req o)

           ;; Action / observation endpoint /k/<occurrence>?action=<target>
           (str/starts-with? path "/k/")
           (handle-action-post session req o)

           :else
           (error-reply session exchange 404 :yang.html.router/not-found {:path path})))))))
