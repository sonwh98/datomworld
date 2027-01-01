(ns dao.star.custody-test
  (:require #?(:cljd [cljd.test :refer [deftest is testing]]
               :clj [clojure.test :refer [deftest is testing]]
               :cljs [cljs.test :refer-macros [deftest is testing]])
            [clojure.walk :as walk]
            [dao.datom :as datom]
            [dao.jing :as jing]
            [dao.jing.cbor :as cbor]
            [dao.lease :as dl]
            [dao.star.custody :as custody]
            [dao.star.facts :as facts]
            [dao.star.lease :as star-lease]
            [dao.star.lease.holder :as holder]
            [dao.stream :as stream]
            [dao.stream.ringbuffer :as ring]
            [yang.clojure :as clj]
            [yin.vm :as vm]
            [yin.vm.debruijn.register :as register]
            [yin.vm.engine :as engine]
            [yin.vm.semantic :as semantic]
            [yin.vm.semantic.code :as code]
            [yin.vm.semantic.layout :as layout]
            [yin.vm.semantic.linearize :as linearize]
            [yin.vm.ucf.holder.kernel :as holder-kernel]
            [yin.vm.ucf.ledger :as ledger]))


(defn- tx-record
  [t e0 facts-vec]
  (let [datoms (first
                 (reduce (fn [[acc e] f]
                           (let [ds (mapv (fn [[a v]] [e a v t datom/default-op]) f)]
                             [(into acc ds) (inc e)]))
                         [[] e0]
                         facts-vec))]
    {:dao.space/transaction {:t t :datoms datoms}}))


