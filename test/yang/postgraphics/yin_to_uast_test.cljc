(ns yang.postgraphics.yin-to-uast-test
  "Portable 4-runtime test suite (CLJ, CLJS, CLJD, Jolt) for
   `yang.postgraphics.yin-to-uast` (docs/design/yang.postgraphics.wgsl.md
   §5.2, §7.4, §9, §10 wgsl-8):

   - Gate 1: Polyglot equivalence across two pinned frontends (`yang.clojure`
             and `yang.python.antlr.*`) lowering to IDENTICAL normalized
             `dao.postgraphics.uast` graphs, IDENTICAL `specialization-key`
             digests, and BYTE-IDENTICAL WGSL + SHA-256 `content-hash`.
   - Gate 2: Static refusals (closures, recursion, unbounded loops, host
             effects, heap allocation, oversized/deeply nested ASTs, invalid
             specs) with exact non-empty `:node-path` diagnostics.
   - Gate 3: Unitarity — content-addressed provenance persistence, retrieval
             of original Yin Universal AST after cache eviction, and
             independent replay reproducing identical UAST, specialization key,
             and byte-identical WGSL.
   - Gate 4: Negative-contract & layer-isolation verification."
  (:require
    #?@(:cljd []
        :clj [[clojure.java.io :as io]
              [clojure.string :as str]])
    [clojure.test :refer [deftest is testing]]
    [dao.jing.mem :as jing-mem]
    [dao.postgraphics.uast :as uast]
    [dao.postgraphics.world :as world]
    [yang.clojure :as yclj]
    [yang.postgraphics.wgpu.uast :as wgpu-uast]
    [yang.postgraphics.yin-to-uast :as y2u]
    [yang.python.antlr.lower :as py-lower]
    [yang.python.antlr.parser :as py-parser]
    [yang.wgsl :as wgsl]))


;; =============================================================================
;; Pinned Frontend Descriptors, Helpers & Shared Shader Specs
;; =============================================================================

(def ^:private clj-frontend
  {:id :yang.clojure
   :revision "yang.clojure-v1"})


(def ^:private py-frontend
  {:id :yang.python.antlr
   :revision py-parser/grammar-id})


(def ^:private manifest-v1
  (keyword "hash" (str "sha256-" (world/digest {:manifest :wgpu-uast-gen-v1}))))


(defn- basis-for
  ([admit-res] (basis-for admit-res {}))
  ([admit-res overrides]
   (let [admitted (:admitted admit-res)
         g (:graph admitted)
         addr (get-in admitted [:key :graph])
         manifest (get overrides :manifest manifest-v1)]
     (merge {:manifest manifest
             :approved [addr manifest]
             :binding-realization :packed-uniform-v1
             :entry :shader/main
             :attribute-signature (mapv (juxt :name :type :uniform) (:inputs g))
             :precision :f32
             :features #{}
             :output-transfer :linear
             :alpha-mode :premultiplied
             :source-derivation (:source-derivation admit-res)
             :parent (:source-derivation-address admit-res)}
            overrides))))


(defn- py->yin-ast
  "Parse Python source through the pinned `yang.python.antlr.parser` and lower
   to canonical Yin Universal AST via `yang.python.antlr.lower/lower-module-body`."
  ([src] (py->yin-ast src false))
  ([src display?]
   (let [pk (py-parser/parse-source src)]
     (py-lower/lower-module-body pk nil display?))))


