(ns demo.postgraphics-input
  "SDL normalization around voxel-input's public boot configuration and
   reducers. No second focus policy, recognizer, button layout or held-key
   interpreter. Its singleton pointer! deliberately admits only primary
   drags; this explicit composition additionally subscribes to raw hover.
   Native extraction is separate from this pure, bounded envelope queue."
  (:require [datomworld.demo.voxel-input :as input]
            [dao.gui.event :as event]
            [dao.stream :as stream]
            [dao.stream.ringbuffer :as rb]
            [datomworld.demo.payload :as binary]
            [dao.host.bytes :as bytes]
            [datomworld.demo.window-resize :as resize]))


(def queue-limit 64)
(def max-retry-attempts 300)
(def max-consecutive-skips 10000)
(def retryable-surface-codes #{-10 -12 -13})
(def clear-colors [[0.1 0.2 0.3 1.0] [0.3 0.1 0.2 1.0]])


(defn check!
  [ok message data]
  (when-not ok (throw (ex-info message data)))
  true)


(defn viewport
  [{:keys [pixel-width pixel-height dpi-scale]}]
  (check! (and (pos? pixel-width) (pos? pixel-height) (pos? dpi-scale))
          "Invalid SDL extent/DPI" {:pixel-width pixel-width :pixel-height pixel-height :dpi-scale dpi-scale})
  {:width (/ (double pixel-width) dpi-scale)
   :height (/ (double pixel-height) dpi-scale)})


(defn logical-position
  "Raw adapter observations are physical y-down pixels; divide exactly once."
  [metrics {:keys [x y]}]
  {:x (/ x (:dpi-scale metrics))
   :y (- (:height (viewport metrics)) (/ y (:dpi-scale metrics)))})


(defn- clip-node
  [vp node]
  (let [regions (into []
                      (keep (fn [{:keys [bounds] :as region}]
                              (let [{:keys [x y width height]} bounds
                                    ;; voxel-controls publishes top-left y-down bounds.
                                    top (- (:height vp) y height)
                                    left (max 0.0 x) bottom (max 0.0 top)
                                    right (min (:width vp) (+ x width))
                                    upper (min (:height vp) (+ top height))]
                                (when (and (< left right) (< bottom upper))
                                  (assoc region :bounds {:x left :y bottom :width (- right left) :height (- upper bottom)})))))
                      (:regions node))]
    (when (seq regions) (assoc node :regions regions))))


(defn- shared-values
  [st]
  (let [vp (viewport (:metrics st))]
    (mapv (fn [envelope]
            (case (:runtime/source envelope)
              :geometry (update-in envelope [:runtime/value :nodes]
                                   #(into [] (keep (partial clip-node vp)) %))
              :profile (update-in envelope [:runtime/value :capabilities]
                                  #(set (filter #{:keyboard :mouse} %)))
              envelope))
          (input/boot-values (assoc (:ids st) :viewport vp)))))


(defn- enqueue
  [st source value requested-us]
  (check! (< (count (:pending st)) queue-limit) "GUI envelope queue full; flush before admitting more input" {})
  (let [time-us (max (inc (:time-us st)) (long (or requested-us 0)))
        seq (inc (:runtime-seq st))]
    (-> st
        (assoc :runtime-seq seq :time-us time-us)
        (update :pending conj {:runtime/source source :runtime/value value
                               :runtime/seq seq :runtime/time-us time-us}))))


(defn- enqueue-values
  [st values]
  (reduce (fn [s v] (enqueue s (:runtime/source v) (:runtime/value v) nil)) st values))


(defn initial
  [metrics]
  (let [vp (viewport metrics)
        st {:metrics metrics :ids {:generation-id 1 :coordinate-space-id 1 :frame-id 1}
            :runtime-seq 0 :time-us -1 :key-seq -1 :pointer-seq -1 :pending [] :contacts #{}
            :skipped-frames 0 :consecutive-skips 0
            :scene {:center {:x (* 0.25 (:width vp)) :y (* 0.25 (:height vp))}
                    :held #{} :color-index 0 :pointer-events 0 :key-events 0}}]
    (enqueue-values st
                    (conj (shared-values st)
                          {:runtime/source :subscription
                           :runtime/value {:subscription/op :add :subscription/id "mac-pointer-follow"
                                           :subscriber/id ::demo :node-id input/surface
                                           :event-kind :pointer :raw? true}}))))


(defn presented
  "Call only after successful presentation. Mint coordinate space on extent
   or DPI change; enqueue its geometry before accepting the next pointer.
   Geometry is clipped, including empty nodes for fully clipped regions."
  [st metrics]
  (let [changed? (not= metrics (:metrics st))
        old-id (get-in st [:ids :coordinate-space-id])
        st (cond-> (-> st
                       (assoc :metrics metrics :consecutive-skips 0 :last-outcome :presented)
                       (update-in [:ids :frame-id] inc))
             changed? (update-in [:ids :coordinate-space-id] inc)
             changed? (assoc :contacts #{}))
        values (shared-values st)
        coordinate (-> (first values) (assoc-in [:runtime/value :old-coordinate-space-id] old-id))]
    (enqueue-values st (cond-> [] changed? (conj coordinate) true (conj (second values))))))


(defn skipped
  "Call when surface acquisition retries (-10/-12/-13) exhaust without
   presenting. Does not publish presented geometry or advance presented
   state; aborts after max-consecutive-skips consecutive skipped frames."
  [st]
  (let [consecutive (inc (get st :consecutive-skips 0))
        total (inc (get st :skipped-frames 0))]
    (check! (<= consecutive max-consecutive-skips)
            (str "Consecutive skipped-frame cap (" max-consecutive-skips ") exhausted")
            {:consecutive-skips consecutive :skipped-frames total :cap max-consecutive-skips})
    (assoc st
           :skipped-frames total
           :consecutive-skips consecutive
           :last-outcome :skipped)))


(def scancode->code
  {4 :key-a 7 :key-d 22 :key-s 26 :key-w 41 :escape 44 :space
   79 :arrow-right 80 :arrow-left 81 :arrow-down 82 :arrow-up
   225 :shift-left 229 :shift-right})


(defn modifiers
  [bits]
  (into #{} (keep (fn [[mask code]] (when (pos? (bit-and bits mask)) code)))
        [[3 :shift] [192 :control] [768 :alt] [3072 :meta] [4096 :num-lock] [8192 :caps-lock]]))


(defn pointer-buttons
  "SDL left/middle/right -> portable primary/secondary/auxiliary bits."
  [buttons]
  (bit-or (bit-and buttons (bit-not 6))
          (bit-shift-left (bit-and buttons 2) 1)
          (bit-shift-right (bit-and buttons 4) 1)))


(defn native-packet
  "SDL extraction -> the same portable fields used by Flutter/browser.
   SDL window-relative mouse coordinates have already been promoted to
   physical pixels at extraction; both native and scripted input use this."
  [{:keys [input/kind scancode keycode keymods down? repeat? position buttons time-us id] :as raw}]
  (case kind
    :input/keyboard
    {:input/kind :input/keyboard :phase (if down? :down :up)
     :code (get scancode->code scancode (keyword (str "scancode-" scancode)))
     :logical (input/logical-key (when (<= 32 keycode 126) (str (char keycode))))
     :location (case scancode 225 :left 229 :right :standard)
     :modifiers (modifiers keymods) :repeat? repeat? :time-us time-us}
    :input/pointer
    {:input/kind :input/pointer :phase (:phase raw) :id id :type :mouse
     :buttons (pointer-buttons buttons) :position position :pressure 0.0
     :modifiers (modifiers keymods) :time-us time-us}
    raw))


(defn admit
  "Portable wrapper fields -> canonical envelopes; boot supplies the shared
   focus/profile IDs. Only packet framing, DPI/y-up and hover admission are
   added here; dao.gui.event still owns focus/capture/recognition/dispatch."
  [st {:keys [input/kind phase code logical location modifiers repeat? time-us
              id type buttons position pressure]}]
  (case kind
    :input/keyboard
    (let [st (update st :key-seq inc)
          time (max (inc (:time-us st)) (long (or time-us 0)))]
      (enqueue st :keyboard
               {:input/kind :keyboard :generation-id (get-in st [:ids :generation-id])
                :input-seq (:key-seq st) :time-us time :phase phase :focus-id input/focus-id
                :repeat? (and (= :down phase) (boolean repeat?)) :modifiers (or modifiers #{})
                :key {:code code :logical logical :location (or location :standard)}} time))
    :input/pointer
    (let [original st
          active? (contains? (:contacts st) id)
          ;; SDL sends a down/up for each button. Canonical contacts have
          ;; one down and one final up; additional button changes are moves.
          phase (cond
                  (and active? (= :cancel phase)) :cancel
                  active? (if (zero? (or buttons 0)) :up :move)
                  (and (= :down phase)
                       (or (not= :mouse type) (pos? (bit-and (or buttons 0) 1)))) :down
                  ;; Raw hover is explicit; an unadmitted secondary drag
                  ;; must not become either a contact or a hover movement.
                  (and (contains? #{:hover :move} phase) (zero? (or buttons 0))) :hover)
          pointers (conj (:contacts st) id)
          st (cond-> (update st :pointer-seq inc)
               (contains? #{:up :cancel} phase) (update :contacts disj id)
               (= :down phase) (update :contacts conj id))
          time (max (inc (:time-us st)) (long (or time-us 0)))
          profile (some #(when (= :profile (:runtime/source %)) (:runtime/value %)) (shared-values st))]
      (if (nil? phase) original
          (enqueue st :pointer
                   (merge (:ids st)
                          {:input/kind :pointer :profile-id (:profile-id profile) :input-seq (:pointer-seq st)
                           :pointer {:id id :type type :primary? (= id (first (sort pointers))) :buttons (or buttons 0)
                                     :pressure (or pressure 0.0) :modifiers (or modifiers #{})}
                           :phase phase
                           :samples [{:time-us time :position (logical-position (:metrics st) position) :sample/kind :actual}]}) time)))
    :input/focus-gained (enqueue-values st [(last (shared-values st))])
    :input/focus-lost (enqueue st :terminal {:message/kind :dao.terminal/focus-lost
                                             :generation-id (get-in st [:ids :generation-id])
                                             :focus-id input/focus-id} time-us)
    st))


(defn flush!
  "Bounded retain-and-retry queue. The writer consumes one canonical value
   and returns its append outcome. A full/retry result leaves that exact
   envelope and every following geometry/pointer prerequisite in order."
  [st writer]
  (loop [st st]
    (if-let [envelope (first (:pending st))]
      (let [result (writer envelope) outcome (:dao.stream/outcome result)]
        (cond
          (= :dao.stream/ok outcome) (recur (update st :pending #(vec (rest %))))
          (or (= :dao.stream/full outcome) (:dao.stream/retry? result)) st
          :else (throw (ex-info "GUI transport disconnected" result))))
      st)))


(defn reduce-scene
  "Visible behavior uses subscriber-delivered events only. Held keys and
   cancels are folded by voxel-input/reduce-held, including repeat handling."
  [scene dispatch]
  (if-let [e (:event dispatch)]
    (case (:event/kind e)
      :keyboard
      (let [toggle? (and (= :down (:event/phase e)) (= :space (get-in e [:key :code]))
                         (not (:repeat? e)) (not (contains? (:held scene) :space)))]
        (cond-> (-> scene (update :held input/reduce-held e) (update :key-events inc))
          toggle? (update :color-index #(mod (inc %) 2))))
      :pointer
      (if-let [position (get-in e [:samples (dec (count (:samples e))) :position])]
        (-> scene (assoc :center position) (update :pointer-events inc))
        scene)
      scene)
    scene))


(defn open-runtime!
  "Explicit local streams, using the same event/bind and ring transport as
   voxel-input. Every output is drained after each admitted envelope, so no
   stateful lane can silently evict an undrained burst."
  [st]
  (let [ring (fn [] (:dao.stream/handle (rb/create! {:dao.stream/type rb/transport-type rb/capacity-key 256})))
        input (ring) outputs (zipmap event/output-destinations (repeatedly ring))]
    (assoc st :runtime {:input input :outputs outputs
                        :cursors (into {} (map (fn [[k h]] [k (:dao.stream/cursor (stream/cursor h stream/anchor-oldest))])) outputs)
                        :binding (event/bind {:inputs {:runtime-input input} :outputs outputs})})))


(defn- drain-output!
  [st k]
  (let [h (get-in st [:runtime :outputs k])]
    (loop [st st]
      (let [r (stream/next h (get-in st [:runtime :cursors k]))]
        (case (:dao.stream/outcome r)
          :dao.stream/ok
          (let [value (:dao.stream/value r)]
            (check! (not (and (= k :diagnostic) (= :error (:severity value)))) "GUI input rejected" value)
            (recur (cond-> (assoc-in st [:runtime :cursors k] (:dao.stream/cursor r))
                     (= k :dispatch) (update :scene reduce-scene value))))
          :dao.stream/blocked st
          :dao.stream/end st
          (throw (ex-info "GUI output stream lost continuity" {:lane k :read r})))))))


(defn pump!
  [st]
  (loop [st st]
    (if-let [envelope (first (:pending st))]
      (let [tail (vec (rest (:pending st)))
            offered (flush! (assoc st :pending [envelope])
                            #(stream/append! (get-in st [:runtime :input]) %))]
        (if (seq (:pending offered)) st
            (let [binding (loop [b (get-in st [:runtime :binding])]
                            (let [r (event/advance b)]
                              (if (= :advanced (:status r)) (recur (:binding r)) (:binding r))))
                  st (-> st (assoc :pending tail) (assoc-in [:runtime :binding] binding))]
              (recur (reduce drain-output! st event/output-destinations)))))
      st)))


(defn close-runtime!
  [st]
  ;; Handle cleanup also works from an earlier immutable binding value after
  ;; an exception. Do not enqueue a stale sequence/time during cleanup.
  (doseq [h (cons (get-in st [:runtime :input]) (vals (get-in st [:runtime :outputs])))]
    (stream/close! h)))


(defn teardown!
  [st]
  (pump! (enqueue st :control {:input/kind :dao.gui.event/teardown} nil)))


(defn script
  [metrics]
  (let [p {:input/kind :input/pointer :id 0 :type :mouse :modifiers #{}
           :position {:x (* 0.5 (:pixel-width metrics)) :y (* 0.5 (:pixel-height metrics))}}
        k {:input/kind :input/keyboard :code :space :logical " " :modifiers #{}}]
    [(assoc p :phase :hover :buttons 0)
     (assoc p :phase :down :buttons 1)
     (assoc p :phase :move :buttons 1)
     (assoc p :phase :up :buttons 0)
     (assoc k :phase :down) (assoc k :phase :up)]))


(defn start-gate
  "The scripted gate has the same transitions on window and headless surfaces.
   Only confirmed presentations consume its budget."
  [st headless?]
  (assoc st :gate {:surface-kind (if headless? 2 1) :presentations 0 :scripted? false}))


(defn script-gate!
  "Admit the script once, after boot geometry was presented and pumped.
   Preserve the resulting scene across skipped submissions."
  [st]
  (if (and (= 1 (get-in st [:gate :presentations]))
           (not (get-in st [:gate :scripted?])))
    (assoc-in (reduce #(pump! (admit %1 %2)) st (script (:metrics st))) [:gate :scripted?] true)
    st))


(defn gate-presented
  "Record a submitted scene only on a real presentation fact. Neither an
   initial skip nor a skip after script admission advances the gate."
  [st]
  (if (or (nil? (:gate st)) (not= :presented (:last-outcome st))) st
      (let [n (get-in st [:gate :presentations])]
        (cond-> (update-in st [:gate :presentations] inc)
          (zero? n) (assoc-in [:gate :before] (:scene st))
          (zero? n) (assoc-in [:gate :metrics] (:metrics st))
          (and (get-in st [:gate :scripted?]) (nil? (get-in st [:gate :after])))
          (assoc-in [:gate :after] (:scene st))))))


(def shader
  "struct Scene { center_half:vec4<f32>, padding:array<vec4<f32>,11> };
   @group(0) @binding(0) var<uniform> scene:Scene;
   @vertex fn vs_main(@builtin(vertex_index) i:u32)->@builtin(position) vec4<f32> {
     var p=array<vec2<f32>,6>(vec2(-1.0,-1.0),vec2(1.0,-1.0),vec2(-1.0,1.0),
                             vec2(-1.0,1.0),vec2(1.0,-1.0),vec2(1.0,1.0));
     return vec4(scene.center_half.xy+p[i]*scene.center_half.zw,0.0,1.0);
   }
   @fragment fn fs_main()->@location(0) vec4<f32> { return vec4(0.8,0.4,0.2,1.0); }")


(defn uniforms
  [config scene metrics]
  (let [{:keys [width height]} (viewport metrics) {:keys [x y]} (:center scene)]
    (binary/floats config (concat [(- (/ (* 2.0 x) width) 1.0) (- (/ (* 2.0 y) height) 1.0)
                                   (/ 80.0 width) (/ 60.0 height)] (repeat 44 0.0)))))


(defn pixel
  [data width x y]
  (mapv #(bytes/get data (+ (* 4 (+ x (* y width))) %)) (range 4)))


(defn near?
  [actual expected]
  (every? true? (map #(<= -1 (- %1 %2) 1) actual expected)))


(defn pixel-oracle
  [before after width height]
  (let [old-x (quot width 4) old-y (- height (quot height 4) 1)
        center-x (quot width 2) center-y (quot height 2)
        rect [204 102 51 255] bg0 [26 51 77 255] bg1 [77 26 51 255]
        moved? (and (near? (pixel before width old-x old-y) rect)
                    (near? (pixel before width center-x center-y) bg0)
                    (near? (pixel after width old-x old-y) bg1)
                    (near? (pixel after width center-x center-y) rect))
        toggled? (and (near? (pixel before width 0 0) bg0) (near? (pixel after width 0 0) bg1))]
    {:rect-moved moved? :clear-toggled toggled? :pass? (and moved? toggled?)}))


(defn headless-gate-check!
  []
  (let [metrics {:pixel-width 800 :pixel-height 600 :dpi-scale 1.0}
        st (-> (initial metrics) open-runtime! (start-gate true))]
    (try
      (let [hidden (-> st skipped gate-presented script-gate!)
            boot (-> hidden (assoc :last-outcome :presented) gate-presented pump!)
            scripted (script-gate! boot)
            pending (-> scripted skipped gate-presented script-gate!)
            shown (-> pending (assoc :last-outcome :presented) gate-presented
                      (presented metrics) pump!)
            next (-> shown script-gate! (assoc :last-outcome :presented) gate-presented)
            gate (:gate shown)]
        (check! (and (= 2 (:surface-kind gate))
                     (zero? (get-in hidden [:gate :presentations]))
                     (not (get-in hidden [:gate :scripted?]))
                     (= 1 (get-in pending [:gate :presentations]))
                     (nil? (get-in pending [:gate :after]))
                     (= 2 (:presentations gate))
                     (= 3 (get-in next [:gate :presentations]))
                     (= {:x 200.0 :y 150.0} (get-in gate [:before :center]))
                     (= {:x 400.0 :y 300.0} (get-in gate [:after :center]))
                     (= 1 (get-in gate [:after :color-index]))
                     (= 4 (get-in gate [:after :pointer-events]))
                     (empty? (get-in gate [:after :held]))
                     (= (:scene scripted) (:scene pending) (:scene shown) (:scene next))
                     (= (:after gate) (get-in next [:gate :after])))
                "Headless scripted-gate transition failed" {:gate gate})
        :pass)
      (finally (close-runtime! st)))))


(defn primary-button-check!
  []
  (let [metrics {:pixel-width 800 :pixel-height 600 :dpi-scale 1.0}
        st (-> (initial metrics) open-runtime! pump!)
        raw {:input/kind :input/pointer :id 7 :buttons 4 :keymods 0
             :position {:x 100.0 :y 100.0}}
        admit-native (fn [s p] (pump! (admit s (native-packet p))))]
    (try
      (let [down (admit st (native-packet (assoc raw :phase :down)))
            dragged (reduce admit-native st
                            [(assoc raw :phase :down)
                             (assoc raw :phase :move :position {:x 140.0 :y 110.0})
                             (assoc raw :phase :move :position {:x 180.0 :y 120.0})
                             (assoc raw :phase :up :buttons 0)])
            gesture (stream/next (get-in st [:runtime :outputs :gesture])
                                 (get-in st [:runtime :cursors :gesture]))]
        (check! (and (empty? (:contacts down)) (empty? (:pending down))
                     (= (:pointer-seq st) (:pointer-seq down)))
                "Right-button down created a canonical contact" {})
        (check! (and (empty? (:contacts dragged)) (= (:scene st) (:scene dragged))
                     (= :dao.stream/blocked (:dao.stream/outcome gesture)))
                "Right-button drag moved the scene or emitted a pan" {:gesture gesture})
        ;; Positive control: the same native path must still recognize left drag.
        (let [left (reduce admit-native dragged
                           [(assoc raw :phase :down :buttons 1)
                            (assoc raw :phase :move :buttons 1 :position {:x 140.0 :y 110.0})
                            (assoc raw :phase :move :buttons 1 :position {:x 180.0 :y 120.0})
                            (assoc raw :phase :up :buttons 0)])
              pan (stream/next (get-in st [:runtime :outputs :gesture])
                               (get-in st [:runtime :cursors :gesture]))
              first-contact (admit (assoc st :pending [])
                                   (native-packet (assoc raw :phase :down :buttons 1)))
              other-contact (admit first-contact
                                   (native-packet (assoc raw :phase :down :buttons 1 :id 9)))
              other-up (admit other-contact
                              (native-packet (assoc raw :phase :up :buttons 0 :id 9)))]
          (check! (and (empty? (:contacts left))
                       (= :pan (get-in pan [:dao.stream/value :gesture/kind]))
                       (true? (get-in (first (:pending other-contact)) [:runtime/value :pointer :primary?]))
                       (false? (get-in (last (:pending other-contact)) [:runtime/value :pointer :primary?]))
                       (false? (get-in (last (:pending other-up)) [:runtime/value :pointer :primary?])))
                  "Primary-button drag or active-set primary derivation failed" {:pan pan})))
      (println "INPUT_GUI_PRIMARY_BUTTON_CHECK PASS right-button-rejected right-drag-no-pan left-drag-pan active-set-primary")
      :pass
      (finally (close-runtime! st)))))


(defn self-check!
  "JVM/Jolt checks of the actual shared binding, asymmetric DPI/y-up,
   hover/drag, keyboard repeat/release/focus cancel, clipping and retry order.
   Run on JVM: (load-file \"demo/postgraphics_input.cljc\")
               (demo.postgraphics-input/self-check!)"
  []
  (let [metrics {:pixel-width 1600 :pixel-height 1200 :dpi-scale 2.0}
        initial (initial metrics)
        pending (:pending initial)
        blocked (flush! initial (fn [_] {:dao.stream/outcome :dao.stream/full}))
        retried (flush! blocked (fn [_] {:dao.stream/outcome :dao.stream/transport-error :dao.stream/retry? true}))
        emptied (flush! retried (fn [_] {:dao.stream/outcome :dao.stream/ok}))
        p {:input/kind :input/pointer :phase :hover :id 0 :type :mouse :buttons 0 :position {:x 1200 :y 300}}
        st (-> initial open-runtime! pump!)]
    (try
      (check! (= {:x 600.0 :y 450.0} (logical-position metrics (:position p))) "DPI/y-up conversion failed" {})
      (check! (and (= pending (:pending blocked) (:pending retried)) (empty? (:pending emptied))) "Retry changed/reordered envelopes" {})
      (check! (= :geometry (:runtime/source (last (:pending (presented (assoc initial :pending []) metrics))))) "Missing presented geometry" {})
      (let [moved (pump! (admit st p))
            scripted (reduce #(pump! (admit %1 %2)) moved (script metrics))
            repeat-key {:input/kind :input/keyboard :phase :down :code :space :repeat? true}
            repeated (pump! (admit (pump! (admit scripted (assoc repeat-key :repeat? false))) repeat-key))
            blurred (pump! (admit repeated {:input/kind :input/focus-lost}))
            ignored (pump! (admit blurred (assoc repeat-key :code :key-w :repeat? false)))
            focused (pump! (admit ignored {:input/kind :input/focus-gained}))
            buttons (reduce #(pump! (admit %1 (merge p %2))) focused
                            [{:phase :down :buttons 1} {:phase :down :buttons 3}
                             {:phase :up :buttons 1} {:phase :up :buttons 0}])
            skipped-once (skipped buttons)
            at-skip-cap (nth (iterate skipped buttons) max-consecutive-skips)
            skip-cap-aborted? (try (skipped at-skip-cap) false
                                   (catch Exception e
                                     (= max-consecutive-skips (:cap (ex-data e)))))
            resized-metrics {:pixel-width 1200 :pixel-height 900 :dpi-scale 1.5}
            resized (presented skipped-once resized-metrics)
            pointer (admit resized p)
            kinds (mapv :runtime/source (:pending pointer))
            clipped (clip-node {:width 10 :height 10} {:regions [{:bounds {:x 20 :y 20 :width 2 :height 2}}]})]
        (check! (= {:x 600.0 :y 450.0} (get-in moved [:scene :center])) "Hover did not reach subscriber" {})
        (check! (and (= {:x 400.0 :y 300.0} (get-in scripted [:scene :center]))
                     (= 1 (get-in scripted [:scene :color-index]))
                     (= 4 (- (get-in scripted [:scene :pointer-events]) (get-in moved [:scene :pointer-events])))
                     (empty? (get-in scripted [:scene :held]))) "Scripted subscriber response failed" {:scene (:scene scripted)})
        (check! (= 0 (get-in repeated [:scene :color-index])) "Repeat toggled clear twice" {})
        (check! (and (empty? (get-in blurred [:scene :held])) (empty? (get-in ignored [:scene :held]))) "Focus cancel/unfocused key failed" {})
        (check! (and (empty? (:contacts buttons))
                     (= 4 (- (get-in buttons [:scene :pointer-events]) (get-in focused [:scene :pointer-events]))))
                "Multiple mouse buttons split one contact" {})
        (check! (and (= :skipped (:last-outcome skipped-once))
                     (= 1 (:skipped-frames skipped-once) (:consecutive-skips skipped-once))
                     (= (:ids buttons) (:ids skipped-once))
                     (= (:metrics buttons) (:metrics skipped-once))
                     (empty? (:pending skipped-once))
                     (= :presented (:last-outcome resized))
                     (= 1 (:skipped-frames resized))
                     (zero? (:consecutive-skips resized))
                     (= 2 (get-in resized [:ids :frame-id]))
                     (= max-consecutive-skips (:consecutive-skips at-skip-cap) (:skipped-frames at-skip-cap))
                     skip-cap-aborted?)
                "Skipped-frame transition or cap failed"
                {:skipped skipped-once :resized (select-keys resized [:ids :skipped-frames :consecutive-skips :last-outcome])})
        (check! (= [:terminal :geometry :pointer] kinds) "Pointer overtook coordinate space/geometry" {:kinds kinds})
        (check! (nil? clipped) "Fully clipped region survived" {})
        (check! (= 2 (get-in (pump! pointer) [:ids :coordinate-space-id])) "DPI change did not mint coordinate space" {})
        (check! (= :space (:code (native-packet {:input/kind :input/keyboard :scancode 44 :keycode 32 :keymods 3 :down? true :repeat? false}))) "Scancode mapping failed" {})
        (headless-gate-check!)
        (primary-button-check!)
        (println "INPUT_GUI_CHECK PASS dpi-y-up hover drag keyboard repeat focus clipping geometry-order skipped-frame headless-scripted-gate retry-order streams")
        :pass)
      (finally (close-runtime! st)))))


(defn extraction-check!
  "Byte fixtures exercise the actual SDL decoder without a live event queue.
   config supplies the ordinary binary f32 seam on either JVM or Jolt."
  [decoder config]
  (let [metrics {:pixel-width 1600 :pixel-height 1200 :dpi-scale 2.0}
        put-field (fn [b [offset data]] (reduce-kv #(assoc %1 (+ offset %2) %3) b (vec data)))
        fixture (fn [fields] (binary/frozen (reduce put-field (vec (repeat 128 0)) fields)))
        base [[8 (binary/uint 8 123456000)] [20 (binary/u32 7)]]
        key (decoder (fixture (concat base [[0 (binary/u32 768)] [24 (binary/u32 44)]
                                            [28 (binary/u32 32)] [32 (binary/uint 2 3)] [36 [1 1]]])) metrics 0 0)
        released (decoder (fixture (concat base [[0 (binary/u32 769)] [24 (binary/u32 44)]
                                                 [28 (binary/u32 32)] [32 (binary/uint 2 0)]])) metrics 3 0)
        motion-fields (concat base [[0 (binary/u32 1024)] [24 (binary/u32 1)]
                                    [28 (binary/f32 config 123.5)] [32 (binary/f32 config 45.25)]])
        motion (decoder (fixture motion-fields) metrics 192 1)
        button (decoder (fixture (concat base [[0 (binary/u32 1025)] [24 [1 1 1 0]]
                                               [28 (binary/f32 config 123.5)] [32 (binary/f32 config 45.25)]])) metrics 192 1)]
    (check! (= {:scancode 44 :keycode 32 :keymods 3 :down? true :repeat? true :time-us 123456}
               (select-keys key [:scancode :keycode :keymods :down? :repeat? :time-us])) "SDL keyboard offsets differ" {:actual key})
    (check! (and (= [3 0] (mapv :keymods [key released]))
                 (= 192 (:keymods motion) (:keymods button)))
            "SDL modifiers lost keyboard snapshots or pointer fallback" {})
    (check! (and (= :move (:phase motion)) (= 7 (:id motion)) (= {:x 247.0 :y 90.5} (:position motion)))
            "SDL motion offsets/physical promotion differ" {:actual motion})
    (check! (and (= :down (:phase button)) (= 1 (:buttons button)) (= (:position motion) (:position button)))
            "SDL button offsets differ" {:actual button})
    (check! (= 2 (:buttons (native-packet (assoc button :buttons 4)))) "SDL right button is not portable secondary" {})
    (doseq [kind [256 528]]
      (check! (= :input/quit (:input/kind (decoder (fixture [[0 (binary/u32 kind)]]) metrics 0 0))) "SDL close type differs" {}))
    (doseq [[kind expected] [[526 :input/focus-gained] [527 :input/focus-lost]
                             [528 :input/quit] [534 nil] [524 nil] [525 nil]
                             [514 nil] [515 nil] [521 nil] [537 nil]
                             [259 nil] [260 nil]]]
      (let [raw (decoder (fixture [[0 (binary/u32 kind)] [4 (binary/u32 256)]
                                   [8 (binary/uint 8 123456000)] [16 (binary/u32 7)]
                                   [20 (binary/u32 528)] [24 (binary/u32 41)]]) metrics 0 0)]
        (check! (and (= kind (:sdl/type raw)) (= expected (:input/kind raw))
                     (= 123456 (:time-us raw))
                     (or (< kind 514)
                         (= [7 528 41] ((juxt :sdl/window-id :sdl/data1 :sdl/data2) raw))))
                "SDL window/occlusion type or offsets differ" {:actual raw :expected expected})))
    (println "INPUT_GUI_SDL_CHECK PASS keyboard-offsets keyboard-mod-snapshots pointer-mod-fallback motion-offsets button-offsets timestamp physical-pixels button-bits focus occlusion close quit")
    :pass))


(def resize-at resize/resize-at)
(def event-metrics resize/event-metrics)


(defn present!
  [ctx st]
  (let [metrics (or (:pending-metrics st) (:metrics st))]
    (loop [attempt 0]
      (let [req (+ (:next-req st) attempt)
            outcome (try ((:submit! ctx) req (:scene st) metrics) :presented
                         (catch Exception e
                           (if (contains? retryable-surface-codes (:code (ex-data e)))
                             (if (< attempt max-retry-attempts) :retry :skipped)
                             (throw e))))]
        (case outcome
          ;; Window retries retain observations for the next main-thread tick.
          ;; Never run the discard-only exit poll on the live input host.
          :retry (if-let [drain (get-in st [:host :retry-drain!])]
                   (let [drained (drain (or (get-in st [:retry-drained :button-masks]) (:button-masks st) {}))]
                     (if (seq (:events drained))
                       (-> st (assoc :next-req (inc req) :retry-drained
                                      (-> drained
                                          (update :events #(vec (concat (get-in st [:retry-drained :events]) %)))
                                          (update :polls + (get-in st [:retry-drained :polls] 0)))) skipped)
                       (do ((get-in st [:host :delay-ms]) 16) (recur (inc attempt)))))
                   (if ((get-in st [:host :exit-requested?]))
                     (assoc st :quit? true :last-outcome :exit :next-req (inc req))
                     (do ((get-in st [:host :delay-ms]) 16) (recur (inc attempt)))))
          :skipped (-> st (assoc :next-req (inc req)) skipped)
          :presented
            (assoc st :next-req (inc req) :consecutive-skips 0 :last-outcome :presented))))))


(defn resize-before-input!
  [ctx st metrics]
  (if (= metrics (:metrics st)) st
      (do
        ((:configure! ctx) metrics)
        ;; Publish geometry only after the resized scene has been submitted.
        (let [shown (present! ctx (assoc st :metrics metrics :pending-metrics metrics))
              st (assoc shown :metrics (:metrics st))]
          (if (= :presented (:last-outcome st))
            (pump! (dissoc (presented st metrics) :pending-metrics))
            st)))))


(defn native-input!
  [ctx st raw]
  (cond
    (:quit? st) st
    (or (= :input/quit (:input/kind raw))
          (and (= :input/keyboard (:input/kind raw)) (:down? raw) (= 41 (:scancode raw))))
    (assoc st :quit? true :quit-event (select-keys raw [:sdl/type :sdl/window-id :input/kind :scancode]))
    (seq (:deferred-input st)) (update st :deferred-input conj raw)
    :else
    (let [metrics (event-metrics (:metrics st) raw)
          st (resize-before-input! ctx st metrics)]
      (cond (:quit? st) st
            (not= metrics (:metrics st)) (update st :deferred-input (fnil conj []) raw)
            :else (pump! (admit st (native-packet raw)))))))


(defn drive-frames!
  [ctx host initial frames scripted? resize-at]
  (loop [st initial rendered 0 masks {} polls 0 observations 0 deferred []]
    (if (or (:quit? st) (>= rendered frames))
      [st rendered polls observations]
      (let [tick ((:ticks host))
            _ (when (and resize-at (= rendered (first resize-at)) (not (:resize-issued? st)))
                ((:resize-window! host) (second resize-at) (nth resize-at 2)))
            st (cond-> st (and resize-at (= rendered (first resize-at))) (assoc :resize-issued? true))
            retry-drained (:retry-drained st)
            masks (or (:button-masks retry-drained) masks)
            drained ((:drain-input! host) masks)
            events (vec (concat deferred (:deferred-input st) (:events retry-drained) (:events drained)))
            st (-> st (dissoc :retry-drained) (assoc :deferred-input [] :button-masks (:button-masks drained)))
            ;; Close remains immediate even while waiting for boot or
            ;; scripted presentation. Keep its raw type for diagnostics.
            close (first (filter #(or (= :input/quit (:input/kind %))
                                      (and (= :input/keyboard (:input/kind %))
                                           (:down? %) (= 41 (:scancode %)))) events))]
        (if close
          [(native-input! ctx st close) rendered (+ polls (:polls drained))
           (+ observations (count (:events drained)))]
          (let [st (if scripted? (script-gate! st) st)
                st (present! ctx st)
                shown? (= :presented (:last-outcome st))
                first? (zero? rendered)
                st (gate-presented st)
                ;; Boot's frame 1 is published only after success.
                st (if shown?
                     (pump! (if (and first? (nil? (:pending-metrics st))) st
                                   (dissoc (presented st (or (:pending-metrics st) (:metrics st))) :pending-metrics)))
                     st)
                ;; Preserve the before/after scene pair through any
                ;; skips. Forward drained observations once it is shown.
                ready? (and (not (:quit? st)) (or (pos? rendered) shown?)
                            (or (not scripted?) (get-in st [:gate :after])))
                st (if ready? (reduce (partial native-input! ctx) st events) st)
                st (if (and ready? (not (:quit? st)) (empty? (:deferred-input st)))
                     (resize-before-input! ctx st (event-metrics (:metrics st) {:metrics ((:metrics host))})) st)
                deferred (if ready? [] events)
                remaining (- 16 (- ((:ticks host)) tick))]
            (check! (<= (+ (count deferred) (count (:deferred-input st)) (count (get-in st [:retry-drained :events]))) 4096)
                          "SDL observations exceeded deferred scripted-gate queue cap"
                          {:cap 4096 :events (count deferred)})
            (when (and (not (:quit? st)) (pos? remaining)) ((:delay-ms host) remaining))
            (recur st (if shown? (inc rendered) rendered) (:button-masks drained)
                   (+ polls (:polls drained)) (+ observations (count (:events drained))) deferred)))))))
