(ns dao.postgraphics.web.feature-test
  (:require
    [cljs.test :refer-macros [async deftest is testing]]
    [dao.host.bytes :as bytes]
    [dao.postgraphics.canvas :as plan]
    [dao.postgraphics.math :as math]
    [dao.postgraphics.terminal :as terminal]
    [dao.postgraphics.web.xr :as xr]))


(defn- approx=
  [a b]
  (< (js/Math.abs (- (double a) (double b))) 1.0e-6))


(defn- approx-vec=
  [a b]
  (and (= (count a) (count b)) (every? true? (map approx= a b))))


(defn- lower-opts
  ([] (lower-opts 200 100))
  ([w h]
   {:viewport-width w,
    :viewport-height h,
    :supports-render-targets? true,
    :supports-image? true}))


(defn- rejection-data
  [f]
  (try
    (f)
    nil
    (catch js/Error e
      (or (ex-data e) {:message (.-message e)}))))


(deftest rects-are-lowered-into-browser-screen-space
  (let [lowered (plan/project [{:op/kind :draw/fill-rect,
                                     :rect [10 20 30 40],
                                     :color [1 0 0 1]}]
                                   (lower-opts))
        draw (first (get-in lowered [:passes 0 :draws]))]
    (is (= :draw-2d (:pipeline draw)))
    (is (vector? (:model-m draw)))
    (is (= 16 (count (:model-m draw))))))


(deftest clips-resolve-through-translate-only-ancestry
  (let [lowered
        (plan/project
          [{:op/kind :transform/push, :translate [5 10]}
           {:op/kind :clip/push-rect, :rect [10 20 30 40]}
           {:op/kind :draw/fill-rect, :rect [0 0 10 10], :color [1 1 1 1]}
           {:op/kind :clip/pop} {:op/kind :transform/pop}]
          (lower-opts))
        draw (first (get-in lowered [:passes 0 :draws]))]
    (is (= [[15 30 30 40]] (:clips draw)))))


(deftest text-anchor-is-transformed-but-glyphs-remain-screen-space
  (let [lowered (plan/project
                  [{:op/kind :transform/push, :translate [3 4], :scale [2 3]}
                   {:op/kind :draw/text,
                    :text "dao",
                    :position [5 6],
                    :font-size 12,
                    :align :start,
                    :color [0 0 0 1]} {:op/kind :transform/pop}]
                  (lower-opts))
        draw (first (get-in lowered [:passes 0 :draws]))]
    (is (= :text (:pipeline draw)))
    (is (approx= 13 (:screen-x draw)))
    (is (approx= 78 (:screen-y draw)))
    (is (= false (:glyphs-transformed? draw)))))


(deftest three-d-lowering-resolves-camera-and-model-like-flutter
  (let [frame [{:op/kind :camera3d/set,
                :camera3d/projection :perspective,
                :camera3d/fov 45.0,
                :camera3d/near 0.1,
                :camera3d/far 10.0,
                :camera3d/position [0.0 0.0 5.0],
                :camera3d/rotation [0.0 0.0 0.0]}
               {:op/kind :state/depth-test, :enabled true}
               {:op/kind :state/depth-write, :enabled true}
               {:op/kind :state/lighting-enable, :enabled true}
               {:op/kind :light/ambient, :color [0.1 0.2 0.3]}
               {:op/kind :transform/push, :translate [1.0 2.0 3.0]}
               {:op/kind :draw3d/mesh,
                :vertices [[0.0 0.0 0.0] [1.0 0.0 0.0] [0.0 1.0 0.0]],
                :indices [[0 1 2]],
                :normals [[0.0 0.0 1.0] [0.0 0.0 1.0] [0.0 0.0 1.0]],
                :fill [1.0 1.0 1.0 1.0]} {:op/kind :transform/pop}]
        lowered (plan/project frame
                                   {:viewport-width 100, :viewport-height 50})
        draw (first (get-in lowered [:passes 0 :draws]))]
    (is (= :clear (get-in lowered [:passes 0 :depth :load])))
    (is (= :mesh-3d (:pipeline draw)))
    (is (= true (:depth-test draw)))
    (is (= true (:depth-write draw)))
    (is (= {:enabled true,
            :lights [{:kind :ambient, :color [0.1 0.2 0.3]}],
            :camera-pos [0.0 0.0 5.0]}
           (:lighting-state draw)))
    (is (approx-vec= [1.0 0.0 0.0 0.0 0.0 1.0 0.0 0.0 0.0 0.0 1.0 0.0 1.0 2.0
                      3.0 1.0]
                     (:model-m draw)))
    (is (vector? (:mvp draw)))
    (is (= 16 (count (:mvp draw))))))


(deftest custom-view-matrix-drives-camera-position
  (let [view [1.0 0.0 0.0 0.0 0.0 1.0 0.0 0.0 0.0 0.0 1.0 0.0 -3.0 2.0 -5.0 1.0]
        lowered (plan/project
                  [{:op/kind :camera3d/set,
                    :camera3d/projection :perspective,
                    :camera3d/fov 45.0,
                    :camera3d/near 0.1,
                    :camera3d/far 10.0,
                    :camera3d/view-matrix view}
                   {:op/kind :state/lighting-enable, :enabled true}
                   {:op/kind :draw3d/mesh,
                    :vertices [[0.0 0.0 0.0] [1.0 0.0 0.0] [0.0 1.0 0.0]],
                    :indices [[0 1 2]],
                    :normals [[0.0 0.0 1.0] [0.0 0.0 1.0] [0.0 0.0 1.0]],
                    :fill [1.0 1.0 1.0 1.0]}]
                  {:viewport-width 100, :viewport-height 50})
        draw (first (get-in lowered [:passes 0 :draws]))]
    (is (= [3.0 -2.0 5.0] (get-in draw [:lighting-state :camera-pos])))))


(deftest unresolved-image-resources-are-unloadable
  (is (= :unloadable-image
         (try (plan/project [{:op/kind :draw/image,
                                   :image/source "asset/not-ready",
                                   :rect [0 0 10 10]}]
                                 {:viewport-width 100,
                                  :viewport-height 100,
                                  :supports-image? true})
              nil
              (catch js/Error e (terminal/rejection-reason e))))))



(deftest unsupported-textures-are-refused-before-paint
  (doseq [source [:compressed :external]]
    (let [error (rejection-data
                  #(plan/project [{:op/kind :draw/image :image/source source :rect [0 0 2 2]}]
                                 (lower-opts)))]
      (is (= :unloadable-image (:dao.postgraphics/reason error))))))
