(ns dao.star.driver-mode2-test
  "Slice 0E: Generic dao.star.driver Mode 2 custody hardening tests.
   Zero dependency on dao.star.cart*."
  (:require #?(:cljd [clojure.test :refer [deftest is testing]]
               :jolt [clojure.test :refer [deftest is testing]]
               :cljs [cljs.test :refer-macros [deftest is testing]]
               :clj [clojure.test :refer [deftest is testing]])
            [clojure.walk :as walk]
            [dao.await :as await]
            [dao.lease :as dl]
            [dao.star.driver :as driver]
            [dao.star.facts :as facts]
            [dao.star.lease :as lease]
            [dao.star.lease.grantor :as grantor]
            [dao.star.ui :as ui]
            [dao.stream :as stream]
            [dao.stream.memory-log :as log]
            [dao.stream.ringbuffer :as ring]
            [yang.clojure :as clj]
            [yin.vm :as vm]
            [yin.vm.debruijn.register :as register]
            [yin.vm.debruijn.stack :as stack]
            [yin.vm.engine :as engine]
            [yin.vm.semantic :as semantic]
            [yin.vm.semantic.code :as code]
            [yin.vm.semantic.layout :as layout]
            [yin.vm.semantic.linearize :as linearize]
            [yin.vm.ucf.holder.kernel :as holder-kernel]))


(defn- ring-stream
  ([] (ring-stream 64))
  ([cap]
   (:dao.stream/handle (ring/create! {:dao.stream/type ring/transport-type
                                      ring/capacity-key cap}))))


(defn- entries
  [medium]
  (:values (lease/drain medium (lease/oldest-cursor medium))))


(defn- folded-head
  "Fold the authoritative :facts log with facts/index-step and return the
   lineage's current occurrence."
  [w]
  (let [idx (reduce facts/index-step facts/empty-index (entries (:facts w)))]
    (get-in idx [:current (:lineage w)])))


(def ^:private canonical-counter-program
  (await/go*
    '[(let [input (await/cursor in)]
        (await/>! out 0)
        (do (def counter
              (fn [n]
                (let [request (await/<! input)
                      delta (get (get (get request :dao.star/input) :arguments) :delta 1)
                      total (+ n delta)]
                  (await/>! out total)
                  (counter total))))
            (counter 0)))]
    {}))


(defn- valid-snapshot
  [lineage occurrence n]
  {:dao.gui/snapshot-version 1
   :dao.star/lineage lineage
   :dao.star/occurrence occurrence
   :dao.gui/tx (if (integer? n) n 0)
   :dao.gui/state {:count n}
   :dao.gui/tree [:gui/text {:value (str "Count " n)}]})


(defn- gated-writer
  [target block-atom]
  (reify
    stream/IDaoStreamDescriptor
    (descriptor [_] (stream/descriptor target))

    stream/IDaoStreamReader
    (cursor [_ anchor] (stream/cursor target anchor))
    (next [_ c] (stream/next target c))

    stream/IDaoStreamWriter
    (append!
      [_ v]
      (let [b @block-atom]
        (if (if (fn? b) (b v) b)
          {:dao.stream/outcome :dao.stream/full}
          (stream/append! target v))))))


(defn- make-world
  ([] (make-world {}))
  ([{:keys [program snapshot-fn subscribe-expired-fn step-budget pending-input-max-age
            max-diagnostics max-pending-inputs max-pending-egress max-pending-exchanges
            on-diagnostic verify-custody-proof authorized-holder duration-ms
            facts write-only-facts? seen-occurrences used-custody-grants session-capacity]
     :or {program canonical-counter-program
          snapshot-fn valid-snapshot
          step-budget 10000
          duration-ms 100
          session-capacity 64}}]
   (let [begin (ring-stream)
         raw-gpu (ring-stream)
         block-gpu (atom false)
         raw-http (ring-stream)
         block-http (atom false)
         lineage-lease (ring-stream)
         exchange-lease (ring-stream)
         tick (ring-stream)
         raw-facts (or facts (:dao.stream/handle (log/create! {:dao.stream/type log/transport-type})))
         block-facts (atom false)
         facts-handle (if write-only-facts?
                        (reify
                          stream/IDaoStreamDescriptor
                          (descriptor [_] (stream/descriptor raw-facts))
                          stream/IDaoStreamWriter
                          (append! [_ v]
                            (let [b @block-facts]
                              (if (if (fn? b) (b v) b)
                                {:dao.stream/outcome :dao.stream/full}
                                (stream/append! raw-facts v)))))
                        (gated-writer raw-facts block-facts))
         active-grants (atom {})
         default-verifier (fn [proof]
                            (let [grant (get @active-grants (:dao.lease/lease proof))]
                              (boolean
                                (and grant
                                     (:active? grant)
                                     (= (:lineage grant) (:dao.star/lineage proof))
                                     (= (:occurrence grant) (:yin.k/occurrence proof))
                                     (= (:holder grant) (:dao.lease/holder proof))))))
         verifier (cond
                    (= :none verify-custody-proof) nil
                    (fn? verify-custody-proof) verify-custody-proof
                    :else default-verifier)
         interval (dl/renewal-interval {:ms 1} {:ms duration-ms}
                                       {:ms (quot (* 3 duration-ms) 10)}
                                       {:ms (quot duration-ms 10)})
         drv (driver/make-driver
               (cond-> {:facts facts-handle
                        :facts-declaration (lease/facts-declaration)
                        :egress (gated-writer raw-http block-http)
                        :begin begin
                        :begin-fn (constantly "Begin")
                        :program program
                        :snapshot-fn snapshot-fn
                        :peers [{:peer/id :gpu
                                 :egress (gated-writer raw-gpu block-gpu)
                                 :project-fn (fn [snap]
                                               {:occurrence (:dao.star/occurrence snap)
                                                :tx (:dao.gui/tx snap)
                                                :count (get-in snap [:dao.gui/state :count])})}
                                {:peer/id :web
                                 :transport :http
                                 :egress (gated-writer raw-http block-http)
                                 :project-fn (fn [snap]
                                               (str "occ=" (:dao.star/occurrence snap)
                                                    " count=" (get-in snap [:dao.gui/state :count])))}]
                        :lineage-lease lineage-lease
                        :exchange-lease exchange-lease
                        :tick tick
                        :lineage-renewal-interval interval
                        :exchange-renewal-interval interval
                        :units {:ms 1}
                        :session-capacity session-capacity
                        :lease-capacity 64}
                 (and (some? step-budget) (not= :none step-budget)) (assoc :step-budget step-budget)
                 (some? subscribe-expired-fn) (assoc :subscribe-expired-fn subscribe-expired-fn)
                 (some? pending-input-max-age) (assoc :pending-input-max-age pending-input-max-age)
                 (some? max-diagnostics) (assoc :max-diagnostics max-diagnostics)
                 (some? max-pending-inputs) (assoc :max-pending-inputs max-pending-inputs)
                 (some? max-pending-egress) (assoc :max-pending-egress max-pending-egress)
                 (some? max-pending-exchanges) (assoc :max-pending-exchanges max-pending-exchanges)
                 (some? on-diagnostic) (assoc :on-diagnostic on-diagnostic)
                 (some? verifier) (assoc :verify-custody-proof verifier)
                 (some? authorized-holder) (assoc :authorized-holder authorized-holder)
                 (some? seen-occurrences) (assoc :seen-occurrences seen-occurrences)
                 (some? used-custody-grants) (assoc :used-custody-grants used-custody-grants)))]
     (stream/append! tick (dl/tick {:ms 1}))
     (stream/append! begin {:kind :begin :exchange :start})
     (driver/driver-step! drv)
     (let [s (first (driver/sessions drv))
           subject {:dao.star/lineage s}]
       (stream/append! lineage-lease (dl/grant :lineage subject subject {:ms duration-ms}))
       (driver/driver-step! drv)
       {:driver drv :lineage s :ingress (driver/session-medium drv s)
        :begin begin :active-grants active-grants
        :gpu raw-gpu :block-gpu block-gpu
        :http raw-http :block-http block-http
        :lineage-lease lineage-lease :exchange-lease exchange-lease
        :tick tick :facts raw-facts :block-facts block-facts}))))


(defn- invocation
  [w occurrence delta]
  (:input
    (ui/invocation {:dao.star/lineage (:lineage w)
                    :dao.star/occurrence occurrence
                    :dao.star/input {:action/id :counter/add
                                     :node-id :counter
                                     :event/kind :activate
                                     :arguments {:delta delta}}})))


(defn- grant-exchange!
  ([w x] (grant-exchange! w x 200))
  ([w x ms]
   (stream/append! (:exchange-lease w)
                   (dl/grant x {:http/exchange x} :egress {:ms ms}
                             {:dao.lease/max {:ms 1000}}))))


