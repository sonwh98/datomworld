(ns dao.postgraphics.p2-stage
  "A minimal SDR composition of the two P3 plane samples, intersecting depth
   geometry and a translucent HUD. Both hosts consume the same commands."
  (:require [clojure.string :as str]
            [dao.host.bytes :as bytes]
            [dao.nao.wgpu.mock :as mock]
            [dao.postgraphics.p2-media :as media]
            [dao.postgraphics.p2-trace :as trace]
            [dao.stream.base64 :as base64]))


(def width (* 2 media/width))
(def height media/height)
(def hud [28 22 80 9])
(def hud-color [0.06 0.32 0.44 0.5])


(def triangles
  [{:points [[21.25 6.25 0.24] [85.25 12.25 0.67] [52.25 31.25 0.25]]
    :color [0.75 0.18 0.06 1.0]}
   {:points [[37.25 5.75 0.72] [98.25 25.25 0.25] [48.25 29.75 0.64]]
    :color [0.10 0.34 0.67 1.0]}])


(defn- write-ref
  [resource generation]
  {:resource resource :generation generation
   :dao.nao.wgpu/expected-revision [1 0] :dao.nao.wgpu/next-revision [2 0]})


(defn- texture
  [id format usage]
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/action :put :dao.nao.wgpu/id id
   :dao.nao.wgpu/kind :texture :dao.nao.wgpu/extent [width height 1] :dao.nao.wgpu/format format
   :dao.nao.wgpu/next-revision [1 0] :dao.nao.wgpu/usage usage})


(defn- rgba
  [v]
  (str "vec4f(" (str/join "," (map double v)) ")"))


(defn- cpu-decode
  [x]
  (if (<= x 0.04045) (/ x 12.92) (Math/pow (/ (+ x 0.055) 1.055) 2.4)))


(defn- cpu-encode
  [x]
  (let [x (min 1.0 (max 0.0 x))]
    (if (<= x 0.0031308) (* 12.92 x) (- (* 1.055 (Math/pow x (/ 1.0 2.4))) 0.055))))


(defn- linear-plane-program
  [program id x]
  (let [source (-> (:dao.nao.wgpu/wgsl program)
                   (str/replace "let p = vec2i(pos.xy);" (str "let p = vec2i(pos.xy) - vec2i(" x ",0);"))
                   (str/replace "return vec4f(dot(" "return vec4f(linear(vec3f(dot(")
                   (str/replace "yuv), 1.0);" "yuv))), 1.0);"))
        transfer "fn linear(x:vec3f) -> vec3f {
                    let c = clamp(x,vec3f(0),vec3f(1));
                    return select(pow((c + 0.055)/1.055,vec3f(2.4)),c/12.92,c<=vec3f(0.04045));
                  }"]
    (trace/program id (str source transfer) (:dao.nao.wgpu/bindings program) [])))


(defn- geometry-program
  []
  (let [point (fn [[x y z]] (rgba [(- (/ (* 2 x) width) 1) (- 1 (/ (* 2 y) height)) z 1]))
        positions (str/join "," (map point (mapcat :points triangles)))]
    (trace/program :stage/mesh
                   (str "@vertex fn vs(@builtin(vertex_index) i:u32) -> @builtin(position) vec4f {
                           let positions = array(" positions "); return positions[i]; }
                         @fragment fn back() -> @location(0) vec4f { return " (rgba (:color (first triangles))) "; }
                         @fragment fn front() -> @location(0) vec4f { return " (rgba (:color (second triangles))) "; }")
                   [] [])))


