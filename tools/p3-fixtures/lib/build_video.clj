(ns tools.p3-fixtures.build-video
  "Writes Workload C's fixture directory, the video planes, and answers
   its manifest value. Every sample set is one authored scene encoded
   once; the golden decode is computed from the quantized planes, and each
   modelled external import is stored with the match statistics of its
   remaining steps against that decode."
  (:require [clojure.string :as str]
            [tools.p3-fixtures.video :as video]
            [tools.p3-fixtures.build :as build]
            [tools.p3-fixtures.common :as common]))


(def ^:private f32s tools.p3-fixtures.binw/f32s)
(def ^:private concat-bytes tools.p3-fixtures.binw/concat-bytes)


(def ^:private pixels
  "Luma samples per frame."
  (* 64 36))


(def ^:private bytes-per-pixel
  {:rgba8unorm 4 :rgba16float 8})


;; ---------------------------------------------------------------------------
;; The authored scene, the stream and the SDR/HDR switch pairs
;; ---------------------------------------------------------------------------

(def stream
  "The media stream every sample belongs to."
  {:stream/id :stream/camera
   :kind :video
   :generation 9
   :timescale video/timescale
   :frame-duration video/frame-duration
   :clock :clock/media
   :schema :hash/media-schema})


(defn- media-clocks
  "The clocks of the stage at presentation tick pts, the media clock the
   master: an anchor in whole microseconds needs pts divisible by nine."
  [pts]
  {:master :clock/media
   :anchor-us (quot (* pts 1000000) video/timescale)
   :clock/media {:tick pts :hz video/timescale :rate [1 1] :generation 9}
   :clock/anim {:tick (quot pts video/frame-duration) :hz 16 :rate [1 1]}})


(defn stage
  "The one authored scene of Workload C at presentation tick pts: YUV
   planes as a live media picture, the fox hangar through a portal as the
   3D layer, and a HUD of shapes that overlaps the picture (v11 §9:536).
   A delivery's range, resolution or transfer never edits this World: only
   :pts, :frame and the clocks move with presentation time (§3.3:236)."
  [pts]
  {:dao.postgraphics/world :root/stage
   :frame (quot pts video/frame-duration)
   :dao.postgraphics/profile :profile/stage
   :clocks (media-clocks pts)
   :space {:id :space/main :units :dp :origin :top-left :extent [640 360]}
   :roots
   [{:id :stage
     :op/kind :ui/group
     :children
     [{:id :film
       :op/kind :media/picture
       :stream :stream/camera
       :generation 9
       :mode :live
       :pts pts
       :duration video/frame-duration
       :timescale video/timescale
       :clock :clock/media
       :crop [0 0 1 1]
       :destination [0 0 640 360]}
      {:id :fox-card
       :op/kind :view/portal
       :root :root/hangar
       :camera :lens
       :extent [240 160]
       :clip [:rect [0 0 240 160]]}
      {:id :hud
       :op/kind :ui/group
       :children
       [{:id :panel
         :op/kind :vector/shape
         :shape [:rounded-rect [16 272 300 72] 12]
         :fill [0 0 0 0.35]
         :shadow {:kind :drop :offset [0 4] :blur 12 :color [0 0 0 0.28]}}
        {:id :lamp
         :op/kind :vector/shape
         :shape [:circle [292 308] 20]
         :fill [1 0.6 0.1 1]}
        {:id :sliver
         :op/kind :vector/shape
         :shape [:rect [0 0 640 6]]
         :fill [1 1 1 0.5]}]}]}]
   :definitions [:root/hangar :stream/camera]
   :source :src/stage})


(def switch-frames
  "The SDR/HDR switch pairs. Each pair shows the same authored frame of
   the same scene as an SDR sample and as an HDR sample, under one World:
   the authored scene is shared and only the delivered sample differs."
  [{:id :switch/pair-0 :frame-index 0
    :sdr [:nv12-bt709-sdr 0] :hdr [:p010-bt2020-pq-a 0]}
   {:id :switch/pair-3 :frame-index 3
    :sdr [:nv12-bt709-sdr 3] :hdr [:p010-bt2020-hlg-a 3]}])


