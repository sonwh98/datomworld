(ns daostar-demo.gpu
  (:require [dao.host.bytes :as bytes]
            [dao.jing :as jing]
            [dao.nao.wgpu.custodian :as custody]
            [dao.nao.wgpu.mock :as mock]
            [dao.nao.wgpu.schema :as schema]
            [dao.nao.wgpu.word :as word]
            [daostar-demo.scene :as scene :refer [require!]]
            [daostar-demo.software-terminal :as software]
            [yang.postgraphics.catalog :as catalog]
            [yang.postgraphics.wgpu :as wgpu]
            [yang.postgraphics.wgpu.composer :as composer])
  (:import [java.nio ByteBuffer ByteOrder]))


(def epoch 1)
(def surface :surface/demo)
(def slot 1)
(def generation 1)
(def binding-id [1 0])
(def stride 256)
(def correlations (juxt :epoch :request :surface :generation))
(def request {:yang.frontend/id :yang.postgraphics/wgpu})


(def caps
  {:address (jing/segment-key [:fixture :rgba8unorm scene/width scene/height])
   :features #{} :limits {:side scene/width}})


(def base-shader
  (wgpu/module-record
    :shader
    (str "struct V { @builtin(position) p:vec4f, @location(0) uv:vec2f, @location(1) c:vec4f };\n"
         "@group(0) @binding(0) var tex:texture_2d<f32>;\n"
         "@group(0) @binding(1) var texSampler:sampler;\n"
         "@vertex fn vertex(@location(0) p:vec2f, @location(1) uv:vec2f, @location(2) c:vec4f) -> V {\n"
         "  return V(vec4f(p / vec2f(" (/ scene/width 2) ".0, " (/ scene/height 2) ".0) - vec2f(1.0), 0.0, 1.0), uv, c); }\n"
         "@fragment fn pixel(v:V) -> @location(0) vec4f { return v.c * textureSample(tex, texSampler, v.uv); }\n")))


(defn- batch
  [m surface generation definitions commands]
  {schema/version-key 1 :epoch epoch :queue 0
   :request (word/add (get-in m [:custody :last-request]) word/one)
   :surface surface :generation generation
   :definitions definitions :passes [] :commands commands :blobs []})


(defn- round-trip
  [batch]
  (let [wire (schema/encode batch)
        decoded (schema/decode wire)]
    (require! (java.util.Arrays/equals ^bytes wire ^bytes (schema/encode decoded))
              "NWGP round-trip changed bytes" {:request (:request batch)})
    [wire decoded]))


(defn- checked-execute
  [m b opts expected]
  (let [[_ decoded] (round-trip b)
        [next trace] (mock/execute m decoded opts)
        replies (filter :facts trace)]
    (require! (and (seq replies) (every? #(= (correlations b) (correlations %)) replies)
                   (some #(= expected (first %)) (mapcat :facts replies))
                   (not-any? #(#{:rejected :acceptance-unknown} (first %)) (mapcat :facts replies)))
              "Mock did not return correlated success" {:trace trace :expected expected})
    [next (vec replies)]))


(defn open
  []
  (let [m (mock/open epoch {:surface-bindings {binding-id {:backings 2 :milestone :native-present-return}}})
        [m _] (checked-execute m (batch m slot generation [] [[:attach-surface binding-id]]) {} :acknowledged)
        [m _] (checked-execute m (batch m slot generation []
                                        [[:configure scene/width scene/height :rgba8unorm 16 :opaque :linear]])
                               {} :acknowledged)
        manifest (catalog/manifest (:yang.frontend/id request))
        support (:yang.frontend/support-profile manifest)
        lowering (:yang.frontend/lowering-profile manifest)
        profiles {support {:required #{} :limits {:side scene/width}}
                  lowering {:contributors [{:module :demo/siblings :export :demo/lower
                                            :signature :demo/visual-v1 :dependencies []}]}}
        modules {:demo/siblings {:exports {:demo/lower {:signature :demo/visual-v1 :role :lower :dependencies []}}}}
        closure {:address (jing/segment-key [profiles modules (nth base-shader 2)])
                 :profiles profiles :modules modules}
        target (catalog/select (catalog/install) request closure caps)]
    (require! (= :ok (:status target)) "GPU catalog selection failed" target)
    {:mock m :composer (composer/open epoch) :target target :closure closure}))


(defn- pack-vertices
  [vertices]
  (let [buffer (doto (ByteBuffer/allocate (* 48 (count vertices))) (.order ByteOrder/LITTLE_ENDIAN))]
    (doseq [v vertices x v] (.putFloat buffer (float x)))
    (bytes/to-vector (.array buffer))))


(defn- draw-data
  [i {:keys [asset vertices]}]
  (let [{:keys [width height rgba]} (get @scene/textures asset)
        texture (keyword (str "texture-" i))
        view (keyword (str "view-" i))
        group (keyword (str "group-" i))
        vertex (keyword (str "vertices-" i))
        blob (pack-vertices vertices)
        size (word/from-number (count blob))
        pitch (* 256 (quot (+ (* 4 width) 255) 256))
        texture-blob (vec (mapcat #(into (vec %) (repeat (- pitch (* 4 width)) 0))
                                  (partition (* 4 width) rgba)))]
    {:definitions [[:texture texture width height 1 1 1 :rgba8unorm 6]
                   [:view view texture :2d :all 0 1 0 1]
                   [:bind-group group :bindings [[0 :texture view] [1 :sampler :linear]]]
                   [:buffer vertex size 10]]
     :blobs [texture-blob blob]
     :uploads [[:write-texture texture 0 0 0 0 :all width height 1 pitch height [0 (count texture-blob)]]
               [:write-buffer vertex [0 0] [0 (count blob)]]]
     :draw [[:set-bind-group 0 group []] [:set-vertex-buffer 0 vertex [0 0] size]
            [:draw (count vertices) 1 0 0]]}))


(defn- fragment
  [segments]
  (let [draws (mapv draw-data (range) segments)
        blend [:add :src-alpha :one-minus-src-alpha :add :one :one-minus-src-alpha]]
    {:segment :paint
     :definitions (into [base-shader
                         [:bind-group-layout :bindings [[0 2 :texture :float :2d false] [1 2 :sampler :filtering]]]
                         [:pipeline-layout :layout [:bindings]]
                         [:vertex-layout :vertex [48 0] :vertex
                          [[0 [0 0] :float32x2] [1 [12 0] :float32x2] [2 [32 0] :float32x4]]]
                         [:sampler :linear :clamp-to-edge :clamp-to-edge :clamp-to-edge :linear :linear :nearest 0.0 0.0 nil]
                         [:render-pipeline :pipeline :layout (vec (repeat 32 0)) :shader "vertex" [] [:vertex]
                          [:shader "pixel" [] [[:rgba8unorm 15 blend]]]
                          :triangle-list nil :ccw :none nil 1 4294967295 false]
                         [:texture :offscreen scene/width scene/height 1 1 1 :rgba8unorm 17]
                         [:view :offscreen-view :offscreen :2d :all 0 1 0 1]]
                        (mapcat :definitions draws))
     :passes [[:render-pass 1 [[[:view :offscreen-view] :clear :store scene/clear nil]] nil]
              [:render-pass 2 [[[:surface] :clear :store scene/clear nil]] nil]]
     :commands (vec (concat (mapcat :uploads draws)
                            [[:begin-render-pass 1] [:set-pipeline :pipeline]]
                            (mapcat :draw draws)
                            [[:end-pass] [:begin-render-pass 2] [:end-pass]]))
     :blobs (vec (mapcat :blobs draws))}))


(defn- preallocate
  [m definitions]
  (reduce (fn [[m resources] definition]
            (let [plan (composer/link (assoc (:custody m) :resources resources)
                                      {:epoch epoch :definitions [definition]})
                  [_ batch] (:event plan)
                  [m _] (checked-execute m batch {} :acknowledged)
                  id (get-in plan [:resources :ids (second definition)])
                  [m output] (mock/event m [:track-revision id word/zero])]
              (require! (nil? output) "Revision registration failed" {:output output})
              [m (:resources plan)]))
          [m nil] definitions))


(defn- latch
  [{:keys [composer closure]} value addr pos]
  (let [revision (:frame value)
        cutoff (* 10000 revision)
        predicted (+ cutoff 8333)
        token [:credit revision]
        target {:surface surface :generation generation :epoch epoch
                :capabilities (:address caps) :coordinate-space-id :space/gui}
        snapshots (merge {:world pos} (zipmap [:surface :observation :artifacts :telemetry] (repeat revision)))
        inputs [[:world pos (assoc value :at-us [cutoff 0])]
                [:surface revision target]
                [:grant revision (assoc target :token token :expires-us [predicted 0])]
                [:telemetry revision target]
                [:observation revision {:address (jing/segment-key [addr :orthographic])
                                        :dao.postgraphics/world addr}]
                [:artifacts revision {:source addr :profile (:dao.postgraphics/profile value)
                                      :capabilities (:address caps) :output (:address closure)}]
                [:tracking revision {:coordinate-space-id :space/gui :pose :pose/fixed
                                     :sample-us [cutoff 0] :valid? true}]
                [:cadence revision {:tails snapshots :token token :expected [:gpu]
                                    :slots [[:gpu :paint]] :cutoff-us [cutoff 0] :predicted-us [predicted 0]}]]
        ready (reduce (fn [state input] (first (composer/transition state input))) composer inputs)
        [latched [tag selection]] (composer/transition ready [:latch revision {:now-us [(+ cutoff 6000) 0]
                                                                               :tracking-tail revision}])]
    (require! (= :selection tag) "Composer latch failed" {:result [tag selection]})
    [latched selection [(+ cutoff 7000) 0]]))


(defn- read-back
  [m plan readback-data]
  (let [target (get-in plan [:resources :ids :offscreen])
        staging (word/add (get-in m [:custody :last-id]) word/one)
        size (* scene/height stride)
        [m _] (checked-execute m (batch m 0 0 [[:buffer staging (word/from-number size) 130]] []) {} :acknowledged)
        readback (batch m 0 0 [] [[:readback target staging 0 0 0 0 scene/width scene/height :rgba8unorm stride]])
        [m trace] (checked-execute m readback {:claims [[target (get-in m [:custody :revisions target]) nil 0 0]]}
                                   :completed-prefix)
        pixels (software/readback readback-data (first (:commands readback)))
        fact (assoc (custody/reply readback [[:readback-ready [0 size] scene/width scene/height :rgba8unorm stride]])
                    :blobs [pixels])
        [wire decoded] (round-trip fact)
        [m delivered] (mock/event m [:facts decoded])
        [m release] (mock/event m [:readback-release (:request readback)])]
    (require! (and (nil? release) (= decoded delivered)) "Readback custody failed"
              {:request (:request readback) :release release})
    [(first (checked-execute m (batch m 0 0 [] [[:destroy staging]]) {} :acknowledged))
     wire (conj trace (dissoc delivered :blobs)) (first (:blobs delivered))]))


(defn- destroy-frame-resources
  [m plan]
  (reduce (fn [m id]
            (first (checked-execute m (batch m 0 0 [] [[:destroy id]]) {} :acknowledged)))
          m (sort-by (fn [[lo hi]] [hi lo]) #(compare %2 %1) (keys (get-in plan [:resources :objects])))))


(defn- draw-digest
  [decoded]
  (jing/segment-key
    (->> (map vector (filter #(#{:write-buffer :write-texture} (first %)) (:commands decoded))
              (:blobs decoded))
         (keep (fn [[command blob]] (when (= :write-buffer (first command)) blob)))
         vec)))


(defn render
  [{:keys [mock target closure] :as state} value position]
  (let [{:keys [world-addr] :as identity} (scene/identity-of value)
        catalog-world (scene/for-catalog value world-addr)
        revision (:frame value)
        [latched selection admit-us] (latch state catalog-world world-addr position)
        result (catalog/replay target catalog-world
                               {:selection selection :input-position position :resolved-profile closure
                                :lowerers scene/lowerers})
        _ (require! (= :ok (:status result)) "GPU replay failed" (select-keys result [:status :reason]))
        segments (vec (mapcat :segments (:contributions result)))
        fragment (fragment segments)
        allocation? #(#{:buffer :texture} (first %))
        [mock resources] (preallocate mock (filter allocation? (:definitions fragment)))
        fragment (update fragment :definitions #(filterv (complement allocation?) %))
        [sealed seal-output] (composer/transition latched
                                                  [:contribution revision {:key (get-in latched [:barrier :key])
                                                                           :producer :gpu :fragments [fragment]}])
        _ (require! (nil? seal-output) "Composer seal failed" {:output seal-output})
        [pending [tag plan]] (composer/transition sealed
                                                  [:admit revision {:now-us admit-us
                                                                    :device (assoc (:custody mock) :resources resources :surfaces
                                                                                   {surface {:slot slot :generation generation}})}])
        _ (require! (= :closed-plan tag) "Composer admission failed" {:result [tag plan]})
        [_ batch proof] (:event plan)
        [wire decoded] (round-trip batch)
        _ (require! (= decoded (second (custody/step (:custody mock) [:plan decoded proof])))
                    "Custodian refused the decoded closed plan" {:request (:request decoded)})
        [m facts] (checked-execute mock decoded proof :presentation-outcome)
        frozen (get-in plan [:derivation 1 :selection])
        _ (require! (= (:correlation plan) (correlations (peek facts))) "Frame correlation changed" {:facts facts})
        [settled [outcome]] (composer/transition pending
                                                 [:outcome revision {:attempt-id (:attempt-id frozen)
                                                                     :correlation (correlations (peek facts))}])
        _ (require! (= outcome :settled) "Composer did not settle the attempt" {})
        [m readback-wire readback-facts pixels] (read-back m plan (software/execute decoded (nth base-shader 2)))
        probes (software/compare-oracle! segments pixels stride)]
    [(assoc state :mock (destroy-frame-resources m plan) :composer settled)
     (merge identity {:kind :frame :revision revision :selection frozen :latch-selection selection
                      :attempt-id (:attempt proof) :plan-digest (:address plan)
                      :draw-digest (draw-digest decoded) :wire-round-trip true :correlation (:correlation plan)
                      :catalog (:derivation result) :facts facts :readback-facts readback-facts
                      :probes probes})
     {:wire wire :readback-wire readback-wire :pixels pixels}]))
