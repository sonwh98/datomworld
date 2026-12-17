(ns yang.postgraphics.interaction
  "Candidate geometry only. Presentation confirmation belongs to the driver.")


(defn- intersect
  [[x y w h] [a b c d]]
  (let [l (max x a) t (max y b) r (min (+ x w) (+ a c)) bottom (min (+ y h) (+ b d))]
    (when (and (< l r) (< t bottom)) [l t (- r l) (- bottom t)])))


(defn- region
  [height top? z {:keys [node occurrence offset clips]}]
  (let [[dx dy] offset
        [a b w h] (:rect node)
        x (+ a dx) y (+ b dy)
        meta (:op/meta node)
        visible (reduce #(when %1 (intersect %1 %2)) [x y w h] clips)
        cart (fn [[l t width size]] [l (if top? (- height t size) t) width size])]
    (when visible
      (let [[l t] (cart [x y w h])]
        {:node-id (or (:node-id meta) (:id node)) :op/meta meta :occurrence occurrence
         :interaction/path (:interaction/path meta [meta]) :touch-action (:touch-action meta :auto)
         :regions [{:bounds (cart visible) :effective-z z :local-size [w h] :shape [:rect [0 0 w h]]
                    :quad [[l t] [(+ l w) t] [(+ l w) (+ t h)] [l (+ t h)]]
                    :inverse-affine [1 0 0 (if top? -1 1) (- x) (if top? (- height y) (- y))]}]}))))


(defn candidate
  [world {:keys [selection occurrences]}]
  (let [{:keys [origin extent]} (:space world)]
    (cond
      (not (and (:attempt-id selection) (get-in selection [:effective-view :pose])
                (= (:world-addr selection) (:dao.postgraphics/world world))
                (= (:profile selection) (:dao.postgraphics/profile world))))
      {:status :refused :reason :selection-mismatch}
      (some #(or (:unsupported %) (and (= :meta/region (get-in % [:node :op/kind]))
                                       (not= 4 (count (get-in % [:node :rect]))))) occurrences)
      {:status :refused :reason :geometry-coverage}
      :else
      {:status :ok :selection selection :attempt-id (:attempt-id selection)
       :generation (:generation selection) :coordinate-space-id (:coordinate-space-id selection)
       :nodes (into [] (keep-indexed (fn [i o]
                                       (when (= :meta/region (get-in o [:node :op/kind]))
                                         (region (second extent) (= :top-left origin) i o))))
                    occurrences)})))
