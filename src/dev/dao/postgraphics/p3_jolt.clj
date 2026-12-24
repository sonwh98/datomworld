(ns dao.postgraphics.p3-jolt
  "P3 U5 native host leg: replay one emitted batch through dao.nao.wgpu.jolt.

  The ctypes lane hands the bytes to the Rust decoder directly. This lane adds
  the native host seam above it: the Jolt handler reads each command with the
  portable decoder, admits it through the shared boundary, lowers it with
  batch-abi and submits it through the same C entries of the same library.

  One workload per process, as in the ctypes lane: the native ABI numbers the
  epochs of a process's contexts from the device pool, so a second stream in
  one process is stale against a batch that pins epoch 1. The capture row has
  the shape tools/p3-replay.py reads for a lane and lands in DIR/jolt-ID.json.

    JOLT_WGPU_BATCH_LIBRARY=<release dylib> $JOLT_HOME/bin/jolt -Srepro
      -M:jolt:jolt-test src/dev/dao/postgraphics/p3_jolt.clj DIR ID
  "
  (:require [clojure.data.json :as json]
            [clojure.java.io :as io]
            [dao.host.bytes :as bytes]
            [dao.host.hash :as hash]
            [dao.nao.wgpu.device :as gpu]
            [dao.nao.wgpu.flat-codec :as flat]
            [dao.postgraphics.p2-media :as media]
            [dao.stream :as stream]
            [dao.stream.base64 :as base64]))


(def ^:private failures
  [:dao.nao.wgpu/refused :dao.nao.wgpu/lost :dao.nao.wgpu/readback-failed
   :dao.nao.wgpu/acceptance-unknown])


(defn- read-file-bytes
  [path]
  (with-open [in (io/input-stream (io/file path))]
    (.readAllBytes ^java.io.InputStream in)))


(defn- sha-256
  "Lowercase hex of a host byte array's SHA-256."
  [data]
  (apply str (map #(format "%02x" (bit-and 255 %))
                  (bytes/to-vector (hash/sha256-bytes data)))))


(defn- capture
  "Replay one workload through a fresh native stream and describe its readback."
  [directory {:keys [id sha256]}]
  (let [batch (read-file-bytes (str directory "/" id ".dwgb"))
        _ (when-not (= sha256 (sha-256 batch))
            (throw (ex-info "Batch on disk differs from the manifest" {:id id})))
        {:keys [commands refusal]} (flat/decode batch)
        _ (when refusal
            (throw (ex-info "U1 replay decode failed" {:id id :refusal refusal})))
        observed (atom [])
        facts (reify stream/IDaoStreamWriter
                (append!
                  [_ fact]
                  (swap! observed conj fact)
                  (stream/outcome-result :dao.stream/ok)))
        device (gpu/open-stream {:identity :p3-jolt :facts facts})
        events (fn [kind] (filterv #(= kind (:dao.nao.wgpu/event %)) @observed))
        failed (fn [] (some (fn [kind] (seq (events kind))) failures))]
    (try
      (doseq [command commands]
        (let [receipt (stream/append! device command)]
          (when-not (= :dao.stream/ok (:dao.stream/outcome receipt))
            (throw (ex-info "Native host stopped the replay"
                            {:id id :request (:dao.nao.wgpu/request command)
                             :receipt receipt :events @observed})))))
      (loop [attempt 0]
        (when (and (< attempt 5000)
                   (empty? (events :dao.nao.wgpu/readback-ready))
                   (not (failed)))
          (gpu/poll! device)
          (Thread/sleep 2)
          (recur (inc attempt))))
      (finally
        (stream/close! device)))
    (when-let [bad (failed)]
      (throw (ex-info "Native host reported a failure" {:id id :events bad})))
    (let [ready (first (events :dao.nao.wgpu/ready))
          readback (first (events :dao.nao.wgpu/readback-ready))
          request (:dao.nao.wgpu/request (peek commands))
          submitted (mapv :dao.nao.wgpu/request (events :dao.nao.wgpu/submitted))]
      (when-not (and ready readback
                     (= request (:dao.nao.wgpu/request readback))
                     (= (mapv :dao.nao.wgpu/request commands) submitted))
        (throw (ex-info "Incomplete native host replay"
                        {:id id :request request :submitted submitted})))
      {:id id
       :extent (:dao.nao.wgpu/extent readback)
       :adapter (:dao.nao.wgpu/adapter ready)
       :sha256 sha256
       :pixels (base64/encode (media/pixels readback))})))


(defn -main
  [directory id]
  (let [manifest (json/read-str (slurp (str directory "/manifest.json")) :key-fn keyword)
        workload (some #(when (= id (:id %)) %) (:workloads manifest))
        _ (when-not workload
            (throw (ex-info "The manifest names no such workload" {:id id})))
        {:keys [id extent adapter] :as row} (capture directory workload)]
    (spit (str directory "/jolt-" id ".json") (json/write-str row))
    (println id (pr-str extent) (pr-str adapter))))


(apply -main *command-line-args*)
