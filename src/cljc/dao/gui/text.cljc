(ns dao.gui.text)


(defn editor-state
  "Initial application-owned editor state. Offsets count Unicode scalars."
  [value]
  {:value value :selection [0 0] :preedit nil :scroll-offset [0 0]
   :undo-stack [] :redo-stack []})


(defn scalars
  "Split a string into Unicode scalar strings."
  [value]
  (when (some? value)
    #?(:cljd (map (fn [rune] (String.fromCharCode rune))
                  (iterator-seq (.-iterator (.-runes ^String value))))
       :jolt (map str value)
       :cljs (seq (js/Array.from value))
       :clj (map (fn [code-point] (String. (Character/toChars code-point)))
                 (.toArray (.codePoints ^String value))))))


(defn- splice
  [chars [a b] insertion]
  (str (apply str (subvec chars 0 a)) insertion (apply str (subvec chars b))))


(defn- snapshot
  [state offset]
  (assoc (select-keys state [:value :selection]) :invalidated-from offset))


(defn- first-difference
  [before after]
  (when (not= before after)
    (count (take-while true? (map = (scalars before) (scalars after))))))


(defn- preedit-invalidation
  [state next-state]
  (let [before (:preedit state)
        after (:preedit next-state)]
    (when (not= before after)
      ;; A preedit keeps its original replacement range for its entire lifetime.
      (let [[start end] (or (:range before) (:range after))
            original (fn [] (apply str (take (- end start)
                                            (drop start (scalars (:value state))))))]
        (when-let [offset (first-difference (if before (:text before) (original))
                                            (if after (:text after) (original)))]
          (+ start offset))))))


(defn- result
  [before after effects offset]
  (let [provisional (preedit-invalidation before after)
        earliest (if (and (some? offset) (some? provisional))
                   (min offset provisional)
                   (or offset provisional))]
    (cond-> {:state after :effects effects}
      (some? earliest) (assoc :invalidated-from earliest))))


