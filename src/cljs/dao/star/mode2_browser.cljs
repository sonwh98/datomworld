(ns dao.star.mode2-browser
  "Browser host entrypoint for dao.star Mode 2 cart: opens a second SSE
   subscribe exchange distinct from Datastar for dao-star-handoff notices,
   drives local clicks through dao.star.browser/start!, morphs DOM, and
   requests hand-back on pagehide."
  (:require [clojure.string :as str]
            [dao.await :as await]
            [dao.star.browser :as browser]
            [dao.star.cart :as cart]
            [dao.star.lease :as lease]
            [dao.star.local :as local]
            [dao.stream.ringbuffer :as ring]))


(defn- ring!
  [cap]
  (:dao.stream/handle (ring/create! {:dao.stream/type ring/transport-type
                                     ring/capacity-key cap})))


(defn- apply-dom-patch!
  "Apply Datastar patch-elements payload to #cart-app in the real DOM."
  [lines]
  (when-let [el (.getElementById js/document "cart-app")]
    (doseq [line lines
            :when (str/starts-with? line "elements ")]
      (set! (.-outerHTML el) (subs line 9)))))


(defn init
  "Initialize Mode 2 browser runtime on page load. Reads configuration from
   `window.__DAO_STAR_MODE2__` if present."
  []
  (let [cfg (or (.-__DAO_STAR_MODE2__ js/window) #js {})
        notice-url (or (.-noticeUrl cfg) "/mode2/notices")
        handback-url (or (.-handbackUrl cfg) "/mode2/handback")
        initial-qty (or (.-initialQty cfg) 0)
        vm-in (ring! 16)
        vm-out (ring! 16)
        input (ring! 16)
        tick (ring! 16)
        projection (ring! 16)
        notice (ring! 16)
        errors (ring! 16)
        result (await/run
                 (await/go* '[(let [c (await/cursor in)]
                                (def lp
                                  (fn [qty]
                                    (let [x (await/<! c)
                                          nq (if (= "remove" (get x :act))
                                               (- qty (or (get x :qty) 1))
                                               (+ qty (or (get x :qty) 1)))]
                                      (await/>! out {:qty nq :mode :fat})
                                      (lp nq))))
                                (await/>! out {:qty q0 :mode :fat})
                                (lp q0))]
                            {'in vm-in 'out vm-out 'q0 initial-qty}))
        out-drain (lease/drain vm-out (lease/oldest-cursor vm-out))
        occ-n (atom 0)
        state (atom (local/controller
                      {:result result
                       :vm-in vm-in
                       :vm-out vm-out
                       :vm-out-cursor (:cursor out-drain)
                       :input input
                       :input-cursor (lease/oldest-cursor input)
                       :tick tick
                       :tick-cursor (lease/oldest-cursor tick)
                       :notice notice
                       :notice-cursor (lease/oldest-cursor notice)
                       :projection projection
                       :errors errors
                       :exchange "browser-ex-1"
                       :occurrence "occ-0"
                       :model (or (last (:values out-drain)) {:qty initial-qty :mode :fat})
                       :step-budget 1000
                       :project-fn cart/render-cart-sse
                       :mint-occurrence (fn [] (str "occ-" (swap! occ-n inc)))}))
        notice-es (when (exists? js/EventSource)
                    (js/EventSource. notice-url))
        target (or (.getElementById js/document "add-btn") js/document)
        teardown
        (browser/start!
          {:state state
           :projection-cursor (lease/oldest-cursor projection)
           :target target
           :event-name "click"
           :copy-input (fn [_ev]
                         {:dao.star/occurrence (get-in @state [:park :occurrence])
                          :dao.star/input {:act "add" :qty 1}})
           :dispatch! (fn [_ex event data]
                        (when (= "datastar-patch-elements" event)
                          (apply-dom-patch! data)))
           :now (fn [] {:ms (.now js/performance)})
           :schedule! (fn [pump]
                        (js/setInterval pump 25))
           :cancel! (fn [id]
                      (js/clearInterval id))
           :notice-source notice-es})
        send-handback!
        (fn []
          (let [qty (get-in @state [:park :model :qty] initial-qty)
                occ (get-in @state [:park :occurrence] "occ-0")
                payload (js/JSON.stringify #js {:qty qty :occurrence occ})]
            (if (exists? (.-sendBeacon js/navigator))
              (.sendBeacon js/navigator handback-url payload)
              (js/fetch handback-url #js {:method "POST" :body payload :keepalive true}))))]
    (when-let [hb-btn (.getElementById js/document "hand-back-btn")]
      (.addEventListener hb-btn "click" (fn [_] (send-handback!))))
    (.addEventListener js/window "pagehide" (fn [_]
                                              (send-handback!)
                                              (teardown)))
    (set! (.-__DAO_STAR_STATE__ js/window) state)
    (set! (.-__DAO_STAR_TEARDOWN__ js/window) teardown)
    state))
