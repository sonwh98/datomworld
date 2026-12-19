(ns dao.nao.wgpu.command
  "Closed command data and versioned canonical identity for one device ingress."
  (:require [dao.host.bytes :as bytes]
            [dao.host.float :as float]
            [dao.host.integer :as integer]
            [dao.host.number :as number]
            [dao.host.text :as text]
            [dao.jing :as jing]
            [dao.jing.cbor :as cbor]
            [dao.nao.wgpu.word :as word]
            [dao.stream.base64 :as base64]))


(def version 1)
(def blob-max (* 32 1024 1024))
(def wgsl-max (* 1024 1024))


(def plane-formats
  "4:2:0 upload formats. P010 stores each little-endian code in bits 15:6.
   Its interleaved UV row uses two adjacent R16Uint texels per Cb/Cr pair."
  {:nv12 {:bits 8 :sample :float
          :luma :r8unorm :chroma :rg8unorm :alpha :r8unorm
          :chroma-texels 1 :word-bytes 1}
   :p010 {:bits 10 :sample :uint
          :luma :r16uint :chroma :r16uint :alpha :r16uint
          :chroma-texels 2 :word-bytes 2}})


(def operations #{:dao.nao.wgpu/resource :dao.nao.wgpu/program :dao.nao.wgpu/pass :dao.nao.wgpu/readback :dao.nao.wgpu/surface})


(def events
  #{:dao.nao.wgpu/ready :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted :dao.nao.wgpu/acceptance-unknown :dao.nao.wgpu/execution-failed
    :dao.nao.wgpu/presented :dao.nao.wgpu/completed :dao.nao.wgpu/readback-ready :dao.nao.wgpu/readback-failed :dao.nao.wgpu/refused
    :dao.nao.wgpu/evicted :dao.nao.wgpu/diagnostic :dao.nao.wgpu/lost :dao.nao.wgpu/closed})


(def enums
  {:format #{:rgba8unorm :bgra8unorm :rgba8unorm-srgb :bgra8unorm-srgb :rgba16float
             :r8unorm :rg8unorm :r16uint :r32uint :depth24plus-stencil8 :depth32float
             :bc1-rgba-unorm :bc3-rgba-unorm}
   :readback-format #{:rgba8unorm :bgra8unorm :r32uint :rgba16float}
   :vertex-format #{:float32 :float32x2 :float32x3 :float32x4 :uint32 :uint32x2
                    :uint32x4 :unorm8x4 :uint16x4 :sint32}
   :buffer-use #{:copy-src :copy-dst :index :vertex :uniform :storage :map-read}
   :texture-use #{:copy-src :copy-dst :sampled :storage-binding :render-attachment}
   :visibility #{:vertex :fragment :compute}
   :write-mask #{:red :green :blue :alpha}
   :dimension #{:2d :2d-array :cube :cube-array}
   :aspect #{:all :depth-only :stencil-only}
   :address #{:clamp-to-edge :repeat :mirror-repeat}
   :filter #{:nearest :linear}
   :compare #{:never :less :equal :less-equal :greater :not-equal :greater-equal :always}
   :binding #{:uniform :storage :read-only-storage :sampler :texture :storage-texture :external}
   :sampler-kind #{:filtering :non-filtering :comparison}
   :sample-type #{:float :unfilterable-float :depth :sint :uint}
   :access #{:write-only :read-only :read-write}
   :step-mode #{:vertex :instance}
   :topology #{:triangle-list :triangle-strip :line-list :line-strip :point-list}
   :index-format #{:uint16 :uint32}
   :front #{:ccw :cw}
   :cull #{:none :front :back}
   :blend-op #{:add :subtract :reverse-subtract :min :max}
   :factor #{:zero :one :src :one-minus-src :src-alpha :one-minus-src-alpha :dst
             :one-minus-dst :dst-alpha :one-minus-dst-alpha :src-alpha-saturated}
   :stencil-op #{:keep :zero :replace :invert :increment-clamp :decrement-clamp
                 :increment-wrap :decrement-wrap}
   :load #{:load :clear}
   :store #{:store :discard}
   :alpha #{:opaque :premultiplied}
   :transfer #{:srgb :linear}
   :samples #{1 4}})


