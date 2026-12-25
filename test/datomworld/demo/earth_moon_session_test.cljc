(ns datomworld.demo.earth-moon-session-test
  (:require [clojure.test :refer [deftest is]]
            [dao.host.bytes :as bytes]
            [dao.stream :as stream]
            [dao.stream.ringbuffer :as rb]
            [datomworld.demo.earth-moon-session :as session]))


(def metrics {:pixel-width 800 :pixel-height 600 :dpi-scale 1.0})
(def resized (assoc metrics :pixel-width 640 :pixel-height 480))


(defn ring
  []
  (:dao.stream/handle (rb/create! {:dao.stream/type rb/transport-type rb/capacity-key 32})))


(defn trace
  []
  (let [facts (ring) requests (ring)]
    {:facts facts :requests requests :requests-cursor (atom (session/reader requests))
     :state (atom (assoc (session/initial) :fact-cursor (session/reader facts)))}))


(defn request!
  [{:keys [state requests requests-cursor]} op data]
  (let [[next-state request] (session/request @state op data)]
    (session/emit! requests request)
    (reset! state next-state)
    (let [result (stream/next requests @requests-cursor)]
      (is (= :dao.stream/ok (:dao.stream/outcome result)))
      (reset! requests-cursor (:dao.stream/cursor result))
      (:dao.stream/value result))))


(defn fact!
  [{:keys [state facts]} value]
  (session/emit! facts value)
  (swap! state session/drain! facts))


(defn reply!
  [tr req data]
  (fact! tr (assoc data :fact :earth-moon/reply :id (:id req) :epoch (:epoch req))))


(defn ready!
  [tr mode]
  (let [req (request! tr :earth-moon/open {:mode mode :logical-size [800 600]})]
    (is (= [800 600] (:logical-size req)))
    (reply! tr req {:status :ready :metrics metrics})))


(deftest open-drag-action
  (doseq [[options expected] [[{} :orbit] [{:drag-action :scrub} :scrub]]]
    (let [{:keys [state] :as tr} (trace)]
      (try
        (reply! tr (request! tr :earth-moon/open (assoc options :mode :window))
                {:status :ready :metrics metrics})
        (is (= expected (get-in @state [:input :drag-action])))
        (finally (session/close-input! @state))))))


