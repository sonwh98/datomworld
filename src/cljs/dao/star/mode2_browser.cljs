(ns dao.star.mode2-browser
  "Generic browser host for dao.star Mode 2: runs an injected linearized VM
   (no dao.await, no cart dependency), opens a second SSE subscribe exchange
   for dao-star-handoff notices, morphs DOM on click gestures, and lifts/sends
   canonical UCF pack bytes on hand-back / pagehide."
  (:require [clojure.string :as str]
            [dao.jing :as jing]
            [dao.jing.cbor :as cbor]
            [dao.star.browser :as browser]
            [dao.star.custody :as custody]
            [dao.star.lease :as lease]
            [dao.stream :as stream]
            [dao.stream.ringbuffer :as ring]
            [yin.vm.ucf.holder.kernel :as holder-kernel]))


(defn- ring!
  [cap]
  (:dao.stream/handle (ring/create! {:dao.stream/type ring/transport-type
                                     ring/capacity-key cap})))


(defn- apply-dom-patch!
  "Apply Datastar patch-elements payload to the configured DOM root."
  [dom-id lines]
  (when-let [el (.getElementById js/document dom-id)]
    (doseq [line lines
            :when (str/starts-with? line "elements ")]
      (set! (.-outerHTML el) (subs line 9)))))


(defn init-host!
  "Initialize Mode 2 browser runtime on page load with an injected application:
     :make-vm           (fn [{:keys [kernel in out]}] {:machine :kernel-space :semantic-template :source-index})
     :render-sse        (fn [occurrence model] sse-string)
     :stream-identities {:in :app/in :out :app/out}
     :dom-id            root element id
     :add-btn-id        action button id
     :handback-btn-id   hand-back button id
     :initial-model     initial model map
     :click-input       input payload appended on click"
  [{:keys [make-vm render-sse stream-identities dom-id add-btn-id handback-btn-id
           initial-model click-input]
    :or {dom-id "app"
         add-btn-id "add-btn"
         handback-btn-id "hand-back-btn"
         stream-identities {:in :app/in :out :app/out}}}]
  (let [cfg (or (.-__DAO_STAR_MODE2__ js/window) #js {})
        notice-url (or (.-noticeUrl cfg) "/mode2/notices")
        handback-url (or (.-handbackUrl cfg) "/mode2/handback")
        vm-in (ring! 16)
        vm-out (ring! 16)
        notice (ring! 16)
        errors (ring! 16)
        {:keys [machine kernel-space semantic-template source-index]}
        (make-vm {:kernel :register :in vm-in :out vm-out})
        configured (holder-kernel/configure machine {:kernel :register
                                                     :kernel-space kernel-space
                                                     :semantic-template semantic-template})
        delegated {vm-in {:dao.stream/type :dao.stream/remote :dao.stream/identity (:in stream-identities)}
                   vm-out {:dao.stream/type :dao.stream/remote :dao.stream/identity (:out stream-identities)}}
        serve! (custody/make-delegated-serve delegated)
        state (atom {:machine configured
                     :out-cursor (lease/oldest-cursor vm-out)
                     :occurrence "occ-0"
                     :model initial-model
                     :notice notice
                     :errors errors})
        render! (fn [{:keys [occurrence model]}]
                  (let [sse (render-sse occurrence model)
                        lines (str/split-lines sse)
                        data (filter #(str/starts-with? % "data: ") lines)]
                    (apply-dom-patch! dom-id (map #(subs % 6) data))))
        _ (render! @state)
        on-click (fn [_ev]
                   (stream/append! vm-in click-input)
                   (let [stepped (holder-kernel/run (:machine @state) nil)
                         {:keys [cursor values]} (lease/drain vm-out (:out-cursor @state))
                         model (if (seq values)
                                 (assoc (last values) :mode :fat)
                                 (:model @state))
                         next-state (assoc @state
                                           :machine stepped
                                           :out-cursor cursor
                                           :occurrence "occ-1"
                                           :model model)]
                     (reset! state next-state)
                     (render! next-state)))
        notice-es (when (exists? js/EventSource)
                    (js/EventSource. notice-url))
        on-notice (fn [ev]
                    (browser/notice! notice errors ev))
        add-btn (.getElementById js/document add-btn-id)
        send-handback!
        (fn []
          (let [pack-bytes (cbor/encode
                             (holder-kernel/lift-task (:machine @state) serve! {:source-index source-index}))
                b64 (jing/bytes->base64 pack-bytes)
                payload (js/JSON.stringify #js {:pack b64
                                                :occurrence (:occurrence @state)})]
            (if (exists? (.-sendBeacon js/navigator))
              (.sendBeacon js/navigator handback-url payload)
              (js/fetch handback-url #js {:method "POST" :body payload :keepalive true}))))
        hb-btn (.getElementById js/document handback-btn-id)
        on-handback (fn [_] (send-handback!))
        teardown (fn []
                   (when add-btn (.removeEventListener add-btn "click" on-click))
                   (when hb-btn (.removeEventListener hb-btn "click" on-handback))
                   (when notice-es (.removeEventListener notice-es "dao-star-handoff" on-notice)))]
    (when add-btn (.addEventListener add-btn "click" on-click))
    (when hb-btn (.addEventListener hb-btn "click" on-handback))
    (when notice-es (.addEventListener notice-es "dao-star-handoff" on-notice))
    (.addEventListener js/window "pagehide" (fn [_]
                                              (send-handback!)
                                              (teardown)))
    (set! (.-__DAO_STAR_STATE__ js/window) state)
    (set! (.-__DAO_STAR_TEARDOWN__ js/window) teardown)
    state))
