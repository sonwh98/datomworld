(ns bench.postgraphics.p3-u6
  "P3 U6: qualification of the native flat command codec.

  The P3 U6 gate (docs/design/dao.nao.wgpu.md §9.6, architect ruling
  1797722400000) is a no-regression bound: Jolt steady p95 ≤ 1.10 × the
  frozen quiet-host U6 anchor. The retired 2 ms absolute is reported as a
  non-gated tracked goal. The measured span is the production encoder,
  `dao.nao.wgpu.flat-codec/encode`, from the batch the native seam hands it
  to the owned contiguous batch bytes. Admission, the seam's lowering,
  hashing and every parity check stay outside the timer.

  Workloads, each a prepared batch:

  * `:w2-1000` is the gated workload: one admitted presenting pass whose
    render step holds 1,000 draws in the P2 W2 mix (400 textured quads, 400
    solid triangles, 200 lit triangles). The boundary admits the command
    against a mock device, and the batch is the exact argument
    `dao.nao.wgpu.batch-abi/dispatch-bytes` passes to the encoder: physical
    backings and the native surface slot name.
  * `:w2-250`, `:w2-500` and `:w2-2000` are the same mix at other draw
    counts. They are informational and give the cost per draw.
  * `:u1-mixed`, `:u1-blob` and `:u1-empty` are the U1 golden command sets of
    `dao.nao.wgpu.flat-codec-test`. They are informational; their frames must
    equal the frozen fixtures under test/fixtures/postgraphics/v11/p3-u1.

  Modes of `-main`:

  * `bench!` (default, also the Jolt entry): one capture. Prepare every
    workload, then warm and time each back to back with a monotonic clock.
    Every frame, warm or timed, must equal the reference frame byte for byte,
    which is checked outside the timer. Writes `U6_OUT/run-U6_RUN.edn` and
    `U6_OUT/frames/NAME.b64`. `U6_PILOT=1` is a smoke capture.
  * `parity! DIR...` (JVM): write the portable decoder's transcript v1 for
    every `.bin` batch in each directory. A refused batch is one
    `refusal <reason>` line.
  * `summary!` (JVM): read every capture under `U6_OUT`, check that all
    captures of a workload produced one frame, compare each portable
    transcript with the Rust reader's, and apply the quiet-host capture rule
    and the 1.10 × frozen-anchor bound.

  Transcript v1 is a line form of decoded records that the portable decoder
  and the independent Rust reader (`cargo run --bin dwgb -- transcript`)
  both print, one value per line in UTF-8: `nil`, `bool 0|1`,
  `num <integer>`, `float <16 hex bits>`, `str <escaped>`,
  `kw [<ns>/]<name>`, `seq <n>` with n `item` blocks, `set <n>` with its
  `item` blocks sorted as text, and `map <n>` with n entries in key order,
  each a key block then its value block. The two decoders expose one wire
  datum differently, so the form compares what they agree on: an
  integer-valued binary64 field is one integer (the portable decoder returns
  a long), a u64 pair is a two-element sequence, and a blob, a digest and a
  text are all the text the portable decoder returns (padded Base64,
  lowercase hex, the text itself). The Rust reader renders blobs and digests
  the same way."
  (:require [bench.postgraphics.p0-common :as common]
            [dao.host.bytes :as bytes]
            [dao.host.float :as float]
            [dao.host.text :as text]
            [dao.jing :as jing]
            [dao.nao.wgpu.batch-abi :as abi]
            [dao.nao.wgpu.boundary :as boundary]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.flat-codec :as flat]
            [dao.nao.wgpu.flat-codec-test :as goldens]
            [dao.nao.wgpu.mock :as mock]
            [dao.nao.wgpu.word :as word]
            [dao.stream.base64 :as base64]
            #?@(:jolt [] :clj [[clojure.edn :as edn]
                               [clojure.java.io :as io]
                               [clojure.string :as str]])))


(def anchor-ms 493.89)
(def anchor-ratio 1.10)
(def limit-ms (* anchor-ms anchor-ratio))
(def tracked-goal-ms 2.0)
(def anchor-provenance
  "The frozen quiet-host U6 anchor's provenance (architect ruling 1797722400000).
  Any encoder/layout/workload/host/build change invalidates the anchor."
  {:commit "ba591175e" :jolt "45fe5194b" :chez "10.4.1" :host "shiva"
   :ruling 1797722400000})
(def runs 3)
(def gated :w2-1000)
(def draws 1000)
(def scaling [250 500 2000])


(def order
  "Capture order: the gated workload, the scaling series, then the U1 goldens."
  [gated :w2-250 :w2-500 :w2-2000 :u1-mixed :u1-blob :u1-empty])


