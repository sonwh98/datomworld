(ns dao.nao.wgpu.web.encode
  "Translate an admitted GPU closure into WebGPU encoders and descriptors."
  (:require [dao.nao.wgpu.boundary :as boundary]
            [dao.nao.wgpu.word :as word]
            [dao.stream.base64 :as base64]))


(defn number
  [x]
  (if (vector? x)
    (let [[lo hi] x] (+ lo (* hi word/base)))
    x))


(defn- flags
  [values bits]
  (reduce bit-or 0 (map bits values)))


(defn- fields
  [m mapping]
  (reduce-kv (fn [out k target]
               (if (contains? m k)
                 (let [x (get m k)]
                   (assoc out target (if (keyword? x) (name x) x)))
                 out))
             {} mapping))


(defn buffer
  [^js device size usage]
  (.createBuffer device #js {:size (number size)
                             :usage (flags usage {:map-read 1 :copy-src 4 :copy-dst 8
                                                  :index 16 :vertex 32 :uniform 64 :storage 128})}))


(defn texture
  [^js device {:keys [extent format usage mips samples view-formats]}]
  (.createTexture device
                  (clj->js {:size extent :format (name format) :mipLevelCount mips
                            :sampleCount samples :viewFormats (mapv name view-formats)
                            :usage (flags usage {:copy-src 1 :copy-dst 2 :sampled 4
                                                 :storage-binding 8 :render-attachment 16})})))


(defn- gpu-object
  [{:keys [boundary objects]} {:keys [resource]}]
  (get @objects (get-in boundary [:resources resource])))


(defn- description
  [{:keys [boundary]} {:keys [resource format]}]
  (let [desc (get-in boundary [:backings (get-in boundary [:resources resource])])]
    (cond-> desc format (assoc :format format))))


(defn- view
  [env ref]
  (.createView ^js (gpu-object env ref)
               (clj->js
                 (merge {:dimension (name (or (:dimension ref) :2d))
                         :mipLevelCount 1 :arrayLayerCount 1}
                        (fields ref {:format :format :aspect :aspect :mip :baseMipLevel
                                     :mips :mipLevelCount :layer :baseArrayLayer
                                     :layers :arrayLayerCount})))))


(defn- texture-copy
  [texture {:keys [mip layer origin aspect]}]
  (clj->js {:texture texture :mipLevel (or mip 0)
            :origin (or origin [0 0 (or layer 0)]) :aspect (name (or aspect :all))}))


(defn- layout
  [m offset]
  (clj->js (assoc (fields m {:bytes-per-row :bytesPerRow :rows-per-image :rowsPerImage})
                  :offset (number (or offset 0)))))


(defn write!
  [^js queue gpu {:keys [kind extent]} {:keys [data offset] :as upload}]
  (let [bytes (base64/decode data)]
    (case kind
      :buffer (.writeBuffer queue gpu (number (or offset 0)) bytes)
      :texture (.writeTexture queue (texture-copy gpu upload) bytes
                              (layout (:layout upload) (get-in upload [:layout :offset]))
                              (clj->js (or (:extent upload) extent))))))


(defn- group-layouts
  [^js device bindings]
  (let [groups (group-by (comp first first) bindings)]
    (mapv (fn [g]
            (.createBindGroupLayout
              device
              (clj->js
                {:entries
                 (mapv (fn [[[_ binding] kind stages opts]]
                         (let [{:keys [dynamic? min-size sample dim multisampled? access format]} opts]
                           (merge
                             {:binding binding :visibility (flags stages {:vertex 1 :fragment 2 :compute 4})}
                             (case kind
                               (:uniform :storage :read-only-storage)
                               {:buffer (cond-> {:type (name kind) :hasDynamicOffset (boolean dynamic?)}
                                          min-size (assoc :minBindingSize (number min-size)))}
                               :sampler {:sampler {:type (name (:kind opts))}}
                               :texture {:texture {:sampleType (name sample) :viewDimension (name dim)
                                                   :multisampled (boolean multisampled?)}}
                               :storage-texture {:storageTexture {:access (name access) :format (name format)
                                                                  :viewDimension (name dim)}}
                               :external {:externalTexture {}}))))
                       (sort-by first (get groups g)))})))
          (range (inc (reduce max -1 (keys groups)))))))


