;; Run from the repository root:
;; clojure -Sdeps '{:aliases {:fixture {:extra-paths ["test"]}}}' -M:fixture tools/generate-p3-u1-codec-fixtures.clj
(require '[clojure.java.io :as io]
         '[dao.jing :as jing]
         '[dao.nao.wgpu.flat-codec :as codec]
         '[dao.nao.wgpu.flat-codec-test :as fixtures])


(def directory (io/file "test/fixtures/postgraphics/v11/p3-u1"))


(defn encode!
  [commands]
  (let [{:keys [bytes refusal]} (codec/encode commands)]
    (when refusal
      (throw (ex-info "Fixture encoding refused" {:refusal refusal})))
    bytes))


(let [golden (encode! fixtures/golden)
      blob (encode! [fixtures/blob-command])
      payloads (into (sorted-map)
                     (assoc (fixtures/negatives golden blob)
                            "mixed" golden
                            "blob" blob
                            "empty" (encode! [])))]
  (.mkdirs directory)
  (doseq [[name payload] payloads]
    (with-open [out (io/output-stream (io/file directory (str name ".bin")))]
      (.write out ^bytes payload)))
  (spit (io/file directory "SHA256SUMS")
        (apply str (for [[name payload] payloads]
                     (str (jing/sha256-bytes payload) "  " name ".bin\n")))))
