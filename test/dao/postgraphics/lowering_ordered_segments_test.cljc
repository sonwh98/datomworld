(ns dao.postgraphics.lowering-ordered-segments-test
  (:require [clojure.test :refer [deftest is]]
            [dao.postgraphics.canvas :as plan]
            [dao.postgraphics.math :as m]))


(def opts
  {:viewport-width 200 :viewport-height 100
   :supports-render-targets? true :supports-image? true})


(def paint {:op/kind :draw/fill-rect :rect [0 0 10 10] :color [1 0 0 1]})


(def camera
  {:op/kind :camera3d/set :camera3d/projection :perspective
   :camera3d/fov 45 :camera3d/near 0.1 :camera3d/far 100})


(defn image
  [id]
  {:op/kind :draw/image :image/source id :rect [0 0 10 10]})


(deftest clear-and-camera-boundaries
  (let [p (:passes (plan/project [paint {:op/kind :frame/clear :color [0 1 0 1]}
                                   paint camera paint] opts))]
    (is (= 3 (count p)))
    (is (= [:clear :clear :load] (mapv #(get-in % [:color :load]) p)))
    (is (= [:clear :clear :clear] (mapv #(get-in % [:depth :load]) p)))
    (is (= [[0] [2] [4]] (mapv #(mapv :op-index (:draws %)) p)))
    (is (= [0 1 0 1] (get-in p [1 :color :clear-value])))))


(deftest realized-cache
  (let [resource {:resource/kind :image :width 1 :height 1}]
    (is (= resource (get-in (plan/project [(image "asset")] (assoc opts :resource-cache {"asset" resource}))
                            [:passes 0 :draws 0 :op :resource])))
    (is (thrown? #?(:clj Exception :cljs js/Error :cljd Object)
          (plan/project [(image "missing")] opts)))))


(deftest empty-depth-clear-is-retained
  (let [passes (:passes (plan/project [paint camera] opts))]
    (is (= :clear (get-in passes [1 :depth :load])))
    (is (= :load (get-in passes [1 :color :load])))
    (is (empty? (:draws (second passes))))))
