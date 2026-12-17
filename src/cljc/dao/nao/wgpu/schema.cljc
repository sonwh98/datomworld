(ns dao.nao.wgpu.schema
  "NWGP v1 positional records and strict little-endian framing."
  (:require [dao.host.bytes :as bytes]
            [dao.host.text :as text]
            [dao.nao.wgpu.word :as word]
            #?(:jolt [jolt.scheme :as scheme]))
  #?(:cljd (:import ["dart:typed_data" ByteData Endian])))


(def version 1)
(def version-key :dao.nao.wgpu.stream/version)
(def header-size 40)
(def packet-max (* 64 1024 1024))
(def section-max (* 48 1024 1024))
(def blob-max (* 32 1024 1024))
(def wgsl-max (* 1024 1024))


(def enums
  "Wire enum values indexed by their encoded ordinal."
  (into {}
        [[:format [:rgba8unorm :bgra8unorm :rgba8unorm-srgb :bgra8unorm-srgb :rgba16float
                   :r8unorm :rg8unorm :r16uint :r32uint :depth24plus-stencil8 :depth32float
                   :bc1-rgba-unorm :bc3-rgba-unorm]]
         [:vertex-format [:float32 :float32x2 :float32x3 :float32x4 :uint32 :uint32x2
                          :uint32x4 :unorm8x4 :uint16x4 :sint32]]
         [:dimension [:2d :2d-array :cube :cube-array]]
         [:aspect [:all :depth-only :stencil-only]]
         [:address [:clamp-to-edge :repeat :mirror-repeat]]
         [:filter [:nearest :linear]]
         [:compare [:never :less :equal :less-equal :greater :not-equal :greater-equal :always]]
         [:binding [:uniform :storage :read-only-storage :sampler :texture :storage-texture :externalTexture]]
         [:sampler-kind [:filtering :non-filtering :comparison]]
         [:sample-type [:float :unfilterable-float :depth :sint :uint]]
         [:access [:write-only :read-only :read-write]]
         [:step-mode [:vertex :instance]]
         [:topology [:triangle-list :triangle-strip :line-list :line-strip :point-list]]
         [:index-format [:uint16 :uint32]]
         [:front [:ccw :cw]]
         [:cull [:none :front :back]]
         [:blend-op [:add :subtract :reverse-subtract :min :max]]
         [:factor [:zero :one :src :one-minus-src :src-alpha :one-minus-src-alpha :dst
                   :one-minus-dst :dst-alpha :one-minus-dst-alpha :src-alpha-saturated]]
         [:stencil-op [:keep :zero :replace :invert :increment-clamp :decrement-clamp
                       :increment-wrap :decrement-wrap]]
         [:load [:load :clear]]
         [:store [:store :discard]]
         [:alpha [:opaque :premultiplied]]
         [:transfer [:srgb :linear]]
         [:milestone [:none :browser-handoff :native-present-return :compositor-confirmed :displayed]]
         [:result [:success :failure]]
         [:reason [:invalid :unsupported :stale :capacity :timeout :outdated :lost
                   :validation :provider :internal :gap]]]))


(def masks
  {:buffer-use [:copy-src :copy-dst :index :vertex :uniform :storage :indirect :map-read]
   :texture-use [:copy-src :copy-dst :texture-binding :storage-binding :render-attachment]
   :visibility [:vertex :fragment :compute]
   :write-mask [:red :green :blue :alpha]
   :features [:bc :external-texture :float16-filterable :storage-read-write :prefix :blocking-drain :hdr]})


(defn bit-present?
  [mask index]
  (odd? (quot mask (bit-shift-left 1 index))))


(defn includes?
  [type mask value]
  (boolean (some (fn [[i k]] (and (= k value) (bit-present? mask i)))
                 (map-indexed vector (masks type)))))


(def ^:private extent [:u32 :u32 :u32])
(def ^:private image [:id :u32 :u32 :u32 :u32 :aspect])
(def ^:private layout [:u64 :u32 :u32])
(def ^:private entry [:id :text [:array [:text :f32] 65536]])
(def ^:private blend [:blend-op :factor :factor])
(def ^:private face [:compare :stencil-op :stencil-op :stencil-op])


(def ^:private depth
  (into [:format :bool :compare] (concat face face [:u32 :u32 :i32 :f32 :f32])))


(def ^:private target [:format :write-mask [:optional (into blend blend)]])
(def ^:private depth-attachment [:id :load :store :f32 :load :store :u32])


(def ^:private binding-layout
  [:u32 :visibility
   [:variant :binding {:uniform [:bool :u64] :storage [:bool :u64] :read-only-storage [:bool :u64]
                       :sampler [:sampler-kind] :texture [:sample-type :dimension :bool]
                       :storage-texture [:access :format :dimension] :externalTexture []}]])


(def ^:private resource
  [:u32
   [:variant :binding {:uniform [:id :u64 :u64] :storage [:id :u64 :u64] :read-only-storage [:id :u64 :u64]
                       :sampler [:id] :texture [:id] :storage-texture [:id] :externalTexture [:id]}]])


(def records
  {1 [:buffer [:id :u64 :buffer-use]]
   2 [:texture (into [:id] (concat extent [:u32 :samples :format :texture-use]))]
   3 [:view [:id :id :dimension :aspect :u32 :u32 :u32 :u32]]
   4 [:sampler [:id :address :address :address :filter :filter :filter :f32 :f32 [:optional :compare]]]
   5 [:shader-module [:id :digest :wgsl]]
   6 [:bind-group-layout [:id [:array binding-layout 32]]]
   7 [:pipeline-layout [:id [:array :id 4]]]
   8 [:vertex-layout [:id :u64 :step-mode [:array [:u32 :u64 :vertex-format] 16]]]
   9 [:bind-group [:id :id [:array resource 32]]]
   10 [:render-pipeline (into (into [:id :id :digest] entry) [[:array :id 8]
                                                              [:optional (conj entry [:array target 8])] :topology [:optional :index-format]
                                                              :front :cull [:optional depth] :samples :u32 :bool])]
   11 [:compute-pipeline (into [:id :id :digest] entry)]
   32 [:render-pass :render-pass]
   33 [:compute-pass [:pass-id]]
   64 [:write-buffer [:id :u64 :blob]]
   65 [:write-texture (into image (concat extent [:u32 :u32 :blob]))]
   66 [:copy-buffer [:id :u64 :id :u64 :u64]]
   67 [:copy-texture (into image (concat image extent))]
   68 [:begin-render-pass [:pass-id]]
   69 [:begin-compute-pass [:pass-id]]
   70 [:set-pipeline [:id]]
   71 [:set-bind-group [:u32 :id [:array :u32 32]]]
   72 [:set-vertex-buffer [:u32 :id :u64 :u64]]
   73 [:set-index-buffer [:id :index-format :u64 :u64]]
   74 [:set-stencil-reference [:u32]]
   75 [:set-viewport [:f32 :f32 :f32 :f32 :f32 :f32]]
   76 [:set-scissor [:u32 :u32 :u32 :u32]]
   77 [:draw [:u32 :u32 :u32 :u32]]
   78 [:draw-indexed [:u32 :u32 :u32 :i32 :u32]]
   79 [:end-pass []]
   80 [:submit []]
   81 [:present []]
   82 [:dispatch [:u32 :u32 :u32]]
   83 [:buffer-to-texture (into [:id] (concat layout image extent))]
   84 [:texture-to-buffer (into image (concat [:id] layout extent))]
   96 [:configure [:u32 :u32 :format :texture-use :alpha :transfer]]
   97 [:drain [:u32]]
   98 [:release [:id]]
   99 [:readback [:id :id :u32 :u32 :u32 :u32 :u32 :u32 :format :u32]]
   100 [:destroy [:id]]
   101 [:import [:id :id :id :u64 :u32 :u32 :format :digest]]
   102 [:attach-surface [:id]]
   103 [:detach []]
   128 [:ready [:u64 :features :milestone :u64 :u32 :u32 :u64 :u32 :u32 :u32 :u32]]
   129 [:acknowledged [:command-op :u64]]
   130 [:rejected [:command-op :reason]]
   131 [:acceptance-unknown [:command-op :reason]]
   132 [:wgpu/frame-submitted [:id]]
   133 [:presentation-outcome [:id :result :milestone [:optional :reason]]]
   134 [:completed-prefix [:id]]
   135 [:job-complete [:id]]
   136 [:drained []]
   137 [:lost [:reason]]
   138 [:readback-ready [:blob :u32 :u32 :format :u32]]
   139 [:readback-error [:reason]]
   140 [:diagnostic [:reason :text]]
   141 [:external-released [:id]]
   142 [:surface-ready [:milestone]]})


(def opcodes (into {} (map (fn [[code [op]]] [op code]) records)))


(defn- require!
  [condition message]
  (word/check! condition :invalid message))


(defn- octet?
  [n]
  (and (integer? n) (<= 0 n 255)))


(defn- align8
  [n]
  (* 8 (quot (+ n 7) 8)))


(defn- le
  [width n]
  (loop [left width n n out []]
    (if (zero? left) out
        (recur (dec left) (quot n 256) (conj out (mod n 256))))))


(defn- uint
  [b pos width]
  (reduce (fn [n i] (+ (* 256 n) (bytes/get b (+ pos i))))
          0 (range (dec width) -1 -1)))


(defn- finite?
  [x]
  (and (number? x) (<= (- 3.4028235677973366e38) x 3.4028235677973366e38)))


#?(:jolt
   (def ^:private ieee-single
     (scheme/eval-string
       "(lambda (x write?) (let ([b (make-bytevector 4)]) (if write? (begin (bytevector-ieee-single-set! b 0 (inexact x) (endianness little)) (bytevector-u32-ref b 0 (endianness little))) (begin (bytevector-u32-set! b 0 x (endianness little)) (bytevector-ieee-single-ref b 0 (endianness little))))))")))


(defn- float-word
  [x]
  (require! (finite? x) "Expected finite binary32")
  (let [n (if (zero? x) 0
              #?(:cljd (let [b (ByteData. 4)]
                         (.setFloat32 b 0 (double x) Endian/little)
                         (.getUint32 b 0 Endian/little))
                 :jolt (ieee-single x true)
                 :clj (Integer/toUnsignedLong (Float/floatToRawIntBits (.floatValue ^Number x)))
                 :cljs (let [b (js/DataView. (js/ArrayBuffer. 4))]
                         (.setFloat32 b 0 x true)
                         (.getUint32 b 0 true))))]
    (require! (< (mod n 2147483648) 2139095040) "Binary32 overflow")
    (if (= n 2147483648) 0 n)))


