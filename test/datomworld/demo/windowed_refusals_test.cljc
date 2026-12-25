(ns datomworld.demo.windowed-refusals-test
  (:require [clojure.test :refer [deftest is are]]
            [datomworld.demo.windowed-refusals :as refusals]))


(def ^:private occluded
  {:dao.nao.wgpu/event :dao.nao.wgpu/refused :dao.nao.wgpu/reason :validation
   :dao.nao.wgpu/detail "surface occluded" :dao.nao.wgpu/request [15 0]})


(def ^:private stale
  {:dao.nao.wgpu/event :dao.nao.wgpu/refused :dao.nao.wgpu/reason :stale
   :dao.nao.wgpu/request [18 0]})


(def ^:private completed
  {:dao.nao.wgpu/event :dao.nao.wgpu/completed :dao.nao.wgpu/sequence [14 0]})


(deftest occlusion-only-refusal-is-benign
  (is (refusals/occlusion-refusal? [completed occluded]))
  (is (refusals/occlusion-refusal? [occluded]))
  ;; wrong reason with the occlusion detail is NOT classified occlusion
  (is (not (refusals/occlusion-refusal?
             [{:dao.nao.wgpu/event :dao.nao.wgpu/refused :dao.nao.wgpu/reason :stale
               :dao.nao.wgpu/detail "surface occluded"}])))
  ;; any other refusal in the batch keeps it fatal
  (is (not (refusals/occlusion-refusal?
             [occluded {:dao.nao.wgpu/event :dao.nao.wgpu/refused
                        :dao.nao.wgpu/reason :invalid :dao.nao.wgpu/detail "bad"}])))
  ;; loss is never benign
  (is (not (refusals/occlusion-refusal?
             [occluded {:dao.nao.wgpu/event :dao.nao.wgpu/lost
                        :dao.nao.wgpu/reason :internal}]))))


(deftest stale-only-refusal-is-benign
  (is (refusals/stale-refusal? [completed stale]))
  ;; any other refusal keeps it fatal
  (is (not (refusals/stale-refusal? [stale occluded])))
  (is (not (refusals/stale-refusal?
             [stale {:dao.nao.wgpu/event :dao.nao.wgpu/refused
                     :dao.nao.wgpu/reason :validation
                     :dao.nao.wgpu/detail "surface occluded"}])))
  ;; loss is never benign
  (is (not (refusals/stale-refusal?
             [stale {:dao.nao.wgpu/event :dao.nao.wgpu/lost
                     :dao.nao.wgpu/reason :internal}]))))


(deftest non-refusal-facts-alone-are-not-benign
  (is (not (refusals/occlusion-refusal? [completed])))
  (is (not (refusals/stale-refusal? [completed]))))
