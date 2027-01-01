(ns yang.postgraphics.wgpu.scene-world-test
  "Gate 4 (Slice 0D) Tier 1 and Tier 2 coverage for
   `yang.postgraphics.wgpu.scene-world` and the optional `:depth-compare` of
   the CPU rasterizer. Tier 1 asserts the emitted plan and commands; Tier 2
   drives the CPU reference rasterizer. Portable: every `deftest` is
   unconditional and host differences stay inside reader conditionals."
  (:require [clojure.test :refer [deftest is testing]]
            [dao.host.bytes :as bytes]
            [dao.jing :as jing]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.mock :as mock]
            [dao.postgraphics.gate4-fixture :as fixture]
            [yang.postgraphics.wgpu.composer :as composer]
            [yang.postgraphics.wgpu.scene :as scene]
            [yang.postgraphics.wgpu.scene-world :as sw]
            [yang.postgraphics.wgpu.shaders.mesh :as mesh]))


(def ^:private opts
  {:camera-id :camera :extent [32 32] :scope [9 0 :gate4 :unit]
   :textures fixture/textures :closure fixture/closure})


(defn- numbered
  "Authoring commands are valid only once the composer numbers them."
  [commands]
  (map-indexed (fn [i c] (assoc c :dao.nao.wgpu/epoch 4 :dao.nao.wgpu/request [(inc i) 0])) commands))


(defn- resources-of
  [lowered kind]
  (filter #(and (= :dao.nao.wgpu/resource (:dao.nao.wgpu/op %)) (= kind (:dao.nao.wgpu/kind %)))
          (:setup lowered)))


(defn- raster-vertices
  "Rasterizer vertices of the triangle `(x0,y0) (x1,y0) (mid,y1)` at constant
   depth z with identity attributes; its interior holds the viewport center."
  [[x0 y0 x1 y1] z]
  (let [v (fn [x y]
            {:x (double x) :y (double y) :z z :inv-w 1.0 :uv [0.0 0.0]
             :normal [0.0 0.0 1.0] :world-pos [0.0 0.0 0.0] :color [1.0 1.0 1.0 1.0]})]
    [(v x0 y0) (v x1 y0) (v (/ (+ x0 x1) 2.0) y1)]))


(def ^:private w 16)


(def ^:private h 16)


(defn- depth-sink
  "A 16x16 sink with a depth buffer cleared to `clear`, recording the last
   color written per pixel."
  [clear]
  (let [pixels (atom {})
        depth (atom (into {} (for [y (range h) x (range w)] [[x y] clear])))]
    {:pixels pixels
     :sink {:put-pixel! (fn [x y r g b a] (swap! pixels assoc [x y] [r g b a]))
            :depth-get (fn [x y] (get @depth [x y] clear))
            :depth-set! (fn [x y z] (swap! depth assoc [x y] z))
            :viewport-w w :viewport-h h :clips []
            :depth-test? true :depth-write? true
            :shade-fn (fn [_uv _n _wp color] color)}}))


(defn- render-triangle!
  [{:keys [sink] :as s} color z compare]
  (let [vs (raster-vertices [0 0 16 16] z)]
    (scene/rasterize-triangle! (nth vs 0) (nth vs 1) (nth vs 2)
                               (assoc sink :depth-compare compare
                                      :shade-fn (fn [_uv _n _wp _c] color)))
    s))


(defn- center
  [s]
  (get @(:pixels s) [8 8]))


;; ---------------------------------------------------------------------------
;; Tier 1: plan and command assertions
;; ---------------------------------------------------------------------------

