(ns dao.postgraphics.wgpu.terminal-test
  (:require [clojure.test :refer [deftest is]]
            [dao.postgraphics.wgpu.terminal :as terminal]))


(defn- ready
  []
  (first (terminal/interpret {:status :opening :device :device :milestone :browser-handoff}
                             {:dao.nao.wgpu/device :device :dao.nao.wgpu/epoch 1
                              :dao.nao.wgpu/event :dao.nao.wgpu/ready})))


(defn- command
  [request attempt generation]
  {:dao.nao.wgpu/epoch 1 :dao.nao.wgpu/request [request 0]
   :dao.nao.wgpu/attempt attempt :dao.nao.wgpu/present? true
   :dao.nao.wgpu/surface {:slot :main :generation generation}})


(defn- selection
  [attempt generation]
  {:attempt-id attempt :surface :main :generation generation
   :world-addr :hash/frozen :geometry-report [{:id :shape}]})


(defn- presented
  [request attempt generation result]
  {:dao.nao.wgpu/device :device :dao.nao.wgpu/epoch 1
   :dao.nao.wgpu/request [request 0] :dao.nao.wgpu/attempt attempt
   :dao.nao.wgpu/surface :main :dao.nao.wgpu/generation generation
   :dao.nao.wgpu/result result :dao.nao.wgpu/milestone :browser-handoff
   :dao.nao.wgpu/event :dao.nao.wgpu/presented})


(deftest presentation-joins-all-identities-once
  (let [state (terminal/track (ready) (command 1 :attempt/a 2) (selection :attempt/a 2))
        success (presented 1 :attempt/a 2 :ok)]
    (doseq [[field wrong] {:dao.nao.wgpu/device :other :dao.nao.wgpu/epoch 9
                           :dao.nao.wgpu/request [2 0] :dao.nao.wgpu/attempt :attempt/b
                           :dao.nao.wgpu/surface :other :dao.nao.wgpu/generation 3}]
      (is (= [state nil] (terminal/interpret state (assoc success field wrong)))))
    (let [[next signal] (terminal/interpret state success)]
      (is (= :dao.terminal/presented-geometry (:message/kind signal)))
      (is (= :hash/frozen (:world-addr signal)))
      (is (= [next nil] (terminal/interpret next success))))))


(deftest outdated-clears-frozen-attempts-and-new-generation-can-present
  (let [state (-> (ready)
                  (terminal/track (command 1 :attempt/a 2) (selection :attempt/a 2))
                  (terminal/track (command 2 :attempt/b 2) (selection :attempt/b 2)))
        [next signal] (terminal/interpret state (presented 1 :attempt/a 2 :outdated))
        configured (terminal/track next (command 3 :attempt/c 3) (selection :attempt/c 3))]
    (is (= :dao.terminal/surface-outdated (:message/kind signal)))
    (is (empty? (:pending next)))
    (is (= [next nil] (terminal/interpret next (presented 2 :attempt/b 2 :ok))))
    (is (= :attempt/c (:attempt-id (second (terminal/interpret configured (presented 3 :attempt/c 3 :ok))))))))
