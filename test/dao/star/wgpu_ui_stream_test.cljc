(ns dao.star.wgpu-ui-stream-test
  (:require #?(:cljd [clojure.test :refer [deftest is]]
               :jolt [clojure.test :refer [deftest is]]
               :cljs [cljs.test :refer-macros [deftest is]]
               :clj [clojure.test :refer [deftest is]])
            [dao.gui.a11y :as a11y]
            [dao.gui.event :as event]
            [dao.gui.event.hit :as hit]
            [dao.gui.event.util :as u]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.mock :as mock]
            [dao.nao.wgpu.word :as word]
            [dao.postgraphics.geometry :as geometry]
            [dao.postgraphics.profile :as profile]
            [dao.postgraphics.world :as world]
            [dao.star.ui :as ui]
            [dao.stream :as stream]
            [dao.stream.flow :as flow]
            [dao.stream.memory-log :as log]
            [dao.stream.pipe :as pipe]
            [dao.stream.ringbuffer :as ring]
            [yang.gui :as gui]
            [yang.postgraphics.wgpu :as wgpu]
            [yang.postgraphics.wgpu.composer :as composer]
            [yang.postgraphics.wgpu.composer-flow :as cf]
            [yang.postgraphics.wgpu.draw2d :as draw2d]
            [yang.postgraphics.wgpu.scene :as scene]
            [yang.postgraphics.wgpu.text :as text]))


(def ^:private extent [144 84])
(def ^:private color-format :rgba8unorm-srgb)
(def ^:private surface :surface/ui)
(def ^:private space :space/ui)
(def ^:private caps :capabilities/draw2d)

(defn- snapshot [n]
  {:dao.gui/snapshot-version 1 :dao.star/lineage :lineage/counter
   :dao.star/occurrence (str "occ-" n) :dao.gui/tx n
   :dao.gui/state {:count n} :dao.gui/clock-policy :on-demand
   :dao.gui/actions {:counter/inc {:dao.ui/action {:action/id :counter/inc
                                                  :label "Increment" :enabled? true}}}
   :dao.gui/tree
   [:column
    [:rect {:width 8 :height 8 :color [0.1 0.1 0.1 1]}]
    [:clip {:width 110 :height 44}
     [:gui/button {:gui/id :widget/counter :node-id :btn/inc :on-tap true
                   :action/id :counter/inc :a11y/role :button :a11y/label "Increment"
                   :a11y/actions #{:activate} :width 110 :height 44
                   :gui/style {:fill [0.1 0.2 0.5 1] :radii 5}}
      [:text {:value (str "Increment " n) :font-family "monospace"
              :font-size 14 :color [1 1 1 1]}]]]]})

(defn- compile-world [snap [width height :as size]]
  (gui/compile [:gui/stack {:width width :height height :alignment :top-center}
                (:dao.gui/tree snap)]
               (select-keys snap [:dao.gui/theme]) (:dao.gui/state snap)
               {:viewport-size size :measure-text text/measure-text}
               nil {:space {:id space} :frame (:dao.gui/tx snap)
                    :world (keyword "root" (str (:dao.star/occurrence snap) "-" width "-" height))}))

(defn- pins [w]
  {:source (:dao.postgraphics/world w) :profile (:dao.postgraphics/profile w)
   :interpreter :yang.postgraphics/wgpu :capabilities caps})

(def ^:private member {:id :draw2d :dependencies [] :kind :draw2d-programs})
(def ^:private seal {:kind :seal :generation 1 :count 1})

(defn- static-ui [w items]
  (pipe/evaluate {:streams {:members items}}
                 (pipe/pipe :members (wgpu/stage 1 (pins w)) :results)))

(defn- committed-ui [w settlement]
  (let [expected (assoc (pins w) :artifacts {:draw2d (draw2d/slice-programs)})
        artifact (assoc expected :output (wgpu/address expected))
        diagnostic {:status :ok :source (:source expected)}]
    (when (and (= :complete (::flow/disposition settlement))
               (= (frequencies [[:artifact artifact] [:diagnostic diagnostic]])
                  (frequencies (:results settlement))))
      artifact)))

(defn- static-items []
  [(assoc member :generation 1) seal])

(defn- log-stream []
  (:dao.stream/handle (log/create! {:dao.stream/type log/transport-type})))

(defn- ring-stream [capacity]
  (:dao.stream/handle (ring/create! {:dao.stream/type ring/transport-type
                                     ring/capacity-key capacity})))

(defn- oldest [handle]
  (:dao.stream/cursor (stream/cursor handle stream/anchor-oldest)))

(defn- drain [handle cursor]
  (loop [cursor cursor values [] gap? false]
    (let [{:dao.stream/keys [outcome value] next-cursor :dao.stream/cursor} (stream/next handle cursor)]
      (case outcome
        :dao.stream/gap (recur next-cursor values true)
        :dao.stream/ok (recur next-cursor (conj values value) gap?)
        {:cursor cursor :values values :gap? gap?}))))

(defn- append [handle value]
  (is (= :dao.stream/ok (:dao.stream/outcome (stream/append! handle value)))))

