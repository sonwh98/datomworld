(ns yang.html.wire
  "Browser wire formats for `yang.html` (`html-2`, malleability slice 3):
   collision-free typed identity encoding, UTF-8 and percent codecs, 4-boundary
   context escaping, navigation URL allowlist, pure JSON encoding, and
   multiline Datastar SSE framing.

   Pure, portable `.cljc` (CLJ, CLJS, CLJD, Jolt) leaf namespace: depends on
   `yang.html.numeric` and `dao.host.text` only, and NEVER requires
   `yang.html` (the renderer depends on this module; zero reverse requires).

   - Zero `atom`, `volatile!`, `array-map`, callbacks, or blocking socket I/O.
   - Total functions: malformed inputs decode/escape deterministically and
     never throw.

   Specification authorities:
   - docs/design/yang.html.md (`html-2` gate, §2 negative contract, §3 framing)

   Public surface: exactly 15 `defn`s (`valid-target-id?`, `encode-target-id`,
   `decode-target-id`, `encode-dom-key`, `decode-dom-key`, `escape-html`,
   `percent-encode`, `percent-decode`, `action-url`, `decode-action-url`,
   `sanitize-url`, `encode-json`, `format-sse-signals`, `format-sse-patch`,
   `sse-head-effect`); every codec helper stays private (`defn-`)."
  (:require [clojure.string :as str]
            [dao.host.text :as host-text]
            [yang.html.numeric :as numeric]
            #?(:cljd [clojure.edn :as edn]
               :jolt [clojure.edn :as edn]
               :cljs [cljs.reader :as edn]
               :clj  [clojure.edn :as edn])))


;; =============================================================================
;; Codec Tables (hex, RFC 3986 unreserved, literal DOM-key characters)
;; =============================================================================

(def ^:private hex-digits "0123456789ABCDEF")


(def ^:private hex-values
  (into {}
        (concat
          (map vector (host-text/code-points "0123456789") (range 10))
          (map vector (host-text/code-points "ABCDEF") (range 10 16))
          (map vector (host-text/code-points "abcdef") (range 10 16)))))


