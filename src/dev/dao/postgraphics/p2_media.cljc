(ns dao.postgraphics.p2-media
  "The SDR fixture plane probe. CPU replay reads the uploaded bytes using
   their command layouts. The independent reference is the fixture golden."
  (:require [dao.host.bytes :as bytes]
            [dao.nao.wgpu.mock :as mock]
            [dao.postgraphics.p2-trace :as demo]
            [dao.stream.base64 :as base64]))


(def width 64)
(def height 36)


(defn- field
  [x]
  (str (double x)))


(defn- source
  [ten? [x-offset y-offset] [[y-base y-scale] [c-base c-scale]] matrix]
  (let [type (if ten? "u32" "f32")
        luma (if ten? "f32(textureLoad(luma, p, 0).r >> 6u)" "textureLoad(luma, p, 0).r * 255.0")
        chroma (if ten?
                 "vec2f(f32(textureLoad(chroma, vec2i(2*p.x,p.y), 0).r >> 6u),
                        f32(textureLoad(chroma, vec2i(2*p.x+1,p.y), 0).r >> 6u))"
                 "textureLoad(chroma, p, 0).rg * 255.0")
        row (fn [xs] (str "dot(vec3f(" (apply str (interpose "," (map field xs))) "), yuv)"))]
    (str demo/vertex-shader
         "@group(0) @binding(0) var luma:texture_2d<" type ">;"
         "@group(0) @binding(1) var chroma:texture_2d<" type ">;"
         "fn codes(q:vec2i) -> vec2f {
            let p = clamp(q,vec2i(0),vec2i(31,17));
            return " chroma ";
          }
          @fragment fn fs(@builtin(position) pos:vec4f) -> @location(0) vec4f {
            let p = vec2i(pos.xy);
            let c = (vec2f(p) - vec2f(" (field x-offset) "," (field y-offset) ")) * 0.5;
            let i = vec2i(floor(c));
            let f = fract(c);
            let uv = mix(mix(codes(i),codes(i+vec2i(1,0)),f.x),
                         mix(codes(i+vec2i(0,1)),codes(i+vec2i(1,1)),f.x),f.y);
            let y = (" luma " - " (field y-base) ") / " (field y-scale) ";
            let cbcr = (uv - vec2f(" (field c-base) ")) / " (field c-scale) ";
            let yuv = vec3f(y, cbcr);
            return vec4f(" (apply str (interpose "," (map row matrix))) ", 1.0);
          }")))


(defn- plane-command
  [{:keys [extent buffer format stride payload]}]
  (let [[w h] extent
        [w format] (if (= :rg16uint format) [(* 2 w) :r16uint] [w format])]
    {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/action :put
     :dao.nao.wgpu/id buffer :dao.nao.wgpu/kind :texture :dao.nao.wgpu/extent [w h 1]
     :dao.nao.wgpu/format format :dao.nao.wgpu/usage #{:copy-dst :sampled}
     :dao.nao.wgpu/next-revision [1 0]
     :dao.nao.wgpu/data payload
     :dao.nao.wgpu/layout {:bytes-per-row stride :rows-per-image h}}))


(defn trace
  [{:keys [planes ten? siting levels matrix]}]
  (let [[luma chroma] (mapv plane-command planes)
        sample (if ten? :uint :float)
        bindings [[[0 0] :texture #{:fragment} {:sample sample :dim :2d}]
                  [[0 1] :texture #{:fragment} {:sample sample :dim :2d}]]
        refs (mapv (fn [c i] {:resource (:dao.nao.wgpu/id c) :generation i :revision [1 0]})
                   [luma chroma] [1 2])
        target {:resource :demo/plane-output :generation 3}
        color {:target (assoc target :dao.nao.wgpu/expected-revision [1 0]
                              :dao.nao.wgpu/next-revision [2 0])
               :load :clear :store :store :clear [0 0 0 1]}]
    (demo/envelope
      [luma chroma
       {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/action :put
        :dao.nao.wgpu/id :demo/plane-output :dao.nao.wgpu/kind :texture
        :dao.nao.wgpu/extent [width height 1] :dao.nao.wgpu/format :rgba8unorm
        :dao.nao.wgpu/usage #{:copy-src :render-attachment} :dao.nao.wgpu/next-revision [1 0]}
       (demo/program :demo/yuv (source ten? siting levels matrix) bindings [])
       {:dao.nao.wgpu/op :dao.nao.wgpu/pass
        :dao.nao.wgpu/steps [{:kind :render :colors [color]
                              :ops [{:program :demo/yuv :entry {:vertex "vs" :fragment "fs"}
                                     :dao.nao.wgpu/stencil-reference 0 :draw {:count 3}
                                     :bind (zipmap [[0 0] [0 1]] refs)}]}]}
       {:dao.nao.wgpu/op :dao.nao.wgpu/readback :dao.nao.wgpu/format :rgba8unorm
        :dao.nao.wgpu/source (assoc target :revision [2 0] :rect [0 0 width height])}])))


(defn- texture-codes
  [command]
  (let [data (base64/decode (:dao.nao.wgpu/data command))
        stride (get-in command [:dao.nao.wgpu/layout :bytes-per-row])
        format (:dao.nao.wgpu/format command)]
    (case format
      :r16uint (fn [row col]
                 (let [i (+ (* row stride) (* col 2))]
                   (unsigned-bit-shift-right (+ (bytes/get data i) (* 256 (bytes/get data (inc i)))) 6)))
      (fn [row col] (bytes/get data (+ (* row stride) col))))))


(defn- clamp
  [x lower upper]
  (min upper (max x lower)))


(defn- byte-channel
  [x]
  (long (#?(:cljs js/Math.round :default Math/round) (* 255.0 (clamp x 0.0 1.0)))))


(defn decode-planes
  [{[sx sy] :siting [[yb ys] [cb cs]] :levels matrix :matrix} commands]
  (let [y-at (texture-codes (first commands))
        uv-at (texture-codes (second commands))
        read-uv (fn [x y k]
                  (uv-at (clamp y 0 17) (+ (* 2 (clamp x 0 31)) k)))
        chroma (fn [x y k]
                 (let [u (/ (- x sx) 2.0) v (/ (- y sy) 2.0)
                       i (long (#?(:cljs js/Math.floor :default Math/floor) u))
                       j (long (#?(:cljs js/Math.floor :default Math/floor) v))
                       a (- u i) b (- v j)]
                   (+ (* (- 1 a) (- 1 b) (read-uv i j k))
                      (* a (- 1 b) (read-uv (inc i) j k))
                      (* (- 1 a) b (read-uv i (inc j) k))
                      (* a b (read-uv (inc i) (inc j) k)))))
        pixels (bytes/alloc (* width height 4))]
    (doseq [y (range height) x (range width)
            :let [yuv [(/ (- (y-at y x) yb) ys)
                       (/ (- (chroma x y 0) cb) cs)
                       (/ (- (chroma x y 1) cb) cs)]
                  rgb (mapv #(byte-channel (reduce + (map * % yuv))) matrix)]
            [k value] (map-indexed vector (conj rgb 255))]
      (bytes/set! pixels (+ (* y width 4) (* x 4) k) value))
    pixels))


(defn pixels
  [{:dao.nao.wgpu/keys [data extent stride]}]
  (let [[w h] extent
        src (base64/decode data)
        dst (bytes/alloc (* w h 4))]
    (dotimes [y h]
      (dotimes [x (* w 4)]
        (bytes/set! dst (+ (* y w 4) x) (bytes/get src (+ (* y stride) x)))))
    dst))


(defn compare!
  [fixture actual]
  (let [expected (base64/decode (:golden fixture))
        mask (some-> (:sample-mask fixture) base64/decode)
        n (bytes/length expected)]
    (when-not (and (= n (bytes/length actual))
                   (or (nil? mask) (= (bytes/length mask) (quot n 4))))
      (throw (ex-info "Readback or sample mask length differs from golden" {:sample (:id fixture)})))
    (let [delta (reduce max 0
                        (for [i (range n) :when (or (nil? mask) (pos? (bytes/get mask (quot i 4))))]
                          (abs (- (bytes/get expected i) (bytes/get actual i)))))]
      (when (> delta 2)
        (throw (ex-info "Readback differs from golden" {:sample (:id fixture) :max-delta delta})))
      delta)))


(defn replay
  "Run the mock custody reducer over this exact history and interpret the two
   plane uploads in software when its readback is dispatched."
  [fixture commands]
  (let [mock-history (mock/replay (mock/open 1) (pop commands))
        [mock out] (mock/execute (:mock mock-history) (peek commands)
                                 {:readback-data (base64/encode (decode-planes fixture commands))})
        facts (into (into [] (mapcat :facts) (:trace mock-history)) (mapcat :facts) out)
        readback (some #(when (= :dao.nao.wgpu/readback-ready (:dao.nao.wgpu/event %)) %) facts)]
    (when-not (and readback
                   (= (count commands) (count (filter #(= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %)) facts))))
      (throw (ex-info "Mock did not settle the plane trace" {:sample (:id fixture) :facts facts})))
    {:pixels (pixels readback) :accounting (mock/accounting mock)}))