(defn- gpu-sampler
  [^js device desc]
  (.createSampler device
                  (clj->js
                    (merge (when-let [mode (:address desc)]
                             (zipmap [:addressModeU :addressModeV :addressModeW] (repeat (name mode))))
                           (fields desc {:address-u :addressModeU :address-v :addressModeV
                                         :address-w :addressModeW :mag :magFilter :min :minFilter
                                         :mipmap :mipmapFilter :lod-min :lodMinClamp
                                         :lod-max :lodMaxClamp :compare :compare})))))


(defn- slice
  [{:keys [size offset]}]
  (cond-> {:offset (number (or offset 0))}
    size (assoc :size (number size))))


(defn- bind-resource
  [{:keys [^js device] :as env} kind opts {:keys [sampler] :as ref}]
  (case kind
    :sampler (gpu-sampler device sampler)
    (:texture :storage-texture) (view env (assoc ref :dimension (:dim opts)))
    :external (gpu-object env ref)
    (assoc (slice ref) :buffer (gpu-object env ref))))


(defn- blend
  [desc]
  (fields desc {:operation :operation :src-factor :srcFactor :dst-factor :dstFactor}))


(defn- target-state
  [{:keys [format write-mask] :as desc}]
  (cond-> {:format (name format)}
    write-mask (assoc :writeMask (flags write-mask {:red 1 :green 2 :blue 4 :alpha 8}))
    (:blend desc) (assoc :blend (update-vals (:blend desc) blend))))


(defn- stencil
  [desc]
  (fields desc {:compare :compare :fail :failOp :depth-fail :depthFailOp :pass :passOp}))


(defn- depth-state
  [desc]
  (merge (fields desc {:format :format :compare :depthCompare :write? :depthWriteEnabled
                       :bias :depthBias :bias-slope-scale :depthBiasSlopeScale :bias-clamp :depthBiasClamp
                       :stencil-read-mask :stencilReadMask :stencil-write-mask :stencilWriteMask})
         (when-let [f (:stencil-front desc)] {:stencilFront (stencil f)})
         (when-let [f (:stencil-back desc)] {:stencilBack (stencil f)})))


(defn- vertex-layout
  [{:keys [stride step attrs]}]
  {:arrayStride stride :stepMode (name step)
   :attributes (mapv (fn [[loc offset format]]
                       {:shaderLocation loc :offset offset :format (name format)}) attrs)})


