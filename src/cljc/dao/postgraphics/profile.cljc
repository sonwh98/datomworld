(ns dao.postgraphics.profile
  "Layer 1 semantic profiles (docs/design/dao.postgraphics.v11.md §2.1.1 and
   docs/design/dao.nao.wgpu.md §7 \"Semantic profile\") and the §2.2 negative
   contract.

   A profile is plain data under `:dao.postgraphics/profile`. This namespace
   is a leaf of Layer 1: it requires only dao.jing, no target compiler, device
   API, shader language or host window type, and it never evaluates anything.

   Three layers of meaning, each a pure function of its arguments:

   * `shape-valid?` is the portable shape contract. It is a clause-for-clause
     port of `dao.nao.wgpu.schema/valid-semantic-profile?` (Layer 3's
     validator of the same shape); `validate` answers one diagnostic per
     failed clause, plus the closed-schema rule (no field outside `fields`)
     and the negative contract.
   * `resolve-profile` adds what a shape cannot state: hash verification of segment
     addresses, the closed acyclic `:requires` DAG, compatible exports and
     one conflict-free merged view.
   * `coverage` intersects that view with sink evidence. A missing required
     feature fails; an optional one downgrades only through an authorized
     derivation.

   `excluded-keys` and `scan-negative` are the §2.2 negative contract: the
   implementation vocabulary that never belongs to Layer 1, found wherever it
   hides, extension payloads included."
  (:require [dao.jing :as jing]))


(def profile-key
  "The key a profile manifest carries its profile under."
  :dao.postgraphics/profile)


(def version
  "The only profile version."
  1)


(def safe-integer-max
  "2^53 - 1: the largest integer magnitude every host holds exactly."
  9007199254740991)


(def fields
  "Every required profile field, in §2.1.1 order. The schema is closed: a
   manifest carrying any other key is refused, not passed through."
  [:version :requires :default-color-space :capabilities :limits :features
   :models :contributors :fallback])


(def contributor-fields
  "The closed key set of one contributor descriptor."
  [:domain :schema :module :exports])


