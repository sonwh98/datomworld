(ns dao.nao.wgpu.flat-codec
  "Pure P3 transport for ordered admitted dispatch command maps."
  (:require [clojure.string :as str]
            [dao.host.bytes :as bytes]
            [dao.host.float :as float]
            [dao.host.text :as text]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.flat-v1 :as v1]
            [dao.nao.wgpu.word :as word]
            [dao.stream.base64 :as base64]))


(def ^:private max-batch (* 128 1024 1024))
(def ^:private max-commands 4096)
(def ^:private max-text (* 1024 1024))
(def ^:private magic [68 87 71 66])
(def ^:private hex "0123456789abcdef")
(def ^:private digits (zipmap (map #(subs hex % (inc %)) (range 16)) (range 16)))


(defn- require!
  [condition reason]
  (when-not condition
    (throw (ex-info "Invalid flat GPU batch" {:flat/refusal reason}))))


(defn- natural
  [s]
  (reduce (fn [n i] (+ (* n 10) (- (text/code-unit s i) 48))) 0 (range (count s))))


(defn- token
  [s]
  (cond
    (= "nil" s) nil
    (str/starts-with? s "#") (natural (subs s 1))
    (str/starts-with? s "w/") (keyword "dao.nao.wgpu" (subs s 2))
    :else (keyword s)))


(defn- column
  [s]
  (let [[left right] (str/split s #":")
        prefix (subs left 0 1)]
    (case prefix
      "+" [:inline (keyword (subs left 1))]
      "?" [:optional (token (subs left 1)) (keyword right)]
      [:required (token left) (keyword right)])))


(defn- branch
  [s]
  (let [[label layout] (str/split s #":")]
    [label (keyword layout)]))


(def ^:private layouts
  (reduce
    (fn [table line]
      (if (str/blank? line)
        table
        (let [[id op & fields] (str/split line #" +")
              kind (keyword op)
              args (case kind
                     :record (map column fields)
                     (:enum :literal) (map token fields)
                     :choice (map branch fields)
                     :switch (cons (token (first fields))
                                   (map (fn [[label layout]] [(token label) layout])
                                        (map branch (rest fields))))
                     (:dict :vector :text) (concat (map natural (take 2 fields))
                                                   (map keyword (drop 2 fields)))
                     (map keyword fields))]
          (assoc table (keyword id) (into [kind] args)))))
    {} (str/split-lines v1/layouts)))


(defn- require-int!
  [n low high]
  (require! (and (integer? n) (<= low n high)) :invalid))


(defn- writer
  []
  {:buffer (volatile! (bytes/alloc 256)) :at (volatile! 0) :blobs (volatile! 0)})


(defn- reserve!
  [{:keys [buffer at]} n]
  (let [start @at
        end (+ start n)
        current @buffer
        capacity (bytes/length current)]
    (require! (<= end max-batch) :bounds)
    (when (> end capacity)
      (let [next (bytes/alloc (min max-batch (max end (* 2 capacity))))]
        (bytes/copy! current 0 next 0 start)
        (vreset! buffer next)))
    (vreset! at end)
    start))


(defn- store-int!
  [buffer at width n]
  (loop [i 0 value n]
    (when (< i width)
      (bytes/set! buffer (+ at i) (mod value 256))
      (recur (inc i) (quot value 256)))))


(defn- put-int!
  [{:keys [buffer] :as w} width n]
  (let [at (reserve! w width)]
    (store-int! @buffer at width n)))


(defn- put-bytes!
  [{:keys [buffer] :as w} payload]
  (let [n (bytes/length payload)
        at (reserve! w n)]
    (bytes/copy! payload 0 @buffer at n)))


(defn- snapshot
  [{:keys [buffer at]}]
  (bytes/slice @buffer 0 @at))


(defn- get-range!
  [{:keys [at end]} n]
  (let [start @at
        next (+ start n)]
    (require! (<= next end) :truncated)
    (vreset! at next)
    start))


(defn- get-int!
  [{:keys [buffer] :as r} width]
  (let [at (get-range! r width)]
    (loop [i (dec width) n 0]
      (if (neg? i)
        n
        (recur (dec i) (+ (* n 256) (bytes/get buffer (+ at i))))))))


(defn- flag!
  [r]
  (case (get-int! r 1)
    0 false
    1 true
    (require! false :invalid)))


(defn- check-count!
  [n low high]
  (require! (<= low n high) :bounds))


(defn- get-count!
  [r low high]
  (let [n (get-int! r 4)]
    (check-count! n low high)
    n))


(defn- put-text!
  [w value low high]
  (require! (string? value) :invalid)
  (check-count! (text/unit-count value) low high)
  (let [payload (text/utf8-encode value)
        n (bytes/length payload)]
    (check-count! n 0 max-text)
    (put-int! w 4 n)
    (put-bytes! w payload)))


(defn- get-text!
  [{:keys [buffer] :as r} low high]
  (let [n (get-count! r 0 (min max-text (* 3 high)))
        at (get-range! r n)
        value (text/utf8-decode buffer at n)]
    (check-count! (text/unit-count value) low high)
    value))


(defn- charge-blob!
  [{:keys [blobs]} n]
  (let [total (+ @blobs n)]
    (check-count! total 0 command/blob-max)
    (vreset! blobs total)))


(defn- put-hex!
  [w value]
  (doseq [i (range (- (count value) 2) -1 -2)]
    (put-int! w 1 (+ (* 16 (get digits (subs value i (inc i))))
                     (get digits (subs value (inc i) (+ i 2)))))))


(defn- octet-hex
  [b]
  (let [hi (quot b 16) lo (mod b 16)]
    (str (subs hex hi (inc hi)) (subs hex lo (inc lo)))))


(defn- get-hex!
  [{:keys [buffer] :as r} n reverse?]
  (let [at (get-range! r n)
        indexes (range at (+ at n))]
    (apply str (map #(octet-hex (bytes/get buffer %))
                    (if reverse? (reverse indexes) indexes)))))


(defn- ordinal
  [values value]
  (let [i (first (keep-indexed (fn [i v] (when (= v value) i)) values))]
    (require! (some? i) :bad-enum)
    i))


(defn- enum-at!
  [r values]
  (let [i (get-int! r 1)]
    (require! (< i (count values)) :bad-enum)
    (nth values i)))


(defn- match-choice?
  [label value]
  (case label
    "kw" (keyword? value)
    "str" (string? value)
    "vec" (vector? value)
    "num" (number? value)
    "nil" (nil? value)
    "map" (map? value)
    (and (map? value) (= (= "+" (subs label 0 1)) (contains? value (token (subs label 1)))))))


(defn- choice-index
  [branches value]
  (first (keep-indexed (fn [i [label _]] (when (match-choice? label value) i)) branches)))


(defn- byte-order
  [a b]
  (let [an (bytes/length a) bn (bytes/length b)]
    (loop [i 0]
      (if (= i (min an bn))
        (compare an bn)
        (let [diff (- (bytes/get a i) (bytes/get b i))]
          (if (zero? diff) (recur (inc i)) diff))))))


(declare write! read!)


(defn- emit!
  [w layout value]
  (when-let [fields (write! w layout value)]
    (require! (= fields (set (keys value))) :invalid))
  nil)


(defn- write-record!
  [w columns value]
  (require! (map? value) :invalid)
  (reduce (fn [fields [mode key layout]]
            (if (= mode :inline)
              (into fields (write! w key value))
              (let [present (contains? value key)]
                (if (= mode :optional)
                  (put-int! w 1 (if present 1 0))
                  (require! present :invalid))
                (if present
                  (do (emit! w layout (get value key)) (conj fields key))
                  fields))))
          #{} columns))


(defn- read-record!
  [r columns]
  (reduce (fn [out [mode key layout]]
            (case mode
              :inline (into out (read! r key))
              :optional (if (flag! r) (assoc out key (read! r layout)) out)
              (assoc out key (read! r layout))))
          {} columns))


(defn- write-dict!
  [w [low high key-layout value-layout] value]
  (require! (map? value) :invalid)
  (check-count! (count value) low high)
  (put-int! w 4 (count value))
  (let [entries (mapv (fn [[k v]]
                        (let [key-writer (writer)]
                          (emit! key-writer key-layout k)
                          [(snapshot key-writer) v]))
                      value)]
    (doseq [[encoded v] (sort (fn [[a] [b]] (byte-order a b)) entries)]
      (put-bytes! w encoded)
      (emit! w value-layout v))))


(defn- read-dict!
  [{:keys [buffer at] :as r} [low high key-layout value-layout]]
  (loop [n (get-count! r low high), previous nil, out {}]
    (if (zero? n)
      out
      (let [start @at
            k (read! r key-layout)
            raw (bytes/slice buffer start @at)]
        (require! (or (nil? previous) (neg? (byte-order previous raw))) :invalid)
        (recur (dec n) raw (assoc out k (read! r value-layout)))))))


(defn- write-scalar!
  [w layout value]
  (case layout
    (:u32 :positive) (do (require-int! value (if (= layout :positive) 1 0) 4294967295)
                         (put-int! w 4 value))
    :i32 (do (require-int! value -2147483648 2147483647)
             (put-int! w 4 (mod value word/base)))
    (:pair :revision) (do (require! (and (word/pair? value)
                                         (or (= layout :pair) (not (word/zero? value)))) :invalid)
                          (doseq [part value] (put-int! w 4 part)))
    :bool (do (require! (boolean? value) :invalid)
              (put-int! w 1 (if value 1 0)))
    :keyword (do (require! (keyword? value) :invalid)
                 (let [ns-part (namespace value)]
                   (put-int! w 1 (if (nil? ns-part) 0 1))
                   (when-not (nil? ns-part) (put-text! w ns-part 0 max-text))
                   (put-text! w (name value) 0 max-text)))
    :blob (let [payload (cond
                          (bytes/bytes? value) value
                          (and (string? value)
                               (<= (count value) (* 4 (quot (+ command/blob-max 2) 3))))
                          (do (require! (base64/text? value) :invalid) (base64/decode value))
                          :else (require! false (if (string? value) :bounds :invalid)))
                n (bytes/length payload)]
            (charge-blob! w n)
            (put-int! w 4 n)
            (put-bytes! w payload))
    :hex32 (do (require! (command/hex? value) :invalid)
               (doseq [i (range 0 64 2)]
                 (put-int! w 1 (+ (* 16 (get digits (subs value i (inc i))))
                                  (get digits (subs value (inc i) (+ i 2)))))))
    (:float :half-range)
    (let [limit (if (= layout :float) 3.4028234663852886e38 65504)]
      (require! (and (number? value) (<= (- limit) value limit)) :invalid)
      (put-hex! w (float/float64->bits (if (zero? value) 0.0 (double value)))))
    (require! false :invalid))
  nil)


(defn- read-scalar!
  [{:keys [buffer] :as r} layout]
  (case layout
    :u32 (get-int! r 4)
    :positive (let [n (get-int! r 4)] (require! (pos? n) :invalid) n)
    :i32 (let [n (get-int! r 4)] (if (>= n 2147483648) (- n word/base) n))
    (:pair :revision)
    (let [p [(get-int! r 4) (get-int! r 4)]]
      (require! (or (= layout :pair) (not (word/zero? p))) :invalid)
      p)
    :bool (flag! r)
    :keyword (let [ns-part (when (flag! r) (get-text! r 0 max-text))
                   iname (get-text! r 0 max-text)]
               (keyword ns-part iname))
    :blob (let [n (get-count! r 0 command/blob-max)
                _ (charge-blob! r n)
                at (get-range! r n)]
            (base64/encode (bytes/slice buffer at (+ at n))))
    :hex32 (get-hex! r 32 false)
    (:float :half-range)
    (let [bits (get-hex! r 8 true)
          value (float/bits->float64 bits)
          limit (if (= layout :float) 3.4028234663852886e38 65504)]
      (require! (and (not= bits "8000000000000000") (<= (- limit) value limit)) :invalid)
      (if (and (<= -9007199254740991 value 9007199254740991) (float/integral? value))
        (long value)
        value))
    (require! false :invalid)))


(defn- write!
  [w layout value]
  (let [[kind & args] (get layouts layout)]
    (case kind
      :record (write-record! w args value)
      :switch (let [[k & branches] args
                    i (ordinal (map first branches) (get value k))]
                (put-int! w 1 i)
                (conj (write! w (second (nth branches i)) value) k))
      :choice (let [i (choice-index args value)]
                (require! (some? i) :invalid)
                (put-int! w 1 i)
                (write! w (second (nth args i)) value))
      :literal (require! (= (first args) value) :invalid)
      :enum (put-int! w 1 (ordinal args value))
      :text (put-text! w value (first args) (second args))
      :dict (write-dict! w args value)
      :set (let [values (rest (get layouts (first args)))]
             (require! (set? value) :invalid)
             (put-int! w 4 (reduce (fn [mask item]
                                     (+ mask (bit-shift-left 1 (ordinal values item))))
                                   0 value)))
      :tuple (do (require! (and (vector? value) (= (count args) (count value))) :invalid)
                 (doseq [[field item] (map vector args value)] (emit! w field item)))
      :vector (let [[low high element] args]
                (require! (vector? value) :invalid)
                (check-count! (count value) low high)
                (put-int! w 4 (count value))
                (doseq [item value] (emit! w element item)))
      :binding (do (require! (and (vector? value) (= 4 (count value))) :invalid)
                   (let [[slot binding stages options] value
                         i (ordinal (rest (get layouts :binding-kind)) binding)]
                     (emit! w :slot slot)
                     (put-int! w 1 i)
                     (emit! w :visibility-set stages)
                     (emit! w (nth args i) options)))
      (write-scalar! w layout value))))


(defn- read!
  [r layout]
  (let [[kind & args] (get layouts layout)]
    (case kind
      :record (read-record! r args)
      :switch (let [[k & branches] args
                    [label variant] (enum-at! r branches)]
                (assoc (read! r variant) k label))
      :choice (let [[_ variant :as branch] (enum-at! r args)
                    value (read! r variant)]
                (require! (= branch (nth args (or (choice-index args value) -1) nil)) :invalid)
                value)
      :literal (first args)
      :enum (enum-at! r args)
      :text (get-text! r (first args) (second args))
      :dict (read-dict! r args)
      :set (let [values (rest (get layouts (first args)))
                 mask (get-int! r 4)]
             (require! (< mask (bit-shift-left 1 (count values))) :bad-enum)
             (into #{} (keep-indexed (fn [i value] (when (bit-test mask i) value))) values))
      :tuple (mapv #(read! r %) args)
      :vector (let [[low high element] args
                    n (get-count! r low high)]
                (loop [i 0, out (transient [])]
                  (if (= i n) (persistent! out)
                      (recur (inc i) (conj! out (read! r element))))))
      :binding (let [slot (read! r :slot)
                     kinds (rest (get layouts :binding-kind))
                     i (enum-at! r (range (count kinds)))
                     kind (nth kinds i)
                     stages (read! r :visibility-set)]
                 [slot kind stages (read! r (nth args i))])
      (read-scalar! r layout))))


(defn- refusal
  [error]
  (let [{:keys [flat/refusal dao.host/entry] host-refusal :dao.host/refusal} (ex-data error)]
    (cond
      (#{:truncated :bad-header :bad-version :bad-enum :bounds :invalid} refusal)
      {:refusal refusal}
      (or (and (= entry 'utf8-decode) (= host-refusal :invalid-utf8))
          (and (= entry 'utf8-encode) (= host-refusal :unpaired-surrogate)))
      {:refusal :invalid}
      :else (throw error))))


(defn encode
  "Encode a vector of admitted command maps. Returns {:bytes owned-array} or
   {:refusal reason}. Unexpected failures propagate. Command admission remains
   the caller's responsibility."
  [commands]
  (try
    (require! (vector? commands) :invalid)
    (check-count! (count commands) 0 max-commands)
    (let [{:keys [buffer at blobs] :as w} (writer)]
      (doseq [b magic] (put-int! w 1 b))
      (put-int! w 2 1)
      (put-int! w 2 0)
      (put-int! w 4 0)
      (put-int! w 4 (count commands))
      (doseq [c commands]
        (let [start (reserve! w 4)]
          (vreset! blobs 0)
          (emit! w :command (command/defaults c))
          (store-int! @buffer start 4 (- @at start 4))))
      (store-int! @buffer 8 4 @at)
      {:bytes (snapshot w)})
    (catch #?(:cljd Object :cljs :default :default Exception) e (refusal e))))


(defn decode
  "Validate the complete wire batch. Returns {:commands [...]} or
   {:refusal reason}, with no partial command list on refusal.
   Unexpected failures propagate."
  [payload]
  (try
    (require! (bytes/bytes? payload) :invalid)
    (let [length (bytes/length payload)
          at (volatile! 0)
          r {:buffer payload :at at :end length :blobs (volatile! 0)}]
      (check-count! length 0 max-batch)
      (require! (>= length 16) :truncated)
      (require! (= magic (mapv (fn [_] (get-int! r 1)) magic)) :bad-header)
      (require! (= 1 (get-int! r 2)) :bad-version)
      (require! (zero? (get-int! r 2)) :bad-header)
      (let [declared (get-int! r 4)]
        (require! (<= declared max-batch) :bounds)
        (require! (<= declared length) :truncated)
        (require! (= declared length) :bad-header))
      (let [n (get-count! r 0 max-commands)
            commands (mapv (fn [_]
                             (let [size (get-int! r 4)
                                   start (get-range! r size)
                                   end (+ start size)
                                   cursor (volatile! start)
                                   c (read! (assoc r :at cursor :end end :blobs (volatile! 0)) :command)]
                               (require! (= @cursor end) :invalid)
                               c))
                           (range n))]
        (require! (= @at length) :invalid)
        {:commands commands}))
    (catch #?(:cljd Object :cljs :default :default Exception) e (refusal e))))
