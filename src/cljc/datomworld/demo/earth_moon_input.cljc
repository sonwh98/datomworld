(ns datomworld.demo.earth-moon-input
  "Portable dao.gui.event playback controller for the Earth/Moon demo.
   Shared across JVM, Web, Flutter, and Jolt (macOS/Windows):
   - Horizontal drag (:dao.gui.event/pan) scrubs simulated time forwards/backwards
   - Tap/click (:dao.gui.event/tap) or Space toggles play/pause
   - Left/Right arrows play backwards/forwards; Up/Down adjust speed (0.25x..4x)
   - R resets to t=0, 1.0x forward, playing"
  (:require [clojure.string :as string]
            [dao.gui.event :as event]
            [dao.stream :as stream]
            [dao.stream.ringbuffer :as rb]
            [datomworld.demo.earth-moon-scene :as scene]))


(def surface-node ::earth-moon-surface)
(def focus-id ::earth-moon-focus)
(def profile-id 1)
(def queue-limit 64)
(def scrub-seconds-per-width 12.0)
(def min-rate 0.25)
(def max-rate 4.0)

(def ^:private focus-command
  {:subscription/op :focus/set
   :focus/id focus-id
   :node-id surface-node})


(def initial-playback
  {:seconds 0.0
   :rate 1.0
   :animating? true
   :scrubbing? false})


(def profile-thresholds
  {:motion/slop 10.0
   :tap/max-duration-us 350000
   :multi-tap/max-delay-us 300000
   :multi-tap/slop 100.0
   :long-press/delay-us 500000
   :swipe/min-distance 48.0
   :swipe/max-duration-us 500000
   :swipe/min-velocity 500.0
   :fling/min-velocity 50.0
   :fling/max-velocity 8000.0
   :velocity/window-us 100000
   :edge/width 20.0
   :pressure/start-threshold 0.5
   :pressure/release-threshold 0.5})


(def scancode->code
  {21 :key-r
   41 :escape
   44 :space
   79 :arrow-right
   80 :arrow-left
   81 :arrow-down
   82 :arrow-up
   225 :shift-left
   229 :shift-right})