(def ^:private heat-ramp-base-spec
  {:id :hash/heat-ramp
   :stage :fragment
   :inputs [{:name :sim/heat
             :type :f32
             :range [0 1]
             :uniform false
             :units :kelvin
             :domain :temperature}]
   :outputs [{:name :material/radiance
              :type [:vec :f32 3]
              :range [0 1]
              :units :linear-radiance
              :domain :linear-srgb}]
   :constants [{:name :material/zero :type :f32 :value 0.0}
               {:name :material/one :type :f32 :value 1.0}
               {:name :material/ember :type :f32 :value 0.6}
               {:name :material/cold :type [:vec :f32 3] :value [0.1 0.2 0.5]}
               {:name :material/ember-color :type [:vec :f32 3] :value [1.0 0.4 0.1]}
               {:name :material/peak :type [:vec :f32 3] :value [1.0 1.0 0.6]}]
   :param-map {'heat :sim/heat
               'zero :material/zero
               'one :material/one
               'ember :material/ember
               'cold :material/cold
               'ember-color :material/ember-color
               "ember_color" :material/ember-color
               'peak :material/peak}})


(def ^:private velvet-base-spec
  {:id :material/velvet
   :stage :fragment
   :inputs [{:name :material/cos-theta
             :type :f32
             :range [0 1]
             :uniform false
             :units :scalar
             :domain :direction}
            {:name :material/normal
             :type [:vec :f32 3]
             :uniform false
             :units :direction
             :domain :geometry}
            {:name :material/view
             :type [:vec :f32 3]
             :uniform false
             :units :direction
             :domain :geometry}
            {:name :material/roughness
             :type :f32
             :range [0 1]
             :uniform true
             :units :scalar
             :domain :material}
            {:name :material/sheen
             :type :f32
             :range [0 4]
             :uniform true
             :units :scalar
             :domain :material}]
   :outputs [{:name :material/brdf
              :type :f32
              :range [0 1]
              :units :scalar
              :domain :linear-srgb}]
   :constants [{:name :material/lobe-count :type :i32 :value 4}
               {:name :material/zero :type :f32 :value 0.0}
               {:name :material/one :type :f32 :value 1.0}]
   :fields [{:name :field/velvet-lobes :type :f32 :length 4}]})


(def ^:private vec-surface-base-spec
  {:id :paint/vec-surface
   :stage :fragment
   :inputs [{:name :paint/uv
             :type [:vec :f32 2]
             :uniform false
             :units :uv
             :domain :geometry}
            {:name :paint/gain
             :type :f32
             :range [0 1]
             :uniform true
             :units :scalar
             :domain :shader}]
   :outputs [{:name :paint/color
              :type [:vec :f32 3]
              :units :linear-radiance
              :domain :linear-srgb}]
   :constants [{:name :paint/idx :type :i32 :value 2}]
   :fields [{:name :field/lut :type :f32 :length 4}]
   :textures [{:name :tex/albedo :kind :texture-2d :format :rgba8unorm :components [:vec :f32 4]}]})


;; Pinned digests matching `test/yang/postgraphics/wgpu/uast_test.cljc`
(def ^:private pinned-heat-ramp-linear
  {:sk-digest "89c14593df40893d48f43a14c47eb47792456e073b8ef6081960a02a9f9af2a9"
   :content-hash "33537d36b9d90804a9053d75ce7fbccb727be6a542223a6cbb257d4f256e4830"})


(def ^:private pinned-heat-ramp-srgb
  {:sk-digest "db2eaf2ee445a6dc9b47327f23aea1ddc84c154cee207c3849a1f44bd8d3a2b2"
   :content-hash "893ce56959bc5bb186ba649228e4500b09b62e88450fc0ca41900915e4f255ce"})


(def ^:private pinned-velvet
  {:sk-digest "e3e7f40cb2a2c08d94662c672fcaadf3f16efc75061d33101591e94cedd56870"
   :content-hash "1e9fb628c4e72e65b9e77e6b55ac61c9f62cfc56234e7913a2ff89f1a8b18b17"})


;; Canonical heat-ramp shader in Clojure & Python
(def ^:private clj-heat-ramp-form
  '(let [t (clamp heat zero one)]
     (if (< heat ember)
       (mix cold ember-color (/ t ember))
       (mix ember-color peak (/ (- t ember) (- one ember))))))


(def ^:private clj-heat-ramp-defn-form
  '(defn heat-ramp
     [heat]
     (let [t (clamp heat zero one)]
       (if (< heat ember)
         (mix cold ember-color (/ t ember))
         (mix ember-color peak (/ (- t ember) (- one ember)))))))


(def ^:private py-heat-ramp-src
  (str "def heat_ramp(heat):\n"
       "    t = clamp(heat, zero, one)\n"
       "    if heat < ember:\n"
       "        return mix(cold, ember_color, t / ember)\n"
       "    else:\n"
       "        return mix(ember_color, peak, (t - ember) / (one - ember))\n"))


(def ^:private py-heat-ramp-early-return-src
  (str "def heat_ramp(heat):\n"
       "    t = clamp(heat, zero, one)\n"
       "    if heat < ember:\n"
       "        return mix(cold, ember_color, t / ember)\n"
       "    return mix(ember_color, peak, (t - ember) / (one - ember))\n"))


(def ^:private py-heat-ramp-branch-assign-src
  (str "def heat_ramp(heat):\n"
       "    t = clamp(heat, zero, one)\n"
       "    if heat < ember:\n"
       "        out = mix(cold, ember_color, t / ember)\n"
       "    else:\n"
       "        out = mix(ember_color, peak, (t - ember) / (one - ember))\n"
       "    return out\n"))


(def ^:private py-heat-ramp-script-src
  (str "t = clamp(heat, zero, one)\n"
       "mix(cold, ember_color, t / ember) if heat < ember else mix(ember_color, peak, (t - ember) / (one - ember))\n"))


(defn- resolve-ast-path
  "Walk a diagnostic `:node-path` (`[:root k1 k2 ...]`) into the original Yin
   Universal AST `yin-ast`, returning the referenced node (or `::not-found`)."
  [yin-ast node-path]
  (when (and (vector? node-path) (= :root (first node-path)))
    (reduce (fn [cur seg]
              (cond
                (and (map? cur) (contains? cur seg)) (get cur seg)
                (and (vector? cur) (integer? seg) (<= 0 seg) (< seg (count cur))) (nth cur seg)
                :else (reduced ::not-found)))
            yin-ast
            (rest node-path))))


(defn- assert-refused-with-path!
  ([res expected-reason]
   (assert-refused-with-path! res expected-reason nil))
  ([res expected-reason expected-path-prefix]
   (is (= :refused (:status res)))
   (is (= expected-reason (:reason res)))
   (is (seq (:diagnostics res)))
   (let [d0 (first (:diagnostics res))
         np (:node-path d0)]
     (is (= expected-reason (:reason d0)))
     (is (vector? np))
     (is (pos? (count np)))
     (when expected-path-prefix
       (is (= expected-path-prefix (vec (take (count expected-path-prefix) np)))
           (str "Expected node-path prefix " expected-path-prefix " but got " np)))
     np)))


(defn- assert-refused-at-node!
  "Assert refusal with `expected-reason`, resolve `:node-path` directly against
   `yin-ast`, verify non-trivial depth when `nested?` is true, and check
   `(node-pred offending-node)` (P3-10)."
  ([yin-ast res expected-reason node-pred]
   (assert-refused-at-node! yin-ast res expected-reason node-pred true))
  ([yin-ast res expected-reason node-pred nested?]
   (let [np (assert-refused-with-path! res expected-reason [:root])
         node (resolve-ast-path yin-ast np)]
     (when nested?
       (is (> (count np) 1) (str "Expected nested non-trivial node-path, got " np)))
     (is (not= ::not-found node) (str "Diagnostic path " np " did not resolve in Yin AST"))
     (is (true? (boolean (node-pred node)))
         (str "Node at " np " did not match predicate; got: " (pr-str node)))
     np)))


;; =============================================================================
;; Gate 1: Polyglot Equivalence Across Two Distinct Pinned Frontends
;; =============================================================================

(deftest gate-1-polyglot-heat-ramp-equivalence-test
  (let [clj-spec (assoc heat-ramp-base-spec :frontend clj-frontend)
        py-spec (assoc heat-ramp-base-spec :frontend py-frontend)
        clj-ast (yclj/compile clj-heat-ramp-form)
        clj-defn-ast (yclj/compile clj-heat-ramp-defn-form)
        clj-res (y2u/admit-yin-ast clj-ast clj-spec)
        clj-defn-res (y2u/admit-yin-ast clj-defn-ast clj-spec)
        clj-wgsl-lin (wgpu-uast/compile-wgsl (:admitted clj-res) (basis-for clj-res {:output-transfer :linear}))
        clj-wgsl-srgb (wgpu-uast/compile-wgsl (:admitted clj-res) (basis-for clj-res {:output-transfer :srgb-unorm}))]
    (testing "Clojure expression and Clojure defn forms both lower to pinned :hash/heat-ramp"
      (is (= :ok (:status clj-res)))
      (is (= :ok (:status clj-defn-res)))
      (is (= (get-in clj-res [:admitted :graph]) (get-in clj-defn-res [:admitted :graph])))
      (is (uast/derivation-record? (:source-derivation clj-res)))
      (is (= :source-admission (get-in clj-res [:source-derivation :dao.postgraphics.derivation/kind])))
      (is (= clj-frontend (get-in clj-res [:source-derivation :dao.postgraphics.derivation/frontend])))
      (is (= :ok (:status clj-wgsl-lin)))
      (is (= :ok (:status clj-wgsl-srgb)))
      (is (= (:sk-digest pinned-heat-ramp-linear) (get-in clj-wgsl-lin [:specialization-key :digest])))
      (is (= (:content-hash pinned-heat-ramp-linear) (:content-hash clj-wgsl-lin)))
      (is (= (:sk-digest pinned-heat-ramp-srgb) (get-in clj-wgsl-srgb [:specialization-key :digest])))
      (is (= (:content-hash pinned-heat-ramp-srgb) (:content-hash clj-wgsl-srgb)))
      (is (uast/derivation-record? (:derivation clj-wgsl-lin)))
      (is (= (:source-derivation-address clj-res)
             (get-in clj-wgsl-lin [:derivation :dao.postgraphics.derivation/parent]))))

    (when (py-parser/available?)
      (doseq [[label py-src display?]
              [["Python def + if/else return" py-heat-ramp-src false]
               ["Python def + early return" py-heat-ramp-early-return-src false]
               ["Python def + branch assignment" py-heat-ramp-branch-assign-src false]
               ["Python top-level assign + ternary" py-heat-ramp-script-src true]]]
        (testing (str label " matches Clojure :hash/heat-ramp byte-for-byte")
          (let [py-ast (py->yin-ast py-src display?)
                py-res (y2u/admit-yin-ast py-ast py-spec)
                py-wgsl-lin (wgpu-uast/compile-wgsl (:admitted py-res) (basis-for py-res {:output-transfer :linear}))
                py-wgsl-srgb (wgpu-uast/compile-wgsl (:admitted py-res) (basis-for py-res {:output-transfer :srgb-unorm}))]
            (is (= :ok (:status py-res)))
            (is (= :ok (:status py-wgsl-lin)))
            (is (= :ok (:status py-wgsl-srgb)))
            ;; Distinct originating Universal ASTs & frontends
            (is (not= (:source-ast-address clj-res) (:source-ast-address py-res)))
            (is (not= (:source-derivation-address clj-res) (:source-derivation-address py-res)))
            (is (= py-frontend (get-in py-res [:source-derivation :dao.postgraphics.derivation/frontend])))
            ;; IDENTICAL normalized restricted UAST graph & graph address
            (is (= (get-in clj-res [:admitted :graph]) (get-in py-res [:admitted :graph])))
            (is (= (get-in clj-res [:admitted :key :graph]) (get-in py-res [:admitted :key :graph])))
            ;; IDENTICAL specialization-key lowercase-hex digests
            (is (= (get-in clj-wgsl-lin [:specialization-key :digest])
                   (get-in py-wgsl-lin [:specialization-key :digest])))
            (is (= (get-in clj-wgsl-srgb [:specialization-key :digest])
                   (get-in py-wgsl-srgb [:specialization-key :digest])))
            ;; BYTE-IDENTICAL emitted WGSL & SHA-256 content-hash
            (is (= (:wgsl clj-wgsl-lin) (:wgsl py-wgsl-lin)))
            (is (= (:content-hash clj-wgsl-lin) (:content-hash py-wgsl-lin)))
            (is (= (:wgsl clj-wgsl-srgb) (:wgsl py-wgsl-srgb)))
            (is (= (:content-hash clj-wgsl-srgb) (:content-hash py-wgsl-srgb)))
            (is (= (wgsl/content-hash (:wgsl py-wgsl-lin)) (:content-hash py-wgsl-lin)))
            ;; Stage-2 target-lowering provenance chains to Python's Stage-1 source-admission
            (is (uast/derivation-record? (:derivation py-wgsl-lin)))
            (is (= (:source-derivation-address py-res)
                   (get-in py-wgsl-lin [:derivation :dao.postgraphics.derivation/parent])))
            ;; CPU oracle parity check
            (let [eval-clj (uast/evaluate (:admitted clj-res) {:params {:sim/heat 0.3}})
                  eval-py (uast/evaluate (:admitted py-res) {:params {:sim/heat 0.3}})]
              (is (= eval-clj eval-py)))))))))


(deftest gate-1-polyglot-velvet-helper-and-fold-equivalence-test
  (let [clj-ast (yclj/compile
                  '(do
                     (defn lobe
                       [weight order cosine]
                       (* weight (pow cosine (f32 order))))
                     (* (fold velvet-lobes lobe-count 0.0
                              (fn [acc elem idx]
                                (+ acc (lobe elem idx cos-theta))))
                        (* (clamp (dot (normalize normal) (normalize view)) zero one)
                           (* roughness sheen)))))
        clj-res (y2u/admit-yin-ast clj-ast (assoc velvet-base-spec :frontend clj-frontend))
        clj-wgsl (wgpu-uast/compile-wgsl (:admitted clj-res) (basis-for clj-res))]
    (testing "Clojure :material/velvet with helper :invoke + bounded :fold hits exact pinned digests"
      (is (= :ok (:status clj-res)))
      (is (= :ok (:status clj-wgsl)))
      (is (= (:sk-digest pinned-velvet) (get-in clj-wgsl [:specialization-key :digest])))
      (is (= (:content-hash pinned-velvet) (:content-hash clj-wgsl))))

    (when (py-parser/available?)
      (testing "Python :material/velvet with def helper + bounded fold matches Clojure byte-for-byte"
        (let [py-src (str "def lobe(weight, order, cosine):\n"
                          "    return weight * pow(cosine, f32(order))\n\n"
                          "def velvet(cos_theta, normal, view, roughness, sheen):\n"
                          "    s = fold(velvet_lobes, lobe_count, 0.0, lambda acc, elem, idx: acc + lobe(elem, idx, cos_theta))\n"
                          "    d = clamp(dot(normalize(normal), normalize(view)), zero, one)\n"
                          "    return s * (d * (roughness * sheen))\n")
              py-ast (py->yin-ast py-src)
              py-res (y2u/admit-yin-ast py-ast (assoc velvet-base-spec :frontend py-frontend))
              py-wgsl (wgpu-uast/compile-wgsl (:admitted py-res) (basis-for py-res))]
          (is (= :ok (:status py-res)))
          (is (= :ok (:status py-wgsl)))
          (is (not= (:source-ast-address clj-res) (:source-ast-address py-res)))
          (is (= (get-in clj-res [:admitted :graph]) (get-in py-res [:admitted :graph])))
          (is (= (get-in clj-wgsl [:specialization-key :digest])
                 (get-in py-wgsl [:specialization-key :digest])))
          (is (= (:wgsl clj-wgsl) (:wgsl py-wgsl)))
          (is (= (:content-hash clj-wgsl) (:content-hash py-wgsl))))))))