(defn- single-line-text
  [text single-line?]
  (if single-line?
    (apply str (remove #{"\r" "\n"} (scalars text)))
    text))


(defn- document-insertion
  [policy proposal value]
  (let [{:keys [range text]} proposal
        [a b] range]
    (cond
      (nil? policy) text
      (fn? policy)
      (let [decision (policy (assoc (select-keys proposal [:range :text :origin]) :value value))]
        (cond
          (true? decision) text
          (string? decision) decision))
      :else
      (case (:kind policy)
        :digits-only (when (every? #{"0" "1" "2" "3" "4" "5" "6" "7" "8" "9"} (scalars text))
                       text)
        :max-length (when (<= (+ (- (count (scalars value)) (- b a))
                                  (count (scalars text)))
                               (:max policy))
                      text)
        :allowed-chars (let [chars (set (if (string? (:chars policy))
                                         (scalars (:chars policy))
                                         (:chars policy)))]
                         (when (every? chars (scalars text)) text))
        nil))))


(defn- edit-group
  [origin selection range removed text]
  (let [[a b] range]
    (when (and (apply = selection)
               (not-any? #{"\r" "\n"} (concat (scalars text) (scalars removed))))
      (case origin
        :typing (when (and (= a b) (seq text)) :typing)
        (:backspace :delete-forward) (when (and (< a b) (empty? text)) origin)
        nil))))


(defn- commit-edit
  [state {:keys [range origin text effect] :as proposal}
   {:keys [document-filter single-line?]}]
  (let [text (single-line-text (or text "") single-line?)
        insertion (document-insertion document-filter (assoc proposal :text text) (:value state))
        base (cond-> state (= origin :paste) (dissoc :clipboard-pending?))]
    (if (nil? insertion)
      (result state base [] nil)
      (let [[a b] range
            insertion (single-line-text insertion single-line?)
            chars (vec (scalars (:value state)))
            removed (apply str (subvec chars a b))
            value (splice chars range insertion)
            end (+ a (count (scalars insertion)))
            group (edit-group origin (:selection state) range removed insertion)
            previous-caret (if (= origin :backspace) b a)
            coalesce? (and group (= {:origin group :caret previous-caret} (:undo-group state))
                           (seq (:undo-stack state)))
            difference (first-difference removed insertion)
            record? (or (some? difference) (= origin :ime))
            offset (when record? (+ a (or difference 0)))
            next-state (assoc base :value value :selection [end end] :preedit nil)
            next-state (cond-> next-state
                         (and record? coalesce?)
                         (update :undo-stack
                                 (fn [stack]
                                   (let [entry (peek stack)]
                                     (conj (pop stack)
                                           (update entry :invalidated-from min offset)))))
                         (and record? (not coalesce?))
                         (update :undo-stack conj (snapshot state offset))
                         record? (assoc :redo-stack [])
                         (and record? group) (assoc :undo-group {:origin group :caret end})
                         (nil? group) (dissoc :undo-group))]
        (result state next-state (if effect [effect] []) offset)))))


(defn- history
  [state from to]
  (let [base (dissoc state :undo-group)]
    (if-let [entry (peek (get base from))]
      (let [offset (or (:invalidated-from entry)
                       (first-difference (:value state) (:value entry)))
            next-state (-> base
                           (update from pop)
                           (update to conj (snapshot state offset))
                           (merge (select-keys entry [:value :selection]))
                           (assoc :preedit nil))]
        (result state next-state [] offset))
      (result state base [] nil))))


(defn- filtered-selection
  [state selection policy]
  (let [accepted
        (cond
          (nil? policy) selection
          (fn? policy)
          (let [decision (policy {:value (:value state)
                                  :selection (:selection state)
                                  :proposed-selection selection})]
            (if (true? decision) selection decision))
          (= :protected-range (:kind policy))
          (let [[start end] (:range policy)]
            (when-not (some #(and (<= start %) (< % end)) selection)
              selection)))]
    (when (and (vector? accepted)
               (= 2 (count accepted)))
      (let [size (count (scalars (:value state)))]
        (when (every? #(and (integer? %) (<= 0 % size)) accepted)
          accepted)))))


(defn- navigate
  [state selection policy]
  (if-let [accepted (filtered-selection state selection policy)]
    (-> state
        (assoc :selection accepted :preedit nil)
        (dissoc :undo-group))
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
  "Consume a routed GUI event and return {:state ... :effects [...]} with
   :invalidated-from on text changes. Offsets are Unicode scalar positions.
   The caller owns editor state and executes clipboard effects. Mark clipboard
   read results with :origin :paste on the returned :text-commit. An untagged
   commit after a clipboard read request is also treated as paste.

   Pass filters in the step options. :document-filter accepts :digits-only
   (ASCII digits), :max-length (resulting scalar count), or :allowed-chars
   (replacement scalars) policy maps with a :kind. An admitted pure function
   receives {:value :range :text :origin} and returns true to accept, a string
   to replace the proposed text, or nil/false to reject.
   :navigation-filter accepts {:kind :protected-range :range [start end]}
   (blocks either endpoint in [start,end)), or a pure function receiving
   {:value :selection :proposed-selection} and returning true, an adjusted
   [anchor focus], or nil/false. Filter definitions are invocation-local.

   For pointer selection, register a raw :pointer subscription and supply
   :shape and :origin from :text/geometry. Supply :bounds or :region-origin
   when the router omits :local-position. :single-line? comes from the region."
  [state event {:keys [shape origin bounds region-origin single-line? navigation-filter]
                :or {origin [0 0]}
                :as options}]
  (let [{:keys [event/kind event/phase text selection modifiers local-position]} event
        phase (or phase (:phase event))
        [anchor focus] (:selection state)
        [a b :as range] [(min anchor focus) (max anchor focus)]
        code (get-in event [:key :code])
        shortcut? (some #{:ctrl :control :meta} modifiers)
        shift? (contains? modifiers :shift)
        size #(count (scalars (:value state)))
        done #(result state % [] nil)
        edit (fn [origin range text effect]
               (commit-edit state {:origin origin :range range :text text :effect effect} options))
        select #(navigate state % navigation-filter)
        move (fn [offset] (done (select [(if shift? anchor offset) offset])))
        vertical (fn [direction]
                   (if-let [[x y _ height] (caret-rect shape focus)]
                     (move (or (hit-test shape [x (+ y (* (+ 0.5 direction) height))]) focus))
                     (done state)))
        clipboard (fn [operation]
                    {:effect/kind operation :focus-id (:focus-id event)})]
    (if (or (= kind :focus-lost)
            (and (= phase :cancel) (= :focus-lost (:reason event))))
      (done (-> state (assoc :preedit nil)
                (dissoc :undo-group :selection-pointer :clipboard-pending?)))
      (case kind
        :ime-preedit
        (done (assoc state :preedit
                     (when (and (not= phase :cancel) (seq text))
                       {:text (single-line-text text single-line?)
                        :range (or (get-in state [:preedit :range]) range)
                        :selection selection})))
        (:text-commit :paste :ime-commit)
        (let [edit-origin (or (:origin event)
                              (cond
                                (= kind :paste) :paste
                                (= kind :ime-commit) :ime
                                (:clipboard-pending? state) :paste
                                (:preedit state) :ime
                                :else :typing))]
          (edit edit-origin (if (= edit-origin :ime)
                              (or (get-in state [:preedit :range]) range)
                              range)
                text nil))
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
          (done
           (cond
             (and (= phase :down) (some? offset))
             (assoc (select [offset offset]) :selection-pointer pointer-id)
             (and active? (= phase :cancel)) (dissoc state :selection-pointer)
             (and active? (= phase :up))
             (dissoc (if (some? offset) (select [anchor offset]) state) :selection-pointer)
             (and active? (= phase :move) (some? offset)) (select [anchor offset])
             :else state)))
        :keyboard
        (if (= :down phase)
          (cond
            (and shortcut? (#{:KeyA :key-a :a} code)) (done (select [0 (size)]))
            (and shortcut? (#{:KeyZ :key-z :z} code) (not shift?)) (history state :undo-stack :redo-stack)
            (and shortcut? (#{:KeyY :key-y :y :KeyZ :key-z :z} code)) (history state :redo-stack :undo-stack)
            (and shortcut? (#{:KeyV :key-v :v} code))
            (result state (assoc state :clipboard-pending? true) [(clipboard :dao.gui/clipboard-read)] nil)
            (and shortcut? (#{:KeyC :key-c :c :KeyX :key-x :x} code) (< a b))
            (let [effect (assoc (clipboard :dao.gui/clipboard-write)
                                :text (apply str (subvec (vec (scalars (:value state))) a b)))]
              (if (#{:KeyX :key-x :x} code)
                (edit :cut range "" effect)
                (result state state [effect] nil)))
            (:preedit state) (done state)
            (#{:Enter :enter} code) (if single-line? (done state) (edit :newline range "\n" nil))
            (#{:ArrowLeft :arrow-left} code) (move (if (and (< a b) (not shift?)) a (max 0 (dec focus))))
            (#{:ArrowRight :arrow-right} code) (move (if (and (< a b) (not shift?)) b (min (size) (inc focus))))
            (#{:ArrowUp :arrow-up} code) (vertical 1)
            (#{:ArrowDown :arrow-down} code) (vertical -1)
            (#{:Home :home} code) (move 0)
            (#{:End :end} code) (move (size))
            (#{:Backspace :backspace} code) (edit :backspace [(if (= a b) (max 0 (dec a)) a) b] "" nil)
            (#{:Delete :delete} code) (edit :delete-forward [a (if (= a b) (min (size) (inc b)) b)] "" nil)
            :else (done state))
          (done state))
        (done state)))))


(defn display
  [state]
  (if-let [{:keys [range text selection]} (:preedit state)]
    (let [start (first range)
          length (count (scalars text))]
      {:value (splice (vec (scalars (:value state))) range text)
       :selection (mapv #(+ start (min length %))
                        [(:start selection 0) (+ (:start selection 0) (:length selection 0))])
       :composition [start (+ start length)]})
    (select-keys state [:value :selection])))
