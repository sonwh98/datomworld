(ns dao.star.dual-peer
  "A local, immutable composition of a parked yin.vm application and two
   observers of its semantic UI stream."
  (:require [clojure.walk :as walk]
            [dao.await :as await]
            [dao.gui.event.hit :as hit]
            [dao.jing :as jing]
            [dao.jing.cbor :as cbor]
            [dao.postgraphics.geometry :as geometry]
            [dao.star.ui :as ui]
            [dao.stream :as stream]
            [yang.clojure :as clj]
            [yang.core.uast :as uast]
            [yang.gui :as gui]
            [yang.gui.stage1 :as stage1]
            [yang.html.router :as router]
            [yang.postgraphics.wgpu :as wgpu]
            [yang.postgraphics.wgpu.draw2d :as draw2d]
            [yang.postgraphics.wgpu.text :as text]
            [yin.vm :as vm]
            [yin.vm.data :as data]
            [yin.vm.engine :as engine]
            [yin.vm.integer :as integer]
            [yin.vm.module :as module]
            [yin.vm.semantic :as semantic]
            [yin.vm.semantic.code :as code]
            [yin.vm.semantic.linearize :as linearize]
            [yin.vm.ucf.holder.export :as export]
            [yin.vm.ucf.rows :as rows]))


(def ^:private lineage "dual-peer")
(def ^:private viewport [400 260])
(def ^:private mount :inspector-preview)
;; Float literals in the VM are addressed float64 carriers. The UI stream's
;; portable domain uses host numbers, so unwrap at this publication boundary.
(def ^:private theme {:palette {:primary ['(data/float-value 0.16)
                                          '(data/float-value 0.26)
                                          '(data/float-value 0.38) 1]}})

(defn- tab-node [tab]
  (str "stage1/" (pr-str [:workspace :tab tab])))

(def ^:private actions
  {:counter/increment {:action/id :counter/increment}
   :gui.tab/select {:action/id :gui.tab/select}
   :inspector/rename {:action/id :inspector/rename}})

(defn- stage-one-tree [tab]
  [:gui/border-pane
   {:width 400 :height 260
    :north [:gui/row {:gap 8}
            [:gui/text {:value "Workspace" :font-size 20}]
            [:gui/stack {:node-id mount :width 32 :height 24 :summary "GPU preview"}]]
    :center
    [:gui/tab-pane
     {:node-id :workspace :active-tab tab
      :tabs [{:id :counter :label "Counter"
              :content [:gui/column {:gap 8}
                        [:gui/button {:node-id :increment :action/id :counter/increment
                                      :on-tap true :width 140 :height 36
                                      :gui/style {:fill :primary}}
                         [:gui/text {:value 'counter-label :font-size 14}]]]}
             {:id :inspector :label "Inspector"
              :content [:gui/column {:gap 8}
                        [:gui/text {:value "Item name"}]
                        [:gui/text-input {:node-id :item-name :gui/id :item-name
                                          :action/id :inspector/rename
                                          :a11y/label "Item name"
                                          :width 220 :height 36 :value 'item-name}]
                        [:gui/list {:width 220 :height 48 :row-height 24
                                    :selection-model (stage1/list-selection-model [:item])}
                         [:gui/text {:row/id :item :value 'item-name}]]]}]}]}])

(defn- tree-template [tab]
  (walk/postwalk (fn [node]
                   (if (and (vector? node)
                            (#{:gui/text :gui/text-input} (first node)))
                     (assoc-in node [1 :font-family] "monospace")
                     node))
                 (:tree (stage1/expand (stage-one-tree tab)))))

(def python-source
  (str "advance = lambda tx, n, tab, name, inc, select, rename, next_tab, next_name: ("
       "tx + 1, n + 1 if inc else n, next_tab if select else tab, "
       "next_name if rename else name)\n"))

(def ^:private python-lambda
  ;; Precompiled lambda body from yang.python.antlr.lower/lower-module-body.
  ;; The s-expression is a readable encoding of the frontend's UAST nodes.
  (uast/sexp->uast
    '(fn [tx n tab name inc select rename next_tab next_name]
       (py/tuple
         (py/vconj
           (py/vconj
             (py/vconj
               (py/vconj [] (py/add (py/local-get tx {:py/str "tx"}) 1))
               (if (py/truthy (py/local-get inc {:py/str "inc"}))
                 (py/add (py/local-get n {:py/str "n"}) 1)
                 (py/local-get n {:py/str "n"})))
             (if (py/truthy (py/local-get select {:py/str "select"}))
               (py/local-get next_tab {:py/str "next_tab"})
               (py/local-get tab {:py/str "tab"})))
           (if (py/truthy (py/local-get rename {:py/str "rename"}))
             (py/local-get next_name {:py/str "next_name"})
             (py/local-get name {:py/str "name"})))))))

(defn python-transition-uast
  "Link the Python transition for the application's typed call site."
  []
  ;; Specialize the frontend's calling convention at this typed call site:
  ;; immutable bound locals, boolean tests, bounded ints, and a value tuple.
  (->> python-lambda
       (walk/postwalk
         (fn [node]
           (if (= :application (:type node))
             #_{:clj-kondo/ignore [:unresolved-namespace]}
             (case (get-in node [:operator :name])
               (py/tuple py/truthy py/local-get) (first (:operands node))
               py/add (assoc node :operator (uast/v '+))
               py/vconj (assoc node :operator (uast/v 'conj))
               node)
             node)))
       uast/mark-tails
       uast/annotate-call-sites))

(defn- app-source []
  (list 'do '(require 'data) '(require 'integer) '(require 'dao.await)
        (list 'let ['input-cursor '(dao.await/cursor input)
                    'advance 'python-transition]
          (list 'loop '[tx 0 counter 0 tab :counter item-name "Notes"]
                (list 'let
                      ['occurrence '(data/str-concat "occ-" (integer/format tx))
                       'counter-label '(data/str-concat "Increment (" (integer/format counter) ")")
                       'tree (list 'if '(= tab :counter)
                                   (tree-template :counter) (tree-template :inspector))
                       'snapshot {:dao.gui/snapshot-version 1
                                  :dao.star/lineage lineage :dao.star/occurrence 'occurrence
                                  :dao.gui/tx 'tx :dao.gui/tree 'tree :dao.gui/theme theme
                                  :dao.gui/state {:counter 'counter :tab 'tab :item-name 'item-name}
                                  :dao.gui/actions actions :dao.gui/clock-policy :on-demand
                                  :dao.gui/focus '(if (= tab :inspector) {:node-id :item-name} nil)}]
                      '(dao.await/>! output {:dao.star/ui snapshot})
                      '(let [event (get (dao.await/<! input-cursor) :dao.star/input)
                             action (get event :action/id)
                             arguments (get event :arguments)
                             next-state (advance tx counter tab item-name
                                                 (= action :counter/increment)
                                                 (= action :gui.tab/select)
                                                 (= action :inspector/rename)
                                                 (get arguments :tab-id)
                                                 (get arguments :text))]
                         (recur (get next-state 0) (get next-state 1)
                                (get next-state 2) (get next-state 3))))))))

(defn- compile-app []
  (let [ast (walk/postwalk
              (fn [node]
                (if (= (uast/v 'python-transition) node)
                  (python-transition-uast)
                  node))
              (clj/compile (app-source)))
        program (:vector (linearize/project ast))]
    {:program program :tree ast
     :source-index {(jing/segment-key program) #{(jing/segment-key [:yin/tree ast])}}}))

;; Append returns the successor log as an open outcome field. Only the local
;; driver calls append; the VM consumes the driver's gated acknowledgements.
(defrecord LocalLog [id log-items]
  stream/IDaoStreamDescriptor
  (descriptor [_]
    (stream/ok-result {:dao.stream/identity id
                       :dao.stream/descriptor {:dao.stream/type ::local-log
                                               :dao.stream/identity id}}))
  stream/IDaoStreamReader
  (cursor [_ anchor]
    (case anchor
      :dao.stream/oldest (stream/ok-result {:dao.stream/cursor [id 0]})
      :dao.stream/newest (stream/ok-result {:dao.stream/cursor [id (count log-items)]})
      (stream/outcome-result :dao.stream/invalid-anchor)))
  (next [_ cursor]
    (let [[source position] (when (vector? cursor) cursor)]
      (cond
        (not (and (vector? cursor) (= 2 (count cursor)) (integer? position)))
        (stream/outcome-result :dao.stream/invalid-cursor)
        (not= id source) (stream/outcome-result :dao.stream/cursor-mismatch)
        (not (<= 0 position (count log-items))) (stream/outcome-result :dao.stream/invalid-cursor)
        (= position (count log-items)) (stream/outcome-result :dao.stream/blocked)
        :else (stream/ok-result {:dao.stream/value (nth log-items position)
                                :dao.stream/cursor [id (inc position)]}))))
  stream/IDaoStreamWriter
  (append! [log value]
    (stream/ok-result {::log (update log :log-items conj value)})))

(defn- serve-local-log [log]
  (let [{:dao.stream/keys [identity descriptor]} (stream/descriptor log)]
    {:dao.stream/identity identity :dao.stream/channel descriptor}))

(defn- receiver [secret]
  (semantic/create-vm
    {:primitives vm/primitives :capability-secret secret
     :modules (-> (module/default-registry)
                  await/registry
                  data/register-data-module
                  (integer/register-integer-module {::integer/max-bits 53
                                                    ::integer/max-digits 16}))}))

(defn- require-ok [result key]
  (if (get result key)
    result
    (throw (ex-info "Dual-peer composition refused" (dissoc result :session)))))

(defn- shape-editor [{:keys [spans]}]
  ;; The editor accepts one line in the Draw2D atlas repertoire.
  (let [{value :text size :font-size} (first spans)
        {:keys [width height] :as metrics} (text/measure-text value size)
        advances (map #(text/measure-text-advance (str %) size "monospace") value)
        carets (mapv (fn [x] [x 0 1 height]) (reductions + 0.0 advances))]
    (assoc metrics
           :lines [{:range [0 (count value)] :y 0 :width width :height height}]
           :carets (into {} (map-indexed vector carets)))))

(defn project-both-peers
  "Project a published snapshot into GPU commands, hit regions, and an
   HTML router with the previous occurrence history and subscriptions."
  [session fact-log snapshot dpi-scale]
  (let [tree (-> (:dao.gui/tree snapshot)
                 stage1/expand
                 :tree
                 (stage1/resolve-theme (select-keys snapshot [:dao.gui/theme])))
        gpu-tree (walk/postwalk (fn [node]
                                 (if (and (vector? node) (= :gui/list (first node)))
                                   (let [[tag attrs & rows] node
                                         items (vec rows)]
                                     [tag (assoc attrs :item-count (count items)
                                                 :item-extent (:row-height attrs)
                                                 :render-item (fn [index] (nth items index)))])
                                   node))
                               tree)
        compiled (gui/compile gpu-tree (select-keys snapshot [:dao.gui/theme]) snapshot
                              {:viewport-size viewport :measure-text text/measure-text
                               :shape-text shape-editor}
                              nil {:dpi-scale dpi-scale :space {:id :workspace}
                                   :frame (:dao.gui/tx snapshot) :world :workspace/world})
        _ (when-let [errors (seq (filter #(= :error (:severity %)) (:diagnostics compiled)))]
            (throw (ex-info "GUI compilation refused" {:diagnostics errors})))
        world (:world compiled)
        draw (wgpu/lower-ui-fragment compiled
                                     {:segment :display :attempt-id [0 (:dao.gui/tx snapshot)]
                                      :format :rgba8unorm-srgb :programs (draw2d/slice-programs)})
        _ (when-not (= :ok (:status draw))
            (throw (ex-info "GPU lowering refused" draw)))
        html-tree (walk/postwalk (fn [node]
                                  (if (and (vector? node) (= :gui/stack (first node))
                                           (= mount (get-in node [1 :node-id])))
                                    (assoc node 0 :gui/surface)
                                    node))
                                tree)
        staged (require-ok
                 (router/stage-ui-snapshot session (assoc snapshot :dao.gui/tree html-tree)) :ok?)
        append-result (stream/append! fact-log (:pending-facts staged))
        committed (require-ok
                    (router/ack-fact-append (:session staged)
                                            (assoc append-result :append-id (:append-id staged))
                                            {})
                    :published?)
        html-session (:session committed)]
    {:fact-log (::log append-result)
     :gpu {:occurrence (:dao.star/occurrence snapshot) :mount mount
           :fragment (:fragment draw) :geometry (geometry/project world)
           :physical-placements (:physical-placements compiled)}
     :html {:session html-session :document (router/render-html-document html-session)
            :sse (router/render-sse-events html-session)
            :signals (:signals html-session) :effects (:effects committed)}}))

(defn- publish [session machine]
  (let [entry (first (:wait-set machine))
        value (:datom entry)
        admission (require-ok (ui/snapshot (:snapshot session) (:dao.star/ui value)) :snapshot)
        snapshot (:snapshot admission)
        ack (stream/append! (:output session) value)
        output (::log ack)
        emitted (stream/next output (:output-cursor session))
        machine (vm/run (engine/apply-put machine entry ack))
        cell (get-in machine [:wait-set 0 :cursor-ref :id])
        machine (if (get-in machine [:resources cell :yin.k/unminted])
                  (engine/apply-mint machine cell
                                     (:dao.stream/cursor (stream/cursor (:input session) :dao.stream/oldest)))
                  machine)
        peers (project-both-peers (:html-session session) (:fact-log session)
                                  (:dao.star/ui (:dao.stream/value emitted))
                                  (:dpi-scale session))]
    (assoc session :machine machine :output output :output-cursor (:dao.stream/cursor emitted)
           :snapshot snapshot :datoms (ui/snapshot->datoms snapshot) :peers peers
           :fact-log (:fact-log peers) :html-session (get-in peers [:html :session]))))

(defn boot
  "Run the app until it publishes its initial snapshot and parks on input."
  ([] (boot 1.25))
  ([dpi-scale]
   (let [{:keys [program source-index tree]} (compile-app)
         in (->LocalLog :dao.star/input [])
         out (->LocalLog :dao.star/ui [])
         machine (receiver "dual-peer/local")
         env {'input (engine/issue-ref machine :stream-ref :in)
              'output (engine/issue-ref machine :stream-ref :out)}
         machine (-> machine
                     (assoc :env env :free-env env :yin.k/gate :running)
                     (update :resources assoc :in in :out out)
                     (semantic/load-vector program code/contract)
                     vm/run)]
     (publish {:input in :output out :source-index source-index :source-tree tree :holder :local
               :output-cursor (:dao.stream/cursor (stream/cursor out :dao.stream/oldest))
               :fact-log (->LocalLog ::router-facts [])
               :html-session (router/init-session {:lineage lineage :viewport-size viewport
                                                   :mounted-slots #{mount}})
               :dpi-scale dpi-scale}
              machine))))

(defn- action-binding [snapshot node]
  (cond
    (= node (tab-node :counter)) [:gui.tab/select :activate {:tab-id :counter}]
    (= node (tab-node :inspector)) [:gui.tab/select :activate {:tab-id :inspector}]
    (= :counter (get-in snapshot [:dao.gui/state :tab]))
    (when (= node :increment) [:counter/increment :activate {}])
    (= node :item-name) [:inspector/rename :text-commit nil]))

(defn- invocation [snapshot node kind text]
  (let [[action event args] (action-binding snapshot node)
        arguments (if (= :text-commit event)
                    (when (and (string? text) (re-matches #"[ -~]{0,80}" text))
                      {:text text})
                    args)]
    (when (and action (= kind event) arguments)
      (assoc (select-keys snapshot [:dao.star/lineage :dao.star/occurrence])
             :dao.star/input {:action/id action :node-id node :event/kind event
                              :arguments arguments}))))

(defn gpu-input
  "Resolve a logical top-left point in a presented GPU projection. A text
   commit carries the editor's committed value alongside that point."
  [snapshot gpu {:keys [position kind text]}]
  (when (and (= (:dao.star/occurrence snapshot) (:occurrence gpu))
             (hit/finite-pair? position))
    (let [[x y] position]
      (->> (get-in gpu [:geometry :regions])
           (mapcat (fn [[node group]]
                     (when-let [input (invocation snapshot node kind text)]
                       (keep #(when (hit/region-contains? % x y) [(:paint-order %) input])
                             (:regions group)))))
           (sort-by first >)
           first second))))

(defn html-input
  "Route an HTTP observation and normalize its application action. Router
   observation metadata is local to the HTML terminal."
  [session request]
  (let [routed (router/handle-request (:html-session session) request)
        {:keys [node-id text] kind :event/kind} (get-in routed [:input :dao.star/input])
        action (case kind :gesture :activate :text-commit :text-commit nil)]
    (assoc (select-keys routed [:response :effects :diagnostics])
           :input (invocation (:snapshot session) node-id action text))))

(defn subscribe-html
  "Handle an SSE subscription request and keep the open exchange in the
   composition for subsequent snapshot publications."
  [session request]
  (let [reply (router/handle-sse-connect (:html-session session) request)]
    (assoc (select-keys reply [:response :effects :diagnostics])
           :session (assoc session :html-session (:session reply)))))

(defn- advance [session input]
  (let [in (::log (stream/append! (:input session) input))
        machine (:machine session)
        entry (first (:wait-set machine))
        cursor (get-in machine [:resources (:id (:cursor-ref entry)) :cursor])
        outcome (stream/next in cursor)]
    (publish (assoc session :input in)
             (vm/run (engine/apply-next machine entry outcome)))))

(defn step-dual-peer
  "Serialize admission of a canonical input against the current occurrence.
   Explicit holder tokens fence delayed proposals across a handoff."
  ([session input] (step-dual-peer session (:holder session) input))
  ([session holder input]
   (let [snapshot (:snapshot session)
         {:keys [node-id arguments] kind :event/kind} (:dao.star/input input)]
     (if (and (= holder (:holder session))
              (= :ok (:status (ui/invocation input)))
              (= input (invocation snapshot node-id kind (:text arguments)))
              (nil? (:queued-input session)))
       (if (:export session)
         {:status :queued :session (assoc session :queued-input input)}
         {:status :ok :input input :session (advance session input)})
       {:status :refused :session session}))))

(defn checkpoint
  "Export the parked continuation as canonical Mode 2 UCF bytes."
  [session]
  (let [pack (rows/lift-task (:machine session) serve-local-log
                             {:source-index (:source-index session)})]
    {:address (rows/pack-address pack) :bytes (jing/canonical-bytes pack)}))

(defn- lower-checkpoint [session {:keys [address bytes]} opts available-streams]
  (when-not (jing/segment-bytes-match? address bytes)
    (throw (ex-info "Invalid UCF checkpoint address" {:address address})))
  (let [logs {:dao.star/input (:input session) :dao.star/ui (:output session)}]
    (rows/lower-task
      (receiver "dual-peer/receiver") (cbor/decode bytes)
      (fn [descriptor]
        (let [id (:dao.stream/identity descriptor)
              channel (:dao.stream/channel descriptor)]
          (if-let [log (when (and (= ::local-log (:dao.stream/type channel))
                                  (= id (:dao.stream/identity channel))
                                  (contains? available-streams id))
                         (get logs id))]
            (stream/ok-result {:dao.stream/handle log})
            (stream/outcome-result :dao.stream/unavailable))))
      opts)))

(def ^:private stream-identities #{:dao.star/input :dao.star/ui})

(defn resume
  "Restore a fork checkpoint on a fresh VM while retaining both observers."
  [session checkpoint]
  (when (or (:export session) (:yin.k/custody (:machine session)))
    (throw (ex-info "Use exclusive handoff for a fenced or leased session" {})))
  (let [machine (lower-checkpoint session checkpoint {} stream-identities)
        cell (get-in machine [:wait-set 0 :cursor-ref :id])
        cursor (get-in machine [:resources cell :cursor])
        expected (:dao.stream/cursor (stream/cursor (:input session) :dao.stream/newest))]
    (when-not (= cursor expected)
      (throw (ex-info "Checkpoint is not parked at the current input tail" {})))
    (assoc session :machine (assoc machine :yin.k/gate :running))))

(defn begin-handoff
  "Fence the local writer and export with the authority's exclusive header.
   Both terminal projections remain available during the transfer."
  [session header]
  (if (nil? header)
    {:status :refused :session session}
    (let [{:keys [status machine record] :as entered} (export/enter (:machine session))]
      (if (= :ok status)
        (let [prepared (export/prepare machine record serve-local-log header (:source-index session))
              encoded (when (= :ok (:status prepared)) (export/encode machine (:record prepared)))]
          (if (= :ok (:status encoded))
            {:status :ok :checkpoint encoded
             :session (assoc session :machine machine
                             :export {:record (:record prepared) :checkpoint encoded})}
            {:status :refused :session session :diagnostic (dissoc (or encoded prepared) :record)}))
        {:status :refused :session session :diagnostic entered}))))

(defn- continue-session [session machine holder]
  (let [input (:queued-input session)
        resumed (-> session
                    (dissoc :export :queued-input)
                    (assoc :machine machine :holder holder))]
    (if input (advance resumed input) resumed)))

(defn finish-handoff
  "Admit an authority grant and reattach the same observer streams. A failed
   grant or attachment leaves the source fenced and preserves queued input."
  [session {:keys [available-streams] :or {available-streams stream-identities} :as opts}]
  (if-let [checkpoint (get-in session [:export :checkpoint])]
    (let [result (try
                   {:machine (lower-checkpoint session checkpoint (assoc opts :exclusive true)
                                               available-streams)}
                   (catch #?(:cljd Object :jolt Exception :cljs :default :clj Exception) error
                     {:diagnostic (ex-data error)}))]
      (if-let [machine (:machine result)]
        (let [custody (:yin.k/custody machine)
              holder (select-keys custody [:dao.lease/lease :dao.lease/holder :yin.k/epoch])]
          {:status :ok :session (continue-session session machine holder)})
        (assoc result :status :refused :session session)))
    {:status :refused :session session}))

(defn abort-handoff
  "Recover from an export whose offer history proves it did not land.
   Ambiguous control-channel loss leaves the writer fenced."
  [session attempts tenure]
  (let [result (export/abort (:machine session) (get-in session [:export :record]) attempts tenure)]
    (if (= :ok (:status result))
      {:status :ok :session (continue-session session (:machine result) (:holder session))}
      {:status :refused :session session :diagnostic result})))
