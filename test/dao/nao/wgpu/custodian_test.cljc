(ns dao.nao.wgpu.custodian-test
  (:require [clojure.test :refer [deftest is]]
            [dao.host.bytes :as bytes]
            [dao.host.hash :as hash]
            [dao.nao.wgpu.custodian :as custodian]
            [dao.nao.wgpu.ledger :as ledger]
            [dao.nao.wgpu.mock :as mock]
            [dao.nao.wgpu.schema :as schema]
            [dao.nao.wgpu.schema-test :as golden]
            [dao.nao.wgpu.word :as word]))


(defn batch
  ([request commands] (batch request 0 0 [] [] commands))
  ([request slot generation definitions passes commands]
   {schema/version-key 1 :epoch 4 :queue 0 :request [request 0] :surface slot
    :generation generation :definitions definitions :passes passes :commands commands :blobs []}))


(defn define
  [request definition]
  (batch request 0 0 [definition] [] []))


(defn buffer
  [request id size usage]
  (define request [:buffer [id 0] [size 0] usage]))


(defn texture
  [request id samples format usage]
  (define request [:texture [id 0] 64 64 1 1 samples format usage]))


(defn state
  [m]
  (:custody m))


(defn run-batch
  [m b]
  (first (mock/execute m b)))


(defn reject-reason
  [trace]
  (get-in (peek trace) [:facts 0 2]))


(defn notice
  [m b facts]
  (mock/event m [:facts (custodian/reply b facts)]))


(defn backing
  [m id]
  (get-in m [:custody :ledger :entries id]))


(defn object-status
  [m id]
  (get-in m [:custody :objects id :status]))


(defn live-bytes
  [m bucket]
  (get-in (mock/accounting m) [:buckets :live bucket]))


(def opts
  {:surface-bindings {[1 0] {:backings 2 :milestone :native-present-return}
                      [2 0] {:backings 2 :milestone :native-present-return}
                      [3 0] {:backings 2 :milestone :native-present-return}}})


(defn attach
  [m request slot generation]
  (-> m
      (run-batch (batch request slot generation [] [] [[:attach-surface [slot 0]]]))
      (run-batch (batch (inc request) slot generation [] [] [[:configure 64 64 :rgba8unorm 16 :opaque :srgb]]))))


(defn frame
  [request slot generation]
  (batch request slot generation []
         [[:render-pass 1 [[[:surface] :clear :store [0.0 0.0 0.0 1.0] nil]] nil]]
         [[:begin-render-pass 1] [:end-pass] [:submit] [:present]]))


(deftest golden-mock-replay
  (let [start (mock/open 4 opts)
        a (-> start (run-batch (buffer 1 20 16 2)) (mock/execute (schema/decode golden/packet-a)))
        two (-> start (attach 1 1 6) (attach 3 2 7))
        [_ b] (mock/execute two (schema/decode golden/packet-b))
        [c-state c] (-> start (run-batch (texture 1 21 1 :rgba8unorm 1))
                        (run-batch (buffer 2 22 1024 130)) (mock/execute (schema/decode golden/packet-c)))
        [e-state e] (-> two (run-batch (texture 5 25 4 :depth24plus-stencil8 16))
                        (run-batch (texture 6 26 4 :rgba8unorm 16))
                        (run-batch (texture 7 27 4 :rgba16float 16)) (mock/execute (schema/decode golden/packet-e)))]
    (is (= [[:wgpu/frame-submitted [1 0]] [:completed-prefix [1 0]]] (:facts (first (second a)))))
    (is (= [:presentation-outcome [902 0] :success :native-present-return nil] (get-in b [0 :facts 1])))
    (is (= [:wgpu/frame-submitted [1 0]] (get-in c [0 :facts 0])))
    (is (= 1 (:readbacks (mock/accounting c-state))))
    (is (= [(schema/decode golden/packet-f)] e))
    (is (= 2 (:surfaces (mock/accounting e-state))))
    (is (pos? (first (live-bytes e-state :pipeline))))))


