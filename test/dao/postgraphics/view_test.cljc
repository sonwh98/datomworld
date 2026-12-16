(ns dao.postgraphics.view-test
  "dao.postgraphics.view against v11 §3.2.2 (:212-226), §4 (:264) and the
   selection record of dao.nao.wgpu.md:339-351.

   Gate rows (dao.postgraphics.v11.md:523-524, :529): a late XR pose never
   amends a frozen selection, a stale pose is refused after a gap, and a
   recentered eye invalidates old mappings. Required passthrough, depth
   occlusion, reprojection and clarity are distinguished from preferences,
   and required tracking or permissions that are unavailable refuse."
  (:require [clojure.test :refer [are deftest is]]
            [dao.postgraphics.math :as m]
            [dao.postgraphics.profile :as profile]
            [dao.postgraphics.profile-test :as ft]
            [dao.postgraphics.view :as v]
            [dao.postgraphics.world :as w]))


(def head
  "The identity head orientation."
  [0.0 0.0 0.0 1.0])


(def headset
  "The §3.2.2 observation of the hangar, as the design states it."
  {:dao.postgraphics.view/viewer :headset/a
   :dao.postgraphics/world :root/hangar
   :camera :lens
   :space :stage
   :extent [2160 2160]
   :dpi 460
   :gamut :display-p3
   :clocks {:anchor-us 2002000
            :clock/tracking {:tick 812 :hz 1000}
            :predicted-display-us 2013000}
   :head :pose/head
   :views [{:id :left :offset-m [-0.032 0 0]}
           {:id :right :offset-m [0.032 0 0]}]
   :passthrough :requested
   :occlusion :real-depth
   :reprojection :motion-stable
   :aa :stable-edges
   :clarity {:priority :gaze}
   :layers [{:panel :console :prefer :cylinder :order 2}]})


(defn sample
  "A tracking fact of the headset in stage space, generation 3."
  [sample-us position & {:keys [valid? velocity angular-velocity]}]
  (cond-> {:viewer :headset/a
           :sample-us sample-us
           :space :stage
           :space-generation 3
           :valid? (not= false valid?)
           :pose {:position position :orientation head}}
    velocity (assoc :velocity velocity)
    angular-velocity (assoc :angular-velocity angular-velocity)))


(def ring
  "A tracking ring: a standing sample, a rising one and a later one."
  [(sample 2000000 [1.6 1.7 0])
   (sample 2010000 [1.6 1.7 0.1] :velocity [0 0 1])
   (sample 2025000 [9 9 9])])


(defn hangar-world
  "The hangar fixture, scoped: its nodes by ID."
  []
  (w/scoped (ft/read-fixture "world/hangar.edn")))