;; ---------------------------------------------------------------------------
;; Sample sets
;; ---------------------------------------------------------------------------

(defn- buffer-of
  [set-name suffix]
  (keyword "buffer" (str set-name "-" suffix)))


(defn- file-of
  [set-name suffix]
  (str "sets/" set-name "/" suffix))


(defn- frame-data
  "One frame of a set: its codes, planes, reference decode and imports."
  [config scene alpha? external index]
  (let [source (video/frame scene index alpha?)
        codes (video/encode config source)
        decoded (video/decode config codes)]
    {:index index
     :codes codes
     :planes (video/planes config codes)
     :decoded decoded
     :imports (into {}
                    (map (fn [name]
                           (let [made (video/external config name decoded)]
                             [name (assoc made
                                          :match (video/match config name (:result made) decoded))])))
                    external)}))


(defn- write-planes
  [sink set-name per-frame]
  (reduce (fn [sink {:keys [index planes]}]
            (reduce (fn [sink {:keys [role bytes]}]
                      (build/sink-binary! sink
                                          (file-of set-name (str "f" index "-" (name role) ".bin"))
                                          (str "Predecoded " (name role) " plane of frame " index
                                               " of sample set " set-name)
                                          ^bytes bytes
                                          (buffer-of set-name (str "f" index "-" (name role)))))
                    sink
                    planes))
          sink
          per-frame))


