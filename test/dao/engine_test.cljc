(ns dao.engine-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [dao.engine :as engine]
            [dao.host.bytes :as bytes]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.mock :as mock]
            [dao.nao.wgpu.word :as word]
            [dao.stream.base64 :as base64]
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


(defn- f32-values->readback-b64
  "Deterministic little-endian binary32 readback bytes for values, base64-encoded
   as mock readback evidence."
  [values]
  (base64/encode
    (bytes/from-vector
      (vec (mapcat (fn [v]
                     (let [b (engine/f32-bits v)]
                       [(bit-and b 0xff)
                        (bit-and (bit-shift-right b 8) 0xff)
                        (bit-and (bit-shift-right b 16) 0xff)
                        (bit-and (bit-shift-right b 24) 0xff)]))
                   values)))))


(defn- readback-b64->f32-values
  "Decode little-endian binary32 readback evidence back into host f32 values."
  [b64]
  (let [bv (bytes/to-vector (base64/decode b64))]
    (mapv (fn [[b0 b1 b2 b3]]
            (engine/bits->f32
              (bit-or b0 (bit-shift-left b1 8) (bit-shift-left b2 16) (bit-shift-left b3 24))))
          (partition 4 bv))))


(defn- advect-command-batch
  "Lower one engine field-step onto the closed command vocabulary: program, four
   buffers, the compute pass and its readback. Request ids run sequentially from
   start-request; the write buffer advances expected-revision -> next-revision and
   the readback sources that same next-revision. Buffer creation order fixes the
   boundary generations referenced by the pass (read 1, write 2, params 3, wind 4).
   read-buffer/write-buffer select which field buffer plays each role (default
   :buf/a -> :buf/b), so a pass can be compiled for either ping-pong direction."
  [{:keys [epoch start-request read-revision expected-revision next-revision domain-count byte-size
           read-buffer write-buffer]
    :or {read-buffer :buf/a write-buffer :buf/b}}]
  (let [req (fn [i] (word/add start-request (word/from-number i)))
        generation {:buf/a 1 :buf/b 2}]
    [(compute/compile-program {:epoch epoch :request (req 0)
                               :id :prog/advect :wgsl (compute/advect-wgsl 64)})
     (compute/compile-buffer {:epoch epoch :request (req 1) :id :buf/a
                              :size byte-size :usage #{:storage :copy-src :copy-dst}
                              :data (bytes/alloc (first byte-size)) :next-revision [1 0]})
     (compute/compile-buffer {:epoch epoch :request (req 2) :id :buf/b
                              :size byte-size :usage #{:storage :copy-src :copy-dst}
                              :next-revision [1 0]})
     (compute/compile-buffer {:epoch epoch :request (req 3) :id :buf/params
                              :size [32 0] :usage #{:uniform :copy-dst}
                              :data (bytes/alloc 32) :next-revision [1 0]})
     (compute/compile-buffer {:epoch epoch :request (req 4) :id :buf/wind
                              :size [16 0] :usage #{:storage :copy-dst}
                              :data (bytes/alloc 16) :next-revision [1 0]})
     (compute/compile-field-step
       {:epoch epoch :request (req 5) :program :prog/advect
        :domain-count domain-count :workgroup-size 64
        :read-buffer {:resource read-buffer :generation (generation read-buffer) :revision read-revision}
        :write-buffer {:resource write-buffer :generation (generation write-buffer)
                       :dao.nao.wgpu/expected-revision expected-revision
                       :dao.nao.wgpu/next-revision next-revision}
        :uniform-buffer {:resource :buf/params :generation 3 :revision [1 0]}
        :wind-buffer {:resource :buf/wind :generation 4 :revision [1 0]}})
     (compute/compile-readback
       {:epoch epoch :request (req 6)
        :source {:resource write-buffer :generation (generation write-buffer)
                 :revision next-revision :size byte-size}})]))


