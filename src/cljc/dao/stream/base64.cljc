(ns dao.stream.base64
  "The strict Base64 codec of the raw datagram layer
   (docs/design/dao.stream.datagram.md 2): padded standard alphabet, no
   whitespace, no URL-safe alphabet, the empty string for zero bytes.

   Table B portable implementation (docs/design/dao.stream.host-boundary.md):
   Pure, deterministic codec over dao.host.bytes without any host library
   (replaces goog.crypt.base64, dart:convert base64Encode/Decode, and java.util.Base64).
   Nothing here knows a datagram: it is bytes in, text out, and the exact
   inverse under text?."
  (:require
    [dao.host.bytes :as bytes]))


(def ^:private ^String alphabet
  "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/")


#?(:cljd
   (def ^:private text-pattern
     "Padded standard-alphabet Base64, anchored at both ends:
      no whitespace, no URL-safe alphabet. A length-4k tail is 4 alphabet characters,
      a length-4k+2 tail is two characters and two pads, a length-4k+3 tail is three
      characters and one pad, and no other shape is text."
     #"^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?$")
   :clj nil
   :cljs
   (def ^:private text-pattern
     "Padded standard-alphabet Base64, anchored at both ends:
      no whitespace, no URL-safe alphabet. A length-4k tail is 4 alphabet characters,
      a length-4k+2 tail is two characters and two pads, a length-4k+3 tail is three
      characters and one pad, and no other shape is text."
     #"^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?$"))


#?(:cljd
   (def ^:private decode-table
     (let [tbl (into {} (map-indexed (fn [idx ch] [ch idx]) alphabet))]
       tbl))
   :clj
   (def ^:private encode-chars
     (.toCharArray alphabet))
   :cljs
   (def ^:private decode-table
     (let [tbl (into {} (map-indexed (fn [idx ch] [ch idx]) alphabet))]
       tbl)))


#?(:cljd nil
   :clj
   (def ^:private decode-ints
     (let [arr (int-array 128 (int -1))]
       (dotimes [i 64]
         (aset arr (int (.charAt alphabet i)) (int i)))
       arr)))


(defn text?
  "True iff `s` is strict padded standard-alphabet Base64 text, the empty
   string included: exactly what a datagram event's :bytes field carries."
  [s]
  #?(:cljd (and (string? s) (boolean (re-matches text-pattern s)))
     :clj (if-not (string? s)
            false
            (let [^String s s
                  len (.length s)]
              (cond
                (zero? len) true
                (not (zero? (bit-and len 3))) false
                :else
                (let [^ints tbl decode-ints
                      body-end (- len 2)]
                  (loop [i 0]
                    (if (< i body-end)
                      (let [c (int (.charAt s i))]
                        (if (and (< c 128) (>= (aget tbl c) 0))
                          (recur (unchecked-inc i))
                          false))
                      (let [c2 (int (.charAt s body-end))
                            c3 (int (.charAt s (unchecked-inc body-end)))]
                        (if (== c3 61)
                          (or (== c2 61)
                              (and (< c2 128) (>= (aget tbl c2) 0)))
                          (and (< c2 128) (>= (aget tbl c2) 0)
                               (< c3 128) (>= (aget tbl c3) 0))))))))))
     :cljs (and (string? s) (boolean (re-matches text-pattern s)))))


