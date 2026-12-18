(ns tools.p3-fixtures.verify-gltf
  "The glTF 2.0 rules validate.clj holds a pre-parsed document to, written
   from the specification and apart from the preparation tool. Each rule
   answers a keyword and its evidence, so a negative fixture can be shown
   to break exactly the rule it was built to break."
  (:require [clojure.string :as str]))


(def component-sizes
  {5120 1 5121 1 5122 2 5123 2 5125 4 5126 4})


(def component-elements
  {5120 :i8 5121 :u8 5122 :i16 5123 :u16 5125 :u32 5126 :f32})


(def readable-elements
  "The component types this reader decodes: the two the fixture family
   uses. Another is refused, not skipped."
  #{:u16 :u8 :f32})


(def arities
  {"SCALAR" 1 "VEC2" 2 "VEC3" 3 "VEC4" 4 "MAT2" 4 "MAT3" 9 "MAT4" 16})


(def attribute-rules
  "The component type and type of each vertex attribute the fixture family
   uses: glTF 2.0 requires FLOAT VEC3 positions and normals, a FLOAT VEC4
   tangent whose w is +1 or -1, and UNSIGNED_BYTE or UNSIGNED_SHORT VEC4
   joints."
  {:POSITION [5126 "VEC3"]
   :NORMAL [5126 "VEC3"]
   :TANGENT [5126 "VEC4"]
   :TEXCOORD_0 [5126 "VEC2"]
   :JOINTS_0 [5123 "VEC4"]
   :WEIGHTS_0 [5126 "VEC4"]
   :_HEAT [5126 "SCALAR"]})


(def target-attributes
  #{:POSITION :NORMAL :TANGENT})


(def path-types
  "By target path. Object keys and attribute and extension names are
   keywords once the JSON is EDN; enum values, a target's path among them,
   stay strings."
  {"translation" [5126 "VEC3"]
   "rotation" [5126 "VEC4"]
   "scale" [5126 "VEC3"]})


(def paths
  "Every animation channel target path of glTF 2.0. A weights channel
   drives a node's morph targets."
  #{"translation" "rotation" "scale" "weights"})


(def interpolations
  #{"LINEAR" "STEP" "CUBICSPLINE"})


(def weight-sum-tolerance 1e-5)
(def unit-tolerance 1e-4)


;; ---------------------------------------------------------------------------
;; Small predicates
;; ---------------------------------------------------------------------------

(defn- finite?
  [x]
  (and (number? x) (Double/isFinite (double x))))


(defn- norm
  [xs]
  (Math/sqrt (reduce + (map #(* % %) xs))))


(defn- vec-of
  [n pred x]
  (and (vector? x) (= n (count x)) (every? pred x)))


(defn- within?
  [x lo hi]
  (and (number? x) (<= lo x hi)))


(defn- all-finite
  [rows]
  (every? (fn [row] (every? finite? row)) rows))


(defn unit
  "A finite number in [0 1]."
  [x]
  (and (finite? x) (<= 0 x 1)))


;; ---------------------------------------------------------------------------
;; Reading accessors
;; ---------------------------------------------------------------------------

(defn accessor-extent
  "Where accessor a of document lies in its buffer: byte-offset, the
   byte-stride between elements, the sizes, and the length of its view.
   nil without a bufferView, or with a component type or type this reader
   does not know."
  [document a]
  (let [view (get-in document [:bufferViews (:bufferView a)])
        size (component-sizes (:componentType a))
        arity (arities (:type a))]
    (when (and view size arity (:count a))
      (let [element (* size arity)]
        {:byte-offset (+ (:byteOffset view 0) (:byteOffset a 0))
         :byte-stride (:byteStride view element)
         :component-size size
         :element-size element
         :arity arity
         :count (:count a)
         :element (component-elements (:componentType a))
         :view-length (:byteLength view)
         :view (:bufferView a)
         :buffer (:buffer view)}))))


(defn accessor-rows
  "The elements of accessor a as a vector of vectors, each of width times
   the accessor's arity (a CUBICSPLINE output holds three per key), or nil
   when they cannot be read: an unknown component type, a missing buffer
   or an extent that runs past its view's buffer."
  ([document buffers a]
   (accessor-rows document buffers a 1))
  ([document buffers a width]
   (when-let [extent (accessor-extent document a)]
     (when (and (readable-elements (:element extent)) (buffers (:buffer extent)))
       (try
         (tools.p3-fixtures.binr/rows (buffers (:buffer extent))
                                      (assoc extent :arity (* width (:arity extent))))
         (catch IndexOutOfBoundsException _
           nil)
         (catch Exception _
           nil))))))


;; ---------------------------------------------------------------------------
;; Rule recorders, one per section
;; ---------------------------------------------------------------------------

(defn- check-buffers
  [one document buffers]
  (doseq [[i buffer] (map-indexed vector (:buffers document))]
    (let [^bytes bytes (buffers i)
          length (:byteLength buffer)]
      (one :buffer-present (some? bytes) {:buffer i :uri (:uri buffer)})
      (when (and bytes (number? length))
        (one :buffer-bytes (and (pos? length)
                                (<= length (alength bytes))
                                (< (- (alength bytes) length) 4))
             {:buffer i :declared length :file (alength bytes)})))))


(defn- check-views
  [one document]
  (let [count-buffers (count (:buffers document))]
    (doseq [[i view] (map-indexed vector (:bufferViews document))]
      (let [offset (:byteOffset view 0)
            length (:byteLength view)
            capacity (get-in document [:buffers (:buffer view) :byteLength])
            stride (:byteStride view)]
        (one :view-buffer (within? (:buffer view) 0 (dec count-buffers))
             {:bufferView i :buffer (:buffer view)})
        (one :view-offset (and (integer? offset) (<= 0 offset) (zero? (mod offset 4)))
             {:bufferView i :byteOffset offset})
        (one :view-extent (and (number? length) (pos? length) (number? capacity)
                               (<= (+ offset length) capacity))
             {:bufferView i :end (+ offset length) :buffer capacity})
        (when stride
          (one :view-stride (and (<= 4 stride 252) (zero? (mod stride 4)))
               {:bufferView i :byteStride stride}))
        (when (:target view)
          (one :view-target (contains? #{34962 34963} (:target view))
               {:bufferView i :target (:target view)}))))))


(defn- cubic-outputs
  "The accessors that serve as the output of a CUBICSPLINE sampler: each of
   their elements holds an in-tangent, a value and an out-tangent."
  [document]
  (set (for [animation (:animations document)
             sampler (:samplers animation)
             :when (= "CUBICSPLINE" (:interpolation sampler))]
         (:output sampler))))


(defn- check-accessors
  [one document]
  (let [views (vec (:bufferViews document))
        cubic (cubic-outputs document)]
    (doseq [[i a] (map-indexed vector (:accessors document))]
      (let [size (component-sizes (:componentType a))
            arity (arities (:type a))
            count (:count a)
            own (:byteOffset a 0)]
        (one :accessor-component-type (some? size) {:accessor i :componentType (:componentType a)})
        (one :accessor-type (some? arity) {:accessor i :type (:type a)})
        (one :accessor-count (and (integer? count) (pos? count)) {:accessor i :count count})
        (one :accessor-sparse (not (:sparse a)) {:accessor i})
        (one :accessor-view (integer? (:bufferView a)) {:accessor i :bufferView (:bufferView a)})
        (when (and size (integer? own))
          (one :accessor-misaligned (zero? (mod own size))
               {:accessor i :byteOffset own :componentType (:componentType a) :component-size size}))
        (when-let [extent (and (not (:sparse a)) (accessor-extent document a))]
          (let [elements (* count (if (cubic i) 3 1))
                end (+ (:byte-offset extent)
                       (* (dec elements) (:byte-stride extent))
                       (:element-size extent))]
            (one :accessor-extent (<= end (+ (get-in views [(:view extent) :byteOffset] 0)
                                             (:view-length extent)))
                 {:accessor i :end end :view (:view extent) :view-length (:view-length extent)})
            (when (:byteStride (nth views (:view extent) {}))
              (one :accessor-stride (<= (+ own (:element-size extent)) (:byte-stride extent))
                   {:accessor i :byteOffset own :element-size (:element-size extent)
                    :byteStride (:byte-stride extent)}))))))))


(defn- parent-map
  "{child parent} of a document's node hierarchy."
  [nodes]
  (into {}
        (for [[i node] (map-indexed vector nodes)
              child (:children node)]
          [child i])))


(defn- ancestor?
  "Whether candidate is node or one of its ancestors."
  [parents node candidate]
  (loop [at node seen #{}]
    (cond
      (= at candidate) true
      (or (nil? at) (contains? seen at)) false
      :else (recur (parents at) (conj seen at)))))


(defn- check-nodes
  [one document]
  (let [nodes (vec (:nodes document))
        count-nodes (count nodes)
        exists? (fn [i] (and (integer? i) (<= 0 i (dec count-nodes))))
        parents (parent-map nodes)
        appearances (frequencies (mapcat :children (filter :children nodes)))
        scene (get-in document [:scenes (:scene document 0)])
        roots (set (:nodes scene))]
    (doseq [i (:nodes scene)]
      (one :scene-node (exists? i) {:scene (:scene document 0) :node i}))
    (doseq [[i node] (map-indexed vector nodes)]
      (doseq [child (:children node)]
        (one :node-child (and (exists? child) (not= child i)) {:node i :child child})
        (one :node-single-parent (= 1 (appearances child)) {:node child :parents (appearances child)}))
      (when (:children node)
        (one :node-children-unique (apply distinct? (:children node)) {:node i}))
      (when (:mesh node)
        (one :node-mesh (within? (:mesh node) 0 (dec (count (:meshes document))))
             {:node i :mesh (:mesh node)}))
      (when (:skin node)
        (one :node-skin (within? (:skin node) 0 (dec (count (:skins document))))
             {:node i :skin (:skin node)}))
      (when (and (:mesh node) (:weights node))
        (let [targets (count (get-in document [:meshes (:mesh node) :primitives 0 :targets]))]
          (one :node-weights (and (pos? targets) (= targets (count (:weights node))))
               {:node i :weights (:weights node) :targets targets})))
      (when (contains? node :rotation)
        (one :node-rotation (and (vec-of 4 finite? (:rotation node))
                                 (<= (Math/abs (- 1.0 (norm (:rotation node)))) unit-tolerance))
             {:node i :rotation (:rotation node)}))
      (when (contains? node :scale)
        (one :node-scale (and (vec-of 3 finite? (:scale node))
                              (every? pos? (map #(Math/abs %) (:scale node))))
             {:node i :scale (:scale node)}))
      (when (contains? node :translation)
        (one :node-translation (vec-of 3 finite? (:translation node))
             {:node i :translation (:translation node)})))
    (doseq [i (range count-nodes)]
      (loop [at i seen #{}]
        (cond
          (nil? at) :fine
          (contains? seen at) (one :node-cycle false {:node i :again at})
          :else (recur (parents at) (conj seen at)))))
    (doseq [i (range count-nodes)]
      (one :node-reachable (or (contains? roots i)
                               (boolean (some #(ancestor? parents i %) roots)))
           {:node i :roots roots}))))


(defn- check-attributes
  "One primitive's vertex attributes and the data in them."
  [one document buffers m p attributes position-count]
  (doseq [[name index] attributes
          :let [rule (attribute-rules name)
                a (get-in document [:accessors index])]]
    (one :attribute-known (some? rule) {:mesh m :primitive p :attribute name})
    (one :attribute-accessor (some? a) {:mesh m :primitive p :attribute name :accessor index})
    (when (and rule a)
      (one :attribute-type (= rule [(:componentType a) (:type a)])
           {:mesh m :primitive p :attribute name
            :declared [(:componentType a) (:type a)] :rule rule})
      (one :attribute-domain (= position-count (:count a))
           {:mesh m :primitive p :attribute name :count (:count a) :position position-count}))
    (when-let [rows (and a (accessor-rows document buffers a))]
      (one :data-finite (all-finite rows) {:mesh m :primitive p :attribute name})
      (case name
        :NORMAL (one :data-normal-unit
                     (every? (fn [row] (<= (Math/abs (- 1.0 (norm row))) unit-tolerance)) rows)
                     {:mesh m :primitive p})
        :TANGENT (one :data-tangent
                      (every? (fn [[x y z w]]
                                (and (<= (Math/abs (- 1.0 (norm [x y z]))) unit-tolerance)
                                     (> (Math/abs w) 0.999)))
                              rows)
                      {:mesh m :primitive p})
        :WEIGHTS_0 (one :data-weights
                        (every? (fn [row]
                                  (and (every? unit row)
                                       (<= (Math/abs (- 1.0 (reduce + row)))
                                           weight-sum-tolerance)))
                                rows)
                        {:mesh m :primitive p})
        :POSITION (let [columns (apply mapv vector rows)
                        lo (mapv #(apply min %) columns)
                        hi (mapv #(apply max %) columns)]
                    (doseq [[key declared actual] [[:min (:min a) lo] [:max (:max a) hi]]]
                      ;; the §2.1 normalization writes integral doubles as
                      ;; integers, while the reader answers doubles: compare
                      ;; the numeric values, not the representations
                      (one :accessor-bounds (= (mapv double declared) (mapv double actual))
                           {:mesh m :primitive p :attribute name
                            :key key :declared declared :actual actual})))
        nil))))


(defn- check-primitive
  [one document buffers m p primitive skinned?]
  (let [attributes (:attributes primitive)
        position-count (get-in document [:accessors (:POSITION attributes) :count])
        targets (:targets primitive)]
    (one :primitive-mode (contains? #{4} (:mode primitive 4))
         {:mesh m :primitive p :mode (:mode primitive 4)})
    (one :primitive-position (some? position-count) {:mesh m :primitive p})
    (when (:material primitive)
      (one :primitive-material (within? (:material primitive) 0 (dec (count (:materials document))))
           {:mesh m :primitive p :material (:material primitive)}))
    (check-attributes one document buffers m p attributes position-count)
    (doseq [[t target] (map-indexed vector targets)]
      (doseq [name (keys target)]
        (one :target-attribute (contains? target-attributes name)
             {:mesh m :primitive p :target t :attribute name}))
      (one :target-position (:POSITION target) {:mesh m :primitive p :target t})
      (doseq [[name index] target]
        (one :target-domain (= position-count (get-in document [:accessors index :count]))
             {:mesh m :primitive p :target t :attribute name})))
    (when skinned?
      (doseq [name [:JOINTS_0 :WEIGHTS_0]]
        (one :skin-attributes (contains? attributes name)
             {:mesh m :primitive p :attribute name})))
    (when (:indices primitive)
      (let [a (get-in document [:accessors (:indices primitive)])
            rows (and a (accessor-rows document buffers a))]
        (one :index-accessor (some? a) {:mesh m :primitive p :accessor (:indices primitive)})
        (one :index-type (and (= "SCALAR" (:type a))
                              (contains? #{5121 5123 5125} (:componentType a)))
             {:mesh m :primitive p :type (:type a) :componentType (:componentType a)})
        (one :index-count (zero? (mod (:count a) 3))
             {:mesh m :primitive p :count (:count a)})
        (when (number? position-count)
          (one :index-domain (every? (fn [[value]] (< -1 value position-count)) rows)
               {:mesh m :primitive p :vertex-count position-count}))))))


(defn- check-meshes
  [one document buffers]
  (let [nodes (:nodes document)]
    (doseq [[m mesh] (map-indexed vector (:meshes document))]
      (let [target-counts (mapv (fn [primitive] (count (:targets primitive)))
                                (:primitives mesh))]
        (when (seq target-counts)
          (one :mesh-targets (apply = target-counts) {:mesh m :targets target-counts}))
        (doseq [[p primitive] (map-indexed vector (:primitives mesh))]
          (check-primitive one document buffers m p primitive
                           (some (fn [node] (and (:skin node) (= m (:mesh node)))) nodes)))))))


(defn- check-skins
  [one document buffers]
  (let [nodes (vec (:nodes document))
        parents (parent-map nodes)]
    (doseq [[s skin] (map-indexed vector (:skins document))]
      (let [joints (:joints skin)
            inverse (:inverseBindMatrices skin)
            a (get-in document [:accessors inverse])
            limit (count joints)]
        (one :skin-joints (and (seq joints)
                               (every? #(within? % 0 (dec (count nodes))) joints))
             {:skin s :joints joints})
        (one :skin-inverse-bind (and (some? a)
                                     (= 5126 (:componentType a))
                                     (= "MAT4" (:type a))
                                     (= limit (:count a)))
             {:skin s :accessor inverse :componentType (:componentType a)
              :type (:type a) :count (:count a) :joints limit})
        (when (:skeleton skin)
          (one :skin-skeleton (and (within? (:skeleton skin) 0 (dec (count nodes)))
                                   (every? #(ancestor? parents % (:skeleton skin)) joints))
               {:skin s :skeleton (:skeleton skin)}))
        (doseq [[n node] (map-indexed vector nodes)
                :when (= s (:skin node))
                primitive (get-in document [:meshes (:mesh node) :primitives])
                :let [rows (accessor-rows
                             document buffers
                             (get-in document [:accessors (:JOINTS_0 (:attributes primitive))]))]
                :when rows]
          (one :data-joints (every? (fn [row] (every? #(<= 0 % (dec limit)) row)) rows)
               {:node n :skin s :joints limit}))))))


(defn- check-sampler
  [one document buffers index s sampler]
  (let [in (get-in document [:accessors (:input sampler)])
        out (get-in document [:accessors (:output sampler)])
        interpolation (:interpolation sampler "LINEAR")
        times (map first (accessor-rows document buffers in))]
    (one :animation-interpolation (contains? interpolations interpolation)
         {:animation index :sampler s :interpolation interpolation})
    (one :animation-input (and (some? in) (= "SCALAR" (:type in)) (= 5126 (:componentType in)))
         {:animation index :sampler s :input (:input sampler)})
    (one :animation-input-order (and (seq times)
                                     (every? (fn [[a b]] (and (<= 0 a) (< a b)))
                                             (partition 2 1 times)))
         {:animation index :sampler s :times times})
    (when (and (number? (:count in)) (not= "STEP" interpolation))
      (one :animation-input-keys (<= 2 (:count in)) {:animation index :sampler s}))
    (one :animation-output (and (some? out) (= (:count in) (:count out)))
         {:animation index :sampler s :input (:count in) :output (:count out)})))


(defn- check-channel
  [one document buffers index c channel sampler]
  (let [target (:target channel)
        path (:path target)
        node (get-in document [:nodes (:node target)])
        out (get-in document [:accessors (:output sampler)])
        interpolation (:interpolation sampler "LINEAR")
        cubic (= "CUBICSPLINE" interpolation)
        rows (accessor-rows document buffers out (if cubic 3 1))
        stride (arities (:type out))
        values (if cubic (map #(subvec % stride (* 2 stride)) rows) rows)]
    (one :animation-channel-sampler (some? sampler) {:animation index :channel c})
    (one :animation-channel-target (some? node) {:animation index :channel c :node (:node target)})
    (one :animation-channel-path (contains? paths path) {:animation index :channel c :path path})
    (when (and sampler node)
      (if (= "weights" path)
        (let [targets (get-in document [:meshes (:mesh node) :primitives 0 :targets])
              n (count targets)]
          (one :animation-weights-target (and (number? (:mesh node)) (pos? n))
               {:animation index :channel c :node (:node target) :targets n})
          (one :animation-weights-type (and (= 5126 (:componentType out))
                                            (or (= "SCALAR" (:type out)) (= n stride)))
               {:animation index :channel c :type (:type out) :targets n}))
        (one :animation-output-type (= (path-types path) [(:componentType out) (:type out)])
             {:animation index :channel c :path path
              :declared [(:componentType out) (:type out)]})))
    (when rows
      (one :data-finite (all-finite rows) {:animation index :channel c})
      (when (= "scale" path)
        (one :data-scale-nonzero (not-any? #(some zero? %) values)
             {:animation index :channel c}))
      (when (and (= "rotation" path) (not cubic))
        (one :data-rotation-unit
             (every? (fn [row] (<= (Math/abs (- 1.0 (norm row))) unit-tolerance)) rows)
             {:animation index :channel c})))))


(defn- check-animations
  [one document buffers]
  (doseq [[index animation] (map-indexed vector (:animations document))]
    (doseq [[s sampler] (map-indexed vector (:samplers animation))]
      (check-sampler one document buffers index s sampler))
    (doseq [[c channel] (map-indexed vector (:channels animation))]
      (check-channel one document buffers index c channel
                     (get-in animation [:samplers (:sampler channel)])))
    (one :animation-channels-distinct
         (apply distinct?
                (map (fn [channel]
                       [(get-in channel [:target :node]) (get-in channel [:target :path])])
                     (:channels animation)))
         {:animation index})))


(defn- check-materials
  [one document]
  (let [count-images (count (:images document))
        count-samplers (count (:samplers document))
        used (set (map keyword (:extensionsUsed document)))]
    (doseq [[i material] (map-indexed vector (:materials document))]
      (let [pbr (:pbrMetallicRoughness material)
            mask? (= "MASK" (:alphaMode material "OPAQUE"))]
        (one :material-alpha-mode (contains? #{"OPAQUE" "MASK" "BLEND"} (:alphaMode material "OPAQUE"))
             {:material i :alphaMode (:alphaMode material)})
        (one :material-alpha-cutoff (if mask?
                                      (unit (:alphaCutoff material 0.5))
                                      (not (contains? material :alphaCutoff)))
             {:material i :alphaMode (:alphaMode material) :alphaCutoff (:alphaCutoff material)})
        (doseq [[owner key limit] [[material :emissiveFactor 3] [pbr :baseColorFactor 4]]
                :let [factor (key owner)]]
          (when factor
            (one :material-factor (and (vector? factor) (<= (count factor) limit)
                                       (every? unit factor))
                 {:material i :key key :value factor})))
        (doseq [key [:metallicFactor :roughnessFactor]]
          (one :material-factor (within? (get pbr key 1.0) 0 1) {:material i :key key}))
        (doseq [[path key] [[:pbrMetallicRoughness :baseColorTexture]
                            [:pbrMetallicRoughness :metallicRoughnessTexture]]
                :let [texture (get-in material [path key :index])]]
          (when (some? texture)
            (one :material-texture (within? texture 0 (dec count-images))
                 {:material i :key [path key] :texture texture})))
        (doseq [key [:normalTexture :occlusionTexture :emissiveTexture]
                :let [texture (get-in material [key :index])]]
          (when (some? texture)
            (one :material-texture (within? texture 0 (dec count-images))
                 {:material i :key key :texture texture})))
        (doseq [extension (keys (:extensions material))]
          (one :material-extension (contains? used extension)
               {:material i :extension extension}))))
    (doseq [[i texture] (map-indexed vector (:textures document))]
      (one :texture-source (within? (:source texture) 0 (dec count-images)) {:texture i})
      (when (:sampler texture)
        (one :texture-sampler (within? (:sampler texture) 0 (dec count-samplers)) {:texture i})))
    (doseq [[i sampler] (map-indexed vector (:samplers document))]
      (one :sampler-filters (and (contains? #{9728 9729} (:magFilter sampler 9729))
                                 (contains? #{9728 9729 9984 9985 9986 9987}
                                            (:minFilter sampler 9987)))
           {:sampler i})
      (one :sampler-wrap (every? #(contains? #{33071 33648 10497} (get sampler % 10497))
                                 [:wrapS :wrapT])
           {:sampler i}))
    (doseq [[i image] (map-indexed vector (:images document))]
      (let [view (get-in document [:bufferViews (:bufferView image)])]
        (one :image-source (or (:uri image) (some? view)) {:image i})
        (when (:decoded image)
          (let [[w h] (get-in image [:decoded :extent])]
            (one :image-extent (and (pos? w) (pos? h) (<= (* w h 4) (:byteLength view 0)))
                 {:image i :extent [w h] :view (:byteLength view)})))))
    (let [required (set (map keyword (:extensionsRequired document)))]
      (one :extensions-declared (every? used required) {:required required :used used})
      (doseq [extension (concat (mapcat (fn [material] (keys (:extensions material)))
                                        (:materials document))
                                required)]
        (one :extension-used (contains? used extension) {:extension extension})))))


;; ---------------------------------------------------------------------------
;; All the rules of one document
;; ---------------------------------------------------------------------------

(defn gltf-issues
  "Every rule the pre-parsed document breaks over its buffers, a map of
   buffer index to the bytes of that buffer, as [rule evidence]."
  [document buffers]
  (let [issues (atom [])
        one (fn [rule ok evidence]
              (when-not ok (swap! issues conj [rule evidence])))
        count-buffers (count (:buffers document))]
    (one :asset-version (= "2.0" (get-in document [:asset :version]))
         {:version (get-in document [:asset :version])})
    (one :buffers-present (pos? count-buffers) {:buffers count-buffers})
    (check-buffers one document buffers)
    (check-views one document)
    (check-accessors one document)
    (check-nodes one document)
    (check-meshes one document buffers)
    (check-skins one document buffers)
    (check-animations one document buffers)
    (check-materials one document)
    @issues))
