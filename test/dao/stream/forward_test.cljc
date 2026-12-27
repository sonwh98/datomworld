(ns dao.stream.forward-test
  (:require [clojure.test :refer [deftest is testing]]
            [dao.stream :as stream]
            [dao.stream.forward :as forward]
            [dao.stream.ringbuffer :as ring]))


(def spec
  {:dao.stream/type ring/transport-type
   :dao.stream.ringbuffer/capacity 8})


(defn handle
  []
  (:dao.stream/handle (ring/create! spec)))


(defn cursor
  [h anchor]
  (:dao.stream/cursor (stream/cursor h anchor)))


(defn step-options
  ([budget] {:batch-budget budget :gap-policy :terminate})
  ([budget gap-policy] {:batch-budget budget :gap-policy gap-policy}))


(deftest forwards-a-bounded-batch
  (let [source (handle)
        destination (handle)
        c (cursor source :dao.stream/oldest)]
    (doseq [value [:a :b :c]] (stream/append! source value))
    (let [first-step (forward/forward-step source destination
                                           {:cursor c}
                                           (step-options 2))]
      (is (= :continue (:status first-step)))
      (is (= 2 (:forwarded first-step)))
      (let [dc (cursor destination :dao.stream/oldest)
            first-value (stream/next destination dc)
            second-value (stream/next destination (:dao.stream/cursor first-value))]
        (is (= :dao.stream/ok (:dao.stream/outcome first-value)))
        (is (= :a (:dao.stream/value first-value)))
        (is (= :b (:dao.stream/value second-value))))
      (stream/close! source)
      (let [second-step (forward/forward-step source destination first-step
                                              (step-options 2))]
        (is (= :source-ended (:status second-step)))
        (is (= 1 (:forwarded second-step)))))))


(deftest blocked-and-full-do-not-advance-cursor
  (testing "source blocked yields a retry with the same cursor"
    (let [source (handle) destination (handle)
          c (cursor source :dao.stream/newest)
          state {:cursor c}]
      (is (= {:cursor c :status :retry :outcome :dao.stream/blocked :forwarded 0}
             (forward/forward-step source destination state (step-options 3))))))
  (testing "destination full yields a retry with the same cursor"
    (let [source (handle)
          c (cursor source :dao.stream/oldest)]
      (stream/append! source :value)
      ;; A test writer whose append is full makes the retry rule observable.
      (let [full-writer (reify stream/IDaoStreamWriter
                          (append! [_ _] {:dao.stream/outcome :dao.stream/full}))
            result (forward/forward-step source full-writer {:cursor c}
                                         (step-options 1))]
        (is (= :retry (:status result)))
        (is (= :dao.stream/full (:outcome result)))
        (is (= c (:cursor result)))))))


(deftest gap-policy-is-explicit
  (let [source (:dao.stream/handle
                 (ring/create! (assoc spec ring/capacity-key 1)))
        destination (handle)
        c (cursor source :dao.stream/oldest)]
    (stream/append! source :old)
    (stream/append! source :new)
    (testing "terminate preserves the gap as terminal data"
      (let [result (forward/forward-step source destination {:cursor c}
                                         (step-options 2 :terminate))]
        (is (= :source-gap (:status result)))
        (is (= :dao.stream/gap (:outcome result)))
        (is (= c (:cursor result)))))
    (testing "resume follows the recovery cursor"
      (stream/close! source)
      (let [result (forward/forward-step source destination {:cursor c}
                                         (step-options 2 :resume))]
        (is (= :source-ended (:status result)))
        (is (= 1 (:forwarded result)))
        (is (= :new (:dao.stream/value
                      (stream/next destination
                                   (cursor destination :dao.stream/oldest)))))))))


(defn- gapping-source
  "A reader whose every read is a gap.  `recover` maps the read cursor to the
   recovery cursor, which lets one fixture model a defective fixed point and
   another an endlessly retreating history."
  [reads recover]
  (reify stream/IDaoStreamReader
    (cursor [_ _] {:dao.stream/outcome :dao.stream/ok :dao.stream/cursor {:pos 0}})

    (next
      [_ c]
      (swap! reads inc)
      {:dao.stream/outcome :dao.stream/gap :dao.stream/cursor (recover c)})))


