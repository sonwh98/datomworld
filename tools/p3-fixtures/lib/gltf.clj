(ns tools.p3-fixtures.gltf
  "Workload B's binary, its pre-parsed glTF 2.0 document and the semantic
   field table bound to it.

   The document is the glTF JSON as EDN: object keys become keywords with
   their glTF spelling and every value keeps its JSON type, so the integer
   component-type codes and the string enums are the glTF ones. One
   deliberate departure: images are pre-decoded. Each names a bufferView of
   RGBA8 rows under :decoded instead of a PNG or a JPEG, because no gate may
   depend on an image decoder."
  (:require [clojure.string :as str]))


(def ^:private concat-bytes tools.p3-fixtures.binw/concat-bytes)
(def ^:private interleave-rows tools.p3-fixtures.binw/interleave-rows)
(def ^:private f32s tools.p3-fixtures.binw/f32s)
(def ^:private u16s tools.p3-fixtures.binw/u16s)
(def ^:private inverse-binds tools.p3-fixtures.fox/inverse-binds)

(def float-component 5126)
(def ushort-component 5123)
(def array-buffer 34962)
(def element-array-buffer 34963)


(def interpolation-name
  {:linear "LINEAR" :step "STEP" :cubic-spline "CUBICSPLINE"})


(def path-type
  "The glTF accessor type of each animation path's output."
  {:translation "VEC3" :rotation "VEC4" :scale "VEC3" :weights "SCALAR"})


