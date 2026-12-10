(ns dao.postgraphics.binary
  "r4 §5 & v10 §2.1 tightly packed LE wire values. Returned host bytes are frozen by callers.
   Floating conversion is exclusively the injected :f32-bits seam (§7.2)."
  (:refer-clojure :exclude [floats])
  (:require [dao.host.bytes :as bytes] [dao.host.text :as text] [dao.postgraphics.math :as math]))


(def max-id 9007199254740991)
(def ^:private two-pow-32 4294967296)
(def ^:private max-safe-hi 2097152) ; 2^21 -> 2^53 / 2^32

(declare read-uint)


(defn malformed!
  [message]
  (throw (ex-info message {:code -7})))


(defn check!
  [p message]
  (when-not p (malformed! message)))


(defn id?
  [x]
  (and (integer? x) (<= 1 x max-id)))


(defn profile-layout
  "Normalize a context profile keyword or numeric layout version to 1 or 2."
  [profile]
  (case profile
    (:layout-2 2) 2
    (:legacy-mock :native-layout-1 1 nil) 1
    (malformed! "Unknown context profile")))


(defn uint
  [n x]
  (check! (and (integer? x) (<= 0 x) (< x (math/mpow 256 n))) "Unsigned integer out of range")
  (loop [i n x x out []]
    (if (zero? i) out (recur (dec i) (quot x 256) (conj out (mod x 256))))))


(defn u16
  [x]
  (uint 2 x))


(defn u32
  [x]
  (uint 4 x))


(defn u64-pair
  "Encode a 64-bit unsigned integer given as either [lo-u32 hi-u32] or a safe integer."
  [x]
  (if (vector? x)
    (do (check! (= 2 (count x)) "u64 pair must have 2 elements")
        (concat (u32 (first x)) (u32 (second x))))
    (do (check! (and (integer? x) (<= 0 x max-id)) "u64 integer out of safe domain")
        (concat (u32 (mod x two-pow-32)) (u32 (quot x two-pow-32))))))


(defn read-u64-pair
  "Decode an unsigned 64-bit little-endian integer as [lo-u32 hi-u32]."
  [b offset]
  [(read-uint b offset 4) (read-uint b (+ offset 4) 4)])


(defn u64-pair->safe-int
  "Project a [lo-u32 hi-u32] pair into an IEEE-754 safe integer when <= 2^53 - 1, else nil."
  [[lo hi]]
  (when (< hi max-safe-hi)
    (+ lo (* hi two-pow-32))))


(defn i64
  [x]
  (check! (or (= -1 x) (= 0 x) (id? x)) "Resource/request ID out of domain")
  (if (= -1 x) (vec (repeat 8 255)) (uint 8 x)))


(defn i32
  [x]
  (check! (and (integer? x) (<= -2147483648 x 2147483647)) "i32 out of range")
  (u32 (mod x two-pow-32)))


(defn f32
  [config x]
  (check! (fn? (:f32-bits config)) "Missing :f32-bits")
  (u32 (mod ((:f32-bits config) x) two-pow-32)))


