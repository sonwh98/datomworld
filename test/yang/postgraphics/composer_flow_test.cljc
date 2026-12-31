(ns yang.postgraphics.composer-flow-test
  (:require
    [clojure.test :refer [deftest is testing]]
    [dao.jing :as jing]
    [dao.nao.wgpu.mock :as mock]
    [dao.nao.wgpu.word :as word]
    [dao.stream.flow :as flow]
    [yang.postgraphics.wgpu.composer :as c]
    [yang.postgraphics.wgpu.composer-flow :as cf]))


(def ^:private surface :main)


(def ^:private clear-pass
  {:kind :render
   :colors [{:target :surface :load :clear :store :store :clear [0 0 0 1]}]
   :ops []})


(def ^:private target
  {:surface surface :generation 7 :epoch 4
   :capabilities :hash/display :coordinate-space-id :space/main})


(def ^:private grant
  (assoc target :token :credit :expires-us [50000 0]))


(def ^:private pose
  {:coordinate-space-id :space/main :pose :head/a :sample-us [6000 0] :valid? true})


(def ^:private device-snap
  {:epoch 4 :last-request [2 0] :surfaces {surface {:slot surface :generation 7}}})


(def ^:private base-tick
  {:tails {:world 71 :observation 20 :surface 3 :artifacts 6 :telemetry 4}
   :frame 1 :anchor-us [0 0] :cutoff-us [0 0] :token :credit
   :expected [:ui :empty] :slots [[:ui :base]]})


(def ^:private wgsl "@compute @workgroup_size(1) fn entry() {}")


(def ^:private phys-program
  {:dao.nao.wgpu/op :dao.nao.wgpu/program :dao.nao.wgpu/id :physics/step
   :dao.nao.wgpu/wgsl wgsl
   :dao.nao.wgpu/digest (jing/blake3 wgsl)
   :dao.nao.wgpu/bindings []
   :dao.nao.wgpu/vertex []})


(def ^:private compute-op
  {:program :physics/step :entry "entry" :bind {} :dispatch [1 1 1]})


(def ^:private phys-pass
  {:dao.nao.wgpu/op :dao.nao.wgpu/pass
   :dao.nao.wgpu/uploads []
   :dao.nao.wgpu/steps [{:kind :compute :ops [compute-op]}]})


(def ^:private other-pass
  "A valid compute pass with another content, so another digest."
  (assoc-in phys-pass [:dao.nao.wgpu/steps 0 :ops] [compute-op compute-op]))


(def ^:private dispatched :dao.nao.wgpu/dispatched)
(def ^:private submitted :dao.nao.wgpu/submitted)
(def ^:private presented :dao.nao.wgpu/presented)
(def ^:private completed :dao.nao.wgpu/completed)
(def ^:private execution-failed :dao.nao.wgpu/execution-failed)


(defn- throws
  "ex-data of the exception `thunk` throws, or nil when it answers normally."
  [thunk]
  (try (thunk)
       nil
       (catch #?(:cljd Object :cljs :default :default Exception) e
         (ex-data e))))


(defn- configured-mock
  [epoch]
  (let [m (mock/open epoch {:surfaces {surface {:backings 2 :milestone :native-present-return}}})]
    (first (mock/execute m {:dao.nao.wgpu/op :dao.nao.wgpu/surface
                            :dao.nao.wgpu/epoch epoch
                            :dao.nao.wgpu/request [1 0]
                            :dao.nao.wgpu/slot surface
                            :dao.nao.wgpu/generation 7
                            :dao.nao.wgpu/action :configure
                            :dao.nao.wgpu/extent [64 64]
                            :dao.nao.wgpu/format :rgba8unorm
                            :dao.nao.wgpu/alpha :opaque
                            :dao.nao.wgpu/transfer :srgb}))))


