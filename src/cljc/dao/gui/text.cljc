(ns dao.gui.text)


(defn editor-state
  "Initial application-owned editor state. Offsets count Unicode scalars."
  [value]
  {:value value :selection [0 0] :preedit nil :scroll-offset [0 0]
   :undo-stack [] :redo-stack []})


(defn scalars
  "Split a string into Unicode scalar strings on JVM and JavaScript."
  [value]
  (when (some? value)
    #?(:jolt (map str value)
       :default (re-seq #"[\uD800-\uDBFF][\uDC00-\uDFFF]|[\s\S]" value))))


(defn- splice
  [value [a b] insertion]
  (let [chars (vec (scalars value))]
    (str (apply str (subvec chars 0 a)) insertion (apply str (subvec chars b)))))


(defn- replace-range
  [state [a b] insertion]
  (let [value (splice (:value state) [a b] insertion)
        end (+ a (count (scalars insertion)))]
    (cond-> (assoc state :value value :selection [end end] :preedit nil)
      (not= value (:value state))
      (-> (update :undo-stack conj (select-keys state [:value :selection]))
          (assoc :redo-stack [])))))


(defn- history
  [state from to]
  (if-let [entry (peek (get state from))]
    (-> state
        (update from pop)
        (update to conj (select-keys state [:value :selection]))
        (merge entry)
        (assoc :preedit nil))
    state))


(defn caret-rect
  "Return local caret geometry from a shape result, including its height."
  [shape offset]
  (get (:carets shape) offset))


(defn hit-test
  "Pick the closest line, then the closest caret on that line."
  [shape [x y]]
  (->> (:carets shape)
       (sort-by (fn [[offset [cx cy _ h]]]
                  [(max 0 (- cy y) (- y (+ cy h)))
                   (abs (- x cx)) offset]))
       ffirst))


(defn ime-rect-request
  "Build the event subscription command with a host-space caret rectangle."
  [focus-id rect]
  {:subscription/op :ime/set-rect :focus/id focus-id :rect rect})


(defn- committed-offset
  [state offset]
  (if-let [{[start end] :range :keys [text]} (:preedit state)]
    (let [display-end (+ start (count (scalars text)))]
      (cond
        (<= offset start) offset
        (< offset display-end) start
        :else (+ end (- offset display-end))))
    offset))


(defn step
  "Consume a routed GUI event and return {:state ... :effects [...]}. The
   caller owns the state keyed by :gui/id and executes clipboard effects.
   Feed clipboard read results back as :text-commit through the focus router.
   For pointer selection, register a raw :pointer subscription and supply
   the current :shape and :origin from the editor's :text/geometry.
   For axis-aligned regions, supply :bounds from presented geometry or
   :region-origin [x y] when the router omits :local-position.
   :single-line? comes from the editor region's :text/single-line?."
  [state event {:keys [shape origin bounds region-origin single-line?] :or {origin [0 0]}}]
  (let [{:keys [event/kind event/phase text selection modifiers local-position]} event
        phase (or phase (:phase event))
        [anchor focus] (:selection state)
        [a b :as range] (vec (sort [anchor focus]))
        code (get-in event [:key :code])
        shortcut? (some #{:ctrl :control :meta} modifiers)
        shift? (contains? modifiers :shift)
        insert (fn [s] (if single-line? (apply str (remove #{"\r" "\n"} (scalars s))) s))
        move (fn [offset]
               (assoc state :selection [(if shift? anchor offset) offset] :preedit nil))
        vertical (fn [direction]
                   (if-let [[x y _ height] (caret-rect shape focus)]
                     (move (or (hit-test shape [x (+ y (* (+ 0.5 direction) height))]) focus))
                     state))
        clipboard (fn [operation]
                    {:effect/kind operation :focus-id (:focus-id event)})
        result
        (case kind
          :ime-preedit
          (assoc state :preedit
                 (when (and (not= phase :cancel) (seq text))
                   {:text (insert text) :range (or (get-in state [:preedit :range]) range)
                    :selection selection}))
          :text-commit
          (replace-range state (or (get-in state [:preedit :range]) range) (insert text))
          :pointer
          (let [pointer-id (get-in event [:pointer :id])
                active? (and (some? pointer-id) (= pointer-id (:selection-pointer state)))
                offset (when (and shape (or (= phase :down) active?))
                         (let [local (if local-position
                                       [(:x local-position) (:y local-position)]
                                       (when-let [[x y] (or region-origin
                                                            (when bounds [(:x bounds) (:y bounds)]))]
                                         (let [sample (last (filter #(#{:actual :coalesced} (:sample/kind %))
                                                                    (:samples event)))]
                                           (when-let [position (or (:position sample) (:position event))]
                                             [(- (:x position) x) (- (:y position) y)]))))]
                           (when local
                             (some->> (hit-test shape (mapv - local origin))
                                      (committed-offset state)))))]
            (cond
              (= phase :down)
              (if (some? offset)
                (assoc state :selection [offset offset] :preedit nil :selection-pointer pointer-id)
                state)
              (and active? (= phase :cancel)) (dissoc state :selection-pointer)
              (and active? (= phase :up))
              (cond-> (dissoc state :selection-pointer)
                (some? offset) (assoc :selection [anchor offset]))
              (and active? (= phase :move) (some? offset))
              (assoc state :selection [anchor offset])
              :else state))
          :keyboard
          (if (= :down phase)
            (cond
              (and shortcut? (#{:KeyA :key-a :a} code)) (assoc state :selection [0 (count (scalars (:value state)))] :preedit nil)
              (and shortcut? (#{:KeyZ :key-z :z} code) (not shift?)) (history state :undo-stack :redo-stack)
              (and shortcut? (#{:KeyY :key-y :y :KeyZ :key-z :z} code)) (history state :redo-stack :undo-stack)
              (and shortcut? (#{:KeyV :key-v :v} code)) [state [(clipboard :dao.gui/clipboard-read)]]
              (and shortcut? (#{:KeyC :key-c :c :KeyX :key-x :x} code) (< a b))
              [(if (#{:KeyX :key-x :x} code) (replace-range state range "") state)
               [(assoc (clipboard :dao.gui/clipboard-write)
                       :text (apply str (subvec (vec (scalars (:value state))) a b)))]]
              (:preedit state) state
              (#{:Enter :enter} code) (if single-line? state (replace-range state range "\n"))
              (#{:ArrowLeft :arrow-left} code) (move (if (and (< a b) (not shift?)) a (max 0 (dec focus))))
              (#{:ArrowRight :arrow-right} code) (move (if (and (< a b) (not shift?)) b (min (count (scalars (:value state))) (inc focus))))
              (#{:ArrowUp :arrow-up} code) (vertical 1)
              (#{:ArrowDown :arrow-down} code) (vertical -1)
              (#{:Home :home} code) (move 0)
              (#{:End :end} code) (move (count (scalars (:value state))))
              (#{:Backspace :backspace} code) (replace-range state [(if (= a b) (max 0 (dec a)) a) b] "")
              (#{:Delete :delete} code) (replace-range state [a (if (= a b) (min (count (scalars (:value state))) (inc b)) b)] "")
              :else state)
            state)
          state)]
    (if (vector? result)
      {:state (first result) :effects (second result)}
      {:state result :effects []})))


(defn display
  [state]
  (if-let [{:keys [range text selection]} (:preedit state)]
    (let [start (first range)
          length (count (scalars text))]
      {:value (splice (:value state) range text)
       :selection (mapv #(+ start (min length %))
                        [(:start selection 0) (+ (:start selection 0) (:length selection 0))])
       :composition [start (+ start length)]})
    (select-keys state [:value :selection])))
