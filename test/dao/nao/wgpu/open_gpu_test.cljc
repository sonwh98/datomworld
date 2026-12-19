(ns dao.nao.wgpu.open-gpu-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [dao.nao.wgpu :as wgpu]
            [dao.stream :as stream]
            [dao.stream.ringbuffer :as ring]))


(def ^:private spec {:backend :mock})
(def ^:private admission {:max-fact-bytes 131072 :max-diagnostic-bytes 4096})


(defn- outcome
  [result]
  (:dao.stream/outcome result))


(defn- kind
  [read]
  (get-in read [:dao.stream/value :dao.nao.wgpu/event]))


(defn- fixture-constructor
  [event]
  (fn [_ {:keys [writer owned?]}]
    (let [gpu (reify
                stream/IDaoStreamClosable
                (close!
                  [_]
                  (stream/append! writer {:dao.nao.wgpu/event :dao.nao.wgpu/closed})
                  (when owned? (stream/close! writer))
                  (stream/ok-result)))]
      (stream/append! writer event)
      (when (= :dao.nao.wgpu/lost (:dao.nao.wgpu/event event))
        (stream/close! gpu))
      (stream/ok-result {:dao.stream/handle gpu}))))


(deftest constructor-deposit-is-visible-from-the-pre-minted-cursor
  (doseq [event [:dao.nao.wgpu/ready :dao.nao.wgpu/lost]]
    (testing (name event)
      (let [value {:dao.nao.wgpu/device "fixture" :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/event event}
            create! (fixture-constructor value)
            shared (:dao.stream/handle (ring/create! {:dao.stream/type ring/transport-type ring/capacity-key 16}))
            descriptor (:dao.stream/descriptor (stream/descriptor shared))
            attach! (ring/make-attacher {(:dao.stream/identity descriptor) shared})
            reader-a (:dao.stream/handle (attach! descriptor))
            reader-b (:dao.stream/handle (attach! descriptor))
            override {:writer shared :admission admission}
            opened (wgpu/open-with! (assoc spec :facts (assoc override :reader reader-a)) nil create!)
            {:keys [gpu facts cursor]} opened
            peer-value (assoc value :dao.nao.wgpu/device "peer")
            peer (wgpu/open-with! (assoc spec :facts (assoc override :reader reader-b))
                                  nil (fixture-constructor peer-value))
            first-read (stream/next facts cursor)
            peer-read (stream/next (:facts peer) (:cursor peer))
            second-read (stream/next (:facts peer) cursor)
            ;; Explicit reversed-order control on the same constructor.
            {:keys [writer reader]} (wgpu/create-default-facts!)
            control (create! spec {:writer writer :owned? false})
            minted (:dao.stream/cursor (stream/cursor reader :dao.stream/newest))]
        (is (= :dao.stream/ok (outcome opened)))
        (is (= :dao.stream/ok (outcome peer)))
        (is (not (identical? facts (:facts peer))))
        (is (= value (:dao.stream/value first-read)))
        (is (= peer-value (:dao.stream/value peer-read)))
        (is (= first-read second-read))
        (is (= :dao.stream/blocked (outcome (stream/next reader minted))))
        (when (= event :dao.nao.wgpu/ready)
          (stream/close! gpu)
          (stream/close! (:gpu peer))
          (stream/close! (:dao.stream/handle control)))
        (stream/close! reader-a)
        (stream/close! reader-b)
        (stream/close! shared)
        (stream/close! writer)))))


