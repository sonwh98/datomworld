(ns dao.postgraphics.web-test
  (:require [cljs.test :refer-macros [async deftest is testing]]
            [dao.gui.event :as event]
            [dao.gui.event.util :as eu]
            [dao.gui.foreign-surface :as foreign]
            [dao.host.bytes :as bytes]
            [dao.postgraphics.math :as math]
            [dao.postgraphics.terminal :as terminal]
            [dao.postgraphics.web :as web :refer [gpu-available?]]
            [dao.postgraphics.web.platform-view :as platform]
            [dao.postgraphics.web.xr :as xr]
            [dao.stream :as stream]
            [dao.stream.ringbuffer :as rb]
            [reagent.impl.template :as rtmpl]))


(defn- make-stream
  ([] (make-stream 64))
  ([capacity]
   (:dao.stream/handle (rb/create! {:dao.stream/type rb/transport-type,
                                    rb/capacity-key capacity}))))


(defn- values
  "Every value retained on handle, oldest first."
  [handle]
  (loop [cursor (:dao.stream/cursor (stream/cursor handle :dao.stream/oldest))
         acc []]
    (let [read (stream/next handle cursor)]
      (if (= :dao.stream/ok (:dao.stream/outcome read))
        (recur (:dao.stream/cursor read) (conj acc (:dao.stream/value read)))
        acc))))


(defn- fake-canvas
  [w h]
  (let [calls (atom [])
        record! (fn [& parts] (swap! calls conj (vec parts)))
        ctx #js {:createImageData (fn [iw ih]
                                    #js {:data (js/Uint8ClampedArray.
                                                 (* iw ih 4)),
                                         :width iw,
                                         :height ih}),
                 :putImageData (fn [img x y] (record! :putImageData img x y)),
                 :save (fn [] (record! :save)),
                 :restore (fn [] (record! :restore)),
                 :translate (fn [x y] (record! :translate x y)),
                 :scale (fn [x y] (record! :scale x y)),
                 :transform (fn [a b c d e f] (record! :transform a b c d e f)),
                 :beginPath (fn [] (record! :beginPath)),
                 :rect (fn [x y w h] (record! :rect x y w h)),
                 :clip (fn [& args] (swap! calls conj (into [:clip] args))),
                 :moveTo (fn [x y] (record! :moveTo x y)),
                 :lineTo (fn [x y] (record! :lineTo x y)),
                 :quadraticCurveTo (fn [a b c d] (record! :quadraticCurveTo a b c d)),
                 :bezierCurveTo (fn [a b c d e f] (record! :bezierCurveTo a b c d e f)),
                 :closePath (fn [] (record! :closePath)),
                 :arc (fn [x y r s e] (record! :arc x y r s e)),
                 :fill (fn [& args] (swap! calls conj (into [:fill] args))),
                 :setTransform (fn [& args] (apply record! :setTransform args)),
                 :stroke (fn [] (record! :stroke)),
                 :setLineDash (fn [arr] (record! :setLineDash (vec arr))),
                 :fillRect (fn [x y w h] (record! :fillRect x y w h)),
                 :strokeRect (fn [x y w h] (record! :strokeRect x y w h))}
        canvas #js {:width w, :height h,
                    :getBoundingClientRect (fn [] #js {:width w :height h}),
                    :getContext (fn [_kind] ctx)}]
    {:canvas canvas, :calls calls}))


(defn- zeroed-bytes?
  [^js data]
  (let [n (.-length data)]
    (loop [i 0]
      (cond
        (>= i n) true
        (zero? (aget data i)) (recur (inc i))
        :else false))))


(defn- mock-dom-container
  "Creates a minimal DOM container + ownerDocument for iframe platform-view tests."
  []
  (let [children (atom [])
        create-element
        (fn [tag]
          (let [el (atom {:tag tag :src nil :title nil :removed? false :focused? false})
                style #js {}]
            (js/Object.defineProperties
              #js {:style style
                   :focus (fn [] (swap! el assoc :focused? true))
                   :blur (fn [] (swap! el assoc :focused? false))
                   :remove (fn []
                             (swap! el assoc :removed? true)
                             (swap! children #(vec (remove (fn [^js c] (= el (.-_meta c))) %))))
                   :_meta el}
              #js {:src #js {:get (fn [] (:src @el))
                             :set (fn [v] (swap! el assoc :src v))}
                   :title #js {:get (fn [] (:title @el))
                               :set (fn [v] (swap! el assoc :title v))}})))
        doc #js {:createElement create-element}
        container #js {:ownerDocument doc
                       :appendChild (fn [node]
                                      (swap! children conj node)
                                      node)}]
    {:container container :children children}))


