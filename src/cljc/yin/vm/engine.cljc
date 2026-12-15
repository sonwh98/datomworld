(ns yin.vm.engine
  "Shared evaluation machinery for Yin VMs on DaoStream v2.

   What the port changed, and why:

   - **The host supplies streams.** `:stream/make` calls the composition's
     `:make-stream`; there is no transport identity in this namespace. Every
     other stream handler is a protocol call on a handle already in the
     private `:resources` table, which no store instruction reads, reached
     through a reference whose seal is verified first.
   - **Cursors are opaque.** A cursor cell in `:resources` is
     `{:stream-id id :cursor <opaque>}`. Nothing increments one.
   - **Outcomes are maps, and every handler is total over its closed set.**
     `blocked` and `full` park; `end` and `gap` are values the program sees;
     the rest are errors that name their outcome.
   - **Waiters are gone.** No v2 transport is waitable, so the polling wait
     set is the mechanism rather than a fallback. A poll is a synchronous
     `next` or `append!` on the handle in `:resources`; no scheduler runtime
     sits between the VM and its streams. Cadence comes from the driver
     above the VM.
   - **`:stream/take` is gone.** Destructive read needs a reader position in
     the medium, which the contract retired.
   - **The module registry is a value** carried in VM state, so effect
     dispatch and `resolve-var` read a supplied registry rather than a global.
   - **Program observation is not engine work.** `ready-for-ingress?` lives
     here because it speaks the scheduler's own vocabulary, but the program
     handle, cursor, and gap count belong to `dao.stream.observer`;
     nothing in this namespace polls a program stream."
  (:refer-clojure :exclude [gensym])
  (:require #?@(:cljd [["dart:core" :as dart-core]])
            [clojure.set]
            [dao.jing :as jing]
            [dao.jing.cbor :as cbor]
            [dao.stream :as stream]
            [dao.stream.apply :as apply2]
            [dao.stream.waitset :as waitset]
            [yin.vm :as vm]
            [yin.vm.ffi :as ffi]
            [dao.host.integer :as integer-host]
            [yin.vm.linker :as linker]
            [yin.vm.module :as module]
            [yin.vm.provenance-scope :as provenance]
            [yin.vm.telemetry :as telemetry]
            [yin.vm.values :as values]))


(defn- outcome
  [result]
  (:dao.stream/outcome result))


(defn- fail
  [message data]
  (throw (ex-info message data)))


(defn bind-params
  "Zips params with args, nil-filling any params beyond args' length.
   Extra args beyond params' length are dropped. §7.7.2: an under-arity
   call leaves missing parameter names bound to nil, not absent."
  [params args]
  (into {} (map vector params (concat args (repeat nil)))))


;; =============================================================================
;; Application refusals (D6)
;; =============================================================================
;;
;; One vocabulary, in the `:reason` shape, for every kernel:
;;
;;   :not-applicable      the operator is neither a host function, a
;;                        closure nor a continuation; carries a coarse
;;                        `:kind`, never the value
;;   :foreign-value       a closure or continuation another task minted;
;;                        carries `:kind :closure` or `:continuation`
;;   :foreign-format      a continuation of another kernel format or image
;;   :continuation-arity  a continuation applied to other than one argument

(defn operator-kind
  "Classify the operator `f` a kernel of `state` is about to apply:
   `:host-fn`, `:closure` or `:continuation`. A closure or continuation
   must be owned by this task (`:owner`); anything else is refused. The
   one classifier every kernel's application calls."
  [state f]
  (cond (fn? f) :host-fn
        (values/host-typed? f)
        (if (values/owned-by? f (:owner state))
          (if (values/closure? f) :closure :continuation)
          (fail "Cannot apply a value of another task"
                {:reason :foreign-value, :kind (values/kind-of f)}))
        :else (fail "Cannot apply non-function"
                    {:reason :not-applicable, :kind (values/kind-of f)})))


(defn marker-mismatch!
  "Refuse to lower closure `marker` whose binders (a named kernel's
   `:yin.k/params`, a positional kernel's `:yin.k/arity`) are not those of
   the attached lambda it names: a lower mints an applicable closure, so
   the wire never chooses what a closure binds."
  [marker]
  (fail "Closure marker disagrees with its attached lambda"
        {:reason :marker-mismatch, :segment (:yin.k/segment marker)}))


(defn continuation-argument
  "The one value a captured continuation is applied to. Applying a
   continuation is abortive: the current continuation is discarded and
   the argument becomes the value of the capture point. Every VM refuses
   any other arity with this same message."
  [args]
  (when-not (= 1 (count args))
    (throw (ex-info "Continuation expects exactly one argument"
                    {:reason :continuation-arity, :argc (count args)})))
  (first args))


(defn resolve-var
  "Look up a variable name: env -> store -> primitives -> module registry.

   A reserved name (Rule R: yin/def is syntax, never a name) is refused
   before env or store is consulted. Compiler-private primitive aliases
   resolve directly to their primitive entries so a portable guest closure
   can call one after an ordinary guest definition shadows its bare name."
  [env store primitives registry name]
  (when (vm/reserved-name? name)
    (vm/refuse-reserved! :variable name))
  (if-let [primitive (get vm/compiler-primitive-aliases name)]
    (vm/primitive-function (get primitives primitive))
    (if-let [pair (find env name)]
      (val pair)
      (if-let [pair (find store name)]
        (val pair)
        (if-let [pair (find primitives name)]
          (vm/primitive-function (val pair))
          (if-let [binding (module/export-binding registry name)]
            (val binding)
            (if-let [resolved (when (namespace name)
                                (module/resolve-module
                                  registry
                                  (symbol (str (namespace name)
                                               "."
                                               (clojure.core/name name)))))]
              resolved
              (fail (str "Unable to resolve symbol: " name " in this context")
                    {:symbol name}))))))))


(defn check-store-key!
  "Refuse a program store access whose key is a reserved name (Rule R):
   the definition operator is never a store key."
  [key]
  (when (vm/reserved-name? key)
    (vm/refuse-reserved! :store-key key)))


(defn store-put
  "The one program store write: every definition transition, the
   `:vm/store-put` effect, and the four direct store instructions write
   through here, and a reserved key is refused. Every other store write
   `yin.vm.store-write-audit-test` detects is state construction on its
   allowlist; that namespace states what it detects and the residual it
   leaves to review."
  [store key val]
  (check-store-key! key)
  (assoc store key val))


;; =============================================================================
;; Module stores (yin.vm.linker.md section 7.3, r6 and r7)
;; =============================================================================
;;
;; A linked module's closures carry `:yin.k/store-of m`, the manifest
;; address of the module whose store their body resolves against. The
;; positional kernels hold the running body's `:store-of` as a register,
;; saved in every return frame and parked payload; the named kernels carry
;; it in the lexical environment under the same key, so a closure captures
;; it with its environment, a frame's saved environment restores it, and a
;; halt strips it. The receiving task instantiates each module's store
;; under `:module-stores {m {sym value}}`, never into its own `:store`.

(def store-of-key
  "The key a closure (and, for the named kernels, an environment) carries
   the manifest address of its module store under."
  :yin.k/store-of)


(defn env-store-of
  "The module store a named kernel's environment `env` runs against, or
   nil at top level."
  [env]
  (get env store-of-key))


(defn without-store-of
  "`env` with no module store context: what a halt leaves, so the next
   top-level input never routes through a stale module store."
  [env]
  (if (contains? env store-of-key) (dissoc env store-of-key) env))


(defn store-context
  "The module store the running body of `state` routes to, or nil: the
   positional kernels' `:store-of` register, else the named kernels'
   environment."
  [state]
  (or (:store-of state) (env-store-of (:env state))))


(defn active-store
  "The store free reads and `:store-get` resolve against: while a module
   closure runs (`store-of` non-nil), its module store, with no ambient
   fallback -- a key the module store lacks is absent; otherwise the
   task's own store."
  [state store-of]
  (if (some? store-of)
    (get (:module-stores state) store-of {})
    (:store state)))


(defn put-active
  "Write `key` in the active store of `state`: the module store
   `store-of` names, or the task's own store at top level. Both go
   through `store-put`, so a reserved key is refused either way."
  [state store-of key val]
  (if (some? store-of)
    (update-in state [:module-stores store-of]
               (fn [module-store] (store-put (or module-store {}) key val)))
    (assoc state :store (store-put (:store state) key val))))


(defn- gen-id
  "Generate a unique keyword ID from a prefix and counter value."
  [prefix id-counter]
  (keyword (str prefix "-" id-counter)))


(defn vm-blocked?
  "Returns true if the VM is blocked."
  [vm]
  (boolean (:blocked? vm)))


(defn vm-value
  "Returns the current value of the VM."
  [vm]
  (:value vm))


(defn halted-with-empty-queue?
  "Returns true if the VM has halted and its ready-queue is empty."
  [vm]
  (and (boolean (:halted? vm)) (empty? (or (:ready-queue vm) []))))


(defn restore-initial-env
  "After eval, restore :env to initial-env when the computation halted.
   Blocked and parked states keep the active lexical env for resumption."
  [initial-env result]
  (if (halted-with-empty-queue? result) (assoc result :env initial-env) result))


(defn active-continuation?
  "Returns true when the currently active continuation should keep stepping."
  [vm]
  (and (not (:blocked? vm)) (not (:halted? vm))))


(defn ready-for-ingress?
  "Returns true when the VM is between evaluations and can accept another
   program batch: not blocked, nothing scheduled or waiting, no active
   continuation, and no loaded work.

   This predicate gates observer coordination above the VM. The VM itself
   never polls a program stream: `step` and `run` execute loaded work only."
  [vm]
  (let [has-bytecode? (contains? vm :bytecode)
        bytecode (:bytecode vm)
        no-bytecode? (and has-bytecode?
                          (or (nil? bytecode)
                              (and (sequential? bytecode) (empty? bytecode))))]
    (and (not (:blocked? vm))
         (empty? (or (:ready-queue vm) []))
         (empty? (or (:wait-set vm) []))
         (nil? (:k vm))
         (or (:halted? vm) (nil? (:control vm)) no-bytecode?))))


;; =============================================================================
;; Private engine resources and sealed references (yin.vm.linker.md section
;; 7.3, r8 to r11)
;; =============================================================================
;;
;; Stream handles, cursor cells, the FFI pair, and the link pair live in the
;; private `:resources` table of VM state. The engine's own machinery reads
;; and writes only that table; no store instruction and no `resolve-var`
;; step consults it. A program holds only references, and every reference
;; the engine issues carries a seal over its kind and id under the task's
;; capability secret, which the composition minted and which lives in VM
;; state alone. Every effect that resolves a program-supplied reference
;; verifies the seal first: a literal with a wrong or missing seal fails
;; closed with `:forged-resource-reference`.

(defn- seal-of
  "The seal of a `kind` reference to resource `id` under `secret`."
  [secret kind id]
  (jing/content-hash [:yin.k/seal secret kind id] {:algorithm :blake3}))


(defn- cursor-cell?
  "True when a resource is a cursor cell, `{:stream-id id :cursor c}`.
   A cursor cell is the VM's mutable box (with identity) holding one
   immutable `dao.stream` cursor; `:stream/next` overwrites its `:cursor`
   with the successor. A guest program holds a sealed `:cursor-ref` naming
   it, never the cell itself. Not to be confused with `yin.vm.cell`, the
   general heap box. Vocabulary: UCF §7.5.3, \"Terminology\"."
  [resource]
  (and (map? resource) (contains? resource :stream-id)))


(defn issue-ref
  "A reference of `kind` (`:stream-ref`, `:cursor-ref`, or `:cell-ref`) to
   resource or heap cell `id`, sealed under the task's capability secret.
   A task composed
   without a secret cannot issue one: it fails closed rather than issue a
   reference anyone could forge."
  [state kind id]
  (let [secret (:capability-secret state)]
    (when (nil? secret)
      (fail (str "This task has no capability secret, so it cannot issue"
                 " a resource reference")
            {:reason :no-capability-secret, :kind kind, :id id}))
    {:type kind, :id id, :seal (seal-of secret kind id)}))


(defn authentic-ref?
  "True when `ref` is a `kind` reference this task issued: its seal
   verifies under the task's secret, and it names a live resource of that
   kind. A `:cell-ref` is checked against `:heap` instead: its id is live
   by `contains?` (a cell may hold nil) and its seal equals the one the
   heap entry recorded at allocation, so no hash is computed per access."
  [state kind ref]
  (let [secret (:capability-secret state)
        id (when (map? ref) (:id ref))]
    (if (= :cell-ref kind)
      (let [heap (:heap state)]
        (boolean (and (some? secret)
                      (= kind (:type ref))
                      (contains? heap id)
                      (= (:seal ref) (:seal (get heap id))))))
      (let [resource (get (:resources state) id)]
        (boolean (and (some? secret)
                      (= kind (:type ref))
                      (some? resource)
                      (= (:seal ref) (seal-of secret kind id))
                      (= (= :cursor-ref kind) (cursor-cell? resource))))))))


(defn check-ref!
  "The resource id a program-supplied `kind` reference names, once its
   seal verifies (r10). Anything else fails closed with
   `:forged-resource-reference`, naming the effect and the id it named;
   a cell ref whose id the heap does not hold is
   `:dead-or-forged-reference` instead: its cell was swept, or never was.
   Ids are never reused, so such a ref is never silently reallocated."
  [state effect-kind kind ref]
  (if (authentic-ref? state kind ref)
    (:id ref)
    (let [id (when (map? ref) (:id ref))
          dead? (and (= :cell-ref kind) (not (contains? (:heap state) id)))]
      (fail (if dead? "Dead or forged cell reference" "Forged resource reference")
            {:reason (if dead?
                       :dead-or-forged-reference
                       :forged-resource-reference),
             :effect effect-kind,
             :kind kind,
             :id id}))))


(declare gensym)


(defn attach-resource
  "Install the host stream `handle` a composition hands a task under a
   fresh resource id, and return `[stream-ref state]` with the reference
   sealed under the task's secret. This is how a stream reaches a program:
   never through the store."
  [state handle]
  (let [[id state] (gensym state "stream")
        ref (issue-ref state :stream-ref id)]
    [ref (assoc-in state [:resources id] handle)]))


