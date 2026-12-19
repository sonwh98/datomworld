(ns dao.nao.wgpu.mock
  "Deterministic device evidence for replaying GPU commands."
  (:require [dao.host.bytes :as bytes]
            [dao.nao.wgpu.boundary :as boundary]
            [dao.stream :as stream]
            [dao.stream.base64 :as base64]
            [dao.nao.wgpu.ledger :as ledger]
            [dao.nao.wgpu.word :as word]))


(defn open
  ([epoch] (open epoch {}))
  ([epoch options]
   {:boundary (boundary/open (get options :device :mock) epoch options)}))

(defn accounting
  [{s :boundary}]
  (assoc (ledger/summary (:ledger s))
         :resources (count (:resources s))
         :surfaces (count (:surfaces s))
         :in-flight (count (:pending s))
         :readbacks (count (filter :readback (vals (:pending s))))
         :external-leases (count (:leases s))
         :prefix (:prefix s)))

(defn event
  "Deliver a device fact or local evidence entry. Returns [mock emitted-output]."
  [{s :boundary :as mock} value]
  (let [[next output] (boundary/event s value)]
    [(assoc mock :boundary next) output]))

(defn- dispatch-facts
  [s c {:keys [submit complete? readback-data presentation-reason]
        :or {submit :accept complete? true}}]
  (let [request (:dao.nao.wgpu/request c)
        sequence (word/add (:last-sequence s) word/one)
        correlated {:dao.nao.wgpu/device (:device s) :dao.nao.wgpu/epoch (:epoch s)
                    :dao.nao.wgpu/request request :dao.nao.wgpu/sequence sequence}
        evidence #(assoc correlated :dao.nao.wgpu/event %)
        dispatched (evidence :dao.nao.wgpu/dispatched)
        completion (dissoc (evidence :dao.nao.wgpu/completed) :dao.nao.wgpu/request)
        readback (get-in s [:pending request :readback])
        {:keys [slot generation]} (get-in s [:pending request :presentation])
        readback-fact (when readback
                        (assoc (evidence :dao.nao.wgpu/readback-ready) :dao.nao.wgpu/data
                               (or readback-data
                                   (base64/encode (bytes/alloc (first (:length readback)))))))]
    (case submit
      :validation-failed [(assoc (dissoc (evidence :dao.nao.wgpu/refused) :dao.nao.wgpu/sequence)
                                :dao.nao.wgpu/reason :validation
                                :dao.nao.wgpu/detail :dao.nao.wgpu/validation-failed)]
      :transport-error [dispatched (assoc (evidence :transport-error) :dao.nao.wgpu/reason :internal)]
      :unknown [dispatched (assoc (evidence :dao.nao.wgpu/acceptance-unknown) :dao.nao.wgpu/reason :timeout)]
      :reject (cond-> [dispatched (assoc (evidence :dao.nao.wgpu/execution-failed)
                                        :dao.nao.wgpu/reason :validation) completion]
                readback (conj (assoc (evidence :dao.nao.wgpu/readback-failed)
                                     :dao.nao.wgpu/reason :validation)))
      (cond-> [dispatched (evidence :dao.nao.wgpu/submitted)]
        slot (conj (assoc (evidence :dao.nao.wgpu/presented) :dao.nao.wgpu/surface slot :dao.nao.wgpu/generation generation
                          :dao.nao.wgpu/attempt (:dao.nao.wgpu/attempt c)
                          :dao.nao.wgpu/milestone (get-in s [:surfaces slot :milestone] :none)
                          :dao.nao.wgpu/result (case presentation-reason
                                                 :outdated :outdated
                                                 nil :ok
                                                 :failed)))
        complete? (conj completion)
        (and complete? readback-fact) (conj readback-fact)))))

