(ns dao.postgraphics.derive
  "Layer 1 derivations and attachable interpretations
   (docs/design/dao.postgraphics.v11.md §4, :240-264).

   An interpretation attaches to a World through control data that is plain
   and portable: it names the input stream, its identity, an anchor, the
   interpreter revision, the profile, the capabilities, the parameters and the
   resolved closure, each by address. Data referencing code confers no
   execution authority (v11:71): the function behind an interpreter address
   is supplied locally, beside the control data and never inside it.

   * `interpret` reads one snapshot and publishes a new root with its derivation
     (v11:258). Node IDs are retained, or an explicit mapping covers every
     split, merged and omitted occurrence. The shared World is never
     mutated or republished (v11:264): the derived root is a distinct root.
   * `approximate` is stage 3's downgrade path (v11:87): an optional feature
     a sink lacks downgrades only through an authorized derivation, which
     yields a distinct derived root and a diagnostic.
   * `open` and `step` are one attachment as a value (v11:258-262): pins are
     verified at the frame boundary it opens at, each snapshot is read on an
     independent cursor, a gap adopts the next complete snapshot, and detach
     fences the last admitted frame, settles or faults pending outputs and
     releases only the attachments it owns."
  (:require [clojure.set :as set]
            [dao.postgraphics.profile :as profile]
            [dao.postgraphics.world :as world]))


(defn- diagnostics-of
  "A refusal carrying one diagnostic."
  [stage source path requirement reason evidence]
  (let [diagnostic (profile/diagnostic stage source path requirement reason evidence)]
    {:status :refused :stage stage :diagnostic diagnostic :diagnostics [diagnostic]}))


;; =============================================================================
;; The derivation record (v11:252-256, :264)
;; =============================================================================


(def derivation-keys
  "Every key a derivation record carries; the schema is closed."
  [:source :interpreter :profile :capabilities :output :input-position
   :parameters :closure :inputs :kind :mapping :omitted])


(def required-derivation-keys
  "The keys every derivation record carries."
  [:source :interpreter :profile :capabilities :output :input-position :closure])


