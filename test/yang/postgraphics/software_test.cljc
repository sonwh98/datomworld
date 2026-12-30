(ns yang.postgraphics.software-test
  "Portable 4-runtime test suite (CLJ, CLJS, CLJD, Jolt) for `wgsl-4`:
   neutral pure shade math (`yang.postgraphics.shade`), per-pixel software
   UAST evaluation, linear-light compositing, dual CPU profiles
   (`:profile/visual` vs `:profile/exact-f32`), pre-flight `:derivative-unevaluable`
   refusal, Stage-2 software provenance (no `:wgsl-hash`), governance, and
   `software/project` backwards compatibility."
  (:require [clojure.test :refer [deftest is testing]]
            [dao.engine :as engine]
            [dao.postgraphics.uast :as uast]
            [dao.postgraphics.world :as world]
            [yang.postgraphics.shade :as shade]
            [yang.postgraphics.software :as software]
            #?@(:cljd []
                :clj [[clojure.java.io :as io]
                      [clojure.string :as str]])))


;; =============================================================================
;; Portable Helpers & Canonical UAST Fixtures (Self-Contained for 4 Runtimes)
;; =============================================================================

(defn- abs-d
  [x]
  (let [d (double x)]
    (if (neg? d) (- d) d)))


(defn- approx=
  ([a b] (approx= a b 1.0e-5))
  ([a b tol] (<= (abs-d (- (double a) (double b))) tol)))