(deftest resource-lifecycle-and-no-side-effects
  (let [start (mock/open 4)
        warm (run-batch start (buffer 1 20 16 2))
        [warm invalid] (mock/execute warm (batch 2 [[:destroy [99 0]]]))
        done (run-batch warm (batch 2 [[:destroy [20 0]]]))
        write (assoc (batch 3 [[:write-buffer [20 0] [0 0] [0 4]]]) :blobs [[1 2 3 4]])]
    (is (= :validation (reject-reason invalid)))
    (is (= :live (object-status warm [20 0])))
    (is (= [65536 0] (live-bytes warm :device)))
    (is (= word/zero (live-bytes done :device)))
    (is (= :validation (reject-reason (second (mock/execute done write)))))
    (is (= :validation (reject-reason (second (mock/execute done (batch 3 [[:destroy [20 0]]]))))))
    (is (= :validation (reject-reason (second (mock/execute done (buffer 3 20 16 2))))))
    (is (= done (first (mock/execute done write))))))


(deftest presentation-retirement-and-epoch-fences
  (let [m (-> (mock/open 4 opts) (attach 1 1 5))
        b (frame 3 1 5)
        [m _] (mock/event m [:batch b])
        [same full] (mock/event m [:append [3 0] :full])
        [m _] (mock/event m [:append [3 0] :confirmed])
        [m _] (notice m b [[:presentation-outcome [3 0] :failure :native-present-return :outdated]])
        [m _] (notice m b [[:job-complete [1 0]]])
        [m accepted] (notice m b [[:wgpu/frame-submitted [1 0]]])
        [blocked _] (mock/execute m (batch 4 1 6 [] [] [[:configure 64 64 :rgba8unorm 16 :opaque :srgb]]))
        [m _] (notice blocked b [[:completed-prefix [1 0]]])
        swapped (run-batch m (batch 4 1 6 [] [] [[:configure 64 64 :rgba8unorm 16 :opaque :srgb]]))
        [stale trace] (mock/execute swapped (frame 5 1 5))
        [fresh _] (mock/event stale [:ready 5 opts])
        [fresh2 _] (notice fresh b [[:completed-prefix [9 0]]])]
    (is (= b full))
    (is (= b (get-in same [:custody :append])))
    (is (= [[:wgpu/frame-submitted [1 0]] [:presentation-outcome [3 0] :failure :native-present-return :outdated]]
           (:facts accepted)))
    (is (= 1 (:in-flight (mock/accounting blocked))))
    (is (= 6 (get-in swapped [:custody :surfaces 1 :generation])))
    (is (= :stale (reject-reason trace)))
    (is (= fresh fresh2))
    (is (= 0 (:surfaces (mock/accounting fresh))))
    (is (contains? (get-in fresh [:custody :isolated]) 4))))


(deftest early-prefix-and-deduplicated-acceptance
  (let [b (batch 1 [[:submit]])
        start (mock/open 4)
        [m _] (mock/event start [:batch b])
        [m _] (mock/event m [:append [1 0] :confirmed])
        [m _] (notice m b [[:completed-prefix [1 0]]])
        [settled _] (notice m b [[:wgpu/frame-submitted [1 0]]])
        [duplicate _] (notice settled b [[:wgpu/frame-submitted [1 0]]])]
    (is (= 1 (:in-flight (mock/accounting m))))
    (is (= 0 (:in-flight (mock/accounting settled))))
    (is (= settled duplicate))
    (is (= [1 0] (:prefix (mock/accounting duplicate))))))


