(ns datomworld.demo.earth-moon-vm
  "Linearized yin.vm driver for the portable Earth/Moon Boundary 1 session.
   Modeled directly on `dao.star.cart`: compiles the Boundary 1 session loop
   onto `yin.vm.debruijn.register` (default), `yin.vm.debruijn.stack`, or
   `yin.vm.semantic`. Reads Boundary 1 facts from the cap-64 `facts`
   `dao.stream` via `(stream/next! fc)` (parking cleanly on
   `:dao.stream/blocked`) and emits Boundary 1 requests (`:earth-moon/open`,
   `:earth-moon/read-asset`, `:earth-moon/render`, `:earth-moon/capture`,
   `:earth-moon/close`) onto `requests` via `(stream/put! requests req)`.

   All values held inside VM registers and continuations — including the
   `dao.gui.event` recognizer state — are 100% plain machine data
   (`yin.vm/machine-data?`), and all `em/*` primitives are genuinely `:pure`
   with `:host-state :none`, enabling lossless UCF continuation lift/lower
   migration across VMs (including mid-gesture drags, scrubs, and resized
   coordinate spaces) via `yin.vm.ucf.holder.kernel`."
  (:require [clojure.walk :as walk]
            [dao.gui.event :as event]
            [dao.host.bytes :as bytes]
            [dao.jing :as jing]
            [dao.stream :as stream]
            [datomworld.demo.earth-moon-input :as input]
            [datomworld.demo.earth-moon-session :as session]
            [yang.clojure :as clj]
            [yin.vm :as vm]
            [yin.vm.debruijn.register :as register]
            [yin.vm.debruijn.stack :as stack]
            [yin.vm.engine :as engine]
            [yin.vm.semantic :as semantic]
            [yin.vm.semantic.code :as code]
            [yin.vm.semantic.layout :as layout]
            [yin.vm.semantic.linearize :as linearize]
            [yin.vm.ucf.holder.kernel :as holder-kernel]))


;; =============================================================================
;; Linearized yin.vm program (modeled on dao.star.cart)
;; =============================================================================

(def session-forms
  "Pure linearized Earth/Moon Boundary 1 session loop:
   opens a cursor on `facts`, emits any ready Boundary 1 requests onto
   `requests`, halts cleanly once `:closed`/`:close-failed`/`:failed`, or parks
   on `(stream/next! fc)` waiting for the next Boundary 1 fact."
  '(let [fc (stream/cursor facts)]
     (loop [state (em/initial config)]
       (let [step (em/prepare state)
             state1 (get step :state)
             reqs (get step :requests)]
         (loop [rs reqs]
           (if (empty? rs)
             nil
             (let [_ (stream/put! requests (first rs))]
               (recur (rest rs)))))
         (if (em/done? state1)
           state1
           (let [fact (stream/next! fc)]
             (if (nil? fact)
               state1
               (let [state2 (em/consume state1 fact)]
                 (recur state2)))))))))


(defn- lower-stream-ops
  "Lower `stream/cursor`, `stream/next!`, and `stream/put!` application nodes
   into canonical `:stream/cursor`, `:stream/next`, and `:stream/put` AST nodes."
  [ast]
  (walk/postwalk
    (fn [node]
      (if (and (map? node)
               (= :application (:type node))
               (= :variable (get-in node [:operator :type])))
        (let [op (get-in node [:operator :name])
              args (:operands node)]
          (case op
            stream/cursor {:type :stream/cursor :source (first args)}
            stream/next! {:type :stream/next :source (first args)}
            stream/put! {:type :stream/put :target (first args) :val (second args)}
            node))
        node))
    ast))