(deftest grammatical-redaction-folds-with-unmodified-ledger
  (let [arb "arb-1"
        k-own "0c000000-0000-4000-8000-000000000001"
        k-for "0c000000-0000-4000-8000-000000000002"
        t0-id (ledger/target-identity arb 2)
        t1-id (ledger/target-identity arb 4)
        history [{:lineage "s-own" :position 0
                  :value (facts/export "s-own" "occ-0" (jing/segment-key [:pack-own]) k-own {:yin.k/modules {}})}
                 {:lineage "s-other" :position 1
                  :value (facts/export "s-other" "occ-1" (jing/segment-key [:pack-other]) k-for {:yin.k/modules {}})}]
        r0 (tx-record 0 datom/first-user-id
                      [[[:yin.k/custody :yin.k/offered]
                        [:yin.k/occurrence k-own]
                        [:yin.k/id (jing/segment-key [:v-own])]
                        [:yin.k/policy :yin.k/exclusive]
                        [:yin.k/medium :m]
                        [:yin.k/baseline {:yin.k/occurrence k-own
                                          :yin.k/kind :parked
                                          :yin.k/arbitration {:dao.stream/identity arb}}]]
                       [[:dao.lease/status :dao.lease/accepted]
                        [:dao.lease/lease "L-own"]
                        [:dao.lease/proposal "p-own"]
                        [:dao.lease/subject {:yin.k/occurrence k-own}]
                        [:dao.lease/holder "h-own"]
                        [:dao.lease/duration {:s 10}]]
                       [[:yin.k/custody :yin.k/bound]
                        [:yin.k/occurrence k-own]
                        [:dao.lease/lease "L-own"]
                        [:dao.lease/holder "h-own"]
                        [:yin.k/epoch 0]]])
        r1 (tx-record 1 (+ datom/first-user-id 3)
                      [[[:yin.k/custody :yin.k/offered]
                        [:yin.k/occurrence k-for]
                        [:yin.k/id (jing/segment-key [:v-for])]
                        [:yin.k/policy :yin.k/exclusive]
                        [:yin.k/medium :m]
                        [:yin.k/baseline {:yin.k/occurrence k-for
                                          :yin.k/kind :parked
                                          :yin.k/arbitration {:dao.stream/identity arb}}]]
                       [[:dao.lease/status :dao.lease/accepted]
                        [:dao.lease/lease "L-for"]
                        [:dao.lease/proposal "p-for"]
                        [:dao.lease/subject {:yin.k/occurrence k-for}]
                        [:dao.lease/holder "h-for"]
                        [:dao.lease/duration {:s 10}]]
                       [[:yin.k/custody :yin.k/bound]
                        [:yin.k/occurrence k-for]
                        [:dao.lease/lease "L-for"]
                        [:dao.lease/holder "h-for"]
                        [:yin.k/epoch 0]]])
        r2 (tx-record 2 (+ datom/first-user-id 6)
                      [[[:yin.k/custody :yin.k/enrolled]
                        [:yin.k/target t0-id]
                        [:yin.k/effect-kinds ledger/effect-kinds]]])
        r3 (tx-record 3 (+ datom/first-user-id 7)
                      [[[:yin.k/custody :yin.k/input]
                        [:yin.k/occurrence k-own]
                        [:dao.lease/lease "L-own"]
                        [:yin.k/input-seq 0]
                        [:yin.k/source {:channel :own-ws}]
                        [:yin.k/observed {:secret "own-input"}]]
                       [[:yin.k/custody :yin.k/admitted]
                        [:yin.k/target t0-id]
                        [:yin.k/op-id {:yin.k/occurrence k-own :yin.k/seq 0}]
                        [:yin.k/intent (ledger/intent t0-id {:qty 2})]
                        [:yin.k/value {:qty 2}]
                        [:yin.k/result ledger/ok-result]]
                       [[:yin.k/custody :yin.k/fenced]
                        [:yin.k/op-id {:yin.k/occurrence k-own :yin.k/seq 0}]
                        [:yin.k/incarnation "L-own"]
                        [:yin.k/epoch 0]]])
        r4 (tx-record 4 (+ datom/first-user-id 10)
                      [[[:yin.k/custody :yin.k/enrolled]
                        [:yin.k/target t1-id]
                        [:yin.k/effect-kinds ledger/effect-kinds]]])
        r5 (tx-record 5 (+ datom/first-user-id 11)
                      [[[:yin.k/custody :yin.k/input]
                        [:yin.k/occurrence k-for]
                        [:dao.lease/lease "L-for"]
                        [:yin.k/input-seq 0]
                        [:yin.k/source {:channel :foreign-ws :secret "leak"}]
                        [:yin.k/observed {:secret "foreign-input"}]]
                       [[:yin.k/custody :yin.k/admitted]
                        [:yin.k/target t1-id]
                        [:yin.k/op-id {:yin.k/occurrence k-for :yin.k/seq 0}]
                        [:yin.k/intent (ledger/intent t1-id {:qty 99})]
                        [:yin.k/value {:qty 99}]
                        [:yin.k/result ledger/ok-result]]
                       [[:yin.k/custody :yin.k/fenced]
                        [:yin.k/op-id {:yin.k/occurrence k-for :yin.k/seq 0}]
                        [:yin.k/incarnation "L-for"]
                        [:yin.k/epoch 0]]])
        redacted (custody/redact-ledger history "s-own" [r0 r1 r2 r3 r4 r5])]
    (testing "redacted view folds cleanly via unmodified ledger/fold-record"
      (is (vector? (:records redacted)))
      (let [proj (custody/fold-redacted-ledger arb (:records redacted))
            own-inputs (get-in proj [:occurrences k-own :yin.k/inputs])
            for-inputs (get-in proj [:occurrences k-for :yin.k/inputs])
            own-admitted (first (get-in proj [:targets t0-id :values]))
            for-admitted (first (get-in proj [:targets t1-id :values]))]
        (is (nil? (::ledger/defect proj)))
        (is (= 6 (:next-t proj)))
        (is (= {:secret "own-input"} (:yin.k/observed (first own-inputs))))
        (is (= {:qty 2} own-admitted))
        (is (= :dao.star/redacted (:yin.k/observed (first for-inputs))))
        (is (= {:dao.star/redacted true} (:yin.k/source (first for-inputs))))
        (is (= :dao.star/redacted for-admitted))
        (is (= "redacted"
               (some (fn [[_ a v]] (when (= :yin.k/intent a) v))
                     (get-in (nth (:records redacted) 5) [:dao.space/transaction :datoms]))))))
    (testing "unresolved payload-bearing record fails closed"
      (let [ambig (tx-record 0 datom/first-user-id
                             [[[:yin.k/custody arb]
                               [:yin.k/target (ledger/target-identity arb 0)]
                               [:yin.k/op-id "op-unk"]
                               [:yin.k/intent "abc"]
                               [:yin.k/value 1]
                               [:yin.k/result ledger/ok-result]]])]
        (is (= {::custody/defect :unresolved-ownership}
               (custody/redact-ledger history "s-own" [ambig])))))))


