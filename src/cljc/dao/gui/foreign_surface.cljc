(ns dao.gui.foreign-surface
  (:require [dao.postgraphics.math :as m]
            [dao.postgraphics.validation :as v]))


(def ^:private non-axis-aligned ::non-axis-aligned)


(defn- axis-aligned?
  "True when a column-major mat4 is a 2D affine transform whose linear part
   is positive diagonal (translation plus positive per-axis scale): every
   axis-aligned rect it places stays axis-aligned. Rotation, reflection, shear,
   and perspective do not."
  [mat]
  (and (m/matrix4-affine? mat)
       (m/approx-zero? (nth mat 1))
       (m/approx-zero? (nth mat 4))
       (> (double (nth mat 0)) v/EPSILON)
       (> (double (nth mat 5)) v/EPSILON)))


(defn- clip-kind
  "Return :axis-aligned when the clip's transform is positive diagonal 2D
   affine, or the non-axis-aligned marker when rotated/sheared/reflected."
  [mat]
  (if (axis-aligned? mat)
    :axis-aligned
    non-axis-aligned))


(defn- placement
  "Resolve a :platform-view region to its axis-aligned layout bounds in
   frame (y-down) coordinates, or an explicit :unsupported reason. A
   host-composited child view only realizes axis-aligned 2D placements:
   world-3d regions, rotated/sheared transforms, and rotated clips are
   refused, never silently degraded."
  [models clips {:keys [rect] :as op}]
  (let [model (peek models)]
    (cond
      (= :world-3d (:region/space op)) {:unsupported :world-3d-space}
      (not (axis-aligned? model)) {:unsupported :non-axis-aligned-transform}
      (some #{non-axis-aligned} clips) {:unsupported :non-axis-aligned-clip}
      (nil? rect) {:unsupported :non-axis-aligned-transform}
      :else {:rect (m/transformed-rect (m/matrix4->affine model) rect)})))


(defn- platform-view-size
  "Comparison keys whose change repositions a platform view; :rect carries
   the origin, so a pure move emits :foreign-surface/resize."
  [surface]
  (select-keys surface [:width :height :scale :rect]))


(defn step
  "Reconciles a complete compiled frame with explicit lifecycle state.
   Feed :runtime-input values into the :foreign-surface runtime source;
   the multiplexer assigns their sequence and time. Start with nil state.

   :platform-view surfaces additionally track their resolved axis-aligned
   layout bounds (:rect, frame coordinates) across frames — carried on
   :foreign-surface/attach and :foreign-surface/resize so the host can
   position the native child view — and unrealizable placements (world-3d
   space, non-axis-aligned transform or clip) emit an explicit
   :foreign-surface/unsupported effect instead of attaching."
  [{:keys [attachments next-gen] :or {attachments {} next-gen 0}} frame]
  (let [walk (reduce
               (fn [{:keys [models] :as acc} op]
                 (case (:op/kind op)
                   :transform/push
                   (update acc :models conj (m/mat4-mul (peek models) (m/op->mat4 op)))
                   :transform/pop
                   (cond-> acc (next models) (update :models pop))
                   :clip/push-rect
                   (update acc :clips conj (clip-kind (peek models)))
                   (:clip/push-rrect :clip/push-path)
                   (update acc :clips conj non-axis-aligned)
                   :clip/pop
                   (cond-> acc (seq (:clips acc)) (update :clips pop))
                   :meta/region
                   (let [id (get-in op [:op/meta :foreign/id])
                         surface (get-in op [:op/meta :foreign/surface])]
                     (if (and id surface)
                       (if (= :platform-view (:mode surface))
                         (let [{:keys [rect unsupported]} (placement models (:clips acc) op)]
                           (if unsupported
                             (update acc :unsupported conj {:foreign/id id :reason unsupported})
                             (let [[_ _ width height] rect]
                               (if (and (number? width) (pos? width)
                                        (number? height) (pos? height))
                                 (update acc :surfaces conj
                                         [id (assoc surface :width width :height height :rect rect)])
                                 acc))))
                         (let [{:keys [width height]} (:local-size op)
                               [_ _ width height] (or (:rect op) [0 0 width height])]
                           (if (and (number? width) (pos? width)
                                    (number? height) (pos? height))
                             (update acc :surfaces conj
                                     [id (assoc surface :width width :height height)])
                             acc)))
                       acc))
                   acc))
               {:models [(m/identity-mat4)] :clips [] :surfaces [] :unsupported []}
               frame)
        surfaces (:surfaces walk)
        desired (into {} surfaces)
        _ (when-not (= (count desired) (count surfaces))
            (throw (ex-info "Duplicate foreign surface ID in frame" {:surfaces (mapv first surfaces)})))
        config #(select-keys % [:mode :target/kind :config])
        retiring (->> (keys attachments)
                      (filter #(or (not (contains? desired %))
                                   (not= (config (attachments %)) (config (desired %)))))
                      (sort-by pr-str))
        emit (fn [result effect-kind input-kind id data]
               (let [data (assoc data :foreign/id id)]
                 (cond-> (update result :effects conj (assoc data :effect/kind effect-kind))
                   input-kind (update :runtime-input conj
                                      (assoc (select-keys data [:foreign/id :attachment/gen])
                                             :input/kind input-kind)))))
        result (reduce (fn [result id]
                         (emit result :foreign-surface/detach :foreign-surface/detached
                               id (select-keys (attachments id) [:attachment/gen])))
                       {:state {:attachments (apply dissoc attachments retiring) :next-gen next-gen}
                        :effects [] :runtime-input []}
                       retiring)
        result (reduce (fn [result [id surface]]
                         (let [previous (get-in result [:state :attachments id])
                               size #(if (= :platform-view (:mode %))
                                       (platform-view-size %)
                                       (select-keys % [:width :height :scale]))]
                           (cond
                             (nil? previous)
                             (let [gen (inc (get-in result [:state :next-gen]))
                                   attachment (assoc surface :attachment/gen gen)]
                               (-> result
                                   (assoc-in [:state :next-gen] gen)
                                   (assoc-in [:state :attachments id] attachment)
                                   (emit :foreign-surface/attach :foreign-surface/attached id attachment)))

                             (not= (size previous) (size surface))
                             (let [dimensions (size surface)]
                               (-> result
                                   (update-in [:state :attachments id] merge dimensions)
                                   (emit :foreign-surface/resize nil id
                                         (assoc dimensions :attachment/gen (:attachment/gen previous)))))

                             :else result)))
                       result surfaces)]
    (cond-> result
      (seq (:unsupported walk))
      (update :effects into
              (map (fn [{:keys [foreign/id reason]}]
                     (cond-> {:effect/kind :foreign-surface/unsupported
                              :foreign/id id :reason reason}
                       (get-in attachments [id :attachment/gen])
                       (assoc :attachment/gen (get-in attachments [id :attachment/gen])))))
              (:unsupported walk)))))
