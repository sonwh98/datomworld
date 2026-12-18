(ns dao.postgraphics.profile-test
  "dao.postgraphics.profile against v11 §2.1.1, §2.2 and dao.nao.wgpu.md §7.

   Gate rows (dao.postgraphics.v11.md:520-521): install a new profile without
   core edits; every §2.2 leak rejected at the schema boundary; and the shape
   contract agreeing clause for clause with Layer 3's validator of the same
   profile shape."
  (:require [clojure.edn :as edn]
            [clojure.test :refer [are deftest is testing]]
            [dao.host.bytes :as bytes]
            [dao.jing :as jing]
            [dao.postgraphics.profile :as profile]
            #?(:cljd ["dart:io" :as dart-io])))


(def fixture-root
  "Repository-relative root of the v11 semantic fixtures. The three test
   lanes run with the repository root as their working directory."
  "test/fixtures/postgraphics/v11/")


(defn read-fixture
  "Fixture path (relative to fixture-root) as EDN data."
  [path]
  (edn/read-string
    #?(:clj (slurp (str fixture-root path))
       :cljs (.readFileSync (js/require "fs") (str fixture-root path) "utf8")
       :cljd (.readAsStringSync (dart-io/File. (str fixture-root path))))))


(defn refusal-of
  "The error thunk throws, or nil when it answers. Returns the error itself:
   read `ex-message` / `ex-data` at the call site."
  [thunk]
  (try
    (thunk)
    nil
    (catch #?(:cljd Object :clj Throwable :cljs :default) e
      e)))


(defn- hex-digit
  [n]
  (nth "0123456789abcdef" n))


(defn bytes-hex
  "Lowercase hex of host bytes (byte[], Uint8Array, Uint8List)."
  [bs]
  (let [n (bytes/length bs)]
    (apply str (map (fn [i]
                      (let [b #?(:clj (bit-and 0xff (bytes/get bs i))
                                 :default (bytes/get bs i))]
                        (str (hex-digit (quot b 16))
                             (hex-digit (rem b 16)))))
                    (range n)))))


(def fixture-aliases
  "The alias each profile fixture is installed under in fixture closures."
  {"base" :hash/base
   "scene" :profile/scene
   "menu" :profile/menu
   "contrast" :profile/contrast})


(defn fixture-profile
  [name]
  (read-fixture (str "profile/" name ".edn")))


(defn fixture-registry
  "A registry of the named fixture profiles, each under its alias."
  [& names]
  (into {} (map (fn [n] [(get fixture-aliases n) {:manifest (fixture-profile n)}]) names)))


(defn reasons-of
  [manifest]
  (vec (distinct (mapv :reason (profile/validate manifest)))))


;; -----------------------------------------------------------------------------
;; The shared shape contract
;; -----------------------------------------------------------------------------


(defn- layer3-address?
  [x]
  (qualified-keyword? x))


(defn- layer3-qualified-set?
  [x]
  (and (set? x) (every? qualified-keyword? x)))


(defn- layer3-map-of?
  [key? value? x]
  (and (map? x) (every? (fn [[k v]] (and (key? k) (value? v))) x)))


