(ns yang.postgraphics.software
  "Software coverage gate, per-pixel UAST visual shader evaluation, linear-light
   compositing, and dual-profile CPU dispatch (docs/design/yang.postgraphics.wgsl.md
   §5.2, §6.4, §7, §9, §10 wgsl-4).

   Preserves the whole-frame coverage gate `project` unchanged while adding:
   - `:profile/visual` per-pixel evaluation (`evaluate-visual-pixel`),
     multi-layer linear-light surface rendering (`render-visual-surface`),
     and visual compute evaluation (`evaluate-visual-compute`) backed by
     locally re-admitted `dao.postgraphics.uast` graphs and neutral pure-math
     helpers in `yang.postgraphics.shade`.
   - `:profile/exact-f32` exact binary32 simulation (`run-exact-simulation`,
     `select-compute-backend`, `dispatch-compute`) routed exclusively to
     `dao.engine` (`select-backend` + `advect-step-cpu`), never duplicated in
     `uast/evaluate` or `software.cljc`.
   - Pre-flight fail-closed `:derivative-unevaluable` refusal before any
     pixel buffer allocation or frame output.
   - Two-stage software derivation provenance (`uast/target-lowering-record`
     with `:backend :software` and NO `:wgsl-hash`)."
  (:require [dao.engine :as engine]
            [dao.host.integer :as integer]
            [dao.postgraphics.uast :as uast]
            [dao.postgraphics.world :as world]
            [yang.postgraphics.shade :as shade]))


;; =============================================================================
;; Whole-Frame Coverage Gate (Backwards-Compatible Public API)
;; =============================================================================

(defn- covered?
  [{:keys [node unsupported]} {:keys [kinds effects shaped-runs]}]
  (and (not unsupported) (contains? kinds (:op/kind node))
       (every? #(or (not (contains? node %)) (contains? effects %))
               [:mask :opacity :backdrop :shadow :outline :stroke :blur :blend :clip])
       (case (:op/kind node)
         :ui/group true
         :meta/region true
         :vector/shape (and (contains? kinds (first (:shape node)))
                            (or (vector? (:fill node)) (contains? effects (get-in node [:fill :kind]))))
         :text/paragraph (some? (get shaped-runs (:id node)))
         false)))


