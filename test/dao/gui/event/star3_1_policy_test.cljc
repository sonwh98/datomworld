;; star3-1: Declarative focus, key-claim, focus-scoped InputMap/ActionMap,
;; nested modal trap stack, and capture-phase event-interception policies
;; in dao.gui.event (plus yang.gui & dao.postgraphics.geometry metadata
;; propagation).
;;
;; Specification:
;; - docs/design/dao.gui.event.v2.md §8
;; - docs/design/dao.star.v3.md §2.3 & §5 (star3-1)
(ns dao.gui.event.star3-1-policy-test
  (:require [clojure.test :refer [deftest is testing]]
            [dao.gui.event :as event]
            [dao.gui.event.util :as u]
            [dao.postgraphics.geometry :as geometry]
            [dao.stream :as ds]
            [dao.stream.ringbuffer :as rb]
            [yang.gui :as yg]))


;; ---------------------------------------------------------------------------
;; Helpers
;; ---------------------------------------------------------------------------

(def space-input
  (u/coordinate-space-change {:old-coordinate-space-id nil,
                              :coordinate-space-id u/space-id,
                              :width 800.0,
                              :height 600.0}))


(defn- geom
  [frame-id nodes]
  {:message/kind :dao.terminal/presented-geometry,
   :generation-id u/generation,
   :frame-id frame-id,
   :coordinate-space-id u/space-id,
   :nodes nodes})


(defn- entry
  ([node-id] (entry node-id nil))
  ([node-id meta]
   (cond-> {:node-id node-id,
            :recognizers [(u/tap-decl node-id)],
            :touch-action :manipulation}
     (some? meta) (assoc :op/meta meta))))


(defn- rect-region
  ([x y w h] (rect-region x y w h 100))
  ([x y w h paint-order]
   {:bounds {:x x, :y y, :width w, :height h}, :paint-order paint-order}))


(defn- node
  [node-id path-entries regions]
  {:node-id node-id,
   :interaction/path path-entries,
   :touch-action :manipulation,
   :regions regions})


