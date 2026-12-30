(ns yang.postgraphics.wgpu
  "Portable material specialization and finite compilation stages."
  (:require [dao.host.bytes :as bytes]
            [dao.jing :as jing]
            [dao.nao.wgpu.command :as command]
            [dao.postgraphics.uast :as uast]
            [dao.postgraphics.world :as world]
            [yang.postgraphics.wgpu.uast :as wgpu-uast]
            [yang.postgraphics.wgpu.draw2d :as ui]
            [yang.postgraphics.wgpu.text :as text]
            [yang.postgraphics.wgpu.packing :as packing]
            [dao.stream.flow :as flow]
            [dao.stream.pipe :as pipe]))


(defn- check
  [ok reason]
  (when-not ok (throw (ex-info (name reason) {:reason reason}))))


(defn address
  [value]
  (try
    (world/address value)
    (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) e
      (let [r (world/refusal-reason e)
            mapped (case r
                     (:nonfinite :unsafe-integer :unsupported-number) :number
                     (:duplicate-key :duplicate-element) :duplicate-key
                     r)]
        (if mapped
          (throw (ex-info (name mapped) (assoc (ex-data e) :reason mapped)))
          (throw e))))))


(defn- program
  [id wgsl bindings]
  (check (<= 1 (count (command/utf8 wgsl)) command/wgsl-max) :module-size)
  {:dao.nao.wgpu/op :dao.nao.wgpu/program
   :dao.nao.wgpu/id id
   :dao.nao.wgpu/wgsl wgsl
   :dao.nao.wgpu/digest (jing/blake3 wgsl)
   :dao.nao.wgpu/bindings bindings
   :dao.nao.wgpu/vertex []})


(def ^:private allowed-admitted-key-keys
  #{:graph :stage :uniformity :constants})


(defn specialization-key
  "Use normalized admission data via `dao.postgraphics.uast/specialization-key`.
   Locked strictly to `:legacy-material-v1` (P1-03). Runtime field and
   parameter values are absent. Preserves the 32-byte vector `:digest` view
   converted explicitly from canonical lowercase hex."
  [admitted options]
  (let [plain-opts? (wgpu-uast/plain-map? options)
        _ (when (and plain-opts?
                     (contains? options :binding-realization)
                     (not= :legacy-material-v1 (:binding-realization options)))
            (throw (ex-info "interface" {:reason :interface
                                         :binding-realization (:binding-realization options)})))
        ok-maps? (and (wgpu-uast/plain-map? admitted)
                      plain-opts?
                      (wgpu-uast/plain-map? (:graph admitted))
                      (wgpu-uast/plain-map? (:key admitted)))
        {:keys [key graph status]} (when ok-maps? admitted)
        {:keys [manifest entry attribute-signature precision features]} (when ok-maps? options)
        ;; P2-04: bounded structural validation over the ENTIRE graph, key, and
        ;; options BEFORE any world/address or world/normalize call!
        bounded-ok? (and ok-maps?
                         (= :ok (:status (wgpu-uast/check-graph-envelope graph)))
                         (nil? (wgpu-uast/bounded-value-check key))
                         (nil? (wgpu-uast/bounded-value-check options)))
        consts-vec? (and bounded-ok?
                         (vector? (get graph :constants []))
                         (every? #(and (wgpu-uast/plain-map? %) (keyword? (:name %)))
                                 (get graph :constants [])))
        inputs-vec? (and bounded-ok?
                         (vector? (:inputs graph))
                         (every? wgpu-uast/plain-map? (:inputs graph)))
        norm-key-consts (when bounded-ok?
                          (try (world/normalize (:constants key))
                               (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) _
                                 ::invalid)))
        norm-graph-consts (when consts-vec?
                            (try (world/normalize (uast/constants-of (get graph :constants [])))
                                 (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) _
                                   ::invalid)))
        graph-addr (when bounded-ok?
                     (try (world/address graph)
                          (catch #?(:jolt Exception :cljd Object :clj Throwable :cljs :default) _
                            nil)))]
    (check (and bounded-ok?
                consts-vec?
                inputs-vec?
                (= status :admitted)
                (= allowed-admitted-key-keys (set (keys key)))
                (some? graph-addr)
                (= (:graph key) graph-addr)
                (= (:stage graph) (:stage key))
                (wgpu-uast/plain-map? (:uniformity key))
                (not= ::invalid norm-key-consts)
                (= norm-key-consts norm-graph-consts)
                (or (keyword? manifest) (and (string? manifest) (pos? (count manifest))))
                entry (= :f32 precision) (set? features) (every? keyword? features)
                (= attribute-signature (mapv (juxt :name :type :uniform) (:inputs graph))))
           :specialization-pins)
    (let [raw-ir (get options :input-realizations {})
          norm-ir (when (map? raw-ir)
                    (into {} (remove (fn [[_ v]] (= :linear v))) raw-ir))
          sk-opts (cond-> (assoc (select-keys options [:manifest :entry :attribute-signature
                                                       :precision :features])
                                 :binding-realization :legacy-material-v1
                                 :output-transfer (get options :output-transfer :linear)
                                 :alpha-mode (get options :alpha-mode :premultiplied))
                    (seq norm-ir) (assoc :input-realizations norm-ir))
          canonical-admitted (assoc admitted
                                    :key {:graph graph-addr
                                          :stage (:stage key)
                                          :uniformity (:uniformity key)
                                          :constants norm-key-consts})
          sk (uast/specialization-key canonical-admitted sk-opts)]
      {:address (:address sk)
       :basis (:basis sk)
       :digest (wgpu-uast/hex->bytes (:digest sk))})))


