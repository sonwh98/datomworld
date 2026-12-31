(ns dao.star.driver-peer-test
  (:require #?(:cljd [clojure.test :refer [deftest is]]
               :jolt [clojure.test :refer [deftest is]]
               :cljs [cljs.test :refer-macros [deftest is]]
               :clj [clojure.test :refer [deftest is]])
            [clojure.string :as str]
            [dao.await :as await]
            [dao.lease :as dl]
            [dao.star.driver :as driver]
            [dao.star.facts :as facts]
            [dao.star.lease :as lease]
            [dao.star.ui :as ui]
            [dao.stream :as stream]
            [dao.stream.memory-log :as log]
            [dao.stream.ringbuffer :as ring]
            [yang.gui :as gui]
            [yang.html :as html]
            [yang.html.wire :as wire]
            [yang.postgraphics.wgpu :as wgpu]
            [yang.postgraphics.wgpu.draw2d :as draw2d]
            [yang.postgraphics.wgpu.text :as text]))


(defn- ring-stream
  []
  (:dao.stream/handle (ring/create! {:dao.stream/type ring/transport-type
                                     ring/capacity-key 64})))


(defn- entries
  [medium]
  (:values (lease/drain medium (lease/oldest-cursor medium))))


(def ^:private program
  (await/go*
    '[(let [input (await/cursor in)]
        (await/>! out 0)
        (do (def counter
              (fn [n]
                (let [request (await/<! input)
                      delta (get (get (get request :dao.star/input) :arguments) :delta)
                      total (+ n delta)]
                  (await/>! out total)
                  (counter total))))
            (counter 0)))]
    {}))


(defn- snapshot
  [lineage occurrence n]
  {:dao.gui/snapshot-version 1
   :dao.star/lineage lineage :dao.star/occurrence occurrence
   :dao.gui/tx n :dao.gui/state {:count n}
   :dao.gui/tree [:column
                  [:rect {:width (+ 8 n) :height 8 :color [0.1 0.1 0.1 1]}]
                  [:text {:value (str "Count " n) :font-family "monospace"
                          :font-size 14 :color [1 1 1 1]}]]})


(defn- gpu-project
  [snap]
  (let [tx (:dao.gui/tx snap)
        compiled (gui/compile [:gui/stack {:width 144 :height 84} (:dao.gui/tree snap)]
                              {} (:dao.gui/state snap)
                              {:viewport-size [144 84] :measure-text text/measure-text})
        lowered (wgpu/lower-ui-fragment
                  compiled {:segment :ui :attempt-id [0 tx] :format :rgba8unorm-srgb
                            :programs (draw2d/slice-programs)})]
    (assoc lowered :occurrence (:dao.star/occurrence snap) :tx tx)))


(defn- web-project
  [snap]
  (str (wire/format-sse-patch (:html (html/render snap)))
       (wire/format-sse-signals {:occurrence (:dao.star/occurrence snap)
                                 :count (:dao.gui/tx snap)})))


(defn- gated-facts
  [facts blocked]
  (reify stream/IDaoStreamWriter
    (append!
      [_ v]
      (if (and (= :consumption (facts/fact-kind v)) (= :block (last (entries blocked))))
        {:dao.stream/outcome :dao.stream/full}
        (stream/append! facts v)))))


