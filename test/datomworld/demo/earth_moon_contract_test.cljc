(ns datomworld.demo.earth-moon-contract-test
  "Slice 0B1 baseline contract tests (Gates 1 & 2 + minimal Yin VM / UCF round-trip):
   - Gate 1: Closed `dao.star.ui/snapshot` admission and negative-contract rejections.
   - Gate 2: Dual-compiler (`yang.gui/compile-world` + `yang.html/render`) canonical
     fixture, external `:view/portal` compile, portable `ratio-value?` and
     round-half-away-from-zero `quantize-micro`.
   - Minimal test-local Yin VM park + Mode 2 UCF checkpoint/resume round-trip."
  (:require #?(:cljd [cljd.test :refer [deftest is testing]]
               :jolt [clojure.test :refer [deftest is testing]]
               :cljs [cljs.test :refer-macros [deftest is testing]]
               :clj [clojure.test :refer [deftest is testing]])
            [clojure.string :as str]
            [dao.await :as await]
            [dao.jing :as jing]
            [dao.jing.cbor :as cbor]
            [dao.postgraphics.geometry :as geometry]
            [dao.postgraphics.profile :as profile]
            [dao.postgraphics.world :as world]
            [dao.star.ui :as ui]
            [dao.stream :as stream]
            [dao.stream.codec :as codec]
            [yang.clojure :as clj]
            [yang.gui :as gui]
            [yang.html :as html]
            [yang.html.wire :as wire]
            [yin.vm :as vm]
            [yin.vm.data :as data]
            [yin.vm.engine :as engine]
            [yin.vm.integer :as integer]
            [yin.vm.module :as module]
            [yin.vm.semantic :as semantic]
            [yin.vm.semantic.code :as code]
            [yin.vm.semantic.linearize :as linearize]
            [yin.vm.ucf.rows :as rows]))


;; =============================================================================
;; Portable Numeric Guards (CLJD / Jolt Reader Precedence & Quantization)
;; =============================================================================

(defn- ratio-value?
  [x]
  #?(:cljd false
     :jolt false
     :clj (ratio? x)
     :default false))


(defn- host-floor
  [x]
  #?(:cljd (.floorToDouble (double x))
     :jolt (Math/floor x)
     :cljs (js/Math.floor x)
     :clj (Math/floor (double x))))


(defn- host-ceil
  [x]
  #?(:cljd (.ceilToDouble (double x))
     :jolt (Math/ceil x)
     :cljs (js/Math.ceil x)
     :clj (Math/ceil (double x))))


(defn- quantize-micro
  "Single portable round-half-away-from-zero quantization to 1e-6."
  [x]
  (let [scaled (* (double x) 1000000.0)
        q (if (neg? scaled)
            (host-ceil (- scaled 0.5))
            (host-floor (+ scaled 0.5)))
        v (/ (double q) 1000000.0)]
    (if (zero? v) 0.0 v)))


;; =============================================================================
;; Canonical Executable Snapshot Fixture (§3.1)
;; =============================================================================

