(ns dao.postgraphics.batch-ownership-test
  "Resource ownership now crosses the batch boundary. The shared boundary
   suite covers eviction, loss, delayed facts and external leases."
  (:require [clojure.test :refer [deftest is]]
            [dao.nao.wgpu.boundary :as boundary]
            [dao.nao.wgpu.boundary-test :as fixture]
            [dao.postgraphics.coverage :as coverage]))


(deftest stale-generation-cannot-read-a-recreated-resource
  (let [s (fixture/warm)
        [_ result] (boundary/append! s (fixture/readback 2 2))]
    (is (empty? (:effects result)))
    (is (= :stale (get-in result [:facts 0 :dao.nao.wgpu/reason])))))


(deftest unsupported-draws-refuse-the-entire-canvas-frame
  (let [rect {:op/kind :draw/fill-rect}
        mesh {:op/kind :draw/mesh-2d}]
    (is (:supported? (coverage/frame-supported? {} {:passes [{:draws [rect]}]})))
    (is (= :mesh-2d (:capability (coverage/frame-supported? {} {:passes [{:draws [rect mesh]}]}))))))
