(ns dao.postgraphics.binary
  "r4 §5 tightly packed LE wire values. Returned host bytes are frozen by callers.
   Floating conversion is exclusively the injected :f32-bits seam (§7.2)."
  (:refer-clojure :exclude [floats])
  (:require [dao.host.bytes :as bytes] [dao.host.text :as text] [dao.postgraphics.math :as math]))


(def max-id 9007199254740991)


(defn malformed!
  [message]
  (throw (ex-info message {:code -7})))


(defn check!
  [p message]
  (when-not p (malformed! message)))


(defn id?
  [x]
  (and (integer? x) (<= 1 x max-id)))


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


(defn i64
  [x]
  (check! (or (= -1 x) (= 0 x) (id? x)) "Resource/request ID out of domain")
  (if (= -1 x) (vec (repeat 8 255)) (uint 8 x)))


(defn i32
  [x]
  (check! (and (integer? x) (<= -2147483648 x 2147483647)) "i32 out of range")
  (u32 (mod x 4294967296)))


(defn f32
  [config x]
  (check! (fn? (:f32-bits config)) "Missing :f32-bits")
  (u32 (mod ((:f32-bits config) x) 4294967296)))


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
        (let [v (+ lo (* hi 4294967296))]
          (check! (or (and sentinel? (zero? v)) (id? v)) "ID out of domain") v))))


(defn read-i32
  [b o]
  (let [v (read-uint b o 4)] (if (>= v 2147483648) (- v 4294967296) v)))


