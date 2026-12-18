(ns tools.p3-fixtures.binw
  "Little-endian typed binary for the preparation scripts: element encoders
   and the buffer packer that gives every bufferView a byte-precise extent.
   validate.clj reads the same bytes through its own readers."
  (:import [java.io ByteArrayOutputStream]
           [java.nio ByteBuffer ByteOrder]))


(defn buffer
  "A little-endian byte buffer of n bytes."
  ^ByteBuffer [n]
  (doto (ByteBuffer/allocate (int n)) (.order ByteOrder/LITTLE_ENDIAN)))


(defn- bytes-of
  ^bytes [^ByteBuffer bb]
  (.array bb))


(defn f32
  "x rounded once to binary32."
  ^double [x]
  (double (float x)))


(defn f32s
  "Every number of xs as a little-endian f32."
  ^bytes [xs]
  (let [bb (buffer (* 4 (count xs)))]
    (doseq [x xs]
      (.putFloat bb (float x)))
    (bytes-of bb)))


(defn u16s
  "Every number of xs as a little-endian unsigned 16-bit word."
  ^bytes [xs]
  (let [bb (buffer (* 2 (count xs)))]
    (doseq [^long x xs]
      (when-not (<= 0 x 65535)
        (throw (ex-info "value does not fit u16" {:value x})))
      (.putShort bb (unchecked-short x)))
    (bytes-of bb)))


(defn f64s
  "Every number of xs as a little-endian f64."
  ^bytes [xs]
  (let [bb (buffer (* 8 (count xs)))]
    (doseq [x xs]
      (.putDouble bb (double x)))
    (bytes-of bb)))


(defn f16-bits
  "x as the 16 bits of an IEEE binary16, rounded once from binary32 to
   nearest, ties to even. Refuses a value that is not finite."
  ^long [x]
  (let [f (Float/floatToRawIntBits (float x))
        sign (bit-shift-right (bit-and f 0x80000000) 16)
        exponent (bit-and (bit-shift-right f 23) 0xFF)
        fraction (bit-and f 0x7FFFFF)]
    (when (= 0xFF exponent)
      (throw (ex-info "no binary16 for a nonfinite value" {:value x})))
    (if (zero? exponent)
      sign
      (let [e (- exponent 127)]
        (if (>= e -14)
          (let [base (+ (bit-shift-left (+ e 15) 10) (bit-shift-right fraction 13))
                remainder (bit-and fraction 0x1FFF)]
            (+ sign (if (or (> remainder 0x1000)
                            (and (= remainder 0x1000) (odd? base)))
                      (inc base)
                      base)))
          (let [mantissa (bit-or 0x800000 fraction)
                shift (- -1 e)
                quotient (bit-shift-right mantissa shift)
                remainder (bit-and mantissa (dec (bit-shift-left 1 shift)))
                half (bit-shift-left 1 (dec shift))]
            (+ sign (if (or (> remainder half)
                            (and (= remainder half) (odd? quotient)))
                      (inc quotient)
                      quotient))))))))


(defn f16s
  "Every number of xs as a little-endian binary16."
  ^bytes [xs]
  (u16s (map f16-bits xs)))


(defn u8s
  ^bytes [xs]
  (byte-array (map int xs)))


(defn zeros
  ^bytes [n]
  (byte-array n))


(defn concat-bytes
  "The byte arrays of arrays end to end."
  ^bytes [arrays]
  (let [arrays (vec arrays)
        sizes (mapv #(alength ^bytes %) arrays)
        out (byte-array (reduce + sizes))]
    (loop [i 0 offset 0]
      (when (< i (count arrays))
        (let [n (sizes i)]
          (System/arraycopy ^bytes (arrays i) 0 out offset n)
          (recur (inc i) (+ offset n)))))
    out))


(defn interleave-rows
  "One row per element of xs: (encode x) gives its bytes, all of the same
   length."
  ^bytes [encode xs]
  (let [rows (mapv encode xs)
        width (alength ^bytes (first rows))
        _ (doseq [^bytes row rows]
            (when-not (= width (alength row))
              (throw (ex-info "row widths differ" {:widths (map #(alength ^bytes %) rows)}))))
        out (byte-array (* width (count rows)))]
    (doseq [i (range (count rows))]
      (System/arraycopy ^bytes (rows i) 0 out (* i width) width))
    out))


(defn pack
  "Lay items out in one buffer, each starting at a multiple of its :align.
   An item is {:data byte[] :align long :target int :stride int}; :target,
   :stride and :align (default 4) are optional. Answers the buffer bytes,
   padded with zeros to a multiple of four, and one view per item with its
   byte offset and length."
  [items]
  (let [out (ByteArrayOutputStream.)
        views (mapv (fn [{:keys [data align target stride]}]
                      (let [align (or align 4)
                            before (.size out)
                            pad (mod (- before) align)
                            _ (.write out (zeros pad) 0 pad)
                            offset (+ before pad)]
                        (.write out data 0 (alength ^bytes data))
                        (cond-> {:byteOffset offset :byteLength (alength ^bytes data)}
                          target (assoc :target target)
                          stride (assoc :byteStride stride))))
                    items)
        bytes (.toByteArray out)
        tail (mod (- (alength ^bytes bytes)) 4)
        bytes (if (pos? tail) (into-array Byte/TYPE (concat bytes (zeros tail))) bytes)]
    {:bytes bytes :views views}))
