(ns dao.star.cart.mode2-integration-test
  (:require #?(:cljd [cljd.test :refer [deftest is testing]]
               :clj [clojure.test :refer [deftest is testing]]
               :cljs [cljs.test :refer-macros [deftest is testing]])
            [dao.datom :as datom]
            [dao.jing :as jing]
            [dao.star.cart :as cart]
            [dao.star.content :as content]
            [dao.star.custody :as custody]
            [dao.star.facts :as facts]
            [dao.stream :as stream]
            [dao.stream.ringbuffer :as ring]
            [yin.vm.ucf.holder.kernel :as kernel]
            [yin.vm.ucf.ledger :as ledger]))


(defn- ring!
  [cap]
  (:dao.stream/handle (ring/create! {:dao.stream/type ring/transport-type
                                     ring/capacity-key cap})))


(deftest mode2-cart-compiles-on-all-three-linearized-kernels
  (doseq [k [:register :stack :semantic]]
    (testing (str "Mode 2 cart runs on " k)
      (let [in (ring! 8)
            out (ring! 8)
            {:keys [machine kernel-space semantic-template]}
            (cart/make-cart-vm {:kernel k :in in :out out})
            configured (kernel/configure machine {:kernel k
                                                  :kernel-space kernel-space
                                                  :semantic-template semantic-template})]
        (is (some? configured))
        (is (true? (:blocked? machine)) "Cart parks waiting for first input on `in`")
        (is (= :dao.stream/ok
               (:dao.stream/outcome (stream/append! in {:act "add" :qty 2}))))
        (let [stepped (kernel/run configured nil)
              oc (stream/cursor out :dao.stream/oldest)
              r1 (stream/next out (:dao.stream/cursor oc))]
          (is (true? (:blocked? stepped)))
          (is (= {:qty 2} (:dao.stream/value r1))))))))


(deftest mode2-end-to-end-fault-and-dedup-proof
  (let [arb "arb-proof"
        t0-id (ledger/target-identity arb 0)
        k-own "0c000000-0000-4000-8000-000000000010"
        fenced-writes (atom [])
        fenced-writer (reify
                        stream/IDaoStreamDescriptor
                        (descriptor [_] {:dao.stream/identity :fenced})


                        stream/IDaoStreamWriter

                        (append!
                          [_ v]
                          (swap! fenced-writes conj v)
                          {:dao.stream/outcome :dao.stream/ok}))
        _ (is (= :dao.stream/ok
                 (:dao.stream/outcome
                   (cart/append-target-admit! fenced-writer t0-id "op-1" "intent-1" {:qty 2}))))
        _ (is (= [{:yin.k/admit true
                   :yin.k/target t0-id
                   :yin.k/op-id "op-1"
                   :yin.k/intent "intent-1"
                   :yin.k/value {:qty 2}}]
                 @fenced-writes))
        dedup (custody/make-notice-deduper)
        pack-addr (jing/segment-key [:cart-pack])
        n1 {:dao.star/address pack-addr :dao.star/arbitration arb :dao.star/content {:r 1}}]
    (testing "duplicate notices and wrong authority rejected cleanly"
      (is (= n1 (dedup arb n1)))
      (is (nil? (dedup arb n1)))
      (is (nil? (dedup arb (assoc n1 :dao.star/arbitration "forged-arb")))))
    (testing "wrong peer, oversized pack, module substitution, and non-server stream"
      (let [snapshot {:bindings {"s-cart" {:channel :ws-auth :generation 1 :digest "d"}}}
            small (jing/canonical-bytes {:qty 1})]
        (is (= :unauthorized-channel
               (get-in (custody/admit-return! {:snapshot snapshot :lineage "s-cart" :channel :ws-wrong
                                               :bytes small :max-bytes 1024})
                       [:error :dao.star/error])))
        (is (= :bytes
               (get-in (custody/admit-return! {:snapshot snapshot :lineage "s-cart" :channel :ws-auth
                                               :bytes small :max-bytes 2})
                       [:error :dao.star/budget])))
        (is (= :yin.k/unsatisfied
               (get-in (custody/fetch-missing-modules {:kernel :semantic
                                                       :missing-names ['unpinned.mod]
                                                       :policy-names ['unpinned.mod]
                                                       :pinned-modules {'cart.mod pack-addr}
                                                       :fetch-fn (fn [_] {:ok? true})})
                       [:error :yin.k/status])))
        (let [non-server-h (ring! 4)
              serve! (custody/make-delegated-serve {})]
          (is (nil? (serve! non-server-h)) "Non-server stream produces nil on serve! -> no successor offer"))))
    (testing "Gate 3 address check and projection visibility"
      (let [decision (content/decision-medium)
            history [{:lineage "s-cart" :position 0
                      :value (facts/export "s-cart" "occ-0" pack-addr k-own {:yin.k/modules {}})}]
            store {:get-bytes-fn (fn [_ _] nil)}]
        (content/publish-index! decision store 1 history)
        (let [snap (:dao.stream/value (stream/next decision (:dao.stream/cursor (stream/cursor decision :dao.stream/oldest))))]
          (is (true? (content/visible? snap 1 "s-cart" pack-addr)))
          (is (false? (content/visible? snap 1 "s-cart" (jing/segment-key [:other])))))))
    (testing "redacted ledger folds with unmodified ledger/fold-record"
      (let [r0 {:dao.space/transaction
                {:t 0
                 :datoms [[datom/first-user-id :yin.k/custody :yin.k/offered 0 datom/default-op]
                          [datom/first-user-id :yin.k/occurrence k-own 0 datom/default-op]
                          [datom/first-user-id :yin.k/id pack-addr 0 datom/default-op]
                          [datom/first-user-id :yin.k/policy :yin.k/exclusive 0 datom/default-op]
                          [datom/first-user-id :yin.k/medium :m 0 datom/default-op]
                          [datom/first-user-id :yin.k/baseline {:yin.k/occurrence k-own
                                                                :yin.k/kind :parked
                                                                :yin.k/arbitration {:dao.stream/identity arb}}
                           0 datom/default-op]]}}
            history [{:lineage "s-cart" :position 0
                      :value (facts/export "s-cart" "occ-0" pack-addr k-own {:yin.k/modules {}})}]
            red (custody/redact-ledger history "s-cart" [r0])
            proj (custody/fold-redacted-ledger arb (:records red))]
        (is (nil? (::ledger/defect proj)))
        (is (= 1 (:next-t proj)))))))