(defn- mock-host
  "Host seams over one host-owned mock device. Every command and event runs
   against the shared state cell and answers the device value it left behind,
   so the arbiter holds no private copy of the device. `policy` answers the
   mock evidence policy of one command."
  ([m]
   (mock-host m (constantly {})))
  ([m policy]
   (let [cell (atom m)
         lease (cf/device-lease-cell)]
     {:state cell
      :lease lease
      :options {:device (:boundary m)
                :lease lease
                :execute (fn [_ command]
                           (let [[m' trace] (mock/execute @cell command (policy command))]
                             (reset! cell m')
                             [(:boundary m') trace]))
                :event (fn [_ event]
                         (let [[m' output] (mock/event @cell event)]
                           (reset! cell m')
                           [(:boundary m') output]))
                :teardown (fn [device {:keys [scope]}]
                            (if (or (= :device (first scope))
                                    (contains? (:surfaces device) (second scope)))
                              :ok
                              :failed))}})))


(defn- host-arbiter
  ([host]
   (host-arbiter host :arbiter/primary))
  ([host writer-id]
   (cf/open-arbiter (assoc (:options host) :writer-id writer-id))))


(defn- other-writer
  "Append one command through the host, outside any arbiter, under `request`."
  [host command request]
  (let [[m' _] (mock/execute @(:state host) (assoc command :dao.nao.wgpu/epoch 4
                                                   :dao.nao.wgpu/request request))]
    (reset! (:state host) m')))


(defn- physics
  "Submit one physics batch as the arbiter's own writer."
  [arbiter tick commands]
  (cf/submit-physics! arbiter {:writer-id (:writer-id @arbiter)
                               :epoch (:epoch @arbiter)
                               :tick tick
                               :commands commands}))


(defn- drive
  "Publish events, then pump to idle. Returns the pump's answer."
  [session events]
  (cf/pump! (cf/publish-all! session events)))


(defn- seed-ready
  [session]
  (:session (drive session
                   [[:surface 3 target]
                    [:grant 1 grant]
                    [:telemetry 4 grant]
                    [:world 71 {:dao.postgraphics/world :root/menu
                                :dao.postgraphics/profile :profile/menu
                                :frame 71 :at-us [0 0] :roots [] :definitions []}]
                    [:observation 20 {:address :hash/view :dao.postgraphics/world :root/menu}]
                    [:artifacts 6 {:source :root/menu :profile :profile/menu
                                   :capabilities :hash/display :output :hash/set}]
                    [:tracking 82 pose]
                    [:cadence 91 base-tick]])))


(defn- contribution
  [session pos producer]
  [:contribution pos
   {:key (get-in (cf/composer-state session) [:barrier :key]) :producer producer
    :fragments (if (= producer :ui) [{:segment :base :steps [clear-pass]}] [])}])


(defn- roll-surface!
  "Roll the surface to generation 8 on the host device, outside any arbiter."
  [host]
  (other-writer host
                {:dao.nao.wgpu/op :dao.nao.wgpu/surface
                 :dao.nao.wgpu/slot surface
                 :dao.nao.wgpu/generation 7
                 :dao.nao.wgpu/action :detach}
                [2 0])
  (other-writer host
                {:dao.nao.wgpu/op :dao.nao.wgpu/surface
                 :dao.nao.wgpu/slot surface
                 :dao.nao.wgpu/generation 8
                 :dao.nao.wgpu/action :configure
                 :dao.nao.wgpu/extent [64 64]
                 :dao.nao.wgpu/format :rgba8unorm
                 :dao.nao.wgpu/alpha :opaque
                 :dao.nao.wgpu/transfer :srgb}
                [3 0]))


(defn- gap-and-faults
  "The [tag kind] pairs of the gap and fault outputs among `outputs`."
  [outputs]
  (into []
        (comp (filter #(#{:gap :fault} (first %)))
              (map (juxt first (fn [[_ value]] (if (map? value) (:kind value) value)))))
        outputs))


(defn- display-frame
  "Drive display frame n of the seeded fixture up to admission and answer the
   last pump, plus the frame's :selection and authored :plan. Positions sit
   above the fixture's: p = 100 + 10n for grant, cadence, latch and admit,
   p + 1 and p + 2 for the contributions."
  [session n]
  (let [predicted (c/deadline [0 0] n)
        cutoff (if (= 1 n) [0 0] (c/deadline [0 0] (dec n)))
        token (keyword "credit" (str n))
        ;; The tick captures whatever positions the inputs actually sit at
        tails (select-keys (:positions (cf/composer-state session))
                           [:world :observation :surface :artifacts :telemetry])
        tick (assoc base-tick :frame n :cutoff-us cutoff :predicted-us predicted
                    :token token :tails tails)
        p (+ 100 (* 10 n))
        ;; the grant belongs to the composer's current epoch
        credit (assoc grant :epoch (:epoch (cf/composer-state session)) :token token
                      :expires-us (word/add predicted [10000 0]))
        granted (drive session [[:grant p credit]
                                [:cadence p tick]])
        ;; The latch names the tracking port's real high-water mark
        tracking-tail (get-in (cf/composer-state session) [:positions :tracking])
        latched (drive (:session granted)
                       [[:latch p {:now-us (word/sub predicted [2000 0])
                                   :tracking-tail tracking-tail}]])
        sealed (drive (:session latched)
                      [(contribution (:session latched) (inc p) :empty)
                       (contribution (:session latched) (+ 2 p) :ui)])
        admitted (drive (:session sealed) [[:admit p {:now-us (word/sub predicted [1000 0])}]])
        pick (fn [tag outputs] (second (some #(when (= tag (first %)) %) outputs)))]
    (assoc admitted
           :selection (pick :selection (:outputs latched))
           :plan (pick :authored-plan (:outputs admitted)))))


(defn- dispatch-frame
  "Drive display frame n and hand its authored plan to the arbiter. Answers
   the dispatch result with the frame's :plan added."
  [session n]
  (let [{:keys [session selection plan]} (display-frame session n)]
    (assoc (cf/dispatch! session (:attempt-id selection)) :plan plan)))


(defn- frame-on-recovered-epoch
  "Re-seed the surface and the static inputs on the composer current epoch 5,
   which an epoch loss emptied, then drive display frame n."
  [session n]
  (let [{:keys [session]}
        (drive session
               [[:surface 4 (assoc target :epoch 5)]
                [:world 72 {:dao.postgraphics/world :root/menu
                            :dao.postgraphics/profile :profile/menu
                            :frame 72 :at-us [0 0] :roots [] :definitions []}]
                [:observation 21 {:address :hash/view :dao.postgraphics/world :root/menu}]
                [:artifacts 7 {:source :root/menu :profile :profile/menu
                               :capabilities :hash/display :output :hash/set}]
                [:tracking 1 pose]])]
    (dispatch-frame session n)))


(deftest channel-classes-wired-separately
  (testing "§4.2 three channel classes with distinct retention and gap policies"
    (let [s-reconcile (cf/open {:epoch 4 :device-retention :evicting-command-with-reconcile})
          ir (:ir s-reconcile)
          in-by-stream (into {} (map (juxt :stream identity)
                                     (get-in ir [:interpreters :cadence/composer :in])))]
      (doseq [sid (vals cf/snapshot-channels)]
        (is (= :dao.stream/ringbuffer (get-in ir [:streams sid :envelope :dao.stream/type])))
        (is (= :evicting-snapshot (get-in ir [:streams sid :retention])))
        (is (= :adopt (get-in in-by-stream [sid :gap-policy]))))
      (doseq [sid (vals cf/static-channels)]
        (is (= :dao.stream/memory-log (get-in ir [:streams sid :envelope :dao.stream/type])))
        (is (= :complete (get-in ir [:streams sid :retention])))
        (is (= :halt (get-in in-by-stream [sid :gap-policy]))))
      (is (= :dao.stream/ringbuffer
             (get-in ir [:streams cf/device-fact-channel :envelope :dao.stream/type])))
      (is (= :evicting-command-with-reconcile
             (get-in ir [:streams cf/device-fact-channel :retention])))
      (is (= :reconcile (get-in in-by-stream [cf/device-fact-channel :gap-policy])))
      (is (= ::flow/ok (:outcome (cf/close! s-reconcile))))))
  (testing "device channel also supports :complete/:halt"
    (let [s-complete (cf/open {:epoch 4 :device-retention :complete})
          ir (:ir s-complete)
          in-by-stream (into {} (map (juxt :stream identity)
                                     (get-in ir [:interpreters :cadence/composer :in])))]
      (is (= :dao.stream/memory-log
             (get-in ir [:streams cf/device-fact-channel :envelope :dao.stream/type])))
      (is (= :complete (get-in ir [:streams cf/device-fact-channel :retention])))
      (is (= :halt (get-in in-by-stream [cf/device-fact-channel :gap-policy])))
      (is (= ::flow/ok (:outcome (cf/close! s-complete)))))))


(deftest p2-cadence-fixture-set-through-live-flow
  (testing "stalled static stage, idle World, late XR pose, delayed candidate, late fragment, surface rollover"
    (let [session (seed-ready (cf/open {:epoch 4}))
          ;; Frame 1: latch -> late tracking pose -> contributions -> admit
          {:keys [session outputs]}
          (-> session
              (cf/publish! [:latch 1 {:now-us [6333 0] :tracking-tail 82}])
              (cf/pump!))
          [_ sel1] (first outputs)
          ;; Late XR pose arrives after latch; must not alter frame 1 selection
          {:keys [session]}
          (-> session
              (cf/publish! [:tracking 83 (assoc pose :pose :head/late :sample-us [6500 0])])
              (cf/pump!))
          {:keys [session]}
          (-> session
              (cf/publish-all! [(contribution session 1 :empty)
                                (contribution session 2 :ui)])
              (cf/pump!))
          {:keys [session outputs]}
          (-> session
              (cf/publish! [:admit 1 {:now-us [7333 0] :device device-snap}])
              (cf/pump!))
          [tag1 plan1] (first outputs)]
      (is (= :head/a (get-in sel1 [:effective-view :pose])))
      (is (= :closed-plan tag1))
      (is (= sel1 (get-in plan1 [:derivation 1 :selection])))
      ;; Without an arbiter the admission links against the supplied snapshot
      (is (= [4 [3 0] surface 7] (:correlation plan1)))
      ;; Late fragment & delayed geometry candidate after admission are discarded
      (let [{:keys [session outputs]}
            (-> session
                (cf/publish-all! [(contribution session 3 :ui)
                                  [:candidate 1 {:attempt-id [1 0]}]])
                (cf/pump!))]
        (is (= [:discard :discard] (mapv first outputs)))
        ;; Idle World + stalled static stage: World stays at 71, artifacts at 6;
        ;; frame 2 picks up late pose :head/late without blocking on static history.
        (let [{:keys [session outputs]}
              (-> session
                  (cf/publish-all! [[:grant 2 (assoc grant :token :next)]
                                    [:cadence 92 (assoc base-tick :token :next
                                                        :predicted-us [17000 0]
                                                        :cutoff-us [8333 0])]
                                    [:latch 2 {:now-us [15000 0] :tracking-tail 83}]])
                  (cf/pump!))
              [_ sel2] (first outputs)]
          (is (= [2 0] (:attempt-id sel2)))
          (is (= :root/menu (:world-addr sel2)))
          (is (= :head/late (get-in sel2 [:effective-view :pose])))
          ;; Surface rollover invalidates active barrier, tick, and grants
          (let [{:keys [session outputs]}
                (-> session
                    (cf/publish-all! [[:surface 4 (assoc target :generation 8)]
                                      [:admit 2 {:now-us [15500 0] :device device-snap}]])
                    (cf/pump!))]
            (is (nil? (:barrier (cf/composer-state session))))
            (is (empty? (:grants (cf/composer-state session))))
            ;; No closed-plan emitted after surface rollover
            (is (not-any? #(= :closed-plan (first %)) outputs))
            ;; Stalled static stage with new world revision fails closed (no mixed artifacts)
            (let [{:keys [session outputs]}
                  (-> session
                      (cf/publish-all! [[:grant 3 (assoc grant :generation 8 :token :g3)]
                                        [:world 72 {:dao.postgraphics/world :root/uncompiled
                                                    :dao.postgraphics/profile :profile/menu
                                                    :frame 72 :at-us [17000 0] :roots [] :definitions []}]
                                        [:observation 21 {:address :hash/view2
                                                          :dao.postgraphics/world :root/uncompiled}]
                                        [:cadence 93 (assoc base-tick
                                                            :tails {:world 72 :observation 21
                                                                    :surface 4 :artifacts 6 :telemetry 4}
                                                            :token :g3
                                                            :predicted-us [25000 0]
                                                            :cutoff-us [17000 0])]
                                        [:latch 3 {:now-us [22000 0] :tracking-tail 83}]])
                      (cf/pump!))]
              (is (= [[:skipped :selection]] outputs))
              (let [closed (cf/close! session)]
                (is (= ::flow/ok (:outcome closed)))))))))))


(deftest overwritten-tracking-ring-adopts-gap-through-live-flow
  (testing "ringbuffer eviction on :cadence/tracking triggers Flow :evicted diagnostic and composer :adopt"
    (let [session (seed-ready (cf/open {:epoch 4 :snapshot-capacity 4}))
          ;; Burst 6 tracking samples BEFORE stepping, forcing real ringbuffer eviction
          ;; past the stage's cursor (capacity 4 -> oldest samples evicted!).
          burst (for [i (range 1 7)]
                  [:tracking (+ 82 i)
                   (assoc pose :pose (keyword "head" (str "p" i))
                          :sample-us [(+ 6000 (* i 20)) 0])])
          {:keys [session diagnostics]}
          (-> session
              (cf/publish-all! burst)
              (cf/pump!))
          ring-entries (get-in (cf/composer-state session) [:rings :tracking])]
      (is (some #(and (= :evicted (::flow/reason %))
                      (= :cadence/tracking (::flow/stream %)))
                diagnostics))
      ;; The gap is bridged as one counted, retained record: sequence 1 was read,
      ;; 2 and 3 were evicted, 4 is the first retained sample
      (is (= [{:kind :snapshot-gap :port :tracking :stream :cadence/tracking :epoch 4
               :from 2 :to 4}]
             (cf/gap-events session)))
      (is (= {:snapshot-gap 1} (:gap-counts (cf/stage-state session))))
      (is (false? (:frozen? (cf/stage-state session))))
      ;; Stale pre-gap pose :head/a (pos 82) is evicted; adopted poses are post-gap only
      (is (not-any? #(= 82 (first %)) ring-entries))
      (is (= :head/p6 (:pose (second (peek ring-entries)))))
      ;; Latching at the new tail freezes the adopted post-gap pose
      (let [{:keys [session outputs]}
            (-> session
                (cf/publish! [:latch 1 {:now-us [6333 0] :tracking-tail 88}])
                (cf/pump!))
            [tag sel] (first outputs)]
        (is (= :selection tag))
        (is (= :head/p6 (get-in sel [:effective-view :pose])))
        (is (= ::flow/ok (:outcome (cf/close! session))))))))


(deftest negative-telemetry-grant-test
  (testing "telemetry channel never grants leases in live Flow"
    (let [{:keys [session]}
          (-> (cf/open {:epoch 4})
              (cf/publish-all!
                [[:surface 3 target]
                 ;; Grant-shaped payload on :telemetry only (NO :grant event!)
                 [:telemetry 4 grant]
                 [:world 71 {:dao.postgraphics/world :root/menu
                             :dao.postgraphics/profile :profile/menu
                             :frame 71 :at-us [0 0] :roots [] :definitions []}]
                 [:observation 20 {:address :hash/view :dao.postgraphics/world :root/menu}]
                 [:artifacts 6 {:source :root/menu :profile :profile/menu
                                :capabilities :hash/display :output :hash/set}]
                 [:tracking 82 pose]
                 [:cadence 91 base-tick]
                 [:latch 1 {:now-us [6333 0] :tracking-tail 82}]])
              (cf/pump!))]
      (is (empty? (:grants (cf/composer-state session))))
      (is (= [[:skipped :selection]] (cf/outputs session)))
      (is (= ::flow/ok (:outcome (cf/close! session)))))))


(deftest device-fact-gap-freezes-until-a-confirmed-recovery
  (testing "an evicted device fact cursor fences composer and arbiter; recovery shows no false gap"
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          session (seed-ready (cf/open {:epoch 4 :device-capacity 2 :arbiter arb}))
          frame (display-frame session 1)
          attempt (:attempt-id (:selection frame))
          ;; Overflow :local/wgpu-facts (capacity 2) with 4 facts before stepping
          {:keys [session outputs diagnostics]}
          (drive (:session frame)
                 [[:facts 1 {:event :f1}] [:facts 2 {:event :f2}]
                  [:facts 3 {:event :f3}] [:facts 4 {:event :f4}]])]
      (is (some #(and (= :evicted (::flow/reason %))
                      (= cf/device-fact-channel (::flow/stream %))
                      (some? (::flow/pre-gap-cursor %))
                      (some? (::flow/recovery-cursor %)))
                diagnostics))
      (is (= [[:gap :device-gap] [:fault :gap]] (gap-and-faults outputs)))
      (is (= {:device-gap 1} (:gap-counts (cf/stage-state session))))
      ;; The gap fences both sides, and neither lifts for an admission or a submission
      (is (= :device-gap (:freeze-reason (cf/stage-state session))))
      (is (= :device-gap (:freeze-reason @arb)))
      (is (= {:status :refused :reason :frozen-reconcile-required}
             (select-keys (cf/dispatch! session attempt) [:status :reason])))
      (is (= :frozen-reconcile-required
             (:reason (physics arb 1 [phys-pass]))))
      (is (= :frozen-reconcile-required
             (-> session
                 (drive [[:admit 9 {:now-us [7333 0] :device device-snap}]])
                 :session
                 cf/outputs
                 (as-> outputs (some #(when (= :skipped (first %)) (second %)) outputs)))))
      (is (contains? (:pending (cf/composer-state session)) attempt)
          "the admitted attempt waits for reconciliation")
      (is (empty? (cf/submissions arb)))
      ;; A reconciliation that does not advance the epoch is refused
      (is (= :stale-epoch (:reason (cf/reconcile! arb {:epoch 4 :device (:device @arb)}))))
      (is (= :stale-epoch
             (:reason (throws #(cf/reconcile-session! session {:epoch 4 :device (:device @arb)})))))
      (is (true? (:frozen? (cf/stage-state session))))
      (let [m5 (configured-mock 5)
            _ (reset! (:state host) m5)
            recovered (cf/reconcile-session! session {:epoch 5 :device (:boundary m5)})
            session (:session recovered)
            stage (cf/stage-state session)]
        (is (= {:status :ok :epoch 5 :frozen? false} (:arbiter-result recovered)))
        (is (= false (:frozen? stage) (:frozen? @arb)))
        (is (= 5 (:epoch (cf/composer-state session)) (:epoch @arb)))
        (is (empty? (:pending (cf/composer-state session))))
        (is (= {:device-gap 1} (:gap-counts stage)))
        ;; Publication counters restarted with the stage's :seen-seq: no false gap follows
        (let [after (drive session [[:facts 1 {:event :after-1}]
                                    [:facts 2 {:event :after-2}]
                                    [:tracking 1 pose]])
              session (:session after)
              frame (frame-on-recovered-epoch session 2)]
          (is (= [[:facts {:event :after-1}] [:facts {:event :after-2}]] (:outputs after)))
          (is (false? (:frozen? (cf/stage-state session))))
          (is (= {:device-gap 1} (:gap-counts (cf/stage-state session))))
          (is (nil? (:fault (cf/composer-state session))))
          ;; The recovered epoch carries a full frame end to end
          (is (= :ok (:status frame) (:outcome frame)))
          (is (= 5 (get-in frame [:receipt :epoch])))
          (is (= [1 0] (:attempt-id frame)))
          (is (= [dispatched submitted presented completed] (:events (:receipt frame))))
          (is (= ::flow/ok (:outcome (cf/close! (:session frame))))))))))


(deftest single-writer-arbiter-shared-by-display-and-physics
  (testing "one arbiter serializes display and physics onto one monotonic request stream"
    (let [host (mock-host (configured-mock 4))
          arb (cf/open-arbiter (assoc (:options host) :writer-id :arbiter/primary
                                      :stream-identity :local/wgpu-cmds))]
      (is (= :ok (:status (cf/claim-writer! arb :arbiter/primary nil))))
      (is (= :aliased-writer (:reason (cf/claim-writer! arb :arbiter/rogue :local/wgpu-cmds))))
      (is (= :competing-writer
             (:reason (cf/submit-display! arb {:writer-id :arbiter/rogue :epoch 4
                                               :attempt-id [1 0] :plan {:commands []}}))))
      (is (= :competing-writer
             (:reason (cf/submit-physics! arb {:writer-id :arbiter/rogue :epoch 4
                                               :tick 1 :commands [phys-program]}))))
      (let [session (seed-ready (cf/open {:epoch 4 :arbiter arb}))
            frame (display-frame session 1)
            attempt (:attempt-id (:selection frame))
            ;; Physics tick 1 runs first and takes requests [2 0] and [3 0]
            p1 (physics arb 1 [phys-program phys-pass])
            ;; Only then is the attempt numbered: its pass takes request [4 0]
            d1 (cf/dispatch! (:session frame) attempt)
            duplicate (cf/submit-display! arb {:writer-id :arbiter/primary :epoch 4
                                               :attempt-id attempt :plan (:plan d1)})
            settled (cf/dispatch! (:session d1) attempt)
            p2 (physics arb 2 [phys-pass])
            receipts (cf/submissions arb)
            display (first (filter #(= :display (:kind %)) receipts))]
        ;; The admission handed over an unnumbered plan
        (is (= :authored-plan (first (first (:outputs frame)))))
        (is (nil? (:commands (:plan frame))))
        (is (= attempt (get-in (:plan frame) [:selection :attempt-id])))
        (is (= :ok (:status p1)))
        (is (= :ok (:status d1)))
        (is (= :ok (:outcome d1)))
        (is (= :duplicate-attempt (:reason duplicate)))
        (is (= :no-pending-attempt (:reason settled)))
        (is (= :ok (:status p2)))
        ;; Exactly one submission for the attempt; every request ID appears once
        (is (= [attempt] (map :attempt-id (cf/attempts arb))))
        (is (= 1 (get-in @arb [:counts :display])))
        (is (= [dispatched submitted presented completed] (:events display)))
        (is (= :ok (:result display)))
        (is (= [[2 0] [3 0]] (:requests (first receipts))))
        (is (= [[4 0]] (:requests display)))
        (is (= [[5 0]] (:requests (peek receipts))))
        (is (= [[2 0] [3 0] [4 0] [5 0]] (mapcat :requests receipts)))
        ;; The attempt settled on the correlation the arbiter assigned after physics
        (is (= [4 [4 0] surface 7] (:correlation display)))
        (is (= (:correlation display) (:correlation (:plan d1))))
        (is (= [[[4 [4 0] surface 7] :ok]]
               (mapv (juxt (comp :correlation second) (comp :result second))
                     (filter #(= :settled (first %)) (:outputs d1)))))
        (is (empty? (:pending (cf/composer-state (:session d1)))))
        (is (= ::flow/ok (:outcome (cf/close! (:session d1))))))
      (is (:closed? @arb))
      (is (= :closed (:reason (physics arb 3 [phys-pass])))))))


(deftest device-execution-runs-outside-the-committed-transition
  (testing "reserve, execute outside the atom, then commit"
    (let [host (mock-host (configured-mock 4))
          holder (atom nil)
          observed (atom [])
          base (:execute (:options host))
          arb (cf/open-arbiter (-> (:options host)
                                   (assoc :writer-id :arbiter/primary)
                                   (assoc :execute
                                          (fn [device command]
                                            ;; holder carries the arbiter atom itself
                                            (let [live @holder]
                                              (swap! observed
                                                     conj
                                                     {:request (:dao.nao.wgpu/request command)
                                                      :in-flight (:in-flight @live)
                                                      :recorded (count (:items (:submissions @live)))
                                                      :reentrant (select-keys (physics live 9 [phys-program])
                                                                              [:status :reason :retry?])})
                                              (base device command))))))
          _ (reset! holder arb)
          result (physics arb 1 [phys-program phys-pass])
          seen @observed]
      (is (= :ok (:status result)))
      ;; Each command ran exactly once, while the slot was reserved and before
      ;; anything was recorded
      (is (= [[2 0] [3 0]] (mapv :request seen)))
      (is (= [{:kind :physics :epoch 4 :tick 1 :id 1}] (distinct (mapv :in-flight seen))))
      (is (= [0 0] (mapv :recorded seen)))
      ;; A submission that finds the slot held executes nothing and may retry
      (is (= [{:status :refused :reason :busy :retry? true}]
             (distinct (mapv :reentrant seen))))
      (is (= 2 (count @observed)))
      ;; The settlement landed once, afterwards
      (is (nil? (:in-flight @arb)))
      (is (= 1 (count (cf/submissions arb))))
      (is (= 1 (get-in @arb [:counts :physics])))
      (is (empty? (cf/rejected arb)))
      (is (false? (:frozen? @arb)))
      (is (= [[2 0] [3 0]] (:requests (first (cf/submissions arb))))))))


(deftest concurrent-submissions-execute-each-command-once
  "Only the JVM runs threads: on a single-threaded host the slot can never be
   contended, and the re-entrant case is covered above."
  #?(:cljd nil
     :jolt nil
     :clj
     (let [host (mock-host (configured-mock 4))
           executed (atom [])
           base (:execute (:options host))
           arb (cf/open-arbiter (-> (:options host)
                                    (assoc :writer-id :arbiter/primary)
                                    (assoc :execute (fn [device command]
                                                      (swap! executed conj (:dao.nao.wgpu/request command))
                                                      (base device command)))))
           _ (physics arb 0 [phys-program])
           ;; The registration itself ran one command through the same seam
           registered (count @executed)
           ;; Busy is a retryable refusal; pace retries so contenders cannot
           ;; exhaust an iteration budget while the slot holder is descheduled.
           submit! (fn [tick]
                     (let [deadline (+ (System/nanoTime) (* 30 1000000000))]
                       (loop [retries 0]
                         (let [result (physics arb tick [phys-pass])]
                           (if (and (:retry? result) (< (System/nanoTime) deadline))
                             (do (Thread/sleep 1)
                                 (recur (inc retries)))
                             [retries result])))))
           workers (doall (for [lane (range 8)]
                            (future (mapv (fn [j] (submit! (+ 1 (* lane 25) j))) (range 25)))))
           answers (apply concat (mapv #(deref % 60000 ::timeout) workers))]
       (is (not-any? #(or (= ::timeout %) (not= :ok (:status (second %)))) answers))
       (is (= (+ registered 200) (count @executed)) "every accepted command ran")
       (is (= (+ registered 200) (count (distinct @executed))) "and no command ran twice")
       (is (= 201 (get-in @arb [:counts :physics])))
       (is (nil? (:in-flight @arb)))
       (is (false? (:frozen? @arb)))
       (is (= (:last-request (:device @arb))
              (:last-request (:boundary @(:state host))))
           "the arbiter and the host agree on the request cursor"))
     :default nil))


(deftest boundary-outcomes-are-the-only-source-of-receipts
  (testing "a bare boundary that has not answered yields no :submitted and no verdict"
    (let [m (configured-mock 4)
          arb (cf/open-arbiter {:device (:boundary m) :writer-id :arbiter/primary})
          result (physics arb 1 [phys-program])
          receipt (:receipt result)]
      (is (= :ok (:status result)))
      (is (= [] (:events receipt)))
      (is (= [[2 0]] (:requests receipt)))
      (is (nil? (:result receipt)))))
  (testing "backpressure before the first command executed nothing: retry, no fence, no record"
    (let [m (configured-mock 4)
          arb (cf/open-arbiter {:device (:boundary m) :writer-id :arbiter/primary})]
      ;; The bare boundary reserved the program and nobody performs its dispatch
      (is (= :ok (:status (physics arb 1 [phys-program]))))
      (is (= {:status :refused :reason :busy :retry? true} (physics arb 2 [phys-pass])))
      (is (false? (:frozen? @arb)))
      (is (empty? (cf/rejected arb)))
      (is (= 1 (count (cf/submissions arb))))))
  (testing "a batch the device stops midway is a partial handoff"
    (let [m (configured-mock 4)
          arb (cf/open-arbiter {:device (:boundary m) :writer-id :arbiter/primary})
          result (physics arb 1 [phys-program phys-pass])]
      (is (= {:status :failed :reason :partial-handoff :verdict :backpressure}
             (select-keys result [:status :reason :verdict])))
      (is (= :partial-handoff (:freeze-reason @arb)))
      (is (empty? (cf/submissions arb)))))
  (testing "a refused, already-seen, uncertain or closed command fences the arbiter"
    (let [refused-host (mock-host (configured-mock 4))
          refused (host-arbiter refused-host)
          duplicate-host (mock-host (configured-mock 4))
          duplicate (host-arbiter duplicate-host)
          policy (atom :accept)
          uncertain-host (mock-host (configured-mock 4) (fn [_] {:submit @policy}))
          uncertain (host-arbiter uncertain-host)
          closed-host (mock-host (configured-mock 4))
          closed (host-arbiter closed-host)
          _ (doseq [arbiter [refused duplicate uncertain]] (physics arbiter 0 [phys-program]))
          ;; Another writer already used the request the arbiter will assign next
          _ (other-writer refused-host other-pass [3 0])
          _ (other-writer duplicate-host phys-pass [3 0])
          _ (reset! policy :transport-error)
          _ (reset! (:state closed-host)
                    (first (mock/event @(:state closed-host)
                                       {:dao.nao.wgpu/device :mock
                                        :dao.nao.wgpu/epoch 4
                                        :dao.nao.wgpu/event :dao.nao.wgpu/closed})))
          fenced (fn [arbiter]
                   (let [result (physics arbiter 1 [phys-pass])]
                     (conj (mapv result [:status :reason :verdict]) (:freeze-reason @arbiter))))]
      (is (= [:failed :command-refused :refused :command-refused] (fenced refused)))
      (is (= [:failed :duplicate-request :duplicate :duplicate-request] (fenced duplicate)))
      (is (= [:failed :uncertain-handoff :uncertain :uncertain-handoff] (fenced uncertain)))
      (is (= [:failed :device-closed :closed :device-closed] (fenced closed)))
      (is (= :frozen-reconcile-required (:reason (physics refused 2 [phys-pass]))))))
  (testing "a correlated execution failure is settled by the device: the handoff was accepted"
    (let [policy (atom :accept)
          host (mock-host (configured-mock 4) (fn [_] {:submit @policy}))
          arb (host-arbiter host)
          _ (physics arb 0 [phys-program])
          _ (reset! policy :reject)
          result (physics arb 1 [phys-pass])]
      (is (= :ok (:status result)))
      (is (= [dispatched execution-failed completed] (:events (:receipt result))))
      (is (false? (:frozen? @arb))))))


(deftest handoff-outcomes-bridge-into-the-composer
  (testing "a busy arbiter publishes nothing and leaves the attempt pending"
    (let [m (configured-mock 4)
          arb (cf/open-arbiter {:device (:boundary m) :writer-id :arbiter/primary})
          frame (display-frame (seed-ready (cf/open {:epoch 4 :arbiter arb})) 1)
          attempt (:attempt-id (:selection frame))
          _ (physics arb 1 [phys-program])
          d (cf/dispatch! (:session frame) attempt)]
      (is (= :refused (:status d)))
      (is (= :busy (:reason d)))
      (is (empty? (:outputs d)))
      (is (nil? (:outcome d)))
      (is (false? (get-in (cf/composer-state (:session d)) [:pending attempt :dispatched?])))
      (is (= {} (:gap-counts (cf/stage-state (:session d)))))))
  (testing "an uncertain handoff fences the composer on a device gap until reconcile-session!"
    (let [policy (atom :accept)
          host (mock-host (configured-mock 4) (fn [_] {:submit @policy}))
          arb (host-arbiter host)
          frame (display-frame (seed-ready (cf/open {:epoch 4 :arbiter arb})) 1)
          attempt (:attempt-id (:selection frame))
          _ (physics arb 0 [phys-program])
          _ (reset! policy :transport-error)
          d (cf/dispatch! (:session frame) attempt)
          session (:session d)]
      (is (= :failed (:status d)))
      (is (= :uncertain-handoff (:reason d)))
      (is (nil? (:outcome d)))
      (is (= [[:gap :device-gap] [:fault :gap]] (gap-and-faults (:outputs d))))
      (is (= :uncertain-handoff (-> (:outputs d) first second :reason)))
      (is (= :device-gap (:freeze-reason (cf/stage-state session))))
      (is (= :uncertain-handoff (:freeze-reason @arb)))
      (is (= :gap (:fault (cf/composer-state session))))
      (is (contains? (:pending (cf/composer-state session)) attempt))
      (is (= :frozen-reconcile-required (:reason (physics arb 1 [phys-pass]))))
      (let [m5 (configured-mock 5)
            _ (reset! policy :accept)
            _ (reset! (:state host) m5)
            {:keys [session arbiter-result]}
            (cf/reconcile-session! session {:epoch 5 :device (:boundary m5)})]
        (is (= {:status :ok :epoch 5 :frozen? false} arbiter-result))
        (is (false? (:frozen? (cf/stage-state session))))
        (is (false? (:frozen? @arb)))
        (is (empty? (:pending (cf/composer-state session)))))))
  (testing "a plan the device can no longer take is dropped before anything reaches it"
    (let [host (mock-host (configured-mock 4))
          frame (display-frame (seed-ready (cf/open {:epoch 4 :arbiter (host-arbiter host)})) 1)
          attempt (:attempt-id (:selection frame))
          ;; The surface rolled over on the device after the admission
          _ (roll-surface! host)
          ;; An arbiter over the rolled-over device value finds the plan stale
          ;; before it runs a single command
          arb (cf/open-arbiter (assoc (:options host)
                                      :writer-id :arbiter/primary
                                      :device (:boundary @(:state host))))
          d (cf/dispatch! (assoc (:session frame) :arbiter arb) attempt)]
      (is (= :refused (:status d)))
      (is (= [:plan-refused :stale] ((juxt :reason :cause) d)))
      (is (= [[:settled attempt nil :dropped :plan-refused]]
             (mapv (fn [[tag value]]
                     [tag (:attempt-id value) (:correlation value) (:result value) (:reason value)])
                   (:outputs d))))
      (is (empty? (:pending (cf/composer-state (:session d)))))
      (is (false? (:frozen? @arb)))
      (is (empty? (cf/submissions arb)))))
  (testing "an arbiter whose device view is behind hands off; the refusal fences both sides"
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          frame (display-frame (seed-ready (cf/open {:epoch 4 :arbiter arb})) 1)
          attempt (:attempt-id (:selection frame))
          _ (roll-surface! host)
          d (cf/dispatch! (:session frame) attempt)
          session (:session d)]
      (is (= :failed (:status d)))
      (is (= [:command-refused :refused] ((juxt :reason :verdict) d)))
      (is (= :command-refused (:freeze-reason @arb)))
      (is (= :device-gap (:freeze-reason (cf/stage-state session))))
      (is (= [[:gap :device-gap] [:fault :gap]] (gap-and-faults (:outputs d))))
      (is (contains? (:pending (cf/composer-state session)) attempt))
      (is (empty? (cf/submissions arb)) "nothing was recorded as handed off")))
  (testing "a boundary that has not answered leaves the attempt bound until the device does"
    (let [m (configured-mock 4)
          arb (cf/open-arbiter {:device (:boundary m) :writer-id :arbiter/primary})
          frame (display-frame (seed-ready (cf/open {:epoch 4 :arbiter arb})) 1)
          attempt (:attempt-id (:selection frame))
          d (cf/dispatch! (:session frame) attempt)
          bound (get-in (cf/composer-state (:session d)) [:pending attempt])
          settled (drive (:session d)
                         [[:outcome 1 {:attempt-id attempt
                                       :correlation (:correlation bound)
                                       :result :presented}]])]
      (is (= :ok (:status d)))
      (is (nil? (:outcome d)))
      (is (= [] (:events (:receipt d))))
      (is (= :bound (first (first (:outputs d)))))
      (is (true? (:dispatched? bound)))
      (is (= [4 [2 0] surface 7] (:correlation bound)))
      (is (= :settled (first (first (:outputs settled)))))
      (is (empty? (:pending (cf/composer-state (:session settled))))))))


(deftest epoch-loss-does-not-lift-a-gap-freeze
  (testing "an ordinary loss fences the composer; only :recover on the adopted epoch unfreezes it"
    (let [session (seed-ready (cf/open {:epoch 4}))
          {lost :session :keys [outputs]} (drive session [[:loss 1 {:epoch 5}]])
          ;; :recover is refused on the epoch that was lost and on one not adopted
          old (drive lost [[:recover 1 {:epoch 4}]])
          ahead (drive (:session old) [[:recover 2 {:epoch 6}]])
          right (drive (:session ahead) [[:recover 3 {:epoch 5}]])]
      (is (= [[:cancel {}]] outputs))
      (is (= 5 (:epoch (cf/composer-state lost))))
      (is (= :recovery (:freeze-reason (cf/stage-state lost))))
      (is (= 4 (:fenced-epoch (cf/stage-state lost))))
      (is (= [[:skipped :recovery-unconfirmed]] (:outputs old)))
      (is (= [[:skipped :recovery-unconfirmed]] (:outputs ahead)))
      (is (true? (:frozen? (cf/stage-state (:session ahead)))))
      (is (= [[:recovered 5]] (:outputs right)))
      (is (false? (:frozen? (cf/stage-state (:session right)))))
      ;; The epoch is current now: it is no recovery epoch any more
      (is (= :stale-epoch
             (:reason (throws #(cf/reconcile-session! (:session right) {:epoch 5})))))))
  (testing "a loss that does not advance the epoch faults the composer and still fences"
    (let [session (seed-ready (cf/open {:epoch 4}))
          {same :session :keys [outputs]} (drive session [[:loss 1 {:epoch 4}]])]
      (is (= :loss (:fault (cf/composer-state same))))
      (is (= 4 (:epoch (cf/composer-state same))))
      (is (= :recovery (:freeze-reason (cf/stage-state same))))
      (is (= [[:cancel {}]] outputs))))
  (testing "the arbiter advances fenced and unfreezes last"
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          m4 (configured-mock 4)
          m6 (configured-mock 6)
          _ (reset! (:state host) m6)]
      (is (= :device-mismatch
             (:reason (cf/reconcile! arb {:epoch 6 :device (assoc (:boundary m6) :device :another)}))))
      (is (= :epoch-mismatch (:reason (cf/reconcile! arb {:epoch 7 :device (:boundary m6)}))))
      (is (= :stale-epoch (:reason (cf/reconcile! arb {:epoch 4 :device (:boundary m4)}))))
      (is (false? (:frozen? @arb)) "a refused reconciliation fences nothing")
      (is (= {:status :ok :epoch 6 :frozen? true} (cf/reconcile! arb {:device (:boundary m6)})))
      (is (= :recovery (:freeze-reason @arb)))
      (is (= 6 (:epoch @arb)))
      (is (= 6 (get-in @arb [:device :epoch])))
      (is (= :frozen-reconcile-required (:reason (physics arb 1 [phys-pass]))))
      (is (= :recovery-unconfirmed (:reason (cf/confirm-recovery! arb 5))))
      (is (true? (:frozen? @arb)))
      ;; Repeating the advance for the epoch awaiting confirmation changes nothing
      (is (= {:status :ok :epoch 6 :frozen? true} (cf/reconcile! arb {:epoch 6})))
      (is (= {:status :ok :epoch 6 :frozen? false} (cf/confirm-recovery! arb 6)))
      (is (false? (:frozen? @arb)))
      (is (= {:status :ok :epoch 6 :frozen? false} (cf/confirm-recovery! arb 6)))
      (is (= :ok (:status (physics arb 1 [phys-program])))))))


(deftest recovery-resumes-from-either-fenced-side
  (testing "the arbiter advanced alone: the composer adopts and recovers, then the arbiter is confirmed"
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          m5 (configured-mock 5)
          session (seed-ready (cf/open {:epoch 4 :arbiter arb}))
          _ (reset! (:state host) m5)
          _ (cf/reconcile! arb {:epoch 5 :device (:boundary m5)})
          {resumed :session :keys [arbiter-result]}
          (cf/reconcile-session! session {:epoch 5})
          frame (frame-on-recovered-epoch resumed 1)]
      (is (= {:status :ok :epoch 5 :frozen? false} arbiter-result))
      (is (= 5 (:epoch (cf/composer-state resumed))))
      (is (false? (:frozen? (cf/stage-state resumed))))
      (is (= :ok (:status frame)))
      (is (= 5 (get-in frame [:receipt :epoch])))))
  (testing "the composer recovered alone: the arbiter left behind follows and is confirmed"
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          m5 (configured-mock 5)
          session (seed-ready (cf/open {:epoch 4 :arbiter arb}))
          {adopted :session} (drive session [[:loss 1 {:epoch 5}]])
          {recovered :session} (drive adopted [[:recover 1 {:epoch 5}]])
          behind (= 4 (:epoch @arb))
          _ (reset! (:state host) m5)
          {resumed :session :keys [arbiter-result]}
          (cf/reconcile-session! recovered {:epoch 5 :device (:boundary m5)})]
      (is behind)
      (is (false? (:frozen? (cf/stage-state recovered))))
      (is (= {:status :ok :epoch 5 :frozen? false} arbiter-result))
      (is (= 5 (:epoch (cf/composer-state resumed))))
      (is (= 5 (:epoch @arb)))
      (is (false? (:frozen? @arb)))
      (is (= :ok (:status (physics arb 1 [phys-program]))))))
  (testing "interrupted with both sides fenced on the new epoch: the same call resumes"
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          m5 (configured-mock 5)
          session (seed-ready (cf/open {:epoch 4 :arbiter arb}))
          _ (reset! (:state host) m5)
          _ (cf/reconcile! arb {:epoch 5 :device (:boundary m5)})
          {adopted :session} (drive session [[:loss 1 {:epoch 5}]])
          ;; Both sides are fenced on epoch 5 before the resume
          fenced [(select-keys (cf/stage-state adopted) [:frozen? :freeze-reason])
                  (select-keys @arb [:frozen? :freeze-reason])]
          {resumed :session :keys [arbiter-result]}
          (cf/reconcile-session! adopted {:epoch 5})]
      (is (= [{:frozen? true :freeze-reason :recovery}
              {:frozen? true :freeze-reason :recovery}]
             fenced))
      (is (= {:status :ok :epoch 5 :frozen? false} arbiter-result))
      (is (= false (:frozen? (cf/stage-state resumed)) (:frozen? @arb)))
      ;; A repeated :recover has nothing to lift: it is refused and changes nothing
      (is (= [[:skipped :recovery-unconfirmed]]
             (:outputs (drive resumed [[:recover 2 {:epoch 5}]])))))))


(deftest writer-ownership-is-canonical-and-attempts-bind-to-plans
  (let [host (mock-host (configured-mock 4))
        base (:options host)]
    (testing "epoch and identity are read from the device value, which one writer holds"
      (is (= :invalid-device
             (:reason (throws #(cf/open-arbiter (assoc base :writer-id :w :device {:device :mock}))))))
      (is (= :epoch-mismatch (:reason (throws #(cf/open-arbiter (assoc base :writer-id :w :epoch 5))))))
      (is (= :missing-writer (:reason (throws #(cf/open-arbiter base)))))
      (let [mine (host-arbiter host :w)]
        (is (= 4 (:epoch @mine)))
        ;; A second arbiter over the live device value the first one holds is refused
        (is (= :aliased-writer
               (:reason (throws #(cf/open-arbiter (assoc base :writer-id :other
                                                         :device (:device @mine)))))))
        ;; The same writer may re-open its own device value
        (is (= :w (:writer-id @(cf/open-arbiter (assoc base :writer-id :w :device (:device @mine))))))
        (is (= :ok (:status (cf/claim-writer! mine :w nil))))
        (is (= :aliased-writer (:reason (cf/claim-writer! mine :other nil))))
        (is (= :unknown-stream (:reason (cf/claim-writer! mine :w :local/other-stream))))
        (is (false? (:frozen? @mine)) "a refused claim fences nothing")))
    (testing "a device that is not ready fences the arbiter from the start"
      (let [lost (cf/open-arbiter (assoc base :writer-id :w
                                         :device (assoc (:device base) :status :lost)))]
        (is (= :device-lost (:freeze-reason @lost)))
        (is (= :frozen-reconcile-required (:reason (physics lost 1 [phys-pass]))))))
    (testing "an attempt-id submits once per epoch, and only for the plan it names"
      (let [host (mock-host (configured-mock 4))
            arb (host-arbiter host)
            frame (display-frame (seed-ready (cf/open {:epoch 4 :arbiter arb})) 1)
            plan (:plan frame)
            attempt (:attempt-id (:selection plan))
            submit (fn [id p]
                     (cf/submit-display! arb {:writer-id :arbiter/primary :epoch 4
                                              :attempt-id id :plan p}))]
        (is (= :ok (:status (submit attempt plan))))
        (is (= [{:attempt-id attempt :identity (c/plan-identity plan)}]
               (mapv #(select-keys % [:attempt-id :identity]) (cf/attempts arb))))
        ;; The same plan again is an idempotent duplicate
        (is (= :duplicate-attempt (:reason (submit attempt plan))))
        ;; Another id for a plan whose selection does not name it
        (is (= :attempt-mismatch (:reason (submit (word/add attempt word/one) plan))))
        (is (false? (:frozen? @arb)) "neither executed anything nor fenced")
        ;; A different plan under a submitted attempt-id is a conflict that fences
        (is (= :attempt-conflict
               (:reason (submit attempt (assoc-in plan [:steps 0 :ops] [:another-op])))))
        (is (= :attempt-conflict (:freeze-reason @arb)))
        (is (= 1 (count (cf/attempts arb))))))
    (testing "an attempt older than the newest submitted one is stale, beyond the history window"
      (let [host (mock-host (configured-mock 4))
            arb (cf/open-arbiter (-> (:options host)
                                     (assoc :writer-id :arbiter/primary :history-events 1)))
            first-frame (display-frame (seed-ready (cf/open {:epoch 4 :arbiter arb})) 1)
            second (dispatch-frame (:session first-frame) 2)]
        (is (= :ok (:status second)))
        (is (= [[2 0]] (mapv :attempt-id (cf/attempts arb))))
        (is (= :stale-attempt
               (:reason (cf/submit-display! arb
                                            {:writer-id :arbiter/primary :epoch 4
                                             :attempt-id [1 0] :plan (:plan first-frame)}))))))))


(def ^:private finite-streams
  "The streams of one finite generation: static inputs, lifecycle and outputs."
  (set (concat (vals cf/static-channels) [cf/output-channel])))


(deftest finite-generations-rotate-and-histories-stay-bounded
  (let [host (mock-host (configured-mock 4))
        arb (cf/open-arbiter (-> (:options host)
                                 (assoc :writer-id :arbiter/primary
                                        :history-events 8
                                        :history-bytes 4096)))
        frames 12
        session (seed-ready (cf/open {:epoch 4 :arbiter arb
                                      :generation-events 24
                                      :window-events 8
                                      :window-bytes 8192}))
        _ (physics arb 0 [phys-program])
        ;; Each frame hands one display plan and one physics batch to the device
        [turns final]
        (loop [s session
               n 1
               acc []]
          (if (> n frames)
            [acc s]
            (let [d (dispatch-frame s n)
                  p (physics arb n [phys-pass])]
              (recur (:session d)
                     (inc n)
                     (conj acc {:n n
                                :display [(:status d) (:outcome d)]
                                :physics (:status p)
                                :residency (cf/residency (:session d))})))))
        limits (:limits (cf/residency final))]
    ;; Every frame went through, and the counters keep the whole story
    (is (= (repeat frames [:ok :ok]) (mapv :display turns)))
    (is (= (repeat frames :ok) (mapv :physics turns)))
    (is (= [frames 0] (:attempt (cf/composer-state final))))
    (is (= frames (get-in @arb [:counts :display])))
    (is (= (inc frames) (get-in @arb [:counts :physics])))
    ;; The finite generation rotated, and at every frame boundary it held no
    ;; more than its limit in items, bytes or transport slots
    (is (pos? (:index (:generation (cf/residency final)))))
    (doseq [{:keys [residency]} turns]
      (let [{:keys [generation outputs diagnostics streams gaps composer arbiter]} residency
            slot-cap (fn [sid]
                       (cond
                         (contains? finite-streams sid) (:generation-events limits)
                         (= sid cf/device-fact-channel) (:device-capacity limits)
                         :else (:snapshot-capacity limits)))]
        (is (<= (:events generation) (:generation-events limits)))
        (is (<= (:bytes generation) (:generation-bytes limits)))
        (is (<= (:events outputs) (:window-events limits)))
        (is (<= (:bytes outputs) (:window-bytes limits)))
        (is (<= (:events diagnostics) (:window-events limits)))
        (is (seq streams))
        (is (every? (fn [[sid slots]] (<= slots (slot-cap sid))) streams))
        (is (= {} (:counts gaps)) "a rotation is never a gap")
        (is (zero? (:pending composer)))
        (is (<= (:submissions arbiter) (:history-events limits)))
        (is (<= (:attempts arbiter) (:history-events limits)))
        (is (<= (:rejected arbiter) (:history-events limits)))
        (is (<= (:history-bytes arbiter) (* 3 (:history-bytes limits))))))
    (is (= 8 (count (cf/submissions arb))))
    (is (= 8 (count (cf/attempts arb))))
    (is (= [frames 0] (:attempt-id (peek (cf/attempts arb)))))
    (is (= ::flow/ok (:outcome (cf/close! final))))))


(deftest rotation-waits-for-a-complete-frame-boundary
  (let [s (cf/open {:epoch 4 :generation-events 2})
        ;; A lifecycle append + its drained output reach the generation limit (2)
        over (cf/publish-all! s [[:cadence 1 base-tick] [:candidate 1 {}]])
        ;; An explicit rotation first drains what is queued, and a frame it then
        ;; finds in progress is carried over intact instead of being cut
        deferred (cf/rotate! over)
        latched (cf/pump! (cf/publish! (:session deferred)
                                       [:latch 1 {:now-us [6333 0] :tracking-tail 82}]))]
    (is (= 1 (:events (:generation over))))
    (is (= {:rotated? false} (select-keys deferred [:rotated?])))
    (is (some? (:tick (cf/composer-state (:session deferred)))))
    ;; The latch closed the frame: the over-limit generation rotated there
    (is (= [[:skipped :selection]] (:outputs latched)))
    (is (= 1 (:index (:generation (:session latched)))))
    (is (zero? (:events (:generation (:session latched)))))
    (is (nil? (:tick (cf/composer-state (:session latched)))))
    (is (= ::flow/ok (:outcome (cf/close! (:session latched)))))))


(deftest generation-past-twice-its-limit-refuses-appends-until-pumped
  (let [s (cf/open {:epoch 4 :generation-events 4})
        eight (reduce (fn [s i] (cf/publish! s [:candidate i {}])) s (range 8))]
    (is (= 8 (:events (:generation eight))))
    (is (= {:reason :generation-exhausted :port :candidate}
           (select-keys (throws #(cf/publish! eight [:candidate 8 {}])) [:reason :port])))
    (let [{:keys [session]} (cf/pump! eight)]
      (is (= {:index 1 :events 0 :bytes 0} (:generation session)))
      (is (= 1 (:events (:generation (cf/publish! session [:candidate 8 {}]))))))))


(deftest session-windows-keep-only-their-newest-items
  (let [{:keys [session]} (-> (cf/open {:epoch 4 :window-events 2 :window-bytes 4096})
                              (cf/publish-all! [[:candidate 1 {:i 1}]
                                                [:candidate 2 {:i 2}]
                                                [:candidate 3 {:i 3}]])
                              (cf/pump!))]
    (is (= [[:discard {:i 2}] [:discard {:i 3}]] (cf/outputs session)))
    (is (= 2 (:events (:outputs (cf/residency session)))))))


(deftest flow-rings-charge-the-canonical-minimum
  (testing "an oversized payload cannot enter a Flow ring by declaring :bytes 1"
    (let [oversized (assoc pose :bytes 1 :blob (apply str (repeat 400 "x")))
          session (cf/open {:epoch 4 :snapshot-byte-cap (inc (c/canonical-byte-size pose))})]
      (is (= :dao.stream/invalid-value
             (:dao.stream/outcome (throws #(cf/publish! session [:tracking 1 oversized])))))
      (is (= :dao.stream/invalid-value
             (:dao.stream/outcome (throws #(cf/publish! session [:tracking 1 (assoc pose :bytes 0)])))))
      (is (zero? (:events (:generation session)))
          "a refused append leaves the generation untouched")
      (let [{:keys [session outputs]} (drive session [[:tracking 1 pose]])]
        (is (empty? outputs))
        (is (= 1 (:cadence/tracking (:streams (cf/residency session)))))
        (is (nil? (:fault (cf/composer-state session))))))))


(deftest malformed-events-are-refused-with-a-reason
  (let [session (cf/open {:epoch 4})]
    (is (= :invalid-event (:reason (throws #(cf/publish! session :loss)))))
    (is (= :invalid-event (:reason (throws #(cf/publish! session [:loss 1])))))
    (is (= :invalid-event (:reason (throws #(cf/publish! session [:loss 1 {} :extra])))))
    (is (= :invalid-event (:reason (throws #(cf/publish! session '(:loss 1 {}))))))
    (is (= :unknown-port (:reason (throws #(cf/publish! session [:bogus 1 {}])))))
    (is (zero? (:events (:generation session))))))


(deftest close-drives-the-devices-own-teardown
  (testing "the boundary proves teardown once every scope answered; nothing is proven on its behalf"
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          frame (dispatch-frame (seed-ready (cf/open {:epoch 4 :arbiter arb})) 1)
          _ (physics arb 1 [phys-program])
          closed (cf/close! (:session frame))
          device (:device closed)]
      (is (= ::flow/ok (:outcome closed)))
      (is (= :proven (:teardown device)))
      (is (= {[:canvas surface] :ok [:device] :ok} (:results device)))
      (is (true? (:torn-down? device)))
      (is (= :closed (:status device)))
      (is (zero? (:backings (:ledger device))))
      (is (every? word/zero? (vals (:prospective (:ledger device)))))
      ;; The host the arbiter drove agrees with the boundary
      (let [accounting (mock/accounting @(:state host))]
        (is (zero? (:backings accounting)))
        (is (zero? (:in-flight accounting)))
        (is (zero? (:surfaces accounting)))
        (is (every? word/zero? (vals (:prospective accounting)))))
      (is (true? (:closed? @arb)))
      (is (= :closed (:reason (physics arb 2 [phys-pass]))))
      (is (empty? (:pending (:composer-state closed))))))
  (testing "a failing host seam is reported as unproven"
    (let [host (mock-host (configured-mock 4))
          arb (cf/open-arbiter (-> (:options host)
                                   (assoc :writer-id :w :teardown (fn [_ _] :failed))))
          device (:device (cf/close! (cf/open {:epoch 4 :arbiter arb})))]
      (is (= :unproven (:teardown device)))
      (is (false? (:torn-down? device)))
      (is (= [:failed :failed] (vals (:results device))))))
  (testing "without a host seam nothing performs teardown, so nothing is proven"
    (let [arb (cf/open-arbiter {:device (:boundary (configured-mock 4)) :writer-id :w})
          device (:device (cf/close! (cf/open {:epoch 4 :arbiter arb})))]
      (is (= :no-host (:teardown device)))
      (is (false? (:torn-down? device)))
      (is (= {} (:results device))))))


(deftest shared-writer-lease-prevents-competing-arbiters-on-same-host
  (testing "two independent arbiters opened from the same original immutable device value cannot claim two writers"
    (let [host (mock-host (configured-mock 4))
          arb1 (cf/open-arbiter (assoc (:options host) :writer-id :writer/a))
          arb2 (cf/open-arbiter (assoc (:options host) :writer-id :writer/b))]
      (is (= {:status :ok :writer-id :writer/a :stream-identity :local/wgpu-cmds}
             (cf/claim-writer! arb1 :writer/a nil)))
      ;; Second independent arbiter on the same host is refused on claim-writer!
      (let [refused (cf/claim-writer! arb2 :writer/b nil)]
        (is (= :refused (:status refused)))
        (is (= :aliased-writer (:reason refused)))
        (is (= :writer/a (:owner refused)))
        (is (= :writer/b (:attempted refused))))
      ;; And refused on submission
      (let [sub (cf/submit-physics! arb2 {:writer-id :writer/b :epoch 4
                                          :tick 1 :commands [phys-program]})]
        (is (= :refused (:status sub)))
        (is (= :competing-writer (:reason sub))))
      ;; Opening a third arbiter after the lease is claimed is refused immediately
      (is (= :aliased-writer
             (:reason (throws #(cf/open-arbiter (assoc (:options host) :writer-id :writer/c))))))
      ;; The claiming writer continues to submit cleanly
      (is (= :ok (:status (physics arb1 1 [phys-program]))))))
  (testing "submitting on one independent arbiter claims the shared lease and blocks the second"
    (let [host (mock-host (configured-mock 4))
          arb1 (cf/open-arbiter (assoc (:options host) :writer-id :writer/a))
          arb2 (cf/open-arbiter (assoc (:options host) :writer-id :writer/b))]
      (is (= :ok (:status (physics arb1 1 [phys-program]))))
      (is (= :aliased-writer (:reason (cf/claim-writer! arb2 :writer/b nil))))
      (is (= :competing-writer (:reason (physics arb2 1 [phys-pass])))))))


(deftest loss-or-close-preserves-canonical-device-id-for-reconcile
  (testing "reconcile! still recognizes a valid replacement device after delivered strips ::writer"
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          _ (is (= :ok (:status (physics arb 0 [phys-program]))))
          ;; Close the device externally so the next submission hits :closed and
          ;; delivered strips ::writer from (:device @arb)
          _ (reset! (:state host)
                    (first (mock/event @(:state host)
                                       {:dao.nao.wgpu/device :mock
                                        :dao.nao.wgpu/epoch 4
                                        :dao.nao.wgpu/event :dao.nao.wgpu/closed})))
          failed (physics arb 1 [phys-pass])]
      (is (= :failed (:status failed)))
      (is (= :device-closed (:reason failed)))
      (is (nil? (::cf/writer (:device @arb))) "delivered stripped ::writer on closed device")
      (is (= :mock (:device-id @arb)) "canonical device identity is preserved independently")
      (let [m5 (configured-mock 5)
            _ (reset! (:state host) m5)]
        ;; Wrong canonical device ID still fails with :device-mismatch
        (is (= :device-mismatch
               (:reason (cf/reconcile! arb {:epoch 5
                                            :device (assoc (:boundary m5) :device :other-gpu)}))))
        ;; Matching canonical device ID recovers cleanly
        (is (= {:status :ok :epoch 5 :frozen? true}
               (cf/reconcile! arb {:epoch 5 :device (:boundary m5)})))
        (is (= {:status :ok :epoch 5 :frozen? false}
               (cf/confirm-recovery! arb 5)))
        (is (= :ok (:status (physics arb 2 [phys-program]))))))))


(deftest complete-device-facts-respect-finite-generation-limits
  (testing ":local/wgpu-facts is charged and admission-limited when :device-retention is :complete"
    (let [s (cf/open {:epoch 4 :device-retention :complete
                      :generation-events 3 :generation-bytes 8192})
          six (reduce (fn [acc i] (cf/publish! acc [:facts (inc i) {:e i}])) s (range 6))]
      (is (= 6 (:events (:generation six))))
      (is (pos? (:bytes (:generation six))))
      (is (= {:reason :generation-exhausted :port :facts}
             (select-keys (throws #(cf/publish! six [:facts 7 {:e 6}])) [:reason :port])))
      (let [{:keys [session]} (cf/pump! six)]
        (is (= {:index 1 :events 0 :bytes 0} (:generation session)))
        (is (= 1 (:events (:generation (cf/publish! session [:facts 7 {:e 6}])))))
        (is (= ::flow/ok (:outcome (cf/close! session)))))))
  (testing "default evicting device-fact ring does not charge finite generation"
    (let [s (cf/open {:epoch 4 :generation-events 2})
          s (cf/publish! s [:facts 1 {:e 1}])]
      (is (zero? (:events (:generation s))))
      (is (= ::flow/ok (:outcome (cf/close! s)))))))


(deftest byte-limits-are-hard-bounds-on-windows-and-generation-admission
  (testing "retained history window never retains an item exceeding window-bytes"
    (let [s (cf/open {:epoch 4 :window-events 8 :window-bytes 64})
          oversized {:blob (apply str (repeat 200 "z"))}
          {:keys [session]} (drive s [[:candidate 1 oversized]])]
      (is (<= (:bytes (:outputs (cf/residency session))) 64))
      (is (empty? (cf/outputs session)))
      (let [{:keys [session]} (drive session [[:candidate 2 {:i 1}]])]
        (is (= [[:discard {:i 1}]] (cf/outputs session)))
        (is (<= (:bytes (:outputs (cf/residency session))) 64))
        (is (= ::flow/ok (:outcome (cf/close! session)))))))
  (testing "generation admission rejects a single oversized payload before appending"
    (let [s (cf/open {:epoch 4 :generation-events 16 :generation-bytes 64})
          oversized {:blob (apply str (repeat 300 "x"))}
          err (throws #(cf/publish! s [:candidate 1 oversized]))]
      (is (= :generation-exhausted (:reason err)))
      (is (= :candidate (:port err)))
      (is (> (:incoming-bytes err) 128))
      (is (zero? (:events (:generation s))))
      (is (zero? (:bytes (:generation s))))
      (is (zero? (get (:streams (cf/residency s)) :cadence/lifecycle 0)))
      (is (= ::flow/ok (:outcome (cf/close! s)))))))


(deftest display-attempt-validation-is-strict-before-reservation
  (let [host (mock-host (configured-mock 4))
        arb (host-arbiter host)
        frame (display-frame (seed-ready (cf/open {:epoch 4 :arbiter arb})) 1)
        authored (:plan frame)
        attempt (:attempt-id (:selection authored))
        closed-plan (c/link (:device @arb) authored)]
    (testing "nil attempt-id is refused before reservation"
      (let [r (cf/submit-display! arb {:writer-id :arbiter/primary :epoch 4
                                       :attempt-id nil :plan authored})]
        (is (= :refused (:status r)))
        (is (= :attempt-mismatch (:reason r)))
        (is (empty? (cf/submissions arb)))
        (is (false? (:frozen? @arb)))))
    (testing "closed plan with mismatched embedded command attempt is refused before renumbering"
      (let [tampered (assoc-in closed-plan [:commands 0 :dao.nao.wgpu/attempt] [99 0])
            r (cf/submit-display! arb {:writer-id :arbiter/primary :epoch 4
                                       :attempt-id attempt :plan tampered})]
        (is (= :refused (:status r)))
        (is (= :attempt-mismatch (:reason r)))
        (is (= [99 0] (:command-attempt r)))
        (is (empty? (cf/submissions arb)))
        (is (false? (:frozen? @arb)))))
    (testing "closed plan present command missing :dao.nao.wgpu/attempt is refused"
      (let [missing (update-in closed-plan [:commands 0] dissoc :dao.nao.wgpu/attempt)
            r (cf/submit-display! arb {:writer-id :arbiter/primary :epoch 4
                                       :attempt-id attempt :plan missing})]
        (is (= :refused (:status r)))
        (is (= :attempt-mismatch (:reason r)))
        (is (some? (:command-attempt r)))
        (is (empty? (cf/submissions arb)))))
    (testing "valid matching closed plan still submits cleanly"
      (let [r (cf/submit-display! arb {:writer-id :arbiter/primary :epoch 4
                                       :attempt-id attempt :plan closed-plan})]
        (is (= :ok (:status r)))
        (is (= 1 (count (cf/submissions arb))))))))


(deftest close-preserves-retryable-closing-state-on-teardown-busy
  (testing "concurrent close while device slot is occupied stays closing until retry completes teardown"
    (let [host (mock-host (configured-mock 4))
          base-exec (:execute (:options host))
          session-holder (atom nil)
          mid-close (atom nil)
          arb (cf/open-arbiter
                (assoc (:options host)
                       :writer-id :arbiter/primary
                       :execute (fn [device command]
                                  ;; Trigger close! while the physics slot is in-flight
                                  (when (nil? @mid-close)
                                    (reset! mid-close (cf/close! @session-holder)))
                                  (base-exec device command))))
          session (cf/open {:epoch 4 :arbiter arb})
          _ (reset! session-holder session)
          phys (physics arb 1 [phys-program])
          first-close @mid-close]
      (is (= :ok (:status phys)))
      (is (some? first-close))
      (is (= :busy (:teardown (:device first-close))))
      (is (= ::flow/pending (:outcome first-close)))
      (is (true? (:closing? first-close)))
      (is (true? (:retry? first-close)))
      (is (false? (:closed? (:session first-close))))
      (is (true? (:closing? (:session first-close))))
      (is (false? (:closed? @arb)))
      (is (true? (:frozen? @arb)))
      ;; Retry close! now that the in-flight submission has settled
      (let [second-close (cf/close! (:session first-close))]
        (is (= ::flow/ok (:outcome second-close)))
        (is (= :proven (:teardown (:device second-close))))
        (is (true? (:torn-down? (:device second-close))))
        (is (true? (:closed? (:session second-close))))
        (is (not (:closing? (:session second-close))))
        (is (true? (:closed? @arb)))))))


(deftest shared-lease-serializes-independent-arbiters-with-same-writer-id
  (testing "two independent arbiters sharing writer-id and lease cannot concurrently reserve or reuse the same request fence"
    (let [host (mock-host (configured-mock 4))
          base-exec (:execute (:options host))
          arb2-holder (atom nil)
          mid-flight-result (atom nil)
          exec-count (atom 0)
          arb1 (cf/open-arbiter
                 (assoc (:options host)
                        :writer-id :writer/shared
                        :execute (fn [device command]
                                   (swap! exec-count inc)
                                   ;; While arb1 holds the shared lease slot, arb2 with the
                                   ;; SAME writer-id and shared lease attempts to submit
                                   (when (nil? @mid-flight-result)
                                     (reset! mid-flight-result
                                             (physics @arb2-holder 2 [phys-program])))
                                   (base-exec device command))))
          arb2 (cf/open-arbiter (assoc (:options host) :writer-id :writer/shared))
          _ (reset! arb2-holder arb2)
          r1 (physics arb1 1 [phys-program])]
      (is (= :ok (:status r1)))
      (is (= 1 @exec-count) "only arb1 executed against request [2 0]")
      (is (= {:status :refused :reason :busy :retry? true} @mid-flight-result)
          "arb2 saw the shared lease slot busy while arb1 was in-flight")
      ;; Once arb1 settles and advances the shared fence to [2 0], arb2's stale
      ;; local fence [1 0] fails closed with :stale-authority
      (let [after (physics arb2 2 [phys-program])]
        (is (= :refused (:status after)))
        (is (= :stale-authority (:reason after)))
        (is (true? (:frozen? @arb2)))
        (is (= 1 @exec-count)))))
  #?(:clj
     (testing "concurrent threads on two independent arbiters with same writer-id execute at most once"
       (let [host (mock-host (configured-mock 4))
             base-exec (:execute (:options host))
             executed (atom 0)
             ready (java.util.concurrent.CountDownLatch. 2)
             go (java.util.concurrent.CountDownLatch. 1)
             arb1 (cf/open-arbiter
                    (assoc (:options host)
                           :writer-id :writer/shared
                           :execute (fn [device command]
                                      (swap! executed inc)
                                      (Thread/sleep 20)
                                      (base-exec device command))))
             arb2 (cf/open-arbiter
                    (assoc (:options host)
                           :writer-id :writer/shared
                           :execute (fn [device command]
                                      (swap! executed inc)
                                      (Thread/sleep 20)
                                      (base-exec device command))))
             f1 (future (.countDown ready) (.await go) (physics arb1 1 [phys-program]))
             f2 (future (.countDown ready) (.await go) (physics arb2 2 [phys-program]))
             _ (.await ready)
             _ (.countDown go)
             results [(deref f1 5000 ::timeout) (deref f2 5000 ::timeout)]]
         (is (not-any? #(= ::timeout %) results))
         (is (= 1 (count (filter #(= :ok (:status %)) results)))
             "exactly one arbiter succeeded against the request fence")
         (is (= 1 (count (filter #(= :refused (:status %)) results))))
         (is (= 1 @executed) "device executed the request fence exactly once"))))
  (testing "epoch fencing across independent arbiters sharing a lease"
    (let [host (mock-host (configured-mock 4))
          arb1 (cf/open-arbiter (assoc (:options host) :writer-id :writer/shared))
          arb2 (cf/open-arbiter (assoc (:options host) :writer-id :writer/shared))
          m5 (configured-mock 5)]
      (is (= :ok (:status (physics arb1 1 [phys-program]))))
      (reset! (:state host) m5)
      (is (= {:status :ok :epoch 5 :frozen? true}
             (cf/reconcile! arb1 {:epoch 5 :device (:boundary m5)})))
      ;; arb2 on epoch 4 cannot submit or reconcile to the already-claimed epoch 5
      (is (= :stale-epoch (:reason (physics arb2 2 [phys-pass]))))
      (is (= :stale-epoch (:reason (cf/reconcile! arb2 {:epoch 5 :device (:boundary m5)}))))
      ;; Opening a new arbiter on epoch 4 against an epoch-5 shared lease fails closed
      (is (= :stale-epoch
             (:reason (throws #(cf/open-arbiter (assoc (:options host) :writer-id :writer/shared))))))))
  (testing "omitting :lease fails closed for host-backed or already-claimed devices"
    (let [host (mock-host (configured-mock 4))
          bare (cf/open-arbiter {:device (:boundary (configured-mock 4)) :writer-id :w})]
      (is (= :missing-lease
             (:reason (throws #(cf/open-arbiter (-> (:options host)
                                                    (dissoc :lease)
                                                    (assoc :writer-id :w)))))))
      (is (= :missing-lease
             (:reason (throws #(cf/open-arbiter {:device (:device @bare) :writer-id :w}))))))))


(deftest duplicate-attempt-protection-independent-of-bounded-history
  (testing "with :history-bytes 1 discarding attempt records, resubmitting the same attempt is still rejected"
    (let [host (mock-host (configured-mock 4))
          arb (cf/open-arbiter (assoc (:options host)
                                      :writer-id :arbiter/primary
                                      :history-bytes 1))
          frame (display-frame (seed-ready (cf/open {:epoch 4 :arbiter arb})) 1)
          plan (:plan frame)
          attempt (:attempt-id (:selection plan))
          submit (fn [p]
                   (cf/submit-display! arb {:writer-id :arbiter/primary :epoch 4
                                            :attempt-id attempt :plan p}))]
      (is (= :ok (:status (submit plan))))
      (is (empty? (cf/attempts arb)) "attempt record was discarded under :history-bytes 1")
      (is (= 1 (get-in @arb [:counts :display])))
      ;; Same attempt + same plan -> :duplicate-attempt, not re-executed, not fenced
      (let [dup (submit plan)]
        (is (= :refused (:status dup)))
        (is (= :duplicate-attempt (:reason dup)))
        (is (= attempt (:attempt-id dup)))
        (is (false? (:frozen? @arb)))
        (is (= 1 (get-in @arb [:counts :display]))))
      ;; Same attempt + different plan -> :attempt-conflict, fences arbiter
      (let [conflict (submit (assoc-in plan [:steps 0 :ops] [:tampered-op]))]
        (is (= :refused (:status conflict)))
        (is (= :attempt-conflict (:reason conflict)))
        (is (= attempt (:attempt-id conflict)))
        (is (true? (:frozen? @arb)))
        (is (= :attempt-conflict (:freeze-reason @arb)))
        (is (= 1 (get-in @arb [:counts :display])))))))


(deftest egress-admission-enforces-generation-bounds-and-preserves-lifecycle-progress
  (testing "repeated evicting device-fact inputs during an open tick cannot bypass generation bounds via egress"
    (let [gen-events 4
          gen-bytes 512
          s (cf/open {:epoch 4
                      :generation-events gen-events
                      :generation-bytes gen-bytes})
          ;; Open a tick so rotation is deferred until a frame boundary
          {:keys [session]} (drive s [[:cadence 1 base-tick]])
          _ (is (some? (:tick (cf/composer-state session))))
          ;; Flood 30 evicting device-fact inputs + an oversized fact while tick is open
          after-flood
          (reduce (fn [acc i]
                    (:session (drive acc [[:facts i {:event i :tag "fact"}]])))
                  session
                  (range 1 31))
          after-oversized
          (:session (drive after-flood
                           [[:facts 31 {:event 31 :blob (apply str (repeat 600 "x"))}]]))
          res (cf/residency after-oversized)
          output-slots (get (:streams res) cf/output-channel 0)]
      ;; Complete output log stayed strictly within generation bounds BEFORE append
      (is (<= output-slots gen-events) "egress log never grew past soft generation-events on :facts flood")
      (is (<= (:events (:generation res)) (* 2 gen-events)))
      (is (<= (:bytes (:generation res)) (* 2 gen-bytes)))
      (is (some? (:tick (cf/composer-state after-oversized)))
          "open tick remained intact during egress pressure")
      ;; Lifecycle progress is preserved under pressure: :latch closes the open tick and rotates
      (let [{:keys [session]} (drive after-oversized
                                     [[:latch 1 {:now-us [6333 0] :tracking-tail 82}]])]
        (is (nil? (:tick (cf/composer-state session))) "tick closed cleanly under egress pressure")
        (is (= 1 (:index (:generation session))) "generation rotated once frame boundary closed")
        (is (zero? (:events (:generation session))))
        (is (zero? (:bytes (:generation session))))
        (is (= ::flow/ok (:outcome (cf/close! session))))))))


(deftest refusal-reporting-is-independent-of-retained-diagnostics
  (testing "with :history-bytes 1 discarding all refusals, exact committed refusal decision is still returned"
    (let [host (mock-host (configured-mock 4))
          arb (cf/open-arbiter (assoc (:options host)
                                      :writer-id :arbiter/primary
                                      :history-bytes 1))
          competing (cf/submit-physics! arb {:writer-id :arbiter/rogue :epoch 4
                                             :tick 1 :commands [phys-program]})
          stale (cf/submit-physics! arb {:writer-id :arbiter/primary :epoch 99
                                         :tick 1 :commands [phys-program]})
          mismatch (cf/submit-display! arb {:writer-id :arbiter/primary :epoch 4
                                            :attempt-id nil :plan {:commands []}})]
      (is (empty? (cf/rejected arb)) "all refusals were discarded by :history-bytes 1")
      (is (= {:status :refused :reason :competing-writer
              :owner :arbiter/primary :attempted :arbiter/rogue :frozen? false}
             competing))
      (is (= {:status :refused :reason :stale-epoch
              :current-epoch 4 :epoch 99 :frozen? false}
             stale))
      (is (= :attempt-mismatch (:reason mismatch)))
      (is (= :refused (:status mismatch)))))
  (testing "oversized refusal discarded after an earlier retained refusal does not return the earlier refusal"
    (let [host (mock-host (configured-mock 4))
          small-refusal {:reason :stale-epoch :current-epoch 4 :epoch 3}
          cap (+ (c/canonical-byte-size small-refusal) 8)
          arb (cf/open-arbiter (assoc (:options host)
                                      :writer-id :arbiter/primary
                                      :history-bytes cap))
          first-ref (cf/submit-physics! arb {:writer-id :arbiter/primary :epoch 3
                                             :tick 1 :commands [phys-program]})
          huge-writer (keyword "rogue" (apply str (repeat 200 "w")))
          second-ref (cf/submit-physics! arb {:writer-id huge-writer :epoch 4
                                              :tick 2 :commands [phys-program]})]
      (is (= :stale-epoch (:reason first-ref)))
      (is (= 1 (count (cf/rejected arb))) "only the first small refusal fits in diagnostics")
      (is (= :stale-epoch (:reason (first (cf/rejected arb)))))
      ;; The oversized second refusal was discarded from :rejected, yet still returns its exact decision
      (is (= :refused (:status second-ref)))
      (is (= :competing-writer (:reason second-ref)))
      (is (= huge-writer (:attempted second-ref))))))


(deftest freeze-and-recovery-enforced-through-shared-lease
  (testing "freezing one arbiter blocks a sibling sharing its writer-id and lease"
    (let [host (mock-host (configured-mock 4))
          arb1 (cf/open-arbiter (assoc (:options host) :writer-id :writer/shared))
          arb2 (cf/open-arbiter (assoc (:options host) :writer-id :writer/shared))]
      (is (= {:status :frozen :reason :device-gap} (cf/freeze! arb1 :device-gap)))
      (is (true? (:frozen? @(:lease host))))
      (is (= :device-gap (:freeze-reason @(:lease host))))
      (let [phys (physics arb2 1 [phys-program])
            claim (cf/claim-writer! arb2 :writer/shared nil)]
        (is (= :refused (:status phys)))
        (is (= :frozen-reconcile-required (:reason phys)))
        (is (= :device-gap (:freeze-reason phys)))
        (is (true? (:frozen? phys)))
        (is (= :refused (:status claim)))
        (is (= :frozen-reconcile-required (:reason claim)))
        (is (= :device-gap (:freeze-reason claim))))))
  (testing "handoff failure on one arbiter freezes the shared lease for siblings until recovery is confirmed"
    (let [policy (atom :accept)
          host (mock-host (configured-mock 4) (fn [_] {:submit @policy}))
          arb1 (cf/open-arbiter (assoc (:options host) :writer-id :writer/shared))
          arb2 (cf/open-arbiter (assoc (:options host) :writer-id :writer/shared))]
      (is (= :ok (:status (physics arb1 0 [phys-program]))))
      (reset! policy :transport-error)
      (let [failed (physics arb1 1 [phys-pass])]
        (is (= :failed (:status failed)))
        (is (= :uncertain-handoff (:reason failed)))
        (is (true? (:frozen? @(:lease host)))))
      ;; A fresh sibling opened against the current device value still sees the shared freeze
      (let [arb3 (cf/open-arbiter (assoc (:options host)
                                         :writer-id :writer/shared
                                         :device (:boundary @(:state host))))
            r2 (physics arb2 2 [phys-pass])
            r3 (physics arb3 3 [phys-pass])]
        (is (= :frozen-reconcile-required (:reason r2)))
        (is (= :uncertain-handoff (:freeze-reason r2)))
        (is (= :frozen-reconcile-required (:reason r3)))
        (is (= :uncertain-handoff (:freeze-reason r3))))
      ;; Reconciling arb1 to epoch 5 keeps the shared lease fenced for recovery until confirm-recovery!
      (let [m5 (configured-mock 5)
            _ (reset! policy :accept)
            _ (reset! (:state host) m5)
            _ (is (= {:status :ok :epoch 5 :frozen? true}
                     (cf/reconcile! arb1 {:epoch 5 :device (:boundary m5)})))
            arb5-sibling (cf/open-arbiter (assoc (:options host)
                                                 :writer-id :writer/shared
                                                 :device (:boundary m5)))]
        (is (= :stale-epoch (:reason (physics arb2 4 [phys-pass]))))
        (is (= :frozen-reconcile-required (:reason (physics arb5-sibling 5 [phys-program]))))
        (is (= :recovery (:freeze-reason (physics arb5-sibling 5 [phys-program]))))
        ;; Confirming recovery lifts the shared freeze so the epoch-5 sibling can submit
        (is (= {:status :ok :epoch 5 :frozen? false} (cf/confirm-recovery! arb1 5)))
        (is (false? (:frozen? @(:lease host))))
        (is (= :ok (:status (physics arb5-sibling 6 [phys-program]))))))))


(deftest stale-teardown-cannot-bypass-epoch-or-fence-fencing
  (testing "epoch-4 arbiter cannot reserve teardown or close a shared epoch-5 lease"
    (let [host (mock-host (configured-mock 4))
          arb4 (cf/open-arbiter (assoc (:options host) :writer-id :writer/shared))
          arb5 (cf/open-arbiter (assoc (:options host) :writer-id :writer/shared))
          _ (is (= :ok (:status (physics arb5 1 [phys-program]))))
          m5 (configured-mock 5)
          _ (reset! (:state host) m5)
          _ (is (= {:status :ok :epoch 5 :frozen? true}
                   (cf/reconcile! arb5 {:epoch 5 :device (:boundary m5)})))
          _ (is (= {:status :ok :epoch 5 :frozen? false} (cf/confirm-recovery! arb5 5)))
          stale-td (cf/teardown-device! arb4)]
      (is (= :refused (:teardown stale-td)))
      (is (= :stale-epoch (:reason stale-td)))
      (is (not (:retry? stale-td)))
      (is (false? (:closed? @(:lease host))))
      (is (= 5 (:epoch @(:lease host))))
      ;; Epoch-5 arbiter continues operating cleanly on the unclosed lease
      (is (= :ok (:status (physics arb5 2 [phys-program]))))
      ;; Closing from epoch-5 succeeds, and a second epoch-5 teardown is refused as :closed
      (let [arb5-stale-fence (cf/open-arbiter (assoc (:options host)
                                                     :writer-id :writer/shared
                                                     :device (:boundary m5)))
            stale-fence-td (cf/teardown-device! arb5-stale-fence)]
        (is (= :refused (:teardown stale-fence-td)))
        (is (= :stale-authority (:reason stale-fence-td)))
        (is (false? (:closed? @(:lease host))))
        (let [good-td (cf/teardown-device! arb5)]
          (is (= :proven (:teardown good-td)))
          (is (true? (:closed? @(:lease host))))
          (is (= :closed (:reason (cf/teardown-device! arb5-stale-fence)))))))))


(deftest attempt-deduplication-enforced-across-reopened-arbiters-per-epoch
  (testing "reopening an arbiter against the current shared device cannot replay attempt [1 0]"
    (let [host (mock-host (configured-mock 4))
          arb1 (cf/open-arbiter (assoc (:options host) :writer-id :writer/shared))
          frame (display-frame (seed-ready (cf/open {:epoch 4 :arbiter arb1})) 1)
          plan (:plan frame)
          attempt (:attempt-id (:selection plan))
          d1 (cf/submit-display! arb1 {:writer-id :writer/shared :epoch 4
                                       :attempt-id attempt :plan plan})]
      (is (= :ok (:status d1)))
      (is (= [[2 0]] (:requests (:receipt d1))))
      ;; Reopen a brand new arbiter against the live shared device (current fence [2 0])
      (let [arb2 (cf/open-arbiter (assoc (:options host)
                                         :writer-id :writer/shared
                                         :device (:boundary @(:state host))))
            dup (cf/submit-display! arb2 {:writer-id :writer/shared :epoch 4
                                          :attempt-id attempt :plan plan})]
        (is (= :refused (:status dup)))
        (is (= :duplicate-attempt (:reason dup)))
        (is (= attempt (:attempt-id dup)))
        (is (= [2 0] (:last-request (:boundary @(:state host))))
            "no request [3 0] was executed on the device")
        (is (false? (:frozen? @arb2)))
        (is (false? (:frozen? @(:lease host))))
        ;; Re-submitting the same attempt-id with a different plan is an :attempt-conflict that freezes the shared lease
        (let [conflict (cf/submit-display! arb2 {:writer-id :writer/shared :epoch 4
                                                 :attempt-id attempt
                                                 :plan (assoc-in plan [:steps 0 :ops] [:tampered])})]
          (is (= :refused (:status conflict)))
          (is (= :attempt-conflict (:reason conflict)))
          (is (true? (:frozen? @arb2)))
          (is (true? (:frozen? @(:lease host))))
          (is (= :frozen-reconcile-required (:reason (physics arb1 1 [phys-program]))))))))
  (testing "epoch advance resets shared attempt high-water mark while stale attempts on same epoch fail"
    (let [host (mock-host (configured-mock 4))
          arb1 (cf/open-arbiter (assoc (:options host) :writer-id :writer/shared))
          session (seed-ready (cf/open {:epoch 4 :arbiter arb1}))
          f1 (display-frame session 1)
          f2 (display-frame (:session f1) 2)
          _ (is (= :ok (:status (cf/submit-display! arb1 {:writer-id :writer/shared :epoch 4
                                                          :attempt-id [1 0] :plan (:plan f1)}))))
          _ (is (= :ok (:status (cf/submit-display! arb1 {:writer-id :writer/shared :epoch 4
                                                          :attempt-id [2 0] :plan (:plan f2)}))))
          arb2 (cf/open-arbiter (assoc (:options host)
                                       :writer-id :writer/shared
                                       :device (:boundary @(:state host))))
          stale (cf/submit-display! arb2 {:writer-id :writer/shared :epoch 4
                                          :attempt-id [1 0] :plan (:plan f1)})]
      (is (= :refused (:status stale)))
      (is (= :stale-attempt (:reason stale)))
      (is (= [2 0] (:last-attempt stale)))
      ;; Advancing to epoch 5 resets shared attempt deduplication so [1 0] can present on epoch 5
      (let [m5 (configured-mock 5)
            _ (reset! (:state host) m5)
            {:keys [session arbiter-result]}
            (cf/reconcile-session! (:session f2) {:epoch 5 :device (:boundary m5)})
            frame5 (frame-on-recovered-epoch session 1)]
        (is (= {:status :ok :epoch 5 :frozen? false} arbiter-result))
        (is (= :ok (:status frame5)))
        (is (= [1 0] (:attempt-id frame5)))
        (is (= ::flow/ok (:outcome (cf/close! (:session frame5)))))))))


(deftest egress-admission-preserves-control-evidence-and-lifecycle-progress
  (testing "with :generation-bytes 8, explicit device gap freezes both composer and arbiter and recovers"
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          session (cf/open {:epoch 4 :generation-bytes 8 :arbiter arb})
          {:keys [session outputs]}
          (drive session [[:facts 1 {:kind :gap :reason :explicit-gap}]])]
      (is (= [[:gap :device-gap] [:fault :gap]] (gap-and-faults outputs))
          "gap and fault control outputs were preserved despite :generation-bytes 8")
      (is (true? (:frozen? (cf/stage-state session))))
      (is (= :device-gap (:freeze-reason (cf/stage-state session))))
      (is (true? (:frozen? @arb)))
      (is (= :device-gap (:freeze-reason @arb)))
      (is (true? (:frozen? @(:lease host))))
      (is (= :frozen-reconcile-required (:reason (physics arb 1 [phys-program]))))
      (let [m5 (configured-mock 5)
            _ (reset! (:state host) m5)
            {:keys [session arbiter-result]}
            (cf/reconcile-session! session {:epoch 5 :device (:boundary m5)})]
        (is (= {:status :ok :epoch 5 :frozen? false} arbiter-result))
        (is (false? (:frozen? (cf/stage-state session))))
        (is (false? (:frozen? @arb)))
        (is (= :ok (:status (physics arb 2 [phys-program]))))
        (is (= ::flow/ok (:outcome (cf/close! session)))))))
  (testing "two candidate events during an open tick with :generation-events 2 exhaust data-plane without blocking :loss, :recover, or close!"
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          s (cf/open {:epoch 4 :generation-events 2 :arbiter arb})
          {:keys [session]} (drive s [[:cadence 1 base-tick]
                                      [:candidate 1 {}]
                                      [:candidate 2 {}]])]
      (is (some? (:tick (cf/composer-state session))))
      (is (= 4 (:events (:generation session))))
      (is (= {:reason :generation-exhausted :port :candidate}
             (select-keys (throws #(cf/publish! session [:candidate 3 {}])) [:reason :port])))
      ;; :loss and :recover progress cleanly and reconcile/close without hitting :generation-exhausted
      (let [m5 (configured-mock 5)
            _ (reset! (:state host) m5)
            {:keys [session outputs arbiter-result]}
            (cf/reconcile-session! session {:epoch 5 :device (:boundary m5)})]
        (is (= {:status :ok :epoch 5 :frozen? false} arbiter-result))
        (is (some #(= :cancel (first %)) outputs))
        (is (some #(= [:recovered 5] %) outputs))
        (is (nil? (:tick (cf/composer-state session))))
        (is (false? (:frozen? (cf/stage-state session))))
        (is (= ::flow/ok (:outcome (cf/close! session)))))))
  (testing "open tick with :generation-events 2 and two candidates still admits :latch and rotates"
    (let [s (cf/open {:epoch 4 :generation-events 2})
          {:keys [session]} (drive s [[:cadence 1 base-tick]
                                      [:candidate 1 {}]
                                      [:candidate 2 {}]])
          {:keys [session outputs]} (drive session [[:latch 1 {:now-us [6333 0] :tracking-tail 82}]])]
      (is (= [[:skipped :selection]] outputs))
      (is (nil? (:tick (cf/composer-state session))))
      (is (= 1 (:index (:generation session))))
      (is (zero? (:events (:generation session))))
      (is (= ::flow/ok (:outcome (cf/close! session)))))))


(deftest sustained-control-pressure-bounds-residency-and-preserves-progress
  (testing "open tick with 100 :release and 100 explicit :gap events bounds lifecycle, outputs, and reported residency"
    (let [host (mock-host (configured-mock 4))
          arb (cf/open-arbiter (assoc (:options host) :writer-id :writer/shared))
          sibling (cf/open-arbiter (assoc (:options host) :writer-id :writer/shared))
          gen-events 4
          gen-bytes 1024
          s (cf/open {:epoch 4
                      :generation-events gen-events
                      :generation-bytes gen-bytes
                      :arbiter arb})
          {:keys [session]} (drive s [[:cadence 1 base-tick]
                                      [:grant 1 grant]])
          after-releases
          (reduce (fn [acc i]
                    (:session (drive acc [[:release i {:token :credit}]])))
                  session
                  (range 1 101))
          after-gaps
          (reduce (fn [acc i]
                    (:session (drive acc [[:facts i {:kind :gap :reason (str "gap-" i)}]])))
                  after-releases
                  (range 1 101))
          res (cf/residency after-gaps)
          limits (:limits res)
          budget @(:generation-budget after-gaps)
          lifecycle-slots (get-in res [:streams :cadence/lifecycle] 0)
          output-slots (get-in res [:streams cf/output-channel] 0)
          max-total-events (+ (* 2 gen-events) (:control-events limits))
          max-total-bytes (+ (* 2 gen-bytes) (:control-bytes limits))]
      (is (<= lifecycle-slots max-total-events)
          "lifecycle stream entries stayed bounded under 100 :release events")
      (is (<= output-slots max-total-events)
          "output stream entries stayed bounded under 100 explicit :gap events")
      (is (= (+ (:events budget) (:control-events budget))
             (:events (:generation res)))
          "reported generation :events includes control events")
      (is (= (+ (:bytes budget) (:control-bytes budget))
             (:bytes (:generation res)))
          "reported generation :bytes includes control bytes")
      (is (<= (:events (:generation res)) max-total-events))
      (is (<= (:bytes (:generation res)) max-total-bytes))
      (is (<= (:control-events budget) (:control-events limits)))
      (is (<= (:control-bytes budget) (:control-bytes limits)))
      (is (pos? (:dropped-control-ingress budget)))
      ;; First freeze/gap transition was recorded and fenced on the shared lease
      (is (true? (:frozen? (cf/stage-state after-gaps))))
      (is (= :device-gap (:freeze-reason (cf/stage-state after-gaps))))
      (is (= :gap (:fault (cf/composer-state after-gaps))))
      (is (= {:device-gap 1} (:gap-counts (cf/stage-state after-gaps))))
      (is (true? (:frozen? @arb)))
      (is (true? (:frozen? @(:lease host))))
      (is (= :frozen-reconcile-required (:reason (physics sibling 1 [phys-program]))))
      ;; Safe recovery/rotation and close! both work cleanly under control saturation
      (let [m5 (configured-mock 5)
            _ (reset! (:state host) m5)
            {:keys [session rotated? arbiter-result]}
            (cf/reconcile-session! after-gaps {:epoch 5 :device (:boundary m5)})]
        (is (true? rotated?))
        (is (= 1 (:index (:generation session))))
        (is (= {:status :ok :epoch 5 :frozen? false} arbiter-result))
        (is (false? (:frozen? (cf/stage-state session))))
        (is (= ::flow/ok (:outcome (cf/close! session)))))
      ;; Safe direct close!/abort on an open-tick saturated session closes cleanly
      (let [s2 (cf/open {:epoch 4 :generation-events 4 :generation-bytes 1024})
            {:keys [session]} (drive s2 [[:cadence 1 base-tick]])
            s2-releases (reduce (fn [acc i] (:session (drive acc [[:release i {:token :credit}]])))
                                session
                                (range 1 101))
            s2-gaps (reduce (fn [acc i] (:session (drive acc [[:facts i {:kind :gap}]])))
                            s2-releases
                            (range 1 101))
            closed (cf/close! s2-gaps)]
        (is (= ::flow/ok (:outcome closed)))
        (is (true? (:closed? (:session closed))))))
    (testing "open tick with 100 :release events alone still allows :latch to close the frame and rotate"
      (let [s (cf/open {:epoch 4 :generation-events 2 :generation-bytes 1024})
            {:keys [session]} (drive s [[:cadence 1 base-tick]])
            saturated (reduce (fn [acc i]
                                (:session (drive acc [[:release i {:token (keyword (str "t" i))}]])))
                              session
                              (range 1 101))
            _ (is (zero? (:events (:generation saturated))))
            {:keys [session outputs]}
            (drive saturated [[:latch 1 {:now-us [6333 0] :tracking-tail 82}]])]
        (is (= [[:skipped :selection]] outputs))
        (is (nil? (:tick (cf/composer-state session))))
        (is (= 1 (:index (:generation session))))
        (is (zero? (:events (:generation session))))
        (is (= ::flow/ok (:outcome (cf/close! session))))))))


(deftest complete-retention-explicit-device-gap-freezes-exhausted-generation
  (testing "with :device-retention :complete and exhausted :facts budget, [:facts 1 {:kind :gap}] freezes composer and shared lease"
    (let [host (mock-host (configured-mock 4))
          arb (cf/open-arbiter (assoc (:options host) :writer-id :writer/shared))
          sibling (cf/open-arbiter (assoc (:options host) :writer-id :writer/shared))
          s (cf/open {:epoch 4
                      :device-retention :complete
                      :generation-events 4
                      :generation-bytes 8192
                      :arbiter arb})
          exhausted (reduce (fn [acc i]
                              (cf/publish! acc [:facts (inc i) {:e i}]))
                            s
                            (range 8))]
      (is (= 8 (:events (:generation exhausted))))
      (is (= :generation-exhausted
             (:reason (throws #(cf/publish! exhausted [:facts 9 {:e 9}])))))
      (let [{:keys [session outputs]} (drive exhausted [[:facts 1 {:kind :gap}]])
            refused (physics sibling 1 [phys-program])]
        (is (= [[:gap :device-gap] [:fault :gap]] (gap-and-faults outputs)))
        (is (true? (:frozen? (cf/stage-state session))))
        (is (= :device-gap (:freeze-reason (cf/stage-state session))))
        (is (= :gap (:fault (cf/composer-state session))))
        (is (true? (:frozen? @arb)))
        (is (= :device-gap (:freeze-reason @arb)))
        (is (true? (:frozen? @(:lease host))))
        (is (= :frozen-reconcile-required (:reason refused)))
        (is (= :device-gap (:freeze-reason refused)))
        (let [m5 (configured-mock 5)
              _ (reset! (:state host) m5)
              {:keys [session arbiter-result]}
              (cf/reconcile-session! session {:epoch 5 :device (:boundary m5)})]
          (is (= {:status :ok :epoch 5 :frozen? false} arbiter-result))
          (is (false? (:frozen? (cf/stage-state session))))
          (is (= :stale-epoch (:reason (physics sibling 2 [phys-program]))))
          (is (= :ok (:status (physics arb 2 [phys-program]))))
          (is (= ::flow/ok (:outcome (cf/close! session))))))))
  (testing "with :device-retention :complete and generation exhausted via :candidate, [:facts 1 {:kind :gap}] freezes immediately"
    (let [host (mock-host (configured-mock 4))
          arb (cf/open-arbiter (assoc (:options host) :writer-id :writer/shared))
          sibling (cf/open-arbiter (assoc (:options host) :writer-id :writer/shared))
          s (cf/open {:epoch 4
                      :device-retention :complete
                      :generation-events 4
                      :generation-bytes 8192
                      :arbiter arb})
          exhausted (reduce (fn [acc i]
                              (cf/publish! acc [:candidate (inc i) {}]))
                            s
                            (range 8))]
      (is (= 8 (:events (:generation exhausted))))
      (is (= :generation-exhausted
             (:reason (throws #(cf/publish! exhausted [:facts 1 {:e 9}])))))
      (let [{:keys [session outputs]} (drive exhausted [[:facts 1 {:kind :gap}]])
            refused (physics sibling 1 [phys-program])]
        (is (= [[:gap :device-gap] [:fault :gap]] (gap-and-faults outputs)))
        (is (true? (:frozen? (cf/stage-state session))))
        (is (= :gap (:fault (cf/composer-state session))))
        (is (= :frozen-reconcile-required (:reason refused)))
        (is (= ::flow/ok (:outcome (cf/close! session))))))))


(deftest active-grant-release-never-silently-dropped-under-control-saturation
  (testing "100 unrelated no-op :release events do not consume control capacity, and [:release 101 {:token :credit}] releases active :credit"
    (doseq [mode [:pumped :unpumped]]
      (let [s (cf/open {:epoch 4 :generation-events 4 :generation-bytes 1024})
            {:keys [session]} (drive s [[:cadence 1 base-tick]
                                        [:grant 1 grant]])
            _ (is (contains? (:grants (cf/composer-state session)) :credit))
            saturated (reduce (fn [acc i]
                                (let [ev [:release i {:token (keyword (str "unrelated-" i))}]]
                                  (if (= mode :pumped)
                                    (:session (drive acc [ev]))
                                    (cf/publish! acc ev))))
                              session
                              (range 1 101))
            budget @(:generation-budget saturated)
            _ (is (zero? (:control-events budget)))
            _ (is (zero? (:control-bytes budget)))
            {:keys [session]} (drive saturated [[:release 101 {:token :credit}]])]
        (is (not (contains? (:grants (cf/composer-state session)) :credit))
            (str "active :credit grant must be released (" mode ")"))
        (is (= ::flow/ok (:outcome (cf/close! session)))))))
  (testing "genuine active-grant :release past an exhausted control cap throws :control-budget-exhausted instead of silently succeeding"
    (let [s (cf/open {:epoch 4 :generation-events 2 :generation-bytes 512})
          {:keys [session]} (drive s [[:grant 1 grant]
                                      [:cadence 1 base-tick]
                                      [:candidate 1 {}]
                                      [:candidate 2 {}]
                                      [:candidate 3 {}]])
          exhausted (reduce (fn [acc i]
                              (-> acc
                                  (cf/publish! [:cadence (inc i) base-tick])
                                  (cf/publish! [:latch (inc i) {:now-us [6333 0] :tracking-tail 82}])))
                            session
                            (range 1 3))
          err (throws #(cf/publish! exhausted [:release 101 {:token :credit}]))]
      (is (= :control-budget-exhausted (:reason err)))
      (is (= :release (:port err)))
      (is (contains? (:grants (cf/composer-state exhausted)) :credit))
      (is (= ::flow/ok (:outcome (cf/close! exhausted)))))))


(deftest bounded-control-pressure-recovery-never-stalls
  (testing "with :generation-events 2 :generation-bytes 512 :device-retention :complete and exhausted open tick, explicit gap + reconcile-session! recovers cleanly"
    (doseq [gap-value [{:kind :gap :reason (apply str (repeat 400 "x"))}
                       {:kind :gap}]]
      (let [host (mock-host (configured-mock 4))
            arb (cf/open-arbiter (assoc (:options host) :writer-id :writer/shared))
            sibling (cf/open-arbiter (assoc (:options host) :writer-id :writer/shared))
            s (cf/open {:epoch 4
                        :device-retention :complete
                        :generation-events 2
                        :generation-bytes 512
                        :arbiter arb})
            {:keys [session]} (drive s [[:cadence 1 base-tick]
                                        [:candidate 1 {}]
                                        [:candidate 2 {}]
                                        [:candidate 3 {}]
                                        [:candidate 4 {}]])
            _ (is (some? (:tick (cf/composer-state session))))
            _ (is (= :generation-exhausted
                     (:reason (throws #(cf/publish! session [:candidate 5 {}])))))
            {:keys [session outputs]} (drive session [[:facts 1 gap-value]])]
        (is (true? (:frozen? (cf/stage-state session))))
        (is (= :device-gap (:freeze-reason (cf/stage-state session))))
        (is (true? (:frozen? @arb)))
        (is (true? (:frozen? @(:lease host))))
        (is (= :frozen-reconcile-required (:reason (physics sibling 1 [phys-program]))))
        (is (some #(= [:fault :gap] %) outputs))
        (let [m5 (configured-mock 5)
              _ (reset! (:state host) m5)
              {:keys [session rotated? arbiter-result]}
              (cf/reconcile-session! session {:epoch 5 :device (:boundary m5)})]
          (is (true? rotated?))
          (is (= 1 (:index (:generation session))))
          (is (= 5 (:epoch (cf/composer-state session))))
          (is (= 5 (:epoch @arb)))
          (is (false? (:frozen? (cf/stage-state session))))
          (is (false? (:frozen? @arb)))
          (is (false? (:frozen? @(:lease host))))
          (is (= {:status :ok :epoch 5 :frozen? false} arbiter-result))
          (is (= :ok (:status (physics arb 2 [phys-program]))))
          (is (= ::flow/ok (:outcome (cf/close! session))))))))
  (testing "even with control reserve 100% saturated, bounded abort-and-rotate reconciles and unfreezes composer, arbiter, and shared lease"
    (let [host (mock-host (configured-mock 4))
          arb (cf/open-arbiter (assoc (:options host) :writer-id :writer/shared))
          s (cf/open {:epoch 4
                      :device-retention :complete
                      :generation-events 2
                      :generation-bytes 512
                      :arbiter arb})
          {:keys [session]} (drive s [[:cadence 1 base-tick]
                                      [:candidate 1 {}]
                                      [:candidate 2 {}]
                                      [:candidate 3 {}]
                                      [:candidate 4 {}]])
          ;; Fill remaining control-events (up to max-control-events 8) before gap/loss
          saturated (reduce (fn [acc i]
                              (-> acc
                                  (cf/publish! [:cadence (inc i) base-tick])
                                  (cf/publish! [:latch (inc i) {:now-us [6333 0] :tracking-tail 82}])))
                            session
                            (range 1 3))
          ;; Re-open tick and fence arbiter on gap
          {:keys [session]} (drive saturated [[:cadence 10 base-tick]
                                              [:facts 1 {:kind :gap}]])
          _ (is (true? (:frozen? (cf/stage-state session))))
          m5 (configured-mock 5)
          _ (reset! (:state host) m5)
          {:keys [session outputs rotated? arbiter-result]}
          (cf/reconcile-session! session {:epoch 5 :device (:boundary m5)})]
      (is (true? rotated?))
      (is (= 1 (:index (:generation session))))
      (is (= 5 (:epoch (cf/composer-state session))))
      (is (= 5 (:epoch @arb)))
      (is (false? (:frozen? (cf/stage-state session))))
      (is (false? (:frozen? @arb)))
      (is (false? (:frozen? @(:lease host))))
      (is (= {:status :ok :epoch 5 :frozen? false} arbiter-result))
      (is (some #(= :cancel (first %)) outputs))
      (is (some #(= [:recovered 5] %) outputs))
      (is (= :ok (:status (physics arb 2 [phys-program]))))
      (is (= ::flow/ok (:outcome (cf/close! session)))))))


(deftest stale-release-does-not-coalesce-subsequent-valid-release
  (testing "after releasing and regranting :credit, stale [:release 1] + valid [:release 2] in one batch releases :credit"
    (let [s (cf/open {:epoch 4 :generation-events 8 :generation-bytes 2048})
          {:keys [session]} (drive s [[:grant 1 grant]
                                      [:release 1 {:token :credit}]
                                      [:grant 2 grant]])
          _ (is (contains? (:grants (cf/composer-state session)) :credit))
          _ (is (= 1 (get-in (cf/composer-state session) [:positions :release])))
          {:keys [session]} (drive session [[:release 1 {:token :credit}]
                                            [:release 2 {:token :credit}]])]
      (is (not (contains? (:grants (cf/composer-state session)) :credit))
          "valid release at pos=2 must not be coalesced by stale release at pos=1")
      (is (= 2 (get-in (cf/composer-state session) [:positions :release])))
      (is (= 1 (:dropped-control-ingress @(:generation-budget session))))
      (is (= ::flow/ok (:outcome (cf/close! session))))))
  (testing "unpumped [:grant 3] + stale [:release 1] + valid [:release 3] in one batch releases :credit"
    (let [s (cf/open {:epoch 4 :generation-events 8 :generation-bytes 2048})
          {:keys [session]} (drive s [[:grant 1 grant]
                                      [:release 2 {:token :credit}]])
          {:keys [session]} (drive session [[:grant 3 grant]
                                            [:release 1 {:token :credit}]
                                            [:release 3 {:token :credit}]])]
      (is (not (contains? (:grants (cf/composer-state session)) :credit)))
      (is (= 3 (get-in (cf/composer-state session) [:positions :release])))
      (is (= ::flow/ok (:outcome (cf/close! session)))))))


(deftest mandatory-authored-plan-handoff-never-dropped-under-tight-generation-bytes
  (testing ":generation-events 10 :generation-bytes 2048 with standard display fixture always emits :authored-plan for attempt [1 0]"
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          s (seed-ready (cf/open {:epoch 4
                                  :generation-events 10
                                  :generation-bytes 2048
                                  :arbiter arb}))
          {:keys [session selection plan]} (display-frame s 1)]
      (is (= [1 0] (:attempt-id selection)))
      (is (some? plan)
          "mandatory :authored-plan output must not be silently dropped when exceeding byte cap")
      (is (contains? (:pending (cf/composer-state session)) [1 0]))
      (let [dispatched (cf/dispatch! session [1 0])]
        (is (= :ok (:status dispatched)))
        (is (= :ok (:outcome dispatched)))
        (is (some #(= :bound (first %)) (:outputs dispatched)))
        (is (some #(= :settled (first %)) (:outputs dispatched)))
        (is (empty? (:pending (cf/composer-state (:session dispatched)))))
        (is (= ::flow/ok (:outcome (cf/close! (:session dispatched)))))))))


(deftest dispatch-settlement-never-stranded-under-saturated-control-capacity
  (testing "saturated general + critical control capacity with 12/16 slots occupied on an open tick preserves :latch capacity, rotates, and settles [1 0] cleanly"
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          ;; generation-events 4 => hard-events 8, max-control-events 8 (combined 16)
          s (seed-ready (cf/open {:epoch 4
                                  :generation-events 4
                                  :generation-bytes 8192
                                  :arbiter arb}))
          {:keys [session selection plan]} (display-frame s 1)
          _ (is (= [1 0] (:attempt-id selection)))
          _ (is (some? plan))
          _ (is (contains? (:pending (cf/composer-state session)) [1 0]))
          ;; Grant two tokens and open a tick (keeping frame-boundary? false so pump!
          ;; drains without rotating), then fill hard-events (8) and saturate both
          ;; :general and :critical control capacity (4) => 12/16 slots occupied.
          {:keys [session]} (drive session [[:grant 201 (assoc grant :epoch 4 :token :k1)]
                                            [:cadence 201 (assoc base-tick :frame 2
                                                                 :cutoff-us (c/deadline [0 0] 1)
                                                                 :predicted-us (c/deadline [0 0] 2))]])
          _ (is (some? (:tick (cf/composer-state session))))
          filled-data (loop [acc session
                             i 1]
                        (let [b @(:generation-budget acc)]
                          (if (>= (:events b) (:hard-events b))
                            acc
                            (recur (cf/publish! acc [:candidate (+ 10 i) {}])
                                   (inc i)))))
          saturated (-> filled-data
                        (cf/publish! [:admit 201 {:now-us [1000 0]}])
                        (cf/publish! [:admit 202 {:now-us [1000 0]}])
                        (cf/publish! [:release 201 {:token :k1}])
                        (cf/publish! [:release 202 {:token :credit}]))
          {:keys [session]} (cf/pump! saturated)
          gen-before (:index (:generation session))
          budget @(:generation-budget session)
          _ (is (= 12 (+ (:events budget) (:control-events budget))))
          _ (is (>= (:control-events budget) (:critical-control-events budget)))
          _ (is (= :control-budget-exhausted
                   (:reason (throws #(cf/publish! session [:admit 999 {:now-us [1000 0]}])))))
          ;; Taking 4 settlement slots at 12/16 would starve the open tick's :latch,
          ;; so dispatch! refuses BEFORE executing on the device.
          refused (cf/dispatch! session [1 0])]
      (is (= :refused (:status refused)))
      (is (= :control-budget-exhausted (:reason refused)))
      (is (zero? (count (cf/attempts arb)))
          "dispatch! must not execute on device when settlement would exhaust frame-closing :latch slots")
      (is (contains? (:pending (cf/composer-state (:session refused))) [1 0]))
      ;; Close the open tick with :latch (succeeding cleanly in the preserved slots),
      ;; rotate to a fresh generation, and then dispatch! succeeds cleanly.
      (let [tracking-tail (get-in (cf/composer-state (:session refused)) [:positions :tracking])
            latched (cf/pump! (cf/publish! (:session refused)
                                           [:latch 999 {:now-us [6333 0]
                                                        :tracking-tail tracking-tail}]))
            _ (is (nil? (:tick (cf/composer-state (:session latched)))))
            _ (is (= (inc gen-before) (:index (:generation (:session latched)))))
            res (cf/dispatch! (:session latched) [1 0])]
        (is (= :ok (:status res)))
        (is (= :ok (:outcome res)))
        (is (= [1 0] (:attempt-id res)))
        (is (some #(= :bound (first %)) (:outputs res)))
        (is (some #(= :settled (first %)) (:outputs res)))
        (is (empty? (:pending (cf/composer-state (:session res))))
            "presented attempt [1 0] must be fully settled and removed from :pending")
        (is (= 1 (count (cf/attempts arb))))
        (is (= ::flow/ok (:outcome (cf/close! (:session res))))))))
  (testing "saturated :general control capacity with room for both settlement and :latch settles [1 0] immediately and still allows :latch + rotate!"
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          s (seed-ready (cf/open {:epoch 4
                                  :generation-events 4
                                  :generation-bytes 8192
                                  :arbiter arb}))
          {:keys [session selection]} (display-frame s 1)
          _ (is (= [1 0] (:attempt-id selection)))
          {:keys [session]} (drive session [[:grant 201 (assoc grant :epoch 4 :token :k1)]
                                            [:cadence 201 (assoc base-tick :frame 2
                                                                 :cutoff-us (c/deadline [0 0] 1)
                                                                 :predicted-us (c/deadline [0 0] 2))]])
          filled-data (loop [acc session
                             i 1]
                        (let [b @(:generation-budget acc)]
                          (if (>= (:events b) (:hard-events b))
                            acc
                            (recur (cf/publish! acc [:candidate (+ 10 i) {}])
                                   (inc i)))))
          ;; Saturate :general control capacity (2 events => 10/16 total), leaving 6 slots
          ;; (4 for settlement + 2 for open-tick :latch).
          saturated (-> filled-data
                        (cf/publish! [:admit 201 {:now-us [1000 0]}])
                        (cf/publish! [:admit 202 {:now-us [1000 0]}]))
          {:keys [session]} (cf/pump! saturated)
          gen-before (:index (:generation session))
          budget @(:generation-budget session)
          _ (is (= 10 (+ (:events budget) (:control-events budget))))
          _ (is (= :control-budget-exhausted
                   (:reason (throws #(cf/publish! session [:admit 999 {:now-us [1000 0]}])))))
          res (cf/dispatch! session [1 0])]
      (is (= :ok (:status res)))
      (is (= :ok (:outcome res)))
      (is (some #(= :bound (first %)) (:outputs res)))
      (is (some #(= :settled (first %)) (:outputs res)))
      (is (empty? (:pending (cf/composer-state (:session res)))))
      (let [tracking-tail (get-in (cf/composer-state (:session res)) [:positions :tracking])
            latched (cf/pump! (cf/publish! (:session res)
                                           [:latch 999 {:now-us [6333 0]
                                                        :tracking-tail tracking-tail}]))]
        (is (nil? (:tick (cf/composer-state (:session latched)))))
        (is (= (inc gen-before) (:index (:generation (:session latched)))))
        (is (= ::flow/ok (:outcome (cf/close! (:session latched))))))))
  (testing "under the same saturated general + critical control capacity, :admit throws :control-budget-exhausted while :latch closes the open tick and rotates cleanly"
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          s (seed-ready (cf/open {:epoch 4
                                  :generation-events 4
                                  :generation-bytes 8192
                                  :arbiter arb}))
          {:keys [session selection]} (display-frame s 1)
          _ (is (= [1 0] (:attempt-id selection)))
          {:keys [session]} (drive session [[:grant 201 (assoc grant :epoch 4 :token :k1)]
                                            [:cadence 201 (assoc base-tick :frame 2
                                                                 :cutoff-us (c/deadline [0 0] 1)
                                                                 :predicted-us (c/deadline [0 0] 2))]])
          filled-data (loop [acc session
                             i 1]
                        (let [b @(:generation-budget acc)]
                          (if (>= (:events b) (:hard-events b))
                            acc
                            (recur (cf/publish! acc [:candidate (+ 10 i) {}])
                                   (inc i)))))
          saturated (-> filled-data
                        (cf/publish! [:admit 201 {:now-us [1000 0]}])
                        (cf/publish! [:admit 202 {:now-us [1000 0]}])
                        (cf/publish! [:release 201 {:token :k1}])
                        (cf/publish! [:release 202 {:token :credit}]))
          {:keys [session]} (cf/pump! saturated)
          gen-before (:index (:generation session))
          budget @(:generation-budget session)
          _ (is (>= (:control-events budget) (:critical-control-events budget)))
          _ (is (= :control-budget-exhausted
                   (:reason (throws #(cf/publish! session [:admit 999 {:now-us [1000 0]}])))))
          tracking-tail (get-in (cf/composer-state session) [:positions :tracking])
          latched (cf/pump! (cf/publish! session [:latch 999 {:now-us [6333 0]
                                                              :tracking-tail tracking-tail}]))]
      (is (nil? (:tick (cf/composer-state (:session latched))))
          ":latch must close the open tick via the :recovery reserve")
      (is (= (inc gen-before) (:index (:generation (:session latched))))
          "closing the open tick must allow generation rotation")
      (is (= ::flow/ok (:outcome (cf/close! (:session latched))))))))


(deftest coalesced-release-preserves-high-water-mark-across-pump-and-rotation
  (testing "coalesced inactive [:release 2] prevents replay of pos=2 from revoking later :credit across pump and rotation"
    (let [s (cf/open {:epoch 4 :generation-events 8 :generation-bytes 2048})
          ;; Inactive :release at pos=2 is coalesced and pumped to idle
          {:keys [session]} (drive s [[:release 2 {:token :credit}]])
          _ (is (= 2 (:release-high-water-pos session)))
          _ (is (= 1 (:dropped-control-ingress @(:generation-budget session))))
          ;; Rotate generation (checkpoint carries :release-high-water-pos)
          {:keys [session rotated?]} (cf/rotate! session)
          _ (is (true? rotated?))
          _ (is (= 2 (:release-high-water-pos session)))
          ;; Regrant :credit and replay stale [:release 2 {:token :credit}]
          {:keys [session]} (drive session [[:grant 3 grant]])
          _ (is (contains? (:grants (cf/composer-state session)) :credit))
          {:keys [session]} (drive session [[:release 2 {:token :credit}]])]
      (is (contains? (:grants (cf/composer-state session)) :credit)
          "replayed stale [:release 2] must not revoke new :credit grant")
      (is (= 2 (:release-high-water-pos session)))
      ;; Strictly newer [:release 3] still revokes active :credit
      (let [{:keys [session]} (drive session [[:release 3 {:token :credit}]])]
        (is (not (contains? (:grants (cf/composer-state session)) :credit)))
        (is (= 3 (:release-high-water-pos session)))
        (is (= ::flow/ok (:outcome (cf/close! session))))))))


(deftest settlement-with-oversized-reason-never-exceeds-combined-byte-limits
  (testing "with :generation-bytes 2048, pending-attempt drop carrying 100k-char :reason is compacted within hard + control bounds"
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          s (seed-ready (cf/open {:epoch 4
                                  :generation-events 10
                                  :generation-bytes 2048
                                  :arbiter arb}))
          {:keys [session selection plan]} (display-frame s 1)
          _ (is (= [1 0] (:attempt-id selection)))
          _ (is (some? plan))
          _ (is (contains? (:pending (cf/composer-state session)) [1 0]))
          huge-reason (apply str (repeat 100000 "x"))
          {:keys [session outputs]}
          (drive session [[:outcome 1 {:attempt-id [1 0]
                                       :correlation nil
                                       :result :dropped
                                       :reason huge-reason}]])
          res (cf/residency session)
          limits (:limits res)
          budget @(:generation-budget session)
          max-total-bytes (+ (* 2 (:generation-bytes limits)) (:control-bytes limits))
          settled-out (some #(when (= :settled (first %)) (second %)) outputs)]
      (is (empty? (:pending (cf/composer-state session))))
      (is (some? settled-out))
      (is (= [1 0] (:attempt-id settled-out)))
      (is (= :dropped (:result settled-out)))
      (is (= :truncated-reason (:reason settled-out)))
      (is (<= (:bytes (:generation res)) max-total-bytes)
          "total generation bytes must never exceed combined hard + control byte allowance")
      (is (<= (:control-bytes budget) (:control-bytes limits)))
      (is (= ::flow/ok (:outcome (cf/close! session)))))))


(deftest uncorrelated-ok-does-not-settle-undispatched-attempt
  (testing "publishing [:outcome 1 {:attempt-id [1 0] :result :ok}] before :dispatched leaves [1 0] pending without :settled"
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          s (seed-ready (cf/open {:epoch 4 :arbiter arb}))
          {:keys [session selection]} (display-frame s 1)
          attempt (:attempt-id selection)
          _ (is (= [1 0] attempt))
          ;; Uncorrelated :ok must be refused/ignored
          {after-ok :session ok-outputs :outputs}
          (drive session [[:outcome 1 {:attempt-id attempt :result :ok}]])
          ;; Mismatched correlation on :dropped before dispatch must also be ignored
          {after-bad-drop :session bad-drop-outputs :outputs}
          (drive after-ok [[:outcome 2 {:attempt-id attempt
                                        :correlation [4 [99 0] surface 7]
                                        :result :dropped}]])]
      (is (contains? (:pending (cf/composer-state after-ok)) attempt)
          "undispatched attempt must remain pending on uncorrelated :ok")
      (is (not (some #(= :settled (first %)) ok-outputs)))
      (is (zero? (count (cf/attempts arb))))
      (is (contains? (:pending (cf/composer-state after-bad-drop)) attempt))
      (is (not (some #(= :settled (first %)) bad-drop-outputs)))
      ;; Authorized pre-handoff :dropped with nil correlation still works
      (let [{after-drop :session drop-outputs :outputs}
            (drive after-bad-drop [[:outcome 3 {:attempt-id attempt
                                                :correlation nil
                                                :result :dropped
                                                :reason :plan-refused}]])]
        (is (empty? (:pending (cf/composer-state after-drop))))
        (is (= [[:settled {:attempt-id attempt
                           :correlation nil
                           :result :dropped
                           :reason :plan-refused}]]
               drop-outputs))
        (is (= ::flow/ok (:outcome (cf/close! after-drop))))))
    ;; Dispatching an attempt that stayed pending after uncorrelated :ok still works cleanly
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          s (seed-ready (cf/open {:epoch 4 :arbiter arb}))
          {:keys [session selection]} (display-frame s 1)
          attempt (:attempt-id selection)
          {after-ok :session ok-outputs :outputs}
          (drive session [[:outcome 1 {:attempt-id attempt :result :ok}]])
          _ (is (contains? (:pending (cf/composer-state after-ok)) attempt))
          _ (is (empty? ok-outputs))
          dispatched (cf/dispatch! after-ok attempt)]
      (is (= :ok (:status dispatched)))
      (is (= :ok (:outcome dispatched)))
      (is (empty? (:pending (cf/composer-state (:session dispatched)))))
      (is (= 1 (count (cf/attempts arb))))
      (is (= ::flow/ok (:outcome (cf/close! (:session dispatched))))))))


(defn- occupy-generation-bytes
  "Drive an open session with :generation-bytes 2048 and pending [1 0] up to
   approximately `target-bytes` of settled generation occupancy (keeping an open
   tick so pump! drains to idle without rotating prematurely)."
  [session target-bytes]
  (let [{:keys [session]} (drive session [[:cadence 200 (assoc base-tick :frame 2
                                                               :cutoff-us (c/deadline [0 0] 1)
                                                               :predicted-us (c/deadline [0 0] 2))]])
        fill-data (loop [acc session i 1]
                    (let [b @(:generation-budget acc)
                          total (+ (:bytes b) (:control-bytes b))]
                      (if (or (>= total (min target-bytes 3800))
                              (>= (+ (:bytes b) 300) (:hard-bytes b)))
                        acc
                        (recur (cf/publish! acc [:candidate (+ 100 i) {:pad (apply str (repeat 200 "d"))}])
                               (inc i)))))
        {:keys [session]} (cf/pump! fill-data)
        fill-ctrl (loop [acc session i 1]
                    (let [b @(:generation-budget acc)
                          total (+ (:bytes b) (:control-bytes b))
                          need (- target-bytes total)]
                      (if (<= need 320)
                        acc
                        (let [pad-len (max 0 (min 150 (- need 280)))
                              ev [:admit (+ 300 i) {:now-us [1000 0]
                                                    :pad (apply str (repeat pad-len "c"))}]]
                          (recur (:session (drive acc [ev])) (inc i))))))
        b @(:generation-budget fill-ctrl)
        need (- target-bytes (+ (:bytes b) (:control-bytes b)))
        fine-tuned (if (>= need 120)
                     (let [pad-len (max 0 (- need 136))]
                       (:session (drive fill-ctrl [[:admit 900 {:now-us [1000 0]
                                                                :pad (apply str (repeat pad-len "f"))}]])))
                     fill-ctrl)]
    fine-tuned))


(deftest settlement-sequence-atomic-reservation-under-combined-byte-pressure
  (testing "with :generation-bytes 2048 at ~5296, ~5446, and ~5496 occupied bytes, dispatch! refuses BEFORE executing on device and retries cleanly after rotation"
    (doseq [target [5296 5446 5496]]
      (let [host (mock-host (configured-mock 4))
            arb (host-arbiter host)
            s (seed-ready (cf/open {:epoch 4
                                    :generation-events 100
                                    :generation-bytes 2048
                                    :arbiter arb}))
            {:keys [session selection]} (display-frame s 1)
            attempt (:attempt-id selection)
            _ (is (= [1 0] attempt))
            pressured (occupy-generation-bytes session target)
            gen-before (:index (:generation pressured))
            b @(:generation-budget pressured)
            occupied (+ (:bytes b) (:control-bytes b))
            combined-cap (+ (:hard-bytes b) (:max-control-bytes b))
            _ (is (= 6144 combined-cap))
            _ (is (<= (max (- target occupied) (- occupied target)) 10)
                  (str "expected occupied within 10 bytes of " target ", got " occupied))
            _ (is (< (- combined-cap occupied) 915))
            res (cf/dispatch! pressured attempt)]
        (is (= :refused (:status res)) (str "must refuse before device execution at " occupied " bytes"))
        (is (= :control-budget-exhausted (:reason res)))
        (is (zero? (count (cf/attempts arb)))
            "device must not execute when full 4-record settlement sequence cannot fit")
        (is (zero? (count (cf/submissions arb))))
        (is (contains? (:pending (cf/composer-state (:session res))) attempt)
            "unsubmitted attempt must remain cleanly pending for retry after rotation")
        (is (empty? (:settlement-reserves @(:generation-budget (:session res)))))
        ;; Close the open tick so pump! rotates to a fresh generation, then retry dispatch!
        (let [tracking-tail (get-in (cf/composer-state (:session res)) [:positions :tracking])
              {:keys [session]} (drive (:session res) [[:latch 200 {:now-us [6333 0]
                                                                    :tracking-tail tracking-tail}]])
              _ (is (= (inc gen-before) (:index (:generation session))))
              retried (cf/dispatch! session attempt)]
          (is (= :ok (:status retried)))
          (is (= :ok (:outcome retried)))
          (is (some #(= :bound (first %)) (:outputs retried)))
          (is (some #(= :settled (first %)) (:outputs retried)))
          (is (empty? (:pending (cf/composer-state (:session retried)))))
          (is (= 1 (count (cf/attempts arb))))
          (is (= ::flow/ok (:outcome (cf/close! (:session retried)))))))))

  (testing "when remaining combined bytes fit the complete 4-record settlement sequence + open-tick frame-close reserve, dispatch! executes, emits BOTH :bound and :settled, clears pending, and stays within combined cap"
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          s (seed-ready (cf/open {:epoch 4
                                  :generation-events 100
                                  :generation-bytes 2048
                                  :arbiter arb}))
          {:keys [session selection]} (display-frame s 1)
          attempt (:attempt-id selection)
          probe (occupy-generation-bytes session 4700)
          b-probe @(:generation-budget probe)
          combined-cap (+ (:hard-bytes b-probe) (:max-control-bytes b-probe))
          entry (get-in (cf/composer-state probe) [:pending attempt])
          max-allowed (- combined-cap
                         (:bytes (#'cf/settlement-sequence-cost probe attempt entry arb))
                         (:bytes (#'cf/frame-close-reserve probe)))
          pressured (occupy-generation-bytes session (- max-allowed 20))
          b-before @(:generation-budget pressured)
          occupied-before (+ (:bytes b-before) (:control-bytes b-before))
          _ (is (<= occupied-before max-allowed)
                (str "expected room for max-width 4-record settlement + frame-close reserve, got " occupied-before " vs " max-allowed))
          dispatched (cf/dispatch! pressured attempt)
          b-after @(:generation-budget (:session dispatched))
          occupied-after (+ (:bytes b-after) (:control-bytes b-after))]
      (is (= :ok (:status dispatched)))
      (is (= :ok (:outcome dispatched)))
      (is (some #(= :bound (first %)) (:outputs dispatched))
          "mandatory :bound must always be emitted")
      (is (some #(= :settled (first %)) (:outputs dispatched))
          "mandatory :settled must always be emitted")
      (is (empty? (:pending (cf/composer-state (:session dispatched)))))
      (is (<= occupied-after combined-cap)
          "total generation occupancy must stay strictly within combined hard + control byte cap")
      (is (empty? (:settlement-reserves b-after)))
      (is (= 1 (count (cf/attempts arb))))
      (is (= ::flow/ok (:outcome (cf/close! (:session dispatched)))))))

  (testing "direct publish! of :dispatched reserves :bound egress bytes so subsequent :outcome refuses instead of stranding or dropping egress"
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          s (seed-ready (cf/open {:epoch 4
                                  :generation-events 100
                                  :generation-bytes 2048
                                  :arbiter arb}))
          {:keys [session selection]} (display-frame s 1)
          attempt (:attempt-id selection)
          pressured (occupy-generation-bytes session 5296)
          corr [4 [3 0] surface 7]
          addr (jing/segment-key [1 2 3])
          after-disp (cf/publish! pressured [:dispatched nil {:attempt-id attempt
                                                              :correlation corr
                                                              :address addr}])
          err (throws #(cf/publish! after-disp [:outcome nil {:attempt-id attempt
                                                              :correlation corr
                                                              :result :ok}]))]
      (is (= :control-budget-exhausted (:reason err)))
      (is (= :outcome (:port err)))
      (let [{:keys [session outputs]} (cf/pump! after-disp)]
        (is (some #(= :bound (first %)) outputs)
            "reserved :bound must still emit cleanly when pumped")
        (is (empty? (:settlement-reserves @(:generation-budget session))))
        (is (= ::flow/ok (:outcome (cf/close! session)))))))

  (testing "unpumped non-settlement control ingress cannot steal bytes from dispatch! settlement outputs"
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          s (seed-ready (cf/open {:epoch 4
                                  :generation-events 100
                                  :generation-bytes 2048
                                  :arbiter arb}))
          {:keys [session selection]} (display-frame s 1)
          attempt (:attempt-id selection)
          probe (occupy-generation-bytes session 4700)
          b-probe @(:generation-budget probe)
          combined-cap (+ (:hard-bytes b-probe) (:max-control-bytes b-probe))
          entry (get-in (cf/composer-state probe) [:pending attempt])
          max-allowed (- combined-cap
                         (:bytes (#'cf/settlement-sequence-cost probe attempt entry arb))
                         (:bytes (#'cf/frame-close-reserve probe)))
          pressured (occupy-generation-bytes session (- max-allowed 140))
          ;; Queue an unpumped :admit (which will try to emit [:skipped :admission] during dispatch! pump!)
          with-unpumped (cf/publish! pressured [:admit 888 {:now-us [1000 0]}])
          b-before @(:generation-budget with-unpumped)
          _ (is (<= (+ (:bytes b-before) (:control-bytes b-before)) max-allowed))
          dispatched (cf/dispatch! with-unpumped attempt)
          b-after @(:generation-budget (:session dispatched))]
      (is (= :ok (:status dispatched)))
      (is (= :ok (:outcome dispatched)))
      (is (some #(= :bound (first %)) (:outputs dispatched)))
      (is (some #(= :settled (first %)) (:outputs dispatched)))
      (is (empty? (:pending (cf/composer-state (:session dispatched)))))
      (is (<= (+ (:bytes b-after) (:control-bytes b-after))
              (+ (:hard-bytes b-after) (:max-control-bytes b-after))))
      (is (empty? (:settlement-reserves b-after)))
      (is (= ::flow/ok (:outcome (cf/close! (:session dispatched))))))))


(defn- seal-and-pad-frame-2
  "Seal frame 2 while generation 1 has room and pad :bytes / :control-bytes
   under the open :barrier to ~4617 occupied bytes (~600 bytes headroom after a
   ~927-byte settlement reserve). Returns {:session s :predicted predicted}."
  [session]
  (let [predicted (c/deadline [0 0] 2)
        {:keys [session]} (drive session [[:grant 201 (assoc grant :epoch 4 :token :credit2
                                                             :expires-us (word/add predicted [10000 0]))]
                                          [:cadence 201 (assoc base-tick :frame 2
                                                               :cutoff-us (c/deadline [0 0] 1)
                                                               :predicted-us predicted
                                                               :token :credit2)]])
        tracking-tail (get-in (cf/composer-state session) [:positions :tracking])
        {:keys [session]} (drive session [[:latch 201 {:now-us (word/sub predicted [2000 0])
                                                       :tracking-tail tracking-tail}]])
        {:keys [session]} (drive session [(contribution session 202 :empty)
                                          (contribution session 203 :ui)])
        session (loop [acc session i 1]
                  (let [b @(:generation-budget acc)]
                    (if (>= (:bytes b) 3400)
                      acc
                      (let [need (- 3550 (:bytes b))
                            pad-len (max 0 (min 200 (- need 60)))]
                        (recur (:session (drive acc [[:candidate (+ 500 i) {:pad (apply str (repeat pad-len "p"))}]]))
                               (inc i))))))
        session (loop [acc session i 1]
                  (let [b @(:generation-budget acc)
                        occupied (+ (:bytes b) (:control-bytes b))]
                    (if (>= occupied 4580)
                      acc
                      (let [need (- 4617 occupied)
                            pad-len (max 0 (min 200 (- need 80)))]
                        (recur (:session (drive acc [[:latch (+ 600 i) {:now-us [1000 0]
                                                                        :tracking-tail tracking-tail
                                                                        :pad (apply str (repeat pad-len "l"))}]]))
                               (inc i))))))]
    {:session session :predicted predicted}))


(deftest queued-admit-behind-dispatch-never-drops-settlement-outputs
  (testing "unpumped :admit for sealed frame 2 queued behind dispatch! [1 0] under 600 bytes headroom drains before reservation and never drops :bound or :settled"
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          s (seed-ready (cf/open {:epoch 4
                                  :generation-events 100
                                  :generation-bytes 2048
                                  :arbiter arb}))
          {:keys [session selection]} (display-frame s 1)
          _ (is (= [1 0] (:attempt-id selection)))
          {:keys [session predicted]} (seal-and-pad-frame-2 session)
          _ (is (some? (:barrier (cf/composer-state session))))
          b-before @(:generation-budget session)
          occupied-before (+ (:bytes b-before) (:control-bytes b-before))
          dropped-before (:dropped-outputs b-before)
          _ (is (< (- (+ (:hard-bytes b-before) (:max-control-bytes b-before))
                      occupied-before 927)
                   800)
                (str "expected tight headroom before queued admit, occupied=" occupied-before))
          ;; Queue frame 2's :admit unpumped, then immediately dispatch frame 1 [1 0]
          with-unpumped-admit (cf/publish! session [:admit 201 {:now-us (word/sub predicted [1000 0])}])
          res (cf/dispatch! with-unpumped-admit [1 0])
          all-outputs (cf/outputs (:session res))
          budget-after @(:generation-budget (:session res))]
      (is (= :ok (:status res)))
      (is (= :ok (:outcome res)))
      (is (some #(= :bound (first %)) (:outputs res)))
      (is (some #(= :settled (first %)) (:outputs res)))
      (is (some #(= :authored-plan (first %)) all-outputs))
      (is (= dropped-before (:dropped-outputs budget-after)))
      (is (not (contains? (:pending (cf/composer-state (:session res))) [1 0]))
          "[1 0] must be settled and removed from :pending")
      (is (= 1 (count (cf/attempts arb))))
      (is (= ::flow/ok (:outcome (cf/close! (:session res)))))))

  (testing "admit-egress-output! honors :settlement-reserves for :authored-plan so a queued :admit cannot steal reserved :bound bytes"
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          s (seed-ready (cf/open {:epoch 4
                                  :generation-events 100
                                  :generation-bytes 2048
                                  :arbiter arb}))
          {:keys [session selection]} (display-frame s 1)
          attempt (:attempt-id selection)
          {:keys [session predicted]} (seal-and-pad-frame-2 session)
          corr [4 [3 0] surface 7]
          addr (jing/segment-key [1 2 3])
          with-both (-> session
                        (cf/publish! [:dispatched nil {:attempt-id attempt
                                                       :correlation corr
                                                       :address addr}])
                        (cf/publish! [:admit 201 {:now-us (word/sub predicted [1000 0])}]))
          {:keys [session outputs]} (cf/pump! with-both)]
      (is (some #(= :bound (first %)) outputs)
          "reserved :bound must never be dropped because :authored-plan stole its bytes")
      (is (empty? (:settlement-reserves @(:generation-budget session))))
      (is (= ::flow/ok (:outcome (cf/close! session)))))))


(deftest outdated-presentation-at-zero-headroom-emits-bound-and-settled
  (testing ":outdated presentation at exact 0-byte headroom (relative to max-width settlement + frame-close reserve) emits both :bound and :settled with 0 dropped outputs and still allows :latch rotation"
    (let [host (mock-host (configured-mock 4) (constantly {:presentation-reason :outdated}))
          arb (host-arbiter host)
          s (seed-ready (cf/open {:epoch 4
                                  :generation-events 100
                                  :generation-bytes 2048
                                  :arbiter arb}))
          {:keys [session selection]} (display-frame s 1)
          attempt (:attempt-id selection)
          _ (is (= [1 0] attempt))
          ;; Compute exact max-allowed occupancy dynamically from the max-width
          ;; settlement-sequence-cost and open-tick frame-close-reserve.
          probe (occupy-generation-bytes session 4800)
          b-probe @(:generation-budget probe)
          combined-cap (+ (:hard-bytes b-probe) (:max-control-bytes b-probe))
          entry (get-in (cf/composer-state probe) [:pending attempt])
          settle-cost (#'cf/settlement-sequence-cost probe attempt entry arb)
          close-res (#'cf/frame-close-reserve probe)
          exact-max-occupied (- combined-cap (:bytes settle-cost) (:bytes close-res))
          pressured (loop [acc (occupy-generation-bytes session exact-max-occupied)
                           i 0]
                      (let [b @(:generation-budget acc)
                            occ (+ (:bytes b) (:control-bytes b))
                            diff (- exact-max-occupied occ)]
                        (if (or (<= diff 0) (> i 8))
                          acc
                          (recur (occupy-generation-bytes session (+ exact-max-occupied diff)) (inc i)))))
          b-before @(:generation-budget pressured)
          occupied-before (+ (:bytes b-before) (:control-bytes b-before))
          dropped-before (:dropped-outputs b-before)
          gen-before (:index (:generation pressured))
          _ (is (<= (- exact-max-occupied 8) occupied-before exact-max-occupied)
                (str "expected occupancy near exact max " exact-max-occupied ", got " occupied-before))
          res (cf/dispatch! pressured attempt)
          b-after @(:generation-budget (:session res))
          occupied-after (+ (:bytes b-after) (:control-bytes b-after))]
      (is (= :ok (:status res)))
      (is (= :outdated (:outcome res)))
      (is (some #(= :bound (first %)) (:outputs res)))
      (is (some #(= :settled (first %)) (:outputs res)))
      (is (= dropped-before (:dropped-outputs b-after)))
      (is (empty? (:pending (cf/composer-state (:session res)))))
      (is (<= occupied-after (- combined-cap (:bytes close-res)))
          "actual :outdated settlement must leave full frame-close reserve intact")
      (is (= 1 (count (cf/attempts arb))))
      (let [tracking-tail (get-in (cf/composer-state (:session res)) [:positions :tracking])
            latched (cf/pump! (cf/publish! (:session res)
                                           [:latch 999 {:now-us [6333 0]
                                                        :tracking-tail tracking-tail}]))]
        (is (nil? (:tick (cf/composer-state (:session latched)))))
        (is (= (inc gen-before) (:index (:generation (:session latched)))))
        (is (= ::flow/ok (:outcome (cf/close! (:session latched))))))))

  (testing "occupancy exceeding max-width settlement + frame-close reserve refuses BEFORE executing on device instead of dropping :settled"
    (let [host (mock-host (configured-mock 4) (constantly {:presentation-reason :outdated}))
          arb (host-arbiter host)
          s (seed-ready (cf/open {:epoch 4
                                  :generation-events 100
                                  :generation-bytes 2048
                                  :arbiter arb}))
          {:keys [session selection]} (display-frame s 1)
          attempt (:attempt-id selection)
          probe (occupy-generation-bytes session 4800)
          b-probe @(:generation-budget probe)
          combined-cap (+ (:hard-bytes b-probe) (:max-control-bytes b-probe))
          entry (get-in (cf/composer-state probe) [:pending attempt])
          settle-cost (#'cf/settlement-sequence-cost probe attempt entry arb)
          close-res (#'cf/frame-close-reserve probe)
          over-target (+ 12 (- combined-cap (:bytes settle-cost) (:bytes close-res)))
          pressured (occupy-generation-bytes session over-target)
          b-before @(:generation-budget pressured)
          occupied-before (+ (:bytes b-before) (:control-bytes b-before))
          _ (is (> occupied-before (- combined-cap (:bytes settle-cost) (:bytes close-res))))
          res (cf/dispatch! pressured attempt)]
      (is (= :refused (:status res)))
      (is (= :control-budget-exhausted (:reason res)))
      (is (zero? (count (cf/attempts arb))))
      (is (contains? (:pending (cf/composer-state (:session res))) attempt))
      (is (= ::flow/ok (:outcome (cf/close! (:session res)))))))

  ;; The interleaving spy needs with-redefs, unavailable on ClojureDart; the
  ;; zero-headroom :outdated flow above runs on every host.
  #?(:cljd nil
     :default
     (testing "Codex Round-11 P1 #1: interleaved physics submission crossing CBOR request encoding boundary (22 -> 24) during :outdated dispatch! at tight headroom still emits BOTH :bound and :settled with 0 dropped outputs"
       (let [host (mock-host (configured-mock 4) (constantly {:presentation-reason :outdated}))
             arb (host-arbiter host)
             s (seed-ready (cf/open {:epoch 4
                                     :generation-events 100
                                     :generation-bytes 2048
                                     :arbiter arb}))
             {:keys [session selection]} (display-frame s 1)
             attempt (:attempt-id selection)
             ;; Advance arbiter device request cursor to [22 0] (1-byte CBOR uint)
             _ (doseq [t (range 1 22)]
                 (is (= :ok (:status (physics arb t [phys-program])))))
             _ (is (= [22 0] (get-in @arb [:device :last-request])))
             probe (occupy-generation-bytes session 4800)
             b-probe @(:generation-budget probe)
             combined-cap (+ (:hard-bytes b-probe) (:max-control-bytes b-probe))
             entry (get-in (cf/composer-state probe) [:pending attempt])
             settle-cost (#'cf/settlement-sequence-cost probe attempt entry arb)
             close-res (#'cf/frame-close-reserve probe)
             exact-max-occupied (- combined-cap (:bytes settle-cost) (:bytes close-res))
             pressured (occupy-generation-bytes session exact-max-occupied)
             b-before @(:generation-budget pressured)
             occupied-before (+ (:bytes b-before) (:control-bytes b-before))
             dropped-before (:dropped-outputs b-before)
             _ (is (<= occupied-before exact-max-occupied))
             ;; Interleave a physics submission right after reservation and before
             ;; submit-display! acquires its device slot: [22 0] -> [23 0], so
             ;; display receives [24 0] (crossing CBOR 1-byte -> 2-byte boundary).
             orig-submit cf/submit-display!
             interleaved? (atom false)
             res (with-redefs [cf/submit-display!
                               (fn [a req]
                                 (when (compare-and-set! interleaved? false true)
                                   (is (= :ok (:status (physics a 99 [phys-program]))))
                                   (is (= [23 0] (get-in @a [:device :last-request]))))
                                 (orig-submit a req))]
                   (cf/dispatch! pressured attempt))
             b-after @(:generation-budget (:session res))
             occupied-after (+ (:bytes b-after) (:control-bytes b-after))]
         (is (true? @interleaved?))
         (is (= :ok (:status res)))
         (is (= :outdated (:outcome res)))
         (is (= [24 0] (get-in res [:plan :correlation 1]))
             "display request must have crossed CBOR 1-byte -> 2-byte boundary to [24 0]")
         (is (some #(= :bound (first %)) (:outputs res)))
         (is (some #(= :settled (first %)) (:outputs res)))
         (is (= dropped-before (:dropped-outputs b-after)))
         (is (empty? (:pending (cf/composer-state (:session res)))))
         (is (<= occupied-after combined-cap))
         (is (empty? (:settlement-reserves b-after)))
         (is (= 1 (count (cf/attempts arb))))
         (is (= ::flow/ok (:outcome (cf/close! (:session res)))))))))


(deftest open-tick-latch-closes-and-rotates-under-saturated-general-and-critical-control-caps
  (testing "when both :general and :critical control caps are saturated on an open tick, :admit refuses while :latch draws from :recovery reserve, closes the tick, and rotates"
    (let [s (seed-ready (cf/open {:epoch 4
                                  :generation-events 4
                                  :generation-bytes 8192}))
          {:keys [session]} (drive s [[:grant 201 (assoc grant :epoch 4 :token :k1)]
                                      [:cadence 201 (assoc base-tick :frame 2
                                                           :cutoff-us (c/deadline [0 0] 1)
                                                           :predicted-us (c/deadline [0 0] 2))]])
          filled-data (loop [acc session i 1]
                        (let [b @(:generation-budget acc)]
                          (if (>= (:events b) (:hard-events b))
                            acc
                            (recur (cf/publish! acc [:candidate (+ 10 i) {}]) (inc i)))))
          {:keys [session]} (cf/pump! (-> filled-data
                                          (cf/publish! [:admit 201 {:now-us [1000 0]}])
                                          (cf/publish! [:admit 202 {:now-us [1000 0]}])
                                          (cf/publish! [:release 201 {:token :k1}])
                                          (cf/publish! [:release 202 {:token :credit}])))
          gen-before (:index (:generation session))
          budget @(:generation-budget session)
          _ (is (some? (:tick (cf/composer-state session))))
          _ (is (= (:critical-control-events budget) (:control-events budget)))
          _ (is (= :control-budget-exhausted
                   (:reason (throws #(cf/publish! session [:admit 999 {:now-us [1000 0]}])))))
          tracking-tail (get-in (cf/composer-state session) [:positions :tracking])
          latched (cf/pump! (cf/publish! session [:latch 999 {:now-us [6333 0]
                                                              :tracking-tail tracking-tail}]))]
      (is (nil? (:tick (cf/composer-state (:session latched)))))
      (is (= (inc gen-before) (:index (:generation (:session latched)))))
      (is (= ::flow/ok (:outcome (cf/close! (:session latched))))))))


(deftest complete-retention-dispatch-unknown-never-leaves-unfenced-stage
  (testing "P1 #1 (a): mock-host {:submit :unknown} under :device-retention :complete with tight bytes (~5210 B) refuses before engaging device"
    (let [host (mock-host (configured-mock 4) (constantly {:submit :unknown}))
          arb (host-arbiter host)
          s (seed-ready (cf/open {:epoch 4
                                  :device-retention :complete
                                  :generation-events 100
                                  :generation-bytes 2048
                                  :arbiter arb}))
          {:keys [session selection]} (display-frame s 1)
          attempt (:attempt-id selection)
          _ (is (= [1 0] attempt))
          pressured (occupy-generation-bytes session 5210)
          b-before @(:generation-budget pressured)
          occupied-before (+ (:bytes b-before) (:control-bytes b-before))
          _ (is (<= 5190 occupied-before 5221) (str "expected ~5210 occupied, got " occupied-before))
          res (cf/dispatch! pressured attempt)]
      (is (= :refused (:status res)))
      (is (= :control-budget-exhausted (:reason res)))
      (is (zero? (count (cf/attempts arb))))
      (is (zero? (count (cf/submissions arb))))
      (is (false? (:frozen? @arb)))
      (is (contains? (:pending (cf/composer-state (:session res))) attempt))
      (is (empty? (:settlement-reserves @(:generation-budget (:session res)))))
      (is (= ::flow/ok (:outcome (cf/close! (:session res)))))))

  (testing "P1 #1 (a): mock-host {:submit :unknown} under :device-retention :complete with 12/16 events occupied refuses before engaging device"
    (let [host (mock-host (configured-mock 4) (constantly {:submit :unknown}))
          arb (host-arbiter host)
          s (seed-ready (cf/open {:epoch 4
                                  :device-retention :complete
                                  :generation-events 4
                                  :generation-bytes 8192
                                  :arbiter arb}))
          {:keys [session selection]} (display-frame s 1)
          attempt (:attempt-id selection)
          {:keys [session]} (drive session [[:grant 201 (assoc grant :epoch 4 :token :k1)]
                                            [:cadence 201 (assoc base-tick :frame 2
                                                                 :cutoff-us (c/deadline [0 0] 1)
                                                                 :predicted-us (c/deadline [0 0] 2))]])
          filled-data (loop [acc session i 1]
                        (let [b @(:generation-budget acc)]
                          (if (>= (:events b) (:hard-events b))
                            acc
                            (recur (cf/publish! acc [:candidate (+ 10 i) {}]) (inc i)))))
          {:keys [session]} (cf/pump! (-> filled-data
                                          (cf/publish! [:admit 201 {:now-us [1000 0]}])
                                          (cf/publish! [:admit 202 {:now-us [1000 0]}])
                                          (cf/publish! [:release 201 {:token :k1}])
                                          (cf/publish! [:release 202 {:token :credit}])))
          b @(:generation-budget session)
          _ (is (= 12 (+ (:events b) (:control-events b))))
          res (cf/dispatch! session attempt)]
      (is (= :refused (:status res)))
      (is (= :control-budget-exhausted (:reason res)))
      (is (zero? (count (cf/attempts arb))))
      (is (false? (:frozen? @arb)))
      (is (contains? (:pending (cf/composer-state (:session res))) attempt))
      (is (= ::flow/ok (:outcome (cf/close! (:session res)))))))

  (testing "P1 #1 (a): mock-host {:submit :unknown} under :device-retention :complete when settlement + gap fit freezes composer cleanly without throwing"
    (let [host (mock-host (configured-mock 4) (constantly {:submit :unknown}))
          arb (host-arbiter host)
          s (seed-ready (cf/open {:epoch 4
                                  :device-retention :complete
                                  :generation-events 100
                                  :generation-bytes 2048
                                  :arbiter arb}))
          {:keys [session selection]} (display-frame s 1)
          attempt (:attempt-id selection)
          probe (occupy-generation-bytes session 4600)
          b-probe @(:generation-budget probe)
          combined-cap (+ (:hard-bytes b-probe) (:max-control-bytes b-probe))
          entry (get-in (cf/composer-state probe) [:pending attempt])
          max-allowed (- combined-cap
                         (:bytes (#'cf/settlement-sequence-cost probe attempt entry arb))
                         (:bytes (#'cf/frame-close-reserve probe)))
          pressured (occupy-generation-bytes session (- max-allowed 20))
          res (cf/dispatch! pressured attempt)]
      (is (= :failed (:status res)))
      (is (= :uncertain-handoff (:reason res)))
      (is (true? (:frozen? (cf/stage-state (:session res)))))
      (is (= :device-gap (:freeze-reason (cf/stage-state (:session res)))))
      (is (= :gap (:fault (cf/composer-state (:session res)))))
      (is (true? (:frozen? @arb)))
      (is (empty? (:settlement-reserves @(:generation-budget (:session res)))))
      (is (= ::flow/ok (:outcome (cf/close! (:session res))))))))


(defn- lost-on-present-host
  "Host whose :execute presents display commands normally and transitions the
   mock boundary to :lost on the same batch (handed? = true, :frozen? :device-lost)."
  [m]
  (let [cell (atom m)
        lease (cf/device-lease-cell)]
    {:state cell
     :lease lease
     :options {:device (:boundary m)
               :lease lease
               :execute (fn [_ command]
                          (let [[m' trace] (mock/execute @cell command {})
                                m'' (if (true? (:dao.nao.wgpu/present? command))
                                      (first (mock/event m' {:dao.nao.wgpu/device :mock
                                                             :dao.nao.wgpu/epoch (:epoch (:boundary m'))
                                                             :dao.nao.wgpu/event :dao.nao.wgpu/lost}))
                                      m')]
                            (reset! cell m'')
                            [(:boundary m'') trace]))
               :event (fn [_ event]
                        (let [[m' output] (mock/event @cell event)]
                          (reset! cell m')
                          [(:boundary m') output]))
               :teardown (constantly :ok)}}))


(deftest complete-retention-dispatch-presents-and-loses-device-never-strands-settlement
  (testing "P1 #1 (b): at ~5210 B occupied under :device-retention :complete, refuses before engaging device"
    (let [host (lost-on-present-host (configured-mock 4))
          arb (host-arbiter host)
          s (seed-ready (cf/open {:epoch 4
                                  :device-retention :complete
                                  :generation-events 100
                                  :generation-bytes 2048
                                  :arbiter arb}))
          {:keys [session selection]} (display-frame s 1)
          attempt (:attempt-id selection)
          pressured (occupy-generation-bytes session 5210)
          res (cf/dispatch! pressured attempt)]
      (is (= :refused (:status res)))
      (is (= :control-budget-exhausted (:reason res)))
      (is (zero? (count (cf/attempts arb))))
      (is (false? (:frozen? @arb)))
      (is (contains? (:pending (cf/composer-state (:session res))) attempt))
      (is (= ::flow/ok (:outcome (cf/close! (:session res)))))))

  (testing "P1 #1 (b): presenting [1 0] and transitioning boundary to :lost on the same batch settles [1 0] AND freezes composer cleanly under tight bytes and tight events"
    (doseq [[mode gen-events gen-bytes tight-bytes?] [[:tight-bytes 100 2048 true]
                                                      [:tight-events 4 8192 false]]]
      (let [host (lost-on-present-host (configured-mock 4))
            arb (host-arbiter host)
            s (seed-ready (cf/open {:epoch 4
                                    :device-retention :complete
                                    :generation-events gen-events
                                    :generation-bytes gen-bytes
                                    :arbiter arb}))
            {:keys [session selection]} (display-frame s 1)
            attempt (:attempt-id selection)
            pressured (if tight-bytes?
                        (let [probe (occupy-generation-bytes session 4600)
                              b-probe @(:generation-budget probe)
                              combined-cap (+ (:hard-bytes b-probe) (:max-control-bytes b-probe))
                              entry (get-in (cf/composer-state probe) [:pending attempt])
                              max-allowed (- combined-cap
                                             (:bytes (#'cf/settlement-sequence-cost probe attempt entry arb))
                                             (:bytes (#'cf/frame-close-reserve probe)))]
                          (occupy-generation-bytes session (- max-allowed 20)))
                        (let [{:keys [session]} (drive session [[:grant 201 (assoc grant :epoch 4 :token :k1)]
                                                                [:cadence 201 (assoc base-tick :frame 2
                                                                                     :cutoff-us (c/deadline [0 0] 1)
                                                                                     :predicted-us (c/deadline [0 0] 2))]])
                              filled-data (loop [acc session i 1]
                                            (let [b @(:generation-budget acc)]
                                              (if (>= (:events b) (:hard-events b))
                                                acc
                                                (recur (cf/publish! acc [:candidate (+ 10 i) {}]) (inc i)))))
                              {:keys [session]} (cf/pump! (cf/publish! filled-data [:admit 201 {:now-us [1000 0]}]))]
                          ;; 9/16 occupied => 7 remaining (4 settlement + 1 gap + 2 open-tick frame-close reserve)
                          (is (= 9 (+ (:events @(:generation-budget session))
                                      (:control-events @(:generation-budget session)))))
                          session))
            res (cf/dispatch! pressured attempt)
            stage (cf/stage-state (:session res))
            comp (cf/composer-state (:session res))
            b-after @(:generation-budget (:session res))]
        (is (= :ok (:status res)) (str mode))
        (is (= :ok (:outcome res)) (str mode))
        (is (some #(= :bound (first %)) (:outputs res)) (str mode))
        (is (some #(= :settled (first %)) (:outputs res)) (str mode))
        (is (empty? (:pending comp)) (str mode " [1 0] must be settled and removed from :pending"))
        (is (true? (:frozen? stage)) (str mode " composer stage must freeze on :device-gap"))
        (is (= :device-gap (:freeze-reason stage)) (str mode))
        (is (= :gap (:fault comp)) (str mode))
        (is (true? (:frozen? @arb)) (str mode))
        (is (= :device-lost (:freeze-reason @arb)) (str mode))
        (is (= 1 (count (cf/attempts arb))) (str mode))
        (is (empty? (:settlement-reserves b-after)) (str mode))
        (is (<= (+ (:bytes b-after) (:control-bytes b-after))
                (+ (:hard-bytes b-after) (:max-control-bytes b-after))) (str mode))
        (is (<= (+ (:events b-after) (:control-events b-after))
                (+ (:hard-events b-after) (:max-control-events b-after))) (str mode))
        (is (= ::flow/ok (:outcome (cf/close! (:session res)))) (str mode))))))


(deftest batched-admit-with-dispatched-never-commits-pending-while-dropping-authored-plan
  (testing "P1 #2: publishing [:admit 201] then [:dispatched nil] (and reverse) before pump! at ~4617 B occupied never commits [2 0] to :pending while dropping :authored-plan"
    (doseq [order [:admit-then-dispatched :dispatched-then-admit]]
      (let [host (mock-host (configured-mock 4))
            arb (host-arbiter host)
            s (seed-ready (cf/open {:epoch 4
                                    :generation-events 100
                                    :generation-bytes 2048
                                    :arbiter arb}))
            {:keys [session selection]} (display-frame s 1)
            attempt (:attempt-id selection)
            _ (is (= [1 0] attempt))
            {:keys [session predicted]} (seal-and-pad-frame-2 session)
            _ (is (some? (:barrier (cf/composer-state session))))
            dropped-before (:dropped-outputs @(:generation-budget session))
            corr [4 [3 0] surface 7]
            addr (jing/segment-key [1 2 3])
            admit-ev [:admit 201 {:now-us (word/sub predicted [1000 0])}]
            disp-ev [:dispatched nil {:attempt-id attempt
                                      :correlation corr
                                      :address addr}]
            batched (if (= order :admit-then-dispatched)
                      (-> session (cf/publish! admit-ev) (cf/publish! disp-ev))
                      (-> session (cf/publish! disp-ev) (cf/publish! admit-ev)))
            {:keys [session outputs]} (cf/pump! batched)
            comp (cf/composer-state session)
            budget-after @(:generation-budget session)]
        (is (not (contains? (:pending comp) [2 0]))
            (str order ": [2 0] must NOT be committed to :pending without :authored-plan"))
        (is (not (some #(= :authored-plan (first %)) outputs))
            (str order ": over-budget :authored-plan must be skipped, not dropped"))
        (is (some #(= [:skipped :admission] %) outputs)
            (str order ": skipped :admit must emit [:skipped :admission]"))
        (is (contains? (:grants comp) :credit2)
            (str order ": skipped :admit must NOT consume :credit2 grant"))
        (is (nil? (:barrier comp))
            (str order ": skipped :admit must dissolve :barrier"))
        (is (some #(= :bound (first %)) outputs)
            (str order ": reserved :bound must emit cleanly"))
        (is (= dropped-before (:dropped-outputs budget-after))
            (str order ": rolled-back :admit must not drop committed outputs"))
        (is (empty? (:settlement-reserves budget-after)))
        (is (<= (+ (:bytes budget-after) (:control-bytes budget-after))
                (+ (:hard-bytes budget-after) (:max-control-bytes budget-after))))
        (is (= ::flow/ok (:outcome (cf/close! session))))))))


(deftest open-barrier-admit-closes-and-rotates-under-saturated-general-and-critical-control-caps
  (testing "P2: when :general and :critical control caps are saturated on an open :barrier, general :latch refuses while barrier-closing :admit draws from :recovery reserve, closes the barrier, and rotates"
    (let [s (seed-ready (cf/open {:epoch 4
                                  :generation-events 4
                                  :generation-bytes 8192}))
          predicted (c/deadline [0 0] 2)
          {:keys [session]} (drive s [[:grant 201 (assoc grant :epoch 4 :token :k1
                                                         :expires-us (word/add predicted [10000 0]))]
                                      [:cadence 201 (assoc base-tick :frame 2
                                                           :cutoff-us (c/deadline [0 0] 1)
                                                           :predicted-us predicted
                                                           :token :k1)]])
          tracking-tail (get-in (cf/composer-state session) [:positions :tracking])
          {:keys [session]} (drive session [[:latch 201 {:now-us (word/sub predicted [2000 0])
                                                         :tracking-tail tracking-tail}]
                                            (contribution session 202 :empty)
                                            (contribution session 203 :ui)])
          _ (is (some? (:barrier (cf/composer-state session))))
          filled-data (loop [acc session i 1]
                        (let [b @(:generation-budget acc)]
                          (if (>= (:events b) (:hard-events b))
                            acc
                            (recur (cf/publish! acc [:candidate (+ 10 i) {}]) (inc i)))))
          ;; Saturate :general (cap 2) with no-tick :latch, then :critical (cap 4) with active-grant :release
          {:keys [session]} (cf/pump! (-> filled-data
                                          (cf/publish! [:latch 202 {:now-us [1000 0]
                                                                    :tracking-tail tracking-tail}])
                                          (cf/publish! [:latch 203 {:now-us [1000 0]
                                                                    :tracking-tail tracking-tail}])
                                          (cf/publish! [:release 201 {:token :credit}])
                                          (cf/publish! [:release 202 {:token :k1}])))
          gen-before (:index (:generation session))
          budget @(:generation-budget session)
          _ (is (some? (:barrier (cf/composer-state session))))
          _ (is (= (:critical-control-events budget) (:control-events budget)))
          _ (is (= :control-budget-exhausted
                   (:reason (throws #(cf/publish! session [:latch 999 {:now-us [1000 0]
                                                                       :tracking-tail tracking-tail}])))))
          {:keys [session]} (drive session [[:admit 999 {:now-us (word/sub predicted [1000 0])}]])]
      (is (nil? (:barrier (cf/composer-state session)))
          "barrier-closing :admit must succeed via :recovery reserve")
      (is (= (inc gen-before) (:index (:generation session)))
          "closing the open barrier must allow generation rotation")
      (is (= ::flow/ok (:outcome (cf/close! session)))))))


(deftest open-barrier-dispatch-preserves-frame-closing-admit-and-rotates
  (testing "Codex Round-11 P1 #2: open barrier with 12/16 event slots occupied refuses dispatch! before device execution, preserves :admit capacity to close barrier and rotate, then settles cleanly"
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          s (seed-ready (cf/open {:epoch 4
                                  :generation-events 4
                                  :generation-bytes 8192
                                  :arbiter arb}))
          {:keys [session selection]} (display-frame s 1)
          attempt (:attempt-id selection)
          predicted (c/deadline [0 0] 2)
          {:keys [session]} (drive session [[:grant 201 (assoc grant :epoch 4 :token :k1
                                                               :expires-us (word/add predicted [10000 0]))]
                                            [:cadence 201 (assoc base-tick :frame 2
                                                                 :cutoff-us (c/deadline [0 0] 1)
                                                                 :predicted-us predicted
                                                                 :token :k1)]])
          tracking-tail (get-in (cf/composer-state session) [:positions :tracking])
          {:keys [session]} (drive session [[:latch 201 {:now-us (word/sub predicted [2000 0])
                                                         :tracking-tail tracking-tail}]
                                            (contribution session 202 :empty)
                                            (contribution session 203 :ui)])
          _ (is (some? (:barrier (cf/composer-state session))))
          filled-data (loop [acc session i 1]
                        (let [b @(:generation-budget acc)]
                          (if (>= (:events b) (:hard-events b))
                            acc
                            (recur (cf/publish! acc [:candidate (+ 10 i) {}]) (inc i)))))
          {:keys [session]} (cf/pump! (-> filled-data
                                          (cf/publish! [:latch 202 {:now-us [1000 0]
                                                                    :tracking-tail tracking-tail}])
                                          (cf/publish! [:latch 203 {:now-us [1000 0]
                                                                    :tracking-tail tracking-tail}])
                                          (cf/publish! [:release 201 {:token :credit}])
                                          (cf/publish! [:release 202 {:token :k1}])))
          gen-before (:index (:generation session))
          budget @(:generation-budget session)
          _ (is (= 12 (+ (:events budget) (:control-events budget))))
          refused (cf/dispatch! session attempt)]
      (is (= :refused (:status refused)))
      (is (= :control-budget-exhausted (:reason refused)))
      (is (zero? (count (cf/attempts arb))))
      (is (contains? (:pending (cf/composer-state (:session refused))) attempt))
      ;; Close open barrier with :admit (using preserved slots), rotate to fresh generation, then settle [1 0]
      (let [{:keys [session]} (drive (:session refused)
                                     [[:admit 999 {:now-us (word/sub predicted [1000 0])}]])
            _ (is (nil? (:barrier (cf/composer-state session))))
            _ (is (= (inc gen-before) (:index (:generation session))))
            res (cf/dispatch! session attempt)]
        (is (= :ok (:status res)))
        (is (= :ok (:outcome res)))
        (is (some #(= :bound (first %)) (:outputs res)))
        (is (some #(= :settled (first %)) (:outputs res)))
        (is (empty? (:pending (cf/composer-state (:session res)))))
        (is (= 1 (count (cf/attempts arb))))
        (is (= ::flow/ok (:outcome (cf/close! (:session res)))))))))


(deftest open-tick-10-of-16-slots-dispatch-and-valid-latch-skips-selection-and-rotates
  (testing "Codex Round-12 P1 #1: at 10/16 slots during an open tick, dispatch! succeeds (14/16), then a valid :latch cleanly skips selection instead of opening an unclosable barrier, with 0 dropped outputs and clean rotation"
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          s (seed-ready (cf/open {:epoch 4
                                  :generation-events 4
                                  :generation-bytes 8192
                                  :arbiter arb}))
          {:keys [session selection]} (display-frame s 1)
          attempt (:attempt-id selection)
          predicted (c/deadline [0 0] 2)
          tails (select-keys (:positions (cf/composer-state session))
                             [:world :observation :surface :artifacts :telemetry])
          {:keys [session]} (drive session [[:grant 201 (assoc grant :epoch 4 :token :k2
                                                               :expires-us (word/add predicted [10000 0]))]
                                            [:cadence 201 (assoc base-tick :frame 2
                                                                 :cutoff-us (c/deadline [0 0] 1)
                                                                 :predicted-us predicted
                                                                 :token :k2
                                                                 :tails tails)]])
          _ (is (some? (:tick (cf/composer-state session))))
          ;; Fill data slots to hard-events (8), then add 2 no-op control events -> 10/16 occupied
          filled-data (loop [acc session i 1]
                        (let [b @(:generation-budget acc)]
                          (if (>= (:events b) (:hard-events b))
                            acc
                            (recur (cf/publish! acc [:candidate (+ 10 i) {}]) (inc i)))))
          {:keys [session]} (cf/pump! (-> filled-data
                                          (cf/publish! [:admit 201 {:now-us [1000 0]}])
                                          (cf/publish! [:admit 202 {:now-us [1000 0]}])))
          pre-budget (:generation-budget session)
          gen-before (:index (:generation session))
          dropped-before (:dropped-outputs @pre-budget)
          _ (is (= 10 (+ (:events @pre-budget) (:control-events @pre-budget))))
          ;; dispatch! succeeds and consumes 4 settlement slots -> 14/16 occupied
          res (cf/dispatch! session attempt)
          _ (is (= :ok (:status res)))
          _ (is (= :ok (:outcome res)))
          _ (is (empty? (:pending (cf/composer-state (:session res)))))
          _ (is (= 14 (+ (:events @pre-budget) (:control-events @pre-budget))))
          tracking-tail (get-in (cf/composer-state (:session res)) [:positions :tracking])
          ;; Valid :latch arrives with a ready candidate, but opening :barrier would leave < 2 slots
          {:keys [session outputs]} (drive (:session res)
                                           [[:latch 201 {:now-us (word/sub predicted [2000 0])
                                                         :tracking-tail tracking-tail}]])]
      (is (nil? (:tick (cf/composer-state session))) "open tick closed cleanly")
      (is (nil? (:barrier (cf/composer-state session))) "barrier was NOT opened without closure headroom")
      (is (some #(= [:skipped :selection] %) outputs) "valid :latch cleanly emitted [:skipped :selection]")
      (is (not (some #(= :selection (first %)) outputs)) "did not emit :selection without barrier-close headroom")
      (is (= dropped-before (:dropped-outputs @pre-budget)) "dispatch! and :latch caused zero dropped outputs")
      (is (<= (+ (:events @pre-budget) (:control-events @pre-budget))
              (+ (:hard-events @pre-budget) (:max-control-events @pre-budget))))
      (is (= (inc gen-before) (:index (:generation session))) "generation rotated cleanly at frame boundary")
      (is (= ::flow/ok (:outcome (cf/close! session)))))))


(deftest open-tick-4794-bytes-dispatch-and-valid-latch-skips-selection-without-dropping-and-rotates
  (testing "Codex Round-12 P1 #2: at ~4,794 occupied bytes under :generation-bytes 2048 during an open tick, dispatch! succeeds (~5,709 B), then a valid :latch cleanly skips selection with 0 dropped outputs and rotates"
    (let [host (mock-host (configured-mock 4))
          arb (host-arbiter host)
          s (seed-ready (cf/open {:epoch 4
                                  :generation-events 100
                                  :generation-bytes 2048
                                  :arbiter arb}))
          {:keys [session selection]} (display-frame s 1)
          attempt (:attempt-id selection)
          predicted (c/deadline [0 0] 2)
          tails (select-keys (:positions (cf/composer-state session))
                             [:world :observation :surface :artifacts :telemetry])
          {:keys [session]} (drive session [[:grant 201 (assoc grant :epoch 4 :token :k2
                                                               :expires-us (word/add predicted [10000 0]))]
                                            [:cadence 201 (assoc base-tick :frame 2
                                                                 :cutoff-us (c/deadline [0 0] 1)
                                                                 :predicted-us predicted
                                                                 :token :k2
                                                                 :tails tails)]])
          _ (is (some? (:tick (cf/composer-state session))))
          pressured (occupy-generation-bytes session 4794)
          pre-budget (:generation-budget pressured)
          gen-before (:index (:generation pressured))
          dropped-before (:dropped-outputs @pre-budget)
          ;; dispatch! succeeds and raises occupancy to ~5,709 bytes (under 6,144 combined cap)
          res (cf/dispatch! pressured attempt)
          occ-after-dispatch (+ (:bytes @pre-budget) (:control-bytes @pre-budget))
          _ (is (= :ok (:status res)))
          _ (is (= :ok (:outcome res)))
          _ (is (empty? (:pending (cf/composer-state (:session res)))))
          _ (is (> occ-after-dispatch 5500))
          _ (is (<= occ-after-dispatch (+ (:hard-bytes @pre-budget) (:max-control-bytes @pre-budget))))
          tracking-tail (get-in (cf/composer-state (:session res)) [:positions :tracking])
          ;; Valid :latch arrives with a ready candidate; :selection + barrier-close headroom does not fit
          {:keys [session outputs]} (drive (:session res)
                                           [[:latch 201 {:now-us (word/sub predicted [2000 0])
                                                         :tracking-tail tracking-tail}]])]
      (is (nil? (:tick (cf/composer-state session))) "open tick closed cleanly")
      (is (nil? (:barrier (cf/composer-state session))) "barrier was NOT opened when :selection could not be delivered with closure headroom")
      (is (some #(= [:skipped :selection] %) outputs) "valid :latch cleanly emitted [:skipped :selection]")
      (is (not (some #(= :selection (first %)) outputs)) "did not emit :selection")
      (is (= dropped-before (:dropped-outputs @pre-budget)) "never silently dropped :selection (no new dropped outputs)")
      (is (<= (+ (:bytes @pre-budget) (:control-bytes @pre-budget))
              (+ (:hard-bytes @pre-budget) (:max-control-bytes @pre-budget))))
      (is (= (inc gen-before) (:index (:generation session))) "generation rotated cleanly at frame boundary")
      (is (= ::flow/ok (:outcome (cf/close! session)))))))
