(ns dao.postgraphics.web.canvas-test
  (:require
    [cljs.test :refer-macros [deftest is testing]]
    [dao.host.bytes :as bytes]
    [dao.postgraphics.lowering :as lower]
    [dao.postgraphics.raster :as raster]
    [dao.postgraphics.web.canvas :as canvas]))


;; ---------------------------------------------------------------------------
;; A fake Canvas2D context that records the calls submit-software! makes and
;; hands back a real Uint8ClampedArray-backed ImageData so we can inspect the
;; blitted pixels.
;; ---------------------------------------------------------------------------

(defn- fake-canvas
  [w h]
  (let [calls (atom [])
        record! (fn [& parts] (swap! calls conj (vec parts)))
        last-image (atom nil)
        ctx #js {:createImageData (fn [iw ih]
                                    (let [img #js {:data (js/Uint8ClampedArray.
                                                           (* iw ih 4)),
                                                   :width iw,
                                                   :height ih}]
                                      (reset! last-image img)
                                      img)),
                 :putImageData (fn [img x y] (record! :putImageData img x y)),
                 :save (fn [] (record! :save)),
                 :restore (fn [] (record! :restore)),
                 :translate (fn [x y] (record! :translate x y)),
                 :scale (fn [x y] (record! :scale x y)),
                 :rotate (fn [a] (record! :rotate a)),
                 :transform (fn [a b c d e f] (record! :transform a b c d e f)),
                 :setTransform (fn [& args] (apply record! :setTransform args)),
                 :beginPath (fn [] (record! :beginPath)),
                 :rect (fn [x y w h] (record! :rect x y w h)),
                 :clip (fn [& args] (swap! calls conj (into [:clip] args))),
                 :arc (fn [x y r s e] (record! :arc x y r s e)),
                 :fill (fn [& args] (swap! calls conj (into [:fill] args))),
                 :setLineDash (fn [arr] (record! :setLineDash (vec arr))),
                 :stroke (fn [] (record! :stroke)),
                 :fillRect (fn [x y w h] (record! :fillRect x y w h)),
                 :strokeRect (fn [x y w h] (record! :strokeRect x y w h)),
                 :fillText (fn [t x y] (record! :fillText t x y)),
                 :moveTo (fn [x y] (record! :moveTo x y)),
                 :lineTo (fn [x y] (record! :lineTo x y)),
                 :quadraticCurveTo (fn [a b c d]
                                     (record! :quadraticCurveTo a b c d)),
                 :bezierCurveTo (fn [a b c d e f]
                                  (record! :bezierCurveTo a b c d e f)),
                 :closePath (fn [] (record! :closePath)),
                 :drawImage (fn [img x y w h] (record! :drawImage img x y w h))}
        canvas #js {:width w, :height h, :getContext (fn [_kind] ctx)}]
    {:canvas canvas, :ctx ctx, :calls calls, :image last-image}))


(defn- call-names
  [calls]
  (set (map first @calls)))


(defn- any-pixel-channel?
  "True when any pixel in the ImageData has a non-zero value in channel ch
   (0=r 1=g 2=b 3=a)."
  [^js image ch]
  (let [data (.-data image)
        n (.-length data)]
    (loop [i ch]
      (cond (>= i n) false
            (pos? (aget data i)) true
            :else (recur (+ i 4))))))


(defn- any-red-pixel?
  [^js image]
  (any-pixel-channel? image 0))


(def ^:private identity-mvp [1 0 0 0 0 1 0 0 0 0 1 0 0 0 0 1])


;; ---------------------------------------------------------------------------
;; 3D software path: render + blit
;; ---------------------------------------------------------------------------

