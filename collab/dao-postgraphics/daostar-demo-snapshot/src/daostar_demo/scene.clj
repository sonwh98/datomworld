(ns daostar-demo.scene
  (:require [dao.gui.compiler :as gui]
            [dao.host.bytes :as bytes]
            [dao.postgraphics.math :as math]
            [dao.postgraphics.world :as world]
            [yang.postgraphics.wgpu.text :as text]
            [yang.postgraphics.wgpu.ui :as ui]))


(def width 64)
(def height 48)
(def clear [0.03 0.055 0.09 1.0])
(def scope :root/counter)


(defn require!
  [condition message evidence]
  (when-not condition
    (throw (ex-info message evidence))))


(defn compile-world
  [{:keys [revision total]}]
  (let [layout [:stack {}
                [:rect {:width 60 :height 44 :gui/style {:fill [0.13 0.26 0.39 1] :radius 8}}]
                [:column {:padding [8 0 0 8]}
                 [:text {:value (str total) :font-size 20 :font-family "mono"
                         :color [0.9 0.96 1 1]}]]
                [:column {:padding [30 0 0 36]}
                 [:image {:image/source :image/placeholder :width 18 :height 8}]]]
        caps {:postgraphics/version 6
              :measure-text (fn [{:keys [text/value text/font-size]}]
                              {:width (text/measure-text-advance value font-size nil)
                               :height font-size :baseline font-size})}
        value (gui/compile-world layout nil {} caps
                                 {:world scope :frame revision
                                  :space {:extent [width height]}})]
    (require! (empty? (world/structural-diagnostics value)) "Invalid scoped World"
              {:diagnostics (world/structural-diagnostics value)})
    value))


(defn identity-of
  [value]
  {:world-addr (:address (world/merkleize (world/merkle-open) value :all))
   :world-digest (world/digest value)})


(defn for-catalog
  "Retarget the local scope so the catalog's root field can identify the
   Merkle-addressed snapshot expected by the composer."
  [value addr]
  (-> value
      (assoc world/world-key addr)
      (update :nodes
              (fn [nodes]
                (update-vals nodes
                             (fn [node]
                               (if (contains? node :children)
                                 (update node :children (fn [refs] (mapv #(assoc % 0 addr) refs)))
                                 node)))))))


(defn total-text
  [value]
  (some (fn [node]
          (when (= :text/paragraph (:op/kind node))
            (get-in node [:runs 0 :text])))
        (vals (:nodes value))))


(defn- rounded-outline
  [[x y w h] radius]
  (let [r (if (number? radius) radius (first radius))]
    (vec (for [[cx cy start] [[(+ x w (- r)) (+ y r) -90]
                              [(+ x w (- r)) (+ y h (- r)) 0]
                              [(+ x r) (+ y h (- r)) 90]
                              [(+ x r) (+ y r) 180]]
               i (range 9)
               :let [theta (Math/toRadians (+ start (* i 11.25)))]]
           [(+ cx (* r (Math/cos theta))) (- height (+ cy (* r (Math/sin theta))))]))))


(defn- segment
  [asset vertices]
  {:segments [{:asset asset :vertices vertices}] :dependencies [] :fragments []})


(def lowerers
  {:ui/group (fn [_ _ _] {:segments [] :dependencies [] :fragments []})
   :vector/shape
   (fn [{:keys [node]} _ _]
     (let [[kind rect radius] (:shape node)
           _ (require! (= :rounded-rect kind) "Expected fixture rounded rectangle" {:node node})
           [start & points] (rounded-outline rect radius)
           path (into [(into [:move-to] start)] (concat (map #(into [:line-to] %) points) [[:close]]))]
       (segment :white
                (ui/draw-vertices {:op/kind :draw/path :model-m (math/identity-mat4)
                                   :op {:segments path :fill (:fill node)}}))))
   :text/paragraph
   (fn [{:keys [node offset]} _ _]
     (let [[x y] offset
           {:keys [text size]} (first (:runs node))]
       (segment :atlas (text/text-quad-vertices {:text text :font-size size
                                                 :baseline-x x :baseline-y (- height y size)
                                                 :color (:fill node)}))))
   :ui/image
   (fn [{:keys [node offset]} _ _]
     (let [[x y w h] (:destination node)
           verts (ui/image-quad-local {:op {:rect [(+ x (first offset)) (- height y (second offset) h) w h]}} {:width 1 :height 1})]
       (segment :placeholder
                (mapv #(into (subvec % 0 8) [0.48 0.9 0.76 1.0]) verts))))})


(def textures
  (delay {:white {:width 1 :height 1 :rgba [255 255 255 255]}
          :placeholder {:width 1 :height 1 :rgba [240 232 210 255]}
          :atlas (update (:atlas/texture (text/default-atlas)) :rgba bytes/to-vector)}))
