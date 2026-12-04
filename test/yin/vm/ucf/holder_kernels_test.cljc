(ns yin.vm.ucf.holder-kernels-test
  (:require [clojure.test :refer [deftest is testing]]
            [dao.stream :as stream]
            [dao.stream.journal :as journal]
            [dao.stream.journal.file :as file-journal]
            [dao.stream.ringbuffer :as ring]
            [yin.vm :as vm]
            [yin.vm.debruijn.register :as register]
            [yin.vm.debruijn.stack :as stack]
            [yin.vm.engine :as engine]
            [yin.vm.semantic :as semantic]
            [yin.vm.semantic.layout :as layout]
            [yin.vm.semantic.layout-test :as layout-fixture]
            [yin.vm.semantic.safepoint-harness-test :as harness]
            [yin.vm.ucf.authority :as authority]
            [yin.vm.ucf.compose :as compose]
            [yin.vm.ucf.compose-test :as fixture]
            [yin.vm.ucf.holder.driver :as driver]
            [yin.vm.ucf.holder.export :as export]
            [yin.vm.ucf.holder.kernel :as kernel]
            [yin.vm.ucf.rows-support :as s]
            [yin.vm.values :as values]))


(def kinds [:register :stack :semantic])


(defn- ring-handle
  []
  (:dao.stream/handle (ring/create! {:dao.stream/type ring/transport-type
                                     ring/capacity-key 8})))


(defn- receiver-options
  [kind template]
  (case kind
    :semantic {:receiver template}
    {:kernel kind
     :semantic-template template
     :receiver (case kind
                 :register (register/create-vm {:bodies [] :instructions []})
                 :stack (stack/create-vm []))}))


(defn- source-options
  [kind config]
  (let [opts (receiver-options kind (:receiver config))]
    (if (= :semantic kind)
      config
      (let [m (:machine config)
            [space] (layout/machine-space m)]
        (merge config opts
               {:machine (layout/kernel-task m (:receiver opts))
                :kernel-space space})))))


(defn- competitor
  [w c kind]
  (let [{:keys [bytes address]} (get-in c [:holders "h1"])
        config (:source-config w)
        template (or (:semantic-template config) (:receiver config))]
    (compose/holder c "h2" (merge (select-keys config [:attach! :observe! :serve! :protection])
                                  (receiver-options kind template)
                                  {:bytes bytes :address address :fuel 1}))))


