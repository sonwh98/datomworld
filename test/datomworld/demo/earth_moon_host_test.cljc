(ns datomworld.demo.earth-moon-host-test
  (:require #?(:cljd ["dart:convert" :as convert]
               :default [dao.stream.base64 :as base64])
            #?(:clj [clojure.java.io :as io])
            [clojure.test :refer [deftest is testing]]
            [dao.host.bytes :as bytes]
            [dao.stream :as stream]
            [datomworld.demo.earth-moon-host :as host]
            [datomworld.demo.earth-moon-session :as session])
  #?(:clj (:import (java.io PushbackReader))))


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


#?(:clj
   (deftest r2-p1-1-cljd-reader-conditional-precedence
     (testing "reading earth_moon_host.cljc with #{:cljd :clj} selects Dart clocks, never JVM System clocks"
       (let [forms (with-open [r (PushbackReader.
                                   (io/reader "src/cljc/datomworld/demo/earth_moon_host.cljc"))]
                     (loop [acc []]
                       (let [form (read {:read-cond :allow :features #{:cljd :clj} :eof ::eof} r)]
                         (if (= ::eof form)
                           acc
                           (recur (conj acc form))))))
             defn-forms (into {} (keep (fn [f]
                                         (when (and (seq? f) (= 'defn (first f)))
                                           [(second f) f]))
                                       forms))
             syms (fn [form]
                    (set (filter symbol? (tree-seq coll? seq form))))
             now-ms-form (get defn-forms 'now-ms)
             now-us-form (get defn-forms 'now-us)]
         (is (some? now-ms-form))
         (is (some? now-us-form))
         (is (not (contains? (syms now-ms-form) 'System/currentTimeMillis)))
         (is (not (contains? (syms now-us-form) 'System/nanoTime)))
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
      #?(:clj (is (not (instance? clojure.lang.APersistentVector$SubVector @(:diagnostics* ctx)))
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
