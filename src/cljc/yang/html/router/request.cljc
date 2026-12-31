(ns yang.html.router.request
  "Pure request primitives for `yang.html.router` (`html-2`): portable RFC 8259
   JSON & pre-validated safe EDN readers, strict typed target decoding,
   `dao.stream.http` request-map normalization, and signal/body byte bounds.

   Pure, portable `.cljc` (CLJ, CLJS, CLJD, Jolt) leaf namespace: requires
   nothing from `yang.html.router` or `yang.html.router.ingress`.
   - Zero `atom`, `volatile!`, `array-map`, callbacks, or blocking socket I/O.
   - Zero dependency on `dao.postgraphics`, `yang.postgraphics.*`,
     `dao.nao.wgpu`, or HTTP socket/wire libraries.
   - Total functions: malformed, oversized, forged, or header-injected inputs
     return deterministic error codes and zero signals, never throwing.

   Specification authorities:
   - docs/design/yang.html.md (`html-2` gate, §3.1, §3.2)

   Public surface: exactly 9 `defn`s (`parse-json`, `parse-edn-map`,
   `decode-target-id-strict`, `decode-signals-strict`, `normalize-request`,
   `split-path-and-query`, `contains-ascii-control?`, `finite-number?`,
   `code-point->str`) plus the shared `default-max-body-bytes` bound; every
   other parser helper stays private (`defn-`)."
  (:require [clojure.string :as str]
            [dao.host.bytes :as host-bytes]
            [dao.host.text :as host-text]
            [yang.html.wire :as wire]
            #?(:cljd [clojure.edn :as edn]
               :jolt [clojure.edn :as edn]
               :cljs [cljs.reader :as edn]
               :clj  [clojure.edn :as edn])))


;; =============================================================================
;; Constants & Portable Numeric / Character Helpers
;; =============================================================================


(def default-max-body-bytes
  "Shared default cap (`65536` bytes) for request-body / query-signal size.
   Referenced from `yang.html.router` (`router -> request`)."
  65536)


(def ^:private default-max-target-bytes 4096)


(def ^:private max-json-depth 64)
(def ^:private max-edn-depth 64)


(def ^:private hex-digits
  (into {}
        (concat
          (map vector (host-text/code-points "0123456789") (range 10))
          (map vector (host-text/code-points "ABCDEF") (range 10 16))
          (map vector (host-text/code-points "abcdef") (range 10 16)))))


(defn finite-number?
  [x]
  (and (number? x)
       (let [d (double x)
             diff (- d d)]
         (and (== diff diff) (zero? diff)))))


(defn code-point->str
  [cp]
  (if (<= cp 0xFFFF)
    (host-text/units->string [cp])
    (let [u (- cp 0x10000)]
      (host-text/units->string [(+ 0xD800 (quot u 0x400))
                                (+ 0xDC00 (mod u 0x400))]))))


(defn contains-ascii-control?
  "True if string `s` contains any ASCII control char (0x00-0x1F or 0x7F)."
  [s]
  (and (string? s)
       (boolean (some (fn [cp] (or (< cp 0x20) (= cp 0x7F)))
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
      (= cp 0x28) (= cp 0x29) ; ( )
      (= cp 0x5B) (= cp 0x5D) ; [ ]
      (= cp 0x7B) (= cp 0x7D) ; { }
      (= cp 0x22)            ; "
      (= cp 0x3B)))          ; ;


(defn- skip-edn-ws-and-comments
  [cps n i]
  (loop [idx i]
    (cond
      (>= idx n) idx
      (edn-ws? (nth cps idx)) (recur (inc idx))
      (= 0x3B (nth cps idx)) ; ';' comment until LF/CR/EOF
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
   `(= raw (wire/encode-target-id decoded))`. Returns decoded ID or `nil`."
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
        (let [decoded (wire/decode-target-id raw)]
          (when (and (wire/valid-target-id? decoded)
                     (= raw (wire/encode-target-id decoded)))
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


(defn split-path-and-query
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


(defn normalize-request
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
                        dk (wire/percent-decode rk)
                        dv (if (some? rv) (wire/percent-decode rv) "")]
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
