(ns yang.postgraphics.surface
  "Pure contributors for semantic surface regions. The caller owns trusted pins,
   the current seal per field or slot, and submission to the GPU boundary."
  (:require [dao.host.bytes :as bytes]
            [dao.host.float :as float]
            [dao.host.text :as text]
            [dao.jing :as jing]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.word :as word]
            [dao.postgraphics.math :as math]
            [dao.postgraphics.raster :as raster]
            [dao.postgraphics.uast :as uast]
            [dao.postgraphics.world :as world]
            [yang.postgraphics.wgpu.uast :as wgpu-uast]))


(defn- refuse
  [reason & [evidence]]
  {:status :refused
   :diagnostics [(merge {:diagnostic/kind :yang.postgraphics.surface/refused
                         :reason reason}
                        evidence)]})


(defn- finite?
  [x]
  (and (number? x) (float/finite? (double x))))


(defn- tuple?
  [n pred x]
  (and (vector? x) (= n (count x)) (every? pred x)))


(defn- positive-u32?
  [x]
  (and (word/u32? x) (pos? x)))


(defn- pixel-size?
  [size]
  (and (tuple? 2 positive-u32? size)
       (let [[w h] size]
         (<= w (quot (quot command/blob-max 4) h)))))


(defn- portable-id?
  [x]
  (or (keyword? x) (and (string? x) (<= 1 (count x) 256))))


(defn manifest-id
  "Content identity for a portable semantic or lowering manifest. Supply pins
   from the caller's resolved catalog, including a separate pin for each role."
  [manifest]
  (keyword "hash" (str "blake3-" (world/digest manifest))))


(defn- address
  [value]
  (try
    (world/address value)
    (catch #?(:cljd Object :jolt Exception :cljs :default :clj Exception) _
      nil)))


(defn- pinned-manifest?
  [manifest pin]
  (and (some? pin)
       (try
         (= pin (manifest-id manifest))
         (catch #?(:cljd Object :jolt Exception :cljs :default :clj Exception) _
           false))))


(defn- slot?
  [{:keys [op/kind op/meta rect]}]
  (and (= :meta/region kind)
       (portable-id? (:node-id meta))
       (keyword? (:surface/kind meta))
       (tuple? 4 finite? rect)
       (every? pos? (drop 2 rect))))


(defn- seal-id
  [seal]
  (address (dissoc seal :id)))


(defn- verified-seal?
  [seal]
  (and (map? seal) (positive-u32? (:tick seal))
       (some? (:id seal)) (= (:id seal) (seal-id seal))))


(defn- uast-payload
  [{:keys [slot definition pixel-size pins]}]
  {:slot (select-keys (:op/meta slot) [:node-id :surface/kind :surface/data])
   :rect (:rect slot) :definition definition :pixel-size pixel-size
   :semantic (:semantic pins)})


(defn seal-uast-revision
  "Seal a semantic input snapshot for both peers. Pass the authoritative previous
   seal for this slot (nil at creation), and a positive, strictly increasing tick.
   The owner publishes the returned seal ID as the trusted presentation pin."
  [request previous tick]
  (let [payload (uast-payload request)
        identity (select-keys (:slot payload) [:node-id :surface/kind])
        basis (address payload)]
    (cond
      (not (and (slot? (:slot request)) (pixel-size? (:pixel-size request)) basis))
      (refuse :invalid-snapshot)

      (and (some? previous)
           (not (and (verified-seal? previous) (= identity (:slot previous)))))
      (refuse :unverified-revision)

      (not (and (positive-u32? tick) (> tick (get previous :tick 0))))
      (refuse :non-monotonic-revision)

      :else
      (let [seal {:slot identity :tick tick :basis basis
                  :previous-id (:id previous) :previous-tick (get previous :tick 0)}]
        {:status :ok :revision (assoc seal :id (seal-id seal))}))))


(defn- verified-uast-revision?
  [{:keys [revision pins] :as request}]
  (and (verified-seal? revision)
       (= (:id revision) (:revision pins))
       (= (:slot revision) (select-keys (:op/meta (:slot request)) [:node-id :surface/kind]))
       (= (:basis revision) (address (uast-payload request)))
       (word/u32? (:previous-tick revision))
       (< (:previous-tick revision) (:tick revision))))


