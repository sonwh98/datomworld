(ns dao.nao.wgpu.boundary-test
  (:require [clojure.test :refer [deftest is]]
            [dao.host.bytes :as bytes]
            [dao.jing :as jing]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.boundary :as boundary]
            [dao.nao.wgpu.ledger :as ledger]
            [dao.nao.wgpu.mock :as mock]
            [dao.stream :as stream]
            [dao.stream.base64 :as base64]))


(defn buffer
  [request id]
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [request 0]
   :dao.nao.wgpu/id id :dao.nao.wgpu/action :put :dao.nao.wgpu/kind :buffer :dao.nao.wgpu/size [256 0]
   :dao.nao.wgpu/next-revision [1 0] :dao.nao.wgpu/usage #{:copy-src :copy-dst}})


(defn release
  [request]
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [request 0]
   :dao.nao.wgpu/id :source :dao.nao.wgpu/action :release})


(defn readback
  [request generation]
  {:dao.nao.wgpu/op :dao.nao.wgpu/readback :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [request 0]
   :dao.nao.wgpu/source {:resource :source :generation generation :revision [1 0]
                         :offset [0 0] :size [4 0]}})


(defn evidence
  [request event sequence]
  (cond-> {:dao.nao.wgpu/device :device :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/event event}
    request (assoc :dao.nao.wgpu/request [request 0])
    sequence (assoc :dao.nao.wgpu/sequence [sequence 0])))


(defn append
  [s c]
  (first (boundary/append! s c)))


(defn event
  [s f]
  (first (boundary/event s f)))


(defn accept
  [s request sequence]
  (-> s
      (event (evidence request :dao.nao.wgpu/dispatched sequence))
      (event (evidence request :dao.nao.wgpu/submitted sequence))))


(defn warm
  []
  (-> (boundary/open :device 1)
      (append (buffer 1 :source))
      (accept 1 1)
      (event (evidence nil :dao.nao.wgpu/completed 1))))


(defn- custody
  [s]
  (dissoc s :last-request :requests :request-order))


(deftest zero-effect-refusals-and-duplicate-disposition
  (let [s (warm)
        [same reply] (boundary/append! s (buffer 1 :source))
        [conflict _] (boundary/append! s (buffer 1 :different))
        [stale out] (boundary/append! s (readback 2 7))]
    (is (identical? s same))
    (is (:duplicate? reply))
    (is (identical? s conflict))
    (is (= (custody s) (custody stale)))
    (is (= :stale (get-in out [:facts 0 :dao.nao.wgpu/reason])))))


(deftest early-prefix-and-unknown-acceptance
  (let [s (append (warm) (readback 2 1))
        s (event s (evidence 2 :dao.nao.wgpu/dispatched 2))
        early (event s (evidence nil :dao.nao.wgpu/completed 2))
        unknown (event early (evidence 2 :dao.nao.wgpu/acceptance-unknown 2))
        [same out] (boundary/append! unknown (release 3))
        accepted (event unknown (evidence 2 :dao.nao.wgpu/submitted 2))]
    (is (= [1 0] (:prefix early)))
    (is (identical? unknown same))
    (is (= :dao.stream/full (:dao.stream/outcome out)))
    (is (= [2 0] (:prefix accepted)))
    (is (get-in accepted [:pending [2 0] :retired?]))))


(defn- destroy-readback
  [s request]
  (event s (assoc (evidence nil :destroyed nil) :backing [:readback [request 0]])))


(deftest readback-staging-outlives-retirement
  (let [s (-> (warm)
              (append (readback 2 1))
              (accept 2 2)
              (event (evidence 2 :readback-unmapped 2))
              (event (evidence nil :dao.nao.wgpu/completed 2)))
        [awaiting out] (boundary/event s
                                       (assoc (evidence 2 :dao.nao.wgpu/readback-ready 2)
                                              :dao.nao.wgpu/data "AAAAAA=="))
        [destroy] (:effects out)
        wrong (destroy-readback awaiting 3)
        done (destroy-readback awaiting 2)]
    (is (= :destroy (:effect destroy)))
    (is (= [:readback [2 0]] (:backing destroy)))
    (is (= :live (get-in s [:ledger :entries [:readback [2 0]] :phase])))
    (is (= :quarantined-destroy (get-in awaiting [:ledger :entries [:readback [2 0]] :phase])))
    (is (= awaiting wrong))
    (is (= [0 0] (get-in (ledger/summary (:ledger done)) [:prospective :readback])))
    (is (= (ledger/summary (:ledger (warm))) (ledger/summary (:ledger done))))
    (is (= [2 0] (get-in out [:facts 0 :dao.nao.wgpu/request])))))


(deftest deterministic-eviction-waits-for-confirmation
  (let [s (boundary/open :device 1 {:budgets {:device [131072 0]}})
        put (fn [s n id]
              (-> s
                  (append (assoc (buffer n id) :dao.nao.wgpu/reconstructible? true
                                 :dao.nao.wgpu/digest (apply str (repeat 64 "a"))))
                  (accept n n)
                  (event (evidence nil :dao.nao.wgpu/completed n))))
        s (-> s (put 1 :old) (put 2 :new))
        [reclaim eviction] (boundary/append! s (buffer 3 :next))
        destroy (first (:effects eviction))
        [reserved out] (boundary/event reclaim
                                       (assoc (evidence 3 :destroyed nil) :backing (:backing destroy)))]
    (is (= :old (get-in eviction [:facts 0 :dao.nao.wgpu/id])))
    (is (= {:effect :destroy :backing [1 1] :request [3 0] :child nil
            :scope {:epoch 1 :kind :backing}} destroy))
    (is (= 2 (:backings (ledger/summary (:ledger reclaim)))))
    (is (= :dispatch (get-in out [:effects 0 :effect])))
    (is (= 2 (:backings (ledger/summary (:ledger reserved)))))))


(defn put-done
  [s command sequence]
  (let [request (first (:dao.nao.wgpu/request command))]
    (-> s (append command) (accept request sequence)
        (event (evidence nil :dao.nao.wgpu/completed sequence)))))


(deftest replacement-pins-the-old-generation
  (let [s (-> (warm) (append (readback 2 1)) (accept 2 2))
        replacement (assoc (buffer 3 :source) :dao.nao.wgpu/generation 1
                           :dao.nao.wgpu/expected-revision [1 0] :dao.nao.wgpu/next-revision [2 0])
        s (-> s (append replacement) (accept 3 3))
        [retired out] (boundary/event s (evidence nil :dao.nao.wgpu/completed 3))]
    (is (= [1 2] (get-in s [:resources :source])))
    (is (= :live (get-in s [:ledger :entries [1 1] :phase])))
    (is (= :quarantined-destroy (get-in retired [:ledger :entries [1 1] :phase])))
    (is (= [1 1] (get-in out [:effects 0 :backing])))))


(deftest child-destruction-precedes-parent-debit
  (let [s (-> (warm)
              (assoc-in [:backing-children [1 1]] [[:bind-group :group] [:view :image]])
              (append (release 2))
              (accept 2 2))
        [s out] (boundary/event s (evidence nil :dao.nao.wgpu/completed 2))
        ack (fn [s child]
              (boundary/event s (assoc (evidence nil :destroyed nil)
                                       :backing [1 1] :child child)))
        [same _] (ack s nil)
        [s view] (ack s [:bind-group :group])
        [s parent] (ack s [:view :image])
        [done _] (ack s nil)]
    (is (nil? (get-in s [:resources :source])))
    (is (= [:bind-group :group] (get-in out [:effects 0 :child])))
    (is (= [:view :image] (get-in view [:effects 0 :child])))
    (is (nil? (get-in parent [:effects 0 :child])))
    (is (= :quarantined-destroy (get-in same [:ledger :entries [1 1] :phase])))
    (is (= [65536 0] (get-in (ledger/summary (:ledger s)) [:prospective :device])))
    (is (zero? (:backings (ledger/summary (:ledger done)))))))


(deftest external-lease-returns-once-after-fence-and-destroy
  (let [c {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [1 0]
           :dao.nao.wgpu/id :source :dao.nao.wgpu/action :put :dao.nao.wgpu/kind :import :dao.nao.wgpu/next-revision [1 0]
           :dao.nao.wgpu/extent [16 16 1] :dao.nao.wgpu/format :rgba8unorm :dao.nao.wgpu/lease :lease/frame}
        s (boundary/open :device 1 {:imports {:lease/frame {:bytes [65536 0] :valid? true :fence-required? true}}})
        s (put-done s c 1)
        [same duplicate] (boundary/append! s (assoc c :dao.nao.wgpu/request [2 0] :dao.nao.wgpu/id :other))
        s (put-done same (release 3) 2)
        [s fenced] (boundary/event s (assoc (evidence nil :provider-fence nil) :lease :lease/frame))
        proof (assoc (evidence nil :destroyed nil) :backing [1 1])
        [done returned] (boundary/event s proof)
        [same-done replay] (boundary/event done proof)]
    (is (= [2 0] (:last-request same)))
    (is (= :provider (get-in duplicate [:facts 0 :dao.nao.wgpu/reason])))
    (is (= [1 1] (get-in fenced [:effects 0 :backing])))
    (is (= [{:effect :return-lease :lease :lease/frame}] (:effects returned)))
    (is (identical? done same-done))
    (is (empty? (:effects replay)))))


(deftest gap-fences-the-epoch-and-stale-evidence
  (let [s (-> (warm) (append (readback 2 1)) (accept 2 2))
        [lost out] (boundary/event s (evidence nil :facts-gap nil))
        [_ blocked] (boundary/append! lost (release 3))
        fresh (event lost (assoc (evidence nil :dao.nao.wgpu/ready nil) :dao.nao.wgpu/epoch 2))
        ignored (event fresh (evidence nil :dao.nao.wgpu/completed 2))
        proved (event ignored (evidence nil :teardown-proven nil))]
    (is (= :dao.nao.wgpu/lost (get-in out [:facts 0 :dao.nao.wgpu/event])))
    (is (= :dao.stream/full (:dao.stream/outcome blocked)))
    (is (= 2 (:epoch fresh)))
    (is (identical? fresh ignored))
    (is (= 2 (:backings (ledger/summary (get-in fresh [:isolated 1 :ledger])))))
    (is (empty? (:isolated proved)))))


