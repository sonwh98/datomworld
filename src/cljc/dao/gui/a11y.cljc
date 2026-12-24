(ns dao.gui.a11y)


(defn- envelope
  [points]
  (when (seq points)
    (let [xs (map first points)
          ys (map second points)
          x (apply min xs)
          y (apply min ys)]
      {:x x :y y :width (- (apply max xs) x) :height (- (apply max ys) y)})))


(defn- screen-bounds
  [{:keys [bounds quad screen-rect regions]}]
  (cond
    (some? regions)
    (envelope (mapcat (fn [region]
                        (when-let [{:keys [x y width height]} (screen-bounds region)]
                          [[x y] [(+ x width) (+ y height)]]))
                      regions))

    (some? bounds)
    (when (and (pos? (:width bounds)) (pos? (:height bounds)))
      bounds)

    (some? quad)
    (when-let [{:keys [width height] :as rect} (envelope quad)]
      (when (and (pos? width) (pos? height))
        rect))

    :else
    (when-let [[x y width height] screen-rect]
      (when (and (number? width) (pos? width) (number? height) (pos? height))
        {:x x :y y :width width :height height}))))


(defn- project-node
  [{:keys [node-id] :op/keys [meta] :as node}]
  (let [meta (reduce (fn [m region] (merge m (:op/meta region))) meta (:regions node))
        id (or node-id (:node-id meta))
        bounds (screen-bounds node)]
    (when (and id bounds
               (some #(contains? meta %)
                     [:a11y/role :a11y/label :a11y/value :a11y/states :a11y/actions]))
      {:node-id id
       :role (:a11y/role meta)
       :label (:a11y/label meta)
       :value (:a11y/value meta)
       :states (:a11y/states meta)
       :actions (:a11y/actions meta)
       :bounds bounds})))


(defn- children
  [by-parent parent]
  (mapv #(assoc % :children (children by-parent (:node-id %)))
        (get by-parent parent)))


(defn accessibility-tree
  "Projects one presented-geometry message into a vector of accessible roots.
   Siblings retain presentation order. Each node attaches to its nearest
   accessible ancestor in the presented interaction path. Bounds are screen
   rectangles, using the envelope for quads or multipart regions."
  [{:keys [nodes]}]
  (let [order (fn [[i node]]
                (or (some->> (:regions node) (keep :paint-order) seq (apply min))
                    (get-in node [:op/meta :op/precedence]) i))
        nodes (map second (sort-by order (map-indexed vector nodes)))
        entries (keep (fn [node]
                        (when-let [entry (project-node node)]
                          [entry (or (:interaction/path node)
                                     (get-in node [:op/meta :interaction/path]))]))
                      nodes)
        ids (into #{} (map (comp :node-id first)) entries)
        by-parent (reduce (fn [index [entry path]]
                            (let [parent (->> path
                                              (map :node-id)
                                              (remove #{(:node-id entry)})
                                              (filter ids)
                                              last)]
                              (update index parent (fnil conj []) entry)))
                          {}
                          entries)]
    (children by-parent nil)))
