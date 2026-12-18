(ns tools.p3-fixtures.semantic
  "Workload B's semantic side, in authored alias form: the §2.1.1 profile,
   the scene contributor's schema, the rig, the tracks, the materials, the
   images, the two model closures, the mesh prototypes and the two Worlds
   (the asset prototype and the hangar that places it). Every alias is bound
   to a Jing address by the fixture manifest."
  (:require [clojure.string :as str]))


(def ^:private kebab tools.p3-fixtures.gltf/kebab)
(def ^:private attribute-name tools.p3-fixtures.gltf/attribute-name)
(def ^:private vertex-layouts tools.p3-fixtures.gltf/vertex-layouts)
(def ^:private unit tools.p3-fixtures.fox/unit)
(def ^:private cross tools.p3-fixtures.fox/cross)
(def ^:private dot tools.p3-fixtures.fox/dot)


(def field
  "The alias of a primitive's field."
  (fn [primitive-id part]
    (keyword "field" (str (name primitive-id) "-" (name part)))))


(def mesh
  "The alias of a primitive's mesh prototype."
  (fn [primitive-id]
    (keyword "mesh" (str "fox-" (name primitive-id)))))


(defn node-references
  "The definitions a node names (v11 §3.2): its prototype; the fields its
   attributes, its skin and its morphs bind; the images and the emissive
   definition of its material. Three kinds of qualified keyword in a node
   are names, not definitions: a material's :model, which is a slot of the
   profile's :models; a skin's :joints, which name joints of its rig; and
   the attribute names that key :attributes and feed :emissive :inputs."
  [node]
  (let [material (:material node {})
        skin (:skin node {})]
    (set (filter qualified-keyword?
                 (concat (when (:prototype node) [(:prototype node)])
                         (vals (:attributes node))
                         (keep skin [:skeleton :inverse-bind :indices :weights :pose])
                         (map :delta (:morphs node))
                         (keep material [:base-color :normal :occlusion])
                         (when (get-in material [:emissive :definition])
                           [(get-in material [:emissive :definition])]))))))


(defn- walk-nodes
  "The definitions the nodes name, nested ones included."
  [nodes found]
  (reduce (fn [found node]
            (if (map? node)
              (walk-nodes (filter map? (:children node []))
                          (into found (node-references node)))
              found))
          found
          nodes))