(def feature-levels
  "What a profile may declare for a feature."
  #{:required :optional})


(def fallback-default
  "The only permitted `:default` fallback."
  :refuse)


(def lowering-role
  "The export role that belongs to the Layer 2 lowering bundle, never to a
   semantic profile (v11:104: \"The profile declares semantic exports only\")."
  :lower)


;; =============================================================================
;; The §2.2 negative contract
;; =============================================================================

(def excluded-keys
  "Keys that never belong to Layer 1 (v11:114-123), each mapped to its proper
   owner. They are refused wherever they appear as a map key (node payloads,
   `:op/meta`, profiles, extension payloads alike) and when one is an
   `:op/kind`. This table is an audit list, not a vocabulary: nothing here
   selects behaviour."
  {:wgpu/unsupported :terminal-diagnostics
   :layout-2-post :terminal-diagnostics
   :msdf-glyph :terminal-diagnostics
   :stencil-clip :terminal-diagnostics
   :instanced-2d :terminal-diagnostics
   :write-texture-region :terminal-diagnostics
   :lru-eviction :terminal-diagnostics
   :target/push :custodian-attachment-plan
   :rgba16f :custodian-attachment-plan
   :rgba32f :custodian-attachment-plan
   :sample-count :custodian-attachment-plan
   :target/resolve-to :custodian-revision-ledger
   :target/load :custodian-revision-ledger
   :target/mipmap :custodian-revision-ledger
   :target/persistent? :custodian-revision-ledger
   :target/expected-revision :custodian-revision-ledger
   :ssao-r1 :lowerer-algorithm
   :taa-resolve-r1 :lowerer-algorithm
   :tonemap-reinhard-r1 :lowerer-algorithm
   :camera3d/jitter :lowerer-algorithm
   :camera3d/set-v5 :lowerer-algorithm
   :state/depth-test :lowerer-pipeline-state
   :depth-write :lowerer-pipeline-state
   :lighting-enable :lowerer-pipeline-state
   :atlas/kind :text-realization
   :atlas/px-range :text-realization
   :atlas/pad-px :text-realization
   :atlas/width :text-realization
   :atlas/height :text-realization
   :atlas/ascent :text-realization
   :atlas/em-size :text-realization
   :atlas/line-height :text-realization
   :atlas/fallback :text-realization
   :atlas/glyphs :text-realization
   :atlas/texture :text-realization
   :atlas/id :text-realization
   :atlas/generation :text-realization
   :atlas/expected-revision :text-realization
   :glyph/atlas :text-realization
   :glyph/mode :text-realization
   :glyph/px-range :text-realization
   :glyph/quads :text-realization
   :transform-mode :geometry-and-batching-planner
   :resource/id :geometry-and-batching-planner
   :xr/multiview-begin :xr-lowerer
   :platform-view :surface-adapter})


(def excluded-values
  "Keyword values that are only ever an implementation strategy, each mapped
   to its proper owner: a geometry strategy (`:transform-mode`'s
   `:local` or `:screen-aa`), or a surface-adapter split (`:mode :platform-view`)."
  {:screen-aa :geometry-and-batching-planner
   :local :geometry-and-batching-planner
   :platform-view :surface-adapter})


(def excluded-tags
  "Heads of tagged vector forms that name an implementation resource, such as
   the atlas handle `[:atlas id gen]`, each mapped to its proper owner."
  {:atlas :text-realization})


(def ^:private position-keys
  "Reader source-position metadata: the only metadata that is not content."
  #{:line :column :end-line :end-column})


(defn- exclusions-at
  "The exclusions found exactly at x (not below it), at node-path path."
  [path x]
  (cond
    (contains? excluded-values x)
    [{:path path :key x :owner (get excluded-values x)}]

    (and (vector? x) (contains? excluded-tags (first x)))
    [{:path path :key (first x) :owner (get excluded-tags (first x))}]

    (map? x)
    (vec (concat
           (when-let [owner (get excluded-keys (get x :op/kind))]
             [{:path (conj path :op/kind) :key (get x :op/kind) :owner owner}])
           (keep (fn [k]
                   (when-let [owner (get excluded-keys k)]
                     {:path (conj path k) :key k :owner owner}))
                 (keys x))))

    :else []))


(defn- children-of
  "The direct children of collection x with their node paths, in document
   order: for a map its keys then each value under its key."
  [path x]
  (cond
    (map? x) (vec (concat (map (fn [k] [(conj path k) k]) (keys x))
                          (map (fn [[k v]] [(conj path k) v]) x)))
    (vector? x) (map-indexed (fn [i v] [(conj path i) v]) x)
    (set? x) (mapv (fn [v] [(conj path v) v]) x)
    (or (list? x) (seq? x)) (vec (map-indexed (fn [i v] [(conj path i) v]) x))
    :else []))


(defn scan-negative
  "Every §2.2 exclusion in value, depth first in document order, as
   `{:path [...] :key k :owner o}`. Walks maps (keys and values), vectors,
   lists and sets to any depth, so a leak nested in an extension payload is
   found like one at the top level. Collection metadata other than reader
   source-position keys is content too: a command tunneled through metadata
   is reported under `:meta`, never carried."
  [value]
  (loop [pending [[[] value]]
         found []]
    (if-let [[path x] (first pending)]
      (let [kept (when (map? (meta x))
                   (let [m (apply dissoc (meta x) position-keys)]
                     (when (seq m) m)))
            children (cond-> (children-of path x)
                       kept (conj [(conj path :meta) kept]))]
        (recur (into (vec (reverse children)) (rest pending))
               (into found (exclusions-at path x))))
      (vec found))))


;; =============================================================================
;; Diagnostics
;; =============================================================================

(defn diagnostic
  "One admission diagnostic with the six §2.1 fields: stage, source, node
   path, requirement, reason and available evidence."
  [stage source node-path requirement reason evidence]
  {:dao.postgraphics/diagnostic true
   :stage stage
   :source source
   :node-path node-path
   :requirement requirement
   :reason reason
   :evidence evidence})


(defn diagnostic?
  "True for a value `diagnostic` built."
  [x]
  (boolean (get x :dao.postgraphics/diagnostic)))


(defn- failure
  "[] when (pred v), else one structural diagnostic at node-path."
  [source node-path requirement reason v pred]
  (if (pred v)
    []
    [(diagnostic :structural source node-path requirement reason {:value v})]))


(defn- field-present?
  [m k]
  (fn [_] (contains? m k)))


(defn- key-known?
  "Validity predicate for `failure`: true when k is one of ks."
  [ks k]
  (fn [_] (boolean (some #(= k %) ks))))


(defn- entry-failures
  "One diagnostic per map entry of m whose key fails key? (key-reason) or
   whose value fails value? (value-reason); none when m is not a map."
  [source node-path m key? value? key-reason value-reason]
  (if-not (map? m)
    []
    (vec (mapcat (fn [[k v]]
                   (concat (failure source (conj node-path k) k key-reason k key?)
                           (failure source (conj node-path k) k value-reason v value?)))
                 m))))


(defn- address?
  [x]
  (qualified-keyword? x))


(defn- qualified-set?
  [x]
  (and (set? x) (every? qualified-keyword? x)))


(defn- map-of?
  [key? value? x]
  (and (map? x) (every? (fn [[k v]] (and (key? k) (value? v))) x)))


(defn- positive-safe-integer?
  [x]
  (and (integer? x) (<= 1 x safe-integer-max)))


(defn- fallback-valid?
  [x]
  (or (= fallback-default x)
      (and (vector? x) (= 2 (count x)) (= :derive (first x))
           (qualified-keyword? (second x)))))


(defn- check-version
  [source path p]
  (failure source (path :version) :version :version-unsupported (:version p)
           #(= version %)))


(defn- check-requires
  [source path p]
  (concat
    (failure source (path :requires) :requires :vector-required (:requires p) vector?)
    (when (vector? (:requires p))
      (concat
        (mapcat (fn [i r]
                  (failure source (path :requires i) :requires :address-required r
                           qualified-keyword?))
                (range) (:requires p))
        (failure source (path :requires) :requires :requires-duplicate (:requires p)
                 (fn [rs] (or (empty? rs) (apply distinct? rs))))))))


(defn- check-default-color-space
  [source path p]
  (failure source (path :default-color-space) :default-color-space :color-space-required
           (:default-color-space p) keyword?))


(defn- check-capabilities
  [source path p]
  (failure source (path :capabilities) :capabilities :set-required (:capabilities p)
           qualified-set?))


(defn- check-limits
  [source path p]
  (concat
    (failure source (path :limits) :limits :map-required (:limits p) map?)
    (entry-failures source (path :limits) (:limits p) keyword? positive-safe-integer?
                    :limit-key-required :limit-required)))


(defn- check-features
  [source path p]
  (concat
    (failure source (path :features) :features :map-required (:features p) map?)
    (entry-failures source (path :features) (:features p) qualified-keyword? feature-levels
                    :qualified-keyword-required :feature-level-invalid)))


(defn- check-models
  [source path p]
  (concat
    (failure source (path :models) :models :map-required (:models p) map?)
    (entry-failures source (path :models) (:models p) qualified-keyword? qualified-keyword?
                    :qualified-keyword-required :address-required)))


(defn- check-contributor
  [source path i c]
  (concat
    (failure source (path :contributors i) :contributors :contributor-required c map?)
    (when (map? c)
      (concat
        (mapcat (fn [f]
                  (failure source (path :contributors i f) :contributors
                           :contributor-field-required (get c f) (field-present? c f)))
                contributor-fields)
        (failure source (path :contributors i :domain) :contributors :domain-required
                 (:domain c) keyword?)
        (failure source (path :contributors i :schema) :contributors :address-required
                 (:schema c) qualified-keyword?)
        (failure source (path :contributors i :module) :contributors :address-required
                 (:module c) qualified-keyword?)
        (failure source (path :contributors i :exports) :contributors :map-required
                 (:exports c) map?)
        (entry-failures source (path :contributors i :exports) (:exports c) keyword?
                        qualified-keyword? :export-role-required :export-required)
        (mapcat (fn [k]
                  (failure source (path :contributors i k) :contributors
                           :contributor-field-unknown (get c k)
                           (key-known? contributor-fields k)))
                (keys c))))))


(defn- check-contributors
  [source path p]
  (concat
    (failure source (path :contributors) :contributors :vector-required
             (:contributors p) vector?)
    (when (vector? (:contributors p))
      (mapcat (fn [i c] (check-contributor source path i c))
              (range) (:contributors p)))))


(defn- check-fallback
  [source path p]
  (concat
    (failure source (path :fallback) :fallback :map-required (:fallback p) map?)
    (when (map? (:fallback p))
      (concat
        (failure source (path :fallback :default) :fallback :fallback-default
                 (:default (:fallback p)) #(= fallback-default %))
        (entry-failures source (path :fallback) (dissoc (:fallback p) :default)
                        qualified-keyword? fallback-valid?
                        :qualified-keyword-required :fallback-invalid)))))


(def ^:private field-checks
  [check-version check-requires check-default-color-space check-capabilities
   check-limits check-features check-models check-contributors check-fallback])


(defn validate
  "Diagnostics of manifest against the closed profile schema: the shape
   clauses of `shape-valid?` (one diagnostic per failed clause, field or
   entry), then any field outside `fields`, then the §2.2 exclusions found
   anywhere in the manifest. Empty when the manifest is admissible. source
   names the profile in every diagnostic (default `:dao.postgraphics/profile`)."
  ([manifest]
   (validate manifest profile-key))
  ([manifest source]
   (if-not (map? manifest)
     (failure source [] profile-key :manifest-required manifest map?)
     (let [p (get manifest profile-key)
           path (fn [& more] (into [profile-key] more))]
       (vec
         (concat
           (failure source [profile-key] profile-key :profile-required p map?)
           (when (map? p)
             (concat
               (mapcat (fn [f]
                         (failure source (path f) f :field-required (get p f)
                                  (field-present? p f)))
                       fields)
               (mapcat (fn [k]
                         (failure source (path k) k :unknown-field (get p k)
                                  (key-known? fields k)))
                       (keys p))
               (mapcat (fn [check] (check source path p)) field-checks)))
           (map (fn [{:keys [path key owner]}]
                  (diagnostic :structural source path
                              :negative-contract :excluded-key {:key key :owner owner}))
                (scan-negative manifest))))))))


;; =============================================================================
;; Shape: the portable contract shared with dao.nao.wgpu.schema
;; =============================================================================

(defn of
  "The profile of manifest, or nil when manifest is not a profile manifest."
  [manifest]
  (get manifest profile-key))


(defn- contributor-valid?
  [{:keys [domain schema module exports]}]
  (and (keyword? domain) (address? schema) (address? module)
       (map-of? keyword? qualified-keyword? exports)))


(defn shape-valid?
  "True when manifest has the portable profile shape (v11:92-104;
   dao.nao.wgpu.md:289-302). Clause for clause it answers what
   `dao.nao.wgpu.schema/valid-semantic-profile?` answers, so the two layers
   accept exactly the same manifests.

   One deliberate difference: an empty `:requires` is valid here. The Layer 3
   snapshot spells that clause `(apply distinct? requires)`, and
   `distinct?` has no zero-argument arity, so an empty (allowed) vector
   throws there instead of answering true."
  [manifest]
  (let [{:keys [version requires default-color-space capabilities limits
                features models contributors fallback]}
        (of manifest)]
    (and (= 1 version)
         (vector? requires) (every? address? requires)
         (or (empty? requires) (apply distinct? requires))
         (keyword? default-color-space) (qualified-set? capabilities)
         (map-of? keyword? positive-safe-integer? limits)
         (map-of? qualified-keyword? feature-levels features)
         (map-of? qualified-keyword? address? models)
         (vector? contributors)
         (every? contributor-valid? contributors)
         (= fallback-default (:default fallback))
         (map-of? qualified-keyword? fallback-valid? (dissoc fallback :default)))))


(defn segment-address?
  "True when x is a verified-form content address rather than a fixture alias
   such as `:hash/base` or `:profile/menu`."
  [x]
  (jing/segment-address? x))


(defn manifest-address
  "The content address of manifest: the BLAKE3-256 segment address of its
   canonical bytes. An address names the whole manifest, so two manifests
   that differ anywhere never share one."
  [manifest]
  (jing/segment-key manifest))


;; =============================================================================
;; Catalog: install without core edits
;; =============================================================================

(defn install
  "Install manifest under address in catalog `{address {:manifest m :binding b}}`
   with its local interpreter binding, and answer the next catalog. A new
   namespace is a new entry: nothing in core lists domains, roles or models.

   Identity on an identical re-install. A different manifest under an address
   already installed is a typed refusal, `{:status :refused
   :reason :dao.postgraphics/profile-conflict :address a}`, as is an invalid
   manifest (`:dao.postgraphics/profile-invalid`, with its diagnostics) or a
   segment address the manifest does not hash to
   (`:dao.postgraphics/address-mismatch`). Bindings are local functions and
   stay beside the portable data, never inside it."
  [catalog address manifest binding]
  (let [diagnostics (validate manifest address)]
    (cond
      (seq diagnostics)
      {:status :refused
       :reason :dao.postgraphics/profile-invalid
       :address address
       :diagnostics diagnostics}

      (and (segment-address? address) (not= address (manifest-address manifest)))
      {:status :refused
       :reason :dao.postgraphics/address-mismatch
       :address address
       :evidence {:actual (manifest-address manifest)}}

      (contains? catalog address)
      (if (= manifest (:manifest (get catalog address)))
        catalog
        {:status :refused
         :reason :dao.postgraphics/profile-conflict
         :address address
         :evidence {:installed (:manifest (get catalog address))}})

      :else
      (assoc catalog address {:manifest manifest :binding binding}))))


;; =============================================================================
;; Resolution: hashes, the closed requires DAG, compatible exports
;; =============================================================================

(defn- identity-order
  "A host-independent sort key for qualified keywords."
  [kw]
  [(namespace kw) (name kw)])


(defn- visit
  "Visit address of the requires DAG on the current path chain. Answers the
   next state `{:order [addresses] :seen #{} :diagnostics [...]}`: a reachable
   dependency is appended to :order once its own dependencies are, so :order
   is dependencies first."
  [registry own-requires chain address state]
  (cond
    (some #(= address %) chain)
    (update state :diagnostics conj
            (diagnostic :structural address [profile-key :requires] :requires
                        :requires-cycle {:chain (conj chain address)}))

    (contains? (:seen state) address)
    state

    (not (contains? registry address))
    (-> state
        (update :seen conj address)
        (update :diagnostics conj
                (diagnostic :structural address [profile-key :requires] address
                            :requirement-unresolved {:address address})))

    :else
    (let [manifest (get-in registry [address :manifest])
          shape (validate manifest address)
          actual (manifest-address manifest)
          mismatch (when (and (segment-address? address) (not= address actual))
                     (diagnostic :structural address [profile-key] :requires
                                 :hash-mismatch {:address address :actual actual}))
          omitted (vec (remove own-requires (:requires (of manifest))))
          open (when (seq omitted)
                 (diagnostic :structural address [profile-key :requires] :requires
                             :requirement-not-closed {:omitted omitted}))]
      (if (or (seq shape) mismatch open)
        (-> state
            (update :seen conj address)
            (update :diagnostics into (concat shape (when mismatch [mismatch])
                                              (when open [open]))))
        (let [inner (reduce (fn [st requirement]
                              (visit registry own-requires (conj chain address) requirement st))
                            state
                            (:requires (of manifest)))]
          (-> inner
              (update :order conj address)
              (update :seen conj address)))))))


(defn- disagreements
  "The facts the closure binds more than one way: `{kind {key [value ...]}}`,
   values in closure order. A fact bound one way, by any number of
   manifests, is not a disagreement."
  [manifests]
  (let [by-key (fn [pick]
                 (->> manifests
                      (mapcat (fn [m] (map (fn [[k v]] [k v]) (pick (of m)))))
                      (reduce (fn [acc [k v]] (update acc k (fnil conj []) v)) {})
                      (into {} (filter (fn [[_ vs]] (not (apply = vs)))))))]
    {:features (by-key :features)
     :models (by-key :models)
     :fallback (by-key #(dissoc (:fallback %) :default))
     :default-color-space (let [values (mapv (comp :default-color-space of) manifests)]
                            (when-not (apply = values)
                              {:default-color-space values}))
     :contributors (into {}
                         (filter (fn [[_ cs]] (not (apply = cs))))
                         (group-by :domain (mapcat (comp :contributors of) manifests)))}))


(defn- merge-bindings
  "One binding per key across the closure: the first value, unless select
   names `[kind key]` and another manifest binds that chosen value."
  [kind select all pick]
  (reduce (fn [acc m]
            (reduce (fn [a [k v]]
                      (let [chosen (get select [kind k])]
                        (cond
                          (not (contains? a k)) (assoc a k v)
                          (= (get a k) v) a
                          (= chosen v) (assoc a k v)
                          :else a)))
                    acc (pick (of m))))
          {} all))


(defn resolve-profile
  "Resolve manifest against registry `{address {:manifest m :binding b}}` and
   answer the closure's one merged view, or a refusal.

   Beyond the shape: every requirement resolves to a valid manifest; a
   segment address verifies against its manifest's canonical bytes; each
   requirement's own requirements are in the caller's requires (the closure
   is closed); the DAG is acyclic; no contributor declares the lowering role
   (the semantic profile declares semantic exports only); and the closure
   binds one value per fact: color space, feature level, model definition,
   fallback and contributor domain. A disagreement is a refusal unless opts
   `:select` names the binding explicitly, `{[kind key] chosen}` with chosen
   among the candidates (\"conflicting bindings require an explicit alias or
   selection\"). opts `:address` names the manifest's own address, which
   makes a cycle back to it detectable.

   Answers `{:status :resolved :view merged :closure [addresses...]}`. The
   view's limits are intersected (minimum per key), capabilities united,
   features at their chosen level, each model and fallback bound once and
   contributors once each in dependency order; or
   `{:status :refused :diagnostics [...]}`."
  ([manifest registry]
   (resolve-profile manifest registry {}))
  ([manifest registry opts]
   (let [shape (validate manifest)]
     (if (seq shape)
       {:status :refused :diagnostic (first shape) :diagnostics shape}
       (let [self (or (:address opts)
                      (first (keep (fn [a] (when (= manifest (get-in registry [a :manifest])) a))
                                   (keys registry))))
             registry (cond-> registry self (assoc self {:manifest manifest}))
             chain (vec (remove nil? [self]))
             start {:order [] :seen #{} :diagnostics []}
             state (reduce (fn [st requirement]
                             (visit registry (set (:requires (of manifest))) chain requirement st))
                           start
                           (:requires (of manifest)))
             order (vec (:order state))
             closure (keep #(get-in registry [% :manifest]) order)
             all (vec (concat closure [manifest]))
             lower (vec (for [[i m] (map-indexed vector all)
                              [j c] (map-indexed vector (:contributors (of m)))
                              role (keys (:exports c))
                              :when (= lowering-role role)]
                          (diagnostic :structural (if (< i (count order)) (nth order i) self)
                                      [profile-key :contributors j :exports] :contributors
                                      :non-semantic-export {:role role})))
             select (:select opts {})
             found (disagreements all)
             selections (vec (for [[kind entries] found
                                   [k values] entries
                                   :let [chosen (get select [kind k])]
                                   :when (not (some #(= chosen %) values))]
                               (diagnostic :structural (or self profile-key) [profile-key kind k] k
                                           (if (nil? chosen) :conflicting-binding :selection-invalid)
                                           (cond-> {:kind kind :values values}
                                             chosen (assoc :chosen chosen)))))
             diagnostics (vec (concat lower (:diagnostics state) selections))]
         (if (seq diagnostics)
           {:status :refused :diagnostic (first diagnostics) :diagnostics diagnostics}
           (let [fallback (assoc (merge-bindings :fallback select all
                                                 #(dissoc (:fallback %) :default))
                                 :default fallback-default)
                 color-space (:default-color-space
                               (of (or (some #(when (= (get select
                                                            [:default-color-space :default-color-space])
                                                       (:default-color-space (of %))) %)
                                             all)
                                       (last all))))]
             {:status :resolved
              :closure order
              :view {:limits (reduce (fn [acc m]
                                       (reduce-kv (fn [a k v] (assoc a k (min (get a k v) v)))
                                                  acc (:limits (of m))))
                                     {} all)
                     :capabilities (into #{} (mapcat (comp :capabilities of)) all)
                     :features (merge-bindings :features select all :features)
                     :models (merge-bindings :models select all :models)
                     :fallback fallback
                     :default-color-space color-space
                     :contributors (let [descriptors (mapcat (comp :contributors of) all)
                                         groups (group-by :domain descriptors)]
                                     (vec (for [domain (distinct (mapv :domain descriptors))]
                                            (or (some #(when (= (get select [:contributors domain]) %)
                                                         %)
                                                      (get groups domain))
                                                (first (get groups domain))))))
                     :derivations (into #{} (keep (fn [[_ v]] (when (vector? v) (second v)))
                                                  fallback))}})))))))


;; =============================================================================
;; Coverage: the profile against sink evidence
;; =============================================================================

(defn coverage
  "Sink evidence against a resolved profile view (`resolve-profile`).

   sink is `{:sink id :features #{qualified keyword} :limits {keyword n}
   :output-spaces #{keyword} :derivations #{address}}`: the features the sink
   supports, its own limits, the output spaces it can produce and the
   derivations it is authorized to apply. Feature gates and limits are
   intersected with it (v11:104). A required feature the sink lacks fails; an
   optional one falls back as the profile's fallback says, and `[:derive a]`
   needs a among the authorized derivations.

   Answers `{:status :covered :limits {...}}` with the limits of both
   intersected; `{:status :approximate :limits {...} :downgrade [...] :
   diagnostic d}` when an optional feature is dropped through an authorized
   derivation (the caller then derives a distinct root and re-checks
   coverage); or `{:status :refused :diagnostic d}`."
  [view sink]
  (let [{:keys [features default-color-space limits]} view
        supported (set (:features sink))
        spaces (set (:output-spaces sink))
        authorized (set (:derivations sink))
        source (:sink sink :dao.postgraphics/sink)
        refuse (fn [requirement reason evidence]
                 (let [d (diagnostic :sink-coverage source [profile-key requirement]
                                     requirement reason evidence)]
                   {:status :refused :diagnostic d :diagnostics [d]}))
        entries (sort-by (comp identity-order first) features)
        limits (reduce-kv (fn [acc k v] (assoc acc k (min (get acc k v) v)))
                          (into {} limits)
                          (:limits sink))
        missing (vec (keep (fn [[f level]]
                             (when (and (= :required level) (not (contains? supported f))) f))
                           entries))]
    (cond
      (seq missing)
      (refuse :features :missing-required-support {:features missing})

      (and (seq spaces) (not (contains? spaces default-color-space)))
      (refuse :default-color-space :output-space-unsupported
              {:requested default-color-space
               :available (vec (sort-by identity-order spaces))})

      :else
      (let [optional (vec (for [[f level] entries
                                :when (and (= :optional level) (not (contains? supported f)))]
                            (let [fallback (get-in view [:fallback f] fallback-default)]
                              (if (and (vector? fallback) (contains? authorized (second fallback)))
                                {:feature f :derive (second fallback)}
                                {:feature f :unauthorized fallback}))))
            refused (vec (filter :unauthorized optional))]
        (if (seq refused)
          (refuse :features
                  (if (some #(vector? (:unauthorized %)) refused)
                    :derivation-unauthorized
                    :optional-feature-unavailable)
                  {:features (vec (sort-by identity-order (mapv :feature refused)))})
          (let [dropped (vec (remove :unauthorized optional))]
            (cond-> {:status (if (seq dropped) :approximate :covered)
                     :limits limits}
              (seq dropped)
              (assoc :downgrade dropped
                     :diagnostic (diagnostic :sink-coverage source [profile-key :features]
                                             :features :optional-downgraded
                                             {:features (mapv :feature dropped)
                                              :derivations (mapv :derive dropped)})))))))))
