(ns yang.postgraphics.yin-to-uast
  "Pure, 4-runtime portable `.cljc` stream/AST pass lowering a restricted,
   typed subset of canonical Yin Universal AST (from any pinned Yang frontend
   such as `yang.clojure` or `yang.python.antlr.*`) into a Layer 1
   `:dao.postgraphics.model/definition`, running local `dao.postgraphics.uast/admit`,
   attaching a Stage-1 `:source-admission` provenance record (§5.2), and
   providing content-addressed storage and independent replay helpers
   (docs/design/yang.postgraphics.wgsl.md §5.2, §7.4, §9, §10 wgsl-8).

   Repository Layer 3 (v11 Layer 2): depends ONLY on Layer 0 (`dao.host.*`,
   `dao.jing.*`) and Layer 1 (`dao.postgraphics.{uast,world}`). Zero upward
   dependencies from `dao.*`, zero `dao.nao.wgpu.*` imports, zero `yang.wgsl`
   or raw WGSL templates, and zero hidden mutable state.

   Public API:
   - `lower-yin-ast`         (yin-ast spec -> {:status :ok :definition ...} | {:status :refused ...})
   - `admit-yin-ast`         (yin-ast spec -> {:status :ok :definition ... :admitted ... :source-derivation ... :source-derivation-address ... :source-ast ... :source-ast-address ... :diagnostics []})
   - `source-ast-address`    (yin-ast -> :segment/blake3-<64-hex>)
   - `policy-digest`         (limits -> :hash/blake3-<64-hex>)
   - `provenance-store`      (() -> empty immutable content-addressed store)
   - `store-put`             (store payload -> {:status :ok :store ... :address ...})
   - `store-get`             (store address -> {:status :ok :value ...})
   - `store-provenance`      (store records -> {:status :ok :store ... :addresses {...}})
   - `retrieve-source-ast`   (store derivation-or-address -> {:status :ok :source-ast ... :source-derivation ...})
   - `replay-from-derivation`(store derivation-or-address spec -> re-lowered & locally re-admitted result)"
  (:require
    [clojure.string :as str]
    [dao.host.float :as hfloat]
    [dao.host.integer :as integer]
    [dao.host.number :as hnumber]
    [dao.jing :as jing]
    [dao.jing.cbor :as cbor]
    [dao.postgraphics.uast :as uast]
    [dao.postgraphics.world :as world]))


;; =============================================================================
;; Policy Ceilings, Diagnostics & Refusal Helpers
;; =============================================================================

(def ^:private max-yin-ast-depth
  "Hard local ceiling on Yin Universal AST structural depth before lowering.
   Python's sequential statement chains and argument-vector `vconj` chains
   nest deeper than final UAST trees, while still remaining strictly bounded."
  128)


(def ^:private max-yin-ast-nodes
  "Hard local ceiling on total Yin Universal AST values visited before lowering."
  16384)


(def ^:private max-spec-depth
  "Hard local ceiling on interface specification nesting depth."
  16)


(def ^:private max-spec-nodes
  "Hard local ceiling on interface specification total value count."
  2048)


(def ^:private max-uast-output-nodes
  "Hard local ceiling on emitted restricted UAST nodes during substitution."
  (:max-nodes uast/policy-limits))


(def ^:private max-spec-descriptors
  256)


(defn- diag
  ([reason node-path message]
   {:reason reason :node-path (if (seq node-path) (vec node-path) [:root]) :message message})
  ([reason node-path message extra]
   (merge {:reason reason :node-path (if (seq node-path) (vec node-path) [:root]) :message message}
          extra)))


(defn- refuse
  ([reason node-path message]
   {:status :refused
    :reason reason
    :diagnostics [(diag reason node-path message)]})
  ([reason node-path message extra]
   {:status :refused
    :reason reason
    :diagnostics [(diag reason node-path message extra)]}))


(defn- refuse!
  ([reason node-path message]
   (throw (ex-info message {::refusal (refuse reason node-path message)})))
  ([reason node-path message extra]
   (throw (ex-info message {::refusal (refuse reason node-path message extra)}))))


(defn- plain-map?
  [x]
  (and (map? x) (not (sorted? x))))


(defn- to-double
  [x]
  (cond
    (cbor/float64? x) (hnumber/float-value x)
    :else
    #?(:jolt (* 1.0 x)
       :cljd (double x)
       :clj (double x)
       :cljs x)))


(defn- numeric-scalar?
  [x]
  (or (number? x) (cbor/float64? x)))


(defn- finite-number?
  [x]
  (and (numeric-scalar? x)
       (hfloat/finite? (to-double x))))


;; =============================================================================
;; Bounded Fail-Fast Structural Walk (Runs BEFORE Hashing or Lowering)
;; =============================================================================

(defn- bounded-walk
  "Total, fail-fast structural walk over arbitrary EDN/Yin AST values enforcing
   strict depth and node budgets, rejecting sorted collections and nonfinite
   numbers BEFORE any `dao.jing/segment-key`, `world/address`, or recursion."
  [x depth path max-depth budget]
  (vswap! budget dec)
  (cond
    (neg? @budget)
    (refuse :node-limit-exceeded path
            "Input structural node count exceeds local budget"
            {:limit max-yin-ast-nodes})

    (> depth max-depth)
    (refuse :depth-exceeded path
            "Input structural depth exceeds local budget"
            {:depth depth :limit max-depth})

    (sorted? x)
    (refuse :sorted-collection path
            "Sorted collections are forbidden in canonical shader inputs")

    (and (numeric-scalar? x) (not (finite-number? x)))
    (refuse :nonfinite-number path
            "Nonfinite floating-point value is forbidden")

    (map? x)
    (if (> (count x) @budget)
      (refuse :node-limit-exceeded path
              "Map width exceeds remaining local node budget")
      (reduce-kv
        (fn [_ k v]
          (if-let [err (or (bounded-walk k (inc depth) (conj path :key) max-depth budget)
                           (bounded-walk v (inc depth)
                                         (conj path (if (or (keyword? k) (symbol? k) (string? k))
                                                      k
                                                      :val))
                                         max-depth budget))]
            (reduced err)
            nil))
        nil
        x))

    (or (vector? x) (list? x) (seq? x) (set? x) (coll? x))
    (loop [i 0
           s (seq x)]
      (when s
        (if-let [err (bounded-walk (first s) (inc depth) (conj path i) max-depth budget)]
          err
          (recur (inc i) (next s)))))

    :else nil))


(defn- bounded-check
  [x root-path max-depth max-nodes]
  (bounded-walk x 0 root-path max-depth (volatile! max-nodes)))


;; =============================================================================
;; Spec Validation & Normalization
;; =============================================================================

(def ^:private allowed-spec-keys
  #{:id :stage :frontend :inputs :outputs :constants :fields :textures
    :functions :param-map :entry :policy})


(def ^:private allowed-policy-keys
  (into #{:max-ast-depth :max-ast-nodes} (keys uast/policy-limits)))


(def ^:private allowed-input-keys
  #{:name :type :range :uniform :units :domain})


(def ^:private allowed-output-keys
  #{:name :type :range :units :domain})


(def ^:private allowed-frontend-keys
  #{:id :revision})


(defn- closed-plain-map?
  [m allowed]
  (and (plain-map? m)
       (<= (count m) (count allowed))
       (every? allowed (keys m))))


(defn- validate-frontend
  [frontend]
  (cond
    (not (closed-plain-map? frontend allowed-frontend-keys))
    (refuse :invalid-frontend [:spec :frontend]
            "Frontend descriptor must be a plain map with {:id kw :revision str?}")

    (not (keyword? (:id frontend)))
    (refuse :invalid-frontend [:spec :frontend :id]
            "Frontend :id must be a keyword")

    (and (contains? frontend :revision)
         (not (and (string? (:revision frontend)) (pos? (count (:revision frontend))))))
    (refuse :invalid-frontend [:spec :frontend :revision]
            "Frontend :revision must be a non-empty string")

    :else {:status :ok :frontend frontend}))


(defn- validate-policy
  "Validate optional `:policy` map. Caller policy may tighten bounds below local
   ceilings, never raise them above local ceilings (§5.1 item 8)."
  [policy]
  (cond
    (nil? policy)
    {:status :ok
     :ast-depth max-yin-ast-depth
     :ast-nodes max-yin-ast-nodes
     :uast-limits uast/default-limits}

    (not (closed-plain-map? policy allowed-policy-keys))
    (refuse :invalid-policy [:spec :policy]
            "Policy must be a plain map of recognized limit keys")

    (not (every? (fn [[_ v]] (and (integer/exact-integer? v) (<= 1 v))) policy))
    (refuse :invalid-policy [:spec :policy]
            "Policy limit values must be positive exact integers")

    :else
    (let [ast-depth (min max-yin-ast-depth (get policy :max-ast-depth max-yin-ast-depth))
          ast-nodes (min max-yin-ast-nodes (get policy :max-ast-nodes max-yin-ast-nodes))
          uast-overrides (select-keys policy (keys uast/policy-limits))
          uast-limits (merge uast/default-limits
                             (into {}
                                   (map (fn [[k v]]
                                          [k (min v (get uast/policy-limits k))]))
                                   uast-overrides))]
      {:status :ok
       :ast-depth ast-depth
       :ast-nodes ast-nodes
       :uast-limits uast-limits})))


(defn- normalize-input-descriptor
  [idx inp]
  (cond
    (not (closed-plain-map? inp allowed-input-keys))
    (refuse :invalid-spec [:spec :inputs idx]
            "Input descriptor contains unknown keys or is not a plain map")

    (not (qualified-keyword? (:name inp)))
    (refuse :invalid-spec [:spec :inputs idx :name]
            "Input :name must be a qualified keyword")

    (not (uast/value-type? (:type inp)))
    (refuse :invalid-spec [:spec :inputs idx :type]
            "Input :type is not a valid dao.postgraphics.uast value type")

    (and (contains? inp :units) (not (keyword? (:units inp))))
    (refuse :invalid-spec [:spec :inputs idx :units]
            "Input :units must be a keyword")

    (and (contains? inp :domain) (not (keyword? (:domain inp))))
    (refuse :invalid-spec [:spec :inputs idx :domain]
            "Input :domain must be a keyword")

    :else
    {:status :ok
     :entry (cond-> inp
              (not (contains? inp :uniform)) (assoc :uniform false)
              (not (contains? inp :units)) (assoc :units :scalar)
              (not (contains? inp :domain)) (assoc :domain :shader))}))


(defn- normalize-output-descriptor
  [idx out]
  (cond
    (not (closed-plain-map? out allowed-output-keys))
    (refuse :invalid-spec [:spec :outputs idx]
            "Output descriptor contains unknown keys or is not a plain map")

    (not (qualified-keyword? (:name out)))
    (refuse :invalid-spec [:spec :outputs idx :name]
            "Output :name must be a qualified keyword")

    (not (uast/value-type? (:type out)))
    (refuse :invalid-spec [:spec :outputs idx :type]
            "Output :type is not a valid dao.postgraphics.uast value type")

    (and (contains? out :units) (not (keyword? (:units out))))
    (refuse :invalid-spec [:spec :outputs idx :units]
            "Output :units must be a keyword")

    (and (contains? out :domain) (not (keyword? (:domain out))))
    (refuse :invalid-spec [:spec :outputs idx :domain]
            "Output :domain must be a keyword")

    :else
    {:status :ok
     :entry (cond-> out
              (not (contains? out :units)) (assoc :units :scalar)
              (not (contains? out :domain)) (assoc :domain :shader))}))


(defn- validate-param-map
  [pm]
  (cond
    (nil? pm) {:status :ok :param-map {}}
    (not (plain-map? pm))
    (refuse :invalid-spec [:spec :param-map]
            ":param-map must be a plain map of source identifier -> qualified keyword")
    :else
    (loop [entries (seq pm)
           acc {}]
      (if-let [[k v] (first entries)]
        (let [ks (cond
                   (symbol? k) (if (namespace k) (str (namespace k) "/" (name k)) (name k))
                   (string? k) k
                   (keyword? k) (if (namespace k) (str (namespace k) "/" (name k)) (name k))
                   :else nil)]
          (cond
            (or (nil? ks) (empty? ks))
            (refuse :invalid-spec [:spec :param-map]
                    ":param-map keys must be symbols, strings, or keywords")

            (not (qualified-keyword? v))
            (refuse :invalid-spec [:spec :param-map ks]
                    ":param-map values must be qualified keywords")

            :else
            (recur (next entries) (assoc acc ks v))))
        {:status :ok :param-map acc}))))


(defn- validate-spec
  [spec]
  (if-not (plain-map? spec)
    (refuse :invalid-spec [:spec] "Shader specification must be a plain map")
    (if-let [err (bounded-check spec [:spec] max-spec-depth max-spec-nodes)]
      err
      (let [pol-res (validate-policy (:policy spec))]
        (cond
          (not= :ok (:status pol-res)) pol-res

          (not (closed-plain-map? spec allowed-spec-keys))
          (refuse :invalid-spec [:spec]
                  "Shader specification contains unknown keys (raw WGSL or foreign metadata is rejected)")

          (not (qualified-keyword? (:id spec)))
          (refuse :invalid-spec [:spec :id]
                  "Shader :id must be a qualified keyword")

          (not (contains? uast/stages (:stage spec)))
          (refuse :invalid-spec [:spec :stage]
                  "Shader :stage must be one of :fragment, :vertex, :compute")

          (not (contains? spec :frontend))
          (refuse :invalid-frontend [:spec :frontend]
                  "Shader specification requires pinned :frontend descriptor")

          :else
          (let [fe-res (validate-frontend (:frontend spec))
                pm-res (validate-param-map (:param-map spec))
                inputs (get spec :inputs [])
                outputs (get spec :outputs [])
                constants (get spec :constants [])
                fields (get spec :fields [])
                textures (get spec :textures [])
                functions (get spec :functions {})
                entry (:entry spec)]
            (cond
              (not= :ok (:status fe-res)) fe-res
              (not= :ok (:status pm-res)) pm-res

              (not (and (vector? inputs) (<= (count inputs) max-spec-descriptors)))
              (refuse :invalid-spec [:spec :inputs]
                      ":inputs must be a bounded vector of input descriptors")

              (not (and (vector? outputs) (pos? (count outputs)) (<= (count outputs) max-spec-descriptors)))
              (refuse :invalid-spec [:spec :outputs]
                      ":outputs must be a bounded non-empty vector of output descriptors")

              (not (and (vector? constants) (<= (count constants) max-spec-descriptors)
                        (every? uast/constant-valid? constants)))
              (refuse :invalid-spec [:spec :constants]
                      ":constants must be a bounded vector of valid constant descriptors")

              (not (and (vector? fields) (<= (count fields) max-spec-descriptors)
                        (every? uast/field-valid? fields)))
              (refuse :invalid-spec [:spec :fields]
                      ":fields must be a bounded vector of valid field descriptors")

              (not (and (vector? textures) (<= (count textures) max-spec-descriptors)
                        (every? uast/texture-valid? textures)))
              (refuse :invalid-spec [:spec :textures]
                      ":textures must be a bounded vector of valid texture descriptors")

              (not (and (plain-map? functions) (<= (count functions) max-spec-descriptors)))
              (refuse :invalid-spec [:spec :functions]
                      ":functions must be a bounded plain map")

              (and (some? entry) (not (or (string? entry) (symbol? entry) (keyword? entry))))
              (refuse :invalid-spec [:spec :entry]
                      ":entry must be a string, symbol, or keyword")

              :else
              (let [in-res (reduce (fn [acc [i inp]]
                                     (if (not= :ok (:status acc))
                                       (reduced acc)
                                       (let [r (normalize-input-descriptor i inp)]
                                         (if (= :ok (:status r))
                                           (update acc :entries conj (:entry r))
                                           (reduced r)))))
                                   {:status :ok :entries []}
                                   (map-indexed vector inputs))
                    out-res (when (= :ok (:status in-res))
                              (reduce (fn [acc [i out]]
                                        (if (not= :ok (:status acc))
                                          (reduced acc)
                                          (let [r (normalize-output-descriptor i out)]
                                            (if (= :ok (:status r))
                                              (update acc :entries conj (:entry r))
                                              (reduced r)))))
                                      {:status :ok :entries []}
                                      (map-indexed vector outputs)))]
                (cond
                  (not= :ok (:status in-res)) in-res
                  (not= :ok (:status out-res)) out-res
                  :else
                  {:status :ok
                   :id (:id spec)
                   :stage (:stage spec)
                   :frontend (:frontend fe-res)
                   :inputs (:entries in-res)
                   :outputs (:entries out-res)
                   :constants constants
                   :fields fields
                   :textures textures
                   :functions functions
                   :param-map (:param-map pm-res)
                   :entry (when (some? entry) (name entry))
                   :policy pol-res})))))))))


;; =============================================================================
;; Identifier, Primitive & Type Tables
;; =============================================================================

(defn- normalize-ident
  "Canonicalize snake_case / kebab-case source names for cross-frontend matching."
  [s]
  (str/replace s "_" "-"))


(defn- sym->str
  [sym]
  (cond
    (symbol? sym) (if (namespace sym) (str (namespace sym) "/" (name sym)) (name sym))
    (keyword? sym) (if (namespace sym) (str (namespace sym) "/" (name sym)) (name sym))
    (string? sym) sym
    :else nil))


(defn- py-str-literal
  "Extract string value from a Python string literal node `{:type :literal :value {:py/str s}}`
   or plain string literal `{:type :literal :value \"s\"}`."
  [node]
  (when (and (plain-map? node) (= :literal (:type node)))
    (let [v (:value node)]
      (cond
        (string? v) v
        (and (plain-map? v) (= 1 (count v)) (string? (:py/str v))) (:py/str v)
        :else nil))))


(defn- py-float-literal
  "Extract numeric value from `{:py/float x}` tagged float map, or nil."
  [v]
  (when (and (plain-map? v) (= 1 (count v)) (contains? v :py/float))
    (:py/float v)))


(defn- py-none-literal?
  "True ONLY for Python's `:py/None` sentinel literal (never Clojure `nil`,
   which must stay in final-expression position and be refused if returned; P2-7)."
  [node]
  (and (plain-map? node)
       (= :literal (:type node))
       (= :py/None (:value node))))


(defn- nil-literal?
  "True for a Clojure/clj.py `{:type :literal :value nil}` node."
  [node]
  (and (plain-map? node)
       (= :literal (:type node))
       (nil? (:value node))))


(defn- py-strict-str-literal
  "Extract string from the exact canonical string literal of `py-v1`
   (`{:type :literal :value {:py/str s}}`) or `clojure-core-v1`
   (`{:type :literal :value s}`) depending on `py-v1?` (P1-3)."
  [node py-v1?]
  (when (and (plain-map? node) (= :literal (:type node)))
    (let [v (:value node)]
      (if py-v1?
        (when (and (plain-map? v) (= 1 (count v)) (string? (:py/str v)))
          (:py/str v))
        (when (string? v) v)))))


(defn- var-node-name
  "Return the symbol of a `:variable` node, or nil."
  [node]
  (when (and (plain-map? node) (= :variable (:type node)) (symbol? (:name node)))
    (:name node)))


(defn- app-op-sym
  "Return the operator symbol when `node` is an `:application` whose operator
   is a `:variable`, or nil."
  [node]
  (when (and (plain-map? node) (= :application (:type node)))
    (var-node-name (:operator node))))


(defn- app-operands
  [node]
  (let [ops (:operands node)]
    (if (vector? ops) ops [])))


(defn- component-index-of
  "Map vector swizzle/component selector (`x`/`y`/`z`/`w`/`r`/`g`/`b`/`a`,
   with optional leading `.` or keyword) to 0..3, or nil."
  [sel]
  (let [raw (cond
              (string? sel) sel
              (keyword? sel) (name sel)
              (symbol? sel) (name sel)
              :else nil)
        trimmed (when raw
                  (if (str/starts-with? raw ".") (subs raw 1) raw))]
    (case trimmed
      ("x" "r") 0
      ("y" "g") 1
      ("z" "b") 2
      ("w" "a") 3
      nil)))


(def ^:private primitive-name->op
  "Mapping from canonical Clojure & Python primitive names (and Python hook symbols)
   to `dao.postgraphics.uast` primitive `:op` keywords."
  {"+" :add, "add" :add, "py/add" :add, "clj.py/add" :add
   "-" :sub, "sub" :sub, "py/sub" :sub, "clj.py/sub" :sub
   "neg" :neg, "py/neg" :neg, "clj.py/neg" :neg
   "*" :mul, "mul" :mul, "py/mul" :mul, "clj.py/mul" :mul
   "/" :div, "div" :div, "py/truediv" :div, "clj.py/truediv" :div
   "mod" :mod, "%" :mod, "py/mod" :mod, "clj.py/mod" :mod
   "<" :less, "less" :less, "py/lt" :less, "clj.py/lt" :less
   "<=" :less-equal, "less-equal" :less-equal, "less_equal" :less-equal, "py/le" :less-equal, "clj.py/le" :less-equal
   ">" :greater, "greater" :greater, "py/gt" :greater, "clj.py/gt" :greater
   ">=" :greater-equal, "greater-equal" :greater-equal, "greater_equal" :greater-equal, "py/ge" :greater-equal, "clj.py/ge" :greater-equal
   "=" :equal, "==" :equal, "equal" :equal, "py/eq" :equal, "clj.py/eq" :equal
   "not=" :not-equal, "!=" :not-equal, "not-equal" :not-equal, "not_equal" :not-equal, "py/ne" :not-equal, "clj.py/ne" :not-equal
   "not" :not, "py/lnot" :not, "clj.py/lnot" :not
   "and" :and
   "or" :or
   "mix" :mix
   "clamp" :clamp
   "min" :min
   "max" :max
   "abs" :abs
   "floor" :floor
   "ceil" :ceil
   "round" :round
   "fract" :fract
   "sqrt" :sqrt
   "rsqrt" :rsqrt
   "sin" :sin
   "cos" :cos
   "exp" :exp
   "exp2" :exp2
   "log" :log
   "log2" :log2
   "pow" :pow, "py/pow" :pow, "clj.py/pow" :pow
   "dot" :dot
   "cross" :cross
   "length" :length
   "normalize" :normalize
   "step" :step
   "mat-vec" :mat-vec, "mat_vec" :mat-vec
   "mat-mat" :mat-mat, "mat_mat" :mat-mat
   "f32" :f32, "float" :f32
   "i32" :i32, "int" :i32
   "u32" :u32
   "dpdx" :dpdx
   "dpdy" :dpdy
   "fwidth" :fwidth})


(def ^:private effect-op-names
  "Host effect, I/O, mutation, and exception operators statically refused as `:unsupported-effect`."
  #{"set!" "print" "println" "pr" "prn" "printf" "read-line" "slurp" "spit"
    "swap!" "reset!" "alter" "ref-set" "send" "send-off" "commute" "vreset!" "vswap!"
    "eval" "load" "require" "import" "throw" "open" "input" "exec"
    ">!" "<!" "put!" "take!"
    "dao.stream/put!" "dao.stream/take!" "dao.stream/make" "dao.stream/close!"
    "dao.stream/next" "dao.stream/open" "dao.stream.apply/call"
    "yin/def" "cell/new" "cell/set!"
    "py/global-set" "clj.py/global-set"
    "py/setattr" "py/setitem" "py/delattr" "py/delattr-quiet"
    "py/global-del" "py/global-del-quiet" "py/class-ns-del"
    "py/try" "py/try-finally" "py/raise" "py/with" "py/assert"
    "clj.py/try" "clj.py/try-finally" "clj.py/raise"
    "py/import" "py/import-from" "py/import-star" "py/import-sub" "py/import-fail"
    "py/yield" "py/yield-from"
    "py/run-main" "clj.py/run-main"
    "clj/throw" "clj/try" "clj/try-finally"})


(def ^:private allocation-op-names
  "Heap allocation and collection-construction operators statically refused as `:unsupported-allocation`."
  #{"assoc" "dissoc" "conj" "cons" "list" "list*" "vector" "vec"
    "hash-map" "array-map" "sorted-map" "hash-set" "sorted-set" "set"
    "into" "merge" "zipmap" "atom" "ref" "agent" "volatile!" "object-array"
    "clj/construct-map" "clj/prim-assoc"
    "py/list" "py/tuple" "py/dict-from" "py/set-from" "py/make-class" "py/make-generator"
    "py/comp-list-new" "py/list-append" "py/set-new" "py/set-add" "py/dict-new" "py/dict-set"
    "clj.py/list" "clj.py/tuple" "clj.py/map-from" "clj.py/set-from"
    "clj.py/comp-list-new" "clj.py/comp-list-append"
    "clj.py/comp-set-new" "clj.py/comp-set-add"
    "clj.py/comp-dict-new" "clj.py/comp-dict-set"
    "dict" "tuple" "object" "bytearray" "bytes"})


(def ^:private loop-op-names
  "Unbounded loop and iteration operators statically refused as `:unsupported-unbounded-loop`."
  #{"while" "loop" "recur" "for" "doseq" "dotimes" "range"
    "py/for-each" "clj.py/for-each" "py/iterable" "py/iter" "py/iter-at"
    "py/call-ec" "clj.py/call-ec"})