;; ------------------------------------------------------------------ workload


(def mix
  "Draws per category, in the P2 W2 proportions (400 / 400 / 200 at 1,000)."
  {:textured-quads 2 :solid-triangles 2 :lit-triangles 1})


(def ^:private extent 64)
(def ^:private packed-bytes 48)
(def ^:private uniform-bytes 192)
(def ^:private slot-align 256)
(def ^:private light-bytes 48)
(def ^:private lights 4)
(def ^:private surface :main)


(def ^:private categories
  [{:program [:u6/program :textured] :vertices 6 :lights? false}
   {:program [:u6/program :solid] :vertices 3 :lights? false}
   {:program [:u6/program :lit] :vertices 3 :lights? true}])


(defn- draw-counts
  "Draws per category for `n` draws, as near to `mix` as integers allow."
  [n]
  (let [total (reduce + (vals mix))
        [quads solids] (map #(quot (* n %) total) (vals mix))]
    [quads solids (- n quads solids)]))


(def ^:private viewports
  [[0 0 1 1 0 1]
   [0 0 0.5 0.5 0 1]
   [0.5 0 0.5 1 0.25 1]
   [0 0.5 1 0.5 0 0.75]])


(def ^:private resources
  "The logical resources the workload reads."
  [[:u6/buffer :uniforms] [:u6/buffer :vertices] [:u6/buffer :lights]
   [:u6/texture :sprite] [:u6/texture :depth]])


(defn- read-ref
  "A committed read reference to a logical resource at its generation."
  [generations resource & kvs]
  (into {:resource resource :generation (generations resource) :revision word/one}
        (map vec (partition 2 kvs))))


(defn- draw
  "One render op with the descriptor shape of the P2 W2 canonical arm: a
  192-byte uniform at a 256-aligned dynamic offset, the sampled sprite and
  its sampler, one vertex buffer slice and no index buffer. A lit draw adds
  the light header."
  [i generations {:keys [program vertices lights?]} first-vertex light-slot]
  {:program program
   :entry {:vertex "vs_main" :fragment "fs_main"}
   :state {:targets [{:format :bgra8unorm}]
           :depth-stencil {:format :depth32float :compare :less :write? true}}
   :bind (cond-> {[0 0] (read-ref generations [:u6/buffer :uniforms] :size uniform-bytes
                                  :dynamic-offset (* slot-align i))
                  [1 0] (read-ref generations [:u6/texture :sprite])
                  [1 1] {:sampler {:min :linear :mag :linear :address :clamp-to-edge}}}
           lights? (assoc [2 0] (read-ref generations [:u6/buffer :lights]
                                          :offset (word/from-number (* slot-align light-slot))
                                          :size (* light-bytes (inc lights)))))
   :vertices {0 (read-ref generations [:u6/buffer :vertices]
                          :offset (word/from-number (* packed-bytes first-vertex))
                          :size (* packed-bytes vertices))}
   :dao.nao.wgpu/stencil-reference 0
   :viewport (viewports (mod i (count viewports)))
   :scissor (if (even? i) [0 0 extent extent] [0 0 (quot extent 2) extent])
   :draw {:count vertices :first first-vertex :instances 1}})


(defn- arenas
  "The byte size of each arena the workload at `n` draws reads."
  [n]
  (let [vertices (reduce + (map * (draw-counts n) (map :vertices categories)))]
    {:uniform-bytes (* slot-align n)
     :vertex-bytes (* packed-bytes vertices)
     :light-bytes (* slot-align (peek (draw-counts n)))}))


(defn- workload
  "The render ops of the W2 workload at `n` draws, in the order of the P2 W2
  plan: quads, then solid triangles, then lit triangles. Each draw reads its
  own uniform slot and vertex range; each lit draw reads its own light slot.
  `generations` maps each logical resource to its committed generation."
  [n generations]
  (loop [counts (draw-counts n), category 0, i 0, first-vertex 0, light-slot 0, ops []]
    (if (= category (count categories))
      ops
      (if (zero? (counts category))
        (recur counts (inc category) i first-vertex light-slot ops)
        (let [{:keys [vertices lights?] :as shape} (categories category)]
          (recur (update counts category dec) category (inc i) (+ first-vertex vertices)
                 (+ light-slot (if lights? 1 0))
                 (conj ops (draw i generations shape first-vertex light-slot))))))))


(def ^:private vertex-layout
  [{:stride packed-bytes :step :vertex
    :attrs [[0 0 :float32x4] [1 16 :float32x4] [2 32 :float32x4]]}])


(def ^:private sprite-declarations
  [[[0 0] :uniform #{:vertex :fragment} {:dynamic? true :min-size uniform-bytes}]
   [[1 0] :texture #{:fragment} {:sample :float :dim :2d}]
   [[1 1] :sampler #{:fragment} {:kind :filtering}]])


(def ^:private sources
  {:textured (str "@group(0) @binding(0) var<uniform> frame: Frame;\n"
                  "@group(0) @binding(1) var sprite: texture_2d<f32>;\n"
                  "@group(0) @binding(2) var sprite_sampler: sampler;\n"
                  "@vertex\n"
                  "fn vs_main(@location(0) position: vec4f, @location(1) uv: vec2f)"
                  " -> @builtin(position) vec4f {\n"
                  "  return frame.view_projection * position;\n"
                  "}\n"
                  "@fragment\n"
                  "fn fs_main(@location(1) uv: vec2f) -> @location(0) vec4f {\n"
                  "  return textureSample(sprite, sprite_sampler, uv);\n"
                  "}\n")
   :solid (str "@group(0) @binding(0) var<uniform> frame: Frame;\n"
               "@vertex\n"
               "fn vs_main(@location(0) position: vec4f) -> @builtin(position) vec4f {\n"
               "  return frame.view_projection * position;\n"
               "}\n"
               "@fragment\n"
               "fn fs_main() -> @location(0) vec4f {\n"
               "  return vec4f(1.0, 0.0, 0.0, 1.0);\n"
               "}\n")
   :lit (str "struct Light { view_position: vec4f, attributes: vec4f };\n"
             "@group(0) @binding(0) var<uniform> frame: Frame;\n"
             "@group(0) @binding(2) var<uniform> lights: array<Light>;\n"
             "@vertex\n"
             "fn vs_main(@location(0) position: vec4f, @location(1) normal: vec3f)"
             " -> @builtin(position) vec4f {\n"
             "  return frame.view_projection * position;\n"
             "}\n"
             "@fragment\n"
             "fn fs_main(@location(1) normal: vec3f) -> @location(0) vec4f {\n"
             "  return vec4f(normal, 1.0);\n"
             "}\n")})


(defn- envelope
  "A command with its ingress identity."
  [request c]
  (assoc c :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request (word/from-number request)))


(defn- buffer
  [id size usage]
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/id id :dao.nao.wgpu/action :put
   :dao.nao.wgpu/kind :buffer :dao.nao.wgpu/size size :dao.nao.wgpu/usage usage
   :dao.nao.wgpu/next-revision word/one})


(defn- texture
  [id format extent3 usage]
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/id id :dao.nao.wgpu/action :put
   :dao.nao.wgpu/kind :texture :dao.nao.wgpu/format format :dao.nao.wgpu/extent extent3
   :dao.nao.wgpu/usage usage :dao.nao.wgpu/next-revision word/one})


(defn- program
  [{:keys [lights?]} id source]
  {:dao.nao.wgpu/op :dao.nao.wgpu/program :dao.nao.wgpu/id id
   :dao.nao.wgpu/wgsl source
   :dao.nao.wgpu/digest (jing/blake3-bytes (text/utf8-encode source))
   :dao.nao.wgpu/bindings (cond-> sprite-declarations
                            lights? (conj [[2 0] :uniform #{:vertex :fragment}
                                           {:min-size (* light-bytes (inc lights))}]))
   :dao.nao.wgpu/vertex vertex-layout})


(defn- setup-commands
  "The commands that make the workload's references admissible, in order: the
  surface, the three arenas, the sprite, the depth target and one program per
  category. Each is paired with a label for diagnostics."
  [{:keys [uniform-bytes vertex-bytes light-bytes]}]
  [[:surface {:dao.nao.wgpu/op :dao.nao.wgpu/surface :dao.nao.wgpu/slot surface
              :dao.nao.wgpu/action :configure :dao.nao.wgpu/generation 1
              :dao.nao.wgpu/extent [extent extent] :dao.nao.wgpu/alpha :opaque
              :dao.nao.wgpu/transfer :srgb :dao.nao.wgpu/format :bgra8unorm}]
   [:uniforms (buffer [:u6/buffer :uniforms] uniform-bytes #{:uniform})]
   [:vertices (buffer [:u6/buffer :vertices] vertex-bytes #{:vertex})]
   [:lights (buffer [:u6/buffer :lights] light-bytes #{:uniform})]
   [:sprite (texture [:u6/texture :sprite] :rgba8unorm [1 1 1] #{:sampled})]
   [:depth (texture [:u6/texture :depth] :depth32float [extent extent 1] #{:render-attachment})]
   [:textured (program (categories 0) [:u6/program :textured] (:textured sources))]
   [:solid (program (categories 1) [:u6/program :solid] (:solid sources))]
   [:lit (program (categories 2) [:u6/program :lit] (:lit sources))]])


(defn- pass
  "The presenting frame command for the workload's render ops."
  [request generations ops]
  (envelope request
            {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/attempt :u6/frame
             :dao.nao.wgpu/present? true
             :dao.nao.wgpu/surface {:slot surface :generation 1}
             :dao.nao.wgpu/steps [{:kind :render
                                   :colors [{:target :surface :load :clear :store :store
                                             :clear [0 0 0 1]}]
                                   :depth-stencil {:target {:resource [:u6/texture :depth]
                                                            :generation (generations [:u6/texture :depth])
                                                            :dao.nao.wgpu/expected-revision word/one
                                                            :dao.nao.wgpu/next-revision [2 0]}
                                                   :depth-load :clear :depth-store :store
                                                   :depth-clear 1}
                                   :ops ops}]}))


;; ----------------------------------------------------------------- admission


(defn- generations
  "The committed generation of each logical resource on an admitted device."
  [state]
  (into {} (map (fn [resource]
                  [resource (get-in state [:backings (get-in state [:resources resource])
                                           :generation])]))
        resources))


(defn- refused?
  "Whether an opening failed or refused its command: a stream outcome other
  than ok, or a refusal fact."
  [opening]
  (or (not= :dao.stream/ok (:dao.stream/outcome opening))
      (some #(= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %)) (:facts opening))))


(defn- admitted-frame?
  "Whether an opening admitted a frame command: nothing was refused and
  exactly one dispatch effect was emitted for it."
  [opening]
  (and (not (refused? opening))
       (= [:dispatch] (mapv :effect (:effects opening)))))


(defn- execute-all!
  "Execute setup commands to completion on a fresh mock device, one at a time
  and in order. A setup command may act without a dispatch effect."
  [commands]
  (reduce (fn [m [i [label c]]]
            (let [[m trace] (mock/execute m (envelope (inc i) c))]
              (when (refused? (first trace))
                (throw (ex-info "U6 setup command was not admitted"
                                {:setup label :opening (first trace)})))
              m))
          (mock/open 1 {:surfaces {surface {:backings 2 :milestone :browser-handoff}}})
          (map-indexed vector commands)))


(defn- lowered-batch
  "The batch the native seam hands the encoder for one admitted command:
  `dispatch-bytes` lowers the admitted plan's command to physical backings
  and the native slot name, and its call of the encoder is captured. Encoding
  the captured batch must reproduce the seam's own frame."
  [state plan]
  (let [capture (atom nil)
        encode flat/encode
        result (with-redefs [flat/encode (fn [commands]
                                           (reset! capture commands)
                                           (encode commands))]
                 (abi/dispatch-bytes state {surface 1} plan))]
    (when (or (:refusal result) (nil? (:bytes result)))
      (throw (ex-info "U6 seam refused an admitted command" {:result result})))
    (when-not (and (= 1 (count @capture))
                   (bytes/equal? (:bytes result) (:bytes (flat/encode @capture))))
      (throw (ex-info "U6 seam batch does not encode to the seam's frame" {})))
    @capture))


(defn- prepare-w2
  "Admit the W2 workload at `n` draws: open a mock device, execute the setup,
  then admit the frame with references to the committed generations. Returns
  the batch the seam hands the encoder for the admitted frame."
  [n]
  (let [setup (setup-commands (arenas n))
        mock (execute-all! setup)
        generations (generations (:boundary mock))
        frame (pass (inc (count setup)) generations (workload n generations))
        [state opening] (boundary/append! (:boundary mock) frame)]
    (when-not (admitted-frame? opening)
      (throw (ex-info "U6 frame command was not admitted" {:draws n :opening opening})))
    (lowered-batch state (:plan (first (:effects opening))))))


(defn- prepared
  "One prepared workload: the batch, the reference frame and the portable
  decoder's agreement with that frame. Decoding the frame and encoding the
  result must reproduce the frame, and the decoded commands must be the
  defaulted batch."
  [name n batch]
  (let [out (flat/encode batch)]
    (when (:refusal out)
      (throw (ex-info "U6 encoder refused a prepared batch"
                      {:workload name :refusal (:refusal out)})))
    (let [frame (:bytes out)
          back (flat/decode frame)]
      (when-not (and (= (mapv command/defaults batch) (:commands back))
                     (bytes/equal? frame (:bytes (flat/encode (:commands back)))))
        (throw (ex-info "U6 portable decoder disagrees with the encoder"
                        {:workload name :refusal (:refusal back)})))
      {:name name :gated? (= gated name) :draws n :commands (count batch)
       :batch batch :bytes frame :bytes-length (bytes/length frame)})))


(defn prepare!
  "Prepare every workload in `order`, keyed by name."
  []
  (merge (into {} (map (fn [n]
                         (let [name (keyword (str "w2-" n))]
                           [name (prepared name n (prepare-w2 n))])))
               (cons draws scaling))
         (into {} (map (fn [[name commands]]
                         [name (prepared name 0 commands)])
                       [[:u1-mixed goldens/golden]
                        [:u1-blob [goldens/blob-command]]
                        [:u1-empty []]]))))


;; ---------------------------------------------------------------- transcript


(def ^:private hex "0123456789abcdef")


(def ^:private octet
  (mapv (fn [b]
          (let [hi (quot b 16) lo (mod b 16)]
            (str (subs hex hi (inc hi)) (subs hex lo (inc lo)))))
        (range 256)))


(defn- escape
  "Transcript text escaping: quotes, backslashes, line breaks, tabs and the
  remaining control code units."
  [s]
  (apply str (map (fn [i]
                    (let [u (text/code-unit s i)]
                      (cond
                        (= u 34) "\\\"" (= u 92) "\\\\" (= u 10) "\\n"
                        (= u 13) "\\r" (= u 9) "\\t" (< u 32) (str "\\u00" (octet u))
                        :else (subs s i (inc i)))))
                  (range (text/unit-count s)))))


(defn- utf8-order
  "The byte-wise order of the UTF-8 encodings of two strings, the order the
  Rust reader sorts text in."
  [a b]
  (let [x (text/utf8-encode a) y (text/utf8-encode b)
        n (min (bytes/length x) (bytes/length y))]
    (loop [i 0]
      (if (= i n)
        (compare (bytes/length x) (bytes/length y))
        (let [d (- (bytes/get x i) (bytes/get y i))]
          (if (zero? d) (recur (inc i)) d))))))


(declare block)


(defn- item
  "The `item` block of one sequence or set member."
  [v]
  (str "item " (block v)))


(defn- keyword-name
  "[<ns>/]<name>, the Rust reader's spelling of a keyword."
  [k]
  (str (some-> (namespace k) (str "/")) (name k)))


(defn- block
  "The transcript v1 lines of one decoded value: text ending in a newline."
  [v]
  (cond
    (nil? v) "nil\n"
    (boolean? v) (str "bool " (if v 1 0) "\n")
    (integer? v) (str "num " v "\n")
    (number? v) (if (and (<= -9007199254740991 v 9007199254740991) (float/integral? v))
                  (str "num " (long v) "\n")
                  (str "float " (float/float64->bits (double v)) "\n"))
    (string? v) (str "str " (escape v) "\n")
    (keyword? v) (str "kw " (escape (keyword-name v)) "\n")
    (map? v) (let [entries (sort (fn [[a] [b]] (utf8-order a b))
                                 (map (fn [[k value]]
                                        (let [key (if (keyword? k)
                                                    (str "str " (escape (keyword-name k)) "\n")
                                                    (block k))]
                                          [key (str key (block value))]))
                                      v))]
               (str "map " (count v) "\n" (apply str (map second entries))))
    (set? v) (str "set " (count v) "\n" (apply str (sort utf8-order (map item v))))
    (vector? v) (str "seq " (count v) "\n" (apply str (map item v)))
    :else (throw (ex-info "U6 transcript met an unknown value" {:value v}))))


(defn transcript
  "Transcript v1 of a wire batch, from the portable decoder."
  [payload]
  (let [{:keys [commands refusal]} (flat/decode payload)]
    (if commands
      (str "dwgb-transcript 1\ncommands " (count commands) "\n" (apply str (map block commands)))
      (str "refusal " (name refusal) "\n"))))


;; -------------------------------------------------------------------- timing


(defn- allocation
  "Managed-heap counters of the current thread: bytes it allocated, the
  number of garbage collections and their time in milliseconds."
  []
  #?(:jolt {:allocated-bytes (common/allocated)
            :collections (common/collections)
            :gc-ms (common/pauses)}
     :clj (let [beans (java.lang.management.ManagementFactory/getGarbageCollectorMXBeans)
                thread (java.lang.management.ManagementFactory/getThreadMXBean)]
            {:allocated-bytes (.getThreadAllocatedBytes thread (.getId (Thread/currentThread)))
             :collections (reduce + (map #(.getCollectionCount ^java.lang.management.GarbageCollectorMXBean %) beans))
             :gc-ms (reduce + (map #(.getCollectionTime ^java.lang.management.GarbageCollectorMXBean %) beans))})))


(defn- delta
  "The allocation between two `allocation` readings, per timed frame."
  [before after frames]
  (let [bytes' (- (:allocated-bytes after) (:allocated-bytes before))]
    {:allocated-bytes bytes'
     :allocated-bytes-per-frame (quot bytes' frames)
     :collections (- (:collections after) (:collections before))
     :gc-ms (- (:gc-ms after) (:gc-ms before))}))


(defn- level
  "The nearest-rank median of a sample sequence."
  [samples]
  (:p50 (common/stats samples)))


(defn- measure
  "Warm with `warm` untimed encodes, then time `frames` back-to-back encodes
  with the monotonic clock. Every frame, warm or timed, must equal
  `reference` byte for byte; that check is outside the timer."
  [batch reference warm frames]
  (let [checked! (fn [out]
                   (when-not (and (:bytes out) (bytes/equal? reference (:bytes out)))
                     (throw (ex-info "U6 frame differs from the reference frame"
                                     {:refusal (:refusal out)})))
                   out)]
    (dotimes [_ warm] (checked! (flat/encode batch)))
    (let [before (allocation)
          samples (loop [i 0, acc (transient [])]
                    (if (= i frames)
                      (persistent! acc)
                      (let [start (common/now)
                            frame (flat/encode batch)
                            ms (- (common/now) start)]
                        (checked! frame)
                        (recur (inc i) (conj! acc (double ms))))))
          after (allocation)
          quarter (max 1 (quot frames 4))]
      {:stats (common/stats samples)
       :samples samples
       :steady {:head-p50-ms (level (take quarter samples))
                :tail-p50-ms (level (drop (- frames quarter) samples))}
       :parity {:frames (+ warm frames) :identical (+ warm frames)}
       :allocation (delta before after frames)})))


(defn- host
  "Runtime facts that qualify a capture."
  []
  #?(:jolt {:jolt-target "chez"}
     :clj {:java (System/getProperty "java.version")
           :vm (System/getProperty "java.vm.name")
           :os (str (System/getProperty "os.name") " " (System/getProperty "os.version") " "
                    (System/getProperty "os.arch"))
           :processors (.availableProcessors (Runtime/getRuntime))
           :max-heap-bytes (.maxMemory (Runtime/getRuntime))}))


(defn- write-text!
  "Write `value` to the file at `path`."
  [path value]
  #?(:jolt (spit path value)
     :clj (spit path value)
     :default (throw (ex-info "U6 does not run on this platform"
                              {:path path :written (count value)}))))


(defn- discipline
  "Warm and timed frames of one workload. The gated workload takes the W2
  discipline, 200 warm and 2,000 timed frames. An informational workload
  takes 20 warm and 100 timed frames. A pilot capture is a smoke check."
  [pilot? gated?]
  (if pilot?
    [2 5]
    (if gated?
      [200 2000]
      [20 100])))


(defn bench!
  "One capture: prepare every workload, then warm and time each in `order`.
  Writes the run record to `U6_OUT/run-U6_RUN.edn` and each reference frame,
  as Base64 text, to `U6_OUT/frames/NAME.b64`. `U6_PILOT=1` is a smoke
  capture of two warm and five timed frames."
  []
  (let [pilot? (= "1" (common/env "U6_PILOT"))
        run (or (common/env "U6_RUN") "1")
        out (or (common/env "U6_OUT") (str "build/p3-u6/" (name common/runtime)))
        started (common/measured-at)
        prepared (prepare!)
        rows (mapv (fn [workload]
                     (let [w (prepared workload)
                           [warm frames] (discipline pilot? (:gated? w))
                           m (measure (:batch w) (:bytes w) warm frames)]
                       (println (name workload) (str (:draws w) " draws")
                                (str (:bytes-length w) " bytes") (:stats m))
                       (-> (dissoc w :batch :bytes)
                           (assoc :warm warm :frames frames)
                           (merge m))))
                   order)]
    (doseq [workload order]
      (write-text! (str out "/frames/" (name workload) ".b64")
                   (base64/encode (:bytes (prepared workload)))))
    (let [record {:runtime common/runtime :run run :pilot? pilot? :measured-at started
                  :limit-ms limit-ms :anchor-ms anchor-ms :anchor-ratio anchor-ratio
                  :anchor-provenance anchor-provenance :tracked-goal-ms tracked-goal-ms
                  :draws draws
                  :mix (draw-counts draws) :order order :host (host)
                  :workloads (into {} (map (fn [row] [(:name row) row]) rows))}]
      (write-text! (str out "/run-" run ".edn") (pr-str record))
      record)))


;; -------------------------------------------------------------------- parity


#?(:jolt nil :clj
   (defn- entries
     "The names of the entries directly inside `dir` of one kind,
     `:file` or `:directory`, in name order."
     [dir kind]
     (->> (.listFiles (io/file dir))
          (filter #(if (= :file kind) (.isFile ^java.io.File %) (.isDirectory ^java.io.File %)))
          (map #(.getName ^java.io.File %))
          (sort))))


#?(:jolt nil :clj
   (defn- read-batch
     "The bytes of a wire batch file."
     [path]
     (java.nio.file.Files/readAllBytes (.toPath (io/file path)))))


#?(:jolt nil :clj
   (defn- read-text!
     "The text of the file at `path`."
     [path]
     (slurp path)))


#?(:jolt nil :clj
   (defn- text-lines
     "The number of lines of a text."
     [value]
     (count (str/split-lines value))))


#?(:jolt nil :clj
   (defn parity!
     "Write the portable decoder's transcript v1 beside every `.bin` batch in
     each directory."
     [& dirs]
     (doseq [dir dirs, file (entries dir :file)
             :when (str/ends-with? file ".bin")
             :let [base (str dir "/" (subs file 0 (- (count file) 4)))
                   value (transcript (read-batch (str base ".bin")))]]
       (spit (str base ".portable.txt") value)
       (println :parity file (text-lines value)))
     nil))


;; -------------------------------------------------------------------- summary


#?(:jolt nil :clj
   (defn- captures
     "The run records of one lane directory: the `run-N.edn` of each `run-N`
     directory, keyed by run number."
     [dir]
     (into {} (keep (fn [run]
                      (let [record (str dir "/" run "/" run ".edn")]
                        (when (.isFile (io/file record))
                          [(edn/read-string (subs run 4)) (edn/read-string (read-text! record))])))
                    (entries dir :directory)))))


#?(:jolt nil :clj
   (defn- frame-agreement
     "How many captures of workload `name` hold a frame, and how many of them
     hold the same frame."
     [out runtimes all name]
     (let [frames (for [r runtimes, run (sort (keys (all r)))
                        :let [path (str out "/" r "/run-" run "/frames/" name ".bin")]
                        :when (.isFile (io/file path))]
                    (read-batch path))]
       (if (seq frames)
         {:captures (count frames)
          :identical (count (filter #(bytes/equal? (first frames) %) frames))
          :bytes-length (bytes/length (first frames))}
         {:captures 0 :identical 0}))))


#?(:jolt nil :clj
   (defn gate
     "Apply the quiet-host capture rule and the re-scoped bound (median p95
     ≤ 1.10 × the frozen quiet-host U6 anchor) to the per-run p95 of the
     gated workload on one runtime. The capture's reference is its median
     p95; it is admissible as a regression baseline only when max/min is
     within 5%; a wider spread never establishes MET."
     [p95s]
     (if (not= runs (count p95s))
       {:p95s p95s :verdict :incomplete}
       (let [[low median high] (sort p95s)
             spread (/ high low)
             admissible? (<= spread 1.05)]
         {:p95s p95s
          :median-p95 median
          :spread spread
          :admissible? admissible?
          :runs-within-limit (count (filter #(<= % limit-ms) p95s))
          :verdict (cond
                     (and admissible? (<= median limit-ms)) :met
                     (<= median limit-ms) :inconclusive
                     :else :not-met)}))))


#?(:jolt nil :clj
   (defn- without-samples
     [workloads]
     (into {} (map (fn [[name row]] [name (dissoc row :samples)])) workloads)))


#?(:jolt nil :clj
   (defn- parity-agreement
     "For each portable transcript under `dir`, whether the Rust reader's
     transcript of the same batch is identical text."
     [dir]
     (into {} (map (fn [file]
                     (let [batch (subs file 0 (- (count file) (count ".portable.txt")))
                           ours (read-text! (str dir "/" file))
                           path (str dir "/" batch ".rust.txt")
                           theirs (when (.isFile (io/file path)) (read-text! path))]
                       [batch {:lines (text-lines ours)
                               :identical (some-> theirs (= ours))
                               :rust (if theirs :present :missing)
                               :refusal (when (str/starts-with? ours "refusal ")
                                          (str/trim (subs ours (count "refusal "))))}]))
                   (filter #(str/ends-with? % ".portable.txt") (entries dir :file))))))


#?(:jolt nil :clj
   (defn- integrity!
     "Fail unless every capture of each workload holds one frame and the two
     decoders agree on every transcript."
     [frames parity]
     (let [frame-failures (into {} (remove (fn [[_ {:keys [captures identical]}]]
                                             (and (pos? captures) (= captures identical)))
                                           frames))
           parity-failures (into {} (remove (comp :identical val)) parity)]
       (when (or (seq frame-failures) (seq parity-failures) (empty? parity))
         (throw (ex-info "U6 integrity check failed"
                         {:frames frame-failures
                          :parity parity-failures
                          :transcripts (count parity)})))
       true)))


#?(:jolt nil :clj
   (defn- median-p95s
     "Per workload, the median p95 over the captures of one lane."
     [records]
     (into {} (map (fn [workload]
                     (let [p95s (sort (keep #(get-in % [:workloads workload :stats :p95]) records))]
                       [workload (nth p95s (quot (count p95s) 2))]))
                   order))))


#?(:jolt nil :clj
   (defn- print-report
     [report]
     (println (str "U6 native codec qualification, lead lane " (name (:lane report)) ": "
                   (name (:verdict report))))
     (println (format "  bound ≤ %.2f ms (%.2f × frozen anchor %.2f ms); tracked goal %.1f ms, non-gated"
                      limit-ms anchor-ratio anchor-ms tracked-goal-ms))
     (doseq [[runtime {:keys [gate]}] (:runtimes report)]
       (let [{:keys [verdict median-p95 spread admissible?]} gate]
         (if (= :incomplete verdict)
           (println (format "  %-5s incomplete: %d capture(s)" runtime (count (:p95s gate))))
           (println (format "  %-5s p95 %s  median %.4f ms  spread %.4f  %s%s"
                            runtime (pr-str (:p95s gate)) median-p95 spread (name verdict)
                            (if admissible? "" " (falsification only)"))))))
     (doseq [[workload row] (:frames report)]
       (println (format "  frame %-9s %d bytes, %d/%d captures identical"
                        workload (or (:bytes-length row) 0) (:identical row) (:captures row))))
     (doseq [[batch row] (:parity report)]
       (println (format "  parity %-16s %s%s"
                        batch (if (:identical row) "identical" "DIFFERS")
                        (if (:refusal row) (str " (refusal " (:refusal row) ")") ""))))))


#?(:jolt nil :clj
   (defn summary!
     "Read every capture under `out`: one directory per lane, one `run-N`
     directory per capture. For each lane apply the gate to the gated
     workload, check that every capture of a workload holds one frame and
     that the two decoders agree on every transcript under `out/parity`, then
     write `out/summary.edn` and return it. `U6_LANE` names the lane whose
     verdict leads the report; it defaults to `jolt`, the lane of the U6 row."
     [out]
     (let [lane (or (common/env "U6_LANE") "jolt")
           all (into {} (keep (fn [r]
                                (let [found (captures (str out "/" r))]
                                  (when (seq found) [r found])))
                              (entries out :directory)))
           runtimes (keys all)
           per-run (fn [r k] (map #(get-in % [:workloads gated :stats k]) (vals (all r))))
           gates (into {} (map (fn [r]
                                 [r {:gate (gate (per-run r :p95))
                                     :p50s (per-run r :p50)
                                     :p99s (per-run r :p99)
                                     :median-p95-by-workload (median-p95s (vals (all r)))}])
                               runtimes))
           frames (into {} (map (fn [workload]
                                  [workload (frame-agreement out runtimes all (name workload))]))
                        order)
           parity (parity-agreement (str out "/parity"))
           report {:lane lane
                   :verdict (get-in gates [lane :gate :verdict] :not-measured)
                   :limit-ms limit-ms :anchor-ms anchor-ms :anchor-ratio anchor-ratio
                   :anchor-provenance anchor-provenance :tracked-goal-ms tracked-goal-ms
                   :runs runs :gated gated :draws draws
                   :mix (draw-counts draws) :order order
                   :frames frames
                   :runtimes gates
                   :parity parity
                   :workloads (into {} (map (fn [[r records]]
                                              [r (into {} (map (fn [[n record]]
                                                                 [n (without-samples (:workloads record))])
                                                               records))]))
                                    all)}]
       (integrity! frames parity)
       (write-text! (str out "/summary.edn") (pr-str report))
       (print-report report)
       report)))


(defn -main
  "Entry of `clojure -M -m bench.postgraphics.p3-u6`: `bench` (the default),
  `parity DIR...` or `summary`, both JVM only."
  [& args]
  (case (first args)
    nil (bench!)
    "bench" (bench!)
    "parity" #?(:jolt (throw (ex-info "U6 parity runs on the JVM" {}))
                :clj (apply parity! (rest args))
                :default (throw (ex-info "U6 parity runs on the JVM" {})))
    "summary" #?(:jolt (throw (ex-info "U6 summary runs on the JVM" {}))
                 :clj (let [report (summary! (or (common/env "U6_OUT") "build/p3-u6"))]
                        (flush)
                        (System/exit ({:met 0} (:verdict report) 2)))
                 :default (throw (ex-info "U6 summary runs on the JVM" {})))
    (throw (ex-info "Unknown U6 mode" {:mode (first args)}))))