(defn read-f32
  "IEEE single decode using arithmetic; no host floating-bit adapter required."
  [b o]
  (let [bits (read-uint b o 4) sign (if (>= bits 2147483648) -1.0 1.0)
        e (mod (quot bits 8388608) 256) m (mod bits 8388608)
        pow math/mpow]
    (cond (= e 255) (if (zero? m) (* sign ##Inf) ##NaN)
          (zero? e) (* sign (pow 2 -126) (/ m 8388608.0))
          :else (* sign (pow 2 (- e 127)) (+ 1.0 (/ m 8388608.0))))))


(defn- size!
  [b n]
  (check! (= n (bytes/length b)) "Wrong blob size"))


(defn- version!
  [b]
  (check! (= 1 (read-uint b 0 4)) "Unknown version"))


(defn encode-cfg
  [{:keys [kind color-format depth-attachment depth-state texture-sample-kind sample-count]
    :or {kind 0 color-format 0 depth-attachment 1 depth-state 0 texture-sample-kind 0 sample-count 1}}]
  (check! (contains? #{1 4} sample-count) "sample_count must be 1 or 4")
  ;; v8-2 §3.1: cfg byte 12 carries sample_count (0 encodes the default 1), so a
  ;; default cfg stays byte-identical to the pre-v8-2 sixteen-byte form.
  (let [b (frozen (concat (u32 1) (u32 kind) [color-format depth-attachment depth-state texture-sample-kind
                                              (if (= 1 sample-count) 0 sample-count) 0 0 0]))]
    b))


(defn decode-cfg
  [b]
  (size! b 16) (version! b)
  (let [k (read-uint b 4 4) c (bytes/get b 8) a (bytes/get b 9)
        d (bytes/get b 10) t (bytes/get b 11) sc (bytes/get b 12)]
    ;; v8-3 §4 / v5 §7.2: kinds 7 (shadow-casting mesh) and 8 (post) join the
    ;; legacy 0-6 domain. Their texture_sample_kind stays 0 because each bound
    ;; view carries its own color/depth sample type.
    (check! (and (<= 0 k 8) (contains? #{0 1 2 3 4 255} c) (<= a 1) (<= d 3) (<= t 1)
                 (or (<= k 6) (zero? t))
                 (or (= a 1) (zero? d)) (contains? #{0 4} sc)
                 (every? zero? (map #(bytes/get b %) (range 13 16)))) "Invalid cfg")
    {:version 1 :kind k :color-format c :depth-attachment a :depth-state d :texture-sample-kind t
     :sample-count (if (zero? sc) 1 sc)}))


(defn mixed-binding-kind?
  "True for cfg kinds whose texture bindings each declare their own
   color/depth sample type instead of the pipeline-wide texture_sample_kind
   (v5 §7.2: mixed PBR map/shadow bindings, and post input views)."
  [kind]
  (<= 7 kind))


;; v8-1 §2.1 block-compressed texture formats: wire codes 10..19 alongside the
;; uncompressed 1..5 rows. Mip chains arrive pre-encoded and frozen (KTX2/Basis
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
   :sampler [[:version 4 1] [:mag-filter 2 0] [:min-filter 2 0] [:mip-filter 2 0] [:address 2 0] [:reserved 2 0]]})


(defn encode-descriptor
  [kind values]
  (frozen (mapcat (fn [[k n default]]
                    (let [v (get values k default)]
                      (if (= n 8) (concat (u32 (first v)) (u32 (second v))) (uint n v))))
                  (get descriptor-layouts kind))))


(defn decode-descriptor
  [kind b]
  (let [layout (get descriptor-layouts kind)]
    (check! (seq layout) "Unknown descriptor") (size! b (reduce + (map second layout))) (version! b)
    (let [v (first (reduce (fn [[m o] [k n _]]
                             [(assoc m k (if (= n 8) [(read-uint b o 4) (read-uint b (+ o 4) 4)] (read-uint b o n))) (+ o n)]) [{} 0] layout))]
      (check! (case kind
                :context (and (zero? (:flags v)) (= [0 0] (:reserved v)))
                :texture (and (pos? (:width v)) (pos? (:height v))
                              (or (<= 1 (:format v) 5) (contains? format-code->compressed (:format v)))
                              (<= 0 (:usage v) 15) (pos? (:mip-count v)) (contains? #{1 4} (:sample-count v))
                              (or (= 1 (:sample-count v))
                                  (and (= 1 (:mip-count v))
                                       (<= 1 (:format v) 5)
                                       (odd? (quot (:usage v) 2)))))
                :view (and (pos? (:mip-count v)) (<= (:aspect v) 1) (zero? (:dimension v)))
                :sampler (and (every? #(<= 0 (% v) 1) [:mag-filter :min-filter :mip-filter]) (<= (:address v) 2) (zero? (:reserved v)))) "Invalid descriptor") v)))


(defn decode-capabilities
  [b]
  (size! b 37) (version! b)
  (merge {:version 1 :enabled-features [(read-uint b 4 4) (read-uint b 8 4)]
          :compression/features (compression-bits->features (read-uint b 4 4))
          :formats (into {} (for [i (range 1 6) :let [v (bytes/get b (+ 11 i))]]
                              (do (check! (<= v 7) "Unknown capability bits")
                                  [i {:renderable? (odd? v) :blendable? (odd? (quot v 2)) :filterable? (odd? (quot v 4))}])))}
         (into {} (map-indexed (fn [i k] [k (read-uint b (+ 17 (* i 4)) 4)])
                               [:min_uniform_buffer_offset_alignment :min_storage_buffer_offset_alignment :max_texture_dimension_2d :max_storage_buffer_binding_size :max_bind_groups]))))


;; Field types are shared by encoder and structural decoder; no native struct casts.
(def command-layouts
  {1 [:begin-pass [[:color-id :attachment] [:depth-id :attachment] [:color-load :u8] [:color-store :u8] [:depth-load :u8] [:depth-store :u8] [:clear-r :f32] [:clear-g :f32] [:clear-b :f32] [:clear-a :f32] [:clear-depth :f32]]]
   ;; v8-2 §3.1: multisampled begin-pass carrying the hardware MSAA resolve
   ;; attachment. :begin-pass keeps its exact pre-v8-2 byte layout.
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


(def widths {:attachment 8 :id 8 :u64 8 :u32 4 :i32 4 :f32 4 :u8 1})


(defn encode-commands
  [config req-id records]
  (check! (id? req-id) "Invalid request ID")
  (frozen (concat (u32 1) (i64 req-id)
                  (mapcat (fn [record]
                            (let [[op [_ fields]] (first (filter #(= (:op record) (first (second %))) command-layouts))]
                              (check! op "Unknown opcode")
                              (concat (u16 op)
                                      (mapcat (fn [[k t]]
                                                (let [v (get record k)]
                                                  (case t :f32 (f32 config v) :i32 (i32 v)
                                                        :attachment (i64 v) :id (do (check! (id? v) "Invalid resource ID") (i64 v))
                                                        :u64 (do (check! (and (integer? v) (<= 0 v max-id)) "Invalid offset") (uint 8 v))
                                                        (uint (widths t) v)))) fields)))) records))))


(defn decode-commands
  [b]
  (version! b)
  (let [req (read-id b 4 false)]
    (loop [o 12 in-pass? false out []]
      (if (= o (bytes/length b))
        (do (check! (not in-pass?) "Unclosed pass") {:version 1 :req/id req :records out})
        (let [code (read-uint b o 2) [op fields] (get command-layouts code)
              _ (check! op "Unknown opcode")
              [r end] (reduce (fn [[r p] [k t]]
                                [(assoc r k (case t :f32 (read-f32 b p) :i32 (read-i32 b p)
                                                  :attachment (read-id b p true) :id (read-id b p false)
                                                  :u64 (let [v (read-uint b p 8)] (check! (<= v max-id) "Offset out of domain") v)
                                                  (read-uint b p (widths t)))) (+ p (widths t))]) [{:op op} (+ o 2)] fields)]
          (check! (case op
                    (:begin-pass :begin-pass-msaa)
                    (and (not in-pass?) (not= [-1 -1] [(:color-id r) (:depth-id r)])
                         (or (= :begin-pass (:op r))
                             (and (pos? (:color-id r)) (pos? (:resolve-id r))))
                         (every? #(<= 0 (% r) 1) [:color-load :color-store :depth-load :depth-store]))
                    :end-pass in-pass?
                    :index (and in-pass? (<= (:fmt r) 1))
                    in-pass?) "Invalid pass grammar/enum")
          (recur end (case op (:begin-pass :begin-pass-msaa) true :end-pass false in-pass?) (conj out r)))))))


(defn clamp-scissor
  [[x y w h] width height]
  (let [x0 (max 0 (min width x)) y0 (max 0 (min height y))]
    [x0 y0 (max 0 (- (min width (+ x w)) x0)) (max 0 (- (min height (+ y h)) y0))]))


(defn decode-poll
  "Decode tightly packed poll facts, including strict UTF-8 error messages."
  [b]
  (loop [o 0 out []]
    (if (= o (bytes/length b)) out
        (let [k (read-uint b o 2) req (read-uint b (+ o 2) 8) epoch (read-uint b (+ o 10) 4)
              _ (check! (<= req max-id) "Poll request out of domain")
              [payload n] (case k
                            1 [{:event :wgpu/frame-presented} 14]
                            2 [{:event :wgpu/surface-reconfigured :surface-epoch (read-uint b (+ o 14) 4)
                                :width (read-uint b (+ o 18) 4) :height (read-uint b (+ o 22) 4) :surface-format (read-uint b (+ o 26) 1)} 27]
                            3 [{:event :wgpu/device-lost :reason (read-uint b (+ o 14) 4)} 18]
                            4 (let [n (read-uint b (+ o 18) 2)]
                                (check! (<= (+ o 20 n) (bytes/length b)) "Truncated message")
                                [{:event :wgpu/error :code (read-i32 b (+ o 14)) :message (text/utf8-decode b (+ o 20) n)} (+ 20 n)])
                            (malformed! "Unknown poll kind"))]
          (recur (+ o n) (conj out (assoc payload :req/id req :device-epoch epoch)))))))