(defn reasons
  "The distinct reasons of a refusal, as a set."
  [result]
  (into #{} (map :reason) (:diagnostics result)))


(defn close?
  "Whether every number of actual is within 1e-9 of expected's."
  [expected actual]
  (cond
    (vector? expected) (and (vector? actual) (= (count expected) (count actual))
                            (every? true? (map close? expected actual)))
    (number? expected) (and (number? actual)
                            (<= (m/mabs (- (double expected) (double actual))) 1.0e-9))
    (map? expected) (and (map? actual)
                         (every? (fn [[k x]] (close? x (get actual k))) expected))
    :else (= expected actual)))


(defn clip
  "A view-space point through a projection, as normalized device coords."
  [projection point]
  (let [[x y z w] (m/clip-coords projection point)]
    [(/ x w) (/ y w) (/ z w)]))


(defn refusal-reason
  "The reason of the diagnostic a refused cover or effective view carries."
  [result]
  (:reason (:diagnostic result)))


(def tan-36
  "The tangent of half the hangar camera's 72 degree field of view."
  (/ (m/msin (* 36.0 (/ m/PI 180.0))) (m/mcos (* 36.0 (/ m/PI 180.0)))))


(def top-at-near
  "The hangar frustum's top at the near plane."
  (* 0.05 tan-36))


;; -----------------------------------------------------------------------------
;; The observation (v11:214-226)
;; -----------------------------------------------------------------------------


(deftest the-section-3-2-2-observation-is-valid
  (is (= [] (v/validate headset)))
  (is (= (w/digest headset) (w/digest (v/check headset))))
  (is (= headset (select-keys (v/check headset) (keys headset))))
  (is (= [] (v/validate (update-in headset [:clocks] dissoc :clock/tracking)))
      "the tracking clock is optional")
  (is (= [] (v/validate (dissoc headset :dpi :gamut :passthrough :occlusion :reprojection
                                :aa :clarity :layers :permissions :calibration))))
  (is (v/address (dissoc headset :dpi)) "the bare observation still has an identity")
  (is (w/content-address? (v/address headset))))


(deftest the-observation-schema-is-closed
  (are [mutate path reason] (some (fn [d] (and (= path (:node-path d)) (= reason (:reason d))))
                                  (v/validate (mutate headset)))
    #(assoc % :wgpu/unsupported -8) [:wgpu/unsupported] :unknown-field
    #(assoc % :atlas/kind :alpha) [:atlas/kind] :unknown-field
    #(dissoc % :views) [:views] :field-required
    #(dissoc % :head) [:head] :field-required
    #(dissoc % :clocks) [:clocks] :field-required
    #(dissoc % :extent) [:extent] :field-required
    #(assoc % :space :mars) [:space] :space-invalid
    #(assoc % :extent [2160 0]) [:extent] :extent-invalid
    #(assoc % :extent [-1.0 2160.0]) [:extent] :extent-invalid
    #(assoc % :extent [2160.0 2160.0 1]) [:extent] :extent-invalid
    #(assoc % :dpi 0) [:dpi] :dpi-invalid
    #(assoc % :gamut "p3") [:gamut] :gamut-invalid
    #(assoc % :head 7) [:head] :pose-invalid
    #(assoc % :views []) [:views] :views-required
    #(assoc % :views {}) [:views] :views-required
    #(assoc-in % [:views 1 :id] :left) [:views] :duplicate-view
    #(assoc-in % [:views 0 :offset-m] [0 0]) [:views 0 :offset-m] :offset-invalid
    #(assoc-in % [:views 0 :frustum] {:near 1 :far 2 :left 3 :right 1
                                      :bottom -1 :top 1})
    [:views 0 :frustum] :frustum-invalid
    #(assoc-in % [:views 0 :frustum :near] 0) [:views 0 :frustum] :frustum-invalid
    #(assoc-in % [:views 0 :frustum :samples] 4) [:views 0 :frustum] :frustum-invalid
    #(assoc-in % [:views 0 :frustum :far] 1) [:views 0 :frustum] :frustum-invalid
    #(assoc-in % [:views 0 :pose] {:position [0 0 0] :orientation [2 0 0 0]})
    [:views 0 :pose] :pose-invalid
    #(assoc-in % [:views 0 :eye] 1) [:views 0 :eye] :unknown-field
    #(assoc % :views [{:id :left}]) [:views 0 :offset-m] :offset-invalid
    #(assoc % :permissions #{:eye-tracking "camera"}) [:permissions] :permissions-invalid
    #(assoc % :permissions [:eye-tracking]) [:permissions] :permissions-invalid
    #(assoc % :passthrough :blend) [:passthrough] :requirement-invalid
    #(assoc % :occlusion {:required? false}) [:occlusion] :requirement-invalid
    #(assoc % :reprojection {:mode :motion-stable :level 2}) [:reprojection] :requirement-invalid
    #(assoc % :reprojection {:mode :blend :required? false}) [:reprojection] :requirement-invalid
    #(assoc % :clarity {:priority :left}) [:clarity :priority] :priority-invalid
    #(assoc % :clarity :gaze) [:clarity] :map-required
    #(assoc % :clarity {:priority :gaze :eye :left}) [:clarity :eye] :unknown-field
    #(assoc % :layers {}) [:layers] :vector-required
    #(assoc % :layers [{:panel :console :prefer :dome :order 2}])
    [:layers 0 :prefer] :prefer-invalid
    #(assoc % :layers [{:panel :console :prefer :quad :order 2}
                       {:panel :hud :prefer :quad :order 2}]) [:layers] :layer-order-not-total
    #(assoc % :layers [{:panel :console :prefer :quad :order 2 :layer 1}])
    [:layers 0 :layer] :unknown-field
    #(assoc % :layers [{:panel :console :prefer :quad :order 2.5}])
    [:layers 0 :order] :order-invalid
    #(assoc % :layers [{:prefer :quad :order 2}]) [:layers 0 :panel] :field-required
    #(assoc-in % [:clocks :predicted-display-us] -1) [:clocks :predicted-display-us]
    :display-time-required
    #(assoc-in % [:clocks :max-age-us] -5) [:clocks :max-age-us] :nonnegative-integer-required
    #(assoc-in % [:clocks :clock/tracking :hz] 0) [:clocks :clock/tracking :hz] :hz-required
    #(assoc-in % [:clocks :clock/tracking :offset] 1) [:clocks :clock/tracking :offset]
    :unknown-field
    #(assoc-in % [:clocks :clock/eye] 5) [:clocks :clock/eye] :map-required
    #(assoc % :clocks []) [:clocks] :map-required
    #(assoc % :calibration {:from :stage :to :local}) [:calibration :pose] :field-required
    #(assoc % :calibration {:from :stage :to :mars :pose {:position [0 0 0]
                                                          :orientation head}
                            :space-generation 1}) [:calibration :to] :space-invalid
    #(assoc % :calibration {:from :stage :to :local :pose {:position [0 0 0]
                                                           :orientation head}
                            :space-generation 1 :tilt 2}) [:calibration :tilt] :unknown-field
    #(assoc % :calibration {:from :stage :to :local :pose {:position [0 0 0]
                                                           :orientation [3 0 0 0]}
                            :space-generation 1}) [:calibration :pose] :pose-invalid
    #(assoc % :calibration {:from :stage :to :local :pose {:position [0 0 0]
                                                           :orientation head}
                            :space-generation 1.5}) [:calibration :space-generation]
    :generation-required)
  (is (= :nonfinite
         (:reason (v/check (assoc-in headset [:views 0 :offset-m 2] (* 1.0E308 10.0))))))
  (is (= :unsafe-integer (:reason (v/check (assoc-in headset [:dpi] 9007199254740992)))))
  (is (= :map-required (:reason (v/check 7))))
  (is (= [:views 2] (:node-path (v/check (update headset :views conj "spectator")))))
  (is (profile/diagnostic? (v/check (update headset :views conj "spectator"))))
  (is (= [] (v/validate headset))))


