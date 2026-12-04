(ns dao.postgraphics.lowering-ordered-segments-test
  (:require [clojure.test :refer [deftest is]]
            [dao.postgraphics.lowering :as l]
            [dao.postgraphics.math :as m]))


(def opts
  {:viewport-width 200 :viewport-height 100
   :supports-render-targets? true :supports-image? true})


(def paint {:op/kind :draw/fill-rect :rect [0 0 10 10] :color [1 0 0 1]})


(def camera
  {:op/kind :camera3d/set :camera3d/projection :perspective
   :camera3d/fov 45 :camera3d/near 0.1 :camera3d/far 100})


(defn target
  [id w h]
  {:op/kind :target/push :target/id id
   :target/width w :target/height h})


(defn image
  [id]
  {:op/kind :draw/image :image/source id :rect [0 0 10 10]})


(deftest ancestor-sampling-order
  (let [r (l/lower-frame [(target :A 80 40) paint (target :B 20 10)
                          (image :A) {:op/kind :target/pop} (image :B)
                          {:op/kind :target/pop}] opts)
        passes (:passes r)]
    (is (= 3 (count passes)))
    (is (= [:A :B :A] (mapv :target passes)))
    (is (= [:clear :clear :load] (mapv #(get-in % [:color :load]) passes)))
    (is (= [:clear :clear :load] (mapv #(get-in % [:depth :load]) passes)))
    (is (every? #(= :store (get-in % [:color :store])) passes))
    (is (= [[1] [3] [5]] (mapv #(mapv :op-index (:draws %)) passes)))
    (is (= [80 20 80] (mapv #(get-in % [:draws 0 :viewport :width]) passes)))))


(deftest clear-and-camera-boundaries
  (let [p (:passes (l/lower-frame [paint {:op/kind :frame/clear :color [0 1 0 1]}
                                   paint camera paint] opts))]
    (is (= 3 (count p)))
    (is (= [:clear :clear :load] (mapv #(get-in % [:color :load]) p)))
    (is (= [:clear :clear :clear] (mapv #(get-in % [:depth :load]) p)))
    (is (= [[0] [2] [4]] (mapv #(mapv :op-index (:draws %)) p)))
    (is (= [0 1 0 1] (get-in p [1 :color :clear-value])))))


(deftest target-relative-state-and-clipped-geometry
  (let [r (l/lower-frame [camera {:op/kind :clip/push-rect :rect [0 0 5 5]}
                          (target :A 80 40)
                          {:op/kind :meta/region :rect [10 10 2 2] :op/meta {:interaction/path [:a]}}
                          {:op/kind :draw/text :text "x" :position [0 2]}
                          {:op/kind :clip/pop} {:op/kind :target/pop}] opts)
        d (first (mapcat :draws (:passes r)))
        [_ _ w h] (get-in r [:geometry-report 0 :screen-rect])]
    (is (= 38.0 (:screen-y d)))
    (is (= [[0.0 35.0 5 5]] (:clips d)))
    (is (zero? (* w h)))))


(deftest realized-cache
  (let [resource {:resource/kind :image :width 1 :height 1}]
    (is (= resource (get-in (l/lower-frame [(image "asset")] (assoc opts :resource-cache {"asset" resource}))
                            [:passes 0 :draws 0 :op :resource])))
    (is (thrown? #?(:clj Exception :cljs js/Error :cljd Object)
          (l/lower-frame [(image "missing")] opts)))))


(deftest camera-and-target-properties
  (let [mesh {:op/kind :draw3d/mesh :vertices [[0 0 0] [1 0 0] [0 1 0]]
              :indices [[0 1 2]] :fill [1 1 1 1]}
        r (l/lower-frame [(assoc (target :A 80 40) :target/clear [1 0 0 1]
                                 :target/mipmap true :target/format :rgba16f)
                          camera mesh {:op/kind :target/pop} mesh] opts)
        draws (vec (mapcat :draws (:passes r)))]
    (is (= (m/build-camera camera 80 40) (:mvp (first draws))))
    (is (= (m/build-camera camera 200 100) (:mvp (second draws))))
    (is (= {:id :A :width 80 :height 40 :format :rgba16f
            :clear [1 0 0 1] :mipmap true :sample-count 1} (get-in r [:target-registry :A])))
    (is (= [1 0 0 1] (get-in r [:passes 0 :color :clear-value])))
    (is (= :mesh-3d (get-in r [:passes 1 :rebind :pipeline])))))


(deftest empty-depth-clear-is-not-lost-on-target-transition
  (let [r (l/lower-frame [(target :A 80 40) paint camera
                          (target :B 20 10) paint {:op/kind :target/pop} paint
                          {:op/kind :target/pop}] opts)]
    (is (= [:A :A :B :A] (mapv :target (:passes r))))
    (is (= :clear (get-in r [:passes 1 :depth :load])))
    (is (= :load (get-in r [:passes 1 :color :load])))
    (is (empty? (get-in r [:passes 1 :draws])))))
