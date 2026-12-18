(ns tools.p3-fixtures.verify
  "The loader-free validation of every P3 offline fixture.

   It reads each file with slurp or a plain byte read and clojure.edn, never
   through an importer, a decoder or a store, and records one check per
   claim it can test:

   * the preparation tool's revision still reproduces;
   * every fixture file's Jing address reproduces from its bytes, and the
     manifest lists exactly the files that exist;
   * every readable alias resolves to a value with the address it claims;
   * every EDN value is a fixed point of the §2.1 numeric normalization;
   * every binary extent matches its declared element count, and the data
     in it satisfies the declared rules (glTF 2.0 structure, rig, skin,
     animation, video planes);
   * the golden outputs reproduce from the fixtures' own bytes through
     code written here, apart from the preparation tool;
   * each deliberate negative carries its defect, and only that defect."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [dao.jing :as jing])
  (:import [java.io File]
           [java.nio.file Files Paths]))


(def safe-integer-max 9007199254740991)


(def ^:dynamic *report*
  "The checks recorded so far, oldest first."
  [])


(def ^:dynamic *root*
  "The manifest-relative directory of the fixture set being checked."
  nil)


(def ^:dynamic *file*
  "The file a check belongs to, when it belongs to one."
  nil)


;; ---------------------------------------------------------------------------
;; Reading, without a loader
;; ---------------------------------------------------------------------------

(defn- path
  [rel]
  (.getAbsolutePath (File. ^String *root* ^String rel)))


(defn slurp-edn
  "The one value of a fixture EDN file, read with clojure.edn. clojure.edn
   refuses comment lines, so the generated ;; header is stripped first."
  [rel]
  (edn/read-string
    (str/join "\n" (remove #(str/starts-with? (str/trim %) ";")
                           (str/split-lines (slurp (path rel)))))))


(defn read-bytes
  "The bytes of a fixture file."
  ^bytes [rel]
  (Files/readAllBytes (Paths/get (path rel) (make-array String 0))))


(defn files-under
  "Every file below directory, as paths relative to it, sorted."
  [directory]
  (->> (file-seq (File. directory))
       (filter #(.isFile ^File %))
       (map #(.toString (.relativize (.toPath (File. directory)) (.toPath ^File %))))
       sort
       vec))


;; ---------------------------------------------------------------------------
;; Checks
;; ---------------------------------------------------------------------------

(defn check
  "Record one check and answer whether it holds. group names the kind of
   claim, id the particular one, detail the evidence of a failure."
  ([group id ok]
   (check group id ok nil))
  ([group id ok detail]
   (set! *report* (conj *report* {:group group
                                  :id id
                                  :file *file*
                                  :ok (boolean ok)
                                  :detail detail}))
   (boolean ok)))


(defn checks
  "True when every check of group about id holds against problems, a
   sequence of [rule evidence]; records one check per rule otherwise."
  [group id problems]
  (if (seq problems)
    (do (doseq [[rule evidence] problems]
          (check group [id rule] false evidence))
        false)
    (check group id true nil)))


(defn failures
  []
  (filterv (complement :ok) *report*))


;; ---------------------------------------------------------------------------
;; Numeric hygiene and Jing addresses
;; ---------------------------------------------------------------------------

(defn unhygienic
  "The numbers of v that the §2.1 normalization would change or refuse:
   an integral double, a negative zero, a nonfinite value, a rational or a
   number beyond the safe integer magnitude. Empty for a fixed point."
  [v]
  (letfn [(bad-number?
            [x]
            (cond
              (ratio? x) true
              (instance? clojure.lang.BigInt x) true
              (integer? x) (> (Math/abs (long x)) safe-integer-max)
              (instance? Double x)
              (let [d ^double x]
                (or (not (Double/isFinite d))
                    (== d (Math/rint d))
                    (and (zero? d) (neg? (/ 1.0 d)))
                    (> (Math/abs d) (double safe-integer-max))))
              (number? x) true
              :else false))
          (walk
            [x found]
            (cond
              (number? x) (if (bad-number? x) (conj found x) found)
              (ratio? x) (conj found x)
              (map? x) (reduce-kv (fn [a k value] (walk value (walk k a))) found x)
              (vector? x) (reduce (fn [a e] (walk e a)) found x)
              (set? x) (reduce (fn [a e] (walk e a)) found x)
              (sequential? x) (reduce (fn [a e] (walk e a)) found x)
              :else found))]
    (walk v [])))


(defn edn-address
  "The Jing address of an EDN fixture as read."
  [value]
  (jing/segment-key value))


(defn bytes-address
  [^bytes bytes]
  (jing/segment-key bytes))


(defn at
  "The value at a path into a fixture value."
  [value path]
  (get-in value (vec path)))


;; ---------------------------------------------------------------------------
;; The report
;; ---------------------------------------------------------------------------

(defn short
  "The first n characters of an address's digest."
  [address n]
  (let [digest (jing/segment-digest address)]
    (str (subs digest 0 n) (when (> (count digest) n) "…"))))


(defn- pad
  [text width left?]
  (let [text (str text)
        gap (max 0 (- width (count text)))]
    (if left? (str text (apply str (repeat gap " "))) (str (apply str (repeat gap " ")) text))))


(defn table
  "Plain-text rows: headings, then each row right-aligned in its numeric
   columns and left-aligned otherwise."
  [headings rows widths]
  (str (str/join "  " (map (fn [h w] (pad h w false)) headings widths)) "\n"
       (str/join "\n"
                 (map (fn [row]
                        (str/join "  " (map (fn [cell w]
                                              (pad cell w (not (number? cell))))
                                            row
                                            widths)))
                      rows))))
