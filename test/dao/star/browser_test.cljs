(ns dao.star.browser-test
  (:require [cljs.test :refer [deftest is testing]]
            [dao.await :as await]
            [dao.star.browser :as browser]
            [dao.star.lease :as lease]
            [dao.star.local :as local]
            [dao.stream :as stream]
            [dao.stream.ringbuffer :as ring]
            [dao.stream.transit :as transit]))

(defn- buffer [capacity]
  (:dao.stream/handle
   (ring/create! {:dao.stream/type ring/transport-type ring/capacity-key capacity})))

(defn- values [handle]
  (:values (lease/drain handle (lease/oldest-cursor handle))))

(defn- event-target []
  (let [listeners (atom {})]
    {:target #js {:addEventListener (fn [name f] (swap! listeners assoc name f))
                  :removeEventListener (fn [name f]
                                         (when (= f (get @listeners name))
                                           (swap! listeners dissoc name)))}
     :emit! (fn [name event]
              (when-let [f (get @listeners name)] (f event)))}))

(defn- observe [handle before-read]
  (reify stream/IDaoStreamReader
    (cursor [_ anchor] (stream/cursor handle anchor))
    (next [_ cursor]
      (before-read)
      (stream/next handle cursor))
    stream/IDaoStreamWriter
    (append! [_ value] (stream/append! handle value))))

(defn- gate [handle full?]
  (reify stream/IDaoStreamReader
    (cursor [_ anchor] (stream/cursor handle anchor))
    (next [_ cursor] (stream/next handle cursor))
    stream/IDaoStreamWriter
    (append! [_ value]
      (if @full?
        (stream/outcome-result :dao.stream/full)
        (stream/append! handle value)))))

