(ns demo.postgraphics-input-check
  "JVM/pinned-Jolt regression gate. Native driver calls are replaced explicitly;
   this checks control flow and command bytes, not GPU presentation/readback.
   clojure -M demo/postgraphics_input_check.cljc
   jolt -Srepro -M:jolt demo/postgraphics_input_check.cljc"
  (:require [dao.postgraphics.binary :as binary]
            [dao.host.bytes :as bytes]
            [dao.sdl3.events :as sdl-events]
            #?(:jolt [jolt.scheme :as scheme])))


(load-file "demo/postgraphics_input.cljc")
(in-ns 'demo.postgraphics-input-check)
(alias 'input 'demo.postgraphics-input)


(def config
  {:f32-bits #?(:jolt (scheme/eval-string "(lambda (x) (let ([b (make-bytevector 4)]) (bytevector-ieee-single-set! b 0 (inexact x) (endianness little)) (bytevector-u32-ref b 0 (endianness little))))")
                :clj (fn [x] (Float/floatToRawIntBits (float x))))})


(input/self-check!)
(input/extraction-check! sdl-events/decode-input config)


;; Poison the reserved and data fields: none is a window-event subtype.
(doseq [kind (concat [256 259 260] (range 514 539))]
  (let [b (binary/frozen (concat (binary/u32 kind) (binary/u32 256)
                                 (binary/uint 8 123456000) (binary/u32 7)
                                 (binary/u32 528) (binary/u32 41) (repeat 100 0)))]
    (input/check! (= (contains? #{256 528} kind) (sdl-events/exit-requested? b))
                  "Window shell misread a close request" {:type kind})))


(create-ns 'demo.input-gui-native-stubs)
(alias 'gpu 'demo.input-gui-native-stubs)
(alias 'sdl 'demo.input-gui-native-stubs)
(def driver-forms (read-string (str "[" (slurp "demo/postgraphics_input.jolt") "]")))
(def mac-forms (read-string (str "[" (slurp "demo/postgraphics_mac.jolt") "]")))
(def sdl-forms (read-string (str "[" (slurp "src/jolt/dao/sdl3/sdl3.jolt") "]")))


(doseq [sym (filter #(and (symbol? %) (contains? #{"gpu" "sdl"} (namespace %)))
                    (tree-seq coll? seq (concat driver-forms mac-forms sdl-forms)))]
  (intern 'demo.input-gui-native-stubs (symbol (name sym)) (fn [& _] nil)))


(intern 'demo.input-gui-native-stubs 'f32-bits (:f32-bits config))
(intern 'demo.input-gui-native-stubs 'assert-layout! (fn [_] 1))
(doseq [form (filter #(and (seq? %) (contains? #{'def 'defn} (first %))) mac-forms)] (eval form))
(doseq [form (filter #(and (seq? %) (contains? #{'def 'defn} (first %))) driver-forms)] (eval form))


(let [metrics {:pixel-width 800 :pixel-height 600 :dpi-scale 2.0}
      resized {:pixel-width 1000 :pixel-height 750 :dpi-scale 2.0}
      base (assoc (input/initial metrics) :pending [] :next-req 10 :host (headless-host))]
  (doseq [code [-10 -12 -13]]
    (let [attempts (atom 0)]
      (intern 'demo.input-gui-native-stubs 'submit!
              (fn [_ _] (swap! attempts inc) (throw (ex-info "surface retryable" {:code code}))))
      (intern 'demo.input-gui-native-stubs 'poll!
              (fn [_ _] (throw (ex-info "poll! must not run on skipped frame" {:code code}))))
      (let [st (present! :ctx base)
            after-resize (resize-before-input! :ctx base resized)
            mac-outcome (present-visible! :ctx 0)]
        (input/check! (and (= (* 3 (inc input/max-retry-attempts)) @attempts)
                           (= :skipped (:last-outcome st) (:last-outcome after-resize) mac-outcome)
                           (= 1 (:skipped-frames st) (:consecutive-skips st))
                           (= (:ids base) (:ids st) (:ids after-resize))
                           (= metrics (:metrics st) (:metrics after-resize))
                           (empty? (:pending st)) (empty? (:pending after-resize))
                           (= (+ 10 (inc input/max-retry-attempts)) (:next-req st)))
                      "Driver exhausted-retry transition differs" {:code code}))))
  (intern 'demo.input-gui-native-stubs 'submit! (fn [_ _] (throw (ex-info "fatal" {:code -8}))))
  (input/check! (try (present! :ctx base) false (catch Exception e (= -8 (:code (ex-data e)))))
                "Fatal GPU errors must propagate" {})
  (intern 'demo.input-gui-native-stubs 'submit! (fn [_ _] nil))
  (intern 'demo.input-gui-native-stubs 'poll! (fn [_ _] []))
  (input/check! (try (present! :ctx base) false
                     (catch Exception e (= "Missing presentation fact" (ex-message e))))
                "Successful submit without presentation fact was accepted" {}))


;; Exercise the full driver loop: initial acquisition skip, scripted acquisition
;; skip, recovery, and exactly 60 successful presentations. Use actual commands.
(let [attempts (atom 0) req (atom nil) presented (atom 0) proof (atom nil)
      attaches (atom [])
      per-frame (inc input/max-retry-attempts)
      skip? (fn [n] (or (<= n per-frame) (<= (+ per-frame 2) n (+ (* 2 per-frame) 1))))]
  (intern 'demo.input-gui-native-stubs 'attach! (fn [_ kind w h blob]
                                                  (swap! attaches conj [kind w h (bytes/length blob)])))
  (intern 'demo.input-gui-native-stubs 'submit!
          (fn [_ commands]
            (let [n (swap! attempts inc)]
              (if (skip? n) (throw (ex-info "occluded" {:code -13}))
                  (do (reset! req (:req/id (binary/decode-commands commands)))
                      (swap! presented inc))))))
  (intern 'demo.input-gui-native-stubs 'poll!
          (fn [_ _] (if @req [{:event :wgpu/frame-presented :req/id @req}] [])))
  (intern 'demo.postgraphics-input-check 'pixel-check!
          (fn [_ st before after metrics]
            (reset! proof [(:gate st) before after metrics])
            (input/check! (and (= 60 (get-in st [:gate :presentations]))
                               (= 2 (:skipped-frames st))
                               (= {:x 200.0 :y 150.0} (:center before))
                               (= {:x 400.0 :y 300.0} (:center after))
                               (= 1 (:color-index after)) (= 4 (:pointer-events after)))
                          "Driver lost scripted scene or consumed skips" {:gate (:gate st)})
            {:rect-moved true :clear-toggled true :pass? true}))
  (with-out-str (drive! :ctx (headless-host) 60 true))
  (input/check! (and (= 60 @presented) (= [[2 800 600 0]] @attaches) @proof)
                "Headless driver did not use SURF_HEADLESS with empty handle" {})
  ;; main! must choose headless without requiring or opening SDL.
  (reset! attempts 0) (reset! req nil) (reset! presented 0) (reset! attaches [])
  (with-out-str (main! ["--headless" "--frames" "60"]))
  (input/check! (and (= 60 @presented) (= [[2 800 600 0]] @attaches)
                     (nil? (find-ns 'dao.sdl3.sdl3)))
                "Headless main loaded SDL or failed to auto-close" {}))


(doseq [kind [256 528]]
  (let [metrics {:pixel-width 800 :pixel-height 600 :dpi-scale 1.0}
        raw (sdl-events/decode-input
              (binary/frozen (concat (binary/u32 kind) (repeat 124 0))) metrics 0 0)
        host (assoc (headless-host) :headless? false :surface-kind 1
                    :drain-input! (fn [masks] {:events [raw] :button-masks masks :polls 2}))]
    (input/check! (try (drive! :ctx host 60 true) false
                       (catch Exception e
                         (and (= "Window closed before scripted gate finished" (ex-message e))
                              (= kind (get-in (ex-data e) [:quit-event :sdl/type]))
                              (zero? (:frames (ex-data e))))))
                  "Real close/quit was ignored or lost its diagnostic" {:type kind})))


(println "INPUT_GUI_DRIVER_CHECK PASS native-calls=stubbed command-bytes retries fatal-errors missing-fact initial-skip script-skip headless-60 no-sdl real-close-abort")
