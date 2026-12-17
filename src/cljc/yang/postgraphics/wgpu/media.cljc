(ns yang.postgraphics.wgpu.media
  (:require [dao.nao.wgpu.word :as word]))


(defn cadence
  [sample grant predicted-us]
  (if (and (:lease grant) (= (:lease grant) (:lease sample))
           (= (:generation grant) (:generation sample))
           (word/<=? (:start-us sample) predicted-us)
           (neg? (word/compare predicted-us (:end-us sample)))
           (word/<=? predicted-us (:expires-us grant)))
    {:status :ok :sample (:address sample) :lease (:lease grant)}
    {:status :refused :reason :unavailable-sample}))