(defn- focusable-node
  ([id x y order meta]
   (focusable-node id x y order meta 100))
  ([id x y order meta paint-order]
   (let [full-meta (merge {:a11y/states #{:focusable}, :focus/order order} meta)]
     (node id
           [{:node-id id, :op/meta full-meta}]
           [(assoc (rect-region x y 40 24 paint-order) :op/meta full-meta)]))))


(defn- rt
  [seq source value]
  (u/rt seq (+ u/t0 (* 10 seq)) source value))


(defn- boot-with
  ([nodes] (boot-with nodes {}))
  ([nodes profile-opts]
   (let [profile-msg (merge (u/input-profile profile-opts)
                            (select-keys profile-opts [:keymap/profile]))
         s1 (:state (event/step (event/initial-state)
                                (u/rt 0 u/t0 :terminal space-input)))
         s2 (:state (event/step s1 (u/rt 1 u/t0 :geometry (geom 42 nodes))))
         s3 (:state (event/step s2 (u/rt 2 u/t0 :profile profile-msg)))]
     s3)))


(defn- with-subs
  [state & commands]
  (reduce (fn [s [i cmd]]
            (:state (event/step s (u/rt (+ 3 i) u/t0 :subscription cmd))))
          state
          (map-indexed vector commands)))


(defn- key-event
  ([seq input-seq code focus-id]
   (key-event seq input-seq code #{} focus-id :down))
  ([seq input-seq code modifiers focus-id]
   (key-event seq input-seq code modifiers focus-id :down))
  ([seq input-seq code modifiers focus-id phase]
   (rt seq :keyboard
       {:input/kind :keyboard,
        :generation-id u/generation,
        :input-seq input-seq,
        :time-us (+ u/t0 (* 10 seq)),
        :focus-id focus-id,
        :key {:code code, :location :standard},
        :phase phase,
        :modifiers modifiers,
        :repeat? false})))


(defn- text-event
  [seq input-seq kind focus-id text attrs]
  (rt seq :text
      (merge {:input/kind kind,
              :generation-id u/generation,
              :input-seq input-seq,
              :focus-id focus-id,
              :time-us (+ u/t0 (* 10 seq)),
              :text text}
             attrs)))


(defn- pad-event
  [seq input-seq control pressed?]
  (rt seq :gamepad
      {:input/kind :gamepad,
       :generation-id u/generation,
       :input-seq input-seq,
       :time-us (+ u/t0 (* 10 seq)),
       :gamepad/id 0,
       :event/type :button,
       :control control,
       :value (if pressed? 1.0 0.0),
       :pressed? pressed?}))


(defn- pointer-event
  [seq input-seq phase id x y & {:keys [frame-id type buttons]
                                 :or {frame-id 42, type :touch, buttons 1}}]
  (rt seq :pointer
      (u/pointer-packet {:phase phase,
                         :id id,
                         :x x,
                         :y y,
                         :frame-id frame-id,
                         :time-us (+ u/t0 (* 10 seq)),
                         :input-seq input-seq,
                         :type type,
                         :buttons (if (#{:up :cancel :hover} phase) 0 buttons)})))


(defn- wheel-event
  [seq input-seq x y dy]
  (rt seq :wheel
      {:input/kind :wheel,
       :generation-id u/generation,
       :frame-id 42,
       :coordinate-space-id u/space-id,
       :input-seq input-seq,
       :time-us (+ u/t0 (* 10 seq)),
       :position {:x x, :y y},
       :delta {:x 0.0, :y dy},
       :phase :changed,
       :modifiers #{}}))


(defn- focus-requests
  [outputs]
  (filterv #(= :dao.gui.event/focus-request (:effect/kind %)) outputs))


(defn- action-dispatches
  [outputs]
  (filterv #(= :dao.gui.event/action (:dispatch/kind %)) outputs))


(defn- subscriber-dispatches
  [outputs]
  (filterv #(= :dao.gui.event/subscriber (:dispatch/kind %)) outputs))


(defn- foreign-effects
  [outputs]
  (filterv #(and (:effect/kind %) (some? (:foreign/id %))) outputs))


(defn- pointer-events
  [outputs]
  (filterv #(= :pointer (:event/kind %)) outputs))


(defn- wheel-events
  [outputs]
  (filterv #(= :wheel (:event/kind %)) outputs))


;; ---------------------------------------------------------------------------
;; Acceptance Criterion 1: :focus/consumes-keys on focused :gui/text-input
;; ---------------------------------------------------------------------------

(deftest text-input-consumes-arrows-without-focus-navigation
  (testing "focused text-input with :focus/consumes-keys #{:arrows} claims ArrowLeft/ArrowRight"
    (let [nodes [(focusable-node ::left-btn 0 100 0 {:focus/scope :form})
                 (focusable-node ::text-input 100 100 1
                                 {:focus/scope :form,
                                  :focus/consumes-keys #{:arrows}})
                 (focusable-node ::right-btn 200 100 2 {:focus/scope :form})]
          state (with-subs (boot-with nodes)
                           {:subscription/op :add,
                            :subscription/id ::kb-sub,
                            :event-kind :keyboard,
                            :node-id ::text-input}
                           {:subscription/op :focus/set,
                            :focus/id ::text-input,
                            :node-id ::text-input})
          ;; ArrowLeft (PascalCase) and :arrow-right (portable kebab-case)
          r-left (event/step state (key-event 10 0 :ArrowLeft ::text-input))
          r-left-up (event/step (:state r-left)
                                (key-event 11 1 :ArrowLeft #{} ::text-input :up))
          r-right (event/step (:state r-left-up)
                              (key-event 12 2 :arrow-right ::text-input))
          r-right-up (event/step (:state r-right)
                                 (key-event 13 3 :arrow-right #{} ::text-input :up))]
      ;; Editing/keyboard event + subscriber dispatch emitted, ZERO focus movement
      (is (= ::text-input (get-in r-left [:state :focus :node-id])))
      (is (empty? (focus-requests (:outputs r-left))))
      (is (= [::kb-sub] (mapv :subscription/id (subscriber-dispatches (:outputs r-left)))))
      (is (= :ArrowLeft (get-in (first (subscriber-dispatches (:outputs r-left)))
                                [:event :key :code])))

      (is (= ::text-input (get-in r-right [:state :focus :node-id])))
      (is (empty? (focus-requests (:outputs r-right))))
      (is (= [::kb-sub] (mapv :subscription/id (subscriber-dispatches (:outputs r-right)))))

      ;; Unclaimed Tab still navigates forward to ::right-btn
      (let [r-tab (event/step (:state r-right-up)
                              (key-event 14 4 :tab ::text-input))]
        (is (= ::right-btn (get-in r-tab [:state :focus :node-id])))
        (is (= [::right-btn] (mapv :node-id (focus-requests (:outputs r-tab)))))))))


(deftest consumes-keys-suppresses-ancestor-and-window-bindings-for-claimed-key
  (let [ancestor {:node-id ::shell,
                  :op/meta {:focus/input-map
                            {:when-ancestor [{:key :arrow-left, :modifiers #{},
                                              :action :shell/prev-panel}]
                             :when-in-window [{:key :key-s, :modifiers #{:control},
                                               :action :doc/save}]}}}
        input-meta {:a11y/states #{:focusable},
                    :focus/order 1,
                    :focus/consumes-keys #{:arrows}}
        input-node (node ::editor
                         [ancestor {:node-id ::editor, :op/meta input-meta}]
                         [(assoc (rect-region 50 50 120 24) :op/meta input-meta)])
        state (with-subs (boot-with [input-node])
                         {:subscription/op :focus/set,
                          :focus/id ::editor,
                          :node-id ::editor})
        r-arrow (event/step state (key-event 10 0 :arrow-left ::editor))
        r-save (event/step (:state r-arrow)
                           (key-event 11 1 :key-s #{:control} ::editor))]
    ;; Focused node's :focus/consumes-keys wins over ancestor :when-ancestor
    (is (empty? (action-dispatches (:outputs r-arrow))))
    (is (empty? (focus-requests (:outputs r-arrow))))
    ;; Non-claimed chord still triggers :when-in-window
    (is (= [:doc/save] (mapv :action/id (action-dispatches (:outputs r-save)))))))


;; ---------------------------------------------------------------------------
;; Acceptance Criterion 2: Nested :focus/trap? modal stack, :focus/default?,
;; :focus/restore-id, deterministic fallback, and cycle-root Tab trapping
;; ---------------------------------------------------------------------------

(defn- modal-child
  [modal-entries id x y order meta paint-order]
  (let [m (merge {:a11y/states #{:focusable}, :focus/order order} meta)]
    (node id
          (conj modal-entries {:node-id id, :op/meta m})
          [(assoc (rect-region x y 40 24 paint-order) :op/meta m)])))


(deftest nested-modal-trap-stack-default-restore-and-fallback
  (let [bg-a (focusable-node ::bg-a 0 100 0 {:focus/scope :bg} 100)
        bg-b (focusable-node ::bg-b 100 100 1 {:focus/scope :bg, :focus/default? true} 100)
        bg-c (focusable-node ::bg-c 200 100 2 {:focus/scope :bg} 100)
        m1-entry {:node-id ::modal-1,
                  :op/meta {:focus/cycle-root true,
                            :focus/trap? true,
                            :focus/restore-id ::bg-a}}
        m1-a (modal-child [m1-entry] ::m1-a 20 200 1 {} 200)
        m1-b (modal-child [m1-entry] ::m1-b 120 200 2 {:focus/default? true} 200)
        m2-entry {:node-id ::modal-2,
                  :op/meta {:focus/cycle-root true,
                            :focus/trap? true,
                            :focus/restore-id ::m1-a}}
        ;; Multiple :focus/default? true nodes in Modal 2 to prove deterministic tie-break
        m2-other (modal-child [m1-entry m2-entry] ::m2-other 10 300 0 {} 300)
        m2-def-2 (modal-child [m1-entry m2-entry] ::m2-def-2 90 300 5 {:focus/default? true} 300)
        m2-def-1 (modal-child [m1-entry m2-entry] ::m2-def-1 170 300 3 {:focus/default? true} 300)

        ;; Boot with background and focus ::bg-a
        s0 (with-subs (boot-with [bg-a bg-b bg-c])
                      {:subscription/op :focus/set, :focus/id ::bg-a, :node-id ::bg-a})

        ;; Push Modal 1 in frame 43
        r-push1 (event/step s0 (rt 10 :geometry (geom 43 [bg-a bg-b bg-c m1-a m1-b])))]

    (testing "pushing Modal 1 resolves initial focus to :focus/default? ::m1-b"
      (is (= ::m1-b (get-in r-push1 [:state :focus :node-id])))
      (is (= [::m1-b] (mapv :node-id (focus-requests (:outputs r-push1))))))

    (testing "Tab, Shift-Tab, and spatial navigation stay strictly trapped inside Modal 1"
      (let [r-tab1 (event/step (:state r-push1) (key-event 11 0 :tab ::m1-b))
            r-tab1-up (event/step (:state r-tab1) (key-event 12 1 :tab #{} ::m1-a :up))
            r-tab2 (event/step (:state r-tab1-up) (key-event 13 2 :tab ::m1-a))
            r-tab2-up (event/step (:state r-tab2) (key-event 14 3 :tab #{} ::m1-b :up))
            r-stab (event/step (:state r-tab2-up) (key-event 15 4 :tab #{:shift} ::m1-b))
            r-stab-up (event/step (:state r-stab) (key-event 16 5 :tab #{:shift} ::m1-a :up))
            ;; Spatial down toward bg-a (y=100 < 200) must NOT escape to background!
            r-down (event/step (:state r-stab-up) (key-event 17 6 :arrow-down ::m1-a))
            r-pad-down (event/step (:state r-down) (pad-event 18 0 :dpad-down true))]
        (is (= ::m1-a (get-in r-tab1 [:state :focus :node-id])))
        (is (= ::m1-b (get-in r-tab2 [:state :focus :node-id])))
        (is (= ::m1-a (get-in r-stab [:state :focus :node-id])))
        (is (= ::m1-a (get-in r-down [:state :focus :node-id])))
        (is (empty? (focus-requests (:outputs r-down))))
        (is (= ::m1-a (get-in r-pad-down [:state :focus :node-id])))
        (is (empty? (focus-requests (:outputs r-pad-down))))

        ;; Push nested Modal 2 in frame 44
        (let [r-push2 (event/step (:state r-pad-down)
                                  (rt 20 :geometry
                                      (geom 44 [bg-a bg-b bg-c m1-a m1-b
                                                m2-other m2-def-2 m2-def-1])))]
          (testing "nested Modal 2 breaks multiple :focus/default? ties deterministically by §6.2 order"
            ;; ::m2-def-1 (order 3) beats ::m2-def-2 (order 5) despite ::m2-other (order 0, non-default)
            (is (= ::m2-def-1 (get-in r-push2 [:state :focus :node-id])))
            (is (= 2 (count (:focus-trap-stack (:state r-push2))))))

          (testing "Tab inside nested Modal 2 cycles strictly among Modal 2 nodes"
            (let [t1 (event/step (:state r-push2) (key-event 21 7 :tab ::m2-def-1))
                  t1u (event/step (:state t1) (key-event 22 8 :tab #{} ::m2-def-2 :up))
                  t2 (event/step (:state t1u) (key-event 23 9 :tab ::m2-def-2))
                  t2u (event/step (:state t2) (key-event 24 10 :tab #{} ::m2-other :up))
                  t3 (event/step (:state t2u) (key-event 25 11 :tab ::m2-other))]
              (is (= ::m2-def-2 (get-in t1 [:state :focus :node-id])))
              (is (= ::m2-other (get-in t2 [:state :focus :node-id])))
              (is (= ::m2-def-1 (get-in t3 [:state :focus :node-id])))))

          (testing "dismissing Modal 2 restores :focus/restore-id ::m1-a inside enclosing Modal 1"
            (let [r-pop2 (event/step (:state r-push2)
                                     (rt 30 :geometry (geom 45 [bg-a bg-b bg-c m1-a m1-b])))]
              (is (= ::m1-a (get-in r-pop2 [:state :focus :node-id])))
              (is (= 1 (count (:focus-trap-stack (:state r-pop2)))))

              (testing "dismissing Modal 1 when ::bg-a disappeared falls back deterministically to ::bg-b (:focus/default?)"
                (let [r-pop1 (event/step (:state r-pop2)
                                         ;; ::bg-a is absent! ::bg-b has :focus/default? true
                                         (rt 31 :geometry (geom 46 [bg-b bg-c])))]
                  (is (= ::bg-b (get-in r-pop1 [:state :focus :node-id])))
                  (is (nil? (:focus-trap-stack (:state r-pop1)))))))))))))


(deftest modal-dismissal-never-restores-into-obscured-outer-scope
  ;; Modal 2 declares :focus/restore-id ::bg-a, which is STILL obscured by Modal 1
  ;; when Modal 2 is dismissed; focus must fall back inside Modal 1 (::m1-b).
  (let [bg-a (focusable-node ::bg-a 0 100 0 {} 100)
        m1-entry {:node-id ::modal-1, :op/meta {:focus/cycle-root true, :focus/trap? true}}
        m1-a (modal-child [m1-entry] ::m1-a 20 200 1 {} 200)
        m1-b (modal-child [m1-entry] ::m1-b 120 200 2 {:focus/default? true} 200)
        m2-entry {:node-id ::modal-2,
                  :op/meta {:focus/cycle-root true,
                            :focus/trap? true,
                            :focus/restore-id ::bg-a}}
        m2-ok (modal-child [m1-entry m2-entry] ::m2-ok 50 300 0 {:focus/default? true} 300)
        s0 (boot-with [bg-a])
        s1 (:state (event/step s0 (rt 10 :geometry (geom 43 [bg-a m1-a m1-b]))))
        s2 (:state (event/step s1 (rt 11 :geometry (geom 44 [bg-a m1-a m1-b m2-ok]))))
        r-pop2 (event/step s2 (rt 12 :geometry (geom 45 [bg-a m1-a m1-b])))]
    (is (= ::m2-ok (get-in s2 [:focus :node-id])))
    (is (= ::m1-b (get-in r-pop2 [:state :focus :node-id])))))


(deftest dismissal-fallback-when-no-default-picks-canonical-first-focusable
  (let [bg-gone (focusable-node ::bg-gone 0 100 0 {} 100)
        bg-z (focusable-node ::bg-z 50 100 10 {} 100)
        bg-alpha (focusable-node ::bg-alpha 100 100 2 {} 100)
        bg-hidden (focusable-node ::bg-hidden 150 100 1 {:visible? false} 100)
        bg-disabled (focusable-node ::bg-disabled 200 100 0 {:a11y/states #{:focusable :disabled}} 100)
        m-entry {:node-id ::modal, :op/meta {:focus/cycle-root true,
                                             :focus/trap? true,
                                             :focus/restore-id ::bg-gone}}
        m-btn (modal-child [m-entry] ::m-btn 50 200 0 {:focus/default? true} 200)
        s0 (boot-with [bg-gone bg-z bg-alpha bg-hidden bg-disabled])
        s1 (:state (event/step s0 (rt 10 :geometry (geom 43 [bg-gone bg-z bg-alpha bg-hidden bg-disabled m-btn]))))
        ;; Dismiss modal with ::bg-gone removed; hidden & disabled skipped -> ::bg-alpha (order 2) wins over ::bg-z (order 10)
        r-pop (event/step s1 (rt 11 :geometry (geom 44 [bg-z bg-alpha bg-hidden bg-disabled])))]
    (is (= ::bg-alpha (get-in r-pop [:state :focus :node-id])))))


(deftest explicit-push-and-pop-scope-commands-work
  (let [bg-a (focusable-node ::bg-a 0 100 0 {:focus/scope :bg} 100)
        bg-b (focusable-node ::bg-b 100 100 1 {:focus/scope :bg} 100)
        dlg-1 (focusable-node ::dlg-1 20 200 1 {:focus/scope :dlg} 200)
        dlg-2 (focusable-node ::dlg-2 80 200 2 {:focus/scope :dlg, :focus/default? true} 200)
        s0 (with-subs (boot-with [bg-a bg-b dlg-1 dlg-2])
                      {:subscription/op :focus/set, :focus/id ::bg-a, :node-id ::bg-a})
        r-push (event/step s0 (rt 10 :subscription
                                  {:subscription/op :focus/push-scope,
                                   :scope/id :dlg,
                                   :focus/scope :dlg,
                                   :focus/restore-id ::bg-a}))
        r-tab (event/step (:state r-push) (key-event 11 0 :tab ::dlg-2))
        r-pop (event/step (:state r-tab) (rt 12 :subscription
                                             {:subscription/op :focus/pop-scope}))]
    (is (= ::dlg-2 (get-in r-push [:state :focus :node-id])))
    (is (= ::dlg-1 (get-in r-tab [:state :focus :node-id])))
    (is (= ::bg-a (get-in r-pop [:state :focus :node-id])))))


;; ---------------------------------------------------------------------------
;; Acceptance Criterion 3: Focus-scoped InputMap/ActionMap + OS keymap profiles
;; ---------------------------------------------------------------------------

(deftest focus-scoped-input-map-action-map-and-os-keymap-profiles
  (let [root-entry {:node-id ::window-root,
                    :op/meta {:focus/input-map
                              {:WHEN_IN_WINDOW
                               [{:key :key-k, :modifiers #{:primary}, :action :palette/open}
                                {:key :key-s, :modifiers #{:primary}, :action :window/save}
                                {:key :key-d, :modifiers #{:primary}, :action :disabled/cmd}]}
                              :focus/action-map
                              {:palette/open {:action/id :palette/open, :enabled? true,
                                              :arguments {:source :shortcut}}
                               :window/save {:action/id :window/save, :enabled? true}
                               :disabled/cmd {:action/id :disabled/cmd, :enabled? false}}}}
        panel-entry {:node-id ::panel,
                     :op/meta {:focus/input-map
                               {:WHEN_ANCESTOR
                                [{:key :escape, :modifiers #{}, :action :panel/close}
                                 {:key :key-s, :modifiers #{:primary}, :action :panel/save}]}
                               :focus/action-map
                               {:panel/close {:action/id :panel/close, :enabled? true}
                                :panel/save {:action/id :panel/save, :enabled? true}}}}
        field-meta {:a11y/states #{:focusable},
                    :focus/order 1,
                    :focus/input-map
                    {:WHEN_FOCUSED
                     [{:key :key-s, :modifiers #{:primary}, :action :field/save}
                      {:key :enter, :modifiers #{}, :action :field/submit}]}
                    :focus/action-map
                    {:field/save {:action/id :field/save, :enabled? true}
                     :field/submit {:action/id :field/submit, :enabled? true}}}
        field-node (node ::field
                         [root-entry panel-entry {:node-id ::field, :op/meta field-meta}]
                         [(assoc (rect-region 20 20 100 24) :op/meta field-meta)])
        other-meta {:a11y/states #{:focusable}, :focus/order 2}
        other-node (node ::other
                         [root-entry {:node-id ::other, :op/meta other-meta}]
                         [(assoc (rect-region 150 20 80 24) :op/meta other-meta)])]

    (testing ":meta (macOS) keymap profile resolves :primary to :meta and respects focused > ancestor > window priority"
      (let [state (with-subs (boot-with [field-node other-node] {:keymap/profile :meta})
                             {:subscription/op :add,
                              :subscription/id ::action-sub,
                              :event-kind :action,
                              :node-id ::field}
                             {:subscription/op :focus/set,
                              :focus/id ::field,
                              :node-id ::field})
            ;; Meta+S hits :when-focused (:field/save), NOT :panel/save or :window/save
            r-meta-s (event/step state (key-event 10 0 :key-s #{:meta} ::field))
            ;; Control+S under :meta profile does NOT match :primary
            r-ctrl-s (event/step (:state r-meta-s)
                                 (key-event 11 1 :key-s #{:control} ::field))
            ;; Escape hits :when-ancestor (:panel/close)
            r-esc (event/step (:state r-ctrl-s)
                              (key-event 12 2 :escape #{} ::field))
            ;; Meta+K hits :when-in-window (:palette/open) even with Caps Lock active
            r-meta-k (event/step (:state r-esc)
                                 (key-event 13 3 :key-k #{:meta :caps-lock} ::field))
            ;; Disabled action does not fire
            r-disabled (event/step (:state r-meta-k)
                                   (key-event 14 4 :key-d #{:meta} ::field))]
        (is (= [:field/save] (mapv :action/id (action-dispatches (:outputs r-meta-s)))))
        (is (= :when-focused (:scope (first (action-dispatches (:outputs r-meta-s))))))
        (is (= :meta (:keymap/profile (first (action-dispatches (:outputs r-meta-s))))))
        (is (= [::action-sub] (mapv :subscription/id (subscriber-dispatches (:outputs r-meta-s)))))

        (is (empty? (action-dispatches (:outputs r-ctrl-s))))

        (is (= [:panel/close] (mapv :action/id (action-dispatches (:outputs r-esc)))))
        (is (= :when-ancestor (:scope (first (action-dispatches (:outputs r-esc))))))

        (is (= [:palette/open] (mapv :action/id (action-dispatches (:outputs r-meta-k)))))
        (is (= :when-in-window (:scope (first (action-dispatches (:outputs r-meta-k))))))
        (is (= {:source :shortcut} (:arguments (first (action-dispatches (:outputs r-meta-k))))))

        (is (empty? (action-dispatches (:outputs r-disabled))))))

    (testing ":control profile via :keymap/set-profile resolves :primary to :control and :when-in-window works on sibling"
      (let [state (with-subs (boot-with [field-node other-node])
                             {:subscription/op :keymap/set-profile, :keymap/profile :control}
                             {:subscription/op :focus/set, :focus/id ::other, :node-id ::other})
            ;; Focused on ::other (outside ::panel): Control+S hits :window/save!
            r-ctrl-s (event/step state (key-event 10 0 :key-s #{:control} ::other))
            ;; Meta+S does NOT trigger under :control profile
            r-meta-s (event/step (:state r-ctrl-s)
                                 (key-event 11 1 :key-s #{:meta} ::other))]
        (is (= [:window/save] (mapv :action/id (action-dispatches (:outputs r-ctrl-s)))))
        (is (= :control (:keymap/profile (first (action-dispatches (:outputs r-ctrl-s))))))
        (is (empty? (action-dispatches (:outputs r-meta-s))))))))


;; ---------------------------------------------------------------------------
;; Acceptance Criterion 4: :event/intercept blocking (disabled subtrees,
;; modal backdrops, overlays over :gui/foreign-surface, stale :attachment/gen,
;; and explicit cancellation when modal intercepts active pointer capture)
;; ---------------------------------------------------------------------------

(deftest event-intercept-blocks-descendants-and-foreign-surfaces
  (testing "disabled ancestor with :event/intercept blocks pointer, wheel, keyboard, text, and foreign forwarding"
    (let [disabled-ancestor {:node-id ::disabled-panel,
                             :op/meta {:event/intercept #{:pointer :wheel :keyboard}}}
          foreign-meta {:foreign/id ::webview,
                        :a11y/states #{:focusable},
                        :scroll/can-scroll #{:up :down}}
          foreign-node (node ::webview-node
                             [disabled-ancestor
                              (entry ::webview-node foreign-meta)]
                             [(assoc (rect-region 20 20 200 120 100) :op/meta foreign-meta)])
          s0 (with-subs (boot-with [foreign-node])
                        (assoc (u/sub-add ::ptr-sub ::webview-node :pointer) :raw? true)
                        (u/sub-add ::wheel-sub ::webview-node :wheel)
                        (u/sub-add ::kb-sub ::webview-node :keyboard)
                        (u/sub-add ::txt-sub ::webview-node :text-commit)
                        {:subscription/op :focus/set, :focus/id ::webview-node, :node-id ::webview-node})
          s1 (:state (event/step s0 (rt 10 :foreign-surface
                                        {:input/kind :foreign-surface/attached,
                                         :foreign/id ::webview,
                                         :attachment/gen 7})))
          r-down (event/step s1 (pointer-event 11 0 :down 1 50.0 50.0))
          r-wheel (event/step (:state r-down) (wheel-event 12 0 50.0 50.0 -30.0))
          r-key (event/step (:state r-wheel) (key-event 13 0 :key-a ::webview-node))
          r-txt (event/step (:state r-key) (text-event 14 0 :text-commit ::webview-node "hi" {}))]
      (is (empty? (pointer-events (:outputs r-down))))
      (is (empty? (foreign-effects (:outputs r-down))))
      (is (empty? (:arenas (:state r-down))))

      (is (empty? (wheel-events (:outputs r-wheel))))
      (is (empty? (foreign-effects (:outputs r-wheel))))

      (is (empty? (subscriber-dispatches (:outputs r-key))))
      (is (empty? (foreign-effects (:outputs r-key))))

      (is (empty? (subscriber-dispatches (:outputs r-txt))))
      (is (empty? (foreign-effects (:outputs r-txt))))))

  (testing "overlay backdrop with :event/intercept above :gui/foreign-surface blocks hits & wheel"
    (let [foreign-node (node ::chromium-node
                             [(entry ::outer-scroll {:scroll/can-scroll #{:up :down}})
                              (entry ::chromium-node {:foreign/id ::chromium})]
                             [(rect-region 0 0 300 200 100)])
          backdrop-meta {:event/intercept #{:pointer :wheel},
                         :interactive-events #{}}
          backdrop (node ::backdrop
                         [{:node-id ::backdrop, :op/meta backdrop-meta}]
                         [(assoc (rect-region 0 0 300 200 200) :op/meta backdrop-meta)])
          s0 (with-subs (boot-with [foreign-node backdrop])
                        (u/sub-add ::outer-w ::outer-scroll :wheel))
          s1 (:state (event/step s0 (rt 10 :foreign-surface
                                        {:input/kind :foreign-surface/attached,
                                         :foreign/id ::chromium,
                                         :attachment/gen 5})))
          r-down (event/step s1 (pointer-event 11 0 :down 1 80.0 80.0))
          r-wheel (event/step (:state r-down) (wheel-event 12 0 80.0 80.0 -40.0))]
      (is (empty? (pointer-events (:outputs r-down))))
      (is (empty? (foreign-effects (:outputs r-down))))
      (is (empty? (wheel-events (:outputs r-wheel))))
      (is (empty? (foreign-effects (:outputs r-wheel))))))

  (testing "stale/detached foreign :attachment/gen refuses forwarding and emits stale-attachment diagnostic on yield"
    (let [foreign-node (node ::chromium-node
                             [(entry ::outer-scroll {:scroll/can-scroll #{:up :down}})
                              (entry ::chromium-node {:foreign/id ::chromium})]
                             [(rect-region 0 0 300 200 100)])
          s0 (boot-with [foreign-node])
          ;; Never attached -> no forward
          r-unattached (event/step s0 (wheel-event 10 0 40.0 40.0 -24.0))
          ;; Attach gen 1, send wheel, detach gen 1, attach gen 2, yield with stale gen 1
          s1 (:state (event/step (:state r-unattached)
                                 (rt 11 :foreign-surface
                                     {:input/kind :foreign-surface/attached,
                                      :foreign/id ::chromium,
                                      :attachment/gen 1})))
          r-w1 (event/step s1 (wheel-event 12 1 40.0 40.0 -24.0))
          s2 (:state (event/step (:state r-w1)
                                 (rt 13 :foreign-surface
                                     {:input/kind :foreign-surface/detached,
                                      :foreign/id ::chromium,
                                      :attachment/gen 1})))
          ;; Detached -> no forward
          r-detached (event/step s2 (wheel-event 14 2 40.0 40.0 -24.0))
          ;; Re-attach gen 2 -> stale yield with gen 1 must emit diagnostic
          s3 (:state (event/step (:state r-detached)
                                 (rt 15 :foreign-surface
                                     {:input/kind :foreign-surface/attached,
                                      :foreign/id ::chromium,
                                      :attachment/gen 2})))
          r-stale-yield (event/step s3 (rt 16 :foreign-surface
                                           {:input/kind :foreign-surface/gesture-yield,
                                            :foreign/id ::chromium,
                                            :attachment/gen 1,
                                            :origin/seq 12,
                                            :axis :y,
                                            :delta -12}))]
      (is (empty? (foreign-effects (:outputs r-unattached))))
      (is (= [1] (mapv :attachment/gen (foreign-effects (:outputs r-w1)))))
      (is (empty? (foreign-effects (:outputs r-detached))))
      (is (= [:dao.gui.event/stale-attachment-gesture-yield]
             (mapv :diagnostic/kind (filter :diagnostic/kind (:outputs r-stale-yield)))))
      (is (empty? (wheel-events (:outputs r-stale-yield)))))))


(deftest modal-appearance-explicitly-cancels-active-pointer-capture
  (let [pan-decl {:recognizer/id ::bg-pan,
                  :gesture/kind :pan,
                  :machine :dao.gui.event/pan,
                  :config {:axis :free, :contacts {:min 1, :max 1}, :slop 5.0},
                  :arena {:priority 0, :mode :exclusive, :coexistence/group nil}}
        bg-drag (node ::bg-drag
                      [{:node-id ::bg-drag,
                        :recognizers [pan-decl],
                        :touch-action :none,
                        :op/meta {:a11y/states #{:focusable}, :focus/order 1}}]
                      [(rect-region 0 0 300 200 100)])
        m-entry {:node-id ::modal,
                 :op/meta {:focus/cycle-root true,
                           :focus/trap? true,
                           :focus/restore-id ::bg-drag}}
        m-btn (modal-child [m-entry] ::m-btn 40 40 0 {:focus/default? true} 300)
        s0 (with-subs (boot-with [bg-drag])
                      (u/sub-add ::pan-sub ::bg-drag :pan)
                      (assoc (u/sub-add ::raw-sub ::bg-drag :pointer) :raw? true))
        ;; Pointer down + move past slop to accept pan capture on ::bg-drag
        r-down (event/step s0 (pointer-event 10 0 :down 11 50.0 50.0))
        r-move (event/step (:state r-down) (pointer-event 11 1 :move 11 80.0 50.0))
        ;; Verify captured-pointer older-frame rule (§8.2 step 1):
        ;; Frame 43 updates bg-drag WITHOUT modal -> move referencing older frame 42 still works!
        r-f43 (event/step (:state r-move) (rt 12 :geometry (geom 43 [bg-drag])))
        r-older-move (event/step (:state r-f43)
                                 (pointer-event 13 2 :move 11 95.0 50.0 :frame-id 42))
        ;; Now modal appears in frame 44 -> active background capture MUST cancel explicitly!
        r-modal (event/step (:state r-older-move)
                            (rt 14 :geometry (geom 44 [bg-drag m-btn])))]
    (is (= :accepted (get-in (:state r-move) [:arenas 0 :status])))
    ;; Older-frame move on valid capture succeeded without cancellation
    (is (= 1 (count (:arenas (:state r-older-move)))))
    (is (some #(and (= :gesture (:event/kind %)) (= :update (:phase %)))
              (:outputs r-older-move)))

    ;; Modal appearance cancelled the background capture explicitly (no silent reassignment!)
    (is (empty? (:arenas (:state r-modal))))
    (is (empty? (:pointers (:state r-modal))))
    (is (some #(and (= :gesture (:event/kind %))
                    (= :cancel (:phase %))
                    (= ::bg-drag (:node-id %)))
              (:outputs r-modal)))
    (is (some #(and (= :pointer (:event/kind %))
                    (= :cancel (:phase %))
                    (= ::bg-drag (:node-id %))
                    (= :focus-trap (:reason %)))
              (:outputs r-modal)))
    (is (some #(and (= :dao.gui.event/arena-decision (:event/kind %))
                    (= :cancelled (:decision %))
                    (= :focus-trap (:cause %)))
              (:outputs r-modal)))
    ;; Initial focus moved into modal
    (is (= ::m-btn (get-in r-modal [:state :focus :node-id])))))


;; ---------------------------------------------------------------------------
;; End-to-end yang.gui -> dao.postgraphics.geometry -> dao.gui.event
;; and deterministic replay + DaoStream binding check
;; ---------------------------------------------------------------------------

(deftest yang-gui-and-geometry-propagate-policy-metadata-end-to-end
  (let [caps {:viewport-size [400 300]
              :measure-text (fn [{:text/keys [value font-size]}]
                              {:width (* 8 (count (str value)))
                               :height (or font-size 14)
                               :baseline (or font-size 14)})
              :shape-text (fn [{:keys [spans]}]
                            (let [txt (apply str (map :text spans))]
                              {:width (max 40 (* 8 (count txt)))
                               :height 20
                               :lines [{:range [0 (count txt)]
                                        :width (max 40 (* 8 (count txt)))
                                        :height 20
                                        :y 0
                                        :carets {0 0}}]
                               :glyph-runs []}))}
        tree [:gui/column {:node-id ::root, :width 400, :height 300}
              [:gui/text-input {:gui/id ::editor,
                                :value "abc",
                                :width 200,
                                :height 32,
                                :focus/order 1,
                                :focus/consumes-keys #{:arrows},
                                :focus/input-map
                                {:when-focused [{:key :enter, :modifiers #{},
                                                 :action :editor/commit}]}}]
              [:gui/button {:node-id ::submit,
                            :gui/focusable true,
                            :focus/order 2,
                            :width 80,
                            :height 32}
               [:rect {:width 80, :height 32}]]
              [:gui/stack {:node-id ::disabled-box,
                           :event/intercept #{:pointer :wheel},
                           :width 100,
                           :height 40}
               [:gui/button {:node-id ::blocked-btn,
                             :on-tap true,
                             :width 100,
                             :height 40}
                [:rect {:width 100, :height 40}]]]]
        world (yg/compile-world tree {} {:gui/state {::editor {:value "abc"}}} caps)
        projected (geometry/to-event-space (geometry/project world) 300)
        nodes (geometry/report-nodes projected)
        editor-group (get-in projected [:regions ::editor])
        blocked-group (get-in projected [:regions ::blocked-btn])
        s0 (with-subs (boot-with nodes)
                      {:subscription/op :focus/set, :focus/id ::editor, :node-id ::editor})
        r-arrow (event/step s0 (key-event 10 0 :arrow-right ::editor))
        r-enter (event/step (:state r-arrow) (key-event 11 1 :enter ::editor))
        ;; Click inside ::blocked-btn must be intercepted by ancestor ::disabled-box
        b-bounds (:bounds (first (:regions blocked-group)))
        bx (+ (:x b-bounds) (* 0.5 (:width b-bounds)))
        by (+ (:y b-bounds) (* 0.5 (:height b-bounds)))
        r-click (event/step (:state r-enter) (pointer-event 12 0 :down 1 bx by))]
    ;; Metadata propagated cleanly through yang.gui -> World -> geometry/project
    (is (= #{:arrows} (get-in editor-group [:op/meta :focus/consumes-keys])))
    (is (some #(= #{:pointer :wheel} (or (:event/intercept %)
                                         (get-in % [:op/meta :event/intercept])))
              (:interaction/path blocked-group)))
    ;; Runtime policy behavior matches end-to-end
    (is (= ::editor (get-in r-arrow [:state :focus :node-id])))
    (is (empty? (focus-requests (:outputs r-arrow))))
    (is (= [:editor/commit] (mapv :action/id (action-dispatches (:outputs r-enter)))))
    (is (empty? (pointer-events (:outputs r-click))))
    (is (empty? (:arenas (:state r-click))))))


(deftest star3-1-policies-replay-deterministically-and-route-actions-via-binding
  (let [ring (fn [cap]
               (:dao.stream/handle
                 (rb/create! {:dao.stream/type rb/transport-type,
                              rb/capacity-key cap})))
        nodes [(focusable-node ::field 0 0 1
                               {:focus/consumes-keys #{:arrows},
                                :focus/input-map
                                {:when-focused [{:key :key-s, :modifiers #{:primary},
                                                 :action :doc/save}]}})]
        inputs [(u/rt 0 u/t0 :terminal space-input)
                (u/rt 1 u/t0 :geometry (geom 42 nodes))
                (u/rt 2 u/t0 :profile (assoc (u/input-profile {}) :keymap/profile :meta))
                (u/rt 3 u/t0 :subscription {:subscription/op :focus/set,
                                            :focus/id ::field, :node-id ::field})
                (key-event 4 0 :arrow-left ::field)
                (key-event 5 1 :key-s #{:meta} ::field)]
        run1 (event/replay (event/initial-state) inputs)
        run2 (event/replay (event/initial-state) inputs)]
    ;; Exact deterministic replay
    (is (= run1 run2))
    ;; Binding routes :dao.gui.event/action to :dispatch stream
    (let [in-stream (ring 32)
          out-keys [:effects :trace :pointer :keyboard :gesture :dispatch :diagnostic]
          streams (zipmap out-keys (map (fn [_] (ring 32)) out-keys))
          _ (doseq [inp inputs] (ds/append! in-stream inp))
          b0 (event/bind {:inputs {:runtime-input in-stream}, :outputs streams})
          _ (loop [b b0, n 0]
              (let [{b' :binding, st :status} (event/advance b)]
                (when (and (< n 64) (not (contains? #{:blocked :end} st)))
                  (recur b' (inc n)))))
          drain (fn [s]
                  (loop [c (:dao.stream/cursor (ds/cursor s ds/anchor-oldest))
                         acc []]
                    (let [r (ds/next s c)]
                      (if (= :dao.stream/ok (:dao.stream/outcome r))
                        (recur (:dao.stream/cursor r) (conj acc (:dao.stream/value r)))
                        acc))))
          dispatches (drain (:dispatch streams))]
      (is (= [:doc/save] (mapv :action/id dispatches)))
      (is (= :dao.gui.event/action (:dispatch/kind (first dispatches)))))))


;; ---------------------------------------------------------------------------
;; Cross-family review regression suite (Findings 1–10)
;; ---------------------------------------------------------------------------

(deftest unfocused-keyboard-packet-skips-focused-and-ancestor-but-reaches-window
  ;; Finding 1: valid packet with :focus-id nil while ::field (even under a
  ;; keyboard interceptor!) is stored in :focus must NOT evaluate ::field's
  ;; :when-focused or ::panel's :when-ancestor, yet still reaches eligible
  ;; :when-in-window bindings.
  (let [win-entry {:node-id ::win,
                   :op/meta {:focus/input-map
                             {:when-in-window [{:key :key-k, :modifiers #{:control},
                                                :action :win/palette}
                                               {:key :key-s, :modifiers #{:control},
                                                :action :win/save}]}}}
        intercept-entry {:node-id ::disabled-panel,
                         :op/meta {:event/intercept #{:keyboard},
                                   :focus/input-map
                                   {:when-ancestor [{:key :key-a, :modifiers #{},
                                                     :action :panel/anc}]}}}
        field-meta {:a11y/states #{:focusable},
                    :focus/input-map {:when-focused [{:key :key-s, :modifiers #{:control},
                                                      :action :field/save}]}}
        field-node (node ::field
                         [win-entry intercept-entry {:node-id ::field, :op/meta field-meta}]
                         [(assoc (rect-region 10 10 80 24) :op/meta field-meta)])
        other-node (node ::other
                         [win-entry {:node-id ::other, :op/meta {:a11y/states #{:focusable}}}]
                         [(assoc (rect-region 120 10 80 24) :op/meta {:a11y/states #{:focusable}})])
        state (with-subs (boot-with [field-node other-node])
                         {:subscription/op :focus/set, :focus/id ::field, :node-id ::field})
        ;; Unfocused Ctrl+S fires :win/save (NOT :field/save!)
        r-s (event/step state (key-event 10 0 :key-s #{:control} nil))
        ;; Unfocused :key-a does NOT fire :panel/anc
        r-a (event/step (:state r-s) (key-event 11 1 :key-a #{} nil))
        ;; Unfocused Ctrl+K reaches eligible :win/palette
        r-k (event/step (:state r-a) (key-event 12 2 :key-k #{:control} nil))]
    (is (= [:win/save] (mapv :action/id (action-dispatches (:outputs r-s)))))
    (is (= :when-in-window (:scope (first (action-dispatches (:outputs r-s))))))
    (is (empty? (action-dispatches (:outputs r-a))))
    (is (= [:win/palette] (mapv :action/id (action-dispatches (:outputs r-k)))))))


(deftest window-binding-evaluates-full-root-to-owner-path
  ;; Finding 2: (a) a path-only :when-in-window owner below a keyboard interceptor
  ;; must NOT fire from another focused branch; (b) a path-only :when-in-window
  ;; owner structurally inside an active modal MUST remain eligible and fire.
  (let [kb-blocker {:node-id ::kb-blocker,
                    :op/meta {:event/intercept #{:keyboard}}}
        blocked-owner {:node-id ::blocked-owner,
                       :op/meta {:focus/input-map
                                 {:when-in-window [{:key :key-b, :modifiers #{:control},
                                                    :action :blocked/cmd}]}}}
        blocked-leaf (node ::blocked-leaf
                           [kb-blocker blocked-owner {:node-id ::blocked-leaf}]
                           [(rect-region 0 0 40 24)])
        active-leaf (focusable-node ::active-leaf 100 0 1 {})
        s0 (with-subs (boot-with [blocked-leaf active-leaf])
                      {:subscription/op :focus/set, :focus/id ::active-leaf, :node-id ::active-leaf})
        r-blocked (event/step s0 (key-event 10 0 :key-b #{:control} ::active-leaf))

        ;; Modal with path-only inner container carrying :when-in-window
        m-root {:node-id ::modal,
                :op/meta {:focus/cycle-root true, :focus/trap? true}}
        m-shortcuts {:node-id ::modal-shortcuts,
                     :op/meta {:focus/input-map
                               {:when-in-window [{:key :escape, :modifiers #{},
                                                  :action :modal/close}]}}}
        m-btn (node ::m-btn
                    [m-root m-shortcuts {:node-id ::m-btn, :op/meta {:a11y/states #{:focusable},
                                                                     :focus/default? true}}]
                    [(assoc (rect-region 20 20 60 24 200)
                            :op/meta {:a11y/states #{:focusable}, :focus/default? true})])
        r-modal (event/step (:state r-blocked)
                            (rt 11 :geometry (geom 43 [blocked-leaf active-leaf m-btn])))
        r-esc (event/step (:state r-modal) (key-event 12 1 :escape #{} ::m-btn))]
    (is (empty? (action-dispatches (:outputs r-blocked))))
    (is (= [:modal/close] (mapv :action/id (action-dispatches (:outputs r-esc)))))
    (is (= ::modal-shortcuts (:node-id (first (action-dispatches (:outputs r-esc))))))))


(deftest multi-contact-capture-cancels-when-secondary-contact-origin-becomes-intercepted
  ;; Finding 3: second contact joins an arena on a different target, moves away,
  ;; and its origin later gains an intercepting ancestor -> arena & captures cancel.
  (let [shared-pan {:recognizer/id ::shared-pan,
                    :gesture/kind :pan,
                    :machine :dao.gui.event/pan,
                    :config {:axis :free, :contacts {:min 1, :max 2}, :slop 5.0},
                    :arena {:priority 0, :mode :exclusive, :coexistence/group nil}}
        shared-root {:node-id ::canvas, :recognizers [shared-pan], :touch-action :none}
        n1 (node ::zone-1 [shared-root {:node-id ::zone-1}] [(rect-region 0 0 100 100 100)])
        n2 (node ::zone-2 [shared-root {:node-id ::zone-2}] [(rect-region 200 0 100 100 100)])
        ;; In frame 43, ::zone-2 gains an intercepting ancestor, while pointer 2
        ;; has already moved far away over (50, 50).
        n2-intercepted (node ::zone-2
                             [shared-root
                              {:node-id ::zone-2-guard, :op/meta {:event/intercept #{:pointer}}}
                              {:node-id ::zone-2}]
                             [(rect-region 200 0 100 100 100)])
        s0 (boot-with [n1 n2])
        r1 (event/step s0 (pointer-event 10 0 :down 1 20.0 20.0))
        r2 (event/step (:state r1) (pointer-event 11 1 :down 2 220.0 20.0))
        ;; Move pointer 2 away from ::zone-2 into ::zone-1's area
        r3 (event/step (:state r2) (pointer-event 12 2 :move 2 50.0 50.0))
        ;; Frame 43 adds :event/intercept #{:pointer} above ::zone-2
        r4 (event/step (:state r3) (rt 13 :geometry (geom 43 [n1 n2-intercepted])))]
    (is (= 1 (count (:arenas (:state r3)))))
    (is (= #{1 2} (set (keys (:pointers (:state r3))))))
    ;; Teardown emitted because participating contact 2's origin became intercepted
    (is (empty? (:arenas (:state r4))))
    (is (empty? (:pointers (:state r4))))
    (is (some #(and (= :pointer (:event/kind %))
                    (= :cancel (:phase %))
                    (= :intercepted (:reason %)))
              (:outputs r4)))))


(deftest rooted-modal-excludes-background-sibling-sharing-scope-label
  ;; Finding 4: a background sibling carrying the same :focus/scope as a
  ;; structurally rooted modal must NOT qualify for modal traversal, capture,
  ;; or restoration.
  (let [bg-same-scope (focusable-node ::bg-same 0 0 0 {:focus/scope :shared-scope} 100)
        m-entry {:node-id ::modal-root,
                 :op/meta {:focus/cycle-root true,
                           :focus/trap? true,
                           :focus/scope :shared-scope}}
        m-1 (modal-child [m-entry] ::m-1 50 100 1 {:focus/scope :shared-scope,
                                                   :focus/default? true} 200)
        m-2 (modal-child [m-entry] ::m-2 120 100 2 {:focus/scope :shared-scope} 200)
        s0 (boot-with [bg-same-scope m-1 m-2])
        ;; Tab wraps strictly between ::m-1 and ::m-2; never visits ::bg-same
        r-t1 (event/step s0 (key-event 10 0 :tab ::m-1))
        r-t1u (event/step (:state r-t1) (key-event 11 1 :tab #{} ::m-2 :up))
        r-t2 (event/step (:state r-t1u) (key-event 12 2 :tab ::m-2))
        ;; Pointer down on ::bg-same is blocked despite matching :focus/scope
        r-click (event/step (:state r-t2) (pointer-event 13 0 :down 1 10.0 10.0))]
    (is (= ::m-1 (get-in s0 [:focus :node-id])))
    (is (= ::m-2 (get-in r-t1 [:state :focus :node-id])))
    (is (= ::m-1 (get-in r-t2 [:state :focus :node-id])))
    (is (empty? (pointer-events (:outputs r-click))))
    (is (empty? (:arenas (:state r-click))))))


(deftest ordinary-focus-scope-filters-tab-and-shift-tab-with-wraparound
  ;; Finding 5: with ordinary :focus/scope and NO cycle root or trap, Tab and
  ;; Shift-Tab filter candidates to the active :focus/scope and wrap cleanly.
  (let [nodes [(focusable-node ::a 0 0 1 {:focus/scope :scope-1})
               (focusable-node ::b 50 0 2 {:focus/scope :scope-2})
               (focusable-node ::c 100 0 3 {:focus/scope :scope-1})]
        s0 (with-subs (boot-with nodes)
                      {:subscription/op :focus/set, :focus/id ::a, :node-id ::a})
        ;; Forward: ::a -> ::c (skips ::b in :scope-2), then wraps ::c -> ::a
        r1 (event/step s0 (key-event 10 0 :tab ::a))
        r1u (event/step (:state r1) (key-event 11 1 :tab #{} ::c :up))
        r2 (event/step (:state r1u) (key-event 12 2 :tab ::c))
        r2u (event/step (:state r2) (key-event 13 3 :tab #{} ::a :up))
        ;; Reverse: Shift-Tab wraps ::a -> ::c, then ::c -> ::a
        r3 (event/step (:state r2u) (key-event 14 4 :tab #{:shift} ::a))
        r3u (event/step (:state r3) (key-event 15 5 :tab #{:shift} ::c :up))
        r4 (event/step (:state r3u) (key-event 16 6 :tab #{:shift} ::c))]
    (is (= ::c (get-in r1 [:state :focus :node-id])))
    (is (= ::a (get-in r2 [:state :focus :node-id])))
    (is (= ::c (get-in r3 [:state :focus :node-id])))
    (is (= ::a (get-in r4 [:state :focus :node-id])))))


(deftest structural-nesting-keeps-inner-trap-above-newly-trapped-outer-and-omitted-restore-uses-fallback
  ;; Finding 6: (a) newly trapped outer ancestor must be reconciled BELOW its
  ;; surviving inner trap; (b) omitting :focus/restore-id on dismissal must use
  ;; in-scope :focus/default? / canonical-first fallback, NOT cached previous focus.
  (let [bg-a (focusable-node ::bg-a 0 0 1 {} 100)
        bg-b (focusable-node ::bg-b 80 0 2 {:focus/default? true} 100)
        bg-c (focusable-node ::bg-c 160 0 3 {} 100)
        outer-untrapped {:node-id ::outer, :op/meta {:focus/cycle-root true}}
        outer-trapped {:node-id ::outer, :op/meta {:focus/cycle-root true, :focus/trap? true}}
        inner-trapped {:node-id ::inner, :op/meta {:focus/cycle-root true, :focus/trap? true}}
        outer-btn-f1 (modal-child [outer-untrapped] ::outer-btn 20 100 1 {} 150)
        inner-btn-f1 (modal-child [outer-untrapped inner-trapped] ::inner-btn 40 200 1
                                  {:focus/default? true} 250)
        outer-btn-f2 (modal-child [outer-trapped] ::outer-btn 20 100 1 {} 150)
        inner-btn-f2 (modal-child [outer-trapped inner-trapped] ::inner-btn 40 200 1
                                  {:focus/default? true} 250)
        ;; Focus ::bg-c before modal opens, then push ::inner (no :focus/restore-id)
        s0 (with-subs (boot-with [bg-a bg-b bg-c])
                      {:subscription/op :focus/set, :focus/id ::bg-c, :node-id ::bg-c})
        r1 (event/step s0 (rt 10 :geometry (geom 43 [bg-a bg-b bg-c outer-btn-f1 inner-btn-f1])))
        ;; Frame 44 traps ::outer (structural ancestor of ::inner) -> ::inner MUST stay on top!
        r2 (event/step (:state r1)
                       (rt 11 :geometry (geom 44 [bg-a bg-b bg-c outer-btn-f2 inner-btn-f2])))
        ;; Frame 45 dismisses both modals (neither has :focus/restore-id) -> fallback to ::bg-b (:focus/default?), NOT cached ::bg-c!
        r3 (event/step (:state r2) (rt 12 :geometry (geom 45 [bg-a bg-b bg-c])))]
    (is (= [::inner] (mapv :id (:focus-trap-stack (:state r1)))))
    (is (= [::outer ::inner] (mapv :id (:focus-trap-stack (:state r2)))))
    (is (= ::inner-btn (get-in r2 [:state :focus :node-id])))
    (is (= ::bg-b (get-in r3 [:state :focus :node-id])))))


(deftest consumes-keys-precedes-when-focused-and-action-dispatch-is-exclusive-of-editing-subscriber
  ;; Finding 7: (a) same-node :focus/consumes-keys beats same-node :when-focused;
  ;; (b) when a :when-focused action matches an unclaimed key, raw :keyboard
  ;; observation is preserved, :dao.gui.event/action fires, and :keyboard
  ;; subscriber dispatch does NOT also fire for that :down.
  (let [meta {:a11y/states #{:focusable},
              :focus/consumes-keys #{:arrows},
              :focus/input-map
              {:when-focused [{:key :arrow-left, :modifiers #{}, :action :should-not-fire}
                              {:key :key-s, :modifiers #{:control}, :action :doc/save}]}}
        editor (focusable-node ::editor 0 0 1 meta)
        s0 (with-subs (boot-with [editor])
                      {:subscription/op :add, :subscription/id ::kb-sub,
                       :event-kind :keyboard, :node-id ::editor}
                      {:subscription/op :add, :subscription/id ::act-sub,
                       :event-kind :action, :node-id ::editor}
                      {:subscription/op :focus/set, :focus/id ::editor, :node-id ::editor})
        r-arrow (event/step s0 (key-event 10 0 :arrow-left ::editor))
        r-save (event/step (:state r-arrow) (key-event 11 1 :key-s #{:control} ::editor))]
    ;; (a) :focus/consumes-keys wins over same-node :when-focused
    (is (empty? (action-dispatches (:outputs r-arrow))))
    (is (= [::kb-sub] (mapv :subscription/id (subscriber-dispatches (:outputs r-arrow)))))
    ;; (b) :when-focused action fires cleanly without duplicating :keyboard subscriber dispatch
    (is (= [:doc/save] (mapv :action/id (action-dispatches (:outputs r-save)))))
    (is (some #(and (= :keyboard (:event/kind %)) (= :down (:event/phase %)))
              (:outputs r-save)))
    (is (= [::act-sub] (mapv :subscription/id (subscriber-dispatches (:outputs r-save)))))))


(deftest malformed-bindings-fail-safely-and-action-map-false-disables-action
  ;; Finding 8: (a) yang.gui rejects :modifiers :shift at admission;
  ;; (b) malformed presented metadata fails safely in reducer without throwing;
  ;; (c) {:save false} explicitly disables :save (does not resolve enabled or
  ;; fall through to an enabled ancestor action).
  (let [bad-tree [:gui/button {:node-id ::bad,
                               :gui/focusable true,
                               :width 40, :height 20,
                               :focus/input-map
                               {:when-focused [{:key :key-s, :modifiers :shift, :action :save}]}}
                  [:rect {:width 40, :height 20}]]
        compiled (yg/compile bad-tree {} {} {})]
    (is (some #(= :invalid-focus-input-map (:reason %)) (:diagnostics compiled))))

  (let [anc {:node-id ::anc,
             :op/meta {:focus/action-map {:save {:action/id :save, :enabled? true}}}}
        leaf-meta {:a11y/states #{:focusable},
                   :focus/input-map
                   {:when-focused [{:key :key-x, :modifiers :shift, :action :bad/mod}
                                   {:key :key-s, :modifiers #{:control}, :action :save}
                                   {:key :key-o, :modifiers #{:control}, :action :open}]}
                   :focus/action-map {:save false}}
        leaf (node ::leaf [anc {:node-id ::leaf, :op/meta leaf-meta}]
                   [(assoc (rect-region 0 0 50 24) :op/meta leaf-meta)])
        s0 (with-subs (boot-with [leaf])
                      {:subscription/op :focus/set, :focus/id ::leaf, :node-id ::leaf})
        r-malformed (event/step s0 (key-event 10 0 :key-x #{:shift} ::leaf))
        r-disabled (event/step (:state r-malformed) (key-event 11 1 :key-s #{:control} ::leaf))
        r-absent (event/step (:state r-disabled) (key-event 12 2 :key-o #{:control} ::leaf))]
    ;; Malformed :modifiers :shift does not throw and does not fire
    (is (empty? (action-dispatches (:outputs r-malformed))))
    ;; {:save false} explicitly disables :save despite enabled ancestor
    (is (empty? (action-dispatches (:outputs r-disabled))))
    ;; :open absent from ActionMap still defaults to enabled
    (is (= [:open] (mapv :action/id (action-dispatches (:outputs r-absent)))))))


(deftest in-modal-scroll-ancestor-works-for-wheel-and-foreign-gesture-yield
  ;; Finding 9: an ordinary scroll container structurally inside a modal must
  ;; remain eligible for both direct wheel routing and current-gen foreign yield,
  ;; while a background scroll container outside the modal stays excluded.
  (let [bg-scroll (entry ::bg-scroll {:scroll/can-scroll #{:up :down}})
        m-root {:node-id ::modal, :op/meta {:focus/cycle-root true, :focus/trap? true}}
        m-scroll (entry ::modal-scroll {:scroll/can-scroll #{:up :down}})
        m-leaf (node ::modal-leaf
                     [bg-scroll m-root m-scroll {:node-id ::modal-leaf}]
                     [(rect-region 10 10 100 100 200)])
        m-foreign (node ::modal-foreign
                        [bg-scroll m-root m-scroll (entry ::modal-foreign {:foreign/id ::m-web})]
                        [(rect-region 150 10 100 100 200)])
        s0 (with-subs (boot-with [m-leaf m-foreign])
                      (u/sub-add ::ms-sub ::modal-scroll :wheel)
                      (u/sub-add ::bg-sub ::bg-scroll :wheel))
        s1 (:state (event/step s0 (rt 10 :foreign-surface
                                      {:input/kind :foreign-surface/attached,
                                       :foreign/id ::m-web,
                                       :attachment/gen 4})))
        ;; Direct wheel over ::modal-leaf routes to ::modal-scroll
        r-wheel (event/step s1 (wheel-event 11 0 30.0 30.0 -20.0))
        ;; Wheel over ::modal-foreign forwards to ::m-web, then yields to ::modal-scroll
        r-fw (event/step (:state r-wheel) (wheel-event 12 1 170.0 30.0 -20.0))
        r-yield (event/step (:state r-fw)
                            (rt 13 :foreign-surface
                                {:input/kind :foreign-surface/gesture-yield,
                                 :foreign/id ::m-web,
                                 :attachment/gen 4,
                                 :origin/seq 12,
                                 :axis :y,
                                 :delta -15,
                                 :velocity -1}))]
    (is (= [::modal-scroll] (mapv :node-id (wheel-events (:outputs r-wheel)))))
    (is (= [::ms-sub] (mapv :subscription/id (subscriber-dispatches (:outputs r-wheel)))))
    (is (= [4] (mapv :attachment/gen (foreign-effects (:outputs r-fw)))))
    (is (= [::modal-scroll] (mapv :node-id (wheel-events (:outputs r-yield)))))
    (is (= [::ms-sub] (mapv :subscription/id (subscriber-dispatches (:outputs r-yield)))))))


(deftest geometry-synthesized-ancestor-paths-and-layer1-preserve-eligibility-metadata
  ;; Finding 10: synthesized ancestor path entries in dao.postgraphics.geometry
  ;; carry :focus/scope, :focus/order, :a11y/states, :visible?, :managed?, and
  ;; yang.gui preserves :visible? / :managed? through Layer 1 lowering.
  (let [world {:dao.postgraphics/world :root/test,
               :space {:id :space/main, :units :dp, :origin :top-left, :extent [400 300]},
               :roots [:group],
               :nodes
               {:group {:id :group,
                        :op/kind :ui/group,
                        :op/meta {:node-id ::anc-group,
                                  :focus/scope :grp,
                                  :focus/order 2,
                                  :a11y/states #{:disabled},
                                  :visible? false,
                                  :managed? false},
                        :children [[:root/test :child]]},
                :child {:id :child,
                        :op/kind :meta/region,
                        :rect [10 10 80 24],
                        :op/meta {:node-id ::child-btn,
                                  :a11y/states #{:focusable},
                                  :focus/order 1}}}}
        projected (geometry/project world)
        child-group (get-in projected [:regions ::child-btn])
        anc-path-entry (first (:interaction/path child-group))
        ;; Also verify yang.gui preserves :visible? / :managed? into Layer 1 World
        tree [:gui/column {:node-id ::hidden-col, :visible? false, :managed? false,
                           :width 100, :height 40}
              [:gui/button {:node-id ::hidden-btn, :gui/focusable true, :width 100, :height 40}
               [:rect {:width 100, :height 40}]]]
        compiled-world (yg/compile-world tree {} {} {:viewport-size [200 200]})
        compiled-proj (geometry/project compiled-world)
        compiled-nodes (geometry/report-nodes (geometry/to-event-space compiled-proj 200))
        s-hidden (boot-with compiled-nodes)
        r-tab (event/step s-hidden (key-event 10 0 :tab nil))]
    (is (= {:focus/scope :grp, :focus/order 2, :a11y/states #{:disabled},
            :visible? false, :managed? false}
           (select-keys (:op/meta anc-path-entry)
                        [:focus/scope :focus/order :a11y/states :visible? :managed?])))
    ;; Hidden/unmanaged ancestor disqualifies ::hidden-btn from focus traversal
    (is (nil? (get-in r-tab [:state :focus :node-id])))
    (is (empty? (focus-requests (:outputs r-tab))))))


;; ---------------------------------------------------------------------------
;; R3 review regression suite (remaining R2 findings: R1 #5, #6, #8)
;; ---------------------------------------------------------------------------

(deftest tab-stays-in-scope-when-focused-node-becomes-disabled-between-frames
  ;; R1 #5: focus remains on ::a after ::a becomes disabled in a new frame.
  ;; The active scope must resolve from the focused node's geometry metadata,
  ;; not from the eligibility-filtered candidate set, so Tab moves to ::c in
  ;; :scope-1 and never escapes to ::b in :scope-2.
  (let [a-enabled (focusable-node ::a 0 0 1 {:focus/scope :scope-1})
        b (focusable-node ::b 50 0 2 {:focus/scope :scope-2})
        c (focusable-node ::c 100 0 3 {:focus/scope :scope-1})
        a-disabled (focusable-node ::a 0 0 1 {:focus/scope :scope-1,
                                              :a11y/states #{:focusable :disabled}})
        s0 (with-subs (boot-with [a-enabled b c])
                      {:subscription/op :focus/set, :focus/id ::a, :node-id ::a})
        ;; Frame 43 disables ::a while focus stays on it
        s1 (:state (event/step s0 (rt 10 :geometry (geom 43 [a-disabled b c]))))
        r-tab (event/step s1 (key-event 11 0 :tab ::a))
        r-tab-up (event/step (:state r-tab) (key-event 12 1 :tab #{} ::c :up))
        ;; Shift-Tab from the sole remaining in-scope candidate wraps to itself
        r-stab (event/step (:state r-tab-up) (key-event 13 2 :tab #{:shift} ::c))]
    (is (= ::a (get-in s1 [:focus :node-id])))
    (is (= ::c (get-in r-tab [:state :focus :node-id])))
    (is (= [::c] (mapv :node-id (focus-requests (:outputs r-tab)))))
    (is (= ::c (get-in r-stab [:state :focus :node-id])))))


(deftest command-pushed-outer-trap-stays-below-inner-geometry-trap
  ;; R1 #6: a rooted command-pushed outer scope must reconcile BELOW a newly
  ;; appearing inner geometry trap structurally nested inside it, so the
  ;; innermost trap is active and Tab stays inside the inner modal.
  (let [outer-entry {:node-id ::outer}
        outer-btn (modal-child [outer-entry] ::outer-btn 0 0 1 {} 100)
        inner-entry {:node-id ::inner-modal,
                     :op/meta {:focus/cycle-root true, :focus/trap? true}}
        inner-a (modal-child [outer-entry inner-entry] ::inner-a 20 100 1 {} 200)
        inner-b (modal-child [outer-entry inner-entry] ::inner-b 80 100 2
                             {:focus/default? true} 200)
        s0 (with-subs (boot-with [outer-btn])
                      {:subscription/op :focus/set,
                       :focus/id ::outer-btn, :node-id ::outer-btn})
        ;; Command-push the rooted outer scope (no geometry trap on ::outer)
        r-push (event/step s0 (rt 10 :subscription
                                  {:subscription/op :focus/push-scope,
                                   :scope/id ::outer,
                                   :node-id ::outer,
                                   :focus/restore-id ::outer-btn}))
        ;; Frame 43 introduces the inner geometry trap structurally under ::outer
        r-inner (event/step (:state r-push)
                            (rt 11 :geometry (geom 43 [outer-btn inner-a inner-b])))
        r-tab (event/step (:state r-inner) (key-event 12 0 :tab ::inner-b))
        r-tab-up (event/step (:state r-tab) (key-event 13 1 :tab #{} ::inner-a :up))
        ;; Frame 44 dismisses the inner geometry trap; the command scope survives
        r-pop-inner (event/step (:state r-tab-up)
                                (rt 14 :geometry (geom 44 [outer-btn])))
        r-pop-cmd (event/step (:state r-pop-inner)
                              (rt 15 :subscription {:subscription/op :focus/pop-scope}))]
    (is (= [::outer] (mapv :id (:focus-trap-stack (:state r-push)))))
    ;; Innermost (inner geometry) trap on top; outer command trap below it
    (is (= [::outer ::inner-modal] (mapv :id (:focus-trap-stack (:state r-inner)))))
    (is (= ::inner-b (get-in r-inner [:state :focus :node-id])))
    (is (= ::inner-a (get-in r-tab [:state :focus :node-id])))
    (is (= [::outer] (mapv :id (:focus-trap-stack (:state r-pop-inner)))))
    (is (= ::outer-btn (get-in r-pop-inner [:state :focus :node-id])))
    (is (nil? (:focus-trap-stack (:state r-pop-cmd))))
    (is (= ::outer-btn (get-in r-pop-cmd [:state :focus :node-id])))))


(deftest action-map-invalid-id-and-non-boolean-enabled-fail-at-admission-and-lookup
  ;; R1 #8: {:save {:action/id 42}} and non-boolean :enabled? must be rejected
  ;; both at yang.gui admission and at reducer lookup, before claiming the
  ;; keystroke. Valid keyword/string IDs and absent actions keep working.
  (let [bad-id-tree [:gui/button {:node-id ::bad-id,
                                  :gui/focusable true,
                                  :width 40, :height 20,
                                  :focus/action-map {:save {:action/id 42}}}
                     [:rect {:width 40, :height 20}]]
        bad-flag-tree [:gui/button {:node-id ::bad-flag,
                                    :gui/focusable true,
                                    :width 40, :height 20,
                                    :focus/action-map {:save {:enabled? "yes"}}}
                       [:rect {:width 40, :height 20}]]
        bad-id-compiled (yg/compile bad-id-tree {} {} {})
        bad-flag-compiled (yg/compile bad-flag-tree {} {} {})]
    (is (some #(= :invalid-focus-action-map (:reason %))
              (:diagnostics bad-id-compiled)))
    (is (some #(= :invalid-focus-action-map (:reason %))
              (:diagnostics bad-flag-compiled))))

  (let [anc {:node-id ::anc,
             :op/meta {:focus/action-map {:save {:action/id :save, :enabled? true}}}}
        leaf-meta {:a11y/states #{:focusable},
                   :focus/input-map
                   {:when-focused [{:key :key-s, :modifiers #{:control}, :action :save}
                                   {:key :key-e, :modifiers #{:control}, :action :flag}
                                   {:key :key-t, :modifiers #{:control}, :action :str}
                                   {:key :key-o, :modifiers #{:control}, :action :open}
                                   {:key :key-j, :modifiers #{:control},
                                    :action {:action/id :inline, :enabled? "yes"}}]}
                   :focus/action-map {:save {:action/id 42}
                                      :flag {:enabled? "yes"}
                                      :str {:action/id "save/cmd", :enabled? true}}}
        leaf (node ::leaf [anc {:node-id ::leaf, :op/meta leaf-meta}]
                   [(assoc (rect-region 0 0 50 24) :op/meta leaf-meta)])
        s0 (with-subs (boot-with [leaf])
                      {:subscription/op :focus/set, :focus/id ::leaf, :node-id ::leaf})
        r-num-id (event/step s0 (key-event 10 0 :key-s #{:control} ::leaf))
        r-flag (event/step (:state r-num-id) (key-event 11 1 :key-e #{:control} ::leaf))
        r-str-id (event/step (:state r-flag) (key-event 12 2 :key-t #{:control} ::leaf))
        r-absent (event/step (:state r-str-id) (key-event 13 3 :key-o #{:control} ::leaf))
        r-inline (event/step (:state r-absent) (key-event 14 4 :key-j #{:control} ::leaf))]
    ;; Numeric :action/id does not claim the stroke and does not fall through
    ;; to the enabled ancestor :save
    (is (empty? (action-dispatches (:outputs r-num-id))))
    ;; Non-boolean :enabled? does not claim the stroke
    (is (empty? (action-dispatches (:outputs r-flag))))
    ;; Valid non-empty string :action/id still dispatches
    (is (= ["save/cmd"] (mapv :action/id (action-dispatches (:outputs r-str-id)))))
    ;; Absent action still defaults to enabled
    (is (= [:open] (mapv :action/id (action-dispatches (:outputs r-absent)))))
    ;; Inline action definition with non-boolean :enabled? does not claim
    (is (empty? (action-dispatches (:outputs r-inline))))))


(deftest inner-command-trap-stays-above-newly-trapped-outer-geometry-ancestor
  ;; R3 edge 1: the command root ::inner is a path-only ancestor WITH indexed
  ;; metadata; reconciliation must use its full root-to-owner prefix (not the
  ;; singleton node-path fallback) so a newly trapped outer geometry ancestor
  ;; reconciles BELOW the active inner command trap and cannot steal focus.
  (let [outer-plain {:node-id ::outer, :op/meta {:focus/scope :outer-zone}}
        outer-trapped {:node-id ::outer,
                       :op/meta {:focus/cycle-root true, :focus/trap? true}}
        inner-entry {:node-id ::inner, :op/meta {:focus/scope :inner-zone}}
        inner-btn-f1 (modal-child [outer-plain inner-entry] ::inner-btn 20 100 1 {} 200)
        inner-btn-f2 (modal-child [outer-trapped inner-entry] ::inner-btn 20 100 1 {} 200)
        outer-btn (modal-child [outer-trapped] ::outer-btn 0 0 0
                               {:focus/default? true} 100)
        s0 (with-subs (boot-with [inner-btn-f1])
                      {:subscription/op :focus/set,
                       :focus/id ::inner-btn, :node-id ::inner-btn})
        r-push (event/step s0 (rt 10 :subscription
                                  {:subscription/op :focus/push-scope,
                                   :scope/id ::inner,
                                   :node-id ::inner,
                                   :focus/restore-id ::inner-btn}))
        ;; Frame 43 traps the outer geometry ancestor while the inner command
        ;; scope is active
        r-outer (event/step (:state r-push)
                            (rt 11 :geometry (geom 43 [outer-btn inner-btn-f2])))
        r-tab (event/step (:state r-outer) (key-event 12 0 :tab ::inner-btn))
        r-tab-up (event/step (:state r-tab) (key-event 13 1 :tab #{} ::inner-btn :up))
        ;; Frame 44 dismisses the outer geometry trap; the command scope survives
        r-pop-outer (event/step (:state r-tab-up)
                                (rt 14 :geometry (geom 44 [inner-btn-f1])))
        r-pop-cmd (event/step (:state r-pop-outer)
                              (rt 15 :subscription {:subscription/op :focus/pop-scope}))]
    (is (= [::inner] (mapv :id (:focus-trap-stack (:state r-push)))))
    ;; Outer geometry ancestor BELOW the inner command trap; focus not stolen
    (is (= [::outer ::inner] (mapv :id (:focus-trap-stack (:state r-outer)))))
    (is (= ::inner-btn (get-in r-outer [:state :focus :node-id])))
    (is (= ::inner-btn (get-in r-tab [:state :focus :node-id])))
    (is (= [::inner] (mapv :id (:focus-trap-stack (:state r-pop-outer)))))
    (is (= ::inner-btn (get-in r-pop-outer [:state :focus :node-id])))
    (is (nil? (:focus-trap-stack (:state r-pop-cmd))))
    (is (= ::inner-btn (get-in r-pop-cmd [:state :focus :node-id])))))


(deftest shared-id-command-and-geometry-traps-keep-both-lifecycles
  ;; R3 edge 2: a command scope pushed with the same id as a presented
  ;; geometry trap must not collapse the geometry record; popping the command
  ;; leaves the still-presented geometry trap active (no empty stack, no
  ;; re-push focus jump on the next frame).
  (let [m-entry {:node-id ::modal,
                 :op/meta {:focus/cycle-root true, :focus/trap? true}}
        m-a (modal-child [m-entry] ::m-a 20 100 1 {} 200)
        m-b (modal-child [m-entry] ::m-b 80 100 2 {:focus/default? true} 200)
        s0 (boot-with [m-a m-b])
        ;; Geometry trap ::modal active with focus ::m-b; push a command scope
        ;; sharing its id
        r-push (event/step s0 (rt 10 :subscription
                                  {:subscription/op :focus/push-scope,
                                   :scope/id ::modal,
                                   :focus/restore-id ::m-a}))
        ;; Next geometry frame must keep BOTH records (geometry below command)
        r-frame (event/step (:state r-push) (rt 11 :geometry (geom 43 [m-a m-b])))
        r-tab (event/step (:state r-frame) (key-event 12 0 :tab ::m-b))
        r-tab-up (event/step (:state r-tab) (key-event 13 1 :tab #{} ::m-a :up))
        ;; Popping the command leaves the presented geometry trap active
        r-pop-cmd (event/step (:state r-tab-up)
                              (rt 14 :subscription {:subscription/op :focus/pop-scope}))
        ;; Following frame must NOT re-push the geometry trap as new
        r-frame2 (event/step (:state r-pop-cmd) (rt 15 :geometry (geom 44 [m-a m-b])))]
    (is (= ::m-b (get-in s0 [:focus :node-id])))
    (is (= [::modal ::modal] (mapv :id (:focus-trap-stack (:state r-push)))))
    (is (= [:geometry :command] (mapv :source (:focus-trap-stack (:state r-push)))))
    (is (= [:geometry :command] (mapv :source (:focus-trap-stack (:state r-frame)))))
    (is (= ::m-b (get-in r-frame [:state :focus :node-id])))
    (is (= ::m-a (get-in r-tab [:state :focus :node-id])))
    (is (= [::modal] (mapv :id (:focus-trap-stack (:state r-pop-cmd)))))
    (is (= :geometry (:source (first (:focus-trap-stack (:state r-pop-cmd))))))
    (is (= ::m-a (get-in r-pop-cmd [:state :focus :node-id])))
    (is (= [::modal] (mapv :id (:focus-trap-stack (:state r-frame2)))))
    (is (= :geometry (:source (first (:focus-trap-stack (:state r-frame2))))))
    (is (= ::m-a (get-in r-frame2 [:state :focus :node-id])))))


(deftest shared-id-distinct-roots-order-by-ancestry-and-restore-on-dismissal
  ;; R4: an inner geometry modal and an outer command trap sharing an ID on
  ;; DIFFERENT roots must order by ancestry (innermost active), and dismissing
  ;; the inner modal must restore focus even though the same-ID command scope
  ;; survives.
  (let [outer-entry {:node-id ::outer}
        outer-btn (modal-child [outer-entry] ::outer-btn 0 0 1 {} 100)
        inner-entry {:node-id ::inner,
                     :op/meta {:focus/cycle-root :shared,
                               :focus/trap? true,
                               :focus/restore-id ::outer-btn}}
        inner-a (modal-child [outer-entry inner-entry] ::inner-a 20 100 1 {} 200)
        inner-b (modal-child [outer-entry inner-entry] ::inner-b 80 100 2
                             {:focus/default? true} 200)
        ;; Inner geometry modal (id :shared, root ::inner) opens first
        s0 (boot-with [outer-btn inner-a inner-b])
        ;; Outer command scope pushes with the SAME id on a different root
        r-push (event/step s0 (rt 10 :subscription
                                  {:subscription/op :focus/push-scope,
                                   :scope/id :shared,
                                   :node-id ::outer,
                                   :focus/restore-id ::outer-btn}))
        ;; Frame 43 must reconcile the inner modal back ABOVE the command trap
        r-reconcile (event/step (:state r-push)
                                (rt 11 :geometry (geom 43 [outer-btn inner-a inner-b])))
        r-tab (event/step (:state r-reconcile) (key-event 12 0 :tab ::inner-b))
        r-tab-up (event/step (:state r-tab) (key-event 13 1 :tab #{} ::inner-a :up))
        ;; Frame 44 dismisses the inner modal; the command scope survives and
        ;; dismissal must restore ::outer-btn (not be suppressed by shared id)
        r-close (event/step (:state r-tab-up)
                            (rt 14 :geometry (geom 44 [outer-btn])))
        r-pop-cmd (event/step (:state r-close)
                              (rt 15 :subscription {:subscription/op :focus/pop-scope}))]
    (is (= ::inner-b (get-in s0 [:focus :node-id])))
    ;; Push conjons the command scope onto the surviving geometry trap
    (is (= [:shared :shared] (mapv :id (:focus-trap-stack (:state r-push)))))
    (is (= [:geometry :command] (mapv :source (:focus-trap-stack (:state r-push)))))
    ;; Distinct roots order by ancestry: command (outer) below geometry (inner)
    (is (= [:shared :shared] (mapv :id (:focus-trap-stack (:state r-reconcile)))))
    (is (= [:command :geometry] (mapv :source (:focus-trap-stack (:state r-reconcile)))))
    (is (= ::inner-b (get-in r-reconcile [:state :focus :node-id])))
    (is (= ::inner-a (get-in r-tab [:state :focus :node-id])))
    (is (= [:shared] (mapv :id (:focus-trap-stack (:state r-close)))))
    (is (= :command (:source (first (:focus-trap-stack (:state r-close))))))
    (is (= ::outer-btn (get-in r-close [:state :focus :node-id])))
    (is (nil? (:focus-trap-stack (:state r-pop-cmd))))
    (is (= ::outer-btn (get-in r-pop-cmd [:state :focus :node-id])))))


(deftest simultaneous-modal-swap-initializes-incoming-default-not-outgoing-restore
  ;; R5: one frame dismisses modal A and opens sibling modal B. The incoming
  ;; modal's :focus/default? must win; modal A's :focus/restore-id (pointing at
  ;; a NON-default node inside B) must not override it. Dismissing B afterwards
  ;; still uses the prescribed restoration fallback.
  (let [bg-btn (focusable-node ::bg-btn 0 0 1 {} 100)
        a-entry {:node-id ::modal-a,
                 :op/meta {:focus/cycle-root true,
                           :focus/trap? true,
                           :focus/restore-id ::b-other}}
        a-btn (modal-child [a-entry] ::a-btn 20 100 1 {:focus/default? true} 200)
        b-entry {:node-id ::modal-b,
                 :op/meta {:focus/cycle-root true, :focus/trap? true}}
        b-other (modal-child [b-entry] ::b-other 20 200 1 {} 200)
        b-default (modal-child [b-entry] ::b-default 80 200 2
                               {:focus/default? true} 200)
        s0 (boot-with [bg-btn a-btn])
        ;; Frame 43 replaces modal A with sibling modal B in a single step
        r-swap (event/step s0 (rt 10 :geometry (geom 43 [bg-btn b-other b-default])))
        ;; Frame 44 dismisses modal B; empty stack -> canonical fallback
        r-pop (event/step (:state r-swap) (rt 11 :geometry (geom 44 [bg-btn])))]
    (is (= ::a-btn (get-in s0 [:focus :node-id])))
    (is (= [::modal-a] (mapv :id (:focus-trap-stack s0))))
    ;; Incoming modal B initializes to its :focus/default?, NOT A's restore-id
    (is (= [::modal-b] (mapv :id (:focus-trap-stack (:state r-swap)))))
    (is (= ::b-default (get-in r-swap [:state :focus :node-id])))
    (is (= [::b-default] (mapv :node-id (focus-requests (:outputs r-swap)))))
    (is (nil? (:focus-trap-stack (:state r-pop))))
    (is (= ::bg-btn (get-in r-pop [:state :focus :node-id])))))


(deftest empty-incoming-modal-clears-stale-focus-and-later-default-initializes
  ;; R6: modal A -> empty modal B (no eligible focusable yet) in one frame must
  ;; clear stale focus to nil; the next frame presenting B's controls must
  ;; initialize focus to B's :focus/default?.
  (let [a-entry {:node-id ::modal-a,
                 :op/meta {:focus/cycle-root true, :focus/trap? true}}
        old-button (modal-child [a-entry] ::old-button 20 100 1
                                {:focus/default? true} 200)
        b-entry {:node-id ::modal-b,
                 :op/meta {:focus/cycle-root true, :focus/trap? true}}
        ;; Frame 43: modal B presented with NO focusable control
        b-empty (node ::b-placeholder
                      [b-entry {:node-id ::b-placeholder}]
                      [(rect-region 20 200 120 60 200)])
        b-other (modal-child [b-entry] ::b-other 20 200 1 {} 200)
        b-default (modal-child [b-entry] ::b-default 80 200 2
                               {:focus/default? true} 200)
        s0 (boot-with [old-button])
        r-swap (event/step s0 (rt 10 :geometry (geom 43 [b-empty])))
        r-fill (event/step (:state r-swap)
                           (rt 11 :geometry (geom 44 [b-other b-default])))]
    (is (= ::old-button (get-in s0 [:focus :node-id])))
    ;; Empty incoming modal clears stale focus to nil (explicit clear effect)
    (is (nil? (get-in r-swap [:state :focus :node-id])))
    (is (nil? (get-in r-swap [:state :focus :id])))
    (is (= [::modal-b] (mapv :id (:focus-trap-stack (:state r-swap)))))
    (is (some #(and (= :dao.gui.event/focus-request (:effect/kind %))
                    (= :clear (:operation %)))
              (:outputs r-swap)))
    ;; Next frame initializes to B's :focus/default?
    (is (= ::b-default (get-in r-fill [:state :focus :node-id])))
    (is (= [::b-default] (mapv :node-id (focus-requests (:outputs r-fill)))))))
