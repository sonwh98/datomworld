(ns dao.postgraphics.uast
  "The restricted first-order typed UAST and its static admission
   (docs/design/dao.postgraphics.v11.md §2.1.2, :108-110).

   Layer 1 references model definitions by address. A definition is plain
   data: a typed, acyclic graph of pure functions with named inputs, output
   units, color domains and evaluation bounds. This namespace decides what
   such a graph may contain so that a target (WGSL through
   `yang.postgraphics.wgpu`, or the CPU evaluator that oracles it) can
   lower it without an interpreter: it is a gate, not a compiler, and it
   requires only dao.jing, dao.host and dao.postgraphics.world for the
   specialization key.

   Admitted: constants, typed reads of declared bounded fields, fixed-size
   vectors and matrices, pure arithmetic and comparisons, selection, declared
   texture sampling and bounded folds. Rejected: recursion, dynamic
   allocation, captured functions, indirect calls, effects, unproven
   indexing, derivative use outside its legal stage or in divergent control.
   Every bound is proved from the graph alone (a literal or a typed
   constant); nothing is waited for at run time.

   `admit` answers the typed graph with a record of what was proved, or
   the diagnostics that refused it. `evaluate` is the CPU evaluator: the
   reference a generated shader is verified against (v11:110)."
  (:refer-clojure :exclude [floats])
  (:require [dao.host.float :as float]
            [dao.host.integer :as integer]
            #?@(:jolt [[jolt.scheme :as scheme]]
                :default [[dao.postgraphics.math :as m]])
            [dao.postgraphics.profile :as profile]
            [dao.postgraphics.world :as world])
  #?(:cljd (:import ["dart:typed_data" ByteData])))


(def version
  "The only definition schema version."
  1)


(def definition-key
  "The key a model definition carries its identity under."
  :dao.postgraphics.model/definition)


