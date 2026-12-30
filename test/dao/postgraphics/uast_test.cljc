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
  (let [unbounded-heat (u/admit (update-in heat-ramp [:inputs 0] dissoc :range))
        in-declared-ranges? (fn [definition params]
                              (every? (fn [input]
                                        (if-some [[lo hi] (:range input)]
                                          (let [v (get params (:name input))]
                                            (and (number? v) (<= lo v hi)))
                                          true))
                                      (:inputs definition)))]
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
                               sample)]
              (if (in-declared-ranges? definition params)
                (let [values (evaluate admitted params {:field/velvet-lobes lobes})
                      spelled (evaluate admitted
                                        (into {} (map (fn [[k v]] [k (* 1.0 v)]) params))
                                        {:field/velvet-lobes (mapv #(* 1.0 %) lobes)})]
                  (is (= outputs (set (keys values))))
                  (doseq [output outputs]
                    (is (within? tolerance (output sample) (output values)))
                    (is (within? tolerance (output sample) (output spelled))
                        "an input or field spelled as an integral float is the same value")))
                (do
                  (is (= :param-out-of-range
                         (refusal-reason-of
                           #(evaluate admitted params {:field/velvet-lobes lobes})))
                      "R3 P2-19: declared parameter ranges are enforced at evaluation")
                  (let [values (evaluate unbounded-heat params {:field/velvet-lobes lobes})]
                    (doseq [output outputs]
                      (is (within? tolerance (output sample) (output values)))
                      "an unbounded definition still evaluates the clamped ramp fixture")))))))))))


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
  ;; Length 64 so the loop-bound fixtures (count up to 64) satisfy the
  ;; wgsl-0 fold-field-bound proof count <= field.length (§5.1 item 1).
  {:name :field/accumulator :type :f32 :length 64})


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
        scalar (fn [node & [stage]]
                 (probe :f32 node :inputs [heat-input] :stage (or stage :fragment)))]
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
    (are [node stage reason] (refused? (u/admit (scalar node stage)) reason)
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
                                     :inputs [heat-input] :functions (chain 8)))
                     {:sim/heat 0} {}))
        "eight nested inlines add one at the default max-inline-depth 8")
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
      (chain 9) (invoke :material/f0 heat) :inline-depth-exceeded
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
    (is (= :admitted (:status (u/admit base {:stage :fragment :limits {:max-depth 1}})))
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


;; -----------------------------------------------------------------------------
;; wgsl-0 §5.1 static-proof soundness regressions (B2 / R2-B1)
;; -----------------------------------------------------------------------------


(deftest a-fold-count-is-proved-within-the-folded-field-length
  (let [short-field {:name :field/accumulator :type :f32 :length 1}]
    (is (refused? (u/admit (probe :f32 (fold (lits 2 :i32) (sum-body))
                                  :fields [short-field]))
                  :fold-field-bound)
        "B2: folding 2 iterations over a length-1 field is refused")
    (let [diagnostic (:diagnostic (u/admit (probe :f32 (fold (lits 2 :i32) (sum-body))
                                                  :fields [short-field])))]
      (is (= {:count 2 :length 1} (:evidence diagnostic)))
      (is (= [:bodies :material/out :count] (:node-path diagnostic))))
    (is (= :admitted (:status (u/admit (probe :f32 (fold (lits 1 :i32) (sum-body))
                                              :fields [short-field]))))
        "count equal to the field length is admitted")
    (is (= :admitted (:status (u/admit (probe :f32 (fold (lits 64 :i32) (sum-body))
                                              :fields [accumulator-field]))))
        "count at the loop bound is admitted over a field long enough")))


(deftest a-fold-accumulator-carries-its-init-uniformity
  (let [varying-init (probe :f32
                            {:type :fold :over :field/accumulator
                             :count (lits 2 :i32) :init heat
                             :body {:type :fold/acc}}
                            :inputs [heat-input] :fields [accumulator-field])]
    (is (= {:material/out :varying} (:uniformity (u/admit varying-init)))
        "a varying init makes the accumulator varying")
    (is (refused? (u/admit (probe :f32
                                  {:type :fold :over :field/accumulator
                                   :count (lits 2 :i32) :init heat
                                   :body {:type :if
                                          :test (call :less {:type :fold/acc} zero)
                                          :then (call :dpdx {:type :fold/acc})
                                          :else zero}}
                                  :inputs [heat-input] :fields [accumulator-field]))
                  :derivative-in-divergent)
        "B2: a branch on a varying accumulator is divergent, so a derivative
         inside it is refused (the acc no longer masquerades as uniform)"))
  (is (= {:material/out :uniform}
         (:uniformity (u/admit (probe :f32 (fold (lits 2 :i32) (sum-body))
                                      :fields [accumulator-field]))))
      "a uniform init and body keep the accumulator uniform"))


(deftest aggregate-work-sums-sibling-folds-and-outputs
  (let [nested (fn [] (fold (lits 64 :i32) (fold (lits 64 :i32) (sum-body))))
        two-siblings (call :add (nested) (nested))]
    (is (refused? (u/admit (probe :f32 two-siblings :fields [accumulator-field]))
                  :work-exceeded)
        "B2: two independent 64x64 folds are 8192 > 4096")
    (is (= :admitted (:status (u/admit (probe :f32 (nested)
                                              :fields [accumulator-field]))))
        "one 64x64 fold is exactly 4096")
    (is (= 4096 (:work (u/admit (probe :f32 (nested)
                                       :fields [accumulator-field]))))))
  (let [one (fold (lits 64 :i32) (fold (lits 64 :i32) (sum-body)))
        two-output (-> (probe :f32 one :fields [accumulator-field])
                       (assoc :outputs [{:name :material/out :type :f32
                                         :units :f32 :domain :probe}
                                        {:name :material/second :type :f32
                                         :units :f32 :domain :probe}])
                       (assoc-in [:bodies :material/second] one))]
    (is (refused? (u/admit two-output) :work-exceeded)
        "B2: two outputs each doing 4096 iterations sum to 8192 > 4096")))


(deftest a-zero-count-fold-propagates-the-init-range
  (let [counted (probe :i32
                       {:type :fold :over :field/accumulator
                        :count (lits 0 :i32)
                        :init (lits 7 :i32)
                        :body (call :add {:type :fold/acc} (lits 100 :i32))}
                       :fields [accumulator-field])
        admitted (u/admit counted)]
    (is (= :admitted (:status admitted)))
    (is (= {:material/out [7 7]} (:range admitted))
        "B2: a zero-count fold answers its init's range, not its body's")
    (is (= {:material/out 7} (evaluate admitted {} {})))))


(deftest modular-integer-intervals-are-wrap-sound
  (let [max-u32-input {:name :sim/x :type :u32
                       :range [4294967295 4294967295]
                       :units :index :domain :probe}
        overflow-index (call :sub (lits 1 :u32)
                             (call :min (call :add (param :sim/x) (lits 1 :u32))
                                   (lits 1 :u32)))]
    (is (refused? (u/admit (probe :f32 (read-at overflow-index)
                                  :fields [column-field] :inputs [max-u32-input]))
                  :unproven-index)
        "R2-B1: 1u - min(x + 1u, 1u) wraps to 1u for x = 4294967295u, so the
         mathematical interval [0 1] is dropped and the read is refused"))
  (is (refused? (u/admit (probe-read (call :add (param :sim/narrow)
                                           (lits 2147483647 :i32))))
                :unproven-index)
      "an add whose mathematical interval leaves i32 drops its range proof")
  (is (= :admitted (:status (u/admit (probe-read (call :add (param :sim/narrow)
                                                       (lits 0 :i32))))))
      "an add that stays in range keeps its proof"))


(deftest a-disjoint-clamp-infers-a-sound-interval
  (let [neg-ten {:name :material/neg-ten :type :i32 :value -10}
        five (constant :material/five :i32 5)
        ten (constant :material/ten :i32 10)
        clamped (call :clamp (const :material/neg-ten)
                      (const :material/five) (const :material/ten))
        definition (probe :i32 clamped
                          :constants [neg-ten five ten])]
    (is (= :admitted (:status (u/admit definition))))
    (is (= {:material/out [5 5]} (:range (u/admit definition)))
        "R2-B1: clamp([-10 -10], 5, 10) is [5 5], never the inverted [5 -10]")
    (is (= {:material/out 5} (evaluate (u/admit definition) {} {})))))


(deftest a-non-literal-singleton-fold-count-is-conservatively-refused
  (let [count-expr (call :add (const :material/three) (lits 1 :i32))
        result (u/admit (probe :i32
                               (assoc (fold count-expr {:type :fold/index})
                                      :init (lits 0 :i32))
                               :fields [accumulator-field]
                               :constants [(constant :material/three :i32 3)]))]
    (is (refused? result :unproven-bound)
        "R2-B1: a proved singleton that is not a literal/constant is refused,
         so admission and work accounting read the same count representation")
    (is (= :count (:requirement (:diagnostic result))))
    (is (= [:bodies :material/out :count] (:node-path (:diagnostic result)))))
  (testing "a literal or typed-constant count still accounts work consistently"
    (is (= 4 (:work (u/admit (probe-fold (const :material/four))))))
    (is (= 4 (:work (u/admit (probe-fold (lits 4 :i32))))))))


(deftest unknown-descriptor-keys-are-refused
  (let [base (probe :f32 zero)]
    (are [mutate] (refused? (u/admit (mutate base)) :entry-invalid)
      #(assoc % :constants [{:name :material/c :type :f32 :value 0.0 :extra 1}])
      #(assoc % :fields [{:name :field/f :type :f32 :length 4 :extra 1}])
      #(assoc % :textures [{:name :material/t :kind :texture-2d
                            :format :rgba8unorm :components [:vec :f32 4]
                            :extra 1}]))))


(deftest an-oversized-ast-is-refused-within-bounded-work
  (let [deep (reduce (fn [node _] (call :neg node)) (lits 0 :f32) (range 200))
        wide (reduce (fn [node _] (call :add node node)) (lits 0 :f32) (range 14))]
    (is (refused? (u/admit (probe :f32 deep :inputs [heat-input])) :depth-exceeded))
    (is (refused? (u/admit (probe :f32 wide :inputs [heat-input])) :complexity-budget))
    (is (refused? (u/admit (probe :f32 (call :add heat heat) :inputs [heat-input])
                           {:limits {:max-nodes 2}})
                  :complexity-budget))))


(deftest caller-limits-cannot-raise-the-policy-ceiling
  (let [base (probe :f32 zero)]
    (is (= u/default-limits (:limits (u/admit base {:limits {:max-work 999999}})))
        "a caller cannot raise max-work above the canonical policy bound")
    (is (= 1024 (:max-work (:limits (u/admit base {:limits {:max-work 1024}}))))
        "a caller may tighten a bound")))


;; -----------------------------------------------------------------------------
;; wgsl-0 §6.5 operator-by-type CPU parity conformance
;; -----------------------------------------------------------------------------


(defn- scalar-out
  "Admit and evaluate a closed scalar expression (no params or fields)."
  [output-type body]
  (let [admitted (u/admit (probe output-type body))]
    (is (= :admitted (:status admitted)) (pr-str body))
    (get-in (u/evaluate admitted {:params {} :fields {}})
            [:outputs :material/out])))


(deftest round-is-ieee-ties-to-even
  (are [x expected] (= expected (scalar-out :f32 (call :round (lits x :f32))))
    0.5 0.0
    1.5 2.0
    2.5 2.0
    -0.5 -0.0
    -1.5 -2.0
    -2.5 -2.0
    0.0 0.0
    2.4 2.0
    2.6 3.0)
  (testing "a negative input rounding to zero keeps the sign of zero (R2-04)"
    (let [r (scalar-out :f32 (call :round (lits -0.5 :f32)))
          r2 (scalar-out :f32 (call :round (lits -0.2 :f32)))
          rp (scalar-out :f32 (call :round (lits 0.5 :f32)))
          param-admitted (u/admit (probe :f32 (call :round (param :sim/x))
                                         :inputs [{:name :sim/x :type :f32
                                                   :units :f32 :domain :probe}]))
          r-param (:material/out (evaluate param-admitted {:sim/x -0.0} {}))
          lit-neg-zero (u/admit (probe :f32 (call :round (lits -0.0 :f32))))
          lit-pos-zero (u/admit (probe :f32 (call :round (lits 0.0 :f32))))
          r-lit (:material/out (evaluate lit-neg-zero {} {}))]
      (is (zero? r))
      (is (neg? (/ 1.0 r))
          "R3 P2-17: round(-0.5) is -0.0, distinguishable only by sign")
      (is (and (zero? r2) (neg? (/ 1.0 r2))))
      (is (and (zero? rp) (pos? (/ 1.0 rp))))
      (is (and (zero? r-param) (neg? (/ 1.0 r-param)))
          "R2-04: runtime -0.0 parameter preserves negative zero through round")
      (is (and (zero? r-lit) (pos? (/ 1.0 r-lit)))
          "R2-04: world/normalize canonicalizes integral literal -0.0 to 0 (+0.0)")
      (is (= (get-in lit-neg-zero [:key :graph])
             (get-in lit-pos-zero [:key :graph]))
          "R2-04: literal -0.0 and 0.0 share one canonical content-addressed graph"))))


(deftest integer-div-truncates-toward-zero-and-refuses-traps
  (are [a b expected] (= expected (scalar-out :i32 (call :div (lits a :i32) (lits b :i32))))
    7 2 3
    -7 2 -3
    7 -2 -3
    -7 -2 3)
  (is (refused? (u/admit (probe :i32 (call :div (lits 7 :i32) (lits 0 :i32))))
                :division-by-zero)
      "a provable zero divisor is refused statically")
  (is (refused? (u/admit (probe :i32 (call :div (lits -2147483648 :i32) (lits -1 :i32))))
                :integer-overflow)
      "signed INT_MIN / -1 is refused statically")
  (is (refused? (u/admit (probe :i32 (call :div (lits 7 :i32) (param :sim/d))
                                :inputs [{:name :sim/d :type :i32
                                          :units :n :domain :probe}]))
                :division-by-zero)
      "P1-06: an unproved runtime integer divisor without a nonzero range is refused statically")
  (let [ranged (u/admit (probe :i32 (call :div (lits 7 :i32) (param :sim/d))
                               :inputs [{:name :sim/d :type :i32 :range [1 5]
                                         :units :n :domain :probe}]))]
    (is (= :admitted (:status ranged)))
    (is (= :param-out-of-range
           (refusal-reason-of #(u/evaluate ranged {:params {:sim/d 0} :fields {}})))
        "R3 P2-19: a value outside the declared range is refused before eval")))


(deftest mod-is-floor-modulo-for-float-and-int
  (is (= 1.0 (scalar-out :f32 (call :mod (lits 7.0 :f32) (lits 2.0 :f32)))))
  (is (= 1 (scalar-out :i32 (call :mod (lits -7 :i32) (lits 2 :i32)))))
  (is (= -1 (scalar-out :i32 (call :mod (lits 7 :i32) (lits -2 :i32)))))
  (is (= -1 (scalar-out :i32 (call :mod (lits -7 :i32) (lits -2 :i32)))))
  (is (refused? (u/admit (probe :i32 (call :mod (lits 7 :i32) (lits 0 :i32))))
                :division-by-zero)))


(deftest integer-arithmetic-wraps-modulo-32-bits
  (are [type body expected] (= expected (scalar-out type body))
    :i32 (call :add (lits 2147483647 :i32) (lits 1 :i32)) -2147483648
    :i32 (call :sub (lits -2147483648 :i32) (lits 1 :i32)) 2147483647
    :i32 (call :mul (lits 65536 :i32) (lits 65536 :i32)) 0
    :i32 (call :neg (lits -2147483648 :i32)) -2147483648
    :u32 (call :add (lits 4294967295 :u32) (lits 1 :u32)) 0
    :u32 (call :sub (lits 0 :u32) (lits 1 :u32)) 4294967295
    :u32 (call :neg (lits 1 :u32)) 4294967295))


(deftest float-to-int-casts-clamp-to-the-target-bounds
  (are [type x expected] (= expected (scalar-out type (call type (lits x :f32))))
    :i32 3000000000.0 2147483647
    :i32 -3000000000.0 -2147483648
    :i32 2.7 2
    :i32 -2.7 -2
    :u32 5000000000.0 4294967295
    :u32 -5.0 0
    :u32 2.7 2))


(deftest pow-refuses-an-unproven-negative-base
  (is (refused? (u/admit (probe :f32 (call :pow (lits -2.0 :f32) (lits 2.0 :f32))))
                :pow-negative-base))
  (is (refused? (u/admit (probe :f32 (call :pow heat (lits 2.0 :f32))
                                :inputs [(dissoc heat-input :range)]))
                :pow-negative-base)
      "an unproved base (no declared range) is refused")
  (is (= :admitted (:status (u/admit (probe :f32 (call :pow (param :sim/heat) (lits 2.0 :f32))
                                            :inputs [heat-input]))))
      "a base proved non-negative by its declared range [0 1] is admitted")
  (is (= 4.0 (scalar-out :f32 (call :pow (lits 2.0 :f32) (lits 2.0 :f32))))))


(deftest vector-comparisons-type-as-bool-vectors-and-bool-outputs-are-legal
  (let [vec3 (combine heat heat heat)
        cmp (call :less vec3 vec3)
        admitted (u/admit (probe [:vec :bool 3] cmp :inputs [heat-input]))]
    (is (= :admitted (:status admitted)))
    (is (= {:material/out [:vec :bool 3]} (:types admitted)))
    (is (= {:material/out [false false false]}
           (evaluate admitted {:sim/heat 0.5} {}))))
  (let [admitted (u/admit (probe :bool (call :less heat (lits 0.25 :f32))
                                 :inputs [heat-input]))]
    (is (= :admitted (:status admitted)))
    (is (= {:material/out :bool} (:types admitted)))
    (is (= {:material/out true} (evaluate admitted {:sim/heat 0.0} {})))
    (is (= {:material/out false} (evaluate admitted {:sim/heat 0.5} {}))))
  (is (refused? (u/admit (probe :f32
                                {:type :if :test (call :less (combine heat heat)
                                                       (combine zero zero))
                                 :then zero :else zero}
                                :inputs [heat-input]))
                :boolean-test)
      "an :if test must be a scalar bool, not a bool vector"))


;; -----------------------------------------------------------------------------
;; wgsl-0 §5.2 / §6.1 specialization key target options & derivation provenance
;; -----------------------------------------------------------------------------


(deftest the-specialization-key-folds-code-generating-target-options
  (let [hot (u/admit heat-ramp)
        basis {:manifest (w/digest {:m 1})
               :entry "ps_main"
               :attribute-signature [[:material/heat :f32 false]]
               :precision :f32
               :features #{}}
        key (u/specialization-key hot basis)
        digest (fn [b] (:digest (u/specialization-key hot b)))]
    (is (re-matches #"[0-9a-f]{64}" (:digest key))
        "R3 P3-20: the digest is exactly 64 lowercase hexadecimal characters")
    (doseq [[option value] [[:output-transfer :srgb-unorm]
                            [:alpha-mode :premultiplied]
                            [:binding-realization :packed-uniform-v1]
                            [:workgroup-size [64 1 1]]]]
      (is (not= (:digest key) (digest (assoc basis option value)))
          (str option " changes the specialization digest"))
      (is (re-matches #"[0-9a-f]{64}" (digest (assoc basis option value))))
      (is (contains? (:basis (u/specialization-key hot (assoc basis option value)))
                     option)))
    (is (not= (:digest key) (digest (assoc basis :manifest (w/digest {:m 2}))))
        "the manifest digest changes the specialization digest")
    (is (not= (digest (assoc basis :output-transfer :linear))
              (digest (assoc basis :output-transfer :srgb-target)))
        "distinct output-transfer values name distinct specializations")
    (is (not= (digest (assoc basis :binding-realization :packed-uniform-v1))
              (digest (assoc basis :binding-realization :legacy-material-v1)))
        "distinct binding realizations name distinct specializations")
    (is (not= (:digest key) (digest (assoc basis :attribute-signature
                                           [[:material/heat :f32 true]])))
        "the typed attribute signature (uniformity) is part of the digest")
    (is (= (:digest key) (digest (assoc basis :sim/heat 0.5)))
        "a runtime param change does not change the specialization digest")))


(deftest two-stage-derivation-records-round-trip
  (let [source-ast (w/address {:uast :source})
        restricted (w/address {:restricted :graph})
        policy (keyword "hash" (str "blake3-" (w/digest {:policy :local-v1})))
        frontend {:id :yang.clojure :revision "r1"}
        source (u/source-admission-record {:source-ast source-ast :frontend frontend
                                           :restricted restricted :policy policy})
        parent (w/address source)
        specialization (w/address {:specialization :key})
        lowering (keyword "hash" (str "sha256-" (w/digest {:lowering :wgpu-uast-v1})))
        segment-policy (w/address {:policy :segment-v1})
        hash64 (w/digest {:wgsl "shader"})
        wgpu (u/target-lowering-record {:parent parent :backend :wgpu
                                        :lowering lowering :specialization specialization
                                        :wgsl-hash hash64})
        software (u/target-lowering-record {:parent parent :backend :software
                                            :lowering lowering :specialization specialization})]
    (is (u/derivation-record? source))
    (is (u/derivation-record? (assoc source :dao.postgraphics.derivation/policy segment-policy))
        "R2-03: canonical :segment/blake3-... content address is valid for :policy")
    (is (u/derivation-record? wgpu))
    (is (u/derivation-record? software))
    (is (u/derivation-record? (assoc software :dao.postgraphics.derivation/lowering segment-policy))
        "R2-03: canonical :segment/blake3-... content address is valid for :lowering")
    (is (= :source-admission (get source :dao.postgraphics.derivation/kind)))
    (is (= :target-lowering (get wgpu :dao.postgraphics.derivation/kind)))
    (is (= 1 (get source :dao.postgraphics.derivation/version)))
    (is (= source-ast (get source :dao.postgraphics.derivation/source-ast)))
    (is (= restricted (get source :dao.postgraphics.derivation/restricted)))
    (is (= frontend (get source :dao.postgraphics.derivation/frontend)))
    (is (= parent (get wgpu :dao.postgraphics.derivation/parent))
        "the target parent is the source-admission record's own address")
    (is (= hash64 (get wgpu :dao.postgraphics.derivation/wgsl-hash)))
    (is (re-matches #"[0-9a-f]{64}" (get wgpu :dao.postgraphics.derivation/wgsl-hash))
        "R3 P2-18: the wgsl-hash is a 64-character lowercase hex digest")
    (is (contains? wgpu :dao.postgraphics.derivation/wgsl-hash))
    (is (not (contains? software :dao.postgraphics.derivation/wgsl-hash))
        "a software realization omits :wgsl-hash rather than fabricating one")
    (is (not (u/derivation-record? (assoc software :dao.postgraphics.derivation/wgsl-hash "x")))
        "a software record carrying a wgsl-hash is malformed")
    (is (not (u/derivation-record? (dissoc wgpu :dao.postgraphics.derivation/wgsl-hash)))
        "a wgpu record missing its wgsl-hash is malformed")
    (is (not (u/derivation-record? (assoc source :dao.postgraphics.derivation/version 2)))
        "an unsupported version is malformed")
    (is (not (u/derivation-record? (assoc source :dao.postgraphics.derivation/source-ast "")))
        "an empty source-ast is not a content address")
    (is (not (u/derivation-record? (assoc wgpu :dao.postgraphics.derivation/wgsl-hash "abc123")))
        "a short wgsl-hash is not a 64-hex digest")
    (is (not (u/derivation-record? (assoc source :extra-key 1)))
        "an extra unknown record key is rejected")
    (is (not (u/derivation-record? (u/target-lowering-record
                                     {:parent "" :backend :wgpu :lowering ""
                                      :specialization "" :wgsl-hash ""})))
        "meaningless empty addresses and hash are rejected")
    (testing "R2-03: policy and lowering reject placeholders, wrong namespaces, and malformed digests"
      (let [upper-hex (keyword "hash" (str "blake3-" (apply str (repeat 64 "A"))))
            wrong-ns (keyword "garbage" (str "blake3-" (w/digest {:x 1})))
            bad-alg (keyword "hash" (str "md5-" (w/digest {:x 1})))
            short-hex :hash/blake3-abc123]
        (doseq [bad [:garbage/placeholder :hash/policy :hash/lowering
                     wrong-ns bad-alg short-hex upper-hex "" nil]]
          (is (not (u/derivation-record? (assoc source :dao.postgraphics.derivation/policy bad)))
              (str "policy rejects " (pr-str bad)))
          (is (not (u/derivation-record? (assoc software :dao.postgraphics.derivation/lowering bad)))
              (str "lowering rejects " (pr-str bad))))))))


;; -----------------------------------------------------------------------------
;; wgsl-0 R3 — independent adversarial review regressions (P0 / P1 / P2)
;; -----------------------------------------------------------------------------


(deftest a-uniform-init-varying-body-fold-refuses-a-divergent-derivative
  (let [body {:type :if
              :test (call :less {:type :fold/acc} (lits 0.5 :f32))
              :then heat
              :else (call :dpdx heat)}
        result (u/admit (probe :f32 (fold (lits 2 :i32) body)
                               :inputs [heat-input] :fields [accumulator-field]))]
    (is (refused? result :derivative-in-divergent)
        "R3 P0-1: a uniform init but varying body makes the accumulator
         varying across iterations, so the fold-dependent branch is
         divergent and its derivative is refused")))


(deftest fold-initializer-work-is-counted-even-at-zero-count
  (let [bigf (fold (lits 64 :i32) (fold (lits 64 :i32) zero))
        expensive-init (assoc (fold (lits 0 :i32) zero) :init bigf)]
    (is (refused? (u/admit (probe :f32 (call :add bigf expensive-init)
                                  :fields [accumulator-field]))
                  :work-exceeded)
        "R3 P0-2: two independent 4096-iteration computations, one hidden in
         a zero-count fold's initializer, sum to 8192 > 4096"))
  (let [small-init (assoc (fold (lits 0 :i32) zero)
                          :init (fold (lits 4 :i32) (sum-body)))
        admitted (u/admit (probe :f32 small-init :fields [accumulator-field]))]
    (is (= :admitted (:status admitted)))
    (is (= 4 (:work admitted))
        "the initializer's 4 iterations are counted even though the fold
         itself iterates zero times"))
  (let [nested-init (assoc (fold (lits 3 :i32) (sum-body))
                           :init (assoc (fold (lits 2 :i32) (sum-body))
                                        :init (fold (lits 5 :i32) (sum-body))))
        admitted (u/admit (probe :f32 nested-init :fields [accumulator-field]))]
    (is (= :admitted (:status admitted)))
    (is (= 10 (:work admitted))
        "nested initializers sum 5 + 2 + 3 = 10"))
  (let [bigf (fold (lits 64 :i32) (fold (lits 64 :i32) zero))
        fns {:fn/work {:params [] :body bigf}}
        invoked-init (assoc (fold (lits 1 :i32) (sum-body))
                            :init {:type :invoke :name :fn/work :args []})]
    (is (refused? (u/admit (probe :f32 invoked-init
                                  :fields [accumulator-field] :functions fns))
                  :work-exceeded)
        "an invoked initializer function's 4096 work plus 1 iteration = 4097 > 4096")))


(deftest malformed-limits-are-refused-structurally
  (let [base (probe :f32 zero)
        two-big (call :add (fold (lits 64 :i32) (fold (lits 64 :i32) zero))
                      (fold (lits 64 :i32) (fold (lits 64 :i32) zero)))]
    (are [limits] (refused? (u/admit base {:limits limits}) :limits-invalid)
      nil
      123
      {:max-work ##NaN}
      {:max-work ##Inf}
      {:max-work nil}
      {:max-work 1024.5}
      {:max-work -1}
      {:max-work 4096 :unknown-limit 1}
      {:max-nodes ##NaN}
      {:max-depth -1}
      {:loop-bound nil}
      {:max-inline-depth -2})
    (is (refused? (u/admit (probe :f32 two-big :fields [accumulator-field])
                           {:limits {:max-work ##NaN}})
                  :limits-invalid)
        "R3 P0-3: NaN cannot disable the trusted work ceiling")
    (is (refused? (u/admit base 123) :limits-invalid)
        "non-map opts are refused cleanly")))


(deftest bounded-validation-aborts-on-wide-malformed-and-inline-dag-blowup
  (let [wide-call {:type :call :op :add :args (vec (repeat 20000 zero))}]
    (is (refused? (u/admit (probe :f32 wide-call)) :complexity-budget)
        "R3 P0-5: wide malformed :args aborts immediately on budget overflow"))
  (let [wide-non-maps {:type :call :op :add :args (vec (repeat 20000 1))}]
    (is (refused? (u/admit (probe :f32 wide-non-maps)) :complexity-budget)
        "wide vector of non-map args aborts immediately without scanning"))
  (let [dag (into {}
                  (map (fn [i]
                         (let [k (keyword "fn" (str "d" i))
                               nxt (keyword "fn" (str "d" (inc i)))]
                           [k {:params [:fn/x]
                               :body (if (< i 6)
                                       (call :add (invoke nxt (param :fn/x))
                                             (invoke nxt (param :fn/x)))
                                       (call :add (param :fn/x) (param :fn/x)))}])))
                  (range 7))]
    (is (refused? (u/admit (probe :f32 (invoke :fn/d0 heat)
                                  :inputs [heat-input] :functions dag)
                           {:limits {:max-nodes 100}})
                  :complexity-budget)
        "R3 P0-5: acyclic DAG inline expansion shares the decrementing node budget"))
  (testing "R2-01: malformed single and ordered child slots and unused functions are refused structurally"
    (let [nested-60 (nth (iterate vector 42) 60)
          unused-nested (probe :f32 zero
                               :functions {:f/unused {:params []
                                                      :body (call :neg nested-60)}})
          unused-scalar (probe :f32 zero
                               :functions {:f/unused {:params []
                                                      :body (call :neg 42)}})]
      (is (refused? (u/admit unused-nested {:limits {:max-nodes 3 :max-depth 2}})
                    :node-required)
          "R2-01: 60-level nested vector inside unused function is refused immediately")
      (is (refused? (u/admit unused-nested {:limits {:max-nodes 3 :max-depth 1}})
                    :depth-exceeded)
          "R2-01: malformed child still charges depth ceiling before skipping")
      (is (refused? (u/admit unused-scalar) :node-required)
          "R2-01: (call :neg 42) in an unused function is refused structurally")
      (is (refused? (u/admit (probe :f32 {:type :read :field :field/column :index 42}
                                    :fields [column-field]))
                    :node-required)
          "R2-01: malformed single-expression slot (:read :index) is refused")
      (is (refused? (u/admit (probe :f32 {:type :if :test 1 :then zero :else zero}))
                    :node-required)
          "R2-01: malformed single-expression slot (:if :test) is refused")
      (is (refused? (u/admit (probe :f32 {:type :fold :over :field/accumulator
                                          :count 2 :init zero :body zero}
                                    :fields [accumulator-field]))
                    :node-required)
          "R2-01: malformed single-expression slot (:fold :count) is refused")
      (is (refused? (u/admit (probe [:vec :f32 2] {:type :combine :of [zero 42]}))
                    :node-required)
          "R2-01: malformed ordered slot (:combine :of) element is refused")
      (is (refused? (u/admit (probe :f32 zero
                                    :functions {:f/bad {:params []
                                                        :body {:type :param :name nested-60}}}))
                    :unbound-param)
          "R2-01: malformed non-expression field in unused function is refused")))
  (testing "R2-01: oversized descriptor and parameter collections are bounded before enumeration"
    (let [many-inputs (mapv (fn [i]
                              {:name (keyword "sim" (str "p" i))
                               :type :f32 :units :f32 :domain :probe})
                            (range 300))
          many-params (mapv (fn [i] (keyword "fn" (str "a" i))) (range 100))
          many-fns (into {} (map (fn [i]
                                   [(keyword "fn" (str "f" i))
                                    {:params [] :body zero}])
                                 (range 300)))]
      (is (refused? (u/admit (probe :f32 zero :inputs many-inputs)) :complexity-budget))
      (is (refused? (u/admit (probe :f32 zero :functions {:fn/wide {:params many-params
                                                                    :body zero}}))
                    :complexity-budget))
      (is (refused? (u/admit (probe :f32 zero :functions many-fns)) :complexity-budget)))))


(deftest a-stage-mismatch-between-definition-and-target-is-refused
  (is (refused? (u/admit (probe :f32 (call :dpdx zero) :stage :compute)
                         {:stage :fragment})
                :stage-mismatch)
      "R3 P0-4: a compute definition cannot be specialized as fragment to
       smuggle a derivative past the stage gate")
  (is (refused? (u/admit (probe :f32 zero :stage :fragment) {:stage :vertex})
                :stage-mismatch))
  (is (= :admitted (:status (u/admit (probe :f32 zero :stage :fragment)
                                     {:stage :fragment}))))
  (is (refused? (u/admit (probe :f32 zero :stage :bogus)) :stage-required)))


(deftest a-float-to-int-cast-index-models-binary32-rounding
  (let [short-field {:name :field/column :type :f32 :length 1}
        near-one-input {:name :sim/f :type :f32 :range [0.0 0.99999999]
                        :uniform true :units :f32 :domain :probe}
        exact-near-one {:name :sim/f :type :f32 :range [0.99999999 0.99999999]
                        :uniform true :units :f32 :domain :probe}]
    (is (refused? (u/admit (probe :f32 (read-at (call :i32 (lits 0.99999999 :f32)))
                                  :fields [short-field]))
                  :unproven-index)
        "R3 P1-6: binary32(0.99999999) is 1.0, whose i32 cast is 1, outside a
         length-1 field; the binary64 proof [0 0] must not authorize it")
    (is (refused? (u/admit (probe :f32 (read-at (call :i32 (lits -0.99999999 :f32)))
                                  :fields [short-field]))
                  :unproven-index))
    (is (refused? (u/admit (probe :f32 (read-at (call :i32 (param :sim/f)))
                                  :fields [short-field] :inputs [near-one-input]))
                  :unproven-index)
        "declared float param range [0.0 0.99999999] rounds upper bound to 1")
    (is (nil? (get-in (u/admit (probe :i32 (call :i32 (lits 2147483647 :f32))))
                      [:range :material/out]))
        "binary32(2147483647) rounds up to 2^31 outside i32 bounds, dropping proof")
    (testing "R2-02: CPU discrete float->int cast agrees with binary32 admission proofs"
      (let [idx-i32 (call :sub (call :i32 (lits 0.99999999 :f32)) (lits 1 :i32))
            idx-u32 (call :sub (call :u32 (lits 0.99999999 :f32)) (lits 1 :u32))
            admitted-i32 (u/admit (probe :i32 idx-i32))
            admitted-u32 (u/admit (probe :u32 idx-u32))
            read-i32 (u/admit (probe :f32 (read-at idx-i32) :fields [short-field]))
            read-u32 (u/admit (probe :f32 (read-at idx-u32) :fields [short-field]))
            param-i32 (u/admit (probe :i32 (call :sub (call :i32 (param :sim/f)) (lits 1 :i32))
                                      :inputs [exact-near-one]))
            param-u32 (u/admit (probe :u32 (call :sub (call :u32 (param :sim/f)) (lits 1 :u32))
                                      :inputs [exact-near-one]))
            param-read (u/admit (probe :f32 (read-at (call :sub (call :i32 (param :sim/f))
                                                           (lits 1 :i32)))
                                       :fields [short-field] :inputs [exact-near-one]))]
        (doseq [[label admitted params expected]
                [["i32 literal" admitted-i32 {} 0]
                 ["u32 literal" admitted-u32 {} 0]
                 ["i32 param" param-i32 {:sim/f 0.99999999} 0]
                 ["u32 param" param-u32 {:sim/f 0.99999999} 0]]]
          (is (= :admitted (:status admitted)) label)
          (let [[lo hi] (get-in admitted [:range :material/out])
                actual (:material/out (evaluate admitted params {}))]
            (is (= [0 0] [lo hi]) label)
            (is (= expected actual) label)
            (is (<= lo actual hi)
                (str label ": evaluated result lies within admitted interval"))))
        (is (= :admitted (:status read-i32)))
        (is (= :admitted (:status read-u32)))
        (is (= :admitted (:status param-read)))
        (is (= {:material/out 42.0} (evaluate read-i32 {} {:field/column [42.0]})))
        (is (= {:material/out 42.0} (evaluate read-u32 {} {:field/column [42.0]})))
        (is (= {:material/out 42.0}
               (evaluate param-read {:sim/f 0.99999999} {:field/column [42.0]})))))
    (testing "R3-01: float->int casts beyond Float/MAX_VALUE and nonfinite inputs never throw"
      (is (= 2147483647 (scalar-out :i32 (call :i32 (call :exp (lits 90.0 :f32)))))
          "exp(90) > Float/MAX_VALUE saturates cleanly to i32 max")
      (is (= -2147483648 (scalar-out :i32 (call :i32 (call :neg (call :exp (lits 90.0 :f32))))))
          "-exp(90) < -Float/MAX_VALUE saturates cleanly to i32 min")
      (is (= 4294967295 (scalar-out :u32 (call :u32 (call :exp (lits 90.0 :f32)))))
          "exp(90) > Float/MAX_VALUE saturates cleanly to u32 max")
      (is (= 0 (scalar-out :u32 (call :u32 (call :neg (call :exp (lits 90.0 :f32))))))
          "-exp(90) < -Float/MAX_VALUE saturates cleanly to u32 min")
      ;; Admission of an out-of-range float literal refuses cleanly without throwing
      (is (= :refused (:status (u/admit (probe :i32 (call :i32 (lits 1.0e40 :f32)))))))
      (is (= :refused (:status (u/admit (probe :u32 (call :u32 (lits -1.0e40 :f32)))))))
      (let [f-in {:name :sim/f :type :f32 :units :f32 :domain :probe}
            cast-i (u/admit (probe :i32 (call :i32 (param :sim/f)) :inputs [f-in]))
            cast-u (u/admit (probe :u32 (call :u32 (param :sim/f)) :inputs [f-in]))]
        (is (= {:material/out 2147483647} (evaluate cast-i {:sim/f 1.0e40} {})))
        (is (= {:material/out -2147483648} (evaluate cast-i {:sim/f -1.0e40} {})))
        (is (= {:material/out 4294967295} (evaluate cast-u {:sim/f 1.0e40} {})))
        (is (= {:material/out 0} (evaluate cast-u {:sim/f -1.0e40} {})))
        (is (= :param-type-mismatch
               (refusal-reason-of #(evaluate cast-i {:sim/f ##Inf} {}))))
        (is (= :param-type-mismatch
               (refusal-reason-of #(evaluate cast-i {:sim/f ##-Inf} {}))))
        (is (= :param-type-mismatch
               (refusal-reason-of #(evaluate cast-i {:sim/f ##NaN} {})))))
      ;; Nonfinite operands produced inside the expression (+Inf, -Inf, NaN)
      (is (= 2147483647 (scalar-out :i32 (call :i32 (call :div (lits 1.0 :f32) zero)))))
      (is (= -2147483648 (scalar-out :i32 (call :i32 (call :div (lits -1.0 :f32) zero)))))
      (is (= 0 (scalar-out :i32 (call :i32 (call :div zero zero)))))
      (is (= 4294967295 (scalar-out :u32 (call :u32 (call :div (lits 1.0 :f32) zero)))))
      (is (= 0 (scalar-out :u32 (call :u32 (call :div (lits -1.0 :f32) zero)))))
      (is (= 0 (scalar-out :u32 (call :u32 (call :div zero zero))))))))


(deftest u32-multiplication-wraps-exactly-without-overflow
  (is (= 1 (scalar-out :u32 (call :mul (lits 4294967295 :u32) (lits 4294967295 :u32))))
      "R3 P1-7: 4294967295u * 4294967295u = 1u, no long overflow")
  (is (= 1 (scalar-out :i32 (call :mul (lits 2147483647 :i32) (lits 2147483647 :i32))))
      "2147483647^2 mod 2^32 is 1, interpreted as i32")
  (is (refused? (u/admit (probe-read (call :mul (lits 4294967295 :u32)
                                           (lits 4294967295 :u32))))
                :unproven-index)
      "an interval product that leaves the safe domain drops its proof"))


(deftest an-invoked-function-binds-parameter-types
  (let [functions {:fn/half {:params [:fn/a]
                             :body (call :div (param :fn/a) (lits 2 :i32))}}
        body {:type :invoke :name :fn/half :args [(lits 7 :i32)]}
        admitted (u/admit (probe :i32 body :functions functions))]
    (is (= :admitted (:status admitted)))
    (is (= {:material/out 3} (evaluate admitted {} {}))
        "R3 P1-8: 7i / 2i inside an invoke is integer division (3), not 3.5")))


(deftest float-modulo-by-zero-is-refused-cleanly
  (is (= :division-by-zero
         (refusal-reason-of
           #(let [admitted (u/admit (probe :f32 (call :mod (lits 1 :f32) zero)))]
              (u/evaluate admitted {:params {} :fields {}}))))
      "R3 P1-9: float mod by zero refuses, never throws ArithmeticException")
  (is (= :division-by-zero
         (refusal-reason-of
           #(let [admitted (u/admit (probe [:vec :f32 2]
                                           (call :mod (combine (lits 1 :f32) (lits 2 :f32))
                                                 (combine (lits 1 :f32) zero))))]
              (u/evaluate admitted {:params {} :fields {}}))))
      "vector float mod with a zero lane refuses cleanly")
  (are [x y expected] (= expected (scalar-out :f32 (call :mod (lits x :f32) (lits y :f32))))
    7.0 2.0 1.0
    -7.0 2.0 1.0
    7.0 -2.0 -1.0
    5.5 2.0 1.5
    -5.5 2.0 0.5))


(deftest boolean-logical-operators-evaluate
  (are [body expected] (= expected (scalar-out :bool body))
    (call :not (lits true :bool)) false
    (call :not (lits false :bool)) true
    (call :and (lits true :bool) (lits false :bool)) false
    (call :and (lits true :bool) (lits true :bool)) true
    (call :or (lits false :bool) (lits true :bool)) true
    (call :or (lits false :bool) (lits false :bool)) false))


(deftest unsupported-primitive-signatures-are-refused
  (are [body] (refused? (u/admit (probe :f32 body)) :type)
    (call :length zero)
    (call :dot zero zero)
    (call :normalize zero))
  (let [ivec2 (combine (lits 1 :i32) (lits 2 :i32))]
    (is (refused? (u/admit (probe :i32 (call :mix (lits 1 :i32) (lits 2 :i32) (lits 3 :i32))))
                  :type)
        "R3 P1-12: integer mix is unsupported")
    (is (refused? (u/admit (probe :i32 (call :step (lits 1 :i32) (lits 2 :i32))))
                  :type)
        "integer step is unsupported")
    (is (refused? (u/admit (probe :i32 (call :length ivec2))) :type)
        "integer vector length is unsupported")
    (is (refused? (u/admit (probe :i32 (call :dot ivec2 ivec2))) :type)
        "integer vector dot is unsupported")
    (is (refused? (u/admit (probe [:vec :i32 2] (call :normalize ivec2))) :type)
        "integer vector normalize is unsupported"))
  (are [body] (refused? (u/admit (probe :f32 body)) :arity)
    (call :mix zero zero)
    (call :clamp zero zero)
    (call :step zero)
    (call :sin zero zero)
    (call :f32 zero zero))
  (testing "integer abs returns an exact integer, matching its declared type"
    (let [v (scalar-out :i32 (call :abs (lits -5 :i32)))]
      (is (= 5 v))
      (is (integer? v)))
    (is (= -2147483648 (scalar-out :i32 (call :abs (lits -2147483648 :i32))))))
  (testing "every admitted primitive signature evaluates to its declared type"
    (let [f1 (lits 1.5 :f32)
          f2 (lits 2.0 :f32)
          f3 (lits 0.5 :f32)
          fv2 (combine f1 f2)
          fv3 (combine f1 f2 f3)
          i1 (lits -7 :i32)
          i2 (lits 3 :i32)
          i3 (lits 5 :i32)
          iv2 (combine i1 i2)
          u1 (lits 7 :u32)
          u2 (lits 3 :u32)
          u3 (lits 5 :u32)
          uv2 (combine u1 u2)
          m2 {:type :literal :value [1.0 0.0 0.0 1.0] :value-type [:mat :f32 2]}
          matches-type? (fn matches-type?
                          [t v]
                          (cond
                            (= :f32 t) #?(:cljs (number? v)
                                          :default (and (number? v) (not (integer? v))))
                            (= :i32 t) (and (integer? v) (<= -2147483648 v 2147483647))
                            (= :u32 t) (and (integer? v) (<= 0 v 4294967295))
                            (= :bool t) (boolean? v)
                            (and (vector? t) (= :vec (first t)))
                            (and (vector? v) (= (nth t 2) (count v))
                                 (every? #(matches-type? (nth t 1) %) v))
                            (and (vector? t) (= :mat (first t)))
                            (and (vector? v) (= (* (nth t 2) (nth t 2)) (count v))
                                 (every? #(matches-type? :f32 %) v))
                            :else false))
          cases [[:f32 (call :add f1 f2)]
                 [:f32 (call :sub f1 f2)]
                 [:f32 (call :mul f1 f2)]
                 [:f32 (call :div f1 f2)]
                 [:f32 (call :min f1 f2)]
                 [:f32 (call :max f1 f2)]
                 [:f32 (call :mod f1 f2)]
                 [:f32 (call :neg f1)]
                 [:f32 (call :abs f1)]
                 [:f32 (call :clamp f1 f3 f2)]
                 [:f32 (call :mix f1 f2 f3)]
                 [:f32 (call :step f3 f1)]
                 [:f32 (call :dot fv2 fv2)]
                 [:f32 (call :length fv2)]
                 [[:vec :f32 2] (call :normalize fv2)]
                 [[:vec :f32 3] (call :cross fv3 fv3)]
                 [[:vec :f32 2] (call :mat-vec m2 fv2)]
                 [[:mat :f32 2] (call :mat-mat m2 m2)]
                 [:f32 (call :pow f1 f2)]
                 [:f32 (call :sqrt f2)]
                 [:f32 (call :rsqrt f2)]
                 [:f32 (call :exp f3)]
                 [:f32 (call :exp2 f3)]
                 [:f32 (call :log f2)]
                 [:f32 (call :log2 f2)]
                 [:f32 (call :sin f3)]
                 [:f32 (call :cos f3)]
                 [:f32 (call :floor f1)]
                 [:f32 (call :ceil f1)]
                 [:f32 (call :fract f1)]
                 [:f32 (call :round f1)]
                 [:bool (call :less f1 f2)]
                 [[:vec :bool 2] (call :less fv2 fv2)]
                 [:i32 (call :add i1 i2)]
                 [:i32 (call :sub i1 i2)]
                 [:i32 (call :mul i1 i2)]
                 [:i32 (call :div i1 i2)]
                 [:i32 (call :min i1 i2)]
                 [:i32 (call :max i1 i2)]
                 [:i32 (call :mod i1 i2)]
                 [:i32 (call :neg i1)]
                 [:i32 (call :abs i1)]
                 [:i32 (call :clamp i1 i2 i3)]
                 [[:vec :i32 2] (call :add iv2 iv2)]
                 [[:vec :i32 2] (call :abs iv2)]
                 [[:vec :i32 2] (call :clamp iv2 i2 i3)]
                 [:bool (call :less i1 i2)]
                 [[:vec :bool 2] (call :equal iv2 iv2)]
                 [:u32 (call :add u1 u2)]
                 [:u32 (call :sub u1 u2)]
                 [:u32 (call :mul u1 u2)]
                 [:u32 (call :div u1 u2)]
                 [:u32 (call :min u1 u2)]
                 [:u32 (call :max u1 u2)]
                 [:u32 (call :mod u1 u2)]
                 [:u32 (call :neg u1)]
                 [:u32 (call :abs u1)]
                 [:u32 (call :clamp u1 u2 u3)]
                 [[:vec :u32 2] (call :mul uv2 uv2)]
                 [:f32 (call :f32 i1)]
                 [:i32 (call :i32 f1)]
                 [:u32 (call :u32 f1)]
                 [:bool (call :not (lits true :bool))]
                 [:bool (call :and (lits true :bool) (lits false :bool))]
                 [:bool (call :or (lits false :bool) (lits true :bool))]]]
      (doseq [[t body] cases]
        (let [v (scalar-out t body)]
          (is (matches-type? t v)
              (str "expected " t " for " (pr-str body) ", got " (pr-str v))))))))


(deftest integer-vector-lanes-are-validated-and-preserved
  (is (not (u/constant-valid? (constant :k/a [:vec :u32 2] [-1 0.5])))
      "R3 P1-13: a u32 vector rejects a negative/fractional lane")
  (is (not (u/constant-valid? (constant :k/b [:vec :i32 2] [1 2.5]))))
  (is (u/constant-valid? (constant :k/c [:vec :u32 2] [1 2])))
  (let [admitted (u/admit (probe [:vec :i32 2]
                                 (combine (lits 1 :i32) (lits 2 :i32))))]
    (is (= :admitted (:status admitted)))
    (is (= {:material/out [1 2]} (evaluate admitted {} {}))
        "integer combine keeps exact integer lanes")
    (is (every? integer? (:material/out (evaluate admitted {} {}))))))


(deftest bool-types-are-not-host-shareable
  (is (not (u/field-valid? {:name :field/b :type :bool :length 4})))
  (is (not (u/field-valid? {:name :field/b :type [:vec :bool 2] :length 4})))
  (is (not (u/field-valid? {:name :field/b :type [:array :bool 2] :length 4})))
  (is (not (u/field-valid? {:name :field/b :type [:array [:vec :bool 2] 2] :length 4})))
  (is (u/field-valid? {:name :field/f :type [:vec :f32 2] :length 4}))
  (doseq [bad-type [:bool [:vec :bool 2] [:array :bool 2] [:array [:vec :bool 2] 2]]]
    (let [bool-input {:name :sim/flag :type bad-type :uniform true
                      :units :flag :domain :probe}]
      (is (refused? (u/admit (probe :f32 zero :inputs [bool-input])) :entry-invalid)
          (str "uniform input rejects non-host-shareable " bad-type))))
  (is (= :admitted (:status (u/admit (probe :bool (call :less heat (lits 0.5 :f32))
                                            :inputs [heat-input]))))
      "bool expressions and outputs remain legal"))


(deftest malformed-top-level-definitions-refuse-cleanly
  (is (= :definition-required (:reason (:diagnostic (u/admit 123))))
      "R3 P1-15: a non-map definition refuses without throwing")
  (is (= :definition-required (:reason (:diagnostic (u/admit nil)))))
  (is (= :definition-required (:reason (:diagnostic (u/admit [])))))
  (is (refused? (u/admit (probe :f32 zero) {:limits {:max-work ##NaN}}) :limits-invalid))
  (let [deep-array (reduce (fn [t _] [:array t 1]) :f32 (range 500))]
    (is (not (u/value-type? deep-array))
        "deeply nested array types are refused without stack overflow")
    (is (not (u/field-valid? {:name :field/d :type deep-array :length 1})))))


(deftest max-inline-depth-zero-rejects-any-invocation
  (let [functions {:fn/id {:params [:fn/x] :body (param :fn/x)}}
        body {:type :invoke :name :fn/id :args [(lits 1 :i32)]}]
    (is (refused? (u/admit (probe :i32 body :functions functions)
                           {:limits {:max-inline-depth 0}})
                  :inline-depth-exceeded)
        "R3 P2-16: at depth ceiling 0 no invocation may inline")
    (is (= :admitted (:status (u/admit (probe :i32 body :functions functions)
                                       {:limits {:max-inline-depth 1}}))))))


(deftest runtime-parameter-values-are-validated-against-their-contract
  (let [admitted (u/admit (probe :f32 heat :inputs [heat-input]))]
    (is (= :admitted (:status admitted)))
    (is (= :param-out-of-range
           (refusal-reason-of #(u/evaluate admitted {:params {:sim/heat 2.0} :fields {}})))
        "R3 P1-19: a value outside the declared range [0 1] is refused")
    (is (= :param-type-mismatch
           (refusal-reason-of #(u/evaluate admitted {:params {:sim/heat "hot"} :fields {}})))
        "a value of the wrong type is refused")
    (is (= {:material/out 0.5} (evaluate admitted {:sim/heat 0.5} {})))))


;; -----------------------------------------------------------------------------
;; wgsl-3 R2 regressions: P0-02 specialization options & P1-06 integer div/mod
;; -----------------------------------------------------------------------------

(deftest specialization-key-folds-all-code-generating-options-p0-02
  (let [hot (u/admit heat-ramp)
        basis {:manifest (w/digest {:m 1})
               :entry :shader/main
               :attribute-signature [[:sim/heat :f32 false]]
               :precision :f32
               :features #{}}
        base-key (u/specialization-key hot basis)
        digest (fn [b] (:digest (u/specialization-key hot b)))]
    (testing "each of :input-realizations, :count-param, :output-length, :index-param changes the digest"
      (doseq [[k v] [[:input-realizations {:sim/heat :encoded-srgb-unorm}]
                     [:input-realizations {:sim/heat :hardware-srgb}]
                     [:count-param :sim/count]
                     [:output-length 64]
                     [:index-param :sim/idx]]]
        (is (not= (:digest base-key) (digest (assoc basis k v)))
            (str k " = " v " must change specialization digest"))))
    (testing "pairwise distinct values for each option produce distinct digests"
      (is (not= (digest (assoc basis :output-length 2))
                (digest (assoc basis :output-length 3))))
      (is (not= (digest (assoc basis :output-length 2))
                (digest (assoc basis :count-param :sim/count))))
      (is (not= (digest (assoc basis :input-realizations {:sim/heat :encoded-srgb-unorm}))
                (digest (assoc basis :input-realizations {:sim/heat :hardware-srgb}))))
      (is (not= (digest (assoc basis :index-param :sim/a))
                (digest (assoc basis :index-param :sim/b)))))
    (testing "default normalization: empty {} and explicit :linear match omitted"
      (is (= (:digest base-key) (digest (assoc basis :input-realizations {}))))
      (is (= (:digest base-key) (digest (assoc basis :input-realizations {:sim/heat :linear}))))
      (is (= (:digest base-key) (digest (assoc basis :output-length nil :count-param nil :index-param nil)))))
    (testing "unknown extra fields on (:key admitted) do not leak into canonical basis"
      (is (= base-key (u/specialization-key (assoc-in hot [:key :extra] :bad) basis))))))


(deftest integer-div-and-mod-component-aware-soundness-p1-06
  (testing "vector integer :div and :mod refuse statically zero lanes"
    (let [v78 {:type :literal :value [7 8] :value-type [:vec :i32 2]}
          v02 {:type :literal :value [0 2] :value-type [:vec :i32 2]}
          u78 {:type :literal :value [7 8] :value-type [:vec :u32 2]}
          u20 {:type :literal :value [2 0] :value-type [:vec :u32 2]}]
      (is (refused? (u/admit (probe [:vec :i32 2] (call :div v78 v02))) :division-by-zero))
      (is (refused? (u/admit (probe [:vec :i32 2] (call :mod v78 v02))) :division-by-zero))
      (is (refused? (u/admit (probe [:vec :u32 2] (call :div u78 u20))) :division-by-zero))
      (is (refused? (u/admit (probe [:vec :u32 2] (call :mod u78 u20))) :division-by-zero))))

  (testing "signed INT_MIN / -1 and INT_MIN % -1 refused on both scalar and vector lanes"
    (let [vmin {:type :literal :value [-2147483648 5] :value-type [:vec :i32 2]}
          vneg {:type :literal :value [-1 2] :value-type [:vec :i32 2]}]
      (is (refused? (u/admit (probe :i32 (call :mod (lits -2147483648 :i32) (lits -1 :i32))))
                    :integer-overflow))
      (is (refused? (u/admit (probe [:vec :i32 2] (call :div vmin vneg))) :integer-overflow))
      (is (refused? (u/admit (probe [:vec :i32 2] (call :mod vmin vneg))) :integer-overflow))
      (is (refused? (u/admit (probe :i32 (call :div (param :sim/a) (lits -1 :i32))
                                    :inputs [{:name :sim/a :type :i32 :units :n :domain :probe}]))
                    :integer-overflow)
          "unranged dividend with divisor -1 could be INT_MIN")))

  (testing "unproved runtime scalar and vector divisors are refused; proved nonzero divisors are admitted"
    (is (refused? (u/admit (probe :i32 (call :mod (lits 7 :i32) (param :sim/d))
                                  :inputs [{:name :sim/d :type :i32 :units :n :domain :probe}]))
                  :division-by-zero))
    (is (refused? (u/admit (probe :i32 (call :div (lits 7 :i32) (param :sim/d))
                                  :inputs [{:name :sim/d :type :i32 :range [-2 2] :units :n :domain :probe}]))
                  :division-by-zero))
    (is (refused? (u/admit (probe [:vec :i32 2]
                                  (call :div {:type :literal :value [7 8] :value-type [:vec :i32 2]}
                                        (param :sim/vd))
                                  :inputs [{:name :sim/vd :type [:vec :i32 2] :units :n :domain :probe}]))
                  :division-by-zero))
    ;; Proved strictly negative divisor + bounded dividend excluding INT_MIN -> admitted
    (let [neg-div (u/admit (probe :i32 (call :div (param :sim/a) (param :sim/d))
                                  :inputs [{:name :sim/a :type :i32 :range [-100 100] :units :n :domain :probe}
                                           {:name :sim/d :type :i32 :range [-5 -1] :units :n :domain :probe}]))
          vec-mod (u/admit (probe [:vec :i32 2]
                                  (call :mod {:type :literal :value [-7 7] :value-type [:vec :i32 2]}
                                        {:type :literal :value [3 -2] :value-type [:vec :i32 2]})))
          vec-ranged (u/admit (probe [:vec :i32 2]
                                     (call :div {:type :literal :value [7 8] :value-type [:vec :i32 2]}
                                           (param :sim/vd))
                                     :inputs [{:name :sim/vd :type [:vec :i32 2] :range [1 4]
                                               :units :n :domain :probe}]))]
      (is (= :admitted (:status neg-div)))
      (is (= {:material/out -3} (evaluate neg-div {:sim/a 7 :sim/d -2} {})))
      (is (= :admitted (:status vec-mod)))
      (is (= {:material/out [2 -1]} (evaluate vec-mod {} {})))
      (is (= :admitted (:status vec-ranged)))
      (is (= {:material/out [3 2]} (evaluate vec-ranged {:sim/vd [2 4]} {})))))

  (testing "R2-P0 & P1-06: ranged vec2 parameter replicates [lo hi] across every lane (never singleton [lo lo] / [hi hi])"
    ;; Codex R2-P0 counterexample: [:vec :i32 2] with :range [0 1] indexing a length-1 field via component 0 MUST refuse!
    (is (refused? (u/admit (probe :i32 {:type :read :field :p/f
                                        :index {:type :component
                                                :of (param :p/d)
                                                :index 0}}
                                  :inputs [{:name :p/d :type [:vec :i32 2] :range [0 1]
                                            :uniform true :units :n :domain :test}]
                                  :fields [{:name :p/f :type :i32 :length 1}]))
                  :unproven-index)
        "R2-P0: component 0 of [:vec :i32 2] :range [0 1] ranges over [0 1], exceeding length-1 field")
    ;; Codex R2 P1-06 counterexample: [:vec :i32 2] divisor with :range [-2 2] spans 0 on every lane -> MUST refuse!
    (is (refused? (u/admit (probe [:vec :i32 2]
                                  (call :div {:type :literal :value [7 8] :value-type [:vec :i32 2]}
                                        (param :p/d))
                                  :inputs [{:name :p/d :type [:vec :i32 2] :range [-2 2]
                                            :uniform true :units :n :domain :test}]))
                  :division-by-zero)
        "R2 P1-06: [:vec :i32 2] divisor with :range [-2 2] spans 0 on both lanes")
    (is (refused? (u/admit (probe [:vec :i32 2]
                                  (call :mod {:type :literal :value [7 8] :value-type [:vec :i32 2]}
                                        (param :p/d))
                                  :inputs [{:name :p/d :type [:vec :i32 2] :range [-2 2]
                                            :uniform true :units :n :domain :test}]))
                  :division-by-zero)
        "R2 P1-06: [:vec :i32 2] mod divisor with :range [-2 2] spans 0 on both lanes")
    ;; Positive contrast: [:vec :i32 2] with :range [0 0] safely indexes length-1 field
    (is (= :admitted
           (:status (u/admit (probe :i32 {:type :read :field :p/f
                                          :index {:type :component
                                                  :of (param :p/d)
                                                  :index 0}}
                                    :inputs [{:name :p/d :type [:vec :i32 2] :range [0 0]
                                              :uniform true :units :n :domain :test}]
                                    :fields [{:name :p/f :type :i32 :length 1}])))))))
