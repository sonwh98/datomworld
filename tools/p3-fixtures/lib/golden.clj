(ns tools.p3-fixtures.golden
  "Workload B's golden outputs and its deliberate negatives.

   The goldens are the CPU reference the gate compares compute against:
   for a rest entry and five animated ticks, every joint's skin matrix in
   binary64 and every vertex's posed position and unit normal in binary32.
   The negatives are complete, hashable fixtures that carry exactly one
   defect each, with the diagnostic their admission must answer.")


(def ^:private f64s tools.p3-fixtures.binw/f64s)
(def ^:private f32s tools.p3-fixtures.binw/f32s)
(def ^:private concat-bytes tools.p3-fixtures.binw/concat-bytes)
(def ^:private evaluate tools.p3-fixtures.fox/evaluate)
(def ^:private scope tools.p3-fixtures.semantic/scope)
(def ^:private stage-space tools.p3-fixtures.semantic/stage-space)
(def ^:private anim-clocks tools.p3-fixtures.semantic/anim-clocks)


(def entries
  "The rest pose and five ticks of the two clips. :keys says whether every
   channel has a key at the tick (:on) or some interpolate (:between)."
  [{:id :rest :clip nil :tick 0 :keys :bind}
   {:id :walk-tick-7 :clip :animation/walk :tick 7 :keys :between}
   {:id :walk-tick-8 :clip :animation/walk :tick 8 :keys :on}
   {:id :walk-tick-9 :clip :animation/walk :tick 9 :keys :between}
   {:id :run-tick-1 :clip :animation/run :tick 1 :keys :between}
   {:id :run-tick-2 :clip :animation/run :tick 2 :keys :on}])


(def tolerances
  "Proposed, for the Architect to pin before any run (v11 §9:536 pins the
   SDR colour tolerance only). A GPU skinning pass works in binary32 in its
   own operation order; the reference is binary64 over the binary32 buffer
   values."
  {:proposed true
   :joint-matrix 1e-6
   :position-m 2e-5
   :normal 2e-5
   :note "Absolute error per component. P3 must pin, replace or ratify these before comparing against them."})


(defn- vectors
  "Every entry's values of key: entries in order, then primitives, then
   vertices."
  [results primitives key]
  (mapcat (fn [result]
            (mapcat (fn [{:keys [id]}]
                      (map key (get-in result [:vertices id])))
                    primitives))
          results))


(defn- extent
  [offset length]
  {:byte-offset offset :byte-stride length :byte-length length})


(defn pose
  "The pose golden. Answers {:model fox :value pose.edn :joints byte[]
   :skin byte[]}. joints.bin holds every entry's skin matrices, joint by
   joint in rig order. skin.bin holds every entry's positions, then every
   entry's normals."
  [model]
  (let [order (get-in model [:rig :order])
        primitives (:primitives model)
        vertex-order (mapv (fn [{:keys [id vertices]}] [id (count vertices)]) primitives)
        results (mapv (fn [{:keys [clip tick]}]
                        (evaluate model
                                  (when clip
                                    (first (filter (fn [candidate] (= clip (:id candidate)))
                                                   (:clips model))))
                                  tick))
                      entries)
        count-entries (count entries)
        joint-entry (* 16 8 (count order))
        vector-entry (* 3 4 (reduce + (map second vertex-order)))
        section (* count-entries vector-entry)
        value {:golden/id :golden/fox-pose
               :workload "B"
               :reference {:implementation "tools/p3-fixtures/lib/fox.clj, evaluate"
                           :arithmetic "binary64 over the binary32 values of fox.bin"
                           :semantics :hash/scene-schema}
               :clock :clock/anim
               :rig :rig/fox
               :joint-matrices {:buffer :buffer/golden-joints
                                :element :f64
                                :arity 16
                                :matrix-layout :column-major-16
                                :meaning :posed-times-inverse-bind
                                :order order}
               :skin {:buffer :buffer/golden-skin
                      :element :f32
                      :arity 3
                      :vertex-order vertex-order
                      :sections {:positions (extent 0 section)
                                 :normals (extent section section)}}
               :entries (mapv (fn [index {:keys [id clip tick keys]} result]
                                {:id id
                                 :clip clip
                                 :tick tick
                                 :time (:time result)
                                 :keys keys
                                 :morph-weights (:weights result)
                                 :joint-matrices (extent (* index joint-entry) joint-entry)
                                 :positions (extent (* index vector-entry) vector-entry)
                                 :normals (extent (+ section (* index vector-entry)) vector-entry)})
                              (range)
                              entries
                              results)
               :tolerances tolerances}]
    {:model model
     :value value
     :joints (f64s (mapcat identity (mapcat (fn [result] (map (:matrices result) order)) results)))
     :skin (concat-bytes [(f32s (mapcat identity (vectors results primitives :position)))
                          (f32s (mapcat identity (vectors results primitives :normal)))])}))


