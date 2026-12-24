(ns demo.postgraphics-input-check
  "JVM/pinned-Jolt regression gate. Check portable input and SDL decoding.
   clojure -M demo/postgraphics_input_check.cljc
   jolt -Srepro -M:jolt demo/postgraphics_input_check.cljc"
  (:require [datomworld.demo.payload :as binary]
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


;; Each surface retry must give the host an opportunity to recognize exit.
(doseq [code [-10 -12 -13]
        [kind scancode] [[256 0] [528 0] [768 41]]]
  (let [attempts (atom 0) exits (atom 0) delays (atom 0)
        exit-bytes (binary/frozen (concat (binary/u32 kind) (repeat 20 0)
                                          (binary/u32 scancode) (repeat 100 0)))
        host (assoc {:metrics (constantly {:pixel-width 800 :pixel-height 600 :dpi-scale 1.0})}
                    :exit-requested? (fn []
                                       (and (= 2 (swap! exits inc))
                                            (sdl-events/exit-requested? exit-bytes)))
                    :delay-ms (fn [_] (swap! delays inc)))
        base (assoc (input/initial ((:metrics host))) :pending [] :next-req 10 :host host)
        ctx {:configure! identity
             :submit! (fn [& _] (swap! attempts inc) (throw (ex-info "retry" {:code code})))}]
    (let [st (input/present! ctx base)]
      (input/check! (and (:quit? st) (= :exit (:last-outcome st))
                         (= 2 @attempts) (= 2 @exits) (= 1 @delays)
                         (= (:ids base) (:ids st)) (empty? (:pending st)))
                    "Retry storm did not stop promptly on exit" {:code code}))
    ;; A second independent retry exit occurs during resize-before-input!.
    (reset! attempts 0) (reset! exits 0) (reset! delays 0)
    (let [st (reduce (partial input/native-input! ctx) base
                     (repeat 2 {:input/kind :input/keyboard :scancode 44 :keycode 32
                                :keymods 0 :down? true :metrics (assoc (:metrics base) :pixel-width 1000)}))]
      (input/check! (and (:quit? st) (= 2 @attempts) (empty? (:pending st))
                         (= (:key-seq base) (:key-seq st)))
                    "Input was admitted after a retry exit during resize" {:code code}))))


(let [attempts (atom 0) drains (atom 0)
      host {:metrics (constantly {:pixel-width 800 :pixel-height 600 :dpi-scale 1.0})
            :ticks (constantly 0) :delay-ms (fn [_]) :exit-requested? (constantly false)
            :drain-input! (fn [masks]
                            {:events (if (> (swap! drains inc) 5) [{:input/kind :input/quit}] [])
                             :button-masks masks :polls 1})}
      initial (assoc (input/open-runtime! (input/initial ((:metrics host)))) :next-req 1 :host host)
      ctx {:submit! (fn [& _]
                      (when (<= (swap! attempts inc) (inc input/max-retry-attempts))
                        (throw (ex-info "occluded" {:code -13}))))}]
  (try
    (let [[st rendered] (input/drive-frames! ctx host initial 2 false nil)]
      (input/check! (and (= 2 rendered) (= 3 @drains) (= 1 (:skipped-frames st)))
                    "Skip consumed frame budget" {}))
    (doseq [kind [256 528]]
      (let [raw (sdl-events/decode-input (binary/frozen (concat (binary/u32 kind) (repeat 124 0)))
                                         ((:metrics host)) 0 0)
            [st n] (input/drive-frames! ctx (assoc host :drain-input! (fn [_] {:events [raw] :polls 1}))
                                         initial 60 true nil)]
        (input/check! (and (:quit? st) (zero? n) (= kind (get-in st [:quit-event :sdl/type])))
                      "Close event lost" {:kind kind})))
    (finally (input/close-runtime! initial))))


(println "INPUT_GUI_DRIVER_CHECK PASS retry-exit frame-budget close")
