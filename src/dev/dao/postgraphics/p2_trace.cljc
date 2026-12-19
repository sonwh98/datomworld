(ns dao.postgraphics.p2-trace
  "The finite input and evidence of the P2 browser conformance demo."
  (:require [dao.host.text :as text]
            [dao.jing :as jing]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.mock :as mock]
            [dao.postgraphics.wgpu.terminal :as terminal]
            [dao.stream :as stream]
            [dao.stream.ringbuffer :as ring]))


(def vertex-shader
  "@vertex fn vs(@builtin(vertex_index) i:u32) -> @builtin(position) vec4f {
     let vertices = array(vec2f(-1.0,-1.0), vec2f(3.0,-1.0), vec2f(-1.0,3.0));
     return vec4f(vertices[i],0.0,1.0);
   }")


(defn program
  [id source bindings vertex]
  {:dao.nao.wgpu/op :dao.nao.wgpu/program :dao.nao.wgpu/id id
   :dao.nao.wgpu/wgsl source :dao.nao.wgpu/digest (jing/blake3-bytes (text/utf8-encode source))
   :dao.nao.wgpu/bindings bindings :dao.nao.wgpu/vertex vertex})


(defn envelope
  [commands]
  (mapv (fn [i c]
          (command/normalize (assoc c :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [(inc i) 0])))
        (range) commands))


(defn artifact-name
  [sample]
  (if (= "fox-body" (namespace sample))
    (str (namespace sample) "-" (name sample))
    (namespace sample)))


(defn history-address
  "Address canonical command bytes so EDN host number carriers do not affect
   the identity of a replay."
  [commands]
  (jing/segment-key (mapv #(jing/blake3-bytes (command/canonical-bytes %)) commands)))


(defn trace
  []
  (let [setup {:dao.nao.wgpu/op :dao.nao.wgpu/surface :dao.nao.wgpu/slot :main
               :dao.nao.wgpu/action :configure :dao.nao.wgpu/generation 1
               :dao.nao.wgpu/extent [48 32] :dao.nao.wgpu/alpha :opaque
               :dao.nao.wgpu/transfer :srgb :dao.nao.wgpu/format :rgba8unorm}
        source (str vertex-shader
                    "@group(0) @binding(0) var palette:texture_2d<f32>;
                     @fragment fn fs() -> @location(0) vec4f { return textureLoad(palette, vec2i(0), 0); }")
        palette {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/id :demo/palette
                 :dao.nao.wgpu/action :put :dao.nao.wgpu/kind :texture
                 :dao.nao.wgpu/extent [1 1 1] :dao.nao.wgpu/format :rgba8unorm
                 :dao.nao.wgpu/usage #{:copy-dst :sampled} :dao.nao.wgpu/next-revision [1 0]}
        upload {:resource :demo/palette :generation 2 :extent [1 1 1]
                :dao.nao.wgpu/expected-revision [1 0] :dao.nao.wgpu/next-revision [2 0]
                :layout {:bytes-per-row 4 :rows-per-image 1} :data "QIC//w=="}
        bindings [[[0 0] :texture #{:fragment} {:sample :float :dim :2d}]]
        target {:resource :demo/target :generation 1}
        output {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/id :demo/target
                :dao.nao.wgpu/action :put :dao.nao.wgpu/kind :texture
                :dao.nao.wgpu/extent [48 32 1] :dao.nao.wgpu/format :rgba8unorm
                :dao.nao.wgpu/usage #{:copy-src :render-attachment}
                :dao.nao.wgpu/next-revision [1 0]}
        color {:load :clear :store :store :clear [0 0 0 1]}
        draw {:program :demo/color :entry {:vertex "vs" :fragment "fs"}
              :draw {:count 3} :dao.nao.wgpu/stencil-reference 0
              :bind {[0 0] {:resource :demo/palette :generation 2 :revision [2 0]}}}]
    (envelope [setup output palette (program :demo/color source bindings [])
               {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/present? true
                :dao.nao.wgpu/attempt :demo/frame :dao.nao.wgpu/surface {:slot :main :generation 1}
                :dao.nao.wgpu/uploads [upload]
                :dao.nao.wgpu/steps [{:kind :render :ops [draw]
                                      :colors [(assoc color :target :surface)]}
                                     {:kind :render :ops [draw]
                                      :colors [(assoc color :target
                                                      (assoc target :dao.nao.wgpu/expected-revision [1 0]
                                                             :dao.nao.wgpu/next-revision [2 0]))]}]}
               {:dao.nao.wgpu/op :dao.nao.wgpu/readback :dao.nao.wgpu/format :rgba8unorm
                :dao.nao.wgpu/source (assoc target :revision [2 0] :rect [0 0 48 32])}])))


(defn presentation-command
  [history]
  (some #(when (:dao.nao.wgpu/present? %) %) history))


(defn command-log
  [commands]
  (let [out (ring/create! {:dao.stream/type ring/transport-type ring/capacity-key (count commands)})
        handle (:dao.stream/handle out)]
    (doseq [c commands] (stream/append! handle c))
    (stream/close! handle)
    handle))


(defn facts-log
  []
  (:dao.stream/handle (ring/create! {:dao.stream/type ring/transport-type ring/capacity-key 256})))


(defn mock-peer
  [facts]
  (let [host (mock/open-stream 1 {:device :mock :surfaces {:main {:backings 2 :milestone :browser-handoff}}})]
    (stream/append! facts {:dao.nao.wgpu/device :mock :dao.nao.wgpu/epoch 1
                           :dao.nao.wgpu/event :dao.nao.wgpu/ready :dao.nao.wgpu/milestone :browser-handoff})
    (reify
      stream/IDaoStreamWriter
      (append!
        [_ command]
        (let [out (stream/append! host command)]
          (doseq [fact (:facts out)] (stream/append! facts fact))
          (dissoc out :facts))))))


(defn consume
  [commands writer]
  (loop [cursor (:dao.stream/cursor (stream/cursor commands :dao.stream/oldest))]
    (let [out (terminal/dispatch-step commands cursor writer)]
      (case (:dao.stream/outcome out)
        :dao.stream/ok (recur (:dao.stream/cursor out))
        :dao.stream/end nil
        (throw (ex-info "Replay stopped" out))))))


(defn observe
  [facts device command]
  (let [state (loop [state (terminal/open facts device :browser-handoff)]
                (if (= :ready (:status state))
                  state
                  (let [[next _] (terminal/step state)]
                    (when (= (:cursor state) (:cursor next))
                      (throw (ex-info "Device never became ready" {:device device})))
                    (recur next))))
        state (terminal/track state command
                              {:attempt-id (:dao.nao.wgpu/attempt command)
                               :surface :main :generation 1 :coordinate-space-id :demo
                               :geometry-report [{:id :demo/quad :screen-rect [0 0 48 32]}]})]
    (loop [state state]
      (let [[next signal] (terminal/step state)]
        (cond
          signal signal
          (= (:cursor state) (:cursor next))
          (throw (ex-info "No correlated presentation in facts" {:device device}))
          :else (recur next))))))


(defn all-facts
  [facts]
  (loop [cursor (:dao.stream/cursor (stream/cursor facts :dao.stream/oldest))
         out []]
    (let [read (stream/next facts cursor)]
      (if (= :dao.stream/ok (:dao.stream/outcome read))
        (recur (:dao.stream/cursor read) (conj out (:dao.stream/value read)))
        out))))