(defn misaligned
  "A minimal triangle whose POSITION accessor starts two bytes into its
   bufferView; a float accessor has to start at a multiple of four. The
   bytes hold the triangle at offset 0, so the declared extent reads finite
   but wrong values and the defect is the alignment alone. The accessor's
   :min and :max declare the misread values, so the bounds rule passes and
   exactly the alignment rule refuses the document. Answers {:bytes byte[]
   :value negative.edn}."
  []
  (let [positions [[0.5 0.25 0.0] [-0.25 0.5 -0.125] [-0.5 -0.25 0.0]]
        data (f32s (mapcat identity positions))
        bytes (concat-bytes [data (byte-array 4)])
        misread (tools.p3-fixtures.binr/rows bytes
                                             {:byte-offset 2
                                              :byte-stride 12
                                              :component-size 4
                                              :arity 3
                                              :count 3
                                              :element :f32})
        columns (apply mapv vector misread)
        document {:asset {:version "2.0"
                          :generator "datom.world tools/p3-fixtures: synthesized, nothing downloaded"
                          :copyright "dao.postgraphics v11 P3 offline fixture"}
                  :scene 0
                  :scenes [{:nodes [0]}]
                  :nodes [{:mesh 0}]
                  :meshes [{:primitives [{:attributes {:POSITION 0} :material 0 :mode 4}]}]
                  :materials [{:name "Triangle"
                               :pbrMetallicRoughness {:baseColorFactor [1 0 0 1]}}]
                  :accessors [{:bufferView 0
                               :byteOffset 2
                               :componentType 5126
                               :count 3
                               :type "VEC3"
                               :min (mapv #(apply min %) columns)
                               :max (mapv #(apply max %) columns)}]
                  :bufferViews [{:buffer 0 :byteOffset 0 :byteLength 40 :target 34962}]
                  :buffers [{:uri "misaligned-buffer.bin" :byteLength 40}]}]
    {:bytes (concat-bytes [data (byte-array 4)])
     :value {:negative/id :negative/misaligned-buffer
             :workload "B"
             :defect "accessor 0 (FLOAT VEC3) starts at byteOffset 2 of its bufferView"
             :document document
             :expected {:stage :structural
                        :source :asset/misaligned-triangle
                        :node-path [:accessors 0 :byteOffset]
                        :requirement :alignment
                        :reason :accessor-misaligned
                        :evidence {:rule "glTF 2.0: accessor.byteOffset must be a multiple of the size of the accessor's component type"
                                   :accessor 0
                                   :byteOffset 2
                                   :componentType 5126
                                   :component-size 4
                                   :triangle-at-offset-0 positions}}}}))


(defn cycle-prototype
  "A closure that is a cycle: a World's orbit instance is of :asset/moon,
   the moon's instance is of :asset/sun, and the sun's instance is of
   :asset/moon again. Each World alone is well formed, in scoped form as a
   closure supplies it; the defect shows only through the prototypes."
  []
  (let [world (fn [root instance prototype]
                (scope {:dao.postgraphics/world root
                        :frame 0
                        :dao.postgraphics/profile :profile/stage
                        :clocks (anim-clocks 0)
                        :space stage-space
                        :roots [{:id instance
                                 :op/kind :scene/instance
                                 :prototype prototype}]
                        :definitions [prototype]
                        :source :src/cycle}))]
    {:value {:negative/id :negative/cycle-prototype
             :workload "B"
             :defect ":orbit instantiates :asset/moon, whose instance instantiates :asset/sun, whose instance instantiates :asset/moon"
             :world (world :root/orbit :orbit :asset/moon)
             :closure {:asset/moon (world :root/moon :moon :asset/sun)
                       :asset/sun (world :root/sun :sun :asset/moon)}
             :expected {:stage :semantic
                        :source :root/orbit
                        :node-path [[:root/orbit :orbit]]
                        :requirement :prototype
                        :reason :composition-cycle
                        :evidence {:rule "v11 §2.1:71: reject cycles in composition"
                                   :chain [:asset/moon :asset/sun :asset/moon]
                                   :occurrence {:root :root/orbit
                                                :path [[:orbit 0] [:moon 0]]
                                                :node-id :sun}}}}}))
