(ns datomworld.demo.earth-moon-host-test
  (:require #?(:cljd ["dart:convert" :as convert]
               :default [dao.stream.base64 :as base64])
            #?(:clj [clojure.java.io :as io])
            #?(:clj [clojure.set :as set])
            [clojure.test :refer [deftest is testing]]
            [dao.host.bytes :as bytes]
            [dao.stream :as stream]
            [datomworld.demo.earth-moon-host :as host]
            [datomworld.demo.earth-moon-session :as session]
            [datomworld.demo.earth-moon-vm :as em-vm])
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
     (testing "reading earth_moon_host.cljc with #{:cljd :clj} selects Dart branches with zero JVM-only symbols"
       (let [forms (with-open [r (PushbackReader.
                                   (io/reader "src/cljc/datomworld/demo/earth_moon_host.cljc"))]
                     (loop [acc []]
                       (let [form (read {:read-cond :allow :features #{:cljd :clj} :eof ::eof} r)]
                         (if (= ::eof form)
                           acc
                           (recur (conj acc form))))))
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

  #?(:clj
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
                 h2 (host/attach-vm-connection svm2 {:request-cursor (:request-cursor h1)
                                                     :interpret! interpret!})]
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
             (is (true? (host/halted? h2))))
           (finally
             (host/close-connection! h1)))))))


#?(:clj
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
             (let [h2 (host/attach-vm-connection (migrate h1) {:interpret! interpret!})]
               (reset! seen* [])
               (host/pump! h2)
               (is (= [] @seen*) "settled open #1 / render #2 are not replayed")
               (host/tick! h2 116)
               (is (= [[:earth-moon/render 3]] @seen*))
               (is (= 2 (:presented-count (host/session-state h2)))))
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
             (let [h2 (host/attach-vm-connection (migrate h1) {:interpret! interpret!})]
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
               (is (empty? (:pending (host/session-state h2)))))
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
             ;; Publish tick directly so VM emits render #3 onto requests WITHOUT h1 draining it
             (em-vm/publish-fact! (:vm* h1) (:facts h1)
                                  {:fact :earth-moon/tick :epoch 0 :time-ms 116})
             (is (= #{3} (set (keys (:pending (host/session-state h1))))))
             (let [h2 (host/attach-vm-connection (migrate h1)
                                                 {:request-cursor (:request-cursor h1)
                                                  :interpret! interpret!})]
               (reset! seen* [])
               (host/pump! h2)
               (is (= [[:earth-moon/render 3]] @seen*)
                   "undispatched render #3 is interpreted once via handed-off :request-cursor")
               (is (= 2 (:presented-count (host/session-state h2))))
               (is (empty? (:pending (host/session-state h2))))
               (host/pump! h2)
               (is (= [[:earth-moon/render 3]] @seen*) "not replayed on subsequent pump"))
             (finally
               (host/close-connection! h1))))))))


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


#?(:clj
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