(deftest open-failures-preserve-outcomes-and-respect-ownership
  (let [calls (atom 0)
        create! (fn [_ _] (swap! calls inc))
        failure (stream/outcome-result :dao.stream/transport-error {:detail :fixture})
        mint-failure (stream/outcome-result :dao.stream/refused {:detail :fixture})
        reader (reify
                 stream/IDaoStreamReader
                 (cursor
                   [_ anchor]
                   (is (= :dao.stream/newest anchor))
                   mint-failure)

                 (next [_ _] (stream/outcome-result :dao.stream/blocked)))
        owned (wgpu/create-default-facts!)
        caller (wgpu/create-default-facts!)
        failed-create (wgpu/create-default-facts!)]
    (is (identical? failure (wgpu/open-with! spec (constantly failure) create!)))
    (is (identical? mint-failure (wgpu/open-with! spec #(assoc owned :reader reader) create!)))
    (is (identical? mint-failure
                    (wgpu/open-with! (assoc spec :facts (assoc caller :reader reader)) nil create!)))
    (is (= 0 @calls))
    (is (= :dao.stream/closed (outcome (stream/append! (:writer owned) {}))))
    (is (= :dao.stream/ok (outcome (stream/append! (:writer caller) {}))))
    (is (identical? failure
                    (wgpu/open-with! spec (constantly failed-create) (fn [_ _] failure))))
    (is (= :dao.stream/closed (outcome (stream/append! (:writer failed-create) {}))))
    (stream/close! (:writer caller))))


(deftest selection-validation-and-static-backends
  (doseq [selection [nil '(1) {} {:backend :unknown} (assoc spec :power :default)
                     (assoc spec :features [:feature]) (assoc spec :limits {:limit -1})
                     (assoc spec :surface :unbound) (assoc spec :facts {:writer nil})
                     (assoc spec :budgets {:max-in-flight 0})
                     {:backend :headless :surfaces {:main :canvas}}
                     {:backend :headless :surface :main}]]
    (is (= :dao.stream/invalid-spec (outcome (wgpu/open-gpu! selection)))))
  (doseq [backend [:webgpu :wgpu-rs :headless]]
    (is (= :dao.stream/not-found (outcome (wgpu/open-gpu! {:backend backend}))))))


(defn- buffer-command
  [size]
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource
   :dao.nao.wgpu/id :source :dao.nao.wgpu/action :put :dao.nao.wgpu/kind :buffer
   :dao.nao.wgpu/size [size 0] :dao.nao.wgpu/next-revision [1 0]
   :dao.nao.wgpu/usage #{:copy-src :copy-dst}})


(defn- readback-command
  [size]
  {:dao.nao.wgpu/op :dao.nao.wgpu/readback
   :dao.nao.wgpu/source {:resource :source :generation 1 :revision [1 0]
                         :offset [0 0] :size [size 0]}})


(defn- drain
  [reader cursor]
  (loop [cursor cursor events []]
    (let [read (stream/next reader cursor)]
      (if (= :dao.stream/ok (outcome read))
        (recur (:dao.stream/cursor read) (conj events (kind read)))
        [events (outcome read)]))))


(deftest fresh-mock-identity-and-close-through-tail
  (let [{:keys [gpu facts cursor]} (wgpu/open-gpu! spec)
        peer (wgpu/open-gpu! (assoc spec :surface :main :surfaces {:main :canvas}
                                    :budgets {:device-bytes 65536}))
        descriptor (stream/descriptor gpu)
        ready (stream/next facts cursor)]
    (is (= #{:writer :closable} (stream/declared-surfaces gpu)))
    (is (= :local/wgpu-facts (get-in (stream/descriptor facts) [:dao.stream/descriptor :dao.stream/type])))
    (is (not= (:dao.stream/identity descriptor) (:dao.stream/identity (stream/descriptor (:gpu peer)))))
    (is (not= (stream/descriptor facts) (stream/descriptor (:facts peer))))
    (is (= :dao.nao.wgpu/ready (kind ready)))
    (is (= (:dao.stream/identity descriptor) (get-in ready [:dao.stream/value :dao.nao.wgpu/device])))
    (is (= [536870912 0] (get-in ready [:dao.stream/value :dao.nao.wgpu/budget-bytes])))
    (is (= [65536 0] (get-in (stream/next (:facts peer) (:cursor peer))
                             [:dao.stream/value :dao.nao.wgpu/budget-bytes])))
    (is (= :dao.stream/cursor-mismatch (outcome (stream/next facts (:cursor peer)))))
    (is (= :dao.stream/ok (outcome (stream/append! gpu (buffer-command 256)))))
    (is (= :dao.stream/ok (outcome (stream/close! gpu))))
    (is (= :dao.stream/ok (outcome (stream/close! gpu))))
    (is (= descriptor (stream/descriptor gpu)))
    (is (= :dao.stream/closed (outcome (stream/append! gpu (buffer-command 256)))))
    (is (= [[:dao.nao.wgpu/ready :dao.nao.wgpu/dispatched :dao.nao.wgpu/submitted
             :dao.nao.wgpu/completed :dao.nao.wgpu/closed]
            :dao.stream/end]
           (drain facts cursor)))
    (stream/close! (:gpu peer))))


(deftest caller-facts-remain-open-and-failed-deposit-fences-the-mock
  (let [ring (:dao.stream/handle (ring/create! {:dao.stream/type ring/transport-type ring/capacity-key 16}))
        override {:reader ring :writer ring :admission admission}
        {:keys [gpu cursor]} (wgpu/open-gpu! (assoc spec :facts override))]
    (is (= :dao.stream/ok (outcome (stream/close! gpu))))
    (is (= [[:dao.nao.wgpu/ready :dao.nao.wgpu/closed] :dao.stream/blocked] (drain ring cursor)))
    (is (= :dao.stream/ok (outcome (stream/append! ring {:other :writer}))))
    (let [{gpu :gpu} (wgpu/open-gpu! (assoc spec :facts override))]
      (stream/close! ring)
      (is (= :dao.stream/transport-error (outcome (stream/append! gpu (buffer-command 256)))))
      (is (= :dao.stream/closed (outcome (stream/append! gpu (buffer-command 256))))))))


(deftest default-entry-eviction-yields-a-recovery-cursor
  (let [{:keys [gpu facts cursor]} (wgpu/open-gpu! spec)]
    ;; Each distinct buffer put emits three facts. Wrap the 64-entry ring.
    (dotimes [i 23]
      (stream/append! gpu (assoc (buffer-command 256) :dao.nao.wgpu/id [:other i])))
    (let [gap (stream/next facts cursor)]
      (is (= :dao.stream/gap (outcome gap)))
      (is (= (:dao.stream/cursor (stream/cursor facts :dao.stream/oldest)) (:dao.stream/cursor gap)))
      (is (= :dao.stream/ok (outcome (stream/next facts (:dao.stream/cursor gap))))))
    ;; An observer's gap does not release custody. The driver owns teardown.
    (is (= :dao.stream/ok (outcome (stream/append! gpu (buffer-command 256)))))
    (let [tail (:dao.stream/cursor (stream/cursor facts :dao.stream/newest))]
      (is (= :dao.stream/blocked (outcome (stream/next facts tail))))
      (stream/close! gpu)
      (is (= [[:dao.nao.wgpu/closed] :dao.stream/end] (drain facts tail))))))


(deftest oversized-diagnostic-deposits-a-bounded-detail
  (let [{:keys [reader] :as destination} (wgpu/create-default-facts!)
        cursor (:dao.stream/cursor (stream/cursor reader :dao.stream/newest))
        diagnostic {:dao.nao.wgpu/event :dao.nao.wgpu/diagnostic
                    :dao.nao.wgpu/device "fixture" :dao.nao.wgpu/epoch 1
                    :dao.nao.wgpu/reason :validation
                    :dao.nao.wgpu/detail (str/join (repeat 4200 "a"))}]
    (is (true? (wgpu/deposit! destination diagnostic)))
    (let [retained (stream/next reader cursor)
          bounded (assoc diagnostic :dao.nao.wgpu/detail :dao.nao.wgpu/detail-omitted)]
      ;; The default writer independently enforces the declared diagnostic limit.
      (is (= :dao.stream/ok (outcome retained)))
      (is (= bounded (:dao.stream/value retained)))
      (is (false? (boolean (wgpu/deposit! (assoc-in destination [:admission :max-diagnostic-bytes] 1)
                                          diagnostic))))
      (is (= :dao.stream/blocked (outcome (stream/next reader (:dao.stream/cursor retained))))))
    (stream/close! (:writer destination))))


(deftest default-payload-eviction-and-readback-admission
  (let [{:keys [writer reader]} (wgpu/create-default-facts!)
        cursor (:dao.stream/cursor (stream/cursor reader :dao.stream/newest))
        payload (str/join (repeat 1100 (str/join (repeat 100 "a"))))
        fact {:dao.nao.wgpu/event :dao.nao.wgpu/readback-ready :dao.nao.wgpu/data payload}]
    (dotimes [_ 5] (is (= :dao.stream/ok (outcome (stream/append! writer fact)))))
    (is (= :dao.stream/gap (outcome (stream/next reader cursor))))
    (is (= :dao.stream/invalid-value
           (outcome (stream/append! writer (update fact :dao.nao.wgpu/data str payload)))))
    (is (= :dao.stream/invalid-value
           (outcome (stream/append! writer (assoc fact :dao.nao.wgpu/event :dao.nao.wgpu/diagnostic)))))
    (stream/close! writer))
  (let [{:keys [gpu facts cursor]} (wgpu/open-gpu! spec)]
    (stream/append! gpu (buffer-command 131072))
    (let [tail (:dao.stream/cursor (stream/cursor facts :dao.stream/newest))]
      (is (= :dao.stream/ok (outcome (stream/append! gpu (readback-command 131072)))))
      (is (= [[:dao.nao.wgpu/refused] :dao.stream/blocked] (drain facts tail)))
      (is (= :capacity (get-in (stream/next facts tail) [:dao.stream/value :dao.nao.wgpu/reason]))))
    (is (= :dao.stream/ok (outcome (stream/append! gpu (readback-command 4)))))
    (is (= :dao.nao.wgpu/readback-ready (last (first (drain facts cursor)))))
    (stream/close! gpu)))