(deftest readback-and-external-fences
  (let [b (batch 3 [[:readback [21 0] [22 0] 0 0 1 2 3 4 :rgba8unorm 256]])
        m (-> (mock/open 4 {:features #{:prefix :external-texture}})
              (run-batch (texture 1 21 1 :rgba8unorm 1))
              (run-batch (buffer 2 22 1024 130)))
        [m _] (mock/execute m b {:complete? false})
        [m _] (mock/event m [:readback-cancel [3 0]])
        [same refused] (mock/event m [:readback-release [3 0]])
        [m _] (notice m b [[:completed-prefix [1 0]]])
        [released _] (mock/event m [:readback-release [3 0]])
        import (batch 4 [[:import [23 0] [1 0] [8 0] [65536 0] 16 16 :rgba8unorm (vec (repeat 32 0))]])
        imported (run-batch released import)
        [waiting _] (mock/event imported [:provider-wait [8 0]])
        command (batch 5 [[:release [8 0]]])
        [waiting trace] (mock/execute waiting command)
        [fenced _] (mock/event waiting [:provider-fence [8 0]])
        returned (run-batch fenced command)]
    (is (nil? (get-in same [:custody :readbacks [3 0] :retired?])))
    (is (= :validation (:reason refused)))
    (is (= [65536 0] (live-bytes m :readback)))
    (is (= word/zero (live-bytes released :readback)))
    (is (= :validation (reject-reason trace)))
    (is (= [65536 0] (live-bytes waiting :import)))
    (is (= word/zero (live-bytes returned :import)))
    (is (zero? (:external-leases (mock/accounting returned))))))


(deftest atlas-close-before-publish
  (let [m (-> (mock/open 4) (run-batch (texture 1 1 1 :rgba8unorm 2)))
        [m _] (mock/event m [:atlas-register :atlas 6 [1 0] word/zero])
        [m _] (mock/event m [:atlas-read :atlas 6 word/zero :suspended])
        patch [0 0 1 1 256 1 [9 8 7 6]]
        [m _] (mock/event m [:atlas-patch :atlas 6 word/zero [1 0] patch])
        [m reject] (mock/event m [:atlas-read :atlas 6 word/zero :late])
        [m pending] (mock/event m [:atlas-next :atlas])
        [m _] (mock/event m [:atlas-patch :atlas 6 [1 0] [2 0] patch])
        [m _] (mock/event m [:atlas-retire :atlas :suspended])
        [m write] (mock/event m [:atlas-next :atlas])
        [m _] (mock/event m [:atlas-result :atlas 6 [1 0] :success])
        [m second-write] (mock/event m [:atlas-next :atlas])
        [lost failure] (mock/event m [:atlas-result :atlas 6 [2 0] :partial])]
    (is (= :stale (:reason reject)))
    (is (nil? pending))
    (is (= [1 0] (get-in write [:patch :next])))
    (is (= [1 0] (get-in m [:custody :atlases :atlas :revision])))
    (is (= [2 0] (get-in second-write [:patch :next])))
    (is (= :atlas-lost (:kind failure)))
    (is (= :isolated (get-in lost [:custody :phase])))))


(deftest transient-arena-credits
  (let [acquire (fn [m request] (mock/event m [:transient-acquire [request 0] [:vertex :layout :same-digest] [128 0] 16]))
        first-mock (mock/open 4)
        full (reduce #(first (acquire %1 %2)) first-mock (range 1 17))
        [same reject] (acquire full 17)
        [cancelled _] (mock/event full [:transient-cancel [1 0]])
        [full-again hit] (acquire cancelled 17)
        blocking (mock/open 4 {:features #{:blocking-drain}})
        blocking-full (reduce #(first (acquire %1 %2)) blocking (range 1 17))
        [crossed crossing] (acquire blocking-full 17)]
    (is (= 16 (:transient-submissions (mock/accounting full))))
    (is (= [65536 0] (live-bytes full :transient)))
    (is (= :capacity (:reason reject)))
    (is (= full same))
    (is (:hit? hit))
    (is (= 16 (:transient-submissions (mock/accounting full-again))))
    (is (:drain-required? crossing))
    (is (= :capacity (:reason (second (acquire crossed 18)))))))


(deftest reclamation-child-order-and-failure
  (let [start (mock/open 4 {:budgets {:device [65536 0]}})
        warm (-> start
                 (run-batch (texture 1 1 1 :rgba8unorm 16))
                 (run-batch (define 2 [:view [2 0] [1 0] :2d :all 0 1 0 1])))
        b (buffer 3 3 16 2)
        [failed failure] (mock/execute warm b {:destroy-success? false})
        [done trace] (mock/execute warm b)]
    (is (= [[2 0] [1 0]] (mapv :id (pop trace))))
    (is (= :capacity (reject-reason failure)))
    (is (= :live (:phase (backing failed [1 0]))))
    (is (= :destroying (object-status failed [2 0])))
    (is (nil? (backing done [1 0])))
    (is (= :live (object-status done [3 0])))
    (is (= [65536 0] (live-bytes done :device)))))


(defn shader-definition
  [id wgsl]
  (let [digest (bytes/to-vector (hash/blake3-bytes (bytes/from-vector (schema/utf8 wgsl))))]
    [:shader-module [id 0] digest wgsl]))


(deftest sixteen-image-pan-stays-resident
  (let [shader (shader-definition
                 1
                 (str "@group(0) @binding(0) var image:texture_2d<f32>; "
                      "@vertex fn vertex(@location(0) p:vec2f) -> @builtin(position) vec4f {return vec4f(p,0.,1.);} "
                      "@fragment fn pixel() -> @location(0) vec4f {return textureLoad(image, vec2i(0), 0);}"))
        setup (-> (mock/open 4 opts) (attach 1 1 5)
                  (run-batch (define 3 shader))
                  (run-batch (define 4 [:bind-group-layout [2 0] [[0 2 :texture :float :2d false]]]))
                  (run-batch (define 5 [:pipeline-layout [3 0] [[2 0]]]))
                  (run-batch (define 6 [:vertex-layout [4 0] [8 0] :vertex [[0 [0 0] :float32x2]]]))
                  (run-batch (define 7 [:render-pipeline [5 0] [3 0] (vec (repeat 32 0))
                                        [1 0] "vertex" [] [[4 0]]
                                        [[1 0] "pixel" [] [[:rgba8unorm 15 nil]]]
                                        :triangle-list nil :ccw :none nil 1 4294967295 false])))
        setup (reduce (fn [m id]
                        (let [req (+ id 2)]
                          (-> m
                              (run-batch (define req [:texture [id 0] 2 2 1 1 1 :rgba8unorm 4]))
                              (run-batch (define (+ req 1) [:view [(+ id 1) 0] [id 0] :2d :all 0 1 0 1]))
                              (run-batch (define (+ req 2) [:bind-group [(+ id 2) 0] [2 0]
                                                            [[0 :texture [(+ id 1) 0]]]]))
                              (run-batch (buffer (+ req 3) (+ id 3) 24 8)))))
                      setup (range 6 70 4))
        pan (fn [m n]
              (let [draws (mapcat (fn [id]
                                    [[:set-bind-group 0 [(+ id 2) 0] []]
                                     [:set-vertex-buffer 0 [(+ id 3) 0] word/zero [24 0]]
                                     [:draw 3 1 0 0]]) (range 6 70 4))
                    commands (into [[:begin-render-pass 1] [:set-pipeline [5 0]]
                                    [:set-viewport (mod n 11) (mod n 17) 40 40 0 1]]
                                   (concat draws [[:end-pass] [:submit] [:present]]))]
                (run-batch m (assoc (frame n 1 5) :commands commands))))
        end (reduce pan setup (range 72 1072))]
    (is (= 69 (:resources (mock/accounting end))))
    (is (= [1000 0] (:prefix (mock/accounting end))))
    (is (= [35 0] (get-in end [:custody :ledger :allocation-sequence])))
    (is (= (live-bytes setup :device) (live-bytes end :device)))))


(deftest shared-two-surface-device-and-pipeline-budget
  (let [m (-> (mock/open 4 (assoc opts :budgets {:device [589824 0] :pipeline [327680 0]}))
              (attach 1 1 6) (attach 3 2 7))
        [_ third] (mock/execute m (batch 5 3 4 [] [] [[:attach-surface [3 0]]]))
        shader (get-in (schema/decode golden/packet-e) [:definitions 0])
        [m one] (mock/execute m (define 5 (assoc shader 1 [1 0])))
        [m two] (mock/execute m (define 6 (assoc shader 1 [2 0])))
        pipeline [:compute-pipeline [4 0] [3 0] (vec (repeat 32 0)) [1 0] "vs_main" []]
        m (run-batch m (define 7 [:pipeline-layout [3 0] []]))
        [same refused] (mock/execute m (define 8 pipeline))]
    (is (= :capacity (reject-reason third)))
    (is (= [:acknowledged 5 [1 0]] (get-in one [0 :facts 0])))
    (is (= [:acknowledged 5 [2 0]] (get-in two [0 :facts 0])))
    (is (= [327680 0] (live-bytes m :pipeline)))
    (is (= [589824 0] (live-bytes m :device)))
    (is (= :capacity (reject-reason refused)))
    (is (= m same))))


(deftest standalone-compute-and-ledger-estimates
  (let [shader (shader-definition 1 "@compute @workgroup_size(1) fn entry() {}")
        m (-> (mock/open 4 {:shader-interfaces {(nth shader 2) {:compute {"entry" {:constants #{}}}}}})
              (run-batch (define 1 shader))
              (run-batch (define 2 [:pipeline-layout [2 0] []]))
              (run-batch (define 3 [:compute-pipeline [3 0] [2 0] (vec (repeat 32 0)) [1 0] "entry" []])))
        b (batch 4 0 0 [] [[:compute-pass 1]]
                 [[:begin-compute-pass 1] [:set-pipeline [3 0]] [:dispatch 1 2 3] [:end-pass] [:submit]])
        [m trace] (mock/execute m b)]
    (is (= [[:wgpu/frame-submitted [1 0]] [:completed-prefix [1 0]]] (:facts (peek trace))))
    (is (= [1441792 0] (live-bytes m :pipeline)))
    (is (= [196608 0] (ledger/texture-bytes 512 512 1 10 1 :bc1-rgba-unorm)))
    (is (= [131072 0] (ledger/texture-bytes 64 64 1 1 4 :depth24plus-stencil8)))))


(deftest persistent-revision-and-unknown-acceptance
  (let [m (run-batch (mock/open 4 {:features #{:prefix :blocking-drain}}) (buffer 1 1 16 3))
        [m _] (mock/event m [:track-revision [1 0] word/zero])
        update (fn [req] (assoc (batch req [[:write-buffer [1 0] word/zero [0 4]]]) :blobs [[1 2 3 4]]))
        writes {:claims [[[1 0] word/zero word/one 0 0]]}
        [same absent] (mock/execute m (update 2))
        [uncertain unknown] (mock/execute m (update 2) (assoc writes :submit :unknown))
        [same-unknown refused] (mock/execute uncertain (update 3) writes)
        [drained _] (mock/execute uncertain (batch 3 [[:drain 100]]))
        [settled _] (mock/execute m (update 2) writes)
        [stale-state stale] (mock/execute settled (update 3) writes)]
    (is (= :validation (reject-reason absent)))
    (is (= m same))
    (is (= [[:acceptance-unknown 64 :timeout]] (:facts (peek unknown))))
    (is (= word/zero (get-in uncertain [:custody :revisions [1 0]])))
    (is (= :validation (reject-reason refused)))
    (is (= uncertain same-unknown))
    (is (= :indeterminate (get-in drained [:custody :revisions [1 0]])))
    (is (= word/one (get-in settled [:custody :revisions [1 0]])))
    (is (= :stale (reject-reason stale)))
    (is (= settled stale-state))))


(deftest parent-destroy-is-charged-until-confirmed
  (let [m (run-batch (mock/open 4 {:budgets {:device [65536 0]}}) (buffer 1 1 16 2))
        [waiting action] (mock/event m [:batch (buffer 2 2 16 2)])
        [failed refusal] (mock/event waiting [:reclaim-result 4 [1 0] false])
        [successful resumed] (mock/event waiting [:reclaim-result 4 [1 0] true])
        [duplicate output] (mock/event successful [:reclaim-result 4 [1 0] true])]
    (is (= [1 0] (:id action)))
    (is (= :quarantined-destroy (:phase (backing waiting [1 0]))))
    (is (= [65536 0] (get-in (mock/accounting waiting) [:prospective :device])))
    (is (= :capacity (reject-reason [refusal])))
    (is (= :quarantined-destroy (:phase (backing failed [1 0]))))
    (is (= (buffer 2 2 16 2) resumed))
    (is (= :pending-create (:phase (backing successful [2 0]))))
    (is (= successful duplicate))
    (is (nil? output))))


(deftest drain-only-reclamation
  (let [m (run-batch (mock/open 4 {:features #{:blocking-drain} :budgets {:device [65536 0]}})
                     (buffer 1 1 16 2))
        upload (assoc (batch 2 [[:write-buffer [1 0] word/zero [0 4]]]) :blobs [[1 2 3 4]])
        [m _] (mock/execute m upload {:complete? false})
        request (buffer 3 2 16 2)
        [failed faults] (mock/execute m request {:drain-success? false})
        [done trace] (mock/execute m request)]
    (is (= :drain-for-reclaim (:kind (first faults))))
    (is (= :capacity (reject-reason faults)))
    (is (= 1 (:in-flight (mock/accounting failed))))
    (is (= [65536 0] (live-bytes failed :device)))
    (is (= [:drain-for-reclaim :destroy-for-reclaim] (mapv :kind (pop trace))))
    (is (= 0 (:in-flight (mock/accounting done))))
    (is (= :live (object-status done [2 0])))
    (is (nil? (object-status done [1 0])))))


(defn import-batch
  [request id provider lease]
  (batch request [[:import [id 0] [provider 0] [lease 0] [65536 0]
                   16 16 :rgba8unorm (vec (repeat 32 0))]]))


(deftest lease-identity-and-exactly-once-release
  (let [initial (mock/open 4 {:features #{:external-texture}})
        first-import (import-batch 1 23 1 8)
        duplicate (import-batch 2 24 2 8)
        [pending _] (mock/event initial [:batch first-import])
        [pending _] (mock/event pending [:append [1 0] :confirmed])
        [pending-same pending-refusal] (mock/execute pending duplicate)
        [active _] (notice pending first-import [[:acknowledged 101 [23 0]]])
        [active-same active-refusal] (mock/execute active duplicate)
        [released trace] (mock/execute active (batch 2 [[:release [8 0]]]))
        [released-same second-release] (mock/execute released (batch 3 [[:release [8 0]]]))]
    (is (= :capacity (reject-reason pending-refusal)))
    (is (= pending pending-same))
    (is (= :capacity (reject-reason active-refusal)))
    (is (= active active-same))
    (is (= [23 0] (get-in active [:custody :leases [8 0] :id])))
    (is (= [65536 0] (live-bytes active :import)))
    (is (= [[:acknowledged 98 [8 0]]] (:facts (peek trace))))
    (is (= word/zero (live-bytes released :import)))
    (is (nil? (object-status released [23 0])))
    (is (zero? (:external-leases (mock/accounting released))))
    (is (= :validation (reject-reason second-release)))
    (is (= released released-same))))


(deftest distinct-imports-hold-all-32-lease-credits
  (let [initial (mock/open 4 {:features #{:external-texture}})
        active (reduce (fn [m n] (run-batch m (import-batch n n 90 (+ 100 n))))
                       initial (range 1 32))
        [pending _] (mock/event active [:batch (import-batch 32 32 90 132)])
        [pending _] (mock/event pending [:append [32 0] :confirmed])
        candidate (import-batch 33 33 90 133)
        [same-pending pending-refusal] (mock/execute pending candidate)
        [full _] (notice pending (import-batch 32 32 90 132) [[:acknowledged 101 [32 0]]])
        [same-full refusal] (mock/execute full candidate)
        [cleared _] (mock/execute full (batch 33 [[:release [101 0]]]))
        [replacement trace] (mock/execute cleared (assoc candidate :request [34 0]))]
    (is (= :capacity (reject-reason pending-refusal)))
    (is (= pending same-pending))
    (is (= 32 (:external-leases (mock/accounting full))))
    (is (= [2097152 0] (live-bytes full :import)))
    (is (= :capacity (reject-reason refusal)))
    (is (= full same-full))
    (is (= [[:acknowledged 101 [33 0]]] (:facts (peek trace))))
    (is (= 32 (:external-leases (mock/accounting replacement))))))


(defn object-key
  [m id]
  (get-in m [:custody :objects id :descriptor-key]))


(deftest ordered-requirements-validate-each-field-before-issue
  (let [id [1 0]
        warm (run-batch (mock/open 4) (buffer 1 1 16 2))
        [m _] (mock/event warm [:track-revision id word/zero])
        upload (assoc (batch 2 [[:write-buffer id word/zero [0 4]]
                                [:write-buffer id [4 0] [8 4]] [:submit]])
                      :blobs [[1 2 3 4] [5 6 7 8]])
        row ['destination (object-key m id) word/zero word/one 0 1 nil]
        context {:bindings {'destination id} :requirements [row]}
        [admitted issued] (mock/event m [:plan upload context])
        [after trace] (mock/execute m upload context)]
    (is (= upload issued))
    (is (= word/zero (get-in admitted [:custody :revisions id])))
    (is (= word/one (get-in after [:custody :revisions id])))
    (is (= :wgpu/frame-submitted (ffirst (:facts (peek trace)))))
    (doseq [[mutation reason]
            [[(pop row) :validation]
             [(assoc row 0 [1 0]) :validation]
             [(assoc row 0 'missing) :validation]
             [(assoc row 1 (vec (repeat 31 0))) :validation]
             [(assoc row 1 (vec (repeat 32 0))) :validation]
             [(assoc row 2 [1 -1]) :validation]
             [(assoc row 2 [1 0]) :stale]
             [(assoc row 3 1) :validation]
             [(assoc row 3 nil) :validation]
             [(assoc row 3 [2 0]) :validation]
             [(assoc row 4 -1) :validation]
             [(assoc row 4 1) :validation]
             [(assoc row 5 "1") :validation]
             [(assoc row 5 0) :validation]
             [(assoc row 5 2) :validation]
             [(assoc row 6 [3 0]) :validation]]]
      (let [[same refusal] (mock/event m [:plan upload (assoc context :requirements [mutation])])]
        (is (= reason (reject-reason [refusal])) (str mutation))
        (is (= m same))))
    (doseq [bad [(dissoc context :requirements)
                 (assoc context :requirements nil)
                 (assoc context :bindings {'destination [2 0]})
                 (assoc context :requirements [row row])
                 (assoc context :claims [])
                 (assoc context :requirements [(-> row (assoc 4 1) (assoc 2 word/one) (assoc 3 [2 0]))
                                               (assoc row 5 0)])]]
      (let [[same refusal] (mock/event m [:plan upload bad])]
        (is (= :validation (reject-reason [refusal])))
        (is (= m same))))
    (let [in-order [(assoc row 5 0) (-> row (assoc 2 word/one) (assoc 3 [2 0]) (assoc 4 1))]
          [success _] (mock/execute m upload (assoc context :requirements in-order))]
      (is (= [2 0] (get-in success [:custody :revisions id]))))))


(deftest plan-requirements-check-indirect-references-and-fresh-objects
  (let [shader (shader-definition 1
                                  (str "struct U {x: u32}; @group(0) @binding(0) var<uniform> u: U; "
                                       "@compute @workgroup_size(1) fn entry() {let x = u.x;}"))
        base (-> (mock/open 4)
                 (run-batch (define 1 shader))
                 (run-batch (define 2 [:bind-group-layout [2 0] [[0 4 :uniform false [16 0]]]]))
                 (run-batch (define 3 [:pipeline-layout [3 0] [[2 0]]]))
                 (run-batch (buffer 4 4 16 16)))
        [m _] (mock/event base [:track-revision [4 0] word/zero])
        batch (batch 5 0 0
                     [[:bind-group [5 0] [2 0] [[0 :uniform [4 0] word/zero [16 0]]]]
                      [:compute-pipeline [6 0] [3 0] (vec (repeat 32 0)) [1 0] "entry" []]]
                     [[:compute-pass 1]]
                     [[:begin-compute-pass 1] [:set-pipeline [6 0]] [:set-bind-group 0 [5 0] []]
                      [:dispatch 1 1 1] [:end-pass] [:submit]])
        ;; Use a separately realized shadow to obtain canonical keys for inline definitions.
        [realized _] (mock/execute m batch {:claims [[[4 0] word/zero nil 2 3]]})
        binding {'shader [1 0] 'layout [2 0] 'pipeline-layout [3 0] 'uniform [4 0]
                 'group [5 0] 'pipeline [6 0]}
        row (fn [symbol expected from to]
              [symbol (object-key realized (get binding symbol)) expected nil from to nil])
        rows [(row 'shader nil 1 3)
              (row 'layout nil 1 3)
              (row 'pipeline-layout nil 1 3)
              (row 'pipeline nil 1 3)
              (row 'uniform word/zero 2 3)
              (row 'group nil 2 3)]
        context {:bindings binding :requirements rows}
        [proved trace] (mock/execute m batch context)]
    (is (= [:wgpu/frame-submitted [1 0]] (get-in (peek trace) [:facts 2])))
    (is (= :live (object-status proved [6 0])))
    (doseq [bad [(assoc context :requirements (vec (remove #(= 'uniform (first %)) rows)))
                 (assoc context :requirements (assoc-in rows [4 5] 2))
                 (assoc context :requirements (assoc-in rows [5 2] word/zero))
                 (assoc context :requirements (assoc-in rows [4 3] word/one))
                 (update context :bindings assoc 'unreferenced [7 0])]]
      (let [[same refusal] (mock/execute m batch bad)]
        (is (contains? #{:validation :stale} (reject-reason refusal)))
        (is (= m same))))
    (let [unused (update batch :definitions conj [:sampler [7 0] :clamp-to-edge :clamp-to-edge :clamp-to-edge
                                                  :nearest :nearest :nearest 0 0 nil])
          [same refusal] (mock/execute m unused context)]
      (is (= :validation (reject-reason refusal)))
      (is (= m same)))))


(deftest import-requirement-matches-the-lease-not-the-provider
  (let [m (mock/open 4 {:features #{:external-texture}})
        b (import-batch 1 7 2 8)
        actual (run-batch m b)
        row ['external (object-key actual [7 0]) nil nil 0 0 [8 0]]
        context {:bindings {'external [7 0]} :requirements [row]}
        [success trace] (mock/execute m b context)]
    (is (= [[:acknowledged 101 [7 0]]] (:facts (peek trace))))
    (is (= [7 0] (get-in success [:custody :leases [8 0] :id])))
    (doseq [bad [nil [2 0] [9 0] [0 0] 8]]
      (let [[same refusal] (mock/execute m b (assoc context :requirements [(assoc row 6 bad)]))]
        (is (= :validation (reject-reason refusal)))
        (is (= m same))))))
