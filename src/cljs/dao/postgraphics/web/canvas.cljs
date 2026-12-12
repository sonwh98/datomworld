(ns dao.postgraphics.web.canvas
  "Browser software backend: rasterizes the lowered frame's 3D draws on the
   CPU through the shared dao.postgraphics.raster core into an ImageData
   colour buffer + a Float32Array depth buffer, blits once with putImageData,
   then paints :draw-2d / :text overlays with native Canvas2D.  The 3D core is
   the same code the Flutter software backend drives — only the pixel sink and
   the 2D overlay calls are platform-specific."
  (:require
    [dao.postgraphics.font :as font]
    [dao.postgraphics.math :as math]
    [dao.postgraphics.packing :as pack]
    [dao.postgraphics.path :as path]
    [dao.postgraphics.raster :as raster]
    [dao.postgraphics.validation :as v]
    [dao.postgraphics.wgpu-renderer :as renderer]))


;; ---------------------------------------------------------------------------
;; Pixel + depth sink (ImageData.data is a Uint8ClampedArray, so byte writes
;; auto-clamp; the shared shader already clamps to [0,1]).
;; ---------------------------------------------------------------------------

(defn- put-pixel!
  [^js rgba w x y r g b a]
  (let [o (* 4 (+ (* y w) x))]
    (aset rgba o (* 255.0 r))
    (aset rgba (+ o 1) (* 255.0 g))
    (aset rgba (+ o 2) (* 255.0 b))
    (aset rgba (+ o 3) (* 255.0 a))))


(def capabilities
  "v10 §2.5 capability map for the browser Canvas2D software fallback."
  {:gpu-completion-events false
   :blocking-drain false
   :irrevocable-submit-acceptance false
   :mixed-2d-3d-order false
   :offscreen-target-transitions false
   :stencil-clip true
   :instanced-2d false
   :mesh-2d false
   :msdf-glyph false
   :custom-font-atlas false
   :gpu-font-atlas false
   :write-texture-region false
   :mesh-3d-lit true
   :mesh-3d-shadowed false
   :layout-2-post false
   :lru-eviction false})


(defn- depth-get
  [^js depth w x y]
  (aget depth (+ (* y w) x)))


(defn- depth-set!
  [^js depth w x y z]
  (aset depth (+ (* y w) x) z))


(defn- clear!
  [^js rgba ^js depth w h [r g b a]]
  (let [ir (* 255.0 (double r))
        ig (* 255.0 (double g))
        ib (* 255.0 (double b))
        ia (* 255.0 (double (or a 1.0)))]
    (dotimes [i (* w h)]
      (let [o (* 4 i)]
        (aset rgba o ir)
        (aset rgba (+ o 1) ig)
        (aset rgba (+ o 2) ib)
        (aset rgba (+ o 3) ia))))
  (.fill depth 1.0))


;; ---------------------------------------------------------------------------
;; CPU-samplable textures.  Mesh :texture/source on the web arrives as
;; {:image <HTMLImageElement|HTMLCanvasElement|ImageData> :width :height
;; :source-id}; the software sampler needs raw 0–255 :rgba bytes.  Convert once
;; (reading the image through an offscreen 2D context) and cache by :source-id.
;; ---------------------------------------------------------------------------

(defonce ^:private cpu-texture-cache (atom {}))


(defn- image->rgba
  [^js image width height]
  (if (some? (.-data image))
    ;; ImageData (or ImageData-like): bytes are already available.
    (.-data image)
    (let [^js c (.createElement js/document "canvas")]
      (set! (.-width c) width)
      (set! (.-height c) height)
      (let [^js cx (.getContext c "2d")]
        (.drawImage cx image 0 0 width height)
        (.-data (.getImageData cx 0 0 width height))))))


(defn- cpu-texture
  "Ensures a texture map carries CPU-samplable :rgba bytes for the software
   sampler.  Passes through textures that already have :rgba; converts an
   :image source once and caches the result by :source-id."
  [texture]
  (cond (or (nil? texture) (:rgba texture)) texture
        (:image texture)
        (let [{:keys [source-id image width height]} texture]
          (or (and source-id (get @cpu-texture-cache source-id))
              (let [rgba (image->rgba image width height)
                    cpu {:rgba rgba,
                         :width width,
                         :height height,
                         :levels (raster/generate-mipmaps rgba width height)}]
                (when source-id (swap! cpu-texture-cache assoc source-id cpu))
                cpu)))
        :else texture))