;; =============================================================================
;; Static UAST Type Inference & Node Budget Accounting
;; =============================================================================

(defn- charge-uast-node!
  [ctx path]
  (let [b (:uast-budget ctx)]
    (vswap! b dec)
    (when (neg? @b)
      (refuse! :node-limit-exceeded path
               "Lowered UAST expression exceeded local node budget"
               {:limit (:uast-node-limit ctx)}))))


(defn- uast-node-size
  [node]
  (if-not (plain-map? node)
    1
    (case (:type node)
      (:literal :param :constant :fold/acc :fold/element :fold/index) 1
      :read (+ 1 (uast-node-size (:index node)))
      :component (+ 1 (uast-node-size (:of node)))
      :combine (reduce + 1 (map uast-node-size (:of node)))
      :call (reduce + 1 (map uast-node-size (:args node)))
      :invoke (reduce + 1 (map uast-node-size (:args node)))
      :if (+ 1 (uast-node-size (:test node))
             (uast-node-size (:then node))
             (uast-node-size (:else node)))
      :sample (+ 1 (uast-node-size (:at node))
                 (if (contains? node :lod) (uast-node-size (:lod node)) 0))
      :fold (+ 1 (uast-node-size (:count node))
               (uast-node-size (:init node))
               (uast-node-size (:body node)))
      1)))


(defn- charge-substituted-node!
  [ctx node path]
  (let [sz (uast-node-size node)
        b (:uast-budget ctx)]
    (vswap! b - sz)
    (when (neg? @b)
      (refuse! :node-limit-exceeded path
               "Inlined local binding expanded past local UAST node budget"
               {:limit (:uast-node-limit ctx)}))
    node))


