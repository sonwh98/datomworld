(ns dao.postgraphics.p3-replay
  "P3 U5: emit each workload's program once, as the bytes every host replays.

  One portable program text per workload is serialized by the U1 codec before
  any GPU handler opens. The native batch ABI submits those bytes to its
  independent Rust decoder and executor; the browser decodes the same bytes
  with the portable decoder and dispatches the same commands through the
  portable terminal to the web handler. No host is given a workload of its
  own: a host differs only in the handler that interprets the stream.

  The manifest carries each workload's CPU reference and the class its
  comparisons are judged under. tools/p3-replay.py submits, captures and
  judges from this directory alone. Run from the repository root:

    clojure -Sdeps '{:aliases {:p2 {:extra-paths [\"src/dev\"]}}}' -M:p2 -m dao.postgraphics.p3-replay [output]"
  (:require [clojure.data.json :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [dao.host.bytes :as bytes]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.flat-codec :as flat]
            [dao.postgraphics.p2-fox :as fox]
            [dao.postgraphics.p2-media :as media]
            [dao.postgraphics.p2-stencil :as stencil]
            [dao.postgraphics.p2-trace :as trace]
            [dao.stream.base64 :as base64]
            [yang.postgraphics.wgpu.shaders.media :as yang])
  (:import [java.nio.file Files]
           [java.security MessageDigest]
           [java.util Arrays]))


(def tiers
  "Full-frame SDR tiers of the amended §9 (architect ruling 1797705172000),
   in 1/255 units: [mean p95 p99 outlier-percent tile-mean]. A comparison
   under a tier keeps its mean and percentiles inside the first three bounds,
   the fraction of pixels above 2/255 inside the fourth and the mean of every
   32×32 tile inside the last; one tile may hold at most four times the
   frame's outlier fraction. The strict class keeps the zero-outlier bound."
  {:tight [1 2 2 0.5 4]
   :loose [2 4 8 2 8]})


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


(defn- nv12
  "Workload C: one NV12 BT.709 limited-range frame uploaded as R8 and RG8
   planes and converted by the shared Yang shader. The reference is the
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


(def ^:private workloads
  "The unit's programs in replay order. Each names the depth attachments its
   pass must render against and the class of its cross-hardware full-frame
   comparisons: :strict keeps the zero-outlier bound, a tier is judged by its
   distribution."
  [{:id "a"
    :title "Skinned glTF fox at walk tick 7: metallic-roughness PBR, depth-tested"
    :depth #{:depth32float} :tier :tight
    :build #(fox/input :walk-tick-7)}
   {:id "b"
    :title "Nested stencil clips compositing outlined curved text"
    :depth #{:depth24plus-stencil8} :tier :loose
    :build stencil/input}
   {:id "c"
    :title "NV12 BT.709 limited-range frame 0 converted to RGB from R8 and RG8 planes"
    :depth #{} :tier :strict
    :build nv12}])


(defn- depth-attachments
  "The depth formats this program's pipelines render against."
  [commands]
  (into #{}
        (comp (filter #(= :dao.nao.wgpu/pass (:dao.nao.wgpu/op %)))
              (mapcat :dao.nao.wgpu/steps)
              (mapcat :ops)
              (keep #(get-in % [:state :depth-stencil :format])))
        commands))


(defn- sha-256
  [^bytes data]
  (let [digest (.digest (MessageDigest/getInstance "SHA-256") data)]
    (apply str (map #(format "%02x" (bit-and 255 %)) digest))))


(defn- emit!
  "Serialize one program, write it, then prove the file is the program: the
   portable decoder must read the bytes back and re-encode them unchanged."
  [dir {:keys [id title depth tier]} input]
  (let [{:keys [fixture commands]} input
        {:keys [bytes refusal]} (flat/encode commands)
        _ (when refusal
            (throw (ex-info "U1 codec refused a replay workload" {:id id :refusal refusal})))
        attachments (depth-attachments commands)
        _ (when-not (= depth attachments)
            (throw (ex-info "Workload depth attachments differ from the pinned formats"
                            {:id id :pinned depth :rendered attachments})))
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
    {:id id :title title :extent [w h] :commands (count commands)
     :bytes (alength ^bytes bytes) :sha256 (sha-256 bytes)
     :readback-request (first (:dao.nao.wgpu/request readback))
     :depth (vec depth) :tier (name tier)
     :oracle (:golden fixture)
     :oracle-mask (:sample-mask fixture)
     :reference-delta (:plane-reference-delta fixture)}))


(defn -main
  "Write a.dwgb, b.dwgb, c.dwgb and manifest.json into the output directory."
  [& [output]]
  (let [dir (io/file (or output "build/p3-replay"))]
    (.mkdirs dir)
    (let [rows (mapv (fn [workload]
                       (let [row (emit! dir workload ((:build workload)))]
                         (println (:id row) (:bytes row) "bytes" (:sha256 row)
                                  (:extent row) (vec (:depth row)) (:tier row))
                         row))
                     workloads)
          manifest {:format 1 :outlier-delta 2 :tile 32 :tiers tiers
                    :workloads rows}]
      (spit (io/file dir "manifest.json") (json/write-str manifest))
      (println (.getPath (io/file dir "manifest.json"))))))
