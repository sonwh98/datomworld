(ns dao.postgraphics.uast
  "The restricted first-order typed UAST and its static admission
   (docs/design/dao.postgraphics.v11.md §2.1.2, :108-110).

   Layer 1 references model definitions by address. A definition is plain
   data: a typed, acyclic graph of pure functions with named inputs, output
   units, color domains and evaluation bounds. This namespace decides what
   such a graph may contain so that a target (WGSL through
   `yang.postgraphics.wgpu-terminal`, or the CPU evaluator that oracles it) can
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
            [dao.postgraphics.math :as m]
            [dao.postgraphics.profile :as profile]
            [dao.postgraphics.world :as world]))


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
  "A vector type `[:vec t n]` over a numeric scalar, n from 2 to 4."
  [x]
  (and (vector? x) (= 3 (count x)) (= :vec (first x))
       (numeric-type? (nth x 1))
       (contains? #{2 3 4} (nth x 2))))


(defn matrix-type?
  "A square matrix type `[:mat :f32 n]`, n from 2 to 4."
  [x]
  (and (vector? x) (= 3 (count x)) (= :mat (first x))
       (= :f32 (nth x 1))
       (contains? #{2 3 4} (nth x 2))))


(defn value-type?
  "A scalar, a vector, a matrix or a fixed-size array `[:array t n]`."
  [x]
  (or (scalar-type? x) (vector-type? x) (matrix-type? x)
      (and (vector? x) (= 3 (count x)) (= :array (first x))
           (value-type? (nth x 1))
           (integer/exact-integer? (nth x 2))
           (<= 1 (nth x 2) max-array-length))))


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


(defn- value-fits-type?
  "A literal or constant value of exactly the declared type: a finite
   scalar in range, a boolean, or a vector of the declared arity."
  [type value]
  (cond
    (= :f32 type) (finite-scalar? value)
    (= :i32 type) (integral-bounded? value -2147483648 2147483647)
    (= :u32 type) (integral-bounded? value 0 4294967295)
    (= :bool type) (boolean? value)
    (vector-type? type)
    (and (vector? value) (= (nth type 2) (count value))
         (every? finite-scalar? value))
    (matrix-type? type)
    (and (vector? value) (= (* (nth type 2) (nth type 2)) (count value))
         (every? finite-scalar? value))
    :else false))


(defn constant-valid?
  "A typed constant: `{:name k :type t :value v}` with a value of the
   declared scalar or vector type."
  [c]
  (and (map? c) (qualified-keyword? (:name c))
       (or (scalar-type? (:type c)) (vector-type? (:type c)))
       (contains? c :value)
       (value-fits-type? (:type c) (:value c))))


(defn field-valid?
  "A declared bounded field: `{:name k :type t :length n}` with a positive
   length no larger than `max-field-length`."
  [f]
  (and (map? f) (qualified-keyword? (:name f)) (value-type? (:type f))
       (integral-bounded? (:length f) 1 max-field-length)))


(defn texture-valid?
  "A declared texture: `{:name k :kind :texture-2d :format f
   :components [:vec :f32 4]}`."
  [t]
  (and (map? t) (qualified-keyword? (:name t))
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
  "The primitives over one shared numeric type: op to its rule."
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
   :mix (same 3)
   :step (same 2)
   :dot (same 2 :scalar)
   :normalize (same 1)
   :length (same 1 :scalar)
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
        (fn [t] (or (numeric-type? t) (vector-type? t)))]
    (cond
      (not (primitive? op))
      :unknown-op

      (contains? cast-ops op)
      (if (and (= 1 (count argument-types)) (numeric-type? (first argument-types)))
        op
        :type)

      (= :mat-vec op)
      (if (and (= 2 (count argument-types))
               (matrix-type? (first argument-types))
               (vector-type? (second argument-types))
               (= :f32 (nth (second argument-types) 1))
               (= (nth (first argument-types) 2) (nth (second argument-types) 2)))
        [:vec :f32 (nth (first argument-types) 2)]
        :type)

      (= :mat-mat op)
      (if (and (= 2 (count argument-types))
               (matrix-type? (first argument-types))
               (type= (first argument-types) (second argument-types)))
        (first argument-types)
        :type)

      (contains? #{:mix :clamp} op)
      (let [[x y scale] argument-types
            component (component-type x)
            fits (fn [argument] (or (type= argument x) (= component argument)))]
        (if (and x (one-numeric-vector x) (fits y) (fits scale))
          x
          :type))

      (= :step op)
      (let [[edge x] argument-types]
        (if (and x (one-numeric-vector x)
                 (or (type= edge x) (= (component-type x) edge)))
          x
          :type))

      (contains? fixed-ops op)
      (let [[wanted result] (get fixed-ops op)]
        (if (and (= (count wanted) (count argument-types))
                 (every? true? (map accepts? wanted argument-types)))
          result
          :type))

      :else
      (let [{:keys [same result]} (get family-ops op)
            first-type (first argument-types)]
        (if-not (= same (count argument-types))
          :arity
          (if (and first-type (one-numeric-vector first-type)
                   (every? #(type= first-type %) argument-types))
            (case result
              :scalar (component-type first-type)
              :bool :bool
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


(defn- slot
  "The child in the single-expression slot key, when it is a node."
  [node key]
  (when (map? (get node key))
    [[key (get node key)]]))


(defn- ordered-slot
  "The children of the ordered slot key, as `[key index]` paths."
  [node key]
  (into []
        (keep-indexed (fn [i value] (when (map? value) [[key i] value])))
        (if (vector? (get node key)) (get node key) [])))


(defn- expression-children
  "The child nodes of node, each with its key path. Total over malformed
   nodes: an unknown type or a malformed slot contributes nothing."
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


(declare walk)


(defn- walk
  "Pre-order walk of the expression tree at node: (visit node path depth)
   for every node, children after their parent."
  [node path depth visit]
  (visit node path depth)
  (doseq [[key child] (expression-children node)]
    (walk child (conj path key) (inc depth) visit)))


(defn tree-depth
  "The depth of an expression tree (a single node is 1), counted only as
   far as bound: an answer above the bound means the tree is deeper."
  [node bound]
  (if (pos? bound)
    (inc (reduce max 0 (map (fn [[_ child]] (tree-depth child (dec bound)))
                            (expression-children node))))
    1))


(defn tree-count
  "How many nodes the expression tree holds, counted only to the bound."
  [node bound]
  (let [children (expression-children node)]
    (if (and (pos? bound) (seq children))
      (inc (reduce + (map (fn [[_ child]] (tree-count child (dec bound))) children)))
      1)))


;; =============================================================================
;; What a node proves: type, uniformity and integer range
;; =============================================================================

(def default-limits
  "What admission proves a graph within; `admit`'s opts `:limits` tighten
   or loosen them."
  {:max-depth 48
   :max-nodes 4096
   :max-work 4096
   :loop-bound 64
   :max-inline-depth 8})


(def integer-types
  "The scalar types that can count or index."
  #{:i32 :u32})


(defn- within?
  "The closed interval inner inside the closed interval outer."
  [inner outer]
  (and inner outer
       (<= (first outer) (first inner)) (<= (second inner) (second outer))))


(defn- single-value
  "The one value a proven interval of a single value holds, else nil."
  [range]
  (when (and range (= (first range) (second range)))
    (first range)))


(defn- range-of-call
  "The interval an integer primitive application is proved to lie in, or
   nil when the operands' intervals do not settle it."
  [op ranges]
  (when (every? some? ranges)
    (let [[a b c] ranges
          pair (fn [f] [(f (first a) (first b)) (f (second a) (second b))])]
      (case op
        :add (pair +)
        :min (pair min)
        :max (pair max)
        :sub [(- (first a) (second b)) (- (second a) (first b))]
        :mul (let [products (vec (for [x a y b] (* x y)))]
               [(reduce min products) (reduce max products)])
        :mod (when-let [divisor (single-value b)]
               (when (and (pos? divisor) (<= 0 (first a)))
                 [0 (dec divisor)]))
        :clamp (when (and c (single-value b) (single-value c)
                          (<= (single-value b) (single-value c)))
                 [(max (first a) (single-value b)) (min (second a) (single-value c))])
        :i32 (when (within? a [-2147483648 2147483647]) a)
        :u32 (when (within? a [0 4294967295]) a)
        nil))))


(defn- proof
  "A node's proof: `{:type t :uniform u :range r}`, r the proven closed
   interval of an integer scalar (nil when none is proved)."
  [type uniform range]
  {:type type :uniform (boolean uniform) :range range})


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
        (vswap! budget inc)
        (when (> @budget (:max-nodes limits))
          (refuse! :structural path :nodes :complexity-budget
                   {:nodes @budget :limit (:max-nodes limits)}))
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
                             [(:value constant) (:value constant)]))
                    (missing :constant :unbound-constant {:name (:name node)}))

                  :param
                  (if-some [param (get-in env [:params (:name node)])]
                    (proof (:type param) (:uniform param) (:range param))
                    (missing :param :unbound-param {:name (:name node)}))

                  :literal
                  (proof (:value-type node) true
                         (when (and (integer-types (:value-type node))
                                    (integer/exact-integer? (:value node)))
                           [(:value node) (:value node)]))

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
                      (proof (nth (:type of) 1) (:uniform of) nil)))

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
                        (proof [:vec (:type (first proofs)) (count parts)]
                               (uniform-all proofs) nil))))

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
                          (proof result (uniform-all proofs)
                                 (when (and (integer-types result) (not (contains? derivative-ops op)))
                                   (range-of-call op (mapv :range proofs))))))))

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
                    (proof (:type binding) true nil)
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

                      (not (<= 0 count-value (:loop-bound limits)))
                      (refuse! :semantic (conj path :count) :count :loop-bound
                               {:count count-value :limit (:loop-bound limits)})

                      (> (* count-value (:work env)) (:max-work limits))
                      (refuse! :semantic (conj path :count) :count :work-exceeded
                               {:work (* count-value (:work env)) :limit (:max-work limits)})

                      :else
                      (let [body (infer ctx (:body node) (conj path :body)
                                        (-> env
                                            (update :folds conj {:type (:type init)
                                                                 :field-type (:type field)
                                                                 :index-range [0 (max 0 (dec count-value))]})
                                            (assoc :work (* count-value (:work env))))
                                        divergent?)]
                        (cond
                          (nil? body)
                          nil

                          (not= (:type init) (:type body))
                          (refuse! :semantic (conj path :body) :body :type-mismatch
                                   {:init (:type init) :body (:type body)})

                          :else
                          (proof (:type init) (and (:uniform init) (:uniform body))
                                 (:range body))))))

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

                      (> (:inline-depth env) (:max-inline-depth limits))
                      (missing :name :inline-depth-exceeded {:name (:name node)})

                      :else
                      (infer ctx (:body function) (conj path :inline)
                             (assoc env
                                    :params (into {}
                                                  (map (fn [name argument]
                                                         [name {:type (:type argument)
                                                                :uniform (:uniform argument)
                                                                :range (:range argument)}])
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
  (and (map? m) (every? allowed (keys m))))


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
  "What is wrong with the values of a well-keyed node: [key reason]."
  [node]
  (case (:type node)
    :literal (when-not (literal-valid? node) [:value :literal-invalid])
    :component (when-not (integer/exact-integer? (:index node)) [:index :unproven-index])
    :combine (when-not (<= 2 (count (:of node)) 4) [:of :arity])
    :call (cond (not (keyword? (:op node))) [:op :unknown-op]
                (not (vector? (:args node))) [:args :vector-required])
    :sample (when-not (keyword? (:texture node)) [:texture :texture-required])
    :read (when-not (keyword? (:field node)) [:field :field-required])
    :invoke (cond (not (qualified-keyword? (:name node))) [:name :function-unresolved]
                  (not (vector? (:args node))) [:args :vector-required])
    :fold (when-not (keyword? (:over node)) [:over :field-required])
    nil))


(defn- check-shape
  "Every node of the expression at root is a well-formed member of the
   grammar, within the depth and node budgets."
  [root path limits refuse!]
  (let [depth (tree-depth root (inc (:max-depth limits)))
        count (tree-count root (inc (:max-nodes limits)))]
    (when (> depth (:max-depth limits))
      (refuse! :structural path :depth :depth-exceeded
               {:depth depth :limit (:max-depth limits)}))
    (when (> count (:max-nodes limits))
      (refuse! :structural path :nodes :complexity-budget
               {:nodes count :limit (:max-nodes limits)}))
    (walk root path 1
          (fn [node at _]
            (let [type (:type node)
                  allowed (get node-keys type)]
              (cond
                (not (map? node))
                (refuse! :structural at :type :node-required node)

                (not (some? allowed))
                (refuse! :structural at :type
                         (get forbidden-types type :unknown-node) {:type type})

                :else
                (do
                  (doseq [key (keys node)]
                    (when (and (not= key :type) (not (contains? allowed key)))
                      (refuse! :structural at key :node-key-unknown key)))
                  (doseq [key allowed]
                    (when (and (not (contains? node key))
                               (not (contains? optional-node-keys key)))
                      (refuse! :structural at key :field-required key)))
                  (when-let [[key reason] (value-failures node)]
                    (refuse! :structural (conj at key) key reason
                             {:value (get node key)})))))))))


(defn- nodes-of
  "Every node of the expression tree at root, pre-order."
  [root]
  (let [nodes (volatile! [])]
    (walk root [] 1 (fn [node _ _] (vswap! nodes conj node)))
    @nodes))


(defn- calls-in
  "The distinct names of the functions an expression invokes."
  [root]
  (vec (distinct (mapv :name (filter #(= :invoke (:type %)) (nodes-of root))))))


(defn- check-functions
  "Named functions are well formed, and the call graph is acyclic."
  [functions limits refuse!]
  (doseq [[name function] functions]
    (if-not (qualified-keyword? name)
      (refuse! :structural [name] :functions :name-required name)
      (if-not (and (closed? function function-keys)
                   (every? #(contains? function %) function-keys))
        (refuse! :structural [name] :functions :function-required function)
        (if-not (and (vector? (:params function))
                     (every? qualified-keyword? (:params function))
                     (or (empty? (:params function))
                         (apply distinct? (:params function))))
          (refuse! :structural [name :params] :params :params-required (:params function))
          (check-shape (:body function) [name :body] limits refuse!)))))
  (when-let [chain (world/cycle-in (fn [name] (calls-in (get-in functions [name :body])))
                                   (sort-by str (keys functions)))]
    (refuse! :structural [(first chain)] :functions :recursion {:chain chain})))


(defn- input-valid?
  [input]
  (and (closed? input input-keys)
       (qualified-keyword? (:name input))
       (value-type? (:type input))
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
  "The one value a fold count is proved to hold: a literal's, or a named
   constant's."
  [count constants]
  (case (:type count)
    :literal (:value count)
    :constant (get-in constants [(:name count) :value])
    nil))


(defn- fold-work
  "The largest product of nested fold counts in one evaluation of the
   expression."
  [node constants]
  (case (:type node)
    :fold (* (count-value (:count node) constants)
             (max 1 (fold-work (:body node) constants)))
    (reduce max 0 (map (fn [[_ child]] (fold-work child constants))
                       (expression-children node)))))


(defn work-of
  "The most fold iterations one evaluation of an admitted graph performs,
   over all its outputs; 0 for a graph without a fold."
  [admitted]
  (let [constants (constants-of (get-in admitted [:graph :constants]))]
    (reduce max 0 (map (fn [body] (fold-work body constants))
                       (vals (get-in admitted [:graph :bodies]))))))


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
   :budget (volatile! 0)})


(defn- admitted
  [definition stage limits ctx]
  (let [graph (try (world/normalize (select-keys definition
                                                 [:stage :inputs :outputs :bodies :fields
                                                  :textures :constants :functions]))
                   (catch #?(:cljd Object :clj Throwable :cljs :default) e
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
   (let [limits (merge default-limits (:limits opts))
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
                  (refuse! stage path requirement reason {:value evidence})))
         inputs (when definition-map? (:inputs definition))
         outputs (when definition-map? (:outputs definition))
         bodies (when definition-map? (:bodies definition))
         fields (when definition-map? (get definition :fields []))
         textures (when definition-map? (get definition :textures []))
         constants (when definition-map? (get definition :constants []))
         functions (when definition-map? (get definition :functions {}))
         stage (when definition-map? (or (:stage opts) (:stage definition)))
         ctx (proof-context stage limits refuse!)]
     (when-not definition-map?
       (refuse! :structural [] definition-key :definition-required definition))
     (doseq [key (keys (if definition-map? definition {}))]
       (when-not (or (= key definition-key) (contains? definition-keys key))
         (refuse! :structural [key] key :definition-key-unknown key)))
     (doseq [key required-definition-keys]
       (rule :structural [key] key :field-required (get definition key)
             (contains? definition key)))
     (rule :structural [definition-key] definition-key :address-required
           (get definition definition-key)
           (qualified-keyword? (get definition definition-key)))
     (rule :structural [:version] :version :version-unsupported (:version definition)
           (= version (:version definition)))
     (rule :structural [:stage] :stage :stage-required stage (contains? stages stage))
     (doseq [[key entries valid? nonempty?]
             [[:inputs inputs input-valid? false]
              [:outputs outputs output-valid? true]
              [:fields fields field-valid? false]
              [:textures textures texture-valid? false]
              [:constants constants constant-valid? false]]]
       (rule :structural [key] key :vector-required entries (vector? entries))
       (when (vector? entries)
         (rule :structural [key] key :entries-required entries
               (or (not nonempty?) (seq entries)))
         (rule :structural [key] key :name-required entries (names-distinct? entries))
         (doseq [[i entry] (map-indexed vector entries)]
           (rule :structural [key i] key :entry-invalid entry (valid? entry)))))
     (rule :structural [:bodies] :bodies :map-required bodies (map? bodies))
     (rule :structural [:functions] :functions :map-required functions (map? functions))
     (when (and (map? bodies) (vector? outputs))
       (rule :structural [:bodies] :bodies :bodies-required bodies
             (= (set (mapv :name outputs)) (set (keys bodies)))))
     (when (empty? @found)
       (doseq [output outputs]
         (check-shape (get bodies (:name output)) [:bodies (:name output)]
                      limits refuse!))
       (check-functions functions limits refuse!))
     (when (empty? @found)
       (let [env (proof-env definition)]
         (doseq [output outputs]
           (let [proof (infer ctx (get bodies (:name output))
                              [:bodies (:name output)] env false)]
             (rule :semantic [:bodies (:name output)] (:name output) :type-mismatch
                   (if proof
                     {:declared (:type output) :proved (:type proof)}
                     {:declared (:type output)})
                   (boolean (and proof (= (:type output) (:type proof)))))))))
     (if (seq @found)
       {:status :refused :stage (:stage (first @found))
        :diagnostic (first @found) :diagnostics @found}
       (or (admitted definition stage limits ctx)
           {:status :refused :diagnostic (first @found) :diagnostics @found})))))


(defn specialization-key
  "What one specialization depends on (v11:110), hashed: the graph and
   manifest digests, the stage and entry, the attribute signature, the
   precision, the uniformity variant, the feature set and the typed
   constants. basis is `{:manifest digest :entry k :attribute-signature s
   :precision p :features #{kw}}`. Answers `{:digest hex :address a :basis
   b}`; two calls with equal answers name one specialization."
  [admitted basis]
  (let [full (-> (get admitted :key)
                 (assoc :manifest (:manifest basis)
                        :entry (:entry basis)
                        :attribute-signature (:attribute-signature basis)
                        :precision (:precision basis)
                        :features (set (:features basis)))
                 (dissoc :constants)
                 (assoc :typed-constants (get-in admitted [:key :constants]))
                 world/normalize)]
    {:digest (world/digest full)
     :address (world/address full)
     :basis full}))


;; =============================================================================
;; The CPU reference (v11:110)
;; =============================================================================

(defn- refuse!
  [reason path detail]
  (throw (ex-info (str "dao.postgraphics.uast refused: " (name reason))
                  (cond-> {:dao.postgraphics/refusal reason :path path}
                    detail (assoc :detail detail)))))


(defn- mceil
  [x]
  #?(:clj (Math/ceil (double x))
     :cljs (js/Math.ceil x)
     :cljd (.ceilToDouble (double x))))


(defn- md
  "A host double: an integral input stays a float-kind value on every
   host, so an evaluated floor is 3.0 and not the integer 3."
  [x]
  #?(:clj (double x)
     :default (* 1.0 x)))


(defn- floor-d
  [x]
  (md (m/mfloor x)))


(defn- trunc
  "Truncation toward zero to an exact integer."
  [x]
  (integer/trunc-native x))


(defn- round-half-up
  [x]
  (let [below (floor-d x)]
    (md (if (<= 0.5 (- x below)) (inc below) below))))


(def ^:private log-two (m/mlog 2.0))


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


(defn- div-ieee
  "IEEE division of two host doubles: x/0 is an infinity and 0/0 a NaN,
   never a host exception (the reference lets a nonfinite output be
   refused at the output, where it is reported)."
  [x y]
  #?(:clj (let [xd (double x)
                yd (double y)]
            (/ xd yd))
     :default (/ x y)))


(defn- matrix-width
  [m]
  (int (m/msqrt (count m))))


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


(defn- apply-primitive
  [op args path]
  (let [[a b _c] args
        [af bf cf] (map floats args)]
    (case op
      :add (lift + af bf)
      :sub (lift - af bf)
      :mul (lift * af bf)
      :div (lift div-ieee af bf)
      :min (lift min af bf)
      :max (lift max af bf)
      :mod (lift mod a b)
      :neg (lift - af)
      :abs (lift m/mabs af)
      :clamp (lift (fn [x lo hi] (min (max x lo) hi)) af bf cf)
      :mix (lift (fn [x y t] (+ (* x (- 1.0 t)) (* y t))) af bf cf)
      :step (lift (fn [edge x] (if (< x edge) 0.0 1.0)) af bf)
      :dot (reduce + (map * af bf))
      :cross [(- (* (nth af 1) (nth bf 2)) (* (nth af 2) (nth bf 1)))
              (- (* (nth af 2) (nth bf 0)) (* (nth af 0) (nth bf 2)))
              (- (* (nth af 0) (nth bf 1)) (* (nth af 1) (nth bf 0)))]
      :normalize (let [length (m/msqrt (reduce + (map * af af)))]
                   (if (zero? length) af (mapv #(/ % length) af)))
      :length (m/msqrt (reduce + (map * af af)))
      :pow (lift m/mpow af bf)
      :sqrt (lift m/msqrt af)
      :rsqrt (lift #(/ 1.0 (m/msqrt %)) af)
      :exp (lift m/mexp af)
      :exp2 (lift #(m/mpow 2.0 %) af)
      :log (lift m/mlog af)
      :log2 (lift #(/ (m/mlog %) log-two) af)
      :sin (lift m/msin af)
      :cos (lift m/mcos af)
      :floor (lift floor-d af)
      :ceil (lift mceil af)
      :fract (lift #(- (md %) (floor-d %)) af)
      :round (lift round-half-up af)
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
      :i32 (lift trunc a)
      :u32 (lift #(max 0 (trunc %)) a)
      :dpdx (refuse! :derivative-unevaluable path {:op op})
      :dpdy (refuse! :derivative-unevaluable path {:op op})
      :fwidth (refuse! :derivative-unevaluable path {:op op})
      (refuse! :unknown-op path {:op op}))))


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
    :combine (mapv md (eval-args node :of values env))
    :call (apply-primitive (:op node) (eval-args node :args values env) [:call (:op node)])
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
                  arguments (eval-args node :args values env)]
              (eval-node (:body function)
                         (assoc values :params (zipmap (:params function) arguments))
                         env))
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
                over (:over node)]
            (if-not (and (number? count) (<= 0 count))
              (refuse! :fold-count [:fold over] {:count count})
              (loop [index 0
                     accumulator (eval-arg node :init values env)]
                (if (< index count)
                  (recur (inc index)
                         (eval-node (:body node) values
                                    (assoc env :binding {:field over
                                                         :index index
                                                         :acc accumulator})))
                  accumulator))))
    (refuse! :unknown-node [(:type node)] nil)))


(defn- finite-value?
  [x]
  (if (vector? x)
    (every? finite-value? x)
    (and (number? x) (float/finite? (double x)))))


(defn- check-output
  "The evaluated output of one declared output: finite, and within its
   declared range."
  [output value path]
  (when-not (finite-value? value)
    (refuse! :nonfinite-output path {:value value}))
  (when-some [[lo hi] (:range output)]
    (let [leaves (if (vector? value) value [value])]
      (when-not (every? #(<= lo % hi) leaves)
        (refuse! :output-out-of-bounds path {:value value :range [lo hi]}))))
  value)


(defn evaluate
  "The CPU reference (v11:110): `{:outputs {name value}}` for an admitted
   definition under values `{:params {name value} :fields {name [value
   ...]} :samples {texture (fn [x y lod] [r g b a])}}`.

   Arithmetic is the host's binary64 in a fixed order; an f32-typed value
   is computed in double precision here, and the declared visual tolerance
   (at most two f32 ULP per component) is what a generated shader is
   verified against this reference within. A fold evaluates its proved
   count of iterations.

   Refused, with `:dao.postgraphics/refusal`: `:input-missing` (a
   parameter, a field or a sampler not supplied), `:index-out-of-range`
   (a supplied field shorter than its declared length),
   `:derivative-unevaluable` (an implicit derivative has no CPU meaning;
   the caller supplies a derivative-free definition for the oracle),
   `:nonfinite-output`, `:output-out-of-bounds`."
  [admitted values]
  (let [graph (:graph admitted)
        env {:constants (constants-of (:constants graph))
             :functions (:functions graph)}]
    {:outputs
     (into {}
           (map (fn [output]
                  (let [name (:name output)]
                    [name (check-output output
                                        (eval-node (get-in graph [:bodies name]) values env)
                                        [:bodies name])])))
           (:outputs graph))}))
