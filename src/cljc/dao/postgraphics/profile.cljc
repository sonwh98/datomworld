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
  (:require [dao.host.float :as float]
            [dao.jing :as jing]
            #?@(:cljd [["dart:math" :as math]])))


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


;; =============================================================================
;; GUI semantic definitions (v11 §3.1, D3)
;; =============================================================================

(defn- finite-num?
  [x]
  (and (number? x) (float/finite? (double x))))


(defn- nonneg-finite?
  [x]
  (and (finite-num? x) (<= 0.0 (double x))))


(defn- pos-finite?
  [x]
  (and (finite-num? x) (< 0.0 (double x))))


(defn- unit-finite?
  [x]
  (and (finite-num? x) (<= 0.0 (double x) 1.0)))


(def working-color-spaces
  "Named working color spaces for GUI compositing semantics (v11 §3.1)."
  #{:linear-srgb :display-p3 :srgb})


(defn- rgba-color?
  [c]
  (or (and (vector? c) (= 4 (count c)) (every? unit-finite? c))
      (and (vector? c) (= 3 (count c)) (= :encoded (first c))
           (contains? working-color-spaces (second c))
           (let [rgba (nth c 2)]
             (and (vector? rgba) (= 4 (count rgba)) (every? unit-finite? rgba))))))


(defn- mexp
  [x]
  #?(:cljd (math/exp (double x))
     :clj (Math/exp (double x))
     :cljs (js/Math.exp x)))


(defn- mpow
  [x e]
  #?(:cljd (math/pow (double x) (double e))
     :clj (Math/pow (double x) (double e))
     :cljs (js/Math.pow x e)))


(defn- mceil
  [x]
  #?(:cljd (.ceil (double x))
     :clj (long (Math/ceil (double x)))
     :cljs (js/Math.ceil x)))


(defn- clamp01
  [x]
  (let [d (double x)]
    (cond
      (< d 0.0) 0.0
      (> d 1.0) 1.0
      :else d)))


(defn- srgb-channel->linear
  [c]
  (let [c (double c)]
    (if (<= c 0.04045)
      (/ c 12.92)
      (mpow (/ (+ c 0.055) 1.055) 2.4))))


(defn- linear-channel->srgb
  [c]
  (let [c (clamp01 c)]
    (if (<= c 0.0031308)
      (* 12.92 c)
      (- (* 1.055 (mpow c (/ 1.0 2.4))) 0.055))))


(defn- linear-srgb->linear-p3
  [[r g b]]
  [(+ (* 0.8224621 r) (* 0.1775380 g))
   (+ (* 0.0331941 r) (* 0.9668058 g))
   (+ (* 0.0170827 r) (* 0.0723974 g) (* 0.9105199 b))])


(defn- linear-p3->linear-srgb
  [[r g b]]
  [(+ (* 1.2249401 r) (* -0.2249404 g))
   (+ (* -0.0420569 r) (* 1.0420571 g))
   (+ (* -0.0196376 r) (* -0.0786361 g) (* 1.0982735 b))])


(defn convert-color
  "Convert straight RGBA `[r g b a]` from `from-space` into `to-space` across
   supported `working-color-spaces` (`:linear-srgb`, `:srgb`, `:display-p3`).
   Preserves alpha unchanged. Returns converted `[r g b a]`, or nil when either
   space or the RGBA vector is unsupported/invalid."
  [[r g b a :as rgba] from-space to-space]
  (when (and (vector? rgba) (= 4 (count rgba)) (every? unit-finite? rgba)
             (contains? working-color-spaces from-space)
             (contains? working-color-spaces to-space))
    (let [r (double r)
          g (double g)
          b (double b)
          a (double a)]
      (if (= from-space to-space)
        [r g b a]
        (let [[lr lg lb] (case from-space
                           :linear-srgb [r g b]
                           :srgb [(srgb-channel->linear r)
                                  (srgb-channel->linear g)
                                  (srgb-channel->linear b)]
                           :display-p3 (linear-p3->linear-srgb
                                         [(srgb-channel->linear r)
                                          (srgb-channel->linear g)
                                          (srgb-channel->linear b)]))
              [tr tg tb] (case to-space
                           :linear-srgb [lr lg lb]
                           :srgb [(linear-channel->srgb lr)
                                  (linear-channel->srgb lg)
                                  (linear-channel->srgb lb)]
                           :display-p3 (let [[pr pg pb] (linear-srgb->linear-p3 [lr lg lb])]
                                         [(linear-channel->srgb pr)
                                          (linear-channel->srgb pg)
                                          (linear-channel->srgb pb)]))]
          [tr tg tb a])))))


