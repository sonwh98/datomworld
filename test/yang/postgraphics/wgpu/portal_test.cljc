(ns yang.postgraphics.wgpu.portal-test
  "Gate 4 (Slice 0D) coverage for `yang.postgraphics.wgpu.portal` under the
   architect's Option A ruling.

   Tier 1 asserts the emitted plan and commands per criterion (a)-(e),
   including the table-driven lowering-time refusal table A1-A7. Tier 2 drives
   the CPU reference rasterizer and a reference compositor (premultiplied-over
   through `profile/blend-pixel-premultiplied`) over the lowered descriptors.
   Tier 3 settles the multi-step plans through `dao.nao.wgpu.mock` and
   `composer/link`, and proves the submission-time refusals B1-B3 dispatch
   nothing. Portable: every `deftest` is unconditional."
  (:require [clojure.test :refer [deftest is testing]]
            [dao.host.bytes :as bytes]
            [dao.jing :as jing]
            [dao.nao.wgpu.command :as command]
            [dao.postgraphics.world :as world]
            [dao.nao.wgpu.mock :as mock]
            [dao.postgraphics.gate4-fixture :as fixture]
            [dao.stream.base64 :as base64]
            [yang.gui :as gui]
            [yang.postgraphics.wgpu.composer :as composer]
            [yang.postgraphics.wgpu.composer-flow :as cf]
            [yang.postgraphics.wgpu.draw2d :as draw2d]
            [yang.postgraphics.wgpu.portal :as portal]
            [yang.postgraphics.wgpu.scene :as scene]
            [yang.postgraphics.wgpu.scene-world :as sw]
            [yang.postgraphics.wgpu.shaders.draw2d :as shader]
            [yang.postgraphics.wgpu.text :as text]))


(def ^:private programs
  (into (portal/portal-programs) (sw/scene-programs)))


(defn- lower
  ([ui-world] (lower ui-world {}))
  ([ui-world opts]
   (portal/lower-portal-fragment ui-world (merge fixture/lower-opts {:programs programs} opts))))


(def ^:private two-world
  (fixture/ui-world fixture/two-portals fixture/hud-over-all))


(def ^:private portal-only-world
  (fixture/ui-world [{:id :portal :translate [4 4] :extent [32 32] :camera :camera}] []))


(def ^:private hud-default
  fixture/hud-default)


(def ^:private premultiplied-over
  {:color {:operation :add :src-factor :one :dst-factor :one-minus-src-alpha}
   :alpha {:operation :add :src-factor :one :dst-factor :one-minus-src-alpha}})


(defn- root-step
  [res]
  (peek (get-in res [:fragment :steps])))


(defn- op-programs
  [step]
  (mapv :program (:ops step)))