(deftest kept-cursor-read-ledger-and-remote-boundary
  (let [outcomes (atom [{:dao.stream/outcome :dao.stream/blocked}
                        {:dao.stream/outcome :dao.stream/ok
                         :dao.stream/value {:t 0}
                         :dao.stream/cursor :c1
                         :dao.stream/more [{:dao.stream/outcome :dao.stream/ok
                                            :dao.stream/value {:t 1}
                                            :dao.stream/cursor :c2}
                                           {:dao.stream/outcome :dao.stream/blocked}]}
                        {:dao.stream/outcome :dao.stream/gap
                         :dao.stream/cursor :c0}])
        fake-remote (reify
                      stream/IDaoStreamDescriptor
                      (descriptor [_] {:dao.stream/remote? true :dao.stream/identity :ledger})


                      stream/IDaoStreamReader

                      (cursor [_ _] {:dao.stream/outcome :dao.stream/ok :dao.stream/cursor :c0})

                      (next
                        [_ _]
                        (let [n (first @outcomes)]
                          (swap! outcomes rest)
                          n)))
        r0 (custody/make-ledger-reader fake-remote)
        r1 (custody/read-ledger-step! r0)
        r2 (custody/read-ledger-step! r1)
        r3 (custody/read-ledger-step! r2)]
    (is (false? (:confirmed? r1)) "lone remote blocked is pending, not confirmed")
    (is (true? (:confirmed? r2)) "ok with :more ending in blocked confirms remote boundary")
    (is (= :c2 (:cursor r2)) "cursor advances past :more to last ok cursor")
    (is (= [{:t 0} {:t 1}] (:records r2)))
    (is (true? (:gapped? r3)) "gap resets dense prefix to 0")
    (is (= [] (:records r3)))
    (let [more-gap (reify
                     stream/IDaoStreamDescriptor
                     (descriptor [_] {:dao.stream/remote? true :dao.stream/identity :ledger2})


                     stream/IDaoStreamReader

                     (cursor [_ _] {:dao.stream/outcome :dao.stream/ok :dao.stream/cursor :c0})

                     (next
                       [_ _]
                       {:dao.stream/outcome :dao.stream/ok
                        :dao.stream/value {:t 0}
                        :dao.stream/cursor :c1
                        :dao.stream/more [{:dao.stream/outcome :dao.stream/gap
                                           :dao.stream/cursor :c0}]}))
          mg (custody/read-ledger-step! (custody/make-ledger-reader more-gap))]
      (is (true? (:gapped? mg)) "gap inside :more resets dense prefix to 0")
      (is (= [] (:records mg))))))


