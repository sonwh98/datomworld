(ns dao.nao.wgpu.device
  "Selection validation mechanics for the host-local GPU stream composition in dao.nao.wgpu."
  (:require [dao.nao.wgpu.boundary :as boundary]
            [dao.nao.wgpu.word :as word]
            [dao.stream :as stream]
            [dao.stream.ringbuffer :as ring]))


(defn- bounded-natural?
  [value]
  (and (integer? value) (<= 0 value 9007199254740991)))


(defn- valid-facts?
  [facts]
  (and (map? facts)
       (let [{:keys [reader writer admission]} facts]
         (and (stream/reader? reader)
              (stream/writer? writer)
              (boundary/valid-admission? admission)))))


(defn- valid-budgets?
  [budgets]
  (and (map? budgets)
       (every? (fn [[k n]]
                 (case k
                   (:device-bytes :readback-bytes) (or (word/pair? n) (bounded-natural? n))
                   (:max-in-flight :max-resources) (and (word/u32? n) (pos? n))
                   false))
               budgets)))


(defn ^:no-doc valid-selection?
  [{:keys [backend surfaces surface] :as selection}]
  (and (#{:mock :webgpu :wgpu-rs :headless} backend)
       (every? (fn [[k v]]
                 (case k
                   :backend true
                   :power (#{:high-performance :low-power} v)
                   :surface (keyword? v)
                   :surfaces (and (map? v) (every? keyword? (keys v))
                                  (every? some? (vals v)))
                   :features (and (set? v) (every? keyword? v))
                   :limits (and (map? v) (every? keyword? (keys v))
                                (every? bounded-natural? (vals v)))
                   :facts (valid-facts? v)
                   :imports (map? v)
                   :budgets (valid-budgets? v)
                   false))
               selection)
       (if (= :headless backend)
         (and (nil? surface) (empty? surfaces))
         (or (nil? surface) (contains? surfaces surface)))))


(defn ^:no-doc create-default-facts!
  "Create the owned facts destination used by open-gpu!."
  [admission]
  (let [{:keys [max-entries max-retained-bytes]} admission
        result (ring/create! {:dao.stream/type :local/wgpu-facts ring/capacity-key max-entries}
                             {:max-retained-bytes max-retained-bytes
                              :measure #(boundary/fact-size admission %)
                              :cursor-keys [:local/wgpu-facts :dao.stream/position]})]
    (if-not (= :dao.stream/ok (:dao.stream/outcome result))
      result
      (let [handle (:dao.stream/handle result)
            reader (reify
                     stream/IDaoStreamDescriptor
                     (descriptor [_] (stream/descriptor handle))


                     stream/IDaoStreamReader

                     (cursor [_ anchor] (stream/cursor handle anchor))

                     (next [_ cursor] (stream/next handle cursor)))
            writer (reify
                     stream/IDaoStreamDescriptor
                     (descriptor [_] (stream/descriptor handle))


                     stream/IDaoStreamWriter

                     (append! [_ fact] (stream/append! handle fact))


                     stream/IDaoStreamClosable

                     (close! [_] (stream/close! handle)))]
        (stream/ok-result {:reader reader :writer writer :admission admission})))))


(defn ^:no-doc deposit!
  "Deposit a fact within the destination's declared admission limits."
  [facts fact]
  (boundary/deposit! facts fact))


(defn ^:no-doc open-with!
  "Compose the selected constructor with facts creation and the initial cursor."
  [selection create-facts! create-gpu!]
  (let [override (:facts selection)
        facts (if override (stream/ok-result override) (create-facts!))]
    (if-not (= :dao.stream/ok (:dao.stream/outcome facts))
      facts
      (let [{:keys [reader writer admission]} facts
            minted (stream/cursor reader :dao.stream/newest)
            result (if (= :dao.stream/ok (:dao.stream/outcome minted))
                     (create-gpu! selection {:writer writer :admission admission :owned? (nil? override)})
                     minted)]
        (if (= :dao.stream/ok (:dao.stream/outcome result))
          (stream/ok-result {:gpu (:dao.stream/handle result) :facts reader :cursor (:dao.stream/cursor minted)})
          (do
            (when-not override (stream/close! writer))
            result))))))