(defn f32s
  [config xs]
  (vec (mapcat #(f32 config %) xs)))


(defn frozen
  [xs]
  (bytes/from-vector (vec xs)))


(defn floats
  [config xs]
  (frozen (f32s config xs)))


(defn read-uint
  [b offset n]
  (check! (<= 0 offset (+ offset n) (bytes/length b)) "Truncated record")
  (reduce (fn [v i] (+ (* v 256) (bytes/get b (+ offset i)))) 0 (reverse (range n))))


(defn read-id
  [b offset sentinel?]
  (let [lo (read-uint b offset 4) hi (read-uint b (+ offset 4) 4)]
    (if (and sentinel? (= lo 4294967295 hi)) -1
        (let [v (+ lo (* hi two-pow-32))]
          (check! (or (and sentinel? (zero? v)) (id? v)) "ID out of domain") v))))


(defn read-i32
  [b o]
  (let [v (read-uint b o 4)] (if (>= v 2147483648) (- v two-pow-32) v)))


(defn read-f32
  "IEEE single decode using arithmetic; no host floating-bit adapter required."
  [b o]
  (let [bits (read-uint b o 4) sign (if (>= bits 2147483648) -1.0 1.0)
        e (mod (quot bits 8388608) 256) m (mod bits 8388608)
        pow math/mpow]
    (cond (= e 255) (if (zero? m) (* sign ##Inf) ##NaN)
          (zero? e) (* sign (pow 2 -126) (/ m 8388608.0))
          :else (* sign (pow 2 (- e 127)) (+ 1.0 (/ m 8388608.0))))))


(defn- finite-number?
  [x]
  (and (number? x) (not (NaN? x)) (not= x ##Inf) (not= x ##-Inf)))


(defn- size!
  [b n]
  (check! (= n (bytes/length b)) "Wrong blob size"))


(defn- version!
  [b]
  (check! (= 1 (read-uint b 0 4)) "Unknown version"))


(defn- encode-cfg-v1
  [{:keys [kind color-format depth-attachment depth-state texture-sample-kind sample-count]
    :or {kind 0 color-format 0 depth-attachment 1 depth-state 0 texture-sample-kind 0 sample-count 1}}
   profile]
  (if (= profile :native-layout-1)
    (do (check! (= 1 sample-count) "native layout-1 cfg requires sample_count 1")
        (check! (<= 0 kind 6) "native layout-1 cfg kind must be 0..6")
        (check! (contains? #{0 1 2 3 4 5 255} color-format) "Invalid color_format")
        (check! (and (<= 0 depth-attachment 1) (<= 0 depth-state 3)
                     (or (= depth-attachment 1) (zero? depth-state))
                     (<= 0 texture-sample-kind 1)) "Invalid native layout-1 cfg")
        (frozen (concat (u32 1) (u32 kind) [color-format depth-attachment depth-state texture-sample-kind 0 0 0 0])))
    (do (check! (contains? #{1 4} sample-count) "sample_count must be 1 or 4")
        ;; v8-2 §3.1: cfg byte 12 carries sample_count (0 encodes the default 1), so a
        ;; default cfg stays byte-identical to the pre-v8-2 sixteen-byte form.
        (frozen (concat (u32 1) (u32 kind) [color-format depth-attachment depth-state texture-sample-kind
                                            (if (= 1 sample-count) 0 sample-count) 0 0 0])))))


(defn- encode-cfg-v2
  [{:keys [kind color-format depth-attachment depth-state texture-sample-kind
           sample-count blend-mode stencil-mode wgsl]
    :or {kind 0 color-format 0 depth-attachment 1 depth-state 0 texture-sample-kind 0
         sample-count 1 blend-mode 0 stencil-mode 0 wgsl ""}}]
  (let [builtin? (<= 12 kind 23)
        wgsl-bytes (if (string? wgsl)
                     (text/utf8-encode wgsl)
                     (do (check! (some? wgsl) "Invalid wgsl") wgsl))
        wgsl-len (bytes/length wgsl-bytes)
        wgsl-vec (mapv #(bytes/get wgsl-bytes %) (range wgsl-len))]
    (check! (or (<= 0 kind 6) builtin?) "Invalid layout-2 pipeline kind")
    (check! (contains? #{0 1 2 3 4 7 8 255} color-format) "Invalid layout-2 color_format")
    (check! (<= 0 depth-attachment 2) "Invalid layout-2 depth_attachment")
    (check! (and (<= 0 depth-state 3) (or (pos? depth-attachment) (zero? depth-state)))
            "Invalid layout-2 depth_state")
    (check! (and (<= 0 texture-sample-kind 1) (or (not builtin?) (zero? texture-sample-kind)))
            "Invalid layout-2 texture_sample_kind")
    (check! (contains? #{1 4} sample-count) "sample_count must be 1 or 4")
    (check! (<= 0 blend-mode 9) "Invalid layout-2 blend_mode")
    (check! (or (zero? blend-mode)
                (and (not= color-format 255) (not (contains? #{6 16 18 19 20 21} kind))))
            "blend_mode not allowed on non-blending pipeline")
    (check! (<= 0 stencil-mode 3) "Invalid layout-2 stencil_mode")
    (check! (or (zero? stencil-mode) (= depth-attachment 2)) "stencil_mode requires depth_attachment 2")
    (check! (or (not= kind 16) (contains? #{2 3} stencil-mode)) "kind 16 requires stencil_mode 2 or 3")
    (when builtin?
      (check! (and (not= color-format 255) (zero? wgsl-len)) "Invalid layout-2 builtin pipeline")
      (when (<= 18 kind 21)
        (check! (and (zero? depth-attachment) (= 1 sample-count))
                "Post pipeline requires depth_attachment 0 and sample_count 1")))
    (frozen (concat (u32 2) (u32 kind)
                    [color-format depth-attachment depth-state texture-sample-kind]
                    (u32 sample-count)
                    [blend-mode stencil-mode 0 0 0 0 0 0]
                    (u32 wgsl-len)
                    (repeat 20 0)
                    wgsl-vec))))


(defn encode-cfg
  ([cfg] (encode-cfg cfg :legacy-mock))
  ([cfg profile]
   (if (= 2 (profile-layout profile))
     (encode-cfg-v2 cfg)
     (encode-cfg-v1 cfg (or profile :legacy-mock)))))


(defn- decode-cfg-v1
  [b profile]
  (size! b 16) (version! b)
  (let [k (read-uint b 4 4) c (bytes/get b 8) a (bytes/get b 9)
        d (bytes/get b 10) t (bytes/get b 11) sc (bytes/get b 12)]
    (if (= profile :native-layout-1)
      (do (check! (and (<= 0 k 6) (contains? #{0 1 2 3 4 5 255} c) (<= a 1) (<= d 3) (<= t 1)
                       (or (= a 1) (zero? d))
                       (every? zero? (map #(bytes/get b %) (range 12 16)))) "Invalid native layout-1 cfg")
          {:version 1 :kind k :color-format c :depth-attachment a :depth-state d
           :texture-sample-kind t :sample-count 1})
      (do
        ;; v8-3 §4 / v5 §7.2: kinds 7 (shadow-casting mesh) and 8 (post) join the
        ;; legacy 0-6 domain. Their texture_sample_kind stays 0 because each bound
        ;; view carries its own color/depth sample type.
        (check! (and (<= 0 k 8) (contains? #{0 1 2 3 4 255} c) (<= a 1) (<= d 3) (<= t 1)
                     (or (<= k 6) (zero? t))
                     (or (= a 1) (zero? d)) (contains? #{0 4} sc)
                     (every? zero? (map #(bytes/get b %) (range 13 16)))) "Invalid cfg")
        {:version 1 :kind k :color-format c :depth-attachment a :depth-state d :texture-sample-kind t
         :sample-count (if (zero? sc) 1 sc)}))))


(defn- decode-cfg-v2
  [b]
  (check! (<= 48 (bytes/length b)) "Short layout-2 cfg")
  (check! (= 2 (read-uint b 0 4)) "Expected layout-2 cfg version")
  (let [k (read-uint b 4 4) c (bytes/get b 8) a (bytes/get b 9)
        d (bytes/get b 10) t (bytes/get b 11) sc (read-uint b 12 4)
        bm (bytes/get b 16) sm (bytes/get b 17) wgsl-len (read-uint b 24 4)
        builtin? (<= 12 k 23)]
    (check! (= (- (bytes/length b) 48) wgsl-len) "wgsl_len mismatch")
    (check! (and (every? zero? (map #(bytes/get b %) (range 18 24)))
                 (every? zero? (map #(bytes/get b %) (range 28 48))))
            "Nonzero reserved layout-2 cfg bytes")
    (check! (and (or (<= 0 k 6) builtin?)
                 (contains? #{0 1 2 3 4 7 8 255} c)
                 (<= a 2) (<= d 3) (<= t 1)
                 (or (pos? a) (zero? d))
                 (contains? #{1 4} sc)
                 (<= bm 9) (<= sm 3)
                 (or (zero? sm) (= a 2))
                 (or (zero? bm) (and (not= c 255) (not (contains? #{6 16 18 19 20 21} k))))
                 (or (not builtin?)
                     (and (zero? wgsl-len) (not= c 255) (zero? t)
                          (or (not= k 16) (contains? #{2 3} sm))
                          (or (not (<= 18 k 21)) (and (zero? a) (= sc 1))))))
            "Invalid layout-2 cfg")
    {:version 2 :kind k :color-format c :depth-attachment a :depth-state d
     :texture-sample-kind t :sample-count sc :blend-mode bm :stencil-mode sm
     :wgsl-len wgsl-len :wgsl (if (pos? wgsl-len) (text/utf8-decode b 48 wgsl-len) "")}))


(defn decode-cfg
  ([b]
   (if (and (>= (bytes/length b) 4) (= 2 (read-uint b 0 4)))
     (decode-cfg-v2 b)
     (decode-cfg-v1 b :legacy-mock)))
  ([b profile]
   (if (= 2 (profile-layout profile))
     (decode-cfg-v2 b)
     (decode-cfg-v1 b profile))))


(defn mixed-binding-kind?
  "True for cfg kinds whose texture bindings each declare their own
   color/depth sample type instead of the pipeline-wide texture_sample_kind
   (v5 §7.2: mixed PBR map/shadow bindings, and post input views)."
  [kind]
  (<= 7 kind))


;; v8-1 §2.1 block-compressed texture formats: wire codes 10..19 alongside the
;; uncompressed 1..8 rows. Mip chains arrive pre-encoded and frozen (KTX2/Basis
;; transcoding upstream); V8 never compresses during frame lowering.
(def compressed-texture-formats
  {:bc7-rgba-unorm {:code 10 :block-w 4 :block-h 4 :bytes-per-block 16 :feature :texture-compression-bc}
   :bc7-rgba-srgb {:code 11 :block-w 4 :block-h 4 :bytes-per-block 16 :feature :texture-compression-bc}
   :bc5-rg-unorm {:code 12 :block-w 4 :block-h 4 :bytes-per-block 16 :feature :texture-compression-bc}
   :bc4-r-unorm {:code 13 :block-w 4 :block-h 4 :bytes-per-block 8 :feature :texture-compression-bc}
   :astc-4x4-unorm {:code 14 :block-w 4 :block-h 4 :bytes-per-block 16 :feature :texture-compression-astc}
   :astc-4x4-srgb {:code 15 :block-w 4 :block-h 4 :bytes-per-block 16 :feature :texture-compression-astc}
   :astc-6x6-unorm {:code 16 :block-w 6 :block-h 6 :bytes-per-block 16 :feature :texture-compression-astc}
   :astc-6x6-srgb {:code 17 :block-w 6 :block-h 6 :bytes-per-block 16 :feature :texture-compression-astc}
   :etc2-rgba8-unorm {:code 18 :block-w 4 :block-h 4 :bytes-per-block 16 :feature :texture-compression-etc2}
   :etc2-rgba8-srgb {:code 19 :block-w 4 :block-h 4 :bytes-per-block 16 :feature :texture-compression-etc2}})


(def format-code->compressed
  (into {} (map (fn [[format spec]] [(:code spec) (assoc spec :format format)]))
        compressed-texture-formats))


(defn compressed-format
  "Spec for a compressed texture format given as keyword or wire code, else nil."
  [fmt]
  (or (get compressed-texture-formats fmt) (get format-code->compressed fmt)))


(def compression-feature-bits
  "v8 §2.1 device feature bits carried in the enabled-features lo word."
  {:texture-compression-bc 1 :texture-compression-astc 2 :texture-compression-etc2 4})


(defn features->compression-bits
  [features]
  (reduce (fn [bits feature] (+ bits (get compression-feature-bits feature 0))) 0 (set features)))


(defn compression-bits->features
  [bits]
  (into #{} (filter (fn [feature] (odd? (quot bits (get compression-feature-bits feature))))
                    [:texture-compression-bc :texture-compression-astc :texture-compression-etc2])))


(defn capabilities-compression-features
  "Enabled compression feature set of a capabilities map: the explicit
   :compression/features set, else the enabled-features lo-word bits (v8 §2.2)."
  [caps]
  (if-let [fs (:compression/features caps)]
    (set fs)
    (when-let [bits (first (:enabled-features caps))]
      (compression-bits->features bits))))


(defn expected-mip-count
  "Pure integer 1 + floor(log2(max(width, height))): the full mip chain length
   for base dimensions. No host floating log."
  [width height]
  (check! (and (integer? width) (pos? width) (integer? height) (pos? height))
          "Texture dimensions must be positive integers")
  (loop [n (max width height) levels 1]
    (if (<= n 1) levels (recur (quot n 2) (inc levels)))))


(defn compressed-mip-byte-length
  "Byte length of one pre-encoded block-compressed mip level: ceiling block
   counts over the mip dimensions times the format's block size."
  [fmt width height mip]
  (let [spec (compressed-format fmt)]
    (check! spec "Unknown compressed texture format")
    (check! (and (integer? width) (pos? width) (integer? height) (pos? height)
                 (integer? mip) (<= 0 mip) (< mip (expected-mip-count width height)))
            "Invalid compressed mip dimensions or level")
    (let [[w h] (loop [i mip w width h height]
                  (if (zero? i)
                    [w h]
                    (recur (dec i) (max 1 (quot w 2)) (max 1 (quot h 2)))))
          block-w (:block-w spec) block-h (:block-h spec)]
      (* (quot (+ w block-w -1) block-w)
         (quot (+ h block-h -1) block-h)
         (:bytes-per-block spec)))))


(def descriptor-layouts
  {:context [[:version 4 1] [:flags 4 0] [:requested-features 8 [0 0]] [:reserved 8 [0 0]]]
   :texture [[:version 4 1] [:width 4 1] [:height 4 1] [:format 2 1] [:usage 2 6] [:mip-count 4 1] [:sample-count 4 1]]
   :view [[:version 4 1] [:base-mip 4 0] [:mip-count 4 1] [:aspect 2 0] [:dimension 2 0]]
   :sampler [[:version 4 1] [:mag-filter 2 0] [:min-filter 2 0] [:mip-filter 2 0] [:address 2 0] [:reserved 2 0]]
   :surface-window-v2 [[:version 4 2] [:platform 4 1] [:object 8 [0 0]] [:display 8 [0 0]] [:alpha-mode 4 0] [:surface-slot 4 0] [:reserved 8 [0 0]]]
   :surface-slot-v2 [[:version 4 2] [:surface-slot 4 0]]})


(defn- descriptor-layout-for
  [kind profile]
  (let [v2? (= 2 (profile-layout profile))]
    (case kind
      :context (if v2?
                 [[:version 4 2] [:flags 4 0] [:requested-features 8 [0 0]] [:texture-budget 8 [0 0]]]
                 (:context descriptor-layouts))
      :texture (if v2?
                 [[:version 4 2] [:width 4 1] [:height 4 1] [:format 2 1] [:usage 2 6] [:mip-count 4 1] [:sample-count 4 1]]
                 (:texture descriptor-layouts))
      (get descriptor-layouts kind))))


(defn encode-descriptor
  ([kind values] (encode-descriptor kind values :legacy-mock))
  ([kind values profile]
   (let [layout (descriptor-layout-for kind profile)]
     (check! (seq layout) "Unknown descriptor")
     (frozen (mapcat (fn [[k n default]]
                       (let [v (get values k default)]
                         (if (= n 8) (u64-pair v) (uint n v))))
                     layout)))))


(defn decode-descriptor
  ([kind b]
   (let [inferred-profile (if (and (contains? #{:context :texture} kind)
                                   (>= (bytes/length b) 4)
                                   (= 2 (read-uint b 0 4)))
                            :layout-2
                            :legacy-mock)]
     (decode-descriptor kind b inferred-profile)))
  ([kind b profile]
   (let [layout (descriptor-layout-for kind profile)
         v2? (= 2 (profile-layout profile))]
     (check! (seq layout) "Unknown descriptor")
     (size! b (reduce + (map second layout)))
     (let [expected-ver (if (or (contains? #{:surface-window-v2 :surface-slot-v2} kind)
                                (and v2? (contains? #{:context :texture} kind)))
                          2 1)
           ver (read-uint b 0 4)]
       (check! (= expected-ver ver) "Unknown version")
       (let [v (first (reduce (fn [[m o] [k n _]]
                                [(assoc m k (if (= n 8) (read-u64-pair b o) (read-uint b o n))) (+ o n)])
                              [{} 0] layout))]
         (check! (case kind
                   :context (if v2?
                              (and (zero? (:flags v))
                                   (zero? (second (:requested-features v)))
                                   (<= 0 (first (:requested-features v)) 7))
                              (and (zero? (:flags v)) (= [0 0] (:reserved v))))
                   :texture (let [w (:width v) h (:height v) fmt (:format v)
                                  raw-usage (:usage v) mips (:mip-count v) sc (:sample-count v)
                                  persistent? (and v2? (odd? (quot raw-usage 16)))
                                  bits (if persistent? (- raw-usage 16) raw-usage)
                                  max-mips (when (and (pos? w) (pos? h)) (expected-mip-count w h))]
                              (and (pos? w) (pos? h) (pos? mips) (<= mips max-mips)
                                   (<= 0 bits 15)
                                   (contains? #{1 4} sc)
                                   (if v2?
                                     (and (or (<= 1 fmt 8) (contains? format-code->compressed fmt))
                                          (or (= 1 sc)
                                              (and (= 1 mips) (not persistent?) (contains? #{2 6} bits)))
                                          (or (not persistent?)
                                              (and (= 1 sc) (= 1 mips) (odd? (quot bits 2)))))
                                     (if (= profile :native-layout-1)
                                       (and (<= 1 fmt 5) (= 1 sc) (<= 0 raw-usage 15))
                                       (and (or (<= 1 fmt 5) (contains? format-code->compressed fmt))
                                            (<= 0 raw-usage 15)
                                            (or (= 1 sc)
                                                (and (= 1 mips) (<= 1 fmt 5) (odd? (quot raw-usage 2)))))))))
                   :view (and (pos? (:mip-count v)) (<= (:aspect v) 1) (zero? (:dimension v)))
                   :sampler (and (every? #(<= 0 (% v) 1) [:mag-filter :min-filter :mip-filter])
                                 (<= (:address v) 2) (zero? (:reserved v)))
                   :surface-window-v2 (and (<= 1 (:platform v) 6)
                                           (not= [0 0] (:object v))
                                           (<= 0 (:alpha-mode v) 2)
                                           (= [0 0] (:reserved v)))
                   :surface-slot-v2 true)
                 "Invalid descriptor")
         (if (and v2? (= kind :context))
           (assoc v :texture-budget-safe (u64-pair->safe-int (:texture-budget v)))
           v))))))


(defn decode-capabilities
  [b]
  (check! (>= (bytes/length b) 4) "Truncated capabilities")
  (let [ver (read-uint b 0 4)]
    (check! (contains? #{1 2} ver) "Unknown version")
    (size! b (if (= 2 ver) 72 37))
    (let [base (merge {:version ver
                       :enabled-features [(read-uint b 4 4) (read-uint b 8 4)]
                       :compression/features (compression-bits->features (read-uint b 4 4))
                       :formats (into {} (for [i (range 1 6) :let [v (bytes/get b (+ 11 i))]]
                                           (do (check! (<= v 7) "Unknown capability bits")
                                               [i {:renderable? (odd? v) :blendable? (odd? (quot v 2)) :filterable? (odd? (quot v 4))}])))}
                      (into {} (map-indexed (fn [i k] [k (read-uint b (+ 17 (* i 4)) 4)])
                                            [:min_uniform_buffer_offset_alignment :min_storage_buffer_offset_alignment :max_texture_dimension_2d :max_storage_buffer_binding_size :max_bind_groups])))]
      (if (= 1 ver)
        base
        (let [budget-u64 (read-u64-pair b 56)
              residency-u64 (read-u64-pair b 64)]
          (assoc base
                 :format-capabilities
                 (into {} (for [code (range 1 20) :let [v (bytes/get b (+ 36 code))]]
                            (do (check! (<= v 7) "Unknown layout-2 format capability bits")
                                [code {:supported? (odd? v)
                                       :multisample-x4? (odd? (quot v 2))
                                       :multisample-resolve? (odd? (quot v 4))}])))
                 :texture-budget-u64 budget-u64
                 :texture-budget (u64-pair->safe-int budget-u64)
                 :texture-residency-u64 residency-u64
                 :texture-residency (u64-pair->safe-int residency-u64)))))))


;; Field types are shared by encoder and structural decoder; no native struct casts.
(def command-layouts
  {1 [:begin-pass [[:color-id :attachment] [:depth-id :attachment] [:color-load :u8] [:color-store :u8] [:depth-load :u8] [:depth-store :u8] [:clear-r :f32] [:clear-g :f32] [:clear-b :f32] [:clear-a :f32] [:clear-depth :f32]]]
   ;; v8-2 §3.1: multisampled begin-pass carrying the hardware MSAA resolve
   ;; attachment (legacy-mock only). :begin-pass keeps its exact pre-v8-2 byte layout.
   13 [:begin-pass-msaa [[:color-id :attachment] [:depth-id :attachment] [:resolve-id :attachment] [:color-load :u8] [:color-store :u8] [:depth-load :u8] [:depth-store :u8] [:clear-r :f32] [:clear-g :f32] [:clear-b :f32] [:clear-a :f32] [:clear-depth :f32]]]
   2 [:end-pass []]
   3 [:viewport (mapv #(vector % :f32) [:x :y :w :h :min-depth :max-depth])]
   4 [:scissor (mapv #(vector % :i32) [:x :y :w :h])]
   5 [:pipeline [[:pipeline-id :id]]]
   6 [:vertex [[:buffer-id :id] [:offset :u64]]]
   7 [:index [[:buffer-id :id] [:fmt :u8] [:offset :u64]]]
   8 [:uniforms [[:buffer-id :id] [:arena-offset :u32]]]
   9 [:texture [[:slot :u8] [:view-id :id] [:sampler-id :id]]]
   10 [:lights [[:buffer-id :id] [:offset :u32] [:count :u32]]]
   11 [:draw [[:vertex-count :u32] [:first-vertex :u32] [:instance-count :u32]]]
   12 [:draw-indexed [[:index-count :u32] [:first-index :u32] [:vertex-offset :i32] [:instance-count :u32]]]})


(def layout-2-command-layouts
  {0x15 [:copy-texture [[:src-id :id0] [:dst-id :id] [:x :u32] [:y :u32] [:w :u32] [:h :u32]]]
   0x16 [:resolve [[:view-id :id]]]
   0x17 [:revision [[:expected :id0] [:next :id]]]
   0x18 [:stencil-ref [[:ref :u8]]]
   0x19 [:push-viewport (mapv #(vector % :f32) [:x :y :w :h :min-depth :max-depth])]
   0x1a [:pop-viewport []]
   0x1b [:surface-slot [[:slot :u32]]]
   0x1c [:post-inputs [[:slot0 :id0] [:slot1 :id0] [:slot2 :id0] [:slot3 :id0] [:expected-revision :id0]]]
   0x1e [:check-revision [[:target-id :id] [:expected :id]]]})


(def widths {:attachment 8 :id 8 :id0 8 :u64 8 :u32 4 :i32 4 :f32 4 :u8 1})


(defn- encode-cascades
  [config record]
  (let [entries (:entries record)
        cnt (count entries)]
    (check! (<= 1 cnt 4) "Invalid cascade count")
    (loop [prev 0.0 xs entries]
      (when-let [{:keys [view-id split bias matrix]} (first xs)]
        (check! (id? view-id) "Invalid cascade view ID")
        (check! (and (finite-number? split) (> split prev)
                     (finite-number? bias) (>= bias 0.0)
                     (= 16 (count matrix)) (every? finite-number? matrix))
                "Invalid cascade split, bias, or matrix")
        (recur (double split) (rest xs))))
    (concat (u16 0x1d) (u32 cnt)
            (mapcat (fn [{:keys [view-id split bias matrix]}]
                      (concat (i64 view-id) (f32 config split) (f32 config bias) (f32s config matrix)))
                    entries)
            (repeat (* 80 (- 4 cnt)) 0))))


(defn- decode-cascades
  [b o]
  (check! (<= (+ o 326) (bytes/length b)) "Truncated cascades record")
  (let [cnt (read-uint b (+ o 2) 4)]
    (check! (<= 1 cnt 4) "Invalid cascade count")
    (let [entries (loop [i 0 prev 0.0 acc []]
                    (if (= i cnt)
                      acc
                      (let [base (+ o 6 (* i 80))
                            view-id (read-id b base false)
                            split (read-f32 b (+ base 8))
                            bias (read-f32 b (+ base 12))
                            matrix (mapv #(read-f32 b (+ base 16 (* % 4))) (range 16))]
                        (check! (and (finite-number? split) (> split prev)
                                     (finite-number? bias) (>= bias 0.0)
                                     (every? finite-number? matrix))
                                "Invalid cascade entry")
                        (recur (inc i) (double split)
                               (conj acc {:view-id view-id :split split :bias bias :matrix matrix})))))]
      (check! (every? zero? (map #(bytes/get b (+ o 6 (* cnt 80) %)) (range (* 80 (- 4 cnt)))))
              "Unused cascade entries must be zero")
      [{:op :cascades :entries entries} (+ o 326)])))


(defn- encode-record
  [config record layouts]
  (if (= :cascades (:op record))
    (do (check! (contains? layouts 0x15) "Cascades require layout-2")
        (encode-cascades config record))
    (let [[op [_ fields]] (first (filter #(= (:op record) (first (second %))) layouts))]
      (check! op "Unknown opcode")
      (concat (u16 op)
              (mapcat (fn [[k t]]
                        (let [v (get record k)]
                          (case t
                            :f32 (f32 config v)
                            :i32 (i32 v)
                            :attachment (i64 v)
                            :id (do (check! (id? v) "Invalid resource ID") (i64 v))
                            :id0 (do (check! (or (zero? v) (id? v)) "Invalid optional ID") (i64 v))
                            :u64 (do (check! (and (integer? v) (<= 0 v max-id)) "Invalid offset") (uint 8 v))
                            (uint (widths t) v))))
                      fields)))))


(defn encode-commands
  ([config req-id records] (encode-commands config req-id records :legacy-mock))
  ([config req-id records profile]
   (check! (id? req-id) "Invalid request ID")
   (let [ver (profile-layout profile)
         layouts (case profile
                   :native-layout-1 (dissoc command-layouts 13)
                   (:layout-2 2) (merge (dissoc command-layouts 13) layout-2-command-layouts)
                   command-layouts)]
     (frozen (concat (u32 ver) (i64 req-id)
                     (mapcat #(encode-record config % layouts) records))))))


(defn- decode-record-fields
  [b o op fields]
  (reduce (fn [[r p] [k t]]
            [(assoc r k (case t
                          :f32 (read-f32 b p)
                          :i32 (read-i32 b p)
                          :attachment (read-id b p true)
                          :id (read-id b p false)
                          :id0 (let [v (read-uint b p 8)]
                                 (check! (or (zero? v) (id? v)) "Optional ID out of domain") v)
                          :u64 (let [v (read-uint b p 8)] (check! (<= v max-id) "Offset out of domain") v)
                          (read-uint b p (widths t))))
             (+ p (widths t))])
          [{:op op} (+ o 2)] fields))


(defn decode-commands
  ([b]
   (let [inferred-profile (if (and (>= (bytes/length b) 4) (= 2 (read-uint b 0 4)))
                            :layout-2
                            :legacy-mock)]
     (decode-commands b inferred-profile)))
  ([b profile]
   (check! (>= (bytes/length b) 12) "Short frame header")
   (let [expected-ver (profile-layout profile)
         ver (read-uint b 0 4)
         _ (check! (= expected-ver ver) "Unknown version")
         req (read-id b 4 false)
         v2? (= 2 ver)
         layouts (case profile
                   :native-layout-1 (dissoc command-layouts 13)
                   (:layout-2 2) (merge (dissoc command-layouts 13) layout-2-command-layouts)
                   command-layouts)
         [start-o surface-slot]
         (if (and v2? (<= 14 (bytes/length b)) (= 0x1b (read-uint b 12 2)))
           (do (check! (<= 18 (bytes/length b)) "Truncated surface selector")
               [18 (read-uint b 14 4)])
           [12 0])]
     (loop [o start-o in-pass? false pass-body? false has-resolve? false has-revision? false vp-depth 0 out []]
       (if (= o (bytes/length b))
         (do (check! (not in-pass?) "Unclosed pass")
             (cond-> {:version ver :req/id req :records out}
               v2? (assoc :surface-slot surface-slot)))
         (let [code (read-uint b o 2)
               _ (check! (not= code 0x1b) "Surface selector only allowed at byte 12")
               [r end] (if (and v2? (= code 0x1d))
                         (decode-cascades b o)
                         (let [[op fields] (get layouts code)]
                           (check! op "Unknown opcode")
                           (decode-record-fields b o op fields)))
               op (:op r)]
           (check! (case op
                     (:begin-pass :begin-pass-msaa)
                     (and (not in-pass?) (not= [-1 -1] [(:color-id r) (:depth-id r)])
                          (or (= :begin-pass op)
                              (and (pos? (:color-id r)) (pos? (:resolve-id r))))
                          (every? #(<= 0 (% r) 1) [:color-load :color-store :depth-load :depth-store])
                          (every? #(finite-number? (% r)) [:clear-r :clear-g :clear-b :clear-a :clear-depth]))
                     :end-pass (and in-pass? (zero? vp-depth))
                     :copy-texture (not in-pass?)
                     :resolve (and in-pass? (not pass-body?) (not has-resolve?))
                     :revision (and in-pass? (not pass-body?) (not has-revision?))
                     :push-viewport (and in-pass? (> (:w r) 0.0) (> (:h r) 0.0)
                                         (every? #(finite-number? (% r)) [:x :y :w :h :min-depth :max-depth]))
                     :pop-viewport (and in-pass? (pos? vp-depth))
                     :viewport (and in-pass? (every? #(finite-number? (% r)) [:x :y :w :h :min-depth :max-depth]))
                     :index (and in-pass? (<= (:fmt r) 1))
                     :texture (and in-pass? (or (= profile :legacy-mock) (zero? (:slot r))))
                     in-pass?)
                   "Invalid pass grammar/enum")
           (let [next-in-pass? (case op (:begin-pass :begin-pass-msaa) true :end-pass false in-pass?)
                 next-body? (case op
                              (:begin-pass :begin-pass-msaa :end-pass :copy-texture) false
                              (:resolve :revision) pass-body?
                              true)
                 next-resolve? (case op
                                 (:begin-pass :begin-pass-msaa :end-pass) false
                                 :resolve true
                                 has-resolve?)
                 next-revision? (case op
                                  (:begin-pass :begin-pass-msaa :end-pass) false
                                  :revision true
                                  has-revision?)
                 next-vp (case op
                           :push-viewport (inc vp-depth)
                           :pop-viewport (dec vp-depth)
                           vp-depth)]
             (recur end next-in-pass? next-body? next-resolve? next-revision? next-vp (conj out r)))))))))


(defn clamp-scissor
  [[x y w h] width height]
  (let [x0 (max 0 (min width x)) y0 (max 0 (min height y))]
    [x0 y0 (max 0 (- (min width (+ x w)) x0)) (max 0 (- (min height (+ y h)) y0))]))


(defn decode-poll
  "Decode tightly packed poll facts, including strict UTF-8 error messages.
   1-arg defaults to layout 1 for legacy callers; 2-arg takes layout (1|2 or profile)."
  ([b] (decode-poll b 1))
  ([b layout]
   (let [v2? (= 2 (profile-layout layout))]
     (loop [o 0 out []]
       (if (= o (bytes/length b))
         out
         (let [k (read-uint b o 2)
               req (read-uint b (+ o 2) 8)
               epoch (read-uint b (+ o 10) 4)
               _ (check! (<= req max-id) "Poll request out of domain")
               [payload n]
               (case k
                 1 (if v2?
                     [{:event :wgpu/frame-presented
                       :surface-slot (read-uint b (+ o 14) 4)
                       :surface-epoch (read-uint b (+ o 18) 4)} 22]
                     [{:event :wgpu/frame-presented} 14])
                 2 (if v2?
                     [{:event :wgpu/surface-reconfigured
                       :surface-epoch (read-uint b (+ o 14) 4)
                       :width (read-uint b (+ o 18) 4)
                       :height (read-uint b (+ o 22) 4)
                       :surface-format (read-uint b (+ o 26) 1)
                       :surface-slot (read-uint b (+ o 27) 4)} 31]
                     [{:event :wgpu/surface-reconfigured
                       :surface-epoch (read-uint b (+ o 14) 4)
                       :width (read-uint b (+ o 18) 4)
                       :height (read-uint b (+ o 22) 4)
                       :surface-format (read-uint b (+ o 26) 1)} 27])
                 3 [{:event :wgpu/device-lost :reason (read-uint b (+ o 14) 4)} 18]
                 4 (let [n (read-uint b (+ o 18) 2)]
                     (check! (<= (+ o 20 n) (bytes/length b)) "Truncated message")
                     [{:event :wgpu/error
                       :code (read-i32 b (+ o 14))
                       :message (text/utf8-decode b (+ o 20) n)} (+ 20 n)])
                 5 (let [seq-u64 (read-u64-pair b (+ o 14))
                         status (read-uint b (+ o 22) 1)]
                     [{:event :wgpu/submission-completed
                       :submission-seq-u64 seq-u64
                       :submission-seq (u64-pair->safe-int seq-u64)
                       :status status} 23])
                 (malformed! "Unknown poll kind"))]
           (recur (+ o n) (conj out (assoc payload :req/id req :device-epoch epoch)))))))))
