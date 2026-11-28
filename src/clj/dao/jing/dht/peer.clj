(ns dao.jing.dht.peer
  "A standalone dao.jing.dht storage peer from the command line (the peer
   composition tt.cosmetics.main embeds, extracted): a dao.space.dht node over
   a durable local dao.jing.file store, a stepping driver thread, and nothing
   else -- no HTTP, no sessions, no application.

   Run from the repository root:

     clojure -M -m dao.jing.dht.peer --dir build/peer-1 --port 4240
     clojure -M -m dao.jing.dht.peer --dir build/peer-2 --port 4241 --peers 127.0.0.1:4240

   Options:
     --dir PATH      durable local content log (default: in-memory, prints it)
     --port N        UDP bind port (default 0 = ephemeral)
     --bind-host H   UDP bind address (default 127.0.0.1)
     --peers H:P,... bootstrap contacts; absent = solo (no socket, joins
                     nothing -- peer contacts arrive later by configuration)
     --publish BOOL  serve remote fetches (default true)
     --help

   The peer participates in Kademlia routing and answers remote fetches for
   the addresses routed to it; a joiner is not broadcast the mesh's content
   (writes STORE to the peers key-space routing picks, never to everyone).
   The process blocks until killed; a shutdown hook closes socket and store."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [dao.jing.dht :as dht]
            [dao.jing.file :as jing-file]
            [dao.jing.mem :as jing-mem]
            [dao.space.dht :as space-dht]))


(defn- usage
  []
  (str "usage: clojure -M -m dao.jing.dht.peer [--dir PATH] [--port N]
                        [--bind-host H] [--peers H:P,...] [--publish true|false]


  A standalone dao.jing.dht storage peer: a dao.space.dht node over a
  durable jing.file content log with a stepping driver.  Absent --peers
  runs solo (no socket); with contacts it joins the mesh and learns the
  rest of the membership dynamically.  Blocks until killed."))


(defn- parse-peers
  "\"host:port,host:port\" -> [{:host .. :port ..}], or nil."
  [s]
  (when (seq s)
    (->> (str/split s #",")
         (map (fn [x]
                (let [[h p] (str/split (str/trim x) #":")]
                  (when (or (str/blank? h) (not (re-matches #"\d+" (str p))))
                    (throw (ex-info (str "bad --peers entry " (pr-str x) "; want host:port") {})))
                  {:host h :port (Long/parseLong p)})))
         vec)))


(defn- opts
  [args]
  (loop [as args
         acc {:bind-host "127.0.0.1" :port 0 :publish true}]
    (if (empty? as)
      acc
      (let [a (first as)]
        (cond
          (= a "--help") (do (println (usage)) (System/exit 0))

          (= a "--dir") (recur (nnext as) (assoc acc :dir (second as)))
          (= a "--port") (recur (nnext as) (assoc acc :port (Long/parseLong (second as))))
          (= a "--bind-host") (recur (nnext as) (assoc acc :bind-host (second as)))
          (= a "--peers") (recur (nnext as) (assoc acc :peers (parse-peers (second as))))
          (= a "--publish") (recur (nnext as)
                                   (assoc acc :publish (Boolean/parseBoolean (second as))))

          :else (throw (ex-info (str "unknown argument " (pr-str a) "\n" (usage)) {})))))))


(defn- local-store
  [{:keys [dir]}]
  (if dir
    (let [path (str (io/file dir "content.jing"))]
      (println "peer local store:" path)
      (jing-file/create-content-file path))
    (do (println "peer local store: MEMORY ONLY (pass --dir for a durable content log)")
        (jing-mem/create-content-mem))))


(defn -main
  [& args]
  (let [{:keys [dir bind-host port peers publish] :as o} (opts args)
        node (space-dht/join
               {:local (local-store o)
                :peers (or peers [])
                :publish? publish
                :bind-host bind-host
                :bind-port port})]
    (if-let [refusal (space-dht/refusal node)]
      (do (binding [*out* *err*]
            (println "peer refused:" refusal))
          (System/exit 1))
      (let [running (atom true)
            node (atom node)
            driver (doto (Thread.
                           (fn []
                             (while @running
                               (swap! node (fn [n] (first (space-dht/step n (System/currentTimeMillis)))))
                               (Thread/sleep 5))))
                     (.setDaemon true)
                     (.start))]
        (println "peer id" (subs (name (get-in @node [:composition ::dht/id])) 0 16)
                 (if (seq peers)
                   (str "joined via " (str/join "," peers))
                   "solo (no bootstrap contacts)")
                 (str "udp " bind-host ":" (if (pos? port) port "ephemeral"))
                 (str "publish " publish))
        (.addShutdownHook (Runtime/getRuntime)
                          (Thread. (fn []
                                     (reset! running false)
                                     (.join ^Thread driver 2000)
                                     (space-dht/close! @node))))
        (.join (Thread/currentThread))))))
