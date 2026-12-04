(ns dao.star.content-test
  (:require #?(:cljd [cljd.test :refer [deftest is testing]]
               :clj [clojure.test :refer [deftest is testing]]
               :cljs [cljs.test :refer-macros [deftest is testing]])
            [dao.jing :as jing]
            [dao.star.content :as content]
            [dao.star.facts :as facts]
            [dao.stream :as stream]
            [dao.stream.remote :as remote]
            [dao.stream.ringbuffer :as ring]))


(defn- buffer
  []
  (:dao.stream/handle (ring/create! {:dao.stream/type ring/transport-type
                                     ring/capacity-key 64})))


(defn- identity-of
  [h]
  (:dao.stream/identity (stream/descriptor h)))


(defn- read-from
  [h anchor]
  (stream/next h (:dao.stream/cursor (stream/cursor h anchor))))


(defn- peer
  [table]
  (let [outbound (buffer)
        inbound (buffer)
        events (buffer)
        ids (atom {})
        channel (:dao.stream/descriptor (stream/descriptor outbound))
        cursor (atom (:dao.stream/cursor (stream/cursor outbound :dao.stream/oldest)))
        attach! (remote/attacher
                  {:dao.stream.remote/channels
                   {channel {:reader inbound
                             :writer (content/track-appends outbound (constantly true)
                                                            #(swap! ids assoc %1 %2))}}
                   :dao.stream.remote/events events})]
    {:channel channel :events events :ids ids :inbound inbound :outbound outbound
     :mirror! #(swap! cursor (fn [c] (remote/mirror-step @table outbound c inbound)))
     :attach! (fn [identity]
                (:dao.stream/handle (attach! {:dao.stream/type :dao.stream/remote
                                              :dao.stream/identity identity
                                              :dao.stream/channel channel})))}))


(defn- wire!
  [peer identity op arg]
  (let [id (str (random-uuid))
        inbound (:inbound peer)
        cursor (:dao.stream/cursor (stream/cursor inbound :dao.stream/newest))]
    (stream/append! (:outbound peer)
                    {:dao.stream.remote/id id :dao.stream/identity identity
                     :dao.stream.remote/op op :dao.stream.remote/args [arg]})
    ((:mirror! peer))
    (loop [cursor cursor]
      (let [r (stream/next inbound cursor)
            v (:dao.stream/value r)]
        (cond
          (= id (:dao.stream.remote/id v)) v
          (= :dao.stream/ok (:dao.stream/outcome r)) (recur (:dao.stream/cursor r))
          :else r)))))


(defn- append!
  [peer entry value]
  (:dao.stream/outcome (wire! peer entry :dao.stream/append! value)))


(defn- fetch-state
  [peer service]
  (let [attach! (:attach! peer)]
    (content/fetch-state (attach! (:requests service))
                         (attach! (:answers service)) (:events peer))))


(defn- drive-fetch!
  [peer service address serve? initial]
  (loop [state initial, tick 0]
    (let [{:keys [state completion] :as result}
          (content/fetch-step state address @(:ids peer) 8 tick 40)]
      (if completion
        result
        (do ((:mirror! peer))
            (when (and serve? (> tick 3)) ((:serve! service) 8))
            (recur state (inc tick)))))))


(defn- fetch!
  [peer service address serve?]
  (:completion (drive-fetch! peer service address serve? (fetch-state peer service))))


(deftest gate-3-content-round-trip
  (let [payload {:yin.k/continuation [1 2 3]}
        pack (jing/segment-key payload)
        image-value [:module/image]
        image (jing/segment-key image-value)
        manifest-value {:yin.module/name 'demo.mod :yin.module/derivations {:yin.semantic/code image}}
        manifest (jing/segment-key manifest-value)
        guessed (jing/segment-key [:private])
        missing (jing/segment-key [:missing])
        corrupt (jing/segment-key [:corrupt])
        storage (atom {pack (jing/canonical-bytes payload)
                       manifest (jing/canonical-bytes manifest-value)
                       image (jing/canonical-bytes image-value)
                       corrupt (jing/canonical-bytes :wrong)
                       guessed (jing/canonical-bytes [:private])
                       missing nil})
        reads (atom [])
        store {:get-bytes-fn (fn [a fallback] (swap! reads conj a) (get @storage a fallback))}
        decision (content/decision-medium)
        history (atom [])
        add! (fn [s fact]
               (swap! history conj {:lineage s :position (count @history) :value fact}))
        position #(count @history)
        publish! #(content/publish-index! decision store (position) @history)
        private-a (buffer)
        private-b (buffer)
        live (atom true)
        opts {:store store :decision decision :position position :live? #(deref live) :capacity 16}
        a (content/open! (assoc opts :lineage "a" :private-facts private-a))
        b (content/open! (assoc opts :lineage "b" :private-facts private-b))
        table (atom (merge (:entries a) (:entries b)))
        p (peer table)
        q (peer table)
        replacement (peer table)
        export (facts/export "a" "park" pack "custody" {:yin.k/modules {'demo.mod manifest}})
        get-pack {:jing/request "request" :jing/get pack}
        read-answers (fn [peer service]
                       (wire! peer (:answers service) :dao.stream/cursor
                              :dao.stream/newest))]
    (is (= :export (facts/fact-kind export)))
    (is (= "custody" (:dao.star/custody-occurrence export)))
    (is (= {'demo.mod manifest} (get-in export [:dao.star/modules :yin.k/modules])))
    (let [coordinate (content/coordinate a (:channel p))]
      (is (= :dao.jing/remote (:dao.jing/type coordinate)))
      (is (not= (:dao.jing/requests coordinate) (:dao.jing/answers coordinate)))
      (is (not (some #{(:bootstrap-credential a)} (tree-seq coll? seq coordinate)))))
    (is (= :dao.stream/refused (append! p (:requests a) get-pack)))
    (is (= :dao.stream/refused (:lost (fetch! p a pack true))))
    (is (empty? @reads))
    (is (= :dao.stream/ok (append! p (:binding a) (:bootstrap-credential a))))
    (is (= :dao.stream/refused (append! q (:binding a) (:bootstrap-credential a))))
    (is (= :dao.star/bound
           (:dao.stream/value (read-from (:binding-acknowledgments a)
                                         :dao.stream/oldest))))
    (let [fact (:dao.stream/value (read-from private-a :dao.stream/oldest))]
      (is (= (identity-of (:outbound p)) (:dao.stream.remote/channel fact)))
      (is (= (jing/sha256 (:bootstrap-credential a)) (:dao.star/credential-digest fact)))
      (add! "a" fact))
    (is (= :dao.stream/ok (append! q (:binding b) (:bootstrap-credential b))))
    (add! "b" (:dao.stream/value (read-from private-b :dao.stream/oldest)))
    (publish!)
    (add! "a" export)
    (is (= :dao.stream/refused (append! p (:requests a) get-pack)))
    (content/publish-index! decision store (position) (rest @history))
    (is (= :dao.stream/refused (append! p (:requests a) get-pack)))
    (doseq [address [missing corrupt]]
      (add! "a" (facts/export "a" "park" address "custody" {:yin.k/modules {}})))
    (publish!)
    (is (content/visible? (:dao.stream/value (read-from decision :dao.stream/oldest))
                          (position) "a" pack))
    (is (= :dao.stream/refused (:dao.stream/outcome (read-answers q a))))
    (is (= :dao.stream/refused (append! p (:requests b) get-pack)))
    (reset! reads [])
    (let [refusal (fetch! p a guessed true)]
      (is (= :dao.stream/refused (:lost refusal)))
      (is (contains? @(:ids p) (:id refusal))))
    (is (= :dao.stream/refused (append! p (:requests a)
                                        {:jing/request "put" :jing/put pack
                                         :jing/bytes (jing/bytes->base64 (get @storage pack))})))
    (is (= :dao.stream.remote/no-surface
           (:dao.stream.remote/error (wire! p (:answers a) :dao.stream/append! get-pack))))
    ((:serve! a) 8)
    (is (empty? @reads))
    (is (= :dao.stream/refused (:lost (fetch! q b pack true))))
    (add! "b" (facts/export "b" "park" pack "other" {:yin.k/modules {}}))
    (publish!)
    (doseq [[address value] [[pack payload] [manifest manifest-value] [image image-value]]]
      (let [result (fetch! p a address true)]
        (is (= value (:value result)))
        (is (= (jing/bytes->base64 (get @storage address))
               (some-> (:bytes result) jing/bytes->base64)))))
    (is (= payload (:value (fetch! q b pack true))))
    (is (false? (:found? (fetch! p a missing true))))
    (is (= {:dao.star/error :invalid-content :dao.star/address corrupt}
           (:diagnostic (fetch! p a corrupt true))))
    (let [late (fetch! p a pack false)
          retry (fetch! p a pack true)]
      (is (= :deadline (:retry late)))
      (is (not= (:id late) (:id retry)))
      (is (= payload (:value retry))))
    (testing "A retry keeps the recovered position on the same reflections"
      (let [initial (fetch-state p a)
            started (content/fetch-step initial pack @(:ids p) 8 0 40)]
        (is (nil? (:completion started)))
        ((:mirror! p))
        (dotimes [_ 17]
          (is (= :dao.stream/ok (append! p (:requests a) get-pack)))
          ((:serve! a) 8))
        (let [{:keys [state completion]} (drive-fetch! p a pack false (:state started))
              retry (:completion (drive-fetch! p a pack true (content/fetch-state state)))]
          (is (= :dao.stream/gap (:retry completion)))
          (is (not= (:id completion) (:id retry)))
          (is (= payload (:value retry))))))
    (testing "A rotated credential is issued once and only binds its replacement"
      (let [channel (identity-of (:outbound replacement))
            secret ((:rotate! a) channel)
            prior (:dao.stream/cursor (stream/cursor private-a :dao.stream/newest))]
        (is (string? secret))
        (is (nil? ((:rotate! a) channel)))
        (is (= :dao.stream/refused (append! p (:requests a) get-pack)))
        (is (= :dao.stream/refused (append! p (:binding a) secret)))
        (is (= :dao.stream/refused (append! replacement (:binding a) (:bootstrap-credential a))))
        (is (= :dao.stream/ok (append! replacement (:binding a) secret)))
        (is (= :dao.stream/refused (append! replacement (:binding a) secret)))
        (add! "a" (:dao.stream/value (stream/next private-a prior)))
        (publish!)
        (is (= payload (:value (fetch! replacement a pack true))))
        ((:revoke! a))
        (is (= :dao.stream/refused (append! replacement (:requests a) get-pack)))))
    (reset! live false)
    (is (= :dao.stream/refused (:dao.stream/outcome (read-answers q b))))
    (swap! table #(apply dissoc % ((:reclaim! b))))
    (is (= :dao.stream.remote/not-found (:lost (fetch! q b pack true))))))


(deftest duplicate-answers-complete-once
  (let [requests (buffer)
        answers (buffer)
        events (buffer)
        payload [:pack]
        address (jing/segment-key payload)
        initial (content/fetch-state requests answers events)
        step #(content/fetch-step % address (constantly nil) 8 0 20)
        pending (step initial)
        id (get-in pending [:state :id])
        answer {:jing/request id :jing/found? true
                :jing/bytes (jing/bytes->base64 (jing/canonical-bytes payload))}]
    (is (nil? (:completion pending)))
    (is (= id (get-in (read-from requests :dao.stream/oldest) [:dao.stream/value :jing/request])))
    (stream/append! answers answer)
    (stream/append! answers answer)
    (let [completed (step (:state pending))]
      (is (= payload (get-in completed [:completion :value])))
      (is (= id (get-in completed [:completion :id])))
      (is (nil? (:completion (step (:state completed))))))))


(deftest closed-answer-mint-loses-immediately
  (let [requests (buffer)
        answers (reify stream/IDaoStreamReader
                  (cursor [_ _] {:dao.stream/outcome :dao.stream/closed})

                  (next [_ _] (throw (ex-info "Closed reader was polled" {}))))
        initial (content/fetch-state requests answers (buffer))
        {:keys [state completion]}
        (content/fetch-step initial (jing/segment-key [:pack]) (constantly nil) 8 0 20)]
    (is (= {:lost :dao.stream/closed} (dissoc completion :id)))
    (is (:finished? state))
    (is (= :dao.stream/blocked (:dao.stream/outcome (read-from requests :dao.stream/oldest))))))