(def derivation-kinds
  "A derivation reinterprets a root; an approximation drops what a sink
   cannot honor, and needs authorization."
  #{:derivation :approximation})


(defn position-identity
  "The stream identity a position `[identity offset]` names."
  [position]
  (when (vector? position) (first position)))


(defn position-offset
  "The offset a position `[identity offset]` names, or nil."
  [position]
  (when (and (vector? position) (= 2 (count position))
             (integer? (second position)) (<= 0 (second position)))
    (second position)))


(defn validate-derivation
  "Diagnostics (stage :structural, source the derived root's output) of a
   derivation record's shape. An empty vector admits it."
  [record]
  (if-not (map? record)
    [(:diagnostic (diagnostics-of :structural ::derivation [] :derivation
                                  :map-required {:value record}))]
    (let [source (if (qualified-keyword? (:output record)) (:output record) ::derivation)
          found (volatile! [])
          rule (fn [path requirement reason ok? value]
                 (when-not ok?
                   (vswap! found conj (profile/diagnostic :structural source (vec path)
                                                          requirement reason {:value value}))))
          address? qualified-keyword?]
      (doseq [key (keys record)]
        (rule [key] key :unknown-field (some #(= key %) derivation-keys) key))
      (doseq [key required-derivation-keys]
        (rule [key] key :field-required (contains? record key) key))
      (doseq [key [:source :interpreter :profile :capabilities :closure :output]]
        (rule [key] key :address-required (address? (get record key)) (get record key)))
      (rule [:output] :output :output-is-source
            (not= (:source record) (:output record)) (:output record))
      (rule [:input-position] :input-position :position-required
            (and (vector? (:input-position record)) (= 2 (count (:input-position record)))
                 (position-offset (:input-position record)))
            (:input-position record))
      (rule [:parameters] :parameters :map-required (map? (:parameters record))
            (:parameters record))
      (rule [:inputs] :inputs :map-required
            (or (not (contains? record :inputs)) (map? (:inputs record)))
            (:inputs record))
      (rule [:kind] :kind :kind-invalid
            (contains? derivation-kinds (get record :kind :derivation)) (:kind record))
      (vec @found))))


(defn derivation?
  "True for a derivation record whose shape admits."
  [record]
  (and (map? record) (empty? (validate-derivation record))))


;; =============================================================================
;; Deriving a root (v11:258)
;; =============================================================================


(defn- entry-valid?
  [source-ids derived-ids entry]
  (or (and (contains? source-ids (:omitted entry)) (keyword? (:reason entry))
           (not (contains? entry :derived)))
      (and (contains? derived-ids (:derived entry))
           (vector? (:source entry)) (seq (:source entry))
           (every? source-ids (:source entry))
           (not (contains? entry :omitted)))))


(defn- mapping-failures
  "Why mapping does not account for every source and derived node of a
   snapshot."
  [snapshot mapping]
  (let [source (get snapshot world/world-key ::derivation)
        source-ids (set (keys (:nodes snapshot)))
        derived-ids (set (keys (:nodes (mapping 1))))
        entries (vec (mapping 0))
        bad (fn [reason evidence]
              (profile/diagnostic :semantic source [:op/meta :mapping] :mapping reason
                                  evidence))
        kept (remove :omitted entries)
        derived-in (mapv :derived kept)
        sources-in (mapcat :source kept)
        omitted-in (mapv :omitted (filter :omitted entries))
        interactive (fn [id] (map? (get-in snapshot [:nodes id :op/meta])))
        uses (fn [id]
               (filter (fn [entry] (some #(= id %) (:source entry))) kept))
        owners (fn [id]
                 (count (filter (fn [entry] (true? (:focus-owner? entry))) (uses id))))]
    (concat
      (map (fn [entry] (bad :mapping-entry-invalid {:entry entry}))
           (remove (partial entry-valid? source-ids derived-ids) entries))
      (for [[id entries] (group-by identity derived-in) :when (> (count entries) 1)]
        (bad :derived-node-duplicate {:node id}))
      (for [id (sort-by str derived-ids) :when (not (some #(= id %) derived-in))]
        (bad :derived-node-unmapped {:node id}))
      (for [id (sort-by str source-ids)
            :when (and (not (some #(= id %) sources-in))
                       (not (some #(= id %) omitted-in)))]
        (bad :source-node-unmapped {:node id}))
      (for [id (sort-by str source-ids) :when (> (owners id) 1)]
        (bad :focus-owner-not-unique {:node id}))
      (for [id (sort-by str source-ids)
            :when (and (interactive id) (> (count (uses id)) 1) (zero? (owners id)))]
        (bad :focus-owner-required {:node id})))))


(defn without-feature
  "An interpreter that drops one optional profile feature from every node
   that uses it: the derivation a profile's `[:derive a]` fallback names. The
   node attributes and material keys that exercise feature are removed and
   every node ID is retained."
  [feature]
  (fn [snapshot _context]
    (let [attributes (keep (fn [[key f]] (when (= f feature) key)) world/attribute-features)
          material-keys (keep (fn [[key f]] (when (= f feature) key)) world/material-features)]
      {:root (update snapshot :nodes
                     (fn [nodes]
                       (into {}
                             (map (fn [[id node]]
                                    [id (cond-> (apply dissoc node attributes)
                                          (map? (:material node))
                                          (update :material
                                                  (fn [material]
                                                    (apply dissoc material material-keys))))]))
                             nodes)))})))


(defn- evidence-nodes
  "The nodes a diagnostic's evidence names."
  [diagnostic]
  (remove nil? (concat [(:node (:evidence diagnostic))]
                       (:lost (:evidence diagnostic))
                       (:added (:evidence diagnostic)))))


(defn- stated-of
  "The snapshot as an interpreter reads it: normalized, and scoped when it
   was authored with inline roots. A refusal when it cannot be content."
  [snapshot source]
  (try (world/normalize
         (if (and (map? snapshot) (some map? (:roots snapshot [])))
           (world/scoped snapshot)
           snapshot))
       (catch #?(:cljd Object :clj Throwable :cljs :default) e
         (diagnostics-of :structural source [] :world (world/refusal-reason e) {}))))


(defn- run-interpreter
  "The interpreter's answer; a fault is a refusal."
  [interpreter stated pins]
  (try (interpreter stated (select-keys pins [:profile :parameters :capabilities
                                              :closure :inputs]))
       (catch #?(:cljd Object :clj Throwable :cljs :default) e
         {:status :refused :reason :interpreter-fault :affected-nodes []
          :evidence {:dao.postgraphics/ex-message (ex-message e)}})))


(defn- derived-address
  "The content address of a derived root before publication: its own address
   and revision reference left out, its children still scoped into the
   snapshot's root. Two readings of one snapshot that derive different
   content never share an address."
  [root source]
  (try (world/address (-> root
                          (dissoc world/revision-key world/derivation-key)
                          (assoc world/world-key source)))
       (catch #?(:cljd Object :clj Throwable :cljs :default) _
         ::unaddressable)))


(defn- rescoped
  "Root with its children, scoped references into the snapshot's root,
   following the output address."
  [root source output]
  (update root :nodes
          (fn [nodes]
            (into {}
                  (map (fn [[id node]]
                         [id (cond-> node
                               (:children node)
                               (update :children
                                       (fn [children]
                                         (mapv (fn [[address node-id]]
                                                 (if (= address source)
                                                   [output node-id]
                                                   [address node-id]))
                                               children))))]))
                  nodes))))


(defn- retained?
  "Whether root keeps every node ID of the snapshot."
  [stated root]
  (= (set (keys (:nodes stated))) (set (keys (:nodes root)))))


(defn- root-failures
  "Why the interpreter's result does not account for the snapshot."
  [stated result output]
  (let [root (:root result)
        mapping (:mapping result)]
    (cond
      (not (map? root))
      [(profile/diagnostic :semantic output [:root] :root :root-required
                           {:value root})]

      mapping
      (mapping-failures stated [mapping root])

      (retained? stated root)
      []

      :else
      [(profile/diagnostic :semantic output [:nodes] :node-id :node-ids-not-retained
                           {:lost (sort-by str (set/difference (set (keys (:nodes stated)))
                                                               (set (keys (:nodes root)))))
                            :added (sort-by str (set/difference (set (keys (:nodes root)))
                                                                (set (keys (:nodes stated)))))})])))


(defn- installed-record
  "The derivation record with the mapping an unstated one implies."
  [record result stated]
  (let [mapping (:mapping result)]
    (cond-> (assoc record
                   :mapping (vec (remove :omitted mapping))
                   :omitted (vec (filter :omitted mapping)))
      (nil? mapping)
      (assoc :mapping (mapv (fn [id] {:derived id :source [id]})
                            (sort-by str (keys (:nodes stated))))))))


(defn- publish
  "The derived root published under output with its record, or the refusal."
  [stated source output record result]
  (let [affected (vec (:affected-nodes result))
        stated-address (get-in result [:root world/world-key])
        failures (root-failures stated result output)
        affected' (vec (distinct (concat affected (mapcat evidence-nodes failures))))]
    (cond
      (seq failures)
      (let [first-failure (first failures)]
        (-> (diagnostics-of :semantic output [:op/meta :mapping] :mapping
                            (:reason first-failure) (:evidence first-failure))
            (assoc :diagnostics (vec failures) :affected-nodes affected')))

      (and stated-address (not= stated-address source) (not= stated-address output))
      (assoc (diagnostics-of :semantic output [:output] :output :output-mismatch
                             {:stated stated-address :output output})
             :affected-nodes affected')

      (= ::unaddressable output)
      (assoc (diagnostics-of :semantic output [:output] :output :root-invalid {})
             :affected-nodes affected')

      :else
      (let [record' (installed-record record result stated)]
        {:status :derived
         :root (-> (:root result)
                   (dissoc world/revision-key)
                   (rescoped source output)
                   (assoc world/world-key output world/derivation-key record'))
         :derivation record'}))))


(defn interpret
  "Read one snapshot and publish a new root with its derivation (v11:258).

   interpreter is the local function behind an interpreter address: called
   with the snapshot (normalized, and scoped when authored) and an explicit
   context `{:profile :parameters :capabilities :closure :inputs}`, it
   answers `{:root r}`, `{:root r :mapping [...]}`, or `{:status :refused
   :reason k :affected-nodes [...]}`.

   pins are the derivation record's inputs: `{:interpreter a :profile a
   :capabilities a :output a :input-position [identity offset] :closure a
   :parameters {...} :inputs {...} :kind :derivation | :approximation}`, with
   `:authorized #{address}` naming the derivations policy approved. Without
   `:output` the root is named by the content address of what was derived (a
   sink then substitutes an export, observation or receipt address for it,
   v11:264).

   A root that declares no mapping retains every node ID of the snapshot.
   One that splits, merges or omits occurrences declares a mapping of
   `{:derived id :source [id ...] :focus-owner? true}` and `{:omitted id
   :reason k}` entries: every derived and every source node is accounted
   for, and a split interactive node keeps exactly one logical focus owner.

   The root is published under `:output`, its children scoped into the
   snapshot's root follow it, and a root that states an address of its own,
   neither the snapshot's nor the output's, is `:output-mismatch`. The
   derived root is distinct (never the snapshot's address) and never carries
   the snapshot's ephemeral revision reference, which names another
   producer's generation; the snapshot itself is left as it was.

   Answers `{:status :derived :root r :derivation d}` with the record
   installed under `world/derivation-key`, or a refusal whose
   `:affected-nodes` name what could not be derived."
  [snapshot interpreter pins]
  (let [source (get snapshot world/world-key ::world)
        pinned (:output pins)
        record (-> (merge {:kind :derivation :parameters {} :inputs {}}
                          (select-keys pins derivation-keys))
                   (assoc :source source :output (or pinned ::derived)))
        output (or pinned ::derived)
        shape (validate-derivation record)
        stated (when-not (or (seq shape) (not (fn? interpreter)))
                 (stated-of snapshot source))]
    (cond
      (seq shape)
      {:status :refused :stage :structural :diagnostic (first shape)
       :diagnostics (vec shape) :affected-nodes []}

      (not (fn? interpreter))
      (diagnostics-of :structural output [:interpreter] :interpreter
                      :interpreter-unbound {:interpreter (:interpreter pins)})

      (profile/diagnostic? (get stated :diagnostic))
      stated

      (and (= :approximation (:kind record))
           (not (contains? (set (:authorized pins)) (:interpreter pins))))
      (diagnostics-of :sink-coverage pinned [:interpreter] :interpreter
                      :derivation-unauthorized
                      {:interpreter (:interpreter pins) :kind :approximation})

      :else
      (let [result (run-interpreter interpreter stated pins)
            output (or pinned
                       (derived-address (:root result) source))
            record (assoc record :output output)]
        (if (= :refused (:status result))
          (-> (diagnostics-of :semantic output [:derivation] :derivation
                              (:reason result :interpreter-fault)
                              (dissoc result :status :reason :affected-nodes))
              (assoc :affected-nodes (vec (:affected-nodes result))))
          (publish stated source output record result))))))


(defn- downgrade-step
  "One downgrade applied to world: `[:derived root record]`, or `[:refused
   refusal]` when the derivation is not authorized, has no local binding or
   cannot be made."
  [world feature derive bindings context]
  (let [sink (get-in context [:sink :sink])
        refuse (fn [reason evidence]
                 (diagnostics-of :sink-coverage sink [:derivations derive] :derivations
                                 reason evidence))]
    (cond
      (not (contains? (set (get-in context [:sink :derivations])) derive))
      [:refused (refuse :derivation-unauthorized {:derivation derive :feature feature})]

      (nil? (get bindings derive))
      [:refused (refuse :interpreter-unbound {:derivation derive :feature feature})]

      :else
      (let [derived (interpret world (get bindings derive)
                               {:kind :approximation
                                :interpreter derive
                                :profile (get world world/profile-key)
                                :capabilities (get context :capabilities)
                                :input-position [(get world world/world-key) (get world :frame 0)]
                                :parameters {:feature feature :downgrade derive}
                                :closure derive
                                :authorized (set (get-in context [:sink :derivations]))})]
        (if (= :derived (:status derived))
          [:derived (:root derived) (:derivation derived)]
          [:refused (assoc derived :effect (:effect derived :preserve-last-presented-geometry))])))))


(defn- recheck
  "Coverage of the derived root, checked again."
  [world context admitted derivations]
  (let [again (world/admission world context)]
    (if (= :admitted (:status again))
      (assoc again
             :derivation (peek derivations)
             :derivations derivations
             :approximated? true
             :diagnostic (:diagnostic admitted))
      again)))


(defn approximate
  "Stage 3's downgrade path: the admitted (as `world/admission` answers it)
   of a World a sink only approximates, derived feature by feature and
   checked again.

   bindings hold the function behind each derivation address the profile's
   fallback names; context is the admission context, whose `:sink` carries
   the `:derivations` the policy approved and whose `:capabilities` names
   the capability evidence by address. Every downgrade needs a binding, an
   authorization and pinned capabilities: an address without a binding is
   `:interpreter-unbound`, one without authorization is
   `:derivation-unauthorized`, one without pinned capabilities
   `:capabilities-unpinned`.

   Answers the admitted derived root, `{:status :admitted :world r
   :derivation d :derivations [d ...] :diagnostic d'}`, with the diagnostic
   of the approximation beside it; a refusal names what still cannot be
   covered. A result that is not an approximation is answered unchanged."
  [admitted bindings context]
  (if-not (= :approximate (:status admitted))
    admitted
    (if-not (qualified-keyword? (get context :capabilities))
      (diagnostics-of :sink-coverage (get-in context [:sink :sink]) [:capabilities]
                      :capabilities :capabilities-unpinned
                      {:capabilities (get context :capabilities)})
      (loop [world (:world admitted)
             downgrade (vec (:downgrade admitted))
             derivations []]
        (if-let [{:keys [feature derive]} (first downgrade)]
          (let [[status value record] (downgrade-step world feature derive bindings context)]
            (if (= :refused status)
              value
              (recur value (subvec downgrade 1) (conj derivations record))))
          (recheck world context admitted derivations))))))


;; =============================================================================
;; Attach control data (v11:247-258)
;; =============================================================================


(def control-keys
  "Every key an attach control record carries; the schema is closed."
  [:action :instance :input :identity :anchor :output :interpreter :profile
   :capabilities :parameters :closure :kind])


(def required-control-keys
  "The keys every attach control record carries."
  [:action :instance :input :identity :anchor :output :interpreter :profile
   :capabilities :parameters])


(def anchors
  "The anchors an attachment may start from: the oldest retained value, or
   the newest (a live attachment only; v11:260)."
  #{:dao.stream/oldest :dao.stream/newest})


(def actions
  "The control actions Layer 1 understands."
  #{:attach})


(defn validate-control
  "Diagnostics (stage :structural, source the instance) of an attach
   control record `{:control {...}}`. An empty vector admits it."
  [control]
  (if-not (map? control)
    [(:diagnostic (diagnostics-of :structural ::control [] :control :map-required
                                  {:value control}))]
    (let [record (:control control)
          source (if (keyword? (:instance record)) (:instance record) ::control)
          found (volatile! [])
          rule (fn [path requirement reason ok? value]
                 (when-not ok?
                   (vswap! found conj (profile/diagnostic :structural source (vec path)
                                                          requirement reason {:value value}))))
          address? qualified-keyword?]
      (doseq [key (keys control)]
        (rule [key] key :unknown-field (= :control key) key))
      (rule [:control] :control :map-required (map? record) record)
      (when (map? record)
        (doseq [key (keys record)]
          (rule [:control key] key :unknown-field
                (some #(= key %) control-keys) key))
        (doseq [key required-control-keys]
          (rule [:control key] key :field-required (contains? record key) key))
        (rule [:control :action] :action :action-invalid
              (contains? actions (:action record)) (:action record))
        (rule [:control :instance] :instance :instance-required
              (keyword? (:instance record)) (:instance record))
        (rule [:control :input] :input :address-required
              (address? (:input record)) (:input record))
        (rule [:control :identity] :identity :identity-required
              (or (keyword? (:identity record)) (string? (:identity record)))
              (:identity record))
        (rule [:control :anchor] :anchor :anchor-invalid
              (contains? anchors (:anchor record)) (:anchor record))
        (rule [:control :output] :output :address-required
              (address? (:output record)) (:output record))
        (rule [:control :output] :output :input-output-distinct
              (not= (:input record) (:output record)) (:output record))
        (rule [:control :interpreter] :interpreter :address-required
              (address? (:interpreter record)) (:interpreter record))
        (rule [:control :profile] :profile :address-required
              (address? (:profile record)) (:profile record))
        (rule [:control :capabilities] :capabilities :address-required
              (address? (:capabilities record)) (:capabilities record))
        (rule [:control :parameters] :parameters :map-required
              (map? (:parameters record)) (:parameters record))
        (rule [:control :closure] :closure :address-required
              (or (not (contains? record :closure))
                  (address? (:closure record)))
              (:closure record))
        (rule [:control :kind] :kind :kind-invalid
              (or (not (contains? record :kind))
                  (contains? derivation-kinds (:kind record)))
              (:kind record)))
      (vec @found))))


(defn- refuse-open
  [record path requirement reason evidence]
  (let [d (profile/diagnostic :structural (:instance record) path requirement reason
                              evidence)]
    {:status :refused :stage :structural :diagnostic d :diagnostics [d]
     :effect :attachment-not-opened}))


(defn open
  "Open an attachment from its control record (v11:258).

   opts carry what portable data cannot: `:bindings {address fn}` (the
   function behind each interpreter address), `:closures {address value}` (a
   resolved closure), `:profile` (the profile's resolved view, as
   `profile/resolve-profile` answers it), `:capabilities` (the verified
   capability record), `:authorized #{address}` (the derivations policy
   approved) and `:attachments #{id}` (the host attachments this attachment
   owns, released on detach).

   Fail closed: an interpreter without a local binding, a closure that did
   not resolve, an unresolved profile, unpinned capabilities or an
   unauthorized approximation refuse to open. An anchor of
   `:dao.stream/newest` cannot bootstrap a passive attachment (v11:260) and
   is refused.

   Answers the attachment value, or a refusal naming the pin that is
   missing."
  [control opts]
  (let [shape (validate-control control)
        record (:control control)]
    (if (seq shape)
      {:status :refused :stage :structural :diagnostic (first shape) :diagnostics shape
       :effect :attachment-not-opened}
      (cond
        (not (fn? (get-in opts [:bindings (:interpreter record)])))
        (refuse-open record [:interpreter] :interpreter :interpreter-unbound
                     {:interpreter (:interpreter record)})

        (nil? (get-in opts [:closures (:closure record)]))
        (refuse-open record [:closure] :closure :closure-unresolved
                     {:closure (:closure record)})

        (not= :resolved (get-in opts [:profile :status]))
        (refuse-open record [:profile] :profile :profile-unresolved
                     {:profile (:profile record)})

        (nil? (get opts :capabilities))
        (refuse-open record [:capabilities] :capabilities :capabilities-unpinned
                     {:capabilities (:capabilities record)})

        (and (= :approximation (get record :kind :derivation))
             (not (contains? (set (:authorized opts)) (:interpreter record))))
        (refuse-open record [:interpreter] :interpreter :derivation-unauthorized
                     {:interpreter (:interpreter record)})

        (= :dao.stream/newest (:anchor record))
        (refuse-open record [:anchor] :anchor :anchor-cannot-bootstrap
                     {:anchor (:anchor record)})

        :else
        {:status :open
         :generation 0
         :control record
         :binding (get-in opts [:bindings (:interpreter record)])
         :profile (:profile opts)
         :capabilities (get opts :capabilities)
         :closure (get-in opts [:closures (:closure record)])
         :authorized (set (:authorized opts))
         :attachments (set (:attachments opts))
         :cursor nil
         :adopting? false
         :pending []
         :published []
         :history []
         :checkpoint nil}))))


;; =============================================================================
;; Stepping an attachment (v11:258-262)
;; =============================================================================


(def history-limit
  "How many derivations an attachment remembers. History is bounded (§4.2)."
  16)


(def pending-limit
  "How many publications of one attachment may await their disposition.
   Outstanding work is bounded (§4.2): at the limit a read is refused with
   `:backpressure` and the exact pending outputs stay until one settles."
  64)


(defn- pins-of
  "The derivation pins an attachment admits one snapshot under."
  [attachment position]
  {:interpreter (get-in attachment [:control :interpreter])
   :profile (get-in attachment [:control :profile])
   :capabilities (get-in attachment [:control :capabilities])
   :input-position position
   :parameters (get-in attachment [:control :parameters])
   :closure (get-in attachment [:control :closure])
   :kind (get-in attachment [:control :kind] :derivation)
   :authorized (:authorized attachment)})


(defn- read-snapshot
  "One snapshot read on the attachment's cursor."
  [attachment event]
  (let [record (:control attachment)
        position (:position event)
        source (get record :instance)
        refuse (fn [reason evidence]
                 (let [d (profile/diagnostic :derivation source [:input] :identity reason
                                             evidence)]
                   [attachment [[:refused {:diagnostic d :position position}]]]))]
    (cond
      (nil? (:cursor attachment))
      (refuse :cursor-required {:position position})

      (not= (:identity record) (position-identity position))
      (refuse :identity-mismatch {:expected (:identity record)
                                  :stated (position-identity position)})

      (not (map? (:world event)))
      (refuse :snapshot-required {:position position})

      (and (:adopting? attachment) (not (true? (:complete? event))))
      (refuse :snapshot-incomplete {:position position})

      (>= (count (:pending attachment)) pending-limit)
      (refuse :backpressure {:position position :pending (count (:pending attachment))})

      :else
      (let [derived (interpret (:world event) (:binding attachment) (pins-of attachment position))]
        (if (= :derived (:status derived))
          [(-> attachment
               (assoc :adopting? false
                      :last-admitted {:position position
                                      :root (get-in derived [:derivation :output])}
                      :history (conj (vec (take-last history-limit (:history attachment)))
                                     (:derivation derived))
                      :pending (conj (vec (:pending attachment))
                                     {:position position
                                      :root (get-in derived [:derivation :output])
                                      :generation (:generation attachment)}))
               (update :history (fn [history] (vec (take-last history-limit history)))))
           [[:publish {:position position
                       :sink (get-in attachment [:control :output])
                       :root (:root derived)
                       :derivation (:derivation derived)}]]]
          [(assoc attachment :adopting? false)
           [[:refused {:position position
                       :diagnostic (:diagnostic derived)
                       :affected-nodes (:affected-nodes derived)}]]])))))


(defn- verify-checkpoint
  "Whether checkpoint was taken under the attachment's own pins."
  [attachment checkpoint]
  (let [record (:control attachment)
        derivation (:derivation checkpoint)]
    (and (position-offset (:position checkpoint))
         (= (:identity record) (position-identity (:position checkpoint)))
         (derivation? derivation)
         (= (:interpreter record) (:interpreter derivation))
         (= (:closure record) (:closure derivation))
         (= (:profile record) (:profile derivation))
         (= (:capabilities record) (:capabilities derivation)))))


(defn step
  "Advance an attachment by one event (v11:258-262). Answers
   `[attachment' outputs]`, outputs a vector of `[tag value]` pairs. Nothing
   here touches a stream: the driver owns cursors and transport, and acts
   on the outputs.

     {:event :cursor :position p}                   the independent cursor
     {:event :snapshot :position p :world w}        one snapshot read
     {:event :snapshot ... :complete? true}         the complete one adopted
     {:event :appended :position p :disposition k}  an output's disposition
     {:event :gap :position p}                      a gap on the input
     {:event :checkpoint :position p :derivation d} a checkpoint to verify
     {:event :reattach :from :checkpoint | :adopt}  after a detach
     {:event :detach :fence p}                      detach

   A snapshot of another identity is refused and nothing is published; an
   orphan delta is never applied. After a gap only a complete snapshot is
   read. A publication stays pending until its disposition is confirmed;
   one that is rejected or unknown faults. Detach fences the last admitted
   frame, settles or faults what is pending and releases only the
   attachments this attachment owns. A detached attachment reads nothing
   until it is reattached from a verified checkpoint or adopts a new
   complete snapshot."
  [attachment event]
  (case (:event event)
    :cursor
    (if (= :open (:status attachment))
      [(assoc attachment :cursor (:position event)) []]
      [attachment [[:refused {:reason :attachment-closed}]]])

    :snapshot
    (if (= :open (:status attachment))
      (read-snapshot attachment event)
      [attachment [[:refused {:reason :attachment-closed}]]])

    :appended
    (let [position (:position event)
          entry (first (filter (fn [e] (= (:position e) position)) (:pending attachment)))]
      (if (nil? entry)
        [attachment [[:refused {:reason :publication-unknown :position position}]]]
        (case (:disposition event)
          :confirmed
          [(-> attachment
               (update :pending (fn [pending]
                                  (vec (remove (fn [e] (= (:position e) position)) pending))))
               (update :published conj position))
           [[:settled {:position position :root (:root entry)}]]]

          [(update attachment :pending (fn [pending]
                                         (vec (remove (fn [e] (= (:position e) position))
                                                      pending))))
           [[:faulted {:position position :root (:root entry)
                       :reason (:disposition event)}]]])))

    :gap
    (if (= :open (:status attachment))
      [(-> attachment
           (assoc :adopting? true)
           (update :generation inc))
       [[:gap {:position (:position event)}]]]
      [attachment [[:refused {:reason :attachment-closed}]]])

    :checkpoint
    (if (verify-checkpoint attachment event)
      [(assoc attachment :checkpoint {:position (:position event)
                                      :derivation (:derivation event)}) []]
      [attachment [[:refused {:reason :checkpoint-mismatch
                              :position (:position event)}]]])

    :reattach
    (if (= :detached (:status attachment))
      (cond
        (get event :adopt)
        [(-> attachment
             (assoc :status :open :adopting? true :cursor nil
                    :generation (inc (:generation attachment)))
             (dissoc :fence))
         [[:reattached {:from :adopt}]]]

        :else
        (if-let [checkpoint (get event :checkpoint (:checkpoint attachment))]
          (if (verify-checkpoint attachment checkpoint)
            [(-> attachment
                 (assoc :status :open :adopting? false
                        :cursor (:position checkpoint)
                        :generation (inc (:generation attachment)))
                 (dissoc :fence))
             [[:reattached {:from :checkpoint :position (:position checkpoint)}]]]
            [attachment [[:refused {:reason :checkpoint-mismatch}]]])
          [attachment [[:refused {:reason :checkpoint-required}]]]))

      [attachment [[:refused {:reason :attachment-open}]]])

    :detach
    (if (= :detached (:status attachment))
      [attachment [[:refused {:reason :attachment-closed}]]]
      (let [fence (get event :fence (:position (:last-admitted attachment)))
            fence-offset (or (position-offset fence) 0)
            same? (fn [entry]
                    (= (position-identity (:position entry)) (position-identity fence)))
            settled (vec (filter (fn [entry]
                                   (and (same? entry)
                                        (<= (or (position-offset (:position entry)) 0)
                                            fence-offset)))
                                 (:pending attachment)))
            faulted (vec (remove (set settled) (:pending attachment)))]
        [(-> attachment
             (assoc :status :detached :pending [] :fence fence)
             (update :generation inc))
         (vec (concat (map (fn [entry] [:settle entry]) settled)
                      (map (fn [entry] [:fault entry]) faulted)
                      [[:detached {:fence fence
                                   :settled (mapv :position settled)
                                   :faulted (mapv :position faulted)
                                   :release (vec (:attachments attachment))}]]))]))

    [attachment [[:refused {:reason :event-unknown :event (:event event)}]]]))