(deftest submit-software-blits-3d-mesh
  (testing "a red mesh is rasterized into the ImageData and blitted once"
    (let [{:keys [canvas calls image]} (fake-canvas 100 100)
          lowered {:passes [{:draws [{:pipeline :mesh-3d,
                                      :op {:vertices [[0 0 0] [50 0 0]
                                                      [25 50 0]],
                                           :indices [[0 1 2]],
                                           :fill [1 0 0 1]},
                                      :mvp identity-mvp,
                                      :model-m identity-mvp,
                                      :lights [],
                                      :camera-pos [0 0 5],
                                      :lighting-enabled false,
                                      :depth-test false,
                                      :depth-write false,
                                      :clips []}]}]}]
      (canvas/submit-software! canvas lowered)
      (is (contains? (call-names calls) :putImageData)
          "the colour buffer should be blitted exactly via putImageData")
      (is (= 1 (count (filter #(= :putImageData (first %)) @calls)))
          "blit happens once, not per draw")
      (is (any-red-pixel? @image)
          "the rasterized triangle should leave red fragments in the buffer"))))


(deftest submit-software-clears-to-clear-color
  (testing "the segment attachment clear color fills the buffer before drawing"
    (let [{:keys [canvas image]} (fake-canvas 4 4)
          lowered {:passes [{:target :default,
                             :color {:load :clear,
                                     :store :store,
                                     :clear-value [1 0 0 1]},
                             :depth {:load :clear,
                                     :store :store,
                                     :clear-value 1.0},
                             :draws []}]}]
      (canvas/submit-software! canvas lowered)
      ;; every pixel's red channel = 255 (the clear color), green = 0
      (let [data (.-data @image)]
        (is (= 255 (aget data 0)))
        (is (= 0 (aget data 1)))
        (is (= 255 (aget data 4)))))))


;; ---------------------------------------------------------------------------
;; 2D overlay path
;; ---------------------------------------------------------------------------

(deftest submit-software-paints-2d-fill-rect
  (testing "a :draw-2d fill-rect paints with native fillRect over the blit"
    (let [{:keys [canvas calls]} (fake-canvas 100 100)
          lowered {:passes [{:draws [{:pipeline :draw-2d,
                                      :op {:op/kind :draw/fill-rect,
                                           :rect [10 20 30 40],
                                           :color [0 1 0 1]},
                                      :model-m identity-mvp,
                                      :clips []}]}]}]
      (canvas/submit-software! canvas lowered)
      (let [names (call-names calls)]
        (is (contains? names :putImageData) "3D buffer still blitted first")
        (is (contains? names :fillRect) "2D rect drawn natively")
        (is (contains? names :transform)
            "the lowered model matrix is applied as a 2D affine")))))


(deftest submit-software-paints-path
  (testing "a :draw/path traces segments and fills/strokes"
    (let [{:keys [canvas calls]} (fake-canvas 100 100)
          lowered {:passes [{:draws [{:pipeline :draw-2d,
                                      :op {:op/kind :draw/path,
                                           :segments [[:move-to 0 0]
                                                      [:line-to 10 0]
                                                      [:cubic-to 12 4 14 8 16
                                                       10] [:close]],
                                           :fill [1 0 0 1],
                                           :stroke [0 0 1 1],
                                           :stroke-width 2},
                                      :model-m identity-mvp,
                                      :clips []}]}]}]
      (canvas/submit-software! canvas lowered)
      (let [names (call-names calls)]
        (is (contains? names :moveTo))
        (is (contains? names :lineTo))
        (is (contains? names :bezierCurveTo))
        (is (contains? names :closePath))
        (is (contains? names :fill) "path with :fill is filled")
        (is (contains? names :stroke) "path with :stroke is stroked")))))


(deftest submit-software-paints-image-placeholder
  (testing "a :draw/image placeholder resource paints a white rect"
    (let [{:keys [canvas calls]} (fake-canvas 100 100)
          lowered {:passes [{:draws [{:pipeline :draw-2d,
                                      :op {:op/kind :draw/image,
                                           :rect [5 5 20 20],
                                           :opacity 0.5,
                                           :resource {:resource/kind
                                                      :placeholder}},
                                      :model-m identity-mvp,
                                      :clips []}]}]}]
      (canvas/submit-software! canvas lowered)
      (let [fill-rects (filter #(= :fillRect (first %)) @calls)]
        (is (= 1 (count fill-rects)))
        (is (= [5 5 20 20] (rest (first fill-rects)))
            "placeholder fills the image rect")))))


(deftest submit-software-paints-text
  (testing "a :text draw is painted with fillText at its screen baseline"
    (let [{:keys [canvas calls]} (fake-canvas 100 100)
          lowered {:passes [{:draws [{:pipeline :text,
                                      :text "dao",
                                      :color [1 1 1 1],
                                      :font-size 12,
                                      :screen-x 5,
                                      :screen-y 30,
                                      :clips []}]}]}]
      (canvas/submit-software! canvas lowered)
      (let [text-calls (filter #(= :fillText (first %)) @calls)]
        (is (= 1 (count text-calls)))
        (is (= ["dao" 5 30] (rest (first text-calls)))
            "text drawn at the lowered screen baseline")))))


;; ---------------------------------------------------------------------------
;; Integration: real lower-frame -> submit-software!
;; ---------------------------------------------------------------------------

(deftest submit-software-from-lowered-2d-frame
  (testing "a lowered 2D frame flows through submit-software! end to end"
    (let [{:keys [canvas calls]} (fake-canvas 200 100)
          lowered (lower/lower-frame [{:op/kind :draw/fill-rect,
                                       :rect [10 20 30 40],
                                       :color [1 0 0 1]}]
                                     {:viewport-width 200,
                                      :viewport-height 100,
                                      :supports-render-targets? false,
                                      :supports-image? false})]
      (canvas/submit-software! canvas lowered)
      (is (contains? (call-names calls) :fillRect)
          "lowered :draw-2d reaches the native painter"))))


;; ---------------------------------------------------------------------------
;; CPU-samplable textures (web :image source -> :rgba bytes for the sampler)
;; ---------------------------------------------------------------------------

(deftest sample-texture-reads-js-typed-array
  (testing "the shared sampler reads a Uint8ClampedArray buffer (not just vecs)"
    (let [tex {:width 1,
               :height 1,
               :rgba (js/Uint8ClampedArray. #js [255 0 0 255])}]
      (is
        (= [1 0 0 1] (vec (raster/sample-texture tex 0 0 {:filter :nearest})))
        "0–255 typed-array bytes normalize to [0,1] via aget, not slow nth"))))


(deftest submit-software-samples-image-texture
  (testing "a mesh whose :texture is an :image source is converted + sampled"
    (let [{:keys [canvas image]} (fake-canvas 100 100)
          ;; ImageData-like green texel; cpu-texture reads (.-data image)
          green-tex {:image #js {:data (js/Uint8ClampedArray. #js [0 255 0
                                                                   255])},
                     :width 1,
                     :height 1,
                     :source-id :green-tex}
          lowered {:passes [{:draws [{:pipeline :mesh-3d,
                                      :op {:vertices [[0 0 0] [50 0 0]
                                                      [25 50 0]],
                                           :indices [[0 1 2]],
                                           :fill [1 1 1 1]},
                                      :texture green-tex,
                                      :mvp identity-mvp,
                                      :model-m identity-mvp,
                                      :lights [],
                                      :camera-pos [0 0 5],
                                      :lighting-enabled false,
                                      :depth-test false,
                                      :depth-write false,
                                      :clips []}]}]}]
      (canvas/submit-software! canvas lowered)
      (is (any-pixel-channel? @image 1)
          "white mesh × green texture should leave green fragments")
      (is (not (any-pixel-channel? @image 0))
          "no red: the texture (green) modulated the white fill"))))


(deftest submit-software-applies-stencil-clips-stroke-styles-and-evenodd
  (testing "Canvas2D applies polygon/oriented-rect :stencil-clips, stroke styling, dash arrays, and :fill-rule :evenodd"
    (let [{:keys [canvas ctx calls]} (fake-canvas 200 100)
          lowered (lower/lower-frame
                    [{:op/kind :clip/push-path
                      :segments [[:move-to 0 0] [:line-to 80 0] [:line-to 40 80] [:close]]
                      :fill-rule :evenodd}
                     {:op/kind :transform/push :rotate 0.5}
                     {:op/kind :clip/push-oriented-rect :rect [10 10 20 20]}
                     {:op/kind :draw/path
                      :segments [[:move-to 0 0] [:line-to 50 0] [:line-to 50 50] [:close]]
                      :fill [1 0 0 1]
                      :fill-rule :evenodd
                      :stroke [0 1 0 1]
                      :stroke-width 4
                      :stroke-join :round
                      :stroke-cap :square
                      :miter-limit 6.5
                      :stroke-dash [8 4]
                      :stroke-dash-offset 3}
                     {:op/kind :clip/pop}
                     {:op/kind :transform/pop}
                     {:op/kind :clip/pop}]
                    {:viewport-width 200
                     :viewport-height 100
                     :supports-render-targets? false
                     :supports-image? false})]
      (canvas/submit-software! canvas lowered)
      (is (some #(= [:clip "evenodd"] %) @calls) "evenodd polygon clip passes fill rule")
      (is (some #(= [:clip] %) @calls) "oriented-rect polygon clip emits path + clip")
      (is (some #(= [:fill "evenodd"] %) @calls) "draw/path :fill-rule :evenodd calls .fill('evenodd')")
      (is (= "round" (.-lineJoin ctx)))
      (is (= "square" (.-lineCap ctx)))
      (is (= 6.5 (.-miterLimit ctx)))
      (is (some #(= [:setLineDash [8 4]] %) @calls))
      (is (= 3.0 (.-lineDashOffset ctx))))))


(deftest submit-software-refuses-mesh-2d-and-instances-with-wgpu-unsupported
  (testing "Canvas2D submit-software! throws :wgpu/unsupported (-8) on :draw/mesh-2d and :instances"
    (let [{:keys [canvas]} (fake-canvas 100 100)
          tex {:rgba (js/Uint8Array. [255 0 0 255]) :width 1 :height 1 :cache-key :c2d-inst}
          mesh-lowered (lower/lower-frame
                         [{:op/kind :draw/mesh-2d
                           :vertices [[0 0] [10 0] [10 10]]
                           :indices [[0 1 2]]
                           :color [1 0 0 1]}]
                         {:viewport-width 100 :viewport-height 100
                          :supports-render-targets? false :supports-image? false})
          inst-lowered (lower/lower-frame
                         [{:op/kind :draw/image
                           :image/source tex
                           :rect [0 0 10 10]
                           :instances [{:pos-scale [0 0 1 1] :color [1 0 0 1]}]}]
                         {:viewport-width 100 :viewport-height 100
                          :supports-render-targets? false :supports-image? true})
          mesh-err (try (canvas/submit-software! canvas mesh-lowered) nil
                        (catch js/Error e (ex-data e)))
          inst-err (try (canvas/submit-software! canvas inst-lowered) nil
                        (catch js/Error e (ex-data e)))]
      (is (= :wgpu/unsupported (:dao.postgraphics/reason mesh-err)))
      (is (= :mesh-2d (:capability mesh-err)))
      (is (= -8 (:code mesh-err)))
      (is (= :wgpu/unsupported (:dao.postgraphics/reason inst-err)))
      (is (= :instanced-2d (:capability inst-err)))
      (is (= -8 (:code inst-err))))))


(deftest submit-software-refuses-3d-under-stencil-atomically
  (testing "Canvas2D submit-software! refuses 3D draws under :stencil-clips atomically with :wgpu/unsupported (-8)"
    (let [{:keys [canvas calls]} (fake-canvas 100 100)
          lowered (lower/lower-frame
                    [{:op/kind :draw/path
                      :segments [[:move-to 0 0] [:line-to 10 0] [:line-to 10 10] [:close]]
                      :fill [0 1 0 1]}
                     {:op/kind :camera3d/set
                      :camera3d/projection :perspective
                      :camera3d/fov 45.0
                      :camera3d/near 0.1
                      :camera3d/far 10.0
                      :camera3d/position [0.0 0.0 5.0]
                      :camera3d/rotation [0.0 0.0 0.0]}
                     {:op/kind :clip/push-path
                      :segments [[:move-to 0 0] [:line-to 80 0] [:line-to 80 80] [:close]]
                      :fill-rule :nonzero}
                     {:op/kind :draw3d/mesh
                      :vertices [[0.0 0.0 0.0] [1.0 0.0 0.0] [0.0 1.0 0.0]]
                      :indices [[0 1 2]]
                      :normals [[0.0 0.0 1.0] [0.0 0.0 1.0] [0.0 0.0 1.0]]
                      :fill [1.0 0.0 0.0 1.0]}
                     {:op/kind :clip/pop}]
                    {:viewport-width 100 :viewport-height 100
                     :supports-render-targets? false :supports-image? false})
          err (try (canvas/submit-software! canvas lowered) nil
                   (catch js/Error e (ex-data e)))]
      (is (= :wgpu/unsupported (:dao.postgraphics/reason err)))
      (is (= :stencil-clip (:capability err)))
      (is (= -8 (:code err)))
      (is (empty? @calls) "Atomic refusal paints no prior 2D ops onto Canvas2D"))))


(deftest submit-software-refuses-msdf-and-halo-and-renders-rotated-path-alpha-text
  (let [msdf {:atlas/id :c2d/msdf :atlas/generation 1 :atlas/kind :msdf
              :atlas/em-size 20.0 :atlas/px-range 4.0 :atlas/pad-px 2.0
              :atlas/texture {:width 4 :height 4 :rgba (bytes/from-vector (vec (repeat 64 255)))}
              :atlas/fallback 0x41
              :atlas/glyphs {0x41 {:advance 12.0 :bearing-x 0.0 :bearing-y 16.0 :qw 12.0 :qh 20.0
                                   :u0 0.25 :v0 0.25 :u1 0.75 :v1 0.75}}}
        alpha-halo {:passes [{:draws [{:pipeline :text
                                       :op/kind :draw/text
                                       :text "A"
                                       :color [1 1 1 1]
                                       :font-size 14.0
                                       :screen-x 10.0
                                       :screen-y 20.0
                                       :font/atlas {:atlas/kind :alpha}
                                       :halo-width 1.0
                                       :clips []}]}]}]
    (testing "Canvas2D submit-software! refuses MSDF or halo text atomically (-8)"
      (let [{:keys [canvas calls]} (fake-canvas 100 100)
            msdf-lowered (lower/lower-frame
                           [{:op/kind :draw/fill-rect :rect [0 0 10 10] :color [1 0 0 1]}
                            {:op/kind :draw/text :text "A" :position [10 20] :font/atlas msdf}]
                           {:viewport-width 100 :viewport-height 100
                            :supports-render-targets? false :supports-image? false})
            e1 (try (canvas/submit-software! canvas msdf-lowered) nil (catch js/Error e (ex-data e)))
            e2 (try (canvas/submit-software! canvas alpha-halo) nil (catch js/Error e (ex-data e)))]
        (is (= :wgpu/unsupported (:dao.postgraphics/reason e1)))
        (is (= :msdf-glyph (:capability e1)))
        (is (= -8 (:code e1)))
        (is (= :wgpu/unsupported (:dao.postgraphics/reason e2)))
        (is (= :msdf-glyph (:capability e2)))
        (is (empty? @calls))))
    (testing "Canvas2D renders non-halo :alpha text with :rotation, :glyphs-transform?, and :path"
      (let [{:keys [canvas calls]} (fake-canvas 100 100)
            lowered (lower/lower-frame
                      [{:op/kind :transform/push :scale [2 2]}
                       {:op/kind :draw/text :text "AB" :position [10 20]
                        :font-size 20.0 :rotation 0.5 :glyphs-transform? true}
                       {:op/kind :draw/text :text "AB" :position [0 0]
                        :font-size 20.0 :path [[0 0] [40 0]]}
                       {:op/kind :transform/pop}]
                      {:viewport-width 100 :viewport-height 100
                       :supports-render-targets? false :supports-image? false})]
        (canvas/submit-software! canvas lowered)
        (is (some #(= [:rotate 0.5] %) @calls))
        (is (some #(= [:transform 2.0 0.0 0.0 2.0 0.0 0.0] %) @calls))
        (is (= 3 (count (filter #(= :fillText (first %)) @calls))))))))


(deftest phase5-canvas-refuses-shadowed-mesh-before-paint
  (let [{:keys [canvas calls]} (fake-canvas 64 64)
        lowered {:passes [{:target :default
                           :draws [{:op/kind :draw3d/mesh
                                    :op {:shadow/source {:cascades [{}]}}}
                                   {:op/kind :draw/fill-rect}]}]}
        err (try (canvas/submit-software! canvas lowered) nil
                 (catch js/Error e (ex-data e)))]
    (is (= [:wgpu/unsupported :mesh-3d-shadowed -8]
           ((juxt :event :capability :code) err)))
    (is (empty? @calls))))


(deftest canvas-refuses-custom-font-atlas-before-paint
  (let [{:keys [canvas calls]} (fake-canvas 64 64)
        lowered {:passes [{:target :default
                           :draws [{:op/kind :draw/text
                                    :font/atlas {:atlas/kind :alpha}}]}]}
        err (try (canvas/submit-software! canvas lowered) nil
                 (catch js/Error e (ex-data e)))]
    (is (= [:wgpu/unsupported :custom-font-atlas -8]
           ((juxt :event :capability :code) err)))
    (is (empty? @calls))))


(deftest screen-space-dashes-under-nonuniform-scale
  (doseq [[end [dx dy]] [[[28 8] [1 0]] [[8 28] [0 -1]]]]
    (let [{:keys [canvas ctx calls]} (fake-canvas 80 80)
          lowered (lower/lower-frame [{:op/kind :transform/push :scale [2 1]}
                                      {:op/kind :draw/path
                                       :segments [[:move-to 8 8] (into [:line-to] end)]
                                       :stroke [1 0 0 1] :stroke-width 4
                                       :stroke-dash [8 8] :stroke-dash-offset 2}
                                      {:op/kind :transform/pop}]
                                     {:viewport-width 80 :viewport-height 80})]
      (canvas/submit-software! canvas lowered)
      (is (= [[:transform 2 0 0 1 0 0]
              [:lineTo (first end) (second end)]
              [:setTransform 1 0 0 1 0 0]
              [:setLineDash [8 8]]
              [:stroke]]
             (filterv #(#{:transform :lineTo :setTransform :setLineDash :stroke} (first %)) @calls)))
      (is (= 4 (.-lineWidth ctx)))
      (is (= 2 (.-lineDashOffset ctx)))
      (when (exists? js/document)
        (let [surface (.createElement js/document "canvas")
              _ (set! (.-width surface) 80)
              _ (set! (.-height surface) 80)
              ^js pixels (.getContext surface "2d")
              red (fn [x y] (aget (.-data (.getImageData pixels x y 1 1)) 0))]
          (canvas/submit-software! surface lowered)
          (is (= [255 0 255]
                 (mapv (fn [d] (red (+ 16 (* d dx)) (+ 72 (* d dy)))) [3 9 16])))
          (is (zero? (red (+ 16 (* 3 dx) (* 3 dy))
                          (+ 72 (* 3 dy) (* 3 dx))))))))))