(defn encode
  "The Base64 text of host bytes `bs` (byte[] / Uint8Array / Uint8List):
   the transport representation of a datagram payload on any stream, so
   that a traffic stream survives any dao.stream codec."
  [bs]
  #?(:cljd
     (let [n (bytes/length bs)]
       (if (zero? n)
         ""
         (let [sb (StringBuffer.)
               append! (fn [^String s] (.write ^StringBuffer sb s))
               full-triples (quot n 3)
               remainder (rem n 3)]
           (dotimes [t full-triples]
             (let [i (* t 3)
                   b0 (bytes/get bs i)
                   b1 (bytes/get bs (+ i 1))
                   b2 (bytes/get bs (+ i 2))
                   triple (bit-or (bit-shift-left b0 16)
                                  (bit-shift-left b1 8)
                                  b2)
                   c0 (nth alphabet (bit-and (unsigned-bit-shift-right triple 18) 63))
                   c1 (nth alphabet (bit-and (unsigned-bit-shift-right triple 12) 63))
                   c2 (nth alphabet (bit-and (unsigned-bit-shift-right triple 6) 63))
                   c3 (nth alphabet (bit-and triple 63))]
               (append! (str c0 c1 c2 c3))))
           (when (pos? remainder)
             (let [i (* full-triples 3)]
               (if (= remainder 1)
                 (let [b0 (bytes/get bs i)
                       triple (bit-shift-left b0 16)
                       c0 (nth alphabet (bit-and (unsigned-bit-shift-right triple 18) 63))
                       c1 (nth alphabet (bit-and (unsigned-bit-shift-right triple 12) 63))]
                   (append! (str c0 c1 "==")))
                 (let [b0 (bytes/get bs i)
                       b1 (bytes/get bs (+ i 1))
                       triple (bit-or (bit-shift-left b0 16) (bit-shift-left b1 8))
                       c0 (nth alphabet (bit-and (unsigned-bit-shift-right triple 18) 63))
                       c1 (nth alphabet (bit-and (unsigned-bit-shift-right triple 12) 63))
                       c2 (nth alphabet (bit-and (unsigned-bit-shift-right triple 6) 63))]
                   (append! (str c0 c1 c2 "="))))))
           (.toString ^StringBuffer sb))))

     :clj
     (let [n (int (bytes/length bs))]
       (if (zero? n)
         ""
         (let [^bytes bs bs
               ^chars enc encode-chars
               full-triples (quot n 3)
               full-bytes (* full-triples 3)
               remainder (rem n 3)
               out-len (* (+ full-triples (if (pos? remainder) 1 0)) 4)
               out (char-array out-len)]
           (loop [i 0
                  o 0]
             (when (< i full-bytes)
               (let [b0 (bit-and (int (aget bs i)) 0xff)
                     b1 (bit-and (int (aget bs (unchecked-inc i))) 0xff)
                     b2 (bit-and (int (aget bs (unchecked-add i 2))) 0xff)
                     triple (bit-or (bit-shift-left b0 16)
                                    (bit-shift-left b1 8)
                                    b2)]
                 (aset out o (aget enc (bit-and (unsigned-bit-shift-right triple 18) 63)))
                 (aset out (unchecked-inc o) (aget enc (bit-and (unsigned-bit-shift-right triple 12) 63)))
                 (aset out (unchecked-add o 2) (aget enc (bit-and (unsigned-bit-shift-right triple 6) 63)))
                 (aset out (unchecked-add o 3) (aget enc (bit-and triple 63)))
                 (recur (unchecked-add i 3) (unchecked-add o 4)))))
           (when (pos? remainder)
             (let [o (* full-triples 4)]
               (if (== remainder 1)
                 (let [b0 (bit-and (int (aget bs full-bytes)) 0xff)
                       triple (bit-shift-left b0 16)]
                   (aset out o (aget enc (bit-and (unsigned-bit-shift-right triple 18) 63)))
                   (aset out (unchecked-inc o) (aget enc (bit-and (unsigned-bit-shift-right triple 12) 63)))
                   (aset out (unchecked-add o 2) \=)
                   (aset out (unchecked-add o 3) \=))
                 (let [b0 (bit-and (int (aget bs full-bytes)) 0xff)
                       b1 (bit-and (int (aget bs (unchecked-inc full-bytes))) 0xff)
                       triple (bit-or (bit-shift-left b0 16) (bit-shift-left b1 8))]
                   (aset out o (aget enc (bit-and (unsigned-bit-shift-right triple 18) 63)))
                   (aset out (unchecked-inc o) (aget enc (bit-and (unsigned-bit-shift-right triple 12) 63)))
                   (aset out (unchecked-add o 2) (aget enc (bit-and (unsigned-bit-shift-right triple 6) 63)))
                   (aset out (unchecked-add o 3) \=)))))
           (String/valueOf out))))

     :cljs
     (let [n (bytes/length bs)]
       (if (zero? n)
         ""
         (let [sb (js/Array.)
               append! (fn [s] (.push sb s))
               full-triples (quot n 3)
               remainder (rem n 3)]
           (dotimes [t full-triples]
             (let [i (* t 3)
                   b0 (bytes/get bs i)
                   b1 (bytes/get bs (+ i 1))
                   b2 (bytes/get bs (+ i 2))
                   triple (bit-or (bit-shift-left b0 16)
                                  (bit-shift-left b1 8)
                                  b2)
                   c0 (nth alphabet (bit-and (unsigned-bit-shift-right triple 18) 63))
                   c1 (nth alphabet (bit-and (unsigned-bit-shift-right triple 12) 63))
                   c2 (nth alphabet (bit-and (unsigned-bit-shift-right triple 6) 63))
                   c3 (nth alphabet (bit-and triple 63))]
               (append! (str c0 c1 c2 c3))))
           (when (pos? remainder)
             (let [i (* full-triples 3)]
               (if (= remainder 1)
                 (let [b0 (bytes/get bs i)
                       triple (bit-shift-left b0 16)
                       c0 (nth alphabet (bit-and (unsigned-bit-shift-right triple 18) 63))
                       c1 (nth alphabet (bit-and (unsigned-bit-shift-right triple 12) 63))]
                   (append! (str c0 c1 "==")))
                 (let [b0 (bytes/get bs i)
                       b1 (bytes/get bs (+ i 1))
                       triple (bit-or (bit-shift-left b0 16) (bit-shift-left b1 8))
                       c0 (nth alphabet (bit-and (unsigned-bit-shift-right triple 18) 63))
                       c1 (nth alphabet (bit-and (unsigned-bit-shift-right triple 12) 63))
                       c2 (nth alphabet (bit-and (unsigned-bit-shift-right triple 6) 63))]
                   (append! (str c0 c1 c2 "="))))))
           (.join sb ""))))))


