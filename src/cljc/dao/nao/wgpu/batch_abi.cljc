;; Status mapping lives in CLJC so every host can test the same reducer evidence without loading the native library.
(ns dao.nao.wgpu.batch-abi
  "Byte transport for resolved native effects and their evidence."
  (:require [clojure.walk :as walk]
            [dao.host.bytes :as bytes]
            [dao.host.text :as text]
            [dao.nao.wgpu.boundary :as boundary]
            [dao.nao.wgpu.flat-codec :as flat]
            [dao.nao.wgpu.word :as word]
            [dao.stream.base64 :as base64]))


(def ^:private powers [1 256 65536 16777216])


(defn uint
  [data offset width]
  (reduce + (map-indexed (fn [i multiplier] (* multiplier (bytes/get data (+ offset i))))
                         (take width powers))))


(defn pair
  [data offset]
  [(uint data offset 4) (uint data (+ offset 4) 4)])


(defn- u32-bytes
  [value]
  (mapv #(mod (quot value %) 256) powers))


(defn open-descriptor
  [feature-words]
  (bytes/from-vector (into [1 0 0 0 0 0 0 0] (mapcat u32-bytes (mapcat identity feature-words)))))


(defn surface-descriptor
  [slot window]
  (let [head (bytes/from-vector [1 0 0 0 slot (if window 2 1) 0 0])]
    (if window
      (let [n (bytes/length window)
            out (bytes/alloc (+ 8 n))]
        (bytes/copy! head 0 out 0 8)
        (bytes/copy! window 0 out 8 n)
        out)
      head)))


(defn- slot-name
  [slots slot]
  (keyword "dao.nao.wgpu.native-slot" (str (get slots slot))))


(defn dispatch-bytes
  "Lower a reservation's logical resource references to the already-admitted
   physical backings. Logical release leaves the backing live until destruction."
  [state slots {:keys [command put]}]
  (let [op (:dao.nao.wgpu/op command)
        id (:dao.nao.wgpu/id command)
        action (:dao.nao.wgpu/action command)
        backing (fn [id] (get-in state [:resources id]))
        command (walk/postwalk
                  (fn [value]
                    (if (and (map? value) (contains? value :resource))
                      (update value :resource backing)
                      value))
                  command)]
    (flat/encode
      [(case op
         :dao.nao.wgpu/resource
         (case action
           :put (assoc command :dao.nao.wgpu/id (second put))
           :patch (assoc command :dao.nao.wgpu/id (backing id))
           :release {:dao.nao.wgpu/op :dao.nao.wgpu/pass
                     :dao.nao.wgpu/epoch (:dao.nao.wgpu/epoch command)
                     :dao.nao.wgpu/request (:dao.nao.wgpu/request command)
                     :dao.nao.wgpu/steps []})
         :dao.nao.wgpu/surface (update command :dao.nao.wgpu/slot #(slot-name slots %))
         :dao.nao.wgpu/pass (if (:dao.nao.wgpu/surface command)
                             (update-in command [:dao.nao.wgpu/surface :slot] #(slot-name slots %))
                             command)
         command)])))


(defn destroy-bytes
  [epoch backing]
  (flat/encode [{:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/action :release
                 :dao.nao.wgpu/epoch epoch :dao.nao.wgpu/request word/zero
                 :dao.nao.wgpu/id backing}]))


(def ^:private reasons
  {1 :invalid 2 :unsupported 3 :stale 4 :capacity 7 :lost 8 :validation 10 :internal})


(defn status-evidence
  [state {:keys [correlation plan]} rc detail]
  (let [evidence (or correlation (boundary/correlation state nil nil))]
    (cond
      (= rc -11) [(assoc evidence :dao.nao.wgpu/event :surface-outdated :surface-use (:surface-use plan))]
      (#{-2 -3} rc)
      [(assoc (boundary/correlation state nil nil) :dao.nao.wgpu/event :dao.nao.wgpu/closed
              :dao.nao.wgpu/detail detail)]

      ;; A contained panic leaves the context usable. Only -8 isolates the epoch.
      (#{-99 -8} rc)
      (cond-> []
        correlation (conj (assoc evidence :dao.nao.wgpu/event :dao.nao.wgpu/dispatched)
                          (assoc evidence :dao.nao.wgpu/event :dao.nao.wgpu/acceptance-unknown
                                 :dao.nao.wgpu/reason :internal :dao.nao.wgpu/detail detail))
        (and (= rc -99) (nil? correlation))
        (conj (assoc evidence :dao.nao.wgpu/event :dao.nao.wgpu/diagnostic
                     :dao.nao.wgpu/reason :internal :dao.nao.wgpu/detail detail))
        (= rc -8) (conj (assoc (boundary/correlation state nil nil) :dao.nao.wgpu/event :dao.nao.wgpu/lost
                               :dao.nao.wgpu/reason :internal :dao.nao.wgpu/detail detail)))

      (= rc -9)
      [(assoc evidence :dao.nao.wgpu/event :dao.nao.wgpu/lost
              :dao.nao.wgpu/reason :lost :dao.nao.wgpu/detail detail)]

      (nil? correlation)
      [(assoc evidence :dao.nao.wgpu/event :dao.nao.wgpu/lost
              :dao.nao.wgpu/reason (if (= rc -7) :unsupported :internal)
              :dao.nao.wgpu/detail detail)]

      :else
      [(assoc evidence :dao.nao.wgpu/event :dao.nao.wgpu/refused
              :dao.nao.wgpu/reason (get {-6 :capacity -7 :unsupported -10 :busy -5 :validation -12 :unsupported -13 :capacity} rc :invalid)
              :dao.nao.wgpu/detail detail)])))


(defn- utf8
  [data start end]
  (text/utf8-decode (bytes/slice data start end)))


(defn records
  "Read complete records copied by poll_facts. Pending records stay in Rust."
  [data]
  (let [n (bytes/length data)]
    (loop [at 0, out []]
      (if (= at n)
        out
        (do
          (when (> (+ at 20) n)
            (throw (ex-info "Incomplete native fact header" {:offset at})))
          (let [start (+ at 20)
                end (+ start (uint data (+ at 16) 4))]
            (when (or (> end n) (not (zero? (uint data (+ at 2) 2))))
              (throw (ex-info "Invalid native fact length or flags" {:offset at})))
            (recur end (conj out {:kind (uint data at 2)
                                  :request (pair data (+ at 4))
                                  :epoch (uint data (+ at 12) 4)
                                  :payload (bytes/slice data start end)}))))))))


(defn- capability
  [data]
  (let [at (+ 7 (uint data 5 2))
        count (uint data (+ at 36) 1)
        formats (mapv (fn [i] [(uint data (+ at 37 (* i 2)) 1)
                               (uint data (+ at 38 (* i 2)) 1)])
                      (range count))]
    {:dao.nao.wgpu/adapter {:name (utf8 data 7 at) :backend (uint data 4 1)}
     :dao.nao.wgpu/available-feature-words [(pair data (+ at 38 (* count 2)))
                                            (pair data (+ at 46 (* count 2)))]
     :dao.nao.wgpu/feature-words [(pair data at) (pair data (+ at 8))]
     :dao.nao.wgpu/limits {:min-uniform-buffer-offset-alignment (uint data (+ at 16) 4)
                          :min-storage-buffer-offset-alignment (uint data (+ at 20) 4)
                          :max-texture-dimension-2d (uint data (+ at 24) 4)
                          :max-buffer-size (pair data (+ at 28))}
     :dao.nao.wgpu/formats formats
     :dao.nao.wgpu/external-features (uint data (+ at 37 (* count 2)) 1)}))


(defn- readback
  [data]
  (let [stride (uint data 1 4)
        rows (uint data 9 4)
        length (uint data 13 4)
        pitch (uint data 25 4)
        tight (bytes/slice data 29 (+ 29 length))]
    (when-not (and (pos? pitch) (<= pitch stride) (= length (* pitch rows))
                   (<= (* stride rows) (* 32 1024 1024)))
      (throw (ex-info "Invalid native readback pitch" {:stride stride :pitch pitch :rows rows})))
    ;; The shared stream contract accounts for padded bytes. Reconstruct its
    ;; zero-filled padding at the transport edge using the native staging stride.
    (let [padded (if (= pitch stride)
                   tight
                   (let [out (bytes/alloc (* stride rows))]
                     (dotimes [row rows]
                       (bytes/copy! tight (* row pitch) out (* row stride) pitch))
                     out))]
      {:dao.nao.wgpu/data (base64/encode padded)
       :dao.nao.wgpu/row-pitch pitch})))


(defn evidence
  "Convert a native fact to the same evidence the browser dispatches. Presentation
   retains the original logical slot and attempt from the shared reservation."
  [state slots {:keys [kind request epoch payload]}]
  (let [p (get-in state [:pending request])
        sequence (:sequence p)
        token (assoc (boundary/correlation state (when-not (= word/zero request) request) sequence)
                     :dao.nao.wgpu/epoch epoch)
        event (fn [kind fields] (merge token fields {:dao.nao.wgpu/event kind}))
        reason (fn [] {:dao.nao.wgpu/reason (get reasons (uint payload 0 1) :internal)
                       :dao.nao.wgpu/detail (utf8 payload 3 (+ 3 (uint payload 1 2)))})]
    (case kind
      1 [(event :dao.nao.wgpu/ready (assoc (capability payload)
                                      :dao.nao.wgpu/features (or (get-in state [:options :features]) #{})
                                      :dao.nao.wgpu/milestone :none
                                      :dao.nao.wgpu/budget-bytes (get-in state [:ledger :budgets :device])))]
      3 (if (= request word/zero)
          []
          (let [token (assoc token :dao.nao.wgpu/sequence (pair payload 0))]
            [(assoc token :dao.nao.wgpu/event :dao.nao.wgpu/submitted)]))
      4 [(event :dao.nao.wgpu/acceptance-unknown (reason))]
      6 (let [use (:surface-use p)]
          (if (and use (= (:generation use) (uint payload 1 4))
                   (= (get slots (:slot use)) (uint payload 0 1)))
            [(boundary/presentation-evidence use token
                                             (get {1 :ok 2 :outdated} (uint payload 5 1) :failed))]
            []))
      7 [(event :dao.nao.wgpu/completed {:dao.nao.wgpu/sequence (pair payload 0)})]
      8 [(event :readback-unmapped {}) (event :dao.nao.wgpu/readback-ready (readback payload))]
      9 [(event :readback-unmapped {}) (event :dao.nao.wgpu/readback-failed (reason))]
      10 [(event :dao.nao.wgpu/refused (reason))]
      12 [(event :dao.nao.wgpu/diagnostic (reason))]
      13 [(event :dao.nao.wgpu/lost {:dao.nao.wgpu/reason :lost
                                  :dao.nao.wgpu/detail (utf8 payload 6 (+ 6 (uint payload 4 2)))})]
      14 [(event :dao.nao.wgpu/closed {})]
      (throw (ex-info "Unknown native fact kind" {:kind kind})))))


(def ^:private feature-bits
  ;; wgpu 29 Features uses the native word followed by the WebGPU word.
  {:storage-read-write [0 8]
   :texture-format-nv12 [0 536870912]
   :texture-format-p010 [0 1073741824]
   :external-texture [0 2147483648]
   :depth-clip-control [1 1]
   :depth32float-stencil8 [1 2]
   :texture-compression-bc [1 4]
   :timestamp-query [1 128]
   :shader-f16 [1 512]
   :bgra8unorm-storage [1 2048]
   :float32-filterable [1 4096]
   :float32-blendable [1 8192]})


(defn requested-words
  [features]
  (when (every? #(contains? feature-bits %) features)
    (reduce (fn [words name]
              (let [[word bit] (get feature-bits name)]
                (update-in words [word 0] + bit)))
            [word/zero word/zero] features)))