(defn- prepare-textures
  "Replaces each draw's :texture with a CPU-samplable version before the
   software rasterizer reads it."
  [lowered]
  (update lowered
          :passes
          (fn [passes]
            (mapv (fn [pass]
                    (update pass
                            :draws
                            (fn [draws]
                              (mapv (fn [d]
                                      (if (:texture d)
                                        (update d :texture cpu-texture)
                                        d))
                                    draws))))
                  passes))))


;; ---------------------------------------------------------------------------
;; 2D / text overlay (native Canvas2D, mirroring flutter.cljd's painter)
;; ---------------------------------------------------------------------------

(defn- ->css-color
  [[r g b a]]
  (str "rgba("
       (int (* 255.0 (double r)))
       ","
       (int (* 255.0 (double g)))
       ","
       (int (* 255.0 (double b)))
       ","
       (double (or a 1.0))
       ")"))


(defn- apply-clips!
  [^js ctx clips stencil-clips height]
  (doseq [[x y w h] clips]
    (.beginPath ctx)
    (.rect ctx x y w h)
    (.clip ctx))
  (doseq [{:keys [clip/kind op model-m]} stencil-clips
          :let [aff (math/matrix4->affine model-m)
                pt (fn [x y]
                     (let [[px py] (math/transform-point aff [x y])]
                       [px (- height py)]))]]
    (.beginPath ctx)
    (case (if (math/singular-2d-transform? model-m) :empty kind)
      :empty (.clip ctx)

      :oriented-rect
      (let [[rx ry rw rh] (:rect op)
            [p0 p1 p2 p3] (mapv (fn [[x y]] (pt x y))
                                [[rx ry] [(+ rx rw) ry] [(+ rx rw) (+ ry rh)] [rx (+ ry rh)]])]
        (.moveTo ctx (first p0) (second p0))
        (.lineTo ctx (first p1) (second p1))
        (.lineTo ctx (first p2) (second p2))
        (.lineTo ctx (first p3) (second p3))
        (.closePath ctx)
        (.clip ctx))

      :path
      (do
        (doseq [seg (:segments op)]
          (case (first seg)
            :move-to (let [[x y] (pt (nth seg 1) (nth seg 2))]
                       (.moveTo ctx x y))
            :line-to (let [[x y] (pt (nth seg 1) (nth seg 2))]
                       (.lineTo ctx x y))
            :quad-to (let [[cx cy] (pt (nth seg 1) (nth seg 2))
                           [x y] (pt (nth seg 3) (nth seg 4))]
                       (.quadraticCurveTo ctx cx cy x y))
            :cubic-to (let [[c1x c1y] (pt (nth seg 1) (nth seg 2))
                            [c2x c2y] (pt (nth seg 3) (nth seg 4))
                            [x y] (pt (nth seg 5) (nth seg 6))]
                        (.bezierCurveTo ctx c1x c1y c2x c2y x y))
            :close (.closePath ctx)
            nil))
        (if (= :evenodd (:fill-rule op))
          (.clip ctx "evenodd")
          (.clip ctx)))

      nil)))


(defn- unsupported!
  [capability message]
  (throw (ex-info (str "[wgpu/unsupported] " message)
                  {:dao.postgraphics/reason :wgpu/unsupported
                   :event :wgpu/unsupported :code -8
                   :capability capability :reason message})))


(defn- stroke-current-path!
  [^js ctx op color]
  ;; Canvas retains the transform applied when building the current path.
  ;; Stroke that path in pixel coordinates so the pen and dashes stay uniform.
  (when-not (= :local (:transform-mode op))
    (.setTransform ctx 1 0 0 1 0 0))
  (set! (.-strokeStyle ctx) (->css-color color))
  (set! (.-lineWidth ctx) (double (get op :stroke-width 1.0)))
  (set! (.-lineJoin ctx) (name (get op :stroke-join :bevel)))
  (set! (.-lineCap ctx) (name (get op :stroke-cap :butt)))
  (set! (.-miterLimit ctx) (double (get op :miter-limit 4.0)))
  (when (fn? (.-setLineDash ctx))
    (let [dash (:stroke-dash op)]
      (.setLineDash ctx (into-array dash))
      (set! (.-lineDashOffset ctx)
            (if (seq dash)
              (let [pattern (if (odd? (count dash)) (concat dash dash) dash)]
                (path/dash-phase (get op :stroke-dash-offset 0.0) (reduce + 0.0 pattern)))
              0.0))))
  (.stroke ctx))


(defn- trace-path!
  "Traces a :draw/path :segments vector onto the context's current path.
   Segment vocabulary: [:move-to x y] [:line-to x y] [:quad-to cx cy x y]
   [:cubic-to cx1 cy1 cx2 cy2 x y] [:close]."
  [^js ctx segments]
  (.beginPath ctx)
  (doseq [seg segments]
    (case (first seg)
      :move-to (.moveTo ctx (nth seg 1) (nth seg 2))
      :line-to (.lineTo ctx (nth seg 1) (nth seg 2))
      :quad-to
      (.quadraticCurveTo ctx (nth seg 1) (nth seg 2) (nth seg 3) (nth seg 4))
      :cubic-to (.bezierCurveTo ctx
                                (nth seg 1)
                                (nth seg 2)
                                (nth seg 3)
                                (nth seg 4)
                                (nth seg 5)
                                (nth seg 6))
      :close (.closePath ctx)
      nil)))


(defn- paint-2d-draw!
  "Renders one :draw-2d op.  Clips are screen-space (the lowering already
   y-flipped them); then the context is y-flipped into the IR's Cartesian
   convention and the lowered model matrix (a 16-vec) is applied as a 2D
   affine so the op draws in its own coordinates."
  [^js ctx draw height]
  (let [op (:op draw)
        kind (:op/kind op)
        m (:model-m draw)]
    (when-not (or (and (contains? op :instances) (empty? (:instances op)))
                  (math/singular-2d-transform? m))
      (.save ctx)
      (apply-clips! ctx (:clips draw) (:stencil-clips draw) height)
      (.translate ctx 0 height)
      (.scale ctx 1 -1)
      ;; column-major 4x4 -> Canvas2D transform(a b c d e f)
      (.transform ctx
                  (nth m 0)
                  (nth m 1)
                  (nth m 4)
                  (nth m 5)
                  (nth m 12)
                  (nth m 13))
      (case kind
        :draw/fill-rect (let [[x y w h] (:rect op)]
                          (set! (.-fillStyle ctx) (->css-color (:color op)))
                          (.fillRect ctx x y w h))
        :draw/stroke-rect (let [[x y w h] (:rect op)]
                            (.beginPath ctx)
                            (.rect ctx x y w h)
                            (stroke-current-path! ctx op (:color op)))
        :draw/fill-circle (let [[cx cy] (:center op)]
                            (set! (.-fillStyle ctx) (->css-color (:color op)))
                            (.beginPath ctx)
                            (.arc ctx cx cy (:radius op) 0 (* 2 js/Math.PI))
                            (.fill ctx))
        :draw/stroke-circle (let [[cx cy] (:center op)]
                              (.beginPath ctx)
                              (.arc ctx cx cy (:radius op) 0 (* 2 js/Math.PI))
                              (.closePath ctx)
                              (stroke-current-path! ctx op (:color op)))
        :draw/path (do (trace-path! ctx (:segments op))
                       (when-let [fill (:fill op)]
                         (set! (.-fillStyle ctx) (->css-color fill))
                         (if (= :evenodd (:fill-rule op))
                           (.fill ctx "evenodd")
                           (.fill ctx)))
                       (when-let [stroke (:stroke op)]
                         (stroke-current-path! ctx op stroke)))
        :draw/image (let [[x y w h] (:rect op)
                          opacity (double (get op :opacity 1.0))
                          resource (:resource op)
                          image (:image resource)]
                      (set! (.-globalAlpha ctx) opacity)
                      (cond
                        ;; Placeholder: flat white fill honouring :opacity.
                        (= :placeholder (:resource/kind resource))
                        (do (set! (.-fillStyle ctx)
                                  (->css-color [1.0 1.0 1.0 1.0]))
                            (.fillRect ctx x y w h))
                        ;; Real image: map the source sub-rect into the dst
                        ;; rect under :image/fit, then blit with drawImage.
                        ;; The context is y-flipped into the IR's cartesian
                        ;; convention, so counter-flip locally to keep the
                        ;; bitmap upright.
                        image (let [iw (:width resource)
                                    ih (:height resource)
                                    fit (get op :image/fit :fill)
                                    src (get op :image/src-rect [0 0 iw ih])
                                    [dx dy dw dh sx sy sw sh]
                                    (math/image-fit-rect fit [x y w h] src)]
                                (.save ctx)
                                (.translate ctx dx (+ dy dh))
                                (.scale ctx 1 -1)
                                (.drawImage ctx image sx sy sw sh 0 0 dw dh)
                                (.restore ctx)))
                      (set! (.-globalAlpha ctx) 1.0))
        nil)
      (.restore ctx))))


