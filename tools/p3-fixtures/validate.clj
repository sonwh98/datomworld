(ns tools.p3-fixtures.validate
  "The loader-free acceptance of every P3 offline fixture. Run from the
   worktree root:

     clojure -M -e '(load-file \"tools/p3-fixtures/validate.clj\")'

   Every fixture is read with plain byte reads and clojure.edn — never
   through an importer, a decoder or a store. The exit code is 0 when every
   check holds and 1 otherwise; the printed summary table is the acceptance
   evidence. tools/p3-fixtures is not on the classpath: this entry loads the
   tool's own libraries from its directory, in dependency order."
  (:require [clojure.edn :as edn]
            [clojure.string :as str])
  (:import [java.io File]
           [java.nio ByteBuffer ByteOrder]))


(let [directory (.getParent (java.io.File. *file*))]
  (doseq [library ["common" "binr" "verify" "verify_gltf" "verify_video"]]
    (load-file (str directory "/lib/" library ".clj")))
  ;; The libraries are loaded by name above; alias them for the checks
  ;; below. require finds each namespace already loaded, so nothing needs
  ;; the compile-time classpath.
  (doseq [library '[tools.p3-fixtures.common
                    tools.p3-fixtures.verify
                    tools.p3-fixtures.verify-gltf
                    tools.p3-fixtures.verify-video]]
    (require library))
  (alias 'common 'tools.p3-fixtures.common)
  (alias 'verify 'tools.p3-fixtures.verify)
  (alias 'verify-gltf 'tools.p3-fixtures.verify-gltf)
  (alias 'verify-video 'tools.p3-fixtures.verify-video))


(def ^:dynamic *workload*
  "Which manifest's checks are being recorded: \"B\" or \"C\"."
  nil)


(defn- one
  "Record one check of the current workload."
  ([group id ok]
   (one group id ok nil))
  ([group id ok detail]
   (verify/check group [*workload* id] ok detail)))


(defn- dir-of
  [workload]
  (common/absolute (if (= "B" workload) common/gltf-dir common/video-dir)))


(defn- read-edn
  "The one EDN value of a fixture file. clojure.edn refuses comment lines,
   so the generated ;; header is stripped before reading."
  [file]
  (edn/read-string
    (str/join "\n" (remove #(str/starts-with? (str/trim %) ";")
                           (str/split-lines (slurp file))))))


;; ---------------------------------------------------------------------------
;; What every manifest must pass
;; ---------------------------------------------------------------------------

