(ns dao.nao.wgpu.native
  "JVM effect handler for the native WGPU command and fact transport."
  (:require [clojure.string :as str]
            [dao.host.bytes :as bytes]
            [dao.nao.wgpu.batch-abi :as abi]
            [dao.nao.wgpu.boundary :as boundary]
            [dao.nao.wgpu.word :as word]
            [dao.stream :as stream])
  (:import (java.io File)))


(defn- library-path
  []
  (or (not-empty (System/getenv "JOLT_WGPU_BATCH_LIBRARY"))
      (not-empty (System/getenv "JOLT_WGPU_LIBRARY"))
      (let [os (str/lower-case (or (System/getProperty "os.name") ""))
            base (str (System/getProperty "user.dir") "/build/native/")]
        (cond
          (str/includes? os "mac") (str base "macos/jolt-wgpu/lib/libjolt_wgpu.dylib")
          (str/includes? os "windows") (str base "windows/jolt-wgpu/jolt_wgpu.dll")
          :else (str base "linux/jolt-wgpu/lib/libjolt_wgpu.so")))))


(defn- try-load-backend
  [sym path]
  (try
    (when-let [loader (requiring-resolve sym)]
      (loader path))
    (catch Throwable _
      nil)))


(def ^:private backend*
  (delay
    (try
      (let [path (library-path)]
        (when (and (string? path) (.isFile (File. ^String path)))
          (let [pref (some-> (or (not-empty (System/getProperty "dao.nao.wgpu.jvm.ffi"))
                                 (not-empty (System/getenv "DAO_NAO_WGPU_JVM_FFI")))
                             str/trim
                             str/lower-case)
                candidates (case pref
                             "ffm" ['dao.nao.wgpu.native-ffm/load-backend]
                             "jna" ['dao.nao.wgpu.native-jna/load-backend]
                             nil ['dao.nao.wgpu.native-ffm/load-backend
                                  'dao.nao.wgpu.native-jna/load-backend]
                             [])]
            (some #(try-load-backend % path) candidates))))
      (catch Throwable _
        nil))))


(defn available?
  "Return true when a JVM native WGPU backend and library are loaded."
  []
  (some? @backend*))


(defn ffi-backend
  "Return the active JVM FFI backend keyword (:ffm or :jna), or nil if unavailable."
  []
  (:backend @backend*))


(defn- backend!
  []
  (or @backend*
      (throw (ex-info "Native WGPU library unavailable"
                      {:path (library-path)}))))


(defn- open-context
  [words]
  (let [{:keys [abi-version open]} (backend!)]
    (if (not= 1 (abi-version))
      {:rc -4 :detail "Unsupported native WGPU ABI"}
      (open (abi/open-descriptor words)))))


(defn- sample-facts
  [ctx capacity]
  (let [{:keys [rc records-bytes] :as res} ((:poll (backend!)) ctx capacity)]
    (if (neg? rc)
      res
      {:rc rc :records (abi/records records-bytes)})))


(defn- submit
  [ctx {:keys [bytes refusal]}]
  (if bytes
    ((:submit (backend!)) ctx bytes)
    {:rc (if (= refusal :bounds) -13 -1) :detail (name refusal)}))


(defprotocol INativeProgress

  (poll!
    [handle]
    "Give native execution one bounded progress turn."))


(def ^:private max-drain-iterations 1024)


(defn- drain-context!
  "Drain a closed native context via `(:poll backend)` until empty/closed or
   the bounded iteration limit is reached. Swallows exceptions so callers
   unwinding from an initialization error preserve the original Throwable."
  [ctx]
  (try
    (let [poll-fn (:poll (backend!))]
      (loop [cap 4096
             iters 0]
        (when (< iters max-drain-iterations)
          (let [{:keys [rc records-bytes]} (poll-fn ctx cap)]
            (cond
              (or (not (integer? rc)) (neg? rc)) nil
              (pos? rc) (recur rc (inc iters))
              (and (bytes? records-bytes) (pos? (alength ^bytes records-bytes)))
              (recur cap (inc iters))
              :else nil)))))
    (catch Throwable _
      nil)))


(defn- cleanup-context!
  "Close and drain `ctx` on initialization failure. Swallows cleanup errors so
   the original Throwable is always rethrown."
  [ctx]
  (when (and (integer? ctx) (not (zero? ctx)))
    (try
      (let [{:keys [rc]} ((:close (backend!)) ctx)]
        (when (and (integer? rc) (or (not (neg? rc)) (= rc -2)))
          (drain-context! ctx)))
      (catch Throwable _
        nil))))


(defn open-stream
  "Open a native stream. `surfaces` maps logical slots to locally owned
   window descriptors, or nil for an offscreen slot. Call poll! to progress
   completion and readback when no commands are arriving."
  [{:keys [identity facts surfaces feature-words features backend] :as options
    :or {surfaces {} backend :wgpu-rs}}]
  (let [words (or feature-words (abi/requested-words features))
        {:keys [context rc detail]} (cond
                                      (nil? words) {:rc -7 :detail (str "Unsupported native features " features)}
                                      (> (count surfaces) 255) {:rc -6 :detail "Too many native surface bindings"}
                                      (not (every? #(or (nil? %) (bytes/bytes? %)) (vals surfaces)))
                                      {:rc -1 :detail "Invalid window descriptor"}
                                      :else (open-context words))
        context (when (and (integer? context) (not (zero? context))) context)
        lifecycle (volatile! (if context
                               {:state :open :ctx-id context}
                               {:state :closed :ctx-id nil}))]
    (try
      (let [ready (when context (sample-facts context 4096))
            epoch (get-in ready [:records 0 :epoch] 0)
            slots (zipmap (sort-by pr-str (keys surfaces)) (range 1 (inc (count surfaces))))
            state (volatile! (boundary/open identity epoch
                                            (assoc options :synchronous-presentation? true :aligned-upload-staging? true
                                                   :surfaces (into {} (map (fn [[slot window]]
                                                                             [slot {:backings (if window 2 1)
                                                                                    :milestone (if window :native-present-return :none)}]))
                                                                   surfaces))))
            blocked (volatile! nil)
            capacity (volatile! 4096)
            facts-open? (volatile! true)
            closing? (volatile! false)
            descriptor {:dao.stream/type :dao.stream/wgpu :dao.stream/identity identity
                        :dao.nao.wgpu/backend backend}]
        (letfn [(active-ctx
                  []
                  (let [{:keys [state ctx-id]} @lifecycle]
                    (when (= :open state)
                      ctx-id)))
                (output!
                  [next out]
                  (vreset! state next)
                  (doseq [fact (:facts out) :while @facts-open?]
                    (when-not (if (map? facts)
                                (boundary/deposit! facts fact)
                                (try (= :dao.stream/ok (:dao.stream/outcome (stream/append! facts fact)))
                                     (catch Exception _ false)))
                      (vreset! facts-open? false)))
                  (doseq [work (:effects out)] (effect! work)))
                (event!
                  [fact]
                  (let [[next out] (boundary/event @state fact)]
                    (output! next out)))
                (status!
                  [work rc detail]
                  (doseq [fact (abi/status-evidence @state work rc detail)] (event! fact)))
                (records!
                  [records]
                  (doseq [record records, fact (abi/evidence @state slots record)]
                    (if (= :dao.nao.wgpu/ready (:dao.nao.wgpu/event fact))
                      (output! @state {:facts [fact]})
                      (event! fact))))
                (progress!
                  []
                  (when-let [ctx (active-ctx)]
                    (let [{:keys [rc records detail]} (sample-facts ctx @capacity)]
                      (if (neg? rc)
                        (status! nil rc detail)
                        (do (records! records)
                            (vreset! capacity (max 4096 rc)))))))
                (dispatch!
                  [{:keys [plan] :as work}]
                  (when-let [ctx (active-ctx)]
                    (let [{:keys [rc detail]} (submit ctx (abi/dispatch-bytes @state slots plan))]
                      (cond
                        (= rc 0) (do (vreset! blocked nil)
                                     (event! (assoc (:correlation work) :dao.nao.wgpu/event :dao.nao.wgpu/dispatched)))
                        (and (= rc -6) (nil? (:presentation plan))) (vreset! blocked work)
                        :else (do (vreset! blocked nil) (status! work rc detail))))))
                (close-context!
                  []
                  (if @closing?
                    (if (#{:retired-pending-drain :closed} (:state @lifecycle))
                      :ok
                      :failed)
                    (do
                      (vreset! closing? true)
                      (try
                        (loop []
                          (let [{:keys [state ctx-id]} @lifecycle]
                            (case state
                              :closed :ok

                              :open
                              (let [{:keys [rc detail]} ((:close (backend!)) ctx-id)]
                                (if (and (neg? rc) (not= rc -2))
                                  (do (status! nil rc detail) :failed)
                                  (do
                                    (vreset! lifecycle {:state :retired-pending-drain :ctx-id ctx-id})
                                    (recur))))

                              :retired-pending-drain
                              (loop [cap 4096
                                     iters 0]
                                (if (>= iters max-drain-iterations)
                                  :failed
                                  (let [{:keys [rc records detail]} (sample-facts ctx-id cap)]
                                    (cond
                                      (neg? rc) (do (status! nil rc detail) :failed)
                                      (pos? rc) (do (records! records) (recur rc (inc iters)))
                                      :else (do
                                              (records! records)
                                              (vreset! lifecycle {:state :closed :ctx-id nil})
                                              :ok))))))))
                        (finally
                          (vreset! closing? false))))))
                (effect!
                  [{:keys [effect backing scope] :as work}]
                  (case effect
                    :dispatch (when (and (active-ctx) (= :ready (:status @state))) (dispatch! work))
                    :destroy (let [physical? (and (= :backing (:kind scope)) (number? (first backing)))
                                   ctx (when physical? (active-ctx))
                                   {:keys [rc]} (if ctx
                                                  (submit ctx (abi/destroy-bytes (:epoch scope) backing))
                                                  {:rc 0})
                                   res (if (zero? rc) :destroyed :destroy-failed)]
                               (event! (boundary/destruction-evidence @state work res)))
                    :teardown (let [outcome (case (first scope)
                                              :device (close-context!)
                                              :canvas (if-let [ctx (active-ctx)]
                                                        (if (neg? (:rc ((:detach (backend!))
                                                                        ctx
                                                                        (get slots (second scope)))))
                                                          :failed :ok)
                                                        :ok))]
                                (event! (boundary/teardown-evidence @state work outcome)))
                    nil))
                (turn!
                  []
                  (progress!)
                  (when (and (active-ctx) @blocked (= :ready (:status @state)))
                    (dispatch! @blocked))
                  (when (and (active-ctx) (not @facts-open?))
                    (close-context!)))]
          (cond
            (nil? context) (status! nil (if (and (integer? rc) (neg? rc)) rc -4)
                                    (or detail "Invalid native context handle"))
            (neg? (:rc ready)) (status! nil (:rc ready) (:detail ready))
            (not= 1 (get-in ready [:records 0 :kind])) (status! nil -4 "Missing ready record")
            :else
            (do
              (records! (:records ready))
              (doseq [[slot window] surfaces :while (= :ready (:status @state))]
                (let [data (abi/surface-descriptor (get slots slot) window)
                      {:keys [rc detail]} ((:attach (backend!)) context data)]
                  (when (neg? rc) (status! nil rc detail))))))
          (reify
            INativeProgress
            (poll! [_] (turn!))


            stream/IDaoStreamDescriptor

            (descriptor
              [_]
              {:dao.stream/outcome :dao.stream/ok :dao.stream/identity identity :dao.stream/descriptor descriptor})


            stream/IDaoStreamWriter

            (append!
              [_ command]
              (turn!)
              (cond
                (not @facts-open?) (stream/outcome-result :dao.stream/transport-error)
                :else
                (let [[next out] (boundary/append-command! @state (active-ctx) command)]
                  (output! next out)
                  (progress!)
                  (if @facts-open?
                    (dissoc out :effects :facts)
                    (stream/outcome-result :dao.stream/transport-error)))))


            stream/IDaoStreamClosable

            (close!
              [_]
              (when-let [work @blocked]
                (vreset! blocked nil)
                (status! work -6 "Closed while awaiting native capacity"))
              (let [outcome (close-context!)]
                (when (and (= :ok outcome) (not= :closed (:status @state)))
                  (event! (assoc (boundary/correlation @state nil nil) :dao.nao.wgpu/event :dao.nao.wgpu/closed)))
                (when (and (= :ok outcome) (:owned? facts))
                  (stream/close! (:writer facts)))
                (stream/outcome-result (if (= :ok outcome)
                                         :dao.stream/ok
                                         :dao.stream/transport-error)))))))
      (catch Throwable t
        (let [{:keys [state ctx-id]} @lifecycle]
          (vreset! lifecycle {:state :closed :ctx-id nil})
          (when ctx-id
            (case state
              :open (cleanup-context! ctx-id)
              :retired-pending-drain (drain-context! ctx-id)
              nil)))
        (throw t)))))


(defn create!
  [{:keys [budgets power limits] :as selection} facts]
  ;; Device limits are negotiated by the native adapter and reported in ready.
  (if (or power (seq limits))
    (stream/outcome-result :dao.stream/not-found)
    (let [pair #(if (word/pair? %) % (word/from-number %))]
      (stream/ok-result
        {:dao.stream/handle
         (open-stream (merge selection (select-keys budgets [:max-in-flight :max-resources])
                             {:facts facts :admission (:admission facts) :identity (str (random-uuid))
                              :budgets (cond-> {}
                                         (:device-bytes budgets) (assoc :device (pair (:device-bytes budgets)))
                                         (:readback-bytes budgets) (assoc :readback (pair (:readback-bytes budgets))))}))}))))
