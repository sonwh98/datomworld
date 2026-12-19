(ns dao.postgraphics.p2-stencil
  "A nested-stencil text workload using the repository's curved-path layout
   and embedded alpha atlas. The reference samples the same glyph atlas in
   screen space through the intersection of the authored clips."
  (:require [dao.host.bytes :as bytes]
            [dao.nao.wgpu.mock :as mock]
            [dao.postgraphics.p2-media :as media]
            [dao.postgraphics.p2-trace :as trace]
            [dao.stream.base64 :as base64]
            [yang.postgraphics.wgpu.text :as text]))


(def width 80)
(def height 44)
(def clips [[5 7 68 34] [13 2 51 39]])
(def background [17 23 32 255])
(def outline [44 92 112 255])
(def fill [246 231 188 255])


(defn- glyphs
  []
  (let [atlas (text/default-atlas)
        placements (:placements
                     (text/path-glyph-placements
                       {:text "DATOM" :font-size 20 :path [[4.2 32.1] [20.2 20.1]
                                                           [42.3 15.1] [64.7 22.9] [76.2 34.4]]
                        :path-align :center}))]
    (mapv (fn [{:keys [text x y angle]}]
            (let [{:keys [u0 v0]} (text/lookup-glyph atlas (int (first text)))]
              {:center [x y] :basis [(Math/cos angle) (Math/sin angle)]
               :atlas-origin [(int (* u0 256)) (int (* v0 256))]}))
          placements)))


