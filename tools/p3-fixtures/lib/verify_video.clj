(ns tools.p3-fixtures.verify-video
  "The rules validate.clj holds Workload C to, written from §3.3 and §9
   apart from the preparation tool. The golden decode is recomputed here
   from the plane bytes and the constants of the fixture's own
   colour-facts file, so a slip in the writer cannot hide in the reader."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [tools.p3-fixtures.verify :as verify]
            [tools.p3-fixtures.binr :as binr])
  (:import [java.io File]))


(def descriptor-keys
  "The exact §3.3:236 sample descriptor: seven keys, nothing else."
  [:extent :primaries :matrix :transfer :range :chroma-siting :alpha])


(def descriptor-domains
  {:primaries #{:bt709 :bt2020}
   :matrix #{:bt709 :bt2020}
   :transfer #{:sdr :pq :hlg}
   :range #{:limited :full}
   :chroma-siting #{:left :center :top-left}
   :alpha #{:opaque :straight}})


;; ---------------------------------------------------------------------------
;; Reading planes
;; ---------------------------------------------------------------------------

(defn- ten?
  [format]
  (contains? #{:r16uint :rg16uint} format))


(defn- paired?
  "Whether one element of the plane is a [cb cr] pair."
  [{:keys [format interleave]}]
  (or (some? interleave)
      (str/starts-with? (name format) "rg")))


(defn- plane-codes
  "The codes of one plane file as rows: luma and alpha rows hold one code
   per sample, chroma rows a flattened [cb cr] pair per sample. A 16-bit
   word carries a 10-bit code in its high bits."
  [bytes {:keys [format extent stride] :as plane}]
  (let [[w h] extent
        depth (if (ten? format) 10 8)
        width (* w (if (paired? plane) 2 1))
        sample-bytes (if (= depth 10) 2 1)
        buffer (binr/view bytes)
        code-at (fn [x j]
                  (if (= depth 10)
                    (bit-shift-right (binr/u16-at buffer (+ (* j stride) (* x sample-bytes))) 6)
                    (binr/u8-at buffer (+ (* j stride) (* x sample-bytes)))))]
    (vec (for [j (range h)]
           (vec (for [x (range width)] (code-at x j)))))))


(defn- zero-low-bits
  "Whether every 16-bit word of the plane has its six low bits zero, as a
   10-bit P010 code in the high bits must."
  [bytes {:keys [format extent stride] :as plane}]
  (if-not (ten? format)
    true
    (let [[w h] extent
          width (* w (if (paired? plane) 2 1))
          buffer (binr/view bytes)]
      (every? (fn [j]
                (every? (fn [x]
                          (zero? (bit-and 63 (binr/u16-at buffer (+ (* j stride) (* x 2))))))
                        (range width)))
              (range h)))))


(def code-domains
  "The reachable code values per range and depth: [y-lo y-hi c-lo c-hi]."
  {:limited {8 [16 235 16 240] 10 [64 940 64 960]}
   :full {8 [0 255 1 255] 10 [0 1023 1 1023]}})


(defn- codes-in-domain
  [bytes plane range depth]
  (let [[y-lo y-hi c-lo c-hi] (get-in code-domains [range depth])
        [lo hi] (if (= :luma (:role plane)) [y-lo y-hi] [c-lo c-hi])]
    (every? (fn [row] (every? #(<= lo % hi) row))
            (plane-codes bytes plane))))


;; ---------------------------------------------------------------------------
;; The colour chain, from the schema's constants
;; ---------------------------------------------------------------------------

(def identity3
  [[1.0 0.0 0.0] [0.0 1.0 0.0] [0.0 0.0 1.0]])


(defn- clamp
  [x lo hi]
  (cond (< x lo) lo (> x hi) hi :else x))


(defn- m3-vector
  [m v]
  (mapv (fn [row] (reduce + (map * row v))) m))


(defn- srgb-decode
  [t x]
  (if (<= x 0.04045)
    (/ x (:linear t))
    (Math/pow (/ (+ x (:offset t)) (+ 1.0 (:offset t))) (:power t))))


(defn- srgb-encode
  [t x]
  (if (<= x (:threshold t))
    (* (:linear t) x)
    (- (* (+ 1.0 (:offset t)) (Math/pow x (/ 1.0 (:power t)))) (:offset t))))


(defn- pq-nits
  [t signal]
  (let [{:keys [m1 m2 c1 c2 c3 peak-nits]} (:constants t)
        um (Math/pow signal (/ 1.0 m2))]
    (* peak-nits
       (Math/pow (max 0.0 (/ (- um c1) (- c2 (* c3 um)))) (/ 1.0 m1)))))


(defn- hlg-scene
  [t signal]
  (let [{:keys [a b c]} (:constants t)]
    (if (<= signal 0.5)
      (/ (* signal signal) 3.0)
      (/ (+ (Math/exp (/ (- signal c) a)) b) 12.0))))


(defn- transfer-decode
  [t transfer signal]
  (case transfer
    :sdr (srgb-decode t signal)
    :pq (pq-nits t signal)
    :hlg (hlg-scene t signal)))


(defn- transfer-normalize
  "Native units of transfer to working units."
  [schema t transfer x]
  (case transfer
    :sdr x
    :pq (/ x (get-in schema [:working-space :units :reference-white-nits]))
    :hlg (/ x (hlg-scene t (get-in schema [:transfers :hlg :white-signal])))))


(defn- source-to-working
  "The linear-light matrix from the source primaries to the working space."
  [schema primaries]
  (if (= :bt709 primaries)
    identity3
    (get-in schema [:matrices :linear-between [primaries :bt709]])))


;; ---------------------------------------------------------------------------
;; The reference decode, recomputed
;; ---------------------------------------------------------------------------

(defn- chroma-sample
  "The interpolated chroma channel k at luma position [x y], by the siting
   offsets: linear interpolation of the chroma samples at their declared
   positions, clamped at the plane's edge."
  [chroma-rows cw ch sx sy x y k]
  (let [u (/ (- x sx) 2.0)
        v (/ (- y sy) 2.0)
        i0 (int (Math/floor u))
        j0 (int (Math/floor v))
        tx (- u i0)
        ty (- v j0)
        at (fn [i j]
             ;; the row holds flattened [cb cr] pairs: channel k of
             ;; chroma sample i sits at 2i + k
             (nth (nth chroma-rows (clamp j 0 (dec ch)))
                  (+ (* 2 (clamp i 0 (dec cw))) k)))]
    (+ (* (- 1.0 ty)
          (+ (* (- 1.0 tx) (at i0 j0))
             (* tx (at (inc i0) j0))))
       (* ty
          (+ (* (- 1.0 tx) (at i0 (inc j0)))
             (* tx (at (inc i0) (inc j0))))))))


(defn- decode-frame
  "The working-space linear premultiplied RGBA of one sample, recomputed
   here from its plane bytes and the schema constants: [r g b a] per pixel
   in row-major order. planes maps a role to its plane entry."
  [schema descriptor planes plane-bytes]
  (let [{:keys [extent primaries matrix transfer chroma-siting alpha]} descriptor
        video-range (:range descriptor)
        [w h] extent
        luma-plane (planes :luma)
        chroma-plane (planes :chroma)
        alpha-plane (planes :alpha)
        depth (if (ten? (:format luma-plane)) 10 8)
        peak (dec (bit-shift-left 1 depth))
        [y-offset y-scale] (get-in schema [:ranges video-range depth :y])
        [c-offset c-scale] (get-in schema [:ranges video-range depth :c])
        [sx sy] (get-in schema [:chroma-siting chroma-siting :offset])
        decode-matrix (get-in schema [:ycbcr matrix :decode])
        from-source (source-to-working schema primaries)
        t (get-in schema [:transfers transfer])
        luma-rows (plane-codes (plane-bytes :luma) luma-plane)
        chroma-rows (plane-codes (plane-bytes :chroma) chroma-plane)
        alpha-rows (when alpha-plane (plane-codes (plane-bytes :alpha) alpha-plane))
        cw (quot w 2)
        ch (quot h 2)]
    (mapcat identity
            (vec (for [y (range h)
                       x (range w)]
                   (let [signal (/ (- (nth (nth luma-rows y) x) y-offset) y-scale)
                         cb (/ (- (chroma-sample chroma-rows cw ch sx sy x y 0)
                                  c-offset)
                               c-scale)
                         cr (/ (- (chroma-sample chroma-rows cw ch sx sy x y 1)
                                  c-offset)
                               c-scale)
                         native (mapv #(transfer-decode t transfer %)
                                      (m3-vector decode-matrix [signal cb cr]))
                         working (m3-vector from-source
                                            (mapv (partial transfer-normalize schema t transfer)
                                                  native))
                         a (if alpha-rows (/ (nth (nth alpha-rows y) x) peak) 1.0)]
                     [(max 0.0 (* (working 0) a))
                      (max 0.0 (* (working 1) a))
                      (max 0.0 (* (working 2) a))
                      a]))))))


(defn- component-mismatch
  "How far recomputed lies from the f32 slice at offset: the count of
   unequal components and the max absolute delta."
  [bytes offset length recomputed]
  (let [n (quot length 4)
        buffer (binr/view bytes)
        stored (vec (for [i (range n)] (binr/f32-at buffer (+ offset (* 4 i)))))
        mine (vec (for [i (range n)] (float (nth recomputed i))))
        deltas (keep (fn [[s m]] (let [d (Math/abs (- s m))] (when (pos? d) d)))
                     (map vector stored mine))]
    {:components (count deltas)
     :max-delta (if (seq deltas) (apply max deltas) 0.0)}))


(defn- encoded-mismatch
  "How far the encoded golden slice lies from the recomputed sRGB-encoded
   RGBA8 of the decoded pixels."
  [t bytes offset length decoded]
  (let [buffer (binr/view bytes)
        stored (vec (for [i (range length)] (binr/u8-at buffer (+ offset i))))
        mine (vec (mapcat (fn [[r g b a]]
                            [(int (Math/round (* 255.0 (srgb-encode t (clamp r 0.0 1.0)))))
                             (int (Math/round (* 255.0 (srgb-encode t (clamp g 0.0 1.0)))))
                             (int (Math/round (* 255.0 (srgb-encode t (clamp b 0.0 1.0)))))
                             (int (Math/round (* 255.0 a)))])
                          decoded))
        deltas (keep (fn [[s m]] (let [d (Math/abs (- s m))] (when (pos? d) d)))
                     (map vector stored mine))]
    {:components (count deltas)
     :max-delta (if (seq deltas) (apply max deltas) 0)}))


;; ---------------------------------------------------------------------------
;; One sample
;; ---------------------------------------------------------------------------

(defn- sample-checks
  "Every rule one sample descriptor is held to."
  [one schema variants set-entry sample]
  (let [id (:id sample)
        descriptor (:descriptor sample)
        planes (:planes sample)
        [w h] (:extent descriptor)
        frames (:frames set-entry)
        plane-entries (into {} (map (fn [plane] [(:role plane) plane])) planes)
        plane-bytes (into {} (map (fn [plane]
                                    [(:role plane)
                                     (try (verify/read-bytes (:file plane))
                                          (catch Exception _ nil))]))
                          planes)
        delivered (:delivered (:conversion sample))]
    (one :descriptor [id :keys] (= (set descriptor-keys) (set (keys descriptor)))
         {:keys (set (keys descriptor))})
    (doseq [[key domain] descriptor-domains]
      (one :descriptor [id key] (contains? domain (key descriptor))
           {:value (key descriptor)}))
    (one :descriptor [id :extent] (= [64 36] (:extent descriptor)) {:extent (:extent descriptor)})
    (one :sample [id :pts] (= (* 3003 (:index sample)) (:pts sample))
         {:pts (:pts sample) :index (:index sample)})
    (one :sample [id :stream] (= :stream/camera (:stream sample)))
    (one :sample [id :delivered]
         (and (= :yuv-4:2:0 (:encoding delivered))
              (contains? #{:nv12 :p010} (:storage delivered))
              (= (:primaries delivered) (:primaries descriptor))
              (= (:transfer delivered) (:transfer descriptor))
              (= (:range delivered) (:range descriptor))
              (= (:chroma-siting delivered) (:chroma-siting descriptor)))
         delivered)
    ;; the plane set
    (let [roles (set (map :role planes))
          luma (first (filter #(= :luma (:role %)) planes))
          chroma (first (filter #(= :chroma (:role %)) planes))
          alpha (first (filter #(= :alpha (:role %)) planes))
          depth (if (ten? (:format luma)) 10 8)
          expected-roles (if (= :straight (:alpha descriptor))
                           #{:luma :chroma :alpha}
                           #{:luma :chroma})]
      (one :plane [id :roles] (= roles expected-roles) {:roles roles})
      (one :plane [id :luma-extent] (= [w h] (:extent luma)) {:extent (:extent luma)})
      (one :plane [id :chroma-extent] (= [(quot w 2) (quot h 2)] (:extent chroma))
           {:extent (:extent chroma)})
      (one :plane [id :chroma-interleave] (= [:cb :cr] (:interleave chroma)))
      (one :plane [id :alpha-extent] (or (nil? alpha) (= [w h] (:extent alpha))))
      (doseq [plane planes]
        (let [role (:role plane)
              bytes (plane-bytes role)
              [pw ph] (:extent plane)
              {:keys [format stride bytes-per-sample]} plane
              sample-bytes (if (ten? format) 2 1)]
          (one :plane [id role :present] (some? bytes))
          (when bytes
            (one :plane [id role :bytes] (= (alength bytes) (* stride ph))
                 {:declared stride :rows ph :bytes (alength bytes)})
            (one :plane [id role :stride]
                 (and (<= (* pw sample-bytes) stride)
                      (zero? (mod stride sample-bytes)))
                 {:stride stride :row (* pw sample-bytes)})
            (one :plane [id role :bps] (= bytes-per-sample (quot stride pw))
                 {:bytes-per-sample bytes-per-sample})
            (when (ten? format)
              (one :plane [id role :low-bits] (zero-low-bits bytes plane)))
            (when-not (= :alpha role)
              (one :plane [id role :codes]
                   (codes-in-domain bytes plane (:range descriptor) depth))))))
      ;; the golden decode reproduces from the planes
      (let [golden (:golden sample)
            linear (:linear golden)
            lin-bytes (verify/read-bytes (:file linear))
            decoded (decode-frame schema descriptor plane-entries plane-bytes)
            mismatch (component-mismatch lin-bytes (:byte-offset linear) (:byte-length linear) decoded)]
        (one :golden [id :linear-file] (= (str "sets/" (name (:id set-entry)) "/linear.bin")
                                          (:file linear)))
        (one :golden [id :linear-bytes] (= (* frames w h 16) (alength lin-bytes))
             {:declared (* frames w h 16) :bytes (alength lin-bytes)})
        (one :golden [id :linear-offset] (= (* (:index sample) w h 16) (:byte-offset linear)))
        (one :golden [id :linear-repro] (zero? (:components mismatch)) mismatch)
        (when-let [encoded (:encoded golden)]
          (let [enc-bytes (verify/read-bytes (:file encoded))
                t (get-in schema [:transfers (:transfer descriptor)])
                mismatch (encoded-mismatch t enc-bytes (:byte-offset encoded) (:byte-length encoded)
                                           (partition 4 decoded))]
            (one :golden [id :encoded-bytes] (= (* frames w h 4) (alength enc-bytes))
                 {:declared (* frames w h 4) :bytes (alength enc-bytes)})
            (one :golden [id :encoded-offset] (= (* (:index sample) w h 4) (:byte-offset encoded)))
            (one :golden [id :encoded-repro] (zero? (:components mismatch)) mismatch)))
        ;; the matched external imports
        (doseq [external (:external sample)]
          (let [{:keys [variant format match]} external
                external-descriptor (:descriptor external)
                {:keys [file byte-offset byte-stride byte-length]} (:delivered external)
                ex-bytes (verify/read-bytes file)
                sdr? (= :sdr (:transfer descriptor))]
            (one :external [id variant :bytes] (= (* frames byte-length) (alength ex-bytes))
                 {:declared (* frames byte-length) :bytes (alength ex-bytes)})
            (one :external [id variant :extent] (<= (+ byte-offset byte-length) (alength ex-bytes)))
            (one :external [id variant :offset] (= (* (:index sample) byte-length) byte-offset))
            (one :external [id variant :stride] (contains? #{4 8} byte-stride))
            (one :external [id variant :descriptor]
                 (= (dissoc external-descriptor :alpha) (dissoc descriptor :alpha))
                 {:external external-descriptor :sample descriptor})
            (one :external [id variant :descriptor-alpha]
                 (= (:alpha external-descriptor) (:alpha external)))
            (one :external [id variant :format]
                 (= (get-in variants [variant :format]) format))
            (one :external [id variant :match] (map? match))
            (when sdr?
              (when-let [encoded-match (:encoded match)]
                (one :external [id variant :sdr-bound]
                     (<= (:max-delta encoded-match) 2)
                     {:max-delta (:max-delta encoded-match) :bound 2})))
            (one :external [id variant :linear-match]
                 (let [d (get-in match [:linear :max-delta])]
                   (and (number? d) (<= 0.0 d)))
                 {:max-delta (get-in match [:linear :max-delta])})))))))


;; ---------------------------------------------------------------------------
;; The whole workload
;; ---------------------------------------------------------------------------

(defn- sample-file
  [set-name frame]
  (str "sets/" (name set-name) "/f" frame ".sample.edn"))


(defn- read-edn-soft
  "A fixture EDN value, or nil when the file cannot be read."
  [rel]
  (try
    (verify/slurp-edn rel)
    (catch Exception _ nil)))


(defn video-issues
  "Every rule the video fixtures break, as [rule evidence]; one records a
   failing check as (one rule evidence). Runs under verify/*root*."
  [one manifest]
  (let [schema (read-edn-soft "media/colour-facts.edn")
        variants (read-edn-soft "media/variants.edn")
        sets (into {} (map (fn [entry] [(:id entry) entry])) (:sets manifest))]
    ;; the schema every decode reads its constants from
    (one :schema :present (some? schema))
    (when schema
      (one :schema :id (= :hash/media-schema (:schema/id schema)))
      (one :schema :extent (= [64 36] (:extent schema)))
      (one :schema :primaries (and (get-in schema [:primaries :bt709])
                                   (get-in schema [:primaries :bt2020])))
      (one :schema :matrices (and (get-in schema [:matrices :linear-between [:bt709 :bt2020]])
                                  (get-in schema [:matrices :linear-between [:bt2020 :bt709]])))
      (one :schema :ycbcr (and (get-in schema [:ycbcr :bt709 :decode])
                               (get-in schema [:ycbcr :bt2020 :decode])))
      (one :schema :transfers (every? #(get-in schema [:transfers %]) [:sdr :pq :hlg]))
      (one :schema :ranges (and (get-in schema [:ranges :limited 8])
                                (get-in schema [:ranges :limited 10])
                                (get-in schema [:ranges :full 8])
                                (get-in schema [:ranges :full 10])))
      (one :schema :siting (every? #(get-in schema [:chroma-siting % :offset])
                                   [:left :center :top-left]))
      (one :schema :storage (and (:nv12 (:storage schema)) (:p010 (:storage schema)))))
    ;; the one authored scene
    (let [stage (read-edn-soft "world/stage.edn")]
      (one :stage :present (some? stage))
      (when stage
        (one :stage :root (= :root/stage (:dao.postgraphics/world stage)))
        (let [nodes (mapcat #(tree-seq map? :children %) (:roots stage))
              picture (first (filter #(= :media/picture (:op/kind %)) nodes))]
          (one :stage :picture (some? picture))
          (when picture
            (one :stage :picture-stream (= :stream/camera (:stream picture)))
            (one :stage :picture-pts (= 0 (:pts picture)))))))
    ;; the streams and variants tables exist
    (one :stream :present (some? (read-edn-soft "media/stream.edn")))
    (one :variants :present (some? (read-edn-soft "media/variants.edn")))
    ;; every set and every sample
    (one :sets :manifest (seq sets))
    (doseq [entry (:sets manifest)]
      (let [set-id (:id entry)
            frames (:frames entry)
            samples (:samples entry)]
        (one :sets [set-id :samples] (= frames (count samples)))
        (one :sets [set-id :sample-ids]
             (= (mapv (fn [index] (keyword (name set-id) (str "f" index))) (range frames))
                samples))
        (one :sets [set-id :descriptor]
             (= (set descriptor-keys) (set (keys (:descriptor entry)))))))
    (doseq [entry (:sets manifest)
            index (range (:frames entry))
            :let [set-id (:id entry)
                  sample (read-edn-soft (sample-file set-id index))]]
      (one :sample [set-id index :present] (some? sample))
      (when sample
        (one :sample [set-id index :id] (= (keyword (name set-id) (str "f" index)) (:id sample)))
        (one :sample [set-id index :scene] (= (:scene entry) (:scene sample)))
        (sample-checks one schema variants entry sample)))
    ;; the SDR/HDR switch pairs
    (doseq [{:keys [id sdr hdr]} (:switch-pairs manifest)
            :let [sdr-sample (read-edn-soft (sample-file (:set sdr) (:frame sdr)))
                  hdr-sample (read-edn-soft (sample-file (:set hdr) (:frame hdr)))
                  sdr-scene (get-in sets [(:set sdr) :scene])
                  hdr-scene (get-in sets [(:set hdr) :scene])]]
      (one :switch [id :sdr-sample] (some? sdr-sample))
      (one :switch [id :hdr-sample] (some? hdr-sample))
      (one :switch [id :same-frame] (= (:frame sdr) (:frame hdr)))
      (one :switch [id :same-scene] (= :scene/sdr-range sdr-scene hdr-scene)
           {:sdr sdr-scene :hdr hdr-scene})
      (when sdr-sample
        (one :switch [id :sdr-transfer] (= :sdr (get-in sdr-sample [:descriptor :transfer]))))
      (when hdr-sample
        (one :switch [id :hdr-transfer]
             (contains? #{:pq :hlg} (get-in hdr-sample [:descriptor :transfer]))))
      (when (and sdr-sample hdr-sample)
        (one :switch [id :same-authored-frame]
             (and (= (:scene sdr-sample) (:scene hdr-sample))
                  (= (:index sdr-sample) (:index hdr-sample)))
             {:sdr {:scene (:scene sdr-sample) :index (:index sdr-sample)}
              :hdr {:scene (:scene hdr-sample) :index (:index hdr-sample)}}))))
  ;; the wrong-chroma-siting negative
  (let [negative (read-edn-soft "negative/wrong-chroma-siting.edn")
        document (:document negative)
        expected (:expected negative)]
    (one :negative :present (some? negative))
    (when negative
      (one :negative :claim-differs
           (not= (get-in document [:descriptor :chroma-siting])
                 (get-in document [:claimed-descriptor :chroma-siting])))
      (one :negative :only-defect
           (= (assoc (:descriptor document)
                     :chroma-siting (get-in document [:claimed-descriptor :chroma-siting]))
              (:claimed-descriptor document)))
      (one :negative :admission (= :refuse (:admission expected)))
      (one :negative :reason (= :chroma-siting-claim (:reason expected)))
      (one :negative :matters (and (pos? (get-in document [:consequence :pixels-differing]))
                                   (pos? (get-in document [:consequence :max-encoded-delta]))))
      (one :negative :twin-file
           (.isFile (File. verify/*root* "sets/nv12-bt709-sdr/f0.sample.edn")))
      (let [twin (read-edn-soft "sets/nv12-bt709-sdr/f0.sample.edn")]
        (one :negative :twin-descriptor
             (= (:descriptor document) (:descriptor twin)))))))
