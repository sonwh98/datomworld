;; dao.gui.event: the portable input interpreter downstream of terminal
;; presentation. One binding consumes canonical runtime inputs (presented
;; geometry, terminal profiles and signals, normalized pointer packets,
;; timer results, subscription commands, control values) and produces
;; effects, targeted pointer values, recognized gesture values, dispatch
;; fan-out, and diagnostics as explicit stream data.
;;
;; The public contract is a total reducer: (step state runtime-input) =>
;; {:state next-state :outputs [...]}. Every output carries the causing
;; :runtime/seq and its own :output/seq. Specification:
;; docs/design/dao.gui.event.md.
(ns dao.gui.event
  (:require [dao.gui.event.decl :as decl]
            [dao.gui.event.fault :as fault]
            [dao.gui.event.foreign :as foreign]
            [dao.gui.event.hit :as hit]
            [dao.gui.event.keyboard :as keyboard]
            [dao.gui.event.navigation :as navigation]
            [dao.gui.event.pointer-lock :as lock]
            [dao.gui.event.pointer :as pointer]
            [dao.gui.event.policies :as policies]
            [dao.gui.event.text :as text]
            [dao.gui.event.trace :as trace]
            [dao.gui.event.xr :as xr]
            [dao.stream :as ds]))


(def state-version 2)


(def legal-runtime-sources
  "The only legal :runtime/source values. V2 extends the closed v1 set
  with :wheel, :text, :gamepad, and :foreign-surface."
  #{:geometry :profile :pointer :keyboard :timer :subscription :terminal
    :control :wheel :text :gamepad :xr :foreign-surface})


(def standard-gesture-kinds
  "Subscriber-visible semantic kinds of the standard recognizer vocabulary.
  This set agrees with the declarable kinds: :drag lowers from pan and
  :scale, :pinch, and :rotation are transform projections."
  #{:tap :long-press :pan :drag :swipe :fling :transform :scale :pinch :rotation
    :edge-pan :pressure-press})


(def legal-phases #{:recognized :start :update :end :cancel})


(def ^:private message-kind-sources
  {:geometry #{:dao.terminal/presented-geometry},
   :profile #{:dao.terminal/input-profile},
   :terminal #{:dao.terminal/reset :dao.terminal/coordinate-space-change
               :dao.terminal/input-loss :dao.terminal/rejection
               :dao.terminal/frame-skipped :dao.terminal/protocol-error
               :dao.terminal/focus-lost :dao.terminal/pointer-lock-lost}})


(def ^:private input-kind-sources
  {:pointer #{:pointer :pointer-delta},
   :keyboard #{:keyboard},
   :timer #{:dao.gui.event/timer-fired},
   :control #{:dao.gui.event/teardown},
   :wheel #{:wheel},
   :text #{:text-commit :ime-preedit},
   :gamepad #{:gamepad},
   :xr xr/input-kinds,
   :foreign-surface #{:foreign-surface/attached :foreign-surface/detached
                      :foreign-surface/gesture-yield
                      :foreign-surface/cursor}})


(def ^:private source-priorities
  {:control 0,
   :terminal 1,
   :geometry 1,
   :profile 1,
   :subscription 2,
   :keyboard 3,
   :text 4,
   :pointer 5,
   :wheel 6,
   :gamepad 7,
   :xr 9,
   :foreign-surface 10,
   :timer 11})


(defn source-priority
  "The v2 equal-timestamp source priority of one canonical input:
  control values first, then terminal reset / coordinate-space /
  input-loss / profile / geometry / foreign-surface lifecycle values,
  then subscription and focus commands, keyboard, text, pointer, wheel,
  gamepad, :xr, inbound foreign-surface events, and finally
  timer results. The multiplexer emits values already in this order —
  dao.gui.event retains no hidden sorting buffer — so the reducer treats
  a strictly regressing priority at one equal timestamp as a protocol
  violation (:dao.gui.event/late-runtime-input), while :runtime/seq
  remains the final tie-break inside one priority."
  [source value]
  (if (= :foreign-surface source)
    (if (contains? #{:foreign-surface/attached :foreign-surface/detached}
                   (:input/kind value))
      1
      (:foreign-surface source-priorities))
    (get source-priorities source)))


;; ---------------------------------------------------------------------------
;; State
;; ---------------------------------------------------------------------------

(defn initial-state
  "The empty interpreter value."
  []
  {:dao.gui.event/state-version state-version,
   :generation-id nil,
   :last-runtime-time-us nil,
   :last-runtime-seq -1,
   :last-source-priority nil,
   :last-keyboard-seq nil,
   :last-text-seq nil,
   :last-wheel-seq nil,
   :foreign-attachments {},
   :foreign-yield-order [],
   :foreign-yields {},
   :focus {:id nil, :node-id nil, :generation-id nil},
   :keys-down [],
   :active-coordinate-space-id nil,
   :coordinate-spaces {},
   :geometry {:active nil},
   :profiles {},
   :subscriptions {},
   :subscription-order [],
   :pointers {},
   :arenas {},
   :next-arena-id 0,
   :timers {},
   ;; v2 hover-path tracking per pointer id and the current cursor kind
   :hovers {},
   :hover-cursor :default})


(defn fixture-projection
  "The fourteen-key public state projection used by conformance fixtures."
  [state-or-binding]
  (let [state (if (contains? state-or-binding :state)
                (:state state-or-binding)
                state-or-binding)]
    {:generation-id (:generation-id state),
     :coordinate-space-id (:active-coordinate-space-id state),
     :active-frame-id (get-in state [:geometry :active :frame-id]),
     :focus (:focus state),
     :keys-down (:keys-down state),
     :last-keyboard-seq (:last-keyboard-seq state),
     :profile-ids (vec (sort (keys (:profiles state)))),
     :subscription-ids (:subscription-order state),
     :active-pointer-ids (vec (trace/edn-sort (keys (:pointers state)))),
     :active-arena-ids (vec (sort (keys (:arenas state)))),
     :scheduled-timer-keys (vec (trace/edn-sort
                                  (keys (into {}
                                              (filter (fn [[_k timer]]
                                                        (= :scheduled
                                                           (:status timer))))
                                              (:timers state))))),
     :last-runtime-seq (:last-runtime-seq state),
     :last-runtime-time-us (:last-runtime-time-us state),
     :next-arena-id (:next-arena-id state)}))


;; ---------------------------------------------------------------------------
;; Diagnostics
;; ---------------------------------------------------------------------------

;; ---------------------------------------------------------------------------
;; Envelope validation
;; ---------------------------------------------------------------------------

