(ns dao.gui.compiler-world-test
  "Tests for `dao.gui.compiler/compile-world` (v11 §3.1 :131-156, §7 :489):
   parallel direct scoped World emission tapped from `compile-node` BEFORE
   `emit-offscreen-passes` and `isolate-world-ops`, while leaving the frozen
   flat-op `compile-ui` / `compile` path byte-untouched."
  (:require [clojure.test :refer [deftest is testing]]
            [dao.gui.compiler :as compiler]
            [dao.postgraphics.geometry :as geometry]
            [dao.postgraphics.math :as m]
            [dao.postgraphics.profile :as profile]
            [dao.postgraphics.query :as query]
            [dao.postgraphics.world :as world]))


(def ^:private base-caps
  {:postgraphics/version 6
   :measure-text (fn [{:keys [text/value text/font-size]}]
                   (let [sz (or font-size 14)]
                     {:width (* (count (or value "")) 0.6 sz)
                      :height (* 1.2 sz)
                      :baseline sz}))
   :shape-text (fn [{:keys [spans]}]
                 (let [full (apply str (map :text spans))
                       w (* (count full) 8.0)
                       h 18.0]
                   {:width w
                    :height h
                    :lines [{:range [0 (count full)] :y 0 :width w :height h}]
                    :carets {0 [0 0 1 h] (count full) [w 0 1 h]}
                    :glyph-runs [{:text full
                                  :font-family "ui"
                                  :font-size 14
                                  :color [1 1 1 1]
                                  ;; Deliberate legacy atlas keys that must NOT leak to Layer 1
                                  :glyph/atlas [:atlas 1 0]
                                  :atlas/kind :msdf}]}))})


