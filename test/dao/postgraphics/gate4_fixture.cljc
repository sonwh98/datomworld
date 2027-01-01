(ns dao.postgraphics.gate4-fixture
  "Synthetic Earth/Moon-topology fixture for Gate 4 (Slice 0D), without any
   `datomworld.demo.*` namespace: one external scene World with a perspective
   camera, a directional light, an environment and three indexed textured
   Blinn-Phong meshes (Earth sphere, Moon sphere, ring), procedural textures
   supplied in-test, and top-left UI Worlds that view it through one or two
   overlapping `:view/portal`s under HUD shapes. Shared by the Tier 1-3 tests
   (`yang.postgraphics.wgpu.portal-test`) and the Tier 4 real-WebGPU harness
   (`dao.postgraphics.gate4-portal-shaders-test`)."
  #?@(:cljd [(:require
               [dao.postgraphics.profile :as profile]
               [dao.nao.wgpu.mock :as mock]
               [yang.postgraphics.wgpu.composer :as composer]
               [yang.postgraphics.wgpu.portal :as portal]
               [yang.postgraphics.wgpu.scene :as scene]
               [yang.postgraphics.wgpu.scene-world :as scene-world]
               [yang.postgraphics.wgpu.shaders.draw2d :as draw2d-shader]
               [yang.postgraphics.wgpu.shaders.mesh :as mesh-shader]
               ["dart:convert" :as dart-convert])
             (:import ["dart:core" List Map])]
      :clj [(:require
              [dao.postgraphics.profile :as profile]
              [dao.nao.wgpu.mock :as mock]
              [yang.postgraphics.wgpu.composer :as composer]
              [yang.postgraphics.wgpu.portal :as portal]
              [yang.postgraphics.wgpu.scene :as scene]
              [yang.postgraphics.wgpu.scene-world :as scene-world]
              [yang.postgraphics.wgpu.shaders.draw2d :as draw2d-shader]
              [yang.postgraphics.wgpu.shaders.mesh :as mesh-shader]
              [clojure.data.json :as json])]
      :default [(:require
                  [dao.postgraphics.profile :as profile]
                  [dao.nao.wgpu.mock :as mock]
                  [yang.postgraphics.wgpu.composer :as composer]
                  [yang.postgraphics.wgpu.portal :as portal]
                  [yang.postgraphics.wgpu.scene :as scene]
                  [yang.postgraphics.wgpu.scene-world :as scene-world]
                  [yang.postgraphics.wgpu.shaders.draw2d :as draw2d-shader]
                  [yang.postgraphics.wgpu.shaders.mesh :as mesh-shader])]))


(def ^:private surface :main)


(def sentinel
  "Root pre-fill outside every portal rect. Magenta, opaque, exact bytes."
  [255 0 255 255])


(def root-extent [64 48])


(def background [0.015 0.018 0.04 1.0])


(def ambient [0.08 0.1 0.14])


(def earth-pose {:position [0.0 2.8 11.0] :orientation [-0.119712 0.0 0.0 0.992809]})


(def moon-side-pose {:position [6.0 1.0 9.0] :orientation [0.0 0.258819 0.0 0.965926]})