(defn- readmit
  [definition]
  (if (= :admitted (:status definition))
    (let [graph (:graph definition)]
      (uast/admit (when (map? graph)
                    (assoc graph :dao.postgraphics.model/definition (address graph)
                           :version uast/version))))
    (uast/admit definition)))


(defn- prepare-uast
  [role {:keys [slot semantic-manifest lowering-manifest definition pixel-size pins] :as request}]
  (cond
    (not (and (slot? slot) (pixel-size? pixel-size)))
    (refuse :invalid-slot)

    (not (and (= :semantic (:role semantic-manifest)) (= role (:role lowering-manifest))))
    (refuse :manifest-role)

    (not (and (pinned-manifest? semantic-manifest (:semantic pins))
              (pinned-manifest? lowering-manifest (get pins role))))
    (refuse :unverified-manifest)

    (not (and (= (:surface/kind semantic-manifest) (get-in slot [:op/meta :surface/kind]))
              (= (:semantic pins) (:semantic-id lowering-manifest))))
    (refuse :manifest-mismatch)

    (not (and (string? (:meaning semantic-manifest))
              (seq (:meaning semantic-manifest))
              (positive-u32? (:revision semantic-manifest))
              (positive-u32? (:revision lowering-manifest))
              (#{:linear-srgb :srgb} (:output-color-space semantic-manifest))
              (= :straight (:alpha-mode semantic-manifest))))
    (refuse :manifest-schema)

    (not (verified-uast-revision? request))
    (refuse :unverified-revision)

    :else
    (let [{:keys [status graph key diagnostics] :as admitted} (readmit definition)
          {:keys [inputs outputs fields textures]} graph
          uniforms (filterv :uniform inputs)
          varying (vec (remove :uniform inputs))
          params (get-in slot [:op/meta :surface/data] {})
          output (first outputs)]
      (cond
        (not= :admitted status) (refuse :uast-refused {:causes diagnostics})
        (not= (address inputs) (address (:input-schema semantic-manifest)))
        (refuse :input-schema-mismatch)
        (not (and (set? (:coverage lowering-manifest))
                  (contains? (:coverage lowering-manifest) (:graph key))
                  (= :fragment (:stage graph))
                  (empty? fields) (empty? textures)
                  (= 1 (count outputs))
                  (= [:vec :f32 4] (:type output))
                  (= :linear-srgb (:domain output))
                  (= [0 1] (:range output))
                  (or (empty? varying)
                      (and (= 1 (count varying))
                           (= [:vec :f32 2] (:type (first varying)))
                           (= :surface/uv (:domain (first varying)))
                           (= [0 1] (:range (first varying)))))
                  (not-any? #(and (map? %) (#{:dpdx :dpdy :fwidth} (:op %)))
                            (tree-seq coll? seq graph))))
        (refuse :uncovered-graph)

        (not (and (map? params) (= (set (keys params)) (set (map :name uniforms)))))
        (refuse :invalid-domain-inputs)

        :else
        {:status :ok :admitted admitted :params params :uv-name (:name (first varying))
         :output-name (:name output) :output-color-space (:output-color-space semantic-manifest)}))))


(def ^:private vertex-position
  "fn surface_position(i: u32) -> vec2<f32> {
     return vec2<f32>(f32((i << 1u) & 2u), f32(i & 2u));
   }")


(defn- vertex-source
  [uv?]
  (str vertex-position
       (if uv?
         "struct SurfaceVertex {
            @builtin(position) position: vec4<f32>,
            @location(0) uv: vec2<f32>,
          }
          @vertex fn surface_vertex(@builtin(vertex_index) i: u32) -> SurfaceVertex {
            let uv = surface_position(i);
            return SurfaceVertex(vec4<f32>(uv * vec2<f32>(2.0, -2.0) + vec2<f32>(-1.0, 1.0), 0.0, 1.0), uv);
          }"
         "@vertex fn surface_vertex(@builtin(vertex_index) i: u32) -> @builtin(position) vec4<f32> {
            let uv = surface_position(i);
            return vec4<f32>(uv * vec2<f32>(2.0, -2.0) + vec2<f32>(-1.0, 1.0), 0.0, 1.0);
          }")))


(defn- program
  [id source bindings]
  {:dao.nao.wgpu/op :dao.nao.wgpu/program :dao.nao.wgpu/id id
   :dao.nao.wgpu/wgsl source :dao.nao.wgpu/digest (jing/blake3-bytes (text/utf8-encode source))
   :dao.nao.wgpu/bindings bindings :dao.nao.wgpu/vertex []})


(defn- texture
  [id [w h] format usage revision]
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/action :put
   :dao.nao.wgpu/id id :dao.nao.wgpu/kind :texture :dao.nao.wgpu/extent [w h 1]
   :dao.nao.wgpu/format format :dao.nao.wgpu/usage usage :dao.nao.wgpu/next-revision revision})


(defn- render-batch
  "Allocate one offscreen target and publish its exact read reference with the
   normalized commands. The caller supplies a fresh batch ID and request span."
  [{:keys [epoch request-start batch-id generation-start] :or {generation-start 1}}
   size format setup shader fragment bind specialization]
  (if-not (and (word/u32? epoch) (positive-u32? request-start)
               (word/u32? (+ request-start (count setup) 2))
               (positive-u32? generation-start)
               (word/u32? (+ generation-start (count setup)))
               (portable-id? batch-id))
    (refuse :invalid-command-context)
    (let [target [batch-id :output]
          generation (+ generation-start (count setup))
          program-id (:dao.nao.wgpu/id shader)
          draw (cond-> {:program program-id :entry {:vertex "surface_vertex" :fragment fragment}
                        :state {:targets [{:format format}]}
                        :draw {:count 3} :dao.nao.wgpu/stencil-reference 0}
                 (seq bind) (assoc :bind bind)
                 specialization (assoc :specialization-digest specialization))
          pass {:dao.nao.wgpu/op :dao.nao.wgpu/pass
                :dao.nao.wgpu/steps
                [{:kind :render :ops [draw]
                  :colors [{:target {:resource target :generation generation
                                     :dao.nao.wgpu/expected-revision [1 0]
                                     :dao.nao.wgpu/next-revision [2 0]}
                            :load :clear :clear [0 0 0 0] :store :store}]}]}
          commands (mapv (fn [i c]
                           (assoc c :dao.nao.wgpu/epoch epoch
                                  :dao.nao.wgpu/request [(+ request-start i) 0]))
                         (range) (into setup [(texture target size format #{:render-attachment :copy-src} [1 0])
                                              shader pass]))]
      (if (every? command/valid? commands)
        {:status :ok :commands (mapv command/normalize commands)
         :output {:resource target :generation generation :revision [2 0]} :format format}
        (refuse :invalid-command-batch)))))


(defn lower-uast-wgpu
  "Lower a pinned fragment using packed uniforms and optional interpolated
   top-left UVs. GPU context supplies :epoch, :request-start, a fresh :batch-id,
   and the next resource :generation-start (defaults to 1 for a fresh device).
   The caller sequences each command after its dependencies are published.
   The outer :revision identifies the authoritative semantic snapshot."
  [{:keys [pins revision pixel-size gpu] :as request}]
  (let [{:keys [status admitted params uv-name output-color-space] :as prepared}
        (prepare-uast :wgpu request)]
    (if (not= :ok status)
      prepared
      (let [manifest (:wgpu pins)
            compiled (wgpu-uast/compile-wgsl
                       admitted {:manifest manifest :approved [(get-in admitted [:key :graph]) manifest]
                                 :entry :surface_fragment :precision :f32 :features #{}
                                 :attribute-signature (mapv (juxt :name :type :uniform)
                                                            (get-in admitted [:graph :inputs]))
                                 :output-transfer (if (= :srgb output-color-space) :srgb-unorm :linear)
                                 :alpha-mode :straight})]
        (if (not= :ok (:status compiled))
          (refuse :wgsl-refused {:causes (:diagnostics compiled)})
          (let [packed (wgpu-uast/pack-uniforms compiled params)]
            (if (not= :ok (:status packed))
              (refuse :uniforms-refused {:causes (:diagnostics packed)})
              (let [{:keys [batch-id generation-start] :or {generation-start 1}} gpu
                    size (:size packed)
                    uniform? (pos? size)
                    uniform [batch-id :uniform]
                    setup (if uniform?
                            [{:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/action :put
                              :dao.nao.wgpu/id uniform :dao.nao.wgpu/kind :buffer
                              :dao.nao.wgpu/size size :dao.nao.wgpu/usage #{:uniform :copy-dst}
                              :dao.nao.wgpu/next-revision [1 0]
                              :dao.nao.wgpu/data (bytes/from-vector (:bytes packed))}]
                            [])
                    source (str (:wgsl compiled) "\n" (vertex-source (some? uv-name)))
                    shader (program [batch-id :program] source
                                    (if uniform? [[[0 0] :uniform #{:fragment} {:min-size size}]] []))
                    bind (when uniform? {[0 0] {:resource uniform :generation generation-start :revision [1 0]}})
                    result (render-batch gpu pixel-size :rgba8unorm setup shader "surface_fragment"
                                         bind (get-in compiled [:specialization-key :digest]))]
                (if (= :ok (:status result))
                  (merge compiled result {:revision revision :manifest-id manifest
                                          :output-color-space output-color-space :alpha-mode :straight})
                  result)))))))))


(defn evaluate-uast-software
  "Independently evaluate at top-left, row-major pixel centers. Return straight
   SDR RGBA in the declared transfer, with the oracle's own lowering pin."
  [{:keys [pins revision pixel-size] :as request}]
  (let [{:keys [status admitted params uv-name output-name output-color-space] :as prepared}
        (prepare-uast :software request)]
    (if (not= :ok status)
      prepared
      (try
        (let [[w h] pixel-size
              pixels (mapv (fn [i]
                             (let [uv [(/ (+ (mod i w) 0.5) w) (/ (+ (quot i w) 0.5) h)]
                                   p (cond-> params uv-name (assoc uv-name uv))
                                   rgba (get-in (uast/evaluate admitted {:params p})
                                                [:outputs output-name])]
                               (if (= :srgb output-color-space)
                                 (raster/linear->srgb rgba)
                                 rgba)))
                           (range (* w h)))]
          {:status :ok :pixels pixels :revision revision :pixel-size pixel-size
           :manifest-id (:software pins) :output-color-space output-color-space :alpha-mode :straight})
        (catch #?(:cljd Object :jolt Exception :cljs :default :clj Exception) e
          (refuse :software-evaluation-refused {:cause (ex-data e)}))))))


(defn verify-sdr-parity
  "Strict v11 §9 frame probe, using normalized SDR RGBA inputs with matched
   transfer and straight alpha. Permit two encoded RGB code values and require
   identical encoded alpha. Return the max delta in code values and SDR units."
  [reference oracle]
  (let [sdr? #(and (finite? %) (<= 0 % 1))
        tier :sdr-strict
        valid? (and (vector? reference) (vector? oracle) (seq reference)
                    (= (count reference) (count oracle))
                    (every? #(tuple? 4 sdr? %) reference)
                    (every? #(tuple? 4 sdr? %) oracle))]
    (if-not valid?
      (merge (refuse :invalid-sdr-samples) {:tier tier :max-channel-delta nil})
      (let [quantize #(math/mfloor (+ (* 255 %) 0.5))
            [max-delta max-alpha]
            (reduce (fn [[rgb-max alpha-max] [a b]]
                      (let [[r g blue alpha] (mapv #(math/mabs (- (quantize %1) (quantize %2))) a b)]
                        [(max rgb-max r g blue) (max alpha-max alpha)]))
                    [0 0] (map vector reference oracle))
            report {:tier tier :max-channel-delta (/ (double (max max-delta max-alpha)) 255.0)
                    :max-rgb-8bit-delta max-delta :max-alpha-8bit-delta max-alpha}]
        (merge report (if (and (<= max-delta 2) (zero? max-alpha))
                        {:status :ok}
                        (refuse :sdr-parity)))))))


(def ^:private encodings #{:rgba8unorm :rgba8unorm-srgb})


(defn- pixel-bytes?
  [data expected]
  (and (vector? data) (= expected (count data))
       (every? #(and (word/u32? %) (<= % 255)) data)))


(defn- byte-count
  [[w h]]
  (* 4 w h))


(defn- buffer-seal-id
  [{:keys [pixels] :as buffer}]
  (address (-> buffer
               (dissoc :pixels :id)
               (assoc :pixel-digest (jing/blake3-bytes (bytes/from-vector pixels))))))


(defn- sealed-buffer?
  [{:keys [id field-id owner-id tick revision pixel-size encoding pixels] :as buffer}]
  (and (portable-id? field-id) (portable-id? owner-id) (positive-u32? tick)
       (= revision [field-id tick]) (pixel-size? pixel-size) (encodings encoding)
       (pixel-bytes? pixels (byte-count pixel-size))
       (some? id) (= id (buffer-seal-id buffer))))


(defn- seal-buffer
  [buffer]
  {:status :ok :buffer (assoc buffer :id (buffer-seal-id buffer))})


(defn create-pixel-buffer
  "Create the first immutable seal for an owner and field. Pixels are a vector
   of unsigned RGBA bytes in row order. The field tick tracks the sealed
   snapshot independently of a GPU texture's resource revision."
  [{:keys [field-id owner-id tick pixel-size encoding pixels]}]
  (cond
    (not (and (portable-id? field-id) (portable-id? owner-id) (positive-u32? tick)
              (pixel-size? pixel-size) (encodings encoding)))
    (refuse :invalid-pixel-buffer)

    (not (pixel-bytes? pixels (byte-count pixel-size)))
    (refuse :invalid-pixel-bytes)

    :else
    (seal-buffer {:field-id field-id :owner-id owner-id :tick tick :revision [field-id tick]
                  :previous-id nil :pixel-size pixel-size :encoding encoding :pixels pixels})))


(defn- rect-within?
  [[w h] rect]
  (and (tuple? 4 word/u32? rect)
       (let [[x y rw rh] rect]
         (and (pos? rw) (pos? rh) (<= (+ x rw) w) (<= (+ y rh) h)))))


(defn- pixel-offset
  [width x y]
  (* 4 (+ x (* width y))))


(defn- apply-dirty-rect
  [width buffer {:keys [rect pixels]}]
  (let [[x y rw rh] rect]
    (reduce (fn [result row]
              (let [dst (pixel-offset width x (+ y row))
                    src (pixel-offset rw 0 row)]
                (reduce (fn [data i] (assoc data (+ dst i) (nth pixels (+ src i))))
                        result (range (* 4 rw)))))
            buffer (range rh))))


(defn seal-pixel-buffer-tick
  "Advance the caller-owned current head. Supply :owner-id, :tick, and
   :expected-id from that head, plus either full :pixels or a vector of
   :dirty-rects ({:rect [x y width height] :pixels bytes}). Later patches
   win on overlaps. All patches are validated before assembly."
  [{:keys [field-id pixel-size] :as buffer}
   {:keys [owner-id tick expected-id pixels dirty-rects] :as update-request}]
  (cond
    (not (sealed-buffer? buffer)) (refuse :unverified-pixel-buffer)
    (not= owner-id (:owner-id buffer)) (refuse :wrong-owner)
    (not= expected-id (:id buffer)) (refuse :stale-revision)
    (not (and (positive-u32? tick) (> tick (:tick buffer)))) (refuse :non-monotonic-revision)

    (= (contains? update-request :pixels) (contains? update-request :dirty-rects))
    (refuse :invalid-pixel-update)

    (and (contains? update-request :pixels) (not (pixel-bytes? pixels (byte-count pixel-size))))
    (refuse :invalid-pixel-bytes)

    (and (contains? update-request :dirty-rects)
         (not (and (vector? dirty-rects)
                   (every? (fn [{:keys [rect pixels]}]
                             (and (rect-within? pixel-size rect)
                                  (pixel-bytes? pixels (byte-count (subvec rect 2)))))
                           dirty-rects))))
    (refuse :invalid-dirty-rects)

    :else
    (seal-buffer (assoc buffer :tick tick :revision [field-id tick] :previous-id (:id buffer)
                        :pixels (or pixels (reduce (partial apply-dirty-rect (first pixel-size))
                                                   (:pixels buffer) dirty-rects))))))


(def ^:private pixel-fragment
  "@group(0) @binding(0) var surface_pixels: texture_2d<f32>;
   @fragment fn surface_fragment(@builtin(position) position: vec4<f32>) -> @location(0) vec4<f32> {
     return textureLoad(surface_pixels, vec2<i32>(position.xy), 0);
   }")


(defn- texel-rgba
  [{:keys [pixels pixel-size encoding]} x y]
  (let [offset (pixel-offset (first pixel-size) x y)
        rgba (mapv #(/ % 255.0) (subvec pixels offset (+ offset 4)))]
    (if (= :rgba8unorm-srgb encoding)
      (raster/srgb->linear rgba)
      rgba)))


(defn assemble-pixel-buffer-frame
  "Assemble one sealed revision for a compiled slot. The GPU batch uploads
   a complete texture snapshot and copies it through a native-size draw.
   Software pixels are independent, straight, linear RGBA texel reads."
  [{:keys [pixel-size pixels encoding revision id] :as buffer}
   {:keys [slot expected-id gpu]}]
  (cond
    (not (slot? slot)) (refuse :invalid-slot)
    (not (sealed-buffer? buffer)) (refuse :unverified-pixel-buffer)
    (not= expected-id id) (refuse :stale-revision)
    :else
    (let [[w h] pixel-size
          texture-id [(:batch-id gpu) :pixels]
          upload (assoc (texture texture-id pixel-size encoding #{:sampled :copy-dst} [1 0])
                        :dao.nao.wgpu/layout {:bytes-per-row (* 4 w) :rows-per-image h}
                        :dao.nao.wgpu/data (bytes/from-vector pixels))
          shader (program [(:batch-id gpu) :program] (str (vertex-source false) "\n" pixel-fragment)
                          [[[0 0] :texture #{:fragment} {:sample :float :dim :2d}]])
          bind {[0 0] {:resource texture-id :generation (get gpu :generation-start 1) :revision [1 0]}}
          batch (render-batch gpu pixel-size encoding [upload] shader "surface_fragment" bind nil)]
      (if (= :ok (:status batch))
        (assoc batch :revision revision :seal-id id :node-id (get-in slot [:op/meta :node-id])
               :pixel-size pixel-size
               :software-pixels (mapv #(texel-rgba buffer (mod % w) (quot % w)) (range (* w h))))
        batch))))


(defn- positive-finite?
  [x]
  (and (finite? x) (pos? x)))


(defn- inverse-position
  "Affine matrix [a b c d tx ty] maps surface-local logical coordinates to
   the supplied position's coordinate space."
  [[a b c d tx ty] [x y]]
  (let [det (- (* (double a) d) (* (double b) c))
        dx (- (double x) tx)
        dy (- (double y) ty)]
    (when (and (finite? det) (not (zero? det)))
      [(/ (- (* d dx) (* c dy)) det)
       (/ (- (* a dy) (* b dx)) det)])))


(defn- viewport
  [[w h] [_ _ cw ch] fit]
  (let [sx (/ w cw)
        sy (/ h ch)
        [vw vh] (case fit
                  :fill [w h]
                  :crop [cw ch]
                  (if ((if (= :contain fit) <= >=) sx sy)
                    [w (* ch sx)]
                    [(* cw sy) h]))]
    [(/ (- w vw) 2.0) (/ (- h vh) 2.0) vw vh]))


(defn- clamp
  [x lo hi]
  (max lo (min hi x)))


(defn- bilinear
  [[fx fy] [cx cy cw ch]]
  (let [ix (math/mfloor fx)
        iy (math/mfloor fy)
        dx (- fx ix)
        dy (- fy iy)
        x0 (clamp ix cx (+ cx cw -1))
        x1 (clamp (inc ix) cx (+ cx cw -1))
        y0 (clamp iy cy (+ cy ch -1))
        y1 (clamp (inc iy) cy (+ cy ch -1))]
    [[x0 y0 (* (- 1.0 dx) (- 1.0 dy))]
     [x1 y0 (* dx (- 1.0 dy))]
     [x0 y1 (* (- 1.0 dx) dy)]
     [x1 y1 (* dx dy)]]))


(defn local-position->texel
  "Apply the inverse affine transform, then DPI. Fit the top-left source crop
   (integer texel rect) into the device-pixel box, centered. :crop uses one
   device pixel per texel. Hit the half-open intersection of box and viewport.
   UV is relative to the full texture, in the declared origin. Linear
   coordinates are texel-center based and taps clamp to the source crop.
   When a buffer is supplied the expected revision is its content seal ID.
   Sampled RGBA is straight and linear."
  [{:keys [local-position logical-size pixel-size origin dpi-scale fit crop-rect
           sampling transform presented-revision expected-revision buffer]
    :or {origin :top-left dpi-scale 1.0 fit :fill sampling :nearest
         transform [1.0 0.0 0.0 1.0 0.0 0.0]}}]
  (cond
    (not (and (some? expected-revision) (= presented-revision expected-revision)))
    (refuse :stale-revision)

    (not (and (tuple? 2 finite? local-position) (tuple? 2 positive-finite? logical-size)
              (pixel-size? pixel-size) (positive-finite? dpi-scale)
              (#{:top-left :bottom-left} origin) (#{:fill :contain :cover :crop} fit)
              (#{:nearest :linear} sampling)))
    (refuse :invalid-geometry)

    (not (tuple? 6 finite? transform)) (refuse :invalid-transform)

    (and (some? crop-rect) (not (rect-within? pixel-size crop-rect))) (refuse :invalid-crop)

    (and (some? buffer)
         (not (and (sealed-buffer? buffer) (= pixel-size (:pixel-size buffer))
                   (= expected-revision (:id buffer)))))
    (refuse :unverified-pixel-buffer)

    :else
    (if-let [position (inverse-position transform local-position)]
      (let [[w h :as device-size] (mapv #(* (double %) dpi-scale) logical-size)
            [x y :as device-position] (mapv #(* % dpi-scale) position)
            [pw ph] pixel-size
            [cx cy cw ch :as source] (or crop-rect [0 0 pw ph])
            [vx vy vw vh :as fitted] (when (every? positive-finite? device-size)
                                       (viewport device-size source fit))
            right (when fitted (+ vx vw))
            bottom (when fitted (+ vy vh))]
        (cond
          (not (and fitted (every? finite? (into fitted [right bottom]))
                    (pos? vw) (pos? vh) (every? finite? device-position)))
          (refuse :invalid-geometry)

          (not (and (<= (max 0.0 vx) x) (< x (min w right))
                    (<= (max 0.0 vy) y) (< y (min h bottom))))
          {:status :out-of-bounds}

          :else
          (let [sx (+ cx (* cw (/ (- x vx) vw)))
                sy (+ cy (* ch (/ (- y vy) vh)))
                bottom-left? (= :bottom-left origin)
                sy-origin (if bottom-left? (- ph sy) sy)
                uv [(/ sx pw) (/ sy-origin ph)]
                base {:status :ok :uv uv :revision presented-revision
                      :viewport (mapv #(/ (double %) dpi-scale) fitted)}]
            (if (= :nearest sampling)
              (let [tx (clamp (math/mfloor sx) cx (+ cx cw -1))
                    top-y (clamp (math/mfloor sy) cy (+ cy ch -1))
                    ty (if bottom-left? (- ph top-y 1) top-y)]
                (cond-> (assoc base :texel [tx ty])
                  buffer (assoc :rgba (texel-rgba buffer tx ty))))
              (let [continuous [(- sx 0.5) (- sy-origin 0.5)]
                    crop (if bottom-left? [cx (- ph cy ch) cw ch] source)
                    taps (bilinear continuous crop)]
                (cond-> (assoc base :texel-position continuous :taps taps)
                  buffer (assoc :rgba (reduce (fn [rgba [tx ty weight]]
                                                (mapv + rgba (mapv #(* weight %) (texel-rgba buffer tx ty))))
                                              [0.0 0.0 0.0 0.0] taps))))))))
      (refuse :degenerate-transform))))