(defn- transfer-program
  []
  (trace/program :stage/encode
                 (str trace/vertex-shader
                      "@group(0) @binding(0) var working:texture_2d<f32>;
                       @fragment fn fs(@builtin(position) pos:vec4f) -> @location(0) vec4f {
                         let c = clamp(textureLoad(working,vec2i(pos.xy),0).rgb,vec3f(0),vec3f(1));
                         let srgb = select(1.055*pow(c,vec3f(1.0/2.4))-0.055,12.92*c,c<=vec3f(0.0031308));
                         return vec4f(srgb, 1.0);
                       }")
                 [[[0 0] :texture #{:fragment} {:sample :unfilterable-float :dim :2d}]] []))


(defn- op
  [program fragment]
  {:program program :entry {:vertex "vs" :fragment fragment}
   :draw {:count 3} :dao.nao.wgpu/stencil-reference 0})


(defn- commands
  [inputs]
  (let [histories (mapv :commands inputs)
        planes (vec (mapcat #(take 2 %) histories))
        uniforms (fn [n index]
                   (let [c (nth planes n)]
                     {:resource (:dao.nao.wgpu/id c) :generation index :revision [1 0]}))
        depth-off {:format :depth32float :compare :always :write? false}
        depth-on {:format :depth32float :compare :less :write? true}
        blend {:operation :add :src-factor :src-alpha :dst-factor :one-minus-src-alpha}
        hud-program (trace/program :stage/hud
                                   (str trace/vertex-shader "@fragment fn fs() -> @location(0) vec4f {
                                     return " (rgba hud-color) "; }") [] [])
        two-planes (mapv (fn [i id]
                           (let [n (* i 2) x (* media/width i)]
                             (assoc (op id "fs") :state {:depth-stencil depth-off}
                                    :viewport [x 0 media/width height 0 1]
                                    :bind {[0 0] (uniforms n (inc n)) [0 1] (uniforms (inc n) (+ n 2))})))
                         [0 1] [:stage/nv12 :stage/p010])
        color (fn [target] {:target target :clear [0 0 0 1] :load :clear :store :store})
        depth {:target (write-ref :stage/depth 6) :depth-load :clear :depth-store :discard :depth-clear 1}]
    (trace/envelope
      (into planes
            [(texture :stage/linear :rgba16float #{:sampled :render-attachment})
             (texture :stage/depth :depth32float #{:render-attachment})
             (texture :stage/sdr :rgba8unorm #{:copy-src :render-attachment})
             (linear-plane-program (get-in histories [0 3]) :stage/nv12 0)
             (linear-plane-program (get-in histories [1 3]) :stage/p010 media/width)
             (geometry-program) hud-program (transfer-program)
             {:dao.nao.wgpu/op :dao.nao.wgpu/pass
              :dao.nao.wgpu/steps
              [{:kind :render :colors [(color (write-ref :stage/linear 5))] :depth-stencil depth
                :ops (into two-planes
                           [(assoc (op :stage/mesh "back") :state {:depth-stencil depth-on})
                            (assoc (op :stage/mesh "front") :state {:depth-stencil depth-on}
                                   :draw {:count 3 :first 3})
                            (assoc (op :stage/hud "fs") :scissor hud
                                   :state {:depth-stencil depth-off
                                           :targets [{:format :rgba16float :blend {:color blend :alpha blend}}]})])}
               {:kind :render :colors [(color (write-ref :stage/sdr 7))]
                :ops [(assoc (op :stage/encode "fs")
                             :bind {[0 0] {:resource :stage/linear :generation 5 :revision [2 0]}})]}]}
             {:dao.nao.wgpu/op :dao.nao.wgpu/readback :dao.nao.wgpu/format :rgba8unorm
              :dao.nao.wgpu/source {:resource :stage/sdr :generation 7 :revision [2 0]
                                    :rect [0 0 width height]}}]))))


(defn- depth-at
  [[[ax ay az] [bx by bz] [cx cy cz]] x y]
  (let [d (+ (* (- by cy) (- ax cx)) (* (- cx bx) (- ay cy)))
        a (/ (+ (* (- by cy) (- x cx)) (* (- cx bx) (- y cy))) d)
        b (/ (+ (* (- cy ay) (- x cx)) (* (- ax cx) (- y cy))) d)
        c (- 1.0 a b)]
    (when (and (pos? a) (pos? b) (pos? c))
      (+ (* a az) (* b bz) (* c cz)))))


(defn- composite
  [images]
  (let [[hx hy hw hh] hud
        out (bytes/alloc (* width height 4))]
    (doseq [y (range height) x (range width)
            :let [image (nth images (quot x media/width))
                  offset (* 4 (+ (mod x media/width) (* media/width y)))
                  px (+ x 0.5) py (+ y 0.5)
                  mesh (->> triangles
                            (keep #(when-let [z (depth-at (:points %) px py)] [z (:color %)]))
                            (sort-by first) first second)
                  under (or mesh (mapv #(cpu-decode (/ (bytes/get image (+ offset %)) 255.0)) (range 3)))
                  over (if (and (<= hx px) (< px (+ hx hw)) (<= hy py) (< py (+ hy hh)))
                         (mapv #(+ (* 0.5 %1) (* 0.5 %2)) under hud-color) under)]]
      (doseq [k (range 3)]
        (bytes/set! out (+ (* 4 (+ x (* y width))) k)
                    (Math/round (* 255.0 (cpu-encode (nth over k))))))
      (bytes/set! out (+ (* 4 (+ x (* y width))) 3) 255))
    out))


(defn input
  [planes]
  (let [history (commands planes)
        golden (composite (mapv #(base64/decode (get-in % [:fixture :golden])) planes))]
    {:fixture {:id :yuv-3d-hud/sdr :golden (base64/encode golden)
               :planes (mapv :fixture planes)}
     :commands history}))


(defn replay
  [{:keys [planes]} commands]
  (let [history (mock/replay (mock/open 1) (pop commands))
        images (mapv (fn [i fixture]
                       (media/decode-planes fixture (subvec commands (* i 2) (+ (* i 2) 2))))
                     [0 1] planes)
        packed (composite images)
        stride 512
        _ (when-not (= stride (* width 4)) (throw (ex-info "Unexpected stage pitch" {})))
        [device out] (mock/execute (:mock history) (peek commands) {:readback-data (base64/encode packed)})
        facts (into (into [] (mapcat :facts) (:trace history)) (mapcat :facts) out)
        readback (some #(when (= :dao.nao.wgpu/readback-ready (:dao.nao.wgpu/event %)) %) facts)]
    (when-not (and readback (= (count commands)
                               (count (filter #(= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %)) facts))))
      (throw (ex-info "Mock did not settle the composed media trace" {:facts facts})))
    {:pixels (media/pixels readback) :accounting (mock/accounting device)}))