(defn- world
  ([] (world #{:gpu :web}))
  ([peer-ids]
   (let [begin (ring-stream)
         gpu (ring-stream)
         http (ring-stream)
         lineage-lease (ring-stream)
         exchange-lease (ring-stream)
         tick (ring-stream)
         facts (:dao.stream/handle (log/create! {:dao.stream/type log/transport-type}))
         blocked (ring-stream)
         interval (dl/renewal-interval {:ms 1} {:ms 100} {:ms 30} {:ms 10})
         drv (driver/make-driver
               {:facts (gated-facts facts blocked) :facts-declaration (lease/facts-declaration)
                :egress http :begin begin :begin-fn (constantly "Start") :program program
                :snapshot-fn snapshot
                :peers (filterv #(contains? peer-ids (:peer/id %))
                                [{:peer/id :gpu :project-fn gpu-project :egress gpu}
                                 {:peer/id :web :transport :http :project-fn web-project :egress http}])
                :lineage-lease lineage-lease :exchange-lease exchange-lease :tick tick
                :lineage-renewal-interval interval :exchange-renewal-interval interval
                :units {:ms 1} :session-capacity 64 :lease-capacity 64})]
     (stream/append! tick (dl/tick {:ms 1}))
     (stream/append! begin {:kind :begin :exchange :start})
     (driver/driver-step! drv)
     (let [s (first (driver/sessions drv))
           subject {:dao.star/lineage s}]
       (stream/append! lineage-lease (dl/grant :lineage subject subject {:ms 100}))
       (driver/driver-step! drv)
       {:driver drv :lineage s :ingress (driver/session-medium drv s)
        :gpu gpu :http http :lineage-lease lineage-lease :exchange-lease exchange-lease
        :tick tick :facts facts :blocked blocked}))))


(defn- step!
  [w message]
  (stream/append! (:ingress w) message)
  (driver/driver-step! (:driver w)))


(defn- grant-exchange!
  [w x]
  (stream/append! (:exchange-lease w)
                  (dl/grant x {:http/exchange x} :egress {:ms 100}
                            {:dao.lease/max {:ms 1000}})))


(defn- attach!
  [w]
  (grant-exchange! w :subscription)
  (step! w {:kind :subscribe :peer/id :web :exchange :subscription})
  (step! w {:kind :subscribe :peer/id :gpu})
  w)


(defn- invocation
  [w occurrence delta]
  (:input
    (ui/invocation {:dao.star/lineage (:lineage w) :dao.star/occurrence occurrence
                    :dao.star/input {:action/id :counter/add :node-id :counter
                                     :event/kind :activate :arguments {:delta delta}}})))


(defn- latest
  [w]
  (driver/latest (:driver w) (:lineage w)))


(defn- chunks
  [w x]
  (into [] (comp (filter #(and (= x (:http/exchange %))
                               (= :http/chunk (:http/effect %))))
                 (map :http/body))
        (entries (:http w))))


(defn- consumptions
  [w]
  (filter #(= :consumption (facts/fact-kind %)) (entries (:facts w))))


(deftest one-parked-session-projects-both-peers
  (let [w (attach! (world))
        root (:lineage w)]
    (doseq [[peer delta expected] [[:gpu 1 1] [:web 2 3]]]
      (let [before (:occurrence (latest w))
            x (when (= peer :web) :click)]
        (when x (grant-exchange! w x))
        (step! w {:kind :input :peer/id peer :exchange x :event (invocation w before delta)})
        (let [{:keys [occurrence model]} (latest w)
              {:keys [tx status fragment diagnostics] gpu-id :occurrence} (last (entries (:gpu w)))
              web (last (chunks w :subscription))]
          (is (not= before occurrence))
          (is (= expected model tx))
          (is (= occurrence gpu-id (:dao.star/occurrence (last (consumptions w)))))
          (is (= before (:dao.star/predecessor (last (consumptions w)))))
          (is (= :ok status) (pr-str diagnostics))
          (is (seq (get-in fragment [:steps 0 :ops])))
          (is (str/includes? web (str "Count " expected)))
          (is (str/includes? web occurrence)))))
    (is (= 2 (count (consumptions w))))
    (is (= 3 (count (entries (:gpu w))) (count (chunks w :subscription))))
    (is (= 1 (count (chunks w :click))))
    (is (= #{root} (driver/sessions (:driver w))))))


(deftest blocked-fact-publishes-to-neither-peer
  (let [w (attach! (world))
        root (:lineage w)
        gpu (entries (:gpu w))
        http (entries (:http w))]
    (stream/append! (:blocked w) :block)
    (step! w (invocation w root 1))
    (is (= {:occurrence root :model 0} (latest w)))
    (is (empty? (consumptions w)))
    (is (= gpu (entries (:gpu w))))
    (is (= http (entries (:http w))))
    (stream/append! (:blocked w) :allow)
    (driver/driver-step! (:driver w))
    (let [{:keys [occurrence model]} (latest w)]
      (is (= 1 model (count (consumptions w))))
      (is (= occurrence (:occurrence (last (entries (:gpu w))))))
      (is (str/includes? (last (chunks w :subscription)) occurrence)))))


(deftest lease-loss-gates-both-peers
  (doseq [lose-lease! [(fn [w] (stream/append! (:tick w) (dl/tick {:ms 101})))
                       (fn [w] (stream/append! (:lineage-lease w) (dl/lapsed :lineage :policy)))]]
    (let [w (attach! (world))
          gpu (entries (:gpu w))
          http (entries (:http w))]
      (stream/append! (:blocked w) :block)
      (step! w (invocation w (:lineage w) 1))
      (lose-lease! w)
      (stream/append! (:blocked w) :allow)
      (step! w {:kind :subscribe :peer/id :gpu})
      (step! w (invocation w (:lineage w) 1))
      (is (empty? (consumptions w)))
      (is (= 0 (:model (latest w))))
      (is (= gpu (entries (:gpu w))))
      (is (= http (entries (:http w)))))))


(deftest reconnect-and-stale-replay-the-latest-occurrence
  (let [w (attach! (world))
        old (invocation w (:lineage w) 1)]
    (step! w old)
    (let [{:keys [occurrence] :as current} (latest w)
          gpu (last (entries (:gpu w)))
          web (last (chunks w :subscription))]
      (grant-exchange! w :reconnect)
      (step! w {:kind :subscribe :peer/id :web :exchange :reconnect})
      (is (= [web] (chunks w :reconnect)))
      (is (= 2 (count (entries (:gpu w)))))
      (step! w {:kind :input :peer/id :gpu :event old})
      (is (= [gpu gpu] (subvec (entries (:gpu w)) 1)))
      (grant-exchange! w :stale)
      (step! w {:kind :input :peer/id :web :exchange :stale :event old})
      (is (= [web] (chunks w :stale)))
      (is (= 2 (count (chunks w :subscription))))
      (is (= occurrence (:occurrence gpu)))
      (is (= current (latest w)))
      (is (= 1 (count (consumptions w)))))))


(deftest zero-or-one-stream-peer
  (doseq [peer-ids [#{} #{:gpu}]]
    (let [w (world peer-ids)]
      (step! w (invocation w (:lineage w) 1))
      (is (= 1 (:model (latest w)) (count (consumptions w))))
      (is (= (count peer-ids) (count (entries (:gpu w)))))
      (is (empty? (chunks w :subscription))))))
