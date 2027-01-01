(ns dao.star.standalone
  "Single-owner Mode 1 composition. The host steps the boundary and the
   application on the same owner, supplying monotonic time as lease ticks."
  (:require [clojure.string :as str]
            [dao.lease :as dl]
            [dao.star.driver :as driver]
            [dao.star.lease :as lease]
            [dao.star.lease.grantor :as grantor]
            [dao.star.router :as router]
            [dao.stream :as stream]
            [dao.stream.http :as http]
            [dao.stream.memory-log :as memory-log]
            [dao.stream.ringbuffer :as ring]))


(def ^:private units {:ms 1})


(def default-timing
  "Durations and the tick period, in milliseconds.  Each renewal interval is
   sized against its duration and the tick period by `lease/renewal-interval`."
  {:tick-ms 50
   :exchange-duration 60000
   :exchange-renew 20000
   :lineage-duration 1800000
   :lineage-renew 600000
   :subscription-max 3600000})


(defn- ring!
  [capacity]
  (:dao.stream/handle (ring/create! {:dao.stream/type :dao.stream/ringbuffer
                                     :dao.stream.ringbuffer/capacity capacity})))


(defn- log!
  []
  (:dao.stream/handle (memory-log/create! {:dao.stream/type :dao.stream/memory-log})))


(defn- route-begins!
  [source cursor begin egress expired]
  (let [{:keys [values] next-cursor :cursor} (lease/drain source cursor)]
    (doseq [{:keys [kind event exchange] :as message} values]
      (if (and (= :begin kind) (str/starts-with? (:http/path event) "/s/"))
        (doseq [effect [{:http/effect :http/head :http/status 200
                         :http/headers {"content-type" "text/event-stream"}}
                        {:http/effect :http/chunk :http/body (expired)}
                        {:http/effect :http/end}]]
          (stream/append! egress (assoc effect :http/exchange exchange)))
        (stream/append! begin message)))
    next-cursor))


(defn assemble
  "Attach one Mode 1 application to a boundary. The caller steps the wire
   edge and calls the returned :step! with monotonic milliseconds. Supply
   :subscribe-expired-fn to project unknown subscription tokens as SSE.
   :step-budget limits CESK transitions per resume and defaults to 10000."
  [{:keys [program project-fn begin-fn subscribe-expired-fn timing step-budget]
    :or {step-budget 10000}}]
  (when-not (fn? subscribe-expired-fn)
    (throw (ex-info "Missing expired subscription projection" {})))
  (let [{:keys [tick-ms exchange-duration exchange-renew lineage-duration
                lineage-renew subscription-max]} (merge default-timing timing)
        period {:ms tick-ms}
        ex-dur {:ms exchange-duration}
        lin-dur {:ms lineage-duration}
        ex-interval (dl/renewal-interval units ex-dur {:ms exchange-renew} period)
        lin-interval (dl/renewal-interval units lin-dur {:ms lineage-renew} period)
        ingress (ring! 1024)
        egress (ring! 4096)
        facts (log!)
        lineage-lease (ring! 1024)
        exchange-lease (ring! 1024)
        begin (ring! 256)
        routed-begin (ring! 1024)
        begin-cursor (volatile! (lease/oldest-cursor routed-begin))
        ticks {:driver (ring! 1024) :exchange (ring! 1024) :lineage (ring! 1024)}
        boundary (http/make-boundary
                   {:ingress {:dao.stream/handle ingress :dao.stream/surface #{:writer}}
                    :ingress-admission {:retention :evict-oldest :capacity 1024
                                        :value-domain :portable-values
                                        :lifetime :outlives-boundary}
                    :egress {:dao.stream/handle egress :dao.stream/surface #{:reader}}
                    :http/max-open 256 :http/max-body-bytes 65536})
        decl (lease/facts-declaration)
        drv (driver/make-driver
              {:facts facts :egress egress :begin begin :tick (:driver ticks)
               :lineage-lease lineage-lease :exchange-lease exchange-lease
               :program program :step-budget (or step-budget 10000) :project-fn project-fn :begin-fn begin-fn
               :subscribe-expired-fn subscribe-expired-fn
               :units units :lineage-renewal-interval lin-interval
               :exchange-renewal-interval ex-interval
               :session-capacity 256 :lease-capacity 1024 :facts-declaration decl})
        xl (grantor/make-exchange-lease
             {:ingress ingress :egress egress :lease-medium exchange-lease
              :tick (:exchange ticks)
              :open-exchanges #(http/open-exchanges boundary)
              :close-exchange #(http/close-exchange boundary %)
              :units units :duration ex-dur :cadence period :tolerance {:ms 0}
              :capacity 4096 :subscription-max {:ms subscription-max}})
        ll (grantor/make-lineage-lease
             {:facts facts :lease-medium lineage-lease :tick (:lineage ticks)
              :retire! #(driver/retire! drv %) :units units :duration lin-dur
              :cadence period :tolerance {:ms 0} :facts-declaration decl})
        rt (router/make-router
             {:ingress ingress :facts facts :lease lineage-lease :begin routed-begin
              :co-located? true :facts-declaration decl
              :session-medium #(driver/session-medium drv %)})
        next-tick (volatile! nil)]
    {:boundary boundary
     :step! (fn [now-ms]
              (when (or (nil? @next-tick) (>= now-ms @next-tick))
                (doseq [t (vals ticks)]
                  (stream/append! t (dl/tick {:ms (max 1 now-ms)})))
                (vreset! next-tick (+ now-ms tick-ms)))
              (grantor/exchange-lease-step! xl)
              (grantor/lineage-lease-step! ll)
              (router/router-step! rt)
              (vreset! begin-cursor
                       (route-begins! routed-begin @begin-cursor begin egress
                                      subscribe-expired-fn))
              (driver/driver-step! drv))
     :stop! (fn [] (http/stop! boundary))}))
