(ns dao.postgraphics.p4-soak-test
  "Wave-1 fault-injection and endurance soak harness (P4-R8).
   Exercises permuted-arrival plan-address equality, omitted seal, delayed video,
   lost command/fact, device reset, bounded residency byte caps, and a 1,000-frame
   (configurable up to 10,000 via P4_SOAK_FRAMES) changing XR soak in which every
   display outcome is the presentation fact the device itself emitted, the Flow
   generation, session windows, transports, composer and arbiter histories stay
   within their declared limits across generation rotations, and close! tears the
   device down itself to a boundary-proven zero."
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


(def ^:private load-pass
  {:kind :render
   :colors [{:target :surface :load :load :store :store}]
   :ops []})


(def ^:private target
  {:surface surface :generation 7 :epoch 4
   :capabilities :hash/display :coordinate-space-id :space/main})


(def ^:private grant
  (assoc target :token :credit :expires-us [50000 0]))


(def ^:private device-snap
  {:epoch 4 :last-request [2 0] :surfaces {surface {:slot surface :generation 7}}})


(def ^:private pose
  {:coordinate-space-id :space/main :pose :head/a :sample-us [6000 0] :valid? true})


(def ^:private wgsl "@compute @workgroup_size(1) fn step() {}")


(def ^:private phys-program
  {:dao.nao.wgpu/op :dao.nao.wgpu/program
   :dao.nao.wgpu/id :physics/xr
   :dao.nao.wgpu/wgsl wgsl
   :dao.nao.wgpu/digest (jing/blake3 wgsl)
   :dao.nao.wgpu/bindings []
   :dao.nao.wgpu/vertex []})


(def ^:private phys-pass
  {:dao.nao.wgpu/op :dao.nao.wgpu/pass
   :dao.nao.wgpu/uploads []
   :dao.nao.wgpu/steps [{:kind :compute
                         :ops [{:program :physics/xr :entry "step"
                                :bind {} :dispatch [1 1 1]}]}]})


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
   against the shared state cell and answers the device value it left behind.
   The teardown seam answers for a scope only when it names this device or a
   surface the device really configured."
  [m]
  (let [cell (atom m)
        lease (cf/device-lease-cell)]
    {:state cell
     :lease lease
     :options {:device (:boundary m)
               :lease lease
               :execute (fn [_ command]
                          (let [[m' trace] (mock/execute @cell command)]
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
                             :failed))}}))


(defn- physics
  [arbiter tick commands]
  (cf/submit-physics! arbiter {:writer-id (:writer-id @arbiter)
                               :epoch (:epoch @arbiter)
                               :tick tick
                               :commands commands}))


(defn- seed-session
  [opts tick]
  (:session (cf/pump! (cf/publish-all! (cf/open opts)
                                       [[:surface 3 target]
                                        [:grant 1 grant]
                                        [:telemetry 4 {:fps 120}]
                                        [:world 71 {:dao.postgraphics/world :root/xr
                                                    :dao.postgraphics/profile :profile/xr
                                                    :frame 71 :at-us [0 0] :roots [] :definitions []}]
                                        [:observation 20 {:address :hash/view :dao.postgraphics/world :root/xr}]
                                        [:artifacts 6 {:source :root/xr :profile :profile/xr
                                                       :capabilities :hash/display :output :hash/set}]
                                        [:tracking 82 pose]
                                        [:cadence 91 tick]]))))


(deftest permuted-arrival-plan-address-equality
  (testing "all 6 producer arrival permutations yield the identical content-hashed link address"
    (let [tick {:tails {:world 71 :observation 20 :surface 3 :artifacts 6 :telemetry 4}
                :frame 1 :anchor-us [0 0] :cutoff-us [0 0] :token :credit
                :expected [:scene :video :ui]
                :slots [[:scene :s0] [:video :s1] [:ui :s2]]}
          frags {:scene [{:segment :s0 :steps [clear-pass] :writes {:color 1}}]
                 :video [{:segment :s1 :steps [load-pass] :reads {:color 1} :writes {:video 1}}]
                 :ui [{:segment :s2 :steps [load-pass] :reads {:video 1}}]}
          perms [[:scene :video :ui]
                 [:scene :ui :video]
                 [:video :scene :ui]
                 [:video :ui :scene]
                 [:ui :scene :video]
                 [:ui :video :scene]]
          results (for [order perms]
                    (let [session (seed-session {:epoch 4} tick)
                          latched (:session (cf/pump! (cf/publish! session [:latch 1 {:now-us [6333 0] :tracking-tail 82}])))
                          key (get-in (cf/composer-state latched) [:barrier :key])
                          events (map-indexed (fn [idx prod]
                                                [:contribution (inc idx)
                                                 {:key key :producer prod :fragments (get frags prod)}])
                                              order)
                          sealed (:session (cf/pump! (cf/publish-all! latched events)))
                          admitted (cf/pump! (cf/publish! sealed [:admit 1 {:now-us [7333 0] :device device-snap}]))
                          [tag plan] (first (:outputs admitted))
                          closed (cf/close! (:session admitted))]
                      {:tag tag
                       :address (:address plan)
                       :commands (:commands plan)
                       :outcome (:outcome closed)}))]
      (is (every? #(= :closed-plan (:tag %)) results))
      (is (every? #(= ::flow/ok (:outcome %)) results))
      (is (= 1 (count (set (map :address results)))))
      (is (= 1 (count (set (map :commands results))))))))


(deftest fault-injection-omitted-seal-and-delayed-video
  (testing "omitted seal fails closed and clears barrier"
    (let [tick {:tails {:world 71 :observation 20 :surface 3 :artifacts 6 :telemetry 4}
                :frame 1 :anchor-us [0 0] :cutoff-us [0 0] :token :credit
                :expected [:scene :video] :slots [[:scene :s0] [:video :s1]]}
          session (seed-session {:epoch 4} tick)
          latched (:session (cf/pump! (cf/publish! session [:latch 1 {:now-us [6333 0] :tracking-tail 82}])))
          key (get-in (cf/composer-state latched) [:barrier :key])
          ;; :scene seals, :video omits seal before :admit
          admitted (cf/pump! (cf/publish-all! latched
                                              [[:contribution 1 {:key key :producer :scene
                                                                 :fragments [{:segment :s0 :steps [clear-pass]}]}]
                                               [:admit 1 {:now-us [7333 0] :device device-snap}]]))]
      (is (= [[:skipped :admission]] (:outputs admitted)))
      (is (nil? (:barrier (cf/composer-state (:session admitted)))))
      ;; Delayed video arrives after admission deadline -> discarded cleanly
      (let [delayed (cf/pump! (cf/publish! (:session admitted)
                                           [:contribution 2 {:key key :producer :video
                                                             :fragments [{:segment :s1 :steps [load-pass]}]}]))]
        (is (= [:discard] (mapv first (:outputs delayed))))
        (is (= ::flow/ok (:outcome (cf/close! (:session delayed)))))))))


(deftest fault-injection-lost-fact-and-device-reset
  (testing "a lost device fact fences both sides until a reset on a strictly newer epoch"
    (let [m4 (configured-mock 4)
          ;; A bare boundary value: no host performs its dispatch, so the one
          ;; attempt is handed off and bound but the device has not answered
          arbiter (cf/open-arbiter {:device (:boundary m4) :writer-id :arbiter/primary})
          tick {:tails {:world 71 :observation 20 :surface 3 :artifacts 6 :telemetry 4}
                :frame 1 :anchor-us [0 0] :cutoff-us [0 0] :token :credit
                :expected [:ui] :slots [[:ui :base]]}
          session (seed-session {:epoch 4 :device-capacity 2 :arbiter arbiter} tick)
          latched (:session (cf/pump! (cf/publish! session [:latch 1 {:now-us [6333 0] :tracking-tail 82}])))
          key (get-in (cf/composer-state latched) [:barrier :key])
          admitted (cf/pump! (cf/publish-all! latched
                                              [[:contribution 1 {:key key :producer :ui
                                                                 :fragments [{:segment :base :steps [clear-pass]}]}]
                                               [:admit 1 {:now-us [7333 0] :device (:device @arbiter)}]]))
          plan (second (some #(when (= :authored-plan (first %)) %) (:outputs admitted)))
          attempt-id (get-in plan [:selection :attempt-id])
          ;; Admit attempt [1 0], hand it to the device and bind it
          dispatched (cf/dispatch! (:session admitted) attempt-id)
          ;; Lost fact: the device fact ring (capacity 2) is overrun
          gapped (cf/pump! (cf/publish-all! (:session dispatched)
                                            [[:facts 1 {:e 1}] [:facts 2 {:e 2}] [:facts 3 {:e 3}]]))]
      (is (some? plan))
      (is (= :ok (:status dispatched)))
      (is (nil? (:outcome dispatched)) "a bare boundary has not answered yet")
      (is (true? (get-in (cf/composer-state (:session gapped)) [:pending attempt-id :dispatched?])))
      (is (true? (:frozen? (cf/stage-state (:session gapped)))))
      (is (= :device-gap (:freeze-reason @arbiter)))
      (is (some #(and (= :evicted (::flow/reason %))
                      (= cf/device-fact-channel (::flow/stream %)))
                (:diagnostics gapped)))
      (is (= :frozen-reconcile-required
             (:reason (physics arbiter 1 [phys-pass]))))
      ;; Device reset: a strictly newer epoch cancels the pending attempt and
      ;; unfreezes both sides, the arbiter last
      (let [m5 (configured-mock 5)
            recovered (cf/reconcile-session! (:session gapped) {:epoch 5 :device (:boundary m5)})
            session (:session recovered)]
        (is (= {:status :ok :epoch 5 :frozen? false} (:arbiter-result recovered)))
        (is (= [[:cancel {[1 0] true}] [:recovered 5]]
               (mapv (fn [[tag value]] [tag (if (= :cancel tag) (into {} (map (fn [[k v]] [k (:dispatched? v)]) value)) value)])
                     (:outputs recovered))))
        (is (empty? (:pending (cf/composer-state session))))
        (is (false? (:frozen? (cf/stage-state session))))
        (is (false? (:frozen? @arbiter)))
        (is (= 5 (:epoch (cf/composer-state session)) (:epoch @arbiter)))
        (is (= ::flow/ok (:outcome (cf/close! session))))))))


(defn- throws
  "ex-data of the exception `thunk` throws, or nil when it answers normally."
  [thunk]
  (try (thunk)
       nil
       (catch #?(:cljd Object :cljs :default :default Exception) e
         (ex-data e))))


(deftest bounded-residency-byte-caps-in-live-flow
  (testing "snapshot byte cap, with no hint and against a :bytes 1 hint"
    (let [pose-bytes (c/canonical-byte-size pose)
          oversized (assoc pose :bytes 1 :blob (apply str (repeat 400 "x")))
          session (cf/open {:epoch 4 :snapshot-byte-cap (+ pose-bytes 16)})
          one (cf/pump! (cf/publish! session [:tracking 1 pose]))]
      ;; One pose fits
      (is (empty? (:outputs one)))
      (is (= pose-bytes (:snapshots (c/resident-bytes (cf/composer-state (:session one))))))
      ;; A second does not: the composer faults and keeps the first
      (let [two (cf/pump! (cf/publish! (:session one) [:tracking 2 pose]))]
        (is (= [[:fault :snapshot]] (:outputs two)))
        (is (= pose-bytes (:snapshots (c/resident-bytes (cf/composer-state (:session two)))))))
      ;; An oversized pose cannot enter the ring by declaring :bytes 1: the
      ;; transport charges its canonical size and refuses it
      (is (= :dao.stream/invalid-value
             (:dao.stream/outcome (throws #(cf/publish! (:session one)
                                                        [:tracking 3 oversized])))))
      (is (= ::flow/ok (:outcome (cf/close! (:session one)))))))
  (testing "fragment byte cap, with no hint and against a :bytes 1 hint"
    (let [tick {:tails {:world 71 :observation 20 :surface 3 :artifacts 6 :telemetry 4}
                :frame 1 :anchor-us [0 0] :cutoff-us [0 0] :token :credit
                :expected [:ui] :slots [[:ui :base]]}
          ;; Seal one :ui fragment and pump it
          seal (fn [fragment]
                 (let [session (seed-session {:epoch 4 :fragment-byte-cap 16} tick)
                       latched (:session (cf/pump! (cf/publish! session
                                                                [:latch 1 {:now-us [6333 0]
                                                                           :tracking-tail 82}])))
                       key (get-in (cf/composer-state latched) [:barrier :key])]
                   (cf/pump! (cf/publish! latched [:contribution 1 {:key key :producer :ui
                                                                    :fragments [fragment]}]))))
          plain {:segment :base :steps [clear-pass]}
          hinted (assoc plain :bytes 1)]
      (doseq [fragment [plain hinted]]
        (testing (str "fragment " (pr-str fragment))
          (let [sealed (seal fragment)
                composer (cf/composer-state (:session sealed))]
            (is (= [[:fault :fragment-bytes]] (:outputs sealed)))
            (is (nil? (:barrier composer)))
            (is (zero? (:fragments (c/resident-bytes composer))))
            (is (= ::flow/ok (:outcome (cf/close! (:session sealed)))))))))))


(defn- numeric-leaves
  "Every numeric leaf of a nested map, as [path value] pairs."
  [m]
  (let [walk (fn walk
               [prefix m]
               (mapcat (fn [[k v]]
                         (if (map? v)
                           (walk (conj prefix k) v)
                           [[(conj prefix k) v]]))
                       m))]
    (walk [] m)))


(defn- numeric-peaks
  "The maximum each numeric path reaches across residency samples."
  [samples]
  (reduce (fn [peaks sample]
            (reduce (fn [p [path value]]
                      (if (number? value)
                        (update-in p path (fn [prior] (if prior (max prior value) value)))
                        p))
                    peaks
                    (numeric-leaves (dissoc sample :limits))))
          {}
          samples))


(def ^:private finite-streams
  "The streams of one finite generation: static inputs, lifecycle and outputs."
  (set (concat (vals cf/static-channels) [cf/output-channel])))


(def ^:private snapshot-ports
  (count (vals cf/snapshot-channels)))


(def ^:private soak-generation-events 256)


(def ^:private soak-window-bytes 262144)


(def ^:private soak-history-bytes 65536)


(defn- soak-frame-events
  "The ingress events of frame `n`: a fresh lease and cadence tick, then that
   frame's tracking samples. Every hundredth frame bursts five samples through
   a four-slot ring, so the stage really is evicted and must adopt."
  [n track-pos]
  (let [predicted (c/deadline [0 0] n)
        cutoff (if (= 1 n) [0 0] (c/deadline [0 0] (dec n)))
        samples (if (zero? (mod n 100)) 5 1)
        token (keyword "credit" (str n))]
    {:tracking-tail (+ track-pos samples)
     :predicted predicted
     :events (concat
               [[:grant n (assoc grant :token token
                                 :expires-us (word/add predicted [10000 0]))]
                [:cadence n {:tails {:world 1 :observation 1 :surface 1
                                     :artifacts 1 :telemetry 1}
                             :frame n :anchor-us [0 0] :cutoff-us cutoff
                             :predicted-us predicted :token token
                             :expected [:scene :ui]
                             :slots [[:scene :s0] [:ui :s1]]}]]
               (for [k (range 1 (inc samples))]
                 [:tracking (+ track-pos k)
                  {:coordinate-space-id :space/main
                   :pose [:head n k]
                   :sample-us (word/sub predicted [3000 0])
                   :predicted-us predicted
                   :valid? true}]))}))


(defn- soak-frame
  "Drive one XR frame from its grant to a settled display attempt through the
   host-owned device, and hand a physics batch to the same arbiter every tenth
   frame. Every step is checked against what the device actually answered;
   the first broken promise throws with the frame number and the evidence."
  [{:keys [session arbiter n track-pos contrib-pos]}]
  (let [{:keys [events tracking-tail predicted]} (soak-frame-events n track-pos)
        granted (:session (cf/pump! (cf/publish-all! session events)))
        latched (cf/pump! (cf/publish! granted [:latch n {:now-us (word/sub predicted [2500 0])
                                                          :tracking-tail tracking-tail}]))
        key (get-in (cf/composer-state (:session latched)) [:barrier :key])
        ;; Alternate producer arrival order every frame
        scene {:key key :producer :scene
               :fragments [{:segment :s0 :steps [clear-pass] :writes {:color 1}}]}
        ui {:key key :producer :ui
            :fragments [{:segment :s1 :steps [load-pass] :reads {:color 1}}]}
        ordered (if (even? n) [scene ui] [ui scene])
        sealed (:session (cf/pump! (cf/publish-all! (:session latched)
                                                    [[:contribution (inc contrib-pos) (first ordered)]
                                                     [:contribution (+ 2 contrib-pos) (second ordered)]])))
        ;; The finite generation while a frame is in progress
        mid-frame (:generation sealed)
        admitted (cf/pump! (cf/publish! sealed [:admit n {:now-us (word/sub predicted [1500 0])}]))
        plan (second (some #(when (= :authored-plan (first %)) %) (:outputs admitted)))
        _ (when-not plan
            (throw (ex-info "Soak frame was not admitted"
                            {:frame n
                             :outputs (:outputs admitted)
                             :stage (select-keys (cf/stage-state (:session admitted))
                                                 [:frozen? :freeze-reason :gap-counts])})))
        attempt-id (get-in plan [:selection :attempt-id])
        ;; With an arbiter attached the admission is never linked: the plan
        ;; reaches the device unnumbered and the arbiter assigns its requests
        _ (when (:commands plan)
            (throw (ex-info "Soak frame was admitted numbered" {:frame n})))
        dispatched (cf/dispatch! (:session admitted) attempt-id)
        evidence (:evidence dispatched)
        presented? (some #(and (= :dao.nao.wgpu/presented (:dao.nao.wgpu/event %))
                               (= attempt-id (:dao.nao.wgpu/attempt %))
                               (= :ok (:dao.nao.wgpu/result %)))
                         evidence)
        _ (when-not (and (= :ok (:status dispatched))
                         (= :ok (:outcome dispatched))
                         presented?)
            (throw (ex-info "Soak frame was not presented by the device"
                            {:frame n
                             :dispatch (-> dispatched
                                           (select-keys [:status :reason :outcome :verdict])
                                           (assoc :events (mapv :dao.nao.wgpu/event evidence)))
                             :arbiter (select-keys @arbiter [:frozen? :freeze-reason])})))
        ;; The attempt is settled on the correlation the arbiter assigned
        settled? (nil? (get-in (cf/composer-state (:session dispatched)) [:pending attempt-id]))
        _ (when-not settled?
            (throw (ex-info "Soak attempt stayed pending after presentation" {:frame n})))
        physics? (zero? (mod n 10))
        batch (when physics? (physics arbiter n [phys-pass]))
        _ (when (and physics?
                     (or (not= :ok (:status batch))
                         (not (some #{:dao.nao.wgpu/submitted}
                                    (get-in batch [:receipt :events])))))
            (throw (ex-info "Soak physics batch was not submitted by the device"
                            {:frame n :physics (select-keys batch [:status :reason])})))
        session (:session dispatched)
        _ (when (:frozen? (cf/stage-state session))
            (throw (ex-info "Soak stage was fenced" {:frame n})))]
    {:session session
     :sample (cf/residency session)
     :mid-frame mid-frame
     :physics? physics?}))


(defn run-xr-soak
  "Drive `frames` changing XR frames through live composer_flow, a host-owned
   mock device and one arbiter.

   Every display attempt is handed to the device and settled on the
   presentation fact the mock emitted; every physics batch is checked for its
   submitted fact. Residency of the Flow generation, the session windows,
   every transport, the composer and the arbiter histories is sampled after
   each frame, and the finite generation is kept small enough to rotate many
   times. Nothing is torn down by the caller: close! drives the device's own
   teardown. Answers the tallies, the per-metric peaks and what close! proved."
  [{:keys [frames]
    :or {frames 1000}}]
  (let [host (mock-host (configured-mock 4))
        arbiter (cf/open-arbiter (-> (:options host)
                                     (assoc :writer-id :arbiter/primary
                                            :history-events 64
                                            :history-bytes soak-history-bytes)))
        _ (physics arbiter 0 [phys-program])
        seeded (:session (cf/pump!
                           (cf/publish-all!
                             (cf/open {:epoch 4
                                       :snapshot-capacity 4
                                       :device-capacity 64
                                       :generation-events soak-generation-events
                                       :window-events 64
                                       :window-bytes soak-window-bytes
                                       :snapshot-byte-cap 65536
                                       :fragment-byte-cap 65536
                                       :arbiter arbiter})
                             [[:surface 1 target]
                              [:world 1 {:dao.postgraphics/world :root/xr
                                         :dao.postgraphics/profile :profile/xr
                                         :frame 1 :at-us [0 0] :roots [] :definitions []}]
                              [:observation 1 {:address :hash/xr-view :dao.postgraphics/world :root/xr}]
                              [:artifacts 1 {:source :root/xr :profile :profile/xr
                                             :capabilities :hash/display :output :hash/xr-art}]
                              [:telemetry 1 {:fps 120}]])))
        step (fn [acc n]
               (let [{:keys [session sample mid-frame physics?]}
                     (soak-frame (assoc acc :n n))]
                 (-> acc
                     (assoc :session session)
                     (update :samples conj sample)
                     (update :mid-frame-peak (fn [peak]
                                               (-> peak
                                                   (update :events (fnil max 0) (:events mid-frame))
                                                   (update :bytes (fnil max 0) (:bytes mid-frame)))))
                     (update :presented inc)
                     (update :physics-ticks (fn [t] (if physics? (inc t) t)))
                     (update :track-pos + (if (zero? (mod n 100)) 5 1))
                     (update :contrib-pos + 2))))
        run (reduce step
                    {:session seeded :samples [] :mid-frame-peak {}
                     :arbiter arbiter :host host
                     :presented 0 :physics-ticks 0 :track-pos 0 :contrib-pos 0}
                    (range 1 (inc frames)))
        ;; The device's own ledger before anything is torn down
        device (:boundary @(:state host))
        final-stage (cf/stage-state (:session run))
        closed (cf/close! (:session run))
        last-sample (peek (:samples run))
        limits (:limits last-sample)]
    {:frames frames
     :presented (:presented run)
     :physics-ticks (:physics-ticks run)
     :peaks (numeric-peaks (:samples run))
     :mid-frame-peak (:mid-frame-peak run)
     :limits limits
     :streams (:streams last-sample)
     :rotations (:index (:generation last-sample))
     :gap-counts (:gap-counts final-stage)
     :outcome (:outcome closed)
     :device (:device closed)
     :device-before-close {:status (:status device)
                           :last-request (:last-request device)
                           :certified-prefix (:prefix device)
                           :in-flight (count (:pending device))}
     :composer (:composer-state closed)
     :host-accounting (mock/accounting @(:state host))}))


(defn- configured-soak-frames
  []
  #?(:clj (if-let [env (System/getenv "P4_SOAK_FRAMES")]
            (Long/parseLong env)
            1000)
     :default 1000))


(def ^:private residency-limits
  "Each bounded residency metric with the limit it must stay within."
  [[[:generation :events] (fn [l] (:generation-events l))
    "the finite generation at a frame boundary"]
   [[:generation :bytes] (fn [l] (:generation-bytes l))
    "the finite generation's canonical bytes at a frame boundary"]
   [[:outputs :events] (fn [l] (:window-events l)) "retained composer outputs"]
   [[:outputs :bytes] (fn [l] (:window-bytes l)) "retained composer output bytes"]
   [[:diagnostics :events] (fn [l] (:window-events l)) "retained Flow diagnostics"]
   [[:diagnostics :bytes] (fn [l] (:window-bytes l)) "retained diagnostic bytes"]
   [[:gaps :events] (fn [l] (:gap-events l)) "retained gap records"]
   [[:gaps :bytes] (fn [l] (:gap-bytes l)) "retained gap record bytes"]
   [[:composer :fragments] (fn [l] (:fragment-byte-cap l)) "barrier fragment bytes"]
   [[:composer :pending] (fn [l] (* 2 (:fragment-byte-cap l)))
    "bytes retained by unsettled attempts"]
   [[:composer :snapshots] (fn [l] (* snapshot-ports (:snapshot-byte-cap l)))
    "snapshot ring bytes across all ports"]
   [[:arbiter :submissions] (fn [l] (:history-events l)) "arbiter submission receipts"]
   [[:arbiter :attempts] (fn [l] (:history-events l)) "arbiter attempt records"]
   [[:arbiter :rejected] (fn [l] (:history-events l)) "arbiter refusal records"]
   [[:arbiter :history-bytes] (fn [l] (* 3 (:history-bytes l)))
    "arbiter history bytes across its three windows"]])


(deftest xr-endurance-soak
  (let [n (configured-soak-frames)
        m (run-xr-soak {:frames n})
        limits (:limits m)
        peaks (:peaks m)
        streams (:streams m)]
    (testing "every frame was presented on the device's own evidence"
      (is (= n (:presented m)))
      (is (= (quot n 10) (:physics-ticks m)))
      (is (= [n 0] (:attempt (:composer m))))
      (is (= (quot n 100) (get-in m [:gap-counts :snapshot-gap] 0))
          "each tracking burst evicted the ring once and was adopted")
      (is (nil? (get-in m [:gap-counts :device-gap])) "no device gap in an endurance run"))
    (testing "nothing was left outstanding on the device before teardown"
      (is (= {:status :ready :in-flight 0}
             (select-keys (:device-before-close m) [:status :in-flight])))
      (is (= (:certified-prefix (:device-before-close m))
             (:last-request (:device-before-close m)))
          "every request the arbiter assigned was certified complete"))
    (testing "close! tore the device down itself, to a boundary-proven zero"
      (is (= ::flow/ok (:outcome m)))
      (is (= :proven (:teardown (:device m))))
      (is (true? (:torn-down? (:device m))))
      (is (= {[:canvas surface] :ok [:device] :ok} (:results (:device m))))
      (is (zero? (:backings (:ledger (:device m)))))
      (is (every? word/zero? (vals (:prospective (:ledger (:device m))))))
      (is (zero? (:backings (:host-accounting m))))
      (is (zero? (:in-flight (:host-accounting m))))
      (is (zero? (:surfaces (:host-accounting m))))
      (is (every? word/zero? (vals (:prospective (:host-accounting m))))))
    (testing "the composer holds no claim afterwards"
      (is (empty? (:grants (:composer m))))
      (is (empty? (:pending (:composer m))))
      (is (zero? (:pending (c/resident-bytes (:composer m)))))
      (is (zero? (:fragments (c/resident-bytes (:composer m))))))
    (testing "bounded residency held for the whole soak, rotations included"
      ;; A frame appends roughly a dozen finite items, so a 256-item
      ;; generation lasts a few dozen frames: a long run rotates often, and
      ;; no run can rotate more often than once per frame boundary.
      (is (>= (:rotations m) (quot n 100)))
      (is (<= (:rotations m) n))
      (is (<= (:events (:mid-frame-peak m)) (* 2 soak-generation-events))
          "never past twice its limit while a frame is in progress")
      (is (<= (:bytes (:mid-frame-peak m)) (* 2 (:generation-bytes limits))))
      ;; No default for a missing metric: a path that was never measured
      ;; must fail here rather than read as a peak of zero.
      (doseq [[path limit-of label] residency-limits]
        (let [peak (get-in peaks path)]
          (is (number? peak) (str label " was not measured"))
          (is (<= peak (limit-of limits)) (str label " peaked at " peak))))
      (is (= (count streams) (+ (count finite-streams) snapshot-ports 1))
          "every transport was measured")
      (doseq [[sid _] streams]
        (let [peak (get-in peaks [:streams sid])
              cap (if (contains? finite-streams sid)
                    (:generation-events limits)
                    (if (= sid cf/device-fact-channel)
                      (:device-capacity limits)
                      (:snapshot-capacity limits)))]
          (is (number? peak) (str "transport " sid " was not measured"))
          (is (<= peak cap) (str "transport " sid " retained too many elements"))))
      (when (>= n 64)
        (testing "and the bounds were exercised, not merely stated"
          (is (= (:window-events limits) (get-in peaks [:outputs :events]))
              "the output window filled up")
          (is (= (:history-events limits)
                 (get-in peaks [:arbiter :submissions])
                 (get-in peaks [:arbiter :attempts]))
              "the arbiter histories filled up while their counts kept the totals")
          (is (= n (get-in peaks [:arbiter :counts :display])))
          (is (= (inc (quot n 10)) (get-in peaks [:arbiter :counts :physics]))
              "one program registration, then a batch every tenth frame")
          (is (= (:snapshot-capacity limits) (get-in peaks [:streams :cadence/tracking]))
              "the tracking ring filled up")
          (is (< (quot soak-generation-events 2) (get-in peaks [:generation :events]))
              "the finite generation approached its limit before rotating"))))))
