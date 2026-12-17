(ns yang.postgraphics.wgpu.composer-test
  (:require [clojure.test :refer [deftest is]]
            [dao.host.bytes :as bytes]
            [dao.host.hash :as hash]
            [dao.nao.wgpu.custodian :as custodian]
            [dao.nao.wgpu.mock :as mock]
            [dao.nao.wgpu.schema :as schema]
            [yang.postgraphics.wgpu.composer :as c]))


(defn rejected
  [s event reason]
  (let [[same reply] (custodian/step s event)]
    (is (identical? s same))
    (is (= :rejected (get-in reply [:facts 0 0])) (pr-str reply))
    (is (= reason (get-in reply [:facts 0 2])) (pr-str reply))))


(def compute
  (let [code "@compute @workgroup_size(1) fn entry() {}"
        digest (bytes/to-vector (hash/blake3-bytes (bytes/from-vector (schema/utf8 code))))]
    {:epoch 4 :definitions [[:shader-module :shader digest code]
                            [:bind-group-layout :layout [[0 4 :uniform false [16 0]]]]
                            [:pipeline-layout :pl [:layout]]

                            [:bind-group :group :layout [[0 :uniform :u [0 0] [16 0]]]]
                            [:compute-pipeline :pipeline :pl digest :shader "entry" []]]
     :passes [[:compute-pass 1]]
     :commands [[:begin-compute-pass 1] [:set-pipeline :pipeline] [:set-bind-group 0 :group []]
                [:dispatch 1 1 1] [:end-pass]]}))


(defn allocated
  [label usage]
  (let [m (mock/open 4)
        plan (c/link (:custody m) {:epoch 4 :definitions [[:buffer label [16 0] usage]]})
        [warm _] (apply mock/execute m (rest (:event plan)))
        [warm _] (mock/event warm [:track-revision [1 0] [0 0]])]
    [warm (assoc (:custody warm) :resources (:resources plan))]))