(deftest all-kernel-transfers
  (doseq [source kinds receiver kinds]
    (testing (str source " -> " receiver)
      (let [w (fixture/exclusive-world
                :source-options #(assoc (source-options source %) :candidacy-deferral {:s 20}))]
        (try
          (let [c (fixture/drive (:c w) "h1" (fixture/phase-of :proposing) 30)
                c (nth (iterate compose/step c) 4)
                _ (is (zero? (get-in c [:holders "h1" :proposals])))
                _ (reset! (:clock w) {:s 12})
                c (fixture/drive (competitor w c receiver) "h2" (fixture/phase-of :running) 30)]
            (is (zero? (get-in c [:holders "h1" :proposals])))
            (is (seq (get-in c [:holders "h2" :machine :wait-set])))
            (is (= :running (vm/gate-mode (get-in c [:holders "h2" :machine]))))
            (stream/append! (:prog w) :go)
            (let [c (fixture/drive c "h2" (fixture/phase-of :safepoint) 20)]
              (is (= :done (get-in c [:holders "h2" :machine :value])))
              (compose/close! (fixture/drive c "h2" (fixture/phase-of :exited) 40))))
          (finally (fixture/cleanup-world! w)))))))


(deftest competitor-release-ends-deferral
  (let [w (fixture/exclusive-world :source-options #(assoc % :candidacy-deferral {:s 20}))]
    (try
      (let [c (fixture/drive (:c w) "h1" (fixture/phase-of :proposing) 30)
            c (fixture/drive (competitor w c :stack) "h2" (fixture/phase-of :running) 30)
            winner (get-in c [:holders "h2" :lease])
            _ (is (zero? (get-in c [:holders "h1" :proposals])))
            c (update-in c [:holders "h2"] driver/stop)
            c (fixture/drive c "h1" (fixture/phase-of :running) 40)]
        (is (= {:s 1} @(:clock w)))
        (is (not= winner (get-in c [:holders "h1" :lease])))
        (is (seq (fixture/inbound-requests (get-in c [:inbounds "h2"]) :yin.k/release)))
        (is (empty? (fixture/inbound-requests (get-in c [:inbounds "h2"]) :yin.k/report)))
        (compose/close! c))
      (finally (fixture/cleanup-world! w)))))


(deftest deferral-survives-restart-and-expires-at-deadline
  (doseq [kind kinds]
    (testing (name kind)
      (let [w (fixture/exclusive-world
                :source-options #(assoc (source-options kind %) :candidacy-deferral {:s 20}))]
        (try
          (let [c (fixture/drive (:c w) "h1" (fixture/phase-of :proposing) 30)
                stored (get-in c [:holders "h1" :deferred])]
            (is (= {:s 21} (:yin.k/deadline stored)))
            (compose/close! c)
            (file-journal/close! (:backend w))
            (reset! (:clock w) {:s 20})
            (let [reopened (fixture/reopened-world w)]
              (try
                (let [c (nth (iterate compose/step (:c reopened)) 8)]
                  (is (= stored (get-in c [:holders "h1" :deferred])))
                  (is (empty? (fixture/inbound-requests (get-in c [:inbounds "h1"]) :yin.k/proposal)))
                  (reset! (:clock w) {:s 21})
                  (let [c (fixture/drive c "h1" (fixture/phase-of :running) 40)]
                    (is (= (:yin.k/occurrence stored) (get-in c [:holders "h1" :occurrence])))
                    (is (= 1 (get-in c [:holders "h1" :proposals])))))
                (finally (fixture/close-reconstruction! reopened)))))
          (finally (fixture/cleanup-world! w)))))))


(deftest fuel-resumes-at-the-next-instruction
  (doseq [kind kinds]
    (testing (name kind)
      (let [template (s/new-machine)
            m (s/load-ast template (s/then (s/lit :first) (s/lit :done)))
            native (when (not= :semantic kind) (receiver-options kind template))
            m (if native
                (kernel/configure (layout/kernel-task m (:receiver native)) native)
                m)
            once (kernel/run m 1)
            pc #(if native (:pc %) (get-in % [:control :pc]))]
        (is (= (inc (pc m)) (pc once)))
        (is (kernel/running? once))
        (is (false? (:halted? once)))
        (is (= :done (:value (nth (iterate #(kernel/run % 1) once) 12))))))))


(deftest native-active-export-is-a-running-subject
  (doseq [kind [:register :stack]]
    (testing (name kind)
      (let [w (fixture/exclusive-world
                :source-options
                (fn [config]
                  (->> (assoc config :machine (s/load-ast (s/new-machine) (s/lit :done)))
                       (source-options kind))))]
        (try
          (let [c (fixture/drive (:c w) "h1" #(some? (get-in % [:export :address])) 30)]
            (is (= :running (get-in c [:holders "h1" :export :kind])))
            (compose/close! (fixture/drive c "h1" (fixture/phase-of :exited) 40)))
          (finally (fixture/cleanup-world! w)))))))


(deftest native-source-refusals-precede-serving
  (doseq [kind [:stack :register]]
    (testing (name kind)
      (harness/scoped
        (fn []
          (let [template (harness/on-lane :semantic harness/machine)
                m (harness/on-lane kind #(:machine (layout-fixture/free-closure-world)))
                configure #(kernel/configure %1 {:kernel kind :kernel-space %2
                                                 :semantic-template template})
                n (atom 0)
                serve! (fn [_] (swap! n inc))
                space (harness/kernel-space m)
                ax (layout-fixture/projected (s/lam ['x] (s/v 'x)))
                ay (layout-fixture/projected (s/lam ['y] (s/v 'y)))]
            (doseq [[machine expected]
                    [[(configure m (layout/space [ax ay])) [:yin.k/non-portable :ambiguous-image]]
                     [(configure m space) [:yin.k/non-portable :free-env-value]]
                     [(configure (assoc m :installs {'demo {:phase :running}}) space)
                      [:yin.k/unsupported :installs]]]]
              (let [{fenced :machine record :record} (export/enter machine)
                    result (export/prepare fenced record serve! nil (:source-index (harness/lift-opts)))]
                (is (= expected ((juxt :yin.k/status :yin.k/kind) result)) (pr-str result))
                (is (zero? @n))))))))))


(deftest native-export-refuses-a-foreign-procedure-before-remint
  (doseq [kind [:stack :register] location [:store :window]]
    (testing (str kind " " location)
      (let [proc (s/lam ['v] (s/v 'v))
            ast (case location
                  :store proc
                  :window (s/app proc (s/lit :done)))
            template (s/new-machine)
            src (s/load-ast template ast)
            opts (receiver-options kind template)
            native (layout/kernel-task src (:receiver opts))
            slots (case kind :stack :stack :register :registers)
            native (case location :store (vm/run native) :window (vm/step native))
            [space] (layout/machine-space src)
            closure (case location
                      :store (:value native)
                      :window (some #(when (values/closure? %) %) (get native slots)))
            foreign (values/closure (:owner (s/new-machine)) (values/payload closure))
            h (ring-handle)
            [ref native] (engine/attach-resource native h)
            replace-closure (fn [m c]
                              (case location
                                :store (assoc-in m [:store 'f] c)
                                :window (update m slots #(mapv (fn [v] (if (identical? closure v) c v)) %))))
            machine (kernel/configure (assoc-in native [:store 'r] ref)
                                      (assoc opts :kernel-space space))
            {:keys [machine record]} (export/enter machine)
            served (atom [])
            serve! (fn [handle]
                     (swap! served conj handle)
                     (let [{:dao.stream/keys [identity descriptor]} (stream/descriptor handle)]
                       {:dao.stream/identity identity :dao.stream/channel descriptor}))
            prepare #(export/prepare % record serve!
                                     nil @s/source-index)
            result (prepare (replace-closure machine foreign))]
        (is (values/closure? closure))
        (is (values/owned-by? closure (:owner native)))
        (is (not (values/owned-by? foreign (:owner native))))
        (is (= [:yin.k/non-portable :foreign-value] ((juxt :yin.k/status :yin.k/kind) result)))
        (is (empty? @served))
        (is (= :ok (:status (prepare (replace-closure machine closure)))))
        (is (= [h] @served))))))


(deftest native-receiver-refusals-precede-attachment
  (doseq [[expected build] [[:ambiguous-image layout-fixture/alpha-world]
                            [:free-env-value layout-fixture/free-closure-world]
                            [:retained-ffi #(harness/retained-ffi identity)]
                            [:installs #(harness/installing identity false :blocked)]
                            [:installs #(harness/linking identity false false)]
                            [:installs #(harness/linking identity false true)]]
          kind [:stack :register]]
    (testing (str kind " refuses " expected)
      (harness/scoped
        (fn []
          (let [world (harness/on-lane :semantic build)
                {:keys [toy serve!]} (harness/served (or (:surfaces world) #{:reader}))
                wire (harness/lane-lift (:machine world) serve!)
                {:keys [attach! count]} (harness/recording-attacher toy)
                template (harness/on-lane :semantic harness/machine)
                opts (receiver-options kind template)
                receiver (kernel/configure (:receiver opts) opts)
                result (harness/error #(kernel/lower-task receiver wire attach! {}))]
            (is (= [:yin.k/unsupported expected] ((juxt :yin.k/status :yin.k/kind) result))
                (pr-str result))
            (is (zero? @count))))))))


(deftest stack-accepts-a-primitive-in-the-run-window
  (harness/scoped
    (fn []
      (let [template (harness/on-lane :semantic harness/machine)
            m (-> template
                  (harness/load-program (s/app (s/v '+) (s/lit 1) (s/lit 41)))
                  (semantic/run-fuel 1))
            wire (harness/lane-lift m (constantly nil))
            attaches (atom 0)
            attach! (fn [_] (swap! attaches inc))
            receiver #(let [native (harness/on-lane % harness/machine)]
                        (kernel/configure native {:kernel % :semantic-template template}))
            error (harness/error #(kernel/lower-task (receiver :register) wire attach! {}))]
        (is (= [:yin.k/unsupported :continuation-registers] ((juxt :yin.k/status :yin.k/kind) error)))
        (is (= [:run 0 :window] (vec (take 3 (:yin.k/path error)))))
        (is (zero? @attaches))
        (let [stack (kernel/lower-task (receiver :stack) wire attach! {})]
          (is (= 42 (:value (vm/run stack)))))))))


(deftest remote-entry-and-reclamation
  (let [w (fixture/exclusive-world :source-options #(assoc % :candidacy-deferral {:s 20}))
        frames (atom {})
        journals (compose/memory-journals frames)]
    (try
      (let [c (fixture/drive (:c w) "h1" (fixture/phase-of :proposing) 30)
            occurrence (get-in c [:holders "h1" :occurrence])
            c (compose/remote-holder c "remote" {})
            append (stream/append! (get-in c [:inbounds "remote"])
                                   {:yin.k/request :yin.k/proposal
                                    :yin.k/request-id [:remote occurrence]
                                    :yin.k/occurrence occurrence
                                    :dao.lease/proposal "candidate-proposal"})
            c (nth (iterate compose/control-step c) 10)
            projection (authority/projection (:authority c))
            lease (get-in projection [:occurrences occurrence :dao.lease/lease])]
        (is (some? (get-in c [:fronts "remote"])))
        (is (some? (get-in c [:inbounds "remote"])))
        (is (some? (get-in c [:reply-journals "remote" :journal])))
        (is (nil? (get-in c [:holders "remote"])))
        (is (nil? (get-in c [:progress "remote"])))
        (is (= :dao.stream/ok (:dao.stream/outcome append)))
        (is (= "remote" (get-in projection [:leases lease :dao.lease/holder])))
        (compose/close! c))
      ((:progress-backend! journals) "candidate")
      ((:reply-backend! journals) "candidate")
      (is (thrown? #?(:clj Exception :cljs js/Error :cljd Object)
            (compose/reclaim-journals! journals "candidate" (constantly false))))
      (is (= 2 (count @frames)))
      (is (= :dao.stream/ok (:dao.stream/outcome
                              (compose/reclaim-journals! journals "candidate" #{"candidate"}))))
      (is (empty? @frames))
      (finally (fixture/cleanup-world! w)))))


(deftest exclusive-fronts-refuse-a-shared-inbound-identity
  (let [w (fixture/exclusive-world)
        h (ring-handle)
        {:dao.stream/keys [identity descriptor]} (stream/descriptor h)
        alias (:dao.stream/handle (ring/attach! {identity h} descriptor))]
    (try
      (let [c (:c w)]
        (is (thrown-with-msg? #?(:clj Exception :cljs js/Error :cljd Object)
                              #"inbound stream identity unique"
              (compose/remote-holder c "remote" {:inbound (:inbound w)})))
        (let [c (compose/remote-holder c "remote" {:inbound h})]
          (try
            (is (some? alias))
            (is (not (identical? h alias)))
            (is (thrown-with-msg? #?(:clj Exception :cljs js/Error :cljd Object)
                                  #"inbound stream identity unique"
                  (compose/remote-holder c "remote-2" {:inbound alias})))
            (is (thrown-with-msg? #?(:clj Exception :cljs js/Error :cljd Object)
                                  #"inbound stream identity unique"
                  (compose/source c "local-2" (assoc (:source-config w) :inbound alias))))
            (finally (compose/close! c)))))
      (finally (fixture/cleanup-world! w)))))


(deftest file-reclamation-requires-retirement-and-closed-journals
  (let [root (fixture/temp-dir)
        journals (compose/file-journals root {:reclaimable? true})
        side (fn [kind] (get journals (keyword (str (name kind) "-backend!"))))
        candidate "retired-candidate"
        open! (fn [kind] ((side kind) candidate))
        retired-and-fenced? #{candidate}]
    (try
      (doseq [kind [:progress :reply]]
        (let [backend (open! kind)]
          (try
            (let [j (:dao.stream/handle (journal/open! backend nil))]
              (is (= :dao.stream/ok (:dao.stream/outcome (stream/append! j {:kind kind}))))
              (when (= :progress kind)
                (is (= :locked (:dao.stream.journal/defect
                                 (compose/reclaim-journals! journals candidate retired-and-fenced?))))))
            (finally (file-journal/close! backend)))))
      (is (thrown? #?(:clj Exception :cljs js/Error :cljd Object)
            (compose/reclaim-journals! journals candidate (constantly false))))
      (is (= :dao.stream/ok (:dao.stream/outcome
                              (compose/reclaim-journals! journals candidate retired-and-fenced?))))
      (doseq [kind [:progress :reply]]
        (let [backend (open! kind)]
          (try
            (let [j (:dao.stream/handle (journal/open! backend nil))
                  cursor (:dao.stream/cursor (stream/cursor j :dao.stream/oldest))]
              (is (= :dao.stream/blocked (:dao.stream/outcome (stream/next j cursor)))))
            (finally (file-journal/close! backend)))))
      (finally (fixture/cleanup-dir! root)))))


(deftest candidate-journal-paths-keep-typed-identities-apart
  (let [root (fixture/temp-dir)
        legacy (compose/file-journals root)
        candidate (compose/file-journals root {:reclaimable? true})
        reopened (compose/file-journals root {:reclaimable? true})
        with-journal (fn [substrate holder use]
                       (let [backend ((:progress-backend! substrate) holder)]
                         (try (use (:dao.stream/handle (journal/open! backend nil)))
                              (finally (file-journal/close! backend)))))]
    (try
      (doseq [[substrate holder v] [[legacy "abc" :legacy] [candidate "abc" :live]
                                    [candidate 'abc :retired] [candidate "ABC" :uppercase]]]
        (is (= :dao.stream/ok
               (with-journal substrate holder
                 #(:dao.stream/outcome
                    (stream/append! % {:yin.k/journal :yin.k/minted
                                       :yin.k/role :yin.k/first
                                       :yin.k/header {}
                                       :yin.k/occurrence v}))))))
      (is (thrown? #?(:clj Exception :cljs js/Error :cljd Object)
            (compose/reclaim-journals! legacy 'abc #{'abc})))
      (is (= :dao.stream/ok (:dao.stream/outcome
                              (compose/reclaim-journals! reopened 'abc #{'abc}))))
      (doseq [[substrate holder expected] [[legacy "abc" [:legacy]] [reopened "abc" [:live]]
                                           [reopened 'abc []] [reopened "ABC" [:uppercase]]]]
        (is (= expected (mapv :yin.k/occurrence (with-journal substrate holder driver/journal-records)))))
      (finally (fixture/cleanup-dir! root)))))
