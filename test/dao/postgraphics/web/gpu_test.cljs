(ns dao.postgraphics.web.gpu-test
  (:require
    [cljs.test :refer-macros [async deftest is testing]]
    [dao.host.bytes :as bytes]
    [dao.postgraphics.lowering :as lower]
    [dao.postgraphics.math :as math]
    [dao.postgraphics.terminal :as terminal]
    [dao.postgraphics.web.gpu :as webgpu]
    [dao.postgraphics.web.gpu.device :as device]
    [dao.postgraphics.web.gpu.lifecycle :as lifecycle]
    [dao.postgraphics.web.pipeline :as pipeline]
    [dao.postgraphics.web.wgsl :as wgsl]
    [dao.postgraphics.web.xr :as xr]))


(defn- approx=
  [a b]
  (< (js/Math.abs (- (double a) (double b))) 1.0e-6))


(defn- approx-vec=
  [a b]
  (and (= (count a) (count b)) (every? true? (map approx= a b))))


(defn- lower-opts
  ([] (lower-opts 200 100))
  ([w h]
   {:viewport-width w,
    :viewport-height h,
    :supports-render-targets? true,
    :supports-image? true}))


(defn- rejection-data
  [f]
  (try
    (f)
    nil
    (catch js/Error e
      (or (ex-data e) {:message (.-message e)}))))


