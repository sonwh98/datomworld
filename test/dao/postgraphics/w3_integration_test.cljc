(ns dao.postgraphics.w3-integration-test
  (:require [clojure.test :refer [deftest is]]
            [dao.host.text :as text]
            [dao.postgraphics.font :as font]
            [dao.postgraphics.lowering :as lower]
            [dao.postgraphics.mock-wgpu :as mock]
            [dao.postgraphics.binary :as b]
            [dao.postgraphics.wgpu-renderer :as renderer]
            [dao.postgraphics.terminal :as terminal]
            [dao.postgraphics.wgpu-renderer-test :as rt]))


(def config (assoc rt/config :supports-image? true))


(def scene
  [{:op/kind :draw/fill-rect :rect [2 2 8 8]}
   {:op/kind :draw/stroke-rect :rect [12 2 8 8]}
   {:op/kind :draw/fill-circle :center [28 6] :radius 4}
   {:op/kind :draw/stroke-circle :center [40 6] :radius 4}
   {:op/kind :draw/path :segments [[:move-to 2 20] [:line-to 20 20]] :stroke [1 0 0 1]}
   {:op/kind :draw/text :text "DAO" :position [2 40] :font-size 20}
   {:op/kind :draw/image :rect [40 40 8 8] :image/source :image/placeholder}])


(defn encode
  [s frame]
  (renderer/encode-frame s (lower/lower-frame frame config) {:submission-id 0}))


(deftest all-2d-dispatch-and-cache-recovery
  (let [s (renderer/handle-event (renderer/initial-state config) (mock/ready (mock/initial-state)))
        [s fx] (encode s scene)
        run (fn [h fx] (reduce (fn [[h out] e] (let [[h events] (mock/handle-effect h e)] [h (into out events)])) [h []] fx))
        [h events] (run (mock/initial-state) fx)
        rs (:records (b/decode-commands (:cmd-bytes (last fx))))
        [s h repeats] (reduce (fn [[s h out] _]
                                (let [[s fx] (encode s scene) [h events] (run h fx)]
                                  (is (= :wgpu/frame-presented (:event (last events))))
                                  [s h (into out fx)])) [s h []] (range 99))
        lost (renderer/handle-event s {:event :wgpu/device-lost :device-epoch 1})
        recovered (renderer/handle-event lost (assoc (mock/ready h) :device-epoch 2))
        [_ remint] (encode recovered scene)]
    (is (= :wgpu/frame-presented (:event (last events))))
    (is (= 7 (count (filter #(= :draw (:op %)) rs))))
    (is (= #{0 1}
           (set (for [e fx :when (= :wgpu/create-pipeline (:effect e))]
                  (:kind (b/decode-cfg (:cfg-bytes e)))))))
    (is (= 2 (count (filter #(= :texture (:op %)) rs))))
    (is (= 2 (count (filter #(= :wgpu/create-texture (:effect %)) fx))))
    (is (empty? (filter #(contains? #{:wgpu/create-texture :wgpu/write-texture :wgpu/write-buffer} (:effect %)) repeats)))
    (is (> (apply min (keep :res/id (filter #(contains? #{:wgpu/create-buffer :wgpu/create-texture :wgpu/create-pipeline} (:effect %)) remint)))
           (apply max (keep :res/id fx))))
    (is (= (rt/normalized (second (encode (rt/ready-state) (subvec scene 4))))
           (rt/normalized (second (encode (rt/ready-state) (subvec scene 4))))))))


(deftest scalar-metrics-and-unconditional-validation
  (let [s (str "A" (text/units->string [0xd83d 0xde80]) "B")
        draws (for [align [:start :center :end]]
                (-> (lower/lower-frame [{:op/kind :draw/text :text s :position [40 20] :font-size 20 :align align}] config)
                    :passes first :draws first))]
    (is (= 36.0 (font/measure-text-advance s 20 "monospace")))
    (is (= [40.0 22.0 4.0] (mapv :baseline-x draws)))
    (is (every? #(= [1.0 1.0 1.0 1.0] (:color %)) draws)))
  (doseq [op [{:segments [[:line-to 1 2]]}
              {:segments [[:move-to 0 0] [:close] [:close]]}
              {:segments [] :stroke-width -1}
              {:segments [] :fill [2 0 0 1]}
              {:segments [] :fill false}
              {:segments [] :stroke-width nil}]]
    (is (= :validation-failure
           (try (lower/lower-frame [(assoc op :op/kind :draw/path)] config) nil
                (catch #?(:cljd Object :cljs :default :clj Exception) e (:dao.postgraphics/reason (ex-data e))))))))


(deftest missing-texture-binding-is-rejected
  (let [[_ fx] (encode (rt/ready-state) [(last scene)])
        submit (last fx)
        commands (:records (b/decode-commands (:cmd-bytes submit)))
        invalid (assoc submit :cmd-bytes (b/encode-commands config (:req/id submit) (remove #(= :texture (:op %)) commands)))
        h (reduce (fn [h e] (first (mock/handle-effect h e))) (mock/initial-state) (butlast fx))
        [_ events] (mock/handle-effect h invalid)]
    (is (= :wgpu/error (:event (first events))))))


(deftest no-op-paths-and-empty-text
  (let [[_ fx] (encode (rt/ready-state)
                       [{:op/kind :draw/path :segments [] :fill [1 1 1 1]}
                        {:op/kind :draw/path :segments [[:move-to 0 0] [:line-to 10 10]]}
                        {:op/kind :draw/path :segments [[:move-to 0 0] [:line-to 10 10]] :stroke [1 1 1 1] :stroke-width 0}
                        {:op/kind :draw/text :text " " :position [0 0]}])]
    (is (= [:wgpu/submit-frame] (mapv :effect fx)))
    (is (empty? (filter #(= :draw (:op %)) (:records (b/decode-commands (:cmd-bytes (last fx)))))))))


(deftest bitmap-cache-and-surface-replay
  (let [image {:width 2 :height 1 :rgba (b/frozen [255 0 0 255 0 255 0 255])}
        frame [(nth scene 5) {:op/kind :draw/image :rect [20 10 20 10] :image/source image}]
        [s fx] (encode (rt/ready-state) frame)
        h (reduce (fn [h e] (first (mock/handle-effect h e))) (mock/initial-state) fx)
        s (renderer/handle-event s {:event :wgpu/surface-reconfigured :surface-format 1})
        [_ replay] (encode s frame)
        [_ events] (reduce (fn [[h _] e] (mock/handle-effect h e)) [(assoc h :surface-format 1) []] replay)]
    (is (= #{[256 256] [2 1]}
           (set (for [e fx :when (= :wgpu/create-texture (:effect e))
                      :let [desc (b/decode-descriptor :texture (:desc-bytes e))]]
                  [(:width desc) (:height desc)]))))
    (is (= [:wgpu/create-pipeline :wgpu/submit-frame] (mapv :effect replay)))
    (is (= :wgpu/frame-presented (:event (last events))))
    (is (> (:res/id (first replay)) (apply max (keep :res/id fx))))))


(deftest image-through-terminal-engine
  (let [rig (rt/rig {})
        _ (terminal/put-frame! (:frames rig) [(last scene)])
        done (rt/cycle-rig rig)]
    (is (= 0 (get-in done [:r :terminal :presented-frame-id])))
    (is (empty? (filter #(= :dao.terminal/rejection (:message/kind %)) (rt/values (:signals done)))))))
