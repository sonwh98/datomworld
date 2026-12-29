(ns yang.html
  "Peer View B compiler of dao.gui (docs/design/yang.html.md).

   Pure, portable .cljc (CLJ, CLJS, CLJD, Jolt) outbound lowering from
   canonical semantic dao.gui trees/snapshots to deterministic semantic
   HTML5/ARIA fragments, validated CSS pseudo-class rules, Datastar SSE
   patches, and structural scoped focus models.

   Pure-compiler vs html-2 browser-edge boundary:
   - `yang.html` is 100% pure data-in / data-out (zero I/O, zero sockets,
     zero DOM mutation, zero host callbacks).
   - Declarative policy attributes (`inert`, `aria-hidden`, `data-dao-focus-target`,
     `data-dao-focus-scope`, `data-dao-focus-trap`, `data-dao-consumes-keys`,
     `data-dao-scroll-anchor`, `data-dao-obs-*`) and structured `:signals`
     (`daoFocusId`, `daoFocusOrder`, `daoActiveTrap`, `daoScrollCorrections`)
     form the explicit contract consumed by the `html-2` browser/router edge.

   Negative contract (yang.html.md §2):
   - Zero dependency on dao.postgraphics, yang.postgraphics.*, dao.nao.wgpu,
     or sockets/TCP/HTTP wire I/O.
   - Zero application state, business logic, callbacks, or mutable state.
   - Total function: render never throws on unsupported or malformed inputs."
  (:require [clojure.string :as str]
            [dao.host.text :as host-text]
            #?(:cljd [clojure.edn :as edn]
               :jolt [clojure.edn :as edn]
               :cljs [cljs.reader :as edn]
               :clj  [clojure.edn :as edn])))


;; =============================================================================
;; Constants & Portable Numeric / Encoding Helpers
;; =============================================================================

(def ^:private safe-int-min -9007199254740991)
(def ^:private safe-int-max 9007199254740991)
(def ^:private max-layout-number 1.0e9)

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

(def ^:private void-elements
  #{"area" "base" "br" "col" "embed" "hr" "img" "input"
    "link" "meta" "param" "source" "track" "wbr"})

