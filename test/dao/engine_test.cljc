(ns dao.engine-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [dao.engine :as engine]
            [dao.host.bytes :as bytes]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.mock :as mock]
            [yang.postgraphics.wgpu.compute :as compute]))


(def base-stage
  {:dao.engine.simulation/stage :sim/evolve
   :input :stream/physics
   :clock :clock/physics
   :retention :complete
   :source-generation 1
   :step [1 120]
   :initial :field/seeded
   :seed 17
   :domain [:particles 4]
   :boundary :wrap
   :precision :f32
   :kernel {:definition :hash/advect :parameters {:drag 0.03}}
   :inputs {:wind :field/wind}
   :output :field/dust
   :mode :exact
   :backend :cpu})


(def initial-particles
  ;; 4 particles: [pos0 vel0 pos1 vel1 pos2 vel2 pos3 vel3]
  ;; Note: particle 2 (99.9, +20.0) wraps past 100.0 and particle 3 (0.05, -15.0)
  ;; wraps below 0.0 on the very first tick at dt = 1/120.
  [1.0 12.0 25.5 -4.0 99.9 20.0 0.05 -15.0])


(defn- tick-input
  "Build a valid :complete tick submission map."
  ([tick wind] (tick-input tick wind 1))
  ([tick wind source-gen]
   {:tick tick
    :source-retention :complete
    :source-generation source-gen
    :inputs {:wind wind}}))


(defn- run-cpu-tick
  "Submit one tick and immediately feed back its correlated CPU result fact."
  ([state tick wind] (run-cpu-tick state tick wind (or (:source-generation state) 1)))
  ([state tick wind source-gen]
   (let [[s1 dispatch-events] (engine/submit-tick state (tick-input tick wind source-gen))
         pending (:pending-step s1)]
     (if (nil? pending)
       [s1 dispatch-events]
       (let [prev (engine/current-values s1)
             next-vals (engine/advect-step-cpu
                         prev
                         {:step (get-in s1 [:stage :step])
                          :drag (get-in s1 [:stage :kernel :parameters :drag])
                          :wind wind
                          :boundary (get-in s1 [:stage :boundary])})
             [s2 fact-events] (engine/apply-result-fact
                                s1
                                {:tick (:tick pending)
                                 :field-id (:field-id pending)
                                 :generation (:generation pending)
                                 :request-id (:request-id pending)
                                 :status :completed
                                 :acceptance :accepted
                                 :result next-vals})]
         [s2 (into dispatch-events fact-events)])))))


(defn- eval-advect-wgsl-semantics
  "Line-for-line binary32 interpreter of `compute/advect-wgsl` (including
   Params.boundary_mode, Params.wind_mode, bound_lo/bound_hi, and wind_field[i])
   used to verify numerical parity with `engine/advect-step-cpu`."
  [src-field {:keys [dt drag wind count boundary-mode wind-mode bound-lo bound-hi wind-field]}]
  (let [dt-f (engine/f32 dt)
        drag-f (engine/f32 drag)
        wind-f (engine/f32 wind)
        lo-f (engine/f32 bound-lo)
        hi-f (engine/f32 bound-hi)
        wrap-fn (fn [x lo hi]
                  (let [span (engine/f32- hi lo)]
                    (if (<= span 0.0)
                      (engine/f32 x)
                      (loop [v (engine/f32 x)
                             guard 0]
                        (cond
                          (>= guard 64) v
                          (< v lo) (recur (engine/f32+ v span) (inc guard))
                          (>= v hi) (recur (engine/f32- v span) (inc guard))
                          :else v)))))]
    (loop [i 0
           dst (transient [])]
      (if (>= i count)
        (persistent! dst)
        (let [idx (* i 2)
              px (engine/f32 (nth src-field idx))
              py (engine/f32 (nth src-field (inc idx)))
              w (if (not= 0 wind-mode)
                  (engine/f32 (nth wind-field i))
                  wind-f)
              drag-factor (engine/f32- (engine/f32 1.0) (engine/f32* drag-f dt-f))
              v-damped (engine/f32* py drag-factor)
              v-next (engine/f32+ v-damped (engine/f32* w dt-f))
              p-raw (engine/f32+ px (engine/f32* v-next dt-f))
              p-next (if (= 1 boundary-mode)
                       (wrap-fn p-raw lo-f hi-f)
                       p-raw)]
          (recur (inc i) (-> dst (conj! p-next) (conj! v-next))))))))


;; =============================================================================
;; 1. Stage validation & D6 upfront backend selection
;; =============================================================================

(deftest stage-validation-and-upfront-backend-selection
  (testing "Valid stage opens cleanly"
    (let [res (engine/open-stage base-stage initial-particles {:epoch 1})]
      (is (= :ok (:status res)))
      (is (= :exact (get-in res [:state :mode])))
      (is (= :cpu (get-in res [:state :backend])))
      (is (= 0 (get-in res [:state :last-tick])))
      (is (= 1 (get-in res [:state :next-expected-tick])))))

  (testing "Non-complete retention is refused"
    (is (= :invalid-retention
           (:reason (engine/validate-stage (assoc base-stage :retention :evicting-snapshot))))))

  (testing "D6: :exact mode selects :cpu upfront when GPU cannot guarantee exact f32 parity"
    (let [gpu-stage (assoc base-stage :mode :exact :backend :wgpu)
          res-no-exact (engine/open-stage gpu-stage initial-particles
                                          {:wgpu-available? true :exact-f32-parity? false})
          res-exact (engine/open-stage gpu-stage initial-particles
                                       {:wgpu-available? true :exact-f32-parity? true})]
      (is (= :cpu (get-in res-no-exact [:state :backend])))
      (is (= :exact-mode-cpu-upfront (get-in res-no-exact [:state :backend-selection-reason])))
      (is (= :wgpu (get-in res-exact [:state :backend])))))

  (testing "Unsupported GPU boundary or kernel selects :cpu upfront even in :visual mode"
    (let [reflect-stage (assoc base-stage :mode :visual :backend :wgpu :boundary :reflect)
          custom-kernel (assoc base-stage :mode :visual :backend :wgpu
                               :kernel {:definition :hash/custom-sph})
          res-reflect (engine/open-stage reflect-stage initial-particles
                                         {:wgpu-available? true :exact-f32-parity? true})
          res-custom (engine/open-stage custom-kernel initial-particles
                                        {:wgpu-available? true :exact-f32-parity? true})]
      (is (= :cpu (get-in res-reflect [:state :backend])))
      (is (= :unsupported-gpu-descriptor-cpu-upfront
             (get-in res-reflect [:state :backend-selection-reason])))
      (is (= :cpu (get-in res-custom [:state :backend])))
      (is (= :unsupported-gpu-descriptor-cpu-upfront
             (get-in res-custom [:state :backend-selection-reason]))))))


;; =============================================================================
;; 2. Pure transition continuation, strict correlation & provenance (§4.2)
;; =============================================================================

