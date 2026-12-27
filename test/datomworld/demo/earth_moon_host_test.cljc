(ns datomworld.demo.earth-moon-host-test
  (:require #?(:cljd ["dart:convert" :as convert]
               :default [dao.stream.base64 :as base64])
            #?@(:cljd [] :clj [[clojure.java.io :as io]])
            #?@(:cljd [] :clj [[clojure.set :as set]])
            #?@(:cljd [] :clj [[dao.stream.ringbuffer :as rb]])
            [clojure.test :refer [deftest is testing]]
            [dao.host.bytes :as bytes]
            [dao.stream :as stream]
            [dao.stream.flow :as flow]
            [datomworld.demo.earth-moon-host :as host]
            [datomworld.demo.earth-moon-session :as session]
            [datomworld.demo.earth-moon-vm :as em-vm])
  #?@(:cljd [] :clj [(:import (java.io PushbackReader))]))


(def ^:private metrics-800 {:pixel-width 800 :pixel-height 600 :dpi-scale 1.0})
(def ^:private metrics-640 {:pixel-width 640 :pixel-height 480 :dpi-scale 1.0})
(def ^:private metrics-2x2 {:pixel-width 2 :pixel-height 2 :dpi-scale 1.0})


(defn- make-fake-device
  "Create a controllable fake Boundary 2 native WGPU device for deterministic
   causal pass, readback, and close testing."
  [{:keys [facts-atom on-append on-close]}]
  (let [appended* (atom [])]
    {:appended* appended*
     :device
     (reify
       stream/IDaoStreamWriter
       (append!
         [_ cmd]
         (swap! appended* conj cmd)
         (if on-append
           (on-append cmd facts-atom)
           (do
             (swap! facts-atom conj {:dao.nao.wgpu/event :dao.nao.wgpu/submitted
                                     :dao.nao.wgpu/request (:dao.nao.wgpu/request cmd)})
             (stream/outcome-result :dao.stream/ok))))


       stream/IDaoStreamClosable

       (close!
         [_]
         (if on-close
           (on-close)
           (stream/outcome-result :dao.stream/ok))))}))


(defn- encode-b64
  [raw-bytes]
  #?(:cljd (convert/base64Encode raw-bytes)
     :default (base64/encode raw-bytes)))


(defn- solid-rgba-b64
  [width height r g b a]
  (let [n (* width height)
        buf (bytes/alloc (* n 4))]
    (dotimes [i n]
      (let [o (* i 4)]
        (bytes/set! buf o r)
        (bytes/set! buf (+ o 1) g)
        (bytes/set! buf (+ o 2) b)
        (bytes/set! buf (+ o 3) a)))
    (encode-b64 buf)))


(deftest boundary1-ringbuffer-driver-round-trip
  (testing "open, tick, input, surface with asset superseding, render, stop, close"
    (let [reads* (atom [])
          h (host/open-connection
              {:interpret! (fn [_h {:keys [op metrics] :as req}]
                             (case op
                               :earth-moon/open {:status :ready :metrics metrics}
                               :earth-moon/read-asset (do (swap! reads* conj req) nil)
                               :earth-moon/render {:status :presented}
                               :earth-moon/close {:status :closed}))})]
      (try
        (let [open-reply (host/exchange! h :earth-moon/open {:mode :window :metrics metrics-800})]
          (is (= :ready (:status open-reply)))
          (is (= :ready (:phase @(:session h)))))
        (host/exchange! h :earth-moon/read-asset {:asset :earth})
        (is (= 1 (count @reads*)))
        (is (= 1 (count (:pending @(:session h)))))
        ;; Surface change retires pending asset read in epoch 0 and reissues in epoch 1
        (host/surface! h metrics-640 true)
        (is (= 1 (:epoch @(:session h))))
        (is (= 2 (count @reads*)))
        (is (= 0 (:epoch (first @reads*))))
        (is (= 1 (:epoch (second @reads*))))
        ;; Late reply for epoch 0 is ignored by asset-reply!
        (is (nil? (host/asset-reply! h (first @reads*) {:status :loaded :texture :old})))
        ;; Current reply for epoch 1 settles
        (let [settled (host/asset-reply! h (second @reads*) {:status :loaded :texture :new})]
          (is (= :loaded (:status settled)))
          (is (empty? (:pending @(:session h)))))
        ;; Tick & input & render
        (host/tick! h 100)
        (host/tick! h 116)
        (let [s1 (get-in @(:session h) [:input :playback :seconds])]
          (is (pos? s1))
          (host/input! h {:input/kind :input/keyboard :phase :down :code :space})
          (host/tick! h 132)
          (is (= s1 (get-in @(:session h) [:input :playback :seconds]))))
        (let [r (host/exchange! h :earth-moon/render {:frame :f1})]
          (is (= :presented (:status r)))
          (is (= :f1 (:last-presented @(:session h))))
          (is (= 1 (:presented-count @(:session h)))))
        (host/stop! h)
        (is (true? (:stop? @(:session h))))
        (let [c (host/exchange! h :earth-moon/close {})]
          (is (= :closed (:status c)))
          (is (= :closed (:phase @(:session h))))
          (is (true? (:facts-ended? @(:session h)))))
        (finally
          (session/close-input! @(:session h)))))))


(deftest p1-1-delayed-pass-submission-and-rollback
  (testing "delayed GPU submission (> 8 ms / multiple polls) retains planned refs and commits only on :submitted"
    (let [clock-us* (atom 0)
          facts-atom (atom [])
          pass-req* (atom nil)
          poll-count* (atom 0)
          {:keys [device]}
          (make-fake-device
            {:facts-atom facts-atom
             :on-append (fn [cmd f*]
                          (if (= :dao.nao.wgpu/pass (:dao.nao.wgpu/op cmd))
                            (do
                              (reset! pass-req* (:dao.nao.wgpu/request cmd))
                              ;; Emit a non-terminal event only (partial facts)
                              (swap! f* conj {:dao.nao.wgpu/event :dao.nao.wgpu/dispatched
                                              :dao.nao.wgpu/request (:dao.nao.wgpu/request cmd)})
                              (stream/outcome-result :dao.stream/ok))
                            (do
                              (swap! f* conj {:dao.nao.wgpu/event :dao.nao.wgpu/submitted
                                              :dao.nao.wgpu/request (:dao.nao.wgpu/request cmd)})
                              (stream/outcome-result :dao.stream/ok))))})
          ctx {:device device :facts facts-atom :refs (atom {}) :generation (atom 0)}
          gpu (host/make-offscreen-gpu
                ctx
                {:now-us-fn (fn [] @clock-us*)
                 :poll-window-us 8000
                 :sleep-fn (fn [] nil)
                 :poll-fn (fn [_]
                            (swap! clock-us* + 4500)
                            (let [n (swap! poll-count* inc)]
                              ;; Deliver :submitted only on the 3rd poll (second poll-pass! call)
                              (when (= n 3)
                                (swap! facts-atom conj {:dao.nao.wgpu/event :dao.nao.wgpu/submitted
                                                        :dao.nao.wgpu/request @pass-req*}))))})
          {:keys [ctx state]} gpu]
      (host/configure-offscreen! ctx state metrics-2x2)
      (let [pre-refs @(:refs ctx)
            planned-refs (-> pre-refs
                             (assoc-in [:output :revision] [2 0])
                             (assoc-in [:depth :revision] [2 0]))
            prepared {:command {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/steps []}
                      :refs planned-refs
                      :lowered {:passes []}
                      :req 1}
            origin {:render-id 42 :frame :f-delayed :epoch 0 :width 2 :height 2}
            res1 (host/submit-pass! ctx state prepared origin)]
        ;; First poll window (> 8 ms) returns :pending
        (is (= :pending (:status res1)))
        ;; Planned revisions MUST NOT be committed yet
        (is (= pre-refs @(:refs ctx)))
        ;; Pending pass state and partial facts MUST still be retained
        (is (some? (:pending-pass @state)))
        (is (= planned-refs (get-in @state [:pending-pass :prepared :refs])))
        (is (seq @facts-atom))
        ;; Second poll window receives :submitted and commits planned revisions
        (let [res2 (host/poll-pass! ctx state)]
          (is (= :submitted (:status res2)))
          (is (= origin (:origin res2)))
          (is (nil? (:pending-pass @state)))
          (is (= planned-refs @(:refs ctx)))))))

  (testing "delayed :refused (occlusion) clears pending pass and rolls back planned refs cleanly"
    (let [clock-us* (atom 0)
          facts-atom (atom [])
          pass-req* (atom nil)
          poll-count* (atom 0)
          {:keys [device]}
          (make-fake-device
            {:facts-atom facts-atom
             :on-append (fn [cmd f*]
                          (if (= :dao.nao.wgpu/pass (:dao.nao.wgpu/op cmd))
                            (do
                              (reset! pass-req* (:dao.nao.wgpu/request cmd))
                              (stream/outcome-result :dao.stream/ok))
                            (do
                              (swap! f* conj {:dao.nao.wgpu/event :dao.nao.wgpu/submitted
                                              :dao.nao.wgpu/request (:dao.nao.wgpu/request cmd)})
                              (stream/outcome-result :dao.stream/ok))))})
          ctx {:device device :facts facts-atom :refs (atom {}) :generation (atom 0)}
          gpu (host/make-offscreen-gpu
                ctx
                {:now-us-fn (fn [] @clock-us*)
                 :poll-window-us 8000
                 :sleep-fn (fn [] nil)
                 :poll-fn (fn [_]
                            (swap! clock-us* + 4500)
                            (let [n (swap! poll-count* inc)]
                              (when (= n 3)
                                (swap! facts-atom conj {:dao.nao.wgpu/event :dao.nao.wgpu/refused
                                                        :dao.nao.wgpu/reason :validation
                                                        :dao.nao.wgpu/detail "surface occluded"
                                                        :dao.nao.wgpu/request @pass-req*}))))})
          {:keys [ctx state]} gpu]
      (host/configure-offscreen! ctx state metrics-2x2)
      (let [pre-refs @(:refs ctx)
            planned-refs (assoc-in pre-refs [:output :revision] [9 0])
            prepared {:command {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/steps []}
                      :refs planned-refs
                      :lowered {:passes []}
                      :req 1}
            res1 (host/submit-pass! ctx state prepared {:render-id 7 :frame :f-refused :epoch 0 :width 2 :height 2})]
        (is (= :pending (:status res1)))
        (is (= pre-refs @(:refs ctx)))
        (let [res2 (host/poll-pass! ctx state)]
          (is (= :refused (:status res2)))
          (is (= :skipped (:outcome res2)))
          (is (nil? (:pending-pass @state)))
          ;; Planned revisions MUST remain rolled back
          (is (= pre-refs @(:refs ctx))))))))


(deftest p1-2-originating-frame-readback-attribution
  (testing "delayed readback across ticks and input settles against originating frame, never a newer scene request"
    (let [clock-us* (atom 0)
          facts-atom (atom [])
          rb-req* (atom nil)
          deliver-readback?* (atom false)
          delivered* (atom [])
          f1-b64 (solid-rgba-b64 2 2 200 100 50 255)
          {:keys [device]}
          (make-fake-device
            {:facts-atom facts-atom
             :on-append (fn [cmd f*]
                          (let [op (:dao.nao.wgpu/op cmd)
                                req (:dao.nao.wgpu/request cmd)]
                            (if (= :dao.nao.wgpu/readback op)
                              (do
                                (reset! rb-req* req)
                                (stream/outcome-result :dao.stream/ok))
                              (do
                                (swap! f* conj {:dao.nao.wgpu/event :dao.nao.wgpu/submitted
                                                :dao.nao.wgpu/request req})
                                (stream/outcome-result :dao.stream/ok)))))})
          ctx {:device device :facts facts-atom :refs (atom {}) :generation (atom 0)}
          gpu (host/make-offscreen-gpu
                ctx
                {:now-us-fn (fn [] @clock-us*)
                 :poll-window-us 8000
                 :sleep-fn (fn [] nil)
                 :poll-fn (fn [_]
                            (swap! clock-us* + 4500)
                            (when (and @deliver-readback?* @rb-req*)
                              (let [r @rb-req*]
                                (reset! rb-req* nil)
                                (swap! facts-atom conj {:dao.nao.wgpu/event :dao.nao.wgpu/readback-ready
                                                        :dao.nao.wgpu/request r
                                                        :dao.nao.wgpu/data f1-b64
                                                        :dao.nao.wgpu/stride 8}))))})
          h (host/open-connection
              {:interpret! (fn [h {:keys [op metrics] :as req}]
                             (case op
                               :earth-moon/open {:status :ready :metrics metrics}
                               :earth-moon/render
                               (host/render-window!
                                 gpu req
                                 {:target-metrics (:metrics @(:session h))
                                  :current-epoch (:epoch @(:session h))
                                  :textures {}
                                  :on-pixels! (fn [pixels w h-px origin]
                                                (swap! delivered* conj
                                                       {:render-id (:render-id origin)
                                                        :frame (:frame origin)
                                                        :epoch (:epoch origin)
                                                        :width w
                                                        :height h-px
                                                        :r (bytes/get pixels 0)}))
                                  :settle! (fn [origin reply]
                                             (host/reply! h (:req origin) reply))})
                               :earth-moon/close {:status :closed}))})]
      (try
        (host/exchange! h :earth-moon/open {:mode :window :metrics metrics-2x2})
        ;; Tick 1: submit frame F1; pass succeeds, readback times out > 8ms -> stays pending
        (host/tick! h 100)
        (let [frame1 (session/frame @(:session h))
              res1 (host/exchange! h :earth-moon/render {:frame frame1})]
          (is (nil? res1) "Delayed readback leaves originating render request pending")
          (is (host/offscreen-busy? gpu))
          (is (= 0 (:presented-count @(:session h))))
          (is (nil? (:last-presented @(:session h))))
          ;; Advance animation & input so frame2 differs from frame1
          (host/tick! h 250)
          (host/input! h {:input/kind :input/keyboard :phase :down :code :space})
          (let [frame2 (session/frame @(:session h))]
            (is (not= frame1 frame2))
            ;; Now allow F1's readback to complete while Tick 2 requests frame2
            (reset! deliver-readback?* true)
            (let [res2 (host/exchange! h :earth-moon/render {:frame frame2})]
              ;; Newer request req-2 MUST NOT be marked :presented with F1's pixels!
              (is (= :skipped (:status res2)))
              ;; Originating request req-1 MUST be settled as :presented with frame1!
              (is (= 1 (:presented-count @(:session h))))
              (is (= frame1 (:last-presented @(:session h))))
              (is (= 1 (count @delivered*)))
              (is (= frame1 (:frame (first @delivered*))))
              (is (= 200 (:r (first @delivered*))))
              (is (not (host/offscreen-busy? gpu))))))
        (finally
          (host/exchange! h :earth-moon/close {})
          (session/close-input! @(:session h))))))

  (testing "delayed readback across resize / epoch change is discarded and never presented"
    (let [clock-us* (atom 0)
          facts-atom (atom [])
          rb-req* (atom nil)
          deliver-readback?* (atom false)
          delivered* (atom [])
          f1-b64 (solid-rgba-b64 2 2 10 20 30 255)
          {:keys [device]}
          (make-fake-device
            {:facts-atom facts-atom
             :on-append (fn [cmd f*]
                          (let [op (:dao.nao.wgpu/op cmd)
                                req (:dao.nao.wgpu/request cmd)]
                            (if (= :dao.nao.wgpu/readback op)
                              (do
                                (reset! rb-req* req)
                                (stream/outcome-result :dao.stream/ok))
                              (do
                                (swap! f* conj {:dao.nao.wgpu/event :dao.nao.wgpu/submitted
                                                :dao.nao.wgpu/request req})
                                (stream/outcome-result :dao.stream/ok)))))})
          ctx {:device device :facts facts-atom :refs (atom {}) :generation (atom 0)}
          gpu (host/make-offscreen-gpu
                ctx
                {:now-us-fn (fn [] @clock-us*)
                 :poll-window-us 8000
                 :sleep-fn (fn [] nil)
                 :poll-fn (fn [_]
                            (swap! clock-us* + 4500)
                            (when (and @deliver-readback?* @rb-req*)
                              (let [r @rb-req*]
                                (reset! rb-req* nil)
                                (swap! facts-atom conj {:dao.nao.wgpu/event :dao.nao.wgpu/readback-ready
                                                        :dao.nao.wgpu/request r
                                                        :dao.nao.wgpu/data f1-b64
                                                        :dao.nao.wgpu/stride 8}))))})
          h (host/open-connection
              {:interpret! (fn [h {:keys [op metrics] :as req}]
                             (case op
                               :earth-moon/open {:status :ready :metrics metrics}
                               :earth-moon/render
                               (host/render-window!
                                 gpu req
                                 {:target-metrics (:metrics @(:session h))
                                  :current-epoch (:epoch @(:session h))
                                  :textures {}
                                  :on-pixels! (fn [pixels w h-px origin]
                                                (swap! delivered* conj [w h-px (:epoch origin) (bytes/get pixels 0)]))
                                  :settle! (fn [origin reply]
                                             (host/reply! h (:req origin) reply))})
                               :earth-moon/close {:status :closed}))})]
      (try
        (host/exchange! h :earth-moon/open {:mode :window :metrics metrics-2x2})
        (host/tick! h 100)
        (is (nil? (host/exchange! h :earth-moon/render {:frame (session/frame @(:session h))})))
        (is (host/offscreen-busy? gpu))
        ;; Resize surface -> epoch increments to 1, dimensions change to 4x4
        (host/surface! h {:pixel-width 4 :pixel-height 4 :dpi-scale 1.0} true)
        (is (= 1 (:epoch @(:session h))))
        ;; Stale epoch-0 2x2 readback completes now
        (reset! deliver-readback?* true)
        (let [status (host/advance-window-pending!
                       gpu
                       (:epoch @(:session h))
                       (:metrics @(:session h))
                       (fn [pixels w h-px origin]
                         (swap! delivered* conj [w h-px (:epoch origin) (bytes/get pixels 0)]))
                       (fn [origin reply]
                         (host/reply! h (:req origin) reply)))]
          (is (= :completed status))
          ;; Stale pixels MUST be discarded, never delivered or presented!
          (is (empty? @delivered*))
          (is (= 0 (:presented-count @(:session h))))
          (is (nil? (:last-presented @(:session h))))
          (is (empty? (:pending @(:session h)))))
        (finally
          (host/exchange! h :earth-moon/close {})
          (session/close-input! @(:session h)))))))