(defn- mock-execute-commands
  "Execute commands against the mock, applying per-command evidence options keyed
   by the command's request id. Returns [final-mock traces]."
  [mock commands options-by-request]
  (reduce (fn [[m ts] cmd]
            (let [opts (get options-by-request (:dao.nao.wgpu/request cmd) {})
                  [m' tr] (mock/execute m cmd opts)]
              [m' (conj ts tr)]))
          [mock []]
          commands))


(defn- mock-fact
  "The first fact with the given event correlated to the scheduled request and
   fencing epoch across all mock traces, or nil. Evidence stamped with any other
   request or epoch is ignored, so a mis-correlated completion can never be
   consumed as the step's result."
  [traces event request epoch]
  (some (fn [f]
          (when (and (= event (:dao.nao.wgpu/event f))
                     (= request (:dao.nao.wgpu/request f))
                     (= epoch (:dao.nao.wgpu/epoch f)))
            f))
        (mapcat :facts (apply concat traces))))


(defn- run-batch-to-failure
  "Execute the command batch up to and including the failing command (matched by
   request), applying the evidence override to it. Returns [mock traces terminal-fact],
   where terminal-fact is the actual refused/execution-failed fact for that request."
  [batch fail-request override]
  (let [idx (some (fn [[i cmd]]
                    (when (= fail-request (:dao.nao.wgpu/request cmd))
                      i))
                  (map-indexed vector batch))
        prefix (subvec batch 0 (inc idx))
        [m traces] (mock-execute-commands (mock/open 1) prefix {fail-request override})
        terminal (or (mock-fact traces :dao.nao.wgpu/refused fail-request 1)
                     (mock-fact traces :dao.nao.wgpu/execution-failed fail-request 1))]
    [m traces terminal]))


(defn- gpu-revision
  "The physical WGPU boundary revision a compiled pass must name for buf-id. A
   buffer the engine has not yet seen on the device in this epoch materializes
   at [1 0] (the boundary creates every fresh buffer there)."
  [state buf-id]
  (or (get-in state [:custody :buffers buf-id :gpu-revision]) word/one))


(defn- mock-buffer-revision
  "The revision the deterministic mock boundary currently holds for a buffer."
  [mock buf-id]
  (get-in mock [:boundary :backings (get-in mock [:boundary :resources buf-id]) :revision]))


(defn- patch-buffer-command
  "The host's physical restore of an existing device buffer: one :patch taking it
   from expected-revision to its successor (the boundary enforces next =
   expected + 1)."
  [{:keys [epoch request id generation expected-revision next-revision size]}]
  (command/normalize
    {:dao.nao.wgpu/op :dao.nao.wgpu/resource
     :dao.nao.wgpu/epoch epoch
     :dao.nao.wgpu/request request
     :dao.nao.wgpu/id id
     :dao.nao.wgpu/action :patch
     :dao.nao.wgpu/kind :buffer
     :dao.nao.wgpu/generation generation
     :dao.nao.wgpu/expected-revision expected-revision
     :dao.nao.wgpu/next-revision next-revision
     :dao.nao.wgpu/offset word/zero
     :dao.nao.wgpu/data (bytes/alloc (first size))}))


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
    ;; Open as a GPU stage so tick 0 (:buf/a) is explicitly GPU-resident (the host
    ;; seeds the initial field onto the device); a CPU-only open grants no residency.
    (let [s0 (:state (engine/open-stage (assoc base-stage :buffer-budget 2 :backend :wgpu)
                                        initial-particles
                                        {:wgpu-available? true :exact-f32-parity? true}))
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
      (let [[s2b reg] (engine/register-submitted-reader s2 [:field/dust 0] :gpu-reader/frame-1)
            ;; Release lease, but submitted GPU reader is still in flight -> STILL cannot reuse or reset!
            [s2c _] (engine/release-reader-lease s2b [:field/dust 0] :lease/display-0)]
        (is (not (engine/can-reuse-buffer? s2c :buf/a)))
        (is (= :active-readers-present (:reason (first (second (engine/reset-to-checkpoint s2c))))))
        ;; Now retire submitted GPU reader by its registration -> :buf/a becomes free!
        (let [[s2d _] (engine/retire-submitted-reader s2c (:registration reg))]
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
      (is (empty? (get-in s3 [:custody :buffers :buf/a :pins])))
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
        ;; :wgpu dispatch is gated until the host confirms the physical restore
        (is (= :needs-restore (get-in s3 [:custody :buffers :buf/a :state])))
        (let [[s3b ev-gated] (engine/submit-tick s3 (tick-input 1 1.0))]
          (is (= :buffer-needs-restore (:reason (first ev-gated))))
          (is (= s3 s3b)))
        (let [[s3c _] (engine/confirm-restore s3)
              [s4 _] (run-cpu-tick s3c 1 1.0)]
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
    (is (thrown? #?(:cljd cljd.core/ExceptionInfo :jolt Exception :clj clojure.lang.ExceptionInfo :cljs js/Error)
          (compute/open-scheduler {:epoch 1 :total-budget 4 :compute-reserve 4})))
    (is (thrown? #?(:cljd cljd.core/ExceptionInfo :jolt Exception :clj clojure.lang.ExceptionInfo :cljs js/Error)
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


;; =============================================================================
;; 9. Round-7 P2 regressions: revision-keyed lease pins, terminal refusal mapping,
;;    needs-restore custody, cross-generation replay inputs, history budget,
;;    scheduler enqueue validation & epoch fence, and the end-to-end
;;    compile -> enqueue -> schedule-turn -> command/valid? + mock/execute path
;; =============================================================================

(deftest r7-regression-lease-pins-are-keyed-by-revision
  (testing "Releasing a lease on an older revision never unpins a newer revision on the same buffer"
    (let [s0 (:state (engine/open-stage (assoc base-stage :buffer-budget 2) initial-particles))
          ;; Ticks 1..5 on budget 2: :buf/b physically holds tick 3 then tick 5
          s5 (reduce (fn [s t] (first (run-cpu-tick s t 1.0))) s0 (range 1 6))
          _ (is (= :buf/b (get-in s5 [:custody :active-read])))
          _ (is (= 5 (get-in s5 [:custody :buffers :buf/b :tick])))
          ;; Tick 3's buffer revision no longer matches -> retained-immutable backing;
          ;; tick 5 pins :buf/b under the SAME lease-id
          [s6 lease3] (engine/acquire-reader-lease s5 [:field/dust 3] :lease/shared)
          [s7 lease5] (engine/acquire-reader-lease s6 [:field/dust 5] :lease/shared)
          _ (is (= :retained-immutable (:backing lease3)))
          _ (is (= :buffer (:backing lease5)))
          _ (is (= :buf/b (:buffer lease5)))
          _ (is (= #{[[:field/dust 5] :lease/shared]}
                   (get-in s7 [:custody :buffers :buf/b :pins])))
          ;; Releasing the OLDER revision's lease must leave tick 5's pin intact
          [s8 _] (engine/release-reader-lease s7 [:field/dust 3] :lease/shared)
          _ (is (empty? (get-in s8 [:published [:field/dust 3] :leases])))
          _ (is (= #{:lease/shared} (get-in s8 [:published [:field/dust 5] :leases])))
          _ (is (= #{[[:field/dust 5] :lease/shared]}
                   (get-in s8 [:custody :buffers :buf/b :pins])))
          _ (is (not (engine/can-reuse-buffer? s8 :buf/b)))
          ;; Tick 6 proceeds on free :buf/a; :buf/b must NOT be freed early
          [s9 _] (run-cpu-tick s8 6 1.0)
          _ (is (= 6 (:last-tick s9)))
          _ (is (= :readable (get-in s9 [:custody :buffers :buf/b :state])))
          _ (is (not (engine/can-reuse-buffer? s9 :buf/b)))
          ;; Tick 7 backpressures instead of rewriting the still-pinned :buf/b
          [s10 ev-bp] (engine/submit-tick s9 (tick-input 7 1.0))
          _ (is (= :dao.engine/backpressured (:event (first ev-bp))))
          _ (is (= :buffers-pinned (:reason (first ev-bp))))
          _ (is (= 6 (:last-tick s10)))
          ;; Releasing the newer revision's lease frees :buf/b and tick 7 proceeds
          [s11 _] (engine/release-reader-lease s9 [:field/dust 5] :lease/shared)
          _ (is (engine/can-reuse-buffer? s11 :buf/b))
          [s12 _] (run-cpu-tick s11 7 1.0)]
      (is (= 7 (:last-tick s12)))
      (is (= :buf/b (get-in s12 [:custody :active-read]))))))


(deftest r7-regression-definite-refusals-terminate-in-flight-steps
  (testing "Definite refusal and readback-failure outcomes free the write buffer and unwedge the stage"
    (doseq [status [:refused :readback-failed
                    :dao.nao.wgpu/refused :dao.nao.wgpu/execution-failed
                    :dao.nao.wgpu/readback-failed]]
      (let [s0 (:state (engine/open-stage base-stage initial-particles))
            [s1 _] (engine/submit-tick s0 (tick-input 1 1.0))
            pending (:pending-step s1)
            [s2 ev] (engine/apply-result-fact
                      s1 {:tick 1 :field-id :field/dust :generation 1
                          :request-id (:request-id pending)
                          :status status})
            _ (is (= :dao.engine/step-failed (:event (first ev))) (str "status " status))
            _ (is (= :execution-failed (:reason (first ev))))
            _ (is (nil? (:pending-step s2)))
            _ (is (= :free (get-in s2 [:custody :buffers :buf/b :state])))
            _ (is (= 0 (:last-tick s2)))
            _ (is (not (contains? (:published s2) [:field/dust 1])))
            ;; The stage is unwedged: the same tick retries and commits cleanly
            [s3 ev-retry] (run-cpu-tick s2 1 1.0)]
        (is (= 1 (:last-tick s3)))
        (is (= :dao.engine/revision-published (:event (second ev-retry)))))))

  (testing "Namespaced :dao.nao.wgpu/acceptance-unknown quarantines like the bare form"
    (let [s0 (:state (engine/open-stage base-stage initial-particles))
          [s1 _] (engine/submit-tick s0 (tick-input 1 1.0))
          pending (:pending-step s1)
          [s2 ev] (engine/apply-result-fact
                    s1 {:tick 1 :field-id :field/dust :generation 1
                        :request-id (:request-id pending)
                        :acceptance :dao.nao.wgpu/acceptance-unknown})]
      (is (= :dao.engine/buffer-quarantined (:event (first ev))))
      (is (= :halted-quarantine (:status s2)))
      (is (= :quarantined (get-in s2 [:custody :buffers :buf/b :state])))))

  (testing "Namespaced :dao.nao.wgpu/completed is a terminal success"
    (let [s0 (:state (engine/open-stage base-stage initial-particles))
          [s1 _] (engine/submit-tick s0 (tick-input 1 2.5))
          pending (:pending-step s1)
          result (engine/advect-step-cpu initial-particles
                                         {:step [1 120] :drag 0.03 :wind 2.5 :boundary :wrap})
          [s2 ev] (engine/apply-result-fact
                    s1 {:tick 1 :field-id :field/dust :generation 1
                        :request-id (:request-id pending)
                        :status :dao.nao.wgpu/completed
                        :result result})]
      (is (= :dao.engine/revision-published (:event (first ev))))
      (is (= 1 (:last-tick s2)))))

  (testing "Progress facts remain non-terminal and keep the step in flight"
    (doseq [status [:pending :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted
                    :dao.nao.wgpu/readback-ready]]
      (let [s0 (:state (engine/open-stage base-stage initial-particles))
            [s1 _] (engine/submit-tick s0 (tick-input 1 1.0))
            pending (:pending-step s1)
            [s2 ev] (engine/apply-result-fact
                      s1 {:tick 1 :field-id :field/dust :generation 1
                          :request-id (:request-id pending)
                          :status status})]
        (is (= :invalid-completion-status (:reason (first ev))) (str "status " status))
        (is (= s1 s2))
        (is (some? (:pending-step s2)))))))


(deftest r7-regression-reset-marks-needs-restore-until-confirmed
  (testing "Same-epoch reset marks :buf/a :needs-restore; readers cannot claim physical backing"
    (let [s0 (:state (engine/open-stage base-stage initial-particles))
          [s1 _] (run-cpu-tick s0 1 1.0)
          [s2 _] (engine/verify-checkpoint s1 1)
          [s3 ev-reset] (engine/reset-to-checkpoint s2)]
      (is (= :dao.engine/checkpoint-restored (:event (first ev-reset))))
      (is (true? (:needs-restore (first ev-reset))))
      (is (= :needs-restore (get-in s3 [:custody :buffers :buf/a :state])))
      (is (not= :readable (get-in s3 [:custody :buffers :buf/a :state])))
      ;; Leases resolve to retained immutable content, never the stale physical buffer
      (let [[s4 lease] (engine/acquire-reader-lease s3 [:field/dust 1] :lease/restore-check)]
        (is (= :retained-immutable (:backing lease)))
        (is (nil? (:buffer lease)))
        ;; Submitted GPU readers are refused until the restore is confirmed
        (let [[s5 gpu] (engine/register-submitted-reader s4 [:field/dust 1] :gpu/restore-check)]
          (is (= :refused (:status gpu)))
          (is (= :buffer-reused (:reason gpu)))
          ;; confirm-restore clears the obligation; physical backing is claimable again
          (let [[s6 ev-confirm] (engine/confirm-restore s5)]
            (is (= :dao.engine/restore-confirmed (:event (first ev-confirm))))
            (is (= :readable (get-in s6 [:custody :buffers :buf/a :state])))
            (let [[s7 lease-ok] (engine/acquire-reader-lease s6 [:field/dust 1] :lease/after-restore)
                  [s8 gpu-ok] (engine/register-submitted-reader s7 [:field/dust 1] :gpu/after-restore)]
              (is (= :buffer (:backing lease-ok)))
              (is (= :buf/a (:buffer lease-ok)))
              (is (= :ok (:status gpu-ok)))
              ;; Confirming again is refused: no restore is pending
              (let [[s9 ev-again] (engine/confirm-restore s8)]
                (is (= :no-restore-pending (:reason (first ev-again))))
                (is (= s8 s9)))))))))

  (testing "Fenced device recovery also requires explicit restore confirmation"
    (let [vis-stage (assoc base-stage :mode :visual :backend :wgpu)
          s0 (:state (engine/open-stage vis-stage initial-particles {:epoch 1 :wgpu-available? true}))
          [s1 _] (engine/submit-tick s0 (tick-input 1 1.0))
          pending (:pending-step s1)
          [s2 _] (engine/apply-result-fact
                   s1 {:tick (:tick pending) :field-id (:field-id pending)
                       :generation (:generation pending) :request-id (:request-id pending)
                       :acceptance :acceptance-unknown})
          [s3 _] (engine/recover-device s2 2)]
      (is (= :needs-restore (get-in s3 [:custody :buffers :buf/a :state])))
      (let [[s4 _] (engine/confirm-restore s3)]
        (is (= :readable (get-in s4 [:custody :buffers :buf/a :state])))
        (let [[s5 _] (run-cpu-tick s4 1 1.0)]
          (is (= 1 (:last-tick s5)))))))

  (testing "confirm-restore refuses while a step is in flight and on a fresh stage"
    (let [s0 (:state (engine/open-stage base-stage initial-particles))
          [_ ev-fresh] (engine/confirm-restore s0)
          [s1 _] (engine/submit-tick s0 (tick-input 1 1.0))
          [_ ev-inflight] (engine/confirm-restore s1)]
      (is (= :no-restore-pending (:reason (first ev-fresh))))
      (is (= :step-in-flight (:reason (first ev-inflight)))))))


(deftest r7-regression-replay-inputs-must-match-across-generations
  (testing "After a visual generation switch, altered replay inputs are refused before dispatch"
    (let [vis-stage (assoc base-stage :mode :visual :backend :wgpu)
          s0 (:state (engine/open-stage vis-stage initial-particles {:wgpu-available? true}))
          [s1 _] (run-cpu-tick s0 1 1.0)
          [s2 _] (engine/verify-checkpoint s1 1)
          [s3 _] (run-cpu-tick s2 2 1.0)
          retained-digest (get-in s3 [:retained-ticks 2 :digest])
          [s4 _] (engine/switch-backend s3 :cpu {:wgpu-available? true})
          _ (is (= 2 (:generation s4)))
          _ (is (= 1 (:generation (get-in s4 [:retained-ticks 2]))))
          ;; Replaying tick 2 with ALTERED inputs under generation 2 is refused
          [s-bad ev-bad] (engine/submit-tick s4 (tick-input 2 999.0))
          _ (is (= :dao.engine/refused (:event (first ev-bad))))
          _ (is (= :replay-inputs-mismatch (:reason (first ev-bad))))
          _ (is (= {:wind 1.0} (:expected-inputs (first ev-bad))))
          _ (is (= {:wind 999.0} (:observed-inputs (first ev-bad))))
          _ (is (nil? (:pending-step s-bad)))
          _ (is (= s4 s-bad))
          _ (is (= retained-digest (get-in s-bad [:retained-ticks 2 :digest])))
          ;; Replay with authoritative inputs still succeeds under generation 2
          [s-ok ev-ok] (engine/replay-from-checkpoint s4 [(get-in s4 [:retained-ticks 2])])]
      (is (= :running (:status s-ok)))
      (is (= 2 (:last-tick s-ok)))
      (is (= 2 (get-in s-ok [:published [:field/dust 2] :generation])))
      ;; Cross-generation replay rebinds the retained entry under generation 2;
      ;; its :inputs stay authoritative even when the visual digest differs.
      (is (= {:wind 1.0} (get-in s-ok [:retained-ticks 2 :inputs])))
      (is (= 2 (get-in s-ok [:retained-ticks 2 :generation])))
      (is (some #(= :dao.engine/revision-published (:event %)) ev-ok))))

  (testing "Same-generation replay with altered inputs is caught by the digest gate"
    (let [s0 (:state (engine/open-stage base-stage initial-particles))
          [s1 _] (run-cpu-tick s0 1 1.0)
          [s2 _] (engine/verify-checkpoint s1 1)
          [s3 _] (run-cpu-tick s2 2 1.0)
          [s4 ev] (engine/replay-from-checkpoint s3 [(tick-input 2 999.0)])]
      (is (= s3 s4))
      (is (= :dao.engine/step-rejected (:event (first ev))))
      (is (= :replay-digest-mismatch (:reason (first ev))))))

  (testing "Same-generation replay with f32-identical output but altered inputs is refused :replay-inputs-mismatch"
    (let [s0 (:state (engine/open-stage base-stage initial-particles))
          [s1 _] (run-cpu-tick s0 1 1.0)
          [s2 _] (engine/verify-checkpoint s1 1)
          [s3 _] (run-cpu-tick s2 2 1.0)
          retained-inputs (get-in s3 [:retained-ticks 2 :inputs])
          retained-digest (get-in s3 [:retained-ticks 2 :digest])
          ;; 1.000000001 rounds to the same binary32 as 1.0 -> identical output digest,
          ;; so the digest gate alone cannot catch the substituted authoritative input.
          near-inputs {:wind 1.000000001}
          _ (is (not= retained-inputs near-inputs))
          [s4 ev] (engine/replay-from-checkpoint s3 [(assoc (tick-input 2 1.0) :inputs near-inputs)])]
      (is (= s3 s4))
      (is (= :dao.engine/step-rejected (:event (first ev))))
      (is (= :replay-inputs-mismatch (:reason (first ev))))
      (is (= retained-inputs (:expected-inputs (first ev))))
      (is (= near-inputs (:observed-inputs (first ev))))
      ;; Authoritative retained inputs and digest are preserved, never overwritten
      (is (= retained-inputs (get-in s4 [:retained-ticks 2 :inputs])))
      (is (= retained-digest (get-in s4 [:retained-ticks 2 :digest]))))))


(deftest r7-regression-wgpu-dispatch-requires-readable-custody
  (testing "GPU dispatch refuses while the active read buffer is :needs-restore"
    (let [vis-stage (assoc base-stage :mode :visual :backend :wgpu)
          s0 (:state (engine/open-stage vis-stage initial-particles {:epoch 1 :wgpu-available? true}))
          [s1 _] (run-cpu-tick s0 1 1.0)
          [s2 _] (engine/verify-checkpoint s1 1)
          [s3 _] (engine/reset-to-checkpoint s2)]
      (is (= :needs-restore (get-in s3 [:custody :buffers :buf/a :state])))
      ;; :wgpu dispatch is refused until the host confirms the restore
      (let [[s4 ev-ref] (engine/submit-tick s3 (tick-input 2 1.0))]
        (is (= :dao.engine/refused (:event (first ev-ref))))
        (is (= :buffer-needs-restore (:reason (first ev-ref))))
        (is (= :buf/a (:buffer (first ev-ref))))
        (is (= :needs-restore (:buffer-state (first ev-ref))))
        (is (nil? (:pending-step s4)))
        (is (= s3 s4))
        ;; Explicit host confirmation clears the obligation and dispatch proceeds
        (let [[s5 _] (engine/confirm-restore s4)
              [s6 ev-ok] (engine/submit-tick s5 (tick-input 2 1.0))]
          (is (= :readable (get-in s5 [:custody :buffers :buf/a :state])))
          (is (= :dao.engine/step-dispatched (:event (first ev-ok))))
          (is (some? (:pending-step s6)))))))

  (testing "replay-from-checkpoint preserves :needs-restore for :wgpu but :cpu replay works directly"
    (let [vis-stage (assoc base-stage :mode :visual :backend :wgpu)
          s0 (:state (engine/open-stage vis-stage initial-particles {:epoch 1 :wgpu-available? true}))
          [s1 _] (run-cpu-tick s0 1 1.0)
          [s2 _] (engine/verify-checkpoint s1 1)
          [s3 _] (run-cpu-tick s2 2 1.0)
          retained (get-in s3 [:retained-ticks 2])
          ;; :wgpu replay refuses dispatch and never auto-confirms the restore
          [s-wgpu ev-wgpu] (engine/replay-from-checkpoint s3 [retained])]
      (is (= s3 s-wgpu))
      (is (= :buffer-needs-restore (:reason (first ev-wgpu))))
      (is (not-any? #(= :dao.engine/restore-confirmed (:event %)) ev-wgpu))
      (is (not-any? #(= :dao.engine/revision-published (:event %)) ev-wgpu))
      ;; :cpu replay recomputes from checkpoint :values without physical restore
      (let [cpu-stage (assoc base-stage :mode :visual :backend :cpu)
            c0 (:state (engine/open-stage cpu-stage initial-particles {:epoch 1}))
            [c1 _] (run-cpu-tick c0 1 1.0)
            [c2 _] (engine/verify-checkpoint c1 1)
            [c3 _] (run-cpu-tick c2 2 1.0)
            [c4 ev-cpu] (engine/replay-from-checkpoint c3 [(get-in c3 [:retained-ticks 2])])]
        (is (= :running (:status c4)))
        (is (= 2 (:last-tick c4)))
        ;; :cpu replay published from checkpoint content with no physical restore
        (is (= :readable (get-in c4 [:custody :buffers :buf/b :state])))
        (is (not-any? #(= :dao.engine/restore-confirmed (:event %)) ev-cpu))
        (is (some #(= :dao.engine/revision-published (:event %)) ev-cpu)))))

  (testing "switch-backend preserves :needs-restore until explicit confirm-restore"
    (let [vis-stage (assoc base-stage :mode :visual :backend :wgpu)
          s0 (:state (engine/open-stage vis-stage initial-particles {:epoch 1 :wgpu-available? true}))
          [s1 _] (run-cpu-tick s0 1 1.0)
          [s2 _] (engine/verify-checkpoint s1 1)
          [s3 _] (run-cpu-tick s2 2 1.0)
          [s4 ev-sw] (engine/switch-backend s3 :cpu {:wgpu-available? true})]
      (is (= 2 (:generation s4)))
      (is (= :needs-restore (get-in s4 [:custody :buffers :buf/a :state])))
      (is (not-any? #(= :dao.engine/restore-confirmed (:event %)) ev-sw))
      ;; :cpu backend advances directly from checkpoint content without confirmation
      (let [[s5 _] (run-cpu-tick s4 2 1.0)]
        (is (= 2 (:last-tick s5))))
      ;; Switching back to :wgpu requires explicit confirmation before dispatch
      (let [[s6 _] (engine/switch-backend s4 :wgpu {:wgpu-available? true})
            [s7 ev-ref] (engine/submit-tick s6 (tick-input 2 1.0))]
        (is (= :buffer-needs-restore (:reason (first ev-ref))))
        (is (nil? (:pending-step s7)))
        (let [[s8 _] (engine/confirm-restore s7)
              [s9 ev-ok] (engine/submit-tick s8 (tick-input 2 1.0))]
          (is (= :dao.engine/step-dispatched (:event (first ev-ok))))
          (is (some? (:pending-step s9))))))))


(deftest r7-regression-finite-default-history-budgets
  (testing "Ordinary stages are bounded by finite default history budgets"
    (let [s0 (:state (engine/open-stage base-stage initial-particles))]
      (is (= engine/default-history-budget (:max-retained-ticks s0)))
      (is (= engine/default-history-budget (:max-published s0)))
      (is (= 1024 (:max-retained-ticks s0)))
      (is (= 1024 (:max-published s0)))))

  (testing "Explicit budgets override the defaults"
    (let [s0 (:state (engine/open-stage (assoc base-stage :max-retained-ticks 4 :max-published 8)
                                        initial-particles))]
      (is (= 4 (:max-retained-ticks s0)))
      (is (= 8 (:max-published s0)))))

  (testing ":max-published below 2 is refused (tick 0 already occupies one entry)"
    (is (= :invalid-max-published
           (:reason (engine/validate-stage (assoc base-stage :max-published 1)))))
    (is (= :invalid-max-published
           (:reason (engine/validate-stage (assoc base-stage :max-published 0)))))
    (let [res (engine/open-stage (assoc base-stage :max-published 1) initial-particles)]
      (is (= :refused (:status res)))
      (is (= :invalid-max-published (:reason res)))
      (is (nil? (:state res))))
    ;; :max-published 2 admits tick 1 alongside the initial checkpoint
    (let [s0 (:state (engine/open-stage (assoc base-stage :max-published 2) initial-particles))
          [s1 _] (run-cpu-tick s0 1 1.0)]
      (is (= 1 (:last-tick s1)))
      (is (= 2 (count (:published s1)))))))


(deftest r7-regression-history-budget-backpressures-without-skipping
  (testing "Declared history budgets refuse new ticks cleanly while checkpoint verification stalls"
    (let [budget-stage (assoc base-stage :max-retained-ticks 3 :max-published 5)
          s0 (:state (engine/open-stage budget-stage initial-particles))
          [s1 _] (run-cpu-tick s0 1 1.0)
          [s2 _] (run-cpu-tick s1 2 1.0)
          [s3 _] (run-cpu-tick s2 3 1.0)
          _ (is (= 3 (count (:retained-ticks s3))))
          ;; Tick 4 would exceed :max-retained-ticks -> backpressure WITHOUT skipping
          [s4 ev-bp] (engine/submit-tick s3 (tick-input 4 1.0))
          _ (is (= :dao.engine/backpressured (:event (first ev-bp))))
          _ (is (= :history-budget-exhausted (:reason (first ev-bp))))
          _ (is (= :running (:status s4)))
          _ (is (= 3 (:last-tick s4)))
          _ (is (= 4 (:next-expected-tick s4)))
          _ (is (nil? (:pending-step s4)))
          _ (is (= s3 s4))
          ;; Verifying a checkpoint prunes history and the SAME tick 4 then proceeds
          [s5 _] (engine/verify-checkpoint s3 2)
          [s6 _] (run-cpu-tick s5 4 1.0)
          _ (is (= 4 (:last-tick s6)))
          ;; Fill retained back to the budget: {3, 4, 5}
          [s7 _] (run-cpu-tick s6 5 1.0)
          _ (is (= 3 (count (:retained-ticks s7))))
          [s8 ev-bp2] (engine/submit-tick s7 (tick-input 6 1.0))]
      (is (= :history-budget-exhausted (:reason (first ev-bp2))))
      (is (= 5 (:last-tick s8)))
      (is (= 6 (:next-expected-tick s8)))))

  (testing "Replaying retained ticks is never blocked by an exhausted history budget"
    (let [budget-stage (assoc base-stage :max-retained-ticks 2)
          s0 (:state (engine/open-stage budget-stage initial-particles))
          [s1 _] (run-cpu-tick s0 1 1.0)
          [s2 _] (run-cpu-tick s1 2 1.0)
          _ (is (= 2 (count (:retained-ticks s2))))
          [s3 ev-bp] (engine/submit-tick s2 (tick-input 3 1.0))
          _ (is (= :history-budget-exhausted (:reason (first ev-bp))))
          _ (is (= s2 s3))
          ;; Gap halt then replay of the authoritative retained ticks at the budget
          [s4 _] (engine/submit-tick s2 (tick-input 5 1.0))
          _ (is (= :halted-gap (:status s4)))
          retained-seq (mapv #(get-in s4 [:retained-ticks %]) (sort (keys (:retained-ticks s4))))
          [s5 ev-rep] (engine/replay-from-checkpoint s4 retained-seq)]
      (is (= :running (:status s5)))
      (is (= 2 (:last-tick s5)))
      (is (= 2 (count (filter #(= :dao.engine/revision-published (:event %)) ev-rep))))))

  (testing "Invalid history budgets are refused at stage validation"
    (is (= :invalid-max-retained-ticks
           (:reason (engine/validate-stage (assoc base-stage :max-retained-ticks 0)))))
    (is (= :invalid-max-retained-ticks
           (:reason (engine/validate-stage (assoc base-stage :max-retained-ticks -2)))))
    (is (= :invalid-max-published
           (:reason (engine/validate-stage (assoc base-stage :max-published :many)))))
    (is (= :ok (:status (engine/validate-stage
                          (assoc base-stage :max-retained-ticks 4 :max-published 8)))))))


(deftest r7-regression-scheduler-enqueue-validation-and-epoch-fence
  (testing "enqueue rejects non-map entries at admission instead of stalling every later turn"
    (let [s0 (compute/open-scheduler {:epoch 1 :total-budget 4 :compute-reserve 1})]
      (is (thrown? #?(:cljd cljd.core/ExceptionInfo :jolt Exception :clj clojure.lang.ExceptionInfo :cljs js/Error)
            (compute/enqueue s0 :compute :not-a-map)))
      (is (thrown? #?(:cljd cljd.core/ExceptionInfo :jolt Exception :clj clojure.lang.ExceptionInfo :cljs js/Error)
            (compute/enqueue s0 :compute nil)))
      (is (thrown? #?(:cljd cljd.core/ExceptionInfo :jolt Exception :clj clojure.lang.ExceptionInfo :cljs js/Error)
            (compute/enqueue s0 :display [1 2 3])))
      ;; The scheduler is untouched and still serves valid work
      (let [s1 (compute/enqueue s0 :compute {:kind :compute :id :ok})
            [s2 turn] (compute/schedule-turn s1)]
        (is (= 1 (count turn)))
        (is (= :ok (get-in (first turn) [:command :id])))
        (is (empty? (get-in s2 [:queues :compute]))))))

  (testing "enqueue refuses an epoch mismatch instead of silently re-tagging the command"
    (let [s0 (compute/open-scheduler {:epoch 2 :total-budget 4 :compute-reserve 1})]
      (try
        (compute/enqueue s0 :compute {:dao.nao.wgpu/epoch 1 :kind :compute :id :stale})
        (is false "expected an epoch-mismatch refusal")
        (catch #?(:cljd cljd.core/ExceptionInfo :jolt Exception :clj clojure.lang.ExceptionInfo :cljs js/Error) e
          (is (= :epoch-mismatch (:reason (ex-data e))))
          (is (= 2 (:epoch (ex-data e))))
          (is (= 1 (:command-epoch (ex-data e))))))
      ;; Commands without an explicit epoch are stamped by the single writer
      (let [s1 (compute/enqueue s0 :compute {:kind :compute :id :fresh})
            [s2 turn] (compute/schedule-turn s1)]
        (is (= 2 (get-in (first turn) [:command :dao.nao.wgpu/epoch])))
        (is (empty? (get-in s2 [:queues :compute]))))))

  (testing "advance-epoch requires a strictly newer epoch and drops stale queued commands"
    (let [s0 (compute/open-scheduler {:epoch 1 :total-budget 4 :compute-reserve 1})
          s1 (-> s0
                 (compute/enqueue :compute {:kind :compute :id :c0})
                 (compute/enqueue :display {:kind :display :id :d0}))]
      (is (thrown? #?(:cljd cljd.core/ExceptionInfo :jolt Exception :clj clojure.lang.ExceptionInfo :cljs js/Error)
            (compute/advance-epoch s1 1)))
      (is (thrown? #?(:cljd cljd.core/ExceptionInfo :jolt Exception :clj clojure.lang.ExceptionInfo :cljs js/Error)
            (compute/advance-epoch s1 0)))
      (let [s2 (compute/advance-epoch s1 2)]
        (is (= 2 (:epoch s2)))
        (is (empty? (get-in s2 [:queues :compute])))
        (is (empty? (get-in s2 [:queues :display])))
        (let [[s3 turn] (compute/schedule-turn s2)]
          (is (empty? turn))
          ;; Fresh work under the new fence is stamped with the new epoch
          (let [s4 (compute/enqueue s3 :compute {:kind :compute :id :c1})
                [s5 turn2] (compute/schedule-turn s4)]
            (is (= 1 (count turn2)))
            (is (= 2 (get-in (first turn2) [:command :dao.nao.wgpu/epoch])))
            (is (= [1 0] (get-in (first turn2) [:command :dao.nao.wgpu/request])))
            (is (empty? (get-in s5 [:queues :compute])))))))))


(deftest r7-regression-exact-mode-switch-requires-gpu-residency
  (testing "Exact-mode CPU execution does not establish GPU residency for a later WGPU dispatch"
    (let [exact-stage (assoc base-stage :mode :exact :backend :wgpu)
          caps {:epoch 1 :wgpu-available? true :exact-f32-parity? true}
          s0 (:state (engine/open-stage exact-stage initial-particles caps))
          _ (is (= :wgpu (:backend s0)))
          ;; Recover the device into epoch 2: buf/a needs-restore, no GPU residency.
          [s1 _] (engine/recover-device s0 2)
          _ (is (= :needs-restore (get-in s1 [:custody :buffers :buf/a :state])))
          ;; Switch to CPU in exact mode (preserves custody and generation).
          [s2 ev-sw] (engine/switch-backend s1 :cpu caps)
          _ (is (= :cpu (:backend s2)))
          _ (is (some #(= :dao.engine/backend-switched (:event %)) ev-sw))
          ;; Complete one CPU tick WITHOUT physical upload: buf/b is readable but
          ;; carries no GPU residency.
          [s3 _] (run-cpu-tick s2 1 1.0)
          _ (is (= 1 (:last-tick s3)))
          _ (is (= :buf/b (get-in s3 [:custody :active-read])))
          _ (is (= :readable (get-in s3 [:custody :buffers :buf/b :state])))
          _ (is (not (get-in s3 [:custody :buffers :buf/b :gpu-resident?])))
          ;; Switch back to WGPU: the CPU-written buffer is flagged for restore.
          [s4 _] (engine/switch-backend s3 :wgpu caps)
          _ (is (= :wgpu (:backend s4)))
          _ (is (= :needs-restore (get-in s4 [:custody :buffers :buf/b :state])))
          ;; Submit tick 2 is refused until the host physically uploads and confirms.
          [s5 ev-ref] (engine/submit-tick s4 (tick-input 2 1.0))
          _ (is (= :dao.engine/refused (:event (first ev-ref))))
          _ (is (= :buffer-needs-restore (:reason (first ev-ref))))
          _ (is (= :buf/b (:buffer (first ev-ref))))
          _ (is (nil? (:pending-step s5)))
          _ (is (= s4 s5))
          ;; Explicit confirmation establishes residency; dispatch then proceeds.
          [s6 ev-confirm] (engine/confirm-restore s5)
          _ (is (= :dao.engine/restore-confirmed (:event (first ev-confirm))))
          _ (is (= :buf/b (:buffer (first ev-confirm))))
          _ (is (get-in s6 [:custody :buffers :buf/b :gpu-resident?]))
          [s7 ev-ok] (engine/submit-tick s6 (tick-input 2 1.0))]
      (is (= :dao.engine/step-dispatched (:event (first ev-ok))))
      (is (= :buf/b (:read-buffer (first ev-ok))))
      (is (some? (:pending-step s7)))))

  (testing "A GPU-written buffer keeps residency across an exact-mode round trip"
    (let [exact-stage (assoc base-stage :mode :exact :backend :wgpu)
          caps {:epoch 1 :wgpu-available? true :exact-f32-parity? true}
          s0 (:state (engine/open-stage exact-stage initial-particles caps))
          [s1 _] (engine/submit-tick s0 (tick-input 1 1.0))
          p (:pending-step s1)
          gpu1 (engine/advect-step-cpu initial-particles
                                       {:step [1 120] :drag 0.03 :wind 1.0 :boundary :wrap})
          [s2 _] (engine/apply-result-fact
                   s1 {:tick 1 :field-id :field/dust :generation 1
                       :request-id (:request-id p)
                       :status :dao.nao.wgpu/completed :result gpu1})
          _ (is (get-in s2 [:custody :buffers :buf/b :gpu-resident?]))
          ;; Round trip WGPU -> CPU -> WGPU preserves the GPU-written buffer's residency.
          [s3 _] (engine/switch-backend s2 :cpu caps)
          [s4 _] (engine/switch-backend s3 :wgpu caps)
          _ (is (= :readable (get-in s4 [:custody :buffers :buf/b :state])))
          [s5 ev-ok] (engine/submit-tick s4 (tick-input 2 1.0))]
      (is (= :dao.engine/step-dispatched (:event (first ev-ok))))
      (is (some? (:pending-step s5)))))

  (testing "Physical GPU revision stays in step with the device across a same-epoch :wgpu -> :cpu -> :wgpu round trip: the compiled pass executes, never :stale"
    (doseq [cpu-ticks [1 2 3]]
      (testing (str cpu-ticks " CPU tick(s) between the switches")
        (let [exact-stage (assoc base-stage :mode :exact :backend :wgpu)
              caps {:epoch 1 :wgpu-available? true :exact-f32-parity? true}
              s0 (:state (engine/open-stage exact-stage initial-particles caps))
              ;; Epoch 1: the host materializes the program and both field buffers on
              ;; the device, each at [1 0].
              seed (advect-command-batch {:epoch 1 :start-request [1 0] :read-revision [1 0]
                                          :expected-revision [1 0] :next-revision [2 0]
                                          :domain-count 4 :byte-size [32 0]})
              [m1 seed-traces] (mock-execute-commands (mock/open 1) (subvec seed 0 5) {})
              _ (is (= 5 (count (filter #(= :dao.nao.wgpu/completed (:dao.nao.wgpu/event %))
                                        (mapcat :facts (apply concat seed-traces))))))
              _ (is (= [1 0] (mock-buffer-revision m1 :buf/a)))
              _ (is (= [1 0] (mock-buffer-revision m1 :buf/b)))
              ;; CPU execution rewrites custody logically but never touches the device.
              [s1 _] (engine/switch-backend s0 :cpu caps)
              s2 (reduce (fn [s t] (first (run-cpu-tick s t 1.0))) s1 (range 1 (inc cpu-ticks)))
              read-id (get-in s2 [:custody :active-read])
              write-id (if (= :buf/a read-id) :buf/b :buf/a)
              _ (is (= [1 0] (mock-buffer-revision m1 :buf/a)))
              _ (is (= [1 0] (mock-buffer-revision m1 :buf/b)))
              ;; The physical expectation of BOTH buffers is untouched by CPU ticks.
              _ (is (= [1 0] (gpu-revision s2 :buf/a)))
              _ (is (= [1 0] (gpu-revision s2 :buf/b)))
              [s3 _] (engine/switch-backend s2 :wgpu caps)
              _ (is (= :needs-restore (get-in s3 [:custody :buffers read-id :state])))
              ;; The host restores the CPU-written active buffer with one physical patch.
              read-expected (gpu-revision s3 read-id)
              patch (patch-buffer-command {:epoch 1 :request [6 0] :id read-id
                                           :generation (if (= :buf/a read-id) 1 2)
                                           :expected-revision read-expected
                                           :next-revision (word/add read-expected word/one)
                                           :size [32 0]})
              [m2 patch-traces] (mock-execute-commands m1 [patch] {})
              _ (is (empty? (filter #(= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %))
                                    (mapcat :facts (apply concat patch-traces)))))
              _ (is (= [2 0] (mock-buffer-revision m2 read-id)))
              ;; The host patched a buffer it had allocated itself, so it reports
              ;; the revision the restore left on the device.
              [s4 ev-confirm] (engine/confirm-restore
                                s3 {:restored-revision (word/add read-expected word/one)})
              _ (is (= :dao.engine/restore-confirmed (:event (first ev-confirm))))
              _ (is (= [2 0] (:gpu-revision (first ev-confirm))))
              ;; Custody's physical revision now matches the device exactly.
              _ (is (= (mock-buffer-revision m2 read-id) (gpu-revision s4 read-id)))
              _ (is (= (mock-buffer-revision m2 write-id) (gpu-revision s4 write-id)))
              [s5 ev-dispatch] (engine/submit-tick s4 (tick-input (inc cpu-ticks) 1.0))
              _ (is (= :dao.engine/step-dispatched (:event (first ev-dispatch))))
              _ (is (= read-id (:read-buffer (first ev-dispatch))))
              _ (is (= write-id (:write-buffer (first ev-dispatch))))
              ;; Compile the pass from custody's PHYSICAL revisions and execute it
              ;; against the same post-restore mock.
              cpu-ref (engine/advect-step-cpu (engine/current-values s5)
                                              {:step [1 120] :drag 0.03 :wind 1.0 :boundary :wrap})
              read-rev (gpu-revision s5 read-id)
              write-expected (gpu-revision s5 write-id)
              write-next (word/add write-expected word/one)
              pass (advect-command-batch {:epoch 1 :start-request [2 0] :read-revision read-rev
                                          :expected-revision write-expected :next-revision write-next
                                          :read-buffer read-id :write-buffer write-id
                                          :domain-count 4 :byte-size [32 0]})
              rb-req (:dao.nao.wgpu/request (nth pass 6))
              [m3 pass-traces] (mock-execute-commands m2 [(nth pass 5) (nth pass 6)]
                                                      {rb-req {:readback-data (f32-values->readback-b64 cpu-ref)}})
              events (mapcat :facts (apply concat pass-traces))]
          (is (not-any? #(= :stale (:dao.nao.wgpu/reason %)) events))
          (is (empty? (filter #(= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %)) events)))
          (is (some #(= :dao.nao.wgpu/completed (:dao.nao.wgpu/event %)) events))
          (is (= write-next (mock-buffer-revision m3 write-id)))
          (let [pending (:pending-step s5)
                rb-fact (mock-fact pass-traces :dao.nao.wgpu/readback-ready rb-req 1)
                _ (is (some? rb-fact))
                result (some-> rb-fact :dao.nao.wgpu/data readback-b64->f32-values)
                [s6 ev-ok] (engine/apply-result-fact
                             s5 {:tick (:tick pending) :field-id (:field-id pending)
                                 :generation (:generation pending) :request-id (:request-id pending)
                                 :status :dao.nao.wgpu/completed :acceptance :accepted :result result})]
            (is (= :dao.engine/revision-published (:event (first ev-ok))))
            (is (= (inc cpu-ticks) (:last-tick s6)))
            ;; The commit advances the physical revision exactly as the device did.
            (is (= (mock-buffer-revision m3 write-id) (gpu-revision s6 write-id))))))))

  (testing "Compiling the pass from the LOGICAL custody revision after CPU execution is refused :stale (the divergence the physical revision removes)"
    (let [exact-stage (assoc base-stage :mode :exact :backend :wgpu)
          caps {:epoch 1 :wgpu-available? true :exact-f32-parity? true}
          s0 (:state (engine/open-stage exact-stage initial-particles caps))
          seed (advect-command-batch {:epoch 1 :start-request [1 0] :read-revision [1 0]
                                      :expected-revision [1 0] :next-revision [2 0]
                                      :domain-count 4 :byte-size [32 0]})
          [m1 _] (mock-execute-commands (mock/open 1) (subvec seed 0 5) {})
          [s1 _] (engine/switch-backend s0 :cpu caps)
          s2 (reduce (fn [s t] (first (run-cpu-tick s t 1.0))) s1 [1 2])
          _ (is (= [2 0] (get-in s2 [:custody :buffers :buf/a :revision])))
          _ (is (= [2 0] (get-in s2 [:custody :buffers :buf/b :revision])))
          _ (is (= [1 0] (mock-buffer-revision m1 :buf/a)))
          _ (is (= [1 0] (mock-buffer-revision m1 :buf/b)))
          [s3 _] (engine/switch-backend s2 :wgpu caps)
          [m2 _] (mock-execute-commands m1 [(patch-buffer-command {:epoch 1 :request [6 0] :id :buf/a
                                                                   :generation 1
                                                                   :expected-revision [1 0]
                                                                   :next-revision [2 0] :size [32 0]})] {})
          [s4 ev-confirm] (engine/confirm-restore s3)
          _ (is (= :dao.engine/restore-confirmed (:event (first ev-confirm))))
          ;; Default rule for a buffer the engine observed at [1 0]: one patch.
          _ (is (= [2 0] (:gpu-revision (first ev-confirm))))
          [s5 _] (engine/submit-tick s4 (tick-input 3 1.0))
          ;; The pre-R13 host contract compiled from the logical custody :revision.
          a-logical (get-in s5 [:custody :buffers :buf/a :revision])
          b-logical (get-in s5 [:custody :buffers :buf/b :revision])
          stale (advect-command-batch {:epoch 1 :start-request [2 0] :read-revision a-logical
                                       :expected-revision b-logical
                                       :next-revision (word/add b-logical word/one)
                                       :domain-count 4 :byte-size [32 0]})
          [_ stale-traces] (mock-execute-commands m2 [(nth stale 5) (nth stale 6)] {})]
      (is (= [2 0] b-logical))
      (is (= [1 0] (mock-buffer-revision m2 :buf/b)))
      (is (= :stale (:dao.nao.wgpu/reason
                      (mock-fact stale-traces :dao.nao.wgpu/refused
                                 (:dao.nao.wgpu/request (nth stale 5)) 1))))
      ;; A supplied-but-invalid revision — explicit nil, the zero pair, a non-pair —
      ;; is refused and leaves the restore pending. Only OMISSION takes the default
      ;; rule (as s4 above did); an explicit nil must never be read as omission.
      (doseq [bad [nil [0 0] :not-a-revision]]
        (let [[s6 ev-bad] (engine/confirm-restore s3 {:restored-revision bad})]
          (is (= :dao.engine/refused (:event (first ev-bad))))
          (is (= :invalid-restored-revision (:reason (first ev-bad))))
          (is (= s3 s6))
          (is (= :needs-restore (get-in s6 [:custody :buffers :buf/a :state])))))))

  (testing "From a CPU-only open the first :wgpu dispatch compiles against fresh device revisions"
    (let [caps {:epoch 1 :wgpu-available? true :exact-f32-parity? true}
          s0 (:state (engine/open-stage (assoc base-stage :mode :exact :backend :cpu)
                                        initial-particles {:wgpu-available? false}))
          _ (is (= :cpu (:backend s0)))
          [s1 _] (run-cpu-tick s0 1 1.0)
          _ (is (= [2 0] (get-in s1 [:custody :buffers :buf/b :revision])))
          [s2 _] (engine/switch-backend s1 :wgpu caps)
          ;; One CPU tick made :buf/b the CPU-written active buffer; :buf/a is free.
          read-id (get-in s2 [:custody :active-read])
          _ (is (= :buf/b read-id))
          write-id (if (= :buf/a read-id) :buf/b :buf/a)
          _ (is (= :needs-restore (get-in s2 [:custody :buffers read-id :state])))
          ;; Nothing was ever on the device: the host materializes everything fresh,
          ;; and the active buffer's :put at [1 0] IS the restore.
          seed (advect-command-batch {:epoch 1 :start-request [1 0] :read-revision [1 0]
                                      :expected-revision [1 0] :next-revision [2 0]
                                      :domain-count 4 :byte-size [32 0]})
          [m1 _] (mock-execute-commands (mock/open 1) (subvec seed 0 5) {})
          [s3 ev-confirm] (engine/confirm-restore s2)
          _ (is (= :dao.engine/restore-confirmed (:event (first ev-confirm))))
          ;; A buffer never seen on the device is restored AT [1 0]; the
          ;; confirmation adds no revision of its own.
          _ (is (= [1 0] (gpu-revision s3 read-id)))
          _ (is (= [1 0] (mock-buffer-revision m1 read-id)))
          _ (is (= [1 0] (gpu-revision s3 write-id)))
          [s4 ev-dispatch] (engine/submit-tick s3 (tick-input 2 1.0))
          _ (is (= :dao.engine/step-dispatched (:event (first ev-dispatch))))
          _ (is (= read-id (:read-buffer (first ev-dispatch))))
          _ (is (= write-id (:write-buffer (first ev-dispatch))))
          cpu-ref (engine/advect-step-cpu (engine/current-values s4)
                                          {:step [1 120] :drag 0.03 :wind 1.0 :boundary :wrap})
          pass (advect-command-batch {:epoch 1 :start-request [2 0]
                                      :read-revision (gpu-revision s4 read-id)
                                      :expected-revision (gpu-revision s4 write-id)
                                      :next-revision (word/add (gpu-revision s4 write-id) word/one)
                                      :read-buffer read-id :write-buffer write-id
                                      :domain-count 4 :byte-size [32 0]})
          rb-req (:dao.nao.wgpu/request (nth pass 6))
          [m3 pass-traces] (mock-execute-commands m1 [(nth pass 5) (nth pass 6)]
                                                  {rb-req {:readback-data (f32-values->readback-b64 cpu-ref)}})
          events (mapcat :facts (apply concat pass-traces))
          pending (:pending-step s4)
          rb-fact (mock-fact pass-traces :dao.nao.wgpu/readback-ready rb-req 1)
          _ (is (some? rb-fact))
          result (some-> rb-fact :dao.nao.wgpu/data readback-b64->f32-values)]
      (is (not-any? #(= :stale (:dao.nao.wgpu/reason %)) events))
      (is (empty? (filter #(= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %)) events)))
      (is (= [2 0] (mock-buffer-revision m3 write-id)))
      (let [[_ ev-ok] (engine/apply-result-fact
                        s4 {:tick (:tick pending) :field-id (:field-id pending)
                            :generation (:generation pending) :request-id (:request-id pending)
                            :status :dao.nao.wgpu/completed :acceptance :accepted :result result})]
        (is (= :dao.engine/revision-published (:event (first ev-ok))))))))


(deftest r7-regression-parity-rejection-reconciles-physical-revision
  (testing "A successful readback rejected for parity still reconciles the physical revision; mock retry succeeds"
    (let [vis-stage (assoc base-stage :mode :visual :backend :wgpu)
          s0 (:state (engine/open-stage vis-stage initial-particles {:epoch 1 :wgpu-available? true}))
          [s1 _] (engine/submit-tick s0 (tick-input 1 1.0))
          pending (:pending-step s1)
          cpu-ref (engine/advect-step-cpu (engine/current-values s1)
                                          {:step [1 120] :drag 0.03 :wind 1.0 :boundary :wrap})
          ;; The compute pass submits (buf/b physical revision -> [2 0]) and the
          ;; readback succeeds, but the returned bytes fail parity by > 2 ULP.
          bad-values (assoc cpu-ref 0 (engine/bits->f32 (+ 5 (engine/f32-bits (nth cpu-ref 0)))))
          batch (advect-command-batch {:epoch 1 :start-request [1 0]
                                       :read-revision [1 0] :expected-revision [1 0]
                                       :next-revision [2 0] :domain-count 4 :byte-size [32 0]})
          rb-request (:dao.nao.wgpu/request (nth batch 6))
          [m1 traces1] (mock-execute-commands (mock/open 1) batch
                                              {rb-request {:readback-data (f32-values->readback-b64 bad-values)}})
          rb-fact (mock-fact traces1 :dao.nao.wgpu/readback-ready rb-request 1)
          _ (is (some? rb-fact))
          bad-result (readback-b64->f32-values (:dao.nao.wgpu/data rb-fact))
          ;; Engine rejects the completed result for parity violation.
          [s2 ev-rej] (engine/apply-result-fact
                        s1 {:tick (:tick pending) :field-id (:field-id pending)
                            :generation (:generation pending) :request-id (:request-id pending)
                            :status :dao.nao.wgpu/completed :acceptance :accepted
                            :result bad-result})
          _ (is (= :dao.engine/step-rejected (:event (first ev-rej))))
          _ (is (= :parity-violation (:reason (first ev-rej))))
          _ (is (= 0 (:last-tick s2)))
          _ (is (= :free (get-in s2 [:custody :buffers :buf/b :state])))
          ;; Post-submission rejection reconciles the custody revision to [2 0].
          _ (is (= [2 0] (get-in s2 [:custody :buffers :buf/b :revision])))
          ;; Fresh retry against the reconciled revision succeeds without :stale.
          [s3 _] (engine/submit-tick s2 (tick-input 1 1.0))
          retry-pending (:pending-step s3)
          retry-batch (advect-command-batch {:epoch 1 :start-request [8 0]
                                             :read-revision [1 0] :expected-revision [2 0]
                                             :next-revision [3 0] :domain-count 4 :byte-size [32 0]})
          retry-rb-request (:dao.nao.wgpu/request (nth retry-batch 6))
          [m2 traces2] (mock-execute-commands m1 [(nth retry-batch 5) (nth retry-batch 6)]
                                              {retry-rb-request {:readback-data (f32-values->readback-b64 cpu-ref)}})
          events2 (mapcat :facts (apply concat traces2))
          _ (is (not-any? #(= :stale (:dao.nao.wgpu/reason %)) events2))
          _ (is (empty? (filter #(= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %)) events2)))
          _ (is (= 0 (:in-flight (mock/accounting m2))))
          retry-result (readback-b64->f32-values
                         (:dao.nao.wgpu/data (mock-fact traces2 :dao.nao.wgpu/readback-ready retry-rb-request 1)))
          [s4 ev-ok] (engine/apply-result-fact
                       s3 {:tick (:tick retry-pending) :field-id (:field-id retry-pending)
                           :generation (:generation retry-pending) :request-id (:request-id retry-pending)
                           :status :dao.nao.wgpu/completed :acceptance :accepted
                           :result retry-result})]
      (is (= :dao.engine/revision-published (:event (first ev-ok))))
      (is (= 1 (:last-tick s4)))
      (is (= (mapv engine/f32-bits cpu-ref)
             (mapv engine/f32-bits (engine/current-values s4)))))))


(deftest r7-regression-cpu-only-open-grants-no-gpu-access
  (testing "A CPU-only open establishes no GPU residency on tick 0"
    (let [s0 (:state (engine/open-stage base-stage initial-particles {:wgpu-available? false}))
          _ (is (= :cpu (:backend s0)))
          _ (is (not (get-in s0 [:custody :buffers :buf/a :gpu-resident?])))
          ;; A GPU reader on tick 0 is refused with no upload or confirmation.
          [s1 gpu] (engine/register-submitted-reader s0 [:field/dust 0] :gpu/tick0)]
      (is (= :refused (:status gpu)))
      (is (= :buffer-reused (:reason gpu)))
      (is (false? (:observed-gpu-resident? gpu)))
      (is (= s0 s1))
      (is (empty? (get-in s1 [:custody :buffers :buf/a :submitted-readers])))
      ;; A CPU lease on tick 0 is preserved.
      (let [[s2 lease] (engine/acquire-reader-lease s1 [:field/dust 0] :lease/cpu-0)]
        (is (= :ok (:status lease)))
        (is (= :buffer (:backing lease)))
        (is (= :buf/a (:buffer lease)))
        ;; Switching to WGPU (exact parity available) flags the non-resident buf/a;
        ;; dispatch refuses until the host confirms the restore.
        (let [[s3 _] (engine/release-reader-lease s2 [:field/dust 0] :lease/cpu-0)
              caps {:wgpu-available? true :exact-f32-parity? true}
              [s4 _] (engine/switch-backend s3 :wgpu caps)
              _ (is (= :needs-restore (get-in s4 [:custody :buffers :buf/a :state])))
              [s5 ev-ref] (engine/submit-tick s4 (tick-input 1 1.0))
              _ (is (= :dao.engine/refused (:event (first ev-ref))))
              _ (is (= :buffer-needs-restore (:reason (first ev-ref))))
              _ (is (nil? (:pending-step s5)))
              [s6 _] (engine/confirm-restore s5)
              _ (is (get-in s6 [:custody :buffers :buf/a :gpu-resident?]))
              [s7 ev-ok] (engine/submit-tick s6 (tick-input 1 1.0))]
          (is (= :dao.engine/step-dispatched (:event (first ev-ok))))
          (is (some? (:pending-step s7))))))))


(deftest r7-regression-gpu-readers-require-residency
  (testing "A pinned historical CPU-only revision cannot back a GPU reader after an exact switch"
    (let [exact-stage (assoc base-stage :mode :exact :backend :wgpu)
          caps {:epoch 1 :wgpu-available? true :exact-f32-parity? true}
          s0 (:state (engine/open-stage exact-stage initial-particles caps))
          ;; Recover into epoch 2 and switch to CPU.
          [s1 _] (engine/recover-device s0 2)
          [s2 _] (engine/switch-backend s1 :cpu caps)
          ;; CPU tick 1 publishes on buf/b; lease it, then run CPU tick 2 with the
          ;; lease held so buf/b stays pinned and CPU-only (not GPU-resident).
          [s3 _] (run-cpu-tick s2 1 1.0)
          ;; On the :cpu stage the lease legitimately pins buf/b for CPU access.
          [s4 lease1] (engine/acquire-reader-lease s3 [:field/dust 1] :lease/hist-1)
          _ (is (= :buffer (:backing lease1)))
          _ (is (= :buf/b (:buffer lease1)))
          ;; CPU tick 2 with the lease held writes buf/a; pinned buf/b stays at tick 1.
          [s5 _] (run-cpu-tick s4 2 1.0)
          _ (is (= :buf/a (get-in s5 [:custody :active-read])))
          _ (is (= 1 (get-in s5 [:custody :buffers :buf/b :tick])))
          _ (is (not (get-in s5 [:custody :buffers :buf/b :gpu-resident?])))
          ;; Switch back to WGPU and confirm the active restore on buf/a only.
          [s6 _] (engine/switch-backend s5 :wgpu caps)
          [s7 _] (engine/confirm-restore s6)
          _ (is (= :buf/a (get-in s7 [:custody :active-read])))
          _ (is (get-in s7 [:custody :buffers :buf/a :gpu-resident?]))
          _ (is (not (get-in s7 [:custody :buffers :buf/b :gpu-resident?])))
          ;; A GPU reader on the pinned historical revision is refused: buf/b holds
          ;; the right revision but is not GPU-resident. Custody is unchanged.
          [s8 gpu] (engine/register-submitted-reader s7 [:field/dust 1] :gpu/hist-1)]
      (is (= :refused (:status gpu)))
      (is (= :buffer-reused (:reason gpu)))
      (is (= :buf/b (:buffer gpu)))
      (is (false? (:observed-gpu-resident? gpu)))
      (is (= s7 s8))
      (is (empty? (get-in s8 [:custody :buffers :buf/b :submitted-readers])))
      (is (empty? (get-in s8 [:published [:field/dust 1] :submitted-readers])))
      ;; A lease promising GPU backing on the :wgpu stage falls back to immutable
      ;; retained content (buf/b is not resident); CPU access to the values survives.
      (let [[_ lease-cpu] (engine/acquire-reader-lease s8 [:field/dust 1] :lease/cpu-hist)]
        (is (= :ok (:status lease-cpu)))
        (is (= :retained-immutable (:backing lease-cpu)))
        (is (nil? (:buffer lease-cpu)))
        (is (= (get-in s7 [:published [:field/dust 1] :values]) (:values lease-cpu))))))

  (testing "A GPU-resident buffer still backs GPU readers and leases"
    (let [vis-stage (assoc base-stage :mode :visual :backend :wgpu)
          s0 (:state (engine/open-stage vis-stage initial-particles {:epoch 1 :wgpu-available? true}))
          [s1 _] (engine/submit-tick s0 (tick-input 1 1.0))
          p (:pending-step s1)
          gpu1 (engine/advect-step-cpu initial-particles
                                       {:step [1 120] :drag 0.03 :wind 1.0 :boundary :wrap})
          [s2 _] (engine/apply-result-fact
                   s1 {:tick 1 :field-id :field/dust :generation 1
                       :request-id (:request-id p)
                       :status :dao.nao.wgpu/completed :result gpu1})
          [s3 lease] (engine/acquire-reader-lease s2 [:field/dust 1] :lease/gpu-1)
          [_ gpu] (engine/register-submitted-reader s3 [:field/dust 1] :gpu/reader-1)]
      (is (= :buffer (:backing lease)))
      (is (= :buf/b (:buffer lease)))
      (is (true? (:gpu-resident? lease)))
      (is (= :ok (:status gpu)))
      (is (= :buf/b (:buffer gpu))))))


(deftest r7-regression-terminal-failure-tracks-compute-submission
  (testing "Compute validation-failed: pre-submission refusal keeps B at [1 0]; custody-derived retry completes"
    (let [vis-stage (assoc base-stage :mode :visual :backend :wgpu)
          s0 (:state (engine/open-stage vis-stage initial-particles {:epoch 1 :wgpu-available? true}))
          [s1 _] (engine/submit-tick s0 (tick-input 1 1.0))
          pending (:pending-step s1)
          cpu-ref (engine/advect-step-cpu (engine/current-values s1)
                                          {:step [1 120] :drag 0.03 :wind 1.0 :boundary :wrap})
          batch (advect-command-batch {:epoch 1 :start-request [1 0] :read-revision [1 0]
                                       :expected-revision [1 0] :next-revision [2 0]
                                       :domain-count 4 :byte-size [32 0]})
          pass-req (:dao.nao.wgpu/request (nth batch 5))
          [m1 _ terminal] (run-batch-to-failure batch pass-req {:submit :validation-failed})
          _ (is (= :dao.nao.wgpu/refused (:dao.nao.wgpu/event terminal)))
          [s2 ev] (engine/apply-result-fact
                    s1 {:tick (:tick pending) :field-id (:field-id pending)
                        :generation (:generation pending) :request-id (:request-id pending)
                        :status (:dao.nao.wgpu/event terminal)
                        :compute-submitted? false :write-failed? false})
          _ (is (= :dao.engine/step-failed (:event (first ev))))
          _ (is (= [1 0] (get-in s2 [:custody :buffers :buf/b :revision])))
          _ (is (= :free (get-in s2 [:custody :buffers :buf/b :state])))
          [s3 _] (engine/submit-tick s2 (tick-input 1 1.0))
          rp (:pending-step s3)
          b-rev (get-in s3 [:custody :buffers :buf/b :revision])
          retry (advect-command-batch {:epoch 1 :start-request [8 0] :read-revision [1 0]
                                       :expected-revision b-rev :next-revision (word/add b-rev word/one)
                                       :domain-count 4 :byte-size [32 0]})
          rb-req (:dao.nao.wgpu/request (nth retry 6))
          [_ tr2] (mock-execute-commands m1 [(nth retry 5) (nth retry 6)]
                                         {rb-req {:readback-data (f32-values->readback-b64 cpu-ref)}})
          _ (is (not-any? #(= :stale (:dao.nao.wgpu/reason %)) (mapcat :facts (apply concat tr2))))
          result (readback-b64->f32-values
                   (:dao.nao.wgpu/data (mock-fact tr2 :dao.nao.wgpu/readback-ready rb-req 1)))
          [s4 ev-ok] (engine/apply-result-fact
                       s3 {:tick (:tick rp) :field-id (:field-id rp)
                           :generation (:generation rp) :request-id (:request-id rp)
                           :status :dao.nao.wgpu/completed :acceptance :accepted :result result})]
      (is (= :dao.engine/revision-published (:event (first ev-ok))))
      (is (= 1 (:last-tick s4)))))

  (testing "Readback validation-failed: compute already submitted, B advances to [2 0]; retry completes"
    (let [vis-stage (assoc base-stage :mode :visual :backend :wgpu)
          s0 (:state (engine/open-stage vis-stage initial-particles {:epoch 1 :wgpu-available? true}))
          [s1 _] (engine/submit-tick s0 (tick-input 1 1.0))
          pending (:pending-step s1)
          cpu-ref (engine/advect-step-cpu (engine/current-values s1)
                                          {:step [1 120] :drag 0.03 :wind 1.0 :boundary :wrap})
          batch (advect-command-batch {:epoch 1 :start-request [1 0] :read-revision [1 0]
                                       :expected-revision [1 0] :next-revision [2 0]
                                       :domain-count 4 :byte-size [32 0]})
          rb-req (:dao.nao.wgpu/request (nth batch 6))
          [m1 _ terminal] (run-batch-to-failure batch rb-req {:submit :validation-failed})
          _ (is (= :dao.nao.wgpu/refused (:dao.nao.wgpu/event terminal)))
          ;; The readback refused, but the compute pass submitted: correlated evidence
          ;; preserves the advanced revision instead of treating :refused as pre-write.
          [s2 _] (engine/apply-result-fact
                   s1 {:tick (:tick pending) :field-id (:field-id pending)
                       :generation (:generation pending) :request-id (:request-id pending)
                       :status (:dao.nao.wgpu/event terminal)
                       :compute-submitted? true :write-failed? false})
          _ (is (= [2 0] (get-in s2 [:custody :buffers :buf/b :revision])))
          _ (is (= :free (get-in s2 [:custody :buffers :buf/b :state])))
          [s3 _] (engine/submit-tick s2 (tick-input 1 1.0))
          rp (:pending-step s3)
          b-rev (get-in s3 [:custody :buffers :buf/b :revision])
          retry (advect-command-batch {:epoch 1 :start-request [8 0] :read-revision [1 0]
                                       :expected-revision b-rev :next-revision (word/add b-rev word/one)
                                       :domain-count 4 :byte-size [32 0]})
          retry-rb (:dao.nao.wgpu/request (nth retry 6))
          [_ tr2] (mock-execute-commands m1 [(nth retry 5) (nth retry 6)]
                                         {retry-rb {:readback-data (f32-values->readback-b64 cpu-ref)}})
          _ (is (not-any? #(= :stale (:dao.nao.wgpu/reason %)) (mapcat :facts (apply concat tr2))))
          result (readback-b64->f32-values
                   (:dao.nao.wgpu/data (mock-fact tr2 :dao.nao.wgpu/readback-ready retry-rb 1)))
          [s4 ev-ok] (engine/apply-result-fact
                       s3 {:tick (:tick rp) :field-id (:field-id rp)
                           :generation (:generation rp) :request-id (:request-id rp)
                           :status :dao.nao.wgpu/completed :acceptance :accepted :result result})]
      (is (= :dao.engine/revision-published (:event (first ev-ok))))
      (is (= 1 (:last-tick s4)))))

  (testing "Readback reject: execution-failed with valid write keeps B at [2 0]; retry completes"
    (let [vis-stage (assoc base-stage :mode :visual :backend :wgpu)
          s0 (:state (engine/open-stage vis-stage initial-particles {:epoch 1 :wgpu-available? true}))
          [s1 _] (engine/submit-tick s0 (tick-input 1 1.0))
          pending (:pending-step s1)
          cpu-ref (engine/advect-step-cpu (engine/current-values s1)
                                          {:step [1 120] :drag 0.03 :wind 1.0 :boundary :wrap})
          batch (advect-command-batch {:epoch 1 :start-request [1 0] :read-revision [1 0]
                                       :expected-revision [1 0] :next-revision [2 0]
                                       :domain-count 4 :byte-size [32 0]})
          rb-req (:dao.nao.wgpu/request (nth batch 6))
          [m1 _ terminal] (run-batch-to-failure batch rb-req {:submit :reject})
          _ (is (= :dao.nao.wgpu/execution-failed (:dao.nao.wgpu/event terminal)))
          [s2 _] (engine/apply-result-fact
                   s1 {:tick (:tick pending) :field-id (:field-id pending)
                       :generation (:generation pending) :request-id (:request-id pending)
                       :status (:dao.nao.wgpu/event terminal)
                       :compute-submitted? true :write-failed? false})
          _ (is (= [2 0] (get-in s2 [:custody :buffers :buf/b :revision])))
          _ (is (= :free (get-in s2 [:custody :buffers :buf/b :state])))
          [s3 _] (engine/submit-tick s2 (tick-input 1 1.0))
          rp (:pending-step s3)
          b-rev (get-in s3 [:custody :buffers :buf/b :revision])
          retry (advect-command-batch {:epoch 1 :start-request [8 0] :read-revision [1 0]
                                       :expected-revision b-rev :next-revision (word/add b-rev word/one)
                                       :domain-count 4 :byte-size [32 0]})
          retry-rb (:dao.nao.wgpu/request (nth retry 6))
          [_ tr2] (mock-execute-commands m1 [(nth retry 5) (nth retry 6)]
                                         {retry-rb {:readback-data (f32-values->readback-b64 cpu-ref)}})
          _ (is (not-any? #(= :stale (:dao.nao.wgpu/reason %)) (mapcat :facts (apply concat tr2))))
          result (readback-b64->f32-values
                   (:dao.nao.wgpu/data (mock-fact tr2 :dao.nao.wgpu/readback-ready retry-rb 1)))
          [s4 ev-ok] (engine/apply-result-fact
                       s3 {:tick (:tick rp) :field-id (:field-id rp)
                           :generation (:generation rp) :request-id (:request-id rp)
                           :status :dao.nao.wgpu/completed :acceptance :accepted :result result})]
      (is (= :dao.engine/revision-published (:event (first ev-ok))))
      (is (= 1 (:last-tick s4)))))

  (testing "Compute reject: failed write quarantines B out of circulation; epoch-recovery retry completes"
    (let [vis-stage (assoc base-stage :mode :visual :backend :wgpu)
          s0 (:state (engine/open-stage vis-stage initial-particles {:epoch 1 :wgpu-available? true}))
          [s1 _] (engine/submit-tick s0 (tick-input 1 1.0))
          pending (:pending-step s1)
          cpu-ref (engine/advect-step-cpu (engine/current-values s1)
                                          {:step [1 120] :drag 0.03 :wind 1.0 :boundary :wrap})
          batch (advect-command-batch {:epoch 1 :start-request [1 0] :read-revision [1 0]
                                       :expected-revision [1 0] :next-revision [2 0]
                                       :domain-count 4 :byte-size [32 0]})
          pass-req (:dao.nao.wgpu/request (nth batch 5))
          [_ _ terminal] (run-batch-to-failure batch pass-req {:submit :reject})
          _ (is (= :dao.nao.wgpu/execution-failed (:dao.nao.wgpu/event terminal)))
          ;; The compute write failed: the boundary marked B unreadable. The engine
          ;; quarantines B (never frees it for reuse) and halts until epoch recovery.
          [s2 ev] (engine/apply-result-fact
                    s1 {:tick (:tick pending) :field-id (:field-id pending)
                        :generation (:generation pending) :request-id (:request-id pending)
                        :status (:dao.nao.wgpu/event terminal)
                        :compute-submitted? false :write-failed? true})
          _ (is (= :dao.engine/step-failed (:event (first ev))))
          _ (is (true? (:quarantined? (first ev))))
          _ (is (= :quarantined (get-in s2 [:custody :buffers :buf/b :state])))
          _ (is (= :halted-quarantine (:status s2)))
          _ (is (not (engine/can-reuse-buffer? s2 :buf/b)))
          ;; Same-epoch reset cannot bypass the quarantine.
          _ (is (= :quarantine-requires-epoch-recovery
                   (:reason (first (second (engine/reset-to-checkpoint s2))))))
          ;; Epoch recovery replaces custody; confirm the restore, then retry on fresh B.
          [s3 _] (engine/recover-device s2 2)
          [s4 _] (engine/confirm-restore s3)
          [s5 _] (engine/submit-tick s4 (tick-input 1 1.0))
          rp (:pending-step s5)
          _ (is (= :buf/b (:write-buffer rp)))
          b-rev (get-in s5 [:custody :buffers :buf/b :revision])
          retry (advect-command-batch {:epoch 2 :start-request [1 0] :read-revision [1 0]
                                       :expected-revision b-rev :next-revision (word/add b-rev word/one)
                                       :domain-count 4 :byte-size [32 0]})
          rb-req (:dao.nao.wgpu/request (nth retry 6))
          [_ tr2] (mock-execute-commands (mock/open 2) retry
                                         {rb-req {:readback-data (f32-values->readback-b64 cpu-ref)}})
          _ (is (not-any? #(= :stale (:dao.nao.wgpu/reason %)) (mapcat :facts (apply concat tr2))))
          result (readback-b64->f32-values
                   (:dao.nao.wgpu/data (mock-fact tr2 :dao.nao.wgpu/readback-ready rb-req 2)))
          [s6 ev-ok] (engine/apply-result-fact
                       s5 {:tick (:tick rp) :field-id (:field-id rp)
                           :generation (:generation rp) :request-id (:request-id rp)
                           :status :dao.nao.wgpu/completed :acceptance :accepted :result result})]
      (is (= :dao.engine/revision-published (:event (first ev-ok))))
      (is (= 1 (:last-tick s6)))))

  (testing "Omitted evidence: an ambiguous readback refusal quarantines B (no stale retry); recovery completes"
    (let [vis-stage (assoc base-stage :mode :visual :backend :wgpu)
          s0 (:state (engine/open-stage vis-stage initial-particles {:epoch 1 :wgpu-available? true}))
          [s1 _] (engine/submit-tick s0 (tick-input 1 1.0))
          pending (:pending-step s1)
          cpu-ref (engine/advect-step-cpu (engine/current-values s1)
                                          {:step [1 120] :drag 0.03 :wind 1.0 :boundary :wrap})
          batch (advect-command-batch {:epoch 1 :start-request [1 0] :read-revision [1 0]
                                       :expected-revision [1 0] :next-revision [2 0]
                                       :domain-count 4 :byte-size [32 0]})
          rb-req (:dao.nao.wgpu/request (nth batch 6))
          [_ _ terminal] (run-batch-to-failure batch rb-req {:submit :validation-failed})
          _ (is (= :dao.nao.wgpu/refused (:dao.nao.wgpu/event terminal)))
          ;; Forward the terminal event WITHOUT compute evidence: ambiguous -> quarantine,
          ;; never a free with stale custody that a retry would accept.
          [s2 ev] (engine/apply-result-fact
                    s1 {:tick (:tick pending) :field-id (:field-id pending)
                        :generation (:generation pending) :request-id (:request-id pending)
                        :status (:dao.nao.wgpu/event terminal)})
          _ (is (= :dao.engine/step-failed (:event (first ev))))
          _ (is (true? (:quarantined? (first ev))))
          _ (is (= :quarantined (get-in s2 [:custody :buffers :buf/b :state])))
          _ (is (= :halted-quarantine (:status s2)))
          _ (is (= :quarantine-requires-epoch-recovery
                   (:reason (first (second (engine/reset-to-checkpoint s2))))))
          [s3 _] (engine/recover-device s2 2)
          [s4 _] (engine/confirm-restore s3)
          [s5 _] (engine/submit-tick s4 (tick-input 1 1.0))
          rp (:pending-step s5)
          b-rev (get-in s5 [:custody :buffers :buf/b :revision])
          retry (advect-command-batch {:epoch 2 :start-request [1 0] :read-revision [1 0]
                                       :expected-revision b-rev :next-revision (word/add b-rev word/one)
                                       :domain-count 4 :byte-size [32 0]})
          rb2 (:dao.nao.wgpu/request (nth retry 6))
          [_ tr2] (mock-execute-commands (mock/open 2) retry
                                         {rb2 {:readback-data (f32-values->readback-b64 cpu-ref)}})
          _ (is (not-any? #(= :stale (:dao.nao.wgpu/reason %)) (mapcat :facts (apply concat tr2))))
          result (readback-b64->f32-values
                   (:dao.nao.wgpu/data (mock-fact tr2 :dao.nao.wgpu/readback-ready rb2 2)))
          [s6 ev-ok] (engine/apply-result-fact
                       s5 {:tick (:tick rp) :field-id (:field-id rp)
                           :generation (:generation rp) :request-id (:request-id rp)
                           :status :dao.nao.wgpu/completed :acceptance :accepted :result result})]
      (is (= :dao.engine/revision-published (:event (first ev-ok))))
      (is (= 1 (:last-tick s6)))))

  (testing "Partial evidence: only one compute flag still quarantines the ambiguous WGPU failure"
    (let [vis-stage (assoc base-stage :mode :visual :backend :wgpu)
          s0 (:state (engine/open-stage vis-stage initial-particles {:epoch 1 :wgpu-available? true}))
          [s1 _] (engine/submit-tick s0 (tick-input 1 1.0))
          pending (:pending-step s1)
          base {:tick (:tick pending) :field-id (:field-id pending)
                :generation (:generation pending) :request-id (:request-id pending)
                :status :dao.nao.wgpu/execution-failed}
          [s2 ev] (engine/apply-result-fact s1 (assoc base :compute-submitted? true))
          [s3 ev2] (engine/apply-result-fact s1 (assoc base :write-failed? false))]
      (is (true? (:quarantined? (first ev))))
      (is (= :halted-quarantine (:status s2)))
      (is (true? (:quarantined? (first ev2))))
      (is (= :halted-quarantine (:status s3)))))

  (testing "Definite CPU failures stay retryable without compute evidence"
    (let [s0 (:state (engine/open-stage base-stage initial-particles))
          [s1 _] (engine/submit-tick s0 (tick-input 1 1.0))
          pending (:pending-step s1)
          [s2 ev] (engine/apply-result-fact
                    s1 {:tick (:tick pending) :field-id (:field-id pending)
                        :generation (:generation pending) :request-id (:request-id pending)
                        :status :execution-failed})
          _ (is (= :dao.engine/step-failed (:event (first ev))))
          _ (is (nil? (:quarantined? (first ev))))
          _ (is (= :running (:status s2)))
          _ (is (= :free (get-in s2 [:custody :buffers :buf/b :state])))
          [s3 _] (run-cpu-tick s2 1 1.0)]
      (is (= 1 (:last-tick s3))))))


(deftest r7-regression-non-boolean-failure-evidence-quarantines
  ;; Round-5 P1-B. `contains?` accepted a key whose value was nil, and the
  ;; boolean conversions then read nil as a definite negative and any keyword as
  ;; a definite positive, so a host forwarding lookups released B without knowing
  ;; whether compute had submitted or the write had failed. Every row reproduces
  ;; the architect's probe: run the epoch-1 mock through the failing request,
  ;; forward its ACTUAL terminal status under the pending engine correlation, and
  ;; vary the two evidence values.
  (let [vis-stage (assoc base-stage :mode :visual :backend :wgpu)
        s0 (:state (engine/open-stage vis-stage initial-particles
                                      {:epoch 1 :wgpu-available? true}))
        cpu-ref (engine/advect-step-cpu (engine/current-values s0)
                                        {:step [1 120] :drag 0.03 :wind 1.0 :boundary :wrap})
        batch (advect-command-batch {:epoch 1 :start-request [1 0] :read-revision [1 0]
                                     :expected-revision [1 0] :next-revision [2 0]
                                     :domain-count 4 :byte-size [32 0]})
        fail-request {:pass (:dao.nao.wgpu/request (nth batch 5))
                      :readback (:dao.nao.wgpu/request (nth batch 6))}
        resolve-failure
        (fn [state fail-at override evidence]
          (let [pending (:pending-step state)
                [m _ terminal] (run-batch-to-failure batch (fail-request fail-at) override)
                [s' ev] (engine/apply-result-fact
                          state (merge {:tick (:tick pending)
                                        :field-id (:field-id pending)
                                        :generation (:generation pending)
                                        :request-id (:request-id pending)
                                        :status (:dao.nao.wgpu/event terminal)}
                                       evidence))]
            [m terminal s' ev]))
        ;; A fresh retry compiled against B's released custody revision and run
        ;; against the same post-failure mock, as the architect's probe did.
        admitted-retry
        (fn [m state]
          (let [[s' _] (engine/submit-tick state (tick-input 1 1.0))
                b-rev (get-in s' [:custody :buffers :buf/b :revision])
                retry (advect-command-batch {:epoch 1 :start-request [8 0] :read-revision [1 0]
                                             :expected-revision b-rev
                                             :next-revision (word/add b-rev word/one)
                                             :domain-count 4 :byte-size [32 0]})
                rb (:dao.nao.wgpu/request (nth retry 6))
                [_ traces] (mock-execute-commands m [(nth retry 5) (nth retry 6)]
                                                  {rb {:readback-data (f32-values->readback-b64 cpu-ref)}})]
            [s' rb traces]))
        ;; Missing, nil and every other non-boolean value are UNKNOWN evidence.
        ;; The first four rows are the architect's table; the rest widen the
        ;; value types (truthy strings/numbers must not become a confirmed
        ;; submission; a present-but-nil :write-failed? must not release a
        ;; possibly-failed write). The last row proves an explicit boolean true
        ;; still quarantines through the identical path.
        unknown-evidence-rows
        [{:label "readback [7 0] validation-failed, nil/false"
          :fail :readback :override {:submit :validation-failed}
          :terminal :dao.nao.wgpu/refused
          :evidence {:compute-submitted? nil :write-failed? false}}
         {:label "readback [7 0] reject, nil/false"
          :fail :readback :override {:submit :reject}
          :terminal :dao.nao.wgpu/execution-failed
          :evidence {:compute-submitted? nil :write-failed? false}}
         {:label "compute [6 0] reject, false/nil"
          :fail :pass :override {:submit :reject}
          :terminal :dao.nao.wgpu/execution-failed
          :evidence {:compute-submitted? false :write-failed? nil}}
         {:label "compute [6 0] validation-failed, :unknown/false"
          :fail :pass :override {:submit :validation-failed}
          :terminal :dao.nao.wgpu/refused
          :evidence {:compute-submitted? :unknown :write-failed? false}}
         {:label "compute [6 0] validation-failed, \"yes\"/false"
          :fail :pass :override {:submit :validation-failed}
          :terminal :dao.nao.wgpu/refused
          :evidence {:compute-submitted? "yes" :write-failed? false}}
         {:label "compute [6 0] validation-failed, 1/false"
          :fail :pass :override {:submit :validation-failed}
          :terminal :dao.nao.wgpu/refused
          :evidence {:compute-submitted? 1 :write-failed? false}}
         {:label "compute [6 0] reject, nil/nil"
          :fail :pass :override {:submit :reject}
          :terminal :dao.nao.wgpu/execution-failed
          :evidence {:compute-submitted? nil :write-failed? nil}}
         {:label "readback [7 0] reject, true/nil"
          :fail :readback :override {:submit :reject}
          :terminal :dao.nao.wgpu/execution-failed
          :evidence {:compute-submitted? true :write-failed? nil}}
         {:label "compute [6 0] reject, false/\"false\""
          :fail :pass :override {:submit :reject}
          :terminal :dao.nao.wgpu/execution-failed
          :evidence {:compute-submitted? false :write-failed? "false"}}
         {:label "compute [6 0] reject, false/0"
          :fail :pass :override {:submit :reject}
          :terminal :dao.nao.wgpu/execution-failed
          :evidence {:compute-submitted? false :write-failed? 0}}
         {:label "compute [6 0] reject, false/true (explicit failed write)"
          :fail :pass :override {:submit :reject}
          :terminal :dao.nao.wgpu/execution-failed
          :evidence {:compute-submitted? false :write-failed? true}}]]
    (doseq [{:keys [label fail override terminal evidence]} unknown-evidence-rows]
      (testing (str "Unknown evidence quarantines B and admits no same-epoch dispatch: " label)
        (let [[s1 _] (engine/submit-tick s0 (tick-input 1 1.0))
              [_ actual s2 ev] (resolve-failure s1 fail override evidence)
              _ (is (= terminal (:dao.nao.wgpu/event actual)))
              _ (is (= :dao.engine/step-failed (:event (first ev))))
              _ (is (true? (:quarantined? (first ev))))
              _ (is (= :buf/b (:buffer (first ev))))
              _ (is (= :quarantined (get-in s2 [:custody :buffers :buf/b :state])))
              _ (is (= :failed-write (get-in s2 [:custody :buffers :buf/b :quarantine-reason])))
              ;; Unknown evidence never advances custody.
              _ (is (= [1 0] (get-in s2 [:custody :buffers :buf/b :revision])))
              _ (is (= :halted-quarantine (:status s2)))
              _ (is (nil? (:pending-step s2)))
              _ (is (not (engine/can-reuse-buffer? s2 :buf/b)))
              ;; Same-epoch reset cannot bypass the quarantine.
              _ (is (= :quarantine-requires-epoch-recovery
                       (:reason (first (second (engine/reset-to-checkpoint s2))))))
              ;; No same-epoch dispatch: the halted stage refuses the retry with the
              ;; state unchanged, so nothing reaches the boundary on stale custody.
              [s3 ev-retry] (engine/submit-tick s2 (tick-input 1 1.0))]
          (is (= s2 s3))
          (is (nil? (:pending-step s3)))
          (is (= :dao.engine/refused (:event (first ev-retry))))
          (is (= :stage-not-running (:reason (first ev-retry))))
          (is (= :halted-quarantine (:stage-status (first ev-retry))))
          (is (= 0 (:last-tick s3))))))

    (testing "Unknown-evidence quarantine is escapable only through epoch recovery"
      (let [[s1 _] (engine/submit-tick s0 (tick-input 1 1.0))
            [_ _ s2 _] (resolve-failure s1 :readback {:submit :validation-failed}
                                        {:compute-submitted? nil :write-failed? false})
            [s3 _] (engine/recover-device s2 2)
            [s4 _] (engine/confirm-restore s3)
            [s5 _] (engine/submit-tick s4 (tick-input 1 1.0))
            rp (:pending-step s5)
            _ (is (some? rp))
            b-rev (get-in s5 [:custody :buffers :buf/b :revision])
            retry (advect-command-batch {:epoch 2 :start-request [1 0] :read-revision [1 0]
                                         :expected-revision b-rev
                                         :next-revision (word/add b-rev word/one)
                                         :domain-count 4 :byte-size [32 0]})
            rb (:dao.nao.wgpu/request (nth retry 6))
            [_ traces] (mock-execute-commands (mock/open 2) retry
                                              {rb {:readback-data (f32-values->readback-b64 cpu-ref)}})
            events (mapcat :facts (apply concat traces))
            result (readback-b64->f32-values
                     (:dao.nao.wgpu/data (mock-fact traces :dao.nao.wgpu/readback-ready rb 2)))
            [s6 ev-ok] (engine/apply-result-fact
                         s5 {:tick (:tick rp) :field-id (:field-id rp)
                             :generation (:generation rp) :request-id (:request-id rp)
                             :status :dao.nao.wgpu/completed :acceptance :accepted :result result})]
        (is (not-any? #(= :stale (:dao.nao.wgpu/reason %)) events))
        (is (empty? (filter #(= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %)) events)))
        (is (= :dao.engine/revision-published (:event (first ev-ok))))
        (is (= 1 (:last-tick s6)))
        (is (= (mapv engine/f32-bits cpu-ref)
               (mapv engine/f32-bits (engine/current-values s6))))))

    ;; Controls: two explicit booleans still resolve the failure, and the
    ;; admitted retry completes against the post-failure mock without :stale.
    (doseq [{:keys [label fail override evidence b-rev]}
            [{:label "readback [7 0] reject, true/false"
              :fail :readback :override {:submit :reject}
              :evidence {:compute-submitted? true :write-failed? false} :b-rev [2 0]}
             {:label "readback [7 0] validation-failed, true/false"
              :fail :readback :override {:submit :validation-failed}
              :evidence {:compute-submitted? true :write-failed? false} :b-rev [2 0]}
             {:label "compute [6 0] validation-failed, false/false"
              :fail :pass :override {:submit :validation-failed}
              :evidence {:compute-submitted? false :write-failed? false} :b-rev [1 0]}]]
      (testing (str "Explicit boolean evidence resolves B and the retry completes: " label)
        (let [[s1 _] (engine/submit-tick s0 (tick-input 1 1.0))
              [m1 _ s2 ev] (resolve-failure s1 fail override evidence)
              _ (is (= :dao.engine/step-failed (:event (first ev))))
              _ (is (nil? (:quarantined? (first ev))))
              _ (is (= :running (:status s2)))
              _ (is (nil? (:pending-step s2)))
              _ (is (= :free (get-in s2 [:custody :buffers :buf/b :state])))
              _ (is (= b-rev (get-in s2 [:custody :buffers :buf/b :revision])))
              [s3 rb traces] (admitted-retry m1 s2)
              rp (:pending-step s3)
              _ (is (some? rp))
              events (mapcat :facts (apply concat traces))
              _ (is (not-any? #(= :stale (:dao.nao.wgpu/reason %)) events))
              _ (is (empty? (filter #(= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %)) events)))
              result (readback-b64->f32-values
                       (:dao.nao.wgpu/data (mock-fact traces :dao.nao.wgpu/readback-ready rb 1)))
              [s4 ev-ok] (engine/apply-result-fact
                           s3 {:tick (:tick rp) :field-id (:field-id rp)
                               :generation (:generation rp) :request-id (:request-id rp)
                               :status :dao.nao.wgpu/completed :acceptance :accepted :result result})]
          (is (= :dao.engine/revision-published (:event (first ev-ok))))
          (is (= 1 (:last-tick s4)))
          (is (= (mapv engine/f32-bits cpu-ref)
                 (mapv engine/f32-bits (engine/current-values s4)))))))

    ;; A :cpu failure has no physical GPU revision to reconcile: it stays
    ;; retryable with omitted OR non-boolean evidence.
    (doseq [{:keys [label evidence]}
            [{:label "omitted evidence" :evidence {}}
             {:label "nil/false" :evidence {:compute-submitted? nil :write-failed? false}}
             {:label ":unknown/nil" :evidence {:compute-submitted? :unknown :write-failed? nil}}
             {:label "\"yes\"/\"no\"" :evidence {:compute-submitted? "yes" :write-failed? "no"}}]]
      (testing (str "Definite CPU failure stays retryable: " label)
        (let [c0 (:state (engine/open-stage base-stage initial-particles))
              [c1 _] (engine/submit-tick c0 (tick-input 1 1.0))
              pending (:pending-step c1)
              [c2 ev] (engine/apply-result-fact
                        c1 (merge {:tick (:tick pending) :field-id (:field-id pending)
                                   :generation (:generation pending)
                                   :request-id (:request-id pending)
                                   :status :execution-failed}
                                  evidence))
              _ (is (= :dao.engine/step-failed (:event (first ev))))
              _ (is (nil? (:quarantined? (first ev))))
              _ (is (= :running (:status c2)))
              _ (is (= :free (get-in c2 [:custody :buffers :buf/b :state])))
              _ (is (= [1 0] (get-in c2 [:custody :buffers :buf/b :revision])))
              [c3 _] (run-cpu-tick c2 1 1.0)]
          (is (= 1 (:last-tick c3))))))))


(deftest r7-regression-submitted-readers-are-keyed-by-registration
  (testing "A retirement must present a live registration token; an unknown token never unpins a live reader"
    (let [stage (assoc base-stage :mode :exact :backend :wgpu :buffer-budget 2)
          s0 (:state (engine/open-stage stage initial-particles
                                        {:epoch 1 :wgpu-available? true :exact-f32-parity? true}))
          ;; Ticks 1..2 on budget 2: :buf/b holds tick 1 and :buf/a holds tick 2
          ;; (:buf/a also held tick 0 before that).
          s2 (reduce (fn [s t] (first (run-cpu-tick s t 1.0))) s0 [1 2])
          _ (is (= :buf/a (get-in s2 [:custody :active-read])))
          _ (is (= 2 (get-in s2 [:custody :buffers :buf/a :tick])))
          ;; Tick 2's submitted GPU reader pins :buf/a under its registration token.
          [s3 gpu2] (engine/register-submitted-reader s2 [:field/dust 2] :gpu/display)
          token (:registration gpu2)
          _ (is (= :ok (:status gpu2)))
          _ (is (= :buf/a (:buffer gpu2)))
          _ (is (some? token))
          _ (is (= #{token} (get-in s3 [:custody :buffers :buf/a :submitted-readers])))
          _ (is (= {token :gpu/display} (get-in s3 [:published [:field/dust 2] :submitted-readers])))
          ;; Tick 3 lands on :buf/b; the pinned :buf/a is retained, not freed.
          [s4 _] (run-cpu-tick s3 3 1.0)
          _ (is (= :buf/b (get-in s4 [:custody :active-read])))
          _ (is (= :readable (get-in s4 [:custody :buffers :buf/a :state])))
          _ (is (not (engine/can-reuse-buffer? s4 :buf/a)))
          ;; A token naming no live registration must be refused and touch nothing.
          [s5 stale] (engine/retire-submitted-reader s4 [999 0])
          _ (is (= :refused (:status stale)))
          _ (is (= :unknown-registration (:reason stale)))
          _ (is (= s4 s5))
          _ (is (= #{token} (get-in s5 [:custody :buffers :buf/a :submitted-readers])))
          _ (is (not (engine/can-reuse-buffer? s5 :buf/a)))
          ;; Tick 4 cannot reuse the still-pinned :buf/a: backpressured, nothing dispatched.
          [s6 ev-bp] (engine/submit-tick s5 (tick-input 4 1.0))
          _ (is (= :dao.engine/backpressured (:event (first ev-bp))))
          _ (is (= :buffers-pinned (:reason (first ev-bp))))
          _ (is (nil? (:pending-step s6)))
          _ (is (= 3 (:last-tick s6)))
          ;; Retiring by the genuine token frees :buf/a and tick 4 reuses it.
          [s7 ok] (engine/retire-submitted-reader s5 token)
          _ (is (= :ok (:status ok)))
          _ (is (= :buf/a (:buffer ok)))
          _ (is (empty? (get-in s7 [:custody :buffers :buf/a :submitted-readers])))
          _ (is (= {} (get-in s7 [:published [:field/dust 2] :submitted-readers])))
          _ (is (engine/can-reuse-buffer? s7 :buf/a))
          [s8 _] (run-cpu-tick s7 4 1.0)]
      (is (= 4 (:last-tick s8)))
      (is (= :buf/a (get-in s8 [:custody :active-read]))))))


(deftest r7-regression-epoch-recovery-fences-published-gpu-readers
  (testing "GPU readers are epoch-scoped: recovery clears their published registrations while CPU leases survive"
    (let [vis-stage (assoc base-stage :mode :visual :backend :wgpu)
          s0 (:state (engine/open-stage vis-stage initial-particles {:epoch 1 :wgpu-available? true}))
          [s1 gpu] (engine/register-submitted-reader s0 [:field/dust 0] :gpu/old-epoch1)
          old-token (:registration gpu)
          _ (is (= :ok (:status gpu)))
          [s2 lease] (engine/acquire-reader-lease s1 [:field/dust 0] :lease/cpu-0)
          _ (is (= :ok (:status lease)))
          [s3 _] (engine/submit-tick s2 (tick-input 1 1.0))
          p (:pending-step s3)
          [s4 _] (engine/apply-result-fact
                   s3 {:tick 1 :field-id :field/dust :generation 1 :request-id (:request-id p)
                       :status :dao.nao.wgpu/acceptance-unknown})
          _ (is (= :halted-quarantine (:status s4)))
          [s5 _] (engine/recover-device s4 2)
          [s6 _] (engine/confirm-restore s5)
          _ (is (= 2 (get-in s6 [:custody :epoch])))
          ;; The fenced epoch-1 GPU reader is gone from every published entry...
          _ (is (= {} (get-in s6 [:published [:field/dust 0] :submitted-readers])))
          _ (is (every? #(empty? (:submitted-readers %)) (vals (:published s6))))
          ;; ...while the retained immutable CPU lease is intact.
          _ (is (= #{:lease/cpu-0} (get-in s6 [:published [:field/dust 0] :leases])))
          ;; A late retirement of the fenced reader's token is refused and inert.
          [s7 late] (engine/retire-submitted-reader s6 old-token)
          _ (is (= :refused (:status late)))
          _ (is (= :unknown-registration (:reason late)))
          _ (is (= s6 s7))
          ;; Leases legitimately block a same-epoch reset until released.
          _ (is (= :active-readers-present
                   (:reason (first (second (engine/reset-to-checkpoint s6))))))
          [s8 _] (engine/release-reader-lease s6 [:field/dust 0] :lease/cpu-0)
          [_ ev-reset] (engine/reset-to-checkpoint s8)
          _ (is (= :dao.engine/checkpoint-restored (:event (first ev-reset))))
          [s9 ev-switch] (engine/switch-backend s8 :cpu {:epoch 2 :wgpu-available? false})
          _ (is (some #(= :dao.engine/generation-started (:event %)) ev-switch))
          _ (is (= :cpu (:backend s9)))
          ;; With no readers left, checkpoint verification reclaims tick 0.
          [s10 _] (run-cpu-tick s9 1 1.0)
          [s11 ev-verify] (engine/verify-checkpoint s10 1)]
      (is (= :dao.engine/checkpoint-verified (:event (first ev-verify))))
      (is (not (contains? (:published s11) [:field/dust 0])))
      (is (every? #(empty? (:submitted-readers %)) (vals (:published s11)))))))


(deftest r7-regression-device-lost-quarantines-in-flight-step
  (doseq [{:keys [label backend fact]}
          [{:label ":dao.nao.wgpu/lost in :status on :wgpu"
            :backend :wgpu :fact {:status :dao.nao.wgpu/lost}}
           {:label ":lost in :status on :wgpu"
            :backend :wgpu :fact {:status :lost}}
           {:label ":dao.nao.wgpu/lost in :acceptance on :wgpu"
            :backend :wgpu :fact {:status :dao.nao.wgpu/completed :acceptance :dao.nao.wgpu/lost}}
           {:label ":lost in :acceptance on :wgpu"
            :backend :wgpu :fact {:status :completed :acceptance :lost}}
           {:label ":dao.nao.wgpu/lost in :status on :cpu (symmetric with :acceptance-unknown)"
            :backend :cpu :fact {:status :dao.nao.wgpu/lost}}]]
    (testing (str "Device loss halts the stage in quarantine instead of wedging the step: " label)
      (let [s0 (:state (engine/open-stage (assoc base-stage :mode :visual :backend backend)
                                          initial-particles
                                          (if (= :wgpu backend) {:epoch 1 :wgpu-available? true} {})))
            [s1 _] (engine/submit-tick s0 (tick-input 1 1.0))
            pending (:pending-step s1)
            _ (is (some? pending))
            [s2 ev] (engine/apply-result-fact
                      s1 (merge {:tick 1 :field-id :field/dust :generation 1
                                 :request-id (:request-id pending)}
                                fact))
            [s3 ev-retry] (engine/submit-tick s2 (tick-input 1 1.0))
            [s4 _] (engine/recover-device s2 2)
            [s5 _] (engine/confirm-restore s4)
            [_ ev-resumed] (engine/submit-tick s5 (tick-input 1 1.0))]
        (is (= :dao.engine/buffer-quarantined (:event (first ev))))
        (is (= :device-lost (:reason (first ev))))
        (is (= :buf/b (:buffer (first ev))))
        (is (= :quarantined (get-in s2 [:custody :buffers :buf/b :state])))
        (is (= :device-lost (get-in s2 [:custody :buffers :buf/b :quarantine-reason])))
        (is (= :halted-quarantine (:status s2)))
        (is (nil? (:pending-step s2)))
        (is (= 0 (:last-tick s2)))
        ;; No same-epoch dispatch; only epoch recovery resumes the stage.
        (is (= s2 s3))
        (is (= :stage-not-running (:reason (first ev-retry))))
        (is (= :quarantine-requires-epoch-recovery
               (:reason (first (second (engine/reset-to-checkpoint s2))))))
        (is (= :running (:status s4)))
        (is (= :dao.engine/step-dispatched (:event (first ev-resumed)))))))

  (testing "An uncorrelated :lost fact never quarantines the in-flight step"
    (let [s0 (:state (engine/open-stage (assoc base-stage :mode :visual :backend :wgpu)
                                        initial-particles {:epoch 1 :wgpu-available? true}))
          [s1 _] (engine/submit-tick s0 (tick-input 1 1.0))
          [s2 ev] (engine/apply-result-fact
                    s1 {:tick 1 :field-id :field/dust :generation 1
                        :request-id [999 0] :status :dao.nao.wgpu/lost})]
      (is (= :dao.engine/uncorrelated-fact (:event (first ev))))
      (is (= :correlation-mismatch (:reason (first ev))))
      (is (= s1 s2))
      (is (= :running (:status s2)))
      (is (some? (:pending-step s2))))))


(deftest r7-regression-switch-backend-honors-availability-and-quarantine
  (testing "Switching to :wgpu without device availability is refused in :visual mode (state unchanged)"
    (let [s0 (:state (engine/open-stage (assoc base-stage :mode :visual :backend :cpu)
                                        initial-particles {:wgpu-available? false}))
          _ (is (= :cpu (:backend s0)))
          [s1 ev] (engine/switch-backend s0 :wgpu {:wgpu-available? false :exact-f32-parity? true})
          ;; An omitted capability means unavailable, exactly as in open-stage.
          [s2 ev2] (engine/switch-backend s0 :wgpu {})
          [s3 ev3] (engine/switch-backend s0 :wgpu {:wgpu-available? true})]
      (is (= :dao.engine/refused (:event (first ev))))
      (is (= :gpu-unavailable (:reason (first ev))))
      (is (= s0 s1))
      (is (= :gpu-unavailable (:reason (first ev2))))
      (is (= s0 s2))
      ;; Control: with availability declared the visual switch proceeds.
      (is (some #(= :dao.engine/generation-started (:event %)) ev3))
      (is (= :wgpu (:backend s3)))))

  (testing "Switching to :wgpu without device availability is refused in :exact mode; missing parity keeps its own refusal"
    (let [s0 (:state (engine/open-stage (assoc base-stage :mode :exact :backend :cpu)
                                        initial-particles {:wgpu-available? false}))
          _ (is (= :cpu (:backend s0)))
          [s1 ev] (engine/switch-backend s0 :wgpu {:wgpu-available? false :exact-f32-parity? true})
          [s2 ev2] (engine/switch-backend s0 :wgpu {:wgpu-available? true})]
      (is (= :gpu-unavailable (:reason (first ev))))
      (is (= s0 s1))
      (is (= :exact-mode-gpu-unsupported (:reason (first ev2))))
      (is (= s0 s2))))

  (testing ":exact switch-backend refuses while a buffer is quarantined (epoch recovery required)"
    (let [caps {:epoch 1 :wgpu-available? true :exact-f32-parity? true}
          s0 (:state (engine/open-stage (assoc base-stage :mode :exact :backend :wgpu)
                                        initial-particles caps))
          [s1 _] (engine/submit-tick s0 (tick-input 1 1.0))
          p (:pending-step s1)
          [s2 _] (engine/apply-result-fact
                   s1 {:tick 1 :field-id :field/dust :generation 1 :request-id (:request-id p)
                       :status :dao.nao.wgpu/acceptance-unknown})
          _ (is (= :halted-quarantine (:status s2)))
          [s3 ev] (engine/switch-backend s2 :cpu caps)
          [s4 ev2] (engine/switch-backend s2 :wgpu caps)]
      (is (= :dao.engine/refused (:event (first ev))))
      (is (= :quarantine-requires-epoch-recovery (:reason (first ev))))
      ;; Naming the current backend is not a switch: unchanged, never a bypass.
      (is (= :dao.engine/backend-unchanged (:event (first ev2))))
      (is (= s2 s3))
      (is (= s2 s4))
      ;; Epoch recovery is the only exit; the switch then succeeds.
      (let [[s5 _] (engine/recover-device s2 2)
            [s6 ev3] (engine/switch-backend s5 :cpu caps)]
        (is (= :dao.engine/backend-switched (:event (first ev3))))
        (is (= :cpu (:backend s6)))))))


(deftest r7-regression-reader-registration-tokens-are-unique
  (testing "A late retirement from a fenced epoch cannot retire a reader registered on the SAME checkpoint key after recovery"
    (let [stage (assoc base-stage :mode :exact :backend :wgpu :buffer-budget 2)
          caps {:epoch 1 :wgpu-available? true :exact-f32-parity? true}
          s0 (:state (engine/open-stage stage initial-particles caps))
          ;; Epoch 1: :display reads tick 0 on :buf/a; tick 1 lands on :buf/b.
          [s1 r1] (engine/register-submitted-reader s0 [:field/dust 0] :display)
          old-token (:registration r1)
          _ (is (= :ok (:status r1)))
          s2 (first (run-cpu-tick s1 1 1.0))
          ;; Recovery fences the epoch-1 registration; :display re-registers on the
          ;; SAME checkpoint key in epoch 2 and tick 1 is completed again.
          [s3 _] (engine/recover-device s2 2)
          [s4 _] (engine/confirm-restore s3)
          [s5 r2] (engine/register-submitted-reader s4 [:field/dust 0] :display)
          new-token (:registration r2)
          _ (is (= :ok (:status r2)))
          _ (is (not= old-token new-token))
          [s6 _] (run-cpu-tick s5 1 1.0)
          _ (is (= :buf/b (get-in s6 [:custody :active-read])))
          _ (is (= #{new-token} (get-in s6 [:custody :buffers :buf/a :submitted-readers])))
          _ (is (not (engine/can-reuse-buffer? s6 :buf/a)))
          ;; The late epoch-1 completion is refused and changes nothing.
          [s7 late] (engine/retire-submitted-reader s6 old-token)
          _ (is (= :refused (:status late)))
          _ (is (= :unknown-registration (:reason late)))
          _ (is (= s6 s7))
          _ (is (not (engine/can-reuse-buffer? s7 :buf/a)))
          [s8 ev-bp] (engine/submit-tick s7 (tick-input 2 1.0))
          _ (is (= :dao.engine/backpressured (:event (first ev-bp))))
          _ (is (nil? (:pending-step s8)))
          ;; The genuine epoch-2 completion frees :buf/a...
          [s9 ok] (engine/retire-submitted-reader s7 new-token)
          _ (is (= :ok (:status ok)))
          _ (is (= [:field/dust 0] (:revision ok)))
          _ (is (= :display (:reader ok)))
          _ (is (= :buf/a (:buffer ok)))
          _ (is (engine/can-reuse-buffer? s9 :buf/a))
          ;; ...and a duplicate delivery of that token is then refused.
          [s10 dup] (engine/retire-submitted-reader s9 new-token)
          _ (is (= :refused (:status dup)))
          _ (is (= s9 s10))
          [s11 _] (run-cpu-tick s10 2 1.0)]
      (is (= 2 (:last-tick s11)))
      (is (= :buf/a (get-in s11 [:custody :active-read])))))

  (testing "Same-epoch re-registration under one reader-id yields distinct tokens; retiring one leaves the other pinned"
    (let [stage (assoc base-stage :mode :exact :backend :wgpu :buffer-budget 2)
          s0 (:state (engine/open-stage stage initial-particles
                                        {:epoch 1 :wgpu-available? true :exact-f32-parity? true}))
          [s1 a] (engine/register-submitted-reader s0 [:field/dust 0] :display)
          [s2 b] (engine/register-submitted-reader s1 [:field/dust 0] :display)
          ta (:registration a)
          tb (:registration b)]
      (is (= :ok (:status a)))
      (is (= :ok (:status b)))
      (is (not= ta tb))
      (is (= #{ta tb} (get-in s2 [:custody :buffers :buf/a :submitted-readers])))
      (is (= {ta :display tb :display} (get-in s2 [:published [:field/dust 0] :submitted-readers])))
      (let [[s3 one] (engine/retire-submitted-reader s2 ta)]
        (is (= :ok (:status one)))
        (is (= #{tb} (get-in s3 [:custody :buffers :buf/a :submitted-readers])))
        (is (= {tb :display} (get-in s3 [:published [:field/dust 0] :submitted-readers])))
        (is (not (engine/can-reuse-buffer? s3 :buf/a)))
        (let [[unchanged duplicate] (engine/retire-submitted-reader s3 ta)
              _ (is (= :unknown-registration (:reason duplicate)))
              _ (is (= s3 unchanged))
              [advanced _] (run-cpu-tick unchanged 1 1.0)
              _ (is (not (engine/can-reuse-buffer? advanced :buf/a)))
              [s4 two] (engine/retire-submitted-reader advanced tb)]
          (is (= :ok (:status two)))
          (is (= {} (get-in s4 [:published [:field/dust 0] :submitted-readers])))
          (is (engine/can-reuse-buffer? s4 :buf/a)))))))


(deftest r7-regression-republication-preserves-outstanding-leases
  (testing "Identical republication after recovery keeps a surviving CPU lease through prune and release"
    (let [s0 (:state (engine/open-stage base-stage initial-particles))
          [s1 _] (run-cpu-tick s0 1 1.0)
          [s2 lease] (engine/acquire-reader-lease s1 [:field/dust 1] :lease/cpu)
          _ (is (= :ok (:status lease)))
          [s3 _] (engine/recover-device s2 2)
          [s4 _] (engine/confirm-restore s3)
          _ (is (= #{:lease/cpu} (get-in s4 [:published [:field/dust 1] :leases])))
          ;; Recovery reset the cursor to tick 0: the identical tick 1 is re-run.
          [s5 ev] (run-cpu-tick s4 1 1.0)
          _ (is (= :dao.engine/revision-published (:event (second ev))))
          _ (is (= #{:lease/cpu} (get-in s5 [:published [:field/dust 1] :leases])))
          ;; Tick 2 completes; verifying it must NOT prune the leased tick 1...
          [s6 _] (run-cpu-tick s5 2 1.0)
          [s7 ev-v] (engine/verify-checkpoint s6 2)
          _ (is (= :dao.engine/checkpoint-verified (:event (first ev-v))))
          _ (is (contains? (:published s7) [:field/dust 1]))
          ;; ...and the lease still releases against it; only then does a further
          ;; verification reclaim tick 1.
          [s8 rel] (engine/release-reader-lease s7 [:field/dust 1] :lease/cpu)
          [s9 ev-v2] (engine/verify-checkpoint s8 2)]
      (is (= :ok (:status rel)))
      (is (empty? (get-in s8 [:published [:field/dust 1] :leases])))
      (is (= :dao.engine/checkpoint-verified (:event (first ev-v2))))
      (is (not (contains? (:published s9) [:field/dust 1])))))

  (testing "A leased revision is never rebound to content of a different identity"
    (let [s0 (:state (engine/open-stage base-stage initial-particles))
          [s1 _] (run-cpu-tick s0 1 1.0)
          [s2 lease] (engine/acquire-reader-lease s1 [:field/dust 1] :lease/hold)
          _ (is (= :ok (:status lease)))
          ;; Keep checkpoint 0 so recovery really does replay the leased tick.
          [s3 _] (engine/recover-device s2 2)
          [s4 _] (engine/confirm-restore s3)
          _ (is (= 0 (:last-tick s4)))
          held (get-in s4 [:published [:field/dust 1] :values])
          ;; Re-running tick 1 with DIFFERENT inputs would rebind the leased key to
          ;; different content: refused, and the leased entry is untouched.
          [s5 ev] (run-cpu-tick s4 1 2.0)
          _ (is (= :dao.engine/step-rejected (:event (second ev))))
          _ (is (= :revision-in-use (:reason (second ev))))
          _ (is (= 0 (:last-tick s5)))
          _ (is (nil? (:pending-step s5)))
          _ (is (= :running (:status s5)))
          _ (is (= #{:lease/hold} (get-in s5 [:published [:field/dust 1] :leases])))
          _ (is (= held (get-in s5 [:published [:field/dust 1] :values])))
          ;; The stage is not wedged: retry with the authoritative inputs after release.
          [s6 _] (engine/release-reader-lease s5 [:field/dust 1] :lease/hold)
          [s7 ev-ok] (run-cpu-tick s6 1 1.0)]
      (is (= :dao.engine/revision-published (:event (second ev-ok))))
      (is (= 1 (:last-tick s7)))
      (is (empty? (get-in s7 [:published [:field/dust 1] :leases])))))

  (testing "A visual generation change cannot replace a leased digest even with identical inputs"
    (let [stage (assoc base-stage :mode :visual :backend :wgpu)
          opened (:state (engine/open-stage stage initial-particles {:wgpu-available? true}))
          [committed _] (run-cpu-tick opened 1 1.0)
          [switched _] (engine/switch-backend committed :cpu {})
          key [:field/dust 1]
          [leased lease] (engine/acquire-reader-lease switched key :hold)
          [blocked events] (run-cpu-tick leased 1 1.0)
          [released _] (engine/release-reader-lease blocked key :hold)
          [replayed retry] (run-cpu-tick released 1 1.0)]
      (is (= :retained-immutable (:backing lease)))
      (is (= :revision-in-use (:reason (second events))))
      (is (= (get-in leased [:published key]) (get-in blocked [:published key])))
      (is (= :dao.engine/revision-published (:event (second retry))))
      (is (= 2 (get-in replayed [:published key :generation])))
      (is (not= (:digest lease) (get-in replayed [:published key :digest]))))))


(deftest r7-regression-stale-revision-refusal-quarantines
  (doseq [{:keys [label reason-key]}
          [{:label ":reason" :reason-key :reason}
           {:label ":dao.nao.wgpu/reason" :reason-key :dao.nao.wgpu/reason}]]
    (testing (str "A correlated stale refusal quarantines even with definite non-submission evidence (" label ")")
      (let [exact-stage (assoc base-stage :mode :exact :backend :wgpu)
            caps {:epoch 1 :wgpu-available? true :exact-f32-parity? true}
            s0 (:state (engine/open-stage exact-stage initial-particles caps))
            seed (advect-command-batch {:epoch 1 :start-request [1 0] :read-revision [1 0]
                                        :expected-revision [1 0] :next-revision [2 0]
                                        :domain-count 4 :byte-size [32 0]})
            [m1 _] (mock-execute-commands (mock/open 1) (subvec seed 0 5) {})
            [s1 _] (engine/switch-backend s0 :cpu caps)
            [s2 _] (run-cpu-tick s1 1 1.0)
            [s3 _] (engine/switch-backend s2 :wgpu caps)
            _ (is (= :needs-restore (get-in s3 [:custody :buffers :buf/b :state])))
            ;; The device patches :buf/b to [2 0], but the host MISREPORTS [7 0].
            [m2 _] (mock-execute-commands m1 [(patch-buffer-command {:epoch 1 :request [6 0] :id :buf/b
                                                                     :generation 2
                                                                     :expected-revision [1 0]
                                                                     :next-revision [2 0]
                                                                     :size [32 0]})] {})
            _ (is (= [2 0] (mock-buffer-revision m2 :buf/b)))
            [s4 ev-c] (engine/confirm-restore s3 {:restored-revision [7 0]})
            _ (is (= :dao.engine/restore-confirmed (:event (first ev-c))))
            _ (is (= [7 0] (gpu-revision s4 :buf/b)))
            [s5 ev-d] (engine/submit-tick s4 (tick-input 2 1.0))
            pending (:pending-step s5)
            _ (is (= :dao.engine/step-dispatched (:event (first ev-d))))
            ;; The host compiles from custody as told; the boundary refuses the read.
            stale-pass (advect-command-batch {:epoch 1 :start-request [2 0]
                                              :read-revision (gpu-revision s5 :buf/b)
                                              :expected-revision (gpu-revision s5 :buf/a)
                                              :next-revision (word/add (gpu-revision s5 :buf/a) word/one)
                                              :read-buffer :buf/b :write-buffer :buf/a
                                              :domain-count 4 :byte-size [32 0]})
            refusal-req (:dao.nao.wgpu/request (nth stale-pass 5))
            [m3 stale-traces] (mock-execute-commands m2 [(nth stale-pass 5) (nth stale-pass 6)] {})
            refusal (mock-fact stale-traces :dao.nao.wgpu/refused refusal-req 1)
            _ (is (= :stale (:dao.nao.wgpu/reason refusal)))
            _ (is (= [1 0] (mock-buffer-revision m3 :buf/a)))
            fact (assoc (select-keys pending [:tick :field-id :generation :request-id])
                        :status (:dao.nao.wgpu/event refusal)
                        :compute-submitted? false :write-failed? false
                        reason-key (:dao.nao.wgpu/reason refusal))
            [foreign ignored] (engine/apply-result-fact s5 (assoc fact :request-id [999 0]))
            _ (is (= :dao.engine/uncorrelated-fact (:event (first ignored))))
            _ (is (= s5 foreign))
            [s6 ev] (engine/apply-result-fact s5 fact)
            [s7 ev-retry] (engine/submit-tick s6 (tick-input 2 1.0))
            [s8 _] (engine/recover-device s6 2)
            [s9 _] (engine/confirm-restore s8)
            [replayed replay-events] (run-cpu-tick s9 1 1.0)
            _ (is (= :dao.engine/revision-published (:event (second replay-events))))
            [_ ev-resumed] (engine/submit-tick replayed (tick-input 2 1.0))]
        (is (= :dao.engine/buffer-quarantined (:event (first ev))))
        (is (= :stale-revision (:reason (first ev))))
        (is (= :buf/a (:buffer (first ev))))
        (is (= :quarantined (get-in s6 [:custody :buffers :buf/a :state])))
        (is (= :stale-revision (get-in s6 [:custody :buffers :buf/a :quarantine-reason])))
        (is (= :halted-quarantine (:status s6)))
        (is (nil? (:pending-step s6)))
        (is (= 1 (:last-tick s6)))
        ;; No same-epoch dispatch or reset; only epoch recovery resumes the stage.
        (is (= s6 s7))
        (is (= :stage-not-running (:reason (first ev-retry))))
        (is (= :quarantine-requires-epoch-recovery
               (:reason (first (second (engine/reset-to-checkpoint s6))))))
        (is (= :running (:status s8)))
        (is (= :dao.engine/step-dispatched (:event (first ev-resumed)))))))

  (testing "Control: a non-stale refusal with the same flags stays a retryable definite failure"
    (let [vis-stage (assoc base-stage :mode :visual :backend :wgpu)
          s0 (:state (engine/open-stage vis-stage initial-particles {:epoch 1 :wgpu-available? true}))
          [s1 _] (engine/submit-tick s0 (tick-input 1 1.0))
          p (:pending-step s1)
          [s2 ev] (engine/apply-result-fact
                    s1 {:tick 1 :field-id :field/dust :generation 1 :request-id (:request-id p)
                        :status :dao.nao.wgpu/refused :reason :validation
                        :compute-submitted? false :write-failed? false})]
      (is (= :dao.engine/step-failed (:event (first ev))))
      (is (= :running (:status s2)))
      (is (= :free (get-in s2 [:custody :buffers :buf/b :state]))))))


(deftest r7-integration-compile-enqueue-schedule-turn-mock-execution
  (testing "Engine dispatch -> compile -> enqueue -> schedule-turn -> valid? + mock/execute -> correlated readback evidence"
    (let [vis-stage (assoc base-stage :mode :visual :backend :wgpu)
          s0 (:state (engine/open-stage vis-stage initial-particles {:epoch 1 :wgpu-available? true}))
          [s1 ev-disp] (engine/submit-tick s0 (tick-input 1 1.0))
          pending (:pending-step s1)
          _ (is (= :dao.engine/step-dispatched (:event (first ev-disp))))
          _ (is (= :buf/a (:read-buffer pending)))
          _ (is (= :buf/b (:write-buffer pending)))
          ;; Independent CPU reference used only to seed deterministic mock readback
          ;; bytes and to audit the evidence the mock actually returns.
          cpu-ref (engine/advect-step-cpu (engine/current-values s1)
                                          {:step [1 120] :drag 0.03 :wind 1.0 :boundary :wrap})
          readback-b64 (f32-values->readback-b64 cpu-ref)
          ;; Lower the pending step onto the closed command vocabulary
          commands (advect-command-batch {:epoch 1 :start-request [1 0]
                                          :read-revision [1 0] :expected-revision [1 0]
                                          :next-revision [2 0] :domain-count 4 :byte-size [32 0]})
          pass (nth commands 5)
          rb (nth commands 6)
          rb-request (:dao.nao.wgpu/request rb)
          _ (is (every? command/valid? commands))
          _ (is (false? (:dao.nao.wgpu/present? pass)))
          _ (is (= [1 1 1] (get-in pass [:dao.nao.wgpu/steps 0 :ops 0 :dispatch])))
          ;; Enqueue onto the fair scheduler and drain one single-writer turn
          sched (reduce (fn [s cmd] (compute/enqueue s :compute cmd))
                        (compute/open-scheduler {:epoch 1 :total-budget 7 :compute-reserve 1})
                        commands)
          [sched' turn] (compute/schedule-turn sched)
          _ (is (= 7 (count turn)))
          _ (is (every? #(= :compute (:lane %)) turn))
          _ (is (= [[1 0] [2 0] [3 0] [4 0] [5 0] [6 0] [7 0]]
                   (mapv #(get-in % [:command :dao.nao.wgpu/request]) turn)))
          _ (is (every? #(= 1 (get-in % [:command :dao.nao.wgpu/epoch])) turn))
          _ (is (every? command/valid? (map :command turn)))
          _ (is (empty? (get-in sched' [:queues :compute])))
          ;; Execute the emitted commands against the deterministic mock boundary,
          ;; supplying the deterministic readback payload for the readback command.
          [m-final traces] (mock-execute-commands (mock/open 1) (mapv :command turn)
                                                  {rb-request {:readback-data readback-b64}})
          events (mapcat :facts (apply concat traces))
          _ (is (empty? (filter #(= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %)) events)))
          _ (is (some #(= :dao.nao.wgpu/completed (:dao.nao.wgpu/event %)) events))
          _ (is (= 0 (:in-flight (mock/accounting m-final))))
          ;; Consume the readback evidence correlated to the scheduled readback
          ;; request and fencing epoch, not merely any fact of the right event type.
          rb-fact (mock-fact traces :dao.nao.wgpu/readback-ready rb-request 1)
          _ (is (some? rb-fact))
          _ (is (= rb-request (:dao.nao.wgpu/request rb-fact)))
          _ (is (= 1 (:dao.nao.wgpu/epoch rb-fact)))
          ;; Negative correlation: re-stamp every readback-ready fact with a foreign
          ;; request/epoch (the architect's mutation) and prove none is selected.
          mis-correlated
          (mapv (fn [tr]
                  (mapv (fn [out]
                          (update out :facts
                                  (fn [fs]
                                    (mapv (fn [f]
                                            (if (= :dao.nao.wgpu/readback-ready (:dao.nao.wgpu/event f))
                                              (assoc f :dao.nao.wgpu/request [999 0] :dao.nao.wgpu/epoch 999)
                                              f))
                                          fs))))
                        tr))
                traces)
          _ (is (nil? (mock-fact mis-correlated :dao.nao.wgpu/readback-ready rb-request 1)))
          rb-data (:dao.nao.wgpu/data rb-fact)
          _ (is (= readback-b64 rb-data))
          result (readback-b64->f32-values rb-data)
          ;; The decoded evidence must match the independent reference byte-for-byte.
          _ (is (= (mapv engine/f32-bits cpu-ref) (mapv engine/f32-bits result)))
          ;; Feed the mock-derived result back into the engine continuation
          [s2 ev-fact] (engine/apply-result-fact
                         s1 {:tick (:tick pending)
                             :field-id (:field-id pending)
                             :generation (:generation pending)
                             :request-id (:request-id pending)
                             :status :dao.nao.wgpu/completed
                             :acceptance :accepted
                             :result result})]
      (is (= :dao.engine/revision-published (:event (first ev-fact))))
      (is (= 1 (:last-tick s2)))
      (is (= :buf/b (get-in s2 [:custody :active-read])))
      (is (= (mapv engine/f32-bits result)
             (mapv engine/f32-bits (engine/current-values s2))))))

  (testing "Failed readback reconciles the physical buffer revision; a fresh mock retry succeeds without :stale"
    (let [vis-stage (assoc base-stage :mode :visual :backend :wgpu)
          s0 (:state (engine/open-stage vis-stage initial-particles {:epoch 1 :wgpu-available? true}))
          [s1 _] (engine/submit-tick s0 (tick-input 1 1.0))
          pending (:pending-step s1)
          cpu-ref (engine/advect-step-cpu (engine/current-values s1)
                                          {:step [1 120] :drag 0.03 :wind 1.0 :boundary :wrap})
          ;; First attempt: the compute pass submits (advancing buf/b's physical
          ;; revision to [2 0]) but its readback fails post-submission.
          batch (advect-command-batch {:epoch 1 :start-request [1 0]
                                       :read-revision [1 0] :expected-revision [1 0]
                                       :next-revision [2 0] :domain-count 4 :byte-size [32 0]})
          rb-request (:dao.nao.wgpu/request (nth batch 6))
          [m1 traces1] (mock-execute-commands (mock/open 1) batch {rb-request {:submit :reject}})
          ;; The rejected readback command surfaces :dao.nao.wgpu/execution-failed: its
          ;; pending fails before :submitted, so settle-readback retires it on the
          ;; certified prefix and the trailing readback-failed evidence is inert.
          failed-fact (mock-fact traces1 :dao.nao.wgpu/execution-failed rb-request 1)
          _ (is (some? failed-fact))
          _ (is (= rb-request (:dao.nao.wgpu/request failed-fact)))
          _ (is (= 1 (:dao.nao.wgpu/epoch failed-fact)))
          _ (is (empty? (filter #(= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %))
                                (mapcat :facts (apply concat traces1)))))
          ;; Forward the mock's ACTUAL terminal event (the readback's execution-failed)
          ;; with correlated compute evidence: the compute pass submitted (buf/b at
          ;; [2 0]) and its write is valid (the readback command carries no writes), so
          ;; the write buffer is freed AND its custody revision reconciled to [2 0].
          [s2 ev-fail] (engine/apply-result-fact
                         s1 {:tick (:tick pending) :field-id (:field-id pending)
                             :generation (:generation pending) :request-id (:request-id pending)
                             :status (:dao.nao.wgpu/event failed-fact)
                             :compute-submitted? true :write-failed? false})
          _ (is (= :dao.engine/step-failed (:event (first ev-fail))))
          _ (is (= 0 (:last-tick s2)))
          _ (is (nil? (:pending-step s2)))
          _ (is (= :free (get-in s2 [:custody :buffers :buf/b :state])))
          _ (is (= [2 0] (get-in s2 [:custody :buffers :buf/b :revision])))
          ;; Fresh retry: re-submit the same tick and compile against the reconciled
          ;; revision so the boundary sees expected-revision [2 0], not a stale [1 0].
          [s3 _] (engine/submit-tick s2 (tick-input 1 1.0))
          retry-pending (:pending-step s3)
          _ (is (some? retry-pending))
          _ (is (= :buf/b (:write-buffer retry-pending)))
          retry-batch (advect-command-batch {:epoch 1 :start-request [8 0]
                                             :read-revision [1 0] :expected-revision [2 0]
                                             :next-revision [3 0] :domain-count 4 :byte-size [32 0]})
          retry-pass (nth retry-batch 5)
          retry-rb (nth retry-batch 6)
          retry-rb-request (:dao.nao.wgpu/request retry-rb)
          [m2 traces2] (mock-execute-commands m1 [retry-pass retry-rb]
                                              {retry-rb-request {:readback-data (f32-values->readback-b64 cpu-ref)}})
          events2 (mapcat :facts (apply concat traces2))
          _ (is (empty? (filter #(= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %)) events2)))
          _ (is (not-any? #(= :stale (:dao.nao.wgpu/reason %)) events2))
          _ (is (some #(= :dao.nao.wgpu/readback-ready (:dao.nao.wgpu/event %)) events2))
          _ (is (= 0 (:in-flight (mock/accounting m2))))
          retry-result (readback-b64->f32-values
                         (:dao.nao.wgpu/data (mock-fact traces2 :dao.nao.wgpu/readback-ready retry-rb-request 1)))
          [s4 ev-ok] (engine/apply-result-fact
                       s3 {:tick (:tick retry-pending) :field-id (:field-id retry-pending)
                           :generation (:generation retry-pending) :request-id (:request-id retry-pending)
                           :status :dao.nao.wgpu/completed :acceptance :accepted
                           :result retry-result})]
      (is (= :dao.engine/revision-published (:event (first ev-ok))))
      (is (= 1 (:last-tick s4)))
      (is (= (mapv engine/f32-bits cpu-ref)
             (mapv engine/f32-bits (engine/current-values s4)))))))
