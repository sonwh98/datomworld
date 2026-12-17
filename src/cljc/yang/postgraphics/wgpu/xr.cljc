(ns yang.postgraphics.wgpu.xr)


(defn cadence
  [observation tracking permissions]
  (if (and (:valid? tracking) (:pose tracking) (seq (:views observation))
           (every? #(contains? permissions %) (:required observation))
           (get-in observation [:clocks :predicted-display-us]))
    {:status :ok :predicted-us (get-in observation [:clocks :predicted-display-us])
     :tracking tracking}
    {:status :refused :reason :tracking-or-permission}))