(defn- check-manifest
  "The checks every fixture manifest must pass: exactly the listed files on
   disk, addresses that reproduce, aliases that resolve, numeric hygiene
   and the pinned tool revision."
  [manifest]
  (let [directory (dir-of (:workload manifest))
        files (verify/files-under directory)
        sources (:sources manifest)]
    (binding [verify/*root* directory]
      (doseq [[rel {:keys [kind address bytes]}] sources]
        (binding [verify/*file* rel]
          (let [file (File. verify/*root* rel)]
            (one :source [rel :present] (.isFile file))
            (when (.isFile file)
              (let [bs (verify/read-bytes rel)]
                (one :source [rel :bytes] (= bytes (alength bs))
                     {:declared bytes :file (alength bs)})
                (cond
                  (= :edn kind)
                  (let [value (read-edn (str verify/*root* "/" rel))]
                    (one :source [rel :address] (= address (verify/edn-address value)))
                    (one :source [rel :hygiene] (empty? (verify/unhygienic value))
                         {:unhygienic (verify/unhygienic value)}))

                  (= :binary kind)
                  (one :source [rel :address] (= address (verify/bytes-address bs)))))))))
      (one :manifest :files
           (= (conj (set (keys sources)) "manifest.edn") (set files))
           {:listed (count sources) :on-disk (dec (count files))})
      (doseq [[alias {:keys [address file at]}] (:aliases manifest)]
        (let [path (str verify/*root* "/" file)
              kind (get-in sources [file :kind])]
          (cond
            (not (.isFile (File. path))) (one :alias alias :file false)

            (= :binary kind)
            (one :alias alias :resolves
                 (and (empty? (vec at))
                      (= address (verify/bytes-address (verify/read-bytes file)))))

            :else
            (one :alias alias :resolves
                 (= address (verify/edn-address (verify/at (read-edn path) at)))))))
      (doseq [[rel pinned] (:files (:tool manifest))]
        (one :tool [rel :pinned]
             (= pinned (verify/bytes-address (common/read-bytes rel)))))
      (one :tool :revision
           (= (:revision (:tool manifest)) (common/tool-revision))))))


;; ---------------------------------------------------------------------------
;; Workload B specifics
;; ---------------------------------------------------------------------------

(defn- closure-chain
  "The prototype chain of a scoped World through a closure map: the
   prototypes each root instance names, until one repeats (a cycle) or
   none resolves (open). Scoped form (v11 §2.1:56): :roots holds node ids
   and the nodes live once under :nodes."
  [world closures]
  (loop [at world seen #{} chain []]
    (let [root-id (first (:roots at))
          node (get-in at [:nodes root-id])
          prototype (:prototype node)]
      (if (nil? prototype)
        {:chain chain :cycle? false}
        (if (contains? seen prototype)
          {:chain (conj chain prototype) :cycle? true}
          (if-let [next-world (get closures prototype)]
            (recur next-world (conj seen prototype) (conj chain prototype))
            {:chain (conj chain prototype) :cycle? false}))))))


(defn- every-finite
  "Whether every f64/f32 in bytes is finite."
  [^bytes bytes width read]
  (let [bb (doto (ByteBuffer/wrap bytes) (.order ByteOrder/LITTLE_ENDIAN))
        n (quot (alength bytes) width)]
    (loop [i 0]
      (or (= i n)
          (and (Double/isFinite (read bb (* width i)))
               (recur (inc i)))))))


(defn- finite-f64
  [^bytes bytes]
  (every-finite bytes 8 #(.getDouble ^ByteBuffer %1 %2)))


(defn- finite-f32
  [^bytes bytes]
  (every-finite bytes 4 #(double (.getFloat ^ByteBuffer %1 %2))))


(defn- normals-unit
  "Whether every golden normal in skin.bin is unit within 1e-4."
  [^bytes skin n vector-entry]
  (let [bb (doto (ByteBuffer/wrap skin) (.order ByteOrder/LITTLE_ENDIAN))
        vertex-count (quot vector-entry 12)]
    (every? (fn [entry]
              (every? (fn [v]
                        (let [offset (+ (* (+ n entry) vector-entry) (* 12 v))
                              x (.getFloat bb offset)
                              y (.getFloat bb (+ offset 4))
                              z (.getFloat bb (+ offset 8))
                              norm (Math/sqrt (+ (* x x) (* y y) (* z z)))]
                          (<= (Math/abs (- 1.0 norm)) 1e-4)))
                      (range vertex-count)))
            (range n))))


(defn- gltf-buffers
  "The buffer map of a pre-parsed glTF document: buffer index to the bytes
   of each :uri, resolved relative to the document's file. A buffer whose
   file is missing or unreadable is absent from the map, so the rules
   report it."
  [document document-rel]
  (let [dir (str/replace document-rel #"/[^/]*$" "")]
    (into {}
          (keep-indexed
            (fn [i buffer]
              (when-let [uri (:uri buffer)]
                (let [rel (if (seq dir) (str dir "/" uri) uri)
                      bs (try (verify/read-bytes rel) (catch Exception _ nil))]
                  (when bs [i bs]))))
            (:buffers document)))))


(defn- check-gltf
  [manifest]
  (binding [verify/*root* (dir-of "B")]
    ;; the pre-parsed document satisfies the glTF 2.0 rules
    (let [document (verify/slurp-edn "asset/fox.gltf.edn")
          issues (verify-gltf/gltf-issues document (gltf-buffers document "asset/fox.gltf.edn"))]
      (one :document :gltf-rules (empty? issues) issues))
    ;; the misaligned negative breaks exactly one rule
    (let [negative (verify/slurp-edn "negative/misaligned-buffer.edn")
          document (:document negative)
          issues (verify-gltf/gltf-issues document (gltf-buffers document "negative/misaligned-buffer.edn"))
          rules (set (map first issues))]
      (one :negative :misaligned-defect (= rules #{:accessor-misaligned}) {:rules rules})
      (one :negative :misaligned-expected (= :accessor-misaligned (:reason (:expected negative)))
           (:expected negative)))
    ;; the cycle negative carries its cycle and nothing else
    (let [negative (verify/slurp-edn "negative/cycle-prototype.edn")
          result (closure-chain (:world negative) (:closure negative))]
      (one :negative :cycle (:cycle? result) result)
      (one :negative :cycle-chain (= (:chain result) (get-in negative [:expected :evidence :chain]))
           {:chain (:chain result) :expected (get-in negative [:expected :evidence :chain])})
      (one :negative :cycle-reason (= :composition-cycle (:reason (:expected negative)))))
    ;; the golden extents and contents
    (let [pose (verify/slurp-edn "golden/pose.edn")
          joints (verify/read-bytes "golden/joints.bin")
          skin (verify/read-bytes "golden/skin.bin")
          entries (:entries pose)
          n (count entries)
          order (:order (:joint-matrices pose))
          joint-entry (* 16 8 (count order))
          vertex-count (reduce + (map second (:vertex-order (:skin pose))))
          vector-entry (* 3 4 vertex-count)]
      (one :golden :entries (= 6 n) {:entries n})
      (one :golden :joints-bytes (= (* n joint-entry) (alength joints))
           {:declared (* n joint-entry) :bytes (alength joints)})
      (one :golden :skin-bytes (= (* 2 n vector-entry) (alength skin))
           {:declared (* 2 n vector-entry) :bytes (alength skin)})
      (one :golden :vertex-count
           (= (* n vector-entry) (get-in pose [:skin :sections :positions :byte-length])))
      (doseq [{:keys [id joint-matrices positions normals]} entries
              [key extent] [[:joint-matrices joint-matrices]
                            [:positions positions]
                            [:normals normals]]
              :let [bytes (if (= key :joint-matrices) joints skin)]]
        (one :golden [id key]
             (<= (+ (:byte-offset extent) (:byte-length extent)) (alength bytes))
             {:offset (:byte-offset extent) :length (:byte-length extent)
              :bytes (alength bytes)}))
      (one :golden :joints-finite (finite-f64 joints))
      (one :golden :skin-finite (finite-f32 skin))
      (one :golden :normals-unit (normals-unit skin n vector-entry)))))


;; ---------------------------------------------------------------------------
;; Workload C specifics
;; ---------------------------------------------------------------------------

(defn- check-video
  [manifest]
  (binding [verify/*root* (dir-of "C")]
    (verify-video/video-issues one manifest)))


;; ---------------------------------------------------------------------------
;; The report and the exit code
;; ---------------------------------------------------------------------------

(defn- run!
  []
  (binding [verify/*report* []]
    (let [gltf-file (str (dir-of "B") "/manifest.edn")
          video-file (str (dir-of "C") "/manifest.edn")
          gltf-manifest (read-edn gltf-file)
          video-manifest (read-edn video-file)]
      (binding [*workload* "B"]
        (check-manifest gltf-manifest)
        (check-gltf gltf-manifest))
      (binding [*workload* "C"]
        (check-manifest video-manifest)
        (check-video video-manifest))
      (let [checks verify/*report*
            failures (filterv (complement :ok) checks)
            groups (sort-by str (distinct (map :group checks)))
            rows (map (fn [group]
                        (let [mine (filter #(= group (:group %)) checks)
                              bad (count (filter (complement :ok) mine))]
                          [group (count mine) bad]))
                      groups)]
        (println)
        (println "P3 offline fixtures — loader-free validation (v11 §9 \"P3 offline fixtures\")")
        (println "gltf  manifest address " (verify/edn-address gltf-manifest))
        (println "video manifest address " (verify/edn-address video-manifest))
        (println)
        (println (verify/table ["check-group" "checks" "failed"] rows [26 8 8]))
        (when (seq failures)
          (println)
          (println "FAILED CHECKS")
          (doseq [{:keys [group id file detail]} failures]
            (println " -" group (pr-str id) (when file (str "(" file ")"))
                     (when detail (pr-str detail)))))
        (println)
        (println "TOTAL checks" (count checks) "failed" (count failures))
        (println "RESULT" (if (seq failures) "FAIL" "PASS"))
        (if (seq failures) (System/exit 1) (System/exit 0))))))


(run!)