(def ^:private rfc3986-unreserved
  (let [chars "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"]
    (into {}
          (map vector
               (host-text/code-points chars)
               (map #(subs chars % (inc %)) (range (count chars)))))))


;; NOTE: `_` is deliberately EXCLUDED from literal DOM-key characters because
;; `_XX` is the escape sequence. Excluding `_` makes `encode-dom-key` /
;; `decode-dom-key` strictly bijective and collision-free across all inputs.
(def ^:private dom-key-literal-chars
  (let [chars "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-"]
    (into {}
          (map vector
               (host-text/code-points chars)
               (map #(subs chars % (inc %)) (range (count chars)))))))


(defn- code-point->str
  "Portable Unicode scalar -> string via dao.host.text/units->string."
  [cp]
  (if (<= cp 0xFFFF)
    (host-text/units->string [cp])
    (let [u (- cp 0x10000)]
      (host-text/units->string [(+ 0xD800 (quot u 0x400))
                                (+ 0xDC00 (mod u 0x400))]))))


(defn- byte->hex
  [b]
  (let [u (mod b 256)]
    (str (subs hex-digits (quot u 16) (inc (quot u 16)))
         (subs hex-digits (mod u 16) (inc (mod u 16))))))


(defn- code-point->utf8-bytes
  [cp]
  (cond
    (<= cp 0x7F) [cp]
    (<= cp 0x7FF) [(+ 0xC0 (quot cp 64))
                   (+ 0x80 (mod cp 64))]
    (<= cp 0xFFFF) [(+ 0xE0 (quot cp 4096))
                    (+ 0x80 (mod (quot cp 64) 64))
                    (+ 0x80 (mod cp 64))]
    :else [(+ 0xF0 (quot cp 262144))
           (+ 0x80 (mod (quot cp 4096) 64))
           (+ 0x80 (mod (quot cp 64) 64))
           (+ 0x80 (mod cp 64))]))


(defn- utf8-bytes->string
  "Pure portable UTF-8 byte-vector -> string decoder."
  [bs]
  (let [n (count bs)]
    (loop [i 0
           out []]
      (if (>= i n)
        (apply str out)
        (let [b0 (nth bs i)]
          (cond
            (< b0 0x80)
            (recur (inc i) (conj out (code-point->str b0)))

            (and (<= 0xC2 b0 0xDF) (< (inc i) n))
            (let [b1 (nth bs (inc i))
                  cp (+ (* (- b0 0xC0) 64) (- b1 0x80))]
              (recur (+ i 2) (conj out (code-point->str cp))))

            (and (<= 0xE0 b0 0xEF) (< (+ i 2) n))
            (let [b1 (nth bs (inc i))
                  b2 (nth bs (+ i 2))
                  cp (+ (* (- b0 0xE0) 4096) (* (- b1 0x80) 64) (- b2 0x80))]
              (recur (+ i 3) (conj out (code-point->str cp))))

            (and (<= 0xF0 b0 0xF4) (< (+ i 3) n))
            (let [b1 (nth bs (inc i))
                  b2 (nth bs (+ i 2))
                  b3 (nth bs (+ i 3))
                  cp (+ (* (- b0 0xF0) 262144) (* (- b1 0x80) 4096)
                        (* (- b2 0x80) 64) (- b3 0x80))]
              (recur (+ i 4) (conj out (code-point->str cp))))

            :else nil))))))


;; =============================================================================
;; Collision-Free, Type-Preserving Reversible Identity Encoding
;; =============================================================================

(defn valid-target-id?
  "True if `id` is an admissible non-nil semantic identity (keyword, non-empty
   string, symbol, finite integer, or non-empty vector)."
  [id]
  (or (keyword? id)
      (and (string? id) (not (str/blank? id)))
      (symbol? id)
      (numeric/safe-int? id)
      (and (vector? id) (seq id))))


(defn encode-target-id
  "Bijective, type-preserving canonical encoding of a semantic target identity.
   Distinguishes keywords (`k:`), strings (`s:`), symbols (`y:`), integers (`n:`),
   and compound EDN values (`e:`)."
  [id]
  (cond
    (nil? id) nil
    (keyword? id) (if-let [ns-part (namespace id)]
                    (str "k:" ns-part "/" (name id))
                    (str "k:" (name id)))
    (string? id) (str "s:" id)
    (symbol? id) (if-let [ns-part (namespace id)]
                   (str "y:" ns-part "/" (name id))
                   (str "y:" (name id)))
    (numeric/safe-int? id) (str "n:" id)
    :else (str "e:" (pr-str id))))


(defn decode-target-id
  "Exact inverse of `encode-target-id`. Returns nil on malformed input."
  [encoded]
  (when (and (string? encoded) (>= (count encoded) 2) (= \: (nth encoded 1)))
    (let [tag (nth encoded 0)
          body (subs encoded 2)]
      (case tag
        \s body
        \k (if (str/includes? body "/")
             (let [[ns-part n-part] (str/split body #"/" 2)]
               (keyword ns-part n-part))
             (keyword body))
        \y (if (str/includes? body "/")
             (let [[ns-part n-part] (str/split body #"/" 2)]
               (symbol ns-part n-part))
             (symbol body))
        \n (try
             (let [v (edn/read-string body)]
               (when (integer? v) v))
             (catch #?(:cljd Object :jolt Exception :cljs :default :clj Throwable) _
               nil))
        \e (try
             (edn/read-string body)
             (catch #?(:cljd Object :jolt Exception :cljs :default :clj Throwable) _
               nil))
        nil))))


(defn encode-dom-key
  "Reversible, collision-free DOM id fragment derived from typed `id`.
   Literal characters are strictly `[A-Za-z0-9-]`; all other UTF-8 bytes
   (including `_`, `:`, `/`) are hex-escaped as `_XX`."
  [id]
  (let [typed (or (encode-target-id id) "e:nil")]
    (apply str
           (map (fn [cp]
                  (or (get dom-key-literal-chars cp)
                      (apply str (map #(str "_" (byte->hex %))
                                      (code-point->utf8-bytes cp)))))
                (host-text/code-points typed)))))


(defn decode-dom-key
  "Exact inverse of `encode-dom-key`, returning the original typed identity."
  [dom-key]
  (when (string? dom-key)
    (let [cps (host-text/code-points dom-key)
          n (count cps)
          bs (loop [i 0
                    acc []]
               (if (>= i n)
                 acc
                 (let [cp (nth cps i)]
                   (if (= cp 0x5F) ; '_'
                     (if (< (+ i 2) n)
                       (let [hi (get hex-values (nth cps (inc i)))
                             lo (get hex-values (nth cps (+ i 2)))]
                         (when (and hi lo)
                           (recur (+ i 3) (conj acc (+ (* hi 16) lo)))))
                       nil)
                     (recur (inc i) (into acc (code-point->utf8-bytes cp)))))))]
      (when bs
        (when-let [typed (utf8-bytes->string bs)]
          (decode-target-id typed))))))


(defn- occurrence-str
  [occ]
  (cond
    (nil? occ) ""
    (string? occ) occ
    (keyword? occ) (if-let [ns-part (namespace occ)]
                     (str ns-part "/" (name occ))
                     (name occ))
    :else (str occ)))


;; =============================================================================
;; 4-Boundary Context Escaping, Validation & Multiline SSE Framing
;; =============================================================================

;; Boundary 1: HTML Text & Attribute Escaping

(defn escape-html
  "Escape HTML special characters for text nodes and quoted attribute values."
  [s]
  (let [text (str s)]
    (-> text
        (str/replace "&" "&amp;")
        (str/replace "<" "&lt;")
        (str/replace ">" "&gt;")
        (str/replace "\"" "&quot;")
        (str/replace "'" "&#39;"))))


;; Boundary 2: URL Percent-Encoding/Decoding & Scheme Allowlist

(defn percent-encode
  "RFC 3986 UTF-8 percent-encoding for dynamic URL segments and query params."
  [s]
  (let [text (str s)]
    (apply str
           (map (fn [cp]
                  (or (get rfc3986-unreserved cp)
                      (apply str (map #(str "%" (byte->hex %))
                                      (code-point->utf8-bytes cp)))))
                (host-text/code-points text)))))


(defn percent-decode
  "Exact inverse of `percent-encode` for UTF-8 percent-encoded URL components."
  [s]
  (when (string? s)
    (let [cps (host-text/code-points s)
          n (count cps)
          bs (loop [i 0
                    acc []]
               (if (>= i n)
                 acc
                 (let [cp (nth cps i)]
                   (if (= cp 0x25) ; '%'
                     (if (< (+ i 2) n)
                       (let [hi (get hex-values (nth cps (inc i)))
                             lo (get hex-values (nth cps (+ i 2)))]
                         (when (and hi lo)
                           (recur (+ i 3) (conj acc (+ (* hi 16) lo)))))
                       nil)
                     (recur (inc i) (into acc (code-point->utf8-bytes cp)))))))]
      (when bs
        (utf8-bytes->string bs)))))


(defn action-url
  "Build canonical Datastar action URL:
   /k/<pct-occurrence>?action=<pct-encoded-target-id> (with optional &obs=<kind>)."
  ([occurrence node-id]
   (action-url occurrence node-id nil))
  ([occurrence node-id obs-kind]
   (let [base (str "/k/" (percent-encode (occurrence-str occurrence))
                   "?action=" (percent-encode (or (encode-target-id node-id) "")))]
     (if (some? obs-kind)
       (str base "&obs=" (percent-encode (if (keyword? obs-kind) (name obs-kind) (str obs-kind))))
       base))))


(defn decode-action-url
  "Decode an action/observation URL produced by `action-url` back into
   {:occurrence str :node-id typed-id :obs str-or-nil}."
  [url]
  (when (and (string? url) (str/starts-with? url "/k/"))
    (let [rest-str (subs url 3)
          [occ-part query-part] (str/split rest-str #"\?" 2)]
      (when (some? query-part)
        (let [params (into {}
                           (keep (fn [pair]
                                   (let [[k v] (str/split pair #"=" 2)]
                                     (when (and k v) [k (percent-decode v)]))))
                           (str/split query-part #"&"))]
          {:occurrence (percent-decode occ-part)
           :node-id (decode-target-id (get params "action"))
           :obs (get params "obs")})))))


(defn- contains-ascii-control?
  [s]
  (boolean (some (fn [cp] (or (< cp 0x20) (= cp 0x7F)))
                 (host-text/code-points s))))


(defn- valid-http-authority?
  "Check that an http(s):// URL has a non-empty authority without backslashes."
  [url scheme-len]
  (let [after-scheme (subs url scheme-len)
        authority (first (str/split after-scheme #"[/?#]" 2))]
    (and (not (str/blank? authority))
         (not (str/includes? authority "\\"))
         (not (str/includes? authority " ")))))


(defn sanitize-url
  "Validate navigation/media URL against the explicit allowlist
   (http:, https:, and single-leading-slash relative / paths).
   Rejects ASCII controls on the raw input BEFORE trimming and rejects
   authority-changing backslashes (e.g. `/\\evil.com`).
   Returns {:ok? true :url s} or {:ok? false :diagnostic {...}}."
  ([url] (sanitize-url url nil nil))
  ([url node-id path]
   (let [fail (fn []
                {:ok? false
                 :diagnostic {:severity :warning
                              :code :yang.html/disallowed-url-scheme
                              :url url
                              :node-id node-id
                              :path path}})]
     (cond
       (not (string? url)) (fail)
       ;; Reject ANY ASCII control char (0x00-0x1F, 0x7F) BEFORE trimming
       (contains-ascii-control? url) (fail)
       :else
       (let [trimmed (str/trim url)]
         (cond
           (str/blank? trimmed) (fail)

           ;; Relative path: must start with single '/', never '//', never contain '\'
           (str/starts-with? trimmed "/")
           (if (or (str/starts-with? trimmed "//")
                   (str/includes? trimmed "\\"))
             (fail)
             {:ok? true :url trimmed})

           :else
           (let [lower (str/lower-case trimmed)]
             (cond
               (and (str/starts-with? lower "http://")
                    (valid-http-authority? trimmed 7))
               {:ok? true :url trimmed}

               (and (str/starts-with? lower "https://")
                    (valid-http-authority? trimmed 8))
               {:ok? true :url trimmed}

               :else (fail)))))))))


;; Boundary 4: Pure JSON Encoding & Multiline SSE Framing

(defn- escape-json-string
  [s]
  (apply str
         (map (fn [cp]
                (case cp
                  0x22 "\\\""
                  0x5C "\\\\"
                  0x08 "\\b"
                  0x0C "\\f"
                  0x0A "\\n"
                  0x0D "\\r"
                  0x09 "\\t"
                  (if (< cp 0x20)
                    (str "\\u00" (byte->hex cp))
                    (code-point->str cp))))
              (host-text/code-points (str s)))))


(defn encode-json
  "Deterministic, portable single-line JSON encoder for Datastar signals."
  [v]
  (cond
    (nil? v) "null"
    (boolean? v) (if v "true" "false")
    (numeric/finite-number? v) (numeric/format-number v)
    (number? v) "null"
    (string? v) (str "\"" (escape-json-string v) "\"")
    (keyword? v) (let [k-str (if-let [ns-part (namespace v)]
                               (str ns-part "/" (name v))
                               (name v))]
                   (str "\"" (escape-json-string k-str) "\""))
    (map? v)
    (let [entries (sort-by (fn [[k _]]
                             (if (keyword? k)
                               (if-let [ns-part (namespace k)]
                                 (str ns-part "/" (name k))
                                 (name k))
                               (str k)))
                           v)]
      (str "{"
           (str/join ","
                     (map (fn [[k val]]
                            (let [k-str (if (keyword? k)
                                          (if-let [ns-part (namespace k)]
                                            (str ns-part "/" (name k))
                                            (name k))
                                          (str k))]
                              (str "\"" (escape-json-string k-str) "\":" (encode-json val))))
                          entries))
           "}"))
    (or (vector? v) (seq? v) (set? v))
    (str "[" (str/join "," (map encode-json v)) "]")
    :else (str "\"" (escape-json-string (str v)) "\"")))


(defn- split-sse-lines
  "Split text on \\r\\n, \\r, and \\n preserving empty lines so no raw CR/LF
   can ever break out of an SSE data: field."
  [s]
  (let [normalized (-> (str s)
                       (str/replace "\r\n" "\n")
                       (str/replace "\r" "\n"))]
    (str/split normalized #"\n" -1)))


(defn format-sse-signals
  "Format a Datastar SSE signals patch frame (strictly single-line JSON)."
  [signals]
  (str "event: datastar-patch-signals\n"
       "data: signals " (encode-json (or signals {})) "\n\n"))


(defn format-sse-patch
  "Format a Datastar multiline SSE patch-elements frame per yang.html.md §3.1:
   splits on \\r\\n, \\r, and \\n so every line is prefixed with `data: elements `.
   Accepts either an HTML string or a render result map `{:html ... :signals ...}`."
  ([html-or-result]
   (format-sse-patch html-or-result nil))
  ([html-or-result opts]
   (let [render-map? (map? html-or-result)
         html (if render-map? (or (:html html-or-result) "") (str html-or-result))
         signals (if render-map? (:signals html-or-result) (:signals opts))
         selector (:selector opts)
         mode (:mode opts)
         lines (split-sse-lines html)
         header (cond-> ["event: datastar-patch-elements"]
                  (and (string? selector) (not (str/blank? selector))
                       (not (re-find #"[\r\n]" selector)))
                  (conj (str "data: selector " selector))
                  (and mode (contains? #{:outer :inner :replace :prepend :append :before :after :remove} mode))
                  (conj (str "data: mode " (name mode))))
         elem-lines (map #(str "data: elements " %) lines)
         elements-frame (str (str/join "\n" (concat header elem-lines)) "\n\n")]
     (if (and (map? signals) (seq signals))
       (str elements-frame (format-sse-signals signals))
       elements-frame))))


(defn sse-head-effect
  "Pure `:http/head` effect for opening an SSE exchange (emitted once per exchange)."
  [exchange]
  {:http/exchange exchange
   :http/effect :http/head
   :http/status 200
   :http/headers {"content-type" "text/event-stream"
                  "cache-control" "no-cache"}})