;; -----------------------------------------------------------------------------
;; Requirements against terminal facts (v11:226)
;; -----------------------------------------------------------------------------


(def capable
  "A terminal that honors everything the headset observation requires."
  {:terminal :headset/a
   :tracking #{:head :hands :eyes}
   :permissions #{:eye-tracking}
   :spaces #{:local :stage :view}
   :passthrough? true
   :depth-occlusion? true
   :reprojection? true
   :stable-aa? true
   :foveation? true
   :max-layers 4})


(deftest required-passthrough-occlusion-reprojection-and-clarity-refuse-when-unavailable
  (is (= {:status :covered :terminal :headset/a} (v/cover headset capable)))
  (are [fact reason] (= reason (refusal-reason (v/cover headset (dissoc capable fact))))
    :passthrough? :passthrough-unavailable
    :depth-occlusion? :occlusion-unavailable
    :reprojection? :reprojection-unavailable
    :stable-aa? :aa-unavailable
    :foveation? :clarity-unavailable)
  (is (= :clarity-unavailable
         (refusal-reason (v/cover headset (update capable :tracking disj :eyes))))
      "gaze-prioritized clarity needs eye tracking")
  (is (= :covered (:status (v/cover (assoc headset :clarity {:priority :center})
                                    (update capable :tracking disj :eyes))))
      "centered clarity does not")
  (is (= :covered (:status (v/cover (assoc headset :clarity {:priority :fixed})
                                    (dissoc capable :foveation?))))
      "a fixed priority asks no foveation")
  (is (= :passthrough-unavailable
         (refusal-reason (v/cover
                           (assoc headset :passthrough {:mode :requested :required? true})
                           (dissoc capable :passthrough?))))
      "a mode stated as a map can be required too")
  (is (= :space-unsupported
         (refusal-reason (v/cover headset (assoc capable :spaces #{:local :view}))))
      "a terminal may lack a reference space")
  (is (contains? (reasons (v/cover headset (dissoc capable :tracking))) :tracking-unavailable))
  (is (contains? (reasons (v/cover headset (update capable :tracking disj :head)))
                 :tracking-unavailable)
      "a hand-tracking source does not stand in for the head")
  (is (= :permission-denied
         (refusal-reason (v/cover (assoc headset :permissions #{:eye-tracking})
                                  (update capable :permissions disj :eye-tracking))))))


(deftest a-refused-observation-preserves-every-refusal
  (let [refused (v/cover headset {})]
    (is (= :refused (:status refused)))
    (is (= :sink-coverage (:stage refused)))
    (is (= :refuse-observation (:effect refused)))
    (is (= #{:passthrough-unavailable :occlusion-unavailable :reprojection-unavailable
             :aa-unavailable :clarity-unavailable :tracking-unavailable}
           (reasons refused))
        "unstated spaces restrict nothing; every other requirement refuses")
    (is (= (:reason (:diagnostic refused))
           (:reason (first (:diagnostics refused)))))))


(deftest preferences-fall-back-and-are-recorded-as-downgrades
  (let [preferred (assoc headset
                         :passthrough {:mode :requested :required? false}
                         :occlusion {:mode :real-depth :required? false}
                         :reprojection {:mode :motion-stable :required? false}
                         :aa {:mode :stable-edges :required? false}
                         :clarity {:priority :gaze :required? false}
                         :permissions #{})
        covered (v/cover preferred (dissoc capable :passthrough? :depth-occlusion?
                                           :reprojection? :stable-aa? :foveation?))]
    (is (= :covered (:status covered)))
    (is (= [:passthrough :occlusion :reprojection :aa :clarity] (:downgrade covered))))
  (is (= {:status :covered :terminal :headset/a}
         (v/cover (assoc headset :passthrough :none :occlusion :none :reprojection :none
                         :aa :none :clarity {:priority :fixed})
                  (-> capable
                      (dissoc :passthrough? :depth-occlusion? :reprojection? :stable-aa?
                              :foveation?)
                      (update :tracking disj :eyes))))
      "requirements switched off ask nothing of the terminal")
  (is (nil? (:downgrade (v/cover headset capable)))
      "a covered requirement is not a downgrade"))


(deftest a-fixed-head-needs-no-tracking
  (is (= :covered
         (:status (v/cover (assoc headset :head {:position [0 0 0] :orientation head}
                                  :clarity {:priority :center})
                           (dissoc capable :tracking))))
      "a desktop terminal with a fixed head is covered without tracking"))


(deftest a-layer-count-beyond-the-terminal-refuses
  (is (= :layer-budget-exceeded (refusal-reason (v/cover headset (assoc capable :max-layers 0)))))
  (is (= {:requested 1 :capacity 0}
         (:evidence (:diagnostic (v/cover headset (assoc capable :max-layers 0))))))
  (is (= :covered (:status (v/cover headset (assoc capable :max-layers 1))))
      "one layer is within a budget of one")
  (is (= :covered (:status (v/cover (dissoc headset :layers)
                                    (assoc capable :max-layers 0))))
      "no layers ask for none"))


(deftest every-observation-diagnostic-carries-stage-source-node-path-requirement-reason-and-evidence
  (doseq [diagnostic (concat (v/validate (assoc headset :space :mars :extra 1))
                             (:diagnostics (v/cover headset {})))]
    (is (profile/diagnostic? diagnostic))
    (is (= :headset/a (:source diagnostic)))
    (is (contains? #{:structural :sink-coverage} (:stage diagnostic)))
    (is (vector? (:node-path diagnostic)))
    (is (keyword? (:requirement diagnostic)))
    (is (keyword? (:reason diagnostic)))
    (is (map? (:evidence diagnostic)))
    (is (= 7 (count diagnostic)))))


;; -----------------------------------------------------------------------------
;; u64 pairs (v11:453)
;; -----------------------------------------------------------------------------


(deftest u64-pairs-are-compared-added-and-subtracted-without-a-host-float
  (is (= [2013000 0] (v/u64 2013000)))
  (is (= [0 1] (v/u64 4294967296)))
  (is (= [4294967295 2097151] (v/u64 9007199254740991)))
  (is (= [2013000 0] (v/u64 [2013000 0])))
  (is (= 9007199254740991 (v/u64-value (v/u64 9007199254740991)))
      "the safe magnitude is exact on every host")
  (is (nil? (v/u64-value [0 2097152]))
      "beyond it a pair is never flattened through a host float")
  (is (= 1 (v/u64-compare [4294967295 7] [0 7])) "the low half breaks an equal high")
  (is (= -1 (v/u64-compare [0 7] [4294967295 7])))
  (is (= 1 (v/u64-compare [0 8] [4294967295 7])) "the high half is compared first")
  (is (= -1 (v/u64-compare [4294967295 7] [0 8])))
  (is (= [0 1] (v/u64-add [4294967295 0] [1 0])) "carry")
  (is (= [4294967295 0] (v/u64-sub [0 1] [1 0])) "borrow")
  (is (= [2013000 0] (v/u64-add (v/u64 2010000) (v/u64 3000)))
      "sample time plus the prediction span is the display time")
  (is (= [3000 0] (v/u64-sub (v/u64 2013000) (v/u64 2010000)))
      "the prediction span is the difference")
  (is (= :u64-overflow
         (w/refusal-reason (ft/refusal-of #(v/u64-add [4294967295 4294967295]
                                                      [0 1])))))
  (is (= :u64-underflow
         (w/refusal-reason (ft/refusal-of #(v/u64-sub [0 0] [0 1])))))
  (is (= :unsafe-integer (w/refusal-reason (ft/refusal-of #(v/u64 -1)))))
  (is (= :unsafe-integer
         (w/refusal-reason (ft/refusal-of #(v/u64 9007199254740992)))))
  (is (= :nonfinite
         (w/refusal-reason (ft/refusal-of #(v/u64 (* 1.0E308 10.0))))))
  (is (= :u64-pair-required (w/refusal-reason (ft/refusal-of #(v/u64 [0 4294967296])))))
  (is (= :u64-pair-required (w/refusal-reason (ft/refusal-of #(v/u64 [0])))))
  (is (= :u64-pair-required (w/refusal-reason (ft/refusal-of #(v/u64 [-1 0])))))
  (is (= [1 0] (v/u64 1.0)) "an integral float is an integer on every host"))


;; -----------------------------------------------------------------------------
;; Poses (v11:226)
;; -----------------------------------------------------------------------------


(deftest poses-compose-on-column-vectors
  (let [yaw (v/quat-axis-angle [0 0 1] (/ m/PI 2))
        parent {:position [1 2 3] :orientation yaw}
        local {:position [1 0 0] :orientation (v/quat-axis-angle [0 0 1] 0.5)}]
    (is (close? [0 0 1] (v/quat-rotate head [0 0 1])))
    (is (close? [0 1 0] (v/quat-rotate yaw [1 0 0])))
    (is (close? [-1 0 0] (v/quat-rotate (v/quat-mul yaw yaw) [1 0 0]))
        "a quarter turn twice is a half turn")
    (is (close? [1 3 3] (:position (v/compose parent local))))
    (is (close? (v/quat->mat4 (v/quat-mul (:orientation parent) (:orientation local)))
                (v/quat->mat4 (:orientation (v/compose parent local))))
        "the local rotation is applied first, in the parent's frame")
    (is (close? {:position [1.032 2.0 3.0] :orientation head}
                (v/compose {:position [1 2 3] :orientation head}
                           {:position [0.032 0 0] :orientation head})))
    (is (close? (v/pose-matrix parent) (m/mat4-mul (v/pose-matrix parent)
                                                   (v/quat->mat4 head))))
    (is (close? [0 0 0 1] (v/mat4->quat (v/quat->mat4 head))))
    (doseq [q [[0 0 0.7071067811865476 0.7071067811865476]
               [0.5 -0.5 0.5 0.5] [0 0.6 0 0.8] [0.1 0.2 0.3 0.9273618495495703]
               [0 0 1 0] [0 1 0 0] [1 0 0 0]]]
      (is (close? q (v/mat4->quat (v/quat->mat4 q)))
          (str q " round-trips through its matrix")))))


(deftest a-pose-is-a-unit-quaternion-within-tolerance
  (is (v/pose? {:position [0 0 0] :orientation head}))
  (is (v/pose? {:position [1.5 -2 3] :orientation [0 0 0.99995 0.0099999]}))
  (is (not (v/pose? {:position [0 0 0] :orientation [2 0 0 0]})))
  (is (not (v/pose? {:position [0 0 0] :orientation [0 0 1 0.02]})))
  (is (not (v/pose? {:position [0 0] :orientation head})))
  (is (not (v/pose? {:position [0 0 (* 1.0E308 10.0)] :orientation head}))))


;; -----------------------------------------------------------------------------
;; Tracking (v11:226)
;; -----------------------------------------------------------------------------


(deftest the-latest-valid-sample-at-or-before-the-display-time-is-latched
  (let [latched (v/select-sample ring headset 2013000)]
    (is (= :tracked (:status latched)))
    (is (= 2010000 (:sample-us (:sample latched))))
    (is (= 3000 (:age-us latched))))
  (let [early (v/select-sample ring headset 2013000 {:latch-us 2005000})]
    (is (= :tracked (:status early)))
    (is (= 2000000 (:sample-us (:sample early))))
    (is (= 13000 (:age-us early)) "age is measured to the display time"))
  (is (= 2025000 (:sample-us (:sample (v/select-sample ring headset 2030000))))
      "a later display time latches the later sample")
  (is (= 2010000 (:sample-us (:sample (v/select-sample (vec (reverse ring)) headset
                                                       2013000))))
      "ring order is not sample order")
  (is (= :missing (:status (v/select-sample [] headset 2013000))))
  (is (= :missing (:status (v/select-sample ring headset 1999000)))
      "a sample after the display time is late, never latched")
  (is (= :missing (:status (v/select-sample (mapv #(assoc % :viewer :headset/b) ring)
                                            headset 2013000)))
      "another viewer's ring")
  (is (= :missing (:status (v/select-sample (mapv #(assoc % :space :local) ring)
                                            headset 2013000)))
      "another reference space"))


(deftest tracking-loss-and-a-stale-pose-are-refused-never-held
  (let [lost (assoc-in (vec ring) [1 :valid?] false)]
    (is (= :lost (:status (v/select-sample lost headset 2013000)))
        "an invalid pose at the latch is loss; the older valid one is not held")
    (is (= :lost (:status (v/select-sample (conj (vec lost)
                                                 (sample 2012000 [0 0 0] :valid? false))
                                           headset 2013000)))
        "the latest sample, invalid, is the one latched"))
  (is (= :stale (:status (v/select-sample (take 1 ring) headset 2200000)))
      "older than 100 ms is stale")
  (is (= 200000 (:age-us (v/select-sample (take 1 ring) headset 2200000))))
  (is (= :tracked (:status (v/select-sample (take 1 ring)
                                            (update-in headset [:clocks] assoc :max-age-us 250000)
                                            2200000)))
      "the observation may widen the age"))


(deftest the-pose-is-predicted-to-the-display-time-by-its-own-velocity
  (let [moving (second ring)
        held (first ring)]
    (is (close? {:position [1.6 1.7 0.103] :orientation head} (v/predict moving 2013000))
        "one metre per second over three milliseconds")
    (is (= (:pose held) (v/predict held 2013000)) "a sample without velocity holds")
    (is (= (:pose held) (v/predict held 1900000)) "and is never extrapolated backwards")
    (is (close? {:position [1.6 1.7 0.11] :orientation head} (v/predict moving 2020000))
        "ten milliseconds at one metre per second is a centimetre")
    (is (close? {:position [1.6 1.7 1.1] :orientation head} (v/predict moving 3010000))
        "a second at one metre per second is a metre")
    (is (= (:pose moving) (v/predict moving 2010000)) "at its own sample time it holds")
    (let [turned (v/predict (sample 2000000 [0 0 0] :angular-velocity [0 0 1.0]) 2500000)]
      (is (close? [0 0 (m/msin 0.25) (m/mcos 0.25)] (:orientation turned))
          "half a second at one radian per second turns half a radian")
      (is (close? [0 0 0] (:position turned))))))


;; -----------------------------------------------------------------------------
;; The effective view (v11:226, dao.nao.wgpu.md:339-351)
;; -----------------------------------------------------------------------------


(deftest the-effective-view-composes-head-and-eye-offsets-at-the-display-time
  (let [effective (v/effective-view headset (hangar-world) ring 2013000)
        [left right] (:views effective)]
    (is (nil? (:status effective)))
    (is (= {:viewer :headset/a :world :root/hangar :camera :lens :space :stage
            :space-generation 3 :tracking :tracked :extent [2160 2160]}
           (select-keys effective [:viewer :world :camera :space :space-generation
                                   :tracking :extent])))
    (is (close? [1.6 1.7 0.103] (:position (:pose effective))))
    (is (close? head (:orientation (:pose effective))))
    (is (= [[2010000 0] [2013000 0] [3000 0]]
           [(:sample-us effective) (:predicted-us effective) (:prediction-us effective)])
        "sample time, display time and the prediction span are u64 pairs")
    (is (close? [1.568 1.7 0.103] (:position (:pose left))))
    (is (close? [1.632 1.7 0.103] (:position (:pose right))))
    (is (= [-0.032 0 0] (:offset-m left)))
    (is (= [0.032 0 0] (:offset-m right)))
    (is (close? head (:orientation (:pose left))))
    (doseq [eye [left right]]
      (is (close? (m/identity-mat4)
                  (m/mat4-mul (v/pose-matrix (:pose eye)) (:matrix eye)))
          "the view matrix is the inverse of the eye pose"))
    (is (close? {:near 0.05 :far 500 :top top-at-near :bottom (- top-at-near)
                 :left (- top-at-near) :right top-at-near}
                (:frustum left)))
    (is (close? (:projection left) (:projection right)))
    (is (close? [0 1 0] (clip (:projection left) [0 top-at-near -0.05]))
        "the camera's vertical field of view meets the frustum's top")
    (is (close? [0 0 -1] (:direction (v/view-ray left 0 0))))
    (is (= [{:panel :console :prefer :cylinder :order 2 :submission-index 0}]
           (:layers effective)))
    (is (w/content-address? (v/address effective)))
    (is (= (v/address effective)
           (v/address (v/effective-view headset (hangar-world) ring 2013000)))
        "one observation, one ring and one display time pin one effective view")
    (is (not= (v/address effective)
              (v/address (v/effective-view headset (hangar-world) ring 2014000)))
        "another display time pins another")))


(deftest an-observation-maps-a-stage-tracked-head-into-local-space
  (let [calibrated (assoc headset
                          :calibration {:from :stage :to :local
                                        :pose {:position [10 0 0] :orientation head}
                                        :space-generation 3})
        effective (v/effective-view calibrated (hangar-world) ring 2013000)]
    (is (close? [11.6 1.7 0.103] (:position (:pose effective))))
    (is (= 3 (:space-generation effective)))
    (is (= :tracked (:tracking effective)))
    (is (close? [11.568 1.7 0.103]
                (:position (:pose (first (:views effective))))))))


(deftest a-fixed-head-and-an-additional-observer-need-no-tracking
  (let [fixed (v/effective-view (assoc headset
                                       :head {:position [0 0 5] :orientation head}
                                       :views [{:id :centre :offset-m [0 0 0]}
                                               {:id :spectator
                                                :pose {:position [4 3 2] :orientation head}}])
                                (hangar-world) [] 2013000)
        [centre spectator] (:views fixed)]
    (is (= :fixed (:tracking fixed)))
    (is (= [[2013000 0] [2013000 0] [0 0]]
           [(:sample-us fixed) (:predicted-us fixed) (:prediction-us fixed)]))
    (is (nil? (:space-generation fixed)) "no recenter generation without tracking")
    (is (close? [0 0 5] (:position (:pose centre))))
    (is (close? [4 3 2] (:position (:pose spectator))))
    (is (= :centre (:id centre)))
    (is (= :spectator (:id spectator)))))


(deftest an-asymmetric-frustum-is-taken-as-stated-and-a-named-one-stays-unresolved
  (let [off-axis {:near 1 :far 10 :left -1 :right 2 :bottom -0.5 :top 1.5}
        [wide named]
        (:views (v/effective-view (assoc headset :views
                                         [{:id :wide :offset-m [0 0 0] :frustum off-axis}
                                          {:id :named :offset-m [0 0 0]
                                           :frustum :lens/right}])
                                  (hangar-world) ring 2013000))]
    (is (= off-axis (:frustum wide)))
    (is (close? [1 1 0] (clip (:projection wide) [2 1.5 -1])))
    (is (close? [-1 -1 0] (clip (:projection wide) [-1 -0.5 -1])))
    (is (close? [1 1 1] (clip (:projection wide) [20 15 -10]))
        "the frustum's far corner maps to its own NDC corner")
    (is (close? [0 0 1] (clip (:projection wide) [5 5 -10]))
        "its off-axis centre maps to the NDC origin")
    (is (= :lens/right (:frustum named)))
    (is (nil? (:projection named))
        "a frustum named by address resolves before use, never by guess"))
  (let [ortho (v/effective-view (update headset :views conj {:id :map :offset-m [0 0 0]})
                                (update-in (hangar-world) [:nodes :lens]
                                           assoc :projection :orthographic :extent [8 4])
                                [(sample 2013000 [1 2 3])] 2013000)
        map-eye (nth (:views ortho) 2)]
    (is (close? {:near 0.05 :far 500 :left -4 :right 4 :bottom -2 :top 2}
                (:frustum map-eye)))
    (is (close? [1 -1 0] (clip (:projection map-eye) [4 -2 -0.05])))
    (is (close? [-1 1 1] (clip (:projection map-eye) [-4 2 -500])))))


(deftest a-missing-lost-or-stale-head-refuses-the-display-tick
  (are [samples display-us reason] (= reason
                                      (refusal-reason (v/effective-view headset (hangar-world)
                                                                        samples display-us)))
    [] 2013000 :tracking-missing
    (mapv #(assoc % :valid? false) ring) 2013000 :tracking-lost
    (take 1 ring) 2200000 :tracking-stale)
  (let [refused (v/effective-view headset (hangar-world) [] 2013000)]
    (is (= :refused (:status refused)))
    (is (= :tracking (:stage refused)))
    (is (= :refuse-display-tick (:effect refused)))
    (is (= [:head] (:node-path (:diagnostic refused))))
    (is (= :headset/a (:source (:diagnostic refused)))))
  (is (nil? (:status (v/effective-view headset (hangar-world) (take 1 ring) 2013000)))
      "the same sample thirteen milliseconds on is not stale")
  (is (= :tracking (:stage (v/effective-view headset (hangar-world) [] 2013000)))
      "a tracking refusal is its own stage, never a semantic defect"))


(deftest an-observation-that-fails-its-shape-or-lacks-its-camera-is-refused
  (let [shape (v/effective-view (assoc headset :space :mars) (hangar-world) ring 2013000)
        camera (v/effective-view headset (update (hangar-world) :nodes dissoc :lens)
                                 ring 2013000)]
    (is (= :refused (:status shape)))
    (is (= [:space] (:node-path (:diagnostic shape))))
    (is (= :refused (:status camera)))
    (is (= :camera-unresolved (refusal-reason camera)))
    (is (= :root/hangar (:source (:diagnostic camera))))
    (is (profile/diagnostic? (v/check 7)))
    (is (nil? (:views (v/effective-view 7 (hangar-world) ring 2013000))))))


(deftest a-recenter-invalidates-old-mappings
  (let [before (v/effective-view headset (hangar-world) ring 2013000)
        after (v/effective-view headset (hangar-world)
                                (mapv #(assoc % :space-generation 4) ring) 2014000)]
    (is (= 3 (:space-generation before)))
    (is (= 4 (:space-generation after)))
    (is (v/mapping-valid? before before))
    (is (not (v/mapping-valid? before after)) "the generation changed")
    (is (not (v/mapping-valid? before (assoc before :viewer :headset/b))))
    (is (not (v/mapping-valid? before (assoc before :space :local))))
    (is (= :tracking-missing
           (refusal-reason (v/effective-view
                             (assoc headset :calibration {:from :stage :to :local
                                                          :pose {:position [0 0 0]
                                                                 :orientation head}
                                                          :space-generation 4})
                             (hangar-world) ring 2013000)))
        "a calibration of another generation maps no sample of this one")))


(deftest a-late-pose-needs-a-new-attempt
  (let [latched (v/select-sample ring headset 2013000 {:latch-us 2011000})]
    (is (= 2010000 (:sample-us (:sample latched))))
    (is (not (v/late-sample? (:sample latched) 2011000)))
    (is (v/late-sample? (nth ring 2) 2011000))
    (is (= 2010000 (:sample-us (:sample latched)))
        "a sample after the latch never amends the frozen selection")))


(deftest layers-submit-in-order-and-hit-test-in-descending-order
  (let [layers (assoc headset :layers
                      [{:panel :b :prefer :quad :order 5}
                       {:panel :a :prefer :quad :order 1}
                       {:panel :c :prefer :cylinder :order 5}])
        submission (v/layer-submission layers)]
    (is (= [:a :b :c] (mapv :panel submission)))
    (is (= [0 1 2] (mapv :submission-index submission)))
    (is (= [:c :b :a] (mapv :panel (v/layer-strata layers)))
        "descending order, then descending submission index")
    (is (= [] (v/layer-strata (dissoc headset :layers))))))


(deftest the-eye-ray-looks-through-the-frustum
  (let [[eye] (:views (v/effective-view
                        (update headset :views assoc-in [0 :offset-m] [0 0 0])
                        (hangar-world) [(sample 2013000 [1 2 3])] 2013000))
        corner (/ 1.0 (m/msqrt (+ 1.0 (* 2.0 tan-36 tan-36))))]
    (is (close? {:origin [1 2 3] :direction [0 0 -1]} (v/view-ray eye 0 0)))
    (is (close? [(* tan-36 corner) (* tan-36 corner) (- corner)]
                (:direction (v/view-ray eye 1 1))))
    (is (close? [(- (* tan-36 corner)) (- (* tan-36 corner)) (- corner)]
                (:direction (v/view-ray eye -1 -1))))))
