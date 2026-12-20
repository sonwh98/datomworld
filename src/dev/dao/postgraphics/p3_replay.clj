(ns dao.postgraphics.p3-replay
  "P3 U5: emit each workload's program once, as the bytes every host replays.

  One portable program text per workload is serialized by the U1 codec before
  any GPU handler opens. The native batch ABI submits those bytes to its
  independent Rust decoder and executor; the browser decodes the same bytes
  with the portable decoder and dispatches the same commands through the
  portable terminal to the web handler. No host is given a workload of its
  own: a host differs only in the handler that interprets the stream.

  Each workload carries the letter dao.postgraphics.v11.md §9 gives it and is
  judged under that letter's SDR parity tier: A nested stencil UI under the
  tight tier, B skinned glTF PBR and C YUV planes with 3D and overlapping UI
  under the loose tier (architect rulings 1797705172000 and 1797718900000).
  C is the composition P2 closed in Chrome, built by the same two inputs.
  The affine NV12 conversion and the depth probes §9 asks of the workloads
  stay beside them as strict probes; neither is one of the three workloads.

  The manifest carries each workload's CPU reference and the class its
  comparisons are judged under. Every program is checked before it is
  written: its sRGB transfer, if any, is the shared piecewise function and
  never a power, as the amended §9 asks. tools/p3-replay.py submits, captures
  and judges from this directory alone. Run from the repository root:

    clojure -Sdeps '{:aliases {:p2 {:extra-paths [\"src/dev\"]}}}' -M:p2 -m dao.postgraphics.p3-replay [output]"
  (:require [clojure.data.json :as json]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.java.io :as io]
            [dao.host.bytes :as bytes]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.flat-codec :as flat]
            [dao.postgraphics.p2-fox :as fox]
            [dao.postgraphics.p2-headless :as headless]
            [dao.postgraphics.p2-media :as media]
            [dao.postgraphics.p2-stage :as stage]
            [dao.postgraphics.p2-stencil :as stencil]
            [dao.postgraphics.p2-trace :as trace]
            [dao.postgraphics.p3-depth-probes :as probes]
            [dao.stream.base64 :as base64]
            [yang.postgraphics.wgpu.shaders.media :as yang]
            [yang.postgraphics.wgpu.shaders.source :as transfer])
  (:import [java.nio.file Files]
           [java.security MessageDigest]
           [java.util Arrays]))


(def ^:private video-root "test/fixtures/postgraphics/v11/p3/video")


(defn- file-bytes
  [root rel]
  (Files/readAllBytes (.toPath (io/file root rel))))


(defn- read-edn
  [root rel]
  (edn/read-string (slurp (io/file root rel))))


(defn- slice
  "The bytes of one buffer view inside its fixture file."
  [root {:keys [file byte-offset byte-length]}]
  (Arrays/copyOfRange ^bytes (file-bytes root file) (int byte-offset)
                      (int (+ byte-offset byte-length))))


(defn- ratified-tiers
  "The SDR parity tiers of the amended §9 as the Architect ratified them in
  the fixture schema, the one table of them: a comparison under a tier keeps
  the mean and every percentile the tier names, the percentage of pixels
  above :outlier-delta inside :outlier-percent and the mean of every
  non-overlapping tile inside :tile-mean, a tile at most four times that
  share. The strict class, the zero-outlier bound, is not a tier. The
  manifest carries a copy keyed to the workload letters, and the comparator
  reads nothing but the manifest."
  []
  (let [ratified (:sdr-parity-tiers (:tolerances (read-edn video-root "media/colour-facts.edn")))]
    (when-not (and (= 2 (:outlier-delta ratified)) (pos? (:tile ratified))
                   (seq (select-keys ratified [:tight :loose])))
      (throw (ex-info "The fixture schema ratifies no SDR parity tiers" {:ratified ratified})))
    {:outlier-delta (:outlier-delta ratified)
     :tile (:tile ratified)
     :tiers (select-keys ratified [:tight :loose])
     :workloads (into {}
                      (map (fn [[letter tier]] [(str/upper-case (name letter)) (name tier)]))
                      (:workloads ratified))}))


