(ns dao.stream.http.node
  "Single-event-loop HTTP/1.1 edge for Node.js."
  (:require ["node:net" :as net]
            ["node:buffer" :refer [Buffer]]
            [dao.host.bytes :as bytes]
            [dao.stream.http :as http]
            [dao.stream.http.wire :as wire]))


(defn- close!
  [{:keys [^js socket state connections]}]
  (when-not (:closed? @state)
    (reset! state {:closed? true})
    (swap! connections dissoc socket)
    (.destroy socket)))


(defn- lost!
  [boundary {:keys [state] :as conn}]
  (let [id (:id @state)]
    (close! conn)
    (when id (http/peer-closed! boundary id))))


(defn- available
  [{:keys [^js socket cap]}]
  (- cap (.-writableLength socket)))


(defn- enqueue!
  [{:keys [^js socket state] :as conn} data]
  (and (not (:closed? @state))
       (.-writable socket)
       (or (nil? data)
           (when (<= (bytes/length data) (available conn))
             ;; A false return means the data entered Node's queue. Node
             ;; drains that queue itself, and writableLength includes it.
             (.write socket data)
             true))))


(defn- drain-after!
  [{:keys [^js socket state drain-ms] :as conn}]
  (swap! state assoc :id nil :ending? true
         :deadline (+ (js/performance.now) drain-ms))
  (.pause socket)
  (.end socket #(close! conn))
  true)


(defn- frame!
  [{:keys [state] :as conn} [framer data]]
  (when (and framer (enqueue! conn data))
    (swap! state assoc :framer framer)
    true))


(defn- chunk-size
  [framer payload]
  (let [n (if (string? payload) (.byteLength Buffer payload) (bytes/length payload))]
    (if (and (pos? n) (= :chunked (:mode framer)))
      (+ n 4 (count (.toString n 16)))
      n)))


(defn- seam
  [{:keys [state] :as conn} method]
  {:head! (fn [status headers]
            (boolean
              (when-not (:closed? @state)
                (frame! conn (wire/encode-head method status headers
                                               {:max-bytes (available conn)})))))
   :write! (fn [payload]
             (boolean
               (when (and (not (:closed? @state))
                          (<= (chunk-size (:framer @state) payload)
                              (available conn)))
                 (frame! conn (wire/encode-chunk (:framer @state) payload)))))
   :end! (fn []
           (boolean
             (when (and (not (:closed? @state))
                        (frame! conn (wire/encode-end (:framer @state))))
               (drain-after! conn))))
   :close! #(close! conn)})


(defn- refuse!
  [conn status]
  (if-let [head (second (wire/encode-head nil status {"content-length" "0"}
                                          {:max-bytes (available conn)}))]
    (if (enqueue! conn head) (drain-after! conn) (close! conn))
    (close! conn)))


(defn- finish-input!
  [{:keys [state socket] :as conn}]
  (swap! state assoc :parsing? false)
  (if (:eof? @state)
    (when-not (= :complete (get-in @state [:parser :phase]))
      (refuse! conn 400))
    (.resume socket)))


(defn- parse!
  [boundary {:keys [state] :as conn} chunk offset]
  (when-not (or (:closed? @state) (:ending? @state))
    (try
      (let [[parser {:keys [outcome request status continue?]}]
            (wire/feed (:parser @state) chunk offset)]
        (swap! state assoc :parser parser)
        (if (and continue? (not (enqueue! conn (.from Buffer "HTTP/1.1 100 Continue\r\n\r\n"))))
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
            nil))
        (when-not (or (:closed? @state) (:ending? @state))
          (if (< (:consumed parser) (bytes/length chunk))
            (js/setImmediate #(parse! boundary conn chunk (:consumed parser)))
            (finish-input! conn))))
      (catch :default _ (lost! boundary conn)))))


(defn- attach!
  [boundary connections ^js socket parser cap request-ms drain-ms]
  (let [state (atom {:parser parser :deadline (+ (js/performance.now) request-ms)})
        conn {:socket socket :state state :connections connections
              :cap cap :drain-ms drain-ms}]
    (swap! connections assoc socket conn)
    (.on socket "error" #(lost! boundary conn))
    (.on socket "close" #(lost! boundary conn))
    (.on socket "end" #(when-not (or (:ending? @state) (:closed? @state))
                         (swap! state assoc :eof? true)
                         (when-not (:parsing? @state) (finish-input! conn))))
    (.on socket "data" (fn [chunk]
                         (.pause socket)
                         (swap! state assoc :parsing? true)
                         (parse! boundary conn chunk 0)))))


(defn listen!
  "Bind a Node listener. Returns a Promise of the listener and actual port.
   Options include :host, :port, :wire-limits, :max-connections, :max-write-bytes,
   :request-timeout-ms and :drain-timeout-ms. The event loop steps egress."
  ([boundary] (listen! boundary {}))
  ([boundary {:keys [host port bind-host bind-port wire-limits max-connections max-write-bytes
                     request-timeout-ms drain-timeout-ms]
              :or {max-connections 256
                   max-write-bytes 262144 request-timeout-ms 10000 drain-timeout-ms 5000}}]
   (let [bind-host (or host bind-host "127.0.0.1")
         bind-port (if (some? port) port (or bind-port 0))
         parser (wire/parser (update wire-limits :max-body-bytes
                                     #(min (or % 1048576)
                                           (:max-body-bytes boundary))))
         connections (atom {})
         server (net/createServer
                  #js {:allowHalfOpen true}
                  (fn [socket]
                    (attach! boundary connections ^js socket parser max-write-bytes
                             request-timeout-ms drain-timeout-ms)))
         timer (atom nil)
         stopped (atom nil)]
     (set! (.-maxConnections server) max-connections)
     (letfn [(stop
               []
               (or @stopped
                   (let [done (js/Promise. (fn [resolve _] (.close server (fn [] (resolve nil)))))]
                     (reset! stopped done)
                     (js/clearInterval @timer)
                     (try
                       (http/stop! boundary)
                       (finally
                         (doseq [conn (vals @connections)] (close! conn))))
                     done)))]
       (js/Promise.
         (fn [resolve reject]
           (.on server "error" (fn [error] (reject error) (stop)))
           (.listen server bind-port bind-host
                    (fn []
                      (http/on-stop! boundary stop)
                      (reset! timer
                              (js/setInterval
                                (fn []
                                  (let [now (js/performance.now)]
                                    (doseq [{:keys [state] :as conn} (vals @connections)
                                            :let [deadline (:deadline @state)]
                                            :when (and deadline (<= deadline now))]
                                      (lost! boundary conn)))
                                  (http/egress-step boundary))
                                10))
                      (if (:stopped? @(:state boundary))
                        (do (stop) (reject (js/Error. "HTTP boundary is stopped")))
                        (resolve {:http.node/server server
                                  :http.node/port (.-port (.address server))
                                  :http.node/stop stop}))))))))))


(defn stop-listening!
  "Stop admission and return a Promise that resolves after socket cleanup."
  [{:http.node/keys [stop]}]
  (stop))