(defn- output [outputs tag]
  (some (fn [[k value]] (when (= k tag) value)) outputs))

(defn- configure [device epoch generation size]
  (mock/execute device
                {:dao.nao.wgpu/op :dao.nao.wgpu/surface :dao.nao.wgpu/action :configure
                 :dao.nao.wgpu/epoch epoch :dao.nao.wgpu/request
                 (word/add (get-in device [:boundary :last-request]) word/one)
                 :dao.nao.wgpu/slot surface :dao.nao.wgpu/generation generation
                 :dao.nao.wgpu/extent size :dao.nao.wgpu/format color-format
                 :dao.nao.wgpu/alpha :opaque :dao.nao.wgpu/transfer :srgb}))

(defn- configured-device [epoch generation size]
  (first (configure (mock/open epoch {:surfaces {surface {:backings 2 :milestone :native-present-return}}})
                    epoch generation size)))

(defn- mock-command [boundary command]
  (let [[device trace] (mock/execute {:boundary boundary} command)]
    [(:boundary device) trace]))

(defn- mock-event [boundary fact]
  (let [[device reply] (mock/event {:boundary boundary} fact)]
    [(:boundary device) reply]))

(defn- mock-teardown [_ _] :ok)

(defn- open-composer [device]
  (cf/open {:arbiter (cf/open-arbiter {:device (:boundary device) :writer-id :writer/ui
                                       :lease (cf/device-lease-cell)
                                       :execute mock-command :event mock-event :teardown mock-teardown})}))

(defn- drive [session events]
  (cf/pump! (cf/publish-all! session events)))

(defn- normalize-fact
  "The request correlation establishes custody for failure facts that have no
   attempt or surface fields. A presented fact also carries its own binding."
  [{:keys [attempt-id epoch generation coordinate-space-id surface]}
   [correlation-epoch request slot correlation-generation]
   {event :dao.nao.wgpu/event fact-request :dao.nao.wgpu/request
    fact-epoch :dao.nao.wgpu/epoch fact-attempt :dao.nao.wgpu/attempt
    fact-slot :dao.nao.wgpu/surface fact-generation :dao.nao.wgpu/generation
    result :dao.nao.wgpu/result milestone :dao.nao.wgpu/milestone}]
  (when (and (= [epoch surface generation] [correlation-epoch slot correlation-generation])
             (= [epoch request] [fact-epoch fact-request])
             (case event
               :dao.nao.wgpu/presented (= [attempt-id surface generation] [fact-attempt fact-slot fact-generation])
               (:dao.nao.wgpu/refused :dao.nao.wgpu/execution-failed) true
               false))
    {:event :outcome :attempt-id attempt-id :epoch epoch
     :generation generation :coordinate-space-id coordinate-space-id
     :result (if (and (= :dao.nao.wgpu/presented event) (= :ok result)) :presented :failed)
     :milestone milestone}))

(defn- retire-resources! [arbiter epoch attempt-id resources]
  (cf/submit-physics! arbiter
                     {:writer-id :writer/ui :epoch epoch :tick attempt-id
                      :commands (mapv (fn [id]
                                        {:dao.nao.wgpu/op :dao.nao.wgpu/resource
                                         :dao.nao.wgpu/action :release
                                         :dao.nao.wgpu/id id})
                                      resources)}))