(deftest gate-1-polyglot-vec-component-read-sample-smoothstep-test
  (let [clj-ast (yclj/compile
                  '(let [u (.x uv)
                         v (nth uv 1)
                         s (smoothstep 0.0 1.0 u)
                         w (read lut idx)
                         texel (sample albedo (vec2 u v) 0.0)
                         r (select w (.r texel) (> gain 0.5))]
                     (vec3 r (* s gain) (+ v (- 1.0 s)))))
        clj-res (y2u/admit-yin-ast clj-ast (assoc vec-surface-base-spec :frontend clj-frontend))
        clj-wgsl (wgpu-uast/compile-wgsl (:admitted clj-res) (basis-for clj-res))]
    (is (= :ok (:status clj-res)))
    (is (= :ok (:status clj-wgsl)))
    (when (py-parser/available?)
      (let [py-src (str "def surface(uv, gain):\n"
                        "    u = uv.x\n"
                        "    v = uv[1]\n"
                        "    s = smoothstep(0.0, 1.0, u)\n"
                        "    w = lut[idx]\n"
                        "    texel = sample(albedo, vec2(u, v), 0.0)\n"
                        "    r = select(w, texel.r, gain > 0.5)\n"
                        "    return vec3(r, s * gain, v + (1.0 - s))\n")
            py-ast (py->yin-ast py-src)
            py-res (y2u/admit-yin-ast py-ast (assoc vec-surface-base-spec :frontend py-frontend))
            py-wgsl (wgpu-uast/compile-wgsl (:admitted py-res) (basis-for py-res))]
        (is (= :ok (:status py-res)))
        (is (= :ok (:status py-wgsl)))
        (is (not= (:source-ast-address clj-res) (:source-ast-address py-res)))
        (is (= (get-in clj-res [:admitted :graph]) (get-in py-res [:admitted :graph])))
        (is (= (get-in clj-wgsl [:specialization-key :digest])
               (get-in py-wgsl [:specialization-key :digest])))
        (is (= (:wgsl clj-wgsl) (:wgsl py-wgsl)))
        (is (= (:content-hash clj-wgsl) (:content-hash py-wgsl)))))))


;; =============================================================================
;; Gate 2: Static Refusals with Exact Node-Path Diagnostics
;; =============================================================================

(def ^:private simple-f32-spec
  {:id :test/simple
   :stage :fragment
   :frontend clj-frontend
   :inputs [{:name :sim/heat :type :f32 :range [0 1] :uniform false}]
   :outputs [{:name :out/val :type :f32}]})