(defn- light-orientation
  "The pose `yang.gui/light-node` builds for a direction from surface to
   light: the shortest arc from -Z onto it."
  [[x y z]]
  (let [n (scene/msqrt (+ (* x x) (* y y) (* z z)))
        x (/ x n) y (/ y n) z (/ z n)
        q [y (- x) 0.0 (- 1.0 z)]
        l (scene/msqrt (reduce + (map #(* % %) q)))]
    (mapv #(/ % l) q)))


(defn uv-sphere
  "Indexed UV sphere of `segs` x `rings` quads, normals = normalized position."
  [radius segs rings]
  (let [vertex (fn [r s]
                 (let [phi (* scene/PI (/ r rings))
                       theta (* 2.0 scene/PI (/ s segs))
                       sp (scene/msin phi)]
                   [(* radius sp (scene/mcos theta))
                    (* radius (scene/mcos phi))
                    (* radius sp (scene/msin theta))]))
        verts (vec (for [r (range (inc rings)) s (range segs)] (vertex r s)))
        uvs (vec (for [r (range (inc rings)) s (range segs)] [(/ s segs) (/ r rings)]))
        norms (vec (map #(mapv (fn [c] (/ c radius)) %) verts))
        tris (vec (mapcat (fn [[r s]]
                            (let [a (+ (* r segs) s)
                                  b (+ (* r segs) (mod (inc s) segs))
                                  c (+ a segs)
                                  d (+ b segs)]
                              [[a c b] [b c d]]))
                          (for [r (range rings) s (range segs)] [r s])))]
    {:op/kind :scene/geometry :topology :triangles :vertices verts :normals norms
     :uvs uvs :indices tris}))


(defn annulus
  "Flat ring in the XZ plane, inner to outer radius, double sided, UV v
   running radially."
  [inner outer segs]
  (let [verts (vec (mapcat (fn [i]
                             (let [a (* 2.0 scene/PI (/ i segs))
                                   c (scene/mcos a) s (scene/msin a)]
                               [[(* inner c) 0.0 (* inner s)] [(* outer c) 0.0 (* outer s)]]))
                           (range segs)))
        norms (vec (repeat (* 2 segs) [0.0 1.0 0.0]))
        uvs (vec (mapcat (fn [_] [[0.0 0.0] [1.0 1.0]]) (range segs)))
        tris (vec (mapcat (fn [i]
                            (let [a (* 2 i) b (inc a)
                                  c (* 2 (mod (inc i) segs)) d (inc c)]
                              [[a c b] [b c d]]))
                          (range segs)))]
    {:op/kind :scene/geometry :topology :triangles :vertices verts :normals norms
     :uvs uvs :indices tris :double-sided? true}))


(def closure
  "The prototype definitions the scene's instances place."
  {:gate4/sphere (uv-sphere 1.0 12 8)
   :gate4/ring (annulus 1.0 2.5 24)})


(defn- texture
  [r g b]
  {:rgba (vec (mapcat (fn [_] [r g b 255]) (range 16))) :width 4 :height 4})


(def textures
  "sRGB-encoded base colors; the Earth texture is deliberately mid-gray so the
   blue base-color factor tints it, as the legacy Earth does."
  {:gate4/earth (texture 128 128 128)
   :gate4/moon (texture 180 180 170)
   :gate4/ring (texture 220 200 160)})


(def blinn-phong
  "The legacy Earth/Moon material parameters, verbatim from the demo scene."
  {:earth {:model :material/blinn-phong :base-color :gate4/earth
           :base-color-factor [0.34 0.68 1.0 1.0] :specular [0.2 0.26 0.32] :shininess 20.0}
   :moon {:model :material/blinn-phong :base-color :gate4/moon
          :base-color-factor [0.72 0.72 0.68 1.0] :specular [0.08 0.08 0.08] :shininess 8.0}
   :ring {:model :material/blinn-phong :base-color :gate4/ring
          :base-color-factor [0.85 0.78 0.62 1.0] :specular [0.06 0.06 0.04] :shininess 4.0}})


(def scene-world
  "The external scene World `:gate4/scene`: Earth, Moon and ring instances
   under a perspective camera (two cameras, one per view), a directional
   light and an environment, mirroring the canonical Earth/Moon closure."
  {:dao.postgraphics/world :gate4/scene
   :frame 1
   :dao.postgraphics/profile :profile/earth-moon
   :clocks {:master :display :anchor-us 0 :display {:tick 0 :hz 60}}
   :space {:id :space/world :units :m :origin :center :extent [800 600]}
   :roots [:root]
   :nodes {:root {:id :root :op/kind :scene/group :units :metres
                  :children [[:gate4/scene :camera] [:gate4/scene :camera-b]
                             [:gate4/scene :light] [:gate4/scene :environment]
                             [:gate4/scene :earth] [:gate4/scene :moon] [:gate4/scene :ring]]}
           :camera {:id :camera :op/kind :scene/camera :projection :perspective
                    :vertical-fov-deg 48.0 :near 0.1 :far 80.0 :pose earth-pose}
           :camera-b {:id :camera-b :op/kind :scene/camera :projection :perspective
                      :vertical-fov-deg 48.0 :near 0.1 :far 80.0 :pose moon-side-pose}
           :light {:id :light :op/kind :light/directional
                   :pose {:position [0.0 0.0 0.0] :orientation (light-orientation [-0.4 0.7 0.9])}
                   :illuminance 1.55 :color [1.0 0.96 0.86]}
           :environment {:id :environment :op/kind :scene/environment
                         :ambient ambient :background background}
           :earth {:id :earth :op/kind :scene/instance :prototype :gate4/sphere
                   :transform [:compose [:scale 2.0 2.0 2.0] [:rotate-y 0.3]]
                   :material (:earth blinn-phong)}
           :moon {:id :moon :op/kind :scene/instance :prototype :gate4/sphere
                  :transform [:compose [:scale 0.54 0.54 0.54] [:translate 4.7 0.42 2.0]]
                  :material (:moon blinn-phong)}
           :ring {:id :ring :op/kind :scene/instance :prototype :gate4/ring
                  :transform [:rotate-z 1.4]
                  :material (:ring blinn-phong)}}
   :definitions [:gate4/sphere :gate4/ring]
   :source :gate4/test})


(def worlds
  {:gate4/scene scene-world})


(def hud-default
  "The default HUD: a semi-transparent rect over the portal's Earth and an
   opaque white one outside the portal."
  [{:id :hud-over :rect [12 12 16 8] :fill [0.2 0.4 0.9 0.5]}
   {:id :hud-outside :rect [40 8 8 8] :fill [1.0 1.0 1.0 1.0]}])


(defn ui-world
  "A 64x48 top-left UI World: `portals` is a vector of
   `{:id :translate [tx ty] :extent [w h] :camera}`, each a `:view/portal` of
   the scene inside its own translated, clipped viewport group, then a HUD
   group of `hud-shapes`. Shapes are `{:id :rect [x y w h] :fill rgba}`."
  ([]
   (ui-world [{:id :portal :translate [4 4] :extent [32 32] :camera :camera}] hud-default))
  ([portals hud-shapes]
   (ui-world portals hud-shapes [0 0]))
  ([portals hud-shapes hud-origin]
   (let [ref (fn [id] [:gate4/ui id])
         viewport-id (fn [p] (keyword (str (name (:id p)) "-viewport")))
         portal-node (fn [{:keys [id extent camera]}]
                       {:id id :op/kind :view/portal :root :gate4/scene :camera camera
                        :extent (mapv double extent) :clip [:rect (into [0 0] extent)]})
         viewport (fn [{:keys [translate extent] :as p}]
                    {:id (viewport-id p) :op/kind :ui/group
                     :transform (into [:translate] translate)
                     :clip [:rect (into [0 0] extent)]
                     :children [(ref (:id p))]})
         hud-node (fn [{:keys [id rect fill]}]
                    {:id id :op/kind :vector/shape :shape [:rect rect] :fill fill})]
     {:dao.postgraphics/world :gate4/ui
      :frame 1
      :dao.postgraphics/profile :profile/earth-moon
      :clocks {:master :display :anchor-us 0 :display {:tick 0 :hz 60}}
      :space {:id :space/ui :units :px :origin :top-left :extent (mapv double root-extent)}
      :roots [:root]
      :nodes (into {:root {:id :root :op/kind :ui/group
                           :children (into (mapv #(ref (viewport-id %)) portals) [[:gate4/ui :hud]])}
                    :hud {:id :hud :op/kind :ui/group
                          :transform (into [:translate] hud-origin)
                          :children (mapv (fn [s] (ref (:id s))) hud-shapes)}}
                   (concat
                     (map (fn [s] [(:id s) (hud-node s)]) hud-shapes)
                     (mapcat (fn [p]
                               [[(:id p) (portal-node p)]
                                [(viewport-id p) (viewport p)]])
                             portals)))
      :definitions []
      :source :gate4/test})))


(def two-portals
  "Two overlapping portals with distinct cameras: the second overlaps the
   first's lower-right quadrant."
  [{:id :portal-a :translate [4 4] :extent [32 32] :camera :camera}
   {:id :portal-b :translate [20 12] :extent [32 32] :camera :camera-b}])


(def hud-over-all
  "A semi-transparent HUD rect over the overlap of both portals, placed where
   the second camera's Earth is lit, and an opaque one outside both."
  [{:id :hud-over :rect [30 24 8 8] :fill [0.2 0.4 0.9 0.5]}
   {:id :hud-outside :rect [4 40 8 6] :fill [1.0 1.0 1.0 1.0]}])


(def ^:private full-triangle
  "One triangle covering a 90-degree view at depth 5 from the origin."
  {:op/kind :scene/geometry :topology :triangles
   :vertices [[-20.0 -20.0 -5.0] [20.0 -20.0 -5.0] [0.0 20.0 -5.0]]
   :normals [[0.0 0.0 1.0] [0.0 0.0 1.0] [0.0 0.0 1.0]]
   :indices [[0 1 2]]})


(defn coplanar-ui-world
  "An in-world (scoped-ref) portal onto a scene of two identical triangles at
   the same depth, A red drawn first and B green second, under a 16x16
   viewport at the root origin. A unit-white ambient environment (no lights)
   makes each triangle's vertex colour its exact shade, so the pixel names the
   triangle that won the depth test. The portal carries the gui emitter's
   inline `:children [root]` shape."
  []
  (let [pose {:position [0.0 0.0 0.0] :orientation [0.0 0.0 0.0 1.0]}]
    {:dao.postgraphics/world :gate4/coplanar
     :frame 1
     :dao.postgraphics/profile :profile/earth-moon
     :clocks {:master :display :anchor-us 0 :display {:tick 0 :hz 60}}
     :space {:id :space/ui :units :px :origin :top-left :extent [16.0 16.0]}
     :roots [:root]
     :nodes {:root {:id :root :op/kind :ui/group :children [[:gate4/coplanar :viewport]]}
             :viewport {:id :viewport :op/kind :ui/group
                        :children [[:gate4/coplanar :portal]]}
             :portal {:id :portal :op/kind :view/portal :root [:gate4/coplanar :scene-3d]
                      :camera :camera :extent [16.0 16.0] :children [[:gate4/coplanar :scene-3d]]}
             :scene-3d {:id :scene-3d :op/kind :scene/group :units :metres
                        :children [[:gate4/coplanar :camera] [:gate4/coplanar :environment]
                                   [:gate4/coplanar :a] [:gate4/coplanar :b]]}
             :camera {:id :camera :op/kind :scene/camera :projection :perspective
                      :vertical-fov-deg 90.0 :near 0.1 :far 100.0 :pose pose}
             :environment {:id :environment :op/kind :scene/environment
                           :ambient [1.0 1.0 1.0] :background [0.0 0.0 0.0 1.0]}
             :a (assoc full-triangle :id :a :color [1.0 0.0 0.0 1.0])
             :b (assoc full-triangle :id :b :color [0.0 1.0 0.0 1.0])}
     :definitions []
     :source :gate4/test}))


(def contrast-textures
  "2x1 contrasting black/white sRGB texture for verifying per-texel sRGB
   decoding prior to bilinear filtering (midpoint linear = 0.5, sRGB ~ 188,
   NOT pre-decoded midpoint 0.214 / sRGB ~ 128)."
  (assoc textures
         :gate4/bw-contrast {:rgba [0 0 0 255 255 255 255 255] :width 2 :height 1}))


(defn zero-light-ui-world
  "An in-world portal whose scene has ZERO lights (no ambient, no directional
   lights), exercising the 96-byte minimum Lighting storage binding with one
   zeroed dummy Light per docs/design/dao.postgraphics.v10.md §6."
  []
  (let [pose {:position [0.0 0.0 0.0] :orientation [0.0 0.0 0.0 1.0]}]
    {:dao.postgraphics/world :gate4/zero-light
     :frame 1
     :dao.postgraphics/profile :profile/earth-moon
     :clocks {:master :display :anchor-us 0 :display {:tick 0 :hz 60}}
     :space {:id :space/ui :units :px :origin :top-left :extent [16.0 16.0]}
     :roots [:root]
     :nodes {:root {:id :root :op/kind :ui/group :children [[:gate4/zero-light :viewport]]}
             :viewport {:id :viewport :op/kind :ui/group
                        :children [[:gate4/zero-light :portal]]}
             :portal {:id :portal :op/kind :view/portal :root [:gate4/zero-light :scene-3d]
                      :camera :camera :extent [16.0 16.0] :children [[:gate4/zero-light :scene-3d]]}
             :scene-3d {:id :scene-3d :op/kind :scene/group :units :metres
                        :children [[:gate4/zero-light :camera] [:gate4/zero-light :env]
                                   [:gate4/zero-light :tri]]}
             :camera {:id :camera :op/kind :scene/camera :projection :perspective
                      :vertical-fov-deg 90.0 :near 0.1 :far 100.0 :pose pose}
             :env {:id :env :op/kind :scene/environment :background [0.1 0.2 0.4 1.0]}
             :tri {:id :tri :op/kind :scene/geometry :topology :triangles
                   :vertices [[-3.5 -3.5 -5.0] [3.5 -3.5 -5.0] [0.0 3.5 -5.0]]
                   :normals [[0.0 0.0 1.0] [0.0 0.0 1.0] [0.0 0.0 1.0]]
                   :indices [[0 1 2]] :color [1.0 1.0 1.0 1.0]}}
     :definitions []
     :source :gate4/test}))


(defn contrast-nonuniform-ui-world
  "An in-world portal with (1) a quad sampling the 2x1 black/white contrasting
   sRGB texture at exact UV midpoint (0.5, 0.5) under unit white ambient, and
   (2) a nonuniform-scaled lit quad (`[:scale 4.0 1.0 1.0]`) with distinct
   vertex normals so post-interpolation normalization differs cleanly from
   pre-normalized interpolation."
  []
  (let [pose {:position [0.0 0.0 0.0] :orientation [0.0 0.0 0.0 1.0]}]
    {:dao.postgraphics/world :gate4/contrast
     :frame 1
     :dao.postgraphics/profile :profile/earth-moon
     :clocks {:master :display :anchor-us 0 :display {:tick 0 :hz 60}}
     :space {:id :space/ui :units :px :origin :top-left :extent [32.0 32.0]}
     :roots [:root]
     :nodes {:root {:id :root :op/kind :ui/group :children [[:gate4/contrast :viewport]]}
             :viewport {:id :viewport :op/kind :ui/group
                        :children [[:gate4/contrast :portal]]}
             :portal {:id :portal :op/kind :view/portal :root [:gate4/contrast :scene-3d]
                      :camera :camera :extent [32.0 32.0] :children [[:gate4/contrast :scene-3d]]}
             :scene-3d {:id :scene-3d :op/kind :scene/group :units :metres
                        :children [[:gate4/contrast :camera] [:gate4/contrast :env]
                                   [:gate4/contrast :light] [:gate4/contrast :tex-quad]
                                   [:gate4/contrast :scale-quad]]}
             :camera {:id :camera :op/kind :scene/camera :projection :perspective
                      :vertical-fov-deg 90.0 :near 0.1 :far 100.0 :pose pose}
             :env {:id :env :op/kind :scene/environment
                   :ambient [0.0 0.0 0.0] :background [0.05 0.05 0.05 1.0]}
             :light {:id :light :op/kind :light/directional
                     :pose {:position [0.0 0.0 0.0] :orientation (light-orientation [1.0 0.0 0.0])}
                     :illuminance 1.0 :color [1.0 1.0 1.0]}
             ;; Left half of portal: constant UV 0.5 samples exact 50/50 blend of black & white texels,
             ;; normal +X faces the light directly (n.l = 1.0) so output = linear_to_srgb(0.5) ≈ 188.
             :tex-quad {:id :tex-quad :op/kind :scene/geometry :topology :triangles
                        :vertices [[-5.0 -5.0 -5.0] [0.0 -5.0 -5.0] [0.0 5.0 -5.0] [-5.0 5.0 -5.0]]
                        :normals [[1.0 0.0 0.0] [1.0 0.0 0.0] [1.0 0.0 0.0] [1.0 0.0 0.0]]
                        :uvs [[0.5 0.5] [0.5 0.5] [0.5 0.5] [0.5 0.5]]
                        :indices [[0 1 2] [0 2 3]]
                        :texture :gate4/bw-contrast
                        :color [1.0 1.0 1.0 1.0]}
             ;; Right half of portal: nonuniform scale [4 1 1] shrinks X normal component by 1/4,
             ;; interpolating [0.25 0 0] and [0 1 0] before fragment normalization!
             :scale-quad {:id :scale-quad :op/kind :scene/geometry :topology :triangles
                          :transform [:scale 4.0 1.0 1.0]
                          :vertices [[0.0 -5.0 -5.0] [1.25 -5.0 -5.0] [1.25 5.0 -5.0] [0.0 5.0 -5.0]]
                          :normals [[1.0 0.0 0.0] [0.0 1.0 0.0] [0.0 1.0 0.0] [1.0 0.0 0.0]]
                          :indices [[0 1 2] [0 2 3]]
                          :color [1.0 1.0 1.0 1.0]}}
     :definitions [:gate4/bw-contrast]
     :source :gate4/test}))


(def lower-opts
  "Default lowering options for the fixture worlds."
  {:attempt-id [9 0]
   :segment :gate4
   :format :rgba8unorm-srgb
   :worlds worlds
   :textures contrast-textures
   :closure closure})


(def directory "test/fixtures/postgraphics/gate4")


;; ---------------------------------------------------------------------------
;; CPU reference compositor: the oracle for Tiers 2 and 4
;; ---------------------------------------------------------------------------

(defn cpu-quant
  "Linear unit to the byte an 8-bit attachment stores: round half up, clamped."
  [c]
  (long (min 255 (max 0 (+ 0.5 (* 255.0 (double c)))))))


(defn cpu-encode-bytes
  "Linear straight RGBA to the bytes an sRGB 8-bit attachment stores."
  [[r g b a]]
  (let [srgb (scene/linear->srgb [r g b a])]
    [(cpu-quant (nth srgb 0)) (cpu-quant (nth srgb 1)) (cpu-quant (nth srgb 2)) (cpu-quant a)]))


(defn cpu-decode-bytes
  "The linear straight RGBA an sRGB 8-bit attachment yields on sampling or
   blending."
  [bytes]
  (let [unit (mapv #(/ (double %) 255.0) bytes)
        linear (scene/srgb->linear unit)]
    [(nth linear 0) (nth linear 1) (nth linear 2) (nth unit 3)]))


(def background-bytes
  "The fixture environment background as the cleared attachment stores it."
  (cpu-encode-bytes (scene/srgb->linear background)))


(defn cpu-over
  "Straight-alpha linear `src` over stored `dst` bytes exactly as the root
   attachment blends: premultiplied-over in linear space, then sRGB 8-bit
   storage. The blend itself is `profile/blend-pixel-premultiplied`."
  [src dst]
  (let [pm (fn [[r g b a]] [(* r a) (* g a) (* b a) a])
        out (profile/blend-pixel-premultiplied :source-over (pm src) (pm (cpu-decode-bytes dst)))
        a (nth out 3)
        straight (if (pos? a) [(/ (nth out 0) a) (/ (nth out 1) a) (/ (nth out 2) a) a] [0.0 0.0 0.0 0.0])]
    (cpu-encode-bytes straight)))


(defn cpu-render-portal
  "Rasterize a `:cpu` portal descriptor into its offscreen image: the
   background clear, then every triangle with its own depth buffer, through
   `scene/rasterize-triangle!`. Answers `{:w :h :dest :background :get}` in
   sRGB 8-bit, as the attachment stores it; `get` is `[x y] -> bytes`. The
   shade functions answer sRGB unit floats (the attachment's stored value),
   so they are quantized, not encoded again; only the background clear is
   authored linear and encoded. The real-GPU readback caught the double
   encoding this oracle had before Slice 0D's Tier 4 run."
  [{:keys [dest-rect] {:keys [extent depth-clear background triangles draws]} :scene}]
  (let [[w h] extent
        px (atom {})
        depth (atom {})
        bg (cpu-encode-bytes (scene/srgb->linear background))
        sink {:put-pixel! (fn [x y r g b a] (swap! px assoc [x y] (mapv cpu-quant [r g b a])))
              :depth-get (fn [x y] (get @depth [x y] depth-clear))
              :depth-set! (fn [x y z] (swap! depth assoc [x y] z))
              :viewport-w w :viewport-h h :clips [] :depth-test? true :depth-write? true}
        _ (doseq [y (range h) x (range w)] (swap! px assoc [x y] bg))]
    (doseq [t triangles :let [d (nth draws (:draw t))]]
      (scene/rasterize-triangle! (:v0 t) (:v1 t) (:v2 t)
                                 (assoc sink :shade-fn (:shade-fn d) :depth-compare (:depth-compare d))))
    {:w w :h h :dest dest-rect :background bg
     :get (fn [x y] (get @px [x y] bg))}))


(defn cpu-composite-root
  "The reference compositor over a lowered portal fragment: the root
   pre-filled with the sentinel, then the painter order applied. A portal
   composites its offscreen image, opaque, over its clipped rect; a HUD leaf
   `{:id :rect :fill}` its solid fill over its rect. Answers `[x y] -> bytes`
   for every pixel of the root extent."
  [res hud-shapes]
  (let [{:keys [extent order portals]} (:cpu res)
        [width height] extent
        root (atom (into {} (for [y (range height) x (range width)] [[x y] sentinel])))
        images (into {} (map (fn [p] [(:index p) (cpu-render-portal p)]) portals))]
    (doseq [entry order]
      (cond
        (= :portal (:kind entry))
        (let [{[cx cy cw ch] :clip-rect} (nth portals (:index entry))
              img (images (:index entry))]
          (doseq [y (range (long cy) (long (+ cy ch)))
                  x (range (long cx) (long (+ cx cw)))]
            (swap! root assoc [x y] (cpu-over (cpu-decode-bytes ((:get img) (- x (long cx)) (- y (long cy))))
                                              (get @root [x y])))))

        :else
        (when-let [shape (some #(when (= (:node-id entry) (:id %)) %) hud-shapes)]
          (let [[x0 y0 w h] (:rect shape)]
            (doseq [y (range (long y0) (long (+ y0 h)))
                    x (range (long x0) (long (+ x0 w)))]
              (swap! root assoc [x y] (cpu-over (:fill shape) (get @root [x y]))))))))
    @root))


(defn cpu-sentinel-outside?
  "True when every pixel outside `rects` is the exact sentinel."
  [pixels rects]
  (every? (fn [[x y :as p]]
            (or (some (fn [[rx ry rw rh]] (and (>= x rx) (< x (+ rx rw)) (>= y ry) (< y (+ ry rh)))) rects)
                (= sentinel (get pixels p))))
          (keys pixels)))


;; ---------------------------------------------------------------------------
;; Tier 4: the real-WebGPU wire, the frozen artifacts and the goldens
;; ---------------------------------------------------------------------------

(def programs
  "Every program a Gate 4 frame puts: the three draw2d ones the composite and
   the HUD need, then the frozen mesh program the offscreen steps draw with."
  (into (portal/portal-programs) (scene-world/scene-programs)))


(def shader-files
  "The distinct shader sources by frozen file name. The mesh source is the
   p1 `mesh-linear` emission verbatim: `{:target :linear :image :linear}`
   are the emitter's defaults, so no P1 hash moves."
  {"draw2d.wgsl" (draw2d-shader/emit {:target :linear})
   "mesh.wgsl" (mesh-shader/emit {:target :linear :image :linear})})


(defn id-text
  "A keyword id without its colon: `:scene-world/mesh` -> `scene-world/mesh`."
  [id]
  (if (namespace id) (str (namespace id) "/" (name id)) (name id)))


(defn hashes
  "The frozen program table: one `[id digest]` row per program, in the order
   the frames put them."
  []
  (mapv (fn [{:dao.nao.wgpu/keys [id digest]}] [(id-text id) digest]) programs))


(def tier4-frames
  "The Gate 4 real-WebGPU frames, one per criterion, each with the root
   probes it answers and the HUD shapes the CPU compositor paints. Probes sit
   on pixel interiors (never on a triangle edge, where the CPU rasterizer's
   and the GPU's fill rules may disagree by a pixel)."
  [{:label :a-sentinel
    :ui-world (ui-world) :hud hud-default :depth-compare scene-world/default-depth-compare
    :probes [[0 0] [63 47] [36 20] [20 3] [5 5] [34 34] [20 16] [23 18] [19 23] [44 12]]}
   {:label :b-coplanar-less-equal
    :ui-world (coplanar-ui-world) :hud [] :depth-compare :less-equal
    :probes [[0 0] [8 8] [15 15] [3 12]]}
   {:label :b-coplanar-less
    :ui-world (coplanar-ui-world) :hud [] :depth-compare :less
    :probes [[0 0] [8 8] [15 15] [3 12]]}
   {:label :c-hud-over-portal
    :ui-world (ui-world) :hud hud-default :depth-compare scene-world/default-depth-compare
    :probes [[20 16] [21 17] [19 15] [44 12] [39 12]]}
   {:label :d-two-portals
    :ui-world (ui-world two-portals hud-over-all) :hud hud-over-all
    :depth-compare scene-world/default-depth-compare
    ;; [17 23] portal-1 Earth; [8 8] [16 30] portal-1 exclusive clear;
    ;; [31 33] uncovered portal-2-over-portal-1 lit Earth (outside HUD [30 24 8 8]);
    ;; [34 27] [33 29] [31 29] HUD over overlap;
    ;; [44 20] [38 35] portal-2 exclusive (outside portal-1 & HUD);
    ;; [8 42] opaque HUD outside; [60 46] [19 40] sentinel.
    :probes [[17 23] [8 8] [16 30] [31 33] [34 27] [33 29] [31 29] [44 20] [38 35] [8 42] [60 46] [19 40]]}
   {:label :e-zero-light
    :ui-world (zero-light-ui-world) :hud [] :depth-compare scene-world/default-depth-compare
    :probes [[1 1] [8 10] [14 1]]}
   {:label :f-contrast-nonuniform
    :ui-world (contrast-nonuniform-ui-world) :hud [] :depth-compare scene-world/default-depth-compare
    :probes [[8 16] [24 16]]}])


(defn tier4-lowered
  "The authored portal fragment of one frame, as the device would receive it
   before linking."
  [frame]
  (portal/lower-portal-fragment (:ui-world frame)
                                (assoc lower-opts :programs programs
                                       :depth-compare (:depth-compare frame))))


(def ^:private selection
  {:epoch 4 :surface surface :generation 7 :attempt-id (:attempt-id lower-opts)})


(defn- configured-boundary
  "A mock device boundary whose root surface is configured at the fixture's
   root extent and sRGB format, generation 7."
  []
  (:boundary (first (mock/execute (mock/open 4 {:surfaces {surface {:backings 2}}})
                                  {:dao.nao.wgpu/op :dao.nao.wgpu/surface :dao.nao.wgpu/epoch 4
                                   :dao.nao.wgpu/request [1 0] :dao.nao.wgpu/slot surface
                                   :dao.nao.wgpu/generation 7 :dao.nao.wgpu/action :configure
                                   :dao.nao.wgpu/extent root-extent
                                   :dao.nao.wgpu/format :rgba8unorm-srgb :dao.nao.wgpu/alpha :opaque
                                   :dao.nao.wgpu/transfer :srgb}))))


(defn tier4-plan
  "One frame's authored plan closed by `composer/link` against a configured
  boundary: the exact commands a device receives, request numbers included."
  [frame]
  (let [{:keys [fragment]} (tier4-lowered frame)]
    (composer/link (configured-boundary)
                   (assoc selection :setup (:setup fragment) :steps (:steps fragment)
                          :selection selection))))


(defn- wire-keyword
  "A keyword by name; a qualified resource id part by `id-text`."
  [x]
  (if (keyword? x) (id-text x) x))


(defn- wire-value
  [v]
  (cond
    (keyword? v) (name v)
    (map? v) (into {} (map (fn [[k x]] [(name k) (wire-value x)])) v)
    (vector? v) (mapv wire-value v)
    :else v))


(defn- wire-fields
  "A map of enum-like values: keys by name, keyword values by `str`, nested."
  [m]
  (wire-value m))


(defn- wire-ref
  [id]
  (mapv wire-keyword id))


(defn- wire-op
  [op]
  (cond-> {:program (id-text (:program op))
           :entry (wire-fields (:entry op))
           :draw (wire-fields (:draw op))}
    (:state op) (assoc :state (wire-fields (:state op)))
    (:vertices op) (assoc :vertices (mapv (fn [[slot ref]] [slot (wire-ref (:resource ref))])
                                          (sort-by first (:vertices op))))
    (:index op) (assoc :index {:resource (wire-ref (get-in op [:index :resource]))
                               :format (name (get-in op [:index :format]))})
    (:bind op) (assoc :bind (mapv (fn [[slot ref]]
                                    [(vec slot) (cond
                                                  (:resource ref) {:resource (wire-ref (:resource ref))}
                                                  (:sampler ref) {:sampler (wire-fields (:sampler ref))})])
                                  (sort-by (comp vec first) (:bind op))))
    (:viewport op) (assoc :viewport (:viewport op))
    (:scissor op) (assoc :scissor (:scissor op))))


(defn- wire-target
  [target]
  (if (= :surface (:target target)) "surface" (wire-ref (get-in target [:target :resource]))))


(defn- wire-step
  [step]
  {:kind (name (:kind step))
   :colors (mapv (fn [c]
                   (cond-> {:target (wire-target c) :load (name (:load c)) :store (name (:store c))}
                     (:clear c) (assoc :clear (mapv double (:clear c)))))
                 (:colors step))
   :depth-stencil (some-> (:depth-stencil step)
                          (-> (assoc :target (wire-ref (get-in step [:depth-stencil :target :resource])))
                              (update :depth-load name)
                              (update :depth-store name)
                              (update :depth-clear double)))
   :ops (mapv wire-op (:ops step))})


(defn- wire-program
  [c]
  {:id (id-text (:dao.nao.wgpu/id c))
   :wgsl (:dao.nao.wgpu/wgsl c)
   :digest (:dao.nao.wgpu/digest c)
   :vertex (mapv (fn [v]
                   {:stride (:stride v) :step (name (:step v))
                    :attrs (mapv (fn [[loc offset format]] [loc offset (name format)]) (:attrs v))})
                 (:dao.nao.wgpu/vertex c))
   :bindings (mapv (fn [[slot kind stages opts]]
                     [(vec slot) (name kind) (mapv name (sort-by str stages)) (wire-fields opts)])
                   (:dao.nao.wgpu/bindings c))})


(defn- wire-resource
  [c]
  (let [kind (:dao.nao.wgpu/kind c)
        base {:id (wire-ref (:dao.nao.wgpu/id c)) :kind (name kind)
              :usage (mapv name (sort-by str (:dao.nao.wgpu/usage c)))}]
    (case kind
      :texture (cond-> (assoc base :extent (:dao.nao.wgpu/extent c)
                              :format (name (:dao.nao.wgpu/format c))
                              :mips (:dao.nao.wgpu/mips c) :samples (:dao.nao.wgpu/samples c))
                 (:dao.nao.wgpu/layout c) (assoc :layout (into {} (map (fn [[k v]] [(name k) v]))
                                                               (:dao.nao.wgpu/layout c)))
                 (:dao.nao.wgpu/data c) (assoc :data (:dao.nao.wgpu/data c)))
      :buffer (assoc base :size (:dao.nao.wgpu/size c) :data (:dao.nao.wgpu/data c)))))


(defn tier4-wire
  "The JSON-ready WebGPU wire of one frame: everything `browser.mjs` encodes
   to the device, reduced from the linked commands to the device-layer
   vocabulary (program bindings and vertex layouts, resource puts with their
   Base64 bytes, render steps with their attachments and ops). Attachment
   targets name their resource id, the root `\"surface\"`; the root is the
   frame's `:surface` extent pre-filled with the sentinel before the steps
   run, since the root composite step loads rather than clears."
  [frame]
  (let [commands (:commands (tier4-plan frame))
        pass (peek commands)]
    {:label (name (:label frame))
     :surface {:extent root-extent :format "rgba8unorm-srgb" :sentinel sentinel}
     :programs (mapv wire-program (filter #(= :dao.nao.wgpu/program (:dao.nao.wgpu/op %)) commands))
     :resources (mapv wire-resource (filter #(= :dao.nao.wgpu/resource (:dao.nao.wgpu/op %)) commands))
     :steps (mapv wire-step (:dao.nao.wgpu/steps pass))
     :probes (:probes frame)}))


#?(:cljd
   (defn- dart->clj
     [x]
     (cond (dart/is? x List) (mapv dart->clj x)
           (dart/is? x Map) (into {} (map (fn [entry] [(key entry) (dart->clj (val entry))])) x)
           :else x)))


(defn parse-json
  "Parse JSON text into string-keyed Clojure data across CLJ, CLJS, and CLJD."
  [text]
  #?(:cljd (dart->clj (dart-convert/jsonDecode text))
     :clj (json/read-str text)
     :cljs (js->clj (js/JSON.parse text))))


(defn wire-json-data
  "Convert a wire structure to the exact string-keyed shape `parse-json` returns."
  [x]
  (cond
    (map? x) (into {} (map (fn [[k v]] [(if (keyword? k) (name k) k) (wire-json-data v)])) x)
    (vector? x) (mapv wire-json-data x)
    :else x))


(defn tier4-wire-json
  "The whole corpus as the JSON `browser.mjs` reads on stdin."
  []
  (let [corpus {:frames (mapv tier4-wire tier4-frames)}]
    #?(:cljd nil :clj (json/write-str corpus)
       :cljs (js/JSON.stringify (clj->js corpus)))))


(defn tier4-expected
  "The CPU compositor's answer for one frame: `{[x y] bytes}` per probe."
  [frame]
  (let [pixels (cpu-composite-root (tier4-lowered frame) (:hud frame))]
    (into {} (map (fn [p] [p (get pixels p)])) (:probes frame))))


(defn tier4-interior?
  "True when the CPU composite has no region boundary through a probe: every
   in-root pixel of its 3x3 neighbourhood within 24 bytes per channel of the
   probe itself (a sphere's shading gradient passes; an edge against the
   background, the sentinel or a HUD rect does not)."
  [frame [x y :as probe]]
  (let [res (tier4-lowered frame)
        pixels (cpu-composite-root res (:hud frame))
        [width height] (get-in res [:cpu :extent])
        center (get pixels probe)]
    (every? (fn [[dx dy]]
              (let [nx (+ x dx) ny (+ y dy)]
                (or (not (and (<= 0 nx (dec width)) (<= 0 ny (dec height))))
                    (let [other (get pixels [nx ny] sentinel)]
                      (every? true? (map (fn [a b] (<= (scene/mabs (- a b)) 24)) center other))))))
            (for [dx [-1 0 1] dy [-1 0 1]] [dx dy]))))