(defn- recording-rig
  "Creates a canvas + recording WebGPU device installed via device/install-device!."
  ([] (recording-rig {}))
  ([{:keys [width height features msaa-4x-formats format max-texture-dimension-2d]
     :or {width 200, height 100, format "bgra8unorm"}}]
   (let [log (atom {:shaders []
                    :pipelines []
                    :textures []
                    :writes []
                    :external-copies []
                    :buffers []
                    :passes []
                    :submits 0
                    :configures []
                    :samplers []
                    :bind-group-layouts []
                    :pipeline-layouts []
                    :bind-groups []
                    :destroyed-textures []
                    :lost-epochs []})
         id-seq (atom 0)
         next-id! (fn [] (swap! id-seq inc))
         make-texture (fn [desc]
                        (let [tid (next-id!)
                              d (js->clj desc :keywordize-keys true)
                              tex #js {:id tid
                                       :label (:format d)
                                       :width (first (:size d))
                                       :height (second (:size d))
                                       :createView (fn [& _]
                                                     #js {:textureId tid :format (:format d)})
                                       :destroy (fn []
                                                  (swap! log update :destroyed-textures conj tid))}]
                          (swap! log update :textures conj (assoc d :id tid))
                          tex))
         queue #js {:writeTexture
                    (fn [dst data layout size]
                      (let [d (js->clj dst :keywordize-keys true)
                            l (js->clj layout :keywordize-keys true)
                            s (js->clj size :keywordize-keys true)]
                        (swap! log update :writes conj
                               (merge l s
                                      {:textureId (.-id (:texture d))
                                       :mipLevel (:mipLevel d 0)
                                       :byteLength (.-byteLength data)}))))
                    :copyExternalImageToTexture
                    (fn [src dst size]
                      (let [s (js->clj src :keywordize-keys true)
                            d (js->clj dst :keywordize-keys true)
                            sz (js->clj size :keywordize-keys true)]
                        (swap! log update :external-copies conj
                               (assoc sz
                                      :source (:source s)
                                      :textureId (.-id (:texture d))))))
                    :submit
                    (fn [_cmds]
                      (swap! log update :submits inc))}
         make-pass (fn [descriptor]
                     (let [commands (atom [])
                           desc (js->clj descriptor :keywordize-keys true)
                           idx (count (:passes @log))]
                       (swap! log update :passes conj {:descriptor desc :commands []})
                       #js {:setViewport (fn [& args]
                                           (swap! commands conj [:viewport (vec args)]))
                            :setScissorRect (fn [& args]
                                              (swap! commands conj [:scissor (vec args)]))
                            :setPipeline (fn [p]
                                           (swap! commands conj [:pipeline (.-id p)]))
                            :setStencilReference (fn [r]
                                                   (swap! commands conj [:stencil-ref r]))
                            :setBindGroup (fn [slot bg]
                                            (swap! commands conj [:bind-group slot bg]))
                            :setVertexBuffer (fn [slot buf]
                                               (swap! commands conj [:vertex-buffer slot (.-id buf)]))
                            :setIndexBuffer (fn [buf fmt]
                                              (swap! commands conj [:index-buffer (.-id buf) fmt]))
                            :draw (fn [& args]
                                    (swap! commands conj [:draw (vec args)]))
                            :drawIndexed (fn [& args]
                                           (swap! commands conj [:draw-indexed (vec args)]))
                            :end (fn []
                                   (swap! commands conj [:end])
                                   (swap! log assoc-in [:passes idx :commands] @commands))}))
         encoder #js {:beginRenderPass make-pass
                      :finish (fn [] :commands)}
         device #js {:queue queue
                     :lost (js/Promise. (fn [_]))
                     :createTexture make-texture
                     :createBuffer (fn [desc]
                                     (let [bid (next-id!)
                                           d (js->clj desc :keywordize-keys true)
                                           arr (js/ArrayBuffer. (:size d))]
                                       (swap! log update :buffers conj (assoc d :id bid))
                                       (swap! log assoc-in [:buffer-arrays bid] arr)
                                       #js {:id bid
                                            :getMappedRange (fn [] arr)
                                            :unmap (fn [] nil)
                                            :destroy (fn [] nil)}))
                     :createShaderModule (fn [desc]
                                           (let [sid (next-id!)
                                                 code (.-code desc)]
                                             (swap! log update :shaders conj {:id sid :code code})
                                             #js {:id sid :code code}))
                     :createBindGroupLayout (fn [desc]
                                              (let [d (js->clj desc :keywordize-keys true)]
                                                (swap! log update :bind-group-layouts conj d)
                                                #js {:desc d}))
                     :createPipelineLayout (fn [desc]
                                             (swap! log update :pipeline-layouts conj desc)
                                             #js {:desc desc})
                     :createRenderPipeline (fn [desc]
                                             (let [pid (next-id!)
                                                   d (js->clj desc :keywordize-keys true)]
                                               (swap! log update :pipelines conj (assoc d :id pid))
                                               #js {:id pid
                                                    :descriptor d
                                                    :getBindGroupLayout
                                                    (fn [slot]
                                                      (when (and (nil? (:fragment d)) (pos? slot))
                                                        (throw (js/Error.
                                                                 (str "Depth-only auto pipeline has no bind group " slot))))
                                                      #js {:group slot})}))
                     :createSampler (fn [desc]
                                      (let [d (js->clj desc :keywordize-keys true)]
                                        (swap! log update :samplers conj d)
                                        #js {:sampler d}))
                     :createBindGroup (fn [desc]
                                        (let [d (js->clj desc :keywordize-keys true)]
                                          (swap! log update :bind-groups conj d)
                                          #js {:bindGroup d}))
                     :createCommandEncoder (fn []
                                             (swap! log update :encoders (fnil inc 0))
                                             encoder)}
         swap-tex (make-texture #js {:size #js [width height 1] :format format :usage 16})
         context #js {:configure (fn [cfg]
                                   (swap! log update :configures conj
                                          (js->clj cfg :keywordize-keys true)))
                      :getCurrentTexture (fn [] swap-tex)}
         canvas #js {:width width :height height
                     :getBoundingClientRect (fn [] #js {:width width :height height})
                     :getContext (fn [_] context)}
         caps (pipeline/capabilities
                {:features features
                 :msaa-4x-formats msaa-4x-formats
                 :max-texture-dimension-2d max-texture-dimension-2d})
         state (device/canvas-state canvas)]
     (swap! state assoc :on-device-lost (fn [epoch] (swap! log update :lost-epochs conj epoch)))
     (device/install-device! state canvas device caps format)
     {:canvas canvas :device device :context context :state state :log log :caps caps})))


(deftest rects-are-lowered-into-browser-screen-space
  (let [lowered (lower/lower-frame [{:op/kind :draw/fill-rect,
                                     :rect [10 20 30 40],
                                     :color [1 0 0 1]}]
                                   (lower-opts))
        draw (first (get-in lowered [:passes 0 :draws]))]
    (is (= :draw-2d (:pipeline draw)))
    (is (vector? (:model-m draw)))
    (is (= 16 (count (:model-m draw))))))


(deftest clips-resolve-through-translate-only-ancestry
  (let [lowered
        (lower/lower-frame
          [{:op/kind :transform/push, :translate [5 10]}
           {:op/kind :clip/push-rect, :rect [10 20 30 40]}
           {:op/kind :draw/fill-rect, :rect [0 0 10 10], :color [1 1 1 1]}
           {:op/kind :clip/pop} {:op/kind :transform/pop}]
          (lower-opts))
        draw (first (get-in lowered [:passes 0 :draws]))]
    (is (= [[15 30 30 40]] (:clips draw)))))


(deftest text-anchor-is-transformed-but-glyphs-remain-screen-space
  (let [lowered (lower/lower-frame
                  [{:op/kind :transform/push, :translate [3 4], :scale [2 3]}
                   {:op/kind :draw/text,
                    :text "dao",
                    :position [5 6],
                    :font-size 12,
                    :align :start,
                    :color [0 0 0 1]} {:op/kind :transform/pop}]
                  (lower-opts))
        draw (first (get-in lowered [:passes 0 :draws]))]
    (is (= :text (:pipeline draw)))
    (is (approx= 13 (:screen-x draw)))
    (is (approx= 78 (:screen-y draw)))
    (is (= false (:glyphs-transformed? draw)))))


(deftest three-d-lowering-resolves-camera-and-model-like-flutter
  (let [frame [{:op/kind :camera3d/set,
                :camera3d/projection :perspective,
                :camera3d/fov 45.0,
                :camera3d/near 0.1,
                :camera3d/far 10.0,
                :camera3d/position [0.0 0.0 5.0],
                :camera3d/rotation [0.0 0.0 0.0]}
               {:op/kind :state/depth-test, :enabled true}
               {:op/kind :state/depth-write, :enabled true}
               {:op/kind :state/lighting-enable, :enabled true}
               {:op/kind :light/ambient, :color [0.1 0.2 0.3]}
               {:op/kind :transform/push, :translate [1.0 2.0 3.0]}
               {:op/kind :draw3d/mesh,
                :vertices [[0.0 0.0 0.0] [1.0 0.0 0.0] [0.0 1.0 0.0]],
                :indices [[0 1 2]],
                :normals [[0.0 0.0 1.0] [0.0 0.0 1.0] [0.0 0.0 1.0]],
                :fill [1.0 1.0 1.0 1.0]} {:op/kind :transform/pop}]
        lowered (lower/lower-frame frame
                                   {:viewport-width 100, :viewport-height 50})
        draw (first (get-in lowered [:passes 0 :draws]))]
    (is (= :clear (get-in lowered [:passes 0 :depth :load])))
    (is (= :mesh-3d (:pipeline draw)))
    (is (= true (:depth-test draw)))
    (is (= true (:depth-write draw)))
    (is (= {:enabled true,
            :lights [{:kind :ambient, :color [0.1 0.2 0.3]}],
            :camera-pos [0.0 0.0 5.0]}
           (:lighting-state draw)))
    (is (approx-vec= [1.0 0.0 0.0 0.0 0.0 1.0 0.0 0.0 0.0 0.0 1.0 0.0 1.0 2.0
                      3.0 1.0]
                     (:model-m draw)))
    (is (vector? (:mvp draw)))
    (is (= 16 (count (:mvp draw))))))


(deftest custom-view-matrix-drives-camera-position
  (let [view [1.0 0.0 0.0 0.0 0.0 1.0 0.0 0.0 0.0 0.0 1.0 0.0 -3.0 2.0 -5.0 1.0]
        lowered (lower/lower-frame
                  [{:op/kind :camera3d/set,
                    :camera3d/projection :perspective,
                    :camera3d/fov 45.0,
                    :camera3d/near 0.1,
                    :camera3d/far 10.0,
                    :camera3d/view-matrix view}
                   {:op/kind :state/lighting-enable, :enabled true}
                   {:op/kind :draw3d/mesh,
                    :vertices [[0.0 0.0 0.0] [1.0 0.0 0.0] [0.0 1.0 0.0]],
                    :indices [[0 1 2]],
                    :normals [[0.0 0.0 1.0] [0.0 0.0 1.0] [0.0 0.0 1.0]],
                    :fill [1.0 1.0 1.0 1.0]}]
                  {:viewport-width 100, :viewport-height 50})
        draw (first (get-in lowered [:passes 0 :draws]))]
    (is (= [3.0 -2.0 5.0] (get-in draw [:lighting-state :camera-pos])))))


(deftest render-targets-produce-addressable-passes
  (let [lowered (lower/lower-frame [{:op/kind :target/push,
                                     :target/id :shadow,
                                     :target/width 64 :target/height 64,
                                     :target/format :rgba8}
                                    {:op/kind :frame/clear, :color [0 0 0 1]}
                                    {:op/kind :target/pop}
                                    {:op/kind :draw/image,
                                     :image/source :shadow,
                                     :rect [0 0 16 16]}]
                                   {:viewport-width 128,
                                    :viewport-height 128,
                                    :supports-render-targets? true,
                                    :supports-image? true})]
    (is (= [:shadow :default] (mapv :target (:passes lowered))))
    (is (= :clear (get-in lowered [:passes 0 :color :load])))
    (is (= :draw-2d (get-in lowered [:passes 1 :draws 0 :pipeline])))))


(deftest invalid-target-sampling-is-rejected-canonically
  (testing "missing produced target"
    (is (= :validation-failure
           (try (lower/validate-frame! [{:op/kind :draw/image,
                                         :image/source :missing,
                                         :rect [0 0 10 10]}]
                                       {:supports-image? true})
                nil
                (catch js/Error e (terminal/rejection-reason e))))))
  (testing "self-sampling active target"
    (is (= :validation-failure
           (try (lower/validate-frame!
                  [{:op/kind :target/push,
                    :target/id :shadow,
                    :target/width 64 :target/height 64,
                    :target/format :rgba8}
                   {:op/kind :draw/image,
                    :image/source :shadow,
                    :rect [0 0 10 10]} {:op/kind :target/pop}]
                  {:supports-render-targets? true, :supports-image? true})
                nil
                (catch js/Error e (terminal/rejection-reason e)))))))


(deftest unresolved-image-resources-are-unloadable
  (is (= :unloadable-image
         (try (lower/lower-frame [{:op/kind :draw/image,
                                   :image/source "asset/not-ready",
                                   :rect [0 0 10 10]}]
                                 {:viewport-width 100,
                                  :viewport-height 100,
                                  :supports-image? true})
              nil
              (catch js/Error e (terminal/rejection-reason e))))))


(deftest texture-upload-mode-prefers-automatic-rasterization-for-image-sources
  (is (= :white (webgpu/texture-upload-mode nil)))
  (is (= :white (webgpu/texture-upload-mode {:image :x})))
  (is (= :rgba
         (webgpu/texture-upload-mode
           {:rgba (js/Uint8Array. #js [1 2 3 4]), :width 1, :height 1})))
  (is (= :image (webgpu/texture-upload-mode {:image {}, :width 8, :height 4})))
  (is (= :compressed
         (webgpu/texture-upload-mode {:format :bc7-rgba-unorm :width 4 :height 4
                                      :mips [(js/Uint8Array. 16)]}))))


(deftest interleave-packs-shared-vertex-attrs
  (testing
    "GPU vertex packing delegates to packing/pack-vertex-floats! (colors > fill)"
    (let [data (webgpu/interleave-vertex-data {:vertices [[1 2 3]],
                                               :uvs [[0.5 0.25]],
                                               :normals [[0 0 1]],
                                               :fill [0.1 0.1 0.1 1],
                                               :colors [[0.9 0.8 0.7 0.6]]})]
      (is (= 12 (.-length data))
          "one vertex => 12 floats (pos uv normal color)")
      (is
        (and (= 1.0 (aget data 0)) (= 2.0 (aget data 1)) (= 3.0 (aget data 2))))
      (is (and (approx= 0.5 (aget data 3)) (approx= 0.25 (aget data 4))))
      (is
        (and (= 0.0 (aget data 5)) (= 0.0 (aget data 6)) (= 1.0 (aget data 7))))
      (is (approx= 0.9 (aget data 8)))
      (is (approx= 0.8 (aget data 9)))
      (is (approx= 0.7 (aget data 10)))
      (is (approx= 0.6 (aget data 11)))))
  (testing
    "missing normals default to the vertex position (matches web+flutter)"
    (let [data (webgpu/interleave-vertex-data {:vertices [[4 5 6]]})]
      (is
        (and (= 4.0 (aget data 5)) (= 5.0 (aget data 6)) (= 6.0 (aget data 7))))
      (is (and (= 1.0 (aget data 8)) (= 1.0 (aget data 11)))))))


(deftest submit-opens-ordered-segments-with-independent-attachments
  (let [{:keys [canvas log]} (recording-rig {:width 200 :height 100})
        old-window (.-window js/globalThis)
        rect {:op/kind :draw/fill-rect :rect [0 0 5 5] :color [1 0 0 1]}
        camera {:op/kind :camera3d/set :camera3d/projection :perspective
                :camera3d/fov 45 :camera3d/near 0.1 :camera3d/far 10}
        lowered (lower/lower-frame [rect {:op/kind :frame/clear :color [0 1 0 1]}
                                    rect camera rect] (lower-opts))]
    (set! (.-window js/globalThis) #js {:devicePixelRatio 1})
    (try
      (webgpu/submit-webgpu! canvas lowered)
      (let [passes (:passes @log)]
        (is (= ["clear" "clear" "load"]
               (mapv #(get-in % [:descriptor :colorAttachments 0 :loadOp]) passes)))
        (is (= ["clear" "clear" "clear"]
               (mapv #(get-in % [:descriptor :depthStencilAttachment :depthLoadOp]) passes)))
        (is (= ["store" "store" "store"]
               (mapv #(get-in % [:descriptor :depthStencilAttachment :depthStoreOp]) passes)))
        (is (= [[:viewport :scissor :pipeline :bind-group :vertex-buffer :draw :end]
                [:viewport :scissor :pipeline :bind-group :vertex-buffer :draw :end]
                [:viewport :scissor :pipeline :bind-group :vertex-buffer :draw :end]]
               (mapv #(mapv first (:commands %)) passes)))
        (is (= 1 (:submits @log))))
      (finally (set! (.-window js/globalThis) old-window)))))


;; ---------------------------------------------------------------------------
;; v7/v8 WebGPU dispatch: 2D, text, 3D triangles, native [0, w] clip-z
;; ---------------------------------------------------------------------------

(deftest webgpu-dispatch-2d-text-triangles-and-clip-z-remap
  (let [{:keys [canvas log]} (recording-rig {:width 200 :height 100})
        frame [{:op/kind :draw/fill-rect :rect [4 4 20 12] :color [1 0 0 1]}
               {:op/kind :draw/text :text "ok" :position [10 20]
                :font-size 16 :color [1 1 1 1]}
               {:op/kind :camera3d/set :camera3d/projection :perspective
                :camera3d/fov 45 :camera3d/near 0.1 :camera3d/far 10}
               {:op/kind :draw3d/triangles
                :vertices [[0 0 -2] [1 0 -2] [0 1 -2]]
                :indices [[0 1 2]]
                :fill [0 1 0 1]}]
        lowered (lower/lower-frame frame (lower-opts))]
    (webgpu/submit-webgpu! canvas lowered)
    (let [pipelines (:pipelines @log)
          shader-codes (map :code (:shaders @log))
          pass-cmds (mapcat :commands (:passes @log))]
      (is (= 3 (count pipelines)) "2D fill, text image, and 3D triangle pipelines")
      (is (= "vs_main" (get-in pipelines [0 :vertex :entryPoint])))
      (is (= "src-alpha" (get-in pipelines [0 :fragment :targets 0 :blend :color :srcFactor])))
      (is (= "one" (get-in pipelines [0 :fragment :targets 0 :blend :alpha :srcFactor])))
      (is (= "depth24plus" (get-in pipelines [0 :depthStencil :format])))
      (is (= "triangle-list" (get-in pipelines [2 :primitive :topology])))
      ;; 2D fill uses wgsl/fill-2d (1 bind group), text uses wgsl/glyph-2d (2 bind groups)
      (is (some #(= wgsl/fill-2d %) shader-codes))
      (is (some #(= wgsl/glyph-2d %) shader-codes))
      ;; math/build-camera already emits WebGPU [0, w] clip-z; vs_main must not remap [-w, w]
      (is (not-any? #(>= (.indexOf ^string % "clip.z = (clip.z + clip.w) * 0.5;") 0) shader-codes))
      ;; depth-image-2d uses integer mip 0 for texture_depth_2d
      (is (>= (.indexOf ^string wgsl/depth-image-2d "textureSampleLevel(tex, samp, input.uv, 0)") 0))
      ;; Font atlas (256x256) was uploaded once and triangles drew indexed
      (is (some #(and (= 256 (:width %)) (= 256 (:height %))) (:writes @log)))
      (is (some #(= :draw-indexed (first %)) pass-cmds))
      (is (= 1 (:submits @log))))))


;; ---------------------------------------------------------------------------
;; v7-1 Persistent targets: lifecycle, cross-frame sampling, device loss
;; ---------------------------------------------------------------------------

(deftest persistent-targets-lifecycle-cross-frame-sampling-and-device-loss
  (let [{:keys [canvas state log]} (recording-rig {:width 128 :height 128})
        desc (lifecycle/create-persistent-target!
               canvas {:device-epoch 1 :target/id :cache/layer
                       :width 64 :height 32 :format :rgba8})
        persistent-v1 {:cache/layer (assoc desc :initialized? true :revision 1)}]
    (is (= {:id :cache/layer :width 64 :height 32 :format :rgba8
            :mipmap false :sample-count 1 :persistent? true}
           desc))
    ;; Duplicate ID or 4x depth refuses
    (is (= :validation-failure
           (:dao.postgraphics/reason
             (rejection-data
               #(lifecycle/create-persistent-target!
                  canvas {:device-epoch 1 :target/id :cache/layer
                          :width 64 :height 32 :format :rgba8})))))
    (is (= :validation-failure
           (:dao.postgraphics/reason
             (rejection-data
               #(lifecycle/create-persistent-target!
                  canvas {:device-epoch 1 :target/id :bad-msaa-depth
                          :width 32 :height 32 :format :depth :sample-count 4})))))
    ;; Frame 1 writes persistent target
    (let [f1 (lower/lower-frame
               [{:op/kind :target/push :target/id :cache/layer :target/persistent? true
                 :target/load :clear :target/next-revision 1}
                {:op/kind :draw/fill-rect :rect [0 0 10 10] :color [1 0 0 1]}
                {:op/kind :target/pop}]
               (assoc (lower-opts 128 128) :persistent-targets {:cache/layer desc}))]
      (webgpu/submit-webgpu! canvas f1 {:persistent-targets {:cache/layer desc}})
      (is (some? (get-in @state [:targets [:persistent :cache/layer]]))))
    ;; Frame 2 samples persistent target WITHOUT pushing it
    (let [destroyed-before (count (:destroyed-textures @log))
          f2 (lower/lower-frame
               [{:op/kind :draw/image :image/source :cache/layer :rect [0 0 64 32]
                 :target/expected-revision 1}]
               (assoc (lower-opts 128 128) :persistent-targets persistent-v1))]
      (is (empty? (:target-registry f2)))
      (webgpu/submit-webgpu! canvas f2 {:persistent-targets persistent-v1})
      (is (= destroyed-before (count (:destroyed-textures @log)))
          "persistent target survives frame release")
      (is (= 2 (:submits @log))))
    ;; Destroy target and verify stale epoch refusal after device loss
    (lifecycle/destroy-persistent-target! canvas {:device-epoch 1 :target/id :cache/layer})
    (is (nil? (get-in @state [:targets [:persistent :cache/layer]])))
    (let [d2 (lifecycle/create-persistent-target!
               canvas {:device-epoch 1 :target/id :cache/epoch-bound
                       :width 16 :height 16 :format :rgba8})]
      (is (some? d2))
      (device/lose-device! state {:reason "destroyed"})
      (is (= [1] (:lost-epochs @log)))
      (is (= 2 (:device-epoch @state)))
      (is (empty? (:targets @state)))
      (is (= :not-ready
             (:dao.postgraphics/reason
               (rejection-data
                 #(lifecycle/destroy-persistent-target!
                    canvas {:device-epoch 1 :target/id :cache/epoch-bound}))))))))


;; ---------------------------------------------------------------------------
;; v8-1 Block-compressed textures: capability gating & mip upload
;; ---------------------------------------------------------------------------

(deftest compressed-textures-capability-gating-and-mip-upload
  (is (= ["texture-compression-bc" "texture-compression-etc2"]
         (pipeline/compression-required-features
           ["depth-clip-control" "texture-compression-bc" "texture-compression-etc2"])))
  (let [bc7-mip0 (js/Uint8Array. (* 4 16))
        bc7-mip1 (js/Uint8Array. 16)
        bc7-mip2 (js/Uint8Array. 16)
        bc7-mip3 (js/Uint8Array. 16)
        bc7-tex {:format :bc7-rgba-srgb :width 8 :height 8 :source-id :mat/albedo
                 :texture/mipmap true :mips [bc7-mip0 bc7-mip1 bc7-mip2 bc7-mip3]}
        etc2-tex {:format :etc2-rgba8-unorm :width 4 :height 4 :source-id :mat/etc2
                  :mips [(js/Uint8Array. 16)]}
        astc-tex {:format :astc-6x6-srgb :width 6 :height 6 :source-id :mat/astc
                  :mips [(js/Uint8Array. 16)]}
        mesh-frame [{:op/kind :camera3d/set :camera3d/projection :perspective
                     :camera3d/fov 45 :camera3d/near 0.1 :camera3d/far 10}
                    {:op/kind :draw3d/mesh
                     :vertices [[0 0 -2] [1 0 -2] [0 1 -2]]
                     :indices [[0 1 2]]
                     :uvs [[0 0] [1 0] [0 1]]
                     :fill [1 1 1 1]
                     :texture/source :tex}]]
    ;; Without BC/ASTC/ETC2 features, each refuses explicitly with -8
    (let [{:keys [canvas log]} (recording-rig {:features []})
          before-writes (count (:writes @log))]
      (doseq [tex [bc7-tex etc2-tex astc-tex]]
        (let [lowered (lower/lower-frame mesh-frame
                                         (assoc (lower-opts) :resource-cache {:tex tex}))
              err (rejection-data #(webgpu/submit-webgpu! canvas lowered))]
          (is (= -8 (:code err)))
          (is (= :wgpu/unsupported (:dao.postgraphics/reason err)))))
      (is (= before-writes (count (:writes @log))) "rejected compressed textures upload zero bytes"))
    ;; With all three features, WebGPU formats and block-aligned tail mips upload cleanly
    (let [{:keys [canvas log]} (recording-rig {:features ["texture-compression-bc"
                                                          "texture-compression-astc"
                                                          "texture-compression-etc2"]})]
      (doseq [tex [bc7-tex etc2-tex astc-tex]]
        (let [lowered (lower/lower-frame mesh-frame
                                         (assoc (lower-opts) :resource-cache {:tex tex}))]
          (webgpu/submit-webgpu! canvas lowered)))
      (let [tex-formats (set (map :format (:textures @log)))
            bc7-writes (filter #(= 4 (:rowsPerImage %)) (:writes @log))]
        (is (contains? tex-formats "bc7-rgba-unorm-srgb"))
        (is (contains? tex-formats "etc2-rgba8unorm"))
        (is (contains? tex-formats "astc-6x6-unorm-srgb"))
        ;; Check BC7 mip level 2 (2x2) and level 3 (1x1) padded copySize to 4x4
        (let [all-writes (:writes @log)
              tail-writes (filter #(and (= 16 (:byteLength %)) (= 16 (:bytesPerRow %))) all-writes)]
          (is (some #(and (= 2 (:mipLevel %)) (= 4 (:width %)) (= 4 (:height %))) tail-writes))
          (is (some #(and (= 3 (:mipLevel %)) (= 4 (:width %)) (= 4 (:height %))) tail-writes)))
        (is (empty? bc7-writes)))
      ;; Malformed compressed mips reject with :validation-failure
      (doseq [bad [(assoc bc7-tex :width 6)
                   (assoc bc7-tex :mips [(js/Uint8Array. 8) bc7-mip1 bc7-mip2 bc7-mip3])
                   (assoc bc7-tex :mips [bc7-mip0])]]
        (let [lowered (lower/lower-frame mesh-frame
                                         (assoc (lower-opts) :resource-cache {:tex bad}))
              err (rejection-data #(webgpu/submit-webgpu! canvas lowered))]
          (is (= :validation-failure (:dao.postgraphics/reason err))))))))


;; ---------------------------------------------------------------------------
;; v8-2 4x MSAA target & resolve + capability gating
;; ---------------------------------------------------------------------------

(deftest msaa-4x-target-resolve-and-capability-gating
  (let [frame [{:op/kind :target/push :target/id :hdr :target/width 64 :target/height 48
                :target/format :rgba16f}
               {:op/kind :target/pop}
               {:op/kind :target/push :target/id :msaa :target/width 64 :target/height 48
                :target/format :rgba16f :target/sample-count 4 :target/resolve-to :hdr}
               {:op/kind :draw/fill-rect :rect [0 0 16 16] :color [1 0 0 1]}
               {:op/kind :target/pop}
               {:op/kind :draw/image :image/source :hdr :rect [0 0 32 24]}]
        lowered (lower/lower-frame frame (lower-opts 128 128))]
    (let [{:keys [canvas log]} (recording-rig {:msaa-4x-formats #{1 2 3 5}})]
      (webgpu/submit-webgpu! canvas lowered)
      (let [msaa-pass (second (:passes @log))
            msaa-texs (filter #(= 4 (:sampleCount %)) (:textures @log))
            msaa-pipe (some #(when (= "rgba16float" (get-in % [:fragment :targets 0 :format])) %)
                            (:pipelines @log))]
        (is (= 2 (count msaa-texs)) "4x color + 4x depth attachments allocated")
        (is (= ["rgba16float" "depth24plus"] (mapv :format msaa-texs)))
        (is (some? (get-in msaa-pass [:descriptor :colorAttachments 0 :resolveTarget])))
        (is (= 4 (get-in msaa-pipe [:multisample :count])))
        (is (= 1 (:submits @log)))))
    ;; Device lacking rgba16f (code 3) in :msaa-4x-formats refuses explicitly with -8
    (let [{:keys [canvas log]} (recording-rig {:msaa-4x-formats #{1 2 5}})
          err (rejection-data #(webgpu/submit-webgpu! canvas lowered))]
      (is (= -8 (:code err)))
      (is (= :wgpu/unsupported (:dao.postgraphics/reason err)))
      (is (zero? (:submits @log))))))


;; ---------------------------------------------------------------------------
;; Float32 blendable / filterable capability gating
;; ---------------------------------------------------------------------------

(deftest float32-blendable-and-filterable-capability-gating
  (let [f32-blend [{:op/kind :target/push :target/id :f32 :target/width 32 :target/height 32
                    :target/format :rgba32f}
                   {:op/kind :draw/fill-rect :rect [0 0 8 8] :color [1 0 0 1]}
                   {:op/kind :target/pop}]
        f32-sample [{:op/kind :target/push :target/id :f32 :target/width 32 :target/height 32
                     :target/format :rgba32f}
                    {:op/kind :target/pop}
                    {:op/kind :draw/image :image/source :f32 :rect [0 0 8 8]}]
        f32-post [{:op/kind :target/push :target/id :f32 :target/width 32 :target/height 32
                   :target/format :rgba32f}
                  {:op/kind :target/pop}
                  {:op/kind :draw/post :post/kernel :tonemap-reinhard-r1
                   :post/inputs {:color :f32} :post/params {:exposure 1.0}}]]
    (let [{:keys [canvas]} (recording-rig {:features []})]
      ;; 2D blend into rgba32f without float32-blendable refuses -8
      (let [err (rejection-data #(webgpu/submit-webgpu! canvas (lower/lower-frame f32-blend (lower-opts))))]
        (is (= -8 (:code err)))
        (is (= :wgpu/unsupported (:dao.postgraphics/reason err))))
      ;; Filtering sampler on rgba32f without float32-filterable refuses -8
      (let [err (rejection-data #(webgpu/submit-webgpu! canvas (lower/lower-frame f32-sample (lower-opts))))]
        (is (= -8 (:code err)))
        (is (= :wgpu/unsupported (:dao.postgraphics/reason err))))
      ;; Post kernel reads rgba32f via textureLoad ("unfilterable-float") WITHOUT float32-filterable
      (webgpu/submit-webgpu! canvas (lower/lower-frame f32-post (lower-opts))))
    ;; With both features enabled, blending & filtering succeed
    (let [{:keys [canvas log]} (recording-rig {:features ["float32-blendable" "float32-filterable"]})]
      (webgpu/submit-webgpu! canvas (lower/lower-frame f32-blend (lower-opts)))
      (webgpu/submit-webgpu! canvas (lower/lower-frame f32-sample (lower-opts)))
      (is (= 2 (:submits @log))))))


;; ---------------------------------------------------------------------------
;; v8-3 / v8-4 CSM, SSAO, and TAA dispatch
;; ---------------------------------------------------------------------------

(deftest phase5-shadow-materials-refuse-before-webgpu-submit
  (let [{:keys [canvas log]} (recording-rig {:width 128 :height 128})
        id-mat (math/identity-mat4)
        p-c0 (lifecycle/create-persistent-target!
               canvas {:device-epoch 1 :target/id :c0 :width 64 :height 64 :format :depth})
        persistent {:c0 (assoc p-c0 :initialized? true :revision 1)}
        frame [{:op/kind :target/push :target/id :c1 :target/width 32 :target/height 32
                :target/format :depth}
               {:op/kind :camera3d/set :camera3d/projection :orthographic
                :camera3d/left -5 :camera3d/right 5 :camera3d/bottom -5 :camera3d/top 5
                :camera3d/near 0.1 :camera3d/far 20}
               {:op/kind :draw3d/mesh
                :vertices [[0 0 -2] [1 0 -2] [0 1 -2]] :indices [[0 1 2]] :fill [1 1 1 1]}
               {:op/kind :target/pop}
               {:op/kind :camera3d/set :camera3d/projection :perspective
                :camera3d/fov 45 :camera3d/near 0.1 :camera3d/far 100}
               {:op/kind :state/lighting-enable :enabled true}
               {:op/kind :light/directional :color [1 1 1] :direction [0 1 0]}
               {:op/kind :draw3d/mesh
                :vertices [[0 0 -5] [2 0 -5] [0 2 -5]]
                :indices [[0 1 2]]
                :normals [[0 0 1] [0 0 1] [0 0 1]]
                :fill [0.8 0.8 0.8 1]
                :shadow/source {:cascades [{:target/id :c0 :world-to-shadow id-mat
                                            :split-depth 10.0 :bias 0.001}
                                           {:target/id :c1 :world-to-shadow id-mat
                                            :split-depth 40.0 :bias 0.003}]}}]
        lowered (lower/lower-frame frame (assoc (lower-opts 128 128) :persistent-targets persistent))
        submit #(webgpu/submit-webgpu! canvas % {:persistent-targets persistent})
        unlit (update lowered :passes
                      (fn [passes]
                        (mapv (fn [pass]
                                (update pass :draws
                                        (fn [draws] (mapv #(assoc % :lighting-enabled false) draws))))
                              passes)))
        oversized {:passes [{:target :default
                             :draws [{:op/kind :draw3d/mesh :lighting-enabled true
                                      :lights (repeat 9 {:kind :ambient :color [1 1 1]})}]}]}
        lit-error (rejection-data #(submit lowered))
        unlit-error (rejection-data #(submit unlit))
        size-error (rejection-data #(submit oversized))]
    (is (= :shadowed-mesh-requires-untextured-unlit (:reason lit-error)))
    (is (= :mesh-3d-shadowed (:capability unlit-error)))
    (is (= :mesh-light-limit-exceeded (:reason size-error)))
    (is (every? #(= :wgpu/unsupported (:event %)) [lit-error unlit-error size-error]))
    (is (empty? (:passes @log)))
    (is (zero? (:submits @log)))))


(deftest post-kernels-ssao-and-taa-dispatch-and-wgsl-validity
  (let [{:keys [canvas log]} (recording-rig {:width 64 :height 64})
        inv-proj (math/identity-mat4)
        h-a (lifecycle/create-persistent-target!
              canvas {:device-epoch 1 :target/id :taa/hist-a :width 64 :height 64 :format :rgba8})
        persistent-a {:taa/hist-a (assoc h-a :initialized? true :revision 1)}]
    ;; Bloom extract WGSL must not subtract vec4 from vec3
    (is (< (.indexOf ^string wgsl/post "vec4<f32>(params.p0.x)") 0))
    (is (>= (.indexOf ^string wgsl/post "vec3<f32>(params.p0.x)") 0))
    ;; SSAO + bilateral blur bind depth at binding 3 (matching wgsl/post depth0)
    (let [ssao-frame [{:op/kind :target/push :target/id :d :target/width 64 :target/height 64
                       :target/format :depth}
                      {:op/kind :target/pop}
                      {:op/kind :target/push :target/id :ao :target/width 64 :target/height 64
                       :target/format :rgba8}
                      {:op/kind :draw/post :post/kernel :ssao-r1
                       :post/inputs {:depth :d}
                       :post/params {:inv-projection inv-proj :radius 0.5 :bias 0.02}}
                      {:op/kind :target/pop}
                      {:op/kind :draw/post :post/kernel :ssao-bilateral-blur-r1
                       :post/inputs {:color :ao :depth :d}
                       :post/params {:spatial-sigma 1.2 :depth-sigma 0.02}}]
          lowered (lower/lower-frame ssao-frame (lower-opts 64 64))]
      (webgpu/submit-webgpu! canvas lowered)
      (let [group1-layouts (filter #(= "depth" (get-in % [:entries 0 :texture :sampleType]))
                                   (:bind-group-layouts @log))
            blur-layout (some #(when (and (= 2 (count (:entries %)))
                                          (some :texture (:entries %)))
                                 %)
                              (:bind-group-layouts @log))]
        (is (= 3 (get-in (first group1-layouts) [:entries 0 :binding])))
        (is (= [0 3] (mapv :binding (:entries blur-layout))))))
    ;; TAA init (:none -> history? 0.0) and accumulation (history? 1.0)
    (let [init-params (pipeline/post-params :taa-resolve-r1 {:taa/history :none} false 64 64)
          accum-params (pipeline/post-params :taa-resolve-r1 {:taa/history :taa/hist-a :blend-factor 0.2}
                                             true 64 64)
          taa-frame [{:op/kind :target/push :target/id :c :target/width 64 :target/height 64 :target/format :rgba8}
                     {:op/kind :target/pop}
                     {:op/kind :target/push :target/id :v :target/width 64 :target/height 64 :target/format :rgba8}
                     {:op/kind :target/pop}
                     {:op/kind :draw/post :post/kernel :taa-resolve-r1
                      :post/inputs {:color :c :velocity :v :history :taa/hist-a}
                      :post/params {:taa/history :taa/hist-a :blend-factor 0.2}
                      :target/expected-revision 1}]
          lowered (lower/lower-frame taa-frame (assoc (lower-opts 64 64) :persistent-targets persistent-a))]
      (is (= 0.0 (nth init-params 1)))
      (is (= 1.0 (nth accum-params 1)))
      (is (= 0.2 (nth accum-params 0)))
      (webgpu/submit-webgpu! canvas lowered {:persistent-targets persistent-a})
      (is (= 2 (:submits @log))))))


;; ---------------------------------------------------------------------------
;; v7-4 External texture import + animated refresh
;; ---------------------------------------------------------------------------

(deftest external-texture-import-and-animated-refresh
  (let [{:keys [canvas log]} (recording-rig {:width 64 :height 64})
        source-a #js {:id :video-frame-1}
        source-b #js {:id :video-frame-2}]
    (lifecycle/import-external-texture!
      canvas {:device-epoch 1 :foreign/id :video/feed :attachment/gen 1
              :width 32 :height 24 :source source-a :animated? true})
    (is (= 1 (count (:external-copies @log))))
    (let [lowered (lower/lower-frame
                    [{:op/kind :draw/image :image/source [:external :video/feed]
                      :rect [0 0 32 24]}]
                    (lower-opts 64 64))]
      (webgpu/submit-webgpu! canvas lowered)
      (is (= 2 (count (:external-copies @log)))
          "animated external texture refreshes via copyExternalImageToTexture"))
    ;; Newer generation replaces and obsolete generation refuses
    (lifecycle/import-external-texture!
      canvas {:device-epoch 1 :foreign/id :video/feed :attachment/gen 2
              :width 32 :height 24 :source source-b :animated? false})
    (is (= :validation-failure
           (:dao.postgraphics/reason
             (rejection-data
               #(lifecycle/import-external-texture!
                  canvas {:device-epoch 1 :foreign/id :video/feed :attachment/gen 1
                          :width 32 :height 24 :source source-a :animated? false})))))))


;; ---------------------------------------------------------------------------
;; Explicit refusal of unlowered v6 primitives in lowering.cljc
;; ---------------------------------------------------------------------------

(deftest unlowered-v6-primitives-are-refused-explicitly
  (let [opts (lower-opts 128 128)]
    (testing "unlowered v6 op kinds refuse with :unsupported-op"
      (doseq [op [{:op/kind :draw/glyph-run
                   :glyph/atlas ::atlas :glyph/mode :msdf :glyph/px-range 4.0
                   :glyph/quads [{:dst [0 0 10 10] :uv [0 0 1 1]}]}
                  {:op/kind :draw/rrect
                   :rect [0 0 100 40] :radii [8 8 8 8] :fill [1 1 1 1]}
                  {:op/kind :draw/box-shadow
                   :rect [0 0 100 40] :radii [8 8 8 8] :offset [0 -2]
                   :blur-radius 8.0 :color [0 0 0 0.5]}
                  {:op/kind :clip/push-rrect
                   :rect [0 0 50 50] :radii [8 8 8 8]}
                  {:op/kind :state/blend-2d :mode :multiply}
                  {:op/kind :backdrop/blur :rect [0 0 50 50] :radius 8.0}
                  {:op/kind :viewport/push :rect [0 0 50 50]}
                  {:op/kind :viewport/pop}]]
        (is (= :unsupported-op
               (:dao.postgraphics/reason (rejection-data #(lower/validate-frame! [op] opts)))
               (:dao.postgraphics/reason (rejection-data #(lower/lower-frame [op] opts))))
            (str "expected :unsupported-op for " (:op/kind op)))))
    (testing "v6 gradient paint maps, nine-slice/tile image fit, and unprofiled v6 regions refuse"
      (doseq [frame [[{:op/kind :draw/fill-rect :rect [0 0 20 20]
                       :color {:paint/kind :linear-gradient :start [0 0] :end [20 0]
                               :stops [[0 [1 0 0 1]] [1 [0 0 1 1]]]}}]
                     [{:op/kind :draw/image :image/source :image/placeholder
                       :rect [0 0 20 20] :image/fit :nine-slice :image/insets [2 2 2 2]}]
                     [{:op/kind :draw/image :image/source :image/placeholder
                       :rect [0 0 20 20] :image/fit :tile}]
                     [{:op/kind :meta/region :quad [[0 0] [10 0] [10 10] [0 10]]
                       :op/meta {:node-id :q}}]
                     [{:op/kind :camera3d/set :camera3d/projection :perspective
                       :camera3d/fov 45 :camera3d/near 0.1 :camera3d/far 10}
                      {:op/kind :meta/region :region/space :world-3d
                       :quad3d [[-1 -1 -2] [1 -1 -2] [1 1 -2] [-1 1 -2]]
                       :op/meta {:node-id :panel}}]]]
        (is (= :validation-failure
               (:dao.postgraphics/reason (rejection-data #(lower/validate-frame! frame opts))))
            (str "expected :validation-failure for " (pr-str frame)))))))


(deftest depth-only-passes-bind-only-group-zero
  (let [{:keys [canvas log]} (recording-rig {:width 128 :height 128})
        tex {:rgba (js/Uint8Array. #js [255 0 0 255]) :width 1 :height 1 :source-id :mat/albedo}
        frame [{:op/kind :target/push :target/id :d :target/width 32 :target/height 32
                :target/format :depth}
               {:op/kind :camera3d/set :camera3d/projection :orthographic
                :camera3d/left -1 :camera3d/right 1 :camera3d/bottom -1 :camera3d/top 1
                :camera3d/near 0.1 :camera3d/far 10}
               {:op/kind :draw3d/mesh
                :vertices [[0 0 -2] [1 0 -2] [0 1 -2]] :indices [[0 1 2]]
                :uvs [[0 0] [1 0] [0 1]] :fill [1 1 1 1] :texture/source :tex}
               {:op/kind :draw3d/lines
                :vertices [[0 0 -2] [1 0 -2]] :edges [[0 1]] :color [1 1 1 1]}
               {:op/kind :target/pop}]
        lowered (lower/lower-frame frame (assoc (lower-opts 128 128) :resource-cache {:tex tex}))]
    (webgpu/submit-webgpu! canvas lowered)
    (let [draw-pass (second (:passes @log))
          bind-slots (mapv second (filter #(= :bind-group (first %)) (:commands draw-pass)))]
      (is (= [0 0] bind-slots) "depth-only mesh & lines passes bind group 0 only")
      (is (every? nil? (map :fragment (:pipelines @log))))
      (is (= 1 (:submits @log))))))


(deftest draw-image-refuses-depth-target-while-mesh-samples-depth
  (let [{:keys [canvas log]} (recording-rig {:width 128 :height 128})
        bad-2d [{:op/kind :target/push :target/id :d :target/width 32 :target/height 32
                 :target/format :depth}
                {:op/kind :target/pop}
                {:op/kind :draw/image :image/source :d :rect [0 0 16 16]}]
        good-3d [{:op/kind :target/push :target/id :d :target/width 32 :target/height 32
                  :target/format :depth}
                 {:op/kind :target/pop}
                 {:op/kind :camera3d/set :camera3d/projection :perspective
                  :camera3d/fov 45 :camera3d/near 0.1 :camera3d/far 10}
                 {:op/kind :draw3d/mesh
                  :vertices [[0 0 -2] [1 0 -2] [0 1 -2]] :indices [[0 1 2]]
                  :uvs [[0 0] [1 0] [0 1]] :fill [1 1 1 1] :texture/source :d}]]
    (is (= :validation-failure
           (:dao.postgraphics/reason (rejection-data #(lower/lower-frame bad-2d (lower-opts 128 128))))))
    (webgpu/submit-webgpu! canvas (lower/lower-frame good-3d (lower-opts 128 128)))
    (is (some #(>= (.indexOf ^string (:code %) "var tex : texture_depth_2d;") 0) (:shaders @log)))
    (is (some #(= "nearest" (:minFilter %)) (:samplers @log)))
    (is (= 1 (:submits @log)))))


(deftest format-spec-and-initializing-rejection-and-budget-gate
  (testing "canvas-formats include float XR/renderable formats"
    (is (= {:code 3 :gpu "rgba16float" :encode :linear :blendable? true}
           (select-keys (pipeline/format-spec "rgba16float") [:code :gpu :encode :blendable?])))
    (is (= {:code 4 :gpu "rgba32float" :encode :linear :blendable? false}
           (select-keys (pipeline/format-spec "rgba32float") [:code :gpu :encode :blendable?]))))
  (testing "submit-webgpu! rejects with :not-ready while device is :initializing"
    (let [canvas #js {:width 64 :height 64}
          state (device/canvas-state canvas)
          lowered (lower/lower-frame [{:op/kind :draw/fill-rect :rect [0 0 8 8] :color [1 0 0 1]}]
                                     (lower-opts 64 64))]
      (swap! state assoc :state :initializing)
      (is (= :not-ready (:dao.postgraphics/reason (rejection-data #(webgpu/submit-webgpu! canvas lowered)))))
      (swap! state assoc :state :unsupported)
      (is (= -8 (:code (rejection-data #(webgpu/submit-webgpu! canvas lowered)))))))
  (testing "unkeyed rgba uploads release per frame while residency budget evicts LRU & rejects -7"
    (let [{:keys [canvas state log]} (recording-rig {:width 64 :height 64})
          unkeyed {:rgba (js/Uint8Array. (vec (repeat 16 255))) :width 2 :height 2}
          k1 {:rgba (js/Uint8Array. (vec (repeat 16 10))) :width 2 :height 2 :cache-key :k1}
          k2 {:rgba (js/Uint8Array. (vec (repeat 16 20))) :width 2 :height 2 :cache-key :k2}
          draw-img (fn [src]
                     (lower/lower-frame [{:op/kind :draw/image :image/source src :rect [0 0 4 4]}]
                                        (lower-opts 64 64)))]
      (webgpu/submit-webgpu! canvas (draw-img unkeyed) {:gpu-texture-budget-bytes 32})
      (webgpu/submit-webgpu! canvas (draw-img unkeyed) {:gpu-texture-budget-bytes 32})
      (is (empty? (:texture-cache @state)) "unkeyed rgba arrays must not enter :texture-cache")
      (is (>= (count (:destroyed-textures @log)) 2) "unkeyed textures destroy at frame end")
      ;; Eviction across frames: budget=20 fits one 16-byte texture, evicts :k1 when :k2 arrives next frame
      (webgpu/submit-webgpu! canvas (draw-img k1) {:gpu-texture-budget-bytes 20})
      (is (= #{:k1} (set (keys (:texture-cache @state)))))
      (webgpu/submit-webgpu! canvas (draw-img k2) {:gpu-texture-budget-bytes 20})
      (is (= #{:k2} (set (keys (:texture-cache @state)))))
      ;; Oversized within one frame rejects -7 :wgpu/resource-budget-exceeded before GPU allocation
      (let [before-tex (count (:textures @log))
            both (lower/lower-frame [{:op/kind :draw/image :image/source k2 :rect [0 0 4 4]}
                                     {:op/kind :draw/image :image/source k1 :rect [4 0 4 4]}]
                                    (lower-opts 64 64))
            err (rejection-data #(webgpu/submit-webgpu! canvas both {:gpu-texture-budget-bytes 20}))
            huge {:rgba (js/Uint8Array. (vec (repeat 64 255))) :width 4 :height 4 :cache-key :huge}
            huge-err (rejection-data #(webgpu/submit-webgpu! canvas (draw-img huge)
                                                             {:gpu-texture-budget-bytes 20}))]
        (is (= -7 (:code err)))
        (is (= :wgpu/resource-budget-exceeded (:dao.postgraphics/reason err)))
        (is (= -7 (:code huge-err)))
        (is (= :wgpu/resource-budget-exceeded (:dao.postgraphics/reason huge-err)))
        (is (zero? (- (count (:textures @log)) before-tex)))))))


(deftest phase3-mesh-2d-uint16-padding-uint32-and-empty-noop
  (testing "untextured & textured :draw/mesh-2d upload Uint16 (2B padded when odd) and Uint32, while empty elides"
    (let [{:keys [canvas log]} (recording-rig {:width 128 :height 128})
          tex {:rgba (js/Uint8Array. [255 0 0 255]) :width 1 :height 1 :cache-key :mesh-tex}
          odd-u16 [{:op/kind :draw/mesh-2d
                    :vertices [[0 0] [10 0] [10 10]]
                    :indices [[0 1 2]]
                    :color [1 0 0 1]}]
          textured-u16 [{:op/kind :draw/mesh-2d
                         :vertices [[0 0] [10 0] [10 10] [0 10]]
                         :indices [[0 1 2] [0 2 3]]
                         :uvs [[0 0] [1 0] [1 1] [0 1]]
                         :texture/source tex}]
          huge-verts (vec (map (fn [i] [(double (mod i 128)) (double (quot i 128))]) (range 65536)))
          huge-u32 [{:op/kind :draw/mesh-2d
                     :vertices huge-verts
                     :indices [[0 1 65535]]
                     :color [0 1 0 1]}]
          empty-mesh [{:op/kind :draw/mesh-2d :vertices [[0 0] [10 0] [10 10]] :indices []}]]
      (webgpu/submit-webgpu! canvas (lower/lower-frame odd-u16 (lower-opts 128 128)))
      (let [p0 (first (:passes @log))
            idx-buf (first (filter #(= 16 (:usage %)) (:buffers @log)))
            idx-cmd (first (filter #(= :index-buffer (first %)) (:commands p0)))
            draw-cmd (first (filter #(= :draw-indexed (first %)) (:commands p0)))]
        (is (= 8 (:size idx-buf)) "3 u16 indices pad +2 bytes to 8 bytes")
        (is (= "uint16" (nth idx-cmd 2)))
        (is (= [3 1 0 0 0] (second draw-cmd))))
      (webgpu/submit-webgpu! canvas (lower/lower-frame textured-u16 (lower-opts 128 128)))
      (let [p1 (second (:passes @log))
            bg-slots (mapv second (filter #(= :bind-group (first %)) (:commands p1)))
            idx-cmd (first (filter #(= :index-buffer (first %)) (:commands p1)))
            draw-cmd (first (filter #(= :draw-indexed (first %)) (:commands p1)))]
        (is (= [0 1] bg-slots))
        (is (= "uint16" (nth idx-cmd 2)))
        (is (= [6 1 0 0 0] (second draw-cmd))))
      (webgpu/submit-webgpu! canvas (lower/lower-frame huge-u32 (lower-opts 128 128)))
      (let [p2 (nth (:passes @log) 2)
            idx-cmd (first (filter #(= :index-buffer (first %)) (:commands p2)))
            draw-cmd (first (filter #(= :draw-indexed (first %)) (:commands p2)))]
        (is (= "uint32" (nth idx-cmd 2)))
        (is (= [3 1 0 0 0] (second draw-cmd))))
      (let [bufs-before (count (:buffers @log))]
        (webgpu/submit-webgpu! canvas (lower/lower-frame empty-mesh (lower-opts 128 128)))
        (let [p3 (peek (:passes @log))]
          (is (empty? (filter #(#{:draw :draw-indexed} (first %)) (:commands p3))))
          (is (= bufs-before (count (:buffers @log)))))))))


(deftest phase3-instanced-2d-chunking-storage-binding-and-draws
  (testing "instanced :draw/image and :draw/mesh-2d emit INSTANCED_2D shader, UNORM8 storage chunks, and @group(2)"
    (let [{:keys [canvas state log]} (recording-rig {:width 128 :height 128})
          tex {:rgba (js/Uint8Array. [255 255 255 255]) :width 1 :height 1 :cache-key :inst-tex}
          _ (swap! state assoc-in [:capabilities :min_storage_buffer_offset_alignment] 256)
          _ (swap! state assoc-in [:capabilities :max_storage_buffer_binding_size] 144)
          img-frame [{:op/kind :draw/image
                      :image/source tex
                      :rect [0 0 10 10]
                      :instances [{:pos-scale [0 0 1 1] :color [1.0 0.0 0.5 0.5]}
                                  {:pos-scale [10 0 2 2] :rotation 0.5 :color [0.0 1.0 0.0 1.0]}
                                  {:pos-scale [20 0 1 1] :color [0.0 0.0 1.0 1.0]}]}]
          mesh-frame [{:op/kind :draw/mesh-2d
                       :vertices [[0 0] [10 0] [10 10]]
                       :indices [[0 1 2]]
                       :instances [{:pos-scale [5 5 1 1] :color [1 0 0 1]}
                                   {:pos-scale [15 5 1 1] :color [0 1 0 1]}]}]]
      ;; max_binding_size 144 => (144 - 48)/48 = 2 instances per chunk => 2 chunks ([2, 1]).
      (webgpu/submit-webgpu! canvas (lower/lower-frame img-frame (lower-opts 128 128)))
      (let [p0 (first (:passes @log))
            draws (filterv #(= :draw (first %)) (:commands p0))
            sbuf (last (filter #(= 128 (:usage %)) (:buffers @log)))
            arr (get (:buffer-arrays @log) (:id sbuf))
            dv (js/DataView. arr)
            g2-bindings (filterv #(some (fn [e] (some? (get-in e [:resource :offset]))) (:entries %))
                                 (:bind-groups @log))]
        (is (some #(>= (.indexOf ^string (:code %) "var<storage, read> inst : InstanceBuffer;") 0)
                  (:shaders @log)))
        ;; Chunk 0 has count=2, total size 256 (padded to 256 align) + Chunk 1 96 bytes = 352 bytes.
        (is (= 352 (:size sbuf)))
        (is (= 2 (.getUint32 dv 0 true)))
        ;; Quantized UNORM8 color [1.0 0.0 0.5 0.5] -> [255 0 128 128] at offset 48 + 36 = 84.
        (is (= [255 0 128 128]
               [(.getUint8 dv 84) (.getUint8 dv 85) (.getUint8 dv 86) (.getUint8 dv 87)]))
        ;; Chunk 1 header at aligned offset 256 has count=1.
        (is (= 1 (.getUint32 dv 256 true)))
        (is (= [{:offset 0 :size 144} {:offset 256 :size 96}]
               (mapv #(select-keys (get-in % [:entries 0 :resource]) [:offset :size]) g2-bindings)))
        (is (= [[6 2 0 0] [6 1 0 0]] (mapv second draws))))
      (webgpu/submit-webgpu! canvas (lower/lower-frame mesh-frame (lower-opts 128 128)))
      (let [p1 (second (:passes @log))
            idx-draws (filterv #(= :draw-indexed (first %)) (:commands p1))]
        (is (= [[3 2 0 0 0]] (mapv second idx-draws)))))))


(deftest phase3-stencil-clip-attachments-pipelines-and-stack
  (testing "sequence-planned depth24plus-stencil8 promotion, fs_stencil writeMask 0, and nested push/draw/pop"
    (let [{:keys [canvas log]} (recording-rig {:width 128 :height 128})
          frame [{:op/kind :clip/push-oriented-rect :rect [10 10 40 40]}
                 {:op/kind :transform/push :rotate 0.25}
                 {:op/kind :clip/push-path :segments [[:move-to 0 0] [:line-to 30 0] [:line-to 15 30] [:close]]}
                 {:op/kind :draw/fill-rect :rect [0 0 20 20] :color [1 0 0 1]}
                 {:op/kind :clip/pop}
                 {:op/kind :transform/pop}
                 {:op/kind :draw/fill-rect :rect [0 0 20 20] :color [0 1 0 1]}
                 {:op/kind :clip/pop}
                 {:op/kind :draw/fill-rect :rect [0 0 10 10] :color [0 0 1 1]}]
          lowered (lower/lower-frame frame (lower-opts 128 128))]
      (webgpu/submit-webgpu! canvas lowered)
      (let [p0 (first (:passes @log))
            ds-tex (first (filter #(= "depth24plus-stencil8" (:format %)) (:textures @log)))
            ds-att (get-in p0 [:descriptor :depthStencilAttachment])
            cmds (:commands p0)
            refs (mapv second (filter #(= :stencil-ref (first %)) cmds))
            stencil-pipes (filterv #(= "fs_stencil" (get-in % [:fragment :entryPoint]))
                                   (:pipelines @log))
            tested-pipe (first (filter #(and (= "depth24plus-stencil8"
                                                (get-in % [:depthStencil :format]))
                                             (= "keep"
                                                (get-in % [:depthStencil :stencilFront :passOp]))
                                             (zero? (get-in % [:depthStencil :stencilWriteMask])))
                                       (:pipelines @log)))]
        (is (some? ds-tex))
        (is (= "clear" (:stencilLoadOp ds-att)))
        (is (= "store" (:stencilStoreOp ds-att)))
        (is (= 0 (:stencilClearValue ds-att)))
        (is (seq stencil-pipes))
        (is (every? #(= 0 (get-in % [:fragment :targets 0 :writeMask])) stencil-pipes))
        (is (some #(= "increment-clamp" (get-in % [:depthStencil :stencilFront :passOp]))
                  stencil-pipes))
        (is (some #(= "decrement-clamp" (get-in % [:depthStencil :stencilFront :passOp]))
                  stencil-pipes))
        (is (some? tested-pipe))
        ;; Push clip 0 (ref 0) -> Push clip 1 (ref 1) -> Draw 1 (ref 2)
        ;; -> Pop clip 1 (ref 2) -> Draw 2 (ref 1) -> Pop clip 0 (ref 1).
        (is (= [0 1 2 2 1 1] refs))))))


(defn- clipped-draw-frames
  []
  (let [camera {:op/kind :camera3d/set :camera3d/projection :orthographic
                :camera3d/left 0 :camera3d/right 64 :camera3d/bottom 0 :camera3d/top 64
                :camera3d/near 0.1 :camera3d/far 10}
        clip {:op/kind :clip/push-path
              :segments [[:move-to 8 8] [:line-to 56 8] [:line-to 8 56] [:close]]}
        clipped (fn [setup draw]
                  (lower/lower-frame
                    (into (conj setup {:op/kind :frame/clear :color [0 0 0 1]})
                          [clip draw {:op/kind :clip/pop}])
                    (lower-opts 64 64)))]
    [[:triangle (clipped [camera] {:op/kind :draw3d/mesh
                                   :vertices [[0 0 -2] [64 0 -2] [64 64 -2]]
                                   :indices [[0 1 2]] :fill [1 0 0 1]
                                   :lighting-enabled false})]
     [:line (clipped [camera] {:op/kind :draw3d/lines
                               :vertices [[0 16.5 -2] [64 16.5 -2]]
                               :edges [[0 1]] :color [1 0 0 1]})]
     [:post (clipped [{:op/kind :target/push :target/id :color
                       :target/width 64 :target/height 64}
                      {:op/kind :draw/fill-rect :rect [0 0 64 64] :color [1 0 0 1]}
                      {:op/kind :target/pop}]
                     {:op/kind :draw/post :post/kernel :tonemap-reinhard-r1
                      :post/inputs {:color :color} :post/params {:exposure 1.0}})]]))


(deftest clipped-triangle-line-and-post-encode-stencil-state
  (doseq [[kind frame] (clipped-draw-frames)]
    (testing (name kind)
      (let [{:keys [canvas log]} (recording-rig {:width 64 :height 64})]
        (webgpu/submit-webgpu! canvas frame)
        (let [pipelines (into {} (map (juxt :id identity)) (:pipelines @log))
              cmds (:commands (last (:passes @log)))
              relevant (filterv #(#{:pipeline :stencil-ref :draw :draw-indexed} (first %)) cmds)
              draw-index (first (keep-indexed (fn [i [op pid]]
                                                (when (and (= :pipeline op)
                                                           (not= "fs_stencil" (get-in pipelines [pid :fragment :entryPoint])))
                                                  i))
                                              relevant))
              pipe (get pipelines (second (nth relevant draw-index)))
              last-ref (last (filter #(= :stencil-ref (first %)) (take (+ draw-index 1) relevant)))
              next-cmd (nth relevant (inc draw-index))]
          (is (= "equal" (get-in pipe [:depthStencil :stencilFront :compare])))
          (is (= [:stencil-ref 1] (if (= :stencil-ref (first next-cmd)) next-cmd last-ref))))))))


(defn- read-clipped-frame!
  [^js gpu-device frame]
  (let [queue (.-queue gpu-device)
        surface (.createTexture gpu-device #js {:size #js [64 64] :format "rgba8unorm" :usage 17})
        context #js {:configure (fn [_]) :getCurrentTexture (fn [] surface)}
        canvas #js {:width 64 :height 64 :getContext (fn [_] context)}
        readback (.createBuffer gpu-device #js {:size (* 64 256) :usage 9})]
    (.pushErrorScope gpu-device "validation")
    (device/install-device! (device/canvas-state canvas) canvas gpu-device
                            (pipeline/capabilities {}) "rgba8unorm")
    (webgpu/submit-webgpu! canvas frame)
    (let [encoder (.createCommandEncoder gpu-device)]
      (.copyTextureToBuffer encoder #js {:texture surface}
                            #js {:buffer readback :bytesPerRow 256} #js [64 64])
      (.submit queue #js [(.finish encoder)]))
    (-> (.popErrorScope gpu-device)
        (.then (fn [err]
                 (when err (throw (js/Error. (.-message err))))
                 (.mapAsync readback 1)))
        (.then (fn []
                 (let [pixels (js/Uint8Array. (.getMappedRange readback))
                       red (fn [x] (aget pixels (+ (* 47 256) (* 4 x))))]
                   [(red 20) (red 52)])))
        (.finally (fn []
                    (.destroy readback)
                    (.destroy surface))))))


(deftest clipped-triangle-line-and-post-pixels
  ;; The Node lane checks the command stream above. A browser runs the same
  ;; lowered frames on WebGPU and reads back one covered pixel on each side.
  (when (exists? js/document)
    (async done
           (-> (js/Promise.resolve)
               (.then #(.requestAdapter (.-gpu js/navigator)))
               (.then #(.requestDevice %))
               (.then (fn [gpu-device]
                        (-> (js/Promise.all
                              (into-array
                                (for [[kind frame] (clipped-draw-frames)]
                                  (-> (read-clipped-frame! gpu-device frame)
                                      (.then (fn [[inside outside]]
                                               (is (pos? inside) (str kind " inside"))
                                               (is (zero? outside) (str kind " outside"))))))))
                            (.finally #(.destroy gpu-device)))))
               (.catch #(is false (str "WebGPU readback failed: " %)))
               (.finally done)))))


(deftest xr-eye-preflight-waits-for-webgpu-readiness
  (let [canvas #js {}
        state (device/canvas-state canvas)
        frame (second (first (clipped-draw-frames)))
        provider-calls (atom [])
        opts {:eye-targets (fn [eye] (swap! provider-calls conj eye) nil)}]
    (with-redefs [device/start-init! (fn [state-atom _] (swap! state-atom assoc :state :initializing))]
      (doseq [initial-state [:idle :initializing]]
        (swap! state assoc :state initial-state)
        (let [err (rejection-data #(webgpu/submit-webgpu! canvas frame opts))]
          (is (= :not-ready (:dao.postgraphics/reason err)))
          (is (= :initializing (:state @state)))
          (is (empty? @provider-calls)))))))


(deftest unclipped-xr-eye-defaults-to-depth24plus
  (let [{:keys [canvas log]} (recording-rig {:width 64 :height 64})
        target {:view #js {} :depth-view #js {} :width 64 :height 64}
        frame (lower/lower-frame [{:op/kind :draw/fill-rect :rect [0 0 8 8]
                                   :color [1 0 0 1]}]
                                 (lower-opts 64 64))]
    (doseq [attachment [:depth-view :view]]
      (let [before @log
            err (rejection-data
                  #(webgpu/submit-webgpu! canvas frame
                                          {:eye-targets {:left target :right (dissoc target attachment)}}))]
        (is (= [-8 :right] ((juxt :code :xr/eye) err)))
        (is (= before @log))))
    (webgpu/submit-webgpu! canvas frame {:eye-targets (constantly target)})
    (is (= 2 (count (:passes @log))))
    (is (= 1 (:submits @log)))
    (is (= ["depth24plus"] (mapv #(get-in % [:depthStencil :format]) (:pipelines @log))))))


(deftest native-xr-eye-depth-stencil-contract
  (let [{:keys [canvas device log]} (recording-rig {:width 64 :height 64})
        layer #js {:textureWidth 64 :textureHeight 64}
        projection-opts (atom nil)
        view #js {}
        binding #js {:getPreferredColorFormat (constantly "bgra8unorm")
                     :createProjectionLayer (fn [opts] (reset! projection-opts opts) layer)
                     :getViewSubImage (fn [_ ^js eye]
                                        #js {:getViewDescriptor (constantly #js {})
                                             :colorTexture #js {:width 64 :height 64
                                                                :createView (constantly view)}
                                             :depthStencilTexture (when-not (.-noDepth eye)
                                                                    #js {:format (.-depthStencilFormat @projection-opts)
                                                                         :createView (constantly view)})
                                             :viewport #js {:x 0 :y 0 :width 64 :height 64}})}
        old-binding (aget js/globalThis "XRGPUBinding")]
    (try
      (aset js/globalThis "XRGPUBinding" (fn [_ _] binding))
      (let [session #js {:updateRenderState (fn [_])}
            presenter ((xr/native-presenter device) session)
            target ((:eye-target presenter) #js {})
            no-depth ((:eye-target presenter) #js {:noDepth true})
            frame (second (first (clipped-draw-frames)))
            baseline @log]
        (is (= "depth24plus-stencil8" (.-depthStencilFormat @projection-opts)))
        (is (= "depth24plus-stencil8" (:depth-format target)))
        (is (identical? view (:depth-view target)))
        (is (nil? (:depth-view no-depth)))
        (is (nil? (:depth-format no-depth)))
        (doseq [bad-target [(dissoc target :depth-format)
                            (assoc target :depth-format "depth24plus")
                            (dissoc target :depth-view)
                            no-depth]]
          (let [err (rejection-data
                      #(webgpu/submit-webgpu! canvas frame
                                              {:eye-targets {:left target :right bad-target}}))]
            (is (= [-8 :stencil-clip :right] ((juxt :code :capability :xr/eye) err)))
            (is (= baseline @log) "preflight rejects before encoding either eye")))
        (webgpu/submit-webgpu! canvas frame {:eye-targets (constantly target)})
        (is (= 1 (:submits @log)))
        (is (= ["clear" "clear"]
               (mapv #(get-in % [:descriptor :depthStencilAttachment :stencilLoadOp])
                     (:passes @log)))))
      (finally
        (if (undefined? old-binding)
          (js-delete js/globalThis "XRGPUBinding")
          (aset js/globalThis "XRGPUBinding" old-binding))))))


(deftest phase4-webgpu-glyph-2d-msdf-halo-and-multi-run
  (testing "WebGPU dispatches MSDF halo text via wgsl/glyph-2d and emits Parameters + per-q_g runs"
    (let [{:keys [canvas log]} (recording-rig {:width 128 :height 128})
          rgba (bytes/from-vector (vec (repeat (* 4 64 64) 220)))
          aniso-msdf {:atlas/id :web/msdf :atlas/generation 1 :atlas/kind :msdf
                      :atlas/width 64 :atlas/height 64 :atlas/px-range 4.0 :atlas/em-size 20.0
                      :atlas/line-height 24.0 :atlas/pad-px 2.0
                      :atlas/texture {:width 64 :height 64 :rgba rgba}
                      :atlas/fallback 0x41
                      :atlas/glyphs {0x41 {:advance 12.0 :bearing-x 0.0 :bearing-y 16.0 :qw 12.0 :qh 20.0
                                           :u0 (/ 4.0 64.0) :v0 (/ 2.0 64.0) :u1 (/ 28.0 64.0) :v1 (/ 62.0 64.0)}
                                     0x42 {:advance 12.0 :bearing-x 0.0 :bearing-y 16.0 :qw 12.0 :qh 20.0
                                           :u0 (/ 32.0 64.0) :v0 (/ 2.0 64.0) :u1 (/ 56.0 64.0) :v1 (/ 62.0 64.0)}}}
          frame [{:op/kind :transform/push :scale [1.0 4.0]}
                 {:op/kind :draw/text :text "AABB" :position [0 0] :font-size 20.0
                  :font/atlas aniso-msdf :halo-width 0.8 :halo-color [1 0 0 1]
                  :path [[0 0] [24 0] [24 48]] :glyphs-transform? true}
                 {:op/kind :transform/pop}]
          lowered (lower/lower-frame frame (lower-opts 128 128))]
      (testing "GPU-backed glyph atlases reject the entire frame before encoding"
        (let [gpu-atlas (assoc aniso-msdf :atlas/texture [:atlas :web/msdf 1])
              gpu-frame (assoc-in frame [1 :font/atlas] gpu-atlas)
              before @log
              err (rejection-data #(webgpu/submit-webgpu! canvas (lower/lower-frame gpu-frame (lower-opts 128 128))))]
          (is (= :wgpu/unsupported (:dao.postgraphics/reason err)))
          (is (= :gpu-font-atlas (:capability err)))
          (is (= before @log))))
      (webgpu/submit-webgpu! canvas lowered)
      (let [shader-codes (map :code (:shaders @log))
            pass-cmds (mapcat :commands (:passes @log))
            draws (filterv #(= :draw (first %)) pass-cmds)]
        (is (some #(= wgsl/glyph-2d %) shader-codes))
        (is (= [[12 1 0 0] [12 1 12 0]] (mapv second draws))
            "Contiguous equal-q_g runs issue two slice draws over shared vertex buffer")
        (is (some #(and (= 64 (:width %)) (= 64 (:height %))) (:writes @log)))))))
