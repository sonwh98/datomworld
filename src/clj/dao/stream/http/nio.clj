(ns dao.stream.http.nio
  "Single-selector HTTP/1.1 edge. The listener owner steps boundary egress."
  (:require [dao.host.bytes :as bytes]
            [dao.stream.http :as http]
            [dao.stream.http.wire :as wire])
  (:import [java.io IOException]
           [java.net InetSocketAddress]
           [java.nio ByteBuffer]
           [java.nio.channels SelectionKey Selector ServerSocketChannel SocketChannel]
           [java.util Arrays]))


(defn- now
  []
  (quot (System/nanoTime) 1000000))


(defn- close!
  [{:keys [state channel] :as conn}]
  (locking conn
    (when-not (:closed? @state)
      (reset! state {:closed? true})
      (.close ^SocketChannel channel))))


(defn- lost!
  [boundary {:keys [state] :as conn}]
  (let [id (:id @state)]
    (close! conn)
    (when id (http/peer-closed! boundary id))))


(defn- available
  [{:keys [state cap]}]
  (- cap (:queued @state)))


(defn- enqueue!
  [{:keys [state cap]} data]
  (let [n (if data (bytes/length data) 0)]
    (cond
      (:closed? @state) false
      (> (+ n (:queued @state)) cap) false
      (zero? n) true
      :else (do (swap! state #(-> %
                                  (update :queued + n)
                                  (update :out conj (ByteBuffer/wrap data))))
                true))))


(defn- drain-after!
  [{:keys [state drain-ms]}]
  (swap! state assoc :id nil :deadline (+ (now) drain-ms) :ending? true)
  true)


(defn- frame!
  [{:keys [state] :as conn} [framer data]]
  (when (and framer (enqueue! conn data))
    (swap! state assoc :framer framer)
    true))


(defn- utf8-size
  [^String s]
  (loop [i 0 n 0]
    (if (= i (.length s))
      n
      (let [cp (.codePointAt s i)]
        (recur (+ i (Character/charCount cp))
               (+ n (cond (< cp 128) 1 (< cp 2048) 2 (< cp 65536) 3 :else 4)))))))


(defn- chunk-size
  [framer payload]
  (let [n (if (string? payload) (utf8-size payload) (bytes/length payload))]
    (if (and (pos? n) (= :chunked (:mode framer)))
      (+ n 4 (count (Long/toHexString n)))
      n)))


