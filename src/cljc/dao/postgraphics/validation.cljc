(ns dao.postgraphics.validation
  "Shared validation predicates and rejection helpers for the
   dao.postgraphics renderers (Flutter GPU and WebGPU). Pure data
   predicates over numeric vectors plus the canonical reject!/check-color!
   contract. Platform-specific lowering, matrix math, and the frame walker
   stay in their respective namespaces."
  (:require
    [dao.host.bytes :as bytes]))


(def EPSILON 1.0e-6)


(defn finite-number?
  "True when x is a number that is neither NaN nor infinite. Strict by
   design: NaN and ±∞ are rejected at validate-frame! time rather than
   propagated into lowering math."
  [x]
  (and (number? x)
       #?(:cljs (js/isFinite x)
          :cljd (.-isFinite ^num x)
          ;; The jolt host (Chez) has no java.lang.Double: a NaN and an
          ;; infinity are the only numbers whose self-difference is nonzero.
          :jolt (zero? (- x x))
          :clj (Double/isFinite (double x)))))


(defn vec2?
  [v]
  (and (vector? v) (= 2 (count v)) (every? finite-number? v)))


(defn vec3?
  [v]
  (and (vector? v) (= 3 (count v)) (every? finite-number? v)))


(defn vec4?
  [v]
  (and (vector? v) (= 4 (count v)) (every? finite-number? v)))


(defn in-unit-interval?
  [x]
  (and (finite-number? x) (<= 0.0 (double x) 1.0)))


(defn valid-color?
  [c]
  (and (vec4? c) (every? in-unit-interval? c)))


(defn valid-light-color?
  "v4 §Color Arity: light/material colors are 3-channel [r g b], exempt
   from v1's arity-4 paint-color rule."
  [c]
  (and (vec3? c) (every? in-unit-interval? c)))


(defn positive-rect?
  [r]
  (and (vec4? r) (> (double (nth r 2)) 0.0) (> (double (nth r 3)) 0.0)))


(defn reject!
  "Canonical postgraphics rejection: ex-info with the rejection reason in
   the :dao.postgraphics/reason key so terminal/rejection-reason can route
   it. Default reason is :validation-failure."
  ([message] (reject! :validation-failure message))
  ([reason message]
   (throw (ex-info (str "[" (name reason) "] " message)
                   {:dao.postgraphics/reason reason}))))


(defn check-color!
  "Validates that op contains a valid RGBA color under key k, rejecting
   with the op kind in the message when absent or malformed."
  [op k]
  (when (contains? op k)
    (when-not (valid-color? (get op k))
      (reject! (str k
                    " must be [r g b a] with each component in [0, 1] (op "
                    (:op/kind op)
                    ")")))))


(def MIN_DASH_INTERVAL 1.0e-6)
(def MIN_DASH_PERIOD 0.05)