(deftest frame-with-host-textures
  (let [{:keys [state] :as tr} (trace)
        sources #(into #{} (keep :texture/source) %)]
    (try
      (ready! tr :window)
      (let [textures {:earth-tex {:id :host-earth}
                      :moon-tex {:id :host-moon}
                      :ring-tex {:id :host-ring}}]
        (is (= #{:earth :moon :ring} (sources (session/frame @state))))
        (is (= (set (vals textures)) (sources (session/frame @state textures))))
        (is (= #{{:id :host-moon}} (sources (session/frame @state (select-keys textures [:moon-tex]))))))
      (finally (session/close-input! @state)))))


(deftest window-trace
  (let [{:keys [state] :as tr} (trace)]
    (try
      (ready! tr :window)
      (doseq [ms [0 16]]
        (fact! tr {:fact :earth-moon/tick :epoch 0 :time-ms ms}))
      (let [seconds (get-in @state [:input :playback :seconds])]
        (is (pos? seconds))
        (fact! tr {:fact :earth-moon/input :epoch 0
                   :packet {:input/kind :input/keyboard :phase :down :code :space
                            :location :standard :modifiers #{} :time-us 17000}})
        (fact! tr {:fact :earth-moon/tick :epoch 0 :time-ms 32})
        (is (= seconds (get-in @state [:input :playback :seconds]))))
      (let [render (request! tr :earth-moon/render {})]
        (is (some? (:frame render)))
        (is (nil? (:last-presented @state)))
        (reply! tr render {:status :presented})
        (is (= (:frame render) (:last-presented @state)))
        (is (= 1 (:presented-count @state))))
      (finally (session/close-input! @state)))))


(deftest resize-and-retired-epoch
  (let [{:keys [state] :as tr} (trace)]
    (try
      (ready! tr :window)
      (reply! tr (request! tr :earth-moon/render {:frame :first}) {:status :presented})
      (let [gui (:input @state)
            stale (request! tr :earth-moon/render {:frame :stale})]
        (fact! tr {:fact :earth-moon/surface :epoch 1 :metrics resized :available? true})
        (let [skipped (request! tr :earth-moon/render {:frame :skipped})]
          (is (= resized (:metrics skipped)))
          (reply! tr skipped {:status :skipped})
          (is (= 1 (:skipped-count @state))))
        (reply! tr stale {:status :presented})
        (is (= 1 (:presented-count @state)))
        (is (= :first (:last-presented @state)))
        (is (= gui (:input @state)))
        (is (empty? (:pending @state)))
        (reply! tr (request! tr :earth-moon/render {:frame :new}) {:status :presented})
        (is (= resized (get-in @state [:input :metrics])))
        (is (= :new (:last-presented @state))))
      (finally (session/close-input! @state)))))


(deftest offscreen-trace
  (let [{:keys [state facts] :as tr} (trace)]
    (try
      (ready! tr :offscreen)
      (fact! tr {:fact :earth-moon/tick :epoch 0 :time-ms 1000 :scripted-seconds 1.0})
      (is (= 1.0 (get-in @state [:input :playback :seconds])))
      (let [render (request! tr :earth-moon/render {})
            pixels (bytes/alloc 4)]
        (reply! tr render {:status :offscreen-submitted})
        (is (nil? (:last-presented @state)))
        (let [capture (request! tr :earth-moon/capture {:render-id (:id render)})]
          (reply! tr capture {:status :captured :pixels pixels :width 1 :height 1})
          (is (= pixels (get-in @state [:reply :pixels]))))
        (let [write (request! tr :earth-moon/write-artifact {:artifact :rgba :pixels pixels})]
          (is (= :rgba (:artifact write)))
          (reply! tr write {:status :written})))
      (reply! tr (request! tr :earth-moon/close {}) {:status :closed})
      (stream/close! facts)
      (swap! state session/drain! facts)
      (is (:facts-ended? @state))
      (finally (session/close-input! @state)))))


(deftest close-rejects-in-flight
  (let [{:keys [state] :as tr} (trace)]
    (try
      (ready! tr :window)
      (let [render (request! tr :earth-moon/render {})
            close (request! tr :earth-moon/close {})
            gui (:input @state)]
        (is (= :closing (:phase @state)))
        (is (= #{(:id render)} (:rejected @state)))
        (fact! tr {:fact :earth-moon/tick :epoch 0 :time-ms 100})
        (fact! tr {:fact :earth-moon/input :epoch 0
                   :packet {:input/kind :input/keyboard :phase :down :code :escape}})
        (reply! tr render {:status :presented})
        (is (= gui (:input @state)))
        (is (nil? (:stop? @state)))
        (is (nil? (:last-presented @state)))
        (reply! tr close {:status :closed})
        (is (= :closed (:phase @state))))
      (finally (session/close-input! @state)))))


(deftest asset-replies
  (let [{:keys [state] :as tr} (trace)]
    (try
      (ready! tr :offscreen)
      (let [read! (fn [id reply]
                    (reply! tr (request! tr :earth-moon/read-asset {:asset id}) reply)
                    (:reply @state))
            earth (read! :earth {:status :bytes :data (bytes/alloc (* 1024 512 4))})
            moon (read! :moon {:status :bytes :data (bytes/alloc (* 512 256 4))})
            missing (read! :moon {:status :missing})
            invalid (read! :earth {:status :bytes :data (bytes/alloc 1)})]
        (is (= #{:earth :moon} (set (keys (session/textures {:earth earth :moon moon})))))
        (is (= {} (session/textures {:earth earth :moon missing})))
        (is (thrown? #?(:clj Exception :cljs js/Error :cljd Object)
              (session/textures {:earth invalid :moon missing}))))
      (finally (session/close-input! @state)))))


(deftest asynchronous-asset-replies
  (let [{:keys [state] :as tr} (trace)]
    (try
      (ready! tr :window)
      (let [earth (request! tr :earth-moon/read-asset {:asset :earth})
            moon (request! tr :earth-moon/read-asset {:asset :moon})
            loaded {:status :loaded :texture {:id :host-moon}}]
        (is (= {(:id earth) earth (:id moon) moon} (:pending @state)))
        (reply! tr (update moon :id inc) loaded)
        (reply! tr (update moon :epoch inc) loaded)
        (is (nil? (:reply @state)))
        (is (= moon (get-in @state [:pending (:id moon)])))
        (reply! tr moon loaded)
        (is (= (:texture loaded) (get-in @state [:reply :texture])))
        (is (= {(:id earth) earth} (:pending @state)))
        (fact! tr {:fact :earth-moon/surface :epoch 1 :metrics resized :available? true})
        (let [retried (request! tr :earth-moon/read-asset {:asset :earth})]
          (reply! tr earth {:status :loaded :texture :stale})
          (is (nil? (:reply @state)))
          (is (= {(:id retried) retried} (:pending @state)))
          (reply! tr retried {:status :loaded :texture :current})
          (is (= :current (get-in @state [:reply :texture])))
          (is (empty? (:pending @state)))))
      (finally (session/close-input! @state)))))


(deftest platform-independent-source
  #?(:cljd nil
     :clj (is (not (re-find #"(?i)(?:windows|linux|mac|android|ios)\?|macos|windows|linux|android|os\.name|System/get"
                            (slurp "src/cljc/datomworld/demo/earth_moon_session.cljc"))))))


(deftest mobile-suspend-and-resume
  (let [{:keys [state] :as tr} (trace)]
    (try
      (ready! tr :window)
      (let [first-frame (request! tr :earth-moon/render {:frame :first})]
        (fact! tr {:fact :earth-moon/surface :epoch 0 :metrics resized :available? true})
        (reply! tr first-frame {:status :presented})
        (is (= metrics (:metrics @state) (get-in @state [:input :metrics]))))
      (let [late (request! tr :earth-moon/render {:frame :late})]
        (fact! tr {:fact :earth-moon/surface :epoch 1 :metrics metrics :available? false})
        (is (thrown? #?(:cljd Object :clj Exception :cljs js/Error)
              (session/request @state :earth-moon/render {})))
        (is (= 1 (:presented-count @state)))
        (fact! tr {:fact :earth-moon/surface :epoch 2 :metrics resized :available? true})
        (reply! tr late {:status :presented})
        (is (= :first (:last-presented @state)))
        (is (= metrics (get-in @state [:input :metrics])))
        (let [failed (request! tr :earth-moon/render {:frame :failed})]
          (reply! tr failed {:status :failed})
          (is (= :failed (get-in @state [:reply :status])))
          (is (empty? (:pending @state)))
          (is (= 1 (:presented-count @state)))
          (is (= :first (:last-presented @state))))
        (reply! tr (request! tr :earth-moon/render {:frame :resumed}) {:status :presented})
        (is (= :resumed (:last-presented @state)))
        (is (= 2 (:presented-count @state)))
        (is (= resized (get-in @state [:input :metrics])))
        (fact! tr {:fact :earth-moon/stop :epoch 1})
        (is (nil? (:stop? @state)))
        (fact! tr {:fact :earth-moon/stop :epoch 2})
        (is (thrown? #?(:cljd Object :clj Exception :cljs js/Error)
              (session/request @state :earth-moon/render {}))))
      (finally (session/close-input! @state)))))


(deftest capture-requires-a-current-offscreen-submission
  (let [{:keys [state] :as tr} (trace)]
    (try
      (ready! tr :offscreen)
      (let [first-frame (request! tr :earth-moon/render {})
            latest-frame (request! tr :earth-moon/render {})]
        (reply! tr first-frame {:status :offscreen-submitted})
        (reply! tr latest-frame {:status :offscreen-submitted})
        (doseq [id [nil 999 (:id first-frame)]]
          (is (thrown? #?(:cljd Object :clj Exception :cljs js/Error)
                (session/request @state :earth-moon/capture {:render-id id}))))
        (fact! tr {:fact :earth-moon/surface :epoch 1 :metrics resized :available? true})
        (is (thrown? #?(:cljd Object :clj Exception :cljs js/Error)
              (session/request @state :earth-moon/capture {:render-id (:id latest-frame)}))))
      (finally (session/close-input! @state)))))
