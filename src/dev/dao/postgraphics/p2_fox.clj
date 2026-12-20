(ns dao.postgraphics.p2-fox
  "The glTF fox body at pinned animation ticks. WebGPU skins source positions
   and normals and evaluates metallic-roughness lighting, then encodes through
   the transfer every shader shares. The independent expected pose uses the
   offline skin golden and the exact curve in binary64."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [dao.host.bytes :as bytes]
            [dao.nao.wgpu.mock :as mock]
            [dao.postgraphics.p2-media :as media]
            [dao.postgraphics.p2-trace :as trace]
            [dao.stream.base64 :as base64]
            [yang.postgraphics.wgpu.scene :as scene]
            [yang.postgraphics.wgpu.shaders.source :as transfer])
  (:import [java.nio ByteBuffer ByteOrder]
           [java.nio.file Files]
           [java.util Arrays]))


(def width 128)
(def height 80)
(def root "test/fixtures/postgraphics/v11/p3/gltf")
(def background [18 22 29 255])
(def projection [1.13 2.45 0.94 0.025 -0.82 0.43])
(def light (scene/vec3-normalize [-0.8 0.7 -0.25]))
(def eye [-1.0 0.0 0.0])
(def halfway (scene/vec3-normalize (mapv + light eye)))


(defn- read-file
  [rel]
  (Files/readAllBytes (.toPath (io/file root rel))))


(defn- read-edn
  [rel]
  (edn/read-string (slurp (io/file root rel))))


(defn- little
  ^ByteBuffer [^bytes data]
  (doto (ByteBuffer/wrap data) (.order ByteOrder/LITTLE_ENDIAN)))


(defn- fields
  [document ^bytes data index]
  (let [{:keys [bufferView byteOffset componentType count type]} (get-in document [:accessors index])
        view (get-in document [:bufferViews bufferView])
        arity ({"SCALAR" 1 "VEC2" 2 "VEC3" 3 "VEC4" 4} type)
        unit ({5123 2 5126 4} componentType)
        stride (:byteStride view (* arity unit))
        start (+ (:byteOffset view 0) (or byteOffset 0))
        b (little data)]
    (mapv (fn [i]
            (mapv (fn [k]
                    (let [offset (+ start (* i stride) (* k unit))]
                      (case componentType
                        5123 (bit-and 65535 (.getShort b (int offset)))
                        5126 (double (.getFloat b (int offset))))))
                  (range arity)))
          (range count))))


(defn- texture-data
  [rel]
  (read-file (str "asset/textures/" rel ".rgba8")))


(defn- vec-source
  [xs]
  (str "vec" (count xs) "f(" (apply str (interpose "," (map double xs))) ")"))


