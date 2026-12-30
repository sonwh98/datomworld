(ns dao.star.dual-peer-test
  (:require #?(:cljd [cljd.test :refer [deftest is]]
               :jolt [clojure.test :refer [deftest is]]
               :cljs [cljs.test :refer-macros [deftest is]]
               :clj [clojure.test :refer [deftest is]])
            [clojure.string :as str]
            [dao.star.dual-peer :as dual]
            [dao.star.ui :as ui]
            [dao.stream :as stream]
            [yang.clojure :as clj]
            [yang.html :as html]))


(def ^:private inspector-tab (str "stage1/" (pr-str [:workspace :tab :inspector])))
(def ^:private actions [[:increment :activate nil]
                        [inspector-tab :activate nil]
                        [:item-name :text-commit "New notes"]])

(defn- gpu-input [session [node kind text]]
  (let [gpu (get-in session [:peers :gpu])
        {:keys [x y width height]} (get-in gpu [:geometry :regions node :regions 0 :bounds])]
    (when x
      (dual/gpu-input (:snapshot session) gpu
                      {:position [(+ x (/ width 2)) (+ y (/ height 2))]
                       :kind kind :text text}))))

(defn- html-request [session [node kind text]]
  {:http/method :post
   :http/path (html/action-url (get-in session [:snapshot :dao.star/occurrence]) node
                               (when (= kind :text-commit) :text-commit))
   :http/headers {"content-type" "application/json"}
   :http/body (html/encode-json (if text {"value" text} {}))})

(defn- run-actions [session peers]
  (reduce (fn [history [peer action]]
            (let [session (last history)
                  input (case peer
                          :gpu (gpu-input session action)
                          :html (:input (dual/html-input session (html-request session action))))
                  result (dual/step-dual-peer session input)]
              (is (= :ok (:status result)) (pr-str [peer action input]))
              (conj history (:session result))))
          [session] (map vector peers actions)))

(defn- visible [session]
  [(:snapshot session) (:datoms session)
   (get-in session [:peers :gpu])
   (select-keys (get-in session [:peers :html]) [:document :sse :signals :effects])])

(defn- vertex-data [session]
  (->> (get-in session [:peers :gpu :fragment :setup])
       (filter #(contains? (:dao.nao.wgpu/usage %) :vertex))
       (mapv :dao.nao.wgpu/data)))

(deftest polyglot-transition-compiles-to-the-same-uast
  (let [clojure-transition
        (clj/compile
          '(fn [tx n tab name inc select rename next_tab next_name]
             (conj (conj (conj (conj [] (+ tx 1))
                               (if inc (+ n 1) n))
                         (if select next_tab tab))
                   (if rename next_name name))))]
    (is (= (dissoc clojure-transition :tail?) (dual/python-transition-uast)))))

