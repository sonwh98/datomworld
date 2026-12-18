(ns dao.nao.wgpu.ledger
  "Checked device residency accounting for dao.nao.wgpu.md §5.1.
   The boundary supplies the protected closure and destruction evidence."
  (:require [dao.nao.wgpu.word :as word]))


(def mib 1048576)


(def default-budgets
  (into {} (map (fn [[k n]] [k (word/from-number (* mib n))])
                {:device 512 :pipeline 128 :import 128 :transient 64 :readback 64})))


(def surface-cap 2)
(def transient-cap 16)


(defn open
  ([] (open {}))
  ([limits]
   {:budgets (reduce-kv (fn [out k n]
                          (word/check! (and (word/pair? n) (contains? default-budgets k))
                                       :invalid "Invalid budget")
                          (assoc out k (if (word/<=? n (out k)) n (out k))))
                        default-budgets limits)
    :entries {}
    :allocation-sequence word/zero}))


(defn round-backing
  [[lo _ :as amount]]
  (word/add amount [(mod (- (mod lo 65536)) 65536) 0]))


(defn block
  [format]
  (case format
    :bc1-rgba-unorm [4 4 8]
    :bc3-rgba-unorm [4 4 16]
    :r8unorm [1 1 1]
    (:rg8unorm :r16uint) [1 1 2]
    (:rgba16float :depth24plus-stencil8) [1 1 8]
    [1 1 4]))


(defn ceil-div
  [n d]
  (quot (+ n (dec d)) d))


(defn mip-count
  [width height]
  (loop [n (max width height) levels 1]
    (if (<= n 1) levels (recur (quot n 2) (inc levels)))))


(defn texture-bytes
  [width height layers mips samples format]
  (word/check! (and (<= 1 width 8192) (<= 1 height 8192) (<= 1 layers 256)
                    (<= 1 mips (min 14 (mip-count width height))) (contains? #{1 4} samples))
               :validation "Invalid texture extent, mip count or samples")
  (let [[bw bh b] (block format)]
    (round-backing
      (loop [remaining mips w width h height total word/zero]
        (if (zero? remaining) total
            (let [level (reduce word/mul word/one
                                (map word/from-number [(ceil-div w bw) (ceil-div h bh) b layers samples]))]
              (recur (dec remaining) (max 1 (quot w 2)) (max 1 (quot h 2)) (word/add total level))))))))


(defn pipeline-bytes
  [kind source-bytes]
  (let [[floor multiplier] (case kind :shader-module [262144 8] :compute-pipeline [1048576 4] :render-pipeline [2097152 4])]
    (round-backing (word/add (word/from-number floor)
                             (word/mul (word/from-number multiplier) source-bytes)))))


(defn- larger
  [a b]
  (if (word/<=? a b) b a))


(defn charge
  "Convert a defensible estimate and optional provider bound to one backing."
  ([estimate classes] (charge estimate classes word/zero))
  ([estimate classes reported]
   (word/check! (and (word/pair? estimate) (word/pair? reported)
                     (every? default-budgets classes))
                :invalid "Invalid backing estimate")
   {:bytes (round-backing (larger estimate reported)) :classes (conj (set classes) :device)}))


(defn- sum-rows
  [rows]
  (reduce (fn [totals {:keys [bytes classes]}]
            (reduce (fn [out class] (update out class word/add bytes)) totals classes))
          (zipmap (keys default-budgets) (repeat word/zero)) rows))


(defn summary
  [{:keys [entries budgets]}]
  {:budgets budgets
   :prospective (sum-rows (vals entries))
   :buckets (into {} (for [phase [:reserved :pending-create :live :quarantined-destroy]]
                       [phase (sum-rows (filter #(= phase (:phase %)) (vals entries)))]))
   :backings (count entries)})


(defn fits?
  [{:keys [entries budgets]} needed]
  (let [totals (sum-rows (concat (vals entries) needed))]
    (every? (fn [[class max-bytes]] (word/<=? (get totals class) max-bytes)) budgets)))


(defn- older?
  [[_ a] [_ b]]
  (let [frame-order (word/compare (:last-used-frame a) (:last-used-frame b))]
    (if (zero? frame-order) (word/compare (:alloc-seq a) (:alloc-seq b)) frame-order)))


(defn reclamation
  "Return the shortest deterministic eligible victim prefix that fits all
   budgets, or nil when no such prefix exists. Caller supplies transitive pins."
  [ledger needed protected]
  (loop [trial ledger victims []
         eligible (sort older?
                        (filter (fn [[id row]]
                                  (and (= :live (:phase row)) (:evictable? row)
                                       (not (contains? protected id))))
                                (:entries ledger)))]
    (cond
      (fits? trial needed) victims
      (empty? eligible) nil
      :else (let [id (ffirst eligible)]
              (recur (update trial :entries dissoc id) (conj victims id) (rest eligible))))))


(defn reserve
  [ledger rows]
  (word/check! (= (count rows) (count (set (map first rows)))) :invalid "Duplicate backing reservation")
  (word/check! (every? #(not (contains? (:entries ledger) (first %))) rows) :invalid "Backing already charged")
  (word/check! (fits? ledger (map second rows)) :capacity "Device residency budget exceeded")
  (reduce (fn [ledger [id row]]
            (let [sequence (word/add (:allocation-sequence ledger) word/one)]
              (-> ledger
                  (assoc :allocation-sequence sequence)
                  (assoc-in [:entries id] (assoc row :phase :reserved :alloc-seq sequence
                                                 :last-used-frame word/zero)))))
          ledger rows))


(defn- transition
  [ledger id before after]
  (word/check! (= before (get-in ledger [:entries id :phase])) :invalid "Unexpected residency phase")
  (if after (assoc-in ledger [:entries id :phase] after) (update ledger :entries dissoc id)))


(defn issue
  [ledger id]
  (word/check! (fits? ledger []) :capacity "Reservation can no longer fit")
  (transition ledger id :reserved :pending-create))


(defn realize
  [ledger id]
  (transition ledger id :pending-create :live))


(defn cancel-create
  [ledger id]
  (transition ledger id :pending-create nil))


(defn quarantine
  [ledger id]
  (transition ledger id :live :quarantined-destroy))


(defn quarantine-create
  [ledger id]
  (transition ledger id :pending-create :quarantined-destroy))


(defn destroyed
  [ledger id]
  (transition ledger id :quarantined-destroy nil))


(defn touch
  [ledger ids frame]
  (reduce (fn [s id]
            (if (contains? (:entries s) id) (assoc-in s [:entries id :last-used-frame] frame) s))
          ledger ids))
