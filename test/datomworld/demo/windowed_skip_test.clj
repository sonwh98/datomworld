(ns datomworld.demo.windowed-skip-test
  "Exercise the actual Jolt demo functions on the JVM with GPU/SDL seams."
  (:require [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing]]
            [dao.postgraphics.binary]
            [dao.postgraphics.lowering :as lower]
            [dao.postgraphics.terminal :as terminal]
            [dao.postgraphics.wgpu-renderer :as renderer]
            [dao.stream :as stream]
            [dao.stream.ringbuffer :as rb]
            [datomworld.demo.earth-moon-input]
            [datomworld.demo.earth-moon-mac :as mac]
            [datomworld.demo.earth-moon-runner :as runner]
            [datomworld.demo.earth-moon-scene]))


(defn submit!
  [& _]
  (throw (ex-info "Unexpected GPU submit" {})))


(defn run-effects!
  [& args]
  (apply submit! args))


(defn poll!
  [& _]
  (throw (ex-info "Unexpected GPU poll" {})))


(defn exit-requested?
  []
  false)


(defn delay-ms
  [_])


(defn ticks
  []
  0)


(defn c-detach
  [& _])


(defn checked
  [x]
  x)


(defn attach!
  [& _])


(defn capabilities
  [& _]
  {})


(defn readback!
  [& _])


