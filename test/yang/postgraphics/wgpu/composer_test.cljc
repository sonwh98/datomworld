(ns yang.postgraphics.wgpu.composer-test
  (:require [clojure.test :refer [deftest is]]
            [dao.jing :as jing]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.mock :as mock]
            [yang.postgraphics.wgpu.composer :as c]))

(defn settled
  [m commands]
  (reduce (fn [m c] (first (mock/execute m c))) m commands))

(def program
  (let [wgsl "@compute @workgroup_size(1) fn entry() {}"]
    {:dao.nao.wgpu/op :dao.nao.wgpu/program :dao.nao.wgpu/id :kernel :dao.nao.wgpu/wgsl wgsl
     :dao.nao.wgpu/digest (jing/blake3 wgsl) :dao.nao.wgpu/bindings [[[0 0] :uniform #{:compute} {:min-size 16}]]
     :dao.nao.wgpu/vertex []}))

(def compute
  {:epoch 4 :setup [program]
   :steps [{:kind :compute :ops [{:program :kernel :entry "entry"
                                  :bind {[0 0] {:resource :u}}
                                  :dispatch [1 1 1]}]}]})

(defn allocate [id usage]
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/id id :dao.nao.wgpu/action :put :dao.nao.wgpu/kind :buffer
   :dao.nao.wgpu/size [16 0] :dao.nao.wgpu/usage usage :dao.nao.wgpu/next-revision [1 0]})

(defn allocated
  [id usage]
  (let [m (mock/open 4)
        plan (c/link (:boundary m) {:epoch 4 :setup [(allocate id usage)]})
        m (settled m (:commands plan))]
    [m (:boundary m)]))

(deftest transitive-plan
  (let [[m snap] (allocated :u #{:uniform})
        {:keys [commands address derivation]} (c/link snap compute)
        warm (settled m commands)]
    (is (= address (first derivation)))
    (is (= [:dao.nao.wgpu/program :dao.nao.wgpu/pass] (mapv :dao.nao.wgpu/op commands)))
    (is (every? command/valid? commands))
    (is (= {:resource :u :generation 1 :revision [1 0]}
           (get-in (second commands) [:dao.nao.wgpu/steps 0 :ops 0 :bind [0 0]])))
    (is (= [3 0] (:prefix (mock/accounting warm))))
    (is (= 3 (:backings (mock/accounting warm))))))

(defn- custody [mock]
  (dissoc (:boundary mock) :last-request :requests :request-order))

(deftest binding-bijection
  (let [[m snap] (allocated :u #{:uniform})
        [register submit] (:commands (c/link snap compute))
        m (settled m [register])]
    (doseq [bind [{} {[0 0] {:resource :u :generation 1 :revision [1 0]}
                       [0 1] {:resource :u :generation 1 :revision [1 0]}}]]
      (let [[same trace] (mock/execute m (assoc-in submit [:dao.nao.wgpu/steps 0 :ops 0 :bind] bind))]
        (is (= (custody m) (custody same)))
        (is (= :validation (get-in trace [0 :facts 0 :dao.nao.wgpu/reason])))))))

(deftest lease-is-not-provider
  (let [cmd {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/id :ext :dao.nao.wgpu/action :put :dao.nao.wgpu/kind :import
             :dao.nao.wgpu/next-revision [1 0] :dao.nao.wgpu/extent [16 16 1] :dao.nao.wgpu/format :rgba8unorm
             :dao.nao.wgpu/lease :lease/frame}
        m (mock/open 4 {:imports {:lease/frame {:valid? true :bytes [65536 0]}}})
        c (first (:commands (c/link (:boundary m) {:epoch 4 :setup [cmd]})))
        [warm _] (mock/execute m c)
        [unchanged trace] (mock/execute warm (assoc c :dao.nao.wgpu/lease :provider/camera
                                                    :dao.nao.wgpu/id :ext/other
                                                    :dao.nao.wgpu/request [2 0]))]
    (is (= 1 (:resources (mock/accounting warm))))
    (is (= (custody warm) (custody unchanged)))
    (is (= :validation (get-in trace [0 :facts 0 :dao.nao.wgpu/reason])))))

(deftest epoch-cursor-and-alias
  (let [[m snapshot] (allocated :dst #{:copy-dst})
        upload {:epoch 4 :uploads [{:resource :dst :offset [0 0] :data "AQIDBA=="
                                    :dao.nao.wgpu/next-revision [2 0]}]}
        plan (c/link snapshot upload)
        [command] (:commands plan)
        warm (settled m [command])
        next (:commands (c/link (:boundary warm) (-> upload
                                                    (assoc :aliases {:other :dst})
                                                    (assoc-in [:uploads 0 :resource] :other)
                                                    (assoc-in [:uploads 0 :dao.nao.wgpu/next-revision] [3 0]))))]
    (is (= [2 0] (:dao.nao.wgpu/request command)))
    (is (= :dst (get-in next [0 :dao.nao.wgpu/uploads 0 :resource])))
    (is (= [2 0] (get-in next [0 :dao.nao.wgpu/uploads 0 :dao.nao.wgpu/expected-revision])))))

(def surface :main)
(def clear-pass {:kind :render :colors [{:target :surface :load :clear :store :store
                                        :clear [0 0 0 1]}] :ops []})

(deftest resolved-surface
  (let [m (mock/open 4 {:surfaces {surface {:backings 2 :milestone :native-present-return}}})
        m (settled m [{:dao.nao.wgpu/op :dao.nao.wgpu/surface :dao.nao.wgpu/epoch 4 :dao.nao.wgpu/request [1 0] :dao.nao.wgpu/slot surface
                       :dao.nao.wgpu/generation 7 :dao.nao.wgpu/action :configure :dao.nao.wgpu/extent [64 64]
                       :dao.nao.wgpu/format :rgba8unorm :dao.nao.wgpu/alpha :opaque :dao.nao.wgpu/transfer :srgb}])
        plan (c/link (:boundary m) {:epoch 4 :surface surface :generation 7 :steps [clear-pass]
                                   :selection {:epoch 4 :surface surface :generation 7 :attempt-id [1 0]}})
        [c] (:commands plan)
        [_ trace] (mock/execute m c)]
    (is (= [4 [2 0] surface 7] (:correlation plan)))
    (is (= [clear-pass] (:dao.nao.wgpu/steps c)))
    (is (some #(= :dao.nao.wgpu/presented (:dao.nao.wgpu/event %)) (mapcat :facts trace)))))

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


(def device {:epoch 4 :last-request [2 0] :surfaces {surface {:slot surface :generation 7}}})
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
    :fragments (if (= producer :ui) [{:segment :base :steps [clear-pass]}] [])}])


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
    (is (= [4 [3 0] surface 7] (get-in sent [:pending [1 0] :correlation])))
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
  (let [[m snapshot] (allocated :u #{:uniform})
        plan (c/link snapshot compute)
        warm (settled m (:commands plan))
        second-plan (c/link (:boundary warm) compute)]
    (is (= [:dao.nao.wgpu/pass] (mapv :dao.nao.wgpu/op (:commands second-plan))))
    (is (= (:address plan) (:address (c/link snapshot compute))))
    (is (= 3 (:backings (mock/accounting (settled warm (:commands second-plan))))))
    (doseq [changed [(assoc-in compute [:setup 0 :dao.nao.wgpu/bindings 0 3 :min-size] 32)
                     (assoc-in compute [:setup 0 :dao.nao.wgpu/vertex]
                               [{:stride 8 :step :vertex :attrs [[0 0 :float32x2]]}])]]
      (is (= :stale
             (try
               (c/link (:boundary warm) changed)
               nil
               (catch #?(:cljd Object :cljs :default :default Exception) ex
                 (:reason (ex-data ex)))))))))

(defn compose-two
  [a b]
  (let [tick (assoc tick :expected [:a :b] :slots [[:a :x] [:b :y]])
        s (feed (assoc-in ready [:tick :expected] [:a :b])
                [[:cadence 92 tick] latch])
        contribution (fn [pos p f] [:contribution pos {:key (get-in s [:barrier :key]) :producer p :fragments [f]}])
        joined (feed s [(contribution 1 :b b) (contribution 2 :a a)])]
    (second (c/transition joined admit))))


(deftest authored-order-and-hazards
  (let [first-slot {:segment :x :steps [clear-pass] :writes {:layer 1}}
        last-slot {:segment :y :steps [(assoc-in clear-pass [:colors 0 :load] :load)]
                   :reads {:layer 1}}
        [tag closed] (compose-two first-slot last-slot)]
    (is (= :closed-plan tag))
    (is (= [:clear :load] (mapv #(get-in % [:colors 0 :load])
                                (get-in closed [:commands 0 :dao.nao.wgpu/steps]))))
    (is (= [:fault :read-hazard] (compose-two first-slot (assoc last-slot :reads {:layer 2}))))
    (is (= [:fault :fragment] (compose-two (assoc first-slot :steps {}) last-slot)))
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

(deftest planar-bindings-and-authored-mip-order
  (let [m (mock/open 4)
        plane (fn [id format]
                {:dao.nao.wgpu/op :dao.nao.wgpu/resource
                 :dao.nao.wgpu/id id :dao.nao.wgpu/kind :texture :dao.nao.wgpu/action :put
                 :dao.nao.wgpu/next-revision [1 0] :dao.nao.wgpu/format format
                 :dao.nao.wgpu/extent [4 4 1] :dao.nao.wgpu/mips 3
                 :dao.nao.wgpu/usage #{:sampled :render-attachment}})
        wgsl (str "@group(0) @binding(0) var src: texture_2d<f32>;\n"
                  "@group(0) @binding(1) var words: texture_2d<u32>;\n"
                  "@vertex fn vs() -> @builtin(position) vec4f { return vec4f(0); }\n"
                  "@fragment fn fs() -> @location(0) vec4f { return vec4f("
                  "textureLoad(src,vec2i(0),0).r + f32(textureLoad(words,vec2i(0),0).r)); }")
        program {:dao.nao.wgpu/op :dao.nao.wgpu/program :dao.nao.wgpu/id :video/mips
                 :dao.nao.wgpu/wgsl wgsl :dao.nao.wgpu/digest (jing/blake3 wgsl)
                 :dao.nao.wgpu/vertex []
                 :dao.nao.wgpu/bindings [[[0 0] :texture #{:fragment} {:sample :float :dim :2d}]
                                         [[0 1] :texture #{:fragment} {:sample :uint :dim :2d}]]}
        mk-step (fn [from to revision]
                  {:kind :render
                   :colors [{:target {:resource :video/nv12 :mip to :dao.nao.wgpu/next-revision revision}
                             :load :clear :clear [0 0 0 1] :store :store}]
                   :ops [{:program :video/mips :entry {:vertex "vs" :fragment "fs"}
                          :dao.nao.wgpu/stencil-reference 0 :draw {:count 3}
                          :bind {[0 0] {:resource :video/nv12 :mip from}
                                 [0 1] {:resource :video/p010 :mip 0}}}]})
        plan (c/link (:boundary m)
                     {:epoch 4
                      :setup [(plane :video/nv12 :r8unorm) (plane :video/p010 :r16uint) program]
                      :steps [(mk-step 0 1 [2 0]) (mk-step 1 2 [3 0])]})
        commands (:commands plan)
        [setup pass] [(pop commands) (peek commands)]
        warm (settled m setup)
        [done trace] (mock/execute warm pass)
        [same refusal] (mock/execute warm
                                     (assoc-in pass [:dao.nao.wgpu/steps 0 :ops 0 :bind [0 0] :mip] 1))]
    (is (= [0 1] (mapv #(get-in % [:ops 0 :bind [0 0] :mip]) (:dao.nao.wgpu/steps pass))))
    (is (= [1 2] (mapv #(get-in % [:colors 0 :target :mip]) (:dao.nao.wgpu/steps pass))))
    (is (= [2 0] (get-in pass [:dao.nao.wgpu/steps 1 :ops 0 :bind [0 0] :revision])))
    (is (= [3 0] (get-in done [:boundary :backings [4 1] :revision])))
    (is (some #(= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %)) (mapcat :facts trace)))
    (is (= (custody warm) (custody same)))
    (is (= :validation (get-in refusal [0 :facts 0 :dao.nao.wgpu/reason])))))
