(ns dao.postgraphics.binary-test
  (:require [clojure.test :refer [deftest is testing]]
            [dao.host.bytes :as bytes]
            [dao.host.text :as text]
            [dao.postgraphics.binary :as bin]
            #?(:jolt [jolt.scheme :as scheme]))
  #?(:cljd (:import ["dart:typed_data" ByteData])))


(defn- f32-bits
  [x]
  #?(:cljd (let [v (double x)]
             (if (.-isNaN v)
               0x7fc00000
               (let [bd (ByteData. 4)]
                 (.setFloat32 bd 0 v)
                 (.getUint32 bd 0))))
     :jolt ((scheme/eval-string "(lambda (x) (let ([v (inexact x)]) (if (flnan? v) #x7fc00000 (let ([b (make-bytevector 4)]) (bytevector-ieee-single-set! b 0 v (endianness little)) (bytevector-u32-ref b 0 (endianness little))))))") x)
     :clj (if (Double/isNaN (double x))
            0x7fc00000
            (Integer/toUnsignedLong (Float/floatToRawIntBits (float x))))
     :cljs (if (js/isNaN x)
             0x7fc00000
             (let [buf (js/ArrayBuffer. 4)
                   dv (js/DataView. buf)]
               (.setFloat32 dv 0 x true)
               (.getUint32 dv 0 true)))))


(def ^:private cfg {:f32-bits f32-bits})


(defn- bytes->vec
  [b]
  (mapv #(bytes/get b %) (range (bytes/length b))))


(deftest descriptors-across-profiles-test
  (testing "layout-1 vs layout-2 context descriptor (24B)"
    (let [b1 (bin/encode-descriptor :context {:requested-features [1 0]} :native-layout-1)
          b2 (bin/encode-descriptor :context {:requested-features [5 0] :texture-budget 1048576} :layout-2)]
      (is (= 24 (bytes/length b1)))
      (is (= 24 (bytes/length b2)))
      (is (= [1 0 0 0, 0 0 0 0, 1 0 0 0, 0 0 0 0, 0 0 0 0, 0 0 0 0] (bytes->vec b1)))
      (is (= [2 0 0 0, 0 0 0 0, 5 0 0 0, 0 0 0 0, 0 0 16 0, 0 0 0 0] (bytes->vec b2)))
      (is (= {:version 1 :flags 0 :requested-features [1 0] :reserved [0 0]}
             (bin/decode-descriptor :context b1 :native-layout-1)))
      (is (= {:version 2 :flags 0 :requested-features [5 0] :texture-budget [1048576 0] :texture-budget-safe 1048576}
             (bin/decode-descriptor :context b2 :layout-2)))
      ;; Unknown layout-2 feature bit (> 7) rejected
      (is (thrown-with-msg? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs cljs.core/ExceptionInfo) #"Invalid descriptor"
            (bin/decode-descriptor :context (bin/encode-descriptor :context {:requested-features [8 0]} :layout-2) :layout-2)))))

  (testing "layout-2 texture descriptor predicates (24B)"
    (let [msaa (bin/encode-descriptor :texture {:width 64 :height 64 :format 1 :usage 6 :mip-count 1 :sample-count 4} :layout-2)
          pers (bin/encode-descriptor :texture {:width 64 :height 64 :format 8 :usage 22 :mip-count 1 :sample-count 1} :layout-2)]
      (is (= 24 (bytes/length msaa)))
      (is (= 4 (:sample-count (bin/decode-descriptor :texture msaa :layout-2))))
      (is (= 22 (:usage (bin/decode-descriptor :texture pers :layout-2))))
      ;; Persistent + sample-count 4 rejected
      (is (thrown? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs cljs.core/ExceptionInfo)
            (bin/decode-descriptor :texture
                                   (bin/encode-descriptor :texture {:width 64 :height 64 :format 1 :usage 18 :mip-count 1 :sample-count 4} :layout-2)
                                   :layout-2)))
      ;; Native layout-1 rejects sample-count 4 and format > 5
      (is (thrown? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs cljs.core/ExceptionInfo)
            (bin/decode-descriptor :texture
                                   (bin/encode-descriptor :texture {:width 64 :height 64 :format 1 :usage 6 :mip-count 1 :sample-count 4} :native-layout-1)
                                   :native-layout-1)))))

  (testing "layout-2 surface window (40B) and slot control (8B) descriptors"
    (let [win (bin/encode-descriptor :surface-window-v2 {:platform 4 :object 12345 :display 67890 :alpha-mode 1 :surface-slot 3} :layout-2)
          slot (bin/encode-descriptor :surface-slot-v2 {:surface-slot 3} :layout-2)]
      (is (= 40 (bytes/length win)))
      (is (= 8 (bytes/length slot)))
      (is (= {:version 2 :platform 4 :object [12345 0] :display [67890 0] :alpha-mode 1 :surface-slot 3 :reserved [0 0]}
             (bin/decode-descriptor :surface-window-v2 win :layout-2)))
      (is (= {:version 2 :surface-slot 3}
             (bin/decode-descriptor :surface-slot-v2 slot :layout-2))))))


