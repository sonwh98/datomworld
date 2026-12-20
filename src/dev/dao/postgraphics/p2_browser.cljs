(ns dao.postgraphics.p2-browser
  (:require [cljs.reader :as reader]
            [dao.jing :as jing]
            [dao.nao.wgpu.flat-codec :as flat]
            [dao.nao.wgpu.web :as web]
            [dao.postgraphics.p2-media :as media]
            [dao.postgraphics.p2-trace :as demo]
            [dao.postgraphics.wgpu.terminal :as terminal]
            [dao.stream :as stream]
            [dao.stream.base64 :as base64]))


(defn- wait-until
  [f]
  (js/Promise.
    (fn [resolve reject]
      (let [deadline (+ (js/performance.now) 10000)]
        (letfn [(poll
                  []
                  (try
                    (if-let [value (f)]
                      (resolve value)
                      (if (< (js/performance.now) deadline)
                        (js/setTimeout poll 5)
                        (reject (js/Error. "Timed out waiting for device evidence"))))
                    (catch :default e (reject e))))]
          (poll))))))


(defn- png
  [w h pixels]
  (let [^js canvas (.createElement js/document "canvas")
        _ (set! (.-width canvas) w)
        _ (set! (.-height canvas) h)
        ^js ctx (.getContext canvas "2d")
        ^js image (.createImageData ctx w h)]
    (.set ^js (.-data image) pixels)
    (.putImageData ctx image 0 0)
    (second (.split (.toDataURL canvas) ","))))