(defn- consumptions
  [w]
  (filterv #(= :consumption (facts/fact-kind %)) (entries (:facts w))))


(defn- lower-stream-ops
  [ast]
  (walk/postwalk
    (fn [node]
      (if (and (map? node)
               (= :application (:type node))
               (= :variable (get-in node [:operator :type])))
        (case (get-in node [:operator :name])
          stream/cursor {:type :stream/cursor :source (first (:operands node))}
          stream/next! {:type :stream/next :source (first (:operands node))}
          stream/put! {:type :stream/put :target (first (:operands node))
                       :val (second (:operands node))}
          node)
        node))
    ast))


(defn- make-parked-ucf-machine
  "Build a parked UCF machine on `:semantic`, `:stack`, or `:register` that
   reads canonical dao.star.ui/invocation values from `in`, adds `:delta` to
   `start-count`, emits the new total on `out`, and parks for the next input."
  [kernel in out start-count]
  (let [form (walk/postwalk-replace
               {'START start-count}
               '(let [ic (stream/cursor in)]
                  (loop [n START]
                    (let [req (stream/next! ic)
                          delta (get (get (get req :dao.star/input) :arguments) :delta 0)
                          total (+ n delta)]
                      (stream/put! out total)
                      (recur total)))))
        ast (lower-stream-ops (clj/compile form))
        prog-vec (:vector (linearize/project ast))
        vm0 (assoc (semantic/create-vm {:primitives vm/primitives})
                   :capability-secret (str (random-uuid)))
        in-ref (engine/issue-ref vm0 :stream-ref :test/in)
        out-ref (engine/issue-ref vm0 :stream-ref :test/out)
        vm1 (-> vm0
                (assoc-in [:resources :test/in] in)
                (assoc-in [:resources :test/out] out)
                (assoc :env {'in in-ref 'out out-ref}
                       :free-env {'in in-ref 'out out-ref}))
        semantic-template (vm/run (semantic/load-vector vm1 prog-vec code/contract))]
    (if (= :semantic kernel)
      (holder-kernel/configure semantic-template {:kernel :semantic})
      (let [[kernel-space] (layout/machine-space semantic-template)
            receiver (case kernel
                       :register (register/create-vm {:bodies [] :instructions []}
                                                     {:primitives vm/primitives})
                       :stack (stack/create-vm [] {:primitives vm/primitives}))
            machine (layout/kernel-task semantic-template receiver)]
        (holder-kernel/configure machine {:kernel kernel
                                          :kernel-space kernel-space
                                          :semantic-template semantic-template})))))


(defn- make-parked-await-result
  "Build a parked `dao.await` result reading from `in` and emitting totals
   starting from `start-count` on `out`."
  [in out start-count]
  (let [prog (await/go*
               (walk/postwalk-replace
                 {'START start-count}
                 '[(let [input (await/cursor in)]
                     (do (def counter
                           (fn [n]
                             (let [request (await/<! input)
                                   delta (get (get (get request :dao.star/input) :arguments) :delta 1)
                                   total (+ n delta)]
                               (await/>! out total)
                               (counter total))))
                         (counter START)))])
               {})]
    (await/run (update prog :env merge {'in in 'out out}))))


(defn- grant-custody!
  ([w k] (grant-custody! w k :return :server-holder (str "lease-" k)))
  ([w k kind] (grant-custody! w k kind :server-holder (str "lease-" k)))
  ([w k kind holder lease-id]
   (swap! (:active-grants w) assoc lease-id
          {:lineage (:lineage w)
           :occurrence k
           :holder holder
           :active? true})
   {:dao.star/lineage (:lineage w)
    :yin.k/occurrence k
    :yin.k/kind kind
    :dao.lease/lease lease-id
    :dao.lease/holder holder}))


;; -----------------------------------------------------------------------------
;; 1. Publication fencing & begin-export-checked!
;; -----------------------------------------------------------------------------

(deftest publication-fencing-refuses-export-when-unpublished-facts-remain
  (let [w (make-world)
        drv (:driver w)
        s (:lineage w)]
    (is (= (folded-head w) (:occurrence (driver/latest drv s))))
    (testing "blocked consumption fact prevents entering :exporting"
      (reset! (:block-facts w) #(= :consumption (facts/fact-kind %)))
      (stream/append! (:ingress w) (invocation w s 3))
      (driver/driver-step! drv)
      (is (some? (get-in @drv [:sessions s :unpublished])))
      (is (= (folded-head w) (:occurrence (driver/latest drv s))))
      (let [res (driver/begin-export-checked! drv s "custody-1")]
        (is (= :rejected (:status res)))
        (is (= :unpublished-facts-remain (:reason res)))
        (is (nil? (get-in @drv [:sessions s :mode2-state]))
            "session must never be marked :exporting while :unpublished remains"))
      (testing "begin-export! preserves driver return compatibility and still fences"
        (is (= drv (driver/begin-export! drv s "custody-1")))
        (is (nil? (get-in @drv [:sessions s :mode2-state])))))
    (testing "once facts unblock, begin-export-checked! flushes and enters :exporting"
      (reset! (:block-facts w) false)
      (let [res (driver/begin-export-checked! drv s "custody-1")]
        (is (= :ok (:status res)))
        (is (= "custody-1" (:custody-occurrence res)))
        (is (= (:occurrence (driver/latest drv s)) (:occurrence res)))
        (is (= (folded-head w) (:occurrence (driver/latest drv s))))
        (is (= 3 (:model (driver/latest drv s))))
        (is (= 1 (count (consumptions w))))
        (is (= :exporting (get-in @drv [:sessions s :mode2-state])))
        (is (nil? (get-in @drv [:sessions s :unpublished])))))
    (testing "duplicate export is refused"
      (is (= :already-exporting
             (:reason (driver/begin-export-checked! drv s "custody-2")))))
    (testing "missing session and nil custody occurrence are refused"
      (is (= :invalid-custody-occurrence
             (:reason (driver/begin-export-checked! drv s nil))))
      (is (= :missing-session
             (:reason (driver/begin-export-checked! drv "no-such-lineage" "custody-3")))))))


;; -----------------------------------------------------------------------------
;; 2. Fresh-state session-step! & yielded :running-request export guard
;; -----------------------------------------------------------------------------

(deftest yielded-running-request-is-fenced-from-export-and-resumption
  (let [w (make-world {:step-budget 1})
        drv (:driver w)
        s (:lineage w)]
    (stream/append! (:ingress w) (invocation w s 5))
    (driver/driver-step! drv)
    (is (true? (get-in @drv [:sessions s :result :yielded?])))
    (is (some? (get-in @drv [:sessions s :running-request])))
    (testing "begin-export-checked! refuses export while VM is mid-yield"
      (let [res (driver/begin-export-checked! drv s "custody-yield")]
        (is (= :rejected (:status res)))
        (is (= :not-parked (:reason res)))
        (is (nil? (get-in @drv [:sessions s :mode2-state])))))
    (testing "even if mode2-state is active, session-step! fences yielded :running-request"
      (let [before-result (get-in @drv [:sessions s :result])]
        (stream/append! drv (assoc-in @drv [:sessions s :mode2-state] :exporting))
        (driver/session-step! drv s)
        (is (= before-result (get-in @drv [:sessions s :result]))
            "yielded continuation must not advance while Mode 2 export is active")
        (is (empty? (consumptions w)))))))


;; -----------------------------------------------------------------------------
;; 3. B2: admit-successor! validates consumption grammar & global freshness,
;;    commits authoritative fact BEFORE mutating :latest, and isolates callbacks
;; -----------------------------------------------------------------------------

(deftest admit-successor-commits-authoritative-fact-before-mutating-latest
  (let [w (make-world)
        drv (:driver w)
        s (:lineage w)
        root (:occurrence (driver/latest drv s))]
    (is (= :ok (:status (driver/begin-export-checked! drv s "custody-b2"))))
    (driver/mark-remote! drv s "custody-b2")
    (let [sess (get-in @drv [:sessions s])
          machine (make-parked-ucf-machine :semantic (:vm-in sess) (:vm-out sess) 10)]
      (testing "invalid successor tokens (non-string, empty, same-as-current) rejected before append"
        (doseq [bad [33 "" root]]
          (driver/admit-successor! drv s {:successor-token bad
                                          :model 10
                                          :custody-occurrence "custody-b2"
                                          :custody-proof (grant-custody! w "custody-b2")
                                          :machine machine}))
        (is (= {:occurrence root :model 0} (driver/latest drv s)))
        (is (= :remote (get-in @drv [:sessions s :mode2-state])))
        (is (empty? (consumptions w)))
        (is (= 3 (count (filter #(and (= :admit-successor-rejected (:kind %))
                                      (= :invalid-successor-token (:reason %)))
                                (driver/diagnostics drv s))))))
      (testing "blocked :facts refuses admit-successor! without mutating :latest or projecting"
        (reset! (:block-facts w) #(= :consumption (facts/fact-kind %)))
        (driver/admit-successor! drv s {:successor-token "occ-remote-1"
                                        :model 10
                                        :custody-occurrence "custody-b2"
                                        :custody-proof (grant-custody! w "custody-b2")
                                        :machine machine})
        (is (= {:occurrence root :model 0} (driver/latest drv s)))
        (is (= root (folded-head w)))
        (is (= :remote (get-in @drv [:sessions s :mode2-state])))
        (is (empty? (consumptions w)))
        (is (empty? (entries (:gpu w))))
        (is (some #(and (= :admit-successor-rejected (:kind %))
                        (= :facts-append-failed (:reason %)))
                  (driver/diagnostics drv s))))
      (testing "unblocked :facts commits consumption fact, updates :latest, and matches facts/index-step"
        (reset! (:block-facts w) false)
        (driver/admit-successor! drv s {:successor-token "occ-remote-1"
                                        :model 10
                                        :custody-occurrence "custody-b2"
                                        :custody-proof (grant-custody! w "custody-b2")
                                        :machine machine})
        (is (= {:occurrence "occ-remote-1" :model 10} (driver/latest drv s)))
        (is (= "occ-remote-1" (folded-head w)))
        (is (= 1 (count (consumptions w))))
        (is (= (facts/consumption s "occ-remote-1" root) (first (consumptions w))))
        (is (nil? (get-in @drv [:sessions s :mode2-state])))
        (is (= {:occurrence "occ-remote-1" :tx 10 :count 10} (last (entries (:gpu w))))))
      (testing "previously consumed occurrence (`root`) is rejected as :reused-successor-token before append"
        (is (= :ok (:status (driver/begin-export-checked! drv s "custody-b2-reuse"))))
        (driver/mark-remote! drv s "custody-b2-reuse")
        (driver/admit-successor! drv s {:successor-token root
                                        :model 11
                                        :custody-occurrence "custody-b2-reuse"
                                        :custody-proof (grant-custody! w "custody-b2-reuse")
                                        :machine machine})
        (is (= {:occurrence "occ-remote-1" :model 10} (driver/latest drv s)))
        (is (= "occ-remote-1" (folded-head w)))
        (is (= :remote (get-in @drv [:sessions s :mode2-state])))
        (is (= 1 (count (consumptions w))))
        (is (some #(and (= :admit-successor-rejected (:kind %))
                        (= :reused-successor-token (:reason %)))
                  (driver/diagnostics drv s))))))

  (testing "B2: global occurrence uniqueness rejects collisions with active and retired sibling lineages"
    (let [w (make-world)
          drv (:driver w)
          s1 (:lineage w)
          ;; Begin a second lineage on the same driver
          _ (stream/append! (:begin w) {:kind :begin :exchange :start-2})
          _ (driver/driver-step! drv)
          s2 (first (remove #{s1} (driver/sessions drv)))]
      (is (some? s2))
      (is (= :ok (:status (driver/begin-export-checked! drv s1 "c-cross"))))
      (driver/mark-remote! drv s1 "c-cross")
      (let [sess1 (get-in @drv [:sessions s1])
            machine1 (make-parked-ucf-machine :semantic (:vm-in sess1) (:vm-out sess1) 12)]
        ;; Collision with active sibling lineage s2's root occurrence
        (driver/admit-successor! drv s1 {:successor-token s2
                                         :model 12
                                         :custody-occurrence "c-cross"
                                         :custody-proof (grant-custody! w "c-cross")
                                         :machine machine1})
        (is (= s1 (:occurrence (driver/latest drv s1))))
        (is (= s1 (folded-head w)))
        (is (= :remote (get-in @drv [:sessions s1 :mode2-state])))
        (is (some #(and (= :admit-successor-rejected (:kind %))
                        (= :reused-successor-token (:reason %)))
                  (driver/diagnostics drv s1)))
        ;; Retire sibling s2 and verify its occurrence is STILL globally forbidden
        (driver/retire! drv s2)
        (is (not (contains? (set (driver/sessions drv)) s2)))
        (driver/admit-successor! drv s1 {:successor-token s2
                                         :model 12
                                         :custody-occurrence "c-cross"
                                         :custody-proof (grant-custody! w "c-cross")
                                         :machine machine1})
        (is (= s1 (:occurrence (driver/latest drv s1))))
        (is (= s1 (folded-head w)))
        (is (empty? (consumptions w))))))

  (testing "B2: throwing :on-diagnostic callback during admit-successor! cannot split :facts from :latest"
    (let [calls (atom 0)
          w (make-world {:on-diagnostic (fn [_]
                                          (swap! calls inc)
                                          (throw (ex-info "boom" {:from :callback})))})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-cb"))))
      (driver/mark-remote! drv s "c-cb")
      ;; Queue a pre-export held input so admit-successor! emits :pending-inputs-disposed
      (stream/append! (:ingress w) (invocation w root 3))
      (driver/driver-step! drv)
      (let [sess (get-in @drv [:sessions s])
            machine (make-parked-ucf-machine :semantic (:vm-in sess) (:vm-out sess) 20)]
        (driver/admit-successor! drv s {:successor-token "occ-cb-20"
                                        :model 20
                                        :custody-occurrence "c-cb"
                                        :custody-proof (grant-custody! w "c-cb")
                                        :machine machine}))
      (is (pos? @calls))
      (is (= {:occurrence "occ-cb-20" :model 20} (driver/latest drv s)))
      (is (= "occ-cb-20" (folded-head w)))
      (is (nil? (get-in @drv [:sessions s :mode2-state])))
      (is (some? (get-in @drv [:sessions s :machine])))))

  (testing "B2: driver restart restores authoritative occurrence history from :facts"
    (let [w1 (make-world)
          s1 (:lineage w1)
          shared-facts (:facts w1)]
      (driver/retire! (:driver w1) s1)
      (let [w2 (make-world {:facts shared-facts})
            drv2 (:driver w2)
            s2 (:lineage w2)]
        (is (not= s1 s2))
        (is (= :ok (:status (driver/begin-export-checked! drv2 s2 "c-restart"))))
        (driver/mark-remote! drv2 s2 "c-restart")
        (let [sess2 (get-in @drv2 [:sessions s2])
              machine2 (make-parked-ucf-machine :semantic (:vm-in sess2) (:vm-out sess2) 42)]
          ;; Reusing retired lineage s1's root across driver restart MUST be rejected
          (driver/admit-successor! drv2 s2 {:successor-token s1
                                            :model 42
                                            :custody-occurrence "c-restart"
                                            :custody-proof (grant-custody! w2 "c-restart")
                                            :machine machine2}))
        (is (= {:occurrence s2 :model 0} (driver/latest drv2 s2)))
        (is (= s2 (folded-head w2)))
        (is (= :remote (get-in @drv2 [:sessions s2 :mode2-state])))
        (is (some #(and (= :admit-successor-rejected (:kind %))
                        (= :reused-successor-token (:reason %)))
                  (driver/diagnostics drv2 s2))))))

  (testing "B2: write-only :facts restart fails closed without explicit reconciled history and succeeds when provided"
    (let [w1 (make-world)
          s1 (:lineage w1)
          shared-facts (:facts w1)]
      (driver/retire! (:driver w1) s1)
      (testing "write-only :facts without :seen-occurrences/:used-custody-grants rejects with :unreconciled-history"
        (let [w2 (make-world {:facts shared-facts :write-only-facts? true})
              drv2 (:driver w2)
              s2 (:lineage w2)]
          (is (= :ok (:status (driver/begin-export-checked! drv2 s2 "c-wo-fail"))))
          (driver/mark-remote! drv2 s2 "c-wo-fail")
          (let [sess2 (get-in @drv2 [:sessions s2])
                machine2 (make-parked-ucf-machine :semantic (:vm-in sess2) (:vm-out sess2) 42)]
            (driver/admit-successor! drv2 s2 {:successor-token s1
                                              :model 42
                                              :custody-occurrence "c-wo-fail"
                                              :custody-proof (grant-custody! w2 "c-wo-fail")
                                              :machine machine2}))
          (is (= {:occurrence s2 :model 0} (driver/latest drv2 s2)))
          (is (= s2 (folded-head w2)))
          (is (= :remote (get-in @drv2 [:sessions s2 :mode2-state])))
          (is (empty? (consumptions w2)))
          (is (some #(and (= :admit-successor-rejected (:kind %))
                          (= :unreconciled-history (:reason %)))
                    (driver/diagnostics drv2 s2)))))
      (testing "write-only :facts with explicit reconciled history rejects retired s1 and admits fresh successor"
        (let [w3 (make-world {:facts shared-facts
                              :write-only-facts? true
                              :seen-occurrences #{s1}
                              :used-custody-grants #{}})
              drv3 (:driver w3)
              s3 (:lineage w3)]
          (is (= :ok (:status (driver/begin-export-checked! drv3 s3 "c-wo-ok"))))
          (driver/mark-remote! drv3 s3 "c-wo-ok")
          (let [sess3 (get-in @drv3 [:sessions s3])
                machine3 (make-parked-ucf-machine :semantic (:vm-in sess3) (:vm-out sess3) 42)]
            (driver/admit-successor! drv3 s3 {:successor-token s1
                                              :model 42
                                              :custody-occurrence "c-wo-ok"
                                              :custody-proof (grant-custody! w3 "c-wo-ok")
                                              :machine machine3})
            (is (some #(and (= :admit-successor-rejected (:kind %))
                            (= :reused-successor-token (:reason %)))
                      (driver/diagnostics drv3 s3)))
            (driver/admit-successor! drv3 s3 {:successor-token "occ-wo-fresh"
                                              :model 42
                                              :custody-occurrence "c-wo-ok"
                                              :custody-proof (grant-custody! w3 "c-wo-ok")
                                              :machine machine3})
            (is (= {:occurrence "occ-wo-fresh" :model 42} (driver/latest drv3 s3)))
            (is (= "occ-wo-fresh" (folded-head w3)))))))))


;; -----------------------------------------------------------------------------
;; 4. B3: Unified continuation hand-back across all 3 kernels
;;    (:semantic, :stack, :register) + parked :result + continuation validation
;; -----------------------------------------------------------------------------

(deftest post-hand-back-sequential-inputs-across-all-three-kernels
  (doseq [kernel [:semantic :stack :register]]
    (testing (str "kernel " (name kernel) " advances 10 -> 17 -> 18 through unified consume!")
      (let [w (make-world)
            drv (:driver w)
            s (:lineage w)
            k (str "custody-" (name kernel))]
        (is (= :ok (:status (driver/begin-export-checked! drv s k))))
        (driver/mark-remote! drv s k)
        (let [sess (get-in @drv [:sessions s])
              machine (make-parked-ucf-machine kernel (:vm-in sess) (:vm-out sess) 10)]
          (driver/admit-successor! drv s {:successor-token "occ-remote-10"
                                          :model 10
                                          :custody-occurrence k
                                          :custody-proof (grant-custody! w k)
                                          :machine machine}))
        (is (nil? (get-in @drv [:sessions s :result]))
            "stale Mode 1 :result must be cleared when :machine is installed")
        (is (some? (get-in @drv [:sessions s :machine])))
        (is (= {:occurrence "occ-remote-10" :model 10} (driver/latest drv s)))
        (is (= "occ-remote-10" (folded-head w)))
        ;; First ordinary post-hand-back input: 10 + 7 = 17
        (stream/append! (:ingress w) (invocation w "occ-remote-10" 7))
        (driver/driver-step! drv)
        (let [occ-17 (:occurrence (driver/latest drv s))]
          (is (= 17 (:model (driver/latest drv s))))
          (is (not= "occ-remote-10" occ-17))
          (is (= occ-17 (folded-head w)))
          (is (= 17 (:count (last (entries (:gpu w))))))
          ;; Second ordinary post-hand-back input with fact barrier: 17 + 1 = 18
          (reset! (:block-facts w) #(= :consumption (facts/fact-kind %)))
          (stream/append! (:ingress w) (invocation w occ-17 1))
          (driver/driver-step! drv)
          (is (= 17 (:model (driver/latest drv s)))
              "fact barrier holds :latest at 17 until consumption fact appends")
          (is (= 18 (get-in @drv [:sessions s :unpublished :model])))
          (is (= occ-17 (folded-head w)))
          (reset! (:block-facts w) false)
          (driver/driver-step! drv)
          (let [occ-18 (:occurrence (driver/latest drv s))]
            (is (= 18 (:model (driver/latest drv s))))
            (is (not= occ-17 occ-18))
            (is (= occ-18 (folded-head w)))
            (is (= 3 (count (consumptions w))))
            (is (= 18 (:count (last (entries (:gpu w)))))))))))

  (testing "B3: admit-successor! rejects missing, ambiguous, malformed, fake, and foreign-stream continuations"
    (let [w (make-world)
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-b3"))))
      (driver/mark-remote! drv s "c-b3")
      (let [sess (get-in @drv [:sessions s])
            machine (make-parked-ucf-machine :semantic (:vm-in sess) (:vm-out sess) 10)
            res (make-parked-await-result (:vm-in sess) (:vm-out sess) 10)
            other-in (ring-stream)
            other-out (ring-stream)
            foreign-semantic (make-parked-ucf-machine :semantic other-in other-out 10)
            foreign-register (make-parked-ucf-machine :register other-in other-out 10)
            foreign-register-unused-sess (-> foreign-register
                                             (assoc-in [:resources :unused/in] (:vm-in sess))
                                             (assoc-in [:resources :unused/out] (:vm-out sess)))
            stripped-register (-> (make-parked-ucf-machine :register (:vm-in sess) (:vm-out sess) 10)
                                  (dissoc ::holder-kernel/template :yin.vm.semantic.layout/space))
            foreign-await (make-parked-await-result other-in other-out 10)]
        ;; missing both
        (driver/admit-successor! drv s {:successor-token "occ-m" :model 10
                                        :custody-occurrence "c-b3"
                                        :custody-proof (grant-custody! w "c-b3")})
        ;; both supplied
        (driver/admit-successor! drv s {:successor-token "occ-both" :model 10
                                        :custody-occurrence "c-b3"
                                        :custody-proof (grant-custody! w "c-b3")
                                        :machine machine :result res})
        ;; malformed non-map
        (driver/admit-successor! drv s {:successor-token "occ-bad" :model 10
                                        :custody-occurrence "c-b3"
                                        :custody-proof (grant-custody! w "c-b3")
                                        :machine "not-a-map"})
        ;; unparked
        (driver/admit-successor! drv s {:successor-token "occ-run" :model 10
                                        :custody-occurrence "c-b3"
                                        :custody-proof (grant-custody! w "c-b3")
                                        :machine {:blocked? false :halted? false :yielded? true}})
        ;; fake map with {:blocked? true :wait-set [:bad]}
        (driver/admit-successor! drv s {:successor-token "occ-fake" :model 10
                                        :custody-occurrence "c-b3"
                                        :custody-proof (grant-custody! w "c-b3")
                                        :machine {:blocked? true :wait-set [:bad]}})
        ;; fabricated map with empty store, nonsense wait-set, and session resources
        (driver/admit-successor! drv s {:successor-token "occ-fab" :model 10
                                        :custody-occurrence "c-b3"
                                        :custody-proof (grant-custody! w "c-b3")
                                        :machine {:blocked? true :store {}
                                                  :wait-set [{:reason :nonsense :k false}]
                                                  :resources {:a (:vm-in sess) :b (:vm-out sess)}}})
        ;; genuine parked continuations bound to unrelated/stripped resources
        (doseq [[tok k v] [["occ-foreign-sem" :machine foreign-semantic]
                           ["occ-foreign-reg" :machine foreign-register]
                           ["occ-foreign-reg-unused" :machine foreign-register-unused-sess]
                           ["occ-stripped-reg" :machine stripped-register]
                           ["occ-foreign-await" :result foreign-await]]]
          (driver/admit-successor! drv s (assoc {:successor-token tok :model 10
                                                 :custody-occurrence "c-b3"
                                                 :custody-proof (grant-custody! w "c-b3")}
                                                k v)))
        (is (= {:occurrence root :model 0} (driver/latest drv s)))
        (is (= :remote (get-in @drv [:sessions s :mode2-state])))
        (is (empty? (consumptions w)))
        (is (= #{:missing-continuation :ambiguous-continuation
                 :invalid-continuation :not-parked}
               (set (map :reason (driver/diagnostics drv s)))))
        ;; Now admit genuine session-bound parked :result and advance 10 -> 17 -> 18
        (driver/admit-successor! drv s {:successor-token "occ-res-10" :model 10
                                        :custody-occurrence "c-b3"
                                        :custody-proof (grant-custody! w "c-b3")
                                        :result res})
        (is (nil? (get-in @drv [:sessions s :machine])))
        (is (some? (get-in @drv [:sessions s :result])))
        (stream/append! (:ingress w) (invocation w "occ-res-10" 7))
        (driver/driver-step! drv)
        (let [occ-17 (:occurrence (driver/latest drv s))]
          (is (= 17 (:model (driver/latest drv s))))
          (stream/append! (:ingress w) (invocation w occ-17 1))
          (driver/driver-step! drv)
          (is (= 18 (:model (driver/latest drv s))))
          (is (= (:occurrence (driver/latest drv s)) (folded-head w)))))))

  (testing "B3: genuine parked await continuation with reversed in/out handles is rejected"
    (let [w (make-world)
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-b3-rev"))))
      (driver/mark-remote! drv s "c-b3-rev")
      (let [sess (get-in @drv [:sessions s])
            reversed-await (make-parked-await-result (:vm-out sess) (:vm-in sess) 10)]
        (driver/admit-successor! drv s {:successor-token "occ-rev" :model 10
                                        :custody-occurrence "c-b3-rev"
                                        :custody-proof (grant-custody! w "c-b3-rev")
                                        :result reversed-await})
        (is (= {:occurrence root :model 0} (driver/latest drv s)))
        (is (= :remote (get-in @drv [:sessions s :mode2-state])))
        (is (empty? (consumptions w)))
        (is (some #(and (= :admit-successor-rejected (:kind %))
                        (= :invalid-continuation (:reason %)))
                  (driver/diagnostics drv s))))))

  (testing "B3: tampered wait-set (:pc -1, :k {}) and retained foreign output stream are rejected"
    (let [w (make-world)
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-b3-tamper"))))
      (driver/mark-remote! drv s "c-b3-tamper")
      (let [sess (get-in @drv [:sessions s])
            other-out (ring-stream)
            bad-reg-pc (update (make-parked-ucf-machine :register (:vm-in sess) (:vm-out sess) 10)
                               :wait-set #(mapv (fn [e] (assoc e :pc -1)) %))
            bad-stack-pc (update (make-parked-ucf-machine :stack (:vm-in sess) (:vm-out sess) 10)
                                 :wait-set #(mapv (fn [e] (assoc e :pc -1)) %))
            bad-await-k (update-in (make-parked-await-result (:vm-in sess) (:vm-out sess) 10)
                                   [:vm :wait-set]
                                   #(mapv (fn [e] (assoc e :k {})) %))
            sneaky-foreign-await (-> (make-parked-await-result (:vm-in sess) other-out 10)
                                     (assoc-in [:vm :resources :unused/out] (:vm-out sess))
                                     (update-in [:vm :env] dissoc 'out)
                                     (update-in [:proc :env] dissoc 'out))]
        (doseq [[tok k v] [["occ-reg-pc" :machine bad-reg-pc]
                           ["occ-stack-pc" :machine bad-stack-pc]
                           ["occ-await-k" :result bad-await-k]
                           ["occ-sneaky-out" :result sneaky-foreign-await]]]
          (driver/admit-successor! drv s (assoc {:successor-token tok :model 10
                                                 :custody-occurrence "c-b3-tamper"
                                                 :custody-proof (grant-custody! w "c-b3-tamper")}
                                                k v)))
        (is (= {:occurrence root :model 0} (driver/latest drv s)))
        (is (= :remote (get-in @drv [:sessions s :mode2-state])))
        (is (empty? (consumptions w)))
        (is (= 4 (count (filter #(and (= :admit-successor-rejected (:kind %))
                                      (= :invalid-continuation (:reason %)))
                                (driver/diagnostics drv s)))))))))


;; -----------------------------------------------------------------------------
;; 5. B4: Custody fencing on cancel-export! and fail-closed admit-successor!
;; -----------------------------------------------------------------------------

(deftest mode2-custody-fencing-cancel-and-admit-guards
  (testing "cancel-export-checked! and cancel-export! refuse from :remote"
    (let [w (make-world)
          drv (:driver w)
          s (:lineage w)]
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-rem"))))
      (driver/mark-remote! drv s "c-rem")
      (is (= :remote (get-in @drv [:sessions s :mode2-state])))
      (let [res (driver/cancel-export-checked! drv s "c-rem")]
        (is (= :rejected (:status res)))
        (is (= :already-remote (:reason res)))
        (is (= :remote (get-in @drv [:sessions s :mode2-state]))))
      (driver/cancel-export! drv s "c-rem")
      (is (= :remote (get-in @drv [:sessions s :mode2-state])))
      (is (some #(and (= :cancel-export-rejected (:kind %))
                      (= :already-remote (:reason %)))
                (driver/diagnostics drv s)))))

  (testing "2-arity cancel-export! fails closed (:invalid-custody-occurrence) and cannot cancel a newer export"
    (let [w (make-world)
          drv (:driver w)
          s (:lineage w)]
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-exp"))))
      (is (= :invalid-custody-occurrence (:reason (driver/cancel-export-checked! drv s nil))))
      (driver/cancel-export! drv s)
      (is (= :exporting (get-in @drv [:sessions s :mode2-state]))
          "delayed 2-arity cancel-export! must not derive k from current session state")
      (is (= :custody-mismatch (:reason (driver/cancel-export-checked! drv s "c-wrong"))))
      (is (= :exporting (get-in @drv [:sessions s :mode2-state])))
      (is (= :ok (:status (driver/cancel-export-checked! drv s "c-exp"))))
      (is (nil? (get-in @drv [:sessions s :mode2-state])))))

  (testing "B4: missing :verify-custody-proof fails closed with :custody-verifier-unavailable"
    (let [w (make-world {:verify-custody-proof :none})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-nover"))))
      (driver/mark-remote! drv s "c-nover")
      (let [sess (get-in @drv [:sessions s])
            machine (make-parked-ucf-machine :semantic (:vm-in sess) (:vm-out sess) 5)]
        (driver/admit-successor! drv s {:successor-token "occ-nover"
                                        :model 5
                                        :custody-occurrence "c-nover"
                                        :custody-proof (grant-custody! w "c-nover")
                                        :machine machine})
        (is (= {:occurrence root :model 0} (driver/latest drv s)))
        (is (= :remote (get-in @drv [:sessions s :mode2-state])))
        (is (empty? (consumptions w)))
        (is (some #(and (= :admit-successor-rejected (:kind %))
                        (= :custody-verifier-unavailable (:reason %)))
                  (driver/diagnostics drv s))))))

  (testing "B4: custody verifier requires strict true? and rejects negative maps, malformed values, nil, and throws"
    (doseq [[label verifier] [["negative-map" (constantly {:ok? false})]
                              ["truthy-map" (constantly {:ok? true})]
                              ["truthy-keyword" (constantly :yes)]
                              ["nil" (constantly nil)]
                              ["throw" (fn [_] (throw (ex-info "verifier-err" {})))]]]
      (testing label
        (let [w (make-world {:verify-custody-proof verifier})
              drv (:driver w)
              s (:lineage w)
              root (:occurrence (driver/latest drv s))]
          (is (= :ok (:status (driver/begin-export-checked! drv s "c-strict"))))
          (driver/mark-remote! drv s "c-strict")
          (let [sess (get-in @drv [:sessions s])
                machine (make-parked-ucf-machine :semantic (:vm-in sess) (:vm-out sess) 5)]
            (driver/admit-successor! drv s {:successor-token "occ-strict"
                                            :model 5
                                            :custody-occurrence "c-strict"
                                            :custody-proof (grant-custody! w "c-strict")
                                            :machine machine}))
          (is (= {:occurrence root :model 0} (driver/latest drv s)))
          (is (= :remote (get-in @drv [:sessions s :mode2-state])))
          (is (empty? (consumptions w)))
          (is (some #(and (= :admit-successor-rejected (:kind %))
                          (= :invalid-custody-proof (:reason %)))
                    (driver/diagnostics drv s)))))))

  (testing "B4: admit-successor! enforces active grant, lineage, authorized-holder, and anti-replay"
    (let [w (make-world {:authorized-holder :trusted-server})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-req"))))
      (let [sess (get-in @drv [:sessions s])
            machine (make-parked-ucf-machine :semantic (:vm-in sess) (:vm-out sess) 5)
            good-proof (grant-custody! w "c-req" :return :trusted-server "lease-good")
            wrong-holder-proof (grant-custody! w "c-req" :return :other-holder "lease-wrong-holder")
            revoked-proof (grant-custody! w "c-req" :return :trusted-server "lease-revoked")]
        ;; Revoke lease-revoked in the grant ledger
        (swap! (:active-grants w) assoc-in ["lease-revoked" :active?] false)
        ;; Rejected from :exporting even with valid proof + machine
        (driver/admit-successor! drv s {:successor-token "occ-from-exporting"
                                        :model 5
                                        :custody-occurrence "c-req"
                                        :custody-proof good-proof
                                        :machine machine})
        (is (= :exporting (get-in @drv [:sessions s :mode2-state])))
        (is (some #(and (= :admit-successor-rejected (:kind %))
                        (= :not-remote (:reason %)))
                  (driver/diagnostics drv s)))
        ;; Advance to :remote
        (driver/mark-remote! drv s "c-req")
        ;; Missing custody-occurrence
        (driver/admit-successor! drv s {:successor-token "occ-no-custody"
                                        :model 5
                                        :custody-proof good-proof
                                        :machine machine})
        ;; Missing custody-proof
        (driver/admit-successor! drv s {:successor-token "occ-no-proof"
                                        :model 5
                                        :custody-occurrence "c-req"
                                        :machine machine})
        ;; Unrelated lineage in proof
        (driver/admit-successor! drv s {:successor-token "occ-wrong-lin"
                                        :model 5
                                        :custody-occurrence "c-req"
                                        :custody-proof (assoc good-proof :dao.star/lineage "other-lineage")
                                        :machine machine})
        ;; Mismatched custody-occurrence in proof
        (driver/admit-successor! drv s {:successor-token "occ-bad-proof"
                                        :model 5
                                        :custody-occurrence "c-req"
                                        :custody-proof (grant-custody! w "c-other" :return :trusted-server "lease-other")
                                        :machine machine})
        ;; Unauthorized holder
        (driver/admit-successor! drv s {:successor-token "occ-bad-holder"
                                        :model 5
                                        :custody-occurrence "c-req"
                                        :custody-proof wrong-holder-proof
                                        :machine machine})
        ;; Revoked grant
        (driver/admit-successor! drv s {:successor-token "occ-revoked"
                                        :model 5
                                        :custody-occurrence "c-req"
                                        :custody-proof revoked-proof
                                        :machine machine})
        (is (= {:occurrence root :model 0} (driver/latest drv s)))
        (is (= :remote (get-in @drv [:sessions s :mode2-state])))
        (is (empty? (consumptions w)))
        (is (some #(= :missing-custody-occurrence (:reason %)) (driver/diagnostics drv s)))
        (is (some #(= :missing-custody-proof (:reason %)) (driver/diagnostics drv s)))
        (is (some #(= :invalid-custody-proof (:reason %)) (driver/diagnostics drv s)))
        ;; Valid active grant -> succeeds
        (driver/admit-successor! drv s {:successor-token "occ-verified"
                                        :model 5
                                        :custody-occurrence "c-req"
                                        :custody-proof good-proof
                                        :machine machine})
        (is (= {:occurrence "occ-verified" :model 5} (driver/latest drv s)))
        (is (nil? (get-in @drv [:sessions s :mode2-state])))
        ;; Replaying the same custody grant on a subsequent export is rejected
        (is (= :ok (:status (driver/begin-export-checked! drv s "c-req-2"))))
        (driver/mark-remote! drv s "c-req-2")
        (swap! (:active-grants w) assoc "lease-good"
               {:lineage s :occurrence "c-req-2" :holder :trusted-server :active? true})
        (driver/admit-successor! drv s {:successor-token "occ-replay"
                                        :model 6
                                        :custody-occurrence "c-req-2"
                                        :custody-proof (assoc good-proof :yin.k/occurrence "c-req-2")
                                        :machine machine})
        (is (= {:occurrence "occ-verified" :model 5} (driver/latest drv s)))
        (is (= :remote (get-in @drv [:sessions s :mode2-state])))
        (is (some #(and (= :admit-successor-rejected (:kind %))
                        (= :replayed-custody-proof (:reason %)))
                  (driver/diagnostics drv s)))))))


;; -----------------------------------------------------------------------------
;; 6. M1: No silent relabeling of pre-export held inputs on admit-successor!
;; -----------------------------------------------------------------------------

(deftest held-pre-export-input-is-not-silently-relabeled-on-admit-successor
  (let [w (make-world)
        drv (:driver w)
        s (:lineage w)
        root (:occurrence (driver/latest drv s))]
    (grant-exchange! w :req-held)
    (is (= :ok (:status (driver/begin-export-checked! drv s "c-m1"))))
    (driver/mark-remote! drv s "c-m1")
    (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :req-held
                                  :event (invocation w root 7)})
    (driver/driver-step! drv)
    (is (= 1 (count (get-in @drv [:sessions s :pending-inputs]))))
    ;; Remote execution already consumed `root` and produced `occ-remote-1` (model 10)
    (let [sess (get-in @drv [:sessions s])
          machine (make-parked-ucf-machine :semantic (:vm-in sess) (:vm-out sess) 10)]
      (driver/admit-successor! drv s {:successor-token "occ-remote-1"
                                      :model 10
                                      :custody-occurrence "c-m1"
                                      :custody-proof (grant-custody! w "c-m1")
                                      :machine machine}))
    (is (= {:occurrence "occ-remote-1" :model 10} (driver/latest drv s))
        "pre-export held input must NOT be silently relabeled and applied to occ-remote-1")
    (is (= "occ-remote-1" (folded-head w)))
    (is (= 1 (count (consumptions w))))
    (is (some #(and (= :pending-inputs-disposed (:kind %))
                    (= [:stale-occurrence] (:reasons %)))
              (driver/diagnostics drv s)))
    (let [req-fx (filterv #(= :req-held (:http/exchange %)) (entries (:http w)))]
      (is (= 3 (count req-fx)))
      (is (= 409 (:http/status (first req-fx)))
          "held pre-export HTTP exchange receives 409 stale-head resync")
      (is (= "occ=occ-remote-1 count=10" (:http/body (second req-fx)))))))


;; -----------------------------------------------------------------------------
;; 7. M2a & M2b: answer! HTTP 409/200, per-exchange ordered pending egress,
;;    authority re-verification, bounded coalescing & superseded 409
;; -----------------------------------------------------------------------------

(deftest answer-http-status-backpressure-and-stream-peer-resync
  (testing "answer! emits HTTP 409 on :stale-head and 200 on :ok before :http/head"
    (let [http-out (ring-stream 16)
          http-peer {:peer/id :web :transport :http :egress http-out
                     :project-fn (fn [s] (str "occ:" (:dao.star/occurrence s)))}
          config {:egress http-out}
          current {:occurrence "occ-2" :model 2}
          snap (valid-snapshot "s-1" "occ-2" 2)
          r-ok (driver/answer! config {:peer http-peer :exchange :x1 :kind :input
                                       :token "occ-1" :committed-reply? true}
                               current snap)
          r-stale (driver/answer! config {:peer http-peer :exchange :x2 :kind :input
                                          :token "occ-1"}
                                  current snap)
          fx (entries http-out)]
      (is (= :ok (:status r-ok)))
      (is (= 200 (:http/status r-ok)))
      (is (= :stale-head (:status r-stale)))
      (is (= 409 (:http/status r-stale)))
      (is (= 200 (:http/status (first (filter #(and (= :x1 (:http/exchange %))
                                                    (= :http/head (:http/effect %))) fx)))))
      (is (= 409 (:http/status (first (filter #(and (= :x2 (:http/exchange %))
                                                    (= :http/head (:http/effect %))) fx)))))))

  (testing "partial HTTP egress backpressure queues remaining effects and drains on next driver-step!"
    (let [w (make-world)
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (grant-exchange! w :req-bp)
      (reset! (:block-http w) #(= :http/chunk (:http/effect %)))
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :req-bp
                                    :event (invocation w root 3)})
      (driver/driver-step! drv)
      (is (= 3 (:model (driver/latest drv s))))
      (is (= 1 (count (get-in @drv [:sessions s :pending-egress]))))
      (is (some #(= :egress-backpressure (:kind %)) (driver/diagnostics drv s)))
      (is (= [:http/head]
             (mapv :http/effect (filter #(= :req-bp (:http/exchange %)) (entries (:http w))))))
      (reset! (:block-http w) false)
      (driver/driver-step! drv)
      (is (empty? (get-in @drv [:sessions s :pending-egress])))
      (is (= [:http/head :http/chunk :http/end]
             (mapv :http/effect (filter #(= :req-bp (:http/exchange %)) (entries (:http w))))))))

  (testing "M2a: lapsed one-shot HTTP exchange drops queued chunk/end with 0 writes on unblock"
    (let [w (make-world {:duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (grant-exchange! w :req-lapse-bp)
      (reset! (:block-http w) #(= :http/chunk (:http/effect %)))
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :req-lapse-bp
                                    :event (invocation w root 2)})
      (driver/driver-step! drv)
      (is (= [:http/head]
             (mapv :http/effect (filter #(= :req-lapse-bp (:http/exchange %)) (entries (:http w))))))
      ;; Lapse the exchange lease before unblocking HTTP egress
      (stream/append! (:exchange-lease w) (dl/lapsed :req-lapse-bp :policy))
      (stream/append! (:tick w) (dl/tick {:ms 10}))
      (reset! (:block-http w) false)
      (driver/driver-step! drv)
      (is (empty? (get-in @drv [:sessions s :pending-egress])))
      (is (= [:http/head]
             (mapv :http/effect (filter #(= :req-lapse-bp (:http/exchange %)) (entries (:http w)))))
          "lapsed exchange must emit zero additional effects on unblock")))

  (testing "M2a: same-pass :terminal + egress unblock drops queued effects before any write"
    (let [w (make-world {:duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (grant-exchange! w :req-same-pass)
      (reset! (:block-http w) true)
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :req-same-pass
                                    :event (invocation w root 2)})
      (driver/driver-step! drv)
      (is (= 1 (count (get-in @drv [:sessions s :pending-egress]))))
      (is (empty? (filter #(= :req-same-pass (:http/exchange %)) (entries (:http w)))))
      ;; In the same pass: enqueue :terminal AND unblock egress before driver-step!
      (stream/append! (:ingress w) {:kind :terminal :peer/id :web :exchange :req-same-pass})
      (reset! (:block-http w) false)
      (driver/driver-step! drv)
      (is (empty? (get-in @drv [:sessions s :pending-egress])))
      (is (empty? (filter #(= :req-same-pass (:http/exchange %)) (entries (:http w))))
          "same-pass :terminal must cancel queued effects before drain-pending-egress! writes")))

  (testing "M2a: halted HTTP response finishes queued :http/end after backpressure clears"
    (let [one-shot-program (await/go*
                             '[(let [input (await/cursor in)]
                                 (await/>! out 0)
                                 (let [req (await/<! input)
                                       delta (get (get (get req :dao.star/input) :arguments) :delta 1)]
                                   (await/>! out delta)))]
                             {})
          w (make-world {:program one-shot-program :duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (grant-exchange! w :req-halt)
      (reset! (:block-http w) #(= :http/end (:http/effect %)))
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :req-halt
                                    :event (invocation w root 7)})
      (driver/driver-step! drv)
      (is (true? (get-in @drv [:sessions s :halted?])))
      (is (= [:http/head]
             (mapv :http/effect (filter #(= :req-halt (:http/exchange %)) (entries (:http w))))))
      (reset! (:block-http w) false)
      (driver/driver-step! drv)
      (is (= [:http/head :http/end]
             (mapv :http/effect (filter #(= :req-halt (:http/exchange %)) (entries (:http w)))))
          "halted session must still drain queued :http/end while exchange lease is valid")))

  (testing "M2a: flush-begin! backpressure queues begin response and drains on next driver-step!"
    (let [w (make-world {:duration-ms 200})
          drv (:driver w)
          s1 (:lineage w)]
      (reset! (:block-http w) #(= :http/chunk (:http/effect %)))
      (stream/append! (:begin w) {:kind :begin :exchange :begin-bp})
      (driver/driver-step! drv)
      (let [s2 (first (remove #{s1} (driver/sessions drv)))
            subj2 {:dao.star/lineage s2}]
        (is (some? s2))
        (stream/append! (:lineage-lease w) (dl/grant :lineage subj2 subj2 {:ms 200}))
        (driver/driver-step! drv)
        (is (= [:http/head]
               (mapv :http/effect (filter #(= :begin-bp (:http/exchange %)) (entries (:http w))))))
        (reset! (:block-http w) false)
        (driver/driver-step! drv)
        (is (= [:http/head :http/chunk :http/end]
               (mapv :http/effect (filter #(= :begin-bp (:http/exchange %)) (entries (:http w)))))))))

  (testing "M2a: leased flush-begin! drops queued chunk/end when exchange lease lapses before unblock"
    (let [w (make-world {:duration-ms 200})
          drv (:driver w)
          s1 (:lineage w)]
      (grant-exchange! w :begin-lapse)
      (reset! (:block-http w) #(= :http/chunk (:http/effect %)))
      (stream/append! (:begin w) {:kind :begin :exchange :begin-lapse})
      (driver/driver-step! drv)
      (let [s2 (first (remove #{s1} (driver/sessions drv)))
            subj2 {:dao.star/lineage s2}]
        (stream/append! (:lineage-lease w) (dl/grant :lineage subj2 subj2 {:ms 200}))
        (driver/driver-step! drv)
        (is (= [:http/head]
               (mapv :http/effect (filter #(= :begin-lapse (:http/exchange %)) (entries (:http w))))))
        (stream/append! (:exchange-lease w) (dl/lapsed :begin-lapse :policy))
        (stream/append! (:tick w) (dl/tick {:ms 10}))
        (reset! (:block-http w) false)
        (driver/driver-step! drv)
        (is (= [:http/head]
               (mapv :http/effect (filter #(= :begin-lapse (:http/exchange %)) (entries (:http w)))))
            "lapsed begin exchange must emit zero additional effects on unblock"))))

  (testing "M2a: ingress ring-buffer gap fences blocked subscription before any queued egress drains"
    (let [w (make-world {:duration-ms 200 :session-capacity 2})
          drv (:driver w)
          s (:lineage w)]
      (grant-exchange! w :sub-gap)
      (reset! (:block-http w) true)
      (stream/append! (:ingress w) {:kind :subscribe :peer/id :web :exchange :sub-gap})
      (driver/driver-step! drv)
      (is (seq (get-in @drv [:sessions s :pending-egress])))
      ;; Overflow the capacity-2 ingress ring buffer to cause a gap
      (dotimes [i 5]
        (stream/append! (:ingress w) {:kind :stale :peer/id :web :exchange (keyword (str "fill-" i))}))
      (reset! (:block-http w) false)
      (driver/driver-step! drv)
      (is (true? (:gapped? @(driver/lineage-agent drv s))))
      (is (empty? (filter #(= :sub-gap (:http/exchange %)) (entries (:http w))))
          "gapped session must emit zero queued subscription effects")))

  (testing "M2a: terminal arriving immediately before cancel-export-checked! cancels held input"
    (let [w (make-world {:duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (grant-exchange! w :req-term-cancel)
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-term-cancel"))))
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :req-term-cancel
                                    :event (invocation w root 4)})
      (driver/driver-step! drv)
      (is (= 1 (count (get-in @drv [:sessions s :pending-inputs]))))
      (stream/append! (:ingress w) {:kind :terminal :peer/id :web :exchange :req-term-cancel})
      (is (= :ok (:status (driver/cancel-export-checked! drv s "c-term-cancel"))))
      (is (= 0 (:model (driver/latest drv s)))
          "terminated held input must not advance model on cancel-export-checked!")
      (is (empty? (filter #(= :req-term-cancel (:http/exchange %)) (entries (:http w))))
          "terminated held input must receive zero HTTP effects")))

  (testing "M2a: superseded exchange terminated while winning :facts commit is blocked receives zero HTTP 409"
    (let [w (make-world {:duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (grant-exchange! w :req-win)
      (grant-exchange! w :req-sup-term)
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-sup-term"))))
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :req-win
                                    :event (invocation w root 4)})
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :req-sup-term
                                    :event (invocation w root 9)})
      (driver/driver-step! drv)
      (reset! (:block-facts w) #(= :consumption (facts/fact-kind %)))
      (is (= :ok (:status (driver/cancel-export-checked! drv s "c-sup-term"))))
      ;; Terminate the superseded exchange while winning fact is still blocked
      (stream/append! (:ingress w) {:kind :terminal :peer/id :web :exchange :req-sup-term})
      (reset! (:block-facts w) false)
      (driver/driver-step! drv)
      (is (= 4 (:model (driver/latest drv s))))
      (is (= 200 (:http/status (first (filter #(= :req-win (:http/exchange %)) (entries (:http w)))))))
      (is (empty? (filter #(= :req-sup-term (:http/exchange %)) (entries (:http w))))
          "terminated superseded exchange must receive zero HTTP 409 effects after publication")))

  (testing "M2a: blocked subscription preserves strict FIFO (:http/head before chunk) and delays :sub-last-write"
    (let [w (make-world {:duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (grant-exchange! w :sub-fifo)
      (reset! (:block-http w) true)
      (stream/append! (:ingress w) {:kind :subscribe :peer/id :web :exchange :sub-fifo})
      (driver/driver-step! drv)
      (is (nil? (get-in @drv [:sessions s :sub-last-write [:web :sub-fifo]]))
          ":sub-last-write must not be set until egress write succeeds")
      ;; Publish a new state while :http/head is still queued
      (stream/append! (:ingress w) (invocation w root 5))
      (driver/driver-step! drv)
      (is (empty? (filter #(= :sub-fifo (:http/exchange %)) (entries (:http w)))))
      ;; Unblock -> :http/head MUST be emitted before the latest chunk
      (reset! (:block-http w) false)
      (driver/driver-step! drv)
      (let [sub-fx (filterv #(= :sub-fifo (:http/exchange %)) (entries (:http w)))]
        (is (= [:http/head :http/chunk] (mapv :http/effect sub-fx)))
        (is (re-find #"count=5" (:http/body (second sub-fx))))
        (is (some? (get-in @drv [:sessions s :sub-last-write [:web :sub-fifo]]))))))

  (testing "M2a: terminated blocked subscription emits 0 effects on unblock"
    (let [w (make-world {:duration-ms 200})
          drv (:driver w)
          s (:lineage w)]
      (grant-exchange! w :sub-term)
      (reset! (:block-http w) true)
      (stream/append! (:ingress w) {:kind :subscribe :peer/id :web :exchange :sub-term})
      (driver/driver-step! drv)
      (is (seq (get-in @drv [:sessions s :pending-egress])))
      (stream/append! (:ingress w) {:kind :terminal :peer/id :web :exchange :sub-term})
      (driver/driver-step! drv)
      (is (empty? (get-in @drv [:sessions s :pending-egress])))
      (reset! (:block-http w) false)
      (driver/driver-step! drv)
      (is (empty? (filter #(= :sub-term (:http/exchange %)) (entries (:http w)))))))

  (testing "M2a: blocked subscription terminated while :facts is blocked emits 0 effects on recovery (no orphan chunk)"
    (let [w (make-world {:duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (grant-exchange! w :sub-term-facts)
      (reset! (:block-http w) true)
      (stream/append! (:ingress w) {:kind :subscribe :peer/id :web :exchange :sub-term-facts})
      (driver/driver-step! drv)
      (is (seq (get-in @drv [:sessions s :pending-egress])))
      ;; Block :facts and publish an input, then terminate the subscription before unblocking
      (reset! (:block-facts w) #(= :consumption (facts/fact-kind %)))
      (stream/append! (:ingress w) (invocation w root 3))
      (driver/driver-step! drv)
      (is (some? (get-in @drv [:sessions s :unpublished])))
      (stream/append! (:ingress w) {:kind :terminal :peer/id :web :exchange :sub-term-facts})
      (reset! (:block-facts w) false)
      (reset! (:block-http w) false)
      (driver/driver-step! drv)
      (is (= 3 (:model (driver/latest drv s))))
      (is (empty? (filter #(= :sub-term-facts (:http/exchange %)) (entries (:http w))))
          "terminated blocked subscription must not receive an orphan :http/chunk on recovery")))

  (testing "M2a: :terminal immediately before admit-successor! suppresses HTTP 409"
    (let [w (make-world {:duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (grant-exchange! w :req-term-admit)
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-term-admit"))))
      (driver/mark-remote! drv s "c-term-admit")
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :req-term-admit
                                    :event (invocation w root 4)})
      (driver/driver-step! drv)
      (is (= 1 (count (get-in @drv [:sessions s :pending-inputs]))))
      ;; Enqueue :terminal immediately before admit-successor! without an intervening driver-step!
      (stream/append! (:ingress w) {:kind :terminal :peer/id :web :exchange :req-term-admit})
      (let [sess (get-in @drv [:sessions s])
            machine (make-parked-ucf-machine :semantic (:vm-in sess) (:vm-out sess) 10)]
        (driver/admit-successor! drv s {:successor-token "occ-term-admit"
                                        :model 10
                                        :custody-occurrence "c-term-admit"
                                        :custody-proof (grant-custody! w "c-term-admit")
                                        :machine machine}))
      (is (= {:occurrence "occ-term-admit" :model 10} (driver/latest drv s)))
      (is (empty? (filter #(= :req-term-admit (:http/exchange %)) (entries (:http w))))
          "terminated held input must receive zero HTTP 409 effects on admit-successor!")))

  (testing "M2a: ingress ring-buffer gap immediately before admit-successor! fences hand-back with :gapped"
    (let [w (make-world {:duration-ms 200 :session-capacity 2})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-gap-admit"))))
      (driver/mark-remote! drv s "c-gap-admit")
      ;; Overflow capacity-2 ingress ring buffer right before admit-successor!
      (dotimes [i 5]
        (stream/append! (:ingress w) {:kind :stale :peer/id :web :exchange (keyword (str "gap-" i))}))
      (let [sess (get-in @drv [:sessions s])
            machine (make-parked-ucf-machine :semantic (:vm-in sess) (:vm-out sess) 10)]
        (driver/admit-successor! drv s {:successor-token "occ-gap-admit"
                                        :model 10
                                        :custody-occurrence "c-gap-admit"
                                        :custody-proof (grant-custody! w "c-gap-admit")
                                        :machine machine}))
      (is (= {:occurrence root :model 0} (driver/latest drv s)))
      (is (= root (folded-head w)))
      (is (empty? (consumptions w)))
      (is (true? (:gapped? @(driver/lineage-agent drv s))))
      (is (some #(and (= :admit-successor-rejected (:kind %))
                      (= :gapped (:reason %)))
                (driver/diagnostics drv s)))))

  (testing "M2b: make-driver refuses :max-pending-egress < 3 so one-shot framing is never truncated"
    (is (thrown-with-msg? #?(:cljd Object :cljs js/Error :jolt Exception :clj clojure.lang.ExceptionInfo)
                          #"max-pending-egress"
          (make-world {:max-pending-egress 2}))))

  (testing "M2b: :max-pending-exchanges preserves complete HTTP framing for one-shot replies and subscriptions across recovery"
    (testing "one-shot replies never emit an orphan :http/head on aggregate overflow and recover after unblock"
      (let [w (make-world {:max-pending-exchanges 1 :duration-ms 200})
            drv (:driver w)
            s (:lineage w)]
        (grant-exchange! w :one-a)
        (grant-exchange! w :one-b)
        (reset! (:block-http w) #(= :http/chunk (:http/effect %)))
        (stream/append! (:ingress w) {:kind :stale :peer/id :web :exchange :one-a})
        (stream/append! (:ingress w) {:kind :stale :peer/id :web :exchange :one-b})
        (driver/driver-step! drv)
        (is (= 1 (count (get-in @drv [:sessions s :pending-egress]))))
        (is (= [:http/head]
               (mapv :http/effect (filter #(= :one-a (:http/exchange %)) (entries (:http w))))))
        (is (empty? (filter #(= :one-b (:http/exchange %)) (entries (:http w))))
            "overflowed one-shot exchange must not emit an orphan :http/head")
        (reset! (:block-http w) false)
        (driver/driver-step! drv)
        (is (= [:http/head :http/chunk :http/end]
               (mapv :http/effect (filter #(= :one-a (:http/exchange %)) (entries (:http w))))))
        (is (= [:http/head :http/chunk :http/end]
               (mapv :http/effect (filter #(= :one-b (:http/exchange %)) (entries (:http w)))))
            "deferred overflow one-shot exchange must recover complete framing once capacity frees")
        (is (some #(and (= :pending-egress-overflow (:kind %)) (= 1 (:max %)))
                  (driver/diagnostics drv s)))))
    (testing "overflowed subscription stays staged and emits complete [:http/head :http/chunk] after recovery"
      (let [w (make-world {:max-pending-exchanges 1 :duration-ms 200})
            drv (:driver w)
            s (:lineage w)
            root (:occurrence (driver/latest drv s))]
        (grant-exchange! w :sub-1)
        (grant-exchange! w :sub-2)
        (reset! (:block-http w) true)
        (stream/append! (:ingress w) {:kind :subscribe :peer/id :web :exchange :sub-1})
        (stream/append! (:ingress w) {:kind :subscribe :peer/id :web :exchange :sub-2})
        (driver/driver-step! drv)
        (is (= 1 (count (get-in @drv [:sessions s :pending-egress]))))
        (is (= 1 (count (get-in @drv [:sessions s :sub-staged])))
            "overflowed subscription must stay staged rather than discarding :http/head")
        (is (= #{[:web :sub-1] [:web :sub-2]}
               (into (set (keys (get-in @drv [:sessions s :pending-egress])))
                     (get-in @drv [:sessions s :sub-staged]))))
        ;; Publish a state update while blocked
        (stream/append! (:ingress w) (invocation w root 5))
        (driver/driver-step! drv)
        ;; Recover egress -> both subscriptions receive valid [:http/head :http/chunk] (never orphan chunk)
        (reset! (:block-http w) false)
        (driver/driver-step! drv)
        (is (= [:http/head :http/chunk]
               (mapv :http/effect (filter #(= :sub-1 (:http/exchange %)) (entries (:http w))))))
        (is (= [:http/head :http/chunk]
               (mapv :http/effect (filter #(= :sub-2 (:http/exchange %)) (entries (:http w))))))))
    (testing "aggregate overflow does not permanently drop superseded HTTP 409 replies"
      (let [w (make-world {:max-pending-exchanges 1 :duration-ms 200})
            drv (:driver w)
            s (:lineage w)
            root (:occurrence (driver/latest drv s))]
        (grant-exchange! w :loser-a)
        (grant-exchange! w :loser-b)
        (is (= :ok (:status (driver/begin-export-checked! drv s "c-m2b-sup"))))
        ;; GPU winner + 2 HTTP losers
        (stream/append! (:ingress w) (invocation w root 4))
        (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :loser-a
                                      :event (invocation w root 7)})
        (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :loser-b
                                      :event (invocation w root 9)})
        (driver/driver-step! drv)
        (reset! (:block-http w) true)
        (is (= :ok (:status (driver/cancel-export-checked! drv s "c-m2b-sup"))))
        (is (= 4 (:model (driver/latest drv s))))
        ;; Recover HTTP egress -> BOTH loser-a and loser-b receive complete framed HTTP 409
        (reset! (:block-http w) false)
        (driver/driver-step! drv)
        (let [fx-a (filterv #(= :loser-a (:http/exchange %)) (entries (:http w)))
              fx-b (filterv #(= :loser-b (:http/exchange %)) (entries (:http w)))]
          (is (= [:http/head :http/chunk :http/end] (mapv :http/effect fx-a)))
          (is (= 409 (:http/status (first fx-a))))
          (is (= [:http/head :http/chunk :http/end] (mapv :http/effect fx-b)))
          (is (= 409 (:http/status (first fx-b)))))))
    (testing "aggregate overflow does not permanently diverge already-open subscriptions"
      (let [w (make-world {:max-pending-exchanges 1 :duration-ms 200})
            drv (:driver w)
            s (:lineage w)
            root (:occurrence (driver/latest drv s))]
        (grant-exchange! w :open-a)
        (grant-exchange! w :open-b)
        (stream/append! (:ingress w) {:kind :subscribe :peer/id :web :exchange :open-a})
        (stream/append! (:ingress w) {:kind :subscribe :peer/id :web :exchange :open-b})
        (driver/driver-step! drv)
        ;; Both subscriptions are already open (flushed initial head+chunk)
        (is (empty? (get-in @drv [:sessions s :sub-staged])))
        ;; Block HTTP egress and publish an update (count=6) -> exceeds :max-pending-exchanges 1
        (reset! (:block-http w) true)
        (stream/append! (:ingress w) (invocation w root 6))
        (driver/driver-step! drv)
        (is (= 6 (:model (driver/latest drv s))))
        ;; Recover HTTP egress -> BOTH open-a and open-b receive count=6
        (reset! (:block-http w) false)
        (driver/driver-step! drv)
        (let [chunks-a (filterv #(and (= :open-a (:http/exchange %)) (= :http/chunk (:http/effect %)))
                                (entries (:http w)))
              chunks-b (filterv #(and (= :open-b (:http/exchange %)) (= :http/chunk (:http/effect %)))
                                (entries (:http w)))]
          (is (re-find #"count=6" (:http/body (last chunks-a))))
          (is (re-find #"count=6" (:http/body (last chunks-b))))))))

  (testing "M2b: blocked subscriber across 20 publications coalesces to bounded [head, latest snapshot]"
    (let [w (make-world {:duration-ms 200})
          drv (:driver w)
          s (:lineage w)]
      (grant-exchange! w :sub-coal)
      (reset! (:block-http w) true)
      (stream/append! (:ingress w) {:kind :subscribe :peer/id :web :exchange :sub-coal})
      (driver/driver-step! drv)
      (dotimes [_ 20]
        (let [occ (:occurrence (driver/latest drv s))]
          (stream/append! (:ingress w) (invocation w occ 1))
          (driver/driver-step! drv)))
      (is (= 20 (:model (driver/latest drv s))))
      (is (= 2 (count (get-in @drv [:sessions s :pending-egress [:web :sub-coal] :effects])))
          "coalesced subscription queue holds at most 1 :http/head + 1 latest snapshot chunk")
      (reset! (:block-http w) false)
      (driver/driver-step! drv)
      (let [sub-fx (filterv #(= :sub-coal (:http/exchange %)) (entries (:http w)))]
        (is (= [:http/head :http/chunk] (mapv :http/effect sub-fx)))
        (is (re-find #"count=20" (:http/body (second sub-fx)))))))

  (testing "M2b: :superseded HTTP 409 waits for winning :facts commit before emitting against successor"
    (let [w (make-world {:duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (grant-exchange! w :req-first)
      (grant-exchange! w :req-second)
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-sup"))))
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :req-first
                                    :event (invocation w root 4)})
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :req-second
                                    :event (invocation w root 9)})
      (driver/driver-step! drv)
      (is (= 2 (count (get-in @drv [:sessions s :pending-inputs]))))
      ;; Block :facts consumption -> neither 200 nor 409 may be emitted yet
      (reset! (:block-facts w) #(= :consumption (facts/fact-kind %)))
      (is (= :ok (:status (driver/cancel-export-checked! drv s "c-sup"))))
      (is (= 0 (:model (driver/latest drv s))))
      (is (empty? (filter #(#{:req-first :req-second} (:http/exchange %)) (entries (:http w))))
          "superseded exchange must not receive 409 before winning transition commits")
      ;; Unblock :facts -> winning transition commits, then first gets 200 and second gets 409 with count=4
      (reset! (:block-facts w) false)
      (driver/driver-step! drv)
      (is (= 4 (:model (driver/latest drv s))))
      (let [fx1 (filterv #(= :req-first (:http/exchange %)) (entries (:http w)))
            fx2 (filterv #(= :req-second (:http/exchange %)) (entries (:http w)))]
        (is (= 200 (:http/status (first fx1))))
        (is (= 409 (:http/status (first fx2)))
            "superseded live HTTP exchange must receive HTTP 409 :stale-head")
        (is (re-find #"count=4" (:http/body (second fx2)))))))

  (testing "full stream-peer egress marks :peer-resync and resyncs on next driver-step!"
    (let [w (make-world)
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (reset! (:block-gpu w) true)
      (stream/append! (:ingress w) (invocation w root 4))
      (driver/driver-step! drv)
      (is (= 4 (:model (driver/latest drv s))))
      (is (empty? (entries (:gpu w))))
      (is (contains? (get-in @drv [:sessions s :peer-resync]) :gpu))
      (is (some #(and (= :peer-egress-full (:kind %)) (= :gpu (:peer/id %)))
                (driver/diagnostics drv s)))
      (reset! (:block-gpu w) false)
      (driver/driver-step! drv)
      (is (empty? (get-in @drv [:sessions s :peer-resync])))
      (is (= 4 (:count (last (entries (:gpu w)))))))))


;; -----------------------------------------------------------------------------
;; 8. M3: Custody transitions refresh lineage lease unconditionally
;; -----------------------------------------------------------------------------

(deftest custody-transitions-refresh-lineage-lease-without-driver-step
  (testing "begin-export-checked! fails immediately after tick past bound without driver-step!"
    (let [w (make-world {:duration-ms 100})
          drv (:driver w)
          s (:lineage w)]
      (stream/append! (:tick w) (dl/tick {:ms 150}))
      (let [res (driver/begin-export-checked! drv s "c-stale-lease")]
        (is (= :rejected (:status res)))
        (is (= :lease-not-held (:reason res)))
        (is (nil? (get-in @drv [:sessions s :mode2-state]))))))

  (testing "mark-remote!, cancel-export-checked!, and admit-successor! fail immediately on lapse without driver-step!"
    (let [w (make-world {:duration-ms 100})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-lapse"))))
      (stream/append! (:lineage-lease w) (dl/lapsed :lineage :silence))
      (stream/append! (:tick w) (dl/tick {:ms 20}))
      (driver/mark-remote! drv s "c-lapse")
      (is (= :exporting (get-in @drv [:sessions s :mode2-state])))
      (is (= :lease-not-held (:reason (driver/cancel-export-checked! drv s "c-lapse"))))
      (let [sess (get-in @drv [:sessions s])
            machine (make-parked-ucf-machine :semantic (:vm-in sess) (:vm-out sess) 99)]
        (driver/admit-successor! drv s {:successor-token "occ-never"
                                        :model 99
                                        :custody-occurrence "c-lapse"
                                        :custody-proof (grant-custody! w "c-lapse")
                                        :machine machine}))
      (is (= {:occurrence root :model 0} (driver/latest drv s)))
      (is (empty? (consumptions w)))
      (is (some #(and (= :mark-remote-rejected (:kind %)) (= :lease-not-held (:reason %)))
                (driver/diagnostics drv s)))
      (is (some #(and (= :cancel-export-rejected (:kind %)) (= :lease-not-held (:reason %)))
                (driver/diagnostics drv s)))
      (is (some #(and (= :admit-successor-rejected (:kind %)) (= :lease-not-held (:reason %)))
                (driver/diagnostics drv s))))))


;; -----------------------------------------------------------------------------
;; 9. Pending-input lifecycle, cancel-export! replay & m3 bounded retention
;; -----------------------------------------------------------------------------

(deftest pending-input-lifecycle-and-bounded-retention
  (testing "terminal event cancels held input before cancel-export!"
    (let [w (make-world)
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (grant-exchange! w :req-1)
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-cancel"))))
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :req-1
                                    :event (invocation w root 2)})
      (driver/driver-step! drv)
      (is (= 1 (count (get-in @drv [:sessions s :pending-inputs]))))
      (stream/append! (:ingress w) {:kind :terminal :peer/id :web :exchange :req-1})
      (driver/driver-step! drv)
      (is (empty? (get-in @drv [:sessions s :pending-inputs])))
      (is (= :ok (:status (driver/cancel-export-checked! drv s "c-cancel"))))
      (is (empty? (consumptions w)))))

  (testing "cancel-export! with explicit k restores Mode 1 and replays valid held canonical :input cleanly"
    (let [w (make-world)
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-refused"))))
      (stream/append! (:ingress w) (invocation w root 5))
      (driver/driver-step! drv)
      (is (empty? (consumptions w)))
      (driver/cancel-export! drv s "c-refused")
      (is (nil? (get-in @drv [:sessions s :mode2-state])))
      (is (= 1 (count (consumptions w))))
      (is (= 5 (:model (driver/latest drv s))))
      (is (= (folded-head w) (:occurrence (driver/latest drv s))))))

  (testing "lapsed exchange lease prevents replay on cancel-export!"
    (let [w (make-world {:duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (grant-exchange! w :req-lapse)
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-xlapse"))))
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :req-lapse
                                    :event (invocation w root 6)})
      (driver/driver-step! drv)
      (stream/append! (:exchange-lease w) (dl/lapsed :req-lapse :policy))
      (stream/append! (:tick w) (dl/tick {:ms 10}))
      (is (= :ok (:status (driver/cancel-export-checked! drv s "c-xlapse"))))
      (is (empty? (consumptions w)))
      (is (some #(and (= :pending-inputs-disposed (:kind %))
                      (= [:exchange-not-held] (:reasons %)))
                (driver/diagnostics drv s)))))

  (testing "m3: periodic expiry in session-step! prunes expired pending inputs before hand-back"
    (let [w (make-world {:pending-input-max-age {:ms 20} :duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-exp"))))
      (stream/append! (:ingress w) (invocation w root 9))
      (driver/driver-step! drv)
      (is (= 1 (count (get-in @drv [:sessions s :pending-inputs]))))
      (stream/append! (:tick w) (dl/tick {:ms 50}))
      (driver/driver-step! drv)
      (is (empty? (get-in @drv [:sessions s :pending-inputs]))
          "session-step! must prune expired pending inputs without waiting for admit-successor!")
      (is (some #(and (= :pending-inputs-disposed (:kind %))
                      (= [:expired] (:reasons %)))
                (driver/diagnostics drv s)))))

  (testing "m3: bounded :pending-inputs and sustained-overflow :diagnostics without SubVector retention"
    (let [w (make-world {:max-diagnostics 2 :max-pending-inputs 2})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-bound"))))
      (dotimes [_ 3]
        (stream/append! (:ingress w) (invocation w root 1)))
      (driver/driver-step! drv)
      (is (= 2 (count (get-in @drv [:sessions s :pending-inputs]))))
      (is (some #(and (= :pending-inputs-overflow (:kind %)) (= 2 (:max %)))
                (driver/diagnostics drv s)))
      (dotimes [i 100]
        (driver/admit-successor! drv s {:successor-token (str "occ-" i)
                                        :model i
                                        :custody-occurrence "wrong"}))
      (let [diags (driver/diagnostics drv s)]
        (is (= 2 (count diags)))
        #?(:clj (is (not (instance? clojure.lang.APersistentVector$SubVector diags))
                    "retained diagnostics must be copied into a fresh vector"))))))


;; -----------------------------------------------------------------------------
;; 10. Observable dao.star.ui/snapshot admission rejection diagnostics
;; -----------------------------------------------------------------------------

(deftest snapshot-admission-rejection-surfaces-observable-diagnostics
  (let [observed (atom [])
        bad-snapshot-fn (fn [lineage occurrence n]
                          {:dao.gui/snapshot-version 1
                           :dao.star/lineage lineage
                           :dao.star/occurrence occurrence
                           :dao.gui/tx n
                           :dao.star.ui/version 99
                           :dao.gui/tree [:gui/text {:value (str n)}]})
        w (make-world {:snapshot-fn bad-snapshot-fn
                       :on-diagnostic (fn [d] (swap! observed conj d))})
        drv (:driver w)
        s (:lineage w)
        root (:occurrence (driver/latest drv s))]
    (stream/append! (:ingress w) (invocation w root 1))
    (driver/driver-step! drv)
    (is (= 1 (count (consumptions w))) "fact still commits")
    (is (= (folded-head w) (:occurrence (driver/latest drv s))))
    (is (empty? (entries (:gpu w))) "refused snapshot is not projected to peers")
    (let [diags (driver/diagnostics drv s)]
      (is (= 1 (count diags)))
      (is (= :snapshot-rejected (:kind (first diags))))
      (is (= :refused (:status (first diags))))
      (is (= :unknown-field (get-in (first diags) [:diagnostics 0 :reason])))
      (is (= diags @observed) "on-diagnostic callback received the exact diagnostic"))))


;; -----------------------------------------------------------------------------
;; 11. R7 Regression Tests: B2, B3, M2a, M2b
;; -----------------------------------------------------------------------------

(deftest r7-b2-facts-history-read-failure-fails-closed
  (let [w1 (make-world)
        s1 (:lineage w1)
        shared-facts (:facts w1)]
    (driver/retire! (:driver w1) s1)
    (doseq [[label failing-facts]
            [["next-transport-error"
              (reify
                stream/IDaoStreamDescriptor
                (descriptor [_] (stream/descriptor shared-facts))
                stream/IDaoStreamReader
                (cursor [_ anchor] (stream/cursor shared-facts anchor))
                (next [_ _c] {:dao.stream/outcome :dao.stream/transport-error})
                stream/IDaoStreamWriter
                (append! [_ v] (stream/append! shared-facts v)))]
             ["next-refused"
              (reify
                stream/IDaoStreamDescriptor
                (descriptor [_] (stream/descriptor shared-facts))
                stream/IDaoStreamReader
                (cursor [_ anchor] (stream/cursor shared-facts anchor))
                (next [_ _c] {:dao.stream/outcome :dao.stream/refused})
                stream/IDaoStreamWriter
                (append! [_ v] (stream/append! shared-facts v)))]
             ["next-gap"
              (reify
                stream/IDaoStreamDescriptor
                (descriptor [_] (stream/descriptor shared-facts))
                stream/IDaoStreamReader
                (cursor [_ anchor] (stream/cursor shared-facts anchor))
                (next [_ _c] {:dao.stream/outcome :dao.stream/gap})
                stream/IDaoStreamWriter
                (append! [_ v] (stream/append! shared-facts v)))]
             ["cursor-transport-error"
              (reify
                stream/IDaoStreamDescriptor
                (descriptor [_] (stream/descriptor shared-facts))
                stream/IDaoStreamReader
                (cursor [_ _anchor] {:dao.stream/outcome :dao.stream/transport-error})
                (next [_ c] (stream/next shared-facts c))
                stream/IDaoStreamWriter
                (append! [_ v] (stream/append! shared-facts v)))]]]
      (testing label
        (let [w2 (make-world {:facts failing-facts})
              drv2 (:driver w2)
              s2 (:lineage w2)]
          (is (false? (:history-reconciled? @drv2)))
          (is (= :ok (:status (driver/begin-export-checked! drv2 s2 "c-r7-b2"))))
          (driver/mark-remote! drv2 s2 "c-r7-b2")
          (let [sess2 (get-in @drv2 [:sessions s2])
                machine2 (make-parked-ucf-machine :semantic (:vm-in sess2) (:vm-out sess2) 42)]
            (driver/admit-successor! drv2 s2 {:successor-token s1
                                              :model 42
                                              :custody-occurrence "c-r7-b2"
                                              :custody-proof (grant-custody! w2 "c-r7-b2")
                                              :machine machine2}))
          (is (= {:occurrence s2 :model 0} (driver/latest drv2 s2)))
          (is (= :remote (get-in @drv2 [:sessions s2 :mode2-state])))
          (is (empty? (filter #(= :consumption (facts/fact-kind %)) (entries shared-facts))))
          (is (some #(and (= :admit-successor-rejected (:kind %))
                          (= :unreconciled-history (:reason %)))
                    (driver/diagnostics drv2 s2))))))))


(deftest r7-b3-semantic-deliver-and-ast-walker-k-payload-validation
  (let [w (make-world)
        drv (:driver w)
        s (:lineage w)
        root (:occurrence (driver/latest drv s))]
    (is (= :ok (:status (driver/begin-export-checked! drv s "c-r7-b3"))))
    (driver/mark-remote! drv s "c-r7-b3")
    (let [sess (get-in @drv [:sessions s])
          sem-no-rd (update (make-parked-ucf-machine :semantic (:vm-in sess) (:vm-out sess) 10)
                            :wait-set #(mapv (fn [e] (update e :deliver dissoc :rd)) %))
          sem-wrong-rd (update (make-parked-ucf-machine :semantic (:vm-in sess) (:vm-out sess) 10)
                               :wait-set #(mapv (fn [e] (assoc-in e [:deliver :rd] :r-wrong-reg)) %))
          await-bad-k (update-in (make-parked-await-result (:vm-in sess) (:vm-out sess) 10)
                                 [:vm :wait-set]
                                 #(mapv (fn [e] (assoc e :k {:type :eval-operator})) %))]
      (doseq [[tok k v] [["occ-sem-no-rd" :machine sem-no-rd]
                         ["occ-sem-wrong-rd" :machine sem-wrong-rd]
                         ["occ-await-bad-k" :result await-bad-k]]]
        (driver/admit-successor! drv s (assoc {:successor-token tok :model 10
                                               :custody-occurrence "c-r7-b3"
                                               :custody-proof (grant-custody! w "c-r7-b3")}
                                              k v)))
      (is (= {:occurrence root :model 0} (driver/latest drv s)))
      (is (= root (folded-head w)))
      (is (= :remote (get-in @drv [:sessions s :mode2-state])))
      (is (empty? (consumptions w)))
      (is (= 3 (count (filter #(and (= :admit-successor-rejected (:kind %))
                                    (= :invalid-continuation (:reason %)))
                              (driver/diagnostics drv s))))))))


(deftest r7-m2a-same-pass-terminal-suppresses-stale-http-reply
  (let [w (make-world {:duration-ms 200})
        drv (:driver w)
        s (:lineage w)
        root (:occurrence (driver/latest drv s))]
    ;; Advance occurrence from root -> occ1
    (stream/append! (:ingress w) (invocation w root 3))
    (driver/driver-step! drv)
    (is (= 3 (:model (driver/latest drv s))))
    (is (not= root (:occurrence (driver/latest drv s))))
    ;; Deposit stale HTTP input targeting root AND its :terminal before a single driver-step!
    (grant-exchange! w :req-stale-term)
    (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :req-stale-term
                                  :event (invocation w root 9)})
    (stream/append! (:ingress w) {:kind :terminal :peer/id :web :exchange :req-stale-term})
    (driver/driver-step! drv)
    (is (empty? (filter #(= :req-stale-term (:http/exchange %)) (entries (:http w))))
        "same-pass :terminal behind stale HTTP :input must suppress immediate 409 reply")))


(deftest r7-m2b-saturation-backpressure-and-halt-during-overflow
  (testing "M2b: saturated pending-egress + deferred-replies applies :wait backpressure without dropping 3rd loser"
    (let [w (make-world {:max-pending-exchanges 1 :max-pending-inputs 1 :duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      ;; Advance occurrence so root is stale
      (stream/append! (:ingress w) (invocation w root 4))
      (driver/driver-step! drv)
      (is (= 4 (:model (driver/latest drv s))))
      (grant-exchange! w :loser-a)
      (grant-exchange! w :loser-b)
      (grant-exchange! w :loser-c)
      (reset! (:block-http w) true)
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :loser-a
                                    :event (invocation w root 1)})
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :loser-b
                                    :event (invocation w root 2)})
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :loser-c
                                    :event (invocation w root 3)})
      (driver/driver-step! drv)
      (is (= 1 (count (get-in @drv [:sessions s :pending-egress]))))
      (is (= 1 (count (get-in @drv [:sessions s :deferred-replies]))))
      ;; Unblock HTTP and step to drain pending-egress, deferred-replies, and unconsumed :loser-c
      (reset! (:block-http w) false)
      (driver/driver-step! drv)
      (driver/driver-step! drv)
      (doseq [x [:loser-a :loser-b :loser-c]]
        (let [fx (filterv #(= x (:http/exchange %)) (entries (:http w)))]
          (is (= [:http/head :http/chunk :http/end] (mapv :http/effect fx))
              (str "exchange " x " must receive complete framed HTTP 409"))
          (is (= 409 (:http/status (first fx))))))))

  (testing "M2b: halt-during-overflow drains pending-egress and deferred final halted HTTP response"
    (let [one-shot-program (await/go*
                             '[(let [input (await/cursor in)]
                                 (await/>! out 0)
                                 (let [req (await/<! input)
                                       delta (get (get (get req :dao.star/input) :arguments) :delta 1)]
                                   (await/>! out delta)))]
                             {})
          w (make-world {:program one-shot-program
                         :max-pending-exchanges 1
                         :max-pending-inputs 1
                         :duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (grant-exchange! w :occ-a)
      (grant-exchange! w :req-halt)
      (reset! (:block-http w) true)
      ;; Fill pending-egress (:occ-a) while deferred-replies still has capacity (0/1)
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :occ-a
                                    :event (invocation w "stale-occ" 1)})
      (driver/driver-step! drv)
      (is (= 1 (count (get-in @drv [:sessions s :pending-egress]))))
      (is (= 0 (count (get-in @drv [:sessions s :deferred-replies]))))
      ;; Final input halts the VM while :pending-egress is full, landing in :deferred-replies
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :req-halt
                                    :event (invocation w root 7)})
      (driver/driver-step! drv)
      (is (true? (get-in @drv [:sessions s :halted?])))
      (is (= 1 (count (get-in @drv [:sessions s :deferred-replies]))))
      (is (some #(= :halted (:dao.star/ended %)) (entries (:facts w))))
      ;; Unblock HTTP and step -> both responses complete with valid framing
      (reset! (:block-http w) false)
      (driver/driver-step! drv)
      (let [fx-a (filterv #(= :occ-a (:http/exchange %)) (entries (:http w)))
            fx-h (filterv #(= :req-halt (:http/exchange %)) (entries (:http w)))]
        (is (= [:http/head :http/chunk :http/end] (mapv :http/effect fx-a)))
        (is (= 409 (:http/status (first fx-a))))
        (is (= [:http/head :http/end] (mapv :http/effect fx-h)))
        (is (= 200 (:http/status (first fx-h))))))))


;; -----------------------------------------------------------------------------
;; 12. R8 Regression Tests: B3, M2a, M2b
;; -----------------------------------------------------------------------------

(deftest r8-b3-non-executable-continuations-rejected-before-publication
  (let [w (make-world)
        drv (:driver w)
        s (:lineage w)
        root (:occurrence (driver/latest drv s))]
    (is (= :ok (:status (driver/begin-export-checked! drv s "c-r8-b3"))))
    (driver/mark-remote! drv s "c-r8-b3")
    (let [sess (get-in @drv [:sessions s])
          sem-empty-window (update (make-parked-ucf-machine :semantic (:vm-in sess) (:vm-out sess) 10)
                                   :wait-set #(mapv (fn [e] (assoc e :window {})) %))
          sem-no-cursor-ref (update (make-parked-ucf-machine :semantic (:vm-in sess) (:vm-out sess) 10)
                                    :wait-set #(mapv (fn [e] (dissoc e :cursor-ref)) %))
          await-no-cursor-ref (update-in (make-parked-await-result (:vm-in sess) (:vm-out sess) 10)
                                         [:vm :wait-set]
                                         #(mapv (fn [e] (dissoc e :cursor-ref)) %))
          await-bad-operand-fn (update-in (make-parked-await-result (:vm-in sess) (:vm-out sess) 10)
                                          [:vm :wait-set]
                                          #(mapv (fn [e]
                                                   (assoc e :k {:type :eval-operand
                                                                :frame {:fn 42 :operands [{:type :literal :value 1}] :evaluated []}
                                                                :env {}
                                                                :next nil}))
                                                 %))
          await-empty-test-branches (update-in (make-parked-await-result (:vm-in sess) (:vm-out sess) 10)
                                               [:vm :wait-set]
                                               #(mapv (fn [e]
                                                        (assoc e :k {:type :eval-test
                                                                     :frame {:consequent {} :alternate {}}
                                                                     :env {}
                                                                     :next nil}))
                                                      %))]
      (doseq [[tok k v] [["occ-sem-window" :machine sem-empty-window]
                         ["occ-sem-cursor" :machine sem-no-cursor-ref]
                         ["occ-await-cursor" :result await-no-cursor-ref]
                         ["occ-await-fn" :result await-bad-operand-fn]
                         ["occ-await-test" :result await-empty-test-branches]]]
        (driver/admit-successor! drv s (assoc {:successor-token tok :model 10
                                               :custody-occurrence "c-r8-b3"
                                               :custody-proof (grant-custody! w "c-r8-b3")}
                                              k v)))
      (is (= {:occurrence root :model 0} (driver/latest drv s)))
      (is (= root (folded-head w)))
      (is (= :remote (get-in @drv [:sessions s :mode2-state])))
      (is (empty? (consumptions w)))
      (is (= 5 (count (filter #(and (= :admit-successor-rejected (:kind %))
                                    (= :invalid-continuation (:reason %)))
                              (driver/diagnostics drv s))))))))


(deftest r8-m2a-mid-dispatch-terminal-and-unobserved-grant-discard
  (testing "mid-dispatch stale request + :terminal deposited during egress append is suppressed"
    (let [w (make-world {:duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))
          injected? (atom false)]
      (stream/append! (:ingress w) (invocation w root 1))
      (driver/driver-step! drv)
      (is (= 1 (:model (driver/latest drv s))))
      (grant-exchange! w :req-1)
      (grant-exchange! w :req-2)
      (reset! (:block-http w)
              (fn [fx]
                (when (and (= :req-1 (:http/exchange fx))
                           (= :http/head (:http/effect fx))
                           (compare-and-set! injected? false true))
                  (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :req-2
                                                :event (invocation w root 2)})
                  (stream/append! (:ingress w) {:kind :terminal :peer/id :web :exchange :req-2}))
                false))
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :req-1
                                    :event (invocation w root 1)})
      (driver/driver-step! drv)
      (is (true? @injected?))
      (let [fx1 (filterv #(= :req-1 (:http/exchange %)) (entries (:http w)))
            fx2 (filterv #(= :req-2 (:http/exchange %)) (entries (:http w)))]
        (is (= [:http/head :http/chunk :http/end] (mapv :http/effect fx1)))
        (is (= 409 (:http/status (first fx1))))
        (is (empty? fx2)
            "mid-dispatch stale request accompanied by :terminal must emit zero HTTP effects"))))

  (testing "terminated stale request with unobserved exchange grant is discarded without blocking subsequent ingress"
    (let [w (make-world {:duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (stream/append! (:ingress w) (invocation w root 1))
      (driver/driver-step! drv)
      (let [occ-1 (:occurrence (driver/latest drv s))]
        (is (= 1 (:model (driver/latest drv s))))
        ;; Do NOT grant :req-ungranted; enqueue it, its :terminal, and a valid GPU input
        (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :req-ungranted
                                      :event (invocation w root 9)})
        (stream/append! (:ingress w) {:kind :terminal :peer/id :web :exchange :req-ungranted})
        (stream/append! (:ingress w) (invocation w occ-1 5))
        (driver/driver-step! drv)
        (is (= 6 (:model (driver/latest drv s)))
            "terminated ungranted stale request must not block subsequent ingress")
        (is (= (:occurrence (driver/latest drv s)) (folded-head w)))
        (is (empty? (filter #(= :req-ungranted (:http/exchange %)) (entries (:http w)))))))))


(deftest r8-m2b-saturated-current-and-held-http-settlements
  (testing "saturated pending-egress + deferred-replies pauses current HTTP input via :wait and completes HTTP 200 on unblock"
    (let [w (make-world {:max-pending-exchanges 1 :max-pending-inputs 1 :duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (grant-exchange! w :stale-a)
      (grant-exchange! w :stale-b)
      (grant-exchange! w :curr-c)
      (reset! (:block-http w) true)
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :stale-a
                                    :event (invocation w "stale-occ" 1)})
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :stale-b
                                    :event (invocation w "stale-occ" 2)})
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :curr-c
                                    :event (invocation w root 5)})
      (driver/driver-step! drv)
      (is (= 1 (count (get-in @drv [:sessions s :pending-egress]))))
      (is (= 1 (count (get-in @drv [:sessions s :deferred-replies]))))
      (is (= 0 (:model (driver/latest drv s)))
          "current HTTP input must wait when reply queues are saturated")
      (is (empty? (consumptions w)))
      (reset! (:block-http w) false)
      (driver/driver-step! drv)
      (driver/driver-step! drv)
      (is (= 5 (:model (driver/latest drv s))))
      (is (= (:occurrence (driver/latest drv s)) (folded-head w)))
      (doseq [[x status] [[:stale-a 409] [:stale-b 409] [:curr-c 200]]]
        (let [fx (filterv #(= x (:http/exchange %)) (entries (:http w)))]
          (is (= [:http/head :http/chunk :http/end] (mapv :http/effect fx))
              (str "exchange " x " must complete with full HTTP framing"))
          (is (= status (:http/status (first fx))))))))

  (testing "held HTTP input under saturated deferred-replies pauses via :wait on export and completes HTTP 200 after unblock"
    (let [w (make-world {:max-pending-exchanges 1 :max-pending-inputs 1 :duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (grant-exchange! w :stale-a)
      (grant-exchange! w :stale-b)
      (grant-exchange! w :held-c)
      (reset! (:block-http w) true)
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :stale-a
                                    :event (invocation w "stale-occ" 1)})
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :stale-b
                                    :event (invocation w "stale-occ" 2)})
      (driver/driver-step! drv)
      (is (= 1 (count (get-in @drv [:sessions s :pending-egress]))))
      (is (= 1 (count (get-in @drv [:sessions s :deferred-replies]))))
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-r8-cancel"))))
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :held-c
                                    :event (invocation w root 7)})
      (driver/driver-step! drv)
      (is (= 0 (count (get-in @drv [:sessions s :pending-inputs])))
          "saturated deferred-replies must pause held HTTP input in ingress via :wait")
      (is (= :ok (:status (driver/cancel-export-checked! drv s "c-r8-cancel"))))
      (is (<= (count (get-in @drv [:sessions s :deferred-replies])) 1))
      (is (= 0 (:model (driver/latest drv s))))
      (reset! (:block-http w) false)
      (driver/driver-step! drv)
      (driver/driver-step! drv)
      (is (= 7 (:model (driver/latest drv s))))
      (is (= (:occurrence (driver/latest drv s)) (folded-head w)))
      (doseq [[x status] [[:stale-a 409] [:stale-b 409] [:held-c 200]]]
        (let [fx (filterv #(= x (:http/exchange %)) (entries (:http w)))]
          (is (= [:http/head :http/chunk :http/end] (mapv :http/effect fx))
              (str "exchange " x " must complete with full HTTP framing"))
          (is (= status (:http/status (first fx))))))))

  (testing "held HTTP input under saturated deferred-replies pauses via :wait on remote export and completes HTTP 409 after unblock"
    (let [w (make-world {:max-pending-exchanges 1 :max-pending-inputs 1 :duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (grant-exchange! w :stale-a)
      (grant-exchange! w :stale-b)
      (grant-exchange! w :held-d)
      (reset! (:block-http w) true)
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :stale-a
                                    :event (invocation w "stale-occ" 1)})
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :stale-b
                                    :event (invocation w "stale-occ" 2)})
      (driver/driver-step! drv)
      (is (= 1 (count (get-in @drv [:sessions s :pending-egress]))))
      (is (= 1 (count (get-in @drv [:sessions s :deferred-replies]))))
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-r8-admit"))))
      (driver/mark-remote! drv s "c-r8-admit")
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :held-d
                                    :event (invocation w root 9)})
      (driver/driver-step! drv)
      (is (= 0 (count (get-in @drv [:sessions s :pending-inputs])))
          "saturated deferred-replies must pause held HTTP input in ingress via :wait")
      (let [sess (get-in @drv [:sessions s])
            machine (make-parked-ucf-machine :semantic (:vm-in sess) (:vm-out sess) 10)]
        (driver/admit-successor! drv s {:successor-token "occ-r8-admit"
                                        :model 10
                                        :custody-occurrence "c-r8-admit"
                                        :custody-proof (grant-custody! w "c-r8-admit")
                                        :machine machine}))
      (is (= {:occurrence "occ-r8-admit" :model 10} (driver/latest drv s)))
      (is (= "occ-r8-admit" (folded-head w)))
      (is (<= (count (get-in @drv [:sessions s :deferred-replies])) 1))
      (reset! (:block-http w) false)
      (driver/driver-step! drv)
      (driver/driver-step! drv)
      (doseq [[x status] [[:stale-a 409] [:stale-b 409] [:held-d 409]]]
        (let [fx (filterv #(= x (:http/exchange %)) (entries (:http w)))]
          (is (= [:http/head :http/chunk :http/end] (mapv :http/effect fx))
              (str "exchange " x " must complete with full HTTP framing"))
          (is (= status (:http/status (first fx)))))))))


;; -----------------------------------------------------------------------------
;; 13. R9 Regression Tests: B3, M2a, M2b
;; -----------------------------------------------------------------------------

(defn- replace-input-cursor
  [cont kind new-cursor]
  (let [vm-path (if (= :result kind) [:vm] [])
        ws (get-in cont (conj vm-path :wait-set))
        cid (some #(when (= :next (:reason %)) (get-in % [:cursor-ref :id])) ws)]
    (assoc-in cont (into vm-path [:resources cid :cursor]) new-cursor)))


(deftest r9-b3-foreign-and-rewound-cursors-rejected-across-all-four-modes
  (testing "foreign ring cursor is rejected before publication across all 4 modes"
    (let [w (make-world)
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-r9-foreign"))))
      (driver/mark-remote! drv s "c-r9-foreign")
      (let [sess (get-in @drv [:sessions s])
            foreign-cur (lease/oldest-cursor (ring-stream))
            cases [["occ-for-sem" :machine (replace-input-cursor
                                             (make-parked-ucf-machine :semantic (:vm-in sess) (:vm-out sess) 10)
                                             :machine foreign-cur)]
                   ["occ-for-stk" :machine (replace-input-cursor
                                             (make-parked-ucf-machine :stack (:vm-in sess) (:vm-out sess) 10)
                                             :machine foreign-cur)]
                   ["occ-for-reg" :machine (replace-input-cursor
                                             (make-parked-ucf-machine :register (:vm-in sess) (:vm-out sess) 10)
                                             :machine foreign-cur)]
                   ["occ-for-awt" :result (replace-input-cursor
                                            (make-parked-await-result (:vm-in sess) (:vm-out sess) 10)
                                            :result foreign-cur)]]]
        (doseq [[tok k v] cases]
          (driver/admit-successor! drv s (assoc {:successor-token tok :model 10
                                                 :custody-occurrence "c-r9-foreign"
                                                 :custody-proof (grant-custody! w "c-r9-foreign")}
                                                k v)))
        (is (= {:occurrence root :model 0} (driver/latest drv s)))
        (is (= root (folded-head w)))
        (is (= :remote (get-in @drv [:sessions s :mode2-state])))
        (is (empty? (consumptions w)))
        (is (= 4 (count (filter #(and (= :admit-successor-rejected (:kind %))
                                      (= :invalid-continuation (:reason %)))
                                (driver/diagnostics drv s))))))))

  (testing "same-medium rewound cursor is rejected across all 4 modes and genuine frontier cursor advances cleanly"
    (let [w (make-world)
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      ;; Advance once (+4) so vm-in has a previously consumed entry at position 0 (tail = 1)
      (stream/append! (:ingress w) (invocation w root 4))
      (driver/driver-step! drv)
      (let [occ-4 (:occurrence (driver/latest drv s))]
        (is (= 4 (:model (driver/latest drv s))))
        (is (= 1 (count (consumptions w))))
        (is (= :ok (:status (driver/begin-export-checked! drv s "c-r9-rewind"))))
        (driver/mark-remote! drv s "c-r9-rewind")
        (let [sess (get-in @drv [:sessions s])
              rewound-cur (lease/oldest-cursor (:vm-in sess))
              cases [["occ-rew-sem" :machine (replace-input-cursor
                                               (make-parked-ucf-machine :semantic (:vm-in sess) (:vm-out sess) 0)
                                               :machine rewound-cur)]
                     ["occ-rew-stk" :machine (replace-input-cursor
                                               (make-parked-ucf-machine :stack (:vm-in sess) (:vm-out sess) 0)
                                               :machine rewound-cur)]
                     ["occ-rew-reg" :machine (replace-input-cursor
                                               (make-parked-ucf-machine :register (:vm-in sess) (:vm-out sess) 0)
                                               :machine rewound-cur)]
                     ["occ-rew-awt" :result (replace-input-cursor
                                              (make-parked-await-result (:vm-in sess) (:vm-out sess) 0)
                                              :result rewound-cur)]]]
          (doseq [[tok k v] cases]
            (driver/admit-successor! drv s (assoc {:successor-token tok :model 4
                                                   :custody-occurrence "c-r9-rewind"
                                                   :custody-proof (grant-custody! w "c-r9-rewind")}
                                                  k v)))
          (is (= {:occurrence occ-4 :model 4} (driver/latest drv s)))
          (is (= occ-4 (folded-head w)))
          (is (= :remote (get-in @drv [:sessions s :mode2-state])))
          (is (= 1 (count (consumptions w))))
          (is (= 4 (count (filter #(and (= :admit-successor-rejected (:kind %))
                                        (= :invalid-continuation (:reason %)))
                                  (driver/diagnostics drv s)))))
          ;; Genuine non-rewound continuation parked at unread frontier (tail = 1) succeeds
          (let [genuine (make-parked-ucf-machine :semantic (:vm-in sess) (:vm-out sess) 0)]
            (driver/admit-successor! drv s {:successor-token "occ-r9-genuine"
                                            :model 4
                                            :custody-occurrence "c-r9-rewind"
                                            :custody-proof (grant-custody! w "c-r9-rewind")
                                            :machine genuine}))
          (is (= {:occurrence "occ-r9-genuine" :model 4} (driver/latest drv s)))
          (is (= "occ-r9-genuine" (folded-head w)))
          ;; Next input (+7) must yield 11, NOT 15 (no replay of prior +4)
          (stream/append! (:ingress w) (invocation w "occ-r9-genuine" 7))
          (driver/driver-step! drv)
          (is (= 11 (:model (driver/latest drv s))))
          (is (= (:occurrence (driver/latest drv s)) (folded-head w))))))))


(deftest r9-m2a-mid-drain-terminal-suppresses-queued-and-deferred-exchanges
  (testing "mid-drain :terminal deposited during exchange A's write suppresses deferred exchange B"
    (let [w (make-world {:max-pending-exchanges 1 :duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          injected? (atom false)]
      (grant-exchange! w :ex-a)
      (grant-exchange! w :ex-b)
      (reset! (:block-http w) true)
      (stream/append! (:ingress w) {:kind :stale :peer/id :web :exchange :ex-a})
      (stream/append! (:ingress w) {:kind :stale :peer/id :web :exchange :ex-b})
      (driver/driver-step! drv)
      (is (= 1 (count (get-in @drv [:sessions s :pending-egress]))))
      (is (= 1 (count (get-in @drv [:sessions s :deferred-replies]))))
      (reset! (:block-http w)
              (fn [fx]
                (when (and (= :ex-a (:http/exchange fx))
                           (= :http/head (:http/effect fx))
                           (compare-and-set! injected? false true))
                  (stream/append! (:ingress w) {:kind :terminal :peer/id :web :exchange :ex-b}))
                false))
      (driver/driver-step! drv)
      (is (true? @injected?))
      (let [fx-a (filterv #(= :ex-a (:http/exchange %)) (entries (:http w)))
            fx-b (filterv #(= :ex-b (:http/exchange %)) (entries (:http w)))]
        (is (= [:http/head :http/chunk :http/end] (mapv :http/effect fx-a)))
        (is (= 409 (:http/status (first fx-a))))
        (is (empty? fx-b)
            "deferred exchange terminated mid-drain must emit zero HTTP effects"))))

  (testing "mid-drain :terminal deposited during first pending exchange's write suppresses second pending exchange"
    (let [w (make-world {:max-pending-exchanges 2 :duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          first-ex (atom nil)]
      (grant-exchange! w :ex-a)
      (grant-exchange! w :ex-b)
      (reset! (:block-http w) true)
      (stream/append! (:ingress w) {:kind :stale :peer/id :web :exchange :ex-a})
      (stream/append! (:ingress w) {:kind :stale :peer/id :web :exchange :ex-b})
      (driver/driver-step! drv)
      (is (= 2 (count (get-in @drv [:sessions s :pending-egress]))))
      (reset! (:block-http w)
              (fn [fx]
                (when (and (= :http/head (:http/effect fx))
                           (compare-and-set! first-ex nil (:http/exchange fx)))
                  (let [other (if (= :ex-a (:http/exchange fx)) :ex-b :ex-a)]
                    (stream/append! (:ingress w) {:kind :terminal :peer/id :web :exchange other})))
                false))
      (driver/driver-step! drv)
      (let [winner @first-ex
            loser (if (= :ex-a winner) :ex-b :ex-a)
            fx-win (filterv #(= winner (:http/exchange %)) (entries (:http w)))
            fx-lose (filterv #(= loser (:http/exchange %)) (entries (:http w)))]
        (is (some? winner))
        (is (= [:http/head :http/chunk :http/end] (mapv :http/effect fx-win)))
        (is (= 409 (:http/status (first fx-win))))
        (is (empty? fx-lose)
            "second pending exchange terminated mid-drain must emit zero HTTP effects")))))


(deftest r9-m2b-bounded-custody-cycles-and-held-queue-overflow-backpressure
  (testing "12 repeated export -> held HTTP input -> cancel cycles keep :deferred-replies strictly bounded"
    (let [w (make-world {:max-pending-exchanges 1 :max-pending-inputs 1 :duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (grant-exchange! w :sat-a)
      (grant-exchange! w :sat-b)
      (reset! (:block-http w) true)
      (stream/append! (:ingress w) {:kind :stale :peer/id :web :exchange :sat-a})
      (stream/append! (:ingress w) {:kind :stale :peer/id :web :exchange :sat-b})
      (driver/driver-step! drv)
      (is (= 1 (count (get-in @drv [:sessions s :pending-egress]))))
      (is (= 1 (count (get-in @drv [:sessions s :deferred-replies]))))
      (dotimes [i 12]
        (let [k (str "c-cycle-" i)
              ex (keyword (str "held-" i))]
          (grant-exchange! w ex)
          (is (= :ok (:status (driver/begin-export-checked! drv s k))))
          (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange ex
                                        :event (invocation w root 1)})
          (driver/driver-step! drv)
          (is (= :ok (:status (driver/cancel-export-checked! drv s k))))
          (is (<= (count (get-in @drv [:sessions s :deferred-replies])) 1)
              (str "cycle " i " must keep :deferred-replies <= 1"))))
      (reset! (:block-http w) false)
      (dotimes [_ 15]
        (driver/driver-step! drv))
      (is (= 1 (:model (driver/latest drv s)))
          "first waiting HTTP input commits once capacity frees; remaining 11 receive 409")
      (let [heads (filterv #(and (= :http/head (:http/effect %))
                                 (not= :start (:http/exchange %)))
                           (entries (:http w)))]
        (is (= 1 (count (filter #(= 200 (:http/status %)) heads))))
        (is (= 13 (count (filter #(= 409 (:http/status %)) heads)))))))

  (testing "full :pending-inputs pauses held HTTP loser via :wait so its HTTP 409 settlement is never lost"
    (let [w (make-world {:max-pending-inputs 1 :duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (grant-exchange! w :http-loser)
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-r9-full"))))
      (stream/append! (:ingress w) (invocation w root 4))
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :http-loser
                                    :event (invocation w root 9)})
      (driver/driver-step! drv)
      (is (= 1 (count (get-in @drv [:sessions s :pending-inputs]))))
      (is (empty? (filter #(= :pending-inputs-overflow (:kind %)) (driver/diagnostics drv s)))
          "HTTP input must wait in ingress instead of overflowing :pending-inputs")
      (is (= :ok (:status (driver/cancel-export-checked! drv s "c-r9-full"))))
      (is (= 4 (:model (driver/latest drv s))))
      (driver/driver-step! drv)
      (let [fx (filterv #(= :http-loser (:http/exchange %)) (entries (:http w)))]
        (is (= [:http/head :http/chunk :http/end] (mapv :http/effect fx)))
        (is (= 409 (:http/status (first fx))))
        (is (re-find #"count=4" (:http/body (second fx))))))))


;; -----------------------------------------------------------------------------
;; 14. R10 Regression Tests: B3 (:ready-queue / idle-parked), M2a (direct
;;     settlement mid-delivery termination), M2b (halt HTTP settlement)
;; -----------------------------------------------------------------------------

(defn- with-stale-ready-entry
  "Inject a genuine woken `:ready-queue` entry (produced via `engine/check-wait-set`
   on a rewound copy of `cont`) into `cont` while keeping its valid frontier cursor
   in `:wait-set`."
  [cont kind vm-in]
  (let [rewound (replace-input-cursor cont kind (lease/oldest-cursor vm-in))
        woken (if (= :result kind)
                (engine/check-wait-set (:vm rewound))
                (engine/check-wait-set rewound))
        rq (:ready-queue woken)]
    (if (= :result kind)
      (assoc-in cont [:vm :ready-queue] rq)
      (assoc cont :ready-queue rq))))


(deftest r10-b3-ready-queue-and-non-idle-continuations-rejected-across-all-four-modes
  (doseq [budget [10000 300]]
    (testing (str "stale :ready-queue wake rejected across all 4 modes (step-budget=" budget ")")
      (let [w (make-world (cond-> {} (some? budget) (assoc :step-budget budget)))
            drv (:driver w)
            s (:lineage w)
            root (:occurrence (driver/latest drv s))]
        ;; Advance once (+4) so vm-in has a consumed entry at position 0 (tail = 1)
        (stream/append! (:ingress w) (invocation w root 4))
        (dotimes [_ 5] (driver/driver-step! drv))
        (let [occ-4 (:occurrence (driver/latest drv s))]
          (is (= 4 (:model (driver/latest drv s))))
          (is (= 1 (count (consumptions w))))
          (is (= :ok (:status (driver/begin-export-checked! drv s "c-r10-rq"))))
          (driver/mark-remote! drv s "c-r10-rq")
          (let [sess (get-in @drv [:sessions s])
                vm-in (:vm-in sess)
                vm-out (:vm-out sess)
                sem (make-parked-ucf-machine :semantic vm-in vm-out 0)
                stk (make-parked-ucf-machine :stack vm-in vm-out 0)
                reg (make-parked-ucf-machine :register vm-in vm-out 0)
                awt (make-parked-await-result vm-in vm-out 0)
                cases [["occ-rq-sem" :machine (with-stale-ready-entry sem :machine vm-in)]
                       ["occ-rq-stk" :machine (with-stale-ready-entry stk :machine vm-in)]
                       ["occ-rq-reg" :machine (with-stale-ready-entry reg :machine vm-in)]
                       ["occ-rq-awt" :result (with-stale-ready-entry awt :result vm-in)]
                       ["occ-parked" :machine (assoc sem :parked {:p1 {:type :parked-continuation}})]
                       ["occ-dup-ws" :machine (update sem :wait-set #(into % %))]]]
            (doseq [[tok k v] cases]
              (driver/admit-successor! drv s (assoc {:successor-token tok :model 4
                                                     :custody-occurrence "c-r10-rq"
                                                     :custody-proof (grant-custody! w "c-r10-rq")}
                                                    k v)))
            (is (= {:occurrence occ-4 :model 4} (driver/latest drv s)))
            (is (= occ-4 (folded-head w)))
            (is (= :remote (get-in @drv [:sessions s :mode2-state])))
            (is (= 1 (count (consumptions w))))
            (is (= 6 (count (filter #(and (= :admit-successor-rejected (:kind %))
                                          (= :invalid-continuation (:reason %)))
                                    (driver/diagnostics drv s)))))
            ;; Genuine idle-parked continuation succeeds and advances cleanly 4 -> 11 in 1 emission
            (let [out-before (count (entries vm-out))]
              (driver/admit-successor! drv s {:successor-token "occ-r10-ok"
                                              :model 4
                                              :custody-occurrence "c-r10-rq"
                                              :custody-proof (grant-custody! w "c-r10-rq")
                                              :machine sem})
              (is (= {:occurrence "occ-r10-ok" :model 4} (driver/latest drv s)))
              (stream/append! (:ingress w) (invocation w "occ-r10-ok" 7))
              (dotimes [_ 5] (driver/driver-step! drv))
              (is (= 11 (:model (driver/latest drv s))))
              (is (= (:occurrence (driver/latest drv s)) (folded-head w)))
              (is (= 1 (- (count (entries vm-out)) out-before))
                  "single input must produce exactly one VM output emission"))))))))


(deftest r10-m2a-mid-delivery-terminal-suppresses-direct-settlement-paths
  (testing "cancel-export-checked! replay suppresses superseded exchange terminated during winner :http/head"
    (let [w (make-world {:duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))
          injected? (atom false)]
      (grant-exchange! w :ex-a)
      (grant-exchange! w :ex-b)
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-r10-cancel"))))
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :ex-a
                                    :event (invocation w root 4)})
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :ex-b
                                    :event (invocation w root 9)})
      (driver/driver-step! drv)
      (reset! (:block-http w)
              (fn [fx]
                (when (and (= :ex-a (:http/exchange fx))
                           (= :http/head (:http/effect fx))
                           (compare-and-set! injected? false true))
                  (stream/append! (:ingress w) {:kind :terminal :peer/id :web :exchange :ex-b}))
                false))
      (is (= :ok (:status (driver/cancel-export-checked! drv s "c-r10-cancel"))))
      (is (true? @injected?))
      (is (= 4 (:model (driver/latest drv s))))
      (is (= [:http/head :http/chunk :http/end]
             (mapv :http/effect (filter #(= :ex-a (:http/exchange %)) (entries (:http w))))))
      (is (empty? (filter #(= :ex-b (:http/exchange %)) (entries (:http w))))
          "superseded exchange terminated during winner write must emit zero HTTP effects")))

  (testing "replay after blocked :facts publication suppresses superseded exchange terminated during winner :http/head"
    (let [w (make-world {:duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))
          injected? (atom false)]
      (grant-exchange! w :ex-a)
      (grant-exchange! w :ex-b)
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-r10-facts"))))
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :ex-a
                                    :event (invocation w root 4)})
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :ex-b
                                    :event (invocation w root 9)})
      (driver/driver-step! drv)
      (reset! (:block-facts w) #(= :consumption (facts/fact-kind %)))
      (is (= :ok (:status (driver/cancel-export-checked! drv s "c-r10-facts"))))
      (reset! (:block-http w)
              (fn [fx]
                (when (and (= :ex-a (:http/exchange fx))
                           (= :http/head (:http/effect fx))
                           (compare-and-set! injected? false true))
                  (stream/append! (:ingress w) {:kind :terminal :peer/id :web :exchange :ex-b}))
                false))
      (reset! (:block-facts w) false)
      (driver/driver-step! drv)
      (is (true? @injected?))
      (is (= 4 (:model (driver/latest drv s))))
      (is (= [:http/head :http/chunk :http/end]
             (mapv :http/effect (filter #(= :ex-a (:http/exchange %)) (entries (:http w))))))
      (is (empty? (filter #(= :ex-b (:http/exchange %)) (entries (:http w))))
          "superseded exchange terminated during unblocked publish! must emit zero HTTP effects")))

  (testing "admit-successor! held-input disposal suppresses second exchange terminated during first exchange :http/head"
    (let [w (make-world {:duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))
          injected? (atom false)]
      (grant-exchange! w :ex-a)
      (grant-exchange! w :ex-b)
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-r10-admit"))))
      (driver/mark-remote! drv s "c-r10-admit")
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :ex-a
                                    :event (invocation w root 4)})
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :ex-b
                                    :event (invocation w root 9)})
      (driver/driver-step! drv)
      (reset! (:block-http w)
              (fn [fx]
                (when (and (= :ex-a (:http/exchange fx))
                           (= :http/head (:http/effect fx))
                           (compare-and-set! injected? false true))
                  (stream/append! (:ingress w) {:kind :terminal :peer/id :web :exchange :ex-b}))
                false))
      (let [sess (get-in @drv [:sessions s])
            machine (make-parked-ucf-machine :semantic (:vm-in sess) (:vm-out sess) 10)]
        (driver/admit-successor! drv s {:successor-token "occ-r10-admit"
                                        :model 10
                                        :custody-occurrence "c-r10-admit"
                                        :custody-proof (grant-custody! w "c-r10-admit")
                                        :machine machine}))
      (is (true? @injected?))
      (is (= [:http/head :http/chunk :http/end]
             (mapv :http/effect (filter #(= :ex-a (:http/exchange %)) (entries (:http w))))))
      (is (empty? (filter #(= :ex-b (:http/exchange %)) (entries (:http w))))
          "disposed held exchange terminated mid-admit must emit zero HTTP effects"))))


(deftest r10-m2b-halt-preserves-outstanding-http-settlements
  (let [one-shot-program (await/go*
                           '[(let [input (await/cursor in)]
                               (await/>! out 0)
                               (let [req (await/<! input)
                                     delta (get (get (get req :dao.star/input) :arguments) :delta 1)]
                                 (await/>! out delta)))]
                           {})]
    (doseq [max-pi [1 2]
            block-http? [false true]]
      (testing (str "one-shot halt settles both winner (200) and second exchange (409) [max-pending-inputs="
                    max-pi ", block-http?=" block-http? "]")
        (let [w (make-world {:program one-shot-program
                             :max-pending-inputs max-pi
                             :duration-ms 200})
              drv (:driver w)
              s (:lineage w)
              root (:occurrence (driver/latest drv s))]
          (grant-exchange! w :req-1)
          (grant-exchange! w :req-2)
          (is (= :ok (:status (driver/begin-export-checked! drv s "c-r10-halt"))))
          (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :req-1
                                        :event (invocation w root 7)})
          (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :req-2
                                        :event (invocation w root 9)})
          (driver/driver-step! drv)
          (when block-http? (reset! (:block-http w) true))
          (is (= :ok (:status (driver/cancel-export-checked! drv s "c-r10-halt"))))
          (is (true? (get-in @drv [:sessions s :halted?])))
          (is (some #(= :halted (:dao.star/ended %)) (entries (:facts w))))
          (when block-http? (reset! (:block-http w) false))
          (dotimes [_ 4] (driver/driver-step! drv))
          (let [fx1 (filterv #(= :req-1 (:http/exchange %)) (entries (:http w)))
                fx2 (filterv #(= :req-2 (:http/exchange %)) (entries (:http w)))]
            (is (= [:http/head :http/end] (mapv :http/effect fx1))
                "winner must receive complete halted HTTP 200 framing")
            (is (= 200 (:http/status (first fx1))))
            (is (= [:http/head :http/end] (mapv :http/effect fx2))
                "second live exchange must receive complete halted HTTP 409 framing")
            (is (= 409 (:http/status (first fx2))))))))))


;; -----------------------------------------------------------------------------
;; 15. R11 Regression Tests: B3 (control/k/ready-queue), M2a (mid-delivery
;;     patch!/deliver-stream-peers! gap/terminal), M2b (real grantor halt drain
;;     & halted subscriptions), Admission Containment (consume! & step-budget)
;; -----------------------------------------------------------------------------

(deftest r11-b3-forged-control-k-and-non-vector-ready-queue-rejected
  (let [w (make-world)
        drv (:driver w)
        s (:lineage w)
        root (:occurrence (driver/latest drv s))]
    (is (= :ok (:status (driver/begin-export-checked! drv s "c-r11-b3"))))
    (driver/mark-remote! drv s "c-r11-b3")
    (let [sess (get-in @drv [:sessions s])
          vm-in (:vm-in sess)
          vm-out (:vm-out sess)
          sem (make-parked-ucf-machine :semantic vm-in vm-out 10)
          stk (make-parked-ucf-machine :stack vm-in vm-out 10)
          reg (make-parked-ucf-machine :register vm-in vm-out 10)
          awt (make-parked-await-result vm-in vm-out 10)
          cases [["occ-sem-ctrl" :machine (assoc sem :control {:type :literal :value 1})]
                 ["occ-sem-k" :machine (assoc sem :k [{:type :return}])]
                 ["occ-stk-ctrl" :machine (assoc stk :control 0)]
                 ["occ-stk-k" :machine (assoc stk :k [{:type :return}])]
                 ["occ-reg-ctrl" :machine (assoc reg :control 0)]
                 ["occ-reg-k" :machine (assoc reg :k [{:type :return}])]
                 ["occ-awt-ctrl" :result (assoc-in awt [:vm :control] {:type :literal :value 1})]
                 ["occ-awt-k" :result (assoc-in awt [:vm :k] {:type :eval-operator})]
                 ["occ-sem-rq-map" :machine (assoc sem :ready-queue {})]
                 ["occ-awt-rq-list" :result (assoc-in awt [:vm :ready-queue] '())]]]
      (doseq [[tok k v] cases]
        (driver/admit-successor! drv s (assoc {:successor-token tok :model 10
                                               :custody-occurrence "c-r11-b3"
                                               :custody-proof (grant-custody! w "c-r11-b3")}
                                              k v)))
      (is (= {:occurrence root :model 0} (driver/latest drv s)))
      (is (= root (folded-head w)))
      (is (= :remote (get-in @drv [:sessions s :mode2-state])))
      (is (empty? (consumptions w)))
      (is (= (count cases)
             (count (filter #(and (= :admit-successor-rejected (:kind %))
                                  (= :invalid-continuation (:reason %)))
                            (driver/diagnostics drv s))))))))


(deftest r11-m2a-mid-delivery-terminal-and-gap-suppress-patch-and-renew
  (testing "mid-delivery :terminal during first subscription patch suppresses second subscription"
    (let [w (make-world {:duration-ms 200})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))
          first-sub (atom nil)]
      (grant-exchange! w :sub-a)
      (grant-exchange! w :sub-b)
      (stream/append! (:ingress w) {:kind :subscribe :peer/id :web :exchange :sub-a})
      (stream/append! (:ingress w) {:kind :subscribe :peer/id :web :exchange :sub-b})
      (driver/driver-step! drv)
      (is (= 1 (count (filter #(and (= :sub-a (:http/exchange %)) (= :http/chunk (:http/effect %))) (entries (:http w))))))
      (is (= 1 (count (filter #(and (= :sub-b (:http/exchange %)) (= :http/chunk (:http/effect %))) (entries (:http w))))))
      ;; During patch! of the first subscription on count=5, inject :terminal for the other subscription
      (reset! (:block-http w)
              (fn [fx]
                (when (and (= :http/chunk (:http/effect fx))
                           (re-find #"count=5" (:http/body fx))
                           (compare-and-set! first-sub nil (:http/exchange fx)))
                  (let [other (if (= :sub-a (:http/exchange fx)) :sub-b :sub-a)]
                    (stream/append! (:ingress w) {:kind :terminal :peer/id :web :exchange other})))
                false))
      (stream/append! (:ingress w) (invocation w root 5))
      (driver/driver-step! drv)
      (let [winner @first-sub
            loser (if (= :sub-a winner) :sub-b :sub-a)]
        (is (some? winner))
        (is (= 1 (count (filter #(and (= winner (:http/exchange %))
                                      (= :http/chunk (:http/effect %))
                                      (re-find #"count=5" (:http/body %)))
                                (entries (:http w))))))
        (is (empty? (filter #(and (= loser (:http/exchange %))
                                  (= :http/chunk (:http/effect %))
                                  (re-find #"count=5" (:http/body %)))
                            (entries (:http w))))
            "subscription terminated during sibling patch! must emit zero chunks"))))

  (testing "mid-delivery ingress gap during stream-peer append suppresses patch! and holder/renew!"
    (let [w (make-world {:duration-ms 200 :session-capacity 2})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))
          injected? (atom false)]
      (grant-exchange! w :sub-gap-mid)
      (stream/append! (:ingress w) {:kind :subscribe :peer/id :web :exchange :sub-gap-mid})
      (driver/driver-step! drv)
      (is (= 1 (count (filter #(and (= :sub-gap-mid (:http/exchange %)) (= :http/chunk (:http/effect %)))
                              (entries (:http w))))))
      ;; Overflow capacity-2 ingress while deliver-stream-peers! appends to :gpu
      (reset! (:block-gpu w)
              (fn [v]
                (when (and (= 5 (:count v)) (compare-and-set! injected? false true))
                  (dotimes [i 5]
                    (stream/append! (:ingress w) {:kind :stale :peer/id :web :exchange (keyword (str "gap-" i))})))
                false))
      (stream/append! (:ingress w) (invocation w root 5))
      (driver/driver-step! drv)
      (is (true? @injected?))
      (is (true? (:gapped? @(driver/lineage-agent drv s)))
          "ingress gap detected after stream-peer append must fence lineage agent")
      (is (empty? (filter #(and (= :sub-gap-mid (:http/exchange %))
                                (= :http/chunk (:http/effect %))
                                (re-find #"count=5" (:http/body %)))
                          (entries (:http w))))
          "patch! must not emit to subscriptions after mid-delivery ingress gap"))))


(deftest r11-m2b-real-grantor-halt-drain-and-halted-subscriptions
  (let [one-shot-program (await/go*
                           '[(let [input (await/cursor in)]
                               (await/>! out 0)
                               (let [req (await/<! input)
                                     delta (get (get (get req :dao.star/input) :arguments) :delta 1)]
                                 (await/>! out delta)))]
                           {})]
    (doseq [max-pi [1 2]
            block-http? [false true]]
      (testing (str "real grantor defers retire! until queued/ingress HTTP + staged subscription settle [max-pi="
                    max-pi ", block-http?=" block-http? "]")
        (let [begin (ring-stream)
              raw-http (ring-stream)
              block-http (atom false)
              lineage-lease (ring-stream)
              exchange-lease (ring-stream)
              drv-tick (ring-stream)
              ll-tick (ring-stream)
              raw-facts (:dao.stream/handle (log/create! {:dao.stream/type log/transport-type}))
              units {:ms 1}
              dur {:ms 200}
              cadence {:ms 10}
              interval (dl/renewal-interval units dur {:ms 60} cadence)
              decl (lease/facts-declaration)
              drv (driver/make-driver
                    {:facts raw-facts
                     :facts-declaration decl
                     :egress (gated-writer raw-http block-http)
                     :begin begin
                     :begin-fn (constantly "Begin")
                     :subscribe-expired-fn (constantly "event: expired\ndata: gone\n\n")
                     :program one-shot-program
                     :step-budget 10000
                     :snapshot-fn valid-snapshot
                     :peers [{:peer/id :web
                              :transport :http
                              :egress (gated-writer raw-http block-http)
                              :project-fn (fn [snap] (str "occ=" (:dao.star/occurrence snap)))}]
                     :lineage-lease lineage-lease
                     :exchange-lease exchange-lease
                     :tick drv-tick
                     :lineage-renewal-interval interval
                     :exchange-renewal-interval interval
                     :units units
                     :max-pending-inputs max-pi
                     :session-capacity 64
                     :lease-capacity 64})
              ll (grantor/make-lineage-lease
                   {:facts raw-facts
                    :lease-medium lineage-lease
                    :tick ll-tick
                    :retire! #(driver/retire! drv %)
                    :units units
                    :duration dur
                    :cadence cadence
                    :tolerance {:ms 0}
                    :facts-declaration decl})
              now (atom 1)
              step-all! (fn []
                          (let [t (swap! now + 10)]
                            (stream/append! drv-tick (dl/tick {:ms t}))
                            (stream/append! ll-tick (dl/tick {:ms t}))
                            (grantor/lineage-lease-step! ll)
                            (driver/driver-step! drv)
                            (grantor/lineage-lease-step! ll)))]
          (stream/append! begin {:kind :begin :exchange :start})
          (step-all!)
          (step-all!)
          (let [s (first (driver/sessions drv))
                root (:occurrence (driver/latest drv s))
                ing (driver/session-medium drv s)
                inv (fn [occ d]
                      (:input (ui/invocation {:dao.star/lineage s
                                              :dao.star/occurrence occ
                                              :dao.star/input {:action/id :counter/add
                                                               :node-id :counter
                                                               :event/kind :activate
                                                               :arguments {:delta d}}})))]
            (is (some? s))
            (doseq [x [:req-1 :req-2 :sub-1]]
              (stream/append! exchange-lease
                              (dl/grant x {:http/exchange x} :egress {:ms 500}
                                        {:dao.lease/max {:ms 2000}})))
            (is (= :ok (:status (driver/begin-export-checked! drv s "c-r11-halt"))))
            (stream/append! ing {:kind :input :peer/id :web :exchange :req-1 :event (inv root 7)})
            (stream/append! ing {:kind :input :peer/id :web :exchange :req-2 :event (inv root 9)})
            (stream/append! ing {:kind :subscribe :peer/id :web :exchange :sub-1})
            (step-all!)
            (when block-http? (reset! block-http true))
            (is (= :ok (:status (driver/cancel-export-checked! drv s "c-r11-halt"))))
            ;; Even with real grantor stepping while HTTP is blocked, session MUST NOT retire prematurely
            (step-all!)
            (when block-http?
              (is (contains? (driver/sessions drv) s)
                  "real grantor must not retire halted session while HTTP egress is still blocked")
              (reset! block-http false))
            (dotimes [_ 5] (step-all!))
            (is (not (contains? (driver/sessions drv) s))
                "real grantor must retire halted session once all HTTP settlements drain")
            (let [fx1 (filterv #(= :req-1 (:http/exchange %)) (entries raw-http))
                  fx2 (filterv #(= :req-2 (:http/exchange %)) (entries raw-http))
                  fxs (filterv #(= :sub-1 (:http/exchange %)) (entries raw-http))]
              (is (= [:http/head :http/end] (mapv :http/effect fx1)))
              (is (= 200 (:http/status (first fx1))))
              (is (= [:http/head :http/end] (mapv :http/effect fx2)))
              (is (= 409 (:http/status (first fx2))))
              (is (= (if (= 1 max-pi)
                       [:http/head :http/chunk :http/end]
                       [:http/head :http/chunk :http/chunk :http/end])
                     (mapv :http/effect fxs))
                  "subscription must receive valid SSE framing ending with expired chunk + :http/end")
              (is (= 200 (:http/status (first fxs))))
              (is (= "event: expired\ndata: gone\n\n" (:http/body (nth fxs (- (count fxs) 2))))))))))))


(deftest r11-admission-containment-consume-exception-and-mandatory-step-budget
  (testing "admit-successor! rejects hand-back with :missing-step-budget when :step-budget is omitted"
    (let [w (make-world {:step-budget :none})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (is (= :ok (:status (driver/begin-export-checked! drv s "c-r11-nobudget"))))
      (driver/mark-remote! drv s "c-r11-nobudget")
      (let [sess (get-in @drv [:sessions s])
            machine (make-parked-ucf-machine :semantic (:vm-in sess) (:vm-out sess) 10)]
        (driver/admit-successor! drv s {:successor-token "occ-nobudget"
                                        :model 10
                                        :custody-occurrence "c-r11-nobudget"
                                        :custody-proof (grant-custody! w "c-r11-nobudget")
                                        :machine machine}))
      (is (= {:occurrence root :model 0} (driver/latest drv s)))
      (is (= root (folded-head w)))
      (is (= :remote (get-in @drv [:sessions s :mode2-state])))
      (is (empty? (consumptions w)))
      (is (some #(and (= :admit-successor-rejected (:kind %))
                      (= :missing-step-budget (:reason %)))
                (driver/diagnostics drv s)))))

  (testing "exception in consume! fails closed for throwing lineage without starving innocent sibling lineage"
    (let [boom-program (await/go*
                         '[(let [input (await/cursor in)]
                             (await/>! out 0)
                             (do (def step
                                   (fn [n]
                                     (let [request (await/<! input)
                                           delta (get (get (get request :dao.star/input) :arguments) :delta 1)]
                                       (if (= delta 999)
                                         (/ 1 0)
                                         (let [total (+ n delta)]
                                           (await/>! out total)
                                           (step total))))))
                                 (step 0)))]
                         {})
          w (make-world {:program boom-program :duration-ms 200})
          drv (:driver w)
          s1 (:lineage w)
          root1 (:occurrence (driver/latest drv s1))
          ;; Start a second innocent lineage s2 on the same driver
          _ (stream/append! (:begin w) {:kind :begin :exchange :start-2})
          _ (driver/driver-step! drv)
          s2 (first (remove #{s1} (driver/sessions drv)))
          _ (stream/append! (:lineage-lease w) (dl/grant :lineage2 {:dao.star/lineage s2} {:dao.star/lineage s2} {:ms 200}))
          _ (driver/driver-step! drv)
          root2 (:occurrence (driver/latest drv s2))
          ing2 (driver/session-medium drv s2)
          inv2 (:input (ui/invocation {:dao.star/lineage s2
                                       :dao.star/occurrence root2
                                       :dao.star/input {:action/id :counter/add
                                                        :node-id :counter
                                                        :event/kind :activate
                                                        :arguments {:delta 5}}}))]
      (is (some? s2))
      (stream/append! (:ingress w) (invocation w root1 999))
      (stream/append! ing2 inv2)
      ;; Single driver-step! must contain s1's exception and still advance s2
      (driver/driver-step! drv)
      (is (true? (get-in @drv [:sessions s1 :halted?])))
      (is (some #(= (facts/ended s1 :vm-failed) %) (entries (:facts w)))
          "failing lineage must append authoritative (facts/ended s :vm-failed)")
      (is (some #(= :vm-failed (:kind %)) (driver/diagnostics drv s1)))
      (is (= 5 (:model (driver/latest drv s2)))
          "innocent sibling lineage must not be starved by s1's exception"))))


;; -----------------------------------------------------------------------------
;; 16. R12 Regression Tests: B3 (malformed :installs/:parked), M2a (multi-peer
;;     mid-delivery gap), M2b (3-sub saturated halt drain), Admission
;;     Containment (projection exceptions preserve healthy VM lineage)
;; -----------------------------------------------------------------------------

(deftest r12-b3-malformed-non-collection-installs-and-parked-rejected-without-throwing
  (let [w (make-world)
        drv (:driver w)
        s (:lineage w)
        root (:occurrence (driver/latest drv s))]
    (is (= :ok (:status (driver/begin-export-checked! drv s "c-r12-b3"))))
    (driver/mark-remote! drv s "c-r12-b3")
    (let [sess (get-in @drv [:sessions s])
          sem (make-parked-ucf-machine :semantic (:vm-in sess) (:vm-out sess) 10)
          awt (make-parked-await-result (:vm-in sess) (:vm-out sess) 10)
          cases [["occ-sem-ins" :machine (assoc sem :installs 1)]
                 ["occ-sem-pk" :machine (assoc sem :parked 1)]
                 ["occ-awt-ins" :result (assoc-in awt [:vm :installs] 1)]
                 ["occ-awt-pk" :result (assoc-in awt [:vm :parked] 1)]]]
      (doseq [[tok k v] cases]
        (driver/admit-successor! drv s (assoc {:successor-token tok :model 10
                                               :custody-occurrence "c-r12-b3"
                                               :custody-proof (grant-custody! w "c-r12-b3")}
                                              k v)))
      (is (= {:occurrence root :model 0} (driver/latest drv s)))
      (is (= root (folded-head w)))
      (is (= :remote (get-in @drv [:sessions s :mode2-state])))
      (is (empty? (consumptions w)))
      (is (= (count cases)
             (count (filter #(and (= :admit-successor-rejected (:kind %))
                                  (= :invalid-continuation (:reason %)))
                            (driver/diagnostics drv s))))))))


(deftest r12-m2a-mid-delivery-gap-between-multiple-stream-peers-suppresses-second-peer
  (let [begin (ring-stream)
        raw-gpu1 (ring-stream)
        raw-gpu2 (ring-stream)
        block-gpu1 (atom false)
        raw-http (ring-stream)
        lineage-lease (ring-stream)
        exchange-lease (ring-stream)
        tick (ring-stream)
        raw-facts (:dao.stream/handle (log/create! {:dao.stream/type log/transport-type}))
        interval (dl/renewal-interval {:ms 1} {:ms 200} {:ms 60} {:ms 20})
        drv (driver/make-driver
              {:facts raw-facts
               :facts-declaration (lease/facts-declaration)
               :egress raw-http
               :begin begin
               :begin-fn (constantly "Begin")
               :program canonical-counter-program
               :step-budget 10000
               :snapshot-fn valid-snapshot
               :peers [{:peer/id :gpu-1
                        :egress (gated-writer raw-gpu1 block-gpu1)
                        :project-fn (fn [snap] {:count (get-in snap [:dao.gui/state :count])})}
                       {:peer/id :gpu-2
                        :egress raw-gpu2
                        :project-fn (fn [snap] {:count (get-in snap [:dao.gui/state :count])})}]
               :lineage-lease lineage-lease
               :exchange-lease exchange-lease
               :tick tick
               :lineage-renewal-interval interval
               :exchange-renewal-interval interval
               :units {:ms 1}
               :session-capacity 2
               :lease-capacity 64})]
    (stream/append! tick (dl/tick {:ms 1}))
    (stream/append! begin {:kind :begin :exchange :start})
    (driver/driver-step! drv)
    (let [s (first (driver/sessions drv))
          subj {:dao.star/lineage s}
          ing (driver/session-medium drv s)
          injected? (atom false)]
      (stream/append! lineage-lease (dl/grant :lineage subj subj {:ms 200}))
      (driver/driver-step! drv)
      (let [root (:occurrence (driver/latest drv s))
            inv (:input (ui/invocation {:dao.star/lineage s
                                        :dao.star/occurrence root
                                        :dao.star/input {:action/id :counter/add
                                                         :node-id :counter
                                                         :event/kind :activate
                                                         :arguments {:delta 5}}}))]
        (reset! block-gpu1
                (fn [v]
                  (when (and (= 5 (:count v)) (compare-and-set! injected? false true))
                    (dotimes [i 5]
                      (stream/append! ing {:kind :stale :peer/id :gpu-1 :exchange (keyword (str "gap-" i))})))
                  false))
        (stream/append! ing inv)
        (driver/driver-step! drv)
        (is (true? @injected?))
        (is (true? (:gapped? @(driver/lineage-agent drv s))))
        (is (= [{:count 5}] (entries raw-gpu1)))
        (is (empty? (entries raw-gpu2))
            "second stream peer must receive zero updates after mid-delivery ingress gap")))))


(deftest r12-m2b-saturated-halt-drain-settles-all-three-open-subscriptions
  (let [one-shot-program (await/go*
                           '[(let [input (await/cursor in)]
                               (await/>! out 0)
                               (let [req (await/<! input)
                                     delta (get (get (get req :dao.star/input) :arguments) :delta 1)]
                                 (await/>! out delta)))]
                           {})
        begin (ring-stream)
        raw-http (ring-stream)
        block-http (atom false)
        lineage-lease (ring-stream)
        exchange-lease (ring-stream)
        drv-tick (ring-stream)
        ll-tick (ring-stream)
        raw-facts (:dao.stream/handle (log/create! {:dao.stream/type log/transport-type}))
        units {:ms 1}
        dur {:ms 200}
        cadence {:ms 10}
        interval (dl/renewal-interval units dur {:ms 60} cadence)
        decl (lease/facts-declaration)
        drv (driver/make-driver
              {:facts raw-facts
               :facts-declaration decl
               :egress (gated-writer raw-http block-http)
               :begin begin
               :begin-fn (constantly "Begin")
               :subscribe-expired-fn (constantly "event: expired\ndata: gone\n\n")
               :program one-shot-program
               :step-budget 10000
               :snapshot-fn valid-snapshot
               :peers [{:peer/id :web
                        :transport :http
                        :egress (gated-writer raw-http block-http)
                        :project-fn (fn [snap] (str "occ=" (:dao.star/occurrence snap)))}]
               :lineage-lease lineage-lease
               :exchange-lease exchange-lease
               :tick drv-tick
               :lineage-renewal-interval interval
               :exchange-renewal-interval interval
               :units units
               :max-pending-exchanges 1
               :max-pending-inputs 1
               :session-capacity 64
               :lease-capacity 64})
        ll (grantor/make-lineage-lease
             {:facts raw-facts
              :lease-medium lineage-lease
              :tick ll-tick
              :retire! #(driver/retire! drv %)
              :units units
              :duration dur
              :cadence cadence
              :tolerance {:ms 0}
              :facts-declaration decl})
        now (atom 1)
        step-all! (fn []
                    (let [t (swap! now + 10)]
                      (stream/append! drv-tick (dl/tick {:ms t}))
                      (stream/append! ll-tick (dl/tick {:ms t}))
                      (grantor/lineage-lease-step! ll)
                      (driver/driver-step! drv)
                      (grantor/lineage-lease-step! ll)))]
    (stream/append! begin {:kind :begin :exchange :start})
    (step-all!)
    (step-all!)
    (let [s (first (driver/sessions drv))
          root (:occurrence (driver/latest drv s))
          ing (driver/session-medium drv s)
          inv (:input (ui/invocation {:dao.star/lineage s
                                      :dao.star/occurrence root
                                      :dao.star/input {:action/id :counter/add
                                                       :node-id :counter
                                                       :event/kind :activate
                                                       :arguments {:delta 7}}}))]
      (doseq [x [:sub-a :sub-b :sub-c]]
        (stream/append! exchange-lease
                        (dl/grant x {:http/exchange x} :egress {:ms 500}
                                  {:dao.lease/max {:ms 2000}}))
        (stream/append! ing {:kind :subscribe :peer/id :web :exchange x}))
      (step-all!)
      (step-all!)
      ;; Block HTTP and halt through a GPU/non-HTTP input
      (reset! block-http true)
      (stream/append! ing inv)
      (step-all!)
      (is (true? (get-in @drv [:sessions s :halted?])))
      (is (contains? (driver/sessions drv) s)
          "real grantor must not retire while 3 subscriptions are still draining")
      (reset! block-http false)
      (dotimes [_ 8] (step-all!))
      (is (not (contains? (driver/sessions drv) s))
          "real grantor must retire once all 3 subscriptions drain")
      (doseq [x [:sub-a :sub-b :sub-c]]
        (let [fxs (filterv #(= x (:http/exchange %)) (entries raw-http))]
          (is (= [:http/head :http/chunk :http/chunk :http/end] (mapv :http/effect fxs))
              (str "subscription " x " must receive full expired SSE closing sequence"))
          (is (= "event: expired\ndata: gone\n\n" (:http/body (nth fxs 2)))))))))


(deftest r12-admission-containment-projection-failure-preserves-healthy-vm-lineage
  (testing "throwing :snapshot-fn records diagnostic without terminating healthy VM lineage"
    (let [fail? (atom true)
          w (make-world {:snapshot-fn (fn [lineage occ n]
                                        (if (and @fail? (= 5 n))
                                          (throw (ex-info "snapshot boom" {}))
                                          (valid-snapshot lineage occ n)))})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (stream/append! (:ingress w) (invocation w root 5))
      (driver/driver-step! drv)
      (let [occ-5 (:occurrence (driver/latest drv s))]
        (is (= 5 (:model (driver/latest drv s))))
        (is (= occ-5 (folded-head w)))
        (is (not (get-in @drv [:sessions s :halted?]))
            "snapshot callback exception must not halt healthy VM lineage")
        (is (not-any? #(= :vm-failed (:dao.star/ended %)) (entries (:facts w))))
        (is (some #(and (= :snapshot-rejected (:kind %))
                        (= :snapshot-fn-failed (get-in % [:diagnostics 0 :reason])))
                  (driver/diagnostics drv s)))
        (reset! fail? false)
        (stream/append! (:ingress w) (invocation w occ-5 2))
        (driver/driver-step! drv)
        (is (= 7 (:model (driver/latest drv s))))
        (is (= 7 (:count (last (entries (:gpu w)))))))))

  (testing "throwing peer :project-fn marks :peer-resync without terminating healthy VM lineage"
    (let [fail? (atom true)
          begin (ring-stream)
          raw-gpu (ring-stream)
          raw-http (ring-stream)
          lineage-lease (ring-stream)
          exchange-lease (ring-stream)
          tick (ring-stream)
          raw-facts (:dao.stream/handle (log/create! {:dao.stream/type log/transport-type}))
          interval (dl/renewal-interval {:ms 1} {:ms 200} {:ms 60} {:ms 20})
          drv (driver/make-driver
                {:facts raw-facts
                 :facts-declaration (lease/facts-declaration)
                 :egress raw-http
                 :begin begin
                 :begin-fn (constantly "Begin")
                 :program canonical-counter-program
                 :step-budget 10000
                 :snapshot-fn valid-snapshot
                 :peers [{:peer/id :gpu
                          :egress raw-gpu
                          :project-fn (fn [snap]
                                        (let [c (get-in snap [:dao.gui/state :count])]
                                          (if (and @fail? (= 5 c))
                                            (throw (ex-info "gpu project boom" {}))
                                            {:count c})))}]
                 :lineage-lease lineage-lease
                 :exchange-lease exchange-lease
                 :tick tick
                 :lineage-renewal-interval interval
                 :exchange-renewal-interval interval
                 :units {:ms 1}
                 :session-capacity 64
                 :lease-capacity 64})]
      (stream/append! tick (dl/tick {:ms 1}))
      (stream/append! begin {:kind :begin :exchange :start})
      (driver/driver-step! drv)
      (let [s (first (driver/sessions drv))
            subj {:dao.star/lineage s}
            ing (driver/session-medium drv s)]
        (stream/append! lineage-lease (dl/grant :lineage subj subj {:ms 200}))
        (driver/driver-step! drv)
        (let [root (:occurrence (driver/latest drv s))
              inv (fn [occ d]
                    (:input (ui/invocation {:dao.star/lineage s
                                            :dao.star/occurrence occ
                                            :dao.star/input {:action/id :counter/add
                                                             :node-id :counter
                                                             :event/kind :activate
                                                             :arguments {:delta d}}})))]
          (stream/append! ing (inv root 5))
          (driver/driver-step! drv)
          (let [occ-5 (:occurrence (driver/latest drv s))]
            (is (= 5 (:model (driver/latest drv s))))
            (is (not (get-in @drv [:sessions s :halted?]))
                "peer :project-fn exception must not halt healthy VM lineage")
            (is (not-any? #(= :vm-failed (:dao.star/ended %)) (entries raw-facts)))
            (is (contains? (get-in @drv [:sessions s :peer-resync]) :gpu))
            (is (some #(and (= :peer-projection-failed (:kind %)) (= :gpu (:peer/id %)))
                      (driver/diagnostics drv s)))
            (reset! fail? false)
            (driver/driver-step! drv)
            (is (empty? (get-in @drv [:sessions s :peer-resync])))
            (is (= [{:count 5}] (entries raw-gpu)))
            (stream/append! ing (inv occ-5 2))
            (driver/driver-step! drv)
            (is (= 7 (:model (driver/latest drv s))))
            (is (= {:count 7} (last (entries raw-gpu))))))))))


;; -----------------------------------------------------------------------------
;; 17. R13 Regression Tests: M2b (halted subscription exchange key, terminal
;;     cancellation & FIFO ordering at min capacity 3), Admission Containment
;;     (stale stream-peer, HTTP :project-fn, and :subscribe-expired-fn throws)
;; -----------------------------------------------------------------------------

(deftest r13-m2b-halted-subscription-preserves-exchange-key-ordering-and-min-capacity
  (let [one-shot-program (await/go*
                           '[(let [input (await/cursor in)]
                               (await/>! out 0)
                               (let [req (await/<! input)
                                     delta (get (get (get req :dao.star/input) :arguments) :delta 1)]
                                 (await/>! out delta)))]
                           {})]
    (testing "terminated subscription emits zero expired chunk or :http/end on halt"
      (let [w (make-world {:program one-shot-program
                           :subscribe-expired-fn (constantly "event: expired\ndata: gone\n\n")
                           :duration-ms 200})
            drv (:driver w)
            s (:lineage w)
            root (:occurrence (driver/latest drv s))]
        (grant-exchange! w :sub-term)
        (reset! (:block-http w) true)
        (stream/append! (:ingress w) {:kind :subscribe :peer/id :web :exchange :sub-term})
        (driver/driver-step! drv)
        ;; Enqueue :terminal right before halting input, then unblock HTTP
        (stream/append! (:ingress w) {:kind :terminal :peer/id :web :exchange :sub-term})
        (stream/append! (:ingress w) (invocation w root 7))
        (reset! (:block-http w) false)
        (dotimes [_ 4] (driver/driver-step! drv))
        (is (true? (get-in @drv [:sessions s :halted?])))
        (is (empty? (filter #(= :sub-term (:http/exchange %)) (entries (:http w))))
            "terminated subscription must emit zero effects across halt")))

    (testing "blocked initial :http/head + halt at min max-pending-egress=3 preserves strict FIFO and :http/end"
      (let [w (make-world {:program one-shot-program
                           :subscribe-expired-fn (constantly "event: expired\ndata: gone\n\n")
                           :max-pending-egress 3
                           :duration-ms 200})
            drv (:driver w)
            s (:lineage w)
            root (:occurrence (driver/latest drv s))]
        (grant-exchange! w :sub-ord)
        (reset! (:block-http w) true)
        (stream/append! (:ingress w) {:kind :subscribe :peer/id :web :exchange :sub-ord})
        (driver/driver-step! drv)
        (is (empty? (filter #(= :sub-ord (:http/exchange %)) (entries (:http w)))))
        ;; Unblock HTTP when halt fact appends (reproducing Codex R12 wire-order race)
        (reset! (:block-facts w)
                (fn [fact]
                  (when (= :halted (:dao.star/ended fact))
                    (reset! (:block-http w) false))
                  false))
        (stream/append! (:ingress w) (invocation w root 7))
        (dotimes [_ 4] (driver/driver-step! drv))
        (is (true? (get-in @drv [:sessions s :halted?])))
        (let [fxs (filterv #(= :sub-ord (:http/exchange %)) (entries (:http w)))]
          (is (= [:http/head :http/chunk :http/end] (mapv :http/effect fxs))
              "must preserve strict FIFO [:http/head :http/chunk :http/end] without losing :http/end at capacity 3")
          (is (= 200 (:http/status (first fxs))))
          (is (= "event: expired\ndata: gone\n\n" (:http/body (second fxs)))))))))


(deftest r13-admission-containment-stale-stream-peer-and-http-projection-exceptions
  (testing "stale stream-peer invocation while :project-fn throws is contained and resyncs on recovery"
    (let [fail-gpu? (atom true)
          begin (ring-stream)
          raw-gpu (ring-stream)
          raw-http (ring-stream)
          lineage-lease (ring-stream)
          exchange-lease (ring-stream)
          tick (ring-stream)
          raw-facts (:dao.stream/handle (log/create! {:dao.stream/type log/transport-type}))
          interval (dl/renewal-interval {:ms 1} {:ms 200} {:ms 60} {:ms 20})
          drv (driver/make-driver
                {:facts raw-facts
                 :facts-declaration (lease/facts-declaration)
                 :egress raw-http
                 :begin begin
                 :begin-fn (constantly "Begin")
                 :program canonical-counter-program
                 :step-budget 10000
                 :snapshot-fn valid-snapshot
                 :peers [{:peer/id :gpu
                          :egress raw-gpu
                          :project-fn (fn [snap]
                                        (let [c (get-in snap [:dao.gui/state :count])]
                                          (if (and @fail-gpu? (= 5 c))
                                            (throw (ex-info "gpu stale boom" {}))
                                            {:count c})))}
                         {:peer/id :web
                          :transport :http
                          :egress raw-http
                          :project-fn (fn [snap] (str "count=" (get-in snap [:dao.gui/state :count])))}]
                 :lineage-lease lineage-lease
                 :exchange-lease exchange-lease
                 :tick tick
                 :lineage-renewal-interval interval
                 :exchange-renewal-interval interval
                 :units {:ms 1}
                 :session-capacity 64
                 :lease-capacity 64})]
      (stream/append! tick (dl/tick {:ms 1}))
      (stream/append! begin {:kind :begin :exchange :start})
      (driver/driver-step! drv)
      (let [s (first (driver/sessions drv))
            subj {:dao.star/lineage s}
            ing (driver/session-medium drv s)]
        (stream/append! lineage-lease (dl/grant :lineage subj subj {:ms 200}))
        (driver/driver-step! drv)
        (let [root (:occurrence (driver/latest drv s))
              inv (fn [occ d]
                    (:input (ui/invocation {:dao.star/lineage s
                                            :dao.star/occurrence occ
                                            :dao.star/input {:action/id :counter/add
                                                             :node-id :counter
                                                             :event/kind :activate
                                                             :arguments {:delta d}}})))]
          (stream/append! exchange-lease
                          (dl/grant :req-http {:http/exchange :req-http} :egress {:ms 500}
                                    {:dao.lease/max {:ms 2000}}))
          (stream/append! ing {:kind :input :peer/id :web :exchange :req-http :event (inv root 5)})
          (driver/driver-step! drv)
          (is (= 5 (:model (driver/latest drv s))))
          ;; Now submit stale GPU invocation while GPU :project-fn still throws
          (stream/append! ing {:kind :input :peer/id :gpu :event (inv root 1)})
          (driver/driver-step! drv)
          (is (not (get-in @drv [:sessions s :halted?])))
          (is (contains? (get-in @drv [:sessions s :peer-resync]) :gpu))
          (is (>= (count (filter #(and (= :peer-projection-failed (:kind %)) (= :gpu (:peer/id %)))
                                 (driver/diagnostics drv s)))
                  2))
          ;; Recover GPU projector -> resyncs cleanly
          (reset! fail-gpu? false)
          (driver/driver-step! drv)
          (is (empty? (get-in @drv [:sessions s :peer-resync])))
          (is (= [{:count 5}] (entries raw-gpu)))))))

  (testing "HTTP :project-fn throw on commit records diagnostic and retries live exchange on recovery"
    (let [fail-http? (atom true)
          begin (ring-stream)
          raw-http (ring-stream)
          lineage-lease (ring-stream)
          exchange-lease (ring-stream)
          tick (ring-stream)
          raw-facts (:dao.stream/handle (log/create! {:dao.stream/type log/transport-type}))
          interval (dl/renewal-interval {:ms 1} {:ms 200} {:ms 60} {:ms 20})
          drv (driver/make-driver
                {:facts raw-facts
                 :facts-declaration (lease/facts-declaration)
                 :egress raw-http
                 :begin begin
                 :begin-fn (constantly "Begin")
                 :program canonical-counter-program
                 :step-budget 10000
                 :snapshot-fn valid-snapshot
                 :peers [{:peer/id :web
                          :transport :http
                          :egress raw-http
                          :project-fn (fn [snap]
                                        (let [c (get-in snap [:dao.gui/state :count])]
                                          (if (and @fail-http? (= 5 c))
                                            (throw (ex-info "http project boom" {}))
                                            (str "count=" c))))}]
                 :lineage-lease lineage-lease
                 :exchange-lease exchange-lease
                 :tick tick
                 :lineage-renewal-interval interval
                 :exchange-renewal-interval interval
                 :units {:ms 1}
                 :session-capacity 64
                 :lease-capacity 64})]
      (stream/append! tick (dl/tick {:ms 1}))
      (stream/append! begin {:kind :begin :exchange :start})
      (driver/driver-step! drv)
      (let [s (first (driver/sessions drv))
            subj {:dao.star/lineage s}
            ing (driver/session-medium drv s)]
        (stream/append! lineage-lease (dl/grant :lineage subj subj {:ms 200}))
        (driver/driver-step! drv)
        (let [root (:occurrence (driver/latest drv s))
              inv (:input (ui/invocation {:dao.star/lineage s
                                          :dao.star/occurrence root
                                          :dao.star/input {:action/id :counter/add
                                                           :node-id :counter
                                                           :event/kind :activate
                                                           :arguments {:delta 5}}}))]
          (stream/append! exchange-lease
                          (dl/grant :req-5 {:http/exchange :req-5} :egress {:ms 500}
                                    {:dao.lease/max {:ms 2000}}))
          (stream/append! ing {:kind :input :peer/id :web :exchange :req-5 :event inv})
          (driver/driver-step! drv)
          (is (= 5 (:model (driver/latest drv s))))
          (is (not (get-in @drv [:sessions s :halted?])))
          (is (= 1 (count (get-in @drv [:sessions s :deferred-replies]))))
          (is (some #(and (= :peer-projection-failed (:kind %)) (= :web (:peer/id %)))
                    (driver/diagnostics drv s)))
          (is (empty? (filter #(= :req-5 (:http/exchange %)) (entries raw-http))))
          ;; Recover HTTP projector -> next step delivers complete HTTP 200
          (reset! fail-http? false)
          (driver/driver-step! drv)
          (let [fx (filterv #(= :req-5 (:http/exchange %)) (entries raw-http))]
            (is (= [:http/head :http/chunk :http/end] (mapv :http/effect fx)))
            (is (= 200 (:http/status (first fx))))
            (is (= "count=5" (:http/body (second fx)))))))))

  (testing ":subscribe-expired-fn throw on halt is contained, defers retirement, and closes on recovery"
    (let [one-shot-program (await/go*
                             '[(let [input (await/cursor in)]
                                 (await/>! out 0)
                                 (let [req (await/<! input)
                                       delta (get (get (get req :dao.star/input) :arguments) :delta 1)]
                                   (await/>! out delta)))]
                             {})
          fail-exp? (atom true)
          begin (ring-stream)
          raw-http (ring-stream)
          lineage-lease (ring-stream)
          exchange-lease (ring-stream)
          drv-tick (ring-stream)
          ll-tick (ring-stream)
          raw-facts (:dao.stream/handle (log/create! {:dao.stream/type log/transport-type}))
          units {:ms 1}
          dur {:ms 200}
          cadence {:ms 10}
          interval (dl/renewal-interval units dur {:ms 60} cadence)
          decl (lease/facts-declaration)
          drv (driver/make-driver
                {:facts raw-facts
                 :facts-declaration decl
                 :egress raw-http
                 :begin begin
                 :begin-fn (constantly "Begin")
                 :subscribe-expired-fn (fn []
                                         (if @fail-exp?
                                           (throw (ex-info "expired fn boom" {}))
                                           "event: expired\ndata: gone\n\n"))
                 :program one-shot-program
                 :step-budget 10000
                 :snapshot-fn valid-snapshot
                 :peers [{:peer/id :web
                          :transport :http
                          :egress raw-http
                          :project-fn (fn [snap] (str "occ=" (:dao.star/occurrence snap)))}]
                 :lineage-lease lineage-lease
                 :exchange-lease exchange-lease
                 :tick drv-tick
                 :lineage-renewal-interval interval
                 :exchange-renewal-interval interval
                 :units units
                 :session-capacity 64
                 :lease-capacity 64})
          ll (grantor/make-lineage-lease
               {:facts raw-facts
                :lease-medium lineage-lease
                :tick ll-tick
                :retire! #(driver/retire! drv %)
                :units units
                :duration dur
                :cadence cadence
                :tolerance {:ms 0}
                :facts-declaration decl})
          now (atom 1)
          step-all! (fn []
                      (let [t (swap! now + 10)]
                        (stream/append! drv-tick (dl/tick {:ms t}))
                        (stream/append! ll-tick (dl/tick {:ms t}))
                        (grantor/lineage-lease-step! ll)
                        (driver/driver-step! drv)
                        (grantor/lineage-lease-step! ll)))]
      (stream/append! begin {:kind :begin :exchange :start})
      (step-all!)
      (step-all!)
      (let [s (first (driver/sessions drv))
            root (:occurrence (driver/latest drv s))
            ing (driver/session-medium drv s)
            inv (:input (ui/invocation {:dao.star/lineage s
                                        :dao.star/occurrence root
                                        :dao.star/input {:action/id :counter/add
                                                         :node-id :counter
                                                         :event/kind :activate
                                                         :arguments {:delta 7}}}))]
        (stream/append! exchange-lease
                        (dl/grant :sub-exp {:http/exchange :sub-exp} :egress {:ms 500}
                                  {:dao.lease/max {:ms 2000}}))
        (stream/append! ing {:kind :subscribe :peer/id :web :exchange :sub-exp})
        (step-all!)
        (step-all!)
        ;; Halt while :subscribe-expired-fn throws
        (stream/append! ing inv)
        (step-all!)
        (is (true? (get-in @drv [:sessions s :halted?])))
        (is (contains? (driver/sessions drv) s)
            "lineage must remain alive while failed :subscribe-expired-fn awaits recovery")
        (is (some #(= :subscribe-expired-failed (:kind %)) (driver/diagnostics drv s)))
        ;; Recover :subscribe-expired-fn -> emits expired chunk + :http/end and retires
        (reset! fail-exp? false)
        (dotimes [_ 4] (step-all!))
        (is (not (contains? (driver/sessions drv) s)))
        (let [fxs (filterv #(= :sub-exp (:http/exchange %)) (entries raw-http))]
          (is (= [:http/head :http/chunk :http/chunk :http/end] (mapv :http/effect fxs)))
          (is (= "event: expired\ndata: gone\n\n" (:http/body (nth fxs 2)))))))))


;; -----------------------------------------------------------------------------
;; 18. R14 Regression Tests: Deferred-Reply Saturation Backpressure &
;;     Transient `:snapshot-fn` Callback Recovery vs Permanent Schema Rejection
;; -----------------------------------------------------------------------------

(deftest r14-deferred-reply-saturation-preserves-all-live-settlements
  (testing "two successive HTTP inputs with throwing projector at :max-pending-inputs 1 both receive HTTP 200"
    (let [fail-http? (atom true)
          begin (ring-stream)
          raw-http (ring-stream)
          lineage-lease (ring-stream)
          exchange-lease (ring-stream)
          tick (ring-stream)
          raw-facts (:dao.stream/handle (log/create! {:dao.stream/type log/transport-type}))
          interval (dl/renewal-interval {:ms 1} {:ms 200} {:ms 60} {:ms 20})
          drv (driver/make-driver
                {:facts raw-facts
                 :facts-declaration (lease/facts-declaration)
                 :egress raw-http
                 :begin begin
                 :begin-fn (constantly "Begin")
                 :program canonical-counter-program
                 :step-budget 10000
                 :snapshot-fn valid-snapshot
                 :peers [{:peer/id :web
                          :transport :http
                          :egress raw-http
                          :project-fn (fn [snap]
                                        (if @fail-http?
                                          (throw (ex-info "http boom" {}))
                                          (str "count=" (get-in snap [:dao.gui/state :count]))))}]
                 :lineage-lease lineage-lease
                 :exchange-lease exchange-lease
                 :tick tick
                 :lineage-renewal-interval interval
                 :exchange-renewal-interval interval
                 :units {:ms 1}
                 :max-pending-inputs 1
                 :session-capacity 64
                 :lease-capacity 64})]
      (stream/append! tick (dl/tick {:ms 1}))
      (stream/append! begin {:kind :begin :exchange :start})
      (driver/driver-step! drv)
      (let [s (first (driver/sessions drv))
            subj {:dao.star/lineage s}
            ing (driver/session-medium drv s)]
        (stream/append! lineage-lease (dl/grant :lineage subj subj {:ms 200}))
        (driver/driver-step! drv)
        (let [root (:occurrence (driver/latest drv s))
              inv (fn [occ d]
                    (:input (ui/invocation {:dao.star/lineage s
                                            :dao.star/occurrence occ
                                            :dao.star/input {:action/id :counter/add
                                                             :node-id :counter
                                                             :event/kind :activate
                                                             :arguments {:delta d}}})))]
          (doseq [x [:req-1 :req-2]]
            (stream/append! exchange-lease
                            (dl/grant x {:http/exchange x} :egress {:ms 500}
                                      {:dao.lease/max {:ms 2000}})))
          ;; First HTTP input commits count=5 and occupies the single deferred slot
          (stream/append! ing {:kind :input :peer/id :web :exchange :req-1 :event (inv root 5)})
          (driver/driver-step! drv)
          (let [occ-5 (:occurrence (driver/latest drv s))]
            (is (= 5 (:model (driver/latest drv s))))
            (is (= 1 (count (get-in @drv [:sessions s :deferred-replies]))))
            ;; Second HTTP input arrives while deferred-replies is full -> pauses in ingress via :wait
            (stream/append! ing {:kind :input :peer/id :web :exchange :req-2 :event (inv occ-5 5)})
            (driver/driver-step! drv)
            (is (= 5 (:model (driver/latest drv s)))
                "second HTTP input must wait until deferred recovery slot frees")
            ;; Recover projector -> req-1 drains (200), then req-2 consumes and delivers (200)
            (reset! fail-http? false)
            (dotimes [_ 4] (driver/driver-step! drv))
            (is (= 10 (:model (driver/latest drv s))))
            (doseq [x [:req-1 :req-2]]
              (let [fx (filterv #(= x (:http/exchange %)) (entries raw-http))]
                (is (= [:http/head :http/chunk :http/end] (mapv :http/effect fx))
                    (str "exchange " x " must receive complete HTTP 200"))
                (is (= 200 (:http/status (first fx)))))))))))

  (testing "HTTP winner + stale loser with throwing projector at :max-pending-inputs 1 deliver 200 and 409"
    (let [fail-http? (atom true)
          begin (ring-stream)
          raw-http (ring-stream)
          lineage-lease (ring-stream)
          exchange-lease (ring-stream)
          tick (ring-stream)
          raw-facts (:dao.stream/handle (log/create! {:dao.stream/type log/transport-type}))
          interval (dl/renewal-interval {:ms 1} {:ms 200} {:ms 60} {:ms 20})
          drv (driver/make-driver
                {:facts raw-facts
                 :facts-declaration (lease/facts-declaration)
                 :egress raw-http
                 :begin begin
                 :begin-fn (constantly "Begin")
                 :program canonical-counter-program
                 :step-budget 10000
                 :snapshot-fn valid-snapshot
                 :peers [{:peer/id :web
                          :transport :http
                          :egress raw-http
                          :project-fn (fn [snap]
                                        (if @fail-http?
                                          (throw (ex-info "http boom" {}))
                                          (str "count=" (get-in snap [:dao.gui/state :count]))))}]
                 :lineage-lease lineage-lease
                 :exchange-lease exchange-lease
                 :tick tick
                 :lineage-renewal-interval interval
                 :exchange-renewal-interval interval
                 :units {:ms 1}
                 :max-pending-inputs 1
                 :session-capacity 64
                 :lease-capacity 64})]
      (stream/append! tick (dl/tick {:ms 1}))
      (stream/append! begin {:kind :begin :exchange :start})
      (driver/driver-step! drv)
      (let [s (first (driver/sessions drv))
            subj {:dao.star/lineage s}
            ing (driver/session-medium drv s)]
        (stream/append! lineage-lease (dl/grant :lineage subj subj {:ms 200}))
        (driver/driver-step! drv)
        (let [root (:occurrence (driver/latest drv s))
              inv (fn [occ d]
                    (:input (ui/invocation {:dao.star/lineage s
                                            :dao.star/occurrence occ
                                            :dao.star/input {:action/id :counter/add
                                                             :node-id :counter
                                                             :event/kind :activate
                                                             :arguments {:delta d}}})))]
          (doseq [x [:req-win :req-stale]]
            (stream/append! exchange-lease
                            (dl/grant x {:http/exchange x} :egress {:ms 500}
                                      {:dao.lease/max {:ms 2000}})))
          (stream/append! ing {:kind :input :peer/id :web :exchange :req-win :event (inv root 5)})
          (stream/append! ing {:kind :input :peer/id :web :exchange :req-stale :event (inv root 9)})
          (driver/driver-step! drv)
          (is (= 5 (:model (driver/latest drv s))))
          (is (= 1 (count (get-in @drv [:sessions s :deferred-replies]))))
          (reset! fail-http? false)
          (dotimes [_ 4] (driver/driver-step! drv))
          (let [fx-win (filterv #(= :req-win (:http/exchange %)) (entries raw-http))
                fx-stale (filterv #(= :req-stale (:http/exchange %)) (entries raw-http))]
            (is (= [:http/head :http/chunk :http/end] (mapv :http/effect fx-win)))
            (is (= 200 (:http/status (first fx-win))))
            (is (= [:http/head :http/chunk :http/end] (mapv :http/effect fx-stale)))
            (is (= 409 (:http/status (first fx-stale)))))))))

  (testing "two open subscriptions with throwing :subscribe-expired-fn at :max-pending-inputs 1 both complete on recovery"
    (let [one-shot-program (await/go*
                             '[(let [input (await/cursor in)]
                                 (await/>! out 0)
                                 (let [req (await/<! input)
                                       delta (get (get (get req :dao.star/input) :arguments) :delta 1)]
                                   (await/>! out delta)))]
                             {})
          fail-exp? (atom true)
          begin (ring-stream)
          raw-http (ring-stream)
          lineage-lease (ring-stream)
          exchange-lease (ring-stream)
          drv-tick (ring-stream)
          ll-tick (ring-stream)
          raw-facts (:dao.stream/handle (log/create! {:dao.stream/type log/transport-type}))
          units {:ms 1}
          dur {:ms 200}
          cadence {:ms 10}
          interval (dl/renewal-interval units dur {:ms 60} cadence)
          decl (lease/facts-declaration)
          drv (driver/make-driver
                {:facts raw-facts
                 :facts-declaration decl
                 :egress raw-http
                 :begin begin
                 :begin-fn (constantly "Begin")
                 :subscribe-expired-fn (fn []
                                         (if @fail-exp?
                                           (throw (ex-info "expired boom" {}))
                                           "event: expired\ndata: gone\n\n"))
                 :program one-shot-program
                 :step-budget 10000
                 :snapshot-fn valid-snapshot
                 :peers [{:peer/id :web
                          :transport :http
                          :egress raw-http
                          :project-fn (fn [snap] (str "occ=" (:dao.star/occurrence snap)))}]
                 :lineage-lease lineage-lease
                 :exchange-lease exchange-lease
                 :tick drv-tick
                 :lineage-renewal-interval interval
                 :exchange-renewal-interval interval
                 :units units
                 :max-pending-inputs 1
                 :session-capacity 64
                 :lease-capacity 64})
          ll (grantor/make-lineage-lease
               {:facts raw-facts
                :lease-medium lineage-lease
                :tick ll-tick
                :retire! #(driver/retire! drv %)
                :units units
                :duration dur
                :cadence cadence
                :tolerance {:ms 0}
                :facts-declaration decl})
          now (atom 1)
          step-all! (fn []
                      (let [t (swap! now + 10)]
                        (stream/append! drv-tick (dl/tick {:ms t}))
                        (stream/append! ll-tick (dl/tick {:ms t}))
                        (grantor/lineage-lease-step! ll)
                        (driver/driver-step! drv)
                        (grantor/lineage-lease-step! ll)))]
      (stream/append! begin {:kind :begin :exchange :start})
      (step-all!)
      (step-all!)
      (let [s (first (driver/sessions drv))
            root (:occurrence (driver/latest drv s))
            ing (driver/session-medium drv s)
            inv (:input (ui/invocation {:dao.star/lineage s
                                        :dao.star/occurrence root
                                        :dao.star/input {:action/id :counter/add
                                                         :node-id :counter
                                                         :event/kind :activate
                                                         :arguments {:delta 7}}}))]
        (doseq [x [:sub-1 :sub-2]]
          (stream/append! exchange-lease
                          (dl/grant x {:http/exchange x} :egress {:ms 500}
                                    {:dao.lease/max {:ms 2000}}))
          (stream/append! ing {:kind :subscribe :peer/id :web :exchange x}))
        (step-all!)
        (step-all!)
        ;; Halt while :subscribe-expired-fn throws -> 1st in deferred-replies, 2nd stays in :subs
        (stream/append! ing inv)
        (step-all!)
        (is (true? (get-in @drv [:sessions s :halted?])))
        (is (contains? (driver/sessions drv) s))
        (is (= 1 (count (get-in @drv [:sessions s :deferred-replies]))))
        (is (= 1 (count (get-in @drv [:sessions s :subs]))))
        ;; Recover :subscribe-expired-fn -> both subscriptions complete and lineage retires
        (reset! fail-exp? false)
        (dotimes [_ 6] (step-all!))
        (is (not (contains? (driver/sessions drv) s)))
        (doseq [x [:sub-1 :sub-2]]
          (let [fxs (filterv #(= x (:http/exchange %)) (entries raw-http))]
            (is (= [:http/head :http/chunk :http/chunk :http/end] (mapv :http/effect fxs))
                (str "subscription " x " must complete expired SSE closing sequence"))
            (is (= "event: expired\ndata: gone\n\n" (:http/body (nth fxs 2))))))))))


(deftest r14-snapshot-fn-exception-recovers-live-http-replies-without-replaying-vm
  (doseq [max-pi [1 2]]
    (testing (str "transient :snapshot-fn exception recovers current (200) and stale (409) HTTP replies [max-pi=" max-pi "]")
      (let [fail-snap? (atom true)
            w (make-world {:max-pending-inputs max-pi
                           :duration-ms 200
                           :snapshot-fn (fn [lineage occ n]
                                          (if (and @fail-snap? (= 5 n))
                                            (throw (ex-info "transient snapshot boom" {}))
                                            (valid-snapshot lineage occ n)))})
            drv (:driver w)
            s (:lineage w)
            root (:occurrence (driver/latest drv s))]
        (grant-exchange! w :req-curr)
        (grant-exchange! w :req-stale)
        (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :req-curr
                                      :event (invocation w root 5)})
        (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :req-stale
                                      :event (invocation w root 9)})
        (driver/driver-step! drv)
        (is (= 5 (:model (driver/latest drv s))))
        (is (= 1 (count (consumptions w))))
        (is (= (if (= 1 max-pi) 1 2) (count (get-in @drv [:sessions s :deferred-replies]))))
        (is (empty? (filter #(#{:req-curr :req-stale} (:http/exchange %)) (entries (:http w)))))
        ;; Restore :snapshot-fn and advance -> both replies settle without replaying VM input
        (reset! fail-snap? false)
        (dotimes [_ 6] (driver/driver-step! drv))
        (is (= 5 (:model (driver/latest drv s)))
            "VM input must never be replayed on snapshot recovery")
        (is (= 1 (count (consumptions w))))
        (is (empty? (get-in @drv [:sessions s :deferred-replies])))
        (let [fx-curr (filterv #(= :req-curr (:http/exchange %)) (entries (:http w)))
              fx-stale (filterv #(= :req-stale (:http/exchange %)) (entries (:http w)))]
          (is (= [:http/head :http/chunk :http/end] (mapv :http/effect fx-curr)))
          (is (= 200 (:http/status (first fx-curr))))
          (is (re-find #"count=5" (:http/body (second fx-curr))))
          (is (= [:http/head :http/chunk :http/end] (mapv :http/effect fx-stale)))
          (is (= 409 (:http/status (first fx-stale))))
          (is (re-find #"count=5" (:http/body (second fx-stale))))))))

  (testing "permanent snapshot schema rejection does not retain infinite deferred retries"
    (let [w (make-world {:duration-ms 200
                         :snapshot-fn (fn [lineage occ n]
                                        {:dao.gui/snapshot-version 1
                                         :dao.star/lineage lineage
                                         :dao.star/occurrence occ
                                         :dao.gui/tx n
                                         :dao.star.ui/version 99
                                         :dao.gui/tree [:gui/text {:value (str n)}]})})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (grant-exchange! w :req-perm)
      (stream/append! (:ingress w) {:kind :input :peer/id :web :exchange :req-perm
                                    :event (invocation w root 5)})
      (driver/driver-step! drv)
      (is (= 5 (:model (driver/latest drv s))))
      (is (empty? (get-in @drv [:sessions s :deferred-replies]))
          "permanent schema rejection must not be retained in :deferred-replies")
      (is (some #(= :snapshot-rejected (:kind %)) (driver/diagnostics drv s))))))


;; -----------------------------------------------------------------------------
;; 19. R15 Regression Tests: Permanent Snapshot Rejection Stops Idle Retries &
;;     `answer-checked!` Returns `:retained?` on Snapshot/Projection Failures
;; -----------------------------------------------------------------------------

(deftest r15-permanent-snapshot-rejection-stops-idle-peer-and-subscription-retries
  (testing "permanent snapshot rejection clears :peer-resync and :sub-resync without spinning on idle steps"
    (let [mode (atom :ok)
          calls (atom 0)
          w (make-world {:duration-ms 500
                         :snapshot-fn (fn [lineage occ n]
                                        (swap! calls inc)
                                        (case @mode
                                          :throw (throw (ex-info "transient snapshot boom" {}))
                                          :invalid {:dao.gui/snapshot-version 1
                                                    :dao.star/lineage lineage
                                                    :dao.star/occurrence occ
                                                    :dao.gui/tx n
                                                    :dao.star.ui/version 99
                                                    :dao.gui/tree [:gui/text {:value (str n)}]}
                                          (valid-snapshot lineage occ n)))})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (grant-exchange! w :sub-open 500)
      (stream/append! (:ingress w) {:kind :subscribe :peer/id :web :exchange :sub-open})
      (driver/driver-step! drv)
      (is (empty? (get-in @drv [:sessions s :sub-staged])))
      ;; Transient throw populates both :peer-resync and :sub-resync on count=5
      (reset! mode :throw)
      (stream/append! (:ingress w) (invocation w root 5))
      (driver/driver-step! drv)
      (let [occ-5 (:occurrence (driver/latest drv s))]
        (is (= 5 (:model (driver/latest drv s))))
        (is (contains? (get-in @drv [:sessions s :peer-resync]) :gpu))
        (is (contains? (get-in @drv [:sessions s :sub-resync]) [:web :sub-open]))
        ;; Switch to permanent schema rejection for the same occurrence and step 100 idle times
        (reset! mode :invalid)
        (reset! calls 0)
        (dotimes [_ 100]
          (driver/driver-step! drv))
        (is (<= @calls 1)
            "permanent rejection must evaluate :snapshot-fn at most once for the same occurrence")
        (is (empty? (get-in @drv [:sessions s :peer-resync]))
            "permanent rejection must clear :peer-resync")
        (is (empty? (get-in @drv [:sessions s :sub-resync]))
            "permanent rejection must clear :sub-resync")
        (is (< (count (driver/diagnostics drv s)) 10)
            "idle steps after permanent rejection must not flood diagnostic buffer")
        ;; Subsequent valid occurrence clears :rejected-snapshot-occ and delivers to both peers
        (reset! mode :ok)
        (stream/append! (:ingress w) (invocation w occ-5 2))
        (driver/driver-step! drv)
        (is (= 7 (:model (driver/latest drv s))))
        (is (nil? (get-in @drv [:sessions s :rejected-snapshot-occ])))
        (is (= 7 (:count (last (entries (:gpu w))))))
        (let [sub-chunks (filterv #(and (= :sub-open (:http/exchange %))
                                        (= :http/chunk (:http/effect %)))
                                  (entries (:http w)))]
          (is (re-find #"count=7" (:http/body (last sub-chunks))))))))

  (testing "permanent snapshot rejection pauses staged subscription without spinning and flushes on next valid occurrence"
    (let [mode (atom :invalid)
          calls (atom 0)
          w (make-world {:duration-ms 500
                         :snapshot-fn (fn [lineage occ n]
                                        (swap! calls inc)
                                        (if (= :invalid @mode)
                                          {:dao.gui/snapshot-version 1
                                           :dao.star/lineage lineage
                                           :dao.star/occurrence occ
                                           :dao.gui/tx n
                                           :dao.star.ui/version 99
                                           :dao.gui/tree [:gui/text {:value (str n)}]}
                                          (valid-snapshot lineage occ n)))})
          drv (:driver w)
          s (:lineage w)
          root (:occurrence (driver/latest drv s))]
      (grant-exchange! w :sub-staged 500)
      (stream/append! (:ingress w) {:kind :subscribe :peer/id :web :exchange :sub-staged})
      (driver/driver-step! drv)
      (is (contains? (get-in @drv [:sessions s :sub-staged]) [:web :sub-staged]))
      (is (= root (get-in @drv [:sessions s :rejected-snapshot-occ])))
      ;; 100 idle steps must make 0 additional :snapshot-fn calls
      (reset! calls 0)
      (dotimes [_ 100]
        (driver/driver-step! drv))
      (is (zero? @calls)
          "staged subscription on permanently rejected occurrence must not re-evaluate :snapshot-fn")
      (is (contains? (get-in @drv [:sessions s :sub-staged]) [:web :sub-staged]))
      (is (< (count (driver/diagnostics drv s)) 10))
      ;; Advance to a valid occurrence -> staged subscription flushes complete [:http/head :http/chunk]
      (reset! mode :ok)
      (stream/append! (:ingress w) (invocation w root 3))
      (driver/driver-step! drv)
      (is (= 3 (:model (driver/latest drv s))))
      (is (empty? (get-in @drv [:sessions s :sub-staged])))
      (let [fxs (filterv #(= :sub-staged (:http/exchange %)) (entries (:http w)))]
        (is (= [:http/head :http/chunk] (mapv :http/effect fxs)))
        (is (re-find #"count=3" (:http/body (second fxs))))))))


(deftest r15-answer-checked-returns-retained-boolean-on-projection-and-snapshot-failures
  #?(:clj
     (let [answer-checked! (var-get #'driver/answer-checked!)
           snap-failed-marker (var-get #'driver/snapshot-fn-failed-marker)]
       (testing ":snapshot-fn-failed returns :retained? true then false when :deferred-replies fills"
         (let [w (make-world {:max-pending-inputs 1 :duration-ms 500})
               drv (:driver w)
               s (:lineage w)
               config (:config @drv)
               web-peer (get-in @drv [:peers :web])
               latest (driver/latest drv s)
               r1 (answer-checked! drv s config
                                   {:peer web-peer :peer/id :web :exchange :req-1 :kind :input}
                                   latest snap-failed-marker)
               r2 (answer-checked! drv s config
                                   {:peer web-peer :peer/id :web :exchange :req-2 :kind :input}
                                   latest snap-failed-marker)]
           (is (= :rejected (:status r1)))
           (is (= :snapshot-fn-failed (:reason r1)))
           (is (true? (:retained? r1)))
           (is (= :rejected (:status r2)))
           (is (= :snapshot-fn-failed (:reason r2)))
           (is (false? (:retained? r2)))))

       (testing ":projection-failed returns :retained? true then false when :deferred-replies fills"
         (let [w (make-world {:max-pending-inputs 1 :duration-ms 500})
               drv (:driver w)
               s (:lineage w)
               config (:config @drv)
               throwing-peer (assoc (get-in @drv [:peers :web])
                                    :project-fn (fn [_] (throw (ex-info "proj boom" {}))))
               latest (driver/latest drv s)
               snap (:snapshot (ui/snapshot (valid-snapshot s (:occurrence latest) (:model latest))))
               r1 (answer-checked! drv s config
                                   {:peer throwing-peer :peer/id :web :exchange :req-p1 :kind :input}
                                   latest snap)
               r2 (answer-checked! drv s config
                                   {:peer throwing-peer :peer/id :web :exchange :req-p2 :kind :input}
                                   latest snap)]
           (is (= :rejected (:status r1)))
           (is (= :projection-failed (:reason r1)))
           (is (true? (:retained? r1)))
           (is (= :rejected (:status r2)))
           (is (= :projection-failed (:reason r2)))
           (is (false? (:retained? r2))))))
     :default nil))