(deftest pipeline-cfg-profiles-test
  (testing "legacy-mock preserves byte-12 sample-count and kinds 7/8"
    (let [b (bin/encode-cfg {:kind 8 :color-format 1 :depth-attachment 0 :depth-state 0 :texture-sample-kind 0 :sample-count 4})]
      (is (= 16 (bytes/length b)))
      (is (= 4 (bytes/get b 12)))
      (is (= 4 (:sample-count (bin/decode-cfg b :legacy-mock))))
      ;; native-layout-1 rejects byte-12 nonzero and kind 8
      (is (thrown? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs cljs.core/ExceptionInfo) (bin/decode-cfg b :native-layout-1)))))

  (testing "layout-2 48B header + WGSL and builtin validation"
    (let [wgsl "@vertex fn vs_main() -> @builtin(position) vec4<f32> { return vec4<f32>(0.0); }"
          b-custom (bin/encode-cfg {:kind 0 :color-format 1 :depth-attachment 2 :depth-state 3
                                    :texture-sample-kind 0 :sample-count 4 :blend-mode 9 :stencil-mode 1
                                    :wgsl wgsl} :layout-2)
          b-stencil (bin/encode-cfg {:kind 16 :color-format 1 :depth-attachment 2 :depth-state 0
                                     :texture-sample-kind 0 :sample-count 1 :blend-mode 0 :stencil-mode 2} :layout-2)
          b-post (bin/encode-cfg {:kind 20 :color-format 3 :depth-attachment 0 :depth-state 0
                                  :texture-sample-kind 0 :sample-count 1 :blend-mode 0 :stencil-mode 0} :layout-2)]
      (is (= (+ 48 (count wgsl)) (bytes/length b-custom)))
      (is (= wgsl (:wgsl (bin/decode-cfg b-custom :layout-2))))
      (is (= 48 (bytes/length b-stencil)))
      (is (= 2 (:stencil-mode (bin/decode-cfg b-stencil :layout-2))))
      (is (= 20 (:kind (bin/decode-cfg b-post :layout-2))))
      ;; Depth format 5 rejected as color_format
      (is (thrown? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs cljs.core/ExceptionInfo)
            (bin/encode-cfg {:kind 0 :color-format 5 :depth-attachment 0} :layout-2)))
      ;; Non-blending builtin kind 16 rejects nonzero blend-mode
      (is (thrown? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs cljs.core/ExceptionInfo)
            (bin/encode-cfg {:kind 16 :color-format 1 :depth-attachment 2 :stencil-mode 2 :blend-mode 1} :layout-2)))
      ;; Stencil mode requires depth_attachment 2
      (is (thrown? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs cljs.core/ExceptionInfo)
            (bin/encode-cfg {:kind 0 :color-format 1 :depth-attachment 1 :stencil-mode 1} :layout-2)))
      ;; Post pipeline rejects sample-count 4
      (is (thrown? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs cljs.core/ExceptionInfo)
            (bin/encode-cfg {:kind 18 :color-format 3 :depth-attachment 0 :sample-count 4} :layout-2))))))


