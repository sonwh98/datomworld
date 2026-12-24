(ns datomworld.demo.windowed-skip-test
  (:require [clojure.test :refer [deftest is]]
            [dao.postgraphics.terminal :as terminal]
            [dao.stream :as stream]
            [dao.stream.ringbuffer :as rb]
            [datomworld.demo.earth-moon-mac :as mac]))


(binding [*ns* *ns*] (load-file "demo/postgraphics_input.cljc"))
(alias 'input 'demo.postgraphics-input)


(deftest surface-retries-skip-quit-recover-and-propagate
  (let [delays (atom [])
        st (assoc (input/initial {:pixel-width 800 :pixel-height 600 :dpi-scale 1.0})
                  :next-req 1 :host {:delay-ms #(swap! delays conj %) :exit-requested? (constantly false)})
        fail (fn [& _] (throw (ex-info "Surface unavailable" {:code -13})))
        ctx {:submit! fail}]
    (with-redefs [input/max-retry-attempts 2]
      (let [skip (input/present! ctx st)
            quit (input/present! ctx (assoc-in st [:host :exit-requested?] (constantly true)))
            shown (input/present! {:submit! (constantly nil)} skip)]
        (is (= [16 16] @delays))
        (is (= [:skipped 1 4] (mapv skip [:last-outcome :skipped-frames :next-req])))
        (is (:quit? quit))
        (is (zero? (:skipped-frames quit)))
        (is (= :presented (:last-outcome shown)))
        (is (zero? (:consecutive-skips shown)))
        (is (thrown? Exception (input/skipped (assoc skip :consecutive-skips input/max-consecutive-skips))))
        (is (thrown? Exception (input/present! {:submit! (fn [& _] (throw (ex-info "fatal" {:code -1})))} st)))))))


(defn- ring
  []
  (:dao.stream/handle (rb/create! {:dao.stream/type rb/transport-type rb/capacity-key 64})))


(deftest earth-terminal-skips-preserve-presented-state-and-geometry
  (let [frames (ring) signals (ring)
        requests (atom 0)
        lowered {:geometry-report [{:node-id :earth}]}
        binding (terminal/bind frames {:async? true :signal-handle signals :generation-id "skip-test"
                                       :present-frame! (fn [_]
                                                         (let [id (swap! requests inc)]
                                                           {:req-id id :device-epoch 0
                                                            :outcome (if (< id 4) :skipped :presented)
                                                            :geometry-report (:geometry-report lowered)}))})
        cursor (:dao.stream/cursor (stream/cursor signals :dao.stream/newest))]
    (try
      (let [skipped (reduce (fn [binding _]
                                 (terminal/put-frame! frames {})
                                 (let [binding (mac/step! binding)]
                                   (is (= :skipped (:last-outcome binding)))
                                   (is (nil? (:presented-frame-id binding)))
                                   (is (nil? (:pending-submission binding)))
                                   binding)) binding (range 3))
               _ (terminal/put-frame! frames {})
               shown (mac/step! skipped)]
           (is (= :presented (:last-outcome shown)))
           (is (= 0 (:presented-frame-id shown)))
           (loop [cursor cursor n 0]
             (let [read (stream/next signals cursor)
                   signal (:dao.stream/value read)]
               (if (< n 3)
                 (do (is (= :dao.terminal/frame-skipped (:message/kind signal)))
                     (recur (:dao.stream/cursor read) (inc n)))
                 (do (is (= :dao.terminal/presented-geometry (:message/kind signal)))
                     (is (= 0 (:frame-id signal)))
                     (is (= (:geometry-report lowered) (:nodes signal))))))))
      (finally (stream/close! frames) (stream/close! signals)))))
