(ns dao.postgraphics.web-ui
  "OD-5A live browser WebGPU UI host bridging:
     :dao.star/ui snapshot
       -> yang.gui.stage1/expand & resolve-theme
       -> yang.gui/compile (with :dpi-scale -> {:world :physical-placements})
       -> dao.postgraphics.geometry/project (hit-testing)
       -> yang.postgraphics.wgpu/lower-ui-fragment (consuming :physical-placements)
       -> dao.nao.wgpu.web command submission

   Core host state transitions are 100% pure and testable in Node/CLJS without
   a real GPU or browser DOM. The thin browser adapter (`mount-web-ui!` /
   `unmount-web-ui!`) owns only one mounted instance's lifecycle handle."
  (:require [clojure.string :as str]
            [clojure.walk :as walk]
            [dao.gui.event.hit :as hit]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.web :as web]
            [dao.nao.wgpu.word :as word]
            [dao.postgraphics.geometry :as geometry]
            [dao.star.ui :as star-ui]
            [dao.stream :as stream]
            [yang.gui :as gui]
            [yang.gui.stage1 :as stage1]
            [yang.postgraphics.wgpu :as wgpu]
            [yang.postgraphics.wgpu.draw2d :as draw2d]
            [yang.postgraphics.wgpu.text :as wgpu-text]))


;; =============================================================================
;; Numeric, Diagnostic & Validation Helpers (Pure, Zero array-map)
;; =============================================================================

(def ^:private max-safe-coord 1.0e7)
(def ^:private max-preedit-chars 4096)
(def ^:private default-max-ephemeral-entries 64)
(def ^:private default-max-keys-down 64)


(defn- finite-number?
  [x]
  (and (number? x) (js/Number.isFinite (double x))))


(defn- positive-finite?
  [x]
  (and (finite-number? x) (pos? (double x))))


(defn- round-even
  "Round half-to-even to nearest integer."
  [x]
  (let [d (double x)
        f (js/Math.floor d)
        frac (- d f)]
    (cond
      (< frac 0.5) (long f)
      (> frac 0.5) (long (js/Math.ceil d))
      :else (let [fi (long f)]
              (if (even? fi) fi (inc fi))))))


(defn- round-6
  "Canonical 1e-6 ties-to-even rounding matching dao.gui.event."
  [x]
  (if (finite-number? x)
    (/ (double (round-even (* (double x) 1.0e6))) 1.0e6)
    0.0))


(defn- valid-viewport?
  [v]
  (and (vector? v)
       (= 2 (count v))
       (positive-finite? (nth v 0))
       (positive-finite? (nth v 1))
       (<= (double (nth v 0)) max-safe-coord)
       (<= (double (nth v 1)) max-safe-coord)))


(defn- valid-dpi-scale?
  [s]
  (and (positive-finite? s)
       (<= 0.25 (double s) 16.0)))