(defn compile-session-source
  "Compile `session-forms` into `{:vector v :source-index {A #{tree-addr}}}`."
  []
  (let [ast (lower-stream-ops (clj/compile session-forms))
        v (:vector (linearize/project ast))]
    {:vector v
     :source-index {(jing/segment-key v) #{(jing/segment-key [:yin/tree ast])}}}))


(defn compile-session-vector
  "Compile `session-forms` into a canonical semantic program vector."
  []
  (:vector (compile-session-source)))


;; =============================================================================
;; Plain-data session state transitions & pure dao.gui.event reduction
;; =============================================================================

(def default-config
  {:mode :window
   :drag-action :orbit
   :load-assets? true
   :frames nil
   :auto-close? false
   :capture-oracle? true
   :window-oracle? false})


(defn initial-state
  "Construct the initial plain-data Boundary 1 session state for `config`."
  [config]
  (merge (session/initial)
         {:vm/rev 0
          :vm/config (merge default-config (or config {}))
          :vm/assets-requested? false
          :vm/reissue-assets []
          :vm/render-pending? false
          :vm/render-requested? false
          :vm/offscreen-rendered 0
          :vm/oracle-stage nil
          :vm/oracle-render-id nil
          :vm/captured nil
          :vm/manual-queue []
          :vm/gesture-seq 0
          :vm/gesture-dispatches []}))


(defn done-state?
  "True when the Boundary 1 session has reached a terminal phase."
  [state]
  (contains? #{:closed :close-failed :failed} (:phase state)))


(def ^:private dropped ::dropped)


(defn- sanitize-value
  "Recursively project `v` into strict `yin.vm/machine-data?` plain data.
   Non-portable host objects (byte arrays, exceptions, JS objects, functions,
   atoms, metadata) are stripped."
  [v]
  (cond
    (nil? v) nil
    (bytes/bytes? v) dropped
    (or (boolean? v) (number? v) (string? v) (keyword? v)) v
    (symbol? v) (if (meta v) (with-meta v nil) v)
    (map? v)
    (reduce-kv (fn [acc k val]
                 (let [k' (sanitize-value k)
                       v' (sanitize-value val)]
                   (if (and (not= dropped k') (not= dropped v'))
                     (assoc acc k' v')
                     acc)))
               {}
               v)
    (vector? v)
    (reduce (fn [acc item]
              (let [x (sanitize-value item)]
                (if (not= dropped x) (conj acc x) acc)))
            []
            v)
    (set? v)
    (reduce (fn [acc item]
              (let [x (sanitize-value item)]
                (if (not= dropped x) (conj acc x) acc)))
            #{}
            v)
    (sequential? v)
    (reduce (fn [acc item]
              (let [x (sanitize-value item)]
                (if (not= dropped x) (conj acc x) acc)))
            []
            v)
    :else dropped))


(defn- assoc-sanitized
  [m k v]
  (let [v' (sanitize-value v)]
    (if (not= dropped v')
      (assoc m k v')
      m)))


(defn- project-reply
  [fact]
  (let [data-len (when (and (contains? fact :data) (bytes/bytes? (:data fact)))
                   (bytes/length (:data fact)))
        pixels-len (when (and (contains? fact :pixels) (bytes/bytes? (:pixels fact)))
                     (bytes/length (:pixels fact)))
        tex (when (map? (:texture fact)) (:texture fact))
        base (reduce (fn [acc k]
                       (if (contains? fact k)
                         (assoc-sanitized acc k (get fact k))
                         acc))
                     {}
                     [:fact :id :epoch :status :metrics :message
                      :width :height :source-id :byte-length])]
    (cond-> base
      (some? data-len) (assoc :byte-length data-len)
      (some? pixels-len) (assoc :byte-length pixels-len)
      (and tex (contains? tex :width)) (assoc-sanitized :width (:width tex))
      (and tex (contains? tex :height)) (assoc-sanitized :height (:height tex))
      (and tex (contains? tex :source-id)) (assoc-sanitized :source-id (:source-id tex)))))


(defn sanitize-fact
  "Project a host Boundary 1 fact into strict `yin.vm/machine-data?` plain data
   using explicit portable projections per fact kind. Raw binary/texture
   payloads and host diagnostics (`:data`, `:pixels`, `:lowered`, `:error`,
   `:texture`, `:facts`, `:result`) stay exclusively on the host."
  [fact]
  (if-not (map? fact)
    (let [v (sanitize-value fact)]
      (when (not= dropped v) v))
    (case (:fact fact)
      :earth-moon/surface
      (-> {:fact :earth-moon/surface
           :available? (boolean (:available? fact))}
          (assoc-sanitized :epoch (:epoch fact))
          (assoc-sanitized :metrics (:metrics fact)))

      :earth-moon/tick
      (cond-> (-> {:fact :earth-moon/tick}
                  (assoc-sanitized :epoch (:epoch fact))
                  (assoc-sanitized :time-ms (:time-ms fact)))
        (contains? fact :scripted-seconds)
        (assoc-sanitized :scripted-seconds (:scripted-seconds fact)))

      :earth-moon/input
      (-> {:fact :earth-moon/input}
          (assoc-sanitized :epoch (:epoch fact))
          (assoc-sanitized :packet (:packet fact)))

      :earth-moon/stop
      (-> {:fact :earth-moon/stop}
          (assoc-sanitized :epoch (:epoch fact)))

      :earth-moon/command
      (let [args (sanitize-value (or (:args fact) {}))]
        (-> {:fact :earth-moon/command
             :args (if (map? args) args {})}
            (assoc-sanitized :op (:op fact))))

      ;; :earth-moon/reply or raw host reply maps (e.g. sanitize-vm-reply)
      (project-reply fact))))


(def ^:private max-gesture-dispatches 32)


(defn- record-gesture-dispatches
  "Append recognizer-produced gesture `events` to the bounded plain-data
   `:vm/gesture-dispatches` log, tagging each with a monotonic `:vm/gesture-seq`
   and retaining only the latest `max-gesture-dispatches`. This is the portable
   observation surface for VM gesture telemetry (the mutable input runtime is
   `nil` under `:yin-vm`); it records recognizer evidence, not inferred camera
   movement."
  [state events]
  (let [seq0 (or (:vm/gesture-seq state) 0)
        entries (->> events
                     (map-indexed (fn [i evt]
                                    (sanitize-value (assoc evt :vm/gesture-seq (+ seq0 i 1)))))
                     (filterv #(not= dropped %)))
        log (into (or (:vm/gesture-dispatches state) []) entries)
        log (if (> (count log) max-gesture-dispatches)
              (into [] (subvec log (- (count log) max-gesture-dispatches)))
              log)]
    (assoc state
           :vm/gesture-seq (+ seq0 (count events))
           :vm/gesture-dispatches log)))


(defn- pump-input-pure
  "Purely advance `dao.gui.event/step` over any pending envelopes in
   `(:input state)`. Keeps the plain-data `dao.gui.event` state directly in
   `[:input :event-state]` with zero host atoms or ringbuffers, and records any
   recognizer-produced `:gesture` dispatches in `:vm/gesture-dispatches`."
  [state]
  (if (and (= :ready (:phase state))
           (:input state)
           (seq (get-in state [:input :pending])))
    (let [inp (:input state)
          w (:width (input/viewport (:metrics inp)))
          drag-action (:drag-action inp :scrub)
          {:keys [event-state playback gestures]}
          (reduce
            (fn [{:keys [event-state playback gestures]} envelope]
              (let [{next-ev :state outs :outputs} (event/step event-state envelope)
                    {next-playback :playback new-gestures :gestures}
                    (reduce
                      (fn [{:keys [playback gestures]} out]
                        (when (and (:diagnostic/kind out) (= :error (:severity out)))
                          (throw (ex-info "dao.gui.event diagnostic error" out)))
                        (if (:dispatch/kind out)
                          (let [evt (:event out)]
                            (case (:event/kind evt)
                              :gesture {:playback (input/reduce-gesture playback evt w drag-action)
                                        :gestures (conj gestures evt)}
                              :keyboard {:playback (input/reduce-keyboard playback evt)
                                         :gestures gestures}
                              {:playback playback :gestures gestures}))
                          {:playback playback :gestures gestures}))
                      {:playback playback :gestures []}
                      outs)]
                {:event-state next-ev
                 :playback next-playback
                 :gestures (into gestures new-gestures)}))
            {:event-state (or (:event-state inp) (event/initial-state))
             :playback (:playback inp)
             :gestures []}
            (:pending inp))]
      (cond-> (assoc state :input (assoc inp
                                         :pending []
                                         :event-state event-state
                                         :playback playback))
        (seq gestures)
        (record-gesture-dispatches gestures)))
    state))


(defn- consume-fact
  [state fact]
  (let [cfg (:vm/config state)
        next-state
        (if (and (= :manual (:mode cfg))
                 (= :earth-moon/command (:fact fact)))
          (update state :vm/manual-queue conj {:op (:op fact) :args (or (:args fact) {})})
          (let [pending-req (when (= :earth-moon/reply (:fact fact))
                              (get-in state [:pending (:id fact)]))
                reply-for-pending? (and (some? pending-req)
                                        (= (:epoch fact) (:epoch pending-req)))
                matched-reply? (and reply-for-pending?
                                    (= (:epoch fact) (:epoch state)))
                surface-bump? (and (= :ready (:phase state))
                                   (= :earth-moon/surface (:fact fact))
                                   (> (:epoch fact) (:epoch state)))
                reissue-assets (if surface-bump?
                                 (vec (keep #(when (= :earth-moon/read-asset (:op %))
                                               (:asset %))
                                            (vals (:pending state))))
                                 [])
                state0 (session/consume state fact)
                state1 (pump-input-pure state0)
                state2 (cond-> state1
                         ;; Preserve physical GPU submission ownership across surface resize:
                         ;; keep :vm/render-pending? true until the in-flight render settles,
                         ;; and mark a render requested so the new epoch renders once idle.
                         (and surface-bump? (:vm/render-pending? state1))
                         (assoc :vm/render-requested? true)

                         (seq reissue-assets)
                         (update :vm/reissue-assets into reissue-assets)

                         (and (= :ready (:phase state1))
                              (= :earth-moon/tick (:fact fact))
                              (= (:epoch fact) (:epoch state1))
                              (not= :manual (:mode cfg)))
                         (assoc :vm/render-requested? true)

                         ;; Clear :vm/render-pending? when the in-flight render settles
                         ;; (including stale-epoch replies after a surface resize).
                         (and reply-for-pending? (= :earth-moon/render (:op pending-req)))
                         (assoc :vm/render-pending? false)

                         (and matched-reply?
                              (= :earth-moon/render (:op pending-req))
                              (= :failed (:status fact)))
                         (assoc :stop? true :vm/failed-reply fact)

                         (and matched-reply?
                              (= :earth-moon/capture (:op pending-req)))
                         (assoc :vm/captured fact :vm/oracle-stage :done))
                state3 (if (and matched-reply?
                                (= :earth-moon/render (:op pending-req))
                                (= :offscreen-submitted (:status fact)))
                         (if (and (= :oracle-render (:vm/oracle-stage state2))
                                  (= (:id fact) (:vm/oracle-render-id state2)))
                           (assoc state2 :vm/oracle-stage :capture)
                           (let [n (inc (:vm/offscreen-rendered state2))
                                 target (or (:frames cfg) 1)]
                             (cond-> (assoc state2 :vm/offscreen-rendered n)
                               (and (= :offscreen (:mode cfg))
                                    (:capture-oracle? cfg)
                                    (>= n target))
                               (assoc :vm/oracle-stage :render))))
                         state2)]
            state3))]
    (update next-state :vm/rev (fnil inc 0))))


(defn- queue-request
  [[state reqs] op data]
  (let [[next-state req] (session/request state op data)]
    [next-state (conj reqs req)]))


(defn- prepare-step
  [state]
  (let [cfg (:vm/config state)
        mode (:mode cfg)
        [next-state reqs]
        (cond
          (= :manual mode)
          (reduce (fn [acc {:keys [op args]}]
                    (queue-request acc op args))
                  [(assoc state :vm/manual-queue []) []]
                  (:vm/manual-queue state))

          (= :new (:phase state))
          (queue-request [state []]
                         :earth-moon/open
                         (cond-> {:mode mode
                                  :drag-action (or (:drag-action cfg) :orbit)}
                           (:logical-size cfg) (assoc :logical-size (:logical-size cfg))
                           (:metrics cfg) (assoc :metrics (:metrics cfg))))

          (= :ready (:phase state))
          (let [limit-enforced? (or (:auto-close? cfg)
                                    (:window-oracle? cfg)
                                    (= :offscreen mode))
                frame-limit-hit? (and (= :window mode)
                                      limit-enforced?
                                      (some? (:frames cfg))
                                      (>= (:presented-count state) (:frames cfg)))
                should-oracle? (and (= :window mode)
                                    (:window-oracle? cfg)
                                    frame-limit-hit?
                                    (not (:stop? state))
                                    (nil? (:vm/oracle-stage state)))
                should-close? (or (:stop? state)
                                  (and frame-limit-hit?
                                       (:auto-close? cfg)
                                       (or (not (:window-oracle? cfg))
                                           (= :done (:vm/oracle-stage state))))
                                  (and (= :offscreen mode)
                                       (= :done (:vm/oracle-stage state))))]
            (cond
              should-close?
              (queue-request [state []] :earth-moon/close {})

              (and (:load-assets? cfg) (not (:vm/assets-requested? state)))
              (-> [(assoc state :vm/assets-requested? true) []]
                  (queue-request :earth-moon/read-asset {:asset :earth})
                  (queue-request :earth-moon/read-asset {:asset :moon}))

              (seq (:vm/reissue-assets state))
              (reduce (fn [acc asset]
                        (queue-request acc :earth-moon/read-asset {:asset asset}))
                      [(assoc state :vm/reissue-assets []) []]
                      (:vm/reissue-assets state))

              (and (= :capture (:vm/oracle-stage state))
                   (some? (:last-offscreen state)))
              (queue-request [(assoc state :vm/oracle-stage :capturing) []]
                             :earth-moon/capture
                             {:render-id (:last-offscreen state)})

              (and (or should-oracle? (= :render (:vm/oracle-stage state)))
                   (:available? state)
                   (not (:vm/render-pending? state)))
              (let [oracle-frame (session/frame
                                   (assoc-in state [:input :playback] input/initial-playback))
                    [s1 req] (session/request state :earth-moon/render
                                              {:frame oracle-frame
                                               :mode :offscreen})]
                [(assoc s1
                        :vm/render-pending? true
                        :vm/oracle-stage :oracle-render
                        :vm/oracle-render-id (:id req))
                 [req]])

              (and (:vm/render-requested? state)
                   (:available? state)
                   (not (:vm/render-pending? state))
                   (not frame-limit-hit?)
                   (nil? (:vm/oracle-stage state)))
              (let [s0 (assoc state :vm/render-requested? false :vm/render-pending? true)]
                (queue-request [s0 []]
                               :earth-moon/render
                               {:frame (session/frame state)
                                :mode mode}))

              :else [state []]))

          :else [state []])
        next-state (update next-state :vm/rev (fnil inc 0))]
    {:state next-state :requests reqs}))


(defn- pure-primitive
  [sym f arities]
  [sym (assoc (vm/primitive-profile sym :pure arities #{} :none)
              :yin.k/function f)])


(defn make-primitives
  "Build the UCF-portable primitive registry for the Earth/Moon `yin.vm`
   session. Every `em/*` primitive is genuinely `:pure` with `:host-state :none`
   and closes over zero mutable host state."
  ([] (make-primitives {}))
  ([_opts]
   (let [prims (merge vm/primitives
                      (into {}
                            [(pure-primitive 'em/initial initial-state [1])
                             (pure-primitive 'em/prepare prepare-step [1])
                             (pure-primitive 'em/consume consume-fact [2])
                             (pure-primitive 'em/done? done-state? [1])]))]
     {:primitives prims})))


;; =============================================================================
;; Observable session-state extraction from parked/halted VM machine
;; =============================================================================

(defn- session-state-map?
  [x]
  (and (map? x)
       (contains? x :phase)
       (contains? x :vm/config)))


(defn- collect-session-states
  [x]
  (cond
    (session-state-map? x) [x]
    (map? x) (mapcat collect-session-states (vals x))
    (sequential? x) (mapcat collect-session-states x)
    :else nil))


(defn extract-session-state
  "Extract the live plain-data Boundary 1 session state directly from a parked
   or halted `yin.vm` machine (`:register`, `:stack`, or `:semantic`)."
  [machine]
  (cond
    (nil? machine) nil
    (and (:halted? machine) (session-state-map? (:value machine)))
    (:value machine)

    :else
    (let [candidates (mapcat
                       (fn [w]
                         (concat (collect-session-states (:env w))
                                 (collect-session-states (:regs w))
                                 (collect-session-states (:stack w))
                                 (collect-session-states (:frames w))))
                       (:wait-set machine))]
      (when (seq candidates)
        (apply max-key #(or (:vm/rev %) -1) candidates)))))


(defn session-state
  "Return the current plain-data Boundary 1 session state for `session-vm`."
  [session-vm]
  (or (:state session-vm)
      (extract-session-state (:machine session-vm))))


;; =============================================================================
;; VM lifecycle & UCF continuation migration
;; =============================================================================

(defn make-session-vm
  "Create a parked Earth/Moon Boundary 1 session VM on `:register` (default),
   `:stack`, or `:semantic`, wired with local `facts` and `requests`
   `dao.stream` handles and plain-data `config`.

   Validates `config` against `yin.vm/machine-data?` before execution and runs
   until the VM emits its initial request (if autonomous) and parks cleanly on
   `(stream/next! fc)` (`:blocked? true`)."
  [{:keys [kernel facts requests config] :or {kernel :register config {}}}]
  (when-not (vm/machine-data? config)
    (throw (ex-info "Earth/Moon VM config must be machine data"
                    {:reason :non-machine-data-config})))
  (let [{:keys [vector source-index]} (compile-session-source)
        {:keys [primitives]} (make-primitives)
        vm0 (assoc (semantic/create-vm {:primitives primitives})
                   :capability-secret (str (random-uuid)))
        facts-ref (engine/issue-ref vm0 :stream-ref :earth-moon/facts)
        reqs-ref (engine/issue-ref vm0 :stream-ref :earth-moon/requests)
        env {'facts facts-ref 'requests reqs-ref 'config config}
        vm1 (-> vm0
                (assoc-in [:resources :earth-moon/facts] facts)
                (assoc-in [:resources :earth-moon/requests] requests)
                (assoc :env env :free-env env))
        parked (vm/run (semantic/load-vector vm1 vector code/contract))
        machine (case kernel
                  :semantic parked

                  :register
                  (let [r (register/create-vm {:bodies [] :instructions []}
                                              {:primitives primitives})
                        [space] (layout/machine-space parked)]
                    (holder-kernel/configure (layout/kernel-task parked r)
                                             {:kernel :register
                                              :kernel-space space
                                              :semantic-template parked}))

                  :stack
                  (let [s (stack/create-vm [] {:primitives primitives})
                        [space] (layout/machine-space parked)]
                    (holder-kernel/configure (layout/kernel-task parked s)
                                             {:kernel :stack
                                              :kernel-space space
                                              :semantic-template parked})))
        st (extract-session-state machine)
        base {:kernel kernel
              :machine machine
              :semantic-template parked
              :source-index source-index
              :primitives primitives
              :state st
              :state* (atom st)
              :close-input! (fn [] nil)
              :facts facts
              :requests requests}]
    (if (= :semantic kernel)
      base
      (let [[space] (layout/machine-space parked)]
        (assoc base :kernel-space space)))))


(defn step-vm
  "Resume a parked Earth/Moon session VM until it parks again on `facts` or
   halts cleanly. Returns an updated session VM map with live `:state`."
  ([session-vm] (step-vm session-vm nil))
  ([{:keys [machine state*] :as session-vm} fuel]
   (if (:halted? machine)
     session-vm
     (let [next-machine (holder-kernel/run machine fuel)
           st (extract-session-state next-machine)]
       (when state*
         (reset! state* st))
       (assoc session-vm :machine next-machine :state st)))))


(defn lift-session
  "Lift a parked Earth/Moon session VM into a portable UCF wire map via
   `yin.vm.ucf.holder.kernel/lift-task`."
  ([session-vm]
   (let [{:keys [facts requests]} session-vm]
     (lift-session session-vm
                   (fn [h]
                     (cond
                       (identical? h facts)
                       {:dao.stream/type :dao.stream/remote
                        :dao.stream/identity :earth-moon/facts}

                       (identical? h requests)
                       {:dao.stream/type :dao.stream/remote
                        :dao.stream/identity :earth-moon/requests}

                       :else nil)))))
  ([{:keys [machine source-index]} serve!]
   (holder-kernel/lift-task machine serve! {:source-index source-index})))


(defn lower-session
  "Lower a UCF wire map into a fresh receiver VM (`:register` default,
   `:stack`, or `:semantic`) attached to `facts` and `requests` streams.
   Immediately restores observable `:state` and `:state*` from the lowered
   continuation."
  [{:keys [kernel wire facts requests source-index semantic-template attach!]
    :or {kernel :register}}]
  (when (and (not= :semantic kernel) (nil? semantic-template))
    (throw (ex-info "lower-session requires :semantic-template for :register and :stack kernels"
                    {:reason :missing-semantic-template
                     :kernel kernel})))
  (let [{:keys [primitives]} (make-primitives)
        template (when semantic-template
                   (assoc semantic-template :primitives primitives))
        attach-fn (or attach!
                      (fn [desc]
                        (case (:dao.stream/identity desc)
                          :earth-moon/facts {:dao.stream/outcome :dao.stream/ok
                                             :dao.stream/handle facts}
                          :earth-moon/requests {:dao.stream/outcome :dao.stream/ok
                                                :dao.stream/handle requests}
                          {:dao.stream/outcome :dao.stream/refused
                           :yin.k/status :yin.k/unsatisfied
                           :yin.k/identity (:dao.stream/identity desc)})))
        receiver (case kernel
                   :semantic (semantic/create-vm {:primitives primitives
                                                  :attach-stream attach-fn})
                   :register (holder-kernel/configure
                               (register/create-vm {:bodies [] :instructions []}
                                                   {:primitives primitives})
                               {:kernel :register
                                :semantic-template template})
                   :stack (holder-kernel/configure
                            (stack/create-vm [] {:primitives primitives})
                            {:kernel :stack
                             :semantic-template template}))
        lowered (holder-kernel/lower-task receiver wire attach-fn {})
        configured (if (= :semantic kernel)
                     lowered
                     (let [[space] (layout/machine-space template)]
                       (holder-kernel/configure lowered
                                                {:kernel kernel
                                                 :kernel-space space
                                                 :semantic-template template})))
        st (extract-session-state configured)]
    {:machine configured
     :kernel kernel
     :semantic-template template
     :source-index source-index
     :primitives primitives
     :state st
     :state* (atom st)
     :close-input! (fn [] nil)
     :facts facts
     :requests requests}))


;; =============================================================================
;; Boundary 1 Host Bridge (zero protocol changes to host shells)
;; =============================================================================

(defn- drag-move-packet?
  [pkt]
  (and (= :input/pointer (:input/kind pkt))
       (= :move (:phase pkt))
       (not (and (= :mouse (:type pkt))
                 (zero? (or (:buttons pkt) 0))))))


(defn coalesce-input-packets
  "Filter out no-op hover mouse moves (mouse :move with :buttons 0 and no
   active contact for that pointer id) while updating active contact state
   incrementally across the batch. Coalesces consecutive active drag :move
   packets for the same pointer id without discarding discrete transitions
   (:down, :up, :cancel, or release-equivalent zero-button mouse moves)."
  ([packets] (coalesce-input-packets packets nil))
  ([packets active-contacts]
   (first
     (reduce
       (fn [[acc contacts] pkt]
         (if (= :input/pointer (:input/kind pkt))
           (let [id (:id pkt)
                 phase (:phase pkt)
                 ptype (:type pkt)
                 buttons (or (:buttons pkt) 0)
                 active? (contains? contacts id)
                 hover? (and (= :move phase)
                             (= :mouse ptype)
                             (zero? buttons)
                             (not active?))]
             (if hover?
               [acc contacts]
               (let [next-contacts
                     (cond
                       (and (= :down phase)
                            (or (not= :mouse ptype) (pos? (bit-and buttons 1))))
                       (conj contacts id)

                       (and active?
                            (or (= :up phase)
                                (= :cancel phase)
                                (and (= :mouse ptype) (zero? buttons))))
                       (disj contacts id)

                       :else contacts)
                     next-acc
                     (if (and (seq acc)
                              (drag-move-packet? (peek acc))
                              (drag-move-packet? pkt)
                              (= (:id (peek acc)) id))
                       (conj (pop acc) pkt)
                       (conj acc pkt))]
                 [next-acc next-contacts])))
           [(conj acc pkt) contacts]))
       [[] (set active-contacts)]
       packets))))


(def max-input-batch
  "Maximum input packets published into `yin.vm` per call; overflow carries over
   in arrival order to be serviced on subsequent ticks."
  256)


(defn bounded-input-batch
  "Split queued carry-over plus newly arrived `packets` into a bounded FIFO
   slice to publish now and the raw carry-over to retain for later ticks. Only
   the slice being published (at most `max-input-batch`) is coalesced against
   `active-contacts`; the carry-over stays in strict arrival order so a discrete
   event never jumps ahead of un-flushed overflow moves. Services retained
   backlog even when `packets` is empty."
  [queued packets active-contacts]
  (let [combined (into (vec queued) packets)
        n (count combined)]
    (if (> n max-input-batch)
      {:to-send (coalesce-input-packets (subvec combined 0 max-input-batch) active-contacts)
       :carry-over (subvec combined max-input-batch)}
      {:to-send (coalesce-input-packets combined active-contacts)
       :carry-over []})))


(defn drain-requests!
  "Read all pending Boundary 1 requests emitted by `yin.vm` onto `requests`
   using `request-cursor*` atom. Returns a vector of request maps."
  [requests request-cursor*]
  (loop [out []]
    (let [res (stream/next requests @request-cursor*)]
      (case (:dao.stream/outcome res)
        :dao.stream/ok
        (do
          (reset! request-cursor* (:dao.stream/cursor res))
          (recur (conj out (:dao.stream/value res))))
        :dao.stream/blocked out
        :dao.stream/end out
        (throw (ex-info "Earth/Moon VM request read failed" res))))))


(defn sanitize-and-validate-fact
  "Project `fact` into strict `yin.vm/machine-data?` plain data and validate it
   before stream admission. Rejects `nil` (or any payload that sanitizes to
   `nil`) so ordinary facts can never be conflated with `:dao.stream/end`."
  [fact]
  (when (nil? fact)
    (throw (ex-info "Earth/Moon VM fact must not be nil"
                    {:reason :nil-fact})))
  (let [clean (sanitize-fact fact)]
    (when (nil? clean)
      (throw (ex-info "Earth/Moon VM fact must not be nil"
                      {:reason :nil-fact})))
    (when-not (vm/machine-data? clean)
      (throw (ex-info "Earth/Moon VM fact must be machine data"
                      {:fact (when (map? clean) (:fact clean))})))
    clean))


(defn publish-fact!
  "Project `fact` into strict `yin.vm/machine-data?` plain data, validate it
   before stream admission, append onto `facts`, and wake `vm*`."
  [vm* facts fact]
  (let [clean (sanitize-and-validate-fact fact)]
    (session/emit! facts clean)
    (swap! vm* step-vm)))


(defn pump-requests!
  "Drain all requests emitted by `yin.vm`, invoke `(interpret! req)` for each,
   and feed sanitized Boundary 1 `:earth-moon/reply` facts back into `yin.vm`
   until no more synchronous requests remain. Each reply is published and
   settled BEFORE `(on-raw-reply req reply)` retains the raw binary payload, so
   a throwing raw-reply handler (e.g. texture validation of a failed or
   malformed asset read) can never leave the request stuck in `:pending`."
  [{:keys [vm* facts requests request-cursor* interpret! on-raw-reply]}]
  (loop []
    (let [reqs (drain-requests! requests request-cursor*)]
      (when (seq reqs)
        (doseq [{:keys [id epoch] :as req} reqs]
          (let [reply (try
                        (interpret! req)
                        (catch #?(:cljd Object :cljs :default :default Exception) e
                          {:status :failed
                           :message (or (ex-message e) (str e))
                           :error e}))]
            (when reply
              (publish-fact! vm* facts
                             (assoc reply
                                    :fact :earth-moon/reply
                                    :id id
                                    :epoch epoch))
              (when on-raw-reply
                (on-raw-reply req reply)))))
        (recur)))))