(defn- seam
  [{:keys [state cap] :as conn} method]
  {:head! (fn [status headers]
            (locking conn
              (boolean
                (when-not (:closed? @state)
                  (frame! conn (wire/encode-head method status headers
                                                 {:max-bytes (available conn)}))))))
   :write! (fn [payload]
             (locking conn
               (boolean
                 (when (and (not (:closed? @state))
                            (<= (chunk-size (:framer @state) payload)
                                (- cap (:queued @state))))
                   (frame! conn (wire/encode-chunk (:framer @state) payload))))))
   :end! (fn []
           (locking conn
             (boolean
               (when (and (not (:closed? @state))
                          (frame! conn (wire/encode-end (:framer @state))))
                 (drain-after! conn)))))
   :close! #(close! conn)})


(defn- refuse!
  [conn status]
  (if-let [head (second (wire/encode-head nil status {"content-length" "0"}
                                          {:max-bytes (available conn)}))]
    (if (enqueue! conn head) (drain-after! conn) (close! conn))
    (close! conn)))


(defn- parse!
  [boundary {:keys [state] :as conn} chunk]
  (let [[parser {:keys [outcome request status continue?]}]
        (wire/feed (:parser @state) chunk (:offset @state 0))]
    (swap! state assoc :parser parser :offset (:consumed parser)
           :input (when (< (:consumed parser) (bytes/length chunk)) chunk))
    (if (and continue? (not (enqueue! conn (.getBytes "HTTP/1.1 100 Continue\r\n\r\n" "US-ASCII"))))
      (lost! boundary conn)
      (case outcome
        :complete (let [{id :http/exchange result :http/status}
                        (http/accept! boundary request (seam conn (:method request)))]
                    (case result
                      :http/accepted (when-not (:closed? @state)
                                       (swap! state assoc :id id :deadline nil))
                      :http/too-large (refuse! conn 413)
                      (:http/full :http/stopped) (refuse! conn 503)
                      :http/gone nil))
        :refused (refuse! conn status)
        :overflow (lost! boundary conn)
        nil))))


(defn- read!
  [boundary {:keys [state channel] :as conn} ^ByteBuffer buf]
  (.clear buf)
  (let [n (.read ^SocketChannel channel buf)]
    (cond
      (pos? n) (do (swap! state assoc :offset 0)
                   (parse! boundary conn (Arrays/copyOf ^bytes (.array buf) (int n))))
      (neg? n) (do (swap! state assoc :eof? true)
                   (when-not (= :complete (get-in @state [:parser :phase]))
                     (refuse! conn 400))))))


(defn- flush!
  [{:keys [state channel]}]
  (when-let [^ByteBuffer buf (peek (:out @state))]
    (let [n (.write ^SocketChannel channel buf)]
      (swap! state update :queued - n)
      (when-not (.hasRemaining buf)
        (swap! state update :out pop)))))


(defn- ready!
  [boundary ^SelectionKey key buf]
  (let [{:keys [state] :as conn} (.attachment key)]
    (locking conn
      (when-not (:closed? @state)
        (try
          (when (and (.isReadable key) (not (:input @state)) (not (:ending? @state)))
            (read! boundary conn buf))
          (when (and (not (:closed? @state)) (.isWritable key))
            (flush! conn))
          (catch IOException _ (lost! boundary conn)))))))


(defn- refresh!
  [boundary ^SelectionKey key conn]
  (locking conn
    (let [{:keys [input ending? eof? queued deadline closed?]} @(:state conn)]
      (cond
        closed? nil
        (or (and deadline (<= deadline (now)))
            (and ending? (zero? queued))) (lost! boundary conn)
        :else (do
                (.interestOps key (bit-or (if (or input eof? ending?) 0 SelectionKey/OP_READ)
                                          (if (pos? queued) SelectionKey/OP_WRITE 0)))
                (boolean input))))))


(defn- register!
  [^Selector selector ^SocketChannel channel parser cap request-ms drain-ms]
  (try
    (.configureBlocking channel false)
    (.register channel selector SelectionKey/OP_READ
               {:channel channel :cap cap :drain-ms drain-ms
                :state (atom {:parser parser :queued 0
                              :deadline (+ (now) request-ms)
                              :out clojure.lang.PersistentQueue/EMPTY})})
    (catch IOException _
      (.close channel))))


(defn- poll!
  [{:http.nio/keys [boundary ^Selector selector ^ServerSocketChannel server
                    ^SelectionKey listener running parser cap max-connections
                    request-ms drain-ms buf]} timeout-ms]
  (when @running
    (let [keys (vec (.keys selector))
          pending? (reduce (fn [pending? ^SelectionKey key]
                             (if-let [{:keys [state] :as conn} (.attachment key)]
                               (do (locking conn
                                     (when-let [input (:input @state)]
                                       (parse! boundary conn input)))
                                   (or (refresh! boundary key conn) pending?))
                               pending?))
                           false keys)]
      (http/egress-step boundary)
      (when @running
        ;; Egress can arm writes even when the peer sent no more input.
        (doseq [^SelectionKey key keys
                :let [conn (.attachment key)]
                :when conn]
          (refresh! boundary key conn))
        (.interestOps listener
                      (if (<= (count keys) max-connections) SelectionKey/OP_ACCEPT 0))
        (if (or pending? (zero? timeout-ms))
          (.selectNow selector)
          (.select selector timeout-ms))
        (let [selected (.selectedKeys selector)
              ready (vec selected)]
          (.clear selected)
          (doseq [^SelectionKey key ready :while @running :when (.isValid key)]
            (if (.isAcceptable key)
              (when-let [channel (.accept server)]
                (register! selector channel parser cap request-ms drain-ms))
              (ready! boundary key buf))))))))


(defn- close-host!
  [{:http.nio/keys [^Selector selector ^ServerSocketChannel server]}]
  (try
    (.close server)
    (finally
      (try
        (doseq [^SelectionKey key (.keys selector)
                :let [conn (.attachment key)]
                :when conn]
          (close! conn))
        (finally (.close selector))))))


(defn- bind!
  [boundary {:keys [host port bind-host bind-port wire-limits max-connections max-write-bytes
                    request-timeout-ms drain-timeout-ms]
             :or {max-connections 256
                  max-write-bytes 262144 request-timeout-ms 10000 drain-timeout-ms 5000}}]
  (let [bind-host (or host bind-host "127.0.0.1")
        bind-port (if (some? port) port (or bind-port 0))
        parser (wire/parser (update wire-limits :max-body-bytes
                                    #(min (or % 1048576)
                                          (:max-body-bytes boundary))))
        selector (Selector/open)]
    (try
      (let [server (ServerSocketChannel/open)]
        (try
          (.configureBlocking server false)
          (.bind server (InetSocketAddress. ^String bind-host (int bind-port)))
          (let [listener (.register server selector SelectionKey/OP_ACCEPT)
                port (.getLocalPort (.socket server))]
            #:http.nio{:boundary boundary :server server :port port
                       :selector selector :listener listener :running (atom true)
                       :parser parser :cap max-write-bytes :max-connections max-connections
                       :request-ms request-timeout-ms :drain-ms drain-timeout-ms
                       :buf (ByteBuffer/allocate 8192)})
          (catch Throwable e
            (.close server)
            (throw e))))
      (catch Throwable e
        (.close selector)
        (throw e)))))


(defn listen-stepped!
  "Bind a listener and return its actual :http.nio/port. Call step!,
   boundary operations, and shutdown on the same owner thread.
   Takes the same options as listen!."
  ([boundary] (listen-stepped! boundary {}))
  ([boundary opts]
   (let [{:http.nio/keys [running] :as host} (bind! boundary opts)]
     (http/on-stop! boundary #(when (compare-and-set! running true false)
                                (close-host! host)))
     (assoc host :http.nio/stop #(http/stop! boundary)))))


(defn step!
  "Process one nonblocking selector turn and drain boundary egress."
  [host]
  (poll! host 0))


(defn listen!
  "Bind a listener driven by a dedicated selector thread. Options include
   :host, :port, :wire-limits, :max-connections, :max-write-bytes,
   :request-timeout-ms, and :drain-timeout-ms. Returns the actual :http.nio/port."
  ([boundary] (listen! boundary {}))
  ([boundary opts]
   (let [{:http.nio/keys [running ^Selector selector] :as host} (bind! boundary opts)
         stop #(when (compare-and-set! running true false) (.wakeup selector))
         thread (Thread. (fn []
                           (try
                             (while @running (poll! host 10))
                             (finally
                               (try (http/stop! boundary)
                                    (finally (close-host! host))))))
                         "dao-http-nio")]
     (.setDaemon thread true)
     (http/on-stop! boundary stop)
     (.start thread)
     (assoc host :http.nio/thread thread :http.nio/stop stop))))


(defn stop-listening!
  "Stop the listener and wait for socket cleanup when called off-owner."
  [{:http.nio/keys [stop thread]}]
  (stop)
  (when (and thread (not (identical? thread (Thread/currentThread))))
    (.join ^Thread thread)))
