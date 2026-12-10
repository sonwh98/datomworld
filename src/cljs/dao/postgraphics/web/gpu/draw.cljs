(ns dao.postgraphics.web.gpu.draw
  "Per-draw WebGPU encoding of lowered dao.postgraphics draws.  Every
   lowered pipeline dispatches through pipeline/dispatch to one encoder
   here: screen-space 2D fills, images and text over the canonical W3
   Packed12F path, meshes (with optional cascaded shadows), 3D lines and
   the revisioned post kernels.  dao.postgraphics.web.gpu owns passes; this
   namespace never opens or closes one."
  (:require [dao.postgraphics.binary :as b]
            [dao.postgraphics.font :as font]
            [dao.postgraphics.math :as math]
            [dao.postgraphics.packing :as pack]
            [dao.postgraphics.path :as path]
            [dao.postgraphics.web.gpu.device :as device]
            [dao.postgraphics.web.gpu.resources :as res]
            [dao.postgraphics.web.pipeline :as pipeline]))


(defn interleave-vertex-data
  "Packs the mesh op into the (pos, uv, normal, color) vertex format the
   shader expects.  The 12-float layout (attributes resolved via
   vertex-attrs) is shared with the Flutter backend through
   packing/pack-vertex-floats!."
  [op]
  (let [data (js/Float32Array. (* 12 (count (:vertices op))))]
    (pack/pack-vertex-floats! op (fn [i x] (aset data i x)))
    data))


(defn- index-data
  "Uint32 indices (32-bit because voxel chunks approach 16^3 * 6 faces, too
   tight for 65535).  tuples are triangles [a b c] or edges [a b]."
  [tuples width]
  (let [data (js/Uint32Array. (* width (count tuples)))]
    (pack/pack-indices! tuples (fn [i x] (aset data i x)))
    data))


(defn- screen-vertices
  "A Packed12F triangle list as a Float32Array."
  [vertices]
  (res/f32 (apply concat vertices)))


(defn- singular-2d-transform?
  [model-m]
  (when model-m
    (let [{:keys [m00 m01 m10 m11]} (math/matrix4->affine model-m)]
      (<= (math/mabs (- (* m00 m11) (* m01 m10))) 1.0e-12))))


