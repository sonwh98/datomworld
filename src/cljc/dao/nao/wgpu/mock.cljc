(ns dao.nao.wgpu.mock
  "Deterministic terminal evidence for admitted NWGP command batches."
  (:require [dao.nao.wgpu.custodian :as custodian]
            [dao.nao.wgpu.ledger :as ledger]
            [dao.nao.wgpu.schema :as schema]
            [dao.nao.wgpu.word :as word]))


(defn open
  ([epoch] (open epoch {}))
  ([epoch options]
   {:custody (custodian/open epoch options) :sequence word/zero}))


(defn accounting
  [{s :custody}]
  (assoc (ledger/summary (:ledger s))
         :resources (count (:objects s))
         :surfaces (count (:surfaces s))
         :in-flight (count (:pending s))
         :transient-submissions (count (:transient-requests s))
         :readbacks (count (:readbacks s))
         :external-leases (count (:leases s))
         :prefix (:prefix s)))


(defn event
  "Deliver an explicit terminal or local event. Return [mock emitted-output]."
  [{s :custody :as mock} value]
  (let [[s output] (custodian/step s value)]
    [(assoc mock :custody s) output]))


(defn- terminal-reply
  [mock batch {:keys [submit complete? presentation-reason]}]
  (let [s (:custody mock)
        {:keys [queue? entities surface-change]} (get-in s [:pending (:request batch)])
        [command subject] (first (:commands batch))
        surface (:surface batch)
        milestone (get-in s [:surfaces surface :milestone] :none)
        seq (if (and queue? (= submit :accept)) (word/add (:sequence mock) word/one) (:sequence mock))
        definitions (mapv (fn [{:keys [kind id]}] [:acknowledged (schema/opcodes kind) id]) entities)
        facts (cond
                (= submit :reject)
                [[:rejected (schema/opcodes (cond
                                              (some #{[:submit]} (:commands batch)) :submit
                                              command command
                                              :else (ffirst (:definitions batch)))) :validation]]
                (= submit :unknown) (conj definitions [:acceptance-unknown
                                                       (schema/opcodes (if (some #{[:submit]} (:commands batch))
                                                                         :submit (or command (ffirst (:definitions batch)))))
                                                       :timeout])
                queue?
                (cond-> (conj definitions [:wgpu/frame-submitted seq])
                  (pos? surface) (conj [:presentation-outcome (:request batch)
                                        (if presentation-reason :failure :success) milestone presentation-reason])
                  complete? (conj [:completed-prefix seq]))
                :else (into definitions
                            (case command
                              :drain [[:drained]]
                              :destroy [[:acknowledged 100 subject]]
                              :release [[:acknowledged 98 subject]]
                              :attach-surface [[:acknowledged 102 word/zero]]
                              :configure [[:acknowledged 96 word/zero] [:surface-ready (:milestone surface-change)]]
                              :detach [[:acknowledged 103 word/zero]]
                              [])))]
    [(assoc mock :sequence seq) (custodian/reply batch facts)]))


(defn execute
  "Run one complete batch. Return [mock trace], where trace contains correlated
   reply packets and any local reclaim actions. Defaults to immediate acceptance,
   presentation and completion; tests may defer completion or inject a failure."
  ([mock batch] (execute mock batch {}))
  ([mock batch options]
   (let [policy (merge {:submit :accept :complete? true :destroy-success? true :drain-success? true} options)
         tag (if (or (contains? options :bindings) (contains? options :requirements)) :plan :batch)
         context (select-keys options [:claims :attempt :bindings :requirements])
         [mock output] (event mock [tag batch context])]
     (loop [mock mock output output trace []]
       (cond
         (nil? output) [mock trace]
         (= :destroy-for-reclaim (:kind output))
         (let [[mock next] (event mock [:reclaim-result (:epoch output) (:id output) (:destroy-success? policy)])]
           (recur mock next (conj trace output)))
         (= :drain-for-reclaim (:kind output))
         (let [[mock next] (event mock [:reclaim-drained (:epoch output) (:request output) (:drain-success? policy)])]
           (recur mock next (conj trace output)))
         (contains? output :commands)
         (let [[mock _] (event mock [:append (:request output) :confirmed])
               [mock facts] (terminal-reply mock output policy)
               [mock facts] (event mock [:facts facts])]
           [mock (conj trace facts)])
         :else [mock (conj trace output)])))))


(defn replay
  "Consume a finite sequence, returning a fresh trace and final accounting."
  [mock batches]
  (let [[mock trace] (reduce (fn [[mock trace] batch]
                               (let [[mock output] (execute mock batch)]
                                 [mock (into trace output)]))
                             [mock []] batches)]
    {:mock mock :trace trace :accounting (accounting mock)}))
