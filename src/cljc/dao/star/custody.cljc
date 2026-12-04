(ns dao.star.custody
  "Mode 2 exclusive custody helpers for dao.star (docs/design/dao.star.mode2.md):
   - Grammatical ledger redaction classified by :dao.star/custody-occurrence K
   - Kept-cursor browser read-ledger! with confirmed remote boundary detection
   - Pre-ShiBi channel-bound allow-list and hostile return validation (bytes/steps)
   - Semantic-only missing-module fetch loop over pinned :yin.k/modules
   - Browser/server Mode 2 handoff, carried-stream restriction, and lease coupling"
  (:require [dao.jing :as jing]
            [dao.jing.cbor :as cbor]
            [dao.star.facts :as facts]
            [dao.stream :as stream]
            [dao.stream.journal :as journal]
            [yin.vm.ucf.holder.driver :as holder-driver]
            [yin.vm.ucf.holder.kernel :as holder-kernel]
            [yin.vm.ucf.ledger :as ledger]))


;; -----------------------------------------------------------------------------
;; Grammatical ledger redaction (N2, mode2.md:63)
;; -----------------------------------------------------------------------------

(def ^:private redaction-value :dao.star/redacted)
(def ^:private redaction-source {:dao.star/redacted true})
(def ^:private redaction-intent "redacted")