(defn- write-goldens
  [sink set-name sdr? external per-frame]
  (let [imports-of (fn [name] (mapv (fn [{:keys [imports]}] (get-in imports [name :bytes])) per-frame))
        size-of (fn [name] (* (bytes-per-pixel (:format (video/variants name))) pixels))
        files (cond-> [[(file-of set-name "linear.bin")
                        (str "CPU reference: every frame decoded from its planes to premultiplied "
                             "working-space linear RGBA, f32")
                        (f32s (mapcat identity (mapcat :decoded per-frame)))
                        (buffer-of set-name "linear")]]
                sdr? (conj [(file-of set-name "encoded.bin")
                            "CPU reference: every frame's linear decode as sRGB-encoded RGBA8, the visible pixels"
                            (video/encoded-bytes (mapv :decoded per-frame))
                            (buffer-of set-name "encoded")])
                true (into (map (fn [name]
                                  [(file-of set-name (str "external-" (name name) ".bin"))
                                   (str "Modelled external import " (name name)
                                        ": what a provider delivers in place of the planes, every frame")
                                   (concat-bytes (imports-of name))
                                   (buffer-of set-name (name name))
                                   (size-of name)])
                                external)))]
    [(reduce (fn [sink [rel purpose ^bytes bytes alias]]
               (build/sink-binary! sink rel purpose bytes alias))
             sink
             (filter #(nth % 3) files))
     (into {} (map (fn [[rel _ _ alias size]] [alias {:file rel :size size}]) files))]))


(defn- sample
  "One sample descriptor EDN value: the §3.3 descriptor, the plane files,
   the conversion steps, the golden buffers and the matched external imports."
  [config set-name alpha? sdr? buffers {:keys [index planes imports]}]
  (let [descriptor (video/descriptor config (if alpha? :straight :opaque))
        plane-steps (video/plane-steps config)
        [w h] video/extent
        golden-linear (get buffers (buffer-of set-name "linear"))
        golden-encoded (get buffers (buffer-of set-name "encoded"))]
    {:id (keyword set-name (str "f" index))
     :index index
     :pts (* index video/frame-duration)
     :duration video/frame-duration
     :timescale video/timescale
     :clock :clock/media
     :stream :stream/camera
     :generation 9
     :scene (:scene config)
     :chroma-bandwidth (nth (video/frame-classes (:scene config)) index)
     :planes (mapv (fn [{:keys [role format extent stride interleave]}]
                     (cond-> {:role role
                              :format format
                              :extent extent
                              :stride stride
                              :bytes-per-sample (quot stride (first extent))
                              :file (file-of set-name (str "f" index "-" (name role) ".bin"))
                              :buffer (buffer-of set-name (str "f" index "-" (name role)))}
                       interleave (assoc :interleave interleave)))
                   planes)
     :descriptor descriptor
     :conversion {:delivered {:encoding :yuv-4:2:0
                              :storage (:storage config)
                              :domain :nonlinear
                              :primaries (:primaries config)
                              :transfer (:transfer config)
                              :range (:range config)
                              :chroma-siting (:siting config)
                              :alpha (descriptor :alpha)}
                  :completed (:completed plane-steps)
                  :remaining (:remaining plane-steps)}
     :golden (cond-> {:linear {:file (:file golden-linear)
                               :buffer (buffer-of set-name "linear")
                               :byte-offset (* index w h 16)
                               :byte-length (* w h 16)}}
               sdr? (assoc :encoded {:file (:file golden-encoded)
                                     :buffer (buffer-of set-name "encoded")
                                     :byte-offset (* index w h 4)
                                     :byte-length (* w h 4)}))
     :external (mapv (fn [name]
                       (let [{:keys [format colour alpha premultiplied-in completed remaining]}
                             (video/variants name)
                             width (bytes-per-pixel format)]
                         (cond-> {:variant name
                                  :format format
                                  :colour colour
                                  :alpha alpha
                                  :conversion {:completed completed :remaining remaining}
                                  :delivered {:file (file-of set-name (str "external-" (name name) ".bin"))
                                              :buffer (buffer-of set-name (name name))
                                              :byte-offset (* index width pixels)
                                              :byte-stride width
                                              :byte-length (* width pixels)}
                                  :descriptor (video/descriptor config alpha)
                                  :match (:match (imports name))}
                           premultiplied-in (assoc :premultiplied-in premultiplied-in))))
                     (:external config))}))


;; ---------------------------------------------------------------------------
;; The fixture directory
;; ---------------------------------------------------------------------------

(defn- header
  [& lines]
  (concat [build/generated] lines))


(defn- set-by-id
  [id]
  (or (first (filter #(= id (:id %)) video/sets))
      (throw (ex-info "no such video sample set" {:id id}))))


(defn- sets-summary
  "The manifest's per-set index: configuration, descriptor, sample aliases
   and buffers."
  []
  (mapv (fn [config]
          (let [set-name (name (:id config))
                alpha? (not= :none (:alpha config))
                sdr? (= :sdr (:transfer config))
                frames (:frames config)]
            {:id (:id config)
             :scene (:scene config)
             :frames frames
             :storage (:storage config)
             :descriptor (video/descriptor config (if alpha? :straight :opaque))
             :samples (mapv (fn [index] (keyword set-name (str "f" index))) (range frames))
             :buffers (cond-> [(buffer-of set-name "linear")]
                        sdr? (conj (buffer-of set-name "encoded"))
                        true (into (map (fn [variant] (buffer-of set-name (name variant)))
                                        (:external config))))}))
        video/sets))


(defn- write-schema
  [sink]
  (build/sink-edn! sink
                   "media/colour-facts.edn"
                   "The media contributor's colour schema: every constant the planes and the reference decode rely on"
                   (header "The media contributor's schema (§3.3): the working space, primaries, matrices,"
                           "transfers, ranges, chroma siting, storage layouts, the conversion step order and the"
                           "ratified SDR and HDR parity tolerances. The validator reads its constants from"
                           "this file alone."
                           "docs/design/dao.postgraphics.v11.md §3.3, §9.")
                   (video/colour-facts)
                   {:hash/media-schema []}))


(defn- write-stream
  [sink]
  (build/sink-edn! sink
                   "media/stream.edn"
                   "The media stream every sample belongs to"
                   (header "The stream all Workload C samples are keyed by: 29.97 frames a second on"
                           "the 90 kHz media clock, in generation 9."
                           "docs/design/dao.postgraphics.v11.md §3.3.")
                   stream
                   {:stream/camera [:stream/id]}))


(defn- write-variants
  [sink]
  (build/sink-edn! sink
                   "media/variants.edn"
                   "The modelled external import variants: what a provider delivers in place of planes"
                   (header "Each modelled provider delivery: its format, the colour it is delivered in,"
                           "how alpha is carried, which conversion steps the provider completed and which"
                           "remain for the compiler (§3.3: browser imports declare their completed steps).")
                   video/variants
                   (into {} (map (fn [variant] [variant [variant]])) (keys video/variants))))


(defn- write-world
  [sink]
  (build/sink-edn! sink
                   "world/stage.edn"
                   "The one authored scene of Workload C: the stage World at presentation tick 0"
                   (header "The stage: the one World every sample of Workload C belongs to (v11 §9:536)."
                           "YUV planes as a live media picture, the fox hangar through a portal, and a"
                           "HUD of shapes that overlaps the picture. Only :pts, :frame and the clocks"
                           "move with presentation time; the rest never changes (§3.3:236)."
                           "docs/design/dao.postgraphics.v11.md:236, :536.")
                   (stage 0)
                   {:root/stage []}))


(defn- switch-document
  "The SDR/HDR switch pairs with each side resolved to its sample alias and
   descriptor: both sides of a pair carry the same authored frame."
  []
  (mapv (fn [{:keys [id frame-index sdr hdr]}]
          (let [side (fn [[set-name frame]]
                       (let [config (set-by-id set-name)]
                         {:set set-name
                          :frame frame
                          :sample (keyword (name set-name) (str "f" frame))
                          :descriptor (video/descriptor config :opaque)}))]
            {:id id
             :frame-index frame-index
             :scene :scene/sdr-range
             :sdr (side sdr)
             :hdr (side hdr)}))
        switch-frames))


(defn- write-switch-pairs
  [sink]
  (build/sink-edn! sink
                   "switch-pairs.edn"
                   "The SDR/HDR switch pairs: the same authored frame under an SDR and an HDR delivery"
                   (header "Each pair shows one authored frame of the SDR-range scene as an SDR sample"
                           "and as an HDR sample. The pairs are the §9:541 SDR/HDR switches: one World,"
                           "two deliveries, and the gate renders both without editing the scene.")
                   (switch-document)
                   {}))


(defn- wrong-siting
  "The deliberate negative: the true sample of frame 0 of the SDR set, with
   a descriptor that claims the wrong chroma siting. Decoding the planes at
   the claimed siting visibly differs from the golden decode, so admission
   must refuse the claim. Frame 0 is the colour bars: its hard edges put
   the mis-sited chroma samples to work. (Frame 2, the checker at the
   chroma Nyquist frequency, is siting-insensitive: every chroma sample is
   the same mean, so no claim is visible there.)"
  []
  (let [config (set-by-id :nv12-bt709-sdr)
        frame-index 0
        source (video/frame (:scene config) frame-index false)
        codes (video/encode config source)
        decoded (video/decode config codes)
        claimed :center
        consequence (video/consequence config claimed codes decoded)
        descriptor (video/descriptor config :opaque)]
    {:negative/id :negative/wrong-chroma-siting
     :workload "C"
     :defect "the sample descriptor claims :center chroma siting over planes encoded at :left"
     :document {:id :sample/nv12-bt709-sdr-f0
                :descriptor descriptor
                :claimed-descriptor (assoc descriptor :chroma-siting claimed)
                :consequence consequence}
     :expected {:stage :semantic
                :source :sample/nv12-bt709-sdr-f0
                :node-path [:descriptor :chroma-siting]
                :requirement :chroma-siting
                :reason :chroma-siting-claim
                :admission :refuse
                :evidence {:rule "v11 §3.3:236: the sample descriptor must name the chroma siting the planes were encoded with; a wrong claim misplaces every chroma sample in the reconstruction"
                           :true-siting (:siting config)
                           :claimed-siting claimed
                           :frame-index frame-index
                           :max-encoded-delta (:max-encoded-delta consequence)
                           :pixels-differing (:pixels-differing consequence)
                           :max-linear-delta (:max-linear-delta consequence)}}}))


(defn- write-negative
  [sink negative]
  (build/sink-edn! sink
                   "negative/wrong-chroma-siting.edn"
                   "Deliberate negative: a sample descriptor claiming the wrong chroma siting"
                   (header "A complete sample descriptor with one defect: it claims :center chroma"
                           "siting over planes encoded at :left. The bytes hash and every extent fits,"
                           "so only the siting claim tells it apart — and the consequence shows the"
                           "visible error decoding at the claimed siting. The diagnostic admission must"
                           "answer is under :expected.")
                   negative
                   {:negative/wrong-chroma-siting []}))


(defn- write-sets
  "Every sample set: plane files, goldens, external imports and one sample
   descriptor EDN per frame. Answers the sink."
  [sink]
  (reduce (fn [sink config]
            (let [set-name (name (:id config))
                  alpha? (not= :none (:alpha config))
                  sdr? (= :sdr (:transfer config))
                  per-frame (mapv (fn [index]
                                    (frame-data config (:scene config) alpha?
                                                (:external config) index))
                                  (range (:frames config)))
                  sink (write-planes sink set-name per-frame)
                  [sink buffers] (write-goldens sink set-name sdr?
                                                (:external config) per-frame)]
              (reduce (fn [sink {:keys [index] :as frame}]
                        (let [value (sample config set-name alpha? sdr? buffers frame)
                              id (:id value)]
                          (build/sink-edn! sink
                                           (file-of set-name (str "f" index ".sample.edn"))
                                           (str "Sample descriptor of frame " index " of set " set-name
                                                ": the §3.3 descriptor, its plane files, conversion steps, goldens and imports")
                                           (header "The sample descriptor of frame " index " of sample set " set-name
                                                   " (§3.3:236): extent, primaries, matrix, transfer, range, chroma-siting and"
                                                   "alpha, plus the plane files, the conversion steps the pipeline runs, the"
                                                   "golden buffers and the matched external imports."
                                                   "docs/design/dao.postgraphics.v11.md §9:541.")
                                           value
                                           {id []})))
                      sink
                      per-frame)))
          sink
          video/sets))


(defn build
  "Write the Workload C fixture directory and answer its manifest value."
  []
  (common/delete-dir! common/video-dir)
  (let [negative (wrong-siting)
        sink (-> (build/sink-sink common/video-dir)
                 (write-schema)
                 (write-stream)
                 (write-variants)
                 (write-world)
                 (write-switch-pairs)
                 (write-negative negative)
                 (write-sets))]
    {:dao.postgraphics.p3.manifest/version build/manifest-version
     :manifest/id :p3/video
     :workload "C"
     :title "Predecoded YUV planes: NV12 and P010 samples with §3.3 descriptors, SDR/HDR switch pairs and matched external imports"
     :spec (update-in build/spec-basis [:basis] into ["§3.3 Timed media"])
     :tool {:directory common/tool-dir
            :entry "tools/p3-fixtures/prepare.clj"
            :validator "tools/p3-fixtures/validate.clj"
            :revision (common/tool-revision)
            :files (common/tool-inventory)}
     :addressing build/addressing
     :aliases (:aliases sink)
     :unresolved {:hdr-tier-3
                  {:owner :architect
                   :reason "tier 3 of the HDR parity tiers of media/colour-facts.edn, multipass HDR effects, bloom, iterative and threshold filters and any tone map, is not pinned: no such run until an amendment pins calibrated bounds (v11 §9)"}}
     :sources (:sources sink)
     :sets (sets-summary)
     :switch-pairs (switch-document)
     :golden {:linear {:per-set "sets/<set>/linear.bin"
                       :purpose "every frame decoded from its planes to premultiplied working-space linear RGBA, f32"
                       :pixels-per-frame (* 64 36)}
              :encoded {:per-set "sets/<set>/encoded.bin"
                        :purpose "SDR sets only: every frame's linear decode as sRGB-encoded RGBA8, the visible pixels"
                        :pixels-per-frame (* 64 36)}
              :external {:per-set "sets/<set>/external-<variant>.bin"
                         :purpose "the modelled provider delivery of every frame; each sample carries the match of its remaining steps against the plane-path decode"
                         :pixels-per-frame (* 64 36)}}
     :negatives [{:id :negative/wrong-chroma-siting
                  :kind :wrong-chroma-siting
                  :files ["negative/wrong-chroma-siting.edn"]
                  :positive-twin "sets/nv12-bt709-sdr/f0.sample.edn"
                  :expected (:expected negative)}]
     :totals (build/sink-totals sink)}))