(defn- infer-uast-type
  "Lightweight static type inference over already-lowered UAST nodes so numeric
   literals and overloaded operators (`+`, `clamp`, `mix`, `//`, etc.) coerce
   identically across frontends."
  [node ctx env]
  (when (plain-map? node)
    (case (:type node)
      :literal (:value-type node)
      :constant (get-in ctx [:constants-by-name (:name node) :type])
      :param (or (get-in env [:param-types (:name node)])
                 (get-in ctx [:inputs-by-name (:name node) :type]))
      :read (get-in ctx [:fields-by-name (:field node) :type])
      :component (let [ot (infer-uast-type (:of node) ctx env)]
                   (when (uast/vector-type? ot) (nth ot 1)))
      :combine (when-let [t0 (infer-uast-type (first (:of node)) ctx env)]
                 (when (uast/scalar-type? t0)
                   [:vec t0 (count (:of node))]))
      :call (let [arg-ts (mapv #(infer-uast-type % ctx env) (:args node))]
              (when (every? some? arg-ts)
                (let [rt (uast/primitive-type (:op node) arg-ts)]
                  (when-not (contains? #{:unknown-op :arity :type} rt)
                    rt))))
      :if (or (infer-uast-type (:then node) ctx env)
              (infer-uast-type (:else node) ctx env))
      :sample [:vec :f32 4]
      :invoke (get-in ctx [:function-return-types (:name node)])
      :fold (infer-uast-type (:init node) ctx env)
      :fold/acc (:fold-acc-type env)
      :fold/element (:fold-elem-type env)
      :fold/index :i32
      nil)))


;; =============================================================================
;; Symbol & Interface Name Resolution
;; =============================================================================

(defn- build-name-index
  "Build unambiguous lookup tables for declared `:inputs`, `:constants`,
   `:fields`, `:textures`, and helper `:functions`."
  [spec]
  (let [inputs-by-name (into {} (map (fn [e] [(:name e) e])) (:inputs spec))
        constants-by-name (into {} (map (fn [e] [(:name e) e])) (:constants spec))
        fields-by-name (into {} (map (fn [e] [(:name e) e])) (:fields spec))
        textures-by-name (into {} (map (fn [e] [(:name e) e])) (:textures spec))
        add-short (fn [idx kind entries]
                    (reduce (fn [m e]
                              (let [kw (:name e)
                                    short-k (normalize-ident (name kw))
                                    full-k (str (namespace kw) "/" (name kw))
                                    rec {:kind kind :name kw}]
                                (-> m
                                    (update full-k (fnil conj #{}) rec)
                                    (update short-k (fnil conj #{}) rec))))
                            idx
                            entries))
        short-index (-> {}
                        (add-short :param (:inputs spec))
                        (add-short :constant (:constants spec))
                        (add-short :field (:fields spec))
                        (add-short :texture (:textures spec)))]
    {:inputs-by-name inputs-by-name
     :constants-by-name constants-by-name
     :fields-by-name fields-by-name
     :textures-by-name textures-by-name
     :short-index short-index}))


(defn- classify-qualified-name
  [ctx kw]
  (cond
    (contains? (:inputs-by-name ctx) kw) {:kind :param :name kw}
    (contains? (:constants-by-name ctx) kw) {:kind :constant :name kw}
    (contains? (:fields-by-name ctx) kw) {:kind :field :name kw}
    (contains? (:textures-by-name ctx) kw) {:kind :texture :name kw}
    (contains? (:helper-defs ctx) kw) {:kind :helper :name kw}
    (contains? (:predeclared-functions ctx) kw) {:kind :helper :name kw}
    :else nil))


(defn- resolve-external-name
  "Resolve an external source identifier string `s` against `:param-map` and
   declared interface descriptors. Returns `{:kind :param|:constant|:field|:texture|:helper :name kw}`
   or nil if unresolved; throws refusal on ambiguous short name."
  [ctx s path]
  (let [pm (:param-map ctx)
        norm-s (normalize-ident s)
        mapped (or (get pm s) (get pm norm-s))]
    (if mapped
      (or (classify-qualified-name ctx mapped)
          (refuse! :unbound-variable path
                   (str "Mapped identifier " s " -> " mapped " is not declared in shader specification")
                   {:name s :mapped mapped}))
      (let [hits (or (get (:short-index ctx) s)
                     (get (:short-index ctx) norm-s))]
        (cond
          (and hits (= 1 (count hits))) (first hits)
          (and hits (> (count hits) 1))
          (refuse! :ambiguous-identifier path
                   (str "Identifier '" s "' matches multiple declared shader bindings; disambiguate via :param-map")
                   {:name s :candidates (vec (sort-by str (map :name hits)))})
          :else
          ;; Check helper functions declared in the same Yin uAST module
          (when-let [hkw (or (get (:helper-by-source-name ctx) s)
                             (get (:helper-by-source-name ctx) norm-s))]
            {:kind :helper :name hkw}))))))


(defn- qualify-helper-name
  [spec raw-name]
  (let [pm (:param-map spec)
        norm-s (normalize-ident raw-name)]
    (or (get pm raw-name)
        (get pm norm-s)
        (keyword (namespace (:id spec)) norm-s))))


(defn- qualify-helper-param
  [spec helper-kw raw-param]
  (let [pm (:param-map spec)
        norm-s (normalize-ident raw-param)]
    (or (get pm raw-param)
        (get pm norm-s)
        (keyword (or (namespace helper-kw) (namespace (:id spec))) norm-s))))


;; =============================================================================
;; Pattern Recognizers for Yin Universal AST (Clojure & Python Frontends)
;; =============================================================================

(defn- immediate-let?
  "True for `((fn [x] body) init)` — Clojure `let` / `do` and Python `u/let1` / `u/then`."
  [node]
  (and (plain-map? node)
       (= :application (:type node))
       (plain-map? (:operator node))
       (= :lambda (:type (:operator node)))
       (vector? (:params (:operator node)))
       (= (count (:params (:operator node))) (count (app-operands node)))))


(defn- discard-param?
  [sym]
  (and (symbol? sym)
       (or (= '_ sym) (= '%_ sym) (str/starts-with? (name sym) "%_"))))


(defn- self-applying-loop-combinator?
  "Detect unbounded loop lowerings from BOTH Clojure `loop`/`recur`
   (`((fn [dsg__loop0] (dsg__loop0 dsg__loop0 ...)) (fn [dsg__loop0 ...] ...))`)
   and Python `while` / `for`
   (`((fn [%w20] (%w20 %w20 ...)) (fn [%w20 ...] ...))`)."
  [node]
  (when (and (immediate-let? node) (= 1 (count (app-operands node))))
    (let [lam (:operator node)
          bind-sym (first (:params lam))
          init (first (app-operands node))
          body (:body lam)]
      (and (symbol? bind-sym)
           (plain-map? init)
           (= :lambda (:type init))
           (vector? (:params init))
           (pos? (count (:params init)))
           (= bind-sym (first (:params init)))
           (= :application (:type body))
           (= bind-sym (var-node-name (:operator body)))
           (pos? (count (app-operands body)))
           (= bind-sym (var-node-name (first (app-operands body))))))))


(defn- unpack-py-vconj-args
  "Unpack Python argument vector built by nested `(py/vconj ... (py/vconj [] a0) a1)`
   into a flat vector of argument AST nodes with their paths, or nil."
  [node path]
  (cond
    (and (plain-map? node) (= :literal (:type node)) (= [] (:value node)))
    []

    (and (plain-map? node)
         (= :application (:type node))
         (contains? #{'py/vconj 'clj.py/vconj} (app-op-sym node))
         (= 2 (count (app-operands node))))
    (when-let [prefix (unpack-py-vconj-args (nth (app-operands node) 0) (conj path :operands 0))]
      (conj prefix [(nth (app-operands node) 1) (conj path :operands 1)]))

    :else nil))


(defn- py-global-get-name
  "Extract the identifier string ONLY from a complete canonical Python
   global-read wrapper (P1-3):
   - `(py/global-get %globals {:py/str \"foo\"})`
   - `(clj.py/global-get %globals \"foo\")`
   Returns nil if operand 0 is not `%globals` or operand 1 is not the canonical
   string literal for that hook family."
  [node]
  (when (and (plain-map? node)
             (= :application (:type node))
             (= 2 (count (app-operands node))))
    (let [op (app-op-sym node)
          [g-node k-node] (app-operands node)]
      (when (and (contains? #{'py/global-get 'clj.py/global-get} op)
                 (= '%globals (var-node-name g-node)))
        (py-strict-str-literal k-node (= 'py/global-get op))))))


(defn- py-local-get-sym
  "Extract the local symbol ONLY from a complete canonical Python local-read
   wrapper (P1-3):
   - `(py/local-get sym {:py/str \"sym\"})`
   - `(clj.py/local-get sym \"sym\")`
   where `sym` is a declared local cell in `env` and operand 1's literal text
   matches `(name sym)`. Returns nil for any non-canonical or forged call."
  ([node] (py-local-get-sym node nil))
  ([node env]
   (when (and (plain-map? node)
              (= :application (:type node))
              (= 2 (count (app-operands node))))
     (let [op (app-op-sym node)
           [sym-node k-node] (app-operands node)
           sym (var-node-name sym-node)
           k-str (when (contains? #{'py/local-get 'clj.py/local-get} op)
                   (py-strict-str-literal k-node (= 'py/local-get op)))]
       (when (and sym
                  (= k-str (name sym))
                  (or (nil? env) (contains? (:local-cells env) sym)))
         sym)))))


(defn- py-truthy-inner
  "Unwrap `(py/truthy x)` / `(clj.py/truthy x)` to `[x path']`, else nil."
  [node path]
  (when (and (plain-map? node)
             (= :application (:type node))
             (contains? #{'py/truthy 'clj.py/truthy} (app-op-sym node))
             (= 1 (count (app-operands node))))
    [(first (app-operands node)) (conj path :operands 0)]))


(defn- py-short-circuit-bool
  "Detect Python `a and b` / `a or b` lowered by `fold-bool`:
   `((fn [%t] (if (py/truthy %t) b %t)) a)` -> `[:and a b]`
   `((fn [%t] (if (py/truthy %t) %t b)) a)` -> `[:or a b]`."
  [node path]
  (when (and (immediate-let? node) (= 1 (count (app-operands node))))
    (let [lam (:operator node)
          tsym (first (:params lam))
          init (first (app-operands node))
          body (:body lam)]
      (when (and (symbol? tsym)
                 (plain-map? body)
                 (= :if (:type body)))
        (let [test-inner (or (first (py-truthy-inner (:test body) (conj path :operator :body :test)))
                             (:test body))]
          (when (= tsym (var-node-name test-inner))
            (cond
              (= tsym (var-node-name (:alternate body)))
              {:op :and
               :lhs init :lhs-path (conj path :operands 0)
               :rhs (:consequent body) :rhs-path (conj path :operator :body :consequent)}

              (= tsym (var-node-name (:consequent body)))
              {:op :or
               :lhs init :lhs-path (conj path :operands 0)
               :rhs (:alternate body) :rhs-path (conj path :operator :body :alternate)}

              :else nil)))))))


(defn- py-make-function-info
  "Inspect a `(py/make-function name spec defaults kwdefaults (fn [%args] body))`
   or `clj.py/make-fn` node. Returns structured descriptor map or nil."
  [node path]
  (when (and (plain-map? node)
             (= :application (:type node))
             (contains? #{'py/make-function 'clj.py/make-fn} (app-op-sym node))
             (= 5 (count (app-operands node))))
    (let [[name-node spec-node defs-node kwdefs-node code-node] (app-operands node)
          fname (when (and (plain-map? name-node) (= :literal (:type name-node)))
                  (:value name-node))
          fspec (when (and (plain-map? spec-node) (= :literal (:type spec-node)))
                  (:value spec-node))
          has-defaults? (not (and (plain-map? defs-node) (= :literal (:type defs-node)) (= [] (:value defs-node))))
          has-kwdefaults? (not (and (plain-map? kwdefs-node) (= :literal (:type kwdefs-node)) (= [] (:value kwdefs-node))))
          has-extra-spec? (or (:star? fspec) (:kwstar? fspec) (seq (:kwonly fspec)))]
      {:fname fname
       :params (when (and (plain-map? fspec) (vector? (:params fspec))) (:params fspec))
       :has-defaults? has-defaults?
       :has-kwdefaults? has-kwdefaults?
       :has-extra-spec? has-extra-spec?
       :code code-node
       :code-path (conj path :operands 4)})))


(defn- canonical-py-arg-node?
  "True iff `node` is `(py/arg args-sym idx)` or `(clj.py/arg args-sym idx)`
   (P1-3)."
  [node args-sym idx]
  (and (plain-map? node)
       (= :application (:type node))
       (contains? #{'py/arg 'clj.py/arg} (app-op-sym node))
       (= 2 (count (app-operands node)))
       (= args-sym (var-node-name (nth (app-operands node) 0)))
       (let [idx-n (nth (app-operands node) 1)]
         (and (plain-map? idx-n)
              (= :literal (:type idx-n))
              (= idx (:value idx-n))))))


(defn- canonical-py-cell-init?
  "Validate the complete canonical `cell/new` initializer shape for Python
   function entry (P1-3):
   - Parameter `i` (`i < n-params`): `(cell/new (py/arg %args i))`
   - Local `i` (`i >= n-params`): `(cell/new :py/unbound)` or `(cell/new :clj/unbound)`."
  [op args-sym i n-params]
  (and (plain-map? op)
       (= :application (:type op))
       (= 'cell/new (app-op-sym op))
       (= 1 (count (app-operands op)))
       (let [arg (first (app-operands op))]
         (if (< i n-params)
           (canonical-py-arg-node? arg args-sym i)
           (and (plain-map? arg)
                (= :literal (:type arg))
                (contains? #{:py/unbound :clj/unbound} (:value arg)))))))


(defn- unpack-py-function-code
  "Unpack the `(fn [%args] ((fn [p0 ... l0 ...] body) (cell/new (py/arg %args 0)) ... (cell/new :py/unbound) ...))`
   body emitted by `yang.python.antlr.lower/function-value`, validating the
   complete canonical shape of every `cell/new` initializer (P1-3)."
  [code-node code-path param-names]
  (when-not (and (plain-map? code-node) (= :lambda (:type code-node))
                 (= 1 (count (:params code-node)))
                 (symbol? (first (:params code-node))))
    (refuse! :unsupported-closure code-path
             "Malformed Python function code body"))
  (let [args-sym (first (:params code-node))
        inner (:body code-node)
        inner-path (conj code-path :body)
        n-params (count param-names)]
    (if (and (immediate-let? inner)
             (let [ops (app-operands inner)]
               (and (>= (count ops) n-params)
                    (every? (fn [i]
                              (canonical-py-cell-init? (nth ops i) args-sym i n-params))
                            (range (count ops))))))
      (let [all-syms (:params (:operator inner))
            param-syms (vec (take n-params all-syms))
            local-syms (vec (drop n-params all-syms))
            body (:body (:operator inner))
            body-path (conj inner-path :operator :body)]
        {:param-syms param-syms
         :local-syms local-syms
         :body body
         :body-path body-path})
      (if (zero? n-params)
        {:param-syms []
         :local-syms []
         :body inner
         :body-path inner-path}
        (refuse! :unsupported-effect inner-path
                 "Non-canonical Python function cell initialization")))))


;; =============================================================================
;; Top-Level Program Extraction (Clojure & Python Modules)
;; =============================================================================

(def ^:private canonical-ambient-projections
  "Pinned local mirror of `yang.python.antlr.contract/clojure-projections`
   (the exact ambient lookup table the clojure-profile frontend bakes into its
   `ambient-resolver`): alias -> {:module :export :kind}. Every contract entry
   is a `:cell-accessor`, which `yang.python.antlr.lower/projection-value`
   emits as a zero-argument application of `(symbol (str module) (name export))`.
   Mirrored here because this Layer 3 pass must not import any `yang.*`
   namespace (Gate 4); if the frontend table changes, re-pin this mirror."
  {"ex_info" {:module 'clj.py :export 'ex-info :kind :cell-accessor}
   "identity" {:module 'clojure.core :export 'identity :kind :cell-accessor}
   "inc" {:module 'clojure.core :export 'inc :kind :cell-accessor}
   "dec" {:module 'clojure.core :export 'dec :kind :cell-accessor}
   "str" {:module 'clojure.core :export 'str :kind :cell-accessor}
   "count" {:module 'clojure.core :export 'count :kind :cell-accessor}
   "first" {:module 'clojure.core :export 'first :kind :cell-accessor}
   "rest" {:module 'clojure.core :export 'rest :kind :cell-accessor}
   "second" {:module 'clojure.core :export 'second :kind :cell-accessor}
   "cons" {:module 'clojure.core :export 'cons :kind :cell-accessor}
   "conj" {:module 'clojure.core :export 'conj :kind :cell-accessor}
   "assoc" {:module 'clojure.core :export 'assoc :kind :cell-accessor}
   "assoc_in" {:module 'clojure.core :export 'assoc-in :kind :cell-accessor}
   "get" {:module 'clojure.core :export 'get :kind :cell-accessor}
   "get_in" {:module 'clojure.core :export 'get-in :kind :cell-accessor}
   "update" {:module 'clojure.core :export 'update :kind :cell-accessor}
   "update_in" {:module 'clojure.core :export 'update-in :kind :cell-accessor}
   "map" {:module 'clojure.core :export 'map :kind :cell-accessor}
   "filter" {:module 'clojure.core :export 'filter :kind :cell-accessor}
   "reduce" {:module 'clojure.core :export 'reduce :kind :cell-accessor}
   "into" {:module 'clojure.core :export 'into :kind :cell-accessor}
   "keys" {:module 'clojure.core :export 'keys :kind :cell-accessor}
   "vals" {:module 'clojure.core :export 'vals :kind :cell-accessor}
   "merge" {:module 'clojure.core :export 'merge :kind :cell-accessor}
   "is_empty" {:module 'clojure.core :export 'empty? :kind :cell-accessor}
   "is_nil" {:module 'clojure.core :export 'nil? :kind :cell-accessor}
   "is_map" {:module 'clojure.core :export 'map? :kind :cell-accessor}
   "is_vector" {:module 'clojure.core :export 'vector? :kind :cell-accessor}
   "is_set" {:module 'clojure.core :export 'set? :kind :cell-accessor}})


(defn- canonical-ambient-projection?
  "True ONLY for the exact canonical ambient projection for `alias` under the
   pinned `canonical-ambient-projections` mirror of
   `yang.python.antlr.contract/clojure-projections`: every contract entry is a
   `:cell-accessor`, emitted by `yang.python.antlr.lower/projection-value` as a
   zero-argument `:application` of the target symbol
   `(symbol (str module) (name export))` (alias \"identity\" ->
   `(clojure.core/identity)`, \"ex_info\" -> `(clj.py/ex-info)`).
   Arbitrary qualified calls (`(clojure.core/println)`, `(clojure.core/rand)`),
   bare variables, mismatched alias/target pairs, and malformed applications
   whose `:operands` is not an explicit empty vector are forgeries (P1-3, R4/R5)."
  [alias v]
  (when-let [{:keys [module export kind]} (get canonical-ambient-projections alias)]
    (let [target (symbol (str module) (name export))]
      (case kind
        :cell-accessor
        (and (plain-map? v)
             (= :application (:type v))
             (let [op (:operator v)]
               (and (plain-map? op)
                    (= :variable (:type op))
                    (= target (:name op))
                    ;; R5 P1-1: never coerce non-vector `:operands` to `[]` —
                    ;; an explicitly empty vector is required.
                    (vector? (:operands v))
                    (empty? (:operands v)))))
        ;; Non-accessor projections lower as bare variables
        ;; (`(u/v target)`); no current contract entry uses this arm.
        (and (plain-map? v)
             (= :variable (:type v))
             (= target (:name v)))))))


(defn- canonical-ambient-resolver-body?
  "Validate the exact pure shape emitted by `yang.python.antlr.lower/ambient-resolver`:
   `{}` or nested `(if (= %ambient-name \"alias\") (assoc {} :value <canonical-projection>) <alt>)`
   (P1-3). Each branch's alias must have a contract entry AND the projection
   value must be that entry's exact target — arbitrary qualified applications
   (`(println)`, `(rand)`, `(clojure.core/println)`) and mismatched alias/target
   pairs are NOT accepted (R3/R4)."
  [node param-sym]
  (cond
    (and (plain-map? node) (= :literal (:type node)) (= {} (:value node)))
    true

    (and (plain-map? node) (= :if (:type node)))
    (let [t (:test node)
          c (:consequent node)
          a (:alternate node)
          alias (when (and (plain-map? t) (= :application (:type t))
                           (= '= (app-op-sym t)) (= 2 (count (app-operands t)))
                           (= param-sym (var-node-name (nth (app-operands t) 0))))
                  (let [s (nth (app-operands t) 1)]
                    (when (and (plain-map? s) (= :literal (:type s)) (string? (:value s)))
                      (:value s))))
          cons-ok? (and (some? alias)
                        (plain-map? c) (= :application (:type c))
                        (= 'assoc (app-op-sym c)) (= 3 (count (app-operands c)))
                        (let [[m k v] (app-operands c)]
                          (and (plain-map? m) (= :literal (:type m)) (= {} (:value m))
                               (plain-map? k) (= :literal (:type k)) (= :value (:value k))
                               (canonical-ambient-projection? alias v))))]
      (and (some? alias) cons-ok? (canonical-ambient-resolver-body? a param-sym)))

    :else false))


(defn- canonical-ambient-resolver?
  [node]
  (and (plain-map? node)
       (= :lambda (:type node))
       (= ['%ambient-name] (:params node))
       (canonical-ambient-resolver-body? (:body node) '%ambient-name)))


(defn- noncanonical-ambient-projections
  "Walk a `%ambient-name` resolver lambda body matching the canonical
   `yang.python.antlr.lower/ambient-resolver` skeleton (`{}` or nested
   `(if (= %ambient-name \"alias\") (assoc {} :value <projection>) <alt>)`) and
   return the ordered vector of `[offending-projection-node path]` pairs for
   every projection value that is NOT the contract entry's exact canonical
   projection for its alias (P1-3, R3/R4). Returns nil when the node does not
   match the resolver skeleton at all."
  [node param-sym path]
  (loop [cur node
         cur-path path
         acc []]
    (cond
      (and (plain-map? cur) (= :literal (:type cur)) (= {} (:value cur)))
      (when (seq acc) acc)

      (and (plain-map? cur) (= :if (:type cur)))
      (let [t (:test cur)
            c (:consequent cur)
            a (:alternate cur)
            alias (when (and (plain-map? t) (= :application (:type t))
                             (= '= (app-op-sym t)) (= 2 (count (app-operands t)))
                             (= param-sym (var-node-name (nth (app-operands t) 0))))
                    (let [s (nth (app-operands t) 1)]
                      (when (and (plain-map? s) (= :literal (:type s)) (string? (:value s)))
                        (:value s))))
            cons-ok? (and (plain-map? c) (= :application (:type c))
                          (= 'assoc (app-op-sym c)) (= 3 (count (app-operands c)))
                          (let [[m k] (app-operands c)]
                            (and (plain-map? m) (= :literal (:type m)) (= {} (:value m))
                                 (plain-map? k) (= :literal (:type k)) (= :value (:value k)))))]
        (if (and (some? alias) cons-ok?)
          (let [v (nth (app-operands c) 2)
                v-path (conj cur-path :consequent :operands 2)]
            (recur a
                   (conj cur-path :alternate)
                   (if (canonical-ambient-projection? alias v) acc (conj acc [v v-path]))))
          nil))

      :else nil)))


(defn- canonical-run-main-body-fn?
  [node]
  (and (plain-map? node)
       (= :lambda (:type node))
       (= ['%globals '%globals-fn] (:params node))))


(defn- unwrap-run-main
  "Validate and unwrap ONLY exact canonical Python `run-main` wrappers (P1-3):
   - `(py/run-main (fn [%globals %globals-fn] body))` (arity 1)
   - `(clj.py/run-main (fn [%globals %globals-fn] body) <canonical-ambient-resolver>)` (arity 2)
   For any non-canonical `py/run-main` or `clj.py/run-main`, returns
   `{:invalid-run-main {:op op :operands ops :path path}}` so the caller validates
   every offending operand at its exact `:node-path` before refusing."
  [node path]
  (let [op (app-op-sym node)
        ops (app-operands node)]
    (cond
      (= 'py/run-main op)
      (if (and (= 1 (count ops)) (canonical-run-main-body-fn? (first ops)))
        {:node (:body (first ops)) :path (conj path :operands 0 :body)}
        {:invalid-run-main {:op op :operands ops :path path}})

      (= 'clj.py/run-main op)
      (if (and (= 2 (count ops))
               (canonical-run-main-body-fn? (nth ops 0))
               (canonical-ambient-resolver? (nth ops 1)))
        {:node (:body (nth ops 0)) :path (conj path :operands 0 :body)}
        {:invalid-run-main {:op op :operands ops :path path}})

      :else
      {:node node :path path})))


(defn- flatten-discard-seq
  "Flatten arbitrary left-nested (Python `u/seq-nodes`) OR right-nested
   (Clojure `compile-do`) discarding `((fn [%_] body) init)` sequences into an
   ordered left-to-right vector of `[stmt path]` pairs."
  [node path]
  (if (and (immediate-let? node)
           (= 1 (count (app-operands node)))
           (discard-param? (first (:params (:operator node)))))
    (into (flatten-discard-seq (first (app-operands node)) (conj path :operands 0))
          (flatten-discard-seq (:body (:operator node)) (conj path :operator :body)))
    [[node path]]))


(defn- extract-top-level-fn
  "Recognize a top-level function definition:
   - Clojure `defn`: `(yin/def sym (fn [params] body))`
   - Python `def`: `(py/global-set %globals {:py/str \"name\"} (py/make-function ...))`
   Returns `{:kind :clj-fn|:py-fn :source-name str ...}` or nil."
  [stmt path]
  (let [op (app-op-sym stmt)
        ops (app-operands stmt)]
    (cond
      ;; Clojure defn -> (yin/def sym (fn [params] body))
      (and (= 'yin/def op) (= 2 (count ops)))
      (let [[name-node rhs] ops
            sym (when (and (plain-map? name-node) (= :literal (:type name-node))
                           (symbol? (:value name-node)))
                  (:value name-node))]
        (if (and sym (plain-map? rhs) (= :lambda (:type rhs)) (vector? (:params rhs)))
          {:kind :clj-fn
           :source-name (name sym)
           :params (mapv name (:params rhs))
           :param-syms (:params rhs)
           :body (:body rhs)
           :body-path (conj path :operands 1 :body)
           :path path}
          (refuse! :unsupported-effect path
                   "yin/def is only permitted for top-level pure function definitions")))

      ;; Python def -> (py/global-set %globals {:py/str "name"} (py/make-function ...))
      (and (contains? #{'py/global-set 'clj.py/global-set} op) (= 3 (count ops)))
      (let [[g-node key-node rhs] ops
            nm (when (= '%globals (var-node-name g-node))
                 (py-strict-str-literal key-node (= 'py/global-set op)))
            finfo (when nm (py-make-function-info rhs (conj path :operands 2)))]
        (when (and nm finfo)
          (cond
            (= "<lambda>" (:fname finfo))
            (refuse! :unsupported-closure (conj path :operands 2)
                     "First-class lambda closures are not supported in restricted shaders")

            (or (:has-defaults? finfo) (:has-kwdefaults? finfo) (:has-extra-spec? finfo)
                (nil? (:params finfo)))
            (refuse! :unsupported-closure (conj path :operands 2)
                     "Functions with default, variadic, or keyword-only parameters are not supported")

            :else
            (let [unpacked (unpack-py-function-code (:code finfo) (:code-path finfo) (:params finfo))]
              {:kind :py-fn
               :source-name nm
               :params (:params finfo)
               :param-syms (:param-syms unpacked)
               :local-syms (:local-syms unpacked)
               :body (:body unpacked)
               :body-path (:body-path unpacked)
               :path path}))))

      :else nil)))


(defn- extract-py-top-assign
  "Recognize top-level Python pure binding `(py/global-set %globals {:py/str \"t\"} rhs)`
   when `rhs` is NOT a function, validating canonical `%globals` & string key (P1-3)."
  [stmt path]
  (let [op (app-op-sym stmt)
        ops (app-operands stmt)]
    (when (and (contains? #{'py/global-set 'clj.py/global-set} op) (= 3 (count ops)))
      (let [[g-node key-node rhs] ops
            nm (when (= '%globals (var-node-name g-node))
                 (py-strict-str-literal key-node (= 'py/global-set op)))]
        (when (and nm (nil? (py-make-function-info rhs (conj path :operands 2))))
          {:name nm :rhs rhs :rhs-path (conj path :operands 2) :path path})))))


;; =============================================================================
;; Expression Lowering (Canonical Yin uAST -> Restricted dao.postgraphics.uast)
;; =============================================================================

(declare lower-expr lower-py-stmts)


(defn- coerce-literal-node
  "Create a restricted `:literal` UAST node from a raw literal value and optional
   `expected-type` hint, ensuring deterministic cross-frontend normalization."
  [ctx v expected-type path]
  (charge-uast-node! ctx path)
  (let [raw-float (py-float-literal v)
        is-py-float? (some? raw-float)
        val (if is-py-float? raw-float v)]
    (cond
      (boolean? val)
      {:type :literal :value val :value-type :bool}

      ;; Explicit float carriers (`{:py/float x}` or Jing `Float64`) are ALWAYS :f32
      ;; on every host, including JS where bare numbers cannot distinguish 1 vs 1.0.
      (or is-py-float? (cbor/float64? val))
      (let [d (to-double val)]
        (when-not (hfloat/finite? d)
          (refuse! :nonfinite-number path "Nonfinite floating-point literal"))
        {:type :literal :value d :value-type :f32})

      ;; Check `exact-integer?` BEFORE `host-float?` because on CLJS `host-float?`
      ;; is `(number? x)` and returns true for integer numbers like 3 or 2.
      (integer/exact-integer? val)
      (cond
        (= :f32 expected-type)
        {:type :literal :value (to-double val) :value-type :f32}

        (= :u32 expected-type)
        (if (<= 0 val 4294967295)
          {:type :literal :value val :value-type :u32}
          (refuse! :literal-out-of-range path
                   "Integer literal out of :u32 bounds [0, 4294967295]"
                   {:value val}))

        (<= -2147483648 val 2147483647)
        {:type :literal :value val :value-type :i32}

        :else
        (refuse! :literal-out-of-range path
                 "Integer literal out of :i32 bounds [-2147483648, 2147483647]"
                 {:value val}))

      (integer/host-float? val)
      (let [d (to-double val)]
        (when-not (hfloat/finite? d)
          (refuse! :nonfinite-number path "Nonfinite floating-point literal"))
        {:type :literal :value d :value-type :f32})

      (or (map? val) (vector? val) (set? val) (list? val) (seq? val))
      (refuse! :unsupported-allocation path
               "Collection literals allocate heap memory and are forbidden in shaders; use vec2/vec3/vec4 or declared constants"
               {:value-kind (cond (map? val) :map (vector? val) :vector (set? val) :set :else :seq)})

      :else
      (refuse! :unsupported-literal path
               "Unsupported literal value in restricted shader subset"
               {:value-type (cond (nil? val) :nil (string? val) :string (keyword? val) :keyword :else :other)}))))


(defn- maybe-retype-literal
  "If `uast-node` is an integer `:literal` (from an untyped source integer) and
   `target-scalar` is `:f32` or `:u32`, coerce its `:value-type` cleanly."
  [uast-node target-scalar path]
  (if (and (plain-map? uast-node)
           (= :literal (:type uast-node))
           (= :i32 (:value-type uast-node))
           (integer/exact-integer? (:value uast-node))
           (contains? #{:f32 :u32} target-scalar))
    (case target-scalar
      :f32 {:type :literal :value (to-double (:value uast-node)) :value-type :f32}
      :u32 (if (<= 0 (:value uast-node) 4294967295)
             {:type :literal :value (:value uast-node) :value-type :u32}
             (refuse! :literal-out-of-range path
                      "Negative integer literal cannot coerce to :u32"
                      {:value (:value uast-node)})))
    uast-node))


(defn- resolve-var-node
  "Resolve a source variable (symbol or string) to a restricted UAST node.
   When `ctx` carries a `:param-reads` volatile (module-level helper lowering,
   R3 P1-2), every resolution to an external INPUT param is recorded as
   `[input-kw path]` — helper bodies are inlined with only their own params in
   scope, so a baked-in module-input read is structurally inadmissible.
   When `ctx` carries a `:constant-reads` volatile (R4 P1-2), every resolution
   to a declared CONSTANT is recorded as `[source-name constant-kw path]` so a
   later module assignment shadowing that name can be detected and refused."
  [ctx env var-sym-or-str path]
  (let [s (sym->str var-sym-or-str)
        local-entry (or (when (symbol? var-sym-or-str) (get (:locals env) var-sym-or-str))
                        (get (:locals env) (symbol s)))]
    (cond
      (= :unbound local-entry)
      (refuse! :unbound-variable path
               (str "Local variable '" s "' read before assignment")
               {:name s})

      (some? local-entry)
      (charge-substituted-node! ctx local-entry path)

      :else
      (let [ext (resolve-external-name ctx s path)]
        (case (:kind ext)
          :param (do (when-let [reads (:param-reads ctx)]
                       (vswap! reads conj [(:name ext) path]))
                     (charge-uast-node! ctx path)
                     {:type :param :name (:name ext)})
          :constant (do (when-let [reads (:constant-reads ctx)]
                          (vswap! reads conj [s (:name ext) path]))
                        (charge-uast-node! ctx path)
                        {:type :constant :name (:name ext)})
          :helper (refuse! :unsupported-closure path
                           (str "Function '" s "' cannot be used as a first-class value")
                           {:name s})
          :field (refuse! :invalid-field-use path
                          (str "Field '" s "' must be indexed via read/getitem or folded")
                          {:name s})
          :texture (refuse! :invalid-texture-use path
                            (str "Texture '" s "' must be sampled via sample")
                            {:name s})
          (refuse! :unbound-variable path
                   (str "Unbound identifier '" s "' in restricted shader")
                   {:name s}))))))


(defn- resolve-field-target
  [ctx env node path]
  (let [nm (or (when-let [s (var-node-name node)] (sym->str s))
               (py-global-get-name node)
               (when-let [ls (py-local-get-sym node env)] (sym->str ls)))]
    (when nm
      (let [ext (resolve-external-name ctx nm path)]
        (when (= :field (:kind ext))
          (:name ext))))))


(defn- resolve-texture-target
  [ctx env node path]
  (let [nm (or (when-let [s (var-node-name node)] (sym->str s))
               (py-global-get-name node)
               (when-let [ls (py-local-get-sym node env)] (sym->str ls)))]
    (when nm
      (let [ext (resolve-external-name ctx nm path)]
        (when (= :texture (:kind ext))
          (:name ext))))))


(defn- lower-fold-combiner
  "Lower the restricted inline combiner `(fn [acc elem idx] body)` or
   `lambda acc, elem, idx: body` inside a `fold` call without allowing it to
   escape as a closure."
  [ctx env combiner-node combiner-path field-kw acc-type]
  (let [field-type (get-in ctx [:fields-by-name field-kw :type])
        [param-syms body body-path]
        (cond
          (and (plain-map? combiner-node) (= :lambda (:type combiner-node)))
          [(:params combiner-node) (:body combiner-node) (conj combiner-path :body)]

          (some? (py-make-function-info combiner-node combiner-path))
          (let [finfo (py-make-function-info combiner-node combiner-path)]
            (when (or (:has-defaults? finfo) (:has-kwdefaults? finfo) (:has-extra-spec? finfo)
                      (nil? (:params finfo)))
              (refuse! :invalid-fold combiner-path
                       "fold combiner lambda must take exactly 3 plain positional parameters [acc elem idx]"))
            (let [u (unpack-py-function-code (:code finfo) (:code-path finfo) (:params finfo))]
              [(:param-syms u) (:body u) (:body-path u)]))

          :else
          (refuse! :invalid-fold combiner-path
                   "fold 4th argument must be an inline 3-argument combiner function (fn [acc elem idx] ...)"))]
    (when-not (and (vector? param-syms) (= 3 (count param-syms)) (every? symbol? param-syms))
      (refuse! :invalid-fold combiner-path
               "fold combiner must take exactly 3 parameters [acc elem idx]"
               {:arity (if (vector? param-syms) (count param-syms) nil)}))
    (let [[acc-sym elem-sym idx-sym] param-syms
          env' (-> env
                   (update :locals assoc
                           acc-sym {:type :fold/acc}
                           elem-sym {:type :fold/element}
                           idx-sym {:type :fold/index})
                   (update :local-cells (fnil into #{}) [acc-sym elem-sym idx-sym])
                   (assoc :fold-acc-type acc-type
                          :fold-elem-type field-type))]
      (lower-expr ctx env' body acc-type body-path))))


(defn- promote-to-f32
  "Promote an integer literal or integer scalar UAST expression to `:f32`
   (used by Python true division `/` and mixed-mode `//`, P1-4)."
  [ctx env node path]
  (let [t (infer-uast-type node ctx env)]
    (cond
      (and (plain-map? node) (= :literal (:type node))
           (contains? #{:i32 :u32} (:value-type node))
           (integer/exact-integer? (:value node)))
      {:type :literal :value (to-double (:value node)) :value-type :f32}

      (contains? #{:i32 :u32} t)
      (do (charge-uast-node! ctx path)
          {:type :call :op :f32 :args [node]})

      :else node)))


(defn- compiler-hook-op?
  "True for namespaced compiler-emitted hooks (`py/*`, `clj.py/*`, `cell/*`,
   `yin/*`, `clj/*`, `dao.stream*`) that cannot be shadowed by user locals."
  [op-name]
  (str/includes? op-name "/"))


(defn- resolve-user-helper
  "Look up a user-declared helper or entry function by source name BEFORE
   builtin dispatch (P1-1)."
  [ctx op-name norm-op]
  (or (get (:helper-by-source-name ctx) op-name)
      (get (:helper-by-source-name ctx) norm-op)
      (when-let [mapped (or (get (:param-map ctx) op-name)
                            (get (:param-map ctx) norm-op))]
        (when (or (contains? (:helper-defs ctx) mapped)
                  (contains? (:predeclared-functions ctx) mapped))
          mapped))))


(defn- lower-call-by-name
  "Lower a direct function/primitive call `op-name` with `arg-entries` = `[[arg-node arg-path] ...]`.
   Resolves lexical bindings and user-declared functions BEFORE builtin
   dispatch so shadowing a builtin name (e.g. `abs`) cannot bypass lexical
   closure or recursion checks (P1-1)."
  [ctx env op-name arg-entries expected-type path]
  (let [argc (count arg-entries)
        norm-op (normalize-ident op-name)
        hook? (compiler-hook-op? op-name)
        local-bound? (and (not hook?)
                          (contains? (:locals env) (symbol op-name)))
        user-helper (when (and (not hook?) (not local-bound?))
                      (resolve-user-helper ctx op-name norm-op))]
    (cond
      ;; 0a. Lexical local binding in operator position -> NEVER shadow into builtin! (P1-1)
      local-bound?
      (refuse! :unsupported-closure path
               (str "Indirect invocation of local variable '" op-name "' is forbidden")
               {:name op-name})

      ;; 0b. Declared user function / entry function -> resolve BEFORE builtins! (P1-1)
      (some? user-helper)
      (do
        (when (contains? (:call-stack ctx) user-helper)
          (refuse! :unsupported-recursion path
                   (str "Recursive call to '" (name user-helper) "' is forbidden in restricted shaders")
                   {:function user-helper :call-stack (conj (:call-stack-vec ctx) user-helper)}))
        (when-let [v-calls (:invoked-helpers ctx)]
          (vswap! v-calls conj [user-helper path]))
        (let [lowered-args (mapv (fn [[a ap]] (lower-expr ctx env a nil ap)) arg-entries)]
          (charge-uast-node! ctx path)
          {:type :invoke :name user-helper :args lowered-args}))

      ;; 1. Unbounded loops
      (contains? loop-op-names op-name)
      (refuse! :unsupported-unbounded-loop path
               (str "Unbounded loop/iteration construct '" op-name "' is forbidden in restricted shaders")
               {:op op-name})

      ;; 2. Host effects / IO / mutation
      (contains? effect-op-names op-name)
      (refuse! :unsupported-effect path
               (str "Host effect or mutation '" op-name "' is forbidden in restricted shaders")
               {:op op-name})

      ;; 3. Heap allocations
      (contains? allocation-op-names op-name)
      (refuse! :unsupported-allocation path
               (str "Heap allocation constructor '" op-name "' is forbidden in restricted shaders")
               {:op op-name})

      ;; 4. Unary Python `+x` -> `x`
      (contains? #{"py/pos" "clj.py/pos"} op-name)
      (if (= 1 argc)
        (let [[a ap] (first arg-entries)]
          (lower-expr ctx env a expected-type ap))
        (refuse! :invalid-arity path "Unary + requires 1 argument" {:op op-name :arity argc}))

      ;; 5a. Python true division `/` (`py/truediv`, `clj.py/truediv`): ALWAYS promotes to `:f32` (P1-4)
      (contains? #{"py/truediv" "clj.py/truediv"} op-name)
      (if (not= 2 argc)
        (refuse! :invalid-arity path "truediv requires 2 arguments" {:op op-name :arity argc})
        (let [[[a ap] [b bp]] arg-entries
              la (lower-expr ctx env a :f32 ap)
              lb (lower-expr ctx env b :f32 bp)
              la' (promote-to-f32 ctx env la ap)
              lb' (promote-to-f32 ctx env lb bp)]
          (charge-uast-node! ctx path)
          {:type :call :op :div :args [la' lb']}))

      ;; 5b. Python floor division `//` (`py/floordiv`, `clj.py/floordiv`) (P1-4):
      ;; - `:f32` -> statically refused (`:unsupported-primitive`), because Python
      ;;   floating-point `//` diverges from binary32 `floor(a / b)` (e.g. `1.0 // 0.1`).
      ;; - `:u32` -> `div(a, b)` (already exact floor division for unsigned integers).
      ;; - `:i32` -> overflow-free quotient adjustment:
      ;;     q = div(a, b); r = mod(a, b);
      ;;     if (r != 0 && ((a < 0 && b > 0) || (a > 0 && b < 0))) then q - 1 else q
      (contains? #{"py/floordiv" "clj.py/floordiv"} op-name)
      (if (not= 2 argc)
        (refuse! :invalid-arity path "floordiv requires 2 arguments" {:op op-name :arity argc})
        (let [[[a ap] [b bp]] arg-entries
              ;; Do NOT coerce integer operands to :f32 from outer expected-type:
              ;; Python `int // int` produces an exact integer!
              la (lower-expr ctx env a nil ap)
              lb (lower-expr ctx env b nil bp)
              ta (infer-uast-type la ctx env)
              tb (infer-uast-type lb ctx env)
              sa (when (and ta (not= ::uast/none (uast/component-type ta))) (uast/component-type ta))
              sb (when (and tb (not= ::uast/none (uast/component-type tb))) (uast/component-type tb))
              f32-mode? (or (= :f32 sa) (= :f32 sb))
              u32-mode? (and (not f32-mode?) (or (= :u32 sa) (= :u32 sb)))]
          (cond
            f32-mode?
            (refuse! :unsupported-primitive path
                     "Floating-point floor division '//' is not supported in restricted shaders; use floor(a / b) explicitly"
                     {:op op-name})

            u32-mode?
            (let [la' (maybe-retype-literal la :u32 ap)
                  lb' (maybe-retype-literal lb :u32 bp)]
              (charge-uast-node! ctx path)
              {:type :call :op :div :args [la' lb']})

            :else
            ;; Overflow-free signed `:i32` floor division via quotient adjustment:
            ;; avoids intermediate `a - (a mod b)` overflow on `[-2^31+1, 2^31-1]`.
            (let [zero-i {:type :literal :value 0 :value-type :i32}
                  one-i {:type :literal :value 1 :value-type :i32}
                  q {:type :call :op :div :args [la lb]}
                  r {:type :call :op :mod
                     :args [(charge-substituted-node! ctx la ap)
                            (charge-substituted-node! ctx lb bp)]}
                  a-lt0 {:type :call :op :less
                         :args [(charge-substituted-node! ctx la ap) zero-i]}
                  b-gt0 {:type :call :op :greater
                         :args [(charge-substituted-node! ctx lb bp) zero-i]}
                  a-gt0 {:type :call :op :greater
                         :args [(charge-substituted-node! ctx la ap) zero-i]}
                  b-lt0 {:type :call :op :less
                         :args [(charge-substituted-node! ctx lb bp) zero-i]}
                  opp-signs {:type :call :op :or
                             :args [{:type :call :op :and :args [a-lt0 b-gt0]}
                                    {:type :call :op :and :args [a-gt0 b-lt0]}]}
                  test-expr {:type :call :op :and
                             :args [{:type :call :op :not-equal :args [r zero-i]}
                                    opp-signs]}
                  q-dec {:type :call :op :sub
                         :args [(charge-substituted-node! ctx q path) one-i]}]
              (dotimes [_ 10] (charge-uast-node! ctx path))
              {:type :if
               :test test-expr
               :then q-dec
               :else q}))))

      ;; 6. Vector constructors vec2 / vec3 / vec4 -> :combine
      (contains? #{"vec2" "vec3" "vec4"} op-name)
      (let [want (case op-name "vec2" 2 "vec3" 3 "vec4" 4)
            elem-hint (when (uast/vector-type? expected-type) (nth expected-type 1))]
        (when-not (= want argc)
          (refuse! :invalid-arity path
                   (str op-name " requires exactly " want " scalar arguments")
                   {:op op-name :expected want :actual argc}))
        (let [raw-args (mapv (fn [[a ap]] (lower-expr ctx env a elem-hint ap)) arg-entries)
              inferred-scalar (or elem-hint
                                  (some (fn [n]
                                          (when (and (plain-map? n)
                                                     (not (and (= :literal (:type n)) (= :i32 (:value-type n)))))
                                            (infer-uast-type n ctx env)))
                                        raw-args)
                                  (some #(infer-uast-type % ctx env) raw-args))
              coerced (mapv (fn [n [_ ap]] (maybe-retype-literal n inferred-scalar ap))
                            raw-args arg-entries)]
          (charge-uast-node! ctx path)
          {:type :combine :of coerced}))

      ;; 7. Component access: (.x v) / (component v idx) / (py/getattr v "x")
      (some? (component-index-of op-name))
      (if (not= 1 argc)
        (refuse! :invalid-arity path (str "Component accessor '" op-name "' requires 1 argument") {:op op-name})
        (let [[target tpath] (first arg-entries)
              lt (lower-expr ctx env target nil tpath)]
          (charge-uast-node! ctx path)
          {:type :component :of lt :index (component-index-of op-name)}))

      (contains? #{"py/getattr" "component"} op-name)
      (if (not= 2 argc)
        (refuse! :invalid-arity path (str op-name " requires 2 arguments") {:op op-name})
        (let [[[target tpath] [sel spath]] arg-entries
              idx (cond
                    (and (plain-map? sel) (= :literal (:type sel)) (integer/exact-integer? (:value sel)))
                    (:value sel)
                    (some? (py-str-literal sel))
                    (component-index-of (py-str-literal sel))
                    (and (plain-map? sel) (= :literal (:type sel)) (keyword? (:value sel)))
                    (component-index-of (:value sel))
                    :else nil)]
          (if (and (integer/exact-integer? idx) (<= 0 idx 3))
            (do (charge-uast-node! ctx path)
                {:type :component :of (lower-expr ctx env target nil tpath) :index idx})
            (refuse! :unsupported-attribute spath
                     "Only vector component attributes (.x/.y/.z/.w/.r/.g/.b/.a or index 0..3) are supported"))))

      ;; 8. Indexing / field read: (nth x i) / (py/getitem x i) / (clj.py/get-item x i) / (read f i)
      (contains? #{"nth" "py/getitem" "clj.py/get-item" "read" "read-field" "read_field"} op-name)
      (if (not= 2 argc)
        (refuse! :invalid-arity path (str op-name " requires 2 arguments") {:op op-name})
        (let [[[target tpath] [idx-node ipath]] arg-entries]
          ;; Handle clj.py attribute access compiled as (clj.py/get-item target "x")
          (if-let [cidx (when (and (= "clj.py/get-item" op-name) (some? (py-str-literal idx-node)))
                          (component-index-of (py-str-literal idx-node)))]
            (do (charge-uast-node! ctx path)
                {:type :component :of (lower-expr ctx env target nil tpath) :index cidx})
            (if-let [field-kw (resolve-field-target ctx env target tpath)]
              (do (charge-uast-node! ctx path)
                  {:type :read
                   :field field-kw
                   :index (lower-expr ctx env idx-node :i32 ipath)})
              (if (and (plain-map? idx-node) (= :literal (:type idx-node))
                       (integer/exact-integer? (:value idx-node))
                       (<= 0 (:value idx-node) 3))
                (do (charge-uast-node! ctx path)
                    {:type :component
                     :of (lower-expr ctx env target nil tpath)
                     :index (:value idx-node)})
                (refuse! :unsupported-indexing path
                         "Indexing is only supported on declared fields or constant vector indices 0..3"))))))

      ;; 9. Texture sampling: (sample tex uv) / (sample tex uv lod) / (sample-lod tex uv lod)
      (contains? #{"sample" "sample-lod" "sample_lod"} op-name)
      (if-not (<= 2 argc 3)
        (refuse! :invalid-arity path "sample requires 2 or 3 arguments (texture, uv, optional lod)" {:arity argc})
        (let [[tex-node tex-path] (nth arg-entries 0)
              [uv-node uv-path] (nth arg-entries 1)
              tex-kw (resolve-texture-target ctx env tex-node tex-path)]
          (when-not tex-kw
            (refuse! :unbound-texture tex-path "First argument to sample must be a declared texture"))
          (charge-uast-node! ctx path)
          (let [base {:type :sample
                      :texture tex-kw
                      :at (lower-expr ctx env uv-node [:vec :f32 2] uv-path)}]
            (if (= 3 argc)
              (let [[lod-node lod-path] (nth arg-entries 2)]
                (assoc base :lod (lower-expr ctx env lod-node :f32 lod-path)))
              base))))

      ;; 10. Bounded fold: (fold field count init (fn [acc elem idx] body))
      (= "fold" op-name)
      (if (not= 4 argc)
        (refuse! :invalid-arity path "fold requires 4 arguments: (fold field count init combiner)" {:arity argc})
        (let [[[field-node fpath] [cnt-node cpath] [init-node ipath] [comb-node combpath]] arg-entries
              field-kw (resolve-field-target ctx env field-node fpath)]
          (when-not field-kw
            (refuse! :unbound-field fpath "First argument to fold must be a declared field"))
          (let [cnt-uast (lower-expr ctx env cnt-node :i32 cpath)
                init-uast (lower-expr ctx env init-node expected-type ipath)
                acc-type (or (infer-uast-type init-uast ctx env) expected-type)
                body-uast (lower-fold-combiner ctx env comb-node combpath field-kw acc-type)]
            (charge-uast-node! ctx path)
            {:type :fold
             :over field-kw
             :count cnt-uast
             :init init-uast
             :body body-uast})))

      ;; 11. Derived sugar: select(else_v, then_v, cond) -> :if
      (= "select" op-name)
      (if (not= 3 argc)
        (refuse! :invalid-arity path "select requires 3 arguments: (select false-val true-val cond)" {:arity argc})
        (let [[[f-node fp] [t-node tp] [c-node cp]] arg-entries]
          (charge-uast-node! ctx path)
          {:type :if
           :test (lower-expr ctx env c-node :bool cp)
           :then (lower-expr ctx env t-node expected-type tp)
           :else (lower-expr ctx env f-node expected-type fp)}))

      ;; 12. Derived sugar: tan(x) -> sin(x) / cos(x)
      (= "tan" op-name)
      (if (not= 1 argc)
        (refuse! :invalid-arity path "tan requires 1 argument" {:arity argc})
        (let [[[x xp]] arg-entries
              lx (lower-expr ctx env x :f32 xp)]
          (charge-uast-node! ctx path)
          (charge-uast-node! ctx path)
          (charge-uast-node! ctx path)
          {:type :call :op :div
           :args [{:type :call :op :sin :args [lx]}
                  {:type :call :op :cos :args [(charge-substituted-node! ctx lx xp)]}]}))

      ;; 13. Derived sugar: smoothstep(edge0, edge1, x)
      (= "smoothstep" op-name)
      (if (not= 3 argc)
        (refuse! :invalid-arity path "smoothstep requires 3 arguments: (smoothstep edge0 edge1 x)" {:arity argc})
        (let [[[e0 p0] [e1 p1] [x px]] arg-entries
              le0 (lower-expr ctx env e0 :f32 p0)
              le1 (lower-expr ctx env e1 :f32 p1)
              lx (lower-expr ctx env x :f32 px)
              t {:type :call :op :clamp
                 :args [{:type :call :op :div
                         :args [{:type :call :op :sub :args [lx le0]}
                                {:type :call :op :sub :args [le1 (charge-substituted-node! ctx le0 p0)]}]}
                        {:type :literal :value 0.0 :value-type :f32}
                        {:type :literal :value 1.0 :value-type :f32}]}]
          (charge-uast-node! ctx path)
          (charge-uast-node! ctx path)
          (charge-uast-node! ctx path)
          {:type :call :op :mul
           :args [{:type :call :op :mul
                   :args [t (charge-substituted-node! ctx t path)]}
                  {:type :call :op :sub
                   :args [{:type :literal :value 3.0 :value-type :f32}
                          {:type :call :op :mul
                           :args [{:type :literal :value 2.0 :value-type :f32}
                                  (charge-substituted-node! ctx t path)]}]}]}))

      ;; 14. Explicit scalar casts (:f32, :i32, :u32)
      (contains? #{"f32" "float" "i32" "int" "u32"} op-name)
      (if (not= 1 argc)
        (refuse! :invalid-arity path (str op-name " cast requires 1 argument") {:op op-name :arity argc})
        (let [target-op (get primitive-name->op op-name)
              [[a ap]] arg-entries]
          ;; Literal cast directly produces a typed literal; non-literal emits :call cast
          (if (and (plain-map? a) (= :literal (:type a))
                   (or (numeric-scalar? (:value a)) (some? (py-float-literal (:value a)))))
            (coerce-literal-node ctx (:value a) target-op ap)
            (do (charge-uast-node! ctx path)
                {:type :call :op target-op :args [(lower-expr ctx env a nil ap)]}))))

      ;; 15. Built-in dao.postgraphics.uast primitives (including Clojure unary `-` and n-ary `+`/`-`/`*`)
      (contains? primitive-name->op op-name)
      (let [uast-op (get primitive-name->op op-name)]
        (cond
          ;; Unary `+` in Clojure -> identity
          (and (= :add uast-op) (= 1 argc))
          (let [[[a ap]] arg-entries]
            (lower-expr ctx env a expected-type ap))

          ;; Unary `-` in Clojure -> :neg
          (and (= :sub uast-op) (= 1 argc))
          (let [[[a ap]] arg-entries]
            (charge-uast-node! ctx path)
            {:type :call :op :neg :args [(lower-expr ctx env a expected-type ap)]})

          ;; N-ary left-associative `+`, `-`, `*`, `and`, `or`
          (and (contains? #{:add :sub :mul :and :or} uast-op) (> argc 2))
          (let [elem-hint (if (contains? #{:and :or} uast-op) :bool expected-type)
                lowered (mapv (fn [[a ap]] (lower-expr ctx env a elem-hint ap)) arg-entries)
                scalar (when-not (contains? #{:and :or} uast-op)
                         (or (some (fn [n]
                                     (when (and (plain-map? n)
                                                (not (and (= :literal (:type n)) (= :i32 (:value-type n)))))
                                       (let [t (infer-uast-type n ctx env)]
                                         (when (and t (not= ::uast/none (uast/component-type t)))
                                           (uast/component-type t)))))
                                   lowered)
                             (when (and expected-type (not= ::uast/none (uast/component-type expected-type)))
                               (uast/component-type expected-type))))
                coerced (if scalar
                          (mapv (fn [n [_ ap]] (maybe-retype-literal n scalar ap)) lowered arg-entries)
                          lowered)]
            (reduce (fn [acc nxt]
                      (charge-uast-node! ctx path)
                      {:type :call :op uast-op :args [acc nxt]})
                    (first coerced)
                    (rest coerced)))

          :else
          (let [f32-only? (contains? #{:pow :sqrt :rsqrt :exp :exp2 :log :log2
                                       :sin :cos :floor :ceil :fract :round
                                       :mix :step :dot :cross :normalize :length
                                       :dpdx :dpdy :fwidth} uast-op)
                bool-op? (contains? #{:not :and :or} uast-op)
                arg-hint (cond
                           bool-op? :bool
                           f32-only? :f32
                           (and (contains? #{:add :sub :mul :div :min :max :mod :neg :abs :clamp} uast-op)
                                expected-type)
                           expected-type
                           :else nil)
                raw-args (mapv (fn [[a ap]] (lower-expr ctx env a arg-hint ap)) arg-entries)
                ;; Infer shared numeric scalar across sibling arguments so `heat + 1` or `heat < 1`
                ;; coerces untyped integer literals cleanly without altering explicit types
                sibling-scalar
                (when (contains? #{:add :sub :mul :div :min :max :mod :clamp
                                   :less :less-equal :greater :greater-equal :equal :not-equal}
                                 uast-op)
                  (or (some (fn [n]
                              (when (and (plain-map? n)
                                         (not (and (= :literal (:type n)) (= :i32 (:value-type n)))))
                                (let [t (infer-uast-type n ctx env)]
                                  (when (and t (not= ::uast/none (uast/component-type t)))
                                    (uast/component-type t)))))
                            raw-args)
                      (when (and arg-hint (not= ::uast/none (uast/component-type arg-hint)))
                        (uast/component-type arg-hint))))
                coerced (if sibling-scalar
                          (mapv (fn [n [_ ap]] (maybe-retype-literal n sibling-scalar ap)) raw-args arg-entries)
                          raw-args)]
            (charge-uast-node! ctx path)
            {:type :call :op uast-op :args coerced})))

      ;; 16. Acyclic pure helper function call -> :invoke
      :else
      (let [ext (resolve-external-name ctx op-name path)
            ext (or ext (resolve-external-name ctx norm-op path))]
        (cond
          (and ext (= :helper (:kind ext)))
          (let [hkw (:name ext)]
            ;; Static recursion detection with exact node-path!
            (when (contains? (:call-stack ctx) hkw)
              (refuse! :unsupported-recursion path
                       (str "Recursive call to '" (name hkw) "' is forbidden in restricted shaders")
                       {:function hkw :call-stack (conj (:call-stack-vec ctx) hkw)}))
            (when-let [v-calls (:invoked-helpers ctx)]
              (vswap! v-calls conj [hkw path]))
            (let [lowered-args (mapv (fn [[a ap]] (lower-expr ctx env a nil ap)) arg-entries)]
              (charge-uast-node! ctx path)
              {:type :invoke :name hkw :args lowered-args}))

          ;; Local variable in operator position -> indirect call / closure invocation
          (or (contains? (:locals env) (symbol op-name))
              (contains? (:locals env) (symbol norm-op)))
          (refuse! :unsupported-closure path
                   (str "Indirect invocation of local variable '" op-name "' is forbidden")
                   {:name op-name})

          ;; Unknown external/host function call -> refused as :unsupported-effect
          :else
          (refuse! :unsupported-effect path
                   (str "Unknown or host-effectful call '" op-name "' is not permitted in restricted shaders")
                   {:op op-name}))))))


(defn- lower-expr
  "Lower a pure Yin Universal AST expression node into a restricted
   `dao.postgraphics.uast` node."
  [ctx env node expected-type path]
  (when-not (plain-map? node)
    (refuse! :malformed-ast path "Expected Yin AST node map"))
  (let [ntype (:type node)]
    (case ntype
      :literal
      (coerce-literal-node ctx (:value node) expected-type path)

      :variable
      (resolve-var-node ctx env (:name node) path)

      :lambda
      (refuse! :unsupported-closure path
               "First-class functions and closures are forbidden in restricted shaders")

      (:closure :capture)
      (refuse! :unsupported-closure path
               "Captured closures are forbidden in restricted shaders")

      (:dao.stream.apply/call :store :write :barrier :effect :dispatch :atomic
                              :texture-store :store-put :store-update :continuation)
      (refuse! :unsupported-effect path
               (str "Effectful or continuation AST node " ntype " is forbidden in restricted shaders")
               {:node-type ntype})

      (:alloc :new :vector-alloc :array-alloc :cons)
      (refuse! :unsupported-allocation path
               (str "Allocation AST node " ntype " is forbidden in restricted shaders")
               {:node-type ntype})

      :if
      (let [test-raw (:test node)
            [test-node test-path] (or (py-truthy-inner test-raw (conj path :test))
                                      [test-raw (conj path :test)])
            alt (:alternate node)]
        (when (or (py-none-literal? alt) (nil-literal? alt))
          (refuse! :missing-else-branch (conj path :alternate)
                   "Conditional expression must have both then and else branches"))
        (let [lt (lower-expr ctx env test-node :bool test-path)
              lc (lower-expr ctx env (:consequent node) expected-type (conj path :consequent))
              la (lower-expr ctx env alt expected-type (conj path :alternate))
              branch-t (or (infer-uast-type lc ctx env) (infer-uast-type la ctx env) expected-type)
              branch-s (when (and branch-t (not= ::uast/none (uast/component-type branch-t)))
                         (uast/component-type branch-t))]
          (charge-uast-node! ctx path)
          {:type :if
           :test lt
           :then (maybe-retype-literal lc branch-s (conj path :consequent))
           :else (maybe-retype-literal la branch-s (conj path :alternate))}))

      :application
      (let [op-node (:operator node)
            ops (app-operands node)
            ;; R5 P1-1: a Yin `:application` must carry an explicit operand
            ;; VECTOR. Non-vector `:operands` (nil, `{}`, effectful lists) must
            ;; never be silently coerced to `[]` — that would discard embedded
            ;; child nodes (e.g. a forged 0-arg-looking `(clojure.core/inc)`
            ;; whose `:operands` hide a `(println)`). Refuse cleanly before any
            ;; recognizer can match on the coerced count.
            _ (when (and (contains? node :operands)
                         (not (vector? (:operands node))))
                (refuse! :malformed-ast path
                         "Yin :application :operands must be an explicit vector"))
            op-sym (var-node-name op-node)]
        (cond
          ;; 1. Unbounded self-applying loop combinator (Clojure loop/recur & Python while/for)
          (self-applying-loop-combinator? node)
          (refuse! :unsupported-unbounded-loop path
                   "Unbounded loops (loop/recur, while, for) are forbidden in restricted shaders")

          ;; 2. Python short-circuit `and` / `or`
          (some? (py-short-circuit-bool node path))
          (let [{:keys [op lhs lhs-path rhs rhs-path]} (py-short-circuit-bool node path)]
            (charge-uast-node! ctx path)
            {:type :call
             :op op
             :args [(lower-expr ctx env lhs :bool lhs-path)
                    (lower-expr ctx env rhs :bool rhs-path)]})

          ;; 3. Immediate-lambda local binding `((fn [x ...] body) init ...)` (Clojure `let` / `do`)
          ;; Evaluate ALL arguments in the ORIGINAL lexical `env` BEFORE extending
          ;; `env` with the parameter bindings (P1-5). Sequential `let` is already
          ;; represented as nested 1-arg lambdas.
          (immediate-let? node)
          (let [params (:params op-node)
                body (:body op-node)
                body-path (conj path :operator :body)
                evaluated (mapv (fn [i psym init-node]
                                  (let [init-path (conj path :operands i)]
                                    (if (discard-param? psym)
                                      (do (when-not (py-none-literal? init-node)
                                            (lower-expr ctx env init-node nil init-path))
                                          nil)
                                      [psym (lower-expr ctx env init-node nil init-path)])))
                                (range) params ops)
                env' (reduce (fn [e pair]
                               (if pair
                                 (assoc-in e [:locals (first pair)] (second pair))
                                 e))
                             env
                             evaluated)]
            (lower-expr ctx env' body expected-type body-path))

          ;; 4. Python `(py/local-get sym {:py/str "sym"})` / `clj.py/local-get` (strict canonical shape, P1-3)
          (contains? #{'py/local-get 'clj.py/local-get} op-sym)
          (if-let [lsym (py-local-get-sym node env)]
            (resolve-var-node ctx env lsym path)
            (do
              ;; Validate every operand first so effectful operands report at their exact path!
              (doseq [[i arg] (map-indexed vector ops)]
                (when-not (or (py-str-literal arg) (py-none-literal? arg))
                  (lower-expr ctx env arg nil (conj path :operands i))))
              (refuse! :unsupported-effect path
                       "Non-canonical py/local-get wrapper is forbidden in restricted shaders"
                       {:op (sym->str op-sym)})))

          ;; 5. Python `(py/global-get %globals {:py/str "name"})` / `clj.py/global-get` (strict canonical shape, P1-3)
          (contains? #{'py/global-get 'clj.py/global-get} op-sym)
          (if-let [gname (py-global-get-name node)]
            (resolve-var-node ctx env gname path)
            (do
              ;; Validate every operand first so effectful operands report at their exact path!
              (doseq [[i arg] (map-indexed vector ops)]
                (when-not (or (= '%globals (var-node-name arg)) (py-str-literal arg) (py-none-literal? arg))
                  (lower-expr ctx env arg nil (conj path :operands i))))
              (refuse! :unsupported-effect path
                       "Non-canonical py/global-get wrapper is forbidden in restricted shaders"
                       {:op (sym->str op-sym)})))

          ;; 6. Python `(py/truthy x)` / `clj.py/truthy`
          (some? (py-truthy-inner node path))
          (let [[inner ipath] (py-truthy-inner node path)]
            (lower-expr ctx env inner :bool ipath))

          ;; 7. Python `(py/result! x)`
          (and (= 'py/result! op-sym) (= 1 (count ops)))
          (lower-expr ctx env (first ops) expected-type (conj path :operands 0))

          ;; 8. Python nested function or lambda -> refused as :unsupported-closure
          (some? (py-make-function-info node path))
          (refuse! :unsupported-closure path
                   "Closures and nested function definitions are forbidden in restricted shaders")

          ;; 9. Python `(py/call callee (py/vconj ...))` / `clj.py/call`
          (contains? #{'py/call 'clj.py/call} op-sym)
          (if (not= 2 (count ops))
            (refuse! :malformed-ast path "Malformed Python call node")
            (let [[callee-node args-node] ops
                  callee-path (conj path :operands 0)
                  args-path (conj path :operands 1)
                  callee-name (or (py-global-get-name callee-node)
                                  (when-let [ls (py-local-get-sym callee-node env)] (sym->str ls))
                                  (when-let [vs (var-node-name callee-node)] (sym->str vs)))
                  unpacked (unpack-py-vconj-args args-node args-path)]
              (cond
                (nil? callee-name)
                (do
                  ;; Validate callee-node so non-canonical wrappers with embedded effects
                  ;; report their exact inner diagnostic before indirect-call refusal (P1-3).
                  (lower-expr ctx env callee-node nil callee-path)
                  (refuse! :unsupported-closure callee-path
                           "Indirect or higher-order function calls are forbidden in restricted shaders"))

                (nil? unpacked)
                (refuse! :unsupported-allocation args-path
                         "Dynamic or starred argument lists are forbidden in restricted shaders")

                :else
                (lower-call-by-name ctx env callee-name unpacked expected-type path))))

          ;; 10. Python `(py/call-kw ...)` -> refused
          (= 'py/call-kw op-sym)
          (refuse! :unsupported-syntax path
                   "Keyword arguments in shader calls are not supported")

          ;; 11. Clojure keyword accessor `(:x v)` -> :component
          (and (plain-map? op-node) (= :literal (:type op-node))
               (keyword? (:value op-node))
               (some? (component-index-of (:value op-node)))
               (= 1 (count ops)))
          (do (charge-uast-node! ctx path)
              {:type :component
               :of (lower-expr ctx env (first ops) nil (conj path :operands 0))
               :index (component-index-of (:value op-node))})

          ;; 12. Direct named application (Clojure `(op a b)` or Python `py/add` etc.)
          (some? op-sym)
          (let [arg-entries (mapv (fn [i a] [a (conj path :operands i)])
                                  (range (count ops))
                                  ops)]
            (lower-call-by-name ctx env (sym->str op-sym) arg-entries expected-type path))

          ;; 13. Non-variable operator (e.g. `((get-fn) x)` or `((fn [x] ...) a)` with mismatched arity)
          :else
          (refuse! :unsupported-closure (conj path :operator)
                   "Higher-order or indirect call target is forbidden in restricted shaders")))

      ;; Any unrecognized Yin uAST node type
      (refuse! :unsupported-syntax path
               (str "Unsupported Yin AST node type: " ntype)
               {:node-type ntype}))))


;; =============================================================================
;; Python Imperative Statement-Block Lowering (SSA Pure Normalization)
;; =============================================================================

(defn- merge-branch-envs
  "Merge local variable environments from two non-returning `if` branches into
   pure `:if` expression bindings for variables assigned in both branches."
  [ctx test-uast base-env then-env else-env path]
  (let [base-locals (:locals base-env)
        then-locals (:locals then-env)
        else-locals (:locals else-env)
        all-ks (into (set (keys then-locals)) (keys else-locals))]
    (assoc base-env :locals
           (reduce (fn [acc k]
                     (let [tv (get then-locals k :unbound)
                           ev (get else-locals k :unbound)]
                       (cond
                         (= tv ev) (assoc acc k tv)
                         (or (= :unbound tv) (= :unbound ev))
                         (assoc acc k (get base-locals k :unbound))
                         :else
                         (do (charge-uast-node! ctx path)
                             (assoc acc k {:type :if :test test-uast :then tv :else ev})))))
                   {}
                   all-ks))))


(defn- lower-py-one-stmt
  "Lower a single non-sequence Python statement with access to the remaining
   statements `more-stmts` for early-return `if` composition. When `dead?` is
   true (statements after an unconditional return), every statement is still
   statically validated for effects/loops/allocations/closures/recursion at its
   exact `:node-path` without altering the live return value (P1-6).
   Returns `{:env env' :return uast-or-nil :consumed-rest? bool}`."
  [ctx env ret-sym stmt path more-stmts expected-type dead?]
  (cond
    ;; No-op `pass` / trailing `:py/None` (and `clj.py` trailing `nil` terminator)
    (or (py-none-literal? stmt) (nil-literal? stmt))
    {:env env :return nil :consumed-rest? false}

    ;; Unbounded loop combinator (`while` / `for`)
    (self-applying-loop-combinator? stmt)
    (refuse! :unsupported-unbounded-loop path
             "Unbounded loops (while/for) are forbidden in restricted shaders")

    ;; Return statement `(%ret expr)`
    (and ret-sym
         (plain-map? stmt)
         (= :application (:type stmt))
         (= ret-sym (app-op-sym stmt))
         (= 1 (count (app-operands stmt))))
    (let [val-node (first (app-operands stmt))]
      (when (or (py-none-literal? val-node) (nil-literal? val-node))
        (refuse! :missing-return-value (conj path :operands 0)
                 "Shader function return statement must return a typed value"))
      (let [rv (lower-expr ctx env val-node expected-type (conj path :operands 0))]
        {:env env
         :return (when-not dead? rv)
         :consumed-rest? false}))

    ;; Local cell assignment `(cell/set! sym rhs)` (strict canonical shape, P1-3)
    (and (plain-map? stmt)
         (= :application (:type stmt))
         (= 'cell/set! (app-op-sym stmt))
         (= 2 (count (app-operands stmt))))
    (let [[lhs rhs] (app-operands stmt)
          lsym (var-node-name lhs)]
      (when-not lsym
        (lower-expr ctx env lhs nil (conj path :operands 0)))
      (when-not (and lsym (contains? (:local-cells env) lsym))
        (refuse! :unsupported-effect path
                 "Mutation of non-local or undeclared cell is forbidden in restricted shaders"
                 {:target lsym}))
      (let [val-uast (lower-expr ctx env rhs nil (conj path :operands 1))]
        ;; Always evolve lexical env even when `dead?` is true so dead local
        ;; assignments remain bound for subsequent dead statements (P2).
        {:env (assoc-in env [:locals lsym] val-uast)
         :return nil
         :consumed-rest? false}))

    ;; Statement `if` / `else`
    (and (plain-map? stmt) (= :if (:type stmt)))
    (let [test-raw (:test stmt)
          [test-node test-path] (or (py-truthy-inner test-raw (conj path :test))
                                    [test-raw (conj path :test)])
          test-uast (lower-expr ctx env test-node :bool test-path)
          then-stmts (flatten-discard-seq (:consequent stmt) (conj path :consequent))
          else-stmts (flatten-discard-seq (:alternate stmt) (conj path :alternate))
          r-then (lower-py-stmts ctx env ret-sym then-stmts expected-type dead?)
          r-else (lower-py-stmts ctx env ret-sym else-stmts expected-type dead?)]
      (cond
        dead?
        {:env (merge-branch-envs ctx test-uast env (:env r-then) (:env r-else) path)
         :return nil
         :consumed-rest? false}

        (and (:return r-then) (:return r-else))
        (let [rt (:return r-then)
              re (:return r-else)
              bt (or (infer-uast-type rt ctx env) (infer-uast-type re ctx env) expected-type)
              bs (when (and bt (not= ::uast/none (uast/component-type bt)))
                   (uast/component-type bt))]
          (charge-uast-node! ctx path)
          {:env env
           :return {:type :if
                    :test test-uast
                    :then (maybe-retype-literal rt bs (conj path :consequent))
                    :else (maybe-retype-literal re bs (conj path :alternate))}
           :consumed-rest? false})

        ;; Early return on `then` branch -> `more-stmts` forms the `else` continuation!
        (and (:return r-then) (nil? (:return r-else)))
        (let [r-cont (lower-py-stmts ctx (:env r-else) ret-sym more-stmts expected-type false)]
          (if-let [re (:return r-cont)]
            (let [rt (:return r-then)
                  bt (or (infer-uast-type rt ctx env) (infer-uast-type re ctx env) expected-type)
                  bs (when (and bt (not= ::uast/none (uast/component-type bt)))
                       (uast/component-type bt))]
              (charge-uast-node! ctx path)
              {:env (:env r-cont)
               :return {:type :if
                        :test test-uast
                        :then (maybe-retype-literal rt bs (conj path :consequent))
                        :else (maybe-retype-literal re bs path)}
               :consumed-rest? true})
            (refuse! :missing-return-value path
                     "All control-flow paths in a shader function must return a value")))

        ;; Early return on `else` branch -> `more-stmts` forms the `then` continuation!
        (and (nil? (:return r-then)) (:return r-else))
        (let [r-cont (lower-py-stmts ctx (:env r-then) ret-sym more-stmts expected-type false)]
          (if-let [rt (:return r-cont)]
            (let [re (:return r-else)
                  bt (or (infer-uast-type rt ctx env) (infer-uast-type re ctx env) expected-type)
                  bs (when (and bt (not= ::uast/none (uast/component-type bt)))
                       (uast/component-type bt))]
              (charge-uast-node! ctx path)
              {:env (:env r-cont)
               :return {:type :if
                        :test test-uast
                        :then (maybe-retype-literal rt bs path)
                        :else (maybe-retype-literal re bs (conj path :alternate))}
               :consumed-rest? true})
            (refuse! :missing-return-value path
                     "All control-flow paths in a shader function must return a value")))

        ;; Neither branch returned -> merge branch local assignments into pure `:if` values
        :else
        {:env (merge-branch-envs ctx test-uast env (:env r-then) (:env r-else) path)
         :return nil
         :consumed-rest? false}))

    ;; Python `for` loop (`((fn [%it] ...) (py/iterable ...))`)
    (and (immediate-let? stmt)
         (= 1 (count (app-operands stmt)))
         (contains? #{'py/iterable 'py/iter} (app-op-sym (first (app-operands stmt)))))
    (refuse! :unsupported-unbounded-loop path
             "Unbounded Python for-loops are forbidden in restricted shaders")

    ;; Any other statement inside a Python function body (e.g. `print(...)`, `while`, `global-set`, etc.):
    ;; lower as expression so effects/allocations/loops get their exact diagnostic!
    :else
    (do (lower-expr ctx env stmt nil path)
        {:env env :return nil :consumed-rest? false})))


(defn- lower-py-stmts
  "Lower a flat ordered vector of Python `[stmt path]` pairs into
   `{:env env' :return uast-or-nil}`, continuing to statically validate every
   subsequent unreachable statement even after a `return` (P1-6)."
  ([ctx env ret-sym stmts expected-type]
   (lower-py-stmts ctx env ret-sym stmts expected-type false))
  ([ctx env ret-sym stmts expected-type init-dead?]
   (loop [cur-env env
          idx 0
          first-ret nil
          dead? init-dead?]
     (if (>= idx (count stmts))
       {:env cur-env :return first-ret}
       (let [[stmt spath] (nth stmts idx)
             more (subvec stmts (inc idx))
             res (lower-py-one-stmt ctx cur-env ret-sym stmt spath more expected-type dead?)]
         (if (:consumed-rest? res)
           {:env (:env res) :return (or first-ret (:return res))}
           (let [ret' (or first-ret (:return res))
                 dead' (or dead? (some? (:return res)))]
             (recur (:env res) (inc idx) ret' dead'))))))))


(defn- lower-py-function-body
  "Lower a Python function's body (with or without `py/call-ec` return wrapper)
   into a single pure restricted UAST expression."
  [ctx env body body-path expected-type]
  (if (and (plain-map? body)
           (= :application (:type body))
           (contains? #{'py/call-ec 'clj.py/call-ec} (app-op-sym body))
           (= 1 (count (app-operands body)))
           (plain-map? (first (app-operands body)))
           (= :lambda (:type (first (app-operands body))))
           (= 1 (count (:params (first (app-operands body))))))
    (let [ret-lam (first (app-operands body))
          ret-sym (first (:params ret-lam))
          stmts (flatten-discard-seq (:body ret-lam) (conj body-path :operands 0 :body))
          res (lower-py-stmts ctx env ret-sym stmts expected-type)]
      (if-let [rv (:return res)]
        rv
        (refuse! :missing-return-value body-path
                 "Python shader function must return a value on all paths")))
    ;; Function with no `return` statement: still walk statements to catch effects/loops,
    ;; then refuse missing return value.
    (let [stmts (flatten-discard-seq body body-path)
          res (lower-py-stmts ctx env nil stmts expected-type)]
      (or (:return res)
          (refuse! :missing-return-value body-path
                   "Python shader function must contain a return statement")))))


;; =============================================================================
;; Function & Module Lowering + Static Cycle Detection
;; =============================================================================

(defn- bind-entry-params
  "Bind entry function parameter symbols to their declared shader `:inputs`
   (matching by `:param-map`, normalized name, or positional fallback when exact),
   inheriting pure module-level bindings `module-locals` (P1-2) with function
   parameters and local cells shadowing module bindings."
  [ctx fdef module-locals]
  (let [param-syms (:param-syms fdef)
        param-names (:params fdef)
        param-locals (reduce (fn [m [i psym pname]]
                               (let [ext (resolve-external-name ctx pname (:path fdef))]
                                 (cond
                                   (and ext (= :param (:kind ext)))
                                   (assoc m psym {:type :param :name (:name ext)})

                                   (and (nil? ext) (= (count param-syms) (count (:inputs ctx))))
                                   (assoc m psym {:type :param :name (:name (nth (:inputs ctx) i))})

                                   :else
                                   (refuse! :unbound-variable (:path fdef)
                                            (str "Entry function parameter '" pname "' does not match any declared input")
                                            {:param pname}))))
                             {}
                             (map vector (range) param-syms param-names))
        local-cells (into (set param-syms) (:local-syms fdef))
        locals-full (reduce (fn [m lsym] (assoc m lsym :unbound))
                            (merge module-locals param-locals)
                            (:local-syms fdef))]
    {:locals locals-full
     :local-cells local-cells
     :param-types (into {} (map (fn [inp] [(:name inp) (:type inp)])) (:inputs ctx))}))


(defn- lower-helper-def
  "Lower one named helper function into `{:params [kw ...] :body uast-expr}`,
   inheriting pure module-level bindings `module-locals` (P1-2)."
  [ctx spec hkw fdef module-locals]
  (let [q-params (mapv #(qualify-helper-param spec hkw %) (:params fdef))
        param-locals (zipmap (:param-syms fdef)
                             (map (fn [qk] {:type :param :name qk}) q-params))
        local-cells (into (set (:param-syms fdef)) (:local-syms fdef))
        locals-full (reduce (fn [m lsym] (assoc m lsym :unbound))
                            (merge module-locals param-locals)
                            (:local-syms fdef))
        henv {:locals locals-full
              :local-cells local-cells
              :param-types {}}
        invoked (volatile! [])
        hctx (-> ctx
                 (assoc :invoked-helpers invoked)
                 (update :call-stack conj hkw)
                 (update :call-stack-vec conj hkw))
        body-uast (case (:kind fdef)
                    :clj-fn (lower-expr hctx henv (:body fdef) nil (:body-path fdef))
                    :py-fn (lower-py-function-body hctx henv (:body fdef) (:body-path fdef) nil))]
    {:params q-params
     :body body-uast
     :invoked @invoked}))


(defn- check-helper-cycles!
  "DFS cycle check across all lowered helper functions so mutual recursion is
   refused statically with `:unsupported-recursion` and exact `:node-path`."
  [helper-calls]
  (let [state (volatile! {})]
    (letfn [(dfs
              [hkw stack]
              (vswap! state assoc hkw :visiting)
              (doseq [[callee cpath] (get helper-calls hkw [])]
                (case (get @state callee)
                  :visiting
                  (refuse! :unsupported-recursion cpath
                           (str "Mutual or direct recursion detected involving '" (name callee) "'")
                           {:function callee :cycle (conj stack callee)})
                  :done nil
                  (when (contains? helper-calls callee)
                    (dfs callee (conj stack callee)))))
              (vswap! state assoc hkw :done))]
      (doseq [hkw (sort-by str (keys helper-calls))]
        (when-not (= :done (get @state hkw))
          (dfs hkw [hkw]))))))


(defn- check-invoked-declared!
  "R3/R4 P1-2: every helper invoked by executable module code — directly or
   transitively through already-declared helpers — must be declared at that
   point in the module; a forward helper reference raises NameError in Python
   and is refused as `:unbound-variable` at the offending call node. The entry
   function is not lowered during module evaluation, so module code invoking it
   validates its body on demand under the bindings visible at that position
   (call-time semantics)."
  [base-ctx spec-info helper-defs-with-entry entry-kw seen-fns calls env invoked]
  (loop [work (seq @invoked)
         visited #{}]
    (if-let [[hkw cpath] (first work)]
      (if (contains? visited hkw)
        (recur (next work) visited)
        (let [hdef (get helper-defs-with-entry hkw)]
          (when (and hdef
                     (not (contains? seen-fns (:source-name hdef))))
            (refuse! :unbound-variable cpath
                     (str "Function '" (:source-name hdef) "' invoked before definition")
                     {:name (:source-name hdef)}))
          (let [edges (or (get calls hkw)
                          (when (and hdef (= hkw entry-kw))
                            (:invoked (lower-helper-def base-ctx spec-info hkw hdef
                                                        (:locals env)))))]
            (recur (concat (next work) edges)
                   (conj visited hkw)))))
      nil)))


(defn- lower-program
  [yin-ast spec-info]
  (let [uast-node-limit (get-in spec-info [:policy :uast-limits :max-nodes] max-uast-output-nodes)
        name-idx (build-name-index spec-info)
        init-mod-env {:locals {}
                      :local-cells #{}
                      :param-types (into {} (map (fn [inp] [(:name inp) (:type inp)])) (:inputs spec-info))}
        unwrap (unwrap-run-main yin-ast [:root])]
    ;; P1-3: Non-canonical `py/run-main` or `clj.py/run-main` — validate every
    ;; non-canonical operand at its exact `:node-path` so embedded effects refuse
    ;; cleanly instead of being silently dropped.
    (when-let [{:keys [op operands path]} (:invalid-run-main unwrap)]
      (let [probe-ctx (merge name-idx
                             {:id (:id spec-info)
                              :stage (:stage spec-info)
                              :inputs (:inputs spec-info)
                              :outputs (:outputs spec-info)
                              :param-map (:param-map spec-info)
                              :predeclared-functions (:functions spec-info)
                              :helper-by-source-name {}
                              :helper-defs {}
                              :function-return-types {}
                              :call-stack #{}
                              :call-stack-vec []
                              :uast-node-limit uast-node-limit
                              :uast-budget (volatile! uast-node-limit)})]
        (doseq [[i arg] (map-indexed vector operands)]
          (let [arg-path (conj path :operands i)
                skip? (or (and (zero? i) (canonical-run-main-body-fn? arg))
                          (and (= 1 i) (= 'clj.py/run-main op) (canonical-ambient-resolver? arg)))
                ;; R3 P1-3: a resolver-shaped lambda with forged projection values
                ;; (`(assoc {} :value (println))`) must refuse the embedded effect
                ;; at the projection's EXACT inner node-path, not merely as an
                ;; opaque closure at the lambda itself.
                forged-projections
                (when (and (= 1 i) (= 'clj.py/run-main op)
                           (plain-map? arg) (= :lambda (:type arg))
                           (= ['%ambient-name] (:params arg)))
                  (noncanonical-ambient-projections (:body arg) '%ambient-name
                                                    (conj arg-path :body)))]
            (when-not skip?
              (if (seq forged-projections)
                (doseq [[v v-path] forged-projections]
                  (lower-expr probe-ctx init-mod-env v nil v-path))
                (lower-expr probe-ctx init-mod-env arg nil arg-path)))))
        (refuse! :unsupported-effect path
                 (str "Non-canonical " (sym->str op) " wrapper is forbidden in restricted shaders")
                 {:op (sym->str op)})))
    (let [root (:node unwrap)
          root-path (:path unwrap)
          stmts (flatten-discard-seq root root-path)
          ;; Partition top-level statements in declaration order while refusing ANY
          ;; module-level global reassignment or duplicate definition (P1-2) and
          ;; preserving final-expression position (never stripping Clojure `nil`; P2-7).
          parsed (reduce (fn [acc [stmt spath]]
                           (cond
                             (py-none-literal? stmt) acc

                             (some? (extract-top-level-fn stmt spath))
                             (let [fdef (extract-top-level-fn stmt spath)
                                   nm (:source-name fdef)]
                               (when (contains? (:seen-names acc) nm)
                                 (refuse! :unsupported-effect spath
                                          (str "Reassignment or redefinition of module-level binding '" nm "' is forbidden in restricted shaders")
                                          {:name nm}))
                               (-> acc
                                   (update :seen-names conj nm)
                                   (update :ordered conj {:kind :fn :def fdef})
                                   (update :fns conj fdef)))

                             (some? (extract-py-top-assign stmt spath))
                             (let [ta (extract-py-top-assign stmt spath)
                                   nm (:name ta)]
                               (when (contains? (:seen-names acc) nm)
                                 (refuse! :unsupported-effect spath
                                          (str "Reassignment of module-level binding '" nm "' is forbidden in restricted shaders")
                                          {:name nm}))
                               (-> acc
                                   (update :seen-names conj nm)
                                   (update :ordered conj {:kind :assign :assign ta})
                                   (update :top-assigns conj ta)))

                             :else
                             (-> acc
                                 (update :ordered conj {:kind :expr :stmt stmt :path spath})
                                 (update :exprs conj [stmt spath]))))
                         {:seen-names #{} :ordered [] :fns [] :top-assigns [] :exprs []}
                         stmts)
          fns (:fns parsed)
          top-assigns (:top-assigns parsed)
          ;; Strip trailing `nil` ONLY when it is the `clojure-core-v1` Python module
          ;; terminator following Python `def`/assignments with zero other expressions.
          py-module? (and (empty? (remove nil-literal? (map first (:exprs parsed))))
                          (or (some #(= :py-fn (:kind %)) fns) (seq top-assigns)))
          exprs (if (and py-module? (= 1 (count (:exprs parsed))) (nil-literal? (ffirst (:exprs parsed))))
                  []
                  (:exprs parsed))
          ;; Determine entry expression vs entry function + helper functions
          [entry-mode entry-target helper-fns]
          (cond
            ;; Case 1: One or more trailing expressions (Clojure expr / `(do (defn helper ...) expr)` / Python top-level script)
            (seq exprs)
            [:expr exprs fns]

            ;; Case 2: Only top-level function definitions -> pick `:entry` if specified, else last defined function
            (seq fns)
            (if-let [ename (:entry spec-info)]
              (let [norm-e (normalize-ident ename)
                    match (first (filter #(= norm-e (normalize-ident (:source-name %))) fns))]
                (if match
                  [:fn match (vec (remove #(= (:source-name %) (:source-name match)) fns))]
                  (refuse! :entry-not-found [:spec :entry]
                           (str "Entry function '" ename "' not found in Yin AST")
                           {:entry ename})))
              [:fn (peek fns) (pop fns)])

            :else
            (refuse! :empty-program [:root]
                     "Yin Universal AST contains no shader expression or function definition"))
          ;; Register helper function names
          helper-entries (mapv (fn [h]
                                 (let [hkw (qualify-helper-name spec-info (:source-name h))]
                                   {:kw hkw :def h}))
                               helper-fns)
          helper-by-source (into {}
                                 (mapcat (fn [{:keys [kw def]}]
                                           [[(:source-name def) kw]
                                            [(normalize-ident (:source-name def)) kw]]))
                                 helper-entries)
          helper-defs (into {} (map (fn [{:keys [kw def]}] [kw def])) helper-entries)
          ;; Include self-name of entry function in helper-by-source ONLY for recursion detection!
          entry-kw (when (= :fn entry-mode)
                     (qualify-helper-name spec-info (:source-name entry-target)))
          helper-by-source-with-entry (if entry-kw
                                        (assoc helper-by-source
                                               (:source-name entry-target) entry-kw
                                               (normalize-ident (:source-name entry-target)) entry-kw)
                                        helper-by-source)
          helper-defs-with-entry (if entry-kw
                                   (assoc helper-defs entry-kw entry-target)
                                   helper-defs)
          base-ctx (merge name-idx
                          {:id (:id spec-info)
                           :stage (:stage spec-info)
                           :inputs (:inputs spec-info)
                           :outputs (:outputs spec-info)
                           :param-map (:param-map spec-info)
                           :predeclared-functions (:functions spec-info)
                           :helper-by-source-name helper-by-source-with-entry
                           :helper-defs helper-defs-with-entry
                           :function-return-types {}
                           :call-stack #{}
                           :call-stack-vec []
                           :uast-node-limit uast-node-limit
                           :uast-budget (volatile! uast-node-limit)})
          ;; P1-2 (R3/R4): Lower every module-level helper def strictly against the
          ;; module bindings declared UP TO ITS DECLARATION (declaration-time env),
          ;; never the final module env, so a helper invoked by an earlier module
          ;; initializer can never observe a future binding (Codex R3 repro (a):
          ;; `def g(): return heat; x = g(); heat = 0.75` binds the external heat
          ;; input, not the future module `heat`). Single-assignment is enforced
          ;; above, so declaration-time is a sound freeze point. The ENTRY function
          ;; is excluded: it runs at shader-invocation time, after the module has
          ;; fully executed, so it still lowers against the final module env.
          ;; A helper's declaration-time read of a DECLARED CONSTANT is admissible
          ;; only while no later module statement assigns the same name — Python
          ;; resolves globals at invocation time, so a later assignment would
          ;; leave the frozen constant read stale (Codex R4: `def g(): return k`
          ;; before `k = 0.75` must NOT evaluate to the declared constant).
          ;; Every helper invoked by executable module code (assignment initializers
          ;; AND standalone expression statements) — directly OR transitively
          ;; through already-declared helpers — must be declared at that point in
          ;; the module (Codex R3 repro (b), R4 repro: `g()` before `def h`): a
          ;; forward helper reference raises NameError in Python and is refused
          ;; here as `:unbound-variable` at the offending call node.
          assign-pos (into {}
                           (comp (map-indexed vector)
                                 (filter (fn [[_ item]] (= :assign (:kind item))))
                                 (map (fn [[i item]] [(:name (:assign item)) i])))
                           (:ordered parsed))
          seq-state
          (reduce (fn [acc [pos item]]
                    (case (:kind item)
                      :fn
                      (let [fdef (:def item)
                            nm (:source-name fdef)
                            hkw (qualify-helper-name spec-info nm)]
                        (if (= hkw entry-kw)
                          ;; Entry function: record declaration, lower later
                          ;; against the FINAL module env (shader-invocation time).
                          (update acc :seen-fns conj nm)
                          (let [param-reads (volatile! [])
                                constant-reads (volatile! [])
                                lctx (-> base-ctx
                                         (assoc :param-reads param-reads)
                                         (assoc :constant-reads constant-reads))
                                res (lower-helper-def lctx spec-info hkw fdef
                                                      (get-in acc [:env :locals]))]
                            ;; R3 P1-2: helper bodies are inlined with only their
                            ;; own params in scope, so a declaration-time read of a
                            ;; module INPUT (a module-global not yet bound at this
                            ;; declaration) is structurally inadmissible — refuse
                            ;; cleanly at the exact read node instead of emitting a
                            ;; body admission would reject as an opaque
                            ;; `:unbound-param` (Codex R3 repro (a)).
                            (when-let [[pkw rpath] (first @param-reads)]
                              (refuse! :unbound-variable rpath
                                       (str "Module input '" (name pkw)
                                            "' is read inside helper '" nm
                                            "' before any module-level binding for it is declared;"
                                            " declaration-time helper lowering cannot observe future bindings")
                                       {:input pkw :function nm}))
                            (let [rt (infer-uast-type (:body res) base-ctx {:param-types {}})
                                  acc' (-> acc
                                           (update :seen-fns conj nm)
                                           (assoc-in [:helpers hkw] {:params (:params res)
                                                                     :body (:body res)})
                                           (assoc-in [:calls hkw] (:invoked res))
                                           (cond-> (seq @constant-reads)
                                             (assoc-in [:creads hkw] {:pos pos
                                                                      :name nm
                                                                      :reads @constant-reads})))]
                              (if rt (assoc-in acc' [:ret-types hkw] rt) acc')))))

                      :assign
                      (let [{:keys [name rhs rhs-path]} (:assign item)
                            env (:env acc)
                            invoked (volatile! [])
                            assign-ctx (assoc base-ctx :invoked-helpers invoked)
                            v (lower-expr assign-ctx env rhs nil rhs-path)
                            ;; R3 P1-2: transitive declaration check — every helper
                            ;; this initializer invokes, directly or through
                            ;; already-declared helpers, must be declared here.
                            _ (check-invoked-declared! base-ctx spec-info helper-defs-with-entry
                                                       entry-kw (:seen-fns acc) (:calls acc)
                                                       env invoked)]
                        (assoc-in acc [:env :locals (symbol name)] v))

                      :expr
                      ;; R4/R5/R6 P1-2: EVERY executable module expression —
                      ;; including the ENTRY expression — lowers exactly ONCE at
                      ;; its declaration-order position, against ONLY the
                      ;; bindings visible there. Non-entry statements validate
                      ;; for dependency closure (`g()` or `1.0 + g()` before
                      ;; `def h` refuses); the ENTRY expression lowers with the
                      ;; declared output type and its result is stashed for
                      ;; entry assembly (R6: `g(); def g(): ...`, `x; x = 0.75`,
                      ;; and `heat; heat = 0.75` must not observe future module
                      ;; bindings — the entry lowers at ITS position, and the
                      ;; shared node budget charges exactly once with output
                      ;; literals typing against the output, R5). No-op `nil` /
                      ;; `:py/None` terminators stay skipped (P2-7 keeps
                      ;; refusing a trailing `nil` entry expression via the
                      ;; entry-assembly fallback).
                      (cond
                        (or (py-none-literal? (:stmt item))
                            (nil-literal? (:stmt item)))
                        acc

                        (and (= :expr entry-mode)
                             (= (:path item) (second (peek exprs))))
                        (let [env (:env acc)
                              out-type (:type (first (:outputs spec-info)))
                              invoked (volatile! [])
                              expr-ctx (-> base-ctx
                                           (assoc :function-return-types (:ret-types acc))
                                           (assoc :invoked-helpers invoked))
                              entry-uast (lower-expr expr-ctx env (:stmt item) out-type (:path item))
                              _ (check-invoked-declared! base-ctx spec-info helper-defs-with-entry
                                                         entry-kw (:seen-fns acc) (:calls acc)
                                                         env invoked)]
                          (assoc acc :entry-expr-result entry-uast))

                        :else
                        (let [env (:env acc)
                              invoked (volatile! [])
                              expr-ctx (assoc base-ctx :invoked-helpers invoked)
                              _ (lower-expr expr-ctx env (:stmt item) nil (:path item))
                              _ (check-invoked-declared! base-ctx spec-info helper-defs-with-entry
                                                         entry-kw (:seen-fns acc) (:calls acc)
                                                         env invoked)]
                          acc))))
                  {:env init-mod-env
                   :seen-fns #{}
                   :helpers (:functions spec-info)
                   :calls {}
                   :ret-types {}
                   :creads {}}
                  (map-indexed vector (:ordered parsed)))
          mod-env (:env seq-state)
          module-locals (:locals mod-env)
          ;; Helper functions were lowered at their declaration positions above;
          ;; their recorded invoke edges feed direct & mutual recursion detection.
          lowered-helpers (:helpers seq-state)
          helper-calls (:calls seq-state)
          helper-ret-types (:ret-types seq-state)
          ;; R4 P1-2: conservative stale-capture refusal — a helper's frozen
          ;; constant read must not be shadowed by any LATER module assignment.
          _ (doseq [[_ {:keys [pos name reads]}] (:creads seq-state)
                    [s _ rpath] reads
                    :let [ap (get assign-pos s)]
                    :when (and ap (> ap pos))]
              (refuse! :unbound-variable rpath
                       (str "Constant '" s "' captured by helper '" name
                            "' is shadowed by a later module assignment;"
                            " declaration-time helper lowering cannot observe future bindings")
                       {:name s :function name}))
          _ (check-helper-cycles! helper-calls)
          ;; Lower entry body for declared output(s)
          out0 (first (:outputs spec-info))
          _ (when (> (count (:outputs spec-info)) 1)
              (refuse! :unsupported-multi-output [:spec :outputs]
                       "Single-expression Yin AST lowering currently expects 1 declared output; pass one output in :outputs"))
          entry-invoked (volatile! [])
          entry-ctx (cond-> (assoc base-ctx
                                   :function-return-types helper-ret-types
                                   :invoked-helpers entry-invoked)
                      entry-kw (-> (update :call-stack conj entry-kw)
                                   (update :call-stack-vec conj entry-kw)))
          entry-body
          (case entry-mode
            :fn
            (let [eenv (bind-entry-params entry-ctx entry-target module-locals)]
              (case (:kind entry-target)
                :clj-fn (lower-expr entry-ctx eenv (:body entry-target) (:type out0) (:body-path entry-target))
                :py-fn (lower-py-function-body entry-ctx eenv (:body entry-target) (:body-path entry-target) (:type out0))))

            :expr
            ;; R5/R6 P1-2: the ENTRY expression was already lowered exactly
            ;; ONCE by the declaration-order pass — at its own position, with
            ;; the bindings visible there and the declared output type — so
            ;; reuse the stashed result directly. The fallback only covers a
            ;; skipped no-op terminator entry (`nil`), which refuses here as
            ;; before (P2-7).
            (or (:entry-expr-result seq-state)
                (let [[last-e last-ep] (peek exprs)]
                  (lower-expr entry-ctx mod-env last-e (:type out0) last-ep))))
          ;; Also check for mutual recursion cycles passing through the entry function
          _ (when entry-kw
              (check-helper-cycles! (assoc helper-calls entry-kw @entry-invoked)))
          definition {:dao.postgraphics.model/definition (:id spec-info)
                      :version uast/version
                      :stage (:stage spec-info)
                      :inputs (:inputs spec-info)
                      :outputs (:outputs spec-info)
                      :constants (:constants spec-info)
                      :fields (:fields spec-info)
                      :textures (:textures spec-info)
                      :bodies {(:name out0) entry-body}
                      :functions lowered-helpers}]
      {:status :ok
       :definition definition
       :diagnostics []})))


;; =============================================================================
;; Public Lowering & Local Admission API (§5.2, §7.4)
;; =============================================================================

(defn source-ast-address
  "Canonical BLAKE3 content address (`:segment/blake3-<64-hex>`) of a canonical
   Yin Universal AST via `dao.jing/segment-key` (preserving symbols and all
   canonical CBOR payload types)."
  [yin-ast]
  (jing/segment-key yin-ast))


(defn policy-digest
  "Canonical BLAKE3 policy digest keyword (`:hash/blake3-<64-hex>`) derived
   from the effective local admission limits."
  [limits]
  (keyword "hash"
           (str "blake3-"
                (world/digest {:policy :dao.postgraphics.uast/local-admission-v1
                               :limits limits}))))


(defn lower-yin-ast
  "Pure, total lowering from canonical Yin Universal AST `yin-ast` and typed
   interface specification `spec` into a Layer 1 `:dao.postgraphics.model/definition`.

   Enforces bounded fail-fast structural validation BEFORE hashing or recursion,
   normalizes equivalent Clojure & Python constructs deterministically, and
   statically refuses closures, recursion, unbounded loops, host effects, heap
   allocations, and oversized ASTs with exact `:node-path` diagnostics."
  [yin-ast spec]
  (let [spec-res (validate-spec spec)]
    (if (not= :ok (:status spec-res))
      spec-res
      (let [{:keys [ast-depth ast-nodes]} (:policy spec-res)]
        (if-let [ast-err (bounded-check yin-ast [:root] ast-depth ast-nodes)]
          ast-err
          (if-not (plain-map? yin-ast)
            (refuse :malformed-ast [:root] "Yin Universal AST root must be a plain map")
            (try
              (lower-program yin-ast spec-res)
              (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) e
                (if-let [r (::refusal (ex-data e))]
                  r
                  (refuse :lowering-error [:root]
                          (str "Unexpected lowering failure: "
                               #?(:jolt (str e)
                                  :cljd (str e)
                                  :clj (.getMessage ^Throwable e)
                                  :default (str e)))))))))))))


(defn- normalize-uast-diagnostics
  [diags]
  (mapv (fn [d]
          (let [np (or (:node-path d) (:path d) [:root])]
            (assoc d :node-path (if (seq np) (vec np) [:root]))))
        diags))


(defn admit-yin-ast
  "Lower `yin-ast` under `spec`, run **local** `dao.postgraphics.uast/admit`
   under locally owned policy ceilings, compute the canonical content address
   of the original `yin-ast`, and attach a validated Stage-1 `:source-admission`
   provenance record (`dao.postgraphics.uast/source-admission-record`).

   Returns:
     {:status                    :ok
      :definition                <model-definition>
      :admitted                  <uast/admit result>
      :source-derivation         <validated Stage-1 derivation record>
      :source-derivation-address <:segment/blake3-...>
      :source-ast                <original yin-ast>
      :source-ast-address        <:segment/blake3-...>
      :diagnostics               []}
   or a structured `{:status :refused :reason ... :diagnostics [...]}` map."
  [yin-ast spec]
  (let [spec-res (validate-spec spec)]
    (if (not= :ok (:status spec-res))
      spec-res
      (let [lowered (lower-yin-ast yin-ast spec)]
        (if (not= :ok (:status lowered))
          lowered
          (let [definition (:definition lowered)
                uast-limits (get-in spec-res [:policy :uast-limits])
                admitted (uast/admit definition {:stage (:stage spec-res)
                                                 :limits uast-limits})]
            (if (not= :admitted (:status admitted))
              {:status :refused
               :reason (or (get-in admitted [:diagnostic :reason]) :admission-refused)
               :admission-refusal admitted
               :diagnostics (normalize-uast-diagnostics (:diagnostics admitted))}
              (let [src-ast-addr (try (source-ast-address yin-ast)
                                      (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) _
                                        nil))
                    restricted-addr (get-in admitted [:key :graph])
                    pol-digest (policy-digest (:limits admitted))
                    src-rec (when src-ast-addr
                              (uast/source-admission-record
                                {:source-ast src-ast-addr
                                 :frontend (:frontend spec-res)
                                 :restricted restricted-addr
                                 :policy pol-digest}))]
                (if-not (and src-rec (uast/derivation-record? src-rec))
                  (refuse :invalid-derivation-record [:derivation]
                          "Constructed Stage-1 source-admission derivation record failed validation")
                  {:status :ok
                   :definition definition
                   :admitted admitted
                   :source-derivation src-rec
                   :source-derivation-address (world/address src-rec)
                   :source-ast yin-ast
                   :source-ast-address src-ast-addr
                   :diagnostics []})))))))))


;; =============================================================================
;; Content-Addressed Provenance Store & Independent Replay (§5.2 Unitarity)
;; =============================================================================

(def ^:private provenance-store-entries-key :dao.postgraphics.provenance/entries)


(defn provenance-store
  "Return an empty pure immutable content-addressed provenance store.
   All store operations (`store-put`, `store-get`, `store-provenance`,
   `retrieve-source-ast`, `replay-from-derivation`) accept EITHER this pure
   immutable map OR any `dao.jing` byte-store handle (such as
   `dao.jing.mem/create-content-mem`)."
  []
  {provenance-store-entries-key {}})


(defn- jing-handle?
  [store]
  (and (plain-map? store)
       (fn? (:put-bytes-fn store))
       (fn? (:get-bytes-fn store))))


(defn- pure-store?
  [store]
  (and (plain-map? store)
       (plain-map? (get store provenance-store-entries-key))))


(defn- safe-address
  "Run bounded fail-fast structural validation BEFORE hashing `payload` with
   `dao.jing/segment-key`, converting any encoding failure into a structured
   `{:status :refused ...}` map (P2-8)."
  [payload path max-depth max-nodes]
  (if-let [err (bounded-check payload path max-depth max-nodes)]
    err
    (try
      {:status :ok :address (jing/segment-key payload)}
      (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) e
        (refuse :encoding-error path
                (str "Canonical encoding failed: " e))))))


(defn store-put
  "Content-address `payload` via canonical CBOR bytes and persist it into `store`
   (either a pure `provenance-store` or a `dao.jing` handle). Runs bounded
   structural validation BEFORE encoding (P2-8), verifies byte-for-byte
   equality on digest hit, and fails closed on collision."
  [store payload]
  (if-let [err (bounded-check payload [:store :payload] max-yin-ast-depth max-yin-ast-nodes)]
    err
    (cond
      (jing-handle? store)
      (try
        (let [addr (jing/materialize! store payload)]
          {:status :ok :store store :address addr})
        (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) e
          (refuse :store-error [:store] (str "DaoJing materialize failed: " e))))

      (pure-store? store)
      (try
        (let [bs (jing/canonical-bytes payload)
              addr (jing/segment-key payload)
              entries (get store provenance-store-entries-key)
              existing (get entries addr)]
          (if existing
            (if (cbor/bytes= existing bs)
              {:status :ok :store store :address addr}
              (refuse :digest-collision [:store addr]
                      "Content-addressed store detected unequal bytes at identical address"))
            {:status :ok
             :store (assoc-in store [provenance-store-entries-key addr] bs)
             :address addr}))
        (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) e
          (refuse :store-error [:store] (str "Canonical encoding failed: " e))))

      :else
      (refuse :invalid-store [:store]
              "Expected a provenance-store map or dao.jing byte-store handle"))))


(defn store-get
  "Retrieve and hash-verify the payload stored at BLAKE3 content address `address`."
  [store address]
  (cond
    (not (world/content-address? address))
    (refuse :invalid-address [:store :address]
            "Provenance lookup requires a canonical BLAKE3 :segment/blake3-... address"
            {:address address})

    (jing-handle? store)
    (try
      (let [v (jing/get store address ::missing)]
        (if (= ::missing v)
          (refuse :not-found [:store address] "Content address not found in DaoJing store")
          {:status :ok :value v :address address}))
      (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) e
        (refuse :integrity-error [:store address]
                (str "Stored bytes failed hash verification: " e))))

    (pure-store? store)
    (let [entries (get store provenance-store-entries-key)]
      (if-let [bs (get entries address)]
        (try
          {:status :ok
           :value (jing/segment-value address bs)
           :address address}
          (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) e
            (refuse :integrity-error [:store address]
                    (str "Stored bytes failed hash verification: " e))))
        (refuse :not-found [:store address] "Content address not found in provenance store")))

    :else
    (refuse :invalid-store [:store]
            "Expected a provenance-store map or dao.jing byte-store handle")))


(defn store-provenance
  "Persist `source-ast`, Stage-1 `source-derivation`, and optional Stage-2
   `target-derivation` into `store`, running bounded validation BEFORE hashing
   (P2-8) and verifying hash links between every stage.

   Arities:
   - `(store-provenance store records-map)` where `records-map` carries any of
     `:source-ast`, `:source-derivation`, `:target-derivation` (or `:derivation`
     from `wgpu-uast/compile-wgsl`).
   - `(store-provenance store admit-result target-derivation)`"
  ([store records]
   (if-not (plain-map? records)
     (refuse :invalid-records [:provenance] "Provenance records must be a plain map")
     (let [source-ast (:source-ast records)
           src-rec (:source-derivation records)
           tgt-rec (or (:target-derivation records)
                       (when (and (plain-map? (:derivation records))
                                  (= :target-lowering
                                     (get-in records [:derivation :dao.postgraphics.derivation/kind])))
                         (:derivation records)))
           ast-addr-res (when (some? source-ast)
                          (safe-address source-ast [:provenance :source-ast]
                                        max-yin-ast-depth max-yin-ast-nodes))
           src-bound-err (when (some? src-rec)
                           (bounded-check src-rec [:provenance :source-derivation]
                                          max-spec-depth max-spec-nodes))
           tgt-bound-err (when (some? tgt-rec)
                           (bounded-check tgt-rec [:provenance :target-derivation]
                                          max-spec-depth max-spec-nodes))]
       (cond
         (and ast-addr-res (not= :ok (:status ast-addr-res)))
         ast-addr-res

         (some? src-bound-err)
         src-bound-err

         (some? tgt-bound-err)
         tgt-bound-err

         (and src-rec (not (and (uast/derivation-record? src-rec)
                                (= :source-admission (:dao.postgraphics.derivation/kind src-rec)))))
         (refuse :invalid-derivation-record [:provenance :source-derivation]
                 "Invalid Stage-1 :source-admission derivation record")

         (and tgt-rec (not (and (uast/derivation-record? tgt-rec)
                                (= :target-lowering (:dao.postgraphics.derivation/kind tgt-rec)))))
         (refuse :invalid-derivation-record [:provenance :target-derivation]
                 "Invalid Stage-2 :target-lowering derivation record")

         (and ast-addr-res src-rec
              (not= (:address ast-addr-res)
                    (:dao.postgraphics.derivation/source-ast src-rec)))
         (refuse :provenance-mismatch [:provenance :source-ast]
                 "Stage-1 derivation :source-ast address does not match canonical address of :source-ast")

         (and src-rec tgt-rec
              (not= (world/address src-rec)
                    (:dao.postgraphics.derivation/parent tgt-rec)))
         (refuse :provenance-mismatch [:provenance :target-derivation]
                 "Stage-2 derivation :parent address does not match Stage-1 :source-derivation address")

         :else
         (let [items (cond-> []
                       (some? source-ast) (conj [:source-ast source-ast])
                       (some? src-rec) (conj [:source-derivation src-rec])
                       (some? tgt-rec) (conj [:target-derivation tgt-rec]))]
           (if (empty? items)
             (refuse :invalid-records [:provenance]
                     "Expected at least one of :source-ast, :source-derivation, or :target-derivation")
             (reduce (fn [acc [k payload]]
                       (if (not= :ok (:status acc))
                         (reduced acc)
                         (let [r (store-put (:store acc) payload)]
                           (if (= :ok (:status r))
                             (-> acc
                                 (assoc :store (:store r))
                                 (assoc-in [:addresses k] (:address r)))
                             (reduced r)))))
                     {:status :ok :store store :addresses {}}
                     items)))))))
  ([store admit-result target-derivation]
   (if-not (plain-map? admit-result)
     (refuse :invalid-records [:provenance] "Admission result must be a plain map")
     (store-provenance store
                       (assoc (select-keys admit-result [:source-ast :source-derivation])
                              :target-derivation
                              (if (and (plain-map? target-derivation)
                                       (contains? target-derivation :derivation))
                                (:derivation target-derivation)
                                target-derivation))))))


(defn retrieve-source-ast
  "Walk immutable derivation provenance in `store` starting ONLY from a Stage-2
   `:target-lowering` record (or its address) OR a Stage-1 `:source-admission`
   record (or its address) to retrieve and hash-verify the original Yin
   Universal AST (§5.2 unitarity), running bounded validation BEFORE hashing (P2-8)."
  [store derivation-or-address]
  (let [resolved (if (world/content-address? derivation-or-address)
                   (store-get store derivation-or-address)
                   (if-let [err (bounded-check derivation-or-address [:derivation]
                                               max-spec-depth max-spec-nodes)]
                     err
                     {:status :ok :value derivation-or-address}))]
    (if (not= :ok (:status resolved))
      resolved
      (let [rec (:value resolved)]
        (if-not (and (plain-map? rec) (uast/derivation-record? rec))
          (refuse :invalid-derivation-record [:derivation]
                  "Expected a valid Stage-1 or Stage-2 derivation record")
          (let [[tgt-rec src-res]
                (case (:dao.postgraphics.derivation/kind rec)
                  :target-lowering
                  [rec (store-get store (:dao.postgraphics.derivation/parent rec))]
                  :source-admission
                  [nil {:status :ok :value rec :address (world/address rec)}])]
            (if (not= :ok (:status src-res))
              src-res
              (let [src-rec (:value src-res)
                    src-addr (or (:address src-res) (world/address src-rec))]
                (if-not (and (plain-map? src-rec)
                             (uast/derivation-record? src-rec)
                             (= :source-admission (:dao.postgraphics.derivation/kind src-rec)))
                  (refuse :invalid-derivation-record [:derivation :parent]
                          "Parent record is not a valid Stage-1 :source-admission record")
                  (let [ast-addr (:dao.postgraphics.derivation/source-ast src-rec)
                        ast-res (store-get store ast-addr)]
                    (if (not= :ok (:status ast-res))
                      ast-res
                      (if-let [ast-err (bounded-check (:value ast-res) [:derivation :source-ast]
                                                      max-yin-ast-depth max-yin-ast-nodes)]
                        ast-err
                        (cond-> {:status :ok
                                 :source-ast (:value ast-res)
                                 :source-ast-address ast-addr
                                 :source-derivation src-rec
                                 :source-derivation-address src-addr}
                          tgt-rec (assoc :target-derivation tgt-rec))))))))))))))


(defn replay-from-derivation
  "Independent unitarity replay after cache eviction (§5.2, §10 wgsl-8):
   starting ONLY from `derivation-or-address` and content-addressed `store`,
   retrieves the original Yin Universal AST, re-lowers and locally re-admits it
   from scratch under `spec`, and checks BOTH:
   - `:graph-equivalent?` — re-derived restricted UAST graph address equals
     recorded `:dao.postgraphics.derivation/restricted` (refuses `:replay-mismatch`
     if not), AND
   - `:policy-match?` & `:stage1-match?` — re-derived `:policy` digest and
     Stage-1 `source-derivation-address` exactly equal the recorded Stage-1
     derivation record (P2-9).
   Sets `:verified? true` ONLY when restricted graph, recorded policy, AND exact
   Stage-1 derivation address all match."
  [store derivation-or-address spec]
  (let [ret (retrieve-source-ast store derivation-or-address)]
    (if (not= :ok (:status ret))
      ret
      (let [src-rec (:source-derivation ret)
            recorded-fe (:dao.postgraphics.derivation/frontend src-rec)
            recorded-restricted (:dao.postgraphics.derivation/restricted src-rec)
            recorded-policy (:dao.postgraphics.derivation/policy src-rec)
            recorded-src-addr (:source-derivation-address ret)
            spec-err (when (plain-map? spec)
                       (bounded-check spec [:spec] max-spec-depth max-spec-nodes))]
        (cond
          (not (plain-map? spec))
          (refuse :invalid-spec [:spec] "Replay specification must be a plain map")

          (some? spec-err)
          spec-err

          (and (contains? spec :frontend) (not= (:frontend spec) recorded-fe))
          (refuse :frontend-mismatch [:spec :frontend]
                  "Replay :frontend does not match recorded Stage-1 derivation :frontend"
                  {:expected recorded-fe :actual (:frontend spec)})

          :else
          (let [replay-spec (assoc spec :frontend recorded-fe)
                re-admitted (admit-yin-ast (:source-ast ret) replay-spec)]
            (if (not= :ok (:status re-admitted))
              re-admitted
              (let [re-graph-addr (get-in re-admitted [:admitted :key :graph])
                    re-policy (get-in re-admitted [:source-derivation :dao.postgraphics.derivation/policy])
                    re-src-addr (:source-derivation-address re-admitted)
                    graph-equiv? (= re-graph-addr recorded-restricted)
                    policy-match? (= re-policy recorded-policy)
                    stage1-match? (and (= re-src-addr recorded-src-addr)
                                       (= (:source-derivation re-admitted) src-rec))
                    exact-verified? (and graph-equiv? policy-match? stage1-match?)]
                (if-not graph-equiv?
                  (refuse :replay-mismatch [:derivation :restricted]
                          "Independent replay produced a different restricted UAST graph address"
                          {:recorded recorded-restricted :replayed re-graph-addr})
                  (assoc re-admitted
                         :retrieved ret
                         :graph-equivalent? true
                         :policy-match? policy-match?
                         :stage1-match? stage1-match?
                         :verified? exact-verified?))))))))))
