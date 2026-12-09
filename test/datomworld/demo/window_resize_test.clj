(ns datomworld.demo.window-resize-test
  (:require [clojure.test :refer [deftest is]]
            [dao.postgraphics.binary :as b]
            [dao.sdl3.events :as events]
            [datomworld.demo.window-resize :as resize]
            [datomworld.demo.earth-moon-scene :as earth]
            [dao.postgraphics.lowering :as lower]
            [dao.postgraphics.wgpu-renderer :as renderer]
            [datomworld.demo.earth-moon-mac :as mac]))


(def old {:pixel-width 800 :pixel-height 600 :dpi-scale 1.0})
(def large {:pixel-width 1200 :pixel-height 800 :dpi-scale 2.0})


(deftest window-event-layout-and-physical-metrics
  (doseq [[kind unit] [[518 :window] [519 :pixel]]]
    (let [blob (b/frozen (concat (b/u32 kind) (b/u32 528) (b/uint 8 123456000)
                                 (b/u32 7) (b/u32 600) (b/u32 400) (repeat 100 0)))
          event (events/decode-input blob large 0 0)]
      (is (= :input/resize (:input/kind event)))
      (is (= [600 400 unit] [(:width event) (:height event) (:size-unit event)]))
      (is (= [7 123456] [(:sdl/window-id event) (:time-us event)]))
      (is (= large (resize/event-metrics old event)))
      (is (false? (events/exit-requested? blob)))))
  (is (= old (resize/event-metrics old {:metrics (assoc old :pixel-height 0)}))))


(deftest resize-flag-validation
  (is (nil? (resize/resize-at ["--frames" "20"])))
  (is (= [3 1200 800] (resize/resize-at ["--resize-at" "3" "1200" "800"])))
  (doseq [args [["--resize-at"] ["--resize-at" "-1" "12" "12"]
                ["--resize-at" "1" "0" "12"] ["--resize-at" "x" "12" "12"]]]
    (is (thrown? Exception (resize/resize-at args)))))