(defn utf8
  [s]
  (bytes/to-vector (text/utf8-encode s)))


(defn- require-field!
  [ok field]
  (when-not ok
    (throw (ex-info "Invalid GPU command field" {:reason :invalid :field field}))))


(defn- fields!
  [value required optional]
  (require-field! (map? value) :map)
  (doseq [[k pred] required]
    (require-field! (and (contains? value k) (pred (get value k))) k))
  (doseq [[k v] value]
    (when-not (contains? required k)
      (require-field! (when-let [pred (get optional k)] (pred v)) k)))
  true)


(defn- tup
  [n pred]
  #(and (vector? %) (= n (count %)) (every? pred %)))


(defn- bounded-vector
  [n pred]
  #(and (vector? %) (<= (count %) n) (every? pred %)))


(defn- set-of
  [pred]
  #(and (set? %) (every? pred %)))


(defn- map-of
  [kp vp]
  #(and (map? %) (<= (count %) 256) (every? (fn [[k v]] (and (kp k) (vp v))) %)))


(defn- positive-u32?
  [x]
  (and (word/u32? x) (pos? x)))


(defn- finite?
  [x]
  (and (number? x) (<= -3.4028234663852886e38 x 3.4028234663852886e38)))


(defn- logical-id?
  [x]
  (or (keyword? x)
      (and (string? x) (<= 1 (count x) 256))
      (and (vector? x) (<= 1 (count x) 16)
           (every? #(or (keyword? %) (string? %) (word/u32? %)) x))))


(defn- size?
  [x]
  (or (word/pair? x) (word/u32? x)))


(defn- data?
  [x]
  (or (and (bytes/bytes? x) (<= (bytes/length x) blob-max))
      (and (string? x) (<= (count x) (* 4 (quot (+ blob-max 2) 3)))
           (base64/text? x))))


(defn- data-text
  [x]
  (let [payload (if (string? x) (base64/decode x) x)]
    (require-field! (<= (bytes/length payload) blob-max) :data)
    (base64/encode payload)))


(def hex?
  #(and (string? %) (boolean (re-matches #"[0-9a-f]{64}" %))))


(defn- layout?
  [x]
  (fields! x {:bytes-per-row positive-u32? :rows-per-image positive-u32?}
           {:offset word/pair?}))


(defn- revision?
  [x]
  (and (word/pair? x) (not (word/zero? x))))


(def ^:private write-version
  {:dao.nao.wgpu/expected-revision revision? :dao.nao.wgpu/next-revision revision?})


(def ^:private slice-fields
  {:offset word/pair? :size size?})


(def ^:private image-fields
  {:mip word/u32? :mips positive-u32? :layer word/u32? :layers positive-u32?
   :origin (tup 3 word/u32?) :extent (tup 3 positive-u32?)
   :dimension (:dimension enums) :format (:format enums) :aspect (:aspect enums)})


(def ^:private resource-read-fields
  {:resource logical-id? :generation positive-u32? :revision revision?})


(def ^:private resource-write-fields
  (merge (dissoc resource-read-fields :revision) write-version))


(def ^:private resource-options
  (merge slice-fields image-fields))


(defn- resource-ref?
  ([x] (resource-ref? x resource-options))
  ([x options]
   (fields! x (if (contains? x :dao.nao.wgpu/next-revision)
                resource-write-fields
                resource-read-fields)
            options)))


(defn- target?
  [x]
  (or (= :surface x) (resource-ref? x)))


(defn- sampler?
  [x]
  (fields! x {}
           {:address (:address enums) :address-u (:address enums)
            :address-v (:address enums) :address-w (:address enums)
            :min (:filter enums) :mag (:filter enums) :mipmap (:filter enums)
            :lod-min finite? :lod-max finite? :compare (:compare enums)}))


(def ^:private binding-resource-options
  (assoc resource-options :dynamic-offset word/u32?))


(defn- binding-value?
  [x]
  (if (and (map? x) (contains? x :sampler))
    (fields! x {:sampler sampler?} {})
    (resource-ref? x binding-resource-options)))


(defn- binding-options?
  [kind opts]
  (case kind
    (:uniform :storage :read-only-storage)
    (fields! opts {} {:dynamic? boolean? :min-size size?})
    :texture
    (fields! opts {:sample (:sample-type enums) :dim (:dimension enums)} {:multisampled? boolean?})
    :storage-texture
    (fields! opts {:access (:access enums) :format (:format enums) :dim (:dimension enums)} {})
    :sampler (fields! opts {:kind (:sampler-kind enums)} {})
    :external (fields! opts {} {})
    false))


(defn- binding-declaration?
  [x]
  (and (vector? x) (= 4 (count x))
       (let [[slot kind stages opts] x]
         (and ((tup 2 word/u32?) slot) ((:binding enums) kind)
              (seq stages) ((set-of (:visibility enums)) stages)
              (binding-options? kind opts)))))


(defn- attribute?
  [[location offset format :as x]]
  (and (vector? x) (= 3 (count x)) (word/u32? location)
       (word/u32? offset) ((:vertex-format enums) format)))


(defn- vertex?
  [x]
  (fields! x {:stride positive-u32? :step (:step-mode enums)
              :attrs (bounded-vector 32 attribute?)} {}))


(defn- blend?
  [x]
  (fields! x {:operation (:blend-op enums) :src-factor (:factor enums)
              :dst-factor (:factor enums)} {}))


(defn- stencil-face?
  [x]
  (fields! x {:compare (:compare enums) :fail (:stencil-op enums)
              :depth-fail (:stencil-op enums) :pass (:stencil-op enums)} {}))


(defn- target-state?
  [x]
  (fields! x {:format (:format enums)} {:write-mask (set-of (:write-mask enums))
                                        :blend #(fields! % {:color blend? :alpha blend?} {})}))


(defn- depth-state?
  [x]
  (fields! x {:format (:format enums)}
           {:compare (:compare enums) :write? boolean? :bias finite?
            :bias-slope-scale finite? :bias-clamp finite?
            :stencil-front stencil-face? :stencil-back stencil-face?
            :stencil-read-mask word/u32? :stencil-write-mask word/u32?}))


(defn- pipeline-state?
  [x]
  (fields! x {} {:topology (:topology enums) :cull (:cull enums) :front-face (:front enums)
                 :strip-index-format (:index-format enums) :targets (bounded-vector 8 target-state?)
                 :depth-stencil depth-state?
                 :multisample #(fields! % {:count (:samples enums)}
                                        {:mask word/u32? :alpha-to-coverage? boolean?})}))


(defn- entry?
  [s]
  (and (string? s) (<= 1 (count s) 256)))


(defn- constant?
  [x]
  (let [value? (case (:type x)
                 :bool boolean?
                 :u32 word/u32?
                 :i32 #(and (integer? %) (<= -2147483648 % 2147483647))
                 :f16 #(and (finite? %) (<= -65504 % 65504))
                 :f32 finite?
                 (constantly false))]
    (fields! x {:type #{:bool :f32 :f16 :i32 :u32} :value value?} {})))


(def ^:private operation-fields
  {:bind (map-of (tup 2 word/u32?) binding-value?)
   :constants (map-of entry? constant?)
   :specialization-digest hex?})


(defn- draw?
  [x]
  (fields! x {:count word/u32?}
           {:indexed? boolean? :instances word/u32? :first word/u32?
            :first-instance word/u32?
            :base-vertex #(and (integer? %) (<= -2147483648 % 2147483647))}))


(def ^:private index-resource-options
  (assoc resource-options :format (:index-format enums)))


(def ^:private render-options
  (merge operation-fields
         {:state pipeline-state? :vertices (map-of word/u32? resource-ref?)
          :index #(resource-ref? % index-resource-options)
          :viewport (tup 6 finite?) :scissor (tup 4 word/u32?)
          :blend-constant (tup 4 finite?)}))


(defn- render-op?
  [x]
  (fields! x {:program logical-id? :entry #(fields! % {:vertex entry?} {:fragment entry?})
              :draw draw? :dao.nao.wgpu/stencil-reference word/u32?}
           render-options))


(defn- compute-op?
  [x]
  (fields! x {:program logical-id? :entry entry? :dispatch (tup 3 positive-u32?)}
           operation-fields))


(defn- color?
  [x]
  (and (fields! x {:target target? :load (:load enums) :store (:store enums)}
                {:clear (tup 4 finite?) :resolve #(or (nil? %) (target? %))})
       (or (not= :clear (:load x)) (contains? x :clear))))


(defn- depth-attachment?
  [x]
  (and (fields! x {:target resource-ref?}
                {:depth-load (:load enums) :depth-store (:store enums) :depth-clear finite?
                 :depth-read-only? boolean? :stencil-load (:load enums)
                 :stencil-store (:store enums) :stencil-clear word/u32? :stencil-read-only? boolean?})
       (or (not= :clear (:depth-load x)) (contains? x :depth-clear))
       (or (not= :clear (:stencil-load x)) (contains? x :stencil-clear))))


(defn- step?
  [x]
  (case (:kind x)
    :render (fields! x {:kind #{:render} :colors (bounded-vector 8 color?) :ops (bounded-vector 65536 render-op?)}
                     {:depth-stencil depth-attachment?})
    :compute (fields! x {:kind #{:compute} :ops (bounded-vector 65536 compute-op?)} {})
    :copy (fields! x {:kind #{:copy} :op #{:buffer-to-buffer :buffer-to-texture
                                           :texture-to-buffer :texture-to-texture}
                      :source resource-ref? :destination resource-ref?}
                   {:extent (tup 3 positive-u32?) :layout layout? :size size?})
    false))


(defn- upload?
  [x]
  (fields! x (merge {:resource logical-id? :generation positive-u32? :data data?} write-version)
           (merge slice-fields image-fields {:layout layout?})))


(def ^:private envelope
  {:dao.nao.wgpu/op operations :dao.nao.wgpu/epoch word/u32? :dao.nao.wgpu/request word/pair?})


(defn- resource!
  [c]
  (let [required (assoc envelope :dao.nao.wgpu/id logical-id? :dao.nao.wgpu/action #{:put :patch :release})
        kind (:dao.nao.wgpu/kind c)
        image {:dao.nao.wgpu/format (:format enums) :dao.nao.wgpu/extent (tup 3 positive-u32?)}
        texture-options {:dao.nao.wgpu/mips positive-u32? :dao.nao.wgpu/samples (:samples enums)
                         :dao.nao.wgpu/dimension (:dimension enums) :dao.nao.wgpu/view-formats (set-of (:format enums))}
        replacement {:dao.nao.wgpu/generation positive-u32? :dao.nao.wgpu/expected-revision revision?}
        bytes {:dao.nao.wgpu/data data? :dao.nao.wgpu/layout layout?}]
    (case (:dao.nao.wgpu/action c)
      :release (fields! c required replacement)
      :put (let [required (assoc required :dao.nao.wgpu/kind #{:buffer :texture :import}
                                 :dao.nao.wgpu/next-revision revision?)]
             (case kind
               :buffer (fields! c (assoc required :dao.nao.wgpu/size size? :dao.nao.wgpu/usage (set-of (:buffer-use enums)))
                                (merge replacement {:dao.nao.wgpu/data data? :dao.nao.wgpu/reconstructible? boolean? :dao.nao.wgpu/digest hex?}))
               :texture (fields! c (merge required image {:dao.nao.wgpu/usage (set-of (:texture-use enums))})
                                 (merge replacement bytes texture-options
                                        {:dao.nao.wgpu/reconstructible? boolean? :dao.nao.wgpu/digest hex?
                                         :dao.nao.wgpu/lease logical-id?}))
               :import (fields! c (merge required image {:dao.nao.wgpu/lease logical-id?})
                                (merge replacement {:dao.nao.wgpu/usage (set-of (:texture-use enums))
                                                    :dao.nao.wgpu/size size?}))
               false))
      :patch (let [required (merge required write-version
                                   {:dao.nao.wgpu/kind #{:buffer :texture} :dao.nao.wgpu/generation positive-u32? :dao.nao.wgpu/data data?})]
               (if (= :buffer kind)
                 (fields! c (assoc required :dao.nao.wgpu/offset word/pair?) {})
                 (fields! c (merge required {:dao.nao.wgpu/mip word/u32? :dao.nao.wgpu/origin (tup 3 word/u32?)
                                             :dao.nao.wgpu/extent (tup 3 positive-u32?) :dao.nao.wgpu/layout layout?})
                          {:dao.nao.wgpu/aspect (:aspect enums)})))
      false)))


(def ^:private readback-resource-options
  (assoc resource-options :rect (tup 4 word/u32?)))


(defn plane-layout
  "Describe a physical texture and its tight row size from a video extent.
   Chroma rounds up to a whole pair at odd luma edges."
  [storage [width height] role]
  (let [{:keys [chroma-texels word-bytes] :as formats} (plane-formats storage)]
    (require-field! (and (get formats role) (#{:luma :chroma :alpha} role)
                         (positive-u32? width) (positive-u32? height)) :plane)
    (let [chroma? (= role :chroma)
          pairs (quot (inc width) 2)
          extent (if chroma?
                   [(* pairs chroma-texels) (quot (inc height) 2) 1]
                   [width height 1])]
      {:format (formats role) :extent extent
       :row-bytes (* word-bytes (if chroma? (* pairs 2) width))})))


(defn plane-resource
  "Author a sampled texture put from owned plane bytes and their row stride.
   Supply the command envelope, resource ID and revision in command. Add a
   lease there when the boundary's provider describes the same physical layout."
  [command {:keys [storage extent role stride data]}]
  (let [{:keys [format extent row-bytes]} (plane-layout storage extent role)
        texel-bytes (if (= format :rg8unorm) 2 (get-in plane-formats [storage :word-bytes]))]
    (require-field! (and (positive-u32? stride) (<= row-bytes stride)
                         (zero? (mod stride texel-bytes))) :stride)
    (assoc command :dao.nao.wgpu/op :dao.nao.wgpu/resource
           :dao.nao.wgpu/action :put :dao.nao.wgpu/kind :texture
           :dao.nao.wgpu/format format :dao.nao.wgpu/extent extent
           :dao.nao.wgpu/mips 1 :dao.nao.wgpu/samples 1 :dao.nao.wgpu/dimension :2d
           :dao.nao.wgpu/usage #{:sampled :copy-dst}
           :dao.nao.wgpu/data data
           :dao.nao.wgpu/layout {:bytes-per-row stride :rows-per-image (nth extent 1)})))


(defn- body!
  [c]
  (case (:dao.nao.wgpu/op c)
    :dao.nao.wgpu/resource (resource! c)
    :dao.nao.wgpu/program (and (fields! c (merge envelope {:dao.nao.wgpu/id logical-id? :dao.nao.wgpu/digest hex?
                                                           :dao.nao.wgpu/wgsl #(and (string? %) (<= 1 (count %) wgsl-max))
                                                           :dao.nao.wgpu/bindings (bounded-vector 256 binding-declaration?)
                                                           :dao.nao.wgpu/vertex (bounded-vector 16 vertex?)}) {})
                               (let [source (text/utf8-encode (:dao.nao.wgpu/wgsl c))
                                     slots (map first (:dao.nao.wgpu/bindings c))]
                                 (and (<= (bytes/length source) wgsl-max)
                                      (= (:dao.nao.wgpu/digest c) (jing/blake3-bytes source))
                                      (= (count slots) (count (set slots))))))
    :dao.nao.wgpu/pass (and (fields! c (assoc envelope :dao.nao.wgpu/steps (bounded-vector 4096 step?))
                                     {:dao.nao.wgpu/attempt logical-id? :dao.nao.wgpu/uploads (bounded-vector 4096 upload?)
                                      :dao.nao.wgpu/present? boolean?
                                      :dao.nao.wgpu/surface #(fields! % {:slot keyword? :generation positive-u32?} {})})
                            (or (not (:dao.nao.wgpu/present? c))
                                (and (:dao.nao.wgpu/attempt c) (:dao.nao.wgpu/surface c))))
    :dao.nao.wgpu/readback (fields! c (assoc envelope :dao.nao.wgpu/source
                                             #(resource-ref? % readback-resource-options))
                                    {:dao.nao.wgpu/format (:readback-format enums)})
    :dao.nao.wgpu/surface (let [required (assoc envelope :dao.nao.wgpu/slot keyword? :dao.nao.wgpu/generation positive-u32?)]
                            (case (:dao.nao.wgpu/action c)
                              :configure (fields! c (merge required {:dao.nao.wgpu/action #{:configure}
                                                                     :dao.nao.wgpu/extent (tup 2 positive-u32?)
                                                                     :dao.nao.wgpu/format (:format enums) :dao.nao.wgpu/alpha (:alpha enums)
                                                                     :dao.nao.wgpu/transfer (:transfer enums)}) {})
                              :detach (fields! c (assoc required :dao.nao.wgpu/action #{:detach}) {})
                              false))
    false))


(defn defaults
  "Materialize the defaults shared by canonical identity and the flat transport."
  [c]
  (cond-> c
    (and (= :put (:dao.nao.wgpu/action c)) (= :texture (:dao.nao.wgpu/kind c)))
    (->> (merge {:dao.nao.wgpu/mips 1 :dao.nao.wgpu/samples 1}))
    (= :dao.nao.wgpu/pass (:dao.nao.wgpu/op c))
    (->> (merge {:dao.nao.wgpu/present? false :dao.nao.wgpu/uploads []}))))


(defn normalize
  "Check the closed vocabulary and snapshot any write bytes as padded Base64.
   Device-dependent admission is performed against the boundary's state."
  [c]
  (require-field! (and (map? c) (body! c)) :command)
  (cond-> (defaults c)
    (contains? c :dao.nao.wgpu/data) (update :dao.nao.wgpu/data data-text)
    (contains? c :dao.nao.wgpu/uploads)
    (update :dao.nao.wgpu/uploads #(mapv (fn [u] (update u :data data-text)) %))))


(defn- canonical-value
  [x]
  (cond
    (map? x) (into {} (map (fn [[k v]] [(canonical-value k) (canonical-value v)])) x)
    (vector? x) (mapv canonical-value x)
    (set? x) (into #{} (map canonical-value) x)
    (or (nil? x) (boolean? x) (string? x) (keyword? x)) x
    (integer/safe-native? x) x
    (number? x)
    (do (require-field! (finite? x) :number)
        (cond
          (zero? x) 0
          (and (<= -9007199254740991 x 9007199254740991)
               (float/integral? (number/float-value x))) (long x)
          :else (number/float64-of x)))
    :else (do (require-field! false :portable-value) nil)))


(defn canonical-bytes
  "Version 1 is canonical Jing CBOR over [version normalized-command].
   Elements are ordered by the codec. Integral safe numbers use CBOR integer
   encoding, including both signs of zero. Other finite numbers use float64."
  [c]
  (cbor/encode [version (canonical-value (normalize c))]))


(defn valid?
  [c]
  (try
    (canonical-bytes c)
    true
    (catch #?(:cljd Object :cljs :default :default Exception) _
      false)))