(def ^:private legacy-binary-ops
  #{:add :sub :mul :div :less :greater :equal :less-equal :greater-equal})


(defn- map-args-reason
  [node-type op]
  (cond
    (= :call node-type)
    (if (contains? legacy-binary-ops op)
      :operand-types
      :unsupported-primitive)

    (= :invoke node-type)
    :call

    :else :call))


(defn- map-admission-reason
  "Translate `dao.postgraphics.uast/admit` diagnostics back to the historical
   `yang.postgraphics.wgpu` refusal vocabulary while retaining full UAST
   diagnostics in `ex-data` (P2-03)."
  [admission-reason diagnostics node-type node-op]
  (let [d (first diagnostics)
        req (:requirement d)
        path (or (:node-path d) (:path d))
        op (or (get-in d [:evidence :op]) node-op)]
    (case admission-reason
      (:effect :captured-function :dynamic-allocation :indirect-call :unknown-node)
      :unsupported-node

      :unbound-field
      (if (= :over req) :loop-bound :field-bounds)

      (:index-integer-required :field-required)
      (cond
        (= :over req) :loop-bound
        (= :args req) (map-args-reason node-type op)
        :else :field-bounds)

      :unproven-index
      (if (contains? (:evidence d) :of) :component :field-bounds)

      (:recursion :function-unresolved :inline-depth-exceeded)
      :call

      (:fold-field-bound :loop-bound :unproven-bound :count-integer-required)
      :loop-bound

      (:work-exceeded :depth-exceeded :complexity-budget)
      :work-limit

      (:unbound-param :unbound-constant :unbound-binding)
      :unbound

      (:unknown-op :derivative-stage :derivative-in-divergent)
      :unsupported-primitive

      :boolean-test
      :branch-type

      (:type :arity :type-mismatch :scalar-required :vector-required)
      (cond
        (= :op req) (if (contains? legacy-binary-ops op)
                      :operand-types
                      :unsupported-primitive)
        (= :test req) :branch-type
        (= :body req) :fold-type
        (= :of req) :component
        (= :args req) (map-args-reason node-type op)
        (and (vector? path) (= 2 (count path)) (= :bodies (first path))) :output
        :else :operand-types)

      :literal-invalid
      :literal

      (or admission-reason :specialization-pins))))


(defn- map-refusal-reason
  [{:keys [reason admission-reason admission-node-type admission-node-op diagnostics]}]
  (case reason
    (:unapproved-specialization :invalid-uniform-array-stride
                                :invalid-stage-interface :unsupported-integer-interpolation
                                :non-host-shareable-type :invalid-input-realizations
                                :invalid-compute-option :invalid-workgroup-size)
    :interface

    :unverified-admission
    (map-admission-reason admission-reason diagnostics admission-node-type admission-node-op)

    reason))


(defn specialize
  "Compile an admitted single-output fragment closure through
   `yang.postgraphics.wgpu.uast/compile-wgsl` locked strictly to
   `:legacy-material-v1` (P1-03). An explicit group zero supplies uniform
   parameters and read-only fields. Other inputs are location arguments. The
   approval pins come from the local generator."
  [admitted options]
  (let [key (specialization-key admitted options)
        compiled (wgpu-uast/compile-wgsl
                   admitted
                   (assoc options :binding-realization :legacy-material-v1))]
    (when-not (= :ok (:status compiled))
      (let [reason (map-refusal-reason compiled)]
        (throw (ex-info (name reason)
                        (cond-> {:reason reason
                                 :diagnostics (:diagnostics compiled)}
                          (:admission-reason compiled)
                          (assoc :admission-reason (:admission-reason compiled)))))))
    (let [wgsl (:wgsl compiled)
          cmd-bindings (mapv (fn [{:keys [group binding kind stage]}]
                               [[group binding] kind #{stage} {}])
                             (:bindings compiled))]
      {:key key
       :freeze (:content-hash compiled)
       :program (program (jing/segment-key key) wgsl cmd-bindings)})))


(defn- compile-member
  [pins {:keys [id dependencies kind value options]}]
  (check (and id (vector? dependencies)) :membership)
  [id (case kind
        :material (specialize value (assoc options :approved (get-in pins [:approvals id])))
        :template (do (check (and (vector? (:steps value)) (vector? (:setup value))) :template) value)
        :path (ui/draw-vertices (assoc value :op/kind :draw/path))
        :indices (packing/index-upload value)
        :glyphs (text/layout-text-runs value)
        :draw2d-programs (do (check (and (nil? value) (nil? options)) :draw2d-programs)
                             (ui/slice-programs))
        :asset value
        (check false :member-kind))])


(defn- compile-set
  [pins members]
  (let [ids (set (map :id members))]
    (check (and (= (count ids) (count members)) (every? pins [:source :profile :interpreter :capabilities])) :membership)
    (loop [todo members artifacts {}]
      (if (seq todo)
        (let [ready? #(every? (partial contains? artifacts) (:dependencies %))
              ready (filterv ready? todo)]
          (check (seq ready) :closure)
          (recur (filterv (complement ready?) todo) (into artifacts (map (partial compile-member pins)) ready)))
        (let [record (assoc pins :artifacts artifacts)]
          (check (<= (bytes/length (jing/canonical-bytes record)) 67108864) :artifact-size)
          [[:artifact (assoc record :output (address record))]
           [:diagnostic {:status :ok :source (:source pins)}]])))))


(defn transform
  "Emit both provisional records at seal or complete. Keep reading so any
   trailing item faults the generation. Consumers commit only a complete
   artifact/diagnostic pair; a complete stream without an artifact means
   premature end."
  [{:keys [pins generation members sealed bytes-used] :as state} item]
  (check (not sealed) :after-seal)
  (check (= generation (:generation item)) :generation)
  (let [total (+ bytes-used (bytes/length (jing/canonical-bytes item)))
        state (assoc state :bytes-used total)]
    (check (<= total 67108864) :generation-size)
    (case (:kind item)
      :complete (do (check (and (empty? members) (vector? (:members item))
                                (<= (count (:members item)) 4096)) :membership)
                    {::flow/state (assoc state :sealed true)
                     ::flow/emit (compile-set pins (:members item))})
      :seal (do (check (= (count members) (:count item)) :seal-count)
                {::flow/state (assoc state :sealed true :members [])
                 ::flow/emit (compile-set pins members)})
      (do (check (< (count members) 4096) :generation-size)
          {::flow/state (update state :members conj item)}))))


(defn stage
  [generation pins]
  (pipe/stateful transform {:pins pins :generation generation :members [] :bytes-used 0}))


(defn lower-ui-fragment
  "Lower a Layer 1 UI World (or `{:world w :physical-placements pp}` compile
   result) into a `dao.nao.wgpu` composer fragment, optionally consuming
   `:physical-placements` for axis-aligned pixel-grid snapping while keeping
   Layer 1 World strictly logical."
  [world-or-compiled opts]
  (ui/lower-ui-fragment world-or-compiled opts))


(defn project
  "Contributor bindings are selected locally. Pass only semantic inputs and
   the pinned view to a contributor. The composer owns the device cursor.
   Optional `:physical-placements` (when valid) is forwarded to contributors
   without mutating the Layer 1 World; malformed placements degrade safely."
  [world {:keys [selection occurrences lowerers resolved-profile physical-placements]}]
  (let [raw-pp (or physical-placements (:physical-placements selection))
        valid-pp (when (ui/valid-physical-placements? raw-pp) raw-pp)
        view (cond-> (select-keys selection [:effective-view :profile :artifacts])
               valid-pp (assoc :physical-placements valid-pp))]
    (if (and (= (:world-addr selection) (:dao.postgraphics/world world))
             (= (:profile selection) (:dao.postgraphics/profile world))
             (every? #(contains? lowerers (get-in % [:node :op/kind])) occurrences))
      (let [parts (mapv (fn [o]
                          ((get lowerers (get-in o [:node :op/kind]))
                           o resolved-profile view))
                        occurrences)]
        (if (every? #(and (vector? (:segments %)) (vector? (:dependencies %)) (vector? (:fragments %))) parts)
          {:status :ok :selection selection :contributions parts}
          {:status :refused :reason :incomplete-contributor}))
      {:status :refused :reason :missing-lowerer})))
