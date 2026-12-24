(ns dao.postgraphics.canvas-multiview-test
  (:require [clojure.test :refer [deftest is]]
            [dao.postgraphics.canvas :as canvas]
            [dao.postgraphics.math :as m]))


(def stereo
  {:surface/kind :xr-stereo :viewport-size [100 80]
   :xr/multiview? true :xr/capabilities {:multiview? true}})


(defn- view
  [index x offset]
  {:view-index index :position [x 0 0]
   :view-matrix (assoc (m/identity-mat4) 12 (- x))
   :projection-matrix [1 0 0 0, 0 1 0 0, offset 0 -1 -1, 0 0 -1 0]})


(def begin
  {:op/kind :xr/multiview-begin
   :xr/eyes {:left (view 0 -0.03 0.2) :right (view 1 0.03 -0.3)}})


(def end {:op/kind :xr/multiview-end})


(defn- refusal
  [frame opts]
  (try (canvas/project frame opts) nil
       (catch #?(:clj Exception :cljs :default :cljd Object) e
         [(ex-data e) (ex-message e)])))


(deftest multiview-requires-opt-in-and-capability-before-projection
  (is (= [begin end] (canvas/validate-frame! [begin end] stereo)))
  (doseq [opts [(assoc stereo :xr/multiview? false)
                (assoc-in stereo [:xr/capabilities :multiview?] false)]]
    (is (= {:dao.postgraphics/reason :wgpu/unsupported :event :wgpu/unsupported :code -8}
           (first (refusal [begin end] opts))))))


(deftest multiview-scope-grammar
  (let [eye {:op/kind :xr/eye-begin :xr/eye :left}
        close {:op/kind :xr/eye-end}
        target {:op/kind :target/push}]
    (doseq [[frame message]
            [[[begin] "Unclosed XR eye scope"]
             [[end] "XR scope end does not match begin"]
             [[begin close] "XR scope end does not match begin"]
             [[begin eye close end] "Nested XR eye scope"]
             [[begin end begin end] "Duplicate or mixed XR view scopes"]
             [[eye close begin end] "Duplicate or mixed XR view scopes"]
             [[begin end eye close] "Duplicate or mixed XR view scopes"]
             [[target begin end] "XR eye scope cannot open inside an offscreen target"]
             [[begin target end] "Multiview uses the stereo target and bracket cameras"]
             [[begin {:op/kind :camera3d/set-v5} end] "Multiview uses the stereo target and bracket cameras"]
             [[begin {:op/kind :transform/push} end] "XR eye scope has unbalanced transform or clip stack"]]]
      (is (= [{:dao.postgraphics/reason :validation-failure} (str "[validation-failure] " message)]
             (refusal frame stereo)) (pr-str frame)))))


(deftest multiview-eye-descriptors
  (doseq [bad [(update begin :xr/eyes dissoc :right)
               (assoc begin :xr/eye :left)
               (assoc begin :xr/view-index 0)
               (assoc begin :target/id :other)
               (assoc-in begin [:xr/eyes :right :position] [0 0])
               (assoc-in begin [:xr/eyes :left :view-index] 1)
               (assoc-in begin [:xr/eyes :right :view-index] 0)
               (assoc-in begin [:xr/eyes :right :projection-matrix] [1])]]
    (is (= :validation-failure (:dao.postgraphics/reason (first (refusal [bad end] stereo)))) (pr-str bad))))


(deftest multiview-clip-transforms-match-dual-pass
  (let [scene [{:op/kind :transform/push :translate [1 2 -3]}
               {:op/kind :draw3d/lines :vertices [[0 0 0] [0 1 0]] :color [1 1 1 1]}
               {:op/kind :transform/pop}]
        single (fn [eye]
                 (let [{:keys [view-matrix projection-matrix]} (get-in begin [:xr/eyes eye])]
                   (concat [{:op/kind :xr/eye-begin :xr/eye eye}
                            {:op/kind :camera3d/set-v5 :camera3d/view-matrix view-matrix
                             :camera3d/projection-matrix projection-matrix}]
                           scene [{:op/kind :xr/eye-end}])))
        dual (:passes (canvas/project (vec (mapcat single [:left :right])) stereo))
        passes (:passes (canvas/project (conj (into [begin] scene) end) stereo))
        pass (first passes)
        draw (first (:draws pass))]
    (is (= [:left :right] (mapv :xr/eye dual)))
    (is (= 1 (count passes)))
    (is (= (:xr/eyes begin) (:xr/multiview-eyes pass)))
    (is (nil? (:camera draw)))
    (is (= (:model-m draw) (:mvp draw)))
    (doseq [p dual]
      (let [{:keys [projection-matrix view-matrix]} (get-in pass [:xr/multiview-eyes (:xr/eye p)])]
        (is (= (get-in p [:draws 0 :mvp])
               (m/mat4-mul (m/mat4-mul projection-matrix view-matrix) (:mvp draw))))))))


(deftest unresolved-persistent-target-cannot-feed-image-or-mesh
  (let [opts {:viewport-size [8 8] :supports-image? true
              :persistent-targets {:scene {:initialized? true :width 8 :height 8 :sample-count 1}}}]
    (doseq [frame [[{:op/kind :draw/image :image/source :scene :rect [0 0 8 8]}]
                   [{:op/kind :camera3d/set :camera3d/projection :perspective
                     :camera3d/fov 45.0 :camera3d/near 0.1 :camera3d/far 10.0}
                    {:op/kind :draw3d/mesh :vertices [[0 0 0] [1 0 0] [0 1 0]]
                     :indices [[0 1 2]] :fill [1 1 1 1] :uvs [[0 0] [1 0] [0 1]]
                     :texture/source :scene}]]]
      (is (seq (:passes (canvas/project frame opts))))
      (is (= [{:dao.postgraphics/reason :validation-failure} "[validation-failure] Cannot sample an unresolved multisampled target"]
             (refusal frame (assoc-in opts [:persistent-targets :scene :sample-count] 4)))))))
