(ns dao.stream.seq
  "Finite data as settled, replayable memory logs."
  (:require
    [dao.stream :as stream]
    [dao.stream.memory-log :as log]))


(defn signal!
  "Publish the A2 writer settlement on the owner's separate control stream."
  [settlement sid writer fault]
  (stream/append! settlement
                  (cond-> {:dao.stream.flow/stream sid
                           :dao.stream/identity (:dao.stream/identity (stream/descriptor writer))
                           :dao.stream.flow/writer-settled? true}
                    fault (assoc :dao.stream.flow/fault fault))))


(defn- memory-handle
  []
  (:dao.stream/handle (log/create! {:dao.stream/type log/transport-type})))


(defn- settle-owned!
  "With one producer and no stages, the owner can consume A2 immediately."
  [writer]
  (let [settlement (memory-handle)]
    (try
      (signal! settlement ::input writer nil)
      (let [cursor (:dao.stream/cursor (stream/cursor settlement stream/anchor-oldest))
            record (:dao.stream/value (stream/next settlement cursor))]
        (when-not (and (= ::input (:dao.stream.flow/stream record))
                       (= (:dao.stream/identity (stream/descriptor writer))
                          (:dao.stream/identity record))
                       (true? (:dao.stream.flow/writer-settled? record)))
          (throw (ex-info "Missing or invalid writer settlement" {:code ::invalid-settlement})))
        (stream/close! writer))
      (finally
        (stream/close! settlement)))))


(defn from-seq
  "Append a finite seqable in seq order and return a settled memory log.
   nil is empty. Maps yield entries and sets have only their native seq order.
   Strings are scalars and refused until a character convention is defined.
   The caller owns finiteness. :limit n refuses an (n+1)st value instead of
   truncating. Realization follows append progress, subject to source chunking."
  [input & {:keys [limit] :as opts}]
  (when (and (contains? opts :limit) (not (and (integer? limit) (<= 0 limit))))
    (throw (ex-info "Expected a non-negative integer limit" {:code ::invalid-limit})))
  (when (string? input)
    (throw (ex-info "Strings have no character convention" {:code ::string-input})))
  (when-not (or (nil? input) (seqable? input))
    (throw (ex-info "Expected a seqable input" {:code ::not-seqable})))
  (let [writer (memory-handle)]
    (loop [xs (seq input) n 0]
      (when xs
        (when (= n limit)
          (throw (ex-info "Input exceeds :limit" {:code ::limit-exceeded :limit limit})))
        (stream/append! writer (first xs))
        (recur (next xs) (inc n))))
    (settle-owned! writer)
    writer))