(defn- valid-envelope?
  [runtime-input]
  (and (map? (:runtime/value runtime-input))
       (integer? (:runtime/seq runtime-input))
       (integer? (:runtime/time-us runtime-input))
       (contains? legal-runtime-sources (:runtime/source runtime-input))))


(defn- kind-agrees-with-source?
  [source value]
  (or (and (contains? message-kind-sources source)
           (contains? (get message-kind-sources source) (:message/kind value)))
      (and (contains? input-kind-sources source)
           (contains? (get input-kind-sources source) (:input/kind value)))
      (and (= :subscription source)
           (contains? #{:add :remove :focus/set :focus/clear
                        :focus/push-scope :focus/pop-scope
                        :keymap/set-profile
                        :ime/set-rect
                        :pointer-lock/request :gamepad/rumble}
                      (:subscription/op value)))))


;; ---------------------------------------------------------------------------
;; Subscription registry
;; ---------------------------------------------------------------------------

(defn- legal-event-kind?
  [k]
  (or (contains? #{:pointer :keyboard :wheel :text-commit :ime-preedit
                   :pointer-delta :pointer-lock-lost :action} k)
      (contains? standard-gesture-kinds k)
      (qualified-keyword? k)))


(defn- subscription-fault
  [reason]
  (fault/diagnostic :dao.gui.event/unrecognized-event-kind :error reason))


