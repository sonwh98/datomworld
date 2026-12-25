(ns datomworld.demo.earth-moon-vm-test
  (:require #?(:cljd [cljd.test :refer [deftest is testing]]
               :clj [clojure.test :refer [deftest is testing]]
               :cljs [cljs.test :refer-macros [deftest is testing]])
            [dao.host.bytes :as bytes]
            [dao.jing.cbor :as cbor]
            [dao.stream :as stream]
            [dao.stream.ringbuffer :as rb]
            [datomworld.demo.earth-moon-session :as session]
            [datomworld.demo.earth-moon-vm :as em-vm]
            [yin.vm :as vm]))


(def ^:private metrics {:pixel-width 800 :pixel-height 600 :dpi-scale 1.0})
(def ^:private resized {:pixel-width 640 :pixel-height 480 :dpi-scale 1.0})


(defn- ring!
  ([] (ring! 64))
  ([cap]
   (:dao.stream/handle (rb/create! {:dao.stream/type rb/transport-type
                                    rb/capacity-key cap}))))


(defn- start-session
  [{:keys [kernel config] :or {kernel :register config {}}}]
  (let [facts (ring! 64)
        requests (ring! 64)
        req-cursor (atom (session/reader requests))
        svm (em-vm/make-session-vm {:kernel kernel
                                    :facts facts
                                    :requests requests
                                    :config config})]
    {:facts facts
     :requests requests
     :request-cursor req-cursor
     :vm* (atom svm)}))


(defn- next-reqs!
  [{:keys [requests request-cursor]}]
  (em-vm/drain-requests! requests request-cursor))


(defn- fact!
  [{:keys [vm* facts]} fact]
  (em-vm/publish-fact! vm* facts fact))


(defn- reply!
  [env req reply]
  (fact! env (assoc reply :fact :earth-moon/reply :id (:id req) :epoch (:epoch req))))


(defn- vm-state
  [{:keys [vm*]}]
  @(:state* @vm*))


(deftest compiles-and-parks-on-all-three-linearized-kernels
  (doseq [kernel [:register :stack :semantic]]
    (testing (str "Earth/Moon Boundary 1 session runs on " kernel)
      (let [env (start-session {:kernel kernel
                                :config {:mode :window
                                         :drag-action :orbit
                                         :metrics metrics
                                         :frames 1
                                         :auto-close? true}})]
        (try
          (is (true? (get-in @(:vm* env) [:machine :blocked?]))
              "VM parks cleanly on (stream/next! fc) after emitting open")
          (let [reqs (next-reqs! env)]
            (is (= 1 (count reqs)))
            (is (= :earth-moon/open (:op (first reqs))))
            (is (= :orbit (:drag-action (first reqs))))
            (reply! env (first reqs) {:status :ready :metrics metrics}))
          (is (true? (get-in @(:vm* env) [:machine :blocked?])))
          (let [asset-reqs (next-reqs! env)]
            (is (= [:earth :moon] (mapv :asset asset-reqs)))
            (doseq [r asset-reqs]
              (reply! env r {:status :missing})))
          (fact! env {:fact :earth-moon/tick :epoch 0 :time-ms 0})
          (let [render-reqs (next-reqs! env)]
            (is (= 1 (count render-reqs)))
            (is (= :earth-moon/render (:op (first render-reqs))))
            (is (some? (:frame (first render-reqs))))
            (reply! env (first render-reqs) {:status :presented}))
          (let [close-reqs (next-reqs! env)]
            (is (= 1 (count close-reqs)))
            (is (= :earth-moon/close (:op (first close-reqs))))
            (reply! env (first close-reqs) {:status :closed}))
          (is (true? (get-in @(:vm* env) [:machine :halted?]))
              "VM halts cleanly after :closed reply")
          (is (= :closed (:phase (get-in @(:vm* env) [:machine :value]))))
          (is (= 1 (:presented-count (vm-state env))))
          (finally
            ((:close-input! @(:vm* env)))
            (stream/close! (:facts env))
            (stream/close! (:requests env))))))))