(defn- image-ops
  [step]
  (filter #(= portal/image-program-id (:program %)) (:ops step)))


(defn- puts-of
  [res kind]
  (filter #(and (= :dao.nao.wgpu/resource (:dao.nao.wgpu/op %)) (= kind (:dao.nao.wgpu/kind %)))
          (get-in res [:fragment :setup])))


;; ---------------------------------------------------------------------------
;; Tier 1: programs and validation
;; ---------------------------------------------------------------------------

(deftest portal-programs-match-the-draw2d-artifact
  (let [[solid glyph image] (portal/portal-programs)
        wgsl (shader/emit {:target :linear})]
    (is (= [:draw2d/solid :draw2d/glyph :draw2d/image] (mapv :dao.nao.wgpu/id (portal/portal-programs))))
    (is (every? #(= wgsl (:dao.nao.wgpu/wgsl %)) (portal/portal-programs))
        "one shaders/draw2d emission, the one lower-ui-fragment uses")
    (is (every? #(= (jing/blake3 wgsl) (:dao.nao.wgpu/digest %)) (portal/portal-programs)))
    (is (= (:dao.nao.wgpu/bindings glyph) (:dao.nao.wgpu/bindings image))
        "fs_image shares fs_glyph's group 0/1 bindings")
    (is (= [[[0 0] :uniform #{:vertex :fragment} {:min-size 192}]] (:dao.nao.wgpu/bindings solid)))
    (is (every? #(= 48 (:stride (first (:dao.nao.wgpu/vertex %)))) (portal/portal-programs)))
    (is (= (mapv #(dissoc % :dao.nao.wgpu/id) (draw2d/slice-programs))
           (mapv #(dissoc % :dao.nao.wgpu/id) [solid glyph]))
        "solid and glyph are exactly draw2d's own descriptors")))


(deftest validate-portals-resolves-rects-and-order
  (let [v (portal/validate-portals (fixture/ui-world) {:worlds fixture/worlds})]
    (is (= :ok (:status v)) (pr-str (:diagnostics v)))
    (is (= (mapv double fixture/root-extent) (:target-extent v)))
    (is (= 1.0 (:dpi-scale v)))
    (is (= [:portal :leaf :leaf] (mapv :kind (:order v))))
    (is (= [:portal :hud-over :hud-outside] (mapv :node-id (:order v))))
    (is (every? #(re-matches #"occ-\d+" %) (keys (get-in v [:occurrence-world :nodes])))
        "every node renamed to its occurrence id")
    (is (every? world/node-id? (keys (get-in v [:occurrence-world :nodes]))))
    (let [p (first (:portals v))]
      (is (= [4.0 4.0 32.0 32.0] (:dest-rect p)))
      (is (= [4.0 4.0 32.0 32.0] (:clip-rect p)))
      (is (= :camera (:camera p)))
      (is (= :root (:root-id p)))
      (is (= :gate4/scene (:root p)))
      (is (= fixture/scene-world (:scene-world p))))
    (testing "two overlapping portals keep their own rects in painter order"
      (let [v (portal/validate-portals two-world {:worlds fixture/worlds})]
        (is (= :ok (:status v)))
        (is (= [[4.0 4.0 32.0 32.0] [20.0 12.0 32.0 32.0]] (mapv :dest-rect (:portals v))))
        (is (= [:portal-a :portal-b] (mapv :id (:portals v))))
        (is (= [:portal :portal :leaf :leaf] (mapv :kind (:order v))))))
    (testing "the in-world portal carries children [root] and resolves in place"
      (let [v (portal/validate-portals (fixture/coplanar-ui-world) {})]
        (is (= :ok (:status v)) (pr-str (:diagnostics v)))
        (is (= [0.0 0.0 16.0 16.0] (:dest-rect (first (:portals v)))))))))


;; ---------------------------------------------------------------------------
;; Tier 1: plan shape per criterion
;; ---------------------------------------------------------------------------

(deftest criterion-a-plan-clears-only-the-offscreen-attachments
  (let [res (lower (fixture/ui-world))
        [offscreen root] (get-in res [:fragment :steps])
        color-id (get-in offscreen [:colors 0 :target :resource])
        depth-id (get-in offscreen [:depth-stencil :target :resource])
        by-id (into {} (map (juxt :dao.nao.wgpu/id identity) (puts-of res :texture)))]
    (is (= :ok (:status res)) (pr-str (:diagnostics res)))
    (is (= 2 (count (get-in res [:fragment :steps]))) "one offscreen step per portal plus the root composite")
    (testing "the portal step targets its own attachments at the portal extent, not the root"
      (is (= [32 32 1] (get-in by-id [color-id :dao.nao.wgpu/extent])))
      (is (= #{:render-attachment :sampled} (get-in by-id [color-id :dao.nao.wgpu/usage])))
      (is (= sw/color-format (get-in by-id [color-id :dao.nao.wgpu/format])))
      (is (= [32 32 1] (get-in by-id [depth-id :dao.nao.wgpu/extent])))
      (is (= #{:render-attachment} (get-in by-id [depth-id :dao.nao.wgpu/usage])))
      (is (= sw/depth-format (get-in by-id [depth-id :dao.nao.wgpu/format]))))
    (testing "it clears color and depth once, to the environment background and the far plane"
      (is (= :clear (get-in offscreen [:colors 0 :load])))
      (is (= (scene/srgb->linear fixture/background) (get-in offscreen [:colors 0 :clear])))
      (is (= {:depth-load :clear :depth-clear 1.0 :depth-store :store}
             (select-keys (:depth-stencil offscreen) [:depth-load :depth-clear :depth-store])))
      (is (= 3 (count (:ops offscreen))) "one draw per mesh"))
    (testing "the root composite loads the preceding contents unless asked to clear"
      (is (= {:target :surface :load :load :store :store} (get-in root [:colors 0])))
      (is (= {:target :surface :load :clear :store :store :clear [0.1 0.2 0.3 1.0]}
             (get-in (root-step (lower (fixture/ui-world) {:clear [0.1 0.2 0.3 1.0]})) [:colors 0])))
      (is (nil? (:depth-stencil root)) "the composite touches no depth"))
    (testing "the portal quad is scissored to the portal rect and samples the color its step wrote"
      (let [quad (first (image-ops root))]
        (is (= [4 4 32 32] (:scissor quad)))
        (is (= {:vertex "vs_main" :fragment "fs_image"} (:entry quad)))
        (is (= [2 0] (get-in quad [:bind [1 0] :revision])) "revision chaining [1 0] -> [2 0]")
        (is (= color-id (get-in quad [:bind [1 0] :resource])))
        (is (= 6 (get-in quad [:draw :count])))
        (is (= [0.0 0.0 64.0 48.0 0.0 1.0] (:viewport quad)))))
    (let [resource-puts (filter #(= :dao.nao.wgpu/resource (:dao.nao.wgpu/op %)) (get-in res [:fragment :setup]))]
      (is (= (count (:resources res)) (count resource-puts)) "every resource put is retired with the fragment")
      (is (= (set (:resources res)) (into #{} (map :dao.nao.wgpu/id) resource-puts)))
      (is (= 5 (count (puts-of res :texture))) "color, depth and the three base-color textures"))))


(deftest criterion-b-emits-parameterized-less-equal-depth
  (doseq [[compare clear] [[:less-equal 1.0] [:less 1.0]]]
    (let [res (lower (fixture/coplanar-ui-world) {:depth-compare compare :worlds {} :textures {} :closure {}})
          op (get-in res [:fragment :steps 0 :ops 0])]
      (is (= :ok (:status res)) (pr-str (:diagnostics res)))
      (is (= compare (get-in op [:state :depth-stencil :compare])))
      (is (= clear (get-in res [:fragment :steps 0 :depth-stencil :depth-clear])))))
  (let [res (lower (fixture/coplanar-ui-world) {:worlds {} :textures {} :closure {}})]
    (is (= :less-equal (get-in res [:fragment :steps 0 :ops 0 :state :depth-stencil :compare]))
        "default: the Earth/Moon convention, not the legacy hardcoded :less")
    (is (= 1.0 (get-in res [:fragment :steps 0 :depth-stencil :depth-clear])))))


(deftest criterion-c-root-composites-portal-then-hud-in-painter-order
  (testing "portal quad first, then the HUD siblings in World child order"
    (is (= [:draw2d/image :draw2d/solid :draw2d/solid] (op-programs (root-step (lower (fixture/ui-world)))))))
  (testing "every root op blends premultiplied-over"
    (is (every? #(= premultiplied-over (get-in % [:state :targets 0 :blend])) (:ops (root-step (lower (fixture/ui-world)))))))
  (testing "a HUD sibling before the portal is drawn before it"
    (let [w (update-in (fixture/ui-world) [:nodes :root :children]
                       (fn [c] (vec (reverse c))))]
      (is (= [:draw2d/solid :draw2d/solid :draw2d/image] (op-programs (root-step (lower w)))))))
  (testing "a second HUD group between two portals lands between the two quads"
    (let [w (-> two-world
                (update-in [:nodes :root :children] (fn [[a b _]] [a [:gate4/ui :hud] b [:gate4/ui :hud-b]]))
                (assoc-in [:nodes :hud-b] {:id :hud-b :op/kind :ui/group :children [[:gate4/ui :hud-bar]]})
                (assoc-in [:nodes :hud-bar] {:id :hud-bar :op/kind :vector/shape :shape [:rect [50 2 4 4]] :fill [1 0 0 1]}))]
      (is (= [:draw2d/image :draw2d/solid :draw2d/solid :draw2d/image :draw2d/solid]
             (op-programs (root-step (lower w)))))
      (is (= [:portal-a :hud-over :hud-outside :portal-b :hud-bar]
             (mapv :node-id (get-in (lower w) [:cpu :order]))))))
  (testing "the same HUD group occurring both before and after a portal is masked per occurrence"
    (let [w (update-in (fixture/ui-world) [:nodes :root :children]
                       (fn [[vp hud]] [hud vp [:gate4/ui :hud-late]]))
          w (assoc-in w [:nodes :hud-late]
                      {:id :hud-late :op/kind :ui/group :transform [:translate 0 24]
                       :children [[:gate4/ui :hud-over]]})
          res (lower w)
          occurrences (mapv :id (filter #(= "hud-over" (name (:node-id %))) (get-in res [:cpu :order])))]
      (is (= [:draw2d/solid :draw2d/solid :draw2d/image :draw2d/solid] (op-programs (root-step res))))
      (is (= [:hud-over :hud-outside :portal :hud-over] (mapv :node-id (get-in res [:cpu :order]))))
      (is (= 2 (count (set occurrences))) "the two hud-over occurrences are distinct painter entries")
      (is (every? #(re-matches #"occ-\d+" %) occurrences)))))


(deftest criterion-d-two-portals-get-isolated-steps-and-compose-in-order
  (let [res (lower two-world)
        [s0 s1 root] (get-in res [:fragment :steps])
        color-ids [(get-in s0 [:colors 0 :target :resource]) (get-in s1 [:colors 0 :target :resource])]
        depth-ids [(get-in s0 [:depth-stencil :target :resource]) (get-in s1 [:depth-stencil :target :resource])]]
    (is (= :ok (:status res)) (pr-str (:diagnostics res)))
    (is (= 3 (count (get-in res [:fragment :steps]))))
    (is (not= (first color-ids) (second color-ids)) "distinct offscreen color attachments")
    (is (not= (first depth-ids) (second depth-ids)) "distinct offscreen depth attachments")
    (is (not-any? (set color-ids) depth-ids))
    (testing "step 2 composites portal 1, portal 2, then the HUD"
      (is (= [:draw2d/image :draw2d/image :draw2d/solid :draw2d/solid] (op-programs root)))
      (is (= [[4 4 32 32] [20 12 32 32]] (mapv :scissor (image-ops root))))
      (is (= color-ids (mapv #(get-in % [:bind [1 0] :resource]) (image-ops root))))
      (is (= [[2 0] [2 0]] (mapv #(get-in % [:bind [1 0] :revision]) (image-ops root)))))
    (testing "the portals view through distinct cameras"
      (is (= [:camera :camera-b] (mapv :camera (:portals res)))))))


(deftest authored-commands-are-valid-once-numbered
  (let [res (lower two-world)
        setup (get-in res [:fragment :setup])]
    (is (every? command/valid? (map-indexed (fn [i c] (assoc c :dao.nao.wgpu/epoch 4 :dao.nao.wgpu/request [(inc i) 0])) setup)))
    (is (= (count programs) (count (filter #(= :dao.nao.wgpu/program (:dao.nao.wgpu/op %)) setup)))
        "each program put once")))


;; ---------------------------------------------------------------------------
;; Tier 1: lowering-time refusal table (Rules A1-A7), zero commands
;; ---------------------------------------------------------------------------

(defn- refused?
  [res reason]
  (and (= :refused (:status res)) (= reason (:reason res)) (seq (:diagnostics res))
       (nil? (:fragment res)) (nil? (:resources res)) (nil? (:cpu res))
       (= :lowering (get-in res [:diagnostics 0 :stage]))))


(defn- with-scene-child
  "The fixture options with `:gate4/scene` gaining `node` under its root."
  [opts node]
  (assoc-in opts [:worlds :gate4/scene]
            (-> fixture/scene-world
                (update-in [:nodes :root :children] conj [:gate4/scene (:id node)])
                (assoc-in [:nodes (:id node)] node))))


(def ^:private panel
  {:id :panel :op/kind :scene/panel :content :x
   :pose {:position [0.0 0.0 0.0] :orientation [0.0 0.0 0.0 1.0]}})


(def ^:private embedded-ui-panel
  {:id :embedded-panel :op/kind :scene/panel :content :gate4/ui
   :pose {:position [0.0 0.0 0.0] :orientation [0.0 0.0 0.0 1.0]}})


(def ^:private refusal-table
  "Each row: label, expected reason, a function from `[world opts]` to the
   world and options to lower."
  [["A1 nested :view/portal inside the resolved scene" :nested-portal-unsupported
    (fn [w o] [w (with-scene-child o {:id :inner :op/kind :view/portal :root :x :camera :c :extent [1 1]})])]
   ["A1 :scene/panel embedding reachable UI/portal inside the resolved scene" :nested-portal-unsupported
    (fn [w o] [w (with-scene-child o embedded-ui-panel)])]
   ["A2 portal under an isolated group" :portal-in-isolated-group-unsupported
    (fn [w o] [(assoc-in w [:nodes :portal-viewport :isolated?] true) o])]
   ["A2 portal under an opacity<1 group" :portal-in-isolated-group-unsupported
    (fn [w o] [(assoc-in w [:nodes :portal-viewport :opacity] 0.5) o])]
   ["A2 portal under a blended group" :portal-in-isolated-group-unsupported
    (fn [w o] [(assoc-in w [:nodes :portal-viewport :blend] :multiply) o])]
   ["A2 portal under a masked group" :portal-in-isolated-group-unsupported
    (fn [w o] [(assoc-in w [:nodes :portal-viewport :mask] {:shape [:rect [0 0 1 1]]}) o])]
   ["A2 portal under a blurred group" :portal-in-isolated-group-unsupported
    (fn [w o] [(assoc-in w [:nodes :portal-viewport :blur] {:sigma 1.0}) o])]
   ["A2 portal with opacity<1" :portal-in-isolated-group-unsupported
    (fn [w o] [(assoc-in w [:nodes :portal :opacity] 0.5) o])]
   ["A3 rotated ancestor" :unsupported-portal-transform
    (fn [w o] [(assoc-in w [:nodes :portal-viewport :transform] [:rotate-z 0.1]) o])]
   ["A3 scaled ancestor" :unsupported-portal-transform
    (fn [w o] [(assoc-in w [:nodes :portal-viewport :transform] [:scale 2.0 2.0]) o])]
   ["A3 non-identity matrix16 portal transform" :unsupported-portal-transform
    (fn [w o] [(assoc-in w [:nodes :portal :transform] [:matrix16 2 0 0 0 0 1 0 0 0 0 1 0 0 0 0 1]) o])]
   ["A4 negative extent" :invalid-portal-extent
    (fn [w o] [(assoc-in w [:nodes :portal :extent] [-1.0 10.0]) o])]
   ["A4 zero extent" :invalid-portal-extent
    (fn [w o] [(assoc-in w [:nodes :portal :extent] [0.0 10.0]) o])]
   ["A4 extent out of bounds without a confining clip" :portal-extent-out-of-bounds
    (fn [w o]
      [(-> w
           (assoc-in [:nodes :portal-viewport :transform] [:translate 50.0 40.0])
           (update-in [:nodes :portal-viewport] dissoc :clip)
           (update-in [:nodes :portal] dissoc :clip))
       o])]
   ["A4 rounded-rect clip on the portal" :unsupported-portal-clip
    (fn [w o] [(assoc-in w [:nodes :portal :clip] [:rounded-rect [0.0 0.0 32.0 32.0] 4.0]) o])]
   ["A4 clip that empties the portal" :invalid-portal-extent
    (fn [w o] [(assoc-in w [:nodes :portal-viewport :clip] [:rect [100.0 100.0 4.0 4.0]]) o])]
   ["A5 external root absent from :worlds" :portal-root-unresolved
    (fn [w o] [w (update o :worlds dissoc :gate4/scene)])]
   ["A5 external root that is not a scene group" :portal-root-kind
    (fn [w o] [w (assoc-in o [:worlds :gate4/scene :nodes :root :op/kind] :scene/camera)])]
   ["A5 camera that does not resolve" :portal-camera-unresolved
    (fn [w o] [(assoc-in w [:nodes :portal :camera] :nope) o])]
   ["A5 camera that is not a camera" :portal-camera-unresolved
    (fn [w o] [(assoc-in w [:nodes :portal :camera] :light) o])]
   ["A5 camera present in :nodes but unreachable from root" :portal-camera-unresolved
    (fn [w o]
      [(assoc-in w [:nodes :portal :camera] :orphan-cam)
       (assoc-in o [:worlds :gate4/scene :nodes :orphan-cam]
                 (assoc (get-in fixture/scene-world [:nodes :camera]) :id :orphan-cam))])]
   ["A5 in-world root that does not resolve" :portal-root-unresolved
    (fn [w o] [(assoc-in w [:nodes :portal :root] [:gate4/ui :missing-scene]) o])]
   ["A5 external portal carrying children" :unsupported-portal-children
    (fn [w o] [(assoc-in w [:nodes :portal :children] [[:gate4/scene :root]]) o])]
   ["A5 external portal carrying nil children" :unsupported-portal-children
    (fn [w o] [(assoc-in w [:nodes :portal :children] nil) o])]
   ["A5 external portal carrying empty children" :unsupported-portal-children
    (fn [w o] [(assoc-in w [:nodes :portal :children] []) o])]
   ["A5 in-world portal omitting :children" :unsupported-portal-children
    (fn [_ o]
      [(update-in (fixture/coplanar-ui-world) [:nodes :portal] dissoc :children)
       (dissoc o :worlds :textures :closure)])]
   ["A5 in-world portal with nil :children" :unsupported-portal-children
    (fn [_ o]
      [(assoc-in (fixture/coplanar-ui-world) [:nodes :portal :children] nil)
       (dissoc o :worlds :textures :closure)])]
   ["A5 in-world portal with empty :children" :unsupported-portal-children
    (fn [_ o]
      [(assoc-in (fixture/coplanar-ui-world) [:nodes :portal :children] [])
       (dissoc o :worlds :textures :closure)])]
   ["A5 in-world portal with extra child" :unsupported-portal-children
    (fn [_ o]
      [(assoc-in (fixture/coplanar-ui-world) [:nodes :portal :children]
                 [[:gate4/coplanar :scene-3d] [:gate4/coplanar :a]])
       (dissoc o :worlds :textures :closure)])]
   ["A5 in-world portal with children other than [root]" :unsupported-portal-children
    (fn [_ o]
      [(assoc-in (fixture/coplanar-ui-world) [:nodes :portal :children] [[:gate4/coplanar :a]])
       (dissoc o :worlds :textures :closure)])]
   ["A6 cache-layer portal" :unsupported-portal-interleaving
    (fn [w o] [(assoc-in w [:nodes :portal :cache-layer?] true) o])]
   ["A6 portal :mask" :unsupported-node-field
    (fn [w o] [(assoc-in w [:nodes :portal :mask] {:shape [:rect [0 0 1 1]]}) o])]
   ["A6 portal :backdrop" :unsupported-node-field
    (fn [w o] [(assoc-in w [:nodes :portal :backdrop] {:blur 1.0}) o])]
   ["A6 portal :shadow" :unsupported-node-field
    (fn [w o] [(assoc-in w [:nodes :portal :shadow] {:blur 1.0 :color [0 0 0 1]}) o])]
   ["A6 portal :portal" :unsupported-node-field
    (fn [w o] [(assoc-in w [:nodes :portal :portal] :x) o])]
   ["A6 :scene/geometry directly under :ui/group" :unsupported-portal-interleaving
    (fn [w o]
      [(-> w
           (update-in [:nodes :root :children] conj [:gate4/ui :leak])
           (assoc-in [:nodes :leak] {:id :leak :op/kind :scene/geometry :topology :triangles
                                     :vertices [[0 0 0] [1 0 0] [0 1 0]]}))
       o])]
   ["A6 2D UI inside the scene group" :unsupported-ui-node
    (fn [w o] [w (with-scene-child o {:id :leak :op/kind :vector/shape :shape [:rect [0 0 1 1]]})])]
   ["A6 ordinary :scene/panel inside the portal" :unsupported-scene-node
    (fn [w o] [w (with-scene-child o panel)])]
   ["A7 unresolved texture reference" :unresolved-texture-ref
    (fn [w o] [w (update o :textures dissoc :gate4/moon)])]
   ["A7 unsupported depth compare" :unsupported-depth-compare
    (fn [w o] [w (assoc o :depth-compare :nearer)])]
   ["A7 unsupported material model" :unsupported-material-model
    (fn [w o]
      [w (assoc-in o [:worlds :gate4/scene :nodes :earth :material]
                   {:model :material/pbr :base-color :gate4/earth})])]])


(deftest positive-fixture-worlds-have-empty-structural-diagnostics
  (doseq [[label w] [[:scene-world fixture/scene-world]
                     [:ui-world (fixture/ui-world)]
                     [:two-world two-world]
                     [:coplanar-ui-world (fixture/coplanar-ui-world)]
                     [:zero-light-ui-world (fixture/zero-light-ui-world)]
                     [:contrast-nonuniform-ui-world (fixture/contrast-nonuniform-ui-world)]]]
    (is (empty? (world/structural-diagnostics w))
        (str (name label) " structural diagnostics: " (pr-str (world/structural-diagnostics w))))))


(deftest a3-accepts-explicit-identity-transforms
  (let [identity-forms [[:matrix16 1 0 0 0 0 1 0 0 0 0 1 0 0 0 0 1]
                        [:matrix9 1 0 0 0 1 0 0 0 1]
                        [:affine 1 0 0 1 0 0]
                        [:scale 1.0 1.0]
                        [:rotate-z 0.0]
                        [:quaternion 0.0 0.0 0.0 1.0]
                        [:compose]]
        translate-forms [[:matrix16 1 0 0 0 0 1 0 0 0 0 1 0 4 4 0 1]
                         [:matrix9 1 0 4 0 1 4 0 0 1]
                         [:affine 1 0 0 1 4 4]
                         [:compose [:quaternion 0.0 0.0 0.0 1.0] [:translate 4.0 4.0]]]]
    (testing "identity forms accepted directly on :portal node"
      (doseq [xform identity-forms]
        (let [w (assoc-in (fixture/ui-world) [:nodes :portal :transform] xform)
              res (lower w)]
          (is (= :ok (:status res)) (str "portal " (pr-str xform) " -> " (pr-str (:diagnostics res)))))))
    (testing "N4: identity and pure-translation forms on ancestor :portal-viewport canonicalize to [:translate tx ty]"
      (doseq [[xform expected-tx expected-ty]
              (concat (map #(vector % 0.0 0.0) identity-forms)
                      (map #(vector % 4.0 4.0) translate-forms))]
        (let [w (assoc-in (fixture/ui-world) [:nodes :portal-viewport :transform] xform)
              v (portal/validate-portals w {:worlds fixture/worlds})
              res (lower w)
              occ-transforms (keep :transform (vals (get-in v [:occurrence-world :nodes])))]
          (is (= :ok (:status v)) (str "viewport validate " (pr-str xform) " -> " (pr-str (:diagnostics v))))
          (is (some #{[:translate expected-tx expected-ty]} occ-transforms)
              (str "viewport canonical transform expected [:translate " expected-tx " " expected-ty "], got " (pr-str occ-transforms)))
          (is (= :ok (:status res)) (str "viewport lower " (pr-str xform) " -> " (pr-str (:diagnostics res))))
          (is (= [expected-tx expected-ty 32.0 32.0] (get-in res [:portals 0 :dest-rect]))
              (str "viewport dest-rect for " (pr-str xform))))))
    (testing "N4: identity forms on shared ancestor :root lower HUD + portal cleanly"
      (doseq [xform identity-forms]
        (let [w (assoc-in (fixture/ui-world) [:nodes :root :transform] xform)
              v (portal/validate-portals w {:worlds fixture/worlds})
              res (lower w)
              root-occ (get-in v [:occurrence-world :nodes (first (get-in v [:occurrence-world :roots]))])]
          (is (= :ok (:status v)) (str "root validate " (pr-str xform) " -> " (pr-str (:diagnostics v))))
          (is (= [:translate 0.0 0.0] (:transform root-occ))
              (str "root canonical transform for " (pr-str xform) " -> " (pr-str (:transform root-occ))))
          (is (= :ok (:status res)) (str "root lower " (pr-str xform) " -> " (pr-str (:diagnostics res))))
          (is (= [:draw2d/image :draw2d/solid :draw2d/solid] (op-programs (root-step res)))))))))


(deftest a4-partial-clip-allocates-clipped-offscreen-extent
  (let [clipped-w (assoc-in (fixture/ui-world) [:nodes :portal-viewport :clip] [:rect [4.0 4.0 16.0 24.0]])
        res (lower clipped-w)
        [offscreen root] (get-in res [:fragment :steps])
        color-id (get-in offscreen [:colors 0 :target :resource])
        depth-id (get-in offscreen [:depth-stencil :target :resource])
        by-id (into {} (map (juxt :dao.nao.wgpu/id identity) (puts-of res :texture)))
        quad (first (image-ops root))]
    (is (= :ok (:status res)) (pr-str (:diagnostics res)))
    (is (= [4.0 4.0 32.0 32.0] (get-in res [:portals 0 :dest-rect])))
    (is (= [8.0 8.0 16.0 24.0] (get-in res [:portals 0 :clip-rect])))
    (is (= [16 24 1] (get-in by-id [color-id :dao.nao.wgpu/extent]))
        "offscreen color attachment allocated to clipped extent, not full dest")
    (is (= [16 24 1] (get-in by-id [depth-id :dao.nao.wgpu/extent]))
        "offscreen depth attachment allocated to clipped extent, not full dest")
    (is (= [8 8 16 24] (:scissor quad)))
    (testing "clipped sub-frustum matches the same region of the unclipped portal"
      (let [full-px (fixture/cpu-composite-root (lower (fixture/ui-world)) hud-default)
            clip-px (fixture/cpu-composite-root res hud-default)]
        (is (= fixture/sentinel (get clip-px [5 5])) "cropped margin leaves sentinel untouched")
        (doseq [p [[16 20] [20 20] [14 24]]]
          (is (every? (fn [i] (<= (scene/mabs (- (nth (get full-px p) i) (nth (get clip-px p) i))) 1))
                      (range 4))
              (str p " full=" (get full-px p) " clip=" (get clip-px p))))))))


(deftest lowering-refuses-unsupported-interleavings-pre-submission
  (doseq [[label reason mutate] refusal-table]
    (let [[w o] (mutate (fixture/ui-world) fixture/lower-opts)
          res (lower w o)]
      (is (refused? res reason) (str label " -> " (:reason res) " " (pr-str (:diagnostics res))))))
  (testing "A6 more than max-portals portals"
    (let [many (fixture/ui-world
                 (mapv (fn [i] {:id (keyword (str "p" i)) :translate [(* 4 i) 0] :extent [8 8] :camera :camera}) (range 9))
                 [])
          res (lower many)]
      (is (refused? res :portal-limit-exceeded))
      (is (= :ok (:status (lower many {:max-portals 9}))) "the cap is the caller's")))
  (testing "A2/A3/A4 apply to portal ancestor chains only, not sibling HUD groups"
    (let [styled-hud (-> (fixture/ui-world)
                         (assoc-in [:nodes :hud :opacity] 0.5)
                         (assoc-in [:nodes :hud :clip] [:rounded-rect [0.0 0.0 64.0 48.0] 4.0]))]
      (is (= :ok (:status (portal/validate-portals styled-hud {:worlds fixture/worlds})))))))


(deftest validate-portals-alone-refuses-the-topology-rules
  (doseq [[label reason mutate] refusal-table
          :when (re-find #"^A[1-6]" label)]
    (let [[w o] (mutate (fixture/ui-world) fixture/lower-opts)
          v (portal/validate-portals w (select-keys o [:worlds :max-portals :physical-placements :target-extent]))]
      (is (= reason (:reason v)) (str label " -> " (:reason v)))))
  (testing "the Rule A7 rows are the lowering's, not the validator's"
    (doseq [[label _ mutate] refusal-table
            :when (re-find #"^A7" label)]
      (let [[w o] (mutate (fixture/ui-world) fixture/lower-opts)]
        (is (= :ok (:status (portal/validate-portals w (select-keys o [:worlds])))) label)))))


;; ---------------------------------------------------------------------------
;; Tier 2: the CPU reference compositor oracle (dao.postgraphics.gate4-fixture)
;; ---------------------------------------------------------------------------

(deftest criterion-a-sentinel-outside-portal-untouched
  (let [res (lower (fixture/ui-world))
        pixels (fixture/cpu-composite-root res hud-default)
        portal-rect (get-in res [:portals 0 :clip-rect])
        hud-rects (mapv :rect hud-default)]
    (is (fixture/cpu-sentinel-outside? pixels (into [portal-rect] hud-rects))
        "every pixel outside the portal rect and the HUD is the exact sentinel")
    (is (= fixture/sentinel (get pixels [0 0])))
    (is (= fixture/sentinel (get pixels [63 47])))
    (is (= fixture/sentinel (get pixels [36 20])) "just right of the portal")
    (is (= fixture/sentinel (get pixels [20 3])) "just above the portal")
    (testing "the interior shows the environment background between the meshes"
      (is (= fixture/background-bytes (get pixels [5 5])))
      (is (= fixture/background-bytes (get pixels [34 34])))
      (is (= [4 5 10 255] fixture/background-bytes)))
    (testing "and lit textured meshes over it"
      (is (pos? (count (remove #{fixture/background-bytes fixture/sentinel} (vals pixels)))))
      (is (not= fixture/background-bytes (get pixels [20 20])) "the Earth covers the portal centre"))))


(deftest criterion-b-coplanar-equal-depth-matches-less-equal
  (doseq [[compare expected] [[:less-equal [0 255 0 255]] [:less [255 0 0 255]]]]
    (let [res (lower (fixture/coplanar-ui-world) {:depth-compare compare :worlds {} :textures {} :closure {}})
          pixels (fixture/cpu-composite-root res [])]
      (is (= :ok (:status res)) (pr-str (:diagnostics res)))
      (is (= 256 (count pixels)))
      (is (every? #{expected} (vals pixels)) (name compare)))))


(deftest criterion-c-hud-composites-over-portal-pixels
  (let [pixels (fixture/cpu-composite-root (lower (fixture/ui-world)) hud-default)
        portal-only (fixture/cpu-composite-root (lower portal-only-world) [])]
    (testing "an opaque HUD rect outside the portal replaces the sentinel outright"
      (is (= [255 255 255 255] (get pixels [44 12])))
      (is (= fixture/sentinel (get pixels [39 12])) "one pixel left of it"))
    (testing "the semi-transparent HUD blends over the portal's 3D pixels"
      (let [probe [20 16]
            hud (:fill (first hud-default))
            expected (fixture/cpu-over hud (get portal-only probe))]
        (is (= expected (get pixels probe)))
        (is (not= (fixture/cpu-over hud fixture/sentinel) (get pixels probe))
            "and differs from blending the same HUD over the sentinel")
        (is (not= fixture/background-bytes (get portal-only probe)) "the probe sits on a lit mesh pixel")
        (testing "analytically: alpha 0.5 is the linear mean of HUD and portal within one byte"
          (let [[hr hg hb] (mapv #(* 0.5 %) (take 3 hud))
                [pr pg pb] (mapv #(* 0.5 %) (take 3 (fixture/cpu-decode-bytes (get portal-only probe))))
                analytic (fixture/cpu-encode-bytes [(+ hr pr) (+ hg pg) (+ hb pb) 1.0])]
            (is (every? (fn [i] (<= (scene/mabs (- (nth analytic i) (nth (get pixels probe) i))) 1)) (range 4)))))))))


(deftest criterion-d-two-overlapping-portals-keep-independent-depth-and-order
  (let [one (fixture/cpu-composite-root (lower (fixture/ui-world)) hud-default)
        two (lower two-world)
        pixels (fixture/cpu-composite-root two fixture/hud-over-all)
        images (mapv fixture/cpu-render-portal (get-in two [:cpu :portals]))
        img-b (second images)
        hud-over (:fill (first fixture/hud-over-all))
        [dx dy] (:dest img-b)]
    (is (= [[4.0 4.0 32.0 32.0] [20.0 12.0 32.0 32.0]] (mapv :clip-rect (:portals two))))
    (testing "portal 2's clear and depth buffer leave portal 1's exclusive region untouched"
      (doseq [p [[8 8] [16 30] [12 24]]]
        (is (= (get one p) (get pixels p)) (pr-str p))))
    (testing "portal 2 wins in the overlap, with its own camera's pixels"
      (doseq [p [[28 27] [27 33] [33 34]]]
        (let [local [(- (first p) (long dx)) (- (second p) (long dy))]]
          (is (not= fixture/background-bytes ((:get img-b) (first local) (second local)))
              (str (pr-str p) " the probe sits on portal 2's Earth"))
          (is (= (fixture/cpu-encode-bytes (fixture/cpu-decode-bytes ((:get img-b) (first local) (second local)))) (get pixels p)) (pr-str p))
          (is (not= (get one p) (get pixels p)) (pr-str p)))))
    (testing "the HUD composites over the overlap, on top of portal 2's lit pixels"
      (let [probe [31 25]
            local [(- 31 (long dx)) (- 25 (long dy))]]
        (is (not= fixture/background-bytes ((:get img-b) (first local) (second local)))
            "the probe sits over a lit pixel of portal 2")
        (is (= (fixture/cpu-over hud-over ((:get img-b) (first local) (second local))) (get pixels probe)))
        (is (= [255 255 255 255] (get pixels [8 42])) "the opaque HUD outside both")))
    (testing "the sentinel survives outside every portal and HUD rect"
      (is (fixture/cpu-sentinel-outside? pixels (into (mapv :clip-rect (:portals two)) (mapv :rect fixture/hud-over-all))))
      (is (= fixture/sentinel (get pixels [60 46])))
      (is (= fixture/sentinel (get pixels [19 40]))))))


(deftest cpu-descriptors-expose-every-portal-and-the-painter-order
  (let [res (lower two-world)]
    (is (= (mapv double fixture/root-extent) (get-in res [:cpu :extent])))
    (is (= [:portal-a :portal-b :hud-over :hud-outside] (mapv :node-id (get-in res [:cpu :order]))))
    (is (= [0 1] (mapv :index (get-in res [:cpu :portals]))))
    (is (every? #(seq (:triangles %)) (mapv :scene (get-in res [:cpu :portals]))))))


;; ---------------------------------------------------------------------------
;; Tier 3: mock and composer/link settlement
;; ---------------------------------------------------------------------------

(def ^:private surface :main)


(def ^:private selection
  {:epoch 4 :surface surface :generation 7 :attempt-id [9 0]})


(defn- configured-mock
  "A mock device whose root surface is configured at `extent` (default 64x48)
   sRGB, generation 7."
  ([] (configured-mock fixture/root-extent))
  ([extent]
   (let [m (mock/open 4 {:surfaces {surface {:backings 2 :milestone :native-present-return}}})]
     (first (mock/execute m {:dao.nao.wgpu/op :dao.nao.wgpu/surface :dao.nao.wgpu/epoch 4
                             :dao.nao.wgpu/request [1 0] :dao.nao.wgpu/slot surface
                             :dao.nao.wgpu/generation 7 :dao.nao.wgpu/action :configure
                             :dao.nao.wgpu/extent extent
                             :dao.nao.wgpu/format :rgba8unorm-srgb :dao.nao.wgpu/alpha :opaque
                             :dao.nao.wgpu/transfer :srgb})))))


(defn- authored-plan
  "The plan shape `composer/link` closes: the selection, the authored setup
   and the steps."
  [setup steps]
  (assoc selection :setup setup :steps steps :selection selection))


(defn- settle
  "Link the authored plan against a configured mock's boundary, then execute
   every command through that mock. Answers the mock, the traces and the
   commands."
  [m setup steps]
  (let [plan (composer/link (:boundary m) (authored-plan setup steps))
        commands (:commands plan)
        [m' traces] (reduce (fn [[m ts] c] (let [[m' t] (mock/execute m c)] [m' (conj ts t)]))
                            [m []] commands)]
    {:mock m' :traces traces :commands commands :plan plan}))


(defn- facts-of
  [traces]
  (mapcat #(mapcat :facts %) traces))


(defn- refusals
  [traces]
  (vec (mapv (juxt :dao.nao.wgpu/event :dao.nao.wgpu/reason)
             (filter #(or (= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %))
                          (= :dao.nao.wgpu/execution-failed (:dao.nao.wgpu/event %)))
                     (facts-of traces)))))


(defn- dispatched?
  [fact]
  (= :dao.nao.wgpu/dispatched (:dao.nao.wgpu/event fact)))


(deftest multi-step-plan-settles-clean-with-revision-chaining
  (let [res (lower (fixture/ui-world))
        {:keys [mock traces commands]} (settle (configured-mock) (get-in res [:fragment :setup]) (get-in res [:fragment :steps]))
        pass (peek commands)
        step (get-in pass [:dao.nao.wgpu/steps 0])]
    (is (empty? (refusals traces)))
    (is (every? command/valid? commands))
    (is (= (+ (count programs) (count (:resources res)) 1) (count commands)) "programs, resources, one pass")
    (is (= 2 (count (:dao.nao.wgpu/steps pass))))
    (is (= (count commands) (count (filter dispatched? (facts-of traces)))))
    (is (= 0 (:in-flight (mock/accounting mock))))
    (is (= (count (:resources res)) (:resources (mock/accounting mock))))
    (is (= [1 0] (get-in step [:colors 0 :target :dao.nao.wgpu/expected-revision])))
    (is (= [2 0] (get-in step [:colors 0 :target :dao.nao.wgpu/next-revision]))
        "offscreen color revision chaining [1 0] -> [2 0]")
    (is (= [2 0] (get-in pass [:dao.nao.wgpu/steps 1 :ops 0 :bind [1 0] :revision]))
        "the root composite samples the chained revision")
    (is (= :clear (get-in step [:colors 0 :load])))
    (is (= :load (get-in pass [:dao.nao.wgpu/steps 1 :colors 0 :load])))))


(deftest two-portal-plan-settles-clean
  (let [res (lower two-world)
        {:keys [mock traces commands]} (settle (configured-mock) (get-in res [:fragment :setup]) (get-in res [:fragment :steps]))
        pass (peek commands)]
    (is (empty? (refusals traces)))
    (is (every? command/valid? commands))
    (is (= 3 (count (get-in pass [:dao.nao.wgpu/steps]))))
    (is (= 0 (:in-flight (mock/accounting mock))))
    (is (= (count (:resources res)) (:resources (mock/accounting mock))))
    (is (= (count commands) (count (filter dispatched? (facts-of traces)))))))


(defn- mock-host
  "Host seams over one configured mock device, recording every execute
   invocation and every emitted device fact for zero-dispatch verification."
  [m]
  (let [cell (atom m)
        calls (atom 0)
        facts (atom [])
        lease (cf/device-lease-cell)]
    {:state cell
     :calls calls
     :facts facts
     :options {:device (:boundary m) :lease lease
               :execute (fn [_ command]
                          (swap! calls inc)
                          (let [[m' trace] (mock/execute @cell command)]
                            (reset! cell m')
                            (swap! facts into (mapcat :facts trace))
                            [(:boundary m') trace]))
               :event (fn [_ event]
                        (let [[m' output] (mock/event @cell event)]
                          (reset! cell m') [(:boundary m') output]))
               :teardown (fn [device {:keys [scope]}]
                           (if (or (= :device (first scope)) (contains? (:surfaces device) (second scope)))
                             :ok :failed))}}))


(defn- submit-display
  "The composer-flow verdict for a display plan (authored or closed), with
   the host accounting afterwards."
  [m setup steps]
  (let [host (mock-host m)
        arbiter (cf/open-arbiter (assoc (:options host) :writer-id :arbiter/primary))
        result (cf/submit-display! arbiter {:writer-id :arbiter/primary :epoch 4 :attempt-id [9 0]
                                            :plan (authored-plan setup steps)})]
    [result (mock/accounting @(:state host))]))


(defn- assert-zero-dispatch-refusal!
  "Submit `bad-plan` (authored or closed) via `cf/submit-display!`, assert
   exact `:refused`/`:plan-refused`/expected `:cause`, nil `:plan`, 0 host
   execute invocations, 0 `:dao.nao.wgpu/dispatched` facts, unchanged
   accounting & `:last-request`, unfrozen arbiter, and then verify a clean
   valid plan succeeds on the SAME arbiter."
  [label m bad-plan expected-cause clean-plan]
  (let [host (mock-host m)
        arbiter (cf/open-arbiter (assoc (:options host) :writer-id :arbiter/primary))
        acct-before (mock/accounting @(:state host))
        last-req-before (:last-request (:boundary @(:state host)))
        result (cf/submit-display! arbiter {:writer-id :arbiter/primary :epoch 4
                                            :attempt-id (get-in bad-plan [:selection :attempt-id])
                                            :plan bad-plan})]
    (is (= :refused (:status result)) (str label " result=" (pr-str result)))
    (is (= :plan-refused (:reason result)) label)
    (is (= expected-cause (:cause result)) (str label " cause=" (:cause result)))
    (is (nil? (:plan result)) label)
    (is (= 0 @(:calls host)) (str label " must execute 0 host commands"))
    (is (= 0 (count (filter dispatched? @(:facts host)))) (str label " must emit 0 dispatched facts"))
    (is (= acct-before (mock/accounting @(:state host))) (str label " accounting unchanged"))
    (is (= last-req-before (:last-request (:boundary @(:state host)))) (str label " last-request unchanged"))
    (is (false? (:frozen? @arbiter)) (str label " arbiter stays unfrozen"))
    (let [next-result (cf/submit-display! arbiter {:writer-id :arbiter/primary :epoch 4
                                                   :attempt-id (get-in clean-plan [:selection :attempt-id])
                                                   :plan clean-plan})]
      (is (= :ok (:status next-result)) (str label " clean follow-up failed: " (pr-str next-result)))
      (is (= 0 (:in-flight (mock/accounting @(:state host)))) label))))


(deftest submission-time-refusals-dispatch-nothing
  (let [res (lower (fixture/ui-world))
        setup (get-in res [:fragment :setup])
        steps (get-in res [:fragment :steps])
        color-id (get-in steps [0 :colors 0 :target :resource])
        depth-id (get-in steps [0 :depth-stencil :target :resource])
        ;; N6: existing, non-overlapping texture resource (not a render target of step 0)
        earth-tex-id (get-in steps [0 :ops 0 :bind [1 0] :resource])
        clean-authored (authored-plan setup steps)
        ;; B1: missing offscreen portal texture backing
        missing (vec (remove #(= color-id (:dao.nao.wgpu/id %)) setup))
        ;; B2: write+sample hazard on TEXTURE slot [1 0] (not sampler slot [1 1])
        hazard-tex (assoc-in steps [0 :ops 0 :bind [1 0]] {:resource color-id})
        ;; B2 / N6: sampler-slot binding kind mismatch ([1 1] expects :sampler, given non-overlapping texture)
        hazard-sampler (assoc-in steps [0 :ops 0 :bind [1 1]] {:resource earth-tex-id})
        ;; B2: target aliasing (surface bound twice in root step, and offscreen color twice)
        alias-surface (update-in steps [1 :colors] conj {:target :surface :load :load :store :store})
        alias-texture (update-in steps [0 :colors] conj (get-in steps [0 :colors 0]))
        ;; B2: stale sampled revision ([1 0] instead of chained [2 0])
        stale (assoc-in steps [1 :ops 0 :bind [1 0] :revision] [1 0])
        ;; N2 (i): out-of-range :layer 1 on single-layer offscreen attachment
        bad-layer-steps (assoc-in steps [0 :colors 0 :target :layer] 1)
        ;; N2 (ii): :rgba8unorm backing with no alternate :view-formats + explicit :rgba8unorm-srgb attachment view
        unorm-no-views-setup (mapv (fn [c]
                                     (if (= color-id (:dao.nao.wgpu/id c))
                                       (-> c
                                           (assoc :dao.nao.wgpu/format :rgba8unorm)
                                           (dissoc :dao.nao.wgpu/view-formats))
                                       c))
                                   setup)
        srgb-view-steps (assoc-in steps [0 :colors 0 :target :format] :rgba8unorm-srgb)
        ;; N2 (iii): sampled texture lacking :sampled usage
        no-sampled-usage-setup (mapv (fn [c]
                                       (if (= color-id (:dao.nao.wgpu/id c))
                                         (update c :dao.nao.wgpu/usage disj :sampled)
                                         c))
                                     setup)
        ;; B3: target format disagrees with configured surface format
        mismatch (assoc-in steps [1 :ops 0 :state :targets 0 :format] :rgba8unorm)
        ;; Clean small plan that fits a shrunk [32 24] surface for follow-up reuse check
        small-world (fixture/ui-world [{:id :portal :translate [2 2] :extent [16 16] :camera :camera}]
                                      [{:id :hud-small :rect [20 2 8 8] :fill [1.0 1.0 1.0 1.0]}])
        small-res (lower (assoc-in small-world [:space :extent] [32.0 24.0]))
        small-clean (authored-plan (get-in small-res [:fragment :setup]) (get-in small-res [:fragment :steps]))
        ;; Closed-plan (:commands) variants linked against 64x48 before mutation / resize
        closed-base (composer/link (:boundary (configured-mock)) clean-authored)
        closed-mismatch (update closed-base :commands
                                (fn [cmds]
                                  (conj (pop cmds)
                                        (assoc-in (peek cmds)
                                                  [:dao.nao.wgpu/steps 1 :ops 0 :state :targets 0 :format]
                                                  :rgba8unorm))))
        ;; N1 counterexample: closed plan with mutated sampled-texture :generation (correct revision [2 0])
        closed-bad-gen (update closed-base :commands
                               (fn [cmds]
                                 (let [pass (peek cmds)
                                       cur-gen (get-in pass [:dao.nao.wgpu/steps 1 :ops 0 :bind [1 0] :generation])]
                                   (conj (pop cmds)
                                         (assoc-in pass
                                                   [:dao.nao.wgpu/steps 1 :ops 0 :bind [1 0] :generation]
                                                   (+ (or cur-gen 1) 777))))))
        ;; N1: mock where an unrelated allocation occurred between link and submit (advancing :last-generation)
        mock-after-alloc (first (mock/execute (configured-mock)
                                              {:dao.nao.wgpu/op :dao.nao.wgpu/resource
                                               :dao.nao.wgpu/epoch 4
                                               :dao.nao.wgpu/request [2 0]
                                               :dao.nao.wgpu/id :unrelated/buf
                                               :dao.nao.wgpu/action :put
                                               :dao.nao.wgpu/kind :buffer
                                               :dao.nao.wgpu/size [16 0]
                                               :dao.nao.wgpu/usage #{:uniform :copy-dst}
                                               :dao.nao.wgpu/next-revision [1 0]}))
        ;; N2 closed-plan variants for layer 1 and disallowed sRGB view format
        closed-bad-layer (update closed-base :commands
                                 (fn [cmds]
                                   (conj (pop cmds)
                                         (assoc-in (peek cmds)
                                                   [:dao.nao.wgpu/steps 0 :colors 0 :target :layer]
                                                   1))))
        closed-bad-view-fmt (composer/link (:boundary (configured-mock))
                                           (authored-plan unorm-no-views-setup srgb-view-steps))]
    (is (some? earth-tex-id))
    (is (not= earth-tex-id color-id) "N6: sampler test texture must not overlap step 0 color target")
    (is (not= earth-tex-id depth-id) "N6: sampler test texture must not overlap step 0 depth target")
    (testing "the clean plan is accepted"
      (let [[result accounting] (submit-display (configured-mock) setup steps)]
        (is (= :ok (:status result)) (pr-str (select-keys result [:status :reason])))
        (is (= 0 (:in-flight accounting)))))
    (testing "B1: missing offscreen portal backing refuses pre-dispatch with zero host calls"
      (is (thrown-with-msg? #?(:cljd Object :cljs :default :default Exception) #"missing-dependency"
            (composer/link (:boundary (configured-mock)) (authored-plan missing steps))))
      (assert-zero-dispatch-refusal! "B1 missing-dependency"
                                     (configured-mock)
                                     (authored-plan missing steps)
                                     :missing-dependency
                                     clean-authored))
    (testing "B2: write+sample hazard on TEXTURE slot [1 0] refuses pre-dispatch"
      (assert-zero-dispatch-refusal! "B2 write+sample [1 0]"
                                     (configured-mock)
                                     (authored-plan setup hazard-tex)
                                     :validation
                                     clean-authored))
    (testing "B2 / N6: sampler-slot binding kind mismatch on [1 1] with non-overlapping texture refuses pre-dispatch"
      (assert-zero-dispatch-refusal! "B2 sampler-kind [1 1] isolated"
                                     (configured-mock)
                                     (authored-plan setup hazard-sampler)
                                     :validation
                                     clean-authored))
    (testing "B2: target aliasing (surface twice and offscreen texture twice) refuses pre-dispatch"
      (assert-zero-dispatch-refusal! "B2 alias surface"
                                     (configured-mock)
                                     (authored-plan setup alias-surface)
                                     :validation
                                     clean-authored)
      (assert-zero-dispatch-refusal! "B2 alias texture"
                                     (configured-mock)
                                     (authored-plan setup alias-texture)
                                     :validation
                                     clean-authored))
    (testing "B2: stale sampled revision refuses pre-dispatch"
      (assert-zero-dispatch-refusal! "B2 stale revision"
                                     (configured-mock)
                                     (authored-plan setup stale)
                                     :stale
                                     clean-authored))
    (testing "N1: closed plan with wrong sampled-texture :generation (correct revision) refuses pre-dispatch"
      (assert-zero-dispatch-refusal! "N1 mutated generation in closed plan"
                                     (configured-mock)
                                     closed-bad-gen
                                     :stale
                                     clean-authored))
    (testing "N1: closed plan linked before an intervening allocation refuses pre-dispatch with zero host calls"
      (assert-zero-dispatch-refusal! "N1 allocation between link and submit"
                                     mock-after-alloc
                                     closed-base
                                     :stale
                                     clean-authored))
    (testing "N2 (i): :layer 1 on single-layer offscreen attachment refuses pre-dispatch (authored + closed)"
      (assert-zero-dispatch-refusal! "N2 layer 1 authored"
                                     (configured-mock)
                                     (authored-plan setup bad-layer-steps)
                                     :validation
                                     clean-authored)
      (assert-zero-dispatch-refusal! "N2 layer 1 closed"
                                     (configured-mock)
                                     closed-bad-layer
                                     :validation
                                     clean-authored))
    (testing "N2 (ii): :rgba8unorm backing without alternate :view-formats + :rgba8unorm-srgb attachment refuses pre-dispatch"
      (assert-zero-dispatch-refusal! "N2 disallowed sRGB view authored"
                                     (configured-mock)
                                     (authored-plan unorm-no-views-setup srgb-view-steps)
                                     :validation
                                     clean-authored)
      (assert-zero-dispatch-refusal! "N2 disallowed sRGB view closed"
                                     (configured-mock)
                                     closed-bad-view-fmt
                                     :validation
                                     clean-authored))
    (testing "N2 (iii): sampled read from texture lacking :sampled usage refuses pre-dispatch"
      (assert-zero-dispatch-refusal! "N2 missing :sampled usage"
                                     (configured-mock)
                                     (authored-plan no-sampled-usage-setup steps)
                                     :validation
                                     clean-authored))
    (testing "B3: target format mismatch refuses pre-dispatch"
      (assert-zero-dispatch-refusal! "B3 format mismatch"
                                     (configured-mock)
                                     (authored-plan setup mismatch)
                                     :validation
                                     clean-authored))
    (testing "B3: configured-surface shrink (64x48 plan submitted against 32x24 surface) refuses pre-dispatch"
      (assert-zero-dispatch-refusal! "B3 surface shrink authored"
                                     (configured-mock [32 24])
                                     clean-authored
                                     :extent-out-of-bounds
                                     small-clean))
    (testing "B3: closed-plan (:commands) variants refuse pre-dispatch with zero host calls"
      (assert-zero-dispatch-refusal! "B3 closed-plan format mismatch"
                                     (configured-mock)
                                     closed-mismatch
                                     :validation
                                     clean-authored)
      (assert-zero-dispatch-refusal! "B3 closed-plan surface shrink"
                                     (configured-mock [32 24])
                                     closed-base
                                     :extent-out-of-bounds
                                     small-clean))
    (testing "B3: a portal rect beyond the configured extent is also refused before any link"
      (let [far (assoc-in (fixture/ui-world) [:nodes :portal-viewport :transform] [:translate 40.0 30.0])
            far (-> far
                    (update-in [:nodes :portal-viewport] dissoc :clip)
                    (update-in [:nodes :portal] dissoc :clip))]
        (is (= :portal-extent-out-of-bounds (:reason (portal/validate-portals far {:worlds fixture/worlds :target-extent [64 48]}))))
        (is (= :portal-extent-out-of-bounds
               (:reason (portal/lower-portal-fragment far (merge fixture/lower-opts {:programs programs}))))
            "the lowering refuses the same rect with zero commands")
        (is (= :ok (:status (portal/validate-portals far
                                                     {:worlds fixture/worlds
                                                      :physical-placements {:dpi-scale 1.0 :flow [] :overlay []}
                                                      :target-extent [80 80]})))
            "the same rect fits a larger physical surface, as for draw2d")
        (is (= :portal-extent-out-of-bounds
               (:reason (portal/validate-portals (fixture/ui-world)
                                                 {:worlds fixture/worlds :target-extent [32 24]})))
            "a resize race shrinking surface extent below a portal rect refuses pre-link")))))


;; ---------------------------------------------------------------------------
;; N3 (waiting-atlas predecessor chain) & N5 (compute per-step snapshot)
;; ---------------------------------------------------------------------------

(deftest preflight-n3-waiting-atlas-predecessor-chain-accepted
  (let [m0 (mock/open 4 {:surfaces {surface {:backings 2 :milestone :native-present-return}}
                         :atlas-ids #{:atlas}})
        [m1 _] (mock/execute m0 {:dao.nao.wgpu/op :dao.nao.wgpu/surface :dao.nao.wgpu/epoch 4
                                 :dao.nao.wgpu/request [1 0] :dao.nao.wgpu/slot surface
                                 :dao.nao.wgpu/generation 7 :dao.nao.wgpu/action :configure
                                 :dao.nao.wgpu/extent [64 48] :dao.nao.wgpu/format :rgba8unorm-srgb
                                 :dao.nao.wgpu/alpha :opaque :dao.nao.wgpu/transfer :srgb})
        [m2 _] (mock/execute m1 {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/epoch 4
                                 :dao.nao.wgpu/request [2 0] :dao.nao.wgpu/action :put
                                 :dao.nao.wgpu/id :atlas :dao.nao.wgpu/kind :texture
                                 :dao.nao.wgpu/extent [2 2 1] :dao.nao.wgpu/format :rgba8unorm
                                 :dao.nao.wgpu/usage #{:copy-src :copy-dst :sampled}
                                 :dao.nao.wgpu/next-revision [1 0]})
        ;; Pin :atlas with an incomplete readback so subsequent atlas patches enter :waiting-atlas
        [m3 _] (mock/execute m2 {:dao.nao.wgpu/op :dao.nao.wgpu/readback :dao.nao.wgpu/epoch 4
                                 :dao.nao.wgpu/request [3 0] :dao.nao.wgpu/format :rgba8unorm
                                 :dao.nao.wgpu/source {:resource :atlas :generation 1 :revision [1 0]
                                                       :rect [0 0 1 1]}}
                             {:complete? false})
        mk-patch (fn [expected next-rev]
                   {:dao.nao.wgpu/op :dao.nao.wgpu/resource
                    :dao.nao.wgpu/action :patch
                    :dao.nao.wgpu/id :atlas
                    :dao.nao.wgpu/kind :texture
                    :dao.nao.wgpu/generation 1
                    :dao.nao.wgpu/expected-revision expected
                    :dao.nao.wgpu/next-revision next-rev
                    :dao.nao.wgpu/mip 0
                    :dao.nao.wgpu/origin [0 0 0]
                    :dao.nao.wgpu/extent [1 1 1]
                    :dao.nao.wgpu/layout {:bytes-per-row 4 :rows-per-image 1}
                    :dao.nao.wgpu/data "AAAAAA=="})
        ;; Queue first waiting-atlas writer [1 0] -> [2 0]
        [m4 _] (mock/execute m3 (assoc (mk-patch [1 0] [2 0])
                                       :dao.nao.wgpu/epoch 4 :dao.nao.wgpu/request [4 0]))
        sel {:epoch 4 :surface surface :generation 7 :attempt-id [10 0]}
        successor-plan {:selection sel
                        :commands [(mk-patch [2 0] [3 0])]}
        duplicate-plan {:selection (assoc sel :attempt-id [11 0])
                        :commands [(mk-patch [1 0] [2 0])]}
        host (mock-host m4)
        arbiter (cf/open-arbiter (assoc (:options host) :writer-id :arbiter/primary))]
    (is (= [1 0] (get-in (:boundary m4) [:backings [4 1] :revision])) "committed revision is still [1 0]")
    (is (= :waiting-atlas (get-in (:boundary m4) [:pending [4 0] :status])) "predecessor is :waiting-atlas")
    (is (= [2 0] (get-in (:boundary m4) [:pending [4 0] :writes [4 1]])) "predecessor writes [2 0]")
    (testing "duplicate patch [1 0]->[2 0] against waiting-atlas [2 0] is refused pre-dispatch as :stale"
      (let [res (cf/submit-display! arbiter {:writer-id :arbiter/primary :epoch 4
                                             :attempt-id [11 0] :plan duplicate-plan})]
        (is (= :refused (:status res)))
        (is (= :plan-refused (:reason res)))
        (is (= :stale (:cause res)))
        (is (= 0 @(:calls host)))
        (is (false? (:frozen? @arbiter)))))
    (testing "successor patch [2 0]->[3 0] chains off :waiting-atlas predecessor (NOT :plan-refused)"
      (let [res (cf/submit-display! arbiter {:writer-id :arbiter/primary :epoch 4
                                             :attempt-id [10 0] :plan successor-plan})
            queued (get-in (:boundary @(:state host)) [:pending [5 0]])]
        (is (= :ok (:status res)) (pr-str res))
        (is (= 1 @(:calls host)))
        (is (= :waiting-atlas (:status queued)))
        (is (= [3 0] (get-in queued [:writes [4 1]])))))))


(deftest preflight-n5-compute-step-uses-step-entry-snapshot-and-tracks-intra-step-access
  (let [wgsl "@compute @workgroup_size(1) fn main() {}"
        digest (jing/blake3 wgsl)
        write-prog {:dao.nao.wgpu/op :dao.nao.wgpu/program
                    :dao.nao.wgpu/id :compute/write
                    :dao.nao.wgpu/wgsl wgsl
                    :dao.nao.wgpu/digest digest
                    :dao.nao.wgpu/bindings [[[0 0] :storage #{:compute} {:min-size 16}]]
                    :dao.nao.wgpu/vertex []}
        read-prog {:dao.nao.wgpu/op :dao.nao.wgpu/program
                   :dao.nao.wgpu/id :compute/read
                   :dao.nao.wgpu/wgsl wgsl
                   :dao.nao.wgpu/digest digest
                   :dao.nao.wgpu/bindings [[[0 0] :read-only-storage #{:compute} {:min-size 16}]]
                   :dao.nao.wgpu/vertex []}
        buf-put {:dao.nao.wgpu/op :dao.nao.wgpu/resource
                 :dao.nao.wgpu/action :put
                 :dao.nao.wgpu/id :compute/buf
                 :dao.nao.wgpu/kind :buffer
                 :dao.nao.wgpu/size [16 0]
                 :dao.nao.wgpu/usage #{:storage :copy-dst}
                 :dao.nao.wgpu/next-revision [1 0]}
        base-setup [write-prog read-prog buf-put]
        clear-root {:kind :render
                    :colors [{:target :surface :load :clear :store :store :clear [0 0 0 1]}]
                    :ops []}
        ;; Valid inter-step chaining: step 0 writes [1 0]->[2 0], step 1 reads [2 0], step 2 clears surface
        inter-step-steps [{:kind :compute
                           :ops [{:program :compute/write :entry "main" :dispatch [1 1 1]
                                  :bind {[0 0] {:resource :compute/buf
                                                :dao.nao.wgpu/expected-revision [1 0]
                                                :dao.nao.wgpu/next-revision [2 0]}}}]}
                          {:kind :compute
                           :ops [{:program :compute/read :entry "main" :dispatch [1 1 1]
                                  :bind {[0 0] {:resource :compute/buf :revision [2 0]}}}]}
                          clear-root]
        inter-step-clean (authored-plan base-setup inter-step-steps)
        ;; Invalid intra-step read-after-write within ONE compute step
        intra-step-raw-steps [{:kind :compute
                               :ops [{:program :compute/write :entry "main" :dispatch [1 1 1]
                                      :bind {[0 0] {:resource :compute/buf
                                                    :dao.nao.wgpu/expected-revision [1 0]
                                                    :dao.nao.wgpu/next-revision [2 0]}}}
                                     {:program :compute/read :entry "main" :dispatch [1 1 1]
                                      :bind {[0 0] {:resource :compute/buf :revision [2 0]}}}]}
                              clear-root]
        ;; Invalid intra-step write-after-write within ONE compute step
        intra-step-waw-steps [{:kind :compute
                               :ops [{:program :compute/write :entry "main" :dispatch [1 1 1]
                                      :bind {[0 0] {:resource :compute/buf
                                                    :dao.nao.wgpu/expected-revision [1 0]
                                                    :dao.nao.wgpu/next-revision [2 0]}}}
                                     {:program :compute/write :entry "main" :dispatch [1 1 1]
                                      :bind {[0 0] {:resource :compute/buf
                                                    :dao.nao.wgpu/expected-revision [2 0]
                                                    :dao.nao.wgpu/next-revision [3 0]}}}]}
                              clear-root]
        closed-intra-raw (composer/link (:boundary (configured-mock))
                                        (authored-plan base-setup intra-step-raw-steps))]
    (testing "inter-step compute chaining ([1 0]->[2 0] in step 0, read [2 0] in step 1) succeeds"
      (let [[result accounting] (submit-display (configured-mock) base-setup inter-step-steps)]
        (is (= :ok (:status result)) (pr-str result))
        (is (= 0 (:in-flight accounting)))))
    (testing "intra-step read-after-write within one compute step refuses pre-dispatch with zero host calls"
      (assert-zero-dispatch-refusal! "N5 intra-step compute RAW (authored)"
                                     (configured-mock)
                                     (authored-plan base-setup intra-step-raw-steps)
                                     :validation
                                     inter-step-clean)
      (assert-zero-dispatch-refusal! "N5 intra-step compute RAW (closed)"
                                     (configured-mock)
                                     closed-intra-raw
                                     :validation
                                     inter-step-clean))
    (testing "intra-step write-after-write within one compute step refuses pre-dispatch with zero host calls"
      (assert-zero-dispatch-refusal! "N5 intra-step compute WAW (authored)"
                                     (configured-mock)
                                     (authored-plan base-setup intra-step-waw-steps)
                                     :validation
                                     inter-step-clean))))


(deftest n4-canonicalized-ancestor-transforms-settle-through-arbiter
  (doseq [xform [[:quaternion 0.0 0.0 0.0 1.0]
                 [:compose]
                 [:matrix9 1 0 0 0 1 0 0 0 1]]]
    (let [w (assoc-in (fixture/ui-world) [:nodes :root :transform] xform)
          res (lower w)
          [verdict accounting] (submit-display (configured-mock)
                                               (get-in res [:fragment :setup])
                                               (get-in res [:fragment :steps]))]
      (is (= :ok (:status res)) (pr-str xform))
      (is (= :ok (:status verdict)) (str (pr-str xform) " -> " (pr-str verdict)))
      (is (= 0 (:in-flight accounting))))))


;; ---------------------------------------------------------------------------
;; Rule B3's extent half: fractional DPR snapping & explicit target extent
;; ---------------------------------------------------------------------------

(defn- decode-f32-le
  [bs byte-offset]
  (let [b0 (bytes/get bs byte-offset)
        b1 (bytes/get bs (+ byte-offset 1))
        b2 (bytes/get bs (+ byte-offset 2))
        b3 (bytes/get bs (+ byte-offset 3))
        bits (bit-or b0 (bit-shift-left b1 8) (bit-shift-left b2 16) (bit-shift-left b3 24))
        sign (if (zero? (bit-and bits 0x80000000)) 1.0 -1.0)
        exp (bit-and (unsigned-bit-shift-right bits 23) 0xff)
        mant (bit-and bits 0x7fffff)]
    (cond
      (zero? exp) 0.0
      :else (* sign (+ 1.0 (/ (double mant) 8388608.0)) (scene/mpow 2.0 (double (- exp 127)))))))


(deftest fractional-dpr-snaps-portal-extents-like-draw2d
  (let [pp {:dpi-scale 1.5 :flow [] :overlay []}
        v (portal/validate-portals (fixture/ui-world) {:worlds fixture/worlds :physical-placements pp})]
    (is (= :ok (:status v)) (pr-str (:diagnostics v)))
    (is (= [96.0 72.0] (:target-extent v)) "64x48 at 1.5")
    (is (= [96 72] (:physical-target-extent v)))
    (is (= 1.5 (:dpi-scale v)))
    (is (= [6.0 6.0 48.0 48.0] (:dest-rect (first (:portals v))))
        "the offscreen extent is the snapped physical destination rect")
    (let [res (lower (fixture/ui-world) {:physical-placements pp})
          color-id (get-in res [:fragment :steps 0 :colors 0 :target :resource])]
      (is (= :ok (:status res)) (pr-str (:diagnostics res)))
      (is (= [48 48 1] (:dao.nao.wgpu/extent (first (filter #(= color-id (:dao.nao.wgpu/id %)) (puts-of res :texture))))))
      (is (= [6 6 48 48] (get-in res [:fragment :steps 1 :ops 0 :scissor])))
      (is (= [0.0 0.0 96.0 72.0 0.0 1.0] (get-in res [:fragment :steps 1 :ops 0 :viewport])))))
  (testing "explicit physical target-extent != DPR-derived extent agrees between portal quad and HUD draws"
    (let [pp {:dpi-scale 1.5 :flow [] :overlay []}
          res (lower (fixture/ui-world) {:physical-placements pp :target-extent [100 80]})
          root (root-step res)
          portal-op (first (image-ops root))
          hud-op (first (filter #(= :draw2d/solid (:program %)) (:ops root)))
          by-id (into {} (map (juxt :dao.nao.wgpu/id identity) (puts-of res :buffer)))
          portal-params-bytes (:dao.nao.wgpu/data (get by-id (get-in portal-op [:bind [0 0] :resource])))
          hud-params-b64 (:dao.nao.wgpu/data (get by-id (get-in hud-op [:bind [0 0] :resource])))
          hud-params-bytes (base64/decode hud-params-b64)]
      (is (= :ok (:status res)) (pr-str (:diagnostics res)))
      (is (= [0.0 0.0 100.0 80.0 0.0 1.0] (:viewport portal-op)))
      ;; Parameters transform matrix: m00 = 2.0 / 100.0 = 0.02, m11 = -2.0 / 80.0 = -0.025
      (is (< (scene/mabs (- (decode-f32-le portal-params-bytes 0) 0.02)) 1.0e-6))
      (is (< (scene/mabs (- (decode-f32-le portal-params-bytes 20) -0.025)) 1.0e-6))
      (is (< (scene/mabs (- (decode-f32-le hud-params-bytes 0) 0.02)) 1.0e-6)
          "HUD draw must project onto explicit [100 80], NOT fallback DPR-derived [96 72]")
      (is (< (scene/mabs (- (decode-f32-le hud-params-bytes 20) -0.025)) 1.0e-6)))))


;; ---------------------------------------------------------------------------
;; Architect Q1: Canonical compiled-GUI HUD integration (:font/default) + negative font checks
;; ---------------------------------------------------------------------------

(deftest canonical-compiled-gui-hud-lowers-and-settles-with-default-font
  (let [canonical-tree
        [:gui/stack {:node-id :em/root :width 800.0 :height 600.0}
         [:gui/viewport-3d
          {:node-id :em/viewport
           :gui/id :em/viewport
           :width 800.0
           :height 600.0
           :ops [{:portal/root :gate4/scene}
                 {:op/kind :camera3d/set
                  :camera/id :camera
                  :pose fixture/earth-pose
                  :projection :perspective
                  :vertical-fov-deg 48.0
                  :near 0.1
                  :far 80.0}]}]
         [:gui/row
          {:node-id :em/hud
           :alignment :bottom-center
           :z-index 1
           :gap 8
           :cross-align :center
           :padding [8 12 8 12]}
          [:gui/button {:node-id :em/btn-play :action/id :em/toggle-play :padding [6 10 6 10]}
           [:gui/text {:value "Pause"}]]
          [:gui/button {:node-id :em/btn-drag :action/id :em/toggle-drag-mode :padding [6 10 6 10]}
           [:gui/text {:value "Drag: Scrub"}]]
          [:gui/button {:node-id :em/btn-reset :action/id :em/reset :padding [6 10 6 10]}
           [:gui/text {:value "Reset"}]]]]
        caps {:viewport-size [800.0 600.0]
              :measure-text (fn [{:keys [text/value text/font-size]}]
                              (text/measure-text (or value "") (or font-size 14)))}
        compiled-world (gui/compile-world canonical-tree nil {} caps)
        res (lower compiled-world)]
    (is (empty? (world/structural-diagnostics compiled-world))
        (pr-str (world/structural-diagnostics compiled-world)))
    (is (= :ok (:status res)) (pr-str (:diagnostics res)))
    (let [root (root-step res)
          ops (:ops root)
          progs (mapv :program ops)
          image-idx (first (keep-indexed #(when (= :draw2d/image %2) %1) progs))
          glyph-indices (vec (keep-indexed #(when (= :draw2d/glyph %2) %1) progs))
          atlas-puts (filter #(and (= :rgba8unorm (:dao.nao.wgpu/format %))
                                   (= [256 256 1] (:dao.nao.wgpu/extent %)))
                             (puts-of res :texture))]
      (is (some? image-idx) "portal composite quad emitted")
      (is (seq glyph-indices) "canonical unstyled button labels emit :draw2d/glyph ops")
      (is (every? #(> % image-idx) glyph-indices)
          "glyph HUD ops appear AFTER the portal composite quad in painter order")
      (is (seq atlas-puts) "embedded monospace glyph atlas texture put emitted"))
    (testing "compiled canonical portal + text HUD plan settles cleanly through submit-display! + mock"
      (let [[result accounting] (submit-display (configured-mock [800 600])
                                                (get-in res [:fragment :setup])
                                                (get-in res [:fragment :steps]))]
        (is (= :ok (:status result)) (pr-str (select-keys result [:status :reason :cause])))
        (is (= 0 (:in-flight accounting)))))))


(deftest unsupported-hud-fonts-and-non-ascii-still-refuse-fail-closed
  (let [with-text (fn [run]
                    (-> (fixture/ui-world)
                        (update-in [:nodes :hud :children] conj [:gate4/ui :label])
                        (assoc-in [:nodes :label]
                                  {:id :label :op/kind :text/paragraph
                                   :runs [run] :fill [1.0 1.0 1.0 1.0]})))]
    (testing ":font/serif refuses with :unsupported-paragraph and zero commands"
      (let [res (lower (with-text {:text "Pause" :font :font/serif :size 14}))]
        (is (refused? res :unsupported-paragraph) (pr-str res))))
    (testing "non-ASCII text refuses with :unsupported-paragraph and zero commands"
      (let [res (lower (with-text {:text "Ω" :font :font/default :size 14}))]
        (is (refused? res :unsupported-paragraph) (pr-str res))))))