(deftest capabilities-layout-1-and-2-test
  (let [base (vec (concat (bin/u32 1) (bin/u32 5) (bin/u32 0)
                          [7 7 7 1 1]
                          (bin/u32 256) (bin/u32 256) (bin/u32 8192) (bin/u32 134217728) (bin/u32 4)))
        c1 (bin/decode-capabilities (bin/frozen base))
        b2 (bin/frozen (concat (bin/u32 2) (subvec base 4)
                               (repeat 19 7)
                               (bin/u64-pair 67108864)
                               (bin/u64-pair 1048576)))
        c2 (bin/decode-capabilities b2)]
    (is (= 1 (:version c1)))
    (is (= #{:texture-compression-bc :texture-compression-etc2} (:compression/features c1)))
    (is (= 2 (:version c2)))
    (is (= 19 (count (:format-capabilities c2))))
    (is (= {:supported? true :multisample-x4? true :multisample-resolve? true}
           (get-in c2 [:format-capabilities 1])))
    (is (= 67108864 (:texture-budget c2)))
    (is (= 1048576 (:texture-residency c2)))))


(deftest layout-2-commands-roundtrip-and-validation-test
  (let [ident [1.0 0.0 0.0 0.0, 0.0 1.0 0.0 0.0, 0.0 0.0 1.0 0.0, 0.0 0.0 0.0 1.0]
        recs [{:op :surface-slot :slot 2}
              {:op :copy-texture :src-id 0 :dst-id 10 :x 0 :y 0 :w 64 :h 64}
              {:op :begin-pass :color-id 11 :depth-id 12 :color-load 1 :color-store 0
               :depth-load 1 :depth-store 0 :clear-r 0.0 :clear-g 0.0 :clear-b 0.0 :clear-a 1.0 :clear-depth 1.0}
              {:op :resolve :view-id 13}
              {:op :revision :expected 0 :next 1}
              {:op :stencil-ref :ref 3}
              {:op :push-viewport :x 0.0 :y 0.0 :w 64.0 :h 64.0 :min-depth 0.0 :max-depth 1.0}
              {:op :check-revision :target-id 20 :expected 5}
              {:op :post-inputs :slot0 21 :slot1 22 :slot2 0 :slot3 0 :expected-revision 0}
              {:op :lights :buffer-id 25 :offset 128 :count 1}
              {:op :cascades :entries [{:view-id 30 :split 10.0 :bias 0.125 :matrix ident}
                                       {:view-id 31 :split 50.0 :bias 0.25 :matrix ident}]}
              {:op :pop-viewport}
              {:op :end-pass}]
        encoded (bin/encode-commands cfg 42 recs :layout-2)
        decoded (bin/decode-commands encoded :layout-2)]
    (is (= 2 (:version decoded)))
    (is (= 42 (:req/id decoded)))
    (is (= 2 (:surface-slot decoded)))
    (is (= (rest recs) (:records decoded)))
    ;; Unbalanced push-viewport rejected
    (is (thrown? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs cljs.core/ExceptionInfo)
          (bin/decode-commands
            (bin/encode-commands cfg 43
                                 [{:op :begin-pass :color-id 0 :depth-id -1 :color-load 1 :color-store 0
                                   :depth-load 0 :depth-store 1 :clear-r 0.0 :clear-g 0.0 :clear-b 0.0 :clear-a 1.0 :clear-depth 1.0}
                                  {:op :push-viewport :x 0.0 :y 0.0 :w 10.0 :h 10.0 :min-depth 0.0 :max-depth 1.0}
                                  {:op :end-pass}]
                                 :layout-2)
            :layout-2)))
    ;; native-layout-1 rejects opcode 13 (:begin-pass-msaa)
    (is (thrown? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs cljs.core/ExceptionInfo)
          (bin/encode-commands cfg 44
                               [{:op :begin-pass-msaa :color-id 1 :depth-id -1 :resolve-id 2
                                 :color-load 1 :color-store 0 :depth-load 0 :depth-store 1
                                 :clear-r 0.0 :clear-g 0.0 :clear-b 0.0 :clear-a 1.0 :clear-depth 1.0}
                                {:op :end-pass}]
                               :native-layout-1)))))


(deftest decode-poll-mixed-batch-and-truncation-test
  (let [err-msg "validation failed"
        err-bytes (text/utf8-encode err-msg)
        err-vec (mapv #(bytes/get err-bytes %) (range (bytes/length err-bytes)))
        rec-err (vec (concat (bin/u16 4) (bin/uint 8 0) (bin/u32 7) (bin/i32 -7) (bin/u16 (count err-vec)) err-vec))
        rec-comp (vec (concat (bin/u16 5) (bin/uint 8 101) (bin/u32 7) (bin/u64-pair 99) [0]))
        rec-reconf-v2 (vec (concat (bin/u16 2) (bin/uint 8 0) (bin/u32 7)
                                   (bin/u32 3) (bin/u32 800) (bin/u32 600) [2] (bin/u32 4)))
        rec-pres-v2 (vec (concat (bin/u16 1) (bin/uint 8 101) (bin/u32 7) (bin/u32 4) (bin/u32 3)))
        batch (bin/frozen (concat rec-err rec-comp rec-reconf-v2 rec-pres-v2))
        decoded (bin/decode-poll batch 2)]
    (is (= 23 (count rec-comp)))
    (is (= 31 (count rec-reconf-v2)))
    (is (= 22 (count rec-pres-v2)))
    (is (= [{:event :wgpu/error :req/id 0 :device-epoch 7 :code -7 :message err-msg}
            {:event :wgpu/submission-completed :req/id 101 :device-epoch 7
             :submission-seq-u64 [99 0] :submission-seq 99 :status 0}
            {:event :wgpu/surface-reconfigured :req/id 0 :device-epoch 7
             :surface-epoch 3 :width 800 :height 600 :surface-format 2 :surface-slot 4}
            {:event :wgpu/frame-presented :req/id 101 :device-epoch 7
             :surface-slot 4 :surface-epoch 3}]
           decoded))
    ;; Truncation at every non-boundary byte offset must fail cleanly with -7
    (let [valid-boundaries #{0 (count rec-err)
                             (+ (count rec-err) (count rec-comp))
                             (+ (count rec-err) (count rec-comp) (count rec-reconf-v2))
                             (bytes/length batch)}]
      (doseq [n (range (bytes/length batch))
              :when (not (contains? valid-boundaries n))]
        (let [prefix (bin/frozen (subvec (bytes->vec batch) 0 n))]
          (is (thrown? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs cljs.core/ExceptionInfo) (bin/decode-poll prefix 2))
              (str "Expected truncation failure at length " n)))))
    ;; 1-arg decode-poll preserves layout-1 behavior
    (let [pres-v1 (bin/frozen (concat (bin/u16 1) (bin/uint 8 5) (bin/u32 1)))]
      (is (= [{:event :wgpu/frame-presented :req/id 5 :device-epoch 1}]
             (bin/decode-poll pres-v1))))))