(defn- cart [{:keys [budget capacity] :or {budget 1000 capacity 8}}]
  (let [vm-in (buffer 16)
        vm-out (buffer 16)
        result (await/run
                (await/go*
                 '[(let [ic (await/cursor in)]
                     (do (def buy
                           (fn [n]
                             (await/>! out n)
                             (let [qty (await/<! ic)]
                               (buy (+ n qty)))))
                         (buy 0)))]
                 {'in vm-in 'out vm-out}))
        order (atom [])
        ingress (buffer capacity)
        overflow? (atom false)
        input (reify stream/IDaoStreamReader
                (cursor [_ anchor] (stream/cursor ingress anchor))
                (next [_ cursor]
                  (swap! order conj :input)
                  (stream/next ingress cursor))
                stream/IDaoStreamWriter
                (append! [_ value]
                  (if @overflow?
                    (stream/outcome-result :dao.stream/full)
                    (stream/append! ingress value))))
        ticks (buffer 16)
        notices (buffer 16)
        errors (buffer 16)
        patches (buffer 128)
        full? (atom false)
        dom (atom nil)
        signals (atom [])
        minted (atom 0)
        timer (atom nil)
        target (event-target)
        sse (event-target)
        state (atom
               (local/controller
                {:result result :vm-in vm-in :vm-out vm-out
                 :vm-out-cursor (:cursor (lease/drain vm-out (lease/oldest-cursor vm-out)))
                 :model (last (values vm-out)) :occurrence "0"
                 :mint-occurrence #(str (swap! minted inc))
                 :step-budget budget :tick (observe ticks #(swap! order conj :tick))
                 :tick-cursor (lease/oldest-cursor ticks)
                 :input input :input-cursor (lease/oldest-cursor input)
                 :notice notices :notice-cursor (lease/oldest-cursor notices)
                 :projection (gate patches full?) :errors errors :exchange :cart
                 :project-fn (fn [token n]
                               (str "event: datastar-patch-elements\ndata: elements "
                                    "<button data-occ=\"" token "\">" n "</button>\n\n"
                                    "event: datastar-patch-signals\ndata: signals {\"qty\":"
                                    n "}\n\n"))}))
        stop! (browser/start!
               {:state state :projection-cursor (lease/oldest-cursor patches)
                :target (:target target) :event-name "click" :notice-source (:target sse)
                :copy-input (fn [^js event]
                              {:dao.star/occurrence (.. event -target -dataset -occ)
                               :dao.star/input 1})
                :dispatch! (fn [_ event [line]]
                             (case event
                               "datastar-patch-elements"
                               (let [[_ token qty] (re-matches
                                                    #"elements <button data-occ=\"([^\"]+)\">(\d+)</button>"
                                                    line)]
                                 (reset! dom #js {:dataset #js {:occ token}
                                                  :textContent qty}))
                               "datastar-patch-signals" (swap! signals conj line)))
                :now (constantly 42) :schedule! #(do (reset! timer %) :timer)
                :cancel! (fn [_] (reset! timer nil))})]
    {:state state :dom dom :signals signals :order order :patches patches :ingress ingress
     :vm-in vm-in :errors errors :notices notices :minted minted
     :full? full? :overflow? overflow? :stop! stop! :timer timer
     :pump! (fn [] (@timer))
     :click! (fn [node] ((:emit! target) "click" #js {:target node}))
     :deliver! (fn [body] ((:emit! sse) "dao-star-handoff"
                          #js {:type "dao-star-handoff" :data body}))}))

(deftest click-and-stale-reprojection-offline
  (let [{:keys [state dom signals order patches vm-in stop! timer pump! click!]} (cart {})
        fetch (.-fetch js/globalThis)
        websocket (.-WebSocket js/globalThis)
        offline (fn [& _] (throw (js/Error. "Network disabled after bootstrap")))]
    (try
      (set! (.-fetch js/globalThis) offline)
      (set! (.-WebSocket js/globalThis) offline)
      (pump!)
      (let [first-button @dom]
        (is (= "0" (get-in @state [:park :occurrence])))
        (is (= "0" (.-textContent first-button)))
        (reset! order [])
        (is (nil? (click! first-button)))
        (is (empty? (values vm-in)))
        (pump!)
        (is (= [:tick :tick :input] @order))
        (is (= 42 (:now @state)))
        (is (= [1] (values vm-in)))
        (is (= "1" (.-textContent @dom)))
        (is (= "1" (get-in @state [:park :occurrence])))
        (is (:blocked? (:result @state)))
        (is (= "signals {\"qty\":1}" (last @signals)))
        (click! first-button)
        (pump!)
        (is (= [1] (values vm-in)))
        (is (= (second (values patches)) (last (values patches))))
        (is (= 3 (count (values patches))))
        (stop!)
        (click! @dom)
        (is (nil? @timer)))
      (finally
        (stop!)
        (set! (.-fetch js/globalThis) fetch)
        (set! (.-WebSocket js/globalThis) websocket)))))

(deftest replay-during-budget-yield
  (let [{:keys [state dom vm-in minted patches pump! click! stop!]} (cart {:budget 1})]
    (pump!)
    (click! @dom)
    (pump!)
    (is (:yielded? (:result @state)))
    (is (= "0" (get-in @state [:park :occurrence])))
    (click! @dom)
    (dotimes [_ 200] (when (:running? @state) (pump!)))
    (is (= 2 (count (values patches))))
    (is (= "1" (.-textContent @dom)))
    (pump!)
    (is (= [1] (values vm-in)))
    (is (= 1 @minted))
    (is (= 2 (count (values patches))))
    (is (= "1" (get-in @state [:park :occurrence])))
    (stop!)))

(defn- descriptor [id]
  {:dao.stream/type :dao.stream/remote :dao.stream/identity id
   :dao.stream/channel {:dao.stream/type :dao.stream/ws :dao.stream/identity "ws"}})

(deftest notices-while-parked
  (let [{:keys [state dom vm-in notices errors deliver! pump! stop!]} (cart {})
        notice {:dao.star/address (keyword "segment" (str "sha256-" (apply str (repeat 64 "a"))))
                :dao.star/arbitration (descriptor "authority")
                :dao.star/content {:dao.jing/type :dao.jing/remote
                                   :dao.jing/requests (descriptor "requests")
                                   :dao.jing/answers (descriptor "answers")}}]
    (pump!)
    (deliver! (transit/encode notice))
    (deliver! (transit/encode notice))
    (deliver! (transit/encode (dissoc notice :dao.star/address)))
    (deliver! "{")
    (is (= [notice notice] (values notices)))
    (pump!)
    (is (= [notice] (vec (vals (:notices @state)))))
    (is (= (repeat 2 {:dao.star/error :invalid-notice}) (values errors)))
    (is (empty? (values vm-in)))
    (is (= "0" (.-textContent @dom)))
    (stop!)))

(deftest input-loss-and-projection-backpressure
  (let [{:keys [state dom patches errors vm-in full? overflow? pump! click! stop!]}
        (cart {:capacity 1})
        loss {:dao.star/error :input-loss :dao.star/occurrence "0"}]
    (pump!)
    (click! @dom)
    (click! @dom)
    (pump!)
    (is (= [loss] (values errors)))
    (is (empty? (values vm-in)))
    (is (= 2 (count (values patches))))
    (click! @dom)
    (reset! overflow? true)
    (click! @dom)
    (reset! overflow? false)
    (reset! full? true)
    (pump!)
    (is (= [loss loss] (values errors)))
    (is (empty? (values vm-in)))
    (is (= 2 (count (values patches))))
    (reset! full? false)
    (pump!)
    (is (= 3 (count (values patches))))
    (pump!)
    (is (empty? (values vm-in)))
    (click! @dom)
    (reset! full? true)
    (pump!)
    (let [pending (:pending @state)]
      (is (= "1" (get-in pending [:park :occurrence])))
      (is (= "0" (get-in @state [:park :occurrence])))
      (click! @dom)
      (pump!)
      (is (= pending (:pending @state)))
      (is (= [1] (values vm-in)))
      (reset! full? false)
      (pump!)
      (is (= (:effect pending) (last (values patches))))
      (is (= "1" (.-textContent @dom)))
      (pump!)
      (is (= [1] (values vm-in))))
    (stop!)))

(deftest ingress-closed-until-recovery-publication
  (doseq [loss-source [:append-full :cursor-gap]]
    (testing (name loss-source)
      (let [{:keys [state dom ingress vm-in full? overflow? pump! click! stop!]}
            (cart {:capacity 1})]
        (try
          (pump!)
          (click! @dom)
          (reset! overflow? (= :append-full loss-source))
          (click! @dom)
          (reset! overflow? false)
          (reset! full? true)
          (pump!)
          (is (some? (:recovery @state)))
          (let [before (stream/cursor ingress stream/anchor-newest)]
            (click! @dom)
            (is (= before (stream/cursor ingress stream/anchor-newest))))
          (reset! full? false)
          (pump!)
          (is (nil? (:recovery @state)))
          (is (empty? (values vm-in)))
          (click! @dom)
          (pump!)
          (pump!)
          (is (= [1] (values vm-in)))
          (is (= "1" (.-textContent @dom)))
          (finally (stop!)))))))