(defn- paint-text!
  "Renders one :text op. Unrotated screen-space text paints directly at
   (screen-x, screen-y); rotated, :glyphs-transformed?, or :path non-halo
   :alpha text transforms into Cartesian coordinates and aligns/rotates glyphs
   natively."
  [^js ctx draw height]
  (when-not (math/singular-2d-transform? (:model-m draw))
    (.save ctx)
    (apply-clips! ctx (:clips draw) (:stencil-clips draw) height)
    (set! (.-fillStyle ctx) (->css-color (or (:color draw) [0.0 0.0 0.0 1.0])))
    (set! (.-font ctx)
          (str (double (get draw :font-size 14.0))
               "px "
               (or (:font-family draw) "monospace")))
    (set! (.-textBaseline ctx) "alphabetic")
    (let [op (:op draw)
          gt? (boolean (:glyphs-transformed? draw))
          rot (double (or (:rotation draw) (:rotation op) 0.0))
          path (if (contains? draw :path) (:path draw) (:path op))
          simple? (and (not gt?) (zero? rot) (empty? path))]
      (if simple?
        (.fillText ctx (str (:text draw)) (:screen-x draw) (:screen-y draw))
        (let [m (:model-m draw)]
          (.translate ctx 0 height)
          (.scale ctx 1 -1)
          (when (and gt? m)
            (.transform ctx
                        (nth m 0)
                        (nth m 1)
                        (nth m 4)
                        (nth m 5)
                        (nth m 12)
                        (nth m 13)))
          (let [{:keys [fallback-horizontal? placements]}
                (if (seq path)
                  (font/path-glyph-placements draw)
                  {:fallback-horizontal? true :placements nil})]
            (if-not fallback-horizontal?
              (doseq [{:keys [text x y angle advance]} placements]
                (.save ctx)
                (.translate ctx x y)
                (when-not (zero? angle)
                  (.rotate ctx angle))
                (.scale ctx 1 -1)
                (.fillText ctx text (- (* 0.5 advance)) 0)
                (.restore ctx))
              (let [fs (double (get draw :font-size 14.0))
                    tw (font/measure-text-advance (str (:text draw)) fs (:font-family draw)
                                                  (or (:font/atlas draw) (:font/atlas op)))
                    align (or (:align draw) (:align op) :start)
                    x-off (if (some? (:anchor-x draw))
                            (case align :center (- (/ tw 2.0)) :end (- tw) 0.0)
                            0.0)
                    ax (double (or (:anchor-x draw) (:baseline-x draw) (:screen-x draw)))
                    ay (double (or (:anchor-y draw) (:baseline-y draw) (- (double height) (double (:screen-y draw)))))]
                (.translate ctx ax ay)
                (when-not (zero? rot)
                  (.rotate ctx rot))
                (.scale ctx 1 -1)
                (.fillText ctx (str (:text draw)) x-off 0)))))))
    (.restore ctx)))


