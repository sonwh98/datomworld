(ns dao.star.ui
  "Stage 2 snapshot and action envelopes. Admission is pure and takes the
   previous admitted snapshot explicitly when checking publication order."
  (:require [clojure.string :as str]
            [dao.postgraphics.profile :as profile]
            [dao.stream.codec :as codec]))


(def ^:private snapshot-fields
  #{:dao.gui/snapshot-version :dao.star/lineage :dao.star/occurrence
    :dao.gui/tx :dao.gui/tree :dao.gui/state :dao.gui/theme :dao.gui/focus
    :dao.gui/actions :dao.gui/clock-policy})

(def ^:private excluded-keys
  #{:encoding :filter :dirty-rects :wgsl :gpu/handle :resource/id
    :html :css :selector :pixel-buffer :pixels :measured-pixels :pixel-rect
    :layout/bounds :glyph-runs :measured-glyphs :cap-height :baseline-offset
    :paragraph-plan :paragraph/plan :line-plan :snapped-rect :physical-rect
    :box :glue :penalty})

(defn- diagnostic [reason path]
  {:severity :error :reason reason :path path})

(defn- identity? [value]
  (or (keyword? value) (and (string? value) (not (str/blank? value)))))

(def ^:private target-namespaces
  #{"gpu" "wgpu" "dao.nao.wgpu" "html" "css" "dom" "atlas" "glyph" "layout.pixel" "state"})

(def ^:private excluded-op-kinds
  #{:frame/clear})

(defn- target-key? [key]
  (and (keyword? key)
       (or (contains? excluded-keys key)
           (contains? profile/excluded-keys key)
           (contains? target-namespaces (namespace key)))))

(def ^:private reader-position-keys
  #{:line :column :end-line :end-column})

(defn- non-negative-safe-int? [value]
  (and (integer? value) (<= 0 value codec/max-safe-integer)))

(defn- reader-metadata? [metadata]
  (and (every? reader-position-keys (keys metadata))
       (every? non-negative-safe-int? (vals metadata))))

(defn- portable-error [path value]
  (cond
    (not (reader-metadata? (meta value)))
    (diagnostic :non-portable-metadata (conj path :meta))

    (or (and (keyword? value)
             (or (contains? profile/excluded-values value)
                 (contains? excluded-op-kinds value)
                 (contains? target-namespaces (namespace value))))
        (and (vector? value) (contains? profile/excluded-tags (first value))))
    (diagnostic :target-leakage path)

    (and (string? value)
         (re-find #"<(?:!doctype\s+html\b|/[a-z][a-z0-9-]*\s*>)|^\s*@(?:vertex|fragment|compute)\b[^{]*\bfn\s+[a-z_][a-z0-9_]*\s*\([^{}]*\)[^{]*\{"
                  (str/lower-case value)))
    (diagnostic :target-leakage path)

    (record? value) (diagnostic :non-portable path)

    (map? value)
    (some (fn [[key item]]
            (cond
              (target-key? key) (diagnostic :target-leakage (conj path key))
              (and (= :style key) (string? item))
              (diagnostic :target-leakage (conj path key))
              :else (or (portable-error (conj path :map-key) key)
                        (portable-error (conj path key) item))))
          value)

    (or (and (keyword? value) (contains? #{:fil :filll} value))
        (and (vector? value)
             (contains? #{:box :glue :penalty :gui/border-pane
                          :gui/split-pane :gui/tab-pane :gui/titled-pane
                          :gui/accordion :gui/spacer :gui/portal}
                        (first value))))
    (diagnostic :stage-exclusion path)

    (or (vector? value) (list? value))
    (some identity (map-indexed #(portable-error (conj path %1) %2) value))
    (set? value) (some #(portable-error (conj path :set-member) %) value)
    (codec/portable-value? value) nil
    :else (diagnostic :non-portable path)))

(defn- verdict [error key value]
  (if error
    {:status :refused :diagnostics [error]}
    {:status :ok key value :diagnostics []}))

(defn- action-error [actions]
  (if (map? actions)
    (some (fn [[id entry]]
            (let [action (if (and (map? entry) (= #{:dao.ui/action} (set (keys entry))))
                           (:dao.ui/action entry)
                           entry)]
              (when-not (and (identity? id) (map? action) (= id (:action/id action))
                             (every? #{:action/id :label :shortcut :enabled?} (keys action))
                             (or (not (contains? action :label)) (string? (:label action)))
                             (or (not (contains? action :enabled?)) (boolean? (:enabled? action))))
                (diagnostic :invalid-action [:dao.gui/actions id]))))
          actions)
    (diagnostic :invalid-action [:dao.gui/actions])))

(defn snapshot
  "Admit a complete semantic snapshot. A predecessor, when supplied, is from
   the same lineage, has a distinct occurrence and a strictly older tx. A first
   read (including replacement after a gap) may start at any valid tx.
   The optional action registry maps IDs to declarative action definitions,
   optionally tagged with :dao.ui/action."
  ([value] (snapshot nil value))
  ([previous value]
   (let [{:dao.gui/keys [snapshot-version tx tree actions clock-policy]
          :dao.star/keys [lineage occurrence]} (when (map? value) value)
         error (cond
                 (not (map? value)) (diagnostic :invalid-snapshot [])
                 (not= 1 snapshot-version) (diagnostic :snapshot-version [:dao.gui/snapshot-version])
                 (not (identity? lineage)) (diagnostic :invalid-lineage [:dao.star/lineage])
                 (not (identity? occurrence)) (diagnostic :invalid-occurrence [:dao.star/occurrence])
                 (not (non-negative-safe-int? tx))
                 (diagnostic :invalid-transaction [:dao.gui/tx])
                 (and (some? previous)
                      (not (and (map? previous) (non-negative-safe-int? (:dao.gui/tx previous)))))
                 (diagnostic :invalid-predecessor [:dao.gui/tx])
                 (and previous (not (identity? (:dao.star/occurrence previous))))
                 (diagnostic :invalid-predecessor [:dao.star/occurrence])
                 (and previous (not= lineage (:dao.star/lineage previous)))
                 (diagnostic :lineage-mismatch [:dao.star/lineage])
                 (and previous (<= tx (:dao.gui/tx previous)))
                 (diagnostic :non-monotonic-transaction [:dao.gui/tx])
                 (and previous (= occurrence (:dao.star/occurrence previous)))
                 (diagnostic :duplicate-occurrence [:dao.star/occurrence])
                 (not (and (vector? tree) (keyword? (first tree))))
                 (diagnostic :invalid-tree [:dao.gui/tree])
                 (and (contains? value :dao.gui/clock-policy)
                      (not (#{:on-demand :cadence} clock-policy)))
                 (diagnostic :invalid-clock-policy [:dao.gui/clock-policy])
                 :else (or (portable-error [] value)
                           (when-let [unknown (seq (remove snapshot-fields (keys value)))]
                             (diagnostic :unknown-field [(first unknown)]))
                           (when (contains? value :dao.gui/actions) (action-error actions))))]
     (verdict error :snapshot value))))

(defn invocation
  "Admit an invocation envelope. The application owns action authorization
   and comparison with the current occurrence."
  [value]
  (let [{:dao.star/keys [lineage occurrence input]} (when (map? value) value)
        {:keys [node-id arguments] action-id :action/id kind :event/kind} (when (map? input) input)
        error (cond
                (not (and (map? value)
                          (= #{:dao.star/lineage :dao.star/occurrence :dao.star/input}
                             (set (keys value))))) (diagnostic :invalid-envelope [])
                (not (identity? lineage)) (diagnostic :invalid-lineage [:dao.star/lineage])
                (not (identity? occurrence)) (diagnostic :invalid-occurrence [:dao.star/occurrence])
                (not (and (map? input)
                          (= #{:action/id :node-id :event/kind :arguments} (set (keys input)))))
                (diagnostic :invalid-input [:dao.star/input])
                (not (identity? action-id)) (diagnostic :invalid-action [:dao.star/input :action/id])
                (not (identity? node-id)) (diagnostic :invalid-node [:dao.star/input :node-id])
                (not (keyword? kind)) (diagnostic :invalid-event [:dao.star/input :event/kind])
                (not (map? arguments)) (diagnostic :invalid-arguments [:dao.star/input :arguments])
                :else (portable-error [] value))]
    (verdict error :input value)))

(defn snapshot->datoms
  "Derive one fact per field of an admitted snapshot. Nested semantic values
   remain intact, including ordered tree content and explicitly nil fields."
  [{:dao.star/keys [lineage occurrence] :dao.gui/keys [tx] :as snap}]
  (mapv (fn [[attribute value]] [[lineage occurrence] attribute value tx nil])
        (sort-by (comp str key) snap)))