(defn- render [session terminal snap size generation frame]
  (let [{w :world diagnostics :diagnostics} (compile-world snap size)
        _ (is (empty? (filter #(= :error (:severity %)) diagnostics)))
        artifact (committed-ui w (static-ui w (static-items)))
        _ (is (some? artifact))
        epoch (:epoch (cf/composer-state session))
        target {:surface surface :generation generation :epoch epoch
                :capabilities caps :coordinate-space-id space}
        token (keyword "credit" (str frame))
        predicted (composer/deadline [0 0] frame)
        cutoff (composer/deadline [0 0] (dec frame))
        observation {:address :observation/ui :dao.postgraphics/world (:source artifact)}
        seeded (:session (drive session
                                [[:surface nil target] [:world nil w]
                                 [:observation nil observation] [:artifacts nil artifact]
                                 [:telemetry nil target]
                                 [:tracking nil {:coordinate-space-id space :pose :pose/ui
                                                 :sample-us cutoff :valid? true}]
                                 [:grant nil (assoc target :token token :expires-us predicted)]]))
        positions (:positions (cf/composer-state seeded))
        tick {:frame frame :anchor-us [0 0] :cutoff-us cutoff :token token
              :tails (select-keys positions [:world :observation :surface :artifacts :telemetry])
              :expected [:ui] :slots [[:ui :display]]}
        latched (drive seeded [[:cadence nil tick]
                               [:latch nil {:now-us (word/sub predicted [2000 0])
                                            :tracking-tail (:tracking positions)}]])
        selection (output (:outputs latched) :selection)
        _ (is (= (:source artifact) (:world-addr selection)))
        rendered (draw2d/lower-ui-fragment w {:segment :display :attempt-id (:attempt-id selection)
                                              :programs (get-in artifact [:artifacts :draw2d]) :format color-format})
        candidate (merge (select-keys selection [:attempt-id :epoch :generation :coordinate-space-id])
                         {:event :candidate :sample-us (get-in selection [:effective-view :sample-us])
                          :geometry (geometry/to-event-space (geometry/project w) (second size))})]
    (if (= :ok (:status rendered))
      (let [session (:session latched)
            key (get-in (cf/composer-state session) [:barrier :key])
            [provisional before] (geometry/present terminal candidate)
            admitted (drive session [[:contribution nil {:key key :producer :ui :fragments [(:fragment rendered)]}]
                                     [:admit nil {:now-us (word/sub predicted [1000 0])}]])
            dispatched (cf/dispatch! (:session admitted) (:attempt-id selection))
            _ (is (= :ok (:status dispatched)) (pr-str (select-keys dispatched [:reason :outcome])))
            outcome (some (partial normalize-fact selection (get-in dispatched [:plan :correlation]))
                          (:evidence dispatched))
            [terminal outputs] (geometry/present provisional outcome)
            arbiter (:arbiter session)
            accounting (mock/accounting {:boundary (:device @arbiter)})
            settled? (and (= :ok (:status dispatched))
                          (zero? (:in-flight accounting))
                          (not (contains? (:pending (cf/composer-state (:session dispatched)))
                                          (:attempt-id selection))))
            _ (is settled?)
            retirement (when (and settled? (seq (:resources rendered)))
                         (retire-resources! arbiter epoch (:attempt-id selection) (:resources rendered)))]
        (when (seq (:resources rendered))
          (is (= :ok (:status retirement))))
        (assoc dispatched :terminal terminal :before before :provisional provisional
               :candidate candidate :present-outcome outcome :presented (output outputs :presented)
               :resources (:resources rendered) :before-retirement accounting
               :retirement retirement :world w))
      (let [skipped (drive (:session latched)
                           [[:admit nil {:now-us (word/sub predicted [1000 0])}]])]
        (assoc rendered :terminal terminal :session (:session skipped))))))

(def ^:private output-ports [:effects :trace :pointer :keyboard :gesture :dispatch :diagnostic])

(defn- event-binding [input]
  (event/bind {:inputs {:runtime-input input}
               :outputs (zipmap output-ports (repeatedly (count output-ports) log-stream))
               :cursor (oldest input)}))

(defn- events [binding inputs]
  (reduce (fn [binding input]
            (append (get-in binding [:inputs :runtime-input]) input)
            (let [step (event/advance binding)]
              (is (= :advanced (:status step)))
              (:binding step)))
          binding inputs))

(defn- event-values [binding port]
  (let [handle (get-in binding [:outputs port])]
    (:values (drain handle (oldest handle)))))

(defn- rt [n source value]
  (u/rt n (+ u/t0 (* 1000 n)) source value))

(defn- boot-events [input frame]
  (let [{:keys [generation-id coordinate-space-id]} frame]
    (events (event-binding input)
            [(rt 0 :terminal (u/coordinate-space-change {:generation-id generation-id
                                                         :coordinate-space-id coordinate-space-id
                                                         :width (first extent) :height (second extent)}))
             (rt 1 :geometry frame)
             (rt 2 :profile (u/input-profile {:generation-id generation-id}))
             (rt 3 :subscription (assoc (u/sub-add :subscription/inc :btn/inc)
                                        :gesture/phases #{:recognized}))])))

(defn- pointer [n input-seq phase frame]
  (let [{:keys [generation-id coordinate-space-id frame-id]} frame
        {:keys [x y width height]} (get-in frame [:nodes 0 :regions 0 :bounds])]
    (rt n :pointer (u/pointer-packet {:phase phase :id :finger :input-seq input-seq
                                     :generation-id generation-id :coordinate-space-id coordinate-space-id
                                     :frame-id frame-id :x (+ x (/ width 2)) :y (+ y (/ height 2))
                                     :time-us (+ u/t0 (* 1000 n))}))))

(defn- bound-action [snapshot node-id]
  (some (fn [[_ attributes]]
          (when (and (map? attributes) (= node-id (:node-id attributes)))
            (:action/id attributes)))
        (tree-seq vector? #(filter vector? (rest %)) (:dao.gui/tree snapshot))))

(defn- invocations [binding origins]
  (into []
        (keep (fn [{:keys [event node-id]}]
                (let [{:keys [generation-id origin-frame-id gesture/kind]} event
                      origin (get origins [generation-id origin-frame-id])
                      action (get-in origin [:dao.gui/actions (bound-action origin node-id) :dao.ui/action])]
                  (when (and (= :tap kind) (:enabled? action))
                    (:input (ui/invocation
                              (assoc (select-keys origin [:dao.star/lineage :dao.star/occurrence])
                                     :dao.star/input {:action/id (:action/id action) :node-id node-id
                                                      :event/kind kind :arguments {}})))))))
        (event-values binding :dispatch)))

(defn- consume [snap input]
  (if (and (= :ok (:status (ui/invocation input)))
           (= (select-keys snap [:dao.star/lineage :dao.star/occurrence])
              (select-keys input [:dao.star/lineage :dao.star/occurrence]))
           (= {:action/id :counter/inc :node-id :btn/inc :event/kind :tap :arguments {}}
              (:dao.star/input input))
           (true? (get-in snap [:dao.gui/actions :counter/inc :dao.ui/action :enabled?])))
    (snapshot (inc (get-in snap [:dao.gui/state :count])))
    snap))

(defn- start []
  (let [topic (log-stream) input (log-stream) snap (snapshot 0)]
    (append topic (:snapshot (ui/snapshot snap)))
    (let [{[snap] :values cursor :cursor} (drain topic (oldest topic))
          frame (render (open-composer (configured-device 1 1 extent))
                        (geometry/terminal) snap extent 1 1)]
      {:topic topic :cursor cursor :input input :snap snap :frame frame})))


(deftest a1-semantic-admission
  (let [snap (snapshot 0)]
    (is (= snap (:snapshot (ui/snapshot snap))))
    (is (= snap (into {} (map (fn [[_ a v _ _]] [a v])) (ui/snapshot->datoms snap))))
    (is (= #{[[:lineage/counter "occ-0"] 0 nil]}
           (set (map (fn [[e _ _ t m]] [e t m]) (ui/snapshot->datoms snap)))))
    (is (= :ok (:status (ui/snapshot snap (snapshot 1)))))
    (is (= :non-monotonic-transaction
           (get-in (ui/snapshot snap snap) [:diagnostics 0 :reason])))
    (is (= [{:severity :error :reason :duplicate-occurrence :path [:dao.star/occurrence]}]
           (:diagnostics (ui/snapshot snap (assoc (snapshot 1) :dao.star/occurrence "occ-0")))))
    (is (= [{:severity :error :reason :invalid-predecessor :path [:dao.star/occurrence]}]
           (:diagnostics (ui/snapshot (dissoc snap :dao.star/occurrence) (snapshot 1)))))
    (doseq [value [(with-meta [:text] {:line identity})
                   (with-meta {} {:column (atom 0)})
                   (with-meta [] {:end-line ##NaN})
                   (with-meta #{} {:end-column -1})
                   (with-meta {} {:line 9007199254740992})]]
      (is (= [{:severity :error :reason :non-portable-metadata :path [:dao.gui/state :meta]}]
             (:diagnostics (ui/snapshot (assoc snap :dao.gui/state value)))))
      (is (= [{:severity :error :reason :non-portable-metadata
               :path [:dao.star/input :arguments :value :meta]}]
             (:diagnostics (ui/invocation
                             {:dao.star/lineage :lineage/counter :dao.star/occurrence "occ-0"
                              :dao.star/input {:action/id :counter/inc :node-id :btn/inc
                                               :event/kind :tap :arguments {:value value}}})))))
    (doseq [label ["0<x && x>1" "if (a<b && c>d)" "Press <enter>" "Usage: run <file>"
                   "Use @vertex fn to declare a shader entry point"]]
      (let [literal (assoc snap :dao.gui/tree (with-meta [:text {:value label}]
                                               {:line 0 :column 1 :end-line 0 :end-column 9})
                                :dao.gui/state {:label label})]
        (is (= literal (:snapshot (ui/snapshot literal))))))
    (doseq [[value path] [[{:stretch-order :filll} [:dao.gui/state :stretch-order]]
                          [[:row {:order :fil}] [:dao.gui/state 1 :order]]]]
      (is (= [{:severity :error :reason :stage-exclusion :path path}]
             (:diagnostics (ui/snapshot (assoc snap :dao.gui/state value))))))
    (doseq [value [identity (atom 0) ##NaN ##Inf ##-Inf
                   {:resource/id :resource/texture} {:dirty-rects []}
                   {:layout/bounds [1 2 3 4]} {:content "<b>hi</b>"}
                   {:css "button:hover"} [:box :derived 1 1 0] [:atlas :handle 1]
                   (with-meta [:text] {:handler identity})]]
      (let [result (ui/snapshot (assoc snap :dao.gui/theme value))]
        (is (= :refused (:status result)) (pr-str (:diagnostics result)))
        (is (= :dao.gui/theme (first (get-in result [:diagnostics 0 :path]))))))
    (let [attrs (get-in snap [:dao.gui/tree 2 2 1])]
      (is (= [:widget/counter :btn/inc :counter/inc "occ-0"]
             ((juxt :gui/id :node-id :action/id :dao.star/occurrence)
              (merge attrs (select-keys snap [:dao.star/occurrence]))))))
    (is (= :refused (:status (ui/invocation
                              {:dao.star/lineage :lineage/counter :dao.star/occurrence "occ-0"
                               :dao.star/input {:action/id :counter/inc :node-id :btn/inc
                                                :event/kind :tap :arguments {} :enabled? true}}))))))


(deftest a2-world-admission
  (let [{w :world :keys [diagnostics]} (compile-world (snapshot 0) extent)
        nodes (vals (:nodes w))]
    (is (empty? (filter #(= :error (:severity %)) diagnostics)))
    (is (= [] (world/structural-diagnostics w)))
    (is (= [] (profile/scan-negative w)))
    (is (= #{:ui/group :meta/region :vector/shape :text/paragraph} (set (map :op/kind nodes))))
    (is (= [:btn/inc] (keep #(get-in % [:op/meta :node-id]) nodes)))
    (is (some #(= :rounded-rect (first (:shape %))) nodes))
    (is (some :clip nodes))
    (let [result (draw2d/lower-ui-fragment
                   w {:segment :display :attempt-id [1 0] :format color-format
                      :programs (draw2d/slice-programs)})]
      (is (= :ok (:status result)) (pr-str (:diagnostics result))))))


(deftest a3-static-settlement
  (let [w (:world (compile-world (snapshot 0) extent))
        settled (static-ui w (static-items))
        partial (static-ui w (conj (static-items) (assoc member :generation 1)))
        missing (static-ui w [(assoc member :generation 1)])
        records (:results settled)
        duplicate (update settled :results conj (first records))
        extra (update settled :results conj [:diagnostic {:status :ok :source :other}])
        malformed (assoc-in settled [:results 0 1 :artifacts :draw2d] [])
        invalid-member (static-ui w [(assoc member :generation 1 :value :unexpected) seal])
        device (mock/open 1)]
    (is (= :complete (::flow/disposition settled)))
    (is (= :partial (::flow/disposition partial)))
    (is (= records (:results partial)))
    (is (= :complete (::flow/disposition missing)))
    (is (some? (committed-ui w (update settled :results #(vec (reverse %))))))
    (doseq [result [partial missing duplicate extra malformed invalid-member
                    (update settled :results pop)]]
      (let [artifact (committed-ui w result)
            commands (when artifact (get-in artifact [:artifacts :draw2d]))
            replay (mock/replay device commands)]
        (is (nil? artifact))
        (is (empty? (:trace replay)))
        (is (= (mock/accounting device) (:accounting replay)))))))


(deftest a4-device-custody
  (let [{{:keys [session plan evidence before presented terminal] :as first-frame} :frame} (start)
        commands (:commands plan)
        arbiter (:arbiter session)
        first-residency (mock/accounting {:boundary (:device @arbiter)})
        next-frame (render session terminal (snapshot 1) extent 1 2)
        before-close (mock/accounting {:boundary (:device @arbiter)})
        closed (cf/close! (:session next-frame))
        after-close (mock/accounting {:boundary (:device @arbiter)})]
    (is (= #{:dao.nao.wgpu/program :dao.nao.wgpu/resource :dao.nao.wgpu/pass}
           (set (map :dao.nao.wgpu/op commands))))
    (is (every? command/valid? commands))
    (is (= (set (map :dao.nao.wgpu/request commands))
           (set (keep :dao.nao.wgpu/request evidence))))
    (is (empty? (filter #(= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %)) evidence)))
    (is (empty? before))
    (is (= :dao.terminal/presented-geometry (:message/kind presented)))
    (is (= 1 (get-in next-frame [:presented :frame-id])))
    (doseq [{:keys [resources before-retirement retirement]} [first-frame next-frame]]
      (is (pos? (count resources)))
      (is (= (count resources) (:resources before-retirement)
             (count (get-in retirement [:receipt :requests]))))
      (is (= :ok (:status retirement))))
    (is (= 0 (:resources first-residency) (:resources before-close)))
    (is (= (select-keys first-residency [:backings :prospective])
           (select-keys before-close [:backings :prospective])))
    (is (= ::flow/ok (:outcome closed)))
    (is (= :proven (get-in closed [:device :teardown])))
    (is (= {:resources 0 :surfaces 0 :in-flight 0 :backings 0}
           (select-keys after-close [:resources :surfaces :in-flight :backings])))
    (is (every? word/zero? (vals (:prospective after-close))))))


(deftest a5-provisional-presentation
  (let [{:keys [frame]} (start)
        {:keys [session terminal candidate present-outcome before provisional presented plan]} frame
        [early waiting] (geometry/present (geometry/terminal) present-outcome)
        [joined outputs] (geometry/present early candidate)
        next-candidate (assoc candidate :attempt-id [2 0])
        [pending _] (geometry/present terminal next-candidate)
        selection (assoc (:selection plan) :attempt-id [2 0])
        boundary (:device @(:arbiter session))
        failure-plan (composer/link boundary
                                    {:epoch 1 :surface surface :generation 1 :selection selection
                                     :steps [{:kind :render
                                              :colors [{:target :surface :load :clear :store :store
                                                        :clear [0 0 0 1]}]
                                              :ops []}]})
        correlation (:correlation failure-plan)
        pass (peek (:commands failure-plan))]
    (is (empty? before))
    (is (nil? (:active provisional)))
    (is (empty? waiting))
    (is (= terminal joined))
    (is (= presented (output outputs :presented)))
    (doseq [[options event-kind] [[{:presentation-reason :outdated} :dao.nao.wgpu/presented]
                                  [{:submit :validation-failed} :dao.nao.wgpu/refused]]]
      (let [[_ trace] (mock/execute {:boundary boundary} pass options)
            fact (some #(when (= event-kind (:dao.nao.wgpu/event %)) %) (mapcat :facts trace))
            outcome (normalize-fact selection correlation fact)
            [unchanged out] (geometry/present pending outcome)]
        (is (some? fact))
        (is (nil? (normalize-fact selection correlation (assoc fact :dao.nao.wgpu/request [98 0]))))
        (is (= :failed (:result outcome)))
        (is (= terminal unchanged))
        (is (= [[:dropped {:attempt-id [2 0] :reason :failed}]] out))))
    (let [[unchanged out] (geometry/present pending (assoc present-outcome :attempt-id [2 0]
                                                           :coordinate-space-id :space/other))]
      (is (= terminal unchanged))
      (is (= :binding-mismatch (:reason (output out :dropped)))))
    (cf/close! session)))


(defn- publish-successor [topic previous accepted]
  (append topic (:snapshot (ui/snapshot previous accepted))))

(defn- origin [frame snap]
  [[(:generation-id frame) (:frame-id frame)] snap])

(deftest a6-round-trip-interaction
  (let [{:keys [snap frame topic cursor input]} (start)
        shown (:presented frame)
        binding (events (boot-events (ring-stream 16) shown)
                        [(pointer 4 0 :down shown) (pointer 5 1 :up shown)])
        commands (invocations binding (into {} [(origin shown snap)]))
        _ (doseq [command commands] (append input command))
        {:keys [values] :as observed} (drain input (oldest input))
        next-snap (reduce consume snap values)
        _ (publish-successor topic snap next-snap)
        next-frame (render (:session frame) (:terminal frame)
                           (first (:values (drain topic cursor)))
                           extent 1 2)]
    (is (= 1 (count values)))
    (is (= "occ-0" (:dao.star/occurrence (first values))))
    (is (= [{:count 0} {:count 1}] (mapv :dao.gui/state [snap next-snap])))
    (is (= "occ-1" (:dao.star/occurrence next-snap)))
    (is (= 1 (get-in next-frame [:presented :frame-id])))
    (append input (first values))
    (is (= next-snap (reduce consume next-snap (:values (drain input (:cursor observed))))))
    (cf/close! (:session next-frame))))


(deftest a7-stale-capture-isolation
  (let [{:keys [snap frame topic cursor]} (start)
        shown (:presented frame)
        down (events (boot-events (ring-stream 16) shown) [(pointer 4 0 :down shown)])
        successor (snapshot 1)
        _ (publish-successor topic snap successor)
        retained (first (:values (drain topic cursor)))
        next-frame (render (:session frame) (:terminal frame) retained extent 1 2)
        next-shown (:presented next-frame)
        up (events down [(rt 5 :geometry next-shown) (pointer 6 1 :up next-shown)])
        dispatches (event-values up :dispatch)
        actions (invocations up (into {} [(origin shown snap) (origin next-shown retained)]))]
    (is (= [[0 1]] (mapv (comp (juxt :origin-frame-id :observed-frame-id) :event) dispatches)))
    (is (= ["occ-0"] (mapv :dao.star/occurrence actions)))
    (is (= retained (reduce consume retained actions)))
    (is (= {:count 1} (:dao.gui/state retained)))
    (cf/close! (:session next-frame))))


(defn- transformed-world [transform clip]
  {:dao.postgraphics/world :root/geometry
   :space {:id space :origin :top-left :extent [200 200]}
   :roots [:transform]
   :nodes (cond-> {:transform {:id :transform :op/kind :ui/group :transform transform
                               :children [[:root/geometry :region]]}
                   :region {:id :region :op/kind :meta/region :rect [0 0 20 10]
                            :op/meta {:node-id :btn/inc}}}
            clip (assoc-in [:transform :clip] clip))})

(defn- affine-region [{:keys [inverse local] :as region}]
  (if inverse
    (let [[x y] local
          {a :m00 b :m01 c :m10 d :m11 :keys [tx ty]} (scene/matrix4->affine inverse)]
      (assoc region :inv-affine [a b c d (- tx x) (- ty y)]))
    region))

(deftest a8-geometry-parity
  (doseq [[transform p]
          [[[:translate 40 60] [44 63]]
           [[:affine 0 -1 1 0 40 60] [37 64]]
           [[:affine 1 2 0 1 40 60] [50 63]]
           [[:affine 2 0 0 4 40 60] [48 72]]]]
    (let [projected (geometry/to-event-space (geometry/project (transformed-world transform nil)) 200)
          region (get-in projected [:regions :btn/inc :regions 0])
          [x y] p]
      (is (= {:x 4.0 :y 3.0}
             (hit/apply-local (hit/resolve-local-map (affine-region region)) x (- 200 y))))))
  (let [w (assoc-in (transformed-world [:translate 40 60] [:rect [2 1 6 5]])
                    [:nodes :region :rect] [1 2 20 10])
        region (get-in (geometry/to-event-space (geometry/project w) 200) [:regions :btn/inc :regions 0])]
    (is (= {:x 42.0 :y 134.0 :width 6.0 :height 4.0} (:bounds region)))
    (is (= {:x 3.0 :y 1.0} (hit/apply-local (hit/resolve-local-map (affine-region region)) 44 137)))
    (let [clipped (transformed-world [:translate 40 60] [:rect [90 90 1 1]])]
      (is (empty? (:regions (geometry/project clipped))))))
  (let [matrix (assoc (scene/identity-mat4) 3 0.25)
        w (transformed-world (into [:matrix16] matrix) nil)
        region (get-in (geometry/to-event-space (geometry/project w) 200) [:regions :btn/inc :regions 0])
        {:keys [x y]} (hit/apply-local (hit/resolve-local-map region) 2 198.5)]
    (is (nil? (:inverse region)))
    (is (= :homography (:kind (hit/resolve-local-map region))))
    (is (< (scene/mabs (- x 4.0)) 1.0e-9))
    (is (< (scene/mabs (- y 3.0)) 1.0e-9))))


(deftest a9-independent-observation
  (let [{:keys [topic cursor snap frame]} (start)
        successor (snapshot 1)
        _ (publish-successor topic snap successor)
        visual (drain topic cursor)
        passive (drain topic (oldest topic))
        next-frame (render (:session frame) (:terminal frame) (first (:values visual)) extent 1 2)
        button (first (a11y/accessibility-tree (:presented next-frame)))]
    (is (= [successor] (:values visual)))
    (is (= [snap successor] (:values passive)))
    (is (= {:node-id :btn/inc :role :button :label "Increment"}
           (select-keys button [:node-id :role :label])))
    (is (= (:bounds button) (get-in next-frame [:presented :nodes 0 :regions 0 :bounds])))
    (is (= 1 (get-in next-frame [:presented :frame-id])))
    (let [shown (:presented next-frame)
          bound (boot-events (log-stream) shown)
          focused (events bound [(rt 4 :subscription {:subscription/op :focus/set
                                                     :focus/id :focus/inc :node-id :btn/inc})
                                 (rt 5 :subscription {:subscription/op :ime/set-rect
                                                     :focus/id :focus/inc :rect [11 22 1 14]})])]
      (is (= event/output-destinations output-ports))
      (is (= [:dao.gui.event/focus-request :dao.gui.event/ime-rect-request]
             (mapv :effect/kind (event-values focused :effects))))
      (is (= [] (event-values focused :dispatch))))
    (cf/close! (:session next-frame))))


(deftest a10-channel-specific-gap-handling
  (let [topic (ring-stream 2)
        before (oldest topic)
        initial (snapshot 0)]
    (doseq [n (range 4)] (append topic (snapshot n)))
    (is (= :dao.stream/gap (:dao.stream/outcome (stream/next topic before))))
    (let [{:keys [gap? values]} (drain topic before)
          adoption (ui/snapshot initial (peek values))]
      (is gap?)
      (is (= [(snapshot 2) (snapshot 3)] values))
      (is (= (snapshot 3) (:snapshot adoption)))
      (let [adopted (render (open-composer (configured-device 1 1 extent))
                            (geometry/terminal) (:snapshot adoption) extent 1 1)]
        (is (= 3 (get-in adopted [:world :frame])))
        (is (= 0 (get-in adopted [:presented :frame-id])))
        (cf/close! (:session adopted)))))
  (let [{:keys [snap frame]} (start)
        shown (:presented frame)
        input (ring-stream 8)
        booted (boot-events input shown)
        recognized (events booted [(pointer 4 0 :down shown) (pointer 5 1 :up shown)
                                    (pointer 6 2 :down shown)])
        _ (doseq [n (range 7 17)] (append input (pointer n (- n 4) :move shown)))
        pending (event/advance recognized)
        loss (rt 17 :terminal {:message/kind :dao.terminal/input-loss
                               :generation-id (:generation-id shown)
                               :after-input-seq 2 :before-input-seq 13
                               :affected-pointer-ids #{:finger} :reason :stream-capacity})
        after-loss (event/recover-input-gap (:binding pending)
                                           (:dao.stream/cursor (stream/cursor input stream/anchor-newest))
                                           loss)
        flushed (:binding (event/advance after-loss))
        actions (invocations flushed (into {} [(origin shown snap)]))]
    (is (= :input-gap (:status pending)))
    (is (empty? (get-in flushed [:state :pointers])))
    (is (some #(= [:cancelled :input-loss] ((juxt :decision :cause) %))
              (event-values flushed :trace)))
    (is (= ["occ-0"] (mapv :dao.star/occurrence actions)))
    (is (= (snapshot 1) (reduce consume snap actions)))
    (cf/close! (:session frame))))


(defn- resize-device! [arbiter generation size]
  (cf/submit-physics! arbiter
                     {:writer-id :writer/ui :epoch (:epoch @arbiter) :tick generation
                      :commands [{:dao.nao.wgpu/op :dao.nao.wgpu/surface
                                  :dao.nao.wgpu/action :configure
                                  :dao.nao.wgpu/slot surface :dao.nao.wgpu/generation generation
                                  :dao.nao.wgpu/extent size :dao.nao.wgpu/format color-format
                                  :dao.nao.wgpu/alpha :opaque :dao.nao.wgpu/transfer :srgb}]}))

(deftest a11-resize-and-recovery
  (let [{:keys [snap frame topic cursor]} (start)
        _ (publish-successor topic snap (snapshot 1))
        read (drain topic cursor)
        retained (first (:values read))
        frame1 (render (:session frame) (:terminal frame) retained extent 1 2)
        session (:session frame1)
        arbiter (:arbiter session)
        size [174 104]
        resized-device (resize-device! arbiter 2 size)
        resized (render session (:terminal frame1) retained size 2 3)
        shown (:presented resized)
        binding (events (boot-events (log-stream) shown) [(pointer 4 0 :down shown)])
        signal {:dao.nao.wgpu/event :dao.nao.wgpu/lost :dao.nao.wgpu/device :mock
                :dao.nao.wgpu/epoch 1 :dao.nao.wgpu/reason :internal}
        [lost evidence] (mock/event {:boundary (:device @arbiter)} signal)
        fact (first (:facts evidence))
        fenced (:session (drive (:session resized)
                                 [[:facts nil (assoc fact :kind :gap :reason :device-lost)]]))
        reset-message {:message/kind :dao.terminal/reset :generation-id 3}
        reset-events (events binding [(rt 5 :terminal reset-message)])
        [terminal _] (geometry/present (:terminal resized)
                                       {:event :reset :epoch 2 :generation 3 :coordinate-space-id space})]
    (is (= :ok (:status resized-device)))
    (is (= size (get-in resized [:world :space :extent])))
    (is (= 20.0 (- (get-in shown [:nodes 0 :regions 0 :bounds :y])
                   (get-in frame1 [:presented :nodes 0 :regions 0 :bounds :y]))))
    (is (= 15.0 (- (get-in shown [:nodes 0 :regions 0 :bounds :x])
                   (get-in frame1 [:presented :nodes 0 :regions 0 :bounds :x]))))
    (is (= {:count 1} (:dao.gui/state retained)))
    (is (empty? (:values (drain topic (:cursor read)))))
    (is (= 2 (:frame-id shown)))
    (is (= :dao.nao.wgpu/lost (:dao.nao.wgpu/event fact)))
    (is (= :lost (get-in lost [:boundary :status])))
    (is (true? (:frozen? (cf/stage-state fenced))))
    (is (true? (:frozen? @arbiter)))
    (is (nil? (get-in reset-events [:state :active-frame-id])))
    (is (empty? (get-in reset-events [:state :pointers])))
    (is (= #{:finger} (set (keys (get-in binding [:state :pointers])))))
    (is (empty? (get-in reset-events [:state :arenas])))
    (let [stale-up (events reset-events [(pointer 6 1 :up shown)])]
      (is (empty? (event-values stale-up :dispatch)))
      (is (= [:dao.gui.event/stale-generation-input]
             (mapv :diagnostic/kind (event-values stale-up :diagnostic)))))
    (let [recovered (cf/reconcile-session! fenced
                                           {:epoch 2 :device (:boundary (configured-device 2 3 size))})
          repainted (render (:session recovered) terminal retained size 3 1)]
      (is (= {:status :ok :epoch 2 :frozen? false} (:arbiter-result recovered)))
      (is (= {:status :ok :epoch 2 :frozen? false} (cf/confirm-recovery! arbiter 2)))
      (is (= 2 (get-in repainted [:present-outcome :epoch])))
      (is (= 3 (get-in repainted [:presented :generation-id])))
      (is (= 0 (get-in repainted [:presented :frame-id])))
      (is (= "occ-1" (:dao.star/occurrence retained)))
      (is (= 1 (get-in repainted [:world :frame])))
      (cf/close! (:session repainted)))))


(deftest a12-refusal-honesty
  (let [{:keys [frame snap]} (start)
        arbiter (get-in frame [:session :arbiter])
        request (get-in @arbiter [:device :last-request])
        unsupported (assoc (snapshot 1) :dao.gui/tree
                           [:rect {:width 18 :height 16 :color [0 1 0 1]
                                   :gui/style {:shadow {:offset [1 1] :blur-radius 2 :color [0 0 0 1]}}}])
        unsupported (assoc unsupported :dao.gui/tree
                           [:column (:dao.gui/tree unsupported)
                            [:text {:value "Ω" :font-family "monospace"}]])
        refused (render (:session frame) (:terminal frame) unsupported extent 1 2)
        w (:world (compile-world snap extent))
        node-id (some (fn [[id node]] (when (= :vector/shape (:op/kind node)) id)) (:nodes w))
        options {:segment :display :attempt-id [9 0] :format color-format
                 :programs (draw2d/slice-programs)}
        effect (draw2d/lower-ui-fragment (assoc-in w [:nodes node-id :shadow] {:kind :drop}) options)]
    (is (= :refused (:status refused)) (pr-str (:diagnostics refused)))
    (is (seq (:diagnostics refused)))
    (is (= :unsupported-ui-field (:reason effect)))
    (is (= :shadow (get-in effect [:diagnostics 0 :evidence :field])))
    (is (nil? (:fragment effect)))
    (is (= request (get-in @arbiter [:device :last-request])))
    (is (= (:terminal frame) (:terminal refused)))
    (is (= 0 (get-in refused [:terminal :active :frame-id])))
    (cf/close! (:session refused))))