(deftest transitive-plan
  (let [[m snapshot] (allocated :u 16)
        s (:custody m)
        {:keys [event address derivation]} (c/link snapshot compute)
        [tag batch proof] event
        [_ trace] (mock/execute m batch proof)]
    (is (= :plan tag))
    (is (= :segment/blake3-95749ddcdcadb69e110db978de487b1c62d576c4238b7b7eb6aafaa0e385b1a8 address))
    (is (= address (first derivation)))
    (is (= 6 (count (:bindings proof)) (count (:requirements proof))))
    (is (every? #(= 7 (count %)) (:requirements proof)))
    (is (= batch (second (custodian/step s event))))
    (is (some #(= :wgpu/frame-submitted (first %)) (:facts (peek trace))) (pr-str trace))
    (is (nil? (:bindings batch)))
    (is (= batch (schema/decode (schema/encode batch))))
    (rejected s (assoc-in event [2 :requirements 0 0] :unknown) :validation)
    (rejected s (assoc-in event [2 :requirements 0 1] (vec (repeat 32 0))) :validation)
    (rejected s (update-in event [2 :requirements] #(filterv (fn [row] (not= :shader (first row))) %)) :validation)))


(deftest binding-bijection
  (let [[m snapshot] (allocated :u 16)
        [_ batch proof] (:event (c/link snapshot compute))
        bindings (:bindings proof)]
    (doseq [bad [(assoc bindings :unused [99 0])
                 (assoc bindings :shader (:layout bindings))]]
      (rejected (:custody m) [:plan batch (assoc proof :bindings bad)] :validation))))


(deftest lease-is-not-provider
  (let [s (custodian/open 4 {:features #{:external-texture}})
        plan {:epoch 4 :commands [[:import :ext [2 0] [8 0] [65536 0] 16 16 :rgba8unorm (vec (repeat 32 0))]]}
        {:keys [event]} (c/link s plan)]
    (is (= (second event) (second (custodian/step s event))))
    (rejected s (assoc-in event [2 :requirements 0 6] [2 0]) :validation)))


(deftest epoch-cursor-and-alias
  (let [[m cold] (allocated :dst 2)
        upload {:epoch 4 :blobs [[1 2 3 4]] :commands [[:write-buffer :dst [0 0] [0 4]]]}
        plan (c/link cold upload)
        [warm _] (apply mock/execute m (rest (:event plan)))
        s (:custody warm)
        snapshot (assoc s :resources (:resources plan))
        {:keys [event]} (c/link snapshot (assoc upload :aliases {:other :dst}
                                                :commands [[:write-buffer :other [0 0] [0 4]]]))
        next-plan (c/link snapshot {:epoch 4 :definitions [[:buffer :next [16 0] 2]]})]
    (is (= {:dst [1 0]} (get-in event [2 :bindings])))
    (is (= [2 0] (get-in next-plan [:event 1 :definitions 0 1])))
    (is (= (second event) (second (custodian/step s event))))
    (rejected s (assoc-in event [2 :requirements 0 2] [0 0]) :stale)))


(def surface [:window 3])
(def clear-pass [:render-pass 1 [[[:surface] :clear :store [0.0 0.0 0.0 1.0] nil]] nil])
(def clear-commands [[:begin-render-pass 1] [:end-pass]])


(deftest resolved-surface
  (let [m (mock/open 4 {:surface-bindings {[3 0] {:backings 2 :milestone :native-present-return}}})
        control (fn [m [i cmd]]
                  (first (mock/execute m {schema/version-key 1 :epoch 4 :queue 0 :request [i 0]
                                          :surface 1 :generation 7 :definitions [] :passes []
                                          :commands [cmd] :blobs []})))
        s (:custody (reduce control m [[1 [:attach-surface [3 0]]]
                                       [2 [:configure 64 64 :rgba8unorm 16 :opaque :srgb]]]))
        plan (c/link (assoc s :surfaces {surface {:slot 1 :generation 7}})
                     {:epoch 4 :surface surface :generation 7 :passes [clear-pass] :commands clear-commands})]
    (is (= [4 [3 0] 1 7] (:correlation plan)))
    (is (= (second (:event plan)) (second (custodian/step s (:event plan)))))
    (is (= [[:submit] [:present]] (take-last 2 (get-in plan [:event 1 :commands]))))))


(defn feed
  [s events]
  (reduce (fn [state e] (first (c/transition state e))) s events))


(def target {:surface surface :generation 7 :epoch 4 :capabilities :hash/display :coordinate-space-id :space/main})
(def grant (assoc target :token :credit :expires-us [50000 0]))
(def pose {:coordinate-space-id :space/main :pose :head/a :sample-us [6000 0] :valid? true})


(def tick
  {:tails {:world 71 :observation 20 :surface 3 :artifacts 6 :telemetry 4}
   :frame 1 :anchor-us [0 0] :cutoff-us [0 0] :token :credit
   :expected [:ui :empty] :slots [[:ui :base]]})


(def device {:epoch 4 :last-id [0 0] :last-request [2 0] :surfaces {surface {:slot 1 :generation 7}}})
(def latch [:latch 1 {:now-us [6333 0] :tracking-tail 82}])
(def admit [:admit 1 {:now-us [7333 0] :device device}])


(def ready
  (feed (c/open 4)
        [[:surface 3 target] [:grant 1 grant] [:telemetry 4 grant]
         [:world 71 {:dao.postgraphics/world :root/menu :dao.postgraphics/profile :profile/menu
                     :frame 71 :at-us [0 0] :roots [] :definitions []}]
         [:observation 20 {:address :hash/view :dao.postgraphics/world :root/menu}]
         [:artifacts 6 {:source :root/menu :profile :profile/menu :capabilities :hash/display :output :hash/set}]
         [:tracking 82 {:kind :gap :replacement pose}] [:cadence 91 tick]]))


(defn contribution
  [s producer]
  [:contribution (if (= producer :ui) 2 1)
   {:key (get-in s [:barrier :key]) :producer producer
    :fragments (if (= producer :ui) [{:segment :base :passes [clear-pass] :commands clear-commands}] [])}])


(deftest exact-deadlines-and-frozen-attempt
  (is (= [[8333 0] [16666 0] [25000 0] [1000000 0]] (mapv #(c/deadline [0 0] %) [1 2 3 120])))
  (let [[s [_ selection]] (c/transition ready latch)
        late (feed s [[:tracking 83 (assoc pose :pose :head/b :sample-us [6500 0])]])
        closed (feed late [(contribution s :empty) (contribution s :ui)])
        [sent [tag plan]] (c/transition closed admit)]
    (is (= {:attempt-id [1 0] :epoch 4 :world-addr :root/menu
            :effective-view {:observation :hash/view :pose :head/a :sample-us [6000 0]}
            :profile :profile/menu :artifacts :hash/set :capabilities :hash/display
            :surface surface :generation 7 :coordinate-space-id :space/main
            :positions {:world 71 :observation 20 :tracking 82 :cadence 91 :surface 3 :artifacts 6 :telemetry 4}
            :predicted-us [8333 0] :deadline-us [8333 0] :on-missing :drop-display} selection))
    (is (= :closed-plan tag))
    (is (identical? selection (get-in plan [:derivation 1 :selection])))
    (is (= [4 [3 0] 1 7] (get-in sent [:pending [1 0] :correlation])))
    (is (nil? (second (c/transition sent (assoc admit 1 2)))))
    (is (= :discard (first (second (c/transition sent (assoc (contribution s :ui) 1 3))))))
    (is (= :discard (first (second (c/transition sent [:candidate 1 {:attempt-id [1 0]}])))))
    (let [again (feed sent [[:grant 2 (assoc grant :token :next)]
                            [:cadence 92 (assoc tick :token :next :predicted-us [17000 0] :cutoff-us [8333 0])]])
          [_ [_ second-selection]] (c/transition again [:latch 2 {:tracking-tail 83 :now-us [15000 0]}])]
      (is (= [2 0] (:attempt-id second-selection)))
      (is (= :root/menu (:world-addr second-selection)))
      (is (= :head/b (get-in second-selection [:effective-view :pose]))))))


(deftest fail-closed-deadlines
  (doseq [s [(dissoc ready :grants) (update ready :rings dissoc :artifacts)
             (assoc-in ready [:tick :tails :world] 72)
             (assoc-in ready [:rings :world 0 1 :at-us] [1 0])]]
    (is (= [:skipped :selection] (second (c/transition s latch)))))
  (is (= [:skipped :selection] (second (c/transition ready (assoc-in latch [2 :now-us] [6334 0])))))
  (let [s (feed ready [latch]) partial-plan (feed s [(contribution s :ui)])
        closed (feed s [(contribution s :empty) (contribution s :ui)])]
    (is (= [:skipped :admission] (second (c/transition partial-plan admit))))
    (doseq [event [(assoc-in admit [2 :now-us] [7334 0]) (assoc-in admit [2 :device :epoch] 5)]]
      (is (= [:skipped :admission] (second (c/transition closed event)))))
    (is (nil? (:barrier (feed closed [[:surface 4 (assoc target :generation 8)]]))))
    (is (= [:skipped :admission] (second (c/transition (feed closed [[:release 1 grant]]) admit))))
    (is (= :fault (first (second (c/transition closed (-> (contribution s :ui) (assoc 1 3)
                                                          (assoc-in [2 :fragments] [])))))))))


(deftest polling-bounds
  (let [calls (atom {}) polls (atom 0)
        poll (fn [port] [(get (swap! calls update port (fnil inc 0)) port) {}])
        result (c/turn ready (into [:facts] (range 100)) poll #(swap! polls inc))]
    (is (= 1 @polls))
    (is (= 4 (:facts @calls)))
    (is (every? #(<= % 4) (vals @calls)))
    (is (<= (:events result) 64))
    (is (= 16 (count (:appends result))))
    (is (<= (:writes result) 15))))


(deftest lifecycle-reservations
  ;; Lifecycle runs first. Leave the total cap slack to test each normal
  ;; reservation independently, then saturate the mixed schedule.
  (let [normal (vec (range 17))
        state (assoc (c/open 4) :positions (zipmap normal (repeat 0)))
        calls (atom {})
        poll (fn [port]
               (swap! calls update port (fnil inc 0))
               [0 {}])
        run (fn [s ports] (c/turn s ports poll (fn [] nil)))
        quiet (run state normal)
        busy (run (c/open 4) normal)]
    (is (= 60 (:regular quiet) (:events quiet)))
    (is (empty? (:appends quiet)))
    (is (= 15 (:writes busy) (count (:appends busy))))
    (reset! calls {})
    (let [mixed (run state (conj normal :facts))]
      (is (= 64 (:events mixed)))
      (is (= 60 (:regular mixed)))
      (is (<= (:writes mixed) 15))
      (is (= 4 (:facts @calls)))
      (is (= [[:facts {}]] (:appends mixed))))
    (is (= 64 (:events (run state (conj normal :facts :release)))))))


(deftest resident-descriptor-reuse
  (let [[m snapshot] (allocated :u 16)
        plan (c/link snapshot compute)
        [warm _] (apply mock/execute m (rest (:event plan)))
        s (:custody warm)
        second-plan (c/link (assoc s :resources (:resources plan)) compute)]
    (is (= [6 0] (:last-id second-plan)))
    (is (empty? (get-in second-plan [:event 1 :definitions])))
    (is (= (get-in second-plan [:event 1]) (second (custodian/step s (:event second-plan)))))
    (is (= (:address plan) (:address (c/link snapshot compute))))))


(defn compose-two
  [a b]
  (let [tick (assoc tick :expected [:a :b] :slots [[:a :x] [:b :y]])
        s (feed (assoc-in ready [:tick :expected] [:a :b])
                [[:cadence 92 tick] latch])
        contribution (fn [pos p f] [:contribution pos {:key (get-in s [:barrier :key]) :producer p :fragments [f]}])
        joined (feed s [(contribution 1 :b b) (contribution 2 :a a)])]
    (second (c/transition joined admit))))


(deftest authored-order-and-hazards
  (let [first-slot {:segment :x :passes [clear-pass] :commands clear-commands :writes {:layer 1}}
        last-slot {:segment :y :passes [(-> clear-pass (assoc-in [2 0 1] :load)
                                            (assoc-in [2 0 3] [0.0 0.0 0.0 0.0]))]
                   :commands clear-commands :reads {:layer 1}}
        [tag closed] (compose-two first-slot last-slot)]
    (is (= :closed-plan tag))
    (is (= [:clear :load] (mapv #(get-in % [2 0 1]) (get-in closed [:event 1 :passes]))))
    (is (= [1 2] (mapv second (get-in closed [:event 1 :passes]))))
    (is (= [:fault :read-hazard] (compose-two first-slot (assoc last-slot :reads {:layer 2}))))
    (is (= [:fault :incomplete-pass] (compose-two (update first-slot :commands pop) last-slot)))
    (is (= [:fault :attachment-hazard]
           (compose-two (assoc first-slot :attachments {:depth {:load :clear :store :discard :shape [64 64]}})
                        (assoc last-slot :attachments {:depth {:load :load :store :store :shape [64 64]}}))))))


(deftest semantic-clock-boundary
  (let [s (-> ready
              (update-in [:rings :world 0 1] #(-> % (dissoc :at-us) (assoc :clocks {:anchor-us 0})))
              (assoc-in [:rings :observation 0 1 :clocks] {:predicted-display-us 8333})
              (assoc-in [:rings :tracking 0 1 :sample-us] 6000))
        [latched [_ selection]] (c/transition s latch)
        complete (feed latched [(contribution latched :empty) (contribution latched :ui)])]
    (is (= [6000 0] (get-in selection [:effective-view :sample-us])))
    (is (= [:skipped :admission] (second (c/transition complete (assoc-in admit [2 :now-us] [6001 0])))))
    (is (= :gap (:fault (feed complete [[:grant 2 {:kind :gap}]]))))
    (is (= 5 (:epoch (feed complete [[:loss 1 {:epoch 5}]]))))))