(defn- valid-surface-format?
  [fmt]
  (contains? #{:bgra8unorm :rgba8unorm} fmt))


(defn- surface->lowering-format
  [surface-format]
  (case surface-format
    :rgba8unorm :rgba8unorm-srgb
    :bgra8unorm-srgb))


(defn- physical-extent
  [[w h] dpi-scale]
  [(max 1 (round-even (* (double w) (double dpi-scale))))
   (max 1 (round-even (* (double h) (double dpi-scale))))])


(defn- diagnostic
  ([severity code reason]
   (diagnostic severity code reason [] nil))
  ([severity code reason path]
   (diagnostic severity code reason path nil))
  ([severity code reason path detail]
   (cond-> {:severity severity
            :code code
            :reason reason
            :path (vec (or path []))}
     (some? detail) (assoc :detail detail))))


(defn- result-map
  ([state]
   {:state state :inputs [] :frame nil :diagnostics []})
  ([state inputs frame diagnostics]
   {:state state
    :inputs (vec (or inputs []))
    :frame frame
    :diagnostics (vec (or diagnostics []))}))


;; =============================================================================
;; Default Text Shaping Capability for Stage 2 :gui/text-input / :gui/rich-text
;; =============================================================================

(defn- default-shape-text
  "Deterministic monospace text shaper backed by yang.postgraphics.wgpu.text so
   :gui/text-input, :gui/text-area, and :gui/rich-text compile cleanly in Node
   and browser hosts without external font I/O."
  [{:keys [spans]}]
  (let [spans (if (seq spans) spans [{:text ""}])
        first-span (first spans)
        font-size (double (or (:font-size first-span) 14.0))
        color (or (:color first-span) [1.0 1.0 1.0 1.0])
        full (apply str (map #(or (:text %) "") spans))
        chars (vec (js/Array.from full))
        n (count chars)
        measured (wgpu-text/measure-text full font-size)
        w (double (:width measured))
        h (double (:height measured))
        ascent (double (:baseline measured))
        descent (max 0.0 (- h ascent))
        cap-height (* 0.7 font-size)
        char-w (if (pos? n) (/ w (double n)) (* 0.6 font-size))
        line-carets (into {}
                          (map (fn [i] [i (round-6 (* (double i) char-w))]))
                          (range (inc n)))
        carets (into {}
                     (map (fn [i] [i [(round-6 (* (double i) char-w)) 0.0 1.0 h]]))
                     (range (inc n)))]
    {:width w
     :height h
     :ascent ascent
     :descent descent
     :cap-height cap-height
     :lines [{:range [0 n]
              :y 0.0
              :width w
              :height h
              :ascent ascent
              :descent descent
              :carets line-carets}]
     :carets carets
     :glyph-runs [{:text full
                   :font-family "monospace"
                   :font-size font-size
                   :color color}]}))


;; =============================================================================
;; OD-3A Bounded Terminal-Local Ephemeral State
;; =============================================================================

(defn- initial-ephemeral
  []
  {:hover-node-id nil
   :hover-position nil
   :hover-local-position nil
   :active-pointer nil
   :focus-node-id nil
   :focus-id nil
   :ime {:composing? false
         :preedit ""
         :selection {:start 0 :length 0}
         :node-id nil}
   :scroll-offsets {}
   :scroll-order []
   :keys-down #{}
   :input-seq 0
   :ephemeral-rev 0})


(defn- update-bounded-scroll
  "Update terminal-local 120 Hz scroll offset for target-id with strict FIFO
   eviction bounded by max-entries."
  [ephemeral target-id dx dy max-entries]
  (let [cap (max 1 (long (or max-entries default-max-ephemeral-entries)))
        prev (get-in ephemeral [:scroll-offsets target-id] {:x 0.0 :y 0.0})
        next-offset {:x (max 0.0 (round-6 (+ (double (:x prev 0.0)) (double dx))))
                     :y (max 0.0 (round-6 (+ (double (:y prev 0.0)) (double dy))))}
        order (conj (filterv #(not= % target-id) (:scroll-order ephemeral)) target-id)
        overflow (- (count order) cap)
        evicted (if (pos? overflow) (subvec order 0 overflow) [])
        kept-order (if (pos? overflow) (vec (subvec order overflow)) order)
        next-offsets (-> (:scroll-offsets ephemeral)
                         (#(apply dissoc % evicted))
                         (assoc target-id next-offset))]
    (assoc ephemeral
           :scroll-offsets next-offsets
           :scroll-order kept-order)))


(defn- clamp-preedit
  [s]
  (let [text (if (string? s) s "")]
    (if (> (count text) max-preedit-chars)
      (subs text 0 max-preedit-chars)
      text)))


(defn- cancel-ime
  [ephemeral]
  (assoc ephemeral :ime {:composing? false
                         :preedit ""
                         :selection {:start 0 :length 0}
                         :node-id nil}))


;; =============================================================================
;; OD-4 Cadence & Scheduling
;; =============================================================================

(defn- extract-cadence
  "Derive OD-4 scheduling policy from an admitted :dao.star/ui snapshot.
   :on-demand stays idle unless dirty or explicit animation/cadence is active."
  [snapshot]
  (let [policy (or (:dao.gui/clock-policy snapshot) :on-demand)
        app-state (:dao.gui/state snapshot)
        cadence-spec (when (map? app-state) (:cadence app-state))
        anim-active? (boolean (and (map? app-state)
                                   (or (:animation/active? app-state)
                                       (:cadence/active? app-state))))
        mode (cond
               (and (map? cadence-spec) (#{:vsync :hz} (:mode cadence-spec)))
               (:mode cadence-spec)

               (and (map? cadence-spec) (positive-finite? (:hz cadence-spec)))
               :hz

               (or (= :cadence policy) anim-active?)
               :vsync

               :else
               :idle)
        hz (when (and (= :hz mode)
                      (map? cadence-spec)
                      (positive-finite? (:hz cadence-spec)))
             (double (:hz cadence-spec)))
        active? (boolean (or (= :cadence policy)
                             anim-active?
                             (and (map? cadence-spec)
                                  (or (true? (:active? cadence-spec))
                                      (= :vsync (:mode cadence-spec))
                                      (some? hz)))))]
    {:policy (if active? :cadence policy)
     :mode (if active? (if hz :hz :vsync) :idle)
     :hz hz
     :active? active?
     :last-tick-ms nil}))


(defn next-cadence-action
  "Pure OD-4 scheduler query. Returns what the host driver should do next:
     {:action :idle           :reason :no-snapshot | :clean}
     {:action :render-now     :reasons #{...} :schedule :raf}
     {:action :render-cadence :mode :vsync | :hz :hz ... :schedule :raf | :timer}
     {:action :wait           :delay-ms n :mode :hz :hz ... :schedule :timer}"
  ([state]
   (next-cadence-action state nil))
  ([state now-ms]
   (let [cadence (:cadence state)]
     (cond
       (not (map? state))
       {:action :idle :reason :invalid-state}

       (nil? (:snapshot state))
       {:action :idle :reason :no-snapshot}

       (:dirty? state)
       {:action :render-now
        :reasons (:dirty-reasons state)
        :schedule :raf}

       (:active? cadence)
       (if (and (= :hz (:mode cadence)) (positive-finite? (:hz cadence)))
         (let [hz (double (:hz cadence))
               interval-ms (/ 1000.0 hz)
               last-ms (:last-tick-ms cadence)]
           (if (and (finite-number? now-ms)
                    (finite-number? last-ms)
                    (< (- (double now-ms) (double last-ms)) interval-ms))
             {:action :wait
              :delay-ms (round-6 (- interval-ms (- (double now-ms) (double last-ms))))
              :mode :hz
              :hz hz
              :schedule :timer}
             {:action :render-cadence
              :mode :hz
              :hz hz
              :schedule :timer}))
         {:action :render-cadence
          :mode :vsync
          :schedule :raf})

       :else
       {:action :idle :reason :clean}))))


;; =============================================================================
;; Pure Host State Initialization & Snapshot Ingestion (OD-1A)
;; =============================================================================

(defn init-host-state
  "Create the initial pure OD-5A browser WebGPU UI host state."
  ([] (init-host-state {}))
  ([{:keys [viewport dpi-scale surface-slot surface-format space-id epoch
            clear max-ephemeral-entries]
     :or {viewport [800 600]
          dpi-scale 1.0
          surface-slot :main
          surface-format :bgra8unorm
          space-id :space/web-ui
          epoch 1
          clear [0.0 0.0 0.0 1.0]
          max-ephemeral-entries default-max-ephemeral-entries}}]
   (let [vp (if (valid-viewport? viewport) [(double (nth viewport 0)) (double (nth viewport 1))] [800.0 600.0])
         dpr (if (valid-dpi-scale? dpi-scale) (double dpi-scale) 1.0)
         fmt (if (valid-surface-format? surface-format) surface-format :bgra8unorm)
         ep (if (and (word/u32? epoch) (pos? epoch)) epoch 1)
         cap (if (and (integer? max-ephemeral-entries) (pos? max-ephemeral-entries))
               (long max-ephemeral-entries)
               default-max-ephemeral-entries)]
     {:viewport vp
      :dpi-scale dpr
      :surface-slot (or surface-slot :main)
      :surface-format fmt
      :space-id (or space-id :space/web-ui)
      :epoch ep
      :clear clear
      :max-ephemeral-entries cap
      :surface-generation 1
      :surface-configured? false
      :snapshot nil
      :raw-snapshot nil
      :compile-cache {}
      :compiled nil
      :frame-seq 0
      :attempt-seq 0
      :request-seq 0
      :resource-generation 0
      :registered-programs #{}
      :active-resources []
      :dirty? false
      :dirty-reasons #{}
      :cadence {:policy :on-demand :mode :idle :hz nil :active? false :last-tick-ms nil}
      :ephemeral (initial-ephemeral)})))


(defn- mark-dirty
  [state reason]
  (-> state
      (assoc :dirty? true)
      (update :dirty-reasons (fnil conj #{}) reason)))


(defn- collect-tree-index
  "Extract lookup maps keyed by :node-id and :gui/id from an expanded Stage 2 tree."
  [tree]
  (let [nodes (filter #(and (vector? %) (keyword? (first %)))
                      (tree-seq vector? #(filter vector? (rest %)) tree))]
    (reduce
      (fn [acc form]
        (let [tag (first form)
              attrs (when (map? (second form)) (second form))
              node-id (or (:node-id attrs) (:gui/id attrs))
              gui-id (:gui/id attrs)]
          (cond-> acc
            (some? node-id)
            (assoc-in [:by-node-id node-id]
                      {:tag tag
                       :node-id node-id
                       :gui-id gui-id
                       :action-id (:action/id attrs)
                       :on-tap? (boolean (:on-tap attrs))
                       :disabled? (boolean (:disabled? attrs))
                       :focusable? (boolean (or (:gui/focusable attrs)
                                                (#{:gui/button :gui/text-input :gui/text-area} tag)
                                                (contains? (:a11y/states attrs) :focusable)))
                       :editable? (boolean (#{:gui/text-input :gui/text-area} tag))
                       :scrollable? (= :gui/scroll tag)
                       :focus-input-map (:focus/input-map attrs)
                       :focus-consumes-keys (:focus/consumes-keys attrs)
                       :a11y-role (:a11y/role attrs)})
            (and (some? node-id) (some? gui-id))
            (assoc-in [:node->gui-id node-id] gui-id))))
      {:by-node-id {} :node->gui-id {}}
      nodes)))


(defn ingest-ui-snapshot
  "Purely ingest a canonical :dao.star/ui snapshot (Stage 1 or Stage 2 Hiccup).
   Runs `yang.gui.stage1/expand` prior to Stage 2 admission (`dao.star.ui/snapshot`)
   so Stage 1 ergonomic containers (:gui/border-pane, :gui/split-pane, :gui/tab-pane)
   and Stage 2 forms both enter cleanly while preserving strict negative-contract
   validation (zero target leakage, monotonic tx, distinct occurrence).

   Returns `{:state next-state :inputs [] :frame nil :diagnostics [...]}`."
  [state raw-snapshot]
  (cond
    (not (map? state))
    (result-map (init-host-state) [] nil
                [(diagnostic :error ::invalid-host-state :invalid-host-state)])

    (not (map? raw-snapshot))
    (result-map state [] nil
                [(diagnostic :error ::invalid-snapshot :invalid-snapshot [])])

    (not (and (vector? (:dao.gui/tree raw-snapshot))
              (keyword? (first (:dao.gui/tree raw-snapshot)))))
    (result-map state [] nil
                [(diagnostic :error ::invalid-tree :invalid-tree [:dao.gui/tree])])

    :else
    (try
      (let [{expanded-tree :tree expand-diags :diagnostics}
            (stage1/expand (:dao.gui/tree raw-snapshot))
            stage2-candidate (if (some? expanded-tree)
                               (assoc raw-snapshot :dao.gui/tree expanded-tree)
                               raw-snapshot)
            admitted (star-ui/snapshot (:snapshot state) stage2-candidate)]
        (if (not= :ok (:status admitted))
          (result-map state [] nil (into (vec expand-diags) (:diagnostics admitted)))
          (let [snap (:snapshot admitted)
                prev-cadence (:cadence state)
                next-cadence (assoc (extract-cadence snap)
                                    :last-tick-ms (:last-tick-ms prev-cadence))
                tree-index (collect-tree-index (:dao.gui/tree snap))
                focus-from-snap (let [f (:dao.gui/focus snap)]
                                  (cond
                                    (map? f) (:node-id f)
                                    (or (keyword? f) (string? f)) f
                                    :else nil))
                ephemeral (:ephemeral state)
                focus-override? (contains? snap :dao.gui/focus)
                next-ephemeral (cond-> ephemeral
                                 focus-override?
                                 (assoc :focus-node-id focus-from-snap)
                                 (and focus-override?
                                      (get-in ephemeral [:ime :composing?])
                                      (not= focus-from-snap (get-in ephemeral [:ime :node-id])))
                                 cancel-ime)
                next-state (-> state
                               (assoc :snapshot snap
                                      :raw-snapshot raw-snapshot
                                      :tree-index tree-index
                                      :cadence next-cadence
                                      :ephemeral next-ephemeral)
                               (mark-dirty :snapshot))]
            (result-map next-state [] nil expand-diags))))
      (catch :default e
        (result-map state [] nil
                    [(diagnostic :error ::snapshot-exception :snapshot-exception []
                                 {:message (ex-message e)})])))))


;; =============================================================================
;; Stage 3 Compilation & Lowering (Pure, Layer 1 World Pure)
;; =============================================================================

(defn- apply-ephemeral-scroll-offsets
  "Overlay terminal-local OD-3A scroll offsets onto :gui/scroll nodes prior to
   Stage 3 compilation without mutating the canonical :dao.star/ui snapshot."
  [tree scroll-offsets]
  (if (empty? scroll-offsets)
    tree
    (letfn [(walk-node
              [form]
              (if-not (and (vector? form) (keyword? (first form)))
                form
                (let [tag (first form)
                      has-attrs? (map? (second form))
                      attrs (if has-attrs? (second form) {})
                      children (if has-attrs? (subvec form 2) (subvec form 1))
                      node-id (or (:node-id attrs) (:gui/id attrs))
                      delta (when (and (= :gui/scroll tag) (some? node-id))
                              (get scroll-offsets node-id))
                      attrs' (if delta
                               (let [[bx by] (or (:offset attrs) [0.0 0.0])]
                                 (assoc attrs :offset [(max 0.0 (round-6 (+ (double bx) (double (:x delta 0.0)))))
                                                       (max 0.0 (round-6 (+ (double by) (double (:y delta 0.0)))))]))
                               attrs)
                      children' (mapv walk-node children)]
                  (into [tag attrs'] children'))))]
      (walk-node tree))))


(defn- interaction-states-map
  "Build node-id -> #{:hover :active :focus-visible ...} map for stage1/resolve-theme."
  [{:keys [hover-node-id active-pointer focus-node-id]}]
  (let [pressed-id (:down-node-id active-pointer)]
    (cond-> {}
      (some? hover-node-id) (update hover-node-id (fnil conj #{}) :hover)
      (some? pressed-id) (update pressed-id (fnil conj #{}) :active :pressed)
      (some? focus-node-id) (update focus-node-id (fnil conj #{}) :focus-visible :focused))))


(defn- compile-db-with-ephemeral
  "Merge terminal-local OD-3A focus & IME provisional preedit into the compile-time
   db view for :gui/text-input/:gui/text-area without altering canonical state."
  [snapshot ephemeral tree-index]
  (let [base-db (if (map? (:dao.gui/state snapshot)) (:dao.gui/state snapshot) {})
        focus-node (:focus-node-id ephemeral)
        ime (:ime ephemeral)
        focus-gui-id (get-in tree-index [:node->gui-id focus-node] focus-node)
        ime-node (or (:node-id ime) focus-node)
        ime-gui-id (get-in tree-index [:node->gui-id ime-node] ime-node)
        with-focus (if (and (some? focus-gui-id)
                            (get-in tree-index [:by-node-id focus-node :editable?]))
                     (assoc-in base-db [:gui/state focus-gui-id :focused?] true)
                     base-db)]
    (if (and (:composing? ime)
             (some? ime-gui-id)
             (get-in tree-index [:by-node-id ime-node :editable?]))
      (let [existing-val (or (get-in with-focus [:gui/state ime-gui-id :value]) "")
            len (.-length (js/Array.from (str existing-val)))]
        (-> with-focus
            (assoc-in [:gui/state ime-gui-id :focused?] true)
            (assoc-in [:gui/state ime-gui-id :preedit]
                      {:text (:preedit ime)
                       :range [len len]})))
      with-focus)))


(defn- adapt-fragment-for-browser-surface
  "Adapt lower-ui-fragment render pass targets from sRGB-tagged lowering format
   (:rgba8unorm-srgb / :bgra8unorm-srgb) to the browser canvas surface format
   (:rgba8unorm / :bgra8unorm) required by dao.nao.wgpu.web/configure!."
  [fragment surface-format]
  (update fragment :steps
          (fn [steps]
            (mapv (fn [step]
                    (if (= :render (:kind step))
                      (update step :ops
                              (fn [ops]
                                (mapv (fn [op]
                                        (if (get-in op [:state :targets])
                                          (update-in op [:state :targets]
                                                     (fn [targets]
                                                       (mapv #(assoc % :format surface-format) targets)))
                                          op))
                                      ops)))
                      step))
                  steps))))


(defn- resolve-step-resources
  "Stamp :generation and :revision onto every resource reference inside lowered
   render pass steps so commands satisfy dao.nao.wgpu.boundary validation."
  [steps versions]
  (walk/postwalk
    (fn [x]
      (if (and (map? x) (contains? x :resource))
        (if-let [{:keys [generation revision]} (get versions (:resource x))]
          (assoc x :generation generation :revision revision)
          x)
        x))
    steps))


(defn- build-wgpu-commands
  "Convert a lowered draw2d fragment into a sequence of spec-valid
   `dao.nao.wgpu` commands ready for `dao.nao.wgpu.web` submission."
  [state fragment attempt-id phys-extent]
  (let [epoch (:epoch state)
        slot (:surface-slot state)
        surf-gen (:surface-generation state)
        surf-fmt (:surface-format state)
        adapted (adapt-fragment-for-browser-surface fragment surf-fmt)
        needs-configure? (not (:surface-configured? state))
        prior-resources (:active-resources state)
        ;; 1. Optional surface configure command on boot or resize/DPI change
        configure-cmd (when needs-configure?
                        {:dao.nao.wgpu/op :dao.nao.wgpu/surface
                         :dao.nao.wgpu/action :configure
                         :dao.nao.wgpu/slot slot
                         :dao.nao.wgpu/generation surf-gen
                         :dao.nao.wgpu/extent phys-extent
                         :dao.nao.wgpu/format surf-fmt
                         :dao.nao.wgpu/alpha :opaque
                         :dao.nao.wgpu/transfer :srgb})
        ;; 2. Deduplicate programs already registered on this device epoch
        registered (:registered-programs state)
        [setup-cmds next-registered next-res-gen versions new-resources]
        (reduce
          (fn [[cmds reg res-gen vers res-ids] cmd]
            (case (:dao.nao.wgpu/op cmd)
              :dao.nao.wgpu/program
              (let [pid (:dao.nao.wgpu/id cmd)]
                (if (contains? reg pid)
                  [cmds reg res-gen vers res-ids]
                  [(conj cmds cmd) (conj reg pid) res-gen vers res-ids]))

              :dao.nao.wgpu/resource
              (if (= :put (:dao.nao.wgpu/action cmd))
                (let [g (inc res-gen)
                      rid (:dao.nao.wgpu/id cmd)
                      rev (or (:dao.nao.wgpu/next-revision cmd) word/one)]
                  [(conj cmds cmd) reg g (assoc vers rid {:generation g :revision rev}) (conj res-ids rid)])
                [(conj cmds cmd) reg res-gen vers res-ids])

              [(conj cmds cmd) reg res-gen vers res-ids]))
          [[] registered (:resource-generation state) {} []]
          (:setup adapted))
        ;; 3. Build presenting pass command with resolved resource versions
        resolved-steps (resolve-step-resources (:steps adapted) versions)
        pass-cmd {:dao.nao.wgpu/op :dao.nao.wgpu/pass
                  :dao.nao.wgpu/surface {:slot slot :generation surf-gen}
                  :dao.nao.wgpu/present? true
                  :dao.nao.wgpu/attempt attempt-id
                  :dao.nao.wgpu/steps resolved-steps
                  :dao.nao.wgpu/uploads []}
        ;; 4. Release attempt-local resources from the previous frame
        release-cmds (mapv (fn [rid]
                             {:dao.nao.wgpu/op :dao.nao.wgpu/resource
                              :dao.nao.wgpu/action :release
                              :dao.nao.wgpu/id rid})
                           prior-resources)
        raw-cmds (cond-> []
                   configure-cmd (conj configure-cmd)
                   true (into setup-cmds)
                   true (conj pass-cmd)
                   (seq release-cmds) (into release-cmds))
        ;; 5. Number monotonically & normalize per dao.nao.wgpu.command
        [numbered next-req-seq]
        (reduce (fn [[out seq-n] cmd]
                  (let [n (inc seq-n)
                        req (word/from-number n)
                        normalized (command/normalize
                                     (assoc cmd
                                            :dao.nao.wgpu/epoch epoch
                                            :dao.nao.wgpu/request req))]
                    [(conj out normalized) n]))
                [[] (:request-seq state)]
                raw-cmds)]
    {:commands numbered
     :next-request-seq next-req-seq
     :next-resource-generation next-res-gen
     :next-registered-programs next-registered
     :new-resources new-resources}))


(defn compile-frame
  "Purely compile the current admitted snapshot + OD-3A terminal-local ephemeral
   state through:
     stage1/resolve-theme -> yang.gui/compile (:dpi-scale) ->
     dao.postgraphics.geometry/project -> yang.postgraphics.wgpu/lower-ui-fragment ->
     dao.nao.wgpu command batch.

   Never mutates Layer 1 World with physical-placements or GPU metadata.
   Returns `{:state next-state :inputs [] :frame frame-or-nil :diagnostics [...]}`."
  [state]
  (cond
    (not (map? state))
    (result-map (init-host-state) [] nil
                [(diagnostic :error ::invalid-host-state :invalid-host-state)])

    (nil? (:snapshot state))
    (result-map state [] nil
                [(diagnostic :warning ::no-snapshot :no-snapshot)])

    :else
    (try
      (let [snap (:snapshot state)
            [vp-w vp-h :as viewport] (:viewport state)
            dpi-scale (:dpi-scale state)
            phys-ext (physical-extent viewport dpi-scale)
            ephemeral (:ephemeral state)
            tree-index (or (:tree-index state) (collect-tree-index (:dao.gui/tree snap)))
            scrolled-tree (apply-ephemeral-scroll-offsets (:dao.gui/tree snap)
                                                          (:scroll-offsets ephemeral))
            themed-tree (stage1/resolve-theme
                          scrolled-tree
                          {:gui/theme (or (:dao.gui/theme snap) {})
                           :interaction-states (interaction-states-map ephemeral)
                           :focus-id (:focus-node-id ephemeral)})
            root-form [:gui/stack {:width vp-w :height vp-h :alignment :top-left}
                       themed-tree]
            compile-db (compile-db-with-ephemeral snap ephemeral tree-index)
            capabilities {:viewport-size viewport
                          :measure-text wgpu-text/measure-text
                          :shape-text default-shape-text
                          :dpi-scale dpi-scale}
            next-frame-seq (inc (:frame-seq state))
            next-attempt-seq (inc (:attempt-seq state))
            attempt-id (word/from-number next-attempt-seq)
            world-id (keyword "root"
                              (str "web-ui-" (:dao.gui/tx snap) "-" next-frame-seq))
            compiled (gui/compile root-form
                                  (select-keys snap [:dao.gui/theme])
                                  compile-db
                                  capabilities
                                  (:compile-cache state)
                                  {:dpi-scale dpi-scale
                                   :space {:id (:space-id state)}
                                   :frame (:dao.gui/tx snap)
                                   :world world-id})
            compile-diags (vec (:diagnostics compiled))
            compile-errors (filterv #(= :error (:severity %)) compile-diags)]
        (if (seq compile-errors)
          (result-map (assoc state :compile-cache (or (:cache-out compiled) (:compile-cache state)))
                      [] nil compile-diags)
          (let [world (:world compiled)
                phys-placements (:physical-placements compiled)
                projected (geometry/project world)
                event-geom (geometry/to-event-space projected vp-h)
                lowering-format (surface->lowering-format (:surface-format state))
                lowered (wgpu/lower-ui-fragment
                          compiled
                          {:segment :display
                           :attempt-id attempt-id
                           :format lowering-format
                           :programs (draw2d/slice-programs)
                           :clear (:clear state)
                           :physical-placements phys-placements
                           :target-extent phys-ext})]
            (if (not= :ok (:status lowered))
              (let [refusal-diags (into compile-diags
                                        (or (:diagnostics lowered)
                                            [(diagnostic :error ::lowering-refused
                                                         (or (:reason lowered) :lowering-refused))]))]
                (result-map (assoc state
                                   :compile-cache (or (:cache-out compiled) (:compile-cache state))
                                   :compiled {:world world
                                              :physical-placements phys-placements
                                              :projected-geometry projected
                                              :event-geometry event-geom
                                              :tree-index tree-index})
                            [] nil refusal-diags))
              (let [{:keys [commands next-request-seq next-resource-generation
                            next-registered-programs new-resources]}
                    (build-wgpu-commands state (:fragment lowered) attempt-id phys-ext)
                    frame {:frame-seq next-frame-seq
                           :attempt-id attempt-id
                           :epoch (:epoch state)
                           :surface-slot (:surface-slot state)
                           :surface-generation (:surface-generation state)
                           :surface-format (:surface-format state)
                           :viewport viewport
                           :dpi-scale dpi-scale
                           :physical-extent phys-ext
                           :world world
                           :physical-placements phys-placements
                           :projected-geometry projected
                           :event-geometry event-geom
                           :fragment (:fragment lowered)
                           :resources new-resources
                           :commands commands}
                    next-state (assoc state
                                      :compile-cache (or (:cache-out compiled) (:compile-cache state))
                                      :compiled {:world world
                                                 :physical-placements phys-placements
                                                 :projected-geometry projected
                                                 :event-geometry event-geom
                                                 :tree-index tree-index}
                                      :frame-seq next-frame-seq
                                      :attempt-seq next-attempt-seq
                                      :request-seq next-request-seq
                                      :resource-generation next-resource-generation
                                      :registered-programs next-registered-programs
                                      :active-resources new-resources
                                      :surface-configured? true)]
                (result-map next-state [] frame compile-diags))))))
      (catch :default e
        (result-map state [] nil
                    [(diagnostic :error ::compile-frame-exception :compile-frame-exception []
                                 {:message (ex-message e)})])))))


(defn tick-frame
  "OD-4 frame tick transition.
   Under :on-demand when clean (not dirty and no active cadence), performs zero
   compilation and returns `{:state state :inputs [] :frame nil :submitted? false
   :action {:action :idle ...} :diagnostics []}`.
   When dirty or cadence is active (or `:force? true`), compiles and lowers one
   frame and clears dirty flags."
  ([state] (tick-frame state {}))
  ([state {:keys [now-ms force?]}]
   (if-not (map? state)
     (assoc (result-map (init-host-state) [] nil
                        [(diagnostic :error ::invalid-host-state :invalid-host-state)])
            :submitted? false
            :action {:action :idle :reason :invalid-state})
     (let [action (next-cadence-action state now-ms)
           should-render? (or (true? force?)
                              (#{:render-now :render-cadence} (:action action)))]
       (if-not should-render?
         (assoc (result-map state [] nil [])
                :submitted? false
                :action action)
         (let [{next-state :state :keys [frame diagnostics]} (compile-frame state)
               cleaned-state (-> next-state
                                 (assoc :dirty? false :dirty-reasons #{})
                                 (cond-> (finite-number? now-ms)
                                   (assoc-in [:cadence :last-tick-ms] (double now-ms))))]
           (assoc (result-map cleaned-state [] frame diagnostics)
                  :submitted? (some? frame)
                  :action action)))))))


;; =============================================================================
;; Hit-Testing via dao.postgraphics.geometry/project
;; =============================================================================

(defn- region-local-hit
  "Test logical top-left point [x y] against one projected geometry region.
   Returns {:x lx :y ly} local coordinates within [0, local-w) x [0, local-h), or nil."
  [region x y]
  (when (hit/aabb-contains? (:bounds region) x y)
    (let [local-rect (:local region)
          rx (double (nth local-rect 0 0.0))
          ry (double (nth local-rect 1 0.0))
          lw (double (get-in region [:local-size :width] (nth local-rect 2 0.0)))
          lh (double (get-in region [:local-size :height] (nth local-rect 3 0.0)))
          inv (or (:inverse region) (:homography region))]
      (if inv
        (when-let [[px py] (geometry/local-point inv [x y])]
          (let [lx (- (double px) rx)
                ly (- (double py) ry)]
            (when (and (<= 0.0 lx) (< lx lw) (<= 0.0 ly) (< ly lh))
              {:x (round-6 lx) :y (round-6 ly)})))
        (let [bx (double (get-in region [:bounds :x] 0.0))
              by (double (get-in region [:bounds :y] 0.0))]
          {:x (round-6 (- (double x) bx))
           :y (round-6 (- (double y) by))})))))


(defn- path-intercepts?
  "Check whether any strict ancestor along :interaction/path declares
   `:event/intercept` containing `family`."
  [path node-id family]
  (boolean
    (some (fn [entry]
            (and (not= node-id (:node-id entry))
                 (or (contains? (:event/intercept entry) family)
                     (contains? (get-in entry [:op/meta :event/intercept]) family))))
          path)))


(defn- group-hidden-or-unmanaged?
  [group]
  (let [m (:op/meta group)]
    (or (false? (:visible? m))
        (false? (:managed? m)))))


(defn hit-test-point
  "Hit-test logical canvas coordinates [x y] against `projected-geometry`
   produced by `dao.postgraphics.geometry/project`.
   Returns `{:node-id :local-position :group :region :paint-order :precedence}`
   for the topmost eligible region, or nil."
  ([projected-geometry x y]
   (hit-test-point projected-geometry x y :pointer))
  ([projected-geometry x y family]
   (when (and (map? projected-geometry)
              (finite-number? x)
              (finite-number? y))
     (let [candidates
           (for [[node-id group] (:regions projected-geometry)
                 :when (and (not (group-hidden-or-unmanaged? group))
                            (not (path-intercepts? (:interaction/path group) node-id family)))
                 region (:regions group)
                 :let [local-pos (region-local-hit region x y)]
                 :when (some? local-pos)]
             {:node-id node-id
              :local-position local-pos
              :group group
              :region region
              :precedence (double (or (get-in group [:op/meta :op/precedence]) 0.0))
              :paint-order (long (or (:paint-order region) 0))})]
       (when (seq candidates)
         (last (sort-by (juxt :precedence :paint-order (comp str :node-id)) candidates)))))))


(defn- focusable-order
  "Compute deterministic portable focus total order from projected geometry
   (:focus/order ascending, nil last, then pr-str of :node-id; respects
   active :focus/trap? cycle roots)."
  [projected-geometry tree-index current-focus]
  (let [regions (vals (:regions projected-geometry))
        eligible (filter (fn [group]
                           (let [m (:op/meta group)
                                 nid (:node-id group)
                                 idx (get-in tree-index [:by-node-id nid])]
                             (and (not (group-hidden-or-unmanaged? group))
                                  (not (:disabled? idx))
                                  (not (contains? (:a11y/states m) :disabled))
                                  (or (:gui/focusable m)
                                      (contains? (:a11y/states m) :focusable)
                                      (:focusable? idx)))))
                         regions)
        active-trap (when (some? current-focus)
                      (some (fn [group]
                              (when (= current-focus (:node-id group))
                                (some (fn [entry]
                                        (when (or (true? (:focus/trap? entry))
                                                  (true? (get-in entry [:op/meta :focus/trap?])))
                                          (:node-id entry)))
                                      (reverse (:interaction/path group)))))
                            regions))
        scoped (if active-trap
                 (filter (fn [group]
                           (some #(= active-trap (:node-id %)) (:interaction/path group)))
                         eligible)
                 eligible)]
    (mapv :node-id
          (sort-by (fn [group]
                     (let [ord (get-in group [:op/meta :focus/order])]
                       [(if (integer? ord) 0 1)
                        (if (integer? ord) ord 0)
                        (pr-str (:node-id group))]))
                   scoped))))


;; =============================================================================
;; DOM Event Normalization & Canonical :dao.star/input Construction
;; =============================================================================

(def ^:private known-dom-event-types
  #{:pointerdown :pointermove :pointerup :pointercancel
    :wheel :keydown :keyup
    :compositionstart :compositionupdate :compositionend
    :input :focus :blur :resize :dpi-change})


(defn- normalize-event-type
  [t]
  (cond
    (keyword? t) t
    (string? t) (keyword (str/lower-case t))
    :else nil))


(defn- normalize-key-code
  [raw-code raw-key]
  (let [s (or (when (keyword? raw-code) (name raw-code))
              (when (string? raw-code) raw-code)
              (when (keyword? raw-key) (name raw-key))
              (when (string? raw-key) raw-key))]
    (if (and (string? s) (not (str/blank? s)))
      (case s
        "Enter" :enter
        "NumpadEnter" :enter
        "Space" :space
        " " :space
        "Tab" :tab
        "Escape" :escape
        "Backspace" :backspace
        "Delete" :delete
        "ArrowLeft" :arrow-left
        "ArrowRight" :arrow-right
        "ArrowUp" :arrow-up
        "ArrowDown" :arrow-down
        "Home" :home
        "End" :end
        (keyword "key" (str/lower-case s)))
      :key/unknown)))


(defn- normalize-logical-key
  [raw-key code]
  (cond
    (keyword? raw-key) raw-key
    (string? raw-key)
    (case raw-key
      "Enter" :enter
      " " :space
      "Tab" :tab
      "Escape" :escape
      "Backspace" :backspace
      "Delete" :delete
      "ArrowLeft" :arrow-left
      "ArrowRight" :arrow-right
      "ArrowUp" :arrow-up
      "ArrowDown" :arrow-down
      "Home" :home
      "End" :end
      (if (<= 1 (count raw-key) 2) raw-key code))
    :else code))


(defn- normalize-modifiers
  [ev]
  (if (set? (:modifiers ev))
    (into #{} (filter #{:alt :control :meta :shift :caps-lock :num-lock :scroll-lock})
          (:modifiers ev))
    (cond-> #{}
      (true? (:shift? ev)) (conj :shift)
      (true? (:ctrl? ev)) (conj :control)
      (true? (:alt? ev)) (conj :alt)
      (true? (:meta? ev)) (conj :meta))))


(defn- dom-event->clj
  "Convert a browser JS Event object or plain CLJS map into a normalized event map.
   Returns nil when the input is nil or structurally invalid."
  ([raw] (dom-event->clj raw nil))
  ([raw canvas]
   (cond
     (nil? raw) nil

     (map? raw)
     (let [t (normalize-event-type (:type raw))]
       (when (contains? known-dom-event-types t)
         (assoc raw :type t)))

     (object? raw)
     (let [t (normalize-event-type (aget raw "type"))]
       (when (contains? known-dom-event-types t)
         (let [rect (when (and canvas (fn? (aget canvas "getBoundingClientRect")))
                      (.getBoundingClientRect ^js canvas))
               left (if rect (double (or (aget rect "left") 0.0)) 0.0)
               top (if rect (double (or (aget rect "top") 0.0)) 0.0)
               cx (aget raw "clientX")
               cy (aget raw "clientY")
               x (when (finite-number? cx) (- (double cx) left))
               y (when (finite-number? cy) (- (double cy) top))
               loc (case (aget raw "location")
                     1 :left
                     2 :right
                     3 :numpad
                     0 :standard
                     :unknown)
               delta-mode (case (aget raw "deltaMode")
                            1 :line
                            2 :page
                            :pixel)]
           (cond-> {:type t
                    :time-ms (or (aget raw "timeStamp") 0)
                    :shift? (boolean (aget raw "shiftKey"))
                    :ctrl? (boolean (aget raw "ctrlKey"))
                    :alt? (boolean (aget raw "altKey"))
                    :meta? (boolean (aget raw "metaKey"))}
             (some? x) (assoc :x x)
             (some? y) (assoc :y y)
             (some? (aget raw "pointerId")) (assoc :pointer-id (aget raw "pointerId"))
             (some? (aget raw "button")) (assoc :button (aget raw "button"))
             (some? (aget raw "buttons")) (assoc :buttons (aget raw "buttons"))
             (some? (aget raw "deltaX")) (assoc :delta-x (aget raw "deltaX"))
             (some? (aget raw "deltaY")) (assoc :delta-y (aget raw "deltaY"))
             (= :wheel t) (assoc :delta-unit delta-mode)
             (some? (aget raw "code")) (assoc :code (aget raw "code"))
             (some? (aget raw "key")) (assoc :key (aget raw "key"))
             (#{:keydown :keyup} t) (assoc :location loc :repeat? (boolean (aget raw "repeat")))
             (some? (aget raw "data")) (assoc :data (aget raw "data"))
             (some? (aget raw "isComposing")) (assoc :is-composing? (boolean (aget raw "isComposing")))
             (some? (aget raw "inputType")) (assoc :input-type (aget raw "inputType"))))))

     :else nil)))


(defn- make-star-input
  "Build and validate a canonical :dao.star/input invocation envelope."
  [snapshot action-id node-id event-kind arguments]
  (when (and (map? snapshot) (some? action-id) (some? node-id) (keyword? event-kind))
    (let [envelope {:dao.star/lineage (:dao.star/lineage snapshot)
                    :dao.star/occurrence (:dao.star/occurrence snapshot)
                    :dao.star/input {:action/id action-id
                                     :node-id node-id
                                     :event/kind event-kind
                                     :arguments (or arguments {})}}
          admitted (star-ui/invocation envelope)]
      (when (= :ok (:status admitted))
        (:input admitted)))))


(defn- action-enabled?
  "Check whether action-id is enabled in the snapshot's declarative registry
   (default true when not explicitly registered with :enabled? false)."
  [snapshot action-id]
  (let [entry (get-in snapshot [:dao.gui/actions action-id])
        action (if (and (map? entry) (contains? entry :dao.ui/action))
                 (:dao.ui/action entry)
                 entry)]
    (not (false? (:enabled? action)))))


(defn- node-bound-action
  [tree-index node-id]
  (get-in tree-index [:by-node-id node-id :action-id]))


(defn- find-scrollable-target
  [hit-result tree-index]
  (if-not hit-result
    :viewport
    (let [path (reverse (get-in hit-result [:group :interaction/path]))
          scroll-entry (some (fn [entry]
                               (let [nid (:node-id entry)]
                                 (when (or (some? (:scroll/can-scroll entry))
                                           (some? (get-in entry [:op/meta :scroll/can-scroll]))
                                           (get-in tree-index [:by-node-id nid :scrollable?]))
                                   nid)))
                             path)]
      (or scroll-entry (:node-id hit-result) :viewport))))


(defn- find-default-editable-node
  [tree-index]
  (some (fn [[nid info]] (when (:editable? info) nid))
        (sort-by (comp pr-str key) (:by-node-id tree-index))))


(defn- key-consumes?
  [consumes-keys logical]
  (and (set? consumes-keys)
       (or (contains? consumes-keys logical)
           (and (#{:arrow-left :arrow-right :arrow-up :arrow-down} logical)
                (contains? consumes-keys :arrows)))))


(defn- handle-pointer-event
  [state ev]
  (let [{:keys [type x y pointer-id time-ms]} ev
        pid (or pointer-id 1)
        ephemeral (:ephemeral state)
        active (:active-pointer ephemeral)]
    (cond
      (or (and (= :pointerdown type) active)
          (and (#{:pointerup :pointercancel} type)
               (not= pid (:pointer-id active))))
      (result-map state [] nil [])

      (not (and (finite-number? x) (finite-number? y)))
      (result-map state [] nil
                  [(diagnostic :warning ::invalid-pointer-coords :invalid-pointer-coords [:x :y])])

      :else
      (let [x (round-6 x)
            y (round-6 y)
            projected (get-in state [:compiled :projected-geometry])
            tree-index (or (get-in state [:compiled :tree-index]) (:tree-index state) {:by-node-id {}})
            hit-res (hit-test-point projected x y :pointer)
            hit-node (:node-id hit-res)
            local-pos (:local-position hit-res)
            modifiers (normalize-modifiers ev)
            next-seq (inc (:input-seq ephemeral))
            time-us (long (* (double (or (when (finite-number? time-ms) time-ms) 0.0)) 1000.0))
            normalized {:input/kind :pointer
                        :input-seq next-seq
                        :pointer-id pid
                        :phase (case type
                                 :pointerdown :down
                                 :pointerup :up
                                 :pointercancel :cancel
                                 (if (:active-pointer ephemeral) :move :hover))
                        :position {:x x :y y}
                        :local-position local-pos
                        :node-id hit-node
                        :modifiers modifiers
                        :time-us time-us}]
        (case type
          :pointermove
          (let [hover-changed? (not= hit-node (:hover-node-id ephemeral))
                next-eph (cond-> (assoc ephemeral
                                        :input-seq next-seq
                                        :hover-node-id hit-node
                                        :hover-position {:x x :y y}
                                        :hover-local-position local-pos)
                           hover-changed? (update :ephemeral-rev inc))
                next-state (cond-> (assoc state :ephemeral next-eph)
                             hover-changed? (mark-dirty :ephemeral))]
            ;; OD-3A: Hover stays terminal-local; zero :dao.star/input emitted.
            (assoc (result-map next-state [] nil [])
                   :normalized-event normalized))

          :pointerdown
          (let [node-info (get-in tree-index [:by-node-id hit-node])
                prev-focus (:focus-node-id ephemeral)
                focusable? (and (some? hit-node)
                                (not (:disabled? node-info))
                                (or (:focusable? node-info)
                                    (get-in hit-res [:group :op/meta :gui/focusable])
                                    (contains? (get-in hit-res [:group :op/meta :a11y/states]) :focusable)))
                next-focus (if focusable? hit-node nil)
                focus-changed? (not= prev-focus next-focus)
                base-eph (cond-> (assoc ephemeral
                                        :input-seq next-seq
                                        :hover-node-id hit-node
                                        :hover-position {:x x :y y}
                                        :hover-local-position local-pos
                                        :active-pointer {:pointer-id pid
                                                         :down-node-id hit-node
                                                         :down-position {:x x :y y}
                                                         :down-time-ms (or time-ms 0)}
                                        :focus-node-id next-focus)
                           focus-changed? cancel-ime
                           true (update :ephemeral-rev inc))
                focus-input (when focus-changed?
                              (if (some? next-focus)
                                (make-star-input (:snapshot state) :dao.gui/focus next-focus :focus-commit
                                                 {:previous prev-focus :reason :pointer})
                                (make-star-input (:snapshot state) :dao.gui/blur prev-focus :focus-commit
                                                 {:focused? false :reason :pointer})))
                next-state (-> (assoc state :ephemeral base-eph)
                               (mark-dirty :ephemeral))]
            (assoc (result-map next-state (when focus-input [focus-input]) nil [])
                   :normalized-event normalized))

          :pointerup
          (let [down-node (:down-node-id active)
                node-info (get-in tree-index [:by-node-id hit-node])
                meta-map (get-in hit-res [:group :op/meta])
                interactive? (and (some? hit-node)
                                  (= hit-node down-node)
                                  (not (:disabled? node-info))
                                  (not (contains? (:a11y/states meta-map) :disabled))
                                  (or (some? (:action-id node-info))
                                      (:on-tap? node-info)
                                      (= :button (:a11y-role node-info))
                                      (= :button (:a11y/role meta-map))
                                      (contains? (:interactive-events meta-map) :tap)))
                action-id (or (:action-id node-info) (:action/id meta-map) :dao.gui/activate)
                enabled? (action-enabled? (:snapshot state) action-id)
                tap-input (when (and interactive? enabled?)
                            (make-star-input (:snapshot state) action-id hit-node :tap
                                             (cond-> {:position {:x x :y y}
                                                      :modifiers modifiers}
                                               local-pos (assoc :local-position local-pos))))
                next-eph (-> ephemeral
                             (assoc :input-seq next-seq
                                    :hover-node-id hit-node
                                    :hover-position {:x x :y y}
                                    :hover-local-position local-pos
                                    :active-pointer nil)
                             (update :ephemeral-rev inc))
                next-state (-> (assoc state :ephemeral next-eph)
                               (mark-dirty :ephemeral))]
            (assoc (result-map next-state (when tap-input [tap-input]) nil [])
                   :normalized-event normalized))

          :pointercancel
          (let [next-eph (-> ephemeral
                             (assoc :input-seq next-seq :active-pointer nil)
                             (update :ephemeral-rev inc))
                next-state (-> (assoc state :ephemeral next-eph)
                               (mark-dirty :ephemeral))]
            (assoc (result-map next-state [] nil [])
                   :normalized-event normalized)))))))


(defn- handle-wheel-event
  [state ev]
  (let [dx (or (:delta-x ev) 0.0)
        dy (or (:delta-y ev) 0.0)
        x (or (:x ev) 0.0)
        y (or (:y ev) 0.0)]
    (if-not (and (finite-number? dx) (finite-number? dy)
                 (finite-number? x) (finite-number? y))
      (result-map state [] nil
                  [(diagnostic :warning ::invalid-wheel-event :invalid-wheel-event [:delta-x :delta-y])])
      (let [projected (get-in state [:compiled :projected-geometry])
            tree-index (or (get-in state [:compiled :tree-index]) (:tree-index state) {:by-node-id {}})
            hit-res (hit-test-point projected x y :wheel)
            target-id (find-scrollable-target hit-res tree-index)
            ephemeral (:ephemeral state)
            next-seq (inc (:input-seq ephemeral))
            unit (if (#{:pixel :line :page} (:delta-unit ev)) (:delta-unit ev) :pixel)
            scale (case unit :line 20.0 :page 200.0 1.0)
            sdx (* (double dx) scale)
            sdy (* (double dy) scale)
            next-eph (-> ephemeral
                         (assoc :input-seq next-seq)
                         (update-bounded-scroll target-id sdx sdy (:max-ephemeral-entries state))
                         (update :ephemeral-rev inc))
            changed? (not= (get-in ephemeral [:scroll-offsets target-id])
                           (get-in next-eph [:scroll-offsets target-id]))
            next-state (cond-> (assoc state :ephemeral next-eph)
                         changed? (mark-dirty :ephemeral))
            normalized {:input/kind :wheel
                        :input-seq next-seq
                        :node-id target-id
                        :position {:x (round-6 x) :y (round-6 y)}
                        :delta {:x (round-6 sdx) :y (round-6 sdy)}
                        :delta/unit unit
                        :phase (or (:phase ev) :changed)
                        :modifiers (normalize-modifiers ev)}]
        ;; OD-3A: 120 Hz scroll stays terminal-local; zero :dao.star/input emitted.
        (assoc (result-map next-state [] nil [])
               :normalized-event normalized)))))


(defn- handle-keyboard-event
  [state ev]
  (let [{:keys [type code key location repeat? time-ms]} ev
        key-code (normalize-key-code code key)]
    (if (and (nil? code) (nil? key))
      (result-map state [] nil
                  [(diagnostic :warning ::invalid-keyboard-event :invalid-keyboard-event [:key])])
      (let [logical (normalize-logical-key key key-code)
            modifiers (normalize-modifiers ev)
            ephemeral (:ephemeral state)
            next-seq (inc (:input-seq ephemeral))
            down? (= :keydown type)
            composing? (boolean (or (:is-composing? ev) (get-in ephemeral [:ime :composing?])))
            keys-down (if down?
                        (if (< (count (:keys-down ephemeral)) default-max-keys-down)
                          (conj (:keys-down ephemeral) key-code)
                          (:keys-down ephemeral))
                        (disj (:keys-down ephemeral) key-code))
            focus-node (:focus-node-id ephemeral)
            projected (get-in state [:compiled :projected-geometry])
            tree-index (or (get-in state [:compiled :tree-index]) (:tree-index state) {:by-node-id {}})
            focus-group (when (some? focus-node) (get-in projected [:regions focus-node]))
            intercepted? (and (some? focus-group)
                              (path-intercepts? (:interaction/path focus-group) focus-node :keyboard))
            node-info (get-in tree-index [:by-node-id focus-node])
            consumes (or (:focus-consumes-keys node-info)
                         (get-in focus-group [:op/meta :focus/consumes-keys]))
            input-map (or (:focus-input-map node-info)
                          (get-in focus-group [:op/meta :focus/input-map]))
            time-us (long (* (double (or (when (finite-number? time-ms) time-ms) 0.0)) 1000.0))
            normalized {:input/kind :keyboard
                        :input-seq next-seq
                        :phase (if down? :down :up)
                        :focus-id focus-node
                        :key {:code key-code
                              :logical logical
                              :location (if (#{:standard :left :right :numpad :unknown} location)
                                          location :standard)}
                        :modifiers modifiers
                        :repeat? (boolean repeat?)
                        :time-us time-us}]
        (cond
          (or (not down?) composing? intercepted?)
          (assoc (result-map (assoc state :ephemeral (assoc ephemeral :input-seq next-seq :keys-down keys-down))
                             [] nil [])
                 :normalized-event normalized)

          ;; Tab / Shift-Tab focus traversal (unless claimed by :focus/consumes-keys)
          (and (= :tab logical) (not (key-consumes? consumes :tab)))
          (let [order (focusable-order projected tree-index focus-node)
                next-focus (when (seq order)
                             (if (nil? focus-node)
                               (if (contains? modifiers :shift) (peek order) (first order))
                               (let [idx (first (keep-indexed #(when (= %2 focus-node) %1) order))]
                                 (if (some? idx)
                                   (nth order (mod (+ idx (if (contains? modifiers :shift) -1 1))
                                                   (count order)))
                                   (first order)))))
                changed? (and (some? next-focus) (not= next-focus focus-node))
                next-eph (cond-> (assoc ephemeral :input-seq next-seq :keys-down keys-down)
                           changed? (-> (assoc :focus-node-id next-focus)
                                        cancel-ime
                                        (update :ephemeral-rev inc)))
                focus-input (when changed?
                              (make-star-input (:snapshot state) :dao.gui/focus next-focus :focus-commit
                                               {:previous focus-node :reason :tab}))
                next-state (cond-> (assoc state :ephemeral next-eph)
                             changed? (mark-dirty :ephemeral))]
            (assoc (result-map next-state (when focus-input [focus-input]) nil [])
                   :normalized-event normalized
                   :prevent-default? (some? next-focus)))

          ;; Bound :focus/input-map (:when-focused)
          (and (some? focus-node)
               (map? (:when-focused input-map))
               (contains? (:when-focused input-map) logical))
          (let [binding (get-in input-map [:when-focused logical])
                action-id (or (:action/id binding) binding)
                args (merge (when (map? (:arguments binding)) (:arguments binding))
                            {:key logical :modifiers modifiers})
                evt (when (action-enabled? (:snapshot state) action-id)
                      (make-star-input (:snapshot state) action-id focus-node :key-action args))]
            (assoc (result-map (assoc state :ephemeral (assoc ephemeral :input-seq next-seq :keys-down keys-down))
                               (when evt [evt]) nil [])
                   :normalized-event normalized))

          ;; Button activation on Enter / Space
          (and (some? focus-node)
               (#{:enter :space} logical)
               (not (:disabled? node-info))
               (not (:editable? node-info))
               (or (some? (:action-id node-info))
                   (:on-tap? node-info)
                   (= :button (:a11y-role node-info))))
          (let [action-id (or (:action-id node-info) :dao.gui/activate)
                evt (when (action-enabled? (:snapshot state) action-id)
                      (make-star-input (:snapshot state) action-id focus-node :key-action
                                       {:key logical :modifiers modifiers}))]
            (assoc (result-map (assoc state :ephemeral (assoc ephemeral :input-seq next-seq :keys-down keys-down))
                               (when evt [evt]) nil [])
                   :normalized-event normalized))

          ;; Editing keys on focused editable node (Enter / Backspace / Delete / arrows)
          (and (some? focus-node)
               (:editable? node-info)
               (or (#{:enter :backspace :delete :arrow-left :arrow-right :arrow-up :arrow-down} logical)
                   (key-consumes? consumes logical)))
          (let [action-id (or (:action-id node-info) :dao.gui/key-action)
                evt (when (action-enabled? (:snapshot state) action-id)
                      (make-star-input (:snapshot state) action-id focus-node :key-action
                                       {:key logical :code key-code :modifiers modifiers}))]
            (assoc (result-map (assoc state :ephemeral (assoc ephemeral :input-seq next-seq :keys-down keys-down))
                               (when evt [evt]) nil [])
                   :normalized-event normalized))

          :else
          (assoc (result-map (assoc state :ephemeral (assoc ephemeral :input-seq next-seq :keys-down keys-down))
                             [] nil [])
                 :normalized-event normalized))))))


(defn- handle-ime-and-input-event
  [state ev]
  (let [{:keys [type data is-composing? input-type]} ev
        ephemeral (:ephemeral state)
        next-seq (inc (:input-seq ephemeral))
        tree-index (:tree-index state)
        target-node (or (:node-id ev)
                        (get-in ephemeral [:ime :node-id])
                        (:focus-node-id ephemeral)
                        (find-default-editable-node tree-index))
        editable? (get-in tree-index [:by-node-id target-node :editable?])]
    (case type
      (:compositionstart :compositionupdate)
      (let [preedit (clamp-preedit (or data ""))
            scalar-len (.-length (js/Array.from preedit))
            next-eph (-> ephemeral
                         (assoc :input-seq next-seq
                                :ime {:composing? true
                                      :preedit preedit
                                      :selection {:start 0 :length scalar-len}
                                      :node-id target-node})
                         (update :ephemeral-rev inc))
            next-state (-> (assoc state :ephemeral next-eph)
                           (mark-dirty :ephemeral))
            normalized {:input/kind :ime-preedit
                        :input-seq next-seq
                        :focus-id target-node
                        :text preedit
                        :selection {:start 0 :length scalar-len}}]
        ;; OD-3A: Provisional IME preedit stays terminal-local; zero :dao.star/input emitted.
        (assoc (result-map next-state [] nil [])
               :normalized-event normalized))

      :compositionend
      (let [committed (if (string? data)
                        data
                        (get-in ephemeral [:ime :preedit] ""))
            next-eph (-> ephemeral
                         (assoc :input-seq next-seq)
                         cancel-ime
                         (update :ephemeral-rev inc))
            next-state (-> (assoc state :ephemeral next-eph)
                           (mark-dirty :ephemeral))
            action-id (or (node-bound-action tree-index target-node) :dao.gui/text-commit)
            commit-input (when (and (get-in ephemeral [:ime :composing?])
                                    editable?
                                    (string? committed)
                                    (pos? (count committed))
                                    (action-enabled? (:snapshot state) action-id))
                           (make-star-input (:snapshot state) action-id target-node :text-commit
                                            {:text committed :origin :ime}))
            normalized {:input/kind :text-commit
                        :input-seq next-seq
                        :focus-id target-node
                        :text committed}]
        (assoc (result-map next-state (when commit-input [commit-input]) nil [])
               :normalized-event normalized))

      :input
      (cond
        (not editable?) (result-map state [] nil [])

        (or (true? is-composing?) (get-in ephemeral [:ime :composing?]))
        (let [preedit (clamp-preedit (or data (get-in ephemeral [:ime :preedit] "")))
              scalar-len (.-length (js/Array.from preedit))
              next-eph (-> ephemeral
                           (assoc :input-seq next-seq
                                  :ime {:composing? true
                                        :preedit preedit
                                        :selection {:start 0 :length scalar-len}
                                        :node-id target-node})
                           (update :ephemeral-rev inc))
              next-state (-> (assoc state :ephemeral next-eph)
                             (mark-dirty :ephemeral))]
          (assoc (result-map next-state [] nil [])
                 :normalized-event {:input/kind :ime-preedit
                                    :input-seq next-seq
                                    :focus-id target-node
                                    :text preedit
                                    :selection {:start 0 :length scalar-len}}))
        :else
        (let [text-val (if (string? data) data "")
              next-eph (assoc ephemeral :input-seq next-seq)
              action-id (or (node-bound-action tree-index target-node) :dao.gui/text-commit)
              origin (cond
                       (= "insertFromPaste" input-type) :paste
                       (keyword? input-type) input-type
                       :else :typing)
              commit-input (when (and (pos? (count text-val))
                                      (action-enabled? (:snapshot state) action-id))
                             (make-star-input (:snapshot state) action-id target-node :text-commit
                                              {:text text-val :origin origin}))]
          (assoc (result-map (assoc state :ephemeral next-eph)
                             (when commit-input [commit-input]) nil [])
                 :normalized-event {:input/kind :text-commit
                                    :input-seq next-seq
                                    :focus-id target-node
                                    :text text-val}))))))


(defn- handle-focus-event
  [state ev]
  (let [{:keys [type node-id]} ev
        ephemeral (:ephemeral state)
        next-seq (inc (:input-seq ephemeral))
        prev-focus (:focus-node-id ephemeral)]
    (case type
      :focus
      (let [next-focus (or node-id prev-focus)
            changed? (and (some? next-focus) (not= next-focus prev-focus))
            next-eph (cond-> (assoc ephemeral :input-seq next-seq :focus-node-id next-focus)
                       changed? (-> cancel-ime (update :ephemeral-rev inc)))
            evt (when changed?
                  (make-star-input (:snapshot state) :dao.gui/focus next-focus :focus-commit
                                   {:previous prev-focus :reason :dom-focus}))
            next-state (cond-> (assoc state :ephemeral next-eph)
                         changed? (mark-dirty :ephemeral))]
        (result-map next-state (when evt [evt]) nil []))

      :blur
      (let [had-focus? (some? prev-focus)
            had-ephemeral? (or had-focus?
                               (seq (:keys-down ephemeral))
                               (some? (:active-pointer ephemeral))
                               (get-in ephemeral [:ime :composing?]))
            next-eph (cond-> (-> ephemeral
                                 (assoc :input-seq next-seq
                                        :focus-node-id nil
                                        :active-pointer nil
                                        :keys-down #{})
                                 cancel-ime)
                       had-ephemeral? (update :ephemeral-rev inc))
            evt (when had-focus?
                  (make-star-input (:snapshot state) :dao.gui/blur prev-focus :focus-commit
                                   {:focused? false :reason :dom-blur}))
            next-state (cond-> (assoc state :ephemeral next-eph)
                         had-ephemeral? (mark-dirty :ephemeral))]
        (result-map next-state (when evt [evt]) nil [])))))


(defn- handle-resize-event
  [state ev]
  (let [raw-w (if (contains? ev :width) (:width ev) (first (:viewport state)))
        raw-h (if (contains? ev :height) (:height ev) (second (:viewport state)))
        raw-dpr (cond
                  (contains? ev :dpi-scale) (:dpi-scale ev)
                  (contains? ev :device-pixel-ratio) (:device-pixel-ratio ev)
                  :else (:dpi-scale state))]
    (cond
      (not (valid-viewport? [raw-w raw-h]))
      (result-map state [] nil
                  [(diagnostic :warning ::invalid-viewport :invalid-viewport [:width :height])])

      (not (valid-dpi-scale? raw-dpr))
      (result-map state [] nil
                  [(diagnostic :warning ::invalid-dpi-scale :invalid-dpi-scale [:dpi-scale])])

      :else
      (let [next-vp [(double raw-w) (double raw-h)]
            next-dpr (double raw-dpr)
            vp-changed? (not= next-vp (:viewport state))
            dpr-changed? (not= next-dpr (:dpi-scale state))]
        (if-not (or vp-changed? dpr-changed?)
          (result-map state [] nil [])
          (let [next-state (-> state
                               (assoc :viewport next-vp
                                      :dpi-scale next-dpr
                                      :surface-generation (inc (:surface-generation state))
                                      :surface-configured? false
                                      :compile-cache {})
                               (cond-> vp-changed? (mark-dirty :resize)
                                       dpr-changed? (mark-dirty :dpi)))]
            (result-map next-state [] nil [])))))))


(defn handle-dom-event
  "Purely normalize and process one browser DOM event (or plain CLJS event map).
   Enforces OD-3A (hover, 120 Hz scroll, IME preedit stay bounded & terminal-local)
   and emits canonical `:dao.star/input` events for discrete semantic actions
   (tap/click, key action, IME commit, focus commit).

   Returns `{:state next-state :inputs [...] :frame nil :diagnostics [...]}`."
  ([state raw-event]
   (handle-dom-event state raw-event nil))
  ([state raw-event canvas]
   (cond
     (not (map? state))
     (result-map (init-host-state) [] nil
                 [(diagnostic :error ::invalid-host-state :invalid-host-state)])

     :else
     (try
       (let [ev (dom-event->clj raw-event canvas)]
         (if-not ev
           (result-map state [] nil
                       [(diagnostic :warning ::invalid-dom-event :invalid-dom-event [])])
           (case (:type ev)
             (:pointerdown :pointermove :pointerup :pointercancel)
             (handle-pointer-event state ev)

             :wheel
             (handle-wheel-event state ev)

             (:keydown :keyup)
             (handle-keyboard-event state ev)

             (:compositionstart :compositionupdate :compositionend :input)
             (handle-ime-and-input-event state ev)

             (:focus :blur)
             (handle-focus-event state ev)

             (:resize :dpi-change)
             (handle-resize-event state ev)

             (result-map state [] nil
                         [(diagnostic :warning ::unsupported-dom-event :unsupported-dom-event
                                      [:type] {:type (:type ev)})]))))
       (catch :default e
         (result-map state [] nil
                     [(diagnostic :error ::dom-event-exception :dom-event-exception []
                                  {:message (ex-message e)})]))))))


;; =============================================================================
;; Thin Browser Adapter (mount-web-ui! / unmount-web-ui!)
;; =============================================================================

(defn- submit-frame-to-backend!
  "Submit one compiled frame's command batch to a `dao.nao.wgpu.web` stream
   writer or an injected mock backend. Never throws; returns
   `{:status :ok | :error :diagnostics [...]}`."
  [backend frame]
  (if (nil? backend)
    {:status :error
     :diagnostics [(diagnostic :error ::missing-backend :missing-backend)]}
    (try
      (cond
        (stream/writer? backend)
        (reduce
          (fn [acc cmd]
            (let [res (stream/append! backend cmd)
                  outcome (:dao.stream/outcome res)]
              (if (= :dao.stream/ok outcome)
                acc
                (reduced
                  {:status :error
                   :diagnostics [(diagnostic :error ::wgpu-submit-failed
                                             (or outcome :submit-failed)
                                             [:commands]
                                             {:outcome outcome
                                              :op (:dao.nao.wgpu/op cmd)
                                              :request (:dao.nao.wgpu/request cmd)})]}))))
          {:status :ok :diagnostics []}
          (:commands frame))

        (and (map? backend) (fn? (:submit! backend)))
        (let [res ((:submit! backend) (:commands frame) frame)]
          (if (or (= :error (:status res))
                  (and (contains? res :dao.stream/outcome)
                       (not= :dao.stream/ok (:dao.stream/outcome res))))
            {:status :error
             :diagnostics (or (when (seq (:diagnostics res)) (vec (:diagnostics res)))
                              [(diagnostic :error ::wgpu-submit-failed
                                           (or (:reason res) (:dao.stream/outcome res) :submit-failed))])}
            {:status :ok :diagnostics (vec (or (:diagnostics res) []))}))

        :else
        {:status :error
         :diagnostics [(diagnostic :error ::invalid-backend :invalid-backend)]})
      (catch :default e
        {:status :error
         :diagnostics [(diagnostic :error ::wgpu-submit-exception :wgpu-submit-exception []
                                   {:message (ex-message e)})]}))))


(defn- emit-inputs!
  [input-stream on-input inputs]
  (reduce
    (fn [diags input-evt]
      (try
        (cond
          (stream/writer? input-stream)
          (let [res (stream/append! input-stream input-evt)]
            (if (= :dao.stream/ok (:dao.stream/outcome res))
              diags
              (conj diags (diagnostic :error ::input-stream-append-failed
                                      (or (:dao.stream/outcome res) :append-failed)))))

          (fn? on-input)
          (do (on-input input-evt) diags)

          :else diags)
        (catch :default e
          (conj diags (diagnostic :error ::input-emit-exception :input-emit-exception []
                                  {:message (ex-message e)})))))
    []
    inputs))


(defn- report-diagnostics!
  [on-diagnostic diagnostics]
  (when (and (fn? on-diagnostic) (seq diagnostics))
    (doseq [d diagnostics]
      (try (on-diagnostic d) (catch :default _ nil)))))


(defn- now-ms-from
  [clock-fn]
  (cond
    (fn? clock-fn) (double (clock-fn))
    (and (exists? js/performance) (fn? (.-now js/performance))) (.now js/performance)
    :else (double (.now js/Date))))


(defn- cancel-scheduled!
  [handle-atom]
  (let [{:keys [raf-id timer-id cancel-raf clear-timer]} @handle-atom]
    (when (and (some? raf-id) (fn? cancel-raf))
      (try (cancel-raf raf-id) (catch :default _ nil)))
    (when (and (some? timer-id) (fn? clear-timer))
      (try (clear-timer timer-id) (catch :default _ nil)))
    (swap! handle-atom assoc :raf-id nil :timer-id nil)))


(declare flush-frame! schedule-next!)


(defn- schedule-next!
  "Schedule the next rAF or timer strictly per OD-4 (`next-cadence-action`).
   Idle states schedule nothing (zero background wakeups)."
  [handle-atom]
  (let [{:keys [mounted? state raf-id timer-id request-raf set-timer now-fn]} @handle-atom]
    (when mounted?
      (let [action (next-cadence-action state (now-ms-from now-fn))]
        (case (:action action)
          :idle nil

          (:render-now :render-cadence)
          (if (and (= :timer (:schedule action)) (fn? set-timer))
            (when (nil? timer-id)
              (let [id (set-timer (fn []
                                    (swap! handle-atom assoc :timer-id nil)
                                    (flush-frame! handle-atom))
                                  0)]
                (swap! handle-atom assoc :timer-id id)))
            (when (and (nil? raf-id) (fn? request-raf))
              (let [id (request-raf (fn [_ts]
                                      (swap! handle-atom assoc :raf-id nil)
                                      (flush-frame! handle-atom)))]
                (swap! handle-atom assoc :raf-id id))))

          :wait
          (when (and (nil? timer-id) (fn? set-timer))
            (let [delay (max 1 (long (js/Math.ceil (double (:delay-ms action 16)))))
                  id (set-timer (fn []
                                  (swap! handle-atom assoc :timer-id nil)
                                  (flush-frame! handle-atom))
                                delay)]
              (swap! handle-atom assoc :timer-id id)))

          nil)))))


(defn host-state
  "Read the current immutable pure host state from a mounted handle."
  [handle]
  (:state @handle))


(defn flush-frame!
  "Drive one OD-4 `tick-frame` step on a mounted handle and submit any produced
   command batch to the WebGPU backend. Schedules another frame only if cadence
   remains active."
  ([handle] (flush-frame! handle {}))
  ([handle opts]
   (let [{:keys [mounted? state backend on-diagnostic now-fn]} @handle]
     (if-not mounted?
       {:submitted? false :frame nil :diagnostics []}
       (let [t (if (contains? opts :now-ms) (:now-ms opts) (now-ms-from now-fn))
             {:keys [frame submitted? action diagnostics] next-state :state}
             (tick-frame state (assoc opts :now-ms t))
             _ (swap! handle assoc :state next-state)
             submit-res (when (and submitted? frame)
                          (submit-frame-to-backend! backend frame))
             all-diags (into (vec diagnostics) (:diagnostics submit-res))]
         (when (= :error (:status submit-res))
           ;; A stream writer may have accepted a prefix of the batch.
           ;; Keep sequence counters monotonic and configure at a fresh generation.
           (swap! handle update :state
                  #(-> %
                       (assoc :surface-configured? false
                              :active-resources (:active-resources state)
                              :registered-programs (:registered-programs state))
                       (update :surface-generation inc))))
         (report-diagnostics! on-diagnostic all-diags)
         (schedule-next! handle)
         {:submitted? (boolean (and submitted? (= :ok (:status submit-res))))
          :status (or (:status submit-res) (if submitted? :ok :idle))
          :action action
          :frame frame
          :diagnostics all-diags})))))


(defn- prevent-default!
  [event]
  (when (and (object? event) (fn? (aget event "preventDefault")))
    (.preventDefault ^js event)))


(defn- sync-ime-focus!
  "Move DOM focus within the host as logical focus enters or leaves an editor.
   An accepted pointerdown can also bring focus in from outside the host."
  [handle pointerdown-event]
  (let [{:keys [mounted? state canvas document ime-input]} @handle]
    (when (and mounted? ime-input)
      (let [active (aget document "activeElement")
            node-id (get-in state [:ephemeral :focus-node-id])
            editable? (get-in state [:tree-index :by-node-id node-id :editable?])
            target (if editable? ime-input canvas)]
        (when (and editable? pointerdown-event)
          (prevent-default! pointerdown-event))
        (when (and (not (identical? active target))
                   (or (identical? active canvas)
                       (identical? active ime-input)
                       (and editable? pointerdown-event))
                   (fn? (aget target "focus")))
          (.focus ^js target #js {:preventScroll true}))))))


(defn push-snapshot!
  "Ingest a new :dao.star/ui snapshot into a mounted host handle and schedule
   redraw per OD-4."
  [handle snapshot]
  (let [{:keys [mounted? state on-diagnostic]} @handle]
    (if-not mounted?
      {:diagnostics [(diagnostic :warning ::not-mounted :not-mounted)]}
      (let [{next-state :state :keys [diagnostics]} (ingest-ui-snapshot state snapshot)]
        (swap! handle assoc :state next-state)
        (sync-ime-focus! handle nil)
        (report-diagnostics! on-diagnostic diagnostics)
        (schedule-next! handle)
        {:state next-state :diagnostics diagnostics}))))


(defn dispatch-dom-event!
  "Handle a browser DOM event (or plain CLJS map) on a mounted host handle,
   forwarding canonical :dao.star/input events to the output stream and
   scheduling redraws strictly per OD-4."
  [handle raw-event]
  (let [{:keys [mounted? state canvas input-stream on-input on-diagnostic]} @handle]
    (if-not mounted?
      {:inputs [] :diagnostics [(diagnostic :warning ::not-mounted :not-mounted)]}
      (let [{next-state :state :keys [inputs diagnostics normalized-event prevent-default?]}
            (handle-dom-event state raw-event canvas)
            {:input/keys [kind] :keys [phase key]} normalized-event
            logical (:logical key)
            _ (when (or (= :wheel kind)
                        prevent-default?
                        (and (= :keyboard kind) (= :down phase) (seq inputs)
                             (#{:tab :arrow-left :arrow-right :arrow-up :arrow-down} logical)))
                (prevent-default! raw-event))
            _ (swap! handle assoc :state next-state)
            emit-diags (emit-inputs! input-stream on-input inputs)
            all-diags (into (vec diagnostics) emit-diags)
            pointerdown? (and (= :pointer kind) (= :down phase))
            dom-focus? (= :focus (normalize-event-type
                                   (if (map? raw-event)
                                     (:type raw-event)
                                     (when (object? raw-event) (aget raw-event "type")))))]
        (when (or pointerdown? dom-focus? prevent-default?)
          (sync-ime-focus! handle (when pointerdown? raw-event)))
        (report-diagnostics! on-diagnostic all-diags)
        (schedule-next! handle)
        {:state next-state :inputs inputs :diagnostics all-diags}))))


(defn- read-initial-viewport
  [canvas win fallback]
  (cond
    (valid-viewport? fallback) fallback
    (and canvas (positive-finite? (aget canvas "clientWidth"))
         (positive-finite? (aget canvas "clientHeight")))
    [(double (aget canvas "clientWidth")) (double (aget canvas "clientHeight"))]
    (and win (positive-finite? (aget win "innerWidth"))
         (positive-finite? (aget win "innerHeight")))
    [(double (aget win "innerWidth")) (double (aget win "innerHeight"))]
    :else [800.0 600.0]))


(defn- read-initial-dpi
  [win fallback]
  (cond
    (valid-dpi-scale? fallback) (double fallback)
    (and win (valid-dpi-scale? (aget win "devicePixelRatio")))
    (double (aget win "devicePixelRatio"))
    :else 1.0))


(defn- attach-ime-input!
  [canvas document enabled?]
  (when (and canvas document enabled? (fn? (aget document "createElement")))
    (let [parent (or (aget document "body") (aget canvas "parentNode"))]
      (when (and parent (fn? (aget parent "appendChild")))
        (let [input (.createElement ^js document "input")]
          (.setAttribute ^js input "type" "text")
          (.setAttribute ^js input "tabindex" "-1")
          (.setAttribute ^js input "aria-hidden" "true")
          (.setAttribute ^js input "style"
                         "position:fixed;left:-10000px;top:0;width:1px;height:1px;opacity:0;pointer-events:none")
          (.appendChild ^js parent input)
          input)))))


(defn mount-web-ui!
  "Mount a thin browser WebGPU UI host onto `<canvas>` / `window`, or onto
   injected mock objects for deterministic headless testing.

   The canvas owner document (or injected :document) provides an offscreen
   text input for IME. Set :ime-input false to disable its creation.

   Holds all lifecycle state strictly inside the returned handle (zero hidden
   global mutable state) and removes every listener/timer on `unmount-web-ui!`."
  [{:keys [canvas backend wgpu-options facts-stream input-stream on-input
           on-diagnostic request-animation-frame cancel-animation-frame
           set-timeout clear-timeout now-ms viewport dpi-scale surface-slot
           surface-format space-id epoch clear max-ephemeral-entries
           close-backend-on-unmount?]
    :or {surface-slot :main
         surface-format :bgra8unorm
         space-id :space/web-ui
         epoch 1
         clear [0.0 0.0 0.0 1.0]
         max-ephemeral-entries default-max-ephemeral-entries}
    :as options}]
  ;; The injected window (or the real one) is read through the options map so
  ;; no local binding ever shadows `js/window`.
  (let [win (or (:window options) (when (exists? js/window) js/window))
        document (or (:document options) (when canvas (aget canvas "ownerDocument")))
        init-vp (read-initial-viewport canvas win viewport)
        init-dpr (read-initial-dpi win dpi-scale)
        owned-backend? (nil? backend)
        resolved-backend
        (or backend
            (when (and canvas facts-stream)
              (web/open-stream
                (merge {:identity :web-ui
                        :epoch epoch
                        :facts facts-stream
                        :surfaces {surface-slot canvas}}
                       wgpu-options))))
        raf-fn (or request-animation-frame
                   (when (and win (fn? (aget win "requestAnimationFrame")))
                     #(.requestAnimationFrame ^js win %)))
        cancel-raf-fn (or cancel-animation-frame
                          (when (and win (fn? (aget win "cancelAnimationFrame")))
                            #(.cancelAnimationFrame ^js win %)))
        set-timer-fn (or set-timeout
                         (when (exists? js/setTimeout)
                           #(js/setTimeout %1 %2)))
        clear-timer-fn (or clear-timeout
                           (when (exists? js/clearTimeout)
                             #(js/clearTimeout %)))
        init-state (init-host-state {:viewport init-vp
                                     :dpi-scale init-dpr
                                     :surface-slot surface-slot
                                     :surface-format surface-format
                                     :space-id space-id
                                     :epoch epoch
                                     :clear clear
                                     :max-ephemeral-entries max-ephemeral-entries})
        added-tabindex? (and canvas
                             (fn? (aget canvas "getAttribute"))
                             (fn? (aget canvas "setAttribute"))
                             (fn? (aget canvas "removeAttribute"))
                             (nil? (.getAttribute ^js canvas "tabindex")))
        ime-input (attach-ime-input! canvas document (not (false? (:ime-input options))))
        handle (atom {:mounted? true
                      :state init-state
                      :canvas canvas
                      :document document
                      :added-tabindex? added-tabindex?
                      :ime-input ime-input
                      :window win
                      :backend resolved-backend
                      :owned-backend? (boolean (or owned-backend? close-backend-on-unmount?))
                      :input-stream input-stream
                      :on-input on-input
                      :on-diagnostic on-diagnostic
                      :request-raf raf-fn
                      :cancel-raf cancel-raf-fn
                      :set-timer set-timer-fn
                      :clear-timer clear-timer-fn
                      :now-fn now-ms
                      :raf-id nil
                      :timer-id nil
                      :listeners []})
        attach! (fn [target event-name handler options]
                  (when (and target (fn? (aget target "addEventListener")))
                    (if options
                      (.addEventListener ^js target event-name handler options)
                      (.addEventListener ^js target event-name handler))
                    (swap! handle update :listeners conj [target event-name handler options])))
        dom-handler (fn [e] (dispatch-dom-event! handle e))
        blur-handler (fn [e]
                       (let [target (aget e "relatedTarget")]
                         (when-not (and ime-input (or (identical? target canvas)
                                                      (identical? target ime-input)))
                           (dom-handler e))))
        ime-handler (fn [e]
                      (let [type (aget e "type")
                            composing? (get-in @handle [:state :ephemeral :ime :composing?])]
                        ;; The core commits at compositionend. Some browsers
                        ;; then deliver a final composition-specific input.
                        (when-not (and (= "input" type) (not composing?)
                                       (#{"insertFromComposition" "insertCompositionText"}
                                        (aget e "inputType")))
                          (dom-handler e))
                        (when (or (= "compositionend" type)
                                  (and (= "input" type)
                                       (not (get-in @handle [:state :ephemeral :ime :composing?]))))
                          (aset ime-input "value" ""))))
        resize-handler (fn [_e]
                         (let [w (or (when (and canvas (positive-finite? (aget canvas "clientWidth")))
                                       (aget canvas "clientWidth"))
                                     (when (and win (positive-finite? (aget win "innerWidth")))
                                       (aget win "innerWidth"))
                                     (first (:viewport (:state @handle))))
                               h (or (when (and canvas (positive-finite? (aget canvas "clientHeight")))
                                       (aget canvas "clientHeight"))
                                     (when (and win (positive-finite? (aget win "innerHeight")))
                                       (aget win "innerHeight"))
                                     (second (:viewport (:state @handle))))
                               dpr (or (when (and win (valid-dpi-scale? (aget win "devicePixelRatio")))
                                         (aget win "devicePixelRatio"))
                                       (:dpi-scale (:state @handle)))]
                           (dispatch-dom-event! handle {:type :resize
                                                        :width w
                                                        :height h
                                                        :dpi-scale dpr})))]
    (when added-tabindex?
      (.setAttribute ^js canvas "tabindex" "0"))
    (doseq [evt-name ["pointerdown" "pointermove" "pointerup" "pointercancel"
                      "wheel" "keydown" "keyup" "compositionstart" "compositionupdate"
                      "compositionend" "input" "focus" "blur"]]
      (attach! canvas evt-name (if (= "blur" evt-name) blur-handler dom-handler)
               (when (= "wheel" evt-name) #js {:passive false})))
    (doseq [evt-name ["keydown" "keyup" "compositionstart" "compositionupdate"
                      "compositionend" "input" "focus" "blur"]]
      (attach! ime-input evt-name
               (case evt-name
                 "blur" blur-handler
                 ("keydown" "keyup" "focus") dom-handler
                 ime-handler)
               nil))
    ;; Window resize & blur listeners
    (attach! win "resize" resize-handler nil)
    (attach! win "blur" dom-handler nil)
    handle))


(defn unmount-web-ui!
  "Unmount a mounted browser WebGPU UI host handle: cancels any pending rAF or
   timer, detaches all DOM listeners, and closes any owned backend stream.
   Idempotent."
  [handle]
  (when (instance? Atom handle)
    (let [{:keys [mounted? listeners backend owned-backend? canvas added-tabindex? ime-input]} @handle]
      (when mounted?
        (swap! handle assoc :mounted? false)
        (cancel-scheduled! handle)
        (doseq [[target event-name handler options] listeners]
          (when (and target (fn? (aget target "removeEventListener")))
            (try (if options
                   (.removeEventListener ^js target event-name handler options)
                   (.removeEventListener ^js target event-name handler))
                 (catch :default _ nil))))
        (when added-tabindex?
          (.removeAttribute ^js canvas "tabindex"))
        (when-let [parent (when ime-input (aget ime-input "parentNode"))]
          (.removeChild ^js parent ime-input))
        (swap! handle assoc :listeners [] :ime-input nil)
        (when (and owned-backend? backend)
          (try
            (cond
              (satisfies? stream/IDaoStreamClosable backend) (stream/close! backend)
              (and (map? backend) (fn? (:close! backend))) ((:close! backend)))
            (catch :default _ nil))))))
  {:unmounted? true})
