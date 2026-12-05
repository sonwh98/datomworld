;; Authoring aid for the dao.gui.event conformance fixture corpus: the
;; hand-written scenario inputs and expectation derivation. The committed
;; artifacts, not this generator's current output, are the conformance
;; surface: expected values are derived once, reviewed, and committed.
;; Tests never invoke this namespace. File writing is JVM-only and lives
;; in dao.gui.event.fixtures-write. Specification:
;; docs/design/dao.gui.event.md section Executable Fixture Contract.
(ns dao.gui.event.fixtures-gen
  (:require [clojure.string :as string]
            [dao.gui.event :as event]
            [dao.gui.event.trace :as trace]
            [dao.gui.event.util :as u]))


;; ---------------------------------------------------------------------------
;; Input construction helpers
;; ---------------------------------------------------------------------------

(def node ::fixture)


(defn- space
  ([] (space u/space-id))
  ([id]
   (u/coordinate-space-change {:old-coordinate-space-id nil,
                               :coordinate-space-id id,
                               :width 390.0,
                               :height 844.0})))


(defn- tap-decl
  ([id] (tap-decl node id))
  ([_node id]
   {:recognizer/id id,
    :gesture/kind :tap,
    :machine :dao.gui.event/tap,
    :config {:count 1,
             :contacts {:min 1, :max 1},
             :join-after-accept false,
             :contact-loss :end},
    :arena {:priority 0, :mode :exclusive, :coexistence/group nil}}))


(defn- double-tap-decl
  [id]
  {:recognizer/id id,
   :gesture/kind :tap,
   :machine :dao.gui.event/tap,
   :config {:count 2,
            :contacts {:min 1, :max 1},
            :join-after-accept false,
            :contact-loss :end},
   :arena {:priority 0, :mode :exclusive, :coexistence/group nil}})


(defn- multi-tap-decl
  [id count]
  {:recognizer/id id,
   :gesture/kind :tap,
   :machine :dao.gui.event/tap,
   :config {:count count,
            :contacts {:min 1, :max 1},
            :join-after-accept false,
            :contact-loss :end},
   :arena {:priority 0, :mode :exclusive, :coexistence/group nil}})


(defn- contacts-tap-decl
  [id n]
  {:recognizer/id id,
   :gesture/kind :tap,
   :machine :dao.gui.event/tap,
   :config {:count 1,
            :contacts {:min n, :max n},
            :join-after-accept false,
            :contact-loss :end},
   :arena {:priority 0, :mode :exclusive, :coexistence/group nil}})


(defn- pan-decl
  ([id] (pan-decl node id {}))
  ([id opts] (pan-decl node id opts))
  ([_node id
    {:keys [axis contacts contact-loss coexistence kind join-after-accept
            priority]}]
   {:recognizer/id id,
    :gesture/kind (or kind :pan),
    :machine :dao.gui.event/pan,
    :config {:contacts (or contacts {:min 1, :max 1}),
             :axis (or axis :free),
             :start-at :slop,
             :contact-loss (or contact-loss :end),
             :join-after-accept (boolean join-after-accept)},
    :arena {:priority (or priority 0),
            :mode (if coexistence :cooperative :exclusive),
            :coexistence/group coexistence}}))


(defn- fling-decl
  ([id] (fling-decl node id))
  ([_node id]
   {:recognizer/id id,
    :gesture/kind :fling,
    :machine :dao.gui.event/fling,
    :config {:contacts {:min 1, :max 1}},
    :arena {:priority 0, :mode :exclusive, :coexistence/group nil}}))


(defn- swipe-decl
  [id]
  {:recognizer/id id,
   :gesture/kind :swipe,
   :machine :dao.gui.event/swipe,
   :config {:contacts {:min 1, :max 1}, :direction :right},
   :arena {:priority 0, :mode :exclusive, :coexistence/group nil}})


(defn- long-press-decl
  [id]
  {:recognizer/id id,
   :gesture/kind :long-press,
   :machine :dao.gui.event/long-press,
   :config {:contacts {:min 1, :max 1}},
   :arena {:priority 0, :mode :exclusive, :coexistence/group nil}})


(defn- transform-decl
  ([id] (transform-decl node id))
  ([_node id]
   {:recognizer/id id,
    :gesture/kind :transform,
    :machine :dao.gui.event/transform,
    :config {:contacts {:min 1, :max 5}, :contact-loss :degrade},
    :arena {:priority 0, :mode :exclusive, :coexistence/group nil}}))


(defn- scale-decl
  [id group]
  {:recognizer/id id,
   :gesture/kind :scale,
   :machine :dao.gui.event/transform,
   :config {:contacts {:min 2, :max 5}, :contact-loss :degrade},
   :arena {:priority 0, :mode :cooperative, :coexistence/group group}})


(defn- rotation-decl
  [id group]
  {:recognizer/id id,
   :gesture/kind :rotation,
   :machine :dao.gui.event/transform,
   :config {:contacts {:min 2, :max 5}, :contact-loss :degrade},
   :arena {:priority 0, :mode :cooperative, :coexistence/group group}})


(defn- edge-pan-decl
  [id]
  {:recognizer/id id,
   :gesture/kind :edge-pan,
   :machine :dao.gui.event/edge-pan,
   :config {:edge :left, :contacts {:min 1, :max 1}},
   :arena {:priority 0, :mode :exclusive, :coexistence/group nil}})


(defn- pressure-decl
  [id]
  {:recognizer/id id,
   :gesture/kind :pressure-press,
   :machine :dao.gui.event/pressure-press,
   :config {:contacts {:min 1, :max 1}},
   :arena {:priority 0, :mode :exclusive, :coexistence/group nil}})


(defn- geometry
  [& {:keys [frame-id nodes node-id recognizers x y width height paint-order]}]
  (let [node-id (or node-id node)
        recognizers (or recognizers [(tap-decl [node-id :tap])])
        entry {:node-id node-id,
               :recognizers recognizers,
               :touch-action :manipulation}
        node {:node-id node-id,
              :interaction/path [entry],
              :touch-action :manipulation,
              :regions [{:bounds {:x (or x 24),
                                  :y (or y 16),
                                  :width (or width 200),
                                  :height (or height 200)},
                         :paint-order (or paint-order 100)}]}]
    {:message/kind :dao.terminal/presented-geometry,
     :generation-id u/generation,
     :frame-id (or frame-id u/frame-id),
     :coordinate-space-id u/space-id,
     :nodes (cond nodes nodes
                  :else [node])}))


(defn- path-geometry
  "Geometry for one node with an explicit multi-entry path."
  [& {:keys [frame-id path node-id x y width height]}]
  {:message/kind :dao.terminal/presented-geometry,
   :generation-id u/generation,
   :frame-id (or frame-id u/frame-id),
   :coordinate-space-id u/space-id,
   :nodes [{:node-id (or node-id node),
            :interaction/path path,
            :touch-action :none,
            :regions [{:bounds {:x (or x 0),
                                :y (or y 0),
                                :width (or width 390),
                                :height (or height 844)},
                       :paint-order 100}]}]})


(defn- rt
  ([n t source value] (u/rt n t source value)))


(defn- ptr
  [n t phase id x y & {:keys [frame-id samples pressure]}]
  (u/rt n
        t
        :pointer
        (u/pointer-packet {:phase phase,
                           :id id,
                           :x x,
                           :y y,
                           :time-us t,
                           :input-seq n,
                           :frame-id (or frame-id u/frame-id),
                           :pressure pressure,
                           :samples samples})))


(defn- sub
  ([id kind] (sub id node kind))
  ([id node kind]
   {:subscription/op :add,
    :subscription/id id,
    :subscriber/id ::controller,
    :node-id node,
    :event-kind kind}))


(defn- timer-fires
  "A timer-fired input built from one emitted timer-request output."
  [n t request]
  (u/rt n
        t
        :timer
        {:input/kind :dao.gui.event/timer-fired,
         :generation-id (:generation-id request),
         :coordinate-space-id (:coordinate-space-id request),
         :arena-id (:arena-id request),
         :recognizer/id (:recognizer/id request),
         :timer-id (:timer-id request),
         :timer-seq (:timer-seq request),
         :time-us t}))


(defn- outputs-of
  [inputs]
  (:outputs (event/replay (event/initial-state) inputs)))