;; ---------------------------------------------------------------------------
;; Submitter
;; ---------------------------------------------------------------------------

(defn submit-software!
  "Software :submit! for postgraphics-widget — the Canvas2D counterpart to
   web.gpu/submit-webgpu! and flutter.canvas/paint-3d!.  Renders the lowered
   frame's 3D draws into an ImageData via the shared software core, blits once,
   then overlays :draw-2d / :text with native Canvas2D."
  [^js canvas lowered]
  (doseq [pass (:passes lowered)
          {:keys [pipeline op model-m stencil-clips] :as draw} (:draws pass)
          :let [kind (:op/kind op)]]
    (when (and (#{:draw-2d :text} pipeline)
               (not (and (= :draw-2d pipeline) (contains? op :instances) (empty? (:instances op))))
               (not (math/singular-2d-transform? model-m)))
      (doseq [clip stencil-clips]
        (math/matrix4->affine (:model-m clip))
        ;; Direct submissions can carry a malformed path clip; apply-clips!
        ;; indexes :segments after the blit, so validate them here too.
        (when (= :path (:clip/kind clip))
          (v/check-path-segments! (get-in clip [:op :segments]))))
      (when (= :draw-2d pipeline)
        ;; Direct submissions can have the mesh kind only on the op.
        (when (and (= :draw/mesh-2d kind) (not= :draw/mesh-2d (:op/kind draw)))
          (unsupported! :mesh-2d "Canvas2D backend does not support 2D mesh rendering"))
        (when (and (#{:draw/fill-circle :draw/stroke-circle} kind)
                   (not (and (v/finite-number? (:radius op)) (> (:radius op) 0.0))))
          (v/reject! (str kind " :radius must be > 0")))
        ;; Direct submissions can carry malformed segments; trace-path!
        ;; indexes them after the blit, so validate before touching the
        ;; canvas (lowering already validates them for lowered frames).
        (when (= :draw/path kind)
          (v/check-path-segments! (:segments op)))))
    (when (and (= :draw-2d pipeline) (#{:draw/stroke-rect :draw/stroke-circle :draw/path} kind))
      (when-some [dash (:stroke-dash op)]
        (v/check-dash-pattern! dash)
        (when-not (v/finite-number? (get op :stroke-dash-offset 0.0))
          (v/reject! ":stroke-dash-offset must be finite"))))
    (when (and (#{:draw3d/mesh :draw3d/triangles :draw3d/lines} (:op/kind draw))
               (seq (:stencil-clips draw)))
      (unsupported! :stencil-clip "Canvas2D backend does not support stencil clipping on 3D draws"))
    (when (and (= :draw/text (:op/kind draw))
               (or (= :msdf (or (get-in draw [:font/atlas :atlas/kind])
                                (get-in draw [:op :font/atlas :atlas/kind])))
                   (pos? (or (:halo-width draw)
                             (get-in draw [:op :halo-width])
                             0))))
      (unsupported! :msdf-glyph "Canvas2D backend does not support MSDF or halo text")))
  (let [support (renderer/frame-supported? capabilities lowered)]
    (when-not (:supported? support)
      (unsupported! (:capability support) (:reason support))))
  (let [^js ctx (.getContext canvas "2d")
        w (int (.-width canvas))
        h (int (.-height canvas))]
    (when (and ctx (pos? w) (pos? h))
      (let [lowered (prepare-textures lowered)
            image (.createImageData ctx w h)
            rgba (.-data image)
            depth (js/Float32Array. (* w h))]
        (clear! rgba depth w h (pack/clear-color lowered))
        (doseq [pass (:passes lowered)]
          (raster/render-3d!
            pass
            {:put-pixel! (fn [x y r g b a] (put-pixel! rgba w x y r g b a)),
             :depth-get (fn [x y] (depth-get depth w x y)),
             :depth-set! (fn [x y z] (depth-set! depth w x y z)),
             :viewport-w w,
             :viewport-h h}))
        (.putImageData ctx image 0 0)
        (doseq [pass (:passes lowered)
                draw (:draws pass)]
          (case (:pipeline draw)
            :draw-2d (paint-2d-draw! ctx draw h)
            :text (paint-text! ctx draw h)
            nil))
        nil))))
