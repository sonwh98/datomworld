(ns wgpu-p3-plane-oracle
  "Check the SDR plane data emitted by the composer against the P3 CPU oracle.
   Run with clojure -M tools/wgpu_p3_plane_oracle.clj <fixture-worktree>.
   This probe exercises plane transfer and conversion. A workload renderer
   must separately establish scene composition and final pixel parity."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [dao.nao.wgpu.mock :as mock]
            [dao.stream.base64 :as base64]
            [yang.postgraphics.wgpu.composer :as composer])
  (:import [java.nio.file Files]))

(defn- fixture-bytes [root path]
  (Files/readAllBytes (.toPath (io/file root path))))

(defn- plane-command [root {:keys [extent file buffer format stride]}]
  (let [[width height] extent
        ;; P010 UV is a pair of adjacent R16Uint words per chroma position.
        [width format] (if (= :rg16uint format) [(* 2 width) :r16uint] [width format])]
    {:dao.nao.wgpu/op :dao.nao.wgpu/resource
     :dao.nao.wgpu/action :put :dao.nao.wgpu/kind :texture
     :dao.nao.wgpu/id buffer :dao.nao.wgpu/next-revision [1 0]
     :dao.nao.wgpu/extent [width height 1] :dao.nao.wgpu/format format
     :dao.nao.wgpu/usage #{:copy-dst :sampled}
     :dao.nao.wgpu/data (fixture-bytes root file)
     :dao.nao.wgpu/layout {:bytes-per-row stride :rows-per-image height}}))

(defn- check-sample [root schema decode-frame encoded-mismatch path]
  (let [{:keys [descriptor planes golden id]} (edn/read-string (slurp path))
        start (mock/open 1)
        commands (:commands (composer/link (:boundary start)
                                          {:epoch 1 :setup (mapv (partial plane-command root) planes)}))
        result (mock/replay start commands)
        submitted (filter #(= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %))
                          (mapcat :facts (:trace result)))
        _ (when-not (= (count planes) (count submitted))
            (throw (ex-info "Fixture plane command was not submitted" {:id id :trace (:trace result)})))
        by-id (into {} (map (juxt :dao.nao.wgpu/id identity)) commands)
        plane-data (into {} (map (fn [{:keys [buffer role]}]
                                   [role (base64/decode (:dao.nao.wgpu/data (by-id buffer)))])) planes)
        layout (into {} (map (fn [{:keys [role buffer] :as plane}]
                               [role (assoc plane :stride (get-in by-id [buffer :dao.nao.wgpu/layout :bytes-per-row]))]))
                     planes)
        decoded (decode-frame schema descriptor layout plane-data)
        {:keys [file byte-offset byte-length]} (:encoded golden)
        result (encoded-mismatch (get-in schema [:transfers :sdr]) (fixture-bytes root file)
                                 byte-offset byte-length (partition 4 decoded))]
    (println id result)
    (when (> (:max-delta result) 2)
      (throw (ex-info "Plane conversion differs from the SDR golden" (assoc result :id id))))))

(defn- run [worktree]
  (doseq [name ["common" "binr" "verify" "verify_video"]]
    (load-file (str (io/file worktree "tools/p3-fixtures/lib" (str name ".clj")))))
  (let [root (io/file worktree "test/fixtures/postgraphics/v11/p3/video")
        schema (edn/read-string (slurp (io/file root "media/colour-facts.edn")))
        decode-frame (ns-resolve 'tools.p3-fixtures.verify-video 'decode-frame)
        encoded-mismatch (ns-resolve 'tools.p3-fixtures.verify-video 'encoded-mismatch)
        fixtures (for [set ["nv12-bt709-sdr" "p010-bt709-sdr-padded"]
                       file (sort-by str (file-seq (io/file root "sets" set)))
                       :when (.endsWith (.getName file) ".sample.edn")]
                   file)]
    (when (empty? fixtures)
      (throw (ex-info "No SDR plane fixtures found" {:root root})))
    (doseq [fixture fixtures]
      (check-sample root schema decode-frame encoded-mismatch fixture))
    (println (count fixtures) "SDR fixture samples passed the plane oracle")))

(run (first *command-line-args*))