(defn- demo-functions
  [path names]
  (let [sandbox (create-ns (gensym "windowed-skip-demo-"))]
    (binding [*ns* sandbox]
      (refer 'clojure.core)
      (doseq [[alias target] {'gpu 'datomworld.demo.windowed-skip-test
                              'sdl 'datomworld.demo.windowed-skip-test
                              'lower 'dao.postgraphics.lowering
                              'mac 'datomworld.demo.earth-moon-mac
                              'renderer 'dao.postgraphics.wgpu-renderer
                              'terminal 'dao.postgraphics.terminal
                              'binary 'dao.postgraphics.binary
                              'stream 'dao.stream
                              'rb 'dao.stream.ringbuffer
                              'runner 'datomworld.demo.earth-moon-runner
                              'em-input 'datomworld.demo.earth-moon-input
                              'scene 'datomworld.demo.earth-moon-scene}]
        (clojure.core/alias alias target))
      (intern sandbox 'config {})
      (intern sandbox 'tmp-dir "/tmp")
      (intern sandbox 'buffer! (fn [& _] 1))
      (intern sandbox 'pipeline! (fn [& _] 1))
      (intern sandbox 'textures! (fn [& _] {}))
      (intern sandbox 'dump-frame! (fn [& _]))
      (intern sandbox 'dump-oracle! (fn [& _]))
      (with-open [reader (java.io.PushbackReader. (io/reader path))]
        (loop []
          (let [form (read {:eof ::eof} reader)]
            (when-not (= ::eof form)
              (when (and (seq? form) (contains? names (second form)))
                (eval form))
              (recur))))))
    (into {} (map (fn [name] [name (ns-resolve sandbox name)]) (conj names 'textures!)))))


(def demos
  (delay
    {:base (demo-functions "demo/postgraphics_mac.jolt"
                           '#{max-retry-attempts max-consecutive-skips retryable-surface-codes present-visible!})
     :earth (demo-functions "demo/earth_moon_mac.jolt"
                            '#{max-retry-attempts max-consecutive-skips retryable-surface-codes
                               submit-present! present-frame! step! drive!})}))


(defn- invoke
  [demo name & args]
  (apply (get-in @demos [demo name]) args))


(deftest exhausted-surface-retries-skip-and-drain
  (doseq [demo [:base :earth] code [-10 -12 -13]]
    (testing (str demo " " code)
      (let [calls (atom 0) drains (atom 0) state (atom {})]
        (with-redefs-fn {(get-in @demos [demo 'max-retry-attempts]) 2
                         #'submit! (fn [& _] (swap! calls inc) (throw (ex-info "Surface unavailable" {:code code})))
                         #'poll! (fn [& _] [])
                         #'exit-requested? (fn [] (swap! drains inc) false)
                         #'renderer/encode-frame (fn [s _ _] [s [{:req/id 1}]])}
          #(is (= :skipped
                  (if (= :base demo)
                    (first (invoke demo 'present-visible! nil 0 {} {}))
                    (invoke demo 'submit-present! nil state nil 1)))))
        (is (= 3 @calls))
        (is (= 2 @drains))
        (when (= :earth demo)
          (is (= 1 (:skipped-frames @state) (:consecutive-skips @state))))))))


(deftest quit-during-retry-exits-without-counting-a-skip
  (doseq [demo [:base :earth]]
    (let [calls (atom 0) state (atom {})]
      (with-redefs [submit! (fn [& _] (swap! calls inc) (throw (ex-info "Occluded" {:code -13})))
                    exit-requested? (constantly true)
                    delay-ms (fn [_] (throw (ex-info "Quit must not wait" {})))
                    renderer/encode-frame (fn [s _ _] [s [{:req/id 1}]])]
        (is (= :exit (if (= :base demo)
                       (first (invoke demo 'present-visible! nil 0 {} {}))
                       (invoke demo 'submit-present! nil state nil 1)))))
      (is (= 1 @calls))
      (is (nil? (:skipped-frames @state))))))


(deftest fatal-errors-still-propagate
  (doseq [demo [:base :earth]]
    (let [failure (ex-info "Device lost" {:code -99})]
      (with-redefs [submit! (fn [& _] (throw failure))
                    renderer/encode-frame (fn [s _ _] [s [{:req/id 1}]])]
        (is (identical? failure
                        (try (if (= :base demo)
                               (invoke demo 'present-visible! nil 0 {} {})
                               (invoke demo 'submit-present! nil (atom {}) nil 1))
                             (catch Exception e e))))))))


(deftest retry-recovery-validates-presentation-and-resets-the-streak
  (doseq [demo [:base :earth] code [-10 -12 -13]]
    (let [calls (atom 0) drains (atom 0)
          state (atom {:skipped-frames 2 :consecutive-skips 2})]
      (with-redefs [submit! (fn [& _]
                              (when (= 1 (swap! calls inc))
                                (throw (ex-info "Transient surface failure" {:code code}))))
                    exit-requested? (fn [] (swap! drains inc) false)
                    poll! (fn [& _] [{:event :wgpu/frame-presented :req/id 1}])
                    renderer/encode-frame (fn [s _ _] [s [{:req/id 1}]])]
        (is (= :presented (if (= :base demo)
                            (first (invoke demo 'present-visible! nil 0 {} {}))
                            (invoke demo 'submit-present! nil state nil 1)))))
      (is (= 2 @calls))
      (is (= 1 @drains))
      (when (= :earth demo)
        (is (zero? (:consecutive-skips @state)))
        (is (= 2 (:skipped-frames @state)))))))


(deftest earth-skip-cap-and-presentation-validation
  (is (= 10000 @(get-in @demos [:base 'max-consecutive-skips])
         @(get-in @demos [:earth 'max-consecutive-skips])))
  (with-redefs-fn {(get-in @demos [:earth 'max-retry-attempts]) 0
                   (get-in @demos [:earth 'max-consecutive-skips]) 2
                   #'submit! (fn [& _] (throw (ex-info "Occluded" {:code -13})))}
    #(let [state (atom {})]
       (dotimes [_ 2] (is (= :skipped (invoke :earth 'submit-present! nil state nil 1))))
       (is (thrown-with-msg? clojure.lang.ExceptionInfo #"Consecutive skipped-frame cap \(2\) exhausted"
             (invoke :earth 'submit-present! nil state nil 1)))))
  (let [state (atom {:consecutive-skips 9 :skipped-frames 9})]
    (with-redefs [submit! (fn [& _]) poll! (fn [& _] [])]
      (is (thrown-with-msg? clojure.lang.ExceptionInfo #"Missing presentation fact"
            (invoke :earth 'submit-present! nil state nil 1)))
      (is (= 9 (:consecutive-skips @state))))))


(defn- ring
  []
  (:dao.stream/handle (rb/create! {:dao.stream/type rb/transport-type rb/capacity-key 64})))


(deftest earth-terminal-skips-preserve-presented-state-and-geometry
  (let [frames (ring) signals (ring)
        state (atom {:next-req 1 :last-lowered :previous})
        codes (atom [-10 -12 -13 nil])
        lowered {:passes [] :geometry-report [{:node-id :earth}]}
        binding (terminal/bind frames {:async? true :signal-handle signals :generation-id "skip-test"
                                       :present-frame! #(invoke :earth 'present-frame! nil state {} {} %)})
        cursor (:dao.stream/cursor (stream/cursor signals :dao.stream/newest))]
    (try
      (with-redefs-fn {(get-in @demos [:earth 'max-retry-attempts]) 0
                       #'lower/lower-frame (fn [& _] lowered)
                       #'mac/arenas (fn [& _] {})
                       #'mac/commands (fn [& _] nil)
                       #'submit! (fn [& _]
                                   (let [code (first @codes)]
                                     (swap! codes rest)
                                     (when code (throw (ex-info "Surface unavailable" {:code code})))))
                       #'poll! (fn [& _] [{:event :wgpu/frame-presented :req/id (dec (:next-req @state))}])}
        #(let [skipped (reduce (fn [binding _]
                                 (terminal/put-frame! frames {})
                                 (let [binding (invoke :earth 'step! binding)]
                                   (is (= :skipped (:last-outcome binding)))
                                   (is (nil? (:presented-frame-id binding)))
                                   (is (nil? (:pending-submission binding)))
                                   (is (= :previous (:last-lowered @state)))
                                   binding)) binding (range 3))
               _ (terminal/put-frame! frames {})
               shown (invoke :earth 'step! skipped)]
           (is (= :presented (:last-outcome shown)))
           (is (= 0 (:presented-frame-id shown)))
           (is (= lowered (:last-lowered @state)))
           (is (= 3 (:skipped-frames @state)))
           (is (zero? (:consecutive-skips @state)))
           (loop [cursor cursor n 0]
             (let [read (stream/next signals cursor)
                   signal (:dao.stream/value read)]
               (if (< n 3)
                 (do (is (= :dao.terminal/frame-skipped (:message/kind signal)))
                     (recur (:dao.stream/cursor read) (inc n)))
                 (do (is (= :dao.terminal/presented-geometry (:message/kind signal)))
                     (is (= 0 (:frame-id signal)))
                     (is (= (:geometry-report lowered) (:nodes signal)))))))))
      (finally (stream/close! frames) (stream/close! signals)))))


(deftest earth-driver-completes-60-occluded-frames-and-retains-quit
  (doseq [mode [:occluded :retry-exit :outer-exit]]
    (let [frames (ring) surface (atom :window) state* (atom nil)
          exits (atom 0) delays (atom 0)]
      (try
        (with-redefs-fn {(get-in @demos [:earth 'max-retry-attempts]) (if (= :retry-exit mode) 2 0)
                         (get-in @demos [:earth 'textures!]) (fn [_ state] (reset! state* state) {})
                         #'runner/frame-stream frames
                         #'runner/reset-scene! (fn [_] (terminal/put-frame! frames {}))
                         #'runner/tick! (fn [_] (terminal/put-frame! frames {}))
                         #'lower/lower-frame (fn [& _] {:passes [] :geometry-report []})
                         #'mac/arenas (fn [& _] {})
                         #'mac/commands (fn [& _] nil)
                         #'mac/pixel-oracle (fn [& _] {:pass? true :hemisphere true :texture-tint true})
                         #'attach! (fn [& _] (reset! surface :offscreen))
                         #'submit! (fn [& _]
                                     (when (= :window @surface)
                                       (throw (ex-info "Occluded" {:code -13}))))
                         #'poll! (fn [& _]
                                   [{:event :wgpu/surface-reconfigured :surface-format 1}
                                    {:event :wgpu/frame-presented
                                     :req/id (dec (get (when-let [s @state*] @s) :next-req 1))}])
                         #'exit-requested? (fn []
                                             (let [n (swap! exits inc)]
                                               (or (= :outer-exit mode)
                                                   (and (= :retry-exit mode) (= n 2)))))
                         #'delay-ms (fn [_]
                                      (when (> (swap! delays inc) 65)
                                        (throw (ex-info "Quit was lost; driver kept waiting" {}))))}
          #(let [output (with-out-str (invoke :earth 'drive! nil 60 (= :occluded mode)))
                 summary (re-find #"EARTH_MOON_MAC frames=.*" output)]
             (if (= :occluded mode)
               (do (is (re-find #"frames=60 presented=0 skipped=60 occluded=60" summary))
                   (println "STUBBED_GPU_SDL" summary))
               (is (re-find #"frames=0 presented=0 skipped=0 occluded=0" summary)))))
        (finally (stream/close! frames))))))