(deftest continuation-advances-only-on-correlated-result-facts
  (let [s0 (:state (engine/open-stage base-stage initial-particles))
        [s1 ev1] (engine/submit-tick s0 (tick-input 1 2.5))
        pending (:pending-step s1)
        expected-next (engine/advect-step-cpu initial-particles
                                              {:step [1 120] :drag 0.03 :wind 2.5 :boundary :wrap})]
    (is (= :dao.engine/step-dispatched (:event (first ev1))))
    ;; Has NOT advanced yet
    (is (= 0 (:last-tick s1)))
    (is (= 1 (:next-expected-tick s1)))
    (is (some? pending))

    ;; Overlapping tick while step in flight is refused
    (let [[s1b ev-overlap] (engine/submit-tick s1 (tick-input 1 2.5))]
      (is (= :step-in-flight (:reason (first ev-overlap))))
      (is (= s1 s1b)))

    ;; Missing request-id is refused (never permitted)
    (let [[s-noreq ev-noreq] (engine/apply-result-fact
                               s1
                               {:tick 1 :field-id :field/dust :generation 1
                                :status :completed :acceptance :accepted
                                :result expected-next})]
      (is (= :dao.engine/uncorrelated-fact (:event (first ev-noreq))))
      (is (= :missing-request-id (:reason (first ev-noreq))))
      (is (= 0 (:last-tick s-noreq))))

    ;; Uncorrelated facts (wrong tick, wrong field, wrong generation, wrong request-id) do NOT advance
    (doseq [bad-fact [{:tick 2 :field-id :field/dust :generation 1 :request-id (:request-id pending)
                       :status :completed :result expected-next}
                      {:tick 1 :field-id :field/other :generation 1 :request-id (:request-id pending)
                       :status :completed :result expected-next}
                      {:tick 1 :field-id :field/dust :generation 2 :request-id (:request-id pending)
                       :status :completed :result expected-next}
                      {:tick 1 :field-id :field/dust :generation 1 :request-id [99 0]
                       :status :completed :result expected-next}]]
      (let [[s-bad ev-bad] (engine/apply-result-fact s1 bad-fact)]
        (is (= :dao.engine/uncorrelated-fact (:event (first ev-bad))))
        (is (= :correlation-mismatch (:reason (first ev-bad))))
        (is (= 0 (:last-tick s-bad)))))

    ;; Missing completion status is refused even when :acceptance :accepted
    (let [[s-nostat ev-nostat] (engine/apply-result-fact
                                 s1
                                 {:tick 1 :field-id :field/dust :generation 1
                                  :request-id (:request-id pending)
                                  :acceptance :accepted
                                  :result expected-next})]
      (is (= :missing-completion-status (:reason (first ev-nostat))))
      (is (= 0 (:last-tick s-nostat))))

    ;; Non-terminal / unknown status is refused
    (let [[s-badstat ev-badstat] (engine/apply-result-fact
                                   s1
                                   {:tick 1 :field-id :field/dust :generation 1
                                    :request-id (:request-id pending)
                                    :status :pending
                                    :result expected-next})]
      (is (= :invalid-completion-status (:reason (first ev-badstat))))
      (is (= 0 (:last-tick s-badstat))))

    ;; Nonfinite result is rejected without advancing
    (let [[s-nan ev-nan] (engine/apply-result-fact
                           s1
                           {:tick 1 :field-id :field/dust :generation 1
                            :request-id (:request-id pending)
                            :status :completed
                            :result [##NaN 0.0 1.0 2.0 3.0 4.0 5.0 6.0]})]
      (is (= :nonfinite-output (:reason (first ev-nan))))
      (is (= 0 (:last-tick s-nan))))

    ;; Wrong field length is rejected without advancing
    (let [[s-len ev-len] (engine/apply-result-fact
                           s1
                           {:tick 1 :field-id :field/dust :generation 1
                            :request-id (:request-id pending)
                            :status :completed
                            :result [1.0 2.0]})]
      (is (= :length-mismatch (:reason (first ev-len))))
      (is (= 0 (:last-tick s-len))))

    ;; Arbitrary finite vector failing parity is rejected without advancing
    (let [[s-par ev-par] (engine/apply-result-fact
                           s1
                           {:tick 1 :field-id :field/dust :generation 1
                            :request-id (:request-id pending)
                            :status :completed
                            :result [0.0 0.0 0.0 0.0 0.0 0.0 0.0 0.0]})]
      (is (= :parity-violation (:reason (first ev-par))))
      (is (= 0 (:last-tick s-par))))

    ;; Stale result from failed first attempt cannot advance a retried tick
    (let [[s-fail ev-fail] (engine/apply-result-fact
                             s1
                             {:tick 1 :field-id :field/dust :generation 1
                              :request-id (:request-id pending)
                              :status :execution-failed})
          [s-retry _] (engine/submit-tick s-fail (tick-input 1 2.5))
          retry-pending (:pending-step s-retry)
          [s-stale ev-stale] (engine/apply-result-fact
                               s-retry
                               {:tick 1 :field-id :field/dust :generation 1
                                :request-id (:request-id pending)
                                :status :completed
                                :result expected-next})]
      (is (= :dao.engine/step-failed (:event (first ev-fail))))
      (is (not= (:request-id pending) (:request-id retry-pending)))
      (is (= :correlation-mismatch (:reason (first ev-stale))))
      (is (= 0 (:last-tick s-stale))))

    ;; Correlated result with explicit :status :completed advances cleanly
    (let [[s2 _] (run-cpu-tick s0 1 2.5)]
      (is (= 1 (:last-tick s2)))
      (is (= 2 (:next-expected-tick s2)))
      (is (contains? (:published s2) [:field/dust 1]))
      ;; Duplicate tick 1 is refused (each ordered tick consumed once)
      (let [[s3 ev-dup] (engine/submit-tick s2 (tick-input 1 2.5))]
        (is (= :duplicate-tick (:reason (first ev-dup))))
        (is (= 1 (:last-tick s3)))))))


(deftest explicit-complete-source-generation-provenance-and-rotation
  (let [s0 (:state (engine/open-stage base-stage initial-particles))]
    (testing "Missing source retention is refused (never defaults to :complete)"
      (let [[s1 ev] (engine/submit-tick s0 {:tick 1 :source-generation 1 :inputs {:wind 1.0}})]
        (is (= :missing-source-retention (:reason (first ev))))
        (is (= s0 s1))))

    (testing "Non-complete source retention is refused"
      (let [[s1 ev] (engine/submit-tick s0 {:tick 1 :source-retention :evicting-snapshot
                                            :source-generation 1 :inputs {:wind 1.0}})]
        (is (= :non-complete-retention (:reason (first ev))))
        (is (= s0 s1))))

    (testing "Missing source-generation is refused"
      (let [[s1 ev] (engine/submit-tick s0 {:tick 1 :source-retention :complete :inputs {:wind 1.0}})]
        (is (= :missing-source-generation (:reason (first ev))))
        (is (= s0 s1))))

    (testing "Unannounced source-generation jump is refused; valid rotation handoff succeeds; rollback refused"
      (let [[s1 _] (run-cpu-tick s0 1 1.0 1)
            ;; Jump from gen 1 -> gen 2 without handoff metadata is refused
            [s1-bad ev-bad] (engine/submit-tick s1 {:tick 2 :source-retention :complete
                                                    :source-generation 2 :inputs {:wind 1.0}})
            ;; Wrong handoff tick is refused
            [_ ev-wrong-tick] (engine/submit-tick s1 {:tick 2 :source-retention :complete
                                                      :source-generation 2
                                                      :prev-source-generation 1
                                                      :rotation-handoff-tick 0
                                                      :inputs {:wind 1.0}})
            ;; Valid rotation handoff at last-tick=1 succeeds
            [s2-disp ev-rot] (engine/submit-tick s1 {:tick 2 :source-retention :complete
                                                     :source-generation 2
                                                     :prev-source-generation 1
                                                     :rotation-handoff-tick 1
                                                     :inputs {:wind 1.0}})
            pending (:pending-step s2-disp)
            next-vals (engine/advect-step-cpu (engine/current-values s1)
                                              {:step [1 120] :drag 0.03 :wind 1.0 :boundary :wrap})
            [s2 _] (engine/apply-result-fact s2-disp {:tick 2 :field-id :field/dust
                                                      :generation 1
                                                      :request-id (:request-id pending)
                                                      :status :completed
                                                      :result next-vals})
            ;; Regressing back to gen 1 is refused even with handoff metadata
            [_ ev-reg] (engine/submit-tick s2 {:tick 3 :source-retention :complete
                                               :source-generation 1
                                               :prev-source-generation 2
                                               :rotation-handoff-tick 2
                                               :inputs {:wind 1.0}})]
        (is (= :source-generation-discontinuity (:reason (first ev-bad))))
        (is (= s1 s1-bad))
        (is (= :source-generation-discontinuity (:reason (first ev-wrong-tick))))
        (is (= :dao.engine/step-dispatched (:event (first ev-rot))))
        (is (= 2 (:source-generation s2)))
        (is (= :source-generation-discontinuity (:reason (first ev-reg))))))))


;; =============================================================================
;; 3. 120 Hz physics vs 60 Hz display decoupling, stalled media, dropped display
;; =============================================================================

(deftest physics-decoupled-from-display-and-media
  (let [s0 (:state (engine/open-stage base-stage initial-particles))
        s-final (reduce
                  (fn [s tick]
                    (let [[s _] (run-cpu-tick s tick 1.5)
                          [s _] (if (even? tick)
                                  (engine/handle-external-event s {:kind :display/deadline-missed :frame (quot tick 2)})
                                  [s []])
                          [s _] (if (= 0 (mod tick 3))
                                  (engine/handle-external-event s {:kind :display/frame-dropped :frame tick})
                                  [s []])
                          [s _] (if (= 0 (mod tick 4))
                                  (engine/handle-external-event s {:kind :media/stalled :stream :stream/cam})
                                  [s []])]
                      s))
                  s0
                  (range 1 13))]
    (is (= 12 (:last-tick s-final)))
    (is (= 13 (:next-expected-tick s-final)))
    (is (= :running (:status s-final)))
    (is (= (+ 6 4 3) (:external-events-ignored s-final)))
    ;; 60 Hz display can bind adjacent 120 Hz revisions [11, 12] with alpha in [0, 1)
    (let [bound (engine/bind-interpolation-samples s-final 11 12 0.24)]
      (is (= :ok (:status bound)))
      (is (= [:field/dust 11] (:prior bound)))
      (is (= [:field/dust 12] (:current bound)))
      (is (= 0.24 (:alpha bound))))
    ;; Out-of-range alpha refused
    (is (= :invalid-alpha (:reason (engine/bind-interpolation-samples s-final 11 12 1.0))))))


;; =============================================================================
;; 4. Gap halt, deterministic replay & D6 authoritative history preservation
;; =============================================================================

(deftest gap-halt-checkpoint-replay-and-d6-retention-pruning
  (let [s0 (:state (engine/open-stage base-stage initial-particles))
        ;; Advance ticks 1..5
        s5 (reduce (fn [s t] (first (run-cpu-tick s t (* 0.5 t)))) s0 (range 1 6))]
    ;; Before verifying a successor checkpoint, checkpoint is still 0 and ticks 1..5 are all retained
    (is (= 0 (get-in s5 [:verified-checkpoint :tick])))
    (is (= #{1 2 3 4 5} (set (keys (:retained-ticks s5)))))

    ;; Verify checkpoint at tick 3 (D6 tightening):
    ;; retains checkpoint 3 PLUS subsequent ticks {4, 5}, prunes {1, 2, 3} from retained-ticks!
    (let [[s5-cp3 ev-cp3] (engine/verify-checkpoint s5 3)]
      (is (= :dao.engine/checkpoint-verified (:event (first ev-cp3))))
      (is (= [1 2 3] (:pruned-ticks (first ev-cp3))))
      (is (= 3 (get-in s5-cp3 [:verified-checkpoint :tick])))
      (is (= #{4 5} (set (keys (:retained-ticks s5-cp3)))))
      ;; Unpinned revisions < 3 were pruned from :published, while >= 3 remain
      (is (not (contains? (:published s5-cp3) [:field/dust 1])))
      (is (not (contains? (:published s5-cp3) [:field/dust 2])))
      (is (contains? (:published s5-cp3) [:field/dust 3]))
      (is (contains? (:published s5-cp3) [:field/dust 4]))
      (is (contains? (:published s5-cp3) [:field/dust 5]))

      ;; Inject a stream gap: expected tick 6, observed tick 8
      (let [[s-gap ev-gap] (engine/submit-tick s5-cp3 (tick-input 8 4.0))]
        (is (= :halted-gap (:status s-gap)))
        (is (= :dao.engine/gap-halted (:event (first ev-gap))))
        (is (= 6 (:expected (first ev-gap))))
        (is (= 8 (:observed (first ev-gap))))
        (is (= 3 (:checkpoint-tick (first ev-gap))))

        ;; Further submissions refused while halted
        (let [[_ ev-ref] (engine/submit-tick s-gap (tick-input 6 3.0))]
          (is (= :stage-not-running (:reason (first ev-ref)))))

        ;; P1-2: reset-to-checkpoint MUST NOT delete retained subsequent ticks {4, 5}
        (let [[s-reset _] (engine/reset-to-checkpoint s-gap)]
          (is (= #{4 5} (set (keys (:retained-ticks s-reset)))))
          (is (= (get-in s-gap [:retained-ticks 4 :digest])
                 (get-in s-reset [:retained-ticks 4 :digest])))
          (is (= (get-in s-gap [:retained-ticks 5 :digest])
                 (get-in s-reset [:retained-ticks 5 :digest]))))

        ;; P1-2: tampered replacement inputs for retained tick 4 are REJECTED without mutating history
        (let [tampered-inputs [(tick-input 4 999.0)
                               (tick-input 5 2.5)
                               (tick-input 6 3.0)]
              [s-tampered ev-tampered] (engine/replay-from-checkpoint s-gap tampered-inputs)]
          (is (some #(= :replay-digest-mismatch (:reason %)) ev-tampered))
          (is (= :halted-gap (:status s-tampered)))
          (is (= #{4 5} (set (keys (:retained-ticks s-tampered)))))
          (is (= (get-in s-gap [:published [:field/dust 4] :digest])
                 (get-in s-tampered [:published [:field/dust 4] :digest]))))

        ;; Replay directly from authoritative retained-ticks + new tick 6 (no manual reconstruction)
        (let [retained-seq (mapv #(get-in s-gap [:retained-ticks %])
                                 (sort (keys (:retained-ticks s-gap))))
              replay-inputs (conj retained-seq (tick-input 6 3.0))
              [s-replayed _] (engine/replay-from-checkpoint s-gap replay-inputs)
              ;; Compare against uninterrupted run from s5-cp3 through tick 6
              [s-direct _] (run-cpu-tick s5-cp3 6 3.0)]
          (is (= :running (:status s-replayed)))
          (is (= 6 (:last-tick s-replayed)))
          ;; Bitwise-identical values and identical content digest!
          (is (= (get-in s-direct [:published [:field/dust 6] :digest])
                 (get-in s-replayed [:published [:field/dust 6] :digest])))
          (is (= (mapv engine/f32-bits (engine/current-values s-direct))
                 (mapv engine/f32-bits (engine/current-values s-replayed)))))))))


;; =============================================================================
;; 5. A/B ping-pong custody, immutable historical reads & fenced recovery
;; =============================================================================

(deftest ab-ping-pong-custody-immutable-reads-and-fenced-recovery
  (testing "Delayed reader leases and submitted readers prevent early reuse and backpressure without skipping ticks"
    (let [s0 (:state (engine/open-stage (assoc base-stage :buffer-budget 2) initial-particles))
          ;; Pin tick 0 (:buf/a) with a snapshot reader lease
          [s1 lease0] (engine/acquire-reader-lease s0 [:field/dust 0] :lease/display-0)
          ;; Tick 1 reads :buf/a and writes :buf/b (succeeds because :buf/b is free)
          [s2 _] (run-cpu-tick s1 1 1.0)]
      (is (= :buffer (:backing lease0)))
      (is (= :buf/a (:buffer lease0)))
      (is (= :buf/b (get-in s2 [:custody :active-read])))
      ;; :buf/a is still pinned by :lease/display-0 -> CANNOT reuse!
      (is (not (engine/can-reuse-buffer? s2 :buf/a)))
      ;; P1-1: Same-epoch reset and replay are REFUSED while active reader lease is held
      (let [[_ ev-reset] (engine/reset-to-checkpoint s2)
            [_ ev-replay] (engine/replay-from-checkpoint s2 [(tick-input 1 1.0)])]
        (is (= :active-readers-present (:reason (first ev-reset))))
        (is (= :active-readers-present (:reason (first ev-replay)))))
      ;; Attempt tick 2: :buf/b is active-read, :buf/a is leased, budget=2 -> backpressure WITHOUT skipping tick 2
      (let [[s3 ev-bp] (engine/submit-tick s2 (tick-input 2 1.0))]
        (is (= :dao.engine/backpressured (:event (first ev-bp))))
        (is (= :buffers-pinned (:reason (first ev-bp))))
        (is (= 2 (:next-expected-tick s3)))
        (is (= 1 (:last-tick s3))))
      ;; Also register a submitted GPU reader on tick 0 (:buf/a)
      (let [[s2b _] (engine/register-submitted-reader s2 [:field/dust 0] :gpu-reader/frame-1)
            ;; Release lease, but submitted GPU reader is still in flight -> STILL cannot reuse or reset!
            [s2c _] (engine/release-reader-lease s2b [:field/dust 0] :lease/display-0)]
        (is (not (engine/can-reuse-buffer? s2c :buf/a)))
        (is (= :active-readers-present (:reason (first (second (engine/reset-to-checkpoint s2c))))))
        ;; Now retire submitted GPU reader -> :buf/a becomes free!
        (let [[s2d _] (engine/retire-submitted-reader s2c [:field/dust 0] :gpu-reader/frame-1)]
          (is (engine/can-reuse-buffer? s2d :buf/a))
          ;; Tick 2 now proceeds cleanly, reusing :buf/a!
          (let [[s4 _] (run-cpu-tick s2d 2 1.0)]
            (is (= 2 (:last-tick s4)))
            (is (= :buf/a (get-in s4 [:custody :active-read]))))))))

  (testing "P1-3: Acquiring a lease on tick 0 after :buf/a was reused for tick 2 never returns tick 2 data"
    (let [s0 (:state (engine/open-stage (assoc base-stage :buffer-budget 2) initial-particles))
          tick0-vals (get-in s0 [:published [:field/dust 0] :values])
          tick0-digest (get-in s0 [:published [:field/dust 0] :digest])
          [s1 _] (run-cpu-tick s0 1 1.0)
          [s2 _] (run-cpu-tick s1 2 1.0)
          ;; :buf/a now holds tick 2 with incremented revision
          _ (is (= :buf/a (get-in s2 [:custody :active-read])))
          _ (is (= 2 (get-in s2 [:custody :buffers :buf/a :tick])))
          ;; Acquiring a reader lease on tick 0 resolves immutable retained content, NOT :buf/a
          [s3 lease-old] (engine/acquire-reader-lease s2 [:field/dust 0] :lease/historical-0)
          ;; Registering a submitted GPU reader on tick 0 is refused because :buf/a was reused
          [_ gpu-old] (engine/register-submitted-reader s2 [:field/dust 0] :gpu/historical-0)
          ;; Releasing the historical lease does NOT disturb :buf/a
          [s4 _] (engine/release-reader-lease s3 [:field/dust 0] :lease/historical-0)]
      (is (= :ok (:status lease-old)))
      (is (= :retained-immutable (:backing lease-old)))
      (is (nil? (:buffer lease-old)))
      (is (= tick0-vals (:values lease-old)))
      (is (= tick0-digest (:digest lease-old)))
      (is (not= (engine/current-values s2) (:values lease-old)))
      (is (empty? (get-in s3 [:custody :buffers :buf/a :leases])))
      (is (= :refused (:status gpu-old)))
      (is (= :buffer-reused (:reason gpu-old)))
      (is (= :readable (get-in s4 [:custody :buffers :buf/a :state])))))

  (testing "Buffer budget > 2 allocates within budget when A and B are both pinned"
    (let [s0 (:state (engine/open-stage (assoc base-stage :buffer-budget 3) initial-particles))
          [s1 _] (engine/acquire-reader-lease s0 [:field/dust 0] :lease/hold-a)
          [s2 _] (run-cpu-tick s1 1 1.0)
          [s3 _] (run-cpu-tick s2 2 1.0)]
      (is (= 2 (:last-tick s3)))
      (is (= :buf/extra-2 (get-in s3 [:custody :active-read])))))

  (testing "P1-1: :acceptance-unknown quarantines B; reset/replay/switch-backend cannot bypass fenced epoch recovery"
    (let [vis-stage (assoc base-stage :mode :visual :backend :wgpu)
          s0 (:state (engine/open-stage vis-stage initial-particles {:epoch 1 :wgpu-available? true}))
          [s1 _] (engine/submit-tick s0 (tick-input 1 1.0))
          pending (:pending-step s1)
          ;; Same-epoch reset refused while step is in flight
          [_ ev-inflight] (engine/reset-to-checkpoint s1)
          [s2 ev-q] (engine/apply-result-fact
                      s1
                      {:tick (:tick pending)
                       :field-id (:field-id pending)
                       :generation (:generation pending)
                       :request-id (:request-id pending)
                       :acceptance :acceptance-unknown})]
      (is (= :step-in-flight (:reason (first ev-inflight))))
      (is (= :halted-quarantine (:status s2)))
      (is (= :dao.engine/buffer-quarantined (:event (first ev-q))))
      (is (= :buf/b (:buffer (first ev-q))))
      (is (= :quarantined (get-in s2 [:custody :buffers :buf/b :state])))
      (is (not (engine/can-reuse-buffer? s2 :buf/b)))
      ;; Did NOT publish tick 1 or advance last-tick
      (is (= 0 (:last-tick s2)))
      (is (not (contains? (:published s2) [:field/dust 1])))
      ;; Same-epoch reset, replay, and visual backend switch are ALL refused while quarantined
      (is (= :quarantine-requires-epoch-recovery
             (:reason (first (second (engine/reset-to-checkpoint s2))))))
      (is (= :quarantine-requires-epoch-recovery
             (:reason (first (second (engine/replay-from-checkpoint s2 [(tick-input 1 1.0)]))))))
      (is (= :quarantine-requires-epoch-recovery
             (:reason (first (second (engine/switch-backend s2 :cpu {:wgpu-available? true}))))))
      ;; Stale recovery epoch is refused
      (let [[_ ev-stale] (engine/recover-device s2 1)]
        (is (= :stale-recovery-epoch (:reason (first ev-stale)))))
      ;; Recovery under a strictly newer epoch fences old custody and restores from checkpoint cleanly
      (let [[s3 ev-rec] (engine/recover-device s2 2)]
        (is (= :running (:status s3)))
        (is (= :dao.engine/checkpoint-restored (:event (first ev-rec))))
        (is (= 2 (get-in s3 [:custody :epoch])))
        (is (engine/can-reuse-buffer? s3 :buf/b))
        (let [[s4 _] (run-cpu-tick s3 1 1.0)]
          (is (= 1 (:last-tick s4))))))))


;; =============================================================================
;; 6. Execution modes: :exact bitwise parity, :visual ULP/near-zero, backend switch
;; =============================================================================

(deftest exact-and-visual-parity-and-backend-generation-switch
  (testing ":exact mode requires bitwise binary32 CPU parity"
    (let [ref (engine/advect-step-cpu initial-particles {:step [1 120] :drag 0.03 :wind 2.0})
          ok-res (engine/verify-parity :exact ref ref)
          one-ulp-up (assoc ref 0 (engine/bits->f32 (inc (engine/f32-bits (nth ref 0)))))
          bad-res (engine/verify-parity :exact ref one-ulp-up)]
      (is (= :ok (:status ok-res)))
      (is (= :parity-violation (:reason bad-res)))
      (is (= 0 (:index bad-res)))))

  (testing "Fixed reduction tree is deterministic in binary32"
    (let [vals [1.0e7 1.0 1.0 1.0 1.0 1.0 1.0 1.0]]
      (is (= (engine/f32-bits (engine/fixed-reduction-sum vals))
             (engine/f32-bits (engine/fixed-reduction-sum vals))))
      (is (= (engine/f32 (+ 1.0e7 7.0)) (engine/fixed-reduction-sum vals)))))

  (testing ":visual mode permits <= 2 f32 ULP or <= 1e-6 near zero (|ref| < 1e-5)"
    (let [ref [10.0 1.0e-6]
          cand-ok [(engine/bits->f32 (+ 2 (engine/f32-bits 10.0))) 1.5e-6]
          cand-bad-ulp [(engine/bits->f32 (+ 3 (engine/f32-bits 10.0))) 1.0e-6]
          cand-bad-zero [10.0 3.0e-6]]
      (is (= :ok (:status (engine/verify-parity :visual ref cand-ok))))
      (is (= 2 (:max-ulp (engine/verify-parity :visual ref cand-ok))))
      (is (= :parity-violation (:reason (engine/verify-parity :visual ref cand-bad-ulp))))
      (is (= :parity-violation (:reason (engine/verify-parity :visual ref cand-bad-zero))))
      (is (= :nonfinite-output (:reason (engine/verify-parity :visual ref [##Inf 0.0]))))))

  (testing "P2-1: Visual backend switch reconstructs checkpoint generation & digest so interpolation succeeds"
    (let [vis-stage (assoc base-stage :mode :visual :backend :wgpu)
          s0 (:state (engine/open-stage vis-stage initial-particles {:wgpu-available? true}))
          ;; In :visual mode, feed a +1 ULP GPU result for tick 1 (within 2 ULP tolerance)
          [s1-disp _] (engine/submit-tick s0 (tick-input 1 1.0))
          p1 (:pending-step s1-disp)
          cpu1 (engine/advect-step-cpu initial-particles {:step [1 120] :drag 0.03 :wind 1.0 :boundary :wrap})
          gpu1 (assoc cpu1 0 (engine/bits->f32 (inc (engine/f32-bits (nth cpu1 0)))))
          [s1 _] (engine/apply-result-fact s1-disp {:tick 1 :field-id :field/dust :generation 1
                                                    :request-id (:request-id p1)
                                                    :status :completed :result gpu1})
          [s2 _] (engine/verify-checkpoint s1 1)
          [s3 _] (run-cpu-tick s2 2 1.0)
          ;; Active reader blocks visual backend switch until released
          [s3-leased _] (engine/acquire-reader-lease s3 [:field/dust 2] :lease/vis-hold)
          [_ ev-blocked] (engine/switch-backend s3-leased :cpu {:wgpu-available? true})
          ;; Switch from :wgpu to :cpu in :visual mode once unpinned
          [s4 ev-sw] (engine/switch-backend s3 :cpu {:wgpu-available? true})]
      (is (= :active-readers-present (:reason (first ev-blocked))))
      (is (= :cpu (:backend s4)))
      (is (= 2 (:generation s4)))
      ;; Resets to verified checkpoint tick 1 under new generation 2 with matching digest
      (is (= 1 (:last-tick s4)))
      (is (= 2 (:next-expected-tick s4)))
      (is (= 2 (get-in s4 [:published [:field/dust 1] :generation])))
      (is (= (engine/field-digest :field/dust 1 2 (get-in s4 [:verified-checkpoint :values]))
             (get-in s4 [:published [:field/dust 1] :digest])))
      (is (some #(= :dao.engine/generation-started (:event %)) ev-sw))
      ;; Advance tick 2 under generation 2 -> interpolation across [1, 2] succeeds!
      (let [[s5 _] (run-cpu-tick s4 2 1.0)
            interp (engine/bind-interpolation-samples s5 1 2 0.5)]
        (is (= 2 (get-in s5 [:published [:field/dust 2] :generation])))
        (is (= :ok (:status interp)))
        (is (= 2 (:generation interp)))))))


;; =============================================================================
;; 7. P1-5 WGSL/CPU kernel parity, independent compute compiler & fair scheduling
;; =============================================================================

(deftest wgsl-and-cpu-kernel-parity-on-boundary-crossing-and-per-particle-wind
  (let [wgsl (compute/advect-wgsl 64)]
    (testing "WGSL kernel implements wrap boundary and per-particle wind without eager OOB select"
      (is (str/includes? wgsl "fn wrap_f32"))
      (is (str/includes? wgsl "boundary_mode: u32"))
      (is (str/includes? wgsl "wind_mode: u32"))
      (is (str/includes? wgsl "wind_field: array<f32>"))
      (is (str/includes? wgsl "if (params.wind_mode != 0u)"))
      (is (not (str/includes? wgsl "select(params.wind, wind_field[i]"))))

    (testing "Wrap boundary with scalar wind: particles 2 & 3 cross bounds on tick 1 with bitwise parity"
      (let [cpu-out (engine/advect-step-cpu initial-particles
                                            {:step [1 120] :drag 0.03 :wind 2.5
                                             :boundary :wrap :bounds [0.0 100.0]})
            wgsl-out (eval-advect-wgsl-semantics
                       initial-particles
                       {:dt (/ 1.0 120.0) :drag 0.03 :wind 2.5 :count 4
                        :boundary-mode 1 :wind-mode 0 :bound-lo 0.0 :bound-hi 100.0
                        :wind-field [0.0]})]
        ;; Confirm particles 2 & 3 actually crossed boundaries and wrapped into [0, 100)
        (is (< (nth cpu-out 4) 1.0))
        (is (> (nth cpu-out 6) 99.0))
        (is (= :ok (:status (engine/verify-parity :exact cpu-out wgsl-out))))))

    (testing "Wrap boundary with per-particle wind vector matches CPU bitwise"
      (let [wind-vec [3.5 -8.0 12.0 -25.0]
            cpu-out (engine/advect-step-cpu initial-particles
                                            {:step [1 120] :drag 0.03 :wind wind-vec
                                             :boundary :wrap :bounds [0.0 100.0]})
            wgsl-out (eval-advect-wgsl-semantics
                       initial-particles
                       {:dt (/ 1.0 120.0) :drag 0.03 :wind 0.0 :count 4
                        :boundary-mode 1 :wind-mode 1 :bound-lo 0.0 :bound-hi 100.0
                        :wind-field wind-vec})]
        (is (= :ok (:status (engine/verify-parity :exact cpu-out wgsl-out))))))

    (testing "Open boundary with per-particle wind matches CPU bitwise"
      (let [wind-vec [1.0 -2.0 5.0 -5.0]
            cpu-out (engine/advect-step-cpu initial-particles
                                            {:step [1 120] :drag 0.03 :wind wind-vec
                                             :boundary :open :bounds [0.0 100.0]})
            wgsl-out (eval-advect-wgsl-semantics
                       initial-particles
                       {:dt (/ 1.0 120.0) :drag 0.03 :wind 0.0 :count 4
                        :boundary-mode 0 :wind-mode 1 :bound-lo 0.0 :bound-hi 100.0
                        :wind-field wind-vec})]
        ;; Open boundary lets particle 2 exceed 100.0 and particle 3 go negative
        (is (> (nth cpu-out 4) 100.0))
        (is (< (nth cpu-out 6) 0.0))
        (is (= :ok (:status (engine/verify-parity :exact cpu-out wgsl-out))))))))


(deftest independent-compute-compiler-and-fair-single-writer-scheduling
  (testing "Lowers field-step onto existing dao.nao.wgpu.command vocabulary and replays on mock"
    (let [epoch 1
          prog (compute/compile-program {:epoch epoch :request [1 0]
                                         :id :prog/advect
                                         :wgsl (compute/advect-wgsl 64)})
          buf-a (compute/compile-buffer {:epoch epoch :request [2 0]
                                         :id :buf/a
                                         :size [64 0]
                                         :usage #{:storage :copy-src :copy-dst}
                                         :data (bytes/alloc 64)
                                         :next-revision [1 0]})
          buf-b (compute/compile-buffer {:epoch epoch :request [3 0]
                                         :id :buf/b
                                         :size [64 0]
                                         :usage #{:storage :copy-src :copy-dst}
                                         :next-revision [1 0]})
          buf-u (compute/compile-buffer {:epoch epoch :request [4 0]
                                         :id :buf/params
                                         :size [32 0]
                                         :usage #{:uniform :copy-dst}
                                         :data (bytes/alloc 32)
                                         :next-revision [1 0]})
          buf-w (compute/compile-buffer {:epoch epoch :request [5 0]
                                         :id :buf/wind
                                         :size [16 0]
                                         :usage #{:storage :copy-dst}
                                         :data (bytes/alloc 16)
                                         :next-revision [1 0]})
          pass (compute/compile-field-step
                 {:epoch epoch
                  :request [6 0]
                  :program :prog/advect
                  :domain-count 100
                  :workgroup-size 64
                  :read-buffer {:resource :buf/a :generation 1 :revision [1 0]}
                  :write-buffer {:resource :buf/b :generation 2
                                 :dao.nao.wgpu/expected-revision [1 0]
                                 :dao.nao.wgpu/next-revision [2 0]}
                  :uniform-buffer {:resource :buf/params :generation 3 :revision [1 0]}
                  :wind-buffer {:resource :buf/wind :generation 4 :revision [1 0]}})
          rb (compute/compile-readback
               {:epoch epoch
                :request [7 0]
                :source {:resource :buf/b :generation 2 :revision [2 0] :size [64 0]}})]
      ;; Every emitted command conforms to the closed command vocabulary
      (doseq [cmd [prog buf-a buf-b buf-u buf-w pass rb]]
        (is (command/valid? cmd)))
      ;; Compute pass never presents and binds all 4 explicit bindings
      (is (false? (:dao.nao.wgpu/present? pass)))
      (is (= #{[0 0] [0 1] [0 2] [0 3]}
             (set (keys (get-in pass [:dao.nao.wgpu/steps 0 :ops 0 :bind])))))
      (is (= [2 1 1] (get-in pass [:dao.nao.wgpu/steps 0 :ops 0 :dispatch])))
      ;; Replays cleanly against dao.nao.wgpu.mock with zero refusals
      (let [{:keys [trace accounting]} (mock/replay (mock/open epoch)
                                                    [prog buf-a buf-b buf-u buf-w pass rb])
            events (mapcat :facts trace)]
        (is (empty? (filter #(= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %)) events)))
        (is (some #(= :dao.nao.wgpu/completed (:dao.nao.wgpu/event %)) events))
        (is (some #(= :dao.nao.wgpu/readback-ready (:dao.nao.wgpu/event %)) events))
        (is (= 0 (:in-flight accounting))))))

  (testing "P2-2: Fair scheduler rejects compute-reserve >= total-budget and prevents display starvation"
    (is (thrown? #?(:cljd Exception :clj clojure.lang.ExceptionInfo :cljs js/Error)
          (compute/open-scheduler {:epoch 1 :total-budget 4 :compute-reserve 4})))
    (is (thrown? #?(:cljd Exception :clj clojure.lang.ExceptionInfo :cljs js/Error)
          (compute/open-scheduler {:epoch 1 :total-budget 4 :compute-reserve 5})))

    ;; Under sustained compute flood (12 compute + 3 display, budget=4, reserve=3),
    ;; display is guaranteed at least 1 slot EVERY turn until drained.
    (let [s0 (compute/open-scheduler {:epoch 7 :total-budget 4 :compute-reserve 3})
          s1 (reduce (fn [s i] (compute/enqueue s :compute {:kind :compute :id i})) s0 (range 12))
          s2 (reduce (fn [s i] (compute/enqueue s :display {:kind :display :id i})) s1 (range 3))
          [s3 t1] (compute/schedule-turn s2)
          [s4 t2] (compute/schedule-turn s3)
          [_ t3] (compute/schedule-turn s4)]
      (is (= 1 (count (filter #(= :display (:lane %)) t1))))
      (is (= 1 (count (filter #(= :display (:lane %)) t2))))
      (is (= 1 (count (filter #(= :display (:lane %)) t3))))))

  (testing "Fair scheduler reserves simulation capacity and assigns monotone request IDs under one writer"
    (let [s0 (compute/open-scheduler {:epoch 7 :total-budget 4 :compute-reserve 1})
          ;; Enqueue 5 display commands and 2 compute commands (display burst)
          s1 (-> (reduce (fn [s i] (compute/enqueue s :display {:kind :display :id i})) s0 (range 5))
                 (compute/enqueue :compute {:kind :compute :id :c0})
                 (compute/enqueue :compute {:kind :compute :id :c1}))
          [s2 turn1] (compute/schedule-turn s1)
          [s3 turn2] (compute/schedule-turn s2)
          all-emitted (concat turn1 turn2)
          reqs (mapv #(get-in % [:command :dao.nao.wgpu/request]) all-emitted)]
      ;; Turn 1 emits 4 items including compute work (not starved by display burst)
      (is (= 4 (count turn1)))
      (is (= :compute (:lane (first turn1))))
      (is (= 2 (count (filter #(= :compute (:lane %)) turn1))))
      (is (= 2 (count (filter #(= :display (:lane %)) turn1))))
      ;; Turn 2 emits remaining 3 display items
      (is (= 3 (count turn2)))
      ;; Single writer assigns strictly increasing request IDs under epoch 7
      (is (every? #(= 7 (get-in % [:command :dao.nao.wgpu/epoch])) all-emitted))
      (is (= [[1 0] [2 0] [3 0] [4 0] [5 0] [6 0] [7 0]] reqs))
      (is (empty? (get-in s3 [:queues :compute])))
      (is (empty? (get-in s3 [:queues :display]))))))


;; =============================================================================
;; 8. Round-2 Codex regression tests (parity, replay rollback, checkpoint cursor,
;;    source-generation lineage across reset, explicit :source-retention)
;; =============================================================================

(deftest r2-regression-independent-parity-reference-cannot-be-bypassed
  (testing "Caller-supplied :reference-values in result fact is ignored and cannot bypass parity"
    (let [s0 (:state (engine/open-stage base-stage initial-particles))
          [s1 _] (engine/submit-tick s0 (tick-input 1 2.5))
          pending (:pending-step s1)
          bogus [0.0 0.0 0.0 0.0 0.0 0.0 0.0 0.0]
          [s2 ev] (engine/apply-result-fact
                    s1
                    {:tick (:tick pending)
                     :field-id (:field-id pending)
                     :generation (:generation pending)
                     :request-id (:request-id pending)
                     :status :completed
                     :acceptance :accepted
                     :result bogus
                     :reference-values bogus})]
      (is (= :dao.engine/step-rejected (:event (first ev))))
      (is (= :parity-violation (:reason (first ev))))
      (is (= 0 (:last-tick s2)))))

  (testing "Custom step-fn in replay-from-checkpoint cannot self-compare to bypass parity"
    (let [s0 (:state (engine/open-stage base-stage initial-particles))
          [s1 _] (run-cpu-tick s0 1 1.0)
          [s2 _] (engine/verify-checkpoint s1 1)
          [s3 _] (run-cpu-tick s2 2 1.0)
          bogus-step (fn [prev _stage _inputs] (mapv (constantly 0.0) prev))
          [s-rep ev-rep] (engine/replay-from-checkpoint s3 [(tick-input 2 1.0)] bogus-step)]
      (is (= s3 s-rep))
      (is (= 1 (count ev-rep)))
      (is (= :dao.engine/step-rejected (:event (first ev-rep))))
      (is (= :parity-violation (:reason (first ev-rep))))))

  (testing "Explicit trusted :reference-fn configured at open-stage time governs parity"
    (let [custom-ref (fn [prev _stage inputs]
                       (let [delta (engine/f32 (get inputs :delta 1.0))]
                         (mapv #(engine/f32+ % delta) prev)))
          res (engine/open-stage base-stage initial-particles {:reference-fn custom-ref})
          s0 (:state res)
          [s1 _] (engine/submit-tick s0 {:tick 1 :source-retention :complete
                                         :source-generation 1 :inputs {:delta 2.0}})
          pending (:pending-step s1)
          expected (custom-ref initial-particles base-stage {:delta 2.0})
          [s2 ev-ok] (engine/apply-result-fact
                       s1
                       {:tick 1 :field-id :field/dust :generation 1
                        :request-id (:request-id pending)
                        :status :completed :acceptance :accepted
                        :result expected})]
      (is (= :ok (:status res)))
      (is (= :dao.engine/revision-published (:event (first ev-ok))))
      (is (= 1 (:last-tick s2)))
      ;; Non-fn :reference-fn at open-stage is refused
      (is (= :invalid-reference-fn
             (:reason (engine/open-stage base-stage initial-particles {:reference-fn :not-a-fn})))))))


(deftest r2-regression-failed-replay-discards-provisional-publication-events
  (let [s0 (:state (engine/open-stage base-stage initial-particles))
        s5 (reduce (fn [s t] (first (run-cpu-tick s t (* 0.5 t)))) s0 (range 1 6))
        [s5-cp3 _] (engine/verify-checkpoint s5 3)
        [s-gap _] (engine/submit-tick s5-cp3 (tick-input 8 4.0))]
    (testing "Step 1 (tick 4) succeeds provisionally, step 2 (tick 5) hits :replay-digest-mismatch -> no :revision-published leaked"
      (let [valid-4 (get-in s-gap [:retained-ticks 4])
            tampered-5 (tick-input 5 999.0)
            [s-failed ev-failed] (engine/replay-from-checkpoint s-gap [valid-4 tampered-5])]
        (is (= s-gap s-failed))
        (is (= 1 (count ev-failed)))
        (is (= :dao.engine/step-rejected (:event (first ev-failed))))
        (is (= :replay-digest-mismatch (:reason (first ev-failed))))
        (is (not-any? #(= :dao.engine/revision-published (:event %)) ev-failed))
        (is (not-any? #(= :dao.engine/checkpoint-restored (:event %)) ev-failed))))

    (testing "Step 1 (tick 4) succeeds provisionally, step 2 (tick 6) hits gap -> no :revision-published leaked"
      (let [valid-4 (get-in s-gap [:retained-ticks 4])
            gap-6 (tick-input 6 3.0)
            [s-failed ev-failed] (engine/replay-from-checkpoint s-gap [valid-4 gap-6])]
        (is (= s-gap s-failed))
        (is (= 1 (count ev-failed)))
        (is (= :dao.engine/gap-halted (:event (first ev-failed))))
        (is (not-any? #(= :dao.engine/revision-published (:event %)) ev-failed))))))


(deftest r2-regression-checkpoint-eligibility-cursor-and-generation
  (testing "After resetting from tick 5 to checkpoint 3, verifying retained tick 5 is refused and tick 3 is not pruned"
    (let [s0 (:state (engine/open-stage base-stage initial-particles))
          s5 (reduce (fn [s t] (first (run-cpu-tick s t (* 0.5 t)))) s0 (range 1 6))
          [s5-cp3 _] (engine/verify-checkpoint s5 3)
          [s-reset _] (engine/reset-to-checkpoint s5-cp3)
          [s-refused ev-refused] (engine/verify-checkpoint s-reset 5)]
      (is (= 3 (:last-tick s-reset)))
      (is (= :dao.engine/refused (:event (first ev-refused))))
      (is (= :tick-beyond-committed-cursor (:reason (first ev-refused))))
      (is (= s-reset s-refused))
      (is (= 3 (get-in s-refused [:verified-checkpoint :tick])))
      (is (contains? (:published s-refused) [:field/dust 3]))))

  (testing "After visual backend switch starts generation 2, verifying prior-generation tick 2 is refused"
    (let [vis-stage (assoc base-stage :mode :visual :backend :wgpu)
          s0 (:state (engine/open-stage vis-stage initial-particles {:wgpu-available? true}))
          [s1 _] (run-cpu-tick s0 1 1.0)
          [s2 _] (engine/verify-checkpoint s1 1)
          [s3 _] (run-cpu-tick s2 2 1.0)
          [s-gen2 _] (engine/switch-backend s3 :cpu {:wgpu-available? true})
          [s-refused ev-refused] (engine/verify-checkpoint s-gen2 2)]
      (is (= 2 (:generation s-gen2)))
      (is (= 1 (:last-tick s-gen2)))
      (is (= 1 (get-in s-gen2 [:published [:field/dust 2] :generation])))
      (is (= :dao.engine/refused (:event (first ev-refused))))
      (is (= :checkpoint-generation-mismatch (:reason (first ev-refused))))
      (is (= s-gen2 s-refused)))))


(deftest r2-regression-seen-source-generations-preserved-across-reset
  (let [kw-stage (assoc base-stage :source-generation :gen/a)
        s0 (:state (engine/open-stage kw-stage initial-particles))
        [s1 _] (run-cpu-tick s0 1 1.0 :gen/a)
        ;; Rotate :gen/a -> :gen/b at tick 2
        [s2-disp ev-rot] (engine/submit-tick s1 {:tick 2
                                                 :source-retention :complete
                                                 :source-generation :gen/b
                                                 :prev-source-generation :gen/a
                                                 :rotation-handoff-tick 1
                                                 :inputs {:wind 1.0}})
        p2 (:pending-step s2-disp)
        next-vals (engine/advect-step-cpu (engine/current-values s1)
                                          {:step [1 120] :drag 0.03 :wind 1.0 :boundary :wrap})
        [s2 _] (engine/apply-result-fact s2-disp {:tick 2 :field-id :field/dust
                                                  :generation 1
                                                  :request-id (:request-id p2)
                                                  :status :completed
                                                  :result next-vals})]
    (is (= :dao.engine/step-dispatched (:event (first ev-rot))))
    (testing "Checkpointing B and resetting still forbids rolling back to :gen/a"
      (let [[s2-cp _] (engine/verify-checkpoint s2 2)
            [s2-reset _] (engine/reset-to-checkpoint s2-cp)
            [s3-bad ev-bad] (engine/submit-tick s2-reset {:tick 3
                                                          :source-retention :complete
                                                          :source-generation :gen/a
                                                          :prev-source-generation :gen/b
                                                          :rotation-handoff-tick 2
                                                          :inputs {:wind 1.0}})]
        (is (= #{:gen/a :gen/b} (:seen-source-generations s2-reset)))
        (is (= :dao.engine/refused (:event (first ev-bad))))
        (is (= :source-generation-discontinuity (:reason (first ev-bad))))
        (is (= s2-reset s3-bad))))

    (testing "Checkpointing A before rotation, then replaying retained tick 2 rotation A->B still succeeds"
      (let [[s1-cp _] (engine/verify-checkpoint s1 1)
            [s2b-disp _] (engine/submit-tick s1-cp {:tick 2
                                                    :source-retention :complete
                                                    :source-generation :gen/b
                                                    :prev-source-generation :gen/a
                                                    :rotation-handoff-tick 1
                                                    :inputs {:wind 1.0}})
            p2b (:pending-step s2b-disp)
            [s2b _] (engine/apply-result-fact s2b-disp {:tick 2 :field-id :field/dust
                                                        :generation 1
                                                        :request-id (:request-id p2b)
                                                        :status :completed
                                                        :result next-vals})
            retained-2 (get-in s2b [:retained-ticks 2])
            [s-rep ev-rep] (engine/replay-from-checkpoint s2b [retained-2])]
        (is (= :running (:status s-rep)))
        (is (= 2 (:last-tick s-rep)))
        (is (= :gen/b (:source-generation s-rep)))
        (is (= #{:gen/a :gen/b} (:seen-source-generations s-rep)))
        (is (some #(= :dao.engine/revision-published (:event %)) ev-rep))))))


(deftest r2-regression-explicit-source-retention-required
  (let [s0 (:state (engine/open-stage base-stage initial-particles))
        [s1 ev] (engine/submit-tick s0 {:tick 1
                                        :retention :complete
                                        :source-generation 1
                                        :inputs {:wind 1.0}})]
    (is (= :dao.engine/refused (:event (first ev))))
    (is (= :missing-source-retention (:reason (first ev))))
    (is (= s0 s1))))


(deftest r3-regression-replay-provenance-must-match-retained-history
  (let [kw-stage (assoc base-stage :source-generation :gen/a)
        s0 (:state (engine/open-stage kw-stage initial-particles))
        ;; Commit tick 1 under :gen/a
        [s1 _] (run-cpu-tick s0 1 1.0 :gen/a)
        ;; Commit tick 2 under valid rotation :gen/a -> :gen/b
        [s2-disp ev-rot] (engine/submit-tick s1 {:tick 2
                                                 :source-retention :complete
                                                 :source-generation :gen/b
                                                 :prev-source-generation :gen/a
                                                 :rotation-handoff-tick 1
                                                 :inputs {:wind 1.0}})
        p2 (:pending-step s2-disp)
        next-vals (engine/advect-step-cpu (engine/current-values s1)
                                          {:step [1 120] :drag 0.03 :wind 1.0 :boundary :wrap})
        [s2 _] (engine/apply-result-fact s2-disp {:tick 2 :field-id :field/dust
                                                  :generation 1
                                                  :request-id (:request-id p2)
                                                  :status :completed
                                                  :result next-vals})]
    (is (= :dao.engine/step-dispatched (:event (first ev-rot))))
    (is (= :gen/b (get-in s2 [:retained-ticks 2 :source-generation])))
    (is (= :gen/b (get-in s2 [:published [:field/dust 2] :source-generation])))

    (testing "Replay attributing both ticks to :gen/a is refused with :replay-provenance-mismatch"
      (let [spoofed-inputs [(tick-input 1 1.0 :gen/a)
                            (tick-input 2 1.0 :gen/a)]
            [s-rep ev-rep] (engine/replay-from-checkpoint s2 spoofed-inputs)]
        (is (= s2 s-rep))
        (is (= 1 (count ev-rep)))
        (is (= :dao.engine/refused (:event (first ev-rep))))
        (is (= :replay-provenance-mismatch (:reason (first ev-rep))))
        (is (= 2 (:tick (first ev-rep))))
        (is (= :gen/b (:expected-source-generation (first ev-rep))))
        (is (= :gen/a (:observed-source-generation (first ev-rep))))
        (is (not-any? #(= :dao.engine/revision-published (:event %)) ev-rep))
        ;; Authoritative retained and published provenance for tick 2 stays :gen/b
        (is (= :gen/b (get-in s-rep [:retained-ticks 2 :source-generation])))
        (is (= :gen/a (get-in s-rep [:retained-ticks 2 :prev-source-generation])))
        (is (= 1 (get-in s-rep [:retained-ticks 2 :rotation-handoff-tick])))
        (is (= :gen/b (get-in s-rep [:published [:field/dust 2] :source-generation])))))

    (testing "Direct submit-tick after reset refuses mismatched rotation provenance before dispatch"
      (let [[s-reset _] (engine/reset-to-checkpoint s2)
            [s-t1 _] (run-cpu-tick s-reset 1 1.0 :gen/a)
            ;; Substituting a fresh unseen generation :gen/c with valid handoff is also refused
            [s-bad-c ev-bad-c] (engine/submit-tick s-t1 {:tick 2
                                                         :source-retention :complete
                                                         :source-generation :gen/c
                                                         :prev-source-generation :gen/a
                                                         :rotation-handoff-tick 1
                                                         :inputs {:wind 1.0}})
            ;; Omitting rotation metadata for retained rotated tick 2 is also refused
            [s-no-meta ev-no-meta] (engine/submit-tick s-t1 {:tick 2
                                                             :source-retention :complete
                                                             :source-generation :gen/b
                                                             :inputs {:wind 1.0}})]
        (is (= :dao.engine/refused (:event (first ev-bad-c))))
        (is (= :replay-provenance-mismatch (:reason (first ev-bad-c))))
        (is (nil? (:pending-step s-bad-c)))
        (is (= s-t1 s-bad-c))
        (is (= :dao.engine/refused (:event (first ev-no-meta))))
        (is (= :replay-provenance-mismatch (:reason (first ev-no-meta))))
        (is (nil? (:pending-step s-no-meta)))
        (is (= s-t1 s-no-meta))))

    (testing "Replay with authoritative retained provenance succeeds and preserves :gen/b"
      (let [retained-seq [(get-in s2 [:retained-ticks 1])
                          (get-in s2 [:retained-ticks 2])]
            [s-ok ev-ok] (engine/replay-from-checkpoint s2 retained-seq)]
        (is (= :running (:status s-ok)))
        (is (= 2 (:last-tick s-ok)))
        (is (= :gen/b (:source-generation s-ok)))
        (is (= :gen/b (get-in s-ok [:retained-ticks 2 :source-generation])))
        (is (= 2 (count (filter #(= :dao.engine/revision-published (:event %)) ev-ok))))))))