(defn- layer3-shape-valid?
  "Verbatim port of `dao.nao.wgpu.schema/valid-semantic-profile?` as read in
   the Wave B custody worktree (schema.cljc:748-783, uncommitted Wave B
   snapshot at 81c9a588): the Layer 3 validator of the same profile shape.
   Copied, never required: Wave A owns no path that reaches dao.nao.wgpu, and
   the dependency arrow never points from Layer 1 to Layer 3."
  [manifest]
  (let [{:keys [version requires default-color-space capabilities limits features models contributors fallback]}
        (:dao.postgraphics/profile manifest)]
    (and (= 1 version) (vector? requires) (every? layer3-address? requires) (apply distinct? requires)
         (keyword? default-color-space) (layer3-qualified-set? capabilities)
         (layer3-map-of? keyword? #(and (integer? %) (<= 1 % 9007199254740991)) limits)
         (layer3-map-of? qualified-keyword? #{:required :optional} features)
         (layer3-map-of? qualified-keyword? layer3-address? models)
         (vector? contributors)
         (every? (fn [{:keys [domain schema module exports]}]
                   (and (keyword? domain) (layer3-address? schema) (layer3-address? module)
                        (layer3-map-of? keyword? qualified-keyword? exports)))
                 contributors)
         (= :refuse (:default fallback))
         (layer3-map-of? qualified-keyword?
                         #(or (= :refuse %)
                              (and (vector? %) (= 2 (count %)) (= :derive (first %))
                                   (layer3-address? (second %))))
                         (dissoc fallback :default)))))


(defn- layer3-clause-throws?
  "True when the ported predicate cannot answer: its `(apply distinct?
   requires)` clause has no zero-argument arity, and an empty `:requires`
   reaches it whenever every clause before it passed."
  [manifest]
  (let [p (profile/of manifest)]
    (and (= 1 (:version p))
         (vector? (:requires p))
         (every? qualified-keyword? (:requires p))
         (empty? (:requires p)))))


(defn- layer3-answer
  "What the Layer 3 predicate answers once its distinct? clause is given the
   empty arity it lacks: true, since an empty vector has no duplicates."
  [manifest]
  (if (layer3-clause-throws? manifest)
    true
    (layer3-shape-valid? manifest)))


(defn- vary
  "Fixture profile name with (f profile args...) applied to its inner
   profile."
  [name f & args]
  (apply update (fixture-profile name) profile/profile-key f args))


(def contributor-with-empty-exports
  {:domain :x :schema :a/b :module :c/d :exports {}})


(defn- battery
  "[id manifest shape-valid?] over the §2.1.1 example and one or more
   mutations per shape clause. Every member carries only the nine profile
   fields, so for this battery `validate` is empty exactly when the shape is
   valid."
  []
  [[:scene (fixture-profile "scene") true]
   [:base (fixture-profile "base") true]
   [:menu (fixture-profile "menu") true]
   [:contrast (fixture-profile "contrast") true]
   [:color-space-unqualified (vary "scene" assoc :default-color-space :srgb) true]
   [:capabilities-empty (vary "scene" assoc :capabilities #{}) true]
   [:limits-empty (vary "scene" assoc :limits {}) true]
   [:features-empty (vary "scene" assoc :features {}) true]
   [:models-empty (vary "scene" assoc :models {}) true]
   [:contributors-empty (vary "scene" assoc :contributors []) true]
   [:contributor-empty-exports (vary "scene" update :contributors conj contributor-with-empty-exports) true]
   [:fallback-feature-refuse (vary "scene" assoc-in [:fallback :material/coat] :refuse) true]
   [:contributor-lower-export (vary "scene" assoc-in [:contributors 0 :exports :lower] :scene/segments) true]
   [:version-0 (vary "scene" assoc :version 0) false]
   [:version-2 (vary "scene" assoc :version 2) false]
   [:version-text (vary "scene" assoc :version "1") false]
   [:version-nil (vary "scene" assoc :version nil) false]
   [:requires-set (vary "scene" assoc :requires #{:hash/base}) false]
   [:requires-unqualified (vary "scene" assoc :requires [:base]) false]
   [:requires-duplicate (vary "scene" assoc :requires [:hash/base :hash/base]) false]
   [:requires-nil (vary "scene" assoc :requires nil) false]
   [:color-space-text (vary "scene" assoc :default-color-space "linear-srgb") false]
   [:color-space-nil (vary "scene" assoc :default-color-space nil) false]
   [:capabilities-vector (vary "scene" assoc :capabilities [:scene/multilayer-pbr]) false]
   [:capabilities-unqualified (vary "scene" assoc :capabilities #{:multilayer-pbr}) false]
   [:capabilities-nil (vary "scene" assoc :capabilities nil) false]
   [:limits-nil (vary "scene" assoc :limits nil) false]
   [:limits-zero (vary "scene" assoc :limits {:nodes 0}) false]
   [:limits-negative (vary "scene" assoc :limits {:nodes -1}) false]
   [:limits-fraction (vary "scene" assoc :limits {:nodes 1.5}) false]
   [:limits-above-safe (vary "scene" assoc :limits {:nodes 9007199254740992}) false]
   [:limits-text (vary "scene" assoc :limits {:nodes "10"}) false]
   [:limits-key-text (vary "scene" assoc :limits {"nodes" 10}) false]
   [:features-nil (vary "scene" assoc :features nil) false]
   [:features-level (vary "scene" assoc :features {:scene/skin :preferred}) false]
   [:features-key-unqualified (vary "scene" assoc :features {:skin :optional}) false]
   [:features-value-text (vary "scene" assoc :features {:scene/skin "required"}) false]
   [:models-nil (vary "scene" assoc :models nil) false]
   [:models-key-unqualified (vary "scene" assoc :models {:pbr :hash/pbr}) false]
   [:models-value-text (vary "scene" assoc :models {:material/pbr "pbr"}) false]
   [:models-value-unqualified (vary "scene" assoc :models {:material/pbr :pbr}) false]
   [:contributors-nil (vary "scene" assoc :contributors nil) false]
   [:contributors-map (vary "scene" assoc :contributors {}) false]
   [:contributor-not-map (vary "scene" assoc :contributors [[]]) false]
   [:contributor-domain-text (vary "scene" assoc-in [:contributors 0 :domain] "scene") false]
   [:contributor-schema-text (vary "scene" assoc-in [:contributors 0 :schema] "s") false]
   [:contributor-module-missing (vary "scene" update-in [:contributors 0] dissoc :module) false]
   [:contributor-export-role-text (vary "scene" assoc-in [:contributors 0 :exports] {"v" :a/b}) false]
   [:contributor-export-name-text (vary "scene" assoc-in [:contributors 0 :exports] {:v "name"}) false]
   [:fallback-nil (vary "scene" assoc :fallback nil) false]
   [:fallback-no-default (vary "scene" assoc :fallback {}) false]
   [:fallback-default-derive (vary "scene" assoc :fallback {:default :derive}) false]
   [:fallback-derive-arity (vary "scene" assoc-in [:fallback :material/coat] [:derive]) false]
   [:fallback-derive-extra (vary "scene" assoc-in [:fallback :material/coat] [:derive :hash/x :extra]) false]
   [:fallback-approximate (vary "scene" assoc-in [:fallback :material/coat] [:approximate :hash/x]) false]
   [:fallback-key-unqualified (vary "scene" assoc-in [:fallback :coat] [:derive :hash/x]) false]
   [:fallback-value-text (vary "scene" assoc-in [:fallback :material/coat] "refuse") false]
   [:field-missing (vary "scene" dissoc :models) false]
   [:manifest-without-profile {::not-a-profile 1} false]
   [:manifest-not-a-profile [:dao.postgraphics/profile {:version 1}] false]])


(deftest fixture-profiles-have-the-portable-shape
  (doseq [[name alias] fixture-aliases]
    (let [manifest (fixture-profile name)]
      (testing (str name " under " alias)
        (is (true? (layer3-answer manifest)) "the Layer 3 shape, empty arity supplied")
        (is (true? (profile/shape-valid? manifest)))
        (is (= [] (profile/validate manifest)))))))


(deftest shape-agrees-with-the-layer3-validator-clause-for-clause
  (doseq [[id manifest expected] (battery)]
    (testing (str id)
      (is (= expected (if (layer3-clause-throws? manifest)
                        true
                        (layer3-shape-valid? manifest)))
          "the ported Layer 3 predicate, or the one member its arity cannot answer")
      (is (= expected (profile/shape-valid? manifest)) "dao.postgraphics.profile")
      (is (= expected (empty? (profile/validate manifest)))
          "validate is empty exactly when valid"))))


(deftest empty-requires-is-valid-here-and-throws-in-the-layer3-snapshot
  (let [base (fixture-profile "base")]
    (is (layer3-clause-throws? base))
    #?(:cljs (is (boolean? (layer3-shape-valid? base))
                 "on JS, (apply distinct? []) does not enforce 1-arity and returns a boolean")
       :default (is (some? (refusal-of (fn [] (layer3-shape-valid? base))))
                    "the Layer 3 snapshot throws ArityException on an allowed empty vector"))
    (is (nil? (refusal-of (fn [] (profile/shape-valid? base)))))
    (is (true? (layer3-answer base)))
    (is (true? (profile/shape-valid? base)))
    (is (= [] (profile/validate base)))))


(deftest only-the-empty-requires-member-reaches-the-zero-arity-clause
  (is (= [:base] (vec (for [[id manifest _] (battery) :when (layer3-clause-throws? manifest)] id)))))


(deftest layer3-answer-agrees-with-layer1-on-the-whole-battery
  (doseq [[id manifest _] (battery)]
    (is (= (layer3-answer manifest) (profile/shape-valid? manifest)) (str id))))


;; -----------------------------------------------------------------------------
;; Diagnostics
;; -----------------------------------------------------------------------------


(deftest diagnostics-carry-the-six-admission-fields
  (let [manifest (vary "scene" assoc :version 7)
        [d :as all] (profile/validate manifest)]
    (is (= 1 (count all)))
    (is (profile/diagnostic? d))
    (is (= {:stage :structural
            :source profile/profile-key
            :node-path [:dao.postgraphics/profile :version]
            :requirement :version
            :reason :version-unsupported
            :evidence {:value 7}}
           (dissoc d :dao.postgraphics/diagnostic)))))


(deftest validate-reports-every-failed-clause
  (are [reason manifest] (some #{reason} (reasons-of manifest))
    :field-required (vary "scene" dissoc :models)
    :version-unsupported (vary "scene" assoc :version 0)
    :vector-required (vary "scene" assoc :requires #{})
    :address-required (vary "scene" assoc :requires [:base])
    :requires-duplicate (vary "scene" assoc :requires [:hash/base :hash/base])
    :color-space-required (vary "scene" assoc :default-color-space "srgb")
    :set-required (vary "scene" assoc :capabilities [:a])
    :map-required (vary "scene" assoc :limits nil)
    :limit-required (vary "scene" assoc :limits {:nodes 0})
    :limit-key-required (vary "scene" assoc :limits {"nodes" 1})
    :qualified-keyword-required (vary "scene" assoc :features {:skin :optional})
    :feature-level-invalid (vary "scene" assoc :features {:scene/skin :maybe})
    :address-required (vary "scene" assoc :models {:material/pbr "pbr"})
    :contributor-required (vary "scene" assoc :contributors [[]])
    :contributor-field-required (vary "scene" update-in [:contributors 0] dissoc :module)
    :contributor-field-unknown (vary "scene" update-in [:contributors 0] assoc :extra 1)
    :fallback-default (vary "scene" assoc :fallback {})
    :fallback-invalid (vary "scene" assoc-in [:fallback :material/coat] [:derive])))


(deftest a-diagnostic-points-at-the-offending-entry
  (let [manifest (vary "scene" assoc :limits {:nodes 10 :depth 0})
        d (first (profile/validate manifest))]
    (is (= [:dao.postgraphics/profile :limits :depth] (:node-path d)))
    (is (= :depth (:requirement d)))
    (is (= 0 (get-in d [:evidence :value])))))


(deftest validate-is-stricter-than-the-shared-shape-in-two-named-ways
  (testing "the schema is closed: a field outside the nine is unknown"
    (let [manifest (vary "scene" assoc :units :dp)]
      (is (true? (layer3-answer manifest)) "the shared shape contract has no closed-schema clause")
      (is (true? (profile/shape-valid? manifest)))
      (is (= [:unknown-field] (reasons-of manifest)))))
  (testing "a contributor descriptor is closed too"
    (let [manifest (vary "scene" update-in [:contributors 0] assoc :extra 1)]
      (is (true? (layer3-answer manifest)) "an extra contributor key passes the shared shape")
      (is (= [:contributor-field-unknown] (reasons-of manifest)))))
  (testing "the negative contract applies to a profile like to any Layer 1 value"
    (let [manifest (vary "scene" assoc :default-color-space :platform-view)]
      (is (true? (layer3-answer manifest)))
      (is (= [:excluded-key] (reasons-of manifest))))))


;; -----------------------------------------------------------------------------
;; Negative contract (v11 §2.2)
;; -----------------------------------------------------------------------------


(deftest every-excluded-key-is-refused-at-the-schema-boundary
  (doseq [[k owner] profile/excluded-keys]
    (testing (str k " as a profile field")
      (let [manifest (vary "scene" assoc k 1)
            [d] (filter #(= :excluded-key (:reason %)) (profile/validate manifest))]
        (is (some? d) (str k " was not refused"))
        (is (= [:dao.postgraphics/profile k] (:node-path d)))
        (is (= {:key k :owner owner} (:evidence d)))))
    (testing (str k " nested inside a field")
      (let [manifest (vary "scene" update :limits assoc k 1)
            [d] (filter #(= :excluded-key (:reason %)) (profile/validate manifest))]
        (is (some? d) (str k " nested was not refused"))
        (is (= [:dao.postgraphics/profile :limits k] (:node-path d)))
        (is (= owner (get-in d [:evidence :owner])))))))


(deftest excluded-keys-are-the-negative-contract-table
  (is (= 46 (count profile/excluded-keys)))
  (doseq [k [:atlas/width :atlas/height :atlas/ascent :atlas/em-size :atlas/line-height
             :atlas/fallback :atlas/glyphs :atlas/texture :atlas/id :atlas/generation
             :atlas/expected-revision]]
    (is (= :text-realization (get profile/excluded-keys k))))
  (is (= #{:layout-2-post :lighting-enable :tonemap-reinhard-r1 :rgba16f :msdf-glyph
           :ssao-r1 :stencil-clip :sample-count :write-texture-region :rgba32f
           :platform-view :taa-resolve-r1 :depth-write :lru-eviction :instanced-2d
           :transform-mode}
         (into #{} (remove qualified-keyword? (keys profile/excluded-keys))))
      "the keys v10 spells unqualified, as §2.2 spells them")
  (is (every? keyword? (vals profile/excluded-keys)))
  (is (not (some #(contains? profile/excluded-keys %) profile/fields))
      "no excluded key is also a profile field")
  (is (nil? (some profile/excluded-keys (keys (fixture-profile "scene"))))
      "no excluded key is also a profile manifest key"))


(deftest excluded-values-and-tagged-forms-are-refused-wherever-they-are-values
  (doseq [[v owner] profile/excluded-values]
    (let [manifest (vary "scene" assoc :default-color-space v)
          [d] (filter #(= :excluded-key (:reason %)) (profile/validate manifest))]
      (is (true? (layer3-answer manifest))
          "the shape contract accepts any color-space keyword: only the scan refuses")
      (is (some? d))
      (is (= [:dao.postgraphics/profile :default-color-space] (:node-path d)))
      (is (= {:key v :owner owner} (:evidence d)))))
  (let [manifest (vary "scene" assoc :models {:material/look [:atlas 7 2]})]
    (is (some #{:excluded-key} (reasons-of manifest)))
    (is (some #{:address-required} (reasons-of manifest)))))


(deftest scan-negative-finds-leaks-in-nested-extension-payloads
  (let [node {:id :card
              :op/kind :ui/group
              :extension {:payload {:font/atlas {:atlas/kind :msdf
                                                 :texture [:atlas :ui 3]}}}
              :children [{:id :op
                          :op/kind :target/push
                          :op/meta (with-meta {:node-id :save} {:target/load :clear})}]}
        found (profile/scan-negative node)]
    (is (= #{[[:extension :payload :font/atlas :atlas/kind] :atlas/kind :text-realization]
             [[:extension :payload :font/atlas :texture] :atlas :text-realization]
             [[:children 0 :op/kind] :target/push :custodian-attachment-plan]
             [[:children 0 :op/meta :meta :target/load] :target/load :custodian-revision-ledger]}
           (set (map (juxt :path :key :owner) found)))
        "found: (pr-str found)")
    (is (= 4 (count found))))
  (is (= [] (profile/scan-negative {:op/kind :ui/group
                                    :transform [:translate 36 24]
                                    :m :stage
                                    :color [0.1 0.2 0.5 0.8]}))))


(deftest scan-negative-refuses-local-under-an-unrelated-key
  (is (= [{:path [:m] :key :local :owner :geometry-and-batching-planner}]
         (profile/scan-negative {:op/kind :ui/group :m :local}))))


(deftest validate-refuses-excluded-keys-in-the-manifest-envelope
  (let [manifest (assoc (fixture-profile "scene") :wgpu/unsupported true)
        [diagnostic :as diagnostics] (profile/validate manifest)]
    (is (= 1 (count diagnostics)))
    (is (= :negative-contract (:requirement diagnostic)))
    (is (= :excluded-key (:reason diagnostic)))
    (is (= [:wgpu/unsupported] (:node-path diagnostic)))))


(deftest scan-negative-leaves-reader-position-metadata-alone
  (is (= [] (profile/scan-negative (with-meta {:a 1} {:line 3 :column 2}))))
  (is (= [] (profile/scan-negative (read-fixture "profile/scene.edn"))))
  (is (= [[:meta :camera3d/jitter]]
         (mapv :path (profile/scan-negative (with-meta {:a 1} {:line 3 :camera3d/jitter [1 2]}))))))


;; -----------------------------------------------------------------------------
;; Install without core edits
;; -----------------------------------------------------------------------------


(def chart-profile
  "A namespace core has never heard of: a new capability, a new domain."
  (-> (fixture-profile "base")
      (assoc-in [profile/profile-key :capabilities] #{:chart/live})
      (assoc-in [profile/profile-key :contributors]
                [{:domain :chart :schema :chart/schema :module :chart/module
                  :exports {:observe :chart/facts}}])))


(deftest install-adds-a-new-profile-without-core-edits
  (let [binding {:observe (fn [_] [])}
        catalog (-> {}
                    (profile/install :hash/base (fixture-profile "base") nil)
                    (profile/install :profile/chart chart-profile binding))]
    (is (map? catalog))
    (is (= #{:hash/base :profile/chart} (set (keys catalog))))
    (is (identical? binding (get-in catalog [:profile/chart :binding])))
    (is (true? (profile/shape-valid? (get-in catalog [:profile/chart :manifest]))))
    (is (= :resolved (:status (profile/resolve-profile (get-in catalog [:profile/chart :manifest])
                                                       catalog))))))


(deftest install-is-identical-on-reinstall-and-refuses-a-conflict
  (let [base (fixture-profile "base")
        once (profile/install {} :hash/base base nil)]
    (is (identical? once (profile/install once :hash/base base nil)))
    (let [refusal (profile/install once :hash/base (fixture-profile "scene") nil)]
      (is (= :refused (:status refusal)))
      (is (= :dao.postgraphics/profile-conflict (:reason refusal)))
      (is (= :hash/base (:address refusal)))
      (is (= base (get-in refusal [:evidence :installed]))))))


(deftest install-refuses-an-invalid-manifest-and-a-mismatched-address
  (let [refusal (profile/install {} :profile/x (vary "scene" assoc :version 2) nil)]
    (is (= :dao.postgraphics/profile-invalid (:reason refusal)))
    (is (some #{:version-unsupported} (mapv :reason (:diagnostics refusal)))))
  (let [scene (fixture-profile "scene")
        address (profile/manifest-address scene)
        refusal (profile/install {} address (fixture-profile "base") nil)]
    (is (true? (profile/segment-address? address)))
    (is (string? (namespace address)))
    (is (= :dao.postgraphics/address-mismatch (:reason refusal)))
    (is (= address (:address refusal)))
    (is (= (profile/manifest-address (fixture-profile "base")) (get-in refusal [:evidence :actual])))
    (is (map? (profile/install {} address scene nil)))))


(deftest an-address-names-the-whole-manifest
  (let [scene (fixture-profile "scene")
        address (profile/manifest-address scene)]
    (is (= address (profile/manifest-address (read-fixture "profile/scene.edn"))))
    (is (not= address (profile/manifest-address (vary "scene" update-in [:limits :nodes] inc))))
    (is (not= address (profile/manifest-address (vary "scene" assoc-in [:fallback :material/coat] :refuse))))
    (is (= address (jing/segment-key scene)))
    (is (= :blake3 (jing/segment-algorithm address)))))


;; -----------------------------------------------------------------------------
;; Resolution
;; -----------------------------------------------------------------------------


(deftest resolve-merges-the-closure-dependencies-first
  (let [{:keys [status view closure]} (profile/resolve-profile (fixture-profile "scene")
                                                               (fixture-registry "base"))]
    (is (= :resolved status))
    (is (= [:hash/base] closure))
    (is (= {:nodes 100000 :loop-bound 64} (:limits view)))
    (is (= #{:scene/multilayer-pbr} (:capabilities view)))
    (is (= {:material/coat :optional :scene/skin :required} (:features view)))
    (is (= {:material/metallic-roughness :hash/pbr :material/velvet :hash/velvet} (:models view)))
    (is (= {:default :refuse :material/coat [:derive :hash/no-coat]} (:fallback view)))
    (is (= #{:hash/no-coat} (:derivations view)))
    (is (= :linear-srgb (:default-color-space view)))
    (is (= [:scene] (mapv :domain (:contributors view))))))


(defn- base-requiring
  "A fixture profile built on base.edn that requires aliases and carries
   limits and capabilities."
  [aliases limits capabilities]
  (-> (fixture-profile "base")
      (assoc-in [profile/profile-key :requires] aliases)
      (assoc-in [profile/profile-key :limits] limits)
      (assoc-in [profile/profile-key :capabilities] capabilities)))


(deftest resolve-intersects-limits-and-unites-capabilities-over-a-closed-closure
  (let [deep (base-requiring [:hash/base] {:nodes 200000 :depth 8} #{:ui/clip})
        wide (base-requiring [:hash/base :hash/deep] {:nodes 50000 :depth 16} #{:ui/blend})
        registry (assoc (fixture-registry "base") :hash/deep {:manifest deep})
        {:keys [status closure view]} (profile/resolve-profile wide registry)]
    (is (= :resolved status))
    (is (= [:hash/base :hash/deep] closure))
    (is (= {:nodes 50000 :depth 8} (:limits view)))
    (is (= #{:ui/clip :ui/blend} (:capabilities view)))))


(deftest resolve-refuses-a-requirement-left-out-of-the-callers-requires
  (let [deep (base-requiring [:hash/base] {} #{})
        wide (base-requiring [:hash/deep] {} #{})
        registry (assoc (fixture-registry "base") :hash/deep {:manifest deep})
        {d :diagnostic :keys [status]} (profile/resolve-profile wide registry)]
    (is (= :refused status))
    (is (= :requirement-not-closed (:reason d)))
    (is (= :hash/deep (:source d)))
    (is (= {:omitted [:hash/base]} (:evidence d)))))


(deftest resolve-refuses-an-unresolved-requirement
  (let [{:keys [status diagnostics]} (profile/resolve-profile (fixture-profile "scene") {})]
    (is (= :refused status))
    (is (= [:requirement-unresolved] (mapv :reason diagnostics)))
    (is (= :hash/base (get-in diagnostics [0 :evidence :address])))))


(deftest resolve-refuses-a-segment-address-that-does-not-verify
  (let [address (profile/manifest-address (fixture-profile "base"))
        scene (vary "scene" assoc :requires [address])
        registry {address {:manifest (fixture-profile "contrast")}}
        {d :diagnostic :keys [status]} (profile/resolve-profile scene registry)]
    (is (= :refused status))
    (is (= :hash-mismatch (:reason d)))
    (is (= address (get-in d [:evidence :address])))
    (is (= (profile/manifest-address (fixture-profile "contrast")) (get-in d [:evidence :actual])))
    (is (= :resolved (:status (profile/resolve-profile scene (assoc registry address
                                                                    {:manifest (fixture-profile "base")})))))))


(deftest resolve-rejects-a-requires-cycle
  (let [a (vary "base" assoc :requires [:profile/b :profile/a])
        b (vary "base" assoc :requires [:profile/a :profile/b])
        {d :diagnostic :keys [status]} (profile/resolve-profile a {:profile/a {:manifest a}
                                                                   :profile/b {:manifest b}})]
    (is (= :refused status))
    (is (= :requires-cycle (:reason d)))
    (is (= [:profile/a :profile/b :profile/a] (get-in d [:evidence :chain]))))
  (let [a (vary "base" assoc :requires [:profile/a])
        {d :diagnostic :keys [status]} (profile/resolve-profile a {:profile/a {:manifest a}})]
    (is (= :refused status))
    (is (= :requires-cycle (:reason d)))
    (is (= [:profile/a :profile/a] (get-in d [:evidence :chain])))))


(deftest resolve-keeps-the-lowering-role-out-of-the-semantic-profile
  (let [manifest (vary "scene" assoc-in [:contributors 0 :exports :lower] :scene/segments)
        {d :diagnostic :keys [status]} (profile/resolve-profile manifest (fixture-registry "base"))]
    (is (true? (profile/shape-valid? manifest)) "shape-valid in both layers")
    (is (= :refused status))
    (is (= :non-semantic-export (:reason d)))
    (is (= [:dao.postgraphics/profile :contributors 0 :exports] (:node-path d)))
    (is (= :lower (get-in d [:evidence :role])))))


(deftest resolve-refuses-conflicting-bindings-unless-selected
  (let [coat (-> (fixture-profile "base")
                 (assoc-in [profile/profile-key :features] {:material/coat :required})
                 (assoc-in [profile/profile-key :models] {:material/velvet :hash/velvet-v2})
                 (assoc-in [profile/profile-key :default-color-space] :display-p3)
                 (assoc-in [profile/profile-key :contributors]
                           [{:domain :scene :schema :hash/scene-schema
                             :module :hash/other-module :exports {:validate :scene/check}}]))
        scene (vary "scene" update :requires conj :profile/coat)
        registry (assoc (fixture-registry "base") :profile/coat {:manifest coat})
        {d :diagnostic :keys [status diagnostics]} (profile/resolve-profile scene registry)
        select {[:features :material/coat] :optional
                [:models :material/velvet] :hash/velvet
                [:contributors :scene] (get-in coat [profile/profile-key :contributors 0])
                [:default-color-space :default-color-space] :linear-srgb}]
    (is (= :refused status))
    (is (every? #(= :conflicting-binding (:reason %)) diagnostics))
    (is (= #{[:features :material/coat]
             [:models :material/velvet]
             [:contributors :scene]
             [:default-color-space :default-color-space]}
           (set (map (fn [d] (vec (rest (:node-path d)))) diagnostics)))
        "each disagreement names the fact it is about")
    (is (= {:kind :features :values [:required :optional]} (:evidence d))
        "candidates in closure order: dependencies first")
    (testing "a selection must be one of the candidates"
      (let [bad (profile/resolve-profile scene registry
                                         {:select (assoc select [:features :material/coat] :maybe)})]
        (is (= :refused (:status bad)))
        (is (= 1 (count (:diagnostics bad))))
        (is (= :maybe (get-in bad [:diagnostics 0 :evidence :chosen])))))
    (testing "explicit selections resolve the closure"
      (let [{:keys [status view]} (profile/resolve-profile scene registry {:select select})]
        (is (= :resolved status))
        (is (= :optional (get-in view [:features :material/coat])))
        (is (= :hash/velvet (get-in view [:models :material/velvet])))
        (is (= :linear-srgb (:default-color-space view)))
        (is (= [:scene] (mapv :domain (:contributors view))))))))


;; -----------------------------------------------------------------------------
;; Coverage against sink evidence
;; -----------------------------------------------------------------------------


(defn- scene-view
  []
  (:view (profile/resolve-profile (fixture-profile "scene") (fixture-registry "base"))))


(deftest coverage-intersects-feature-gates-and-limits-with-sink-evidence
  (let [sink {:sink :display/a :features #{:material/coat :scene/skin}
              :limits {:nodes 60000 :depth 4}}
        {:keys [status limits]} (profile/coverage (scene-view) sink)]
    (is (= :covered status))
    (is (= {:nodes 60000 :loop-bound 64 :depth 4} limits))))


(deftest coverage-fails-a-missing-required-feature
  (let [{:keys [status diagnostic]} (profile/coverage (scene-view)
                                                      {:sink :display/a :features #{:material/coat}})]
    (is (= :refused status))
    (is (= :missing-required-support (:reason diagnostic)))
    (is (= :sink-coverage (:stage diagnostic)))
    (is (= :display/a (:source diagnostic)))
    (is (= {:features [:scene/skin]} (:evidence diagnostic)))))


(deftest coverage-downgrades-an-optional-feature-only-through-an-authorized-derivation
  (testing "an unauthorized derivation refuses"
    (let [refused (profile/coverage (scene-view) {:sink :display/a :features #{:scene/skin}})]
      (is (= :refused (:status refused)))
      (is (= :derivation-unauthorized (:reason (:diagnostic refused))))))
  (testing "an authorized derivation approximates, with a diagnostic"
    (let [{:keys [status downgrade diagnostic]}
          (profile/coverage (scene-view) {:sink :display/a :features #{:scene/skin}
                                          :derivations #{:hash/no-coat}})]
      (is (= :approximate status))
      (is (= [{:feature :material/coat :derive :hash/no-coat}] downgrade))
      (is (= :optional-downgraded (:reason diagnostic)))
      (is (= :sink-coverage (:stage diagnostic)))
      (is (= :display/a (:source diagnostic)))))
  (testing "a plain :refuse fallback refuses even when some derivation is authorized"
    (let [view (assoc-in (scene-view) [:fallback :material/coat] :refuse)
          refused (profile/coverage view {:sink :display/a :features #{:scene/skin}
                                          :derivations #{:hash/no-coat}})]
      (is (= :refused (:status refused)))
      (is (= :optional-feature-unavailable (:reason (:diagnostic refused)))))))


(deftest coverage-refuses-an-output-space-the-sink-cannot-produce
  (let [sink {:sink :export/srgb :features #{:material/coat :scene/skin}
              :output-spaces #{:srgb}}
        refused (profile/coverage (scene-view) sink)]
    (is (= :refused (:status refused)))
    (is (= :output-space-unsupported (:reason (:diagnostic refused))))
    (is (= :linear-srgb (get-in refused [:diagnostic :evidence :requested]))))
  (is (= :covered (:status (profile/coverage (scene-view)
                                             {:sink :display/a
                                              :features #{:material/coat :scene/skin}
                                              :output-spaces #{:linear-srgb}})))))
