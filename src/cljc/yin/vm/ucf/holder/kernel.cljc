(ns yin.vm.ucf.holder.kernel
  "Kernel operations at the holder boundary."
  (:require [yin.vm :as vm]
            [yin.vm.engine :as engine]
            [yin.vm.ffi :as ffi]
            [yin.vm.semantic :as semantic]
            [yin.vm.semantic.layout :as layout]
            [yin.vm.ucf.rows :as rows]))


(defn configure
  "Associate the native layout context with a machine. A native source
   supplies :kernel-space and both native directions supply :semantic-template."
  [machine {:keys [kernel kernel-space semantic-template]}]
  (case (or kernel :semantic)
    :semantic machine
    (:stack :register)
    (do
      (when-not (and (= kernel (layout/kernel-kind machine)) semantic-template)
        (throw (ex-info "Native holder needs a matching machine and semantic template"
                        {:kernel kernel})))
      (cond-> (assoc machine ::template semantic-template)
        kernel-space (assoc ::layout/space kernel-space)))))


(defn lift-task
  [machine serve! opts]
  (if-let [template (::template machine)]
    (let [space (::layout/space machine)
          kind (layout/kernel-kind machine)]
      (when-not space
        (throw (ex-info "Native source needs its canonical layout space" {:kernel kind})))
      (when-let [[image addresses] (some (fn [[_ addresses :as entry]]
                                           (when (< 1 (count addresses)) entry))
                                         (sort-by (comp str key) (get space kind)))]
        (throw (ex-info "Ambiguous native image"
                        {:yin.k/status :yin.k/non-portable :yin.k/kind :ambiguous-image
                         :yin.k/image image :yin.k/segments addresses})))
      (layout/lift-task machine space
                        (merge template (select-keys machine [:yin.k/recovery-cell-ids
                                                              :yin.k/custody :yin.k/gate]))
                        serve! (assoc opts :verify-source-owner? true)))
    (rows/lift-task machine serve! opts)))


(defn lower-task
  [receiver wire attach! opts]
  (if-let [template (::template receiver)]
    (layout/lower-task (assoc template :attach-stream attach!) receiver wire attach! opts)
    (rows/lower-task receiver wire attach! opts)))


(defn running?
  "Whether a machine has an active instruction boundary to carry."
  [machine]
  (if (::template machine)
    (engine/active-continuation? machine)
    (some? (:control machine))))


(defn run
  [machine fuel]
  (cond
    (nil? fuel) (vm/run machine)
    (nil? (::template machine)) (semantic/run-fuel machine fuel)
    :else
    (let [result (loop [m machine remaining fuel]
                   (cond
                     (zero? remaining) m
                     (engine/active-continuation? m) (recur (vm/step m) (dec remaining))
                     (= m machine) (let [next (vm/step m)]
                                     (if (engine/active-continuation? next)
                                       (recur next remaining)
                                       next))
                     :else m))]
      (if (and (:blocked? result) (ffi/installed? result))
        (:vm (ffi/bridge-step result))
        result))))