(defn- mock-xr-rig
  "Creates a mock navigator.xr + XRSession + XRFrame harness."
  [{:keys [environment-blend visibility-state input-sources]
    :or {environment-blend "opaque" visibility-state "visible" input-sources []}}]
  (let [listeners (atom {})
        raf-callbacks (atom {})
        raf-seq (atom 0)
        ended? (atom false)
        render-state (atom nil)
        buttons (atom {:select #{} :squeeze #{}})
        sources (atom (vec input-sources))
        session #js {:environmentBlendMode environment-blend
                     :visibilityState visibility-state
                     :updateRenderState (fn [s] (reset! render-state s))
                     :requestReferenceSpace (fn [space-type]
                                              (js/Promise.resolve #js {:spaceType space-type}))
                     :addEventListener (fn [kind f]
                                         (swap! listeners update kind (fnil conj []) f))
                     :removeEventListener (fn [kind f]
                                            (swap! listeners update kind
                                                   (fn [fs] (vec (remove #(= f %) fs)))))
                     :requestAnimationFrame (fn [cb]
                                              (let [id (swap! raf-seq inc)]
                                                (swap! raf-callbacks assoc id cb)
                                                id))
                     :cancelAnimationFrame (fn [id]
                                             (swap! raf-callbacks dissoc id))
                     :end (fn []
                            (reset! ended? true)
                            (js/Promise.resolve nil))}
        _ (js/Object.defineProperty session "inputSources"
                                    #js {:get (fn [] (into-array @sources))})
        xr-system #js {:requestSession (fn [_mode _init]
                                         (js/Promise.resolve session))}
        emit-session! (fn [kind event]
                        (doseq [f (get @listeners kind)]
                          (f event)))
        make-transform (fn [[px py pz] [qx qy qz qw] mat]
                         #js {:position #js {:x px :y py :z pz}
                              :orientation #js {:x qx :y qy :z qz :w qw}
                              :matrix (js/Float32Array. (into-array (or mat (math/identity-mat4))))})
        step-raf! (fn [time-ms {:keys [head-pose left-view right-view source-poses]}]
                    (let [[id cb] (first (sort-by key @raf-callbacks))]
                      (when cb
                        (swap! raf-callbacks dissoc id)
                        (let [views #js [(clj->js {:eye "left"
                                                   :transform (make-transform
                                                                (or (:position left-view) [-0.03 0 0])
                                                                (or (:orientation left-view) [0 0 0 1])
                                                                (:matrix left-view))
                                                   :projectionMatrix (js/Float32Array.
                                                                       (into-array (or (:projection-matrix left-view)
                                                                                       [1 0 0 0, 0 1 0 0, 0.2 0 -1 -1, 0 0 -1 0])))})
                                         (clj->js {:eye "right"
                                                   :transform (make-transform
                                                                (or (:position right-view) [0.03 0 0])
                                                                (or (:orientation right-view) [0 0 0 1])
                                                                (:matrix right-view))
                                                   :projectionMatrix (js/Float32Array.
                                                                       (into-array (or (:projection-matrix right-view)
                                                                                       [1 0 0 0, 0 1 0 0, -0.3 0 -1 -1, 0 0 -1 0])))})]
                              pose (when head-pose
                                     #js {:transform (make-transform (:position head-pose)
                                                                     (:orientation head-pose)
                                                                     nil)
                                          :views views})
                              frame #js {:getViewerPose (fn [_space] pose)
                                         :getPose (fn [target-space _ref-space]
                                                    (when-let [p (get source-poses target-space)]
                                                      #js {:transform (make-transform (:position p)
                                                                                      (:orientation p)
                                                                                      nil)}))}]
                          (cb time-ms frame)))))]
    {:xr-system xr-system :session session :listeners listeners
     :ended? ended? :sources sources :buttons buttons
     :emit-session! emit-session! :step-raf! step-raf!}))


;; ---------------------------------------------------------------------------
;; Backend selection (node has no navigator.gpu -> software)
;; ---------------------------------------------------------------------------

(deftest no-webgpu-in-node
  (is (false? (gpu-available?)) "node has no navigator.gpu"))