(defn- nodes-of-kind
  [w kind]
  (filterv #(= kind (:op/kind %)) (vals (:nodes w))))


(defn- valid-world?
  [w]
  (and (= [] (world/structural-diagnostics w))
       (= [] (profile/scan-negative w))
       (world/publication-safe? w)
       (world/content-address? (world/address w))))


(deftest compile-world-emits-scoped-world-and-leaves-compile-ui-identical
  (let [ui [:column {:padding [24 0 0 36]}
            [:rect {:width 240 :height 96
                    :color [0.1 0.2 0.5 0.8]
                    :node-id :menu/save
                    :on-tap true
                    :on-key true
                    :focus/order 3
                    :focus/scope :toolbar
                    :a11y/role :button
                    :a11y/label "Save"
                    :a11y/states #{:enabled :focusable}
                    :a11y/actions #{:focus :activate}}]
            [:text {:value "Save" :font-size 20 :font-family "UI Sans"
                    :color [1 1 1 1]}]]
        flat-before (compiler/compile-ui ui nil {} base-caps)
        w (compiler/compile-world ui nil {} base-caps
                                  {:world :root/menu :frame 7 :profile :profile/menu})
        flat-after (compiler/compile-ui ui nil {} base-caps)]
    (is (= flat-before flat-after)
        "compile-world must not perturb compile-ui flat-op emission")
    (is (valid-world? w))
    (is (= :root/menu (get w world/world-key)))
    (is (= 7 (:frame w)))
    (is (= :profile/menu (get w world/profile-key)))
    (is (= [:root] (:roots w)))
    (is (seq (nodes-of-kind w :vector/shape)))
    (is (seq (nodes-of-kind w :text/paragraph)))
    (is (= 1 (count (nodes-of-kind w :meta/region))))
    (is (= [:font/ui-sans] (:definitions w))
        "qualified font references are declared in :definitions")

    (testing "region metadata survives intact and projects to exact measured geometry"
      (let [reg (first (nodes-of-kind w :meta/region))
            meta-map (:op/meta reg)
            geom (geometry/project w)
            group (get-in geom [:regions :menu/save])
            projected (first (:regions group))]
        (is (= :menu/save (:node-id meta-map)))
        (is (= :button (:a11y/role meta-map)))
        (is (= "Save" (:a11y/label meta-map)))
        (is (= 3 (:focus/order meta-map)))
        (is (= :toolbar (:focus/scope meta-map)))
        (is (= #{:enabled :focusable} (:a11y/states meta-map)))
        (is (= #{:focus :activate} (:a11y/actions meta-map)))
        (is (contains? (:interactive-events meta-map) :tap))
        (is (= {:x 36.0 :y 24.0 :width 240.0 :height 96.0} (:bounds projected)))
        (is (= :menu/save (:node-id (query/pick geom [50 40]))))
        (is (nil? (query/pick geom [10 10])))))))


(deftest styled-shapes-coalesce-shadow-backdrop-blend-and-rounded-rect
  (let [theme {:palette {:card [0.1 0.2 0.5 0.8]
                         :border [0.9 0.9 1.0 1.0]
                         :shadow [0 0 0 0.3]}
               :radii {:md 16}
               :elevation {:raised {:offset [0 4] :blur-radius 12 :color :shadow}}}
        ui [:rect {:width 240 :height 96
                   :gui/style {:fill :card
                               :stroke :border
                               :stroke-width 2
                               :radius :md
                               :elevation :raised
                               :blur 8
                               :blend :multiply}}]
        w (compiler/compile-world ui nil {:gui/theme theme} base-caps)
        shapes (nodes-of-kind w :vector/shape)]
    (is (valid-world? w))
    (is (= 1 (count shapes))
        "shadow + backdrop + rrect on matching rect coalesce into one :vector/shape")
    (let [s (first shapes)]
      (is (= [:rounded-rect [0 0 240 96] [16 16 16 16]] (:shape s)))
      (is (= [0.1 0.2 0.5 0.8] (:fill s)))
      (is (= {:color [0.9 0.9 1.0 1.0] :width 2.0} (:stroke s)))
      (is (= {:kind :drop :offset [0.0 4.0] :blur 12.0 :color [0.0 0.0 0.0 0.3]}
             (:shadow s)))
      (is (= {:blur 8.0} (:backdrop s)))
      (is (= :multiply (:blend s))))))


(deftest shaped-text-emits-semantic-paragraphs-without-atlas-leaks
  (let [ui [:gui/rich-text {:spans [{:text "Hello World"}]}]
        w (compiler/compile-world ui nil {} base-caps)
        paras (nodes-of-kind w :text/paragraph)]
    (is (valid-world? w)
        "legacy :glyph/atlas and :atlas/kind keys must be stripped at the World boundary")
    (is (= 1 (count paras)))
    (is (= "Hello World" (get-in (first paras) [:runs 0 :text])))
    (is (= :font/ui (get-in (first paras) [:runs 0 :font])))))


(deftest viewport-3d-emits-view-portal-tapped-before-isolate-world-ops
  (let [cam-op {:op/kind :camera3d/set
                :camera/id :camera/hangar
                :position [0 1.6 4]
                :target [0 1 0]
                :up [0 1 0]
                :fov-deg 60
                :near 0.1
                :far 100}
        scene-op {:op/kind :state/depth-test :enabled? true}
        ui [:column {:padding [10 0 0 20]}
            [:gui/viewport-3d {:width 320 :height 200
                               :ops [{:portal/root :root/hangar} cam-op scene-op]}
             [:rect {:width 40 :height 20 :color [1 0 0 1]
                     :node-id :hud/badge :on-tap true}]]]
        flat (compiler/compile-ui ui nil {} base-caps)
        w (compiler/compile-world ui nil {} base-caps)
        portals (nodes-of-kind w :view/portal)
        regions (nodes-of-kind w :meta/region)]
    (is (some #(= :camera3d/set (:op/kind %)) flat)
        "flat-op path still isolates raw 3D ops")
    (is (valid-world? w)
        "emitted World has zero :state/depth-test or camera3d leaks")
    (is (= 1 (count portals)))
    (let [p (first portals)]
      (is (= :root/hangar (:root p)))
      (is (= :camera/hangar (:camera p)))
      (is (= [320.0 200.0] (:extent p)))
      (is (= [:rect [0 0 320 200]] (:clip p))))
    (is (some #{:root/hangar} (:definitions w)))
    (is (= 1 (count regions)))
    (is (= :hud/badge (get-in (first regions) [:op/meta :node-id])))))


(deftest diegetic-3d-emits-scene-panel-tapped-before-emit-offscreen-passes
  (let [quad3d [[-0.5 -0.25 -2.0] [0.5 -0.25 -2.0] [0.5 0.25 -2.0] [-0.5 0.25 -2.0]]
        ui [:gui/diegetic-3d {:target/id :console/main
                              :width 200
                              :height 100
                              :quad3d quad3d
                              :node-id :panel/console
                              :on-tap true}
            [:rect {:width 120 :height 40 :color [0.2 0.8 0.4 1]
                    :node-id :console/btn :on-tap true}]]
        flat (compiler/compile-ui ui nil {} base-caps)
        w (compiler/compile-world ui nil {} base-caps)
        panels (nodes-of-kind w :scene/panel)
        regions (nodes-of-kind w :meta/region)
        shapes (nodes-of-kind w :vector/shape)]
    (is (some #(= :target/push (:op/kind %)) flat)
        "flat-op path still emits offscreen :target/push passes")
    (is (valid-world? w)
        "World carries zero :target/push leaks")
    (is (= 1 (count panels)))
    (let [panel (first panels)
          {:keys [position orientation]} (:pose panel)
          qlen (m/msqrt (reduce + (map #(* % %) orientation)))]
      (is (= :console/main (:content panel)))
      (is (= :quad (:shape panel)))
      (is (= quad3d (:quad3d panel)))
      (is (= {:width 200 :height 100} (:local-size panel)))
      (is (= [0.0 0.0 -2.0] position))
      (is (< (m/mabs (- qlen 1.0)) 1.0e-6)
          "panel pose orientation is a unit quaternion")
      (is (seq (:children panel))
          "panel owns its lowered inner UI children and regions"))
    (is (some #{:console/main} (:definitions w)))
    (is (= 1 (count shapes)))
    (is (>= (count regions) 1))))


(deftest foreign-surface-emits-view-surface-without-platform-view-leak
  (testing "external-texture mode"
    (let [ui [:gui/foreign-surface {:foreign/id :browser/tab1
                                    :width 640 :height 480
                                    :mode :external-texture}]
          w (compiler/compile-world ui nil {} base-caps)
          surfaces (nodes-of-kind w :view/surface)]
      (is (valid-world? w))
      (is (= 1 (count surfaces)))
      (is (= :browser/tab1 (:identity (first surfaces))))
      (is (= [640 480] (:extent (first surfaces))))))

  (testing "platform-view mode strips :platform-view from :op/meta and still emits :view/surface"
    (let [ui [:gui/foreign-surface {:foreign/id :video/native1
                                    :width 320 :height 180
                                    :mode :platform-view}]
          w (compiler/compile-world ui nil {} base-caps)
          surfaces (nodes-of-kind w :view/surface)]
      (is (valid-world? w)
          ":platform-view must never leak into Layer 1 World metadata")
      (is (= 1 (count surfaces)))
      (is (= :video/native1 (:identity (first surfaces)))))))


(deftest clips-transforms-overlays-and-function-roots-emit-valid-worlds
  (let [root-fn (fn [props]
                  [:stack {}
                   [:clip {:width 100 :height 80}
                    [:transform {:translate [12 8] :scale [2 2]}
                     [:rect {:width 40 :height 30 :color [0.3 0.6 0.9 1]
                             :node-id (:id props) :on-tap true}]]]
                   (compiler/overlay
                     [:rect {:width 50 :height 20 :color [1 1 0 1]
                             :node-id :toast :on-tap true}])])
        w (compiler/compile-world root-fn {:id :clipped/box} {} base-caps)]
    (is (valid-world? w))
    (is (contains? (:nodes w) :overlay)
        "overlay contributions are preserved in a dedicated :overlay group after flow")
    (is (some :clip (vals (:nodes w))))
    (is (some :transform (vals (:nodes w))))
    (let [geom (geometry/project w)]
      (is (contains? (:regions geom) :clipped/box))
      (is (contains? (:regions geom) :toast)))))


(deftest compile-world-enforces-duplicate-interactive-target-rejection
  (let [dup [:row {}
             [:rect {:width 20 :height 20 :node-id :same :on-tap true}]
             [:rect {:width 20 :height 20 :node-id :same :on-tap true}]]]
    (is (thrown? #?(:clj clojure.lang.ExceptionInfo
                    :cljs js/Error
                    :cljd Object)
          (compiler/compile-world dup nil {} base-caps)))))


(deftest compile-world-output-admits-through-layer-1-stage-1-and-2
  (let [ui [:column {:padding [16 0 0 16]}
            [:rect {:width 120 :height 40 :color [0.2 0.4 0.8 1]
                    :node-id :btn/ok :on-tap true}]
            [:text {:value "OK" :font-size 16 :font-family "ui" :color [1 1 1 1]}]]
        w (compiler/compile-world ui nil {} base-caps {:profile :profile/gui})
        prof {:dao.postgraphics/profile
              {:version 1
               :requires []
               :default-color-space :linear-srgb
               :capabilities #{}
               :limits {:nodes 1000 :children 64 :depth 32}
               :features {:text/shaping :required}
               :models {}
               :contributors []
               :fallback {:default :refuse}}}
        admitted (world/admit w {:profile prof :closure {:font/ui {:kind :font}}})]
    (is (not (profile/diagnostic? admitted))
        (str "expected admitted World value, got diagnostic: " (pr-str admitted)))
    (is (= (world/address w) (world/address admitted))
        "admitted World preserves canonical content identity")))


(deftest compile-world-images-name-content-and-require-sink-coverage
  (let [ui [:column {}
            [:image {:image/source :logo :width 30 :height 20}]
            [:gui/image {:image/source :root/icon :width 24 :height 16
                         :image/orientation :rotate-90
                         :image/src-rect [1 2 8 12] :image/fit :contain
                         :opacity 0.5}]]
        w (compiler/compile-world ui nil {} base-caps {:profile :profile/gui})
        images (into {} (map (juxt :content identity)) (nodes-of-kind w :ui/image))
        manifest {:dao.postgraphics/profile
                  {:version 1 :requires [] :default-color-space :linear-srgb
                   :capabilities #{:ui/image} :limits {} :features {}
                   :models {} :contributors [] :fallback {:default :refuse}}}
        context {:profile manifest}
        sink {:sink :display/test :capabilities #{:ui/image}
              :combinations #{:opacity-group} :resolved #{:image/logo :root/icon}}
        covered (world/admission w (assoc context :sink sink))
        unsupported (world/admission w (assoc context :sink (dissoc sink :capabilities)))
        unresolved (world/admission w (assoc context :sink (dissoc sink :resolved)))]
    (is (= {:orientation :identity :crop :full :fit :fill :destination [0 0 30 20]}
           (select-keys (get images :image/logo) [:orientation :crop :fit :destination])))
    (is (= {:orientation :rotate-90 :crop [1 2 8 12] :fit :contain
            :destination [0 0 24 16] :opacity 0.5}
           (select-keys (get images :root/icon) [:orientation :crop :fit :destination :opacity])))
    (is (= #{:image/logo :root/icon} (set (:definitions w))))
    (is (= :admitted (:status (world/admission w context))))
    (is (= :admitted (:status covered)))
    (is (= :covered (:sink-coverage covered)))
    (is (= :descriptor-unsupported (get-in unsupported [:diagnostic :reason])))
    (is (= :definition-unresolved (get-in unresolved [:diagnostic :reason])))))


(deftest geometry-only-shaping-preserves-rich-text-and-editor-content
  (let [quad {:dst [0 0 10 20] :uv [0 0 1 1]}
        glyph {:glyph/atlas ::atlas :glyph/mode :coverage :glyph/quads [quad]}
        caps (assoc base-caps :shape-text
                    (fn [request]
                      (assoc ((:shape-text base-caps) request)
                             :glyph-runs [glyph (assoc glyph :glyph/atlas ::fallback)]
                             :carets {0 [0 0 1 20] 1 [10 0 1 20] 2 [20 0 1 20]}
                             :lines [{:range [0 2] :y 0 :width 20 :height 20}])))
        ui [:gui/rich-text {:width 30
                            :spans [{:text "A" :font-family :sans :italic? true :weight 700}
                                    {:text "漢" :underline? true :color :accent}]}]
        db {:gui/theme {:palette {:accent [1 0 0 1]}}}
        flat (compiler/compile-ui ui nil db caps)
        w (compiler/compile-world ui nil db caps)
        editor (compiler/compile-world [:gui/text-input {:gui/id :field :value "old" :font-size 18}]
                                       nil {:gui/state {:field {:value "A漢" :selection [0 0]}}} caps)]
    (is (= [[quad] [quad]] (mapv :glyph/quads (take 2 flat))))
    (is (= {:op/kind :draw/fill-rect :rect [10 0 10 1] :color [1 0 0 1]} (last flat)))
    (is (valid-world? w))
    (is (= [[{:text "A" :font :font/sans :size 14 :italic? true :weight 700}
             {:text "漢" :font :font/default :size 14 :color [1.0 0.0 0.0 1.0]}]]
           (mapv :runs (nodes-of-kind w :text/paragraph))))
    (is (= [[:rect [10 0 10 1]]] (mapv :shape (nodes-of-kind w :vector/shape))))
    (is (valid-world? editor))
    (is (= [[{:text "A漢" :font :font/default :size 18}]]
           (mapv :runs (nodes-of-kind editor :text/paragraph))))))


(def inline-camera
  {:op/kind :camera3d/set :camera3d/projection :perspective
   :camera3d/fov 90 :camera3d/near 1 :camera3d/far 10
   :camera3d/position [0 0 1] :target [0 0 0] :up [0 1 0]})


(deftest inline-viewport-preserves-authored-lines-in-its-portal-subtree
  (let [form (fn [x]
               [:gui/viewport-3d {:width 100 :height 50
                                  :ops [inline-camera
                                        {:op/kind :draw3d/lines :vertices [[0 0 -2] [x 0 -2]]}]}])
        [wa wb] (mapv #(compiler/compile-world (form %) nil {} base-caps) [1 2])]
    (is (not= wa wb))
    (doseq [[x w] [[1 wa] [2 wb]]]
      (let [flat (compiler/compile-ui (form x) nil {} base-caps)
            lines (filter #(= :draw3d/lines (:op/kind %)) flat)
            portal (first (nodes-of-kind w :view/portal))
            [address id :as ref] (:root portal)
            scene (get-in w [:nodes id])
            camera (get-in w [:nodes (:camera portal)])
            geom (first (nodes-of-kind w :scene/geometry))]
        (is (= [:root] (:roots w)))
        (is (= (get w world/world-key) address))
        (is (= [ref] (:children portal)))
        (is (= :scene/group (:op/kind scene)))
        (is (= #{[address (:id camera)] [address (:id geom)]} (set (:children scene))))
        (is (= :scene/camera (:op/kind camera)))
        (is (= [:perspective 90 1 10] (mapv camera [:projection :vertical-fov-deg :near :far])))
        (is (= {:position [0 0 1] :orientation [0.0 0.0 0.0 1.0]} (:pose camera)))
        (is (= :lines (:topology geom)))
        (is (= [[0 0 -2] [x 0 -2]] (:vertices geom) (:vertices (first lines))))
        (is (empty? (:definitions w)))
        (is (= [] (world/structural-diagnostics w)))))))


(deftest inline-viewport-maps-edges-and-triangle-lists
  (let [vertices [[0 0 0] [1 0 0] [0 1 0]]
        color [1 0 0 1]
        ops [inline-camera
             {:op/kind :draw3d/lines :vertices vertices :edges [[0 2]] :color color}
             {:op/kind :draw3d/triangles :vertices vertices :indices [[0 1 2]] :fill color}
             {:op/kind :draw3d/mesh :vertices vertices :indices [[2 1 0]] :color color}]
        w (compiler/compile-world [:gui/viewport-3d {:width 100 :height 50 :ops ops}] nil {} base-caps)
        scene (first (nodes-of-kind w :scene/group))
        nodes (map #(get-in w [:nodes (second %)]) (:children scene))]
    (is (= [[:lines [[0 2]] vertices color]
            [:triangles [[0 1 2]] vertices color]
            [:triangles [[2 1 0]] vertices color]]
           (mapv (juxt :topology :indices :vertices :color)
                 (filter #(= :scene/geometry (:op/kind %)) nodes))))
    (is (= [] (world/structural-diagnostics w)))))