(deftest dual-peer-lifecycle
  (let [booted (dual/boot)
        [_ incremented switched renamed] (run-actions booted [:gpu :html :html])
        html (get-in renamed [:peers :html])
        initial-ui (stream/next (:output renamed)
                                (:dao.stream/cursor (stream/cursor (:output renamed) :dao.stream/oldest)))]
    (is (= [0.16 0.26 0.38 1] (get-in booted [:snapshot :dao.gui/theme :palette :primary])))
    (is (= :next (get-in booted [:machine :wait-set 0 :reason])))
    (is (= (:snapshot booted) (get-in initial-ui [:dao.stream/value :dao.star/ui])))
    (is (= [0 1 2 3] (mapv #(get-in % [:snapshot :dao.gui/tx])
                           [booted incremented switched renamed])))
    (is (= 1 (get-in incremented [:snapshot :dao.gui/state :counter])))
    (is (= :inspector (get-in switched [:snapshot :dao.gui/state :tab])))
    (is (= "New notes" (get-in renamed [:snapshot :dao.gui/state :item-name])))
    (is (= (ui/snapshot->datoms (:snapshot renamed)) (:datoms renamed)))
    (is (= 1.25 (get-in renamed [:peers :gpu :physical-placements :dpi-scale])))
    (is (seq (get-in renamed [:peers :gpu :geometry :regions :item-name :regions])))
    (is (seq (vertex-data renamed)))
    (is (not= (vertex-data switched) (vertex-data renamed)))
    (is (str/includes? (:document html) "<!DOCTYPE html>"))
    (is (str/includes? (:document html) "New notes"))
    (is (str/includes? (:sse html) "event: datastar-patch-elements"))
    (is (str/includes? (:sse html) "event: datastar-patch-signals"))
    (is (str/includes? (:sse html) "New notes"))
    (is (some #{"New notes"} (vals (:signals html))))))

(deftest identical-peer-input-and-history
  (let [initial (dual/boot)
        gpu (run-actions initial (repeat :gpu))
        html (run-actions initial (repeat :html))
        mixed (run-actions initial [:gpu :html :gpu])]
    (doseq [[s action] (map vector gpu actions)]
      (let [a (gpu-input s action)
            b (dual/html-input s (html-request s action))]
        (is (= 200 (get-in b [:response :http/status])))
        (is (= :ok (:status (ui/invocation a))))
        (is (= a (:input b)))))
    (is (= (mapv visible gpu) (mapv visible html) (mapv visible mixed)))))

(deftest parked-mode-two-checkpoint-and-replay
  (let [[_ _ checkpointed] (run-actions (dual/boot) [:gpu :html])
        checkpoint (dual/checkpoint checkpointed)
        fresh (dual/resume checkpointed checkpoint)
        action (last actions)
        uninterrupted (:session (dual/step-dual-peer checkpointed (gpu-input checkpointed action)))]
    (is (seq (:bytes checkpoint)))
    (is (not= (get-in checkpointed [:machine :capability-secret])
              (get-in fresh [:machine :capability-secret])))
    (is (= :next (get-in fresh [:machine :wait-set 0 :reason])))
    (is (= (visible checkpointed) (visible fresh)))
    (doseq [input [(gpu-input fresh action)
                   (:input (dual/html-input fresh (html-request fresh action)))]]
      (let [result (dual/step-dual-peer fresh input)]
        (is (= :ok (:status result)))
        (is (= (visible uninterrupted) (visible (:session result))))))))

(deftest rejects-malformed-and-racing-stale-input
  (let [session (dual/boot)
        click (first actions)
        request (html-request session click)
        gpu (gpu-input session click)
        html (:input (dual/html-input session request))]
    (is (= gpu html))
    (doseq [bad [nil {} (assoc-in gpu [:dao.star/input :arguments] [])
                 (assoc-in gpu [:dao.star/input :action/id] :inspector/rename)]]
      (is (= {:status :refused :session session} (dual/step-dual-peer session bad))))
    (doseq [[winner delayed] [[gpu html] [html gpu]]]
      (let [accepted (dual/step-dual-peer session winner)
            successor (:session accepted)
            stale (dual/html-input successor request)]
        (is (= :ok (:status accepted)))
        (is (= 409 (get-in stale [:response :http/status])))
        (is (nil? (:input stale)))
        (is (= {:status :refused :session successor}
               (dual/step-dual-peer successor delayed)))
        (is (= 1 (get-in successor [:snapshot :dao.gui/tx])))))))

(def ^:private handoff-header
  {:yin.k/occurrence "1227ec57-33a3-4d4b-880f-325ab0a53a4e"
   :yin.k/arbitration {:dao.stream/identity "dual-peer-authority"
                       :dao.stream/descriptor {:dao.stream/type :remote :peer "authority"}}
   :yin.k/next-op-seq 0 :yin.k/enrolled #{}})

(defn- grant-options [checkpoint]
  ;; A synthetic authority reading drives the actual exclusive UCF lowerer.
  (let [occurrence (:yin.k/occurrence handoff-header)
        lease "lease-1"
        holder "remote-holder"]
    {:protection {:dao.star/input :at-least-once :dao.star/ui :at-least-once}
     :grant {:checkpoint (:address checkpoint)
             :dao.lease/lease lease :dao.lease/holder holder
             :tenure {:live true :now 1 :bound 10}
             :evidence {:yin.k/status :yin.k/ready
                        :yin.k/binding {:yin.k/occurrence occurrence :dao.lease/lease lease
                                        :dao.lease/holder holder :yin.k/epoch 0
                                        :yin.k/transaction {:yin.k/arbitration "dual-peer-authority"}}
                        :yin.k/prefix {:yin.k/occurrence occurrence :dao.lease/lease lease
                                       :yin.k/frontier 0 :yin.k/inputs []}
                        :yin.k/enrolled #{}}}}))

(deftest exclusive-handoff-keeps-observers-and-fences-the-old-holder
  (let [{:keys [session effects]}
        (dual/subscribe-html (dual/boot)
                             {:http/method :get :http/path "/s/occ-0" :http/exchange :browser})
        input (gpu-input session (first actions))
        {:keys [checkpoint] exporting :session status :status}
        (dual/begin-handoff session handoff-header)
        opts (grant-options checkpoint)
        handed (dual/finish-handoff exporting opts)
        queued (dual/step-dual-peer exporting input)
        resumed (dual/finish-handoff (:session queued) opts)
        uninterrupted (dual/step-dual-peer session input)
        successor (:session resumed)
        chunks (get-in successor [:peers :html :effects])]
    (is (= [:http/head :http/chunk] (mapv :http/effect effects)))
    (is (= :ok status))
    (is (= :exporting (get-in exporting [:machine :yin.k/gate])))
    (is (= (visible session) (visible exporting)))
    (is (= :ok (:status handed)))
    (is (= :refused (:status (dual/step-dual-peer (:session handed) (:holder session) input))))
    (is (= :ok (:status (dual/step-dual-peer (:session handed) input))))
    (is (= :queued (:status queued)))
    (is (= (visible session) (visible (:session queued))))
    (is (= :ok (:status resumed)))
    (is (= (visible (:session uninterrupted)) (visible successor)))
    (is (= "remote-holder" (get-in successor [:machine :yin.k/custody :dao.lease/holder])))
    (is (= [:http/chunk] (mapv :http/effect chunks)))
    (is (= [:browser] (mapv :http/exchange chunks)))
    (is (str/includes? (:http/body (first chunks)) "data-dao-slot=\"k:inspector-preview\""))
    (is (str/includes? (:http/body (first chunks)) "data-ignore-morph"))))

(deftest handoff-refusal-and-recovery
  (let [session (dual/boot)
        {:keys [checkpoint] exporting :session} (dual/begin-handoff session handoff-header)
        opts (grant-options checkpoint)
        input (:input (dual/html-input session (html-request session (first actions))))
        queued (:session (dual/step-dual-peer exporting input))
        lost (dual/abort-handoff queued [{}] nil)
        refused (dual/finish-handoff queued (assoc-in opts [:grant :tenure :live] false))
        missing (dual/finish-handoff queued (assoc opts :available-streams #{:dao.star/input}))
        restored (dual/finish-handoff (:session lost) opts)
        aborted (dual/abort-handoff queued [{:append :dao.stream/refused}] nil)
        uninterrupted (:session (dual/step-dual-peer session input))]
    (is (= :offer-possibly-accepted (get-in lost [:diagnostic :yin.k/reason])))
    (is (= :yin.k/not-holder (get-in refused [:diagnostic :yin.k/status])))
    (is (= :yin.k/unsatisfied (get-in missing [:diagnostic :yin.k/status])))
    (doseq [result [lost refused missing]]
      (is (= :refused (:status result)))
      (is (= queued (:session result))))
    (doseq [result [restored aborted]]
      (is (= :ok (:status result)))
      (is (= (visible uninterrupted) (visible (:session result)))))))