(def ^:private wake-error-outcomes
  "The declared outcomes `handle-next` and `handle-put` raise as errors,
   by wait reason: the read defects for a parked reader, the write defects
   for a parked writer. A wake raises these exactly as the immediate
   operation would. Every other status is either a value answer or an
   outcome outside this contract version, and both of those the immediate
   path answers as data -- so the wake answers them as data too."
  {:next #{:dao.stream/cursor-mismatch :dao.stream/invalid-cursor
           :dao.stream/transport-error}
   :put #{:dao.stream/closed :dao.stream/invalid-value
          :dao.stream/transport-error}})


(def ^:private wake-value-statuses
  "The statuses a woken entry resumes with its poll's own value, by wait
   reason: ok, end and gap for a parked reader, ok alone for a parked
   writer -- the write outcome set has no end and no gap, so those
   keywords on an append are outcomes outside this contract version and
   refuse. An entry that was never polled carries no status and resumes
   with the value it already holds."
  {:next #{nil :ok :end :dao.stream/gap}
   :put #{nil :ok}})


(defn- wake-refusal?
  "True when a woken `:next`/`:put` entry's `status` is one the immediate
   path answers as the shaped refusal: `:dao.stream/refused`, or a
   well-formed outcome outside this contract version -- a newer contract,
   not a defect. The declared error outcomes are terminal instead, and
   the value statuses carry their poll's own value."
  [reason status]
  (and (contains? #{:next :put} reason)
       (not (contains? (get wake-value-statuses reason) status))
       (not (contains? (get wake-error-outcomes reason) status))))


(defn make-woken-run-queue-entries
  "Transform woken wait-set entries into ready-queue entries.
   Readers (with :cursor-ref) record the successor cursor the transport
   returned as a resource update. Writers (no :cursor-ref) just stamp
   :value. Each woken result's :status rides onto the ready entry, where
   terminal-resume-outcome reads it.

   A woken status the immediate `handle-put`/`handle-next` answers as the
   shaped refusal -- `:dao.stream/refused`, or an outcome outside this
   contract version -- is shaped into that same refusal value, so whether
   the first attempt blocked does not change what the program sees. The
   declared error outcomes stay raw, for terminal-resume-outcome to raise.

   The ready entry stays pure data: any `:stream` handle a poll resolved
   is dropped -- the resource updates carry the successor cursor, and
   handles are re-resolved from ids when needed again -- so an entry
   neither waits nor runs holding a host object."
  [state woken]
  (mapv (fn [{:keys [entry value cursor status], :as woken-entry}]
          (let [cursor-ref (:cursor-ref entry)
                value (if (wake-refusal? (:reason entry) status)
                        (cond-> {:status :refused
                                 :outcome status
                                 :stream-id (:stream-id entry)}
                          cursor-ref (assoc :cursor-id (:id cursor-ref)))
                        value)
                updates
                (or (:resource-updates woken-entry)
                    (when (and cursor-ref cursor)
                      (let [cursor-id (:id cursor-ref)
                            cursor-data (get (:resources state) cursor-id)]
                        {cursor-id (assoc cursor-data :cursor cursor)})))]
            (dissoc (assoc entry
                           :value value
                           :resource-updates updates
                           :status status
                           :cursor cursor)
                    :stream)))
        woken))


(defn handle-make
  "Handle :stream/make. Creates a stream through the composition's
   `:make-stream`, holds the handle in the private `:resources` table, and
   answers a sealed reference; the reference is issued first, so a task
   with no secret creates no stream.

   A nil capacity has no v2 meaning, so the module path defaults exactly as
   the AST path does. Absent a supplied constructor this fails and says so;
   silently falling back to a private transport is the failure mode the rule
   exists to prevent.
   Returns [stream-ref updated-state]."
  [state effect id]
  (let [capacity (or (:capacity effect) vm/default-stream-capacity)
        stream-ref (issue-ref state :stream-ref id)
        handle (vm/create-stream! (:make-stream state) capacity :stream/make)]
    [stream-ref (assoc-in state [:resources id] handle)]))


(defn- gate-refuse!
  "Refuse an immediate effect of a machine whose gate is `:exporting` or
   `:ended`: nothing is observed. Returns the gate mode otherwise."
  [state effect]
  (let [mode (vm/gate-mode state)]
    (when (contains? #{:exporting :ended} mode)
      (fail "Gate is closed: no observation"
            {:yin.k/gate mode, :effect (:effect effect)}))
    mode))


(defn- observe-put
  "Observe half of `:stream/put`: the append, as its outcome."
  [state stream-id val]
  (stream/append! (get (:resources state) stream-id) val))


(defn- apply-put-outcome
  "Apply half of `:stream/put`: an append outcome to the effect's answer."
  [state stream-id val result]
  (let [o (outcome result)]
    (case o
      :dao.stream/ok {:value val, :state state}
      :dao.stream/full {:park true, :stream-id stream-id, :state state}
      (:dao.stream/closed
        :dao.stream/invalid-value
        :dao.stream/transport-error)
      (fail "Stream append failed" {:outcome o, :stream-id stream-id})
      {:state state,
       :value {:status :refused, :outcome o, :stream-id stream-id}})))


(defn handle-put
  "Handle :stream/put. Total over the six append outcomes, once the
   reference verifies.
   Returns {:value v :state s} on success, {:park true :stream-id id :state s}
   on `full`. `closed`, `invalid-value` and `transport-error` are errors
   that name their outcome, as v1's throw on a closed stream did.
   `refused`, and any outcome outside this contract version, is not a
   throw: the effect's value is the shaped refusal
   {:status :refused, :outcome o, :stream-id id} -- data the program
   reads, the way `poll-link-response` answers a refused link.

   Under the `:running` gate nothing is observed: the put parks as it
   would on `full`."
  [state effect]
  (let [stream-id (check-ref! state :stream/put :stream-ref (:stream effect))
        val (:val effect)]
    (if (= :running (gate-refuse! state effect))
      {:park true, :stream-id stream-id, :state state}
      (apply-put-outcome state stream-id val
                         (observe-put state stream-id val)))))


(defn handle-cursor
  "Handle :stream/cursor. Mints an opaque cursor at `:dao.stream/oldest`
   into a cursor cell in `:resources`, and answers a sealed reference.

   v1 fabricated `{:position 0}` and touched no stream. Minting is a stream
   operation, so `closed` and `transport-error` arrive here.
   Returns [cursor-ref updated-state]."
  [state effect id]
  (let [stream-id (check-ref! state :stream/cursor :stream-ref (:stream effect))
        cursor-ref (issue-ref state :cursor-ref id)
        cursor (vm/mint-oldest (get (:resources state) stream-id)
                               :stream/cursor)]
    [cursor-ref
     (assoc-in state [:resources id] (vm/cursor-entry stream-id cursor))]))


(defn- issue-number
  "[n state'] -- the next machine-only issue number and the state that
   counts it. Separate from the id counter, so fresh names do not shift."
  [state]
  (let [n (or (:yin.k/issued state) 0)]
    [n (assoc state :yin.k/issued (inc n))]))


(defn handle-cursor-unminted
  "`handle-cursor` under a gate: verifies the stream reference, issues the
   sealed cursor reference and installs an unminted cell, with no handle
   call. `seq-n` is the creation order. Returns [cursor-ref updated-state]."
  [state effect id seq-n]
  (let [stream-id (check-ref! state :stream/cursor :stream-ref (:stream effect))
        cursor-ref (issue-ref state :cursor-ref id)]
    [cursor-ref
     (assoc-in state
               [:resources id]
               {:stream-id stream-id,
                :yin.k/unminted {:origin :dao.stream/oldest, :seq seq-n}})]))


(defn apply-mint
  "Apply the driver's mint of the unminted cursor cell `cell-id`: the cell
   becomes a cursor cell seeded with the portable `position`, as the lower
   seeds one. Performs no stream call. Refused for a cell that is not
   unminted, and in the `:exporting` and `:ended` gates."
  [state cell-id position]
  (let [mode (vm/gate-mode state)
        cell (get-in state [:resources cell-id])]
    (when (contains? #{:exporting :ended} mode)
      (fail "Gate is closed: late mint refused" {:yin.k/gate mode}))
    (when-not (:yin.k/unminted cell)
      (fail "Not an unminted cursor cell" {:cell-id cell-id}))
    (assoc-in state
              [:resources cell-id]
              (vm/cursor-entry (:stream-id cell) position))))


(defn apply-close
  "Apply the driver's resolution of the queued close `issue` on
   `stream-id`: removes that record and nothing else. Performs no stream
   call. Refused in the `:exporting` and `:ended` gates."
  [state stream-id issue]
  (let [mode (vm/gate-mode state)]
    (when (contains? #{:exporting :ended} mode)
      (fail "Gate is closed: late close refused" {:yin.k/gate mode}))
    (cond-> state
      (contains? state :yin.k/closes)
      (update :yin.k/closes
              (fn [closes]
                (filterv #(not (and (= stream-id (:stream-id %))
                                    (= issue (:yin.k/issue %))))
                         closes))))))


(defn- next-target
  "The cursor id, its cell and the stream handle a read at `cursor-ref`
   uses; fails when the cursor's stream is gone."
  [state cursor-ref]
  (let [cursor-id (check-ref! state :stream/next :cursor-ref cursor-ref)
        resources (:resources state)
        cursor-data (get resources cursor-id)
        stream-id (:stream-id cursor-data)
        handle (get resources stream-id)]
    (when (nil? handle)
      (fail "Stream not found for cursor" {:stream-id stream-id}))
    {:cursor-id cursor-id,
     :cursor (:cursor cursor-data),
     :stream-id stream-id,
     :handle handle}))


(defn- apply-next-outcome
  "Apply half of `:stream/next`: a read outcome `result` to the effect's
   answer."
  [state cursor-ref {:keys [cursor-id stream-id]} result]
  (let [o (outcome result)
        advance (fn [value]
                  {:value value,
                   :state (assoc-in state
                                    [:resources cursor-id :cursor]
                                    (:dao.stream/cursor result))})]
    (case o
      :dao.stream/ok (advance (:dao.stream/value result))
      :dao.stream/blocked {:park true,
                           :cursor-ref cursor-ref,
                           :stream-id stream-id,
                           :state state}
      :dao.stream/end {:value nil, :state state}
      :dao.stream/gap (advance :dao.stream/gap)
      (:dao.stream/cursor-mismatch
        :dao.stream/invalid-cursor
        :dao.stream/transport-error)
      (fail "Stream read failed"
            {:outcome o, :stream-id stream-id, :cursor-id cursor-id})
      {:state state,
       :value {:status :refused,
               :outcome o,
               :stream-id stream-id,
               :cursor-id cursor-id}})))


(defn handle-next
  "Handle :stream/next. Total over the eight read outcomes, once the
   reference verifies.

   `ok` advances the cursor cell to the exact returned successor. `blocked`
   parks. `end` yields nil, as v1 did. `gap` advances to the recovery cursor
   and yields `:dao.stream/gap`, so a program that reads it learns values were
   lost. `cursor-mismatch`, `invalid-cursor` and `transport-error` are
   errors. `refused`, and any outcome outside this contract version, is
   not a throw: the effect's value is the shaped refusal
   {:status :refused, :outcome o, :stream-id id, :cursor-id cid} --
   data the program reads, the way `poll-link-response` answers a
   refused link.

   Under the `:running` gate nothing is observed: the read parks as it
   would on `blocked`."
  [state effect]
  (let [cursor-ref (:cursor effect)
        target (next-target state cursor-ref)
        gate (gate-refuse! state effect)]
    (if (= :running gate)
      {:park true,
       :cursor-ref cursor-ref,
       :stream-id (:stream-id target),
       :state state}
      (apply-next-outcome state
                          cursor-ref
                          target
                          (stream/next (:handle target) (:cursor target))))))


(defn handle-poll
  "Handle :stream/poll: `handle-next` with `blocked` as a value. A blocked
   read answers `:dao.stream/blocked` and leaves the cursor where it was;
   nothing parks and no wait entry is built. Every other outcome is
   exactly `handle-next`'s.

   Under the `:running` gate nothing is observed and the answer is the
   parked marker `handle-effect` turns into an `:observe` entry."
  [state effect]
  (let [result (handle-next state effect)]
    (if (and (:park result) (not= :running (vm/gate-mode state)))
      {:value :dao.stream/blocked, :state state}
      result)))


(defn- refuse-unminted!
  "The gate's unminted cursor cell (D6 gate finding 1, carried to D11): a
   driver read apply must not advance a cell the gate left unminted --
   that would bolt a cursor onto the retained `:yin.k/unminted` marker.
   The driver mints the cell first (`apply-mint`)."
  [state entry]
  (let [cell-id (:id (:cursor-ref entry))]
    (when (:yin.k/unminted (get-in state [:resources cell-id]))
      (fail "Cannot apply a read to an unminted cursor cell"
            {:cell-id cell-id}))))


(defn apply-observation
  "Apply the observed `outcome` of the `:observe` wait entry `entry`: the
   cell advances as the ungated poll advances it, the entry leaves the
   wait set, and its continuation goes to the ready queue with the poll's
   answer. Performs no stream call. Refused in the `:exporting` and
   `:ended` gates, for any entry that is not an `:observe` poll, and for
   an entry whose cursor cell is still unminted."
  [state entry outcome]
  (let [mode (vm/gate-mode state)]
    (when (contains? #{:exporting :ended} mode)
      (fail "Gate is closed: late observation refused" {:yin.k/gate mode}))
    (when-not (and (= :observe (:reason entry)) (= :poll (:op entry)))
      (fail "Not an observe entry" {:entry-reason (:reason entry)}))
    (refuse-unminted! state entry)
    (let [cursor-ref (:cursor-ref entry)
          target (-> (next-target state cursor-ref)
                     (assoc :handle nil))
          result (apply-next-outcome state cursor-ref target outcome)
          value (if (:park result) :dao.stream/blocked (:value result))
          state' (:state result)]
      (-> state'
          (update :wait-set (fn [ws] (filterv #(not= entry %) ws)))
          (update :ready-queue
                  (fnil into [])
                  [(-> entry
                       (dissoc :reason :op :yin.k/held)
                       (assoc :value value))])))))


(defn handle-close
  "Handle :stream/close, once the reference verifies. `close!` is total
   over {ok} and wakes nothing: a reader parked on this stream learns of
   the close from its own next `next`.

   Under the `:running` gate nothing is performed: the close is queued as
   a record on `:yin.k/closes` for the driver.
   Returns {:state s'}."
  [state effect]
  (let [stream-id (check-ref! state :stream/close :stream-ref (:stream effect))]
    (if (= :running (vm/gate-mode state))
      (let [[n state'] (issue-number state)]
        {:state (update state'
                        :yin.k/closes
                        (fnil conj [])
                        {:stream-id stream-id, :yin.k/issue n})})
      (do (stream/close! (get (:resources state) stream-id))
          {:state state}))))


(def ^:private waitset-resolver
  "The engine's composition for `dao.stream.waitset/check`: the whole
   resolver contract in one value, both functions synchronous and pure over
   the immutable resources table. Neither touches a transport -- the
   library polls, the engine maps.

   `:resolve` maps one whole parked entry to its live handle plus the
   cursor to read from -- or the value to append -- out of the VM's
   `:resources`. The cursor is re-resolved on every round even when an
   earlier round baked a value into the entry: another waiter on the same
   cursor-ref may have advanced the cell since. `:advance` commits a woken
   reader's successor -- or recovery -- cursor to its cell before later
   entries resolve, so a shared cursor-ref advances within the round."
  {:resolve (fn [resources entry]
              (if-let [cursor-ref (:cursor-ref entry)]
                (let [cursor-data (get resources (:id cursor-ref))]
                  {:stream (or (:stream entry)
                               (get resources (:stream-id cursor-data)))
                   :cursor (:cursor cursor-data)})
                {:stream (or (:stream entry) (get resources (:stream-id entry)))
                 :value (:datom entry)}))
   :advance (fn [resources entry cursor]
              (let [cursor-id (:id (:cursor-ref entry))]
                (if cursor-id
                  (assoc-in resources [cursor-id :cursor] cursor)
                  resources)))})


;; =============================================================================
;; Lift and lower: the portable encoding a linked slice crosses in
;; (yin.vm.linker.md section 7.3, acts 1 and 4; UCF section 7.5.1)
;; =============================================================================

(defn- non-portable!
  [kind data]
  (fail "Value is not portable"
        (merge data {:yin.k/status :yin.k/non-portable, :yin.k/kind kind})))


(defn- scalar?
  "True for a value that holds nothing: UCF 7.5.1's scalar arm, also the
   leaf test of the heap trace and of pinning. An exact-integer carrier
   is a scalar on every host, including a JS or Dart big integer, which
   answers false to `number?` (C3 ruling 4), and so is Jing's float64
   carrier, how a float keeps its kind on JS."
  [x]
  (or (nil? x) (boolean? x) (number? x) (integer-host/big-carrier? x)
      (cbor/float64? x) (string? x) (keyword? x) (symbol? x)))


(defn- encode-primitive
  "A host function as UCF 7.5.2's primitive marker: its one name in
   `vm`'s primitives, with that name's profile address."
  [vm f]
  (let [n (vm/name-of (:primitives vm)
                      (or (:primitive-canonical-names vm) {})
                      f)
        profile (when (symbol? n) (vm/profile-of (:primitives vm) n))]
    (cond
      (nil? n) (non-portable! :unnamed-function {})
      (not (symbol? n)) (non-portable! :ambiguous-primitive {})
      (= :host (:yin.k/class profile))
      (non-portable! :host-state-primitive {:yin.k/name n})
      :else {:yin.k/tag :yin.k/primitive,
             :yin.k/name n,
             :yin.k/profile (:yin.k/profile profile)})))


(defn- stream-marker
  "UCF 7.5.1's stream marker for the stream resource `id` of `vm`: the
   handle's descriptor and logical identity, never the handle. A handle
   with no descriptor surface cannot be attached elsewhere and refuses as
   `:in-memory-handle`."
  [vm id]
  (let [handle (get (:resources vm) id)
        d (when (stream/descriptor? handle) (stream/descriptor handle))]
    (if (= :dao.stream/ok (outcome d))
      {:yin.k/tag :yin.k/stream,
       :dao.stream/identity (:dao.stream/identity d),
       :dao.stream/descriptor (:dao.stream/descriptor d)}
      (non-portable! :in-memory-handle {:yin.k/hint id}))))


(defn- cell-for!
  "The logical cursor cell (UCF 7.5.3) the cursor resource `id` of `vm`
   lifts to, minted once per lift: two references to one cell share it."
  [vm found id]
  (or (get-in @found [:cell-of id])
      (let [cid (keyword "yin.k" (str "c-" (count (:cells @found))))
            cell (get (:resources vm) id)
            lifted {:yin.k/stream (stream-marker vm (:stream-id cell)),
                    :yin.k/position (:cursor cell)}]
        (swap! found #(-> %
                          (assoc-in [:cell-of id] cid)
                          (assoc-in [:cells cid] lifted)))
        cid)))


(defn- encoder
  "UCF 7.5.1's `encode` over values of `vm`, recording into `found` every
   closure origin segment, module store, and cursor cell the encoding
   reaches. A closure lifts through the kernel and names the module store
   its body resolves against: its own `:store-of`, or `own` when it has
   none -- a closure the child's own body made. A closure or
   continuation another task minted refuses as `:foreign-value`: lift is
   the only crossing, and only for the owner. Every literal map is
   wrapped, a `:type :closure` map included, so a program's data can
   never forge a marker. A stream or
   cursor reference is authenticated before it is encoded (r11): its seal
   and resource kind must verify under the emitter's own secret, or it
   refuses as `:forged-resource-reference`; only then is it encoded,
   without its seal, as a stream marker or a cell reference. A
   continuation, a host object, and an unnamed host function refuse as
   UCF 7.5.4 kinds; a heap `:cell-ref` refuses as `:cell` until the heap
   slice lifts."
  [vm own found]
  (letfn [(encode
            [x]
            (cond
              (scalar? x) x
              ;; Host types before the map arm: a plain map carrying
              ;; `:type :closure` is a literal and is wrapped as one.
              (values/host-typed? x)
              (cond
                (not (values/owned-by? x (:owner vm)))
                (non-portable! :foreign-value {:yin.k/hint (values/kind-of x)})
                (values/closure? x)
                (let [marker (module/lift-closure vm (values/payload x) encode)
                      m (or (get marker store-of-key) own)]
                  (swap! found (fn [acc]
                                 (-> acc
                                     (update :origins conj
                                             (:yin.k/segment marker))
                                     (update :stores conj m))))
                  (assoc marker store-of-key m))
                :else
                (non-portable! :non-canonicalizable
                               {:yin.k/hint :reified-continuation}))
              (map? x)
              (case (:type x)
                (:stream-ref :cursor-ref)
                (cond
                  (not (authentic-ref? vm (:type x) x))
                  (non-portable! :forged-resource-reference
                                 {:yin.k/hint (:type x)})
                  (= :stream-ref (:type x)) (stream-marker vm (:id x))
                  :else {:yin.k/tag :yin.k/cursor-ref,
                         :yin.k/cell (cell-for! vm found (:id x))})
                :parked-continuation
                (non-portable! :non-canonicalizable {:yin.k/hint (:type x)})
                ;; slice 1 refuses every cell-bearing lift; copy-on-lift
                ;; of the heap slice is slice 2
                :cell-ref
                (non-portable! :cell {:yin.k/hint (:id x)})
                {:yin.k/tag :yin.k/literal,
                 :yin.k/entries (into []
                                      (mapcat (fn [[k v]]
                                                [(encode k) (encode v)]))
                                      x)})
              (vector? x) (mapv encode x)
              (set? x) (into #{} (map encode) x)
              (seq? x) (apply list (map encode x))
              (fn? x) (encode-primitive vm x)
              :else (non-portable! :host-object
                                   {:yin.k/hint
                                    #?(:cljd (str (.-runtimeType x))
                                       :default (str (type x)))})))]
    encode))


(defn- decoder
  "UCF 7.5.1's `decode` into `vm`'s coordinates: every map is a marker, a
   closure lowers through the kernel, a primitive is the receiver's own
   function under an equal profile or `:yin.k/unsatisfied`, and a stream
   or cursor marker is a fresh reference sealed under the receiver's
   secret to the resource `lower-resources` installed for it -- `streams`
   maps a stream identity, `cells` a cell id, to a resource id."
  [vm streams cells]
  (letfn [(decode
            [x]
            (cond
              (map? x)
              (case (:yin.k/tag x)
                :yin.k/literal (into {}
                                     (map (fn [[k v]] [(decode k) (decode v)]))
                                     (partition 2 (:yin.k/entries x)))
                :yin.k/closure (module/lower-closure vm x decode)
                :yin.k/primitive
                (let [n (:yin.k/name x)
                      entry (get (:primitives vm) n)]
                  (if (and (some? entry)
                           (= (:yin.k/profile x)
                              (:yin.k/profile (vm/profile-of (:primitives vm)
                                                             n))))
                    (vm/primitive-function entry)
                    (fail "Primitive unsatisfied at the receiver"
                          {:yin.k/status :yin.k/unsatisfied,
                           :yin.k/name n,
                           :yin.k/profile (:yin.k/profile x)})))
                :yin.k/stream
                (issue-ref vm :stream-ref
                           (get streams (:dao.stream/identity x)))
                :yin.k/cursor-ref
                (issue-ref vm :cursor-ref (get cells (:yin.k/cell x)))
                (fail "Undecodable value"
                      {:yin.k/status :yin.k/undecodable,
                       :yin.k/tag (:yin.k/tag x)}))
              (vector? x) (mapv decode x)
              (set? x) (into #{} (map decode) x)
              (seq? x) (apply list (map decode x))
              :else x))]
    decode))


(defn- markers
  "Every marker tagged `tag` inside the encoded value `x`."
  [tag x]
  (filter #(and (map? %) (= tag (:yin.k/tag %)))
          (tree-seq coll? (fn [n] (if (map? n) (vals n) (seq n))) x)))


(defn- attach-stream!
  "The handle the composition's `:attach-stream` gives for a stream
   marker's descriptor, or `:yin.k/unsatisfied` when it has none or the
   attach does not answer `ok`."
  [state marker]
  (let [attach (:attach-stream state)
        result (when (fn? attach) (attach (:dao.stream/descriptor marker)))]
    (if (= :dao.stream/ok (outcome result))
      (:dao.stream/handle result)
      (fail "Stream reference cannot be attached at the receiver"
            {:yin.k/status :yin.k/unsatisfied,
             :dao.stream/identity (:dao.stream/identity marker),
             :outcome (outcome result)}))))


(defn- lower-resources
  "Resource lowering (r9): install, in the receiver's private
   `:resources`, an attached handle under a fresh resource id for every
   stream the encoded `values` name -- directly or through a cursor cell
   -- and a cursor cell seeded with its carried position for every cell
   they reference, two references to one cell sharing one entry. No store
   key is ever created. Returns `[state streams cells]`, the id maps the
   decoder remaps references by."
  [state values cells]
  (let [used (sort-by str (distinct (map :yin.k/cell
                                         (markers :yin.k/cursor-ref values))))
        lifted (mapv (fn [cid]
                       (or (get cells cid)
                           (fail "Undecodable value"
                                 {:yin.k/status :yin.k/undecodable,
                                  :yin.k/cell cid})))
                     used)
        [state streams]
        (reduce (fn [[s acc] marker]
                  (let [ident (:dao.stream/identity marker)]
                    (if (contains? acc ident)
                      [s acc]
                      (let [handle (attach-stream! s marker)
                            [id s] (gensym s "stream")]
                        [(assoc-in s [:resources id] handle)
                         (assoc acc ident id)]))))
                [state {}]
                (concat (markers :yin.k/stream values)
                        (map :yin.k/stream lifted)))
        [state cell-ids]
        (reduce (fn [[s acc] [cid cell]]
                  (let [[id s] (gensym s "cursor")
                        stream-id (get streams
                                       (get-in cell [:yin.k/stream
                                                     :dao.stream/identity]))]
                    [(assoc-in s [:resources id]
                               (vm/cursor-entry stream-id
                                                (:yin.k/position cell)))
                     (assoc acc cid id)]))
                [state {}]
                (map vector used lifted))]
    [state streams cell-ids]))


(defn- encode-store
  [encode store]
  (into {} (map (fn [[k v]] [(encode k) (encode v)])) store))


(defn- decode-store
  [decode snapshot]
  (into {} (map (fn [[k v]] [(decode k) (decode v)])) snapshot))


(defn lift-slice
  "Act 1 of `linked` (yin.vm.linker.md section 7.3): the halted child's
   exports and module stores in the portable encoding. `own` is the
   module's manifest address. Returns `{:slice {sym encoded} :stores
   {address snapshot} :cells {cell-id cell} :origins #{segment}}`: one
   snapshot per module -- the child's own store under `own`, and every
   dependency store the encoding reaches as it stands in the child at
   halt, mutations included -- and the logical cursor cells the encoded
   references name. A `:store-of` with no snapshot is
   `:yin.k/non-portable` of kind `:missing-module-store`; any refused leaf
   refuses the lift."
  [child own exports]
  (let [found (atom {:origins #{}, :stores #{}, :cells {}, :cell-of {}})
        encode (encoder child own found)
        store (:store child)
        slice (into {} (map (fn [k] [k (encode (get store k))])) exports)
        stores (loop [stores {own (encode-store encode store)}]
                 (let [pending (remove #(contains? stores %)
                                       (sort-by str (:stores @found)))]
                   (if (empty? pending)
                     stores
                     (recur
                       (reduce
                         (fn [acc m]
                           (if-let [s (get-in child [:module-stores m])]
                             (assoc acc m (encode-store encode s))
                             (non-portable! :missing-module-store
                                            {store-of-key m})))
                         stores
                         pending)))))]
    {:slice slice,
     :stores stores,
     :cells (:cells @found),
     :origins (:origins @found)}))


(defn receive-module
  "Acts 3 and 4 of `linked` for one receiving task (yin.vm.linker.md
   section 7.3): attach every origin image of `entry` the kernel does not
   yet hold, non-destructively; lower the resources the slice and the
   snapshots it instantiates reference into the task's private
   `:resources` (r9); lower the slice against this task's own
   coordinates into the entry's `:bindings`, every reference re-sealed
   under this task's secret (r10); and instantiate each store snapshot
   into `:module-stores` unless the task already holds that module's
   store -- first link wins, a live instance is never overwritten.
   Nothing is written into the task's own `:store`. A registry pin
   conflict throws its refusal data before any attachment or lowering."
  [state module-name entry]
  (when-let [refusal (module/pin-conflict (:modules state) module-name entry)]
    (throw (ex-info "Module dependency pin mismatch" refusal)))
  (let [attached (reduce module/attach-module state
                         (map val (sort-by key (:images entry))))
        held (or (:module-stores attached) {})
        fresh (into {} (remove #(contains? held (key %))) (:stores entry))
        [attached streams cells]
        (lower-resources attached
                         (concat (vals (:slice entry)) (vals fresh))
                         (:cells entry))
        decode (decoder attached streams cells)
        bindings (into {}
                       (map (fn [[k v]] [k (decode v)]))
                       (:slice entry))
        stores (into held
                     (map (fn [[m snapshot]]
                            [m (decode-store decode snapshot)]))
                     fresh)]
    (-> attached
        (assoc :module-stores stores)
        (update :modules module/assoc-module module-name
                (assoc entry :bindings bindings)))))


;; =============================================================================
;; Link waits and the install child (yin.vm.linker.md sections 7.2 to 7.4)
;; =============================================================================

(def ^:private link-reasons
  "The wait reasons `require` adds: the two link states and the install."
  #{:link-request :link-response :install})


(defn- link-entry?
  [entry]
  (contains? link-reasons (:reason entry)))


(defn- observe-entry?
  "True for a held observation (`:reason :observe`): a machine-only entry
   the driver applies through `apply-observation`; the sweep never polls it."
  [entry]
  (= :observe (:reason entry)))


(defn- ready
  "A woken ready entry: the registers, resumed with `value`."
  [entry value]
  (-> entry
      (dissoc :envelope :request :response :cursor)
      (assoc :value value)))


(defn- refused-entry
  "Resume a try waiter with outcome data; plain require raises at resume."
  [entry refusal]
  (if (:try? entry)
    (ready entry (cond-> refusal
                   (= :refused (:status refusal))
                   (assoc :module (or (:module refusal) (:name entry)))
                   (= :lost (:status refusal))
                   (assoc :link-id (or (:link-id refusal) (:link-id entry)))))
    (assoc (ready entry nil) :status :link-refused :refusal refusal)))


(defn- linked-entry
  "Resume an installed module, respecting each waiter's return contract."
  [entry module-name]
  (ready entry (if (:try? entry)
                 {:status :ok, :module module-name}
                 module-name)))


(defn- retire
  "Record link `id` as retired: a response for it is afterwards a
   duplicate (`:restored`) or late (`:abandoned`)."
  [state id how]
  (assoc-in state [:link-retired id] how))


(defn- skip
  "Record one skipped response (section 7.2, step 7): a telemetry
   diagnostic, and one entry under `:link-diagnostics`. A response another
   live entry of this task awaits is not a skip kind and is passed over
   silently."
  [state entry id]
  (let [retired (get-in state [:link-retired id])
        kind (cond (= :restored retired) :duplicate
                   (= :abandoned retired) :late
                   (some #(= id (:link-id %)) (:wait-set state)) nil
                   :else :unknown)]
    (if (nil? kind)
      state
      (let [d {:kind kind, :id id, :entry (:link-id entry)}]
        (-> state
            (update :link-diagnostics (fnil conj []) d)
            (telemetry/emit-snapshot :link-skip d))))))


(defn take-link-diagnostics
  "Every skip diagnostic recorded since the last take, and the state
   without them: each is handed out exactly once."
  [state]
  [(vec (:link-diagnostics state)) (dissoc state :link-diagnostics)])


(defn- obligation-name
  [obligation]
  (if (map? obligation) (:name obligation) obligation))


(defn- discharge-defect
  "Step 5b against the live state of the receiving task (section 7.2,
   step 7): `yin.vm.linker/discharge` over the response's obligations,
   then profile equality for every obligation the manifest names under
   `:yin.module/primitives` -- a same-named primitive of a different
   profile is `:unresolved-free`; a qualified name is matched against the
   host module export of that name (`module/host-export-profile`). A
   namespaced obligation of a module the
   manifest requires is the install's to satisfy: the child requires it,
   and the receiving task receives it at `linked`."
  [state response]
  (let [manifest (:manifest response)
        requires (set (keys (:yin.module/requires manifest)))
        deferred? (fn [o]
                    (let [n (obligation-name o)]
                      (and (symbol? n)
                           (some? (namespace n))
                           (contains? requires (symbol (namespace n))))))
        obligations (remove deferred? (:obligations response))
        receiver {:free-env (or (:free-env state) {}),
                  :store (:store state),
                  :primitives (:primitives state),
                  :modules (:modules state)}]
    (or (linker/discharge receiver obligations)
        (some (fn [o]
                (let [n (obligation-name o)
                      expected (get-in manifest [:yin.module/primitives n])
                      actual (or (:yin.k/profile
                                   (or (vm/profile-of (:primitives state) n)
                                       (get (:primitive-profiles state) n)))
                                 (module/host-export-profile (:modules state)
                                                             n))]
                  (when (and (some? expected) (not= expected actual))
                    (linker/refused :unresolved-free
                                    {:name n,
                                     :expected expected,
                                     :actual actual}))))
              obligations))))


(defn- error-refusal
  "The refusal an install raises for a thrown error: the error's own
   `:reason` when it carries one (`:require-cycle`), its non-portable
   status when a lift refused, and `:install-error` otherwise."
  [module-name e]
  (let [d (or (ex-data e) {})]
    (merge d
           {:status :refused,
            :reason (or (:reason d)
                        (when (= :yin.k/non-portable (:yin.k/status d))
                          :yin.k/non-portable)
                        :install-error),
            :module module-name,
            :message (ex-message e)})))


(defn- linked-entries
  "The `[name entry]` pairs of a registry that were linked, not
   host-registered: they carry a manifest address."
  [registry]
  (filterv (fn [[_ entry]] (some? (:address entry)))
           (module/module-entries registry)))


(defn- manifest-address
  "The manifest's address: a manifest is content named by its address."
  [response]
  (jing/segment-key (:manifest response)))


(defn- stamp-gate
  "`child` carrying the root's custody gate `mode` and nothing else of
   the root's custody: the mode only. An ungated root leaves it as is."
  [child mode]
  (cond-> child
    (some? mode) (assoc :yin.k/gate mode)))


(defn- spawn-child
  "`loading` (section 7.3): a fresh child of the parent's backend over the
   verified image, under a fresh origin tag, its install ancestry the
   parent's plus this module, and a module view of its own: each linked
   entry the parent holds is attached and lowered into the child's
   coordinates here, never the parent's lowered values reused. The
   child's capability secret comes from the composition's
   `:secret-source`, a function of the child's origin tag; a composition
   that supplies none gives the child no secret, so the child can issue
   no resource reference (fail closed)."
  [state module-name response]
  (let [n (or (:origins state) 0)
        origin (keyword (str (name (or (:origin state) :t0)) "." n))
        registry (reduce (fn [r [m entry]]
                           (module/assoc-module r m (dissoc entry :bindings)))
                         (:modules state)
                         (linked-entries (:modules state)))
        source (:secret-source state)
        child (module/spawn-module state
                                   (:value (:image response))
                                   {:modules registry,
                                    :origin origin,
                                    :ancestry (conj (vec (:ancestry state))
                                                    module-name),
                                    ;; the composition mints each task's
                                    ;; secret (r10); without a source the
                                    ;; child can issue no reference
                                    :capability-secret
                                    (when (fn? source) (source origin))})
        child (reduce (fn [c [m entry]] (receive-module c m entry))
                      child
                      (linked-entries registry))]
    [(stamp-gate child (vm/gate-mode state)) (assoc state :origins (inc n))]))


(defn- wake-installed
  "Move every `:install` wait entry naming `module-name` to the ready
   queue, delivering success or refusal under each waiter's contract."
  [state module-name value refusal]
  (let [waiter? (fn [e]
                  (and (= :install (:reason e)) (= module-name (:name e))))
        waiters (filter waiter? (:wait-set state))]
    (-> state
        (update :wait-set (fn [ws] (filterv (complement waiter?) ws)))
        (update :ready-queue (fnil into [])
                (map (fn [e]
                       (if refusal
                         (refused-entry e refusal)
                         (linked-entry e value))))
                waiters))))


(defn- refuse-install
  "`refused` (section 7.3): nothing from the child's store is published,
   every waiter receives the refusal under its own effect contract, and
   the install entry is removed so a later require may try again."
  [state module-name refusal]
  (-> state
      (update :installs dissoc module-name)
      (wake-installed module-name nil refusal)))


(defn- verified-images
  "Every image this scheduler verified that the child's slice may name as
   an origin: the install's own, and those held by identity under the
   registry of the child or of the receiving task (section 7.3, act 2)."
  [state child response]
  (into [(:value (:image response))]
        (mapcat (fn [[_ entry]] (vals (:images entry))))
        (concat (linked-entries (:modules child))
                (linked-entries (:modules state)))))


(defn- link-install
  "`validated` then `linked` (section 7.3): the child reached halt; every
   export must be a key of its store (`:export-missing`); the child
   registry is checked against every dependency pin before the slice is
   lifted (act 1) and its origins checked against the images this
   scheduler verified (act 2, `:foreign-image`); the receiving task then
   receives, first, the entry -- its store snapshots win over the plain
   registry snapshot of a dependency, since the child's mutations are
   what the slice carries -- and then every module the child linked that
   it lacks (acts 3 and 4), and every waiter is restored with the name.
   A response that rode on an admission allow records it on the entry
   under `:admission`."
  [state module-name {:keys [vm response]}]
  (let [manifest (:manifest response)
        address (manifest-address response)
        exports (sort-by str (:yin.module/exports manifest))
        missing (vec (remove #(contains? (:store vm) %) exports))
        mismatch
        (some (fn [[name pinned]]
                (let [entry (module/module-entry (:modules (:modules vm))
                                                 name)
                      linked (:address entry)]
                  (when (and (some? entry) (not= pinned linked))
                    {:status :refused,
                     :reason :dependency-pin-mismatch,
                     :module module-name,
                     :name name,
                     :pinned pinned,
                     :linked linked})))
              (sort-by (comp str key) (:yin.module/requires manifest)))]
    (cond
      (seq missing)
      (refuse-install state module-name
                      {:status :refused,
                       :reason :export-missing,
                       :module module-name,
                       :names missing})

      mismatch (refuse-install state module-name mismatch)

      :else
      (let [lifted (try (lift-slice vm address exports)
                        (catch #?(:cljd Object :clj Throwable :cljs :default) e
                          {:refusal (error-refusal module-name e)}))]
        (if-let [refusal (:refusal lifted)]
          (refuse-install state module-name refusal)
          (let [verified (verified-images state vm response)
                origin-of (fn [seg]
                            (some #(when (module/image-holds? vm % seg) %)
                                  verified))
                foreign (first (remove origin-of
                                       (sort-by str (:origins lifted))))]
            (if (some? foreign)
              (refuse-install state module-name
                              {:status :refused,
                               :reason :foreign-image,
                               :module module-name,
                               :segment foreign})
              (let [images (into {}
                                 (map (fn [seg]
                                        (let [img (origin-of seg)]
                                          [(module/image-identity vm img)
                                           img])))
                                 (:origins lifted))
                    entry (module/module-entry
                            (:modules (module/link-module
                                        nil manifest (:derivation response)
                                        (assoc lifted :images images)))
                            module-name)
                    ;; the admission the link rode on (yin.vm.linker.dht.md
                    ;; 7.5): inherited and transferred with the entry
                    entry (cond-> entry
                            (= :allow (:yin.admit/decision response))
                            (assoc :admission
                                   (select-keys response
                                                [:yin.admit/id
                                                 :yin.admit/decision
                                                 :yin.admit/asserters
                                                 :yin.admit/address])))
                    received (receive-module state module-name entry)
                    received (reduce
                               (fn [s [m dep]]
                                 (if (some? (module/module-entry
                                              (:modules (:modules s)) m))
                                   s
                                   (receive-module s m (dissoc dep :bindings))))
                               received
                               (linked-entries (:modules vm)))]
                (-> received
                    (update :installs dissoc module-name)
                    (wake-installed module-name module-name nil))))))))))


(defn- advance-install
  "Step the install child of `module-name` in this round, beside every
   other task (section 7.3): run-child supplies unrestricted or budgeted
   execution; a fuel boundary retains phase `running`.
   A parked child stays `parked`; a halted one goes on to `validated`; an
   error refuses the install. An error while publishing -- attaching an
   origin image, lowering the slice or a store snapshot, or receiving a
   dependency -- refuses it too, at phase `:linked`, from the state the
   round started with: nothing half-published survives, every waiter is
   restored with the refusal, and no throw leaves the round.

   Under a custody gate the child is stamped with the root's mode before
   it runs; in `:exporting` and `:ended` it does not run."
  [state module-name run-child]
  (let [inst (get-in state [:installs module-name])
        mode (vm/gate-mode state)
        [child refusal]
        (when-not (contains? #{:exporting :ended} mode)
          (try [(run-child (stamp-gate (:vm inst) mode)) nil]
               (catch #?(:cljd Object :clj Throwable :cljs :default) e
                 [nil (error-refusal module-name e)])))]
    (cond
      (and (nil? child) (nil? refusal)) state
      refusal (refuse-install state module-name refusal)
      (:blocked? child)
      (assoc-in state [:installs module-name]
                (assoc inst :vm child :phase :parked))
      (:halted? child)
      (try (link-install state module-name (assoc inst :vm child))
           (catch #?(:cljd Object :clj Throwable :cljs :default) e
             (refuse-install state module-name
                             (assoc (error-refusal module-name e)
                                    :phase :linked))))
      :else (assoc-in state [:installs module-name]
                      (assoc inst :vm child :phase :running)))))


(defn- advance-installs
  [state run-child]
  (reduce #(advance-install %1 %2 run-child) state (sort-by str (keys (:installs state)))))


(defn- start-install
  "`loading`: spawn the child, or refuse on a loader defect. Returns
   `[state refusal]`."
  [state module-name response link-id]
  (try
    (let [[child state] (spawn-child state module-name response)]
      [(assoc-in state [:installs module-name]
                 {:phase :running, :vm child, :parent link-id,
                  :response response})
       nil])
    (catch #?(:cljd Object :clj Throwable :cljs :default) e
      [state (assoc (error-refusal module-name e) :phase :loading)])))


(defn- settle
  "Act on the response correlated with `entry`: a refusal (or loss) is
   returned as data for try-require, raised for require; `:ok` runs
   step 5b against the live
   state and, discharged, starts the install child, the entry becoming
   an `:install` waiter. A module linked or installing meanwhile answers
   or joins instead, and a manifest naming another module than the one
   required is `:module-name-mismatch`, never installed. Returns `[state
   waiting woken]`."
  [state entry response]
  (let [state (retire state (:link-id entry) :restored)
        module-name (:name entry)
        waiter (-> entry
                   (dissoc :envelope :request :response :cursor :link-id)
                   (assoc :reason :install)
                   (cond-> (:try? entry) (assoc :link-id (:link-id entry))))]
    (cond
      (not= :ok (:status response))
      [state nil (refused-entry entry response)]

      (some? (module/module-entry (:modules (:modules state)) module-name))
      [state nil (linked-entry entry module-name)]

      (contains? (:installs state) module-name) [state waiter nil]

      ;; the linker checks the name (section 8.1); a response that names
      ;; another module is never installed under this one
      (not= module-name (get-in response [:manifest :yin.module/name]))
      [state nil
       (refused-entry entry
                      (linker/refused :module-name-mismatch
                                      {:requested module-name,
                                       :manifest (get-in
                                                   response
                                                   [:manifest
                                                    :yin.module/name])}))]

      :else
      (if-let [refusal (discharge-defect state response)]
        [state nil (refused-entry entry refusal)]
        (let [[state refusal] (start-install state module-name response
                                             (:link-id entry))]
          (if refusal
            [state nil (refused-entry entry refusal)]
            [state waiter nil]))))))


(defn- link-read-step
  "Apply one read outcome `r` to the `:link-response` `entry`, whose
   `:cursor` is the position the read was made at (section 7.2, step 7):
   an `ok` carrying another id's response advances the cursor and skips
   it, `[:skipped state entry]`; every other result is final,
   `[:done state waiting woken]`. An `ok` with the entry's own id settles;
   `blocked` keeps waiting; `gap` and the terminal outcomes are raised as
   the effect's error."
  [state entry r]
  (let [o (outcome r)]
    (case o
      :dao.stream/ok
      (let [v (:dao.stream/value r)
            id (when (map? v) (:yin.link/id v))
            entry (assoc entry :cursor (:dao.stream/cursor r))]
        (if (= id (:link-id entry))
          (into [:done] (settle state entry v))
          [:skipped (skip state entry id) entry]))
      :dao.stream/blocked [:done state entry nil]
      [:done
       (retire state (:link-id entry) :restored)
       nil
       (refused-entry entry
                      {:status :refused,
                       :reason :link-stream,
                       :outcome o,
                       :link-id (:link-id entry)})])))


(defn- poll-link-response
  "Poll a `:link-response` entry's kept cursor (section 7.2, step 7):
   advance past every response whose `:yin.link/id` is not its own,
   keeping the cursor at the first unconsumed position, and act only on
   exact correlation. `blocked` keeps waiting; `gap` and the terminal
   outcomes are raised as the effect's error. Returns `[state waiting
   woken]`."
  [state entry]
  (let [reader (get (:resources state) module/link-response-resource)]
    (loop [state state
           entry entry]
      (let [[tag a b c] (link-read-step state
                                        entry
                                        (stream/next reader (:cursor entry)))]
        (if (= :skipped tag)
          (recur a b)
          [a b c])))))


(defn- poll-link-entry
  "One poll of a link wait entry: a `:link-request` retries its retained
   envelope and, appended, polls on as a `:link-response`; an `:install`
   waits for its install. Under a custody gate a request is not retried
   and a response is not scanned. Returns `[state waiting woken]`."
  [state entry]
  (let [gate (vm/gate-mode state)]
    (case (:reason entry)
      :link-request
      (let [entry' (module/append-link-request (:resources state) entry gate)]
        (if (= :link-response (:reason entry'))
          (poll-link-response state entry')
          [state entry' nil]))
      :link-response (if (some? gate)
                       [state entry nil]
                       (poll-link-response state entry))
      :install [state entry nil])))


(defn- poll-links
  "Poll every link wait entry once, in wait-set order, and then step the
   install children. Returns the state with the still-waiting link
   entries appended to `others` and the woken ones queued."
  [state links others run-child]
  (let [[state waiting woken]
        (reduce (fn [[state waiting woken] entry]
                  (let [[state w k] (poll-link-entry state entry)]
                    [state
                     (cond-> waiting w (conj w))
                     (cond-> woken k (conj k))]))
                [state [] []]
                links)]
    (-> state
        (assoc :wait-set (into (vec others) waiting))
        (update :ready-queue (fnil into []) woken)
        (advance-installs run-child))))


(defn- require-running!
  "Refuse a driver apply on an ungated task (it drives itself) and in the
   `:exporting` and `:ended` gates (a late result)."
  [state data]
  (let [mode (vm/gate-mode state)]
    (when-not (= :running mode)
      (fail (if (nil? mode)
              "Ungated task: it drives its own streams"
              "Gate is closed: late apply refused")
            (assoc data :yin.k/gate mode)))))


(defn- link-entry-slot
  "The index of the gated task's wait entry in `reason` for `link-id`;
   refuses an ungated task, the `:exporting` and `:ended` gates, and an id
   no such entry holds."
  [state link-id reason]
  (require-running! state {:link-id link-id})
  (or (first (keep-indexed (fn [i e]
                             (when (and (= reason (:reason e))
                                        (= link-id (:link-id e)))
                               i))
                           (:wait-set state)))
      (fail "No such link entry" {:link-id link-id, :reason reason})))


(defn apply-link-cursor
  "Apply the driver's mint of the link response cursor for the gated
   `:link-request` entry `link-id`: sets `:cursor` to the portable
   `position`. The entry stays a `:link-request`, envelope verbatim;
   nothing is woken. Performs no stream call. Refused for an ungated
   task, in the `:exporting` and `:ended` gates, for an id no
   `:link-request` entry holds, and for an entry that has a cursor."
  [state link-id position]
  (let [i (link-entry-slot state link-id :link-request)]
    (when (contains? (get-in state [:wait-set i]) :cursor)
      (fail "Link cursor already installed" {:link-id link-id}))
    (assoc-in state [:wait-set i :cursor] position)))


(defn apply-link-sent
  "Apply the driver's send of the gated `:link-request` entry `link-id`:
   the entry moves to `:link-response` and drops its envelope. Performs no
   stream call. Refused as `apply-link-cursor` is, and for an entry
   without `:cursor`: the cursor precedes the append."
  [state link-id]
  (let [i (link-entry-slot state link-id :link-request)]
    (when-not (contains? (get-in state [:wait-set i]) :cursor)
      (fail "Link request sent before its cursor" {:link-id link-id}))
    (update-in state
               [:wait-set i]
               #(-> % (dissoc :envelope) (assoc :reason :link-response)))))


(defn apply-link-read
  "Apply one read `outcome` of the link response stream to the gated
   `:link-response` entry `link-id`, as `poll-link-response` applies one
   read; the successor position is inside the outcome. Another id's
   response advances the cursor and is skipped, `blocked` keeps waiting,
   the entry's own response settles and the rest refuse. Performs no
   stream call. Refused as `apply-link-cursor` is."
  [state link-id outcome]
  (let [i (link-entry-slot state link-id :link-response)
        entry (get-in state [:wait-set i])
        [_tag state' waiting woken] (link-read-step state entry outcome)
        ws (:wait-set state')]
    (-> state'
        (assoc :wait-set (if waiting
                           (assoc ws i waiting)
                           (into (subvec ws 0 i) (subvec ws (inc i)))))
        (update :ready-queue (fnil into []) (when woken [woken])))))


(defn abandon-link
  "A composition gives up on link `link-id` (section 7.2, step 7): the
   entry leaves the wait set and receives loss data for try-require or
   an effect error for require; the id is retired, so a later response is
   `:late`. The linker side's `abandon` is the composition's call. An id
   no entry holds leaves the state unchanged."
  [state link-id reason]
  (let [held? (fn [e]
                (and (contains? #{:link-request :link-response} (:reason e))
                     (= link-id (:link-id e))))]
    (if-let [entry (first (filter held? (:wait-set state)))]
      (-> state
          (update :wait-set (fn [ws] (filterv (complement held?) ws)))
          (retire link-id :abandoned)
          (update :ready-queue (fnil conj [])
                  (refused-entry entry
                                 {:status :lost,
                                  :reason reason,
                                  :link-id link-id})))
      state)))


(defn abandon-installs
  "A composition gives up on every install in flight (the abandoned case
   of section 7.2, step 7, reaching section 7.3's `refused`): each child
   is dropped -- nothing from its store is published -- and every
   `:install` waiter receives loss data for try-require or an effect error
   for require. The install entry is removed; a later require may retry. A
   state with no installs is unchanged. The dropped children's own link
   ids are never minted again by a state that carries `:origins` forward
   past them."
  [state reason]
  (reduce (fn [state module-name]
            (refuse-install state module-name
                            {:status :lost, :reason reason}))
          state
          (keys (:installs state))))


;; =============================================================================
;; FFI response routing
;; =============================================================================
;;
;; Several callers may read one call-out, and one VM may wait on several
;; response cells (its own call-out cursor, and the carried cells of
;; lowered retained calls). The generic sweep delivers positionally -- a
;; woken reader takes whatever value its cell holds next -- and
;; `yin.vm.ffi/call-result` could only check the id after the value was
;; consumed. The router matches before consuming: per response cell it
;; reads a bounded run of values, advances the cell on every `ok`, and
;; wakes only the waiter whose call id the response names. A response
;; for no live waiter is discarded with a diagnostic; `call-result`
;; stays the final validation of the matched envelope.

(def ffi-response-budget
  "How many values the router reads from one response cell per wait-set
   check. A run of other callers' responses longer than this is read
   across later checks."
  64)


(def ^:private ffi-diagnostics-cap
  "How many unmatched-response diagnostics a VM keeps. A shared call-out
   carries every caller's responses, so skipping others' is ordinary
   traffic: the record is bounded, oldest dropped."
  64)


(defn- ffi-response-entry?
  "True for a parked FFI response reader the router polls."
  [entry]
  (and (some? (ffi/response-call-id entry))
       (map? (:cursor-ref entry))))


(defn- ffi-skip
  "Record a response read off `cell` that no live waiter owns."
  [state cell v]
  (let [id (apply2/response-id v)
        d (if (some? id)
            {:kind :unmatched, :response-id id, :cell cell}
            {:kind :malformed, :cell cell})]
    (-> state
        (update :ffi-diagnostics
                (fn [ds]
                  (let [ds (conj (vec ds) d)]
                    (if (> (count ds) ffi-diagnostics-cap)
                      (subvec ds (- (count ds) ffi-diagnostics-cap))
                      ds))))
        (telemetry/emit-snapshot :ffi-skip d))))


(defn take-ffi-diagnostics
  "Return `[diagnostics state']`: the responses the router discarded
   since the last take, oldest first, and the state without them."
  [state]
  [(vec (:ffi-diagnostics state)) (dissoc state :ffi-diagnostics)])


(defn- read-response
  "One read of a response cell, folded as `dao.stream.waitset` folds its
   own reads: an answer the contract cannot vouch for, or a throw, is
   `:dao.stream.waitset/invalid-answer`."
  [handle cursor]
  (try
    (let [r (stream/next handle cursor)
          defect (stream/validate-outcome :next r)]
      (if (and defect (not= :unauthorized-outcome (:error defect)))
        {:dao.stream/outcome :dao.stream.waitset/invalid-answer}
        r))
    (catch #?(:cljd Object :clj Throwable :cljs :default) _
      {:dao.stream/outcome :dao.stream.waitset/invalid-answer})))


(defn- ffi-read-step
  "Apply one read `r` of response cell `cell-key`, read at `cursor`, to
   the readers `waiting` (`woken` so far), as `poll-ffi-cell` applies one
   read. Returns `[:more state cursor waiting woken]` when the run goes
   on past an `ok` that woke an owner or was skipped, and `[:done state
   cursor waiting woken]` otherwise."
  [state cell-key cursor waiting woken pending r]
  (let [o (outcome r)
        wake-all (fn [status value]
                   (into woken
                         (map (fn [e]
                                {:entry e, :status status, :value value}))
                         waiting))]
    (case o
      :dao.stream/ok
      (let [v (:dao.stream/value r)
            id (apply2/response-id v)
            owner (when (some? id)
                    (first (filter #(= id (ffi/response-call-id %)) waiting)))]
        (cond
          owner [:more state (:dao.stream/cursor r)
                 (filterv #(not (identical? owner %)) waiting)
                 (conj woken {:entry owner, :status :ok, :value v})]
          (and (some? id) (contains? pending id))
          [:done state cursor waiting woken]
          :else [:more (ffi-skip state cell-key v) (:dao.stream/cursor r)
                 waiting woken]))
      :dao.stream/blocked [:done state cursor waiting woken]
      :dao.stream/end
      [:done state cursor [] (wake-all ::ffi/response-ended nil)]
      :dao.stream/gap
      [:done state (:dao.stream/cursor r) []
       (wake-all ::ffi/response-gap :dao.stream/gap)]
      [:done state cursor [] (wake-all o o)])))


(defn- poll-ffi-cell
  "Route one response cell: read at most `budget` values from its
   cursor, waking each waiter in `entries` whose call id a response
   names. A response whose id belongs to a woken request writer that has
   not yet become a reader (`pending`) stops the run without being
   consumed, so it is read again once that reader waits. `end` wakes the
   remaining waiters as `::ffi/response-ended`, `gap` as
   `::ffi/response-gap`; any other outcome wakes them under its own
   keyword, as the generic sweep would. Returns `[state waiting woken]`,
   woken as `dao.stream.waitset` results."
  [state cell-key entries pending budget]
  (let [cell (get (:resources state) cell-key)
        handle (when (map? cell) (get (:resources state) (:stream-id cell)))]
    (if (nil? handle)
      [state []
       (mapv (fn [e] {:entry e, :status :dao.stream.waitset/unresolved})
             entries)]
      (loop [state state
             cursor (:cursor cell)
             waiting entries
             woken []
             n 0]
        (let [done (fn [state cursor waiting woken]
                     [(assoc-in state [:resources cell-key :cursor] cursor)
                      waiting woken])]
          (if (or (empty? waiting) (>= n budget))
            (done state cursor waiting woken)
            (let [[tag state cursor waiting woken]
                  (ffi-read-step state cell-key cursor waiting woken pending
                                 (read-response handle cursor))]
              (if (= :more tag)
                (recur state cursor waiting woken (inc n))
                (done state cursor waiting woken)))))))))


(defn- poll-ffi-responses
  "Route every parked FFI response reader, per response cell in wait-set
   order -- the call-out cursor and the carried cells of lowered
   retained calls alike. Returns the state with the still-waiting readers
   appended to `others` and the woken ones queued."
  [state entries others]
  (if (empty? entries)
    state
    (let [pending (into #{}
                        (keep ffi/request-call-id)
                        (:ready-queue state))
          cells (distinct (map #(:id (:cursor-ref %)) entries))
          [state waiting woken]
          (reduce (fn [[state waiting woken] cell-key]
                    (let [[state w k] (poll-ffi-cell
                                        state
                                        cell-key
                                        (filterv #(= cell-key
                                                     (:id (:cursor-ref %)))
                                                 entries)
                                        pending
                                        ffi-response-budget)]
                      [state (into waiting w) (into woken k)]))
                  [state [] []]
                  cells)]
      (-> state
          (assoc :wait-set (into (vec others) waiting))
          (update :ready-queue (fnil into [])
                  (make-woken-run-queue-entries state woken))))))


(defn- wait-slot
  "The index of the first wait entry equal to `entry` that satisfies
   `ok?`; refuses an entry the wait set does not hold."
  [state entry ok? what]
  (or (first (keep-indexed (fn [i e] (when (and (= entry e) (ok? e)) i))
                           (:wait-set state)))
      (fail "No such wait entry" {:what what})))


(defn- woken-answer
  "The `dao.stream.waitset` result for `entry` woken by `status`."
  [entry status value cursor]
  (cond-> {:entry entry, :status status, :value value}
    cursor (assoc :cursor cursor)))


(defn- invalid-answer?
  "True when `r` is not an outcome of `op` the contract can vouch for."
  [op r]
  (let [defect (stream/validate-outcome op r)]
    (and defect (not= :unauthorized-outcome (:error defect)))))


(defn- wake-slot
  "`state` with the wait entry at `i` removed and `woken` queued."
  [state i woken]
  (let [ws (:wait-set state)]
    (-> state
        (assoc :wait-set (into (subvec ws 0 i) (subvec ws (inc i))))
        (update :ready-queue (fnil into [])
                (make-woken-run-queue-entries state woken)))))


(defn apply-put
  "Apply the driver's append `outcome` to the gated parked `:put` entry
   `entry`, as the ungated sweep applies a retry: `full` keeps waiting;
   `ok` wakes it with the appended value; every other outcome wakes it
   under its own status, raised when the entry resumes. Performs no
   stream call. Refused for an ungated task, in the `:exporting` and
   `:ended` gates, for an entry the wait set does not hold, and for a
   retained FFI request (`apply-ffi-sent`)."
  [state entry outcome]
  (require-running! state {})
  (let [i (wait-slot state entry
                     #(and (= :put (:reason %))
                           (nil? (ffi/request-call-id %)))
                     :put)
        o (:dao.stream/outcome outcome)]
    (cond
      (invalid-answer? :append! outcome)
      (wake-slot state i [{:entry entry,
                           :status :dao.stream.waitset/invalid-answer}])
      (= :dao.stream/full o) state
      :else (wake-slot state i
                       [(if (= :dao.stream/ok o)
                          (woken-answer entry :ok (:datom entry) nil)
                          (woken-answer entry o o nil))]))))


(defn apply-next
  "Apply the driver's read `outcome` to the gated parked `:next` entry
   `entry`, as the ungated sweep applies a retry: `blocked` keeps
   waiting; `ok` and `gap` advance the cursor cell to the outcome's
   position and wake it; `end` and every other outcome wake it under
   their own status. Performs no stream call. Refused as `apply-put` is,
   for an FFI response reader (`apply-ffi-read`), and for an entry whose
   cursor cell is still unminted (the driver mints it first)."
  [state entry outcome]
  (require-running! state {})
  (let [i (wait-slot state entry
                     #(and (= :next (:reason %))
                           (map? (:cursor-ref %))
                           (nil? (ffi/response-call-id %)))
                     :next)
        _ (refuse-unminted! state entry)
        o (:dao.stream/outcome outcome)
        cursor (:dao.stream/cursor outcome)
        cursor-id (:id (:cursor-ref entry))
        advance #(assoc-in state [:resources cursor-id :cursor] cursor)]
    (cond
      (invalid-answer? :next outcome)
      (wake-slot state i [{:entry entry,
                           :status :dao.stream.waitset/invalid-answer}])
      (= :dao.stream/blocked o) state
      (= :dao.stream/ok o)
      (wake-slot (advance) i
                 [(woken-answer entry :ok (:dao.stream/value outcome) cursor)])
      (= :dao.stream/end o)
      (wake-slot state i [(woken-answer entry :end nil nil)])
      (= :dao.stream/gap o)
      (wake-slot (advance) i
                 [(woken-answer entry :dao.stream/gap :dao.stream/gap
                                cursor)])
      :else (wake-slot state i [(woken-answer entry o o nil)]))))


(defn- ffi-request-slot
  "The wait-set index of the retained FFI request of call `call-id`;
  refuses an ungated task, the closed gates, and an id no retained
  request holds."
  [state call-id]
  (require-running! state {:call-id call-id})
  (or (first (keep-indexed
               (fn [n e]
                 (when (and (= :put (:reason e))
                            (some? (ffi/request-call-id e))
                            (= call-id (ffi/request-call-id e)))
                   n))
               (:wait-set state)))
      (fail "No retained FFI request" {:call-id call-id})))


(defn apply-ffi-sent
  "Apply the driver's send of the retained FFI request of call `call-id`:
   the request writer leaves the wait set and is queued woken by `ok`,
   so the kernel restores it as the call's response reader, exactly as
   the ungated sweep's successful retry does. Performs no stream call.
   Refused as `apply-put` is, and for an id no retained request holds: a
   second transition finds none."
  [state call-id]
  (let [i (ffi-request-slot state call-id)
        entry (get-in state [:wait-set i])]
    (wake-slot state i [(woken-answer entry :ok (:datom entry) nil)])))


(defn apply-ffi-outcome
  "Apply the driver's whole append `outcome` for the retained FFI request
   of call `call-id`, as `apply-put` applies a program put's: `ok` is the
   sent transition (`apply-ffi-sent`), `full` keeps the request waiting
   for a retry, and every terminal outcome -- and any answer the append
   contract cannot vouch for -- wakes the writer under its own status,
   the ungated sweep's disposition for a put whose append answered
   terminally. Performs no stream call. Refused as `apply-ffi-sent` is."
  [state call-id outcome]
  (let [i (ffi-request-slot state call-id)
        entry (get-in state [:wait-set i])
        o (:dao.stream/outcome outcome)]
    (cond
      (invalid-answer? :append! outcome)
      (wake-slot state i [{:entry entry,
                           :status :dao.stream.waitset/invalid-answer}])
      (= :dao.stream/full o) state
      (= :dao.stream/ok o)
      (wake-slot state i [(woken-answer entry :ok (:datom entry) nil)])
      :else (wake-slot state i [(woken-answer entry o o nil)]))))


(defn apply-ffi-read
  "Apply one read `outcome` of the call-out cell to the gated FFI
   response readers of the cell that call `call-id`'s reader waits on,
   as `poll-ffi-cell` applies one read. The response wakes the reader
   whose call id it names -- `call-id`'s or another waiter's on the
   shared cell -- and the cell advances; a response no live reader owns
   is discarded with a diagnostic and the cell advances; one belonging
   to a woken request writer not yet a reader is not consumed; `blocked`
   keeps waiting; `end` and `gap` wake every reader of the cell as the
   router does, and any other outcome wakes them under its own status.
   Performs no stream call. Refused as `apply-put` is, and for a
   `call-id` no response reader holds."
  [state call-id outcome]
  (require-running! state {:call-id call-id})
  (let [reader? #(and (some? (ffi/response-call-id %))
                      (map? (:cursor-ref %)))
        target (or (first (filter #(and (reader? %)
                                        (= call-id (ffi/response-call-id %)))
                                  (:wait-set state)))
                   (fail "No FFI response reader" {:call-id call-id}))
        cell-key (:id (:cursor-ref target))
        cell (get (:resources state) cell-key)
        _ (when-not (map? cell)
            (fail "No response cell" {:call-id call-id}))
        readers (filterv #(and (reader? %)
                               (= cell-key (:id (:cursor-ref %))))
                         (:wait-set state))
        pending (into #{} (keep ffi/request-call-id) (:ready-queue state))
        r (if (invalid-answer? :next outcome)
            {:dao.stream/outcome :dao.stream.waitset/invalid-answer}
            outcome)
        [_ state' cursor waiting woken]
        (ffi-read-step state cell-key (:cursor cell) readers [] pending r)
        gone (remove (fn [e] (some #(identical? e %) waiting)) readers)]
    (-> state'
        (assoc-in [:resources cell-key :cursor] cursor)
        (assoc :wait-set
               (filterv (fn [e] (not-any? #(identical? e %) gone))
                        (:wait-set state')))
        (update :ready-queue (fnil into [])
                (make-woken-run-queue-entries state' woken)))))


(defn check-wait-set
  "Check wait-set entries against their transports.

   The sweep is `dao.stream.waitset/check` — this engine was that library's
   seed and is now its first consumer. Every entry is resolved to a live
   handle and an opaque cursor out of the store by `waitset-resolver` and
   polled with a synchronous `next` or `append!` — resolution happens per
   poll, so the stored entry itself never carries a handle. There is no
   transport-local waking to fall back from: this is the only mechanism.

   Entries are polled one at a time in wait-set order, and a woken reader's
   successor cursor is written back to the store before the next entry is
   resolved. Waiters sharing a cursor-ref therefore read distinct values —
   the value at the cursor wakes the first, its successor wakes the next —
   instead of every waiter reading the value at the shared pre-poll
   cursor. An entry that stays waiting is retained in its stored,
   resource-id form.

   Each woken result's `:status` is stamped onto its ready entry, where
   `terminal-resume-outcome` reads it: an outcome the immediate operation
   raises as an error fails the same way when the resume pops it — and a
   waitset diagnostic, an entry the sweep could not poll at all, raises
   there too, before any continuation is restored.

   The link wait entries `require` adds (yin.vm.linker.md section 7.2) are
   polled first, by the engine rather than the stream sweep: a
   `:link-request` retries its envelope, a `:link-response` advances its
   own kept cursor to the response carrying its id, and an `:install`
   waits on its install child. The install children are then stepped in
   this same round (section 7.3), so a child that halts restores its
   waiters here; nothing about a child runs inside a restore.

   The FFI response readers are routed next, also outside the stream
   sweep (`poll-ffi-responses`): a response wakes the reader whose call
   id it names, never whichever reader its cell reached first.

   A gated machine (any `:yin.k/gate`) observes nothing here: no link
   retry or scan, no FFI response read, no put or next retry. Its install
   children are stamped and stepped in `:running` only."
  ([state] (check-wait-set state vm/run))
  ([state run-child]
   (let [wait-set (:wait-set state)]
     (if (and (empty? wait-set) (empty? (:installs state)))
       state
       (let [state (poll-links state
                               (filterv link-entry? wait-set)
                               (remove link-entry? wait-set) run-child)
             wait-set (:wait-set state)
             gated? (some? (vm/gate-mode state))
             state (if gated?
                     state
                     (poll-ffi-responses state
                                         (filterv ffi-response-entry? wait-set)
                                         (remove ffi-response-entry?
                                                 wait-set)))
             wait-set (:wait-set state)
             engine-polled? (some-fn link-entry?
                                     ffi-response-entry?
                                     observe-entry?
                                     (fn [e]
                                       (and gated?
                                            (contains? #{:put :next}
                                                       (:reason e)))))
             streams (filterv (complement engine-polled?) wait-set)
             {:keys [woken store], :as result}
             (waitset/check {:waiting streams}
                            waitset-resolver
                            (:resources state))
             v (assoc state
                      :resources store
                      :wait-set (into (:waiting (:waitset result))
                                      (filter engine-polled?)
                                      wait-set))]
         (update v
                 :ready-queue (fnil into [])
                 (make-woken-run-queue-entries v woken)))))))


(declare handle-effect resume-continuation)


(defn run-loop
  "Generic eval loop with scheduler support. Ready entries are pure data;
   `resume-fn` pops and restores them."
  [state active? step-fn resume-fn]
  (loop [v state]
    (let [q (or (:ready-queue v) [])]
      (cond (active? v) (recur (step-fn v))
            (:blocked? v) (let [v' (check-wait-set v)]
                            (if-let [resumed (resume-fn v')]
                              (recur resumed)
                              (telemetry/emit-snapshot v' :blocked)))
            (seq q) (if-let [resumed (resume-fn v)]
                      (recur resumed)
                      v)
            :else (if (:halted? v) (telemetry/emit-snapshot v :halt) v)))))


(def ^:private waitset-diagnostics
  "The statuses `dao.stream.waitset/check` wakes an entry it could not poll
   at all with: an unsupported reason, an unresolvable entry, or an answer —
   or transport — it could not interpret. No park site in `yin.vm` produces
   an entry that earns one, and an entry that earns one must not reach a
   restore function as a value."
  #{:dao.stream.waitset/unsupported-reason
    :dao.stream.waitset/unresolved
    :dao.stream.waitset/invalid-answer})


(defn- terminal-resume-outcome
  "The outcome a woken entry resolved with, when it is one the immediate
   path raises as an error. `handle-put` and `handle-next` raise exactly
   the declared error outcomes of their operation, and whether the first
   attempt blocked must not change that. An outcome outside this contract
   version is the shaped refusal on the immediate path, so it is the
   shaped refusal here too, never a raise. A waitset diagnostic is
   terminal whatever the entry's `:reason` -- an unsupported reason is by
   definition outside the `#{:next :put}` this check otherwise reads --
   so it is named here rather than falling through to the restore. An
   entry that was never polled carries no status."
  [entry]
  (let [status (:status entry)]
    (cond
      (contains? waitset-diagnostics status) status
      (= :link-refused status) status
      (contains? ffi/response-loss-statuses status) status
      (contains? #{:next :put} (:reason entry))
      (when (contains? (get wake-error-outcomes (:reason entry)) status)
        status))))


(defn- throw-terminal-resume!
  "Fail a resumed entry exactly as the immediate operation would have. A
   waitset diagnostic names its status and the entry that earned it: there
   is no stream operation whose error vocabulary it belongs to."
  [entry o]
  (cond
    (contains? waitset-diagnostics o)
    (fail "Wait-set entry woke with a diagnostic" {:status o, :entry entry})
    ;; a refused or lost link, or a refused install: the effect's error
    (= :link-refused o)
    (fail (str "Module link refused: "
               (clojure.core/name (or (:reason (:refusal entry)) :refused)))
          (assoc (:refusal entry) :link-module (:name entry)))
    ;; an FFI response stream that can no longer answer this call
    (contains? ffi/response-loss-statuses o)
    (ffi/throw-response-lost! (ffi/response-call-id entry) o)
    (= :next (:reason entry))
    (fail "Stream read failed"
          {:outcome o,
           :stream-id (:stream-id entry),
           :cursor-id (:id (:cursor-ref entry))})
    :else (fail "Stream append failed"
                {:outcome o, :stream-id (:stream-id entry)})))


(defn resume-from-run-queue
  "Pop first entry from the ready-queue, merge its resource updates into
   the private `:resources` table, and restore VM-specific context.

   Restoration is dispatched here rather than carried on the entry, so a
   ready entry holds registers, ids, and values — never a closure. The
   terminal-outcome check runs before the restore: a woken retry that ended
   in an outcome the immediate operation raises as an error must fail the
   same way here, not reach Yin code as a value.

   `restore-fn` is called with three arguments, `base entry val`, where
   `val` is the woken `:value` — the same signature `resume-continuation`
   uses, so one restore serves both engine call sites
   (`yin.vm.engine.md` §7, edit 2)."
  [state restore-fn]
  (let [run-queue (or (:ready-queue state) [])]
    (when (seq run-queue)
      (let [entry (first run-queue)
            rest-queue (subvec run-queue 1)
            updates (:resource-updates entry)
            ;; a woken entry only ever carries engine-minted keyword keys
            ;; (cursor ids)
            _ (when-let [k (some #(when-not (keyword? %) %) (keys updates))]
                (fail "Ready entry resource update carries a non-minted key"
                      {:rule :resource-update-key, :key k}))
            base (assoc state
                        :ready-queue rest-queue
                        :resources (merge (:resources state) updates)
                        :blocked? false
                        :halted? false)]
        (if-let [terminal (terminal-resume-outcome entry)]
          (throw-terminal-resume! entry terminal)
          (restore-fn base entry (:value entry)))))))


(defn scheduler-round
  "One round between continuations: poll the wait set, then resume whatever
   woke, through `restore-fn` (`base entry val -> state`, the one restore
   signature `yin.vm.engine.md` §2.1 states). Returns the polled state when
   nothing woke, so a caller always gets a state back.

   The restore operation is a composition parameter
   (`yin.vm.engine.md` §7, edit 1); every VM was writing this composition
   by hand."
  [state restore-fn]
  (let [v' (check-wait-set state)]
    (or (resume-from-run-queue v' restore-fn) v')))


(defn scheduler-round-fuel
  "One sweep with one budgeted action per child, then at most one resume.
   run-child is the semantic bounded entry with its budget already supplied."
  [state restore-fn run-child]
  (let [polled (check-wait-set state run-child)]
    (or (resume-from-run-queue polled restore-fn) polled)))


(defn park-id
  "The local park id the next `park-continuation` mints: `:parked-N` from
   this VM's own counter, unique within the VM only."
  [state]
  (keyword (str "parked-" (or (:id-counter state) 0))))


(defn park-continuation
  "Add a parked continuation entry and halt the VM.

   With `id`, that id is both the `:parked` map key and the entry's `:id`
   -- an FFI call parks under its call id (`yin.vm.ffi/call-id`), so one
   id is retained and correlated, never a second mapping. The counter
   advances either way, so the local half of the next id stays fresh."
  ([state cont-fields] (park-continuation state cont-fields (park-id state)))
  ([state cont-fields id]
   (let [id-counter (or (:id-counter state) 0)
         parked (merge {:type :parked-continuation, :id id} cont-fields)]
     (-> state
         (update :parked assoc id parked)
         (assoc :value parked
                :halted? true
                :id-counter (inc id-counter))
         (telemetry/emit-snapshot :park {:parked-id id})))))


(defn resume-continuation
  "Restore state from a parked continuation. A machine whose custody
   gate is `:exporting` or `:ended` refuses a direct resume."
  [state parked-id resume-val restore-fn]
  (gate-refuse! state {:effect :resume})
  (if-let [parked (get-in state [:parked parked-id])]
    (let [new-state (update state :parked dissoc parked-id)]
      (-> (restore-fn new-state parked resume-val)
          (telemetry/emit-snapshot :resume {:parked-id parked-id})))
    (fail "Cannot resume: parked continuation not found"
          {:parked-id parked-id})))


(defn gensym
  "Generate a unique ID and return [id updated-state]."
  ([state] (gensym state "id"))
  ([state prefix]
   (let [id-counter (or (:id-counter state) 0)
         id (gen-id prefix id-counter)]
     [id (assoc state :id-counter (inc id-counter))])))


(defn handle-stream-block
  [result entry]
  (if (:park result)
    (let [entry (or entry
                    (fail "Parked entry required for blocking stream"
                          {:result result}))
          new-state (-> (:state result)
                        (update :wait-set (fnil conj []) entry)
                        (assoc :value :yin/blocked
                               :blocked? true
                               :halted? false))]
      {:state new-state, :value :yin/blocked, :blocked? true})
    {:state (:state result), :value (:value result), :blocked? false}))


(defn- with-primitive-effects
  "`state` whose `:callable-effects` index was built from its current
   `:primitives` map: the held index when that map is `identical?` to
   the one it was built from, else a rebuilt one."
  [state]
  (let [primitives (:primitives state)]
    (if (identical? primitives (:primitives (:callable-effects state)))
      state
      (assoc state
             :callable-effects
             (vm/primitive-effects-index primitives
                                         (:primitive-profiles state))))))


(defn- provenance-image
  [state format pc]
  (if (= format :semantic)
    (let [{:keys [address vector]} (get (:code state) (get-in state [:control :segment]))]
      [address 0 vector])
    (let [[address base size] (some (fn [[_ base size :as image]]
                                      (when (<= base pc (dec (+ base size))) image))
                                    (:images state))
          instructions (if (= format :register)
                         (get-in state [:segment :instructions])
                         (:segment state))]
      (when address
        ;; The positional engines retain relocated instructions. Normalize
        ;; their target slots before deriving the image-local call grants.
        [address base (provenance/image-instructions format instructions base size)]))))


(defn- check-bundled-provenance!
  [state effect [format location]]
  (let [door (:effect effect)]
    (if (and (contains? #{:cell/new-provenance :cell/provenance} door)
             (nil? (store-context state)))
      (let [bundled? (or (:bundled-provenance? state)
                         (= :clj/ready (get (:store state) 'clj.rt/state)))
            [state guarded? allowed?]
            (if (= format :walker)
              [state bundled? (provenance/ast-door? location door)]
              (let [[address base instructions] (provenance-image state format location)
                    cache (:provenance-grants state)
                    cached (find cache address)
                    grants (if cached (val cached) (provenance/code-grants format instructions))]
                [(cond-> state
                   (and address (not cached)) (assoc-in [:provenance-grants address] grants)
                   grants (assoc :bundled-provenance? true))
                 (or bundled? (some? grants))
                 (when grants (= door (get grants (- location base))))]))]
        (when (and guarded? (not allowed?))
          (fail "Provenance door outside an authorized bundled definition"
                {:reason :private-provenance, :effect door}))
        state)
      state)))


(defn check-callee-effect!
  "Check a host callable's declared effects and any executable-site grant.
   Only effect results take this path. A host callable without a profile is
   trusted by its composition, subject to any private door grant."
  [state f effect site]
  (let [state (with-primitive-effects state)
        from-primitives (get (:index (:callable-effects state)) f)
        from-modules (get (:callable-effects (:modules state)) f)
        declared (if (and from-primitives from-modules)
                   (into from-primitives from-modules)
                   (or from-primitives from-modules))]
    (when (and declared (not (contains? declared (:effect effect))))
      (fail "Effect outside the callee's declared profile"
            {:yin.k/status :yin.k/undeclared-effect,
             :yin.k/effect (:effect effect),
             :yin.k/effects declared}))
    (check-bundled-provenance! state effect site)))


(defn- heap-write
  "`state` with heap cell `id` holding `v` under `seal`: allocation when the
   cell is new, a write (the seal unchanged) when it is live. A write
   preserves the entry's `:provenance` sibling; only the mint attaches one,
   and only at allocation."
  [state id seal v]
  (update-in state [:heap id] (fn [entry] (assoc (or entry {}) :value v, :seal seal))))


;; =============================================================================
;; Heap reclamation (Architect heap-reclamation design, slice 1)
;; =============================================================================
;;
;; A deterministic, allocation-triggered, stop-the-world mark-sweep over
;; `:heap`, as a pure `vm -> vm'`. The `:cell/new` arm counts allocations in
;; `:gc` and collects when the count reaches the threshold, so two runs
;; collect at the same allocation. Marking runs over the heap as it was when
;; the cycle began (a persistent map, so the snapshot is a reference) and the
;; sweep removes only ids of that snapshot: an id allocated at or after the
;; cycle's counter start is not in it and is spared. A budgeted marker can
;; later run the same `trace` k steps per round. Ids are never reused:
;; `:id-counter` only grows, so a ref to a swept cell names nothing and is
;; refused `:dead-or-forged-reference`.

(defn- heap-ref-id
  "The id the map `x` names when it is a `:cell-ref` authentic against
   `heap`, else nil."
  [heap x]
  (when (= :cell-ref (:type x))
    (let [id (:id x)
          entry (get heap id)]
      (when (and (some? entry) (= (:seal x) (:seal entry))) id))))


(defn- moded
  "`work` with each of `xs` pushed in `mode`, `:kernel` or `:data`."
  [work mode xs]
  (into work (map (fn [x] [mode x])) xs))


(defn- identity-hash
  "The host's identity hash of `o`: one number per object, whatever the
   object's size. It reads no field of `o`, so a continuation holding a
   thousand-frame chain costs what a scalar costs."
  [o]
  #?(:clj (System/identityHashCode o)
     :cljs (goog/getUid o)
     :cljd (dart-core/identityHashCode o)))


;; `trace` cannot key its seen set on `(hash [mode value])`, the shape a
;; Clojure set asks for: a closure's and a continuation's `-hash` is
;; structural over kind, owner and payload by law (`yin.vm.values`, table C),
;; so hashing one recurses through its whole payload — the captured
;; environments, the continuation chain below, the AST bodies those hold. A
;; guest that has grown a 1000-frame handler chain then exhausts the host
;; stack inside the collector, long before its own recursion guard fires
;; (stack audit r2: a 13,542-frame trace, every frame a `hash`).
;;
;; Identity is also the sounder key, and not only the cheaper one. Nothing
;; is missed by it: a value already walked is the same object, and an
;; equal-but-distinct one is walked again, finding the same ids. `found` —
;; hence the heap the sweep leaves — is what value-keyed dedup computed.
(deftype Visited
  [mode o]
  #?@(:cljd [cljd.core/IEquiv
             (-equiv [_ other]
                     (and (instance? Visited other)
                          (= mode (.-mode ^Visited other))
                          (identical? o (.-o ^Visited other))))
             cljd.core/IHash
             (-hash [_] (bit-xor (hash mode) (identity-hash o)))]
      :clj [Object
            (equals [_ other]
                    (and (instance? Visited other)
                         (= mode (.-mode ^Visited other))
                         (identical? o (.-o ^Visited other))))
            (hashCode [_] (bit-xor (hash mode) (identity-hash o)))
            clojure.lang.IHashEq
            (hasheq [_] (bit-xor (hash mode) (identity-hash o)))]
      :cljs [IEquiv
             (-equiv [_ other]
                     (and (instance? Visited other)
                          (= mode (.-mode ^Visited other))
                          (identical? o (.-o ^Visited other))))
             IHash
             (-hash [_] (bit-xor (hash mode) (identity-hash o)))]))


(defn- trace
  "`found` plus the ids of `heap` reachable from `roots`, a map
   `{:kernel [...] :data [...]}` of root values by mode. Two modes keep
   guest data from being read as kernel shapes (gemini reclamation gate,
   concern 1):

   - `:kernel`, a value in a kernel position (a kernel root, an engine
     table entry, a closure or continuation payload, or a kernel child of
     one): the kernel's `gc-children` may interpret it, and answers which
     of its children are kernel positions and which are values. A value
     it does not recognize is walked whole, as data.
   - `:data`, a value position (an environment value, an operand, a
     register, a cell's content): every map is walked whole, never
     pruned, so a guest map shaped like a frame cannot hide a cell ref.
     Only a closure or continuation, a host type no guest can forge,
     re-enters `:kernel` mode through its payload.

   Scalars hold nothing. With `follow?` a newly found id's content is
   traced too, as data (marking); without, only the refs met directly
   (pinning). Each object is visited once per mode, so shared environments
   cost one walk and a cell holding its own ref terminates; the visit is
   keyed on identity (`Visited`), never on a value's structural hash,
   which for a closure or a continuation would recurse through the whole
   chain it holds. The worklist is explicit: a deep continuation chain
   does not grow the host stack."
  [vm heap roots found follow?]
  (let [children-of (if (satisfies? module/IModuleKernel vm)
                      #(module/gc-children vm %)
                      (constantly nil))]
    (loop [work (-> ()
                    (moded :kernel (:kernel roots))
                    (moded :data (:data roots)))
           seen #{}
           found found]
      (if (empty? work)
        found
        (let [[mode x] (peek work)
              work (pop work)
              visit (when-not (scalar? x) (Visited. mode x))]
          (if (or (nil? visit) (contains? seen visit))
            (recur work seen found)
            (let [id (when (map? x) (heap-ref-id heap x))
                  new-id? (and (some? id) (not (contains? found id)))
                  children (when (and (= :kernel mode)
                                      (not (values/host-typed? x)))
                             (children-of x))
                  work (cond-> work
                         (and new-id? follow?)
                         (-> (conj [:data (:value (get heap id))])
                             (conj [:data (:provenance (get heap id))]))
                         (values/host-typed? x)
                         (conj [:kernel (values/payload x)])
                         (some? children)
                         (-> (moded :kernel (:kernel children))
                             (moded :data (:values children)))
                         (and (nil? children) (map? x))
                         (-> (moded :data (keys x))
                             (moded :data (vals x)))
                         (and (nil? children) (not (map? x)) (coll? x))
                         (moded :data x))]
              (recur work
                     (conj seen visit)
                     (if new-id? (conj found id) found)))))))))


(defn- gc-roots
  "Every root of `vm` (design Q1), by mode: the kernel's registers as it
   classifies them (`module/gc-roots`), each entry of `:parked`,
   `:wait-set` and `:ready-queue` as a kernel position, the store and
   every module store as values, then `extra` as values. Code, images,
   the registry, primitives, `:callable-effects`, telemetry and
   `:resources` are not roots: a literal can never be an authentic ref,
   and a value inside a stream is the medium's (hence pinning)."
  [vm extra]
  (let [kernel (when (satisfies? module/IModuleKernel vm)
                 (module/gc-roots vm))]
    {:kernel (-> (vec (:kernel kernel))
                 (into (vals (:parked vm)))
                 (into (:wait-set vm))
                 (into (:ready-queue vm))),
     :data (-> [(:store vm) (:module-stores vm)]
               (into (:values kernel))
               (into extra))}))


(defn- mark
  "The ids of `heap` live from `roots` and from the `pinned` ids: a pinned
   cell is a root, so its content — value and provenance — is traced too,
   as data."
  [vm heap roots pinned]
  (let [pins (filterv #(contains? heap %) pinned)]
    (trace vm
           heap
           (update roots :data
                   into (mapcat (fn [id]
                                  (let [e (get heap id)]
                                    [(:value e) (:provenance e)]))
                                pins))
           (set pins)
           true)))


(defn- sweep
  "`heap` without each id of the cycle's `snapshot` that `marked` lacks.
   An id allocated after the snapshot is not in it, so it is spared."
  [heap snapshot marked]
  (reduce-kv (fn [h id _] (if (contains? marked id) h (dissoc h id)))
             heap
             snapshot))


(defn- gc-of
  [state]
  (or (:gc state) (vm/fresh-gc nil)))


(defn collect
  "`vm` after one stop-the-world collection of its `:heap`, with `extra`
   traced as additional roots. The allocation count restarts and the
   threshold becomes `max(base, 2 x live)`, so the total work stays linear
   in allocations. Pure: the same state always collects to the same heap."
  ([vm] (collect vm nil))
  ([vm extra]
   (let [gc (gc-of vm)
         snapshot (:heap vm)
         marked (mark vm snapshot (gc-roots vm extra) (:pinned gc))
         heap (sweep (:heap vm) snapshot marked)]
     (assoc vm
            :heap heap
            :gc (assoc gc
                       :since 0
                       :threshold (max (:base gc) (* 2 (count heap))))))))


(def ^:private allocating-effects
  "The built-in effect kinds whose dispatch invokes `count-allocation`."
  #{:cell/new :cell/new-provenance})


(defn allocation-collects?
  "True when the next counted cell allocation on `state` triggers a
   stop-the-world `collect` (which traces `module/gc-roots`). With `effect`,
   true iff `effect` is one of `allocating-effects` and that allocation
   reaches the GC threshold. Positional hot loops keep active registers in
   transient locals and consult this shared predicate to materialize `state`
   before `handle-effect` whenever `collect` will run."
  ([state]
   (let [gc (gc-of state)]
     (>= (inc (:since gc)) (:threshold gc))))
  ([state effect]
   (and (contains? allocating-effects (:effect effect))
        (allocation-collects? state))))


(defn- count-allocation
  "`state` with one allocation counted, collected first when the count
   reaches the threshold. `roots`, the values being boxed (the content, and
   for a mint the provenance), are held by no register yet, so each is
   traced as an extra root."
  [state & roots]
  (if (allocation-collects? state)
    (collect state (vec roots))
    (let [gc (gc-of state)]
      (assoc state :gc (assoc gc :since (inc (:since gc)))))))


(defn pin-refs
  "`state` with every cell `v` holds a ref to pinned for the task's life
   (owner decision 1). A value appended to a stream or carried by an FFI
   request leaves the VM's view, so no trace could find a ref inside it
   when it comes back."
  [state v]
  (if (or (scalar? v) (empty? (:heap state)))
    state
    (let [ids (trace state (:heap state) {:data [v]} #{} false)]
      (if (seq ids)
        (assoc state :gc (update (gc-of state) :pinned into ids))
        state))))


(defn handle-effect
  "Dispatch an effect and return {:state updated-state :value v :blocked? bool}.
   park-entry-fns maps :stream/put and :stream/next to functions that build
   wait entries.

   `effect` must be a `yin.vm.effect` value minted by `module/make-effect`
   (D4); a map, whatever its keys, is data and is refused here.

   A parked entry is stored as the builder left it plus, for a writer, the
   `:datom` it retries: registers and resource ids only. Neither the live
   stream handle nor a restore closure is attached — `check-wait-set`
   resolves handles from `:resources` at every poll, and the scheduler that pops
   a woken entry dispatches restoration itself — so a blocked entry is pure
   data and survives serialization."
  [state effect {:keys [park-entry-fns], :as opts}]
  (when-not (module/effect? effect)
    (fail "Not an effect" {:reason :not-an-effect}))
  (let [park-entry (get park-entry-fns (:effect effect))
        result
        (case (:effect effect)
          :vm/store-put {:state (put-active state
                                            (store-context state)
                                            (:key effect)
                                            (:val effect)),
                         :value (:val effect),
                         :blocked? false}
          :stream/make
          (let [[id s'] (gensym state "stream")
                [stream-ref new-state] (handle-make s' effect id)]
            {:state new-state, :value stream-ref, :blocked? false})
          :stream/cursor
          (let [[id s'] (gensym state "cursor")
                [cursor-ref new-state]
                (case (gate-refuse! state effect)
                  :running
                  (handle-cursor-unminted s' effect id (or (:id-counter state) 0))
                  (handle-cursor s' effect id))]
            {:state new-state, :value cursor-ref, :blocked? false})
          :stream/put
          (let [state (pin-refs state (:val effect))
                result (handle-put state effect)]
            (if (:park result)
              (let [built-entry (when park-entry
                                  (park-entry state effect result))
                    built-entry (if (and built-entry (not (:datom built-entry)))
                                  (assoc built-entry :datom (:val effect))
                                  built-entry)]
                (if (and built-entry (= :running (vm/gate-mode state)))
                  (let [[n s'] (issue-number (:state result))]
                    (handle-stream-block
                      (assoc result :state s')
                      (assoc built-entry :yin.k/issue n)))
                  (handle-stream-block result built-entry)))
              {:state (:state result),
               :value (:value result),
               :blocked? false}))
          :stream/next
          (let [result (handle-next state effect)]
            (if (:park result)
              (let [built-entry (when park-entry
                                  (park-entry state effect result))]
                (handle-stream-block result built-entry))
              {:state (:state result),
               :value (:value result),
               :blocked? false}))
          :stream/poll
          (let [result (handle-poll state effect)]
            (if (and (:park result) (= :running (vm/gate-mode state)))
              (let [builder (or (get park-entry-fns :stream/poll)
                                (get park-entry-fns :stream/next))
                    built (when builder (builder state effect result))]
                (handle-stream-block
                  result
                  (when built
                    (assoc built
                           :reason :observe
                           :op :poll
                           :cursor-ref (:cursor-ref result)
                           :stream-id (:stream-id result)))))
              {:state (:state result),
               :value (:value result),
               :blocked? false}))
          :stream/close
          (let [_ (gate-refuse! state effect)
                close-result (handle-close state effect)]
            {:state (:state close-result), :value nil, :blocked? false})
          ;; `:heap` is VM state, not continuation state: a write is seen
          ;; by every holder of the ref and survives continuation invocation
          :cell/new
          (let [[id s'] (gensym (count-allocation state (:val effect)) "cell")
                ref (issue-ref s' :cell-ref id)]
            {:state (heap-write s' id (:seal ref) (:val effect)),
             :value ref,
             :blocked? false})
          :cell/get
          (let [id (check-ref! state :cell/get :cell-ref (:cell effect))]
            ;; the content is answered as data, never re-interpreted
            {:state state,
             :value (get-in state [:heap id :value]),
             :blocked? false})
          :cell/set!
          (let [id (check-ref! state :cell/set! :cell-ref (:cell effect))]
            {:state (heap-write state id (get-in state [:heap id :seal])
                                (:val effect)),
             :value (:val effect),
             :blocked? false})
          ;; The cell-ref ruling of record: the same heap+seal predicate
          ;; `check-ref!` consults (r10), answered as data instead of
          ;; failing closed, so compiled call routing can ask the issuer
          ;; whether it issued a reference. A pure query: no state change,
          ;; never fatal, and the engine learns no frontend semantics.
          :cell/authentic?
          {:state state,
           :value (authentic-ref? state :cell-ref (:cell effect)),
           :blocked? false}
          ;; The privileged mint: a fresh sealed cell with `:value` and a
          ;; private `:provenance` sibling installed atomically. Provenance
          ;; is opaque to the engine; it is answered only by `:cell/provenance`.
          :cell/new-provenance
          (let [_ (when (nil? (:provenance effect))
                    (fail "Provenance mint refuses nil provenance"
                          {:reason :nil-provenance, :effect :cell/new-provenance}))
                [id s'] (gensym (count-allocation state
                                                  (:val effect)
                                                  (:provenance effect))
                                "cell")
                ref (issue-ref s' :cell-ref id)]
            {:state (assoc-in s' [:heap id] {:value (:val effect),
                                             :seal (:seal ref),
                                             :provenance (:provenance effect)}),
             :value ref,
             :blocked? false})
          ;; The private reader: authenticate before consulting the slot, so
          ;; an unauthenticated candidate answers nil instead of refusing.
          ;; Never fatal, never mutating.
          :cell/provenance
          (let [ref (:cell effect)]
            {:state state,
             :value (when (authentic-ref? state :cell-ref ref)
                      (get-in state [:heap (:id ref) :provenance])),
             :blocked? false})
          (let [[id s'] (gensym state "effect")
                handler (module/get-effect-handler (:modules state)
                                                   (:effect effect))]
            (if handler
              (handler s' effect (assoc opts :id id))
              (fail "Unknown effect" {:effect (:effect effect)}))))]
    (update result
            :state
            (fn [result-state]
              (telemetry/emit-snapshot (assoc result-state
                                              :value (:value result))
                                       :effect
                                       {:effect-type (:effect effect)})))))


;; =============================================================================
;; Program Cache Machinery
;; =============================================================================

(def default-compiled-cache-limit 8)


(defn build-program-index
  [datoms]
  (group-by first (vec datoms)))


(defn frame-versions
  [frame]
  (loop [f frame
         acc #{}]
    (if (map? f)
      (let [acc (cond-> acc (:compiled-version f) (conj (:compiled-version f)))]
        (recur (:next f) acc))
      acc)))


(defn collect-frame-versions
  [frames]
  (reduce (fn [acc f] (into acc (frame-versions f))) #{} (or frames [])))


(defn pinned-compiled-versions
  [vm]
  (let [active (:active-compiled-version vm)
        k-versions (frame-versions (:k vm))
        parked-versions (collect-frame-versions (vals (:parked vm)))
        ready-versions (collect-frame-versions (:ready-queue vm))
        wait-versions (collect-frame-versions (:wait-set vm))]
    (cond-> (clojure.set/union k-versions
                               parked-versions
                               ready-versions
                               wait-versions)
      active (conj active))))


(defn trim-compiled-cache
  [vm]
  (let [cache (:compiled-by-version vm)
        limit
        (max 1 (or (:compiled-cache-limit vm) default-compiled-cache-limit))]
    (if (> (count cache) limit)
      (let [pinned (pinned-compiled-versions vm)
            sorted-versions (reverse (sort (keys cache)))
            to-keep (into pinned (take limit sorted-versions))]
        (assoc vm :compiled-by-version (select-keys cache to-keep)))
      vm)))


(defn cache-compiled-artifact
  [vm version artifact program-index]
  (-> vm
      (assoc :compile-dirty? false
             :datom-index program-index
             :active-compiled-version version)
      (update :compiled-by-version (fnil assoc {}) version artifact)
      trim-compiled-cache))


(defn ensure-compiled-version
  [vm version compile-fn]
  (if-let [artifact (get-in vm [:compiled-by-version version])]
    [vm artifact]
    (let [program-datoms (vec (or (:datoms vm) []))
          program-root-eid (:program-root-eid vm)]
      (when (or (empty? program-datoms) (nil? program-root-eid))
        (fail "Canonical program is not loaded" {:program-version version}))
      (let [program-index (or (:datom-index vm)
                              (build-program-index program-datoms))
            artifact (compile-fn program-root-eid program-datoms program-index)
            vm' (cache-compiled-artifact vm version artifact program-index)]
        [vm' artifact]))))


(defn maybe-recompile-at-boundary
  [vm compile-fn]
  (if (and (:compile-dirty? vm)
           (seq (:datoms vm))
           (some? (:program-root-eid vm)))
    (ensure-compiled-version vm (:program-version vm) compile-fn)
    [vm nil]))
