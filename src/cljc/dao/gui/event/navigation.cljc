(ns dao.gui.event.navigation
  (:require [dao.gui.event.fault :as fault]
            [dao.gui.event.geom :as geom]
            [dao.gui.event.keyboard :as keyboard]
            [dao.gui.event.policies :as policies]
            [dao.gui.event.trace :as trace]))


(def ^:private directions
  {:left [-1 0], :right [1 0], :up [0 1], :down [0 -1]})


(defn- floor
  [x]
  #?(:cljd (.floorToDouble (double x))
     :jolt (let [l (long x)] (double (if (< x l) (dec l) l)))
     :clj (Math/floor x)
     :cljs (js/Math.floor x)))


(defn- directional-score
  [[x y] [dx dy] {:keys [center]}]
  (let [[cx cy] center
        vx (- cx x)
        vy (- cy y)
        dot (+ (* vx dx) (* vy dy))
        cross (abs (- (* vx dy) (* vy dx)))]
    (when (and (pos? dot) (<= cross dot))
      (let [scaled (* 1000 (+ (geom/sqrt (+ (* vx vx) (* vy vy)))
                              (* 0.5 cross)))
            lower (floor scaled)
            fraction (- scaled lower)]
        (if (or (> fraction 0.5)
                (and (= fraction 0.5) (== 1 (rem lower 2))))
          (inc lower)
          lower)))))