(defn texture
  [request id format]
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [request 0]
   :dao.nao.wgpu/id id :dao.nao.wgpu/action :put :dao.nao.wgpu/kind :texture :dao.nao.wgpu/next-revision [1 0]
   :dao.nao.wgpu/format format :dao.nao.wgpu/extent [3 2 1] :dao.nao.wgpu/usage #{:copy-src :render-attachment}})


(deftest correlates-readback-and-execution-failure
  (let [m (mock/open 1 {:device :device})
        [m _] (mock/execute m (texture 1 :source :rgba8unorm))
        c {:dao.nao.wgpu/op :dao.nao.wgpu/readback :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [2 0] :dao.nao.wgpu/format :rgba8unorm
           :dao.nao.wgpu/source {:resource :source :generation 1 :revision [1 0] :rect [0 0 3 2]}}
        [m2 trace] (mock/execute m c)
        ready (last (mapcat :facts trace))
        [failed faults] (mock/execute m c {:submit :reject})
        failure (first (filter #(= :dao.nao.wgpu/execution-failed (:dao.nao.wgpu/event %)) (mapcat :facts faults)))
        [unchanged invalid] (mock/execute m c {:submit :validation-failed})
        refusal (last (mapcat :facts invalid))]
    (is (= [:device 1 [2 0] [2 0] :dao.nao.wgpu/readback-ready :rgba8unorm 256 [3 2]]
           ((juxt :dao.nao.wgpu/device :dao.nao.wgpu/epoch :dao.nao.wgpu/request :dao.nao.wgpu/sequence :dao.nao.wgpu/event :dao.nao.wgpu/format :dao.nao.wgpu/stride :dao.nao.wgpu/extent) ready)))
    (is (= [0 0] (get-in (mock/accounting m2) [:prospective :readback])))
    (is (= [[2 0] [2 0] :validation] ((juxt :dao.nao.wgpu/request :dao.nao.wgpu/sequence :dao.nao.wgpu/reason) failure)))
    (is (= [2 0] (:prefix (mock/accounting failed))))
    (is (= [1 0] (:prefix (mock/accounting unchanged))))
    (is (= [[2 0] :dao.nao.wgpu/refused :dao.nao.wgpu/validation-failed] ((juxt :dao.nao.wgpu/request :dao.nao.wgpu/event :dao.nao.wgpu/detail) refusal)))))


(deftest timeout-cancels-delivery-without-dropping-staging
  (let [s (-> (warm) (append (readback 2 1)) (accept 2 2)
              (event (evidence 2 :readback-cancel nil)))
        s (event s (evidence nil :dao.nao.wgpu/completed 2))
        [held early] (boundary/event s (assoc (evidence 2 :dao.nao.wgpu/readback-ready 2) :dao.nao.wgpu/data "AAAAAA=="))
        [awaiting out] (boundary/event held (evidence 2 :readback-unmapped 2))]
    (is (= [65536 0] (get-in (ledger/summary (:ledger held)) [:prospective :readback])))
    (is (empty? (:effects early)))
    (is (= :destroy (get-in out [:effects 0 :effect])))
    (is (= [0 0] (get-in (ledger/summary (:ledger (destroy-readback awaiting 2))) [:prospective :readback])))
    (is (empty? (:facts out)))))


(deftest standalone-ledger-estimates
  (is (= [196608 0] (ledger/texture-bytes 512 512 1 10 1 :bc1-rgba-unorm)))
  (is (= [131072 0] (ledger/texture-bytes 64 64 1 1 4 :depth24plus-stencil8)))
  (is (= [327680 0] (ledger/pipeline-bytes :shader-module [1 0]))))


(deftest early-readback-is-delivered-once-after-certified-prefix
  (let [s (-> (warm) (append (readback 2 1)) (accept 2 2))
        ready (assoc (evidence 2 :dao.nao.wgpu/readback-ready 2) :dao.nao.wgpu/data "AAAAAA==")
        [early withheld] (boundary/event (event s (evidence 2 :readback-unmapped 2)) ready)
        [retired delivered] (boundary/event early (evidence nil :dao.nao.wgpu/completed 2))
        [same duplicate] (boundary/event retired ready)]
    (is (empty? (:facts withheld)))
    (is (= [65536 0] (get-in (ledger/summary (:ledger early)) [:prospective :readback])))
    (is (= [2 0] (get-in delivered [:facts 1 :dao.nao.wgpu/request])))
    (is (= :destroy (get-in delivered [:effects 0 :effect])))
    (is (= [0 0] (get-in (ledger/summary (:ledger (destroy-readback retired 2))) [:prospective :readback])))
    (is (identical? same retired))
    (is (empty? (:facts duplicate)))))


(deftest stale-dedup-floor-never-reexecutes
  (let [s (boundary/open :device 1 {:dedup-count 1})
        s (-> s (put-done (buffer 1 :first) 1) (put-done (buffer 2 :second) 2))
        [same result] (boundary/append! s (buffer 1 :first))]
    (is (identical? s same))
    (is (= [[2 0]] (:request-order same)))
    (is (= :stale (get-in result [:facts 0 :dao.nao.wgpu/reason])))
    (is (empty? (:effects result)))))


(deftest sixteen-resources-stay-resident-with-repeated-reads
  (let [commands (mapv #(buffer % (keyword (str "buffer-" %))) (range 1 17))
        warm (mock/replay (mock/open 1 {:device :device}) commands)
        reads (mapv (fn [i]
                      (let [slot (inc (mod i 16))]
                        (assoc (readback (+ 17 i) slot) :dao.nao.wgpu/source
                               {:resource (keyword (str "buffer-" slot)) :generation slot
                                :revision [1 0] :offset [0 0] :size [4 0]})))
                    (range 64))
        a (mock/replay (:mock warm) reads)
        b (mock/replay (:mock warm) reads)]
    (is (= (:trace a) (:trace b)))
    (is (= (:accounting a) (:accounting b)))
    (is (= 16 (get-in a [:accounting :resources])))
    (is (= 16 (get-in a [:accounting :backings])))
    (is (= [1048576 0] (get-in a [:accounting :prospective :device])))))


(deftest surfaces-share-device-budget
  (let [config (fn [request slot]
                 {:dao.nao.wgpu/op :dao.nao.wgpu/surface :dao.nao.wgpu/epoch 1
                  :dao.nao.wgpu/request [request 0] :dao.nao.wgpu/action :configure
                  :dao.nao.wgpu/slot slot :dao.nao.wgpu/generation 1
                  :dao.nao.wgpu/extent [64 64] :dao.nao.wgpu/format :rgba8unorm
                  :dao.nao.wgpu/alpha :opaque :dao.nao.wgpu/transfer :srgb})
        s (boundary/open :device 1 {:budgets {:device [262144 0]}
                                    :surfaces {:a {:backings 2} :b {:backings 2}}})
        s (-> s (put-done (config 1 :a) 1) (put-done (config 2 :b) 2))
        [same out] (boundary/append! s (buffer 3 :compute/output))]
    (is (= 2 (count (:surfaces s))))
    (is (= (custody s) (custody same)))
    (is (= :capacity (get-in out [:facts 0 :dao.nao.wgpu/reason])))))


(deftest lease-count-ceiling-includes-all-resident-imports
  (let [token #(keyword "lease" (str "frame-" %))
        provider {:bytes [65536 0] :valid? true}
        s (boundary/open :device 1 {:imports (into {} (map #(vector (token %) provider)) (range 1 34))})
        c (fn [request]
            {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/epoch 1
             :dao.nao.wgpu/request [request 0] :dao.nao.wgpu/id (token request)
             :dao.nao.wgpu/action :put :dao.nao.wgpu/kind :import
             :dao.nao.wgpu/next-revision [1 0] :dao.nao.wgpu/extent [2 2 1]
             :dao.nao.wgpu/format :rgba8unorm :dao.nao.wgpu/lease (token request)})
        full (reduce #(put-done %1 (c %2) %2) s (range 1 33))
        [same out] (boundary/append! full (c 33))]
    (is (= (custody full) (custody same)))
    (is (= 32 (count (:leases full))))
    (is (= [2097152 0] (get-in (ledger/summary (:ledger full)) [:prospective :import])))
    (is (= :capacity (get-in out [:facts 0 :dao.nao.wgpu/reason])))))


(deftest atlas-successors-wait-in-order-and-partial-write-isolates
  (let [s (boundary/open :device 1 {:atlas-ids #{:source}})
        s (-> s (put-done (assoc (texture 1 :source :rgba8unorm) :dao.nao.wgpu/usage #{:copy-src :copy-dst}) 1)
              (append {:dao.nao.wgpu/op :dao.nao.wgpu/readback :dao.nao.wgpu/epoch 1
                       :dao.nao.wgpu/request [2 0] :dao.nao.wgpu/format :rgba8unorm
                       :dao.nao.wgpu/source {:resource :source :generation 1 :revision [1 0] :rect [0 0 1 1]}})
              (accept 2 2))
        patch (fn [request prior next]
                {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/epoch 1
                 :dao.nao.wgpu/request [request 0] :dao.nao.wgpu/action :patch
                 :dao.nao.wgpu/id :source :dao.nao.wgpu/kind :texture :dao.nao.wgpu/generation 1
                 :dao.nao.wgpu/expected-revision [prior 0] :dao.nao.wgpu/next-revision [next 0]
                 :dao.nao.wgpu/mip 0 :dao.nao.wgpu/origin [0 0 0] :dao.nao.wgpu/extent [1 1 1]
                 :dao.nao.wgpu/layout {:bytes-per-row 4 :rows-per-image 1} :dao.nao.wgpu/data "AAAAAA=="})
        [s first-wait] (boundary/append! s (patch 3 1 2))
        [s second-wait] (boundary/append! s (patch 4 2 3))
        [same duplicate] (boundary/append! s (patch 5 1 2))
        [s first-dispatch] (boundary/event s (evidence nil :dao.nao.wgpu/completed 2))
        s (accept s 3 3)
        [s second-dispatch] (boundary/event s (evidence nil :dao.nao.wgpu/completed 3))
        s (event s (evidence 4 :dao.nao.wgpu/dispatched 4))
        [lost failure] (boundary/event s (evidence 4 :dao.nao.wgpu/execution-failed 4))]
    (is (empty? (:effects first-wait)))
    (is (empty? (:effects second-wait)))
    (is (= [5 0] (:last-request same)))
    (is (= :stale (get-in duplicate [:facts 0 :dao.nao.wgpu/reason])))
    (is (= [3 0] (get-in first-dispatch [:effects 0 :correlation :dao.nao.wgpu/request])))
    (is (= [4 0] (get-in second-dispatch [:effects 0 :correlation :dao.nao.wgpu/request])))
    (is (= [2 0] (get-in s [:backings [1 1] :revision])))
    (is (= :lost (:status lost)))
    (is (get-in lost [:backings [1 1] :unreadable?]))
    (is (= :dao.nao.wgpu/lost (get-in failure [:facts 1 :dao.nao.wgpu/event])))))


(deftest budget-admission-resumes-after-certified-retirement
  (let [s (boundary/open :device 1 {:budgets {:device [131072 0]}})
        s (-> s
              (put-done (assoc (buffer 1 :source) :dao.nao.wgpu/reconstructible? true
                               :dao.nao.wgpu/digest (apply str (repeat 64 "a"))) 1)
              (append (readback 2 1))
              (accept 2 2))
        [waiting admitted] (boundary/append! s (buffer 3 :next))
        [reclaim out] (boundary/event waiting (evidence nil :dao.nao.wgpu/completed 2))
        proof (assoc (evidence 3 :destroyed nil) :backing [1 1])
        [reserved resumed] (boundary/event reclaim proof)
        [same duplicate] (boundary/event reserved proof)]
    (is (= :waiting-budget (get-in waiting [:pending [3 0] :status])))
    (is (empty? (:effects admitted)))
    (is (= [1 1] (get-in out [:effects 0 :backing])))
    (is (= :dispatch (get-in resumed [:effects 0 :effect])))
    (is (identical? reserved same))
    (is (empty? (:effects duplicate)))))


(deftest transient-staging-deduplicates-throttles-and-reaps
  (let [start (mock/open 1 {:device :device :max-in-flight 32})
        [warm _] (mock/execute start (buffer 1 :source))
        patch (fn [request]
                {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/epoch 1
                 :dao.nao.wgpu/request [request 0] :dao.nao.wgpu/action :patch
                 :dao.nao.wgpu/id :source :dao.nao.wgpu/kind :buffer :dao.nao.wgpu/generation 1
                 :dao.nao.wgpu/expected-revision [(dec request) 0]
                 :dao.nao.wgpu/next-revision [request 0]
                 :dao.nao.wgpu/offset [0 0] :dao.nao.wgpu/data "AAAAAA=="})
        full (reduce (fn [m n] (first (mock/execute m (patch n) {:complete? false})))
                     warm (range 2 18))
        [same refused] (mock/execute full (patch 18) {:complete? false})
        [retired _] (mock/event same (evidence nil :dao.nao.wgpu/completed 17))
        aged (reduce
               (fn [m n]
                 (first (mock/execute m {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 1
                                         :dao.nao.wgpu/request [n 0] :dao.nao.wgpu/steps []})))
               retired (range 18 22))]
    (is (= 16 (:in-flight (mock/accounting full))))
    (is (= [65536 0] (get-in (mock/accounting full) [:prospective :transient])))
    (is (= :dao.stream/full (get-in refused [0 :dao.stream/outcome])))
    (is (= (:boundary same) (:boundary full)))
    (is (= [65536 0] (get-in (mock/accounting retired) [:prospective :transient])))
    (is (= [0 0] (get-in (mock/accounting aged) [:prospective :transient])))))


(def plane-lease :camera/frame)


(defn- plane
  [request id format]
  (assoc (texture request id format) :dao.nao.wgpu/extent [2 2 1] :dao.nao.wgpu/lease plane-lease
         :dao.nao.wgpu/usage #{:sampled :copy-src}))


(defn- program-command
  [request id code bindings]
  {:dao.nao.wgpu/op :dao.nao.wgpu/program :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [request 0]
   :dao.nao.wgpu/id id :dao.nao.wgpu/wgsl code :dao.nao.wgpu/digest (jing/blake3 code) :dao.nao.wgpu/bindings bindings :dao.nao.wgpu/vertex []})


(defn- compute-pass
  [request program op]
  {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [request 0]
   :dao.nao.wgpu/steps [{:kind :compute :ops [(merge {:program program :entry "main" :dispatch [1 1 1]} op)]}]})


(defn- planar-state
  []
  (let [planes {:video/y {:format :r8unorm :extent [2 2 1]}
                :video/uv {:format :rg8unorm :extent [2 2 1]}}
        code (str "@group(0) @binding(0) var y: texture_2d<f32>;\n"
                  "@group(0) @binding(1) var uv: texture_2d<f32>;\n"
                  "@compute @workgroup_size(1) fn main() {}")
        bindings [[[0 0] :texture #{:compute} {:sample :float :dim :2d}]
                  [[0 1] :texture #{:compute} {:sample :float :dim :2d}]]]
    (-> (boundary/open :device 1 {:imports {plane-lease {:bytes [65536 0] :valid? true
                                                         :fence-required? true :planes planes}}})
        (put-done (plane 1 :video/y :r8unorm) 1)
        (put-done (plane 2 :video/uv :rg8unorm) 2)
        (put-done (program-command 3 :video/convert code bindings) 3))))


(def plane-reader
  (compute-pass 4 :video/convert
                {:bind {[0 0] {:resource :video/y :generation 1 :revision [1 0]}
                        [0 1] {:resource :video/uv :generation 2 :revision [1 0]}}}))


(deftest pending-and-unknown-planar-consumers-survive-epoch-loss
  (let [start (planar-state)
        pending (append start plane-reader)
        [same retry] (boundary/append! pending (assoc (release 5) :dao.nao.wgpu/id :video/y))
        unknown (-> pending
                    (event (evidence 4 :dao.nao.wgpu/dispatched 4))
                    (event (evidence 4 :dao.nao.wgpu/acceptance-unknown 4))
                    (event (evidence nil :dao.nao.wgpu/completed 4)))
        fresh (-> unknown
                  (event (evidence nil :dao.nao.wgpu/lost nil))
                  (event (assoc (evidence nil :dao.nao.wgpu/ready nil) :dao.nao.wgpu/epoch 2)))
        [torn down] (boundary/event fresh (evidence nil :teardown-proven nil))
        [done returned] (boundary/event torn (assoc (evidence nil :provider-fence nil) :lease plane-lease))
        [_ repeated] (boundary/event done (assoc (evidence nil :provider-fence nil) :lease plane-lease))]
    (is (identical? same pending))
    (is (= :dao.stream/full (:dao.stream/outcome retry)))
    (is (= [65536 0] (get-in (ledger/summary (:ledger start)) [:prospective :import])))
    (is (= #{[1 1] [1 2]} (get-in pending [:leases plane-lease :backings])))
    (is (= (get-in pending [:pending [4 0] :pins]) (get-in unknown [:pending [4 0] :pins])))
    (is (= #{[1 1] [1 2]} (into #{} (filter #(and (integer? (first %)) (= 1 (first %))))
                                (get-in pending [:pending [4 0] :pins]))))
    (is (= [3 0] (:prefix unknown)))
    (is (= :unknown (get-in fresh [:isolated 1 :pending [4 0] :status])))
    (is (empty? (:effects down)))
    (is (= [{:effect :return-lease :lease plane-lease :epoch 1}] (:effects returned)))
    (is (empty? (:effects repeated)))))


(deftest planar-lease-remains-until-both-members-retire
  (let [s (-> (planar-state) (append plane-reader) (accept 4 4)
              (append (assoc (release 5) :dao.nao.wgpu/id :video/y)) (accept 5 5)
              (append (assoc (release 6) :dao.nao.wgpu/id :video/uv)) (accept 6 6))
        [s fenced] (boundary/event s (assoc (evidence nil :provider-fence nil) :lease plane-lease))
        [s retired] (boundary/event s (evidence nil :dao.nao.wgpu/completed 6))
        [s trail] (loop [s s work (:effects retired) trail []]
                    (if-let [{:keys [effect backing child] :as action} (first work)]
                      (if (= :destroy effect)
                        (let [[s reply] (boundary/event s (assoc (evidence nil :destroyed nil)
                                                                 :backing backing :child child))]
                          (recur s (into (vec (next work)) (:effects reply)) (conj trail action)))
                        (recur s (next work) (conj trail action)))
                      [s trail]))]
    (is (empty? (:effects fenced)))
    (is (= 1 (count (filter #(= :bind-group (first (:child %))) trail))))
    (is (= #{[1 1] [1 2]} (into #{} (keep #(when (and (= :destroy (:effect %)) (nil? (:child %)))
                                             (:backing %))) trail)))
    (is (= {:effect :return-lease :lease plane-lease} (last trail)))
    (is (empty? (:leases s)))
    (is (= [0 0] (get-in (ledger/summary (:ledger s)) [:prospective :import])))))


(defn- configure
  [request slot generation]
  {:dao.nao.wgpu/op :dao.nao.wgpu/surface :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [request 0] :dao.nao.wgpu/action :configure
   :dao.nao.wgpu/slot slot :dao.nao.wgpu/generation generation :dao.nao.wgpu/extent [16 16] :dao.nao.wgpu/format :rgba8unorm
   :dao.nao.wgpu/alpha :opaque :dao.nao.wgpu/transfer :srgb})


(defn- render-to
  [request slot generation op]
  {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [request 0] :dao.nao.wgpu/attempt [:render/frame request]
   :dao.nao.wgpu/present? true :dao.nao.wgpu/surface {:slot slot :generation generation}
   :dao.nao.wgpu/steps [{:kind :render :colors [{:target :surface :load :clear :store :store :clear [0 0 0 1]}]
                         :ops [(merge {:program :gpu/mesh :entry {:vertex "vs" :fragment "fs"}
                                       :draw {:count 3} :dao.nao.wgpu/stencil-reference 0} op)]}]})


(def demo-wgsl
  (str "@vertex fn vs() -> @builtin(position) vec4f {return vec4f(0);}\n"
       "@vertex fn other() -> @builtin(position) vec4f {return vec4f(1);}\n"
       "@fragment fn fs() -> @location(0) vec4f {return vec4f(1);}"))


(def surface-options
  {:device :device :surfaces {:a {:backings 2 :milestone :native-present-return}
                              :b {:backings 2 :milestone :native-present-return}
                              :c {:backings 2 :milestone :native-present-return}}})


(deftest aligned-upload-staging-pitch-and-charge
  (let [buffer {:kind :buffer}
        texture {:kind :texture :format :rgba8unorm :extent [128 4 3]
                 :mips 1 :dimension :2d-array}
        copy {:extent [65 2 2] :origin [1 1 1]
              :layout {:bytes-per-row 260 :rows-per-image 2}}]
    (is (= {:length 16 :charge 16}
           (boundary/aligned-upload buffer {:data "AAAAAAAAAAAAAAAAAAAAAA=="})))
    (is (= {:length 17 :charge 32}
           (boundary/aligned-upload buffer {:data "AAAAAAAAAAAAAAAAAAAAAAA="})))
    (is (= {:pitch 512 :row-bytes 260 :rows 2 :charge 2048
            :extent [65 2 2] :origin [1 1 1]}
           (boundary/aligned-upload texture copy)))
    (is (= {:pitch 256 :row-bytes 256 :rows 2 :charge 1024
            :extent [64 2 2] :origin [1 1 1]}
           (boundary/aligned-upload texture (assoc copy :extent [64 2 2]))))))


(deftest aligned-upload-staging-option-preserves-command-and-changes-physical-charge
  (let [s (warm)
        c {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 1
           :dao.nao.wgpu/request [2 0] :dao.nao.wgpu/steps []
           :dao.nao.wgpu/uploads [{:resource :source :generation 1
                                   :dao.nao.wgpu/expected-revision [1 0]
                                   :dao.nao.wgpu/next-revision [2 0]
                                   :data "AQIDBA=="}]}
        [packed packed-out] (boundary/append! s c)
        [aligned aligned-out] (boundary/append! (assoc-in s [:options :aligned-upload-staging?] true) c)
        packed-plan (get-in packed [:pending [2 0]])
        aligned-plan (get-in aligned [:pending [2 0]])]
    (is (= [4 0] (:upload-bytes packed-plan)))
    (is (= [16 0] (:upload-bytes aligned-plan)))
    (is (not= (:upload-key packed-plan) (:upload-key aligned-plan)))
    (doseq [out [packed-out aligned-out]]
      (is (= :dao.stream/ok (:dao.stream/outcome out)))
      (is (= (command/normalize c) (get-in out [:effects 0 :plan :command]))))))


(deftest synchronous-presentation-retries-without-consuming-request-under-budget-pressure
  (let [source-size [(count demo-wgsl) 0]
        module (first (ledger/pipeline-bytes :shader-module source-size))
        pipeline (first (ledger/pipeline-bytes :render-pipeline source-size))
        options (assoc surface-options :budgets {:device [(+ module pipeline (* 3 65536)) 0]})
        s (-> (boundary/open :device 1 options)
              (put-done (configure 1 :a 1) 1)
              (put-done (program-command 2 :gpu/mesh demo-wgsl []) 2)
              (put-done (assoc (buffer 3 :source) :dao.nao.wgpu/reconstructible? true
                               :dao.nao.wgpu/digest (jing/blake3 "seed")) 3)
              (append (readback 4 1))
              (accept 4 4))
        command (render-to 5 :a 1 {})
        [waiting async] (boundary/append! s command)
        synchronous (assoc-in s [:options :synchronous-presentation?] true)
        [same full] (boundary/append! synchronous command)
        retired (event same (evidence nil :dao.nao.wgpu/completed 4))
        [reclaim effects] (boundary/append! retired command)
        [reserved resumed] (boundary/event reclaim (assoc (evidence 5 :destroyed nil)
                                                          :backing [1 1]))]
    (is (= :waiting-budget (get-in waiting [:pending [5 0] :status])))
    (is (= {:dao.stream/outcome :dao.stream/ok :facts [] :effects []} async))
    (is (identical? synchronous same))
    (is (= {:dao.stream/outcome :dao.stream/full :dao.stream/retry? true
            :facts [] :effects []} full))
    (is (= [1 1] (get-in effects [:effects 0 :backing])))
    (is (= [5 0] (get-in reserved [:surface-credits :a])))
    (is (= :dispatch (get-in resumed [:effects 0 :effect])))))


(defn- pipeline-keys
  [s]
  (into #{} (filter #(= :pipeline (first %))) (keys (get-in s [:ledger :entries]))))


(deftest signatures-include-static-state-and-exclude-dynamic-stencil-reference
  (let [s (-> (boundary/open :device 1 surface-options)
              (put-done (configure 1 :a 1) 1)
              (put-done (program-command 2 :gpu/mesh demo-wgsl []) 2))
        base {:state {:topology :triangle-list :cull :none}
              :constants {"light" {:type :f32 :value 1}}
              :specialization-digest (jing/blake3 "first")}
        variants [(assoc base :dao.nao.wgpu/stencil-reference 7)
                  (assoc base :specialization-digest (jing/blake3 "second"))
                  (assoc-in base [:constants "light" :value] 0.5)
                  (assoc-in base [:state :cull] :back)
                  (assoc base :entry {:vertex "other" :fragment "fs"})]
        key-for (fn [op] (-> (append s (render-to 3 :a 1 op)) pipeline-keys first))
        key (key-for base)]
    (is (some? key))
    (is (= key (key-for (first variants))))
    (is (= 5 (count (set (cons key (map key-for (rest variants)))))))))


(deftest presentation-credit-fences-outdated-generation
  (let [s (-> (boundary/open :device 1 surface-options)
              (put-done (configure 1 :a 1) 1)
              (put-done (configure 2 :b 1) 2)
              (put-done (program-command 3 :gpu/mesh demo-wgsl []) 3))
        [same cap] (boundary/append! s (configure 4 :c 1))
        s (-> same (append (render-to 5 :a 1 {})) (accept 5 4))
        [unchanged full] (boundary/append! s (render-to 6 :a 1 {}))
        [s outdated] (boundary/event s (assoc (evidence 5 :dao.nao.wgpu/presented 4)
                                              :dao.nao.wgpu/attempt [:render/frame 5] :dao.nao.wgpu/surface :a
                                              :dao.nao.wgpu/generation 1 :dao.nao.wgpu/result :outdated))
        [no-effect stale] (boundary/append! s (render-to 6 :a 1 {}))
        s (-> no-effect (event (evidence nil :dao.nao.wgpu/completed 4)) (put-done (configure 7 :a 2) 5))]
    (is (identical? same (first (boundary/append! same (configure 4 :c 1)))))
    (is (= :capacity (get-in cap [:facts 0 :dao.nao.wgpu/reason])))
    (is (= [5 0] (:last-request unchanged)))
    (is (= :dao.stream/full (:dao.stream/outcome full)))
    (is (empty? (:effects outdated)))
    (is (nil? (get-in no-effect [:surfaces :a])))
    (is (= :stale (get-in stale [:facts 0 :dao.nao.wgpu/reason])))
    (is (= 2 (get-in s [:surfaces :a :generation])))
    (is (= 1 (get-in s [:surfaces :b :generation])))))


(deftest settled-acceptance-cannot-be-replaced-by-contradictory-evidence
  (let [s (-> (warm) (append (readback 2 1)) (accept 2 2))]
    (doseq [fault [(evidence 2 :dao.nao.wgpu/submitted 2)
                   (evidence 2 :dao.nao.wgpu/submitted 3)
                   (evidence 2 :dao.nao.wgpu/acceptance-unknown 2)
                   (evidence 2 :dao.nao.wgpu/refused nil)
                   (evidence nil :dao.nao.wgpu/completed 3)]]
      (is (= [s {:facts [] :effects []}] (boundary/event s fault))))))


(deftest failed-child-or-backing-cleanup-remains-quarantined
  (let [start (boundary/open :device 1 {:budgets {:device [65536 0]}})
        c (assoc (buffer 1 :source) :dao.nao.wgpu/reconstructible? true :dao.nao.wgpu/digest (jing/blake3 "seed"))
        start (put-done start c 1)]
    (doseq [child [nil [:view :cached]]]
      (let [start (cond-> start child (assoc-in [:backing-children [1 1]] [child]))
            [waiting out] (boundary/append! start (buffer 2 :next))
            [failure response] (boundary/event waiting (assoc (evidence 2 :destroy-failed nil)
                                                              :backing [1 1] :child child))
            [same late] (boundary/event failure (assoc (evidence 2 :destroyed nil)
                                                       :backing [1 1] :child child))]
        (is (= child (get-in out [:effects 0 :child])))
        (is (= :dao.nao.wgpu/execution-failed (get-in response [:facts 0 :dao.nao.wgpu/event])))
        (is (= :quarantined-destroy (get-in failure [:ledger :entries [1 1] :phase])))
        (is (= [65536 0] (get-in (ledger/summary (:ledger failure)) [:prospective :device])))
        (is (nil? (get-in failure [:pending [2 0]])))
        (is (identical? failure same))
        (is (empty? (:effects late)))))))


(deftest budget-suspended-pass-pins-transitive-closure
  (let [code "@group(0) @binding(0) var<uniform> value: vec4f; @compute @workgroup_size(1) fn main() {}"
        module (ledger/pipeline-bytes :shader-module [(count code) 0])
        binary (ledger/pipeline-bytes :compute-pipeline [(count code) 0])
        limit [(+ (first module) (first binary) 131072) 0]
        s (-> (boundary/open :device 1 {:budgets {:device limit}})
              (put-done (assoc (buffer 1 :source) :dao.nao.wgpu/reconstructible? true :dao.nao.wgpu/digest (jing/blake3 "seed")) 1)
              (put-done (assoc (buffer 2 :uniform) :dao.nao.wgpu/usage #{:uniform}) 2)
              (put-done (program-command 3 :work/compute code [[[0 0] :uniform #{:compute} {}]]) 3)
              (append (readback 4 1)) (accept 4 4))
        c (compute-pass 5 :work/compute {:bind {[0 0] {:resource :uniform :generation 2 :revision [1 0]}}})
        [admitted held] (boundary/append! s c)
        [reclaim began] (boundary/event admitted (evidence nil :dao.nao.wgpu/completed 4))
        [resumed out] (boundary/event reclaim (assoc (evidence 5 :destroyed nil) :backing [1 1]))
        pins (get-in admitted [:pending [5 0] :pins])]
    (is (= :waiting-budget (get-in admitted [:pending [5 0] :status])))
    (is (empty? (:effects held)))
    (is (contains? pins [1 2]))
    (is (= #{:module :pipeline} (set (keep #(when (keyword? (first %)) (first %)) pins))))
    (is (= pins (get-in resumed [:pending [5 0] :pins])))
    (is (= [1 1] (get-in began [:effects 0 :backing])))
    (is (= :dispatch (get-in out [:effects 0 :effect])))))


(deftest combined-surface-occupancy-and-pipeline-sublimit
  (let [code "@compute @workgroup_size(1) fn main() {}"
        s (-> (boundary/open :device 1 (assoc surface-options :budgets
                                              {:device [589824 0] :pipeline [327680 0]}))
              (put-done (configure 1 :a 1) 1)
              (put-done (configure 2 :b 1) 2)
              (put-done (program-command 3 :compute/a code []) 3)
              (put-done (program-command 4 :compute/b code []) 4))
        [same declined] (boundary/append! s (compute-pass 5 :compute/b {}))]
    (is (= 2 (count (:surfaces s))))
    (is (= [327680 0] (get-in (ledger/summary (:ledger s)) [:prospective :pipeline])))
    (is (= [589824 0] (get-in (ledger/summary (:ledger s)) [:prospective :device])))
    (is (= (custody same) (custody s)))
    (is (= :capacity (get-in declined [:facts 0 :dao.nao.wgpu/reason])))))


(defn- pan-scene
  []
  (let [code (str "@group(0) @binding(0) var image:texture_2d<f32>; "
                  "@vertex fn vs(@location(0) p:vec2f) -> @builtin(position) vec4f {return vec4f(p,0.,1.);} "
                  "@fragment fn fs() -> @location(0) vec4f {return textureLoad(image,vec2i(0),0);}")
        program (assoc (program-command 2 :gpu/mesh code [[[0 0] :texture #{:fragment} {:sample :float :dim :2d}]])
                       :dao.nao.wgpu/vertex [{:stride 8 :step :vertex :attrs [[0 0 :float32x2]]}])
        named #(keyword %1 (str "item-" %2))
        pairs (mapv (fn [i]
                      (let [request (+ 3 (* 2 i))]
                        [(assoc (texture request (named "img" i) :rgba8unorm)
                                :dao.nao.wgpu/usage #{:sampled})
                         (assoc (buffer (inc request) (named "vertex" i))
                                :dao.nao.wgpu/usage #{:vertex} :dao.nao.wgpu/size [24 0])]))
                    (range 16))
        draws (mapv (fn [i]
                      {:program :gpu/mesh :entry {:vertex "vs" :fragment "fs"}
                       :dao.nao.wgpu/stencil-reference 0 :draw {:count 3}
                       :bind {[0 0] {:resource (named "img" i) :generation (inc (* 2 i))
                                     :revision [1 0]}}
                       :vertices {0 {:resource (named "vertex" i) :generation (+ 2 (* 2 i))
                                     :revision [1 0] :size [24 0] :offset [0 0]}}})
                    (range 16))]
    {:setup (into [(configure 1 :a 1) program] cat pairs) :draws draws}))


(deftest thousand-frame-pan-reuses-image-vertex-and-pipeline-backing
  (let [{:keys [setup draws]} (pan-scene)
        warm (:mock (mock/replay (mock/open 1 surface-options) setup))
        draw (fn [m i]
               (let [c (assoc-in (render-to (+ 35 i) :a 1 {}) [:dao.nao.wgpu/steps 0 :ops]
                                 (mapv #(assoc % :viewport [(mod i 11) (mod i 17) 40 40 0 1]) draws))]
                 (first (mock/execute m c))))
        first-frame (draw warm 0)
        end (reduce draw first-frame (range 1 1000))]
    (is (= 32 (:resources (mock/accounting end))))
    (is (= [1034 0] (:prefix (mock/accounting end))))
    (is (= [35 0] (get-in first-frame [:boundary :ledger :allocation-sequence])))
    (is (= [35 0] (get-in end [:boundary :ledger :allocation-sequence])))
    (is (= (mock/accounting first-frame) (assoc (mock/accounting end) :prefix [35 0])))))


(deftest writer-only-ingress-orders-competing-producers-and-retries
  (let [handle (mock/open-stream 1 {:device :device :dedup-count 2 :surfaces (:surfaces surface-options)})
        write #(stream/append! handle (dissoc % :dao.nao.wgpu/request))
        display (configure 1 :a 1)
        compute (program-command 2 :gpu/mesh demo-wgsl [])
        draw (render-to 3 :a 1 {})
        receipts [(write display) (write compute) (write draw)]
        submitted (filter #(= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %)) (mapcat :facts receipts))
        replay (stream/append! handle compute)
        stale (stream/append! handle display)]
    (is (= #{:writer :closable} (stream/declared-surfaces handle)))
    (is (= :dao.stream/wgpu (get-in (stream/descriptor handle) [:dao.stream/descriptor :dao.stream/type])))
    (is (= [[1 0] [2 0] [3 0]] (mapv :dao.nao.wgpu/request submitted)))
    (is (= [[1 0] [2 0] [3 0]] (mapv :dao.nao.wgpu/sequence submitted)))
    (is (:duplicate? replay))
    (is (empty? (:facts replay)))
    (is (= :stale (get-in stale [:facts 0 :dao.nao.wgpu/reason])))
    (is (= :dao.nao.wgpu/closed (get-in (stream/close! handle) [:facts 0 :dao.nao.wgpu/event])))
    (is (empty? (:facts (stream/close! handle))))
    (is (= :dao.stream/closed (:dao.stream/outcome (write draw))))))


(defn- patch-buffer
  [request revision data]
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [request 0] :dao.nao.wgpu/action :patch :dao.nao.wgpu/kind :buffer
   :dao.nao.wgpu/id :source :dao.nao.wgpu/generation 1 :dao.nao.wgpu/expected-revision [revision 0]
   :dao.nao.wgpu/next-revision [(inc revision) 0] :dao.nao.wgpu/offset [0 0] :dao.nao.wgpu/data data})


(defn- refused-without-effects
  [s command]
  (let [[same reply] (boundary/append! s command)]
    (is (= (custody s) (custody same)))
    (is (empty? (:effects reply)))
    (is (or (= :dao.stream/invalid-value (:dao.stream/outcome reply))
            (= :dao.nao.wgpu/refused (get-in reply [:facts 0 :dao.nao.wgpu/event]))))))


(deftest metadata-pitch-attachment-and-stale-version-mutation-matrix
  (let [texture (assoc (texture 1 :source :rgba8unorm) :dao.nao.wgpu/usage #{:sampled :copy-src :copy-dst :render-attachment})
        s (-> (boundary/open :device 1)
              (put-done texture 1)
              (put-done (program-command 2 :gpu/mesh demo-wgsl []) 2))
        target {:resource :source :generation 1 :dao.nao.wgpu/expected-revision [1 0] :dao.nao.wgpu/next-revision [2 0]}
        render {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [3 0]
                :dao.nao.wgpu/steps [{:kind :render :colors [{:target target :load :clear :clear [0 0 0 0] :store :store}]
                                      :ops [{:program :gpu/mesh :entry {:vertex "vs" :fragment "fs"}
                                             :dao.nao.wgpu/stencil-reference 1 :draw {:count 3}}]}]}
        patch {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [3 0]
               :dao.nao.wgpu/action :patch :dao.nao.wgpu/id :source :dao.nao.wgpu/kind :texture :dao.nao.wgpu/generation 1
               :dao.nao.wgpu/expected-revision [1 0] :dao.nao.wgpu/next-revision [2 0]
               :dao.nao.wgpu/mip 0 :dao.nao.wgpu/origin [0 0 0] :dao.nao.wgpu/extent [1 1 1]
               :dao.nao.wgpu/layout {:bytes-per-row 4 :rows-per-image 1} :dao.nao.wgpu/data "AQIDBA=="}
        read {:dao.nao.wgpu/op :dao.nao.wgpu/readback :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [3 0] :dao.nao.wgpu/format :rgba8unorm
              :dao.nao.wgpu/source {:resource :source :generation 1 :revision [1 0] :rect [0 0 1 1]}}]
    (doseq [valid [render patch read]] (is (seq (:effects (second (boundary/append! s valid))))))
    (doseq [[path value] {[:dao.nao.wgpu/layout :bytes-per-row] 3 [:dao.nao.wgpu/layout :rows-per-image] 0
                          [:dao.nao.wgpu/extent] [1 1 0] [:dao.nao.wgpu/origin] [1 200 0] [:dao.nao.wgpu/mip] 1
                          [:dao.nao.wgpu/generation] 2 [:dao.nao.wgpu/expected-revision] [2 0] [:dao.nao.wgpu/next-revision] [3 0]
                          [:dao.nao.wgpu/data] "AAA="}]
      (refused-without-effects s (assoc-in patch path value)))
    (doseq [[path value] {[:mip] 1 [:mips] 2 [:layer] 2 [:layers] 4 [:format] :r8unorm
                          [:aspect] :depth-only [:dimension] :cube [:generation] 2
                          [:dao.nao.wgpu/next-revision] [3 0]}]
      (refused-without-effects s (assoc-in render (into [:dao.nao.wgpu/steps 0 :colors 0 :target] path) value)))
    (refused-without-effects s (assoc-in render [:dao.nao.wgpu/steps 0 :ops 0 :state :multisample] {:count 4}))
    (refused-without-effects (assoc-in s [:backings [1 1] :usage] #{:copy-src}) patch)
    (refused-without-effects (assoc-in s [:backings [1 1] :usage] #{:copy-src}) render)
    (refused-without-effects (assoc-in s [:options :max-metadata-bytes] 1) render)
    (refused-without-effects (assoc-in s [:options :max-held-command-bytes] 1) read)
    (let [released (put-done s (release 3) 3)
          fresh (put-done released (assoc texture :dao.nao.wgpu/request [4 0]) 4)]
      (doseq [old [patch read render]]
        (refused-without-effects released (assoc old :dao.nao.wgpu/request [4 0]))
        (refused-without-effects fresh (assoc old :dao.nao.wgpu/request [5 0])))
      (refused-without-effects fresh (assoc (release 5) :dao.nao.wgpu/generation 1 :dao.nao.wgpu/expected-revision [1 0])))))


(deftest storage-writes-check-versions-usage-access-and-failure
  (let [code "@group(0) @binding(0) var out: texture_storage_2d<rgba8unorm, write>; @compute @workgroup_size(1) fn main() {}"
        program (program-command 2 :gpu/store code [[[0 0] :storage-texture #{:compute}
                                                     {:access :write-only :format :rgba8unorm :dim :2d}]])
        s (-> (boundary/open :device 1)
              (put-done (assoc (texture 1 :source :rgba8unorm) :dao.nao.wgpu/usage #{:copy-src :storage-binding}) 1)
              (put-done program 2))
        dest {:resource :source :generation 1 :dao.nao.wgpu/expected-revision [1 0] :dao.nao.wgpu/next-revision [2 0]}
        pass (compute-pass 3 :gpu/store {:bind {[0 0] dest}})
        read {:dao.nao.wgpu/op :dao.nao.wgpu/readback :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [4 0] :dao.nao.wgpu/format :rgba8unorm
              :dao.nao.wgpu/source {:resource :source :generation 1 :revision [1 0] :rect [0 0 1 1]}}
        ref-path [:dao.nao.wgpu/steps 0 :ops 0 :bind [0 0]]
        [pending _] (boundary/append! s pass)
        unknown (-> pending (event (evidence 3 :dao.nao.wgpu/dispatched 3))
                    (event (evidence 3 :dao.nao.wgpu/acceptance-unknown 3)))
        failed (-> unknown (event (evidence 3 :dao.nao.wgpu/execution-failed 3))
                   (event (evidence nil :dao.nao.wgpu/completed 3)))]
    (doseq [[key value] {:generation 2 :dao.nao.wgpu/expected-revision [2 0] :dao.nao.wgpu/next-revision [3 0] :mip 3}]
      (refused-without-effects s (assoc-in pass (conj ref-path key) value)))
    (refused-without-effects s (assoc-in pass ref-path {:resource :source :generation 1 :revision [1 0]}))
    (refused-without-effects (assoc-in s [:backings [1 1] :usage] #{:copy-src}) pass)
    (refused-without-effects (assoc-in s [:programs :gpu/store :bindings 0 3 :access] :read-write) pass)
    (refused-without-effects (assoc-in s [:programs :gpu/store :bindings 0 3 :format] :r32uint) pass)
    (is (= :dao.stream/full (:dao.stream/outcome (second (boundary/append! unknown read)))))
    (is (get-in failed [:backings [1 1] :unreadable?]))
    (refused-without-effects failed read)
    (let [[rebuild out] (boundary/append! failed (assoc (texture 4 :source :rgba8unorm)
                                                        :dao.nao.wgpu/generation 1 :dao.nao.wgpu/expected-revision [1 0]
                                                        :dao.nao.wgpu/next-revision [2 0]))]
      (is (not (identical? rebuild failed)))
      (is (= :dispatch (get-in out [:effects 0 :effect]))))))


(deftest mock-transport-error-reconciles-or-isolates
  (let [[m _] (mock/execute (mock/open 1 {:device :device}) (buffer 1 :source))
        [unknown trace] (mock/execute m (patch-buffer 2 1 "AQIDBA==") {:submit :transport-error})
        s (:boundary unknown)
        completed (event s (evidence nil :dao.nao.wgpu/completed 2))
        resolved (event completed (evidence 2 :dao.nao.wgpu/submitted 2))
        lost (event completed (evidence nil :dao.nao.wgpu/lost nil))
        [torn _] (boundary/event lost (evidence nil :teardown-proven nil))]
    (is (= :dao.stream/transport-error (get-in trace [0 :dao.stream/outcome])))
    (is (= :unknown (get-in s [:pending [2 0] :status])))
    (is (= :dao.stream/full (:dao.stream/outcome (second (boundary/append! s (readback 3 1))))))
    (is (= [1 0] (:prefix completed)))
    (is (= [2 0] (:prefix resolved)))
    (is (= [2 0] (get-in resolved [:backings [1 1] :revision])))
    (is (= [65536 0] (get-in (ledger/summary (:ledger completed)) [:prospective :transient])))
    (is (zero? (:backings (ledger/summary (:ledger torn)))))))


(deftest readback-unmap-and-delivery-failures-hold-staging
  (doseq [[fault confirmation] [[:readback-unmap-failed :readback-unmapped]
                                [:readback-delivery-failed :readback-delivery-settled]]]
    (let [s (-> (warm) (append (readback 2 1)) (accept 2 2)
                (event (evidence 2 :readback-unmapped 2))
                (event (evidence nil :dao.nao.wgpu/completed 2))
                (event (evidence 2 fault 2)))
          fact (assoc (evidence 2 :dao.nao.wgpu/readback-ready 2) :dao.nao.wgpu/data "AAAAAA==")
          [held reply] (boundary/event s fact)
          [same _] (boundary/event held (evidence 2 confirmation 3))
          [done delivered] (boundary/event held (evidence 2 confirmation 2))]
      (is (empty? (:facts reply)))
      (is (identical? held same))
      (is (= [65536 0] (get-in (ledger/summary (:ledger held)) [:prospective :readback])))
      (is (empty? (:effects reply)))
      (is (= :destroy (get-in delivered [:effects 0 :effect])))
      (is (= [65536 0] (get-in (ledger/summary (:ledger done)) [:prospective :readback])))
      (is (= [0 0] (get-in (ledger/summary (:ledger (destroy-readback done 2))) [:prospective :readback])))
      (is (= :dao.nao.wgpu/readback-ready (get-in delivered [:facts 0 :dao.nao.wgpu/event]))))))


(defn- seeded-buffer
  [request]
  (assoc (buffer request :source) :dao.nao.wgpu/reconstructible? true
         :dao.nao.wgpu/digest (jing/blake3-bytes (base64/decode "AAAAAA=="))))


(deftest mixed-eviction-tie-break-and-exact-restore
  (let [code "@compute @workgroup_size(1) fn main() {}"
        [module] (ledger/pipeline-bytes :shader-module [(count code) 0])
        [binary] (ledger/pipeline-bytes :compute-pipeline [(count code) 0])
        s (-> (boundary/open :device 1 {:budgets {:device [(+ module binary 65536) 0]}})
              (put-done (seeded-buffer 1) 1)
              (put-done (program-command 2 :work/compute code []) 2)
              (put-done (compute-pass 3 :work/compute {}) 3))
        pipeline (first (pipeline-keys s))
        s (update s :ledger ledger/touch [[1 1] pipeline] [10 0])
        request (assoc (buffer 4 :pressure) :dao.nao.wgpu/size [131072 0])
        [reclaim output] (boundary/append! s request)
        [after-named _] (boundary/event reclaim (assoc (evidence 4 :destroyed nil) :backing [1 1]))
        [reserved _] (boundary/event after-named (assoc (evidence 4 :destroyed nil) :backing pipeline))
        s (-> reserved (accept 4 4) (event (evidence nil :dao.nao.wgpu/completed 4)))
        [_ missing] (boundary/append! s (readback 5 1))
        restore (assoc (seeded-buffer 5) :dao.nao.wgpu/generation 1 :dao.nao.wgpu/data "AAAAAA==")
        s' (put-done s restore 5)]
    (is (= [[1 1] pipeline] (mapv :backing (:effects output))))
    (is (= :dao.nao.wgpu/evicted (get-in output [:facts 0 :dao.nao.wgpu/event])))
    (is (= :needs-upload (get-in missing [:facts 0 :dao.nao.wgpu/reason])))
    (doseq [wrong [(assoc restore :dao.nao.wgpu/generation 2)
                   (assoc restore :dao.nao.wgpu/next-revision [2 0])
                   (assoc restore :dao.nao.wgpu/data "AQIDBA==")
                   (assoc restore :dao.nao.wgpu/digest (jing/blake3 "different"))]]
      (refused-without-effects s wrong))
    (is (= [1 1] (get-in s' [:resources :source])))
    (is (= [1 0] (get-in s' [:backings [1 1] :revision])))
    (is (= :dispatch (get-in (second (boundary/append! s' (readback 6 1))) [:effects 0 :effect])))))


(deftest failed-staging-and-rollover-retain-charges-until-cleanup
  (let [s (-> (warm)
              (assoc-in [:ledger :budgets :transient] [65536 0])
              (append (patch-buffer 2 1 "AQIDBA=="))
              (event (evidence 2 :dao.nao.wgpu/dispatched 2))
              (event (evidence 2 :dao.nao.wgpu/execution-failed 2)))
        stage (get-in s [:pending [2 0] :upload-key])
        [reaped out] (boundary/event s (evidence nil :dao.nao.wgpu/completed 2))
        [clean _] (boundary/event reaped (assoc (evidence nil :destroyed nil) :backing stage))
        s (put-done clean (assoc (buffer 3 :source) :dao.nao.wgpu/generation 1 :dao.nao.wgpu/expected-revision [1 0]
                                 :dao.nao.wgpu/next-revision [2 0]) 3)
        a (assoc (patch-buffer 4 2 "AQIDBA==") :dao.nao.wgpu/generation 2)
        b (assoc (patch-buffer 5 3 "AgMEBQ==") :dao.nao.wgpu/generation 2)
        in-flight (-> s (append a) (accept 4 4))
        [same refusal] (boundary/append! in-flight b)
        retired (event in-flight (evidence nil :dao.nao.wgpu/completed 4))
        step (fn [s n] (put-done s {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [n 0] :dao.nao.wgpu/steps []} n))
        aged (reduce step retired (range 5 8))
        [quarantined reap] (boundary/event (append aged {:dao.nao.wgpu/op :dao.nao.wgpu/pass
                                                         :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [8 0]
                                                         :dao.nao.wgpu/steps []})
                                           (evidence 8 :dao.nao.wgpu/dispatched 8))
        fresh-key (get-in in-flight [:pending [4 0] :upload-key])
        reclaimed (-> quarantined
                      (event (assoc (evidence nil :destroyed nil) :backing fresh-key))
                      (event (evidence 8 :dao.nao.wgpu/submitted 8))
                      (event (evidence nil :dao.nao.wgpu/completed 8)))]
    (is (= [65536 0] (get-in (ledger/summary (:ledger reaped)) [:prospective :transient])))
    (is (= :quarantined-destroy (get-in reaped [:ledger :entries stage :phase])))
    (is (= stage (get-in out [:effects 0 :backing])))
    (is (nil? (get-in clean [:ledger :entries stage])))
    (is (= (custody in-flight) (custody same)))
    (is (= :capacity (get-in refusal [:facts 0 :dao.nao.wgpu/reason])))
    (is (= fresh-key (get-in reap [:effects 0 :backing])))
    (is (= :dispatch (get-in (second (boundary/append! reclaimed (assoc b :dao.nao.wgpu/request [9 0]))) [:effects 0 :effect])))))


(deftest atlas-predispatch-refusal-cancels-descendants-before-competing-successors
  (let [s (-> (boundary/open :device 1 {:atlas-ids #{:source}})
              (put-done (buffer 1 :source) 1)
              (append (readback 2 1)) (accept 2 2)
              (append (patch-buffer 3 1 "AQIDBA=="))
              (append (patch-buffer 4 2 "AgMEBQ=="))
              (event (evidence nil :dao.nao.wgpu/completed 2)))
        [refused out] (boundary/event s (assoc (evidence 3 :dao.nao.wgpu/refused nil) :dao.nao.wgpu/reason :validation))
        [reserved dispatch] (boundary/append! refused (patch-buffer 5 1 "AQIDBA=="))
        [same duplicate] (boundary/append! reserved (patch-buffer 6 1 "AgMEBQ=="))
        done (-> reserved (accept 5 3) (event (evidence nil :dao.nao.wgpu/completed 3)))]
    (is (= [[3 0] [4 0]] (mapv :dao.nao.wgpu/request (:facts out))))
    (is (= [1 0] (get-in refused [:backings [1 1] :revision])))
    (is (nil? (get-in refused [:writer-claims [1 1]])))
    (is (= [0 0] (get-in (ledger/summary (:ledger refused)) [:prospective :transient])))
    (is (= :dispatch (get-in dispatch [:effects 0 :effect])))
    (is (identical? reserved same))
    (is (= :dao.stream/full (:dao.stream/outcome duplicate)))
    (is (= [2 0] (get-in done [:backings [1 1] :revision])))))


(deftest drain-failure-refuses-waiter-without-certifying-reader
  (let [s (-> (boundary/open :device 1 {:budgets {:device [131072 0]}})
              (put-done (seeded-buffer 1) 1)
              (append (readback 2 1)) (accept 2 2)
              (append (buffer 3 :pressure)))
        [settled out] (boundary/event s (evidence 3 :drain-failed nil))]
    (is (= :waiting-budget (get-in s [:pending [3 0] :status])))
    (is (= :capacity (get-in out [:facts 0 :dao.nao.wgpu/reason])))
    (is (= [1 0] (:prefix settled)))
    (is (= :submitted (get-in settled [:pending [2 0] :status])))
    (is (empty? (:effects out)))
    (is (nil? (get-in settled [:pending [3 0]])))
    (is (= (:ledger s) (:ledger settled)))))


(deftest pending-thirty-second-import-rejection-and-fresh-credit-reuse
  (let [id #(keyword "lease" (str "frame-" %))
        provider {:bytes [65536 0] :valid? true}
        imports (into {} (map #(vector (id %) provider)) (range 1 35))
        import (fn [request token]
                 {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [request 0]
                  :dao.nao.wgpu/id (id token) :dao.nao.wgpu/action :put :dao.nao.wgpu/kind :import :dao.nao.wgpu/next-revision [1 0]
                  :dao.nao.wgpu/extent [2 2 1] :dao.nao.wgpu/format :rgba8unorm :dao.nao.wgpu/lease (id token)})
        s (reduce (fn [s n] (put-done s (import n n) n))
                  (boundary/open :device 1 {:imports imports}) (range 1 32))
        pending (append s (import 32 32))
        [same retry] (boundary/append! pending (import 33 33))
        full (-> pending (accept 32 32) (event (evidence nil :dao.nao.wgpu/completed 32)))
        [denied cap] (boundary/append! full (import 33 33))
        released (put-done denied (assoc (release 34) :dao.nao.wgpu/id (id 1)) 33)
        [clean out] (boundary/event released (assoc (evidence nil :destroyed nil) :backing [1 1]))
        restored (put-done clean (import 35 34) 34)]
    (is (= 32 (count (:leases pending))))
    (is (identical? pending same))
    (is (= :dao.stream/full (:dao.stream/outcome retry)))
    (is (= :capacity (get-in cap [:facts 0 :dao.nao.wgpu/reason])))
    (is (= [(id 1)] (mapv :lease (:effects out))))
    (is (= 32 (count (:leases restored))))
    (is (contains? (:leases restored) (id 34)))))


(defn render-eviction-trace
  []
  (let [[module] (ledger/pipeline-bytes :shader-module [(count demo-wgsl) 0])
        [binary] (ledger/pipeline-bytes :render-pipeline [(count demo-wgsl) 0])
        {:keys [trace accounting]}
        (mock/replay (mock/open 1 (assoc surface-options :budgets {:device [(+ 327680 module binary) 0]}))
                     [(configure 1 :a 1) (configure 2 :b 1) (seeded-buffer 3)
                      (program-command 4 :gpu/mesh demo-wgsl [])
                      (render-to 5 :a 1 {}) (render-to 6 :b 1 {}) (buffer 7 :pressure)])]
    [trace accounting]))


(deftest render-presentation-eviction-trace-golden
  (let [[trace accounting :as replay] (render-eviction-trace)
        facts (mapcat :facts trace)]
    (is (= [:a :b] (mapv :dao.nao.wgpu/surface (filter #(= :dao.nao.wgpu/presented (:dao.nao.wgpu/event %)) facts))))
    (is (= [:source] (mapv :dao.nao.wgpu/id (filter #(= :dao.nao.wgpu/evicted (:dao.nao.wgpu/event %)) facts))))
    (is (= [7 0] (:prefix accounting)))
    (is (= "4a8cead569b5015a50b919b59b0dc9fafb6ea3db54000f2fc9778d92c17e8aff" (jing/blake3-bytes (jing/canonical-bytes replay))))))


(deftest failed-program-and-surface-creates-release-only-after-destroy
  (let [start (boundary/open :device 1 surface-options)
        commands [(program-command 1 :gpu/first demo-wgsl [])
                  (program-command 2 :gpu/second (str demo-wgsl " ") [])
                  (configure 3 :a 1) (configure 4 :a 2)]]
    (reduce (fn [s c]
              (let [request (first (:dao.nao.wgpu/request c))
                    failed (-> s (append c) (event (evidence request :dao.nao.wgpu/dispatched request))
                               (event (evidence request :dao.nao.wgpu/execution-failed request)))
                    [retired out] (boundary/event failed (evidence nil :dao.nao.wgpu/completed request))
                    [destroy] (:effects out)
                    done (event retired (assoc (evidence nil :destroyed nil) :backing (:backing destroy)))]
                (is (pos? (get-in (ledger/summary (:ledger failed)) [:prospective :device 0])))
                (is (= :destroy (:effect destroy)))
                (is (= :quarantined-destroy (get-in failed [:ledger :entries (:backing destroy) :phase])))
                (is (= :quarantined-destroy (get-in retired [:ledger :entries (:backing destroy) :phase])))
                (is (empty? (:programs done)))
                (is (empty? (:surfaces done)))
                (is (= [0 0] (get-in (ledger/summary (:ledger done)) [:prospective :device])))
                done))
            start commands)))


(deftest one-step-refuses-read-plus-write-aliases
  (let [code "@compute @workgroup_size(1) fn main() {}"
        program (program-command 2 :gpu/store code [[[0 0] :read-only-storage #{:compute} {}]
                                                    [[0 1] :storage #{:compute} {}]])
        s (-> (boundary/open :device 1 surface-options)
              (put-done (assoc (buffer 1 :source) :dao.nao.wgpu/usage #{:storage}) 1)
              (put-done program 2)
              (put-done (assoc (texture 3 :image :rgba8unorm) :dao.nao.wgpu/usage #{:sampled :storage-binding}) 3)
              (put-done (program-command 4 :gpu/mesh demo-wgsl
                                         [[[0 0] :texture #{:fragment} {:sample :float :dim :2d}]
                                          [[0 1] :storage-texture #{:fragment} {:access :write-only :format :rgba8unorm :dim :2d}]]) 4)
              (put-done (configure 5 :a 1) 5))
        binding (fn [id g]
                  {[0 0] {:resource id :generation g :revision [1 0]}
                   [0 1] {:resource id :generation g :dao.nao.wgpu/expected-revision [1 0] :dao.nao.wgpu/next-revision [2 0]}})]
    (doseq [c [(compute-pass 6 :gpu/store {:bind (binding :source 1)})
               (render-to 6 :a 1 {:bind (binding :image 2)})]]
      (let [[_ out] (boundary/append! s c)]
        (is (= :validation (get-in out [:facts 0 :dao.nao.wgpu/reason])))
        (is (empty? (:effects out)))))))


(deftest two-ops-cannot-collapse-the-same-write-revision
  (let [program (program-command 2 :gpu/store "@compute @workgroup_size(1) fn main() {}"
                                 [[[0 0] :storage #{:compute} {}]])
        s (-> (boundary/open :device 1)
              (put-done (assoc (buffer 1 :source) :dao.nao.wgpu/usage #{:storage}) 1)
              (put-done program 2))
        c (compute-pass 3 :gpu/store {:bind {[0 0] {:resource :source :generation 1
                                                    :dao.nao.wgpu/expected-revision [1 0] :dao.nao.wgpu/next-revision [2 0]}}})
        [op] (get-in c [:dao.nao.wgpu/steps 0 :ops])
        next (-> op (assoc-in [:bind [0 0] :dao.nao.wgpu/expected-revision] [2 0])
                 (assoc-in [:bind [0 0] :dao.nao.wgpu/next-revision] [3 0]))
        [_ rejected] (boundary/append! s (assoc-in c [:dao.nao.wgpu/steps 0 :ops] [op op]))
        [admitted out] (boundary/append! s (update c :dao.nao.wgpu/steps conj {:kind :compute :ops [next]}))]
    (is (= :validation (get-in rejected [:facts 0 :dao.nao.wgpu/reason])))
    (is (empty? (:effects rejected)))
    (is (= :dispatch (get-in out [:effects 0 :effect])))
    (is (= [3 0] (get-in admitted [:pending [3 0] :writes [1 1]])))))


(deftest texture-creation-dimension-bounds-view-dimensions
  (let [s (boundary/open :device 1)
        put (assoc (texture 1 :image :rgba8unorm) :dao.nao.wgpu/extent [4 4 6] :dao.nao.wgpu/usage #{:sampled})]
    (doseq [bad [(assoc put :dao.nao.wgpu/dimension :2d)
                 (assoc put :dao.nao.wgpu/dimension :cube :dao.nao.wgpu/extent [4 4 5])
                 (assoc put :dao.nao.wgpu/dimension :cube-array :dao.nao.wgpu/extent [4 2 12])]]
      (is (= :validation (get-in (second (boundary/append! s bad)) [:facts 0 :dao.nao.wgpu/reason]))))
    (let [s (-> s (put-done (assoc put :dao.nao.wgpu/dimension :2d :dao.nao.wgpu/extent [4 4 1]) 1)
                (put-done (program-command 2 :gpu/array "@compute @workgroup_size(1) fn main() {}"
                                           [[[0 0] :texture #{:compute} {:sample :float :dim :2d-array}]]) 2))
          c (compute-pass 3 :gpu/array {:bind {[0 0] {:resource :image :generation 1 :revision [1 0]
                                                      :dimension :2d-array}}})]
      (is (= :2d (get-in s [:backings [1 1] :dimension])))
      (is (= :validation (get-in (second (boundary/append! s c)) [:facts 0 :dao.nao.wgpu/reason]))))))


(deftest depth-and-stencil-clear-loads-require-their-quantities
  (let [s (put-done (boundary/open :device 1) (texture 1 :source :depth24plus-stencil8) 1)
        c {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [2 0]
           :dao.nao.wgpu/steps [{:kind :render :colors [] :ops []
                                 :depth-stencil {:target {:resource :source :generation 1
                                                          :dao.nao.wgpu/expected-revision [1 0] :dao.nao.wgpu/next-revision [2 0]}
                                                 :depth-load :clear :depth-clear 0.5
                                                 :stencil-load :clear :stencil-clear 1}}]}]
    (is (command/valid? c))
    (is (seq (:effects (second (boundary/append! s c)))))
    (doseq [field [:depth-clear :stencil-clear]]
      (let [bad (update-in c [:dao.nao.wgpu/steps 0 :depth-stencil] dissoc field)
            [same out] (boundary/append! s bad)]
        (is (false? (command/valid? bad)))
        (is (identical? same s))
        (is (= :dao.stream/invalid-value (:dao.stream/outcome out)))))))


(deftest retired-readback-cancel-and-failure-schedule-staging-destruction
  (let [reserved (append (warm) (readback 2 1))
        complete (evidence nil :dao.nao.wgpu/completed 2)
        retired (-> reserved (accept 2 2) (event complete) (event (evidence 2 :readback-unmapped 2)))
        failed (-> reserved (event (evidence 2 :dao.nao.wgpu/dispatched 2))
                   (event (evidence 2 :dao.nao.wgpu/execution-failed 2)) (event complete))
        [cancelled reply] (boundary/event retired (evidence 2 :readback-cancel nil))
        failed-after-retirement (event retired (evidence 2 :dao.nao.wgpu/execution-failed 2))
        late (event failed (assoc (evidence 2 :dao.nao.wgpu/readback-ready 2) :dao.nao.wgpu/data "AAAAAA=="))]
    (is (= :dao.nao.wgpu/readback-failed (get-in reply [:facts 0 :dao.nao.wgpu/event])))
    (doseq [done [cancelled failed failed-after-retirement late]]
      (is (empty? (:pending done)))
      (is (= :quarantined-destroy (get-in done [:ledger :entries [:readback [2 0]] :phase])))
      (is (= [0 0] (get-in (ledger/summary (:ledger (destroy-readback done 2))) [:prospective :readback]))))
    (is (identical? failed late))))


(deftest recovering-mock-handle-closes-current-epoch
  (let [cell (atom (mock/open 1 {:device :device}))
        handle (mock/stream-handle cell)]
    (swap! cell #(first (mock/event % (evidence nil :dao.nao.wgpu/lost nil))))
    (swap! cell #(first (mock/event % (assoc (evidence nil :dao.nao.wgpu/ready nil) :dao.nao.wgpu/epoch 2))))
    (is (= 2 (get-in (stream/close! handle) [:facts 0 :dao.nao.wgpu/epoch])))
    (is (= :dao.stream/closed (:dao.stream/outcome (stream/append! handle (buffer 1 :after)))))
    (is (empty? (:facts (stream/close! handle))))))


(deftest refused-request-replays-and-cannot-be-reused
  (let [s (warm)
        bad (readback 2 9)
        [rejected refusal] (boundary/append! s bad)
        [same replay] (boundary/append! rejected bad)
        [unchanged conflict] (boundary/append! rejected (buffer 2 :corrected))
        command (buffer 3 :corrected)
        [admitted fresh] (boundary/append! rejected command)
        [terminal refused] (boundary/event admitted (assoc (evidence 3 :dao.nao.wgpu/refused nil)
                                                           :dao.nao.wgpu/reason :validation))
        [same-terminal terminal-replay] (boundary/append! terminal command)]
    (is (= :stale (get-in refusal [:facts 0 :dao.nao.wgpu/reason])))
    (is (= (:ledger s) (:ledger rejected)))
    (is (identical? rejected same))
    (is (:duplicate? replay))
    (is (= (:facts refusal) (:facts replay)))
    (is (identical? rejected unchanged))
    (is (= :validation (get-in conflict [:facts 0 :dao.nao.wgpu/reason])))
    (is (empty? (:effects conflict)))
    (is (= :dispatch (get-in fresh [:effects 0 :effect])))
    (is (identical? terminal same-terminal))
    (is (= (:facts refused) (:facts terminal-replay)))
    (is (empty? (:effects terminal-replay)))))


(deftest multisampled-target-refuses-patch-and-inline-upload
  (let [target (assoc (texture 1 :source :rgba8unorm) :dao.nao.wgpu/samples 4 :dao.nao.wgpu/usage #{:copy-dst :render-attachment})
        s (put-done (boundary/open :device 1) target 1)
        patch {:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [2 0] :dao.nao.wgpu/id :source :dao.nao.wgpu/action :patch
               :dao.nao.wgpu/kind :texture :dao.nao.wgpu/generation 1 :dao.nao.wgpu/expected-revision [1 0] :dao.nao.wgpu/next-revision [2 0]
               :dao.nao.wgpu/mip 0 :dao.nao.wgpu/origin [0 0 0] :dao.nao.wgpu/extent [1 1 1]
               :dao.nao.wgpu/layout {:bytes-per-row 4 :rows-per-image 1} :dao.nao.wgpu/data "AAAAAA=="}
        pass {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [2 0] :dao.nao.wgpu/steps []
              :dao.nao.wgpu/uploads [(assoc (select-keys patch [:dao.nao.wgpu/expected-revision :dao.nao.wgpu/next-revision])
                                            :resource :source :generation 1 :extent [1 1 1]
                                            :layout (:dao.nao.wgpu/layout patch) :data (:dao.nao.wgpu/data patch))]}]
    (doseq [c [patch pass]]
      (let [[after reply] (boundary/append! s c)]
        (is (= :validation (get-in reply [:facts 0 :dao.nao.wgpu/reason])))
        (is (= (:ledger s) (:ledger after)))
        (is (empty? (:pending after)))
        (is (empty? (:effects reply)))))))


(deftest rejected-pass-keeps-committed-depth-for-same-epoch-reconfigure
  (let [depth (assoc (texture 2 :depth :depth32float) :dao.nao.wgpu/extent [16 16 1]
                     :dao.nao.wgpu/usage #{:render-attachment})
        frame (fn [request generation revision]
                (-> (render-to request :a generation {})
                    (assoc-in [:dao.nao.wgpu/steps 0 :ops] [])
                    (assoc-in [:dao.nao.wgpu/steps 0 :depth-stencil]
                              {:target {:resource :depth :generation generation
                                        :dao.nao.wgpu/expected-revision [revision 0]
                                        :dao.nao.wgpu/next-revision [(inc revision) 0]}
                               :depth-load :clear :depth-clear 1 :depth-store :store})))
        initial (:mock (mock/replay (mock/open 1 surface-options) [(configure 1 :a 1) depth]))]
    (doseq [cause [:occluded :outdated]]
      (let [[reserved dispatch] (boundary/append! (:boundary initial) (frame 15 1 1))
            failure (if (= cause :occluded)
                      (assoc (evidence 15 :dao.nao.wgpu/refused nil)
                             :dao.nao.wgpu/reason :validation :dao.nao.wgpu/detail "surface occluded")
                      (assoc (evidence 15 :surface-outdated nil)
                             :surface-use (get-in dispatch [:effects 0 :plan :surface-use])))
            [failed out] (mock/event (assoc initial :boundary reserved) failure)
            ;; The old producer advanced depth even though no write was submitted.
            [stale pass] (mock/execute failed (frame 18 1 2))
            [configured _] (mock/execute stale (configure 19 :a 2))
            [unchanged fresh] (mock/execute configured (assoc depth :dao.nao.wgpu/request [20 0]))
            replacement (assoc depth :dao.nao.wgpu/request [21 0] :dao.nao.wgpu/generation 1
                               :dao.nao.wgpu/expected-revision [1 0] :dao.nao.wgpu/next-revision [2 0])
            {:keys [mock trace]} (mock/replay unchanged [replacement (frame 22 2 2)])]
        (is (= (if (= cause :occluded) :validation :outdated)
               (some (some-fn :dao.nao.wgpu/reason :dao.nao.wgpu/result) (:facts out))))
        (is (= (= cause :occluded) (contains? (:surfaces (:boundary failed)) :a)))
        (is (= [1 1] (get-in failed [:boundary :resources :depth])))
        (is (= [1 0] (get-in failed [:boundary :backings [1 1] :revision])))
        (is (empty? (:writer-claims (:boundary failed))))
        (when (= cause :occluded)
          ;; Retrying from the committed revision needs no reconfiguration.
          (let [[_ retry] (mock/execute failed (frame 18 1 1))]
            (is (= :ok (some :dao.nao.wgpu/result (mapcat :facts retry))))))
        (is (= :stale (get-in pass [0 :facts 0 :dao.nao.wgpu/reason])))
        (is (= 2 (get-in configured [:boundary :surfaces :a :generation])))
        (is (= :stale (get-in fresh [0 :facts 0 :dao.nao.wgpu/reason])))
        (is (= :ok (some :dao.nao.wgpu/result (mapcat :facts trace))))
        (is (= [3 0] (get-in mock [:boundary :backings [1 2] :revision])))))))


(deftest expired-canvas-before-dispatch-fences-without-queue-acceptance
  (let [opening (-> (boundary/open :device 1 surface-options)
                    (put-done (configure 1 :a 1) 1)
                    (put-done (program-command 2 :gpu/mesh demo-wgsl []) 2))
        reserved (append opening (render-to 3 :a 1 {}))
        fact (assoc (evidence 3 :surface-outdated nil)
                    :surface-use (get-in reserved [:pending [3 0] :surface-use]))
        [next output] (boundary/event reserved fact)
        [_ stale] (boundary/append! next (render-to 4 :a 1 {}))]
    (is (= reserved (event reserved (assoc-in fact [:surface-use :attempt] :attempt/other))))
    (is (= (:last-sequence opening) (:last-sequence next)))
    (is (empty? (:surface-credits next)))
    (is (empty? (:surfaces next)))
    (is (empty? (:pending next)))
    (is (= [:dao.nao.wgpu/presented] (mapv :dao.nao.wgpu/event (:facts output))))
    (is (= :stale (get-in stale [:facts 0 :dao.nao.wgpu/reason])))
    (is (= 2 (get-in (put-done next (configure 5 :a 2) 3) [:surfaces :a :generation])))))


(deftest admitted-copy-contains-resolved-coordinates
  (let [s (-> (warm)
              (put-done (assoc (texture 2 :image :rgba8unorm)
                               :dao.nao.wgpu/extent [8 4 2] :dao.nao.wgpu/mips 2) 2)
              (put-done (assoc (buffer 3 :destination) :dao.nao.wgpu/size [1024 0]) 3))
        copy {:kind :copy :op :texture-to-buffer
              :source {:resource :image :generation 2 :revision [1 0] :mip 1 :layer 1}
              :destination {:resource :destination :generation 3 :offset [4 0]
                            :dao.nao.wgpu/expected-revision [1 0] :dao.nao.wgpu/next-revision [2 0]}
              :layout {:bytes-per-row 256 :rows-per-image 2 :offset [8 0]}}
        pass {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 1
              :dao.nao.wgpu/request [4 0] :dao.nao.wgpu/steps [copy]}
        [_ out] (boundary/append! s pass)
        dispatch (first (:effects out))
        [_ outside] (boundary/append! s (assoc-in pass [:dao.nao.wgpu/steps 0 :destination :offset] [768 0]))]
    (is (= {:dao.nao.wgpu/device :device :dao.nao.wgpu/epoch 1
            :dao.nao.wgpu/request [4 0] :dao.nao.wgpu/sequence [4 0]}
           (:correlation dispatch)))
    (is (= {:kind :copy :op :texture-to-buffer :extent [4 2 1]
            :source {:backing [1 2] :origin [0 0 1] :mip 1 :aspect :all}
            :destination {:backing [1 3] :offset [12 0]}
            :layout {:bytes-per-row 256 :rows-per-image 2}}
           (get-in dispatch [:plan :steps 0])))
    (is (= :validation (get-in outside [:facts 0 :dao.nao.wgpu/reason])))
    (is (empty? (:effects outside)))))


(deftest bind-group-index-is-bounded-before-dispatch
  (let [s (boundary/open :device 1)
        program (fn [idx]
                  (program-command 1 :gpu/sparse demo-wgsl
                                   [[[idx 0] :uniform #{:vertex} {}]]))]
    (is (= :dispatch (get-in (second (boundary/append! s (program 3))) [:effects 0 :effect])))
    (doseq [idx [4 4294967295]]
      (let [[next out] (boundary/append! s (program idx))]
        (is (= :validation (get-in out [:facts 0 :dao.nao.wgpu/reason])))
        (is (empty? (:effects out)))
        (is (= (:ledger s) (:ledger next)))))))


(deftest expired-non-presenting-surface-settles-admission
  (let [opening (-> (boundary/open :device 1 surface-options)
                    (put-done (configure 1 :a 1) 1)
                    (put-done (program-command 2 :gpu/mesh demo-wgsl []) 2))
        command (assoc (render-to 3 :a 1 {}) :dao.nao.wgpu/present? false)
        [reserved dispatch] (boundary/append! opening command)
        token (get-in dispatch [:effects 0 :plan :surface-use])
        expired (assoc (evidence 3 :surface-outdated nil) :surface-use token)
        [settled out] (boundary/event reserved expired)]
    (is (= [1 [:surface :a 1]] ((juxt :generation :backing) token)))
    (is (empty? (:surface-credits reserved)))
    (is (= reserved (event reserved (assoc-in expired [:surface-use :generation] 2))))
    (is (empty? (:pending settled)))
    (is (empty? (:surfaces settled)))
    (is (= :dao.nao.wgpu/refused (get-in out [:facts 0 :dao.nao.wgpu/event])))
    (is (= :outdated (get-in out [:facts 0 :dao.nao.wgpu/detail])))
    (is (= 2 (get-in (put-done settled (configure 4 :a 2) 3) [:surfaces :a :generation])))))


(deftest provisional-destroy-failure-keeps-only-realized-rows-charged
  (let [s (-> (boundary/open :device 1 surface-options)
              (put-done (configure 1 :a 1) 1)
              (put-done (program-command 2 :gpu/mesh demo-wgsl []) 2))
        pass (render-to 3 :a 1 {})
        pass (update-in pass [:dao.nao.wgpu/steps 0 :ops]
                        (fn [[op]] [op (assoc-in op [:entry :vertex] "other")]))
        [reserved _] (boundary/append! s pass)
        [pipeline unused] (seq (get-in reserved [:pending [3 0] :new-pipelines]))
        [rejected out] (boundary/event reserved (assoc (evidence 3 :dao.nao.wgpu/refused nil)
                                                       :dao.nao.wgpu/reason :validation
                                                       :realized #{pipeline}))
        failed (event rejected (assoc (evidence nil :destroy-failed nil) :backing pipeline))
        [closed _] (boundary/event failed (evidence nil :dao.nao.wgpu/closed nil))]
    (is (empty? (:pending rejected)))
    (is (empty? (:surface-credits rejected)))
    (is (= [:destroy pipeline] ((juxt :effect :backing) (first (:effects out)))))
    (is (= :dao.nao.wgpu/refused (get-in out [:facts 0 :dao.nao.wgpu/event])))
    (is (nil? (get-in out [:facts 0 :realized])))
    (is (= :reserved (get-in reserved [:ledger :entries unused :phase])))
    (is (nil? (get-in rejected [:ledger :entries unused])))
    (is (= :quarantined-destroy (get-in failed [:ledger :entries pipeline :phase])))
    (is (= (:ledger failed) (:ledger closed)))
    (is (= :dao.stream/closed (:dao.stream/outcome (second (boundary/append! closed pass)))))
    (is (zero? (:backings (ledger/summary (:ledger (event closed (evidence nil :teardown-proven nil)))))))))


(deftest failed-canvas-cleanup-still-attempts-device-teardown
  (let [s (-> (boundary/open :device 1 surface-options)
              (put-done (configure 1 :a 1) 1)
              (put-done (configure 2 :b 1) 2))
        close (evidence nil :dao.nao.wgpu/closed nil)
        result (fn [scope outcome] (assoc (evidence nil :teardown-result nil) :scope scope :result outcome))
        [closed a] (boundary/event s close)
        [next b] (boundary/event closed (result [:canvas :a] :failed))
        [last-step device] (boundary/event next (result [:canvas :b] :ok))
        [held out] (boundary/event last-step (result [:device] :ok))
        [proved _] (boundary/event held (evidence nil :teardown-proven nil))]
    (is (= [[:canvas :a] [:canvas :b] [:device]]
           (mapv #(get-in % [:effects 0 :scope]) [a b device])))
    (is (= :dao.stream/closed (:dao.stream/outcome (second (boundary/append! closed (configure 3 :a 2))))))
    (is (= closed (event closed (result [:device] :ok))))
    (is (= next (event next (result [:canvas :a] :ok))))
    (is (empty? (:effects out)))
    (is (= (:ledger s) (:ledger held)))
    (is (= held (event held close)))
    (is (= :closed (:status proved)))
    (is (zero? (:backings (ledger/summary (:ledger proved)))))))


(deftest repeated-readbacks-return-to-baseline
  (let [[base _] (mock/execute (mock/open 1 {:device :device}) (buffer 1 :source))
        baseline (select-keys (mock/accounting base) [:backings :prospective :in-flight :readbacks])]
    (reduce (fn [m request]
              (let [[next trace] (mock/execute m (readback request 1))]
                (is (= baseline (select-keys (mock/accounting next) (keys baseline))))
                (is (= 1 (count (filter #(= :dao.nao.wgpu/readback-ready (:dao.nao.wgpu/event %))
                                        (mapcat :facts trace)))))
                next))
            base [2 3 4])))


(deftest isolated-epoch-continues-its-cleanup-after-reopen
  (let [s (put-done (boundary/open :device 1 surface-options) (configure 1 :a 1) 1)
        [lost _] (boundary/event s (evidence nil :dao.nao.wgpu/lost nil))
        reopened (event lost (assoc (evidence nil :dao.nao.wgpu/ready nil) :dao.nao.wgpu/epoch 2))
        [old-canvas-released cleanup] (boundary/event reopened (assoc (evidence nil :teardown-result nil)
                                                                      :scope [:canvas :a] :result :ok))
        [finished _] (boundary/event old-canvas-released (assoc (evidence nil :teardown-result nil)
                                                                :scope [:device] :result :ok))]
    (is (= 2 (:epoch old-canvas-released) (:epoch finished)))
    (is (= (:ledger s) (get-in old-canvas-released [:isolated 1 :ledger])))
    (is (= {:effect :teardown :epoch 1 :scope [:device]} (first (:effects cleanup))))
    (is (empty? (:isolated finished)))
    (is (= (:ledger reopened) (:ledger finished)))))


(deftest facts-admission-at-boundary-ingress
  (let [command (buffer 1 :source)
        admission {:max-fact-bytes 512 :max-diagnostic-bytes 1}
        correlation-bytes (bytes/length (jing/canonical-bytes
                                          (select-keys command [:dao.nao.wgpu/id])))
        invalid {:dao.stream/outcome :dao.stream/invalid-value :facts [] :effects []}]
    (is (boundary/valid-admission? admission))
    (doseq [declaration [(assoc admission :max-fact-bytes 511)
                         (assoc admission :max-diagnostic-bytes 0)
                         (assoc admission :max-diagnostic-bytes 513)]]
      (is (not (boundary/valid-admission? declaration)))
      (let [s (boundary/open :device 1 {:admission declaration})]
        (is (= [s invalid] (boundary/append! s command)))))
    (let [limit (+ 512 correlation-bytes)
          exact (boundary/open :device 1 {:admission (assoc admission :max-fact-bytes limit)})
          narrow (boundary/open :device 1 {:admission (assoc admission :max-fact-bytes (dec limit))})]
      (is (= :dispatch (get-in (second (boundary/append! exact command)) [:effects 0 :effect])))
      (is (= [narrow invalid] (boundary/append! narrow command)))
      (is (= [narrow invalid] (boundary/append! narrow (assoc command :dao.nao.wgpu/epoch 0)))))))


(deftest bounded-facts-deposit-through-the-boundary
  (let [published (atom [])
        writer (reify stream/IDaoStreamWriter
                 (append!
                   [_ fact]
                   (swap! published conj fact)
                   (stream/ok-result)))
        fact {:dao.nao.wgpu/event :dao.nao.wgpu/diagnostic
              :dao.nao.wgpu/detail (apply str (repeat 512 "a"))}
        admission {:max-fact-bytes 512 :max-diagnostic-bytes 256}]
    (is (true? (boundary/deposit! {:writer writer :admission admission} fact)))
    (is (= [(assoc fact :dao.nao.wgpu/detail :dao.nao.wgpu/detail-omitted)] @published))
    (is (not (boundary/deposit! {:writer writer :admission (assoc admission :max-diagnostic-bytes 1)} fact)))
    (is (= 1 (count @published)))))


(deftest mock-constructor-shares-adapter-custody
  (let [published (atom [])
        gpu-ref (atom nil)
        in-append (atom nil)
        writer (reify
                 stream/IDaoStreamWriter
                 (append!
                   [_ fact]
                   (let [kind (:dao.nao.wgpu/event fact)]
                     (swap! published conj kind)
                     (when (= :dao.nao.wgpu/dispatched kind)
                       (let [gpu @gpu-ref]
                         (reset! in-append (stream/append! gpu (buffer 2 :other)))
                         (stream/close! gpu)))
                     (stream/ok-result)))


                 stream/IDaoStreamClosable

                 (close!
                   [_]
                   (swap! published conj :writer-closed)
                   (stream/ok-result)))
        result (mock/create! {} {:writer writer :owned? true
                                 :admission {:max-fact-bytes 4096 :max-diagnostic-bytes 1024}})
        gpu (:dao.stream/handle result)]
    (reset! gpu-ref gpu)
    (is (= :dao.stream/ok (:dao.stream/outcome result)))
    (is (= [:dao.nao.wgpu/ready] @published))
    (is (= (stream/ok-result) (stream/append! gpu (buffer 1 :source))))
    (is (= (stream/outcome-result :dao.stream/full {:dao.stream/retry? true}) @in-append))
    (is (= [:dao.nao.wgpu/ready :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted
            :dao.nao.wgpu/completed :dao.nao.wgpu/closed :writer-closed]
           @published))
    (is (= (stream/outcome-result :dao.stream/closed) (stream/append! gpu (buffer 2 :other))))))
