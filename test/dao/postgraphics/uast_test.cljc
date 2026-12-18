(ns dao.postgraphics.uast-test
  "dao.postgraphics.uast against v11 §2.1.2 (:108-110).

   Gate row (dao.postgraphics.v11.md:527): a heat-ramp CPU definition and a
   custom velvet scattering model are admitted and evaluated, and the
   divergent-derivative and recursive negative fixtures are refused. Every
   exclusion of §2.1.2 is refused with its own reason: recursion, dynamic
   allocation, captured functions, indirect calls, effects, unproven
   indexing, derivative use outside its legal stage or in divergent
   control."
  (:require [clojure.test :refer [are deftest is testing]]
            [dao.jing :as jing]
            [dao.postgraphics.profile :as profile]
            [dao.postgraphics.profile-test :as ft]
            [dao.postgraphics.uast :as u]
            [dao.postgraphics.world :as w]))


(defn model
  "A model definition or evaluator fixture by file name."
  [name]
  (ft/read-fixture (str "models/" name ".edn")))


(defn refused-reasons
  "The distinct reasons of a refused admission."
  [result]
  (into #{} (map :reason) (:diagnostics result)))


(defn refused?
  [result reason]
  (boolean (some #(= reason (:reason %)) (:diagnostics result))))


(defn refusal-reason-of
  "The refusal class thunk throws with, or nil when it answers."
  [thunk]
  (w/refusal-reason (ft/refusal-of thunk)))


(def heat-ramp
  "The §3.2 heat-ramp closure (v11:176, :194)."
  (model "heat_ramp"))


(def velvet
  "The custom velvet scattering model (v11:97, :104)."
  (model "velvet"))


(defn probe
  "A smallest definition of one output, with the bodies, fields, inputs,
   constants, textures and functions given."
  [output-type body & {:keys [fields inputs constants textures functions stage]}]
  (cond-> {:dao.postgraphics.model/definition :hash/probe
           :version 1
           :stage (or stage :fragment)
           :inputs (vec inputs)
           :outputs [{:name :material/out :type output-type
                      :units (keyword (u/type-text output-type)) :domain :probe}]
           :bodies {:material/out body}
           :constants (vec constants)
           :fields (vec fields)
           :textures (vec textures)
           :functions (or functions {})}))


(def heat-input
  {:name :sim/heat :type :f32 :range [0 1] :uniform false
   :units :kelvin :domain :temperature})


(def zero
  {:type :literal :value 0.0 :value-type :f32})


(def heat
  {:type :param :name :sim/heat})


(defn call
  [op & args]
  {:type :call :op op :args (vec args)})


(defn lits
  "A scalar literal of type t."
  [value t]
  {:type :literal :value value :value-type t})


(defn constant
  "A typed constant."
  [name t value]
  {:name name :type t :value value})


(defn- magnitude
  [x]
  (if (neg? x) (- x) x))


(defn within?
  [tolerance expected actual]
  (if (vector? expected)
    (and (vector? actual) (= (count expected) (count actual))
         (every? true? (map (fn [e a] (within? tolerance e a)) expected actual)))
    (and (number? actual) (<= (magnitude (- expected actual)) tolerance))))


(defn evaluate
  [admitted params fields]
  (get-in (u/evaluate admitted {:params params :fields fields}) [:outputs]))


;; -----------------------------------------------------------------------------
;; The admitted fixtures
;; -----------------------------------------------------------------------------


(deftest the-heat-ramp-and-velvet-definitions-are-admitted
  (let [hot (u/admit heat-ramp)
        soft (u/admit velvet)]
    (is (= :admitted (:status hot)))
    (is (= :admitted (:status soft)))
    (is (= :fragment (:stage hot)))
    (is (= {:material/radiance [:vec :f32 3]} (:types hot)))
    (is (= {:material/radiance :varying} (:uniformity hot))
        "the heat input varies per element, so does the radiance")
    (is (= 0 (:work hot)) "no fold, no iterations")
    (is (= {:material/brdf :f32} (:types soft)))
    (is (= {:material/brdf :varying} (:uniformity soft))
        "the view angle varies; the uniform roughness does not make it uniform")
    (is (= 4 (:work soft)) "one bounded fold of four iterations")
    (is (= u/default-limits (:limits hot)))
    (is (nil? (:diagnostics hot)))
    (is (nil? (:diagnostics soft)))
    (testing "what is proved rides along"
      (is (= [:vec :f32 3] (get-in hot [:proofs :material/radiance :type])))
      (is (false? (get-in hot [:proofs :material/radiance :uniform])))
      (is (nil? (get-in hot [:proofs :material/radiance :range])))
      (is (map? (get hot :graph)))
      (is (= (count (:graph hot)) 8) "the graph carries exactly the definition's parts"))))


(deftest the-graph-address-is-the-canonical-blake3-of-the-graph
  (let [hot (u/admit heat-ramp)
        graph (get hot :graph)]
    (is (w/content-address? (get-in hot [:key :graph])))
    (is (= (get-in hot [:key :graph]) (w/address graph)))
    (is (= (get-in hot [:key :graph])
           (keyword "segment" (str "blake3-" (w/digest graph)))))
    (is (= :blake3 (jing/segment-algorithm (get-in hot [:key :graph]))))
    (is (not= (get-in hot [:key :graph]) (get-in (u/admit velvet) [:key :graph])))
    (is (= (get-in hot [:key :graph])
           (get-in (u/admit (update heat-ramp :constants
                                    (fn [constants]
                                      (mapv (fn [c]
                                              (cond-> c
                                                (= 1.0 (:value c)) (assoc :value 1)))
                                            constants))))
                   [:key :graph]))
        "1.0 and 1 are one constant: the graph address does not depend on spelling")
    (is (not= (get-in hot [:key :graph])
              (get-in (u/admit (assoc-in heat-ramp [:outputs 0 :range] [0 2]))
                      [:key :graph]))
        "a declared evaluation bound is part of the graph")
    (is (= (get hot :key) (select-keys (get hot :key) [:graph :stage :uniformity :constants])))))


(deftest the-cpu-evaluator-answers-the-fixture-samples
  (doseq [[definition fixture admitted]
          [[heat-ramp (model "heat_ramp_eval") (u/admit heat-ramp)]
           [velvet (model "velvet_eval") (u/admit velvet)]]]
    (let [tolerance (:tolerance fixture)
          lobes (:lobes fixture [0.5 0.3 0.15 0.05])
          outputs (into #{} (map :name (:outputs definition)))]
      (is (pos? (count (:samples fixture))))
      (doseq [sample (:samples fixture)]
        (testing (str (:definition fixture) ": " (:case sample))
          (let [params (into {} (remove (fn [[k _]]
                                          (or (= k :case) (contains? outputs k))))
                             sample)
                values (evaluate admitted params {:field/velvet-lobes lobes})
                spelled (evaluate admitted
                                  (into {} (map (fn [[k v]] [k (* 1.0 v)]) params))
                                  {:field/velvet-lobes (mapv #(* 1.0 %) lobes)})]
            (is (= outputs (set (keys values))))
            (doseq [output outputs]
              (is (within? tolerance (output sample) (output values)))
              (is (within? tolerance (output sample) (output spelled))
                  "an input or field spelled as an integral float is the same value"))))))))


(deftest the-cpu-evaluator-refuses-what-it-cannot-answer
  (let [hot (u/admit heat-ramp)
        soft (u/admit velvet)
        soft-params {:material/cos-theta 0.5 :material/roughness 1}
        refuses (fn [reason thunk]
                  (is (= reason (refusal-reason-of thunk))))]
    (refuses :input-missing #(u/evaluate hot {:params {} :fields {}}))
    (refuses :input-missing #(u/evaluate soft {:params soft-params :fields {}}))
    (refuses :index-out-of-range
             #(u/evaluate soft {:params soft-params
                                :fields {:field/velvet-lobes [0.5 0.3]}}))
    (is (= {:material/radiance [0.55 0.30000000000000004 0.3]}
           (evaluate hot {:sim/heat 0.3} {}))
        "the evaluator takes params and fields without the wrapper maps")
    (let [division (u/admit (probe :f32 (call :div heat zero) :inputs [heat-input]))]
      (is (= :admitted (:status division)))
      (refuses :nonfinite-output #(evaluate division {:sim/heat 0} {}))
      (refuses :nonfinite-output #(evaluate division {:sim/heat 1} {})))
    (let [bounded (u/admit (probe :f32 heat :inputs [heat-input]))
          declared (-> (probe :f32 heat :inputs [heat-input])
                       (assoc-in [:outputs 0 :range] [0 0.5])
                       u/admit)]
      (refuses :output-out-of-bounds #(evaluate declared {:sim/heat 1} {}))
      (is (= {:material/out 0.25} (evaluate declared {:sim/heat 0.25} {})))
      (is (= {:material/out 1.0} (evaluate bounded {:sim/heat 1.0} {}))))
    (let [derivative (u/admit (probe :f32 (call :dpdx heat) :inputs [heat-input]))]
      (is (= :admitted (:status derivative))
          "a derivative in uniform control in the fragment stage is admitted")
      (refuses :derivative-unevaluable #(evaluate derivative {:sim/heat 0.5} {})))))


;; -----------------------------------------------------------------------------
;; Index proofs (v11:110 "unproven indexing")
;; -----------------------------------------------------------------------------


(def column-field
  {:name :field/column :type :f32 :length 4})


(def index-inputs
  [{:name :sim/index :type :i32 :range [0 9] :units :index :domain :probe}
   {:name :sim/narrow :type :i32 :range [0 3] :units :index :domain :probe}
   {:name :sim/wide :type :i32 :units :index :domain :probe}])


(def index-constants
  [(constant :material/three :i32 3) (constant :material/ten :i32 10)])


(defn read-at
  [index]
  {:type :read :field :field/column :index index})


(defn probe-read
  [index]
  (probe :f32 (read-at index)
         :fields [column-field] :inputs index-inputs :constants index-constants))


(defn param
  [name]
  {:type :param :name name})


(defn combine
  [& scalars]
  {:type :combine :of (vec scalars)})


(defn const
  [name]
  {:type :constant :name name})


(deftest a-field-read-index-is-proved-within-the-field-by-interval-arithmetic
  (are [index] (= :admitted (:status (u/admit (probe-read index))))
    (lits 3 :i32)
    (const :material/three)
    (param :sim/narrow)
    (call :mod (param :sim/index) (lits 4 :i32))
    (call :clamp (param :sim/index) (lits 0 :i32) (const :material/three))
    (call :min (param :sim/index) (const :material/three))
    (call :add (param :sim/narrow) (lits 0 :i32)))
  (are [index] (refused? (u/admit (probe-read index)) :unproven-index)
    (const :material/ten)
    (param :sim/index)
    (param :sim/wide)
    (call :add (param :sim/index) (lits 100 :i32))
    (call :mul (param :sim/narrow) (param :sim/narrow))
    (call :mul (param :sim/narrow) (param :sim/narrow))
    (call :sub (lits 0 :i32) (param :sim/narrow)))
  (are [index reason] (refused? (u/admit (probe-read index)) reason)
    (lits 3 :f32) :index-integer-required
    (call :f32 (lits 1 :i32)) :index-integer-required
    heat :index-integer-required
    (lits "3" :i32) :literal-invalid)
  (let [admitted (u/admit (probe-read (call :mod (param :sim/index) (lits 4 :i32))))]
    (is (= {:material/out :f32} (:types admitted))))
  (testing "the diagnostic carries the path and the proof that failed"
    (let [diagnostic (:diagnostic (u/admit (probe-read (param :sim/index))))]
      (is (profile/diagnostic? diagnostic))
      (is (= :semantic (:stage diagnostic)))
      (is (= :hash/probe (:source diagnostic)))
      (is (= [:bodies :material/out] (:node-path diagnostic)))
      (is (= :index (:requirement diagnostic)))
      (is (= {:range [0 9] :length 4} (:evidence diagnostic)))
      (is (= :hash/probe (:source diagnostic))))))


(deftest a-component-is-a-fixed-literal-index-into-a-vector
  (let [vec3 (combine zero zero zero)
        component (fn [of index] {:type :component :of of :index index})
        probe-component (fn [node]
                          (u/admit (probe :f32 node :inputs [heat-input])))]
    (is (= :admitted (:status (probe-component (component vec3 2)))))
    (is (refused? (probe-component (component vec3 4)) :unproven-index))
    (is (refused? (probe-component (component vec3 -1)) :unproven-index))
    (is (refused? (probe-component (component vec3 heat)) :unproven-index))
    (is (refused? (probe-component (component heat 0)) :vector-required))
    (is (= {:material/out [:vec :f32 2]}
           (:types (u/admit (probe [:vec :f32 2]
                                   {:type :combine :of [(component vec3 0) (component vec3 1)]}
                                   :inputs [heat-input])))))))


;; -----------------------------------------------------------------------------
;; Bounded folds (v11:110 "bounded folds", "Prove literal or specialized
;; loop bounds, total work and fixed output size")
;; -----------------------------------------------------------------------------


(def accumulator-field
  {:name :field/accumulator :type :f32 :length 16})


(defn fold
  [count body]
  {:type :fold :over :field/accumulator :count count :init zero :body body})


(defn sum-body
  []
  (call :add {:type :fold/acc} {:type :fold/element}))


(defn probe-fold
  [count]
  (probe :f32 (fold count (sum-body))
         :fields [accumulator-field] :inputs index-inputs
         :constants [(constant :material/four :i32 4)]))


(deftest a-fold-count-is-a-literal-or-a-typed-constant-within-the-loop-bound
  (are [count] (= :admitted (:status (u/admit (probe-fold count))))
    (lits 4 :i32)
    (lits 0 :i32)
    (lits 64 :i32)
    (const :material/four))
  (is (= 4 (:work (u/admit (probe-fold (const :material/four))))))
  (is (= 0 (:work (u/admit (probe-fold (lits 0 :i32))))))
  (are [count reason] (refused? (u/admit (probe-fold count)) reason)
    (param :sim/narrow) :unproven-bound
    (param :sim/wide) :unproven-bound
    (call :add (param :sim/narrow) (lits 1 :i32)) :unproven-bound
    (lits 65 :i32) :loop-bound
    (lits -1 :i32) :loop-bound
    (lits 4 :f32) :count-integer-required
    (call :mod (param :sim/index) (const :material/four)) :unproven-bound)
  (let [diagnostic (:diagnostic (u/admit (probe-fold (lits 65 :i32))))]
    (is (= [:bodies :material/out :count] (:node-path diagnostic)))
    (is (= {:count 65 :limit 64} (:evidence diagnostic)))))


(deftest nested-folds-stay-within-the-work-bound
  (let [outer (fold (lits 64 :i32) (fold (lits 64 :i32) (sum-body)))]
    (is (= :admitted (:status (u/admit (probe :f32 outer :fields [accumulator-field])))))
    (is (= 4096 (:work (u/admit (probe :f32 outer :fields [accumulator-field])))))
    (let [refused (u/admit (probe :f32 outer :fields [accumulator-field])
                           {:limits {:max-work 1024}})]
      (is (refused? refused :work-exceeded))
      (is (= {:work 4096 :limit 1024}
             (:evidence (:diagnostic refused))))
      (is (= [:bodies :material/out :body :count]
             (:node-path (:diagnostic refused)))
          "the inner fold is where the product exceeds the bound")
      (is (= :count (:requirement (:diagnostic refused)))))
    (let [tight (u/admit (probe :f32 (fold (lits 8 :i32) (sum-body))
                                :fields [accumulator-field])
                         {:limits {:loop-bound 4}})]
      (is (refused? tight :loop-bound))
      (is (refused? (u/admit (probe :f32 (fold (lits 8 :i32) (sum-body))
                                    :fields [accumulator-field])
                             {:limits {:max-nodes 4}})
                    :complexity-budget)))
    (testing "a fold's index is proved in range, and carries its type"
      (let [counted (probe :i32
                           (assoc (fold (const :material/four) {:type :fold/index})
                                  :init (lits 0 :i32))
                           :fields [accumulator-field]
                           :constants [(constant :material/four :i32 4)])
            admitted (u/admit counted)]
        (is (= :admitted (:status admitted)))
        (is (= {:material/out :i32} (:types admitted)))
        (is (= {:material/out [0 3]} (:range admitted)))
        (is (= {:material/out :uniform} (:uniformity admitted)))
        (is (= {:material/out 3} (evaluate admitted {} {}))
            "the accumulator ends as the last fold index")
        (is (refused? (u/admit (assoc counted :outputs
                                      [{:name :material/out :type :f32
                                        :units :f32 :domain :probe}]))
                      :type-mismatch))))))


(deftest fold-bindings-are-bound-only-inside-their-fold
  (are [body] (refused? (u/admit (probe :f32 body :fields [accumulator-field]))
                        :unbound-binding)
    {:type :fold/acc}
    {:type :fold/element}
    {:type :fold/index}
    (call :add {:type :fold/acc} zero))
  (is (refused? (u/admit (probe :f32 (fold (lits 2 :i32) (call :combine zero zero zero))
                                :fields [accumulator-field]))
                :type-mismatch)
      "the body must produce the accumulator's type")
  (is (refused? (u/admit (probe :f32 (fold (lits 2 :i32) (sum-body))))
                :unbound-field)
      "the folded field must be declared"))


;; -----------------------------------------------------------------------------
;; Textures and derivatives (v11:110 "Track uniformity through branches and
;; loops")
;; -----------------------------------------------------------------------------


(def albedo
  {:name :material/albedo :kind :texture-2d :format :rgba8unorm
   :components [:vec :f32 4]})


(def uv-inputs
  [{:name :material/uv :type [:vec :f32 2] :uniform false :units :uv
    :domain :texture}
   {:name :material/uv-uniform :type [:vec :f32 2] :uniform true :units :uv
    :domain :texture}])


(defn sample
  "A texture sample; implicit level of detail unless :lod is given."
  [& {:keys [at lod texture]}]
  (cond-> {:type :sample :texture (or texture :material/albedo)
           :at (or at (param :material/uv))}
    (some? lod) (assoc :lod lod)))


(defn probe-sample
  [node & [stage]]
  (probe [:vec :f32 4] node :textures [albedo] :inputs (conj uv-inputs heat-input)
         :stage (or stage :fragment)))


(def divergent
  "An if whose test varies per element."
  (fn [then else]
    {:type :if :test (call :less heat (lits 0.6 :f32)) :then then :else else}))


(deftest an-implicit-derivative-runs-only-in-the-fragment-stage-and-only-in-uniform-control
  (let [vec-of (fn [node] {:type :combine :of [node node node node]})
        scalar (fn [node] (probe :f32 node :inputs [heat-input]))]
    (are [node stage] (= :admitted (:status (u/admit (probe-sample node stage))))
      (sample :lod zero) :fragment
      (sample :lod zero) :vertex
      (sample :lod zero) :compute
      (sample) :fragment
      (sample :at (param :material/uv-uniform)) :fragment
      (sample :lod heat) :fragment
      (divergent (sample :lod zero) (vec-of zero)) :fragment
      (divergent (vec-of (lits 1 :f32)) (vec-of heat)) :fragment
      (divergent (vec-of zero) (sample :lod heat)) :fragment)
    (are [node] (= :admitted (:status (u/admit (scalar node))))
      (call :dpdx heat)
      (call :fwidth heat)
      (call :dpdy heat))
    (are [node stage reason] (refused? (u/admit (probe-sample node stage)) reason)
      (sample) :vertex :derivative-stage
      (sample) :compute :derivative-stage
      (divergent (sample) (vec-of zero)) :fragment :derivative-in-divergent
      (divergent (vec-of zero) (sample)) :fragment :derivative-in-divergent)
    (are [node stage reason] (refused? (u/admit (scalar node) {:stage stage}) reason)
      (call :dpdx heat) :vertex :derivative-stage
      (call :dpdy heat) :compute :derivative-stage
      (call :fwidth heat) :compute :derivative-stage)
    (let [divergent-scalar (u/admit (probe :f32 (divergent (call :dpdx heat) heat)
                                           :inputs [heat-input]))]
      (is (refused? divergent-scalar :derivative-in-divergent))
      (is (= [:bodies :material/out :then] (:node-path (:diagnostic divergent-scalar))))
      (is (= {:op :dpdx} (:evidence (:diagnostic divergent-scalar)))))
    (is (= {:material/out :varying}
           (:uniformity (u/admit (probe-sample (sample))))))
    (is (= {:material/out :uniform}
           (:uniformity (u/admit (probe-sample
                                   (sample :at (param :material/uv-uniform)
                                           :lod zero))))))
    (is (= {:material/out :varying}
           (:uniformity (u/admit (probe-sample
                                   (sample :at (param :material/uv-uniform)
                                           :lod heat))))))
    (are [node reason] (refused? (u/admit (probe-sample node)) reason)
      (sample :texture :material/undeclared) :undeclared-texture
      (sample :at heat) :type-mismatch
      (sample :lod zero :at (vec-of heat)) :type-mismatch
      (sample :lod (combine heat heat)) :type-mismatch)
    (let [admitted (u/admit (probe-sample (sample :lod zero)))
          values {:params {:material/uv [0.5 0.25] :sim/heat 0.5} :fields {}}]
      (is (= {:material/out [1 0.5 0.25 0]}
             (get-in (u/evaluate admitted
                                 (assoc values :samples
                                        {:material/albedo (fn [x y lod] [1 x y lod])}))
                     [:outputs])))
      (is (= :sample-required (refusal-reason-of #(u/evaluate admitted values)))))
    (is (= :admitted (:status (u/admit (assoc velvet :stage :vertex))))
        "velvet takes no derivative: it is admitted in any stage")))


(defn named
  [name body & params]
  {name {:params (vec params) :body body}})


(defn invoke
  [name & args]
  {:type :invoke :name name :args (vec args)})


(defn chain
  "n functions, each invoking the next; the last adds one."
  [n]
  (into {}
        (map (fn [i]
               (let [next (keyword "material" (str "f" (inc i)))]
                 [(keyword "material" (str "f" i))
                  (if (< (inc i) n)
                    {:params [:material/x]
                     :body (invoke next (param :material/x))}
                    {:params [:material/x]
                     :body (call :add (param :material/x) (lits 1 :f32))})]))
             (range n))))


(deftest named-calls-inline-acyclically-within-a-depth-bound
  (let [double (named :material/double (call :add (param :material/x) (param :material/x))
                      :material/x)
        admitted (u/admit (probe :f32 (invoke :material/double heat)
                                 :inputs [heat-input] :functions double))]
    (is (= :admitted (:status admitted)))
    (is (= {:material/out :varying} (:uniformity admitted)))
    (is (= {:material/out 0.6}
           (evaluate admitted {:sim/heat 0.3} {})))
    (is (= {:material/out 1.0}
           (evaluate (u/admit (probe :f32 (invoke :material/f0 heat)
                                     :inputs [heat-input] :functions (chain 9)))
                     {:sim/heat 0} {}))
        "nine nested inlines add one")
    (are [functions body reason]
         (refused? (u/admit (probe :f32 body :inputs [heat-input] :functions functions))
                   reason)
      {} (invoke :material/double heat) :function-unresolved
      double (invoke :material/double) :arity
      double (invoke :material/double heat heat) :arity
      double (invoke :material/double (call :combine heat heat heat)) :type-mismatch
      (named :material/self (invoke :material/self (param :material/x)) :material/x)
      (invoke :material/self heat) :recursion
      (merge (named :material/ping (invoke :material/pong (param :material/x)) :material/x)
             (named :material/pong (invoke :material/ping (param :material/x)) :material/x))
      (invoke :material/ping heat) :recursion
      (chain 12) (invoke :material/f0 heat) :inline-depth-exceeded
      double (invoke :material/foreign heat) :function-unresolved)
    (let [mutual (merge (named :material/ping (invoke :material/pong (param :material/x)) :material/x)
                        (named :material/pong (invoke :material/ping (param :material/x)) :material/x))
          diagnostic (:diagnostic (u/admit (probe :f32 (invoke :material/ping heat)
                                                  :inputs [heat-input] :functions mutual)))]
      (is (= :recursion (:reason diagnostic)))
      (is (= :structural (:stage diagnostic)))
      (is (= [:material/ping :material/pong :material/ping] (get-in diagnostic [:evidence :chain]))))))


;; -----------------------------------------------------------------------------
;; What no definition may hold (v11:108-110)
;; -----------------------------------------------------------------------------


(deftest capturing-allocating-effectful-and-indirect-nodes-are-refused-by-name
  (doseq [[type reason] u/forbidden-types]
    (let [result (u/admit (probe :f32 {:type type} :inputs [heat-input]))]
      (is (refused? result reason) (str type))
      (is (= :structural (:stage result)) (str type))
      (is (= [:bodies :material/out] (:node-path (:diagnostic result)))
          (str type))
      (is (= type (get-in result [:diagnostic :evidence :type])) (str type))))
  (doseq [type [:recurse :loop :while :texture-load :workgroup :atomic-add
                :vm/park :stream/put]]
    (is (refused? (u/admit (probe :f32 {:type type} :inputs [heat-input]))
                  :unknown-node)
        (str type)))
  (is (refused? (u/admit (probe :f32 (call :add heat {:type :effect})
                                :inputs [heat-input]))
                :effect)
      "an effectful node is refused wherever it sits in the graph")
  (is (refused? (u/admit (probe :f32 zero :inputs [heat-input]
                                :functions (named :material/f {:type :alloc})))
                :dynamic-allocation)
      "and an allocating node inside a named function that is never invoked"))


(deftest the-negative-fixtures-are-refused
  (let [divergent (u/admit (model "negative_divergent_derivative"))
        recursive (u/admit (model "negative_recursive"))]
    (is (refused? divergent :derivative-in-divergent))
    (is (= [:bodies :material/radiance :then]
           (:node-path (:diagnostic divergent))))
    (is (= {:op :dpdx} (:evidence (:diagnostic divergent))))
    (is (refused? recursive :recursion))
    (is (= [:material/again] (:node-path (:diagnostic recursive))))
    (is (= [:material/again :material/again]
           (get-in recursive [:diagnostic :evidence :chain]))))
  (let [fixture (model "negative_divergent_derivative")
        uniform (-> fixture
                    (assoc :inputs [(assoc heat-input :uniform true)])
                    (assoc-in [:bodies :material/radiance :test]
                              (call :less (param :sim/heat) (lits 0.6 :f32))))]
    (is (= :admitted (:status (u/admit uniform)))
        "the divergent fixture is admitted once its test is uniform")
    (is (refused? (u/admit (assoc fixture :stage :vertex)) :derivative-stage))))


;; -----------------------------------------------------------------------------
;; Uniformity (v11:110 "Track uniformity through branches and loops")
;; -----------------------------------------------------------------------------


(def uniform-input
  (assoc heat-input :name :sim/level :uniform true))


(deftest uniformity-flows-through-calls-branches-and-folds
  (let [both [uniform-input heat-input]
        level (param :sim/level)
        uniform (fn [body]
                  (get-in (u/admit (probe :f32 body :inputs both))
                          [:uniformity :material/out]))
        branch (fn [test]
                 {:type :if :test test
                  :then (param :sim/level) :else (lits 1 :f32)})]
    (is (= :uniform (uniform level)))
    (is (= :varying (uniform heat)))
    (is (= :varying (uniform (call :add heat zero))))
    (is (= :uniform (uniform (call :add level zero))))
    (is (= :varying (uniform (call :add level heat))))
    (is (= :uniform (uniform (branch (call :less level zero)))))
    (is (= :varying (uniform (branch (call :less heat zero))))
        "a branch on a varying test has a varying result whatever it holds")
    (is (= {:material/out :uniform}
           (:uniformity (u/admit (probe :f32
                                        {:type :fold :over :field/accumulator
                                         :count (lits 2 :i32) :init zero
                                         :body (call :add {:type :fold/acc}
                                                     {:type :fold/element})}
                                        :inputs both
                                        :fields [accumulator-field])))))
    (is (= {:material/out :varying}
           (:uniformity (u/admit (probe :f32
                                        (call :mul
                                              {:type :fold :over :field/accumulator
                                               :count (lits 2 :i32) :init zero
                                               :body {:type :fold/acc}}
                                              heat)
                                        :inputs both
                                        :fields [accumulator-field])))))))


;; -----------------------------------------------------------------------------
;; Shape, envelope and typing refusals
;; -----------------------------------------------------------------------------


(deftest shape-refusals
  (are [body reason]
       (refused? (u/admit (probe :f32 body :inputs [heat-input])) reason)
    {:type :literal :value "0.5" :value-type :f32} :literal-invalid
    {:type :literal :value [1 2] :value-type [:vec :f32 3]} :literal-invalid
    {:type :literal :value 0 :value-type :f32 :extra 1} :node-key-unknown
    {:type :call :args []} :field-required
    {:type :call :op :add} :field-required
    {:type :param} :field-required
    {:type :combine :of heat} :arity
    {:type :combine :of [heat]} :arity
    {:type :combine :of [heat heat heat heat heat]} :arity
    {:type :read :index 0} :field-required
    {:type :fold :over :field/a :count (lits 1 :i32) :init zero} :field-required
    {:type :sample :at (lits 0 :f32)} :field-required
    "a string" :node-required
    7 :node-required)
  (let [negations (fn [node n] (reduce (fn [node _] (call :neg node)) node (range n)))
        typed (fn [body] (u/admit (probe :f32 body :inputs [heat-input])))]
    (is (refused? (typed (negations (lits 0 :f32) 70)) :depth-exceeded))
    (is (= :admitted (:status (typed (negations (lits 0 :f32) 40)))))
    (let [diagnostic (:diagnostic (typed (negations (lits 0 :f32) 70)))]
      (is (= 48 (get-in diagnostic [:evidence :limit])))
      (is (< 48 (get-in diagnostic [:evidence :depth])))
      (is (= [:bodies :material/out] (:node-path diagnostic)))
      (is (= :depth (:requirement diagnostic))))
    (let [wide (reduce (fn [node _] (call :add node node))
                       (lits 0 :f32) (range 12))]
      (is (refused? (typed wide) :complexity-budget)))
    (is (refused? (u/admit (probe [:vec :f32 2] (combine heat heat)
                                  :inputs [heat-input])
                           {:limits {:max-nodes 2}})
                  :complexity-budget))
    (is (refused? (u/admit (probe [:vec :f32 2] (combine heat heat)
                                  :inputs [heat-input])
                           {:limits {:max-depth 1}})
                  :depth-exceeded))))


(deftest envelope-refusals
  (let [base (probe :f32 zero)]
    (are [mutate reason] (refused? (u/admit (mutate base)) reason)
      #(dissoc % :stage) :field-required
      #(dissoc % :bodies) :field-required
      #(assoc % :extra 1) :definition-key-unknown
      #(assoc % :version 2) :version-unsupported
      #(assoc % :stage :geometry) :stage-required
      #(assoc % :stage nil) :stage-required
      #(assoc % :inputs {}) :vector-required
      #(assoc % :outputs []) :entries-required
      #(assoc % :outputs {:name :material/out}) :vector-required
      #(assoc % :outputs [{:name :out :type :f32 :units :f32 :domain :probe}])
      :bodies-required
      #(assoc % :bodies {:material/other zero}) :bodies-required
      #(assoc % :bodies {:material/out zero :material/extra zero})
      :bodies-required
      #(assoc % :constants [{:name :material/c :type :f32 :value [1 2]}])
      :entry-invalid
      #(assoc % :constants [{:name :material/c :type :f32 :value "0"}])
      :entry-invalid
      #(assoc % :inputs [heat-input heat-input]) :name-required
      #(assoc % :inputs [(assoc heat-input :units "kelvin")]) :entry-invalid
      #(assoc % :inputs [(dissoc heat-input :domain)]) :entry-invalid
      #(assoc % :inputs [(assoc heat-input :range [1 0])]) :entry-invalid
      #(assoc % :inputs [(assoc heat-input :range [0 "1"])]) :entry-invalid
      #(assoc % :inputs [(assoc heat-input :type [:vec :f32 9])]) :entry-invalid
      #(assoc % :fields [(assoc column-field :length 0)]) :entry-invalid
      #(assoc % :fields [(dissoc column-field :length)]) :entry-invalid
      #(assoc % :textures [(assoc albedo :components [:vec :f32 3])])
      :entry-invalid
      #(assoc % :functions []) :map-required
      #(assoc % :functions {:material/f {}}) :function-required
      #(assoc % :functions {:material/f {:params [:material/x :material/x]
                                         :body zero}})
      :params-required
      #(assoc % :functions {:material/f {:params [:x] :body zero}})
      :params-required
      #(assoc % :functions {"f" {:params [] :body zero}}) :name-required
      #(assoc % :outputs [{:name :material/out :type :f32 :units "f32"
                           :domain :probe}]) :entry-invalid
      #(assoc % :outputs [{:name :material/out :type :f32 :units :u
                           :domain :probe :extra 1}]) :entry-invalid)
    (is (= :definition-required (:reason (:diagnostic (u/admit [])))))
    (is (= :admitted (:status (u/admit (assoc base u/definition-key :hash/other)))))
    (is (= :admitted
           (:status (u/admit (-> base
                                 (dissoc :fields :textures :constants :functions)
                                 (assoc :inputs []))))))
    (is (= :admitted (:status (u/admit base {:stage :vertex :limits {:max-depth 1}})))
        "a single node is depth 1")
    (is (refused? (u/admit base {:limits {:max-nodes 0}}) :complexity-budget))))


(deftest typing-refusals
  (let [vec3 (combine heat heat heat)
        matrix {:type :literal :value [1 0 0 1] :value-type [:mat :f32 2]}
        typed (fn [body] (u/admit (probe :f32 body :inputs [heat-input])))
        typed-vec (fn [body]
                    (u/admit (probe [:vec :f32 3] body
                                    :inputs [heat-input])))]
    (are [body reason] (refused? (typed body) reason)
      (call :add heat vec3) :type
      (call :add heat) :arity
      (call :add heat heat heat) :arity
      (call :shade heat) :unknown-op
      (call :and heat heat) :type
      (call :add {:type :constant :name :material/none} heat) :unbound-constant
      (param :sim/none) :unbound-param
      {:type :component :of heat :index 0} :vector-required
      {:type :combine :of [heat vec3]} :scalar-required
      {:type :combine :of [heat (lits 0 :i32)]} :type-mismatch
      {:type :if :test heat :then zero :else zero} :boolean-test
      {:type :if :test (call :less heat zero) :then zero :else vec3}
      :type-mismatch
      vec3 :type-mismatch
      {:type :literal :value [1 0 0] :value-type [:mat :f32 2]} :literal-invalid)
    (is (= {:value {:declared :f32 :proved [:vec :f32 3]}}
           (:evidence (:diagnostic (typed vec3))))
        "the declared output type is checked against the proved type")
    (is (= {:material/out [:vec :f32 3]} (:types (typed-vec vec3))))
    (are [body] (= :admitted (:status (typed body)))
      (call :dot vec3 vec3)
      (call :length vec3))
    (are [body] (refused? (typed body) :type-mismatch)
      (call :less heat heat)
      (call :mat-vec matrix (combine heat heat)))
    (are [body] (= :admitted (:status (typed-vec body)))
      (call :cross vec3 vec3)
      (call :normalize vec3)
      (call :mix vec3 vec3 heat)
      (call :mix vec3 vec3 vec3)
      (call :clamp vec3 heat heat))
    (are [body reason] (refused? (typed body) reason)
      (call :cross (combine heat heat) (combine heat heat)) :type
      (call :sin vec3) :type
      (call :mat-vec vec3 vec3) :type
      (call :mix vec3 vec3 vec3) :type-mismatch)
    (is (= {:material/out [1.0 0.0 0.0 1.0]}
           (evaluate (u/admit (probe [:mat :f32 2]
                                     (call :mat-mat matrix matrix)
                                     :inputs [heat-input]))
                     {} {})))))


;; -----------------------------------------------------------------------------
;; The specialization key (v11:110)
;; -----------------------------------------------------------------------------


(deftest the-specialization-key-covers-everything-a-specialization-depends-on
  (let [hot (u/admit heat-ramp)
        basis {:manifest (w/digest {:m 1})
               :entry "ps_main"
               :attribute-signature [:material/heat :f32]
               :precision :f32
               :features [:material/coat]}
        key (u/specialization-key hot basis)]
    (is (w/content-address? (:address key)))
    (is (= (:address key) (w/address (:basis key))))
    (is (= (:digest key) (w/digest (:basis key))))
    (is (= key (u/specialization-key hot basis))
        "one graph under one basis names one specialization")
    (is (= key (u/specialization-key (u/admit heat-ramp) basis))
        "and does not depend on when or where it was admitted")
    (doseq [[changed what]
            [[(assoc basis :manifest (w/digest {:m 2})) "the manifest hash"]
             [(assoc basis :entry "ps_other") "the entry point"]
             [(assoc basis :attribute-signature [:material/heat :i32])
              "the attribute signature"]
             [(assoc basis :precision :f16) "the precision"]
             [(assoc basis :features [:material/coat :material/skin])
              "the feature set"]]]
      (is (not= key (u/specialization-key hot changed)) what))
    (is (= key (u/specialization-key hot (assoc basis :stage :vertex)))
        "the stage is the graph's own, not the basis's")
    (is (= key (u/specialization-key
                 hot (assoc basis :features [:material/coat :material/coat])))
        "a feature set ignores repeats")
    (is (not= key
              (u/specialization-key (u/admit (assoc heat-ramp :stage :vertex))
                                    basis))
        "the stage of the graph is part of the key")
    (is (not= key
              (u/specialization-key
                (u/admit (assoc-in heat-ramp [:constants 0 :value] 0.25)) basis))
        "the typed constants are part of the key")
    (is (not= key (u/specialization-key (u/admit velvet) basis))
        "the graph is part of the key")
    (is (= #{:graph :manifest :entry :attribute-signature :precision :features
             :stage :uniformity :typed-constants}
           (set (keys (:basis key)))))))
