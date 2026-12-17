(ns yang.postgraphics.wgpu.compute
  (:require [dao.nao.wgpu.word :as word]))


(defn cadence
  [job now-us credit?]
  (if (and credit? (nil? (:surface job)) (:published-inputs job)
           (word/<=? now-us (:deadline-us job)))
    {:status :ok :queue 0 :job (:id job)}
    {:status :refused :reason :compute-unavailable}))
