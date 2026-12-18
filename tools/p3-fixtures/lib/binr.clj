(ns tools.p3-fixtures.binr
  "Little-endian readers for the validation script. Written apart from the
   preparation writer on purpose: the two share no code, so a slip in one
   cannot hide in the other."
  (:import [java.nio ByteBuffer ByteOrder]))


(defn view
  "A read-only little-endian view of bytes."
  ^ByteBuffer [^bytes bytes]
  (doto (ByteBuffer/wrap bytes) (.order ByteOrder/LITTLE_ENDIAN)))


(defn f32-at
  "The binary32 at byte offset, widened to a double."
  ^double [^ByteBuffer buffer ^long offset]
  (.getFloat buffer offset))


(defn f64-at
  ^double [^ByteBuffer buffer ^long offset]
  (.getDouble buffer offset))


(defn u16-at
  ^long [^ByteBuffer buffer ^long offset]
  (bit-and 0xFFFF (.getShort buffer offset)))


(defn u8-at
  ^long [^ByteBuffer buffer ^long offset]
  (bit-and 0xFF (.get buffer offset)))


(defn f16-value
  "The double of the 16 bits h of an IEEE binary16."
  ^double [h]
  (let [h (bit-and 0xFFFF h)
        sign (if (zero? (bit-and h 0x8000)) 1.0 -1.0)
        exponent (bit-shift-right (bit-and h 0x7C00) 10)
        fraction (bit-and h 0x3FF)]
    (cond
      (zero? exponent) (* sign (* fraction 5.960464477539063E-8))
      (= 31 exponent) (* sign (if (zero? fraction) ##Inf ##NaN))
      :else (* sign (* (+ 1.0 (* fraction 9.765625E-4))
                       (Math/pow 2.0 (- exponent 15)))))))


(defn f16-at
  "The binary16 at byte offset, widened to a double."
  ^double [^ByteBuffer buffer ^long offset]
  (f16-value (.getShort buffer offset)))


(defn f32-bits-at
  "The raw binary32 bits at byte offset."
  ^long [^ByteBuffer buffer ^long offset]
  (bit-and 0xFFFFFFFF (.getInt buffer offset)))


(defn rows
  "The elements of a typed array as a vector of vectors: count rows of
   arity components, each component-size bytes, the first at byte-offset
   and the rest byte-stride apart. :element is :f16, :f32, :f64, :u16 or
   :u8.
   Refuses (throws) an extent that runs past the bytes."
  [bytes {:keys [byte-offset byte-stride component-size arity count element]}]
  (let [buffer (view bytes)
        last (+ byte-offset (* (dec count) byte-stride) (* arity component-size))
        read (case element
               :f32 f32-at
               :f64 f64-at
               :u16 u16-at
               :u8 u8-at
               :f16 f16-at)]
    (when (> last (alength ^bytes bytes))
      (throw (ex-info "typed array runs past its buffer"
                      {:last last :bytes (alength ^bytes bytes)})))
    (vec (for [i (range count)]
           (vec (for [c (range arity)]
                  (read buffer (+ byte-offset (* i byte-stride) (* c component-size)))))))))


(defn numbers
  "The components of a typed array as one flat vector."
  [bytes extent]
  (vec (mapcat identity (rows bytes extent))))


(defn slice-bytes
  "The bytes from offset (inclusive) to offset + length (exclusive)."
  ^bytes [^bytes bytes ^long offset ^long length]
  (when (or (neg? offset) (neg? length) (> (+ offset length) (alength bytes)))
    (throw (ex-info "byte range runs past its buffer"
                    {:offset offset :length length :bytes (alength bytes)})))
  (let [out (byte-array length)]
    (System/arraycopy bytes offset out 0 length)
    out))