(defn- shader
  [morph]
  (let [[xs ys zs tx ty tz] projection]
    (str transfer/srgb-functions
         "struct Joint { pose:mat4x4f, normal:mat4x4f };
       @group(0) @binding(0) var<storage,read> joints:array<Joint>;
       @group(0) @binding(1) var base:texture_2d<f32>;
       @group(0) @binding(2) var orm:texture_2d<f32>;
       struct V { @builtin(position) p:vec4f, @location(0) n:vec3f, @location(1) uv:vec2f };
       @vertex fn vs(@location(0) pos:vec3f, @location(1) normal:vec3f, @location(2) uv:vec2f,
                     @location(3) joint_ids:vec4u, @location(4) w:vec4f,
                     @location(5) delta:vec3f) -> V {
         let q=vec4f(pos + " (double morph) "*delta,1.0);
         var p=vec3f(0);
         var n=vec3f(0);
         for(var i=0u;i<4u;i++){
           let joint=joints[joint_ids[i]];
           p+=w[i]*(joint.pose*q).xyz;
           n+=w[i]*(joint.normal*vec4f(normal,0.0)).xyz;
         }
         return V(vec4f(p.z*" xs "+" tx ",p.y*" ys "+" ty ",p.x*" zs "+" tz ",1.0),normalize(n),uv);
       }
       fn ggx(n:vec3f, base_color:vec3f, aom:vec3f) -> vec3f {
         let l=" (vec-source light) ";let v=" (vec-source eye) ";let h=" (vec-source halfway) ";
         let nl=max(0.0,dot(n,l));let nv=max(0.0,dot(n,v));let nh=max(0.0,dot(n,h));
         let rough=max(0.1,aom.y);
         let a2=rough*rough*rough*rough;
         let d=nh*nh*(a2-1.0)+1.0;
         let distribution=a2/(3.141592653589793*d*d);
         let k=(rough+1.0)*(rough+1.0)/8.0;
         let geometry=(nl/(nl*(1.0-k)+k))*(nv/(nv*(1.0-k)+k));
         let f0=mix(vec3f(0.04),base_color,aom.z);
         let f=f0+(1.0-f0)*pow(1.0-max(0.0,dot(v,h)),5.0);
         let spec=distribution*geometry*f/max(0.001,4.0*nl*nv);
         let diffuse=(1.0-f)*(1.0-aom.z)*base_color/3.141592653589793;
         return (diffuse+spec)*nl*1.6+base_color*aom.x*0.22;
       }
       @fragment fn fs(i:V)-> @location(0) vec4f {
         let texel=clamp(vec2i(floor(i.uv*64.0)),vec2i(0),vec2i(63));
         let albedo=textureLoad(base,texel,0);
         if (albedo.a<0.5) {discard;}
         let c=clamp(ggx(normalize(i.n),albedo.rgb,textureLoad(orm,texel,0).rgb),vec3f(0),vec3f(1));
         return vec4f(srgb_encode(c),1);
       }")))


(defn- buffer
  [id usage ^bytes data]
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/action :put
   :dao.nao.wgpu/id id :dao.nao.wgpu/kind :buffer :dao.nao.wgpu/size (alength data)
   :dao.nao.wgpu/usage (conj usage :copy-dst) :dao.nao.wgpu/next-revision [1 0]
   :dao.nao.wgpu/data data})


(defn- texture
  [id format extent usage data]
  (cond-> {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/action :put
           :dao.nao.wgpu/id id :dao.nao.wgpu/kind :texture :dao.nao.wgpu/extent extent
           :dao.nao.wgpu/format format :dao.nao.wgpu/usage usage :dao.nao.wgpu/next-revision [1 0]}
    data (assoc :dao.nao.wgpu/data data :dao.nao.wgpu/layout
                {:bytes-per-row (* 4 (first extent)) :rows-per-image (second extent)})))


(defn- resource-ref
  [id generation]
  {:resource id :generation generation :revision [1 0]})


(defn- write-ref
  [id generation]
  {:resource id :generation generation
   :dao.nao.wgpu/expected-revision [1 0] :dao.nao.wgpu/next-revision [2 0]})


(defn- source-bytes
  [document ^bytes data n]
  (let [{:keys [byteOffset byteLength]} (get-in document [:bufferViews n])]
    (Arrays/copyOfRange data (int byteOffset) (int (+ byteOffset byteLength)))))


(defn- transpose
  [m]
  (mapv (fn [i] (m (+ (quot i 4) (* 4 (mod i 4))))) (range 16)))


(defn- joints-buffer
  [matrices]
  (let [b (little (byte-array (* 128 (count matrices))))]
    (doseq [m matrices x (concat m (transpose (scene/mat4-invert m)))]
      (.putFloat b (float x)))
    (.array b)))


(defn- commands
  [{:keys [document binary matrices morph albedo orm indices]}]
  (let [bindings [[[0 0] :read-only-storage #{:vertex} {}]
                  [[0 1] :texture #{:fragment} {:sample :float :dim :2d}]
                  [[0 2] :texture #{:fragment} {:sample :float :dim :2d}]]
        layouts [{:stride (get-in document [:bufferViews 0 :byteStride]) :step :vertex
                  :attrs [[0 0 :float32x3] [1 12 :float32x3] [2 40 :float32x2]
                          [3 48 :uint16x4] [4 56 :float32x4]]}
                 {:stride 12 :step :vertex :attrs [[5 0 :float32x3]]}]]
    (trace/envelope
      [(buffer :fox/vertices #{:vertex} (source-bytes document binary 0))
       (buffer :fox/morph #{:vertex} (source-bytes document binary 1))
       (buffer :fox/indices #{:index} (source-bytes document binary 2))
       (buffer :fox/joints #{:storage} (joints-buffer matrices))
       (texture :fox/albedo :rgba8unorm-srgb [64 64 1] #{:sampled :copy-dst} albedo)
       (texture :fox/orm :rgba8unorm [64 64 1] #{:sampled :copy-dst} orm)
       (texture :fox/color :rgba8unorm [width height 1] #{:copy-src :render-attachment} nil)
       (texture :fox/depth :depth32float [width height 1] #{:render-attachment} nil)
       (trace/program :fox/body (shader morph) bindings layouts)
       {:dao.nao.wgpu/op :dao.nao.wgpu/pass
        :dao.nao.wgpu/steps [{:kind :render
                              :colors [{:target (write-ref :fox/color 7)
                                        :load :clear :store :store :clear (mapv #(/ % 255.0) background)}]
                              :depth-stencil {:target (write-ref :fox/depth 8)
                                              :depth-load :clear :depth-store :discard :depth-clear 1}
                              :ops [{:program :fox/body :entry {:vertex "vs" :fragment "fs"}
                                     :state {:depth-stencil {:format :depth32float :compare :less :write? true}}
                                     :vertices {0 (resource-ref :fox/vertices 1) 1 (resource-ref :fox/morph 2)}
                                     :index (assoc (resource-ref :fox/indices 3) :format :uint16)
                                     :bind {[0 0] (resource-ref :fox/joints 4) [0 1] (resource-ref :fox/albedo 5) [0 2] (resource-ref :fox/orm 6)}
                                     :dao.nao.wgpu/stencil-reference 0
                                     :draw {:indexed? true :count (count indices)}}]}]}
       {:dao.nao.wgpu/op :dao.nao.wgpu/readback :dao.nao.wgpu/format :rgba8unorm
        :dao.nao.wgpu/source (assoc (resource-ref :fox/color 7) :revision [2 0] :rect [0 0 width height])}])))


(defn- dot
  [v w]
  (reduce + (map * v w)))


(defn- sat
  [n]
  (max 0.0 (min 1.0 n)))


(defn- srgb-decode
  [n]
  (if (<= n 0.04045) (/ n 12.92) (Math/pow (/ (+ n 0.055) 1.055) 2.4)))


(defn- srgb-encode
  [n]
  (if (<= n 0.0031308) (* 12.92 n) (- (* 1.055 (Math/pow n (/ 1.0 2.4))) 0.055)))


(defn- color-at
  [{:keys [albedo orm]} n [u v]]
  (let [offset (* 4 (+ (min 63 (max 0 (int (Math/floor (* u 64)))))
                       (* 64 (min 63 (max 0 (int (Math/floor (* v 64))))))))]
    (when (>= (bytes/get albedo (+ offset 3)) 128)
      (let [n (scene/vec3-normalize n)
            [nl nv nh] (mapv #(max 0.0 (dot n %)) [light eye halfway])
            [ao r metal] (mapv #(/ (bytes/get orm (+ offset %)) 255.0) [0 1 2])
            rough (max 0.1 r)
            a2 (Math/pow rough 4)
            d (+ 1.0 (* nh nh (- a2 1.0)))
            k (/ (Math/pow (+ rough 1.0) 2) 8.0)
            geometry (fn [n] (/ n (+ (* n (- 1.0 k)) k)))
            spec (/ (* a2 (geometry nl) (geometry nv))
                    (* Math/PI d d (max 0.001 (* 4.0 nl nv))))
            fresnel (Math/pow (- 1.0 (max 0.0 (dot eye halfway))) 5)]
        (conj (mapv (fn [i]
                      (let [base (srgb-decode (/ (bytes/get albedo (+ offset i)) 255.0))
                            f0 (+ (* 0.04 (- 1.0 metal)) (* metal base))
                            f (+ f0 (* (- 1.0 f0) fresnel))
                            diffuse (/ (* (- 1.0 f) (- 1.0 metal) base) Math/PI)
                            value (+ (* (+ diffuse (* spec f)) nl 1.6) (* base ao 0.22))]
                        (Math/round (* 255.0 (srgb-encode (sat value)))))) [0 1 2]) 255)))))


(defn- project
  [[x y z]]
  (let [[sx sy sz tx ty tz] projection]
    [(* 0.5 width (+ 1.0 (* z sx) tx))
     (* 0.5 height (- 1.0 (+ (* y sy) ty)))
     (+ (* x sz) tz)]))


(defn- raster
  [fixture positions normals]
  (let [{:keys [indices uvs]} fixture
        points (mapv project positions)
        rgba (bytes/alloc (* width height 4))
        mask (bytes/alloc (* width height))
        depths (double-array (* width height) 1.0)
        store! (fn [i color]
                 (doseq [[k c] (map-indexed vector color)]
                   (bytes/set! rgba (+ (* i 4) k) c)))]
    (dotimes [i (* width height)] (store! i background))
    (doseq [[a b c] (partition 3 indices)
            :let [[[ax ay az] [bx by bz] [cx cy cz]] (mapv points [a b c])
                  area (+ (* (- by cy) (- ax cx)) (* (- cx bx) (- ay cy)))]
            :when (> (abs area) 1e-9)
            x (range (max 0 (int (Math/floor (min ax bx cx)))) (min width (inc (int (max ax bx cx)))))
            y (range (max 0 (int (Math/floor (min ay by cy)))) (min height (inc (int (max ay by cy)))))
            :let [x1 (+ 0.5 x) y1 (+ 0.5 y)
                  wa (/ (+ (* (- by cy) (- x1 cx)) (* (- cx bx) (- y1 cy))) area)
                  wb (/ (+ (* (- cy ay) (- x1 cx)) (* (- ax cx) (- y1 cy))) area)
                  wc (- 1.0 wa wb)
                  z (+ (* wa az) (* wb bz) (* wc cz))
                  edge (min wa wb wc)
                  i (+ x (* y width))]
            :when (and (<= 0.0 z) (< z (aget depths i)) (> edge -0.015))]
      (let [mix (fn [values]
                  (mapv (fn [a1 b1 c1] (+ (* wa a1) (* wb b1) (* wc c1))) (values a) (values b) (values c)))
            [u v :as uv] (mix uvs)
            texel-edge (fn [p] (abs (- (* 64 p) (Math/rint (* 64 p)))))]
        (if (neg? edge)
          (bytes/set! mask i 0)
          (when-let [color (color-at fixture (mix normals) uv)]
            (aset depths i z)
            (store! i color)
            ;; These deterministic samples exclude triangle edges and UV texel ties.
            (bytes/set! mask i (if (and (> edge 0.018) (> (texel-edge u) 0.025)
                                        (> (texel-edge v) 0.025)) 1 0))))))
    {:rgba rgba :mask mask}))


(defn- rows
  [data offset count arity size]
  (let [b (little data)]
    (mapv (fn [i]
            (mapv (fn [j]
                    (let [at (int (+ offset (* size (+ (* i arity) j))))]
                      (if (= size 8) (.getDouble b at) (double (.getFloat b at)))))
                  (range arity)))
          (range count))))


(defn- poses
  [fixture]
  (let [{:keys [document binary matrices morph]} fixture
        positions (fields document binary 0)
        normals (fields document binary 1)
        joints (fields document binary 4)
        weights (fields document binary 5)
        deltas (fields document binary 6)
        pairs (fn [i] (map vector (joints i) (weights i)))
        transform (fn [p m]
                    (mapv (fn [i] (dot p (mapv #(m (+ i (* 4 %))) (range 4)))) (range 3)))]
    (mapv (fn [i]
            (let [p (mapv #(+ %1 (* morph %2)) (positions i) (deltas i))
                  posed (map (fn [[j w]] (mapv #(* w %) (transform (conj p 1.0) (matrices j)))) (pairs i))
                  n (map (fn [[j w]] (mapv #(* w %) (scene/inverse-transpose-3x3 (matrices j) (normals i)))) (pairs i))]
              [(apply mapv + posed) (scene/vec3-normalize (apply mapv + n))]))
          (range (count positions)))))


(defn input
  [id]
  (let [document (read-edn "asset/fox.gltf.edn")
        binary (read-file "asset/fox.bin")
        entry (some #(when (= id (:id %)) %) (:entries (read-edn "golden/pose.edn")))
        matrices (rows (read-file "golden/joints.bin") (get-in entry [:joint-matrices :byte-offset]) 24 16 8)
        skinned (read-file "golden/skin.bin")
        n (get-in document [:accessors 0 :count])
        expected-p (rows skinned (get-in entry [:positions :byte-offset]) n 3 4)
        expected-n (rows skinned (get-in entry [:normals :byte-offset]) n 3 4)
        sample {:id (keyword "fox-body" (name id)) :document document :binary binary :matrices matrices
                :morph (get-in entry [:morph-weights :body])
                :uvs (fields document binary 3) :indices (mapv first (fields document binary 7))
                :albedo (texture-data "FoxFurBaseColor") :orm (texture-data "FoxFurOcclusionRoughnessMetallic")}
        {:keys [rgba mask]} (raster sample expected-p expected-n)
        samples (reduce + (bytes/to-vector mask))]
    (when (< samples 500)
      (throw (ex-info "Insufficient interior raster samples" {:sample id :count samples})))
    {:fixture (assoc sample :golden (base64/encode rgba) :sample-mask (base64/encode mask) :samples samples)
     :commands (commands sample)}))


(defn replay
  [fixture commands]
  (let [history (mock/replay (mock/open 1) (pop commands))
        posed (poses fixture)
        {:keys [rgba]} (raster fixture (mapv first posed) (mapv second posed))
        [device out] (mock/execute (:mock history) (peek commands) {:readback-data (base64/encode rgba)})
        facts (into (into [] (mapcat :facts) (:trace history)) (mapcat :facts) out)
        readback (some #(when (= :dao.nao.wgpu/readback-ready (:dao.nao.wgpu/event %)) %) facts)]
    (when-not (and readback (= (count commands)
                               (count (filter #(= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %)) facts))))
      (throw (ex-info "Mock did not settle the fox trace" {:facts facts})))
    {:pixels (media/pixels readback) :accounting (mock/accounting device)}))