(defn definitions-of
  "The distinct definitions the nodes of an authored World name, sorted."
  [world]
  (vec (sort (walk-nodes (:roots world) #{}))))


;; ---------------------------------------------------------------------------
;; Profile and scene schema
;; ---------------------------------------------------------------------------

(def profile
  "The semantic profile of both Worlds, the §2.1.1 shape with the features
   the fox and the hangar use. It is self-contained: :requires is empty and
   it declares every feature itself."
  {:dao.postgraphics/profile
   {:version 1
    :requires []
    :default-color-space :linear-srgb
    :capabilities #{:scene/multilayer-pbr}
    :limits {:nodes 50000 :loop-bound 64 :children 64 :depth 32}
    :features {:material/coat :required
               :material/transmission :required
               :material/sheen :required
               :material/emissive :required
               :material/normal-map :required
               :material/occlusion-map :required
               :material/double-sided :required
               :scene/skin :required
               :scene/morphs :required
               :light/shadows :required
               :camera/depth-of-field :optional
               :camera/tonemapping :required
               :camera/exposure :required
               :scene/fog :optional
               :scene/bloom :optional
               :scene/ambient-occlusion :optional
               :scene/image-based-lighting :required}
    :models {:material/metallic-roughness :hash/pbr
             :material/velvet :hash/velvet}
    :contributors [{:domain :scene
                    :schema :hash/scene-schema
                    :module :hash/scene-module
                    :exports {:validate :scene/check :observe :scene/query}}]
    :fallback {:default :refuse}}})


(def scene-schema
  "The scene contributor's schema: what §3.2:190 says a scene profile
   declares (handedness, topology, index domain, attribute type, units,
   cardinality and interpolation per semantic name), which the closed §2.1.1
   profile has no field for."
  {:schema/id :hash/scene-schema
   :version 1
   :domain :scene
   :units :metres
   :handedness :right-handed
   :up :y
   :forward :-z
   :topology :triangles
   :winding :counter-clockwise-from-outside
   :index-domain :u16
   :vertex-domain :one-per-mesh-prototype
   :matrix-layout :column-major-16
   :node-transform {:order [:translation :rotation :scale] :compose :T*R*S}
   :rotation :unit-quaternion-xyzw
   :light-frame {:direction :-z-of-pose :spot-axis :-z-of-pose :cone-deg [:inner :outer]}
   :weight-influences 4
   :weight-sum-tolerance 1e-5
   :rotation-unit-tolerance 1e-4
   :singularity-policy {:zero-scale :refuse
                        :zero-length-normal :refuse
                        :degenerate-triangle :drop}
   :skinning {:order [:sample :accumulate-in-parent-order :morph :skin :place]
              :point :weighted-sum-of-posed-times-inverse-bind
              :normal :inverse-transpose-then-renormalize}
   :animation {:clock :clock/anim
               :sample :at-tick
               :outside-keys :hold-end-key
               :linear {:translation :lerp
                        :scale :lerp
                        :weights :lerp
                        :rotation :slerp-shortest-arc-unnormalized}
               :step :hold-previous-key
               :cubic-spline {:basis :hermite
                              :tangents :per-second
                              :layout :in-tangent-value-out-tangent}
               :morph-weight-range [0 1]}
   :semantics {:position {:element :f32 :arity 3 :interpolation :linear :domain :vertex}
               :normal {:element :f32 :arity 3 :interpolation :linear :domain :vertex}
               :tangent {:element :f32 :arity 4 :interpolation :linear :domain :vertex}
               :uv/set0 {:element :f32 :arity 2 :interpolation :linear :domain :vertex}
               :sim/heat {:element :f32 :arity 1 :interpolation :linear :domain :vertex}
               :skin/indices {:element :u16 :arity 4 :interpolation :constant :domain :vertex}
               :skin/weights {:element :f32 :arity 4 :interpolation :constant :domain :vertex}
               :morph/delta {:element :f32 :arity 3 :interpolation :linear :domain :vertex}
               :inverse-bind {:element :f32 :arity 16 :interpolation :constant :domain :joint}
               :index {:element :u16 :arity 1 :interpolation :constant :domain :triangle}
               :key/time {:element :f32 :arity 1 :interpolation :constant :domain :key}}})


;; ---------------------------------------------------------------------------
;; Rig and tracks
;; ---------------------------------------------------------------------------

(defn rig
  "The fox's rig: every joint's index, parent, bind local TRS and bone."
  [fox]
  (let [{:keys [order index joints bones]} (:rig fox)]
    {:rig/id :rig/fox
     :schema :hash/scene-schema
     :inverse-bind :field/fox-inverse-bind
     :joint-count (count order)
     :joints (into {}
                   (map (fn [j]
                          (let [{:keys [parent local-t local-r local-s]} (joints j)]
                            [j {:index (index j)
                                :parent parent
                                :bone (bones j)
                                :translation local-t
                                :rotation local-r
                                :scale local-s}])))
                   order)}))


(defn tracks
  "The fox's clips as tracks: a channel names its target node, the path it
   drives, its interpolation and the two fields its keys live in."
  [fox]
  (into {}
        (map (fn [clip]
               (let [clip-name (name (:id clip))]
                 [(:id clip)
                  {:track/id (:id clip)
                   :name (:name clip)
                   :schema :hash/scene-schema
                   :clock :clock/anim
                   :duration-ticks (* tools.p3-fixtures.fox/anim-hz (:period clip))
                   :channels
                   (vec (map (fn [{:keys [id node path interpolation]}]
                               (let [stem (str clip-name "-" (name node) "-" (name path))]
                                 (cond-> {:id id
                                          :target node
                                          :path path
                                          :interpolation interpolation
                                          :keys {:time (keyword "field" (str stem "-time"))
                                                 :output (keyword "field" stem)}}
                                   (= :cubic-spline interpolation)
                                   (assoc :output-layout :in-tangent-value-out-tangent))))
                             (:channels clip)))}])))
        (:clips fox)))


;; ---------------------------------------------------------------------------
;; Materials, images and model closures
;; ---------------------------------------------------------------------------

(def materials
  "The fox's materials in §3.2 form. Every :model is a slot of the
   profile's :models."
  {:material/fox-fur
   {:material/id :material/fox-fur
    :model :material/metallic-roughness
    :base-color :image/fox-fur-base-color
    :alpha-mode :mask
    :alpha-cutoff 0.5
    :double-sided? false
    :metallic 1
    :roughness 1
    :normal :image/fox-fur-normal
    :occlusion :image/fox-fur-occlusion-roughness-metallic}
   :material/fox-eye
   {:material/id :material/fox-eye
    :model :material/metallic-roughness
    :base-color :image/fox-eye-base-color
    :alpha-mode :opaque
    :double-sided? false
    :metallic 0
    :roughness 0.08
    :clearcoat 0.9}
   :material/fox-collar
   {:material/id :material/fox-collar
    :model :material/metallic-roughness
    :base-color :image/fox-collar-base-color
    :alpha-mode :opaque
    :double-sided? false
    :metallic 0
    :roughness 0.35
    :sheen 0.4
    :emissive {:definition :hash/heat-ramp :inputs {:heat :sim/heat}}}
   :material/fox-charm
   {:material/id :material/fox-charm
    :model :material/metallic-roughness
    :base-color :image/fox-charm-base-color
    :alpha-mode :blend
    :double-sided? false
    :metallic 0
    :roughness 0.1
    :transmission 0.9}
   :material/fox-ear-inner
   {:material/id :material/fox-ear-inner
    :model :material/velvet
    :base-color :image/fox-ear-inner-base-color
    :alpha-mode :opaque
    :double-sided? true
    :metallic 0
    :roughness 0.9}})


(defn image
  "A decoded raster image definition bound to a buffer of RGBA8 rows."
  [alias extent pixels-buffer byte-stride colour-space sampler source]
  {alias
   {:image/id alias
    :extent extent
    :texel {:format :rgba8unorm :colour-space colour-space :alpha :straight}
    :pixels {:buffer pixels-buffer
             :byte-offset 0
             :byte-stride byte-stride
             :byte-length (* byte-stride (second extent))}
    :sampler sampler
    :source source}})


(defn images
  "The fox's texture images (by glTF image index), the environment probe of
   the hangar and the derivation record that names each texture's buffer."
  [textures]
  (let [colour-space (fn [texture-name]
                       (if (re-find #"Normal|Occlusion" texture-name) :linear :srgb))
        wrap (fn [texture] (if (= 1 (first (:extent texture))) :clamp-to-edge :repeat))]
    (into (into {}
                (map-indexed (fn [index texture]
                               (image (keyword "image" (kebab (:name texture)))
                                      (:extent texture)
                                      (keyword "buffer" (kebab (:name texture)))
                                      (* 4 (first (:extent texture)))
                                      (colour-space (:name texture))
                                      {:filter :linear :mip-filter :linear
                                       :wrap [(wrap texture) (wrap texture)]}
                                      {:gltf-image index})))
                textures)
          {:image/studio
           (image :image/studio
                  [4 2]
                  :buffer/studio-probe
                  16
                  :linear
                  {:filter :linear :mip-filter :none :wrap [:clamp-to-edge :clamp-to-edge]}
                  {:projection :equirectangular :rows [:zenith :horizon-to-nadir]})})))


(def studio-probe
  "A 4x2 RGBA8 environment probe: one zenith row and one lower-hemisphere
   row, in linear light."
  (byte-array (concat [214 212 208 255 226 220 210 255 205 210 218 255 190 192 196 255]
                      [70 68 66 255 62 60 58 255 56 54 52 255 48 46 44 255])))


(def heat-ramp
  "The collar's emissive closure: a scalar temperature through a clamped
   ramp to emitted linear radiance, blue-black below the ember point, ember
   red there, yellow-white at the peak. It is a typed, acyclic graph of
   pure functions (v11 §3.2:194) in the restricted first-order definition
   grammar of §2.1.2."
  {:dao.postgraphics.model/definition :hash/heat-ramp
   :version 1
   :stage :fragment
   :inputs [{:name :sim/heat
             :type :f32
             :range [0 1]
             :uniform false
             :units :kelvin
             :domain :temperature}]
   :outputs [{:name :material/radiance
              :type [:vec :f32 3]
              :range [0 1]
              :units :linear-radiance
              :domain :linear-srgb}]
   :constants [{:name :material/zero :type :f32 :value 0}
               {:name :material/one :type :f32 :value 1}
               {:name :material/ember :type :f32 :value 0.6}
               {:name :material/cold :type [:vec :f32 3] :value [0.1 0.2 0.5]}
               {:name :material/ember-colour :type [:vec :f32 3] :value [1 0.4 0.1]}
               {:name :material/peak :type [:vec :f32 3] :value [1 1 0.6]}]
   :bodies
   {:material/radiance
    {:type :if
     :test {:type :call
            :op :less
            :args [{:type :param :name :sim/heat}
                   {:type :constant :name :material/ember}]}
     :then {:type :call
            :op :mix
            :args [{:type :constant :name :material/cold}
                   {:type :constant :name :material/ember-colour}
                   {:type :call
                    :op :div
                    :args [{:type :call
                            :op :clamp
                            :args [{:type :param :name :sim/heat}
                                   {:type :constant :name :material/zero}
                                   {:type :constant :name :material/one}]}
                           {:type :constant :name :material/ember}]}]}
     :else {:type :call
            :op :mix
            :args [{:type :constant :name :material/ember-colour}
                   {:type :constant :name :material/peak}
                   {:type :call
                    :op :div
                    :args [{:type :call
                            :op :sub
                            :args [{:type :call
                                    :op :clamp
                                    :args [{:type :param :name :sim/heat}
                                           {:type :constant :name :material/zero}
                                           {:type :constant :name :material/one}]}
                                   {:type :constant :name :material/ember}]}
                           {:type :call
                            :op :sub
                            :args [{:type :constant :name :material/one}
                                   {:type :constant :name :material/ember}]}]}]}}}
   :fields []
   :textures []
   :functions {}})


(def velvet
  "The profile's second scattering model: a bounded fold over a declared
   four-entry field of lobe weights, each weighted by a power of the view
   angle, with two named functions inlined acyclically (v11 §2.1.2: inline
   acyclic named calls; prove literal loop bounds)."
  {:dao.postgraphics.model/definition :hash/velvet
   :version 1
   :stage :fragment
   :inputs [{:name :material/cos-theta
             :type :f32
             :range [0 1]
             :uniform false
             :units :scalar
             :domain :direction}
            {:name :material/roughness
             :type :f32
             :range [0 1]
             :uniform true
             :units :scalar
             :domain :direction}]
   :outputs [{:name :material/brdf
              :type :f32
              :range [0 1]
              :units :scalar
              :domain :linear-srgb}]
   :constants [{:name :material/lobe-count :type :i32 :value 4}]
   :fields [{:name :field/velvet-lobes :type :f32 :length 4}]
   :textures []
   :bodies
   {:material/brdf
    {:type :call
     :op :mul
     :args [{:type :fold
             :over :field/velvet-lobes
             :count {:type :constant :name :material/lobe-count}
             :init {:type :literal :value 0 :value-type :f32}
             :body {:type :call
                    :op :add
                    :args [{:type :fold/acc}
                           {:type :invoke
                            :name :material/lobe
                            :args [{:type :fold/element}
                                   {:type :fold/index}
                                   {:type :param :name :material/cos-theta}]}]}}
            {:type :param :name :material/roughness}]}}
   :functions
   {:material/lobe
    {:params [:material/weight :material/order :material/cosine]
     :body {:type :call
            :op :mul
            :args [{:type :param :name :material/weight}
                   {:type :invoke
                    :name :material/integer-power
                    :args [{:type :param :name :material/cosine}
                           {:type :param :name :material/order}]}]}}
    :material/integer-power
    {:params [:material/base :material/exponent]
     :body {:type :call
            :op :pow
            :args [{:type :param :name :material/base}
                   {:type :call :op :f32 :args [{:type :param :name :material/exponent}]}]}}}})


;; ---------------------------------------------------------------------------
;; Mesh prototypes and Worlds
;; ---------------------------------------------------------------------------

(def stage-space
  "The space of both Worlds, as the in-flight Layer 1 hangar fixture states
   it: metres about a centre. What :extent means for a three-dimensional
   scene is not specified (v11 §2.1:65 declares a two-dimensional dp space)."
  {:id :space/stage :units :metres :origin :center :extent [2160 2160]})


(defn anim-clocks
  "The clocks of a World at one tick of the animation clock, which is the
   master: a tick of the 16 Hz clock is 62500 microseconds."
  [tick]
  {:master :clock/anim
   :anchor-us (* 62500 tick)
   :clock/anim {:tick tick :hz tools.p3-fixtures.fox/anim-hz :rate [1 1]}})


(defn scope
  "The scoped form of an authored World (v11 §2.1:56): every node once
   under :nodes, :roots holding node ids, and children one ordered vector
   of [root node-id] references into the same root."
  [world]
  (let [root (:dao.postgraphics/world world)
        place (fn place
                [node table]
                (let [[table ids]
                      (reduce (fn [[table ids] child]
                                (let [[table id] (place child table)]
                                  [table (conj ids id)]))
                              [table []]
                              (:children node []))]
                  [(assoc table
                          (:id node)
                          (cond-> (dissoc node :children)
                            (seq ids) (assoc :children (mapv (fn [id] [root id]) ids))))
                   (:id node)]))
        [table ids]
        (reduce (fn [[table ids] node]
                  (let [[table id] (place node table)]
                    [table (conj ids id)]))
                [{} []]
                (:roots world))]
    (assoc world :roots ids :nodes table)))


(defn meshes
  "The fox's mesh prototypes, by glTF mesh order: the geometry each
   primitive's instance binds, naming its fields."
  [fox]
  (into {}
        (map-indexed (fn [index {:keys [id vertices indices morph] :as primitive}]
                       [(mesh id)
                        {:mesh/id (mesh id)
                         :schema :hash/scene-schema
                         :topology :triangles
                         :index-domain :u16
                         :vertex-count (count vertices)
                         :triangle-count (quot (count indices) 3)
                         :attributes
                         (into {}
                               (map (fn [[glTF-name _ _ type]]
                                      [(attribute-name glTF-name)
                                       (cond-> {:field (field id (tools.p3-fixtures.gltf/field-name glTF-name))
                                                :arity ({"SCALAR" 1 "VEC2" 2 "VEC3" 3 "VEC4" 4} type)})]))
                               (get-in vertex-layouts [id :attributes]))
                         :indices {:field (field id "index") :arity 1}
                         :morph-targets [{:id morph :position (field id (str (name morph) "-position"))}]
                         :source {:gltf-mesh index :primitive 0}}])
                     (:primitives fox))))


(defn- instance
  "One primitive of the asset prototype as a §3.2 scene instance."
  [{:keys [id morph material] :as primitive}]
  (let [bone-joints (get-in vertex-layouts [id :attributes])]
    (cond-> {:id id
             :op/kind :scene/instance
             :prototype (mesh id)
             :attributes (into {}
                               (map (fn [[glTF-name _ _ _]]
                                      [(attribute-name glTF-name)
                                       (field id (tools.p3-fixtures.gltf/field-name glTF-name))]))
                               (remove (fn [[glTF-name _ _ _]]
                                         (contains? #{:JOINTS_0 :WEIGHTS_0} glTF-name))
                                       bone-joints))
             :skin {:skeleton :rig/fox
                    :joints (mapv first tools.p3-fixtures.fox/joint-spec)
                    :inverse-bind :field/fox-inverse-bind
                    :indices (field id "joints")
                    :weights (field id "weights")
                    :pose :animation/walk}
             :morphs [{:delta (field id (str (name morph) "-position")) :weight 0.35}]
             :material (dissoc (materials (keyword "material" (str "fox-" (name material))))
                               :material/id)}
      (= :collar id)
      (assoc-in [:material :emissive :inputs :heat] :sim/heat))))


(defn prototype
  "The fox as an asset prototype: a World whose one group places the five
   primitives of the asset."
  [fox]
  (let [roots [{:id :fox
                :op/kind :scene/group
                :units :metres
                :children (mapv instance (:primitives fox))}]]
    {:dao.postgraphics/world :root/fox
     :frame 0
     :dao.postgraphics/profile :profile/stage
     :clocks (anim-clocks 0)
     :space stage-space
     :roots roots
     :definitions (definitions-of {:roots roots})
     :source :src/fox}))


(defn- aiming
  "A pose at position whose -Z axis points along direction: the frame of a
   camera, a spot or the sun."
  [[x y z] direction]
  (let [[ax ay az :as axis] (cross [0.0 0.0 -1.0] direction)
        w (+ 1.0 (dot [0.0 0.0 -1.0] direction))
        n (Math/sqrt (+ (* ax ax) (* ay ay) (* az az) (* w w)))]
    {:position [x y z]
     :orientation [(/ ax n) (/ ay n) (/ az n) (/ w n)]}))


(defn world
  "The hangar: a World that places the fox prototype beside a spot, the
   sun, a camera and an environment, at the authored frame of the walk."
  [fox]
  (let [target [0.0 0.33 0.02]
        roots [{:id :hangar
                :op/kind :scene/group
                :units :metres
                :children
                [{:id :fox :op/kind :scene/instance :prototype :asset/fox}
                 {:id :key
                  :op/kind :light/spot
                  :pose (aiming [1.6 2.4 1.4] (unit (mapv - (mapv - [1.6 2.4 1.4] target))))
                  :cone-deg [18 32]
                  :lumens 1500
                  :shadows {:casters [:fox] :softness 0.4}}
                 {:id :sun
                  :op/kind :light/directional
                  :pose (aiming [0.0 3.0 0.0] (unit [-0.45 0.8 0.4]))
                  :illuminance 3.2
                  :color [1 0.96 0.9]
                  :shadows {:casters [:fox] :softness 0.2}}
                 {:id :lens
                  :op/kind :scene/camera
                  :pose (aiming [1.7 0.95 -2.2]
                                (unit (mapv - target [1.7 0.95 -2.2])))
                  :projection :perspective
                  :vertical-fov-deg 46
                  :near 0.05
                  :far 500
                  :exposure-ev 1
                  :focus-m 2.9
                  :aperture-f 2.8
                  :tone :filmic}
                 {:id :air
                  :op/kind :scene/environment
                  :probe :image/studio
                  :fog {:density 0.02}
                  :bloom 0.15
                  :ambient-occlusion 0.6}]}]]
    {:dao.postgraphics/world :root/hangar
     :frame 8
     :dao.postgraphics/profile :profile/stage
     :clocks (anim-clocks 8)
     :space stage-space
     :roots roots
     :definitions (definitions-of {:roots roots})
     :source :src/hangar}))
