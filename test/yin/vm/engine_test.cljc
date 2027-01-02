(ns yin.vm.engine-test
  (:require [clojure.test :refer [deftest is testing]]
            [dao.jing :as jing]
            [dao.stream :as stream]
            [yin.vm :as vm]
            [yin.vm.semantic :as sr]
            [yin.vm.semantic.code :as code]
            [yin.vm.engine :as engine]
            [yin.vm.ffi :as ffi]
            [yin.vm.module :as module]
            [yin.vm.test-utils :as tu]))


(defn- throws?
  "True when thunk throws. `thrown?` needs a literal class name, which differs
   per host; a thunk keeps the corpus host-neutral."
  [thunk]
  (try (thunk) false
       (catch #?(:clj Exception :cljs js/Error :cljd Object) _ true)))


(defn- throws-ex-data
  "The ex-data of the error `thunk` throws, or nil. Same host-neutral
   thunk shape as `throws?`."
  [thunk]
  (try (thunk) nil
       (catch #?(:clj Exception :cljs js/Error :cljd Object) e
         (or (ex-data e) {}))))


(defn- state
  ([] (state {}))
  ([opts] (vm/empty-state (merge {:make-stream tu/make-stream,
                                  :capability-secret tu/secret} opts))))


(def ^:private park-entry-fns
  {:stream/put (fn [_s _e r] {:reason :put, :stream-id (:stream-id r)}),
   :stream/next (fn [_s _e r]
                  {:reason :next,
                   :cursor-ref (:cursor-ref r),
                   :stream-id (:stream-id r)})})


(def ^:private effect-opts {:park-entry-fns park-entry-fns})


(defn- make-stream-effect
  [s m]
  (let [r (engine/handle-effect s (module/make-effect :stream/make m) effect-opts)]
    [(:value r) (:state r)]))


(defn- cursor-effect
  [s sref]
  (let [r (engine/handle-effect s (module/make-effect :stream/cursor {:stream sref}) effect-opts)]
    [(:value r) (:state r)]))


;; =============================================================================
;; Seals and owner tags are BLAKE3
;; =============================================================================

(deftest seal-is-blake3-test
  (testing "a reference's seal is the BLAKE3 content-hash of the seal
            tuple under the task's secret, not the SHA-256 one"
    (let [ref (engine/issue-ref (state) :stream-ref :stream-0)
          tuple [:yin.k/seal tu/secret :stream-ref :stream-0]]
      (is (= (jing/content-hash tuple {:algorithm :blake3}) (:seal ref)))
      (is (not= (jing/content-hash tuple {:algorithm :sha256}) (:seal ref))))))


(deftest owner-tag-is-blake3-test
  (testing "the task's owner tag is the BLAKE3 content-hash of its secret,
            not the SHA-256 one"
    (let [owner (:owner (state))
          tuple [:yin.k/owner tu/secret]]
      (is (= (jing/content-hash tuple {:algorithm :blake3}) owner))
      (is (not= (jing/content-hash tuple {:algorithm :sha256}) owner)))))


;; =============================================================================
;; The host supplies streams
;; =============================================================================

(deftest stream-make-uses-the-supplied-constructor-test
  (testing ":stream/make calls :make-stream and holds the handle in the
            private resources table, answering a sealed reference"
    (let [[ref s'] (make-stream-effect (state) {:capacity 4})]
      (is (= {:type :stream-ref, :id :stream-0} (dissoc ref :seal)))
      (is (string? (:seal ref)))
      (is (stream/writer? (get (:resources s') :stream-0)))
      (is (not (contains? (:store s') :stream-0))
          "no store instruction can reach the handle")))
  (testing "A nil capacity takes the VM default, so both paths agree"
    (let [seen (atom nil)
          make (fn [c] (reset! seen c) (tu/make-stream c))
          [_ _] (make-stream-effect (state {:make-stream make})
                                    {:capacity nil})]
      (is (= vm/default-stream-capacity @seen))))
  (testing "Without :make-stream the effect is unsupported and says so"
    (let [bare (vm/empty-state {:capability-secret tu/secret})]
      (is (nil? (:make-stream bare)))
      (is (throws? (fn [] (make-stream-effect bare {:capacity 4}))))))
  (testing "Without a capability secret no reference is issued and no
            stream is created"
    (let [made (atom 0)
          make (fn [c] (swap! made inc) (tu/make-stream c))
          secretless (vm/empty-state {:make-stream make})
          ;; construction made the FFI pair
          before @made]
      (is (= :no-capability-secret
             (:reason (throws-ex-data
                        #(make-stream-effect secretless {:capacity 4})))))
      (is (= before @made)))))


;; =============================================================================
;; Cursors are opaque
;; =============================================================================

(deftest cursor-entries-carry-an-opaque-cursor-test
  (testing ":stream/cursor mints against the stream rather than fabricating"
    (let [[sref s0] (make-stream-effect (state) {:capacity 4})
          [ref s1] (cursor-effect s0 sref)
          entry (get (:resources s1) :cursor-1)]
      (is (= {:type :cursor-ref, :id :cursor-1} (dissoc ref :seal)))
      (is (string? (:seal ref)))
      (is (= :stream-0 (:stream-id entry)))
      (is (contains? entry :cursor))
      (is (not (contains? entry :position))
          "There is no position and no seek")))
  (testing "A non-ok mint outcome fails the handler rather than being ignored"
    (let [refusing (reify
                     stream/IDaoStreamReader
                     (cursor
                       [_ _]
                       {:dao.stream/outcome
                        :dao.stream/transport-error})

                     (next
                       [_ _]
                       {:dao.stream/outcome
                        :dao.stream/transport-error}))
          [sref s0] (engine/attach-resource (state) refusing)]
      (is (throws? (fn []
                     (cursor-effect s0 sref)))))))


(deftest next-advances-to-the-returned-successor-test
  (let [[sref s0] (make-stream-effect (state) {:capacity 4})
        [cursor-ref s1] (cursor-effect s0 sref)
        handle (get (:resources s1) :stream-0)
        next-eff (module/make-effect :stream/next {:cursor cursor-ref})]
    (testing "An empty open stream parks the reader"
      (let [r (engine/handle-effect s1 next-eff effect-opts)
            entry (first (:wait-set (:state r)))]
        (is (true? (:blocked? r)))
        (is (= :yin/blocked (:value r)))
        (is (= :next (:reason entry)))
        (is (= :stream-0 (:stream-id entry)))
        (is (= cursor-ref (:cursor-ref entry)))))
    (stream/append! handle :a)
    (testing "A value advances the cursor cell to the exact successor"
      (let [before (get-in s1 [:resources :cursor-1 :cursor])
            r (engine/handle-effect s1 next-eff effect-opts)
            after (get-in r [:state :resources :cursor-1 :cursor])]
        (is (false? (:blocked? r)))
        (is (= :a (:value r)))
        (is (not= before after))))
    (testing "A closed and drained stream ends with nil, as v1 did"
      (let [r (engine/handle-effect s1 next-eff effect-opts)
            s2 (:state r)]
        (stream/close! handle)
        (is (nil? (:value (engine/handle-effect s2 next-eff effect-opts))))))))


(deftest gap-is-a-value-the-program-sees-test
  (testing "Eviction surfaces as :dao.stream/gap at the reader's cursor"
    (let [[sref s0] (make-stream-effect (state) {:capacity 2})
          [cursor-ref s1] (cursor-effect s0 sref)
          handle (get (:resources s1) :stream-0)]
      (dotimes [n 5] (stream/append! handle n))
      (let [r (engine/handle-effect s1
                                    (module/make-effect :stream/next {:cursor cursor-ref})
                                    effect-opts)]
        (is (= :dao.stream/gap (:value r)))
        (is (not= (get-in s1 [:resources :cursor-1 :cursor])
                  (get-in r [:state :resources :cursor-1 :cursor]))
            "A gap advances to the recovery cursor")))))


;; =============================================================================
;; Append outcomes
;; =============================================================================

(deftest put-is-total-over-append-outcomes-test
  (let [[sref s0] (make-stream-effect (state) {:capacity 2})
        effect (module/make-effect :stream/put {:stream sref, :val 1})]
    (testing "ok returns the appended value"
      (is (= 1 (:value (engine/handle-effect s0 effect effect-opts)))))
    (testing "closed is an error naming its outcome, as v1's throw was"
      (stream/close! (get (:resources s0) :stream-0))
      (is (throws? (fn [] (engine/handle-effect s0 effect effect-opts)))))
    (testing "An unknown stream reference is refused as forged"
      (let [forged (module/make-effect :stream/put
                                       {:stream {:type :stream-ref, :id :nope},
                                        :val 1})]
        (is (= :forged-resource-reference
               (:reason (throws-ex-data
                          #(engine/handle-effect s0 forged effect-opts)))))))))


(deftest refused-append-answers-are-shaped-refusals-test
  (testing "refused is the effect's shaped refusal value, not a throw"
    (let [refusing (reify stream/IDaoStreamWriter
                     (append! [_ _] {:dao.stream/outcome :dao.stream/refused}))
          [sref s0] (engine/attach-resource (state) refusing)
          r (engine/handle-effect s0
                                  (module/make-effect :stream/put {:stream sref, :val 1})
                                  effect-opts)]
      (is (= {:status :refused
              :outcome :dao.stream/refused
              :stream-id :stream-0}
             (:value r))
          "the program reads the refusal as data, poll-link-response's shape")
      (is (false? (:blocked? r)) "a refusal parks nothing")
      (is (empty? (:wait-set (:state r))) "a refusal parks nothing")))
  (testing "an outcome outside this contract version is treated as refused"
    (let [quantum (reify stream/IDaoStreamWriter
                    (append!
                      [_ _]
                      {:dao.stream/outcome
                       :dao.stream/quantum-flux}))
          [sref s0] (engine/attach-resource (state) quantum)
          r (engine/handle-effect s0
                                  (module/make-effect :stream/put {:stream sref, :val 1})
                                  effect-opts)]
      (is (= {:status :refused
              :outcome :dao.stream/quantum-flux
              :stream-id :stream-0}
             (:value r))
          "an unrecognized outcome is a newer contract, not a defect")))
  (testing "the declared append defects still throw, as v1 did"
    (let [defective (reify stream/IDaoStreamWriter
                      (append!
                        [_ _]
                        {:dao.stream/outcome :dao.stream/invalid-value}))
          [sref s0] (engine/attach-resource (state) defective)]
      (is (throws?
            (fn []
              (engine/handle-effect
                s0
                (module/make-effect :stream/put {:stream sref, :val 1})
                effect-opts)))))))


(defn- scripted-reader-handle
  "A reader that mints `::at` and answers every `next` with `result`."
  [result]
  (reify stream/IDaoStreamReader
    (cursor
      [_ _]
      {:dao.stream/outcome :dao.stream/ok, :dao.stream/cursor ::at})

    (next [_ _] result)))


(deftest refused-read-answers-are-shaped-refusals-test
  (testing "refused is the effect's shaped refusal value, not a throw"
    (let [[sref s0] (engine/attach-resource
                      (state)
                      (scripted-reader-handle
                        {:dao.stream/outcome :dao.stream/refused}))
          [cursor-ref s1] (cursor-effect s0 sref)
          r (engine/handle-effect s1
                                  (module/make-effect :stream/next {:cursor cursor-ref})
                                  effect-opts)]
      (is (= {:status :refused
              :outcome :dao.stream/refused
              :stream-id :stream-0
              :cursor-id :cursor-1}
             (:value r))
          "the program reads the refusal as data")
      (is (= ::at (get-in (:state r) [:resources :cursor-1 :cursor]))
          "a refused read never moves the cursor cell")))
  (testing "an outcome outside this contract version is treated as refused"
    (let [[sref s0] (engine/attach-resource
                      (state)
                      (scripted-reader-handle
                        {:dao.stream/outcome :dao.stream/quantum-flux}))
          [cursor-ref s1] (cursor-effect s0 sref)
          r (engine/handle-effect s1
                                  (module/make-effect :stream/next {:cursor cursor-ref})
                                  effect-opts)]
      (is (= {:status :refused
              :outcome :dao.stream/quantum-flux
              :stream-id :stream-0
              :cursor-id :cursor-1}
             (:value r))
          "an unrecognized outcome is a newer contract, not a defect")))
  (testing "the declared read defects still throw, as v1 did"
    (let [[sref s0] (engine/attach-resource
                      (state)
                      (scripted-reader-handle
                        {:dao.stream/outcome :dao.stream/cursor-mismatch}))
          [cursor-ref s1] (cursor-effect s0 sref)]
      (is (throws? (fn []
                     (engine/handle-effect
                       s1
                       (module/make-effect :stream/next {:cursor cursor-ref})
                       effect-opts)))))))


;; =============================================================================
;; :stream/take does not exist
;; =============================================================================

(deftest take-is-removed-test
  (testing "A :stream/take effect reaches no branch and no registered handler"
    (is (throws? (fn []
                   (engine/handle-effect (state {:modules (module/default-registry)})
                                         (module/make-effect
                                           :stream/take
                                           {:stream {:type :stream-ref,
                                                     :id :stream-0}})
                                         {}))))))


;; =============================================================================
;; Nil-fill parameter binding (§7.7.2)
;; =============================================================================

(deftest bind-params-nil-fills-missing-args-test
  (testing "Every param becomes a key; a param with no arg maps to nil"
    (is (= {'x 1, 'y nil} (engine/bind-params '[x y] [1])))
    (is (= {'x nil, 'y nil} (engine/bind-params '[x y] []))))
  (testing "Extra args beyond params are dropped"
    (is (= {'x 1} (engine/bind-params '[x] [1 2 3]))))
  (testing "Exact-arity calls are unaffected"
    (is (= {'x 1, 'y 2} (engine/bind-params '[x y] [1 2])))))


;; =============================================================================
;; The module registry is a value
;; =============================================================================

(deftest resolve-var-reads-a-supplied-registry-test
  (let [registry (module/register-host-module
                   (module/empty-registry)
                   'my.lib
                   {'answer 42}
                   {'answer (vm/primitive-profile 'answer :pure [0] #{}
                                                  :none)})]
    (testing "Resolution order is env, store, primitives, registry"
      (is (= 1 (engine/resolve-var {'x 1} {'x 2} {'x 3} registry 'x)))
      (is (= 2 (engine/resolve-var {} {'x 2} {'x 3} registry 'x)))
      (is (= 3 (engine/resolve-var {} {} {'x 3} registry 'x)))
      (is (= 42 (engine/resolve-var {} {} {} registry 'my.lib/answer))))
    (testing "An unresolvable symbol names itself"
      (is (throws? (fn [] (engine/resolve-var {} {} {} registry 'nope)))))
    (testing "Nothing resolves from a registry that was not supplied"
      (is (throws? (fn [] (engine/resolve-var {} {} {} nil 'my.lib/answer)))))))


(deftest effect-dispatch-reads-the-registry-value-test
  (testing "A handler registered in the value is dispatched"
    (let [registry (module/register-effect-handler
                     (module/empty-registry)
                     :test/ping
                     (fn [s _e _o] {:state s, :value :pong, :blocked? false}))
          r (engine/handle-effect (state {:modules registry})
                                  (module/make-effect :test/ping)
                                  {})]
      (is (= :pong (:value r)))))
  (testing "An unknown effect is an error"
    (is (throws? (fn []
                   (engine/handle-effect (state {:modules
                                                 (module/empty-registry)})
                                         (module/make-effect :test/nope)
                                         {}))))))


;; =============================================================================
;; Readiness gating for observer coordination
;; =============================================================================

(deftest ready-for-ingress-gates-program-input-test
  (let [idle {:halted? true, :blocked? false, :ready-queue [], :wait-set []}]
    (testing "An idle VM is ready for the next batch"
      (is (engine/ready-for-ingress? idle)))
    (testing "Not ready while blocked, scheduled, waiting, or mid-continuation"
      (is (not (engine/ready-for-ingress? (assoc idle :blocked? true))))
      (is (not (engine/ready-for-ingress? (assoc idle :ready-queue [:x]))))
      (is (not (engine/ready-for-ingress? (assoc idle :wait-set [:x]))))
      (is (not (engine/ready-for-ingress? (assoc idle :k {:type :frame})))))
    (testing "Loaded work holds the VM until it halts or clears its control"
      (is (not (engine/ready-for-ingress?
                 (assoc idle :halted? false :control {:type :literal}))))
      (is (engine/ready-for-ingress?
            (assoc idle :halted? false :control nil))))
    (testing "Empty bytecode does not hold a VM that has cleared its control"
      (is (engine/ready-for-ingress? (assoc idle :bytecode []
                                            :halted? false
                                            :control :some-control)))
      (is (not (engine/ready-for-ingress? (assoc idle :bytecode [:op]
                                                 :halted? false
                                                 :control :some-control)))))))


;; =============================================================================
;; The polling wait set is the mechanism
;; =============================================================================

(deftest wait-set-is-resolved-from-the-store-test
  (testing "A parked reader is woken by polling, and its cursor advances"
    (let [[sref s0] (make-stream-effect (state) {:capacity 4})
          [_ s1] (cursor-effect s0 sref)
          handle (get (:resources s1) :stream-0)
          before (get-in s1 [:resources :cursor-1 :cursor])
          parked (assoc s1
                        :blocked? true
                        :wait-set [{:reason :next,
                                    :cursor-ref {:type :cursor-ref,
                                                 :id :cursor-1}}])]
      (is (= 1 (count (:wait-set (engine/check-wait-set parked))))
          "Nothing to read: it stays parked")
      (stream/append! handle :v)
      (let [woken (engine/check-wait-set parked)
            entry (first (:ready-queue woken))]
        (is (empty? (:wait-set woken)))
        (is (= :v (:value entry)))
        (is (= {:cursor-1 {:stream-id :stream-0,
                           :cursor (:cursor entry)}}
               (:resource-updates entry)))
        (is (not= before (:cursor entry)))))))


(defn- cursor-waiter
  "A parked reader on :cursor-1, distinguishable by its continuation."
  [k]
  {:reason :next,
   :cursor-ref {:type :cursor-ref, :id :cursor-1},
   :k k,
   :env {}})


(deftest waiters-sharing-a-cursor-read-distinct-values-test
  (testing "Each waiter polls from its predecessor's successor"
    (let [[sref s0] (make-stream-effect (state) {:capacity 4})
          [_ s1] (cursor-effect s0 sref)
          handle (get (:resources s1) :stream-0)]
      (stream/append! handle :a)
      (stream/append! handle :b)
      (let [parked (assoc s1
                          :blocked? true
                          :wait-set [(cursor-waiter :k1) (cursor-waiter :k2)])
            woken (engine/check-wait-set parked)
            tasks (:ready-queue woken)]
        (is (empty? (:wait-set woken)))
        (is (= [:a :b] (mapv :value tasks))
            "Not both waiters reading the value at the shared pre-poll cursor")
        (is (not= (:cursor (first tasks)) (:cursor (second tasks)))
            "The second waiter holds its own successor")
        (is (= (:cursor (second tasks))
               (get-in (:resource-updates (second tasks))
                       [:cursor-1 :cursor])))))))


(deftest retained-waiter-re-resolves-its-cursor-test
  (testing "A waiter that stayed parked polls from the cursor another waiter
            advanced, not from the value that waiter consumed"
    (let [[sref s0] (make-stream-effect (state) {:capacity 4})
          [_ s1] (cursor-effect s0 sref)
          handle (get (:resources s1) :stream-0)
          parked (assoc s1
                        :blocked? true
                        :wait-set [(cursor-waiter :k1) (cursor-waiter :k2)])
          r1 (engine/check-wait-set parked)]
      (is (= 2 (count (:wait-set r1))) "Nothing to read: both stay parked")
      (stream/append! handle :a)
      (let [r2 (engine/check-wait-set r1)]
        (is (= [:a] (mapv :value (:ready-queue r2)))
            "The first waiter takes the value; the second does not re-read it")
        (is (= 1 (count (:wait-set r2)))
            "The second waiter stays parked at the advanced cursor")
        (stream/append! handle :b)
        (let [r3 (engine/check-wait-set r2)]
          ;; r2's :a is still queued because no driver resumed it between
          ;; rounds; the new round adds :b for the retained waiter, not a
          ;; second copy of a value it never consumed.
          (is (= [:a :b] (mapv :value (:ready-queue r3))))
          (is (empty? (:wait-set r3))))))))


(deftest waitset-diagnostics-raise-before-restoration-test
  (testing "An unsupported reason wakes as a diagnostic and raises on resume,
            never falling through to the restore"
    (let [restored (atom [])
          restore-fn (fn [base entry _val] (swap! restored conj entry) base)
          bad {:reason :stare, :k {:type :probe-frame}, :env {}}
          woken (engine/check-wait-set (assoc (state)
                                              :blocked? true
                                              :wait-set [bad]))
          entry (first (:ready-queue woken))]
      (is (empty? (:wait-set woken))
          "The malformed entry leaves the wait set instead of waiting forever")
      (is (= :dao.stream.waitset/unsupported-reason (:status entry))
          "The diagnostic is stamped where terminal-resume-outcome reads it")
      (let [data (throws-ex-data
                   (fn [] (engine/resume-from-run-queue woken restore-fn)))]
        (is (= :dao.stream.waitset/unsupported-reason (:status data))
            "the raise names the status")
        (is (= entry (:entry data)) "and the entry that earned it"))
      (is (empty? @restored)
          "The raise happens before any continuation is restored")))
  (testing "An entry that cannot be resolved wakes as :unresolved and raises
            the same way"
    (let [bad {:reason :next,
               :cursor-ref {:type :cursor-ref, :id :nowhere},
               :k {:type :probe-frame},
               :env {}}
          woken (engine/check-wait-set (assoc (state)
                                              :blocked? true
                                              :wait-set [bad]))]
      (is (= :dao.stream.waitset/unresolved
             (:status (first (:ready-queue woken)))))
      (is (throws? (fn []
                     (engine/resume-from-run-queue
                       woken (fn [base _entry _val] base))))))))


(deftest a-woken-refused-entry-resumes-as-data-test
  (testing "A waiter whose poll is refused wakes terminal under its own
            keyword and resumes with the shaped refusal, the same value the
            immediate path returns: whether the first attempt blocked must
            not change what the program sees"
    (let [[sref s0] (engine/attach-resource
                      (state)
                      (scripted-reader-handle
                        {:dao.stream/outcome :dao.stream/refused}))
          [_ s1] (cursor-effect s0 sref)
          parked (assoc s1
                        :blocked? true
                        :wait-set [(assoc (cursor-waiter :k1)
                                          :stream-id :stream-0)])
          woken (engine/check-wait-set parked)
          entry (first (:ready-queue woken))
          restored (atom nil)]
      (is (= :dao.stream/refused (:status entry))
          "the waitset wakes refused under its own keyword")
      (is (= {:status :refused
              :outcome :dao.stream/refused
              :stream-id :stream-0
              :cursor-id :cursor-1}
             (:value entry))
          "make-woken-run-queue-entries shapes the refusal")
      (let [out (engine/resume-from-run-queue
                  woken
                  (fn [base _entry val]
                    (reset! restored val)
                    base))]
        (is (= (:value entry) @restored)
            "the resume delivers the refusal as data, never a raise")
        (is (empty? (:ready-queue out)))))))


(deftest a-woken-unrecognized-entry-resumes-as-data-test
  (testing "A waiter whose poll answers a well-formed outcome outside this
            contract version wakes under its own keyword and resumes with
            the shaped refusal, the same value the immediate path returns:
            whether the first attempt blocked must not change what the
            program sees"
    (let [[sref s0] (engine/attach-resource
                      (state)
                      (scripted-reader-handle
                        {:dao.stream/outcome :dao.stream/quantum-flux}))
          [_ s1] (cursor-effect s0 sref)
          parked (assoc s1
                        :blocked? true
                        :wait-set [(assoc (cursor-waiter :k1)
                                          :stream-id :stream-0)])
          woken (engine/check-wait-set parked)
          entry (first (:ready-queue woken))
          restored (atom nil)]
      (is (= :dao.stream/quantum-flux (:status entry))
          "the waitset wakes the unrecognized outcome under its own keyword")
      (is (= {:status :refused
              :outcome :dao.stream/quantum-flux
              :stream-id :stream-0
              :cursor-id :cursor-1}
             (:value entry))
          "make-woken-run-queue-entries shapes the refusal handle-next
           returns immediately")
      (let [out (engine/resume-from-run-queue
                  woken
                  (fn [base _entry val]
                    (reset! restored val)
                    base))]
        (is (= (:value entry) @restored)
            "the resume delivers the refusal as data, never a raise")
        (is (empty? (:ready-queue out))))))

  (testing "A parked writer waking unrecognized refuses the same way, in
            handle-put's shape: no cursor-id, no cursor update"
    (let [quantum (reify stream/IDaoStreamWriter
                    (append!
                      [_ _]
                      {:dao.stream/outcome :dao.stream/quantum-flux}))
          [_ s0] (engine/attach-resource (state) quantum)
          parked (assoc s0
                        :blocked? true
                        :wait-set [{:reason :put,
                                    :stream-id :stream-0,
                                    :datom 1,
                                    :k {:type :probe-frame},
                                    :env {}}])
          woken (engine/check-wait-set parked)
          entry (first (:ready-queue woken))
          restored (atom nil)]
      (is (= :dao.stream/quantum-flux (:status entry)))
      (is (= {:status :refused
              :outcome :dao.stream/quantum-flux
              :stream-id :stream-0}
             (:value entry)))
      (is (nil? (:resource-updates entry))
          "a writer's refusal carries no cursor update")
      (let [out (engine/resume-from-run-queue
                  woken
                  (fn [base _entry val]
                    (reset! restored val)
                    base))]
        (is (= (:value entry) @restored)
            "the resume delivers the refusal as data, never a raise")
        (is (empty? (:ready-queue out))))))

  (testing "The declared read defects still raise on resume, as the
            immediate handle-next raises them"
    (let [[sref s0] (engine/attach-resource
                      (state)
                      (scripted-reader-handle
                        {:dao.stream/outcome :dao.stream/transport-error}))
          [_ s1] (cursor-effect s0 sref)
          parked (assoc s1
                        :blocked? true
                        :wait-set [(assoc (cursor-waiter :k1)
                                          :stream-id :stream-0)])
          woken (engine/check-wait-set parked)
          entry (first (:ready-queue woken))]
      (is (= :dao.stream/transport-error (:status entry)))
      (is (= {:outcome :dao.stream/transport-error,
              :stream-id :stream-0,
              :cursor-id :cursor-1}
             (throws-ex-data
               (fn []
                 (engine/resume-from-run-queue
                   woken (fn [base _entry _val] base)))))
          "a declared error outcome stays terminal")))

  (testing "The declared write defects still raise on resume, as the
            immediate handle-put raises them"
    (let [closed-writer (reify stream/IDaoStreamWriter
                          (append!
                            [_ _]
                            {:dao.stream/outcome :dao.stream/closed}))
          [_ s0] (engine/attach-resource (state) closed-writer)
          parked (assoc s0
                        :blocked? true
                        :wait-set [{:reason :put,
                                    :stream-id :stream-0,
                                    :datom 1,
                                    :k {:type :probe-frame},
                                    :env {}}])
          woken (engine/check-wait-set parked)
          entry (first (:ready-queue woken))]
      (is (= :dao.stream/closed (:status entry)))
      (is (= {:outcome :dao.stream/closed, :stream-id :stream-0}
             (throws-ex-data
               (fn []
                 (engine/resume-from-run-queue
                   woken (fn [base _entry _val] base)))))
          "a declared error outcome stays terminal"))))


;; =============================================================================
;; The seam: one restore arity, one composed round, one reader entry
;; (yin.vm.engine.md §7)
;; =============================================================================

(deftest resume-from-run-queue-calls-restore-with-three-arguments-test
  (testing "Both engine call sites pass `base entry val`; the ready entry's
            :value arrives as the third argument, so a VM writes one restore
            and no two-arity shim"
    (let [seen (atom nil)
          restore-fn (fn [base entry val] (reset! seen [entry val]) (assoc base :value val))
          entry {:reason :next, :regs :payload, :value :woken}
          out (engine/resume-from-run-queue (assoc (state) :ready-queue [entry])
                                            restore-fn)]
      (is (= :woken (:value out)))
      (is (= [entry :woken] @seen))
      (is (empty? (:ready-queue out))))))


(deftest scheduler-round-test
  (let [[sref s0] (make-stream-effect (state) {:capacity 4})
        [_ s1] (cursor-effect s0 sref)
        handle (get (:resources s1) :stream-0)
        parked (assoc s1 :blocked? true :wait-set [(cursor-waiter :k1)])
        restore-fn (fn [base entry val]
                     (assoc base :restored [(:k entry) val]))]
    (testing "Nothing wakes: the polled state comes back, not nil, with the
              entry still waiting and nothing restored"
      (let [out (engine/scheduler-round parked restore-fn)]
        (is (some? out))
        (is (= 1 (count (:wait-set out))))
        (is (not (contains? out :restored)))
        (is (:blocked? out))))
    (testing "Something wakes: the restored state comes back, through the
              supplied three-arity restore"
      (stream/append! handle :v)
      (let [out (engine/scheduler-round parked restore-fn)]
        (is (= [:k1 :v] (:restored out)))
        (is (empty? (:wait-set out)))
        (is (empty? (:ready-queue out)))
        (is (not (:blocked? out)))))))


(deftest response-wait-entry-preserves-the-payload-test
  (let [payload {:segment [[:halt]], :pc 3, :frames [[1]], :stack [:a],
                 :continuation [{:return-pc 9}], :format :some.model,
                 :hash "h", :k {:type :frame}, :env {'x 1}}
        writer (assoc payload
                      :value 42, :status :woken, :cursor :c-1,
                      :resource-updates {:k 1}, :stream :s-1, :datom {:req 1},
                      :type :wait, :id :w-1, :request-sent true, :op :op/echo,
                      :call-id :parked-0, :reason :put,
                      :stream-id vm/call-in-stream-key)
        entry (ffi/response-wait-entry writer :parked-0)]
    (testing "An arbitrary register payload rides through verbatim"
      (is (= payload (select-keys entry (keys payload)))))
    (testing "All ten stale wake keys are removed on reader conversion"
      (is (not (contains? entry :value)))
      (is (not (contains? entry :status)))
      (is (not (contains? entry :cursor)))
      (is (not (contains? entry :resource-updates)))
      (is (not (contains? entry :stream)))
      (is (not (contains? entry :datom)))
      (is (not (contains? entry :type)))
      (is (not (contains? entry :id)))
      (is (not (contains? entry :request-sent)))
      (is (not (contains? entry :op))))
    (testing "The call-out reader keys are set"
      (is (= :parked-0 (:call-id entry)))
      (is (= :next (:reason entry)))
      (is (= {:type :cursor-ref, :id vm/call-out-cursor-key}
             (:cursor-ref entry)))
      (is (= vm/call-out-stream-key (:stream-id entry))))
    (testing "Registers alone (a request sent at once) build the same reader"
      (is (= entry (ffi/response-wait-entry payload :parked-0))))))


;; =============================================================================
;; Construction is all-or-nothing
;; =============================================================================

(defn- tracked-handle
  "A minimal handle that records its own close under `tag`. Minting answers
   :transport-error when `mint-ok?` is false; everything else succeeds."
  [closed tag mint-ok?]
  (reify
    stream/IDaoStreamReader
    (cursor
      [_ _]
      (if mint-ok?
        {:dao.stream/outcome :dao.stream/ok, :dao.stream/cursor [::cursor tag]}
        {:dao.stream/outcome :dao.stream/transport-error}))

    (next [_ _] {:dao.stream/outcome :dao.stream/blocked})


    stream/IDaoStreamWriter

    (append! [_ _] {:dao.stream/outcome :dao.stream/ok})


    stream/IDaoStreamClosable

    (close!
      [_]
      (swap! closed conj tag)
      {:dao.stream/outcome :dao.stream/ok})))


(deftest failing-pair-construction-closes-what-it-created-test
  (testing "A second create failure closes the first created stream"
    (let [closed (atom [])
          calls (atom 0)
          make (fn [_capacity]
                 (if (= 1 (swap! calls inc))
                   {:dao.stream/outcome :dao.stream/ok,
                    :dao.stream/handle (tracked-handle closed ::created-in true)}
                   {:dao.stream/outcome :dao.stream/transport-error}))]
      (is (throws? (fn [] (vm/empty-state {:make-stream make}))))
      (is (= [::created-in] @closed)
          "The unreachable call-in does not survive the construction error"))))


(deftest failing-mint-closes-created-streams-only-test
  (testing "A mint failure after both streams exist closes both"
    (let [closed (atom [])
          calls (atom 0)
          make (fn [_capacity]
                 (let [n (swap! calls inc)]
                   {:dao.stream/outcome :dao.stream/ok,
                    :dao.stream/handle (tracked-handle closed
                                                       (keyword "test"
                                                                (str "created-"
                                                                     n))
                                                       (= n 1))}))]
      (is (throws? (fn [] (vm/empty-state {:make-stream make}))))
      (is (= [:test/created-1 :test/created-2] @closed))))
  (testing "A stream the composition supplied is never closed by this failure"
    (let [closed (atom [])
          make (fn [_capacity]
                 {:dao.stream/outcome :dao.stream/ok,
                  :dao.stream/handle (tracked-handle closed ::created-out
                                                     false)})]
      (is (throws? (fn []
                     (vm/empty-state {:make-stream make,
                                      :call-in (tracked-handle closed
                                                               ::supplied-in
                                                               true)}))))
      (is (= [::created-out] @closed)
          "The supplied call-in belongs to the composition, not the VM"))))


;; =============================================================================
;; Telemetry boundaries (vm-telemetry-design.md)
;; =============================================================================

(defn- phase-seq
  "Every emitted snapshot's phase, in order: `:vm/phase` is written once per
   snapshot, on its root, so the attribute itself is the timeline."
  [sink]
  (mapv #(nth % 2)
        (filter (fn [[_e a _v]] (= :vm/phase a)) (tu/drain sink))))


(defn- fact?
  "True when the sink holds at least one datom `[e a v …]`."
  [sink a v]
  (some (fn [[_e attr value]] (and (= a attr) (= v value)))
        (tu/drain sink)))


(deftest handle-effect-emits-an-effect-snapshot-test
  (let [sink (tu/new-memory-log)
        r (engine/handle-effect (state {:telemetry {:stream sink}})
                                (module/make-effect :vm/store-put
                                                    {:key :probe, :val 42})
                                {})]
    (testing "A handled effect emits exactly one :effect snapshot"
      (is (= 42 (:value r)))
      (is (= [:effect] (phase-seq sink)))
      (is (fact? sink :vm/type :vm/snapshot) "the root is a :vm/snapshot")
      (is (fact? sink :vm/effect-type :vm/store-put)
          "the effect type rides along as one extra root fact"))))


(deftest park-and-resume-emit-their-phases-test
  (let [sink (tu/new-memory-log)
        parked (engine/park-continuation (state {:telemetry {:stream sink}})
                                         {:k {:type :probe-frame}, :env {}})
        resumed (engine/resume-continuation parked
                                            :parked-0
                                            :resumed
                                            (fn [base _parked v]
                                              (assoc base :value v)))]
    (testing "Park then resume is one :park snapshot and one :resume snapshot"
      (is (:halted? parked))
      (is (= :resumed (:value resumed)))
      (is (= [:park :resume] (phase-seq sink)))
      (is (fact? sink :vm/parked-id :parked-0)
          "the parked identity names the continuation it belongs to")
      (is (some (fn [[_e _a v]] (= :parked-0 v)) (tu/drain sink))
          "the identity is also a continuation-summary key, so an analyzer
           looking up parked continuations finds it"))))


(deftest run-loop-exits-emit-one-terminal-snapshot-test
  (let [resume-fn (fn [v]
                    (engine/resume-from-run-queue v (fn [base _entry _val] base)))]
    (testing "A blocked exit emits :blocked exactly once"
      (let [sink (tu/new-memory-log)
            [sref s0] (make-stream-effect (state) {:capacity 4})
            [_ s1] (cursor-effect s0 sref)
            parked (assoc s1
                          :telemetry {:stream sink}
                          :blocked? true
                          :wait-set [(cursor-waiter :k1)])
            out (engine/run-loop parked
                                 engine/active-continuation?
                                 identity
                                 resume-fn)]
        (is (:blocked? out) "nothing to read: the wait set keeps it parked")
        (is (= [:blocked] (phase-seq sink)))))
    (testing "A halted exit emits :halt exactly once"
      (let [sink (tu/new-memory-log)
            halted (assoc (state {:telemetry {:stream sink}}) :halted? true)
            out (engine/run-loop halted
                                 engine/active-continuation?
                                 identity
                                 resume-fn)]
        (is (:halted? out))
        (is (= [:halt] (phase-seq sink)))))))


(deftest unresolved-qualified-name-still-fails-without-fetch-or-park
  (let [request (tu/new-stream 8)
        response (tu/new-stream 8)
        m (state {:link-request request :link-response response})
        message (try
                  (engine/resolve-var (:env m) (:store m) (:primitives m)
                                      (:modules m) 'absent.mod/f)
                  nil
                  (catch #?(:clj Exception :cljs js/Error :cljd Object) e
                    (ex-message e)))]
    (is (= "Unable to resolve symbol: absent.mod/f in this context" message))
    (is (empty? (tu/drain request)))
    (is (empty? (tu/drain response)))))


(deftest budgeted-install-children
  (let [v (into [[:var 1 '+]]
                (concat (mapv (fn [i] [:const (+ i 2) i]) (range 100))
                        [[:call 0 1 (vec (range 2 102)) false] [:halt 0]]))
        child (sr/load-vector (sr/create-vm) v code/contract)
        parent (assoc (sr/create-vm) :blocked? true :halted? false
                      :installs {'long {:phase :running :vm child}})]
    (doseq [n [1 3 7]]
      (let [stepped (sr/run-fuel parent n)
            c (get-in stepped [:installs 'long :vm])]
        (is (= n (get-in c [:control :pc])) "exactly n actual straight-line instruction transitions")
        (is (= :running (get-in stepped [:installs 'long :phase])))
        (is (nil? (:control stepped)))))
    (let [nested (assoc parent :installs {'middle {:phase :parked :vm parent}})
          stepped (sr/run-fuel nested 3)
          leaf (get-in stepped [:installs 'middle :vm :installs 'long :vm])]
      (is (= 3 (get-in leaf [:control :pc])) "the leaf is visited once with the same budget")
      (is (= :parked (get-in stepped [:installs 'middle :phase]))))))
