(ns daostar-demo.main
  (:require [clojure.java.io :as io]
            [dao.await :as await]
            [dao.postgraphics.world :as world]
            [dao.star.lease :as lease]
            [dao.star.standalone :as standalone]
            [dao.stream :as stream]
            [dao.stream.http.nio :as nio]
            [dao.stream.memory-log :as log]
            [daostar-demo.gpu :as gpu]
            [daostar-demo.scene :as scene :refer [require!]]
            [daostar-demo.software-terminal :as software])
  (:import [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]))


(def host "127.0.0.1")
(def port 8765)


(defn- app-edge
  "dao.star gives each HTTP lineage a VM. These VMs relay signals to one
   application log. The counter reducer has one owner across lineages."
  [medium]
  (await/go {:env {'app medium}}
            (let [input (await/cursor in)]
              (await/>! out :ready)
              (do (def relay
                    (fn []
                      (let [event (await/<! input)]
                        (await/>! app {:kind :action :step (get (get event :signals) :step)})
                        (relay))))
                  (relay)))))


(defn- append!
  [medium value]
  (let [result (stream/append! medium value)]
    (require! (= :dao.stream/ok (:dao.stream/outcome result)) "Stream append failed" result)))


(defn- publish-world!
  [medium model]
  (append! medium {:kind :world :revision (:revision model) :world (scene/compile-world model)}))


(defn- read-events
  "Advance only the named observer. Offsets are absolute in this complete log."
  [medium {:keys [cursor position] :as reader}]
  (let [{:keys [values gap?] next-cursor :cursor} (lease/drain medium cursor)]
    (require! (not gap?) "Complete demo log reported a gap" {})
    [(assoc reader :cursor next-cursor :position (+ position (count values)))
     (mapv (fn [offset value] (assoc value :position offset)) (iterate inc position) values)]))


(defn- step-core
  [medium reader]
  (let [[reader events] (read-events medium reader)]
    (reduce (fn [{:keys [model] :as core} {:keys [kind step position]}]
              (if (and (= kind :action) (integer? step) (<= 1 step 9))
                (let [model (-> model (update :revision inc) (update :total + step))]
                  (publish-world! medium model)
                  (assoc core :model model :last-action position))
                core))
            reader events)))


(defn- evidence!
  [dir world frame {:keys [wire readback-wire pixels]}]
  (let [prefix (str "revision-" (:revision frame))
        artifact #(io/file dir (str prefix %))]
    (software/write-png! (artifact ".png") pixels gpu/stride)
    (doseq [[suffix ^bytes data] [[".plan.nwgp" wire] [".readback.nwgp" readback-wire]
                                  [".world.cbor" (world/canonical-bytes world)]]]
      (with-open [out (io/output-stream (artifact suffix))]
        (.write out data)))
    (spit (artifact ".edn") (str (pr-str frame) "\n"))))


(defn- step-gpu
  [medium dir reader]
  (let [[reader events] (read-events medium reader)]
    (reduce (fn [reader {:keys [kind world position]}]
              (case kind
                :action (assoc reader :last-action position)
                :world (let [[next frame artifacts] (gpu/render (:engine reader) world position)]
                         (evidence! dir world frame artifacts)
                         (append! medium frame)
                         (assoc reader :engine next))
                reader))
            reader events)))


(defn- step-html
  [medium reader]
  (let [[reader events] (read-events medium reader)]
    (reduce (fn [reader {:keys [kind world position] :as event}]
              (case kind
                :action (assoc reader :last-action position)
                :world (assoc reader :world world :world-position position)
                :frame (let [world (:world reader)
                             identity (scene/identity-of world)
                             selection (:latch-selection event)]
                         (require! (and (= identity (select-keys event (keys identity)))
                                        (= (:world-addr identity) (:world-addr selection))
                                        (= (:frame world) (:revision event))
                                        (= (:world-position reader) (get-in selection [:positions :world])))
                                   "HTML and GPU World identities differ" {:html identity :frame event})
                         (require! (and (= selection (:selection event))
                                        (= (:attempt-id selection) (:attempt-id event)))
                                   "Frozen selection or attempt changed" {:frame event})
                         (assoc reader :panel (assoc (merge event identity) :selection selection :total (scene/total-text world))))
                reader))
            reader events)))


(defn- audit
  [medium {:keys [passive html gpu core] :as state}]
  (let [[passive events] (read-events medium passive)
        [passive frames] (reduce
                           (fn [[reader frames] {:keys [kind revision position step] :as event}]
                             (case kind
                               :action (do (prn [:passive position :action step])
                                           [(assoc reader :last-action position) frames])
                               :world (do (prn [:passive position :world revision]) [reader frames])
                               :frame (do (prn [:passive position :frame revision
                                                (->> (concat (:facts event) (:readback-facts event))
                                                     (mapcat :facts) (map first) distinct vec)])
                                          [reader (conj frames event)])
                               [reader frames]))
                           [passive []] events)]
    (doseq [frame frames
            :let [{:keys [revision world-addr world-digest selection attempt-id plan-digest probes]} frame
                  prior (:prior passive)]]
      (require! (= selection (get-in html [:panel :selection])) "HTML consumed a different selection" {})
      (println (format "PASS World %d  %s" revision world-addr))
      (println "PASS Canonical World digest" world-digest)
      (println "PASS Frozen selection and attempt" attempt-id (world/digest selection))
      (println "PASS NWGP byte round-trip" plan-digest)
      (println "PASS Software readback vs CPU oracle (max RGBA8 channel error)"
               (mapv (juxt :probe :max-channel-error) probes))
      (when prior
        (require! (and (= revision (inc (:revision prior)))
                       (not= world-addr (:world-addr prior))
                       (not= plan-digest (:plan-digest prior))
                       (not= (:draw-digest frame) (:draw-digest prior))
                       (= (:last-action core) (:last-action html) (:last-action gpu) (:last-action passive))
                       (< (:last-action passive) (get-in selection [:positions :world])))
                  "Live interaction or cursor independence failed" {:revision revision})
        (println "PASS POST advanced both peers and the passive cursor at action offset" (:last-action passive))))
    (assoc state :passive (cond-> passive (seq frames) (assoc :prior (peek frames))))))


(defn- step-demo!
  [medium dir state]
  (vreset! state
           (audit medium (-> @state
                             (update :core #(step-core medium %))
                             (update :gpu #(step-gpu medium dir %))
                             (update :html #(step-html medium %))))))


(defn- view
  [token {:keys [revision total world-addr world-digest selection plan-digest]}]
  (str "<main id=\"counter\" data-revision=\"" revision "\">"
       "<h1>DaoStar peer counter</h1><p>Pre-Wave-D · HTML/SSE and headless NWGP custody</p>"
       "<ul><li>Total <output>" total "</output></li><li>World revision " revision "</li>"
       "<li>Frozen attempt " (first (:attempt-id selection)) "</li></ul>"
       "<form data-on:submit__prevent=\"@post('/k/" token "')\">"
       "<label for=\"step\">Increment by</label> "
       "<input id=\"step\" type=\"number\" min=\"1\" max=\"9\" required data-bind:step> "
       "<button type=\"submit\">Add</button></form>"
       "<dl><dt>World address</dt><dd><code>" world-addr "</code></dd>"
       "<dt>World bytes digest</dt><dd><code>" world-digest "</code></dd>"
       "<dt>Frozen selection digest</dt><dd><code>" (world/digest selection) "</code></dd>"
       "<dt>NWGP plan digest</dt><dd><code>" plan-digest "</code></dd></dl></main>"))


(defn- page
  [datastar token panel]
  (str "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">"
       "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
       "<title>DaoStar peer counter</title>"
       "<style>body{margin:3rem auto;padding:0 1rem;max-width:50rem;font:1rem/1.6 system-ui;color:#172941}"
       "input{width:5em}button,input{font:inherit}dd{margin:0 0 .75rem;overflow-wrap:anywhere}</style>"
       "<script type=\"module\">" datastar "</script></head>"
       "<body data-root=\"" token "\" data-signals=\"{step: 1}\" data-init=\"@get('/s/" token "')\">"
       (view token panel) "</body></html>"))


(defn- launch-tab!
  [url]
  (let [opener (if (= "Mac OS X" (System/getProperty "os.name")) "open" "xdg-open")]
    (try
      (.start (ProcessBuilder. ^java.util.List [opener url]))
      (catch java.io.IOException e
        (println "Could not open the browser automatically." (.getMessage e))))))


(defn -main
  [& args]
  (require! (contains? #{[] ["--no-open"]} (vec args)) "Usage: run.sh [--no-open]" {:args args})
  (let [medium (:dao.stream/handle (log/create! {:dao.stream/type log/transport-type}))
        reader #(hash-map :cursor (lease/oldest-cursor medium) :position 0)
        model {:revision 0 :total 0}
        state (volatile! {:core (assoc (reader) :model model)
                          :gpu (assoc (reader) :engine (gpu/open))
                          :html (reader) :passive (reader)})
        base (io/file "target" "daostar-demo")
        _ (.mkdirs base)
        dir (.toFile (Files/createTempDirectory (.toPath base) "run-" (make-array FileAttribute 0)))
        datastar (slurp (io/resource "public/js/datastar.js"))
        panel #(get-in @state [:html :panel])
        {:keys [boundary step! stop!]}
        (standalone/assemble {:program (app-edge medium)
                              :begin-fn #(page datastar % (panel))
                              :project-fn (fn [token _]
                                            (step-demo! medium dir state)
                                            (str "event: datastar-patch-elements\ndata: elements "
                                                 (view token (panel)) "\n\n"))
                              :subscribe-expired-fn
                              (fn []
                                (str "event: datastar-patch-elements\ndata: elements "
                                     "<main id=\"counter\"><a href=\"/\">Reconnect</a></main>\n\n"))})
        url (str "http://" host ":" port "/")
        started (System/nanoTime)]
    (publish-world! medium model)
    (step-demo! medium dir state)
    (try
      (let [listener (nio/listen-stepped! boundary {:bind-host host :bind-port port})]
        (println "Browser" url)
        (println "Artifacts" (.getCanonicalPath dir))
        (println "Click Add to verify the live POST and SSE loop. Stop with Ctrl-C.")
        (when (empty? args) (launch-tab! url))
        (while true
          (nio/step! listener)
          (step! (quot (- (System/nanoTime) started) 1000000))
          (Thread/sleep 5)))
      (finally
        (stop!)))))