(defn resolve-color
  "Resolve an untagged straight RGBA `[r g b a]` (assumed in `default-space`)
   or tagged `[:encoded src-space [r g b a]]` into `target-space`, returning
   `{:rgba [r g b a] :source-space src :space target-space}` or nil when invalid
   or unsupported."
  ([color target-space]
   (resolve-color color target-space target-space))
  ([color default-space target-space]
   (when (and (contains? working-color-spaces default-space)
              (contains? working-color-spaces target-space)
              (vector? color))
     (cond
       (and (= 3 (count color)) (= :encoded (first color)))
       (let [[_ src-space rgba] color]
         (when-let [converted (convert-color rgba src-space target-space)]
           {:rgba converted
            :source-space src-space
            :space target-space}))

       (= 4 (count color))
       (when-let [converted (convert-color color default-space target-space)]
         {:rgba converted
          :source-space default-space
          :space target-space})

       :else nil))))


(def blend-aliases
  "Canonical alias map for blend modes (`:normal` aliases `:source-over`)."
  {:normal :source-over})


(def blend-functions
  "Canonical profile-level semantic definitions for named-space blend
   functions (v11 §3.1). Every blend composites with premultiplied coverage
   in the declared working space; non-normal blends establish a mandatory
   isolation root that cannot be disabled."
  {:source-over {:mode :source-over
                 :formula :src
                 :compositing :premultiplied-coverage
                 :requires-isolation? false
                 :isolation-disableable? false}
   :multiply {:mode :multiply
              :formula :mul
              :compositing :premultiplied-coverage
              :requires-isolation? true
              :isolation-disableable? false}
   :screen {:mode :screen
            :formula :screen
            :compositing :premultiplied-coverage
            :requires-isolation? true
            :isolation-disableable? false}
   :overlay {:mode :overlay
             :formula :overlay
             :compositing :premultiplied-coverage
             :requires-isolation? true
             :isolation-disableable? false}
   :darken {:mode :darken
            :formula :min
            :compositing :premultiplied-coverage
            :requires-isolation? true
            :isolation-disableable? false}
   :lighten {:mode :lighten
             :formula :max
             :compositing :premultiplied-coverage
             :requires-isolation? true
             :isolation-disableable? false}})


(defn canonical-blend-mode
  "Resolve a blend mode keyword (mapping `:normal` -> `:source-over`), or
   return nil when unsupported."
  [mode]
  (let [resolved (get blend-aliases mode mode)]
    (when (contains? blend-functions resolved)
      resolved)))


(defn blend-semantic
  "Return the canonical semantic descriptor for blend `mode` in declared
   working `space` (default `:linear-srgb`), or nil when unsupported."
  ([mode]
   (blend-semantic mode :linear-srgb))
  ([mode space]
   (when-let [canon (canonical-blend-mode mode)]
     (when (contains? working-color-spaces space)
       (assoc (get blend-functions canon) :space space)))))


(defn- blend-channel
  [mode cs cd]
  (case mode
    :source-over cs
    :multiply (* cs cd)
    :screen (- (+ cs cd) (* cs cd))
    :overlay (if (<= cd 0.5)
               (* 2.0 cs cd)
               (- 1.0 (* 2.0 (- 1.0 cs) (- 1.0 cd))))
    :darken (min cs cd)
    :lighten (max cs cd)))


(defn blend-pixel-premultiplied
  "Evaluate the canonical premultiplied-coverage blend of premultiplied RGBA
   `src` over premultiplied RGBA `dst` under `mode`. Returns premultiplied
   `[r g b a]`, or nil if `mode` is unsupported."
  [mode [sr sg sb sa] [dr dg db da]]
  (when-let [canon (canonical-blend-mode mode)]
    (let [sa (double sa)
          da (double da)
          oa (+ sa (* da (- 1.0 sa)))]
      (if (<= oa 0.0)
        [0.0 0.0 0.0 0.0]
        (let [cs-r (if (pos? sa) (/ (double sr) sa) 0.0)
              cs-g (if (pos? sa) (/ (double sg) sa) 0.0)
              cs-b (if (pos? sa) (/ (double sb) sa) 0.0)
              cd-r (if (pos? da) (/ (double dr) da) 0.0)
              cd-g (if (pos? da) (/ (double dg) da) 0.0)
              cd-b (if (pos? da) (/ (double db) da) 0.0)
              br (blend-channel canon cs-r cd-r)
              bg (blend-channel canon cs-g cd-g)
              bb (blend-channel canon cs-b cd-b)
              comp-ch (fn [s-pre d-pre b-ch]
                        (+ (* (- 1.0 da) (double s-pre))
                           (* (- 1.0 sa) (double d-pre))
                           (* sa da b-ch)))]
          [(comp-ch sr dr br)
           (comp-ch sg dg bg)
           (comp-ch sb db bb)
           oa])))))