(defn- check-pixels!
  [{:dao.nao.wgpu/keys [extent] :as fact}]
  (let [[w h] extent
        pixels (media/pixels fact)
        reference [64 128 191 255]
        delta (reduce max 0 (map-indexed #(js/Math.abs (- %2 (nth reference (mod %1 4)))) (array-seq pixels)))]
    (when (> delta 2)
      (throw (ex-info "Smoke readback differs from CPU color" {:max-delta delta})))
    {:delta delta :digest (jing/blake3-bytes pixels) :png (png w h pixels)}))


(defn- run-gpu!
  [history facts gpu]
  (let [commands (demo/command-log history)
        cursor (volatile! (:dao.stream/cursor (stream/cursor commands :dao.stream/oldest)))]
    (-> (wait-until
          (fn []
            (let [out (terminal/dispatch-step commands @cursor gpu)]
              (case (:dao.stream/outcome out)
                :dao.stream/full nil
                :dao.stream/ok (do (vreset! cursor (:dao.stream/cursor out)) nil)
                :dao.stream/end true
                (throw (ex-info "Browser command stopped" (assoc out :facts (demo/all-facts facts))))))))
        (.then
          (fn []
            (wait-until
              (fn []
                (let [trace (filter #(= :chrome (:dao.nao.wgpu/device %)) (demo/all-facts facts))]
                  (when-let [bad (some #(when (#{:dao.nao.wgpu/refused :dao.nao.wgpu/lost
                                                 :dao.nao.wgpu/execution-failed :dao.nao.wgpu/readback-failed}
                                               (:dao.nao.wgpu/event %)) %) trace)]
                    (throw (ex-info "Browser dispatch failed" (assoc bad :diagnostics (filterv #(= :dao.nao.wgpu/diagnostic (:dao.nao.wgpu/event %)) trace)))))
                  (some #(when (= :dao.nao.wgpu/readback-ready (:dao.nao.wgpu/event %)) %) trace)))))))))


(defn- fixture-probe!
  [{:keys [fixture commands history]}]
  (let [address (demo/history-address commands)
        _ (when-not (= history address)
            (throw (ex-info "Browser and headless command histories differ" {:expected history :actual address})))
        facts (demo/facts-log)
        gpu (web/open-stream {:identity :chrome :facts facts})]
    (-> (run-gpu! commands facts gpu)
        (.then (fn [readback]
                 (let [[w h] (:dao.nao.wgpu/extent readback)
                       pixels (media/pixels readback)
                       peer-delta (media/compare! (assoc fixture :golden (:peer fixture)) pixels)]
                   {:artifact [(demo/artifact-name (:id fixture)) (png w h pixels)]
                    :result {:sample (:id fixture) :history address
                             :pixel-digest (jing/blake3-bytes pixels)
                             :max-delta (media/compare! fixture pixels) :max-peer-delta peer-delta
                             :samples (or (:samples fixture) (* w h))}})))
        (.finally #(stream/close! gpu)))))


(defn- sha-256
  [^js payload]
  (-> (.digest (.-subtle js/crypto) "SHA-256" payload)
      (.then (fn [digest]
               (apply str (map #(.padStart (.toString % 16) 2 "0")
                               (array-seq (js/Uint8Array. digest))))))))


(defn- replay-row!
  "One capture row: the readback, the adapter that produced it and the digest
   of the exact bytes the browser consumed, which must be the digest the
   emitter recorded for this workload."
  [id emitted payload commands facts readback]
  (let [{:dao.nao.wgpu/keys [extent request]} readback
        events (demo/all-facts facts)
        adapter (some :dao.nao.wgpu/adapter events)
        submitted (mapv :dao.nao.wgpu/request
                        (filter #(= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %)) events))]
    (when-not (and adapter
                   (= request (:dao.nao.wgpu/request (peek commands)))
                   (= (mapv :dao.nao.wgpu/request commands) submitted))
      (throw (ex-info "Incomplete Chrome replay" {:id id :request request :submitted submitted})))
    (-> (sha-256 payload)
        (.then (fn [digest]
                 (when-not (= digest emitted)
                   (throw (ex-info "Browser bytes differ from the emitted batch"
                                   {:id id :emitted emitted :received digest})))
                 {:id id :extent extent :adapter adapter :sha256 digest
                  :pixels (base64/encode (media/pixels readback))})))))


(defn- replay-batch!
  "Decode the batch with the portable decoder and hand the same commands to the
   browser handler through the portable terminal. The stream closes whichever
   way the replay ends."
  [id emitted payload]
  (let [{:keys [commands refusal]} (flat/decode payload)]
    (when refusal
      (throw (ex-info "U1 replay decode failed" {:id id :refusal refusal})))
    (let [facts (demo/facts-log)
          gpu (web/open-stream {:identity :chrome :facts facts})]
      (-> (run-gpu! commands facts gpu)
          (.then (fn [readback] (replay-row! id emitted payload commands facts readback)))
          (.finally #(stream/close! gpu))))))


(defn- replay-probe!
  "Fetch one emitted U1 batch and replay it."
  [{:keys [id sha256]}]
  (-> (js/fetch (str "/p3-replay/" id ".dwgb"))
      (.then (fn [^js response]
               (when-not (.-ok response)
                 (throw (ex-info "Missing U1 replay bytes" {:id id})))
               (.arrayBuffer response)))
      (.then (fn [buffer]
               (replay-batch! id sha256 (js/Uint8Array. buffer))))))


(defn- run-replay!
  "Replay the emitter's workloads in its order. The manifest names them; the
   browser holds no workload list of its own."
  []
  (-> (js/fetch "/p3-replay/manifest.json")
      (.then (fn [^js response]
               (when-not (.-ok response)
                 (throw (ex-info "Missing replay manifest" {})))
               (.json response)))
      (.then (fn [^js manifest]
               (reduce (fn [previous workload]
                         (.then previous (fn [rows] (.then (replay-probe! workload) #(conj rows %)))))
                       (js/Promise.resolve [])
                       (map #(js->clj % :keywordize-keys true) (array-seq (.-workloads manifest))))))))


(defn- verify-surface!
  [^js canvas gpu facts history]
  (let [present (-> (demo/presentation-command history)
                    (dissoc :dao.nao.wgpu/uploads)
                    (update :dao.nao.wgpu/steps #(subvec % 0 1)))
        base (count history)
        append! (fn [n c expected]
                  (let [out (stream/append! gpu (assoc c :dao.nao.wgpu/request [(+ base n) 0]
                                                       :dao.nao.wgpu/epoch 1))]
                    (when-not (= expected (:dao.stream/outcome out))
                      (throw (ex-info "Unexpected browser append outcome" out)))))
        attempt (fn [generation id]
                  (assoc present :dao.nao.wgpu/attempt id :dao.nao.wgpu/surface {:slot :main :generation generation}))
        fact (fn [n event]
               (some #(when (= [[(+ base n) 0] event :chrome]
                               ((juxt :dao.nao.wgpu/request :dao.nao.wgpu/event :dao.nao.wgpu/device) %)) %)
                     (demo/all-facts facts)))
        await! (fn [n event] (wait-until #(fact n event)))
        check! (fn [condition message] (when-not condition (throw (js/Error. message))))]
    (append! 1 (attempt 1 :demo/credit) :dao.stream/ok)
    (check! (fact 1 :dao.nao.wgpu/dispatched) "Presentation did not dispatch during append")
    (append! 2 (attempt 1 :demo/outdated) :dao.stream/full)
    (-> (await! 1 :dao.nao.wgpu/presented)
        (.then (fn [_]
                 (set! (.-width canvas) 49)
                 (append! 2 (attempt 1 :demo/outdated) :dao.stream/ok)
                 (check! (= :outdated (:dao.nao.wgpu/result (fact 2 :dao.nao.wgpu/presented)))
                         "Resized canvas did not report outdated presentation")
                 (check! (nil? (fact 2 :dao.nao.wgpu/dispatched)) "Outdated texture reached the queue")
                 (append! 3 (attempt 1 :demo/stale) :dao.stream/ok)
                 (check! (= :stale (:dao.nao.wgpu/reason (fact 3 :dao.nao.wgpu/refused)))
                         "Previous generation accepted a late pass")
                 (append! 4 (assoc (first history) :dao.nao.wgpu/generation 2) :dao.stream/ok)
                 (await! 4 :dao.nao.wgpu/submitted)))
        (.then (fn [_]
                 (append! 5 (attempt 2 :demo/recovered) :dao.stream/ok)
                 (await! 5 :dao.nao.wgpu/presented)))
        (.then (fn [f]
                 (check! (= :ok (:dao.nao.wgpu/result f)) "New surface generation could not present")
                 (append! 6 (demo/program :demo/invalid "not a valid WGSL module" [] []) :dao.stream/ok)
                 (await! 6 :dao.nao.wgpu/execution-failed)))
        (.then (fn [f]
                 (check! (and (fact 6 :dao.nao.wgpu/dispatched)
                              (nil? (fact 6 :dao.nao.wgpu/submitted))
                              (= :dao.nao.wgpu/validation-failed (:dao.nao.wgpu/detail f)))
                         "Validation failure has incorrect dispatch evidence")
                 {:credit :dao.stream/full :outdated-generation 1 :recovered-generation 2
                  :validation :dao.nao.wgpu/validation-failed})))))


(defn- run-demo!
  [canvas]
  (let [history (demo/trace)
        facts (demo/facts-log)
        mock (demo/mock-peer facts)
        gpu (web/open-stream {:identity :chrome :surfaces {:main canvas} :facts facts})]
    (demo/consume (demo/command-log history) mock)
    (-> (run-gpu! history facts gpu)
        (.then (fn [readback]
                 (let [command (demo/presentation-command history)
                       chrome (demo/observe facts :chrome command)
                       headless (demo/observe facts :mock command)
                       {:keys [png digest delta]} (check-pixels! readback)]
                   (when-not (= chrome headless)
                     (throw (ex-info "Peers disagree" {:chrome chrome :mock headless})))
                   {:artifacts [["smoke" png]]
                    :report {:gate :stream-smoke-and-fixture-probes :history (demo/history-address history)
                             :pixel-digest digest :max-delta delta :presentation chrome
                             :facts (mapv #(dissoc % :dao.nao.wgpu/data) (demo/all-facts facts))}})))
        (.then (fn [smoke]
                 (.then (verify-surface! canvas gpu facts history)
                        (fn [result]
                          (-> smoke
                              (assoc-in [:report :surface-probe] result)
                              (assoc-in [:report :facts]
                                        (mapv #(dissoc % :dao.nao.wgpu/data) (demo/all-facts facts))))))))
        (.then (fn [smoke]
                 (-> (js/fetch "/media-inputs.edn")
                     (.then (fn [^js response]
                              (when-not (.-ok response) (throw (js/Error. "Missing SDR plane fixtures")))
                              (.text response)))
                     (.then (fn [input]
                              (reduce (fn [previous fixture]
                                        (.then previous
                                               (fn [report]
                                                 (.then (fixture-probe! fixture)
                                                        (fn [{:keys [artifact result]}]
                                                          (-> report
                                                              (update :artifacts conj artifact)
                                                              (update-in [:report :fixture-probes] (fnil conj []) result)))))))
                                      (js/Promise.resolve smoke) (reader/read-string input))))))))))


(defn- display!
  [artifacts]
  (let [gallery (.getElementById js/document "artifacts")]
    (doseq [[name data] artifacts
            :let [label (case name
                          "smoke" "Presentation and staged upload"
                          "nested-stencil" "Nested stencil and outlined curved text"
                          "yuv-3d-hud" "NV12 and P010 with depth geometry and HUD"
                          "fox-body-walk-tick-7" "Skinned fox body at walk tick 7"
                          "fox-body-walk-tick-9" "Skinned fox body at walk tick 9"
                          name)
                  figure (.createElement js/document "figure")
                  image (.createElement js/document "img")
                  caption (.createElement js/document "figcaption")]]
      (set! (.-src image) (str "data:image/png;base64," data))
      (set! (.-alt image) label)
      (set! (.-textContent caption) label)
      (.append figure image caption)
      (.append gallery figure))))


(defn init
  []
  (let [canvas (.getElementById js/document "preview")
        result (.getElementById js/document "result")
        finish! (fn [status edn artifacts replay]
                  (set! (.-textContent result) edn)
                  (aset (.-dataset result) "status" status)
                  (when (aget js/window "p2Headless")
                    (js/fetch "/result" #js {:method "POST"
                                             :body (js/JSON.stringify #js {:status status :edn edn
                                                                           :artifacts (clj->js artifacts)
                                                                           :replay (clj->js replay)})})))]
    (-> (if (aget js/window "p3Replay")
          (.then (run-replay!) (fn [rows] (finish! "ok" "U1 replay complete" [] rows)))
          (.then (run-demo! canvas)
                 (fn [{:keys [report artifacts]}]
                   (display! artifacts)
                   (finish! "ok" (pr-str report) artifacts nil))))
        (.catch (fn [error]
                  (finish! "failed" (str error " " (pr-str (ex-data error))) [] nil))))))
