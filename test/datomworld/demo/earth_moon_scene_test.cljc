(ns datomworld.demo.earth-moon-scene-test
  (:require
    [clojure.test :refer [deftest is testing]]
    [datomworld.demo.earth-moon-scene :as scene])
  #?(:cljd (:require ["dart:math" :as math])))


(def ^:private pi
  #?(:clj Math/PI
     :cljs js/Math.PI
     :cljd math/pi))


(defn- draw-meshes
  [frame]
  (filterv #(= :draw3d/mesh (:op/kind %)) frame))


(defn- camera-op
  [frame]
  (some #(when (= :camera3d/set (:op/kind %)) %) frame))


(defn- near?
  "Squared difference keeps this free of a host abs()."
  [expected actual]
  (< (* (- expected actual) (- expected actual)) 1e-18))


(deftest earth-moon-frame-is-common-postgraphics-data
  (testing "the demo emits one renderer-independent frame contract"
    (let [frame (scene/frame-from-seconds 1.25)
          meshes (draw-meshes frame)
          spheres (filterv #(= 2556 (count (:vertices %))) meshes)
          rings (filterv #(not= 2556 (count (:vertices %))) meshes)]
      (is (= [:frame/clear :camera3d/set :state/depth-test :state/depth-write
              :state/lighting-enable :light/ambient :light/directional
              :transform/push :draw3d/mesh :transform/pop
              :transform/push :draw3d/mesh :transform/pop
              :transform/push :draw3d/mesh :transform/pop]
             (mapv :op/kind frame)))
      (is (= 3 (count meshes)))
      (is (= 2 (count spheres)))
      (is (every? #(= 4900 (count (:indices %))) spheres))
      (is (= 1 (count rings)))
      (is (every? #(not (contains? % :texture/source)) meshes)))))


(deftest earth-moon-depth-order-is-data-driven
  (testing "the producer orders spheres from orbital state, rings last"
    (let [front-meshes (draw-meshes (scene/frame-from-seconds 1.0))
          behind-meshes (draw-meshes (scene/frame-from-seconds 5.0))
          ring-fill [0.85 0.78 0.62 1.0]]
      (is (= [[0.34 0.68 1.0 1.0] [0.72 0.72 0.68 1.0] ring-fill]
             (mapv :fill front-meshes)))
      (is (= [[0.72 0.72 0.68 1.0] [0.34 0.68 1.0 1.0] ring-fill]
             (mapv :fill behind-meshes))))))


(deftest earth-moon-textures-attach-when-provided
  (testing "textures map attaches :texture/source per mesh; absent without map"
    (let [earth-fill [0.34 0.68 1.0 1.0]
          moon-fill [0.72 0.72 0.68 1.0]
          earth-tex ::earth-stub
          moon-tex ::moon-stub
          ring-tex ::ring-stub
          meshes (draw-meshes (scene/frame-from-seconds 1.0
                                                        {:earth-tex earth-tex,
                                                         :moon-tex moon-tex,
                                                         :ring-tex ring-tex}))
          earth (some #(when (= earth-fill (:fill %)) %) meshes)
          moon (some #(when (= moon-fill (:fill %)) %) meshes)
          ring (some #(when (= ring-tex (:texture/source %)) %) meshes)]
      (is (= earth-tex (:texture/source earth)))
      (is (= moon-tex (:texture/source moon)))
      (is (some? ring))
      (is (= [1.0 1.0 1.0 1.0] (:fill ring)))
      (is (every? #(not (contains? % :texture/source))
                  (draw-meshes (scene/frame-from-seconds 1.0)))))))


(def ^:private base-distance-sq
  "Squared distance from the demo's base camera [0 2.8 11] to the world origin."
  (+ (* 2.8 2.8) (* 11.0 11.0)))


(deftest orbit-camera-turns-the-base-rig-about-the-origin
  (let [base (scene/frame-from-seconds 1.25)
        base-camera (camera-op base)
        frame-for (fn [orbit]
                    (scene/frame-from-seconds 1.25 {:camera/orbit orbit}))
        position-of (fn [orbit] (:camera3d/position (camera-op (frame-for orbit))))
        rotation-of (fn [orbit] (:camera3d/rotation (camera-op (frame-for orbit))))
        squared-distance (fn [[x y z]] (+ (* x x) (* y y) (* z z)))]
    (testing "without an orbit the frame is exactly the demo's base frame"
      (is (= base (scene/frame-from-seconds 1.25 {})))
      (is (= base (scene/frame-from-seconds 1.25 {:camera/orbit nil})))
      (is (= base (frame-for {:yaw 0.0 :pitch 0.0}))))
    (testing "an orbit changes the camera op and nothing else"
      (doseq [orbit [{:yaw 1.0 :pitch 0.0}
                     {:yaw 0.0 :pitch 0.5}
                     {:yaw -2.0 :pitch -0.75}]]
        (is (= (assoc base 1 ::camera) (assoc (frame-for orbit) 1 ::camera))
            (pr-str orbit))))
    (testing "a quarter-turn yaw moves the camera to +X, aimed as the base rig turned"
      (let [[x y z] (position-of {:yaw (/ pi 2) :pitch 0.0})
            [rx ry rz] (rotation-of {:yaw (/ pi 2) :pitch 0.0})]
        (is (near? 11.0 x))
        (is (near? 2.8 y))
        (is (near? 0.0 z))
        (is (near? -0.24 rx))
        (is (near? (/ pi 2) ry))
        (is (zero? rz) "no roll")))
    (testing "the camera stays at the base distance from the origin for every orbit"
      (is (near? base-distance-sq (squared-distance (:camera3d/position base-camera))))
      (doseq [orbit [{:yaw 1.0 :pitch 0.0}
                     {:yaw 0.0 :pitch 0.5}
                     {:yaw -2.0 :pitch -0.75}
                     {:yaw 3.0 :pitch scene/orbit-pitch-limit}]]
        (is (near? base-distance-sq (squared-distance (position-of orbit)))
            (pr-str orbit))))
    (testing "pitch is the camera's elevation, clamped to orbit-pitch-limit"
      (let [[_ high-y _ :as high] (position-of {:yaw 0.0 :pitch 9.0})
            [_ low-y _ :as low] (position-of {:yaw 0.0 :pitch -9.0})
            base-pitch (nth (:camera3d/rotation base-camera) 0)]
        (is (near? base-distance-sq (squared-distance high)) "clamped orbit stays on the sphere")
        (is (near? base-distance-sq (squared-distance low)) "clamped orbit stays on the sphere")
        (is (near? (- base-pitch scene/orbit-pitch-limit)
                   (nth (rotation-of {:yaw 0.0 :pitch 9.0}) 0)))
        (is (near? (+ base-pitch scene/orbit-pitch-limit)
                   (nth (rotation-of {:yaw 0.0 :pitch -9.0}) 0)))
        (is (> high-y low-y) "positive pitch raises the camera")))
    (testing "a yaw past half a turn comes back as the equivalent bounded angle"
      (is (near? (- 0.5 pi)
                 (nth (rotation-of {:yaw (+ (* 3 pi) 0.5) :pitch 0.0}) 1))))))


(deftest normalize-orbit-is-the-canonical-orbit
  (is (= {:yaw 0.0 :pitch 0.0} (scene/normalize-orbit nil)) "nil is the zero orbit")
  (is (= {:yaw 0.25 :pitch -0.5} (scene/normalize-orbit {:yaw 0.25 :pitch -0.5}))
      "an orbit already in range is returned unchanged")
  (is (= scene/orbit-pitch-limit (:pitch (scene/normalize-orbit {:yaw 1.0 :pitch 9.0}))))
  (is (= (- scene/orbit-pitch-limit) (:pitch (scene/normalize-orbit {:pitch -9.0}))))
  (doseq [yaw [pi (- pi) (* 40 pi) (+ (* 40 pi) 1.0) 100.0]]
    (let [wrapped (:yaw (scene/normalize-orbit {:yaw yaw :pitch 0.0}))]
      (is (and (<= (- pi) wrapped) (< wrapped pi)) (pr-str yaw "wraps into [-pi, pi)"))
      (is (= {:yaw wrapped :pitch 0.0} (scene/normalize-orbit {:yaw wrapped :pitch 0.0}))
          (pr-str yaw "wrapping is idempotent"))
      ;; A wrapped yaw is the same turn: it puts the camera in the same place.
      (let [[x y z] (:camera3d/position
                     (camera-op (scene/frame-from-seconds
                                 0.0 {:camera/orbit {:yaw yaw :pitch 0.0}})))
            [x' y' z'] (:camera3d/position
                        (camera-op (scene/frame-from-seconds
                                    0.0 {:camera/orbit {:yaw wrapped :pitch 0.0}})))]
        (is (near? x x'))
        (is (near? y y'))
        (is (near? z z'))))))