(defn kebab
  "FoxFurBaseColor -> fox-fur-base-color."
  [s]
  (str/lower-case (str/join "-" (re-seq #"[A-Z][a-z0-9]*" s))))


(defn title
  "leg-fl-upper -> LegFlUpper."
  [s]
  (str/join "" (map str/capitalize (str/split s #"-"))))


(defn field-name
  "The field-name part of a glTF vertex attribute."
  [glTF-name]
  (case glTF-name
    :POSITION "position"
    :NORMAL "normal"
    :TANGENT "tangent"
    :TEXCOORD_0 "uv0"
    :JOINTS_0 "joints"
    :WEIGHTS_0 "weights"
    :_HEAT "heat"
    (name glTF-name)))


(def attribute-name
  "The §3.2 semantic name each glTF vertex attribute binds to."
  {:POSITION :position
   :NORMAL :normal
   :TANGENT :tangent
   :TEXCOORD_0 :uv/set0
   :JOINTS_0 :joints
   :WEIGHTS_0 :weights
   :_HEAT :sim/heat})


(def vertex-layouts
  "For each primitive, whether its vertices are interleaved in one
   bufferView (with a byte stride) or each attribute has its own view, and
   its attributes in buffer order as [glTF-name vertex-key component-type
   type]."
  {:body {:interleaved? true
          :attributes [[:POSITION :position float-component "VEC3"]
                       [:NORMAL :normal float-component "VEC3"]
                       [:TANGENT :tangent float-component "VEC4"]
                       [:TEXCOORD_0 :uv float-component "VEC2"]
                       [:JOINTS_0 :joints ushort-component "VEC4"]
                       [:WEIGHTS_0 :weights float-component "VEC4"]]}
   :eyes {:interleaved? false
          :attributes [[:POSITION :position float-component "VEC3"]
                       [:NORMAL :normal float-component "VEC3"]
                       [:JOINTS_0 :joints ushort-component "VEC4"]
                       [:WEIGHTS_0 :weights float-component "VEC4"]]}
   :collar {:interleaved? true
            :attributes [[:POSITION :position float-component "VEC3"]
                         [:NORMAL :normal float-component "VEC3"]
                         [:JOINTS_0 :joints ushort-component "VEC4"]
                         [:WEIGHTS_0 :weights float-component "VEC4"]
                         [:_HEAT :heat float-component "SCALAR"]]}
   :charm {:interleaved? false
           :attributes [[:POSITION :position float-component "VEC3"]
                        [:NORMAL :normal float-component "VEC3"]
                        [:JOINTS_0 :joints ushort-component "VEC4"]
                        [:WEIGHTS_0 :weights float-component "VEC4"]]}
   :ear-inner {:interleaved? true
               :attributes [[:POSITION :position float-component "VEC3"]
                            [:NORMAL :normal float-component "VEC3"]
                            [:TEXCOORD_0 :uv float-component "VEC2"]
                            [:JOINTS_0 :joints ushort-component "VEC4"]
                            [:WEIGHTS_0 :weights float-component "VEC4"]]}})


(defn arity
  [type]
  ({"SCALAR" 1 "VEC2" 2 "VEC3" 3 "VEC4" 4 "MAT4" 16} type))


(defn component-size
  [component-type]
  ({float-component 4 ushort-component 2} component-type))


;; ---------------------------------------------------------------------------
;; The accessor registry
;; ---------------------------------------------------------------------------

(defn registry
  "An empty registry: bufferView items to pack, the glTF accessors, and
   beside each accessor (never inside it) what it is."
  []
  {:items [] :accessors [] :meta [] :primitives {}})


(defn- add-view
  "Append a bufferView item. Answers [state view-index]."
  [state data target stride]
  [(update state :items conj {:data data :target target :stride stride})
   (count (:items state))])


(defn- add-accessor
  "Answers [state accessor-index]."
  [state view byte-offset component-type type element-count meta]
  (let [index (count (:accessors state))]
    [(-> state
         (update :accessors
                 conj
                 {:bufferView view
                  :byteOffset byte-offset
                  :componentType component-type
                  :type type
                  :count element-count})
         (update :meta conj meta))
     index]))


(defn- with-bounds
  "The least and greatest value of each component as the accessor's min and
   max."
  [state index rows]
  (assoc-in state
            [:accessors index]
            (-> (:accessors state)
                (nth index)
                (assoc :min (apply mapv min rows) :max (apply mapv max rows)))))


(defn- encode
  "The little-endian bytes of one attribute value: a scalar or a vector."
  [component-type value]
  (let [value (if (sequential? value) value [value])]
    (case component-type
      5126 (f32s value)
      5123 (u16s value))))


(defn- put-attribute
  "One accessor for the vertex attribute at offset of view."
  [state view offset primitive-id glTF-name component-type type count]
  (add-accessor state
                view
                offset
                component-type
                type
                count
                {:alias (keyword "field"
                                 (str (name primitive-id) "-"
                                      (field-name glTF-name)))
                 :domain :vertex}))


(defn- put-interleaved
  "One bufferView with a row per vertex; an accessor per attribute at its
   offset in the row."
  [state {:keys [id vertices]} attributes]
  (let [row (fn [vertex]
              (concat-bytes (map (fn [[_ key component-type _]]
                                   (encode component-type (key vertex)))
                                 attributes)))
        data (interleave-rows row vertices)
        widths (map (fn [[_ _ component-type type]]
                      (* (component-size component-type) (arity type)))
                    attributes)
        offsets (vec (reductions + 0 widths))
        [state view] (add-view state data array-buffer (apply + widths))]
    (reduce (fn [[state bound] [index [glTF-name _ component-type type]]]
              (let [[state accessor] (put-attribute state
                                                    view
                                                    (offsets index)
                                                    id
                                                    glTF-name
                                                    component-type
                                                    type
                                                    (count vertices))
                    state (if (= :POSITION glTF-name)
                            (with-bounds state accessor (map :position vertices))
                            state)]
                [state (assoc bound glTF-name accessor)]))
            [state {}]
            (map-indexed vector attributes))))


(defn- put-separate
  "One tightly packed bufferView per attribute."
  [state {:keys [id vertices]} attributes]
  (reduce (fn [[state bound] [glTF-name key component-type type]]
            (let [data (concat-bytes (map (fn [vertex] (encode component-type (key vertex)))
                                          vertices))
                  [state view] (add-view state data array-buffer nil)
                  [state accessor] (put-attribute state
                                                  view
                                                  0
                                                  id
                                                  glTF-name
                                                  component-type
                                                  type
                                                  (count vertices))
                  state (if (= :POSITION glTF-name)
                          (with-bounds state accessor (map :position vertices))
                          state)]
              [state (assoc bound glTF-name accessor)]))
          [state {}]
          attributes))


(defn- put-morph
  "The POSITION deltas of a primitive's one morph target."
  [state {:keys [id vertices morph morph-target]}]
  (let [deltas (mapv :position morph-target)
        [state view] (add-view state
                               (f32s (mapcat identity deltas))
                               array-buffer
                               nil)
        [state index] (add-accessor state
                                    view
                                    0
                                    float-component
                                    "VEC3"
                                    (count vertices)
                                    {:alias (keyword "field"
                                                     (str (name id) "-" (name morph) "-position"))
                                     :domain :vertex})]
    [(with-bounds state index deltas) index]))


(defn- put-indices
  [state {:keys [id indices]}]
  (let [[state view] (add-view state (u16s indices) element-array-buffer nil)
        [state index] (add-accessor state
                                    view
                                    0
                                    ushort-component
                                    "SCALAR"
                                    (count indices)
                                    {:alias (keyword "field" (str (name id) "-index"))
                                     :domain :triangle})]
    [state index]))


(defn- put-inverse-binds
  [state matrices]
  (let [[state view] (add-view state (f32s (mapcat identity matrices)) nil nil)
        [state index] (add-accessor state
                                    view
                                    0
                                    float-component
                                    "MAT4"
                                    (count matrices)
                                    {:alias :field/fox-inverse-bind :domain :joint})]
    [state index]))


(defn- put-floats
  "A tightly packed float view holding flat, the numbers of one accessor:
   count elements of type. bounds, when given, are the elements to take the
   accessor's min and max from."
  [state flat type count alias bounds]
  (let [[state view] (add-view state (f32s flat) nil nil)
        [state index] (add-accessor state
                                    view
                                    0
                                    float-component
                                    type
                                    count
                                    {:alias alias :domain :key})]
    [(if bounds (with-bounds state index bounds) state)
     index]))


(defn- put-channel
  "The two accessors of an animation channel: its key times, and its output.
   A CUBICSPLINE output holds an in-tangent, the value and an out-tangent
   per key, so it has three times the components and no min and max."
  [state {:keys [id node path interpolation times values in-tangents out-tangents]} clip]
  (let [stem (str (name clip) "-" (name node) "-" (name path))
        type (path-type path)
        scalar (= "SCALAR" type)
        cubic (= :cubic-spline interpolation)
        [state input] (put-floats state
                                  times
                                  "SCALAR"
                                  (count times)
                                  (keyword "field" (str stem "-time"))
                                  (mapv vector times))
        flat (if cubic
               (mapcat concat in-tangents values out-tangents)
               (if scalar (mapv first values) (mapcat identity values)))
        [state output] (put-floats state
                                   flat
                                   type
                                   (count values)
                                   (keyword "field" stem)
                                   (and (not cubic) values))]
    [state
     (cond-> {:id id :node node :path path :input input :output output}
       interpolation (assoc :interpolation interpolation)
       cubic (assoc :tangent-layout :in-tangent-value-out-tangent))]))


(defn layout
  "The buffer plan of the fox: the bufferView items to pack, the glTF
   accessors, and beside each accessor the semantic field it is bound to."
  [{:keys [rig primitives clips]}]
  (let [state (reduce (fn [state primitive]
                        (let [[state attributes] ((if (get-in vertex-layouts
                                                              [(:id primitive) :interleaved?])
                                                    put-interleaved
                                                    put-separate)
                                                  state
                                                  primitive
                                                  (get-in vertex-layouts [(:id primitive) :attributes]))
                              [state morph] (put-morph state primitive)
                              [state indices] (put-indices state primitive)]
                          (assoc-in state
                                    [:primitives (:id primitive)]
                                    {:attributes attributes :morph morph :indices indices})))
                      (registry)
                      primitives)
        [state inverse-bind] (put-inverse-binds state (inverse-binds rig))
        [state animations]
        (reduce (fn [[state animations] clip]
                  (let [[state samplers]
                        (reduce (fn [[state samplers] channel]
                                  (let [[state sampler] (put-channel state channel (:id clip))]
                                    [state (conj samplers sampler)]))
                                [state []]
                                (:channels clip))]
                    [state (conj animations {:id (:id clip)
                                             :name (:name clip)
                                             :samplers samplers})]))
                [state []]
                clips)]
    {:items (:items state)
     :accessors (:accessors state)
     :meta (:meta state)
     :primitives (:primitives state)
     :inverse-bind inverse-bind
     :animations animations}))


;; ---------------------------------------------------------------------------
;; The document
;; ---------------------------------------------------------------------------

(def material-ids
  "The glTF materials in index order."
  [:fur :eye :collar :charm :ear-inner])


(def materials
  "The glTF materials, in index order, with the KHR extensions a fox-style
   asset carries: clearcoat, sheen, emissive strength, transmission and ior."
  [{:name "FoxFur"
    :pbrMetallicRoughness {:baseColorTexture {:index 0}
                           :metallicRoughnessTexture {:index 1}
                           :metallicFactor 1.0
                           :roughnessFactor 1.0}
    :normalTexture {:index 2 :scale 1.0}
    :occlusionTexture {:index 3 :strength 1.0}
    :alphaMode "MASK"
    :alphaCutoff 0.5
    :doubleSided false}
   {:name "FoxEye"
    :pbrMetallicRoughness {:baseColorFactor [0.62 0.42 0.12 1.0]
                           :metallicFactor 0.0
                           :roughnessFactor 0.08}
    :extensions {:KHR_materials_clearcoat {:clearcoatFactor 0.9
                                           :clearcoatRoughnessFactor 0.06}}
    :alphaMode "OPAQUE"
    :doubleSided false}
   {:name "FoxCollar"
    :pbrMetallicRoughness {:baseColorFactor [0.078 0.09 0.11 1.0]
                           :metallicFactor 0.0
                           :roughnessFactor 0.35}
    :extensions {:KHR_materials_sheen {:sheenColorFactor [0.3 0.4 0.9 1.0]
                                       :sheenRoughnessFactor 0.4}
                 :KHR_materials_emissive_strength {:emissiveStrength 2.5}}
    :emissiveFactor [1.0 0.45 0.1]
    :alphaMode "OPAQUE"
    :doubleSided false}
   {:name "FoxCharm"
    :pbrMetallicRoughness {:baseColorFactor [0.9 0.95 1.0 1.0]
                           :metallicFactor 0.0
                           :roughnessFactor 0.1}
    :extensions {:KHR_materials_transmission {:transmissionFactor 0.9}
                 :KHR_materials_ior {:ior 1.5}}
    :alphaMode "BLEND"
    :doubleSided false}
   {:name "FoxEarInner"
    :pbrMetallicRoughness {:baseColorFactor [0.145 0.094 0.078 1.0]
                           :metallicFactor 0.0
                           :roughnessFactor 0.9}
    :alphaMode "OPAQUE"
    :doubleSided true}])


(def samplers
  [{:magFilter 9729 :minFilter 9987 :wrapS 10497 :wrapT 10497}
   {:magFilter 9729 :minFilter 9986 :wrapS 33071 :wrapT 33071}])


(def extensions
  ["KHR_materials_clearcoat"
   "KHR_materials_emissive_strength"
   "KHR_materials_ior"
   "KHR_materials_sheen"
   "KHR_materials_transmission"])


(defn texture-file
  "The file a decoded texture lives in, relative to the glTF document."
  [texture]
  (str "textures/" (:name texture) ".rgba8"))


(defn document
  "The pre-parsed glTF 2.0 document: buffer 0 is fox.bin of buffer-length
   bytes (its packed bufferViews given), buffers 1.. hold the decoded
   textures."
  [fox {:keys [accessors animations inverse-bind] :as plan} views textures buffer-length]
  (let [{:keys [rig primitives]} fox
        joint-count (count (:order rig))
        primitive-ids (mapv :id primitives)
        node-of (fn [target]
                  (or (get-in rig [:index target])
                      (+ joint-count (.indexOf ^clojure.lang.PersistentVector primitive-ids target))))
        children (reduce (fn [acc joint]
                           (if-let [parent (get-in rig [:joints joint :parent])]
                             (update acc (get-in rig [:index parent]) (fnil conj []) (get-in rig [:index joint]))
                             acc))
                         {}
                         (:order rig))
        joint-node (fn [joint]
                     (let [{:keys [local-t local-r local-s]} (get-in rig [:joints joint])
                           index (get-in rig [:index joint])]
                       (cond-> {:name (title (name joint))
                                :translation local-t
                                :rotation local-r
                                :scale local-s}
                         (children index) (assoc :children (children index)))))]
    {:asset {:version "2.0"
             :generator "datom.world tools/p3-fixtures: synthesized, nothing downloaded"
             :copyright "dao.postgraphics v11 P3 offline fixture"}
     :scene 0
     :scenes [{:name "Fox"
               :nodes (into [(get-in rig [:index :root])]
                            (range joint-count (+ joint-count (count primitives))))}]
     :nodes (into (mapv joint-node (:order rig))
                  (map-indexed (fn [index primitive]
                                 {:name (:name primitive) :mesh index :skin 0 :weights [0]})
                               primitives))
     :meshes (mapv (fn [primitive]
                     (let [{:keys [attributes morph indices]}
                           (get-in plan [:primitives (:id primitive)])]
                       {:name (:name primitive)
                        :primitives [{:attributes attributes
                                      :indices indices
                                      :material (.indexOf ^clojure.lang.PersistentVector
                                                 material-ids
                                                          (:material primitive))
                                      :mode 4
                                      :targets [{:POSITION morph}]}]}))
                   primitives)
     :skins [{:name "FoxRig"
              :joints (vec (range joint-count))
              :inverseBindMatrices inverse-bind
              :skeleton (get-in rig [:index :root])}]
     :animations (mapv (fn [{:keys [samplers] :as animation}]
                         {:name (:name animation)
                          :samplers (mapv (fn [{:keys [input interpolation output]}]
                                            {:input input
                                             :interpolation (interpolation-name interpolation)
                                             :output output})
                                          samplers)
                          :channels (mapv (fn [index {:keys [node path]}]
                                            {:sampler index
                                             :target {:node (node-of node) :path (name path)}})
                                          (range)
                                          samplers)})
                       animations)
     :materials materials
     :images (mapv (fn [index texture]
                     {:name (:name texture)
                      :bufferView (+ (count views) index)
                      :decoded {:format "RGBA8" :extent (:extent texture)}})
                   (range)
                   textures)
     :textures (mapv (fn [index texture]
                       {:sampler (if (= 1 (first (:extent texture))) 1 0)
                        :source index})
                     (range)
                     textures)
     :samplers samplers
     :accessors accessors
     :bufferViews (into (mapv (fn [{:keys [byteOffset byteLength byteStride target]}]
                                (cond-> {:buffer 0 :byteOffset byteOffset :byteLength byteLength}
                                  target (assoc :target target)
                                  byteStride (assoc :byteStride byteStride)))
                              views)
                        (mapv (fn [index texture]
                                {:buffer (inc index)
                                 :byteOffset 0
                                 :byteLength (alength ^bytes (:pixels texture))})
                              (range)
                              textures))
     :buffers (into [{:uri "fox.bin" :byteLength buffer-length}]
                    (mapv (fn [texture]
                            {:uri (texture-file texture)
                             :byteLength (alength ^bytes (:pixels texture))})
                          textures))
     :extensionsUsed extensions
     :extensionsRequired extensions}))


;; ---------------------------------------------------------------------------
;; The semantic field table and the binding cross-walk
;; ---------------------------------------------------------------------------

(defn fields
  "The semantic field table, one definition per accessor keyed by the
   alias it is bound to. views are the packed bufferViews of fox.bin."
  [{:keys [accessors meta]} views]
  (into {}
        (map-indexed (fn [index accessor]
                       (let [{:keys [alias domain]} (nth meta index)
                             view (nth views (:bufferView accessor))
                             size (* (component-size (:componentType accessor))
                                     (arity (:type accessor)))
                             stride (:byteStride view size)]
                         [alias
                          (cond-> {:element ({float-component :f32 ushort-component :u16}
                                             (:componentType accessor))
                                   :arity (arity (:type accessor))
                                   :count (:count accessor)
                                   :domain domain
                                   :layout {:buffer :buffer/fox
                                            :byte-offset (+ (:byteOffset view)
                                                            (:byteOffset accessor))
                                            :byte-stride stride
                                            :byte-length (+ (* stride (dec (:count accessor)))
                                                            size)}
                                   :source {:bufferView (:bufferView accessor)
                                            :accessor index}}
                            (:min accessor)
                            (assoc :bounds {:min (:min accessor) :max (:max accessor)}))]))
                     accessors)))


(def slot-map
  "glTF material members and the §3.2 material key each one maps to."
  [{:gltf [:pbrMetallicRoughness :baseColorTexture] :semantic :base-color}
   {:gltf [:pbrMetallicRoughness :metallicFactor] :semantic :metallic}
   {:gltf [:pbrMetallicRoughness :roughnessFactor] :semantic :roughness}
   {:gltf [:normalTexture :index] :semantic :normal}
   {:gltf [:occlusionTexture :index] :semantic :occlusion}
   {:gltf [:alphaMode] :semantic :alpha-mode}
   {:gltf [:alphaCutoff] :semantic :alpha-cutoff}
   {:gltf [:doubleSided] :semantic :double-sided?}
   {:gltf [:extensions :KHR_materials_clearcoat :clearcoatFactor] :semantic :clearcoat}
   {:gltf [:extensions :KHR_materials_transmission :transmissionFactor]
    :semantic :transmission}
   {:gltf [:extensions :KHR_materials_sheen :sheenRoughnessFactor] :semantic :sheen}])


(def unbound
  "glTF members the §3.2 material has no key for, so that no semantic
   binding carries them."
  [{:members [[:pbrMetallicRoughness :metallicRoughnessTexture]]
    :materials [0]
    :note "§3.2:172-176 binds :metallic and :roughness as scalars only: a per-texel metallic-roughness texture has no slot."}
   {:members [[:pbrMetallicRoughness :baseColorFactor]]
    :materials [0]
    :note "A base-colour factor beside the texture has no slot. Every factor here is white, so nothing is lost."}
   {:members [[:normalTexture :scale] [:occlusionTexture :strength]]
    :materials [0]
    :note "Normal-map and occlusion strengths have no slot."}
   {:members [[:emissiveFactor] [:extensions :KHR_materials_emissive_strength]]
    :materials [2]
    :note "An emissive texture or factor has no slot: §3.2:175 carries emissive as a closure, :emissive {:definition :hash/heat-ramp :inputs {...}}."}
   {:members [[:extensions :KHR_materials_sheen :sheenColorFactor]
              [:extensions :KHR_materials_ior :ior]
              [:extensions :KHR_materials_clearcoat :clearcoatRoughnessFactor]]
    :materials [1 2 3]
    :note "Sheen colour, index of refraction and clearcoat roughness have no slot."}
   {:members [[:textures :sampler] [:textures :source]]
    :materials [0 4]
    :note "Sampler state (filters, wrapping) and the texture coordinate set a texture samples from have no slot."}])


(def authored
  "Semantic bindings no glTF member supplies."
  [{:binding [:ear-inner :material :model]
    :value :material/velvet
    :note "The profile's second :models slot. The glTF material is a plain metallic-roughness surface; the semantic binding replaces its scattering model, as §3.2:194 lets an admitted closure do."}
   {:binding [:collar :material :emissive]
    :value {:definition :hash/heat-ramp :inputs {:heat :sim/heat}}
    :from-attribute :_HEAT
    :note "The custom vertex attribute _HEAT (glTF custom attributes are underscore-prefixed) feeds the emissive closure."}
   {:binding [:body :morphs 0 :weight]
    :value 0.35
    :animated-by [:animation/walk :body :weights]
    :note "§3.2:174 carries a morph weight as a plain number. The glTF weight channel animates it; the semantic instance states the weight of the authored frame."}])


(defn bindings
  "The cross-walk between the glTF indices and the semantic aliases, with
   what only one of the two sides can express."
  [{:keys [accessors meta]} {:keys [primitives clips]} textures]
  {:binding/id :binding/fox
   :document :asset/fox.gltf
   :buffer :buffer/fox
   :byte-order :little-endian
   :accessors (into {} (map-indexed (fn [index _] [index (:alias (nth meta index))]) accessors))
   :meshes (into {} (map-indexed (fn [index primitive]
                                   [index (keyword "mesh" (kebab (:name primitive)))])
                                 primitives))
   :skins {0 :rig/fox}
   :animations (into {} (map-indexed (fn [index clip] [index (:id clip)]) clips))
   :materials (into {} (map-indexed (fn [index id] [index id]) material-ids))
   :images (into {} (map-indexed (fn [index texture]
                                   [index (keyword "image" (kebab (:name texture)))])
                                 textures))
   :slot-map slot-map
   :authored authored
   :unbound unbound})
