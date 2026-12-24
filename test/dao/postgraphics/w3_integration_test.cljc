(ns dao.postgraphics.w3-integration-test
  (:require [clojure.test :refer [deftest is]]
            [dao.host.text :as text]
            [dao.postgraphics.font :as font]
            [dao.postgraphics.canvas :as plan]
            [dao.host.bytes :as bytes]
            [dao.postgraphics.terminal :as terminal]
            [dao.stream :as stream]
            [dao.stream.ringbuffer :as rb]))


(def config {:viewport-size [64 64] :supports-image? true})


(def scene
  [{:op/kind :draw/fill-rect :rect [2 2 8 8]}
   {:op/kind :draw/stroke-rect :rect [12 2 8 8]}
   {:op/kind :draw/fill-circle :center [28 6] :radius 4}
   {:op/kind :draw/stroke-circle :center [40 6] :radius 4}
   {:op/kind :draw/path :segments [[:move-to 2 20] [:line-to 20 20]] :stroke [1 0 0 1]}
   {:op/kind :draw/text :text "DAO" :position [2 40] :font-size 20}
   {:op/kind :draw/image :rect [40 40 8 8] :image/source :image/placeholder}])


(deftest scalar-metrics-and-unconditional-validation
  (let [s (str "A" (text/units->string [0xd83d 0xde80]) "B")
        draws (for [align [:start :center :end]]
                (-> (plan/project [{:op/kind :draw/text :text s :position [40 20] :font-size 20 :align align}] config)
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
           (try (plan/project [(assoc op :op/kind :draw/path)] config) nil
                (catch #?(:cljd Object :cljs :default :clj Exception) e (:dao.postgraphics/reason (ex-data e))))))))


(deftest image-through-terminal-and-bitmap-recovery
  (let [frames (:dao.stream/handle (rb/create! {:dao.stream/type rb/transport-type rb/capacity-key 8}))
        image {:width 2 :height 1 :rgba (bytes/from-vector [255 0 0 255 0 255 0 255])}
        frame [(assoc (last scene) :image/source :logo)]
        cache (atom {:logo image})
        painted (atom [])
        binding (terminal/bind frames {:validate-frame! (fn [_] nil)
                                       :present-frame! (fn [ops]
                                                         (let [plan (plan/project ops (assoc config :resource-cache @cache))]
                                                           (swap! painted conj (get-in plan [:passes 0 :draws 0 :op :resource]))
                                                           {}))})]
    (reduce (fn [b [resources status]]
              (reset! cache resources)
              (terminal/put-frame! frames frame)
              (let [step (terminal/step b)]
                (is (= status (:status step)))
                (:binding step)))
            binding [[{:logo image} :presented] [{} :rejected] [{:logo image} :presented]])
    (is (= [image image] @painted))))