(deftest p2-2-close-error-propagation
  (testing "close-device! returns {:ok? false} and retains gpu* ownership on transport error"
    (let [facts-atom (atom [])
          {:keys [device]} (make-fake-device
                             {:facts-atom facts-atom
                              :on-close (fn [] (stream/outcome-result :dao.stream/transport-error))})
          gpu (host/make-offscreen-gpu {:device device :facts facts-atom :refs (atom {}) :generation (atom 0)})
          gpu* (atom gpu)
          res (host/close-device! gpu*)]
      (is (false? (:ok? res)))
      (is (= :dao.stream/transport-error (get-in res [:result :dao.stream/outcome])))
      (is (some? (:error res)))
      ;; Ownership retained on failure
      (is (identical? gpu @gpu*))))

  (testing "close-device! returns {:ok? false} and retains gpu* ownership on thrown exception"
    (let [facts-atom (atom [])
          {:keys [device]} (make-fake-device
                             {:facts-atom facts-atom
                              :on-close (fn [] (throw (ex-info "boom close" {:code :eio})))})
          gpu (host/make-offscreen-gpu {:device device :facts facts-atom :refs (atom {}) :generation (atom 0)})
          gpu* (atom gpu)
          res (host/close-device! gpu*)]
      (is (false? (:ok? res)))
      (is (= "boom close" (ex-message (:error res))))
      (is (identical? gpu @gpu*))))

  (testing "exchange! :earth-moon/close propagates failure through session (:close-failed) and throws when configured"
    (let [facts-atom (atom [])
          {:keys [device]} (make-fake-device
                             {:facts-atom facts-atom
                              :on-close (fn [] (stream/outcome-result :dao.stream/transport-error))})
          gpu* (atom (host/make-offscreen-gpu {:device device :facts facts-atom :refs (atom {}) :generation (atom 0)}))
          h (host/open-connection
              {:throw-on-failure? true
               :interpret! (fn [_h {:keys [op metrics]}]
                             (case op
                               :earth-moon/open {:status :ready :metrics metrics}
                               :earth-moon/close
                               (let [res (host/close-device! gpu*)]
                                 (if (:ok? res)
                                   {:status :closed}
                                   {:status :failed
                                    :message (ex-message (:error res))
                                    :error (:error res)
                                    :result (:result res)}))))})]
      (try
        (host/exchange! h :earth-moon/open {:mode :window :metrics metrics-800})
        (is (thrown-with-msg? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs js/Error)
                              #"Native GPU device close failed"
              (host/exchange! h :earth-moon/close {})))
        (is (= :close-failed (:phase @(:session h))))
        (is (some? @gpu*) "GPU ownership retained when close fails")
        (finally
          (session/close-input! @(:session h)))))))