(defn- nv12
  "The affine plane probe: one NV12 BT.709 limited-range frame uploaded as R8
   and RG8 planes and converted by the shared Yang shader. The reference is the
   fixture's binary64 golden; an independent binary64 reading of the uploaded
   codes must agree with it within one code, since the golden rounds half up
   and the fixture matrix is exact where the shader's constants are rounded."
  []
  (let [sample (read-edn video-root "sets/nv12-bt709-sdr/f0.sample.edn")
        schema (read-edn video-root "media/colour-facts.edn")
        {:keys [descriptor planes golden]} sample
        [w h] (:extent descriptor)
        eight-bit (get-in schema [:ranges (:range descriptor) 8])
        puts (mapv (fn [{:keys [role stride file]}]
                     (command/plane-resource
                       {:dao.nao.wgpu/id role :dao.nao.wgpu/next-revision [1 0]}
                       {:storage :nv12 :extent [w h] :role role :stride stride
                        :data (file-bytes video-root file)}))
                   planes)
        bind (into {} (map-indexed (fn [i put]
                                     [[0 i] {:resource (:dao.nao.wgpu/id put)
                                             :generation (inc i) :revision [1 0]}])
                                   puts))
        target {:resource :video/rgba :generation 3}
        oracle (slice video-root (:encoded golden))
        commands (trace/envelope
                   (into puts
                         [{:dao.nao.wgpu/op :dao.nao.wgpu/resource
                           :dao.nao.wgpu/action :put :dao.nao.wgpu/kind :texture
                           :dao.nao.wgpu/id :video/rgba :dao.nao.wgpu/extent [w h 1]
                           :dao.nao.wgpu/format :rgba8unorm
                           :dao.nao.wgpu/usage #{:render-attachment :copy-src}
                           :dao.nao.wgpu/next-revision [1 0]}
                          (trace/program :video/nv12 (yang/sdr-wgsl :nv12 descriptor)
                                         (yang/bindings :nv12 :fragment false) [])
                          {:dao.nao.wgpu/op :dao.nao.wgpu/pass
                           :dao.nao.wgpu/steps
                           [{:kind :render
                             :colors [{:target (assoc target :dao.nao.wgpu/expected-revision [1 0]
                                                      :dao.nao.wgpu/next-revision [2 0])
                                       :load :clear :store :store :clear [0 0 0 1]}]
                             :ops [{:program :video/nv12
                                    :entry {:vertex "fullscreen" :fragment "fragment_main"}
                                    :dao.nao.wgpu/stencil-reference 0 :draw {:count 3}
                                    :bind bind}]}]}
                          {:dao.nao.wgpu/op :dao.nao.wgpu/readback
                           :dao.nao.wgpu/format :rgba8unorm
                           :dao.nao.wgpu/source (assoc target :revision [2 0] :rect [0 0 w h])}]))
        reference (media/decode-planes
                    {:siting (get-in schema [:chroma-siting (:chroma-siting descriptor) :offset])
                     :levels ((juxt :y :c) eight-bit)
                     :matrix (get-in schema [:ycbcr (:matrix descriptor) :decode])}
                    commands)
        delta (reduce max 0 (map #(Math/abs (- %1 %2))
                                 (bytes/to-vector reference) (bytes/to-vector oracle)))]
    (when (> delta 1)
      (throw (ex-info "Plane codes do not decode to the fixture golden"
                      {:sample (:id sample) :max-delta delta})))
    {:fixture {:golden (base64/encode oracle) :plane-reference-delta delta}
     :commands commands}))


(defn- composed
  "Workload C as P2 built and closed it in Chrome: the same two plane inputs
   through the same composition, the CPU composite as its reference. Nothing
   is rebuilt for a host."
  []
  (stage/input
    [(headless/plane-input "sets/nv12-bt709-sdr-full/f0.sample.edn")
     (headless/plane-input "sets/p010-bt709-sdr-padded/f0.sample.edn")]))


