(ns dao.postgraphics.p3-plane-probe
  "Export the shared WGSL, physical upload commands and validated CPU-oracle
   slices for the direct-wgpu test. Run at the repo root:
   clojure -M test/dao/postgraphics/p3_plane_probe.clj
   cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features test-readback --test p3_plane_media -- --nocapture"
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [dao.nao.wgpu.command :as command]
            [dao.stream.base64 :as base64]
            [yang.postgraphics.wgpu.shaders.media :as shader])
  (:import [java.nio.file Files]
           [java.util Arrays]))


(def ^:private root (io/file "test/fixtures/postgraphics/v11/p3/video"))
(def ^:private output (io/file "target/p3-plane-media"))


(def ^:private sdr-sets
  ["nv12-bt709-sdr" "nv12-bt709-sdr-full" "nv12-bt709-sdr-alpha" "p010-bt709-sdr-padded"])


(defn- fixture-bytes
  [path]
  (Files/readAllBytes (.toPath (io/file root path))))


(defn- slice
  [{:keys [file byte-offset byte-length]}]
  (let [data (fixture-bytes file)
        end (+ byte-offset byte-length)]
    (assert (<= 0 byte-offset end (alength data)) file)
    (Arrays/copyOfRange data (int byte-offset) (int end))))


(defn- write-bytes!
  [dir file data]
  (with-open [stream (io/output-stream (io/file dir file))]
    (.write stream ^bytes data)))


(defn- export-frame!
  [group descriptor-file]
  (let [{:keys [index descriptor conversion planes golden external]} (edn/read-string (slurp descriptor-file))
        storage (get-in conversion [:delivered :storage])
        name (str group "/f" index)
        dir (io/file output name)
        by-role (into {} (map (juxt :role identity)) planes)]
    (.mkdirs dir)
    (spit (io/file dir "shader.wgsl") (shader/sdr-wgsl storage descriptor))
    (write-bytes! dir "oracle.rgba" (slice (:encoded golden)))
    (when (= :opaque (:alpha descriptor))
      (write-bytes! dir "external.rgba" (slice (:delivered (first external)))))
    (spit (io/file dir "planes.txt")
          (str/join "\n"
                    (for [[slot role] (map-indexed vector [:luma :chroma :alpha])
                          :let [{:keys [file stride]} (by-role role)]
                          :when file]
                      (let [c (command/normalize
                                (command/plane-resource
                                  {:dao.nao.wgpu/epoch 1 :dao.nao.wgpu/id role
                                   :dao.nao.wgpu/request [(inc slot) 0]
                                   :dao.nao.wgpu/next-revision [1 0]}
                                  {:storage storage :extent (:extent descriptor)
                                   :role role :stride stride :data (fixture-bytes file)}))
                            [width height] (:dao.nao.wgpu/extent c)]
                        (write-bytes! dir (str slot ".bin") (base64/decode (:dao.nao.wgpu/data c)))
                        (str/join " " [(clojure.core/name (:dao.nao.wgpu/format c)) width height
                                       (get-in c [:dao.nao.wgpu/layout :bytes-per-row])])))))
    name))


(let [frames (for [group sdr-sets
                   file (sort (.listFiles (io/file root "sets" group)))
                   :when (str/ends-with? (.getName file) ".sample.edn")]
               (export-frame! group file))]
  (spit (io/file output "frames.txt") (str/join "\n" frames))
  (println "Exported" (count frames) "SDR frames to" (str output)))
