(ns yang.postgraphics.wgpu.media
  "WGPU media cadence and remaining-steps color conversion compiler
   (dao.postgraphics v11 §3.3, P4-R6).

   Inspects local provider lease color-space facts and :completed-steps
   conversion ownership, emitting operations for ONLY the remaining conversion
   steps in canonical order (never double-applying YUV->RGB matrix or transfer
   decode). Fails closed on unknown conversion ownership, missing/invalid color
   facts, or Tier 3 HDR requests (D5)."
  (:require [dao.nao.wgpu.word :as word]
            [dao.video :as video]
            [yang.postgraphics.wgpu.shaders.media :as shader]))


(defn- normalize-time-word
  "Normalizes a WGPU word pair or non-negative bounded integer timestamp to a
   word pair, returning nil for invalid values."
  [x]
  (cond
    (word/pair? x) x
    (and (integer? x) (<= 0 x 9007199254740991)) (word/from-number x)
    :else nil))


(defn cadence
  [sample grant predicted-us]
  (let [start (normalize-time-word (:start-us sample))
        end (normalize-time-word (:end-us sample))
        expires (normalize-time-word (:expires-us grant))
        pred (normalize-time-word predicted-us)]
    (if (and (:lease grant)
             (= (:lease grant) (:lease sample))
             (= (:generation grant) (:generation sample))
             start end expires pred
             (word/<=? start pred)
             (neg? (word/compare pred end))
             (word/<=? pred expires))
      {:status :ok :sample (:address sample) :lease (:lease grant)}
      {:status :refused :reason :unavailable-sample})))


(defn- storage-for-pixel-format
  [pixel-format]
  (case pixel-format
    (:nv12 :r8-rg8) :nv12
    (:p010 :r16uint) :p010
    nil))


(defn- validate-ownership-consistency
  "Checks that :completed-steps is consistent with the delivered pixel format
   and conversion order. Fails closed with :unknown-conversion-ownership on
   contradictory step claims."
  [color-facts completed-set]
  (video/validate-conversion-prerequisites color-facts completed-set))