(defn blend-pixel
  "Evaluate the canonical named-space blend of straight RGBA `src` over
   straight RGBA `dst` using premultiplied coverage compositing (v11 §3.1).
   Returns straight RGBA `[r g b a]`, or nil if `mode` is unsupported."
  [mode [sr sg sb sa] [dr dg db da]]
  (let [sa (double sa)
        da (double da)
        pre (blend-pixel-premultiplied
              mode
              [(* (double sr) sa) (* (double sg) sa) (* (double sb) sa) sa]
              [(* (double dr) da) (* (double dg) da) (* (double db) da) da])]
    (when pre
      (let [[pr pg pb pa] pre]
        (if (<= pa 0.0)
          [0.0 0.0 0.0 0.0]
          [(/ pr pa) (/ pg pa) (/ pb pa) pa])))))


(defn validate-blend
  "Validate blend `mode` and working `space`, returning a vector of
   semantic diagnostics (empty when valid)."
  ([mode space]
   (validate-blend mode space profile-key [profile-key :blend]))
  ([mode space source node-path]
   (vec
     (concat
       (when-not (canonical-blend-mode mode)
         [(diagnostic :semantic source node-path :blend :blend-mode-unsupported
                      {:mode mode :supported (vec (sort (keys blend-functions)))})])
       (when-not (contains? working-color-spaces space)
         [(diagnostic :semantic source node-path :default-color-space :color-space-unsupported
                      {:space space :supported (vec (sort working-color-spaces))})])))))


(def ^:const max-blur-sigma
  "Maximum finite Gaussian sigma supported for direct 1D kernel materialization
   (bounds radius to ceil(3 * 256) = 768, 1537 taps) so validation and lowering
   cannot exhaust memory on arbitrarily large finite sigmas."
  256.0)


(def blur-semantics
  "Canonical profile-level Gaussian-sigma blur semantics (v11 §3.1): finite
   non-negative sigma in declared units, transparent exterior edge policy,
   and mandatory isolation that cannot be disabled."
  {:model :gaussian-sigma
   :units :declared
   :edge-policy :transparent-exterior
   :support-sigma-multiplier 3
   :max-sigma max-blur-sigma
   :max-radius 768
   :separable? true
   :isolation :mandatory
   :isolation-disableable? false})


(defn- extract-blur-sigma
  [blur]
  (cond
    (number? blur) blur
    (map? blur) (if (contains? blur :sigma) (:sigma blur) (:blur blur))
    :else nil))


(defn blur-sigma-oversized?
  "True when `sigma` is a finite non-negative number exceeding `max-blur-sigma`."
  [sigma]
  (boolean (and (nonneg-finite? sigma) (> (double sigma) max-blur-sigma))))