(def ^:private allowed-input-types
  #{:text :email :password :search :tel :url :number})

(def ^:private allowed-scroll-axes
  #{:x :y :free :both})

(def ^:private gpu-only-tags
  #{:gui/viewport-3d :gui/diegetic-3d :gui/world-anchor :gui/foreign-surface})

(def ^:private overlay-base-z-index 1000)


(defn- finite-number?
  [x]
  (and (number? x)
       (let [d (double x)
             diff (- d d)]
         (and (== diff diff) (zero? diff)))))


(defn- layout-number?
  "Finite number within the portable safe layout range [-1e9 .. 1e9]."
  [x]
  (and (finite-number? x)
       (let [d (double x)]
         (<= (- max-layout-number) d max-layout-number))))


(defn- safe-int?
  [x]
  (and (integer? x) (<= safe-int-min x safe-int-max)))


(defn- floor-long
  "Portable floor to integer for values already guarded within safe-int range."
  [x]
  (let [d (double x)
        clamped (max (double safe-int-min) (min (double safe-int-max) d))
        l (long clamped)]
    (if (< clamped l) (dec l) l)))


(defn- ceil-long
  "Portable ceil to integer for values already guarded within safe-int range."
  [x]
  (let [d (double x)
        clamped (max (double safe-int-min) (min (double safe-int-max) d))
        l (long clamped)]
    (if (> clamped l) (inc l) l)))


(defn- code-point->str
  "Portable Unicode scalar -> string via dao.host.text/units->string."
  [cp]
  (if (<= cp 0xFFFF)
    (host-text/units->string [cp])
    (let [u (- cp 0x10000)]
      (host-text/units->string [(+ 0xD800 (quot u 0x400))
                                (+ 0xDC00 (mod u 0x400))]))))


(defn- format-number
  "Deterministic cross-host numeric formatting guarded against long overflow."
  [n]
  (cond
    (integer? n) (str n)
    (finite-number? n)
    (let [d (double n)]
      (if (<= (double safe-int-min) d (double safe-int-max))
        (let [l (long d)]
          (if (== d l) (str l) (str d)))
        (str d)))
    :else "0"))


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
      (safe-int? id)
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
    (safe-int? id) (str "n:" id)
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
                   (if (= cp 0x5F) ;; '_'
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
                   (if (= cp 0x25) ;; '%'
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


;; Boundary 3: Validated CSS Property/Value Tokens (Dart/JS/JVM/Jolt Safe Regexes)

(def ^:private allowed-css-properties
  #{"display" "flex-direction" "flex-wrap" "gap" "row-gap" "column-gap"
    "justify-content" "align-items" "align-self" "justify-items" "justify-self"
    "flex" "flex-grow" "flex-shrink" "flex-basis"
    "grid-template-columns" "grid-template-rows" "grid-column" "grid-row" "grid-area"
    "position" "top" "right" "bottom" "left" "inset" "z-index"
    "min-width" "max-width" "min-height" "max-height" "width" "height"
    "padding" "margin" "aspect-ratio"
    "overflow" "overflow-x" "overflow-y" "object-fit"
    "font-family" "font-size" "font-weight" "font-style" "line-height"
    "color" "background-color" "border" "border-color" "border-width"
    "border-style" "border-radius" "box-shadow" "backdrop-filter"
    "mix-blend-mode" "text-decoration" "text-align" "opacity" "cursor"
    "visibility" "pointer-events" "transform"})

(def ^:private named-css-colors
  #{"transparent" "currentcolor" "inherit"
    "black" "white" "gray" "grey" "silver" "red" "green" "blue"
    "yellow" "orange" "purple" "pink" "cyan" "magenta" "navy" "teal"
    "maroon" "olive" "lime" "aqua" "fuchsia" "indigo" "violet" "gold"
    "coral" "salmon" "crimson" "ivory" "beige" "brown" "tan" "khaki"
    "slateblue" "slategray" "steelblue" "tomato" "turquoise"})

(def ^:private css-enum-values
  {"display" #{"flex" "inline-flex" "grid" "inline-grid" "block" "inline-block" "inline" "none" "table" "contents"}
   "flex-direction" #{"row" "row-reverse" "column" "column-reverse"}
   "flex-wrap" #{"wrap" "nowrap" "wrap-reverse"}
   "justify-content" #{"flex-start" "flex-end" "center" "space-between" "space-around" "space-evenly" "start" "end"}
   "align-items" #{"flex-start" "flex-end" "center" "stretch" "baseline" "start" "end"}
   "align-self" #{"auto" "flex-start" "flex-end" "center" "stretch" "baseline" "start" "end"}
   "justify-items" #{"start" "end" "center" "stretch"}
   "justify-self" #{"auto" "start" "end" "center" "stretch"}
   "position" #{"static" "relative" "absolute" "fixed" "sticky"}
   "overflow" #{"visible" "hidden" "clip" "scroll" "auto"}
   "overflow-x" #{"visible" "hidden" "clip" "scroll" "auto"}
   "overflow-y" #{"visible" "hidden" "clip" "scroll" "auto"}
   "object-fit" #{"contain" "cover" "fill" "none" "scale-down"}
   "font-style" #{"normal" "italic" "oblique"}
   "text-decoration" #{"none" "underline" "line-through" "overline"}
   "text-align" #{"left" "right" "center" "justify" "start" "end"}
   "visibility" #{"visible" "hidden" "collapse"}
   "pointer-events" #{"auto" "none"}
   "border-style" #{"none" "solid" "dashed" "dotted" "double"}
   "mix-blend-mode" #{"normal" "multiply" "screen" "overlay" "darken" "lighten"
                      "color-dodge" "color-burn" "hard-light" "soft-light"
                      "difference" "exclusion" "hue" "saturation" "color" "luminosity"}
   "cursor" #{"auto" "default" "none" "pointer" "text" "move" "grab" "grabbing"
              "not-allowed" "wait" "progress" "crosshair" "help"
              "ew-resize" "ns-resize" "nesw-resize" "nwse-resize"
              "col-resize" "row-resize" "zoom-in" "zoom-out"}})

(def ^:private intrinsic-size-keywords
  #{:fit-content :min-content :max-content :auto})

;; Flag-free regex (portable across Dart RegExp, JS RegExp, JVM Pattern, Jolt).
;; Always applied to lowercased string in `css-unsafe-string?`.
(def ^:private css-forbidden-pattern
  #"[;{}<>\\]|/\*|\*/|url\s*\(|expression\s*\(|@import|behavior\s*:|-moz-binding|javascript\s*:|[\u0000-\u001F\u007F]")

(def ^:private hex-color-pattern
  #"^#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{4}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")

(def ^:private rgb-color-pattern
  #"^rgba?\(\s*\d{1,3}%?\s*,\s*\d{1,3}%?\s*,\s*\d{1,3}%?(?:\s*,\s*(?:0|1|0?\.\d+))?\s*\)$")

(def ^:private hsl-color-pattern
  #"^hsla?\(\s*\d{1,3}(?:\.\d+)?(?:deg)?\s*,\s*\d{1,3}(?:\.\d+)?%\s*,\s*\d{1,3}(?:\.\d+)?%(?:\s*,\s*(?:0|1|0?\.\d+))?\s*\)$")

(def ^:private safe-font-family-pattern
  #"^[A-Za-z0-9_ ,'-]+$")

(def ^:private safe-length-pattern
  #"^-?(?:\d+(?:\.\d+)?|\.\d+)(?:px|%|em|rem|vh|vw|fr|ch)?$")


(defn- css-unsafe-string?
  [s]
  (or (not (string? s))
      (boolean (re-find css-forbidden-pattern (str/lower-case s)))))


(defn- format-rgba-vec
  "Convert a dao.gui RGBA vector [r g b] or [r g b a] (0..1 floats or 0..255) into CSS rgb/rgba."
  [v]
  (when (and (vector? v)
             (or (= 3 (count v)) (= 4 (count v)))
             (every? finite-number? v))
    (let [chan (fn [c]
                 (let [cv (double c)]
                   (when (and (<= 0.0 cv) (<= cv 255.0))
                     (if (<= cv 1.0)
                       (long (+ 0.5 (* cv 255.0)))
                       (long (+ 0.5 cv))))))
          r (chan (nth v 0))
          g (chan (nth v 1))
          b (chan (nth v 2))
          a (if (= 4 (count v)) (double (nth v 3)) 1.0)]
      (when (and r g b (<= 0.0 a 1.0))
        (if (= 4 (count v))
          (str "rgba(" r ", " g ", " b ", " (format-number a) ")")
          (str "rgb(" r ", " g ", " b ")"))))))


(defn- validate-color
  [v]
  (cond
    (vector? v) (format-rgba-vec v)
    (keyword? v) (let [s (str/lower-case (name v))]
                   (when (contains? named-css-colors s) s))
    (string? v) (let [trimmed (str/trim v)]
                  (when (and (not (css-unsafe-string? trimmed))
                             (or (re-matches hex-color-pattern trimmed)
                                 (re-matches rgb-color-pattern trimmed)
                                 (re-matches hsl-color-pattern trimmed)
                                 (contains? named-css-colors (str/lower-case trimmed))))
                    trimmed))
    :else nil))


(defn- validate-dimension
  ([v] (validate-dimension v false))
  ([v allow-negative?]
   (cond
     (layout-number? v)
     (when (or allow-negative? (>= (double v) 0.0))
       (str (format-number v) "px"))

     (keyword? v)
     (when (contains? intrinsic-size-keywords v)
       (name v))

     (string? v)
     (let [trimmed (str/trim v)]
       (when (and (not (css-unsafe-string? trimmed))
                  (or (contains? #{"auto" "fit-content" "min-content" "max-content"} trimmed)
                      (and (re-matches safe-length-pattern trimmed)
                           (or allow-negative? (not (str/starts-with? trimmed "-"))))))
         trimmed))

     :else nil)))


(defn- validate-font-weight
  [v]
  (cond
    (and (integer? v) (<= 1 v 1000)) (str v)
    (keyword? v) (case v
                   :thin "100"
                   :extra-light "200"
                   :light "300"
                   :normal "400"
                   :regular "400"
                   :medium "500"
                   :semi-bold "600"
                   :semibold "600"
                   :bold "700"
                   :extra-bold "800"
                   :black "900"
                   nil)
    (string? v) (let [trimmed (str/trim v)]
                  (when (and (not (css-unsafe-string? trimmed))
                             (or (contains? #{"normal" "bold" "bolder" "lighter"} trimmed)
                                 (re-matches #"^[1-9]\d{0,2}$|^1000$" trimmed)))
                    trimmed))
    :else nil))


(defn- validate-aspect-ratio
  [v]
  (cond
    (and (layout-number? v) (pos? (double v)))
    (format-number v)

    (and (vector? v) (= 2 (count v))
         (every? #(and (layout-number? %) (pos? (double %))) v))
    (str (format-number (first v)) " / " (format-number (second v)))

    (string? v)
    (let [trimmed (str/trim v)]
      (when (and (not (css-unsafe-string? trimmed))
                 (or (= "auto" trimmed)
                     (re-matches #"^\d+(?:\.\d+)?(?:\s*/\s*\d+(?:\.\d+)?)?$" trimmed)))
        trimmed))

    :else nil))


(defn validate-css-declaration
  "Validate one CSS property/value pair. Returns {:ok? true :property p :value v :css \"p: v\"}
   or {:ok? false :diagnostic {...}}."
  ([prop value] (validate-css-declaration prop value nil nil))
  ([prop value node-id path]
   (let [prop-name (cond (keyword? prop) (name prop)
                         (string? prop) (str/lower-case (str/trim prop))
                         :else nil)
         fail (fn []
                {:ok? false
                 :diagnostic {:severity :warning
                              :code :yang.html/invalid-style-value
                              :property prop
                              :value value
                              :node-id node-id
                              :path path}})]
     (if-not (and prop-name (contains? allowed-css-properties prop-name))
       (fail)
       (let [validated
             (cond
               (contains? css-enum-values prop-name)
               (let [s (cond (keyword? value) (name value)
                             (string? value) (str/lower-case (str/trim value))
                             :else nil)]
                 (when (and s (contains? (get css-enum-values prop-name) s)) s))

               (contains? #{"color" "background-color" "border-color"} prop-name)
               (validate-color value)

               (contains? #{"width" "height" "min-width" "max-width" "min-height" "max-height"
                            "gap" "row-gap" "column-gap" "font-size" "border-width" "flex-basis"} prop-name)
               (validate-dimension value false)

               (contains? #{"top" "right" "bottom" "left"} prop-name)
               (validate-dimension value true)

               (= "z-index" prop-name)
               (cond
                 (safe-int? value) (str value)
                 (= :auto value) "auto"
                 (= "auto" value) "auto"
                 :else nil)

               (= "opacity" prop-name)
               (when (and (finite-number? value) (<= 0.0 (double value) 1.0))
                 (format-number value))

               (= "flex-grow" prop-name)
               (when (and (layout-number? value) (>= (double value) 0.0))
                 (format-number value))

               (= "flex-shrink" prop-name)
               (when (and (layout-number? value) (>= (double value) 0.0))
                 (format-number value))

               (= "font-weight" prop-name)
               (validate-font-weight value)

               (= "font-family" prop-name)
               (when (and (string? value)
                          (not (str/blank? value))
                          (not (css-unsafe-string? value))
                          (re-matches safe-font-family-pattern (str/trim value)))
                 (str/trim value))

               (= "line-height" prop-name)
               (cond
                 (and (layout-number? value) (pos? (double value))) (format-number value)
                 (string? value) (validate-dimension value false)
                 :else nil)

               (= "aspect-ratio" prop-name)
               (validate-aspect-ratio value)

               (= "padding" prop-name)
               (cond
                 (layout-number? value) (validate-dimension value false)
                 (and (vector? value) (contains? #{1 2 3 4} (count value))
                      (every? #(and (layout-number? %) (>= (double %) 0.0)) value))
                 (str/join " " (map #(str (format-number %) "px") value))
                 (string? value)
                 (let [parts (str/split (str/trim value) #"\s+")]
                   (when (and (<= 1 (count parts) 4)
                              (every? #(validate-dimension % false) parts))
                     (str/join " " parts)))
                 :else nil)

               (= "margin" prop-name)
               (cond
                 (layout-number? value) (validate-dimension value true)
                 (and (vector? value) (contains? #{1 2 3 4} (count value))
                      (every? layout-number? value))
                 (str/join " " (map #(str (format-number %) "px") value))
                 (string? value)
                 (let [parts (str/split (str/trim value) #"\s+")]
                   (when (and (<= 1 (count parts) 4)
                              (every? #(validate-dimension % true) parts))
                     (str/join " " parts)))
                 :else nil)

               (= "border-radius" prop-name)
               (cond
                 (layout-number? value) (validate-dimension value false)
                 (and (vector? value) (contains? #{1 2 4} (count value))
                      (every? #(and (layout-number? %) (>= (double %) 0.0)) value))
                 (str/join " " (map #(str (format-number %) "px") value))
                 (string? value)
                 (let [parts (str/split (str/trim value) #"\s+")]
                   (when (and (<= 1 (count parts) 4)
                              (every? #(validate-dimension % false) parts))
                     (str/join " " parts)))
                 :else nil)

               (contains? #{"flex" "grid-template-columns" "grid-template-rows"
                            "grid-column" "grid-row" "grid-area" "inset" "border"
                            "box-shadow" "backdrop-filter" "transform"} prop-name)
               (when (and (string? value)
                          (not (str/blank? value))
                          (not (css-unsafe-string? value)))
                 (str/trim value))

               :else nil)]
         (if validated
           {:ok? true :property prop-name :value validated :css (str prop-name ": " validated)}
           (fail)))))))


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
    (finite-number? v) (format-number v)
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


;; =============================================================================
;; Immutable Variable-Height Extent Index (O(log N) Balanced Persistent Tree)
;; =============================================================================

(def ^:private default-chunk-size 32)
(def ^:private max-leaf-size default-chunk-size)
(def ^:private max-extent-count 1000000000)
(def ^:private max-extent-tree-depth 64)


(defn- build-extent-tree
  [nodes]
  (let [n (count nodes)]
    (cond
      (zero? n) nil
      (= 1 n) (first nodes)
      :else
      (let [mid (quot n 2)
            l (build-extent-tree (subvec nodes 0 mid))
            r (build-extent-tree (subvec nodes mid n))]
        {:leaf? false
         :count (+ (:count l) (:count r))
         :sum (+ (:sum l) (:sum r))
         :left l
         :right r}))))


(defn- sums-match?
  "True if two finite numbers agree within canonical 1e-6 tolerance."
  [a b]
  (and (layout-number? a)
       (layout-number? b)
       (let [da (double a)
             db (double b)
             diff (if (>= da db) (- da db) (- db da))
             scale (max 1.0 (if (>= da 0.0) da (- da)) (if (>= db 0.0) db (- db)))
             tol (max 1.0e-6 (* 1.0e-9 scale))]
         (<= diff tol))))


(defn- valid-extent-number?
  [x]
  (and (layout-number? x) (pos? (double x))))


(defn- valid-extent-count?
  [c]
  (and (integer? c) (pos? c) (<= c max-extent-count)))


(defn- valid-chunk-size?
  [cs]
  (and (integer? cs) (<= 1 cs max-leaf-size)))


(defn- canonical-extent-index
  [chunk-size cnt total tree]
  {:kind :yang.html/extent-index
   :chunk-size chunk-size
   :count cnt
   :total (double total)
   :tree tree})


(defn- valid-extent-node-shallow?
  "O(1)-per-branch (and O(1)-bounded leaf-local, <= max-leaf-size) structural
   and sum validation of a single extent tree node WITHOUT recursing into descendants.
   Bounds all counts before addition to prevent integer overflow."
  [node]
  (and (map? node)
       (valid-extent-count? (:count node))
       (valid-extent-number? (:sum node))
       (cond
         (true? (:leaf? node))
         (let [exts (:extents node)]
           (and (= 4 (count node))
                (vector? exts)
                (<= 1 (count exts) max-leaf-size)
                (= (:count node) (count exts))
                (every? valid-extent-number? exts)
                (sums-match? (:sum node)
                             (reduce (fn [acc x] (+ acc (double x))) 0.0 exts))))

         (false? (:leaf? node))
         (let [l (:left node)
               r (:right node)]
           (and (= 5 (count node))
                (map? l)
                (map? r)
                (valid-extent-count? (:count l))
                (valid-extent-count? (:count r))
                (valid-extent-number? (:sum l))
                (valid-extent-number? (:sum r))
                (= (:count node) (+ (:count l) (:count r)))
                (sums-match? (:sum node) (+ (double (:sum l)) (double (:sum r))))))

         :else false)))


(defn build-extent-index
  "Build an immutable 100% pure EDN O(log N) balanced persistent chunk-tree
   extent index from a vector/seq of positive row extents (or from `(count, fn)`)."
  ([extents]
   (let [clean (mapv (fn [e]
                       (if (valid-extent-number? e)
                         (double e)
                         32.0))
                     extents)
         n (count clean)
         leaves (vec (map (fn [chunk]
                            (let [v (vec chunk)]
                              {:leaf? true
                               :count (count v)
                               :sum (reduce + 0.0 v)
                               :extents v}))
                          (partition-all default-chunk-size clean)))
         tree (build-extent-tree leaves)
         total (if tree (:sum tree) 0.0)]
     (canonical-extent-index default-chunk-size n total tree)))
  ([item-count extent-fn]
   (let [n (if (and (integer? item-count) (pos? item-count))
             (min item-count 1000000)
             0)]
     (build-extent-index (mapv #(extent-fn %) (range n))))))


(defn- validate-and-canonicalize-tree
  "Recursively validate every node in `node` (bounded by `max-extent-tree-depth`)
   via `valid-extent-node-shallow?` and return a canonical pure-EDN tree map
   (or nil if any node anywhere in the tree is malformed or has non-canonical keys)."
  [node depth]
  (when (and (<= depth max-extent-tree-depth)
             (valid-extent-node-shallow? node))
    (if (true? (:leaf? node))
      {:leaf? true
       :count (:count node)
       :sum (double (:sum node))
       :extents (mapv double (:extents node))}
      (when-let [l (validate-and-canonicalize-tree (:left node) (inc depth))]
        (when-let [r (validate-and-canonicalize-tree (:right node) (inc depth))]
          {:leaf? false
           :count (:count node)
           :sum (double (:sum node))
           :left l
           :right r})))))


(defn- admit-extent-index-root
  "O(1) root validation of a pre-built `:yang.html/extent-index` map (bounded
   counts, bounded leaf size <= max-leaf-size, canonical 5-key envelope)."
  [idx]
  (when (and (map? idx) (= :yang.html/extent-index (:kind idx)))
    (let [tree (:tree idx)
          cs (if (contains? idx :chunk-size) (:chunk-size idx) default-chunk-size)]
      (when (and (valid-chunk-size? cs)
                 (valid-extent-count? (:count idx))
                 (valid-extent-number? (:total idx))
                 (valid-extent-node-shallow? tree)
                 (= (:count idx) (:count tree))
                 (sums-match? (:total idx) (:sum tree)))
        (canonical-extent-index cs (:count idx) (:total idx) tree)))))


(defn admit-extent-index
  "Admit and canonicalize a supplied extent index at the raw-input boundary into
   a 100% pure EDN canonical 5-key O(log N) balanced tree `:yang.html/extent-index`,
   or return nil if any node anywhere in the tree is malformed or non-canonical.
   - Pre-built `:yang.html/extent-index` maps undergo O(1) root checks followed
     by full-tree validation and canonicalization (`validate-and-canonicalize-tree`),
     guaranteeing zero extra/non-EDN keys in untouched subtrees.
   - Raw `:extents` or `:positions` maps are validated and built into a canonical
     balanced tree ONCE."
  [idx]
  (when (map? idx)
    (cond
      (= :yang.html/extent-index (:kind idx))
      (when-let [root-ok (admit-extent-index-root idx)]
        (when-let [clean-tree (validate-and-canonicalize-tree (:tree root-ok) 0)]
          (canonical-extent-index (:chunk-size root-ok)
                                  (:count root-ok)
                                  (:total root-ok)
                                  clean-tree)))

      (vector? (:extents idx))
      (let [exts (:extents idx)
            n (count exts)]
        (when (and (valid-extent-count? n)
                   (every? valid-extent-number? exts)
                   (or (not (contains? idx :count))
                       (and (integer? (:count idx)) (= n (:count idx)))))
          (let [built (build-extent-index exts)]
            (when (or (not (contains? idx :total))
                      (sums-match? (:total idx) (:total built)))
              built))))

      (vector? (:positions idx))
      (let [pos-vec (:positions idx)
            m (count pos-vec)]
        (when (and (>= m 2)
                   (valid-extent-count? (dec m))
                   (every? #(and (layout-number? %) (>= (double %) 0.0)) pos-vec)
                   (or (not (contains? idx :count))
                       (and (integer? (:count idx)) (= (dec m) (:count idx)))))
          (let [deltas (mapv (fn [i]
                               (- (double (nth pos-vec (inc i)))
                                  (double (nth pos-vec i))))
                             (range (dec m)))]
            (when (every? pos? deltas)
              (let [built (build-extent-index deltas)]
                (when (or (not (contains? idx :total))
                          (sums-match? (:total idx) (:total built)))
                  built))))))

      :else nil)))


(defn- admit-extent-index-warm
  "Internal warm-path admission for O(log N + V + overscan) rendering and point
   queries. Pre-built `:yang.html/extent-index` maps undergo O(1) root validation
   only (relying on O(1)-per-visited-node traversal guards); raw `:extents` or
   `:positions` maps delegate once to `admit-extent-index`."
  [idx]
  (when (map? idx)
    (if (= :yang.html/extent-index (:kind idx))
      (admit-extent-index-root idx)
      (admit-extent-index idx))))


(defn- tree-update-extent
  [node i new-e depth]
  (if (or (> depth max-extent-tree-depth)
          (not (valid-extent-node-shallow? node)))
    ::malformed
    (if (:leaf? node)
      (if (and (<= 0 i) (< i (:count node)))
        (let [old-e (double (nth (:extents node) i))
              delta (- new-e old-e)
              new-sum (+ (double (:sum node)) delta)]
          (if (valid-extent-number? new-sum)
            {:leaf? true
             :count (:count node)
             :sum new-sum
             :extents (assoc (:extents node) i new-e)}
            ::malformed))
        ::malformed)
      (let [l (:left node)
            r (:right node)
            lc (:count l)]
        (if (< i lc)
          (let [nl (tree-update-extent l i new-e (inc depth))]
            (if (= ::malformed nl)
              ::malformed
              (let [new-sum (+ (double (:sum nl)) (double (:sum r)))]
                (if (valid-extent-number? new-sum)
                  {:leaf? false
                   :count (:count node)
                   :sum new-sum
                   :left nl
                   :right r}
                  ::malformed))))
          (let [nr (tree-update-extent r (- i lc) new-e (inc depth))]
            (if (= ::malformed nr)
              ::malformed
              (let [new-sum (+ (double (:sum l)) (double (:sum nr)))]
                (if (valid-extent-number? new-sum)
                  {:leaf? false
                   :count (:count node)
                   :sum new-sum
                   :left l
                   :right nr}
                  ::malformed)))))))))


(defn update-extent-index
  "Immutably update the extent of row `row-index` after full-tree canonical
   admission, returning a canonical 5-key pure EDN `:yang.html/extent-index`
   map or `nil` if `idx` is invalid/non-canonical."
  [idx row-index new-extent]
  (when-let [admitted (admit-extent-index idx)]
    (if (and (integer? row-index)
             (<= 0 row-index)
             (< row-index (:count admitted))
             (valid-extent-number? new-extent))
      (let [new-tree (tree-update-extent (:tree admitted) row-index (double new-extent) 0)]
        (when-not (= ::malformed new-tree)
          (canonical-extent-index (:chunk-size admitted)
                                  (:count admitted)
                                  (:sum new-tree)
                                  new-tree)))
      admitted)))


(defn- tree-get-extent
  [node i]
  (loop [cur node
         rem-i i
         depth 0]
    (cond
      (or (> depth max-extent-tree-depth)
          (not (valid-extent-node-shallow? cur)))
      ::malformed

      (:leaf? cur)
      (if (and (<= 0 rem-i) (< rem-i (:count cur)))
        (double (nth (:extents cur) rem-i))
        ::malformed)

      :else
      (let [l (:left cur)
            lc (:count l)]
        (if (< rem-i lc)
          (recur l rem-i (inc depth))
          (recur (:right cur) (- rem-i lc) (inc depth)))))))


(defn- extent-index-get*
  "Internal O(log N) extent lookup on an already-admitted index (returns ::malformed on corrupted path)."
  [admitted i]
  (when (and (integer? i) (<= 0 i) (< i (:count admitted)))
    (tree-get-extent (:tree admitted) i)))


(defn extent-index-get
  "Return the extent of row `i` in `idx` in O(log N), or nil if out of range or malformed."
  [idx i]
  (when-let [admitted (admit-extent-index-warm idx)]
    (let [v (extent-index-get* admitted i)]
      (when-not (= ::malformed v)
        v))))


(defn- tree-prefix-offset
  [node i]
  (loop [cur node
         rem-i i
         acc 0.0
         depth 0]
    (cond
      (or (> depth max-extent-tree-depth)
          (not (valid-extent-node-shallow? cur)))
      ::malformed

      (zero? rem-i) acc
      (>= rem-i (:count cur)) (+ acc (double (:sum cur)))

      (:leaf? cur)
      (+ acc (reduce (fn [s x] (+ s (double x))) 0.0 (subvec (:extents cur) 0 rem-i)))

      :else
      (let [l (:left cur)
            lc (:count l)]
        (if (< rem-i lc)
          (recur l rem-i acc (inc depth))
          (recur (:right cur) (- rem-i lc) (+ acc (double (:sum l))) (inc depth)))))))


(defn- extent-index-offset*
  "Internal O(log N) prefix offset on an already-admitted index (returns ::malformed on corrupted path)."
  [admitted i]
  (let [n (:count admitted)
        clamped (max 0 (min n (if (integer? i) i 0)))]
    (if (= clamped n)
      (double (:total admitted))
      (tree-prefix-offset (:tree admitted) clamped))))


(defn extent-index-offset
  "Return the prefix scroll offset of row `i` in `idx` in O(log N)."
  [idx i]
  (if-let [admitted (admit-extent-index-warm idx)]
    (let [v (extent-index-offset* admitted i)]
      (if (= ::malformed v) 0.0 v))
    0.0))


(defn- tree-find-offset
  [node off]
  (loop [cur node
         rem-off (double off)
         row-base 0
         depth 0]
    (cond
      (or (> depth max-extent-tree-depth)
          (not (valid-extent-node-shallow? cur)))
      ::malformed

      (:leaf? cur)
      (let [exts (:extents cur)
            m (count exts)]
        (loop [li 0
               acc 0.0]
          (if (>= li m)
            (+ row-base m)
            (let [nxt (+ acc (double (nth exts li)))]
              (if (> nxt rem-off)
                (+ row-base li)
                (recur (inc li) nxt))))))

      :else
      (let [l (:left cur)
            ls (double (:sum l))]
        (if (> ls rem-off)
          (recur l rem-off row-base (inc depth))
          (recur (:right cur) (- rem-off ls) (+ row-base (:count l)) (inc depth)))))))


(defn- extent-index-find*
  "Internal O(log N) offset search on an already-admitted index (returns ::malformed on corrupted path)."
  [admitted target-offset]
  (let [n (:count admitted)
        off (max 0.0 (double (if (finite-number? target-offset) target-offset 0.0)))]
    (if (>= off (double (:total admitted)))
      n
      (tree-find-offset (:tree admitted) off))))


(defn extent-index-find
  "Find the first row index `i` whose end offset `offset(i+1) > target-offset` in O(log N)."
  [idx target-offset]
  (if-let [admitted (admit-extent-index-warm idx)]
    (let [v (extent-index-find* admitted target-offset)]
      (if (= ::malformed v) 0 v))
    0))


(defn- tree-collect-range
  "Single seek-and-enumerate traversal collecting extents in `[lo, hi)` across
   adjacent leaves in O(log N + (hi - lo)) with O(1)-per-node validation."
  [node lo hi acc depth]
  (cond
    (>= lo hi) acc

    (or (> depth max-extent-tree-depth)
        (not (valid-extent-node-shallow? node)))
    ::malformed

    (:leaf? node)
    (let [c (:count node)
          s (max 0 lo)
          e (min c hi)]
      (if (< s e)
        (reduce (fn [v x] (conj v (double x))) acc (subvec (:extents node) s e))
        acc))

    :else
    (let [l (:left node)
          lc (:count l)
          acc1 (if (< lo lc)
                 (tree-collect-range l lo (min hi lc) acc (inc depth))
                 acc)]
      (if (= ::malformed acc1)
        ::malformed
        (if (> hi lc)
          (tree-collect-range (:right node) (max 0 (- lo lc)) (- hi lc) acc1 (inc depth))
          acc1)))))


(defn- extent-index-window*
  "Internal O(log N + (end-idx - start-idx)) seek-once window enumeration on
   an already-admitted index (returns ::malformed if any visited node is invalid)."
  [admitted start-idx end-idx]
  (let [n (:count admitted)
        s (max 0 (min n (if (integer? start-idx) start-idx 0)))
        e (max s (min n (if (integer? end-idx) end-idx s)))
        start-off (if (= s n)
                    (double (:total admitted))
                    (tree-prefix-offset (:tree admitted) s))]
    (if (= ::malformed start-off)
      ::malformed
      (let [exts (tree-collect-range (:tree admitted) s e [] 0)]
        (if (= ::malformed exts)
          ::malformed
          (let [win-sum (reduce + 0.0 exts)]
            {:start-offset start-off
             :extents exts
             :end-offset (+ start-off win-sum)}))))))


(defn extent-index-window
  "Seek once and sequentially enumerate row extents in `[start-idx, end-idx)` in
   O(log N + (end-idx - start-idx)). Returns {:start-offset double :extents [...] :end-offset double}."
  [idx start-idx end-idx]
  (if-let [admitted (admit-extent-index-warm idx)]
    (let [w (extent-index-window* admitted start-idx end-idx)]
      (if (= ::malformed w)
        {:start-offset 0.0 :extents [] :end-offset 0.0}
        w))
    {:start-offset 0.0 :extents [] :end-offset 0.0}))


;; =============================================================================
;; Structural Modal Stack & Scoped Focus Total Order (dao.gui.event.v2 §6.2, §8)
;; =============================================================================

(defn focus-order-key
  "Exact dao.gui.event.v2.md §6.2 total order sort key:
   non-nil integer :focus/order ascending (including negative safe ints),
   followed by nil, tie-broken by canonical pr-str of :node-id."
  [{:keys [node-id] order :focus/order}]
  [(if (nil? order) 1 0) (or order 0) (pr-str node-id)])


(defn- compare-focus-entries
  [a b]
  (let [[ra oa na] (focus-order-key a)
        [rb ob nb] (focus-order-key b)
        c1 (compare ra rb)]
    (if-not (zero? c1)
      c1
      (let [c2 (compare oa ob)]
        (if-not (zero? c2)
          c2
          (compare na nb))))))


(defn sort-focus-entries
  "Sort focusable records into exact §6.2 total order, deduplicating by :node-id."
  [entries]
  (let [deduped (second
                  (reduce (fn [[seen acc] entry]
                            (let [id (:node-id entry)]
                              (if (contains? seen id)
                                [seen acc]
                                [(conj seen id) (conj acc entry)])))
                          [#{} []]
                          entries))]
    (vec (map-indexed (fn [idx entry] (assoc entry :rank idx))
                      (sort compare-focus-entries deduped)))))


(defn- prefix-path?
  "True if vector `prefix` is a proper prefix of vector `full`."
  [prefix full]
  (let [pn (count prefix)]
    (and (< pn (count full))
         (= prefix (subvec full 0 pn)))))


(defn- same-or-descendant-path?
  [ancestor-path candidate-path]
  (or (= ancestor-path candidate-path)
      (prefix-path? ancestor-path candidate-path)))


(defn- normalize-hiccup
  [node]
  (let [tag (first node)
        has-attrs? (and (> (count node) 1) (map? (second node)))
        attrs (if has-attrs? (second node) {})
        children (if has-attrs? (subvec node 2) (subvec node 1))]
    [tag attrs children]))


(defn- trap-id-for-node
  [attrs path]
  (let [cr (:focus/cycle-root attrs)
        scope (:focus/scope attrs)
        nid (:node-id attrs)]
    (cond
      (or (keyword? cr) (string? cr)) cr
      (and (true? cr) (valid-target-id? nid)) nid
      (valid-target-id? nid) nid
      (or (keyword? scope) (string? scope)) scope
      :else [:trap path])))


(defn- scan-structural-traps
  "Pure structural pre-scan collecting all active `:focus/trap? true` containers
   in structural traversal order (independent of focusable leaves or :focus/order).
   Traverses sequence children along the exact same paths as `render-node`.
   Empty traps are preserved; nested traps sit above outer traps."
  [node path parent-scope parent-trap-id depth]
  (cond
    (nil? node) []

    (seq? node)
    (vec (mapcat (fn [[idx child]]
                   (scan-structural-traps
                     child (conj path idx)
                     parent-scope parent-trap-id depth))
                 (map-indexed vector node)))

    (or (not (vector? node)) (empty? node) (not (keyword? (first node))))
    []

    :else
    (let [[_ attrs children] (normalize-hiccup node)
          inactive? (or (= false (:visible? attrs))
                        (= false (:managed? attrs))
                        (and (set? (:a11y/states attrs))
                             (contains? (:a11y/states attrs) :disabled)))
          intercept (:event/intercept attrs)
          kbd-blocked? (and (set? intercept)
                            (or (contains? intercept :keyboard)
                                (contains? intercept :all)))]
      (if (or inactive? kbd-blocked?)
        []
        (let [effective-scope (if (contains? attrs :focus/scope)
                                (:focus/scope attrs)
                                parent-scope)
              trap? (true? (:focus/trap? attrs))
              trap-id (when trap? (trap-id-for-node attrs path))
              next-trap-id (or trap-id parent-trap-id)
              next-depth (if trap? (inc depth) depth)
              self-trap (when trap?
                          [{:id trap-id
                            :node-id (:node-id attrs)
                            :scope effective-scope
                            :path path
                            :depth next-depth
                            :precedence (if (integer? (:op/precedence attrs))
                                          (:op/precedence attrs)
                                          0)
                            :restore-id (:focus/restore-id attrs)
                            :parent-trap-id parent-trap-id
                            :parent-scope parent-scope}])
              child-traps (vec (mapcat (fn [[idx child]]
                                         (scan-structural-traps
                                           child (conj path idx)
                                           effective-scope next-trap-id next-depth))
                                       (map-indexed vector children)))]
          (into (or self-trap []) child-traps))))))


(defn- select-active-structural-trap
  "Pick the active structural modal trap from `traps`: deepest nesting wins;
   ties break by higher :op/precedence, then latest structural order."
  [traps]
  (when (seq traps)
    (reduce (fn [best cand]
              (let [bd (:depth best) cd (:depth cand)
                    bp (:precedence best 0) cp (:precedence cand 0)]
                (cond
                  (> cd bd) cand
                  (< cd bd) best
                  (>= cp bp) cand
                  :else best)))
            (first traps)
            (rest traps))))


(defn- unwrap-focus-model
  "Normalize either a full render result, a :focus-model map, or a bare
   :focus-order vector into `{:entries [...] :traps [...] :active-trap ...}`."
  [focus-input]
  (cond
    (and (map? focus-input) (contains? focus-input :focus-model))
    (:focus-model focus-input)

    (and (map? focus-input) (contains? focus-input :entries))
    focus-input

    (vector? focus-input)
    (let [entries focus-input
          ;; Fallback reconstruction when only the :focus-order vector is passed
          traps (->> entries
                     (keep (fn [e]
                             (when-let [tid (:focus/trap-root e)]
                               {:id tid
                                :depth (or (:focus/trap-depth e) 1)
                                :precedence (or (:focus/trap-precedence e) 0)
                                :seq (or (:focus/trap-seq e) 0)
                                :scope (:focus/scope e)})))
                     (reduce (fn [m t] (assoc m (:id t) t)) {})
                     vals
                     (sort-by (juxt :depth :precedence :seq))
                     vec)]
      {:entries entries
       :traps traps
       :active-trap (select-active-structural-trap traps)})

    :else {:entries [] :traps [] :active-trap nil}))


(defn active-trap-root
  "Return the active structural modal trap ID (innermost active trap, even if empty),
   or nil when no trap is active."
  [focus-input]
  (:id (:active-trap (unwrap-focus-model focus-input))))


(defn- entry-in-trap?
  [entry trap-id]
  (or (= trap-id (:focus/trap-root entry))
      (and (set? (:focus/trap-ids entry))
           (contains? (:focus/trap-ids entry) trap-id))))


(defn- entry-in-cycle?
  [entry cycle-id]
  (or (= cycle-id (:focus/cycle-root entry))
      (and (set? (:focus/cycle-ids entry))
           (contains? (:focus/cycle-ids entry) cycle-id))))


(defn scoped-focus-order
  "Return eligible focus entries in exact §6.2 total order for the active
   structural trap and optional `scope`. An explicit `scope` CANNOT bypass an
   active modal trap (including an empty trap)."
  ([focus-input]
   (scoped-focus-order focus-input nil))
  ([focus-input scope]
   (let [{:keys [entries active-trap]} (unwrap-focus-model focus-input)
         trap-id (:id active-trap)
         ;; Step 1: enforce active structural modal trap (cannot be bypassed!)
         trapped-pool (if (some? trap-id)
                        (filter #(entry-in-trap? % trap-id) entries)
                        entries)
         ;; Step 2: narrow by optional scope inside allowed pool
         scoped-pool (if (some? scope)
                       (filter #(or (= scope (:focus/scope %))
                                    (entry-in-trap? % scope)
                                    (entry-in-cycle? % scope))
                               trapped-pool)
                       trapped-pool)]
     (vec (sort compare-focus-entries scoped-pool)))))


(defn- key-claimed-by-entry?
  [entry direction]
  (let [claims (:focus/consumes-keys entry)]
    (and (set? claims)
         (boolean
           (or (contains? claims :all)
               (contains? claims :tab)
               (and (= :reverse direction) (contains? claims :shift-tab)))))))


(defn tab-step
  "Compute the next focus target :node-id for :forward (Tab) or :reverse (Shift+Tab),
   honoring:
   1. Focused node `:focus/consumes-keys` (claimed `:tab` / `:shift-tab` / `:all` stays put).
   2. Active structural modal trap (including empty traps -> nil, never escaping).
   3. Non-trapped `:focus/cycle-root` containing `current-node-id`.
   4. `:focus/default?` on initial entry in both :forward and :reverse directions.
   5. Exact §6.2 total order and its exact reverse."
  ([focus-input current-node-id direction]
   (tab-step focus-input current-node-id direction nil))
  ([focus-input current-node-id direction scope]
   (let [{:keys [entries active-trap] :as model} (unwrap-focus-model focus-input)
         current-entry (when (some? current-node-id)
                         (first (filter #(= current-node-id (:node-id %)) entries)))]
     (if (and current-entry (key-claimed-by-entry? current-entry direction))
       current-node-id
       (let [base-candidates (scoped-focus-order model scope)
             ;; When no modal trap and no explicit scope override, derive active
             ;; traversal pool from current-entry's innermost :focus/cycle-root
             ;; or exact :focus/scope (including nil default scope so default-scope
             ;; nodes never tab into named sibling scopes).
             candidates
             (if (and (nil? active-trap) (nil? scope) current-entry)
               (if (some? (:focus/cycle-root current-entry))
                 (let [cyc (:focus/cycle-root current-entry)
                       cyc-pool (vec (filter #(entry-in-cycle? % cyc) base-candidates))]
                   (if (seq cyc-pool) cyc-pool base-candidates))
                 (let [cur-scope (:focus/scope current-entry)
                       sc-pool (vec (filter #(= cur-scope (:focus/scope %)) base-candidates))]
                   (if (seq sc-pool) sc-pool base-candidates)))
               base-candidates)
             ids (mapv :node-id candidates)
             n (count ids)]
         (when (pos? n)
           (let [idx (first (keep-indexed (fn [i id] (when (= id current-node-id) i)) ids))
                 default-id (some #(when (:focus/default? %) (:node-id %)) candidates)]
             (case direction
               :reverse (if (some? idx)
                          (nth ids (mod (dec idx) n))
                          (or default-id (peek ids)))
               ;; :forward
               (if (some? idx)
                 (nth ids (mod (inc idx) n))
                 (or default-id (first ids)))))))))))


(defn restore-focus-target
  "Resolve focus restoration target when a trapped scope is dismissed
   (dao.gui.event.v2.md §8.1/§8.3):
   - Respects any remaining active trap in `focus-input` (never restores into
     an obscured background scope while an enclosing trap remains active).
   - Returns `restore-id` if eligible in the active/fallback pool, otherwise
     prefers `:focus/default?` in §6.2 order, otherwise the first eligible node."
  ([focus-input restore-id]
   (restore-focus-target focus-input restore-id nil))
  ([focus-input restore-id fallback-scope]
   (let [model (unwrap-focus-model focus-input)
         pool (scoped-focus-order model fallback-scope)
         eligible-ids (into #{} (map :node-id) pool)]
     (cond
       (and (some? restore-id) (contains? eligible-ids restore-id))
       restore-id

       (seq pool)
       (or (some #(when (:focus/default? %) (:node-id %)) pool)
           (:node-id (first pool)))

       :else nil))))


;; =============================================================================
;; Shared Theme & Pseudo-Class Style Intent Resolution (dao.star.v3 §2.4)
;; =============================================================================

(def ^:private pseudo-class-precedence
  [:hover :focused :pressed :invalid :disabled])

(def ^:private pseudo-class-css-selectors
  {:hover ":hover"
   :focused ":focus-visible"
   :pressed ":active"
   :invalid "[aria-invalid=\"true\"]"
   :disabled ":disabled"})


(defn- theme-token
  [theme category value]
  (if (keyword? value)
    (get-in theme [category value] value)
    value))


(defn- resolve-style-intent
  "Resolve shared pure-data theme and pseudo-class precedence
   (:hover < :focused < :pressed < :invalid < :disabled) into one flat style map."
  [theme style active-states]
  (if-not (map? style)
    {}
    (let [base (apply dissoc style pseudo-class-precedence)]
      (reduce (fn [acc pseudo]
                (if (and (contains? active-states pseudo)
                         (map? (get style pseudo)))
                  (merge acc (get style pseudo))
                  acc))
              base
              pseudo-class-precedence))))


;; =============================================================================
;; HTML Serialization Helpers
;; =============================================================================

(defn- render-attrs
  "Render an ordered vector of [attr-name attr-val] pairs into an HTML attribute
   string, deduplicating attribute names (last value wins, first-seen order preserved)."
  [attr-pairs]
  (let [deduped
        (reduce (fn [{:keys [order vals]} [k v]]
                  (if (or (nil? v) (false? v))
                    {:order order :vals vals}
                    {:order (if (contains? vals k) order (conj order k))
                     :vals (assoc vals k v)}))
                {:order [] :vals {}}
                attr-pairs)
        parts (map (fn [k]
                     (let [v (get (:vals deduped) k)]
                       (if (true? v)
                         k
                         (str k "=\"" (escape-html v) "\""))))
                   (:order deduped))]
    (if (seq parts)
      (str " " (str/join " " parts))
      "")))


(defn- html-el
  "Render one deterministic HTML5 element from tag name, ordered attr pairs, and inner HTML."
  ([tag attr-pairs]
   (html-el tag attr-pairs ""))
  ([tag attr-pairs inner-html]
   (let [attrs-str (render-attrs attr-pairs)]
     (if (contains? void-elements tag)
       (str "<" tag attrs-str ">")
       (str "<" tag attrs-str ">" inner-html "</" tag ">")))))


;; =============================================================================
;; Layout, Constraints, Track Sizing, Reserved CSS & Native Pseudo-Class Rules
;; =============================================================================

(def ^:private main-align-css
  {:start "flex-start"
   :center "center"
   :end "flex-end"
   :space-between "space-between"
   :space-around "space-around"
   :space-evenly "space-evenly"})

(def ^:private cross-align-css
  {:start "flex-start"
   :center "center"
   :end "flex-end"
   :stretch "stretch"
   :baseline "baseline"})

;; CSS Grid single-cell stack alignment preserves intrinsic child sizing!
(def ^:private stack-grid-alignments
  {:top-left      {:class "dg-align-top-left"      :styles [["align-self" "start"]  ["justify-self" "start"]]}
   :top-center    {:class "dg-align-top-center"    :styles [["align-self" "start"]  ["justify-self" "center"]]}
   :top-right     {:class "dg-align-top-right"     :styles [["align-self" "start"]  ["justify-self" "end"]]}
   :center-left   {:class "dg-align-center-left"   :styles [["align-self" "center"] ["justify-self" "start"]]}
   :center        {:class "dg-align-center"        :styles [["align-self" "center"] ["justify-self" "center"]]}
   :center-right  {:class "dg-align-center-right"  :styles [["align-self" "center"] ["justify-self" "end"]]}
   :bottom-left   {:class "dg-align-bottom-left"   :styles [["align-self" "end"]    ["justify-self" "start"]]}
   :bottom-center {:class "dg-align-bottom-center" :styles [["align-self" "end"]    ["justify-self" "center"]]}
   :bottom-right  {:class "dg-align-bottom-right"  :styles [["align-self" "end"]    ["justify-self" "end"]]}})


(defn- lower-grid-track
  "Lower one dao.gui.v2 grid track spec (:px, :fr, :auto, [:minmax a b], number)
   into a validated CSS track token, or nil if invalid."
  [spec]
  (cond
    (and (layout-number? spec) (>= (double spec) 0.0))
    (str (format-number spec) "px")

    (= :auto spec) "auto"
    (= :min-content spec) "min-content"
    (= :max-content spec) "max-content"

    (and (sequential? spec) (= 2 (count spec)) (= :px (first spec))
         (layout-number? (second spec)) (>= (double (second spec)) 0.0))
    (str (format-number (second spec)) "px")

    (and (sequential? spec) (= 2 (count spec)) (= :fr (first spec))
         (layout-number? (second spec)) (>= (double (second spec)) 0.0))
    (str (format-number (second spec)) "fr")

    (and (sequential? spec) (= 3 (count spec)) (= :minmax (first spec)))
    (let [lo (lower-grid-track (nth spec 1))
          hi (lower-grid-track (nth spec 2))]
      (when (and lo hi)
        (str "minmax(" lo ", " hi ")")))

    :else nil))


(defn- lower-grid-tracks
  [specs node-id path]
  (if-not (sequential? specs)
    {:tokens []
     :diagnostics [{:severity :warning
                    :code :yang.html/invalid-style-value
                    :property "grid-template"
                    :value specs
                    :node-id node-id
                    :path path}]}
    (reduce (fn [{:keys [tokens diagnostics]} spec]
              (if-let [tok (lower-grid-track spec)]
                {:tokens (conj tokens tok) :diagnostics diagnostics}
                {:tokens tokens
                 :diagnostics (conj diagnostics
                                    {:severity :warning
                                     :code :yang.html/invalid-style-value
                                     :property "grid-track"
                                     :value spec
                                     :node-id node-id
                                     :path path})}))
            {:tokens [] :diagnostics []}
            specs)))


(defn- lower-flex-child
  [flex node-id path]
  (cond
    (and (layout-number? flex) (>= (double flex) 0.0))
    {:decls [["flex" (str (format-number flex) " 1 0px")]] :diagnostics []}

    (map? flex)
    (let [grow (:grow flex 0)
          shrink (:shrink flex 1)
          basis (:basis flex :auto)
          basis-str (cond
                      (= :auto basis) "auto"
                      (and (layout-number? basis) (>= (double basis) 0.0))
                      (str (format-number basis) "px")
                      :else (validate-dimension basis false))]
      (if (and (layout-number? grow) (>= (double grow) 0.0)
               (layout-number? shrink) (>= (double shrink) 0.0)
               basis-str)
        {:decls [["flex" (str (format-number grow) " " (format-number shrink) " " basis-str)]]
         :diagnostics []}
        {:decls []
         :diagnostics [{:severity :warning
                        :code :yang.html/invalid-style-value
                        :property "flex"
                        :value flex
                        :node-id node-id
                        :path path}]}))

    :else
    {:decls []
     :diagnostics [{:severity :warning
                    :code :yang.html/invalid-style-value
                    :property "flex"
                    :value flex
                    :node-id node-id
                    :path path}]}))


(def ^:private known-gui-style-keys
  #{:fill :background-color :stroke :stroke-width
    :radius :border-radius :elevation :blur :blend
    :opacity :padding :aspect-ratio :typography
    :font-family :font-size :weight :font-weight
    :italic? :color :underline? :text-decoration
    :align :text-align :line-height})


(defn- style-map->raw-pairs
  "Translate a resolved style token map into raw [css-prop val] pairs."
  [style-map theme]
  (if-not (map? style-map)
    []
    (let [typo-token (when-let [tk (:typography style-map)]
                       (theme-token theme :typography tk))
          typo (merge (when (map? typo-token) typo-token)
                      (select-keys style-map [:font-family :font-size :weight :font-weight
                                              :italic? :color :underline? :text-decoration
                                              :align :text-align :line-height]))
          fill (theme-token theme :palette (or (:fill style-map) (:background-color style-map)))
          stroke (theme-token theme :palette (:stroke style-map))
          stroke-w (:stroke-width style-map 1)
          radius (theme-token theme :radii (or (:radius style-map) (:border-radius style-map)))
          elevation (when-let [ev (:elevation style-map)]
                      (theme-token theme :elevation ev))
          elevation-pair (when (some? elevation)
                           (let [raw-off (when (map? elevation) (:offset elevation [0 0]))
                                 valid-off? (and (vector? raw-off) (= 2 (count raw-off))
                                                 (every? layout-number? raw-off))
                                 blur-r (when (map? elevation) (:blur-radius elevation 0))
                                 spread (when (map? elevation) (:spread elevation 0))
                                 col (when (and (map? elevation) (some? (:color elevation)))
                                       (validate-color (theme-token theme :palette (:color elevation))))]
                             (if (and (map? elevation) valid-off? col
                                      (layout-number? blur-r) (layout-number? spread))
                               ["box-shadow" (str (format-number (nth raw-off 0)) "px "
                                                  (format-number (nth raw-off 1)) "px "
                                                  (format-number blur-r) "px "
                                                  (format-number spread) "px " col)]
                               ["box-shadow" elevation])))
          blur (:blur style-map)
          blur-css (when (some? blur)
                     (let [r (if (map? blur) (:radius blur) blur)]
                       (when (and (layout-number? r) (pos? (double r)))
                         (str "blur(" (format-number r) "px)"))))
          blend (:blend style-map)
          padding (when (contains? style-map :padding)
                    (theme-token theme :spacing (:padding style-map)))]
      (cond-> []
        (some? padding) (conj ["padding" padding])
        (some? (:aspect-ratio style-map)) (conj ["aspect-ratio" (:aspect-ratio style-map)])
        (some? fill) (conj ["background-color" fill])
        (some? stroke) (conj ["border-style" "solid"]
                             ["border-width" stroke-w]
                             ["border-color" stroke])
        (some? radius) (conj ["border-radius" radius])
        (some? elevation-pair) (conj elevation-pair)
        (some? blur-css) (conj ["backdrop-filter" blur-css])
        (some? blend) (conj ["mix-blend-mode" blend])
        (some? (:opacity style-map)) (conj ["opacity" (:opacity style-map)])
        (some? (:font-family typo)) (conj ["font-family" (:font-family typo)])
        (some? (:font-size typo)) (conj ["font-size" (:font-size typo)])
        (some? (or (:font-weight typo) (:weight typo)))
        (conj ["font-weight" (or (:font-weight typo) (:weight typo))])
        (true? (:italic? typo)) (conj ["font-style" "italic"])
        (some? (:color typo)) (conj ["color" (theme-token theme :palette (:color typo))])
        (true? (:underline? typo)) (conj ["text-decoration" "underline"])
        (some? (:text-decoration typo)) (conj ["text-decoration" (:text-decoration typo)])
        (some? (or (:text-align typo) (:align typo)))
        (conj ["text-align" (or (:text-align typo) (:align typo))])
        (some? (:line-height typo)) (conj ["line-height" (:line-height typo)])
        true (into (keep (fn [[k v]]
                           (when-not (contains? known-gui-style-keys k)
                             [k v]))
                         (sort-by (comp str key) style-map)))))))


(defn- merge-validated-css
  "Validate raw [prop val] pairs, deduplicating by CSS property name
   (last valid wins, first-seen property order preserved), while guaranteeing
   that `reserved-pairs` cannot be overridden by authored styles."
  [base-pairs authored-pairs reserved-pairs node-id path]
  (let [reserved-prop-names (into #{}
                                  (keep (fn [[p _]]
                                          (cond (keyword? p) (name p)
                                                (string? p) (str/lower-case (str/trim p))
                                                :else nil)))
                                  reserved-pairs)
        apply-pairs
        (fn [acc pairs check-reserved?]
          (reduce (fn [{:keys [order vals diagnostics]} [prop val]]
                    (let [res (validate-css-declaration prop val node-id path)]
                      (if-not (:ok? res)
                        {:order order :vals vals
                         :diagnostics (conj diagnostics (:diagnostic res))}
                        (let [pname (:property res)]
                          (if (and check-reserved? (contains? reserved-prop-names pname))
                            {:order order :vals vals
                             :diagnostics (conj diagnostics
                                                {:severity :warning
                                                 :code :yang.html/reserved-style-override
                                                 :property pname
                                                 :value val
                                                 :node-id node-id
                                                 :path path})}
                            {:order (if (contains? vals pname) order (conj order pname))
                             :vals (assoc vals pname (:css res))
                             :diagnostics diagnostics})))))
                  acc
                  pairs))
        step1 (apply-pairs {:order [] :vals {} :diagnostics []} base-pairs false)
        step2 (apply-pairs step1 authored-pairs true)
        step3 (apply-pairs step2 reserved-pairs false)]
    {:prop-order (:order step3)
     :prop-vals (:vals step3)
     :css-parts (mapv #(get (:vals step3) %) (:order step3))
     :diagnostics (:diagnostics step3)}))


(defn- collect-box-and-style-decls
  "Collect and validate CSS declarations from BoxConstraints, layout props,
   typography, and resolved :gui/style intent while protecting structural
   `reserved-decls` (overlay z-index, visibility, display:none, pointer-events,
   grid-area) from authored overrides."
  [attrs resolved-style theme node-id path base-decls reserved-decls]
  (let [bc (if (map? (:box-constraints attrs)) (:box-constraints attrs) {})
        min-w (or (:min-width attrs) (:min-width bc))
        max-w (or (:max-width attrs) (:max-width bc))
        min-h (or (:min-height attrs) (:min-height bc))
        max-h (or (:max-height attrs) (:max-height bc))
        width (or (:width attrs) (:intrinsic-width attrs))
        height (or (:height attrs) (:intrinsic-height attrs))
        raw-padding (or (:padding attrs) (:padding resolved-style))
        padding (theme-token theme :spacing raw-padding)
        aspect-ratio (or (:aspect-ratio attrs) (:aspect-ratio resolved-style))
        opacity (or (:opacity attrs) (:opacity resolved-style))
        cursor (:gui/cursor attrs)
        {:keys [decls diagnostics]} (if (contains? attrs :flex)
                                      (lower-flex-child (:flex attrs) node-id path)
                                      {:decls [] :diagnostics []})
        ;; Structural reserved declarations always win over authored styles
        final-reserved
        (cond-> (vec reserved-decls)
          (= false (:managed? attrs)) (conj ["display" "none"])
          (and (= false (:visible? attrs)) (not= false (:managed? attrs)))
          (into [["visibility" "hidden"] ["pointer-events" "none"]]))
        authored-pairs
        (cond-> []
          ;; BoxConstraints (omit max-* when :unbounded)
          (some? min-w) (conj ["min-width" min-w])
          (and (some? max-w) (not= :unbounded max-w)) (conj ["max-width" max-w])
          (some? min-h) (conj ["min-height" min-h])
          (and (some? max-h) (not= :unbounded max-h)) (conj ["max-height" max-h])
          (some? width) (conj ["width" width])
          (some? height) (conj ["height" height])
          (some? padding) (conj ["padding" padding])
          (some? aspect-ratio) (conj ["aspect-ratio" aspect-ratio])
          (seq decls) (into decls)
          (contains? attrs :z-index) (conj ["z-index" (:z-index attrs)])
          (some? opacity) (conj ["opacity" opacity])
          (some? cursor) (conj ["cursor" cursor])

          ;; Direct typography attrs
          (some? (:font-family attrs)) (conj ["font-family" (:font-family attrs)])
          (some? (:font-size attrs)) (conj ["font-size" (:font-size attrs)])
          (some? (or (:font-weight attrs) (:weight attrs)))
          (conj ["font-weight" (or (:font-weight attrs) (:weight attrs))])
          (true? (:italic? attrs)) (conj ["font-style" "italic"])
          (some? (:color attrs)) (conj ["color" (theme-token theme :palette (:color attrs))])
          (true? (:underline? attrs)) (conj ["text-decoration" "underline"])
          (some? (:text-decoration attrs)) (conj ["text-decoration" (:text-decoration attrs)])
          (some? (or (:text-align attrs) (:align attrs)))
          (conj ["text-align" (or (:text-align attrs) (:align attrs))])
          (some? (:line-height attrs)) (conj ["line-height" (:line-height attrs)])

          ;; Resolved shared style intent
          true (into (style-map->raw-pairs resolved-style theme))

          ;; Raw string :style is explicitly rejected; map :style is validated
          (and (contains? attrs :style) (not (map? (:style attrs))))
          (conj ["style" (:style attrs)])

          (map? (:style attrs))
          (into (map (fn [[k v]] [k v]) (sort-by (comp str key) (:style attrs)))))
        merged (merge-validated-css base-decls authored-pairs final-reserved node-id path)]
    {:prop-order (:prop-order merged)
     :prop-vals (:prop-vals merged)
     :css-parts (:css-parts merged)
     :diagnostics (into diagnostics (:diagnostics merged))}))


(defn- compile-pseudo-class-rules
  "Emit validated native CSS pseudo-class rules (`:hover`, `:focus-visible`,
   `:active`, `[aria-invalid=\"true\"]`, `:disabled`) for a node's `:gui/style`,
   returning `:controlled-props` so base declarations for pseudo-controlled
   properties are emitted in the scoped stylesheet rather than inline `style=`."
  [dom-id style theme reserved-props node-id path]
  (if-not (and dom-id (map? style))
    {:rules [] :controlled-props #{} :diagnostics []}
    (reduce (fn [{:keys [rules controlled-props diagnostics]} pseudo]
              (let [sub (get style pseudo)]
                (if-not (map? sub)
                  {:rules rules :controlled-props controlled-props :diagnostics diagnostics}
                  (let [raw (style-map->raw-pairs sub theme)
                        res (reduce (fn [{:keys [parts props diags]} [prop val]]
                                      (let [v (validate-css-declaration prop val node-id (conj path pseudo))]
                                        (cond
                                          (not (:ok? v))
                                          {:parts parts :props props :diags (conj diags (:diagnostic v))}

                                          (contains? reserved-props (:property v))
                                          {:parts parts :props props
                                           :diags (conj diags
                                                        {:severity :warning
                                                         :code :yang.html/reserved-style-override
                                                         :property (:property v)
                                                         :value val
                                                         :node-id node-id
                                                         :path (conj path pseudo)})}

                                          :else
                                          {:parts (conj parts (:css v))
                                           :props (conj props (:property v))
                                           :diags diags})))
                                    {:parts [] :props #{} :diags []}
                                    raw)
                        sel-suffix (get pseudo-class-css-selectors pseudo)]
                    {:rules (if (seq (:parts res))
                              (conj rules (str "#" dom-id sel-suffix " { "
                                               (str/join "; " (:parts res)) "; }"))
                              rules)
                     :controlled-props (into controlled-props (:props res))
                     :diagnostics (into diagnostics (:diags res))}))))
            {:rules [] :controlled-props #{} :diagnostics []}
            pseudo-class-precedence)))


;; =============================================================================
;; Accessibility & Focus Attribute Lowering
;; =============================================================================

(def ^:private a11y-role-map
  {:button "button"
   :text-field "textbox"
   :textbox "textbox"
   :checkbox "checkbox"
   :switch "switch"
   :slider "slider"
   :list "list"
   :list-item "listitem"
   :listitem "listitem"
   :table "table"
   :row "row"
   :cell "cell"
   :columnheader "columnheader"
   :rowheader "rowheader"
   :region "region"
   :dialog "dialog"
   :alertdialog "alertdialog"
   :navigation "navigation"
   :main "main"
   :banner "banner"
   :contentinfo "contentinfo"
   :heading "heading"
   :link "link"
   :tab "tab"
   :tabpanel "tabpanel"
   :tablist "tablist"
   :menu "menu"
   :menuitem "menuitem"
   :progressbar "progressbar"
   :status "status"
   :alert "alert"
   :img "img"
   :image "img"})


(defn- heading-tag
  [attrs]
  (let [lvl (or (:a11y/level attrs) (:heading-level attrs) (:level attrs) 2)
        clamped (if (integer? lvl) (max 1 (min 6 lvl)) 2)]
    (str "h" clamped)))


(defn- node-disabled?
  [attrs ctx]
  (let [a11y-states (:a11y/states attrs)
        action-id (:action/id attrs)
        action-def (when action-id
                     (let [entry (get (:actions ctx) action-id)]
                       (if (and (map? entry) (contains? entry :dao.ui/action))
                         (:dao.ui/action entry)
                         entry)))]
    (boolean (or (:disabled? attrs)
                 (and (set? a11y-states) (contains? a11y-states :disabled))
                 (and (map? action-def) (= false (:enabled? action-def)))))))


(defn- collect-a11y-attrs
  "Lower :a11y/* attributes into deterministic ARIA HTML attribute pairs."
  [attrs default-role disabled?]
  (let [role (or (:a11y/role attrs) default-role)
        role-str (cond
                   (nil? role) nil
                   (keyword? role) (get a11y-role-map role (name role))
                   (string? role) role
                   :else nil)
        label (:a11y/label attrs)
        value (:a11y/value attrs)
        states (if (set? (:a11y/states attrs)) (:a11y/states attrs) #{})
        actions (if (set? (:a11y/actions attrs)) (:a11y/actions attrs) nil)]
    (cond-> []
      (and role-str (not= :heading role)) (conj ["role" role-str])
      (string? label) (conj ["aria-label" label])

      (layout-number? value) (conj ["aria-valuenow" (format-number value)])
      (string? value) (conj ["aria-valuetext" value])
      (map? value)
      (into (cond-> []
              (layout-number? (:now value)) (conj ["aria-valuenow" (format-number (:now value))])
              (layout-number? (:min value)) (conj ["aria-valuemin" (format-number (:min value))])
              (layout-number? (:max value)) (conj ["aria-valuemax" (format-number (:max value))])
              (string? (:text value)) (conj ["aria-valuetext" (:text value)])))

      disabled? (conj ["aria-disabled" "true"])
      (contains? states :checked) (conj ["aria-checked" "true"])
      (and (not (contains? states :checked)) (contains? states :unchecked))
      (conj ["aria-checked" "false"])
      (and (not (contains? states :checked)) (contains? states :mixed))
      (conj ["aria-checked" "mixed"])
      (contains? states :expanded) (conj ["aria-expanded" "true"])
      (and (not (contains? states :expanded)) (contains? states :collapsed))
      (conj ["aria-expanded" "false"])
      (contains? states :selected) (conj ["aria-selected" "true"])
      (and (not (contains? states :selected)) (contains? states :unselected))
      (conj ["aria-selected" "false"])
      (contains? states :pressed) (conj ["aria-pressed" "true"])
      (and (not (contains? states :pressed)) (contains? states :unpressed))
      (conj ["aria-pressed" "false"])
      (contains? states :invalid) (conj ["aria-invalid" "true"])
      (contains? states :busy) (conj ["aria-busy" "true"])
      (contains? states :required) (conj ["aria-required" "true"])
      (contains? states :readonly) (conj ["aria-readonly" "true"])
      (contains? states :current) (conj ["aria-current" "true"])
      (or (contains? states :hidden) (= false (:visible? attrs)) (= false (:managed? attrs)))
      (conj ["aria-hidden" "true"])

      (seq actions)
      (conj ["data-dao-a11y-actions"
             (str/join " " (sort (map name (filter keyword? actions))))]))))


(defn- evaluate-focus-info
  "Compute focusability, structural trap/cycle membership, interception state,
   and HTML focus attributes. NEVER emits a negative HTML tabindex; enforces
   background/intercepted exclusion using HTML5 `inert`."
  [attrs inherent-focusable? disabled? node-id ctx path]
  (let [active-trap (:active-trap ctx)
        active-trap-path (:path active-trap)
        at-or-in-trap? (when active-trap-path
                         (same-or-descendant-path? active-trap-path path))
        ancestor-of-trap? (when active-trap-path
                            (prefix-path? path active-trap-path))
        outside-active-trap? (boolean (or (:outside-active-trap? ctx)
                                          (and (some? active-trap-path)
                                               (not at-or-in-trap?)
                                               (not ancestor-of-trap?))))
        ;; Emit `inert` once at the top boundary of each obscured background subtree
        emit-inert-boundary? (and outside-active-trap? (not (:outside-active-trap? ctx)))
        intercept (if (set? (:event/intercept attrs)) (:event/intercept attrs) nil)
        node-intercepts-kbd? (boolean (and intercept (or (contains? intercept :keyboard)
                                                         (contains? intercept :all))))
        node-intercepts-ptr? (boolean (and intercept (or (contains? intercept :pointer)
                                                         (contains? intercept :all))))
        node-intercepts-wheel? (boolean (and intercept (or (contains? intercept :wheel)
                                                           (contains? intercept :all))))
        ;; Interception applies to descendants (and blocks this node if inherited)
        kbd-intercepted? (boolean (:keyboard-intercepted? ctx))
        ptr-intercepted? (boolean (or (:pointer-intercepted? ctx) outside-active-trap?))
        wheel-intercepted? (boolean (or (:wheel-intercepted? ctx) outside-active-trap?))
        inactive? (or disabled?
                      (= false (:visible? attrs))
                      (= false (:managed? attrs))
                      (:inactive-ancestor? ctx)
                      kbd-intercepted?
                      outside-active-trap?)
        states (if (set? (:a11y/states attrs)) (:a11y/states attrs) #{})
        has-order? (contains? attrs :focus/order)
        raw-order (:focus/order attrs)
        valid-order? (or (not has-order?) (nil? raw-order) (safe-int? raw-order))
        order-diag (when-not valid-order?
                     {:severity :warning
                      :code :yang.html/invalid-focus-order
                      :focus/order raw-order
                      :node-id node-id
                      :path path})
        explicit-focusable? (or (true? (:gui/focusable attrs))
                                (contains? states :focusable)
                                (and has-order? valid-order?))
        wants-focus? (and (not= false (:gui/focusable attrs))
                          (or explicit-focusable? inherent-focusable?))
        effective-scope (if (contains? attrs :focus/scope)
                          (:focus/scope attrs)
                          (:focus/scope ctx))
        cycle-root (:focus/cycle-root attrs)
        trap? (true? (:focus/trap? attrs))
        restore-id (:focus/restore-id attrs)
        consumes-keys (:focus/consumes-keys attrs)
        this-trap-id (when (and trap? (not inactive?))
                       (trap-id-for-node attrs path))
        trap-stack (cond-> (vec (:trap-stack ctx))
                     (some? this-trap-id)
                     (conj {:id this-trap-id
                            :depth (inc (count (:trap-stack ctx)))
                            :precedence (if (integer? (:op/precedence attrs))
                                          (:op/precedence attrs)
                                          0)}))
        innermost-trap (peek trap-stack)
        trap-ids (into #{} (map :id) trap-stack)
        this-cycle-id (cond
                        (or (keyword? cycle-root) (string? cycle-root)) cycle-root
                        (and (true? cycle-root) (valid-target-id? node-id)) node-id
                        (true? cycle-root) [:cycle path]
                        :else nil)
        cycle-stack (cond-> (vec (:cycle-stack ctx))
                      (some? this-cycle-id) (conj this-cycle-id))
        innermost-cycle (peek cycle-stack)
        cycle-ids (set cycle-stack)
        eligible? (and wants-focus?
                       (not inactive?)
                       valid-order?
                       (valid-target-id? node-id))
        focused? (and (some? node-id) (= node-id (:focus-id ctx)) (not inactive?))
        ;; Make keyboard-intercepted native controls non-tabbable via HTML5 `inert`
        emit-kbd-inert? (and kbd-intercepted? wants-focus?)
        focus-attrs
        (cond-> []
          eligible? (conj ["tabindex" "0"])
          (or emit-inert-boundary? emit-kbd-inert?) (conj ["inert" true])
          emit-inert-boundary? (conj ["aria-hidden" "true"])
          (some? effective-scope) (conj ["data-dao-focus-scope" (encode-target-id effective-scope)])
          (and has-order? valid-order? (some? raw-order))
          (conj ["data-dao-focus-order" (str raw-order)])
          (some? cycle-root)
          (conj ["data-dao-focus-cycle-root" (encode-target-id this-cycle-id)])
          trap? (conj ["data-dao-focus-trap" "true"])
          (true? (:focus/default? attrs)) (conj ["data-dao-focus-default" "true"])
          (some? restore-id) (conj ["data-dao-focus-restore-id" (encode-target-id restore-id)])
          (and (set? consumes-keys) (seq consumes-keys))
          (conj ["data-dao-consumes-keys"
                 (str/join " " (sort (map name (filter keyword? consumes-keys))))])
          (and (set? intercept) (seq intercept))
          (conj ["data-dao-event-intercept"
                 (str/join " " (sort (map name (filter keyword? intercept))))])
          ptr-intercepted? (conj ["data-dao-pointer-intercepted" "true"])
          focused? (conj ["data-dao-focused" "true"]))
        record (when eligible?
                 {:node-id node-id
                  :focus/order (when valid-order? raw-order)
                  :focus/scope effective-scope
                  :focus/cycle-root innermost-cycle
                  :focus/cycle-ids cycle-ids
                  :focus/trap-root (:id innermost-trap)
                  :focus/trap-ids trap-ids
                  :focus/trap-depth (:depth innermost-trap)
                  :focus/trap-precedence (:precedence innermost-trap)
                  :focus/trap? (boolean innermost-trap)
                  :focus/default? (boolean (:focus/default? attrs))
                  :focus/restore-id restore-id
                  :focus/consumes-keys (when (set? consumes-keys) consumes-keys)
                  :tab-index 0})
        child-ctx (cond-> (assoc ctx
                                 :trap-stack trap-stack
                                 :cycle-stack cycle-stack)
                    (some? effective-scope) (assoc :focus/scope effective-scope)
                    (some? innermost-cycle) (assoc :focus/cycle-root innermost-cycle)
                    (some? innermost-trap) (assoc :focus/trap-root (:id innermost-trap))
                    outside-active-trap? (assoc :outside-active-trap? true)
                    (or inactive? (= false (:visible? attrs)) (= false (:managed? attrs)))
                    (assoc :inactive-ancestor? true)
                    (or kbd-intercepted? node-intercepts-kbd?)
                    (assoc :keyboard-intercepted? true)
                    (or ptr-intercepted? node-intercepts-ptr?)
                    (assoc :pointer-intercepted? true)
                    (or wheel-intercepted? node-intercepts-wheel?)
                    (assoc :wheel-intercepted? true))]
    {:attrs focus-attrs
     :record record
     :diagnostic order-diag
     :focused? focused?
     :outside-active-trap? outside-active-trap?
     :pointer-intercepted? ptr-intercepted?
     :wheel-intercepted? wheel-intercepted?
     :keyboard-intercepted? kbd-intercepted?
     :child-ctx child-ctx}))


;; =============================================================================
;; Virtualization Engine (Extent Index, Visible-Plus-Overscan, Anchor Stability)
;; =============================================================================

(defn- compute-virtual-window*
  "Compute visible window [window-start .. window-end) with overscan using an
   ALREADY-ADMITTED extent index (never calling `admit-extent-index`), a fixed
   numeric extent, or a pure extent-estimator function. Clamps scroll offset
   to [0, max-scroll] BEFORE selecting visible rows."
  [item-count item-extent safe-index bad-index? viewport-offset viewport-height overscan]
  (let [n (if (and (integer? item-count) (pos? item-count))
            (min item-count 10000000)
            0)
        ov (if (and (integer? overscan) (>= overscan 0))
             (min overscan 1000)
             2)
        valid-offset? (and (layout-number? viewport-offset) (>= (double viewport-offset) 0.0))
        raw-offset (if valid-offset? (double viewport-offset) 0.0)
        valid-vh? (and (layout-number? viewport-height) (>= (double viewport-height) 0.0))
        vh (if valid-vh? (double viewport-height) 400.0)]
    (cond
      (zero? n)
      {:indices [] :first-visible 0 :last-visible-excl 0
       :top-spacer 0.0 :bottom-spacer 0.0 :total-extent 0.0
       :clamped-offset 0.0
       :extents-fn (constantly 0.0) :offset-fn (constantly 0.0)
       :viewport-height vh
       :invalid-extent-index? bad-index?}

      ;; Admitted immutable balanced tree index: O(log N + V + overscan) window
      ;; with O(1)-per-visited-node defensive guards (fallback on ::malformed)!
      (some? safe-index)
      (let [idx-n (min n (:count safe-index))
            total (if (= idx-n (:count safe-index))
                    (double (:total safe-index))
                    (extent-index-offset* safe-index idx-n))
            win-res
            (when-not (= ::malformed total)
              (let [max-scroll (max 0.0 (- total vh))
                    offset (min max-scroll raw-offset)
                    raw-first-vis (extent-index-find* safe-index offset)]
                (when-not (= ::malformed raw-first-vis)
                  (let [first-vis (min idx-n raw-first-vis)
                        last-vis
                        (if (pos? vh)
                          (let [end-pos (+ offset vh)
                                raw-end (extent-index-find* safe-index end-pos)]
                            (if (= ::malformed raw-end)
                              ::malformed
                              (let [start-of-raw (extent-index-offset* safe-index raw-end)]
                                (if (= ::malformed start-of-raw)
                                  ::malformed
                                  (if (and (< raw-end idx-n) (< start-of-raw end-pos))
                                    (inc raw-end)
                                    raw-end)))))
                          first-vis)]
                    (when-not (= ::malformed last-vis)
                      (let [win-start (max 0 (- first-vis ov))
                            win-end (min idx-n (+ last-vis ov))
                            indices (if (< first-vis last-vis) (vec (range win-start win-end)) [])
                            win-data (if (seq indices)
                                       (extent-index-window* safe-index win-start win-end)
                                       {:start-offset 0.0 :extents [] :end-offset 0.0})]
                        (when-not (= ::malformed win-data)
                          (let [{:keys [start-offset extents end-offset]} win-data
                                top-sp (if (seq indices) start-offset 0.0)
                                bot-sp (if (seq indices) (max 0.0 (- total end-offset)) total)]
                            {:indices indices
                             :first-visible first-vis
                             :last-visible-excl last-vis
                             :top-spacer top-sp
                             :bottom-spacer bot-sp
                             :total-extent total
                             :clamped-offset offset
                             :extents-fn (fn [i]
                                           (let [rel (- i win-start)]
                                             (if (and (<= 0 rel) (< rel (count extents)))
                                               (nth extents rel)
                                               (let [v (extent-index-get* safe-index i)]
                                                 (if (number? v) v 32.0)))))
                             :offset-fn #(extent-index-offset* safe-index %)
                             :viewport-height vh
                             :invalid-extent-index? false}))))))))]
        (if (some? win-res)
          win-res
          (compute-virtual-window* item-count item-extent nil true raw-offset vh ov)))

      ;; Fixed numeric extent: O(1)
      (and (layout-number? item-extent) (pos? (double item-extent)))
      (let [ext (double item-extent)
            total (* ext n)
            max-scroll (max 0.0 (- total vh))
            offset (min max-scroll raw-offset)
            first-vis (min n (max 0 (floor-long (/ offset ext))))
            last-vis (if (pos? vh)
                       (min n (max first-vis (ceil-long (/ (+ offset vh) ext))))
                       first-vis)
            win-start (max 0 (- first-vis ov))
            win-end (min n (+ last-vis ov))
            indices (if (< first-vis last-vis) (vec (range win-start win-end)) [])
            top-sp (if (seq indices) (* ext (first indices)) 0.0)
            bot-sp (if (seq indices) (* ext (- n (inc (peek indices)))) total)]
        {:indices indices
         :first-visible first-vis
         :last-visible-excl last-vis
         :top-spacer top-sp
         :bottom-spacer bot-sp
         :total-extent total
         :clamped-offset offset
         :extents-fn (constantly ext)
         :offset-fn #(* ext %)
         :viewport-height vh
         :invalid-extent-index? bad-index?})

      ;; Pure extent estimator function: build immutable O(log N) tree index once
      (fn? item-extent)
      (let [idx (build-extent-index n item-extent)]
        (assoc (compute-virtual-window* n nil idx false raw-offset vh ov)
               :invalid-extent-index? bad-index?))

      :else
      {:indices [] :first-visible 0 :last-visible-excl 0
       :top-spacer 0.0 :bottom-spacer 0.0 :total-extent 0.0
       :clamped-offset 0.0
       :extents-fn (constantly 0.0) :offset-fn (constantly 0.0)
       :viewport-height vh
       :invalid-extent? true
       :invalid-extent-index? bad-index?})))


(defn- compute-virtual-window
  [item-count item-extent extent-index viewport-offset viewport-height overscan]
  (let [safe-index (when (some? extent-index) (admit-extent-index-warm extent-index))
        bad-index? (and (some? extent-index) (nil? safe-index))]
    (compute-virtual-window* item-count item-extent safe-index bad-index?
                             viewport-offset viewport-height overscan)))


;; =============================================================================
;; Recursive Pure Compiler (render-node)
;; =============================================================================

(declare render-node)


(defn- merge-signals
  "Merge signal maps recursively for map-valued entries (such as
   `daoScrollCorrections`) so sibling views never overwrite one another."
  ([a b]
   (merge-with (fn [v1 v2]
                 (if (and (map? v1) (map? v2))
                   (merge-signals v1 v2)
                   v2))
               (or a {})
               (or b {})))
  ([a b & more]
   (reduce merge-signals (merge-signals a b) more)))


(defn- merge-child-results
  [results]
  {:html (apply str (map :html results))
   :css-rules (into [] (mapcat :css-rules) results)
   :signals (reduce merge-signals {} (map :signals results))
   :focus-entries (into [] (mapcat :focus-entries) results)
   :diagnostics (into [] (mapcat :diagnostics) results)})


(defn- render-children
  [children ctx path]
  (let [results (map-indexed (fn [idx child]
                               (render-node child ctx (conj path idx)))
                             children)]
    (merge-child-results results)))


(defn- interactive-descendant?
  "True if `node` or any descendant is an interactive HTML element (<button>,
   <a>, <input>, <textarea>, or tappable trigger) so we avoid invalid nested
   <button> inside <button>."
  [node]
  (when (and (vector? node) (keyword? (first node)))
    (let [[tag attrs children] (normalize-hiccup node)]
      (boolean
        (or (contains? #{:gui/button :gui/toggle :gui/text-input :gui/text-area} tag)
            (some? (:on-tap attrs))
            (some? (:href attrs))
            (= :link (:a11y/role attrs))
            (some interactive-descendant? children))))))


(defn- interactive-action-attrs
  "Fixed Datastar expression boundary (Boundary 1) + reversible percent-encoded
   URL (Boundary 2). Requires a valid semantic `node-id`."
  [occurrence node-id action-id trigger-event keyboard-button?]
  (when (valid-target-id? node-id)
    (let [url (action-url occurrence node-id)
          on-attr (str "data-on:" (or trigger-event "click"))]
      (cond-> [[on-attr "@post(el.dataset.daoAction)"]
               ["data-dao-action" url]]
        keyboard-button?
        (conj ["data-on:keydown"
               "if (evt.key === 'Enter' || evt.key === ' ') { evt.preventDefault(); @post(el.dataset.daoAction); }"])
        (some? action-id) (conj ["data-dao-action-id" (encode-target-id action-id)])))))


(defn- resolve-widget-state
  [attrs ctx]
  (let [gui-id (:gui/id attrs)
        from-ctx (when (some? gui-id) (get (:gui/state ctx) gui-id))]
    (if (map? from-ctx)
      from-ctx
      (when (some? from-ctx) {:value from-ctx}))))


(defn- build-common-attrs
  "Assemble deterministic common HTML attributes, validated style, native
   pseudo-class CSS rules (with base declarations for pseudo-controlled
   properties emitted in the scoped stylesheet so native :hover/:focus-visible/
   :active/:disabled beat base styling), ARIA, and structural focus/interception
   metadata. NEVER silently substitutes :gui/id for a missing :node-id."
  [tag-class attrs ctx path {:keys [default-role inherent-focusable? base-styles
                                    reserved-styles extra-attrs extra-classes
                                    explicit-node-id explicit-dom-id dom-id-prefix
                                    require-node-id?]}]
  (let [raw-node-id (if (some? explicit-node-id) explicit-node-id (:node-id attrs))
        valid-nid? (valid-target-id? raw-node-id)
        node-id (when valid-nid? raw-node-id)
        missing-nid-diag (when (and require-node-id? (not valid-nid?))
                           {:severity :warning
                            :code :yang.html/missing-node-id
                            :node-id raw-node-id
                            :gui/id (:gui/id attrs)
                            :path path})
        gui-id (:gui/id attrs)
        disabled? (node-disabled? attrs ctx)
        theme (if (map? (:gui/theme attrs))
                (merge-with merge (:gui/theme ctx) (:gui/theme attrs))
                (:gui/theme ctx))
        ctx-with-theme (assoc ctx :gui/theme theme)
        focus-info (evaluate-focus-info attrs inherent-focusable? disabled? node-id ctx-with-theme path)
        a11y-states (if (set? (:a11y/states attrs)) (:a11y/states attrs) #{})
        raw-int-states (when (some? node-id) (get (:interaction-states ctx) node-id))
        valid-int-states? (or (nil? raw-int-states)
                              (set? raw-int-states)
                              (sequential? raw-int-states))
        int-states-diag (when-not valid-int-states?
                          {:severity :warning
                           :code :yang.html/invalid-interaction-states
                           :value raw-int-states
                           :node-id node-id
                           :path path})
        active-states (cond-> (if (and valid-int-states? (some? raw-int-states))
                                (set raw-int-states)
                                #{})
                        (:focused? focus-info) (conj :focused)
                        disabled? (conj :disabled)
                        (contains? a11y-states :invalid) (conj :invalid))
        resolved-style (resolve-style-intent theme (:gui/style attrs) active-states)
        ;; CSS Grid single-cell stack child alignment preserves intrinsic sizing
        stack-align (when (and (:in-stack? ctx) (contains? attrs :alignment))
                      (let [a (:alignment attrs)]
                        (cond
                          (keyword? a) (get stack-grid-alignments a)
                          (and (vector? a) (= 2 (count a)) (every? finite-number? a))
                          {:class "dg-align-custom"
                           :styles [["align-self" "start"] ["justify-self" "start"]]}
                          :else nil)))
        merged-base-styles (cond-> (vec base-styles)
                             stack-align (into (:styles stack-align)))
        merged-reserved (cond-> (vec reserved-styles)
                          (:in-stack? ctx) (conj ["grid-area" "1 / 1"])
                          (:pointer-intercepted? focus-info) (conj ["pointer-events" "none"]))
        dom-id (or explicit-dom-id
                   (when valid-nid?
                     (str (or dom-id-prefix "dao-node-") (encode-dom-key node-id))))
        reserved-prop-names (into #{}
                                  (keep (fn [[p _]]
                                          (cond (keyword? p) (name p)
                                                (string? p) (str/lower-case (str/trim p))
                                                :else nil)))
                                  (cond-> merged-reserved
                                    (= false (:managed? attrs)) (conj ["display" "none"])
                                    (and (= false (:visible? attrs)) (not= false (:managed? attrs)))
                                    (into [["visibility" "hidden"] ["pointer-events" "none"]])))
        pseudo-res (compile-pseudo-class-rules
                     dom-id (:gui/style attrs) theme reserved-prop-names node-id path)
        controlled-props (:controlled-props pseudo-res)
        {:keys [prop-order prop-vals diagnostics]}
        (collect-box-and-style-decls
          attrs resolved-style theme node-id path merged-base-styles merged-reserved)
        ;; Move base declarations for pseudo-controlled properties out of inline
        ;; style="" into the scoped stylesheet base rule so native :hover etc. win!
        base-rule-props (when (and dom-id (seq controlled-props))
                          (filterv #(contains? controlled-props %) prop-order))
        inline-css-parts (mapv #(get prop-vals %)
                               (if (seq base-rule-props)
                                 (remove #(contains? controlled-props %) prop-order)
                                 prop-order))
        base-css-rule (when (seq base-rule-props)
                        (str "#" dom-id " { "
                             (str/join "; " (map #(get prop-vals %) base-rule-props))
                             "; }"))
        all-css-rules (cond-> []
                        base-css-rule (conj base-css-rule)
                        (seq (:rules pseudo-res)) (into (:rules pseudo-res)))
        classes (remove str/blank?
                        (concat (when tag-class [tag-class])
                                (when stack-align [(:class stack-align)])
                                extra-classes))
        a11y-attrs (collect-a11y-attrs attrs default-role disabled?)
        ;; Wire declared :a11y/actions dispatch URL when node-id exists & not pointer-intercepted
        a11y-action-attr (when (and valid-nid?
                                    (not disabled?)
                                    (not (:pointer-intercepted? focus-info))
                                    (set? (:a11y/actions attrs))
                                    (seq (:a11y/actions attrs)))
                           [["data-dao-action" (action-url (:occurrence ctx) node-id)]])
        base-pairs (cond-> []
                     dom-id (conj ["id" dom-id])
                     (seq classes) (conj ["class" (str/join " " classes)])
                     valid-nid? (conj ["data-dao-node" (encode-target-id node-id)])
                     (some? gui-id) (conj ["data-dao-gui-id" (encode-target-id gui-id)])
                     (= false (:managed? attrs)) (conj ["hidden" true])
                     (seq inline-css-parts) (conj ["style" (str/join "; " inline-css-parts)])
                     true (into a11y-attrs)
                     (seq a11y-action-attr) (into a11y-action-attr)
                     true (into (:attrs focus-info))
                     (seq extra-attrs) (into extra-attrs))
        all-diags (cond-> (into diagnostics (:diagnostics pseudo-res))
                    missing-nid-diag (conj missing-nid-diag)
                    int-states-diag (conj int-states-diag)
                    (:diagnostic focus-info) (conj (:diagnostic focus-info)))]
    {:attrs base-pairs
     :dom-id dom-id
     :node-id node-id
     :valid-node-id? valid-nid?
     :disabled? disabled?
     :pointer-intercepted? (:pointer-intercepted? focus-info)
     :wheel-intercepted? (:wheel-intercepted? focus-info)
     :outside-active-trap? (:outside-active-trap? focus-info)
     :css-rules all-css-rules
     :focus-entries (if-let [rec (:record focus-info)] [rec] [])
     :diagnostics all-diags
     :child-ctx (dissoc (:child-ctx focus-info) :in-stack?)}))


;; --- Specific Primitive Lowerers ---

(defn- render-flex
  [tag attrs children ctx path]
  (let [row? (= tag :gui/row)
        wrap? (= tag :gui/wrap)
        dir (cond
              row? "row"
              (= tag :gui/column) "column"
              (= :column (:direction attrs)) "column"
              :else "row")
        cls (cond row? "dg-row" wrap? "dg-wrap" :else "dg-col")
        main-align (get main-align-css (:main-align attrs))
        cross-align (get cross-align-css (:cross-align attrs))
        base-styles (cond-> [["display" "flex"]
                             ["flex-direction" dir]]
                      wrap? (conj ["flex-wrap" "wrap"])
                      (some? (:gap attrs)) (conj ["gap" (:gap attrs)])
                      (some? (:row-gap attrs)) (conj ["row-gap" (:row-gap attrs)])
                      (some? (:column-gap attrs)) (conj ["column-gap" (:column-gap attrs)])
                      main-align (conj ["justify-content" main-align])
                      cross-align (conj ["align-items" cross-align]))
        link? (or (contains? attrs :href) (= :link (:a11y/role attrs)))
        on-tap? (or (some? (:on-tap attrs)) (some? (:action/id attrs)))
        disabled? (node-disabled? attrs ctx)
        has-nested-interactive? (boolean (some interactive-descendant? children))
        native-button? (and on-tap? (not link?) (not has-nested-interactive?))
        el-tag (cond
                 (and link? (not has-nested-interactive?)) "a"
                 native-button? "button"
                 :else "div")
        url-res (when (contains? attrs :href)
                  (sanitize-url (:href attrs) (:node-id attrs) path))
        common (build-common-attrs cls attrs ctx path
                                   {:default-role (when (and on-tap? (= "div" el-tag)) :button)
                                    :inherent-focusable? (or on-tap? link?)
                                    :base-styles base-styles
                                    :require-node-id? on-tap?})
        allow-ptr? (and (not disabled?) (not (:pointer-intercepted? common)))
        action-attrs (when (and on-tap? allow-ptr? (:valid-node-id? common))
                       (interactive-action-attrs (:occurrence ctx) (:node-id common)
                                                 (:action/id attrs) "click" (= "div" el-tag)))
        final-attrs (cond-> (:attrs common)
                      (= "button" el-tag) (conj ["type" "button"])
                      (and (= "button" el-tag) disabled?) (conj ["disabled" true])
                      (and (= "a" el-tag) allow-ptr? url-res (:ok? url-res))
                      (conj ["href" (:url url-res)])
                      (seq action-attrs) (into action-attrs))
        kids (render-children children (:child-ctx common) path)
        diags (cond-> (into (:diagnostics common) (:diagnostics kids))
                (and url-res (not (:ok? url-res))) (conj (:diagnostic url-res)))]
    {:html (html-el el-tag final-attrs (:html kids))
     :css-rules (into (:css-rules common) (:css-rules kids))
     :signals (:signals kids)
     :focus-entries (into (:focus-entries common) (:focus-entries kids))
     :diagnostics diags}))


(defn- render-grid
  [attrs children ctx path]
  (let [node-id (:node-id attrs)
        col-res (when (contains? attrs :columns)
                  (lower-grid-tracks (:columns attrs) node-id path))
        row-res (when (contains? attrs :rows)
                  (lower-grid-tracks (:rows attrs) node-id path))
        cross-align (get cross-align-css (:cross-align attrs))
        base-styles (cond-> [["display" "grid"]]
                      (seq (:tokens col-res))
                      (conj ["grid-template-columns" (str/join " " (:tokens col-res))])
                      (seq (:tokens row-res))
                      (conj ["grid-template-rows" (str/join " " (:tokens row-res))])
                      (some? (:gap attrs)) (conj ["gap" (:gap attrs)])
                      (some? (:row-gap attrs)) (conj ["row-gap" (:row-gap attrs)])
                      (some? (:column-gap attrs)) (conj ["column-gap" (:column-gap attrs)])
                      cross-align (conj ["align-items" cross-align]))
        common (build-common-attrs "dg-grid" attrs ctx path {:base-styles base-styles})
        kids (render-children children (:child-ctx common) path)]
    {:html (html-el "div" (:attrs common) (:html kids))
     :css-rules (into (:css-rules common) (:css-rules kids))
     :signals (:signals kids)
     :focus-entries (into (:focus-entries common) (:focus-entries kids))
     :diagnostics (vec (concat (:diagnostics col-res)
                               (:diagnostics row-res)
                               (:diagnostics common)
                               (:diagnostics kids)))}))


(defn- render-stack
  [attrs children ctx path]
  (let [common (build-common-attrs "dg-stack" attrs ctx path
                                   {:base-styles [["display" "grid"]]})
        stack-ctx (assoc (:child-ctx common) :in-stack? true)
        kids (render-children children stack-ctx path)]
    {:html (html-el "div" (:attrs common) (:html kids))
     :css-rules (into (:css-rules common) (:css-rules kids))
     :signals (:signals kids)
     :focus-entries (into (:focus-entries common) (:focus-entries kids))
     :diagnostics (into (:diagnostics common) (:diagnostics kids))}))


(defn- render-overlay
  [attrs children ctx path]
  (let [raw-prec (:op/precedence attrs 0)
        valid-prec? (and (integer? raw-prec) (<= 0 raw-prec 4294967295))
        prec (if valid-prec? raw-prec 0)
        z-idx (+ overlay-base-z-index prec)
        pos-mode (if (:anchor attrs) "absolute" "fixed")
        backdrop? (true? (:backdrop? attrs))
        cls (if backdrop? "dg-overlay dg-overlay-backdrop" "dg-overlay")
        reserved-styles (cond-> [["position" pos-mode]
                                 ["z-index" z-idx]]
                          backdrop? (conj ["inset" "0px"]))
        extra (cond-> [["data-dao-precedence" (str prec)]]
                (some? (:anchor attrs)) (conj ["data-dao-anchor" (encode-target-id (:anchor attrs))])
                (true? (:focus/trap? attrs)) (conj ["aria-modal" "true"]))
        prec-diag (when-not valid-prec?
                    {:severity :warning
                     :code :yang.html/invalid-style-value
                     :property :op/precedence
                     :value raw-prec
                     :node-id (:node-id attrs)
                     :path path})
        common (build-common-attrs cls attrs ctx path
                                   {:reserved-styles reserved-styles
                                    :extra-attrs extra})
        kids (render-children children (:child-ctx common) path)]
    {:html (html-el "div" (:attrs common) (:html kids))
     :css-rules (into (:css-rules common) (:css-rules kids))
     :signals (:signals kids)
     :focus-entries (into (:focus-entries common) (:focus-entries kids))
     :diagnostics (cond-> (into (:diagnostics common) (:diagnostics kids))
                    prec-diag (conj prec-diag))}))


(defn- render-text
  [attrs children ctx path]
  (let [role (:a11y/role attrs)
        link? (or (contains? attrs :href) (= :link role))
        on-tap? (or (some? (:on-tap attrs)) (some? (:action/id attrs)))
        disabled? (node-disabled? attrs ctx)
        el-tag (cond
                 link? "a"
                 on-tap? "button"
                 (= :heading role) (heading-tag attrs)
                 (or (= :paragraph role) (:block? attrs)) "p"
                 :else "span")
        url-res (when (contains? attrs :href)
                  (sanitize-url (:href attrs) (:node-id attrs) path))
        common (build-common-attrs "dg-text" attrs ctx path
                                   {:inherent-focusable? (or link? on-tap?)
                                    :require-node-id? on-tap?})
        allow-ptr? (and (not disabled?) (not (:pointer-intercepted? common)))
        action-attrs (when (and on-tap? allow-ptr? (:valid-node-id? common))
                       (interactive-action-attrs (:occurrence ctx) (:node-id common)
                                                 (:action/id attrs) "click" false))
        final-attrs (cond-> (:attrs common)
                      (= "button" el-tag) (conj ["type" "button"])
                      (and (= "button" el-tag) disabled?) (conj ["disabled" true])
                      (and (= "a" el-tag) allow-ptr? url-res (:ok? url-res))
                      (conj ["href" (:url url-res)])
                      (seq action-attrs) (into action-attrs))
        text-val (or (:value attrs) (:text attrs))
        text-html (if (some? text-val) (escape-html text-val) "")
        kids (if (seq children)
               (render-children children (:child-ctx common) path)
               {:html "" :css-rules [] :signals {} :focus-entries [] :diagnostics []})
        diags (cond-> (into (:diagnostics common) (:diagnostics kids))
                (and url-res (not (:ok? url-res))) (conj (:diagnostic url-res)))]
    {:html (html-el el-tag final-attrs (str text-html (:html kids)))
     :css-rules (into (:css-rules common) (:css-rules kids))
     :signals (:signals kids)
     :focus-entries (into (:focus-entries common) (:focus-entries kids))
     :diagnostics diags}))


(defn- render-rich-text
  [attrs children ctx path]
  (let [role (:a11y/role attrs)
        link? (or (contains? attrs :href) (= :link role))
        el-tag (cond
                 link? "a"
                 (= :heading role) (heading-tag attrs)
                 :else "p")
        url-res (when (contains? attrs :href)
                  (sanitize-url (:href attrs) (:node-id attrs) path))
        common (build-common-attrs "dg-rich-text" attrs ctx path
                                   {:inherent-focusable? link?})
        allow-ptr? (and (not (:disabled? common)) (not (:pointer-intercepted? common)))
        final-attrs (cond-> (:attrs common)
                      (and (= "a" el-tag) allow-ptr? url-res (:ok? url-res))
                      (conj ["href" (:url url-res)]))
        theme (:gui/theme (:child-ctx common))
        spans (if (sequential? (:spans attrs)) (:spans attrs) [])
        span-results
        (map-indexed
          (fn [idx span]
            (if (map? span)
              (let [span-text (escape-html (or (:text span) (:value span) ""))
                    {:keys [css-parts diagnostics]}
                    (collect-box-and-style-decls
                      span {} theme (:node-id common) (conj path :spans idx) [] [])
                    span-attrs (cond-> []
                                 (seq css-parts) (conj ["style" (str/join "; " css-parts)]))]
                {:html (html-el "span" span-attrs span-text)
                 :diagnostics diagnostics})
              {:html (escape-html span) :diagnostics []}))
          spans)
        kids (if (seq children)
               (render-children children (:child-ctx common) path)
               {:html "" :css-rules [] :signals {} :focus-entries [] :diagnostics []})
        inner (str (apply str (map :html span-results)) (:html kids))
        diags (cond-> (vec (concat (:diagnostics common)
                                   (mapcat :diagnostics span-results)
                                   (:diagnostics kids)))
                (and url-res (not (:ok? url-res))) (conj (:diagnostic url-res)))]
    {:html (html-el el-tag final-attrs inner)
     :css-rules (into (:css-rules common) (:css-rules kids))
     :signals (:signals kids)
     :focus-entries (into (:focus-entries common) (:focus-entries kids))
     :diagnostics diags}))


(defn- render-image
  [attrs ctx path]
  (let [node-id (:node-id attrs)
        raw-src (let [src (or (:src attrs) (:url attrs) (:image/source attrs))]
                  (cond
                    (string? src) src
                    (and (vector? src) (= :url (first src)) (string? (second src))) (second src)
                    :else src))
        url-res (when (some? raw-src) (sanitize-url raw-src node-id path))
        alt-text (or (:alt attrs) (:a11y/label attrs) "")
        fit (or (:object-fit attrs) (:fit attrs))
        base-styles (cond-> []
                      (some? fit) (conj ["object-fit" fit]))
        iw (or (:intrinsic-width attrs) (when (layout-number? (:width attrs)) (:width attrs)))
        ih (or (:intrinsic-height attrs) (when (layout-number? (:height attrs)) (:height attrs)))
        extra (cond-> []
                (and url-res (:ok? url-res)) (conj ["src" (:url url-res)])
                true (conj ["alt" (str alt-text)])
                (and (layout-number? iw) (>= (double iw) 0.0)) (conj ["width" (format-number iw)])
                (and (layout-number? ih) (>= (double ih) 0.0)) (conj ["height" (format-number ih)]))
        common (build-common-attrs "dg-image" attrs ctx path
                                   {:base-styles base-styles
                                    :extra-attrs extra})
        diags (cond-> (:diagnostics common)
                (and url-res (not (:ok? url-res))) (conj (:diagnostic url-res)))]
    {:html (html-el "img" (:attrs common))
     :css-rules (:css-rules common)
     :signals {}
     :focus-entries (:focus-entries common)
     :diagnostics diags}))


(defn- render-button-or-link
  [attrs children ctx path]
  (let [disabled? (node-disabled? attrs ctx)
        link? (or (contains? attrs :href) (= :link (:a11y/role attrs)))
        url-res (when (contains? attrs :href)
                  (sanitize-url (:href attrs) (:node-id attrs) path))
        wants-dispatch? (or (not link?) (some? (:on-tap attrs)) (some? (:action/id attrs)))
        common (build-common-attrs (if link? "dg-link" "dg-button") attrs ctx path
                                   {:inherent-focusable? true
                                    :require-node-id? wants-dispatch?})
        allow-ptr? (and (not disabled?) (not (:pointer-intercepted? common)))
        action-attrs (when (and wants-dispatch? allow-ptr? (:valid-node-id? common))
                       (interactive-action-attrs (:occurrence ctx) (:node-id common)
                                                 (:action/id attrs) "click" false))
        final-attrs (cond-> (:attrs common)
                      (not link?) (conj ["type" "button"])
                      (and (not link?) disabled?) (conj ["disabled" true])
                      (and link? allow-ptr? url-res (:ok? url-res)) (conj ["href" (:url url-res)])
                      (seq action-attrs) (into action-attrs))
        label-html (if (string? (:label attrs)) (escape-html (:label attrs)) "")
        kids (if (seq children)
               (render-children children (:child-ctx common) path)
               {:html "" :css-rules [] :signals {} :focus-entries [] :diagnostics []})
        diags (cond-> (into (:diagnostics common) (:diagnostics kids))
                (and url-res (not (:ok? url-res))) (conj (:diagnostic url-res)))]
    {:html (html-el (if link? "a" "button") final-attrs (str label-html (:html kids)))
     :css-rules (into (:css-rules common) (:css-rules kids))
     :signals (:signals kids)
     :focus-entries (into (:focus-entries common) (:focus-entries kids))
     :diagnostics diags}))


(defn- render-toggle
  [attrs children ctx path]
  (let [gui-id (:gui/id attrs)
        disabled? (node-disabled? attrs ctx)
        wstate (resolve-widget-state attrs ctx)
        checked? (boolean (cond
                            (contains? wstate :checked?) (:checked? wstate)
                            (contains? wstate :value) (:value wstate)
                            (contains? attrs :checked?) (:checked? attrs)
                            (contains? attrs :value) (:value attrs)
                            :else false))
        checkbox-variant? (or (= :checkbox (:variant attrs))
                              (= :checkbox (:control attrs)))
        signals (if (some? gui-id)
                  {(encode-target-id gui-id) checked?}
                  {})]
    (if checkbox-variant?
      (let [common (build-common-attrs "dg-toggle-input" attrs ctx path
                                       {:inherent-focusable? true
                                        :require-node-id? true})
            allow-ptr? (and (not disabled?) (not (:pointer-intercepted? common)))
            action-attrs (when (and allow-ptr? (:valid-node-id? common))
                           (interactive-action-attrs (:occurrence ctx) (:node-id common)
                                                     (:action/id attrs) "change" false))
            final-attrs (cond-> (:attrs common)
                          true (conj ["type" "checkbox"])
                          checked? (conj ["checked" true])
                          disabled? (conj ["disabled" true])
                          (seq action-attrs) (into action-attrs))
            label-text (or (:label attrs) (:a11y/label attrs))
            kids (if (seq children)
                   (render-children children (:child-ctx common) path)
                   {:html "" :css-rules [] :signals {} :focus-entries [] :diagnostics []})
            input-html (html-el "input" final-attrs)
            label-span (when (string? label-text)
                         (html-el "span" [] (escape-html label-text)))]
        {:html (html-el "label" [["class" "dg-toggle"]] (str input-html label-span (:html kids)))
         :css-rules (into (:css-rules common) (:css-rules kids))
         :signals (merge-signals signals (:signals kids))
         :focus-entries (into (:focus-entries common) (:focus-entries kids))
         :diagnostics (into (:diagnostics common) (:diagnostics kids))})
      (let [common (build-common-attrs "dg-toggle" attrs ctx path
                                       {:default-role :switch
                                        :inherent-focusable? true
                                        :require-node-id? true})
            allow-ptr? (and (not disabled?) (not (:pointer-intercepted? common)))
            action-attrs (when (and allow-ptr? (:valid-node-id? common))
                           (interactive-action-attrs (:occurrence ctx) (:node-id common)
                                                     (:action/id attrs) "click" false))
            final-attrs (cond-> (:attrs common)
                          true (conj ["type" "button"]
                                     ["aria-checked" (if checked? "true" "false")])
                          disabled? (conj ["disabled" true])
                          (seq action-attrs) (into action-attrs))
            label-html (if (string? (:label attrs)) (escape-html (:label attrs)) "")
            kids (if (seq children)
                   (render-children children (:child-ctx common) path)
                   {:html "" :css-rules [] :signals {} :focus-entries [] :diagnostics []})]
        {:html (html-el "button" final-attrs (str label-html (:html kids)))
         :css-rules (into (:css-rules common) (:css-rules kids))
         :signals (merge-signals signals (:signals kids))
         :focus-entries (into (:focus-entries common) (:focus-entries kids))
         :diagnostics (into (:diagnostics common) (:diagnostics kids))}))))


(defn- safe-signal-key
  "Deterministic alphanumeric signal key safe for `data-bind:<key>`."
  [id]
  (str "daoVal_" (str/replace (encode-dom-key id) "-" "_2D")))


(defn- render-text-editor
  [tag attrs ctx path]
  (let [textarea? (= tag :gui/text-area)
        gui-id (:gui/id attrs)
        disabled? (node-disabled? attrs ctx)
        readonly? (boolean (or (:readonly? attrs)
                               (and (set? (:a11y/states attrs))
                                    (contains? (:a11y/states attrs) :readonly))))
        wstate (resolve-widget-state attrs ctx)
        value (str (cond
                     (contains? wstate :value) (or (:value wstate) "")
                     (contains? attrs :value) (or (:value attrs) "")
                     :else ""))
        preedit (get-in wstate [:preedit :text])
        input-type (let [t (:input-type attrs :text)]
                     (if (contains? allowed-input-types t) (name t) "text"))
        common (build-common-attrs (if textarea? "dg-text-area" "dg-text-input") attrs ctx path
                                   {:inherent-focusable? true
                                    :require-node-id? true})
        occ (:occurrence ctx)
        nid (:node-id common)
        can-observe? (and (:valid-node-id? common)
                          (not disabled?)
                          (not (:outside-active-trap? common)))
        sig-key (when (some? gui-id) (safe-signal-key gui-id))
        ;; Distinct, typed observation bindings using fixed static Datastar expressions
        obs-attrs (when can-observe?
                    (cond-> [["data-dao-action" (action-url occ nid)]
                             ["data-dao-ime" "true"]
                             ["data-dao-obs-focus" (action-url occ nid :focus)]
                             ["data-dao-obs-blur" (action-url occ nid :blur)]
                             ["data-dao-obs-input" (action-url occ nid :text-input)]
                             ["data-dao-obs-change" (action-url occ nid :text-commit)]
                             ["data-dao-obs-comp-start" (action-url occ nid :ime-start)]
                             ["data-dao-obs-comp-update" (action-url occ nid :ime-preedit)]
                             ["data-dao-obs-comp-end" (action-url occ nid :ime-end)]
                             ["data-on:focus" "@post(el.dataset.daoObsFocus)"]
                             ["data-on:blur" "@post(el.dataset.daoObsBlur)"]
                             ["data-on:input" "@post(el.dataset.daoObsInput)"]
                             ["data-on:change" "@post(el.dataset.daoObsChange)"]
                             ["data-on:compositionstart" "@post(el.dataset.daoObsCompStart)"]
                             ["data-on:compositionupdate" "@post(el.dataset.daoObsCompUpdate)"]
                             ["data-on:compositionend" "@post(el.dataset.daoObsCompEnd)"]]
                      sig-key (conj ["data-bind" sig-key]
                                    ["data-dao-value-signal" sig-key])))
        final-attrs (cond-> (:attrs common)
                      (not textarea?) (conj ["type" input-type]
                                            ["value" value])
                      (some? gui-id) (conj ["name" (encode-target-id gui-id)])
                      (string? (:placeholder attrs)) (conj ["placeholder" (:placeholder attrs)])
                      (string? (:autocomplete attrs)) (conj ["autocomplete" (:autocomplete attrs)])
                      (and textarea? (integer? (:rows attrs)) (pos? (:rows attrs)))
                      (conj ["rows" (str (:rows attrs))])
                      disabled? (conj ["disabled" true])
                      readonly? (conj ["readonly" true])
                      (seq obs-attrs) (into obs-attrs)
                      (string? preedit) (conj ["data-dao-preedit" preedit]))
        signals (cond-> {}
                  (some? gui-id) (assoc (encode-target-id gui-id) value)
                  sig-key (assoc sig-key value))]
    {:html (if textarea?
             (html-el "textarea" final-attrs (escape-html value))
             (html-el "input" final-attrs))
     :css-rules (:css-rules common)
     :signals signals
     :focus-entries (:focus-entries common)
     :diagnostics (:diagnostics common)}))


(defn- render-scroll
  [attrs children ctx path]
  (let [raw-axis (if (contains? attrs :axis) (:axis attrs) :y)
        valid-axis? (contains? allowed-scroll-axes raw-axis)
        axis (if valid-axis? raw-axis :y)
        axis-diag (when-not valid-axis?
                    {:severity :warning
                     :code :yang.html/invalid-style-value
                     :property :axis
                     :value raw-axis
                     :node-id (:node-id attrs)
                     :path path})
        [ox-css oy-css] (case axis
                          :x ["auto" "hidden"]
                          :free ["auto" "auto"]
                          :both ["auto" "auto"]
                          ["hidden" "auto"])
        wstate (resolve-widget-state attrs ctx)
        offset (or (:scroll-offset wstate) (:offset wstate) (:offset attrs) [0 0])
        [ox oy] (if (and (vector? offset) (= 2 (count offset)) (every? layout-number? offset))
                  offset
                  [0 0])
        can-scroll (:scroll/can-scroll attrs)
        common (build-common-attrs "dg-scroll" attrs ctx path
                                   {:base-styles [["overflow-x" ox-css]
                                                  ["overflow-y" oy-css]]})
        occ (:occurrence ctx)
        nid (:node-id common)
        can-obs? (and (:valid-node-id? common)
                      (not (:disabled? common))
                      (not (:wheel-intercepted? common)))
        obs-attrs (cond-> [["data-dao-scroll-axis" (name axis)]
                           ["data-dao-scroll-offset" (str (format-number ox) "," (format-number oy))]]
                    (and (set? can-scroll) (seq can-scroll))
                    (conj ["data-dao-can-scroll"
                           (str/join " " (sort (map name (filter keyword? can-scroll))))])
                    can-obs?
                    (into [["data-dao-obs-scroll" (action-url occ nid :scroll)]
                           ["data-dao-obs-wheel" (action-url occ nid :wheel)]
                           ["data-on:scroll" "@post(el.dataset.daoObsScroll)"]
                           ["data-on:wheel" "@post(el.dataset.daoObsWheel)"]]))
        final-attrs (into (:attrs common) obs-attrs)
        kids (render-children children (:child-ctx common) path)]
    {:html (html-el "div" final-attrs (:html kids))
     :css-rules (into (:css-rules common) (:css-rules kids))
     :signals (:signals kids)
     :focus-entries (into (:focus-entries common) (:focus-entries kids))
     :diagnostics (cond-> (into (:diagnostics common) (:diagnostics kids))
                    axis-diag (conj axis-diag))}))


(defn- extract-row-identity
  "Resolve stable logical row identity. When `:row/identity :index` (or
   `:index-is-identity? true`) is explicitly declared, REQUIRES an explicit
   container `:node-id` (never falling back to `:gui/id`) to emit dispatchable
   row identities; if missing, emits `:yang.html/missing-node-id` and returns
   a path-qualified non-dispatching wrapper key."
  [container-attrs container-path rendered-item index path]
  (let [item-attrs (if (and (vector? rendered-item) (map? (second rendered-item)))
                     (second rendered-item)
                     {})
        explicit-id (or (:row/id item-attrs)
                        (:node-id item-attrs)
                        (when-let [id-fn (:row-id-fn container-attrs)]
                          (when (fn? id-fn) (id-fn index)))
                        (when-let [ids (:row-ids container-attrs)]
                          (when (and (sequential? ids) (< index (count ids)))
                            (nth ids index))))
        index-identity? (or (= :index (:row/identity container-attrs))
                            (true? (:index-is-identity? container-attrs)))]
    (cond
      (valid-target-id? explicit-id)
      {:row-id explicit-id :stable? true :wrapper-key explicit-id :diagnostic nil}

      index-identity?
      (if (valid-target-id? (:node-id container-attrs))
        (let [rid [:row-index (:node-id container-attrs) index]]
          {:row-id rid :stable? true :wrapper-key rid :diagnostic nil})
        {:row-id nil
         :stable? false
         :wrapper-key [:row-wrapper container-path index]
         :diagnostic {:severity :warning
                      :code :yang.html/missing-node-id
                      :index index
                      :gui/id (:gui/id container-attrs)
                      :path path}})

      :else
      {:row-id nil
       :stable? false
       :wrapper-key nil
       :diagnostic {:severity :warning
                    :code :yang.html/missing-stable-row-id
                    :index index
                    :path path}})))


(defn- row-selected?
  [container-attrs wstate row-id]
  (when (some? row-id)
    (let [sel (or (:selection wstate)
                  (:gui/selection wstate)
                  (:gui/selection container-attrs)
                  (:selection container-attrs))
          selected-set (cond
                         (map? sel) (:selected sel)
                         (set? sel) sel
                         :else nil)]
      (boolean (and (set? selected-set) (contains? selected-set row-id))))))


(defn- render-table-row-node
  "Render one semantic table row <tr> whose DOM `id` is keyed strictly by
   logical `row-id` (`dao-row-<key>`), independently of any distinct `:node-id`
   dispatch target."
  [item row-id wrapper-key stable? row-index est-height selected? ctx path]
  (let [[tag raw-attrs children] (if (and (vector? item) (keyword? (first item)))
                                   (normalize-hiccup item)
                                   [:gui/table-row {} [item]])
        row-target (when stable? (or (when (valid-target-id? (:node-id raw-attrs))
                                       (:node-id raw-attrs))
                                     row-id))
        wrapper-dom-id (when (some? wrapper-key) (str "dao-row-" (encode-dom-key wrapper-key)))
        row-attrs (cond-> (if stable?
                            (assoc raw-attrs :node-id row-target)
                            (dissoc raw-attrs :node-id :on-tap :action/id))
                    selected? (update :a11y/states (fnil conj #{}) :selected))
        measured? (and (layout-number? (:height raw-attrs)) (pos? (double (:height raw-attrs))))
        base-styles (when (and (not measured?) (layout-number? est-height) (pos? (double est-height)))
                      [["height" est-height]])
        on-tap? (and stable? (or (some? (:on-tap row-attrs)) (some? (:action/id row-attrs))))
        disabled? (node-disabled? row-attrs ctx)
        common (build-common-attrs "dg-table-row" row-attrs ctx path
                                   {:explicit-node-id row-target
                                    :explicit-dom-id wrapper-dom-id
                                    :inherent-focusable? (and stable?
                                                              (or on-tap? (true? (:gui/focusable row-attrs))))
                                    :base-styles base-styles})
        allow-ptr? (and on-tap? (not disabled?) (not (:pointer-intercepted? common)))
        action-attrs (when (and allow-ptr? (:valid-node-id? common))
                       (interactive-action-attrs (:occurrence ctx)
                                                 (:node-id common)
                                                 (:action/id row-attrs)
                                                 "click" true))
        extra (cond-> [["data-dao-row-index" (str row-index)]
                       ["aria-rowindex" (str (inc row-index))]]
                stable? (conj ["data-dao-row-id" (encode-target-id row-id)])
                (seq action-attrs) (into action-attrs))
        final-attrs (into (:attrs common) extra)
        cell-results
        (if (contains? #{:gui/table-row :tr :gui/row :row} tag)
          (map-indexed
            (fn [cidx cell]
              (let [res (render-node cell (:child-ctx common) (conj path cidx))]
                (assoc res :html (html-el "td" [["class" "dg-table-cell"]] (:html res)))))
            children)
          (let [res (render-node item (:child-ctx common) (conj path 0))]
            [(assoc res :html (html-el "td" [["class" "dg-table-cell"]] (:html res)))]))
        merged (merge-child-results cell-results)]
    {:html (html-el "tr" final-attrs (:html merged))
     :css-rules (into (:css-rules common) (:css-rules merged))
     :signals (:signals merged)
     :focus-entries (into (:focus-entries common) (:focus-entries merged))
     :diagnostics (into (:diagnostics common) (:diagnostics merged))
     :measured-height (when measured? (double (:height raw-attrs)))}))


(defn- render-list-item-node
  "Render one semantic list item <li> ALWAYS keyed on the <li> wrapper via
   `id=\"dao-row-<key>\"` when `wrapper-key` is present, preserving distinct
   nested control `id=\"dao-node-<key>\"` identities."
  [item row-id wrapper-key stable? row-index est-height selected? ctx path]
  (let [vec-with-attrs? (and (vector? item) (map? (second item)))
        item-attrs (if vec-with-attrs? (second item) {})
        inner-owns-node-id? (and vec-with-attrs? (valid-target-id? (:node-id item-attrs)))
        measured? (and (layout-number? (:height item-attrs)) (pos? (double (:height item-attrs))))
        base-styles (when (and (not measured?) (layout-number? est-height) (pos? (double est-height)))
                      [["height" est-height]])
        li-attrs (if (not stable?)
                   {}
                   (if inner-owns-node-id?
                     (cond-> {}
                       selected? (assoc :a11y/states #{:selected}))
                     (cond-> (assoc (select-keys item-attrs
                                                 [:gui/id :on-tap :action/id :a11y/label
                                                  :a11y/states :focus/order :focus/scope
                                                  :gui/focusable])
                                    :node-id row-id)
                       selected? (update :a11y/states (fnil conj #{}) :selected))))
        on-tap? (and stable?
                     (not inner-owns-node-id?)
                     (or (some? (:on-tap li-attrs)) (some? (:action/id li-attrs))))
        disabled? (node-disabled? li-attrs ctx)
        wrapper-dom-id (when (some? wrapper-key) (str "dao-row-" (encode-dom-key wrapper-key)))
        common (build-common-attrs "dg-list-item" li-attrs ctx path
                                   {:explicit-node-id (when (and stable? (not inner-owns-node-id?))
                                                        row-id)
                                    :explicit-dom-id wrapper-dom-id
                                    :inherent-focusable? on-tap?
                                    :base-styles base-styles})
        allow-ptr? (and on-tap? (not disabled?) (not (:pointer-intercepted? common)))
        action-attrs (when (and allow-ptr? (:valid-node-id? common))
                       (interactive-action-attrs (:occurrence ctx) row-id (:action/id li-attrs)
                                                 "click" true))
        extra (cond-> [["data-dao-row-index" (str row-index)]]
                wrapper-dom-id (conj ["id" wrapper-dom-id])
                stable? (conj ["data-dao-row-id" (encode-target-id row-id)])
                (seq action-attrs) (into action-attrs))
        final-attrs (into (:attrs common) extra)
        effective-item (cond
                         (not stable?)
                         (if vec-with-attrs?
                           (update item 1 dissoc :on-tap :action/id)
                           item)

                         (and inner-owns-node-id? selected?)
                         (update item 1 update :a11y/states (fnil conj #{}) :selected)

                         (and vec-with-attrs? (not inner-owns-node-id?))
                         (update item 1 dissoc :row/id :on-tap :action/id :gui/focusable
                                 :focus/order :focus/scope :a11y/states)

                         :else item)
        inner (render-node effective-item (:child-ctx common) (conj path 0))]
    {:html (html-el "li" final-attrs (:html inner))
     :css-rules (into (:css-rules common) (:css-rules inner))
     :signals (:signals inner)
     :focus-entries (into (:focus-entries common) (:focus-entries inner))
     :diagnostics (into (:diagnostics common) (:diagnostics inner))
     :measured-height (when measured? (double (:height item-attrs)))}))


(defn- find-anchor-row-index
  "Locate the current index of `anchor-row-id` using :row-ids or :row-id-fn."
  [attrs item-count anchor-row-id]
  (when (some? anchor-row-id)
    (cond
      (sequential? (:row-ids attrs))
      (first (keep-indexed (fn [i id] (when (= id anchor-row-id) i)) (:row-ids attrs)))

      (fn? (:row-id-fn attrs))
      (let [id-fn (:row-id-fn attrs)]
        (first (keep (fn [i] (when (= (id-fn i) anchor-row-id) i))
                     (range (min item-count 100000)))))

      :else nil)))


(defn- render-list-or-table
  [tag attrs children ctx path]
  (let [table? (= tag :gui/table)
        ordered? (and (not table?) (true? (:ordered? attrs)))
        wstate (resolve-widget-state attrs ctx)
        virtual? (and (contains? attrs :item-count) (fn? (:render-item attrs)))
        columns (or (:columns attrs) (:gui/columns attrs))
        col-count (max 1 (if (sequential? columns) (count columns) 1))]
    (if virtual?
      (let [item-count (:item-count attrs 0)
            item-extent (:item-extent attrs 32)
            extent-index (or (:extent-index attrs)
                             (when-let [gid (:gui/id attrs)]
                               (get-in ctx [:extent-indices gid]))
                             (when-let [nid (:node-id attrs)]
                               (get-in ctx [:extent-indices nid])))
            viewport-height (or (when (layout-number? (:viewport-height attrs)) (:viewport-height attrs))
                                (when (layout-number? (:height attrs)) (:height attrs))
                                (when (layout-number? (:max-height attrs)) (:max-height attrs))
                                (when (layout-number? (second (:viewport-size ctx)))
                                  (second (:viewport-size ctx)))
                                400)
            ;; Optional [stable-row-id intra-row-offset] anchor reconstruction
            scroll-anchor (or (:scroll-anchor wstate) (:scroll-anchor attrs))
            [anchor-in-id anchor-in-intra] (when (and (vector? scroll-anchor)
                                                      (= 2 (count scroll-anchor))
                                                      (layout-number? (second scroll-anchor)))
                                             scroll-anchor)
            base-offset (or (:viewport-offset wstate)
                            (when-let [so (:scroll-offset wstate)]
                              (when (and (vector? so) (layout-number? (second so))) (second so)))
                            (:viewport-offset attrs)
                            0)
            ;; Build container common attrs FIRST so virtualized rows inherit
            ;; focus scope, trap state, visibility, interception, and theme!
            base-styles (cond-> [["overflow-y" "auto"]]
                          (and (layout-number? viewport-height) (pos? (double viewport-height)))
                          (conj ["height" viewport-height]
                                ["max-height" viewport-height]))
            common (build-common-attrs (if table? "dg-table dg-virtual" "dg-list dg-virtual")
                                       attrs ctx path
                                       {:base-styles base-styles})
            row-ctx (:child-ctx common)
            ;; Admit the extent index ONCE before computing either window,
            ;; and reuse that admitted index if an anchor adjusts the offset!
            admitted-index (when (some? extent-index) (admit-extent-index-warm extent-index))
            bad-index? (and (some? extent-index) (nil? admitted-index))
            ;; If a pure estimator function is used with no supplied index, build once too
            effective-index (or admitted-index
                                (when (and (fn? item-extent)
                                           (integer? item-count)
                                           (pos? item-count))
                                  (build-extent-index item-count item-extent)))
            pre-win (compute-virtual-window* item-count item-extent effective-index bad-index?
                                             base-offset viewport-height (:overscan attrs 2))
            anchor-idx (find-anchor-row-index attrs item-count anchor-in-id)
            raw-anchor-off (when (and (some? anchor-idx) (some? anchor-in-intra))
                             ((:offset-fn pre-win) anchor-idx))
            anchor-malformed? (= ::malformed raw-anchor-off)
            pre-win-safe (if anchor-malformed?
                           (compute-virtual-window* item-count item-extent nil true
                                                    base-offset viewport-height (:overscan attrs 2))
                           pre-win)
            effective-index-safe (when-not (or anchor-malformed? (:invalid-extent-index? pre-win-safe))
                                   effective-index)
            bad-index-safe? (or bad-index? anchor-malformed? (:invalid-extent-index? pre-win-safe))
            anchor-off (when (and (some? anchor-idx) (some? anchor-in-intra))
                         (if anchor-malformed?
                           ((:offset-fn pre-win-safe) anchor-idx)
                           raw-anchor-off))
            effective-offset (if (and (some? anchor-off) (number? anchor-off) (some? anchor-in-intra))
                               (max 0.0 (+ (double anchor-off)
                                           (double anchor-in-intra)))
                               (:clamped-offset pre-win-safe))
            win (if (and (some? anchor-idx) (not= effective-offset (:clamped-offset pre-win-safe)))
                  (compute-virtual-window* item-count item-extent effective-index-safe bad-index-safe?
                                           effective-offset viewport-height (:overscan attrs 2))
                  pre-win-safe)
            window-offset (:clamped-offset win)
            indices (:indices win)
            render-item (:render-item attrs)
            extents-fn (:extents-fn win)
            first-vis (:first-visible win)
            ;; Evaluate :render-item ONLY for [first-visible - overscan .. last-visible + overscan]
            rendered-rows
            (mapv (fn [idx]
                    (let [item (render-item idx)
                          {:keys [row-id wrapper-key stable? diagnostic]}
                          (extract-row-identity attrs path item idx (conj path idx))
                          selected? (row-selected? attrs wstate row-id)
                          est (extents-fn idx)
                          row-res (if table?
                                    (render-table-row-node item row-id wrapper-key stable? idx est selected? row-ctx (conj path idx))
                                    (render-list-item-node item row-id wrapper-key stable? idx est selected? row-ctx (conj path idx)))
                          measured (or (:measured-height row-res) est)
                          delta (- measured est)]
                      (assoc row-res
                             :index idx
                             :row-id row-id
                             :stable? stable?
                             :extent-delta delta
                             :diagnostics (cond-> (:diagnostics row-res)
                                            diagnostic (conj diagnostic)))))
                  indices)
            total-delta (reduce + 0.0 (map :extent-delta rendered-rows))
            anchor-delta (reduce + 0.0 (map :extent-delta (filter #(< (:index %) first-vis) rendered-rows)))
            adjusted-total (max 0.0 (+ (:total-extent win) total-delta))
            max-scroll (max 0.0 (- adjusted-total (:viewport-height win)))
            clamped-offset (min max-scroll (max 0.0 (+ window-offset anchor-delta)))
            anchor-row (first (filter #(= first-vis (:index %)) rendered-rows))
            anchor-row-id (or (when (:stable? anchor-row) (:row-id anchor-row)) anchor-in-id)
            anchor-intra (if (and (some? anchor-in-intra) (= anchor-row-id anchor-in-id))
                           (double anchor-in-intra)
                           (let [fv-off ((:offset-fn win) first-vis)]
                             (if (number? fv-off)
                               (max 0.0 (- window-offset (double fv-off)))
                               0.0)))
            top-spacer (:top-spacer win)
            bottom-spacer (:bottom-spacer win)
            occ (:occurrence ctx)
            nid (:node-id common)
            can-obs? (and (:valid-node-id? common)
                          (not (:disabled? common))
                          (not (:wheel-intercepted? common)))
            extra (cond-> [["data-dao-virtual" "true"]
                           ["data-dao-item-count" (str item-count)]
                           ["data-dao-total-extent" (format-number adjusted-total)]
                           ["data-dao-viewport-offset" (format-number clamped-offset)]
                           ["data-dao-scroll-offset" (format-number clamped-offset)]]
                    (some? anchor-row-id)
                    (conj ["data-dao-anchor-row" (encode-target-id anchor-row-id)]
                          ["data-dao-scroll-anchor" (encode-json [(encode-target-id anchor-row-id) anchor-intra])])
                    (seq indices) (conj ["data-dao-window-start" (str (first indices))]
                                        ["data-dao-window-end" (str (peek indices))])
                    can-obs?
                    (into [["data-dao-obs-scroll" (action-url occ nid :scroll)]
                           ["data-dao-obs-wheel" (action-url occ nid :wheel)]
                           ["data-on:scroll" "@post(el.dataset.daoObsScroll)"]
                           ["data-on:wheel" "@post(el.dataset.daoObsWheel)"]]))
            final-attrs (into (:attrs common) extra)
            rows-merged (merge-child-results rendered-rows)
            scroll-key (or (when-let [gid (:gui/id attrs)] (encode-target-id gid))
                           (when (:valid-node-id? common) (encode-target-id (:node-id common))))
            correction-signal (when scroll-key
                                {"daoScrollCorrections"
                                 {scroll-key
                                  (cond-> {:offset clamped-offset
                                           :totalExtent adjusted-total
                                           :viewportHeight (:viewport-height win)}
                                    (some? anchor-row-id)
                                    (assoc :anchorRow (encode-target-id anchor-row-id)
                                           :intraOffset anchor-intra))}})
            merged-signals (merge-signals (:signals rows-merged) correction-signal)
            diags (cond-> (into (:diagnostics common) (:diagnostics rows-merged))
                    (:invalid-extent? win)
                    (conj {:severity :warning
                           :code :yang.html/invalid-style-value
                           :property :item-extent
                           :value item-extent
                           :node-id (:node-id common)
                           :path path})
                    (:invalid-extent-index? win)
                    (conj {:severity :warning
                           :code :yang.html/invalid-extent-index
                           :value extent-index
                           :node-id (:node-id common)
                           :path path}))]
        (if table?
          (let [thead (when (and (sequential? columns) (seq columns))
                        (html-el "thead" []
                                 (html-el "tr" []
                                          (apply str
                                                 (map (fn [col]
                                                        (let [lbl (if (map? col)
                                                                    (or (:label col) (:title col)
                                                                        (when (keyword? (:id col)) (name (:id col)))
                                                                        "col")
                                                                    (str col))]
                                                          (html-el "th" [["scope" "col"]] (escape-html lbl))))
                                                      columns)))))
                top-row (when (pos? top-spacer)
                          (html-el "tr" [["class" "dg-virtual-spacer dg-virtual-spacer-top"]
                                         ["aria-hidden" "true"]]
                                   (html-el "td" [["colspan" (str col-count)]
                                                  ["style" (str "height: " (format-number top-spacer) "px; padding: 0px; border-style: none")]])))
                bot-row (when (pos? bottom-spacer)
                          (html-el "tr" [["class" "dg-virtual-spacer dg-virtual-spacer-bottom"]
                                         ["aria-hidden" "true"]]
                                   (html-el "td" [["colspan" (str col-count)]
                                                  ["style" (str "height: " (format-number bottom-spacer) "px; padding: 0px; border-style: none")]])))
                tbody (html-el "tbody" [] (str top-row (:html rows-merged) bot-row))]
            {:html (html-el "table" final-attrs (str thead tbody))
             :css-rules (into (:css-rules common) (:css-rules rows-merged))
             :signals merged-signals
             :focus-entries (into (:focus-entries common) (:focus-entries rows-merged))
             :diagnostics diags})
          (let [list-tag (if ordered? "ol" "ul")
                top-li (when (pos? top-spacer)
                         (html-el "li" [["class" "dg-virtual-spacer dg-virtual-spacer-top"]
                                        ["aria-hidden" "true"]
                                        ["style" (str "height: " (format-number top-spacer) "px")]]))
                bot-li (when (pos? bottom-spacer)
                         (html-el "li" [["class" "dg-virtual-spacer dg-virtual-spacer-bottom"]
                                        ["aria-hidden" "true"]
                                        ["style" (str "height: " (format-number bottom-spacer) "px")]]))]
            {:html (html-el list-tag final-attrs (str top-li (:html rows-merged) bot-li))
             :css-rules (into (:css-rules common) (:css-rules rows-merged))
             :signals merged-signals
             :focus-entries (into (:focus-entries common) (:focus-entries rows-merged))
             :diagnostics diags})))
      ;; Non-virtualized static :gui/list / :gui/table
      (let [common (build-common-attrs (if table? "dg-table" "dg-list") attrs ctx path {})]
        (if table?
          (let [thead (when (and (sequential? columns) (seq columns))
                        (html-el "thead" []
                                 (html-el "tr" []
                                          (apply str
                                                 (map (fn [col]
                                                        (let [lbl (if (map? col)
                                                                    (or (:label col) (:title col)
                                                                        (when (keyword? (:id col)) (name (:id col)))
                                                                        "col")
                                                                    (str col))]
                                                          (html-el "th" [["scope" "col"]] (escape-html lbl))))
                                                      columns)))))
                row-items (or (seq children) (:rows attrs) [])
                rendered-rows (map-indexed
                                (fn [idx item]
                                  (let [{:keys [row-id wrapper-key stable?]}
                                        (extract-row-identity
                                          (assoc attrs :row/identity :index)
                                          path item idx (conj path idx))
                                        selected? (row-selected? attrs wstate row-id)]
                                    (render-table-row-node item row-id wrapper-key stable? idx nil selected?
                                                           (:child-ctx common) (conj path idx))))
                                row-items)
                merged (merge-child-results rendered-rows)]
            {:html (html-el "table" (:attrs common) (str thead (html-el "tbody" [] (:html merged))))
             :css-rules (into (:css-rules common) (:css-rules merged))
             :signals (:signals merged)
             :focus-entries (into (:focus-entries common) (:focus-entries merged))
             :diagnostics (into (:diagnostics common) (:diagnostics merged))})
          (let [list-tag (if ordered? "ol" "ul")
                items (or (seq children) (:items attrs) [])
                rendered-items (map-indexed
                                 (fn [idx item]
                                   (let [{:keys [row-id wrapper-key stable?]}
                                         (extract-row-identity
                                           (assoc attrs :row/identity :index)
                                           path item idx (conj path idx))
                                         selected? (row-selected? attrs wstate row-id)]
                                     (render-list-item-node item row-id wrapper-key stable? idx nil selected?
                                                            (:child-ctx common) (conj path idx))))
                                 items)
                merged (merge-child-results rendered-items)]
            {:html (html-el list-tag (:attrs common) (:html merged))
             :css-rules (into (:css-rules common) (:css-rules merged))
             :signals (:signals merged)
             :focus-entries (into (:focus-entries common) (:focus-entries merged))
             :diagnostics (into (:diagnostics common) (:diagnostics merged))}))))))


;; --- GPU-Only Nodes vs Declarative Attachment-Specific :gui/surface ---

(defn- render-slot-fallback
  [attrs ctx path]
  (let [node-id (or (:node-id attrs) (:foreign/id attrs) (:target/id attrs))]
    (cond
      (some? (:fallback attrs))
      (render-node (:fallback attrs) ctx (conj path :fallback))

      (string? (:poster attrs))
      (let [url-res (sanitize-url (:poster attrs) node-id (conj path :poster))]
        (if (:ok? url-res)
          {:html (html-el "img" [["class" "dg-slot-poster"]
                                 ["src" (:url url-res)]
                                 ["alt" (str (or (:summary attrs) (:a11y/label attrs) ""))]])
           :css-rules []
           :signals {}
           :focus-entries []
           :diagnostics []}
          {:html (html-el "span" [["class" "dg-slot-fallback"]]
                          (escape-html (or (:summary attrs) (:a11y/label attrs) "")))
           :css-rules []
           :signals {}
           :focus-entries []
           :diagnostics [(:diagnostic url-res)]}))

      (or (string? (:summary attrs)) (string? (:a11y/label attrs)))
      {:html (html-el "span" [["class" "dg-slot-fallback"]]
                      (escape-html (or (:summary attrs) (:a11y/label attrs))))
       :css-rules []
       :signals {}
       :focus-entries []
       :diagnostics []}

      :else
      {:html "" :css-rules [] :signals {} :focus-entries [] :diagnostics []})))


(defn- resolve-slot-identity
  "Resolve explicit semantic slot identity without reusing bare tag names."
  [attrs path]
  (let [explicit (or (:node-id attrs) (:foreign/id attrs) (:target/id attrs))]
    (if (valid-target-id? explicit)
      {:slot-target explicit
       :slot-dom-id (str "dao-slot-" (encode-dom-key explicit))
       :diagnostic nil}
      {:slot-target [:slot path]
       :slot-dom-id (str "dao-slot-" (encode-dom-key [:slot path]))
       :diagnostic {:severity :warning
                    :code :yang.html/missing-node-id
                    :path path}})))


(defn- render-gpu-only-node
  [tag attrs ctx path]
  (let [{:keys [slot-target slot-dom-id diagnostic]} (resolve-slot-identity attrs path)
        common (build-common-attrs "dg-gpu-slot" attrs ctx path {})
        slot-attrs (into [["id" slot-dom-id]
                          ["data-dao-slot" (encode-target-id slot-target)]
                          ["data-dao-slot-kind" (name tag)]
                          ["data-ignore-morph" true]]
                         (remove #(= "id" (first %)) (:attrs common)))
        fallback (render-slot-fallback attrs (:child-ctx common) path)
        gpu-diag {:severity :warning
                  :code :yang.html/unsupported-gpu-node
                  :tag tag
                  :node-id slot-target
                  :slot-id slot-dom-id
                  :path path}]
    {:html (html-el "div" slot-attrs (:html fallback))
     :css-rules (into (:css-rules common) (:css-rules fallback))
     :signals (:signals fallback)
     :focus-entries (into (:focus-entries common) (:focus-entries fallback))
     :diagnostics (cond-> (into (conj (:diagnostics common) gpu-diag) (:diagnostics fallback))
                    diagnostic (conj diagnostic))}))


(defn- render-svg-shape
  [shape theme]
  (when (map? shape)
    (let [fill (when (some? (:fill shape))
                 (validate-color (theme-token theme :palette (:fill shape))))
          stroke (when (some? (:stroke shape))
                   (validate-color (theme-token theme :palette (:stroke shape))))
          sw (when (and (layout-number? (:stroke-width shape))
                        (>= (double (:stroke-width shape)) 0.0))
               (format-number (:stroke-width shape)))
          common (cond-> []
                   fill (conj ["fill" fill])
                   stroke (conj ["stroke" stroke])
                   sw (conj ["stroke-width" sw]))]
      (case (:shape shape)
        :rect
        (let [x (:x shape 0) y (:y shape 0) w (:width shape 0) h (:height shape 0)]
          (when (every? layout-number? [x y w h])
            (html-el "rect" (into [["x" (format-number x)]
                                   ["y" (format-number y)]
                                   ["width" (format-number w)]
                                   ["height" (format-number h)]]
                                  common))))
        :circle
        (let [cx (:cx shape 0) cy (:cy shape 0) r (:r shape 0)]
          (when (every? layout-number? [cx cy r])
            (html-el "circle" (into [["cx" (format-number cx)]
                                     ["cy" (format-number cy)]
                                     ["r" (format-number r)]]
                                    common))))
        :line
        (let [x1 (:x1 shape 0) y1 (:y1 shape 0) x2 (:x2 shape 0) y2 (:y2 shape 0)]
          (when (every? layout-number? [x1 y1 x2 y2])
            (html-el "line" (into [["x1" (format-number x1)]
                                   ["y1" (format-number y1)]
                                   ["x2" (format-number x2)]
                                   ["y2" (format-number y2)]]
                                  common))))
        :text
        (let [x (:x shape 0) y (:y shape 0)]
          (when (every? layout-number? [x y])
            (html-el "text" (into [["x" (format-number x)]
                                   ["y" (format-number y)]]
                                  common)
                     (escape-html (or (:text shape) "")))))
        nil))))


(defn- slot-mounted?
  "Check explicit slot-keyed mount lookup in `ctx` (:mounted-slots map or set).
   Never uses a global boolean that marks unrelated surfaces as mounted."
  [attrs slot-target ctx]
  (let [mounted (:mounted-slots ctx)]
    (boolean
      (or (= :dual-attach (:surface/mode attrs))
          (true? (:surface/mounted? attrs))
          (and (set? mounted) (contains? mounted slot-target))
          (and (map? mounted) (boolean (get mounted slot-target)))))))


(def ^:private supported-lowerable-tags
  #{:gui/row :gui/column :gui/wrap :gui/grid :gui/stack :gui/overlay
    :gui/text :gui/rich-text :gui/image :gui/toggle :gui/button
    :gui/text-input :gui/text-area :gui/scroll :gui/list :gui/table
    :gui/rect :gui/surface
    :row :column :stack :text :image :rect})


(defn- valid-lowerable-hiccup?
  "True only when `node` is a lowerable dao.gui Hiccup tree whose tags are
   supported lowerable primitives (rejecting unknown or GPU-only tags)."
  [node]
  (cond
    (or (nil? node) (string? node) (number? node) (boolean? node)) true
    (seq? node) (every? valid-lowerable-hiccup? node)
    (vector? node)
    (and (seq node)
         (keyword? (first node))
         (contains? supported-lowerable-tags (first node))
         (let [[_ _ children] (normalize-hiccup node)]
           (every? valid-lowerable-hiccup? children)))
    :else false))


(defn- resolve-validated-contributor
  "Validate a declarative contributor map BEFORE selecting its mode.
   Invalid/incomplete/unlowerable contributors return {:mode :fallback :invalid? true}."
  [contrib-map attrs]
  (let [hiccup-payload (or (:hiccup contrib-map) (:tree contrib-map))
        m (or (:mode contrib-map)
              (when (or (contains? contrib-map :hiccup)
                        (contains? contrib-map :tree))
                :hiccup))
        merged (merge (dissoc contrib-map :mode :hiccup :tree) attrs)]
    (case m
      :hiccup
      (if (and (vector? hiccup-payload)
               (valid-lowerable-hiccup? hiccup-payload))
        {:mode :hiccup :invalid? false :merged merged :hiccup hiccup-payload}
        {:mode :fallback :invalid? true :merged attrs})

      :dual-attach
      {:mode :dual-attach :invalid? false :merged merged}

      :canvas
      (if (and (or (not (contains? merged :width))
                   (and (layout-number? (:width merged)) (>= (double (:width merged)) 0.0)))
               (or (not (contains? merged :height))
                   (and (layout-number? (:height merged)) (>= (double (:height merged)) 0.0))))
        {:mode :canvas :invalid? false :merged merged}
        {:mode :fallback :invalid? true :merged attrs})

      :svg
      (if (or (not (contains? merged :svg/shapes))
              (sequential? (:svg/shapes merged)))
        {:mode :svg :invalid? false :merged merged}
        {:mode :fallback :invalid? true :merged attrs})

      :summary-table
      (if (and (or (not (contains? merged :columns)) (sequential? (:columns merged)))
               (or (not (contains? merged :rows)) (sequential? (:rows merged))))
        {:mode :summary-table :invalid? false :merged merged}
        {:mode :fallback :invalid? true :merged attrs})

      {:mode :fallback :invalid? true :merged attrs})))


(defn- surface-hiccup-cyclic?
  "Detect direct or indirect cycles (e.g. A -> A or A -> B -> A) through nested
   `:gui/surface` nodes inside ANY contributor subtree (including `:hiccup`,
   `:tree`, `:fallback`, and children).
   Tracks non-nil contributor expansion (`visited-contribs`) SEPARATELY from
   explicitly mounted slot identities (`visited-mounts`) and fallback node IDs
   (`visited-nodes`), and NEVER looks up a `nil` contributor key."
  [node contributors visited-contribs visited-mounts visited-nodes ctx]
  (cond
    (nil? node) false
    (seq? node) (boolean (some #(surface-hiccup-cyclic? % contributors
                                                        visited-contribs
                                                        visited-mounts
                                                        visited-nodes ctx)
                               node))
    (and (vector? node) (seq node) (keyword? (first node)))
    (let [[tag sub-attrs children] (normalize-hiccup node)]
      (if (= :gui/surface tag)
        (let [sub-kind (or (:surface/kind sub-attrs) (:surface/contributor sub-attrs))
              sub-target (or (:node-id sub-attrs) (:foreign/id sub-attrs) (:target/id sub-attrs))
              valid-sub-target? (valid-target-id? sub-target)
              sub-mounted? (and valid-sub-target?
                                (slot-mounted? sub-attrs sub-target ctx))]
          (if sub-mounted?
            (if (contains? visited-mounts sub-target)
              true
              (let [next-mounts (conj visited-mounts sub-target)
                    own-fallback (:fallback sub-attrs)]
                (boolean
                  (or (and (vector? own-fallback)
                           (surface-hiccup-cyclic? own-fallback contributors
                                                   visited-contribs next-mounts
                                                   visited-nodes ctx))
                      (some #(surface-hiccup-cyclic? % contributors
                                                     visited-contribs next-mounts
                                                     visited-nodes ctx)
                            children)))))
            (cond
              (and (some? sub-kind) (contains? visited-contribs sub-kind)) true
              (and valid-sub-target? (contains? visited-nodes sub-target)) true
              :else
              (let [next-contribs (cond-> visited-contribs (some? sub-kind) (conj sub-kind))
                    next-nodes (cond-> visited-nodes valid-sub-target? (conj sub-target))
                    ;; NEVER look up a nil key in :surface-contributors
                    sub-contrib (when (some? sub-kind) (get contributors sub-kind))
                    sub-hiccup (when (map? sub-contrib)
                                 (or (:hiccup sub-contrib) (:tree sub-contrib)))
                    contrib-fallback (when (map? sub-contrib) (:fallback sub-contrib))
                    own-fallback (:fallback sub-attrs)]
                (boolean
                  (or (and (vector? sub-hiccup)
                           (surface-hiccup-cyclic? sub-hiccup contributors
                                                   next-contribs visited-mounts
                                                   next-nodes ctx))
                      (and (vector? contrib-fallback)
                           (surface-hiccup-cyclic? contrib-fallback contributors
                                                   next-contribs visited-mounts
                                                   next-nodes ctx))
                      (and (vector? own-fallback)
                           (surface-hiccup-cyclic? own-fallback contributors
                                                   next-contribs visited-mounts
                                                   next-nodes ctx))
                      (some #(surface-hiccup-cyclic? % contributors
                                                     next-contribs visited-mounts
                                                     next-nodes ctx)
                            children)))))))
        (boolean (some #(surface-hiccup-cyclic? % contributors
                                                visited-contribs visited-mounts
                                                visited-nodes ctx)
                       children))))
    :else false))


(defn- render-surface
  "Declarative, attachment-specific lowering for :gui/surface (yang.html.md:105).
   - Never looks up a `nil` contributor key in `:surface-contributors`.
   - Zero host callback invocation (functions in :surface-contributors are refused
     with :yang.html/disallowed-surface-callback).
   - Explicit slot-keyed mount in :mounted-slots takes precedence over built-in
     HTML contributors.
   - Tracks active contributor expansion (`::active-surface-contributors`, keyed
     by non-nil contributor kind) SEPARATELY from active mounted slots
     (`::active-mounted-slots`, keyed by mounted slot `:node-id`), so nested
     mounted slots with distinct `:node-id`s sharing one `:surface/kind` never
     produce false cycle diagnostics.
   - Emits :yang.html/unsupported-surface-realization ONLY when :realization :required
     (or :surface/required? true)."
  [attrs children ctx path]
  (let [{:keys [slot-target slot-dom-id diagnostic]} (resolve-slot-identity attrs path)
        explicit-node-id (or (:node-id attrs) (:foreign/id attrs) (:target/id attrs))
        has-explicit-id? (valid-target-id? explicit-node-id)
        kind (or (:surface/kind attrs) (:surface/contributor attrs))
        active-contribs (or (::active-surface-contributors ctx) #{})
        active-mounts (or (::active-mounted-slots ctx) #{})
        active-nodes (or (::active-surface-nodes ctx) #{})
        ;; NEVER look up a nil key in :surface-contributors!
        contributor (when (some? kind) (get (:surface-contributors ctx) kind))
        callback-diag (when (fn? contributor)
                        {:severity :warning
                         :code :yang.html/disallowed-surface-callback
                         :surface/kind kind
                         :node-id slot-target
                         :path path})
        contrib-map (when (map? contributor) contributor)
        mounted? (slot-mounted? attrs slot-target ctx)
        required? (or (= :required (:realization attrs))
                      (true? (:surface/required? attrs)))
        validated-contrib (when (and (not mounted?) (map? contrib-map))
                            (resolve-validated-contributor contrib-map attrs))
        contrib-fallback (when (map? contrib-map) (:fallback contrib-map))
        next-active-contribs (cond-> active-contribs
                               (and (not mounted?) (some? kind)) (conj kind))
        next-active-mounts (cond-> active-mounts
                             (and mounted? has-explicit-id?) (conj explicit-node-id))
        next-active-nodes (cond-> active-nodes
                            (and (not mounted?) has-explicit-id?) (conj explicit-node-id))
        already-active? (if mounted?
                          (and has-explicit-id? (contains? active-mounts explicit-node-id))
                          (or (and (some? kind) (contains? active-contribs kind))
                              (and has-explicit-id? (contains? active-nodes explicit-node-id))))
        cyclic? (or already-active?
                    (and (not mounted?)
                         (or (and (= :hiccup (:mode validated-contrib))
                                  (surface-hiccup-cyclic? (:hiccup validated-contrib)
                                                          (:surface-contributors ctx)
                                                          next-active-contribs
                                                          active-mounts
                                                          next-active-nodes
                                                          ctx))
                             (and (vector? contrib-fallback)
                                  (surface-hiccup-cyclic? contrib-fallback
                                                          (:surface-contributors ctx)
                                                          next-active-contribs
                                                          active-mounts
                                                          next-active-nodes
                                                          ctx)))))
        cycle-diag (when cyclic?
                     {:severity :warning
                      :code :yang.html/recursive-surface-contributor
                      :surface/kind kind
                      :node-id slot-target
                      :path path})
        invalid-contrib-diag (when (or (and (some? contributor) (not (fn? contributor)) (not (map? contributor)))
                                       (:invalid? validated-contrib))
                               {:severity :warning
                                :code :yang.html/invalid-surface-contributor
                                :surface/kind kind
                                :value contributor
                                :node-id slot-target
                                :path path})
        mode (cond
               cyclic? :fallback
               ;; Explicit slot-keyed mount ALWAYS takes precedence
               mounted? :dual-attach
               (some? validated-contrib) (:mode validated-contrib)
               (contains? #{:html/canvas :canvas} kind) :canvas
               (contains? #{:html/svg :svg} kind) :svg
               (contains? #{:html/summary-table :summary-table} kind) :summary-table
               :else :fallback)
        merged-attrs (if (and validated-contrib (not cyclic?)) (:merged validated-contrib) attrs)
        base-diags (cond-> []
                     diagnostic (conj diagnostic)
                     callback-diag (conj callback-diag)
                     cycle-diag (conj cycle-diag)
                     invalid-contrib-diag (conj invalid-contrib-diag))]
    (case mode
      :hiccup
      (let [common (build-common-attrs "dg-surface dg-surface-declarative" attrs ctx path
                                       {:extra-attrs [["data-dao-surface-kind"
                                                       (or (encode-target-id kind) "e:custom")]]})
            nested-ctx (assoc (:child-ctx common)
                              ::active-surface-contributors next-active-contribs
                              ::active-mounted-slots active-mounts
                              ::active-surface-nodes next-active-nodes)
            inner (render-node (:hiccup validated-contrib) nested-ctx (conj path :surface))]
        {:html (html-el "div" (:attrs common) (:html inner))
         :css-rules (into (:css-rules common) (:css-rules inner))
         :signals (:signals inner)
         :focus-entries (into (:focus-entries common) (:focus-entries inner))
         :diagnostics (vec (concat base-diags (:diagnostics common) (:diagnostics inner)))})

      :canvas
      (let [w (when (and (layout-number? (:width merged-attrs)) (>= (double (:width merged-attrs)) 0.0))
                (format-number (:width merged-attrs)))
            h (when (and (layout-number? (:height merged-attrs)) (>= (double (:height merged-attrs)) 0.0))
                (format-number (:height merged-attrs)))
            extra (cond-> [["data-dao-surface-kind" (or (encode-target-id kind) "k:canvas")]]
                    w (conj ["width" w])
                    h (conj ["height" h]))
            common (build-common-attrs "dg-surface dg-surface-canvas" merged-attrs ctx path
                                       {:default-role :img
                                        :extra-attrs extra})
            nested-ctx (assoc (:child-ctx common)
                              ::active-surface-contributors next-active-contribs
                              ::active-mounted-slots active-mounts
                              ::active-surface-nodes next-active-nodes)
            fallback (render-slot-fallback merged-attrs nested-ctx path)]
        {:html (html-el "canvas" (:attrs common) (:html fallback))
         :css-rules (into (:css-rules common) (:css-rules fallback))
         :signals (:signals fallback)
         :focus-entries (into (:focus-entries common) (:focus-entries fallback))
         :diagnostics (vec (concat base-diags (:diagnostics common) (:diagnostics fallback)))})

      :svg
      (let [w (if (and (layout-number? (:width merged-attrs)) (pos? (double (:width merged-attrs))))
                (:width merged-attrs) 300)
            h (if (and (layout-number? (:height merged-attrs)) (pos? (double (:height merged-attrs))))
                (:height merged-attrs) 150)
            vb (str "0 0 " (format-number w) " " (format-number h))
            extra [["viewBox" vb]
                   ["data-dao-surface-kind" (or (encode-target-id kind) "k:svg")]]
            common (build-common-attrs "dg-surface dg-surface-svg" merged-attrs ctx path
                                       {:default-role :img
                                        :extra-attrs extra})
            theme (:gui/theme (:child-ctx common))
            shapes (if (sequential? (:svg/shapes merged-attrs)) (:svg/shapes merged-attrs) [])
            shapes-html (apply str (keep #(render-svg-shape % theme) shapes))
            title-html (when (string? (:a11y/label merged-attrs))
                         (html-el "title" [] (escape-html (:a11y/label merged-attrs))))]
        {:html (html-el "svg" (:attrs common) (str title-html shapes-html))
         :css-rules (:css-rules common)
         :signals {}
         :focus-entries (:focus-entries common)
         :diagnostics (into base-diags (:diagnostics common))})

      :summary-table
      (let [cols (if (sequential? (:columns merged-attrs)) (:columns merged-attrs) [])
            rows (if (sequential? (:rows merged-attrs)) (:rows merged-attrs) [])
            common (build-common-attrs "dg-surface dg-surface-table" merged-attrs ctx path
                                       {:extra-attrs [["data-dao-surface-kind"
                                                       (or (encode-target-id kind) "k:summary-table")]]})
            thead (when (seq cols)
                    (html-el "thead" []
                             (html-el "tr" []
                                      (apply str
                                             (map #(html-el "th" [["scope" "col"]]
                                                            (escape-html (if (map? %) (or (:label %) (:id %)) %)))
                                                  cols)))))
            tbody (html-el "tbody" []
                           (apply str
                                  (map (fn [row]
                                         (let [cells (if (sequential? row) row [row])]
                                           (html-el "tr" []
                                                    (apply str (map #(html-el "td" [] (escape-html %)) cells)))))
                                       rows)))]
        {:html (html-el "table" (:attrs common) (str thead tbody))
         :css-rules (:css-rules common)
         :signals {}
         :focus-entries (:focus-entries common)
         :diagnostics (into base-diags (:diagnostics common))})

      :dual-attach
      (let [common (build-common-attrs "dg-surface-slot" attrs ctx path {})
            slot-attrs (into [["id" slot-dom-id]
                              ["data-dao-slot" (encode-target-id slot-target)]
                              ["data-dao-surface-kind" (or (encode-target-id kind) "k:graphical")]
                              ["data-dao-surface-mounted" "true"]
                              ["data-ignore-morph" true]]
                             (remove #(= "id" (first %)) (:attrs common)))
            ;; Mounted slot tracks ONLY its own slot ID in ::active-mounted-slots,
            ;; leaving ::active-surface-contributors unchanged!
            nested-ctx (assoc (:child-ctx common)
                              ::active-surface-contributors active-contribs
                              ::active-mounted-slots next-active-mounts
                              ::active-surface-nodes active-nodes)
            fallback (render-slot-fallback attrs nested-ctx path)
            kids (if (seq children)
                   (render-children children nested-ctx path)
                   {:html "" :css-rules [] :signals {} :focus-entries [] :diagnostics []})]
        {:html (html-el "div" slot-attrs (str (:html fallback) (:html kids)))
         :css-rules (vec (concat (:css-rules common) (:css-rules fallback) (:css-rules kids)))
         :signals (merge-signals (:signals fallback) (:signals kids))
         :focus-entries (vec (concat (:focus-entries common) (:focus-entries fallback) (:focus-entries kids)))
         :diagnostics (vec (concat base-diags (:diagnostics common) (:diagnostics fallback) (:diagnostics kids)))})

      ;; Unresolved or cyclic surface: emit required diagnostic ONLY when required?;
      ;; never recurse into a cyclic `:fallback` subtree!
      (let [common (build-common-attrs "dg-surface-slot" attrs ctx path {})
            slot-attrs (into [["id" slot-dom-id]
                              ["data-dao-slot" (encode-target-id slot-target)]
                              ["data-dao-surface-kind" (or (encode-target-id kind) "k:unknown")]
                              ["data-ignore-morph" true]]
                             (remove #(= "id" (first %)) (:attrs common)))
            nested-ctx (assoc (:child-ctx common)
                              ::active-surface-contributors next-active-contribs
                              ::active-mounted-slots next-active-mounts
                              ::active-surface-nodes next-active-nodes)
            own-fallback-cyclic? (and (vector? (:fallback attrs))
                                      (surface-hiccup-cyclic? (:fallback attrs)
                                                              (:surface-contributors ctx)
                                                              next-active-contribs
                                                              next-active-mounts
                                                              next-active-nodes
                                                              ctx))
            safe-fb-attrs (if (or already-active? own-fallback-cyclic?)
                            (dissoc attrs :fallback)
                            attrs)
            fallback (render-slot-fallback safe-fb-attrs nested-ctx path)
            fb-cycle-diag (when (and own-fallback-cyclic? (not cyclic?))
                            {:severity :warning
                             :code :yang.html/recursive-surface-contributor
                             :surface/kind kind
                             :node-id slot-target
                             :path path})
            req-diag (when required?
                       {:severity :warning
                        :code :yang.html/unsupported-surface-realization
                        :tag :gui/surface
                        :surface/kind kind
                        :node-id slot-target
                        :slot-id slot-dom-id
                        :path path})]
        {:html (html-el "div" slot-attrs (:html fallback))
         :css-rules (into (:css-rules common) (:css-rules fallback))
         :signals (:signals fallback)
         :focus-entries (into (:focus-entries common) (:focus-entries fallback))
         :diagnostics (cond-> (vec (concat base-diags (:diagnostics common) (:diagnostics fallback)))
                        fb-cycle-diag (conj fb-cycle-diag)
                        req-diag (conj req-diag))}))))


;; --- Core Node Dispatcher ---

(defn- render-node
  [node ctx path]
  (cond
    (nil? node)
    {:html "" :css-rules [] :signals {} :focus-entries [] :diagnostics []}

    (or (string? node) (number? node) (boolean? node))
    {:html (escape-html node) :css-rules [] :signals {} :focus-entries [] :diagnostics []}

    (and (vector? node) (empty? node))
    {:html "" :css-rules [] :signals {} :focus-entries [] :diagnostics []}

    (and (vector? node) (keyword? (first node)))
    (let [[raw-tag attrs children] (normalize-hiccup node)
          tag (get {:row :gui/row
                    :column :gui/column
                    :stack :gui/stack
                    :text :gui/text
                    :image :gui/image
                    :rect :gui/rect}
                   raw-tag raw-tag)]
      (cond
        (contains? #{:gui/row :gui/column :gui/wrap} tag)
        (render-flex tag attrs children ctx path)

        (= :gui/grid tag)
        (render-grid attrs children ctx path)

        (= :gui/stack tag)
        (render-stack attrs children ctx path)

        (= :gui/overlay tag)
        (render-overlay attrs children ctx path)

        (= :gui/text tag)
        (render-text attrs children ctx path)

        (= :gui/rich-text tag)
        (render-rich-text attrs children ctx path)

        (= :gui/image tag)
        (render-image attrs ctx path)

        (= :gui/toggle tag)
        (render-toggle attrs children ctx path)

        (= :gui/button tag)
        (render-button-or-link attrs children ctx path)

        (contains? #{:gui/text-input :gui/text-area} tag)
        (render-text-editor tag attrs ctx path)

        (= :gui/scroll tag)
        (render-scroll attrs children ctx path)

        (contains? #{:gui/list :gui/table} tag)
        (render-list-or-table tag attrs children ctx path)

        (= :gui/surface tag)
        (render-surface attrs children ctx path)

        (contains? gpu-only-tags tag)
        (render-gpu-only-node tag attrs ctx path)

        (= :gui/rect tag)
        (let [link? (or (contains? attrs :href) (= :link (:a11y/role attrs)))
              on-tap? (or (some? (:on-tap attrs)) (some? (:action/id attrs)))
              disabled? (node-disabled? attrs ctx)
              has-nested-interactive? (boolean (some interactive-descendant? children))
              el-tag (cond
                       (and link? (not has-nested-interactive?)) "a"
                       (and on-tap? (not link?) (not has-nested-interactive?)) "button"
                       :else "div")
              url-res (when (contains? attrs :href)
                        (sanitize-url (:href attrs) (:node-id attrs) path))
              common (build-common-attrs "dg-rect" attrs ctx path
                                         {:default-role (when (and on-tap? (= "div" el-tag)) :button)
                                          :inherent-focusable? (or on-tap? link?)
                                          :require-node-id? on-tap?})
              allow-ptr? (and (not disabled?) (not (:pointer-intercepted? common)))
              action-attrs (when (and on-tap? allow-ptr? (:valid-node-id? common))
                             (interactive-action-attrs (:occurrence ctx) (:node-id common)
                                                       (:action/id attrs) "click" (= "div" el-tag)))
              final-attrs (cond-> (:attrs common)
                            (= "button" el-tag) (conj ["type" "button"])
                            (and (= "button" el-tag) disabled?) (conj ["disabled" true])
                            (and (= "a" el-tag) allow-ptr? url-res (:ok? url-res))
                            (conj ["href" (:url url-res)])
                            (seq action-attrs) (into action-attrs))
              kids (render-children children (:child-ctx common) path)
              diags (cond-> (into (:diagnostics common) (:diagnostics kids))
                      (and url-res (not (:ok? url-res))) (conj (:diagnostic url-res)))]
          {:html (html-el el-tag final-attrs (:html kids))
           :css-rules (into (:css-rules common) (:css-rules kids))
           :signals (:signals kids)
           :focus-entries (into (:focus-entries common) (:focus-entries kids))
           :diagnostics diags})

        :else
        (let [common (build-common-attrs "dg-unknown" attrs ctx path {})
              kids (render-children children (:child-ctx common) path)
              diag {:severity :warning
                    :code :yang.html/unsupported-node
                    :tag raw-tag
                    :node-id (:node-id attrs)
                    :path path}]
          {:html (html-el "div" (:attrs common) (:html kids))
           :css-rules (into (:css-rules common) (:css-rules kids))
           :signals (:signals kids)
           :focus-entries (into (:focus-entries common) (:focus-entries kids))
           :diagnostics (into (conj (:diagnostics common) diag) (:diagnostics kids))})))

    (seq? node)
    (render-children node ctx path)

    :else
    {:html ""
     :css-rules []
     :signals {}
     :focus-entries []
     :diagnostics [{:severity :warning
                    :code :yang.html/invalid-node
                    :value node
                    :path path}]}))


;; =============================================================================
;; Public Outbound Compiler Entrypoint
;; =============================================================================

(def ^:private style-safe-root-tags
  "Normal flow container tags that can safely hold an inline <style> child
   without altering raw-text/replaced/void element content (excludes <textarea>,
   <input>, <img>, <canvas>, <svg>, <button>, <a>, <span>, <p>, etc.)."
  #{"div" "section" "main" "article" "aside" "header" "footer" "nav" "form"})


(defn- root-html-tag
  [html-str]
  (when (and (string? html-str) (str/starts-with? html-str "<"))
    (second (re-find #"^<([a-z][a-z0-9-]*)(?:[\s>/]|$)" (str/lower-case html-str)))))


(defn- inject-root-metadata
  "Attach declarative root focus-target attribute and validated <style> block.
   Never injects <style> inside raw-text or void elements (such as <textarea>,
   <input>, <img>, <canvas>, <svg>); wraps such roots in a neutral
   `<div data-dao-style-host=\"true\">` with `<style>` as a sibling before the root."
  [html-str focus-id css-str]
  (let [with-focus-attr
        (if (and (valid-target-id? focus-id)
                 (string? html-str)
                 (str/starts-with? html-str "<"))
          (let [gt-idx (str/index-of html-str ">")]
            (if gt-idx
              (str (subs html-str 0 gt-idx)
                   " data-dao-focus-target=\"" (escape-html (encode-target-id focus-id)) "\""
                   (subs html-str gt-idx))
              html-str))
          html-str)]
    (if (and (string? css-str) (not (str/blank? css-str))
             (string? with-focus-attr)
             (not (str/blank? with-focus-attr)))
      (let [style-el (str "<style data-dao-styles=\"true\">" css-str "</style>")
            root-tag (root-html-tag with-focus-attr)]
        (if (contains? style-safe-root-tags root-tag)
          (let [close-idx (str/last-index-of with-focus-attr (str "</" root-tag ">"))]
            (if close-idx
              (str (subs with-focus-attr 0 close-idx)
                   style-el
                   (subs with-focus-attr close-idx))
              (str "<div data-dao-style-host=\"true\">" style-el with-focus-attr "</div>")))
          (str "<div data-dao-style-host=\"true\">" style-el with-focus-attr "</div>")))
      with-focus-attr)))


(defn render
  "Pure outbound compiler: dao.gui tree (or Stage 2 :dao.star/ui snapshot) ->
   {:html \"...\" :css \"...\" :signals {...} :focus-order [...] :focus-model {...} :diagnostics [...]}.
   Total function: never throws on unsupported or malformed inputs."
  ([gui-tree]
   (render gui-tree {}))
  ([gui-tree session-ctx]
   (let [snapshot? (and (map? gui-tree) (contains? gui-tree :dao.gui/tree))
         tree (if snapshot? (:dao.gui/tree gui-tree) gui-tree)
         sctx (if (map? session-ctx) session-ctx {})
         focus-map (or (:focus sctx)
                       (:dao.gui/focus sctx)
                       (when snapshot? (:dao.gui/focus gui-tree))
                       {})
         focus-id (or (:focus-id sctx)
                      (:focus-id focus-map)
                      (:node-id focus-map))
         initial-scope (:scope focus-map)
         traps (scan-structural-traps tree [] initial-scope nil 0)
         active-trap (select-active-structural-trap traps)
         ctx {:occurrence (or (:occurrence sctx)
                              (:dao.star/occurrence sctx)
                              (when snapshot? (:dao.star/occurrence gui-tree))
                              "")
              :gui/state (merge (when snapshot? (:dao.gui/state gui-tree))
                                (:dao.gui/state sctx)
                                (:gui/state sctx))
              :gui/theme (merge-with merge
                                     (when snapshot? (:dao.gui/theme gui-tree))
                                     (:dao.gui/theme sctx)
                                     (:gui/theme sctx))
              :actions (merge (when snapshot? (:dao.gui/actions gui-tree))
                              (:dao.gui/actions sctx)
                              (:actions sctx))
              :focus-id focus-id
              :focus/scope initial-scope
              :traps traps
              :active-trap active-trap
              :trap-stack []
              :cycle-stack []
              :interaction-states (if (map? (:interaction-states sctx))
                                    (:interaction-states sctx) {})
              :surface-contributors (if (map? (:surface-contributors sctx))
                                      (:surface-contributors sctx) {})
              :mounted-slots (or (:mounted-slots sctx) #{})
              :extent-indices (if (map? (:extent-indices sctx))
                                (:extent-indices sctx) {})
              :viewport-size (if (and (vector? (:viewport-size sctx))
                                      (= 2 (count (:viewport-size sctx))))
                               (:viewport-size sctx)
                               [800 600])}
         result (render-node tree ctx [])
         focus-order (sort-focus-entries (:focus-entries result))
         raw-focus-model {:entries focus-order
                          :traps traps
                          :active-trap active-trap}
         active-entries (scoped-focus-order raw-focus-model)
         active-entry-ids (into #{} (map :node-id) active-entries)
         ;; Only publish focus-id when it is an eligible candidate inside the active trap/order
         effective-focus-id (when (and (valid-target-id? focus-id)
                                       (contains? active-entry-ids focus-id))
                              focus-id)
         focus-model (assoc raw-focus-model :active-focus-id effective-focus-id)
         active-order-ids (mapv (comp encode-target-id :node-id) active-entries)
         css-str (str/join "\n" (distinct (:css-rules result)))
         final-html (inject-root-metadata (:html result) effective-focus-id css-str)
         base-signals (if (map? (:signals sctx)) (:signals sctx) {})
         ;; Always emit explicit clear values so Datastar merge patches never retain stale state
         signals (merge-signals
                   base-signals
                   (:signals result)
                   {"daoFocusId" (when (some? effective-focus-id)
                                   (encode-target-id effective-focus-id))
                    "daoFocusOrder" active-order-ids
                    "daoActiveTrap" (when (some? active-trap)
                                      (encode-target-id (:id active-trap)))})]
     {:html final-html
      :css css-str
      :signals signals
      :focus-order focus-order
      :focus-model focus-model
      :diagnostics (:diagnostics result)})))
