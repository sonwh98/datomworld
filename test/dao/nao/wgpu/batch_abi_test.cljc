(ns dao.nao.wgpu.batch-abi-test
  (:require [clojure.test :refer [deftest is]]
            [dao.nao.wgpu.batch-abi :as abi]
            [dao.nao.wgpu.boundary :as boundary]))


(deftest native-status-evidence
  (let [s (boundary/open :device 1)
        work {:correlation (boundary/correlation s [1 0] [1 0])}
        events (fn [work rc] (abi/status-evidence s work rc "detail"))
        kinds (fn [rc] (mapv :dao.nao.wgpu/event (events work rc)))
        unknown [:dao.nao.wgpu/dispatched :dao.nao.wgpu/acceptance-unknown]]
    (is (= unknown (kinds -99)))
    (is (= (conj unknown :dao.nao.wgpu/lost) (kinds -8)))
    (is (= [:dao.nao.wgpu/lost] (kinds -9)))
    (is (= :dao.nao.wgpu/diagnostic (:dao.nao.wgpu/event (first (events nil -99)))))
    (doseq [rc [-2 -3]]
      (is (= [:dao.nao.wgpu/closed] (kinds rc)))
      (is (= :closed (:status (first (boundary/event s (first (events nil rc))))))))
    (is (= :unsupported (:dao.nao.wgpu/reason (first (events nil -7)))))
    (is (= [:dao.nao.wgpu/refused] (kinds -7)))))
