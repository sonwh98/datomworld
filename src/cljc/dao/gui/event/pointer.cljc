;; Pointer packet lifecycle, capture, gesture arenas, recognizer machine
;; stepping, arena resolution, and subscriber dispatch. Everything here is
;; a pure function of the interpreter value and canonical input data.
;; v2 additions: v6 affine/3D-projected hit testing with exact local
;; positions, hover-path tracking with synthetic :pointer/enter and
;; :pointer/leave transitions and cursor-request effects, and normalized
;; :wheel routing over declarative :scroll/can-scroll metadata.
;; Specification: docs/design/dao.gui.event.md sections Normalized Pointer
;; Packets, Frame And Input Causality, Hit Testing And Capture,
;; Multi-Pointer Joining, Gesture Arena, Gesture Output, Subscriber Model,
;; Timers; docs/design/dao.gui.event.v2.md sections 2 and 3.
(ns dao.gui.event.pointer
  (:require [dao.gui.event.decl :as decl]
            [dao.gui.event.fault :as fault]
            [dao.gui.event.foreign :as foreign]
            [dao.gui.event.geom :as geom]
            [dao.gui.event.hit :as hit]
            [dao.gui.event.policies :as policies]
            [dao.gui.event.recognizer :as recognizer]
            [dao.gui.event.trace :as trace]
            [dao.gui.event.xr :as xr]))


(declare revive-deferred
         capture-in-arena
         create-arena
         merge-arenas
         step-one-candidate*
         remove-contact
         gesture-event
         raw-pointer-event
         forward-pointer)


(def window-capacity 32)


;; ---------------------------------------------------------------------------
;; Accumulator
;; ---------------------------------------------------------------------------

(defn- acc-new
  [state]
  {:state state, :effects [], :traces [], :events [], :diagnostics []})


(defn- acc-outputs
  "Effects, then traces, then each event followed by its dispatches, then
  diagnostics."
  [{:keys [effects traces events diagnostics]}]
  (vec (concat effects traces events diagnostics)))


(defn- acc-event
  "Append one event followed by its fan-out dispatches."
  [acc subscriptions event]
  (let [dispatches (keep (fn [sub]
                           (when (cond (= :pointer (:event-kind sub))
                                       (and (:raw? sub)
                                            (= :pointer (:event/kind event))
                                            (= (:node-id sub) (:node-id event)))
                                       (= :wheel (:event-kind sub))
                                       (and (= :wheel (:event/kind event))
                                            (= (:node-id sub) (:node-id event)))
                                       :else
                                       (and (= :gesture (:event/kind event))
                                            (= (:node-id sub) (:node-id event))
                                            (= (:event-kind sub)
                                               (:gesture/kind event))
                                            (or (nil? (:gesture/phases sub))
                                                (contains? (:gesture/phases sub)
                                                           (:phase event)))))
                             {:dispatch/kind :dao.gui.event/subscriber,
                              :subscription/id (:subscription/id sub),
                              :subscriber/id (:subscriber/id sub),
                              :node-id (:node-id sub),
                              :event-kind (:event-kind sub),
                              :event event}))
                         subscriptions)]
    (update acc :events into (concat [event] dispatches))))


(defn- live-subscriptions
  "Current registrations in registration order, evaluated against the
  live registry (hover, enter/leave, and wheel dispatch are not arena
  snapshots)."
  [state]
  (vec (map (fn [id] (get-in state [:subscriptions id]))
            (:subscription-order state))))


;; ---------------------------------------------------------------------------
;; Candidate and arena construction
;; ---------------------------------------------------------------------------

(defn- make-candidate
  [path-index decl-index path-entry profile]
  (let [decl (nth (:recognizers path-entry) decl-index)
        machine (:machine decl)
        required (recognizer/required-capabilities machine)
        capabilities (set (get profile :capabilities))
        dormant? (boolean (some (fn [cap] (not (contains? capabilities cap)))
                                required))]
    {:candidate-id [(:node-id path-entry) (:recognizer/id decl)],
     :node-id (:node-id path-entry),
     :recognizer-id (:recognizer/id decl),
     :gesture/kind (:gesture/kind decl),
     :machine machine,
     :config (:config decl {}),
     :arena-decl (:arena decl {}),
     :path-index path-index,
     :decl-index decl-index,
     :decision :possible,
     :accepted? false,
     :dormant? dormant?,
     :machine-state (recognizer/initial-state machine (:config decl {})),
     :windows {:motion []},
     :timer-seqs {},
     :active-timers {},
     :last-payload nil,
     :emitted-start? false}))


(defn- candidates-from-path
  [path omit-ids profile]
  (into {}
        (comp (map-indexed (fn [i entry]
                             (keep-indexed (fn [j decl]
                                             (let [id [(:node-id entry)
                                                       (:recognizer/id decl)]]
                                               (when-not (contains? omit-ids id)
                                                 [i j])))
                                           (:recognizers entry))))
              cat
              (map (fn [[i j]]
                     (let [candidate (make-candidate i j (nth path i) profile)]
                       [(:candidate-id candidate) candidate]))))
        path))


(defn- candidate-declaration-order
  "Candidate ids in path order then declaration order, omitting ids."
  [path omit-ids]
  (into []
        (comp (map-indexed (fn [_i entry]
                             (keep-indexed (fn [_j decl]
                                             (let [id [(:node-id entry)
                                                       (:recognizer/id decl)]]
                                               (when-not (contains? omit-ids id)
                                                 id)))
                                           (:recognizers entry))))
              cat)
        path))


(defn- candidate-rank
  "Greater priority, then greater path index, then earlier declaration
  index, then stable EDN order of the recognizer id."
  [candidate]
  [(- (get-in candidate [:arena-decl :priority] 0)) (- (:path-index candidate))
   (:decl-index candidate) (:recognizer-id candidate)])


(defn- by-rank
  [candidates]
  (vec (sort-by candidate-rank trace/edn-compare candidates)))


(defn- snapshot-subscriptions
  "Matching registrations at arena creation: gesture interests for nodes on
  the captured path, raw pointer interests for the terminal target node."
  [state path hit-node-id]
  (let [path-nodes (set (map :node-id path))]
    (vec (filter (fn [sub]
                   (if (= :pointer (:event-kind sub))
                     (and (:raw? sub) (= hit-node-id (:node-id sub)))
                     (contains? path-nodes (:node-id sub))))
                 (map (fn [id] (get-in state [:subscriptions id]))
                      (:subscription-order state))))))


;; ---------------------------------------------------------------------------
;; Hit testing
;; ---------------------------------------------------------------------------

(defn- hit-info
  "One hit result: the region plus the exact local-space position, or nil
  when the region maps no local coordinates at that point."
  [region x y]
  {:region region,
   :local (hit/apply-local (:local-map region) x y)})


(defn- pointer-inert?
  [{:keys [node-id recognizers-by-node] :op/keys [meta]}]
  (and (contains? meta :interactive-events)
       (empty? (disj (:interactive-events meta) :focus))
       (empty? (:recognizers meta))
       (empty? (get recognizers-by-node node-id))
       (nil? (:foreign/id meta))
       (nil? (:gui/cursor meta))
       (nil? (:scroll/can-scroll meta))
       (empty? (:event/intercept meta))
       (not (:focus/trap? meta))))


(defn- hit-region
  "Topmost region containing the point, with its exact local position, or
  nil, or ::ambiguous when two regions share the greatest effective paint
  order. Broad-phase AABB first, then the region's exact containment
  (local extent through :inv-affine / homography, or the screen quad)."
  [regions x y]
  (when (and (number? x) (number? y))
    (let [hits (vec (filter (fn [region]
                              (and (not (pointer-inert? region))
                                   (hit/region-contains? region (double x) (double y))))
                            regions))]
      (cond (empty? hits) nil
            (= 1 (count hits)) (hit-info (first hits) x y)
            :else (let [top (apply max (map :paint-order hits))
                        tops (filter (fn [region] (= (:paint-order region) top))
                                     hits)]
                    (if (= 1 (count tops))
                      (hit-info (first tops) x y)
                      ::ambiguous))))))


;; ---------------------------------------------------------------------------
;; Windows and contacts
;; ---------------------------------------------------------------------------