(deftest gate-2-static-refusal-closures-test
  (testing "Clojure escaping lambda at root and in nested let"
    (let [root-lam (yclj/compile '(fn [x] (+ x 1.0)))]
      (assert-refused-at-node!
        root-lam
        (y2u/admit-yin-ast root-lam simple-f32-spec)
        :unsupported-closure
        #(= :lambda (:type %))
        false))
    (let [nested-lam (yclj/compile '(let [f (fn [x] (+ x heat))] (f 1.0)))]
      (assert-refused-at-node!
        nested-lam
        (y2u/admit-yin-ast nested-lam simple-f32-spec)
        :unsupported-closure
        #(= :lambda (:type %)))))
  (when (py-parser/available?)
    (testing "Python lambda and nested closure"
      (let [py-spec (assoc simple-f32-spec :frontend py-frontend)
            lam-ast (py->yin-ast "def shader(heat):\n    g = lambda y: heat + y\n    return g(1.0)\n")
            inner-ast (py->yin-ast "def shader(heat):\n    def inner(y):\n        return heat + y\n    return inner(1.0)\n")]
        (assert-refused-at-node!
          lam-ast
          (y2u/admit-yin-ast lam-ast py-spec)
          :unsupported-closure
          #(= 'py/make-function (get-in % [:operator :name])))
        (assert-refused-at-node!
          inner-ast
          (y2u/admit-yin-ast inner-ast py-spec)
          :unsupported-closure
          #(= 'py/make-function (get-in % [:operator :name])))))))


(deftest gate-2-static-refusal-recursion-test
  (testing "Clojure direct and mutual recursion"
    (let [direct-ast (yclj/compile '(defn rec
                                      [heat]
                                      (if (< heat 0.1) heat (rec (- heat 0.1)))))
          mutual-ast (yclj/compile '(do
                                      (defn ping
                                        [x]
                                        (pong x))
                                      (defn pong
                                        [x]
                                        (ping x))
                                      (ping heat)))]
      (assert-refused-at-node!
        direct-ast
        (y2u/admit-yin-ast direct-ast simple-f32-spec)
        :unsupported-recursion
        #(= 'rec (get-in % [:operator :name])))
      (assert-refused-at-node!
        mutual-ast
        (y2u/admit-yin-ast mutual-ast simple-f32-spec)
        :unsupported-recursion
        #(contains? #{'ping 'pong} (get-in % [:operator :name])))))
  (when (py-parser/available?)
    (testing "Python direct and mutual recursion"
      (let [py-spec (assoc simple-f32-spec :frontend py-frontend)
            direct-ast (py->yin-ast "def rec(heat):\n    if heat < 0.1:\n        return heat\n    return rec(heat - 0.1)\n")
            mutual-ast (py->yin-ast "def ping(x):\n    return pong(x)\ndef pong(x):\n    return ping(x)\n")]
        (assert-refused-at-node!
          direct-ast
          (y2u/admit-yin-ast direct-ast py-spec)
          :unsupported-recursion
          #(= 'py/call (get-in % [:operator :name])))
        (assert-refused-at-node!
          mutual-ast
          (y2u/admit-yin-ast mutual-ast py-spec)
          :unsupported-recursion
          #(= 'py/call (get-in % [:operator :name])))))))


(deftest gate-2-static-refusal-unbounded-loops-test
  (testing "Clojure loop/recur"
    (let [loop-ast (yclj/compile '(loop [x heat] (if (< x 1.0) (recur (+ x 0.1)) x)))]
      (assert-refused-at-node!
        loop-ast
        (y2u/admit-yin-ast loop-ast simple-f32-spec)
        :unsupported-unbounded-loop
        #(and (= :application (:type %)) (= :lambda (get-in % [:operator :type]))))))
  (when (py-parser/available?)
    (testing "Python while and for loops"
      (let [py-spec (assoc simple-f32-spec :frontend py-frontend)
            while-ast (py->yin-ast "def shader(heat):\n    while True:\n        heat = heat + 0.1\n    return heat\n")
            for-ast (py->yin-ast "def shader(heat):\n    s = 0.0\n    for i in heat:\n        s = s + i\n    return s\n")]
        (assert-refused-at-node!
          while-ast
          (y2u/admit-yin-ast while-ast py-spec)
          :unsupported-unbounded-loop
          #(and (= :application (:type %)) (= :lambda (get-in % [:operator :type]))))
        (assert-refused-at-node!
          for-ast
          (y2u/admit-yin-ast for-ast py-spec)
          :unsupported-unbounded-loop
          #(and (= :application (:type %)) (= :lambda (get-in % [:operator :type]))))))))


(deftest gate-2-static-refusal-effects-and-mutation-test
  (testing "Clojure print, set!, dao.stream/put!, yin/def mutation, unknown host op"
    (let [print-ast (yclj/compile '(do (print heat) heat))
          set-ast (yclj/compile '(do (set! heat 1.0) heat))
          put-ast (yclj/compile '(do (dao.stream/put! heat 1.0) heat))
          def-ast (yclj/compile '(yin/def leaked 1.0))
          host-ast (yclj/compile '(host/side-effect! heat))]
      (assert-refused-at-node!
        print-ast (y2u/admit-yin-ast print-ast simple-f32-spec)
        :unsupported-effect #(= 'print (get-in % [:operator :name])))
      (assert-refused-at-node!
        set-ast (y2u/admit-yin-ast set-ast simple-f32-spec)
        :unsupported-effect #(= 'set! (get-in % [:operator :name])))
      (assert-refused-at-node!
        put-ast (y2u/admit-yin-ast put-ast simple-f32-spec)
        :unsupported-effect #(= 'dao.stream/put! (get-in % [:operator :name])))
      (assert-refused-at-node!
        def-ast (y2u/admit-yin-ast def-ast simple-f32-spec)
        :unsupported-effect #(= 'yin/def (get-in % [:operator :name])) false)
      (assert-refused-at-node!
        host-ast (y2u/admit-yin-ast host-ast simple-f32-spec)
        :unsupported-effect #(= 'host/side-effect! (get-in % [:operator :name])) false)))
  (when (py-parser/available?)
    (testing "Python print, try/raise, and global mutation inside function"
      (let [py-spec (assoc simple-f32-spec :frontend py-frontend)
            print-ast (py->yin-ast "def shader(heat):\n    print(heat)\n    return heat\n")
            try-ast (py->yin-ast "def shader(heat):\n    try:\n        return heat\n    except:\n        return 0.0\n")]
        (assert-refused-at-node!
          print-ast (y2u/admit-yin-ast print-ast py-spec)
          :unsupported-effect #(= 'py/call (get-in % [:operator :name])))
        (assert-refused-at-node!
          try-ast (y2u/admit-yin-ast try-ast py-spec)
          :unsupported-effect #(= 'py/try (get-in % [:operator :name])))))))


(deftest gate-2-static-refusal-heap-allocation-test
  (testing "Clojure literal & dynamic maps, vectors, sets"
    (let [lit-map (yclj/compile '{:a 1})
          dyn-map (yclj/compile '{:a heat})
          lit-vec (yclj/compile '[1 2 3 4 5])
          dyn-vec (yclj/compile '[1.0 heat 3.0])
          lit-set (yclj/compile '#{1 2})]
      (assert-refused-at-node!
        lit-map (y2u/admit-yin-ast lit-map simple-f32-spec)
        :unsupported-allocation #(= :literal (:type %)) false)
      (assert-refused-at-node!
        dyn-map (y2u/admit-yin-ast dyn-map simple-f32-spec)
        :unsupported-allocation #(= 'assoc (get-in % [:operator :name])) false)
      (assert-refused-at-node!
        lit-vec (y2u/admit-yin-ast lit-vec simple-f32-spec)
        :unsupported-allocation #(= :literal (:type %)) false)
      (assert-refused-at-node!
        dyn-vec (y2u/admit-yin-ast dyn-vec simple-f32-spec)
        :unsupported-allocation #(= 'conj (get-in % [:operator :name])) false)
      (assert-refused-at-node!
        lit-set (y2u/admit-yin-ast lit-set simple-f32-spec)
        :unsupported-allocation #(= :literal (:type %)) false)))
  (when (py-parser/available?)
    (testing "Python list, dict, and set allocations"
      (let [py-spec (assoc simple-f32-spec :frontend py-frontend)
            list-ast (py->yin-ast "def shader(heat):\n    a = [1.0, heat, 3.0]\n    return a\n")
            dict-ast (py->yin-ast "def shader(heat):\n    d = {'k': heat}\n    return d\n")]
        (assert-refused-at-node!
          list-ast (y2u/admit-yin-ast list-ast py-spec)
          :unsupported-allocation #(= 'py/list (get-in % [:operator :name])))
        (assert-refused-at-node!
          dict-ast (y2u/admit-yin-ast dict-ast py-spec)
          :unsupported-allocation #(= 'py/dict-from (get-in % [:operator :name])))))))


(deftest gate-2-static-refusal-oversized-ast-and-spec-hardening-test
  (testing "Deeply nested Yin AST is refused BEFORE hashing or lowering"
    (let [deep-ast (reduce (fn [acc _]
                             {:type :application
                              :operator {:type :variable :name 'abs}
                              :operands [acc]})
                           {:type :variable :name 'heat}
                           (range 160))
          np (assert-refused-with-path! (y2u/admit-yin-ast deep-ast simple-f32-spec)
                                        :depth-exceeded [:root])]
      (is (> (count np) 10))))

  (testing "Exponential let-DAG expansion is halted by local UAST node budget"
    (let [dag-form (list 'let
                         (vec (mapcat (fn [i]
                                        (let [cur (symbol (str "x" i))
                                              prev (if (zero? i) 'heat (symbol (str "x" (dec i))))]
                                          [cur (list '+ prev prev)]))
                                      (range 15)))
                         'x14)
          dag-ast (yclj/compile dag-form)
          np (assert-refused-with-path!
               (y2u/admit-yin-ast dag-ast simple-f32-spec)
               :node-limit-exceeded [:root])]
      (is (> (count np) 1))))

  (testing "Spec validation rejects sorted maps, nonfinite numbers, raw WGSL / unknown keys"
    (assert-refused-with-path!
      (y2u/admit-yin-ast (yclj/compile 'heat) (sorted-map :id :test/s))
      :invalid-spec [:spec])
    (assert-refused-with-path!
      (y2u/admit-yin-ast (yclj/compile 'heat)
                         (assoc simple-f32-spec :param-map (sorted-map "heat" :sim/heat)))
      :sorted-collection [:spec :param-map])
    (assert-refused-with-path!
      (y2u/admit-yin-ast (yclj/compile 'heat)
                         (assoc simple-f32-spec :constants [{:name :c/bad :type :f32 :value ##NaN}]))
      :nonfinite-number [:spec :constants 0 :value])
    (assert-refused-with-path!
      (y2u/admit-yin-ast (yclj/compile 'heat)
                         (assoc simple-f32-spec :wgsl "@fragment fn main() -> @location(0) f32 { return 0.0; }"))
      :invalid-spec [:spec])
    (testing "Caller :policy may tighten bounds but never raise above local ceilings"
      (let [res (y2u/admit-yin-ast (yclj/compile 'heat)
                                   (assoc simple-f32-spec
                                          :policy {:max-nodes 999999 :max-depth 9999}))]
        (is (= :ok (:status res)))
        (is (= (:max-nodes uast/policy-limits) (get-in res [:admitted :limits :max-nodes])))
        (is (= (:max-depth uast/policy-limits) (get-in res [:admitted :limits :max-depth])))))))


;; =============================================================================
;; R2 Adversarial Regression Suite (P1-1 through P2-9)
;; =============================================================================

(def ^:private simple-i32-spec
  {:id :test/simple-i32
   :stage :fragment
   :frontend py-frontend
   :inputs [{:name :sim/n :type :i32 :range [-100 100] :uniform false}]
   :outputs [{:name :out/val :type :i32}]})


(deftest r2-p1-1-builtin-shadowing-and-recursion-test
  (testing "P1-1: Clojure (defn abs [heat] (abs heat)) refuses as :unsupported-recursion at exact call site"
    (let [ast (yclj/compile '(defn abs
                               [heat]
                               (abs heat)))]
      (assert-refused-at-node!
        ast
        (y2u/admit-yin-ast ast simple-f32-spec)
        :unsupported-recursion
        #(= 'abs (get-in % [:operator :name])))))

  (testing "P1-1: Clojure (let [abs heat] (abs heat)) refuses as :unsupported-closure at exact call site"
    (let [ast (yclj/compile '(let [abs heat] (abs heat)))]
      (assert-refused-at-node!
        ast
        (y2u/admit-yin-ast ast simple-f32-spec)
        :unsupported-closure
        #(= 'abs (get-in % [:operator :name])))))

  (when (py-parser/available?)
    (testing "P1-1: Python def abs(heat): return abs(heat) refuses as :unsupported-recursion at exact call site"
      (let [py-spec (assoc simple-f32-spec :frontend py-frontend)
            ast (py->yin-ast "def abs(heat):\n    return abs(heat)\n")]
        (assert-refused-at-node!
          ast
          (y2u/admit-yin-ast ast py-spec)
          :unsupported-recursion
          #(= 'py/call (get-in % [:operator :name])))))))


(deftest r2-p1-2-python-module-level-assignments-test
  (when (py-parser/available?)
    (let [py-spec (assoc simple-f32-spec :frontend py-frontend)]
      (testing "P1-2: effectful module initializer before def is statically refused at exact print node"
        (let [ast (py->yin-ast "x = print(1)\ndef f(heat):\n    return heat\n")]
          (assert-refused-at-node!
            ast
            (y2u/admit-yin-ast ast py-spec)
            :unsupported-effect
            #(= 'py/call (get-in % [:operator :name])))))

      (testing "P1-2: pure module binding shadows external input inside 0-arg def"
        (let [ast (py->yin-ast "heat = 0.25\ndef f():\n    return heat\n")
              res (y2u/admit-yin-ast ast py-spec)]
          (is (= :ok (:status res)))
          (is (= {:outputs {:out/val 0.25}}
                 (uast/evaluate (:admitted res) {:params {:sim/heat 0.4}})))))

      (testing "R2 P1-2: reassignment of an already-bound module global is refused as :unsupported-effect"
        (let [ast (py->yin-ast (str "heat = 0.25\n"
                                    "def g():\n"
                                    "    return heat\n"
                                    "x = g()\n"
                                    "heat = 0.75\n"
                                    "def f():\n"
                                    "    return x\n"))]
          (assert-refused-at-node!
            ast
            (y2u/admit-yin-ast ast py-spec)
            :unsupported-effect
            #(= 'py/global-set (get-in % [:operator :name])))))

      (testing "R2 P1-2: module initializers evaluate sequentially so initializer calls observe bindings at their declaration position"
        (let [ast (py->yin-ast (str "heat = 0.25\n"
                                    "def g():\n"
                                    "    return heat\n"
                                    "x = g()\n"
                                    "def f():\n"
                                    "    return x\n"))
              res (y2u/admit-yin-ast ast py-spec)]
          (is (= :ok (:status res)))
          ;; x = g() runs at its declaration position, so g observes heat = 0.25
          ;; (NOT the external input 0.4): Python returns 0.25 here.
          (is (= {:outputs {:out/val 0.25}}
                 (uast/evaluate (:admitted res) {:params {:sim/heat 0.4}})))))

      (testing "R3 P1-2 repro (a): helper reading a module-global BEFORE its module-level binding is declared refuses at the exact read node"
        ;; Codex R3: `def g(): return heat; x = g(); heat = 0.75` previously
        ;; admitted and evaluated x to the FUTURE heat = 0.75. Helpers now lower
        ;; strictly against their declaration-time env, so g's heat read has no
        ;; module binding and cannot be frozen to an input param (helper bodies
        ;; inline with only their own params in scope) — refused cleanly instead.
        (let [ast (py->yin-ast (str "def g():\n"
                                    "    return heat\n"
                                    "x = g()\n"
                                    "heat = 0.75\n"
                                    "def f():\n"
                                    "    return x\n"))]
          (assert-refused-at-node!
            ast
            (y2u/admit-yin-ast ast py-spec)
            :unbound-variable
            #(and (= 'py/global-get (get-in % [:operator :name]))
                  (= "heat" (get-in % [:operands 1 :value :py/str]))))))

      (testing "R3 P1-2 repro (b): initializer transitively invoking a helper undefined at that point refuses at the exact forward call node"
        ;; Codex R3: `x = g()` executes while g's callee h is still undefined
        ;; (Python raises NameError) — refused at h's call node inside g.
        (let [ast (py->yin-ast (str "def g():\n"
                                    "    return h()\n"
                                    "x = g()\n"
                                    "def h():\n"
                                    "    return 0.75\n"
                                    "def f():\n"
                                    "    return x\n"))]
          (assert-refused-at-node!
            ast
            (y2u/admit-yin-ast ast py-spec)
            :unbound-variable
            #(and (= 'py/call (get-in % [:operator :name]))
                  (= "h" (get-in % [:operands 0 :operands 1 :value :py/str]))))))

      (testing "R4 P1-2 repro (a): helper reading a declared constant that a LATER module assignment shadows refuses at the exact read node"
        ;; Codex R4: with declared constant :material/k = 0.25, `def g(): return k`
        ;; froze the constant read; the later `k = 0.75` would leave it stale
        ;; (Python requires 0.75). Refused instead of admitting a stale capture.
        (let [k-spec (-> simple-f32-spec
                         (assoc :frontend py-frontend)
                         (assoc :constants [{:name :material/k :type :f32 :value 0.25}]
                                :param-map {'k :material/k}))
              ast (py->yin-ast (str "def g():\n"
                                    "    return k\n"
                                    "k = 0.75\n"
                                    "x = g()\n"
                                    "def f():\n"
                                    "    return x\n"))]
          (assert-refused-at-node!
            ast
            (y2u/admit-yin-ast ast k-spec)
            :unbound-variable
            #(and (= 'py/global-get (get-in % [:operator :name]))
                  (= "k" (get-in % [:operands 1 :value :py/str]))))))

      (testing "R4 P1-2: reassignment of an earlier module binding still refuses (k = 0.25; def g(): return k; k = 0.75)"
        (let [ast (py->yin-ast (str "k = 0.25\n"
                                    "def g():\n"
                                    "    return k\n"
                                    "k = 0.75\n"
                                    "x = g()\n"
                                    "def f():\n"
                                    "    return x\n"))]
          (assert-refused-at-node!
            ast
            (y2u/admit-yin-ast ast py-spec)
            :unsupported-effect
            #(and (= 'py/global-set (get-in % [:operator :name]))
                  (= "k" (get-in % [:operands 1 :value :py/str]))))))

      (testing "R4 P1-2 control: module binding declared BEFORE the helper freezes the fresh value (k = 0.75 => 0.75)"
        (let [k-spec (-> simple-f32-spec
                         (assoc :frontend py-frontend)
                         (assoc :constants [{:name :material/k :type :f32 :value 0.25}]
                                :param-map {'k :material/k}))
              ast (py->yin-ast (str "k = 0.75\n"
                                    "def g():\n"
                                    "    return k\n"
                                    "x = g()\n"
                                    "def f():\n"
                                    "    return x\n"))
              res (y2u/admit-yin-ast ast k-spec)]
          (is (= :ok (:status res)))
          ;; g's declaration comes AFTER the module binding, so its frozen body
          ;; observes k = 0.75 (not the declared constant's 0.25): Python value.
          (is (= {:outputs {:out/val 0.75}}
                 (uast/evaluate (:admitted res) {:params {:sim/heat 0.4}})))))

      (testing "R4 P1-2 repro (b): standalone module expression invoking a forward helper refuses at the exact forward call node"
        ;; Codex R4: `g()` executes as a module expression statement while g's
        ;; callee h is still undefined (Python raises NameError).
        (let [ast (py->yin-ast (str "def g():\n"
                                    "    return h()\n"
                                    "g()\n"
                                    "def h():\n"
                                    "    return 0.75\n"
                                    "0.5\n"))]
          (assert-refused-at-node!
            ast
            (y2u/admit-yin-ast ast py-spec)
            :unbound-variable
            #(and (= 'py/call (get-in % [:operator :name]))
                  (= "h" (get-in % [:operands 0 :operands 1 :value :py/str]))))))

      (testing "R4 P1-2: nested standalone expression (1.0 + g()) invoking a forward helper refuses at the exact forward call node"
        (let [ast (py->yin-ast (str "def g():\n"
                                    "    return h()\n"
                                    "1.0 + g()\n"
                                    "def h():\n"
                                    "    return 0.75\n"
                                    "0.5\n"))]
          (assert-refused-at-node!
            ast
            (y2u/admit-yin-ast ast py-spec)
            :unbound-variable
            #(and (= 'py/call (get-in % [:operator :name]))
                  (= "h" (get-in % [:operands 0 :operands 1 :value :py/str])))))))))


(deftest r2-p1-3-canonical-python-wrapper-validation-test
  (testing "P1-3: forged (py/global-get (print heat) \"heat\") refuses print at [:root :operands 0]"
    (let [ast (yclj/compile '(py/global-get (print heat) "heat"))
          np (assert-refused-at-node!
               ast
               (y2u/admit-yin-ast ast simple-f32-spec)
               :unsupported-effect
               #(= 'print (get-in % [:operator :name])))]
      (is (= [:root :operands 0] np))))

  (testing "P1-3: forged (py/local-get heat (print heat)) refuses print at [:root :operands 1]"
    (let [ast (yclj/compile '(py/local-get heat (print heat)))
          np (assert-refused-at-node!
               ast
               (y2u/admit-yin-ast ast simple-f32-spec)
               :unsupported-effect
               #(= 'print (get-in % [:operator :name])))]
      (is (= [:root :operands 1] np)))

    (testing "R2 P1-3: noncanonical (py/run-main body-fn (print heat)) validates ALL operands and refuses print at arg 1's exact node-path"
      (let [ast (yclj/compile '(py/run-main (fn [%globals %globals-fn] heat) (print heat)))
            np (assert-refused-at-node!
                 ast
                 (y2u/admit-yin-ast ast simple-f32-spec)
                 :unsupported-effect
                 #(= 'print (get-in % [:operator :name])))]
        (is (= [:root :operands 1] np))))

    (testing "R2 P1-3: noncanonical (clj.py/run-main body-fn (print heat)) validates ALL operands and refuses print at arg 1's exact node-path"
      (let [ast (yclj/compile '(clj.py/run-main (fn [%globals %globals-fn] heat) (print heat)))
            np (assert-refused-at-node!
                 ast
                 (y2u/admit-yin-ast ast simple-f32-spec)
                 :unsupported-effect
                 #(= 'print (get-in % [:operator :name])))]
        (is (= [:root :operands 1] np))))

    (testing "R3 P1-3: forged (assoc {} :value (println)) ambient projection refuses :unsupported-effect at the projection's exact node-path"
      (let [ast (yclj/compile '(clj.py/run-main
                                 (fn [%globals %globals-fn] heat)
                                 (fn [%ambient-name]
                                   (if (= %ambient-name "heat")
                                     (assoc {} :value (println))
                                     {}))))
            np (assert-refused-at-node!
                 ast
                 (y2u/admit-yin-ast ast simple-f32-spec)
                 :unsupported-effect
                 #(= 'println (get-in % [:operator :name])))]
        (is (= [:root :operands 1 :body :consequent :operands 2] np))))

    (testing "R3 P1-3: forged (assoc {} :value (rand)) ambient projection refuses :unsupported-effect at the projection's exact node-path"
      (let [ast (yclj/compile '(clj.py/run-main
                                 (fn [%globals %globals-fn] heat)
                                 (fn [%ambient-name]
                                   (if (= %ambient-name "heat")
                                     (assoc {} :value (rand))
                                     {}))))
            np (assert-refused-at-node!
                 ast
                 (y2u/admit-yin-ast ast simple-f32-spec)
                 :unsupported-effect
                 #(= 'rand (get-in % [:operator :name])))]
        (is (= [:root :operands 1 :body :consequent :operands 2] np))))

    (testing "R3/R4 P1-3: canonical ambient resolver with an exact contract projection still admits (recognizer not over-tightened)"
      (let [ast (yclj/compile '(clj.py/run-main
                                 (fn [%globals %globals-fn] heat)
                                 (fn [%ambient-name]
                                   (if (= %ambient-name "identity")
                                     (assoc {} :value (clojure.core/identity))
                                     {}))))
            res (y2u/admit-yin-ast ast simple-f32-spec)]
        (is (= :ok (:status res)))
        (is (= {:outputs {:out/val 0.4}}
               (uast/evaluate (:admitted res) {:params {:sim/heat 0.4}})))))

    (testing "R4 P1-3: forged (assoc {} :value (clojure.core/println)) projection refuses :unsupported-effect at the exact node-path"
      (let [ast (yclj/compile '(clj.py/run-main
                                 (fn [%globals %globals-fn] heat)
                                 (fn [%ambient-name]
                                   (if (= %ambient-name "identity")
                                     (assoc {} :value (clojure.core/println))
                                     {}))))
            np (assert-refused-at-node!
                 ast
                 (y2u/admit-yin-ast ast simple-f32-spec)
                 :unsupported-effect
                 #(= 'clojure.core/println (get-in % [:operator :name])))]
        (is (= [:root :operands 1 :body :consequent :operands 2] np))))

    (testing "R4 P1-3: forged (assoc {} :value (clojure.core/rand)) projection refuses :unsupported-effect at the exact node-path"
      (let [ast (yclj/compile '(clj.py/run-main
                                 (fn [%globals %globals-fn] heat)
                                 (fn [%ambient-name]
                                   (if (= %ambient-name "identity")
                                     (assoc {} :value (clojure.core/rand))
                                     {}))))
            np (assert-refused-at-node!
                 ast
                 (y2u/admit-yin-ast ast simple-f32-spec)
                 :unsupported-effect
                 #(= 'clojure.core/rand (get-in % [:operator :name])))]
        (is (= [:root :operands 1 :body :consequent :operands 2] np))))

    (testing "R4 P1-3: mismatched alias/target projection (alias \"inc\" targeting (clojure.core/dec)) refuses"
      (let [ast (yclj/compile '(clj.py/run-main
                                 (fn [%globals %globals-fn] heat)
                                 (fn [%ambient-name]
                                   (if (= %ambient-name "inc")
                                     (assoc {} :value (clojure.core/dec))
                                     {}))))
            np (assert-refused-at-node!
                 ast
                 (y2u/admit-yin-ast ast simple-f32-spec)
                 :unsupported-effect
                 #(= 'clojure.core/dec (get-in % [:operator :name])))]
        (is (= [:root :operands 1 :body :consequent :operands 2] np))))

    (testing "R5 P1-1: malformed non-vector :operands on a canonical-looking projection refuse :malformed-ast at the exact node-path"
      ;; Codex R5: `app-operands` coerced nil/{}/list to [], so a forged
      ;; projection with non-vector :operands passed as a 0-arg cell accessor
      ;; and silently discarded embedded effects. Only an explicit empty
      ;; vector is canonical now.
      (let [base (yclj/compile '(clj.py/run-main
                                  (fn [%globals %globals-fn] heat)
                                  (fn [%ambient-name]
                                    (if (= %ambient-name "inc")
                                      (assoc {} :value (clojure.core/inc))
                                      {}))))
            forge (fn [ops]
                    (assoc-in base [:operands 1 :body :consequent :operands 2 :operands] ops))]
        (doseq [[label ops] [["nil" nil]
                             ["empty map" {}]
                             ["effectful list" (list (yclj/compile '(println)))]]]
          (let [ast (forge ops)
                np (assert-refused-at-node!
                     ast
                     (y2u/admit-yin-ast ast simple-f32-spec)
                     :malformed-ast
                     #(= 'clojure.core/inc (get-in % [:operator :name])))]
            (is (= [:root :operands 1 :body :consequent :operands 2] np)
                (str "malformed :operands (" label ") must refuse, never coerce to []"))))))

    (testing "R5 P1-1: explicit empty-vector :operands stays canonical; direct malformed applications refuse"
      (let [base (yclj/compile '(clj.py/run-main
                                  (fn [%globals %globals-fn] heat)
                                  (fn [%ambient-name]
                                    (if (= %ambient-name "inc")
                                      (assoc {} :value (clojure.core/inc))
                                      {}))))
            ok-res (y2u/admit-yin-ast
                     (assoc-in base [:operands 1 :body :consequent :operands 2 :operands] [])
                     simple-f32-spec)
            direct (assoc (yclj/compile '(print heat))
                          :operands (list (yclj/compile '(println))))
            np (assert-refused-at-node!
                 direct
                 (y2u/admit-yin-ast direct simple-f32-spec)
                 :malformed-ast
                 #(= 'print (get-in % [:operator :name]))
                 false)]
        (is (= :ok (:status ok-res)))
        (is (= [:root] np))))))


(deftest r2-p1-4-python-division-semantics-test
  (when (py-parser/available?)
    (let [py-f32-spec (assoc simple-f32-spec :frontend py-frontend)]
      (testing "P1-4 row 1: Python true division promotes ints to :f32 (x = 1 / 2; return f32(x) => 0.5)"
        (let [ast (py->yin-ast "def f(heat):\n    x = 1 / 2\n    return f32(x)\n")
              res (y2u/admit-yin-ast ast py-f32-spec)]
          (is (= :ok (:status res)))
          (is (= {:outputs {:out/val 0.5}}
                 (uast/evaluate (:admitted res) {:params {:sim/heat 0.2}})))))

      (testing "P1-4 row 2: Python integer floor division // rounds toward -infinity"
        (doseq [[expr expected]
                [["-3 // 2" -2]
                 ["3 // 2" 1]
                 ["-3 // -2" 1]
                 ["3 // -2" -2]
                 ["-4 // 2" -2]
                 ;; R2 P1-4: extreme operands with ZERO intermediate overflow —
                 ;; the quotient adjustment never computes a - (a mod b).
                 ["-2147483647 // 3" -715827883]
                 ["2147483647 // -2" -1073741824]]]
          (let [ast (py->yin-ast (str "def f(n):\n    return " expr "\n"))
                res (y2u/admit-yin-ast ast simple-i32-spec)]
            (is (= :ok (:status res)) (str "Expected admission for " expr))
            (is (= {:outputs {:out/val expected}}
                   (uast/evaluate (:admitted res) {:params {:sim/n 0}}))
                (str "Expected " expr " == " expected))))
        (testing "R2 P1-4: floating-point floor division // is refused as :unsupported-primitive"
          ;; Python `1.0 // 0.1` is 9.0 (true decimal semantics) while binary32
          ;; `floor(a / b)` yields 10.0, so float // is not equivalent to any
          ;; restricted-shader primitive and must be statically refused.
          (doseq [src ["def f(heat):\n    return 1.0 // 0.1\n"
                       "def f(heat):\n    return -3.0 // 2.0\n"]]
            (let [ast (py->yin-ast src)
                  res (y2u/admit-yin-ast ast py-f32-spec)]
              (assert-refused-at-node!
                ast
                res
                :unsupported-primitive
                #(= 'py/floordiv (get-in % [:operator :name])))))))

      (testing "P1-4 row 3: Python true division 3 / 2 with :i32 output refuses type mismatch instead of truncating to 1"
        (let [ast (py->yin-ast "def f(n):\n    return 3 / 2\n")
              res (y2u/admit-yin-ast ast simple-i32-spec)]
          (assert-refused-with-path! res :type-mismatch [:bodies :out/val]))))))


(deftest r2-p1-5-immediate-lambda-lexical-scope-test
  (testing "P1-5: ((fn [x y] y) heat x) evaluates all args in original lexical env before binding"
    (let [ast (yclj/compile '(let [x 0.25] ((fn [x y] y) heat x)))
          res (y2u/admit-yin-ast ast simple-f32-spec)]
      (is (= :ok (:status res)))
      (is (= {:outputs {:out/val 0.25}}
             (uast/evaluate (:admitted res) {:params {:sim/heat 0.4}}))))))


(deftest r2-p1-6-unreachable-python-statements-validated-test
  (when (py-parser/available?)
    (let [py-spec (assoc simple-f32-spec :frontend py-frontend)]
      (testing "P1-6: statement after return is still statically validated and refused at print's node-path"
        (let [ast (py->yin-ast "def f(heat):\n    return heat\n    print(heat)\n")]
          (assert-refused-at-node!
            ast
            (y2u/admit-yin-ast ast py-spec)
            :unsupported-effect
            #(= 'py/call (get-in % [:operator :name])))))

      (testing "P1-6: unreachable loop after if/else returns is still statically refused"
        (let [ast (py->yin-ast "def f(heat):\n    if heat < 0.5:\n        return 0.0\n    else:\n        return 1.0\n    while True:\n        heat = heat + 0.1\n")]
          (assert-refused-at-node!
            ast
            (y2u/admit-yin-ast ast py-spec)
            :unsupported-unbounded-loop
            #(and (= :application (:type %)) (= :lambda (get-in % [:operator :type]))))))

      (testing "R2 P1-6 regression: dead local assignments still bind in an evolving dead-code env so pure unreachable statements pass"
        (let [ast (py->yin-ast "def f(heat):\n    return heat\n    x = heat\n    return x\n")
              res (y2u/admit-yin-ast ast py-spec)]
          (is (= :ok (:status res)))
          ;; The live return is `heat`; the dead `x = heat` / `return x` must NOT
          ;; be refused as :unbound-variable but must still be fully validated.
          (is (= {:outputs {:out/val 0.3}}
                 (uast/evaluate (:admitted res) {:params {:sim/heat 0.3}}))))))))


(deftest r2-p2-7-trailing-nil-preserved-and-refused-test
  (testing "P2-7: (do heat nil) refuses trailing nil literal at [:root :operator :body] instead of returning heat"
    (let [ast (yclj/compile '(do heat nil))
          np (assert-refused-at-node!
               ast
               (y2u/admit-yin-ast ast simple-f32-spec)
               :unsupported-literal
               #(and (= :literal (:type %)) (nil? (:value %))))]
      (is (= [:root :operator :body] np)))))


(deftest r2-p2-8-provenance-bounded-validation-test
  (testing "P2-8: 5,000-level nested literal in store-provenance returns structured :depth-exceeded refusal (no throw)"
    (let [clj-ast (yclj/compile clj-heat-ramp-form)
          clj-spec (assoc heat-ramp-base-spec :frontend clj-frontend)
          admit1 (y2u/admit-yin-ast clj-ast clj-spec)
          wgsl1 (wgpu-uast/compile-wgsl (:admitted admit1) (basis-for admit1))
          deep-lit (loop [i 0
                          v {:type :literal :value 1.0}]
                     (if (= i 5000)
                       v
                       (recur (inc i) {:wrap v})))
          tampered (assoc admit1 :source-ast deep-lit)
          res (y2u/store-provenance (y2u/provenance-store) tampered wgsl1)]
      (assert-refused-with-path! res :depth-exceeded [:provenance :source-ast])))

  (testing "P2-8: oversized derivation map in retrieve-source-ast returns structured :depth-exceeded refusal"
    (let [deep-deriv (loop [i 0
                            v {:k 1}]
                       (if (= i 200)
                         v
                         (recur (inc i) {:wrap v})))
          res (y2u/retrieve-source-ast (y2u/provenance-store) deep-deriv)]
      (assert-refused-with-path! res :depth-exceeded [:derivation]))))


(deftest r2-p2-9-replay-exact-stage1-and-policy-verification-test
  (testing "P2-9: replay with different :policy reports :graph-equivalent? true but :verified? false"
    (let [clj-ast (yclj/compile clj-heat-ramp-form)
          clj-spec (assoc heat-ramp-base-spec :frontend clj-frontend)
          admit1 (y2u/admit-yin-ast clj-ast clj-spec)
          wgsl1 (wgpu-uast/compile-wgsl (:admitted admit1) (basis-for admit1))
          stored (:store (y2u/store-provenance (y2u/provenance-store) admit1 wgsl1))
          replay-same (y2u/replay-from-derivation stored (:derivation wgsl1) (dissoc clj-spec :frontend))
          replay-diff-policy (y2u/replay-from-derivation
                               stored
                               (:derivation wgsl1)
                               (assoc (dissoc clj-spec :frontend) :policy {:max-nodes 250}))]
      (is (= :ok (:status replay-same)))
      (is (true? (:graph-equivalent? replay-same)))
      (is (true? (:policy-match? replay-same)))
      (is (true? (:stage1-match? replay-same)))
      (is (true? (:verified? replay-same)))
      (is (= :ok (:status replay-diff-policy)))
      (is (true? (:graph-equivalent? replay-diff-policy)))
      (is (false? (:policy-match? replay-diff-policy)))
      (is (false? (:stage1-match? replay-diff-policy)))
      (is (false? (:verified? replay-diff-policy)))
      (is (not= (:source-derivation-address admit1)
                (:source-derivation-address replay-diff-policy))))))


(deftest r5-expression-entry-single-lowering-test
  (testing "R5 P1-2: expression entry lowers ONCE — exact :max-nodes budgets admit"
    ;; Codex R5: the declaration-order pass pre-lowered every expression with a
    ;; nil expected type and entry lowering lowered it again, so `heat` needed
    ;; 2 nodes and `(+ heat 0.1)` needed 6. Each expression now lowers exactly
    ;; once (the entry expression at entry lowering with the output type).
    (let [heat-res (y2u/admit-yin-ast (yclj/compile 'heat)
                                      (assoc simple-f32-spec :policy {:max-nodes 1}))
          sum-res (y2u/admit-yin-ast (yclj/compile '(+ heat 0.1))
                                     (assoc simple-f32-spec :policy {:max-nodes 3}))]
      (is (= :ok (:status heat-res)) "heat needs exactly 1 node")
      (is (= {:outputs {:out/val 0.3}}
             (uast/evaluate (:admitted heat-res) {:params {:sim/heat 0.3}})))
      (is (= :ok (:status sum-res)) "(+ heat 0.1) needs exactly 3 nodes")))

  (testing "R5 P1-2: entry expression literals type against the declared output (:u32 2147483648)"
    ;; Codex R5: with a declared :u32 output, the expression `2147483648` was
    ;; refused as exceeding :i32 bounds because the pre-lowering pass typed it
    ;; with a nil expected type. The entry expression now lowers once WITH the
    ;; output type, matching the already-correct def-entry behavior.
    (let [u32-spec (assoc simple-f32-spec :outputs [{:name :out/val :type :u32}])
          clj-res (y2u/admit-yin-ast (yclj/compile '2147483648) u32-spec)]
      (is (= :ok (:status clj-res)) "Clojure expression entry")
      (is (= {:outputs {:out/val 2147483648}}
             (uast/evaluate (:admitted clj-res) {:params {:sim/heat 0.0}}))))
    (when (py-parser/available?)
      (let [u32-py-spec (-> simple-f32-spec
                            (assoc :outputs [{:name :out/val :type :u32}])
                            (assoc :frontend py-frontend))
            py-res (y2u/admit-yin-ast (py->yin-ast "2147483648\n") u32-py-spec)
            fn-res (y2u/admit-yin-ast (py->yin-ast "def f():\n    return 2147483648\n")
                                      u32-py-spec)]
        (is (= :ok (:status py-res)) "Python expression entry")
        (is (= {:outputs {:out/val 2147483648}}
               (uast/evaluate (:admitted py-res) {:params {:sim/heat 0.0}})))
        (is (= :ok (:status fn-res)) "Python def entry control")))))


(deftest r6-entry-expression-declaration-order-test
  ;; Codex R6: the R5 entry-expression exemption let the entry observe FUTURE
  ;; module bindings whenever declarations followed it. The entry expression now
  ;; lowers exactly ONCE at its own declaration-order position (position env +
  ;; declared output type + transitive dependency validation) and its stashed
  ;; result feeds entry assembly directly.
  (testing "R6: Clojure (do (g) (defn g [] 0.75)) refuses at the forward g call node"
    (let [ast (yclj/compile '(do (g) (defn g
                                       []
                                       0.75)))]
      (assert-refused-at-node!
        ast
        (y2u/admit-yin-ast ast simple-f32-spec)
        :unbound-variable
        #(= 'g (get-in % [:operator :name])))))

  (when (py-parser/available?)
    (let [py-spec (assoc simple-f32-spec :frontend py-frontend)]
      (testing "R6: Python g(); def g(): return 0.75 refuses at the forward g call node"
        (let [ast (py->yin-ast "g()\ndef g():\n    return 0.75\n")]
          (assert-refused-at-node!
            ast
            (y2u/admit-yin-ast ast py-spec)
            :unbound-variable
            #(and (= 'py/call (get-in % [:operator :name]))
                  (= "g" (get-in % [:operands 0 :operands 1 :value :py/str]))))))

      (testing "R6: Python def g(): return h(); g(); def h(): return 0.75 refuses at the transitive forward call node"
        (let [ast (py->yin-ast (str "def g():\n"
                                    "    return h()\n"
                                    "g()\n"
                                    "def h():\n"
                                    "    return 0.75\n"))]
          (assert-refused-at-node!
            ast
            (y2u/admit-yin-ast ast py-spec)
            :unbound-variable
            #(and (= 'py/call (get-in % [:operator :name]))
                  (= "h" (get-in % [:operands 0 :operands 1 :value :py/str]))))))

      (testing "R6: Python x; x = 0.75 refuses at the future assignment's read node"
        (let [ast (py->yin-ast "x\nx = 0.75\n")]
          (assert-refused-at-node!
            ast
            (y2u/admit-yin-ast ast py-spec)
            :unbound-variable
            #(and (= 'py/global-get (get-in % [:operator :name]))
                  (= "x" (get-in % [:operands 1 :value :py/str]))))))

      (testing "R6: Python heat; heat = 0.75 evaluates the INPUT at the entry position (0.25, not the future 0.75)"
        (let [res (y2u/admit-yin-ast (py->yin-ast "heat\nheat = 0.75\n") py-spec)]
          (is (= :ok (:status res)))
          (is (= {:outputs {:out/val 0.25}}
                 (uast/evaluate (:admitted res) {:params {:sim/heat 0.25}})))))

      (testing "R6 control: heat = 0.75; heat (binding declared BEFORE the entry) evaluates the module value"
        (let [res (y2u/admit-yin-ast (py->yin-ast "heat = 0.75\nheat\n") py-spec)]
          (is (= :ok (:status res)))
          (is (= {:outputs {:out/val 0.75}}
                 (uast/evaluate (:admitted res) {:params {:sim/heat 0.25}}))))))))


;; =============================================================================
;; Gate 3: Unitarity — Retrieval & Independent Replay After Cache Eviction
;; =============================================================================

(deftest gate-3-unitarity-retrieval-and-replay-after-cache-eviction-test
  (let [run-roundtrip!
        (fn [label yin-ast spec initial-store]
          (testing label
            ;; Step 1: Lower, admit, and compile to WGSL
            (let [admit1 (y2u/admit-yin-ast yin-ast spec)
                  wgsl1 (wgpu-uast/compile-wgsl (:admitted admit1)
                                                (basis-for admit1 {:output-transfer :srgb-unorm}))
                  stored (y2u/store-provenance initial-store admit1 wgsl1)]
              (is (= :ok (:status admit1)))
              (is (= :ok (:status wgsl1)))
              (is (= :ok (:status stored)))
              ;; Step 2: Evict ALL compiler/admitted caches — keep ONLY store + target-derivation!
              (let [persisted-store (:store stored)
                    target-deriv (:derivation wgsl1)
                    target-deriv-addr (get-in stored [:addresses :target-derivation])
                    orig-graph (get-in admit1 [:admitted :graph])
                    orig-sk (get-in wgsl1 [:specialization-key :digest])
                    orig-wgsl (:wgsl wgsl1)
                    orig-hash (:content-hash wgsl1)
                    ;; Step 3a: Retrieve original Yin Universal AST starting from target-derivation map
                    retrieved-by-rec (y2u/retrieve-source-ast persisted-store target-deriv)
                    ;; Step 3b: Retrieve original Yin Universal AST starting from target-derivation address ONLY
                    retrieved-by-addr (y2u/retrieve-source-ast persisted-store target-deriv-addr)]
                (is (= :ok (:status retrieved-by-rec)))
                (is (= :ok (:status retrieved-by-addr)))
                (is (= yin-ast (:source-ast retrieved-by-rec)))
                (is (= yin-ast (:source-ast retrieved-by-addr)))
                (is (= (:source-ast-address admit1) (:source-ast-address retrieved-by-addr)))
                (is (= (:source-derivation admit1) (:source-derivation retrieved-by-addr)))
                ;; Step 4: Independently replay from scratch starting ONLY from target-derivation address
                (let [replayed (y2u/replay-from-derivation
                                 persisted-store
                                 target-deriv-addr
                                 (dissoc spec :frontend))
                      wgsl2 (wgpu-uast/compile-wgsl
                              (:admitted replayed)
                              (basis-for replayed {:output-transfer :srgb-unorm}))]
                  (is (= :ok (:status replayed)))
                  (is (true? (:verified? replayed)))
                  (is (= :ok (:status wgsl2)))
                  (is (= orig-graph (get-in replayed [:admitted :graph])))
                  (is (= orig-sk (get-in wgsl2 [:specialization-key :digest])))
                  (is (= orig-wgsl (:wgsl wgsl2)))
                  (is (= orig-hash (:content-hash wgsl2)))
                  (is (= target-deriv (:derivation wgsl2))))))))]

    ;; Test BOTH pure immutable provenance-store AND dao.jing.mem handle
    (let [clj-ast (yclj/compile clj-heat-ramp-form)
          clj-spec (assoc heat-ramp-base-spec :frontend clj-frontend)]
      (run-roundtrip! "Clojure :hash/heat-ramp over pure provenance-store"
                      clj-ast clj-spec (y2u/provenance-store))
      (run-roundtrip! "Clojure :hash/heat-ramp over dao.jing.mem handle"
                      clj-ast clj-spec (jing-mem/create-content-mem)))

    (when (py-parser/available?)
      (let [py-ast (py->yin-ast py-heat-ramp-src)
            py-spec (assoc heat-ramp-base-spec :frontend py-frontend)]
        (run-roundtrip! "Python :hash/heat-ramp over pure provenance-store"
                        py-ast py-spec (y2u/provenance-store))
        (run-roundtrip! "Python :hash/heat-ramp over dao.jing.mem handle"
                        py-ast py-spec (jing-mem/create-content-mem))))

    (testing "Negative provenance integrity checks"
      (let [clj-ast (yclj/compile clj-heat-ramp-form)
            clj-spec (assoc heat-ramp-base-spec :frontend clj-frontend)
            admit1 (y2u/admit-yin-ast clj-ast clj-spec)
            wgsl1 (wgpu-uast/compile-wgsl (:admitted admit1) (basis-for admit1))
            empty-store (y2u/provenance-store)]
        ;; Evicted/missing parent record refuses cleanly
        (assert-refused-with-path!
          (y2u/retrieve-source-ast empty-store (:derivation wgsl1))
          :not-found)
        ;; Mismatched source-ast vs source-derivation refuses cleanly
        (assert-refused-with-path!
          (y2u/store-provenance empty-store
                                {:source-ast (yclj/compile 'heat)
                                 :source-derivation (:source-derivation admit1)})
          :provenance-mismatch)
        ;; Replay with mismatched :frontend refuses cleanly
        (let [stored (:store (y2u/store-provenance empty-store admit1 wgsl1))]
          (assert-refused-with-path!
            (y2u/replay-from-derivation stored (:derivation wgsl1)
                                        (assoc heat-ramp-base-spec :frontend py-frontend))
            :frontend-mismatch))))))


;; =============================================================================
;; Gate 4: Layer & Negative-Contract Audit (JVM)
;; =============================================================================

#?(:cljd nil
   :clj
   (deftest gate-4-layer-and-negative-contract-audit-test
     (let [src-file (io/file "src/cljc/yang/postgraphics/yin_to_uast.cljc")
           src-text (slurp src-file)
           ns-form (with-open [r (java.io.PushbackReader. (io/reader src-file))]
                     (read {:read-cond :allow :features #{:clj}} r))
           reqs (into #{}
                      (comp (filter #(and (seq? %) (= :require (first %))))
                            (mapcat rest)
                            (map #(if (vector? %) (first %) %))
                            (filter symbol?))
                      (drop 2 ns-form))]
       (testing "yin_to_uast.cljc imports only its strict Layer 0/1 allowlist"
         (is (= '#{clojure.string dao.host.float dao.host.integer dao.host.number
                   dao.jing dao.jing.cbor dao.postgraphics.uast dao.postgraphics.world}
                reqs))
         (is (empty? (filter #(str/starts-with? (str %) "dao.nao.wgpu") reqs)))
         (is (empty? (filter #(str/starts-with? (str %) "yang.wgsl") reqs)))
         (is (empty? (filter #(str/starts-with? (str %) "yang.postgraphics.wgpu") reqs)))
         (is (empty? (filter #(str/starts-with? (str %) "yang.clojure") reqs)))
         (is (empty? (filter #(str/starts-with? (str %) "yang.python") reqs))))
       (testing "yin_to_uast.cljc contains ZERO raw WGSL syntax templates"
         (is (not (str/includes? src-text "@fragment")))
         (is (not (str/includes? src-text "@vertex")))
         (is (not (str/includes? src-text "@compute")))
         (is (not (str/includes? src-text "var<storage")))
         (is (not (str/includes? src-text "var<uniform"))))
       (testing "dao.postgraphics.{uast,world,raster,profile,math} have ZERO upward yang.* imports, and no dao.postgraphics.* imports yin-to-uast/wgpu/wgsl"
         (doseq [fname ["uast.cljc" "world.cljc" "raster.cljc" "profile.cljc" "math.cljc"]]
           (let [f (io/file "src/cljc/dao/postgraphics" fname)
                 nf (with-open [r (java.io.PushbackReader. (io/reader f))]
                      (read {:read-cond :allow :features #{:clj}} r))
                 f-reqs (into #{}
                              (comp (filter #(and (seq? %) (= :require (first %))))
                                    (mapcat rest)
                                    (map #(if (vector? %) (first %) %))
                                    (filter symbol?))
                              (drop 2 nf))]
             (is (empty? (filter #(str/starts-with? (str %) "yang.") f-reqs))
                 (str "Upward yang.* dependency found in " (.getPath f)))))
         (doseq [f (file-seq (io/file "src/cljc/dao/postgraphics"))
                 :when (and (.isFile f) (str/ends-with? (.getName f) ".cljc"))]
           (let [nf (with-open [r (java.io.PushbackReader. (io/reader f))]
                      (read {:read-cond :allow :features #{:clj}} r))
                 f-reqs (into #{}
                              (comp (filter #(and (seq? %) (= :require (first %))))
                                    (mapcat rest)
                                    (map #(if (vector? %) (first %) %))
                                    (filter symbol?))
                              (drop 2 nf))]
             (is (empty? (filter #(or (str/starts-with? (str %) "yang.postgraphics.yin-to-uast")
                                      (str/starts-with? (str %) "yang.postgraphics.wgpu")
                                      (str/starts-with? (str %) "yang.wgsl"))
                                 f-reqs))
                 (str "Forbidden upward WGSL/UAST dependency found in " (.getPath f)))))))))