(defn remaining-steps
  "Computes ONLY the remaining canonical conversion steps required to reach
   the working linear premultiplied space (BT.709 linear, 1.0 = 203 nits),
   given validated color-facts and normalized completed-steps.
   Never double-applies already-completed YUV->RGB matrix or transfer decode."
  [color-facts completed-steps]
  (let [completed-set (set completed-steps)
        alpha (:alpha color-facts)
        premultiplied-in (:premultiplied-in color-facts)
        encoded-srgb? (contains? completed-set :encode-srgb)
        post-encode-unpremul?
        (and encoded-srgb?
             (contains? completed-set :unpremultiply)
             (if (sequential? completed-steps)
               (let [steps (vec completed-steps)
                     encode-idx (first (keep-indexed (fn [idx s] (when (= :encode-srgb s) idx)) steps))
                     unpremul-idx (last (keep-indexed (fn [idx s] (when (= :unpremultiply s) idx)) steps))
                     premul-idx (last (keep-indexed (fn [idx s] (when (= :premultiply s) idx)) steps))]
                 (and (some? encode-idx)
                      (some? unpremul-idx)
                      (> unpremul-idx encode-idx)
                      (or (nil? premul-idx) (< premul-idx encode-idx) (> unpremul-idx premul-idx))))
               true))]
    (if encoded-srgb?
      ;; Provider delivered re-encoded sRGB8: must undo non-linear premultiply
      ;; (if premultiplied in encoded domain and not already unpremultiplied
      ;; after :encode-srgb/:premultiply), decode sRGB transfer, and
      ;; premultiply in linear light when alpha is present.
      (cond
        (and (= :premultiplied alpha) (= :encoded-domain premultiplied-in))
        (if post-encode-unpremul?
          [:transfer-decode :premultiply]
          [:unpremultiply :transfer-decode :premultiply])

        (= :straight alpha)
        [:transfer-decode :premultiply]

        (and (= :premultiplied alpha) post-encode-unpremul?)
        [:transfer-decode :premultiply]

        :else
        [:transfer-decode])
      ;; Standard canonical pipeline: subtract completed steps, preserving order.
      ;; When alpha is premultiplied in the encoded domain, unpremultiply before
      ;; transfer-decode and re-premultiply in linear light after primary-convert.
      (let [required (cond
                       (= :straight alpha)
                       video/canonical-steps

                       (and (= :premultiplied alpha)
                            (= :encoded-domain premultiplied-in))
                       [:range-expand
                        :chroma-reconstruct
                        :matrix-convert
                        :unpremultiply
                        :transfer-decode
                        :luminance-normalize
                        :primary-convert
                        :premultiply]

                       :else
                       (filterv #(not= :premultiply %) video/canonical-steps))]
        (filterv #(not (contains? completed-set %)) required)))))


(defn- effective-decode-transfer
  "Returns the transfer function that must be decoded for the delivered pixels:
   uses :delivered-transfer when present, defaults to :srgb when :encode-srgb
   was completed by the provider, and otherwise uses the source :transfer."
  [color-facts encoded-srgb?]
  (let [t (cond
            encoded-srgb? (or (:delivered-transfer color-facts) :srgb)
            (some? (:delivered-transfer color-facts)) (:delivered-transfer color-facts)
            :else (:transfer color-facts))]
    (if (= :sdr t) :srgb t)))


(defn- step->operation
  [step color-facts encoded-srgb?]
  (case step
    :range-expand
    {:op :range-expand
     :pixel-format (:pixel-format color-facts)
     :range (:range color-facts)}

    :chroma-reconstruct
    {:op :chroma-reconstruct
     :pixel-format (:pixel-format color-facts)
     :chroma-siting (:chroma-siting color-facts)}

    :matrix-convert
    {:op :matrix-convert
     :matrix (:matrix color-facts)}

    :unpremultiply
    {:op :unpremultiply
     :domain :encoded-domain}

    :transfer-decode
    {:op :transfer-decode
     :transfer (effective-decode-transfer color-facts encoded-srgb?)}

    :luminance-normalize
    {:op :luminance-normalize
     :transfer (:transfer color-facts)
     :reference-white-nits 203}

    :primary-convert
    {:op :primary-convert
     :from (:primaries color-facts)
     :to :bt709}

    :premultiply
    {:op :premultiply
     :domain :linear}))


(defn plan-conversion
  "Inspects a local provider lease (or conversion descriptor carrying
   :color-facts and :completed-steps) and emits a conversion plan containing
   ONLY the remaining conversion steps in canonical order.

   Fails closed with typed refusal on:
   - :tier3-hdr-blocked (D5: Tier 3 tone-map/bloom/iterative HDR)
   - :unknown-conversion-ownership (missing/unknown :completed-steps or owner)
   - :invalid-color-facts (missing/invalid color-space metadata)

   When all YUV SDR steps remain on :nv12/:p010/:r8-rg8 (BT.709 SDR), also
   attaches the compiled WGSL shader source and stage bindings."
  ([lease]
   (plan-conversion lease {}))
  ([lease opts]
   (let [opts (if (nil? opts) {} opts)
         stage (if (map? opts) (get opts :stage :compute) :compute)]
     (cond
       (not (map? lease))
       {:status :refused :reason :invalid-color-facts :detail "Lease must be a map"}

       (not (map? opts))
       {:status :refused :reason :invalid-options :detail "Options must be a map"}

       (video/tier3-hdr-request? opts)
       (video/check-hdr-tier opts)

       :else
       (let [tier-check (video/check-hdr-tier lease)]
         (if (= :refused (:status tier-check))
           tier-check
           (let [raw-facts (if (contains? lease :color-facts)
                             (:color-facts lease)
                             (select-keys lease video/color-fact-keys))
                 cf-res (video/validate-color-facts raw-facts)]
             (if (= :refused (:status cf-res))
               cf-res
               (let [ownership (get lease :ownership :provider)
                     steps-res (video/normalize-completed-steps (:completed-steps lease) ownership)]
                 (if (= :refused (:status steps-res))
                   steps-res
                   (let [facts (:color-facts cf-res)
                         completed (:steps steps-res)
                         completed-set (:step-set steps-res)
                         consistency (validate-ownership-consistency facts completed-set)]
                     (if (= :refused (:status consistency))
                       consistency
                       (let [remaining (remaining-steps facts completed)
                             encoded-srgb? (contains? completed-set :encode-srgb)
                             ops (mapv #(step->operation % facts encoded-srgb?) remaining)
                             storage (storage-for-pixel-format (:pixel-format facts))
                             sdr-plane-shader? (and storage
                                                    (empty? completed-set)
                                                    (= :bt709 (:matrix facts) (:primaries facts))
                                                    (= :sdr (:transfer facts))
                                                    (contains? #{:opaque :straight} (:alpha facts)))
                             alpha? (= :straight (:alpha facts))
                             shader-info (when sdr-plane-shader?
                                           {:storage storage
                                            :stage stage
                                            :output-space :srgb-encoded-rgba8unorm
                                            :output-format :rgba8unorm
                                            :replaces-operations? true
                                            :bindings (shader/bindings storage stage alpha?)
                                            :wgsl (shader/sdr-wgsl storage facts)})
                             execution-modes (cond-> {:operations {:kind :working-space-pipeline
                                                                   :output-space :linear-bt709-premultiplied
                                                                   :output-format :rgba16float
                                                                   :mutually-exclusive-with (if shader-info #{:shader} #{})}}
                                               shader-info
                                               (assoc :shader {:kind :fused-display-shader
                                                               :output-space :srgb-encoded-rgba8unorm
                                                               :output-format :rgba8unorm
                                                               :mutually-exclusive-with #{:operations}}))]
                         (cond-> {:status :ok
                                  :lease (:lease lease)
                                  :sample-key (:sample-key lease)
                                  :hdr-tier (:hdr-tier cf-res)
                                  :color-facts facts
                                  :completed-steps completed
                                  :remaining-steps remaining
                                  :operations ops
                                  :operations-output-space :linear-bt709-premultiplied
                                  :alternative-paths? (boolean shader-info)
                                  :execution-modes execution-modes}
                           shader-info (assoc :shader shader-info
                                              :shader-output-space :srgb-encoded-rgba8unorm)))))))))))))))


(defn cadence-with-conversion
  "Combines cadence lease/deadline admission with remaining-steps conversion
   planning. Refuses cleanly when the sample is delayed/unavailable or when
   conversion ownership/color facts/HDR tier fail closed."
  ([sample grant predicted-us]
   (cadence-with-conversion sample grant predicted-us {}))
  ([sample grant predicted-us opts]
   (let [cad (cadence sample grant predicted-us)]
     (if (= :refused (:status cad))
       cad
       (let [plan (plan-conversion grant opts)]
         (if (= :refused (:status plan))
           plan
           (assoc plan :sample (:sample cad))))))))
