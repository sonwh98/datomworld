(ns dao.star.browser
  "DOM and timer boundaries for a browser-local dao.star tab."
  (:require [clojure.string :as str]
            [dao.star.local :as local]
            [dao.stream :as stream]
            [dao.stream.transit :as transit]))

(defn- sse-event
  [frame]
  (reduce (fn [event line]
            (let [[field value] (str/split line #":" 2)
                  value (str/replace-first (or value "") #"^ " "")]
              (case field
                "event" (assoc event :event value)
                "data" (update event :data conj value)
                event)))
          {:data []}
          (str/split-lines frame)))

(defn project!
  "Dispatch complete SSE frames for this exchange. The Datastar seam takes
   exchange, event name and the data lines, including Datastar field prefixes."
  [exchange dispatch! effect]
  (when (and (= :http/chunk (:http/effect effect))
             (= exchange (:http/exchange effect)))
    (doseq [frame (str/split (str/replace (:http/body effect) #"\r\n?" "\n")
                             #"\n\n")
            :let [{:keys [event data]} (sse-event frame)]
            :when (#{"datastar-patch-elements" "datastar-patch-signals"} event)]
      (dispatch! exchange event data))))

(defn notice!
  "Decode one dao-star-handoff EventSource delivery as portable Transit JSON."
  [notices errors event]
  (when (= "dao-star-handoff" (.-type ^js event))
    (let [value (try (transit/decode (.-data ^js event))
                     (catch :default _ nil))]
      (if (local/valid-notice? value)
        (stream/append! notices value)
        (local/invalid-notice! errors)))))

(defn- drain-projection!
  [handle cursor exchange dispatch!]
  (loop [c cursor]
    (let [r (stream/next handle c)]
      (case (:dao.stream/outcome r)
        :dao.stream/ok (do (project! exchange dispatch! (:dao.stream/value r))
                           (recur (:dao.stream/cursor r)))
        :dao.stream/gap (recur (:dao.stream/cursor r))
        c))))

(defn start!
  "Install a delegated DOM listener and one repeating pump. Assembly supplies
   the controller state atom, projection cursor, input copier (event to plain
   gesture or nil), Datastar dispatch, monotonic clock and interval scheduler.
   An optional notice-source is an existing EventSource. Returns teardown."
  [{:keys [state projection-cursor target event-name copy-input dispatch!
           now schedule! cancel! notice-source]}]
  (let [{:keys [input tick projection exchange notice errors occurrence]} @state
        cursor (volatile! projection-cursor)
        lost? (volatile! false)
        active? (volatile! true)
        on-input (fn [event]
                   (let [{:keys [input-lost? recovery park]} @state]
                     (when (and @active? (not (or @lost? input-lost? recovery)))
                       (when-let [gesture (copy-input event)]
                         (when-not (= :dao.stream/ok
                                      (:dao.stream/outcome (stream/append! input gesture)))
                           (vreset! lost? true)
                           (local/input-loss! errors (or (:occurrence park) occurrence))))))
                   nil)
        on-notice (fn [event]
                    (when @active? (notice! notice errors event)))
        pump (fn []
               (when @active?
                 (stream/append! tick (now))
                 (reset! state (local/step! @state @lost?))
                 (vreset! lost? false)
                 (vreset! cursor (drain-projection! projection @cursor exchange dispatch!))))]
    (.addEventListener ^js target event-name on-input)
    (when notice-source
      (.addEventListener ^js notice-source "dao-star-handoff" on-notice))
    (let [timer (schedule! pump)]
      (fn []
        (when @active?
          (vreset! active? false)
          (cancel! timer)
          (.removeEventListener ^js target event-name on-input)
          (when notice-source
            (.removeEventListener ^js notice-source "dao-star-handoff" on-notice)))))))