(defn- vec-approx=
  ([xs ys] (vec-approx= xs ys 1.0e-5))
  ([xs ys tol]
   (and (= (count xs) (count ys))
        (every? true? (map #(approx= %1 %2 tol) xs ys)))))


(defn- flatten-floats
  [x]
  (if (vector? x)
    (vec (mapcat flatten-floats x))
    [(double x)]))


(def ^:private software-manifest
  (keyword "hash" (str "blake3-" (world/digest {:manifest :test-software-eval-v1}))))


;; 1. :hash/heat-ramp (matches wgsl-3 uast_test.cljc)
(def heat-ramp-def
  {:dao.postgraphics.model/definition :hash/heat-ramp
   :version 1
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
   :bodies
   {:material/radiance
    {:type :if
     :test {:type :call :op :less
            :args [{:type :param :name :sim/heat}
                   {:type :constant :name :material/ember}]}
     :then {:type :call :op :mix
            :args [{:type :constant :name :material/cold}
                   {:type :constant :name :material/ember-color}
                   {:type :call :op :div
                    :args [{:type :call :op :clamp
                            :args [{:type :param :name :sim/heat}
                                   {:type :constant :name :material/zero}
                                   {:type :constant :name :material/one}]}
                           {:type :constant :name :material/ember}]}]}
     :else {:type :call :op :mix
            :args [{:type :constant :name :material/ember-color}
                   {:type :constant :name :material/peak}
                   {:type :call :op :div
                    :args [{:type :call :op :sub
                            :args [{:type :call :op :clamp
                                    :args [{:type :param :name :sim/heat}
                                           {:type :constant :name :material/zero}
                                           {:type :constant :name :material/one}]}
                                   {:type :constant :name :material/ember}]}
                           {:type :call :op :sub
                            :args [{:type :constant :name :material/one}
                                   {:type :constant :name :material/ember}]}]}]}}}
   :fields []
   :textures []
   :functions {}})


;; 2. :material/velvet (matches wgsl-3 uast_test.cljc)
(def velvet-def
  {:dao.postgraphics.model/definition :material/velvet
   :version 1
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
   :fields [{:name :field/velvet-lobes :type :f32 :length 4}]
   :textures []
   :bodies
   {:material/brdf
    {:type :call :op :mul
     :args [{:type :fold
             :over :field/velvet-lobes
             :count {:type :constant :name :material/lobe-count}
             :init {:type :literal :value 0.0 :value-type :f32}
             :body {:type :call :op :add
                    :args [{:type :fold/acc}
                           {:type :invoke :name :material/lobe
                            :args [{:type :fold/element}
                                   {:type :fold/index}
                                   {:type :param :name :material/cos-theta}]}]}}
            {:type :call :op :mul
             :args [{:type :call :op :clamp
                     :args [{:type :call :op :dot
                             :args [{:type :call :op :normalize
                                     :args [{:type :param :name :material/normal}]}
                                    {:type :call :op :normalize
                                     :args [{:type :param :name :material/view}]}]}
                            {:type :constant :name :material/zero}
                            {:type :constant :name :material/one}]}
                    {:type :call :op :mul
                     :args [{:type :param :name :material/roughness}
                            {:type :param :name :material/sheen}]}]}]}}
   :functions
   {:material/lobe
    {:params [:material/weight :material/order :material/cosine]
     :body {:type :call :op :mul
            :args [{:type :param :name :material/weight}
                   {:type :call :op :pow
                    :args [{:type :param :name :material/cosine}
                           {:type :call :op :f32
                            :args [{:type :param :name :material/order}]}]}]}}}})


;; 3. 2D gradient fill (matches wgsl-3 uast_test.cljc)
(def gradient-fill-def
  {:dao.postgraphics.model/definition :paint/gradient-fill
   :version 1
   :stage :fragment
   :inputs [{:name :paint/uv
             :type [:vec :f32 2]
             :uniform false
             :units :uv
             :domain :geometry}
            {:name :paint/start-color
             :type [:vec :f32 4]
             :uniform true
             :units :color
             :domain :linear-srgb}
            {:name :paint/end-color
             :type [:vec :f32 4]
             :uniform true
             :units :color
             :domain :linear-srgb}]
   :outputs [{:name :paint/color
              :type [:vec :f32 4]
              :units :color
              :domain :linear-srgb}]
   :constants [{:name :paint/zero :type :f32 :value 0.0}
               {:name :paint/one :type :f32 :value 1.0}]
   :fields []
   :textures []
   :bodies
   {:paint/color
    {:type :call :op :mix
     :args [{:type :param :name :paint/start-color}
            {:type :param :name :paint/end-color}
            {:type :call :op :clamp
             :args [{:type :component :of {:type :param :name :paint/uv} :index 0}
                    {:type :constant :name :paint/zero}
                    {:type :constant :name :paint/one}]}]}}
   :functions {}})


;; 4. Visual :hash/advect compute shader (matches wgsl-3 uast_test.cljc)
(def visual-advect-def
  {:dao.postgraphics.model/definition :hash/advect
   :version 1
   :stage :compute
   :inputs [{:name :sim/pv
             :type [:vec :f32 2]
             :uniform false
             :units :state
             :domain :physics}
            {:name :sim/wind-sample
             :type :f32
             :uniform false
             :units :accel
             :domain :physics}
            {:name :sim/dt
             :type :f32
             :range [0 1]
             :uniform true
             :units :seconds
             :domain :time}
            {:name :sim/drag
             :type :f32
             :range [0 1]
             :uniform true
             :units :scalar
             :domain :physics}]
   :outputs [{:name :sim/next
              :type [:vec :f32 2]
              :units :state
              :domain :physics}]
   :constants [{:name :sim/one :type :f32 :value 1.0}]
   :fields []
   :textures []
   :bodies
   {:sim/next
    {:type :combine
     :of [{:type :call :op :add
           :args [{:type :component :of {:type :param :name :sim/pv} :index 0}
                  {:type :call :op :mul
                   :args [{:type :call :op :add
                           :args [{:type :call :op :mul
                                   :args [{:type :component :of {:type :param :name :sim/pv} :index 1}
                                          {:type :call :op :sub
                                           :args [{:type :constant :name :sim/one}
                                                  {:type :call :op :mul
                                                   :args [{:type :param :name :sim/drag}
                                                          {:type :param :name :sim/dt}]}]}]}
                                  {:type :call :op :mul
                                   :args [{:type :param :name :sim/wind-sample}
                                          {:type :param :name :sim/dt}]}]}
                          {:type :param :name :sim/dt}]}]}
          {:type :call :op :add
           :args [{:type :call :op :mul
                   :args [{:type :component :of {:type :param :name :sim/pv} :index 1}
                          {:type :call :op :sub
                           :args [{:type :constant :name :sim/one}
                                  {:type :call :op :mul
                                   :args [{:type :param :name :sim/drag}
                                          {:type :param :name :sim/dt}]}]}]}
                  {:type :call :op :mul
                   :args [{:type :param :name :sim/wind-sample}
                          {:type :param :name :sim/dt}]}]}]}}
   :functions {}})


;; 5. Explicit-LOD textured shader
(def textured-explicit-lod-def
  {:dao.postgraphics.model/definition :paint/textured-explicit-lod
   :version 1
   :stage :fragment
   :inputs [{:name :paint/uv
             :type [:vec :f32 2]
             :uniform false
             :units :uv
             :domain :geometry}
            {:name :paint/lod
             :type :f32
             :range [0 8]
             :uniform true
             :units :lod
             :domain :sampling}
            {:name :paint/tint
             :type [:vec :f32 4]
             :uniform true
             :units :color
             :domain :linear-srgb}]
   :outputs [{:name :paint/color
              :type [:vec :f32 4]
              :units :color
              :domain :linear-srgb}]
   :constants []
   :fields []
   :textures [{:name :tex/albedo
               :kind :texture-2d
               :format :rgba8unorm
               :components [:vec :f32 4]}]
   :bodies
   {:paint/color
    {:type :call :op :mul
     :args [{:type :sample
             :texture :tex/albedo
             :at {:type :param :name :paint/uv}
             :lod {:type :param :name :paint/lod}}
            {:type :param :name :paint/tint}]}}
   :functions {}})


;; 6. Derivative-bearing & implicit-LOD shader definitions
(defn- derivative-op-def
  [op]
  {:dao.postgraphics.model/definition (keyword "shader" (str "deriv-" (name op)))
   :version 1
   :stage :fragment
   :inputs [{:name :shader/u
             :type :f32
             :uniform false
             :units :scalar
             :domain :geometry}]
   :outputs [{:name :shader/color
              :type [:vec :f32 4]
              :units :color
              :domain :linear-srgb}]
   :constants []
   :fields []
   :textures []
   :bodies
   {:shader/color
    {:type :combine
     :of [{:type :call :op op :args [{:type :param :name :shader/u}]}
          {:type :literal :value 0.0 :value-type :f32}
          {:type :literal :value 0.0 :value-type :f32}
          {:type :literal :value 1.0 :value-type :f32}]}}
   :functions {}})


(def implicit-lod-sample-def
  {:dao.postgraphics.model/definition :shader/implicit-lod
   :version 1
   :stage :fragment
   :inputs [{:name :shader/uv
             :type [:vec :f32 2]
             :uniform false
             :units :uv
             :domain :geometry}]
   :outputs [{:name :shader/color
              :type [:vec :f32 4]
              :units :color
              :domain :linear-srgb}]
   :constants []
   :fields []
   :textures [{:name :tex/albedo
               :kind :texture-2d
               :format :rgba8unorm
               :components [:vec :f32 4]}]
   :bodies
   {:shader/color
    {:type :sample
     :texture :tex/albedo
     :at {:type :param :name :shader/uv}}}
   :functions {}})


(def helper-derivative-def
  {:dao.postgraphics.model/definition :shader/helper-deriv
   :version 1
   :stage :fragment
   :inputs [{:name :shader/u
             :type :f32
             :uniform false
             :units :scalar
             :domain :geometry}]
   :outputs [{:name :shader/color
              :type [:vec :f32 4]
              :units :color
              :domain :linear-srgb}]
   :constants []
   :fields []
   :textures []
   :bodies
   {:shader/color
    {:type :combine
     :of [{:type :invoke :name :helper/grad :args [{:type :param :name :shader/u}]}
          {:type :literal :value 0.0 :value-type :f32}
          {:type :literal :value 0.0 :value-type :f32}
          {:type :literal :value 1.0 :value-type :f32}]}}
   :functions
   {:helper/grad
    {:params [:helper/x]
     :body {:type :call :op :fwidth :args [{:type :param :name :helper/x}]}}}})


;; =============================================================================
;; 1. Visual Profile Parity Fixtures (`:profile/visual`) — Independent Analytical
;; =============================================================================

(defn- analytical-heat-ramp
  "Independent closed-form reference for `:hash/heat-ramp` (not invoking uast/evaluate)."
  [h]
  (let [hc (max 0.0 (min 1.0 (double h)))
        lerp3 (fn [[r0 g0 b0] [r1 g1 b1] t]
                [(+ (* r0 (- 1.0 t)) (* r1 t))
                 (+ (* g0 (- 1.0 t)) (* g1 t))
                 (+ (* b0 (- 1.0 t)) (* b1 t))])]
    (if (< (double h) 0.6)
      (lerp3 [0.1 0.2 0.5] [1.0 0.4 0.1] (/ hc 0.6))
      (lerp3 [1.0 0.4 0.1] [1.0 1.0 0.6] (/ (- hc 0.6) 0.4)))))


(defn- analytical-velvet-brdf
  "Independent closed-form reference for `:material/velvet`."
  [lobes cos-theta normal view roughness sheen]
  (let [c (double cos-theta)
        poly (+ (nth lobes 0)
                (* (nth lobes 1) c)
                (* (nth lobes 2) c c)
                (* (nth lobes 3) c c c))
        n-len (shade/msqrt (shade/dot3 normal normal))
        v-len (shade/msqrt (shade/dot3 view view))
        n-hat (if (zero? n-len) normal (mapv #(/ % n-len) normal))
        v-hat (if (zero? v-len) view (mapv #(/ % v-len) view))
        ndotv (max 0.0 (min 1.0 (shade/dot3 n-hat v-hat)))]
    (* poly ndotv (double roughness) (double sheen))))


(defn- analytical-advect-step
  "Independent closed-form reference for visual `:hash/advect`."
  [[p v] wind dt drag]
  (let [v-next (+ (* (double v) (- 1.0 (* (double drag) (double dt))))
                  (* (double wind) (double dt)))
        p-next (+ (double p) (* v-next (double dt)))]
    [p-next v-next]))


(deftest visual-profile-heat-ramp-and-velvet-parity
  (testing ":hash/heat-ramp matches independent closed-form values within v11 §3.2.1 visual bounds"
    (let [adm (uast/admit heat-ramp-def)
          pinned-cases [[0.0 [0.1 0.2 0.5]]
                        [0.3 [0.55 0.3 0.3]]
                        [0.6 [1.0 0.4 0.1]]
                        [0.8 [1.0 0.7 0.35]]
                        [1.0 [1.0 1.0 0.6]]]]
      (is (= :admitted (:status adm)))
      (doseq [[heat closed-form-rgb] pinned-cases]
        (let [analytical-rgb (analytical-heat-ramp heat)
              ref-rgb (get-in (uast/evaluate adm {:params {:sim/heat heat}})
                              [:outputs :material/radiance])
              lin-res (software/evaluate-visual-pixel
                        heat-ramp-def
                        {:params {:sim/heat heat}}
                        {:output-transfer :linear})
              srgb-res (software/evaluate-visual-pixel
                         heat-ramp-def
                         {:params {:sim/heat heat}}
                         {:output-transfer :srgb-unorm})
              expected-srgb (shade/srgb-encode-rgb analytical-rgb)]
          (is (= :ok (:status lin-res)))
          (is (= :profile/visual (:profile lin-res)))
          (is (vec-approx= closed-form-rgb analytical-rgb 1.0e-12))
          ;; Verify against independent analytical closed-form value
          (is (= :ok (:status (engine/verify-parity :visual
                                                    (flatten-floats closed-form-rgb)
                                                    (flatten-floats (get-in lin-res [:outputs :material/radiance]))))))
          ;; Verify against uast/evaluate
          (is (= :ok (:status (engine/verify-parity :visual
                                                    (flatten-floats ref-rgb)
                                                    (flatten-floats (get-in lin-res [:outputs :material/radiance]))))))
          (is (= :ok (:status srgb-res)))
          (is (= :ok (:status (engine/verify-parity :visual
                                                    (flatten-floats expected-srgb)
                                                    (flatten-floats (get-in srgb-res [:outputs :material/radiance]))))))))))

  (testing ":material/velvet matches independent closed-form BRDF including zero-normal guard"
    (let [adm (uast/admit velvet-def)
          lobes [0.1 0.2 0.15 0.05]
          ;; Exact analytical check:
          ;; poly(0.5) = 0.1 + 0.1 + 0.0375 + 0.00625 = 0.24375
          ;; dot([0 0 1], [0 0.6 0.8]) = 0.8
          ;; brdf = 0.24375 * 0.8 * 0.5 * 1.2 = 0.117
          cases [[{:params {:material/cos-theta 0.5
                            :material/normal [0.0 0.0 2.0]
                            :material/view [0.0 0.6 0.8]
                            :material/roughness 0.5
                            :material/sheen 1.2}
                   :fields {:field/velvet-lobes lobes}}
                  0.117]
                 [{:params {:material/cos-theta 0.75
                            :material/normal [0.0 0.0 2.0]
                            :material/view [0.0 0.6 0.8]
                            :material/roughness 0.5
                            :material/sheen 1.2}
                   :fields {:field/velvet-lobes lobes}}
                  (analytical-velvet-brdf lobes 0.75 [0.0 0.0 2.0] [0.0 0.6 0.8] 0.5 1.2)]
                 [{:params {:material/cos-theta 0.5
                            :material/normal [0.0 0.0 0.0]
                            :material/view [0.0 0.0 1.0]
                            :material/roughness 0.4
                            :material/sheen 1.0}
                   :fields {:field/velvet-lobes lobes}}
                  0.0]]]
      (doseq [[vals expected-brdf] cases]
        (let [ref-brdf (get-in (uast/evaluate adm vals) [:outputs :material/brdf])
              sw-res (software/evaluate-visual-pixel adm vals {:output-transfer :linear})
              sw-brdf (double (get-in sw-res [:outputs :material/brdf]))]
          (is (= :ok (:status sw-res)))
          (is (= :ok (:status (engine/verify-parity :visual [expected-brdf] [sw-brdf]))))
          (is (= :ok (:status (engine/verify-parity :visual [(double ref-brdf)] [sw-brdf])))))))))


(deftest visual-profile-gradient-fill-transfers-and-alpha-modes
  (let [start [0.2 0.4 0.8 0.5]
        end [0.8 0.2 0.1 0.5]
        vals {:params {:paint/uv [0.5 0.0]
                       :paint/start-color start
                       :paint/end-color end}}
        lin-pre (software/evaluate-visual-pixel gradient-fill-def vals
                                                {:output-transfer :linear
                                                 :alpha-mode :premultiplied})
        lin-str (software/evaluate-visual-pixel gradient-fill-def vals
                                                {:output-transfer :linear
                                                 :alpha-mode :straight})
        srgb-pre (software/evaluate-visual-pixel gradient-fill-def vals
                                                 {:output-transfer :srgb-unorm
                                                  :alpha-mode :premultiplied})
        srgb-str (software/evaluate-visual-pixel gradient-fill-def vals
                                                 {:output-transfer :srgb-unorm
                                                  :alpha-mode :straight})]
    (is (= :ok (:status lin-pre)))
    (is (= :ok (:status lin-str)))
    (is (= :ok (:status srgb-pre)))
    (is (= :ok (:status srgb-str)))
    ;; Raw straight mix at u=0.5 is [0.5 0.3 0.45 0.5]
    (is (vec-approx= [0.5 0.3 0.45 0.5] (get-in lin-str [:outputs :paint/color])))
    ;; Premultiplied linear is [0.25 0.15 0.225 0.5]
    (is (vec-approx= [0.25 0.15 0.225 0.5] (get-in lin-pre [:outputs :paint/color])))
    ;; Encoded sRGB preserves alpha and encodes premultiplied vs straight RGB respectively
    (is (vec-approx= (conj (shade/srgb-encode-rgb [0.25 0.15 0.225]) 0.5)
                     (get-in srgb-pre [:outputs :paint/color])))
    (is (vec-approx= (conj (shade/srgb-encode-rgb [0.5 0.3 0.45]) 0.5)
                     (get-in srgb-str [:outputs :paint/color])))))


(deftest visual-profile-compute-advect-parity
  (let [adm (uast/admit visual-advect-def)
        pvs [[1.0 12.0] [25.5 -4.0] [10.0 2.5]]
        winds [0.5 -1.0 0.0]
        dt (/ 1.0 120.0)
        drag 0.03
        res (software/dispatch-compute
              :profile/visual
              {:shader visual-advect-def
               :count 3
               :params {:sim/dt dt :sim/drag drag}
               :element-params {:sim/pv pvs :sim/wind-sample winds}})]
    (is (= :ok (:status res)))
    (is (= :profile/visual (:profile res)))
    (is (= 3 (:count res)))
    (is (uast/derivation-record? (:derivation res)))
    (is (not (contains? (:derivation res) (uast/derivation-keys :wgsl-hash))))
    (doseq [i (range 3)]
      (let [analytical-pv (analytical-advect-step (nth pvs i) (nth winds i) dt drag)
            ref-pv (get-in (uast/evaluate adm {:params {:sim/pv (nth pvs i)
                                                        :sim/wind-sample (nth winds i)
                                                        :sim/dt dt
                                                        :sim/drag drag}})
                           [:outputs :sim/next])
            sw-pv (nth (get-in res [:outputs :sim/next]) i)]
        ;; Verify against independent closed-form analytical step
        (is (= :ok (:status (engine/verify-parity :visual
                                                  (flatten-floats analytical-pv)
                                                  (flatten-floats sw-pv)))))
        (is (= :ok (:status (engine/verify-parity :visual
                                                  (flatten-floats ref-pv)
                                                  (flatten-floats sw-pv)))))))))


(deftest visual-profile-table-driven-operator-edge-cases
  (let [mk-def (fn [id inputs output body]
                 {:dao.postgraphics.model/definition id
                  :version 1
                  :stage :fragment
                  :inputs inputs
                  :outputs [output]
                  :constants []
                  :fields []
                  :textures []
                  :bodies {(:name output) body}
                  :functions {}})
        fixtures
        [{:label "round ties-to-even (0.5 -> 0.0, 1.5 -> 2.0, 2.5 -> 2.0)"
          :def (mk-def :op/round-test
                       [{:name :in/x :type :f32 :uniform false :units :u :domain :d}]
                       {:name :out/y :type :f32 :units :u :domain :d}
                       {:type :call :op :round :args [{:type :param :name :in/x}]})
          :samples [[{:in/x 0.5} 0.0]
                    [{:in/x 1.5} 2.0]
                    [{:in/x 2.5} 2.0]
                    [{:in/x -1.5} -2.0]]}
         {:label "float mod floor semantics"
          :def (mk-def :op/fmod-test
                       [{:name :in/x :type :f32 :uniform false :units :u :domain :d}
                        {:name :in/y :type :f32 :uniform true :units :u :domain :d}]
                       {:name :out/z :type :f32 :units :u :domain :d}
                       {:type :call :op :mod
                        :args [{:type :param :name :in/x} {:type :param :name :in/y}]})
          :samples [[{:in/x -1.25 :in/y 1.0} 0.75]
                    [{:in/x 3.5 :in/y 2.0} 1.5]]}
         {:label "signed integer div truncates toward zero (7/2=3, -7/2=-3)"
          :def (mk-def :op/idiv-test
                       [{:name :in/x :type :i32 :range [-100 100] :uniform false :units :u :domain :d}]
                       {:name :out/q :type :i32 :units :u :domain :d}
                       {:type :call :op :div
                        :args [{:type :param :name :in/x}
                               {:type :literal :value 2 :value-type :i32}]})
          :samples [[{:in/x 7} 3]
                    [{:in/x -7} -3]]}
         {:label "u32 modular wrap on add"
          :def (mk-def :op/u32-wrap
                       [{:name :in/x :type :u32 :uniform false :units :u :domain :d}]
                       {:name :out/y :type :u32 :units :u :domain :d}
                       {:type :call :op :add
                        :args [{:type :param :name :in/x}
                               {:type :literal :value 2 :value-type :u32}]})
          :samples [[{:in/x 4294967295} 1]]}
         {:label "float -> u32 cast clamps negative to 0"
          :def (mk-def :op/u32-cast
                       [{:name :in/x :type :f32 :uniform false :units :u :domain :d}]
                       {:name :out/y :type :u32 :units :u :domain :d}
                       {:type :call :op :u32 :args [{:type :param :name :in/x}]})
          :samples [[{:in/x -5.2} 0]
                    [{:in/x 3.9} 3]]}
         {:label "normalize zero-length guard"
          :def (mk-def :op/norm-zero
                       [{:name :in/v :type [:vec :f32 3] :uniform false :units :u :domain :d}]
                       {:name :out/n :type [:vec :f32 3] :units :u :domain :d}
                       {:type :call :op :normalize :args [{:type :param :name :in/v}]})
          :samples [[{:in/v [0.0 0.0 0.0]} [0.0 0.0 0.0]]
                    [{:in/v [3.0 4.0 0.0]} [0.6 0.8 0.0]]]}
         {:label "vector comparison produces vec-bool"
          :def (mk-def :op/vec-cmp
                       [{:name :in/a :type [:vec :f32 2] :uniform false :units :u :domain :d}
                        {:name :in/b :type [:vec :f32 2] :uniform false :units :u :domain :d}]
                       {:name :out/c :type [:vec :bool 2] :units :u :domain :d}
                       {:type :call :op :less
                        :args [{:type :param :name :in/a} {:type :param :name :in/b}]})
          :samples [[{:in/a [1.0 5.0] :in/b [2.0 3.0]} [true false]]]}]]
    (doseq [{:keys [label def samples]} fixtures]
      (testing label
        (let [adm (uast/admit def)
              out-name (:name (first (:outputs def)))]
          (is (= :admitted (:status adm)))
          (doseq [[params expected] samples]
            (let [ref-val (get-in (uast/evaluate adm {:params params}) [:outputs out-name])
                  sw-res (software/evaluate-visual-pixel def {:params params}
                                                         {:apply-output-transfer? false})
                  sw-val (get-in sw-res [:outputs out-name])]
              (is (= :ok (:status sw-res)))
              (if (or (boolean? expected) (and (vector? expected) (boolean? (first expected))))
                (do (is (= expected ref-val))
                    (is (= ref-val sw-val)))
                (do (is (= :ok (:status (engine/verify-parity :visual
                                                              (flatten-floats expected)
                                                              (flatten-floats sw-val)))))
                    (is (= :ok (:status (engine/verify-parity :visual
                                                              (flatten-floats ref-val)
                                                              (flatten-floats sw-val))))))))))))))


;; =============================================================================
;; 2. Per-Pixel Surface Rendering, Linear-Light Compositing & Input Realizations
;; =============================================================================

(deftest per-pixel-surface-linear-light-compositing
  (testing "Multi-layer source-over blends in linear-sRGB before final :srgb-unorm encoding"
    (let [srgb-50 0.5
          lin-50 (shade/srgb-decode-channel srgb-50)
          ;; Base solid: opaque black, top shader: 50% alpha white (linear [1 1 1 0.5])
          ;; Linear-light premultiplied blend over [0 0 0 1]:
          ;; linear RGB = 0.5*1 + 0.5*0 = 0.5 -> sRGB encode(0.5) ≈ 0.735357
          ;; (Whereas wrong sRGB-space blending would yield 0.5!)
          layers [{:kind :solid :color [0.0 0.0 0.0 1.0]}
                  {:shader gradient-fill-def
                   :uv-param :paint/uv
                   :params {:paint/start-color [1.0 1.0 1.0 0.5]
                            :paint/end-color [1.0 1.0 1.0 0.5]}}]
          sink-calls (atom [])
          res-pre (software/render-visual-surface
                    layers
                    {:width 2 :height 2
                     :alpha-mode :premultiplied
                     :output-transfer :srgb-unorm
                     :put-pixel! (fn [x y rgba] (swap! sink-calls conj [x y rgba]))})
          res-str (software/render-visual-surface
                    layers
                    {:width 2 :height 2
                     :alpha-mode :straight
                     :output-transfer :srgb-unorm})
          expected-srgb (shade/srgb-encode-channel 0.5)]
      (is (= :ok (:status res-pre)))
      (is (= :ok (:status res-str)))
      (is (= 4 (count (:pixels res-pre))))
      (is (= 4 (count @sink-calls)))
      (is (= 1 (count (:derivations res-pre))))
      (is (uast/derivation-record? (first (:derivations res-pre))))
      (is (not (contains? (first (:derivations res-pre)) (uast/derivation-keys :wgsl-hash))))
      ;; Both premultiplied and straight produce identical opaque composited pixel
      (doseq [px (:pixels res-pre)]
        (is (vec-approx= [expected-srgb expected-srgb expected-srgb 1.0] px 1.0e-5))
        (is (> (nth px 0) 0.7)))
      (doseq [px (:pixels res-str)]
        (is (vec-approx= [expected-srgb expected-srgb expected-srgb 1.0] px 1.0e-5)))
      ;; Verify encoded-srgb solid background decodes correctly before linear blend
      (let [res-bg (software/render-visual-surface
                     [{:kind :solid :color [srgb-50 srgb-50 srgb-50 1.0] :realization :encoded-srgb-unorm}]
                     {:width 1 :height 1 :output-transfer :linear :alpha-mode :straight})]
        (is (= :ok (:status res-bg)))
        (is (vec-approx= [lin-50 lin-50 lin-50 1.0] (first (:pixels res-bg)) 1.0e-5))))))


(deftest input-realizations-and-explicit-lod-host-samplers
  (let [;; 2x2 solid mid-grey (128/255 ≈ 0.50196) texture
        c128 (/ 128.0 255.0)
        lin128 (shade/srgb-decode-channel c128)
        tex {:rgba [128 128 128 255, 128 128 128 255,
                    128 128 128 255, 128 128 128 255]
             :width 2 :height 2}
        base-vals {:params {:paint/uv [0.5 0.5]
                            :paint/lod 0.0
                            :paint/tint [1.0 1.0 1.0 1.0]}
                   :textures {:tex/albedo tex}}]
    (testing ":encoded-srgb-unorm decodes once to linear-sRGB"
      (let [res (software/evaluate-visual-pixel
                  textured-explicit-lod-def
                  base-vals
                  {:input-realizations {:tex/albedo :encoded-srgb-unorm}
                   :output-transfer :linear
                   :alpha-mode :straight})]
        (is (= :ok (:status res)))
        (is (vec-approx= [lin128 lin128 lin128 1.0]
                         (get-in res [:outputs :paint/color])
                         1.0e-5))))

    (testing ":linear and :hardware-srgb pass through directly without double-decoding"
      (let [res-lin (software/evaluate-visual-pixel
                      textured-explicit-lod-def
                      base-vals
                      {:input-realizations {:tex/albedo :linear}
                       :output-transfer :linear
                       :alpha-mode :straight})
            res-hw (software/evaluate-visual-pixel
                     textured-explicit-lod-def
                     base-vals
                     {:input-realizations {:tex/albedo :hardware-srgb}
                      :output-transfer :linear
                      :alpha-mode :straight})]
        (is (= :ok (:status res-lin)))
        (is (= :ok (:status res-hw)))
        (is (vec-approx= [c128 c128 c128 1.0]
                         (get-in res-lin [:outputs :paint/color])
                         1.0e-5))
        (is (vec-approx= (get-in res-lin [:outputs :paint/color])
                         (get-in res-hw [:outputs :paint/color])
                         1.0e-6))))

    (testing "Param input realization decodes :encoded-srgb-unorm without double-decoding :hardware-srgb"
      (let [srgb-in [0.5 0.5 0.5 1.0]
            lin-in (shade/apply-input-realization srgb-in :encoded-srgb-unorm)
            res-enc (software/evaluate-visual-pixel
                      gradient-fill-def
                      {:params {:paint/uv [0.0 0.0]
                                :paint/start-color srgb-in
                                :paint/end-color srgb-in}}
                      {:input-realizations {:paint/start-color :encoded-srgb-unorm
                                            :paint/end-color :encoded-srgb-unorm}
                       :output-transfer :linear
                       :alpha-mode :straight})
            res-hw (software/evaluate-visual-pixel
                     gradient-fill-def
                     {:params {:paint/uv [0.0 0.0]
                               :paint/start-color srgb-in
                               :paint/end-color srgb-in}}
                     {:input-realizations {:paint/start-color :hardware-srgb
                                           :paint/end-color :hardware-srgb}
                      :output-transfer :linear
                      :alpha-mode :straight})]
        (is (= :ok (:status res-enc)))
        (is (= :ok (:status res-hw)))
        (is (vec-approx= lin-in (get-in res-enc [:outputs :paint/color]) 1.0e-5))
        (is (vec-approx= srgb-in (get-in res-hw [:outputs :paint/color]) 1.0e-6))))

    (testing "Non-constant 2x1 black/white texture matches WebGPU texel centers (u * width - 0.5) at explicit LOD 0 (P1-2)"
      (let [bw-tex {:rgba [0 0 0 255, 255 255 255 255]
                    :width 2 :height 1}
            sample-at (fn [u v]
                        (software/evaluate-visual-pixel
                          textured-explicit-lod-def
                          {:params {:paint/uv [u v]
                                    :paint/lod 0.0
                                    :paint/tint [1.0 1.0 1.0 1.0]}
                           :textures {:tex/albedo bw-tex}}
                          {:output-transfer :linear
                           :alpha-mode :straight}))
            r-left (sample-at 0.25 0.5)
            r-mid (sample-at 0.5 0.5)
            r-right (sample-at 0.75 0.5)]
        (is (= :ok (:status r-left)))
        (is (= :ok (:status r-mid)))
        (is (= :ok (:status r-right)))
        ;; Center of texel 0 is u=0.25 -> exact black [0 0 0 1], matching WebGPU sample-texture-2d
        (is (vec-approx= [0.0 0.0 0.0 1.0] (get-in r-left [:outputs :paint/color]) 1.0e-6))
        (is (vec-approx= (shade/sample-texture-2d bw-tex 0.25 0.5)
                         (get-in r-left [:outputs :paint/color])
                         1.0e-6))
        ;; Boundary u=0.5 -> exact 50/50 bilinear blend [0.5 0.5 0.5 1]
        (is (vec-approx= [0.5 0.5 0.5 1.0] (get-in r-mid [:outputs :paint/color]) 1.0e-6))
        ;; Center of texel 1 is u=0.75 -> exact white [1 1 1 1]
        (is (vec-approx= [1.0 1.0 1.0 1.0] (get-in r-right [:outputs :paint/color]) 1.0e-6))
        ;; P1-2 R3: huge finite UV coordinates [2.0e9 0.5] and [-2.0e9 0.5] never overflow int/long
        (let [r-huge-pos (sample-at 2.0e9 0.5)
              r-huge-neg (sample-at -2.0e9 0.5)
              r-repeat (shade/sample-texture-webgpu bw-tex 2.0e9 0.5 {:wrap :repeat :filter :linear})
              r-mirror (shade/sample-texture-webgpu bw-tex 2.0e9 0.5 {:wrap :mirror :filter :linear})]
          (is (= :ok (:status r-huge-pos)))
          (is (vec-approx= [1.0 1.0 1.0 1.0] (get-in r-huge-pos [:outputs :paint/color]) 1.0e-6))
          (is (= :ok (:status r-huge-neg)))
          (is (vec-approx= [0.0 0.0 0.0 1.0] (get-in r-huge-neg [:outputs :paint/color]) 1.0e-6))
          (is (= 4 (count r-repeat)))
          (is (= 4 (count r-mirror))))))

    (testing "Surface rendering with explicit-LOD texture & mipmaps"
      (let [mip-levels (shade/generate-mipmaps
                         [255 0 0 255, 0 255 0 255,
                          0 0 255 255, 255 255 255 255]
                         2 2)
            tex-mip (assoc (first mip-levels) :levels mip-levels)
            res (software/render-visual-surface
                  {:shader textured-explicit-lod-def
                   :uv-param :paint/uv
                   :params {:paint/lod 1.0 :paint/tint [1.0 1.0 1.0 1.0]}
                   :textures {:tex/albedo tex-mip}}
                  {:width 2 :height 1 :output-transfer :linear :alpha-mode :straight})]
        (is (= :ok (:status res)))
        ;; At mip level 1, the 2x2 average is (255+0+0+255)/4 = 127 -> 127/255
        (let [expected (/ 127.0 255.0)]
          (is (vec-approx= [expected expected expected 1.0] (first (:pixels res)) 1.0e-4)))))))


;; =============================================================================
;; 3. Exact Simulation Profile (`:profile/exact-f32`) — Exclusive `dao.engine`
;; =============================================================================

(def ^:private exact-advect-stage
  {:dao.engine.simulation/stage :sim/evolve
   :input :stream/physics
   :clock :clock/physics
   :retention :complete
   :source-generation 1
   :step [1 120]
   :initial :field/seeded
   :seed 17
   :domain [:particles 4]
   :boundary :wrap
   :precision :f32
   :kernel {:definition :hash/advect :parameters {:drag 0.03}}
   :inputs {:wind :field/wind}
   :output :field/dust
   :mode :exact
   :backend :wgpu})


(deftest exact-profile-exclusive-engine-ownership-and-bitwise-parity
  (let [initial [1.0 12.0 25.5 -4.0 99.9 20.0 0.05 -15.0]
        ticks [{:tick 1 :wind [0.5 -0.25 1.0 0.0]}
               {:tick 2 :wind [0.25 0.5 -0.75 0.1]}
               {:tick 3 :wind [-0.1 0.0 0.25 -0.5]}]]
    (testing "Upfront CPU selection before tick 0 when exact GPU parity is unavailable"
      (let [sel (software/select-compute-backend
                  exact-advect-stage
                  {:wgpu-available? true :exact-f32-parity? false})]
        (is (= :cpu (:backend sel)))
        (is (= :exact-mode-cpu-upfront (:reason sel)))))

    (testing "Bitwise per-tick parity with direct dao.engine/advect-step-cpu"
      (let [res (software/dispatch-compute
                  :profile/exact-f32
                  {:stage exact-advect-stage
                   :initial-values initial
                   :capabilities {:wgpu-available? true :exact-f32-parity? false}
                   :ticks ticks})]
        (is (= :ok (:status res)))
        (is (= :profile/exact-f32 (:profile res)))
        (is (= :cpu (:backend res)))
        (is (= :exact-mode-cpu-upfront (:backend-selection-reason res)))
        (is (= 3 (count (:ticks res))))
        ;; Independently step dao.engine/advect-step-cpu and check exact f32 bits each tick
        (loop [i 0
               expected (mapv engine/f32 initial)]
          (when (< i (count ticks))
            (let [t-spec (nth ticks i)
                  next-expected (engine/advect-step-cpu
                                  expected
                                  {:step [1 120] :drag 0.03
                                   :wind (:wind t-spec) :boundary :wrap})
                  observed (get-in res [:history (:tick t-spec)])]
              (is (= (mapv engine/f32-bits next-expected)
                     (mapv engine/f32-bits observed)))
              (is (= :ok (:status (engine/verify-parity :exact next-expected observed))))
              (recur (inc i) next-expected))))))

    (testing "Attempting to run :profile/exact-f32 through visual UAST path is refused"
      (is (= :exact-profile-requires-engine
             (:reason (software/prepare-visual-program visual-advect-def {:profile :profile/exact-f32}))))
      (is (= :exact-profile-requires-engine
             (:reason (software/evaluate-visual-pixel heat-ramp-def {:params {:sim/heat 0.5}}
                                                      {:profile :profile/exact-f32}))))
      (is (= :exact-profile-requires-engine
             (:reason (software/render-visual-surface
                        {:shader heat-ramp-def :params {:sim/heat 0.5}}
                        {:width 2 :height 2}
                        {:profile :profile/exact-f32}))))
      (is (= :exact-profile-requires-engine
             (:reason (software/evaluate-visual-compute visual-advect-def {:count 1}
                                                        {:profile :profile/exact-f32}))))
      (is (= :exact-profile-requires-engine
             (:reason (software/dispatch-compute :profile/exact-f32
                                                 {:shader visual-advect-def :count 1}))))
      (is (= :exact-profile-requires-exact-mode
             (:reason (software/run-exact-simulation
                        (assoc exact-advect-stage :mode :visual)
                        initial
                        {:ticks []})))))))


;; =============================================================================
;; 4. Pre-Flight Derivative Refusal Before Any Partial Frame Output
;; =============================================================================

(deftest derivative-refusal-before-partial-frame-output
  (doseq [[label shader-def]
          [[":dpdx" (derivative-op-def :dpdx)]
           [":dpdy" (derivative-op-def :dpdy)]
           [":fwidth" (derivative-op-def :fwidth)]
           ["implicit-LOD :sample" implicit-lod-sample-def]
           ["helper-nested :fwidth" helper-derivative-def]]]
    (testing (str "Refuses " label " cleanly with zero partial pixel output")
      ;; Verify shader IS valid UAST in fragment stage first (so refusal is specifically
      ;; the CPU software derivative gate, not generic UAST admission failure!)
      (is (= :admitted (:status (uast/admit shader-def))))
      (let [px-res (software/evaluate-visual-pixel
                     shader-def
                     {:params {:shader/u 0.5 :shader/uv [0.5 0.5]}
                      :samples {:tex/albedo (fn [_ _ _] [1.0 1.0 1.0 1.0])}})
            sink-calls (atom 0)
            ;; Multi-layer surface: valid layer 0 + derivative layer 1!
            ;; Pre-flight MUST refuse BEFORE any pixel is evaluated or committed!
            surf-res (software/render-visual-surface
                       [{:shader gradient-fill-def
                         :uv-param :paint/uv
                         :params {:paint/start-color [0.1 0.2 0.3 1.0]
                                  :paint/end-color [0.4 0.5 0.6 1.0]}}
                        {:shader shader-def
                         :params {:shader/u 0.5 :shader/uv [0.5 0.5]}
                         :samples {:tex/albedo (fn [_ _ _] [1.0 1.0 1.0 1.0])}}]
                       {:width 4 :height 4
                        :put-pixel! (fn [_ _ _] (swap! sink-calls inc))})]
        (is (= :refused (:status px-res)))
        (is (= :derivative-unevaluable (:reason px-res)))
        (is (= :refused (:status surf-res)))
        (is (= :derivative-unevaluable (:reason surf-res)))
        (is (nil? (:pixels surf-res)))
        (is (= 0 @sink-calls)))))

  (testing "Mid-frame runtime refusal (out-of-range param on later pixel) commits zero pixels to sink"
    (let [sink-calls (atom 0)
          res (software/render-visual-surface
                {:shader heat-ramp-def
                 :params (fn [{:keys [x]}]
                           ;; Pixel x=0 is valid [0..1], pixel x=1 violates declared range [0..1]
                           {:sim/heat (if (zero? x) 0.5 2.0)})}
                {:width 2 :height 1
                 :put-pixel! (fn [_ _ _] (swap! sink-calls inc))})]
      (is (= :refused (:status res)))
      (is (= :param-out-of-range (:reason res)))
      (is (nil? (:pixels res)))
      (is (= 0 @sink-calls)))))


;; =============================================================================
;; 5. Governance & Two-Stage Software Derivation Provenance (§1.4, §5.2)
;; =============================================================================

(deftest governance-and-software-provenance
  (testing "Raw WGSL, yang.wgsl EDN, and tampered admitted records are refused"
    (is (= :untrusted-input (:reason (software/prepare-visual-program "@fragment fn main() {}"))))
    (is (= :untrusted-input (:reason (software/prepare-visual-program [:wgsl/module [:const :X 1.0]]))))
    (is (= :untrusted-input (:reason (software/prepare-visual-program {:wgsl-edn [:wgsl/module]}))))
    (is (= :untrusted-input (:reason (software/prepare-visual-program 42))))

    ;; Tamper with an admitted record's graph body while leaving its :key :graph digest stale
    (let [adm (uast/admit heat-ramp-def)
          tampered-body (assoc-in adm [:graph :bodies :material/radiance]
                                  {:type :literal :value [1.0 0.0 0.0] :value-type [:vec :f32 3]})
          tampered-uniform (assoc-in adm [:key :uniformity :material/radiance] :uniform)
          fake-effect-graph (assoc-in (:graph adm) [:bodies :material/radiance]
                                      {:type :effect :op :write})
          fake-effect-adm {:status :admitted
                           :graph fake-effect-graph
                           :key {:graph (world/address fake-effect-graph)
                                 :stage :fragment
                                 :uniformity {:material/radiance :varying}
                                 :constants (get-in adm [:key :constants])}}]
      (is (= :unverified-admission (:reason (software/prepare-visual-program tampered-body))))
      (is (= :unverified-admission (:reason (software/prepare-visual-program tampered-uniform))))
      (is (= :unverified-admission (:reason (software/prepare-visual-program fake-effect-adm))))
      ;; Stale approval pin refused
      (is (= :unapproved-specialization
             (:reason (software/prepare-visual-program
                        adm
                        {:manifest software-manifest
                         :approved [:segment/blake3-0000000000000000000000000000000000000000000000000000000000000000
                                    software-manifest]}))))))

  (testing "Stage-1 & Stage-2 software derivation provenance passes uast/derivation-record? with NO :wgsl-hash"
    (let [adm (uast/admit heat-ramp-def)
          g-addr (get-in adm [:key :graph])
          prep-lin (software/prepare-visual-program
                     adm
                     {:manifest software-manifest
                      :approved [g-addr software-manifest]
                      :output-transfer :linear})
          prep-srgb (software/prepare-visual-program
                      adm
                      {:manifest software-manifest
                       :approved [g-addr software-manifest]
                       :output-transfer :srgb-unorm})
          src-deriv (:source-derivation prep-lin)
          tgt-deriv (:derivation prep-lin)]
      (is (= :ok (:status prep-lin)))
      (is (= :ok (:status prep-srgb)))
      (is (uast/derivation-record? src-deriv))
      (is (uast/derivation-record? tgt-deriv))
      (is (= :source-admission (get src-deriv (uast/derivation-keys :kind))))
      (is (= :target-lowering (get tgt-deriv (uast/derivation-keys :kind))))
      (is (= :software (get tgt-deriv (uast/derivation-keys :backend))))
      (is (not (contains? tgt-deriv (uast/derivation-keys :wgsl-hash))))
      ;; Specialization key distinguishes :output-transfer
      (is (not= (get-in prep-lin [:specialization-key :digest])
                (get-in prep-srgb [:specialization-key :digest]))))))


;; =============================================================================
;; 6. Existing `software/project` Coverage Gate & `yang.postgraphics.shade` Units
;; =============================================================================

(deftest software-project-coverage-gate-regressions
  (let [w {:space {:color-space :linear-srgb}}
        occ-rect {:occurrence [:w [] :n1]
                  :node {:id :n1 :op/kind :vector/shape :shape [:rect [0 0 10 10]] :fill [1 0 0 1]}}
        occ-text {:occurrence [:w [] :n2]
                  :node {:id :n2 :op/kind :text/paragraph :text "hi"}}
        occ-group {:occurrence [:w [] :g0]
                   :node {:id :g0 :op/kind :ui/group}}
        ctx {:occurrences [occ-group occ-rect occ-text]
             :output-space :linear-srgb
             :max-ops 4
             :kinds #{:ui/group :meta/region :vector/shape :rect :text/paragraph}
             :effects #{}
             :shaped-runs {:n2 {:glyphs [{:id 1}]}}}]
    (let [ok (software/project w ctx)]
      (is (= :ok (:status ok)))
      (is (= 2 (count (:paint ok))))
      (is (= {:glyphs [{:id 1}]} (:shaped-run (second (:paint ok))))))
    ;; Refusals: max-ops exceeded, color-space mismatch, unsupported effect, missing shaped run
    (is (= :whole-frame-coverage (:reason (software/project w (assoc ctx :max-ops 1)))))
    (is (= :whole-frame-coverage (:reason (software/project w (assoc ctx :output-space :display-p3)))))
    (is (= :whole-frame-coverage (:reason (software/project w (assoc ctx :shaped-runs {})))))
    (is (= :whole-frame-coverage
           (:reason (software/project
                      w
                      (assoc ctx :occurrences [(assoc-in occ-rect [:node :blur] 4.0)])))))))


(deftest neutral-shade-math-unit-tests
  (testing "IEC 61966-2-1 sRGB round-trip and alpha passthrough"
    (let [rgba [0.25 0.5 0.75 0.4]
          lin (shade/srgb->linear rgba)
          back (shade/linear->srgb lin)]
      (is (approx= 0.4 (nth lin 3) 1.0e-12))
      (is (vec-approx= rgba back 1.0e-6))))

  (testing "Blinn-Phong linear lighting (ambient, directional, point, specular, emissive)"
    (let [lit (shade/blinn-phong
                {:diffuse [0.5 0.5 0.5] :specular [0.2 0.2 0.2] :shininess 16.0 :emissive [0.1 0.0 0.0]}
                [{:kind :ambient :color [1.0 1.0 1.0] :intensity 0.2}
                 {:kind :directional :color [1.0 1.0 1.0] :direction [0.0 0.0 1.0] :intensity 1.0}
                 {:kind :point :color [1.0 1.0 1.0] :position [0.0 0.0 5.0] :range 10.0 :intensity 1.0}]
                [0.0 0.0 1.0]
                [0.0 0.0 1.0]
                [0.0 0.0 0.0])]
      (is (= 3 (count lit)))
      (is (> (nth lit 0) (nth lit 1)))
      (is (approx= (nth lit 1) (nth lit 2) 1.0e-6))))

  (testing "shade-mesh-fragment lit/unlit texture modulation and HDR clamp"
    (let [tex {:rgba [255 128 0 255] :width 1 :height 1}
          unlit (shade/shade-mesh-fragment
                  {:op {} :lighting-enabled false :texture tex}
                  [0.5 0.5] [0.0 0.0 1.0] [0.0 0.0 0.0] [1.0 1.0 1.0 1.0])
          hdr-lit (shade/shade-mesh-fragment
                    {:op {} :lighting-enabled true
                     :camera-pos [0.0 0.0 1.0]
                     :lights [{:kind :ambient :color [1.0 1.0 1.0] :intensity 5.0}]}
                    [0.0 0.0] [0.0 0.0 1.0] [0.0 0.0 0.0] [1.0 1.0 1.0 1.0])]
      (is (vec-approx= [1.0 (/ 128.0 255.0) 0.0 1.0] unlit 1.0e-5))
      (is (vec-approx= [1.0 1.0 1.0 1.0] hdr-lit 1.0e-6))))

  (testing "Texture sampling wrap/filter/mipmaps and triangle LOD"
    (let [tex {:rgba [255 0 0 255, 0 255 0 255,
                      0 0 255 255, 255 255 255 255]
               :width 2 :height 2}
          mips (shade/generate-mipmaps (:rgba tex) 2 2)]
      (is (= 2 (count mips)))
      (is (= 1 (:width (second mips))))
      (is (vec-approx= [1.0 0.0 0.0 1.0]
                       (shade/sample-texture tex 0.0 0.0 {:filter :nearest})
                       1.0e-5))
      (is (vec-approx= [1.0 0.0 0.0 1.0]
                       (shade/sample-texture tex 1.0 0.0 {:wrap :repeat :filter :nearest})
                       1.0e-5))
      (is (approx= 1.0
                   (shade/mip-level-for-triangle 0 0 0 0, 1 0 1 0, 0 1 0 1, 2 2)
                   1.0e-5)))))


;; =============================================================================
;; 7. Codex R1 Review Regression Suite (P1-1, P1-3, P2-4, P2-5, P2-6)
;; =============================================================================

(deftest surface-governance-and-fragment-stage-enforcement-p1-1
  (let [adm (uast/admit heat-ramp-def)
        bad-pin [:segment/blake3-0000000000000000000000000000000000000000000000000000000000000000
                 software-manifest]
        sink-calls (atom 0)
        surface {:width 2 :height 2 :put-pixel! (fn [_ _ _] (swap! sink-calls inc))}]
    (testing "Caller-supplied invalid :approved pin is enforced on render-visual-surface"
      (let [res (software/render-visual-surface
                  {:shader heat-ramp-def :params {:sim/heat 0.5}}
                  surface
                  {:manifest software-manifest :approved bad-pin})]
        (is (= :refused (:status res)))
        (is (= :unapproved-specialization (:reason res)))
        (is (= 0 @sink-calls))))

    (testing "Caller-supplied {:limits {:max-nodes 1}} is enforced and cannot be loosened by a layer"
      (let [res1 (software/render-visual-surface
                   {:shader heat-ramp-def :params {:sim/heat 0.5}}
                   surface
                   {:limits {:max-nodes 1}})
            res2 (software/render-visual-surface
                   {:shader heat-ramp-def
                    :params {:sim/heat 0.5}
                    :limits {:max-nodes 4096}}
                   surface
                   {:limits {:max-nodes 1}})]
        (is (= :refused (:status res1)))
        (is (= :admission-refused (:reason res1)))
        (is (= :refused (:status res2)))
        (is (= :admission-refused (:reason res2)))
        (is (= 0 @sink-calls))))

    (testing "Layer cannot override :expected-stage to :compute (inline or via :opts)"
      (let [res-inline (software/render-visual-surface
                         {:shader visual-advect-def
                          :expected-stage :compute
                          :params {:sim/pv [1.0 2.0] :sim/wind-sample 0.0 :sim/dt 0.1 :sim/drag 0.0}}
                         surface)
            res-opts (software/render-visual-surface
                       {:shader visual-advect-def
                        :opts {:expected-stage :compute}
                        :params {:sim/pv [1.0 2.0] :sim/wind-sample 0.0 :sim/dt 0.1 :sim/drag 0.0}}
                       surface)
            res-frag-override (software/render-visual-surface
                                {:shader adm
                                 :opts {:expected-stage :compute}
                                 :params {:sim/heat 0.5}}
                                surface)]
        (is (= :refused (:status res-inline)))
        (is (= :stage-mismatch (:reason res-inline)))
        (is (= :refused (:status res-opts)))
        (is (= :stage-mismatch (:reason res-opts)))
        (is (= :refused (:status res-frag-override)))
        (is (= :stage-mismatch (:reason res-frag-override)))
        (is (= 0 @sink-calls))))

    (testing "P1-1 R3: Caller {:stage :compute} or {:expected-stage :compute} is refused with :stage-mismatch"
      (let [res-stage (software/render-visual-surface
                        {:shader heat-ramp-def :params {:sim/heat 0.5}}
                        surface
                        {:stage :compute})
            res-expected (software/render-visual-surface
                           {:shader heat-ramp-def :params {:sim/heat 0.5}}
                           surface
                           {:expected-stage :compute})]
        (is (= :refused (:status res-stage)))
        (is (= :stage-mismatch (:reason res-stage)))
        (is (= :refused (:status res-expected)))
        (is (= :stage-mismatch (:reason res-expected)))
        (is (= 0 @sink-calls))))

    (testing "P1-1 R3: Reusing a prepared program with mismatched caller :policy is refused"
      (let [policy-a (keyword "hash" (str "blake3-" (world/digest {:policy :policy-a})))
            policy-b (keyword "hash" (str "blake3-" (world/digest {:policy :policy-b})))
            prep (software/prepare-visual-program heat-ramp-def {:policy policy-a})
            res-surf-mismatch (software/render-visual-surface
                                {:shader prep :params {:sim/heat 0.5}}
                                surface
                                {:policy policy-b})
            res-px-mismatch (software/evaluate-visual-pixel
                              prep
                              {:params {:sim/heat 0.5}}
                              {:policy policy-b})
            res-surf-match (software/render-visual-surface
                             {:shader prep :params {:sim/heat 0.5}}
                             {:width 1 :height 1}
                             {:policy policy-a})]
        (is (= :ok (:status prep)))
        (is (= :refused (:status res-surf-mismatch)))
        (is (= :policy-mismatch (:reason res-surf-mismatch)))
        (is (= :refused (:status res-px-mismatch)))
        (is (= :policy-mismatch (:reason res-px-mismatch)))
        (is (= 0 @sink-calls))
        (is (= :ok (:status res-surf-match)))))

    (testing "P1-1 R4: {:source-derivation nil} or nil governance keys never erase preserved provenance"
      (let [policy-a (keyword "hash" (str "blake3-" (world/digest {:policy :policy-r4-a})))
            policy-b (keyword "hash" (str "blake3-" (world/digest {:policy :policy-r4-b})))
            prep (software/prepare-visual-program heat-ramp-def {:policy policy-a})
            res-layer-nil (software/render-visual-surface
                            {:shader prep :source-derivation nil :params {:sim/heat 0.5}}
                            surface
                            {:policy policy-b})
            res-opts-nil (software/render-visual-surface
                           {:shader prep :opts {:source-derivation nil} :params {:sim/heat 0.5}}
                           surface
                           {:policy policy-b})
            res-px-nil (software/evaluate-visual-pixel
                         prep
                         {:params {:sim/heat 0.5}}
                         {:source-derivation nil})]
        (is (= :refused (:status res-layer-nil)))
        (is (= :policy-mismatch (:reason res-layer-nil)))
        (is (= :refused (:status res-opts-nil)))
        (is (= :policy-mismatch (:reason res-opts-nil)))
        (is (= 0 @sink-calls))
        (is (= :ok (:status res-px-nil)))
        (is (= (:source-derivation prep) (:source-derivation res-px-nil)))))

    (testing "P1-1 R4: Conflicting layer/opts stage declarations are checked independently"
      (let [res-conflict-exp (software/render-visual-surface
                               {:shader heat-ramp-def
                                :expected-stage :fragment
                                :opts {:expected-stage :compute}
                                :params {:sim/heat 0.5}}
                               surface)
            res-conflict-stg (software/render-visual-surface
                               {:shader heat-ramp-def
                                :stage :fragment
                                :opts {:stage :compute}
                                :params {:sim/heat 0.5}}
                               surface)]
        (is (= :refused (:status res-conflict-exp)))
        (is (= :stage-mismatch (:reason res-conflict-exp)))
        (is (= :refused (:status res-conflict-stg)))
        (is (= :stage-mismatch (:reason res-conflict-stg)))
        (is (= 0 @sink-calls))))))


(deftest runtime-texture-validation-and-compute-uniformity-p1-3
  (testing "Empty, truncated, or malformed texture descriptors & non-halving mip chains return structured refusal"
    (let [empty-tex {:rgba [] :width 2 :height 1}
          short-tex {:rgba [255 0 0 255] :width 2 :height 1}
          zero-dim-tex {:rgba [] :width 0 :height 1}
          bad-mip-buf-tex {:rgba [0 0 0 255, 255 255 255 255]
                           :width 2 :height 1
                           :levels [{:rgba [0 0 0 255] :width 2 :height 1}]}
          ;; P1-3 R3: non-halving mip chain [2x1, 2x1] and extra level past 1x1 [2x1, 1x1, 1x1]
          non-halving-mip-tex {:rgba [0 0 0 255, 255 255 255 255]
                               :width 2 :height 1
                               :levels [{:rgba [0 0 0 255, 255 255 255 255] :width 2 :height 1}
                                        {:rgba [0 0 0 255, 255 255 255 255] :width 2 :height 1}]}
          extra-1x1-mip-tex {:rgba [0 0 0 255, 255 255 255 255]
                             :width 2 :height 1
                             :levels [{:rgba [0 0 0 255, 255 255 255 255] :width 2 :height 1}
                                      {:rgba [128 128 128 255] :width 1 :height 1}
                                      {:rgba [128 128 128 255] :width 1 :height 1}]}
          ;; P1-3 R4: fractional byte values in base or mip level, and format mismatch on mip level 1
          frac-base-tex {:rgba [0.5 1 2 255, 255 255 255 255]
                         :width 2 :height 1}
          frac-mip-tex {:rgba [0 0 0 255, 255 255 255 255]
                        :width 2 :height 1
                        :levels [{:rgba [0 0 0 255, 255 255 255 255] :width 2 :height 1}
                                 {:rgba [0.5 1 2 255] :width 1 :height 1}]}
          mismatch-mip-fmt-tex {:rgba [0 0 0 255, 255 255 255 255]
                                :width 2 :height 1
                                :levels [{:rgba [0 0 0 255, 255 255 255 255] :width 2 :height 1}
                                         {:rgba [128 128 128 255] :width 1 :height 1 :format :rgba8unorm-srgb}]}
          valid-mip-tex {:rgba [0 0 0 255, 255 255 255 255]
                         :width 2 :height 1
                         :levels [{:rgba [0 0 0 255, 255 255 255 255] :width 2 :height 1}
                                  {:rgba [128 128 128 255] :width 1 :height 1}]}
          base-params {:paint/uv [0.25 0.5] :paint/lod 0.0 :paint/tint [1.0 1.0 1.0 1.0]}]
      (doseq [bad-tex [empty-tex short-tex zero-dim-tex bad-mip-buf-tex
                       non-halving-mip-tex extra-1x1-mip-tex
                       frac-base-tex frac-mip-tex mismatch-mip-fmt-tex]]
        (let [px-res (software/evaluate-visual-pixel
                       textured-explicit-lod-def
                       {:params base-params :textures {:tex/albedo bad-tex}})
              sink-calls (atom 0)
              surf-res (software/render-visual-surface
                         {:shader textured-explicit-lod-def
                          :uv-param :paint/uv
                          :params {:paint/lod 0.0 :paint/tint [1.0 1.0 1.0 1.0]}
                          :textures {:tex/albedo bad-tex}}
                         {:width 2 :height 2 :put-pixel! (fn [_ _ _] (swap! sink-calls inc))})]
          (is (= :refused (:status px-res)))
          (is (= :invalid-texture (:reason px-res)))
          (is (= :refused (:status surf-res)))
          (is (= :invalid-texture (:reason surf-res)))
          (is (= 0 @sink-calls))))
      ;; Valid [2x1, 1x1] mip chain succeeds
      (is (= :ok (:status (software/evaluate-visual-pixel
                            textured-explicit-lod-def
                            {:params base-params :textures {:tex/albedo valid-mip-tex}}))))))

  (testing "P1-3 R3: Byte-backed RGBA8 texture descriptors reject non-RGBA8 formats (:rgba16float, :r8unorm)"
    (let [rgba16f-shader (assoc textured-explicit-lod-def
                                :dao.postgraphics.model/definition :paint/textured-rgba16f
                                :textures [{:name :tex/albedo
                                            :kind :texture-2d
                                            :format :rgba16float
                                            :components [:vec :f32 4]}])
          byte-tex {:rgba [0 0 0 255, 255 255 255 255] :width 2 :height 1}
          base-params {:paint/uv [0.25 0.5] :paint/lod 0.0 :paint/tint [1.0 1.0 1.0 1.0]}
          res-declared-16f (software/evaluate-visual-pixel
                             rgba16f-shader
                             {:params base-params
                              :textures {:tex/albedo (assoc byte-tex :format :rgba16float)}})
          res-declared-16f-implicit (software/evaluate-visual-pixel
                                      rgba16f-shader
                                      {:params base-params
                                       :textures {:tex/albedo byte-tex}})
          res-runtime-16f (software/evaluate-visual-pixel
                            textured-explicit-lod-def
                            {:params base-params
                             :textures {:tex/albedo (assoc byte-tex :format :rgba16float)}})
          res-runtime-r8 (software/evaluate-visual-pixel
                           textured-explicit-lod-def
                           {:params base-params
                            :textures {:tex/albedo (assoc byte-tex :format :r8unorm)}})
          ;; P1-3 R4: unsupported :format :rgba16float on mip level 1
          res-mip1-16f (software/evaluate-visual-pixel
                         textured-explicit-lod-def
                         {:params base-params
                          :textures {:tex/albedo {:rgba [0 0 0 255, 255 255 255 255]
                                                  :width 2 :height 1
                                                  :levels [{:rgba [0 0 0 255, 255 255 255 255]
                                                            :width 2 :height 1}
                                                           {:rgba [128 128 128 255]
                                                            :width 1 :height 1
                                                            :format :rgba16float}]}}})]
      (is (= :refused (:status res-declared-16f)))
      (is (= :unsupported-texture-format (:reason res-declared-16f)))
      (is (= :refused (:status res-declared-16f-implicit)))
      (is (= :unsupported-texture-format (:reason res-declared-16f-implicit)))
      (is (= :refused (:status res-runtime-16f)))
      (is (= :unsupported-texture-format (:reason res-runtime-16f)))
      (is (= :refused (:status res-runtime-r8)))
      (is (= :unsupported-texture-format (:reason res-runtime-r8)))
      (is (= :refused (:status res-mip1-16f)))
      (is (= :unsupported-texture-format (:reason res-mip1-16f)))))

  (testing "evaluate-visual-compute refuses declared :uniform true parameters supplied via :element-params"
    (let [res-map (software/evaluate-visual-compute
                    visual-advect-def
                    {:count 2
                     :params {:sim/drag 0.03}
                     :element-params {:sim/pv [[1.0 2.0] [3.0 4.0]]
                                      :sim/wind-sample [0.0 0.0]
                                      :sim/dt [0.0 1.0]}})
          res-fn (software/evaluate-visual-compute
                   visual-advect-def
                   {:count 2
                    :params {:sim/drag 0.03}
                    :element-params (fn [i]
                                      {:sim/pv [(double i) 1.0]
                                       :sim/wind-sample 0.0
                                       :sim/dt (double i)})})]
      (is (= :refused (:status res-map)))
      (is (= :uniform-param-cannot-vary (:reason res-map)))
      (is (= :refused (:status res-fn)))
      (is (= :uniform-param-cannot-vary (:reason res-fn))))))


(deftest provenance-preservation-and-parent-verification-p2-4
  (testing "Reusing a prepared program preserves the original Stage-1 :source-derivation and Stage-2 :derivation"
    (let [prep (software/prepare-visual-program heat-ramp-def {:manifest software-manifest})
          eval-res (software/evaluate-visual-pixel prep {:params {:sim/heat 0.5}})]
      (is (= :ok (:status prep)))
      (is (= :ok (:status eval-res)))
      (is (= (:source-derivation prep) (:source-derivation eval-res)))
      (is (= (:derivation prep) (:derivation eval-res)))
      (is (= (world/address heat-ramp-def)
             (get (:source-derivation eval-res) (uast/derivation-keys :source-ast))))))

  (testing "Unverified :parent without :source-derivation or mismatched :parent is refused"
    (let [prep (software/prepare-visual-program heat-ramp-def)
          valid-src (:source-derivation prep)
          valid-parent (world/address valid-src)
          wrong-parent (world/address {:unrelated :record})
          no-src-res (software/prepare-visual-program heat-ramp-def {:parent valid-parent})
          mismatch-res (software/prepare-visual-program
                         heat-ramp-def
                         {:source-derivation valid-src :parent wrong-parent})
          matching-res (software/prepare-visual-program
                         heat-ramp-def
                         {:source-derivation valid-src :parent valid-parent})]
      (is (= :refused (:status no-src-res)))
      (is (= :invalid-derivation (:reason no-src-res)))
      (is (= :refused (:status mismatch-res)))
      (is (= :invalid-derivation (:reason mismatch-res)))
      (is (= :ok (:status matching-res)))
      (is (= valid-parent (get (:derivation matching-res) (uast/derivation-keys :parent))))))

  (testing "P2-4 R3: Direct-EDN Stage-1 record with forged unrelated :source-ast is refused even with matching :parent"
    (let [prep (software/prepare-visual-program heat-ramp-def)
          forged-src (assoc (:source-derivation prep)
                            (uast/derivation-keys :source-ast)
                            (world/address {:forged :unrelated-source}))
          forged-parent (world/address forged-src)
          res-raw (software/prepare-visual-program
                    heat-ramp-def
                    {:source-derivation forged-src
                     :parent forged-parent})
          res-prep (software/evaluate-visual-pixel
                     (assoc prep :source-derivation forged-src)
                     {:params {:sim/heat 0.5}})]
      (is (= :refused (:status res-raw)))
      (is (= :invalid-derivation (:reason res-raw)))
      (is (= :refused (:status res-prep)))
      (is (= :invalid-derivation (:reason res-prep)))))

  (testing "P2-4 R4: Raw definition refuses replacing :source-ast with distinct normalized graph address"
    (let [prep (software/prepare-visual-program heat-ramp-def)
          graph-addr (:graph-addr prep)
          raw-addr (world/address heat-ramp-def)
          swapped-src (assoc (:source-derivation prep)
                             (uast/derivation-keys :source-ast)
                             graph-addr)
          swapped-parent (world/address swapped-src)
          res-raw (software/prepare-visual-program
                    heat-ramp-def
                    {:source-derivation swapped-src
                     :parent swapped-parent})
          res-prep (software/evaluate-visual-pixel
                     (assoc prep :source-derivation swapped-src)
                     {:params {:sim/heat 0.5}})]
      (is (not= raw-addr graph-addr))
      (is (= :refused (:status res-raw)))
      (is (= :invalid-derivation (:reason res-raw)))
      (is (= :refused (:status res-prep)))
      (is (= :invalid-derivation (:reason res-prep)))))

  (testing "P2-4 R4/R5: Preparing an admitted record with :definition-id or uast/definition-key preserves it across evaluation reuse"
    (let [adm (uast/admit heat-ramp-def)
          prep-opt (software/prepare-visual-program adm {:definition-id :probe/other})
          eval-opt (software/evaluate-visual-pixel prep-opt {:params {:sim/heat 0.5}})
          adm-tagged (assoc adm uast/definition-key :probe/other)
          prep-tagged (software/prepare-visual-program adm-tagged)
          eval-tagged (software/evaluate-visual-pixel prep-tagged {:params {:sim/heat 0.5}})]
      (is (= :ok (:status prep-opt)))
      (is (= :ok (:status eval-opt)))
      (is (= (:source-derivation prep-opt) (:source-derivation eval-opt)))
      (is (= (:derivation prep-opt) (:derivation eval-opt)))
      (is (= :ok (:status prep-tagged)))
      (is (= :ok (:status eval-tagged)))
      (is (= (:source-derivation prep-tagged) (:source-derivation eval-tagged)))
      (is (= (:derivation prep-tagged) (:derivation eval-tagged))))))


(deftest exact-simulation-kernel-refusal-and-honest-cpu-backend-p2-5
  (let [initial [1.0 12.0 25.5 -4.0 99.9 20.0 0.05 -15.0]]
    (testing "Unsupported kernel (anything other than :hash/advect) returns :unsupported-kernel"
      (let [res-other (software/run-exact-simulation
                        (assoc-in exact-advect-stage [:kernel :definition] :hash/other)
                        initial
                        {:ticks [{:tick 1 :wind [0.0 0.0 0.0 0.0]}]})
            res-nil (software/run-exact-simulation
                      (dissoc exact-advect-stage :kernel)
                      initial
                      {:ticks []})]
        (is (= :refused (:status res-other)))
        (is (= :unsupported-kernel (:reason res-other)))
        (is (= :refused (:status res-nil)))
        (is (= :unsupported-kernel (:reason res-nil)))))

    (testing "CPU execution never claims :backend :wgpu or :exact-gpu-verified even when GPU capabilities are passed"
      (let [res (software/run-exact-simulation
                  exact-advect-stage
                  initial
                  {:capabilities {:wgpu-available? true :exact-f32-parity? true}
                   :ticks [{:tick 1 :wind [0.5 -0.25 1.0 0.0]}]})]
        (is (= :ok (:status res)))
        (is (= :cpu (:backend res)))
        (is (= :cpu (get-in res [:state :backend])))
        (is (not= :exact-gpu-verified (:backend-selection-reason res)))
        (is (= :software-cpu-runner (:backend-selection-reason res)))))))


(deftest bounded-options-and-overflow-safe-surface-dimensions-p2-6
  (testing "Malformed :prepared-opts {:features 42} returns structured refusal (never IllegalArgumentException)"
    (let [adm (uast/admit heat-ramp-def)
          bad-prep {:status :ok
                    :profile :profile/visual
                    :admitted adm
                    :prepared-opts {:features 42}}
          res-prep (software/evaluate-visual-pixel bad-prep {:params {:sim/heat 0.5}})
          res-direct (software/prepare-visual-program heat-ramp-def {:features 42})]
      (is (= :refused (:status res-prep)))
      (is (= :invalid-options (:reason res-prep)))
      (is (= :refused (:status res-direct)))
      (is (= :invalid-options (:reason res-direct)))))

  (testing "P2-6 R3: Nonfinite numbers in options/:prepared-opts and malformed specialization-key inputs return :invalid-options"
    (let [adm (uast/admit heat-ramp-def)
          nan-prep {:status :ok
                    :profile :profile/visual
                    :admitted adm
                    :prepared-opts {:attribute-signature [##NaN]}}
          inf-prep {:status :ok
                    :profile :profile/visual
                    :admitted adm
                    :prepared-opts {:attribute-signature [##Inf]}}
          unsafe-int-prep {:status :ok
                           :profile :profile/visual
                           :admitted adm
                           :prepared-opts {:attribute-signature [9007199254740992]}}
          r-nan-prep (software/evaluate-visual-pixel nan-prep {:params {:sim/heat 0.5}})
          r-inf-prep (software/evaluate-visual-pixel inf-prep {:params {:sim/heat 0.5}})
          r-nan-direct (software/prepare-visual-program heat-ramp-def {:attribute-signature [##NaN]})
          r-unsafe (software/evaluate-visual-pixel unsafe-int-prep {:params {:sim/heat 0.5}})]
      (is (= :refused (:status r-nan-prep)))
      (is (= :invalid-options (:reason r-nan-prep)))
      (is (= :refused (:status r-inf-prep)))
      (is (= :invalid-options (:reason r-inf-prep)))
      (is (= :refused (:status r-nan-direct)))
      (is (= :invalid-options (:reason r-nan-direct)))
      (is (= :refused (:status r-unsafe)))
      (is (= :invalid-options (:reason r-unsafe)))))

  (testing "Overflow-scale surface dimensions (4294967296 x 4294967296) return structured refusal (never ArithmeticException)"
    (let [res (software/render-visual-surface
                {:shader heat-ramp-def :params {:sim/heat 0.5}}
                {:width 4294967296 :height 4294967296})]
      (is (= :refused (:status res)))
      (is (= :invalid-surface (:reason res))))))


;; =============================================================================
;; 8. JVM-Only Static Layer Isolation Audit
;; =============================================================================

#?(:cljd nil
   :clj
   (defn- direct-requires-of
     [path target]
     (with-open [r (java.io.PushbackReader. (io/reader (io/file path)))]
       (let [[_ _ & clauses] (read {:read-cond :allow :features #{target}} r)]
         (into #{}
               (comp (filter #(and (seq? %) (contains? #{:require :use} (first %))))
                     (mapcat rest)
                     (map #(if (vector? %) (first %) %))
                     (filter symbol?))
               clauses)))))


#?(:cljd nil
   :clj
   (deftest layer-isolation-static-audit
     (doseq [target [:clj :cljs :cljd :jolt]]
       (testing (str "target " (name target))
         (let [shade-reqs (direct-requires-of "src/cljc/yang/postgraphics/shade.cljc" target)
               sw-reqs (direct-requires-of "src/cljc/yang/postgraphics/software.cljc" target)
               raster-reqs (direct-requires-of "src/cljc/dao/postgraphics/raster.cljc" target)]
           (is (empty? (filter #(or (str/starts-with? (str %) "yang.postgraphics.wgpu")
                                    (str/starts-with? (str %) "dao.nao.wgpu")
                                    (str/starts-with? (str %) "dao.postgraphics")
                                    (str/starts-with? (str %) "yin.vm")
                                    (= "yang.wgsl" (str %)))
                               shade-reqs)))
           (is (empty? (filter #(or (str/starts-with? (str %) "yang.postgraphics.wgpu")
                                    (str/starts-with? (str %) "dao.nao.wgpu")
                                    (str/starts-with? (str %) "yin.vm")
                                    (= "yang.wgsl" (str %)))
                               sw-reqs)))
           (is (empty? (filter #(str/starts-with? (str %) "yang.")
                               raster-reqs))))))))