(deftest scene-programs-reuse-frozen-mesh-shader
  (let [[program] (sw/scene-programs)
        wgsl (mesh/emit {:target :linear :image :linear})]
    (is (= 1 (count (sw/scene-programs))))
    (is (= sw/program-id (:dao.nao.wgpu/id program)))
    (is (= wgsl (:dao.nao.wgpu/wgsl program))
        "the WGSL is shaders/mesh/emit reused byte-identically")
    (is (= (jing/blake3 wgsl) (:dao.nao.wgpu/digest program)))
    (is (= sw/vertex-layout (first (:dao.nao.wgpu/vertex program))))
    (is (= 48 (:stride (first (:dao.nao.wgpu/vertex program)))))
    (is (= [[[0 0] :uniform #{:vertex} {:min-size 192}]
            [[1 0] :texture #{:fragment} {:sample :float :dim :2d}]
            [[1 1] :sampler #{:fragment} {:kind :filtering}]
            [[2 0] :read-only-storage #{:fragment} {:min-size 96}]]
           (:dao.nao.wgpu/bindings program)))
    (is (every? command/valid? (numbered (sw/scene-programs))))
    (is (not (command/valid? program)) "authored setup carries no epoch or request")))


(deftest lower-scene-world-emits-isolated-offscreen-step
  (let [lowered (sw/lower-scene-world fixture/scene-world :root opts)
        setup (:setup lowered)
        textures (resources-of lowered :texture)
        buffers (resources-of lowered :buffer)
        programs (filter #(= :dao.nao.wgpu/program (:dao.nao.wgpu/op %)) setup)
        step (:step lowered)
        color-target (get-in step [:colors 0 :target :resource])
        depth-target (get-in step [:depth-stencil :target :resource])]
    (is (= :ok (:status lowered)) (pr-str (:diagnostics lowered)))
    (is (= [] (:diagnostics lowered)))
    (is (every? command/valid? (numbered setup)))
    (testing "attachments are isolated offscreen textures at the portal extent, not the root"
      (is (= [32 32 1] (:dao.nao.wgpu/extent (first (filter #(= color-target (:dao.nao.wgpu/id %)) textures)))))
      (is (= #{:render-attachment :sampled} (:dao.nao.wgpu/usage (first (filter #(= color-target (:dao.nao.wgpu/id %)) textures)))))
      (is (= sw/color-format (:dao.nao.wgpu/format (first (filter #(= color-target (:dao.nao.wgpu/id %)) textures)))))
      (is (= sw/depth-format (:dao.nao.wgpu/format (first (filter #(= depth-target (:dao.nao.wgpu/id %)) textures)))))
      (is (= #{:render-attachment} (:dao.nao.wgpu/usage (first (filter #(= depth-target (:dao.nao.wgpu/id %)) textures)))))
      (is (not= color-target depth-target)))
    (testing "three base-color uploads, each address once, as sRGB-decoded views"
      (is (= 3 (count (filter #(some #{:texture} (:dao.nao.wgpu/id %)) textures))))
      (is (every? #{:rgba8unorm-srgb} (map :dao.nao.wgpu/format (filter #(some #{:texture} (:dao.nao.wgpu/id %)) textures))))
      (is (= 5 (count textures)) "color, depth and three base colors; no white texture since every draw is textured"))
    (testing "one indexed textured draw per mesh, with its matrices and lighting"
      (is (= 3 (count (get step :ops))))
      (is (= 12 (count buffers)) "vertices, indices, matrices and lighting per draw")
      (is (= 1 (count programs)))
      (doseq [op (:ops step)]
        (is (= sw/program-id (:program op)))
        (is (= {:vertex "vs_main" :fragment "fs_main"} (:entry op)))
        (is (= :triangle-list (get-in op [:state :topology])))
        (is (= :none (get-in op [:state :cull])))
        (is (= [{:format sw/color-format}] (get-in op [:state :targets])))
        (is (= {:format sw/depth-format :compare :less-equal :write? true}
               (select-keys (get-in op [:state :depth-stencil]) [:format :compare :write?])))
        (is (= true (get-in op [:draw :indexed?])))
        (is (= 1 (get-in op [:draw :instances])))
        (is (pos? (get-in op [:draw :count])))
        (is (= [0.0 0.0 32.0 32.0 0.0 1.0] (:viewport op)))
        (is (contains? (get-in op [:bind [1 0]]) :resource) "base color at group 1 binding 0")
        (is (contains? (get-in op [:bind [2 0]]) :resource) "lighting storage at group 2")))
    (testing "the step clears only its own attachments, in linear space for the sRGB target"
      (is (= :clear (get-in step [:colors 0 :load])))
      (is (= (scene/srgb->linear fixture/background) (get-in step [:colors 0 :clear])))
      (is (= :store (get-in step [:colors 0 :store])))
      (is (= {:depth-load :clear :depth-clear 1.0 :depth-store :store}
             (select-keys (:depth-stencil step) [:depth-load :depth-clear :depth-store])))
      (is (= [2 0] (get-in step [:colors 0 :target :dao.nao.wgpu/next-revision]))
          "the render step is the attachment's first write: [1 0] -> [2 0]")
      (is (= [2 0] (get-in step [:depth-stencil :target :dao.nao.wgpu/next-revision]))))
    (testing "lowered state agrees with the fixture"
      (let [s (:scene lowered)]
        (is (= [32 32] (:extent s)))
        (is (= :less-equal (:depth-compare s)))
        (is (= 1.0 (:depth-clear s)))
        (is (= 3 (count (:draws s))))
        (is (= [1.55] (mapv :illuminance (:lights s))))
        (is (= fixture/ambient (:ambient s)))
        (is (= fixture/background (:background s)))
        (is (every? #(> % 0.99) [(scene/dot3 (:direction (first (:lights s))) (scene/vec3-normalize [-0.4 0.7 0.9]))])
            "the directional light points from surface to light, recovered from its pose")
        (is (scene/approx-zero? (- (nth (:camera-pos s) 2) 11.0)))
        (is (= (count (:resources lowered)) (count (filter #(= :dao.nao.wgpu/resource (:dao.nao.wgpu/op %)) setup))))))))


(deftest depth-compare-is-parameterized
  (doseq [[compare clear] [[:less-equal 1.0] [:less 1.0] [:greater 0.0] [:always 1.0]]]
    (let [lowered (sw/lower-scene-world fixture/scene-world :root (assoc opts :depth-compare compare :depth-clear clear))
          step (:step lowered)]
      (is (= :ok (:status lowered)))
      (is (every? #(= compare (get-in % [:state :depth-stencil :compare])) (:ops step)))
      (is (= clear (get-in step [:depth-stencil :depth-clear])))
      (is (= compare (:depth-compare (:scene lowered))))
      (is (= clear (:depth-clear (:scene lowered))))))
  (let [res (sw/lower-scene-world fixture/scene-world :root (assoc opts :depth-compare :less-equal))]
    (is (= :less-equal (get-in res [:step :ops 0 :state :depth-stencil :compare]))
        "the default is the Earth/Moon convention, not the legacy :less")))


(deftest untextured-draws-sample-an-explicit-white-texel
  (let [scene {:dao.postgraphics/world :t/scene
               :nodes {:root {:id :root :op/kind :scene/group :children [[:t/scene :cam] [:t/scene :a]]}
                       :cam {:id :cam :op/kind :scene/camera :projection :perspective :vertical-fov-deg 90.0
                             :near 0.1 :far 100.0}
                       :a {:id :a :op/kind :scene/geometry :topology :triangles
                           :vertices [[0 0 0] [1 0 0] [0 1 0]] :normals [[0 0 1] [0 0 1] [0 0 1]]
                           :indices [[0 1 2]] :color [1 0 0 1]}}
               :roots [:root]}
        res (sw/lower-scene-world scene :root {:extent [4 4] :scope [1 0 :u]})
        textures (resources-of res :texture)
        white (first (filter #(= (into [1 0 :u :white] []) (:dao.nao.wgpu/id %)) textures))]
    (is (= :ok (:status res)) (pr-str (:diagnostics res)))
    (is (= 3 (count textures)) "color, depth and the explicit white texel")
    (is (= [255 255 255 255] (vec (bytes/to-vector (:dao.nao.wgpu/data white)))))
    (is (= (into [1 0 :u :white] []) (get-in res [:step :ops 0 :bind [1 0] :resource]))))
  (let [res (sw/lower-scene-world fixture/scene-world :root opts)]
    (is (not-any? #(= (into (:scope opts) [:white]) (:dao.nao.wgpu/id %)) (:setup res))
        "no white texel unless some draw is untextured")))


;; ---------------------------------------------------------------------------
;; Tier 1: lowering-time refusals (Rule A7 and the scene tree), zero commands
;; ---------------------------------------------------------------------------

(defn- refused?
  [res reason]
  (and (= :refused (:status res)) (= reason (:reason res)) (seq (:diagnostics res))
       (nil? (:setup res)) (nil? (:step res)) (nil? (:resources res))))


(deftest scene-world-refuses-fail-closed
  (testing "Rule A7: unresolved texture reference"
    (let [res (sw/lower-scene-world fixture/scene-world :root (assoc opts :textures {}))]
      (is (refused? res :unresolved-texture-ref))
      (is (= :lowering (get-in res [:diagnostics 0 :stage])))))
  (testing "Rule A7: unsupported depth compare"
    (is (refused? (sw/lower-scene-world fixture/scene-world :root (assoc opts :depth-compare :nearer)) :unsupported-depth-compare))
    (is (refused? (sw/lower-scene-world fixture/scene-world :root (assoc opts :depth-compare "less")) :unsupported-depth-compare)))
  (testing "Rule A7: unsupported material model"
    (let [pbr (assoc-in fixture/scene-world [:nodes :earth :material] {:model :material/pbr :base-color :gate4/earth :metallic 0.5})]
      (is (refused? (sw/lower-scene-world pbr :root opts) :unsupported-material-model)))
    (let [pbr-keys (assoc-in fixture/scene-world [:nodes :moon :material :roughness] 0.4)]
      (is (refused? (sw/lower-scene-world pbr-keys :root opts) :unsupported-material-model)
          "a nil model carrying PBR keys is refused too: no silent approximation")))
  (testing "nested portals and 2D UI inside a scene group (Rules A1/A6 at the scene boundary)"
    (let [nested (assoc-in fixture/scene-world [:nodes :root :children] [[:gate4/scene :portal]])]
      (is (refused? (sw/lower-scene-world (assoc-in nested [:nodes :portal]
                                                    {:id :portal :op/kind :view/portal :root :x/y :camera :c :extent [1 1]})
                                          :root opts)
                    :nested-portal-unsupported)))
    (let [ui (assoc-in fixture/scene-world [:nodes :root :children] [[:gate4/scene :hud]])]
      (is (refused? (sw/lower-scene-world (assoc-in ui [:nodes :hud]
                                                    {:id :hud :op/kind :vector/shape :shape [:rect [0 0 1 1]]})
                                          :root opts)
                    :unsupported-ui-node))))
  (testing "scene nodes Slice 0D cannot honor exactly"
    (doseq [[node reason] [[{:id :p :op/kind :scene/panel :content :x :pose {:position [0 0 0] :orientation [0 0 0 1]}} :unsupported-scene-node]
                           [{:id :b :op/kind :scene/instances :prototype :gate4/sphere :placements :x :count 2} :unsupported-scene-node]
                           [{:id :pt :op/kind :light/point :pose {:position [0 0 0] :orientation [0 0 0 1]} :lumens 100} :unsupported-scene-node]]]
      (let [w (-> fixture/scene-world
                  (update-in [:nodes :root :children] conj [:gate4/scene (:id node)])
                  (assoc-in [:nodes (:id node)] node))]
        (is (refused? (sw/lower-scene-world w :root opts) reason) (name (:op/kind node))))))
  (testing "bad extent, root and camera"
    ;; Portable mathematical-integer contract: fractional extents such as
    ;; [32.5 32] are refused identically across CLJ, CLJS, and CLJD (in CLJS
    ;; 32.0 is indistinguishable from 32 per JS number semantics).
    (is (refused? (sw/lower-scene-world fixture/scene-world :root (assoc opts :extent [0 32])) :invalid-portal-extent))
    (is (refused? (sw/lower-scene-world fixture/scene-world :root (assoc opts :extent [32.5 32])) :invalid-portal-extent))
    (is (refused? (sw/lower-scene-world fixture/scene-world :camera opts) :portal-root-kind))
    (is (refused? (sw/lower-scene-world fixture/scene-world :root (assoc opts :camera-id :nope)) :portal-camera-unresolved))
    (is (refused? (sw/lower-scene-world fixture/scene-world :root (assoc opts :camera-id :light)) :portal-camera-unresolved))
    (let [orphan-cam (assoc-in fixture/scene-world [:nodes :orphan-cam]
                               (assoc (get-in fixture/scene-world [:nodes :camera]) :id :orphan-cam))]
      (is (refused? (sw/lower-scene-world orphan-cam :root (assoc opts :camera-id :orphan-cam))
                    :portal-camera-unresolved)
          "an unreachable orphan camera in :nodes is refused")))
  (testing "Rule A7: shadowed unresolved prototype texture cannot escape validation"
    (let [shadowed-closure (assoc-in fixture/closure [:gate4/sphere :texture] :gate4/missing-proto-tex)
          res (sw/lower-scene-world fixture/scene-world :root (assoc opts :closure shadowed-closure))]
      (is (refused? res :unresolved-texture-ref)
          "prototype :texture is validated under A7 even when :material :base-color overrides it"))))


(deftest zero-light-scene-emits-96-byte-minimum-lighting-binding
  (let [scene {:dao.postgraphics/world :t/zero-light
               :nodes {:root {:id :root :op/kind :scene/group :children [[:t/zero-light :cam] [:t/zero-light :a]]}
                       :cam {:id :cam :op/kind :scene/camera :projection :perspective :vertical-fov-deg 90.0
                             :near 0.1 :far 100.0}
                       :a {:id :a :op/kind :scene/geometry :topology :triangles
                           :vertices [[0 0 -5] [1 0 -5] [0 1 -5]] :normals [[0 0 1] [0 0 1] [0 0 1]]
                           :indices [[0 1 2]] :color [1 0 0 1]}}
               :roots [:root]}
        res (sw/lower-scene-world scene :root {:extent [8 8] :scope [1 0 :zl]})
        lighting-buf (first (filter #(= :lighting (last (:dao.nao.wgpu/id %))) (resources-of res :buffer)))
        raw (vec (bytes/to-vector (:dao.nao.wgpu/data lighting-buf)))]
    (is (= :ok (:status res)) (pr-str (:diagnostics res)))
    (is (= 96 (:dao.nao.wgpu/size lighting-buf)) "48-byte header + 48-byte zeroed dummy Light")
    (is (= 96 (count raw)))
    ;; camera_count.w (bytes 12..15) is 0.0f and dummy light (bytes 48..95) is all zeros
    (is (= [0 0 0 0] (subvec raw 12 16)) "logical light count is 0.0")
    (is (every? zero? (subvec raw 48 96)) "dummy light record is zeroed")
    (let [m (mock/open 4)
          plan (composer/link (:boundary m) {:epoch 4 :setup (:setup res) :steps [(:step res)]})
          [m' traces] (reduce (fn [[m ts] c] (let [[m' t] (mock/execute m c)] [m' (conj ts t)]))
                              [m []] (:commands plan))
          facts (mapcat #(mapcat :facts %) traces)]
      (is (empty? (filter #(= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %)) facts))
          "mock boundary accepts the 96-byte lighting buffer against :min-size 96")
      (is (= 0 (:in-flight (mock/accounting m')))))))


(deftest light-direction-uses-w0-and-composes-ancestor-transforms
  (let [base-tri {:id :a :op/kind :scene/geometry :topology :triangles
                  :vertices [[0 0 -5] [1 0 -5] [0 1 -5]] :normals [[0 0 1] [0 0 1] [0 0 1]]
                  :indices [[0 1 2]] :color [1 1 1 1]}]
    (testing "directional light translation never contaminates direction (homogeneous w=0)"
      (let [scene {:dao.postgraphics/world :t/w0
                   :nodes {:root {:id :root :op/kind :scene/group
                                  :children [[:t/w0 :cam] [:t/w0 :light] [:t/w0 :a]]}
                           :cam {:id :cam :op/kind :scene/camera :projection :perspective
                                 :vertical-fov-deg 90.0 :near 0.1 :far 100.0}
                           :light {:id :light :op/kind :light/directional
                                   ;; Previously pose-point added [0 0 1] to [0 0 -1], yielding zero!
                                   :pose {:position [0.0 0.0 1.0] :orientation [0.0 0.0 0.0 1.0]}
                                   :illuminance 1.0 :color [1.0 1.0 1.0]}
                           :a base-tri}
                   :roots [:root]}
            res (sw/lower-scene-world scene :root {:extent [8 8] :scope [1 0 :w0]})
            dir (get-in res [:scene :lights 0 :direction])]
        (is (= :ok (:status res)) (pr-str (:diagnostics res)))
        (is (< (scene/mabs (- (nth dir 0) 0.0)) 1.0e-6))
        (is (< (scene/mabs (- (nth dir 1) 0.0)) 1.0e-6))
        (is (< (scene/mabs (- (nth dir 2) -1.0)) 1.0e-6) "local -Z stays [0 0 -1] despite position [0 0 1]")))
    (testing "directional light and camera inherit accumulated ancestor group transforms"
      (let [scene {:dao.postgraphics/world :t/xf
                   :nodes {:root {:id :root :op/kind :scene/group
                                  :children [[:t/xf :cam-grp] [:t/xf :light-grp] [:t/xf :a]]}
                           :cam-grp {:id :cam-grp :op/kind :scene/group
                                     :transform [:translate 10.0 2.0 5.0]
                                     :children [[:t/xf :cam]]}
                           :cam {:id :cam :op/kind :scene/camera :projection :perspective
                                 :vertical-fov-deg 90.0 :near 0.1 :far 100.0
                                 :pose {:position [1.0 0.0 2.0] :orientation [0.0 0.0 0.0 1.0]}}
                           :light-grp {:id :light-grp :op/kind :scene/group
                                       :transform [:compose [:translate 50.0 0.0 0.0]
                                                   [:rotate-y (/ scene/PI 2.0)]]
                                       :children [[:t/xf :light]]}
                           :light {:id :light :op/kind :light/directional
                                   :pose {:position [0.0 0.0 1.0] :orientation [0.0 0.0 0.0 1.0]}
                                   :illuminance 1.0 :color [1.0 1.0 1.0]}
                           :a base-tri}
                   :roots [:root]}
            res (sw/lower-scene-world scene :root {:extent [8 8] :scope [1 0 :xf]})
            dir (get-in res [:scene :lights 0 :direction])
            cam-pos (get-in res [:scene :camera-pos])]
        (is (= :ok (:status res)) (pr-str (:diagnostics res)))
        ;; rotate-y(+pi/2) maps [0 0 -1] -> [-1 0 0]; translation [50 0 0] does not affect direction
        (is (< (scene/mabs (- (nth dir 0) -1.0)) 1.0e-5) (str "got dir " dir))
        (is (< (scene/mabs (nth dir 1)) 1.0e-5))
        (is (< (scene/mabs (nth dir 2)) 1.0e-5))
        ;; camera world position = [10 2 5] + [1 0 2] = [11 2 7]
        (is (< (scene/mabs (- (nth cam-pos 0) 11.0)) 1.0e-5) (str "got cam-pos " cam-pos))
        (is (< (scene/mabs (- (nth cam-pos 1) 2.0)) 1.0e-5))
        (is (< (scene/mabs (- (nth cam-pos 2) 7.0)) 1.0e-5))))))


(deftest fail-closed-geometry-indices-colors-and-sidedness
  (let [mk-scene (fn [geom]
                   {:dao.postgraphics/world :t/geom
                    :nodes {:root {:id :root :op/kind :scene/group :children [[:t/geom :cam] [:t/geom :g]]}
                            :cam {:id :cam :op/kind :scene/camera :projection :perspective
                                  :vertical-fov-deg 90.0 :near 0.1 :far 100.0}
                            :g (assoc geom :id :g :op/kind :scene/geometry :topology :triangles)}
                    :roots [:root]})
        base {:vertices [[-1.0 -1.0 -5.0] [1.0 -1.0 -5.0] [0.0 1.0 -5.0]]
              :normals [[0.0 0.0 1.0] [0.0 0.0 1.0] [0.0 0.0 1.0]]
              :color [1.0 0.0 0.0 1.0]}]
    (testing "absent :indices with multiple-of-3 vertices generates sequential triangles"
      (let [res (sw/lower-scene-world (mk-scene base) :root {:extent [8 8] :scope [1 0 :seq]})]
        (is (= :ok (:status res)) (pr-str (:diagnostics res)))
        (is (= 3 (get-in res [:step :ops 0 :draw :count])))
        (is (= [[0 1 2]] (get-in res [:scene :draws 0 :triangles])))
        (is (= 1 (count (:triangles (sw/scene-world-cpu-draws res)))))))
    (testing "absent :indices with non-multiple-of-3 vertices refuses fail-closed"
      (let [bad (-> base
                    (update :vertices conj [0.5 0.5 -5.0])
                    (update :normals conj [0.0 0.0 1.0]))]
        (is (refused? (sw/lower-scene-world (mk-scene bad) :root {:extent [8 8] :scope [1 0 :n3]})
                      :unsupported-scene-node))))
    (testing "explicit empty :indices refuses fail-closed instead of emitting a 0-count draw"
      (is (refused? (sw/lower-scene-world (mk-scene (assoc base :indices []))
                                          :root {:extent [8 8] :scope [1 0 :empty]})
                    :unsupported-scene-node)))
    (testing "per-vertex :colors refuses fail-closed instead of silently ignoring colors"
      (is (refused? (sw/lower-scene-world (mk-scene (assoc base :indices [[0 1 2]]
                                                           :colors [[1 0 0 1] [0 1 0 1] [0 0 1 1]]))
                                          :root {:extent [8 8] :scope [1 0 :vcol]})
                    :unsupported-scene-node)))
    (testing "explicit :double-sided? false refuses fail-closed instead of emitting :cull :none"
      (is (refused? (sw/lower-scene-world (mk-scene (assoc base :indices [[0 1 2]] :double-sided? false))
                                          :root {:extent [8 8] :scope [1 0 :ds]})
                    :unsupported-scene-node))
      (let [mat-ds (assoc-in fixture/scene-world [:nodes :earth :material :double-sided?] false)]
        (is (refused? (sw/lower-scene-world mat-ds :root opts) :unsupported-material-model))))))


(deftest cpu-oracle-matches-hardware-srgb-filtering-and-post-interp-normals
  (testing "contrasting black/white sRGB texture decodes each texel BEFORE bilinear filtering"
    (let [w (fixture/contrast-nonuniform-ui-world)
          lowered (sw/lower-scene-world w :scene-3d
                                        {:camera-id :camera :extent [32 32] :scope [1 0 :srgb]
                                         :textures fixture/contrast-textures})
          cpu (sw/scene-world-cpu-draws lowered)
          tex-draw (first (:draws cpu))
          ;; Midpoint UV 0.5 between black (0) and white (255) in sRGB:
          ;; hardware linear midpoint is 0.5 -> sRGB ~0.735357 (~188/255), NOT 0.214 (~128/255).
          shaded ((:shade-fn tex-draw) [0.5 0.5] [1.0 0.0 0.0] [0.0 0.0 -5.0] [1.0 1.0 1.0 1.0])
          expected-srgb (first (scene/linear->srgb [0.5 0.5 0.5 1.0]))]
      (is (= :ok (:status lowered)) (pr-str (:diagnostics lowered)))
      (is (< (scene/mabs (- (nth shaded 0) expected-srgb)) 1.0e-5)
          (str "expected hardware sRGB midpoint " expected-srgb " got " (nth shaded 0)))
      (is (> (nth shaded 0) 0.7) "must NOT match pre-filter encoded interpolation (~0.5)")))
  (testing "nonuniform-scale mesh keeps transformed normals unnormalized until fragment shading"
    (let [w (fixture/contrast-nonuniform-ui-world)
          lowered (sw/lower-scene-world w :scene-3d
                                        {:camera-id :camera :extent [32 32] :scope [1 0 :nu]
                                         :textures fixture/contrast-textures})
          cpu (sw/scene-world-cpu-draws lowered)
          ;; Draw 1 is :scale-quad with [:scale 4 1 1] and vertex normals [1 0 0] and [0 1 0].
          scale-tris (filter #(= 1 (:draw %)) (:triangles cpu))
          normals (mapcat (fn [{:keys [v0 v1 v2]}] [(:normal v0) (:normal v1) (:normal v2)]) scale-tris)]
      (is (= :ok (:status lowered)))
      (is (seq scale-tris))
      (is (some (fn [[nx ny nz]]
                  (and (< (scene/mabs (- nx 0.25)) 1.0e-5)
                       (< (scene/mabs ny) 1.0e-5)
                       (< (scene/mabs nz) 1.0e-5)))
                normals)
          "inverse-transpose normal [0.25 0 0] must stay unnormalized before interpolation"))))


;; ---------------------------------------------------------------------------
;; Tier 2: CPU reference rasterizer
;; ---------------------------------------------------------------------------

(deftest rasterizer-depth-compare-coplanar
  (doseq [[compare expected] [[:less-equal [0.0 1.0 0.0 1.0]] [:less [1.0 0.0 0.0 1.0]]]]
    (let [s (depth-sink 1.0)
          _ (render-triangle! s [1.0 0.0 0.0 1.0] 0.5 :less)
          _ (render-triangle! s [0.0 1.0 0.0 1.0] 0.5 compare)]
      (is (= expected (center s)) (name compare))))
  (testing "the default is :less, the frozen convention"
    (let [s (depth-sink 1.0)]
      (render-triangle! s [1.0 0.0 0.0 1.0] 0.5 :less)
      (render-triangle! s [0.0 1.0 0.0 1.0] 0.5 nil)
      (is (= [1.0 0.0 0.0 1.0] (center s)))))
  (testing "every command/enums compare"
    (doseq [[compare clear z expected] [[:never 1.0 0.5 false] [:equal 1.0 1.0 true] [:not-equal 1.0 0.5 true]
                                        [:greater 0.0 0.5 true] [:greater-equal 0.0 0.0 true] [:always 0.0 0.9 true]]]
      (let [s (depth-sink clear)]
        (render-triangle! s [0.0 1.0 0.0 1.0] z compare)
        (is (= expected (= [0.0 1.0 0.0 1.0] (center s))) (name compare)))))
  (testing "an unknown compare rejects instead of falling back"
    (is (thrown-with-msg?
          #?(:cljd Object :cljs :default :default Exception) #"unsupported-depth-compare"
          (scene/rasterize-triangle! (nth (raster-vertices [0 0 16 16] 0.5) 0)
                                     (nth (raster-vertices [0 0 16 16] 0.5) 1)
                                     (nth (raster-vertices [0 0 16 16] 0.5) 2)
                                     (assoc (:sink (depth-sink 1.0)) :depth-compare :nearer))))))


(deftest line-rasterizer-honors-depth-compare
  (let [{:keys [sink] :as s} (depth-sink 1.0)
        vertex (fn [x] {:x (double x) :y 8.0 :z 0.5 :inv-w 1.0})
        draw! (fn [color compare]
                (scene/rasterize-line! (vertex 0) (vertex 15)
                                       (assoc sink :depth-compare compare
                                              :color-fn (fn [_] color))))]
    (draw! [1.0 0.0 0.0 1.0] :less)
    (is (= [1.0 0.0 0.0 1.0] (center s)))
    (draw! [0.0 1.0 0.0 1.0] :less)
    (is (= [1.0 0.0 0.0 1.0] (center s)) "equal depth loses under :less")
    (draw! [0.0 1.0 0.0 1.0] :less-equal)
    (is (= [0.0 1.0 0.0 1.0] (center s)) "equal depth wins under :less-equal")))


(deftest render-3d-threads-depth-compare
  (doseq [[compare expected] [[:less-equal [0.0 1.0 0.0 1.0]] [:less [1.0 0.0 0.0 1.0]]]]
    (let [{:keys [sink] :as s} (depth-sink 1.0)
          op {:vertices [[-1.0 -1.0 0.0] [1.0 -1.0 0.0] [0.0 1.0 0.0]] :indices [[0 1 2]]}
          draw (fn [fill]
                 {:pipeline :mesh-3d :op (assoc op :fill fill)
                  :mvp (scene/identity-mat4) :model-m (scene/identity-mat4)
                  :lighting-enabled false :depth-test true :depth-write true :clips []
                  :depth-compare compare})]
      (scene/render-3d! {:draws [(draw [1.0 0.0 0.0 1.0]) (draw [0.0 1.0 0.0 1.0])]} sink)
      (is (= expected (center s)) (name compare)))))


;; ---------------------------------------------------------------------------
;; Tier 2: CPU descriptors from the lowered state
;; ---------------------------------------------------------------------------

(defn- rasterize-scene!
  "Rasterize every descriptor triangle into a fresh offscreen buffer of the
   descriptor extent; answers `{[x y] [r g b a bytes]}`."
  [{:keys [extent depth-clear background triangles draws]}]
  (let [[w h] extent
        px (atom {})
        depth (atom {})
        bg (mapv (fn [c] (long (min 255 (max 0 (+ 0.5 (* 255.0 c)))))) background)
        sink {:put-pixel! (fn [x y r g b a]
                            (swap! px assoc [x y]
                                   (mapv (fn [c] (long (min 255 (max 0 (+ 0.5 (* 255.0 c)))))) [r g b a])))
              :depth-get (fn [x y] (get @depth [x y] depth-clear))
              :depth-set! (fn [x y z] (swap! depth assoc [x y] z))
              :viewport-w w :viewport-h h :clips []
              :depth-test? true :depth-write? true}
        _ (doseq [y (range h) x (range w)] (swap! px assoc [x y] bg))]
    (doseq [t triangles :let [d (nth draws (:draw t))]]
      (scene/rasterize-triangle! (:v0 t) (:v1 t) (:v2 t)
                                 (assoc sink :shade-fn (:shade-fn d) :depth-compare (:depth-compare d))))
    @px))


(deftest cpu-draws-mirror-the-lowered-state
  (let [lowered (sw/lower-scene-world fixture/scene-world :root opts)
        cpu (sw/scene-world-cpu-draws lowered)
        pixels (rasterize-scene! cpu)
        bg (mapv (fn [c] (long (+ 0.5 (* 255.0 c)))) fixture/background)]
    (is (= [32 32] (:extent cpu)))
    (is (= :less-equal (:depth-compare cpu)))
    (is (= 3 (count (:draws cpu))))
    (is (<= 432 (count (:triangles cpu))) "192 + 192 + 48 source triangles, possibly split by clipping")
    (is (every? #(contains? #{0 1 2} (:draw %)) (:triangles cpu)))
    (is (= 1024 (count pixels)))
    (testing "the interior shows the environment background between the meshes"
      (is (= bg (get pixels [0 0])))
      (is (= bg (get pixels [31 31]))))
    (testing "and lit, textured, tinted meshes over it"
      (is (pos? (count (remove #{bg} (vals pixels)))))
      (let [center (get pixels [16 16])]
        (is (not= bg center))
        (is (= 255 (nth center 3)) "opaque")
        (is (> (nth center 2) (nth center 0)) "the Earth's blue base-color factor tints the gray texel")))
    (testing "the depth compare reaches the rasterizer: an equal-depth scene under :less keeps the first draw"
      (let [flat (-> fixture/scene-world
                     (assoc-in [:nodes :moon :transform] [:compose [:scale 2.0 2.0 2.0] [:rotate-y 0.3]])
                     (assoc-in [:nodes :ring :transform] [:compose [:scale 0.01 0.01 0.01]]))
            la (sw/lower-scene-world flat :root (assoc opts :depth-compare :less))
            lb (sw/lower-scene-world flat :root (assoc opts :depth-compare :less-equal))
            a (sw/scene-world-cpu-draws la)
            b (sw/scene-world-cpu-draws lb)]
        (is (= :ok (:status la)) (pr-str (:diagnostics la)))
        (is (= :ok (:status lb)) (pr-str (:diagnostics lb)))
        (is (not= (get (rasterize-scene! a) [16 16]) (get (rasterize-scene! b) [16 16])))))))


(deftest shade-function-matches-the-analytic-blinn-phong
  (let [lowered (sw/lower-scene-world fixture/scene-world :root opts)
        {:keys [ambient lights camera-pos]} (:scene lowered)
        earth (first (:draws (sw/scene-world-cpu-draws lowered)))
        uv [0.3 0.6]
        normal (scene/vec3-normalize [0.2 -0.4 0.9])
        world-pos [0.2 -0.4 0.9]
        color (:factor earth)
        texel (scene/sample-texture-2d (select-keys (:texture earth) [:rgba :width :height]) 0.3 0.6)
        texel-linear (scene/srgb->linear (vec texel))
        diffuse (mapv * (take 3 texel-linear) (take 3 (scene/srgb->linear color)))
        expected-rgb (scene/blinn-phong
                       {:diffuse diffuse :specular (:specular earth) :shininess (:shininess earth)}
                       (concat (when ambient [{:kind :ambient :color ambient :intensity 1.0}])
                               (map (fn [{:keys [color illuminance direction]}]
                                      {:kind :directional :color color :direction direction :intensity illuminance})
                                    lights))
                       camera-pos normal world-pos)
        expected (mapv #(max 0.0 (min 1.0 %)) (scene/linear->srgb (conj expected-rgb 1.0)))
        actual ((:shade-fn earth) uv normal world-pos color)]
    (is (every? true? (map (fn [a b] (< (scene/mabs (- a b)) 1.0e-9)) actual expected)))
    (is (= (double (nth texel 3)) (nth actual 3)) "straight alpha")))


;; ---------------------------------------------------------------------------
;; Tier 3 (scene half): the scene fragment settles through the mock
;; ---------------------------------------------------------------------------

(deftest scene-fragment-settles-through-the-mock
  (let [lowered (sw/lower-scene-world fixture/scene-world :root opts)
        m (mock/open 4)
        plan (composer/link (:boundary m) {:epoch 4 :setup (:setup lowered) :steps [(:step lowered)]})
        commands (:commands plan)
        [m' traces] (reduce (fn [[m ts] c] (let [[m' t] (mock/execute m c)] [m' (conj ts t)]))
                            [m []] commands)
        facts (mapcat #(mapcat :facts %) traces)]
    (is (every? command/valid? commands))
    (is (= (inc (count (:setup lowered))) (count commands)))
    (is (empty? (filter #(#{:dao.nao.wgpu/refused :dao.nao.wgpu/execution-failed} (:dao.nao.wgpu/event %)) facts)))
    (is (= (count commands) (count (filter #(= :dao.nao.wgpu/dispatched (:dao.nao.wgpu/event %)) facts))))
    (is (= 0 (:in-flight (mock/accounting m'))))
    (is (= (count (:resources lowered)) (:resources (mock/accounting m'))))
    (let [pass (last commands)
          step (get-in pass [:dao.nao.wgpu/steps 0])]
      (is (= 1 (count (:dao.nao.wgpu/steps pass))))
      (is (= [1 0] (get-in step [:colors 0 :target :dao.nao.wgpu/expected-revision])))
      (is (= [2 0] (get-in step [:colors 0 :target :dao.nao.wgpu/next-revision]))
          "revision chaining [1 0] -> [2 0]"))))
