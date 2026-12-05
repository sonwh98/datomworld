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


(defn ortho-uniforms
  "The 192-byte matrix block of a screen-space draw: P_ortho(W, H) mapping
   y-up target pixels to clip space (w3 r5 §5), then identity model and
   inverse model."
  [width height]
  (concat [(/ 2.0 (double width)) 0.0 0.0 0.0,
           0.0 (/ 2.0 (double height)) 0.0 0.0,
           0.0 0.0 1.0 0.0,
           -1.0 -1.0 0.0 1.0]
          (math/identity-mat4)
          (math/identity-mat4)))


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


(defn- encode-screen!
  "A screen-space Packed12F draw (2D fill, image, text): one non-indexed
   triangle list under P_ortho, source-over blended, depth disabled."
  [ctx ^js rp attachments family vertices texture-entry]
  (let [vertex-count (count vertices)]
    (when (pos? vertex-count)
      (let [[_ _ vw vh] (attachment-viewport attachments)
            plan {:family family, :depth-state 0,
                  :depth-source? (boolean (:depth? texture-entry))}
            ^js pipeline-object (res/pipeline-for! ctx plan attachments)
            u-buffer (res/create-buffer! ctx device/uniform-usage
                                         (res/f32 (ortho-uniforms vw vh)))
            v-buffer (res/create-buffer! ctx device/vertex-usage
                                         (screen-vertices vertices))]
        (.setPipeline rp pipeline-object)
        (.setBindGroup rp 0 (res/uniform-bind-group! ctx pipeline-object 0 u-buffer))
        (when (= :image-2d family)
          (.setBindGroup rp 1 (res/texture-bind-group!
                                ctx pipeline-object 1 (:view texture-entry)
                                (res/sampler! ctx :clamp
                                              (if (:depth? texture-entry) :nearest :linear)))))
        (.setVertexBuffer rp 0 v-buffer)
        (.draw rp vertex-count 1 0 0)))))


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


(defn encode-draw!
  "Encode one lowered draw into the open render pass `rp`.  A depth-only
   pass (a shadow-map target) has no color attachment, so only the pipelines
   that write depth are encoded."
  [ctx ^js rp draw attachments]
  (let [family (:family (pipeline/dispatch draw))
        text? (= :text (:pipeline draw))
        [vx vy vw vh] (attachment-viewport attachments)]
    (when (or (some? (:view attachments)) (contains? #{:mesh :line-3d} family))
      (when (#{:fill-2d :image-2d} family)
        (set-viewport-scissor! rp draw vx vy vw vh))
      (case family
        :fill-2d (encode-screen! ctx rp attachments :fill-2d (path/draw-vertices draw) nil)
        :image-2d (let [entry (if text?
                                (res/font-atlas! ctx)
                                (res/texture-entry! ctx (get-in draw [:op :resource])))
                        vertices (if text?
                                   (font/text-quad-vertices draw)
                                   (path/image-vertices draw entry))]
                    (encode-screen! ctx rp attachments :image-2d vertices entry))
        :post (encode-post! ctx rp draw attachments)
        :mesh (encode-mesh! ctx rp draw attachments)
        :line-3d (encode-lines! ctx rp draw attachments)))))
