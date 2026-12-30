(ns yang.postgraphics.wgpu.wgsl6-hooks-and-compute-test
  "Portable 4-runtime test suite (CLJ, CLJS, CLJD, Jolt) for slice wgsl-6
   (docs/design/yang.postgraphics.wgsl.md §7.4, §9, §10 wgsl-6):
   1. Layer 1 semantic paint reference (`dao.postgraphics.world/paint?`) + negative contract.
   2. Custom 2D procedural `:vector/shape` `:fill` hook (`yang.postgraphics.wgpu.draw2d`).
   3. Custom 3D `:material` & `:emissive` hooks (`yang.postgraphics.wgpu.scene`) for
      `:hash/heat-ramp` and `:material/velvet`.
   4. `yang.postgraphics.wgpu.compute/advect-wgsl` migration onto `yang.wgsl` EDN."
  (:require
    [clojure.string :as str]
    [clojure.test :refer [deftest is testing]]
    [dao.nao.wgpu.command :as command]
    [dao.postgraphics.uast :as uast]
    [dao.postgraphics.world :as world]
    [yang.postgraphics.shade :as shade]
    [yang.postgraphics.software :as software]
    [yang.postgraphics.wgpu.compute :as compute]
    [yang.postgraphics.wgpu.draw2d :as draw2d]
    [yang.postgraphics.wgpu.scene :as scene]
    [yang.postgraphics.wgpu.uast :as wgpu-uast]
    [yang.wgsl :as wgsl]))


;; =============================================================================
;; Portable Helpers & Canonical UAST Definitions
;; =============================================================================

(defn- abs-diff
  [a b]
  (let [d (- (double a) (double b))]
    (if (neg? d) (- d) d)))