(defn decode
  "The host bytes of Base64 `s`, decoded strictly -- nil, never a throw,
   for anything that is not strict text: a layer that refuses a value
   answers an outcome, and its codec is total like it."
  [s]
  #?(:cljd
     (when (text? s)
       (let [len (count s)]
         (if (zero? len)
           (bytes/alloc 0)
           (let [pad (cond
                       (and (>= len 2) (= \= (nth s (- len 1))) (= \= (nth s (- len 2)))) 2
                       (and (>= len 1) (= \= (nth s (- len 1)))) 1
                       :else 0)
                 out-len (- (* (quot len 4) 3) pad)
                 blocks (quot len 4)
                 byte-vec
                 (loop [b 0
                        acc (transient [])]
                   (if (< b blocks)
                     (let [i (* b 4)
                           c0 (nth s i)
                           c1 (nth s (+ i 1))
                           c2 (nth s (+ i 2))
                           c3 (nth s (+ i 3))
                           v0 (decode-table c0)
                           v1 (decode-table c1)
                           v2 (if (= c2 \=) 0 (decode-table c2))
                           v3 (if (= c3 \=) 0 (decode-table c3))
                           triple (bit-or (bit-shift-left v0 18)
                                          (bit-shift-left v1 12)
                                          (bit-shift-left v2 6)
                                          v3)
                           b0 (bit-and (unsigned-bit-shift-right triple 16) 0xff)
                           b1 (bit-and (unsigned-bit-shift-right triple 8) 0xff)
                           b2 (bit-and triple 0xff)
                           idx (* b 3)]
                       (cond
                         (<= out-len idx)
                         (recur (inc b) acc)

                         (= out-len (+ idx 1))
                         (recur (inc b) (conj! acc b0))

                         (= out-len (+ idx 2))
                         (recur (inc b) (conj! (conj! acc b0) b1))

                         :else
                         (recur (inc b) (conj! (conj! (conj! acc b0) b1) b2))))
                     (persistent! acc)))]
             (bytes/from-vector byte-vec)))))

     :clj
     (when (string? s)
       (let [^String s s
             len (.length s)]
         (cond
           (zero? len) (byte-array 0)
           (not (zero? (bit-and len 3))) nil
           :else
           (let [^ints tbl decode-ints
                 c-last2 (int (.charAt s (- len 2)))
                 c-last1 (int (.charAt s (dec len)))
                 pad (cond
                       (and (== c-last1 61) (== c-last2 61)) 2
                       (== c-last1 61) 1
                       :else 0)
                 out-len (- (* (quot len 4) 3) pad)
                 out (byte-array out-len)
                 full-end (if (zero? pad) len (- len 4))]
             (loop [i 0
                    o 0]
               (if (< i full-end)
                 (let [c0 (int (.charAt s i))
                       c1 (int (.charAt s (unchecked-inc i)))
                       c2 (int (.charAt s (unchecked-add i 2)))
                       c3 (int (.charAt s (unchecked-add i 3)))
                       v0 (if (< c0 128) (aget tbl c0) -1)
                       v1 (if (< c1 128) (aget tbl c1) -1)
                       v2 (if (< c2 128) (aget tbl c2) -1)
                       v3 (if (< c3 128) (aget tbl c3) -1)]
                   (if (neg? (bit-or v0 v1 v2 v3))
                     nil
                     (let [triple (bit-or (bit-shift-left v0 18)
                                          (bit-shift-left v1 12)
                                          (bit-shift-left v2 6)
                                          v3)]
                       (aset out o (unchecked-byte (unsigned-bit-shift-right triple 16)))
                       (aset out (unchecked-inc o) (unchecked-byte (unsigned-bit-shift-right triple 8)))
                       (aset out (unchecked-add o 2) (unchecked-byte triple))
                       (recur (unchecked-add i 4) (unchecked-add o 3)))))
                 (case pad
                   0 out
                   1 (let [c0 (int (.charAt s full-end))
                           c1 (int (.charAt s (unchecked-inc full-end)))
                           c2 (int (.charAt s (unchecked-add full-end 2)))
                           v0 (if (< c0 128) (aget tbl c0) -1)
                           v1 (if (< c1 128) (aget tbl c1) -1)
                           v2 (if (< c2 128) (aget tbl c2) -1)]
                       (when-not (neg? (bit-or v0 v1 v2))
                         (let [triple (bit-or (bit-shift-left v0 18)
                                              (bit-shift-left v1 12)
                                              (bit-shift-left v2 6))]
                           (aset out o (unchecked-byte (unsigned-bit-shift-right triple 16)))
                           (aset out (unchecked-inc o) (unchecked-byte (unsigned-bit-shift-right triple 8)))
                           out)))
                   2 (let [c0 (int (.charAt s full-end))
                           c1 (int (.charAt s (unchecked-inc full-end)))
                           v0 (if (< c0 128) (aget tbl c0) -1)
                           v1 (if (< c1 128) (aget tbl c1) -1)]
                       (when-not (neg? (bit-or v0 v1))
                         (let [triple (bit-or (bit-shift-left v0 18)
                                              (bit-shift-left v1 12))]
                           (aset out o (unchecked-byte (unsigned-bit-shift-right triple 16)))
                           out))))))))))

     :cljs
     (when (text? s)
       (let [len (count s)]
         (if (zero? len)
           (bytes/alloc 0)
           (let [pad (cond
                       (and (>= len 2) (= \= (nth s (- len 1))) (= \= (nth s (- len 2)))) 2
                       (and (>= len 1) (= \= (nth s (- len 1)))) 1
                       :else 0)
                 out-len (- (* (quot len 4) 3) pad)
                 blocks (quot len 4)
                 byte-vec
                 (loop [b 0
                        acc (transient [])]
                   (if (< b blocks)
                     (let [i (* b 4)
                           c0 (nth s i)
                           c1 (nth s (+ i 1))
                           c2 (nth s (+ i 2))
                           c3 (nth s (+ i 3))
                           v0 (decode-table c0)
                           v1 (decode-table c1)
                           v2 (if (= c2 \=) 0 (decode-table c2))
                           v3 (if (= c3 \=) 0 (decode-table c3))
                           triple (bit-or (bit-shift-left v0 18)
                                          (bit-shift-left v1 12)
                                          (bit-shift-left v2 6)
                                          v3)
                           b0 (bit-and (unsigned-bit-shift-right triple 16) 0xff)
                           b1 (bit-and (unsigned-bit-shift-right triple 8) 0xff)
                           b2 (bit-and triple 0xff)
                           idx (* b 3)]
                       (cond
                         (<= out-len idx)
                         (recur (inc b) acc)

                         (= out-len (+ idx 1))
                         (recur (inc b) (conj! acc b0))

                         (= out-len (+ idx 2))
                         (recur (inc b) (conj! (conj! acc b0) b1))

                         :else
                         (recur (inc b) (conj! (conj! (conj! acc b0) b1) b2))))
                     (persistent! acc)))]
             (bytes/from-vector byte-vec)))))))
