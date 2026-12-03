(ns dao.star.standalone-main
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [dao.await :as await]
            [dao.star.standalone :as standalone]
            [dao.stream.http.nio :as nio])
  (:gen-class))


(defn- parse-options
  [args]
  (reduce (fn [opts [flag value]]
            (case flag
              "--host" (if (str/blank? value)
                         (throw (ex-info "Expected a host after --host" {}))
                         (assoc opts :bind-host value))
              "--port" (let [port (when value (parse-long value))]
                         (if (and port (<= 0 port 65535))
                           (assoc opts :bind-port port)
                           (throw (ex-info "Expected a port from 0 to 65535 after --port" {}))))
              (throw (ex-info "Unknown argument" {:argument flag}))))
          {:bind-port 8080 :bind-host "127.0.0.1"}
          (partition-all 2 args)))


(defn- counter-program
  []
  (await/go*
    '[(let [cursor (await/cursor in)]
        (await/>! out 0)
        (do (def count-inputs
              (fn [n]
                (let [input (await/<! cursor)
                      next (+ n (get (get input :signals) :inc 1))]
                  (await/>! out next)
                  (count-inputs next))))
            (count-inputs 0)))]))


(defn- counter-view
  [token n]
  (str "<main id=\"counter\"><output>" n "</output>"
       "<button type=\"button\" data-on:click=\"@post('/k/" token
       "')\">Increment</button></main>"))


(defn -main
  [& args]
  (let [options (parse-options args)
        datastar (slurp (io/resource "datastar.js") :encoding "UTF-8")
        {:keys [boundary step! stop!]}
        (standalone/assemble
          {:program (counter-program)
           :begin-fn (fn [token]
                       (str "<!doctype html><html><head><meta charset=\"utf-8\">"
                            "<title>Counter</title><script type=\"module\">"
                            datastar "</script></head><body data-init=\"@get('/s/"
                            token "')\">" (counter-view token 0) "</body></html>"))
           :project-fn (fn [token model]
                         (str "event: datastar-patch-elements\ndata: elements "
                              (counter-view token model) "\n\n"))
           :subscribe-expired-fn
           (fn []
             (str "event: datastar-patch-elements\ndata: elements "
                  "<main id=\"counter\"><a href=\"/\">Start a new session</a>"
                  "</main>\n\n"))})
        started (System/nanoTime)]
    (try
      (let [server (nio/listen-stepped!
                     boundary
                     (assoc options :wire-limits {:allowed-methods #{"GET" "POST" "DELETE"}}))
            owner (Thread/currentThread)]
        (println "Listening on" (:bind-host options) "port" (:http.nio/port server))
        (while (not (.isInterrupted owner))
          (nio/step! server)
          (step! (quot (- (System/nanoTime) started) 1000000))
          (Thread/sleep 5)))
      (catch InterruptedException _
        (.interrupt (Thread/currentThread)))
      (finally
        (stop!)))))