(defn check-dash-pattern!
  "Validates a :stroke-dash pattern vector: non-empty sequence of finite
   non-negative numbers with at least one positive value, every positive
   entry >= MIN_DASH_INTERVAL (1e-6), and a finite total period (doubling
   odd patterns) >= MIN_DASH_PERIOD (0.05)."
  [dash]
  (when-not (and (sequential? dash)
                 (seq dash)
                 (every? #(and (finite-number? %) (>= (double %) 0.0)) dash)
                 (some #(pos? (double %)) dash))
    (reject! ":stroke-dash must be a non-empty sequence of finite non-negative numbers with at least one positive value"))
  (when (some #(let [d (double %)] (and (pos? d) (< d MIN_DASH_INTERVAL))) dash)
    (reject! (str ":stroke-dash positive intervals must be >= " MIN_DASH_INTERVAL)))
  (let [pat (mapv double dash)
        period (reduce + 0.0 (if (odd? (count pat)) (into pat pat) pat))]
    (when-not (finite-number? period)
      (reject! ":stroke-dash total period must be finite"))
    (when (< period MIN_DASH_PERIOD)
      (reject! (str ":stroke-dash total period must be >= " MIN_DASH_PERIOD))))
  dash)


(defn check-path-segments!
  "Validate the canonical path grammar before no-op elision (W3 r5 §2.1).
   Every contour begins with move-to; close ends the active contour."
  [segments]
  (when-not (vector? segments)
    (reject! "draw/path :segments must be a vector"))
  (loop [commands segments active? false]
    (when (seq commands)
      (let [command (first commands)
            kind (when (vector? command) (first command))
            arity (case kind :move-to 3 :line-to 3 :quad-to 5 :cubic-to 7 :close 1 nil)]
        (when-not (and arity (= arity (count command))
                       (every? finite-number? (rest command)))
          (reject! "draw/path has an invalid segment or non-finite coordinate"))
        (when (and (not= kind :move-to) (not active?))
          (reject! "draw/path contour must begin with :move-to"))
        (recur (rest commands) (not= kind :close)))))
  segments)


(defn- check-glyph-metrics!
  [glyph label]
  (when-not (map? glyph)
    (reject! (str "draw/text :font/atlas " label " glyph must be a map")))
  (let [adv (:advance glyph)
        bx (:bearing-x glyph 0.0)
        by (:bearing-y glyph 0.0)
        qw (:qw glyph 0.0)
        qh (:qh glyph 0.0)
        u0 (:u0 glyph 0.0)
        v0 (:v0 glyph 0.0)
        u1 (:u1 glyph 0.0)
        v1 (:v1 glyph 0.0)]
    (when-not (and (finite-number? adv) (>= (double adv) 0.0))
      (reject! (str "draw/text :font/atlas " label " glyph :advance must be >= 0")))
    (when-not (and (finite-number? bx) (finite-number? by)
                   (finite-number? qw) (>= (double qw) 0.0)
                   (finite-number? qh) (>= (double qh) 0.0))
      (reject! (str "draw/text :font/atlas " label " glyph quad metrics must be finite")))
    (when-not (and (in-unit-interval? u0) (in-unit-interval? u1)
                   (<= (double u0) (double u1))
                   (in-unit-interval? v0) (in-unit-interval? v1)
                   (<= (double v0) (double v1)))
      (reject! (str "draw/text :font/atlas " label " glyph UVs must lie in [0, 1]")))
    (when (some #(contains? glyph %) [:cell-u0 :cell-v0 :cell-u1 :cell-v1])
      (let [cu0 (:cell-u0 glyph 0.0)
            cu1 (:cell-u1 glyph 1.0)
            cv0 (:cell-v0 glyph 0.0)
            cv1 (:cell-v1 glyph 1.0)]
        (when-not (and (in-unit-interval? cu0) (in-unit-interval? cu1)
                       (<= (double cu0) (double u0) (double u1) (double cu1))
                       (in-unit-interval? cv0) (in-unit-interval? cv1)
                       (<= (double cv0) (double v0) (double v1) (double cv1)))
          (reject! (str "draw/text :font/atlas " label " glyph cell bounds invalid")))))))


(defn check-font-atlas!
  "Validate a unified immutable :font/atlas snapshot (v10 §5.1)."
  [atlas]
  (when-not (map? atlas)
    (reject! "draw/text :font/atlas must be a map"))
  (let [id (:atlas/id atlas)
        gen (:atlas/generation atlas 0)
        kind (:atlas/kind atlas)
        em (:atlas/em-size atlas)
        lh (:atlas/line-height atlas)
        ascent (:atlas/ascent atlas)
        px-range (:atlas/px-range atlas)
        pad-px (:atlas/pad-px atlas 0.0)
        tex (:atlas/texture atlas)
        aw (:atlas/width atlas)
        ah (:atlas/height atlas)
        glyphs (:atlas/glyphs atlas)
        fb (:atlas/fallback atlas)]
    (when-not (or (keyword? id) (and (string? id) (pos? (count id))))
      (reject! "draw/text :font/atlas missing valid :atlas/id"))
    (when-not (and (integer? gen) (>= gen 0))
      (reject! "draw/text :font/atlas :atlas/generation must be an integer >= 0"))
    (when-not (contains? #{:alpha :msdf} kind)
      (reject! "draw/text :font/atlas :atlas/kind must be :alpha or :msdf"))
    (when-not (and (finite-number? em) (> (double em) 0.0))
      (reject! "draw/text :font/atlas :atlas/em-size must be > 0"))
    (when (some? lh)
      (when-not (and (finite-number? lh) (> (double lh) 0.0))
        (reject! "draw/text :font/atlas :atlas/line-height must be > 0")))
    (when (and (contains? atlas :atlas/ascent) (not (finite-number? ascent)))
      (reject! "draw/text :font/atlas :atlas/ascent must be finite"))
    (when-not (and (finite-number? pad-px) (>= (double pad-px) 0.0))
      (reject! "draw/text :font/atlas :atlas/pad-px must be >= 0"))
    (if (= :msdf kind)
      (when-not (and (finite-number? px-range) (> (double px-range) 0.0))
        (reject! "draw/text :font/atlas :msdf requires :atlas/px-range > 0"))
      (when (some? px-range)
        (when-not (and (finite-number? px-range) (>= (double px-range) 0.0))
          (reject! "draw/text :font/atlas :atlas/px-range must be >= 0"))))
    (cond
      (and (vector? tex) (= :atlas (first tex)))
      (do
        (when-not (and (= 3 (count tex))
                       (let [tid (nth tex 1)]
                         (or (keyword? tid) (and (string? tid) (pos? (count tid)))))
                       (integer? (nth tex 2))
                       (pos? (nth tex 2)))
          (reject! "draw/text :font/atlas GPU :atlas/texture must be [:atlas id generation]"))
        (when-not (and (integer? aw) (pos? aw) (integer? ah) (pos? ah))
          (reject! "draw/text :font/atlas GPU texture requires positive :atlas/width and :atlas/height")))

      (map? tex)
      (let [tw (:width tex)
            th (:height tex)
            rgba (:rgba tex)]
        (when-not (and (integer? tw) (pos? tw)
                       (integer? th) (pos? th)
                       (bytes/bytes? rgba)
                       (= (* 4 tw th) (bytes/length rgba)))
          (reject! "draw/text :font/atlas :atlas/texture requires valid RGBA8 bytes matching dimensions"))
        (when (some? aw)
          (when-not (and (integer? aw) (= aw tw))
            (reject! "draw/text :font/atlas :atlas/width mismatches :atlas/texture :width")))
        (when (some? ah)
          (when-not (and (integer? ah) (= ah th))
            (reject! "draw/text :font/atlas :atlas/height mismatches :atlas/texture :height"))))

      :else
      (reject! "draw/text :font/atlas requires :atlas/texture (map or [:atlas id gen])"))
    (when-not (map? glyphs)
      (reject! "draw/text :font/atlas :atlas/glyphs must be a map"))
    (doseq [[cp glyph] glyphs]
      (when-not (and (integer? cp)
                     (<= 0 cp 0x10FFFF)
                     (not (<= 0xD800 cp 0xDFFF)))
        (reject! "draw/text :font/atlas glyph key must be a Unicode scalar value"))
      (check-glyph-metrics! glyph cp))
    (cond
      (map? fb) (check-glyph-metrics! fb :fallback)
      (integer? fb) (when-not (contains? glyphs fb)
                      (reject! "draw/text :font/atlas integer :atlas/fallback missing from :atlas/glyphs"))
      (nil? fb) (when-not (or (contains? glyphs 0xFFFD) (contains? glyphs 0x3F))
                  (reject! "draw/text :font/atlas requires :atlas/fallback when U+FFFD and '?' are absent"))
      :else (reject! "draw/text :font/atlas :atlas/fallback must be a glyph map or codepoint key")))
  atlas)