(def canonical-earth-moon-snapshot
  {:dao.gui/snapshot-version 1
   :dao.star/lineage "earth-moon-1"
   :dao.star/occurrence "occ-1"
   :dao.gui/tx 1
   :dao.gui/clock-policy :cadence
   :dao.gui/state
   {:clock {:base-seconds 0.0
            :rate 1.0
            :playing? true
            :clock-epoch 1
            :scripted-seconds nil}
    :drag-action :scrub
    :orbit {:yaw 0.0 :pitch 0.0}
    :gesture nil}
   :dao.gui/actions
   {:em/toggle-play      {:action/id :em/toggle-play      :label "Play / Pause" :shortcut "Space"      :enabled? true}
    :em/dir-reverse      {:action/id :em/dir-reverse      :label "Reverse"      :shortcut "ArrowLeft"  :enabled? true}
    :em/dir-forward      {:action/id :em/dir-forward      :label "Forward"      :shortcut "ArrowRight" :enabled? true}
    :em/rate-up          {:action/id :em/rate-up          :label "Faster"       :shortcut "ArrowUp"    :enabled? true}
    :em/rate-down        {:action/id :em/rate-down        :label "Slower"       :shortcut "ArrowDown"  :enabled? true}
    :em/toggle-drag-mode {:action/id :em/toggle-drag-mode :label "Drag: Scrub"  :shortcut nil          :enabled? true}
    :em/reset            {:action/id :em/reset            :label "Reset"        :shortcut "R"          :enabled? true}
    :em/quit             {:action/id :em/quit             :label "Quit"         :shortcut "Escape"     :enabled? true}}
   :dao.gui/tree
   [:gui/stack {:node-id :em/root :width 800.0 :height 600.0}
    [:gui/viewport-3d
     {:node-id :em/viewport
      :gui/id :em/viewport
      :width 800.0
      :height 600.0
      :on-tap true
      :gui/focusable true
      :ops [{:portal/root :datomworld.earth-moon/scene}
            {:op/kind :camera3d/set
             :camera/id :camera
             :pose {:position [0.0 2.8 11.0] :orientation [-0.119712 0.0 0.0 0.992809]}
             :projection :perspective
             :vertical-fov-deg 48.0
             :near 0.1
             :far 80.0}]}]
    [:gui/row
     {:node-id :em/hud
      :alignment :bottom-center
      :z-index 1
      :gap 8
      :cross-align :center
      :padding [8 12 8 12]}
     [:gui/button {:node-id :em/btn-play
                   :action/id :em/toggle-play
                   :on-tap true
                   :gui/focusable true
                   :a11y/role :button
                   :padding [6 10 6 10]}
      [:gui/text {:value "Pause"}]]
     [:gui/button {:node-id :em/btn-drag
                   :action/id :em/toggle-drag-mode
                   :on-tap true
                   :gui/focusable true
                   :a11y/role :button
                   :padding [6 10 6 10]}
      [:gui/text {:value "Drag: Scrub"}]]
     [:gui/button {:node-id :em/btn-reset
                   :action/id :em/reset
                   :on-tap true
                   :gui/focusable true
                   :a11y/role :button
                   :padding [6 10 6 10]}
      [:gui/text {:value "Reset"}]]]]})


(def ^:private base-caps
  {:viewport-size [800.0 600.0]
   :measure-text (fn [{:keys [text/value text/font-size]}]
                   (let [sz (or font-size 14)]
                     {:width (* (count (or value "")) 0.6 sz)
                      :height (* 1.2 sz)
                      :baseline sz}))})