(defn- word-float
  [n]
  (require! (< (mod n 2147483648) 2139095040) "Nonfinite binary32")
  (if (= n 2147483648) 0.0
      #?(:cljd (let [b (ByteData. 4)]
                 (.setUint32 b 0 n Endian/little)
                 (.getFloat32 b 0 Endian/little))
         :jolt (ieee-single n false)
         :clj (double (Float/intBitsToFloat (unchecked-int n)))
         :cljs (let [b (js/DataView. (js/ArrayBuffer. 4))]
                 (.setUint32 b 0 n true)
                 (.getFloat32 b 0 true)))))


(defn utf8
  [s]
  (bytes/to-vector (text/utf8-encode s)))


(defn- enum-code
  [type value]
  (let [code (first (keep-indexed #(when (= %2 value) %1) (enums type)))]
    (require! (some? code) (str "Invalid " type))
    code))


(defn- valid-word?
  [type n]
  (and (word/u32? n)
       (cond
         (masks type) (< n (bit-shift-left 1 (count (masks type))))
         (= type :samples) (contains? #{1 4} n)
         (= type :pass-id) (pos? n)
         (= type :command-op) (and (< n 128) (contains? records n))
         :else true)))


(defn- read-bytes
  [{:keys [wire pos end] :as state} n]
  (require! (<= n (- end pos)) "Truncated record payload")
  [(bytes/to-vector (bytes/slice wire pos (+ pos n))) (update state :pos + n)])


(defn- read-number
  [{:keys [wire pos end] :as state} n]
  (require! (<= n (- end pos)) "Truncated record payload")
  [(uint wire pos n) (update state :pos + n)])


(defn- append-blob
  [state octets max-size]
  (let [n (count octets) offset (:blob-offset state) end (+ offset (align8 n))]
    (require! (and (<= 1 n max-size) (<= end section-max) (every? octet? octets))
              "Invalid blob length or bytes")
    [(into (le 4 offset) (le 4 n))
     (-> state (assoc :blob-offset end) (update :spans conj octets))]))


(defn- zero-padding!
  [wire from to]
  (require! (every? #(zero? (bytes/get wire %)) (range from to)) "Nonzero padding"))


(defn- read-blob
  [state max-size text?]
  (let [[offset state] (read-number state 4)
        [n {:keys [wire blob-start blob-offset total] :as state}] (read-number state 4)
        from (+ blob-start offset)
        end (+ from (align8 n))]
    (require! (and (= offset blob-offset) (<= 1 n max-size) (<= end total)) "Invalid blob span")
    (zero-padding! wire (+ from n) end)
    (let [data (bytes/slice wire from (+ from n))
          state (assoc state :blob-offset (+ offset (align8 n)))]
      (if text?
        (let [value (text/utf8-decode data)]
          (require! (not-any? #(zero? (bytes/get data %)) (range n)) "NUL in text")
          [value state])
        [[offset n] (update state :blobs conj (bytes/to-vector data))]))))


(declare write-field read-field write-fields read-fields)


(defn- write-fields
  [types values state]
  (require! (vector? values) "Expected positional fields")
  (let [variant? (and (vector? (peek types)) (= :variant (first (peek types))))
        prefix (- (count types) (if variant? 1 0))
        _ (require! (if variant? (< prefix (count values)) (= prefix (count values))) "Wrong record arity")
        values (if variant? (conj (subvec values 0 prefix) (subvec values prefix)) values)]
    (reduce (fn [[out state] [type value]]
              (let [[wire state] (write-field type value state)]
                [(into out wire) state]))
            [[] state] (map vector types values))))


(defn- read-fields
  [types state]
  (reduce (fn [[out state] type]
            (let [[value state] (read-field type state)]
              [(if (and (vector? type) (= :variant (first type))) (into out value) (conj out value)) state]))
          [[] state] types))


(defn- special?
  [type]
  (and (vector? type) (contains? #{:array :optional :variant} (first type))))


(defn- write-field
  [type value state]
  (cond
    (enums type) [(le 4 (enum-code type value)) state]
    (and (= :id type) (:dependency-digest state))
    (write-field :digest ((:dependency-digest state) value) state)
    (contains? #{:id :u64} type)
    (do (require! (and (word/pair? value) (or (= :u64 type) (not (word/zero? value)))) "Invalid u64 or null ID")
        [(into (le 4 (first value)) (le 4 (second value))) state])
    (= :bool type)
    (do (require! (or (true? value) (false? value)) "Expected boolean") [(le 4 (if value 1 0)) state])
    (= :f32 type) [(le 4 (float-word value)) state]
    (= :i32 type)
    (do (require! (and (integer? value) (<= -2147483648 value 2147483647)) "Invalid i32")
        [(le 4 (mod value word/base)) state])
    (= :digest type)
    (do (require! (and (vector? value) (= 32 (count value)) (every? octet? value)) "Invalid digest")
        [value state])
    (contains? #{:wgsl :text} type)
    (let [octets (utf8 value)
          limit (if (= type :wgsl) wgsl-max 4096)]
      (require! (and (<= 1 (count octets) limit) (not-any? zero? octets)) "Invalid text span")
      (if (:dependency-digest state)
        [(into (le 4 (count octets)) octets) state]
        (append-blob state octets limit)))
    (= :blob type)
    (let [{:keys [blobs blob-index blob-offset]} state
          data (get blobs blob-index)]
      (require! (and (vector? data) (= value [blob-offset (count data)])) "Invalid blob reference")
      (append-blob (update state :blob-index inc) data blob-max))
    (special? type)
    (let [[kind subtype cap] type]
      (case kind
        :optional (if (nil? value) [(le 4 0) state]
                      (let [[v s] (write-field subtype value state)] [(into (le 4 1) v) s]))
        :array (let [n (count value) elements (+ n (:elements state))]
                 (require! (and (vector? value) (<= n cap) (<= elements 262144)) "Array limit exceeded")
                 (reduce (fn [[out s] item]
                           (let [[v s] (write-field subtype item s)] [(into out v) s]))
                         [(le 4 n) (assoc state :elements elements)] value))
        :variant (do
                   (require! (and (vector? value) (contains? cap (first value))) "Invalid binding variant")
                   (write-fields (into [subtype] (get cap (first value))) value state))))
    (vector? type) (write-fields type value state)
    :else (do (require! (valid-word? type value) (str "Invalid " type)) [(le 4 value) state])))


(defn- min-size
  [type]
  (cond
    (contains? #{:id :u64 :text :wgsl :blob} type) 8
    (= type :digest) 32
    (special? type) 4
    (vector? type) (reduce + (map min-size type))
    :else 4))


(defn- read-field
  [type state]
  (cond
    (contains? #{:id :u64} type)
    (let [[lo state] (read-number state 4) [hi state] (read-number state 4)]
      (require! (or (= type :u64) (not (word/zero? [lo hi]))) "Null ID")
      [[lo hi] state])
    (= type :digest) (read-bytes state 32)
    (contains? #{:blob :text :wgsl} type)
    (read-blob state (case type :wgsl wgsl-max :text 4096 blob-max) (not= :blob type))
    (special? type)
    (let [[kind subtype cap] type]
      (case kind
        :optional (let [[present state] (read-number state 4)]
                    (case present 0 [nil state] 1 (read-field subtype state)
                          (require! false "Spare presence value")))
        :array (let [[n {:keys [pos end elements] :as state}] (read-number state 4)]
                 (require! (and (<= n cap) (<= n (quot (- end pos) (min-size subtype)))
                                (<= (+ elements n) 262144)) "Array limit exceeded")
                 (loop [i 0 out [] state (update state :elements + n)]
                   (if (= i n) [out state]
                       (let [[v s] (read-field subtype state)]
                         (recur (inc i) (conj out v) s)))))
        :variant (let [[tag state] (read-field subtype state)
                       [values state] (read-fields (get cap tag) state)]
                   [(into [tag] values) state])))
    (vector? type) (read-fields type state)
    :else
    (let [[n state] (read-number state 4)]
      [(cond
         (enums type) (or (get (enums type) n) (require! false (str "Spare " type " value")))
         (= type :f32) (word-float n)
         (= type :bool) (do (require! (<= n 1) "Spare boolean value") (= n 1))
         (= type :i32) (if (>= n 2147483648) (- n word/base) n)
         :else (do (require! (valid-word? type n) (str "Invalid " type)) n))
       state])))


(def ^:private color-body [:load :store [:f32 :f32 :f32 :f32]])


(defn- selector-fields
  [v]
  (case (first v)
    :surface (do (require! (= v [:surface]) "Invalid surface selector") [0])
    :view (do (require! (= 2 (count v)) "Invalid view selector") [1 (second v)])
    (require! false "Invalid selector")))


(defn- write-selector
  [v state]
  (let [fields (selector-fields v)]
    (write-fields (if (= 1 (count fields)) [:u32] [:u32 :id]) fields state)))


(defn- read-selector
  [state]
  (let [[tag state] (read-number state 4)]
    (case tag
      0 [[:surface] state]
      1 (let [[id state] (read-field :id state)] [[:view id] state])
      (require! false "Spare selector"))))


(defn- write-pass
  [[id colors depth :as fields] state]
  (require! (and (= 3 (count fields)) (vector? colors) (<= (count colors) 8)
                 (or (seq colors) depth))
            "Invalid render pass attachments")
  (let [mask (reduce-kv (fn [mask i color]
                          (require! (and (vector? color) (= 5 (count color))) "Invalid color attachment")
                          (if (some? (peek color)) (+ mask (bit-shift-left 2 i)) mask))
                        (if depth 1 0) colors)
        [head state] (write-fields [:pass-id :u32 :u32] [id (count colors) mask] state)
        [wire state] (reduce (fn [[out state] [selector load store clear resolve]]
                               (let [[sel state] (write-selector selector state)
                                     [body state] (write-fields color-body [load store clear] state)
                                     [tail state] (if resolve (write-selector resolve state) [[] state])]
                                 [(into (into (into out sel) body) tail) state]))
                             [head state] colors)
        [tail state] (if depth (write-fields depth-attachment depth state) [[] state])]
    [(into wire tail) state]))


(defn- read-pass
  [state]
  (let [[[id n mask] state] (read-fields [:pass-id :u32 :u32] state)]
    (require! (and (<= n 8) (< mask (bit-shift-left 2 n)) (or (pos? n) (odd? mask))) "Invalid render pass mask/count")
    (let [[colors state]
          (reduce (fn [[out state] i]
                    (let [[selector state] (read-selector state)
                          [[load store clear] state] (read-fields color-body state)
                          [resolve state] (if (bit-present? mask (inc i)) (read-selector state) [nil state])]
                      [(conj out [selector load store clear resolve]) state]))
                  [[] state] (range n))
          [depth state] (if (odd? mask) (read-fields depth-attachment state) [nil state])]
      [[id colors depth] state])))


(defn- strictly-ordered?
  [key-fn compare-fn xs]
  (let [keys (map key-fn xs)]
    (every? true? (map #(neg? (compare-fn %1 %2)) keys (rest keys)))))


(defn- octet-order
  [a b]
  (or (first (remove zero? (map compare a b))) (compare (count a) (count b))))


(defn- check-entry!
  [[_ _ constants]]
  (require! (strictly-ordered? (comp utf8 first) octet-order constants) "Unsorted or duplicate constants"))


(defn- check-pitch!
  [width format stride]
  (let [pixel-size ({:rgba8unorm 4 :bgra8unorm 4 :r32uint 4 :rgba16float 8} format)]
    (require! (and pixel-size (pos? width) (zero? (mod stride 256))
                   (<= (* pixel-size width) stride))
              "Invalid readback pitch or format")))


(defn- check-record!
  [[op a b c d e f g h i j]]
  (case op
    (:bind-group-layout :bind-group :vertex-layout)
    (require! (strictly-ordered? first compare (case op :bind-group-layout b :bind-group c d))
              "Unsorted or duplicate binding or attribute")
    :compute-pipeline (check-entry! [d e f])
    :render-pipeline (do (check-entry! [d e f]) (when h (check-entry! (subvec h 0 3))))
    :presentation-outcome (require! (= (= b :failure) (some? d)) "Reason must appear exactly on failure")
    :ready (require! (word/zero? a) "Spare extension bits")
    :readback (do (check-pitch! g i j) (require! (and (pos? h) (<= (* h j) blob-max)) "Invalid readback height"))
    :readback-ready (do (check-pitch! b d e)
                        (require! (and (pos? c) (= (* c e) (second a))) "Invalid readback data length"))
    :drain (require! (<= 1 a 2000) "Drain timeout out of range")
    :render-pass (do
                   (doseq [[_ load _ clear] b :when (= :load load)]
                     (require! (every? zero? clear) "Unused color clear"))
                   (when c
                     (let [[_ load _ clear stencil-load _ stencil] c]
                       (require! (if (= load :clear) (<= 0 clear 1) (zero? clear)) "Invalid depth clear")
                       (require! (or (= stencil-load :clear) (zero? stencil)) "Unused stencil clear"))))
    nil))


(defn descriptor-bytes
  "Canonical descriptor bytes for BLAKE3. Assigned ID is omitted, dependency
   IDs resolve to 32 octets, and text contains its length and bytes. Import
   provider and lease tokens are local values, so they remain pairs."
  [descriptor dependency-digest]
  (let [code (opcodes (first descriptor))
        [_ fields] (get records code)]
    (require! (and code (or (<= 1 code 11) (= code 101)) (fn? dependency-digest)) "Expected resource descriptor")
    (let [types (subvec fields 1)
          types (if (= code 101) (-> types (assoc 0 :u64) (assoc 1 :u64)) types)
          [payload] (write-fields types (subvec descriptor 2)
                                  {:elements 0 :dependency-digest dependency-digest})]
      (check-record! descriptor)
      (into (into (le 2 version) (le 2 code)) payload))))


(defn allocation-bytes
  "Domain-separated device allocation identity for a mutable dependency."
  [kind epoch id]
  (let [code (opcodes kind)]
    (require! (and (contains? #{1 2 101} code) (word/u32? epoch) (pos? epoch)
                   (word/pair? id) (not (word/zero? id))) "Invalid allocation identity")
    (into (into (into (le 2 version) (le 2 code)) (le 4 epoch)) (mapcat #(le 4 %) id))))


(defn- envelope!
  [{:keys [epoch queue request surface generation] :as batch} facts?]
  (require! (and (= version (get batch version-key)) (= 0 queue)
                 (word/u32? epoch) (pos? epoch)
                 (word/u32? surface) (word/u32? generation)
                 (= (zero? surface) (zero? generation))
                 (word/pair? request)
                 (or (not (word/zero? request)) (and facts? (zero? surface))))
            "Invalid wire envelope"))


(defn- table-key
  [op]
  (cond (< op 32) :definitions (< op 64) :passes (< op 128) :commands :else :facts))


(defn- command-shape!
  [{:keys [definitions passes commands surface]}]
  (let [ops (mapv first commands)
        op (first ops)
        surface? (pos? surface)]
    (require! (and (<= (count definitions) 4096) (<= (count passes) 1024)
                   (= (count definitions) (count (set (map second definitions))))
                   (= (count passes) (count (set (map second passes)))))
              "Duplicate IDs or table limit exceeded")
    (cond
      (empty? commands)
      (require! (and (= 1 (count definitions)) (empty? passes) (not surface?)) "Invalid standalone definition")
      (or (>= (opcodes op) 96) (and (= 1 (count commands)) (contains? #{:write-buffer :write-texture} op)))
      (require! (and (= 1 (count commands)) (empty? definitions) (empty? passes)
                     (= surface? (contains? #{:configure :attach-surface :detach} op))) "Invalid standalone control")
      :else
      (let [by-id (into {} (map (juxt second identity) passes))
            tail (if surface? [:submit :present] [:submit])
            body-size (- (count ops) (count tail))]
        (require! (and (<= 0 body-size) (= tail (subvec ops body-size))
                       (every? #(<= 3 (opcodes (first %)) 11) definitions)
                       (every? #(< (opcodes %) 96) ops))
                  "Invalid submit or presentation placement")
        (loop [remaining (take body-size commands) current nil used-surface? false]
          (if-let [[tag id] (first remaining)]
            (case tag
              (:begin-render-pass :begin-compute-pass)
              (let [[pass _ colors] (by-id id)]
                (require! (and (nil? current) (= pass (if (= tag :begin-render-pass) :render-pass :compute-pass)))
                          "Unknown, nested or mismatched pass")
                (recur (rest remaining) pass
                       (or used-surface? (some (fn [[selector _ _ _ resolve]]
                                                 (or (= selector [:surface]) (= resolve [:surface]))) colors))))
              :end-pass (do (require! current "End outside a pass") (recur (rest remaining) nil used-surface?))
              (:write-buffer :write-texture :copy-buffer :copy-texture :buffer-to-texture :texture-to-buffer)
              (do (require! (nil? current) "Copy inside a pass") (recur (rest remaining) current used-surface?))
              (:set-pipeline :set-bind-group)
              (do (require! current "Binding outside a pass") (recur (rest remaining) current used-surface?))
              :dispatch (do (require! (= current :compute-pass) "Dispatch outside compute pass")
                            (recur (rest remaining) current used-surface?))
              (:set-vertex-buffer :set-index-buffer :set-stencil-reference :set-viewport :set-scissor :draw :draw-indexed)
              (do (require! (= current :render-pass) "Render operation outside render pass")
                  (recur (rest remaining) current used-surface?))
              (require! false "Unexpected queue command"))
            (require! (and (nil? current) (= surface? (boolean used-surface?))) "Unclosed pass or unused/missing current target")))))))


(defn- facts-shape!
  [{:keys [request facts]}]
  (when (word/zero? request)
    (require! (every? #(contains? #{:ready :lost :completed-prefix :external-released :diagnostic} (first %)) facts)
              "Correlated fact requires a request"))
  (doseq [[op attempt] facts :when (= op :presentation-outcome)]
    (require! (= request attempt) "Presentation attempt must match request")))


(defn encode
  "Encode a canonical command or fact batch as fresh host bytes. Blob references
   are section-relative [offset length], including any preceding text spans."
  [{:keys [epoch request surface generation definitions passes commands facts blobs] :as batch}]
  (let [facts? (contains? batch :facts)
        tables (if facts? [[:facts facts]] [[:definitions definitions] [:passes passes] [:commands commands]])
        allowed (into #{version-key :epoch :queue :request :surface :generation :blobs} (map first tables))]
    (envelope! batch facts?)
    (require! (and (= allowed (set (keys batch))) (vector? blobs) (every? (comp vector? second) tables))
              "Missing or unexpected batch fields")
    (let [n (reduce + (map (comp count second) tables))]
      (require! (<= 1 n 65536) "Invalid record count")
      (let [[records state]
            (reduce (fn [[out state] [table values]]
                      (reduce (fn [[out state] value]
                                (let [op (opcodes (first value))
                                      [_ fields] (get dao.nao.wgpu.schema/records op)]
                                  (require! (and (vector? value) op (= table (table-key op))) "Opcode in wrong table")
                                  (let [args (subvec value 1)
                                        [payload state] (if (= op 32) (write-pass args state) (write-fields fields args state))
                                        length (align8 (+ 8 (count payload)))]
                                    (check-record! value)
                                    [(conj out (into (into (into (le 4 op) (le 4 length)) payload)
                                                     (repeat (- length 8 (count payload)) 0)))
                                     state])))
                              [out state] values))
                    [[] {:blobs blobs :blob-index 0 :blob-offset 0 :spans [] :elements 0}] tables)
            start (+ header-size (reduce + (map count records)))
            total (+ start (:blob-offset state))]
        (require! (and (= (:blob-index state) (count blobs)) (<= total packet-max)) "Unreferenced blob or oversized packet")
        (if facts? (facts-shape! batch) (command-shape! batch))
        (bytes/from-vector
          (into (vec (concat [78 87 71 80] (le 2 version) (le 2 (if facts? 1 0))
                             (le 4 total) (le 4 epoch) (le 4 surface) (le 4 generation)
                             (mapcat #(le 4 %) request) (le 4 n) (le 4 start)
                             (mapcat identity records)))
                (mapcat #(concat % (repeat (- (align8 (count %)) (count %)) 0)) (:spans state))))))))


(defn- record-headers
  [wire start n facts?]
  (loop [pos header-size left n out [] last-table 0]
    (if (zero? left)
      (do (require! (= pos start) "Record section was not exhausted") out)
      (do
        (require! (<= (+ pos 8) start) "Overlapping record header")
        (let [op (uint wire pos 2) flags (uint wire (+ pos 2) 2) n (uint wire (+ pos 4) 4)
              table (cond (< op 32) 0 (< op 64) 1 (< op 128) 2 :else 3)
              end (+ pos n)]
          (require! (and (contains? records op) (= facts? (= table 3)) (<= last-table table)) "Unknown or misplaced opcode")
          (require! (and (zero? flags) (<= 8 n) (zero? (mod n 8)) (<= end start)) "Invalid record length or flags")
          (recur end (dec left) (conj out [op (+ pos 8) end]) table))))))


(defn decode
  "Decode one wire batch. Optional context checks the live epoch and surface
   generation; resource and queue admission belong to custody."
  ([wire] (decode wire nil))
  ([wire context]
   (let [wire (if (vector? wire)
                (do (require! (and (<= (count wire) packet-max) (every? octet? wire)) "Invalid wire bytes")
                    (bytes/from-vector wire))
                wire)]
     (require! (bytes/bytes? wire) "Expected wire bytes")
     (let [total (bytes/length wire)]
       (require! (and (<= header-size total packet-max) (zero? (mod total 8))) "Invalid wire size")
       (require! (and (= 1346852686 (uint wire 0 4)) (= version (uint wire 4 2))) "Invalid magic or version")
       (let [flags (uint wire 6 2) facts? (= flags 1)
             epoch (uint wire 12 4) surface (uint wire 16 4) generation (uint wire 20 4)
             n (uint wire 32 4) start (uint wire 36 4)
             base {version-key version :queue 0 :epoch epoch :surface surface :generation generation
                   :request [(uint wire 24 4) (uint wire 28 4)]}]
         (require! (and (<= flags 1) (= total (uint wire 8 4))
                        (<= header-size start total) (zero? (mod start 8))
                        (<= (- total start) section-max)
                        (<= 1 n 65536) (<= n (quot (- start header-size) 8)))
                   "Invalid header fields")
         (envelope! base facts?)
         (when (and context (:epoch context))
           (word/check! (= epoch (:epoch context)) :stale "Stale epoch"))
         (let [[batch state]
               (reduce (fn [[batch state] [code pos end]]
                         (let [[op fields] (records code)
                               state (assoc state :pos pos :end end)
                               [args state] (if (= code 32) (read-pass state) (read-fields fields state))
                               record (into [op] args)
                               after (:pos state)]
                           (require! (= end (align8 after)) "Record length disagrees with payload")
                           (zero-padding! wire after end)
                           (check-record! record)
                           [(update batch (table-key code) conj record) state]))
                       [(merge base (if facts? {:facts []} {:definitions [] :passes [] :commands []}))
                        {:wire wire :blob-start start :blob-offset 0 :total total :blobs [] :elements 0}]
                       (record-headers wire start n facts?))
               batch (assoc batch :blobs (:blobs state))]
           (require! (= total (+ start (:blob-offset state))) "Unreferenced trailing bytes")
           (if facts? (facts-shape! batch) (command-shape! batch))
           (when (and (pos? surface) (contains? context :surfaces)
                      (not (and (not facts?) (contains? #{:attach-surface :configure} (ffirst (:commands batch))))))
             (let [active (get-in context [:surfaces surface])]
               (word/check! (= generation (if (map? active) (:generation active) active))
                            :stale "Stale surface generation")))
           batch))))))


(defn fact-events
  "Expand implicit epoch and request and make presentation binding explicit."
  [{:keys [epoch request surface generation facts]}]
  (mapv (fn [[op & operands]]
          (if (= op :presentation-outcome)
            (let [[attempt result milestone reason] operands]
              [op epoch request attempt surface generation result milestone reason])
            (into [op epoch request] operands)))
        facts))


(defn- address?
  [x]
  (qualified-keyword? x))


(defn- qualified-set?
  [x]
  (and (set? x) (every? qualified-keyword? x)))


(defn- map-of?
  [key? value? x]
  (and (map? x) (every? (fn [[k v]] (and (key? k) (value? v))) x)))


(defn valid-semantic-profile?
  "Validate the portable manifest shape. Address resolution and closure verification
   are performed by the client that owns the pinned dependencies."
  [manifest]
  (let [{:keys [version requires default-color-space capabilities limits features models contributors fallback]}
        (:dao.postgraphics/profile manifest)]
    (and (= 1 version) (vector? requires) (every? address? requires)
         ;; §2.1.1 allows empty collections; `apply distinct?` needs >= 1 arg
         (or (empty? requires) (apply distinct? requires))
         (keyword? default-color-space) (qualified-set? capabilities)
         (map-of? keyword? #(and (integer? %) (<= 1 % 9007199254740991)) limits)
         (map-of? qualified-keyword? #{:required :optional} features)
         (map-of? qualified-keyword? address? models)
         (vector? contributors)
         (every? (fn [{:keys [domain schema module exports]}]
                   (and (keyword? domain) (address? schema) (address? module)
                        (map-of? keyword? qualified-keyword? exports)))
                 contributors)
         (= :refuse (:default fallback))
         (map-of? qualified-keyword?
                  #(or (= :refuse %)
                       (and (vector? %) (= 2 (count %)) (= :derive (first %)) (address? (second %))))
                  (dissoc fallback :default)))))


(defn valid-target-manifest?
  "Validate the structured SPI 1 frontend manifest without loading a compiler."
  [m]
  (let [grammar (:yang.frontend/grammar m)]
    (and (qualified-keyword? (:yang.frontend/id m))
         (= 1 (:yang.frontend/spi m))
         (string? (:yang.frontend/revision m)) (seq (:yang.frontend/revision m))
         (qualified-keyword? (:yang.frontend/language m))
         (address? (:yang.grammar/package grammar))
         (map-of? keyword? qualified-keyword? (:yang.grammar/entries grammar))
         (seq (:yang.grammar/entries grammar))
         (qualified-keyword? (:yang.grammar/export-profile grammar))
         (every? #(address? (get m %)) [:yang.frontend/options-schema :yang.frontend/lowering-profile
                                        :yang.frontend/runtime-profile :yang.frontend/support-profile])
         true)))