(deftest gap-resume-is-bounded-and-total
  (testing "a recovery cursor that does not advance is terminal, not a spin"
    (let [reads (atom 0)
          source (gapping-source reads identity)
          result (forward/forward-step source (handle) {:cursor {:pos 0}}
                                       (step-options 4 :resume))]
      (is (= :source-gap (:status result)))
      (is (= :dao.stream/gap (:outcome result)))
      (is (= {:pos 0} (:cursor result)))
      (is (= 1 @reads))))
  (testing "endless gap recovery is bounded by the batch budget"
    (let [reads (atom 0)
          source (gapping-source reads #(update % :pos inc))
          result (forward/forward-step source (handle) {:cursor {:pos 0}}
                                       (step-options 3 :resume))]
      (is (= :continue (:status result)))
      (is (= 0 (:forwarded result)))
      ;; Three resumes were budgeted; the fourth gap ends the step at the last
      ;; recovery cursor, so the driver keeps its progress.
      (is (= 4 @reads))
      (is (= {:pos 4} (:cursor result))))))


(deftest terminal-outcomes-are-explicit-and-no-close-is-implied
  (let [source (handle) destination (handle)
        c (cursor source :dao.stream/newest)]
    (stream/close! source)
    (let [result (forward/forward-step source destination {:cursor c}
                                       (step-options 1))]
      (is (= :source-ended (:status result)))
      (is (= :dao.stream/end (:outcome result)))
      (is (= :dao.stream/ok
             (:dao.stream/outcome (stream/append! destination :still-open)))))))


;; ---------------------------------------------------------------------------
;; emit-step: the shared ordered-append loop, driven without a flow graph.
;; ---------------------------------------------------------------------------

(def ^:private ok
  {:dao.stream/outcome :dao.stream/ok})


(def ^:private full-retry
  {:dao.stream/outcome :dao.stream/full :dao.stream/retry? true})


(defn- scripted-writer
  "A writer answering from `script`, one response per attempt, then `ok` once
   the script is spent. A function response is invoked on the value (so it can
   throw). Records every attempted value and every accepted value into the
   supplied atoms, which may be shared across writers to trace one delivery."
  ([script] (scripted-writer script (atom []) (atom [])))
  ([script attempts accepted]
   (let [remaining (atom (vec script))]
     {:handle
      (reify stream/IDaoStreamWriter
        (append!
          [_ value]
          (swap! attempts conj value)
          (let [response (if (seq @remaining)
                           (let [r (first @remaining)]
                             (swap! remaining rest)
                             r)
                           ok)
                answer (if (fn? response) (response value) response)]
            (when (= :dao.stream/ok (:dao.stream/outcome answer))
              (swap! accepted conj value))
            answer)))})))


(defn- destinations
  [clean? & writers]
  (into {}
        (map-indexed (fn [i w]
                       [(keyword (str "w" i))
                        {:handle (:handle w)
                         :capabilities {:clean-failure? clean?}}])
                     writers)))


(defn- emit
  [dests items accepted budget]
  (forward/emit-step dests {:items items :accepted accepted} {:write-budget budget}))


(deftest emit-step-rejects-invalid-destinations
  (let [attempts (atom [])
        writer (scripted-writer [] attempts (atom []))]
    (doseq [bad [{} {:bad {:handle {}}} {:bad (assoc writer :writer-handle false)}]]
      (reset! attempts [])
      (let [dests (assoc bad :good writer)
            items [[:good :a] [:bad :b] [:good :c]]
            data (try
                   (emit dests items 0 3)
                   nil
                   (catch #?(:cljd Object :clj Exception :default :default) e
                     (ex-data e)))]
        (is (= :dao.stream.forward/invalid-destination (:code data)))
        (is (= :bad (:destination data)))
        (is (= 1 (:accepted data)))
        (is (= [:a] @attempts))))))


(deftest emit-step-validates-and-normalizes-progress
  (let [attempts (atom [])
        dests (destinations true (scripted-writer [] attempts (atom [])))
        items (list [:w0 :a] [:w0 :b])]
    (doseq [progress [{:items items :accepted nil} {:items items}]
            options [nil {}]]
      (is (= {:status :continue :accepted 1 :forwarded 1}
             (forward/emit-step dests progress options))))
    (is (= {:status :complete :accepted 2 :forwarded 1}
           (emit dests items 1 1)))
    (is (= {:status :continue :accepted 0 :forwarded 0}
           (emit dests items 0 -1)))
    (doseq [progress [{:items items :accepted -1}
                      {:items items :accepted 3}
                      {:items items :accepted 0.5}
                      {:items items :accepted false}
                      {:items #{[:w0 :a]}}
                      {:items nil}
                      {}]]
      (let [data (try
                   (forward/emit-step dests progress {:write-budget 0})
                   nil
                   (catch #?(:cljd Object :clj Exception :default :default) e
                     (ex-data e)))]
        (is (= :dao.stream.forward/invalid-progress (:code data)))))
    (is (= [:a :a :a :a :b] @attempts))))


(deftest emit-step-orders-across-writers-and-resumes-retry
  (testing "two writers: A ok, B retryable-full twice then ok, C follows B"
    (let [trace (atom []) accepted (atom [])
          w0 (scripted-writer [] trace accepted)
          w1 (scripted-writer [full-retry full-retry] trace accepted)
          dests (destinations true w0 w1)
          items [[:w0 :A] [:w1 :B] [:w0 :C]]
          first (emit dests items 0 10)
          second (emit dests items (:accepted first) 10)
          third (emit dests items (:accepted second) 10)]
      (is (= :retry (:status first)))
      (is (= 1 (:accepted first)))
      (is (= 1 (:forwarded first)))
      (is (= [:w1 :B] (:item first)))
      (is (= :retry (:status second)))
      (is (= 1 (:accepted second)))
      (is (= 0 (:forwarded second)))
      (is (= :complete (:status third)))
      (is (= 3 (:accepted third)))
      (is (= 2 (:forwarded third)))
      (is (= [:A :B :B :B :C] @trace))
      (is (= [:A :B :C] @accepted))))
  (testing "one writer, manifest last"
    (let [trace (atom []) accepted (atom [])
          w (scripted-writer [] trace accepted)
          dests (destinations true w)
          items [[:w0 :blob-1] [:w0 :blob-2] [:w0 :manifest]]
          first (emit dests items 0 2)
          second (emit dests items (:accepted first) 2)]
      (is (= :continue (:status first)))
      (is (= 2 (:accepted first)))
      (is (= 2 (:forwarded first)))
      (is (= :complete (:status second)))
      (is (= 3 (:accepted second)))
      (is (= 1 (:forwarded second)))
      (is (= [:blob-1 :blob-2 :manifest] @accepted)))))


(deftest emit-step-budget-and-empty-corner-cases
  (let [trace (atom []) accepted (atom [])
        w (scripted-writer [] trace accepted)
        dests (destinations true w)
        items [[:w0 :a] [:w0 :b] [:w0 :c]]]
    (testing "empty output completes even at zero budget"
      (let [r (emit dests [] 0 0)]
        (is (= :complete (:status r)))
        (is (= 0 (:accepted r)))
        (is (= 0 (:forwarded r)))))
    (testing "zero budget with outstanding output makes no append"
      (let [r (emit dests items 0 0)]
        (is (= :continue (:status r)))
        (is (= 0 (:accepted r)))
        (is (= 0 (:forwarded r)))
        (is (= [] @trace))))
    (testing "partial budget advances only the accepted prefix"
      (let [r (emit dests items 0 2)]
        (is (= :continue (:status r)))
        (is (= 2 (:accepted r)))
        (is (= 2 (:forwarded r)))))
    (testing "exact exhaustion: completion wins on the final write credit"
      (let [r (emit dests items 0 3)]
        (is (= :complete (:status r)))
        (is (= 3 (:accepted r)))
        (is (= 3 (:forwarded r)))))
    (testing "repeated equal values each occupy a position"
      (let [t (atom []) a (atom [])
            w2 (scripted-writer [] t a)
            d2 (destinations true w2)
            r (emit d2 [[:w0 :x] [:w0 :x] [:w0 :x]] 0 3)]
        (is (= :complete (:status r)))
        (is (= 3 (:accepted r)))
        (is (= [:x :x :x] @a))))))


(deftest emit-step-classifies-the-first-unaccepted-item
  (doseq [[label response clean? status outcome]
          [["closed" {:dao.stream/outcome :dao.stream/closed} true :terminal :dao.stream/closed]
           ["invalid-value" {:dao.stream/outcome :dao.stream/invalid-value} true :terminal :dao.stream/invalid-value]
           ["refused" {:dao.stream/outcome :dao.stream/refused} true :terminal :dao.stream/refused]
           ["refused-retry" {:dao.stream/outcome :dao.stream/refused :dao.stream/retry? true} true :retry :dao.stream/refused]
           ["full-bare" {:dao.stream/outcome :dao.stream/full} true :terminal :dao.stream/full]
           ["full-retry" {:dao.stream/outcome :dao.stream/full :dao.stream/retry? true} true :retry :dao.stream/full]
           ["clean-transport-error" {:dao.stream/outcome :dao.stream/transport-error} true :terminal :dao.stream/transport-error]
           ["clean-transport-error-retry" {:dao.stream/outcome :dao.stream/transport-error :dao.stream/retry? true} true :retry :dao.stream/transport-error]
           ["uncertain-transport-error" {:dao.stream/outcome :dao.stream/transport-error} false :uncertain :dao.stream/transport-error]
           ["uncertain-transport-error-retry" {:dao.stream/outcome :dao.stream/transport-error :dao.stream/retry? true} false :uncertain :dao.stream/transport-error]
           ["truthy-transport-error-retry" {:dao.stream/outcome :dao.stream/transport-error :dao.stream/retry? true} :yes :uncertain :dao.stream/transport-error]
           ["thrown-clean" (fn [_] (throw (ex-info "boom" {}))) true :uncertain :dao.stream/transport-error]
           ["thrown-uncertain" (fn [_] (throw (ex-info "boom" {}))) false :uncertain :dao.stream/transport-error]
           ["malformed-non-map" "not-a-map" true :uncertain nil]
           ["malformed-set" #{:dao.stream/outcome} true :uncertain nil]
           ["malformed-nil" nil true :uncertain nil]
           ["unknown-outcome" {:dao.stream/outcome :dao.stream/blocked} true :uncertain :dao.stream/blocked]
           ["foreign-outcome" {:dao.stream/outcome :app/new-contract} true :uncertain :app/new-contract]]]
    (testing label
      (let [trace (atom []) accepted (atom [])
            w (scripted-writer [ok response] trace accepted)
            dests (destinations clean? w)
            items [[:w0 :prefix] [:w0 :failing]]
            r (emit dests items 0 10)]
        (is (= status (:status r)))
        (is (= 1 (:accepted r)))
        (is (= 1 (:forwarded r)))
        (is (= [:w0 :failing] (:item r)))
        (is (= outcome (:outcome r)))
        (is (= [:prefix :failing] @trace))
        (is (= [:prefix] @accepted))
        (is (= [[:w0 :prefix]] (subvec items 0 (:accepted r))))))))


(deftest emit-step-never-replays-terminal-or-uncertain
  (doseq [[response clean?] [[{:dao.stream/outcome :dao.stream/closed} true]
                             [{:dao.stream/outcome :dao.stream/transport-error} false]]]
    (let [trace (atom []) accepted (atom [])
          w (scripted-writer [ok response] trace accepted)
          dests (destinations clean? w)
          items [[:w0 :a] [:w0 :b] [:w0 :c]]
          result (emit dests items 0 10)]
      (is (= 1 (:accepted result)))
      (is (= (if clean? :terminal :uncertain) (:status result)))
      (is (= [:a :b] @trace))
      (is (= [:a] @accepted)))))


(deftest emit-step-progress-is-caller-owned-and-resumable
  (let [trace (atom []) accepted (atom [])
        w (scripted-writer [ok full-retry] trace accepted)
        dests (destinations true w)
        items [[:w0 :a] [:w0 :b] [:w0 :c]]
        first (emit dests items 0 1)
        second (emit dests items (:accepted first) 1)
        third (emit dests items (:accepted second) 1)
        fourth (emit dests items (:accepted third) 1)]
    (is (= :continue (:status first)))
    (is (= 1 (:accepted first)))
    (is (= :retry (:status second)))
    (is (= 1 (:accepted second)))
    (is (= :continue (:status third)))
    (is (= 2 (:accepted third)))
    (is (= :complete (:status fourth)))
    (is (= 3 (:accepted fourth)))
    (is (= [:a :b :b :c] @trace))
    (is (= [:a :b :c] @accepted))))


(deftest emit-step-respects-injected-writer
  (let [accepted (atom [])
        original (atom [])
        dests {:out {:handle (:handle (scripted-writer [ok] (atom []) original))
                     :writer-handle (:handle (scripted-writer [ok] (atom []) accepted))}}]
    (is (= :complete (:status (emit dests [[:out :value]] 0 1))))
    (is (= [:value] @accepted))
    (is (empty? @original))))