(deftest allow-list-budgets-delegated-serve-and-semantic-module-fetch
  (let [snapshot {:bindings {"s1" {:channel :ws-1 :generation 1 :digest "d"}}}
        small-bytes (jing/canonical-bytes {:ok true})]
    (is (true? (custody/allow-listed-channel? snapshot "s1" :ws-1)))
    (is (false? (custody/allow-listed-channel? snapshot "s1" :ws-other)))
    (is (= {:ok? false
            :error {:dao.star/error :unauthorized-channel
                    :dao.stream.remote/channel :ws-other}}
           (custody/admit-return! {:snapshot snapshot :lineage "s1" :channel :ws-other
                                   :bytes small-bytes :max-bytes 1024})))
    (is (= :bytes
           (get-in (custody/admit-return! {:snapshot snapshot :lineage "s1" :channel :ws-1
                                           :bytes small-bytes :max-bytes 1})
                   [:error :dao.star/budget])))
    (let [in (:dao.stream/handle (ring/create! {:dao.stream/type ring/transport-type
                                                ring/capacity-key 4}))
          out (:dao.stream/handle (ring/create! {:dao.stream/type ring/transport-type
                                                 ring/capacity-key 4}))
          lower-ops (fn [ast]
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
          ast (lower-ops (clj/compile '(let [ic (stream/cursor in)]
                                         (loop [n 0]
                                           (let [v (stream/next! ic)
                                                 n2 (+ n (or (get v :delta) 1))]
                                             (stream/put! out {:n n2})
                                             (recur n2))))))
          prog-vec (:vector (linearize/project ast))
          source-index {(jing/segment-key prog-vec) #{(jing/segment-key [:yin/tree ast])}}
          vm0 (assoc (semantic/create-vm {:primitives vm/primitives})
                     :capability-secret (str (random-uuid)))
          in-ref (engine/issue-ref vm0 :stream-ref :test/in)
          out-ref (engine/issue-ref vm0 :stream-ref :test/out)
          vm1 (-> vm0
                  (assoc-in [:resources :test/in] in)
                  (assoc-in [:resources :test/out] out)
                  (assoc :env {'in in-ref 'out out-ref}
                         :free-env {'in in-ref 'out out-ref}))
          semantic-template (vm/run (semantic/load-vector vm1 prog-vec code/contract))
          [kernel-space] (layout/machine-space semantic-template)
          machine (layout/kernel-task semantic-template
                                      (register/create-vm {:bodies [] :instructions []}
                                                          {:primitives vm/primitives}))
          configured (holder-kernel/configure machine {:kernel :register
                                                       :kernel-space kernel-space
                                                       :semantic-template semantic-template})
          serve! (custody/make-delegated-serve {in {:dao.stream/type :dao.stream/remote :dao.stream/identity :test/in}
                                                out {:dao.stream/type :dao.stream/remote :dao.stream/identity :test/out}})
          pack-bytes (cbor/encode (holder-kernel/lift-task configured serve! {:source-index source-index}))
          receiver (holder-kernel/configure (register/create-vm {:bodies [] :instructions []})
                                            {:kernel :register :semantic-template semantic-template})
          admitted (custody/admit-return! {:snapshot snapshot
                                           :lineage "s1"
                                           :channel :ws-1
                                           :bytes pack-bytes
                                           :max-bytes 65536
                                           :max-steps 256
                                           :receiver receiver
                                           :server-identities #{:test/in :test/out}
                                           :attach! (fn [d]
                                                      {:dao.stream/outcome :dao.stream/ok
                                                       :dao.stream/handle (case (:dao.stream/identity d)
                                                                            :test/in in
                                                                            :test/out out)})})]
      (is (true? (:ok? admitted)) (pr-str admitted))
      (is (true? (get-in admitted [:machine :blocked?]))))
    (let [delegated-h (:dao.stream/handle (ring/create! {:dao.stream/type ring/transport-type
                                                         ring/capacity-key 4}))
          non-server-h (:dao.stream/handle (ring/create! {:dao.stream/type ring/transport-type
                                                          ring/capacity-key 4}))
          serve! (custody/make-delegated-serve {delegated-h {:dao.stream/identity :srv-1}})]
      (is (= {:dao.stream/identity :srv-1} (serve! delegated-h)))
      (is (nil? (serve! non-server-h))))
    (let [mod-img [:mod/code]
          img-addr (jing/segment-key mod-img)
          manifest {:yin.module/name 'cart.mod
                    :yin.module/derivations {:yin.semantic/code img-addr}}
          manifest-addr (jing/segment-key manifest)
          attempts (atom 0)
          fetch-fn (fn [addr]
                     (swap! attempts inc)
                     (cond
                       (and (= addr manifest-addr) (= 1 @attempts)) {:ok? false}
                       (= addr manifest-addr) {:ok? true :bytes (jing/canonical-bytes manifest) :value manifest}
                       (= addr img-addr) {:ok? true :bytes (jing/canonical-bytes mod-img) :value mod-img}
                       :else {:ok? false}))]
      (is (= :native-kernel-refuses-modules
             (get-in (custody/fetch-missing-modules {:kernel :register
                                                     :missing-names ['cart.mod]
                                                     :policy-names ['cart.mod]
                                                     :pinned-modules {'cart.mod manifest-addr}
                                                     :fetch-fn fetch-fn})
                     [:error :dao.star/reason])))
      (let [res (custody/fetch-missing-modules {:kernel :semantic
                                                :missing-names ['cart.mod]
                                                :policy-names ['cart.mod]
                                                :pinned-modules {'cart.mod manifest-addr}
                                                :fetch-fn fetch-fn})]
        (is (true? (:ok? res)))
        (is (= :yin.k/unsatisfied
               (get-in (custody/fetch-missing-modules {:kernel :semantic
                                                       :missing-names ['cart.mod 'out.of.policy]
                                                       :policy-names ['cart.mod]
                                                       :pinned-modules {'cart.mod manifest-addr}
                                                       :fetch-fn fetch-fn})
                       [:error :yin.k/status])))
        (is (= manifest-addr (get-in res [:admitted-modules 'cart.mod :yin.module/address])))
        (is (= img-addr (get-in res [:admitted-modules 'cart.mod :yin.semantic/address])))))))


(deftest notice-dedup-and-remote-lineage-lease-coupling
  (let [dedup (custody/make-notice-deduper)
        a1 (jing/segment-key [:a1])
        n1 {:dao.star/address a1 :dao.star/arbitration "arb-1" :dao.star/content {:x 1}}]
    (is (nil? (dedup "arb-1" (assoc n1 :dao.star/arbitration "arb-other"))))
    (is (= n1 (dedup "arb-1" n1)))
    (is (nil? (dedup "arb-1" n1)))
    (let [proj {:occurrences {"K1" {:dao.lease/lease "L1"}}}
          proj-closed (assoc-in proj [:occurrences "K1" :yin.k/closed] {:dao.lease/lease "L1"})]
      (is (true? (custody/lineage-custody-active? proj "K1")))
      (is (false? (custody/lineage-custody-active? proj-closed "K1")))
      (is (fn? holder/step-remote-lineage!)))))


(deftest an-eligible-custody-observation-renews-a-due-held-lineage
  (let [s "s-remote"
        subject {:dao.star/lineage s}
        ring! #(:dao.stream/handle (ring/create! {:dao.stream/type ring/transport-type
                                                  ring/capacity-key 8}))
        tick (ring!)
        lease-medium (ring!)
        facts (ring!)
        a (holder/make-agent
            {:self subject :grantor star-lease/lineage-grantor :subject subject
             :units {:ms 1} :renewal-interval {:ms 20}
             :resolver star-lease/resolver :resolver-bindings star-lease/resolver-bindings
             :tick tick
             :fact {:handle lease-medium :source star-lease/lineage-lease-source
                    :medium (star-lease/medium-declaration 8 :per-author-media)}
             :writer {:handle facts :medium (assoc (star-lease/facts-declaration)
                                                   :attribution :envelope-key)}
             :envelope {:dao.star/lineage s}})
        lease-id "L-remote"
        renewals! (fn []
                    (filterv (fn [f] (= :dao.lease/renewal (:dao.lease/event f)))
                             (:values (star-lease/drain facts (star-lease/oldest-cursor facts)))))
        proj {:occurrences {"K1" {:dao.lease/lease lease-id}}}
        proj-closed (assoc-in proj [:occurrences "K1" :yin.k/closed]
                              {:dao.lease/lease lease-id})
        active? #(custody/lineage-custody-active? proj %)
        closed? #(custody/lineage-custody-active? proj-closed %)]
    ;; the lineage judge's grant is on the lease medium before the holder ticks
    (stream/append! lease-medium (dl/grant lease-id subject subject {:ms 100}))
    (stream/append! tick (dl/tick {:ms 10}))
    ;; first pass: the grant is observed and held; nothing is due yet
    (is (= {:holding? true :lapsed? false}
           (holder/step-remote-lineage! a active? "K1")))
    (is (empty? (renewals!)) "a held lineage not yet due renews nothing")
    ;; an interval after the grant the held lineage lease is due: the eligible
    ;; custody observation renews it
    (stream/append! tick (dl/tick {:ms 31}))
    (is (= {:holding? true :lapsed? false}
           (holder/step-remote-lineage! a active? "K1")))
    (is (= [(merge (dl/renewal lease-id) {:dao.star/lineage s})] (renewals!))
        "the renewal was appended, stamped with the lineage envelope")
    ;; due again, but the custody observation reports the occurrence closed:
    ;; no renewal is appended
    (stream/append! tick (dl/tick {:ms 51}))
    (is (= {:holding? true :lapsed? false}
           (holder/step-remote-lineage! a closed? "K1")))
    (is (= 1 (count (renewals!))) "an inactive custody observation renews nothing")
    ;; the judge lapses the lease: the lapsed lineage renews nothing
    (stream/append! lease-medium (dl/lapsed lease-id :silence))
    (stream/append! tick (dl/tick {:ms 71}))
    (is (= {:holding? false :lapsed? true}
           (holder/step-remote-lineage! a active? "K1")))
    (is (= 1 (count (renewals!))) "no renewal after the lapse")))
