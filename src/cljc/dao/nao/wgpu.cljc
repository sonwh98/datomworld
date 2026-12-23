(ns dao.nao.wgpu
  "Host-local GPU stream composition.

   Default :local/wgpu-facts admission is evict-oldest with at most 64 entries,
   524288 retained payload bytes, 131072 bytes per fact and 4096 bytes per
   diagnostic. Sizes are canonical CBOR bytes, including the fact envelope.
   An override declares :max-fact-bytes and :max-diagnostic-bytes using the
   same units. The caller owns that stream's retention and any rotation."
  (:require [dao.nao.wgpu.boundary :as boundary]
            [dao.nao.wgpu.device :as device]
            [dao.nao.wgpu.mock :as mock]
            [dao.stream :as stream]
            [dao.stream.ringbuffer :as ring]))


(def default-admission
  {:retention :evict-oldest
   :max-entries 64
   :max-retained-bytes 524288
   :max-fact-bytes 131072
   :max-diagnostic-bytes 4096})


(defn create-default-facts!
  "Create the owned facts destination used by open-gpu!."
  []
  (let [{:keys [max-entries max-retained-bytes]} default-admission
        result (ring/create! {:dao.stream/type :local/wgpu-facts ring/capacity-key max-entries}
                             {:max-retained-bytes max-retained-bytes
                              :measure #(boundary/fact-size default-admission %)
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
        (stream/ok-result {:reader reader :writer writer :admission default-admission})))))


(defn deposit!
  "Deposit a fact within the destination's declared admission limits."
  [facts fact]
  (boundary/deposit! facts fact))


(defn open-with!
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


(defn open-gpu!
  "Open a logical GPU and return its writer/closable and initial facts cursor."
  ([selection] (open-gpu! selection {}))
  ([selection constructors]
   (if-not (and (map? selection) (device/valid-selection? selection))
     (stream/outcome-result :dao.stream/invalid-spec)
     (if-let [create! (get (assoc constructors :mock mock/create!) (:backend selection))]
       (open-with! selection create-default-facts! create!)
       (stream/outcome-result :dao.stream/not-found)))))
