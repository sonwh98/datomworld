(ns demo.postgraphics-input-check
  "JVM/pinned-Jolt regression gate. Native driver calls are replaced explicitly;
   this checks control flow and command bytes, not GPU presentation/readback.
   clojure -M demo/postgraphics_input_check.cljc
   jolt -Srepro -M:jolt demo/postgraphics_input_check.cljc"
  (:require [dao.postgraphics.binary :as binary]
            [dao.host.bytes :as bytes]
            [dao.sdl3.events :as sdl-events]
            [dao.postgraphics.lowering :as lower]
            [dao.postgraphics.wgpu-renderer :as renderer]
            [dao.postgraphics.raster :as raster]
            [datomworld.demo.window-resize :as resize]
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


(intern 'demo.input-gui-native-stubs 'run-effects!
        (fn [& args] (apply (ns-resolve 'demo.input-gui-native-stubs 'submit!) args)))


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
            mac-outcome (with-redefs [renderer/encode-frame (fn [st _ _] [st [{:req/id 1}]])
                                      gpu/poll! (fn [_ _] [])]
                          (first (present-visible! :ctx 0 {} {})))]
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


;; Each surface retry must give the host an opportunity to recognize exit.
(doseq [code [-10 -12 -13]
        [kind scancode] [[256 0] [528 0] [768 41]]]
  (let [attempts (atom 0) exits (atom 0) delays (atom 0)
        exit-bytes (binary/frozen (concat (binary/u32 kind) (repeat 20 0)
                                          (binary/u32 scancode) (repeat 100 0)))
        host (assoc (headless-host)
                    :exit-requested? (fn []
                                       (and (= 2 (swap! exits inc))
                                            (sdl-events/exit-requested? exit-bytes)))
                    :delay-ms (fn [_] (swap! delays inc)))
        base (assoc (input/initial ((:metrics host))) :pending [] :next-req 10 :host host)]
    (intern 'demo.input-gui-native-stubs 'submit!
            (fn [_ _] (swap! attempts inc) (throw (ex-info "retry" {:code code}))))
    (intern 'demo.input-gui-native-stubs 'poll!
            (fn [_ _] (throw (ex-info "Exit must not poll a presentation" {}))))
    (let [st (present! :ctx base)]
      (input/check! (and (:quit? st) (= :exit (:last-outcome st))
                         (= 2 @attempts) (= 2 @exits) (= 1 @delays)
                         (= (:ids base) (:ids st)) (empty? (:pending st)))
                    "Retry storm did not stop promptly on exit" {:code code}))
    ;; A second independent retry exit occurs during resize-before-input!.
    (reset! attempts 0) (reset! exits 0) (reset! delays 0)
    (let [st (reduce (partial native-input! :ctx) base
                     (repeat 2 {:input/kind :input/keyboard :scancode 44 :keycode 32
                                :keymods 0 :down? true :metrics (assoc (:metrics base) :pixel-width 1000)}))]
      (input/check! (and (:quit? st) (= 2 @attempts) (empty? (:pending st))
                         (= (:key-seq base) (:key-seq st)))
                    "Input was admitted after a retry exit during resize" {:code code}))))


;; A non-scripted window run must finish at --frames, even after a skip.
;; A fallback quit makes the pre-fix infinite-loop defect fail finitely.
(let [attempts (atom 0) presentations (atom 0) drains (atom 0) req (atom nil)
      host (assoc (headless-host) :headless? false :surface-kind 1
                  :drain-input! (fn [masks]
                                  {:events (if (> (swap! drains inc) 5) [{:input/kind :input/quit}] [])
                                   :button-masks masks :polls 1}))]
  (intern 'demo.input-gui-native-stubs 'submit!
          (fn [_ commands]
            (if (<= (swap! attempts inc) (inc input/max-retry-attempts))
              (throw (ex-info "occluded" {:code -13}))
              (do (swap! presentations inc)
                  (reset! req (:req/id (binary/decode-commands commands)))))))
  (intern 'demo.input-gui-native-stubs 'poll!
          (fn [_ _] (if @req [{:event :wgpu/frame-presented :req/id @req}] [])))
  (drive! :ctx host 2 false)
  (input/check! (and (= 2 @presentations) (= 3 @drains))
                "Non-scripted frame budget was ignored or consumed by a skip"
                {:presentations @presentations :drains @drains}))


(println "INPUT_GUI_DRIVER_CHECK PASS native-calls=stubbed command-bytes retries fatal-errors missing-fact initial-skip script-skip headless-60 no-sdl real-close-abort retry-exit frames-without-auto-close")