(defn- nodes-of-kind
  [w kind]
  (filterv #(= kind (:op/kind %)) (vals (:nodes w))))


(defn- valid-world?
  [w]
  (and (= [] (world/structural-diagnostics w))
       (= [] (profile/scan-negative w))
       (world/publication-safe? w)
       (world/content-address? (world/address w))))


(defn- count-occurrences
  [s sub]
  (if (or (empty? s) (empty? sub))
    0
    (loop [idx 0 n 0]
      (let [pos (str/index-of s sub idx)]
        (if pos
          (recur (+ pos (count sub)) (inc n))
          n)))))


;; =============================================================================
;; Gate 1: Closed `dao.star.ui/snapshot` Admission & Negative Contract
;; =============================================================================

(deftest gate-1-canonical-snapshot-admission-and-negative-contract
  (testing "Canonical Earth/Moon snapshot passes closed dao.star.ui/snapshot admission"
    (let [res (ui/snapshot canonical-earth-moon-snapshot)]
      (is (= :ok (:status res)) (pr-str (:diagnostics res)))
      (is (= [] (:diagnostics res)))
      (is (= canonical-earth-moon-snapshot (:snapshot res)))))

  (testing "Unknown root keys are refused with observable diagnostics"
    (doseq [bad-key [:dao.star.ui/version
                     :dao.star.ui/app-id
                     :dao.gui/viewport
                     :dao.gui/clock
                     :authority-age-ms]]
      (let [res (ui/snapshot (assoc canonical-earth-moon-snapshot bad-key 1))]
        (is (= :refused (:status res)) (str "expected refusal for " bad-key))
        (is (seq (:diagnostics res))))))

  (testing "Target-leaking keys inside state/tree are refused by dao.star.ui/snapshot"
    (doseq [bad-key [:wgsl :html :css :pixel-buffer]]
      (let [res (ui/snapshot (assoc-in canonical-earth-moon-snapshot [:dao.gui/state bad-key] "leak"))]
        (is (= :refused (:status res)) (str "expected refusal for target leak " bad-key))
        (is (seq (:diagnostics res))))))

  (testing "Legacy render-state ops in :gui/viewport-3d are rejected by both dao.star.ui/snapshot and yang.gui/compile"
    (doseq [bad-op [{:op/kind :state/depth-test :enabled? true}
                    {:op/kind :frame/clear :color [0 0 0 1]}]]
      (let [tree [:gui/viewport-3d {:node-id :em/viewport
                                    :width 800.0 :height 600.0
                                    :ops [bad-op]}]
            snap-res (ui/snapshot (assoc canonical-earth-moon-snapshot :dao.gui/tree tree))
            compiled (gui/compile tree nil {} base-caps)]
        (is (= :refused (:status snap-res))
            (str "expected dao.star.ui/snapshot refusal for " (:op/kind bad-op)))
        (is (= :target-leakage (get-in snap-res [:diagnostics 0 :reason])))
        (is (= :dao.gui/unsupported-world-op
               (get-in compiled [:diagnostics 0 :diagnostic/kind]))
            (str "expected :dao.gui/unsupported-world-op for " (:op/kind bad-op)))
        (is (valid-world? (:world compiled)))))))


;; =============================================================================
;; Gate 2: Dual-Compiler Canonical Fixture & Portable Numeric Quantization
;; =============================================================================

(deftest gate-2-dual-compiler-and-portable-quantization
  (testing "yang.gui/compile-world produces a valid Layer 1 World with external :view/portal and HUD regions"
    (let [w (gui/compile-world (:dao.gui/tree canonical-earth-moon-snapshot)
                               nil {} base-caps)
          portals (nodes-of-kind w :view/portal)
          geom (geometry/project w)]
      (is (valid-world? w))
      (is (= 1 (count portals)))
      (let [p (first portals)
            ext-world {:dao.postgraphics/world :datomworld.earth-moon/scene
                       :frame 1
                       :dao.postgraphics/profile :profile/earth-moon
                       :clocks {:master :display :anchor-us 0
                                :display {:tick 0 :hz 60}}
                       :space {:id :space/world :units :m :origin :center :extent [800 600]}
                       :roots [:root]
                       :nodes {:root {:id :root :op/kind :scene/group
                                      :children [[:datomworld.earth-moon/scene :camera]]}
                               :camera {:id :camera :op/kind :scene/camera
                                        :projection :perspective
                                        :vertical-fov-deg 48.0
                                        :near 0.1 :far 80.0}}
                       :definitions []
                       :source :datomworld.earth-moon/test}]
        (is (= :datomworld.earth-moon/scene (:root p)))
        (is (= :camera (:camera p)))
        (is (true? (world/node-id? (:camera p)))
            "portal camera ID must satisfy dao.postgraphics.world/node-id?")
        (is (= [800.0 600.0] (:extent p)))
        (is (valid-world? ext-world))
        (is (= :scene/camera (get-in ext-world [:nodes (:camera p) :op/kind]))
            "compiled portal camera ID must resolve to the external World's :scene/camera node"))
      (is (some #{:datomworld.earth-moon/scene} (:definitions w)))
      (doseq [node-id [:em/viewport :em/btn-play :em/btn-drag :em/btn-reset]]
        (let [bounds (get-in geom [:regions node-id :regions 0 :bounds])]
          (is (map? bounds) (str "missing bounds for " node-id))
          (is (pos? (:width bounds)) (str "non-positive width for " node-id))
          (is (pos? (:height bounds)) (str "non-positive height for " node-id))))))

  (testing "yang.html/render produces a single data-ignore-morph slot and sibling HUD controls"
    (let [rendered (html/render canonical-earth-moon-snapshot)
          html-str (:html rendered)
          expected-slot-id (str "dao-slot-" (wire/encode-dom-key :em/viewport))
          expected-data-slot (str "data-dao-slot=\"" (wire/encode-target-id :em/viewport) "\"")]
      (is (string? html-str))
      (is (= 1 (count-occurrences html-str expected-slot-id))
          (str "expected exact slot id " expected-slot-id " once in HTML"))
      (is (str/includes? html-str expected-data-slot))
      (is (str/includes? html-str "data-ignore-morph"))
      (doseq [label ["Pause" "Drag: Scrub" "Reset"]]
        (is (str/includes? html-str label)
            (str "expected sibling HUD button label " label)))))

  (testing "Portable ratio-value? and round-half-away-from-zero quantize-micro"
    (is (false? (ratio-value? 0.5)))
    (is (false? (ratio-value? 1)))
    #?(:cljd nil
       :jolt nil
       :clj (is (true? (ratio-value? 1/2))))
    (doseq [[input expected] [[0.0 0.0]
                              [-0.0 0.0]
                              [0.0000005 0.000001]
                              [-0.0000005 -0.000001]
                              [0.0000015 0.000002]
                              [-0.0000015 -0.000002]
                              [0.0000025 0.000003]
                              [-0.0000025 -0.000003]]]
      (let [q (quantize-micro input)]
        (is (false? (ratio-value? q)))
        (is (codec/safe-number? q))
        (is (= expected q) (str "quantize-micro(" input ")"))))))


;; =============================================================================
;; Minimal Test-Local Yin VM + Mode 2 UCF Checkpoint/Resume Round-Trip
;; =============================================================================

(defrecord LocalLog [id log-items]
  stream/IDaoStreamDescriptor
  (descriptor [_]
    (stream/ok-result {:dao.stream/identity id
                       :dao.stream/descriptor {:dao.stream/type ::local-log
                                               :dao.stream/identity id}}))
  stream/IDaoStreamReader
  (cursor [_ anchor]
    (case anchor
      :dao.stream/oldest (stream/ok-result {:dao.stream/cursor [id 0]})
      :dao.stream/newest (stream/ok-result {:dao.stream/cursor [id (count log-items)]})
      (stream/outcome-result :dao.stream/invalid-anchor)))
  (next [_ cursor]
    (let [[source position] (when (vector? cursor) cursor)]
      (cond
        (not (and (vector? cursor) (= 2 (count cursor)) (integer? position)))
        (stream/outcome-result :dao.stream/invalid-cursor)
        (not= id source) (stream/outcome-result :dao.stream/cursor-mismatch)
        (not (<= 0 position (count log-items))) (stream/outcome-result :dao.stream/invalid-cursor)
        (= position (count log-items)) (stream/outcome-result :dao.stream/blocked)
        :else (stream/ok-result {:dao.stream/value (nth log-items position)
                                 :dao.stream/cursor [id (inc position)]}))))
  stream/IDaoStreamWriter
  (append! [log value]
    (stream/ok-result {::log (update log :log-items conj value)})))


(defn- serve-local-log
  [log]
  (let [{:dao.stream/keys [identity descriptor]} (stream/descriptor log)]
    {:dao.stream/identity identity :dao.stream/channel descriptor}))


(defn- create-test-vm
  [secret]
  (semantic/create-vm
    {:primitives vm/primitives
     :capability-secret secret
     :modules (-> (module/default-registry)
                  await/registry
                  data/register-data-module
                  (integer/register-integer-module {::integer/max-bits 53
                                                    ::integer/max-digits 16}))}))


(defn- minimal-em-program
  []
  (let [src '(do
               (require 'data)
               (require 'integer)
               (require 'dao.await)
               (let [input-cursor (dao.await/cursor input)]
                 (loop [tx 0 playing true]
                   (let [occ (data/str-concat "occ-" (integer/format tx))
                         snap {:dao.gui/snapshot-version 1
                               :dao.star/lineage "earth-moon-1"
                               :dao.star/occurrence occ
                               :dao.gui/tx tx
                               :dao.gui/clock-policy :cadence
                               :dao.gui/state {:playing? playing}
                               :dao.gui/actions {:em/toggle-play
                                                 {:action/id :em/toggle-play
                                                  :label "Play / Pause"
                                                  :enabled? true}}
                               :dao.gui/tree [:gui/stack {:node-id :em/root :width 800 :height 600}
                                              [:gui/button {:node-id :em/btn-play
                                                            :action/id :em/toggle-play
                                                            :on-tap true}
                                               [:gui/text {:value (if playing "Pause" "Play")}]]]}]
                     (dao.await/>! output {:dao.star/ui snap})
                     (let [ev (get (dao.await/<! input-cursor) :dao.star/input)
                           act (get ev :action/id)
                           next-playing (if (= act :em/toggle-play) (not playing) playing)]
                       (recur (+ tx 1) next-playing))))))
        ast (clj/compile src)
        program (:vector (linearize/project ast))]
    {:program program
     :source-index {(jing/segment-key program) #{(jing/segment-key [:yin/tree ast])}}}))


(defn- step-publish
  [in out machine]
  (let [entry (first (:wait-set machine))
        value (:datom entry)
        ack (stream/append! out value)
        out' (::log ack)
        m1 (vm/run (engine/apply-put machine entry ack))
        cell (get-in m1 [:wait-set 0 :cursor-ref :id])
        m2 (if (get-in m1 [:resources cell :yin.k/unminted])
             (engine/apply-mint m1 cell (:dao.stream/cursor (stream/cursor in :dao.stream/oldest)))
             m1)]
    {:in in :out out' :machine m2 :snapshot (:dao.star/ui value)}))


(defn- step-input
  [in out machine input-msg]
  (let [in' (::log (stream/append! in input-msg))
        entry (first (:wait-set machine))
        cursor (get-in machine [:resources (:id (:cursor-ref entry)) :cursor])
        outcome (stream/next in' cursor)
        m1 (vm/run (engine/apply-next machine entry outcome))]
    (step-publish in' out m1)))


(deftest minimal-yin-vm-and-ucf-round-trip
  (let [{:keys [program source-index]} (minimal-em-program)
        in (->LocalLog :dao.star/input [])
        out (->LocalLog :dao.star/ui [])
        m0 (create-test-vm "em-contract/source")
        env {'input (engine/issue-ref m0 :stream-ref :in)
             'output (engine/issue-ref m0 :stream-ref :out)}
        m-boot (-> m0
                   (assoc :env env :free-env env :yin.k/gate :running)
                   (update :resources assoc :in in :out out)
                   (semantic/load-vector program code/contract)
                   vm/run)
        s0 (step-publish in out m-boot)
        ;; Lift parked continuation to canonical UCF bytes
        pack (rows/lift-task (:machine s0) serve-local-log {:source-index source-index})
        addr (rows/pack-address pack)
        bytes (jing/canonical-bytes pack)
        ;; Lower on a fresh VM with a new capability secret
        logs {:dao.star/input (:in s0) :dao.star/ui (:out s0)}
        resumed-m (-> (rows/lower-task
                        (create-test-vm "em-contract/receiver")
                        (cbor/decode bytes)
                        (fn [descriptor]
                          (if-let [log (get logs (:dao.stream/identity descriptor))]
                            (stream/ok-result {:dao.stream/handle log})
                            (stream/outcome-result :dao.stream/unavailable)))
                        {})
                      (assoc :yin.k/gate :running))
        toggle-msg {:dao.star/lineage "earth-moon-1"
                    :dao.star/occurrence "occ-0"
                    :dao.star/input {:action/id :em/toggle-play
                                     :node-id :em/btn-play
                                     :event/kind :activate
                                     :arguments {}}}
        direct-s1 (step-input (:in s0) (:out s0) (:machine s0) toggle-msg)
        resumed-s1 (step-input (:in s0) (:out s0) resumed-m toggle-msg)]
    (is (= :ok (:status (ui/snapshot (:snapshot s0)))))
    (is (= true (get-in (:snapshot s0) [:dao.gui/state :playing?])))
    (is (= :next (get-in (:machine s0) [:wait-set 0 :reason])))
    (is (seq bytes))
    (is (jing/segment-bytes-match? addr bytes))
    (is (= :ok (:status (ui/snapshot (:snapshot resumed-s1)))))
    (is (= (:snapshot direct-s1) (:snapshot resumed-s1)))
    (is (= 1 (get-in (:snapshot resumed-s1) [:dao.gui/tx])))
    (is (= false (get-in (:snapshot resumed-s1) [:dao.gui/state :playing?])))))
