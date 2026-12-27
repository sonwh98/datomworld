(ns dao.stream.flow-test
  (:require
    #?(:cljs [cljs.reader :as edn] :default [clojure.edn :as edn])
    [clojure.test :refer [deftest is testing]]
    [dao.stream :as stream]
    [dao.stream.flow :as flow]
    [dao.stream.forward :as forward]
    [dao.stream.journal :as journal]
    [dao.stream.literal :as literal]
    [dao.stream.memory-log :as log]
    [dao.stream.ringbuffer :as ring]))


(defn- tagged
  [value]
  (literal/stream-literal value))


(defn- memory
  [boundary]
  (tagged (cond-> {:dao.stream/type :dao.stream/memory-log}
            boundary (assoc ::flow/boundary boundary))))


(defn- document
  [streams & pipelines]
  {::flow/version 1 :streams streams :interpreters (vec pipelines)})


(defn- pipeline
  [& positions]
  (apply list '-> positions))


(defn- memory-handle
  []
  (:dao.stream/handle (log/create! {:dao.stream/type :dao.stream/memory-log})))


(def ^:private caps
  {:retention-classes #{:complete} :clean-failure? true :durable-identity? false
   :immediately-readable? true :requires-remote-evidence? false})


(defn- options
  [fns bindings]
  {:fns fns :lifecycle (memory-handle)
   :transports {:dao.stream/memory-log (assoc caps :dao.stream/create log/create!)}
   :boundary-writers bindings})


(defn- boot
  [doc opts]
  (flow/boot! (:ir (flow/normalize doc)) opts))


(defn- run-steps
  [runtime n]
  (nth (iterate #(-> % flow/step! :runtime) runtime) n))


(defn- drain-values
  [{:keys [reader cursor]}]
  (loop [cursor cursor result []]
    (let [r (stream/next reader cursor)]
      (if (= :dao.stream/ok (:dao.stream/outcome r))
        (recur (:dao.stream/cursor r) (conj result (:dao.stream/value r)))
        result))))


(defn- signal!
  [settlement sid handle extra]
  (stream/append! settlement
                  (merge {::flow/stream sid ::flow/writer-settled? true
                          :dao.stream/identity (:dao.stream/identity (stream/descriptor handle))}
                         extra)))


(deftest branching-control-factory-and-provenance
  (let [calls (atom 0)
        settlement (memory-handle)
        doc (document {:app/source (memory :ingress) :app/model (memory nil)
                       :app/html (memory :egress) :app/index (memory :egress)}
                      (pipeline (tagged :app/source) 'app/pass (tagged :app/model)
                                (list 'app/render "view") (tagged :app/html))
                      (pipeline (tagged {::flow/ref :app/model ::flow/port :tree})
                                {:fn 'app/index :input :event :result :control :reducer true :init []}
                                (tagged {::flow/ref :app/index ::flow/port :lookup})))
        opts (options {'app/pass identity
                       'app/render (fn [prefix]
                                     (swap! calls inc)
                                     (fn [tree] (str prefix ":" (name (first tree)))))
                       'app/index (fn [state event]
                                    (let [next-state (conj state event)]
                                      {::flow/state next-state ::flow/emit {:lookup [next-state]}}))}
                      {:app/source {:settlement-stream settlement}})
        {:keys [runtime boundary] :as result} (boot doc opts)
        writer (get-in boundary [:app/source :writer])]
    (is (= ::flow/ok (::flow/outcome result)))
    (is (= 1 @calls))
    (is (= :dao.stream/ok (:dao.stream/outcome (stream/append! writer [:div "hi"]))))
    (signal! settlement :app/source writer {})
    (let [rt (run-steps runtime 5)
          pending (flow/close! rt)]
      (is (= ["view:div"] (drain-values (:app/html boundary))))
      (is (= [[{:port :tree :stream :app/model :value [:div "hi"]}]] (drain-values (:app/index boundary))))
      (is (= ::flow/pending (::flow/outcome pending)))
      (doseq [binding [(:app/html boundary) (:app/index boundary)]]
        (stream/close! (:reader binding)))
      (is (= ::flow/ok (::flow/outcome (flow/close! (:runtime pending))))))))


(deftest edn-pipeline-and-metadata
  (let [source "{:dao.stream.flow/version 1 :streams {:app/i #dao/stream {:dao.stream/type :dao.stream/memory-log :dao.stream.flow/boundary :ingress} :app/o #dao/stream {:dao.stream/type :dao.stream/memory-log :dao.stream.flow/boundary :egress}} :interpreters [(-> #dao/stream :app/i app/f #dao/stream :app/o)]}"
        doc #?(:cljd (binding [*data-readers* (merge *data-readers* literal/readers)]
                       (edn/read-string source))
               :default (edn/read-string {:readers literal/readers} source))
        result (flow/normalize doc)]
    ;; dao.stream.flow.md, Declaring a pipeline, documents the pinned reader caveat.
    #?(:jolt (do (is (some? (meta (first (:interpreters doc)))))
                 (is (= [{:code ::flow/metadata :path [:interpreters 0]}] (:errors result))))
       :default (is (= ::flow/ok (::flow/outcome result))))
    (is (= [{:code ::flow/metadata :path [:streams]}]
           (:errors (flow/normalize (update doc :streams with-meta {:example true})))))))


(deftest live-callable-and-inert-state
  (let [make-doc #(document {:app/i (memory :ingress) :app/o (memory :egress)}
                            (pipeline (tagged :app/i) % (tagged :app/o)))
        f (fn [x] x)
        live (flow/normalize-live (make-doc f))
        sym (get-in live [:ir :interpreters :dao.stream.flow/pipe-0-hop-0 :fn])]
    (is (= ::flow/ok (::flow/outcome live)))
    (is (= f (get (:fns live) sym)))
    (is (= ::flow/non-inert (-> (flow/normalize-live (make-doc {:fn f :reducer true :init [f]}))
                                :errors first :code)))
    (is (= ::flow/metadata (-> live :ir (with-meta {:x true}) flow/validate-ir :errors first :code)))))


(deftest aliases-and-cycles
  (let [descriptor {:dao.stream/type :dao.stream/memory-log :dao.stream/identity "shared"}
        make-doc (fn [other output]
                   (document {:app/z (tagged descriptor) :app/a (tagged other) :app/o (memory :egress)}
                             (pipeline (tagged :app/z) 'app/f (tagged output))))
        result (flow/normalize (make-doc descriptor :app/o))
        errors #(set (map :code (:errors (flow/normalize %))))]
    (is (= #{:app/a :app/z} (get-in result [:ir :streams :app/a :aliases])))
    (is (= [:app/a] (mapv :stream (get-in result [:ir :interpreters :dao.stream.flow/pipe-0-hop-0 :in]))))
    (is (contains? (errors (make-doc (assoc descriptor :dao.stream/type :app/other) :app/o))
                   ::flow/cross-transport-alias))
    (is (contains? (errors (make-doc (assoc descriptor :app/endpoint "different") :app/o))
                   ::flow/alias-conflict))
    (is (contains? (errors (make-doc descriptor :app/a)) ::flow/cycle-detected))
    (is (contains? (errors (document {:app/i (memory :ingress) :app/o (memory :egress)}
                                     (pipeline (tagged :app/i) 'app/f (tagged :app/o))
                                     (pipeline (tagged {::flow/ref :app/o ::flow/feedback true})
                                               'app/f (tagged :app/i))))
                   ::flow/boundary-feedback-cycle))))


(deftest quiescent-feedback
  (let [settlement (memory-handle)
        doc (document {:app/i (memory :ingress) :app/loop (memory nil) :app/o (memory :egress)}
                      (pipeline [(tagged {::flow/ref :app/i ::flow/port :seed})
                                 (tagged {::flow/ref :app/loop ::flow/feedback true})]
                                {:fn 'app/f :result :control}
                                [(tagged {::flow/ref :app/loop ::flow/port :again})
                                 (tagged {::flow/ref :app/o ::flow/port :done})]))
        opts (options {'app/f (fn [n]
                                {::flow/emit (if (zero? n) {:done [n]} {:again [(dec n)]})})}
                      {:app/i {:settlement-stream settlement}})
        {:keys [runtime boundary]} (boot doc (assoc opts :max-events-per-tick 1))
        writer (get-in boundary [:app/i :writer])]
    (stream/append! writer 3)
    (signal! settlement :app/i writer {})
    (let [rt (run-steps runtime 20)]
      (is (= [0] (drain-values (:app/o boundary))))
      (is (= :complete (get-in rt [:streams :app/loop :disposition ::flow/disposition])))
      (stream/close! (get-in boundary [:app/o :reader]))
      (is (= ::flow/ok (::flow/outcome (flow/close! rt)))))))


(deftest retention-gap-policies
  (doseq [[retention policy] [[:evicting-snapshot :adopt]
                              [:evicting-command-with-reconcile :reconcile]]]
    (let [settlement (memory-handle)
          doc (document {:app/i (tagged {:dao.stream/type :dao.stream/ringbuffer
                                         :dao.stream.ringbuffer/capacity 1
                                         ::flow/retention retention ::flow/boundary :ingress})
                         :app/o (memory :egress)}
                        (pipeline (tagged {::flow/ref :app/i ::flow/gap-policy policy}) 'app/f (tagged :app/o)))
          opts (assoc-in (options {'app/f identity} {:app/i {:settlement-stream settlement}})
                         [:transports :dao.stream/ringbuffer]
                         (assoc caps :dao.stream/create ring/create! :retention-classes #{retention}))
          {:keys [runtime boundary]} (boot doc opts)
          writer (get-in boundary [:app/i :writer])]
      (stream/append! writer :lost)
      (stream/append! writer :kept)
      (let [result (flow/step! runtime)
            diagnostic (first (:diagnostics result))]
        (is (= [:kept] (drain-values (:app/o boundary))))
        (is (= :evicted (::flow/reason diagnostic)))
        (is (= (= policy :reconcile) (contains? diagnostic ::flow/recovery-cursor)))
        (signal! settlement :app/i writer {})
        (let [rt (run-steps (:runtime result) 6)]
          (is (= :evicted (get-in rt [:streams :app/i :disposition ::flow/reason])))
          (is (= :upstream-warning (get-in rt [:streams :app/o :disposition ::flow/reason]))))))))


(deftest finite-journal-and-release
  (let [frames (atom [])
        releases (atom 0)
        backend (assoc (journal/memory-backend frames nil)
                       :dao.stream.journal/release! #(do (swap! releases inc) nil))
        journal-handle (:dao.stream/handle (journal/open! backend))
        _ (stream/append! journal-handle :stored)
        settlement (memory-handle)
        doc (document {:app/i (tagged {:dao.stream/type :dao.stream/journal
                                       ::flow/mode :open :dao.stream.journal/backend-id :test})
                       :app/o (memory :egress)}
                      (pipeline (tagged :app/i) 'app/f (tagged :app/o)))
        opts (-> (options {'app/f identity} {:app/i {:settlement-stream settlement :finite true}})
                 (assoc :backends {:test (fn [] backend)})
                 (assoc-in [:transports :dao.stream/journal]
                           (assoc caps :dao.stream/open journal/open! :clean-failure? false)))
        {:keys [runtime boundary finite] :as result} (boot doc opts)
        pending (flow/close! runtime)]
    (is (= ::flow/ok (::flow/outcome result)))
    (is (= [:stored] (drain-values (:app/o boundary))))
    (is (= ::flow/pending (::flow/outcome pending)))
    (is (= 0 @releases))
    (signal! settlement :app/i journal-handle (:app/i finite))
    (let [rt (run-steps (:runtime pending) 4)
          waiting (flow/close! rt)]
      (is (= ::flow/pending (::flow/outcome waiting)))
      (is (= 0 @releases))
      (stream/close! (get-in boundary [:app/o :reader]))
      (is (false? (get-in rt [:streams :app/i :disposition ::flow/closable?])))
      (is (= (::flow/tail-cursor (:app/i finite)) (get-in rt [:streams :app/i :disposition ::flow/tail-cursor])))
      (is (= ::flow/ok (::flow/outcome (flow/close! (:runtime waiting)))))
      (is (= 1 @releases)))))


(deftype InjectedWriter
  [handle refusal]

  stream/IDaoStreamDescriptor

  (descriptor [_] (stream/descriptor handle))


  stream/IDaoStreamReader

  (cursor [_ anchor] (stream/cursor handle anchor))


  (next [_ cursor] (stream/next handle cursor))


  stream/IDaoStreamWriter

  (append!
    [_ value]
    (if (and (= value :second) @refusal)
      (let [answer @refusal]
        (reset! refusal nil)
        answer)
      (stream/append! handle value)))


  stream/IDaoStreamClosable

  (close! [_] (stream/close! handle)))


(deftest latched-prefix-and-uncertain-fault
  (doseq [uncertain? [false true]]
    (let [calls (atom 0)
          settlement (memory-handle)
          refusal (atom (if uncertain?
                          {:dao.stream/outcome :dao.stream/transport-error :dao.stream/retry? true}
                          {:dao.stream/outcome :dao.stream/full :dao.stream/retry? true}))
          doc (document {:app/i (memory :ingress)
                         :app/o (tagged {:dao.stream/type :app/injected ::flow/boundary :egress})}
                        (pipeline (tagged :app/i) {:fn 'app/f :result :control} (tagged :app/o)))
          opts (assoc-in (options {'app/f (fn [_]
                                            (swap! calls inc)
                                            {::flow/emit [:first :second :third]})}
                                  {:app/i {:settlement-stream settlement}})
                         [:transports :app/injected]
                         (assoc caps :clean-failure? false
                                :dao.stream/create
                                (fn [_]
                                  {:dao.stream/outcome :dao.stream/ok
                                   :dao.stream/handle (InjectedWriter. (memory-handle) refusal)})))
          {:keys [runtime boundary]} (boot doc opts)
          writer (get-in boundary [:app/i :writer])]
      (stream/append! writer :event)
      (let [first-step (flow/step! runtime)]
        (is (= [:first] (drain-values (:app/o boundary))))
        (let [rt (run-steps (:runtime first-step) 4)
              stage (get-in rt [:interpreters :dao.stream.flow/pipe-0-hop-0])]
          (is (= 1 @calls))
          (is (= (if uncertain? [:first] [:first :second :third]) (drain-values (:app/o boundary))))
          (if uncertain?
            (do (is (= :faulted (:status stage)))
                (is (= [[:app/o :first]] (get-in stage [:fault :accepted-prefix])))
                (is (= [:app/o :second] (get-in stage [:fault :uncertain-item]))))
            (is (nil? (:pending stage)))))))))


(deftest invalid-control-is-atomic
  (let [settlement (memory-handle)
        doc (document {:app/i (memory :ingress) :app/o (memory :egress)}
                      (pipeline (tagged :app/i) {:fn 'app/f :result :control} (tagged :app/o)))
        opts (options {'app/f (fn [_] {::flow/emit {:out-0 [:would-be-visible] :unknown [:bad]}})}
                      {:app/i {:settlement-stream settlement}})
        {:keys [runtime boundary]} (boot doc opts)]
    (stream/append! (get-in boundary [:app/i :writer]) nil)
    (let [{:keys [runtime diagnostics]} (flow/step! runtime)]
      (is (= [] (drain-values (:app/o boundary))))
      (is (= ::flow/invalid-control (::flow/outcome (first diagnostics))))
      (is (= :partial (get-in runtime [:streams :app/o :disposition ::flow/disposition]))))))


(deftest boot-validation-precedes-acquisition
  (let [acquisitions (atom 0)
        doc (document {:app/i (memory :ingress) :app/o (memory :egress)}
                      (pipeline (tagged :app/i) 'app/f (tagged :app/o)))
        opts (assoc-in (options {'app/f identity} {})
                       [:transports :dao.stream/memory-log :dao.stream/create]
                       (fn [spec] (swap! acquisitions inc) (log/create! spec)))]
    (is (= ::flow/missing-boundary-writer (::flow/outcome (boot doc opts))))
    (is (= 0 @acquisitions))
    (is (= ::flow/invalid-bound
           (::flow/outcome (boot doc (assoc opts :max-events-per-tick 0)))))
    (is (= 0 @acquisitions))))


(defn- stage-record
  [rt hop]
  (get-in rt [:interpreters (keyword "dao.stream.flow" (str "pipe-0-hop-" hop))]))


(defn- start-stage
  [stage f]
  (let [settlement (memory-handle)
        doc (document {:app/i (memory :ingress) :app/o (memory :egress)}
                      (pipeline (tagged :app/i) (assoc stage :fn 'app/f) (tagged :app/o)))
        result (boot doc (options {'app/f f} {:app/i {:settlement-stream settlement}}))]
    (assoc result :settlement settlement)))


(deftest control-grammar-and-halt
  (doseq [[stage value] [[{} :not-a-map]
                         [{} {::flow/emit [:leak] :unknown true}]
                         [{} {::flow/emit :bad}]
                         [{} {::flow/state nil}]
                         [{:reducer true} {::flow/emit [:leak]}]
                         [{} {::flow/emit [:leak] ::flow/halt :stop}]]]
    (let [{:keys [runtime boundary]}
          (start-stage (assoc stage :result :control) (fn [& _] value))
          before (get-in (stage-record runtime 0) [:in 0 :cursor])]
      (stream/append! (get-in boundary [:app/i :writer]) :input)
      (let [stage (stage-record (:runtime (flow/step! runtime)) 0)]
        (is (= [] (drain-values (:app/o boundary))))
        (is (= ::flow/invalid-control (get-in stage [:fault ::flow/outcome])))
        (is (= before (get-in stage [:fault :cursor])))
        (is (= :faulted (get-in stage [:in 0 :status]))))))
  (doseq [halt [true false nil]]
    (let [{:keys [runtime boundary]}
          (start-stage {:result :control :max-appends-per-tick 1}
                       (fn [v] {::flow/halt halt ::flow/emit [v v]}))
          writer (get-in boundary [:app/i :writer])]
      (doseq [v [:first :second]] (stream/append! writer v))
      (let [rt (:runtime (flow/step! runtime))]
        (is (= [:first] (drain-values (:app/o boundary))))
        (is (some? (:pending (stage-record rt 0))))
        (let [rt (run-steps rt 5)]
          (is (= (if halt [:first :first] [:first :first :second :second])
                 (drain-values (:app/o boundary))))
          (is (= (if halt :ended :active) (:status (stage-record rt 0)))))))))


(deftest permanent-full-and-shutdown-interruption
  (doseq [retry? [false true]]
    (let [settlement (memory-handle)
          lifecycle (memory-handle)
          doc (document {:app/i (memory :ingress)
                         :app/o (tagged {:dao.stream/type :app/full ::flow/boundary :egress})}
                        (pipeline (tagged :app/i) {:fn 'app/f :result :control} (tagged :app/o)))
          opts (-> (options {'app/f (fn [_] {::flow/emit [:first :second]})}
                            {:app/i {:settlement-stream settlement}})
                   (assoc :lifecycle lifecycle)
                   (assoc-in [:transports :app/full]
                             (assoc caps :dao.stream/create
                                    (fn [_]
                                      (let [h (memory-handle)]
                                        {:dao.stream/outcome :dao.stream/ok
                                         :dao.stream/handle
                                         (reify
                                           stream/IDaoStreamDescriptor
                                           (descriptor [_] (stream/descriptor h))


                                           stream/IDaoStreamReader

                                           (cursor [_ a] (stream/cursor h a))

                                           (next [_ c] (stream/next h c))


                                           stream/IDaoStreamWriter

                                           (append!
                                             [_ v]
                                             (if (= v :second)
                                               (cond-> {:dao.stream/outcome :dao.stream/full}
                                                 retry? (assoc :dao.stream/retry? true))
                                               (stream/append! h v)))


                                           stream/IDaoStreamClosable

                                           (close! [_] (stream/close! h)))})))))
          {:keys [runtime boundary]} (boot doc opts)
          writer (get-in boundary [:app/i :writer])
          reader (get-in boundary [:app/o :reader])]
      (stream/append! writer :input)
      (signal! settlement :app/i writer {})
      (let [rt (:runtime (flow/step! runtime))
            stage (stage-record rt 0)]
        (is (= [:first] (drain-values (:app/o boundary))))
        (if retry?
          (is (= 1 (get-in stage [:pending :accepted])))
          (do (is (= :faulted (:status stage)))
              (is (= :dao.stream/full (get-in stage [:fault ::flow/outcome])))
              (is (= [[:app/o :first]] (get-in stage [:fault :accepted-prefix])))))
        (stream/close! reader)
        (is (= ::flow/ok (::flow/outcome (flow/close! rt))))
        (let [records (drain-values {:reader lifecycle
                                     :cursor (:dao.stream/cursor
                                               (stream/cursor lifecycle :dao.stream/oldest))})
              record (first (filter #(= :app/o (::flow/stream %)) records))]
          (is (= :partial (::flow/disposition record)))
          (is (= (if retry? :interrupted :producer-fault) (::flow/reason record))))))))


(deftest feedback-observes-partial-with-one-control-event
  (let [settlement (memory-handle)
        doc (document {:app/i (memory :ingress) :app/m (memory nil)
                       :app/loop (memory nil) :app/o (memory :egress)}
                      (pipeline (tagged :app/i) 'app/fail (tagged :app/m))
                      (pipeline [(tagged :app/m) (tagged {::flow/ref :app/loop ::flow/feedback true})]
                                'app/pass [(tagged :app/loop) (tagged :app/o)]))
        opts (assoc (options {'app/fail (fn [_] (throw (ex-info "fail" {:code :dao.stream/ok})))
                              'app/pass identity}
                             {:app/i {:settlement-stream settlement}})
                    :max-control-events-per-tick 1 :max-events-per-tick 1)
        {:keys [runtime boundary]} (boot doc opts)
        writer (get-in boundary [:app/i :writer])]
    (stream/append! writer :input)
    (signal! settlement :app/i writer {})
    (let [rt (run-steps runtime 30)
          cycle (get-in rt [:interpreters :dao.stream.flow/pipe-1-hop-0])
          output (get-in rt [:streams :app/o :disposition])]
      (is (= ::flow/callable-exception (get-in (stage-record rt 0) [:fault ::flow/outcome])))
      (is (= :faulted (:status cycle)))
      (is (= ::flow/partial-upstream (get-in cycle [:fault ::flow/outcome])))
      (is (= :partial (::flow/disposition output)))
      (is (= :producer-fault (::flow/reason output))))))


(deftest terminal-cycle-producer-under-control-budget
  (let [settlement (memory-handle)
        doc (document {:app/i (memory :ingress) :app/ab (memory nil) :app/ba (memory nil)
                       :app/o1 (memory :egress) :app/o2 (memory :egress)}
                      (pipeline [(tagged :app/i) (tagged {::flow/ref :app/ba ::flow/feedback true})]
                                'app/fail [(tagged :app/ab) (tagged :app/o1)])
                      (pipeline (tagged :app/ab) 'app/pass [(tagged :app/ba) (tagged :app/o2)]))
        opts (assoc (options {'app/fail (fn [_] (throw (ex-info "fail" {})))
                              'app/pass identity}
                             {:app/i {:settlement-stream settlement}})
                    :max-control-events-per-tick 1)
        {:keys [runtime boundary]} (boot doc opts)
        writer (get-in boundary [:app/i :writer])]
    (stream/append! writer :input)
    (signal! settlement :app/i writer {})
    (let [rt (run-steps runtime 30)
          stage (get-in rt [:interpreters :dao.stream.flow/pipe-1-hop-0])
          output (get-in rt [:streams :app/o2 :disposition])]
      (is (= :faulted (:status stage)))
      (is (= ::flow/partial-upstream (get-in stage [:fault ::flow/outcome])))
      (is (= {::flow/disposition :partial ::flow/reason :producer-fault}
             (select-keys output [::flow/disposition ::flow/reason]))))))


(defn- run-until-idle
  [runtime]
  (loop [rt runtime steps 0]
    (let [result (flow/step! rt)]
      (if (and (:busy? result) (< steps 63))
        (recur (:runtime result) (inc steps))
        (do (is (false? (:busy? result)))
            (:runtime result))))))


(defn- close-disposition
  [runtime lifecycle sid]
  (is (= ::flow/ok (::flow/outcome (flow/close! runtime))))
  (let [records (drain-values {:reader lifecycle
                               :cursor (:dao.stream/cursor
                                         (stream/cursor lifecycle :dao.stream/oldest))})]
    (first (filter #(= sid (::flow/stream %)) records))))


(deftest linear-pipeline-drains-under-control-budget
  (doseq [close? [false true]]
    (let [early-settlement (memory-handle)
          settlement (memory-handle)
          doc (document {:app/a-i (memory :ingress) :app/b-i (memory :ingress)
                         :app/c-m (memory nil) :app/d-o (memory :egress)
                         :app/z-m (memory nil) :app/z-o (memory :egress)}
                        (pipeline (tagged :app/b-i) 'app/pass (tagged :app/c-m)
                                  'app/pass (tagged :app/d-o))
                        (pipeline (tagged :app/a-i) 'app/pass (tagged :app/z-m)
                                  'app/pass (tagged :app/z-o)))
          opts (assoc (options {'app/pass identity}
                               {:app/a-i {:settlement-stream settlement}
                                :app/b-i {:settlement-stream early-settlement}})
                      :max-control-events-per-tick 1)
          {:keys [runtime boundary]} (boot doc opts)
          writer (get-in boundary [:app/a-i :writer])]
      (signal! early-settlement :app/b-i (get-in boundary [:app/b-i :writer]) {})
      (let [rt (run-steps runtime 24)]
        (is (= :complete (get-in rt [:streams :app/d-o :disposition ::flow/disposition])))
        (stream/append! writer :input)
        (signal! settlement :app/a-i writer {})
        (if close?
          (do
            (stream/close! (get-in boundary [:app/d-o :reader]))
            (stream/close! (get-in boundary [:app/z-o :reader]))
            (is (= {::flow/disposition :complete}
                   (select-keys (close-disposition rt (:lifecycle opts) :app/z-o)
                                [::flow/disposition ::flow/reason]))))
          (let [settled (run-until-idle rt)]
            (is (every? #(= {:status :ended} (select-keys % [:status :reason :fault]))
                        (vals (:interpreters settled))))
            (is (= {::flow/disposition :complete}
                   (select-keys (get-in settled [:streams :app/z-o :disposition])
                                [::flow/disposition ::flow/reason])))))))))


(deftest faulting-cycle-drains-under-control-budget
  (doseq [close? [false true]]
    (let [settlement (memory-handle)
          doc (document {:app/a-i (memory :ingress) :app/b-ba (memory nil)
                         :app/c-o1 (memory :egress) :app/d-o2 (memory :egress)
                         :app/z-ab (memory nil)}
                        (pipeline [(tagged :app/a-i) (tagged {::flow/ref :app/b-ba ::flow/feedback true})]
                                  'app/fail [(tagged :app/z-ab) (tagged :app/c-o1)])
                        (pipeline (tagged :app/z-ab) 'app/pass [(tagged :app/b-ba) (tagged :app/d-o2)]))
          opts (assoc (options {'app/fail (fn [_] (throw (ex-info "fail" {})))
                                'app/pass identity}
                               {:app/a-i {:settlement-stream settlement}})
                      :max-control-events-per-tick 1)
          {:keys [runtime boundary]} (boot doc opts)
          writer (get-in boundary [:app/a-i :writer])]
      (stream/append! writer :input)
      (signal! settlement :app/a-i writer {})
      (if close?
        (do
          (stream/close! (get-in boundary [:app/c-o1 :reader]))
          (stream/close! (get-in boundary [:app/d-o2 :reader]))
          (is (= {::flow/disposition :partial ::flow/reason :producer-fault}
                 (select-keys (close-disposition runtime (:lifecycle opts) :app/d-o2)
                              [::flow/disposition ::flow/reason]))))
        (let [stage (get-in (run-until-idle runtime) [:interpreters :dao.stream.flow/pipe-1-hop-0])]
          (is (= :faulted (:status stage)))
          (is (= ::flow/partial-upstream (get-in stage [:fault ::flow/outcome]))))))))


(deftest shared-cycle-stream-propagates-producer-fault
  (doseq [ingress? [false true]]
    (let [settlement (memory-handle)
          sid (if ingress? :app/loop :app/i)
          streams (cond-> {:app/loop (memory (when ingress? :ingress)) :app/o (memory :egress)}
                    (not ingress?) (assoc :app/i (memory :ingress)))
          cycle (pipeline (tagged {::flow/ref :app/loop ::flow/feedback true})
                          'app/pass [(tagged :app/loop) (tagged :app/o)])
          doc (if ingress?
                (document streams cycle)
                (document streams cycle (pipeline (tagged :app/i) 'app/fail (tagged :app/loop))))
          opts (options {'app/pass identity 'app/fail (fn [_] (throw (ex-info "fail" {})))}
                        {sid {:settlement-stream settlement}})
          {:keys [runtime boundary]} (boot doc opts)
          writer (get-in boundary [sid :writer])]
      (when-not ingress? (stream/append! writer :input))
      (signal! settlement sid writer (if ingress? {::flow/fault {:code :host-boom}} {}))
      (let [[rt diagnostics]
            (loop [rt runtime steps 20 diagnostics []]
              (if (zero? steps)
                [rt diagnostics]
                (let [result (flow/step! rt)]
                  (recur (:runtime result) (dec steps) (into diagnostics (:diagnostics result))))))
            stage (stage-record rt 0)
            output (get-in rt [:streams :app/o :disposition])]
        (is (= :faulted (:status stage)))
        (is (= 1 (count (filter #{(:fault stage)} diagnostics))))
        (is (= ::flow/partial-upstream (get-in stage [:fault ::flow/outcome])))
        (is (= :producer-fault (get-in stage [:fault ::flow/reason])))
        (is (= {::flow/disposition :partial ::flow/reason :producer-fault}
               (select-keys output [::flow/disposition ::flow/reason])))))))


(deftest quiescent-cycle-preserves-upstream-warning
  (let [settlement (memory-handle)
        doc (document {:app/i (tagged {:dao.stream/type :dao.stream/ringbuffer
                                       :dao.stream.ringbuffer/capacity 1
                                       ::flow/retention :evicting-snapshot ::flow/boundary :ingress})
                       :app/ab (memory nil) :app/ba (memory nil) :app/o2 (memory :egress)}
                      (pipeline [(tagged {::flow/ref :app/i ::flow/gap-policy :adopt})
                                 (tagged {::flow/ref :app/ba ::flow/feedback true})]
                                {:fn 'app/quiet :result :control} (tagged :app/ab))
                      (pipeline (tagged :app/ab) {:fn 'app/quiet :result :control} [(tagged :app/ba) (tagged :app/o2)]))
        opts (assoc-in (options {'app/quiet (constantly {::flow/emit {}})}
                                {:app/i {:settlement-stream settlement}})
                       [:transports :dao.stream/ringbuffer]
                       (assoc caps :dao.stream/create ring/create! :retention-classes #{:evicting-snapshot}))
        {:keys [runtime boundary]} (boot doc opts)
        writer (get-in boundary [:app/i :writer])]
    (stream/append! writer :lost)
    (stream/append! writer :kept)
    (signal! settlement :app/i writer {})
    (let [rt (run-steps runtime 20)
          stage (get-in rt [:interpreters :dao.stream.flow/pipe-1-hop-0])
          output (get-in rt [:streams :app/o2 :disposition])]
      (is (= :upstream-warning (:reason (stage-record rt 0))))
      (is (= :ended (:status stage)))
      (is (= :upstream-warning (:reason stage)))
      (is (= {::flow/disposition :partial ::flow/reason :upstream-warning}
             (select-keys output [::flow/disposition ::flow/reason]))))))


(deftest attached-ringbuffer-covers-fenced-tail
  (let [owner (:dao.stream/handle (ring/create! {:dao.stream/type :dao.stream/ringbuffer
                                                 :dao.stream.ringbuffer/capacity 4}))
        descriptor (stream/descriptor owner)
        settlement (memory-handle)
        doc (document {:app/i (memory :ingress)
                       :app/m (tagged (assoc (:dao.stream/descriptor descriptor)
                                             ::flow/retention :evicting-snapshot))
                       :app/o (memory :egress)}
                      (pipeline (tagged :app/i) 'app/f (tagged :app/m) 'app/f (tagged :app/o)))
        opts (assoc-in (options {'app/f identity} {:app/i {:settlement-stream settlement}})
                       [:transports :dao.stream/ringbuffer]
                       (assoc caps :retention-classes #{:evicting-snapshot}
                              :dao.stream/attach (ring/make-attacher
                                                   {(:dao.stream/identity descriptor) owner})))
        {:keys [runtime boundary]} (boot doc opts)
        writer (get-in boundary [:app/i :writer])]
    (doseq [v [:a :b]] (stream/append! writer v))
    (signal! settlement :app/i writer {})
    (let [rt (run-steps runtime 10)
          attached (get-in rt [:streams :app/m :disposition])
          output (get-in rt [:streams :app/o :disposition])]
      (is (= [:a :b] (drain-values (:app/o boundary))))
      (is (false? (::flow/closable? attached)))
      (is (some? (::flow/tail-cursor attached)))
      (is (= :ended (:status (stage-record rt 1))))
      (is (= :complete (::flow/disposition output)))
      (is (= [] (::flow/faults output)))
      (stream/close! (get-in boundary [:app/o :reader]))
      (is (= ::flow/ok (::flow/outcome (flow/close! rt))))
      (is (= :dao.stream/ok (:dao.stream/outcome (stream/append! owner :still-open)))))))


(defn- reader-handle
  [h read-next close]
  (reify
    stream/IDaoStreamDescriptor
    (descriptor [_] (stream/descriptor h))


    stream/IDaoStreamReader

    (cursor [_ anchor] (stream/cursor h anchor))

    (next [_ cursor] (read-next cursor))


    stream/IDaoStreamClosable

    (close! [_] (close) {:dao.stream/outcome :dao.stream/ok})))


(deftest reverse-acquisition-unwind
  (let [acquired (atom [])
        closed (atom [])
        doc (document {:app/a (memory :ingress) :app/b (memory nil) :app/c (memory :egress)}
                      (pipeline (tagged :app/a) 'app/f (tagged :app/b) 'app/f (tagged :app/c)))
        opts (assoc-in (options {'app/f identity} {:app/a {:settlement-stream (memory-handle)}})
                       [:transports :dao.stream/memory-log :dao.stream/create]
                       (fn [_]
                         (let [n (count (swap! acquired conj :attempt))
                               h (memory-handle)]
                           (if (= n 3)
                             {:dao.stream/outcome :dao.stream/invalid-spec}
                             {:dao.stream/outcome :dao.stream/ok
                              :dao.stream/handle
                              (reify
                                stream/IDaoStreamDescriptor
                                (descriptor [_] (stream/descriptor h))


                                stream/IDaoStreamReader

                                (cursor [_ a] (stream/cursor h a))

                                (next [_ c] (stream/next h c))


                                stream/IDaoStreamWriter

                                (append! [_ v] (stream/append! h v))


                                stream/IDaoStreamClosable

                                (close!
                                  [_]
                                  (swap! closed conj n)
                                  (stream/close! h)))}))))]
    (is (= ::flow/acquisition-failed (::flow/outcome (boot doc opts))))
    (is (= 3 (count @acquired)))
    (is (= [2 1] @closed))))


(deftest attachment-read-transitions
  (doseq [scenario [:exhausted :identity :tail :missing :stalled :terminal :malformed]]
    (let [h (memory-handle)
          closes (atom 0)
          attach-count (atom 0)
          source (reader-handle h (fn [_]
                                    (case scenario
                                      :stalled {:dao.stream/outcome :dao.stream/refused :dao.stream/retry? true}
                                      :terminal {:dao.stream/outcome :dao.stream/refused}
                                      :malformed {:dao.stream/outcome :dao.stream/ok}
                                      {:dao.stream/outcome :dao.stream/end}))
                                #(swap! closes inc))
          settlement (memory-handle)
          doc (document {:app/i (tagged (:dao.stream/descriptor (stream/descriptor h)))
                         :app/o (memory :egress)}
                        (pipeline (tagged :app/i) 'app/f (tagged :app/o)))
          opts (assoc-in (options {'app/f identity} {:app/i {:settlement-stream settlement}})
                         [:transports :dao.stream/memory-log :dao.stream/attach]
                         (fn [_]
                           (if (= 1 (swap! attach-count inc))
                             {:dao.stream/outcome :dao.stream/ok :dao.stream/handle source}
                             (case scenario
                               :exhausted {:dao.stream/outcome :dao.stream/transport-error
                                           :dao.stream/retry? true}
                               :identity {:dao.stream/outcome :dao.stream/ok
                                          :dao.stream/handle (memory-handle)}
                               {:dao.stream/outcome :dao.stream/ok :dao.stream/handle source}))))
          {:keys [runtime boundary]} (boot doc opts)
          before (get-in (stage-record runtime 0) [:in 0 :cursor])]
      (if (= :missing scenario)
        (stream/close! settlement)
        (signal! settlement :app/i h (if (= :tail scenario) {::flow/tail-cursor :unreachable} {})))
      (let [rt (run-steps runtime 20)
            stage (stage-record rt 0)
            expected (case scenario
                       :exhausted ::flow/reattach-exhausted
                       :identity ::flow/identity-mismatch
                       :tail ::flow/tail-mismatch
                       :missing ::flow/missing-settlement
                       :terminal :dao.stream/refused
                       :malformed ::flow/malformed-outcome
                       :stalled nil)]
        (is (= expected (get-in stage [:fault ::flow/outcome])))
        (is (= (if expected :faulted :read-stalled) (get-in stage [:in 0 :status])))
        (when expected (is (= before (get-in stage [:fault :cursor]))))
        (when (= :exhausted scenario)
          (is (= 17 @attach-count))
          (is (= 16 (get-in stage [:in 0 :reattach-attempts])))
          (stream/close! (get-in boundary [:app/o :reader]))
          (is (= ::flow/ok (::flow/outcome (flow/close! rt))))
          (is (= 1 @closes)))))))


(deftest fan-in-budget-and-quantum
  (doseq [[order expected] [[:round-robin [:a1 :b1 :a2 :b2]]
                            [:declaration-order [:a1 :a2 :b1 :b2]]]]
    (let [settlements {:app/a {:settlement-stream (memory-handle)}
                       :app/b {:settlement-stream (memory-handle)}}
          doc (document {:app/a (memory :ingress) :app/b (memory :ingress) :app/o (memory :egress)}
                        (pipeline [(tagged :app/a) (tagged :app/b)]
                                  {:fn 'app/f :fan-in-order order}
                                  (tagged :app/o)))
          {:keys [runtime boundary]} (boot doc (assoc (options {'app/f identity} settlements)
                                                      :max-events-per-tick 4 :max-appends-per-tick 4))]
      (doseq [[sid payloads] [[:app/a [:a1 :a2 :a3]] [:app/b [:b1 :b2 :b3]]]
              value payloads]
        (stream/append! (get-in boundary [sid :writer]) value))
      (let [step (flow/step! runtime)]
        (is (:busy? step))
        (is (= expected (drain-values (:app/o boundary))))
        (run-steps (:runtime step) 2)
        (is (= 6 (count (drain-values (:app/o boundary)))))))))


(defn- scripted-transport
  "A transport whose created writer answers from a per-value script: a map of
   value to a queue of append answers, consumed one per attempt of that value.
   Once a value's queue is spent the append is delegated to the backing memory
   log. A queue may end with the keyword :always to repeat its last answer
   forever instead of accepting. `attempts` records every attempted value."
  [script attempts]
  (assoc caps
         :dao.stream/create
         (fn [_]
           (let [h (memory-handle)
                 queues (atom (into {}
                                    (map (fn [[v qs]]
                                           (let [always? (= :always (last qs))
                                                 answers (if always? (vec (butlast qs)) (vec qs))]
                                             [v (atom {:q answers :always? always?
                                                       :repeat-answer (last answers)})]))
                                         script)))]
             {:dao.stream/outcome :dao.stream/ok
              :dao.stream/handle
              (reify
                stream/IDaoStreamDescriptor
                (descriptor [_] (stream/descriptor h))


                stream/IDaoStreamReader

                (cursor [_ a] (stream/cursor h a))

                (next [_ c] (stream/next h c))


                stream/IDaoStreamWriter

                (append!
                  [_ v]
                  (swap! attempts conj v)
                  (let [entry (get @queues v)
                        answer (if entry
                                 (let [{:keys [q always? repeat-answer]} @entry]
                                   (if (seq q)
                                     (let [a (first q)]
                                       (swap! entry update :q rest)
                                       a)
                                     (if always?
                                       repeat-answer
                                       {:dao.stream/outcome :dao.stream/ok})))
                                 {:dao.stream/outcome :dao.stream/ok})]
                    (if (= :dao.stream/ok (:dao.stream/outcome answer))
                      (stream/append! h v)
                      answer)))


                stream/IDaoStreamClosable

                (close! [_] (stream/close! h)))}))))


(deftest flow-publication-uses-the-shared-emit-step
  (testing "two outputs, retryable full on B twice then success, C follows B"
    (let [attempts (atom [])
          settlement (memory-handle)
          doc (document {:app/i (memory :ingress)
                         :app/o1 (tagged {:dao.stream/type :app/scripted ::flow/boundary :egress})
                         :app/o2 (tagged {:dao.stream/type :app/scripted ::flow/boundary :egress})}
                        (pipeline (tagged :app/i) {:fn 'app/f :result :control}
                                  [(tagged :app/o1) (tagged :app/o2)]))
          opts (assoc-in (options {'app/f (fn [_] {::flow/emit {:out-0 [:A] :out-1 [:B :C]}})}
                                  {:app/i {:settlement-stream settlement}})
                         [:transports :app/scripted]
                         (scripted-transport {:B [{:dao.stream/outcome :dao.stream/full :dao.stream/retry? true}
                                                  {:dao.stream/outcome :dao.stream/full :dao.stream/retry? true}]}
                                             attempts))
          {:keys [runtime boundary]} (boot doc opts)
          writer (get-in boundary [:app/i :writer])]
      (stream/append! writer :event)
      (signal! settlement :app/i writer {})
      (let [first (flow/step! runtime)
            stage (stage-record (:runtime first) 0)]
        (is (= [:A] (drain-values (:app/o1 boundary))))
        (is (= [] (drain-values (:app/o2 boundary))))
        (is (= 1 (get-in stage [:pending :accepted])))
        (is (true? (get-in stage [:pending :retrying?])))
        (is (= (:cursor (get-in runtime [:interpreters :dao.stream.flow/pipe-0-hop-0 :in 0]))
               (get-in stage [:in 0 :cursor])))
        (let [rt (run-steps (:runtime first) 6)]
          (is (= [:A :B :B :B :C] @attempts))
          (is (= [:A] (drain-values (:app/o1 boundary))))
          (is (= [:B :C] (drain-values (:app/o2 boundary))))
          (is (nil? (:pending (stage-record rt 0))))
          (is (= :ended (:status (stage-record rt 0))))))))
  (testing "one writer, manifest last, budget cut resumes without re-accepting"
    (let [attempts (atom [])
          settlement (memory-handle)
          doc (document {:app/i (memory :ingress)
                         :app/o (tagged {:dao.stream/type :app/scripted ::flow/boundary :egress})}
                        (pipeline (tagged :app/i) {:fn 'app/f :result :control :max-appends-per-tick 2}
                                  (tagged :app/o)))
          opts (assoc-in (options {'app/f (fn [_] {::flow/emit [:blob-1 :blob-2 :manifest]})}
                                  {:app/i {:settlement-stream settlement}})
                         [:transports :app/scripted]
                         (scripted-transport {} attempts))
          {:keys [runtime boundary]} (boot doc opts)
          writer (get-in boundary [:app/i :writer])]
      (stream/append! writer :event)
      (signal! settlement :app/i writer {})
      (let [first (flow/step! runtime)
            stage (stage-record (:runtime first) 0)]
        (is (= [:blob-1 :blob-2] (drain-values (:app/o boundary))))
        (is (= 2 (get-in stage [:pending :accepted])))
        (is (nil? (get-in stage [:pending :retrying?])))
        (let [rt (run-steps (:runtime first) 4)]
          (is (= [:blob-1 :blob-2 :manifest] @attempts))
          (is (= [:blob-1 :blob-2 :manifest] (drain-values (:app/o boundary))))
          (is (nil? (:pending (stage-record rt 0)))))))))


(deftest flow-write-budget-is-shared-across-transitions
  (let [attempts (atom [])
        settlement (memory-handle)
        doc (document {:app/i (memory :ingress)
                       :app/o (tagged {:dao.stream/type :app/scripted ::flow/boundary :egress})}
                      (pipeline (tagged :app/i) {:fn 'app/f :result :control :max-appends-per-tick 3}
                                (tagged :app/o)))
        opts (assoc-in (options {'app/f (fn [v] {::flow/emit [v (keyword (str (name v) "-2"))]})}
                                {:app/i {:settlement-stream settlement}})
                       [:transports :app/scripted]
                       (scripted-transport {} attempts))
        {:keys [runtime boundary]} (boot doc opts)
        writer (get-in boundary [:app/i :writer])]
    (stream/append! writer :a)
    (stream/append! writer :b)
    (signal! settlement :app/i writer {})
    (let [first (flow/step! runtime)
          stage (stage-record (:runtime first) 0)]
      (is (= [:a :a-2 :b] (drain-values (:app/o boundary))))
      (is (= 1 (get-in stage [:pending :accepted])))
      (is (= [:a :a-2 :b] @attempts))
      (let [rt (run-steps (:runtime first) 4)]
        (is (= [:a :a-2 :b :b-2] (drain-values (:app/o boundary))))
        (is (= [:a :a-2 :b :b-2] @attempts))
        (is (nil? (:pending (stage-record rt 0))))))))


(deftest flow-close-while-retrying-preserves-prefix-and-diagnostics
  (let [attempts (atom [])
        settlement (memory-handle)
        lifecycle (memory-handle)
        doc (document {:app/i (memory :ingress)
                       :app/o (tagged {:dao.stream/type :app/scripted ::flow/boundary :egress})}
                      (pipeline (tagged :app/i) {:fn 'app/f :result :control} (tagged :app/o)))
        opts (-> (options {'app/f (fn [_] {::flow/emit [:first :second :third]})}
                          {:app/i {:settlement-stream settlement}})
                 (assoc :lifecycle lifecycle)
                 (assoc-in [:transports :app/scripted]
                           (scripted-transport {:second [{:dao.stream/outcome :dao.stream/full :dao.stream/retry? true}
                                                         :always]}
                                               attempts)))
        {:keys [runtime boundary]} (boot doc opts)
        writer (get-in boundary [:app/i :writer])]
    (stream/append! writer :event)
    (signal! settlement :app/i writer {})
    (let [step-result (flow/step! runtime)
          stage (stage-record (:runtime step-result) 0)]
      (is (= [:first] (drain-values (:app/o boundary))))
      (is (= 1 (get-in stage [:pending :accepted])))
      (is (true? (get-in stage [:pending :retrying?])))
      (stream/close! (get-in boundary [:app/o :reader]))
      (let [closed (flow/close! (:runtime step-result))]
        (is (= ::flow/ok (::flow/outcome closed)))
        (is (some #{:second} @attempts))
        (let [records (drain-values {:reader lifecycle
                                     :cursor (:dao.stream/cursor
                                               (stream/cursor lifecycle :dao.stream/oldest))})
              record (first (filter #(= :app/o (::flow/stream %)) records))]
          (is (= :partial (::flow/disposition record)))
          (is (= :interrupted (::flow/reason record)))
          (is (= [[:app/o :first]] (:accepted-prefix (first (::flow/faults record))))))))))


(defn- drive-emit
  "Step `emit-step` like a driver would — resume on `:retry`/`:continue` — until
   it reaches a terminal-ish status, so a direct call matches a multi-step Flow."
  [dests items budget]
  (loop [accepted 0 n 0]
    (let [r (forward/emit-step dests {:items items :accepted accepted} {:write-budget budget})]
      (if (or (contains? #{:complete :terminal :uncertain} (:status r)) (>= n 32))
        r
        (recur (:accepted r) (inc n))))))


(deftest shared-emit-step-and-flow-agree-on-equivalent-scripts
  (doseq [[label script clean? expected-status expected-outcome]
          [["retryable-full" {:second [{:dao.stream/outcome :dao.stream/full :dao.stream/retry? true}
                                       {:dao.stream/outcome :dao.stream/full :dao.stream/retry? true}]}
            true :complete nil]
           ["terminal-full" {:second [{:dao.stream/outcome :dao.stream/full :dao.stream/retry? true}
                                      {:dao.stream/outcome :dao.stream/full}]}
            true :faulted :dao.stream/full]
           ["uncertain-transport" {:second [{:dao.stream/outcome :dao.stream/full :dao.stream/retry? true}
                                            {:dao.stream/outcome :dao.stream/transport-error :dao.stream/retry? true}]}
            false :faulted :dao.stream/transport-error]]]
    (testing label
      (let [items [[:app/o :first] [:app/o :second] [:app/o :third]]
            direct-attempts (atom [])
            direct-writer ((:dao.stream/create (scripted-transport script direct-attempts)) {})
            direct-dests {:app/o {:handle (:dao.stream/handle direct-writer)
                                  :capabilities {:clean-failure? clean?}}}
            direct-result (drive-emit direct-dests items 64)
            flow-attempts (atom [])
            settlement (memory-handle)
            doc (document {:app/i (memory :ingress)
                           :app/o (tagged {:dao.stream/type :app/scripted ::flow/boundary :egress})}
                          (pipeline (tagged :app/i) {:fn 'app/f :result :control} (tagged :app/o)))
            opts (assoc-in (options {'app/f (fn [_] {::flow/emit [:first :second :third]})}
                                    {:app/i {:settlement-stream settlement}})
                           [:transports :app/scripted]
                           (assoc (scripted-transport script flow-attempts) :clean-failure? clean?))
            {:keys [runtime boundary]} (boot doc opts)
            writer (get-in boundary [:app/i :writer])]
        (stream/append! writer :event)
        (signal! settlement :app/i writer {})
        (let [retrying (:runtime (flow/step! runtime))
              rt (run-steps retrying 7)
              stage (stage-record rt 0)]
          (is (= 1 (get-in (stage-record retrying 0) [:pending :accepted])))
          (is (true? (get-in (stage-record retrying 0) [:pending :retrying?])))
          (is (= @direct-attempts @flow-attempts))
          (if (= :complete expected-status)
            (do (is (= :complete (:status direct-result)))
                (is (= 3 (:accepted direct-result)))
                (is (nil? (:pending stage)))
                (is (= [:first :second :third] (drain-values (:app/o boundary)))))
            (do (is (= (if (= "uncertain-transport" label) :uncertain :terminal)
                       (:status direct-result)))
                (is (= 1 (:accepted direct-result)))
                (is (= [:app/o :second] (:item direct-result)))
                (is (= expected-outcome (:outcome direct-result)))
                (is (= :faulted (:status stage)))
                (is (= (:accepted direct-result) (get-in stage [:pending :accepted])))
                (is (nil? (get-in stage [:pending :retrying?])))
                (is (= expected-outcome (get-in stage [:fault ::flow/outcome])))
                (is (= [[:app/o :first]] (get-in stage [:fault :accepted-prefix])))
                (is (= [:first] (drain-values (:app/o boundary))))
                (when (= "uncertain-transport" label)
                  (is (= [:app/o :second] (get-in stage [:fault :uncertain-item])))))))))))


#?(:cljd nil :cljs nil :jolt nil
   :clj
   (do
     (def ^{::flow/reducer true ::flow/init :var} metadata-stage
       (with-meta (fn [_ value] value) {::flow/reducer false ::flow/init :function}))
     (deftest live-var-metadata-precedence
       (let [stage (fn [position]
                     (-> (flow/normalize-live
                           (document {:app/i (memory :ingress) :app/o (memory :egress)}
                                     (pipeline (tagged :app/i) position (tagged :app/o))))
                         :ir :interpreters vals first))]
         (is (= {:reducer true :init :var}
                (select-keys (stage #'metadata-stage) [:reducer :init])))
         (is (= {:reducer true :init :explicit}
                (select-keys (stage {:fn #'metadata-stage :init :explicit}) [:reducer :init])))
         (is (= {:reducer false}
                (select-keys (stage {:fn #'metadata-stage :reducer false}) [:reducer :init])))
         (is (= #{'normalize 'normalize-live 'validate-ir 'boot! 'step! 'close!}
                (set (keys (ns-publics 'dao.stream.flow)))))))))


(deftest partial-upstream-policies-propagate
  (doseq [policy [nil :fault-downstream :end-with-warning]]
    (let [settlement (memory-handle)
          doc (document {:app/i (memory :ingress) :app/m (memory nil)
                         :app/n (memory nil) :app/o (memory :egress)}
                        (pipeline (tagged :app/i) 'app/fail (tagged :app/m))
                        (pipeline (tagged (cond-> {::flow/ref :app/m}
                                            policy (assoc ::flow/on-partial-upstream policy)))
                                  'app/pass (tagged :app/n) 'app/pass (tagged :app/o)))
          {:keys [runtime boundary]}
          (boot doc (options {'app/fail (fn [_] (throw (ex-info "fail" {}))) 'app/pass identity}
                             {:app/i {:settlement-stream settlement}}))
          writer (get-in boundary [:app/i :writer])]
      (stream/append! writer :input)
      (signal! settlement :app/i writer {})
      (let [rt (run-steps runtime 10)
            warn? (= :end-with-warning policy)]
        (is (= (if warn? :ended :faulted)
               (get-in rt [:interpreters :dao.stream.flow/pipe-1-hop-0 :status])))
        (doseq [sid [:app/n :app/o]]
          (let [r (get-in rt [:streams sid :disposition])]
            (is (= :partial (::flow/disposition r)))
            (is (= (if warn? :upstream-warning :producer-fault) (::flow/reason r)))))))))


(deftest host-binding-rejections
  (let [settlement (memory-handle)
        regular (document {:app/i (memory :ingress) :app/o (memory :egress)}
                          (pipeline (tagged :app/i) 'app/f (tagged :app/o)))
        opts (options {'app/f identity} {:app/i {:settlement-stream settlement}})
        lifecycle (:lifecycle opts)
        with-create (fn [f] (assoc-in opts [:transports :dao.stream/memory-log :dao.stream/create] f))
        open-stream (tagged {:dao.stream/type :dao.stream/journal ::flow/mode :open
                             :dao.stream.journal/backend-id :app/backend})
        journal-opts (assoc-in opts [:transports :dao.stream/journal]
                               (assoc caps :dao.stream/open journal/open!))
        journal-input (document {:app/i open-stream :app/o (memory :egress)}
                                (pipeline (tagged :app/i) 'app/f (tagged :app/o)))
        journal-intermediate (document {:app/i (memory :ingress) :app/j open-stream :app/o (memory :egress)}
                                       (pipeline (tagged :app/i) 'app/f (tagged :app/j)
                                                 'app/f (tagged :app/o)))
        feedback (document {:app/i (memory :ingress) :app/l (memory nil)}
                           (pipeline [(tagged :app/i) (tagged {::flow/ref :app/l ::flow/feedback true})]
                                     'app/f (tagged :app/l)))]
    (doseq [[expected doc host] [[::flow/invalid-transport regular (with-create nil)]
                                 [::flow/lifecycle-alias regular
                                  (with-create (fn [_]
                                                 {:dao.stream/outcome :dao.stream/ok
                                                  :dao.stream/handle lifecycle}))]
                                 [::flow/invalid-handle regular
                                  (with-create (fn [_]
                                                 {:dao.stream/outcome :dao.stream/ok
                                                  :dao.stream/handle
                                                  (reader-handle (memory-handle) identity (fn [] nil))}))]
                                 [::flow/missing-backend journal-input journal-opts]
                                 [::flow/invalid-boundary-writer journal-intermediate
                                  (assoc-in journal-opts [:boundary-writers :app/j]
                                            {:finite true :settlement-stream settlement})]
                                 [::flow/feedback-not-immediately-readable feedback
                                  (assoc-in opts [:transports :dao.stream/memory-log :immediately-readable?]
                                            false)]]]
      (is (= expected (::flow/outcome (boot doc host)))))))


(deftest control-poll-budget
  (let [a (memory-handle)
        b (memory-handle)
        doc (document {:app/a (memory :ingress) :app/b (memory :ingress) :app/o (memory :egress)}
                      (pipeline [(tagged :app/a) (tagged :app/b)] 'app/f (tagged :app/o)))
        {:keys [runtime boundary]}
        (boot doc (assoc (options {'app/f identity} {:app/a {:settlement-stream a}
                                                     :app/b {:settlement-stream b}})
                         :max-control-events-per-tick 1))]
    (signal! a :app/a (get-in boundary [:app/a :writer]) {})
    (signal! b :app/b (get-in boundary [:app/b :writer]) {})
    (let [rt (:runtime (flow/step! runtime))]
      (is (= 1 (count (filter :signal (vals (:streams rt))))))
      (is (= 2 (count (filter :signal (vals (:streams (:runtime (flow/step! rt)))))))))))


(deftest reserved-reference-and-literal-errors
  (let [doc (document {:app/o (memory :egress)}
                      (pipeline (tagged :dao.stream.flow/anon-0) 'app/f (tagged :app/o)))]
    (is (= ::flow/invalid-reference (-> doc flow/normalize :errors first :code)))
    (is (keyword? (-> (document {:app/x (tagged :app/y)}) flow/normalize :errors first :code)))))


(defn- fenced-stream
  "In-memory stream resource whose active epoch and committed log live in one
   atom so epoch checks, epoch advancement, close, and append acceptance are
   each a single atomic resource-side transition."
  []
  (let [state (atom {:identity (str (random-uuid))
                     :values []
                     :closed? false
                     :epoch 1})
        handle (reify
                 stream/IDaoStreamDescriptor
                 (descriptor
                   [_]
                   (let [id (:identity @state)]
                     {:dao.stream/outcome :dao.stream/ok
                      :dao.stream/descriptor {:dao.stream/type log/transport-type
                                              :dao.stream/identity id}
                      :dao.stream/identity id}))


                 stream/IDaoStreamReader

                 (cursor
                   [_ anchor]
                   (let [s @state]
                     (case anchor
                       :dao.stream/oldest
                       {:dao.stream/outcome :dao.stream/ok
                        :dao.stream/cursor {:dao.stream.memory-log/identity (:identity s)
                                            :dao.stream.memory-log/position 0}}
                       :dao.stream/newest
                       {:dao.stream/outcome :dao.stream/ok
                        :dao.stream/cursor {:dao.stream.memory-log/identity (:identity s)
                                            :dao.stream.memory-log/position (count (:values s))}}
                       {:dao.stream/outcome :dao.stream/invalid-anchor})))

                 (next
                   [_ cursor-value]
                   (let [s @state
                         pos (:dao.stream.memory-log/position cursor-value)
                         tail (count (:values s))]
                     (cond
                       (not= (:identity s) (:dao.stream.memory-log/identity cursor-value))
                       {:dao.stream/outcome :dao.stream/cursor-mismatch}

                       (< pos tail)
                       {:dao.stream/outcome :dao.stream/ok
                        :dao.stream/value (nth (:values s) pos)
                        :dao.stream/cursor {:dao.stream.memory-log/identity (:identity s)
                                            :dao.stream.memory-log/position (inc pos)}}

                       (:closed? s)
                       {:dao.stream/outcome :dao.stream/end}

                       :else
                       {:dao.stream/outcome :dao.stream/blocked})))


                 stream/IDaoStreamClosable

                 (close!
                   [_]
                   (swap! state assoc :closed? true)
                   {:dao.stream/outcome :dao.stream/ok}))]
    {:state state :handle handle}))


(defn- advance-epoch!
  "Atomically advance the active epoch of a fenced stream resource."
  [{:keys [state]}]
  (:epoch (swap! state update :epoch inc)))


(defn- fenced-writer
  "Resource-boundary writer handle checking lease-epoch and committing value in
   one atomic swap! transition against the stream resource state."
  [{:keys [state handle]} lease-epoch]
  (reify
    stream/IDaoStreamDescriptor
    (descriptor [_] (stream/descriptor handle))


    stream/IDaoStreamWriter

    (append!
      [_ value]
      (let [out (volatile! nil)]
        (swap! state
               (fn [s]
                 (cond
                   (:closed? s)
                   (do (vreset! out {:dao.stream/outcome :dao.stream/closed}) s)

                   (not= (:epoch s) lease-epoch)
                   (do (vreset! out {:dao.stream/outcome :dao.stream/refused}) s)

                   :else
                   (do (vreset! out {:dao.stream/outcome :dao.stream/ok})
                       (update s :values conj value)))))
        @out))))


(deftest single-writer-validation-and-alias-multiplicity
  (let [shared {:dao.stream/type :dao.stream/memory-log
                :dao.stream/identity "shared-cmd"
                ::flow/single-writer? true}
        aliased-two-stages
        (document {:app/i1 (memory :ingress)
                   :app/i2 (memory :ingress)
                   :app/z (tagged shared)
                   :app/a (tagged shared)}
                  (pipeline (tagged :app/i1) 'app/f (tagged :app/z))
                  (pipeline (tagged :app/i2) 'app/f (tagged :app/a)))
        same-stage-two-ports
        (document {:app/i (memory :ingress)
                   :app/z (tagged shared)
                   :app/a (tagged shared)}
                  (pipeline (tagged :app/i) 'app/f
                            [(tagged {::flow/ref :app/z ::flow/port :p1})
                             (tagged {::flow/ref :app/a ::flow/port :p2})]))
        ingress-plus-stage-direct
        (document {:app/loop (tagged {:dao.stream/type :dao.stream/memory-log
                                      ::flow/boundary :ingress
                                      ::flow/single-writer? true})
                   :app/o (memory :egress)}
                  (pipeline (tagged {::flow/ref :app/loop ::flow/feedback true})
                            'app/f [(tagged :app/loop) (tagged :app/o)]))
        ingress-plus-stage-aliased
        (document {:app/z (tagged (assoc shared ::flow/boundary :ingress))
                   :app/a (tagged (assoc shared ::flow/boundary :ingress))
                   :app/o (memory :egress)}
                  (pipeline (tagged {::flow/ref :app/z ::flow/feedback true})
                            'app/f [(tagged :app/a) (tagged :app/o)]))
        alias-mismatch
        (document {:app/i (memory :ingress)
                   :app/z (tagged shared)
                   :app/a (tagged (dissoc shared ::flow/single-writer?))}
                  (pipeline (tagged :app/i) 'app/f (tagged :app/z)))
        bad-flag
        (document {:app/i (memory :ingress)
                   :app/o (tagged {:dao.stream/type :dao.stream/memory-log
                                   ::flow/boundary :egress
                                   ::flow/single-writer? :yes})}
                  (pipeline (tagged :app/i) 'app/f (tagged :app/o)))
        valid-one-writer
        (document {:app/i (memory :ingress)
                   :app/cmd (tagged shared)
                   :app/o (memory :egress)}
                  (pipeline (tagged :app/i) 'app/f (tagged :app/cmd) 'app/f (tagged :app/o)))]
    (doseq [doc [aliased-two-stages same-stage-two-ports
                 ingress-plus-stage-direct ingress-plus-stage-aliased]]
      (let [res (flow/normalize doc)]
        (is (= ::flow/invalid-surface (::flow/outcome res)))
        (is (= ::flow/multiple-writers (-> res :errors first :code)))))
    (is (= ::flow/alias-conflict (-> alias-mismatch flow/normalize :errors first :code)))
    (is (= ::flow/invalid-stream (-> bad-flag flow/normalize :errors first :code)))
    (let [ok (flow/normalize valid-one-writer)
          ir (:ir ok)
          ;; Direct validate-ir check on IR with >1 stage output targeting :app/cmd
          bad-ir-two-outs (assoc-in ir [:interpreters :dao.stream.flow/pipe-0-hop-0 :out]
                                    [{:port :out-0 :stream :app/cmd}
                                     {:port :out-1 :stream :app/cmd}])
          ;; Direct validate-ir check on IR with external ingress + stage output
          bad-ir-ingress (assoc-in ir [:streams :app/cmd :boundary] :ingress)]
      (is (= ::flow/ok (::flow/outcome ok)))
      (is (true? (get-in ir [:streams :app/cmd :single-writer?])))
      (is (= ::flow/ok (::flow/outcome (flow/validate-ir ir))))
      (is (= ::flow/multiple-writers (-> (flow/validate-ir bad-ir-two-outs) :errors first :code)))
      (is (= ::flow/multiple-writers (-> (flow/validate-ir bad-ir-ingress) :errors first :code))))))


(deftest single-writer-boot-fails-closed-without-authority
  (let [settlement (memory-handle)
        acquisitions (atom 0)
        cmd-handle (memory-handle)
        cmd-desc (:dao.stream/descriptor (stream/descriptor cmd-handle))
        stage-writer-doc
        (document {:app/i (memory :ingress)
                   :app/cmd (tagged (assoc cmd-desc ::flow/single-writer? true))
                   :app/o (memory :egress)}
                  (pipeline (tagged :app/i) 'app/f (tagged :app/cmd) 'app/f (tagged :app/o)))
        ingress-writer-doc
        (document {:app/i (tagged {:dao.stream/type :dao.stream/memory-log
                                   ::flow/boundary :ingress
                                   ::flow/single-writer? true})
                   :app/o (memory :egress)}
                  (pipeline (tagged :app/i) 'app/f (tagged :app/o)))
        reader-only-doc
        (document {:app/cmd (tagged (assoc cmd-desc ::flow/single-writer? true))
                   :app/o (memory :egress)}
                  (pipeline (tagged :app/cmd) 'app/f (tagged :app/o)))
        base-opts (-> (options {'app/f identity} {:app/i {:settlement-stream settlement}})
                      (assoc-in [:transports :dao.stream/memory-log :dao.stream/create]
                                (fn [spec] (swap! acquisitions inc) (log/create! spec)))
                      (assoc-in [:transports :dao.stream/memory-log :dao.stream/attach]
                                (fn [_]
                                  (swap! acquisitions inc)
                                  {:dao.stream/outcome :dao.stream/ok :dao.stream/handle cmd-handle})))]
    ;; Missing writer authority for stage-written :single-writer? stream fails before acquisition
    (is (= ::flow/missing-writer-authority (::flow/outcome (boot stage-writer-doc base-opts))))
    (is (= 0 @acquisitions))
    ;; Missing writer authority for ingress :single-writer? stream fails before acquisition
    (is (= ::flow/missing-writer-authority (::flow/outcome (boot ingress-writer-doc base-opts))))
    (is (= 0 @acquisitions))
    ;; Non-writable handle in :writers fails closed before acquisition
    (is (= ::flow/invalid-handle
           (::flow/outcome (boot stage-writer-doc
                                 (assoc-in base-opts [:transports :dao.stream/memory-log :writers :app/cmd]
                                           (reader-handle cmd-handle identity (fn [] nil)))))))
    (is (= 0 @acquisitions))
    ;; Identity mismatch on injected writer fails closed before acquisition
    (let [other (fenced-stream)]
      (is (= ::flow/identity-mismatch
             (::flow/outcome (boot stage-writer-doc
                                   (assoc-in base-opts [:transports :dao.stream/memory-log :writers :app/cmd]
                                             (fenced-writer other 1))))))
      (is (= 0 @acquisitions)))
    ;; Read-only observer of :single-writer? attached stream boots without writer authority
    (let [obs-opts (assoc base-opts :boundary-writers {:app/cmd {:settlement-stream settlement}})
          res (boot reader-only-doc obs-opts)]
      (is (= ::flow/ok (::flow/outcome res)))
      (stream/close! (get-in res [:boundary :app/o :reader]))
      (signal! settlement :app/cmd cmd-handle {})
      (is (= ::flow/ok (::flow/outcome (flow/close! (run-steps (:runtime res) 6))))))))


(deftest single-writer-stale-epoch-rejects-stage-and-ingress-appends
  ;; 1. Internal stage append routed through fenced writer handle
  (let [settlement (memory-handle)
        cmd-stream (fenced-stream)
        cmd-handle (:handle cmd-stream)
        cmd-desc (:dao.stream/descriptor (stream/descriptor cmd-handle))
        writer (fenced-writer cmd-stream 1)
        doc (document {:app/i (memory :ingress)
                       :app/cmd (tagged (assoc cmd-desc ::flow/single-writer? true))
                       :app/o (memory :egress)}
                      (pipeline (tagged :app/i) 'app/f (tagged :app/cmd) 'app/f (tagged :app/o)))
        opts (-> (options {'app/f identity} {:app/i {:settlement-stream settlement}})
                 (assoc-in [:transports :dao.stream/memory-log :dao.stream/attach]
                           (fn [_] {:dao.stream/outcome :dao.stream/ok :dao.stream/handle cmd-handle}))
                 (assoc-in [:transports :dao.stream/memory-log :writers :app/cmd] writer))
        {:keys [runtime boundary] :as booted} (boot doc opts)
        in-writer (get-in boundary [:app/i :writer])]
    (is (= ::flow/ok (::flow/outcome booted)))
    (stream/append! in-writer :ok-1)
    (let [rt1 (run-steps runtime 4)]
      (is (= [:ok-1] (drain-values (:app/o boundary))))
      ;; Advance epoch -> lease 1 is now stale
      (advance-epoch! cmd-stream)
      (stream/append! in-writer :stale-2)
      (signal! settlement :app/i in-writer {})
      (let [rt2 (run-steps rt1 10)
            stage0 (stage-record rt2 0)
            cmd-disp (get-in rt2 [:streams :app/cmd :disposition])
            out-disp (get-in rt2 [:streams :app/o :disposition])]
        (is (= :faulted (:status stage0)))
        (is (= :dao.stream/refused (get-in stage0 [:fault ::flow/outcome])))
        (is (= :producer-fault (:reason stage0)))
        ;; Downstream stream is never corrupted with :stale-2
        (is (= [:ok-1] (drain-values (:app/o boundary))))
        (is (= :partial (::flow/disposition cmd-disp)))
        (is (= :producer-fault (::flow/reason cmd-disp)))
        (is (= :partial (::flow/disposition out-disp)))
        (is (= :producer-fault (::flow/reason out-disp)))
        (stream/close! (get-in boundary [:app/o :reader]))
        (is (= ::flow/ok (::flow/outcome (flow/close! rt2)))))))
  ;; 2. External ingress append routed through fenced writer handle
  (let [settlement (memory-handle)
        in-stream (fenced-stream)
        in-handle (:handle in-stream)
        in-desc (:dao.stream/descriptor (stream/descriptor in-handle))
        writer (fenced-writer in-stream 1)
        doc (document {:app/i (tagged (assoc in-desc ::flow/boundary :ingress ::flow/single-writer? true))
                       :app/o (memory :egress)}
                      (pipeline (tagged :app/i) 'app/f (tagged :app/o)))
        opts (-> (options {'app/f identity} {:app/i {:settlement-stream settlement}})
                 (assoc-in [:transports :dao.stream/memory-log :dao.stream/attach]
                           (fn [_] {:dao.stream/outcome :dao.stream/ok :dao.stream/handle in-handle}))
                 (assoc-in [:transports :dao.stream/memory-log :writers :app/i] writer))
        {:keys [runtime boundary] :as booted} (boot doc opts)
        in-writer (get-in boundary [:app/i :writer])]
    (is (= ::flow/ok (::flow/outcome booted)))
    (is (= :dao.stream/ok (:dao.stream/outcome (stream/append! in-writer :ok-1))))
    (advance-epoch! in-stream)
    (is (= :dao.stream/refused (:dao.stream/outcome (stream/append! in-writer :stale-2))))
    (signal! settlement :app/i in-writer {})
    (let [rt (run-steps runtime 6)]
      (is (= [:ok-1] (drain-values (:app/o boundary))))
      (stream/close! (get-in boundary [:app/o :reader]))
      (is (= ::flow/ok (::flow/outcome (flow/close! rt)))))))


(deftest retry-success-at-budget-boundary
  (let [attempts (atom [])
        settlement (memory-handle)
        doc (document {:app/i (memory :ingress)
                       :app/o (tagged {:dao.stream/type :app/scripted ::flow/boundary :egress})}
                      (pipeline (tagged :app/i)
                                {:fn 'app/f :result :control :max-appends-per-tick 1}
                                (tagged :app/o)))
        opts (assoc-in (options {'app/f (fn [_] {::flow/emit [:a :b]})}
                                {:app/i {:settlement-stream settlement}})
                       [:transports :app/scripted]
                       (scripted-transport {:a [{:dao.stream/outcome :dao.stream/full
                                                 :dao.stream/retry? true}]} attempts))
        {:keys [runtime boundary]} (boot doc opts)
        writer (get-in boundary [:app/i :writer])]
    (stream/append! writer :event)
    (signal! settlement :app/i writer {})
    (let [blocked (:runtime (flow/step! runtime))
          resumed (:runtime (flow/step! blocked))
          pending (:pending (stage-record resumed 0))]
      (is (true? (get-in (stage-record blocked 0) [:pending :retrying?])))
      (is (= 1 (:accepted pending)))
      (is (nil? (:retrying? pending)))
      (is (= [:a :a] @attempts))
      (is (nil? (:pending (stage-record (:runtime (flow/step! resumed)) 0))))
      (is (= [:a :a :b] @attempts)))))