(defn- step-subscription
  [state runtime-input]
  (let [value (:runtime/value runtime-input)
        {:keys [subscription/op subscription/id]} value
        rt-seq (:runtime/seq runtime-input)]
    (cond (= :ime/set-rect op) (text/step-ime-rect state value)
          (= :pointer-lock/request op)
          (if-some [owner (:node-id value)]
            (let [{next-state :state, outputs :outputs}
                  (if (= owner (:pointer-lock state))
                    {:state state, :outputs []}
                    (lock/release state :replaced rt-seq))]
              {:state (assoc next-state :pointer-lock owner),
               :outputs (conj outputs {:effect/kind :dao.gui.event/pointer-lock-request,
                                       :locked? true, :node-id owner})})
            {:state state,
             :outputs [(fault/diagnostic :dao.gui.event/malformed-subscription-command
                                         :error :malformed-subscription-command)]})

          (= :gamepad/rumble op)
          (let [{:keys [gamepad/id low high duration-ms]} value]
            (if (and (some? id) (every? fault/finite-number? [low high duration-ms])
                     (<= 0 low 1) (<= 0 high 1) (<= 0 duration-ms))
              {:state state,
               :outputs [{:effect/kind :dao.gui.event/gamepad-rumble,
                          :gamepad/id id, :low low, :high high, :duration-ms duration-ms}]}
              {:state state,
               :outputs [(fault/diagnostic :dao.gui.event/malformed-subscription-command
                                           :error :malformed-subscription-command)]}))

          (= :keymap/set-profile op)
          (let [prof (:keymap/profile value)]
            (if (or (contains? #{:meta :control :ctrl :macos :darwin :mac
                                 :windows :linux :default} prof)
                    (and (map? prof) (keyword? (:primary prof))))
              {:state (assoc state :keymap-profile (policies/normalize-keymap-profile prof)),
               :outputs []}
              {:state state,
               :outputs [(fault/diagnostic :dao.gui.event/malformed-subscription-command
                                           :error :malformed-subscription-command)]}))

          (= :focus/push-scope op)
          (let [scope-id (or (:scope/id value) (:focus/cycle-root value)
                             (:focus/scope value) (:node-id value))]
            (if (nil? scope-id)
              {:state state,
               :outputs [(fault/diagnostic :dao.gui.event/malformed-subscription-command
                                           :error :malformed-subscription-command)]}
              (let [trap {:id scope-id,
                          :root-id (:node-id value),
                          :scope (or (:focus/scope value) (:scope/id value)),
                          :cycle-root (:focus/cycle-root value),
                          :restore-id (:focus/restore-id value),
                          :source :command}
                    pushed-state (update state :focus-trap-stack (fnil conj []) trap)
                    [cap-state cap-outs] (pointer/cancel-invalidated-captures pushed-state rt-seq)
                    candidates (filterv #(policies/node-in-trap? cap-state % trap)
                                        (policies/eligible-focus-nodes cap-state))
                    initial (policies/select-initial-focus candidates)
                    [focus-state focus-outs]
                    (if initial
                      (keyboard/set-focus cap-state rt-seq
                                          {:focus/id (:node-id initial),
                                           :node-id (:node-id initial)})
                      [cap-state []])
                    {hover-state :state, hover-outs :outputs}
                    (pointer/refresh-hovers
                      focus-state
                      (get-in focus-state [:geometry :active :frame-id]))]
                {:state hover-state,
                 :outputs (-> (vec cap-outs) (into focus-outs) (into hover-outs))})))

          (= :focus/pop-scope op)
          (let [stack (vec (:focus-trap-stack state))
                target-id (:scope/id value)]
            (if (empty? stack)
              {:state state, :outputs []}
              (let [[next-stack dismissed]
                    (if (nil? target-id)
                      [(pop stack) (peek stack)]
                      (let [idx (last (keep-indexed (fn [i t]
                                                      (when (= target-id (:id t)) i))
                                                    stack))]
                        (if (some? idx)
                          [(into (subvec stack 0 idx) (subvec stack (inc idx)))
                           (nth stack idx)]
                          [stack nil])))]
                (if (nil? dismissed)
                  {:state state, :outputs []}
                  (let [popped-state (if (seq next-stack)
                                       (assoc state :focus-trap-stack next-stack)
                                       (dissoc state :focus-trap-stack))
                        new-active (policies/active-trap popped-state)
                        was-top? (= ((juxt :id :source) dismissed)
                                    ((juxt :id :source) (peek stack)))
                        [focus-state focus-outs]
                        (if-not was-top?
                          [popped-state []]
                          (if-let [target (policies/resolve-restored-focus
                                            popped-state dismissed new-active)]
                            (keyboard/set-focus popped-state rt-seq
                                                {:focus/id (:node-id target),
                                                 :node-id (:node-id target)})
                            (if (some? (get-in popped-state [:focus :id]))
                              (keyboard/clear-focus-and-keys popped-state rt-seq :focus-lost true)
                              [popped-state []])))
                        {hover-state :state, hover-outs :outputs}
                        (pointer/refresh-hovers
                          focus-state
                          (get-in focus-state [:geometry :active :frame-id]))]
                    {:state hover-state,
                     :outputs (into (vec focus-outs) hover-outs)})))))

          (= :focus/clear op)
          ;; Subscription commands are application-driven, not
          ;; terminal-bound, so focus/clear validates only :focus-id and
          ;; intentionally omits a generation check.
          (if (nil? (:focus/id value))
            {:state state,
             :outputs [(fault/diagnostic
                         :dao.gui.event/malformed-subscription-command
                         :error
                         :malformed-subscription-command)]}
            (if (nil? (:id (:focus state)))
              {:state state, :outputs []}
              (if (= (:focus/id value) (:id (:focus state)))
                (let [[next-state outs] (keyboard/clear-focus-and-keys
                                          state
                                          rt-seq
                                          :focus-lost
                                          true)]
                  {:state next-state, :outputs outs})
                {:state state,
                 :outputs [(fault/diagnostic :dao.gui.event/focus-mismatch
                                             :warning :focus-mismatch
                                             :focus-id (:focus/id value))]})))
          (= :focus/set op)
          (if (or (nil? (:focus/id value)) (nil? (:node-id value)))
            {:state state,
             :outputs [(fault/diagnostic
                         :dao.gui.event/malformed-subscription-command
                         :error
                         :malformed-subscription-command)]}
            (let [[next-state outs] (keyboard/set-focus state rt-seq value)]
              {:state next-state, :outputs outs}))
          (= :remove op)
          (if (nil? id)
            {:state state,
             :outputs [(subscription-fault :malformed-subscription-command)]}
            {:state (-> state
                        (update :subscriptions dissoc id)
                        (update :subscription-order
                                (fn [order] (vec (remove #(= % id) order))))),
             :outputs []})
          :else
          (let [existing? (contains? (:subscriptions state) id)
                node-id (:node-id value)
                event-kind (:event-kind value)
                phases (:gesture/phases value)
                keyboard-phases (:keyboard/phases value)
                raw? (boolean (:raw? value))
                malformed? (or (nil? id)
                               (nil? node-id)
                               (not (legal-event-kind? event-kind))
                               (and (= :keyboard event-kind) raw?)
                               (and (contains? #{:text-commit :ime-preedit} event-kind)
                                    raw?)
                               ;; the wheel stream is already raw device
                               ;; data, like the keyboard stream
                               (and (= :wheel event-kind) raw?)
                               (and (= :keyboard event-kind) (some? phases))
                               (and (= :keyboard event-kind)
                                    (some? keyboard-phases)
                                    (or (not (set? keyboard-phases))
                                        (empty? keyboard-phases)
                                        (not (every? #{:down :up :cancel}
                                                     keyboard-phases))))
                               (and (not= :keyboard event-kind)
                                    (some? keyboard-phases))
                               (and (not= :keyboard event-kind)
                                    (some? phases)
                                    (or (not (set? phases))
                                        (empty? phases)
                                        (not (every? legal-phases phases)))))]
            (cond malformed? {:state state,
                              :outputs [(subscription-fault
                                          :malformed-subscription-command)]}
                  existing? {:state state,
                             :outputs [(subscription-fault
                                         :duplicate-subscription-id)]}
                  :else {:state (-> state
                                    (assoc-in
                                      [:subscriptions id]
                                      {:subscription/id id,
                                       :subscriber/id (:subscriber/id value),
                                       :node-id node-id,
                                       :event-kind event-kind,
                                       :gesture/phases phases,
                                       :keyboard/phases keyboard-phases,
                                       :raw? raw?})
                                    (update :subscription-order conj id)),
                         :outputs []})))))


;; ---------------------------------------------------------------------------
;; Teardown
;; ---------------------------------------------------------------------------

(defn- step-teardown
  [state runtime-input]
  ;; Teardown cancels every active arena, emits the final cancellation
  ;; dispatches and timer cancels, releases the registry, and closes the
  ;; outputs. Later inputs are ignored because the outputs are closed.
  (let [[cancelled outputs] (pointer/cancel-arenas state
                                                   :teardown
                                                   (set (keys (:arenas state)))
                                                   nil)
        ;; Teardown intentionally omits a focus-request effect when
        ;; clearing focus, as the binding is already shutting down.
        [k-cancelled k-outputs] (keyboard/cancel-held-keys cancelled
                                                           (:runtime/seq
                                                             runtime-input)
                                                           :teardown)
        [t-cancelled t-outputs] (text/cancel-preedit k-cancelled
                                                     (:runtime/seq runtime-input)
                                                     :teardown)
        [h-st h-outs] (pointer/clear-hovers t-cancelled)
        {next-state :state, lock-outs :outputs}
        (lock/release h-st :teardown (:runtime/seq runtime-input))]
    {:state (-> next-state
                (assoc :closed true)
                (dissoc :gamepad-held)
                (assoc :focus {:id nil, :node-id nil, :generation-id nil})
                (dissoc :focus-trap-stack :keymap-profile)
                (assoc :subscriptions {})
                (assoc :subscription-order [])
                (assoc :pointers {})
                (assoc :arenas {})),
     ;; pointer cancels precede keyboard cancels in teardown
     :outputs (-> (vec outputs) (into k-outputs) (into t-outputs) (into h-outs) (into lock-outs))}))


;; ---------------------------------------------------------------------------
;; Terminal stream values: geometry, profiles, space changes, reset
;; ---------------------------------------------------------------------------

(defn- valid-region?
  "v1 axis-aligned regions carry :bounds and :paint-order; v6 transformed
  regions additionally carry a screen :quad, an :inv-affine or
  :inv-homography, and a :local-size. The AABB broad phase stays
  mandatory for every shape."
  [region]
  (let [bounds (:bounds region)
        local-size (:local-size region)]
    (and (map? bounds)
         (fault/finite-number? (:x bounds))
         (fault/finite-number? (:y bounds))
         (fault/finite-number? (:width bounds))
         (fault/finite-number? (:height bounds))
         (>= (:width bounds) 0)
         (>= (:height bounds) 0)
         (fault/finite-number? (:paint-order region))
         (or (nil? (:quad region))
             (and (vector? (:quad region))
                  (= 4 (count (:quad region)))
                  (every? hit/finite-pair? (:quad region))))
         (or (nil? (:inv-affine region))
             (hit/finite-vec? (:inv-affine region) 6))
         (or (nil? (:inv-homography region))
             (hit/finite-vec? (:inv-homography region) 9))
         (or (nil? local-size)
             (and (map? local-size)
                  (fault/finite-number? (:width local-size))
                  (fault/finite-number? (:height local-size))
                  (>= (:width local-size) 0)
                  (>= (:height local-size) 0))))))


(defn- validate-node
  "Validate one presented node. Returns {:regions [...] :diagnostics [...]}
  where regions carry the node's interaction path for hit testing and the
  resolved v6 local mapping. The presented node's :op/meta is merged into
  its own interaction-path entry (the entry's explicit meta wins per key)
  so wheel routing and cursor resolution read one authoritative place."
  [node]
  (let [node-id (:node-id node)
        node-meta (:op/meta node)
        path0 (vec (:interaction/path node))
        path (mapv (fn [entry]
                     (let [top-policy (select-keys entry policies/policy-meta-keys)
                           entry' (if (seq top-policy)
                                    (update entry :op/meta #(merge top-policy (or % {})))
                                    entry)]
                       (if (= node-id (:node-id entry'))
                         (update entry'
                                 :op/meta
                                 (fn [m] (merge node-meta (or m {}))))
                         entry')))
                   path0)
        focus-meta (merge node-meta
                          (:op/meta (first (filter #(= node-id (:node-id %)) path))))
        recognizers-by-node (into {}
                                  (map (fn [entry]
                                         [(:node-id entry)
                                          (vec (:recognizers entry))])
                                       path))]
    (reduce (fn [{:keys [regions diagnostics]} region]
              (if (or (valid-region? region) (xr/spatial-region? region))
                (let [local-map (when (valid-region? region) (hit/resolve-local-map region))]
                  (if (= ::hit/degenerate local-map)
                    {:regions regions,
                     :diagnostics
                     (conj diagnostics
                           (fault/diagnostic
                             :dao.gui.event/unsupported-region
                             :warning :unresolvable-geometry
                             :node-id node-id))}
                    {:regions (conj regions
                                    (merge (select-keys region [:quad3d :xr/cylinder :xr/layer? :layer/order
                                                                :layer/submission-index :local-size
                                                                :region/double-sided? :effective-z :op/precedence])
                                           {:node-id node-id,
                                            :interaction/path path,
                                            :recognizers-by-node recognizers-by-node,
                                            :touch-action (:touch-action node),
                                            :bounds (when local-map (:bounds region)),
                                            :op/meta (merge focus-meta (:op/meta region)),
                                            :paint-order (:paint-order region),
                                            :quad (when (and local-map (:quad region))
                                                    (mapv (fn [p]
                                                            [(double (nth p 0))
                                                             (double (nth p 1))])
                                                          (:quad region))),
                                            :local-map local-map,
                                            :v6? (boolean (or (:quad region)
                                                              (:inv-affine region)
                                                              (:inv-homography
                                                                region)))})),
                     :diagnostics diagnostics}))
                {:regions regions,
                 :diagnostics (conj diagnostics
                                    (fault/diagnostic
                                      :dao.gui.event/unsupported-region
                                      :warning :invalid-region
                                      :node-id node-id))}))
            {:regions [], :diagnostics []}
            (:regions node))))


(defn- node-meta-index
  "node-id -> op/meta over every presented node and interaction path:
  the per-node index behind cursor resolution for hover paths that
  persist across frames. Node meta merges first; explicit path-entry
  metadata wins per key."
  [nodes]
  (reduce (fn [acc node]
            (as-> acc a
                  (reduce (fn [acc entry]
                            (let [top-policy (select-keys entry policies/policy-meta-keys)
                                  m (merge top-policy (:op/meta entry))]
                              (if (seq m)
                                (update acc
                                        (:node-id entry)
                                        (fn [prev] (merge (or prev {}) m)))
                                acc)))
                          a
                          (:interaction/path node))
                  (if-some [m (:op/meta node)]
                    (update a (:node-id node) #(merge m (or % {})))
                    a)))
          {}
          (vec nodes)))


(defn- validate-path-declarations
  "Validate recognizer declarations on one presented node's interaction
  path. Invalid declarations are omitted with one :invalid-recognizer
  diagnostic each. Duplicate (node-id, recognizer-id) identities are
  rejected only for logical targets, the terminal path entry that names
  the presented node itself: the same logical target declared twice in
  one frame is a compiler error. Ancestor entries may repeat across
  several explicit root-to-target paths; that repetition is intentional
  and keeps its recognizers."
  [path target-node-id seen]
  (reduce (fn [{:keys [path diagnostics seen]} entry]
            (let [node-id (:node-id entry)
                  ;; ancestor identities never deduplicate across the frame
                  entry-seen (if (= node-id target-node-id) seen #{})
                  {:keys [kept dropped carried]}
                  (reduce (fn [{:keys [kept dropped carried]}
                               {:keys [recognizer/id], :as decl}]
                            (let [reason (decl/validate-declaration decl)]
                              (if (or reason (contains? carried [node-id id]))
                                {:kept kept,
                                 :dropped
                                 (conj dropped
                                       (fault/diagnostic
                                         :dao.gui.event/invalid-recognizer
                                         :error (or reason
                                                    :duplicate-candidate)
                                         :node-id node-id
                                         :recognizer/id id)),
                                 :carried carried}
                                {:kept (conj kept decl),
                                 :dropped dropped,
                                 :carried (conj carried [node-id id])})))
                          {:kept [], :dropped [], :carried entry-seen}
                          (:recognizers entry))]
              {:path (conj path (assoc entry :recognizers kept)),
               :diagnostics (into diagnostics dropped),
               :seen (if (= node-id target-node-id) carried seen)}))
          {:path [], :diagnostics [], :seen seen}
          path))


(defn- step-geometry
  [state runtime-input]
  (let [value (:runtime/value runtime-input)
        rt-seq (:runtime/seq runtime-input)
        {:keys [generation-id coordinate-space-id frame-id]} value
        {adopted :state, fault :fault}
        (fault/adopt-or-stale-generation state generation-id)]
    (cond (some? fault) {:state state, :outputs [fault]}
          (or (nil? coordinate-space-id)
              (not= coordinate-space-id (:active-coordinate-space-id adopted)))
          {:state state,
           :outputs [(fault/diagnostic
                       :dao.gui.event/coordinate-space-mismatch
                       :error :coordinate-space-mismatch
                       :coordinate-space-id coordinate-space-id)]}
          (let [active-frame (get-in adopted [:geometry :active :frame-id])]
            (and (some? active-frame) (<= (or frame-id 0) active-frame)))
          {:state state,
           :outputs [(fault/diagnostic :dao.gui.event/stale-frame-input
                                       :error :stale-frame
                                       :frame-id frame-id)]}
          :else (let [nodes (mapv (fn [node]
                                    (if (and (:xr/layer? node) (nil? (:regions node)))
                                      (let [metadata (:op/meta node)
                                            id (or (:node-id node) (:node-id metadata) (:layer/id node))]
                                        (assoc node :node-id id
                                               :touch-action (get node :touch-action (:touch-action metadata))
                                               :interaction/path (or (:interaction/path node)
                                                                     (:interaction/path metadata)
                                                                     [(assoc (select-keys metadata [:recognizers :touch-action])
                                                                             :node-id id)])
                                               :regions [node]))
                                      node))
                                  (:nodes value))
                      validated
                      (reduce (fn [acc node]
                                (let [path-result (validate-path-declarations
                                                    (:interaction/path node)
                                                    (:node-id node)
                                                    (:seen acc))
                                      node' (assoc node
                                                   :interaction/path
                                                   (:path path-result))
                                      node-result (validate-node node')]
                                  {:regions (into (:regions acc)
                                                  (:regions node-result)),
                                   :diagnostics
                                   (-> (:diagnostics acc)
                                       (into (:diagnostics path-result))
                                       (into (:diagnostics node-result))),
                                   :seen (:seen path-result)}))
                              {:regions [], :diagnostics [], :seen #{}}
                              nodes)
                      installed (assoc adopted
                                       :geometry
                                       {:active value,
                                        :regions (:regions validated),
                                        :node-metas (node-meta-index nodes)})
                      ;; Reconcile declarative :focus/trap? modal stack
                      {trap-state :state, trap-event :event,
                       dismissed :dismissed, active-trap :active}
                      (policies/reconcile-traps-on-geometry installed)
                      ;; Cancel active pointer captures invalidated by modal
                      ;; trap appearance or newly intercepting ancestors
                      [cap-state cap-outputs]
                      (pointer/cancel-invalidated-captures trap-state rt-seq)
                      ;; Resolve initial / restored focus on modal push, pop,
                      ;; or initial :focus/default? when focus is nil
                      [focus-state focus-outputs]
                      (case trap-event
                        :pushed
                        (let [candidates (filterv #(policies/node-in-trap? cap-state % active-trap)
                                                  (policies/eligible-focus-nodes cap-state))
                              initial (policies/select-initial-focus candidates)]
                          (cond
                            (and initial
                                 (not= (:node-id initial) (get-in cap-state [:focus :node-id])))
                            (keyboard/set-focus cap-state rt-seq
                                                {:focus/id (:node-id initial),
                                                 :node-id (:node-id initial)})

                            ;; No eligible target in the incoming modal: clear
                            ;; stale focus left outside it by the outgoing frame.
                            (and (nil? initial)
                                 (some? (get-in cap-state [:focus :id]))
                                 (not (policies/focus-in-trap? cap-state active-trap)))
                            (keyboard/clear-focus-and-keys cap-state rt-seq :focus-lost true)

                            :else [cap-state []]))

                        :popped
                        (if-let [target (policies/resolve-restored-focus
                                          cap-state dismissed active-trap)]
                          (if (not= (:node-id target) (get-in cap-state [:focus :node-id]))
                            (keyboard/set-focus cap-state rt-seq
                                                {:focus/id (:node-id target),
                                                 :node-id (:node-id target)})
                            [cap-state []])
                          (if (some? (get-in cap-state [:focus :id]))
                            (keyboard/clear-focus-and-keys cap-state rt-seq :focus-lost true)
                            [cap-state []]))

                        ;; :unchanged — initialize focus when it is nil or
                        ;; outside the active trap (e.g. an empty incoming
                        ;; modal later presents its controls); without a trap,
                        ;; only nil focus with a :focus/default? initializes.
                        (if (and active-trap
                                 (not (policies/focus-in-trap? cap-state active-trap)))
                          (let [candidates (filterv #(policies/node-in-trap? cap-state % active-trap)
                                                    (policies/eligible-focus-nodes cap-state))
                                initial (policies/select-initial-focus candidates)]
                            (if initial
                              (keyboard/set-focus cap-state rt-seq
                                                  {:focus/id (:node-id initial),
                                                   :node-id (:node-id initial)})
                              [cap-state []]))
                          (if (nil? (get-in cap-state [:focus :node-id]))
                            (let [all-nodes (policies/eligible-focus-nodes cap-state)
                                  defaults (filter :default? all-nodes)]
                              (if (seq defaults)
                                (let [initial (policies/select-initial-focus defaults)]
                                  (keyboard/set-focus cap-state rt-seq
                                                      {:focus/id (:node-id initial),
                                                       :node-id (:node-id initial)}))
                                [cap-state []]))
                            [cap-state []])))
                      ;; presentation changes re-resolve tracked hover
                      ;; positions: enter/leave fire without pointer movement
                      {hover-state :state, hover-outputs :outputs}
                      (pointer/refresh-hovers focus-state frame-id)]
                  {:state hover-state,
                   :outputs (-> (vec (:diagnostics validated))
                                (into cap-outputs)
                                (into focus-outputs)
                                (into hover-outputs))}))))


(defn- step-profile
  [state value]
  (let [{:keys [generation-id profile-id capabilities thresholds]} value
        {adopted :state, fault :fault}
        (fault/adopt-or-stale-generation state generation-id)]
    (cond (some? fault) {:state state, :outputs [fault]}
          (or (nil? profile-id) (not (integer? profile-id)))
          {:state state,
           :outputs [(fault/diagnostic :dao.gui.event/profile-mismatch
                                       :error
                                       :malformed-profile)]}
          (contains? (:profiles adopted) profile-id)
          {:state state,
           :outputs [(fault/diagnostic :dao.gui.event/profile-mismatch
                                       :error :duplicate-profile-id
                                       :profile-id profile-id)]}
          ;; profile ids are unique and monotonically increasing within one
          ;; generation; a regressing id is rejected without installing it
          (and (some? (:latest-profile-id adopted))
               (< profile-id (:latest-profile-id adopted)))
          {:state state,
           :outputs [(fault/diagnostic :dao.gui.event/profile-mismatch
                                       :error :regressing-profile-id
                                       :profile-id profile-id)]}
          :else {:state (-> adopted
                            (assoc-in [:profiles profile-id]
                                      (cond-> {:profile-id profile-id,
                                               :capabilities (set capabilities),
                                               :thresholds (or thresholds {})}
                                        (contains? value :keymap/profile)
                                        (assoc :keymap/profile (:keymap/profile value))))
                            (assoc :latest-profile-id profile-id)),
                 :outputs []})))


(defn- clear-generation-state
  [state generation-id]
  (let [[timers timer-effects] (fault/scheduled-timer-cancels (:timers state))]
    {:state (assoc state
                   :generation-id generation-id
                   :active-coordinate-space-id nil
                   :coordinate-spaces {}
                   :geometry {:active nil}
                   :profiles {}
                   :latest-profile-id nil
                   :pointers {}
                   :arenas {}
                   :timers timers
                   :last-input-seq nil
                   :last-keyboard-seq nil
                   :last-text-seq nil
                   :foreign-yields {}
                   :foreign-yield-order []
                   :last-wheel-seq nil),
     :outputs timer-effects}))


(defn- step-reset
  [state runtime-input]
  (let [value (:runtime/value runtime-input)
        [st outs] (keyboard/clear-focus-and-keys state
                                                 (:runtime/seq runtime-input)
                                                 :reset
                                                 false)
        ;; reset invalidates hover hit resolution: the pending leave
        ;; transitions are observable before the generation state clears
        [h-st h-outs] (pointer/clear-hovers st)
        {gen-st :state, gen-outs :outputs}
        (clear-generation-state (dissoc h-st :gamepad-held :last-gamepad-seq :last-xr-seq
                                        :focus-trap-stack) (:generation-id value))
        {next-state :state, lock-outs :outputs} (lock/release gen-st :reset (:runtime/seq runtime-input))]
    {:state next-state, :outputs (into (into (into outs h-outs) gen-outs) lock-outs)}))


(defn- step-coordinate-space-change
  [state runtime-input]
  (let [value (:runtime/value runtime-input)
        {:keys [generation-id old-coordinate-space-id coordinate-space-id
                viewport]}
        value
        {adopted :state, fault :fault}
        (fault/adopt-or-stale-generation state generation-id)]
    (cond
      (some? fault) {:state state, :outputs [fault]}
      (not (and (map? viewport)
                (fault/finite-number? (:width viewport))
                (fault/finite-number? (:height viewport))
                (pos? (:width viewport))
                (pos? (:height viewport))))
      {:state state,
       :outputs [(fault/diagnostic :dao.gui.event/coordinate-space-mismatch
                                   :error :invalid-viewport
                                   :coordinate-space-id coordinate-space-id)]}
      (not= old-coordinate-space-id (:active-coordinate-space-id adopted))
      {:state state,
       :outputs [(fault/diagnostic :dao.gui.event/coordinate-space-mismatch
                                   :error :old-space-mismatch
                                   :coordinate-space-id coordinate-space-id)]}
      :else (let [[cancel-state cancel-outputs]
                  (pointer/cancel-all-arenas adopted :coordinate-space-change)
                  [timers timer-effects] (fault/scheduled-timer-cancels
                                           (:timers cancel-state))
                  ;; positions no longer resolve in the old space: hover
                  ;; tracking drops with observable leaves
                  [space-state space-outputs]
                  (pointer/clear-hovers
                    (-> cancel-state
                        (assoc :active-coordinate-space-id coordinate-space-id)
                        (update :coordinate-spaces
                                assoc
                                coordinate-space-id
                                {:id coordinate-space-id,
                                 :viewport {:width (:width viewport),
                                            :height (:height viewport)}})
                        (assoc :geometry {:active nil})
                        ((fn [s]
                           (let [kept (filterv #(= :command (:source %))
                                               (or (:focus-trap-stack s) []))]
                             (if (seq kept)
                               (assoc s :focus-trap-stack kept)
                               (dissoc s :focus-trap-stack)))))
                        (assoc :timers timers)
                        (dissoc :last-xr-seq)))]
              {:state space-state,
               ;; the arena cancellations are observable output, not an
               ;; implementation detail: cancellation effects before
               ;; cancellation events before their dispatches
               :outputs (-> (vec cancel-outputs)
                            (into timer-effects)
                            (into space-outputs))}))))


(defn- step-input-loss
  [state runtime-input]
  (let [value (:runtime/value runtime-input)
        ;; The terminal reports packet facts only; the runtime maps
        ;; affected pointers to arenas and cancels them. Without a provable
        ;; pointer set every active arena in the generation is cancelled.
        affected (set (:affected-pointer-ids value))
        arena-ids (if (seq affected)
                    (set (keep (fn [[_pid pointer]] (:arena-id pointer))
                               (select-keys (:pointers state) affected)))
                    (set (keys (:arenas state))))
        [cancelled outputs]
        (pointer/cancel-arenas state :input-loss arena-ids value)
        [k-cancelled k-outputs] (keyboard/clear-focus-and-keys cancelled
                                                               (:runtime/seq
                                                                 runtime-input)
                                                               :input-loss
                                                               false)
        [h-st h-outs] (pointer/clear-hovers k-cancelled)
        {next-state :state, lock-outs :outputs} (lock/release h-st :input-loss (:runtime/seq runtime-input))]
    ;; pointer cancels precede keyboard cancels in input-loss
    {:state (dissoc next-state :gamepad-held),
     :outputs (-> (vec outputs) (into k-outputs) (into h-outs) (into lock-outs))}))


(defn- step-terminal
  [state runtime-input]
  (let [value (:runtime/value runtime-input)]
    (case (:message/kind value)
      :dao.terminal/reset (step-reset state runtime-input)
      :dao.terminal/coordinate-space-change
      (step-coordinate-space-change state runtime-input)
      :dao.terminal/input-loss (step-input-loss state runtime-input)
      :dao.terminal/pointer-lock-lost
      (let [generation-id (:generation-id value)
            stale (when (some? generation-id)
                    (:fault (fault/adopt-or-stale-generation state generation-id)))]
        (if stale
          {:state state, :outputs [stale]}
          (lock/release state (or (:reason value) :host) (:runtime/seq runtime-input))))
      :dao.terminal/focus-lost
      (let [focus (:focus state)]
        (if (and (= (:focus-id value) (:id focus))
                 (= (:generation-id value) (:generation-id state)))
          (let [[next-state outs] (keyboard/clear-focus-and-keys
                                    state
                                    (:runtime/seq runtime-input)
                                    :focus-lost
                                    false)]
            {:state next-state, :outputs outs})
          {:state state,
           :outputs [(fault/diagnostic :dao.gui.event/focus-mismatch
                                       :warning :focus-mismatch
                                       :focus-id (:focus-id value))]}))
      ;; rejection, frame-skipped, and protocol-error do not alter active
      ;; geometry or pointer capture
      {:state state, :outputs []})))


(defn- step-pointer
  [state runtime-input]
  (if (= :pointer-delta (get-in runtime-input [:runtime/value :input/kind]))
    (lock/delta state (:runtime/value runtime-input) (:runtime/seq runtime-input))
    (pointer/step-pointer state runtime-input)))


(defn- step-timer
  [state runtime-input]
  (pointer/step-timer state runtime-input))


(defn- step-foreign-surface
  [state {:keys [input/kind foreign/id attachment/gen] :as value}]
  (case kind
    :foreign-surface/gesture-yield (pointer/step-gesture-yield state value)
    {:state (cond
              (and (= :foreign-surface/attached kind) (some? id) (some? gen))
              (assoc-in state [:foreign-attachments id] gen)

              (and (= :foreign-surface/detached kind) (some? gen)
                   (= gen (get-in state [:foreign-attachments id])))
              (update state :foreign-attachments dissoc id)

              :else state),
     :outputs []}))


(def ^:private source-handlers
  {:subscription step-subscription,
   :control step-teardown,
   :geometry step-geometry,
   :profile step-profile,
   :terminal step-terminal,
   :pointer step-pointer,
   :keyboard navigation/step-keyboard,
   :timer step-timer,
   :wheel pointer/step-wheel,
   :text text/step-text,
   :gamepad navigation/step-gamepad,
   :xr pointer/step-xr,
   :foreign-surface step-foreign-surface})


;; ---------------------------------------------------------------------------
;; Total reducer
;; ---------------------------------------------------------------------------

(defn- tag-outputs
  [runtime-seq values]
  (vec (map-indexed (fn [i v]
                      (assoc v
                             :output/seq i
                             :runtime/seq runtime-seq))
                    values)))


(defn step
  "One canonical runtime input maps the interpreter value to the next
  interpreter value and an ordered vector of output values."
  [state runtime-input]
  (if (:closed state)
    {:state state, :outputs []}
    (if-not (valid-envelope? runtime-input)
      {:state state,
       :outputs (tag-outputs (:runtime/seq runtime-input)
                             [(if (= :xr (:runtime/source runtime-input))
                                (fault/diagnostic :dao.gui.event/malformed-xr-event
                                                  :error :malformed-xr-event)
                                (fault/diagnostic :dao.gui.event/unrecognized-event-kind
                                                  :error :malformed-runtime-input))])}
      (let [rt-seq (:runtime/seq runtime-input)
            time-us (:runtime/time-us runtime-input)
            source (:runtime/source runtime-input)
            value (:runtime/value runtime-input)]
        (if-not (kind-agrees-with-source? source value)
          {:state state,
           :outputs (tag-outputs rt-seq
                                 [(fault/diagnostic :dao.gui.event/unrecognized-event-kind
                                                    :error :unrecognized-event-kind)])}
          (if (and (some? (:last-runtime-time-us state))
                   (< time-us (:last-runtime-time-us state)))
            {:state state,
             :outputs (tag-outputs rt-seq
                                   [(fault/diagnostic
                                      :dao.gui.event/late-runtime-input
                                      :error
                                      :regressing-time)])}
            (let [priority (source-priority source value)]
              (if (and (= time-us (:last-runtime-time-us state))
                       (some? (:last-source-priority state))
                       (< priority (:last-source-priority state)))
                ;; the v2 equal-timestamp priority order binds the
                ;; multiplexer; a strictly regressing priority at one
                ;; timestamp is a protocol violation, not a reordering
                ;; instruction — the reducer never sorts
                {:state state,
                 :outputs (tag-outputs
                            rt-seq
                            [(fault/diagnostic
                               :dao.gui.event/late-runtime-input
                               :error
                               :source-priority-order
                               :runtime/source source)])}
                (if (and (= source :xr) (not (xr/valid-input? value)))
                  {:state state,
                   :outputs (tag-outputs rt-seq
                                         [(fault/diagnostic :dao.gui.event/malformed-xr-event
                                                            :error :malformed-xr-event)])}
                  (let [handler (get source-handlers source)
                        ;; All handlers except profile and foreign-surface consume
                        ;; the full envelope; those two handlers need only
                        ;; the value.
                        handler-args (if (contains? #{:pointer :keyboard :text :timer
                                                      :subscription :terminal
                                                      :control :wheel :gamepad :xr
                                                      :geometry}
                                                    source)
                                       [state runtime-input]
                                       [state value])
                        {handler-state :state, outputs :outputs}
                        (apply handler handler-args)]
                    {:state (assoc handler-state
                                   :last-runtime-time-us time-us
                                   :last-runtime-seq rt-seq
                                   :last-source-priority priority),
                     :outputs (tag-outputs rt-seq
                                           (foreign/focused-effects state handler-state
                                                                    rt-seq outputs))}))))))))))


(defn replay
  "Fold step over a sequence of canonical runtime inputs, collecting all
  outputs in input order."
  [state inputs]
  (reduce (fn [{:keys [state outputs]} input]
            (let [{next-state :state, out :outputs} (step state input)]
              {:state next-state, :outputs (into (vec outputs) out)}))
          {:state state, :outputs []}
          inputs))


;; ---------------------------------------------------------------------------
;; Binding
;; ---------------------------------------------------------------------------

(def output-destinations
  "The seven runtime-owned output streams of one binding."
  [:effects :trace :pointer :keyboard :gesture :dispatch :diagnostic])


(defn- route-destination
  "Destination stream key of one reducer output. Routing never reorders:
  pending records keep complete reducer-output order. Wheel events use
  the targeted pointer stream. Committed text and IME preedit use the
  targeted keyboard stream."
  [output]
  (cond (:diagnostic/kind output) :diagnostic
        (:dispatch/kind output) :dispatch
        (:effect/kind output) :effects
        (= :gesture (:event/kind output)) :gesture
        (contains? #{:pointer :wheel :pointer-delta :pointer-lock-lost}
                   (:event/kind output)) :pointer
        (contains? #{:keyboard :text-commit :ime-preedit}
                   (:event/kind output)) :keyboard
        :else :trace))


(defn- enqueue-outputs
  [pending outputs]
  (into pending
        (map (fn [output]
               {:destination (route-destination output), :value output}))
        outputs))


(defn- park-interval-key
  "Identity of one parked interval: the same destination stream and the
  same head pending value."
  [destination value]
  [destination (:runtime/seq value) (:output/seq value)])


(defn- enter-park
  "Record the parked interval. On entry to a dispatch-stream interval,
  append one dispatch-backpressure diagnostic to the tail of the pending
  outputs for the causing runtime input; a full diagnostic stream later
  parks on that value without recursive diagnostics."
  [binding destination value]
  (let [interval (park-interval-key destination value)
        same-interval? (= interval (:park binding))
        binding (assoc binding :park interval)]
    (if (and (= :dispatch destination) (not same-interval?))
      (let [causing-seq (:runtime/seq value)
            assigned (keep (fn [entry]
                             (let [v (:value entry)]
                               (when (= causing-seq (:runtime/seq v))
                                 (:output/seq v))))
                           (:pending binding))
            diagnostic {:diagnostic/kind :dao.gui.event/dispatch-backpressure,
                        :severity :warning,
                        :reason :dispatch-stream-full,
                        :runtime/seq causing-seq,
                        :output/seq (inc (long (reduce max -1 assigned)))}]
        (update binding
                :pending
                conj
                {:destination :diagnostic, :value diagnostic}))
      binding)))


(defn- flush-pending
  "Append pending outputs in order until the queue empties or one parks.
  Appended values leave the queue and are never appended again. A nil
  destination stream is a permissive sink for that destination."
  [binding]
  (loop [binding binding]
    (let [pending (:pending binding)]
      (if (empty? pending)
        (assoc binding :park nil)
        (let [{:keys [destination value]} (first pending)
              stream (get-in binding [:outputs destination])]
          (if (nil? stream)
            (recur (update binding :pending subvec 1))
            (let [outcome (:dao.stream/outcome (ds/append! stream value))]
              (cond
                ;; only full parks: a transport may refuse transiently
                (= :dao.stream/full outcome)
                (enter-park binding destination value)
                (= :dao.stream/ok outcome)
                (recur (update binding :pending subvec 1))
                ;; closed, invalid-value, and transport-error mean the
                ;; output is gone: drop the value with one diagnostic
                ;; rather than parking on it or retrying
                :else (do (prn "dao.gui.event output gone; dropping pending"
                               {:destination destination, :outcome outcome})
                          (recur (update binding :pending subvec 1)))))))))))


(defn- close-outputs
  "Close every runtime-owned output stream. The input stream is owned by
  the multiplexer and is never closed here."
  [binding]
  (doseq [k output-destinations]
    (when-let [stream (get-in binding [:outputs k])] (ds/close! stream)))
  (assoc binding :closed? true))


(defn advance
  "The public binding driver over DaoStream v2 handles. Retries pending
  output in order before reading; reads at most one runtime input per
  call; consumes it exactly once and retains the cursor even if its output
  subsequently parks; steps the total reducer and routes the ordered
  outputs to their destination streams. Returns {:binding next-binding
  :status ...} where status is :advanced, :parked, :blocked, :end,
  :input-gap, :transport-error, or :closed; an :input-gap result also
  carries :recovery-cursor, the cursor the gap outcome carried. After one
  valid teardown input is fully flushed the binding closes all seven
  runtime-owned outputs; later inputs are ignored. A terminal input
  outcome is retained: later calls return :transport-error without
  reading again."
  [binding]
  (if (:closed? binding)
    {:binding binding, :status :closed}
    (let [flushed (flush-pending binding)]
      (cond
        (:park flushed) {:binding flushed, :status :parked}
        (:teardown? flushed) {:binding (close-outputs flushed), :status :closed}
        ;; the input lane died on a terminal outcome: report it again
        ;; without issuing another read
        (:input-error? flushed) {:binding flushed, :status :transport-error}
        :else
        (let [input (get-in binding [:inputs :runtime-input])
              {minted :dao.stream/cursor, mint-outcome :dao.stream/outcome}
              (when (nil? (:cursor binding))
                (ds/cursor input ds/anchor-oldest))]
          (if (and (some? mint-outcome)
                   (not= :dao.stream/ok mint-outcome))
            ;; the input handle cannot mint the origin cursor at all
            {:binding (if (= :dao.stream/closed mint-outcome)
                        flushed
                        (assoc flushed :input-error? true)),
             :status (if (= :dao.stream/closed mint-outcome)
                       :end
                       :transport-error)}
            (let [cursor (or (:cursor binding) minted)
                  result (ds/next input cursor)
                  ;; the minted origin cursor is retained even when the
                  ;; first read observes nothing: re-minting oldest after
                  ;; an eviction would silently skip the gap
                  binding' (assoc flushed :cursor cursor)]
              (case (:dao.stream/outcome result)
                :dao.stream/ok
                (let [{next-state :state, outputs :outputs}
                      (step (:state flushed) (:dao.stream/value result))
                      stepped (assoc binding'
                                     :state next-state
                                     :cursor (:dao.stream/cursor result)
                                     :pending (enqueue-outputs
                                                (:pending flushed)
                                                outputs)
                                     :teardown? (boolean
                                                  (:closed next-state)))
                      flushed' (flush-pending stepped)]
                  (cond (:park flushed') {:binding flushed', :status :parked}
                        (:teardown? flushed')
                        {:binding (close-outputs flushed'), :status :closed}
                        :else {:binding flushed', :status :advanced}))
                :dao.stream/blocked {:binding binding', :status :blocked}
                :dao.stream/end {:binding binding', :status :end}
                ;; a bare gap cannot construct the canonical input-loss
                ;; envelope: report the transport's recovery cursor
                ;; without advancing the binding's own cursor
                :dao.stream/gap {:binding binding',
                                 :status :input-gap,
                                 :recovery-cursor (:dao.stream/cursor result)}
                ;; cursor-mismatch, invalid-cursor, and transport-error:
                ;; a binding that retried a dead cursor forever is the
                ;; spin the runtime plan's classifier forbids, so the
                ;; terminal outcome is retained and never re-read
                {:binding (assoc binding' :input-error? true),
                 :status :transport-error}))))))))


(defn recover-input-gap
  "Resume a binding after a transport-owned input-loss envelope.

  The caller supplies a cursor positioned after the discarded input — the
  recovery cursor an :input-gap advance result carried, or any cursor the
  host minted on the input stream; it is never a fabricated position. The
  envelope is interpreted normally, so active pointer arenas and held keys
  are cancelled and the cancellation outputs remain ordered with pending
  output. This is deliberately separate from `advance`: a bare stream gap
  does not contain enough information to recover by itself. The fresh
  cursor clears any retained terminal input outcome: the host has
  re-established the input lane."
  [binding cursor runtime-input]
  (let [{next-state :state, outputs :outputs} (step (:state binding)
                                                    runtime-input)]
    (assoc binding
           :state next-state
           :cursor cursor
           :pending (enqueue-outputs (:pending binding) outputs)
           :teardown? (boolean (:closed next-state))
           :input-error? false
           :park nil)))


(defn bind
  "Data-oriented public constructor. Creates no ambient singleton, host
  thread, callback, or waiter registration. The binding value carries the
  input stream and read cursor, the seven output streams, the immutable
  interpreter state, the ordered pending-output queue, teardown and
  parked-interval state, and an :offer function exposing the total reducer
  for direct replay. The spec's optional :cursor is the initial read
  cursor; without one the first advance mints :dao.stream/oldest. Origin
  observation from that mint is a timing discipline holding only when the
  first advance itself happens before production begins, not a property
  bind guarantees by having been called early (see dao.gui.event.md's
  Binding Contract)."
  [{:keys [inputs outputs cursor], :as _spec}]
  (letfn [(make
            [state cursor pending teardown?]
            {:dao.gui.event/binding-version state-version,
             :inputs inputs,
             :outputs outputs,
             :state state,
             :cursor cursor,
             :pending pending,
             :teardown? teardown?,
             :closed? false,
             :input-error? false,
             :park nil,
             :offer (fn [runtime-input]
                      (let [{next-state :state, out :outputs}
                            (step state runtime-input)]
                        {:binding (make next-state cursor pending teardown?),
                         :outputs out}))})]
    (make (initial-state) cursor [] false)))