(deftest boundary1-epoch-gating-and-asset-reissue
  (let [env (start-session {:kernel :register
                            :config {:mode :window
                                     :drag-action :orbit
                                     :metrics metrics}})]
    (try
      (let [[open-req] (next-reqs! env)]
        (reply! env open-req {:status :ready :metrics metrics}))
      (let [[earth-req moon-req] (next-reqs! env)]
        ;; Leave earth-req pending while moon-req settles.
        (reply! env moon-req {:status :missing})
        ;; Wrong id and wrong epoch replies are ignored.
        (reply! env (update earth-req :id inc) {:status :missing})
        (reply! env (update earth-req :epoch inc) {:status :missing})
        (is (= {(:id earth-req) earth-req} (:pending (vm-state env))))
        ;; Surface resize bumps epoch to 1 -> pending earth read is reissued in epoch 1.
        (fact! env {:fact :earth-moon/surface :epoch 1 :metrics resized :available? true})
        (let [reissued (next-reqs! env)]
          (is (= 1 (count reissued)))
          (is (= :earth-moon/read-asset (:op (first reissued))))
          (is (= :earth (:asset (first reissued))))
          (is (= 1 (:epoch (first reissued))))
          ;; Stale epoch-0 reply is retired without overwriting epoch-1 state.
          (reply! env earth-req {:status :missing})
          (is (= {(:id (first reissued)) (first reissued)} (:pending (vm-state env))))
          (reply! env (first reissued) {:status :missing})
          (is (empty? (:pending (vm-state env))))))
      ;; Stale epoch-0 stop is ignored; epoch-1 stop triggers :earth-moon/close.
      (fact! env {:fact :earth-moon/stop :epoch 0})
      (is (empty? (next-reqs! env)))
      (fact! env {:fact :earth-moon/stop :epoch 1})
      (let [[close-req] (next-reqs! env)]
        (is (= :earth-moon/close (:op close-req)))
        (is (= 1 (:epoch close-req)))
        (reply! env close-req {:status :closed}))
      (is (true? (get-in @(:vm* env) [:machine :halted?])))
      (finally
        ((:close-input! @(:vm* env)))
        (stream/close! (:facts env))
        (stream/close! (:requests env))))))