(defn- rgba
  [color]
  (mapv #(/ % 255.0) color))


(defn- wgsl
  [xs]
  (apply str (interpose "," (map double xs))))


(defn- source
  [glyphs]
  (let [glyph (fn [{:keys [center basis atlas-origin]}]
                (str "Glyph(vec2f(" (wgsl center) "),vec2f(" (wgsl basis)
                     "),vec2i(" (apply str (interpose "," atlas-origin)) "))"))]
    (str trace/vertex-shader
         "struct Glyph { center: vec2f, axis: vec2f, origin: vec2i };
          @group(0) @binding(0) var atlas:texture_2d<f32>;
          @fragment fn stamp() -> @location(0) vec4f { return vec4f(0.0); }
          fn ink(g:Glyph, p:vec2i) -> bool {
            if (any(p < vec2i(0)) || any(p >= vec2i(12,20))) { return false; }
            return textureLoad(atlas, g.origin+p, 0).a >= 0.5;
          }
          @fragment fn lettering(@builtin(position) pos:vec4f) -> @location(0) vec4f {
            let glyphs = array(" (apply str (interpose "," (map glyph glyphs))) ");
            var coverage = 0u;
            for(var i=0u; i<" (count glyphs) "u; i++) {
              let g = glyphs[i];
              let d = pos.xy-g.center;
              let uv = vec2i(floor(vec2f(dot(d,g.axis)+6.0, dot(d,vec2f(-g.axis.y,g.axis.x))+16.0)));
              if (ink(g,uv)) { coverage = 2u; }
              for(var oy=-1; oy<=1; oy++) {
                for(var ox=-1; ox<=1; ox++) {
                  if(ink(g,uv+vec2i(ox,oy))) { coverage = max(coverage,1u); }
                }
              }
            }
            if (coverage == 2u) { return vec4f(" (wgsl (rgba fill)) "); }
            if (coverage == 1u) { return vec4f(" (wgsl (rgba outline)) "); }
            discard;
            return vec4f(0.0);
          }")))


(defn- texture
  [id format extent usage]
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/action :put :dao.nao.wgpu/kind :texture
   :dao.nao.wgpu/id id :dao.nao.wgpu/next-revision [1 0]
   :dao.nao.wgpu/extent extent :dao.nao.wgpu/format format :dao.nao.wgpu/usage usage})


(defn- attachment
  [resource generation]
  {:resource resource :generation generation
   :dao.nao.wgpu/expected-revision [1 0] :dao.nao.wgpu/next-revision [2 0]})


(defn- op
  [program entry compare pass reference scissor]
  (let [stencil {:compare compare :fail :keep :depth-fail :keep :pass pass}]
    {:program program :entry {:vertex "vs" :fragment entry} :draw {:count 3}
     :dao.nao.wgpu/stencil-reference reference :scissor scissor
     :state {:targets [(cond-> {:format :rgba8unorm} (= entry "stamp") (assoc :write-mask #{}))]
             :depth-stencil {:format :depth24plus-stencil8 :compare :always :write? false
                             :stencil-front stencil :stencil-back stencil
                             :stencil-write-mask (if (= :keep pass) 0 255) :stencil-read-mask 255}}}))


(defn- commands
  [glyphs atlas]
  (trace/envelope
    [(texture :demo/text-target :rgba8unorm [width height 1] #{:copy-src :render-attachment})
     (texture :demo/stencil :depth24plus-stencil8 [width height 1] #{:render-attachment})
     (assoc (texture :demo/glyph-atlas :rgba8unorm [256 256 1] #{:sampled :copy-dst})
            :dao.nao.wgpu/data atlas :dao.nao.wgpu/layout {:bytes-per-row 1024 :rows-per-image 256})
     (trace/program :demo/stamp (str trace/vertex-shader
                                     "@fragment fn stamp() -> @location(0) vec4f { return vec4f(0.0); }") [] [])
     (trace/program :demo/lettering (source glyphs) [[[0 0] :texture #{:fragment} {:sample :float :dim :2d}]] [])
     {:dao.nao.wgpu/op :dao.nao.wgpu/pass
      :dao.nao.wgpu/steps [{:kind :render
                            :colors [{:target (attachment :demo/text-target 1)
                                      :load :clear :store :store :clear (rgba background)}]
                            :depth-stencil {:target (attachment :demo/stencil 2)
                                            :depth-load :clear :depth-store :discard :depth-clear 1
                                            :stencil-load :clear :stencil-store :discard :stencil-clear 0}
                            :ops [(op :demo/stamp "stamp" :always :replace 1 (first clips))
                                  (op :demo/stamp "stamp" :equal :increment-clamp 1 (second clips))
                                  (assoc (op :demo/lettering "lettering" :equal :keep 2 [0 0 width height])
                                         :bind {[0 0] {:resource :demo/glyph-atlas :generation 3
                                                       :revision [1 0]}})]}]}
     {:dao.nao.wgpu/op :dao.nao.wgpu/readback :dao.nao.wgpu/format :rgba8unorm
      :dao.nao.wgpu/source {:resource :demo/text-target :generation 1 :revision [2 0]
                            :rect [0 0 width height]}}]))


(defn- inside?
  [[x y w h] px py]
  (and (<= x px) (< px (+ x w)) (<= y py) (< py (+ y h))))


(defn- coverage
  [atlas glyph px py]
  (let [{[x y] :center [c s] :basis [u v] :atlas-origin} glyph
        a (- px x)
        b (- py y)
        gx (int (Math/floor (+ (* a c) (* b s) 6.0)))
        gy (int (Math/floor (+ (- (* b c) (* a s)) 16.0)))
        ink? (fn [i j]
               (and (<= 0 i 11) (<= 0 j 19)
                    (<= 128 (bytes/get atlas (+ 3 (* 4 (+ u i (* 256 (+ v j)))))))))]
    (cond (ink? gx gy) 2
          (some true? (for [i (range (dec gx) (+ gx 2))
                            j (range (dec gy) (+ gy 2))]
                        (ink? i j))) 1
          :else 0)))


(defn- oracle
  [glyphs atlas]
  (let [rgba (bytes/alloc (* width height 4))
        counts (frequencies
                 (for [y (range height) x (range width)]
                   (let [px (+ x 0.5) py (+ y 0.5)
                         coverage (if (every? #(inside? % px py) clips)
                                    (reduce max 0 (map #(coverage atlas % px py) glyphs)) 0)]
                     (doseq [[i c] (map-indexed vector ([background outline fill] coverage))]
                       (bytes/set! rgba (+ (* 4 (+ x (* width y))) i) c))
                     coverage)))]
    (when-not (every? #(pos? (get counts % 0)) [0 1 2])
      (throw (ex-info "Reference must contain background, outline and fill" {:counts counts})))
    rgba))


(defn input
  []
  (let [glyphs (glyphs)
        atlas (text/atlas-rgba-bytes)]
    {:fixture {:id :nested-stencil/curved-text :golden (base64/encode (oracle glyphs atlas))
               :glyphs glyphs}
     :commands (commands glyphs atlas)}))


(defn replay
  "Interpret the stencil operations in command order on a software surface.
   Readback bytes go through the mock's request-scoped custody path."
  [{:keys [glyphs]} commands]
  (let [history (mock/replay (mock/open 1) (pop commands))
        atlas (some #(when (= :demo/glyph-atlas (:dao.nao.wgpu/id %))
                       (base64/decode (:dao.nao.wgpu/data %))) commands)
        step (-> commands pop peek :dao.nao.wgpu/steps first)
        stride (* 256 (quot (+ (* 4 width) 255) 256))
        stencil (bytes/alloc (* width height))
        color (bytes/alloc (* stride height))
        put-pixel! (fn [x y rgba]
                     (doseq [[i c] (map-indexed vector rgba)]
                       (bytes/set! color (+ (* y stride) (* x 4) i) c)))]
    (doseq [x (range width) y (range height)]
      (put-pixel! x y background))
    (doseq [{:keys [program scissor state] reference :dao.nao.wgpu/stencil-reference} (:ops step)
            :let [[x y w h] scissor
                  {:keys [compare pass]} (get-in state [:depth-stencil :stencil-front])]
            px (range x (+ x w)) py (range y (+ y h))
            :let [i (+ px (* py width)) prior (bytes/get stencil i)]
            :when (or (= :always compare) (and (= :equal compare) (= prior reference)))]
      (case pass
        :replace (bytes/set! stencil i reference)
        :increment-clamp (bytes/set! stencil i (min 255 (inc prior)))
        :keep (when (= :demo/lettering program)
                (let [n (reduce max 0 (map #(coverage atlas % (+ px 0.5) (+ py 0.5)) glyphs))]
                  (when (pos? n)
                    (put-pixel! px py (if (= n 2) fill outline)))))))
    (let [[device out] (mock/execute (:mock history) (peek commands)
                                     {:readback-data (base64/encode color)})
          facts (into (into [] (mapcat :facts) (:trace history)) (mapcat :facts) out)
          readback (some #(when (= :dao.nao.wgpu/readback-ready (:dao.nao.wgpu/event %)) %) facts)]
      (when-not (and readback (= (count commands)
                                 (count (filter #(= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %)) facts))))
        (throw (ex-info "Mock did not settle the stencil trace" {:facts facts})))
      {:pixels (media/pixels readback) :accounting (mock/accounting device)})))