(def handled-codes
  #{:space :arrow-left :arrow-right :arrow-up :arrow-down :key-r})


(defn browser-code
  "KeyboardEvent.code (\"ArrowLeft\", \"KeyR\") -> portable keyword (:arrow-left, :key-r)."
  [code]
  (-> (str code)
      (string/replace #"([a-z0-9])([A-Z])" "$1-$2")
      string/lower-case
      keyword))


(defn logical-key
  "Carry a logical key only when it is a single printable character."
  [k]
  (when (and (string? k) (= 1 (count k))) k))


(defn- abs-d
  [x]
  (let [d (double x)]
    (if (< d 0.0) (- d) d)))


(defn- clamp-rate
  [r]
  (let [sign (if (neg? (double r)) -1.0 1.0)
        mag (max min-rate (min max-rate (abs-d r)))]
    (* sign mag)))


(defn viewport
  [{:keys [pixel-width pixel-height dpi-scale]}]
  (let [scale (double (or dpi-scale 1.0))
        w (max 1.0 (/ (double (or pixel-width 800)) scale))
        h (max 1.0 (/ (double (or pixel-height 600)) scale))]
    {:width w :height h}))


(defn logical-position
  [metrics {:keys [x y]}]
  (let [scale (double (or (:dpi-scale metrics) 1.0))
        {:keys [height]} (viewport metrics)]
    {:x (/ (double x) scale)
     :y (- height (/ (double y) scale))}))


(defn modifiers
  [bits]
  (into #{} (keep (fn [[mask code]] (when (pos? (bit-and (or bits 0) mask)) code)))
        [[3 :shift] [192 :control] [768 :alt] [3072 :meta] [4096 :num-lock] [8192 :caps-lock]]))


(defn pointer-buttons
  "SDL left/middle/right -> portable primary/secondary/auxiliary bits."
  [buttons]
  (let [b (or buttons 0)]
    (bit-or (bit-and b (bit-not 6))
            (bit-shift-left (bit-and b 2) 1)
            (bit-shift-right (bit-and b 4) 1))))


(defn native-packet
  "Normalize SDL/Win32 decoded event maps into portable dao.gui.event input packets."
  [{:keys [input/kind scancode keycode keymods down? repeat? position buttons time-us id] :as raw}]
  (case kind
    :input/keyboard
    {:input/kind :input/keyboard
     :phase (if down? :down :up)
     :code (get scancode->code scancode (keyword (str "scancode-" scancode)))
     :logical #?(:cljd nil
                 :default (when (and keycode (<= 32 keycode 126)) (str (char keycode))))
     :location (case scancode 225 :left 229 :right :standard)
     :modifiers (modifiers keymods)
     :repeat? (boolean repeat?)
     :time-us time-us}
    :input/pointer
    {:input/kind :input/pointer
     :phase (:phase raw)
     :id id
     :type :mouse
     :buttons (pointer-buttons buttons)
     :position position
     :pressure 0.0
     :modifiers (modifiers keymods)
     :time-us time-us}
    raw))


(defn presented-geometry
  [generation-id frame-id coordinate-space-id {:keys [width height]}]
  {:message/kind :dao.terminal/presented-geometry
   :generation-id generation-id
   :frame-id frame-id
   :coordinate-space-id coordinate-space-id
   :nodes [{:node-id surface-node
            :interaction/path
            [{:node-id surface-node
              :recognizers [{:recognizer/id [surface-node ::scrub]
                             :gesture/kind :pan
                             :machine :dao.gui.event/pan
                             :config {:contacts {:min 1 :max 1}
                                      :axis :free
                                      :start-at :slop
                                      :slop 10.0
                                      :contact-loss :end
                                      :join-after-accept false}
                             :arena {:priority 0
                                     :mode :exclusive
                                     :coexistence/group nil}}
                            {:recognizer/id [surface-node ::toggle]
                             :gesture/kind :tap
                             :machine :dao.gui.event/tap
                             :config {:count 1
                                      :max-duration-us 350000
                                      :slop 10.0
                                      :max-delay-us 300000
                                      :multi-tap-slop 100.0
                                      :contacts {:min 1 :max 1}
                                      :contact-loss :end}
                             :arena {:priority 0
                                     :mode :exclusive
                                     :coexistence/group nil}}]
              :touch-action :none}]
            :touch-action :none
            :regions [{:bounds {:x 0.0 :y 0.0 :width width :height height}
                       :paint-order 0}]}]})


(defn- boot-values
  [{:keys [generation-id frame-id coordinate-space-id]} vp]
  [{:runtime/source :terminal
    :runtime/value {:message/kind :dao.terminal/coordinate-space-change
                    :generation-id generation-id
                    :coordinate-space-id coordinate-space-id
                    :viewport vp}}
   {:runtime/source :geometry
    :runtime/value (presented-geometry generation-id frame-id coordinate-space-id vp)}
   {:runtime/source :profile
    :runtime/value {:message/kind :dao.terminal/input-profile
                    :generation-id generation-id
                    :profile-id profile-id
                    :capabilities #{:touch :mouse :stylus :keyboard}
                    :thresholds profile-thresholds}}
   {:runtime/source :subscription
    :runtime/value {:subscription/op :add
                    :subscription/id "earth-moon-pan"
                    :subscriber/id ::controller
                    :node-id surface-node
                    :event-kind :pan
                    :gesture/phases #{:recognized :start :update :end :cancel}}}
   {:runtime/source :subscription
    :runtime/value {:subscription/op :add
                    :subscription/id "earth-moon-tap"
                    :subscriber/id ::controller
                    :node-id surface-node
                    :event-kind :tap
                    :gesture/phases #{:recognized}}}
   {:runtime/source :subscription
    :runtime/value {:subscription/op :add
                    :subscription/id "earth-moon-keyboard"
                    :subscriber/id ::controller
                    :node-id surface-node
                    :event-kind :keyboard
                    :keyboard/phases #{:down :up :cancel}}}
   {:runtime/source :subscription
    :runtime/value focus-command}])


(defn- enqueue
  [st source value requested-us]
  (let [time-us (max (inc (:time-us st)) (long (or requested-us 0)))
        seq-no (inc (:runtime-seq st))]
    (-> st
        (assoc :runtime-seq seq-no :time-us time-us)
        (update :pending conj {:runtime/source source
                               :runtime/value value
                               :runtime/seq seq-no
                               :runtime/time-us time-us}))))


(defn- enqueue-values
  [st values]
  (reduce (fn [s v] (enqueue s (:runtime/source v) (:runtime/value v) nil)) st values))


(defn initial
  [metrics]
  (let [vp (viewport metrics)
        st {:metrics metrics
            :ids {:generation-id 1 :coordinate-space-id 1 :frame-id 1}
            :runtime-seq 0
            :time-us -1
            :key-seq -1
            :pointer-seq -1
            :pending []
            :contacts #{}
            :playback initial-playback}]
    (enqueue-values st (boot-values (:ids st) vp))))


(defn presented
  [st metrics]
  (let [changed? (not= metrics (:metrics st))
        old-id (get-in st [:ids :coordinate-space-id])
        st (cond-> (-> st
                       (assoc :metrics metrics)
                       (update-in [:ids :frame-id] inc))
             changed? (update-in [:ids :coordinate-space-id] inc)
             changed? (assoc :contacts #{}))
        vp (viewport metrics)
        geom {:runtime/source :geometry
              :runtime/value (presented-geometry (get-in st [:ids :generation-id])
                                                 (get-in st [:ids :frame-id])
                                                 (get-in st [:ids :coordinate-space-id])
                                                 vp)}
        coord {:runtime/source :terminal
               :runtime/value {:message/kind :dao.terminal/coordinate-space-change
                               :generation-id (get-in st [:ids :generation-id])
                               :old-coordinate-space-id old-id
                               :coordinate-space-id (get-in st [:ids :coordinate-space-id])
                               :viewport vp}}]
    (enqueue-values st (cond-> [] changed? (conj coord) true (conj geom)))))


(defn admit
  [st {:keys [input/kind phase code logical location modifiers repeat? time-us
              id type buttons position pressure]}]
  (case kind
    :input/keyboard
    (let [st (update st :key-seq inc)
          time (max (inc (:time-us st)) (long (or time-us 0)))]
      (enqueue st :keyboard
               {:input/kind :keyboard
                :generation-id (get-in st [:ids :generation-id])
                :input-seq (:key-seq st)
                :time-us time
                :phase phase
                :focus-id focus-id
                :repeat? (and (= :down phase) (boolean repeat?))
                :modifiers (or modifiers #{})
                :key {:code code :logical logical :location (or location :standard)}}
               time))
    :input/pointer
    (let [original st
          active? (contains? (:contacts st) id)
          phase (cond
                  (and active? (= :cancel phase)) :cancel
                  (and active? (= :up phase)) :up
                  (and active? (= :mouse type) (zero? (or buttons 0))) :up
                  active? :move
                  (and (= :down phase)
                       (or (not= :mouse type) (pos? (bit-and (or buttons 0) 1)))) :down
                  :else nil)
          pointers (conj (:contacts st) id)
          st (cond-> (update st :pointer-seq inc)
               (contains? #{:up :cancel} phase) (update :contacts disj id)
               (= :down phase) (update :contacts conj id))
          time (max (inc (:time-us st)) (long (or time-us 0)))]
      (if (nil? phase)
        original
        (enqueue st :pointer
                 (merge (:ids st)
                        {:input/kind :pointer
                         :profile-id profile-id
                         :input-seq (:pointer-seq st)
                         :pointer {:id id
                                   :type (or type :mouse)
                                   :primary? (= id (first (sort pointers)))
                                   :buttons (or buttons 0)
                                   :pressure (or pressure 0.0)
                                   :modifiers (or modifiers #{})}
                         :phase phase
                         :samples [{:time-us time
                                    :position (logical-position (:metrics st) position)
                                    :sample/kind :actual}]})
                 time)))
    :input/focus-gained
    (enqueue st :subscription focus-command time-us)
    :input/focus-lost
    (enqueue st :terminal
             {:message/kind :dao.terminal/focus-lost
              :generation-id (get-in st [:ids :generation-id])
              :focus-id focus-id}
             time-us)
    st))


(defn reduce-gesture
  "Apply a dao.gui.event gesture to playback state:
   - :pan scrubs :seconds forwards (dx > 0) or backwards (dx < 0)
   - :tap toggles :animating?"
  [playback gesture viewport-width]
  (let [w (max 1.0 (double (or viewport-width 800.0)))]
    (case (:gesture/kind gesture)
      :pan
      (case (:phase gesture)
        (:start :update)
        (let [dx (double (or (get-in gesture [:payload :delta :x]) 0.0))
              dsec (* dx (/ scrub-seconds-per-width w))]
          (-> playback
              (assoc :scrubbing? true)
              (update :seconds + dsec)))
        (:end :cancel)
        (assoc playback :scrubbing? false)
        playback)
      :tap
      (if (= :recognized (:phase gesture))
        (update playback :animating? not)
        playback)
      playback)))


(defn reduce-keyboard
  "Apply a dao.gui.event keyboard dispatch to playback state."
  [playback keyboard-event]
  (if (and (= :down (:event/phase keyboard-event))
           (not (:repeat? keyboard-event)))
    (case (get-in keyboard-event [:key :code])
      :space (update playback :animating? not)
      :arrow-left (-> playback
                      (assoc :animating? true)
                      (update :rate #(- (abs-d %))))
      :arrow-right (-> playback
                       (assoc :animating? true)
                       (update :rate #(abs-d %)))
      :arrow-up (update playback :rate #(clamp-rate (* (double %) 1.5)))
      :arrow-down (update playback :rate #(clamp-rate (/ (double %) 1.5)))
      :key-r initial-playback
      playback)
    playback))


(defn advance-playback
  "Advance playback by elapsed wall-clock milliseconds when playing and not
   actively scrubbing. Negative :rate animates backwards."
  [playback dt-ms]
  (if (and (:animating? playback) (not (:scrubbing? playback)))
    (let [dt (double (max 0 (or dt-ms 0)))
          dsec (* (/ scene/frame-step-seconds scene/frame-interval-ms)
                  dt
                  (double (:rate playback)))]
      (update playback :seconds + dsec))
    playback))


(defn open-runtime!
  [st]
  (let [ring (fn [] (:dao.stream/handle (rb/create! {:dao.stream/type rb/transport-type rb/capacity-key 256})))
        input (ring)
        outputs (zipmap event/output-destinations (repeatedly ring))]
    (assoc st :runtime {:input input
                        :outputs outputs
                        :cursors (into {} (map (fn [[k h]]
                                                 [k (:dao.stream/cursor (stream/cursor h stream/anchor-oldest))]))
                                       outputs)
                        :binding (event/bind {:inputs {:runtime-input input} :outputs outputs})})))


(defn- drain-output!
  [st k]
  (let [h (get-in st [:runtime :outputs k])
        w (:width (viewport (:metrics st)))]
    (loop [st st]
      (let [r (stream/next h (get-in st [:runtime :cursors k]))]
        (case (:dao.stream/outcome r)
          :dao.stream/ok
          (let [value (:dao.stream/value r)
                _ (when (and (= k :diagnostic) (= :error (:severity value)))
                    (throw (ex-info "dao.gui.event diagnostic error" value)))
                st (assoc-in st [:runtime :cursors k] (:dao.stream/cursor r))
                evt (:event value)
                st (if (= k :dispatch)
                     (case (:event/kind evt)
                       :gesture (update st :playback reduce-gesture evt w)
                       :keyboard (update st :playback reduce-keyboard evt)
                       st)
                     st)]
            (recur st))
          :dao.stream/blocked st
          :dao.stream/end st
          st)))))


(defn pump!
  [st]
  (loop [st st]
    (if-let [envelope (first (:pending st))]
      (let [res (stream/append! (get-in st [:runtime :input]) envelope)]
        (if (= :dao.stream/ok (:dao.stream/outcome res))
          (let [binding (loop [b (get-in st [:runtime :binding])]
                          (let [r (event/advance b)]
                            (if (= :advanced (:status r)) (recur (:binding r)) (:binding r))))
                st (-> st
                       (update :pending #(vec (rest %)))
                       (assoc-in [:runtime :binding] binding))]
            (recur (reduce drain-output! st event/output-destinations)))
          st))
      st)))


(defn teardown!
  [st]
  (pump! (enqueue st :control {:input/kind :dao.gui.event/teardown} nil)))


(defn close-runtime!
  [st]
  (doseq [h (cons (get-in st [:runtime :input]) (vals (get-in st [:runtime :outputs])))]
    (when h (stream/close! h))))