(deftest orbit-and-scrub-input-and-escape-stop
  (doseq [drag-action [:orbit :scrub]]
    (testing (str "drag-action " drag-action)
      (let [env (start-session {:kernel :register
                                :config {:mode :window
                                         :drag-action drag-action
                                         :load-assets? false
                                         :metrics metrics}})]
        (try
          (let [[open-req] (next-reqs! env)]
            (reply! env open-req {:status :ready :metrics metrics}))
          (fact! env {:fact :earth-moon/tick :epoch 0 :time-ms 0})
          (let [[r0] (next-reqs! env)]
            (reply! env r0 {:status :presented}))
          (fact! env {:fact :earth-moon/tick :epoch 0 :time-ms 16})
          (let [[r1] (next-reqs! env)]
            (reply! env r1 {:status :presented}))
          (let [sec-before (get-in (vm-state env) [:input :playback :seconds])]
            (is (pos? sec-before))
            ;; Space toggles pause.
            (fact! env {:fact :earth-moon/input :epoch 0
                        :packet {:input/kind :input/keyboard :phase :down :code :space
                                 :location :standard :modifiers #{} :time-us 20000}})
            (fact! env {:fact :earth-moon/tick :epoch 0 :time-ms 32})
            (let [[r2] (next-reqs! env)]
              (reply! env r2 {:status :presented}))
            (is (= sec-before (get-in (vm-state env) [:input :playback :seconds]))
                "Space pauses playback")
            ;; Pointer drag: :orbit turns camera yaw, :scrub changes seconds.
            (fact! env {:fact :earth-moon/input :epoch 0
                        :packet {:input/kind :input/pointer :phase :down :id 1 :type :mouse
                                 :buttons 1 :position {:x 100 :y 100} :pressure 1.0 :time-us 30000}})
            (fact! env {:fact :earth-moon/input :epoch 0
                        :packet {:input/kind :input/pointer :phase :move :id 1 :type :mouse
                                 :buttons 1 :position {:x 140 :y 100} :pressure 1.0 :time-us 40000}})
            (fact! env {:fact :earth-moon/input :epoch 0
                        :packet {:input/kind :input/pointer :phase :move :id 1 :type :mouse
                                 :buttons 1 :position {:x 220 :y 100} :pressure 1.0 :time-us 50000}})
            (fact! env {:fact :earth-moon/input :epoch 0
                        :packet {:input/kind :input/pointer :phase :up :id 1 :type :mouse
                                 :buttons 0 :position {:x 220 :y 100} :pressure 0.0 :time-us 60000}})
            (if (= :orbit drag-action)
              (is (not= 0.0 (get-in (vm-state env) [:input :playback :camera :yaw]))
                  "Orbit drag turns camera yaw")
              (is (> (get-in (vm-state env) [:input :playback :seconds]) sec-before)
                  "Scrub drag advances seconds"))
            ;; Escape sets :stop? and emits :earth-moon/close.
            (fact! env {:fact :earth-moon/input :epoch 0
                        :packet {:input/kind :input/keyboard :phase :down :code :escape
                                 :location :standard :modifiers #{} :time-us 70000}})
            (let [[close-req] (next-reqs! env)]
              (is (= :earth-moon/close (:op close-req)))
              (reply! env close-req {:status :closed}))
            (is (true? (get-in @(:vm* env) [:machine :halted?]))))
          (finally
            ((:close-input! @(:vm* env)))
            (stream/close! (:facts env))
            (stream/close! (:requests env))))))))


(deftest offscreen-oracle-lifecycle-and-sanitize-fact
  (let [raw-bytes (bytes/alloc 16)
        sanitized (em-vm/sanitize-fact {:fact :earth-moon/reply
                                        :id 2
                                        :epoch 0
                                        :status :bytes
                                        :data raw-bytes})]
    (is (vm/machine-data? sanitized))
    (is (= 16 (:byte-length sanitized)))
    (is (not (contains? sanitized :data))))
  (let [env (start-session {:kernel :register
                            :config {:mode :offscreen
                                     :drag-action :orbit
                                     :logical-size [800 600]
                                     :frames 1
                                     :capture-oracle? true}})]
    (try
      (let [[open-req] (next-reqs! env)]
        (is (= :earth-moon/open (:op open-req)))
        (reply! env open-req {:status :ready :metrics metrics}))
      (let [asset-reqs (next-reqs! env)]
        (is (= [:earth :moon] (mapv :asset asset-reqs)))
        (doseq [r asset-reqs]
          (reply! env r {:status :missing})))
      ;; Tick 0 -> render 1 -> oracle render (t=0) -> capture -> close -> halt.
      (fact! env {:fact :earth-moon/tick :epoch 0 :time-ms 0})
      (let [[r0] (next-reqs! env)]
        (is (= :earth-moon/render (:op r0)))
        (is (= :offscreen (:mode r0)))
        (reply! env r0 {:status :offscreen-submitted}))
      (let [[oracle-render] (next-reqs! env)]
        (is (= :earth-moon/render (:op oracle-render)))
        (reply! env oracle-render {:status :offscreen-submitted})
        (let [[capture-req] (next-reqs! env)]
          (is (= :earth-moon/capture (:op capture-req)))
          (is (= (:id oracle-render) (:render-id capture-req)))
          (reply! env capture-req {:status :captured
                                   :width 800
                                   :height 600
                                   :pixels (bytes/alloc 4)})))
      (let [[close-req] (next-reqs! env)]
        (is (= :earth-moon/close (:op close-req)))
        (reply! env close-req {:status :closed}))
      (is (true? (get-in @(:vm* env) [:machine :halted?])))
      (is (= :closed (:phase (get-in @(:vm* env) [:machine :value]))))
      (finally
        ((:close-input! @(:vm* env)))
        (stream/close! (:facts env))
        (stream/close! (:requests env))))))


(deftest ucf-continuation-migration-mid-session
  (testing "Park mid-session -> UCF lift -> CBOR round-trip -> lower onto fresh register VM -> resume"
    (let [env (start-session {:kernel :register
                              :config {:mode :window
                                       :drag-action :orbit
                                       :load-assets? false
                                       :metrics metrics
                                       :frames 2
                                       :auto-close? true}})]
      (try
        ;; Advance VM 1 through open + 1 presented frame.
        (let [[open-req] (next-reqs! env)]
          (reply! env open-req {:status :ready :metrics metrics}))
        (fact! env {:fact :earth-moon/tick :epoch 0 :time-ms 0})
        (let [[r0] (next-reqs! env)]
          (reply! env r0 {:status :presented}))
        (is (= 1 (:presented-count (vm-state env))))
        (is (true? (get-in @(:vm* env) [:machine :blocked?]))
            "VM 1 is parked on (stream/next! fc) mid-session")

        ;; Lift parked continuation to UCF wire format and CBOR-encode/decode it.
        (let [svm1 @(:vm* env)
              wire (em-vm/lift-session svm1)
              pack-bytes (cbor/encode wire)
              decoded (cbor/decode pack-bytes)
              svm2 (em-vm/lower-session {:kernel :register
                                         :wire decoded
                                         :facts (:facts env)
                                         :requests (:requests env)
                                         :source-index (:source-index svm1)
                                         :semantic-template (:semantic-template svm1)})
              vm2* (atom svm2)]
          (try
            (is (pos? (bytes/length pack-bytes)))
            (is (true? (get-in @vm2* [:machine :blocked?]))
                "Migrated VM 2 starts parked at the exact continuation point")

            ;; Close VM 1's host input runtime; VM 2 must independently bootstrap its own.
            ((:close-input! svm1))

            ;; Deliver a keyboard input (Space pause) + second tick to VM 2!
            (em-vm/publish-fact! vm2* (:facts env)
                                 {:fact :earth-moon/input :epoch 0
                                  :packet {:input/kind :input/keyboard :phase :down :code :space
                                           :location :standard :modifiers #{} :time-us 50000}})
            (is (false? (get-in @(:state* @vm2*) [:input :playback :animating?]))
                "Migrated VM 2 preserves input handling via fresh host runtime")

            (em-vm/publish-fact! vm2* (:facts env)
                                 {:fact :earth-moon/tick :epoch 0 :time-ms 16})
            (let [[r1] (next-reqs! env)]
              (is (= :earth-moon/render (:op r1)))
              (em-vm/publish-fact! vm2* (:facts env)
                                   {:fact :earth-moon/reply :id (:id r1) :epoch (:epoch r1)
                                    :status :presented}))
            ;; Presented count reached 2 (:frames 2 :auto-close? true) -> VM 2 emits close!
            (let [[close-req] (next-reqs! env)]
              (is (= :earth-moon/close (:op close-req)))
              (em-vm/publish-fact! vm2* (:facts env)
                                   {:fact :earth-moon/reply :id (:id close-req) :epoch (:epoch close-req)
                                    :status :closed}))
            (is (true? (get-in @vm2* [:machine :halted?]))
                "Migrated VM 2 completes and halts cleanly")
            (is (= 2 (:presented-count (get-in @vm2* [:machine :value]))))
            (finally
              ((:close-input! @vm2*)))))
        (finally
          (stream/close! (:facts env))
          (stream/close! (:requests env)))))))


(deftest window-oracle-and-pointer-coalescing
  (testing "coalesce-input-packets drops hover moves and coalesces consecutive drags"
    (let [hover {:input/kind :input/pointer :phase :move :id 1 :type :mouse
                 :buttons 0 :position {:x 10 :y 10} :time-us 100}
          down {:input/kind :input/pointer :phase :down :id 1 :type :mouse
                :buttons 1 :position {:x 20 :y 20} :time-us 200}
          m1 {:input/kind :input/pointer :phase :move :id 1 :type :mouse
              :buttons 1 :position {:x 30 :y 20} :time-us 300}
          m2 {:input/kind :input/pointer :phase :move :id 1 :type :mouse
              :buttons 1 :position {:x 40 :y 20} :time-us 400}
          up {:input/kind :input/pointer :phase :up :id 1 :type :mouse
              :buttons 0 :position {:x 40 :y 20} :time-us 500}]
      (is (= [] (em-vm/coalesce-input-packets [hover hover])))
      (is (= [hover] (em-vm/coalesce-input-packets [hover] #{1}))
          "Preserves button-0 move while a contact is active so admit can synthesize :up")
      (is (= [down m2 up] (em-vm/coalesce-input-packets [hover down m1 m2 up])))))
  (testing "window mode with :window-oracle? true captures offscreen oracle before closing"
    (let [env (start-session {:kernel :register
                              :config {:mode :window
                                       :drag-action :orbit
                                       :load-assets? false
                                       :metrics metrics
                                       :frames 1
                                       :auto-close? true
                                       :window-oracle? true}})]
      (try
        (let [[open-req] (next-reqs! env)]
          (reply! env open-req {:status :ready :metrics metrics}))
        (fact! env {:fact :earth-moon/tick :epoch 0 :time-ms 0})
        (let [[r0] (next-reqs! env)]
          (is (= :window (:mode r0)))
          (reply! env r0 {:status :presented}))
        (let [[oracle-render] (next-reqs! env)]
          (is (= :earth-moon/render (:op oracle-render)))
          (is (= :offscreen (:mode oracle-render)))
          (reply! env oracle-render {:status :offscreen-submitted})
          (let [[capture-req] (next-reqs! env)]
            (is (= :earth-moon/capture (:op capture-req)))
            (is (= (:id oracle-render) (:render-id capture-req)))
            (reply! env capture-req {:status :captured
                                     :width 800
                                     :height 600
                                     :pixels (bytes/alloc 4)})))
        (let [[close-req] (next-reqs! env)]
          (is (= :earth-moon/close (:op close-req)))
          (reply! env close-req {:status :closed}))
        (is (true? (get-in @(:vm* env) [:machine :halted?])))
        (finally
          ((:close-input! @(:vm* env)))
          (stream/close! (:facts env))
          (stream/close! (:requests env)))))))


(deftest pure-primitives-and-ucf-active-gesture-migration-equivalence
  (testing "all em/* primitives declare :pure / :host-state :none with zero mutable atoms"
    (let [res (em-vm/make-primitives)]
      (is (not (contains? res :state*)))
      (is (not (contains? res :input-runtime*)))
      (doseq [sym '[em/initial em/prepare em/consume em/done?]]
        (let [p (get-in res [:primitives sym])]
          (is (= :pure (:yin.k/class p)))
          (is (= #{} (:yin.k/effects p)))
          (is (= :none (:yin.k/host-state p)))))))

  (let [run-gesture
        (fn [{:keys [drag-action resize-before-drag? migrate-mid-drag?]}]
          (let [env (start-session {:kernel :register
                                    :config {:mode :window
                                             :drag-action drag-action
                                             :load-assets? false
                                             :metrics metrics}})]
            (try
              (let [[open-req] (next-reqs! env)]
                (reply! env open-req {:status :ready :metrics metrics}))
              (when resize-before-drag?
                (fact! env {:fact :earth-moon/surface :epoch 1 :metrics resized :available? true})
                (fact! env {:fact :earth-moon/tick :epoch 1 :time-ms 0})
                (let [[r0] (next-reqs! env)]
                  (reply! env r0 {:status :presented})))
              (let [ep (if resize-before-drag? 1 0)
                    ;; Pointer down + first drag move (crossing slop)
                    _ (fact! env {:fact :earth-moon/input :epoch ep
                                  :packet {:input/kind :input/pointer :phase :down :id 1 :type :mouse
                                           :buttons 1 :position {:x 100 :y 100} :pressure 1.0 :time-us 30000}})
                    _ (fact! env {:fact :earth-moon/input :epoch ep
                                  :packet {:input/kind :input/pointer :phase :move :id 1 :type :mouse
                                           :buttons 1 :position {:x 140 :y 110} :pressure 1.0 :time-us 40000}})
                    active-vm* (if migrate-mid-drag?
                                 (let [svm1 @(:vm* env)
                                       wire (em-vm/lift-session svm1)
                                       decoded (cbor/decode (cbor/encode wire))
                                       svm2 (em-vm/lower-session {:kernel :register
                                                                  :wire decoded
                                                                  :facts (:facts env)
                                                                  :requests (:requests env)
                                                                  :source-index (:source-index svm1)
                                                                  :semantic-template (:semantic-template svm1)})]
                                   ;; P1.2: observable state immediately populated on lowered receiver
                                   (is (= :ready (:phase (em-vm/session-state svm2))))
                                   (is (= ep (:epoch (em-vm/session-state svm2))))
                                   (atom svm2))
                                 (:vm* env))]
                ;; Continue active gesture after migration point
                (em-vm/publish-fact! active-vm* (:facts env)
                                     {:fact :earth-moon/input :epoch ep
                                      :packet {:input/kind :input/pointer :phase :move :id 1 :type :mouse
                                               :buttons 1 :position {:x 220 :y 140} :pressure 1.0 :time-us 50000}})
                (em-vm/publish-fact! active-vm* (:facts env)
                                     {:fact :earth-moon/input :epoch ep
                                      :packet {:input/kind :input/pointer :phase :up :id 1 :type :mouse
                                               :buttons 0 :position {:x 220 :y 140} :pressure 0.0 :time-us 60000}})
                (let [st (em-vm/session-state @active-vm*)]
                  {:playback (get-in st [:input :playback])
                   :contacts (get-in st [:input :contacts])
                   :coord-space (get-in st [:input :ids :coordinate-space-id])}))
              (finally
                (stream/close! (:facts env))
                (stream/close! (:requests env))))))]
    (testing "active :orbit drag matches uninterrupted execution across CBOR lift/lower"
      (let [baseline (run-gesture {:drag-action :orbit :migrate-mid-drag? false})
            migrated (run-gesture {:drag-action :orbit :migrate-mid-drag? true})]
        (is (not= 0.0 (get-in baseline [:playback :camera :yaw])))
        (is (= baseline migrated))))

    (testing "active :scrub drag matches uninterrupted execution across CBOR lift/lower"
      (let [baseline (run-gesture {:drag-action :scrub :migrate-mid-drag? false})
            migrated (run-gesture {:drag-action :scrub :migrate-mid-drag? true})]
        (is (pos? (get-in baseline [:playback :seconds])))
        (is (= baseline migrated))))

    (testing "resized coordinate space drag matches uninterrupted execution across CBOR lift/lower"
      (let [baseline (run-gesture {:drag-action :orbit :resize-before-drag? true :migrate-mid-drag? false})
            migrated (run-gesture {:drag-action :orbit :resize-before-drag? true :migrate-mid-drag? true})]
        (is (= 2 (:coord-space baseline)))
        (is (not= 0.0 (get-in baseline [:playback :camera :yaw])))
        (is (= baseline migrated))))))


(deftest machine-data-boundary-strict-enforcement
  (testing "make-session-vm rejects non-machine-data config before execution"
    (let [facts (ring! 64)
          requests (ring! 64)]
      (try
        (is (thrown-with-msg? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs js/Error)
                              #"machine data"
              (em-vm/make-session-vm {:facts facts
                                      :requests requests
                                      :config {:mode :window :raw (bytes/alloc 4)}})))
        (finally
          (stream/close! facts)
          (stream/close! requests)))))

  (testing "sanitize-fact strips nested byte arrays and exceptions from failed replies"
    (let [bad-reply {:fact :earth-moon/reply
                     :id 3
                     :epoch 0
                     :status :failed
                     :message "GPU pass failed"
                     :error (ex-info "boom" {:nested (bytes/alloc 4)})
                     :facts [{:data (bytes/alloc 8)}]
                     :result {:bytes (bytes/alloc 4)}}
          clean (em-vm/sanitize-fact bad-reply)]
      (is (vm/machine-data? clean))
      (is (= {:fact :earth-moon/reply :id 3 :epoch 0 :status :failed :message "GPU pass failed"}
             clean))))

  (testing "register kernel admits sanitized failed reply with nested byte[] without crashing"
    (let [env (start-session {:kernel :register
                              :config {:mode :window
                                       :load-assets? false
                                       :metrics metrics}})]
      (try
        (let [[open-req] (next-reqs! env)]
          (reply! env open-req {:status :ready :metrics metrics}))
        (fact! env {:fact :earth-moon/tick :epoch 0 :time-ms 0})
        (let [[render-req] (next-reqs! env)]
          (reply! env render-req {:status :failed
                                  :message "GPU pass failed"
                                  :error (ex-info "boom" {})
                                  :facts [{:data (bytes/alloc 8)}]}))
        (let [[close-req] (next-reqs! env)]
          (is (= :earth-moon/close (:op close-req)))
          (reply! env close-req {:status :closed}))
        (is (true? (get-in @(:vm* env) [:machine :halted?])))
        (finally
          (stream/close! (:facts env))
          (stream/close! (:requests env)))))))


(deftest incremental-contact-coalescing-and-non-autoclose-frames
  (testing "coalesce-input-packets updates contacts incrementally so down + zero-button move is preserved"
    (let [hover {:input/kind :input/pointer :phase :move :id 1 :type :mouse
                 :buttons 0 :position {:x 10 :y 10} :time-us 100}
          down {:input/kind :input/pointer :phase :down :id 1 :type :mouse
                :buttons 1 :position {:x 20 :y 20} :time-us 200}
          m1 {:input/kind :input/pointer :phase :move :id 1 :type :mouse
              :buttons 1 :position {:x 30 :y 20} :time-us 300}
          m2 {:input/kind :input/pointer :phase :move :id 1 :type :mouse
              :buttons 1 :position {:x 40 :y 20} :time-us 400}
          release-move {:input/kind :input/pointer :phase :move :id 1 :type :mouse
                        :buttons 0 :position {:x 45 :y 20} :time-us 500}
          trailing-hover {:input/kind :input/pointer :phase :move :id 1 :type :mouse
                          :buttons 0 :position {:x 50 :y 20} :time-us 600}]
      (is (= [down m2 release-move]
             (em-vm/coalesce-input-packets [hover down m1 m2 release-move trailing-hover] #{}))
          "Preserves release-equivalent zero-button move after down in the same batch and drops trailing hover")))

  (testing "window mode with :frames N and :auto-close? false keeps animating past N frames"
    (let [env (start-session {:kernel :register
                              :config {:mode :window
                                       :load-assets? false
                                       :metrics metrics
                                       :frames 2
                                       :auto-close? false
                                       :window-oracle? false}})]
      (try
        (let [[open-req] (next-reqs! env)]
          (reply! env open-req {:status :ready :metrics metrics}))
        (dotimes [i 4]
          (fact! env {:fact :earth-moon/tick :epoch 0 :time-ms (* i 16)})
          (let [[r] (next-reqs! env)]
            (is (= :earth-moon/render (:op r)) (str "Frame " (inc i) " renders without freezing"))
            (reply! env r {:status :presented})))
        (is (= 4 (:presented-count (vm-state env))))
        (is (false? (get-in @(:vm* env) [:machine :halted?])))
        (finally
          (stream/close! (:facts env))
          (stream/close! (:requests env)))))))


(deftest r2-p2-2-vm-gesture-dispatch-telemetry
  (testing "recognizer gesture dispatches are recorded as plain machine data and survive migration"
    (let [env (start-session {:kernel :register
                              :config {:mode :window
                                       :drag-action :orbit
                                       :load-assets? false
                                       :metrics metrics}})]
      (try
        (let [[open-req] (next-reqs! env)]
          (reply! env open-req {:status :ready :metrics metrics}))
        (is (= 0 (:vm/gesture-seq (vm-state env))))
        (is (= [] (:vm/gesture-dispatches (vm-state env))))
        (fact! env {:fact :earth-moon/input :epoch 0
                    :packet {:input/kind :input/pointer :phase :down :id 1 :type :mouse
                             :buttons 1 :position {:x 100 :y 100} :pressure 1.0 :time-us 30000}})
        (fact! env {:fact :earth-moon/input :epoch 0
                    :packet {:input/kind :input/pointer :phase :move :id 1 :type :mouse
                             :buttons 1 :position {:x 140 :y 110} :pressure 1.0 :time-us 40000}})
        (let [st1 (vm-state env)
              log1 (:vm/gesture-dispatches st1)]
          (is (pos? (:vm/gesture-seq st1)))
          (is (= (:vm/gesture-seq st1) (count log1)))
          (is (every? #(= :gesture (:event/kind %)) log1))
          (is (every? #(= :pan (:gesture/kind %)) log1))
          (is (some #(get-in % [:payload :delta]) log1))
          (is (apply < (map :vm/gesture-seq log1)) "seq tags are strictly monotonic")
          (is (vm/machine-data? st1))
          (let [svm1 @(:vm* env)
                decoded (cbor/decode (cbor/encode (em-vm/lift-session svm1)))
                svm2 (em-vm/lower-session {:kernel :register
                                           :wire decoded
                                           :facts (:facts env)
                                           :requests (:requests env)
                                           :source-index (:source-index svm1)
                                           :semantic-template (:semantic-template svm1)})
                st2 (em-vm/session-state svm2)]
            (is (= log1 (:vm/gesture-dispatches st2)) "gesture log travels with the continuation")
            (is (= (:vm/gesture-seq st1) (:vm/gesture-seq st2)))
            (is (vm/machine-data? st2))))
        (finally
          (stream/close! (:facts env))
          (stream/close! (:requests env))))))

  (testing "gesture log is bounded to the latest 32 dispatches with a monotonic seq cursor"
    (let [env (start-session {:kernel :register
                              :config {:mode :window
                                       :drag-action :orbit
                                       :load-assets? false
                                       :metrics metrics}})]
      (try
        (let [[open-req] (next-reqs! env)]
          (reply! env open-req {:status :ready :metrics metrics}))
        (fact! env {:fact :earth-moon/input :epoch 0
                    :packet {:input/kind :input/pointer :phase :down :id 1 :type :mouse
                             :buttons 1 :position {:x 100 :y 100} :pressure 1.0 :time-us 30000}})
        (dotimes [i 50]
          (fact! env {:fact :earth-moon/input :epoch 0
                      :packet {:input/kind :input/pointer :phase :move :id 1 :type :mouse
                               :buttons 1 :position {:x (+ 140 (* i 5)) :y 110}
                               :pressure 1.0 :time-us (+ 40000 (* i 1000))}}))
        (let [st (vm-state env)
              log (:vm/gesture-dispatches st)]
          (is (> (:vm/gesture-seq st) 32) "more than 32 gestures were produced")
          (is (= 32 (count log)) "log retains only the latest 32")
          (is (= (:vm/gesture-seq st) (:vm/gesture-seq (peek log))) "latest seq is retained")
          (is (apply < (map :vm/gesture-seq log)))
          (is (vm/machine-data? st)))
        (finally
          (stream/close! (:facts env))
          (stream/close! (:requests env))))))

  (testing "R3 P2.1: 1,000+ sustained gestures materialize a compact vector without SubVector backing retention"
    (let [env (start-session {:kernel :register
                              :config {:mode :window
                                       :drag-action :orbit
                                       :load-assets? false
                                       :metrics metrics}})]
      (try
        (let [[open-req] (next-reqs! env)]
          (reply! env open-req {:status :ready :metrics metrics}))
        (fact! env {:fact :earth-moon/input :epoch 0
                    :packet {:input/kind :input/pointer :phase :down :id 1 :type :mouse
                             :buttons 1 :position {:x 100 :y 100} :pressure 1.0 :time-us 30000}})
        (dotimes [i 1050]
          (fact! env {:fact :earth-moon/input :epoch 0
                      :packet {:input/kind :input/pointer :phase :move :id 1 :type :mouse
                               :buttons 1 :position {:x (+ 140 (* i 5)) :y 110}
                               :pressure 1.0 :time-us (+ 40000 (* i 1000))}}))
        (let [st (vm-state env)
              seq-n (:vm/gesture-seq st)
              log (:vm/gesture-dispatches st)]
          (is (>= seq-n 1000) "at least 1,000 gesture dispatches were produced")
          (is (= 32 (count log)) "visible log retains exactly 32 entries")
          (is (= (vec (range (- seq-n 31) (inc seq-n)))
                 (mapv :vm/gesture-seq log))
              "exact latest 32 sequence numbers are retained")
          #?(:clj
             (is (not (instance? clojure.lang.APersistentVector$SubVector log))
                 "telemetry log must be materialized into a compact PersistentVector, not a SubVector"))
          (is (vm/machine-data? st)))
        (finally
          (stream/close! (:facts env))
          (stream/close! (:requests env)))))))


(deftest glm-p2-wait-set-scan-and-semantic-template-validation
  (testing "extract-session-state scans all wait-set entries and picks highest :vm/rev"
    (let [st-old {:phase :opening :epoch 0 :serial 1 :vm/config {} :vm/rev 1}
          st-new {:phase :ready :epoch 0 :serial 2 :vm/config {} :vm/rev 5}
          machine {:halted? false
                   :wait-set [{:env {:other 1}}
                              {:regs [st-old]}
                              {:frames [{:state st-new}]}]}]
      (is (= st-new (em-vm/extract-session-state machine)))))

  (testing "lower-session rejects nil :semantic-template for :register and :stack kernels"
    (doseq [k [:register :stack]]
      (let [facts (ring! 8)
            requests (ring! 8)]
        (try
          (is (thrown-with-msg? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs js/Error)
                                #"requires :semantic-template"
                (em-vm/lower-session {:kernel k
                                      :wire {}
                                      :facts facts
                                      :requests requests
                                      :semantic-template nil})))
          (finally
            (stream/close! facts)
            (stream/close! requests)))))))