(deftest live-extent-controls-centering-and-camera
  (let [scene (resize/overlay-scene large)
        rect (:rect (second scene))]
    (is (= [400 250 400 300] rect))
    (is (= [600 730] (:position (nth scene 4))))
    (is (= [1200 800] (:viewport-size (resize/config large {})))))
  (let [frame (earth/frame-from-seconds 0 {})
        a (lower/lower-frame frame (resize/config old {}))
        b (lower/lower-frame frame (mac/viewport-config large {}))
        draw #(first (filter :mvp (mapcat :draws (:passes %))))]
    (is (not= (:mvp (draw a)) (:mvp (draw b))))))


;; Compile every edited native driver function on the JVM. Native calls are
;; explicit stubs; this proves Clojure control flow, never SDL/GPU behavior.
(binding [*ns* *ns*] (load-file "demo/postgraphics_input.cljc"))
(alias 'input 'demo.postgraphics-input)


(defn- compile-driver
  [path]
  (let [forms (read-string (str "[" (slurp path) "]"))
        sandbox (create-ns (gensym "resize-driver-"))
        native (create-ns (gensym "resize-native-"))
        native-aliases '#{gpu sdl ffi file scheme}
        requires (rest (first (filter #(and (seq? %) (= :require (first %))) (first forms))))]
    (doseq [sym (filter #(and (symbol? %) (contains? native-aliases (some-> % namespace symbol)))
                        (tree-seq coll? seq forms))]
      (intern native (symbol (name sym)) (fn [& _] nil)))
    (binding [*ns* sandbox]
      (refer 'clojure.core)
      (doseq [[target _ alias] requires]
        (if (contains? native-aliases alias)
          (clojure.core/alias alias (ns-name native))
          (do (require target) (clojure.core/alias alias target))))
      (clojure.core/alias 'input 'demo.postgraphics-input)
      ;; FFI declarations can be nested in platform guards; stub them all
      ;; without evaluating the guards or loading native libraries on the JVM.
      (doseq [form (tree-seq coll? seq forms)
              :when (and (seq? form) (= 'ffi/defcfn (first form)))]
        (intern sandbox (second form) (fn [& _] nil)))
      (doseq [form forms :when (and (seq? form) (contains? '#{def defn defn-} (first form)))]
        (eval form)))
    {:ns sandbox :native native}))


(def drivers
  (delay (into {} (for [[key path] [[:sdl "src/jolt/dao/sdl3/sdl3.jolt"]
                                    [:base "demo/postgraphics_mac.jolt"]
                                    [:earth "demo/earth_moon_mac.jolt"]
                                    [:input "demo/postgraphics_input.jolt"]]]
                    [key (compile-driver path)]))))


(defn- driver-var
  [driver sym]
  (ns-resolve (get-in @drivers [driver :ns]) sym))


(defn- native-var
  [driver sym]
  (ns-resolve (get-in @drivers [driver :native]) sym))


(deftest edited-native-functions-compile
  (doseq [[driver sym] [[:sdl 'resize-window!] [:sdl 'drain-window!]
                        [:base 'main!] [:earth 'main!] [:input 'main!]]]
    (is (fn? @(driver-var driver sym)))))


(deftest coordinate-space-and-geometry-precede-resized-pointer
  (let [st (assoc (input/initial old) :pending [])
        resized (input/presented st large)
        pointer {:input/kind :input/pointer :phase :hover :id 0 :type :mouse
                 :buttons 0 :position {:x 900.0 :y 100.0}}
        st (input/admit resized pointer)
        blocked (input/flush! st (constantly {:dao.stream/outcome :dao.stream/full}))
        [coordinate geometry packet] (map :runtime/value (:pending blocked))]
    (is (= [:terminal :geometry :pointer] (mapv :runtime/source (:pending blocked))))
    (is (= :dao.terminal/coordinate-space-change (:message/kind coordinate)))
    (is (= 1 (:old-coordinate-space-id coordinate)))
    (is (= {:width 600.0 :height 400.0} (:viewport coordinate)))
    (is (= 2 (:coordinate-space-id coordinate) (:coordinate-space-id geometry) (:coordinate-space-id packet))))
  (let [st (-> (input/initial old) (assoc :pending []) (input/presented large)
               (input/admit {:input/kind :input/pointer :phase :hover :id 0 :type :mouse
                             :buttons 0 :position {:x 900.0 :y 100.0}}))
        packet (:runtime/value (last (:pending st)))]
    (is (= {:x 450.0 :y 350.0} (get-in packet [:samples 0 :position])))))


(deftest failed-resize-defers-pointer-until-presentation
  (let [base (assoc (input/initial old) :pending [] :next-req 10
                    :host {:exit-requested? (constantly false) :delay-ms (fn [_])})
        raw {:input/kind :input/pointer :phase :hover :id 0 :buttons 0 :keymods 0
             :position {:x 900.0 :y 100.0} :metrics large}
        invoke (fn [sym & args] (apply @(driver-var :input sym) args))
        calls (atom [])]
    (with-redefs-fn {(native-var :input 'c-resize) (fn [_ w h] (swap! calls conj [w h]))
                     (native-var :input 'checked) identity
                     (native-var :input 'copy-in) (fn [& _])
                     (native-var :input 'f32-bits) #(Float/floatToIntBits (float %))
                     (driver-var :input 'config) {:f32-bits #(Float/floatToIntBits (float %))}
                     #'input/max-retry-attempts 0
                     (native-var :input 'submit!) (fn [& _] (throw (ex-info "Occluded" {:code -13})))
                     #'input/pump! identity}
      #(let [st (invoke 'native-input! nil base raw)]
         (is (= [[1200 800]] @calls))
         (is (= old (:metrics st)))
         (is (= large (:pending-metrics st)))
         (is (= [raw] (:deferred-input st)))
         (is (empty? (:pending st)))
         (with-redefs-fn {(native-var :input 'submit!) (fn [& _])
                          (native-var :input 'poll!) (fn [& _] [{:event :wgpu/frame-presented :req/id (:next-req st)}])}
           (fn []
             (let [shown (invoke 'native-input! nil (assoc st :deferred-input []) raw)]
               (is (= large (:metrics shown)))
               (is (nil? (:pending-metrics shown)))
               (is (= [:terminal :geometry :pointer] (mapv :runtime/source (:pending shown)))))))))))


(deftest retry-drain-retains-resize-and-button-state
  (let [raw {:input/kind :input/resize :metrics large}
        st (assoc (input/initial old) :pending [] :next-req 1
                  :host {:retry-drain! (fn [_] {:events [raw] :button-masks {7 1} :polls 2})})]
    (with-redefs-fn {(driver-var :input 'write-scene!) (fn [& _])
                     (driver-var :input 'config) {:f32-bits #(Float/floatToIntBits (float %))}
                     (native-var :input 'submit!) (fn [& _] (throw (ex-info "Occluded" {:code -13})))}
      #(let [st (@(driver-var :input 'present!) nil st)]
         (is (= :skipped (:last-outcome st)))
         (is (= [raw] (get-in st [:retry-drained :events])))
         (is (= {7 1} (get-in st [:retry-drained :button-masks])))
         (is (= old (:metrics st)))))))


(deftest scripted-input-resize-uses-live-viewport-once
  (let [metrics (atom old) queued (atom []) sizes (atom []) commands (atom []) req (atom nil)
        host {:surface-kind 1 :headless? false :handle-blob (b/frozen [])
              :metrics #(deref metrics) :ticks (constantly 0) :delay-ms (fn [_])
              :resize-window! (fn [w h]
                                (swap! sizes conj [w h]) (reset! metrics large)
                                (reset! queued [{:input/kind :input/resize :metrics large}]))
              :drain-input! (fn [masks]
                              (let [events @queued] (reset! queued [])
                                   {:events events :button-masks masks :polls 1}))}]
    (with-redefs-fn {(driver-var :input 'config) {:f32-bits #(Float/floatToIntBits (float %))}
                     (native-var :input 'checked) identity
                     (native-var :input 'copy-in) (fn [& _])
                     (native-var :input 'submit!) (fn [_ data]
                                                    (let [decoded (b/decode-commands data)]
                                                      (swap! commands conj decoded)
                                                      (reset! req (:req/id decoded))))
                     (native-var :input 'poll!) (fn [& _] (if @req [{:event :wgpu/frame-presented :req/id @req}] []))}
      #(let [st (@(driver-var :input 'drive!) nil host 3 false [1 600 400])
             viewports (for [command @commands record (:records command)
                             :when (= :viewport (:op record))] [(:w record) (:h record)])]
         (is (= [[600 400]] @sizes))
         (is (= large (:metrics st)))
         (is (= 2 (get-in st [:ids :coordinate-space-id])))
         (is (= [1200.0 800.0] (last viewports)))
         (is (= [800.0 600.0] (first viewports)))))))


(deftest postgraphics-retry-returns-resize-before-reencoding
  (let [state {:metrics old :window-poll #(assoc % :observed-metrics large :exit? false)}]
    (with-redefs-fn {#'renderer/encode-frame (fn [st _ _] [st [{:req/id 1}]])
                     (native-var :base 'run-effects!) (fn [& _] (throw (ex-info "Occluded" {:code -13})))}
      #(let [[outcome st] (@(driver-var :base 'present-visible!) nil 1 state {})]
         (is (= :resized outcome))
         (is (= large (:observed-metrics st)))))
    (let [calls (atom [])]
      (with-redefs-fn {(native-var :base 'c-resize) (fn [_ w h] (swap! calls conj [:resize w h]))
                       (native-var :base 'checked) identity
                       (native-var :base 'poll!) (fn [& _] [{:event :wgpu/surface-reconfigured :surface-format 1}])
                       #'lower/lower-frame (fn [scene config] (swap! calls conj [:lower (:viewport-size config)]) scene)}
        #(let [st (@(driver-var :base 'configure!) nil state large)]
           (is (= [[:resize 1200 800] [:lower [1200 800]]] @calls))
           (is (= large (:metrics st)))
           (is (= [1200 800] (get-in st [:config :viewport-size]))))))))