(defn- formats
  [env surface {:keys [colors depth-stencil]}]
  (let [colors (mapv #(if (= :surface (:target %)) surface (description env (:target %))) colors)
        depth (when depth-stencil (description env (:target depth-stencil)))]
    [(mapv :format colors) (:format depth) (or (:samples (first colors)) (:samples depth) 1)]))


(defn- pipeline
  [{:keys [^js device boundary objects]} step formats {:keys [program entry state constants] :as op}]
  (let [{:keys [bindings module vertex] :as spec} (get-in boundary [:programs program])
        key (boundary/pipeline-key spec (assoc step :formats formats) op)]
    (or (get @objects key)
        (let [layouts (group-layouts device bindings)
              layout (.createPipelineLayout device (clj->js {:bindGroupLayouts layouts}))
              module (get @objects module)
              stage (fn [entry] {:module module :entryPoint entry :constants (update-vals (or constants {}) :value)})
              [color-formats depth-format samples] formats
              pipeline (case (:kind step)
                         :compute (.createComputePipeline device (clj->js {:layout layout :compute (stage entry)}))
                         :render (.createRenderPipeline
                                   device
                                   (clj->js
                                     (cond-> {:layout layout
                                              :vertex (assoc (stage (:vertex entry)) :buffers (mapv vertex-layout vertex))
                                              :primitive (fields state {:topology :topology :cull :cullMode
                                                                        :front-face :frontFace
                                                                        :strip-index-format :stripIndexFormat})
                                              :multisample (merge {:count samples}
                                                                  (fields (:multisample state)
                                                                          {:mask :mask :alpha-to-coverage? :alphaToCoverageEnabled}))}
                                       (:fragment entry)
                                       (assoc :fragment (assoc (stage (:fragment entry)) :targets
                                                               (mapv target-state (or (:targets state)
                                                                                      (mapv #(hash-map :format %) color-formats)))))
                                       depth-format
                                       (assoc :depthStencil
                                              (depth-state (or (:depth-stencil state)
                                                               {:format depth-format :compare :always :write? false})))))))
              result {:pipeline pipeline :layouts layouts}]
          (swap! objects assoc key result)
          result))))


(defn- prepare-op
  [{:keys [^js device boundary] :as env} step formats {:keys [program bind] :as op}]
  (let [{:keys [pipeline layouts]} (pipeline env step formats op)
        declarations (get-in boundary [:programs program :bindings])
        groups (group-by (comp first first) declarations)]
    (assoc op :pipeline pipeline
           :groups
           (mapv (fn [idx layout]
                   (let [entries (sort-by first (get groups idx))]
                     [idx (.createBindGroup
                            device (clj->js {:layout layout
                                             :entries (mapv (fn [[slot kind _ opts]]
                                                              {:binding (second slot)
                                                               :resource (bind-resource env kind opts (get bind slot))})
                                                            entries)}))
                      (into-array (keep (fn [[slot _ _ opts]]
                                          (when (:dynamic? opts) (get-in bind [slot :dynamic-offset] 0)))
                                        entries))]))
                 (range) layouts))))


(defn- render-extent
  [env surface {:keys [colors depth-stencil]}]
  (let [target (or (:target (first colors)) (:target depth-stencil))]
    (if (= :surface target)
      (:extent surface)
      (let [[w h] (:extent (description env target))
            scale (js/Math.pow 2 (get target :mip 0))]
        [(max 1 (quot w scale)) (max 1 (quot h scale))]))))


(defn- draw!
  [env ^js pass {:keys [vertices index viewport scissor blend-constant draw extent] :as op}]
  (doseq [[slot ref] vertices]
    (let [{:keys [offset size]} (slice ref)
          b (gpu-object env ref)]
      (if size (.setVertexBuffer pass slot b offset size) (.setVertexBuffer pass slot b offset))))
  (when index
    (let [{:keys [offset size]} (slice index)
          b (gpu-object env index)
          format (name (:format index))]
      (if size (.setIndexBuffer pass b format offset size) (.setIndexBuffer pass b format offset))))
  (let [[w h] extent
        [vx vy vw vh n f] (or viewport [0 0 w h 0 1])
        [sx sy sw sh] (or scissor [0 0 w h])]
    (.setViewport pass vx vy vw vh n f)
    (.setScissorRect pass sx sy sw sh)
    (.setBlendConstant pass (clj->js (or blend-constant [0 0 0 0]))))
  (.setStencilReference pass (:dao.nao.wgpu/stencil-reference op))
  (let [{:keys [count instances first first-instance base-vertex indexed?]
         :or {instances 1 first 0 first-instance 0 base-vertex 0}} draw]
    (if indexed?
      (.drawIndexed pass count instances first base-vertex first-instance)
      (.draw pass count instances first first-instance))))


(defn- commands!
  [env ^js pass ops]
  (doseq [{:keys [pipeline groups dispatch] :as op} ops]
    (.setPipeline pass pipeline)
    (doseq [[idx group offsets] groups]
      (.setBindGroup pass idx group offsets))
    (if dispatch
      (let [[x y z] dispatch] (.dispatchWorkgroups pass x y z))
      (draw! env pass op)))
  (.end pass))


(defn- color-attachment
  [target-view {:keys [target resolve] :as color}]
  (cond-> (assoc (fields color {:load :loadOp :store :storeOp :clear :clearValue})
                 :view (target-view target))
    resolve (assoc :resolveTarget (target-view resolve))))


(defn- depth-attachment
  [target-view {:keys [target] :as depth}]
  (assoc (fields depth {:depth-load :depthLoadOp :depth-store :depthStoreOp :depth-clear :depthClearValue
                        :depth-read-only? :depthReadOnly :stencil-load :stencilLoadOp
                        :stencil-store :stencilStoreOp :stencil-clear :stencilClearValue
                        :stencil-read-only? :stencilReadOnly})
         :view (target-view target)))


(defn- buffer-copy
  [gpu layout-data offset]
  (let [desc (layout layout-data offset)]
    (aset desc "buffer" gpu)
    desc))


(defn- copy!
  [env ^js encoder {:keys [op source destination size extent layout]}]
  (let [src (gpu-object env source)
        dst (gpu-object env destination)
        pitch (number (or (:offset layout) 0))
        src-off (number (get source :offset 0))
        dst-off (number (get destination :offset 0))
        extent (clj->js extent)]
    (case op
      :buffer-to-buffer (.copyBufferToBuffer encoder src src-off dst dst-off (number size))
      :buffer-to-texture (.copyBufferToTexture encoder (buffer-copy src layout (+ src-off pitch))
                                               (texture-copy dst destination) extent)
      :texture-to-buffer (.copyTextureToBuffer encoder (texture-copy src source)
                                               (buffer-copy dst layout (+ dst-off pitch)) extent)
      :texture-to-texture (.copyTextureToTexture encoder (texture-copy src source)
                                                 (texture-copy dst destination) extent))))


(defn prepare-pass
  [env surface steps]
  (mapv (fn [{:keys [kind ops] :as step}]
          (if (= :copy kind)
            step
            (let [signature (when (= :render kind) (formats env surface step))
                  extent (when signature (render-extent env surface step))]
              (assoc step :ops (mapv #(prepare-op env step signature (assoc % :extent extent)) ops)))))
        steps))


(defn prepare-uploads
  "Use one ledger-charged mapped staging slab for the whole pass. When a
   staging key is reused, only destination copies are rebuilt."
  [{:keys [^js device objects] :as env} uploads key]
  (when (seq uploads)
    (let [[size copies] (reduce (fn [[offset copies] ref]
                                  (let [layout (boundary/aligned-upload (description env ref) ref)]
                                    [(+ offset (:charge layout))
                                     (conj copies (assoc layout :offset offset :ref ref))]))
                                [0 []] uploads)
          gpu (or (get @objects key)
                  (let [^js gpu (.createBuffer device #js {:size size :usage 4 :mappedAtCreation true})]
                    (try
                      (let [dst (js/Uint8Array. (.getMappedRange gpu))]
                        (doseq [{:keys [ref offset row-bytes rows pitch extent]} copies]
                          (let [^js src (base64/decode (:data ref))]
                            (if pitch
                              (let [{:keys [bytes-per-row rows-per-image] source-offset :offset} (:layout ref)
                                    start (number (or source-offset 0))]
                                (doseq [layer (range (nth extent 2)) row (range rows)]
                                  (let [i (+ start (* (+ row (* layer rows-per-image)) bytes-per-row))]
                                    (.set dst (.subarray src i (+ i row-bytes))
                                          (+ offset (* (+ row (* layer rows)) pitch))))))
                              (.set dst src offset)))))
                      (.unmap gpu)
                      (swap! objects assoc key gpu)
                      gpu
                      (catch :default e
                        (.destroy gpu)
                        (throw e)))))]
      {:buffer gpu :copies copies})))


(defn encode-pass!
  [{:keys [^js device] :as env} surface-view steps {:keys [buffer copies]}]
  (let [^js encoder (.createCommandEncoder device)
        target-view #(if (= :surface %) surface-view (view env %))]
    (doseq [{:keys [ref offset length pitch rows extent origin]} copies]
      (let [dst (gpu-object env ref)]
        (if pitch
          (.copyBufferToTexture encoder (buffer-copy buffer {:bytes-per-row pitch :rows-per-image rows} offset)
                                (texture-copy dst (assoc ref :origin origin)) (clj->js extent))
          (.copyBufferToBuffer encoder buffer offset dst (number (get ref :offset 0)) length))))
    (doseq [{:keys [kind colors depth-stencil ops] :as step} steps]
      (case kind
        :copy (copy! env encoder step)
        :compute (commands! env (.beginComputePass encoder) ops)
        :render (commands! env
                           (.beginRenderPass
                             encoder
                             (clj->js (cond-> {:colorAttachments (mapv (partial color-attachment target-view) colors)}
                                        depth-stencil (assoc :depthStencilAttachment
                                                             (depth-attachment target-view depth-stencil)))))
                           ops)))
    (.finish encoder)))


(defn encode-readback!
  [{:keys [^js device] :as env} source staging {:keys [length] :as readback}]
  (let [^js encoder (.createCommandEncoder device)
        gpu (gpu-object env source)]
    (if-let [stride (:dao.nao.wgpu/stride readback)]
      (let [[x y w h] (:rect source)]
        (.copyTextureToBuffer encoder (texture-copy gpu (assoc source :origin [x y (get source :layer 0)]))
                              (buffer-copy staging {:bytes-per-row stride} 0) #js [w h 1]))
      (.copyBufferToBuffer encoder gpu (number (get source :offset 0)) staging 0 (number length)))
    (.finish encoder)))
