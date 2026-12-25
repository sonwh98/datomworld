(ns datomworld.demo.earth-moon-session
  "Portable Earth/Moon request and fact protocol."
  (:require [dao.host.bytes :as bytes]
            [dao.stream :as stream]
            [datomworld.demo.earth-moon-input :as input]
            [datomworld.demo.earth-moon-mac :as mac]
            [datomworld.demo.earth-moon-scene :as scene]))


(def asset-sizes {:earth [1024 512] :moon [512 256]})


(defn textures
  [replies]
  (let [entries
        (mapv (fn [[id [w h]]]
                (let [{:keys [status data]} (get replies id)]
                  (case status
                    :missing nil
                    :bytes (if (= (* w h 4) (bytes/length data))
                             [id {:key id :resource/kind :rgba :width w :height h
                                  :data-bytes data}]
                             (throw (ex-info "Invalid RGBA asset size" {:asset id})))
                    (throw (ex-info "RGBA asset read failed" {:asset id :status status})))))
              asset-sizes)]
    (if (every? some? entries) (into {} entries) {})))


(defn initial
  []
  {:phase :new :epoch 0 :serial 0 :pending {} :presented-count 0 :skipped-count 0})


(defn reader
  [handle]
  (let [result (stream/cursor handle stream/anchor-oldest)]
    (or (:dao.stream/cursor result) (throw (ex-info "Cannot open stream cursor" result)))))


(defn emit!
  [handle value]
  (let [result (stream/append! handle value)]
    (when-not (= :dao.stream/ok (:dao.stream/outcome result))
      (throw (ex-info "Earth/Moon stream rejected payload" result)))))


(defn frame
  ([state] (frame state {:earth-tex :earth :moon-tex :moon :ring-tex :ring}))
  ([state textures]
   (let [{:keys [seconds camera]} (get-in state [:input :playback])]
     (scene/frame-from-seconds seconds (assoc textures :camera/orbit (scene/normalize-orbit camera))))))


(defn request
  [state op data]
  (let [id (inc (:serial state))
        close? (= op :earth-moon/close)]
    (when-not (or (and (= :new (:phase state)) (= op :earth-moon/open))
                  close?
                  (and (= :ready (:phase state))
                       (not= op :earth-moon/open)
                       (or (not= op :earth-moon/render)
                           (and (:available? state) (not (:stop? state))))
                       (or (not= op :earth-moon/capture)
                           (and (some? (:last-offscreen state))
                                (= (:render-id data) (:last-offscreen state))))))
      (throw (ex-info "Request outside active session" {:op op :phase (:phase state)})))
    (let [data (if (= op :earth-moon/render)
                 (cond-> (assoc data :metrics (:metrics state) :mode (:mode data (:mode state)))
                   (not (contains? data :frame)) (assoc :frame (frame state)))
                 data)
          request (assoc data :op op :id id :epoch (:epoch state))]
      [(-> (cond
             close? (assoc state :phase :closing :pending {} :rejected (set (keys (:pending state))))
             (= op :earth-moon/open) (assoc state :phase :opening :mode (:mode data))
             :else state)
           (assoc :serial id :reply nil)
           (assoc-in [:pending id] request))
       request])))


(defn consume
  [state {:keys [fact id epoch metrics packet time-ms status scripted-seconds] :as value}]
  (if (= fact :earth-moon/reply)
    (if-let [{:keys [op frame] :as req} (get-in state [:pending id])]
      (if (= epoch (:epoch req) (:epoch state))
        (let [state (-> state (update :pending dissoc id) (assoc :reply value))]
          (case op
            :earth-moon/open
            (if (= status :ready)
              (assoc state :phase :ready :metrics metrics :available? true
                     :input (input/initial metrics {:drag-action (or (:drag-action req) :orbit)}))
              (assoc state :phase status))
            :earth-moon/close (assoc state :phase (if (= status :closed) :closed :close-failed))
            :earth-moon/render
            (case status
              :presented (-> state
                             (assoc :last-presented frame)
                             (update :presented-count inc)
                             (update :input input/presented (:metrics state)))
              :offscreen-submitted (assoc state :last-offscreen id)
              :skipped (update state :skipped-count inc)
              state)
            state))
        (if (= epoch (:epoch req))
          (update state :pending dissoc id)
          state))
      state)
    (if (= :ready (:phase state))
      (case fact
        :earth-moon/surface (if (> epoch (:epoch state))
                              (-> state
                                  (assoc :epoch epoch :metrics metrics :available? (:available? value))
                                  (dissoc :last-offscreen))
                              state)
        :earth-moon/stop (if (= epoch (:epoch state)) (assoc state :stop? true) state)
        :earth-moon/input
        (if (and (= epoch (:epoch state)) (not (:stop? state)))
          (if (and (= :input/keyboard (:input/kind packet)) (= :down (:phase packet))
                   (= :escape (:code packet)))
            (assoc state :stop? true)
            (update state :input input/admit packet))
          state)
        :earth-moon/tick (if (= epoch (:epoch state))
                           (-> state
                               (update-in [:input :playback] input/advance-playback
                                          (if (:available? state) (- time-ms (:tick state time-ms)) 0))
                               (assoc :tick time-ms)
                               (cond-> (and (= :offscreen (:mode state)) (some? scripted-seconds))
                                 (assoc-in [:input :playback :seconds] scripted-seconds)))
                           state)
        state)
      state)))


(defn capture-oracle
  ([capture] (capture-oracle capture false))
  ([{:keys [pixels lowered width height]} allow-hidden-hemisphere?]
   (when-not (= (* width height 4) (bytes/length pixels))
     (throw (ex-info "Invalid readback size" {:width width :height height})))
   (if (and allow-hidden-hemisphere?
            (not= #{:lit :shadow} (into #{} (map :side) (mac/hemisphere-samples lowered width height))))
     {:lit nil :shadow nil :hemisphere false :texture-tint false :pass? false
      :oracle :insufficient-hemisphere-samples}
     (mac/pixel-oracle lowered pixels width height))))


(defn drain!
  "Drive the portable input runtime between ordered boundary facts."
  [state handle]
  (loop [state state]
    (let [result (stream/next handle (:fact-cursor state))]
      (case (:dao.stream/outcome result)
        :dao.stream/blocked state
        :dao.stream/end (assoc state :facts-ended? true)
        :dao.stream/ok
        (let [value (:dao.stream/value result)
              next-state (consume state value)
              next-state (if (and (= :ready (:phase next-state)) (:input next-state))
                           (update next-state :input
                                   #(input/pump! (if (:runtime %) % (input/open-runtime! %))))
                           next-state)]
          (recur (assoc next-state :fact-cursor (:dao.stream/cursor result))))
        (throw (ex-info "Earth/Moon fact read failed" result))))))


(defn close-input!
  [state]
  (when-let [gui (:input state)]
    (try (input/teardown! gui)
         (finally (input/close-runtime! gui)))))