(defn gaussian-weights
  "Normalized 1D separable Gaussian kernel for finite non-negative `sigma`
   within `max-blur-sigma`, with support radius `ceil(3 * sigma)`. Returns
   `{:sigma :radius :weights}` or nil when `sigma` is invalid or exceeds
   `max-blur-sigma`."
  [sigma]
  (when (and (nonneg-finite? sigma) (<= (double sigma) max-blur-sigma))
    (let [s (double sigma)]
      (if (zero? s)
        {:sigma 0.0 :radius 0 :weights [1.0]}
        (let [radius (max 1 (mceil (* 3.0 s)))
              denom (* 2.0 s s)
              raw (mapv (fn [k] (mexp (- (/ (double (* k k)) denom))))
                        (range (- radius) (inc radius)))
              total (reduce + 0.0 raw)]
          {:sigma s
           :radius radius
           :weights (mapv #(/ % total) raw)})))))


(defn blur-semantic
  "Resolve a blur descriptor (non-negative number, `{:sigma s}`, or
   `{:blur s}`) into canonical Gaussian-sigma blur semantics, or nil."
  [blur]
  (let [sigma (extract-blur-sigma blur)]
    (when-let [kernel (gaussian-weights sigma)]
      (merge blur-semantics kernel))))


(defn validate-blur
  "Validate a blur specification against Gaussian-sigma semantics."
  ([blur]
   (validate-blur blur profile-key [profile-key :blur]))
  ([blur source node-path]
   (let [sigma (extract-blur-sigma blur)]
     (cond
       (blur-sigma-oversized? sigma)
       [(diagnostic :semantic source node-path :blur :blur-sigma-exceeds-limit
                    {:value blur :sigma (double sigma) :max-sigma max-blur-sigma})]

       (blur-semantic blur)
       []

       :else
       [(diagnostic :semantic source node-path :blur :blur-invalid
                    {:value blur :expected :finite-nonnegative-sigma})]))))


(def shadow-semantics
  "Canonical profile-level drop and inner shadow semantics (v11 §3.1)."
  {:drop {:kind :drop
          :placement :behind-source
          :edge-policy :transparent-exterior
          :blur-model :gaussian-sigma
          :compositing :premultiplied-coverage
          :isolation :mandatory
          :isolation-disableable? false}
   :inner {:kind :inner
           :placement :inside-source
           :edge-policy :inverted-shape-clipped
           :blur-model :gaussian-sigma
           :compositing :premultiplied-coverage
           :isolation :mandatory
           :isolation-disableable? false}})


(defn shadow-semantic
  "Resolve a shadow map `{:kind :offset :blur|:sigma :spread? :color}` in
   working `space` (default `:linear-srgb`) into canonical shadow semantics,
   or nil when malformed."
  ([shadow]
   (shadow-semantic shadow :linear-srgb))
  ([shadow space]
   (when (and (map? shadow)
              (contains? shadow-semantics (:kind shadow))
              (contains? working-color-spaces space))
     (let [offset (:offset shadow)
           sigma (if (contains? shadow :sigma) (:sigma shadow) (:blur shadow))
           spread (get shadow :spread 0.0)
           color (:color shadow)
           kernel (gaussian-weights sigma)]
       (when (and (vector? offset) (= 2 (count offset)) (every? finite-num? offset)
                  kernel
                  (finite-num? spread)
                  (rgba-color? color))
         (merge (get shadow-semantics (:kind shadow))
                {:offset [(double (nth offset 0)) (double (nth offset 1))]
                 :sigma (:sigma kernel)
                 :spread (double spread)
                 :color color
                 :space space
                 :blur-kernel kernel}))))))


(defn validate-shadow
  "Validate a shadow descriptor against drop/inner shadow semantics."
  ([shadow]
   (validate-shadow shadow :linear-srgb profile-key [profile-key :shadow]))
  ([shadow space source node-path]
   (let [sigma (when (map? shadow)
                 (if (contains? shadow :sigma) (:sigma shadow) (:blur shadow)))]
     (cond
       (blur-sigma-oversized? sigma)
       [(diagnostic :semantic source node-path :shadow :blur-sigma-exceeds-limit
                    {:value shadow :sigma (double sigma) :max-sigma max-blur-sigma})]

       (shadow-semantic shadow space)
       []

       :else
       [(diagnostic :semantic source node-path :shadow :shadow-invalid
                    {:value shadow :space space})]))))


(def styled-run-semantics
  "Canonical profile-level styled-run shaping contract (v11 §3.1)."
  {:unicode-preserving? true
   :logical-indices-preserved? true
   :bidi-preserving? true
   :ligature-preserving? true
   :path-placement {:arc-length? true
                    :tangent-rotation? true
                    :overflow-policies #{:clip :ellipsis :visible}}
   :missing-shaper-policy :refuse
   :required-run-keys [:text :font :size]
   :optional-run-keys [:weight :italic? :color :language :direction :features]})


(defn validate-styled-runs
  "Validate styled `:runs` against the shaping contract."
  ([runs]
   (validate-styled-runs runs profile-key [profile-key :runs]))
  ([runs source node-path]
   (if-not (and (vector? runs) (seq runs))
     [(diagnostic :semantic source node-path :runs :runs-required {:value runs})]
     (vec
       (mapcat
         (fn [i run]
           (let [rpath (conj node-path i)]
             (if-not (map? run)
               [(diagnostic :semantic source rpath :runs :run-map-required {:value run})]
               (concat
                 (when-not (string? (:text run))
                   [(diagnostic :semantic source (conj rpath :text) :runs :text-required
                                {:value (:text run)})])
                 (when-not (qualified-keyword? (:font run))
                   [(diagnostic :semantic source (conj rpath :font) :runs :font-required
                                {:value (:font run)})])
                 (when-not (pos-finite? (:size run))
                   [(diagnostic :semantic source (conj rpath :size) :runs :size-required
                                {:value (:size run)})])
                 (when (and (contains? run :weight)
                            (not (and (integer? (:weight run)) (pos? (:weight run)))))
                   [(diagnostic :semantic source (conj rpath :weight) :runs :weight-invalid
                                {:value (:weight run)})])
                 (when (and (contains? run :italic?) (not (boolean? (:italic? run))))
                   [(diagnostic :semantic source (conj rpath :italic?) :runs :italic-invalid
                                {:value (:italic? run)})])
                 (when (and (contains? run :color) (not (rgba-color? (:color run))))
                   [(diagnostic :semantic source (conj rpath :color) :runs :color-invalid
                                {:value (:color run)})])))))
         (range) runs)))))


(def rounded-shape-semantics
  "Canonical profile-level rounded-shape coverage semantics (v11 §3.1)."
  {:extent :positive-nondegenerate
   :corner-radii-order [:top-left :top-right :bottom-right :bottom-left]
   :proportional-clamping? true
   :fill-rules #{:nonzero :evenodd}
   :compositing :premultiplied-coverage})


(defn normalize-corner-radii
  "Normalize scalar or 4-vector `[tl tr br bl]` corner radii against a
   positive `[x y w h]` rectangle using proportional clamping so adjacent
   corners never overlap. Returns `[tl tr br bl]` as doubles, or nil if
   the rect or radii are invalid."
  [[x y w h] radii]
  (when (and (every? finite-num? [x y w h])
             (pos-finite? w)
             (pos-finite? h))
    (let [rs (cond
               (nonneg-finite? radii) (let [r (double radii)] [r r r r])
               (and (vector? radii) (= 4 (count radii)) (every? nonneg-finite? radii))
               (mapv double radii)
               :else nil)]
      (when rs
        (let [[tl tr br bl] rs
              w (double w)
              h (double h)
              scale (fn [avail a b]
                      (let [s (+ a b)]
                        (if (> s avail) (/ avail s) 1.0)))
              f (min 1.0
                     (scale w tl tr)
                     (scale w bl br)
                     (scale h tl bl)
                     (scale h tr br))]
          [(* tl f) (* tr f) (* br f) (* bl f)])))))


(defn rounded-shape-semantic
  "Resolve `[:rounded-rect [x y w h] radii]` into canonical rounded-shape
   semantics with proportionally clamped radii, or nil when invalid."
  [shape]
  (when (and (vector? shape) (= 3 (count shape)) (= :rounded-rect (first shape)))
    (let [[_ rect radii] shape]
      (when (and (vector? rect) (= 4 (count rect)))
        (when-let [clamped (normalize-corner-radii rect radii)]
          {:kind :rounded-rect
           :rect (mapv double rect)
           :radii clamped
           :compositing :premultiplied-coverage})))))


(defn mandatory-isolation?
  "True when `node` requires a mandatory isolation root per v11 §3.1:
   root node, opacity < 1, non-normal blend, mask, layer blur, shadow,
   backdrop, or explicit `:backdrop-root?` / `:isolated?`."
  [node]
  (boolean
    (and (map? node)
         (or (:root? node)
             (and (contains? node :opacity) (finite-num? (:opacity node))
                  (< (double (:opacity node)) 1.0))
             (and (contains? node :blend)
                  (let [canon (canonical-blend-mode (:blend node))]
                    (or (nil? canon) (not= :source-over canon))))
             (some? (:mask node))
             (some? (:blur node))
             (some? (:shadow node))
             (some? (:backdrop node))
             (true? (:backdrop-root? node))
             (true? (:isolated? node))))))


(defn validate-isolation
  "Enforce v11 §3.1: mandatory isolation cannot be disabled. Returns a
   refusal diagnostic if `node` sets `:isolated? false` while requiring
   mandatory isolation."
  ([node]
   (validate-isolation node profile-key [profile-key :isolation]))
  ([node source node-path]
   (if (and (map? node)
            (false? (:isolated? node))
            (mandatory-isolation? (dissoc node :isolated?)))
     [(diagnostic :semantic source node-path :isolation
                  :mandatory-isolation-cannot-be-disabled
                  {:node-id (:id node)})]
     [])))


(def ^:private isolation-combinations
  "The Layer 1 combinations that carry mandatory isolation (v11 §3.1,
   world/node-combinations): explicit isolation roots, shadow, backdrop,
   masks and opacity groups. Non-normal blend modes carry it too, each as
   its own mode keyword."
  #{:isolation-root :shadow :backdrop :mask :opacity-group})


(defn isolation-combination?
  "True for a Layer 1 combination keyword that carries mandatory isolation
   (v11 §3.1, world/node-combinations): an explicit isolation root, shadow,
   backdrop, mask, opacity group, or a non-normal blend mode. Used to derive
   the exact combinations a node relies on, never interchangeable ones."
  [c]
  (boolean
    (and (keyword? c)
         (or (contains? isolation-combinations c)
             (when-let [canon (canonical-blend-mode c)]
               (not= :source-over canon))))))


(def ^:private clip-combinations
  "The Layer 1 combinations for clipping (v11 §3.1, world/node-combinations).
   Checked independently of mandatory isolation."
  #{:clip-rect :clip-path})


(def ^:private combination-backed-effects
  "Layer 2 effects whose Layer 1 truth is a `:combinations` entry: when a sink
   supplies `:combinations` (including an explicitly empty set), `:features`
   cannot bypass exact combination membership for these."
  #{:ui/isolation :ui/shadow :ui/backdrop :ui/blend :ui/masks})


(def ^:private semantic-descriptors
  "The Layer 1 semantic descriptors (`world/node-descriptors`, v11 §3.1)
   carried by `:capabilities`. `:text/outlined` also has a documented dual
   role in `:features`; all other descriptors belong strictly to
   `:capabilities`, never `:features`."
  #{:ui/image :vector/rich-styling :text/outlined
    :scene/multilayer-pbr :media/live-frames})


(def ^:private pure-descriptors
  "Semantic descriptors that belong strictly to `:capabilities`, never
   `:features` (`:text/outlined` retains its documented dual role)."
  #{:ui/image :vector/rich-styling :scene/multilayer-pbr :media/live-frames})


(defn- sink-capabilities
  "Normalize a sink's `:capabilities` evidence. Returns nil ONLY when
   `:capabilities` is absent from `sink` so omitted evidence is distinguished
   from malformed supplied evidence; returns a set for valid sets/sequentials
   (including `#{}`) and `#{}` for any malformed supplied value (fail-closed)."
  [sink]
  (if (contains? sink :capabilities)
    (let [raw (:capabilities sink)]
      (if (or (set? raw) (sequential? raw)) (set raw) #{}))
    nil))


(defn- sink-combinations
  "Normalize a sink's `:combinations` evidence. Returns nil ONLY when
   `:combinations` is absent from `sink` so omitted evidence is distinguished
   from malformed supplied evidence; returns a set for valid sets/sequentials
   (including `#{}`) and `#{}` for any malformed supplied value (fail-closed)."
  [sink]
  (if (contains? sink :combinations)
    (let [raw (:combinations sink)]
      (if (or (set? raw) (sequential? raw)) (set raw) #{}))
    nil))


(defn- layer1-effect-covered?
  "Whether the sink's Layer 1 projection evidence — the `:capabilities`
   descriptors and `:combinations` of world/projection and
   world/sink-coverage — covers one requested GUI effect, so one sink fact
   set serves both coverage vocabularies (v11 §2.1 rule 3). Matching is
   exact, derived from world/node-descriptors and world/node-combinations,
   keeping descriptors, features and combinations in their respective fields:

   * Explicit `:combinations` (including an explicitly empty set `#{}`) are
     checked BEFORE `:capabilities` membership:
     - Every Layer 1 combination — isolation (`:shadow`, `:backdrop`,
       `:mask`, `:opacity-group`, `:isolation-root`, non-normal blend modes)
       and non-isolation (`:clip-rect`, `:clip-path`) — requires exact
       membership in `:combinations`, checked independently of isolation and
       never satisfied by `:capabilities` or `:features`.
     - `:ui/shadow` / `:ui/backdrop` need their exact combination in
       `:combinations` AND `:vector/rich-styling` in `:capabilities`.
     - `:ui/masks` / `:ui/blend` need their exact combination(s) in
       `:combinations`.
     - `:ui/isolation` with any Layer 1 combination cause in `effects`
       requires every such combination in `:combinations`; `:ui/isolation`
       with no Layer 1 combination cause (such as Layer 2 `:blur` alone)
       honors explicit `:ui/isolation` in `:features`.
   * Semantic descriptors (`semantic-descriptors`: `:vector/rich-styling`,
     `:text/outlined`, ...) are covered only by `:capabilities` (with the
     documented dual role of `:text/outlined` in `:features`), never by
     misplaced entries in `:combinations`, and `:capabilities` never
     substitutes for profile features (`:ui/blur`, `:ui/isolation`, ...) or
     combinations.
   * `:ui/rounded-rect` is the closed Layer 1 shape grammar: a sink
     presenting descriptor evidence honors every shape form.
   * When the sink omits `:combinations` (`nil`), the legacy features-only
     path applies: isolation combinations fall back to their `:ui/*` feature
     (`:ui/shadow`, `:ui/backdrop`, `:ui/masks`, or `:ui/isolation`), and
     clip combinations are honored as baseline UI clipping.

   A sink without Layer 1 evidence covers nothing here; its `:features`
   remain the only coverage path."
  [sink effect effects]
  (let [caps (sink-capabilities sink)
        valid-caps? (and (some? caps)
                         (let [raw (:capabilities sink)]
                           (or (set? raw) (sequential? raw))))
        combs (sink-combinations sink)
        features (set (:features sink))
        effects (set effects)
        blend-modes (set (filter isolation-combination?
                                 (filter #(canonical-blend-mode %) effects)))
        isolation-req (into (set (filter isolation-combination? effects))
                            (concat (when (contains? effects :ui/shadow) [:shadow])
                                    (when (contains? effects :ui/backdrop) [:backdrop])
                                    (when (contains? effects :ui/masks) [:mask])))
        rich-styling? (boolean (and caps (contains? caps :vector/rich-styling)))]
    (cond
      (isolation-combination? effect)
      (if (some? combs)
        (contains? combs effect)
        (contains? features (case effect
                              :shadow :ui/shadow
                              :backdrop :ui/backdrop
                              :mask :ui/masks
                              :ui/isolation)))

      (contains? clip-combinations effect)
      (if (some? combs)
        (contains? combs effect)
        true)

      (some? combs)
      (cond
        (combination-backed-effects effect)
        (case effect
          :ui/shadow (and (contains? combs :shadow) rich-styling?)
          :ui/backdrop (and (contains? combs :backdrop) rich-styling?)
          :ui/masks (contains? combs :mask)
          :ui/blend (boolean (and (seq blend-modes)
                                  (every? #(contains? combs %) blend-modes)))
          :ui/isolation (if (seq isolation-req)
                          (every? #(contains? combs %) isolation-req)
                          (contains? features :ui/isolation)))

        (= :ui/rounded-rect effect)
        (or valid-caps? (contains? features :ui/rounded-rect))

        (and (contains? semantic-descriptors effect) caps (contains? caps effect))
        true

        (and (not (qualified-keyword? effect)) (contains? combs effect))
        true

        (pure-descriptors effect)
        false

        :else
        (contains? features effect))

      ;; Legacy features-only path (sink omitted :combinations; feature evidence
      ;; including :text/outlined is handled by effect-covered?)
      (= :ui/rounded-rect effect)
      (or valid-caps? (contains? features :ui/rounded-rect))

      (and (contains? semantic-descriptors effect) caps (contains? caps effect))
      true

      :else false)))


(defn- effect-covered?
  "Whether `sink` covers `effect` given the active request `effects` and
   optional `carried` carrier map. When the sink supplies explicit
   `:combinations` (including `#{}`), `:features` cannot bypass exact
   combination membership for combination-backed effects or Layer 1
   combinations, and pure semantic descriptors cannot be satisfied by
   `:features`. When a legacy features-only sink omits both `:capabilities`
   and `:combinations`, `:vector/rich-styling` carried solely by a supported
   legacy `:ui/shadow` or `:ui/backdrop` feature remains covered."
  ([sink effect effects]
   (effect-covered? sink effect effects nil))
  ([sink effect effects carried]
   (let [supported (set (:features sink))
         caps (sink-capabilities sink)
         combs (sink-combinations sink)
         effects-set (set effects)
         rich-carriers (when (= :vector/rich-styling effect)
                         (get carried :vector/rich-styling))]
     (or (and (contains? supported effect)
              (not (pure-descriptors effect))
              (or (nil? combs)
                  (not (or (combination-backed-effects effect)
                           (isolation-combination? effect)
                           (contains? clip-combinations effect)))))
         (and (= :vector/rich-styling effect)
              (nil? caps)
              (nil? combs)
              (seq rich-carriers)
              (some #(and (or (= :ui/shadow %) (= :ui/backdrop %))
                          (contains? supported %)
                          (contains? effects-set %))
                    rich-carriers))
         (layer1-effect-covered? sink effect effects)))))


(defn gui-effect-coverage
  "Evaluate sink coverage for `requested-effects` (a set/seq of qualified
   effect keywords) under a resolved profile `view` and `sink` evidence.

   Policy (v11 §2.1 rule 3, §3.1, D3):
   * Missing sink evidence is always refused (fail-closed).
   * Required profile features (`:features` map entries with `:required`) and
     output-space compatibility (`:default-color-space` vs `(:output-spaces sink)`)
     are enforced before lowering.
   * An effect is covered by the sink's `:features` or by its Layer 1
     projection evidence (`:capabilities` descriptors, `:combinations`),
     the vocabulary world/projection and world/sink-coverage use.
   * Mandatory isolation (`:ui/isolation`) can never be disabled or downgraded.
   * Any unsupported effect defaults to `:refuse` unless `view`'s `:fallback`
     explicitly declares `[:derive addr]` AND `addr` is in `(:derivations sink)`.
   * An authorized downgrade takes a fresh coverage check (v11 §2.1.1): the
     derived effects leave the request and every other missing item is
     evaluated again against what remains, so an effect a derivation removes
     no longer contributes its combination to isolation. `carried` maps a
     requested item to the set of effects whose node attribute causes it; an
     item every carrier of which is derived is no longer requested either.
     `:ui/isolation` is itself never a derivation: it leaves the request only
     that way, or when the remaining request proves it, and is refused while
     any cause of it is not covered.
   * Never silently skips an unsupported effect."
  ([view sink requested-effects]
   (gui-effect-coverage view sink requested-effects nil))
  ([view sink requested-effects carried]
   (let [effects (vec (sort-by identity-order (set requested-effects)))
         refuse (fn [source req reason evidence]
                  (let [d (diagnostic :sink-coverage source [profile-key req]
                                      req reason evidence)]
                    {:status :refused :reason reason :diagnostic d :diagnostics [d]}))]
     (cond
       (or (not (map? sink))
           (not (contains? sink :features))
           (not (or (set? (:features sink))
                    (sequential? (:features sink))))
           (not (contains? sink :output-spaces))
           (not (or (set? (:output-spaces sink))
                    (sequential? (:output-spaces sink))))
           (empty? (:output-spaces sink)))
       (refuse :dao.postgraphics/sink :sink :missing-sink-evidence
               {:effects effects :sink sink})

       :else
       (let [supported (set (:features sink))
             authorized (set (:derivations sink))
             fallback (or (:fallback view) {:default fallback-default})
             source (:sink sink :dao.postgraphics/sink)
             feature-levels (when (map? (:features view)) (:features view))
             missing-required (vec (keep (fn [[f level]]
                                           (when (and (= :required level)
                                                      (not (contains? supported f)))
                                             f))
                                         (sort-by (comp identity-order first) feature-levels)))
             target-space (or (:default-color-space view) (:space view))
             sink-spaces (when (or (set? (:output-spaces sink))
                                   (sequential? (:output-spaces sink)))
                           (set (:output-spaces sink)))
             missing (vec (remove #(effect-covered? sink % effects carried)
                                  effects))]
         (cond
           (seq missing-required)
           (refuse source :features :missing-required-support
                   {:features missing-required})

           (and target-space (not (contains? working-color-spaces target-space)))
           (refuse source :default-color-space :color-space-unsupported
                   {:requested target-space
                    :supported (vec (sort-by identity-order working-color-spaces))})

           (and target-space
                (or (nil? sink-spaces) (not (contains? sink-spaces target-space))))
           (refuse source :default-color-space :output-space-unsupported
                   {:requested target-space
                    :available (vec (sort-by identity-order (or sink-spaces #{})))})

           (empty? missing)
           {:status :covered :effects effects}

           :else
           (let [classified (mapv (fn [eff]
                                    (let [fb (get fallback eff (get fallback :default fallback-default))]
                                      ;; :ui/isolation and isolation combinations are never a
                                      ;; derivation, whatever the profile declares for them: they
                                      ;; leave the request only when every cause is derived
                                      ;; (released) or when the remaining request proves them.
                                      (if (and (not= :ui/isolation eff)
                                               (not (isolation-combination? eff))
                                               (vector? fb) (= 2 (count fb)) (= :derive (first fb))
                                               (contains? authorized (second fb)))
                                        {:effect eff :derive (second fb)}
                                        {:effect eff :fallback fb})))
                                  missing)
                 derived (set (keep (fn [{:keys [effect derive]}]
                                      (when derive effect))
                                    classified))
                 ;; The fresh coverage check (v11 §2.1.1): a derivation removes
                 ;; the attribute carrying its effect, so an item every carrier
                 ;; of which is derived is no longer requested, and the request
                 ;; minus both is what the remaining items are judged against.
                 released (set (filter (fn [eff]
                                         (when-let [carriers (get carried eff)]
                                           (and (seq carriers)
                                                (every? derived carriers))))
                                       missing))
                 remaining (set (remove #(or (contains? derived %)
                                             (contains? released %))
                                        effects))
                 still-missing (vec (remove #(or (contains? released %)
                                                 (contains? derived %)
                                                 (effect-covered? sink % remaining carried))
                                            missing))]
             (cond
               (some #(or (= :ui/isolation %) (isolation-combination? %)) still-missing)
               (refuse source :ui/isolation :mandatory-isolation-cannot-be-disabled
                       {:features [:ui/isolation]})

               :else
               (let [surviving (set still-missing)
                     refused (vec (filter (fn [{:keys [effect fallback]}]
                                            (and fallback (contains? surviving effect)))
                                          classified))
                     downgraded (vec (filter :derive classified))]
                 (if (seq refused)
                   (let [reason (if (some #(vector? (:fallback %)) refused)
                                  :derivation-unauthorized
                                  :effect-unsupported)]
                     (refuse source :features reason
                             {:effects (mapv :effect refused)
                              :default (get fallback :default fallback-default)}))
                   {:status :approximate
                    :effects effects
                    :downgrade downgraded
                    :diagnostic (diagnostic :sink-coverage source [profile-key :features]
                                            :features :effect-downgraded
                                            {:effects (mapv :effect downgraded)
                                             :derivations (mapv :derive downgraded)})}))))))))))


(def gui-semantic-definitions
  "Canonical bundle of Layer 1 GUI semantic definitions (v11 §3.1, D3).
   Pure data, verified free of §2.2 excluded implementation keys."
  {:blends blend-functions
   :working-spaces working-color-spaces
   :blur blur-semantics
   :shadows shadow-semantics
   :styled-runs styled-run-semantics
   :rounded-shape rounded-shape-semantics
   :isolation {:mandatory-cannot-be-disabled? true}
   :fallback-default fallback-default})