(def ^:private occurrence-attrs
  #{:yin.k/occurrence})


(def ^:private target-attrs
  #{:yin.k/target})


(def ^:private payload-attrs
  #{:yin.k/value :yin.k/observed :yin.k/source :yin.k/intent})


(defn own-occurrences
  "Derive the set of custody occurrences K belonging to `lineage` from
   attributed session-facts history rows (`{:lineage S :value fact}`)."
  [history lineage]
  (reduce (fn [acc {:keys [value] :as row}]
            (let [s (or (:lineage row) (:dao.star/lineage value))]
              (if (and (= lineage s)
                       (= :export (facts/fact-kind value))
                       (some? (:dao.star/custody-occurrence value)))
                (conj acc (:dao.star/custody-occurrence value))
                acc)))
          #{}
          history))


(defn- tx-occurrences
  "Extract explicit custody occurrences and target refs from a transaction's
   datoms, updating `state` (`{:target->k ... :lease->k ...}`) as facts unfold."
  [state datoms]
  (let [by-e (group-by #(nth % 0) datoms)
        tx-ks (into #{}
                    (keep (fn [[_ a v]]
                            (cond
                              (occurrence-attrs a) v
                              (and (= :yin.k/op-id a) (map? v)) (:yin.k/occurrence v)
                              :else nil)))
                    datoms)
        explicit-k (when (= 1 (count tx-ks)) (first tx-ks))
        state' (reduce (fn [st [_ a v]]
                         (cond
                           (and (target-attrs a) explicit-k)
                           (assoc-in st [:target->k v] explicit-k)

                           (and (= :dao.lease/lease a) explicit-k)
                           (assoc-in st [:lease->k v] explicit-k)

                           :else st))
                       state
                       datoms)
        inferred-ks (into tx-ks
                          (mapcat (fn [[_ ds]]
                                    (keep (fn [[_ a v]]
                                            (case a
                                              :yin.k/target (get-in state' [:target->k v])
                                              :dao.lease/lease (get-in state' [:lease->k v])
                                              :yin.k/incarnation (get-in state' [:lease->k v])
                                              nil))
                                          ds)))
                          by-e)]
    [state' inferred-ks]))


(defn- redact-datom
  [[e a _v t op :as d]]
  (case a
    :yin.k/value [e a redaction-value t op]
    :yin.k/observed [e a redaction-value t op]
    :yin.k/source [e a redaction-source t op]
    :yin.k/intent [e a redaction-intent t op]
    d))


(defn- payload-bearing?
  [datoms]
  (boolean (some #(contains? payload-attrs (nth % 1)) datoms)))


(defn redact-record
  "Redact one authority ledger record for `own-ks`. Returns `[state' record']`
   or `[state' {::defect :unresolved-ownership}]` when ownership of a
   payload-bearing record cannot be resolved."
  [state own-ks record]
  (let [tx (:dao.space/transaction record)
        datoms (:datoms tx)]
    (if-not (and (map? tx) (vector? datoms))
      [state {::defect :malformed-record}]
      (let [[state' ks] (tx-occurrences state datoms)
            foreign? (boolean (some #(not (contains? own-ks %)) ks))
            unresolved? (and (empty? ks) (payload-bearing? datoms))]
        (cond
          unresolved? [state' {::defect :unresolved-ownership}]
          foreign? [state' (assoc-in record [:dao.space/transaction :datoms]
                                     (mapv redact-datom datoms))]
          :else [state' record])))))


(defn redact-ledger
  "Classify and redact a dense authority ledger prefix `[r0 r1 ...]` for
   `lineage` against `history` (attributed session facts). Returns
   `{:records [...]}` or `{::defect :unresolved-ownership}` on fail-closed."
  [history lineage records]
  (let [own-ks (own-occurrences history lineage)]
    (loop [state {:target->k {} :lease->k {}}
           remaining records
           out []]
      (if-let [rec (first remaining)]
        (let [[state' res] (redact-record state own-ks rec)]
          (if (::defect res)
            res
            (recur state' (rest remaining) (conj out res))))
        {:records out}))))


;; -----------------------------------------------------------------------------
;; Kept-cursor browser read-ledger! (mode2.md:63)
;; -----------------------------------------------------------------------------

(defn make-ledger-reader
  "Create kept-cursor state for reading the redacted authority ledger from 0."
  [handle]
  (let [mint (stream/cursor handle stream/anchor-oldest)]
    (when-not (= :dao.stream/ok (:dao.stream/outcome mint))
      (throw (ex-info "Cannot mint ledger reader cursor" {:outcome mint})))
    {:handle handle
     :cursor (:dao.stream/cursor mint)
     :records []
     :gapped? false
     :confirmed? false}))


(defn read-ledger-step!
  "Advance the kept-cursor ledger reader by draining available deltas.
   Confirmed remote boundary holds only on `:dao.stream/ok` whose `:more`
   ends in `:dao.stream/blocked` (or local `:dao.stream/blocked`). A lone
   remote `:dao.stream/blocked` leaves `:confirmed? false` (pending).
   On `:dao.stream/gap`, resets to 0 so the caller rebuilds from oldest."
  [reader]
  (let [handle (:handle reader)]
    (loop [c (:cursor reader)
           recs (:records reader)
           saw-ok? false
           confirmed? false]
      (let [r (stream/next handle c)
            outcome (:dao.stream/outcome r)]
        (case outcome
          :dao.stream/ok
          (let [c' (:dao.stream/cursor r)
                recs' (conj recs (:dao.stream/value r))
                more (:dao.stream/more r)]
            (if (some? more)
              (if (some #(= :dao.stream/gap (:dao.stream/outcome %)) more)
                (let [mint (stream/cursor handle stream/anchor-oldest)]
                  {:handle handle
                   :cursor (or (:dao.stream/cursor mint) c')
                   :records []
                   :gapped? true
                   :confirmed? false})
                (let [more-ok (filter #(= :dao.stream/ok (:dao.stream/outcome %)) more)
                      more-vals (map :dao.stream/value more-ok)
                      last-ok-c (or (:dao.stream/cursor (last more-ok)) c')
                      last-more (last more)
                      tail-blocked? (#{:dao.stream/blocked :dao.stream/end}
                                     (:dao.stream/outcome last-more))]
                  {:handle handle
                   :cursor last-ok-c
                   :records (into recs' more-vals)
                   :gapped? false
                   :confirmed? (boolean tail-blocked?)}))
              (recur c' recs' true false)))

          :dao.stream/blocked
          (if (or saw-ok? (not (:dao.stream/remote? (stream/descriptor handle))))
            {:handle handle
             :cursor c
             :records recs
             :gapped? false
             :confirmed? true}
            {:handle handle
             :cursor c
             :records recs
             :gapped? false
             :confirmed? false})

          :dao.stream/end
          {:handle handle
           :cursor c
           :records recs
           :gapped? false
           :confirmed? true}

          :dao.stream/gap
          (let [mint (stream/cursor handle stream/anchor-oldest)]
            {:handle handle
             :cursor (or (:dao.stream/cursor mint) c)
             :records []
             :gapped? true
             :confirmed? false})

          {:handle handle
           :cursor c
           :records recs
           :gapped? false
           :confirmed? confirmed?})))))


(defn fold-redacted-ledger
  "Fold a redacted ledger prefix using unmodified `ledger/fold-record`."
  [arbitration records]
  (reduce (fn [proj rec]
            (if (::ledger/defect proj)
              (reduced proj)
              (ledger/fold-record proj rec)))
          (ledger/empty-projection arbitration)
          records))


;; -----------------------------------------------------------------------------
;; Pre-ShiBi allow-list & hostile return validation (mode2.md:57)
;; -----------------------------------------------------------------------------

(defn allow-listed-channel?
  "True when `channel` matches the live lineage credential binding recorded in
   Gate 3's authorization snapshot."
  [snapshot lineage channel]
  (and (some? channel)
       (= channel (get-in snapshot [:bindings lineage :channel]))))


(defn validate-frame-size
  "Enforce `:max-bytes` before decoding hostile return bytes."
  [bytes max-bytes]
  (let [n #?(:cljd (.-length bytes)
             :clj (alength ^bytes bytes)
             :cljs (.-length bytes))]
    (if (and (some? max-bytes) (> n max-bytes))
      {:ok? false
       :error {:dao.star/error :budget-exceeded
               :dao.star/budget :bytes
               :dao.star/actual n
               :dao.star/limit max-bytes}}
      {:ok? true :bytes n})))


(defn admit-return!
  "Validate and admit hostile returning bytes from `channel` under pre-ShiBi
   allow-list, byte/step budgets, delegated receiver registry, and server-only
   stream constraints. Returns `{:ok? true :machine m}` or
   `{:ok? false :error ...}`."
  [{:keys [snapshot lineage channel bytes address max-bytes max-steps
           receiver attach! server-identities admitted-modules]}]
  (if-not (allow-listed-channel? snapshot lineage channel)
    {:ok? false :error {:dao.star/error :unauthorized-channel :dao.stream.remote/channel channel}}
    (let [sz (validate-frame-size bytes max-bytes)]
      (if-not (:ok? sz)
        sz
        (let [delegated (set server-identities)
              checked-attach!
              (fn [desc]
                (let [id (:dao.stream/identity desc)]
                  (if (contains? delegated id)
                    (attach! desc)
                    {:dao.stream/outcome :dao.stream/refused
                     :yin.k/status :yin.k/unsatisfied
                     :yin.k/identity id})))]
          (if (and address (not (jing/segment-bytes-match? address bytes)))
            {:ok? false :error {:yin.k/status :yin.k/hash-mismatch
                                :dao.star/address address}}
            (try
              (let [wire (cbor/decode bytes)
                    lowered (holder-kernel/lower-task
                              receiver wire checked-attach!
                              {:budget {:steps max-steps}
                               :yin.k/admitted-modules (or admitted-modules {})})]
                (if (or (nil? lowered) (= :yin.k/unsatisfied (:yin.k/status lowered)))
                  {:ok? false :error (or lowered {:dao.star/error :lower-failed})}
                  (let [m (if max-steps
                            (holder-kernel/run lowered max-steps)
                            lowered)]
                    (if (and max-steps (holder-kernel/running? m))
                      {:ok? false
                       :error {:dao.star/error :budget-exceeded
                               :dao.star/budget :steps
                               :dao.star/limit max-steps}}
                      {:ok? true :machine m}))))
              (catch #?(:cljd Object :clj Throwable :cljs :default) e
                (let [d (ex-data e)]
                  {:ok? false
                   :error (or d {:dao.star/error :invalid-return
                                 :message (ex-message e)})})))))))))


;; -----------------------------------------------------------------------------
;; Semantic-only missing-module fetch loop (mode2.md:67)
;; -----------------------------------------------------------------------------

(defn fetch-missing-modules
  "On a `:semantic` receiver, fetch missing module manifests and code images
   at most once per name from pinned `:yin.k/modules` via `fetch-fn`
   (`(fn [address] {:ok? bool :bytes bytes :value decoded})`), retrying
   identical pack bytes at most once. Native receivers (`:register`/`:stack`)
   refuse module-requiring tasks before attach."
  [{:keys [kernel missing-names policy-names pinned-modules fetch-fn]}]
  (if (not= :semantic kernel)
    {:ok? false
     :error {:yin.k/status :yin.k/unsupported
             :yin.k/kind :installs
             :dao.star/reason :native-kernel-refuses-modules}}
    (if-let [bad (first (remove (set policy-names) missing-names))]
      {:ok? false :error {:yin.k/status :yin.k/unsatisfied
                          :yin.module/name bad}}
      (let [allowed (set missing-names)]
        (loop [names (seq allowed)
               admitted {}
               seen-addrs #{}]
          (if-let [mname (first names)]
            (if-let [manifest-addr (get pinned-modules mname)]
              (let [attempt (fn []
                              (let [res (fetch-fn manifest-addr)]
                                (if (:ok? res)
                                  res
                                  (fetch-fn manifest-addr))))
                    r1 (when-not (contains? seen-addrs manifest-addr) (attempt))]
                (if-not (:ok? r1)
                  {:ok? false :error {:yin.k/status :yin.k/unsatisfied
                                      :yin.module/name mname
                                      :dao.star/address manifest-addr}}
                  (let [manifest (or (:value r1)
                                     (jing/segment-value manifest-addr (:bytes r1)))
                        code-addr (get-in manifest [:yin.module/derivations :yin.semantic/code])
                        r2 (when (and code-addr (not (contains? seen-addrs code-addr)))
                             (let [res (fetch-fn code-addr)]
                               (if (:ok? res) res (fetch-fn code-addr))))]
                    (if (and code-addr (not (:ok? r2)))
                      {:ok? false :error {:yin.k/status :yin.k/unsatisfied
                                          :yin.module/name mname
                                          :dao.star/address code-addr}}
                      (recur (rest names)
                             (assoc admitted mname
                                    (cond-> {:yin.module/manifest manifest
                                             :yin.module/address manifest-addr}
                                      code-addr (assoc :yin.semantic/code (:bytes r2)
                                                       :yin.semantic/address code-addr)))
                             (cond-> (conj seen-addrs manifest-addr)
                               code-addr (conj code-addr)))))))
              {:ok? false :error {:yin.k/status :yin.k/unsatisfied
                                  :yin.module/name mname}})
            {:ok? true :admitted-modules admitted}))))))


;; -----------------------------------------------------------------------------
;; Carried stream delegation & browser assembly helpers (mode2.md:56-59)
;; -----------------------------------------------------------------------------

(defn make-delegated-serve
  "Browser-side :serve! for Mode 2 hand-back: re-answers existing delegated
   server descriptors for handles in `delegated-handles` (`{handle desc}`),
   and returns `nil` for any non-server handle so export refuses/fails."
  [delegated-handles]
  (fn [handle]
    (get delegated-handles handle)))


(defn make-notice-deduper
  "Deduplicate Mode 2 handoff notices by `[authority address]`."
  []
  (let [seen (atom #{})]
    (fn [pinned-authority notice]
      (let [{:dao.star/keys [address arbitration content]} notice]
        (when (and (jing/segment-address? address)
                   (= pinned-authority arbitration)
                   (map? content))
          (let [k [arbitration address]]
            (when-not (contains? @seen k)
              (swap! seen conj k)
              notice)))))))


(defn lineage-custody-active?
  "True when authoritative arbitration ledger shows a fresh grant or renewal
   for custody occurrence `k` (`:yin.k/occurrences` has live lease or bound
   record)."
  [projection k]
  (let [occ (get-in projection [:occurrences k])]
    (boolean (and occ
                  (some? (:dao.lease/lease occ))
                  (nil? (:yin.k/closed occ))
                  (not (:yin.k/quarantined occ))))))


(defn make-browser-holder
  "Assemble a browser-side `holder/driver` over non-durable memory journal,
   `read-ledger!` closure, synchronous `store`, and configured `kernel`
   (`:register` default, `:stack`, or `:semantic`)."
  [{:keys [bytes address append-request! read-ledger! reply-reader
           outcome-reader store clock kernel receiver-template
           delegated-handles attach! observe!]}]
  (let [journal (:dao.stream/handle
                  (journal/open!
                    (journal/memory-backend (atom []) nil) nil))
        configured (holder-kernel/configure
                     {:kind (or kernel :register)}
                     {:kernel (or kernel :register)
                      :semantic-template receiver-template})
        cfg {:bytes bytes
             :address address
             :append-request! append-request!
             :read-ledger! read-ledger!
             :reply-reader reply-reader
             :outcome-reader outcome-reader
             :store store
             :clock clock
             :journal journal
             :receiver configured
             :serve! (make-delegated-serve (or delegated-handles {}))
             :attach! attach!
             :observe! observe!}]
    (holder-driver/initial cfg)))