(defn execute
  "Append a command, apply the supplied evidence policy and return [mock trace]."
  ([mock command] (execute mock command {}))
  ([mock command options]
   (let [[s opening] (boundary/append! (:boundary mock) command)]
     (loop [mock (assoc mock :boundary s)
            work (:effects opening)
            trace [(cond-> (dissoc opening :effects)
                     (and (= :transport-error (:submit options))
                          (some #(= :dispatch (:effect %)) (:effects opening)))
                     (assoc :dao.stream/outcome :dao.stream/transport-error))]]
       (if-let [{:keys [effect command backing child request]} (first work)]
         (let [s (:boundary mock)
               facts (case effect
                       :dispatch (dispatch-facts s command options)
                       :destroy [{:dao.nao.wgpu/device (:device s)
                                  :dao.nao.wgpu/epoch (:epoch s)
                                  :dao.nao.wgpu/event (if (get options :destroy-success? true)
                                                       :destroyed :destroy-failed)
                                  :dao.nao.wgpu/request request :backing backing :child child}]
                       [])
               [mock effects trace]
               (reduce (fn [[m effects trace] fact]
                         (let [[m reply] (event m fact)]
                           [m (into effects (:effects reply))
                            (cond-> trace (seq (:facts reply)) (conj (dissoc reply :effects)))]))
                       [mock [] trace] facts)]
           (recur mock (into (vec (next work)) effects) trace))
         [mock trace])))))

(defn replay
  "Consume a finite sequence, returning a fresh trace and final accounting."
  [mock commands]
  (let [[mock trace] (reduce (fn [[mock trace] command]
                               (let [[mock output] (execute mock command)]
                                 [mock (into trace output)]))
                             [mock []] commands)]
    {:mock mock :trace trace :accounting (accounting mock)}))

(defn- transit!
  [cell f]
  (loop []
    (let [before @cell
          [after reply] (f before)]
      (if (compare-and-set! cell before after) reply (recur)))))

(defn stream-handle
  "Attach a writer to host-owned mock state. Local evidence and ingress share
   the same state cell, including the active epoch used to fence close."
  [cell]
  (let [device (get-in @cell [:boundary :device])
        descriptor {:dao.stream/type :dao.stream/wgpu :dao.stream/identity device :dao.nao.wgpu/backend :mock}]
    (reify
      stream/IDaoStreamDescriptor
      (descriptor [_]
        {:dao.stream/outcome :dao.stream/ok :dao.stream/identity device :dao.stream/descriptor descriptor})
      stream/IDaoStreamWriter
      (append! [_ command]
        (if-not (map? command)
          {:dao.stream/outcome :dao.stream/invalid-value}
          (transit! cell
                    (fn [m]
                      (let [s (:boundary m)
                            command (cond-> command
                                      (not (contains? command :dao.nao.wgpu/request))
                                      (assoc :dao.nao.wgpu/request (word/add (:last-request s) word/one))
                                      (not (contains? command :dao.nao.wgpu/epoch))
                                      (assoc :dao.nao.wgpu/epoch (:epoch s)))
                            [next trace] (execute m command)]
                        [next (assoc (first trace) :facts (into [] (mapcat :facts) trace))])))))
      stream/IDaoStreamClosable
      (close! [_]
        (transit! cell
                  (fn [m]
                    (let [[next reply] (event m {:dao.nao.wgpu/device device :dao.nao.wgpu/epoch (get-in m [:boundary :epoch])
                                                 :dao.nao.wgpu/event :dao.nao.wgpu/closed})]
                      [next (assoc reply :dao.stream/outcome :dao.stream/ok)])))))))


(defn open-stream
  "Host-local mock ingress. A fresh request is assigned in the same atomic
   transition as admission."
  [epoch options]
  (stream-handle (atom (open epoch options))))


(defn- as-word [n]
  (if (word/pair? n) n (word/from-number n)))

(defn create!
  "Create a fresh mock GPU and deposit ready into the declared facts destination."
  [{:keys [budgets] :as selection} {:keys [admission] :as facts}]
  (let [{:keys [device-bytes readback-bytes max-in-flight max-resources]} budgets
        options (assoc (select-keys selection [:surfaces :imports])
                       :device (str (random-uuid)) :admission admission
                       :max-in-flight max-in-flight :max-resources max-resources
                       :budgets (cond-> {}
                                  device-bytes (assoc :device (as-word device-bytes))
                                  readback-bytes (assoc :readback (as-word readback-bytes))))
        cell (atom (open 1 options))]
    (boundary/connect! (:boundary @cell) selection (stream-handle cell) facts)))