(def stages
  "The pipeline stages a definition may be evaluated in."
  #{:vertex :fragment :compute})


(def max-array-length
  "The largest fixed array a definition may declare."
  64)


(def max-field-length
  "The largest field a definition may read."
  1000000)


;; =============================================================================
;; Types
;; =============================================================================

(def scalar-types
  "The scalar types and their bit widths."
  {:f32 32 :i32 32 :u32 32 :bool 1})


(defn scalar-type?
  [x]
  (contains? scalar-types x))


(defn numeric-type?
  [x]
  (contains? #{:f32 :i32 :u32} x))


(defn vector-type?
  "A vector type `[:vec t n]` over a numeric or bool scalar, n from 2 to
   4. Bool vectors are the result of componentwise comparisons; they are
   expression-only and never host-shareable (§6.5)."
  [x]
  (and (vector? x) (= 3 (count x)) (= :vec (first x))
       (or (numeric-type? (nth x 1)) (= :bool (nth x 1)))
       (contains? #{2 3 4} (nth x 2))))


(defn- numeric-vector-type?
  "A vector over a numeric scalar: the operand shape of arithmetic."
  [x]
  (and (vector-type? x) (numeric-type? (nth x 1))))


(defn matrix-type?
  "A square matrix type `[:mat :f32 n]`, n from 2 to 4."
  [x]
  (and (vector? x) (= 3 (count x)) (= :mat (first x))
       (= :f32 (nth x 1))
       (contains? #{2 3 4} (nth x 2))))


(def ^:private max-type-depth
  "Maximum nesting depth of fixed array types so deeply nested malformed
   types cannot exhaust the stack (wgsl-0 review item 15)."
  8)


(defn- value-type-depth?
  [x depth]
  (or (scalar-type? x) (vector-type? x) (matrix-type? x)
      (and (pos? depth)
           (vector? x) (= 3 (count x)) (= :array (first x))
           (value-type-depth? (nth x 1) (dec depth))
           (integer/exact-integer? (nth x 2))
           (<= 1 (nth x 2) max-array-length))))


(defn value-type?
  "A scalar, a vector, a matrix or a fixed-size array `[:array t n]`."
  [x]
  (value-type-depth? x max-type-depth))


(defn type=
  [a b]
  (= a b))


(defn component-type
  "The scalar a value of type t is made of."
  [t]
  (cond
    (scalar-type? t) t
    (vector? t) (nth t 1)
    :else ::none))


(defn type-text
  "The canonical spelling of a type, for diagnostics and keys."
  [t]
  (if (vector? t)
    (str "(" (name (first t)) " " (type-text (nth t 1)) " " (nth t 2) ")")
    (name t)))


;; =============================================================================
;; Declared constants, fields and textures
;; =============================================================================

(defn- range-declared?
  "A declared closed interval `[lo hi]` of finite numbers, lo <= hi."
  [r]
  (and (vector? r) (= 2 (count r))
       (every? #(and (number? %) (float/finite? (double %))) r)
       (<= (first r) (second r))))


(defn- integral-bounded?
  "An exact integer within a closed interval."
  [x lo hi]
  (and (integer/exact-integer? x) (<= lo x hi)))


(defn- finite-scalar?
  [x]
  (and (number? x) (float/finite? (double x))))


(defn- scalar-fits-type?
  "One scalar leaf of exactly the declared scalar type (§6.5): a finite
   f32, an in-range exact i32/u32, or a boolean."
  [type value]
  (case type
    :f32 (finite-scalar? value)
    :i32 (integral-bounded? value -2147483648 2147483647)
    :u32 (integral-bounded? value 0 4294967295)
    :bool (boolean? value)
    false))


(defn- value-fits-type?
  "A literal or constant value of exactly the declared type: every vector
   lane and matrix entry is validated against the declared scalar type, so
   an integer vector never admits a fractional or out-of-range lane
   (§5.1, wgsl-0 review item 13)."
  [type value]
  (cond
    (scalar-type? type) (scalar-fits-type? type value)
    (vector-type? type)
    (and (vector? value) (= (nth type 2) (count value))
         (every? #(scalar-fits-type? (nth type 1) %) value))
    (matrix-type? type)
    (and (vector? value) (= (* (nth type 2) (nth type 2)) (count value))
         (every? #(scalar-fits-type? :f32 %) value))
    :else false))


(defn- host-shareable-type-depth?
  [type depth]
  (cond
    (numeric-type? type) true
    (numeric-vector-type? type) true
    (matrix-type? type) true
    (and (pos? depth) (vector? type) (= 3 (count type)) (= :array (first type)))
    (and (host-shareable-type-depth? (nth type 1) (dec depth))
         (integer/exact-integer? (nth type 2))
         (<= 1 (nth type 2) max-array-length))
    :else false))


(defn- host-shareable-type?
  "A type a storage buffer or uniform parameter may hold (§6.5): numeric
   scalars, numeric vectors, f32 matrices and fixed arrays of those. Bool
   and bool vectors are expression-only and never host-shareable, even
   nested inside an array (wgsl-0 review item 14)."
  [type]
  (host-shareable-type-depth? type max-type-depth))


(def ^:private constant-keys
  "The closed key set of a constant descriptor."
  #{:name :type :value})


(def ^:private field-keys
  "The closed key set of a field descriptor."
  #{:name :type :length})


(def ^:private texture-keys
  "The closed key set of a texture descriptor."
  #{:name :kind :format :components})


(defn- closed-descriptor?
  "A descriptor map carrying only its closed key set (§5.1 item 7),
   checked in O(1) against oversized maps before key enumeration."
  [m allowed]
  (and (map? m)
       (<= (count m) (count allowed))
       (every? allowed (keys m))))


(defn constant-valid?
  "A typed constant: `{:name k :type t :value v}` with a value of the
   declared scalar or vector type, and no unknown keys."
  [c]
  (and (closed-descriptor? c constant-keys)
       (qualified-keyword? (:name c))
       (or (scalar-type? (:type c)) (vector-type? (:type c)))
       (contains? c :value)
       (value-fits-type? (:type c) (:value c))))


(defn field-valid?
  "A declared bounded field: `{:name k :type t :length n}` with a positive
   length no larger than `max-field-length`, and no unknown keys."
  [f]
  (and (closed-descriptor? f field-keys)
       (qualified-keyword? (:name f)) (host-shareable-type? (:type f))
       (integral-bounded? (:length f) 1 max-field-length)))


(defn texture-valid?
  "A declared texture: `{:name k :kind :texture-2d :format f
   :components [:vec :f32 4]}`, and no unknown keys."
  [t]
  (and (closed-descriptor? t texture-keys)
       (qualified-keyword? (:name t))
       (contains? #{:texture-2d} (:kind t))
       (contains? #{:rgba8unorm :rgba16float :r8unorm :rg8unorm} (:format t))
       (= [:vec :f32 4] (:components t))))


(defn constants-of
  "The constants a definition declares, as `{name {:type t :value v}}`."
  [constants]
  (into {}
        (map (fn [c] [(:name c) (select-keys c [:type :value])]))
        constants))


;; =============================================================================
;; The node grammar
;; =============================================================================

(def derivative-ops
  "The primitives that take implicit derivatives."
  #{:dpdx :dpdy :fwidth})


(def cast-ops
  "The scalar casts."
  #{:f32 :i32 :u32})


(defn- same
  "n arguments of one numeric type (a scalar or a vector); the result is
   that type, or its scalar, or a bool, as said."
  [n & [result]]
  (cond-> {:same n}
    result (assoc :result result)))


(def fixed-ops
  "The primitives with fixed scalar signatures: op to `[argument types
   result]`, or to a cast target."
  {:pow [[:f32 :f32] :f32]
   :sqrt [[:f32] :f32]
   :rsqrt [[:f32] :f32]
   :exp [[:f32] :f32]
   :exp2 [[:f32] :f32]
   :log [[:f32] :f32]
   :log2 [[:f32] :f32]
   :sin [[:f32] :f32]
   :cos [[:f32] :f32]
   :floor [[:f32] :f32]
   :ceil [[:f32] :f32]
   :fract [[:f32] :f32]
   :round [[:f32] :f32]
   :cross [[[:vec :f32 3] [:vec :f32 3]] [:vec :f32 3]]
   :mat-vec [[:mat :vec] :vec]
   :mat-mat [[:mat :mat] :mat]
   :not [[:bool] :bool]
   :and [[:bool :bool] :bool]
   :or [[:bool :bool] :bool]
   :dpdx [[:f32] :f32]
   :dpdy [[:f32] :f32]
   :fwidth [[:f32] :f32]})


(def family-ops
  "The primitives over one shared numeric type: op to its rule. `:only`
   restricts the operand scalar type and `:shape` the operand shape
   (`:vector`), enforcing the complete operator-by-type matrix (§6.5,
   wgsl-0 review item 12)."
  {:add (same 2)
   :sub (same 2)
   :mul (same 2)
   :div (same 2)
   :min (same 2)
   :max (same 2)
   :mod (same 2)
   :neg (same 1)
   :abs (same 1)
   :clamp (same 3)
   :mix (assoc (same 3) :only :f32)
   :step (assoc (same 2) :only :f32)
   :dot (assoc (same 2 :scalar) :only :f32 :shape :vector)
   :normalize (assoc (same 1) :only :f32 :shape :vector)
   :length (assoc (same 1 :scalar) :only :f32 :shape :vector)
   :less (same 2 :bool)
   :less-equal (same 2 :bool)
   :greater (same 2 :bool)
   :greater-equal (same 2 :bool)
   :equal (same 2 :bool)
   :not-equal (same 2 :bool)})


(defn primitive?
  [op]
  (or (contains? family-ops op) (contains? fixed-ops op) (contains? cast-ops op)
      (contains? #{:mat-vec :mat-mat} op)))


(defn- accepts?
  "Whether an argument of type have fills a slot of type want (`:mat` and
   `:vec` are the slot wildcards for any matrix or any vector)."
  [want have]
  (cond
    (= want :mat) (matrix-type? have)
    (= want :vec) (vector-type? have)
    :else (type= want have)))


(defn primitive-type
  "The result type of primitive op applied to argument types, or the
   keyword that says why it does not apply: `:unknown-op`, `:arity`,
   `:type`."
  [op argument-types]
  (let [one-numeric-vector
        (fn [t] (or (numeric-type? t) (numeric-vector-type? t)))]
    (cond
      (not (primitive? op))
      :unknown-op

      (contains? cast-ops op)
      (if-not (= 1 (count argument-types))
        :arity
        (if (numeric-type? (first argument-types))
          op
          :type))

      (= :mat-vec op)
      (if-not (= 2 (count argument-types))
        :arity
        (if (and (matrix-type? (first argument-types))
                 (vector-type? (second argument-types))
                 (= :f32 (nth (second argument-types) 1))
                 (= (nth (first argument-types) 2) (nth (second argument-types) 2)))
          [:vec :f32 (nth (first argument-types) 2)]
          :type))

      (= :mat-mat op)
      (if-not (= 2 (count argument-types))
        :arity
        (if (and (matrix-type? (first argument-types))
                 (type= (first argument-types) (second argument-types)))
          (first argument-types)
          :type))

      (= :mix op)
      (if-not (= 3 (count argument-types))
        :arity
        (let [[x y scale] argument-types
              component (component-type x)
              fits (fn [argument] (or (type= argument x) (= :f32 argument)))]
          (if (and x (one-numeric-vector x) (= :f32 component) (fits y) (fits scale))
            x
            :type)))

      (= :clamp op)
      (if-not (= 3 (count argument-types))
        :arity
        (let [[x y scale] argument-types
              component (component-type x)
              fits (fn [argument] (or (type= argument x) (= component argument)))]
          (if (and x (one-numeric-vector x) (fits y) (fits scale))
            x
            :type)))

      (= :step op)
      (if-not (= 2 (count argument-types))
        :arity
        (let [[edge x] argument-types]
          (if (and x (one-numeric-vector x) (= :f32 (component-type x))
                   (or (type= edge x) (= :f32 edge)))
            x
            :type)))

      (contains? fixed-ops op)
      (let [[wanted result] (get fixed-ops op)]
        (if-not (= (count wanted) (count argument-types))
          :arity
          (if (every? true? (map accepts? wanted argument-types))
            result
            :type)))

      :else
      (let [{:keys [same result only shape]} (get family-ops op)
            first-type (first argument-types)]
        (if-not (= same (count argument-types))
          :arity
          (if (and first-type (one-numeric-vector first-type)
                   (every? #(type= first-type %) argument-types)
                   (or (nil? only) (= only (component-type first-type)))
                   (or (nil? shape) (vector-type? first-type)))
            (case result
              :scalar (component-type first-type)
              :bool (if (vector-type? first-type)
                      [:vec :bool (nth first-type 2)]
                      :bool)
              first-type)
            :type))))))


(def forbidden-types
  "Node types no definition may ever hold, by what their name says they
   try: capturing a function, allocating, writing, calling indirectly."
  {:lambda :captured-function
   :closure :captured-function
   :fn :captured-function
   :capture :captured-function
   :alloc :dynamic-allocation
   :new :dynamic-allocation
   :vector-alloc :dynamic-allocation
   :array-alloc :dynamic-allocation
   :cons :dynamic-allocation
   :store :effect
   :write :effect
   :barrier :effect
   :effect :effect
   :dispatch :effect
   :atomic :effect
   :texture-store :effect
   :store-put :effect
   :store-update :effect
   :call-fn :indirect-call
   :call-var :indirect-call
   :apply :indirect-call})


(def node-keys
  "The closed key set of each node type beyond `:type`."
  {:constant #{:name}
   :param #{:name}
   :literal #{:value :value-type}
   :read #{:field :index}
   :component #{:of :index}
   :combine #{:of}
   :call #{:op :args}
   :if #{:test :then :else}
   :sample #{:texture :at :lod}
   :invoke #{:name :args}
   :fold #{:over :count :init :body}
   :fold/acc #{}
   :fold/element #{}
   :fold/index #{}})


(def ^:private max-descriptors
  "Maximum entries in any top-level descriptor or body/function collection
   so admission never performs unrestricted enumeration on oversized
   envelopes (R2-01)."
  256)


(def ^:private max-params
  "Maximum parameters declared by one named function (R2-01)."
  64)


(def ^:private single-expr-slots
  "Single-expression child slots of each node type. Every present key in
   this map MUST hold an expression map (R2-01)."
  {:read [:index]
   :component [:of]
   :if [:test :then :else]
   :sample [:at :lod]
   :fold [:count :init :body]})


(def ^:private ordered-expr-slots
  "Ordered expression child slots of each node type. Every present key in
   this map MUST hold a vector whose elements are all expression maps
   (R2-01)."
  {:combine [:of]
   :call [:args]
   :invoke [:args]})


(defn- slot
  "The child in the single-expression slot key, when it is a node."
  [node key]
  (when (map? (get node key))
    [[key (get node key)]]))


(def ^:private max-children
  "A single node may not enumerate more children than the node budget:
   child enumeration is bounded so a wide malformed slot cannot
   materialize unbounded memory (wgsl-0 review item 5)."
  4096)


(defn- ordered-slot
  "The children of the ordered slot key, as `[key index]` paths, bounded
   to max-children before filtering so a wide malformed vector cannot
   trigger an unbounded scan (wgsl-0 review item 5). Used by post-shape
   passes after shape validation has verified every element is a node map."
  [node key]
  (let [v (get node key)]
    (if (vector? v)
      (into []
            (comp (take max-children)
                  (keep-indexed (fn [i value] (when (map? value) [[key i] value]))))
            v)
      [])))


(defn- expression-children
  "The validated child nodes of node, each with its key path."
  [node]
  (case (:type node)
    :read (slot node :index)
    :component (slot node :of)
    :combine (ordered-slot node :of)
    :call (ordered-slot node :args)
    :invoke (ordered-slot node :args)
    :if (concat (slot node :test) (slot node :then) (slot node :else))
    :sample (concat (slot node :at) (slot node :lod))
    :fold (concat (slot node :count) (slot node :init) (slot node :body))
    []))


(defn- budget-overflow!
  "Abort validation immediately upon a depth/complexity overflow (§5.1
   item 9): a marked exception `admit` catches into a structured refusal,
   so an oversized or malformed input is never traversed past its bound."
  [requirement limit]
  (throw (ex-info "dao.postgraphics.uast: validation budget exceeded"
                  {:dao.postgraphics.uast/overflow true
                   :requirement requirement
                   :limit limit})))


;; =============================================================================
;; What a node proves: type, uniformity and integer range
;; =============================================================================

(def default-limits
  "The canonical limits admission proves a graph within. `admit`'s opts
   `:limits` may tighten them; local policy owns the hard ceilings, so a
   caller cannot raise a bound above its policy value (§5.1 item 8)."
  {:max-depth 48
   :max-nodes 4096
   :max-work 4096
   :loop-bound 64
   :max-inline-depth 8})


(def policy-limits
  "The local policy's hard ceilings on admission limits (§5.1 item 8).
   Untrusted caller limits are capped at these bounds, never above them."
  default-limits)


(defn- effective-limits
  "The limits admission runs under: the canonical defaults tightened by
   any caller limits, with every numeric bound capped at the local policy
   ceiling so an untrusted caller cannot raise a hard ceiling (§5.1 item 8)."
  [caller-limits]
  (merge default-limits
         (into {}
               (map (fn [[k v]]
                      [k (let [ceiling (get policy-limits k)]
                           (if (and (number? v) (number? ceiling))
                             (min v ceiling)
                             v))]))
               caller-limits)))


(defn- limits-valid?
  "Caller limits are a map of recognized keys to exact, finite,
   nonnegative integers. `##NaN`, `nil`, floats, negatives and unknown keys
   are rejected structurally before any comparison can be disabled by
   them; a value above the policy ceiling is capped by effective-limits,
   never honored (wgsl-0 review item 3)."
  [limits]
  (and (map? limits)
       (every? (fn [[k v]]
                 (and (contains? policy-limits k)
                      (integer/exact-integer? v)
                      (<= 0 v)))
               limits)))


(def integer-types
  "The scalar types that can count or index."
  #{:i32 :u32})


(defn- within?
  "The closed interval inner inside the closed interval outer. An
   inverted interval (lo > hi) proves nothing and is refused (§5.1 item 5)."
  [inner outer]
  (and inner outer
       (<= (first inner) (second inner))
       (<= (first outer) (second outer))
       (<= (first outer) (first inner)) (<= (second inner) (second outer))))


(defn- single-value
  "The one value a proven interval of a single value holds, else nil."
  [range]
  (when (and range (= (first range) (second range)))
    (first range)))


(def ^:private i32-bounds [-2147483648 2147483647])


(def ^:private u32-bounds [0 4294967295])


(defn- type-bounds
  "The representable closed interval of an integer scalar type."
  [type]
  (case type
    :i32 i32-bounds
    :u32 u32-bounds
    nil))


(def ^:private safe-int-limit 9007199254740991)


(defn- safe-neg
  "Checked negation: nil outside the portable safe-integer domain."
  [a]
  (when (integer/safe-native? a)
    (- a)))


(defn- safe-add
  "Checked addition without BigInt promotion: nil when either operand or
   the exact sum would leave the portable safe-integer domain, so an
   interval proof is dropped rather than overflowing any host (wgsl-0
   review item 7)."
  [a b]
  (when (and (integer/safe-native? a) (integer/safe-native? b))
    (cond
      (and (pos? b) (> a (- safe-int-limit b))) nil
      (and (neg? b) (< a (- (- safe-int-limit) b))) nil
      :else (+ a b))))


(defn- safe-mul
  "Checked multiplication without BigInt promotion: nil when either
   operand or the exact product would leave the portable safe-integer
   domain (wgsl-0 review item 7)."
  [a b]
  (when (and (integer/safe-native? a) (integer/safe-native? b))
    (let [aa (if (neg? a) (- a) a)
          bb (if (neg? b) (- b) b)]
      (cond
        (or (zero? aa) (zero? bb)) 0
        (> aa (quot safe-int-limit bb)) nil
        :else (* a b)))))


#?(:jolt
   (def ^:private scheme-f32-round
     (scheme/eval-string
       "(lambda (x)
          (let ([b (make-bytevector 4)])
            (bytevector-ieee-single-set! b 0 (inexact x) (endianness little))
            (bytevector-ieee-single-ref b 0 (endianness little))))")))


(defn- f32-round
  "Round a host double to IEEE-754 binary32, the declared f32 precision.
   A discrete index or cast proof must model the target's rounding, not
   the binary64 oracle's (§6.5, wgsl-0 review item 6). Uses unchecked
   IEEE-754 narrowing on JVM so values beyond Float/MAX_VALUE and
   nonfinite inputs map to +/-Inf or NaN instead of throwing a checked
   cast exception (R3-01)."
  [x]
  #?(:jolt (scheme-f32-round x)
     :cljd (let [bd (ByteData. 4)]
             (.setFloat32 bd 0 (double x))
             (.getFloat32 bd 0))
     :clj (double (unchecked-float (double x)))
     :cljs (js/Math.fround x)))


(defn- cast-range-to-int
  "Sound interval transfer for a cast to `:i32` or `:u32`. When the
   source operand has type `:f32`, endpoints are quantized to binary32
   first so boundary values like 0.99999999 or 2147483647.0 cannot prove
   an unsound binary64 index (wgsl-0 review item 6)."
  [a source-type bounds]
  (if (= :f32 source-type)
    (let [lo (f32-round (first a))
          hi (f32-round (second a))]
      (when (and (float/finite? lo) (float/finite? hi)
                 (within? [lo hi] bounds))
        [(integer/trunc-native lo) (integer/trunc-native hi)]))
    (when (and (integer/safe-native? (first a))
               (integer/safe-native? (second a))
               (within? a bounds))
      a)))


(defn- range-of-call
  "The interval an integer primitive application is proved to lie in, or
   nil when the operands' intervals do not settle it. Every answer is a
   sound overapproximation under the declared 32-bit modular execution
   semantics (§5.1 item 5): a modular op whose mathematical interval
   leaves the type's representable bounds drops its proof (nil) rather
   than claim a range the wrapped result may not hold. `:clamp` is sound
   for disjoint intervals, and `:mod`'s range is proved only for a
   positive singleton divisor and a non-negative dividend — a negative
   divisor has no proved range."
  [op ranges type arg-types]
  (when (every? some? ranges)
    (let [[a b c] ranges
          bounds (type-bounds type)
          pair (fn [f] [(f (first a) (first b)) (f (second a) (second b))])
          modular (fn [r] (when (and bounds (within? r bounds)) r))
          checked (fn [xs] (when (and xs (every? some? xs)) (vec xs)))]
      (case op
        :add (modular (checked [(safe-add (first a) (first b))
                                (safe-add (second a) (second b))]))
        :sub (modular (checked [(safe-add (first a) (safe-neg (second b)))
                                (safe-add (second a) (safe-neg (first b)))]))
        :mul (modular (let [products [(safe-mul (first a) (first b))
                                      (safe-mul (first a) (second b))
                                      (safe-mul (second a) (first b))
                                      (safe-mul (second a) (second b))]]
                        (when (every? some? products)
                          [(reduce min products) (reduce max products)])))
        :neg (modular (checked [(safe-neg (second a)) (safe-neg (first a))]))
        :min (pair min)
        :max (pair max)
        :mod (when-let [divisor (single-value b)]
               (when (and (pos? divisor) (<= 0 (first a)))
                 [0 (dec divisor)]))
        :clamp (when (and c (single-value b) (single-value c)
                          (<= (single-value b) (single-value c)))
                 (let [lo (single-value b)
                       hi (single-value c)]
                   [(max lo (min (first a) hi))
                    (max lo (min (second a) hi))]))
        :i32 (cast-range-to-int a (first arg-types) i32-bounds)
        :u32 (cast-range-to-int a (first arg-types) u32-bounds)
        nil))))


(defn- int-vector-type?
  [t]
  (and (vector-type? t) (contains? integer-types (nth t 1))))


(defn- vector-value-lane-ranges
  "Per-lane singleton intervals `[[v0 v0] [v1 v1] ...]` for an integer vector
   literal or constant value (P1-06, R2-P0)."
  [t value]
  (when (and (int-vector-type? t)
             (vector? value)
             (= (nth t 2) (count value))
             (every? integer/exact-integer? value))
    (mapv (fn [v] [v v]) value)))


(defn- vector-param-lane-ranges
  "Per-lane closed interval `[[lo hi] [lo hi] ...]` replicated across all `n`
   lanes for a ranged integer vector parameter (P1-06, R2-P0)."
  [t range]
  (when (and (int-vector-type? t) (range-declared? range))
    (vec (repeat (nth t 2) range))))


(defn- check-integer-div-mod!
  "Component-aware soundness check for scalar and vector integer `:div` and
   `:mod` (P1-06): every lane must prove a strictly nonzero divisor interval,
   and every signed `:i32` lane whose divisor interval includes `-1` must
   prove the dividend excludes `INT_MIN` (-2147483648)."
  [refuse! path op result p0 p1]
  (let [comp-t (component-type result)
        vec? (vector-type? result)
        n (if vec? (nth result 2) 1)
        dv-lanes (if vec?
                   (or (:lane-ranges p0) (vec (repeat n nil)))
                   [(:range p0)])
        dr-lanes (if vec?
                   (or (:lane-ranges p1) (vec (repeat n nil)))
                   [(:range p1)])]
    (loop [i 0]
      (when (< i n)
        (let [dv (nth dv-lanes i)
              dr (nth dr-lanes i)]
          (cond
            (or (nil? dr) (<= (first dr) 0 (second dr)))
            (refuse! :semantic path :op :division-by-zero
                     (cond-> {:op op :divisor-range dr}
                       vec? (assoc :lane i)))

            (and (= :i32 comp-t)
                 (<= (first dr) -1 (second dr))
                 (or (nil? dv) (<= (first dv) -2147483648 (second dv))))
            (refuse! :semantic path :op :integer-overflow
                     (cond-> {:op op :dividend-range dv :divisor-range dr}
                       vec? (assoc :lane i)))

            :else
            (recur (inc i))))))))


(defn- proof
  "A node's proof: `{:type t :uniform u :range r}`, r the proven closed
   interval of an integer scalar (nil when none is proved). Integer vector
   expressions may also carry internal `:lane-ranges` for component-aware
   proofs (stripped before exposing `:proofs` on the admitted record)."
  ([type uniform range]
   {:type type :uniform (boolean uniform) :range range})
  ([type uniform range lane-ranges]
   (cond-> {:type type :uniform (boolean uniform) :range range}
     lane-ranges (assoc :lane-ranges lane-ranges))))


(declare infer)


(defn- infer-at
  [ctx node key path env divergent?]
  (infer ctx (get node key) (conj path key) env divergent?))


(defn- infer-args
  [ctx node path env divergent?]
  (mapv (fn [i] (infer ctx (nth (:args node) i) (conj path :args i) env divergent?))
        (range (count (:args node)))))


(defn- uniform-all
  [proofs]
  (every? :uniform proofs))


(defn- infer
  "What is proved about the expression at node/path under env and the
   divergent? flag (true inside a branch whose condition varies, or a loop
   whose bound varies). Answers nil after refusing what it cannot prove."
  [ctx node path env divergent?]
  (let [{:keys [refuse! limits memo budget]} ctx
        cached (get @memo path)]
    (if cached
      cached
      (do
        ;; Consume the shared node budget and abort immediately on
        ;; exhaustion, so inference never expands past the bound (wgsl-0
        ;; review item 5).
        (vswap! budget dec)
        (when (neg? @budget)
          (budget-overflow! :nodes (:max-nodes limits)))
        (let [missing (fn [requirement reason evidence]
                        (refuse! :semantic path requirement reason evidence))
              type (:type node)
              result
              (when (map? node)
                (case type
                  :constant
                  (if-some [constant (get-in env [:constants (:name node)])]
                    (proof (:type constant) true
                           (when (integer/exact-integer? (:value constant))
                             [(:value constant) (:value constant)])
                           (vector-value-lane-ranges (:type constant) (:value constant)))
                    (missing :constant :unbound-constant {:name (:name node)}))

                  :param
                  (if-some [param (get-in env [:params (:name node)])]
                    (proof (:type param) (:uniform param) (:range param)
                           (or (:lane-ranges param)
                               (vector-param-lane-ranges (:type param) (:range param))))
                    (missing :param :unbound-param {:name (:name node)}))

                  :literal
                  (proof (:value-type node) true
                         (cond
                           (and (integer-types (:value-type node))
                                (integer/exact-integer? (:value node)))
                           [(:value node) (:value node)]

                           (and (= :f32 (:value-type node))
                                (finite-scalar? (:value node)))
                           [(:value node) (:value node)]

                           :else nil)
                         (vector-value-lane-ranges (:value-type node) (:value node)))

                  :read
                  (let [index (infer-at ctx node :index path env divergent?)
                        field (get-in env [:fields (:field node)])]
                    (cond
                      (nil? field)
                      (missing :field :unbound-field {:name (:field node)})

                      (nil? index)
                      nil

                      (not (integer-types (:type index)))
                      (refuse! :semantic (conj path :index) :index
                               :index-integer-required {:type (:type index)})

                      (not (within? (:range index) [0 (dec (:length field))]))
                      (missing :index :unproven-index
                               {:range (:range index) :length (:length field)})

                      :else
                      (proof (:type field) (:uniform index) nil)))

                  :component
                  (let [of (infer-at ctx node :of path env divergent?)
                        index (:index node)]
                    (cond
                      (nil? of)
                      nil

                      (not (vector-type? (:type of)))
                      (missing :of :vector-required {:type (:type of)})

                      (not (and (integer/exact-integer? index)
                                (<= 0 index) (< index (nth (:type of) 2))))
                      (missing :index :unproven-index {:index index :of (:type of)})

                      :else
                      (proof (nth (:type of) 1) (:uniform of)
                             (when-let [lr (:lane-ranges of)] (nth lr index)))))

                  :combine
                  (if-not (vector? (:of node))
                    (missing :of :arity {:of (:of node)})
                    (let [parts (:of node)
                          proofs (mapv (fn [i]
                                         (infer ctx (nth parts i) (conj path :of i)
                                                env divergent?))
                                       (range (count parts)))]
                      (cond
                        (not (<= 2 (count parts) 4))
                        (missing :of :arity {:count (count parts)})

                        (not (every? some? proofs))
                        nil

                        (not (every? #(numeric-type? (:type %)) proofs))
                        (missing :of :scalar-required {:types (mapv :type proofs)})

                        (not (apply = (mapv :type proofs)))
                        (missing :of :type-mismatch {:types (mapv :type proofs)})

                        :else
                        (let [elem-t (:type (first proofs))]
                          (proof [:vec elem-t (count parts)]
                                 (uniform-all proofs) nil
                                 (when (integer-types elem-t)
                                   (mapv :range proofs)))))))

                  :call
                  (let [proofs (infer-args ctx node path env divergent?)
                        op (:op node)
                        types (mapv :type proofs)
                        result (when (every? some? proofs)
                                 (primitive-type op types))]
                    (if-not (every? some? proofs)
                      nil
                      (if (contains? #{:unknown-op :arity :type} result)
                        (refuse! :semantic path :op result {:op op :types types})
                        (do
                          (when (contains? derivative-ops op)
                            (when-not (= :fragment (:stage ctx))
                              (refuse! :semantic path :op :derivative-stage {:op op}))
                            (when divergent?
                              (refuse! :semantic path :op :derivative-in-divergent
                                       {:op op})))
                          (when (= :pow op)
                            (let [base-range (:range (first proofs))]
                              (when (or (nil? base-range) (neg? (first base-range)))
                                (refuse! :semantic path :op :pow-negative-base
                                         {:op op :base-range base-range}))))
                          (when (and (contains? #{:div :mod} op)
                                     (contains? integer-types (component-type result)))
                            (check-integer-div-mod! refuse! path op result
                                                    (first proofs) (second proofs)))
                          (proof result (uniform-all proofs)
                                 (when (and (integer-types result) (not (contains? derivative-ops op)))
                                   (range-of-call op (mapv :range proofs) result types)))))))

                  :if
                  (let [test (infer-at ctx node :test path env divergent?)
                        branches-divergent? (boolean (and test (or divergent?
                                                                   (not (:uniform test)))))]
                    (if (nil? test)
                      nil
                      (if-not (= :bool (:type test))
                        (missing :test :boolean-test {:type (:type test)})
                        (let [then (infer-at ctx node :then path env branches-divergent?)
                              else (infer-at ctx node :else path env branches-divergent?)]
                          (cond
                            (not (and then else))
                            nil

                            (not= (:type then) (:type else))
                            (missing :test :type-mismatch {:then (:type then) :else (:type else)})

                            :else
                            (proof (:type then)
                                   (and (:uniform test) (:uniform then) (:uniform else))
                                   (when (and (:range then) (:range else))
                                     [(min (first (:range then)) (first (:range else)))
                                      (max (second (:range then)) (second (:range else)))])))))))

                  :sample
                  (let [at (infer-at ctx node :at path env divergent?)
                        lod (when (contains? node :lod)
                              (infer-at ctx node :lod path env divergent?))]
                    (cond
                      (not (get-in env [:textures (:texture node)]))
                      (missing :texture :undeclared-texture {:name (:texture node)})

                      (not (and at (= [:vec :f32 2] (:type at))
                                (or (not (contains? node :lod))
                                    (and lod (= :f32 (:type lod))))))
                      (missing :at :type-mismatch {:at (:type at) :lod (:type lod)})

                      :else
                      (do
                        (when-not (contains? node :lod)
                          (when-not (= :fragment (:stage ctx))
                            (refuse! :semantic path :lod :derivative-stage
                                     {:reason :implicit-lod}))
                          (when divergent?
                            (refuse! :semantic path :lod :derivative-in-divergent
                                     {:reason :implicit-lod})))
                        (proof [:vec :f32 4]
                               (and (:uniform at) (or (nil? lod) (:uniform lod)))
                               nil))))

                  :fold/acc
                  (if-some [binding (peek (:folds env))]
                    (proof (:type binding) (:acc-uniform binding) nil)
                    (missing :type :unbound-binding {:binding type}))

                  :fold/element
                  (if-some [binding (peek (:folds env))]
                    (proof (:field-type binding) true nil)
                    (missing :type :unbound-binding {:binding type}))

                  :fold/index
                  (if-some [binding (peek (:folds env))]
                    (proof :i32 true (:index-range binding))
                    (missing :type :unbound-binding {:binding type}))

                  :fold
                  (let [count (infer-at ctx node :count path env divergent?)
                        init (infer-at ctx node :init path env divergent?)
                        field (get-in env [:fields (:over node)])
                        count-value (when count (single-value (:range count)))]
                    (cond
                      (nil? field)
                      (missing :over :unbound-field {:name (:over node)})

                      (not (and count init))
                      nil

                      (not (integer-types (:type count)))
                      (refuse! :semantic (conj path :count) :count
                               :count-integer-required {:type (:type count)})

                      (nil? count-value)
                      (refuse! :semantic (conj path :count) :count :unproven-bound
                               {:range (:range count)})

                      ;; §5.1 item 6: admission and work budgeting read the
                      ;; same verified count representation (a literal or a
                      ;; typed constant). A proved singleton built by any
                      ;; other expression is conservatively refused so the
                      ;; two can never disagree.
                      (not (contains? #{:literal :constant} (:type (:count node))))
                      (refuse! :semantic (conj path :count) :count :unproven-bound
                               {:range (:range count) :count-type (:type (:count node))})

                      (not (<= 0 count-value (:loop-bound limits)))
                      (refuse! :semantic (conj path :count) :count :loop-bound
                               {:count count-value :limit (:loop-bound limits)})

                      (> count-value (:length field))
                      (refuse! :semantic (conj path :count) :count :fold-field-bound
                               {:count count-value :length (:length field)})

                      (> (* count-value (:work env)) (:max-work limits))
                      (refuse! :semantic (conj path :count) :count :work-exceeded
                               {:work (* count-value (:work env)) :limit (:max-work limits)})

                      :else
                      (let [body-path (conj path :body)
                            binding {:type (:type init)
                                     :field-type (:type field)
                                     :index-range [0 (max 0 (dec count-value))]}
                            fold-env (fn [acc-uniform]
                                       (-> env
                                           (update :folds conj (assoc binding :acc-uniform acc-uniform))
                                           (assoc :work (* count-value (:work env)))))
                            memo-snapshot @memo
                            body (infer ctx (:body node) body-path
                                        (fold-env (:uniform init)) divergent?)
                            ;; Uniformity fixpoint (§5.1 item 2, wgsl-0 review
                            ;; item 1): the accumulator feeds the next iteration,
                            ;; so a varying body makes the accumulator varying.
                            ;; Re-infer under the stabilized uniformity with the
                            ;; body's first-pass memo entries cleared, so an
                            ;; optimistic proof that approved a derivative cannot
                            ;; be reused.
                            body (if (and body (not (:uniform body)) (:uniform init))
                                   (do (vreset! memo memo-snapshot)
                                       (infer ctx (:body node) body-path
                                              (fold-env false) divergent?))
                                   body)]
                        (cond
                          (nil? body)
                          nil

                          (not= (:type init) (:type body))
                          (refuse! :semantic (conj path :body) :body :type-mismatch
                                   {:init (:type init) :body (:type body)})

                          :else
                          (proof (:type init)
                                 (and (:uniform init) (:uniform body))
                                 (if (zero? count-value)
                                   (:range init)
                                   (:range body)))))))

                  :invoke
                  (let [function (get-in env [:functions (:name node)])
                        proofs (infer-args ctx node path env divergent?)]
                    (cond
                      (nil? function)
                      (missing :name :function-unresolved {:name (:name node)})

                      (not (every? some? proofs))
                      nil

                      (not= (count (:params function)) (count proofs))
                      (missing :args :arity {:expected (count (:params function))
                                             :given (count proofs)})

                      ;; Check the prospective depth: at the ceiling no
                      ;; further invocation may inline (wgsl-0 review item 16).
                      (>= (:inline-depth env) (:max-inline-depth limits))
                      (missing :name :inline-depth-exceeded {:name (:name node)})

                      :else
                      (infer ctx (:body function) (conj path :inline)
                             (assoc env
                                    :params (into {}
                                                  (map (fn [name argument]
                                                         [name (cond-> {:type (:type argument)
                                                                        :uniform (:uniform argument)
                                                                        :range (:range argument)}
                                                                 (:lane-ranges argument)
                                                                 (assoc :lane-ranges (:lane-ranges argument)))])
                                                       (:params function) proofs))
                                    :inline-depth (inc (:inline-depth env))
                                    :folds [])
                             divergent?)))

                  (do (refuse! :structural path :type
                               (get forbidden-types type :unknown-node) {:type type})
                      nil)))]
          (vswap! memo assoc path result)
          result)))))


;; =============================================================================
;; The definition envelope
;; =============================================================================

(def ^:private definition-keys
  "The closed key set of a definition beyond its identity."
  #{:version :stage :inputs :outputs :bodies :fields :textures :constants
    :functions})


(def ^:private required-definition-keys
  [:version :stage :inputs :outputs :bodies])


(def ^:private input-keys
  "A declared input: name, type, optional closed range, whether it is
   uniform across the invocation, units and color domain."
  #{:name :type :range :uniform :units :domain})


(def ^:private output-keys
  #{:name :type :range :units :domain})


(def ^:private function-keys
  "A named function: ordered parameter names and its body."
  #{:params :body})


(def ^:private optional-node-keys
  "Node keys that may be absent."
  #{:lod})


(defn- closed?
  [m allowed]
  (and (map? m)
       (<= (count m) (count allowed))
       (every? allowed (keys m))))


(defn- names-distinct?
  [entries]
  (and (every? (fn [entry] (qualified-keyword? (:name entry))) entries)
       (let [names (mapv :name entries)]
         (or (empty? names) (apply distinct? names)))))


(defn- literal-valid?
  "A literal holds a finite value of its declared type."
  [node]
  (value-fits-type? (:value-type node) (:value node)))


(defn- value-failures
  "What is wrong with the values of a well-keyed node: [key reason].
   Every non-expression field is validated structurally so malformed or
   deeply nested data cannot survive in an unreachable function body
   (R2-01)."
  [node]
  (case (:type node)
    :constant (when-not (qualified-keyword? (:name node)) [:name :unbound-constant])
    :param (when-not (qualified-keyword? (:name node)) [:name :unbound-param])
    :literal (when-not (literal-valid? node) [:value :literal-invalid])
    :component (when-not (integer/exact-integer? (:index node)) [:index :unproven-index])
    :combine (when-not (and (vector? (:of node)) (<= 2 (count (:of node)) 4)) [:of :arity])
    :call (cond (not (keyword? (:op node))) [:op :unknown-op]
                (not (vector? (:args node))) [:args :vector-required])
    :sample (when-not (keyword? (:texture node)) [:texture :texture-required])
    :read (when-not (keyword? (:field node)) [:field :field-required])
    :invoke (cond (not (qualified-keyword? (:name node))) [:name :function-unresolved]
                  (not (vector? (:args node))) [:args :vector-required])
    :fold (when-not (keyword? (:over node)) [:over :field-required])
    nil))


(defn- malformed-evidence
  "Bounded diagnostic evidence for a non-map child value so reporting a
   deeply nested malformed value never traverses it."
  [x]
  (if (or (nil? x) (number? x) (string? x) (keyword? x) (boolean? x))
    x
    {:malformed true}))


(defn- shape-visit
  "One node of the single fail-fast shape traversal (wgsl-0 review item 5,
   R2-01): charge the shared decrementing node budget, enforce the depth
   ceiling, check the node's grammar, record any invoked function name,
   bound map and vector widths in O(1), then visit EVERY present single
   expression slot and EVERY element of EVERY ordered expression slot
   without filtering out non-map children. Any budget/depth exhaustion
   aborts immediately with a marked overflow."
  [node at depth limits refuse! budget invoked]
  (vswap! budget dec)
  (when (neg? @budget)
    (budget-overflow! :nodes (:max-nodes limits)))
  (when (> depth (:max-depth limits))
    (budget-overflow! :depth (:max-depth limits)))
  (if-not (map? node)
    (refuse! :structural at :type :node-required (malformed-evidence node))
    (let [type (:type node)
          allowed (get node-keys type)]
      (if-not (some? allowed)
        (refuse! :structural at :type
                 (get forbidden-types type :unknown-node) {:type type})
        (do
          (when (> (count node) (+ (count allowed) 16))
            (budget-overflow! :nodes (:max-nodes limits)))
          (doseq [key (keys node)]
            (when (and (not= key :type) (not (contains? allowed key)))
              (refuse! :structural at key :node-key-unknown key)))
          (doseq [key allowed]
            (when (and (not (contains? node key))
                       (not (contains? optional-node-keys key)))
              (refuse! :structural at key :field-required key)))
          (when-let [[key reason] (value-failures node)]
            (refuse! :structural (conj at key) key reason
                     {:value (malformed-evidence (get node key))}))
          (when (and invoked (= :invoke type) (qualified-keyword? (:name node)))
            (vswap! invoked conj (:name node)))
          (doseq [slot-key (get single-expr-slots type)]
            (when (contains? node slot-key)
              (shape-visit (get node slot-key) (conj at slot-key)
                           (inc depth) limits refuse! budget invoked)))
          (doseq [slot-key (get ordered-expr-slots type)]
            (when (contains? node slot-key)
              (let [v (get node slot-key)]
                (when (vector? v)
                  (when (> (count v) @budget)
                    (budget-overflow! :nodes (:max-nodes limits)))
                  (doseq [[i child] (map-indexed vector v)]
                    (shape-visit child (conj at [slot-key i])
                                 (inc depth) limits refuse! budget invoked)))))))))))


(defn- check-shape
  "Every node of the expression at root is a well-formed member of the
   grammar, within the depth ceiling and the shared decrementing node
   budget. A single fail-fast traversal aborts the moment either is
   exhausted (wgsl-0 review item 5)."
  ([root path limits refuse! budget]
   (check-shape root path limits refuse! budget nil))
  ([root path limits refuse! budget invoked]
   (try
     (shape-visit root path 1 limits refuse! budget invoked)
     (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) e
       (if (:dao.postgraphics.uast/overflow (ex-data e))
         (if (= :depth (:requirement (ex-data e)))
           (refuse! :structural path :depth :depth-exceeded
                    {:depth (inc (:max-depth limits)) :limit (:max-depth limits)})
           (refuse! :structural path :nodes :complexity-budget
                    {:nodes (inc (:max-nodes limits)) :limit (:max-nodes limits)}))
         (throw e))))))


(defn- check-functions
  "Named functions are well formed, parameter lists are bounded, and the
   call graph is acyclic. Every retained function body (including
   unreachable functions) shares the same decrementing node budget as the
   outputs, and invoke targets are collected during the single shape pass
   so no extra traversal runs after structural failure (R2-01)."
  [functions limits refuse! budget found]
  (let [calls (volatile! {})]
    (doseq [[name function] functions]
      (when (empty? @found)
        (if-not (qualified-keyword? name)
          (refuse! :structural [name] :functions :name-required name)
          (if-not (and (closed? function function-keys)
                       (every? #(contains? function %) function-keys))
            (refuse! :structural [name] :functions :function-required function)
            (let [params (:params function)]
              (cond
                (not (vector? params))
                (refuse! :structural [name :params] :params :params-required params)

                (> (count params) max-params)
                (refuse! :structural [name :params] :params :complexity-budget
                         {:count (count params) :limit max-params})

                (not (and (every? qualified-keyword? params)
                          (or (empty? params) (apply distinct? params))))
                (refuse! :structural [name :params] :params :params-required params)

                :else
                (let [invoked (volatile! #{})]
                  (check-shape (:body function) [name :body] limits refuse! budget invoked)
                  (vswap! calls assoc name (vec (sort-by str @invoked))))))))))
    (when (empty? @found)
      (when-let [chain (world/cycle-in (fn [name] (get @calls name []))
                                       (sort-by str (keys functions)))]
        (refuse! :structural [(first chain)] :functions :recursion {:chain chain})))))


(defn- input-valid?
  [input]
  (and (closed? input input-keys)
       (qualified-keyword? (:name input))
       (value-type? (:type input))
       ;; A uniform input lives in a host-shareable uniform buffer, so it
       ;; may not be bool or a bool vector (§6.5, wgsl-0 review item 14).
       (or (not (true? (:uniform input)))
           (host-shareable-type? (:type input)))
       (or (not (contains? input :range)) (range-declared? (:range input)))
       (or (not (contains? input :uniform)) (boolean? (:uniform input)))
       (keyword? (:units input))
       (keyword? (:domain input))))


(defn- output-valid?
  [output]
  (and (closed? output output-keys)
       (qualified-keyword? (:name output))
       (value-type? (:type output))
       (or (not (contains? output :range)) (range-declared? (:range output)))
       (keyword? (:units output))
       (keyword? (:domain output))))


(defn- count-value
  "The one value a fold count is proved to hold, read from the same
   verified singleton representation admission uses (§5.1 item 6): a
   literal's value, or a named typed constant's value. nil when the count
   is not a proved singleton, so work accounting and admission agree —
   a non-singleton count is refused by admission, never silently counted."
  [count constants]
  (case (:type count)
    :literal (:value count)
    :constant (get-in constants [(:name count) :value])
    nil))


(def ^:private work-cap
  "A saturation ceiling far above any policy max-work and well inside
   every host's exact integer range, so saturating arithmetic never
   overflows on CLJ, CLJS, CLJD or Jolt."
  1000000000)


(defn- sat+
  "Portable saturating addition for nonnegative work counts (wgsl-0
   review item 2)."
  [a b]
  (cond
    (>= a work-cap) work-cap
    (>= b work-cap) work-cap
    (> a (- work-cap b)) work-cap
    :else (+ a b)))


(defn- sat*
  "Portable saturating multiplication for nonnegative work counts (wgsl-0
   review item 2)."
  [a b]
  (cond
    (or (zero? a) (zero? b)) 0
    (or (>= a work-cap) (>= b work-cap)) work-cap
    (> a (quot work-cap b)) work-cap
    :else (* a b)))


(defn- expression-work
  "The cumulative fold iterations one evaluation of the expression
   performs (§5.1 item 3): a fold runs its initializer exactly once — even
   at count zero — plus count iterations of its body; nested folds
   multiply, sibling folds sum, and an inlined :invoke adds its function
   body's work. All arithmetic saturates (wgsl-0 review item 2). fn-work
   answers a named function's memoized body work."
  [node constants functions fn-work]
  (case (:type node)
    :fold (let [c (count-value (:count node) constants)]
            (if (nil? c)
              0
              (sat+ (expression-work (:init node) constants functions fn-work)
                    (sat* c (max 1 (expression-work (:body node) constants functions fn-work))))))
    :invoke (sat+ (reduce sat+ 0 (map (fn [[_ child]]
                                        (expression-work child constants functions fn-work))
                                      (expression-children node)))
                  (if (contains? functions (:name node))
                    (fn-work (:name node))
                    0))
    (reduce sat+ 0 (map (fn [[_ child]]
                          (expression-work child constants functions fn-work))
                        (expression-children node)))))


(defn work-of
  "The cumulative fold iterations one evaluation of an admitted graph
   performs, summed across sibling folds, inlined :invoke expansions and
   all its outputs (§5.1 item 3); 0 for a graph without a fold."
  [admitted]
  (let [graph (:graph admitted)
        constants (constants-of (:constants graph))
        functions (:functions graph)
        fn-memo (volatile! {})
        fn-work (fn fn-work
                  [name]
                  (if-let [w (get @fn-memo name)]
                    w
                    (let [body (get-in functions [name :body])
                          w (if body
                              (expression-work body constants functions fn-work)
                              0)]
                      (vswap! fn-memo assoc name w)
                      w)))]
    (reduce sat+ 0 (map (fn [body] (expression-work body constants functions fn-work))
                        (vals (:bodies graph))))))


(defn- proof-env
  "What the bodies of definition are proved under."
  [definition]
  {:constants (constants-of (:constants definition))
   :params (into {}
                 (map (fn [input]
                        [(:name input) {:type (:type input)
                                        :range (:range input)
                                        :uniform (true? (:uniform input))}]))
                 (:inputs definition))
   :fields (into {}
                 (map (fn [field]
                        [(:name field) {:type (:type field)
                                        :length (:length field)}]))
                 (:fields definition))
   :textures (into {} (map (fn [texture] [(:name texture) texture]))
                   (:textures definition))
   :functions (:functions definition)
   :folds []
   :work 1
   :inline-depth 0})


(defn- proof-context
  [stage limits refuse!]
  {:stage stage
   :limits limits
   :refuse! refuse!
   :memo (volatile! {})
   ;; One shared decrementing node budget across outputs, function bodies
   ;; and inline expansions (wgsl-0 review item 5).
   :budget (volatile! (:max-nodes limits))})


(defn- admitted
  "Build the admitted graph and proof summary. `world/normalize`
   canonicalizes integral floating-point literals (including `-0.0` and
   `0.0`) to canonical integer `0` (`+0.0` when evaluated as `:f32`) so
   content-addressed graph identity is independent of numeric spelling;
   runtime parameters (`-0.0`) and computed negative fractions
   (`round(-0.5)`, `round(-0.2)`) retain their IEEE-754 negative-zero
   sign through `evaluate` (R2-04)."
  [definition stage limits ctx]
  (let [graph (try (world/normalize (select-keys definition
                                                 [:stage :inputs :outputs :bodies :fields
                                                  :textures :constants :functions]))
                   (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) e
                     ((:refuse! ctx) :structural [] :definition
                                     (world/refusal-reason e) (select-keys (ex-data e) [:path :value]))
                     nil))
        outputs (mapv :name (:outputs definition))
        proofs (into {}
                     (map (fn [name]
                            (let [proof (get @(:memo ctx) [:bodies name])]
                              [name (select-keys proof [:type :uniform :range])])))
                     outputs)]
    (when graph
      {:status :admitted
       :stage stage
       :limits limits
       :graph graph
       :types (into {} (map (fn [[name proof]] [name (:type proof)]) proofs))
       :uniformity (into {} (map (fn [[name proof]]
                                   [name (if (:uniform proof)
                                           :uniform :varying)])
                                 proofs))
       :range (into {} (map (fn [[name proof]] [name (:range proof)]) proofs))
       :work (work-of {:graph graph})
       :proofs proofs
       :key {:graph (world/address graph)
             :stage stage
             :uniformity (into {} (map (fn [[name proof]]
                                         [name (if (:uniform proof) :uniform :varying)])
                                       proofs))
             :constants (constants-of (:constants definition))}})))


;; =============================================================================
;; Admission
;; =============================================================================

(defn admit
  "Statically admit a model definition (v11:108-110): the typed graph with
   a record of what was proved, or the diagnostics that refused it.

     {:status :admitted :stage s :limits l :graph g
      :types {output type} :uniformity {output :uniform | :varying}
      :range {output [lo hi] | nil} :work n
      :key {:graph digest :stage s :uniformity {...} :constants {...}}}
     {:status :refused :diagnostic d :diagnostics [d ...]}

   definition is `{:dao.postgraphics.model/definition address :version 1
   :stage s :inputs [...] :outputs [...] :bodies {output expr} :fields
   [...] :textures [...] :constants [...] :functions {name {:params [k]
   :body expr}}`. opts name the stage being specialized for (`:stage`,
   default the definition's own) and tighten the limits (`:limits`).

   Proved from the graph alone, never waited for at run time:

   * shape. Every node is in the grammar, within the depth and node
     budgets. A node type that captures a function, allocates, writes or
     calls indirectly is refused by name (`:captured-function`,
     `:dynamic-allocation`, `:effect`, `:indirect-call`); anything else
     unknown is `:unknown-node`.
   * named calls resolve and inline acyclically; a cycle is `:recursion`.
   * every expression has one type (`:type-mismatch`, `:arity`,
     `:unbound-param`, `:unbound-field`, `:unbound-constant`,
     `:function-unresolved`).
   * a field read's index lies in `[0 length)` by interval arithmetic over
     literals, typed constants, declared input ranges and fold indices;
     anything else is `:unproven-index`.
   * a fold's count is a literal or a typed constant within the loop
     bound, and nested folds stay within the work bound (`:unproven-bound`,
     `:loop-bound`, `:work-exceeded`).
   * implicit derivatives (dpdx, dpdy, fwidth and sampling without an
     explicit level) run only in the fragment stage and only in uniform
     control (`:derivative-stage`, `:derivative-in-divergent`).

   A diagnostic's node path leads from `:bodies`, the output name and the
   slots into the expression; `:source` is the definition's address."
  ([definition]
   (admit definition {}))
  ([definition opts]
   (let [opts-map? (map? opts)
         raw-limits (when opts-map? (:limits opts))
         limits-ok? (and opts-map?
                         (or (not (contains? opts :limits))
                             (limits-valid? raw-limits)))
         definition-map? (map? definition)
         source (if definition-map?
                  (get definition definition-key ::definition)
                  ::definition)
         found (volatile! [])
         refuse! (fn [stage path requirement reason evidence]
                   (vswap! found conj (profile/diagnostic stage source path
                                                          requirement reason evidence)))
         rule (fn [stage path requirement reason evidence ok?]
                (when-not ok?
                  (refuse! stage path requirement reason {:value evidence})))]
     ;; Validate container shapes and policy limits structurally before
     ;; merging limits or touching definition fields (wgsl-0 review items 3, 15).
     (when-not limits-ok?
       (refuse! :structural [] :limits :limits-invalid
                {:value (if opts-map? raw-limits opts)}))
     (when-not definition-map?
       (refuse! :structural [] definition-key :definition-required definition))
     (if (seq @found)
       {:status :refused :stage (:stage (first @found))
        :diagnostic (first @found) :diagnostics @found}
       (let [limits (effective-limits raw-limits)
             inputs (:inputs definition)
             outputs (:outputs definition)
             bodies (:bodies definition)
             fields (get definition :fields [])
             textures (get definition :textures [])
             constants (get definition :constants [])
             functions (get definition :functions {})
             def-stage (:stage definition)
             has-target-stage? (contains? opts :stage)
             target-stage (:stage opts)
             stage (if has-target-stage? target-stage def-stage)
             ctx (proof-context stage limits refuse!)]
         (if (> (count definition) (+ (count definition-keys) 16))
           (refuse! :structural [] :definition :complexity-budget
                    {:count (count definition) :limit (inc (count definition-keys))})
           (doseq [key (keys definition)]
             (when-not (or (= key definition-key) (contains? definition-keys key))
               (refuse! :structural [key] key :definition-key-unknown key))))
         (doseq [key required-definition-keys]
           (rule :structural [key] key :field-required (get definition key)
                 (contains? definition key)))
         (rule :structural [definition-key] definition-key :address-required
               (get definition definition-key)
               (qualified-keyword? (get definition definition-key)))
         (rule :structural [:version] :version :version-unsupported (:version definition)
               (= version (:version definition)))
         ;; The definition's own stage must be a legal stage independently of
         ;; any caller option (wgsl-0 review item 4).
         (rule :structural [:stage] :stage :stage-required def-stage
               (contains? stages def-stage))
         ;; A trusted target stage may not contradict the definition's stage:
         ;; specialization for a different role is a refusal, not a substitution
         ;; (wgsl-0 review item 4).
         (when has-target-stage?
           (rule :structural [:stage] :stage :stage-mismatch
                 {:definition def-stage :target target-stage}
                 (and (contains? stages target-stage)
                      (= target-stage def-stage))))
         (doseq [[key entries valid? nonempty?]
                 [[:inputs inputs input-valid? false]
                  [:outputs outputs output-valid? true]
                  [:fields fields field-valid? false]
                  [:textures textures texture-valid? false]
                  [:constants constants constant-valid? false]]]
           (rule :structural [key] key :vector-required entries (vector? entries))
           (when (vector? entries)
             (if (> (count entries) max-descriptors)
               (refuse! :structural [key] key :complexity-budget
                        {:count (count entries) :limit max-descriptors})
               (do
                 (rule :structural [key] key :entries-required entries
                       (or (not nonempty?) (seq entries)))
                 (rule :structural [key] key :name-required entries (names-distinct? entries))
                 (doseq [[i entry] (map-indexed vector entries)]
                   (rule :structural [key i] key :entry-invalid entry (valid? entry)))))))
         (rule :structural [:bodies] :bodies :map-required bodies (map? bodies))
         (when (and (map? bodies) (> (count bodies) max-descriptors))
           (refuse! :structural [:bodies] :bodies :complexity-budget
                    {:count (count bodies) :limit max-descriptors}))
         (rule :structural [:functions] :functions :map-required functions (map? functions))
         (when (and (map? functions) (> (count functions) max-descriptors))
           (refuse! :structural [:functions] :functions :complexity-budget
                    {:count (count functions) :limit max-descriptors}))
         (when (and (map? bodies) (vector? outputs)
                    (<= (count bodies) max-descriptors)
                    (<= (count outputs) max-descriptors))
           (rule :structural [:bodies] :bodies :bodies-required bodies
                 (= (set (mapv :name outputs)) (set (keys bodies)))))
         (when (empty? @found)
           ;; The shape pass shares one decrementing node budget across all
           ;; outputs and function bodies; inference then runs under its own
           ;; fresh node budget covering outputs and inline expansions (wgsl-0
           ;; review item 5).
           (let [shape-budget (volatile! (:max-nodes limits))]
             (try
               (doseq [output outputs]
                 (when (empty? @found)
                   (check-shape (get bodies (:name output)) [:bodies (:name output)]
                                limits refuse! shape-budget)))
               ;; Skip the function pass once a structural failure is recorded.
               (when (empty? @found)
                 (check-functions functions limits refuse! shape-budget found))
               (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) e
                 (if (:dao.postgraphics.uast/overflow (ex-data e))
                   (if (= :depth (:requirement (ex-data e)))
                     (refuse! :structural [] :depth :depth-exceeded
                              {:depth (inc (:max-depth limits)) :limit (:max-depth limits)})
                     (refuse! :structural [] :nodes :complexity-budget
                              {:nodes (inc (:max-nodes limits)) :limit (:max-nodes limits)}))
                   (refuse! :structural [] :definition :malformed
                            {:error #?(:jolt (str e)
                                       :cljd (str e)
                                       :clj (.getMessage ^Throwable e)
                                       :default (str e))}))))))
         (when (empty? @found)
           (try
             (let [env (proof-env definition)]
               (doseq [output outputs]
                 (let [proof (infer ctx (get bodies (:name output))
                                    [:bodies (:name output)] env false)]
                   (rule :semantic [:bodies (:name output)] (:name output) :type-mismatch
                         (if proof
                           {:declared (:type output) :proved (:type proof)}
                           {:declared (:type output)})
                         (boolean (and proof (= (:type output) (:type proof))))))))
             (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) e
               (if (:dao.postgraphics.uast/overflow (ex-data e))
                 (refuse! :structural [] :nodes :complexity-budget
                          {:nodes (inc (:max-nodes limits)) :limit (:max-nodes limits)})
                 (refuse! :structural [] :definition :malformed
                          {:error #?(:jolt (str e)
                                     :cljd (str e)
                                     :clj (.getMessage ^Throwable e)
                                     :default (str e))})))))
         (when (empty? @found)
           (let [work (work-of {:graph definition})]
             (when (> work (:max-work limits))
               (refuse! :semantic [] :work :work-exceeded
                        {:work work :limit (:max-work limits)}))))
         (if (seq @found)
           {:status :refused :stage (:stage (first @found))
            :diagnostic (first @found) :diagnostics @found}
           (or (admitted definition stage limits ctx)
               {:status :refused :diagnostic (first @found) :diagnostics @found})))))))


(def ^:private specialization-target-option-keys
  [:output-transfer :alpha-mode :binding-realization :workgroup-size
   :input-realizations :count-param :output-length :index-param])


(defn- normalize-input-realizations
  "Drop default `:linear` entries from `:input-realizations` so omitted,
   empty `{}`, and explicit `{k :linear}` all canonicalize to the same
   specialization key (P0-02)."
  [ir]
  (when (map? ir)
    (let [non-linear (into {} (remove (fn [[_ v]] (= :linear v))) ir)]
      (when (seq non-linear)
        non-linear))))


(defn specialization-key
  "What one specialization depends on (v11:110, wgsl §6.1, P0-02), hashed: the
   graph and manifest digests, the stage and entry, the typed attribute
   signature, the precision, the uniformity variant, the feature set, the
   typed constants, and every effective code-generating target option present
   in the basis (`:output-transfer`, `:alpha-mode`, `:binding-realization`,
   `:workgroup-size`, `:input-realizations`, `:count-param`, `:output-length`,
   `:index-param`). basis is `{:manifest digest :entry k
   :attribute-signature [[name type uniform?] ...] :precision p :features
   #{kw} ...}`. Answers `{:digest lowercase-hex :address a :basis b}`; two
   calls with equal answers name one specialization. Target options are
   folded only when non-nil (and `:input-realizations` drops default `:linear`
   entries), so a basis without them keeps the historical key shape."
  [admitted basis]
  (let [raw-opts (select-keys basis specialization-target-option-keys)
        target-options (reduce-kv
                         (fn [m k v]
                           (cond
                             (nil? v) m
                             (= k :input-realizations)
                             (if-let [norm-ir (normalize-input-realizations v)]
                               (assoc m k norm-ir)
                               m)
                             :else (assoc m k v)))
                         {}
                         raw-opts)
        admitted-key (select-keys (get admitted :key)
                                  [:graph :stage :uniformity :constants])
        full (-> admitted-key
                 (assoc :manifest (:manifest basis)
                        :entry (:entry basis)
                        :attribute-signature (:attribute-signature basis)
                        :precision (:precision basis)
                        :features (set (:features basis)))
                 (cond-> (seq target-options) (merge target-options))
                 (dissoc :constants)
                 (assoc :typed-constants (:constants admitted-key))
                 world/normalize)]
    {:digest (world/digest full)
     :address (world/address full)
     :basis full}))


;; =============================================================================
;; Two-stage derivation provenance (wgsl §5.2)
;; =============================================================================

(def derivation-version
  "The only derivation record schema version."
  1)


(def derivation-keys
  "The namespaced keys of the two-stage derivation records."
  {:version :dao.postgraphics.derivation/version
   :kind :dao.postgraphics.derivation/kind
   :source-ast :dao.postgraphics.derivation/source-ast
   :frontend :dao.postgraphics.derivation/frontend
   :restricted :dao.postgraphics.derivation/restricted
   :policy :dao.postgraphics.derivation/policy
   :parent :dao.postgraphics.derivation/parent
   :backend :dao.postgraphics.derivation/backend
   :lowering :dao.postgraphics.derivation/lowering
   :specialization :dao.postgraphics.derivation/specialization
   :wgsl-hash :dao.postgraphics.derivation/wgsl-hash})


(defn source-admission-record
  "The source-to-restricted provenance record (§5.2 stage 1): the original
   Universal AST (or canonical direct EDN) address, the frontend that
   produced it, the normalized restricted graph address and the local
   admission policy digest. Pure data; no upward dependency."
  [{:keys [source-ast frontend restricted policy]}]
  {(derivation-keys :version) derivation-version
   (derivation-keys :kind) :source-admission
   (derivation-keys :source-ast) source-ast
   (derivation-keys :frontend) frontend
   (derivation-keys :restricted) restricted
   (derivation-keys :policy) policy})


(defn target-lowering-record
  "The target derivation record (§5.2 stage 2): the parent source-admission
   address, the backend, the approved lowering manifest digest and the
   canonical specialization address. `:wgsl-hash` is present iff the
   backend is `:wgpu`; a `:software` realization omits it rather than
   fabricating one."
  [{:keys [parent backend lowering specialization wgsl-hash]}]
  (cond-> {(derivation-keys :version) derivation-version
           (derivation-keys :kind) :target-lowering
           (derivation-keys :parent) parent
           (derivation-keys :backend) backend
           (derivation-keys :lowering) lowering
           (derivation-keys :specialization) specialization}
    (= :wgpu backend) (assoc (derivation-keys :wgsl-hash) wgsl-hash)))


(def ^:private lower-hex-chars
  #{"0" "1" "2" "3" "4" "5" "6" "7" "8" "9" "a" "b" "c" "d" "e" "f"})


(defn- hex64?
  "A 64-character lowercase hexadecimal SHA-256 digest, portable across
   CLJ, CLJS, CLJD and Jolt without regex-engine assumptions (wgsl-0
   review item 18)."
  [x]
  (and (string? x)
       (= 64 (count x))
       (every? #(contains? lower-hex-chars (subs x % (inc %))) (range 64))))


(defn- frontend-descriptor?
  "A frontend descriptor `{:id kw}` or `{:id kw :revision str}` (§5.2)."
  [f]
  (and (closed? f #{:id :revision})
       (keyword? (:id f))
       (or (not (contains? f :revision))
           (and (string? (:revision f)) (pos? (count (:revision f)))))))


(defn- hash-digest-keyword?
  "A canonical policy or lowering manifest digest identity (§5.2, R2-03):
   either a canonical BLAKE3 content address (`:segment/blake3-<64-hex>`)
   or a `:hash/blake3-<64-hex>` / `:hash/sha256-<64-hex>` digest keyword.
   Symbolic placeholders, wrong namespaces, and malformed hex payloads
   are rejected."
  [x]
  (or (world/content-address? x)
      (and (qualified-keyword? x)
           (= "hash" (namespace x))
           (let [n (name x)]
             (and (= 71 (count n))
                  (let [prefix (subs n 0 7)]
                    (or (= "blake3-" prefix)
                        (= "sha256-" prefix)))
                  (hex64? (subs n 7)))))))


(defn derivation-record?
  "True for a well-formed two-stage derivation record (§5.2): version 1,
   a closed per-kind key set, canonical content addresses for segment
   identities, canonical digest keywords for policy/lowering manifests,
   and a 64-hex `:wgsl-hash` iff the backend is `:wgpu` (wgsl-0 review
   item 18, R2-03)."
  [record]
  (let [{:keys [version kind source-ast frontend restricted policy parent
                backend lowering specialization wgsl-hash]} derivation-keys
        source-keys #{version kind source-ast frontend restricted policy}
        target-keys #{version kind parent backend lowering specialization wgsl-hash}
        has-keys? (fn [ks] (every? #(contains? record %) ks))]
    (and (map? record)
         (= derivation-version (get record version))
         (cond
           (= :source-admission (get record kind))
           (and (closed? record source-keys)
                (has-keys? [version kind source-ast frontend restricted policy])
                (world/content-address? (get record source-ast))
                (frontend-descriptor? (get record frontend))
                (world/content-address? (get record restricted))
                (hash-digest-keyword? (get record policy)))

           (= :target-lowering (get record kind))
           (and (closed? record target-keys)
                (has-keys? [version kind parent backend lowering specialization])
                (contains? #{:wgpu :software} (get record backend))
                (world/content-address? (get record parent))
                (hash-digest-keyword? (get record lowering))
                (world/content-address? (get record specialization))
                (if (= :wgpu (get record backend))
                  (hex64? (get record wgsl-hash))
                  (not (contains? record wgsl-hash))))

           :else false))))


;; =============================================================================
;; The CPU reference (v11:110)
;; =============================================================================

(defn- refuse!
  [reason path detail]
  (throw (ex-info (str "dao.postgraphics.uast refused: " (name reason))
                  (cond-> {:dao.postgraphics/refusal reason :path path}
                    detail (assoc :detail detail)))))


#?(:jolt
   (def ^:private scheme-floor
     (scheme/eval-string "(lambda (x) (inexact (floor (inexact x))))")))


#?(:jolt
   (def ^:private scheme-ceil
     (scheme/eval-string "(lambda (x) (inexact (ceiling (inexact x))))")))


#?(:jolt
   (def ^:private scheme-abs
     (scheme/eval-string "(lambda (x) (abs (inexact x)))")))


#?(:jolt
   (def ^:private scheme-sqrt
     (scheme/eval-string "(lambda (x) (sqrt (inexact x)))")))


#?(:jolt
   (def ^:private scheme-pow
     (scheme/eval-string "(lambda (x y) (expt (inexact x) (inexact y)))")))


#?(:jolt
   (def ^:private scheme-exp
     (scheme/eval-string "(lambda (x) (exp (inexact x)))")))


#?(:jolt
   (def ^:private scheme-log
     (scheme/eval-string "(lambda (x) (log (inexact x)))")))


#?(:jolt
   (def ^:private scheme-sin
     (scheme/eval-string "(lambda (x) (sin (inexact x)))")))


#?(:jolt
   (def ^:private scheme-cos
     (scheme/eval-string "(lambda (x) (cos (inexact x)))")))


(defn- mceil
  [x]
  #?(:jolt (scheme-ceil x)
     :cljd (.ceilToDouble (double x))
     :clj (Math/ceil (double x))
     :cljs (js/Math.ceil x)))


(defn- mabs-d
  [x]
  #?(:jolt (scheme-abs x)
     :default (m/mabs x)))


(defn- msqrt-d
  [x]
  #?(:jolt (scheme-sqrt x)
     :default (m/msqrt x)))


(defn- mpow-d
  [x e]
  #?(:jolt (scheme-pow x e)
     :default (m/mpow x e)))


(defn- mexp-d
  [x]
  #?(:jolt (scheme-exp x)
     :default (m/mexp x)))


(defn- mlog-d
  [x]
  #?(:jolt (scheme-log x)
     :default (m/mlog x)))


(defn- msin-d
  [x]
  #?(:jolt (scheme-sin x)
     :default (m/msin x)))


(defn- mcos-d
  [x]
  #?(:jolt (scheme-cos x)
     :default (m/mcos x)))


(defn- md
  "A host double: an integral input stays a float-kind value on every
   host, so an evaluated floor is 3.0 and not the integer 3."
  [x]
  #?(:jolt (* 1.0 x)
     :cljd (double x)
     :clj (double x)
     :default (* 1.0 x)))


(defn- floor-d
  "IEEE-754 floating-point floor preserving signed zero and large double
   values without converting through a 64-bit integer (wgsl-0 review
   items 10, 17)."
  [x]
  #?(:jolt (scheme-floor x)
     :cljd (.floorToDouble (double x))
     :clj (Math/floor (double x))
     :cljs (js/Math.floor x)))


(defn- trunc
  "Truncation toward zero to an exact integer."
  [x]
  (integer/trunc-native x))


(defn- round-ties-even
  "IEEE 754 round-to-nearest, ties to even, matching WGSL `round(x)`
   (§6.5): 0.5 -> 0.0, 1.5 -> 2.0, 2.5 -> 2.0, -0.5 -> -0.0, -1.5 -> -2.0.
   A negative input rounding to zero keeps the sign of zero (wgsl-0 review
   item 17). Note on literals (R2-04): `world/normalize` canonicalizes
   integral float literals (including `-0.0`) to canonical `0` (`+0.0`)
   for content-addressed graph identity; runtime `-0.0` parameters and
   computed negative fractions preserve `-0.0`."
  [x]
  (let [xd (md x)
        below (floor-d xd)
        frac (- xd below)
        r (cond
            (> frac 0.5) (+ below 1.0)
            (< frac 0.5) below
            (even? (integer/trunc-native below)) below
            :else (+ below 1.0))
        negative? (or (neg? xd) (and (zero? xd) (neg? (/ 1.0 xd))))]
    (if (and (zero? r) negative?)
      (float/signed true 0.0)
      (md r))))


(def ^:private log-two (mlog-d 2.0))


(defn- lift
  "f over scalars, or elementwise over vectors: a scalar operand is the
   same for every lane, vectors share one length."
  [f & xs]
  (if (some vector? xs)
    (let [width (count (first (filter vector? xs)))]
      (mapv (fn [i] (apply f (map #(if (vector? %) (nth % i) %) xs)))
            (range width)))
    (apply f xs)))


(defn- floats
  "Every scalar of x as a host double."
  [x]
  (if (vector? x) (mapv md x) (md x)))


#?(:jolt
   (def ^:private scheme-div-ieee
     (scheme/eval-string "(lambda (x y) (fl/ (inexact x) (inexact y)))")))


(defn- div-ieee
  "IEEE division of two host doubles: x/0 is an infinity and 0/0 a NaN,
   never a host exception (the reference lets a nonfinite output be
   refused at the output, where it is reported)."
  [x y]
  #?(:jolt (scheme-div-ieee x y)
     :cljd (/ (double x) (double y))
     :clj (let [xd (double x)
                yd (double y)]
            (/ xd yd))
     :default (/ x y)))


(defn- matrix-width
  [m]
  (integer/trunc-native (msqrt-d (count m))))


(defn- mat-vec
  "Column-major matrix m times vector v."
  [m v]
  (let [n (count v)]
    (mapv (fn [row]
            (reduce + (map (fn [i] (* (nth m (+ row (* i n))) (nth v i))) (range n))))
          (range n))))


(defn- mat-mat
  "Column-major matrix a times matrix b."
  [a b]
  (let [n (matrix-width a)]
    (into []
          (mapcat (fn [column]
                    (mat-vec a (mapv (fn [row] (nth b (+ row (* column n)))) (range n)))))
          (range n))))


(declare eval-node)


(defn- eval-arg
  [node key values env]
  (eval-node (get node key) values env))


(defn- eval-args
  [node key values env]
  (mapv (fn [argument] (eval-node argument values env)) (get node key)))


(defn- wrap-i32
  "Signed 32-bit modular wrap of an exact integer (WGSL i32, §6.5)."
  [n]
  (let [m (mod n 4294967296)]
    (if (>= m 2147483648) (- m 4294967296) m)))


(defn- wrap-u32
  "Unsigned 32-bit modular wrap of an exact integer (WGSL u32, §6.5)."
  [n]
  (mod n 4294967296))


(defn- int-lift
  "Lift an exact-integer op over scalar or vector args, wrapping each lane
   to the declared 32-bit type."
  [f wrap args]
  (apply lift (fn [& xs] (wrap (apply f xs))) args))


(defn- int-div
  "Integer division truncated toward zero, matching WGSL (§6.5). A zero
   divisor and signed INT_MIN / -1 are refused cleanly rather than
   trapping or answering an indeterminate value."
  [x y path]
  (cond
    (zero? y)
    (refuse! :division-by-zero path {:divisor y})

    (and (= x -2147483648) (= y -1))
    (refuse! :integer-overflow path {:dividend x :divisor y})

    :else
    (quot x y)))


(defn- floor-mod
  "Floor modulo: the remainder carries the divisor's sign, consistent
   with float `mod` (§6.5). A negative divisor has no proved range."
  [x y]
  (let [r (rem x y)]
    (if (and (not (zero? r)) (not= (neg? r) (neg? y)))
      (+ r y)
      r)))


(defn- cast-i32
  "Float -> i32: round to IEEE-754 binary32 at the discrete cast boundary
   so CPU evaluation agrees with binary32 admission proofs and WGSL
   (R2-02), clamp to the representable bounds, then truncate (§6.5). An
   integer operand is wrapped to i32. float? comes from the operand's
   declared type, because canonicalization turns an integral f32 literal
   into an exact integer and the runtime value alone cannot tell them apart."
  [x float?]
  (if float?
    (let [q (f32-round x)]
      (cond
        (not= q q) 0
        (> q 2147483647.0) 2147483647
        (< q -2147483648.0) -2147483648
        :else (trunc q)))
    (wrap-i32 x)))


(defn- cast-u32
  "Float -> u32: round to IEEE-754 binary32 at the discrete cast boundary
   so CPU evaluation agrees with binary32 admission proofs and WGSL
   (R2-02), clamp to the representable bounds, then truncate (§6.5). An
   integer operand is wrapped to u32."
  [x float?]
  (if float?
    (let [q (f32-round x)]
      (cond
        (not= q q) 0
        (> q 4294967295.0) 4294967295
        (< q 0.0) 0
        :else (trunc q)))
    (wrap-u32 x)))


(defn- mul32
  "Exact low-32-bit product of two integers, portable to binary64 hosts:
   each operand is split into 16-bit limbs so no intermediate product
   exceeds 2^33 and CLJS never loses the low bits (wgsl-0 review item 7).
   The result lies in [0, 2^32); the caller wraps it to i32/u32."
  [x y]
  (let [x (mod x 4294967296)
        y (mod y 4294967296)
        xl (mod x 65536)
        xh (quot x 65536)
        yl (mod y 65536)
        yh (quot y 65536)]
    (mod (+ (* xl yl)
            (* 65536 (mod (+ (* xl yh) (* xh yl)) 65536)))
         4294967296)))


(defn- float-mod
  "Floating floor modulo `x - y*floor(x/y)` with an explicit zero-divisor
   refusal, so no host `mod`/`rem` ArithmeticException can escape (wgsl-0
   review item 9)."
  [x y path]
  (let [xd (double x)
        yd (double y)]
    (if (zero? yd)
      (refuse! :division-by-zero path {:divisor yd})
      (md (- xd (* yd (floor-d (/ xd yd))))))))


(defn- apply-primitive
  [op args path type arg-types]
  (let [[a b _c] args
        ;; Numeric float conversion is deferred for the boolean logical
        ;; operators, whose operands are not numbers (wgsl-0 review item 11).
        [af bf cf] (if (contains? #{:not :and :or} op)
                     [nil nil nil]
                     (map floats args))
        int-component (cond
                        (contains? integer-types type) type
                        (and (vector? type) (= :vec (first type))
                             (contains? integer-types (nth type 1))) (nth type 1)
                        :else nil)
        int? (some? int-component)
        wrap (if (= :i32 int-component) wrap-i32 wrap-u32)
        f32-operand? (fn [t]
                       (or (= :f32 t)
                           (and (vector? t) (= :vec (first t))
                                (= :f32 (nth t 1)))))
        float-args? (every? f32-operand? arg-types)]
    (case op
      :add (if int? (int-lift + wrap args) (lift + af bf))
      :sub (if int? (int-lift - wrap args) (lift - af bf))
      :mul (if int? (int-lift mul32 wrap args) (lift * af bf))
      :div (if int?
             (int-lift (fn [x y] (int-div x y path)) wrap args)
             (lift div-ieee af bf))
      :min (if int? (int-lift min wrap args) (lift min af bf))
      :max (if int? (int-lift max wrap args) (lift max af bf))
      :mod (if int?
             (int-lift (fn [x y]
                         (if (zero? y)
                           (refuse! :division-by-zero path {:divisor y})
                           (floor-mod x y)))
                       wrap args)
             (lift (fn [x y] (float-mod x y path)) a b))
      :neg (if int? (int-lift - wrap args) (lift - af))
      :abs (if int?
             (int-lift (fn [x] (if (neg? x) (- x) x)) wrap args)
             (lift mabs-d af))
      :clamp (if int?
               (int-lift (fn [x lo hi] (min (max x lo) hi)) wrap args)
               (lift (fn [x lo hi] (min (max x lo) hi)) af bf cf))
      :mix (lift (fn [x y t] (+ (* x (- 1.0 t)) (* y t))) af bf cf)
      :step (lift (fn [edge x] (if (< x edge) 0.0 1.0)) af bf)
      :dot (reduce + (map * af bf))
      :cross [(- (* (nth af 1) (nth bf 2)) (* (nth af 2) (nth bf 1)))
              (- (* (nth af 2) (nth bf 0)) (* (nth af 0) (nth bf 2)))
              (- (* (nth af 0) (nth bf 1)) (* (nth af 1) (nth bf 0)))]
      :normalize (let [length (msqrt-d (reduce + (map * af af)))]
                   (if (zero? length) af (mapv #(/ % length) af)))
      :length (msqrt-d (reduce + (map * af af)))
      :pow (lift mpow-d af bf)
      :sqrt (lift msqrt-d af)
      :rsqrt (lift #(/ 1.0 (msqrt-d %)) af)
      :exp (lift mexp-d af)
      :exp2 (lift #(mpow-d 2.0 %) af)
      :log (lift mlog-d af)
      :log2 (lift #(/ (mlog-d %) log-two) af)
      :sin (lift msin-d af)
      :cos (lift mcos-d af)
      :floor (lift floor-d af)
      :ceil (lift mceil af)
      :fract (lift #(- (md %) (floor-d %)) af)
      :round (lift round-ties-even af)
      :mat-vec (mat-vec af bf)
      :mat-mat (mat-mat af bf)
      :less (lift < af bf)
      :less-equal (lift <= af bf)
      :greater (lift > af bf)
      :greater-equal (lift >= af bf)
      :equal (lift = af bf)
      :not-equal (lift not= af bf)
      :not (not a)
      :and (and a b)
      :or (or a b)
      :f32 af
      :i32 (lift #(cast-i32 % float-args?) a)
      :u32 (lift #(cast-u32 % float-args?) a)
      :dpdx (refuse! :derivative-unevaluable path {:op op})
      :dpdy (refuse! :derivative-unevaluable path {:op op})
      :fwidth (refuse! :derivative-unevaluable path {:op op})
      (refuse! :unknown-op path {:op op}))))


(defn- expr-type
  "The static type of an expression under the evaluator's type
   environment, so the CPU reference picks integer vs float semantics
   (§6.5). Mirrors admission's typing without re-proving bounds."
  [node env]
  (case (:type node)
    :literal (:value-type node)
    :constant (get-in env [:constants (:name node) :type])
    :param (get-in env [:param-types (:name node)])
    :read (get-in env [:field-types (:field node)])
    :component (nth (expr-type (:of node) env) 1)
    :combine [:vec (expr-type (first (:of node)) env) (count (:of node))]
    :call (primitive-type (:op node) (mapv #(expr-type % env) (:args node)))
    :if (expr-type (:then node) env)
    :sample [:vec :f32 4]
    :invoke (let [function (get-in env [:functions (:name node)])]
              (expr-type (:body function)
                         (assoc env :param-types
                                (zipmap (:params function)
                                        (mapv #(expr-type % env) (:args node))))))
    :fold (expr-type (:init node) env)
    :fold/acc (get-in env [:binding :acc-type])
    :fold/element (get-in env [:binding :field-type])
    :fold/index :i32
    nil))


(defn- eval-node
  [node values env]
  (case (:type node)
    :constant (get-in env [:constants (:name node) :value])
    :param (if-some [value (get-in values [:params (:name node)])]
             value
             (refuse! :input-missing [:params (:name node)] nil))
    :literal (:value node)
    :read (let [field (get-in values [:fields (:field node)])
                index (eval-arg node :index values env)]
            (cond
              (nil? field)
              (refuse! :input-missing [:fields (:field node)] nil)

              (not (and (integer? index) (<= 0 index) (< index (count field))))
              (refuse! :index-out-of-range [:fields (:field node)] {:index index})

              :else
              (nth field index)))
    :component (nth (eval-arg node :of values env) (:index node))
    ;; An integer combination keeps its exact integer lanes; only a float
    ;; combination is coerced to host doubles (wgsl-0 review item 13).
    :combine (let [parts (eval-args node :of values env)
                   component (expr-type (first (:of node)) env)]
               (if (contains? integer-types component)
                 (vec parts)
                 (mapv md parts)))
    :call (apply-primitive (:op node) (eval-args node :args values env)
                           [:call (:op node)] (expr-type node env)
                           (mapv #(expr-type % env) (:args node)))
    :if (if (eval-arg node :test values env)
          (eval-arg node :then values env)
          (eval-arg node :else values env))
    :sample (if-some [sample (get-in values [:samples (:texture node)])]
              (let [at (eval-arg node :at values env)]
                (sample (nth at 0) (nth at 1)
                        (when (contains? node :lod)
                          (eval-arg node :lod values env))))
              (refuse! :sample-required [:samples (:texture node)] nil))
    :invoke (let [function (get-in env [:functions (:name node)])
                  arguments (eval-args node :args values env)
                  arg-types (mapv #(expr-type % env) (:args node))]
              ;; Bind parameter values AND their types, so the invoked body
              ;; picks integer vs float semantics correctly (wgsl-0 review
              ;; item 8).
              (eval-node (:body function)
                         (assoc values :params (zipmap (:params function) arguments))
                         (assoc env :param-types (zipmap (:params function) arg-types))))
    :fold/acc (get-in env [:binding :acc])
    :fold/element (let [binding (:binding env)
                        field (get-in values [:fields (:field binding)])]
                    (cond
                      (nil? field)
                      (refuse! :input-missing [:fields (:field binding)] nil)

                      (not (and (vector? field) (< (:index binding) (count field))))
                      (refuse! :index-out-of-range [:fields (:field binding)]
                               {:index (:index binding) :length (count field)})

                      :else
                      (nth field (:index binding))))
    :fold/index (get-in env [:binding :index])
    :fold (let [count (eval-arg node :count values env)
                over (:over node)
                acc-type (expr-type (:init node) env)
                field-type (get-in env [:field-types over])]
            (if-not (and (number? count) (<= 0 count))
              (refuse! :fold-count [:fold over] {:count count})
              (loop [index 0
                     accumulator (eval-arg node :init values env)]
                (if (< index count)
                  (recur (inc index)
                         (eval-node (:body node) values
                                    (assoc env :binding {:field over
                                                         :index index
                                                         :acc accumulator
                                                         :acc-type acc-type
                                                         :field-type field-type})))
                  accumulator))))
    (refuse! :unknown-node [(:type node)] nil)))


(defn- finite-value?
  "A finite number, a boolean, or a vector of such leaves. Booleans and
   bool vectors are legal outputs (§6.5) and never `:nonfinite-output`."
  [x]
  (if (vector? x)
    (every? finite-value? x)
    (or (boolean? x)
        (and (number? x) (float/finite? (double x))))))


(defn- check-output
  "The evaluated output of one declared output: finite, and within its
   declared numeric range (a boolean output carries no numeric range)."
  [output value path]
  (when-not (finite-value? value)
    (refuse! :nonfinite-output path {:value value}))
  (when-some [[lo hi] (:range output)]
    (let [leaves (if (vector? value) value [value])]
      (when-not (every? #(or (boolean? %) (<= lo % hi)) leaves)
        (refuse! :output-out-of-bounds path {:value value :range [lo hi]}))))
  value)


(defn- runtime-value-fits-type?
  "Validate a runtime value against its declared type, including fixed
   arrays `[:array t n]`."
  [type value]
  (if (and (vector? type) (= 3 (count type)) (= :array (first type)))
    (and (vector? value)
         (= (nth type 2) (count value))
         (every? #(runtime-value-fits-type? (nth type 1) %) value))
    (value-fits-type? type value)))


(defn- value-leaves-in-range?
  [lo hi value]
  (if (vector? value)
    (every? #(value-leaves-in-range? lo hi %) value)
    (and (number? value) (<= lo value hi))))


(defn- check-param-value
  "Validate a supplied runtime parameter against its declared type and
   declared range before evaluation, so an out-of-contract value cannot
   invalidate an admitted index or nonnegative-base proof (wgsl-0 review
   item 19)."
  [input value]
  (let [path [:params (:name input)]
        type (:type input)]
    (when-not (runtime-value-fits-type? type value)
      (refuse! :param-type-mismatch path {:name (:name input) :type type :value value}))
    (when-some [[lo hi] (:range input)]
      (when-not (value-leaves-in-range? lo hi value)
        (refuse! :param-out-of-range path {:name (:name input) :value value
                                           :range [lo hi]})))
    value))


(defn evaluate
  "The CPU reference (v11:110): `{:outputs {name value}}` for an admitted
   definition under values `{:params {name value} :fields {name [value
   ...]} :samples {texture (fn [x y lod] [r g b a])}}`.

   Arithmetic is the host's binary64 in a fixed order; an f32-typed value
   is computed in double precision here, and the declared visual tolerance
   (at most two f32 ULP per component) is what a generated shader is
   verified against this reference within. Discrete float-to-integer casts
   (`:i32`, `:u32`) round float operands to binary32 before clamping and
   truncation so discrete index evaluation agrees with binary32 admission
   proofs (R2-02). Because `world/normalize` canonicalizes integral float
   literals (including `-0.0`) to `0` (`+0.0`) for content-addressed graph
   identity, literal `-0.0` evaluates as `+0.0`, while runtime `-0.0`
   parameters and computed negative fractions (`round(-0.5)`, `round(-0.2)`)
   preserve negative zero (R2-04). A fold evaluates its proved count of
   iterations. Supplied parameter values are validated against their
   declared types and ranges before evaluation.

   Mandatory backend contract: any GPU or software binding-preparation
   boundary that packs runtime parameters for an admitted graph MUST
   enforce the same declared parameter type and `:range` contracts before
   dispatch so static index, loop, and domain proofs remain sound.

   Refused, with `:dao.postgraphics/refusal`: `:input-missing` (a
   parameter, a field or a sampler not supplied), `:param-type-mismatch`,
   `:param-out-of-range` (a supplied parameter violates its declared
   contract), `:index-out-of-range` (a supplied field shorter than its
   declared length), `:derivative-unevaluable` (an implicit derivative has
   no CPU meaning; the caller supplies a derivative-free definition for the
   oracle), `:nonfinite-output`, `:output-out-of-bounds`."
  [admitted values]
  (let [graph (:graph admitted)
        env {:constants (constants-of (:constants graph))
             :functions (:functions graph)
             :param-types (into {} (map (fn [input] [(:name input) (:type input)])
                                        (:inputs graph)))
             :field-types (into {} (map (fn [field] [(:name field) (:type field)])
                                        (:fields graph)))}]
    (doseq [input (:inputs graph)]
      (when-some [value (get-in values [:params (:name input)])]
        (check-param-value input value)))
    {:outputs
     (into {}
           (map (fn [output]
                  (let [name (:name output)]
                    [name (check-output output
                                        (eval-node (get-in graph [:bodies name]) values env)
                                        [:bodies name])])))
           (:outputs graph))}))