(defn active-draw?
  "True when a lowered draw emits GPU work rather than eliding as a no-op
   (empty :instances, empty :draw/mesh-2d, or singular 2D transform)."
  [draw]
  (let [op (:op draw)
        kind (:op/kind draw)
        mesh? (= :draw3d/mesh kind)
        post? (= :draw/post kind)
        raw3d? (contains? #{:draw3d/triangles :draw3d/lines} kind)]
    (not (or (and (contains? op :instances) (empty? (:instances op)))
             (and (not mesh?) (not post?) (not raw3d?)
                  (:model-m draw) (singular-2d-transform? (:model-m draw)))
             (and (= :draw/mesh-2d kind)
                  (or (empty? (:vertices op)) (empty? (:indices op))))))))


(defn ortho-uniforms
  "The 192-byte matrix block of a screen-space or local-2D draw:
   P_ortho(W, H) * model, model, and identity inverse model."
  ([width height]
   (ortho-uniforms width height nil))
  ([width height model-m]
   (let [projection [(/ 2.0 (double width)) 0.0 0.0 0.0,
                     0.0 (/ 2.0 (double height)) 0.0 0.0,
                     0.0 0.0 1.0 0.0,
                     -1.0 -1.0 0.0 1.0]
         model (or model-m (math/identity-mat4))
         mvp (if model-m (math/mat4-mul projection model) projection)]
     (concat mvp model (math/identity-mat4)))))


(defn- post-triangle-vertices
  "One oversized triangle covering the whole active target (v5 §5.4): a post
   draw ignores model and camera state and the resolved scissor clips it."
  [width height]
  (mapv (fn [[x y]]
          [x y 0.0 0.0 0.0 0.0 0.0 1.0 1.0 1.0 1.0 1.0])
        [[0.0 0.0] [(* 2.0 (double width)) 0.0] [0.0 (* 2.0 (double height))]]))


(defn- attachment-viewport
  [attachments]
  (or (:viewport attachments)
      [0 0 (:width attachments) (:height attachments)]))


(defn set-viewport-scissor!
  "Full-target viewport and the draw's resolved clip rectangle, clamped to
   the target (r4 §5.2 scissor clamp contract)."
  ([^js rp draw width height]
   (set-viewport-scissor! rp draw 0 0 width height))
  ([^js rp draw vx vy vw vh]
   (let [[sx sy sw sh] (b/clamp-scissor (mapv #(int (math/mfloor %)) (:scissor draw))
                                        (int vw) (int vh))]
     (.setViewport rp vx vy vw vh 0 1)
     (.setScissorRect rp (+ (int vx) sx) (+ (int vy) sy) sw sh))))


(defn- mesh-2d-vertices
  [{:keys [vertices uvs color colors]}]
  (let [fallback (or color [1.0 1.0 1.0 1.0])]
    (mapv (fn [i]
            (let [[px py] (nth vertices i)
                  [u v] (if uvs (nth uvs i) [0.0 0.0])
                  [r g b a] (if colors (nth colors i) fallback)]
              [(double px) (double py) 0.0
               (double u) (double v)
               0.0 0.0 1.0
               (double r) (double g) (double b) (double a)]))
          (range (count vertices)))))


(defn- mesh-2d-index-buffer
  [ctx indices vertex-count]
  (let [flat-idx (into [] (mapcat identity) indices)
        icount (count flat-idx)
        u16? (<= vertex-count 65535)
        arr (if u16?
              (let [len (if (odd? icount) (inc icount) icount)
                    a (js/Uint16Array. len)]
                (dotimes [i icount]
                  (aset a i (nth flat-idx i)))
                a)
              (let [a (js/Uint32Array. icount)]
                (dotimes [i icount]
                  (aset a i (nth flat-idx i)))
                a))]
    {:buffer (res/create-buffer! ctx device/index-usage arr),
     :format (if u16? "uint16" "uint32"),
     :count icount}))


(defn- quantize-unorm8
  [c]
  (let [q (int (math/mfloor (+ (* (double c) 255.0) 0.5)))]
    (min 255 (max 0 q))))


(defn- write-instance-chunks!
  [ctx instances]
  (let [min-align (long (get-in ctx [:capabilities :min_storage_buffer_offset_alignment] 256))
        max-bind (long (get-in ctx [:capabilities :max_storage_buffer_binding_size] 134217728))
        max-per-chunk (quot (- max-bind 48) 48)
        _ (when (< max-per-chunk 1)
            (pipeline/unsupported! "max_storage_buffer_binding_size < 96"
                                   {:capability :instanced-2d}))
        chunks (vec (partition-all max-per-chunk instances))
        nchunks (count chunks)
        align (max 4 min-align)
        layout (loop [i 0 cur-off 0 descs []]
                 (if (= i nchunks)
                   {:total cur-off :descs descs}
                   (let [k (count (nth chunks i))
                         raw-len (+ 48 (* 48 k))
                         padded (if (= i (dec nchunks))
                                  raw-len
                                  (* align (quot (+ raw-len (dec align)) align)))]
                     (recur (inc i)
                            (+ cur-off padded)
                            (conj descs {:offset cur-off :size raw-len :count k})))))
        bytes (js/Uint8Array. (:total layout))
        dv (js/DataView. (.-buffer bytes) (.-byteOffset bytes) (.-byteLength bytes))]
    (dotimes [i nchunks]
      (let [chunk (nth chunks i)
            {:keys [offset count]} (nth (:descs layout) i)]
        (.setUint32 dv offset count true)
        (loop [j 0 items chunk]
          (when-let [{:keys [pos-scale uv-rect rotation color]} (first items)]
            (let [base (+ offset 48 (* 48 j))
                  [px py sx sy] pos-scale
                  [ux uy uw uh] uv-rect
                  [r g b a] color]
              (.setFloat32 dv base (double px) true)
              (.setFloat32 dv (+ base 4) (double py) true)
              (.setFloat32 dv (+ base 8) (double sx) true)
              (.setFloat32 dv (+ base 12) (double sy) true)
              (.setFloat32 dv (+ base 16) (double ux) true)
              (.setFloat32 dv (+ base 20) (double uy) true)
              (.setFloat32 dv (+ base 24) (double uw) true)
              (.setFloat32 dv (+ base 28) (double uh) true)
              (.setFloat32 dv (+ base 32) (double rotation) true)
              (.setUint8 dv (+ base 36) (quantize-unorm8 r))
              (.setUint8 dv (+ base 37) (quantize-unorm8 g))
              (.setUint8 dv (+ base 38) (quantize-unorm8 b))
              (.setUint8 dv (+ base 39) (quantize-unorm8 a))
              (recur (inc j) (next items)))))))
    {:buffer (res/create-buffer! ctx device/storage-usage bytes),
     :chunks (:descs layout)}))


(defn encode-stencil-clip!
  "Encode a stencil push (mode 2) or pop (mode 3) geometry draw on an active
   depth24plus-stencil8 render pass.  Returns a stack entry describing the
   clip geometry so pop can replay the identical geometry and transform."
  [ctx ^js rp attachments mode stencil-ref clip]
  (let [ckind (:clip/kind clip)
        op (:op clip)
        model-m (:model-m clip)
        [_ _ vw vh] (attachment-viewport attachments)
        scissor (or (:scissor clip) [0 0 vw vh])
        [verts tx] (if (singular-2d-transform? model-m)
                     [[] (math/identity-mat4)]
                     (case ckind
                       :oriented-rect
                       [(path/oriented-rect-vertices (:rect op) (math/identity-mat4))
                        (or model-m (math/identity-mat4))]
                       :path
                       (let [fill-rule (get op :fill-rule :nonzero)
                             aff (math/matrix4->affine model-m)]
                         (if (:translate-only? aff)
                           [(path/clip-path-vertices (:segments op) (math/identity-mat4) fill-rule)
                            model-m]
                           [(path/clip-path-vertices (:segments op) model-m fill-rule)
                            (math/identity-mat4)]))
                       [[] (math/identity-mat4)]))
        vcount (count verts)]
    (when (pos? vcount)
      (let [[vx vy _ _] (attachment-viewport attachments)
            plan {:family :stencil-2d, :depth-state 0, :stencil-mode mode}
            ^js pipeline-object (res/pipeline-for! ctx plan attachments)
            u-buffer (res/create-buffer! ctx device/uniform-usage
                                         (res/f32 (ortho-uniforms vw vh tx)))
            v-buffer (res/create-buffer! ctx device/vertex-usage
                                         (screen-vertices verts))]
        (set-viewport-scissor! rp {:scissor scissor} vx vy vw vh)
        (.setStencilReference rp stencil-ref)
        (.setPipeline rp pipeline-object)
        (.setBindGroup rp 0 (res/uniform-bind-group! ctx pipeline-object 0 u-buffer))
        (.setVertexBuffer rp 0 v-buffer)
        (.draw rp vcount 1 0 0)))
    {:clip/id (:clip/id clip),
     :vertex-count vcount,
     :verts verts,
     :tx tx,
     :scissor scissor}))


(defn replay-stencil-pop!
  "Pop `entry` from the stencil stack by decrementing stencil values across
   the clip geometry drawn during push."
  [ctx ^js rp attachments stencil-ref {:keys [vertex-count verts tx scissor]}]
  (when (pos? vertex-count)
    (let [[vx vy vw vh] (attachment-viewport attachments)
          plan {:family :stencil-2d, :depth-state 0, :stencil-mode 3}
          ^js pipeline-object (res/pipeline-for! ctx plan attachments)
          u-buffer (res/create-buffer! ctx device/uniform-usage
                                       (res/f32 (ortho-uniforms vw vh tx)))
          v-buffer (res/create-buffer! ctx device/vertex-usage
                                       (screen-vertices verts))]
      (set-viewport-scissor! rp {:scissor scissor} vx vy vw vh)
      (.setStencilReference rp stencil-ref)
      (.setPipeline rp pipeline-object)
      (.setBindGroup rp 0 (res/uniform-bind-group! ctx pipeline-object 0 u-buffer))
      (.setVertexBuffer rp 0 v-buffer)
      (.draw rp vertex-count 1 0 0))))


(defn- encode-screen!
  "A screen-space or local-2D Packed12F draw (fill, image, text, mesh-2d,
   or instanced-2d): source-over blended, depth disabled, optional stencil
   equality test and index/storage buffers."
  [ctx ^js rp attachments plan draw vertices index-spec texture-entry model-m]
  (let [vertex-count (count vertices)
        family (:family plan)]
    (when (and (pos? vertex-count) (or (nil? index-spec) (pos? (:count index-spec))))
      (let [[_ _ vw vh] (attachment-viewport attachments)
            pipe-plan (cond-> (select-keys plan [:family :depth-state :stencil-mode])
                        (= :image-2d family)
                        (assoc :depth-source? (boolean (:depth? texture-entry))))
            ^js pipeline-object (res/pipeline-for! ctx pipe-plan attachments)
            u-buffer (res/create-buffer! ctx device/uniform-usage
                                         (res/f32 (ortho-uniforms vw vh model-m)))
            v-buffer (res/create-buffer! ctx device/vertex-usage
                                         (screen-vertices vertices))
            op (:op draw)
            wrap (get op :texture/wrap :clamp)
            filt (get op :texture/filter (if (:depth? texture-entry) :nearest :linear))]
        (when (pos? (or (:stencil-mode plan) 0))
          (.setStencilReference rp (count (:stencil-clips draw))))
        (.setPipeline rp pipeline-object)
        (.setBindGroup rp 0 (res/uniform-bind-group! ctx pipeline-object 0 u-buffer))
        (when (contains? #{:image-2d :instanced-2d} family)
          (.setBindGroup rp 1 (res/texture-bind-group!
                                ctx pipeline-object 1 (:view texture-entry)
                                (res/sampler! ctx wrap filt))))
        (.setVertexBuffer rp 0 v-buffer)
        (when index-spec
          (.setIndexBuffer rp (:buffer index-spec) (:format index-spec)))
        (if (= :instanced-2d family)
          (let [{:keys [buffer chunks]} (write-instance-chunks! ctx (:instances op))]
            (doseq [{:keys [offset size count]} chunks]
              (.setBindGroup rp 2 (res/storage-bind-group! ctx pipeline-object 2 buffer offset size))
              (if index-spec
                (.drawIndexed rp (:count index-spec) count 0 0 0)
                (.draw rp vertex-count count 0 0))))
          (if index-spec
            (.drawIndexed rp (:count index-spec) 1 0 0 0)
            (.draw rp vertex-count 1 0 0)))))))


(defn- effective-draw
  "A draw as the current attachment sees it.  Under multiview the lowered
   :mvp is the model matrix alone; each eye's view and projection compose in
   front of it and the eye's position is the camera."
  [draw attachments]
  (if-let [eye (:multiview attachments)]
    (assoc draw
           :mvp (math/mat4-mul (math/mat4-mul (mapv double (:projection-matrix eye))
                                              (mapv double (:view-matrix eye)))
                               (:model-m draw))
           :camera-pos (:position eye))
    draw))


(defn- camera-view-matrix
  "The view matrix of a lowered camera op, derived exactly as
   dao.postgraphics.math/build-camera derives it (cascaded shadows need a
   fragment's view depth, which the mvp alone cannot yield)."
  [camera]
  (or (when-let [view (:camera3d/view-matrix camera)]
        (mapv double view))
      (let [[rx ry rz] (get camera :camera3d/rotation [0.0 0.0 0.0])]
        (math/mat4-invert
          (-> (math/mat4-translation (get camera :camera3d/position [0.0 0.0 0.0]))
              (math/mat4-mul (math/mat4-rotation-z rz))
              (math/mat4-mul (math/mat4-rotation-y ry))
              (math/mat4-mul (math/mat4-rotation-x rx)))))))


;; Pending owner decision. Browser submission refuses shadowed meshes.
(defn- shadow-uniforms
  "The 400-byte cascade block: view matrix, cascade count, then four
   cascade records of world-to-shadow and (split-depth, bias, map width,
   map height)."
  [ctx cascades view]
  (let [cascade (fn [c]
                  (let [tid (:target/id c)
                        {:keys [width height]} (or (get (:registry ctx) tid)
                                                   (get (:persistent ctx) tid))]
                    (concat (mapv double (:world-to-shadow c))
                            [(double (:split-depth c)) (double (:bias c))
                             (double (or width 1)) (double (or height 1))])))
        n (count cascades)]
    (res/f32 (concat (mapv double view)
                     [(double n) 0.0 0.0 0.0]
                     (mapcat cascade cascades)
                     (repeat (* 20 (- 4 n)) 0.0)))))


(defn- shadow-bind-group!
  "Group 2 of a shadow-casting mesh: the cascade depth maps at bindings
   0..3, unused slots bound to the 1x1 dummy depth texture."
  [ctx ^js pipeline-object cascades]
  (let [dummy (:view (res/dummy-depth! ctx))
        views (mapv (fn [cascade]
                      (if cascade
                        (:view (res/texture-entry!
                                 ctx {:resource/kind :target-texture,
                                      :target/id (:target/id cascade)}))
                        dummy))
                    (concat cascades (repeat (- 4 (count cascades)) nil)))]
    (.createBindGroup (:device ctx)
                      #js {:layout (.getBindGroupLayout pipeline-object 2),
                           :entries (into-array
                                      (map-indexed (fn [binding view]
                                                     #js {:binding binding, :resource view})
                                                   views))})))


(defn- encode-mesh!
  [ctx ^js rp draw attachments]
  (let [draw (effective-draw draw attachments)
        payload (:payload draw)
        color? (some? (:view attachments))
        cascades (get-in draw [:op :shadow/source :cascades])
        shadow? (and color? (pos? (count cascades)))
        v-data (interleave-vertex-data payload)
        i-data (index-data (:indices payload) 3)
        u-data (res/f32 (into (pack/packed-vertex-uniforms draw)
                              (pack/packed-lighting-block draw)))
        texture (when color? (res/texture-entry! ctx (:texture draw)))
        [vx vy vw vh] (attachment-viewport attachments)
        plan {:family :mesh, :depth-state (pipeline/depth-state draw),
              :shadow? shadow?, :depth-source? (boolean (:depth? texture))}
        ^js pipeline-object (res/pipeline-for! ctx plan attachments)
        v-buffer (res/create-buffer! ctx device/vertex-usage v-data)
        i-buffer (res/create-buffer! ctx device/index-usage i-data)
        u-buffer (res/create-buffer! ctx device/uniform-usage u-data)]
    (set-viewport-scissor! rp draw vx vy vw vh)
    (.setPipeline rp pipeline-object)
    (.setBindGroup rp 0 (res/uniform-bind-group! ctx pipeline-object 0 u-buffer))
    (when color?
      (.setBindGroup rp 1 (res/texture-bind-group!
                            ctx pipeline-object 1 (:view texture)
                            (res/sampler! ctx (get-in draw [:op :texture/wrap] :clamp)
                                          (if (:depth? texture)
                                            :nearest
                                            (get-in draw [:op :texture/filter] :linear))))))
    (when shadow?
      (.setBindGroup rp 2 (shadow-bind-group! ctx pipeline-object cascades))
      (.setBindGroup rp 3 (res/uniform-bind-group!
                            ctx pipeline-object 3
                            (res/create-buffer!
                              ctx device/uniform-usage
                              (shadow-uniforms ctx cascades
                                               (or (some-> (:multiview attachments) :view-matrix)
                                                   (camera-view-matrix (:camera draw))))))))
    (.setVertexBuffer rp 0 v-buffer)
    (.setIndexBuffer rp i-buffer "uint32")
    (.drawIndexed rp (.-length i-data) 1 0 0 0)))


(defn- encode-lines!
  [ctx ^js rp draw attachments]
  (let [draw (effective-draw draw attachments)
        ;; lines are unlit and single-coloured; the shared collapse forces
        ;; lighting off and feeds :color through :fill for every vertex.
        line-draw (pack/unlit-line-draw draw)
        op (:op line-draw)
        v-data (interleave-vertex-data op)
        i-data (index-data (:edges op) 2)
        u-data (res/f32 (into (pack/packed-vertex-uniforms line-draw)
                              (pack/packed-lighting-block line-draw)))
        [vx vy vw vh] (attachment-viewport attachments)
        plan {:family :line-3d, :depth-state (pipeline/depth-state draw)}
        ^js pipeline-object (res/pipeline-for! ctx plan attachments)
        v-buffer (res/create-buffer! ctx device/vertex-usage v-data)
        i-buffer (res/create-buffer! ctx device/index-usage i-data)
        u-buffer (res/create-buffer! ctx device/uniform-usage u-data)]
    (set-viewport-scissor! rp draw vx vy vw vh)
    (.setPipeline rp pipeline-object)
    (.setBindGroup rp 0 (res/uniform-bind-group! ctx pipeline-object 0 u-buffer))
    (when (some? (:view attachments))
      (.setBindGroup rp 1 (res/texture-bind-group!
                            ctx pipeline-object 1
                            (:view (:white-texture (device/st ctx)))
                            (res/sampler! ctx :clamp :linear))))
    (.setVertexBuffer rp 0 v-buffer)
    (.setIndexBuffer rp i-buffer "uint32")
    (.drawIndexed rp (.-length i-data) 1 0 0 0)))


(defn- encode-post!
  "A :draw/post: the fullscreen triangle under P_ortho, the kernel's
   parameter block and its inputs bound in pipeline/post-inputs order.  A
   missing input (a TAA history that is :none or absent) binds the white
   texture: its float sample type satisfies the layout and the kernel never
   reads it."
  [ctx ^js rp draw attachments]
  (let [kernel (:kernel draw)
        inputs (into {} (:inputs draw))
        params (:params draw)
        history? (and (not= :none (get params :taa/history :none))
                      (contains? inputs :history))
        [vx vy vw vh] (attachment-viewport attachments)
        plan {:family :post, :depth-state 0, :kernel kernel}
        ^js pipeline-object (res/pipeline-for! ctx plan attachments)
        {:keys [group-0 group-1]} (res/post-layout! ctx kernel)
        u-buffer (res/create-buffer! ctx device/uniform-usage
                                     (res/f32 (ortho-uniforms vw vh)))
        p-buffer (res/create-buffer! ctx device/uniform-usage
                                     (res/f32 (pipeline/post-params kernel params history?
                                                                    vw vh)))
        v-buffer (res/create-buffer! ctx device/vertex-usage
                                     (screen-vertices (post-triangle-vertices vw vh)))
        fallback (:view (:white-texture (device/st ctx)))]
    (set-viewport-scissor! rp draw vx vy vw vh)
    (.setPipeline rp pipeline-object)
    (.setBindGroup rp 0 (.createBindGroup
                          (:device ctx)
                          #js {:layout group-0,
                               :entries #js [#js {:binding 0, :resource #js {:buffer u-buffer}},
                                             #js {:binding 1, :resource #js {:buffer p-buffer}}]}))
    (.setBindGroup rp 1 (.createBindGroup
                          (:device ctx)
                          #js {:layout group-1,
                               :entries (into-array
                                          (for [[binding resource _sample-type]
                                                (pipeline/post-texture-inputs kernel inputs history?)]
                                            #js {:binding binding,
                                                 :resource (if resource
                                                             (:view (res/texture-entry!
                                                                      ctx
                                                                      (assoc resource :unfilterable? true)))
                                                             fallback)}))}))
    (.setVertexBuffer rp 0 v-buffer)
    (.draw rp 3 1 0 0)))


(defn- glyph-parameters-uniforms
  [vw vh model-m draw atlas effective-halo-px]
  (let [projection [(/ 2.0 (double vw)) 0.0 0.0 0.0,
                    0.0 (/ 2.0 (double vh)) 0.0 0.0,
                    0.0 0.0 1.0 0.0,
                    -1.0 -1.0 0.0 1.0]
        mvp (if model-m (math/mat4-mul projection model-m) projection)
        op (:op draw)
        [fr fg fb fa] (mapv double (or (:color draw) (:color op) [1.0 1.0 1.0 1.0]))
        [hr hg hb ha] (mapv double (or (:halo-color draw) (:halo-color op) [0.0 0.0 0.0 0.0]))
        mode (if (= :msdf (:atlas/kind atlas)) 1.0 0.0)
        px-range (double (or (:atlas/px-range atlas) 0.0))]
    (concat mvp
            [0.0 0.0 0.0 0.0]
            [0.0 0.0 0.0 0.0]
            [fr fg fb fa]
            [hr hg hb ha]
            [mode px-range 0.0 (double effective-halo-px)]
            [0.0 0.0 0.0 0.0]
            [0.0 0.0 0.0 0.0]
            [0.0 0.0 0.0 0.0])))


(defn- encode-glyph-2d!
  [ctx ^js rp attachments plan draw]
  (let [layout (font/layout-text-runs draw)
        vertices (:vertices layout)]
    (when (seq vertices)
      (let [[_ _ vw vh] (attachment-viewport attachments)
            atlas-snap (:atlas layout)
            entry (res/font-atlas! ctx atlas-snap)
            pipe-plan (select-keys plan [:family :depth-state :stencil-mode])
            ^js pipeline-object (res/pipeline-for! ctx pipe-plan attachments)
            v-buffer (res/create-buffer! ctx device/vertex-usage
                                         (screen-vertices vertices))
            op (:op draw)
            wrap (get op :texture/wrap :clamp)
            filt (get op :texture/filter :linear)
            use-model? (and (or (true? (:glyphs-transformed? draw))
                                (= :local (get op :transform-mode)))
                            (some? (:model-m draw)))
            model-m (when use-model? (:model-m draw))
            runs (or (seq (:runs layout))
                     [{:first-vertex 0 :vertex-count (count vertices) :effective-halo-px 0.0}])]
        (when (pos? (or (:stencil-mode plan) 0))
          (.setStencilReference rp (count (:stencil-clips draw))))
        (.setPipeline rp pipeline-object)
        (.setBindGroup rp 1 (res/texture-bind-group!
                              ctx pipeline-object 1 (:view entry)
                              (res/sampler! ctx wrap filt)))
        (.setVertexBuffer rp 0 v-buffer)
        (doseq [{:keys [first-vertex vertex-count effective-halo-px]} runs]
          (let [u-buffer (res/create-buffer! ctx device/uniform-usage
                                             (res/f32 (glyph-parameters-uniforms
                                                        vw vh model-m draw atlas-snap effective-halo-px)))]
            (.setBindGroup rp 0 (res/uniform-bind-group! ctx pipeline-object 0 u-buffer))
            (.draw rp vertex-count 1 first-vertex 0)))))))


(defn encode-draw!
  "Encode one lowered draw into the open render pass `rp`.  A depth-only
   pass (a shadow-map target) has no color attachment, so only the pipelines
   that write depth are encoded."
  [ctx ^js rp draw attachments]
  (when (active-draw? draw)
    (let [plan (pipeline/dispatch draw)
          family (:family plan)
          op-kind (:op/kind draw)
          mesh2d? (= :draw/mesh-2d op-kind)
          instanced? (= :instanced-2d family)
          [vx vy _ _] (attachment-viewport attachments)]
      (when (or (some? (:view attachments)) (contains? #{:mesh :line-3d} family))
        (when (#{:fill-2d :image-2d :instanced-2d :glyph-2d} family)
          (set-viewport-scissor! rp draw vx vy (nth (attachment-viewport attachments) 2)
                                 (nth (attachment-viewport attachments) 3)))
        (case family
          :glyph-2d
          (encode-glyph-2d! ctx rp attachments plan draw)
          (:fill-2d :image-2d :instanced-2d)
          (let [op (:op draw)
                res-spec (:resource op)
                entry (cond
                        res-spec (res/texture-entry! ctx res-spec)
                        instanced? (:white-texture (device/st ctx))
                        :else nil)
                vertices (cond
                           mesh2d? (mesh-2d-vertices op)
                           (and (= :draw/image op-kind) instanced?)
                           (path/image-quad-local draw entry)
                           (= :draw/image op-kind) (path/image-vertices draw entry)
                           :else (path/draw-vertices draw))
                index-spec (when mesh2d?
                             (mesh-2d-index-buffer ctx (:indices op) (count vertices)))
                model-m (when (or mesh2d? (and (= :draw/image op-kind) instanced?))
                          (:model-m draw))]
            (encode-screen! ctx rp attachments plan draw vertices index-spec entry model-m))
          :post (encode-post! ctx rp draw attachments)
          :mesh (encode-mesh! ctx rp draw attachments)
          :line-3d (encode-lines! ctx rp draw attachments))))))
