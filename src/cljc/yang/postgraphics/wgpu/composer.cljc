(ns yang.postgraphics.wgpu.composer
  "A surface-local cadence reducer and a queue-independent symbolic linker."
  (:require [dao.host.bytes :as bytes]
            [dao.host.hash :as hash]
            [dao.jing :as jing]
            [dao.nao.wgpu.schema :as schema]
            [dao.nao.wgpu.word :as word]))


(defn- require-plan
  [ok reason]
  (when-not ok (throw (ex-info (name reason) {:reason reason}))))


(defn- digest
  [octets]
  (bytes/to-vector (hash/blake3-bytes (bytes/from-vector octets))))


(defn- paths
  "Only ID operands participate. Never substitute enums, leases or offsets."
  [[op _ a b :as record]]
  (case op
    :view [[2]]
    :pipeline-layout (mapv #(vector 2 %) (range (count a)))
    :bind-group (into [[2]] (map #(vector 3 % 2)) (range (count b)))
    :compute-pipeline [[2] [4]]
    :render-pipeline (cond-> (into [[2] [4]] (map #(vector 7 %)) (range (count (get record 7))))
                       (get record 8) (conj [8 0]))
    :render-pass (cond-> (vec (for [[i color] (map-indexed vector a)
                                    j [0 4] :when (= :view (first (get color j)))]
                                [2 i j 1]))
                   b (conj [3 0]))
    (:write-buffer :write-texture :set-pipeline :set-index-buffer :import) [[1]]
    (:set-bind-group :set-vertex-buffer) [[2]]
    :copy-buffer [[1] [3]]
    (:copy-texture :texture-to-buffer) [[1] [7]]
    :buffer-to-texture [[1] [5]]
    []))


(defn- resolve-record
  [ids record]
  (reduce (fn [r path]
            (let [id (ids (get-in r path))]
              (require-plan id :unresolved-symbol)
              (assoc-in r path id)))
          record (paths record)))


(defn- define-object
  [{:keys [epoch last-id ids objects cache] :as state} [op sym :as descriptor]]
  (require-plan (or (keyword? sym) (symbol? sym)) :invalid-symbol)
  (let [mutable? (#{:texture :buffer :import} op)
        resolved (if (= op :import) descriptor (resolve-record ids descriptor))
        shape (assoc resolved 1 nil)
        hit (when-not mutable? (cache shape))]
    (require-plan (or (not (contains? ids sym)) (and hit (= hit (ids sym)))) :duplicate-symbol)
    (if hit
      (assoc-in state [:ids sym] hit)
      (let [id (word/add last-id word/one)
            record (assoc resolved 1 id)
            deps (if (= op :import) [] (mapv #(get-in record %) (paths record)))
            key (digest (schema/descriptor-bytes record #(get-in objects [% :digest])))
            identity-key (if mutable? (digest (schema/allocation-bytes op epoch id)) key)]
        (cond-> (-> state (assoc :last-id id)
                    (assoc-in [:ids sym] id)
                    (assoc-in [:objects id] {:symbol sym :descriptor key :digest identity-key
                                             :record record :deps deps})
                    (update :fresh conj record))
          (not mutable?) (assoc-in [:cache shape] id))))))


(defn- align8
  [n]
  (+ n (mod (- n) 8)))


(defn- blob-offsets
  "Rebase fragment-local writes after deduplicating inline text spans."
  [definitions commands blobs]
  (let [strings (filter string? (tree-seq vector? seq definitions))
        start (reduce + 0 (map #(align8 (count (schema/utf8 %))) strings))]
    (:commands
      (reduce (fn [{:keys [offset index] :as out} cmd]
                (if (#{:write-buffer :write-texture} (first cmd))
                  (let [n (count (get blobs index))]
                    (require-plan (= n (second (peek cmd))) :blob-size)
                    (-> out (update :commands conj (conj (pop cmd) [offset n]))
                        (update :index inc) (update :offset + (align8 n))))
                  (update out :commands conj cmd)))
              {:offset start :commands [] :index 0} commands))))


(defn- closure
  [objects roots]
  (loop [pending (seq roots) seen #{}]
    (if (seq pending)
      (let [id (first pending)]
        (require-plan (objects id) :missing-dependency)
        (if (seen id)
          (recur (next pending) seen)
          (recur (concat (get-in objects [id :deps]) (next pending)) (conj seen id))))
      seen)))


(defn- storage-writes
  [record group]
  (let [[_ _ layout entries] (record group)]
    (keep (fn [[[_ kind id] [_ _ _ access]]]
            (case kind
              :storage id
              :storage-texture (when (#{:write-only :read-write} access) (get (record id) 2))
              nil))
          (map vector entries (get (record layout) 2)))))


(defn- access-step
  [objects passes {:keys [pass] :as state} i [op a b c :as cmd]]
  (let [record #(get-in objects [% :record])
        pass (case op
               :begin-render-pass (let [p (passes a)]
                                    {:targets (mapv #(get-in p %) (paths p))})
               :begin-compute-pass {}
               :set-pipeline (assoc pass :pipeline a)
               :set-bind-group (assoc-in pass [:groups a] b)
               :set-vertex-buffer (assoc-in pass [:vertices a] b)
               :set-index-buffer (assoc pass :index a)
               pass)
        draw? (#{:draw :draw-indexed} op)
        run? (or draw? (= :dispatch op))
        pipeline (when run? (record (:pipeline pass)))
        bound (fn [k layouts] (mapv #(get-in pass [k %]) (range (count layouts))))
        groups (when run? (bound :groups (get (record (get pipeline 2)) 2)))
        targets (when (or draw? (#{:begin-render-pass :end-pass} op)) (:targets pass))
        roots (cond-> (into (mapv #(get-in cmd %) (paths cmd)) targets)
                run? (into (conj groups (:pipeline pass)))
                draw? (into (bound :vertices (get pipeline 7)))
                (= :draw-indexed op) (conj (:index pass)))
        dst (case op (:write-buffer :write-texture) a :copy-buffer c
                  (:copy-texture :texture-to-buffer) (get cmd 7)
                  :buffer-to-texture (get cmd 5) nil)
        writes (into (into (if dst #{dst} #{}) (map #(get (record %) 2)) targets)
                     (mapcat #(storage-writes record %)) groups)
        used (closure objects roots)
        target-parents (mapv #(get (record %) 2) targets)]
    (when (seq targets)
      (require-plan (= (count targets) (count (set target-parents))) :aliased-target)
      (when draw?
        (let [sampled (closure objects groups)]
          (require-plan (not-any? sampled target-parents) :simultaneous-use))))
    (require-plan (<= (+ (:expanded state) (count used)) 262144) :reference-budget)
    (-> state
        (assoc :pass (when-not (= :end-pass op) pass))
        (update :expanded + (count used))
        (update :uses (fn [uses]
                        (reduce (fn [m id]
                                  (let [[start _ write?] (m id)]
                                    (assoc m id [(or start i) i (or write? (contains? writes id))])))
                                uses used))))))


(defn- requirements
  [objects passes commands]
  (let [step (partial access-step objects (into {} (map (juxt second identity)) passes))
        uses (:uses (reduce-kv step {:expanded 0 :uses {}} commands))
        ordered (sort-by (fn [[[lo hi] [start]]] [start hi lo]) uses)]
    {:bindings (into {} (map (fn [id] [(get-in objects [id :symbol]) id])) (keys uses))
     :requirements
     (mapv (fn [[id [start end write?]]]
             (let [{:keys [symbol descriptor record revision]} (objects id)]
               [symbol descriptor revision (when write? (word/add (or revision word/zero) word/one))
                start end (when (= :import (first record)) (nth record 3))]))
           ordered)}))


(defn link
  "Link a single closed plan against a current epoch snapshot. :last-id and
   :last-request come from custody. Retain :resources only after admission,
   refresh revisions from committed evidence and remove evictions before reuse.
   :aliases map additional local labels to the same canonical declaration."
  [{:keys [epoch last-id last-request surfaces resources revisions]}
   {:keys [surface generation definitions passes commands blobs aliases selection provenance] :as plan}]
  (let [slot (if surface (get-in surfaces [surface :slot]) 0)
        allocate? (and (nil? commands) (= 1 (count definitions)) (nil? surface))
        import? (= :import (ffirst commands))
        _ (require-plan (and (= epoch (:epoch plan))
                             (or (nil? resources) (= epoch (:epoch resources)))
                             (or (nil? surface) (and slot (= generation (get-in surfaces [surface :generation])))))
                        :stale)
        _ (require-plan (or import? (not-any? #(contains? #{:attach-surface :configure :detach :release :readback :destroy :drain} (first %)) commands)) :control)
        _ (require-plan (if import? (and (= 1 (count commands)) (empty? definitions) (nil? surface))
                            (not-any? #(#{:submit :present :import} (first %)) commands)) :invalid-tail)
        objects (reduce-kv (fn [m id obj] (assoc m id (assoc obj :revision (get revisions id))))
                           {} (:objects resources {}))
        base-ids (:ids resources {})
        linked (reduce define-object {:epoch epoch :last-id last-id :ids base-ids :objects objects :cache (:cache resources {}) :fresh []}
                       (if import? commands definitions))
        declared (:ids linked)
        ids (reduce-kv (fn [m alias sym]
                         (require-plan (and (declared sym) (not (m alias))) :invalid-alias)
                         (assoc m alias (declared sym))) declared aliases)
        resolve-one (partial resolve-record ids)
        passes (mapv resolve-one passes)
        cmds (cond allocate? [] import? (:fresh linked) :else
                   (cond-> (conj (mapv resolve-one commands) [:submit]) surface (conj [:present])))
        cmds (blob-offsets (:fresh linked) cmds blobs)
        request (word/add last-request word/one)
        batch {schema/version-key 1 :epoch epoch :queue 0 :request request :surface slot
               :generation (if surface generation 0) :definitions (if import? [] (:fresh linked))
               :passes passes :commands cmds :blobs (or blobs [])}
        proof (requirements (:objects linked) passes cmds)
        context (cond-> proof selection (assoc :attempt (:attempt-id selection)))
        address (keyword "segment" (str "blake3-" (jing/blake3-bytes (schema/encode batch))))]
    (require-plan (or allocate? (every? (set (vals (:bindings proof))) (map second (:fresh linked)))) :unused-definition)
    (when selection
      (require-plan (= [epoch surface generation] ((juxt :epoch :surface :generation) selection)) :stale))
    {:event [:plan batch context] :address address
     :resources (select-keys linked [:epoch :ids :objects :cache])
     :last-id (:last-id linked)
     :correlation [epoch request slot (:generation batch)]
     :derivation [address (merge provenance {:output address :selection selection})]}))


(defn deadline
  "Floor once from the anchor, including the carry every third frame."
  [anchor n]
  (word/add anchor (word/add (word/mul (word/from-number (quot n 3)) [25000 0])
                             (word/from-number (quot (* 25000 (mod n 3)) 3)))))


(defn open
  [epoch]
  {:epoch epoch :attempt word/zero :pending {} :positions {} :rings {} :grants {}})


(def snapshots #{:world :tracking :observation :surface :telemetry :cadence})
(def lifecycle #{:grant :release :loss :outcome :facts})


(defn- remember
  [s port position value]
  (let [gap? (= :gap (:kind value))
        sample (if gap? (:replacement value) value)
        n (if (= port :artifacts) 2 4)
        prior (if gap? [] (get-in s [:rings port] []))
        ring (vec (take-last n (conj prior [position sample])))]
    (require-plan (and sample (not= false (:complete? sample))
                       (<= (reduce + (map #(get (second %) :bytes 0) ring)) 67108864))
                  :snapshot)
    (cond-> (assoc-in s [:rings port] ring)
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
        declared (filterv #(= producer (first %)) slots)]
    (cond
      (or (nil? current) (not= key current)) [s [:discard contribution]]
      (= prior fragments) (if prior [s nil] [(dissoc s :barrier) [:fault :missing-seal]])
      (or prior (not (some #{producer} expected))
          (> (count fragments) 4096) (not (vector? fragments))
          (not= declared (mapv #(vector producer (:segment %)) fragments)))
      [(dissoc s :barrier) [:fault :conflicting-seal]]
      :else [(assoc-in s [:barrier :seals producer] fragments) nil])))


(defn- append-fragment
  "Pass IDs are local to each sealed fragment. Reject attempts to continue
   a pass across a slot boundary, even when the global packet would balance."
  [out {:keys [passes commands blobs definitions]}]
  (let [ids (zipmap (map second passes) (map #(+ 1 % (count (:passes out))) (range (count passes))))
        begin? #(contains? #{:begin-render-pass :begin-compute-pass} (first %))
        rename (fn [r] (require-plan (ids (second r)) :foreign-pass) (assoc r 1 (ids (second r))))]
    (require-plan (= (count ids) (count passes)) :duplicate-pass)
    (require-plan (not (reduce (fn [inside cmd]
                                 (cond
                                   (begin? cmd) (do (require-plan (not inside) :nested-pass) true)
                                   (= :end-pass (first cmd)) (do (require-plan inside :foreign-pass) false)
                                   :else inside))
                               false commands)) :incomplete-pass)
    (require-plan (= (count blobs) (count (filter #(#{:write-buffer :write-texture} (first %)) commands))) :blob-count)
    (-> out (update :definitions into definitions) (update :blobs into blobs)
        (update :passes into (map rename passes))
        (update :commands into (map #(if (begin? %) (rename %) %) commands)))))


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
    (let [payload (reduce append-fragment {:passes [] :commands [] :definitions [] :blobs []} ordered)]
      (merge (select-keys selection [:epoch :surface :generation]) payload
             {:selection selection
              :provenance {:source (:world-addr selection) :profile (:profile selection)
                           :capabilities (:capabilities selection) :input-position (:positions selection)
                           :interpreter :hash/yang-postgraphics-wgpu-lowering
                           :closure (:artifacts selection) :parameters {:slots slots}}}))))


(defn- admit
  [s {:keys [now-us device]}]
  (let [{:keys [token selection expected seals] :as barrier} (:barrier s)
        id (:attempt-id selection)
        cleared (dissoc s :barrier)]
    (if (and id (= (:epoch device) (:epoch s) (:epoch selection))
             (word/<=? (:latched-us barrier) now-us)
             (word/<=? now-us (word/sub (:predicted-us selection) [1000 0]))
             (credit? s token now-us) (every? #(contains? seals %) expected))
      (let [plan (link device (assemble barrier))]
        [(-> cleared (update :grants dissoc token)
             (assoc-in [:pending id] {:selection selection :correlation (:correlation plan)}))
         [:closed-plan plan]])
      [cleared [:skipped :admission]])))


(defn transition
  "One tagged event. Positions increase independently on each port. Tick
   carries captured tails, latch carries the final tracking high-water mark."
  [s [port pos value]]
  (if (<= pos (get-in s [:positions port] -1))
    [s nil]
    (let [s (assoc-in s [:positions port] pos)]
      (try
        (cond
          (= port :loss) (if (and (word/u32? (:epoch value)) (> (:epoch value) (:epoch s)))
                           [(open (:epoch value)) [:cancel (:pending s)]]
                           [(assoc s :fault :loss) [:cancel (:pending s)]])
          (and (= :gap (:kind value)) (not (snapshots port)))
          [(assoc s :fault :gap) [:fault :gap]]
          (= port :outcome) (let [id (:attempt-id value)]
                              (if (and (get-in s [:pending id])
                                       (= (:correlation value) (get-in s [:pending id :correlation])))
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