(defn- recognition-samples
  "Only :actual and :coalesced samples may update contacts, recognizer
  windows, velocity, payloads, or arena decisions. Predicted samples are
  dispatchable for rendering feedback but never affect recognition."
  [packet]
  (filter (fn [sample] (contains? #{:actual :coalesced} (:sample/kind sample)))
          (:samples packet)))


(defn- final-sample
  "The packet's current value: the last actual or coalesced sample, with a
  defensive fallback to the last sample for a malformed packet carrying no
  recognition samples."
  [packet]
  (or (last (recognition-samples packet)) (peek (vec (:samples packet)))))


(defn- push-window-entries
  "For each coalesced or actual sample: temporarily replace the pointer's
  position, push one centroid entry, prune by velocity window and
  capacity."
  [window contacts pointer-id samples window-us]
  (reduce (fn [window sample]
            (let [temp (assoc-in contacts
                                 [pointer-id :position]
                                 (:position sample))
                  entry {:time-us (:time-us sample),
                         :position (geom/centroid temp),
                         :pointer-ids (geom/contact-ids temp)}
                  latest (:time-us sample)
                  pruned (filter (fn [e] (>= (:time-us e) (- latest window-us)))
                                 window)]
              (vec (take-last window-capacity (conj (vec pruned) entry)))))
          (vec window)
          samples))


(defn- window-of
  [candidate]
  (get-in candidate [:windows :motion]))


(defn- assoc-window
  [candidate window]
  (assoc-in candidate [:windows :motion] window))


;; ---------------------------------------------------------------------------
;; Machine stepping
;; ---------------------------------------------------------------------------

(defn- ctx-for
  [arena candidate packet machine-input time-us]
  {:contacts (:contacts arena),
   :sample (final-sample packet),
   ;; recognition-visible samples only: predicted samples never reach a
   ;; machine through the context
   :samples (vec (recognition-samples packet)),
   :pointer (:pointer packet),
   :input machine-input,
   :packet packet,
   :time-us time-us,
   :config (:config candidate),
   :profile (:profile arena),
   :window (get-in candidate [:windows :motion]),
   :coordinate-space {:id (:coordinate-space-id arena),
                      :viewport (:viewport arena)}})


(defn- apply-timer-effect
  [state arena candidate effect time-us]
  (case (first effect)
    :timer/start
    (let [[_op timer-id duration-us] effect
          ;; a restart first cancels the scheduled prior incarnation of
          ;; the same timer id, then starts the next sequence
          prior (get-in candidate [:active-timers timer-id])
          prior-tkey (when prior
                       (fault/timer-key (:generation-id arena)
                                        (:coordinate-space-id arena)
                                        (:arena-id arena)
                                        (:recognizer-id candidate)
                                        timer-id
                                        (:timer-seq prior)))
          prior-scheduled?
          (and prior-tkey
               (= :scheduled (get-in state [:timers prior-tkey :status])))
          [state-after-prior cancel-output]
          (if prior-scheduled?
            (let [[timers cancel] (fault/cancel-timer (:timers state)
                                                      prior-tkey)]
              [(assoc state :timers timers) cancel])
            [state nil])
          timer-seq (inc (get-in candidate [:timer-seqs timer-id] 0))
          tkey (fault/timer-key (:generation-id arena)
                                (:coordinate-space-id arena)
                                (:arena-id arena)
                                (:recognizer-id candidate)
                                timer-id
                                timer-seq)
          deadline (+ time-us duration-us)
          start-output (assoc (fault/timer-request tkey :start)
                              :deadline-us deadline)]
      {:state (assoc-in state-after-prior
                        [:timers tkey]
                        {:status :scheduled, :deadline-us deadline}),
       :candidate (-> candidate
                      (assoc-in [:timer-seqs timer-id] timer-seq)
                      (assoc-in [:active-timers timer-id]
                                {:timer-seq timer-seq})),
       :effects (vec (keep identity [cancel-output start-output]))})
    :timer/cancel (let [timer-id (first (rest effect))
                        active (get-in candidate [:active-timers timer-id])]
                    (if (nil? active)
                      {:state state, :candidate candidate, :effects []}
                      (let [tkey (fault/timer-key (:generation-id arena)
                                                  (:coordinate-space-id arena)
                                                  (:arena-id arena)
                                                  (:recognizer-id candidate)
                                                  timer-id
                                                  (:timer-seq active))
                            [timers cancel-output]
                            (fault/cancel-timer (:timers state) tkey)]
                        {:state (assoc state :timers timers),
                         :candidate
                         (update candidate :active-timers dissoc timer-id),
                         :effects (vec (keep identity [cancel-output]))})))
    ;; unknown effects are ignored defensively; machines are validated
    {:state state, :candidate candidate, :effects []}))


(defn- step-one-candidate
  "Deliver one machine input to one candidate. Returns the accumulator."
  [acc arena candidate machine-input packet time-us]
  (let [ctx (ctx-for arena candidate packet machine-input time-us)
        result (recognizer/step (:machine candidate)
                                ctx
                                machine-input
                                (:machine-state candidate)
                                (:config candidate))]
    (if (:fault? result)
      (-> acc
          (update :state
                  assoc-in
                  [:arenas (:arena-id arena) :candidates
                   (:candidate-id candidate) :decision]
                  :rejected)
          (update :diagnostics
                  conj
                  (fault/diagnostic :dao.gui.event/recognizer-fault
                                    :error (:fault-reason result :machine-fault)
                                    :arena-id (:arena-id arena)
                                    :recognizer/id (:recognizer-id candidate)
                                    :node-id (:node-id candidate))))
      (let [previous (::proposed candidate)
            ;; multiple machine inputs may arrive within one runtime input
            ;; (down/up followed by contacts-changed); a hold never erases
            ;; an earlier accept or reject proposal
            decision (if (= :hold (:decision result))
                       (:decision previous :hold)
                       (:decision result))
            emissions (concat (:emissions previous) (:emissions result))
            ;; emissions of an already-accepted continuous candidate are
            ;; committed output, not a proposal held for arena resolution
            already-accepted? (:accepted? candidate)
            committed-emissions (if already-accepted? (:emissions result) [])
            candidate'
            (assoc candidate
                   :machine-state (:state result)
                   :last-payload (or (:payload (last (:emissions result)))
                                     (:last-payload candidate))
                   :emitted-start? (boolean (or (:emitted-start? candidate)
                                                (some (fn [e]
                                                        (contains? #{:start :update
                                                                     :end :cancel}
                                                                   (:phase e)))
                                                      (:emissions result))))
                   ::proposed (if already-accepted?
                                {:decision decision, :emissions []}
                                {:decision decision, :emissions emissions}))
            timer-accumulator
            (reduce (fn [{:keys [state candidate effects]} effect]
                      (let [applied (apply-timer-effect state
                                                        arena
                                                        candidate
                                                        effect
                                                        time-us)]
                        {:state (:state applied),
                         :candidate (:candidate applied),
                         :effects (concat effects (:effects applied))}))
                    {:state (:state acc), :candidate candidate', :effects []}
                    (:effects result))
            updated-acc (-> acc
                            (assoc :state (:state timer-accumulator))
                            (update :effects into (:effects timer-accumulator))
                            (update-in [:state :arenas (:arena-id arena)
                                        :candidates (:candidate-id candidate)]
                                       merge
                                       (dissoc (:candidate timer-accumulator)
                                               ::proposed)
                                       {::proposed (::proposed candidate')}))]
        (if (seq committed-emissions)
          (reduce (fn [acc emission]
                    (acc-event acc
                               (:subscriptions arena)
                               (gesture-event arena
                                              candidate
                                              (:phase emission)
                                              (:payload emission)
                                              (or (:position emission)
                                                  (get-in candidate
                                                          [:last-payload
                                                           :position]))
                                              time-us
                                              packet
                                              (:pointer-ids arena))))
                  updated-acc
                  committed-emissions)
          updated-acc)))))


(defn- live-candidates
  [arena]
  (filter (fn [candidate]
            (and (not (:dormant? candidate))
                 (or (contains? #{:possible :held} (:decision candidate))
                     (:accepted? candidate))))
          (map (fn [id] (get-in arena [:candidates id])) (:candidate-order arena))))


(defn- step-arena-candidates
  "Deliver one machine input to every live candidate of the arena in
  declaration order."
  [acc arena-id machine-input packet time-us]
  (let [arena (get-in (:state acc) [:arenas arena-id])]
    (reduce (fn [acc candidate]
              (let [arena (get-in (:state acc) [:arenas arena-id])]
                (step-one-candidate acc
                                    arena
                                    candidate
                                    machine-input
                                    packet
                                    time-us)))
            acc
            (live-candidates arena))))


(defn- current-arena
  [acc arena-id]
  (get-in (:state acc) [:arenas arena-id]))


;; ---------------------------------------------------------------------------
;; Arena resolution
;; ---------------------------------------------------------------------------

(defn- gesture-event
  [arena candidate phase payload position time-us packet _pointer-ids]
  (merge {:event/kind :gesture,
          :gesture/id [(:arena-id arena) (:recognizer-id candidate)],
          :gesture/kind (:gesture/kind candidate),
          :phase phase,
          :node-id (:node-id candidate),
          :recognizer/id (:recognizer-id candidate),
          :arena-id (:arena-id arena),
          :generation-id (:generation-id arena),
          :origin-frame-id (:frame-id arena),
          :observed-frame-id (:frame-id packet),
          :coordinate-space-id (:coordinate-space-id arena),
          :time-us time-us,
          :pointer-ids (set (:participant-ids arena)),
          :position position,
          :payload (recognizer/project-payload (:gesture/kind candidate) payload)}
         (when (or (= :xr (get-in packet [:pointer :type]))
                   (= :xr-tracking-lost (:reason packet)))
           (select-keys packet [:local-position :hit/distance-m :reason]))))


(defn- decision-trace
  [arena candidate decision cause]
  {:event/kind :dao.gui.event/arena-decision,
   :arena-id (:arena-id arena),
   :candidate-id (:candidate-id candidate),
   :decision decision,
   :cause cause})


(defn- cancel-candidate-timers
  [acc arena candidate]
  (reduce (fn [{:keys [state effects]} [timer-id active]]
            (let [tkey (fault/timer-key (:generation-id arena)
                                        (:coordinate-space-id arena)
                                        (:arena-id arena)
                                        (:recognizer-id candidate)
                                        timer-id
                                        (:timer-seq active))
                  [timers cancel-output] (fault/cancel-timer (:timers state)
                                                             tkey)]
              {:state (assoc state :timers timers),
               :effects (concat effects (keep identity [cancel-output]))}))
          {:state (:state acc), :effects []}
          (:active-timers candidate)))


(defn- cancel-loser
  "A losing accepted continuous candidate emits exactly one semantic
  :cancel with its last payload plus reason; a losing possible candidate
  simply rejects."
  [acc arena candidate cause time-us packet]
  (let [arena-id (:arena-id arena)
        acc (update acc
                    :state
                    assoc-in
                    [:arenas arena-id :candidates (:candidate-id candidate)
                     :decision]
                    :rejected)
        ;; deliver the arena lifecycle input
        acc (step-one-candidate (update acc
                                        :state
                                        assoc-in
                                        [:arenas arena-id :candidates
                                         (:candidate-id candidate) :accepted?]
                                        false)
                                (current-arena acc arena-id)
                                (get-in (:state acc)
                                        [:arenas arena-id :candidates
                                         (:candidate-id candidate)])
                                {:machine/input :arena/cancelled, :cause cause}
                                packet
                                time-us)
        acc (let [canceled (get-in (:state acc)
                                   [:arenas arena-id :candidates
                                    (:candidate-id candidate)])
                  timers (cancel-candidate-timers acc arena canceled)]
              (-> acc
                  (assoc :state (:state timers))
                  (update :effects into (:effects timers))
                  (update :state
                          update-in
                          [:arenas arena-id :candidates
                           (:candidate-id candidate)]
                          dissoc
                          ::proposed)))
        acc (update acc
                    :traces
                    conj
                    (decision-trace arena candidate :cancelled cause))
        cancelled (get-in (:state acc)
                          [:arenas arena-id :candidates
                           (:candidate-id candidate)])]
    ;; an accepted continuous gesture that already emitted its terminal
    ;; :end has exactly one terminal phase: a later arena cancellation
    ;; emits no second semantic event
    (if (and (:emitted-start? cancelled)
             (not (contains? #{:ended :rejected}
                             (:machine/state (:machine-state cancelled)))))
      (let [payload (assoc (or (:last-payload candidate) {}) :reason cause)
            event (gesture-event arena
                                 candidate
                                 :cancel
                                 payload
                                 (get-in candidate [:last-payload :position])
                                 time-us
                                 packet
                                 (:pointer-ids arena))]
        (acc-event acc (:subscriptions arena) event))
      acc)))


(defn- commit-winner
  "Commit an accepted candidate's held emissions as semantic events. The
  arena's :winner is maintained by the resolver, not here: a cooperative
  resolution commits several winners."
  [acc arena candidate emissions time-us packet]
  (let [arena-id (:arena-id arena)
        events (map (fn [{:keys [phase payload position]}]
                      (gesture-event arena
                                     candidate
                                     phase
                                     payload
                                     position
                                     time-us
                                     packet
                                     (:pointer-ids arena)))
                    emissions)]
    (as-> acc acc'
          (reduce (fn [acc event] (acc-event acc (:subscriptions arena) event))
                  acc'
                  events)
          (update acc'
                  :traces
                  into
                  (map (fn [_e]
                         (decision-trace arena candidate :accepted :arena-winner))
                       events))
          (update acc' :state assoc-in [:arenas arena-id :status] :accepted)
          (update acc'
                  :state
                  update-in
                  [:arenas arena-id :candidates (:candidate-id candidate)]
                  (fn [c]
                    (-> c
                        (assoc :decision :accepted
                               :accepted? true
                               ::proposed nil)
                        (assoc :last-payload (or (:payload (last emissions))
                                                 (:last-payload c)))
                        (assoc :emitted-start? (boolean (some (fn [e]
                                                                (contains?
                                                                  #{:start :update
                                                                    :end :cancel}
                                                                  (:phase e)))
                                                              emissions)))))))))


(defn- tap-alternative-viable?
  [arena winner]
  (let [n (get-in winner [:machine-state :completed-count] 0)
        contacts (get-in winner [:config :contacts])]
    (boolean (some (fn [candidate]
                     (and (not= (:candidate-id candidate)
                                (:candidate-id winner))
                          (= (:node-id candidate) (:node-id winner))
                          (= :tap (:gesture/kind candidate))
                          (= :dao.gui.event/tap (:machine candidate))
                          (= (get-in candidate [:config :contacts]) contacts)
                          (> (get-in candidate [:config :count] 1) n)
                          (contains? #{:possible :held} (:decision candidate))))
                   (vals (:candidates arena))))))


(defn- resolve-arena
  "Apply proposed decisions, choose winners, handle cooperative groups,
  tap deferral and revival, and detect arena end."
  [acc arena-id time-us packet]
  (let [arena (current-arena acc arena-id)
        candidates (vals (:candidates arena))
        ;; 1. proposed rejects
        acc (reduce (fn [acc candidate]
                      (if (= :reject (get-in candidate [::proposed :decision]))
                        (-> acc
                            (update :state
                                    assoc-in
                                    [:arenas arena-id :candidates
                                     (:candidate-id candidate) :decision]
                                    :rejected)
                            (update :state
                                    update-in
                                    [:arenas arena-id :candidates
                                     (:candidate-id candidate)]
                                    dissoc
                                    ::proposed)
                            (update :traces
                                    conj
                                    (decision-trace arena
                                                    candidate
                                                    :rejected
                                                    :machine-reject)))
                        acc))
                    acc
                    candidates)
        ;; 2. accepters, in deterministic candidate rank order: host map
        ;; iteration never participates
        accepters
        (by-rank (keep (fn [id]
                         (let [candidate (get-in (current-arena acc arena-id)
                                                 [:candidates id])]
                           (when (= :accept
                                    (get-in candidate [::proposed :decision]))
                             candidate)))
                       (:candidate-order (current-arena acc arena-id))))
        arena-candidates (fn [acc]
                           (map (fn [id]
                                  (get-in (current-arena acc arena-id)
                                          [:candidates id]))
                                (:candidate-order (current-arena acc arena-id))))
        ;; losing or previously accepted candidates that cannot coexist
        ;; with the winners: an accepted candidate survives only by being a
        ;; winner or by sharing the winners' non-nil coexistence group
        cancel-not-winner
        (fn [acc winner-ids coexistent-group]
          (reduce (fn [acc candidate]
                    (if (and (:accepted? candidate)
                             (not (contains? winner-ids
                                             (:candidate-id candidate)))
                             (not (and (some? coexistent-group)
                                       (= :cooperative
                                          (get-in candidate
                                                  [:arena-decl :mode]))
                                       (= coexistent-group
                                          (get-in candidate
                                                  [:arena-decl
                                                   :coexistence/group])))))
                      (cancel-loser acc
                                    (current-arena acc arena-id)
                                    candidate
                                    :arena-lost
                                    time-us
                                    packet)
                      acc))
                  acc
                  (arena-candidates acc)))
        reject-loser (fn [acc loser]
                       (-> acc
                           (update :state
                                   assoc-in
                                   [:arenas arena-id :candidates
                                    (:candidate-id loser) :decision]
                                   :rejected)
                           (update :state
                                   update-in
                                   [:arenas arena-id :candidates
                                    (:candidate-id loser)]
                                   dissoc
                                   ::proposed)
                           (update :traces
                                   conj
                                   (decision-trace (current-arena acc arena-id)
                                                   loser
                                                   :rejected
                                                   :arena-lost))))
        acc
        (if (empty? accepters)
          acc
          (let [existing-exclusive-winner
                (some (fn [candidate]
                        (when (and (:accepted? candidate)
                                   (= :exclusive
                                      (get-in candidate
                                              [:arena-decl :mode]
                                              :exclusive)))
                          candidate))
                      (arena-candidates acc))]
            (if (some? existing-exclusive-winner)
              ;; an already-accepted exclusive winner admits no later
              ;; winner
              (reduce (fn [acc loser]
                        (if (:accepted? loser)
                          (cancel-loser acc
                                        (current-arena acc arena-id)
                                        loser
                                        :arena-lost
                                        time-us
                                        packet)
                          (reject-loser acc loser)))
                      acc
                      accepters)
              (let [top (first accepters)
                    top-exclusive?
                    (= :exclusive
                       (get-in top [:arena-decl :mode] :exclusive))
                    winners (if top-exclusive?
                              [top]
                              (let [group (get-in top
                                                  [:arena-decl
                                                   :coexistence/group])]
                                ;; cooperative accepters win together
                                ;; only within the same non-nil
                                ;; coexistence group
                                (if (nil? group)
                                  [top]
                                  (filter (fn [c]
                                            (= group
                                               (get-in c
                                                       [:arena-decl
                                                        :coexistence/group])))
                                          accepters))))
                    winner-ids (set (map :candidate-id winners))
                    winners-group (when-not top-exclusive?
                                    (get-in top
                                            [:arena-decl :coexistence/group]))
                    losers (remove (fn [c]
                                     (contains? winner-ids (:candidate-id c)))
                                   accepters)
                    defer? (and top-exclusive?
                                (= :tap (:gesture/kind top))
                                (tap-alternative-viable?
                                  (current-arena acc arena-id)
                                  top))
                    after-losers (reduce (fn [acc loser]
                                           (if (:accepted? loser)
                                             (cancel-loser
                                               acc
                                               (current-arena acc arena-id)
                                               loser
                                               :arena-lost
                                               time-us
                                               packet)
                                             (reject-loser acc loser)))
                                         acc
                                         losers)
                    acc (cancel-not-winner after-losers
                                           winner-ids
                                           winners-group)]
                (if defer?
                  (let [proposed (get-in (current-arena acc arena-id)
                                         [:candidates (:candidate-id top)
                                          ::proposed])]
                    (-> acc
                        (update :state
                                assoc-in
                                [:arenas arena-id :candidates
                                 (:candidate-id top) :decision]
                                :held)
                        (update :state
                                update-in
                                [:arenas arena-id :candidates
                                 (:candidate-id top)]
                                dissoc
                                ::proposed)
                        (update :state
                                update-in
                                [:arenas arena-id :deferred-accepts]
                                assoc
                                (:candidate-id top)
                                {:emissions (:emissions proposed),
                                 :time-us time-us})))
                  (let [committed (reduce (fn [acc winner]
                                            (commit-winner
                                              acc
                                              (current-arena acc arena-id)
                                              winner
                                              (get-in winner
                                                      [::proposed :emissions])
                                              time-us
                                              packet))
                                          acc
                                          winners)]
                    (update committed
                            :state
                            assoc-in
                            [:arenas arena-id :winner]
                            (:candidate-id (first winners)))))))))
        ;; 3. revive deferred taps when no viable higher-count alternative
        ;;    remains
        acc (revive-deferred acc arena-id time-us packet)
        arena (current-arena acc arena-id)
        ended? (and arena
                    (empty? (:pointer-ids arena))
                    (every? (fn [candidate]
                              (or (= :rejected (:decision candidate))
                                  (and (:accepted? candidate)
                                       (contains? #{:ended :rejected}
                                                  (:machine/state
                                                    (:machine-state
                                                      candidate))))))
                            (vals (:candidates arena))))]
    (if ended?
      (update acc
              :state
              (fn [state]
                (-> state
                    (update :arenas dissoc arena-id)
                    (update :pointers
                            (fn [pointers]
                              (into {}
                                    (filter (fn [[_id pointer]]
                                              (not= arena-id
                                                    (:arena-id pointer))))
                                    pointers))))))
      acc)))


(defn- revive-deferred
  "Revive deferred tap accepts whose higher-count alternatives are gone.
  The greatest completed count accepts first; rank breaks ties. One
  deferred accept commits per resolution step."
  [acc arena-id _time-us packet]
  (let [arena (current-arena acc arena-id)
        deferred (:deferred-accepts arena)]
    (if (empty? deferred)
      acc
      (let [candidates (:candidates arena)
            entries (sort-by (fn [[candidate-id _record]]
                               (let [candidate (get candidates candidate-id)]
                                 [(- (get-in candidate
                                             [:machine-state :completed-count]
                                             0)) (:path-index candidate 0)
                                  (:decl-index candidate 0)
                                  (:recognizer-id candidate)]))
                             trace/edn-compare
                             deferred)
            blockers-gone?
            (fn [candidate-id n]
              (not (some (fn [c]
                           (and (not= (:candidate-id c) candidate-id)
                                (= (:node-id c) (first candidate-id))
                                (= :tap (:gesture/kind c))
                                (> (get-in c [:config :count] 1) n)
                                (contains? #{:possible :held} (:decision c))))
                         (vals candidates))))
            revivable (keep (fn [[candidate-id record]]
                              (let [candidate (get candidates candidate-id)]
                                (when (and (some? candidate)
                                           (= :held (:decision candidate))
                                           (blockers-gone? candidate-id
                                                           (get-in
                                                             candidate
                                                             [:machine-state
                                                              :completed-count]
                                                             0)))
                                  [candidate-id record])))
                            entries)]
        (if (empty? revivable)
          acc
          (let [[candidate-id record] (first revivable)
                candidate (get candidates candidate-id)]
            (-> acc
                (update :state
                        update-in
                        [:arenas arena-id :deferred-accepts]
                        dissoc
                        candidate-id)
                (as-> revived
                  (commit-winner revived
                                 (current-arena revived arena-id)
                                 (assoc candidate :decision :possible)
                                 (:emissions record)
                                 (:time-us record)
                                 packet)
                  (update revived
                          :state
                          assoc-in
                          [:arenas arena-id :winner]
                          candidate-id)))))))))


;; ---------------------------------------------------------------------------
;; Arena cancellation
;; ---------------------------------------------------------------------------

(defn- cancel-arenas*
  "Cancel the named arenas and their captured pointers into output buckets."
  [state reason arena-ids packet]
  (let [time-us (or (:runtime/time-us packet) (:last-runtime-time-us state) 0)
        cancel-one
        (fn [acc arena-id]
          (let [arena (get-in (:state acc) [:arenas arena-id])]
            (if (nil? arena)
              acc
              (let [live (filter (fn [c]
                                   (or (:accepted? c)
                                       (contains? #{:possible :held}
                                                  (:decision c))))
                                 (map (:candidates arena) (:candidate-order arena)))
                    after-cancels (reduce (fn [acc candidate]
                                            (cancel-loser
                                              acc
                                              (current-arena acc arena-id)
                                              candidate
                                              reason
                                              time-us
                                              packet))
                                          acc
                                          live)]
                (update after-cancels
                        :state
                        (fn [state]
                          (-> state
                              (update :arenas dissoc arena-id)
                              (update :pointers
                                      (fn [pointers]
                                        (into {}
                                              (filter (fn [[_id pointer]]
                                                        (not= arena-id
                                                              (:arena-id
                                                                pointer))))
                                              pointers))))))))))]
    (reduce cancel-one (acc-new state) (trace/edn-sort arena-ids))))


(defn cancel-arenas
  "Cancel the named arenas and their captured pointers. Returns [state outputs]."
  [state reason arena-ids packet]
  (let [acc (cancel-arenas* state reason arena-ids packet)]
    [(:state acc) (acc-outputs acc)]))


(defn cancel-all-arenas
  "Cancel every arena and pointer record for reset, space change, input
  loss, teardown, or input-sequence gaps. Returns [state outputs]."
  ([state reason] (cancel-all-arenas state reason nil))
  ([state reason packet]
   (let [[cancelled-state outputs]
         (cancel-arenas state reason (set (keys (:arenas state))) packet)]
     [(assoc cancelled-state :pointers {}) outputs])))


(defn- origin-invalidation-reason
  "Check whether one origin target (arena initial target or one participating
  contact's own capture origin) is invalidated by the active modal trap or
  capture-phase :event/intercept policy."
  [state trap origin-id origin-path]
  (when (some? origin-id)
    (let [current-region (policies/node-region state origin-id)
          effective-path (or (:interaction/path current-region) origin-path [])
          effective-meta (if current-region
                           (policies/region-meta state current-region)
                           (or (get-in state [:geometry :node-metas origin-id]) {}))]
      (cond
        (and (some? trap)
             (not (policies/node-in-trap? state origin-id effective-path effective-meta trap)))
        :focus-trap

        (or (and current-region
                 (policies/region-intercepts? state current-region :pointer))
            (policies/path-intercepts? state effective-path :pointer)
            (policies/path-intercepts? state origin-path :pointer))
        :intercepted

        :else nil))))


(defn- capture-invalidation-reason
  "Determine whether an active arena is invalidated because its initial target,
  any participating contact's own origin target, or any contact's current hit
  is excluded by the active modal trap or blocked by :event/intercept.
  Returns a reason keyword (:focus-trap or :intercepted), or nil."
  [state arena]
  (let [trap (policies/active-trap state)
        regions (get-in state [:geometry :regions])
        pids (trace/edn-sort (:pointer-ids arena))]
    (or (origin-invalidation-reason state trap (:hit-node-id arena) (:path arena))
        (some (fn [pid]
                (when-let [ptr (get-in state [:pointers pid])]
                  (or (origin-invalidation-reason state trap (:hit-node-id ptr) (:path ptr))
                      (when-let [pos (:position ptr)]
                        (let [h (hit-region regions (:x pos) (:y pos))]
                          (when (and (map? h)
                                     (not= (:hit-node-id ptr) (get-in h [:region :node-id]))
                                     (policies/region-intercepts? state (:region h) :pointer))
                            :intercepted))))))
              pids))))


(defn cancel-invalidated-captures
  "Cancel any active pointer/gesture captures whose origin target is now
  outside the active modal trap or blocked by :event/intercept. Never
  silently reassigns capture; emits explicit cancellation transitions
  (timer cancels, arena-decision :cancelled, accepted gesture :cancel,
  raw pointer :cancel, and foreign-surface :cancel where attached).
  Returns [state outputs]."
  [state runtime-seq]
  (let [arena-ids (trace/edn-sort (keys (:arenas state)))
        time-us (or (:last-runtime-time-us state) 0)]
    (reduce
      (fn [[st outs] arena-id]
        (let [arena (get-in st [:arenas arena-id])]
          (if-let [reason (and arena (capture-invalidation-reason st arena))]
            (let [pids (trace/edn-sort (:pointer-ids arena))
                  captured-pointers (mapv #(get-in st [:pointers %]) pids)
                  [st' cancel-outs] (cancel-arenas st reason #{arena-id}
                                                   {:runtime/time-us time-us,
                                                    :reason reason})
                  ;; Also emit explicit raw pointer :cancel events and
                  ;; foreign-surface :cancel effects for each captured contact
                  ;; so raw pointer & foreign subscribers observe teardown.
                  raw-acc (reduce
                            (fn [acc ptr]
                              (if-not ptr
                                acc
                                (let [pos (:position ptr)
                                      cancel-pkt {:input/kind :pointer,
                                                  :phase :cancel,
                                                  :reason reason,
                                                  :generation-id (:generation-id ptr),
                                                  :frame-id (:frame-id ptr),
                                                  :coordinate-space-id (:coordinate-space-id ptr),
                                                  :profile-id (:profile-id ptr),
                                                  :input-seq (:last-input-seq st'),
                                                  :pointer {:id (:pointer/id ptr),
                                                            :type :touch,
                                                            :primary? true,
                                                            :buttons 0,
                                                            :modifiers #{}},
                                                  :samples (if pos
                                                             [{:time-us time-us,
                                                               :position pos,
                                                               :sample/kind :actual}]
                                                             [])}
                                      raw-ev (assoc (raw-pointer-event cancel-pkt ptr arena)
                                                    :reason reason)
                                      freg (:foreign-region ptr)
                                      fid (get-in freg [:op/meta :foreign/id])
                                      attached-freg (when (and freg
                                                               (= (:attachment/gen freg)
                                                                  (get-in (:state acc)
                                                                          [:foreign-attachments fid])))
                                                      freg)]
                                  (-> acc
                                      (forward-pointer attached-freg cancel-pkt)
                                      (acc-event (:subscriptions arena) raw-ev)))))
                            (assoc (acc-new st') :origin/seq runtime-seq)
                            captured-pointers)]
              [(:state raw-acc)
               (-> (vec outs) (into cancel-outs) (into (acc-outputs raw-acc)))])
            [st outs])))
      [state []]
      arena-ids)))


;; ---------------------------------------------------------------------------
;; Pointer record helpers
;; ---------------------------------------------------------------------------

(defn- pointer-record
  [state arena packet region profile-id]
  (cond-> {:pointer/id (get-in packet [:pointer :id]),
           :generation-id (:generation-id packet),
           :frame-id (:frame-id packet),
           :coordinate-space-id (:coordinate-space-id packet),
           :profile-id profile-id,
           :hit-node-id (:node-id region),
           :foreign-region
           (when-some [gen (get-in state [:foreign-attachments
                                          (get-in region [:op/meta :foreign/id])])]
             (assoc region :attachment/gen gen)),
           :path (:interaction/path region),
           :arena-id (:arena-id arena),
           :position (get-in (final-sample packet) [:position]),
           ;; capture-consistent local mapping: moves keep reporting local
           ;; positions in the captured geometry even after the frame changes
           :local-map (:local-map region),
           :v6? (:v6? region)}
    (:ray packet) (assoc :xr/region region)))


(defn- raw-pointer-event
  "Targeted raw pointer output. v1 axis-aligned regions produce the exact
  v1 envelope; regions carrying v6 transformed geometry additionally
  report the root :position and the exact :local-position derived from
  the captured region mapping."
  [packet pointer arena]
  (let [base {:event/kind :pointer,
              :phase (:phase packet),
              :generation-id (:generation-id packet),
              :frame-id (:frame-id packet),
              :coordinate-space-id (:coordinate-space-id packet),
              :profile-id (:profile-id packet),
              :input-seq (:input-seq packet),
              :pointer (:pointer packet),
              :samples (:samples packet),
              :node-id (:hit-node-id pointer),
              :arena-id (:arena-id pointer),
              :arena/status (:status arena),
              :origin-frame-id (:frame-id pointer),
              :target-path (vec (map :node-id (:path pointer)))}]
    (cond
      (= :xr (get-in packet [:pointer :type]))
      (merge base (select-keys packet [:local-position :hit/distance-m :reason])
             {:position (:position (final-sample packet))})
      (not (:v6? pointer)) base
      :else
      (let [position (get-in (final-sample packet) [:position])
            enriched (assoc base :position position)
            local (hit/apply-local (:local-map pointer)
                                   (:x position)
                                   (:y position))]
        (if (some? local) (assoc enriched :local-position local) enriched)))))


(defn- forward-pointer
  [acc region packet]
  (if-let [id (get-in region [:op/meta :foreign/id])]
    (let [local-map (:local-map region)
          samples (mapv (fn [sample]
                          (let [{:keys [x y]} (:position sample)]
                            (assoc sample :position (if (or (:ray packet) (= :xr (get-in packet [:pointer :type])))
                                                      (:position sample)
                                                      (hit/apply-local local-map x y)))))
                        (:samples packet))]
      (if-let [effect (and (every? :position samples)
                           (foreign/effect (:state acc) id (:origin/seq acc)
                                           :foreign-surface/input
                                           {:packet (assoc packet :samples samples)}))]
        (cond-> (update acc :effects conj effect)
          (= :move (:phase packet))
          (update :state foreign/remember effect region
                  (let [{:keys [position time-us]} (final-sample packet)]
                    (assoc packet :position position
                           :time-us time-us
                           :modifiers (get-in packet [:pointer :modifiers] #{})))))
        acc))
    acc))


(defn- fan-raw
  [acc pointer arena packet subscriptions]
  (-> acc
      (forward-pointer (let [region (:foreign-region pointer)
                             id (get-in region [:op/meta :foreign/id])]
                         (when (= (:attachment/gen region)
                                  (get-in acc [:state :foreign-attachments id]))
                           region))
                       packet)
      (acc-event subscriptions (raw-pointer-event packet pointer arena))))


;; ---------------------------------------------------------------------------
;; Packet validation shared by all phases
;; ---------------------------------------------------------------------------

(defn- absorb-outputs
  "Route produced outputs into the accumulator's buckets by discriminator."
  [acc outputs]
  (reduce (fn [acc output]
            (cond (:effect/kind output) (update acc :effects conj output)
                  (:diagnostic/kind output)
                  (update acc :diagnostics conj output)
                  (:event/kind output) (update acc :events conj output)
                  :else (update acc :traces conj output)))
          acc
          outputs))


(defn- validate-packet
  "Generation, coordinate space, and input-sequence validation. Returns
  {:acc ...} on success or {:drop [...]} when the packet is dropped."
  [acc packet]
  (let [{:keys [generation-id coordinate-space-id input-seq]} packet
        state (:state acc)
        {adopted :state, fault :fault}
        (fault/adopt-or-stale-generation state generation-id)]
    (cond (some? fault) {:drop [fault]}
          (not= coordinate-space-id (:active-coordinate-space-id adopted))
          {:drop [(fault/diagnostic :dao.gui.event/coordinate-space-mismatch
                                    :error :coordinate-space-mismatch
                                    :coordinate-space-id
                                    coordinate-space-id)]}
          :else
          (let [expected (:last-input-seq adopted)
                gap? (and (some? expected) (not= input-seq (inc expected)))]
            (if gap?
              (let [[cancelled-state cancel-outputs]
                    (cancel-all-arenas adopted :input-loss)]
                {:acc (-> acc
                          (assoc :state (assoc cancelled-state
                                               :last-input-seq input-seq))
                          (absorb-outputs cancel-outputs)
                          (update :diagnostics
                                  conj
                                  (fault/diagnostic
                                    :dao.gui.event/input-sequence-gap
                                    :error :missing-input-seq
                                    :input-seq input-seq)))})
              {:acc (assoc acc
                           :state (assoc adopted :last-input-seq input-seq))})))))


;; ---------------------------------------------------------------------------
;; Down
;; ---------------------------------------------------------------------------

(defn- add-path-candidates
  "Add a joining down's remaining path candidates to one arena. Candidates
  already present are retained once at their earliest declaration rank and
  identities owned by accepted arenas are omitted; other candidates on the
  new path remain eligible."
  [acc arena-id path owned-ids]
  (let [arena (get-in (:state acc) [:arenas arena-id])
        existing (set (keys (:candidates arena)))
        omit (into existing owned-ids)
        additions (candidates-from-path path omit (:profile arena))
        order-additions (candidate-declaration-order path omit)]
    (if (empty? additions)
      acc
      (-> acc
          (update-in [:state :arenas arena-id :candidates] merge additions)
          (update-in [:state :arenas arena-id :candidate-order]
                     into
                     order-additions)))))


(defn- join-or-create-arena
  "Resolve accepted intersections first, then unresolved joins and merges.
  Returns the accumulator with the pointer captured and machine inputs
  delivered."
  [acc packet region time-us]
  (let [state (:state acc)
        path (:interaction/path region)
        identities (set (candidate-declaration-order path #{}))
        live-arenas (sort (keys (:arenas state)))
        intersecting (fn [arena]
                       (and (every? (fn [id]
                                      (let [contact (get-in state [:pointers id])]
                                        (if (:ray packet)
                                          (and (:xr/region contact)
                                               (= (:node-id region) (:hit-node-id contact))
                                               (= (second id) (:xr/session-epoch packet)))
                                          (nil? (:xr/region contact)))))
                                    (keys (:contacts arena)))
                            (some (fn [candidate]
                                    (contains? identities (:candidate-id candidate)))
                                  (vals (:candidates arena)))))
        accepted-arenas (filter (fn [id]
                                  (let [arena (get-in state [:arenas id])]
                                    (and (= :accepted (:status arena))
                                         (intersecting arena))))
                                live-arenas)
        decl-on-path (fn [candidate]
                       (first (keep (fn [entry]
                                      (some (fn [d]
                                              (when (and (= (:node-id candidate)
                                                            (:node-id entry))
                                                         (= (:recognizer-id
                                                              candidate)
                                                            (:recognizer/id d)))
                                                d))
                                            (:recognizers entry)))
                                    path)))
        accepted-winners (fn [arena]
                           (filter :accepted?
                                   (map (fn [cid] (get-in arena [:candidates cid]))
                                        (:candidate-order arena))))
        ;; an accepted arena is joinable when any accepted winner declares
        ;; :join-after-accept on the new path and its machine admits the
        ;; joining contact
        eligible-accepted
        (filter (fn [id]
                  (let [arena (get-in state [:arenas id])]
                    (boolean (some (fn [winner]
                                     (when-let [d (decl-on-path winner)]
                                       (and (or (decl/join-after-accept d)
                                                (and (contains? #{:left-hand :right-hand}
                                                                (:xr/source-id packet))
                                                     (= :dao.gui.event/transform (:machine winner))))
                                            (recognizer/admits-join?
                                              (:machine winner)
                                              (:machine-state winner)
                                              (:config winner)
                                              (inc (count (:contacts
                                                            arena)))))))
                                   (accepted-winners arena)))))
                accepted-arenas)]
    (if (seq eligible-accepted)
      ;; join the highest-ranked winner, then the oldest arena
      (let [target-id (first (sort-by (fn [id]
                                        (let [arena (get-in state [:arenas id])
                                              ranks (map candidate-rank
                                                         (accepted-winners arena))]
                                          [(or (first (sort trace/edn-compare
                                                            ranks))
                                               [])
                                           ;; oldest arena breaks ties
                                           (:arena-id arena)]))
                                      trace/edn-compare
                                      eligible-accepted))
            acc (capture-in-arena acc packet region target-id time-us :join)]
        acc)
      (let [unresolved (filter (fn [id]
                                 (let [arena (get-in state [:arenas id])]
                                   (and (not= :accepted (:status arena))
                                        (intersecting arena))))
                               live-arenas)
            ;; candidate identities already owned by accepted arenas that
            ;; the new pointer cannot join
            owned (set (mapcat (fn [id]
                                 (keep (fn [[candidate-id candidate]]
                                         (when (:accepted? candidate)
                                           candidate-id))
                                       (get-in state [:arenas id :candidates])))
                               accepted-arenas))]
        (cond
          (empty? unresolved) (create-arena acc packet region time-us owned)
          (= 1 (count unresolved))
          (->
            acc
            (add-path-candidates (first unresolved) path owned)
            (capture-in-arena packet region (first unresolved) time-us :join))
          :else (let [oldest (first unresolved)
                      absorbed (rest unresolved)
                      acc (merge-arenas acc oldest absorbed packet time-us)]
                  (->
                    acc
                    (add-path-candidates oldest path owned)
                    (capture-in-arena packet region oldest time-us :join))))))))


(defn- create-arena
  [acc packet region time-us owned-ids]
  (let [state (:state acc)
        arena-id (:next-arena-id state)
        path (:interaction/path region)
        profile-id (:profile-id packet)
        profile (get-in state [:profiles profile-id])
        candidates (candidates-from-path path owned-ids profile)
        order (candidate-declaration-order path owned-ids)
        viewport (get-in state
                         [:coordinate-spaces (:coordinate-space-id packet)
                          :viewport])
        pointer-id (get-in packet [:pointer :id])
        subscriptions (snapshot-subscriptions state path (:node-id region))
        contacts {pointer-id {:position (get-in (final-sample packet)
                                                [:position]),
                              :down-time-us time-us}}
        arena {:arena-id arena-id,
               :status :open,
               :creation-input-seq (:runtime/seq packet),
               :winner nil,
               :hit-node-id (:node-id region),
               :path path,
               :frame-id (:frame-id packet),
               :coordinate-space-id (:coordinate-space-id packet),
               :profile-id profile-id,
               :profile profile,
               :viewport viewport,
               :generation-id (:generation-id packet),
               :candidates candidates,
               :candidate-order order,
               :pointer-ids #{pointer-id},
               :participant-ids #{pointer-id},
               :contacts contacts,
               :subscriptions subscriptions,
               :deferred-accepts {}}
        acc (-> acc
                (update :state assoc-in [:arenas arena-id] arena)
                (update :state assoc :next-arena-id (inc arena-id))
                (update :state
                        assoc-in
                        [:pointers pointer-id]
                        (pointer-record state arena packet region profile-id)))
        ;; dormant candidates warn once, when installed
        acc (update acc
                    :diagnostics
                    into
                    (keep (fn [candidate]
                            (when (:dormant? candidate)
                              (fault/diagnostic
                                :dao.gui.event/unsupported-capability
                                :warning :dormant-recognizer
                                :node-id (:node-id candidate)
                                :recognizer/id (:recognizer-id candidate))))
                          (vals candidates)))
        acc (step-arena-candidates acc
                                   arena-id
                                   {:machine/input :pointer/down,
                                    :pointer/id pointer-id}
                                   packet
                                   time-us)
        acc (resolve-arena acc arena-id time-us packet)
        arena (current-arena acc arena-id)]
    (if (and arena (contains? (:pointers (:state acc)) pointer-id))
      (fan-raw acc
               (get-in (:state acc) [:pointers pointer-id])
               arena
               packet
               (:subscriptions arena))
      ;; arena ended immediately (fault); pointer record was removed with
      ;; it
      acc)))


(defn- capture-in-arena
  "Capture a new contact into an existing arena: contacts-changed machine
  input before the down tuple."
  [acc packet region arena-id time-us cause]
  (let [pointer-id (get-in packet [:pointer :id])
        state (:state acc)
        arena (get-in state [:arenas arena-id])
        contacts' (assoc (:contacts arena)
                         pointer-id {:position (get-in (final-sample packet)
                                                       [:position]),
                                     :down-time-us time-us})
        pointer-ids' (conj (:pointer-ids arena) pointer-id)
        acc (-> acc
                (update :state assoc-in [:arenas arena-id :contacts] contacts')
                (update :state
                        assoc-in
                        [:arenas arena-id :pointer-ids]
                        pointer-ids')
                (update :state
                        update-in
                        [:arenas arena-id :participant-ids]
                        (fn [ids] (into (or ids #{}) #{pointer-id})))
                (update :state
                        assoc-in
                        [:pointers pointer-id]
                        (pointer-record (:state acc)
                                        (assoc arena :arena-id arena-id)
                                        packet
                                        region
                                        (:profile-id arena))))
        trace-value {:event/kind :dao.gui.event/contacts-changed,
                     :arena-id arena-id,
                     :cause cause,
                     :added-pointer-ids #{pointer-id},
                     :removed-pointer-ids #{},
                     :pointer-ids pointer-ids',
                     :contact-count (count pointer-ids')}
        acc (update acc :traces conj trace-value)
        acc (step-arena-candidates acc
                                   arena-id
                                   {:machine/input :contacts/changed,
                                    :added-pointer-ids #{pointer-id},
                                    :removed-pointer-ids #{},
                                    :pointer-ids pointer-ids',
                                    :contact-count (count pointer-ids')}
                                   packet
                                   time-us)
        acc (step-arena-candidates acc
                                   arena-id
                                   {:machine/input :pointer/down,
                                    :pointer/id pointer-id}
                                   packet
                                   time-us)
        acc (resolve-arena acc arena-id time-us packet)
        arena (current-arena acc arena-id)]
    (if arena
      (fan-raw acc
               (get-in (:state acc) [:pointers pointer-id])
               arena
               packet
               (:subscriptions arena))
      acc)))


(defn- merge-arenas
  "Merge unresolved arenas into the oldest surviving arena."
  [acc surviving-id absorbed-ids packet time-us]
  (let [state (:state acc)
        surviving (get-in state [:arenas surviving-id])
        absorbed (map (fn [id] (get-in state [:arenas id])) absorbed-ids)
        merged-candidates
        (reduce (fn [candidates arena]
                  (reduce (fn [candidates candidate]
                            (if (contains? candidates
                                           (:candidate-id candidate))
                              candidates
                              (assoc candidates
                                     (:candidate-id candidate) candidate)))
                          candidates
                          (vals (:candidates arena))))
                (:candidates surviving)
                absorbed)
        ;; later duplicate candidate instances are dropped with an explicit
        ;; cancelled decision trace
        duplicate-ids (vec (mapcat (fn [arena]
                                     (keep (fn [candidate]
                                             (when (contains?
                                                     (:candidates surviving)
                                                     (:candidate-id candidate))
                                               (:candidate-id candidate)))
                                           (vals (:candidates arena))))
                                   absorbed))
        merged-pointers (reduce (fn [ids arena] (into ids (:pointer-ids arena)))
                                (:pointer-ids surviving)
                                absorbed)
        merged-participants (reduce (fn [ids arena]
                                      (into (or ids #{})
                                            (or (:participant-ids arena)
                                                (:pointer-ids arena))))
                                    (:participant-ids surviving)
                                    absorbed)
        merged-contacts (reduce (fn [contacts arena]
                                  (merge contacts (:contacts arena)))
                                (:contacts surviving)
                                absorbed)
        merged-subs (reduce (fn [subs arena]
                              (into (vec subs)
                                    (remove (fn [sub]
                                              (some
                                                (fn [existing]
                                                  (= (:subscription/id existing)
                                                     (:subscription/id sub)))
                                                subs)))
                                    (:subscriptions arena)))
                            (:subscriptions surviving)
                            absorbed)
        acc (update acc
                    :traces
                    conj
                    {:event/kind :dao.gui.event/arena-merged,
                     :arena-id surviving-id,
                     :merged-arena-ids (vec (sort absorbed-ids)),
                     :pointer-ids merged-pointers,
                     :candidate-ids (vec (map :candidate-id
                                              (vals merged-candidates)))})
        acc (update acc
                    :traces
                    into
                    (map (fn [duplicate-id]
                           {:event/kind :dao.gui.event/arena-decision,
                            :arena-id surviving-id,
                            :candidate-id duplicate-id,
                            :decision :cancelled,
                            :cause :duplicate-merge})
                         duplicate-ids))
        ;; absorbed arenas' timer records: invalidate records of duplicate
        ;; candidates, re-key records of moved ones
        acc
        (reduce
          (fn [acc arena]
            (let [arena-id (:arena-id arena)]
              (as-> acc a
                    ;; pointers retargeted
                    (reduce (fn [acc pointer-id]
                              (update acc
                                      :state
                                      assoc-in
                                      [:pointers pointer-id :arena-id]
                                      surviving-id))
                            a
                            (:pointer-ids arena))
                    ;; timers re-keyed or invalidated: only timers that
                    ;; belong to the absorbed arena move; every other
                    ;; timer in the runtime is untouched
                    (reduce
                      (fn [acc [tkey timer]]
                        (if (not= (:arena-id arena) (tkey 2))
                          acc
                          (if (= :scheduled (:status timer))
                            (let [moved-key (assoc tkey 2 surviving-id)]
                              (->
                                acc
                                (update :state update :timers dissoc tkey)
                                (update :state assoc-in [:timers moved-key] timer)
                                (update :effects
                                        conj
                                        (assoc (fault/timer-request moved-key
                                                                    :start)
                                               :deadline-us (:deadline-us timer)))))
                            (update acc :state update :timers dissoc tkey))))
                      a
                      (:timers (:state a)))
                    (update a :state update :arenas dissoc arena-id))))
          acc
          absorbed)
        acc
        (update
          acc
          :state
          (fn [state]
            (->
              state
              (assoc-in [:arenas surviving-id :candidates] merged-candidates)
              (assoc-in
                [:arenas surviving-id :candidate-order]
                (vec (concat (:candidate-order surviving)
                             (keep
                               (fn [id]
                                 (when-not (contains? (set (:candidate-order
                                                             surviving))
                                                      id)
                                   id))
                               (mapcat (fn [arena]
                                         (vec (filter
                                                (fn [id]
                                                  (contains?
                                                    (set (keys
                                                           merged-candidates))
                                                    id))
                                                (:candidate-order arena))))
                                       absorbed)))))
              (assoc-in [:arenas surviving-id :pointer-ids] merged-pointers)
              (assoc-in [:arenas surviving-id :participant-ids]
                        merged-participants)
              (assoc-in [:arenas surviving-id :contacts] merged-contacts)
              (assoc-in [:arenas surviving-id :subscriptions] merged-subs))))
        ;; contact-change input for the merged set, before the down tuple
        acc (update acc
                    :traces
                    conj
                    {:event/kind :dao.gui.event/contacts-changed,
                     :arena-id surviving-id,
                     :cause :merge,
                     :added-pointer-ids #{},
                     :removed-pointer-ids #{},
                     :pointer-ids merged-pointers,
                     :contact-count (count merged-pointers)})
        acc (step-arena-candidates acc
                                   surviving-id
                                   {:machine/input :contacts/changed,
                                    :added-pointer-ids #{},
                                    :removed-pointer-ids #{},
                                    :pointer-ids merged-pointers,
                                    :contact-count (count merged-pointers)}
                                   packet
                                   time-us)]
    acc))


(defn- process-down
  [acc packet time-us]
  (let [pointer-id (get-in packet [:pointer :id])
        state (:state acc)]
    (if (contains? (:pointers state) pointer-id)
      ;; duplicate down: cancel and remove the existing pointer, drop this
      ;; one
      (let [existing (get-in state [:pointers pointer-id])
            arena-id (:arena-id existing)
            acc
            (if (and (some? arena-id)
                     (contains? (:arenas (:state acc)) arena-id))
              (let [acc (step-one-candidate* acc
                                             arena-id
                                             pointer-id
                                             packet
                                             time-us)
                    ;; remove the contact and deliver the change
                    acc
                    (remove-contact acc arena-id pointer-id packet time-us)]
                acc)
              (update acc :state update :pointers dissoc pointer-id))
            acc (update acc :state update :pointers dissoc pointer-id)
            acc (update acc
                        :diagnostics
                        conj
                        (fault/diagnostic :dao.gui.event/duplicate-pointer-down
                                          :error :duplicate-pointer-down
                                          :pointer-id pointer-id))]
        acc)
      (let [active-frame (get-in (:state acc) [:geometry :active :frame-id])]
        (cond (nil? active-frame) (update acc
                                          :diagnostics
                                          conj
                                          (fault/diagnostic
                                            :dao.gui.event/no-active-frame
                                            :error :no-active-frame
                                            :frame-id (:frame-id packet)))
              (nil? (get-in (:state acc) [:profiles (:profile-id packet)]))
              (update acc
                      :diagnostics
                      conj
                      (fault/diagnostic :dao.gui.event/profile-mismatch
                                        :error :profile-mismatch
                                        :profile-id (:profile-id packet)))
              (not= (:profile-id packet) (get (:state acc) :latest-profile-id))
              (update acc
                      :diagnostics
                      conj
                      (fault/diagnostic :dao.gui.event/profile-mismatch
                                        :error :non-latest-profile
                                        :profile-id (:profile-id packet)))
              (> (:frame-id packet) active-frame)
              (update acc
                      :diagnostics
                      conj
                      (fault/diagnostic :dao.gui.event/future-frame-input
                                        :error :future-frame
                                        :frame-id (:frame-id packet)))
              (< (:frame-id packet) active-frame)
              (update acc
                      :diagnostics
                      conj
                      (fault/diagnostic :dao.gui.event/stale-frame-input
                                        :error :stale-frame
                                        :frame-id (:frame-id packet)))
              :else
              (let [sample (final-sample packet)
                    hit (if (:ray packet)
                          (:xr/hit packet)
                          (hit-region (get-in (:state acc) [:geometry :regions])
                                      (get-in sample [:position :x])
                                      (get-in sample [:position :y])))]
                (cond (= ::ambiguous hit)
                      (update acc
                              :diagnostics
                              conj
                              (fault/diagnostic
                                :dao.gui.event/unsupported-region
                                :error :ambiguous-precedence
                                :frame-id (:frame-id packet)))
                      (or (nil? hit)
                          ;; Step 3: capture-phase :event/intercept blocking
                          (policies/region-intercepts? (:state acc) (:region hit) :pointer)
                          ;; Step 4: restrict new captures to active modal trap scope
                          (when-let [trap (policies/active-trap (:state acc))]
                            (not (policies/node-in-trap? (:state acc) (:region hit) trap))))
                      ;; uncaptured pointer record (miss, intercepted, or outside active trap)
                      (update acc
                              :state
                              assoc-in
                              [:pointers pointer-id]
                              {:pointer/id pointer-id,
                               :generation-id (:generation-id packet),
                               :frame-id (:frame-id packet),
                               :coordinate-space-id (:coordinate-space-id
                                                      packet),
                               :profile-id (:profile-id packet),
                               :hit-node-id nil,
                               :path nil,
                               :arena-id nil,
                               :position (get-in sample [:position]),
                               :local-map nil,
                               :v6? false})
                      :else
                      (join-or-create-arena acc packet (:region hit)
                                            time-us))))))))


(defn- step-one-candidate*
  "Deliver a synthesized pointer cancel for one pointer before removal."
  [acc arena-id pointer-id packet time-us]
  (-> acc
      (step-arena-candidates arena-id
                             {:machine/input :pointer/cancel,
                              :pointer/id pointer-id}
                             packet
                             time-us)
      (as-> a (resolve-arena a arena-id time-us packet))))


(defn- remove-contact
  "Remove a contact after its up/cancel tuple and deliver the
  contacts-changed input to the remaining candidates."
  [acc arena-id pointer-id packet time-us]
  (let [arena (get-in (:state acc) [:arenas arena-id])]
    (if (nil? arena)
      acc
      (let [contacts' (dissoc (:contacts arena) pointer-id)
            pointer-ids' (disj (:pointer-ids arena) pointer-id)
            acc
            (->
              acc
              (update :state assoc-in [:arenas arena-id :contacts] contacts')
              (update :state
                      assoc-in
                      [:arenas arena-id :pointer-ids]
                      pointer-ids')
              (update :traces
                      conj
                      {:event/kind :dao.gui.event/contacts-changed,
                       :arena-id arena-id,
                       :cause :lift,
                       :added-pointer-ids #{},
                       :removed-pointer-ids #{pointer-id},
                       :pointer-ids pointer-ids',
                       :contact-count (count pointer-ids')})
              (step-arena-candidates arena-id
                                     {:machine/input :contacts/changed,
                                      :added-pointer-ids #{},
                                      :removed-pointer-ids #{pointer-id},
                                      :pointer-ids pointer-ids',
                                      :contact-count (count pointer-ids')}
                                     packet
                                     time-us)
              (as-> a (resolve-arena a arena-id time-us packet)))]
        acc))))


;; ---------------------------------------------------------------------------
;; Move, up, cancel, hover
;; ---------------------------------------------------------------------------

(defn- push-samples-into-windows
  "Per-sample window pushes against the temp contact set, for every
  candidate of the arena."
  [acc arena-id pointer-id packet]
  (let [arena (get-in (:state acc) [:arenas arena-id])
        window-us (or (get-in arena [:profile :thresholds :velocity/window-us])
                      100000)]
    (when arena
      (update acc
              :state
              (fn [state]
                (update-in state
                           [:arenas arena-id :candidates]
                           (fn [candidates]
                             (into {}
                                   (map (fn [[id candidate]]
                                          [id
                                           (assoc-window candidate
                                                         (push-window-entries
                                                           (window-of candidate)
                                                           (:contacts arena)
                                                           pointer-id
                                                           (recognition-samples
                                                             packet)
                                                           window-us))])
                                        candidates)))))))))


(defn- process-move
  [acc packet time-us]
  (let [pointer-id (get-in packet [:pointer :id])
        pointer (get-in (:state acc) [:pointers pointer-id])
        active-frame (get-in (:state acc) [:geometry :active :frame-id])]
    (cond
      (nil? pointer) (update acc
                             :diagnostics
                             conj
                             (fault/diagnostic
                               :dao.gui.event/orphan-pointer-packet
                               :error :orphan-pointer-packet
                               :pointer-id pointer-id))
      (> (:frame-id packet) (or active-frame (:frame-id pointer)))
      (update acc
              :diagnostics
              conj
              (fault/diagnostic :dao.gui.event/future-frame-input
                                :error :future-frame
                                :frame-id (:frame-id packet)))
      (nil? (:arena-id pointer))
      ;; uncaptured moves have no output
      (update acc
              :state
              assoc-in
              [:pointers pointer-id :position]
              (get-in (final-sample packet) [:position]))
      :else
      (let [arena-id (:arena-id pointer)
            arena-before (get-in (:state acc) [:arenas arena-id])
            subscriptions (when arena-before (:subscriptions arena-before))
            acc (or (push-samples-into-windows acc arena-id pointer-id packet)
                    acc)
            acc (if (nil? arena-before)
                  acc
                  (-> acc
                      ;; the actual sample becomes the stored contact
                      ;; position
                      (update :state
                              assoc-in
                              [:arenas arena-id :contacts pointer-id
                               :position]
                              (get-in (final-sample packet) [:position]))
                      (step-arena-candidates arena-id
                                             {:machine/input :pointer/move,
                                              :pointer/id pointer-id}
                                             packet
                                             time-us)
                      (resolve-arena arena-id time-us packet)))
            acc (if (contains? (:pointers (:state acc)) pointer-id)
                  (update acc
                          :state
                          assoc-in
                          [:pointers pointer-id :position]
                          (get-in (final-sample packet) [:position]))
                  acc)]
        (if (contains? (:pointers (:state acc)) pointer-id)
          (fan-raw acc
                   (get-in (:state acc) [:pointers pointer-id])
                   (get-in (:state acc) [:arenas arena-id])
                   packet
                   (or subscriptions []))
          acc)))))


(defn- process-up
  [acc packet time-us]
  (let [pointer-id (get-in packet [:pointer :id])
        pointer (get-in (:state acc) [:pointers pointer-id])
        active-frame (get-in (:state acc) [:geometry :active :frame-id])]
    (cond
      (nil? pointer) (update acc
                             :diagnostics
                             conj
                             (fault/diagnostic
                               :dao.gui.event/orphan-pointer-packet
                               :error :orphan-pointer-packet
                               :pointer-id pointer-id))
      (> (:frame-id packet) (or active-frame (:frame-id pointer)))
      (update acc
              :diagnostics
              conj
              (fault/diagnostic :dao.gui.event/future-frame-input
                                :error :future-frame
                                :frame-id (:frame-id packet)))
      :else
      (let [arena-id (:arena-id pointer)
            arena-before (when arena-id
                           (get-in (:state acc) [:arenas arena-id]))
            subscriptions (when arena-before (:subscriptions arena-before))
            acc (or (push-samples-into-windows acc arena-id pointer-id packet)
                    acc)
            acc (if (nil? arena-before)
                  acc
                  (-> acc
                      (update :state
                              assoc-in
                              [:arenas arena-id :contacts pointer-id
                               :position]
                              (get-in (final-sample packet) [:position]))
                      (step-arena-candidates arena-id
                                             {:machine/input :pointer/up,
                                              :pointer/id pointer-id}
                                             packet
                                             time-us)
                      (remove-contact arena-id pointer-id packet time-us)))]
        (-> acc
            (update :state update :pointers dissoc pointer-id)
            (fan-raw pointer arena-before packet (or subscriptions [])))))))


(defn- process-cancel
  [acc packet time-us]
  (let [pointer-id (get-in packet [:pointer :id])
        pointer (get-in (:state acc) [:pointers pointer-id])]
    (cond
      (nil? pointer) (update acc
                             :diagnostics
                             conj
                             (fault/diagnostic
                               :dao.gui.event/orphan-pointer-packet
                               :error :orphan-pointer-packet
                               :pointer-id pointer-id))
      :else
      (let [arena-id (:arena-id pointer)
            acc
            (if (nil? arena-id)
              acc
              (let [arena (get-in (:state acc) [:arenas arena-id])]
                (if (nil? arena)
                  acc
                  (->
                    acc
                    (step-arena-candidates arena-id
                                           {:machine/input :pointer/cancel,
                                            :pointer/id pointer-id}
                                           packet
                                           time-us)
                    (remove-contact arena-id pointer-id packet time-us)))))
            arena (when arena-id (get-in (:state acc) [:arenas arena-id]))]
        (-> acc
            (update :state update :pointers dissoc pointer-id)
            (fan-raw pointer
                     arena
                     packet
                     (if arena (:subscriptions arena) [])))))))


;; ---------------------------------------------------------------------------
;; Hover-path tracking, synthetic enter/leave, and cursor effects (v2)
;; ---------------------------------------------------------------------------

(defn- hover-transition
  "Split an old and a new hover path into leaves and enters around their
  shared prefix. Leaves are ordered innermost-first and enters
  outermost-first, so a move between two nodes under one shared ancestor
  emits exactly one leave followed by one enter."
  [old-path new-path]
  (let [shared (count (take-while (fn [[a b]] (= a b))
                                  (map vector (vec old-path) (vec new-path))))
        leaves (vec (reverse (drop shared (vec old-path))))
        enters (vec (drop shared (vec new-path)))]
    {:leaves leaves, :enters enters}))


(defn- hover-transition-event
  "One synthetic :pointer/enter or :pointer/leave transition value. These
  are first-class pointer events: they fan out to raw pointer
  subscriptions for their node and carry the root :position plus the
  :local-position whenever a local mapping resolves."
  [src phase node-id path position local]
  (let [base {:event/kind :pointer,
              :phase phase,
              :generation-id (:generation-id src),
              :frame-id (:frame-id src),
              :coordinate-space-id (:coordinate-space-id src),
              :profile-id (:profile-id src),
              :input-seq (:input-seq src),
              :pointer (:pointer src),
              :position position,
              :node-id node-id,
              :arena-id nil,
              :arena/status nil,
              :origin-frame-id nil,
              :target-path (vec path)}]
    (if (some? local) (assoc base :local-position local) base)))


(defn- hover-cursor-of
  "Effective cursor kind for the current hover state: the innermost node
  along the lowest pointer id's hover path whose :op/meta declares
  :gui/cursor, or :default when nothing is hovered or no ancestor
  declares one."
  [state]
  (let [hovers (:hovers state)
        pid (first (trace/edn-sort (keys hovers)))
        path (vec (get-in hovers [pid :path] []))]
    (if (empty? path)
      :default
      (or (some (fn [node-id]
                  (get-in state [:geometry :node-metas node-id :gui/cursor]))
                (reverse path))
          :default))))


(defn- update-hover-cursor
  "Emit one :dao.gui.event/cursor-request effect when the effective
  cursor kind changed."
  [acc]
  (let [cursor (hover-cursor-of (:state acc))]
    (if (= cursor (:hover-cursor (:state acc)))
      acc
      (-> acc
          (assoc-in [:state :hover-cursor] cursor)
          (update :effects conj {:effect/kind :dao.gui.event/cursor-request,
                                 :cursor/kind cursor})))))


(defn- transition-hover
  "Resolve one hover position for pointer-id against the active hit
  index: emit the path-change transitions, store the new hover record,
  optionally emit the raw :hover packet event (pointer packets only, never
  presentation refreshes), and refresh the cursor effect."
  [acc pid old-record h pos src emit-hover-event?]
  (let [region (:region h)
        old-path (vec (get old-record :path []))
        new-path (if region
                   (vec (map :node-id (:interaction/path region)))
                   [])
        {:keys [leaves enters]} (hover-transition old-path new-path)
        old-map (:local-map old-record)
        local-at (fn [local-map]
                   (hit/apply-local local-map (:x pos) (:y pos)))
        subs (fn [state] (live-subscriptions state))
        acc (assoc-in acc
                      [:state :hovers pid]
                      {:path new-path,
                       :position pos,
                       :local-map (:local-map region),
                       :v6? (boolean (:v6? region)),
                       :src src
                       :xr/local (when (:ray src) (:local h))})
        acc (reduce (fn [acc node-id]
                      (acc-event acc
                                 (subs (:state acc))
                                 (hover-transition-event
                                   src :leave node-id old-path pos
                                   (or (:xr/local old-record) (local-at old-map)))))
                    acc
                    leaves)
        acc (reduce (fn [acc node-id]
                      (acc-event acc
                                 (subs (:state acc))
                                 (hover-transition-event
                                   src :enter node-id new-path pos
                                   (or (:local h) (local-at (:local-map region))))))
                    acc
                    enters)
        acc (if (and emit-hover-event? (some? region))
              (let [base {:event/kind :pointer,
                          :phase :hover,
                          :generation-id (:generation-id src),
                          :frame-id (:frame-id src),
                          :coordinate-space-id (:coordinate-space-id src),
                          :profile-id (:profile-id src),
                          :input-seq (:input-seq src),
                          :pointer (:pointer src),
                          :samples (:samples src),
                          :node-id (:node-id region),
                          :arena-id nil,
                          :arena/status nil,
                          :origin-frame-id nil,
                          :target-path new-path}
                    event (cond
                            (:ray src) (merge base {:position pos :local-position (:local h)}
                                              (select-keys h [:hit/distance-m]))
                            (not (:v6? region)) base
                            :else
                            (let [local (local-at (:local-map region))]
                              (if (some? local)
                                (assoc base :position pos :local-position local)
                                base)))]
                (acc-event acc (subs (:state acc)) event))
              acc)]
    (update-hover-cursor acc)))


(defn- process-hover
  [acc packet _time-us]
  (let [pointer-id (get-in packet [:pointer :id])
        active-contact? (contains? (:pointers (:state acc)) pointer-id)
        sample (final-sample packet)
        pos (:position sample)]
    (cond active-contact? (update acc
                                  :diagnostics
                                  conj
                                  (fault/diagnostic
                                    :dao.gui.event/duplicate-pointer-down
                                    :error :hover-for-active-contact
                                    :pointer-id pointer-id))
          :else (let [st (:state acc)
                      raw-h (if (:ray packet) (:xr/hit packet)
                                (hit-region (get-in st [:geometry :regions])
                                            (:x pos) (:y pos)))
                      blocked? (and (map? raw-h)
                                    (or (policies/region-intercepts? st (:region raw-h) :pointer)
                                        (when-let [trap (policies/active-trap st)]
                                          (not (policies/node-in-trap? st (:region raw-h) trap)))))
                      h (if blocked? nil raw-h)
                      acc (if (= ::ambiguous h)
                            (update acc :diagnostics conj
                                    (fault/diagnostic
                                      :dao.gui.event/unsupported-region
                                      :error :ambiguous-precedence))
                            acc)
                      old-record (get-in (:state acc) [:hovers pointer-id])
                      src (merge (select-keys packet [:ray])
                                 {:generation-id (:generation-id packet),
                                  :frame-id (:frame-id packet),
                                  :coordinate-space-id (:coordinate-space-id
                                                         packet),
                                  :profile-id (:profile-id packet),
                                  :input-seq (:input-seq packet),
                                  :pointer (:pointer packet),
                                  :samples (:samples packet)})]
                  (transition-hover (forward-pointer acc (:region h) packet)
                                    pointer-id old-record
                                    (when-not (= ::ambiguous h) h) pos src
                                    true)))))


(defn refresh-hovers
  "Re-hit-test every tracked hover position against newly presented
  geometry. Synthetic enter and leave transitions fire on presentation
  changes without pointer movement (a layout shift under a stationary
  pointer); the stored position is re-resolved in the new frame. Returns
  {:state ... :outputs [...]}. Called by the geometry step after the new
  hit index is installed."
  [state frame-id]
  (let [acc (reduce (fn [acc pid]
                      (let [st (:state acc)
                            record (get-in st [:hovers pid])
                            pos (:position record)
                            src (assoc (:src record) :frame-id frame-id)
                            regions (get-in st [:geometry :regions])
                            raw-h (if-let [ray (:ray src)]
                                    (xr/raycast (remove pointer-inert? regions) ray)
                                    (hit-region regions (:x pos) (:y pos)))
                            blocked? (and (map? raw-h)
                                          (or (policies/region-intercepts? st (:region raw-h) :pointer)
                                              (when-let [trap (policies/active-trap st)]
                                                (not (policies/node-in-trap? st (:region raw-h) trap)))))
                            h (if blocked? nil raw-h)
                            pos (if (:ray src) (or (:local h) pos) pos)
                            acc (if (= ::ambiguous h)
                                  (update acc :diagnostics conj
                                          (fault/diagnostic
                                            :dao.gui.event/unsupported-region
                                            :error :ambiguous-precedence))
                                  acc)]
                        (transition-hover acc pid record
                                          (when-not (= ::ambiguous h) h)
                                          pos src false)))
                    (acc-new state)
                    (trace/edn-sort (keys (:hovers state))))]
    {:state (:state acc), :outputs (acc-outputs acc)}))


(defn clear-hovers
  "Drop all tracked hover state — terminal reset, coordinate-space change,
  input loss, and teardown all invalidate hover hit resolution — emitting
  the pending :pointer/leave transitions and the cursor return to
  :default. Returns [state outputs]."
  [state]
  (let [acc (reduce (fn [acc pid]
                      (let [record (get-in acc [:state :hovers pid])
                            pos (:position record)
                            path (vec (get record :path []))
                            src (:src record)
                            local (or (:xr/local record)
                                      (hit/apply-local (:local-map record) (:x pos) (:y pos)))]
                        (reduce (fn [acc node-id]
                                  (acc-event acc
                                             (live-subscriptions (:state acc))
                                             (hover-transition-event
                                               src :leave node-id path pos
                                               local)))
                                acc
                                (vec (reverse path)))))
                    (acc-new state)
                    (trace/edn-sort (keys (:hovers state))))
        acc (assoc-in acc [:state :hovers] {})
        acc (update-hover-cursor acc)]
    [(:state acc) (acc-outputs acc)]))


;; ---------------------------------------------------------------------------
;; Wheel routing (v2)
;; ---------------------------------------------------------------------------

(def ^:private legal-wheel-phases
  #{:began :changed :ended :momentum :discrete})


(def ^:private legal-wheel-units #{:pixel :line :page})


(def ^:private wheel-modifiers
  #{:shift :control :alt :meta :caps-lock :num-lock :scroll-lock})


(defn- malformed-wheel-event?
  [value]
  (or (not (map? (:position value)))
      (not (fault/finite-number? (:x (:position value))))
      (not (fault/finite-number? (:y (:position value))))
      (not (map? (:delta value)))
      (not (fault/finite-number? (get (:delta value) :x 0)))
      (not (fault/finite-number? (get (:delta value) :y 0)))
      (not (integer? (:input-seq value)))
      (and (contains? value :time-us) (not (integer? (:time-us value))))
      (and (contains? value :frame-id) (not (integer? (:frame-id value))))
      (not (contains? legal-wheel-phases (:phase value)))
      (and (contains? value :delta/unit)
           (not (contains? legal-wheel-units (:delta/unit value))))
      (and (contains? value :modifiers)
           (or (not (set? (:modifiers value)))
               (not (every? wheel-modifiers (:modifiers value)))))))


(defn- wheel-directions
  "Scroll directions demanded by a wheel delta in GUI Cartesian logical
  pixels (y up): a negative y component scrolls up and a positive one
  down; a negative x scrolls left and a positive one right."
  [delta]
  (let [dx (double (get delta :x 0))
        dy (double (get delta :y 0))]
    (cond-> #{}
      (neg? dx) (conj :left)
      (pos? dx) (conj :right)
      (neg? dy) (conj :up)
      (pos? dy) (conj :down))))


(defn- scroll-target
  "Innermost interaction-path entry whose :op/meta :scroll/can-scroll
  covers every direction demanded by the wheel delta, or nil. Selection is
  declarative and one-shot: the reducer picks the target in a single
  deterministic step instead of consulting a synchronous consumed?
  callback."
  [path node-metas directions]
  (first (keep (fn [entry]
                 (let [can (get (:op/meta entry) :scroll/can-scroll
                                (get-in node-metas [(:node-id entry)
                                                    :scroll/can-scroll]))]
                   (when (and (set? can)
                              (every? (fn [d] (contains? can d)) directions))
                     (:node-id entry))))
               (reverse (vec path)))))


(defn- wheel-event
  "Targeted wheel dispatch value: the normalized value plus the selected
  scroll target, the hit path, and its local position. An ancestor
  without a hit region of its own uses the original hit coordinates."
  [packet h target-node-id local]
  (let [region (:region h)
        base {:event/kind :wheel,
              :phase (:phase packet),
              :generation-id (:generation-id packet),
              :frame-id (:frame-id packet),
              :coordinate-space-id (:coordinate-space-id packet),
              :input-seq (:input-seq packet),
              :time-us (:time-us packet),
              :position (:position packet),
              :delta (:delta packet),
              :delta/unit (or (:delta/unit packet) :pixel),
              :modifiers (or (:modifiers packet) #{}),
              :node-id target-node-id,
              :target-path (vec (map :node-id (:interaction/path region)))}]
    (if (some? local) (assoc base :local-position local) base)))


(defn step-wheel
  "One normalized :wheel runtime value: validated, hit-tested at
  :position against active presented geometry, and routed to the
  innermost scroll-capable target along the hit interaction path. A value
  demanding no direction, hitting nothing, or finding no capable target
  dispatches nothing (dropped without a diagnostic, like a hover miss).
  Wheel input sequences are modality-local with their own anchor; a gap
  emits :input-sequence-gap and re-anchors without cancelling anything,
  because wheel routing holds no state between values."
  [state runtime-input]
  (let [packet (:runtime/value runtime-input)
        {:keys [generation-id coordinate-space-id input-seq]} packet
        {adopted :state fault-out :fault}
        (fault/adopt-or-stale-generation state generation-id)]
    (cond (malformed-wheel-event? packet)
          {:state state,
           :outputs [(fault/diagnostic :dao.gui.event/malformed-wheel-event
                                       :error :malformed-wheel-event)]}
          (some? fault-out) {:state state, :outputs [fault-out]}
          (not= coordinate-space-id (:active-coordinate-space-id adopted))
          {:state state,
           :outputs [(fault/diagnostic :dao.gui.event/coordinate-space-mismatch
                                       :error :coordinate-space-mismatch
                                       :coordinate-space-id coordinate-space-id)]}
          :else
          (let [expected (:last-wheel-seq adopted)
                gap? (and (some? expected) (not= input-seq (inc expected)))
                base (assoc adopted :last-wheel-seq input-seq)
                gap-out (when gap?
                          (fault/diagnostic :dao.gui.event/input-sequence-gap
                                            :error :missing-input-seq
                                            :input-seq input-seq))
                {:keys [regions node-metas]} (:geometry base)
                {:keys [x y]} (:position packet)
                h (hit-region regions x y)
                trap (policies/active-trap base)
                blocked? (and (map? h)
                              (or (policies/region-intercepts? base (:region h) :wheel)
                                  (and (some? trap)
                                       (not (policies/node-in-trap? base (:region h) trap)))))
                directions (wheel-directions (:delta packet))
                foreign-id (when-not blocked? (get-in h [:region :op/meta :foreign/id]))
                effect (when (and foreign-id (:local h) (seq directions))
                         (foreign/effect base foreign-id (:runtime/seq runtime-input)
                                         :foreign-surface/input
                                         {:packet (assoc packet :position (:local h))}))
                eligible-path (when (and (map? h) (not blocked?))
                                (let [p (vec (:interaction/path (:region h)))]
                                  (if trap
                                    (into []
                                          (keep-indexed
                                            (fn [idx entry]
                                              (let [prefix (subvec p 0 (inc idx))]
                                                (when (policies/node-in-trap?
                                                        base (:node-id entry) prefix
                                                        (policies/entry-meta base entry) trap)
                                                  entry))))
                                          p)
                                    p)))
                target (when (and (map? h) (not blocked?) (seq directions))
                         (scroll-target eligible-path node-metas directions))
                acc (cond (= ::ambiguous h)
                          (-> (acc-new base)
                              (update :diagnostics
                                      conj
                                      (fault/diagnostic
                                        :dao.gui.event/unsupported-region
                                        :error :ambiguous-precedence)))
                          blocked?
                          (acc-new base)
                          foreign-id
                          (if effect
                            (-> (acc-new (foreign/remember base effect (:region h) packet))
                                (update :effects conj effect))
                            (acc-new base))
                          (nil? target)
                          (acc-new base)
                          :else
                          (let [target-hit (if (= target (get-in h [:region :node-id]))
                                             h
                                             (hit-region
                                               (filter #(= target (:node-id %)) regions)
                                               x y))]
                            (acc-event (acc-new base)
                                       (live-subscriptions base)
                                       (wheel-event packet h target
                                                    (:local (if (map? target-hit)
                                                              target-hit h))))))]
            {:state (:state acc),
             :outputs (cond-> (acc-outputs acc)
                        gap-out (conj gap-out))}))))


(defn step-gesture-yield
  [state {:keys [axis delta velocity] :as value}]
  (let [{:keys [state pending] :as result} (foreign/correlate state value)]
    (if-not pending
      result
      (let [{:keys [wheel region regions]} pending
            delta (cond
                    (and (#{:x :y} axis) (fault/finite-number? delta)) {axis delta}
                    (and (map? delta)
                         (every? #(fault/finite-number? (get delta % 0)) [:x :y])) delta
                    :else {})
            directions (wheel-directions delta)
            trap (policies/active-trap state)
            full-path (vec (:interaction/path region))
            target-idx (or (last (keep-indexed
                                   (fn [i e]
                                     (when (= (:node-id region) (:node-id e)) i))
                                   full-path))
                           (count full-path))
            path (loop [i (dec target-idx), acc []]
                   (if (neg? i)
                     (vec (reverse acc))
                     (let [entry (nth full-path i)
                           prefix (subvec full-path 0 (inc i))
                           em (policies/entry-meta state entry)]
                       (if (or (policies/intercepts-family? em :wheel)
                               (and (some? trap)
                                    (not (policies/node-in-trap?
                                           state (:node-id entry) prefix em trap))))
                         (vec (reverse acc))
                         (recur (dec i)
                                (if (get-in entry [:op/meta :foreign/id])
                                  acc
                                  (conj acc entry)))))))
            target (when (seq directions) (scroll-target path {} directions))
            {:keys [x y]} (:position wheel)
            target-hit (hit-region (filter #(= target (:node-id %)) regions) x y)
            local (if (map? target-hit)
                    (:local target-hit)
                    (hit/apply-local (:local-map region) x y))
            acc (acc-new state)]
        {:state state,
         :outputs (if target
                    (acc-outputs
                      (acc-event acc (live-subscriptions state)
                                 (assoc (wheel-event
                                          (assoc wheel :delta delta
                                                 :phase (if (= :wheel (:input/kind wheel))
                                                          (:phase wheel) :changed))
                                          {:region region} target local)
                                        :axis axis, :velocity velocity,
                                        :origin/seq (:origin/seq value))))
                    [])}))))


;; ---------------------------------------------------------------------------
;; Entry points
;; ---------------------------------------------------------------------------

(defn step-pointer
  [state runtime-input]
  (let [packet (:runtime/value runtime-input)
        time-us (:runtime/time-us runtime-input)
        validated (validate-packet (acc-new state) packet)]
    (if (:drop validated)
      {:state state, :outputs (vec (filter some? (:drop validated)))}
      (let [validated (update validated :acc assoc :origin/seq (:runtime/seq runtime-input))
            acc (case (:phase packet)
                  :down (process-down (:acc validated) packet time-us)
                  :move (process-move (:acc validated) packet time-us)
                  :up (process-up (:acc validated) packet time-us)
                  :cancel (process-cancel (:acc validated) packet time-us)
                  :hover (process-hover (:acc validated) packet time-us)
                  (:acc validated))]
        {:state (:state acc), :outputs (acc-outputs acc)}))))


(defn- cancel-xr-contact
  [acc pid packet time-us]
  (let [state (:state acc)
        contact (get-in state [:pointers pid])
        arena-id (:arena-id contact)
        arena (get-in state [:arenas arena-id])
        hover (get-in state [:hovers pid])
        reason :xr-tracking-lost
        packet (assoc packet :phase :cancel :reason reason
                      :local-position (:position contact)
                      :hit/distance-m (:hit/distance-m contact))
        contacts (if arena (trace/edn-sort (keys (:contacts arena))) [pid])
        acc (reduce (fn [acc id]
                      (let [contact (get-in state [:pointers id])]
                        (if (:hit-node-id contact)
                          (let [position (:position contact)]
                            (fan-raw acc contact arena
                                     (-> packet
                                         (assoc-in [:pointer :id] id)
                                         (assoc :local-position position
                                                :hit/distance-m (:hit/distance-m contact)
                                                :samples [{:position position :time-us time-us
                                                           :sample/kind :actual}]))
                                     (:subscriptions arena)))
                          acc)))
                    acc contacts)
        cancelled (cancel-arenas* (:state acc) reason
                                  (if arena [arena-id] [])
                                  (assoc packet :runtime/time-us time-us))
        acc (assoc (merge-with into (dissoc acc :state) (dissoc cancelled :state))
                   :state (update (:state cancelled) :pointers dissoc pid))]
    (if hover
      (-> (transition-hover acc pid hover nil (:position hover) (:src hover) false)
          (update-in [:state :hovers] dissoc pid))
      acc)))


(defn step-xr
  [state {:runtime/keys [value seq]}]
  (let [generation (:generation-id value)
        {adopted :state, stale :fault} (fault/adopt-or-stale-generation state generation)]
    (if stale
      {:state state :outputs [stale]}
      (let [{:keys [ray phase time-us input-seq xr/source-id xr/session-epoch xr/tracking-state]} value
            expected (:last-xr-seq adopted)
            gap? (and (some? expected) (not= input-seq (inc expected)))
            ray (when ray
                  {:origin (mapv double (:origin ray))
                   :direction (mapv double (:direction ray))})
            pid [:xr session-epoch source-id]
            contact (get-in adopted [:pointers pid])
            h (cond
                (or (= :lost tracking-state) (nil? ray)) nil
                (contains? #{:down :hover} phase)
                (xr/raycast (remove pointer-inert? (get-in adopted [:geometry :regions])) ray)
                (:xr/region contact)
                (xr/intersect (:xr/region contact) ray true))
            position (or (:local h) (:position contact)
                         (get-in adopted [:hovers pid :position]))
            distance (or (:hit/distance-m h) (:hit/distance-m contact))
            packet (assoc value :generation-id generation :ray ray
                          :frame-id (get-in adopted [:geometry :active :frame-id])
                          :coordinate-space-id (:active-coordinate-space-id adopted)
                          :profile-id (get value :profile-id (:latest-profile-id adopted))
                          :pointer {:id pid :type :xr :primary? true :buttons 0 :modifiers #{}}
                          :samples [{:position position :time-us time-us :sample/kind :actual}]
                          :xr/hit h :local-position position :hit/distance-m distance)
            acc (assoc (acc-new (assoc adopted :last-xr-seq input-seq)) :origin/seq seq)
            acc (cond
                  (= :lost tracking-state) (cancel-xr-contact acc pid packet time-us)
                  (= :down phase) (if ray (process-down acc packet time-us) acc)
                  (= :hover phase) (if ray (process-hover acc packet time-us) acc)
                  (= :move phase) (process-move acc packet time-us)
                  (= :up phase) (process-up acc packet time-us)
                  :else (process-cancel acc packet time-us))
            state (:state acc)]
        {:state (if (get-in state [:pointers pid :xr/region])
                  (assoc-in state [:pointers pid :hit/distance-m] distance)
                  state)
         :outputs (cond-> (acc-outputs acc)
                    gap? (conj (fault/diagnostic :dao.gui.event/input-sequence-gap
                                                 :error :missing-input-seq
                                                 :input-seq input-seq)))}))))


(defn step-timer
  [state runtime-input]
  (let [value (:runtime/value runtime-input)
        time-us (:runtime/time-us runtime-input)
        tkey (fault/timer-key (:generation-id value)
                              (:coordinate-space-id value)
                              (:arena-id value)
                              (:recognizer/id value)
                              (:timer-id value)
                              (:timer-seq value))
        timer (get-in state [:timers tkey])]
    (cond (not (contains? state :timers)) {:state state, :outputs []}
          (or (nil? timer)
              (not= :scheduled (:status timer))
              (not= (:generation-id value) (:generation-id state))
              (not= (:coordinate-space-id value)
                    (:active-coordinate-space-id state)))
          {:state state,
           :outputs [(fault/diagnostic :dao.gui.event/late-timer
                                       :warning :late-timer
                                       :arena-id (:arena-id value)
                                       :recognizer/id (:recognizer/id
                                                        value))]}
          :else (let [acc (acc-new
                            (assoc-in state [:timers tkey :status] :fired))
                      arena-id (:arena-id value)
                      pid (first (trace/edn-sort (keys (get-in state [:arenas arena-id :contacts]))))
                      contact (get-in state [:pointers pid])
                      packet (cond-> value
                               (:xr/region contact)
                               (assoc :pointer {:type :xr}
                                      :local-position (:position contact)
                                      :hit/distance-m (:hit/distance-m contact)))
                      acc (step-arena-candidates acc
                                                 arena-id
                                                 {:machine/input :timer/fired,
                                                  :timer/id (:timer-id value),
                                                  :timer-seq (:timer-seq value)}
                                                 packet
                                                 time-us)
                      acc (update acc
                                  :state
                                  update-in
                                  [:arenas arena-id :candidates]
                                  (fn [candidates]
                                    (into {}
                                          (map (fn [[id candidate]]
                                                 ;; only the candidate the
                                                 ;; timer belongs to loses
                                                 ;; its active timer
                                                 (if (= (:recognizer/id value)
                                                        (second id))
                                                   [id
                                                    (update candidate
                                                            :active-timers
                                                            dissoc
                                                            (:timer-id value))]
                                                   [id candidate])))
                                          candidates)))
                      acc (resolve-arena acc arena-id time-us packet)]
                  {:state (:state acc), :outputs (acc-outputs acc)}))))
