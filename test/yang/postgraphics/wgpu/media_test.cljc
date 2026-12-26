(ns yang.postgraphics.wgpu.media-test
  (:require [clojure.test :refer [deftest is testing]]
            [dao.jing :as jing]
            [dao.nao.wgpu.boundary :as boundary]
            [dao.nao.wgpu.command :as command]
            [dao.video :as video]
            [yang.postgraphics.wgpu.media :as media]
            [yang.postgraphics.wgpu.shaders.media :as shader]))


(def descriptor
  {:matrix :bt709 :primaries :bt709 :transfer :sdr :range :limited
   :chroma-siting :left :alpha :opaque})


(defn- envelope
  [id request]
  {:dao.nao.wgpu/epoch 1 :dao.nao.wgpu/id id :dao.nao.wgpu/request [request 0]
   :dao.nao.wgpu/next-revision [1 0]})


(deftest physical-plane-layout
  (is (= {:format :r8unorm :extent [5 3 1] :row-bytes 5}
         (command/plane-layout :nv12 [5 3] :luma)))
  (is (= {:format :rg8unorm :extent [3 2 1] :row-bytes 6}
         (command/plane-layout :nv12 [5 3] :chroma)))
  (is (= {:format :r16uint :extent [5 3 1] :row-bytes 10}
         (command/plane-layout :p010 [5 3] :luma)))
  (is (= {:format :r16uint :extent [6 2 1] :row-bytes 12}
         (command/plane-layout :p010 [5 3] :chroma)))
  (is (= {:format :r16uint :extent [5 3 1] :row-bytes 10}
         (command/plane-layout :p010 [5 3] :alpha)))
  (is (thrown? #?(:cljd Object :cljs cljs.core.ExceptionInfo :default Exception)
        (command/plane-layout :unknown [5 3] :chroma)))
  (is (thrown? #?(:cljd Object :cljs cljs.core.ExceptionInfo :default Exception)
        (command/plane-resource (envelope :chroma 1)
                                {:storage :p010 :extent [5 3] :role :chroma
                                 :stride 10 :data ""}))))


(defn- settle
  [s c request]
  (let [[s _] (boundary/append! s c)
        evidence {:dao.nao.wgpu/device :device :dao.nao.wgpu/epoch 1
                  :dao.nao.wgpu/request [request 0] :dao.nao.wgpu/sequence [request 0]}]
    (reduce (fn [s kind]
              (first (boundary/event s (assoc evidence :dao.nao.wgpu/event kind))))
            s [:dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/completed])))