(defn- vec-near?
  [expected actual tol]
  (and (= (count expected) (count actual))
       (every? true? (map #(<= (abs-diff %1 %2) tol) expected actual))))


(defn- throws-reason?
  [f expected-reason]
  (try
    (f)
    false
    (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) e
      (= expected-reason (:reason (ex-data e))))))


(def ^:private manifest-v1
  (keyword "hash" (str "sha256-" (world/digest {:manifest :wgsl-6-hooks-v1}))))


(def ^:private gradient-fill-def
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


(def ^:private heat-ramp-def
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


(def ^:private velvet-def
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


(def ^:private derivative-fill-def
  {:dao.postgraphics.model/definition :paint/deriv-fill
   :version 1
   :stage :fragment
   :inputs [{:name :paint/uv
             :type [:vec :f32 2]
             :uniform false
             :units :uv
             :domain :geometry}]
   :outputs [{:name :paint/color
              :type [:vec :f32 4]
              :units :color
              :domain :linear-srgb}]
   :constants [{:name :paint/one :type :f32 :value 1.0}]
   :fields []
   :textures []
   :bodies
   {:paint/color
    {:type :combine
     :of [{:type :call :op :dpdx
           :args [{:type :component :of {:type :param :name :paint/uv} :index 0}]}
          {:type :component :of {:type :param :name :paint/uv} :index 1}
          {:type :constant :name :paint/one}
          {:type :constant :name :paint/one}]}}
   :functions {}})


(def ^:private implicit-lod-fill-def
  {:dao.postgraphics.model/definition :paint/implicit-lod
   :version 1
   :stage :fragment
   :inputs [{:name :paint/uv
             :type [:vec :f32 2]
             :uniform false
             :units :uv
             :domain :geometry}]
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
    {:type :sample
     :texture :tex/albedo
     :at {:type :param :name :paint/uv}}}
   :functions {}})


(defn- approve-pin
  [raw-def]
  (let [adm (uast/admit raw-def)]
    [(get-in adm [:key :graph]) manifest-v1]))


(defn- analytical-heat-ramp
  [heat]
  (let [h (max 0.0 (min 1.0 (double heat)))
        cold [0.1 0.2 0.5]
        ember [1.0 0.4 0.1]
        peak [1.0 1.0 0.6]]
    (if (< (double heat) 0.6)
      (let [t (/ h 0.6)]
        (mapv (fn [a b] (+ a (* t (- b a)))) cold ember))
      (let [t (/ (- h 0.6) 0.4)]
        (mapv (fn [a b] (+ a (* t (- b a)))) ember peak)))))


(defn- analytical-velvet-brdf
  [lobes cos-theta normal view roughness sheen]
  (let [lobe-sum (+ (* (nth lobes 0) 1.0)
                    (* (nth lobes 1) cos-theta)
                    (* (nth lobes 2) cos-theta cos-theta)
                    (* (nth lobes 3) cos-theta cos-theta cos-theta))
        norm3 (fn [[x y z]]
                (let [l2 (+ (* x x) (* y y) (* z z))]
                  (if (pos? l2)
                    (let [inv (/ 1.0 (scene/msqrt l2))]
                      [(* x inv) (* y inv) (* z inv)])
                    [x y z])))
        n (norm3 normal)
        v (norm3 view)
        ndotv (max 0.0 (min 1.0 (+ (* (nth n 0) (nth v 0))
                                   (* (nth n 1) (nth v 1))
                                   (* (nth n 2) (nth v 2)))))]
    (* lobe-sum ndotv roughness sheen)))


;; =============================================================================
;; 1. Layer 1 Semantic Paint Reference (dao.postgraphics.world/paint?) & Negative Contract
;; =============================================================================

(deftest layer1-semantic-paint-validation-and-negative-contract-test
  (let [canon-addr (world/address gradient-fill-def)]
    (testing "accepts closed, profile-governed :kind :semantic paint references"
      (is (world/paint? {:kind :semantic
                         :shader :hash/heat-ramp
                         :profile :profile/visual}))
      (is (world/paint? {:kind :semantic
                         :shader canon-addr
                         :profile :profile/visual
                         :inputs {:paint/start-color [1.0 0.0 0.0 1.0]
                                  :paint/end-color [0.0 0.0 1.0 1.0]
                                  :sim/heat 0.5}
                         :space :linear-srgb}))
      (is (world/semantic-paint? {:kind :semantic
                                  :shader :paint/gradient-fill
                                  :profile :profile/visual
                                  :inputs {:material/roughness 0}})))

    (testing "closed key set rejects WGSL, MSDF, atlas, halo, group, binding, GPU handle, and unknown keys"
      (let [base {:kind :semantic
                  :shader :hash/heat-ramp
                  :profile :profile/visual}]
        (doseq [[k v] [[:wgsl "fn main() {}"]
                       [:wgsl-edn [:wgsl/module]]
                       [:msdf true]
                       [:atlas :atlas/font-0]
                       [:halo 2.0]
                       [:group 0]
                       [:binding 1]
                       [:gpu-handle :handle/pipeline-0]
                       [:extra-unknown 42]]]
          (is (not (world/paint? (assoc base k v)))
              (str "must reject forbidden/extra key " k)))))

    (testing "rejects malformed semantic paint fields and smuggled values"
      (doseq [bad [{:kind :semantic :profile :profile/visual}
                   {:kind :semantic :shader :unqualified :profile :profile/visual}
                   {:kind :semantic :shader "fn main(){}" :profile :profile/visual}
                   {:kind :semantic :shader :hash/heat-ramp}
                   {:kind :semantic :shader :hash/heat-ramp :profile :visual}
                   {:kind :semantic :shader :hash/heat-ramp :profile :profile/visual
                    :inputs {:unqualified 1.0}}
                   {:kind :semantic :shader :hash/heat-ramp :profile :profile/visual
                    :inputs {:sim/heat "fn main() {}"}}
                   {:kind :semantic :shader :hash/heat-ramp :profile :profile/visual
                    :inputs {:sim/heat {:wgsl "bad"}}}
                   {:kind :semantic :shader :hash/heat-ramp :profile :profile/visual
                    :inputs {:sim/heat []}}
                   {:kind :semantic :shader :hash/heat-ramp :profile :profile/visual
                    :inputs {:sim/heat ##NaN}}
                   {:kind :semantic :shader :hash/heat-ramp :profile :profile/visual
                    :inputs {:sim/heat ##Inf}}
                   {:kind :semantic :shader :hash/heat-ramp :profile :profile/visual
                    :space "linear-srgb"}]]
        (is (not (world/paint? bad))
            (str "must reject malformed semantic paint: " (pr-str bad)))))

    (testing "existing solid colors and :linear/:radial/:conic gradients remain 100% intact"
      (is (world/paint? [0.2 0.4 0.6 1.0]))
      (is (world/paint? [:encoded :srgb [0.2 0.4 0.6 1.0]]))
      (is (not (world/paint? [0.2 0.4 0.6 1.5])))
      (is (world/paint? {:kind :linear :space :linear-srgb :from [0 0] :to [10 0]
                         :stops [[0 [1 0 0 1]] [1 [0 0 1 1]]]}))
      (is (world/paint? {:kind :radial :space :linear-srgb :center [5 5] :focus [5 5]
                         :radius 10 :stops [[0 [1 0 0 1]] [1 [0 0 1 1]]]}))
      (is (world/paint? {:kind :conic :space :linear-srgb :center [5 5] :start 0
                         :stops [[0 [1 0 0 1]] [1 [0 0 1 1]]]})))

    (testing "Layer 1 world/node-descriptors, node-references, structural-diagnostics, and semantic accept valid semantic paint and refuse forbidden keys"
      (let [valid-node {:id :card
                        :op/kind :vector/shape
                        :shape [:rect [0 0 64 64]]
                        :fill {:kind :semantic
                               :shader :paint/gradient-fill
                               :profile :profile/visual
                               :inputs {:paint/start-color [1 0 0 1]
                                        :paint/end-color [0 0 1 1]}
                               :space :linear-srgb}}
            bad-node (assoc-in valid-node [:fill :wgsl] "fn main() {}")
            base-world {:dao.postgraphics/world :root/semantic-ui
                        :source :root/semantic-ui
                        :frame 1
                        :dao.postgraphics/profile :profile/menu
                        :definitions [:paint/gradient-fill]
                        :clocks {:master :clock/app
                                 :anchor-us 1000
                                 :clock/app {:tick 1 :hz 60}}
                        :space {:id :space/ui :units :dp :origin :top-left :extent [128 128]}}
            w-ok (assoc base-world :roots [valid-node])
            w-bad (assoc base-world :roots [bad-node])
            w-undeclared (assoc base-world :definitions [] :roots [valid-node])
            view {:features #{} :capabilities #{:vector/rich-styling}}
            sem-ok (world/semantic (world/scoped w-ok) view {})
            sem-bad (world/semantic (world/scoped w-bad) view {})
            sem-undeclared (world/semantic (world/scoped w-undeclared) view {})]
        (is (= #{:vector/rich-styling} (world/node-descriptors valid-node)))
        (is (contains? (world/node-references valid-node) :paint/gradient-fill))
        (is (empty? (world/structural-diagnostics w-ok)))
        (is (empty? sem-ok))
        (is (seq sem-bad))
        (is (some #(= :paint-invalid (:reason %)) sem-bad))
        (is (some #(= :definition-undeclared (:reason %)) sem-undeclared))))))


;; =============================================================================
;; 2. Custom 2D Procedural Fill Hook (yang.postgraphics.wgpu.draw2d)
;; =============================================================================

(deftest draw2d-custom-semantic-fill-hook-and-parity-test
  (let [catalog {:paint/gradient-fill gradient-fill-def
                 :hash/heat-ramp heat-ramp-def
                 :paint/deriv-fill derivative-fill-def
                 :paint/implicit-lod implicit-lod-fill-def}
        approvals {:paint/gradient-fill (approve-pin gradient-fill-def)
                   :hash/heat-ramp (approve-pin heat-ramp-def)
                   :paint/deriv-fill (approve-pin derivative-fill-def)
                   :paint/implicit-lod (approve-pin implicit-lod-fill-def)}
        semantic-sink {:sink :wgpu/ui-semantic
                       :features #{:ui/rounded-rect :paint/semantic}
                       :capabilities #{:vector/rich-styling}
                       :output-spaces #{:linear-srgb :srgb}}
        base-ctx {:sink semantic-sink
                  :space :linear-srgb
                  :semantic-shaders catalog
                  :approved-shaders approvals
                  :manifest manifest-v1}
        grad-fill {:kind :semantic
                   :shader :paint/gradient-fill
                   :profile :profile/visual
                   :inputs {:paint/start-color [0.2 0.4 0.8 1.0]
                            :paint/end-color [0.9 0.3 0.1 1.0]}
                   :space :linear-srgb}]
    (testing "lowers 2D procedural gradient fill through wgpu.uast/compile-wgsl to valid dao.nao.wgpu/program"
      (let [res (draw2d/lower-semantic-fill grad-fill base-ctx)]
        (is (= :ok (:status res)))
        (is (= :semantic (:paint-kind res)))
        (is (command/valid? (:program res)))
        (is (= :dao.nao.wgpu/program (get-in res [:program :dao.nao.wgpu/op])))
        ;; Default program-id carries 12-hex content-hash suffix so distinct specializations never collide
        (is (= (keyword "draw2d-semantic"
                        (str "gradient-fill-" (subs (:content-hash res) 0 12)))
               (get-in res [:program :dao.nao.wgpu/id])))
        (let [res-srgb (draw2d/lower-semantic-fill grad-fill (assoc base-ctx :output-transfer :srgb-unorm))]
          (is (= :ok (:status res-srgb)))
          (is (not= (get-in res [:program :dao.nao.wgpu/id])
                    (get-in res-srgb [:program :dao.nao.wgpu/id]))))
        ;; Two vec4<f32> uniform inputs -> 32 bytes packed
        (is (= 32 (get-in res [:uniforms :size])))
        (is (= 32 (count (get-in res [:uniforms :bytes]))))
        (is (= (wgpu-uast/pack-uniforms (:layout res) (:inputs grad-fill))
               (:uniforms res)))
        (is (not (str/includes? (:wgsl res) "pow(")))
        (is (uast/derivation-record? (:derivation res)))

        ;; Software pixel parity within v11 §9 SDR parity bounds
        (doseq [u [0.0 0.25 0.5 0.75 1.0]]
          (let [ev (draw2d/evaluate-semantic-fill-pixel res {:params {:paint/uv [u 0.5]}})
                expected (mapv (fn [a b] (+ a (* u (- b a))))
                               [0.2 0.4 0.8 1.0] [0.9 0.3 0.1 1.0])
                actual (get-in ev [:outputs :paint/color])]
            (is (= :ok (:status ev)))
            (is (vec-near? expected actual 1.0e-5)
                (str "2D procedural fill parity at u=" u))))))

    (testing "integrates cleanly into draw2d/lower-ui-node for :vector/shape with :kind :semantic :fill"
      (let [node {:id :proc-rect
                  :op/kind :vector/shape
                  :shape [:rect [10 20 80 40]]
                  :fill grad-fill}
            lowered (draw2d/lower-ui-node node base-ctx)
            fill-pass (first (:passes lowered))]
        (is (= :ok (:status lowered)))
        (is (= :fill (:phase fill-pass)))
        (is (= :semantic (:paint-kind fill-pass)))
        (is (command/valid? (:program fill-pass)))
        (is (seq (:vertices fill-pass)))))

    (testing "2D procedural heat-ramp fill matches software/render-visual-surface in linear and srgb-unorm"
      (let [heat-fill {:kind :semantic
                       :shader :hash/heat-ramp
                       :profile :profile/visual
                       :space :linear-srgb}
            res-srgb (draw2d/lower-semantic-fill heat-fill (assoc base-ctx :output-transfer :srgb-unorm))
            surf (software/render-visual-surface
                   [{:shader heat-ramp-def
                     :output :material/radiance
                     :params (fn [{:keys [u]}] {:sim/heat u})}]
                   {:width 4
                    :height 1
                    :output-transfer :srgb-unorm
                    :alpha-mode :straight
                    :manifest manifest-v1
                    :approved (get approvals :hash/heat-ramp)})]
        (is (= :ok (:status res-srgb)))
        (is (command/valid? (:program res-srgb)))
        (is (not (str/includes? (:wgsl res-srgb) "pow(")))
        (is (= :ok (:status surf)))
        (doseq [x (range 4)]
          (let [u (/ (+ (double x) 0.5) 4.0)
                px-ev (draw2d/evaluate-semantic-fill-pixel
                        res-srgb
                        {:params {:sim/heat u}
                         :output-transfer :srgb-unorm
                         :apply-output-transfer? true})
                expected-rgb (shade/output-rgb (analytical-heat-ramp u) :srgb-unorm)
                surf-rgb (subvec (nth (:pixels surf) x) 0 3)
                ev-rgb (get-in px-ev [:outputs :material/radiance])]
            (is (= :ok (:status px-ev)))
            (is (vec-near? expected-rgb ev-rgb (/ 1.0 255.0)))
            (is (vec-near? surf-rgb ev-rgb 1.0e-5))))))

    (testing "clean refusals for unknown, untrusted, unapproved, wrong-profile, derivative, and uncovered shaders"
      ;; Unknown shader
      (let [r (draw2d/lower-semantic-fill (assoc grad-fill :shader :paint/missing) base-ctx)]
        (is (= :refused (:status r)))
        (is (= :unsupported-paint (:reason r))))

      ;; Untrusted raw WGSL / yang.wgsl EDN / peer {:status :admitted} in catalog
      (doseq [bad-def ["fn main() -> @location(0) vec4<f32> { return vec4<f32>(1.0); }"
                       [:wgsl/module]
                       (uast/admit gradient-fill-def)
                       {:wgsl "fn main() {}"}]]
        (let [r (draw2d/lower-semantic-fill
                  grad-fill
                  (assoc base-ctx :semantic-shaders {:paint/gradient-fill bad-def}))]
          (is (= :refused (:status r)))
          (is (= :untrusted-shader (:reason r)))))

      ;; Unapproved specialization
      (let [r (draw2d/lower-semantic-fill grad-fill (dissoc base-ctx :approved-shaders))]
        (is (= :refused (:status r)))
        (is (= :unapproved-specialization (:reason r))))

      ;; Unsupported profile (:profile/exact-f32)
      (let [r (draw2d/lower-semantic-fill (assoc grad-fill :profile :profile/exact-f32) base-ctx)]
        (is (= :refused (:status r)))
        (is (= :unsupported-profile (:reason r))))

      ;; Derivative-bearing & implicit-LOD shaders refused with :unsupported-coverage
      (doseq [sid [:paint/deriv-fill :paint/implicit-lod]]
        (let [r (draw2d/lower-semantic-fill {:kind :semantic :shader sid :profile :profile/visual}
                                            base-ctx)]
          (is (= :refused (:status r)))
          (is (= :unsupported-coverage (:reason r)))
          (is (= :derivative-unevaluable (get-in r [:detail :cause])))))

      ;; Sink without :paint/semantic refused cleanly in both lower-semantic-fill and lower-ui-node
      (let [legacy-sink {:sink :wgpu/ui-legacy
                         :features #{:ui/rounded-rect}
                         :capabilities #{:vector/rich-styling}
                         :output-spaces #{:linear-srgb}}
            r-direct (draw2d/lower-semantic-fill grad-fill (assoc base-ctx :sink legacy-sink))
            r-node (draw2d/lower-ui-node {:id :n :op/kind :vector/shape
                                          :shape [:rect [0 0 20 20]] :fill grad-fill}
                                         (assoc base-ctx :sink legacy-sink))]
        (is (= :refused (:status r-direct)))
        (is (= :unsupported-coverage (:reason r-direct)))
        (is (= :refused (:status r-node)))
        (is (= :effect-unsupported (:reason r-node))))

      ;; Malformed semantic paint with :wgsl key refuses :unsupported-paint BEFORE coverage
      (let [bad-node {:id :bad :op/kind :vector/shape
                      :shape [:rect [0 0 20 20]]
                      :fill (assoc grad-fill :wgsl "fn bad(){}")}
            r (draw2d/lower-ui-node bad-node {:sink {:sink :wgpu/min :features #{} :output-spaces #{:linear-srgb}}})]
        (is (= :refused (:status r)))
        (is (= :unsupported-paint (:reason r))))

      ;; Missing required uniform input in :inputs
      (let [r (draw2d/lower-semantic-fill (assoc grad-fill :inputs {:paint/start-color [1 0 0 1]})
                                          base-ctx)]
        (is (= :refused (:status r)))
        (is (= :input-missing (:reason r))))

      ;; P2-2: semantic fill with node :opacity < 1.0 refuses cleanly instead of baking into unused vertex color
      (let [opacity-sink {:sink :wgpu/ui-semantic-iso
                          :features #{:ui/rounded-rect :paint/semantic :ui/isolation}
                          :capabilities #{:vector/rich-styling}
                          :output-spaces #{:linear-srgb}}
            r-op (draw2d/lower-ui-node {:id :semi-op
                                        :op/kind :vector/shape
                                        :shape [:rect [0 0 20 20]]
                                        :opacity 0.5
                                        :fill grad-fill}
                                       (assoc base-ctx :sink opacity-sink))]
        (is (= :refused (:status r-op)))
        (is (= :unsupported-coverage (:reason r-op)))
        (is (= :semantic-fill-opacity-unsupported (get-in r-op [:detail :cause])))
        (is (= 0.5 (get-in r-op [:detail :opacity]))))

      ;; P3-6: semantic paint map as :stroke (or stroke :color) refuses :unsupported-stroke
      (let [r-stroke (draw2d/lower-ui-node {:id :bad-stroke
                                            :op/kind :vector/shape
                                            :shape [:rect [0 0 20 20]]
                                            :stroke grad-fill}
                                           base-ctx)
            r-stroke-color (draw2d/lower-ui-node {:id :bad-stroke-color
                                                  :op/kind :vector/shape
                                                  :shape [:rect [0 0 20 20]]
                                                  :stroke {:width 2 :color grad-fill}}
                                                 base-ctx)]
        (is (= :refused (:status r-stroke)))
        (is (= :unsupported-stroke (:reason r-stroke)))
        (is (= :refused (:status r-stroke-color)))
        (is (= :unsupported-stroke (:reason r-stroke-color))))

      ;; P3-8: evaluate-semantic-fill-pixel uses {:cause :software-program-unavailable}
      (let [r-nosw (draw2d/evaluate-semantic-fill-pixel {:inputs {}} {:params {}})]
        (is (= :refused (:status r-nosw)))
        (is (= :unsupported-coverage (:reason r-nosw)))
        (is (= :software-program-unavailable (get-in r-nosw [:detail :cause])))))))


;; =============================================================================
;; 3. Custom 3D Material & Emissive Hooks (yang.postgraphics.wgpu.scene)
;; =============================================================================

(deftest scene-3d-heat-ramp-and-velvet-hooks-test
  (let [catalog {:hash/heat-ramp heat-ramp-def
                 :material/velvet velvet-def
                 :paint/deriv-fill derivative-fill-def
                 :paint/implicit-lod implicit-lod-fill-def}
        approvals {:hash/heat-ramp (approve-pin heat-ramp-def)
                   :material/velvet (approve-pin velvet-def)
                   :paint/deriv-fill (approve-pin derivative-fill-def)
                   :paint/implicit-lod (approve-pin implicit-lod-fill-def)}
        scene-sink {:sink :wgpu/scene-3d
                    :features #{:material/custom :material/sheen :material/emissive}
                    :capabilities #{:scene/multilayer-pbr}
                    :output-spaces #{:linear-srgb}}
        base-ctx {:sink scene-sink
                  :semantic-shaders catalog
                  :approved-shaders approvals
                  :manifest manifest-v1}]
    (testing ":hash/heat-ramp emissive hook compiles to valid dao.nao.wgpu/program and matches software parity"
      (let [em-spec {:definition :hash/heat-ramp :inputs {:sim/heat 0.5}}
            res (scene/lower-semantic-emissive em-spec base-ctx)
            res-srgb (scene/lower-semantic-emissive em-spec (assoc base-ctx :output-transfer :srgb-unorm))]
        (is (= :ok (:status res)))
        (is (= :emissive (:role res)))
        (is (command/valid? (:program res)))
        (is (= (keyword "scene-emissive"
                        (str "heat-ramp-" (subs (:content-hash res) 0 12)))
               (get-in res [:program :dao.nao.wgpu/id])))
        (is (= :ok (:status res-srgb)))
        (is (not= (get-in res [:program :dao.nao.wgpu/id])
                  (get-in res-srgb [:program :dao.nao.wgpu/id])))
        (is (= 0 (get-in res [:uniforms :size])))
        (is (not (str/includes? (:wgsl res) "pow(")))
        (is (uast/derivation-record? (:derivation res)))

        (doseq [h [0.0 0.3 0.6 0.8 1.0]]
          (let [ev (scene/evaluate-semantic-material-pixel res {:params {:sim/heat h}})
                expected (analytical-heat-ramp h)
                actual (get-in ev [:outputs :material/radiance])]
            (is (= :ok (:status ev)))
            (is (vec-near? expected actual 1.0e-5)
                (str "heat-ramp parity at heat=" h))))))

    (testing ":material/velvet material hook (with combined :hash/heat-ramp :emissive) lowers, packs uniforms, and matches software parity"
      (let [mat {:model :material/velvet
                 :roughness 0.5
                 :sheen 1.2
                 :emissive {:definition :hash/heat-ramp :inputs {:sim/heat 0.5}}}
            res (scene/lower-semantic-material mat base-ctx)
            members (get-in res [:layout :uniforms :members])
            lobes [0.1 0.2 0.3 0.4]]
        (is (= :ok (:status res)))
        (is (= :material (:role res)))
        (is (= (keyword "scene-material"
                        (str "velvet-" (subs (:content-hash res) 0 12)))
               (get-in res [:program :dao.nao.wgpu/id])))
        (is (= 2 (count (:commands res))))
        (is (every? command/valid? (:commands res)))
        (is (= :emissive (get-in res [:emissive :role])))
        ;; Uniform layout: :material/roughness @ 0 (4B), :material/sheen @ 4 (4B), total 8B
        (is (= 8 (get-in res [:uniforms :size])))
        (is (= [[:material/roughness 0 4] [:material/sheen 4 4]]
               (mapv (juxt :name :offset :size) members)))
        (is (= (wgpu-uast/pack-uniforms (:layout res) {:material/roughness 0.5 :material/sheen 1.2})
               (:uniforms res)))
        ;; Storage field binding [0 1] for :field/velvet-lobes
        (is (str/includes? (:wgsl res) "var<storage, read> field_0_field_velvet_lobes: array<f32, 4>;"))
        (is (some #(and (= [0 1] (first %)) (= :read-only-storage (second %)))
                  (get-in res [:program :dao.nao.wgpu/bindings])))

        ;; Software BRDF parity (including zero-normal guard)
        (let [ev1 (scene/evaluate-semantic-material-pixel
                    res
                    {:params {:material/cos-theta 0.75
                              :material/normal [0.0 0.0 2.0]
                              :material/view [0.0 0.6 0.8]}
                     :fields {:field/velvet-lobes lobes}})
              exp1 (analytical-velvet-brdf lobes 0.75 [0.0 0.0 2.0] [0.0 0.6 0.8] 0.5 1.2)
              ev-zero (scene/evaluate-semantic-material-pixel
                        res
                        {:params {:material/cos-theta 0.75
                                  :material/normal [0.0 0.0 0.0]
                                  :material/view [0.0 0.6 0.8]}
                         :fields {:field/velvet-lobes lobes}})]
          (is (= :ok (:status ev1)))
          (is (<= (abs-diff exp1 (get-in ev1 [:outputs :material/brdf])) 1.0e-5))
          (is (= :ok (:status ev-zero)))
          (is (<= (abs-diff 0.0 (get-in ev-zero [:outputs :material/brdf])) 1.0e-6)))))

    (testing "clean refusals for unapproved, unknown, untrusted, wrong-profile, derivative, uncovered, and out-of-range inputs"
      ;; Unapproved
      (let [r (scene/lower-semantic-emissive {:definition :hash/heat-ramp :inputs {}}
                                             (dissoc base-ctx :approved-shaders))]
        (is (= :refused (:status r)))
        (is (= :unapproved-specialization (:reason r))))

      ;; Unknown shader
      (let [r (scene/lower-semantic-material {:model :material/missing} base-ctx)]
        (is (= :refused (:status r)))
        (is (= :unknown-shader (:reason r))))

      ;; Untrusted WGSL / yang.wgsl EDN / pre-admitted record / smuggled keys on material
      (doseq [bad-def ["fn main() {}" [:wgsl/module] (uast/admit velvet-def)]]
        (let [r (scene/lower-semantic-material
                  {:model :material/velvet :roughness 0.5 :sheen 1.2}
                  (assoc base-ctx :semantic-shaders {:material/velvet bad-def}))]
          (is (= :refused (:status r)))
          (is (= :untrusted-shader (:reason r)))))

      (let [r (scene/lower-semantic-material {:model :material/velvet :wgsl "fn x(){}"} base-ctx)]
        (is (= :refused (:status r)))
        (is (= :untrusted-shader (:reason r))))

      ;; Unsupported profile
      (let [r (scene/lower-semantic-emissive {:definition :hash/heat-ramp :inputs {}}
                                             (assoc base-ctx :profile :profile/exact-f32))]
        (is (= :refused (:status r)))
        (is (= :unsupported-profile (:reason r))))

      ;; Derivative-bearing / implicit-LOD shader refused
      (doseq [sid [:paint/deriv-fill :paint/implicit-lod]]
        (let [r (scene/lower-semantic-emissive {:definition sid :inputs {}} base-ctx)]
          (is (= :refused (:status r)))
          (is (= :unsupported-coverage (:reason r)))
          (is (= :derivative-unevaluable (get-in r [:detail :cause])))))

      ;; Unsupported sink coverage (missing :material/emissive or :material/custom or :scene/multilayer-pbr)
      (let [no-em-sink {:sink :wgpu/basic :features #{:material/custom} :capabilities #{}}
            r-em (scene/lower-semantic-emissive {:definition :hash/heat-ramp :inputs {}}
                                                (assoc base-ctx :sink no-em-sink))
            no-custom-sink {:sink :wgpu/basic :features #{:material/emissive} :capabilities #{:scene/multilayer-pbr}}
            r-mat (scene/lower-semantic-material {:model :material/velvet :roughness 0.5 :sheen 1.2}
                                                 (assoc base-ctx :sink no-custom-sink))]
        (is (= :refused (:status r-em)))
        (is (= :unsupported-coverage (:reason r-em)))
        (is (= :refused (:status r-mat)))
        (is (= :unsupported-coverage (:reason r-mat))))

      ;; Out-of-range uniform parameter (:roughness > 1.0) & missing required uniform (:sheen)
      (let [r-oor (scene/lower-semantic-material {:model :material/velvet :roughness 1.5 :sheen 1.0}
                                                 base-ctx)
            r-miss (scene/lower-semantic-material {:model :material/velvet :roughness 0.5}
                                                  base-ctx)]
        (is (= :refused (:status r-oor)))
        (is (= :param-out-of-range (:reason r-oor)))
        (is (= :refused (:status r-miss)))
        (is (= :input-missing (:reason r-miss))))

      ;; P2-1: unresolved non-numeric field binding in :inputs refuses cleanly instead of silently dropping
      (let [r-em-field (scene/lower-semantic-emissive {:definition :hash/heat-ramp
                                                       :inputs {:sim/heat :field/heat}}
                                                      base-ctx)
            r-mat-field (scene/lower-semantic-material {:model :material/velvet
                                                        :roughness 0.5
                                                        :sheen 1.2
                                                        :inputs {:material/normal :field/normals}}
                                                       base-ctx)]
        (is (= :refused (:status r-em-field)))
        (is (= :unsupported-coverage (:reason r-em-field)))
        (is (= :unresolved-field-binding (get-in r-em-field [:detail :cause])))
        (is (= :sim/heat (get-in r-em-field [:detail :input])))
        (is (= :field/heat (get-in r-em-field [:detail :binding])))
        (is (= :refused (:status r-mat-field)))
        (is (= :unsupported-coverage (:reason r-mat-field)))
        (is (= :unresolved-field-binding (get-in r-mat-field [:detail :cause])))
        (is (= :material/normal (get-in r-mat-field [:detail :input])))
        (is (= :field/normals (get-in r-mat-field [:detail :binding])))))))


;; =============================================================================
;; 4. compute.cljc advect-wgsl Migration onto yang.wgsl EDN
;; =============================================================================

(def ^:private pinned-advect-hashes
  "Pinned cross-runtime SHA-256 content-hash digests for compute/advect-wgsl
   emitted via yang.wgsl/emit across CLJ, CLJS, CLJD, and Jolt."
  {32  "375b5905f0145040992ae9746f84db765ece65936b2089c2214e122c14e42173"
   64  "30c8252b1949e4152044c0301244e88aeb523bd473993a71b987254f69e292fe"
   128 "32f3fd7c34fccf5f184666b13c1ff8880f48dbe3782668ff57560af83b210785"
   256 "2d0f751387efb490dbfb95a9d33da695bdc3ae2f34bd5e0e6cacdb41156e354c"})


(deftest compute-advect-wgsl-yang-wgsl-migration-test
  (testing "advect-wgsl-module emits valid closed v1 yang.wgsl EDN with pinned cross-runtime hashes"
    (is (= (compute/advect-wgsl-module) (compute/advect-wgsl-module 64)))
    (is (= (compute/advect-wgsl) (compute/advect-wgsl 64)))
    (doseq [[ws expected-hash] pinned-advect-hashes]
      (let [mod-edn (compute/advect-wgsl-module ws)
            emitted (wgsl/emit mod-edn)
            wgsl-str (compute/advect-wgsl ws)]
        (is (= :wgsl/module (first mod-edn)))
        (is (= :ok (:status emitted)))
        (is (= (:wgsl emitted) wgsl-str))
        (is (= expected-hash (:content-hash emitted))
            (str "pinned SHA-256 mismatch for workgroup-size " ws))
        (is (= expected-hash (wgsl/content-hash wgsl-str)))
        (is (str/includes? wgsl-str (str "@compute @workgroup_size(" ws ", 1, 1)")))
        (is (= [{:name :main :stage :compute :workgroup-size [ws 1 1]}]
               (:entry-points emitted))))))

  (testing "emitted bindings and compile-program preserve exact ABI [0 0]..[0 3] and pass command/valid?"
    (let [emitted (wgsl/emit (compute/advect-wgsl-module 64))
          wgsl-str (:wgsl emitted)
          prog (compute/compile-program {:epoch 1
                                         :request [1 0]
                                         :id :prog/advect
                                         :wgsl wgsl-str})]
      (is (= [[0 0 :src_field :storage]
              [0 1 :dst_field :storage]
              [0 2 :params :uniform]
              [0 3 :wind_field :storage]]
             (mapv (juxt :group :binding :name :space) (:bindings emitted))))
      (is (= [[[0 0] :read-only-storage #{:compute} {}]
              [[0 1] :storage #{:compute} {}]
              [[0 2] :uniform #{:compute} {}]
              [[0 3] :read-only-storage #{:compute} {}]]
             compute/advect-bindings))
      (is (command/valid? prog))
      ;; Verify fixed operation order & wrap_f32 bounded 64-iteration loop
      (doseq [token ["struct Params"
                     "dt: f32,"
                     "drag: f32,"
                     "wind: f32,"
                     "count: u32,"
                     "boundary_mode: u32,"
                     "wind_mode: u32,"
                     "bound_lo: f32,"
                     "bound_hi: f32,"
                     "fn wrap_f32(x: f32, lo: f32, hi: f32) -> f32"
                     "for (var guard: u32 = 0u; guard < 64u; guard = guard + 1u)"
                     "if (params.wind_mode != 0u)"
                     "let drag_factor = 1.0 - params.drag * params.dt;"
                     "let v_damped = pv.y * drag_factor;"
                     "let v_next = v_damped + w * params.dt;"
                     "let p_raw = pv.x + v_next * params.dt;"
                     "dst_field[i] = vec2<f32>(p_next, v_next);"]]
        (is (str/includes? wgsl-str token) (str "missing WGSL token: " token)))))

  (testing "rejects invalid workgroup sizes (0, -1, 257, non-integers)"
    (doseq [bad [0 -1 257 64.5 "64" nil]]
      (is (throws-reason? #(compute/advect-wgsl-module bad) :invalid-workgroup-size)
          (str "advect-wgsl-module must reject " (pr-str bad)))
      (is (throws-reason? #(compute/advect-wgsl bad) :invalid-workgroup-size)
          (str "advect-wgsl must reject " (pr-str bad))))))


;; =============================================================================
;; 5. Static Audits (JVM): Zero Raw WGSL Templates in compute.cljc & Clean Layer 1 world.cljc
;; =============================================================================

#?(:cljd nil
   :clj
   (deftest compute-and-world-static-negative-contract-audit-test
     (let [strip-doc (fn [form]
                       (cond
                         (and (seq? form)
                              (contains? #{'def 'defonce} (first form))
                              (= 4 (count form))
                              (string? (nth form 2)))
                         (list (first form) (second form) (nth form 3))

                         (and (seq? form)
                              (contains? #{'defn 'defn-} (first form))
                              (>= (count form) 4)
                              (string? (nth form 2)))
                         (concat (list (first form) (second form)) (drop 3 form))

                         :else form))
           wgsl-snippet? (fn [s]
                           (and (string? s)
                                (some #(str/includes? s %)
                                      ["fn " "struct " "@group(" "@binding("
                                       "@compute" "@workgroup_size" "var<"
                                       "vec2<f32>" "vec3<u32>" "return " "let "])))]
       (testing "compute.cljc has zero (str ...) WGSL templates, zero raw WGSL strings, and zero syntax-quote"
         (let [forms (binding [*read-eval* false]
                       (read-string {:read-cond :allow :features #{:clj}}
                                    (str "[" (slurp "src/cljc/yang/postgraphics/wgpu/compute.cljc") "]")))
               str-calls (filter #(and (seq? %) (= 'str (first %)))
                                 (tree-seq coll? seq forms))
               qualified-core-syms (filter #(and (symbol? %) (= "clojure.core" (namespace %)))
                                           (tree-seq coll? seq forms))
               code-strings (filter string? (tree-seq coll? seq (map strip-doc forms)))]
           (is (empty? str-calls) "zero (str ...) calls in compute.cljc")
           (is (empty? (filter wgsl-snippet? code-strings))
               "zero raw WGSL string literals in compute.cljc")
           (is (empty? qualified-core-syms)
               "zero syntax-quote expansions in compute.cljc")))

       (testing "Layer 1 world.cljc imports zero yang.* or dao.nao.* namespaces and keeps semantic-paint-keys clean"
         (let [forms (binding [*read-eval* false]
                       (read-string {:read-cond :allow :features #{:clj}}
                                    (str "[" (slurp "src/cljc/dao/postgraphics/world.cljc") "]")))
               ns-form (first forms)
               req-clause (first (filter #(and (seq? %) (= :require (first %))) ns-form))
               reqs (set (keep #(when (vector? %) (str (first %))) (rest req-clause)))]
           (is (empty? (filter #(or (str/starts-with? % "yang.")
                                    (str/starts-with? % "dao.nao."))
                               reqs))
               "Layer 1 world.cljc must never require yang.* or dao.nao.*")
           (is (= #{:kind :shader :profile :inputs :space} world/semantic-paint-keys)))))))
