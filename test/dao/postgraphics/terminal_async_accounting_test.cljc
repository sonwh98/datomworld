(ns dao.postgraphics.terminal-async-accounting-test
  (:require [clojure.test :refer [deftest is]]
            [dao.postgraphics.terminal :as t]
            [dao.postgraphics.wgpu-renderer :as renderer]
            [dao.postgraphics.mock-wgpu :as mock]
            [dao.stream :as s] [dao.stream.ringbuffer :as rb]))


(defn ring
  []
  (:dao.stream/handle (rb/create! {:dao.stream/type rb/transport-type rb/capacity-key 64})))


(defn values
  [h]
  (loop [c (:dao.stream/cursor (s/cursor h :dao.stream/oldest)) out []]
    (let [r (s/next h c)]
      (if (= :dao.stream/ok (:dao.stream/outcome r))
        (recur (:dao.stream/cursor r) (conj out (:dao.stream/value r))) out))))


(def attempt {:req-id 7 :device-epoch 2 :geometry-report []})
(def ack {:event :wgpu/frame-presented :req/id 7 :device-epoch 2 :generation-id "g"})


(defn make-binding
  [sig]
  (t/bind (ring) {:generation-id "g" :generation-id-fn (constantly "next") :signal-handle sig}))


(deftest matching-ack-only-once
  (let [sig (ring) b (t/begin-submission! (make-binding sig) attempt)
        pending (t/submission-accepted! b 10)
        done (t/ack-presentation! pending ack)]
    (is (nil? (:presented-frame-id b)))
    (is (= pending (t/ack-presentation! pending (assoc ack :device-epoch 1))))
    (is (= pending (t/ack-presentation! pending (assoc ack :req/id 8))))
    (is (= 0 (:presented-frame-id done)))
    (is (= done (t/ack-presentation! done ack)))
    (is (= 1 (count (filter #(= :dao.terminal/presented-geometry (:message/kind %)) (values sig)))))))


(deftest retries-and-final-drop
  (let [sig (ring) b (t/begin-submission! (make-binding sig) attempt)
        retry (t/begin-submission! b {:req-id 8})
        done (t/drop-submission! retry)]
    (is (= 1 (get-in retry [:pending-submission :submission-id])))
    (is (= 8 (get-in retry [:pending-submission :req-id])))
    (is (= done (t/drop-submission! done)))
    (is (nil? (:presented-frame-id done)))
    (is (= 1 (count (filter #(= :dao.terminal/frame-skipped (:message/kind %)) (values sig)))))))


(deftest loss-and-tick-deadline
  (let [sig (ring)
        generations (atom 0)
        initial (t/bind (ring) {:generation-id "g" :signal-handle sig
                                :generation-id-fn #(str "recovery-" (swap! generations inc))})
        b (t/submission-accepted! (t/begin-submission! initial attempt) 10)
        lost (t/handle-event! b {:event :wgpu/device-lost :device-epoch 2})
        resets (fn [] (filterv #(= :dao.terminal/reset (:message/kind %)) (values sig)))
        timed (t/handle-event!
                (t/submission-accepted! (t/begin-submission! (make-binding nil) attempt) 10)
                {:event :surface/tick :timestamp-ms 1010})]
    (is (= "g" (:generation-id lost)))
    (is (= 0 @generations))
    (is (= 1 (count (resets))) "only the initial binding reset before ready")
    (is (:transport-disconnected? lost))
    (is (= 1 (count (filter #(= :dao.terminal/frame-skipped (:message/kind %)) (values sig)))))
    (is (= lost (t/handle-event! lost {:event :wgpu/device-lost :device-epoch 2})))
    (is (= lost (t/handle-event! lost {:event :wgpu/ready :device-epoch 2})))
    (let [ready (t/handle-event! lost {:event :wgpu/ready :device-epoch 3})]
      (is (= "recovery-1" (:generation-id ready)))
      (is (= 1 @generations))
      (is (= ["g" "recovery-1"] (mapv :generation-id (resets))))
      (is (false? (:transport-disconnected? ready)))
      (is (= ready (t/handle-event! ready {:event :wgpu/ready :device-epoch 3})))
      (is (= 2 (count (resets)))))
    (is (:transport-disconnected? timed))
    (is (nil? (:pending-submission timed)))
    (is (= lost (t/ack-presentation! lost ack)))))


(deftest accepted-before-first-tick-can-be-acknowledged
  (let [sig (ring)
        outbound (t/begin-submission! (make-binding sig) attempt)
        accepted (t/submission-accepted! outbound)
        done (t/handle-event! accepted ack)]
    (is (= outbound (t/handle-event! outbound ack)) "unaccepted appends cannot present")
    (is (= :outbound-pending (:lifecycle accepted)))
    (is (true? (:append-accepted? accepted)))
    (is (= accepted (t/handle-event! accepted (assoc ack :generation-id "obsolete"))))
    (is (= accepted (t/handle-event! accepted (assoc ack :device-epoch 1))))
    (is (= accepted (t/handle-event! accepted (assoc ack :req/id 8))))
    (is (= 0 (:presented-frame-id done)))
    (is (= :terminal-outcome (:lifecycle done)))
    (is (nil? (:pending-submission done)))
    (is (false? (:append-accepted? done)))
    (is (= done (t/handle-event! done ack)))
    (let [later (-> done
                    (t/handle-event! {:event :surface/tick :timestamp-ms 100})
                    (t/handle-event! {:event :surface/tick :timestamp-ms 10000}))]
      (is (= 0 (:presented-frame-id later)))
      (is (not (:transport-disconnected? later)))
      (is (nil? (:ack-deadline-ms later)))
      (is (= later (t/handle-event! later ack))))
    (is (= 1 (count (filter #(= :dao.terminal/presented-geometry (:message/kind %)) (values sig)))))
    (is (empty? (filter #(= :dao.terminal/frame-skipped (:message/kind %)) (values sig))))))


(deftest ingress-and-retry-deadline
  (let [frames (ring)
        b (t/bind frames {:generation-id "g" :async? true :present-frame! (constantly attempt)})
        _ (t/put-frame! frames [])
        {b :binding status :status} (t/step b)
        accepted (t/submission-accepted! b 10)
        retry (t/begin-submission! accepted {:req-id 8})
        accepted-again (t/submission-accepted! retry 50)]
    (is (= :outbound-pending status))
    (is (= 2 (:submission-id b)))
    (is (= 1 (get-in b [:pending-submission :submission-id])))
    (is (= :blocked (:status (t/step b))))
    (is (= 1010 (:ack-deadline-ms accepted)))
    (is (= accepted (t/submission-accepted! accepted 20)))
    (is (= 1050 (:ack-deadline-ms accepted-again)))
    (is (= accepted-again (t/ack-presentation! accepted-again ack)))
    (is (= 0 (:presented-frame-id (t/ack-presentation! accepted-again (assoc ack :req/id 8)))))))


(deftest retained-signals-block-ingress-and-retry-identically
  (let [attempts (atom [])
        available? (atom false)
        writer (reify s/IDaoStreamWriter
                 (append!
                   [_ value]
                   (swap! attempts conj value)
                   {:dao.stream/outcome (if @available? :dao.stream/ok :dao.stream/full)}))
        frames (ring)
        b (t/bind frames {:generation-id "g" :signal-handle writer})
        _ (t/put-frame! frames [])
        result (t/step b)]
    (is (= :blocked (:status result)))
    (is (= 1 (count (:outbound-pending (:binding result)))))
    (is (= 0 (:submission-id (:binding result))))
    (reset! available? true)
    (let [result (t/step (:binding result))]
      (is (= :presented (:status result)))
      (is (empty? (:outbound-pending (:binding result)))))
    (is (apply = @attempts))))


(deftest tick-required-and-epoch-recovery
  (let [b (t/submission-accepted! (t/begin-submission! (make-binding nil) attempt))
        b (t/handle-event! b {:event :surface/tick :timestamp-ms 100})
        timed (t/handle-event! b {:event :surface/tick :timestamp-ms 1100})]
    (is (= :awaiting-ack (:lifecycle b)))
    (is (= 100 (:ack-start-ms b)))
    (is (= 1100 (:ack-deadline-ms b)))
    (is (= timed (t/handle-event! timed {:event :wgpu/ready :device-epoch 2})))
    (let [ready (t/handle-event! timed {:event :wgpu/ready :device-epoch 3})]
      (is (= "next" (:generation-id ready)))
      (is (false? (:transport-disconnected? ready))))))


(deftest fully-clipped-geometry-is-empty-on-ack
  (let [sig (ring)
        b (t/submission-accepted!
            (t/begin-submission! (make-binding sig)
                                 (assoc attempt :geometry-report [{:screen-rect [0 0 0 0]}])) 0)]
    (t/ack-presentation! b ack)
    (is (= [] (:nodes (last (values sig)))))))


(deftest event-lane-loss-retires-once
  (let [sig (ring)
        b (t/begin-submission! (make-binding sig) attempt)
        lost (t/handle-event! b {:dao.stream/outcome :dao.stream/gap})]
    (is (= lost (t/handle-event! lost {:dao.stream/outcome :dao.stream/gap})))
    (is (= :blocked (:status (t/step lost))))
    (is (= 1 (count (filter #(= :dao.terminal/frame-skipped (:message/kind %)) (values sig)))))))


(deftest closed-signal-lane-retires-in-flight-work-without-dropping-signals
  (let [open? (atom true)
        writer (reify s/IDaoStreamWriter
                 (append! [_ _] {:dao.stream/outcome (if @open? :dao.stream/ok :dao.stream/closed)}))
        b (t/begin-submission! (make-binding writer) attempt)
        signal {:message/kind :dao.terminal/input-profile :profile :test}
        _ (reset! open? false)
        lost (t/emit-signal! b signal)]
    (is (:transport-disconnected? lost))
    (is (nil? (:pending-submission lost)))
    (is (= [signal (t/frame-skipped-signal 1)] (:outbound-pending lost)))
    (is (= (:outbound-pending lost) (:outbound-pending (t/flush-outbound! lost))))))


(deftest positive-submission-allocation-retains-id-on-retry
  (let [first (t/begin-submission! (make-binding nil) (assoc attempt :submission-id 0))
        retry (t/begin-submission! first {:req-id 8 :submission-id 0})
        second (t/begin-submission! (t/drop-submission! retry) attempt)
        third (t/begin-submission! (t/drop-submission! second) attempt)
        ids (mapv #(get-in % [:pending-submission :submission-id]) [first retry second third])]
    (is (every? pos? ids))
    (is (= [1 1 2 3] ids))))


(deftest submission-counter-refuses-exhaustion-but-allows-retry
  (let [last-id 9007199254740991
        b (t/begin-submission! (assoc (make-binding nil) :next-submission-id last-id) attempt)
        retry (t/begin-submission! b {:req-id 8})]
    (is (= last-id (get-in b [:pending-submission :submission-id])
           (get-in retry [:pending-submission :submission-id])))
    (is (= (:next-submission-id b) (:next-submission-id retry)))
    (is (= :resource-exhausted
           (try (t/begin-submission! (t/drop-submission! retry) attempt)
                nil
                (catch #?(:clj Exception :cljs :default :cljd Object) e
                  (t/rejection-reason e)))))))


(deftest async-counter-stays-aligned-after-gap-and-rejection
  (let [frames (:dao.stream/handle
                 (rb/create! {:dao.stream/type rb/transport-type rb/capacity-key 1}))
        b (t/bind frames {:generation-id "g" :async? true
                          :validate-frame! (fn [frame]
                                             (when (= :reject frame)
                                               (throw (ex-info "Rejected fixture" {}))))
                          :present-frame! (constantly attempt)})
        _ (t/put-frame! frames :evicted)
        _ (t/put-frame! frames :reject)
        gap (t/step b)
        rejected (t/step (:binding gap))
        _ (t/put-frame! frames :valid)
        submitted (t/step (:binding rejected))]
    (is (= :gap (:status gap)))
    (is (= :rejected (:status rejected)))
    (is (= :outbound-pending (:status submitted)))
    (is (= 3 (:submission-id (:binding rejected))
           (get-in submitted [:binding :pending-submission :submission-id])))))


(deftest submit-pending-and-ack-share-positive-id-through-retry-and-recovery
  (let [frames (ring) events (ring) effects (ring)
        open? (atom false)
        attempts (atom [])
        writer (reify s/IDaoStreamWriter
                 (append!
                   [_ effect]
                   (swap! attempts conj effect)
                   (if @open?
                     (s/append! effects effect)
                     {:dao.stream/outcome :dao.stream/full})))
        frame [{:op/kind :frame/clear :color [0 0 0 1]}]
        initial (renderer/bind frames events writer
                               {:generation-id "g" :generation-id-fn (constantly "next")
                                :viewport-size [64 64]
                                ;; This clear-only fixture encodes only 0 and 1.
                                :f32-bits (fn [x] (if (== x 1) 0x3f800000 0))})
        _ (s/append! events (mock/ready (mock/initial-state)))
        _ (t/put-frame! frames frame)
        pending (renderer/step-until-blocked initial)
        retry (renderer/step-until-blocked pending)]
    (is (= (:outbound-pending pending) (:outbound-pending retry)))
    (is (= 2 (count @attempts)))
    (is (apply identical? @attempts))
    (reset! open? true)
    (loop [r retry h (mock/bind effects events {}) remaining 3 ids []]
      (when (pos? remaining)
        (let [sent (renderer/step-until-blocked r)
              effect (last (values effects))
              p (get-in sent [:terminal :pending-submission])
              h (mock/step-until-blocked h)
              acknowledged (last (values events))
              done (renderer/step-until-blocked sent)
              id (:submission-id effect)]
          (is (= :wgpu/submit-frame (:effect effect)))
          (is (pos? id))
          (is (= id (:submission-id p) (:submission-id acknowledged)))
          (is (= (:req/id effect) (:req-id p) (:req/id acknowledged)))
          (is (= (:generation-id effect) (:generation-id p) (:generation-id acknowledged)))
          (is (= :wgpu/frame-presented (:event acknowledged)))
          (is (nil? (get-in done [:terminal :pending-submission])))
          (is (= :terminal-outcome (get-in done [:terminal :lifecycle])))
          (case remaining
            3 (do (t/put-frame! frames frame)
                  (recur done h 2 (conj ids id)))
            2 (do (is (< (first ids) id))
                  (s/append! events {:event :wgpu/device-lost :device-epoch 1})
                  (let [lost (renderer/step-until-blocked done)
                        h (assoc h :device-epoch 2)]
                    (s/append! events (mock/ready h))
                    (let [ready (renderer/step-until-blocked lost)]
                      (is (= "next" (get-in ready [:terminal :generation-id])))
                      (t/put-frame! frames frame)
                      (recur ready h 1 (conj ids id)))))
            1 (is (= 1 id))))))))
