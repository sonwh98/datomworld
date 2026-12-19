(ns dao.nao.wgpu.web-test
  (:require [cljs.test :refer [async deftest is]]
            [dao.nao.wgpu.boundary :as boundary]
            [dao.nao.wgpu.boundary-test :as fixtures]
            [dao.nao.wgpu.ledger :as ledger]
            [dao.nao.wgpu.web :as web]
            [dao.nao.wgpu.web.encode :as encode]
            [dao.stream :as stream]))


(defn- after-promises
  []
  (js/Promise. (fn [resolve _] (js/setTimeout resolve 0))))


(deftest browser-staging-returns-to-baseline-and-holds-on-unmap-failure
  (async done
         (let [facts (atom [])
               objects (atom nil)
               snapshot (atom nil)
               staging-destroys (atom 0)
               fail-unmap? (atom false)
               resolve-loss (atom nil)
               loss (js/Promise. (fn [resolve _] (reset! resolve-loss resolve)))
               device #js {:features #js [] :limits #js {}
                           :lost loss :destroy (fn [] (@resolve-loss #js {:message "closed"}))
                           :queue #js {:submit (fn [_]) :onSubmittedWorkDone (fn [] (js/Promise.resolve nil))}
                           :pushErrorScope (fn [_]) :popErrorScope (fn [] (js/Promise.resolve nil))
                           :createCommandEncoder (fn [] #js {:copyBufferToBuffer (fn [& _]) :finish (fn [] #js {})})
                           :createBuffer (fn [desc]
                                           (let [staging? (= 9 (.-usage desc))]
                                             #js {:mapAsync (fn [_] (js/Promise.resolve nil))
                                                  :getMappedRange (fn [] (js/ArrayBuffer. (.-size desc)))
                                                  :unmap (fn []
                                                           (when @fail-unmap?
                                                             (throw (js/Error. "unmap failed"))))
                                                  :destroy (fn []
                                                             (when staging? (swap! staging-destroys inc)))}))}
               gpu #js {:requestAdapter (fn []
                                          (js/Promise.resolve
                                            #js {:info #js {}
                                                 :requestDevice (fn [_] (js/Promise.resolve device))}))}
               writer (web/open-stream {:identity :device :gpu gpu
                                        :facts (reify stream/IDaoStreamWriter
                                                 (append!
                                                   [_ fact]
                                                   (swap! facts conj fact)
                                                   {:dao.stream/outcome :dao.stream/ok}))})
               source (fixtures/buffer 1 :source)
               append-command! boundary/append!
               ;; Capture the actual browser object table through the encoder seam.
               encode-copy! encode/encode-readback!
               append! (fn [c]
                         (with-redefs [boundary/append! (fn [s c]
                                                          (reset! snapshot s)
                                                          (append-command! s c))
                                       encode/encode-readback! (fn [env source staging desc]
                                                                 (reset! objects (:objects env))
                                                                 (encode-copy! env source staging desc))]
                           (is (= :dao.stream/ok (:dao.stream/outcome (stream/append! writer c))))
                           (after-promises)))
               readback-bytes (fn [] (get-in (ledger/summary (:ledger @snapshot)) [:prospective :readback]))]
           (-> (after-promises)
               (.then (fn [] (append! source)))
               (.then (fn [] (append! (fixtures/readback 2 1))))
               (.then (fn []
                        (is (= #{[1 1]} (set (keys @@objects))))
                        (is (= 1 @staging-destroys))
                        (append! (fixtures/readback 3 1))))
               (.then (fn []
                        (is (= [0 0] (readback-bytes)))
                        (is (= #{[1 1]} (set (keys @@objects))))
                        (is (= 2 @staging-destroys))
                        (reset! fail-unmap? true)
                        (append! (fixtures/readback 4 1))))
               (.then (fn [] (append! source)))
               (.then (fn []
                        (is (= [65536 0] (readback-bytes)))
                        (is (= #{[1 1] [:readback [4 0]]} (set (keys @@objects))))
                        (is (= 2 @staging-destroys))
                        (is (= [[:dao.nao.wgpu/readback-ready [2 0]]
                                [:dao.nao.wgpu/readback-ready [3 0]]
                                [:dao.nao.wgpu/readback-failed [4 0]]]
                               (->> @facts
                                    (map (juxt :dao.nao.wgpu/event :dao.nao.wgpu/request))
                                    (filter (comp #{:dao.nao.wgpu/readback-ready :dao.nao.wgpu/readback-failed} first))
                                    vec)))
                        (stream/close! writer)
                        (after-promises)))
               (.then (fn [] (is (empty? @@objects))))
               (.catch (fn [error] (is false (str error))))
               (.finally done)))))