#?(:cljd nil :clj
   (deftest r2-p1-1-cljd-reader-conditional-precedence
     (testing "reading earth_moon_host.cljc with #{:cljd :clj} selects Dart branches with zero JVM-only symbols"
       (let [forms (binding [*ns* (the-ns 'datomworld.demo.earth-moon-host)]
                     (with-open [r (PushbackReader.
                                     (io/reader "src/cljc/datomworld/demo/earth_moon_host.cljc"))]
                       (loop [acc []]
                         (let [form (read {:read-cond :allow :features #{:cljd :clj} :eof ::eof} r)]
                           (if (= ::eof form)
                             acc
                             (recur (conj acc form)))))))
             fn-forms (into {} (keep (fn [f]
                                       (when (and (seq? f)
                                                  (contains? #{'defn 'defn-} (first f)))
                                         [(second f) f]))
                                     forms))
             syms (fn [form]
                    (set (filter symbol? (tree-seq coll? seq form))))
             jvm-only-syms #{'System/currentTimeMillis
                             'System/nanoTime
                             'Throwable
                             '.addSuppressed}
             now-ms-form (get fn-forms 'now-ms)
             now-us-form (get fn-forms 'now-us)
             attach-suppressed-form (get fn-forms 'attach-suppressed!)]
         (is (some? now-ms-form))
         (is (some? now-us-form))
         (is (some? attach-suppressed-form))
         (is (empty? (set/intersection jvm-only-syms (syms now-ms-form))))
         (is (empty? (set/intersection jvm-only-syms (syms now-us-form))))
         (is (empty? (set/intersection jvm-only-syms (syms attach-suppressed-form))))
         (is (empty? (set/intersection jvm-only-syms (syms forms)))
             "No form in earth_moon_host.cljc may select JVM-only symbols under #{:cljd :clj}")
         (is (contains? (syms now-ms-form) '.-millisecondsSinceEpoch))
         (is (contains? (syms now-us-form) '.-microsecondsSinceEpoch))))))


(deftest r2-p1-2-bounded-boundary2-fact-retention
  (testing "1,000 submitted commands + 1,000 completion watermarks + send-sync! timeout retain 0 idle facts"
    (let [clock-us* (atom 0)
          facts-atom (atom [])
          completed-seq* (atom 0)
          timeout-mode?* (atom false)
          {:keys [device]}
          (make-fake-device
            {:facts-atom facts-atom
             :on-append (fn [cmd f*]
                          (let [req (:dao.nao.wgpu/request cmd)]
                            (if @timeout-mode?*
                              (do
                                (swap! f* conj {:dao.nao.wgpu/event :dao.nao.wgpu/dispatched
                                                :dao.nao.wgpu/request req})
                                (stream/outcome-result :dao.stream/ok))
                              (let [n (swap! completed-seq* inc)]
                                (swap! f* conj
                                       {:dao.nao.wgpu/event :dao.nao.wgpu/submitted
                                        :dao.nao.wgpu/request req}
                                       {:dao.nao.wgpu/event :dao.nao.wgpu/completed
                                        :dao.nao.wgpu/watermark n})
                                (when (zero? (mod n 25))
                                  (swap! f* conj {:dao.nao.wgpu/event :dao.nao.wgpu/diagnostic
                                                  :dao.nao.wgpu/seq n}))
                                (stream/outcome-result :dao.stream/ok)))))})
          gpu (host/make-offscreen-gpu
                {:device device :facts facts-atom :refs (atom {}) :generation (atom 0)}
                {:now-us-fn (fn [] @clock-us*)
                 :poll-window-us 8000
                 :sleep-fn (fn [] nil)
                 :poll-fn (fn [_] (swap! clock-us* + 5000))})
          ctx (:ctx gpu)]
      (dotimes [i 1000]
        (host/send-sync! ctx {:dao.nao.wgpu/op :dao.nao.wgpu/resource
                              :dao.nao.wgpu/id i}))
      (is (= 0 (count @facts-atom)) "Idle facts collector must retain 0 facts after 1,000 commands")
      (is (= 1000 (:dao.nao.wgpu/watermark @(:last-completed* ctx))))
      (is (= 16 (count @(:diagnostics* ctx))) "Non-request diagnostics must be strictly bounded")
      (is (= (vec (range 625 1001 25)) (mapv :dao.nao.wgpu/seq @(:diagnostics* ctx))))
      #?(:cljd nil :clj (is (not (instance? clojure.lang.APersistentVector$SubVector @(:diagnostics* ctx)))
                            "Diagnostic tail must be materialized into a fresh PersistentVector"))
      ;; Verify send-sync! timeout also prunes its request-specific facts
      (reset! timeout-mode?* true)
      (is (thrown-with-msg? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs js/Error)
                            #"GPU command timed out"
            (host/send-sync! ctx {:dao.nao.wgpu/op :dao.nao.wgpu/resource
                                  :dao.nao.wgpu/id :timeout-test})))
      (is (= 0 (count @facts-atom)) "Timed-out request facts must be pruned cleanly"))))


(deftest r2-p2-2-deferred-render-failure-settlement
  (testing "delayed pass refusal during subsequent poll settles originating request and invokes :on-render-failure"
    (let [clock-us* (atom 0)
          facts-atom (atom [])
          pass-req* (atom nil)
          deliver-failure?* (atom false)
          failures* (atom [])
          replies* (atom [])
          {:keys [device]}
          (make-fake-device
            {:facts-atom facts-atom
             :on-append (fn [cmd f*]
                          (let [op (:dao.nao.wgpu/op cmd)
                                req (:dao.nao.wgpu/request cmd)]
                            (if (= :dao.nao.wgpu/pass op)
                              (do
                                (reset! pass-req* req)
                                (stream/outcome-result :dao.stream/ok))
                              (do
                                (swap! f* conj {:dao.nao.wgpu/event :dao.nao.wgpu/submitted
                                                :dao.nao.wgpu/request req})
                                (stream/outcome-result :dao.stream/ok)))))})
          gpu (host/make-offscreen-gpu
                {:device device :facts facts-atom :refs (atom {}) :generation (atom 0)}
                {:now-us-fn (fn [] @clock-us*)
                 :poll-window-us 8000
                 :sleep-fn (fn [] nil)
                 :poll-fn (fn [_]
                            (swap! clock-us* + 5000)
                            (when (and @deliver-failure?* @pass-req*)
                              (let [r @pass-req*]
                                (reset! pass-req* nil)
                                (swap! facts-atom conj {:dao.nao.wgpu/event :dao.nao.wgpu/refused
                                                        :dao.nao.wgpu/reason :validation
                                                        :dao.nao.wgpu/detail "pipeline invalid"
                                                        :dao.nao.wgpu/request r}))))})
          h (host/open-connection
              {:on-reply (fn [_h req reply]
                           (swap! replies* conj {:req req :reply reply}))
               :on-render-failure (fn [host-conn req reply]
                                    (swap! failures* conj {:host host-conn :req req :reply reply}))
               :interpret! (fn [h {:keys [op metrics] :as req}]
                             (case op
                               :earth-moon/open {:status :ready :metrics metrics}
                               :earth-moon/render
                               (host/render-window!
                                 gpu req
                                 {:target-metrics (:metrics @(:session h))
                                  :current-epoch (:epoch @(:session h))
                                  :textures {}
                                  :on-pixels! (fn [_ _ _ _] nil)
                                  :settle! (fn [origin reply]
                                             (host/reply! h (:req origin) reply))
                                  :on-render-failure (fn [origin reply]
                                                       (when-let [f (:on-render-failure h)]
                                                         (f h (:req origin) reply)))})
                               :earth-moon/close {:status :closed}))})]
      (try
        (host/exchange! h :earth-moon/open {:mode :window :metrics metrics-2x2})
        (host/tick! h 100)
        ;; Turn 1: pass stays pending
        (is (nil? (host/exchange! h :earth-moon/render {:frame (session/frame @(:session h))})))
        (is (host/offscreen-busy? gpu))
        (let [origin-req (first (vals (:pending @(:session h))))]
          (is (= :earth-moon/render (:op origin-req)))
          ;; Turn 2: subsequent polling turn delivers refusal
          (reset! deliver-failure?* true)
          (let [status (host/advance-window-pending!
                         gpu
                         (:epoch @(:session h))
                         (:metrics @(:session h))
                         (fn [_ _ _ _] nil)
                         (fn [origin reply]
                           (host/reply! h (:req origin) reply))
                         (fn [origin reply]
                           (when-let [f (:on-render-failure h)]
                             (f h (:req origin) reply))))]
            (is (= :failed status))
            (is (not (host/offscreen-busy? gpu)))
            ;; Originating request settled as :failed in session
            (is (empty? (:pending @(:session h))))
            (is (= :failed (:status (:reply @(:session h)))))
            (is (= (:id origin-req) (:id (:reply @(:session h)))))
            ;; :on-render-failure invoked with originating request and failed reply
            (is (= 1 (count @failures*)))
            (is (= origin-req (:req (first @failures*))))
            (is (= :failed (:status (:reply (first @failures*)))))))
        (finally
          (host/exchange! h :earth-moon/close {})
          (session/close-input! @(:session h)))))))


(deftest r3-p2-terminal-failures-and-max-pending-age
  (testing ":dao.nao.wgpu/acceptance-unknown settles :failed, invokes :on-render-failure, and clears pending state"
    (let [clock-us* (atom 0)
          clock-ms* (atom 1000)
          facts-atom (atom [])
          pass-req* (atom nil)
          deliver-unknown?* (atom false)
          failures* (atom [])
          {:keys [device]}
          (make-fake-device
            {:facts-atom facts-atom
             :on-append (fn [cmd f*]
                          (let [op (:dao.nao.wgpu/op cmd)
                                req (:dao.nao.wgpu/request cmd)]
                            (if (= :dao.nao.wgpu/pass op)
                              (do
                                (reset! pass-req* req)
                                (stream/outcome-result :dao.stream/ok))
                              (do
                                (swap! f* conj {:dao.nao.wgpu/event :dao.nao.wgpu/submitted
                                                :dao.nao.wgpu/request req})
                                (stream/outcome-result :dao.stream/ok)))))})
          gpu (host/make-offscreen-gpu
                {:device device :facts facts-atom :refs (atom {}) :generation (atom 0)}
                {:now-us-fn (fn [] @clock-us*)
                 :now-ms-fn (fn [] @clock-ms*)
                 :poll-window-us 8000
                 :max-pending-ms 5000
                 :sleep-fn (fn [] nil)
                 :poll-fn (fn [_]
                            (swap! clock-us* + 5000)
                            (when (and @deliver-unknown?* @pass-req*)
                              (let [r @pass-req*]
                                (reset! pass-req* nil)
                                (swap! facts-atom conj {:dao.nao.wgpu/event :dao.nao.wgpu/acceptance-unknown
                                                        :dao.nao.wgpu/request r}))))})
          h (host/open-connection
              {:on-render-failure (fn [host-conn req reply]
                                    (swap! failures* conj {:host host-conn :req req :reply reply}))
               :interpret! (fn [h {:keys [op metrics] :as req}]
                             (case op
                               :earth-moon/open {:status :ready :metrics metrics}
                               :earth-moon/render
                               (host/render-window!
                                 gpu req
                                 {:target-metrics (:metrics @(:session h))
                                  :current-epoch (:epoch @(:session h))
                                  :textures {}
                                  :on-pixels! (fn [_ _ _ _] nil)
                                  :settle! (fn [origin reply]
                                             (host/reply! h (:req origin) reply))
                                  :on-render-failure (fn [origin reply]
                                                       (when-let [f (:on-render-failure h)]
                                                         (f h (:req origin) reply)))})
                               :earth-moon/close {:status :closed}))})]
      (try
        (host/exchange! h :earth-moon/open {:mode :window :metrics metrics-2x2})
        (host/tick! h 100)
        (is (nil? (host/exchange! h :earth-moon/render {:frame (session/frame @(:session h))})))
        (is (host/offscreen-busy? gpu))
        (let [origin-req (first (vals (:pending @(:session h))))]
          (reset! deliver-unknown?* true)
          (let [status (host/advance-window-pending!
                         gpu
                         (:epoch @(:session h))
                         (:metrics @(:session h))
                         (fn [_ _ _ _] nil)
                         (fn [origin reply]
                           (host/reply! h (:req origin) reply))
                         (fn [origin reply]
                           (when-let [f (:on-render-failure h)]
                             (f h (:req origin) reply))))]
            (is (= :failed status))
            (is (not (host/offscreen-busy? gpu)))
            (is (empty? (:pending @(:session h))))
            (is (= :failed (:status (:reply @(:session h)))))
            (is (= (:id origin-req) (:id (:reply @(:session h)))))
            (is (= 1 (count @failures*)))
            (is (= origin-req (:req (first @failures*))))))
        (finally
          (host/exchange! h :earth-moon/close {})
          (session/close-input! @(:session h))))))

  (testing "max pending age expiration settles wedged pass and readback :failed and clears pending state"
    (let [clock-us* (atom 0)
          clock-ms* (atom 1000)
          facts-atom (atom [])
          failures* (atom [])
          {:keys [device]}
          (make-fake-device
            {:facts-atom facts-atom
             :on-append (fn [cmd f*]
                          (let [op (:dao.nao.wgpu/op cmd)
                                req (:dao.nao.wgpu/request cmd)]
                            (if (= :dao.nao.wgpu/pass op)
                              (stream/outcome-result :dao.stream/ok)
                              (do
                                (swap! f* conj {:dao.nao.wgpu/event :dao.nao.wgpu/submitted
                                                :dao.nao.wgpu/request req})
                                (stream/outcome-result :dao.stream/ok)))))})
          gpu (host/make-offscreen-gpu
                {:device device :facts facts-atom :refs (atom {}) :generation (atom 0)}
                {:now-us-fn (fn [] @clock-us*)
                 :now-ms-fn (fn [] @clock-ms*)
                 :poll-window-us 8000
                 :max-pending-ms 5000
                 :sleep-fn (fn [] nil)
                 :poll-fn (fn [_] (swap! clock-us* + 5000))})
          h (host/open-connection
              {:on-render-failure (fn [host-conn req reply]
                                    (swap! failures* conj {:host host-conn :req req :reply reply}))
               :interpret! (fn [h {:keys [op metrics] :as req}]
                             (case op
                               :earth-moon/open {:status :ready :metrics metrics}
                               :earth-moon/render
                               (host/render-window!
                                 gpu req
                                 {:target-metrics (:metrics @(:session h))
                                  :current-epoch (:epoch @(:session h))
                                  :textures {}
                                  :on-pixels! (fn [_ _ _ _] nil)
                                  :settle! (fn [origin reply]
                                             (host/reply! h (:req origin) reply))
                                  :on-render-failure (fn [origin reply]
                                                       (when-let [f (:on-render-failure h)]
                                                         (f h (:req origin) reply)))})
                               :earth-moon/close {:status :closed}))})]
      (try
        (host/exchange! h :earth-moon/open {:mode :window :metrics metrics-2x2})
        (host/tick! h 100)
        (is (nil? (host/exchange! h :earth-moon/render {:frame (session/frame @(:session h))})))
        (is (host/offscreen-busy? gpu))
        ;; Before max-pending-ms, still pending
        (swap! clock-ms* + 4000)
        (is (= :pending (host/advance-window-pending!
                          gpu
                          (:epoch @(:session h))
                          (:metrics @(:session h))
                          (fn [_ _ _ _] nil)
                          (fn [origin reply]
                            (host/reply! h (:req origin) reply))
                          (fn [origin reply]
                            (when-let [f (:on-render-failure h)]
                              (f h (:req origin) reply))))))
        (is (host/offscreen-busy? gpu))
        ;; After max-pending-ms (1000 -> 6000 = 5000 ms elapsed), settles :failed and clears pending
        (swap! clock-ms* + 1000)
        (let [origin-req (first (vals (:pending @(:session h))))
              status (host/advance-window-pending!
                       gpu
                       (:epoch @(:session h))
                       (:metrics @(:session h))
                       (fn [_ _ _ _] nil)
                       (fn [origin reply]
                         (host/reply! h (:req origin) reply))
                       (fn [origin reply]
                         (when-let [f (:on-render-failure h)]
                           (f h (:req origin) reply))))]
          (is (= :failed status))
          (is (not (host/offscreen-busy? gpu)))
          (is (empty? (:pending @(:session h))))
          (is (= :failed (:status (:reply @(:session h)))))
          (is (= (:id origin-req) (:id (:reply @(:session h)))))
          (is (= 1 (count @failures*))))
        (finally
          (host/exchange! h :earth-moon/close {})
          (session/close-input! @(:session h))))))

  (testing "readback-failed on current frame settles :failed and invokes :on-render-failure"
    (let [clock-us* (atom 0)
          clock-ms* (atom 1000)
          facts-atom (atom [])
          rb-req* (atom nil)
          deliver-rb-fail?* (atom false)
          failures* (atom [])
          {:keys [device]}
          (make-fake-device
            {:facts-atom facts-atom
             :on-append (fn [cmd f*]
                          (let [op (:dao.nao.wgpu/op cmd)
                                req (:dao.nao.wgpu/request cmd)]
                            (if (= :dao.nao.wgpu/readback op)
                              (do
                                (reset! rb-req* req)
                                (stream/outcome-result :dao.stream/ok))
                              (do
                                (swap! f* conj {:dao.nao.wgpu/event :dao.nao.wgpu/submitted
                                                :dao.nao.wgpu/request req})
                                (stream/outcome-result :dao.stream/ok)))))})
          gpu (host/make-offscreen-gpu
                {:device device :facts facts-atom :refs (atom {}) :generation (atom 0)}
                {:now-us-fn (fn [] @clock-us*)
                 :now-ms-fn (fn [] @clock-ms*)
                 :poll-window-us 8000
                 :sleep-fn (fn [] nil)
                 :poll-fn (fn [_]
                            (swap! clock-us* + 5000)
                            (when (and @deliver-rb-fail?* @rb-req*)
                              (let [r @rb-req*]
                                (reset! rb-req* nil)
                                (swap! facts-atom conj {:dao.nao.wgpu/event :dao.nao.wgpu/readback-failed
                                                        :dao.nao.wgpu/request r}))))})
          h (host/open-connection
              {:on-render-failure (fn [host-conn req reply]
                                    (swap! failures* conj {:host host-conn :req req :reply reply}))
               :interpret! (fn [h {:keys [op metrics] :as req}]
                             (case op
                               :earth-moon/open {:status :ready :metrics metrics}
                               :earth-moon/render
                               (host/render-window!
                                 gpu req
                                 {:target-metrics (:metrics @(:session h))
                                  :current-epoch (:epoch @(:session h))
                                  :textures {}
                                  :on-pixels! (fn [_ _ _ _] nil)
                                  :settle! (fn [origin reply]
                                             (host/reply! h (:req origin) reply))
                                  :on-render-failure (fn [origin reply]
                                                       (when-let [f (:on-render-failure h)]
                                                         (f h (:req origin) reply)))})
                               :earth-moon/close {:status :closed}))})]
      (try
        (host/exchange! h :earth-moon/open {:mode :window :metrics metrics-2x2})
        (host/tick! h 100)
        (is (nil? (host/exchange! h :earth-moon/render {:frame (session/frame @(:session h))})))
        (is (host/offscreen-busy? gpu))
        (reset! deliver-rb-fail?* true)
        (let [origin-req (first (vals (:pending @(:session h))))
              status (host/advance-window-pending!
                       gpu
                       (:epoch @(:session h))
                       (:metrics @(:session h))
                       (fn [_ _ _ _] nil)
                       (fn [origin reply]
                         (host/reply! h (:req origin) reply))
                       (fn [origin reply]
                         (when-let [f (:on-render-failure h)]
                           (f h (:req origin) reply))))]
          (is (= :failed status))
          (is (not (host/offscreen-busy? gpu)))
          (is (empty? (:pending @(:session h))))
          (is (= :failed (:status (:reply @(:session h)))))
          (is (= (:id origin-req) (:id (:reply @(:session h)))))
          (is (= 1 (count @failures*))))
        (finally
          (host/exchange! h :earth-moon/close {})
          (session/close-input! @(:session h)))))))


(deftest r4-p2-throwing-on-render-failure-settles-once
  (testing "throwing on-render-failure during readback-failed settles and invokes callback exactly once"
    (let [clock-us* (atom 0)
          clock-ms* (atom 1000)
          facts-atom (atom [])
          rb-req* (atom nil)
          deliver-rb-fail?* (atom false)
          settle-count* (atom 0)
          failure-count* (atom 0)
          {:keys [device]}
          (make-fake-device
            {:facts-atom facts-atom
             :on-append (fn [cmd f*]
                          (let [op (:dao.nao.wgpu/op cmd)
                                req (:dao.nao.wgpu/request cmd)]
                            (if (= :dao.nao.wgpu/readback op)
                              (do
                                (reset! rb-req* req)
                                (stream/outcome-result :dao.stream/ok))
                              (do
                                (swap! f* conj {:dao.nao.wgpu/event :dao.nao.wgpu/submitted
                                                :dao.nao.wgpu/request req})
                                (stream/outcome-result :dao.stream/ok)))))})
          gpu (host/make-offscreen-gpu
                {:device device :facts facts-atom :refs (atom {}) :generation (atom 0)}
                {:now-us-fn (fn [] @clock-us*)
                 :now-ms-fn (fn [] @clock-ms*)
                 :poll-window-us 8000
                 :sleep-fn (fn [] nil)
                 :poll-fn (fn [_]
                            (swap! clock-us* + 5000)
                            (when (and @deliver-rb-fail?* @rb-req*)
                              (let [r @rb-req*]
                                (reset! rb-req* nil)
                                (swap! facts-atom conj {:dao.nao.wgpu/event :dao.nao.wgpu/readback-failed
                                                        :dao.nao.wgpu/request r}))))})
          h (host/open-connection
              {:interpret! (fn [h {:keys [op metrics] :as req}]
                             (case op
                               :earth-moon/open {:status :ready :metrics metrics}
                               :earth-moon/render
                               (host/render-window!
                                 gpu req
                                 {:target-metrics (:metrics @(:session h))
                                  :current-epoch (:epoch @(:session h))
                                  :textures {}
                                  :on-pixels! (fn [_ _ _ _] nil)
                                  :settle! (fn [origin reply]
                                             (swap! settle-count* inc)
                                             (host/reply! h (:req origin) reply))
                                  :on-render-failure (fn [_origin _reply]
                                                       (swap! failure-count* inc)
                                                       (throw (ex-info "render failure escalated" {})))})
                               :earth-moon/close {:status :closed}))})]
      (try
        (host/exchange! h :earth-moon/open {:mode :window :metrics metrics-2x2})
        (host/tick! h 100)
        (is (nil? (host/exchange! h :earth-moon/render {:frame (session/frame @(:session h))})))
        (is (host/offscreen-busy? gpu))
        (reset! deliver-rb-fail?* true)
        (is (thrown-with-msg? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs js/Error)
                              #"render failure escalated"
              (host/advance-window-pending!
                gpu
                (:epoch @(:session h))
                (:metrics @(:session h))
                (fn [_ _ _ _] nil)
                (fn [origin reply]
                  (swap! settle-count* inc)
                  (host/reply! h (:req origin) reply))
                (fn [_origin _reply]
                  (swap! failure-count* inc)
                  (throw (ex-info "render failure escalated" {}))))))
        (is (= 1 @settle-count*))
        (is (= 1 @failure-count*))
        (is (not (host/offscreen-busy? gpu)))
        (is (empty? (:pending @(:session h))))
        (is (= :failed (:status (:reply @(:session h)))))
        (finally
          (host/exchange! h :earth-moon/close {})
          (session/close-input! @(:session h)))))))


(deftest unified-driver-session-and-yin-vm-round-trip
  (testing "yin-vm-enabled? parses --yin-vm flag and truthy env strings"
    (is (false? (host/yin-vm-enabled? [] nil)))
    (is (false? (host/yin-vm-enabled? ["--headless"] "0")))
    (is (true? (host/yin-vm-enabled? ["--headless" "--yin-vm"] nil)))
    (doseq [v ["1" "true" "TRUE" "yes" "YES"]]
      (is (true? (host/yin-vm-enabled? [] v)))))

  (testing "identical Boundary 1 lifecycle across :driver :session and :driver :yin-vm"
    (doseq [driver [:session :yin-vm]]
      (let [reads* (atom [])
            replies* (atom [])
            renders* (atom 0)
            closed* (atom false)
            h (host/open-connection
                {:driver driver
                 :vm-config {:mode :window
                             :drag-action :orbit
                             :load-assets? true
                             :metrics metrics-800}
                 :on-reply (fn [_h req reply]
                             (swap! replies* conj {:op (:op req) :status (:status reply)}))
                 :interpret! (fn [_h {:keys [op metrics] :as req}]
                               (case op
                                 :earth-moon/open {:status :ready :metrics metrics}
                                 :earth-moon/read-asset (do (swap! reads* conj req) nil)
                                 :earth-moon/render (do (swap! renders* inc) {:status :presented})
                                 :earth-moon/close (do (reset! closed* true) {:status :closed})))})]
        (try
          (if (= :yin-vm driver)
            (host/pump! h)
            (do
              (host/exchange! h :earth-moon/open {:mode :window :drag-action :orbit :metrics metrics-800})
              (host/exchange! h :earth-moon/read-asset {:asset :earth})
              (host/exchange! h :earth-moon/read-asset {:asset :moon})))
          (is (= :ready (:phase (host/session-state h))))
          (is (= 2 (count @reads*)))
          (is (= 2 (count (:pending (host/session-state h)))))

          ;; Settle :moon in epoch 0, leave :earth pending
          (let [moon-req (first (filter #(= :moon (:asset %)) @reads*))
                earth-req (first (filter #(= :earth (:asset %)) @reads*))]
            (host/asset-reply! h moon-req {:status :loaded :texture {:width 64 :height 64 :source-id :moon}})
            (is (= 1 (count (:pending (host/session-state h)))))

            ;; Surface resize bumps epoch to 1 and reissues pending :earth read
            (host/surface! h metrics-640 true)
            (is (= 1 (:epoch (host/session-state h))))
            (is (= metrics-640 (:metrics (host/session-state h))))
            (is (= 3 (count @reads*)))
            (let [reissued-earth (last @reads*)]
              (is (= :earth (:asset reissued-earth)))
              (is (= 1 (:epoch reissued-earth)))
              ;; Late epoch-0 reply is ignored
              (is (nil? (host/asset-reply! h earth-req {:status :loaded :texture {:width 1 :height 1}})))
              ;; Epoch-1 reply settles
              (is (= :loaded (:status (host/asset-reply! h reissued-earth {:status :loaded
                                                                           :texture {:width 128 :height 64 :source-id :earth}}))))
              (is (empty? (:pending (host/session-state h))))))

          ;; Tick + render + Space pause input
          (host/tick! h 100)
          (when (= :session driver)
            (host/exchange! h :earth-moon/render {:frame (session/frame (host/session-state h))}))
          (host/tick! h 116)
          (when (= :session driver)
            (host/exchange! h :earth-moon/render {:frame (session/frame (host/session-state h))}))
          (is (= 2 @renders*))
          (is (= 2 (:presented-count (host/session-state h))))
          (let [s1 (get-in (host/session-state h) [:input :playback :seconds])]
            (is (pos? s1))
            (host/input! h {:input/kind :input/keyboard :phase :down :code :space})
            (host/tick! h 132)
            (is (= s1 (get-in (host/session-state h) [:input :playback :seconds]))))

          ;; Stop & close halt cleanly
          (host/stop! h)
          (is (true? (:stop? (host/session-state h))))
          (when (= :session driver)
            (host/exchange! h :earth-moon/close {}))
          (is (true? @closed*))
          (is (true? (host/halted? h)))
          (is (= :closed (:phase (host/session-state h))))
          (finally
            (when (= :session driver)
              (session/close-input! (host/session-state h)))
            (host/close-connection! h)))))))


(deftest r1-p1-manual-exchange-arguments-and-driver-validation
  (testing "P3.10: open-connection rejects unsupported :driver values"
    (is (thrown-with-msg? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs js/Error)
                          #"Unsupported Earth/Moon host driver"
          (host/open-connection {:driver :typo}))))

  (testing "P1.4: manual :yin-vm exchange! preserves arguments for all 5 Boundary 1 operations"
    (let [seen* (atom [])
          h (host/open-connection
              {:driver :yin-vm
               :vm-config {:mode :manual}
               :interpret! (fn [_h {:keys [op] :as req}]
                             (swap! seen* conj req)
                             (case op
                               :earth-moon/open {:status :ready :metrics (:metrics req)}
                               :earth-moon/read-asset {:status :missing}
                               :earth-moon/render {:status :offscreen-submitted}
                               :earth-moon/capture {:status :captured :width 800 :height 600}
                               :earth-moon/close {:status :closed}))})]
      (try
        (is (= :ready (:status (host/exchange! h :earth-moon/open
                                               {:mode :offscreen
                                                :drag-action :orbit
                                                :metrics metrics-800}))))
        (is (= :missing (:status (host/exchange! h :earth-moon/read-asset {:asset :earth}))))
        (is (= :offscreen-submitted (:status (host/exchange! h :earth-moon/render {:mode :offscreen}))))
        (let [render-id (:id (last @seen*))]
          (is (= :captured (:status (host/exchange! h :earth-moon/capture {:render-id render-id}))))
          (is (= render-id (:render-id (last @seen*)))))
        (is (= :closed (:status (host/exchange! h :earth-moon/close {}))))
        (let [[open-req asset-req render-req capture-req close-req] @seen*]
          (is (= :offscreen (:mode open-req)))
          (is (= metrics-800 (:metrics open-req)))
          (is (= :earth (:asset asset-req)))
          (is (= :offscreen (:mode render-req)))
          (is (= (:id render-req) (:render-id capture-req)))
          (is (= :earth-moon/close (:op close-req))))
        (finally
          (host/close-connection! h))))))


(deftest r1-p1-resize-during-async-render-and-failure-settlement
  (testing "P1.5: surface resize during in-flight async render preserves physical render ownership"
    (let [renders* (atom [])
          h (host/open-connection
              {:driver :yin-vm
               :vm-config {:mode :window
                           :load-assets? false
                           :metrics metrics-800}
               :interpret! (fn [_h {:keys [op metrics] :as req}]
                             (case op
                               :earth-moon/open {:status :ready :metrics metrics}
                               :earth-moon/render (do (swap! renders* conj req) nil)
                               :earth-moon/close {:status :closed}))})]
      (try
        (host/pump! h)
        (host/tick! h 100)
        (is (= 1 (count @renders*)))
        (let [r1 (first @renders*)]
          (is (= 0 (:epoch r1)))
          (is (= metrics-800 (:metrics r1)))
          ;; Resize while r1 is still in-flight!
          (host/surface! h metrics-640 true)
          (is (= 1 (:epoch (host/session-state h))))
          ;; Ticking in epoch 1 MUST NOT emit a second render while r1 is still pending.
          (host/tick! h 116)
          (is (= 1 (count @renders*))
              "No overlapping render emitted while epoch-0 physical render is still in-flight")
          ;; Now r1 settles (stale epoch 0) -> retired without incrementing presented-count,
          ;; and VM immediately emits r2 for epoch 1 with resized metrics!
          (host/reply! h r1 {:status :presented})
          (is (= 0 (:presented-count (host/session-state h))))
          (is (= 2 (count @renders*)))
          (let [r2 (second @renders*)]
            (is (= 1 (:epoch r2)))
            (is (= metrics-640 (:metrics r2)))
            (host/reply! h r2 {:status :presented})
            (is (= 1 (:presented-count (host/session-state h))))))
        (finally
          (host/stop! h)
          (host/close-connection! h)))))

  (testing "P1.6: failed open, render, and close settle inside yin.vm before throwing"
    (doseq [fail-op [:earth-moon/open :earth-moon/render :earth-moon/close]]
      (let [h (host/open-connection
                {:driver :yin-vm
                 :throw-on-failure? true
                 :vm-config {:mode :window
                             :load-assets? false
                             :metrics metrics-800}
                 :interpret! (fn [_h {:keys [op metrics]}]
                               (if (= op fail-op)
                                 (throw (ex-info (str "Simulated failure on " op) {}))
                                 (case op
                                   :earth-moon/open {:status :ready :metrics metrics}
                                   :earth-moon/render {:status :presented}
                                   :earth-moon/close {:status :closed})))})]
        (try
          (case fail-op
            :earth-moon/open
            (do
              (is (thrown-with-msg? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs js/Error)
                                    #"Simulated failure"
                    (host/pump! h)))
              (is (true? (host/halted? h)))
              (is (= :failed (:phase (host/session-state h)))))

            :earth-moon/render
            (do
              (host/pump! h)
              (is (thrown-with-msg? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs js/Error)
                                    #"Simulated failure"
                    (host/tick! h 100)))
              (is (true? (host/halted? h)))
              (is (= :closed (:phase (host/session-state h)))))

            :earth-moon/close
            (do
              (host/pump! h)
              (is (thrown-with-msg? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs js/Error)
                                    #"Simulated failure"
                    (host/stop! h)))
              (is (true? (host/halted? h)))
              (is (= :close-failed (:phase (host/session-state h))))))
          (finally
            (host/close-connection! h)))))))


(deftest r1-p2-close-connection-guarantees-stream-closure-and-public-host-migration
  (testing "P2.9: close-connection! closes both streams even if close-input! throws"
    (let [h (host/open-connection
              {:driver :yin-vm
               :vm-config {:mode :window :load-assets? false :metrics metrics-800}
               :interpret! (fn [_h {:keys [op metrics]}]
                             (case op
                               :earth-moon/open {:status :ready :metrics metrics}
                               :earth-moon/close {:status :closed}))})]
      (swap! (:vm* h) assoc :close-input! (fn [] (throw (ex-info "input teardown failed" {}))))
      (is (thrown-with-msg? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs js/Error)
                            #"input teardown failed"
            (host/close-connection! h)))
      (is (= :dao.stream/closed (:dao.stream/outcome (stream/append! (:requests h) {:op :probe}))))
      (is (= :dao.stream/closed (:dao.stream/outcome (stream/append! (:facts h) {:fact :probe}))))))

  #?(:cljd nil :clj
     (testing "P1.2: UCF migration through public host/* API resumes input!, tick!, and stop!"
       (let [em-vm-lift @(requiring-resolve 'datomworld.demo.earth-moon-vm/lift-session)
             em-vm-lower @(requiring-resolve 'datomworld.demo.earth-moon-vm/lower-session)
             cbor-encode @(requiring-resolve 'dao.jing.cbor/encode)
             cbor-decode @(requiring-resolve 'dao.jing.cbor/decode)
             renders* (atom 0)
             closed* (atom false)
             interpret! (fn [_h {:keys [op metrics]}]
                          (case op
                            :earth-moon/open {:status :ready :metrics metrics}
                            :earth-moon/render (do (swap! renders* inc) {:status :presented})
                            :earth-moon/close (do (reset! closed* true) {:status :closed})))
             h1 (host/open-connection
                  {:driver :yin-vm
                   :vm-config {:mode :window :load-assets? false :metrics metrics-800}
                   :interpret! interpret!})]
         (try
           (host/pump! h1)
           (host/tick! h1 100)
           (is (= 1 (:presented-count (host/session-state h1))))
           ;; Lift h1 -> CBOR round-trip -> lower onto fresh receiver -> wrap with host/attach-vm-connection
           (let [svm1 @(:vm* h1)
                 decoded (cbor-decode (cbor-encode (em-vm-lift svm1)))
                 svm2 (em-vm-lower {:kernel :register
                                    :wire decoded
                                    :facts (:facts h1)
                                    :requests (:requests h1)
                                    :source-index (:source-index svm1)
                                    :semantic-template (:semantic-template svm1)})
                 h2 (host/attach-vm-connection svm2 {:predecessor h1
                                                     :request-cursor (:request-cursor h1)
                                                     :interpret! interpret!})]
             (try
               (is (= :ready (:phase (host/session-state h2)))
                   "host/session-state is immediately populated after lowering")
               (is (= 1 (:presented-count (host/session-state h2))))
               (host/input! h2 {:input/kind :input/keyboard :phase :down :code :space
                                :location :standard :modifiers #{} :time-us 50000})
               (is (false? (get-in (host/session-state h2) [:input :playback :animating?])))
               (host/tick! h2 116)
               (is (= 2 @renders*))
               (is (= 2 (:presented-count (host/session-state h2))))
               (host/stop! h2)
               (is (true? @closed*))
               (is (true? (host/halted? h2)))
               (finally
                 (host/close-connection! h2))))
           (finally
             (host/close-connection! h1)))))))


#?(:cljd nil :clj
   (deftest r2-p1-1-migrated-attachment-does-not-replay-settled-requests
     (let [em-vm-lift @(requiring-resolve 'datomworld.demo.earth-moon-vm/lift-session)
           em-vm-lower @(requiring-resolve 'datomworld.demo.earth-moon-vm/lower-session)
           cbor-encode @(requiring-resolve 'dao.jing.cbor/encode)
           cbor-decode @(requiring-resolve 'dao.jing.cbor/decode)
           seen* (atom [])
           interpret! (fn [_h {:keys [op id asset metrics]}]
                        (swap! seen* conj [op id])
                        (case op
                          :earth-moon/open {:status :ready :metrics metrics}
                          :earth-moon/read-asset (if (= :earth asset) nil {:status :missing})
                          :earth-moon/render {:status :presented}
                          :earth-moon/close {:status :closed}))
           migrate (fn [h1]
                     (let [svm1 @(:vm* h1)
                           decoded (cbor-decode (cbor-encode (em-vm-lift svm1)))]
                       (em-vm-lower {:kernel :register
                                     :wire decoded
                                     :facts (:facts h1)
                                     :requests (:requests h1)
                                     :source-index (:source-index svm1)
                                     :semantic-template (:semantic-template svm1)})))]
       (testing "completed requests are never re-interpreted when no cursor is supplied"
         (let [h1 (host/open-connection
                    {:driver :yin-vm
                     :vm-config {:mode :window :load-assets? false :metrics metrics-800}
                     :interpret! interpret!})]
           (try
             (host/pump! h1)
             (host/tick! h1 100)
             (is (= 1 (:presented-count (host/session-state h1))))
             (is (empty? (:pending (host/session-state h1))))
             (let [h2 (host/attach-vm-connection (migrate h1) {:predecessor h1
                                                               :interpret! interpret!})]
               (try
                 (reset! seen* [])
                 (host/pump! h2)
                 (is (= [] @seen*) "settled open #1 / render #2 are not replayed")
                 (host/tick! h2 116)
                 (is (= [[:earth-moon/render 3]] @seen*))
                 (is (= 2 (:presented-count (host/session-state h2))))
                 (finally
                   (host/close-connection! h2))))
             (finally
               (host/close-connection! h1)))))
       (testing "R3 P1.1: interleaved pending #2 and settled #1/#3/#4 are never replayed on default attachment"
         (let [h1 (host/open-connection
                    {:driver :yin-vm
                     :vm-config {:mode :window :metrics metrics-800}
                     :interpret! interpret!})]
           (try
             ;; #1 open (settled), #2 read-asset :earth (pending), #3 read-asset :moon (settled)
             (host/pump! h1)
             ;; #4 render (presented/settled)
             (host/tick! h1 100)
             (is (= 1 (:presented-count (host/session-state h1))))
             (is (= #{2} (set (keys (:pending (host/session-state h1)))))
                 "only earlier read-asset :earth (#2) remains pending")
             (let [h2 (host/attach-vm-connection (migrate h1) {:predecessor h1
                                                               :interpret! interpret!})]
               (try
                 (reset! seen* [])
                 (host/pump! h2)
                 (is (= [] @seen*)
                     "#1 open, #2 pending earth, #3 settled moon, and #4 settled render are never replayed")
                 ;; Brand-new request emitted after migration IS interpreted
                 (host/tick! h2 116)
                 (is (= [[:earth-moon/render 5]] @seen*))
                 (is (= 2 (:presented-count (host/session-state h2))))
                 ;; Outstanding in-flight #2 can still be settled explicitly via reply!
                 (let [req2 (get-in (host/session-state h2) [:pending 2])]
                   (is (= :earth (:asset req2)))
                   (host/reply! h2 req2 {:status :missing}))
                 (is (empty? (:pending (host/session-state h2))))
                 (finally
                   (host/close-connection! h2))))
             (finally
               (host/close-connection! h1)))))
       (testing "explicit :request-cursor handoff delivers genuinely undispatched requests exactly once"
         (let [h1 (host/open-connection
                    {:driver :yin-vm
                     :vm-config {:mode :window :load-assets? false :metrics metrics-800}
                     :interpret! interpret!})]
           (try
             (host/pump! h1)
             (host/tick! h1 100)
             (is (= 1 (:presented-count (host/session-state h1))))
             ;; Publish tick through Flow so VM emits render #3 onto requests WITHOUT h1 draining it
             (host/publish! h1 {:fact :earth-moon/tick :epoch 0 :time-ms 116})
             (is (= #{3} (set (keys (:pending (host/session-state h1))))))
             (let [h2 (host/attach-vm-connection (migrate h1)
                                                 {:predecessor h1
                                                  :request-cursor (:request-cursor h1)
                                                  :interpret! interpret!})]
               (try
                 (reset! seen* [])
                 (host/pump! h2)
                 (is (= [[:earth-moon/render 3]] @seen*)
                     "undispatched render #3 is interpreted once via handed-off :request-cursor")
                 (is (= 2 (:presented-count (host/session-state h2))))
                 (is (empty? (:pending (host/session-state h2))))
                 (host/pump! h2)
                 (is (= [[:earth-moon/render 3]] @seen*) "not replayed on subsequent pump")
                 (finally
                   (host/close-connection! h2))))
             (finally
               (host/close-connection! h1))))))))


#?(:cljd nil :clj
   (deftest r3-ownership-transfer-linearization-and-cursor-validation
     (let [em-vm-lift @(requiring-resolve 'datomworld.demo.earth-moon-vm/lift-session)
           em-vm-lower @(requiring-resolve 'datomworld.demo.earth-moon-vm/lower-session)
           cbor-encode @(requiring-resolve 'dao.jing.cbor/encode)
           cbor-decode @(requiring-resolve 'dao.jing.cbor/decode)
           migrate (fn [h]
                     (let [svm @(:vm* h)
                           decoded (cbor-decode (cbor-encode (em-vm-lift svm)))]
                       (em-vm-lower {:kernel :register
                                     :wire decoded
                                     :facts (:facts h)
                                     :requests (:requests h)
                                     :source-index (:source-index svm)
                                     :semantic-template (:semantic-template svm)})))]
       (testing "R3 P1.1: mid-batch UCF handoff inside :on-reply stops the sender before the next drain"
         (let [seen* (atom [])
               receiver* (atom nil)
               interpret! (fn [_h {:keys [op id asset metrics]}]
                            (swap! seen* conj [op id])
                            (case op
                              :earth-moon/open {:status :ready :metrics metrics}
                              :earth-moon/read-asset (if (= :earth asset) nil {:status :missing})
                              :earth-moon/render {:status :presented}
                              :earth-moon/close {:status :closed}))
               h1 (host/open-connection
                    {:driver :yin-vm
                     :vm-config {:mode :window :metrics metrics-800}
                     :interpret! interpret!
                     :on-reply (fn [h {:keys [op]} _reply]
                                 (when (= :earth-moon/open op)
                                   (reset! receiver*
                                           (host/attach-vm-connection (migrate h)
                                                                      {:predecessor h
                                                                       :request-cursor (:request-cursor h)
                                                                       :interpret! interpret!}))))})]
           (try
             (host/pump! h1)
             (is (= [[:earth-moon/open 1]] @seen*)
                 "retired sender dispatches only :earth-moon/open, never the read-asset batch")
             (is (true? (:retired? @(:dispatch-state* h1))))
             (let [h2 @receiver*]
               (try
                 (is (identical? (:request-cursor h2) (:request-cursor h1))
                     "receiver inherits the sender's transferred request cursor")
                 (is (= #{2 3} (set (keys (:pending (host/session-state h2)))))
                     "undispatched read-asset requests stay on :earth-moon/requests for the receiver")
                 (host/pump! h2)
                 (is (= [[:earth-moon/open 1]
                         [:earth-moon/read-asset 2]
                         [:earth-moon/read-asset 3]] @seen*)
                     "receiver's transferred cursor dispatches the preserved requests exactly once")
                 (is (= #{2} (set (keys (:pending (host/session-state h2)))))
                     "only the async :earth read remains in flight")
                 (host/reply! h2 (get-in (host/session-state h2) [:pending 2]) {:status :missing})
                 (is (empty? (:pending (host/session-state h2))))
                 (finally
                   (host/close-connection! h2))))
             (finally
               (host/close-connection! h1)))))
       (testing "R3 P1.2: attaching a second receiver to an already-retired predecessor is rejected"
         (let [interpret! (fn [_h {:keys [op metrics]}]
                            (case op
                              :earth-moon/open {:status :ready :metrics metrics}
                              :earth-moon/render {:status :presented}
                              :earth-moon/close {:status :closed}))
               h1 (host/open-connection
                    {:driver :yin-vm
                     :vm-config {:mode :window :load-assets? false :metrics metrics-800}
                     :interpret! interpret!})]
           (try
             (host/pump! h1)
             (host/tick! h1 100)
             (is (= 1 (:presented-count (host/session-state h1))))
             (let [h2 (host/attach-vm-connection (migrate h1) {:predecessor h1
                                                               :interpret! interpret!})]
               (try
                 (is (true? (:retired? @(:dispatch-state* h1))))
                 (let [ex (try
                            (host/attach-vm-connection (migrate h1)
                                                       {:predecessor h1
                                                        :interpret! interpret!})
                            nil
                            (catch clojure.lang.ExceptionInfo e e))]
                   (is (some? ex) "second ownership transfer must throw")
                   (is (= :predecessor-already-retired (:reason (ex-data ex)))))
                 (is (false? (:retired? @(:dispatch-state* h2))) "first receiver stays live")
                 (host/tick! h2 116)
                 (is (= 2 (:presented-count (host/session-state h2)))
                     "failed second attach leaves the first receiver fully operational")
                 (finally
                   (host/close-connection! h2))))
             (finally
               (host/close-connection! h1)))))
       (testing "R3 P2: a mismatched :request-cursor is rejected without retiring the predecessor"
         (let [interpret! (fn [_h {:keys [op metrics]}]
                            (case op
                              :earth-moon/open {:status :ready :metrics metrics}
                              :earth-moon/render {:status :presented}
                              :earth-moon/close {:status :closed}))
               h1 (host/open-connection
                    {:driver :yin-vm
                     :vm-config {:mode :window :load-assets? false :metrics metrics-800}
                     :interpret! interpret!})]
           (try
             (host/pump! h1)
             (host/tick! h1 100)
             (let [facts-cursor (atom (:dao.stream/cursor
                                        (stream/cursor (:facts h1) stream/anchor-oldest)))
                   cursor-before @facts-cursor
                   ex (try
                        (host/attach-vm-connection (migrate h1)
                                                   {:predecessor h1
                                                    :request-cursor facts-cursor
                                                    :interpret! interpret!})
                        nil
                        (catch clojure.lang.ExceptionInfo e e))]
               (is (some? ex) "foreign request cursor must throw at attach time")
               (is (= :invalid-request-cursor (:reason (ex-data ex))))
               (is (= :dao.stream/cursor-mismatch (:outcome (ex-data ex))))
               (is (= cursor-before @facts-cursor)
                   "validation must not advance the supplied cursor"))
             (is (false? (:retired? @(:dispatch-state* h1)))
                 "mismatched cursor must not retire the predecessor")
             (host/tick! h1 116)
             (is (= 2 (:presented-count (host/session-state h1)))
                 "predecessor remains fully operational after rejected attach")
             (finally
               (host/close-connection! h1))))))))


#?(:cljd nil :clj
   (deftest r4-handoff-busy-guard-and-cursor-holder-validation
     (let [em-vm-lift @(requiring-resolve 'datomworld.demo.earth-moon-vm/lift-session)
           em-vm-lower @(requiring-resolve 'datomworld.demo.earth-moon-vm/lower-session)
           cbor-encode @(requiring-resolve 'dao.jing.cbor/encode)
           cbor-decode @(requiring-resolve 'dao.jing.cbor/decode)
           migrate (fn [h]
                     (let [svm @(:vm* h)
                           decoded (cbor-decode (cbor-encode (em-vm-lift svm)))]
                       (em-vm-lower {:kernel :register
                                     :wire decoded
                                     :facts (:facts h)
                                     :requests (:requests h)
                                     :source-index (:source-index svm)
                                     :semantic-template (:semantic-template svm)})))]
       (testing "R4 P1: handoff inside interpret! throws :predecessor-busy and the sync reply still settles"
         (let [busy-ex* (atom nil)
               busy-flag* (atom nil)
               interpret! (fn interpret!
                            [h {:keys [op metrics]}]
                            (case op
                              :earth-moon/open
                              (do
                                (reset! busy-flag* (:depth @(:dispatch-state* h)))
                                (reset! busy-ex*
                                        (try
                                          (host/attach-vm-connection (migrate h)
                                                                     {:predecessor h
                                                                      :interpret! interpret!})
                                          nil
                                          (catch clojure.lang.ExceptionInfo e e)))
                                {:status :ready :metrics metrics})
                              :earth-moon/render {:status :presented}
                              :earth-moon/close {:status :closed}))
               h (host/open-connection
                   {:driver :yin-vm
                    :vm-config {:mode :window :load-assets? false :metrics metrics-800}
                    :interpret! interpret!})]
           (try
             (host/pump! h)
             (is (= 1 @busy-flag*) "dispatch depth is 1 while interpret! runs")
             (is (some? @busy-ex*) "handoff from inside interpret! must throw")
             (is (= :predecessor-busy (:reason (ex-data @busy-ex*))))
             (is (false? (:retired? @(:dispatch-state* h))) "busy predecessor stays unretired")
             (is (zero? (:depth @(:dispatch-state* h))) "dispatch depth returns to zero after interpret! returns")
             (is (= :ready (:phase (host/session-state h)))
                 "synchronous open reply settles on the original host")
             (is (empty? (:pending (host/session-state h))))
             (is (= 1 (:id (:reply (host/session-state h)))))
             (host/tick! h 100)
             (is (= 1 (:presented-count (host/session-state h)))
                 "host remains fully operational after the rejected handoff")
             (finally
               (host/close-connection! h)))))
       (testing "R4 P2: a non-resettable :request-cursor holder is rejected without retiring the predecessor"
         (let [interpret! (fn [_h {:keys [op metrics]}]
                            (case op
                              :earth-moon/open {:status :ready :metrics metrics}
                              :earth-moon/render {:status :presented}
                              :earth-moon/close {:status :closed}))
               h1 (host/open-connection
                    {:driver :yin-vm
                     :vm-config {:mode :window :load-assets? false :metrics metrics-800}
                     :interpret! interpret!})]
           (try
             (host/pump! h1)
             (host/tick! h1 100)
             (let [holder (delay (:dao.stream/cursor
                                   (stream/cursor (:requests h1) stream/anchor-newest)))
                   ex (try
                        (host/attach-vm-connection (migrate h1)
                                                   {:predecessor h1
                                                    :request-cursor holder
                                                    :interpret! interpret!})
                        nil
                        (catch clojure.lang.ExceptionInfo e e))]
               (is (some? ex) "delay-held cursor must be rejected at attach time")
               (is (= :invalid-request-cursor (:reason (ex-data ex)))))
             (is (false? (:retired? @(:dispatch-state* h1)))
                 "non-resettable holder must not retire the predecessor")
             (host/tick! h1 116)
             (is (= 2 (:presented-count (host/session-state h1)))
                 "predecessor remains fully operational after rejected attach")
             (finally
               (host/close-connection! h1))))))))


#?(:cljd nil :clj
   (deftest r5-nested-dispatch-keeps-ownership-fenced-until-outer-settlement
     (let [em-vm-lift @(requiring-resolve 'datomworld.demo.earth-moon-vm/lift-session)
           em-vm-lower @(requiring-resolve 'datomworld.demo.earth-moon-vm/lower-session)
           cbor-encode @(requiring-resolve 'dao.jing.cbor/encode)
           cbor-decode @(requiring-resolve 'dao.jing.cbor/decode)
           migrate (fn [h]
                     (let [svm @(:vm* h)
                           decoded (cbor-decode (cbor-encode (em-vm-lift svm)))]
                       (em-vm-lower {:kernel :register
                                     :wire decoded
                                     :facts (:facts h)
                                     :requests (:requests h)
                                     :source-index (:source-index svm)
                                     :semantic-template (:semantic-template svm)})))]
       (testing "R5 P1: nested pump! inside interpret! does not clear the outer busy guard"
         (let [seen* (atom [])
               busy-ex* (atom nil)
               depth-after-nested* (atom nil)
               interpret! (fn interpret!
                            [h {:keys [op id asset metrics]}]
                            (swap! seen* conj [op id])
                            (case op
                              :earth-moon/open {:status :ready :metrics metrics}
                              :earth-moon/read-asset
                              (if (= :earth asset)
                                (do
                                  ;; Nested dispatch: pump settles moon #3 while earth #2's
                                  ;; interpreter is still on the stack.
                                  (host/pump! h)
                                  (reset! depth-after-nested* (:depth @(:dispatch-state* h)))
                                  (reset! busy-ex*
                                          (try
                                            (host/attach-vm-connection (migrate h)
                                                                       {:predecessor h
                                                                        :interpret! interpret!})
                                            nil
                                            (catch clojure.lang.ExceptionInfo e e)))
                                  {:status :missing})
                                {:status :missing})
                              :earth-moon/render {:status :presented}
                              :earth-moon/close {:status :closed}))
               h (host/open-connection
                   {:driver :yin-vm
                    :vm-config {:mode :window :metrics metrics-800}
                    :interpret! interpret!})]
           (try
             (host/pump! h)
             (is (= [[:earth-moon/open 1]
                     [:earth-moon/read-asset 2]
                     [:earth-moon/read-asset 3]] @seen*)
                 "earth #2's interpreter nests a pump that dispatches moon #3")
             (is (= 1 @depth-after-nested*)
                 "nested pump leaves the outer dispatch depth intact")
             (is (some? @busy-ex*) "handoff after the nested pump must still throw")
             (is (= :predecessor-busy (:reason (ex-data @busy-ex*))))
             (is (false? (:retired? @(:dispatch-state* h))) "sender stays unretired")
             (is (zero? (:depth @(:dispatch-state* h))) "depth returns to zero after the outer dispatch")
             (is (= :ready (:phase (host/session-state h))))
             (is (empty? (:pending (host/session-state h)))
                 "outer earth #2 reply settles; no request is stranded on a receiver")
             (is (= 2 (:id (:reply (host/session-state h))))
                 "the outer synchronous reply is the last settled reply")
             (host/tick! h 100)
             (is (= 1 (:presented-count (host/session-state h)))
                 "host remains fully operational after the rejected handoff")
             (finally
               (host/close-connection! h))))))))


#?(:cljd nil :clj
   (defn- migrate-vm
     [h]
     (let [svm @(:vm* h)
           encode (requiring-resolve 'dao.jing.cbor/encode)
           decode (requiring-resolve 'dao.jing.cbor/decode)]
       (em-vm/lower-session {:kernel :register
                             :wire (decode (encode (em-vm/lift-session svm)))
                             :facts (:facts h)
                             :requests (:requests h)
                             :source-index (:source-index svm)
                             :semantic-template (:semantic-template svm)}))))


#?(:cljd nil :clj
   (deftest r7-surface-handoff-with-outstanding-reads
     (doseq [position [1 2 3]]
       (testing (str "transfer at surface batch notification " position)
         (let [seen (atom [])
               snapshots (atom [])
               receiver (atom nil)
               interpret! (fn [h {:keys [op id epoch asset metrics]}]
                            (case op
                              :earth-moon/open {:status :ready :metrics metrics}
                              :earth-moon/read-asset
                              (do
                                (swap! seen conj [(identical? h @receiver) id epoch asset])
                                (when (identical? h @receiver) {:status :missing}))
                              :earth-moon/render {:status :presented}
                              :earth-moon/close {:status :closed}))
               sender (host/open-connection
                        {:driver :yin-vm
                         :vm-config {:mode :window :load-assets? true :metrics metrics-800}
                         :interpret! interpret!})
               observe! (fn [snapshot]
                          (swap! snapshots conj (count (:pending snapshot)))
                          (when (= position (count @snapshots))
                            (reset! receiver
                                    (host/attach-vm-connection
                                      (migrate-vm sender)
                                      {:predecessor sender
                                       :request-cursor (:request-cursor sender)
                                       :interpret! interpret!}))))]
           (try
             (host/pump! sender)
             (is (= #{2 3} (set (keys (:pending (host/session-state sender))))))
             (host/surface! (assoc sender :on-state observe!) metrics-640 true)
             (is (= (take position [4 3 2]) @snapshots))
             (is (:retired? @(:dispatch-state* sender)))
             (is (= #{4 5} (set (keys (:pending (host/session-state @receiver))))))
             (host/tick! @receiver 100)
             (is (= [[false 2 0 :earth] [false 3 0 :moon]
                     [true 4 1 :earth] [true 5 1 :moon]] @seen))
             (is (= 1 (:presented-count (host/session-state @receiver))))
             (is (empty? (:pending (host/session-state @receiver))))
             (finally
               (when @receiver (host/close-connection! @receiver))
               (host/close-connection! sender))))))))


#?(:cljd nil :clj
   (deftest r7-retirement-between-read-and-dispatch
     (let [seen (atom [])
           interpret! (fn [owner]
                        (fn [_ {:keys [id metrics]}]
                          (swap! seen conj [owner id])
                          {:status :ready :metrics metrics}))
           sender (host/open-connection
                    {:driver :yin-vm
                     :vm-config {:mode :window :load-assets? false :metrics metrics-800}
                     :interpret! (interpret! :sender)})
           path [:flow-boundary host/requests-stream-id :reader]
           reader (get-in sender path)
           initial @(:request-cursor sender)
           read-result (promise)
           resume (promise)
           barrier (reify
                     stream/IDaoStreamReader
                     (cursor [_ anchor] (stream/cursor reader anchor))

                     (next
                       [_ cursor]
                       (let [result (stream/next reader cursor)]
                         (deliver read-result result)
                         (when-not (deref resume 30000 nil)
                           (throw (ex-info "handoff timeout" {})))
                         result)))
           pumping (future (host/pump! (assoc-in sender path barrier)))]
       (try
         (is (= 1 (get-in (deref read-result 30000 nil) [:dao.stream/value :id])))
         (let [receiver (host/attach-vm-connection
                          (migrate-vm sender)
                          {:predecessor sender
                           :request-cursor (:request-cursor sender)
                           :interpret! (interpret! :receiver)})]
           (try
             (deliver resume true)
             (is (= :opening (:phase (deref pumping 30000 nil))))
             (is (= initial @(:request-cursor sender)))
             (is (empty? @seen))
             (is (= {:retired? true :depth 0} @(:dispatch-state* sender)))
             (host/pump! receiver)
             (is (= [[:receiver 1]] @seen))
             (is (= :ready (:phase (host/session-state receiver))))
             (is (empty? (:pending (host/session-state receiver))))
             (finally
               (host/close-connection! receiver))))
         (finally
           (deliver resume true)
           (host/close-connection! sender))))))


#?(:cljd nil :clj
   (deftest r7-ended-owner-refused-before-retirement
     (doseq [slot [:facts :requests]
             borrowed? [false true]]
       (testing (str slot " closed owner, borrowed from sender " borrowed?)
         (let [interpret! (fn [_ {:keys [op metrics]}]
                            (case op
                              :earth-moon/open {:status :ready :metrics metrics}
                              :earth-moon/render {:status :presented}))
               sender (host/open-connection
                        {:driver :yin-vm
                         :vm-config {:mode :window :load-assets? false :metrics metrics-800}
                         :interpret! interpret!})
               tail (fn [h] (:dao.stream/cursor (stream/cursor h stream/anchor-newest)))]
           (try
             (host/pump! sender)
             (let [owner (if borrowed? (slot sender) (host/ring 8))
                   candidate (assoc (migrate-vm sender) slot owner)
                   tails (mapv tail [(:facts sender) (:requests sender)])]
               (stream/close! owner)
               (let [data (try
                            (host/attach-vm-connection candidate {:predecessor sender
                                                                  :interpret! interpret!})
                            nil
                            (catch clojure.lang.ExceptionInfo e (ex-data e)))]
                 (is (= :stream-not-live (:reason data)))
                 (is (= :dao.stream/end (get-in data [:result :dao.stream/outcome])))
                 (is (false? (:retired? @(:dispatch-state* sender))))
                 (is (= tails (mapv tail [(:facts sender) (:requests sender)]))))
               (when-not borrowed?
                 (host/tick! sender 100)
                 (is (= 1 (:presented-count (host/session-state sender))))))
             (finally
               (host/close-connection! sender))))))))


#?(:cljd nil :clj
   (deftest r6-handoff-custody-and-atomic-retirement
     (let [migrate migrate-vm
           retired? (fn [h] (:retired? @(:dispatch-state* h)))
           interpret! (fn [_h {:keys [op asset metrics]}]
                        (case op
                          :earth-moon/open {:status :ready :metrics metrics}
                          :earth-moon/read-asset (if (= :earth asset) nil {:status :missing})
                          :earth-moon/render {:status :presented}
                          :earth-moon/close {:status :closed}))
           hand-off! (fn [h]
                       (host/attach-vm-connection (migrate h)
                                                  {:predecessor h
                                                   :request-cursor (:request-cursor h)
                                                   :interpret! interpret!}))
           ;; Close the receiver before the retired sender so the receiver's
           ;; owner teardown, never the sender's, closes the shared rings.
           settle-receiver! (fn [receiver* h ready?]
                              (is (true? (retired? h)) "sender retired by the handoff")
                              (let [h2 @receiver*]
                                (is (some? h2) "receiver created")
                                (when h2
                                  (try
                                    (is (false? (retired? h2)) "receiver stays live")
                                    (when ready?
                                      (host/tick! h2 100)
                                      (is (pos? (:presented-count (host/session-state h2)))
                                          "receiver settles stranded and new requests")
                                      (is (empty? (:pending (host/session-state h2)))
                                          "no request is stranded on the receiver"))
                                    (finally
                                      (host/close-connection! h2))))))]
       (doseq [[label settle-async]
               [["asset-reply!" (fn [h req] (host/asset-reply! h req {:status :missing}))]
                ["reply!" (fn [h req] (host/reply! h req {:status :missing}))]]]
         (testing (str "R6 P1-1: :on-reply handoff during async " label
                       " does not throw :connection-retired")
           (let [receiver* (atom nil)
                 on-reply (fn [h {:keys [op asset]} _reply]
                            (when (and (= :earth-moon/read-asset op) (= :earth asset))
                              (reset! receiver* (hand-off! h))))
                 h1 (host/open-connection
                      {:driver :yin-vm
                       :vm-config {:mode :window :metrics metrics-800}
                       :interpret! interpret!
                       :on-reply on-reply})]
             (try
               (host/pump! h1)
               (let [earth-req (get-in (host/session-state h1) [:pending 2])]
                 (is (= :earth (:asset earth-req)))
                 (let [result (try
                                (settle-async h1 earth-req)
                                ::ok
                                (catch clojure.lang.ExceptionInfo e e))]
                   (is (= ::ok result)
                       (str label " must not throw after the :on-reply handoff"))))
               (is (empty? (:pending (host/session-state h1)))
                   "async earth reply settled before ownership transferred")
               (settle-receiver! receiver* h1 true)
               (finally
                 (host/close-connection! h1))))))
       (doseq [[label vm-config prepare trigger ready?]
               [["tick!" {:mode :window :load-assets? false :metrics metrics-800}
                 nil (fn [h] (host/tick! h 100)) true]
                ["input!" {:mode :window :load-assets? false :metrics metrics-800}
                 nil (fn [h]
                       (host/input! h {:input/kind :input/keyboard
                                       :phase :down :code :space})) true]
                ["surface!" {:mode :window :load-assets? false :metrics metrics-800}
                 nil (fn [h] (host/surface! h metrics-640 true)) true]
                ["stop!" {:mode :window :load-assets? false :metrics metrics-800}
                 nil host/stop! false]
                ["exchange! in :manual mode" {:mode :manual}
                 ;; :manual never auto-opens, so the session is opened explicitly
                 ;; before the handoff is armed.
                 (fn [h]
                   (host/exchange! h :earth-moon/open
                                   {:mode :offscreen :metrics metrics-800}))
                 (fn [h] (host/exchange! h :earth-moon/render {:mode :offscreen})) true]
                ["exchange! of :earth-moon/close"
                 {:mode :window :load-assets? false :metrics metrics-800}
                 nil (fn [h] (host/exchange! h :earth-moon/close {})) false]]]
         (testing (str "R6 P1-1: :on-state handoff during " label
                       " never pumps a retired sender")
           (let [host* (atom nil)
                 armed* (atom false)
                 receiver* (atom nil)
                 on-state (fn [_state]
                            (let [h @host*]
                              (when (and h @armed* (not (retired? h)))
                                (reset! armed* false)
                                (reset! receiver* (hand-off! h)))))
                 h (host/open-connection
                     {:driver :yin-vm
                      :vm-config vm-config
                      :interpret! interpret!
                      :on-state on-state})]
             (try
               (reset! host* h)
               (host/pump! h)
               (when prepare
                 (prepare h))
               (is (= :ready (:phase (host/session-state h))) "sender is ready")
               (is (false? (retired? h)) "opening never hands off")
               (is (nil? @receiver*) "opening creates no receiver")
               (reset! armed* true)
               (let [result (try
                              (trigger h)
                              ::ok
                              (catch clojure.lang.ExceptionInfo e e))]
                 (is (= ::ok result)
                     (str label " must not throw after the :on-state handoff")))
               (settle-receiver! receiver* h ready?)
               (finally
                 (host/close-connection! h))))))
       (testing "R6 P1-2: a released :facts attachment is refused before boot; predecessor stays operational"
         (let [h1 (host/open-connection
                    {:driver :yin-vm
                     :vm-config {:mode :window :load-assets? false :metrics metrics-800}
                     :interpret! interpret!})]
           (try
             (host/pump! h1)
             (host/tick! h1 100)
             (is (= 1 (:presented-count (host/session-state h1))))
             (let [desc (:dao.stream/descriptor (stream/descriptor (:facts h1)))
                   attachment (:dao.stream/handle
                                (rb/attach! {(:dao.stream/identity desc) (:facts h1)} desc))]
               (is (= :dao.stream/ok (:dao.stream/outcome (stream/close! attachment))))
               (let [ex (try
                          (host/attach-vm-connection (assoc (migrate h1) :facts attachment)
                                                     {:predecessor h1 :interpret! interpret!})
                          nil
                          (catch clojure.lang.ExceptionInfo e e))]
                 (is (some? ex) "attach must refuse a released :facts attachment")
                 (is (= :stream-not-live (:reason (ex-data ex)))
                     "refused by the pre-boot liveness probe, before Flow acquires anything"))
               (is (false? (retired? h1)) "predecessor stays unretired")
               ;; tick! exercises both borrowed rings (facts ingress + requests
               ;; egress through Flow's injected owner writers).
               (host/tick! h1 116)
               (is (= 2 (:presented-count (host/session-state h1)))
                   "predecessor remains fully operational after the refused attach"))
             (finally
               (host/close-connection! h1)))))
       (testing "R6 P1-2: a failure inside flow/boot! never closes the unretired predecessor's rings"
         (let [h1 (host/open-connection
                    {:driver :yin-vm
                     :vm-config {:mode :window :load-assets? false :metrics metrics-800}
                     :interpret! interpret!})
               fake-id (str (random-uuid))
               ;; Describes a ringbuffer identity and passes the pre-boot
               ;; descriptor + liveness probe, but is not a ring state, so
               ;; rb/attach! cannot mint an attachment for it and flow/boot!
               ;; fails at acquisition while binding the borrowed streams.
               not-a-ring (reify
                            stream/IDaoStreamDescriptor
                            (descriptor
                              [_]
                              {:dao.stream/outcome :dao.stream/ok
                               :dao.stream/descriptor {:dao.stream/type :dao.stream/ringbuffer
                                                       :dao.stream/identity fake-id}
                               :dao.stream/identity fake-id})


                            stream/IDaoStreamReader

                            (cursor
                              [_ anchor]
                              (if (contains? #{stream/anchor-oldest stream/anchor-newest} anchor)
                                {:dao.stream/outcome :dao.stream/ok
                                 :dao.stream/cursor {:probe/identity fake-id :probe/position 0}}
                                {:dao.stream/outcome :dao.stream/closed}))

                            (next [_ _cursor] {:dao.stream/outcome :dao.stream/blocked})


                            stream/IDaoStreamWriter

                            (append! [_ _value] {:dao.stream/outcome :dao.stream/closed})


                            stream/IDaoStreamClosable

                            (close! [_] {:dao.stream/outcome :dao.stream/ok}))]
           (try
             (host/pump! h1)
             (host/tick! h1 100)
             (is (= 1 (:presented-count (host/session-state h1))))
             (let [ex (try
                        (host/attach-vm-connection (assoc (migrate h1) :facts not-a-ring)
                                                   {:predecessor h1 :interpret! interpret!})
                        nil
                        (catch clojure.lang.ExceptionInfo e e))]
               (is (some? ex) "partial boot must throw")
               (is (= ::flow/acquisition-failed (::flow/outcome (ex-data ex)))
                   "flow/boot! fails at acquisition and rolls back only its own attachments"))
             (is (false? (retired? h1)) "predecessor stays unretired")
             (host/tick! h1 116)
             (is (= 2 (:presented-count (host/session-state h1)))
                 "predecessor remains fully operational after the rollback")
             (finally
               (host/close-connection! h1)))))
       (testing "R6 P2-1: retirement is one atomic {:retired? false :depth 0} transition"
         (let [retire-result* (atom nil)
               depth-at-cursor-advance* (atom nil)
               interpret! (fn [h {:keys [op metrics]}]
                            (case op
                              :earth-moon/open
                              (do
                                (reset! retire-result* (host/retire-connection! h))
                                {:status :ready :metrics metrics})
                              :earth-moon/render {:status :presented}
                              :earth-moon/close {:status :closed}))
               h (host/open-connection
                   {:driver :yin-vm
                    :vm-config {:mode :window :load-assets? false :metrics metrics-800}
                    :interpret! interpret!})]
           (try
             ;; Watches run synchronously on reset!, so this observes the
             ;; dispatch depth at the exact moment the request cursor advances.
             (add-watch (:request-cursor h)
                        ::fence-probe
                        (fn [_key _ref _old _new]
                          (reset! depth-at-cursor-advance*
                                  (:depth @(:dispatch-state* h)))))
             (host/pump! h)
             (is (= 1 @depth-at-cursor-advance*)
                 "request-cursor advance happens inside the dispatch fence")
             (is (false? @retire-result*)
                 "direct retirement is refused while a dispatch is in flight")
             (is (false? (retired? h)) "host stays unretired")
             (is (zero? (:depth @(:dispatch-state* h))) "depth unwinds to zero")
             (is (= :ready (:phase (host/session-state h)))
                 "synchronous open reply settles")
             (is (empty? (:pending (host/session-state h))))
             (is (= 1 (:id (:reply (host/session-state h)))))
             (is (true? (host/retire-connection! h))
                 "idle retirement succeeds atomically")
             (is (true? (retired? h)))
             (is (false? (host/retire-connection! h))
                 "retirement is single-use")
             (is (thrown-with-msg? clojure.lang.ExceptionInfo #"connection has been retired"
                   (host/pump! h))
                 "a retired sender can no longer drain requests")
             (finally
               (host/close-connection! h))))))))


(deftest r2-p1-2-asset-reply-settles-before-texture-validation-throws
  (testing "Earth :missing then Moon :failed settles request #3 before the exception propagates"
    (let [replies* (atom {})
          h (host/open-connection
              {:driver :yin-vm
               :vm-config {:mode :window :metrics metrics-800}
               :interpret! (fn [_h {:keys [op asset metrics]}]
                             (case op
                               :earth-moon/open {:status :ready :metrics metrics}
                               :earth-moon/read-asset (case asset
                                                        :earth {:status :missing}
                                                        :moon {:status :failed :message "read failed"})
                               :earth-moon/render {:status :presented}
                               :earth-moon/close {:status :closed}))
               :on-reply (fn [_h req reply]
                           (when (and (= :earth-moon/read-asset (:op req))
                                      (contains? #{:earth :moon} (:asset req)))
                             (let [rs (swap! replies* assoc (:asset req) reply)]
                               (when (and (contains? rs :earth) (contains? rs :moon))
                                 (session/textures rs)))))})]
      (try
        (is (thrown-with-msg? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs js/Error)
                              #"RGBA asset read failed"
              (host/pump! h)))
        (let [st (host/session-state h)]
          (is (not (contains? (:pending st) 3)) "failed Moon read #3 is settled, not pending")
          (is (empty? (:pending st)))
          (is (= 3 (:id (:reply st))))
          (is (= :failed (:status (:reply st)))))
        (finally
          (host/close-connection! h)))))

  (testing "malformed RGBA byte length settles request #3 before the exception propagates"
    (let [replies* (atom {})
          h (host/open-connection
              {:driver :yin-vm
               :vm-config {:mode :window :metrics metrics-800}
               :interpret! (fn [_h {:keys [op asset metrics]}]
                             (case op
                               :earth-moon/open {:status :ready :metrics metrics}
                               :earth-moon/read-asset (case asset
                                                        :earth {:status :bytes :data (bytes/alloc 10)}
                                                        :moon {:status :bytes :data (bytes/alloc (* 512 256 4))})
                               :earth-moon/render {:status :presented}
                               :earth-moon/close {:status :closed}))
               :on-reply (fn [_h req reply]
                           (when (and (= :earth-moon/read-asset (:op req))
                                      (contains? #{:earth :moon} (:asset req)))
                             (let [rs (swap! replies* assoc (:asset req) reply)]
                               (when (and (contains? rs :earth) (contains? rs :moon))
                                 (session/textures rs)))))})]
      (try
        (is (thrown-with-msg? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs js/Error)
                              #"Invalid RGBA asset size"
              (host/pump! h)))
        (let [st (host/session-state h)]
          (is (not (contains? (:pending st) 3)) "malformed Moon read #3 is settled, not pending")
          (is (empty? (:pending st)))
          (is (= 3 (:id (:reply st)))))
        (finally
          (host/close-connection! h))))))


(deftest r2-p2-1-bounded-input-batch-overflow-ordering-and-drain
  (let [move (fn [id x]
               {:input/kind :input/pointer :phase :move :id id :type :touch
                :buttons 1 :position {:x x :y 100} :pressure 1.0 :time-us (* x 10)})
        down (fn [id]
               {:input/kind :input/pointer :phase :down :id id :type :touch
                :buttons 1 :position {:x 0 :y 100} :pressure 1.0 :time-us 1})
        up (fn [id]
             {:input/kind :input/pointer :phase :up :id id :type :touch
              :buttons 0 :position {:x 999 :y 100} :pressure 0.0 :time-us 999999})]
    (testing "overflow carries over in strict FIFO order; discrete events stay behind moves"
      (let [packets (vec (concat [(down 1) (down 2)]
                                 (mapcat (fn [i] [(move 1 i) (move 2 i)]) (range 150))
                                 [(up 1)]))
            {:keys [to-send carry-over]} (em-vm/bounded-input-batch [] packets #{})]
        (is (= 303 (count packets)))
        (is (= 256 (count to-send)))
        (is (= 47 (count carry-over)))
        (is (= (subvec packets 0 256) to-send) "no coalescing across alternating ids")
        (is (= (subvec packets 256) carry-over) "carry-over preserves arrival order")
        (is (= :up (:phase (peek carry-over))) "discrete :up stays at the tail, never jumps ahead")))
    (testing "retained backlog drains on empty arrival"
      (let [backlog (mapv (fn [i] (move 1 i)) (range 300))
            first-pass (em-vm/bounded-input-batch [] backlog #{1})
            second-pass (em-vm/bounded-input-batch (:carry-over first-pass) [] #{1})]
        (is (= 1 (count (:to-send first-pass))) "256 consecutive same-id moves coalesce to latest")
        (is (= 44 (count (:carry-over first-pass))) "raw overflow beyond the 256 slice is retained")
        (is (= 1 (count (:to-send second-pass))))
        (is (= [] (:carry-over second-pass)) "backlog fully drained with no new packets")))
    (testing "only the bounded slice is coalesced; carry-over stays raw"
      (let [packets (vec (concat [(down 1)] (map (fn [i] (move 1 i)) (range 300))))
            {:keys [to-send carry-over]} (em-vm/bounded-input-batch [] packets #{})]
        (is (= 2 (count to-send)) "down + latest move within the 256 slice coalesce")
        (is (= 45 (count carry-over)) "raw carry-over is not pre-coalesced")))))


#?(:cljd nil :clj
   (deftest r2-p3-1-close-connection-preserves-original-exception
     (testing "original close-input! exception survives a secondary stream-close failure"
       (let [h (host/open-connection
                 {:driver :yin-vm
                  :vm-config {:mode :window :load-assets? false :metrics metrics-800}
                  :interpret! (fn [_h {:keys [op metrics]}]
                                (case op
                                  :earth-moon/open {:status :ready :metrics metrics}
                                  :earth-moon/close {:status :closed}))})
             bad-stream (reify
                          stream/IDaoStreamClosable
                          (close! [_] (throw (ex-info "stream close failed" {}))))
             h (assoc h :requests bad-stream :facts bad-stream)]
         (swap! (:vm* h) assoc :close-input!
                (fn [] (throw (ex-info "input teardown failed" {}))))
         (let [ex (try
                    (host/close-connection! h)
                    nil
                    (catch Exception e e))]
           (is (some? ex))
           (is (= "input teardown failed" (ex-message ex))
               "the primary input-teardown failure is rethrown, not the stream-close failure")
           (is (some #(= "stream close failed" (.getMessage ^Throwable %))
                     (.getSuppressed ^Throwable ex))
               "the secondary stream-close failure is retained as suppressed"))))
     (testing "stream-close failure still propagates when close-input! succeeds"
       (let [h (host/open-connection
                 {:driver :yin-vm
                  :vm-config {:mode :window :load-assets? false :metrics metrics-800}
                  :interpret! (fn [_h {:keys [op metrics]}]
                                (case op
                                  :earth-moon/open {:status :ready :metrics metrics}
                                  :earth-moon/close {:status :closed}))})
             bad-facts (reify
                         stream/IDaoStreamClosable
                         (close! [_] (throw (ex-info "facts close failed" {}))))
             h (assoc h :facts bad-facts)]
         (is (thrown-with-msg? clojure.lang.ExceptionInfo #"facts close failed"
               (host/close-connection! h)))))))


(deftest boundary1-flow-dsl-surface-and-runtime-lifecycle
  (testing "earth-moon-flow-surface normalizes cleanly via flow/normalize-live for both drivers"
    (doseq [driver [:session :yin-vm]]
      (let [surface (host/earth-moon-flow-surface {:driver driver})
            normalized (flow/normalize-live surface)
            ir (:ir normalized)
            stage (get-in ir [:interpreters host/session-stage-id])]
        (is (= ::flow/ok (::flow/outcome normalized)))
        (is (= 1 (:version ir)))
        (is (= [host/session-stage-id] (:interpreter-order ir)))
        (is (true? (:reducer stage)))
        (is (= :event (:input stage)))
        (is (= :control (:result stage)))
        (is (true? (get-in ir [:streams host/facts-stream-id :single-writer?])))
        (is (= :ingress (get-in ir [:streams host/facts-stream-id :boundary])))
        (is (true? (get-in ir [:streams host/requests-stream-id :single-writer?])))
        (is (= :egress (get-in ir [:streams host/requests-stream-id :boundary])))
        (if (= :session driver)
          (do
            (is (contains? (:streams ir) host/commands-stream-id))
            (is (= :ingress (get-in ir [:streams host/commands-stream-id :boundary])))
            (is (true? (get-in ir [:streams host/commands-stream-id :single-writer?])))
            (is (= :round-robin (:fan-in-order stage))))
          (do
            (is (not (contains? (:streams ir) host/commands-stream-id)))
            (is (= :single (:fan-in-order stage))))))))

  (testing "open-connection boots a real dao.stream.flow runtime, advances via flow/step!, and closes cleanly via flow/close!"
    (doseq [driver [:session :yin-vm]]
      (let [renders* (atom 0)
            h (host/open-connection
                {:driver driver
                 :vm-config {:mode :window
                             :drag-action :orbit
                             :load-assets? false
                             :metrics metrics-800}
                 :interpret! (fn [_h {:keys [op metrics]}]
                               (case op
                                 :earth-moon/open {:status :ready :metrics metrics}
                                 :earth-moon/render (do (swap! renders* inc) {:status :presented})
                                 :earth-moon/close {:status :closed}))})]
        (try
          (is (some? (:flow-surface h)))
          (is (= ::flow/ok (::flow/outcome (flow/validate-ir (:flow-ir h)))))
          (is (map? @(:flow-runtime h)))
          (is (contains? (:flow-boundary h) host/facts-stream-id))
          (is (contains? (:flow-boundary h) host/requests-stream-id))
          (is (= :active (get-in @(:flow-runtime h) [:interpreters host/session-stage-id :status])))

          (if (= :yin-vm driver)
            (host/pump! h)
            (host/exchange! h :earth-moon/open {:mode :window :metrics metrics-800}))
          (is (= :ready (:phase (host/session-state h))))
          (is (= :ready (:phase (get-in @(:flow-runtime h)
                                        [:interpreters host/session-stage-id :state]))))

          (host/tick! h 100)
          (when (= :session driver)
            (host/exchange! h :earth-moon/render {:frame (session/frame (host/session-state h))}))
          (is (= 1 @renders*))
          (is (= 1 (:presented-count (host/session-state h))))

          (host/stop! h)
          (when (= :session driver)
            (host/exchange! h :earth-moon/close {}))
          (is (= :closed (:phase (host/session-state h))))
          (is (= ::flow/ok @(:flow-close-outcome h))
              "flow/close! settles and closes cleanly with ::flow/ok")
          (is (= :dao.stream/closed
                 (:dao.stream/outcome (stream/append! (:facts h) {:fact :probe}))))
          (is (= :dao.stream/closed
                 (:dao.stream/outcome (stream/append! (:requests h) {:op :probe}))))
          (finally
            (when (= :session driver)
              (session/close-input! (host/session-state h)))
            (host/close-connection! h)))))))


(deftest boundary1-flow-vm-requests-flow-through-out-port
  (testing "yin.vm writes only to its internal :vm-requests ring; dao.stream.flow is the sole writer to :earth-moon/requests"
    (let [seen* (atom [])
          h (host/open-connection
              {:driver :yin-vm
               :vm-config {:mode :window :load-assets? false :metrics metrics-800}
               :interpret! (fn [_h {:keys [op metrics]}]
                             (swap! seen* conj op)
                             (case op
                               :earth-moon/open {:status :ready :metrics metrics}
                               :earth-moon/render {:status :presented}
                               :earth-moon/close {:status :closed}))})]
      (try
        (is (some? (:vm-requests h)))
        (is (not (identical? (:vm-requests h) (:requests h)))
            "internal VM request ringbuffer is distinct from Flow's :earth-moon/requests egress")
        (is (identical? (:vm-requests h) (:requests @(:vm* h)))
            "VM holds only its internal :vm-requests handle, never Flow's :earth-moon/requests")
        ;; Initial :earth-moon/open was already flushed through Flow onto (:requests h)
        (let [c (:dao.stream/cursor (stream/cursor (:requests h) stream/anchor-oldest))
              first-req (stream/next (:requests h) c)]
          (is (= :dao.stream/ok (:dao.stream/outcome first-req)))
          (is (= :earth-moon/open (:op (:dao.stream/value first-req)))))
        (host/pump! h)
        (host/tick! h 100)
        (is (= [:earth-moon/open :earth-moon/render] @seen*))
        (is (= 1 (:presented-count (host/session-state h))))
        (finally
          (host/close-connection! h))))))


(deftest boundary1-flow-stage-fault-propagation
  (testing "cross-host stage fault (unknown :drag-action) throws immediately, faults Flow interpreter, and propagates on subsequent calls for both drivers"
    (doseq [driver [:session :yin-vm]]
      (let [h (host/open-connection
                {:driver driver
                 :vm-config {:mode :window
                             :drag-action :invalid-drag-action
                             :load-assets? false
                             :metrics metrics-800}
                 :interpret! (fn [_h {:keys [op metrics]}]
                               (case op
                                 :earth-moon/open {:status :ready :metrics metrics}
                                 :earth-moon/render {:status :presented}
                                 :earth-moon/close {:status :closed}))})]
        (try
          ;; Unknown :drag-action throws identically on JVM, CLJS, and CLJD inside input/initial
          (is (thrown-with-msg? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs js/Error)
                                #"earth-moon: unknown drag action"
                (if (= :yin-vm driver)
                  (host/pump! h)
                  (host/exchange! h :earth-moon/open {:mode :window
                                                      :drag-action :invalid-drag-action
                                                      :metrics metrics-800}))))
          (is (= :faulted (get-in @(:flow-runtime h)
                                  [:interpreters host/session-stage-id :status])))
          (is (= ::flow/callable-exception
                 (get-in @(:flow-runtime h)
                         [:interpreters host/session-stage-id :fault ::flow/outcome])))
          ;; Subsequent operations must propagate the stage fault, never return stale state
          (is (thrown-with-msg? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs js/Error)
                                #"earth-moon: unknown drag action"
                (if (= :yin-vm driver)
                  (host/pump! h)
                  (host/publish! h {:fact :earth-moon/tick :epoch 0 :time-ms 2}))))
          (when (= :session driver)
            (is (thrown-with-msg? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs js/Error)
                                  #"earth-moon: unknown drag action"
                  (host/exchange! h :earth-moon/close {}))))
          (finally
            (when (= :session driver)
              (session/close-input! (host/session-state h)))
            (host/close-connection! h))))))

  (testing "refused exchange! outside active session throws cleanly without faulting Flow stage and subsequent valid requests succeed"
    (let [h (host/open-connection
              {:driver :session
               :interpret! (fn [_h {:keys [op metrics]}]
                             (case op
                               :earth-moon/open {:status :ready :metrics metrics}
                               :earth-moon/render {:status :presented}
                               :earth-moon/close {:status :closed}))})]
      (try
        (is (thrown-with-msg? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs js/Error)
                              #"Request outside active session"
              (host/exchange! h :earth-moon/render {:frame :f1})))
        (is (not (contains? (host/session-state h) :flow/error))
            "Exception objects must never be stored in session state")
        (is (= :active (get-in @(:flow-runtime h)
                               [:interpreters host/session-stage-id :status]))
            "Refused request must not fault the Flow stage")
        ;; Subsequent valid requests (:open and :close) still succeed
        (host/exchange! h :earth-moon/open {:mode :window :metrics metrics-800})
        (is (= :ready (:phase (host/session-state h))))
        (host/exchange! h :earth-moon/close {})
        (is (= :closed (:phase (host/session-state h))))
        (finally
          (session/close-input! (host/session-state h))
          (host/close-connection! h))))))


(deftest boundary1-flow-retryable-close-and-drained-final-state
  (testing "failed settlement during close-connection! throws, records ::flow/pending, and remains retryable"
    (let [h (host/open-connection
              {:driver :session
               :interpret! (fn [_h {:keys [op metrics]}]
                             (case op
                               :earth-moon/open {:status :ready :metrics metrics}
                               :earth-moon/close {:status :closed}))})
          facts-settlement (get-in h [:flow-settlements host/facts-stream-id])]
      (host/exchange! h :earth-moon/open {:mode :window :metrics metrics-800})
      ;; Sabotage facts settlement stream before teardown
      (stream/close! facts-settlement)
      (is (thrown? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs js/Error)
            (host/close-connection! h)))
      (is (= ::flow/pending @(:flow-close-outcome h)))
      (is (false? @(:streams-closed?* h))
          "streams-closed?* must stay false while close is pending so closure remains retryable")
      (is (false? @(:flow-closed?* h)))
      ;; Retrying close-connection! still attempts closure (not a silent no-op)
      (is (thrown? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs js/Error)
            (host/close-connection! h)))
      (session/close-input! (host/session-state h))))

  (testing "closing with an unread :status :failed open reply queued in (:facts h) drains and preserves :phase :failed"
    (let [h (host/open-connection
              {:driver :session
               ;; Return nil on :open so request #1 stays pending in :opening phase
               :interpret! (fn [_h _req] nil)})]
      (is (nil? (host/exchange! h :earth-moon/open {:mode :window :metrics metrics-800})))
      (is (= :opening (:phase (host/session-state h))))
      (is (= #{1} (set (keys (:pending (host/session-state h))))))
      ;; Append failed open reply directly to (:facts h) without stepping
      (is (= :dao.stream/ok
             (:dao.stream/outcome
               (stream/append! (:facts h)
                               {:fact :earth-moon/reply :id 1 :epoch 0
                                :status :failed :message "open rejected"}))))
      (let [final-state (host/close-connection! h)]
        (is (= ::flow/ok @(:flow-close-outcome h)))
        (is (= :failed (:phase final-state)))
        (is (empty? (:pending final-state)))
        (is (true? (:facts-ended? final-state)))))))


(deftest boundary1-flow-eviction-surfaces-error
  (testing "more than 64 unread facts on (:facts h) triggers eviction diagnostics and throws instead of stranding :pending"
    (let [h (host/open-connection
              {:driver :session
               :interpret! (fn [_h {:keys [op metrics]}]
                             (case op
                               :earth-moon/open {:status :ready :metrics metrics}
                               :earth-moon/close {:status :closed}))})]
      (try
        (host/exchange! h :earth-moon/open {:mode :window :metrics metrics-800})
        ;; Overflow the cap-64 facts ringbuffer with 70 unread facts bypassing Flow stepping
        (dotimes [i 70]
          (stream/append! (:facts h) {:fact :earth-moon/tick :epoch 0 :time-ms (+ 100 i)}))
        (let [ex (try
                   (host/tick! h 500)
                   nil
                   (catch #?(:cljd Object :cljs :default :default Exception) e e))]
          (is (some? ex) "Eviction must throw instead of silently continuing")
          (is (= :evicted (:reason (ex-data ex))))
          (is (some #(= :evicted (::flow/reason %)) @(:flow-diagnostics h))
              "Eviction diagnostic must be recorded on the host"))
        (finally
          (session/close-input! (host/session-state h))
          (host/close-connection! h))))))


#?(:cljd nil :clj
   (deftest boundary1-flow-vm-admission-validation-and-safe-sender-close
     (testing "VM fact admission validates yin.vm/machine-data? before appending to :earth-moon/facts"
       (let [h (host/open-connection
                 {:driver :yin-vm
                  :vm-config {:mode :window :load-assets? false :metrics metrics-800}
                  :interpret! (fn [_h {:keys [op metrics]}]
                                (case op
                                  :earth-moon/open {:status :ready :metrics metrics}
                                  :earth-moon/render {:status :presented}
                                  :earth-moon/close {:status :closed}))})]
         (try
           (host/pump! h)
           (with-redefs [em-vm/sanitize-fact (fn [_]
                                               {:fact :earth-moon/tick
                                                :epoch 0
                                                :bad (Object.)})]
             (is (thrown-with-msg? clojure.lang.ExceptionInfo
                                   #"Earth/Moon VM fact must be machine data"
                   (host/tick! h 100))))
           (finally
             (host/close-connection! h)))))

     (testing "closing a migrated sender while receiver is live does not replay receiver facts or duplicate requests"
       (let [em-vm-lift @(requiring-resolve 'datomworld.demo.earth-moon-vm/lift-session)
             em-vm-lower @(requiring-resolve 'datomworld.demo.earth-moon-vm/lower-session)
             cbor-encode @(requiring-resolve 'dao.jing.cbor/encode)
             cbor-decode @(requiring-resolve 'dao.jing.cbor/decode)
             seen* (atom [])
             interpret! (fn [_h {:keys [op id metrics]}]
                          (swap! seen* conj [op id])
                          (case op
                            :earth-moon/open {:status :ready :metrics metrics}
                            :earth-moon/render {:status :presented}
                            :earth-moon/close {:status :closed}))
             h1 (host/open-connection
                  {:driver :yin-vm
                   :vm-config {:mode :window :load-assets? false :metrics metrics-800}
                   :interpret! interpret!})]
         (host/pump! h1)
         (host/tick! h1 100)
         (is (= 1 (:presented-count (host/session-state h1))))
         (let [svm1 @(:vm* h1)
               decoded (cbor-decode (cbor-encode (em-vm-lift svm1)))
               svm2 (em-vm-lower {:kernel :register
                                  :wire decoded
                                  :facts (:facts h1)
                                  :requests (:requests h1)
                                  :source-index (:source-index svm1)
                                  :semantic-template (:semantic-template svm1)})
               h2 (host/attach-vm-connection svm2 {:predecessor h1
                                                   :interpret! interpret!})]
           (try
             (is (not (identical? (:vm-requests h2) (:requests h2)))
                 "attached VM also publishes new requests through Flow's out-port")
             (reset! seen* [])
             ;; Receiver advances while sender is still open
             (host/tick! h2 116)
             (is (= [[:earth-moon/render 3]] @seen*))
             (is (= 2 (:presented-count (host/session-state h2))))
             ;; Retired sender h1 is fenced BEFORE close-connection!: publish!, pump!, and exchange! throw
             (let [facts-tail-before (:dao.stream/cursor (stream/cursor (:facts h2) stream/anchor-newest))]
               (doseq [op-fn [#(host/publish! h1 {:fact :earth-moon/tick :epoch 0 :time-ms 999})
                              #(host/pump! h1)
                              #(host/exchange! h1 :earth-moon/render {})]]
                 (let [ex (try (op-fn) nil (catch Exception e e))]
                   (is (some? ex))
                   (is (= :connection-retired (:reason (ex-data ex))))))
               (is (= facts-tail-before
                      (:dao.stream/cursor (stream/cursor (:facts h2) stream/anchor-newest)))
                   "retired sender must never append facts to shared :earth-moon/facts")
               (is (= [[:earth-moon/render 3]] @seen*)
                   "retired sender must never interpret receiver requests"))
             ;; Closing retired sender h1 MUST NOT replay h2's facts, emit duplicate
             ;; requests, or close h2's shared streams!
             (host/close-connection! h1)
             (is (= 1 (:presented-count (host/session-state h1)))
                 "sender's stale VM was not replayed during sender teardown")
             ;; Retired sender h1 remains fenced AFTER close-connection!
             (let [facts-tail-after (:dao.stream/cursor (stream/cursor (:facts h2) stream/anchor-newest))]
               (doseq [op-fn [#(host/publish! h1 {:fact :earth-moon/tick :epoch 0 :time-ms 1000})
                              #(host/pump! h1)
                              #(host/exchange! h1 :earth-moon/render {})]]
                 (let [ex (try (op-fn) nil (catch Exception e e))]
                   (is (some? ex))
                   (is (= :connection-retired (:reason (ex-data ex))))))
               (is (= facts-tail-after
                      (:dao.stream/cursor (stream/cursor (:facts h2) stream/anchor-newest)))
                   "closed retired sender must never append facts to shared :earth-moon/facts"))
             (host/pump! h2)
             (is (= [[:earth-moon/render 3]] @seen*)
                 "no duplicate requests emitted into shared :earth-moon/requests by sender close")
             ;; Receiver continues operating normally on the shared rings
             (host/tick! h2 132)
             (is (= [[:earth-moon/render 3] [:earth-moon/render 4]] @seen*))
             (is (= 3 (:presented-count (host/session-state h2))))
             (host/stop! h2)
             (is (true? (host/halted? h2)))
             (finally
               (host/close-connection! h2))))))

     (testing "failed attach-vm-connection leaves :predecessor unretired and fully operational"
       (let [em-vm-lift @(requiring-resolve 'datomworld.demo.earth-moon-vm/lift-session)
             em-vm-lower @(requiring-resolve 'datomworld.demo.earth-moon-vm/lower-session)
             cbor-encode @(requiring-resolve 'dao.jing.cbor/encode)
             cbor-decode @(requiring-resolve 'dao.jing.cbor/decode)
             renders* (atom 0)
             interpret! (fn [_h {:keys [op metrics]}]
                          (case op
                            :earth-moon/open {:status :ready :metrics metrics}
                            :earth-moon/render (do (swap! renders* inc) {:status :presented})
                            :earth-moon/close {:status :closed}))
             h1 (host/open-connection
                  {:driver :yin-vm
                   :vm-config {:mode :window :load-assets? false :metrics metrics-800}
                   :interpret! interpret!})]
         (try
           (host/pump! h1)
           (host/tick! h1 100)
           (is (= 1 @renders*))
           (let [svm1 @(:vm* h1)
                 decoded (cbor-decode (cbor-encode (em-vm-lift svm1)))
                 svm2 (em-vm-lower {:kernel :register
                                    :wire decoded
                                    :facts (:facts h1)
                                    :requests (:requests h1)
                                    :source-index (:source-index svm1)
                                    :semantic-template (:semantic-template svm1)})]
             ;; Force attach-vm-connection to fail with an invalid :requests handle
             (is (thrown? Exception
                   (host/attach-vm-connection (assoc svm2 :requests :invalid-handle)
                                              {:predecessor h1
                                               :interpret! interpret!})))
             (is (false? (:retired? @(:dispatch-state* h1)))
                 "failed attach must not retire :predecessor")
             ;; Predecessor h1 remains 100% operational
             (host/tick! h1 116)
             (is (= 2 @renders*))
             (is (= 2 (:presented-count (host/session-state h1)))))
           (finally
             (host/close-connection! h1)))
         (is (= :dao.stream/closed
                (:dao.stream/outcome (stream/append! (:facts h1) {:fact :probe})))
             "unretired predecessor closes its own streams normally on teardown")))))


(deftest boundary1-flow-vm-rejects-nil-fact
  (testing "publish! with nil on :yin-vm throws before admission and leaves VM alive"
    (let [renders* (atom 0)
          h (host/open-connection
              {:driver :yin-vm
               :vm-config {:mode :window :load-assets? false :metrics metrics-800}
               :interpret! (fn [_h {:keys [op metrics]}]
                             (case op
                               :earth-moon/open {:status :ready :metrics metrics}
                               :earth-moon/render (do (swap! renders* inc) {:status :presented})
                               :earth-moon/close {:status :closed}))})]
      (try
        (host/pump! h)
        (is (= :ready (:phase (host/session-state h))))
        (let [ex (try
                   (host/publish! h nil)
                   nil
                   (catch #?(:cljd Object :cljs :default :default Exception) e e))]
          (is (some? ex))
          (is (= :nil-fact (:reason (ex-data ex)))))
        (is (false? (host/halted? h))
            "rejected nil fact must never halt the VM")
        (is (= :active (get-in @(:flow-runtime h)
                               [:interpreters host/session-stage-id :status])))
        ;; Subsequent tick works normally
        (host/tick! h 100)
        (is (= 1 @renders*))
        (is (= 1 (:presented-count (host/session-state h))))
        (finally
          (host/close-connection! h))))))
