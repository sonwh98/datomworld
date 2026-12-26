(ns yang.postgraphics.wgpu.composer
  "A surface-local cadence reducer and a queue-independent symbolic linker."
  (:require [clojure.walk :as walk]
            [dao.host.bytes :as bytes]
            [dao.jing :as jing]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.word :as word]))


(defn- require-plan
  [ok reason]
  (when-not ok (throw (ex-info (name reason) {:reason reason}))))


(defn- resolve-reference
  [versions aliases reference]
  (let [label (:resource reference)
        id (get aliases label label)
        {:keys [generation revision]} (get versions id)
        generation (or (:generation reference) generation)
        revision (or (:revision reference) revision)
        next (:dao.nao.wgpu/next-revision reference)]
    (require-plan (and id generation revision) :missing-dependency)
    (cond-> (assoc reference :resource id :generation generation)
      next (assoc :dao.nao.wgpu/expected-revision
                  (get reference :dao.nao.wgpu/expected-revision revision))
      (not next) (assoc :revision revision))))


(defn- resolve-step
  [aliases [versions steps] step]
  (let [pinned (walk/postwalk (fn [x]
                                (if (and (map? x) (contains? x :resource))
                                  (resolve-reference versions aliases x)
                                  x))
                              step)
        writes (into {} (keep (fn [x]
                                (when (and (map? x) (:resource x) (:dao.nao.wgpu/next-revision x))
                                  [(:resource x) (:dao.nao.wgpu/next-revision x)])))
                     (tree-seq coll? seq pinned))]
    [(reduce-kv #(assoc-in %1 [%2 :revision] %3) versions writes) (conj steps pinned)]))


(defn- address
  [commands]
  (jing/segment-key (mapv #(jing/blake3-bytes (command/canonical-bytes %)) commands)))


(defn finalize-plan
  "Assign monotonic request IDs after last-request on epoch, then derive
   :commands, :address, :correlation and :derivation from the numbered
   commands. This is the only place a plan acquires request IDs: its identity
   and correlation are finalized after numbering, so they always match the
   commands the device receives."
  [{:keys [commands correlation derivation provenance selection] :as plan} epoch last-request]
  (let [[numbered request]
        (reduce (fn [[out cursor] c]
                  (let [req (word/add cursor word/one)]
                    [(conj out (command/normalize
                                 (assoc c
                                        :dao.nao.wgpu/epoch epoch
                                        :dao.nao.wgpu/request req)))
                     req]))
                [[] (or last-request word/zero)]
                commands)
        key (address numbered)
        prov (or provenance (some-> derivation second (dissoc :output :selection)) {})
        bound (or selection (some-> derivation second :selection))]
    (assoc plan
           :commands numbered
           :address key
           :correlation [epoch request (get correlation 2) (get correlation 3)]
           :derivation [key (cond-> prov
                              true (assoc :output key)
                              bound (assoc :selection bound))])))


(defn plan-identity
  "Content key of a display plan as submitted, fixed before any arbiter
   assigns request IDs: the authored payload itself (selection and fragments)
   for an authored plan, the payload a closed plan was linked from otherwise.
   nil for a plan without a selection."
  [plan]
  (when (:selection plan)
    (jing/segment-key (or (:authored plan) plan))))


(defn link
  "Close one authored plan against a device epoch. Setup controls precede the
   optional pass. All references resolve against one committed snapshot and
   authored ordered writes. The caller owns arbitration and append."
  [{:keys [epoch last-request surfaces resources backings programs last-generation]}
   {:keys [surface generation setup steps uploads aliases selection provenance] :as plan}]
  (let [slot (when surface (get-in surfaces [surface :slot] surface))
        configured (when surface (get surfaces slot))
        _ (require-plan (and (= epoch (:epoch plan))
                             (or (nil? surface) (= generation (:generation (or configured (get surfaces surface)))))
                             (or (nil? selection)
                                 (= [epoch surface generation] ((juxt :epoch :surface :generation) selection))))
                        :stale)
        versions (into {} (map (fn [[id backing]] [id (get backings backing)])) resources)
        setup (filterv (fn [{op :dao.nao.wgpu/op id :dao.nao.wgpu/id digest :dao.nao.wgpu/digest
                             bindings :dao.nao.wgpu/bindings vertex :dao.nao.wgpu/vertex}]
                         (if-let [program (and (= op :dao.nao.wgpu/program) (get programs id))]
                           (do
                             (require-plan (= [digest (vec (sort-by first bindings)) vertex]
                                              ((juxt :digest :bindings :vertex) program))
                                           :stale)
                             false)
                           true)) setup)
        [versions _] (reduce (fn [[versions generation] c]
                               (if (and (= :dao.nao.wgpu/resource (:dao.nao.wgpu/op c))
                                        (= :put (:dao.nao.wgpu/action c)))
                                 (let [g (inc generation)]
                                   (require-plan (word/u32? g) :capacity)
                                   [(assoc versions (:dao.nao.wgpu/id c)
                                           {:generation g :revision (:dao.nao.wgpu/next-revision c)}) g])
                                 [versions generation]))
                             [versions (or last-generation 0)] setup)
        [versions uploads] (reduce (partial resolve-step aliases) [versions []] uploads)
        [_ steps] (reduce (partial resolve-step aliases) [versions []] steps)
        commands (cond-> setup
                   (or surface (seq steps) (seq uploads))
                   (conj (cond-> {:dao.nao.wgpu/op :dao.nao.wgpu/pass
                                  :dao.nao.wgpu/steps steps :dao.nao.wgpu/uploads uploads}
                           surface (assoc :dao.nao.wgpu/surface {:slot slot :generation generation}
                                          :dao.nao.wgpu/present? true
                                          :dao.nao.wgpu/attempt (:attempt-id selection)))))]
    (finalize-plan {:commands commands
                    :correlation [epoch nil slot generation]
                    :provenance provenance
                    :selection selection
                    :authored plan}
                   epoch last-request)))


(defn deadline
  "Floor once from the anchor, including the carry every third frame."
  [anchor n]
  (word/add anchor (word/add (word/mul (word/from-number (quot n 3)) [25000 0])
                             (word/from-number (quot (* 25000 (mod n 3)) 3)))))


(def default-snapshot-byte-cap 67108864)
(def default-fragment-byte-cap 16777216)


(defn canonical-byte-size
  "Compute deterministic canonical CBOR byte size of a portable value."
  [v]
  (bytes/length (jing/canonical-bytes v)))


(defn charged-bytes
  "Occupancy charged for one portable value. The canonical CBOR byte size is
   the minimum charge, so a positive :bytes hint can only raise it: an
   oversized payload declaring :bytes 1 still exceeds the cap. Throws
   {:reason reason} for a value with no canonical form or a non-positive hint."
  [v reason]
  (let [canonical (try
                    (canonical-byte-size v)
                    (catch #?(:cljd Object :cljs :default :default Exception) _
                      (require-plan false reason)))]
    (if (contains? v :bytes)
      (let [b (:bytes v)]
        (require-plan (and (integer? b) (pos? b)) reason)
        (max canonical b))
      canonical)))


(defn open
  ([epoch] (open epoch {}))
  ([epoch {:keys [snapshot-byte-cap fragment-byte-cap]}]
   (cond-> {:epoch epoch :attempt word/zero :pending {} :positions {}
            :rings {} :ring-bytes {} :grants {}}
     snapshot-byte-cap (assoc :snapshot-byte-cap snapshot-byte-cap)
     fragment-byte-cap (assoc :fragment-byte-cap fragment-byte-cap))))


(defn resident-bytes
  "Return accounted byte residency across snapshot rings, the active barrier
   fragments and the plans unsettled attempts still retain."
  [s]
  (let [snap (reduce + 0 (vals (:ring-bytes s)))
        frag (get-in s [:barrier :fragment-bytes] 0)
        pending (reduce + 0 (keep :plan-bytes (vals (:pending s))))]
    {:snapshots snap :fragments frag :pending pending :total (+ snap frag pending)}))


(def snapshots #{:world :tracking :observation :surface :telemetry :cadence})
(def lifecycle #{:grant :release :loss :outcome :facts :dispatched})


(defn- remember
  "Each snapshot sample is charged by charged-bytes: a positive :bytes hint
   or its canonical CBOR byte size, whichever is larger."
  [s port position value]
  (let [gap? (= :gap (:kind value))
        sample (if gap? (:replacement value) value)
        n (if (= port :artifacts) 2 4)
        prior (if gap? [] (get-in s [:rings port] []))
        _ (require-plan (and sample (not= false (:complete? sample))) :snapshot)
        cap (get s :snapshot-byte-cap default-snapshot-byte-cap)
        ring (vec (take-last n (conj prior [position sample])))
        ring-bytes (reduce + 0 (map #(charged-bytes (second %) :snapshot) ring))]
    (require-plan (<= ring-bytes cap) :snapshot)
    (cond-> (-> s
                (assoc-in [:rings port] ring)
                (assoc-in [:ring-bytes port] ring-bytes))
      (and (= port :surface) (:surface s)
           (not= (select-keys (:surface s) [:surface :generation :coordinate-space-id :capabilities :epoch])
                 (select-keys sample [:surface :generation :coordinate-space-id :capabilities :epoch])))
      (dissoc :barrier :tick :grants)
      (= port :surface) (assoc :surface sample))))


(defn- timestamp
  [v]
  (if (word/pair? v) v (word/from-number v)))


(defn- latest
  [s port limit pred]
  (first (filter (fn [[pos sample]] (and (<= pos limit) (pred sample)))
                 (reverse (get-in s [:rings port])))))


(defn- credit?
  [s token now]
  (let [grant (get-in s [:grants token])]
    (and grant (= (:epoch s) (:epoch grant))
         (= (select-keys (:surface s) [:surface :generation]) (select-keys grant [:surface :generation]))
         (word/<=? now (:expires-us grant)))))


(defn- freeze-selection
  [s {:keys [now-us tracking-tail]}]
  (let [{:keys [tails predicted-us deadline-us token expected slots cutoff-us]} (:tick s)
        {:keys [surface generation coordinate-space-id capabilities epoch]} (:surface s)
        caught? (every? (fn [[k pos]] (<= pos (get-in s [:positions k] -1)))
                        (assoc tails :tracking tracking-tail))
        [wi world] (latest s :world (:world tails) #(word/<=? (timestamp (or (:at-us %) (get-in % [:clocks :anchor-us]))) cutoff-us))
        addr (:dao.postgraphics/world world)
        profile (:dao.postgraphics/profile world)
        [oi view] (latest s :observation (:observation tails)
                          #(and (= addr (:dao.postgraphics/world %))
                                (= predicted-us (timestamp (get-in % [:clocks :predicted-display-us] predicted-us)))))
        [ai artifact] (latest s :artifacts (:artifacts tails)
                              #(= [addr profile capabilities] ((juxt :source :profile :capabilities) %)))
        latch (word/sub predicted-us [2000 0])
        [ti tracking] (latest s :tracking tracking-tail
                              #(and (:valid? %) (= coordinate-space-id (:coordinate-space-id %))
                                    (word/<=? (timestamp (:sample-us %)) now-us)
                                    (= predicted-us (timestamp (:predicted-us % predicted-us)))))
        attempt (word/add (:attempt s) word/one)
        s (dissoc s :tick)]
    (if (and caught? (word/<=? cutoff-us now-us) (word/<=? now-us latch)
             (= epoch (:epoch s)) (= (:surface tails) (get-in s [:positions :surface]))
             (< (count (:pending s)) 2) (credit? s token now-us)
             addr profile (:address view) (:output artifact) (:pose tracking)
             (vector? slots) (<= (count slots) 4096) (vector? expected) (<= (count expected) 4096) (= (count expected) (count (set expected)))
             (= (count slots) (count (set slots))) (every? (set expected) (map first slots)))
      (let [selection {:attempt-id attempt :epoch epoch :world-addr addr
                       :effective-view {:observation (:address view) :pose (:pose tracking)
                                        :sample-us (timestamp (:sample-us tracking))}
                       :profile profile :artifacts (:output artifact) :capabilities capabilities
                       :surface surface :generation generation :coordinate-space-id coordinate-space-id
                       :positions (assoc (select-keys tails [:surface :telemetry :cadence])
                                         :world wi :observation oi :artifacts ai :tracking ti)
                       :predicted-us predicted-us :deadline-us deadline-us :on-missing :drop-display}
            key (jing/segment-key [selection expected slots])]
        [(assoc s :attempt attempt :barrier {:key key :selection selection :latched-us now-us :token token
                                             :expected expected :slots slots :seals {}})
         [:selection selection]])
      [s [:skipped :selection]])))


(defn- seal
  [s {:keys [key producer fragments] :as contribution}]
  (let [{current :key :keys [seals expected slots]} (:barrier s)
        prior (get seals producer)
        declared (filterv #(= producer (first %)) slots)
        cap (get s :fragment-byte-cap default-fragment-byte-cap)]
    (cond
      (or (nil? current) (not= key current)) [s [:discard contribution]]
      (= prior fragments) (if prior [s nil] [(dissoc s :barrier) [:fault :missing-seal]])
      (or prior (not (some #{producer} expected))
          (> (count fragments) 4096) (not (vector? fragments))
          (not= declared (mapv #(vector producer (:segment %)) fragments)))
      [(dissoc s :barrier) [:fault :conflicting-seal]]
      :else
      (let [contrib-bytes (reduce + 0 (map #(charged-bytes % :fragment-bytes) fragments))
            total-bytes (+ (get-in s [:barrier :fragment-bytes] 0) contrib-bytes)]
        (if (> total-bytes cap)
          [(dissoc s :barrier) [:fault :fragment-bytes]]
          [(-> s
               (assoc-in [:barrier :seals producer] fragments)
               (assoc-in [:barrier :fragment-bytes] total-bytes))
           nil])))))


(defn- append-fragment
  [out {:keys [setup steps uploads]}]
  (require-plan (every? #(or (nil? %) (vector? %)) [setup steps uploads]) :fragment)
  (-> out (update :setup into setup) (update :steps into steps) (update :uploads into uploads)))


(defn- assemble
  [{:keys [selection seals slots]}]
  (let [by-slot (into {} (for [[p fs] seals f fs] [[p (:segment f)] f]))
        ordered (mapv by-slot slots)]
    (reduce (fn [versions {:keys [reads writes attachments]}]
              (doseq [[id revision] reads]
                (require-plan (and (contains? versions id) (= revision (versions id))
                                   (not (contains? writes id))) :read-hazard))
              (doseq [[id revision] writes]
                (require-plan (= revision (inc (get versions id 0))) :write-hazard))
              (doseq [[id {:keys [load store shape]}] attachments]
                (let [prior (get versions [:attachment id])]
                  (require-plan (if prior (and (= :load load) (= [shape :store] prior)) (= :clear load))
                                :attachment-hazard)
                  (require-plan (#{:store :discard} store) :attachment-store)))
              (reduce-kv (fn [m id {:keys [shape store]}] (assoc m [:attachment id] [shape store]))
                         (merge versions writes) attachments))
            {} ordered)
    (let [payload (reduce append-fragment {:setup [] :steps [] :uploads []} ordered)]
      (merge (select-keys selection [:epoch :surface :generation]) payload
             {:selection selection
              :provenance {:source (:world-addr selection) :profile (:profile selection)
                           :capabilities (:capabilities selection) :input-position (:positions selection)
                           :interpreter :hash/yang-postgraphics-wgpu-lowering
                           :closure (:artifacts selection) :parameters {:slots slots}}}))))


(defn- admit
  "A deferred admission hands the authored plan over unnumbered: the arbiter
   assigns the request IDs, and a later :dispatched event binds the attempt
   to the correlation they produce. The plan stays with the pending attempt
   until then, still charged as residency."
  [s {:keys [now-us device defer-link?]}]
  (let [{:keys [token selection expected seals fragment-bytes] :as barrier} (:barrier s)
        id (:attempt-id selection)
        cleared (dissoc s :barrier)
        epoch-ok? (if device
                    (= (:epoch device) (:epoch s) (:epoch selection))
                    (= (:epoch s) (:epoch selection)))
        admitted (fn [pending]
                   (-> cleared
                       (update :grants dissoc token)
                       (assoc-in [:pending id] (assoc pending
                                                      :selection selection
                                                      :plan-bytes fragment-bytes
                                                      :dispatched? false))))]
    (if (and id epoch-ok?
             (word/<=? (:latched-us barrier) now-us)
             (word/<=? now-us (word/sub (:predicted-us selection) [1000 0]))
             (credit? s token now-us) (every? #(contains? seals %) expected))
      (let [authored (assemble barrier)]
        (if defer-link?
          [(admitted {:authored authored :correlation nil :address nil})
           [:authored-plan authored]]
          (let [plan (link device authored)]
            [(admitted {:plan plan
                        :correlation (:correlation plan)
                        :address (:address plan)})
             [:closed-plan plan]])))
      [cleared [:skipped :admission]])))


(defn transition
  "One tagged event. Positions increase independently on each port. Tick
   carries captured tails, latch carries the final tracking high-water mark.
   :dispatched binds a pending attempt to the correlation the arbiter assigned
   its request IDs to; :outcome settles an attempt only on that same
   correlation, or on nil for one dropped before any handoff."
  [s [port pos value]]
  (if (<= pos (get-in s [:positions port] -1))
    [s nil]
    (let [s (assoc-in s [:positions port] pos)]
      (try
        (cond
          (= port :loss) (if (and (word/u32? (:epoch value)) (> (:epoch value) (:epoch s)))
                           [(open (:epoch value) (select-keys s [:snapshot-byte-cap :fragment-byte-cap]))
                            [:cancel (:pending s)]]
                           [(assoc s :fault :loss) [:cancel (:pending s)]])
          (and (= :gap (:kind value)) (not (snapshots port)))
          [(assoc s :fault :gap) [:fault :gap]]
          (= port :dispatched) (let [id (:attempt-id value)
                                     entry (get-in s [:pending id])]
                                 (if (and entry (not (:dispatched? entry)) (:correlation value))
                                   [(assoc-in s [:pending id]
                                              (-> entry
                                                  (assoc :correlation (:correlation value)
                                                         :address (:address value)
                                                         :dispatched? true
                                                         :plan-bytes 0)
                                                  (dissoc :authored :plan)))
                                    [:bound value]]
                                   [s nil]))
          (= port :outcome) (let [id (:attempt-id value)
                                  entry (get-in s [:pending id])
                                  expected-corr (:correlation entry)
                                  actual-corr (:correlation value)
                                  valid? (and (some? entry)
                                              (if (some? expected-corr)
                                                (= actual-corr expected-corr)
                                                (and (nil? actual-corr)
                                                     (contains? #{:drop :dropped} (:result value)))))]
                              (if valid?
                                [(update s :pending dissoc id) [:settled value]]
                                [s nil]))
          (= port :release) [(update s :grants dissoc (:token value)) nil]
          (= port :facts) [s [:facts value]]
          (:fault s) [s nil]
          (= port :grant) (if (and (:token value) (= (:epoch s) (:epoch value))
                                   (< (count (:grants s)) 2))
                            [(assoc-in s [:grants (:token value)] value) nil]
                            [s [:discard value]])
          (= port :cadence)
          (let [value (if (= :gap (:kind value)) (:replacement value) value)
                predicted (if-let [xr (:predicted-us value)] (timestamp xr)
                                  (deadline (timestamp (:anchor-us value)) (:frame value)))
                cutoff (timestamp (:cutoff-us value))]
            (require-plan (and (word/<=? (:last-cutoff s word/zero) cutoff)
                               (word/<=? cutoff predicted)) :clock)
            [(-> s (dissoc :barrier)
                 (assoc :last-cutoff cutoff :tick (-> value (assoc :cutoff-us cutoff :predicted-us predicted :deadline-us predicted)
                                                      (assoc-in [:tails :cadence] pos)))) nil])
          (or (snapshots port) (= port :artifacts)) [(remember s port pos value) nil]
          (= port :latch) (if (:tick s) (freeze-selection s value) [s nil])
          (= port :contribution) (seal s value)
          (= port :admit) (if (:barrier s) (admit s value) [s nil])
          :else [s [:discard value]])
        (catch #?(:cljd Object :cljs :default :default Exception) e
          [(dissoc s :barrier :tick) [:fault (get (ex-data e) :reason :invalid)]])))))


(defn turn
  "poll! returns [position value] or nil. The caller supplies credits for
   returned appends. Service lifecycle first, then rotate the starting port."
  [s ports poll! host-poll!]
  (host-poll!)
  (let [ports (vec (distinct ports))
        n (max 1 (count ports))
        start (mod (get s :rotation 0) n)
        order (into (subvec ports start) (subvec ports 0 start))
        rounds (fn [xs] (mapcat identity (repeat 4 xs)))
        schedule (concat (rounds (filter lifecycle order)) (rounds (remove lifecycle order)))]
    (reduce (fn [{:keys [state events appends regular writes] :as result} port]
              (let [normal? (not (lifecycle port))]
                (if (or (>= events 64) (>= (count appends) 16)
                        (and normal? (or (>= regular 60) (>= writes 15))))
                  result
                  (if-let [[pos value] (poll! port)]
                    (let [[next-state output] (transition state [port pos value])]
                      (cond-> (assoc result :state next-state :events (inc events))
                        normal? (update :regular inc)
                        output (update :appends conj output)
                        (and normal? output) (update :writes inc)))
                    result))))
            {:state (assoc s :rotation (inc start)) :events 0 :appends [] :regular 0 :writes 0}
            schedule)))