(defn- navigate
  [{:keys [state outputs] :as result} runtime-seq direction]
  (let [all-nodes (policies/eligible-focus-nodes state)
        trap (policies/active-trap state)
        current-id (get-in state [:focus :node-id])
        current (first (filter #(= current-id (:node-id %)) all-nodes))
        ;; Resolve the focused node's scope/cycle context from geometry metadata
        ;; even when it is no longer traversal-eligible (e.g. it became disabled
        ;; between frames), so Tab cannot escape its active scope.
        focused-meta (when (and (some? current-id) (nil? current))
                       (or (when-let [region (policies/node-region state current-id)]
                             (policies/region-meta state region))
                           (get-in state [:geometry :node-metas current-id])))
        focused-rec (or current
                        (when (some? focused-meta)
                          {:node-id current-id,
                           :path (vec (or (policies/node-path state current-id) [])),
                           :meta focused-meta}))
        cycle-root (when (nil? trap) (policies/innermost-cycle-root state focused-rec))
        active-cycle (or trap cycle-root)
        active-scope (when (nil? active-cycle)
                       (if (some? current)
                         (:scope current)
                         (:focus/scope focused-meta)))
        ;; Step 4: filter the shared candidate set to the active modal trap,
        ;; cycle root, or active :focus/scope BEFORE sorting/scoring for Tab,
        ;; Shift-Tab, and spatial directional navigation.
        nodes (cond
                active-cycle
                (filterv #(policies/node-in-trap? state % active-cycle) all-nodes)

                (or (some? current) (some? focused-meta))
                (filterv #(= active-scope (:scope %)) all-nodes)

                :else
                all-nodes)
        current-in-scope (first (filter #(= current-id (:node-id %)) nodes))
        target (if-let [axis (directions direction)]
                 (when (:center current-in-scope)
                   (->> nodes
                        (keep (fn [candidate]
                                (when (and (:center candidate)
                                           (not= current-id (:node-id candidate)))
                                  (when-some [score (directional-score
                                                      (:center current-in-scope) axis candidate)]
                                    [score (policies/focus-order candidate) candidate]))))
                        (sort-by (juxt first second) trace/edn-compare)
                        first
                        last))
                 (if (and (nil? current-in-scope) (some :default? nodes))
                   (policies/select-initial-focus nodes)
                   (let [ordered (sort-by policies/focus-order trace/edn-compare nodes)
                         ordered (if (= :previous direction) (reverse ordered) ordered)
                         current? #(= current-id (:node-id %))
                         remaining (remove current? (drop-while (complement current?) ordered))]
                     (first (or (seq remaining) ordered)))))
        node-id (:node-id target)]
    (if (and (some? node-id) (not= current-id node-id))
      (let [[state effects] (keyboard/set-focus state runtime-seq
                                                {:focus/id node-id, :node-id node-id})]
        {:state state, :outputs (into outputs effects)})
      result)))


(def ^:private arrow-directions
  {:arrow-left :left, :arrow-right :right, :arrow-up :up, :arrow-down :down,
   :ArrowLeft :left, :ArrowRight :right, :ArrowUp :up, :ArrowDown :down})


(def ^:private shift-codes
  #{:shift :shift-left :shift-right :Shift :ShiftLeft :ShiftRight})


(defn step-keyboard
  [state runtime-input]
  (let [kb-result (keyboard/step-keyboard state runtime-input
                                          {:defer-down-dispatches? true})
        result (select-keys kb-result [:state :outputs])]
    (if (:intercepted? kb-result)
      result
      (let [event (when (= :down (:event/phase (:keyboard-event kb-result)))
                    (:keyboard-event kb-result))]
        (if-not event
          result
          (let [obscured? (boolean (:focused-obscured? kb-result))
                ;; Step 5: evaluate :focus/consumes-keys & focus-scoped InputMap/ActionMap
                ;; using this packet's validated focus target (nil when :focus-id is nil).
                claim (policies/resolve-keyboard-policy (:state result)
                                                        event
                                                        (:node-id event))
                with-kb-dispatches
                (fn [res]
                  (if (or obscured? (nil? (:focus-id event)))
                    res
                    (update res :outputs into
                            (keyboard/keyboard-dispatches (:state res) event))))]
            (cond
              (and (:claimed? claim) (= :input-map (:source claim)))
              ;; Action binding won: emit action dispatches ONLY (preserving the
              ;; raw keyboard observation in :outputs, without duplicating editing
              ;; subscriber dispatch).
              (let [dispatches (policies/action-dispatches (:state result) event claim)]
                (update result :outputs into dispatches))

              (:claimed? claim)
              ;; Claimed by focused node's :focus/consumes-keys — deliver focused
              ;; keyboard subscriber dispatch and suppress Step 6 navigation.
              (with-kb-dispatches result)

              :else
              ;; Step 6: unclaimed — deliver focused keyboard subscriber dispatch,
              ;; then perform default Tab / spatial navigation.
              (let [result (with-kb-dispatches result)
                    code (get-in event [:key :code])
                    modifiers (:modifiers event)
                    shift? (contains? modifiers :shift)
                    direction (when-not (some #{:control :alt :meta} modifiers)
                                (cond
                                  (#{:tab :Tab} code) (if shift? :previous :next)
                                  (not shift?) (arrow-directions code)))]
                (if direction
                  (let [held (get-in result [:state :keys-down])
                        ;; These keys still have physical releases pending after the move.
                        retained? #(or (= code %) (and shift? (shift-codes %)))
                        cancellable (assoc-in result [:state :keys-down] (filterv (complement retained?) held))
                        moved (navigate cancellable (:runtime/seq runtime-input) direction)]
                    (if (= moved cancellable)
                      result
                      (assoc-in moved [:state :keys-down] (filterv retained? held))))
                  result)))))))))


(def ^:private dpad-directions
  {:dpad-left :left, :dpad-right :right, :dpad-up :up, :dpad-down :down})


(defn- gamepad-direction
  [{:keys [event/type control value pressed?]} deadzone]
  (case type
    :button (when pressed? (dpad-directions control))
    :axis (when (and (not (zero? value)) (>= (abs value) deadzone))
            (case control
              :left-x (if (neg? value) :left :right)
              :left-y (if (neg? value) :up :down)
              nil))
    nil))


(defn step-gamepad
  [state runtime-input]
  (let [{:keys [generation-id gamepad/id event/type control value pressed? profile-id input-seq time-us]
         :as input} (:runtime/value runtime-input)
        runtime-time-us (:runtime/time-us runtime-input)
        {adopted :state, stale :fault}
        (fault/adopt-or-stale-generation state generation-id)]
    (cond
      (not (and (some? generation-id) (some? id)
                (integer? input-seq) (integer? time-us)
                (case type
                  (:connected :disconnected) true
                  :axis (and (keyword? control) (fault/finite-number? value)
                             (<= -1 value 1))
                  :button (and (keyword? control) (boolean? pressed?)
                               (fault/finite-number? value) (<= 0 value 1))
                  false)))
      {:state state, :outputs [(fault/diagnostic :dao.gui.event/malformed-gamepad-event
                                                 :error :malformed-gamepad-event)]}
      stale {:state state, :outputs [stale]}
      :else
      (let [expected (inc (or (:last-gamepad-seq adopted) -1))
            gap? (not= expected input-seq)
            adopted (cond-> (assoc adopted :last-gamepad-seq input-seq)
                      gap? (dissoc :gamepad-held))
            gap-outs (cond-> []
                       gap? (conj (fault/diagnostic :dao.gui.event/input-sequence-gap
                                                    :error :input-sequence-gap
                                                    :expected-seq expected
                                                    :actual-seq input-seq)))]
        (if (and (contains? input :profile-id)
                 (not (contains? (:profiles adopted) profile-id)))
          {:state adopted,
           :outputs (conj gap-outs (fault/diagnostic :dao.gui.event/profile-mismatch
                                                     :error :profile-mismatch
                                                     :profile-id profile-id))}
          (let [profile (get input :profile-id (:latest-profile-id adopted))
                thresholds (get-in adopted [:profiles profile :thresholds])
                deadzone (:gamepad/deadzone thresholds)
                deadzone (if (and (fault/finite-number? deadzone) (<= 0 deadzone 1))
                           deadzone 0.25)
                repeat-us (:gamepad/repeat-us thresholds)
                direction (gamepad-direction input deadzone)
                lane [:gamepad-held id control]
                held (get-in adopted lane)
                fire? (and direction
                           (or (not= direction (:direction held))
                               (and (integer? repeat-us) (pos? repeat-us)
                                    (>= (- runtime-time-us (:time-us held)) repeat-us))))
                state (cond
                        (#{:connected :disconnected} type) (update adopted :gamepad-held dissoc id)
                        fire? (assoc-in adopted lane {:direction direction, :time-us runtime-time-us})
                        (and held (nil? direction)) (update-in adopted [:gamepad-held id] dissoc control)
                        :else adopted)
                event (-> input (dissoc :input/kind) (assoc :event/kind :gamepad))
                intercepted? (policies/focused-path-intercepts?
                               state (get-in state [:focus :node-id]) :gamepad)
                result {:state state, :outputs (conj gap-outs event)}]
            (if (and fire? (not intercepted?))
              (navigate result (:runtime/seq runtime-input) direction)
              result)))))))