(defn- effect-requests
  [outputs op]
  (filter #(= op (:timer/op %)) (filter :effect/kind outputs)))


;; ---------------------------------------------------------------------------
;; Scenario inputs
;; ---------------------------------------------------------------------------

(defn- keyb
  [n k-seq t phase code & {:keys [logical location repeat? modifiers focus-id]}]
  (let [logical (or logical
                    (let [nm (name code)]
                      (if (string/starts-with? nm "key-") (subs nm 4) code)))]
    (u/rt n
          t
          :keyboard
          {:input/kind :keyboard,
           :generation-id u/generation,
           :input-seq k-seq,
           :time-us t,
           :phase phase,
           :focus-id focus-id,
           :repeat? (boolean repeat?),
           :modifiers (set modifiers),
           :key {:code code,
                 :logical logical,
                 :location (or location :standard)}})))


(defn- focus-cmd
  [n t op focus-id node-id]
  (u/rt n
        t
        :subscription
        {:subscription/op op, :focus/id focus-id, :node-id node-id}))


(def ^:private t u/t0)


(defn- boot
  [& {:keys [geometry subs profile profile-id]}]
  (vec (concat
         [(rt 0 t :terminal (space))]
         (when geometry [(rt 1 t :geometry geometry)])
         [(rt 2 t
              :profile (if (or profile profile-id)
                         (u/input-profile (merge {:profile-id (or profile-id
                                                                  u/profile-id)}
                                                 profile))
                         (u/input-profile {})))]
         (map-indexed (fn [i s] (rt (+ 3 i) t :subscription s)) (or subs [])))))


(defn- scenario-tap-single
  []
  (into (boot :geometry (geometry :recognizers [(tap-decl [node :tap])])
              :subs [(sub "save-handler-1" :tap)])
        [(ptr 10 t :down 11 40.0 20.0) (ptr 11 (+ t 50000) :up 11 41.0 21.0)]))


(defn- scenario-tap-two-contact
  []
  (into (boot :geometry (geometry :recognizers
                                  [(contacts-tap-decl [node :tap] 2)])
              :subs [(sub "two" :tap)])
        [(ptr 10 t :down 11 40.0 20.0) (ptr 11 (+ t 1000) :down 12 60.0 25.0)
         (ptr 12 (+ t 5000) :up 11 41.0 21.0)
         (ptr 13 (+ t 6000) :up 12 61.0 26.0)]))


(defn- scenario-tap-three-contact
  []
  (into
    (boot :geometry (geometry :recognizers [(contacts-tap-decl [node :tap] 3)])
          :subs [(sub "three" :tap)])
    [(ptr 10 t :down 11 40.0 20.0) (ptr 11 (+ t 1000) :down 12 60.0 25.0)
     (ptr 12 (+ t 2000) :down 13 80.0 30.0) (ptr 13 (+ t 5000) :up 11 41.0 21.0)
     (ptr 14 (+ t 6000) :up 12 61.0 26.0)
     (ptr 15 (+ t 7000) :up 13 81.0 31.0)]))


(defn- scenario-tap-double
  []
  (into (boot :geometry (geometry :recognizers [(double-tap-decl [node :tap])])
              :subs [(sub "d" :tap)])
        [(ptr 10 t :down 11 40.0 20.0) (ptr 11 (+ t 10000) :up 11 40.0 20.0)
         (ptr 12 (+ t 50000) :down 11 41.0 20.5)
         (ptr 13 (+ t 60000) :up 11 41.0 20.5)]))


(defn- scenario-tap-repeated
  []
  (into (boot :geometry (geometry :recognizers [(multi-tap-decl [node :tap] 3)])
              :subs [(sub "r" :tap)])
        [(ptr 10 t :down 11 40.0 20.0) (ptr 11 (+ t 10000) :up 11 40.0 20.0)
         (ptr 12 (+ t 50000) :down 11 41.0 20.0)
         (ptr 13 (+ t 60000) :up 11 41.0 20.0)
         (ptr 14 (+ t 110000) :down 11 42.0 20.0)
         (ptr 15 (+ t 120000) :up 11 42.0 20.0)]))


(defn- scenario-tap-deferred-revival
  []
  (let [inputs (into (boot :geometry (geometry :recognizers
                                               [(tap-decl [node :one])
                                                (double-tap-decl [node
                                                                  :tapx2])])
                           :subs [(sub "s" :tap)])
                     [(ptr 10 t :down 11 40.0 20.0)
                      (ptr 11 (+ t 10000) :up 11 40.0 20.0)])
        request (first (effect-requests (outputs-of inputs) :start))]
    (into inputs [(timer-fires 12 (+ t 320000) request)])))


(defn- scenario-longpress-accept
  []
  (let [inputs (into (boot :geometry (geometry :recognizers
                                               [(long-press-decl [node :lp])])
                           :subs [(sub "lp" :long-press)])
                     [(ptr 10 t :down 11 40.0 20.0)])
        request (first (effect-requests (outputs-of inputs) :start))]
    (into inputs
          [(timer-fires 11 (+ t 500000) request)
           (ptr 12 (+ t 600000) :up 11 41.0 21.0)])))


(defn- scenario-longpress-early-up
  []
  (into (boot :geometry (geometry :recognizers [(long-press-decl [node :lp])]))
        [(ptr 10 t :down 11 40.0 20.0) (ptr 11 (+ t 100000) :up 11 41.0 21.0)]))


(defn- scenario-longpress-move-reject
  []
  (into (boot :geometry (geometry :recognizers [(long-press-decl [node :lp])]))
        [(ptr 10 t :down 11 40.0 20.0) (ptr 11 (+ t 100000) :move 11 100.0 80.0)
         (ptr 12 (+ t 110000) :up 11 100.0 80.0)]))


(defn- scenario-longpress-cancel
  []
  (let [inputs (into (boot :geometry
                           (geometry :recognizers
                                     [(long-press-decl [node :lp])]))
                     [(ptr 10 t :down 11 40.0 20.0)])
        request (first (effect-requests (outputs-of inputs) :start))]
    (into inputs
          [(timer-fires 11 (+ t 500000) request)
           (ptr 12 (+ t 600000) :cancel 11 41.0 21.0)])))


;; A stationary long press progresses through the explicit timer tuple
;; alone: no heartbeat packets arrive between down and the timer.
(defn- scenario-longpress-stationary
  []
  (let [inputs (into (boot :geometry (geometry :recognizers
                                               [(long-press-decl [node :lp])])
                           :subs [(sub "lp" :long-press)])
                     [(ptr 10 t :down 11 40.0 20.0)])
        request (first (effect-requests (outputs-of inputs) :start))]
    (into inputs
          [(timer-fires 11 (+ t 500000) request)
           (ptr 12 (+ t 800000) :up 11 40.0 20.0)])))


(defn- scenario-child-tap-ancestor-pan
  []
  (into (boot :geometry (path-geometry
                          :path [{:node-id ::scroll,
                                  :recognizers [(pan-decl ::scroll
                                                          [::scroll :pan]
                                                          {:axis :y})],
                                  :touch-action :none}
                                 {:node-id node,
                                  :recognizers [(tap-decl node [node :tap])],
                                  :touch-action :manipulation}]
                          :node-id node
                          :x 0
                          :y 0
                          :width 300
                          :height 600)
              :subs [(sub "scroll" ::scroll :pan) (sub "tap" node :tap)])
        [(ptr 10 t :down 11 40.0 20.0)
         ;; movement past pan slop on the y axis accepts the ancestor pan
         (ptr 11 (+ t 10000) :move 11 45.0 80.0)
         (ptr 12 (+ t 20000) :up 11 45.0 80.0)]))


(defn- scenario-pan-axis-y
  []
  (into (boot :geometry (geometry :recognizers
                                  [(pan-decl [node :pan] {:axis :y})])
              :subs [(sub "p" :pan)])
        [(ptr 10 t :down 11 40.0 20.0) (ptr 11 (+ t 10000) :move 11 42.0 80.0)
         (ptr 12 (+ t 20000) :move 11 44.0 140.0)
         (ptr 13 (+ t 30000) :up 11 44.0 140.0)]))


(defn- scenario-pan-free-leaving-rect
  []
  (into (boot :geometry (geometry :recognizers [(pan-decl [node :pan]
                                                          {:axis :free})]
                                  :width 40
                                  :height 40)
              :subs [(sub "p" :pan)])
        [(ptr 10 t :down 11 30.0 20.0)
         ;; captured movement far outside the original rectangle
         (ptr 11 (+ t 10000) :move 11 300.0 400.0)
         (ptr 12 (+ t 20000) :up 11 300.0 400.0)]))


(defn- scenario-pan-end-with-fling
  []
  (into (boot :geometry (geometry :recognizers
                                  [(pan-decl [node :pan] {:coexistence :scroll})
                                   (fling-decl [node :fling])])
              :subs [])
        [(ptr 10 t :down 11 40.0 20.0) (ptr 11 (+ t 20000) :move 11 70.0 20.0)
         (ptr 12 (+ t 40000) :up 11 140.0 20.0)]))


(defn- scenario-pan-end-without-fling
  []
  (into (boot :geometry
              (geometry :recognizers
                        [(pan-decl [node :pan] {:coexistence :scroll})
                         (fling-decl [node :fling])]))
        [(ptr 10 t :down 11 40.0 20.0) (ptr 11 (+ t 20000) :move 11 70.0 20.0)
         ;; a slow terminal up: below fling velocity
         (ptr 12 (+ t 400000) :up 11 80.0 20.0)]))


;; Distance and duration exactly at their inclusive limits: 48 pixels in
;; 500000 microseconds, with terminal velocity above the minimum.
(defn- scenario-swipe-boundaries
  []
  (into (boot :geometry (geometry :recognizers [(swipe-decl [node :swipe])])
              :subs [(sub "sw" :swipe)])
        [(ptr 10 t :down 11 40.0 20.0) (ptr 11 (+ t 496000) :move 11 64.0 20.0)
         ;; distance exactly 48, duration exactly 500000
         (ptr 12 (+ t 500000) :up 11 88.0 20.0)]))


(defn- scenario-transform-grow
  []
  (into
    (boot :geometry (geometry :recognizers [(transform-decl [node :transform])])
          :subs [(sub "tr" :transform)])
    [(ptr 10 t :down 11 100.0 200.0) (ptr 11 (+ t 10000) :move 11 130.0 205.0)
     (ptr 12 (+ t 20000) :down 12 160.0 200.0)
     (ptr 13 (+ t 30000) :move 12 200.0 200.0)
     (ptr 14 (+ t 40000) :up 11 130.0 205.0)
     (ptr 15 (+ t 50000) :up 12 200.0 200.0)]))


(defn- scenario-cooperative-scale-rotation
  []
  (into
    (boot :geometry (geometry :recognizers
                              [(scale-decl [node :scale] ::pinch-rotate)
                               (rotation-decl [node :rotation] ::pinch-rotate)])
          :subs [(sub "sc" :scale) (sub "ro" :rotation)])
    [(ptr 10 t :down 11 100.0 200.0) (ptr 11 (+ t 10000) :down 12 160.0 200.0)
     (ptr 12 (+ t 20000) :move 12 200.0 240.0)
     (ptr 13 (+ t 30000) :move 12 250.0 290.0)
     (ptr 14 (+ t 40000) :up 11 100.0 200.0)
     (ptr 15 (+ t 50000) :up 12 250.0 290.0)]))


(defn- scenario-join-contacts-changed-order
  []
  (into (boot :geometry (geometry :recognizers
                                  [(pan-decl [node :pan]
                                             {:contacts {:min 1, :max 5},
                                              :join-after-accept true})])
              :subs [(sub "p" :pan)])
        [(ptr 10 t :down 11 40.0 20.0) (ptr 11 (+ t 10000) :move 11 80.0 20.0)
         ;; a second contact joins the accepted pan arena
         (ptr 12 (+ t 20000) :down 12 100.0 60.0)
         (ptr 13 (+ t 30000) :move 11 90.0 20.0)
         (ptr 14 (+ t 40000) :up 11 90.0 20.0)
         (ptr 15 (+ t 50000) :up 12 100.0 60.0)]))


;; A bridging down whose path intersects two unresolved arenas merges them
;; into the oldest arena and adds its own remaining path candidates.
(defn- scenario-bridge-merge
  []
  (let [x-entry (fn []
                  {:node-id ::x,
                   :recognizers
                   [(pan-decl ::x [::x :pan] {:contacts {:min 1, :max 3}})],
                   :touch-action :none})
        y-entry (fn []
                  {:node-id ::y,
                   :recognizers
                   [(pan-decl ::y [::y :pan] {:contacts {:min 1, :max 3}})],
                   :touch-action :none})]
    (into (boot :geometry
                (geometry
                  :nodes
                  [{:node-id ::x,
                    :interaction/path [(x-entry)],
                    :touch-action :none,
                    :regions [{:bounds {:x 0, :y 0, :width 100, :height 100},
                               :paint-order 10}]}
                   {:node-id ::y,
                    :interaction/path [(y-entry)],
                    :touch-action :none,
                    :regions [{:bounds {:x 200, :y 0, :width 100, :height 100},
                               :paint-order 11}]}
                   {:node-id ::bridge,
                    :interaction/path [(x-entry) (y-entry)
                                       {:node-id ::bridge,
                                        :recognizers
                                        [(tap-decl ::bridge [::bridge :tap])],
                                        :touch-action :none}],
                    :touch-action :none,
                    :regions [{:bounds {:x 0, :y 200, :width 390, :height 200},
                               :paint-order 12}]}]))
          [(ptr 10 t :down 11 50.0 50.0)
           (ptr 11 (+ t 10000) :down 12 250.0 50.0)
           ;; the bridging down merges both unresolved arenas
           (ptr 12 (+ t 20000) :down 13 60.0 250.0)
           (ptr 13 (+ t 30000) :up 11 50.0 50.0)
           (ptr 14 (+ t 40000) :up 12 250.0 50.0)
           (ptr 15 (+ t 50000) :up 13 60.0 250.0)])))


(defn- scenario-late-join-after-accept
  []
  (into
    (boot :geometry (geometry :recognizers [(transform-decl [node :transform])])
          :subs [(sub "tr" :transform)])
    [(ptr 10 t :down 11 100.0 200.0) (ptr 11 (+ t 10000) :move 11 130.0 205.0)
     ;; the accepted transform admits the joining contact
     (ptr 12 (+ t 20000) :down 12 160.0 200.0)
     (ptr 13 (+ t 30000) :up 11 130.0 205.0)
     (ptr 14 (+ t 40000) :up 12 160.0 200.0)]))


;; A one-contact pan with join-after-accept false: the second down creates
;; an independent arena instead.
(defn- scenario-late-join-without-accept
  []
  (into (boot :geometry
              (geometry :recognizers
                        [(pan-decl [node :pan] {:contacts {:min 1, :max 2}})]))
        [(ptr 10 t :down 11 40.0 20.0) (ptr 11 (+ t 10000) :move 11 80.0 20.0)
         (ptr 12 (+ t 20000) :down 12 100.0 60.0)
         (ptr 13 (+ t 30000) :up 11 80.0 20.0)
         (ptr 14 (+ t 40000) :up 12 100.0 60.0)]))


(defn- scenario-path-disjoint-concurrent
  []
  (into (boot
          :geometry
          (geometry
            :nodes
            [{:node-id ::a,
              :interaction/path [{:node-id ::a,
                                  :recognizers [(tap-decl ::a [::a :tap])],
                                  :touch-action :none}],
              :touch-action :none,
              :regions [{:bounds {:x 0, :y 0, :width 100, :height 100},
                         :paint-order 10}]}
             {:node-id ::b,
              :interaction/path [{:node-id ::b,
                                  :recognizers [(tap-decl ::b [::b :tap])],
                                  :touch-action :none}],
              :touch-action :none,
              :regions [{:bounds {:x 200, :y 0, :width 100, :height 100},
                         :paint-order 11}]}])
          :subs [(sub "a" ::a :tap) (sub "b" ::b :tap)])
        [(ptr 10 t :down 11 50.0 50.0) (ptr 11 (+ t 1000) :down 12 250.0 50.0)
         (ptr 12 (+ t 2000) :up 11 51.0 51.0)
         (ptr 13 (+ t 3000) :up 12 251.0 51.0)]))


(defn- scenario-lift-end
  []
  (into (boot :geometry (geometry :recognizers
                                  [(pan-decl [node :pan] {:contact-loss :end})])
              :subs [(sub "p" :pan)])
        [(ptr 10 t :down 11 40.0 20.0) (ptr 11 (+ t 10000) :move 11 80.0 20.0)
         (ptr 12 (+ t 20000) :up 11 80.0 20.0)]))


(defn- scenario-lift-hold
  []
  (into (boot :geometry (geometry :recognizers
                                  [(pan-decl [node :pan]
                                             {:contacts {:min 2, :max 2},
                                              :contact-loss :hold})])
              :subs [(sub "p" :pan)])
        [(ptr 10 t :down 11 40.0 20.0) (ptr 11 (+ t 1000) :down 12 60.0 20.0)
         (ptr 12 (+ t 10000) :move 11 40.0 80.0)
         ;; one contact lifts: updates pause below the minimum
         (ptr 13 (+ t 20000) :up 11 40.0 80.0)
         ;; a move while paused emits no update
         (ptr 14 (+ t 30000) :move 12 61.0 20.0)
         ;; the held gesture is finally cancelled by a terminal reset
         (rt 15 (+ t 40000)
             :terminal {:message/kind :dao.terminal/reset,
                        :generation-id "fresh-generation"})]))


(defn- scenario-lift-degrade
  []
  (into
    (boot :geometry (geometry :recognizers [(transform-decl [node :transform])])
          :subs [(sub "tr" :transform)])
    [(ptr 10 t :down 11 100.0 200.0) (ptr 11 (+ t 1000) :down 12 160.0 200.0)
     (ptr 12 (+ t 10000) :move 11 140.0 240.0)
     ;; degrade keeps the gesture with one remaining contact
     (ptr 13 (+ t 20000) :up 12 160.0 200.0)
     (ptr 14 (+ t 30000) :move 11 150.0 250.0)
     (ptr 15 (+ t 40000) :up 11 150.0 250.0)]))


(defn- scenario-contact-overflow
  []
  (into
    (boot :geometry (geometry :recognizers [(contacts-tap-decl [node :tap] 1)]))
    [(ptr 10 t :down 11 40.0 20.0)
     ;; a down beyond the contact maximum rejects the tap
     (ptr 11 (+ t 1000) :down 12 60.0 25.0) (ptr 12 (+ t 2000) :up 11 40.0 20.0)
     (ptr 13 (+ t 3000) :up 12 60.0 25.0)]))


;; A down whose path intersects only an accepted arena that does not admit
;; joins creates an independent arena omitting the owned exclusive
;; candidate; the other path candidates remain eligible.
(defn- scenario-owned-candidate-omitted
  []
  (into
    (boot :geometry
          (geometry
            :nodes
            [{:node-id ::held,
              :interaction/path
              [{:node-id ::held,
                :recognizers [(transform-decl ::held [::held :transform])],
                :touch-action :none}],
              :touch-action :none,
              :regions [{:bounds {:x 0, :y 0, :width 390, :height 300},
                         :paint-order 10}]}
             {:node-id ::later,
              :interaction/path
              [{:node-id ::held,
                :recognizers [(transform-decl ::held [::held :transform])],
                :touch-action :none}
               {:node-id ::later,
                :recognizers [(tap-decl ::later [::later :tap])],
                :touch-action :none}],
              :touch-action :none,
              :regions [{:bounds {:x 0, :y 300, :width 390, :height 300},
                         :paint-order 11}]}]))
    [(ptr 10 t :down 11 100.0 100.0)
     ;; the transform accepts on translation slop
     (ptr 11 (+ t 10000) :move 11 140.0 100.0)
     ;; the second down intersects the accepted arena, which does not
     ;; admit joins: an independent arena is created without the owned
     ;; transform candidate but with the later tap
     (ptr 12 (+ t 20000) :down 12 100.0 400.0)
     (ptr 13 (+ t 30000) :up 12 101.0 401.0)
     (ptr 14 (+ t 40000) :up 11 140.0 100.0)]))


(defn- scenario-capture-across-region
  []
  (into (boot :geometry
              (geometry
                :nodes
                [{:node-id ::under,
                  :interaction/path [{:node-id ::under,
                                      :recognizers
                                      [(tap-decl ::under [::under :tap])],
                                      :touch-action :none}],
                  :touch-action :none,
                  :regions [{:bounds
                             {:x 100, :y 100, :width 100, :height 100},
                             :paint-order 10}]}
                 {:node-id ::over,
                  :interaction/path
                  [{:node-id ::over,
                    :recognizers [(pan-decl ::over [::over :pan] {})],
                    :touch-action :none}],
                  :touch-action :none,
                  :regions [{:bounds {:x 0, :y 0, :width 300, :height 300},
                             :paint-order 20}]}]
                :node-id ::over)
              :subs [(sub "pan" ::over :pan)])
        [(ptr 10 t :down 11 150.0 150.0)
         ;; captured movement crosses the under region: no retarget
         (ptr 11 (+ t 10000) :move 11 280.0 150.0)
         (ptr 12 (+ t 20000) :up 11 280.0 150.0)]))


(defn- scenario-edge-pan-delivered
  []
  (into (boot :geometry (geometry :recognizers [(edge-pan-decl [node :edge])]
                                  :x 0
                                  :width 60)
              :subs [(sub "e" :edge-pan)])
        [(ptr 10 t :down 11 10.0 200.0)
         ;; inward displacement past slop accepts the edge pan
         (ptr 11 (+ t 10000) :move 11 80.0 200.0)
         (ptr 12 (+ t 20000) :up 11 80.0 200.0)]))


(defn- scenario-edge-pan-cancelled
  []
  (let [inputs (into (boot :geometry (geometry :recognizers [(edge-pan-decl
                                                               [node :edge])]
                                               :x 0
                                               :width 60)
                           :subs [(sub "e" :edge-pan)])
                     [(ptr 10 t :down 11 10.0 200.0)
                      (ptr 11 (+ t 10000) :move 11 80.0 200.0)])]
    (into inputs [(ptr 12 (+ t 20000) :cancel 11 80.0 200.0)])))


;; A down outside the edge strip never starts the recognizer: an
;; application must not assume every configured edge is interceptable.
(defn- scenario-edge-pan-never-qualifies
  []
  (into
    (boot :geometry
          (geometry :recognizers [(edge-pan-decl [node :edge])] :x 0 :width 60))
    [(ptr 10 t :down 11 200.0 200.0) (ptr 11 (+ t 10000) :move 11 300.0 200.0)
     (ptr 12 (+ t 20000) :up 11 300.0 200.0)]))


(defn- scenario-pressure-with
  []
  (into (boot :geometry (geometry :recognizers [(pressure-decl [node :press])])
              :profile {:capabilities #{:pressure}}
              :subs [(sub "pr" :pressure-press)])
        [(ptr 10 t :down 11 40.0 20.0 :pressure 0.2)
         (ptr 11 (+ t 10000) :move 11 41.0 21.0 :pressure 0.7)
         (ptr 12 (+ t 20000) :move 11 41.0 22.0 :pressure 0.75)
         (ptr 13 (+ t 30000) :up 11 41.0 22.0 :pressure 0.4)]))


(defn- scenario-pressure-without
  []
  (into (boot :geometry (geometry :recognizers [(pressure-decl [node :press])])
              :profile {:capabilities #{}})
        [(ptr 10 t :down 11 40.0 20.0) (ptr 11 (+ t 10000) :move 11 41.0 21.0)
         (ptr 12 (+ t 20000) :up 11 41.0 21.0)]))


(defn- scenario-capture-across-frames
  []
  (let [base (boot :geometry (geometry :recognizers [(pan-decl [node :pan])])
                   :subs [(sub "p" :pan)])]
    (into base
          [(ptr 10 t :down 11 40.0 20.0)
           ;; a new frame presents and moves the target: capture persists
           (rt 11 (+ t 5000) :geometry (geometry :frame-id 43 :x 200 :y 300))
           (ptr 12 (+ t 10000) :move 11 80.0 20.0)
           ;; the target disappears entirely: capture still persists
           (rt 13 (+ t 15000)
               :geometry {:message/kind :dao.terminal/presented-geometry,
                          :generation-id u/generation,
                          :frame-id 44,
                          :coordinate-space-id u/space-id,
                          :nodes []}) (ptr 14 (+ t 20000) :move 11 120.0 20.0)
           (ptr 15 (+ t 30000) :up 11 120.0 20.0)])))


(defn- scenario-frames-rejected-skipped
  []
  (into (boot :geometry (geometry :recognizers [(pan-decl [node :pan])]))
        [(ptr 10 t :down 11 40.0 20.0)
         (rt 11 (+ t 5000)
             :terminal {:message/kind :dao.terminal/rejection,
                        :submission-id 9,
                        :reason :invalid})
         (rt 12 (+ t 6000)
             :terminal {:message/kind :dao.terminal/frame-skipped,
                        :submission-id 10})
         (ptr 13 (+ t 10000) :move 11 80.0 20.0)
         (ptr 14 (+ t 20000) :up 11 80.0 20.0)]))


(defn- scenario-terminal-reset
  []
  (into (boot :geometry (geometry :recognizers [(pan-decl [node :pan])])
              :subs [(sub "p" :pan)])
        [(ptr 10 t :down 11 40.0 20.0) (ptr 11 (+ t 10000) :move 11 80.0 20.0)
         (rt 12 (+ t 15000)
             :terminal {:message/kind :dao.terminal/reset,
                        :generation-id "fresh-generation"})
         ;; a new generation boot follows the reset
         (rt 13 (+ t 20000)
             :terminal (u/coordinate-space-change {:generation-id
                                                   "fresh-generation",
                                                   :old-coordinate-space-id nil,
                                                   :coordinate-space-id 9,
                                                   :width 390.0,
                                                   :height 844.0}))]))


(defn- scenario-coordinate-space-mismatch
  []
  (into (boot :geometry (geometry :recognizers [(tap-decl [node :tap])]))
        [(u/rt 10 t
               :pointer (u/pointer-packet {:phase :down,
                                           :id 11,
                                           :x 40.0,
                                           :y 20.0,
                                           :time-us t,
                                           :input-seq 10,
                                           :coordinate-space-id 8}))]))


(defn- scenario-stale-generation
  []
  (into (boot :geometry (geometry :recognizers [(tap-decl [node :tap])]))
        [(rt 10 t
             :geometry (u/presented-geometry {:generation-id "other-generation",
                                              :frame-id 50}))]))


(defn- scenario-profile-mismatch
  []
  (into (boot :geometry (geometry :recognizers [(tap-decl [node :tap])]))
        [(ptr 10 t :down 11 40.0 20.0 :frame-id 9)]))


(defn- scenario-duplicate-pointer-down
  []
  (into (boot :geometry (geometry :recognizers [(tap-decl [node :tap])]))
        [(ptr 10 t :down 11 40.0 20.0) (ptr 11 (+ t 1000) :down 11 50.0 30.0)
         (ptr 12 (+ t 2000) :up 11 50.0 30.0)]))


(defn- scenario-orphan-pointer-packet
  []
  (into (boot :geometry (geometry :recognizers [(tap-decl [node :tap])]))
        [(ptr 10 t :move 11 40.0 20.0) (ptr 11 (+ t 1000) :up 11 40.0 20.0)]))


(defn- scenario-input-sequence-gap
  []
  (into (boot :geometry (geometry :recognizers [(pan-decl [node :pan])]))
        [(ptr 10 t :down 11 40.0 20.0)
         ;; input-seq jumps from 10 to 14: the observed gap is explicit
         (u/rt 11 (+ t 10000)
               :pointer (u/pointer-packet {:phase :move,
                                           :id 11,
                                           :x 80.0,
                                           :y 20.0,
                                           :time-us (+ t 10000),
                                           :input-seq 14}))]))


(defn- scenario-no-active-frame
  []
  (into (boot nil) [(ptr 10 t :down 11 40.0 20.0)]))


(defn- scenario-future-frame
  []
  (into (boot :geometry (geometry :recognizers [(tap-decl [node :tap])]))
        [(ptr 10 t :down 11 40.0 20.0 :frame-id 99)]))


(defn- scenario-stale-frame
  []
  (into (boot :geometry (geometry :recognizers [(tap-decl [node :tap])]))
        [(rt 10 t :geometry (geometry :frame-id 41))]))


(defn- scenario-unsupported-region
  []
  (into (boot :geometry
              (u/presented-geometry {:node-id node,
                                     :recognizers [(tap-decl node [node :tap])],
                                     :frame-id 43}))
        ;; the invalid region rides the same geometry value
        [(u/rt 10 t
               :geometry (update-in
                           (u/presented-geometry
                             {:node-id node,
                              :recognizers [(tap-decl node [node :tap])],
                              :frame-id 43})
                           [:nodes 0 :regions]
                           conj
                           {:bounds {:x 0, :y 0, :width -5, :height 10},
                            :paint-order 101}))]))


;; Local scroll and animation present new frames without minting a new
;; coordinate space: capture and recognition continue.
(defn- scenario-no-remint
  []
  (let [base (boot :geometry (geometry :recognizers [(pan-decl [node :pan])])
                   :subs [(sub "p" :pan)])]
    (into base
          [(ptr 10 t :down 11 40.0 20.0)
           (rt 11 (+ t 5000) :geometry (geometry :frame-id 43 :x 10 :y 10))
           (ptr 12 (+ t 10000) :move 11 80.0 20.0)
           (ptr 13 (+ t 20000) :up 11 80.0 20.0)])))


;; The timer result carries exactly the pointer's timestamp: canonical
;; source order steps the pointer first, so the up rejects the long press
;; before the timer could accept it, and the later timer result is late.
(defn- scenario-timer-deadline-tie
  []
  (let [inputs (into (boot :geometry
                           (geometry :recognizers
                                     [(long-press-decl [node :lp])]))
                     [(ptr 10 t :down 11 40.0 20.0)])
        request (first (effect-requests (outputs-of inputs) :start))]
    (into inputs
          [(ptr 11 (+ t 500000) :up 11 41.0 21.0)
           (timer-fires 12 (+ t 500000) request)])))


(defn- scenario-timer-stale-sequence
  []
  (let [inputs (into (boot :geometry
                           (geometry :recognizers
                                     [(long-press-decl [node :lp])]))
                     [(ptr 10 t :down 11 40.0 20.0)])
        request (first (effect-requests (outputs-of inputs) :start))]
    (into inputs
          [(u/rt 11 (+ t 500000)
                 :timer (assoc
                          (dissoc request :effect/kind :timer/op :deadline-us)
                          :input/kind :dao.gui.event/timer-fired
                          :timer-seq 7
                          :time-us (+ t 500000)))])))


(defn- scenario-late-runtime-input
  []
  (into (boot :geometry (geometry :recognizers [(tap-decl [node :tap])]))
        [(rt 10 (+ t 1000) :subscription (sub "s1" :tap))
         (rt 11 (+ t 500) :subscription (u/sub-remove "s1"))]))


(defn- scenario-predicted-miscorrection
  []
  (into (boot :geometry (geometry :recognizers [(tap-decl [node :tap])])
              :subs [(sub "s" :tap)])
        [(ptr 10 t :down 11 40.0 20.0)
         (ptr 11 (+ t 10000)
              :move 11
              41.0 21.0
              :samples [(u/sample (+ t 9999) 400.0 400.0 :kind :predicted)])
         (ptr 12 (+ t 50000) :up 11 41.0 21.0)]))


(defn- scenario-input-loss-multi-arena
  []
  (into (boot
          :geometry
          (geometry
            :nodes
            [{:node-id ::a,
              :interaction/path [{:node-id ::a,
                                  :recognizers [(pan-decl ::a [::a :pan] {})],
                                  :touch-action :none}],
              :touch-action :none,
              :regions [{:bounds {:x 0, :y 0, :width 100, :height 100},
                         :paint-order 10}]}
             {:node-id ::b,
              :interaction/path [{:node-id ::b,
                                  :recognizers [(pan-decl ::b [::b :pan] {})],
                                  :touch-action :none}],
              :touch-action :none,
              :regions [{:bounds {:x 200, :y 0, :width 100, :height 100},
                         :paint-order 11}]}]))
        [(ptr 10 t :down 11 50.0 50.0) (ptr 11 (+ t 1000) :down 12 250.0 50.0)
         ;; one retention gap cancels both active arenas
         (rt 12 (+ t 20000)
             :terminal {:message/kind :dao.terminal/input-loss,
                        :generation-id u/generation,
                        :after-input-seq 10,
                        :before-input-seq 12,
                        :affected-pointer-ids #{11 12},
                        :reason :stream-capacity})]))


(defn- scenario-unrecognized-event-kind
  []
  (into (boot :geometry (geometry :recognizers [(tap-decl [node :tap])]))
        [(u/rt 10 t :network {:input/kind :pointer})]))


;; ---------------------------------------------------------------------------
;; Custom machine scenarios
;; ---------------------------------------------------------------------------

(def custom-tap-machine
  {:machine/version 1,
   :initial :possible,
   :state {:origin nil},
   :windows {:motion {:capacity 8}},
   :states {:possible
            [{:on :pointer/down,
              :when [:= [:contacts/count] 1],
              :actions [[:state/assoc :origin [:contacts/centroid]]
                        [:arena/hold]]}
             {:on :pointer/move,
              :when [:> [:distance [:state/get :origin] [:contacts/centroid]]
                     [:setting :motion/slop]],
              :actions [[:arena/reject] [:goto :rejected]]}
             {:on :pointer/up,
              :when [:<= [:elapsed-us] [:setting :tap/max-duration-us]],
              :actions [[:arena/accept]
                        [:emit :recognized
                         {:count 1,
                          :contacts 1,
                          :duration-us [:elapsed-us],
                          :position [:contacts/centroid]}] [:goto :ended]]}
             {:on :pointer/cancel,
              :when true,
              :actions [[:arena/reject] [:goto :rejected]]}],
            :ended [],
            :rejected []}})


(defn- custom-decl
  ([id] (custom-decl node id custom-tap-machine))
  ([id machine-data] (custom-decl node id machine-data))
  ([_node id machine-data]
   {:recognizer/id id,
    :gesture/kind :tap,
    :machine machine-data,
    :config {},
    :arena {:priority 0, :mode :exclusive, :coexistence/group nil}}))


(defn- scenario-machine-custom-tap
  []
  (into (boot :geometry (geometry :recognizers [(custom-decl [node :custom])])
              :subs [(sub "c" :tap)])
        [(ptr 10 t :down 11 40.0 20.0) (ptr 11 (+ t 10000) :move 11 41.0 21.0)
         (ptr 12 (+ t 20000) :up 11 41.0 21.0)]))


;; Ordered guards: the first true transition runs, later ones never do.
(defn- scenario-machine-transition-order
  []
  (let [ordered {:machine/version 1,
                 :initial :possible,
                 :state {:seen :none},
                 :windows {},
                 :states
                 {:possible
                  [{:on :pointer/move,
                    :when [:= [:state/get :seen] :none],
                    :actions [[:state/assoc :seen :first] [:arena/hold]]}
                   {:on :pointer/move,
                    :when true,
                    :actions [[:state/assoc :seen :second] [:arena/hold]]}
                   {:on :pointer/up,
                    :when [:= [:state/get :seen] :first],
                    :actions [[:arena/accept]
                              [:emit :recognized
                               {:count [:contacts/count],
                                :contacts [:contacts/count],
                                :duration-us [:elapsed-us],
                                :position [:contacts/centroid]}]
                              [:goto :ended]]}
                   {:on :pointer/cancel,
                    :when true,
                    :actions [[:arena/reject] [:goto :rejected]]}],
                  :ended [],
                  :rejected []}}]
    (into (boot :geometry
                (geometry :recognizers [(custom-decl [node :ordered] ordered)]))
          [(ptr 10 t :down 11 40.0 20.0) (ptr 11 (+ t 10000) :move 11 41.0 21.0)
           ;; the second move matches both guards: only the first runs
           (ptr 12 (+ t 20000) :move 11 42.0 22.0)
           (ptr 13 (+ t 30000) :up 11 42.0 22.0)])))


(defn- scenario-machine-timers
  []
  (let [ticking {:machine/version 1,
                 :initial :possible,
                 :state {},
                 :windows {},
                 :states
                 {:possible
                  [{:on :pointer/down, :when true, :actions [[:arena/hold]]}
                   {:on :pointer/move,
                    :when true,
                    :actions [[:timer/start :tick [:elapsed-us]]
                              [:arena/hold]]}
                   {:on :pointer/up,
                    :when true,
                    :actions [[:arena/accept] [:goto :ended]]}
                   {:on :pointer/cancel,
                    :when true,
                    :actions [[:arena/reject] [:goto :rejected]]}],
                  :ended [],
                  :rejected []}}
        inputs (into (boot :geometry
                           (geometry :recognizers
                                     [(custom-decl [node :ticking] ticking)]))
                     [(ptr 10 t :down 11 40.0 20.0)
                      (ptr 11 (+ t 10000) :move 11 45.0 20.0)
                      ;; the restart cancels sequence 1 before sequence 2
                      (ptr 12 (+ t 20000) :move 11 50.0 20.0)])
        [fire] (effect-requests (outputs-of inputs) :start)]
    (into inputs [(timer-fires 13 (+ t 30000) fire)])))


(defn- scenario-machine-fault-isolation
  []
  (let [dividing (assoc-in custom-tap-machine
                           [:states :possible]
                           [{:on :pointer/move,
                             :when [:> [:/ [:elapsed-us] 0] 1],
                             :actions [[:arena/reject] [:goto :rejected]]}
                            {:on :pointer/down, :when true, :actions [[:arena/hold]]}
                            {:on :pointer/up,
                             :when true,
                             :actions [[:arena/accept]
                                       [:emit :recognized
                                        {:count 1,
                                         :contacts 1,
                                         :duration-us [:elapsed-us],
                                         :position [:contacts/centroid]}]
                                       [:goto :ended]]}
                            {:on :pointer/cancel,
                             :when true,
                             :actions [[:arena/reject] [:goto :rejected]]}])]
    (into (boot :geometry
                (geometry :recognizers
                          [(custom-decl node [node :dividing] dividing)]))
          [(ptr 10 t :down 11 40.0 20.0)
           ;; division by zero faults only this candidate
           (ptr 11 (+ t 10000) :move 11 41.0 21.0)
           (ptr 12 (+ t 20000) :up 11 41.0 21.0)])))


(defn- invalid-machine-fixture
  "One minimal geometry presenting a machine that violates one validation
  rule: the candidate is omitted with one invalid-recognizer diagnostic."
  [_id mutate]
  (fn []
    (into (boot nil)
          [(u/rt 10 t
                 :geometry (u/presented-geometry
                             {:node-id node,
                              :recognizers [(custom-decl
                                              node
                                              [node :bad]
                                              (mutate custom-tap-machine))],
                              :frame-id 43}))])))


(def ^:private invalid-machine-mutations
  {:invalid-version (fn [m] (assoc m :machine/version 2)),
   :unknown-initial-state (fn [m] (assoc m :initial :nowhere)),
   :invalid-window (fn [m] (assoc-in m [:windows :motion :capacity] 0)),
   :non-keyword-state (fn [m]
                        (-> m
                            (update :states dissoc :ended)
                            (assoc-in [:states "ended"] []))),
   :invalid-transitions (fn [m] (assoc-in m [:states :ended] :not-a-list)),
   :missing-cancel-transition
   (fn [m]
     (update-in m
                [:states :possible]
                (fn [ts]
                  (vec (filter #(not= :pointer/cancel (:on %)) (vec ts)))))),
   :duplicate-transition (fn [m]
                           (update-in m
                                      [:states :possible]
                                      conj
                                      {:on :pointer/down,
                                       :when [:= [:contacts/count] 1],
                                       :actions [[:arena/hold]]})),
   :unknown-selector
   (fn [m] (assoc-in m [:states :possible 0 :on] :pointer/side-ways)),
   :unknown-operator (fn [m]
                       (assoc-in m
                                 [:states :possible 0 :when 1]
                                 [:teleport [:contacts/count]])),
   :unknown-action
   (fn [m] (assoc-in m [:states :possible 0 :actions] [[:arena/fly-away]])),
   :invalid-arity
   (fn [m] (assoc-in m [:states :possible 0 :when] [:< [:contacts/count]])),
   :undeclared-setting
   (fn [m]
     (assoc-in m [:states :possible 1 :when 1] [:setting :motion/top-speed])),
   :non-finite-literal (fn [m] (assoc-in m [:state :origin] ##Inf)),
   :unknown-state
   (fn [m] (assoc-in m [:states :possible 0 :actions 1] [:goto :nowhere])),
   :undeclared-window (fn [m]
                        (assoc-in m
                                  [:states :possible 0 :actions 0]
                                  [:window/push :nowhere [:contacts/centroid]])),
   :illegal-emission-phase
   (fn [m] (assoc-in m [:states :possible 2 :actions 1 1] :tapping)),
   :duplicate-decision (fn [m]
                         (assoc-in m
                                   [:states :possible 2 :actions]
                                   [[:arena/accept] [:arena/reject] [:goto :ended]])),
   :emit-before-accept (fn [m]
                         (assoc-in m
                                   [:states :possible 2 :actions]
                                   [[:emit :recognized {:count 1}] [:arena/accept]
                                    [:goto :ended]])),
   :malformed-transition (fn [m]
                           (update-in m [:states :possible] conj :not-a-map))})


;; ---------------------------------------------------------------------------
;; Fixture registry
;; ---------------------------------------------------------------------------


(defn- scenario-keyboard-focus
  []
  (into (boot :geometry (geometry) :subs [(sub "kb-1" :keyboard)])
        [(focus-cmd 10 t :focus/set ::editor node)
         (keyb 11 0 (+ t 1000) :down :key-a :focus-id ::editor)
         (keyb 12 1 (+ t 2000) :up :key-a :focus-id ::editor)]))


(defn- scenario-keyboard-repeat
  []
  (into (boot :geometry (geometry) :subs [(sub "kb-1" :keyboard)])
        [(focus-cmd 10 t :focus/set ::editor node)
         (keyb 11 0 (+ t 1000) :down :key-a :focus-id ::editor)
         (keyb 12 1 (+ t 2000) :down :key-a :focus-id ::editor :repeat? true)
         (keyb 13 2 (+ t 3000) :up :key-a :focus-id ::editor)]))


(defn- scenario-keyboard-modifier
  []
  (into
    (boot :geometry (geometry) :subs [(sub "kb-1" :keyboard)])
    [(focus-cmd 10 t :focus/set ::editor node)
     (keyb 11 0 (+ t 1000) :down :shift :focus-id ::editor :modifiers #{:shift})
     (keyb 12 1 (+ t 2000) :down :key-a :focus-id ::editor :modifiers #{:shift})
     (keyb 13 2 (+ t 3000) :up :key-a :focus-id ::editor :modifiers #{:shift})
     (keyb 14 3 (+ t 4000) :up :shift :focus-id ::editor)]))


(defn- scenario-keyboard-unfocused
  []
  (into (boot :geometry (geometry) :subs [(sub "kb-1" :keyboard)])
        [(keyb 11 0 (+ t 1000) :down :key-a)
         (keyb 12 1 (+ t 2000) :up :key-a)]))


(defn- scenario-keyboard-focus-replace
  []
  (into (boot :geometry (geometry :node-id ::n1)
              :subs [(sub "kb-1" ::n1 :keyboard) (sub "kb-2" ::n2 :keyboard)])
        [(focus-cmd 10 t :focus/set ::f1 ::n1)
         (keyb 11 0 (+ t 1000) :down :key-a :focus-id ::f1)
         (focus-cmd 12 (+ t 2000) :focus/set ::f2 ::n2)
         (keyb 13 1 (+ t 3000) :up :key-a :focus-id ::f2)]))


(defn- scenario-keyboard-focus-clear
  []
  (into (boot :geometry (geometry) :subs [(sub "kb-1" :keyboard)])
        [(focus-cmd 10 t :focus/set ::editor node)
         (keyb 11 0 (+ t 1000) :down :key-a :focus-id ::editor)
         (focus-cmd 12 (+ t 2000) :focus/clear ::editor node)
         (keyb 13 1 (+ t 3000) :up :key-a)]))


(defn- scenario-keyboard-ordering
  []
  (into (boot :geometry (geometry :recognizers [(tap-decl [node :tap])])
              :subs [(sub "tap" :tap) (sub "kb" :keyboard)])
        [(focus-cmd 10 t :focus/set ::editor node)
         (keyb 11 0 (+ t 1000) :down :key-a :focus-id ::editor)
         (ptr 12 (+ t 2000) :down 11 40.0 20.0)
         (keyb 13 1 (+ t 3000) :up :key-a :focus-id ::editor)
         (ptr 14 (+ t 4000) :up 11 40.0 20.0)]))


(defn- scenario-keyboard-terminal-reset
  []
  (into (boot :geometry (geometry) :subs [(sub "kb-1" :keyboard)])
        [(focus-cmd 10 t :focus/set ::editor node)
         (keyb 11 0 (+ t 1000) :down :key-a :focus-id ::editor)
         (u/rt 12 (+ t 2000)
               :terminal {:message/kind :dao.terminal/reset,
                          :generation-id "new-gen",
                          :time-us (+ t 2000)})
         (rt 13 (+ t 3000) :terminal (space))
         (rt 14 (+ t 3000) :geometry (geometry))
         (rt 15 (+ t 3000) :profile (u/input-profile {}))
         (keyb 16 1 (+ t 4000) :down :key-a :focus-id nil)]))


(defn- scenario-keyboard-diag-duplicate-down
  []
  (into (boot :geometry (geometry) :subs [(sub "kb-1" :keyboard)])
        [(focus-cmd 10 t :focus/set ::editor node)
         (keyb 11 0 (+ t 1000) :down :key-a :focus-id ::editor)
         (keyb 12 1 (+ t 2000) :down :key-a :focus-id ::editor)]))


(defn- scenario-keyboard-diag-orphan-up
  []
  (into (boot :geometry (geometry) :subs [(sub "kb-1" :keyboard)])
        [(focus-cmd 10 t :focus/set ::editor node)
         (keyb 11 0 (+ t 1000) :up :key-a :focus-id ::editor)]))


(defn- scenario-keyboard-diag-malformed
  []
  (into (boot :geometry (geometry) :subs [(sub "kb-1" :keyboard)])
        [(focus-cmd 10 t :focus/set ::editor node)
         (u/rt 11 (+ t 1000)
               :keyboard
               {:input/kind :keyboard,
                :generation-id u/generation,
                :input-seq 0,
                :time-us (+ t 1000),
                :phase :down,
                :focus-id ::editor,
                :repeat? false,
                :modifiers #{},
                :key {:code :key-a, :logical "a", :location :unknown-loc}})
         (u/rt 12 (+ t 2000)
               :keyboard
               {:input/kind :keyboard,
                :generation-id u/generation,
                :input-seq 0,
                :time-us (+ t 2000),
                :phase :down,
                :focus-id ::editor,
                :repeat? false,
                :modifiers #{},
                :key {:code :key-a, :logical "ab", :location :standard}})]))


(defn- scenario-keyboard-diag-focus-clear-stale
  []
  (into (boot :geometry (geometry) :subs [(sub "kb-1" :keyboard)])
        [(focus-cmd 10 t :focus/set ::editor node)
         (focus-cmd 11 (+ t 1000) :focus/clear ::wrong-focus node)]))


(defn- scenario-keyboard-diag-focus-clear-idempotent
  []
  (into (boot :geometry (geometry) :subs [(sub "kb-1" :keyboard)])
        [(focus-cmd 10 t :focus/set ::editor node)
         (focus-cmd 11 (+ t 1000) :focus/clear ::editor node)
         (focus-cmd 12 (+ t 2000) :focus/clear ::editor node)]))


(defn- scenario-keyboard-diag-teardown-focus
  []
  (into (boot :geometry (geometry) :subs [(sub "kb-1" :keyboard)])
        [(focus-cmd 10 t :focus/set ::editor node)
         (u/rt 11 (+ t 1000) :control {:input/kind :dao.gui.event/teardown})]))


(defn- scenario-keyboard-diag-missing-focus
  []
  (into (boot :geometry (geometry) :subs [(sub "kb-1" :keyboard)])
        [(focus-cmd 10 t :focus/set ::editor node)
         (u/rt 11 (+ t 1000)
               :keyboard
               {:input/kind :keyboard,
                :generation-id u/generation,
                :input-seq 0,
                :time-us (+ t 1000),
                :phase :down,
                :repeat? false,
                :modifiers #{},
                :key {:code :key-a, :logical "a", :location :standard}})]))


(defn- scenario-keyboard-diag-repeat-up
  []
  (into (boot :geometry (geometry) :subs [(sub "kb-1" :keyboard)])
        [(focus-cmd 10 t :focus/set ::editor node)
         (keyb 11 0 (+ t 1000) :up :key-a :focus-id ::editor :repeat? true)]))


(defn- scenario-keyboard-diag-unknown-field
  []
  (into (boot :geometry (geometry) :subs [(sub "kb-1" :keyboard)])
        [(focus-cmd 10 t :focus/set ::editor node)
         (u/rt 11 (+ t 1000)
               :keyboard {:input/kind :keyboard,
                          :generation-id u/generation,
                          :input-seq 0,
                          :time-us (+ t 1000),
                          :phase :down,
                          :focus-id ::editor,
                          :repeat? false,
                          :modifiers #{},
                          :key
                          {:code :key-a, :logical "a", :location :standard},
                          :extra-field 42})]))


(defn- scenario-keyboard-diag-focus-mismatch
  []
  (into (boot :geometry (geometry) :subs [(sub "kb-1" :keyboard)])
        [(focus-cmd 10 t :focus/set ::editor node)
         (keyb 11 0 (+ t 1000) :down :key-a :focus-id ::wrong-focus)]))


(defn- scenario-keyboard-diag-focus-lost-mismatch
  []
  (into (boot :geometry (geometry) :subs [(sub "kb-1" :keyboard)])
        [(focus-cmd 10 t :focus/set ::editor node)
         (u/rt 11 (+ t 1000)
               :terminal {:message/kind :dao.terminal/focus-lost,
                          :generation-id u/generation,
                          :time-us (+ t 1000),
                          :focus-id ::wrong-focus})]))


(defn- scenario-keyboard-diag-stale-gen
  []
  (into (boot :geometry (geometry) :subs [(sub "kb-1" :keyboard)])
        [(focus-cmd 10 t :focus/set ::editor node)
         (u/rt 11 (+ t 1000)
               :keyboard
               {:input/kind :keyboard,
                :generation-id "stale-gen",
                :input-seq 0,
                :time-us (+ t 1000),
                :phase :down,
                :focus-id ::editor,
                :repeat? false,
                :modifiers #{},
                :key {:code :key-a, :logical "a", :location :standard}})]))


(defn- scenario-keyboard-gap-independence
  []
  (into (boot :geometry (geometry :recognizers [(tap-decl [node :tap])])
              :subs [(sub "tap" :tap) (sub "kb" :keyboard)])
        [(focus-cmd 10 t :focus/set ::editor node)
         (keyb 11 0 (+ t 1000) :down :key-a :focus-id ::editor)
         (ptr 12 (+ t 2000) :down 11 40.0 20.0)
         ;; pointer gap (14 instead of 13)
         (ptr 14 (+ t 4000) :up 11 40.0 20.0)
         ;; keyboard should still be tracking at 12 (expected next is 12
         ;; since keyb was 11)
         (keyb 12 1 (+ t 5000) :up :key-a :focus-id ::editor)]))


(defn- scenario-keyboard-gap
  []
  (into (boot :geometry (geometry) :subs [(sub "kb-1" :keyboard)])
        [(focus-cmd 10 t :focus/set ::editor node)
         (keyb 11 0 (+ t 1000) :down :key-a :focus-id ::editor)
         (keyb 13 2 (+ t 3000) :down :key-b :focus-id ::editor)]))


(defn- scenario-diagnostic-subscription-cross-kind-kb
  []
  (boot :geometry (geometry)
        :subs [(assoc (sub "bad-kb" :keyboard) :gesture/phases #{:start})]))


(defn- scenario-diagnostic-subscription-cross-kind-gesture
  []
  (boot :geometry (geometry)
        :subs [(assoc (sub "bad-gesture" :tap) :keyboard/phases #{:down})]))


(defn- scenario-keyboard-phase-filter
  []
  (into (boot :geometry (geometry)
              :subs [(assoc (sub "kb-down" :keyboard) :keyboard/phases #{:down})
                     (assoc (sub "kb-up" :keyboard) :keyboard/phases #{:up})])
        [(focus-cmd 10 t :focus/set ::editor node)
         (keyb 11 0 (+ t 1000) :down :key-a :focus-id ::editor)
         (keyb 12 1 (+ t 2000) :up :key-a :focus-id ::editor)]))


(defn- scenario-keyboard-teardown-held
  []
  (into (boot :geometry (geometry)
              :subs [(sub "kb-1" :keyboard)
                     (assoc (sub "kb-2" :keyboard)
                            :keyboard/phases #{:down :up :cancel})])
        [(focus-cmd 10 t :focus/set ::editor node)
         (keyb 11 0 (+ t 1000) :down :key-a :focus-id ::editor)
         (keyb 12 1 (+ t 2000) :down :key-b :focus-id ::editor)
         (u/rt 13 (+ t 3000) :control {:input/kind :dao.gui.event/teardown})]))


;; ---------------------------------------------------------------------------
;; XR (v9-3) spatial raycast, gestures, and diagnostic scenarios
;; ---------------------------------------------------------------------------

(defn- xr-quad
  ([z] (xr-quad 0.0 z))
  ([cx z]
   {:quad3d [[(- cx 1.0) -1.0 z]
             [(+ cx 1.0) -1.0 z]
             [(+ cx 1.0) 1.0 z]
             [(- cx 1.0) 1.0 z]],
    :local-size {:width 200, :height 100}}))


(defn- xr-node
  [id region & recognizers]
  {:node-id id,
   :interaction/path [{:node-id id,
                       :recognizers (if (seq recognizers)
                                      (vec recognizers)
                                      [(tap-decl id [id :tap])]),
                       :touch-action :none}],
   :touch-action :none,
   :regions [region]})


(defn- xr-geom
  [frame-id nodes]
  {:message/kind :dao.terminal/presented-geometry,
   :generation-id u/generation,
   :frame-id frame-id,
   :coordinate-space-id u/space-id,
   :nodes nodes})


(defn- xr-pkt
  [n t phase source-id ox direction & [overrides]]
  (u/rt n
        t
        :xr
        (merge {:input/kind :xr-hand-pinch,
                :generation-id u/generation,
                :xr/session-epoch 1,
                :xr/frame-seq n,
                :input-seq n,
                :time-us t,
                :xr/source-id source-id,
                :xr/tracking-state :tracked,
                :phase phase,
                :ray {:origin [ox 0.0 0.0], :direction direction}}
               overrides)))


(defn- scenario-xr-raycast-quad-and-angled
  []
  (let [flat (xr-node ::flat (xr-quad 0.0 -2.0))
        angled (xr-node ::angled
                        {:quad3d [[3.0 -1.0 -1.0]
                                  [5.0 -1.0 -3.0]
                                  [5.0 1.0 -3.0]
                                  [3.0 1.0 -1.0]],
                         :local-size {:width 200, :height 100}})
        layer-quad (xr-node ::layer-quad
                            (assoc (xr-quad -4.0 -2.0)
                                   :xr/layer? true
                                   :layer/order 1
                                   :layer/submission-index 0
                                   :layer/space :world))
        subs [(assoc (sub "ptr-flat" ::flat :pointer) :raw? true)
              (assoc (sub "ptr-angled" ::angled :pointer) :raw? true)
              (assoc (sub "ptr-layer" ::layer-quad :pointer) :raw? true)]]
    (into (boot :geometry (xr-geom 42 [flat angled layer-quad]) :subs subs)
          [(xr-pkt 10 (+ t 1000) :hover :gaze 0.0 [0.36 0.48 -0.8]
                   {:ray {:origin [0.0 -0.5 0.0], :direction [0.36 0.48 -0.8]}})
           (xr-pkt 11 (+ t 2000) :hover :gaze 4.0 [-0.36 0.48 -0.8])
           (xr-pkt 12 (+ t 3000) :hover :gaze -4.5 [0.0 0.0 -1.0]
                   {:ray {:origin [-4.5 -0.25 0.0], :direction [0.0 0.0 -1.0]}})
           (xr-pkt 13 (+ t 4000) :hover :gaze 10.0 [0.0 0.0 -1.0])])))


(defn- scenario-xr-raycast-cylinder-and-head-locked
  []
  (let [eye-front (xr-node ::eye-front
                           {:quad3d [[1.0 -1.0 2.5]
                                     [-1.0 -1.0 2.5]
                                     [-1.0 1.0 2.5]
                                     [1.0 1.0 2.5]],
                            :local-size {:width 200, :height 100}})
        ;; Stage-resolved :head-locked cylinder (head pose [0 0 0], orientation [0 1 0 0];
        ;; local layer pose [0 0 -1], orientation [0 0 0 1]), emitted in lowered
        ;; :xr/layer? node form directly without :regions.
        head-cylinder {:xr/layer? true,
                       :layer/id ::head-cylinder,
                       :layer/order 0,
                       :layer/submission-index 0,
                       :layer/space :head-locked,
                       :region/space :world-3d,
                       :local-size {:width 200, :height 100},
                       :xr/cylinder {:pose {:position [0.0 0.0 1.0],
                                            :orientation [0.0 1.0 0.0 0.0]},
                                     :radius-m 2.0,
                                     :width-m 2.0,
                                     :height-m 2.0},
                       :op/meta {:node-id ::head-cylinder,
                                 :recognizers [(tap-decl ::head-cylinder
                                                         [::head-cylinder :tap])],
                                 :touch-action :none}}
        world-cylinder (xr-node ::world-cylinder
                                {:xr/layer? true,
                                 :layer/id ::world-cylinder,
                                 :layer/order 2,
                                 :layer/submission-index 1,
                                 :layer/space :world,
                                 :local-size {:width 200, :height 100},
                                 :xr/cylinder {:pose {:position [10.0 0.0 -1.0],
                                                      :orientation [0.0 0.0 0.0 1.0]},
                                               :radius-m 2.0,
                                               :width-m 4.0,
                                               :height-m 4.0}})]
    (into (boot :geometry (xr-geom 42 [eye-front head-cylinder world-cylinder]))
          [(xr-pkt 10 (+ t 1000) :hover :gaze 0.0 [0.0 0.0 1.0]
                   {:ray {:origin [0.0 0.0 2.0], :direction [0.0 0.0 1.0]}})
           (xr-pkt 11 (+ t 2000) :hover :gaze 10.0 [0.48 0.6 -0.64]
                   {:ray {:origin [10.0 0.0 -1.0], :direction [0.48 0.6 -0.64]}})
           (xr-pkt 12 (+ t 3000) :hover :gaze 0.0 [0.0 0.0 -1.0]
                   {:ray {:origin [0.0 0.0 4.0], :direction [0.0 0.0 -1.0]}})])))


(defn- scenario-xr-raycast-composition-order
  []
  (let [wide-quad (fn [z]
                    {:quad3d [[-2.0 -1.0 z] [2.0 -1.0 z] [2.0 1.0 z] [-2.0 1.0 z]],
                     :local-size {:width 400, :height 200}})
        layer (fn [id region order index & [space]]
                (xr-node id (assoc region
                                   :xr/layer? true
                                   :layer/order order
                                   :layer/submission-index index
                                   :layer/space (or space :world))))
        eye (xr-node ::eye (wide-quad -1.0))
        lower-order (layer ::lower-order (xr-quad 0.0 -0.5) 1 9)
        quad (layer ::quad (wide-quad -3.0) 2 0)
        later (layer ::later (xr-quad 0.0 -4.0) 2 1)
        ;; Head pose {:position [0.0 -1.0 -2.0] :orientation [0.0 0.0 0.0 1.0]}
        ;; composed with local pose {:position [0.0 1.0 -3.0] :orientation [0.0 0.0 0.0 1.0]}
        ;; resolves to stage center [0.0 0.0 -5.0] facing +Z.
        head-locked (layer ::head-locked (xr-quad 0.0 -5.0) 5 2 :head-locked)]
    (into (boot :geometry (xr-geom 42 [eye lower-order quad later]))
          [;; At x = -1.5, nearer eye-pass panel (z = -1) loses to compositor quad (z = -3)
           (xr-pkt 10 (+ t 1000) :hover :gaze -1.5 [0.0 0.0 -1.0])
           ;; At x = 0.0, equal :layer/order 2 breaks by higher :layer/submission-index (1 > 0),
           ;; beating lower-order closer layer (z = -0.5) and nearest eye-pass (z = -1).
           (xr-pkt 11 (+ t 2000) :hover :gaze 0.0 [0.0 0.0 -1.0])
           ;; Frame 43 adds stage-resolved :head-locked compositor quad; stationary hover updates.
           (rt 12 (+ t 3000) :geometry (xr-geom 43 [eye lower-order quad later head-locked]))
           (xr-pkt 13 (+ t 4000) :hover :gaze 0.2 [0.0 0.0 -1.0]
                   {:xr/frame-seq 12, :input-seq 12})])))


(defn- scenario-xr-raycast-backface-and-ties
  []
  (let [reversed (fn [cx z]
                   {:quad3d [[(+ cx 1.0) -1.0 z]
                             [(- cx 1.0) -1.0 z]
                             [(- cx 1.0) 1.0 z]
                             [(+ cx 1.0) 1.0 z]],
                    :local-size {:width 200, :height 100}})
        backface-front (xr-node ::backface-front (reversed 0.0 -1.0))
        front-behind (xr-node ::front-behind (xr-quad 0.0 -2.0))
        double-sided (xr-node ::double-sided (assoc (reversed 4.0 -1.5) :region/double-sided? true))
        ez-lo (xr-node ::ez-lo (assoc (xr-quad 8.0 -1.0) :effective-z 2 :op/precedence 99))
        ez-hi (xr-node ::ez-hi (assoc (xr-quad 8.0 -1.0000004) :effective-z 10 :op/precedence 1))
        prec-lo (xr-node ::prec-lo (assoc (xr-quad 12.0 -1.0) :op/precedence 1))
        prec-hi (xr-node ::prec-hi (assoc (xr-quad 12.0 -1.0000004) :op/precedence 2))
        tie-b (xr-node ::tie-b (xr-quad 16.0 -2.0))
        tie-a (xr-node ::tie-a (xr-quad 16.0 -2.0))
        far-high-prec (xr-node ::far-high-prec
                               (assoc (xr-quad 20.0 -3.0) :effective-z 99 :op/precedence 99))
        near-low-prec (xr-node ::near-low-prec
                               (assoc (xr-quad 20.0 -1.25) :effective-z 1 :op/precedence 1))]
    (into (boot :geometry (xr-geom 42 [backface-front front-behind double-sided
                                       ez-lo ez-hi prec-lo prec-hi tie-b tie-a
                                       far-high-prec near-low-prec]))
          [(xr-pkt 10 (+ t 1000) :hover :gaze 0.0 [0.0 0.0 -1.0])
           (xr-pkt 11 (+ t 2000) :hover :gaze 4.0 [0.0 0.0 -1.0])
           (xr-pkt 12 (+ t 3000) :hover :gaze 8.0 [0.0 0.0 -1.0])
           (xr-pkt 13 (+ t 4000) :hover :gaze 12.0 [0.0 0.0 -1.0])
           (xr-pkt 14 (+ t 5000) :hover :gaze 16.0 [0.0 0.0 -1.0])
           (xr-pkt 15 (+ t 6000) :hover :gaze 20.0 [0.0 0.0 -1.0])])))


(defn- scenario-xr-pinch-tap-pan
  []
  (let [panel-node {:node-id ::button,
                    :interaction/path [{:node-id ::scroll,
                                        :recognizers [(pan-decl ::scroll [::scroll :pan] {:axis :free})],
                                        :touch-action :none}
                                       {:node-id ::button,
                                        :recognizers [(tap-decl ::button [::button :tap])],
                                        :touch-action :none}],
                    :touch-action :none,
                    :regions [(xr-quad 0.0 -2.0)]}]
    (into (boot :geometry (xr-geom 42 [panel-node])
                :subs [(sub "tap" ::button :tap)
                       (sub "scroll" ::scroll :pan)])
          [;; Pinch tap within slop wins child ::button
           (xr-pkt 10 (+ t 1000) :down :right-hand 0.0 [0.0 0.0 -1.0])
           (xr-pkt 11 (+ t 20000) :up :right-hand 0.0 [0.0 0.0 -1.0])
           ;; Controller pointer pan past slop rejects child ::button and accepts ancestor ::scroll
           (xr-pkt 12 (+ t 40000) :down :controller-0 0.0 [0.0 0.0 -1.0]
                   {:input/kind :xr-pointer})
           (xr-pkt 13 (+ t 50000) :move :controller-0 0.3 [0.0 0.0 -1.0]
                   {:input/kind :xr-pointer})
           (xr-pkt 14 (+ t 60000) :move :controller-0 0.6 [0.0 0.0 -1.0]
                   {:input/kind :xr-pointer})
           (xr-pkt 15 (+ t 70000) :up :controller-0 0.6 [0.0 0.0 -1.0]
                   {:input/kind :xr-pointer})])))


(defn- scenario-xr-two-hand-transform
  []
  (let [decl (assoc (transform-decl ::panel [::panel :transform])
                    :config {:contacts {:min 2, :max 2}, :contact-loss :degrade})
        panel (xr-node ::panel (xr-quad 0.0 -2.0) decl)]
    (into (boot :geometry (xr-geom 42 [panel])
                :subs [(sub "transform" ::panel :transform)])
          [(xr-pkt 10 (+ t 1000) :down :left-hand -0.25 [0.0 0.0 -1.0])
           (xr-pkt 11 (+ t 10000) :down :right-hand 0.25 [0.0 0.0 -1.0])
           (xr-pkt 12 (+ t 20000) :move :right-hand 0.75 [0.0 0.0 -1.0])
           (xr-pkt 13 (+ t 30000) :move :right-hand 0.75 [0.0 0.0 -1.0]
                   {:ray {:origin [0.75 0.4 0.0], :direction [0.0 0.0 -1.0]}})
           (xr-pkt 14 (+ t 40000) :up :left-hand -0.25 [0.0 0.0 -1.0])
           (xr-pkt 15 (+ t 50000) :up :right-hand 0.75 [0.0 0.0 -1.0]
                   {:ray {:origin [0.75 0.4 0.0], :direction [0.0 0.0 -1.0]}})])))


(defn- scenario-xr-two-hand-transform-tracking-loss
  []
  (let [decl (assoc (transform-decl ::panel [::panel :transform])
                    :config {:contacts {:min 2, :max 2}, :contact-loss :degrade})
        panel (xr-node ::panel (xr-quad 0.0 -2.0) decl)]
    (into (boot :geometry (xr-geom 42 [panel])
                :subs [(sub "transform" ::panel :transform)])
          [(xr-pkt 10 (+ t 1000) :hover :left-hand -0.25 [0.0 0.0 -1.0])
           (xr-pkt 11 (+ t 10000) :down :left-hand -0.25 [0.0 0.0 -1.0])
           (xr-pkt 12 (+ t 20000) :down :right-hand 0.25 [0.0 0.0 -1.0])
           (xr-pkt 13 (+ t 30000) :move :right-hand 0.75 [0.0 0.0 -1.0])
           ;; Even with phase :up on the packet, :xr/tracking-state :lost cancels
           ;; both hands and the active transform arena without emitting :up.
           (xr-pkt 14 (+ t 40000) :up :left-hand 0.0 [0.0 0.0 -1.0]
                   {:xr/tracking-state :lost})])))


(defn- scenario-xr-tracking-loss-pan-cancel
  []
  (let [panel (xr-node ::panel (xr-quad 0.0 -2.0) (pan-decl ::panel [::panel :pan]))]
    (into (boot :geometry (xr-geom 42 [panel])
                :subs [(sub "pan" ::panel :pan)])
          [(xr-pkt 10 (+ t 1000) :down :left-hand 0.0 [0.0 0.0 -1.0])
           (xr-pkt 11 (+ t 10000) :move :left-hand 0.5 [0.0 0.0 -1.0])
           (update (xr-pkt 12 (+ t 20000) :move :left-hand 0.5 [0.0 0.0 -1.0]
                           {:xr/tracking-state :lost})
                   :runtime/value dissoc :ray)])))


(defn- scenario-xr-foreign-surface-tracking-loss
  []
  (let [panel (xr-node ::panel (assoc (xr-quad 0.0 -2.0) :op/meta {:foreign/id ::app}))]
    (into (boot :geometry (xr-geom 42 [panel]))
          [(u/rt 3 t :foreign-surface
                 {:input/kind :foreign-surface/attached,
                  :foreign/id ::app,
                  :attachment/gen 1})
           (xr-pkt 10 (+ t 1000) :down :left-hand 0.0 [0.0 0.0 -1.0])
           (update (xr-pkt 11 (+ t 10000) :move :left-hand 0.0 [0.0 0.0 -1.0]
                           {:xr/tracking-state :lost})
                   :runtime/value dissoc :ray)])))


(defn- scenario-xr-source-priority-ordering
  []
  (let [panel (xr-node ::panel (xr-quad 0.0 -2.0) (long-press-decl [::panel :lp]))
        prefix (into (boot :geometry (xr-geom 42 [panel])
                           :subs [(sub "lp" ::panel :long-press)])
                     [(xr-pkt 10 t :down :right-hand 0.0 [0.0 0.0 -1.0])])
        request (first (effect-requests (outputs-of prefix) :start))]
    (into prefix
          [(u/rt 11 (+ t 1000) :gamepad
                 {:input/kind :gamepad,
                  :generation-id u/generation,
                  :input-seq 0,
                  :time-us (+ t 1000),
                  :gamepad/id 0,
                  :event/type :button,
                  :control :a,
                  :value 1.0,
                  :pressed? true})
           (xr-pkt 12 (+ t 1000) :hover :gaze 0.0 [0.0 0.0 -1.0]
                   {:xr/frame-seq 11, :input-seq 11})
           (u/rt 13 (+ t 1000) :foreign-surface
                 {:input/kind :foreign-surface/cursor,
                  :foreign/id ::app,
                  :attachment/gen 1,
                  :cursor/kind :pointer})
           ;; Regressing priority at the same timestamp (gamepad 7 < foreign-surface 10)
           (u/rt 14 (+ t 1000) :gamepad
                 {:input/kind :gamepad,
                  :generation-id u/generation,
                  :input-seq 1,
                  :time-us (+ t 1000),
                  :gamepad/id 0,
                  :event/type :button,
                  :control :a,
                  :value 0.0,
                  :pressed? false})
           ;; Next timestamp: XR (9) then regressing gamepad (7 < 9)
           (xr-pkt 15 (+ t 2000) :hover :gaze 0.1 [0.0 0.0 -1.0]
                   {:xr/frame-seq 12, :input-seq 12})
           (u/rt 16 (+ t 2000) :gamepad
                 {:input/kind :gamepad,
                  :generation-id u/generation,
                  :input-seq 1,
                  :time-us (+ t 2000),
                  :gamepad/id 0,
                  :event/type :button,
                  :control :a,
                  :value 0.0,
                  :pressed? false})
           ;; At timer deadline (+ t 500000): valid XR (9), then valid timer (11),
           ;; then regressing XR (9 < 11) emits :source-priority-order.
           (xr-pkt 17 (+ t 500000) :hover :gaze 0.2 [0.0 0.0 -1.0]
                   {:xr/frame-seq 13, :input-seq 13})
           (timer-fires 18 (+ t 500000) request)
           (xr-pkt 19 (+ t 500000) :hover :gaze 0.3 [0.0 0.0 -1.0]
                   {:xr/frame-seq 14, :input-seq 14})
           (xr-pkt 20 (+ t 510000) :up :right-hand 0.0 [0.0 0.0 -1.0]
                   {:xr/frame-seq 14, :input-seq 14})])))


(defn- scenario-diagnostic-xr-malformed-event
  []
  (let [panel (xr-node ::panel (xr-quad 0.0 -2.0))
        base (boot :geometry (xr-geom 42 [panel]))]
    (into base
          [(xr-pkt 10 (+ t 1000) :down :left-hand 0.0 [0.0 0.0 -2.0])
           (xr-pkt 11 (+ t 2000) :down :left-hand 0.0 [0.0 0.0 -1.0]
                   {:grip-pose {:position [0.0 ##Inf 0.0], :orientation [0.0 0.0 0.0 1.0]}})
           (xr-pkt 12 (+ t 3000) :down :left-hand 0.0 [0.0 0.0 -1.0]
                   {:grip-pose {:position [0.0 0.0 0.0], :orientation [0.0 0.0 0.0 2.0]}})
           (update (xr-pkt 13 (+ t 4000) :down :left-hand 0.0 [0.0 0.0 -1.0]
                           {:input/kind :xr-pointer})
                   :runtime/value dissoc :ray)
           (update (xr-pkt 14 (+ t 5000) :down :left-hand 0.0 [0.0 0.0 -1.0]
                           {:input/kind :xr-hand-pinch})
                   :runtime/value dissoc :ray)
           (xr-pkt 15 (+ t 6000) :down :left-hand 0.0 [0.0 0.0 -1.0]
                   {:xr/frame-seq nil})
           (xr-pkt 16 (+ t 7000) :start :left-hand 0.0 [0.0 0.0 -1.0])
           (xr-pkt 17 (+ t 8000) :down nil 0.0 [0.0 0.0 -1.0])
           (u/rt 18 (+ t 9000) :xr :not-a-map)])))


(defn- scenario-diagnostic-xr-input-sequence-gap
  []
  (let [panel (xr-node ::panel (xr-quad 0.0 -2.0))]
    (into (boot :geometry (xr-geom 42 [panel]))
          [(xr-pkt 10 (+ t 1000) :hover :gaze 0.0 [0.0 0.0 -1.0])
           (xr-pkt 11 (+ t 2000) :hover :gaze 0.1 [0.0 0.0 -1.0] {:input-seq 12, :xr/frame-seq 12})
           (xr-pkt 12 (+ t 3000) :hover :gaze 0.2 [0.0 0.0 -1.0] {:input-seq 13, :xr/frame-seq 13})])))


(defn- scenario-diagnostic-xr-orphan-packet
  []
  (let [panel (xr-node ::panel (xr-quad 0.0 -2.0))]
    (into (boot :geometry (xr-geom 42 [panel]))
          [(xr-pkt 10 (+ t 1000) :move :left-hand 0.0 [0.0 0.0 -1.0])
           (xr-pkt 11 (+ t 2000) :up :left-hand 0.0 [0.0 0.0 -1.0])
           (xr-pkt 12 (+ t 3000) :cancel :left-hand 0.0 [0.0 0.0 -1.0])
           (update (xr-pkt 13 (+ t 4000) :move :left-hand 0.0 [0.0 0.0 -1.0]
                           {:xr/tracking-state :lost})
                   :runtime/value dissoc :ray)])))


(def ^:private scenarios
  (into
    {}
    (concat
      [[:tap/single scenario-tap-single]
       [:tap/two-contact scenario-tap-two-contact]
       [:tap/three-contact scenario-tap-three-contact]
       [:tap/double scenario-tap-double] [:tap/repeated scenario-tap-repeated]
       [:tap/deferred-revival scenario-tap-deferred-revival]
       [:longpress/accept scenario-longpress-accept]
       [:longpress/early-up scenario-longpress-early-up]
       [:longpress/move-reject scenario-longpress-move-reject]
       [:longpress/cancel scenario-longpress-cancel]
       [:longpress/stationary scenario-longpress-stationary]
       [:arena/child-tap-ancestor-pan scenario-child-tap-ancestor-pan]
       [:pan/axis-y scenario-pan-axis-y]
       [:pan/free-leaving-rect scenario-pan-free-leaving-rect]
       [:pan/end-with-fling scenario-pan-end-with-fling]
       [:pan/end-without-fling scenario-pan-end-without-fling]
       [:swipe/boundaries scenario-swipe-boundaries]
       [:transform/grow scenario-transform-grow]
       [:transform/cooperative-scale-rotation
        scenario-cooperative-scale-rotation]
       [:join/contacts-changed-order scenario-join-contacts-changed-order]
       [:join/bridge-merge scenario-bridge-merge]
       [:join/after-accept-on scenario-late-join-after-accept]
       [:join/after-accept-off scenario-late-join-without-accept]
       [:arena/path-disjoint-concurrent scenario-path-disjoint-concurrent]
       [:pan/lift-end scenario-lift-end] [:pan/lift-hold scenario-lift-hold]
       [:transform/lift-degrade scenario-lift-degrade]
       [:arena/contact-overflow scenario-contact-overflow]
       [:arena/owned-candidate-omitted scenario-owned-candidate-omitted]
       [:capture/across-region scenario-capture-across-region]
       [:edge-pan/delivered scenario-edge-pan-delivered]
       [:edge-pan/cancelled scenario-edge-pan-cancelled]
       [:edge-pan/never-qualifies scenario-edge-pan-never-qualifies]
       [:pressure/with scenario-pressure-with]
       [:pressure/without scenario-pressure-without]
       [:capture/across-frames scenario-capture-across-frames]
       [:terminal/frames-rejected-skipped scenario-frames-rejected-skipped]
       [:terminal/reset scenario-terminal-reset]
       [:diagnostic/coordinate-space-mismatch
        scenario-coordinate-space-mismatch]
       [:diagnostic/stale-generation scenario-stale-generation]
       [:diagnostic/profile-mismatch scenario-profile-mismatch]
       [:diagnostic/duplicate-pointer-down scenario-duplicate-pointer-down]
       [:diagnostic/orphan-pointer-packet scenario-orphan-pointer-packet]
       [:diagnostic/input-sequence-gap scenario-input-sequence-gap]
       [:diagnostic/no-active-frame scenario-no-active-frame]
       [:diagnostic/future-frame scenario-future-frame]
       [:diagnostic/stale-frame scenario-stale-frame]
       [:diagnostic/unsupported-region scenario-unsupported-region]
       [:geometry/no-remint scenario-no-remint]
       [:timer/deadline-tie scenario-timer-deadline-tie]
       [:timer/stale-sequence scenario-timer-stale-sequence]
       [:diagnostic/late-runtime-input scenario-late-runtime-input]
       [:predicted/miscorrection scenario-predicted-miscorrection]
       [:input-loss/multi-arena scenario-input-loss-multi-arena]
       [:diagnostic/unrecognized-event-kind scenario-unrecognized-event-kind]
       [:machine/custom-tap scenario-machine-custom-tap]
       [:machine/transition-order scenario-machine-transition-order]
       [:machine/timers scenario-machine-timers]
       [:machine/fault-isolation scenario-machine-fault-isolation]
       [:keyboard/focus scenario-keyboard-focus]
       [:keyboard/repeat scenario-keyboard-repeat]
       [:keyboard/modifier scenario-keyboard-modifier]
       [:keyboard/unfocused scenario-keyboard-unfocused]
       [:keyboard/focus-replace scenario-keyboard-focus-replace]
       [:keyboard/focus-clear scenario-keyboard-focus-clear]
       [:keyboard/ordering scenario-keyboard-ordering]
       [:keyboard/terminal-reset scenario-keyboard-terminal-reset]
       [:keyboard/gap scenario-keyboard-gap]
       [:diagnostic/keyboard-duplicate-down
        scenario-keyboard-diag-duplicate-down]
       [:diagnostic/keyboard-orphan-up scenario-keyboard-diag-orphan-up]
       [:diagnostic/keyboard-malformed scenario-keyboard-diag-malformed]
       [:diagnostic/keyboard-missing-focus scenario-keyboard-diag-missing-focus]
       [:diagnostic/keyboard-repeat-up scenario-keyboard-diag-repeat-up]
       [:diagnostic/keyboard-unknown-field scenario-keyboard-diag-unknown-field]
       [:diagnostic/keyboard-focus-clear-stale
        scenario-keyboard-diag-focus-clear-stale]
       [:keyboard/focus-clear-idempotent
        scenario-keyboard-diag-focus-clear-idempotent]
       [:keyboard/teardown-focus scenario-keyboard-diag-teardown-focus]
       [:diagnostic/keyboard-focus-mismatch
        scenario-keyboard-diag-focus-mismatch]
       [:diagnostic/keyboard-focus-lost-mismatch
        scenario-keyboard-diag-focus-lost-mismatch]
       [:diagnostic/keyboard-stale-gen scenario-keyboard-diag-stale-gen]
       [:diagnostic/subscription-cross-kind-kb
        scenario-diagnostic-subscription-cross-kind-kb]
       [:diagnostic/subscription-cross-kind-gesture
        scenario-diagnostic-subscription-cross-kind-gesture]
       [:keyboard/gap-independence scenario-keyboard-gap-independence]
       [:keyboard/phase-filter scenario-keyboard-phase-filter]
       [:keyboard/teardown-held scenario-keyboard-teardown-held]
       [:xr/raycast-quad-and-angled scenario-xr-raycast-quad-and-angled]
       [:xr/raycast-cylinder-and-head-locked
        scenario-xr-raycast-cylinder-and-head-locked]
       [:xr/raycast-composition-order scenario-xr-raycast-composition-order]
       [:xr/raycast-backface-and-ties scenario-xr-raycast-backface-and-ties]
       [:xr/pinch-tap-pan scenario-xr-pinch-tap-pan]
       [:xr/two-hand-transform scenario-xr-two-hand-transform]
       [:xr/two-hand-transform-tracking-loss
        scenario-xr-two-hand-transform-tracking-loss]
       [:xr/tracking-loss-pan-cancel scenario-xr-tracking-loss-pan-cancel]
       [:xr/foreign-surface-tracking-loss
        scenario-xr-foreign-surface-tracking-loss]
       [:xr/source-priority-ordering scenario-xr-source-priority-ordering]
       [:diagnostic/xr-malformed-event scenario-diagnostic-xr-malformed-event]
       [:diagnostic/xr-input-sequence-gap
        scenario-diagnostic-xr-input-sequence-gap]
       [:diagnostic/xr-orphan-packet scenario-diagnostic-xr-orphan-packet]]
      (map (fn [[rule mutate]]
             [(keyword "machine" (str "invalid-" (name rule)))
              (invalid-machine-fixture rule mutate)])
           invalid-machine-mutations))))


(defn build-fixture
  "Derive the committed fixture value for one scenario id."
  [scenario-id]
  (let [inputs ((get scenarios scenario-id))
        {:keys [state outputs]} (event/replay (event/initial-state) inputs)]
    {:fixture/id scenario-id,
     :initial-state nil,
     :inputs (vec inputs),
     :expect {:outputs (trace/round-deep outputs),
              :state (event/fixture-projection state)}}))


(defn corpus
  "The complete fixture corpus keyed by fixture id."
  []
  (into {} (map (fn [[id _f]] [id (build-fixture id)]) scenarios)))