(defn project
  [world {:keys [occurrences output-space max-ops] :as context}]
  (let [unsupported (mapv :occurrence (remove #(covered? % context) occurrences))
        ops (filterv #(not (#{:meta/region :ui/group} (get-in % [:node :op/kind]))) occurrences)
        coverage {:unsupported unsupported :output-space output-space :count (count ops)}]
    (if (or (seq unsupported) (empty? ops) (> (count ops) (or max-ops 0))
            (not= output-space (get-in world [:space :color-space] :linear-srgb)))
      {:status :refused :reason :whole-frame-coverage :coverage coverage}
      {:status :ok :coverage coverage
       :paint (mapv (fn [{:keys [node] :as op}]
                      (cond-> op (= :text/paragraph (:op/kind node))
                              (assoc :shaped-run (get-in context [:shaped-runs (:id node)]))))
                    ops)})))


;; =============================================================================
;; Diagnostics, Governance Constants & Bounded Validation
;; =============================================================================

(def visual-profile :profile/visual)
(def exact-profile :profile/exact-f32)


(def default-software-manifest
  (keyword "hash"
           (str "blake3-"
                (world/digest {:manifest :yang.postgraphics.software/visual-v1
                               :version 1}))))


(def ^:private valid-output-transfers #{:linear :srgb-target :srgb-unorm})
(def ^:private valid-alpha-modes #{:premultiplied :straight})
(def ^:private valid-input-realizations #{:linear :hardware-srgb :encoded-srgb-unorm})
(def ^:private valid-texture-wraps #{:clamp :repeat :mirror})
(def ^:private valid-texture-filters #{:linear :nearest})
(def ^:private supported-rgba8-formats #{:rgba8unorm :rgba8unorm-srgb})
(def ^:private allowed-admitted-key-keys #{:graph :stage :uniformity :constants})


(def ^:private allowed-graph-keys
  #{:stage :inputs :outputs :bodies :fields :textures :constants :functions})


(def ^:private governance-opt-keys
  [:limits :approved :manifest :policy :parent :source-derivation :lowering
   :frontend :entry :features :profile])


(def ^:private max-data-depth 104)
(def ^:private max-data-nodes 32768)
(def ^:private max-surface-pixels 1048576)
(def ^:private max-texture-pixels 16777216)


(defn- diag
  ([code path message]
   {:code code :path path :message message})
  ([code path message detail]
   (cond-> {:code code :path path :message message}
     (some? detail) (assoc :detail detail))))


(defn- refuse
  ([reason path message]
   {:status :refused
    :reason reason
    :diagnostics [(diag reason path message)]})
  ([reason path message extra]
   (merge {:status :refused
           :reason reason
           :diagnostics [(diag reason path message)]}
          extra)))


(defn- plain-map?
  [x]
  (and (map? x) (not (sorted? x))))


(defn- lower-hex64?
  [s]
  (and (string? s)
       (= 64 (count s))
       (every? #(contains? #{"0" "1" "2" "3" "4" "5" "6" "7"
                             "8" "9" "a" "b" "c" "d" "e" "f"}
                           (subs s % (inc %)))
               (range 64))))


(defn- hash-digest-keyword?
  [x]
  (or (world/content-address? x)
      (and (qualified-keyword? x)
           (= "hash" (namespace x))
           (let [n (name x)]
             (and (= 71 (count n))
                  (let [prefix (subs n 0 7)]
                    (or (= "blake3-" prefix) (= "sha256-" prefix)))
                  (lower-hex64? (subs n 7)))))))


(defn- policy-digest-for-limits
  [limits]
  (keyword "hash"
           (str "blake3-"
                (world/digest {:policy :dao.postgraphics.uast/local-admission-v1
                               :limits limits}))))


(defn- safe-world-normalize
  [x]
  (try
    (world/normalize x)
    (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) _
      ::invalid)))


(defn- safe-world-address
  [x]
  (try
    (world/address x)
    (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) _
      nil)))


(defn- finite-number?
  "True when `x` is a finite number (rejecting NaN and +/-Infinity) across
   CLJ, CLJS, CLJD, and Jolt."
  [x]
  (and (number? x)
       #?(:jolt (zero? (- (* 1.0 x) (* 1.0 x)))
          :cljd (.-isFinite (double x))
          :clj (Double/isFinite (double x))
          :cljs (js/isFinite x))))


(defn- bounded-value-walk
  [x depth budget reject-nonfinite?]
  (vswap! budget dec)
  (cond
    (neg? @budget) :complexity-budget
    (> depth max-data-depth) :depth-exceeded
    (sorted? x) :sorted-collection
    (and reject-nonfinite? (number? x) (not (finite-number? x))) :nonfinite-number
    (map? x)
    (if (> (count x) @budget)
      :complexity-budget
      (reduce-kv
        (fn [_ k v]
          (if-let [err (or (bounded-value-walk k (inc depth) budget reject-nonfinite?)
                           (bounded-value-walk v (inc depth) budget reject-nonfinite?))]
            (reduced err)
            nil))
        nil
        x))
    (or (vector? x) (set? x) (seq? x))
    (reduce
      (fn [_ elem]
        (if-let [err (bounded-value-walk elem (inc depth) budget reject-nonfinite?)]
          (reduced err)
          nil))
      nil
      x)
    :else nil))


(defn- bounded-value-check
  [x]
  (bounded-value-walk x 0 (volatile! max-data-nodes) false))


(defn- bounded-options-check
  [x]
  (bounded-value-walk x 0 (volatile! max-data-nodes) true))


(defn- untrusted-wgsl-input?
  "True when input is raw WGSL text, raw `yang.wgsl` EDN `[:wgsl/module ...]`,
   or a map smuggling `:wgsl-edn` / `:wgsl` rather than a restricted UAST
   definition."
  [x]
  (or (string? x)
      (and (vector? x) (seq x) (= :wgsl/module (first x)))
      (and (plain-map? x)
           (or (contains? x :wgsl-edn)
               (contains? x :wgsl)))))


(defn- valid-id-value?
  [x]
  (or (keyword? x) (and (string? x) (pos? (count x)))))


(defn- validate-options
  "Bounded shape and type validator for all caller and prepared option maps
   (P2-6), preventing malformed option values like `{:features 42}` from
   escaping as unhandled host exceptions."
  [opts path]
  (cond
    (not (plain-map? opts))
    (refuse :invalid-options path "Options must be a plain map")

    (some? (bounded-options-check opts))
    (refuse :invalid-options path "Options contain nonfinite numbers, unsupported sorted collections, or exceed structural bounds")

    (= exact-profile (:profile opts))
    (refuse :exact-profile-requires-engine (conj path :profile)
            ":profile/exact-f32 must execute exclusively via dao.engine, never through uast/evaluate")

    (and (contains? opts :profile) (some? (:profile opts)) (not= visual-profile (:profile opts)))
    (refuse :unknown-profile (conj path :profile)
            "Unsupported evaluation profile for software visual path"
            {:profile (:profile opts)})

    (and (contains? opts :output-transfer) (some? (:output-transfer opts))
         (not (contains? valid-output-transfers (:output-transfer opts))))
    (refuse :invalid-output-transfer (conj path :output-transfer)
            "Unknown :output-transfer mode")

    (and (contains? opts :alpha-mode) (some? (:alpha-mode opts))
         (not (contains? valid-alpha-modes (:alpha-mode opts))))
    (refuse :invalid-alpha-mode (conj path :alpha-mode)
            "Unknown :alpha-mode")

    (and (contains? opts :features) (some? (:features opts))
         (not (and (set? (:features opts))
                   (every? keyword? (:features opts)))))
    (refuse :invalid-options (conj path :features)
            ":features must be a set of keywords")

    (and (contains? opts :manifest) (some? (:manifest opts))
         (not (valid-id-value? (:manifest opts))))
    (refuse :invalid-options (conj path :manifest)
            ":manifest must be a keyword or non-empty string")

    (and (contains? opts :entry) (some? (:entry opts))
         (not (valid-id-value? (:entry opts))))
    (refuse :invalid-options (conj path :entry)
            ":entry must be a keyword or non-empty string")

    (and (contains? opts :approved) (some? (:approved opts))
         (not (and (vector? (:approved opts)) (= 2 (count (:approved opts))))))
    (refuse :invalid-options (conj path :approved)
            ":approved must be a 2-element [graph-address manifest] vector")

    (and (contains? opts :limits) (some? (:limits opts))
         (not (plain-map? (:limits opts))))
    (refuse :invalid-options (conj path :limits)
            ":limits must be a plain map")

    (and (contains? opts :stage) (some? (:stage opts))
         (not (contains? uast/stages (:stage opts))))
    (refuse :invalid-options (conj path :stage)
            ":stage must be one of :vertex, :fragment, :compute")

    (and (contains? opts :expected-stage) (some? (:expected-stage opts))
         (not (contains? uast/stages (:expected-stage opts))))
    (refuse :invalid-options (conj path :expected-stage)
            ":expected-stage must be one of :vertex, :fragment, :compute")

    (and (contains? opts :input-realizations) (some? (:input-realizations opts))
         (not (plain-map? (:input-realizations opts))))
    (refuse :invalid-input-realizations (conj path :input-realizations)
            ":input-realizations must be a plain map")

    (and (contains? opts :lowering) (some? (:lowering opts))
         (not (hash-digest-keyword? (:lowering opts))))
    (refuse :invalid-derivation (conj path :lowering)
            ":lowering must be a canonical hash digest keyword")

    (and (contains? opts :policy) (some? (:policy opts))
         (not (hash-digest-keyword? (:policy opts))))
    (refuse :invalid-derivation (conj path :policy)
            ":policy must be a canonical hash digest keyword")

    (and (contains? opts :parent) (some? (:parent opts))
         (not (world/content-address? (:parent opts))))
    (refuse :invalid-derivation (conj path :parent)
            ":parent must be a canonical content address")

    (and (contains? opts :source-derivation) (some? (:source-derivation opts))
         (not (plain-map? (:source-derivation opts))))
    (refuse :invalid-derivation (conj path :source-derivation)
            ":source-derivation must be a plain map")

    (and (contains? opts :frontend) (some? (:frontend opts))
         (not (plain-map? (:frontend opts))))
    (refuse :invalid-derivation (conj path :frontend)
            ":frontend must be a plain map")

    (and (contains? opts :attribute-signature) (some? (:attribute-signature opts))
         (not (vector? (:attribute-signature opts))))
    (refuse :invalid-options (conj path :attribute-signature)
            ":attribute-signature must be a vector")

    (and (contains? opts :definition-id) (some? (:definition-id opts))
         (not (qualified-keyword? (:definition-id opts))))
    (refuse :invalid-options (conj path :definition-id)
            ":definition-id must be a qualified keyword")

    (and (contains? opts :apply-output-transfer?) (some? (:apply-output-transfer? opts))
         (not (boolean? (:apply-output-transfer? opts))))
    (refuse :invalid-options (conj path :apply-output-transfer?)
            ":apply-output-transfer? must be a boolean")

    :else {:status :ok}))


(defn- overflow-safe-area-ok?
  "True when positive exact integers `width` and `height` satisfy
   `width * height <= max-pixels` without risking signed integer overflow (P2-6)."
  [width height max-pixels]
  (and (integer/exact-integer? width) (pos? width)
       (integer/exact-integer? height) (pos? height)
       (<= width max-pixels)
       (<= height (quot max-pixels width))))


;; =============================================================================
;; Runtime Texture & Field Binding Validation (P1-3, §1.4)
;; =============================================================================

(defn- validate-texture-level
  [level path]
  (if-not (plain-map? level)
    (refuse :invalid-texture path "Texture level must be a plain map")
    (let [w (:width level)
          h (:height level)
          buf (if (contains? level :rgba) (:rgba level) (:data level))
          buf-len (shade/texel-buffer-length buf)]
      (cond
        (not (overflow-safe-area-ok? w h max-texture-pixels))
        (refuse :invalid-texture path
                "Texture requires positive integer :width and :height within texture pixel budget")

        (nil? buf-len)
        (refuse :invalid-texture path
                "Texture requires an RGBA byte buffer (:rgba or :data)")

        :else
        (let [needed (* w h 4)]
          (cond
            (< buf-len needed)
            (refuse :invalid-texture path
                    "Texture RGBA buffer length is shorter than width * height * 4"
                    {:expected needed :observed buf-len})

            (and (vector? buf)
                 (not (every? #(and (integer/exact-integer? %) (<= 0 % 255))
                              (subvec buf 0 needed))))
            (refuse :invalid-texture path
                    "Texture RGBA vector must contain integral byte values in [0, 255]")

            :else
            {:status :ok
             :level (assoc level :rgba buf :width w :height h)}))))))


(defn- validate-mip-chain-halving
  "Enforce strict WebGPU mip halving across successive levels: level k+1 MUST
   have width = max(1, quot w 2) and height = max(1, quot h 2), and no level
   may follow a 1x1 level (P1-3)."
  [levels path]
  (loop [i 0]
    (if (>= (inc i) (count levels))
      {:status :ok}
      (let [cur (nth levels i)
            nxt (nth levels (inc i))
            cw (:width cur)
            ch (:height cur)
            nw (:width nxt)
            nh (:height nxt)]
        (cond
          (and (= 1 cw) (= 1 ch))
          (refuse :invalid-texture (conj path (inc i))
                  "Texture mip chain cannot continue past 1x1")

          (not (and (= nw (max 1 (quot cw 2)))
                    (= nh (max 1 (quot ch 2)))))
          (refuse :invalid-texture (conj path (inc i))
                  "Texture mip level dimensions must halve strictly per WebGPU rules"
                  {:expected [(max 1 (quot cw 2)) (max 1 (quot ch 2))]
                   :observed [nw nh]})

          :else
          (recur (inc i)))))))


(defn- validate-texture-descriptor
  [tex declared-tex path]
  (let [fmt (when (plain-map? tex) (:format tex))
        declared-fmt (:format declared-tex)]
    (cond
      (and (some? declared-fmt) (not (contains? supported-rgba8-formats declared-fmt)))
      (refuse :unsupported-texture-format (conj path :format)
              "Byte-backed RGBA8 software texture sampling supports only :rgba8unorm and :rgba8unorm-srgb"
              {:format declared-fmt})

      (and (some? fmt) (not (contains? supported-rgba8-formats fmt)))
      (refuse :unsupported-texture-format (conj path :format)
              "Byte-backed RGBA8 software texture sampling supports only :rgba8unorm and :rgba8unorm-srgb"
              {:format fmt})

      :else
      (let [base-res (validate-texture-level tex path)]
        (if (not= :ok (:status base-res))
          base-res
          (let [base (:level base-res)
                wrap (:wrap tex)
                filter-mode (:filter tex)
                levels (:levels tex)]
            (cond
              (and (some? wrap) (not (contains? valid-texture-wraps wrap)))
              (refuse :invalid-texture (conj path :wrap)
                      "Unsupported texture :wrap mode")

              (and (some? filter-mode) (not (contains? valid-texture-filters filter-mode)))
              (refuse :invalid-texture (conj path :filter)
                      "Unsupported texture :filter mode")

              (and (some? fmt) (some? declared-fmt) (not= fmt declared-fmt))
              (refuse :invalid-texture (conj path :format)
                      "Runtime texture :format does not match declared UAST texture format"
                      {:expected declared-fmt :observed fmt})

              (and (contains? tex :levels) (some? levels))
              (if-not (and (vector? levels) (seq levels))
                (refuse :invalid-texture (conj path :levels)
                        "Texture :levels must be a non-empty vector of mip level maps")
                (let [expected-fmt (or fmt declared-fmt)
                      lv-res (loop [i 0
                                    acc []
                                    seen-fmt expected-fmt]
                               (if (= i (count levels))
                                 {:status :ok :levels acc}
                                 (let [raw-lv (nth levels i)
                                       lv-path (conj path :levels i)
                                       lv-fmt (when (plain-map? raw-lv) (:format raw-lv))]
                                   (cond
                                     (and (some? lv-fmt) (not (contains? supported-rgba8-formats lv-fmt)))
                                     (refuse :unsupported-texture-format (conj lv-path :format)
                                             "Byte-backed RGBA8 mip level supports only :rgba8unorm and :rgba8unorm-srgb"
                                             {:format lv-fmt})

                                     (and (some? lv-fmt) (some? seen-fmt) (not= lv-fmt seen-fmt))
                                     (refuse :invalid-texture (conj lv-path :format)
                                             "Mip level :format does not match base or declared texture format"
                                             {:expected seen-fmt :observed lv-fmt})

                                     :else
                                     (let [r (validate-texture-level raw-lv lv-path)]
                                       (if (not= :ok (:status r))
                                         r
                                         (recur (inc i)
                                                (conj acc (:level r))
                                                (or seen-fmt lv-fmt))))))))]
                  (if (not= :ok (:status lv-res))
                    lv-res
                    (let [valid-levels (:levels lv-res)
                          lv0 (first valid-levels)]
                      (if-not (and (= (:width base) (:width lv0))
                                   (= (:height base) (:height lv0)))
                        (refuse :invalid-texture (conj path :levels 0)
                                "Mip level 0 dimensions must match base texture dimensions")
                        (let [halve-res (validate-mip-chain-halving valid-levels (conj path :levels))]
                          (if (not= :ok (:status halve-res))
                            halve-res
                            {:status :ok
                             :texture (assoc base :levels valid-levels)})))))))

              :else
              {:status :ok :texture base})))))))


(defn- validate-runtime-fields
  [graph fields]
  (cond
    (nil? fields) {:status :ok :fields {}}
    (not (plain-map? fields))
    (refuse :invalid-fields [:fields] ":fields must be a plain map")
    :else
    (let [declared (into {} (map (fn [f] [(:name f) f])) (get graph :fields []))]
      (or (some (fn [[fname fval]]
                  (when-let [fdecl (get declared fname)]
                    (cond
                      (not (vector? fval))
                      (refuse :invalid-field [:fields fname]
                              "Declared runtime field must be a vector")

                      (< (count fval) (:length fdecl))
                      (refuse :index-out-of-range [:fields fname]
                              "Supplied runtime field is shorter than declared length"
                              {:expected (:length fdecl) :observed (count fval)})

                      :else nil)))
                fields)
          {:status :ok :fields fields}))))


;; =============================================================================
;; Local Re-Admission & Pre-Flight Static Derivative Gate (§1.4, §5.2, §7.3)
;; =============================================================================

(defn- verify-local-admission
  "Locally re-admit a raw `:dao.postgraphics.model/definition` OR verify and
   locally re-admit an `{:status :admitted ...}` record through
   `dao.postgraphics.uast/admit`. Never trusts a peer-supplied `:admitted`
   record unverified; rejects raw WGSL or `yang.wgsl` EDN."
  [source opts]
  (cond
    (untrusted-wgsl-input? source)
    (refuse :untrusted-input [:source]
            "Raw WGSL and yang.wgsl EDN are prohibited on portable software shader paths")

    (not (plain-map? source))
    (refuse :untrusted-input [:source]
            "Shader source must be a plain UAST definition or admitted record map")

    (some? (bounded-value-check source))
    (refuse :untrusted-input [:source]
            "Shader source exceeds structural bounds or contains unsupported sorted collection")

    ;; Case 1: Peer-supplied or locally produced admitted record — MUST verify & re-admit!
    (contains? source :status)
    (let [{:keys [status graph key]} source]
      (cond
        (not= :admitted status)
        (refuse :unverified-admission [:source]
                "Refused or non-admitted shader record cannot execute")

        (not (and (plain-map? graph)
                  (plain-map? key)
                  (= allowed-admitted-key-keys (set (keys key)))
                  (every? allowed-graph-keys (keys graph))))
        (refuse :unverified-admission [:source]
                "Admitted record envelope or key shape is invalid")

        :else
        (let [graph-addr (safe-world-address graph)
              norm-key-consts (safe-world-normalize (:constants key))
              norm-graph-consts (when (and (vector? (get graph :constants []))
                                           (every? plain-map? (get graph :constants [])))
                                  (safe-world-normalize (uast/constants-of (get graph :constants []))))
              def-id (or (get opts :definition-id)
                         (get source uast/definition-key)
                         :software/re-admitted)
              re-def (assoc graph
                            uast/definition-key def-id
                            :version uast/version)
              admit-opts (cond-> {}
                           (contains? opts :stage) (assoc :stage (:stage opts))
                           (contains? opts :limits) (assoc :limits (:limits opts)))
              local-adm (uast/admit re-def admit-opts)]
          (cond
            (or (nil? graph-addr)
                (not= (:graph key) graph-addr)
                (not= (:stage graph) (:stage key))
                (= ::invalid norm-key-consts)
                (not= norm-key-consts norm-graph-consts))
            (refuse :unverified-admission [:source :key]
                    "Admitted record digest, stage, or constants do not match graph content")

            (not= :admitted (:status local-adm))
            (refuse :unverified-admission [:source :graph]
                    "Local re-admission refused supplied graph"
                    {:admission-diagnostics (:diagnostics local-adm)})

            (or (not= (get-in local-adm [:key :graph]) graph-addr)
                (not= (:uniformity key) (get-in local-adm [:key :uniformity])))
            (refuse :unverified-admission [:source :key]
                    "Admitted record uniformity or normalized graph digest does not match local re-admission")

            :else
            {:status :ok
             :admitted local-adm
             :graph (:graph local-adm)
             :graph-addr (get-in local-adm [:key :graph])
             :source-ast-addr (or (safe-world-address re-def) graph-addr)
             :definition-id def-id
             :limits (:limits local-adm)}))))

    ;; Case 2: Raw model definition map — admit locally.
    (contains? source uast/definition-key)
    (let [admit-opts (cond-> {}
                       (contains? opts :stage) (assoc :stage (:stage opts))
                       (contains? opts :limits) (assoc :limits (:limits opts)))
          local-adm (uast/admit source admit-opts)]
      (if (not= :admitted (:status local-adm))
        (refuse :admission-refused [:source]
                "Local UAST admission refused shader definition"
                {:admission-diagnostics (:diagnostics local-adm)})
        {:status :ok
         :admitted local-adm
         :graph (:graph local-adm)
         :graph-addr (get-in local-adm [:key :graph])
         :source-ast-addr (or (safe-world-address source)
                              (get-in local-adm [:key :graph]))
         :source-definition source
         :limits (:limits local-adm)}))

    :else
    (refuse :untrusted-input [:source]
            "Shader source must carry :dao.postgraphics.model/definition or be an admitted UAST record")))


(defn- find-derivative-in-expr
  "Walk a UAST expression statically looking for `:dpdx`, `:dpdy`, `:fwidth`,
   or implicit-LOD `:sample` (sample without `:lod`). Returns a diagnostic map
   on the first offending node, or nil when derivative-free."
  [node path]
  (when (map? node)
    (case (:type node)
      :call
      (if (contains? uast/derivative-ops (:op node))
        (diag :derivative-unevaluable path
              (str "Implicit derivative operator " (name (:op node))
                   " is unevaluable on CPU software profile")
              {:op (:op node)})
        (some (fn [[i arg]]
                (find-derivative-in-expr arg (conj path :args i)))
              (map-indexed vector (:args node))))

      :sample
      (if-not (contains? node :lod)
        (diag :derivative-unevaluable path
              "Implicit-LOD texture :sample (missing explicit :lod) is unevaluable on CPU software profile"
              {:texture (:texture node) :reason :implicit-lod})
        (or (find-derivative-in-expr (:at node) (conj path :at))
            (find-derivative-in-expr (:lod node) (conj path :lod))))

      :read
      (find-derivative-in-expr (:index node) (conj path :index))

      :component
      (find-derivative-in-expr (:of node) (conj path :of))

      :combine
      (some (fn [[i part]]
              (find-derivative-in-expr part (conj path :of i)))
            (map-indexed vector (:of node)))

      :if
      (or (find-derivative-in-expr (:test node) (conj path :test))
          (find-derivative-in-expr (:then node) (conj path :then))
          (find-derivative-in-expr (:else node) (conj path :else)))

      :invoke
      (some (fn [[i arg]]
              (find-derivative-in-expr arg (conj path :args i)))
            (map-indexed vector (:args node)))

      :fold
      (or (find-derivative-in-expr (:count node) (conj path :count))
          (find-derivative-in-expr (:init node) (conj path :init))
          (find-derivative-in-expr (:body node) (conj path :body)))

      nil)))


(defn derivative-diagnostic
  "Statically inspect an admitted UAST graph (all `:bodies` and `:functions`)
   for implicit derivatives (`:dpdx`, `:dpdy`, `:fwidth`) or implicit-LOD
   `:sample`. Returns the first diagnostic map if present, or nil."
  [graph]
  (or (some (fn [[out-name body]]
              (find-derivative-in-expr body [:bodies out-name]))
            (sort-by #(pr-str (key %)) (:bodies graph)))
      (some (fn [[fn-name f]]
              (find-derivative-in-expr (:body f) [:functions fn-name :body]))
            (sort-by #(pr-str (key %)) (get graph :functions {})))))


;; =============================================================================
;; Color-Space Realizations, Local Host Samplers & Stage-2 Software Provenance
;; =============================================================================

(defn- color-vec-type?
  [t]
  (or (= [:vec :f32 3] t) (= [:vec :f32 4] t)))


(defn- validate-input-realizations
  [graph raw]
  (let [ir (or raw {})]
    (cond
      (not (plain-map? ir))
      (refuse :invalid-input-realizations [:opts :input-realizations]
              ":input-realizations must be a plain map")

      :else
      (let [input-types (into {} (map (fn [i] [(:name i) (:type i)])) (:inputs graph))
            tex-names (into #{} (map :name) (get graph :textures []))
            err (some (fn [[k v]]
                        (cond
                          (not (contains? valid-input-realizations v))
                          (refuse :invalid-input-realizations [:opts :input-realizations k]
                                  "Unknown input realization mode")

                          (and (not (contains? input-types k))
                               (not (contains? tex-names k)))
                          (refuse :invalid-input-realizations [:opts :input-realizations k]
                                  "Input realization names undeclared input or texture")

                          (and (contains? input-types k)
                               (not= :linear v)
                               (not (color-vec-type? (get input-types k))))
                          (refuse :invalid-input-realizations [:opts :input-realizations k]
                                  "Non-linear sRGB realization requires vec3<f32> or vec4<f32> input")

                          :else nil))
                      ir)]
        (if err
          err
          {:status :ok :realizations ir})))))


(defn- safe-specialization-key
  "Total wrapper around `dao.postgraphics.uast/specialization-key` converting
   any normalization/hashing refusal into a structured `:invalid-options`
   refusal (P2-6)."
  [admitted sk-basis]
  (try
    {:status :ok :sk (uast/specialization-key admitted sk-basis)}
    (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) e
      (refuse :invalid-options [:opts]
              "Specialization key computation refused malformed options"
              {:detail (or (ex-data e) #?(:jolt (str e) :cljd (str e) :clj (.getMessage ^Throwable e) :cljs (str e)))}))))


(defn- build-derivation-records
  "Build and validate Stage-1 (`:source-admission`) and Stage-2
   (`:target-lowering` with `:backend :software` and NO `:wgsl-hash`)
   derivation records verified via `uast/derivation-record?` (§5.2).
   - Wraps `uast/specialization-key` totally (P2-6).
   - Refuses an unverified `:parent` without a matching `:source-derivation`
     and verifies `(= (:parent opts) (world/address source-derivation))` (P2-4).
   - For `:direct-edn` Stage-1 records, requires `:source-ast` to strictly equal
     the raw definition's canonical address when available, or the canonical
     re-admitted/graph address for admitted records (P2-4).
   - When caller explicitly supplies `:policy` alongside a Stage-1 record,
     verifies `(= caller-policy (:dao.postgraphics.derivation/policy source-deriv))`
     (P1-1)."
  [admitted graph-addr source-ast-addr has-raw-definition? limits opts]
  (let [graph (:graph admitted)
        manifest (get opts :manifest default-software-manifest)
        lowering (get opts :lowering (if (hash-digest-keyword? manifest)
                                       manifest
                                       default-software-manifest))
        entry (get opts :entry :software/main)
        output-transfer (get opts :output-transfer :linear)
        alpha-mode (get opts :alpha-mode :premultiplied)
        features (or (:features opts) #{})
        input-realizations (get opts :input-realizations {})
        attr-sig (get opts :attribute-signature
                      (mapv (juxt :name :type :uniform) (:inputs graph)))
        sk-basis (cond-> {:manifest manifest
                          :entry entry
                          :attribute-signature attr-sig
                          :precision :f32
                          :features features
                          :output-transfer output-transfer
                          :alpha-mode alpha-mode}
                   (seq input-realizations)
                   (assoc :input-realizations input-realizations))
        sk-res (safe-specialization-key admitted sk-basis)]
    (if (not= :ok (:status sk-res))
      sk-res
      (let [sk (:sk sk-res)
            has-parent? (and (contains? opts :parent) (some? (:parent opts)))
            has-source-deriv? (and (contains? opts :source-derivation) (some? (:source-derivation opts)))
            has-caller-policy? (and (contains? opts :policy) (some? (:policy opts)))]
        (if (and has-parent? (not has-source-deriv?))
          (refuse :invalid-derivation [:opts :parent]
                  "Unverified :parent address requires a matching Stage-1 :source-derivation record")
          (let [source-deriv
                (if has-source-deriv?
                  (:source-derivation opts)
                  (uast/source-admission-record
                    {:source-ast source-ast-addr
                     :frontend (get opts :frontend {:id :direct-edn})
                     :restricted graph-addr
                     :policy (or (:policy opts) (policy-digest-for-limits limits))}))
                computed-parent (safe-world-address source-deriv)
                parent-addr (if has-parent? (:parent opts) computed-parent)
                frontend-id (:id (get source-deriv (uast/derivation-keys :frontend)))
                src-ast (get source-deriv (uast/derivation-keys :source-ast))
                src-policy (get source-deriv (uast/derivation-keys :policy))]
            (cond
              (not (uast/derivation-record? source-deriv))
              (refuse :invalid-derivation [:opts :source-derivation]
                      "Stage-1 source-admission derivation record failed schema validation")

              (not= :source-admission (get source-deriv (uast/derivation-keys :kind)))
              (refuse :invalid-derivation [:opts :source-derivation]
                      "Stage-1 provenance must have :source-admission kind")

              (not= graph-addr (get source-deriv (uast/derivation-keys :restricted)))
              (refuse :invalid-derivation [:opts :source-derivation]
                      "Stage-1 provenance :restricted address does not match admitted graph")

              (and (= :direct-edn frontend-id)
                   (if has-raw-definition?
                     (not= src-ast source-ast-addr)
                     (not (contains? #{source-ast-addr graph-addr} src-ast))))
              (refuse :invalid-derivation [:opts :source-derivation]
                      "Direct-EDN Stage-1 :source-ast does not match actual canonical source address")

              (and has-source-deriv? has-caller-policy? (not= (:policy opts) src-policy))
              (refuse :policy-mismatch [:opts :policy]
                      "Caller :policy does not match Stage-1 :source-derivation policy"
                      {:expected (:policy opts) :observed src-policy})

              (not (hash-digest-keyword? lowering))
              (refuse :invalid-derivation [:opts :lowering]
                      "Lowering manifest digest must be a canonical hash digest keyword")

              (not (world/content-address? computed-parent))
              (refuse :invalid-derivation [:opts :source-derivation]
                      "Stage-1 source-admission record cannot be content-addressed")

              (and has-parent? (not= parent-addr computed-parent))
              (refuse :invalid-derivation [:opts :parent]
                      ":parent address does not match Stage-1 :source-derivation content address")

              :else
              (let [target-deriv (uast/target-lowering-record
                                   {:parent parent-addr
                                    :backend :software
                                    :lowering lowering
                                    :specialization (:address sk)})]
                (if-not (and (uast/derivation-record? target-deriv)
                             (not (contains? target-deriv (uast/derivation-keys :wgsl-hash))))
                  (refuse :invalid-derivation [:derivation]
                          "Stage-2 software derivation record failed validation")
                  {:status :ok
                   :specialization-key sk
                   :source-derivation source-deriv
                   :derivation target-deriv})))))))))


(defn- validate-and-prepare-samplers
  "Validate runtime `:textures` descriptors (P1-3) and `:samples` functions,
   then build strictly local host sampler closures for `uast/evaluate`.
   - Texture maps in `:textures` are validated (positive integer dims, buffer
     length >= width*height*4, valid mip levels & format) and wrapped via
     WebGPU-compatible `shade/make-texture-sampler`.
   - Direct host sampler functions in `:samples` are validated as `fn?` and
     wrapped to enforce explicit `:lod` and `:input-realizations` decoding.
   Host sampler closures stay strictly local and are never serialized."
  [graph values input-realizations]
  (let [textures (:textures values)
        raw-samples (:samples values)]
    (cond
      (and (some? textures) (not (plain-map? textures)))
      (refuse :invalid-texture [:textures] ":textures must be a plain map")

      (and (some? raw-samples) (not (plain-map? raw-samples)))
      (refuse :invalid-sampler [:samples] ":samples must be a plain map")

      :else
      (let [declared-tex (into {} (map (fn [t] [(:name t) t])) (get graph :textures []))
            guard-explicit-lod
            (fn [tex-name f]
              (fn [u v lod]
                (when (nil? lod)
                  (throw (ex-info "dao.postgraphics.uast refused: derivative-unevaluable"
                                  {:dao.postgraphics/refusal :derivative-unevaluable
                                   :path [:samples tex-name]
                                   :detail {:reason :implicit-lod}})))
                (f u v lod)))
            tex-res
            (reduce-kv
              (fn [acc tex-name tex]
                (let [v (validate-texture-descriptor tex (get declared-tex tex-name) [:textures tex-name])]
                  (if (not= :ok (:status v))
                    (reduced v)
                    (let [realization (get input-realizations tex-name :linear)
                          sampler (shade/make-texture-sampler (:texture v) {:realization realization})]
                      (assoc-in acc [:samplers tex-name] (guard-explicit-lod tex-name sampler))))))
              {:status :ok :samplers {}}
              (or textures {}))]
        (if (not= :ok (:status tex-res))
          tex-res
          (reduce-kv
            (fn [acc tex-name f]
              (if-not (fn? f)
                (reduced (refuse :invalid-sampler [:samples tex-name]
                                 "Host texture sampler must be a function"))
                (let [realization (get input-realizations tex-name :linear)
                      wrapped (if (= :encoded-srgb-unorm realization)
                                (fn [u v lod]
                                  (shade/apply-input-realization (f u v lod) :encoded-srgb-unorm))
                                f)]
                  (assoc-in acc [:samplers tex-name] (guard-explicit-lod tex-name wrapped)))))
            tex-res
            (or raw-samples {})))))))


(defn- decode-param-inputs
  [params input-realizations]
  (if (empty? input-realizations)
    (or params {})
    (reduce-kv
      (fn [m k v]
        (let [realization (get input-realizations k :linear)]
          (assoc m k (shade/apply-input-realization v realization))))
      {}
      (or params {}))))


(defn- eval-uast-safe
  "Invoke `dao.postgraphics.uast/evaluate`, converting any `:dao.postgraphics/refusal`
   exception into a structured refusal map."
  [admitted eval-values]
  (try
    {:status :ok
     :outputs (:outputs (uast/evaluate admitted eval-values))}
    (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) e
      (let [data (ex-data e)]
        (if-let [reason (:dao.postgraphics/refusal data)]
          {:status :refused
           :reason reason
           :path (:path data)
           :detail (:detail data)
           :diagnostics [(diag reason (or (:path data) [])
                               (str "Software UAST evaluation refused: " (name reason))
                               (:detail data))]}
          (throw e))))))


;; =============================================================================
;; Visual Reference Profile (`:profile/visual`) — Prepare, Pixel, Surface, Compute
;; =============================================================================

(defn prepare-visual-program
  "Locally re-admit, govern, and pre-flight a UAST shader for `:profile/visual`
   software execution. Refuses `:profile/exact-f32`, untrusted WGSL/EDN,
   tampered admissions, unapproved pins, invalid transfer/realization/option
   shapes, and derivative-bearing or implicit-LOD shaders BEFORE any execution
   or frame buffer allocation. Emits Stage-1 + Stage-2 software derivation
   provenance (backend `:software`, NO `:wgsl-hash`)."
  ([source] (prepare-visual-program source {}))
  ([source opts]
   (let [opts (if (nil? opts) {} opts)
         opt-check (validate-options opts [:opts])]
     (if (not= :ok (:status opt-check))
       opt-check
       (let [adm-res (verify-local-admission source opts)]
         (if (not= :ok (:status adm-res))
           adm-res
           (let [{:keys [admitted graph graph-addr source-ast-addr source-definition definition-id limits]} adm-res
                 expected-stage (:expected-stage opts)
                 approved (:approved opts)
                 manifest (get opts :manifest default-software-manifest)
                 deriv-diag (derivative-diagnostic graph)
                 ir-res (validate-input-realizations graph (:input-realizations opts))]
             (cond
               (and expected-stage (not= expected-stage (:stage graph)))
               (refuse :stage-mismatch [:source :stage]
                       (str "Expected UAST stage " (name expected-stage)
                            ", observed " (name (:stage graph))))

               (and (some? approved) (not= approved [graph-addr manifest]))
               (refuse :unapproved-specialization [:opts :approved]
                       "Approval pin [graph-address manifest] does not match locally verified graph")

               (some? deriv-diag)
               {:status :refused
                :reason :derivative-unevaluable
                :diagnostics [deriv-diag]}

               (not= :ok (:status ir-res))
               ir-res

               :else
               (let [prov (build-derivation-records admitted graph-addr source-ast-addr
                                                    (some? source-definition) limits
                                                    (assoc opts :input-realizations (:realizations ir-res)))]
                 (if (not= :ok (:status prov))
                   prov
                   (cond-> {:status :ok
                            :profile visual-profile
                            :admitted admitted
                            :graph graph
                            :graph-addr graph-addr
                            :output-transfer (get opts :output-transfer :linear)
                            :alpha-mode (get opts :alpha-mode :premultiplied)
                            :input-realizations (:realizations ir-res)
                            :prepared-opts (cond-> (select-keys opts [:manifest :approved :lowering :entry
                                                                      :attribute-signature :features :limits
                                                                      :stage :expected-stage :output-transfer
                                                                      :alpha-mode :input-realizations
                                                                      :parent :source-derivation :frontend :policy
                                                                      :definition-id])
                                             (some? definition-id)
                                             (assoc :definition-id definition-id))
                            :specialization-key (:specialization-key prov)
                            :source-derivation (:source-derivation prov)
                            :derivation (:derivation prov)}
                     (some? source-definition)
                     (assoc :source-definition source-definition))))))))))))


(defn- format-visual-outputs
  [graph raw-outputs output-transfer alpha-mode apply-transfer?]
  (if-not (and apply-transfer? (= :fragment (:stage graph)))
    raw-outputs
    (reduce (fn [m out-desc]
              (let [k (:name out-desc)
                    t (:type out-desc)
                    v (get raw-outputs k)]
                (assoc m k (if (color-vec-type? t)
                             (shade/apply-output-transfer v output-transfer alpha-mode)
                             v))))
            {}
            (:outputs graph))))


(defn- tighten-limits
  "Combine caller governance `:limits` with optional layer `:limits` so a layer
   can never loosen any caller-supplied bound (P1-1)."
  [layer-limits caller-limits]
  (cond
    (and (plain-map? caller-limits) (plain-map? layer-limits))
    (reduce-kv (fn [m k v]
                 (if (and (contains? m k) (number? (get m k)) (number? v))
                   (assoc m k (min (get m k) v))
                   (assoc m k v)))
               layer-limits
               caller-limits)
    (some? caller-limits) caller-limits
    :else layer-limits))


(defn- strip-nil-vals
  "Remove nil-valued entries from a map so explicit `{:source-derivation nil}`
   or nil governance keys never erase preserved provenance or caller governance
   during map merges (P1-1)."
  [m]
  (reduce-kv (fn [acc k v]
               (if (nil? v) acc (assoc acc k v)))
             {}
             (or m {})))


(defn- prepare-or-reverify-source
  "Locally re-admit `source` (either a raw definition, an admitted record, or a
   previously prepared program). When reusing a prepared program, validates its
   `:prepared-opts`, re-verifies `:source-definition` when present so direct-EDN
   `:source-ast` provenance is independently recomputed, preserves its validated
   Stage-1 `:source-derivation` against nil overrides, and enforces explicit
   caller governance such as `:policy` and `:limits` (P1-1, P2-4, P2-6)."
  [source opts]
  (let [opts (if (nil? opts) {} opts)
        opt-check (validate-options opts [:opts])]
    (if (not= :ok (:status opt-check))
      opt-check
      (if (and (plain-map? source)
               (= :ok (:status source))
               (= visual-profile (:profile source))
               (plain-map? (:admitted source)))
        (let [prep-opts (:prepared-opts source)
              prep-check (if (contains? source :prepared-opts)
                           (validate-options prep-opts [:source :prepared-opts])
                           {:status :ok})
              src-deriv (:source-derivation source)
              src-def (:source-definition source)
              has-src-def? (contains? source :source-definition)]
          (cond
            (not= :ok (:status prep-check))
            prep-check

            (and (some? src-deriv) (not (plain-map? src-deriv)))
            (refuse :invalid-derivation [:source :source-derivation]
                    "Prepared program :source-derivation must be a plain map")

            (and has-src-def? (some? src-def) (not (plain-map? src-def)))
            (refuse :unverified-admission [:source :source-definition]
                    "Prepared program :source-definition must be a plain map")

            :else
            (let [base-opts (strip-nil-vals
                              (or prep-opts
                                  (select-keys source [:output-transfer :alpha-mode :input-realizations])))
                  caller-clean (strip-nil-vals (dissoc opts :apply-output-transfer?))
                  preserved-base (cond-> base-opts
                                   (and (some? src-deriv)
                                        (not (contains? caller-clean :source-derivation)))
                                   (assoc :source-derivation src-deriv))
                  combined-limits (tighten-limits (:limits preserved-base) (:limits caller-clean))
                  merged-opts (cond-> (merge preserved-base caller-clean)
                                (some? combined-limits) (assoc :limits combined-limits))
                  adm-target (if (some? src-def) src-def (:admitted source))
                  res (prepare-visual-program adm-target merged-opts)]
              (if (and (= :ok (:status res))
                       (some? src-def)
                       (not= (:graph-addr res)
                             (safe-world-address (get-in source [:admitted :graph]))))
                (refuse :unverified-admission [:source :source-definition]
                        "Prepared program :source-definition does not match :admitted graph")
                res))))
        (prepare-visual-program source (dissoc opts :apply-output-transfer?))))))


(defn evaluate-visual-pixel
  "Evaluate a single pixel/sample under `:profile/visual` via
   `dao.postgraphics.uast/evaluate`. Locally re-admits and pre-flights
   `source` (or re-verifies a prepared program while preserving its validated
   Stage-1 `:source-derivation`), validates runtime texture and field bindings,
   applies `:input-realizations` (decoding only `:encoded-srgb-unorm`),
   constructs strictly local WebGPU-compatible host samplers, applies final
   `:output-transfer` and `:alpha-mode` on fragment RGB/RGBA outputs, and
   returns Stage-2 software derivation provenance (without `:wgsl-hash`)."
  ([source values] (evaluate-visual-pixel source values {}))
  ([source values opts]
   (let [opts (if (nil? opts) {} opts)
         values (if (nil? values) {} values)]
     (if-not (plain-map? values)
       (refuse :invalid-values [:values] "Pixel evaluation values must be a plain map")
       (let [prep (prepare-or-reverify-source source opts)]
         (if (not= :ok (:status prep))
           prep
           (let [{:keys [admitted graph output-transfer alpha-mode input-realizations
                         specialization-key derivation source-derivation]} prep
                 field-res (validate-runtime-fields graph (:fields values))
                 samp-res (when (= :ok (:status field-res))
                            (validate-and-prepare-samplers graph values input-realizations))]
             (cond
               (not= :ok (:status field-res)) field-res
               (not= :ok (:status samp-res)) samp-res
               :else
               (let [eval-values {:params (decode-param-inputs (:params values) input-realizations)
                                  :fields (:fields field-res)
                                  :samples (:samplers samp-res)}
                     res (eval-uast-safe admitted eval-values)]
                 (if (not= :ok (:status res))
                   res
                   (let [raw (:outputs res)
                         apply-transfer? (get opts :apply-output-transfer? true)
                         formatted (format-visual-outputs graph raw output-transfer alpha-mode apply-transfer?)]
                     {:status :ok
                      :profile visual-profile
                      :outputs formatted
                      :raw-outputs raw
                      :output-transfer output-transfer
                      :alpha-mode alpha-mode
                      :specialization-key specialization-key
                      :derivation derivation
                      :source-derivation source-derivation})))))))))))


(defn- normalize-rgba-linear
  "Convert a linear-sRGB RGB or RGBA vector into RGBA `[r g b a]`."
  [v]
  (let [n (count v)]
    (cond
      (= 4 n) v
      (= 3 n) [(nth v 0) (nth v 1) (nth v 2) 1.0]
      :else nil)))


(defn- prepare-surface-layer
  [idx layer surface-opts caller-governance]
  (cond
    (not (plain-map? layer))
    (refuse :invalid-layer [:layers idx] "Surface layer must be a plain map")

    (= :solid (:kind layer))
    (let [col (:color layer)
          realization (get layer :realization :linear)
          layer-alpha (get layer :alpha-mode :straight)]
      (cond
        (not (and (vector? col) (or (= 3 (count col)) (= 4 (count col)))
                  (every? number? col)))
        (refuse :invalid-layer [:layers idx :color]
                "Solid layer :color must be a numeric RGB or RGBA vector")

        (not (contains? valid-input-realizations realization))
        (refuse :invalid-input-realizations [:layers idx :realization]
                "Unknown solid layer color realization")

        (not (contains? valid-alpha-modes layer-alpha))
        (refuse :invalid-alpha-mode [:layers idx :alpha-mode]
                "Unknown solid layer :alpha-mode")

        :else
        (let [decoded (shade/apply-input-realization col realization)
              rgba (normalize-rgba-linear decoded)]
          {:status :ok
           :kind :solid
           :color rgba
           :alpha-mode layer-alpha})))

    :else
    (let [raw-layer-opts (:opts layer)
          layer-opts-check (if (contains? layer :opts)
                             (validate-options raw-layer-opts [:layers idx :opts])
                             {:status :ok})]
      (if (not= :ok (:status layer-opts-check))
        layer-opts-check
        (let [stage-constraints [(:expected-stage layer)
                                 (:expected-stage raw-layer-opts)
                                 (:stage layer)
                                 (:stage raw-layer-opts)]
              bad-stage (first (filter #(and (some? %) (not= :fragment %)) stage-constraints))]
          (if (some? bad-stage)
            (refuse :stage-mismatch [:layers idx :expected-stage]
                    "Surface layers must execute in :fragment stage"
                    {:observed bad-stage})
            (let [shader-src (or (:shader layer) (:definition layer))
                  layer-inline (strip-nil-vals
                                 (select-keys layer [:profile :input-realizations :manifest
                                                     :approved :entry :limits :lowering
                                                     :parent :source-derivation :frontend
                                                     :policy :features :stage]))
                  layer-merged (merge {:output-transfer (:output-transfer surface-opts)
                                       :alpha-mode (:alpha-mode surface-opts)}
                                      (strip-nil-vals raw-layer-opts)
                                      layer-inline)
                  clean-caller-gov (strip-nil-vals caller-governance)
                  ;; P1-1: Caller-supplied governance options ALWAYS govern every
                  ;; layer (layers cannot weaken limits or bypass approval pins),
                  ;; and `:expected-stage :fragment` is enforced AFTER merging!
                  combined-limits (tighten-limits (:limits layer-merged) (:limits clean-caller-gov))
                  effective-opts (cond-> (merge layer-merged
                                                (dissoc clean-caller-gov :limits))
                                   (some? combined-limits) (assoc :limits combined-limits)
                                   true (assoc :expected-stage :fragment))
                  prep (prepare-or-reverify-source shader-src effective-opts)]
              (if (not= :ok (:status prep))
                prep
                (let [graph (:graph prep)
                      outputs (:outputs graph)
                      out-name (or (:output layer) (:name (first outputs)))
                      out-desc (first (filter #(= out-name (:name %)) outputs))
                      field-res (validate-runtime-fields graph (:fields layer))
                      samp-res (when (= :ok (:status field-res))
                                 (validate-and-prepare-samplers graph layer (:input-realizations prep)))]
                  (cond
                    (nil? out-desc)
                    (refuse :unknown-output [:layers idx :output]
                            "Layer :output does not name a declared shader output")

                    (not (color-vec-type? (:type out-desc)))
                    (refuse :non-color-output [:layers idx :output]
                            "Surface shader layer output must have vec3<f32> or vec4<f32> type")

                    (not= :ok (:status field-res))
                    field-res

                    (not= :ok (:status samp-res))
                    samp-res

                    :else
                    {:status :ok
                     :kind :shader
                     :prep prep
                     :output out-name
                     :params (:params layer)
                     :uv-param (:uv-param layer)
                     :fields (:fields field-res)
                     :samplers (:samplers samp-res)
                     :input-premultiplied? (boolean (:input-premultiplied? layer))
                     :coverage-fn (:coverage-fn layer)}))))))))))


(defn- layer-pixel-in-surface-mode
  "Normalize a linear-sRGB RGBA layer sample into the surface's compositing
   alpha representation (`:premultiplied` or `:straight`)."
  [rgba input-premultiplied? surface-alpha-mode]
  (case surface-alpha-mode
    :premultiplied (if input-premultiplied? rgba (shade/premultiply rgba))
    :straight (if input-premultiplied? (shade/unpremultiply rgba) rgba)))


(defn render-visual-surface
  "Per-pixel software surface renderer and linear-light compositor under
   `:profile/visual` (§6.4, §7.2, §7.3).

   `layers` is either a single layer map or a back-to-front vector of layers
   (shader layers and/or `:kind :solid` layers).
   `surface` specifies `{:width W :height H :output-transfer ... :alpha-mode ...
   :background ... :background-realization ... :coverage-fn ... :clip ...
   :put-pixel! ...}`.

   Guarantees:
   1. Pre-flights ALL layers with caller-supplied governance (`:limits`,
      `:approved`, `:manifest`, `:policy`, `:parent`, `:source-derivation`,
      `:lowering`), enforces `:expected-stage :fragment`, checks static
      derivatives, and validates runtime texture/field descriptors BEFORE
      allocating any pixel buffer or invoking `:put-pixel!`.
   2. Composites all layers in linear-sRGB working space (`:premultiplied` or
      `:straight` Porter-Duff source-over) BEFORE applying final `:output-transfer`.
   3. Atomic frame commit: if any pixel fails evaluation, returns refusal with
      zero calls to `:put-pixel!` and zero partial frame output."
  ([layers surface] (render-visual-surface layers surface {}))
  ([layers surface opts]
   (let [opts (if (nil? opts) {} opts)
         opt-check (validate-options opts [:opts])]
     (if (not= :ok (:status opt-check))
       opt-check
       (if-not (plain-map? surface)
         (refuse :invalid-surface [:surface] "Surface descriptor must be a plain map")
         (let [layer-vec (cond
                           (vector? layers) layers
                           (plain-map? layers) [layers]
                           :else nil)
               width (:width surface)
               height (:height surface)
               output-transfer (get surface :output-transfer (get opts :output-transfer :linear))
               alpha-mode (get surface :alpha-mode (get opts :alpha-mode :premultiplied))
               bg-raw (get surface :background [0.0 0.0 0.0 0.0])
               bg-realization (get surface :background-realization :linear)
               bg-premultiplied? (boolean (:background-premultiplied? surface))
               coverage-fn (:coverage-fn surface)
               clip (:clip surface)
               put-pixel! (:put-pixel! surface)
               caller-governance (select-keys opts governance-opt-keys)]
           (cond
             (and (contains? opts :stage) (some? (:stage opts)) (not= :fragment (:stage opts)))
             (refuse :stage-mismatch [:opts :stage]
                     "Surface rendering requires :fragment stage")

             (and (contains? opts :expected-stage) (some? (:expected-stage opts)) (not= :fragment (:expected-stage opts)))
             (refuse :stage-mismatch [:opts :expected-stage]
                     "Surface rendering requires :fragment stage")

             (not (and (vector? layer-vec) (seq layer-vec)))
             (refuse :invalid-layers [:layers] "Expected a layer map or non-empty vector of layers")

             (not (overflow-safe-area-ok? width height max-surface-pixels))
             (refuse :invalid-surface [:surface]
                     "Surface requires positive integer :width and :height within pixel budget")

             (not (contains? valid-output-transfers output-transfer))
             (refuse :invalid-output-transfer [:surface :output-transfer]
                     "Unknown :output-transfer mode")

             (not (contains? valid-alpha-modes alpha-mode))
             (refuse :invalid-alpha-mode [:surface :alpha-mode]
                     "Unknown :alpha-mode")

             (not (and (vector? bg-raw) (or (= 3 (count bg-raw)) (= 4 (count bg-raw)))
                       (every? number? bg-raw)))
             (refuse :invalid-surface [:surface :background]
                     "Surface :background must be a numeric RGB or RGBA vector")

             (not (contains? valid-input-realizations bg-realization))
             (refuse :invalid-input-realizations [:surface :background-realization]
                     "Unknown :background-realization")

             :else
             ;; Pre-flight EVERY layer before allocating any frame buffer or touching sink!
             (let [surface-opts {:output-transfer output-transfer :alpha-mode alpha-mode}
                   prepared (loop [i 0
                                   acc []]
                              (if (= i (count layer-vec))
                                {:status :ok :layers acc}
                                (let [pl (prepare-surface-layer i (nth layer-vec i)
                                                                surface-opts caller-governance)]
                                  (if (not= :ok (:status pl))
                                    pl
                                    (recur (inc i) (conj acc pl))))))]
               (if (not= :ok (:status prepared))
                 prepared
                 (let [layers' (:layers prepared)
                       bg-lin (layer-pixel-in-surface-mode
                                (normalize-rgba-linear
                                  (shade/apply-input-realization bg-raw bg-realization))
                                bg-premultiplied?
                                alpha-mode)
                       in-clip? (if (and (vector? clip) (= 4 (count clip)))
                                  (let [[cx cy cw ch] clip]
                                    (fn [x y]
                                      (and (>= x cx) (< x (+ cx cw))
                                           (>= y cy) (< y (+ cy ch)))))
                                  (fn [_ _] true))
                       n-pixels (* width height)
                       eval-frame
                       (loop [idx 0
                              out []]
                         (if (= idx n-pixels)
                           {:status :ok :pixels out}
                           (let [x (rem idx width)
                                 y (quot idx width)
                                 u (/ (+ (double x) 0.5) (double width))
                                 v (/ (+ (double y) 0.5) (double height))
                                 covered? (and (in-clip? x y)
                                               (or (nil? coverage-fn) (boolean (coverage-fn x y))))]
                             (if-not covered?
                               (let [[r g b] (shade/output-rgb [(nth bg-lin 0) (nth bg-lin 1) (nth bg-lin 2)]
                                                               output-transfer)]
                                 (recur (inc idx) (conj out [r g b (nth bg-lin 3)])))
                               (let [px-res
                                     (loop [li 0
                                            acc bg-lin]
                                       (if (= li (count layers'))
                                         {:status :ok :color acc}
                                         (let [layer (nth layers' li)]
                                           (if (= :solid (:kind layer))
                                             (let [src (layer-pixel-in-surface-mode
                                                         (:color layer)
                                                         (= :premultiplied (:alpha-mode layer))
                                                         alpha-mode)]
                                               (recur (inc li) (shade/composite-over alpha-mode src acc)))
                                             (let [lcov (:coverage-fn layer)]
                                               (if (and lcov (not (lcov x y)))
                                                 (recur (inc li) acc)
                                                 (let [{:keys [prep output params uv-param fields samplers
                                                               input-premultiplied?]} layer
                                                       raw-params (cond
                                                                    (fn? params) (params {:x x :y y :u u :v v
                                                                                          :width width :height height})
                                                                    (map? params) params
                                                                    :else {})
                                                       with-uv (if uv-param
                                                                 (assoc raw-params uv-param [u v])
                                                                 raw-params)
                                                       decoded-params (decode-param-inputs
                                                                        with-uv
                                                                        (:input-realizations prep))
                                                       ev (eval-uast-safe (:admitted prep)
                                                                          {:params decoded-params
                                                                           :fields fields
                                                                           :samples samplers})]
                                                   (if (not= :ok (:status ev))
                                                     ev
                                                     (let [rgba (normalize-rgba-linear (get (:outputs ev) output))
                                                           src (layer-pixel-in-surface-mode
                                                                 rgba input-premultiplied? alpha-mode)]
                                                       (recur (inc li) (shade/composite-over alpha-mode src acc)))))))))))]
                                 (if (not= :ok (:status px-res))
                                   px-res
                                   (let [lin (:color px-res)
                                         [r g b] (shade/output-rgb [(nth lin 0) (nth lin 1) (nth lin 2)]
                                                                   output-transfer)]
                                     (recur (inc idx) (conj out [r g b (nth lin 3)])))))))))]
                   (if (not= :ok (:status eval-frame))
                     eval-frame
                     (let [pixels (:pixels eval-frame)]
                       (when (fn? put-pixel!)
                         (loop [idx 0]
                           (when (< idx n-pixels)
                             (put-pixel! (rem idx width) (quot idx width) (nth pixels idx))
                             (recur (inc idx)))))
                       {:status :ok
                        :profile visual-profile
                        :width width
                        :height height
                        :output-transfer output-transfer
                        :alpha-mode alpha-mode
                        :pixels pixels
                        :derivations (vec (keep #(get-in % [:prep :derivation]) layers'))
                        :source-derivations (vec (keep #(get-in % [:prep :source-derivation]) layers'))}))))))))))))


(defn evaluate-visual-compute
  "Evaluate a `:stage :compute` UAST definition element-by-element under
   `:profile/visual` via `dao.postgraphics.uast/evaluate`.

   `dispatch` specifies:
   - `:count`          non-negative integer element count
   - `:params`         uniform parameter map (optional)
   - `:element-params` map of `{param-name [v0 v1 ...]}` OR `(fn [i] {param val})`
   - `:index-param`    optional declared non-uniform integer input name receiving `i`
   - `:fields`         declared field vectors map (optional)
   - `:textures` / `:samples` (optional)

   Refuses `:profile/exact-f32` (`:exact-profile-requires-engine`),
   derivative-bearing shaders (`:derivative-unevaluable`), invalid texture/field
   descriptors (`:invalid-texture` / `:invalid-field`), and any `:uniform true`
   parameter supplied via `:element-params` or `:index-param`
   (`:uniform-param-cannot-vary`)."
  ([source dispatch] (evaluate-visual-compute source dispatch {}))
  ([source dispatch opts]
   (let [opts (if (nil? opts) {} opts)
         dispatch (if (nil? dispatch) {} dispatch)
         opt-check (validate-options opts [:opts])]
     (cond
       (not= :ok (:status opt-check))
       opt-check

       (not (plain-map? dispatch))
       (refuse :invalid-dispatch [:dispatch] "Compute dispatch map must be a plain map")

       (= exact-profile (:profile dispatch))
       (refuse :exact-profile-requires-engine [:dispatch :profile]
               ":profile/exact-f32 must execute exclusively via dao.engine, never through uast/evaluate")

       :else
       (let [n (:count dispatch)]
         (if-not (and (integer/exact-integer? n) (<= 0 n uast/max-field-length))
           (refuse :invalid-compute-count [:dispatch :count]
                   "Visual compute requires a non-negative integer :count within field length limits")
           (let [prep (prepare-or-reverify-source source (assoc opts :expected-stage :compute))]
             (if (not= :ok (:status prep))
               prep
               (let [{:keys [admitted graph input-realizations
                             specialization-key derivation source-derivation]} prep
                     base-params (or (:params dispatch) {})
                     elem-params (:element-params dispatch)
                     index-param (:index-param dispatch)
                     uniform-names (into #{} (comp (filter :uniform) (map :name)) (:inputs graph))
                     field-res (validate-runtime-fields graph (:fields dispatch))
                     samp-res (when (= :ok (:status field-res))
                                (validate-and-prepare-samplers graph dispatch input-realizations))
                     out-names (mapv :name (:outputs graph))]
                 (cond
                   (not (plain-map? base-params))
                   (refuse :invalid-params [:dispatch :params]
                           "Compute :params must be a plain map")

                   (and (some? index-param) (contains? uniform-names index-param))
                   (refuse :uniform-param-cannot-vary [:dispatch :index-param]
                           "Compute :index-param cannot bind a declared :uniform true parameter"
                           {:param index-param})

                   (and (some? elem-params) (not (or (plain-map? elem-params) (fn? elem-params))))
                   (refuse :invalid-element-params [:dispatch :element-params]
                           "Compute :element-params must be a plain map or function")

                   (not= :ok (:status field-res))
                   field-res

                   (not= :ok (:status samp-res))
                   samp-res

                   :else
                   (let [ep-err (when (plain-map? elem-params)
                                  (some (fn [[k vs]]
                                          (cond
                                            (contains? uniform-names k)
                                            (refuse :uniform-param-cannot-vary [:dispatch :element-params k]
                                                    "Declared :uniform true parameter cannot vary per element in :element-params"
                                                    {:param k})

                                            (not (and (vector? vs) (>= (count vs) n)))
                                            (refuse :element-param-length [:dispatch :element-params k]
                                                    "Per-element compute input vector is shorter than :count")

                                            :else nil))
                                        elem-params))]
                     (if ep-err
                       ep-err
                       (let [fields (:fields field-res)
                             samplers (:samplers samp-res)
                             init-outs (into {} (map (fn [k] [k []])) out-names)
                             eval-res
                             (loop [i 0
                                    outs init-outs]
                               (if (= i n)
                                 {:status :ok :outputs outs}
                                 (let [per-elem (cond
                                                  (fn? elem-params) (elem-params i)
                                                  (plain-map? elem-params)
                                                  (reduce-kv (fn [m k vs] (assoc m k (nth vs i)))
                                                             {}
                                                             elem-params)
                                                  :else {})
                                       bad-ep (cond
                                                (not (plain-map? per-elem))
                                                (refuse :invalid-element-params [:dispatch :element-params i]
                                                        "Compute :element-params function must return a plain map")

                                                (some #(contains? uniform-names %) (keys per-elem))
                                                (let [bad-k (first (filter #(contains? uniform-names %) (keys per-elem)))]
                                                  (refuse :uniform-param-cannot-vary [:dispatch :element-params bad-k]
                                                          "Declared :uniform true parameter cannot vary per element in :element-params"
                                                          {:param bad-k}))

                                                :else nil)]
                                   (if bad-ep
                                     bad-ep
                                     (let [raw-p (cond-> (merge base-params per-elem)
                                                   (some? index-param) (assoc index-param i))
                                           decoded-p (decode-param-inputs raw-p input-realizations)
                                           ev (eval-uast-safe admitted {:params decoded-p
                                                                        :fields fields
                                                                        :samples samplers})]
                                       (if (not= :ok (:status ev))
                                         ev
                                         (recur (inc i)
                                                (reduce (fn [m k]
                                                          (update m k conj (get (:outputs ev) k)))
                                                        outs
                                                        out-names))))))))]
                         (if (not= :ok (:status eval-res))
                           eval-res
                           {:status :ok
                            :profile visual-profile
                            :count n
                            :outputs (:outputs eval-res)
                            :specialization-key specialization-key
                            :derivation derivation
                            :source-derivation source-derivation}))))))))))))))


;; =============================================================================
;; Exact Simulation Profile (`:profile/exact-f32`) — Exclusive `dao.engine` Owner
;; =============================================================================

(defn select-compute-backend
  "Delegate upfront backend selection exclusively to `dao.engine/select-backend`
   before tick 0 (v11.md §3.2.1, wgsl §7.1)."
  [stage capabilities]
  (engine/select-backend stage (or capabilities {})))


(defn run-exact-simulation
  "Execute `:profile/exact-f32` simulation ticks exclusively via `dao.engine`
   (`select-backend`, `open-stage`, `submit-tick`, `advect-step-cpu`,
   `apply-result-fact`, `verify-parity`).

   NEVER calls `uast/evaluate` and NEVER duplicates exact binary32 arithmetic.
   Refuses unsupported kernels (anything other than `:hash/advect`), preserves
   upfront CPU selection before tick 0 when exact GPU parity is unavailable,
   always reports `:backend :cpu` honestly when executing on CPU via
   `engine/advect-step-cpu` (never `:backend :wgpu` / `:exact-gpu-verified`),
   and verifies bitwise per-tick parity against `dao.engine`."
  ([stage initial-values] (run-exact-simulation stage initial-values {}))
  ([stage initial-values {:keys [capabilities ticks]
                          :or {capabilities {} ticks []}}]
   (let [capabilities (if (nil? capabilities) {} capabilities)]
     (cond
       (not (plain-map? stage))
       (refuse :invalid-stage [:stage] "Exact simulation stage must be a plain map")

       (some? (bounded-value-check stage))
       (refuse :invalid-stage [:stage] "Exact simulation stage exceeds structural bounds")

       (not (plain-map? capabilities))
       (refuse :invalid-capabilities [:capabilities] "Capabilities must be a plain map")

       (and (contains? stage :mode) (not= :exact (:mode stage)))
       (refuse :exact-profile-requires-exact-mode [:stage :mode]
               ":profile/exact-f32 requires stage :mode :exact")

       (not= :hash/advect (get-in stage [:kernel :definition]))
       (refuse :unsupported-kernel [:stage :kernel :definition]
               "Exact CPU simulation runner supports only :hash/advect kernel"
               {:kernel (get-in stage [:kernel :definition])})

       (not (vector? ticks))
       (refuse :invalid-ticks [:ticks] "Simulation :ticks must be a vector")

       :else
       (let [exact-stage (assoc stage :mode :exact)
             selection (engine/select-backend exact-stage capabilities)
             ;; P2-5: This runner executes exclusively on CPU via
             ;; `engine/advect-step-cpu`. Open the engine stage under honest CPU
             ;; runner capabilities so neither `:state` nor the result ever
             ;; claims `:backend :wgpu` / `:exact-gpu-verified` for CPU execution.
             cpu-caps (assoc capabilities :wgpu-available? false :exact-f32-parity? false)
             effective-reason (if (= :wgpu (:backend selection))
                                :software-cpu-runner
                                (:reason selection))
             opened (engine/open-stage exact-stage initial-values cpu-caps)]
         (if (not= :ok (:status opened))
           opened
           (let [step-result
                 (loop [idx 0
                        state (:state opened)
                        tick-log []
                        history {0 (engine/current-values (:state opened))}]
                   (if (= idx (count ticks))
                     {:status :ok
                      :state state
                      :ticks tick-log
                      :history history}
                     (let [t-spec (nth ticks idx)
                           tick-num (or (:tick t-spec) (inc idx))
                           source-gen (or (:source-generation t-spec)
                                          (:source-generation state)
                                          1)
                           inputs (or (:inputs t-spec)
                                      (if (contains? t-spec :wind)
                                        {:wind (:wind t-spec)}
                                        {}))
                           [s1 dispatch-events]
                           (engine/submit-tick state
                                               {:tick tick-num
                                                :source-retention (get t-spec :source-retention :complete)
                                                :source-generation source-gen
                                                :inputs inputs})
                           pending (:pending-step s1)]
                       (if (nil? pending)
                         {:status :refused
                          :reason :tick-not-dispatched
                          :tick tick-num
                          :state s1
                          :events dispatch-events}
                         (let [prev (engine/current-values s1)
                               step-params (merge {:step (get-in s1 [:stage :step])
                                                   :boundary (get-in s1 [:stage :boundary] :wrap)}
                                                  (when (get-in s1 [:stage :bounds])
                                                    {:bounds (get-in s1 [:stage :bounds])})
                                                  (get-in s1 [:stage :kernel :parameters])
                                                  inputs)
                               next-vals (engine/advect-step-cpu prev step-params)
                               [s2 fact-events]
                               (engine/apply-result-fact
                                 s1
                                 {:tick (:tick pending)
                                  :field-id (:field-id pending)
                                  :generation (:generation pending)
                                  :request-id (:request-id pending)
                                  :status :completed
                                  :acceptance :accepted
                                  :result next-vals})
                               committed (engine/current-values s2)
                               parity (engine/verify-parity :exact next-vals committed)]
                           (if (not= :ok (:status parity))
                             parity
                             (recur (inc idx)
                                    s2
                                    (conj tick-log {:tick tick-num
                                                    :values committed
                                                    :parity parity
                                                    :events (into dispatch-events fact-events)})
                                    (assoc history tick-num committed))))))))]
             (if (not= :ok (:status step-result))
               step-result
               {:status :ok
                :profile exact-profile
                :backend :cpu
                :backend-selection-reason effective-reason
                :state (:state step-result)
                :values (engine/current-values (:state step-result))
                :ticks (:ticks step-result)
                :history (:history step-result)}))))))))


(defn dispatch-compute
  "Profile-governed dual CPU compute dispatcher (§7.1):
   - `:profile/visual`    -> `evaluate-visual-compute` (`dao.postgraphics.uast/evaluate`)
   - `:profile/exact-f32` -> `run-exact-simulation` (exclusively `dao.engine`)

   Refuses any attempt to evaluate `:profile/exact-f32` through UAST with
   `:exact-profile-requires-engine`."
  [profile request]
  (cond
    (not (plain-map? request))
    (refuse :invalid-request [:request] "Compute dispatch request must be a plain map")

    (= visual-profile profile)
    (let [req-opts (if (contains? request :opts) (:opts request) {})]
      (if-not (plain-map? req-opts)
        (refuse :invalid-options [:request :opts] "Compute dispatch :opts must be a plain map")
        (evaluate-visual-compute (:shader request)
                                 (dissoc request :shader :opts)
                                 (assoc req-opts :profile visual-profile))))

    (= exact-profile profile)
    (cond
      (or (contains? request :shader) (not (contains? request :stage)))
      (refuse :exact-profile-requires-engine [:request]
              ":profile/exact-f32 must execute exclusively via a dao.engine :stage, never via uast/evaluate")

      :else
      (run-exact-simulation (:stage request)
                            (:initial-values request)
                            (select-keys request [:capabilities :ticks])))

    :else
    (refuse :unknown-profile [:profile]
            "Compute dispatch requires :profile/visual or :profile/exact-f32"
            {:profile profile})))