(def ^:private workloads
  "The gate's programs in replay order, each under the letter §9 gives it and
   the tier that letter is judged under. Each names the depth attachments its
   pass must render against. The two probes carry no letter and keep the
   strict zero-outlier bound."
  [{:id "a" :v525 "A"
    :title "Nested stencil UI: outlined curved text clipped by nested stencil"
    :depth #{:depth24plus-stencil8} :tier :tight
    :build stencil/input}
   {:id "b" :v525 "B"
    :title "Animated skinned glTF PBR: fox at walk tick 7, depth-tested"
    :depth #{:depth32float} :tier :loose
    :build #(fox/input :walk-tick-7)}
   {:id "c" :v525 "C"
    :title (str "YUV planes plus 3D and overlapping UI: NV12 and P010 planes, "
                "intersecting depth-tested triangles, translucent HUD, sRGB encode")
    :depth #{:depth32float} :tier :loose
    :build composed}
   {:id "nv12-plane"
    :title "Affine NV12 BT.709 limited-range conversion from R8 and RG8 planes"
    :depth #{} :tier :strict
    :build nv12}
   {:id "depth-probes"
    :title (str "Depth probes: a triangle crossing the near plane, shapes under an "
                "off-centre frustum, a shadow map a receiver compares against")
    :depth #{:depth32float} :tier :strict
    :build probes/input}])


(defn- depth-attachments
  "The depth formats this program's pipelines render against."
  [commands]
  (into #{}
        (comp (filter #(= :dao.nao.wgpu/pass (:dao.nao.wgpu/op %)))
              (mapcat :dao.nao.wgpu/steps)
              (mapcat :ops)
              (keep #(get-in % [:state :depth-stencil :format])))
        commands))


(def ^:private transfer-power
  "A power with the sRGB exponent, wherever it appears: a transfer as pow."
  #"pow\([^;{}]*2\.4")


(def ^:private transfer-constants
  "The constants of the sRGB curve on their own: a branch written by hand."
  #"(?<![\d.])(?:12\.92|0\.04045|0\.0031308|1\.055)(?!\d)")


(defn- transfer-conforms?
  "Whether one program obeys the amended §9 for its sRGB transfer: no power
  with the sRGB exponent anywhere, the constants of the curve only inside the
  shared functions, and those functions carried at most once and, by a program
  that calls them, exactly once. A tripwire against a transfer written by
  hand, not a proof of the transfer: that is the bound test's to give."
  [wgsl]
  (let [calls? (boolean (re-find #"(?<!fn )srgb_(?:encode|decode)\(" wgsl))
        functions (count (re-seq (re-pattern (java.util.regex.Pattern/quote transfer/srgb-functions))
                                 wgsl))]
    (and (nil? (re-find transfer-power wgsl))
         (<= functions 1)
         (or (not calls?) (= 1 functions))
         (nil? (re-find transfer-constants (str/replace wgsl transfer/srgb-functions ""))))))


(defn- sha-256
  [^bytes data]
  (let [digest (.digest (MessageDigest/getInstance "SHA-256") data)]
    (apply str (map #(format "%02x" (bit-and 255 %)) digest))))


(defn- emit!
  "Serialize one program, write it, then prove the file is the program: the
   portable decoder must read the bytes back and re-encode them unchanged."
  [dir {:keys [id v525 title depth tier]} input]
  (let [{:keys [fixture commands]} input
        {:keys [bytes refusal]} (flat/encode commands)
        _ (when refusal
            (throw (ex-info "U1 codec refused a replay workload" {:id id :refusal refusal})))
        attachments (depth-attachments commands)
        _ (when-not (= depth attachments)
            (throw (ex-info "Workload depth attachments differ from the pinned formats"
                            {:id id :pinned depth :rendered attachments})))
        _ (doseq [{wgsl :dao.nao.wgpu/wgsl program :dao.nao.wgpu/id :as command} commands
                  :when (and (= :dao.nao.wgpu/program (:dao.nao.wgpu/op command))
                             (not (transfer-conforms? wgsl)))]
            (throw (ex-info "A program takes a power with the sRGB exponent, or transfers outside the shared functions"
                            {:id id :program program})))
        readback (peek commands)
        [_ _ w h] (get-in readback [:dao.nao.wgpu/source :rect])
        file (io/file dir (str id ".dwgb"))]
    (with-open [out (io/output-stream file)]
      (.write out ^bytes bytes))
    (let [disk ^bytes (Files/readAllBytes (.toPath file))
          {decoded :commands refusal :refusal} (flat/decode disk)]
      (when-not (and (nil? refusal)
                     (= (count commands) (count decoded))
                     (Arrays/equals disk ^bytes (:bytes (flat/encode decoded))))
        (throw (ex-info "Emitted batch does not survive the portable codec"
                        {:id id :refusal refusal}))))
    {:id id :v525 v525 :title title :extent [w h] :commands (count commands)
     :bytes (alength ^bytes bytes) :sha256 (sha-256 bytes)
     :history (trace/history-address commands)
     :readback-request (first (:dao.nao.wgpu/request readback))
     :depth (vec depth) :tier (name tier)
     :oracle (:golden fixture)
     :oracle-mask (:sample-mask fixture)
     :reference-delta (:plane-reference-delta fixture)}))


(defn -main
  "Write each workload's DWGB batch and manifest.json into the output directory."
  [& [output]]
  (let [dir (io/file (or output "build/p3-replay"))]
    (.mkdirs dir)
    (let [rows (mapv (fn [workload]
                       (let [row (emit! dir workload ((:build workload)))]
                         (println (or (:v525 row) (:id row)) (:id row) (:bytes row) "bytes"
                                  (:sha256 row) (:extent row) (vec (:depth row)) (:tier row))
                         row))
                     workloads)
          ratified (ratified-tiers)
          manifest (assoc {:format 2 :workloads rows}
                          :outlier-delta (:outlier-delta ratified)
                          :tile (:tile ratified)
                          :tiers (:tiers ratified)
                          :parity-tiers (:workloads ratified))]
      (spit (io/file dir "manifest.json") (json/write-str manifest))
      (println (.getPath (io/file dir "manifest.json"))))))