(deftest plane-upload-and-integer-consumer
  (doseq [storage [:nv12 :p010]]
    (let [dimension [2 2]
          plane (fn [role request]
                  (command/plane-resource (assoc (envelope role request) :dao.nao.wgpu/lease :frame)
                                          {:storage storage :extent dimension :role role
                                           :stride 4 :data "AAAAAAAAAAA="}))
          provider (fn [role] (select-keys (command/plane-layout storage dimension role) [:format :extent]))
          luma (plane :luma 1)
          chroma (plane :chroma 2)
          wgsl (shader/sdr-wgsl storage descriptor)
          bindings (shader/bindings storage :compute false)
          program (assoc (dissoc (envelope :convert 3) :dao.nao.wgpu/next-revision)
                         :dao.nao.wgpu/op :dao.nao.wgpu/program
                         :dao.nao.wgpu/wgsl wgsl :dao.nao.wgpu/digest (jing/blake3 wgsl)
                         :dao.nao.wgpu/bindings bindings :dao.nao.wgpu/vertex [])
          output (assoc (envelope :rgb 4) :dao.nao.wgpu/op :dao.nao.wgpu/resource
                        :dao.nao.wgpu/action :put :dao.nao.wgpu/kind :texture
                        :dao.nao.wgpu/format :rgba8unorm :dao.nao.wgpu/extent [2 2 1]
                        :dao.nao.wgpu/usage #{:storage-binding})
          pass {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 1
                :dao.nao.wgpu/request [5 0]
                :dao.nao.wgpu/steps
                [{:kind :compute
                  :ops [{:program :convert :entry "compute_main" :dispatch [1 1 1]
                         :bind {[0 0] {:resource :luma :generation 1 :revision [1 0]}
                                [0 1] {:resource :chroma :generation 2 :revision [1 0]}
                                [0 3] {:resource :rgb :generation 3
                                       :dao.nao.wgpu/expected-revision [1 0]
                                       :dao.nao.wgpu/next-revision [2 0]}}}]}]}
          ready (-> (boundary/open :device 1 {:imports {:frame {:valid? true :bytes [65536 0]
                                                                :planes {:luma (provider :luma)
                                                                         :chroma (provider :chroma)}}}})
                    (settle luma 1) (settle chroma 2) (settle program 3) (settle output 4))
          [pending result] (boundary/append! ready pass)]
      (is (command/valid? luma))
      (is (command/valid? chroma))
      (is (= {:bytes-per-row 4 :rows-per-image 1} (:dao.nao.wgpu/layout chroma)))
      (is (= (if (= storage :p010) :uint :float) (get-in bindings [1 3 :sample])))
      (is (= #{[1 1] [1 2]} (get-in ready [:leases :frame :backings])))
      (is (= [:dispatch] (mapv :effect (:effects result))))
      (is (every? (get-in pending [:pending [5 0] :pins]) [[1 1] [1 2] [1 3]])))))


(deftest shader-stage-bindings
  (is (= [[[0 0] :texture #{:fragment} {:sample :float :dim :2d}]
          [[0 1] :texture #{:fragment} {:sample :float :dim :2d}]
          [[0 2] :texture #{:fragment} {:sample :float :dim :2d}]]
         (shader/bindings :nv12 :fragment true)))
  (is (thrown? #?(:cljd Object :cljs cljs.core.ExceptionInfo :default Exception)
        (shader/sdr-wgsl :p010 (assoc descriptor :transfer :pq)))))


(defn- make-lease
  [overrides]
  (merge {:lease :lease/video-1
          :sample-key [:stream/camera 9 180180]
          :color-facts {:primaries :bt709
                        :matrix :bt709
                        :transfer :sdr
                        :range :limited
                        :chroma-siting :left
                        :alpha :opaque
                        :pixel-format :nv12}
          :completed-steps #{}}
         overrides))


(deftest remaining-steps-emission-parity
  (testing "native NV12, P010, and R8-RG8 SDR planes emit full remaining steps and matching WGSL"
    (doseq [fmt [:nv12 :p010 :r8-rg8]
            alpha [:opaque :straight]]
      (let [lease (make-lease {:color-facts {:primaries :bt709 :matrix :bt709 :transfer :sdr
                                             :range :limited :chroma-siting :left
                                             :alpha alpha :pixel-format fmt}
                               :completed-steps #{}})
            plan (media/plan-conversion lease {:stage :compute})
            expected-steps (if (= :straight alpha)
                             [:range-expand :chroma-reconstruct :matrix-convert :transfer-decode
                              :luminance-normalize :primary-convert :premultiply]
                             [:range-expand :chroma-reconstruct :matrix-convert :transfer-decode
                              :luminance-normalize :primary-convert])
            expected-storage (if (= :p010 fmt) :p010 :nv12)]
        (is (= :ok (:status plan)))
        (is (= expected-steps (:remaining-steps plan)))
        (is (= expected-steps (mapv :op (:operations plan))))
        (is (= expected-storage (get-in plan [:shader :storage])))
        (is (= (shader/sdr-wgsl expected-storage (:color-facts plan))
               (get-in plan [:shader :wgsl])))
        (is (= (shader/bindings expected-storage :compute (= :straight alpha))
               (get-in plan [:shader :bindings]))))))

  (testing "provider completed-steps prevent double-applying YUV->RGB matrix or transfer decode"
    ;; Shorthand aliases #{:chroma-upsample :matrix} -> never re-emits chroma or matrix.
    (let [plan (media/plan-conversion (make-lease {:completed-steps #{:chroma-upsample :matrix}}))]
      (is (= :ok (:status plan)))
      (is (= [:transfer-decode :luminance-normalize :primary-convert]
             (:remaining-steps plan)))
      (is (not-any? #{:range-expand :chroma-reconstruct :matrix-convert}
                    (:remaining-steps plan)))
      (is (nil? (:shader plan))))

    ;; Shorthand #{:chroma-upsample :matrix :transfer} -> never re-emits matrix OR transfer-decode.
    (let [plan (media/plan-conversion (make-lease {:completed-steps #{:chroma-upsample :matrix :transfer}}))]
      (is (= :ok (:status plan)))
      (is (= [:luminance-normalize :primary-convert]
             (:remaining-steps plan)))
      (is (not-any? #{:matrix-convert :transfer-decode} (:remaining-steps plan))))

    ;; P3 variants.edn external import cases:
    ;; 1. rgb-linear16f (straight alpha) -> only [:premultiply]
    (let [plan (media/plan-conversion
                 {:lease :lease/ext-1
                  :color-facts {:primaries :bt709 :transfer :linear :alpha :straight
                                :pixel-format :rgba16float}
                  :completed-steps [:range-expand :chroma-reconstruct :matrix-convert
                                    :transfer-decode :luminance-normalize :primary-convert]})]
      (is (= :ok (:status plan)))
      (is (= [:premultiply] (:remaining-steps plan))))

    ;; 2. rgb-linear16f-premultiplied -> [] (zero remaining steps)
    (let [plan (media/plan-conversion
                 {:lease :lease/ext-2
                  :color-facts {:primaries :bt709 :transfer :linear :alpha :premultiplied
                                :premultiplied-in :linear-domain :pixel-format :rgba16float}
                  :completed-steps [:range-expand :chroma-reconstruct :matrix-convert
                                    :transfer-decode :luminance-normalize :primary-convert
                                    :premultiply]})]
      (is (= :ok (:status plan)))
      (is (= [] (:remaining-steps plan)))
      (is (= [] (:operations plan))))

    ;; 3. rgb-pq16f (Tier 2 pre-tone-map) -> [:transfer-decode :luminance-normalize :primary-convert :premultiply]
    (let [plan (media/plan-conversion
                 {:lease :lease/ext-3
                  :color-facts {:primaries :bt2020 :matrix :bt2020 :transfer :pq :range :full
                                :alpha :straight :pixel-format :rgba16float}
                  :completed-steps [:range-expand :chroma-reconstruct :matrix-convert]})]
      (is (= :ok (:status plan)))
      (is (= :tier-2 (:hdr-tier plan)))
      (is (= [:transfer-decode :luminance-normalize :primary-convert :premultiply]
             (:remaining-steps plan))))

    ;; 4. rgb-srgb8 (provider re-encoded sRGB8, straight alpha) -> [:transfer-decode :premultiply]
    (let [plan (media/plan-conversion
                 {:lease :lease/ext-4
                  :color-facts {:primaries :bt709 :transfer :srgb :range :full :alpha :straight
                                :pixel-format :rgba8unorm}
                  :completed-steps [:range-expand :chroma-reconstruct :matrix-convert
                                    :transfer-decode :luminance-normalize :primary-convert
                                    :encode-srgb]})]
      (is (= :ok (:status plan)))
      (is (= [:transfer-decode :premultiply] (:remaining-steps plan))))

    ;; 5. rgb-srgb8-premultiplied (premultiplied in encoded domain) -> [:unpremultiply :transfer-decode :premultiply]
    (let [plan (media/plan-conversion
                 {:lease :lease/ext-5
                  :color-facts {:primaries :bt709 :transfer :srgb :range :full
                                :alpha :premultiplied :premultiplied-in :encoded-domain
                                :pixel-format :rgba8unorm}
                  :completed-steps [:range-expand :chroma-reconstruct :matrix-convert
                                    :transfer-decode :luminance-normalize :primary-convert
                                    :encode-srgb :premultiply]})]
      (is (= :ok (:status plan)))
      (is (= [:unpremultiply :transfer-decode :premultiply] (:remaining-steps plan))))

    ;; 6. PQ source re-encoded by provider to sRGB -> decodes using delivered :srgb transfer, NOT source :pq.
    (let [plan (media/plan-conversion
                 {:lease :lease/ext-6
                  :color-facts {:primaries :bt2020 :matrix :bt2020 :transfer :pq :range :full
                                :alpha :opaque :pixel-format :rgba8unorm
                                :delivered-space :srgb :delivered-transfer :srgb}
                  :completed-steps [:range-expand :chroma-reconstruct :matrix-convert
                                    :transfer-decode :luminance-normalize :primary-convert
                                    :encode-srgb]})
          plan-implicit (media/plan-conversion
                          {:lease :lease/ext-7
                           :color-facts {:primaries :bt2020 :matrix :bt2020 :transfer :pq :range :full
                                         :alpha :straight :pixel-format :rgba8unorm}
                           :completed-steps [:range-expand :chroma-reconstruct :matrix-convert
                                             :transfer-decode :luminance-normalize :primary-convert
                                             :encode-srgb]})]
      (is (= :ok (:status plan)))
      (is (= [:transfer-decode] (:remaining-steps plan)))
      (is (= [{:op :transfer-decode :transfer :srgb}] (:operations plan)))
      (is (= :ok (:status plan-implicit)))
      (is (= [:transfer-decode :premultiply] (:remaining-steps plan-implicit)))
      (is (= [{:op :transfer-decode :transfer :srgb}
              {:op :premultiply :domain :linear}]
             (:operations plan-implicit))))))


(deftest conversion-fail-closed-refusals
  (testing "unknown conversion ownership fails closed"
    (is (= :unknown-conversion-ownership
           (:reason (media/plan-conversion (dissoc (make-lease {}) :completed-steps)))))
    (is (= :unknown-conversion-ownership
           (:reason (media/plan-conversion (make-lease {:ownership :unknown})))))
    (is (= :unknown-conversion-ownership
           (:reason (media/plan-conversion (make-lease {:ownership :bogus})))))
    (is (= :unknown-conversion-ownership
           (:reason (media/plan-conversion (make-lease {:ownership nil})))))
    (is (= :unknown-conversion-ownership
           (:reason (media/plan-conversion (make-lease {:completed-steps #{:bogus-step}})))))
    ;; Contradictory order: claiming [:matrix] without :chroma-upsample on subsampled YUV.
    (is (= :unknown-conversion-ownership
           (:reason (media/plan-conversion (make-lease {:completed-steps [:matrix]})))))
    ;; Contradictory order: claiming transfer-decode done without matrix-convert on NV12.
    (is (= :unknown-conversion-ownership
           (:reason (media/plan-conversion (make-lease {:completed-steps #{:transfer-decode}})))))
    ;; Delivered linear space contradicts un-converted YUV.
    (is (= :unknown-conversion-ownership
           (:reason (media/plan-conversion
                      (make-lease {:color-facts {:primaries :bt709 :matrix :bt709 :transfer :sdr
                                                 :range :limited :chroma-siting :left
                                                 :pixel-format :nv12 :delivered-space :linear-bt709}
                                   :completed-steps #{}})))))
    ;; Delivered linear transfer without completed :transfer-decode must fail closed (prevent double conversion).
    (is (= :unknown-conversion-ownership
           (:reason (media/plan-conversion
                      (make-lease {:color-facts {:primaries :bt709 :matrix :bt709 :transfer :sdr
                                                 :range :limited :chroma-siting :left
                                                 :pixel-format :nv12 :delivered-transfer :linear}
                                   :completed-steps [:chroma-upsample :matrix]})))))
    ;; Contradictory :delivered-space :srgb with :delivered-transfer :pq (PQ source) must fail closed.
    (is (= :unknown-conversion-ownership
           (:reason (media/plan-conversion
                      (make-lease {:color-facts {:primaries :bt2020 :matrix :bt2020 :transfer :pq
                                                 :range :limited :chroma-siting :left
                                                 :pixel-format :p010
                                                 :delivered-space :srgb :delivered-transfer :pq}
                                   :completed-steps [:chroma-upsample :matrix]})))))
    ;; Out-of-order sequential :completed-steps must fail closed before set conversion.
    (is (= :unknown-conversion-ownership
           (:reason (media/plan-conversion
                      (make-lease {:completed-steps [:transfer :matrix :chroma-upsample]}))))))

  (testing "missing or invalid color-space facts fail closed"
    (is (= :invalid-color-facts
           (:reason (media/plan-conversion (make-lease {:color-facts :not-a-map})))))
    (is (= :invalid-color-facts
           (:reason (media/plan-conversion (make-lease {:color-facts {:primaries :bt709}})))))
    (is (= :invalid-color-facts
           (:reason (media/plan-conversion (make-lease {:color-facts {:primaries :bt709 :transfer :sdr
                                                                      :range :limited :pixel-format :nv12}})))))
    (is (= :invalid-color-facts
           (:reason (media/plan-conversion (make-lease {:color-facts {:primaries :unknown :transfer :sdr
                                                                      :range :limited :chroma-siting :left
                                                                      :pixel-format :nv12}})))))
    (is (= :invalid-color-facts
           (:reason (media/plan-conversion (make-lease {:color-facts {:primaries :bt709 :transfer :sdr
                                                                      :range :limited :chroma-siting :left
                                                                      :pixel-format :nv12
                                                                      :delivered-space :bogus-space}}))))))

  (testing "D5: Tier 3 HDR requests are refused with :tier3-hdr-blocked"
    (doseq [bad [(make-lease {:hdr-tier :tier-3})
                 (make-lease {:hdr-tier :tier-2 :tier 3})
                 (make-lease {:tone-map :aces})
                 (make-lease {:bloom 0.2})
                 (make-lease {:iterative-hdr true})
                 (make-lease {:completed-steps #{:tone-map}})]]
      (let [res (media/plan-conversion bad)]
        (is (= :refused (:status res)))
        (is (= :tier3-hdr-blocked (:reason res)))))
    ;; Tier 3 HDR declarations in plan-conversion options map must also be refused.
    (doseq [bad-opts [{:hdr-tier :tier-3}
                      {:tier 3}
                      {:tone-map :aces}
                      {:bloom 0.2}
                      {:requested-steps [:tone-map]}]]
      (let [res (media/plan-conversion (make-lease {}) bad-opts)]
        (is (= :refused (:status res)))
        (is (= :tier3-hdr-blocked (:reason res)))))))


(deftest cadence-with-conversion-and-delayed-video
  (testing "integrates unmodified dao.video lease directly with wgpu.media cadence and conversion"
    (let [pool (:pool (video/create-pool {:max-decoders 2 :max-queue 2 :max-leases 2
                                          :max-bytes 4096 :policy :drop-oldest}))
          enq (video/enqueue-frame pool {:descriptor {:stream :stream/camera :generation 9 :pts 180180
                                                      :extent [64 36] :primaries :bt709 :matrix :bt709
                                                      :transfer :sdr :range :limited :chroma-siting :left
                                                      :alpha :opaque :pixel-format :nv12}
                                         :completed-steps #{:chroma-upsample :matrix}
                                         :local-bytes "BYTES"
                                         :byte-size 1024
                                         :start-us 1000
                                         :end-us 34000})
          lease (:lease (video/acquire-lease (:pool enq) [:stream/camera 9 180180]
                                             {:now-us 1000 :ttl-us 33000}))
          sample {:address :sample/f0 :lease (:lease lease) :generation 9
                  :start-us [1000 0] :end-us [34000 0]}]
      ;; Unmodified dao.video lease (integer :expires-us) works directly with cadence & cadence-with-conversion.
      (is (integer? (:expires-us lease)))
      (let [cad-ok (media/cadence sample lease [16000 0])
            ok (media/cadence-with-conversion sample lease [16000 0])
            ok-int (media/cadence-with-conversion sample lease 16000)]
        (is (= :ok (:status cad-ok)))
        (is (= :ok (:status ok)))
        (is (= :ok (:status ok-int)))
        (is (= :sample/f0 (:sample ok)))
        (is (= [:transfer-decode :luminance-normalize :primary-convert]
               (:remaining-steps ok))))
      ;; Delayed video (predicted display time before sample start or after expiry) -> :unavailable-sample.
      (is (= :unavailable-sample
             (:reason (media/cadence-with-conversion sample lease [500 0]))))
      (is (= :unavailable-sample
             (:reason (media/cadence-with-conversion sample lease [35000 0])))))))


(deftest premultiplied-in-honored-across-all-branches
  (testing "Replay A: standard branch honors :premultiplied-in :encoded-domain with :unpremultiply and :premultiply"
    (let [plan (media/plan-conversion
                 {:lease :lease/premul-a
                  :color-facts {:primaries :bt709 :matrix :bt709 :transfer :srgb :range :full
                                :alpha :premultiplied :premultiplied-in :encoded-domain
                                :pixel-format :rgba8unorm}
                  :completed-steps [:range-expand :chroma-reconstruct :matrix-convert]})]
      (is (= :ok (:status plan)))
      (is (= [:unpremultiply :transfer-decode :luminance-normalize :primary-convert :premultiply]
             (:remaining-steps plan)))
      (is (= {:op :unpremultiply :domain :encoded-domain} (first (:operations plan))))
      (is (= {:op :premultiply :domain :linear} (last (:operations plan))))))

  (testing "Replay B: :alpha :premultiplied without :premultiplied-in fails closed"
    (let [ambiguous-srgb (media/plan-conversion
                           {:lease :lease/premul-b1
                            :color-facts {:primaries :bt709 :transfer :srgb :range :full
                                          :alpha :premultiplied :pixel-format :rgba8unorm}
                            :completed-steps [:range-expand :chroma-reconstruct :matrix-convert
                                              :transfer-decode :luminance-normalize :primary-convert
                                              :encode-srgb]})
          ambiguous-std (media/plan-conversion
                          {:lease :lease/premul-b2
                           :color-facts {:primaries :bt709 :transfer :srgb :range :full
                                         :alpha :premultiplied :pixel-format :rgba8unorm}
                           :completed-steps [:range-expand :chroma-reconstruct :matrix-convert]})
          explicit-linear (media/plan-conversion
                            {:lease :lease/premul-b3
                             :color-facts {:primaries :bt709 :transfer :srgb :range :full
                                           :alpha :premultiplied :premultiplied-in :linear-domain
                                           :pixel-format :rgba8unorm}
                             :completed-steps [:range-expand :chroma-reconstruct :matrix-convert
                                               :transfer-decode :luminance-normalize :primary-convert
                                               :encode-srgb]})
          bad-order (media/plan-conversion
                      {:lease :lease/premul-b4
                       :color-facts {:primaries :bt709 :transfer :srgb :range :full
                                     :alpha :premultiplied :premultiplied-in :encoded-domain
                                     :pixel-format :rgba8unorm}
                       :completed-steps [:range-expand :chroma-reconstruct :matrix-convert
                                         :transfer-decode]})
          pre-unpremul-ok (media/plan-conversion
                            {:lease :lease/premul-b5
                             :color-facts {:primaries :bt709 :transfer :srgb :range :full
                                           :alpha :premultiplied :premultiplied-in :encoded-domain
                                           :pixel-format :rgba8unorm}
                             :completed-steps [:range-expand :chroma-reconstruct :matrix-convert
                                               :unpremultiply :transfer-decode]})]
      (is (= :refused (:status ambiguous-srgb)))
      (is (= :invalid-color-facts (:reason ambiguous-srgb)))
      (is (= :premultiplied-in (:field ambiguous-srgb)))
      (is (= :refused (:status ambiguous-std)))
      (is (= :invalid-color-facts (:reason ambiguous-std)))
      (is (= :ok (:status explicit-linear)))
      (is (= [:transfer-decode] (:remaining-steps explicit-linear)))
      (is (= :refused (:status bad-order)))
      (is (= :unknown-conversion-ownership (:reason bad-order)))
      (is (= :ok (:status pre-unpremul-ok)))
      (is (= [:luminance-normalize :primary-convert :premultiply]
             (:remaining-steps pre-unpremul-ok))))

    (testing "re-encoded sRGB branch respects completed :unpremultiply after [:encode-srgb :premultiply]"
      (let [post-unpremul (media/plan-conversion
                            {:lease :lease/premul-post-unpremul
                             :color-facts {:primaries :bt709 :transfer :srgb :range :full
                                           :alpha :premultiplied :premultiplied-in :encoded-domain
                                           :pixel-format :rgba8unorm}
                             :completed-steps [:range-expand :chroma-reconstruct :matrix-convert
                                               :transfer-decode :luminance-normalize :primary-convert
                                               :encode-srgb :premultiply :unpremultiply]})
            pre-then-post (media/plan-conversion
                            {:lease :lease/premul-pre-and-post
                             :color-facts {:primaries :bt709 :transfer :srgb :range :full
                                           :alpha :premultiplied :premultiplied-in :encoded-domain
                                           :pixel-format :rgba8unorm}
                             :completed-steps [:range-expand :chroma-reconstruct :matrix-convert
                                               :unpremultiply :transfer-decode :luminance-normalize
                                               :primary-convert :encode-srgb :premultiply :unpremultiply]})
            pre-then-repremul (media/plan-conversion
                                {:lease :lease/premul-pre-then-repremul
                                 :color-facts {:primaries :bt709 :transfer :srgb :range :full
                                               :alpha :premultiplied :premultiplied-in :encoded-domain
                                               :pixel-format :rgba8unorm}
                                 :completed-steps [:range-expand :chroma-reconstruct :matrix-convert
                                                   :unpremultiply :transfer-decode :luminance-normalize
                                                   :primary-convert :encode-srgb :premultiply]})]
        (is (= :ok (:status post-unpremul)))
        (is (= [:transfer-decode :premultiply] (:remaining-steps post-unpremul)))
        (is (= [{:op :transfer-decode :transfer :srgb}
                {:op :premultiply :domain :linear}]
               (:operations post-unpremul)))
        (is (= :ok (:status pre-then-post)))
        (is (= [:transfer-decode :premultiply] (:remaining-steps pre-then-post)))
        (is (= :ok (:status pre-then-repremul)))
        (is (= [:unpremultiply :transfer-decode :premultiply]
               (:remaining-steps pre-then-repremul))))

      (testing "unordered :completed-steps set containing both :encode-srgb and :unpremultiply is refused as ambiguous"
        (let [unordered-short (media/plan-conversion
                                {:lease :lease/premul-ambiguous-short
                                 :color-facts {:primaries :bt709 :transfer :srgb :range :full
                                               :alpha :premultiplied :premultiplied-in :encoded-domain
                                               :pixel-format :rgba8unorm}
                                 :completed-steps #{:range-expand :chroma-reconstruct :matrix-convert
                                                    :encode-srgb :premultiply :unpremultiply}})
              unordered-full (media/plan-conversion
                               {:lease :lease/premul-ambiguous-full
                                :color-facts {:primaries :bt709 :transfer :srgb :range :full
                                              :alpha :premultiplied :premultiplied-in :encoded-domain
                                              :pixel-format :rgba8unorm}
                                :completed-steps #{:range-expand :chroma-reconstruct :matrix-convert
                                                   :transfer-decode :luminance-normalize :primary-convert
                                                   :encode-srgb :premultiply :unpremultiply}})
              pre-encode-seq (media/plan-conversion
                               {:lease :lease/premul-pre-seq
                                :color-facts {:primaries :bt709 :transfer :srgb :range :full
                                              :alpha :premultiplied :premultiplied-in :encoded-domain
                                              :pixel-format :rgba8unorm}
                                :completed-steps [:range-expand :chroma-reconstruct :matrix-convert
                                                  :unpremultiply :transfer-decode :luminance-normalize
                                                  :primary-convert :encode-srgb :premultiply]})
              post-encode-seq (media/plan-conversion
                                {:lease :lease/premul-post-seq
                                 :color-facts {:primaries :bt709 :transfer :srgb :range :full
                                               :alpha :premultiplied :premultiplied-in :encoded-domain
                                               :pixel-format :rgba8unorm}
                                 :completed-steps [:range-expand :chroma-reconstruct :matrix-convert
                                                   :transfer-decode :luminance-normalize :primary-convert
                                                   :encode-srgb :premultiply :unpremultiply]})]
          (is (= :refused (:status unordered-short)))
          (is (= :unknown-conversion-ownership (:reason unordered-short)))
          (is (= :refused (:status unordered-full)))
          (is (= :unknown-conversion-ownership (:reason unordered-full)))
          (is (= :ok (:status pre-encode-seq)))
          (is (= [:unpremultiply :transfer-decode :premultiply]
                 (:remaining-steps pre-encode-seq)))
          (is (= :ok (:status post-encode-seq)))
          (is (= [:transfer-decode :premultiply]
                 (:remaining-steps post-encode-seq))))))))


(deftest operations-and-shader-declared-as-explicit-alternatives
  (testing "native SDR plan declares :operations (linear working space) and :shader (display-encoded rgba8unorm) as mutually exclusive alternatives"
    (let [plan (media/plan-conversion (make-lease {}) {:stage :compute})]
      (is (= :ok (:status plan)))
      (is (true? (:alternative-paths? plan)))
      (is (= :linear-bt709-premultiplied (:operations-output-space plan)))
      (is (= :srgb-encoded-rgba8unorm (:shader-output-space plan)))
      (is (= :srgb-encoded-rgba8unorm (get-in plan [:shader :output-space])))
      (is (= :rgba8unorm (get-in plan [:shader :output-format])))
      (is (true? (get-in plan [:shader :replaces-operations?])))
      (is (= :linear-bt709-premultiplied (get-in plan [:execution-modes :operations :output-space])))
      (is (= #{:shader} (get-in plan [:execution-modes :operations :mutually-exclusive-with])))
      (is (= :srgb-encoded-rgba8unorm (get-in plan [:execution-modes :shader :output-space])))
      (is (= #{:operations} (get-in plan [:execution-modes :shader :mutually-exclusive-with])))))

  (testing "non-shader plan declares only :operations working-space execution mode"
    (let [plan (media/plan-conversion (make-lease {:completed-steps #{:chroma-upsample :matrix}}))]
      (is (= :ok (:status plan)))
      (is (false? (:alternative-paths? plan)))
      (is (= :linear-bt709-premultiplied (:operations-output-space plan)))
      (is (nil? (:shader-output-space plan)))
      (is (nil? (:shader plan)))
      (is (= #{} (get-in plan [:execution-modes :operations :mutually-exclusive-with])))
      (is (nil? (get-in plan [:execution-modes :shader]))))))