(deftest chooses-software-backend-without-gpu
  (testing "without WebGPU the dispatcher picks the CPU backend + its opts"
    (let [{:keys [supports-render-targets? supports-image? submit!]}
          (#'web/choose-backend)]
      (is (false? supports-render-targets?)
          "software path cannot render to GPU targets")
      (is (false? supports-image?) "software path has no GPU image upload")
      (is (fn? submit!)))))


(deftest dispatch-renders-frame-through-software
  (testing "a bound frame stream lowers + submits via the software backend"
    (let [{:keys [canvas calls]} (fake-canvas 100 100)
          frames (make-stream)
          handle (#'web/bind-frame-stream! canvas frames {})]
      (terminal/put-frame!
        frames
        [{:op/kind :draw/fill-rect, :rect [10 10 20 20], :color [1 0 0 1]}])
      (is (empty? @calls) "put-frame! wakes nothing; the host tick presents")
      (is (= :blocked (#'web/tick! handle)))
      (let [names (set (map first @calls))]
        (is (contains? names :putImageData) "software backend blits its buffer")
        (is (contains? names :fillRect)
            "the 2D rect reaches the native painter via the dispatcher"))
      (swap! (:binding* handle) terminal/close)
      (is (= :closed (#'web/tick! handle))))))


(deftest binding-lowers-valid-frames-and-signals-rejections
  (testing
    "the dispatcher binding lowers valid frames to the backend submit!
            and emits reset/rejection signals (backend overridden to capture)"
    (let [frames (make-stream)
          signals (make-stream)
          submissions (atom [])
          handle (#'web/bind-frame-stream!
                  nil
                  frames
                  {:viewport-size (fn [] [100 50]),
                   :signal-stream signals,
                   :generation-id "web-test",
                   :backend {:submit! (fn [_canvas lowered]
                                        (swap! submissions conj lowered)),
                             :supports-render-targets? true,
                             :supports-image? true}})]
      (terminal/put-frame!
        frames
        [{:op/kind :draw/fill-rect, :rect [0 0 10 10], :color [1 1 1 1]}])
      (terminal/put-frame! frames
                           [{:op/kind :draw/fill-rect, :rect [0 0 -1 1]}])
      (is (empty? @submissions) "nothing is presented before the host ticks")
      (is (= :blocked (#'web/tick! handle)))
      (is (= "web-test" (:generation-id handle)))
      (is (= 1 (count @submissions)) "only the valid frame is submitted")
      (is (= :draw-2d (get-in @submissions [0 :passes 0 :draws 0 :pipeline])))
      (is (= [{:message/kind :dao.terminal/reset, :generation-id "web-test"}
              {:message/kind :dao.terminal/rejection,
               :submission-id 1,
               :reason :validation-failure}]
             (values signals))))))


(deftest rejection-diagnostics-follow-signal-stream-configuration
  (doseq [wired? [true false]]
    (testing (str "signal stream wired: " wired?)
      (let [frames (make-stream)
            signals (when wired? (make-stream))
            diagnostics (atom [])
            frame [{:op/kind :draw/fill-rect, :rect [0 0 10 10], :color [1 1 1 1]}]
            failure (ex-info "Backend submission failed"
                             {:dao.postgraphics/reason :device-lost})
            opts {:viewport-size (fn [] [100 50]),
                  :generation-id "diagnostics-test",
                  :backend {:submit! (fn [_canvas _lowered] (throw failure)),
                            :supports-render-targets? true,
                            :supports-image? true}}
            handle (#'web/bind-frame-stream!
                    nil frames (cond-> opts wired? (assoc :signal-stream signals)))
            original-error (.-error js/console)]
        (try
          (set! (.-error js/console) (fn [& args] (swap! diagnostics conj (vec args))))
          (terminal/put-frame! frames
                               [{:op/kind :draw/fill-rect, :rect [0 0 -1 1]}])
          (terminal/put-frame! frames frame)
          (is (= :blocked (#'web/tick! handle)))
          (finally (set! (.-error js/console) original-error)))
        (if wired?
          (do
            (is (empty? @diagnostics))
            (is (= [{:message/kind :dao.terminal/reset, :generation-id "diagnostics-test"}
                    {:message/kind :dao.terminal/rejection, :submission-id 0,
                     :reason :validation-failure}
                    {:message/kind :dao.terminal/rejection, :submission-id 1,
                     :reason :device-lost}]
                   (values signals))))
          (do
            (is (= ["Postgraphics frame rejected" "Postgraphics frame rejected"]
                   (mapv first @diagnostics)))
            (is (= :validation-failure
                   (:dao.postgraphics/reason (ex-data (second (first @diagnostics))))))
            (is (identical? failure (second (second @diagnostics))))))))))


(deftest binding-mints-at-newest-and-signals-gaps
  (testing "a frame put before binding is not presented; an eviction the
            cursor spans yields a frame-skipped signal, then presents"
    (let [frames (make-stream 1)
          signals (make-stream)
          submissions (atom [])
          frame [{:op/kind :draw/fill-rect, :rect [0 0 10 10], :color [1 1 1 1]}]
          _ (terminal/put-frame! frames frame)
          handle (#'web/bind-frame-stream!
                  nil
                  frames
                  {:viewport-size (fn [] [100 50]),
                   :signal-stream signals,
                   :backend {:submit! (fn [_canvas lowered]
                                        (swap! submissions conj lowered)),
                             :supports-render-targets? true,
                             :supports-image? true}})]
      (is (= :blocked (#'web/tick! handle)))
      (is (empty? @submissions) "the frame put before bind is not presented")
      (terminal/put-frame! frames frame)
      (terminal/put-frame! frames frame)
      (is (= :blocked (#'web/tick! handle)))
      (is (= 1 (count @submissions)))
      (is (= [:dao.terminal/reset :dao.terminal/frame-skipped]
             (map :message/kind (values signals)))))))


;; ---------------------------------------------------------------------------
;; v7-1 Persistent target host lifecycle & revision tracking through web/effect!
;; ---------------------------------------------------------------------------

(deftest platform-view-iframe-lifecycle-bounds-split-and-3d-refusal
  (let [{:keys [container children]} (mock-dom-container)
        {base :canvas submits :calls} (fake-canvas 200 100)
        {over-canvas :canvas over-calls :calls} (fake-canvas 200 100)
        canvas (doto base (aset "getBoundingClientRect" (fn [] #js {:width 100 :height 50})))
        phost (platform/host canvas container over-canvas)
        frames (make-stream)
        signals (make-stream)
        events (make-stream)
        host (with-redefs [gpu-available? (constantly true)]
               (#'web/bind-frame-stream!
                canvas frames {:platform-host phost :signal-stream signals
                               :generation-id "pv-host"}))]
    ;; Disallowed src schemes (e.g. javascript:) refuse explicitly with :reason :config
    (doseq [bad-src ["javascript:alert(1)" "data:text/html,<script>1</script>" "file:///etc/passwd" ""]]
      (let [refused (platform/effect! phost {:effect :foreign-surface/attach
                                             :foreign/id :web/bad :attachment/gen 1
                                             :target/kind :platform-view
                                             :config {:src bad-src}})]
        (is (= :foreign-surface/unsupported (:event refused)))
        (is (= :config (:reason refused)))
        (is (empty? @children))))
    ;; Supports both :effect and :effect/kind (e.g. from dao.gui.foreign-surface/step)
    (let [fs-frame [{:op/kind :meta/region :rect [20 20 80 40]
                     :op/meta {:node-id :web :foreign/id :web/embed
                               :foreign/surface {:mode :platform-view :target/kind :platform-view
                                                 :config {:src "https://example.test/embed"
                                                          :sandbox "allow-scripts"
                                                          :allow "fullscreen"}}}}]
          stepped (foreign/step nil fs-frame)
          attach-eff (assoc (first (:effects stepped)) :req/id 10)]
      (web/effect! host attach-eff {:event-stream events})
      (is (= 1 (count @children)))
      (is (= :foreign-surface/capabilities (:event (last (values events)))))
      (is (= :platform-view (:mode (last (values events)))))
      (is (= "https://example.test/embed" (.-src ^js (first @children))))
      (is (= "allow-scripts" (.-sandbox ^js (first @children))))
      (is (= "fullscreen" (.-allow ^js (first @children))))
      ;; Input & IME effects return nil cleanly rather than :unsupported
      (is (nil? (web/effect! host {:effect/kind :foreign-surface/input :foreign/id :web/embed
                                   :attachment/gen 1 :packet {:phase :down}} {:event-stream events})))
      (is (nil? (web/effect! host {:effect/kind :foreign-surface/ime :foreign/id :web/embed
                                   :attachment/gen 1 :phase :commit :text "a"} {:event-stream events})))
      (is (= :foreign-surface/unsupported
             (:event (web/effect! host {:effect :foreign-surface/bogus :foreign/id :web/embed
                                        :attachment/gen 1} {:event-stream events}))))
      (is (nil? (web/effect! host {:effect :other/ignored} {:event-stream events})))
      ;; Stale generation refuses
      (let [stale (platform/effect! phost {:effect :foreign-surface/attach
                                           :foreign/id :web/embed :attachment/gen 1
                                           :target/kind :platform-view
                                           :config {:src "https://other.test"}})]
        (is (= :foreign-surface/unsupported (:event stale))))
      ;; Frame with overlay after platform-view splits into under/over passes and positions iframe
      (terminal/put-frame!
        frames
        [{:op/kind :draw/fill-rect :rect [0 0 200 100] :color [0.2 0.2 0.2 1]}
         (first fs-frame)
         {:op/kind :draw/fill-rect :rect [30 30 40 20] :color [1 0 0 1]}])
      (#'web/tick! host)
      (let [node ^js (first @children)
            style (.-style node)]
        ;; Cartesian y=20, h=40 in 200x100 -> screen y = 100 - (20 + 40) = 40;
        ;; CSS box 100x50 scales x/y/w/h by 0.5 -> left=10px, top=20px, width=40px, height=20px.
        (is (= "10px" (.-left style)))
        (is (= "20px" (.-top style)))
        (is (= "40px" (.-width style)))
        (is (= "20px" (.-height style)))
        (is (= "block" (.-display style))))
      (is (seq @submits))
      (is (seq @over-calls))
      (is (some #(= :dao.terminal/presented-geometry (:message/kind %)) (values signals)))
      ;; Focus & blur
      (web/effect! host {:effect :foreign-surface/focus :foreign/id :web/embed
                         :attachment/gen 1 :focused? true} {})
      (is (true? (:focused? @(.-_meta ^js (first @children)))))
      (web/effect! host {:effect :foreign-surface/focus :foreign/id :web/embed
                         :attachment/gen 1 :focused? false} {})
      (is (false? (:focused? @(.-_meta ^js (first @children)))))
      ;; Frame without the platform-view hides the iframe, clears over-canvas, AND publishes geometry-report
      (let [geom-before (count (filter #(= :dao.terminal/presented-geometry (:message/kind %)) (values signals)))
            over-before (count @over-calls)]
        (terminal/put-frame! frames [{:op/kind :draw/fill-rect :rect [0 0 20 20] :color [0 1 0 1]}])
        (#'web/tick! host)
        (let [clear-calls (subvec @over-calls over-before)
              [op ^js img x y] (first clear-calls)]
          (is (= "none" (.-display (.-style ^js (first @children)))))
          (is (= 1 (count clear-calls))
              "over-canvas receives a single transparent clear blit with no overlay draws")
          (is (= [:putImageData 200 100 0 0 (* 200 100 4)]
                 [op (some-> img .-width) (some-> img .-height) x y
                  (some-> img .-data .-length)]))
          (is (and (some? img) (zeroed-bytes? (.-data img)))
              "over-canvas ImageData clear buffer is transparent [0 0 0 0] across all pixels")
          (is (> (count (filter #(= :dao.terminal/presented-geometry (:message/kind %)) (values signals)))
                 geom-before))))
      ;; 3D transforms, world-3d, and non-axis-aligned transforms refuse with :foreign-surface/unsupported
      (let [before-submits (count @submits)]
        (doseq [bad-frame [[{:op/kind :transform/push :rotate [0.5 0 0]}
                            (first fs-frame)
                            {:op/kind :transform/pop}]
                           [{:op/kind :transform/push :translate [0 0 -2]}
                            (first fs-frame)
                            {:op/kind :transform/pop}]
                           [{:op/kind :transform/push :rotate 0.25}
                            (first fs-frame)
                            {:op/kind :transform/pop}]
                           [{:op/kind :camera3d/set :camera3d/projection :perspective
                             :camera3d/fov 45 :camera3d/near 0.1 :camera3d/far 10}
                            {:op/kind :meta/region :region/space :world-3d
                             :quad3d [[-1 -1 -2] [1 -1 -2] [1 1 -2] [-1 1 -2]]
                             :op/meta (:op/meta (first fs-frame))}]]]
          (terminal/put-frame! frames bad-frame)
          (#'web/tick! host)
          (let [sig (last (values signals))]
            (is (= :dao.terminal/rejection (:message/kind sig)))
            (is (= :foreign-surface/unsupported (:reason sig)))
            (is (= :web/embed (:foreign/id sig)))))
        (is (= before-submits (count @submits))))
      ;; Detach removes the iframe node from DOM and emits :foreign-surface/closed
      (web/effect! host {:effect :foreign-surface/detach :foreign/id :web/embed :attachment/gen 1}
                   {:event-stream events})
      (is (empty? @children))
      (is (= :foreign-surface/closed (:event (last (values events)))))
      ;; Default sandbox attribute applied when omitted from :config
      (platform/effect! phost {:effect :foreign-surface/attach
                               :foreign/id :web/def :attachment/gen 1
                               :target/kind :platform-view
                               :config {:src "http://example.test/default"}})
      (is (= "allow-scripts allow-forms" (.-sandbox ^js (first @children))))
      (platform/close! phost)
      (is (empty? @children))
      ;; Unmounted platform-host refuses :foreign-surface lifecycle ops explicitly
      (let [{no-pv-canvas :canvas} (fake-canvas 64 64)
            no-pv-host (with-redefs [gpu-available? (constantly true)]
                         (#'web/bind-frame-stream! no-pv-canvas (make-stream) {}))
            no-pv-events (make-stream)]
        (doseq [eff [{:effect :foreign-surface/attach :foreign/id :x :attachment/gen 1
                      :target/kind :platform-view :config {:src "https://example.test"}}
                     {:effect :foreign-surface/resize :foreign/id :x :attachment/gen 1
                      :width 10 :height 10}
                     {:effect :foreign-surface/detach :foreign/id :x :attachment/gen 1}]]
          (let [res (web/effect! no-pv-host eff {:event-stream no-pv-events})]
            (is (= :foreign-surface/unsupported (:event res)))))
        (is (nil? (web/effect! no-pv-host {:effect :foreign-surface/input :foreign/id :x
                                           :attachment/gen 1 :packet {}}
                               {:event-stream no-pv-events}))))
      ;; Software backend under/over split also routes upper passes to over-canvas
      (let [{sw-base :canvas sw-base-calls :calls} (fake-canvas 100 100)
            {sw-over :canvas sw-over-calls :calls} (fake-canvas 100 100)
            sw-phost (platform/host sw-base container sw-over)
            sw-frames (make-stream)
            sw-host (with-redefs [gpu-available? (constantly false)]
                      (#'web/bind-frame-stream! sw-base sw-frames {:platform-host sw-phost}))]
        (platform/effect! sw-phost {:effect :foreign-surface/attach :foreign/id :web/sw
                                    :attachment/gen 1 :target/kind :platform-view
                                    :config {:src "https://example.test/sw"}})
        (terminal/put-frame! sw-frames
                             [{:op/kind :draw/fill-rect :rect [0 0 10 10] :color [1 1 1 1]}
                              {:op/kind :meta/region :rect [10 10 30 20]
                               :op/meta {:node-id :sw :foreign/id :web/sw
                                         :foreign/surface {:mode :platform-view}}}
                              {:op/kind :draw/fill-rect :rect [15 15 10 10] :color [1 0 0 1]}])
        (#'web/tick! sw-host)
        (is (= 1 (count (filter #(= :fillRect (first %)) @sw-base-calls))))
        (is (= 1 (count (filter #(= :fillRect (first %)) @sw-over-calls))))
        (platform/close! sw-phost)
        (is (empty? @children))))))


;; ---------------------------------------------------------------------------
;; v9 WebXR: presenter -8 refusal, capability gating, session lifecycle, 6-DoF XR input
;; ---------------------------------------------------------------------------

(deftest xr-refuses-with-minus-8-when-no-webgpu-webxr-binding-exists
  (async done
         (let [{:keys [canvas]} (fake-canvas 128 128)
               {:keys [xr-system]} (mock-xr-rig {})
               old-nav (.-navigator js/globalThis)
               frames (make-stream)
               events (make-stream)
               host (with-redefs [gpu-available? (constantly true)]
                      (#'web/bind-frame-stream! canvas frames {}))]
           (set! (.-navigator js/globalThis) #js {:xr xr-system})
           (is (nil? (xr/native-presenter (:device (some-> host :gpu-state deref)))))
           (-> (web/effect! host {:effect :xr/attach-session :req/id 9 :surface/id :xr
                                  :xr/mode :immersive-vr :xr/environment-blend :opaque
                                  :xr/foveation :none}
                            {:event-stream events})
               (.then (fn [session]
                        (is (nil? session))
                        (is (nil? @(:xr-session* host)))
                        (is (= [{:req/id 9 :surface/id :xr :event :wgpu/unsupported
                                 :code -8 :reason :presenter}]
                               (values events)))))
               (.catch (fn [e] (is false (str e))))
               (.then (fn [_]
                        (set! (.-navigator js/globalThis) old-nav)
                        (done)))))))


(deftest xr-capability-gating-refuses-unsupported-modes-with-minus-8
  (async done
         (let [{:keys [xr-system ended?]} (mock-xr-rig {:environment-blend "opaque"})
               presenter (fn [_session]
                           {:capabilities {:foveation-levels [:none] :multiview? false
                                           :max-quad-layers 4 :eye-width 64 :eye-height 64}
                            :eye-target (fn [_view] {:view :v :depth-view :d :width 64 :height 64})})
               run-case (fn [req]
                          (let [events (atom [])]
                            (-> (xr/attach! req {:xr-system xr-system :presenter presenter
                                                 :emit! #(swap! events conj %)})
                                (.then (fn [s] [s @events])))))]
           (-> (js/Promise.all
                 #js [(run-case {:req/id 1 :xr/mode :inline})
                      (run-case {:req/id 2 :xr/mode :immersive-vr :xr/environment-blend :alpha-blend})
                      (run-case {:req/id 3 :xr/mode :immersive-vr :xr/foveation :fixed-high})
                      (run-case {:req/id 4 :xr/mode :immersive-vr :xr/multiview? true})])
               (.then (fn [results]
                        (doseq [[idx [session evs]] (map-indexed vector results)]
                          (is (nil? session) (str "case " idx " must fail closed"))
                          (is (= -8 (:code (last evs))))
                          (is (= :wgpu/unsupported (:event (last evs)))))
                        (is (true? @ended?))))
               (.catch (fn [e] (is false (str e))))
               (.then (fn [_] (done)))))))


(deftest xr-6dof-input-normalization
  (testing "pure xr/input-packets handles hover/down/move/up and tracking-loss cancel"
    (let [ray-hit {:origin [0 0 0] :direction [0 0 -1]}
          base {:input/kind :xr-pointer :generation-id "g1"
                :xr/session-epoch 1 :xr/frame-seq 1 :time-us 1000}
          [s1 p1] (xr/input-packets {} base [{:xr/source-id :right-hand :ray ray-hit
                                              :grip-pose nil :select-value 0.0 :squeeze-value 0.0}])
          [s2 p2] (xr/input-packets s1 (assoc base :xr/frame-seq 2 :time-us 2000)
                                    [{:xr/source-id :right-hand :ray ray-hit
                                      :select-value 1.0 :squeeze-value 0.0}])
          [s3 p3] (xr/input-packets s2 (assoc base :xr/frame-seq 3 :time-us 3000)
                                    [{:xr/source-id :right-hand :ray ray-hit
                                      :select-value 1.0 :squeeze-value 0.5}])
          [_s4 p4] (xr/input-packets s3 (assoc base :xr/frame-seq 4 :time-us 4000) [])]
      (is (= [:hover :down :move :cancel] (mapv (comp :phase first) [p1 p2 p3 p4])))
      (is (= [1 2 3 4] (mapv (comp :input-seq first) [p1 p2 p3 p4])))
      (is (not (contains? (first p1) :grip-pose)) "nil grip-pose omitted for valid-input?")
      (is (= :lost (:xr/tracking-state (first p4))))
      (is (not (contains? (first p4) :ray)) "lost source omits :ray and emits :cancel, never :up"))))


(deftest xr-6dof-input-drives-dao-gui-event
  (async done
         (let [{:keys [canvas]} (fake-canvas 128 128)
               ray-space #js {:kind :right-ray}
               grip-space #js {:kind :right-grip}
               src #js {:handedness "right" :targetRayMode "tracked-pointer"
                        :targetRaySpace ray-space :gripSpace grip-space}
               {:keys [xr-system emit-session! step-raf!]}
               (mock-xr-rig {:input-sources [src]})
               presenter (fn [_session]
                           {:capabilities {:foveation-levels [:none] :max-quad-layers 2
                                           :eye-width 64 :eye-height 64}
                            :eye-target (fn [_] {:view #js {} :depth-view #js {} :width 64 :height 64})
                            :submit-layers! (fn [_] nil)})
               frames (make-stream)
               signals (make-stream)
               inputs (make-stream)
               host (with-redefs [gpu-available? (constantly true)]
                      (#'web/bind-frame-stream!
                       canvas frames {:signal-stream signals :generation-id "xr-ev"
                                      :coordinate-space-id 1}))]
           (-> (web/effect! host {:effect :xr/attach-session :req/id 1 :xr/mode :immersive-vr}
                            {:xr-system xr-system :presenter presenter :input-stream inputs})
               (.then (fn [_session]
                        (let [quad-frame [{:op/kind :xr/layer-quad :layer/id ::panel
                                           :layer/source [:external :app] :layer/space :world
                                           :layer/pose {:position [0 0 -2] :orientation [0 0 0 1]}
                                           :layer/size [2 2] :layer/order 1 :layer/alpha-mode :opaque
                                           :local-size {:width 200 :height 200}
                                           :op/meta {:node-id ::panel
                                                     :touch-action :manipulation
                                                     :recognizers [(eu/tap-decl ::panel)]}}]]
                          ;; Frame 1: select down
                          (terminal/put-frame! frames {:xr/session-epoch 1 :xr/frame-seq 1 :frame quad-frame})
                          (emit-session! "selectstart" #js {:inputSource src})
                          (step-raf! 100.0 {:head-pose {:position [0 0 0] :orientation [0 0 0 1]}
                                            :source-poses {ray-space {:position [0 0 0] :orientation [0 0 0 1]}
                                                           grip-space {:position [0.2 1.0 -0.3] :orientation [0 0 0 1]}}})
                          ;; Frame 2: select up -> completes tap
                          (terminal/put-frame! frames {:xr/session-epoch 1 :xr/frame-seq 2 :frame quad-frame})
                          (emit-session! "selectend" #js {:inputSource src})
                          (step-raf! 120.0 {:head-pose {:position [0 0 0] :orientation [0 0 0 1]}
                                            :source-poses {ray-space {:position [0 0 0] :orientation [0 0 0 1]}}})
                          ;; Frame 3: tracking lost (ray absent)
                          (terminal/put-frame! frames {:xr/session-epoch 1 :xr/frame-seq 3 :frame quad-frame})
                          (step-raf! 140.0 {:head-pose {:position [0 0 0] :orientation [0 0 0 1]}
                                            :source-poses {}})
                          ;; Feed presented geometry + normalized :xr runtime-input stream into dao.gui.event
                          (let [geom (some #(when (= :dao.terminal/presented-geometry (:message/kind %)) %)
                                           (values signals))
                                xr-packets (values inputs)
                                boot [(eu/rt 0 0 :terminal (eu/coordinate-space-change
                                                             {:generation-id "xr-ev" :coordinate-space-id 1
                                                              :width 128.0 :height 128.0}))
                                      (eu/rt 1 0 :geometry geom)
                                      (eu/rt 2 0 :profile (eu/input-profile {:generation-id "xr-ev"}))
                                      (eu/rt 3 0 :subscription (eu/sub-add ::sub ::panel :tap))]
                                xr-envelopes (map-indexed (fn [i env] (assoc env :runtime/seq (+ 4 i)))
                                                          xr-packets)
                                {:keys [outputs]} (event/replay (event/initial-state)
                                                                (into boot xr-envelopes))]
                            (is (= [:down :up :cancel] (mapv #(get-in % [:runtime/value :phase]) xr-packets)))
                            (is (= [:right-hand :right-hand :right-hand]
                                   (mapv #(get-in % [:runtime/value :xr/source-id]) xr-packets)))
                            (is (not-any? :diagnostic/kind outputs)
                                (str "unexpected diagnostics: " (pr-str (filter :diagnostic/kind outputs))))
                            (is (some #(= :tap (:gesture/kind %)) outputs)
                                "normalized :runtime/source :xr tap triggers dao.gui.event :tap")
                            (is (some #(and (= :dao.gui.event/subscriber (:dispatch/kind %))
                                            (= :tap (:event-kind %)))
                                      outputs)
                                "tap dispatches to subscribed node")))))
               (.catch (fn [e] (is false (str e))))
               (.then (fn [_] (done)))))))


(deftest overlay-canvas-styles-apply-through-reagent
  (let [render-fn (web/postgraphics-widget (make-stream) :platform-view? true)
        hiccup (render-fn)
        over-props (get-in hiccup [3 1])
        converted (js->clj (rtmpl/convert-prop-value over-props) :keywordize-keys true)]
    (is (= :div (first hiccup)))
    (is (= :canvas (first (nth hiccup 3))))
    (is (= 2 (get-in converted [:style :zIndex])))
    (is (= "none" (get-in converted [:style :pointerEvents])))))


(deftest xr-projection-matrix-converts-gl-ndc-to-webgpu-zero-to-one
  (let [near 0.5
        far 10.0
        gl-proj [1.0 0.0 0.0 0.0,
                 0.0 1.0 0.0 0.0,
                 0.2 -0.1 (/ (+ far near) (- near far)) -1.0,
                 0.0 0.0 (/ (* 2.0 far near) (- near far)) 0.0]
        tilted [1.0 0.0 0.2 0.06,
                0.0 1.0 -0.1 0.04,
                0.0 0.0 -1.1 -1.0,
                0.0 0.0 -1.0 0.0]
        p (:projection-matrix (xr/eye {:matrix (math/identity-mat4)
                                       :projection-matrix gl-proj
                                       :position [-0.03 0.0 0.0]}
                                      [0 0 64 64]))
        tp (xr/gl-proj->wgpu tilted)
        near-clip (math/clip-coords p [0.0 0.0 (- near)])
        far-clip (math/clip-coords p [0.0 0.0 (- far)])]
    ;; Indices [2 6 10 14] become 0.5 * (orig[i] + orig[i+1])
    (is (< (js/Math.abs (- (* 0.5 (+ 0.2 0.06)) (nth tp 2))) 1.0e-6))
    (is (< (js/Math.abs (- (* 0.5 (+ -0.1 0.04)) (nth tp 6))) 1.0e-6))
    (is (< (js/Math.abs (- (* 0.5 (+ -1.1 -1.0)) (nth tp 10))) 1.0e-6))
    (is (< (js/Math.abs (- (* 0.5 (+ -1.0 0.0)) (nth tp 14))) 1.0e-6))
    ;; Asymmetric WebXR frustum maps -near -> NDC z 0.0 and -far -> NDC z 1.0
    (is (< (js/Math.abs (/ (nth near-clip 2) (nth near-clip 3))) 1.0e-6))
    (is (< (js/Math.abs (- 1.0 (/ (nth far-clip 2) (nth far-clip 3)))) 1.0e-6))))


(deftest widget-interval-runs-while-xr-pending-and-pauses-when-active
  (let [{:keys [canvas]} (fake-canvas 64 64)
        frames (make-stream)
        events (make-stream)
        tick-fn* (atom nil)
        host* (atom nil)
        cleared* (atom false)
        old-set (.-setInterval js/globalThis)
        old-clear (.-clearInterval js/globalThis)]
    (set! (.-setInterval js/globalThis) (fn [f _ms] (reset! tick-fn* f) 77))
    (set! (.-clearInterval js/globalThis) (fn [id] (when (= 77 id) (reset! cleared* true))))
    (try
      (let [render-fn (with-redefs [gpu-available? (constantly true)]
                        (web/postgraphics-widget frames :event-stream events
                                                 :host-ref #(reset! host* %)))
            hiccup (render-fn)
            ref-fn (get-in hiccup [1 :ref])]
        (ref-fn canvas)
        (is (some? @host*))
        (is (fn? @tick-fn*))
        ;; Pending XR attach does NOT pause regular widget interval ticks
        (reset! (:xr-session* @host*) {:pending? true :xr/session-epoch 1})
        (terminal/put-frame! frames [{:op/kind :draw/fill-rect :rect [0 0 8 8] :color [1 0 0 1]}])
        (@tick-fn*)
        (is (= :dao.stream/blocked
               (:dao.stream/outcome (stream/next frames (get-in @(:binding* @host*) [:cursor]))))
            "frame consumed while XR session is :pending?")
        ;; Real active XR session DOES pause regular widget interval ticks
        (reset! (:xr-session* @host*) {:xr/session-epoch 1 :detach! (fn [] nil)})
        (terminal/put-frame! frames [{:op/kind :draw/fill-rect :rect [0 0 8 8] :color [0 1 0 1]}])
        (@tick-fn*)
        (is (= :dao.stream/ok
               (:dao.stream/outcome (stream/next frames (get-in @(:binding* @host*) [:cursor]))))
            "interval leaves frame unconsumed for XR RAF while session is active")
        (ref-fn nil)
        (is (true? @cleared*))
        (is (nil? @host*)))
      (finally
        (set! (.-setInterval js/globalThis) old-set)
        (set! (.-clearInterval js/globalThis) old-clear)))))


(deftest canvas2d-refuses-mesh-2d-and-instances-atomically-and-paints-phase3-styles
  (testing "canvas2d-capabilities advertises :mesh-2d false, :instanced-2d false, and :stencil-clip true and host refuses with :wgpu/unsupported (-8)"
    (is (false? (:mesh-2d web/canvas2d-capabilities)))
    (is (false? (:instanced-2d web/canvas2d-capabilities)))
    (is (true? (:stencil-clip web/canvas2d-capabilities)))
    (let [{:keys [canvas calls]} (fake-canvas 100 100)
          frames (make-stream)
          signals (make-stream)
          host (with-redefs [gpu-available? (constantly false)]
                 (#'web/bind-frame-stream! canvas frames {:signal-stream signals
                                                          :generation-id "c2d-refuse"}))]
      (terminal/put-frame! frames [{:op/kind :draw/mesh-2d
                                    :vertices [[0 0] [10 0] [10 10]]
                                    :indices [[0 1 2]]
                                    :color [1 0 0 1]}])
      (#'web/tick! host)
      (terminal/put-frame! frames [{:op/kind :draw/mesh-2d
                                    :vertices [[0 0] [10 0] [10 10]]
                                    :indices [[0 1 2]]
                                    :color [1 0 0 1]
                                    :instances [{:pos-scale [0 0 1 1] :color [1 0 0 1]}]}])
      (#'web/tick! host)
      (terminal/put-frame! frames [{:op/kind :draw/path
                                    :segments [[:move-to 0 0] [:line-to 10 0] [:line-to 10 10] [:close]]
                                    :fill [0 1 0 1]}
                                   {:op/kind :camera3d/set
                                    :camera3d/projection :perspective
                                    :camera3d/fov 45.0
                                    :camera3d/near 0.1
                                    :camera3d/far 10.0
                                    :camera3d/position [0.0 0.0 5.0]
                                    :camera3d/rotation [0.0 0.0 0.0]}
                                   {:op/kind :clip/push-path
                                    :segments [[:move-to 0 0] [:line-to 80 0] [:line-to 80 80] [:close]]
                                    :fill-rule :nonzero}
                                   {:op/kind :draw3d/mesh
                                    :vertices [[0.0 0.0 0.0] [1.0 0.0 0.0] [0.0 1.0 0.0]]
                                    :indices [[0 1 2]]
                                    :normals [[0.0 0.0 1.0] [0.0 0.0 1.0] [0.0 0.0 1.0]]
                                    :fill [1.0 0.0 0.0 1.0]}
                                   {:op/kind :clip/pop}])
      (#'web/tick! host)
      (let [rejects (filterv #(= :dao.terminal/rejection (:message/kind %)) (values signals))]
        (is (= 3 (count rejects)))
        (is (every? #(= :wgpu/unsupported (:reason %)) rejects))
        (is (empty? @calls) "Atomic whole-frame refusal paints nothing onto Canvas2D"))))
  (testing "Canvas2D host presents polygon/path clips, stroke styles, dash, and evenodd fill cleanly"
    (let [{:keys [canvas calls]} (fake-canvas 120 120)
          frames (make-stream)
          signals (make-stream)
          host (with-redefs [gpu-available? (constantly false)]
                 (#'web/bind-frame-stream! canvas frames {:signal-stream signals
                                                          :generation-id "c2d-style"}))
          frame [{:op/kind :clip/push-path
                  :segments [[:move-to 0 0] [:line-to 40 0] [:line-to 20 40] [:close]]
                  :fill-rule :evenodd}
                 {:op/kind :draw/path
                  :segments [[:move-to 5 5] [:line-to 35 5] [:line-to 35 35] [:close]]
                  :fill [1 0 0 1]
                  :fill-rule :evenodd
                  :stroke [0 1 0 1]
                  :stroke-width 2
                  :stroke-join :miter
                  :stroke-cap :round
                  :miter-limit 5.0
                  :stroke-dash [4 2]
                  :stroke-dash-offset 1}
                 {:op/kind :clip/pop}]]
      (terminal/put-frame! frames frame)
      (#'web/tick! host)
      (is (empty? (filter #(= :dao.terminal/rejection (:message/kind %)) (values signals))))
      (is (some #(= [:clip "evenodd"] %) @calls))
      (is (some #(= [:fill "evenodd"] %) @calls))
      (is (some #(= [:setLineDash [4 2]] %) @calls))))
  (testing "Canvas2D bind-frame-stream! refuses MSDF text atomically with zero draw calls"
    (let [{:keys [canvas calls]} (fake-canvas 120 120)
          frames (make-stream)
          signals (make-stream)
          host (with-redefs [gpu-available? (constantly false)]
                 (#'web/bind-frame-stream! canvas frames {:signal-stream signals
                                                          :generation-id "c2d-msdf"}))
          msdf {:atlas/id :w/msdf :atlas/generation 1 :atlas/kind :msdf
                :atlas/em-size 20.0 :atlas/px-range 4.0 :atlas/pad-px 2.0
                :atlas/texture {:width 4 :height 4 :rgba (bytes/from-vector (vec (repeat 64 255)))}
                :atlas/fallback 0x41
                :atlas/glyphs {0x41 {:advance 12.0 :bearing-x 0.0 :bearing-y 16.0 :qw 12.0 :qh 20.0
                                     :u0 0.25 :v0 0.25 :u1 0.75 :v1 0.75}}}]
      (terminal/put-frame! frames [{:op/kind :draw/fill-rect :rect [0 0 10 10] :color [1 0 0 1]}
                                   {:op/kind :draw/text :text "A" :position [10 20] :font/atlas msdf}])
      (#'web/tick! host)
      (let [rejects (filterv #(= :dao.terminal/rejection (:message/kind %)) (values signals))]
        (is (= 1 (count rejects)))
        (is (= :wgpu/unsupported (:reason (first rejects))))
        (is (empty? @calls))))))
