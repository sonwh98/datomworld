(ns dao.gui.layout.paragraph
  (:require [dao.gui.layout :as layout]))


(defn shape-text
  "Call a pure shape-and-analyze binding once with the inline spans. It returns
  {:items [...] :shaping-key ...} and may carry provider-owned immutable glyph,
  cluster, discretionary and caret facts. Item ranges count Unicode scalars."
  [shape-and-analyze spans]
  (if (fn? shape-and-analyze)
    (shape-and-analyze spans)
    {:diagnostics [{:type ::unsupported-shaping}]}))


(defn realize-lines
  "Pass the plan and its pinned shaping facts to a pure selected-line realizer.
  The binding owns boundary-sensitive shaping, bidi order and caret geometry."
  [realize plan]
  (if realize
    (realize plan)
    {:diagnostics [{:type ::unsupported-realization}]}))


(def ^:private orders {0 0 :fil 1 :fill 2 :filll 3})
(def ^:private zero-orders [0.0 0.0 0.0 0.0])
(def ^:private zero-totals {:natural 0.0 :stretch zero-orders :shrink zero-orders})
(def ^:private scale 1e6)

(defn- round-even [x]
  (let [truncated (if (zero? x) 0 (long x))
        lower (if (< x truncated) (dec truncated) truncated)
        fraction (- x lower)]
    (if (or (> fraction 0.5) (and (== fraction 0.5) (odd? lower)))
      (inc lower)
      (if (zero? lower) 0 lower))))

(defn- units [ticks]
  (if (zero? ticks) 0.0 (/ ticks scale)))

(defn- microticks [x]
  (double (round-even (* (double x) scale))))

(defn- canonical [x]
  (units (microticks x)))

(defn- dimension? [x]
  (and (number? x) (<= 0.0 (double x) 1e9)))

(defn- cost [item]
  (case (:cost item 0)
    :forced -10000
    :forbidden 10000
    (:cost item 0)))

(defn- forced? [item]
  (and (= :penalty (:kind item)) (<= (cost item) -10000)))

(defn- valid-item? [item]
  (and (map? item)
       (let [{:keys [kind start end]} item]
         (and (contains? #{:box :glue :penalty} kind)
              (integer? start) (integer? end) (<= 0 start end)
              (dimension? (:width item 0))
              (dimension? (:ascent item 0))
              (dimension? (:descent item 0))
              (dimension? (:cap-height item 0))
              (case kind
                :box true
                :glue (and (dimension? (:stretch item 0))
                           (dimension? (:shrink item 0))
                           (contains? orders (:stretch-order item 0))
                           (contains? orders (:shrink-order item 0)))
                :penalty (and (integer? (cost item))
                              (<= -9007199254740991 (cost item) 9007199254740991)))))))

(defn- ticks [item field]
  (microticks (get item field 0)))

(defn- accumulate [totals {:keys [kind] :as item}]
  (case kind
    :box (update totals :natural + (ticks item :width))
    :glue (-> totals
              (update :natural + (ticks item :width))
              (update-in [:stretch (get orders (:stretch-order item 0))] + (ticks item :stretch))
              (update-in [:shrink (get orders (:shrink-order item 0))] + (ticks item :shrink)))
    totals))

(defn- interval [before after]
  {:natural (- (:natural after) (:natural before))
   :stretch (mapv - (:stretch after) (:stretch before))
   :shrink (mapv - (:shrink after) (:shrink before))})

(defn- opportunity [item index previous-kind body-end]
  (case (:kind item)
    :glue (when (= :box previous-kind)
            {:index index :next (inc index) :end body-end :offset (:end item)
             :width 0.0 :cost 0 :flagged? false})
    :penalty (let [p (cost item)]
               (when (or (<= p -10000) (and (< p 10000) (some? body-end)))
                 {:index index :next (inc index) :end body-end :offset (:end item)
                  :width (ticks item :width) :cost p :flagged? (boolean (:flagged? item))}))
    nil))

(defn- final-break [n body-end offset]
  {:index n :next n :end body-end :offset offset :width 0.0 :cost -10000 :flagged? false :final? true})

(defn- ending? [break]
  (<= (:cost break) -10000))

(defn- line-width [measure index]
  (let [x (cond
            (vector? measure) (when (seq measure) (nth measure (min index (dec (count measure)))))
            (fn? measure) (measure index)
            :else measure)]
    (when (dimension? x)
      (let [w (canonical x)]
        (when (pos? w) w)))))

(defn- pack-totals [totals width]
  (layout/set-glue (-> totals
                       (update :natural units)
                       (update :stretch #(mapv units %))
                       (update :shrink #(mapv units %)))
                   width))

(defn- fit [totals break width align]
  (let [totals (update totals :natural + (:width break))
        natural (units (:natural totals))
        delta (canonical (- width natural))
        ragged? (not= :justify align)
        natural-pack? (or ragged? (and (not (neg? delta)) (ending? break)))
        ;; A finite allowance of half the measure scores unused ragged space.
        ;; It is independent of the physical glue and waived at segment ends.
        slack-ratio (if (and ragged? (not (ending? break)) (pos? delta))
                      (/ (* 2.0 delta) width)
                      0.0)
        {:keys [direction order ratio badness residual diagnostics]}
        (if natural-pack?
          {:ratio 0.0 :badness (round-even (* 100.0 slack-ratio slack-ratio slack-ratio))
           :residual delta}
          (pack-totals totals width))
        numeric-error? (some #(contains? #{:dao.gui.layout/numeric-range
                                           :dao.gui.layout/invalid-totals} (:type %))
                             diagnostics)
        overfull (if numeric-error? (max 0.0 (- delta)) (max 0.0 (- residual)))
        signed-ratio (if (= :shrink direction) (- ratio) ratio)
        rigid-underfull? (and (pos? delta) (not natural-pack?) (nil? order))]
    {:natural natural :badness (if numeric-error? 10000 badness)
     :ratio (canonical (max -1e9 (min 1e9 signed-ratio)))
     :fitness (cond
                (or (pos? overfull) (< signed-ratio -0.5)) 0
                (<= signed-ratio 0.5) 1
                (<= signed-ratio 1.0) 2
                :else 3)
     :overfull overfull :feasible? (and (not numeric-error?) (zero? overfull)
                                       (not rigid-underfull?))
     :numeric-error? numeric-error?
     :target (when-not (or natural-pack? numeric-error?) width)}))

(defn- demerits [opts previous break fit]
  (let [base (+ (:line-penalty opts) (:badness fit))
        p (double (:cost break))
        penalty (cond (ending? break) 0.0 (neg? p) (- (* p p)) :else (* p p))
        fitness-gap (- (:fitness fit) (:fitness previous))]
    (+ (:total-demerits previous) (* base base) penalty
       (if (and (:flagged? previous) (:flagged? break)) (:flagged-demerit opts) 0)
       (if (or (> fitness-gap 1) (< fitness-gap -1)) (:fitness-demerit opts) 0))))

(def ^:private root {:line-count 0 :fitness 1 :total-demerits 0.0 :next 0 :index -1})
(def ^:private defaults
  {:mode :knuth-plass :align :justify :tolerance 10000 :looseness 0
   :line-penalty 10 :flagged-demerit 100 :fitness-demerit 3000
   :max-active-nodes 64 :max-steps 65536 :max-items 65536})

(defn- terminal-line? [items index]
  ;; A consuming mandatory break denotes a newline. Its empty following
  ;; line has a caret position even when it ends the paragraph.
  (when (<= 1 index (count items))
    (let [item (nth items (dec index))]
      (and (valid-item? item) (forced? item) (< (:start item) (:end item))))))

(defn- first-content? [item]
  (or (= :box (:kind item)) (forced? item)))

(defn- completed-at-end? [items previous]
  (and (pos? (:line-count previous))
       (not (terminal-line? items (:next previous)))))

(defn- prepare-dp [items]
  (let [n (count items)]
    (loop [i 0, prefixes [zero-totals], breaks [], body-end nil, previous nil, monotonic? true]
      (if (= i n)
        (let [starts (loop [j (dec n), start n, result [n]]
                       (if (neg? j)
                         result
                         (let [start (if (first-content? (nth items j)) j start)]
                           (recur (dec j) start (conj result start)))))]
          {:prefixes prefixes :starts starts :monotonic? monotonic?
           :breaks (conj breaks (final-break n body-end (:end (peek items))))})
        (let [item (nth items i)]
          (if-not (valid-item? item)
            {:error {:type ::invalid-item :item-index i}}
            (let [next-totals (accumulate (peek prefixes) item)
                  break (opportunity item i previous body-end)]
              (if (or (> (:natural next-totals) 9007199254740991.0)
                      (some #(> % 9007199254740991.0) (:stretch next-totals))
                      (some #(> % 9007199254740991.0) (:shrink next-totals)))
                {:fallback ::dp-infeasible-fallback}
                (recur (inc i) (conj prefixes next-totals) (cond-> breaks break (conj break))
                       (if (= :box (:kind item)) (inc i) body-end) (:kind item)
                       (and monotonic?
                            (or (not= :glue (:kind item)) (zero? (:shrink item 0))
                                (and (= 0 (:shrink-order item 0))
                                     (<= (ticks item :shrink) (ticks item :width))))))))))))))

(defn- node-rank [node]
  [(:total-demerits node) (:line-count node) (get-in node [:previous :index] -1)
   (:fitness node) (if (:flagged? node) 1 0)
   (get-in node [:previous :fitness] 1) (if (get-in node [:previous :flagged?]) 1 0)])

(defn- candidate
  [items {:keys [prefixes starts monotonic?]} previous break width opts]
  (let [n (count items)
        start (nth starts (- n (:next previous)))
        end (max start (or (:end break) start))
        totals (interval (nth prefixes start) (nth prefixes end))

        ;; Test the body alone. A wide discretionary at this endpoint says
        ;; nothing about the widths of subsequent breaks.
        retire? (if (= :justify (:align opts))
                  (and monotonic?
                       (> (- (:natural totals) (first (:shrink totals))) (microticks width)))
                  (> (:natural totals) (microticks width)))
        legal? (or (ending? break)
                   (and (< start end)
                        (< (nth starts (- n (:next break))) n)))
        fit (when (and legal? (not retire?))
              (fit totals break width (:align opts)))]
    {:retain? (not retire?)
     :winner (when (and (:feasible? fit) (<= (:badness fit) (:tolerance opts)))
               (assoc break :previous previous :width-target width :fit fit
                      :body-start start :body-end end :line-count (inc (:line-count previous))
                      :total-demerits (demerits opts previous break fit) :fitness (:fitness fit)))}))

(defn- transition [items prepared node break measure opts]
  (if (and (:final? break)
           (= (count items) (nth (:starts prepared) (- (count items) (:next node))))
           (completed-at-end? items node))
    {:winner node}
    (if-let [width (line-width measure (:line-count node))]
      (candidate items prepared node break width opts)
      {:error {:type ::invalid-line-width :line-index (:line-count node)}})))

(defn- evaluate-break [items prepared active break measure opts steps]
  (let [count-dependent? (or (vector? measure) (fn? measure) (not (zero? (:looseness opts))))]
    (loop [nodes (seq active), retained [], winners {}, steps steps]
      (if-let [node (first nodes)]
        (if (>= steps (:max-steps opts))
          {:fallback ::dp-budget-exceeded :steps steps}
          (let [{:keys [retain? winner error]} (transition items prepared node break measure opts)
                k [(:fitness winner) (:flagged? winner)
                   (when count-dependent? (:line-count winner))]
                incumbent (get winners k)]
            (if error
              {:error error}
              (recur (next nodes)
                     (cond-> retained retain? (conj node))
                     (if (and winner (or (nil? incumbent)
                                         (neg? (compare (node-rank winner) (node-rank incumbent)))))
                       (assoc winners k winner)
                       winners)
                     (inc steps)))))
        {:retained retained :winners (sort-by node-rank (vals winners)) :steps steps}))))

(defn- optimal [items prepared measure opts]
  (loop [breaks (seq (:breaks prepared)), active [root], steps 0]
    (let [break (first breaks)
          result (evaluate-break items prepared active break measure opts steps)
          {:keys [retained winners steps]} result]
      (cond
        (or (:error result) (:fallback result)) result
        (:final? break)
        (if-let [best (first winners)]
          (let [desired (+ (:line-count best) (:looseness opts))
                distance (fn [node]
                           (let [gap (- (:line-count node) desired)]
                             (if (neg? gap) (- gap) gap)))
                best (first (sort-by (juxt distance node-rank) winners))]
            {:best best :steps steps})
          {:fallback ::dp-infeasible-fallback :steps steps})
        :else
        (let [active (into (if (ending? break) [] retained) winners)]
          (cond
            (empty? active) {:fallback ::dp-infeasible-fallback :steps steps}
            (> (count active) (:max-active-nodes opts)) {:fallback ::dp-budget-exceeded :steps steps}
            :else (recur (next breaks) active steps)))))))

(defn- greedy-break [items from width align]
  (let [n (count items)]
    (loop [i from, start nil, body-end nil, previous nil, totals zero-totals,
           body zero-totals, last-fit nil, first-overfull nil]
      (let [item (nth items i nil)]
        (if (and (< i n) (not (valid-item? item)))
          {:error {:type ::invalid-item :item-index i} :visits (inc (- i from))}
          (let [done? (>= i n)
                start (if (or start done? (not (first-content? item))) start i)
                break (cond
                        done? (when (or (zero? from) (some? start) (terminal-line? items from))
                                (final-break n body-end (if (pos? n) (:end (peek items)) 0)))
                        (some? start) (opportunity item i previous body-end))
                fit-at-break (when break (fit body break width align))
                choice (when break
                         (assoc break :body-start (or start i) :body-end (or body-end i)
                                :width-target width :fit fit-at-break))
                totals (if (and (some? start) (not done?)) (accumulate totals item) totals)
                box? (= :box (:kind item))
                overflow? (and box? (> (:natural totals) (microticks width))
                               (or last-fit first-overfull)
                               (pos? (:overfull (fit totals {:width 0 :cost 0} width align))))
                selected (cond
                           (and choice (ending? choice))
                           (if (pos? (:overfull fit-at-break))
                             (or last-fit choice) choice)
                           overflow? (or last-fit first-overfull))]
            (if (or selected done?)
              {:break selected :visits (- (if done? i (inc i)) from)}
              (recur (inc i) start (if box? (inc i) body-end) (:kind item) totals
                     (if box? totals body)
                     (if (and choice (zero? (:overfull fit-at-break))) choice last-fit)
                     (or first-overfull (when (and choice (pos? (:overfull fit-at-break))) choice))))))))))

(defn- packing-tuple [index item]
  (case (:kind item)
    :box [:box index (units (ticks item :width))
          (units (ticks item :ascent)) (units (ticks item :descent))]
    :glue [:glue (units (ticks item :width))
           (units (ticks item :stretch)) (:stretch-order item 0)
           (units (ticks item :shrink)) (:shrink-order item 0)]
    nil))

(defn- materialize-line [items from previous break opts]
  (let [{:keys [body-start body-end width-target fit]} break
        tuples (reduce (fn [result i]
                         (if-let [tuple (packing-tuple i (nth items i))]
                           (conj result tuple)
                           result))
                       [] (range body-start body-end))
        break-item (nth items (:index break) nil)
        selected (when (= :penalty (:kind break-item)) break-item)
        empty-offset (if selected (:start selected) (:offset break))
        tuples (cond-> tuples
                 selected (conj [:box (:index break) (units (:width break))
                                 (units (ticks selected :ascent))
                                 (units (ticks selected :descent))]))
        packed (layout/hpack tuples (:target fit))
        width (if (seq (:placements packed)) (:width packed) (:natural fit))
        spare (canonical (- width-target width))
        x (case (:align opts)
            (:right :ragged-left) spare
            :center (canonical (/ spare 2.0))
            0.0)
        line-index (:line-count previous)
        diagnostics (cond-> (:diagnostics-through-line previous [])
                      (pos? (:overfull fit))
                      (conj {:type ::overfull :line-index line-index
                             :overflow (canonical (:overfull fit))})
                      (or (:numeric-error? fit)
                          (some #(= :dao.gui.layout/numeric-range (:type %)) (:diagnostics packed)))
                      (conj {:type ::numeric-range :line-index line-index}))
        boxes (filter #(= :box (first %)) tuples)
        cap (reduce (fn [height [_ i]]
                      (max height (ticks (nth items i) :cap-height)))
                    0.0 boxes)]
    (cond-> {:item-start from :body-start body-start :body-end body-end
             :next (:next break) :next-offset (:offset break)
             :start (if (< body-start body-end) (:start (nth items body-start)) empty-offset)
             :end (if (< body-start body-end) (:end (nth items (dec body-end))) empty-offset)
             :consuming-break? (boolean (and break-item (< (:start break-item) (:end break-item))))
             :break-index (:index break) :forced? (and (ending? break) (not (:final? break)))
             :flagged? (boolean (:flagged? break)) :fitness (:fitness fit)
             :line-count (inc line-index) :measure width-target :width width :x x
             :natural-width (:natural fit) :ascent (:height packed) :descent (:depth packed)
             :badness (:badness fit) :ratio (:ratio fit)
             :placements (:placements packed)
             :total-demerits (demerits opts previous break fit)
             :diagnostics-through-line diagnostics}
      selected (assoc :selected-penalty (:index break))
      (pos? cap) (assoc :cap-height (units cap)))))

(defn- optimal-lines [items best opts]
  (let [breaks (loop [node best, result ()]
                 (if-let [previous (:previous node)]
                   (recur previous (conj result node))
                   result))]
    (reduce (fn [lines break]
              (let [previous (or (peek lines) root)]
                (conj lines (materialize-line items (:next previous) previous break opts))))
            [] breaks)))

(defn- affected-line [lines dirty]
  (loop [lo 0, hi (max 0 (dec (count lines)))]
    (if (= lo hi)
      lo
      (let [mid (quot (+ lo hi) 2)
            {:keys [next-offset consuming-break?]} (nth lines mid)]
        (if (or (< next-offset dirty) (and (= next-offset dirty) consuming-break?))
          (recur (inc mid) hi)
          (recur lo mid))))))

(defn- reusable-prefix-count [lines items old-items dirty]
  (loop [frozen (affected-line lines dirty)]
    (if (zero? frozen)
      0
      (let [{:keys [next break-index]} (nth lines (dec frozen))]
        ;; The offset contract protects earlier content. Check the retained
        ;; break still consumes the same items at the splice boundary.
        (if (and (<= 0 break-index (dec next) (dec (count items)))
                 (= (nth items break-index) (nth old-items break-index nil)))
          frozen
          (recur (dec frozen)))))))

(defn- common-suffix-start [items old-items from]
  (when (= (count items) (count old-items))
    (loop [i (count items)]
      (if (and (> i from) (= (nth items (dec i)) (nth old-items (dec i))))
        (recur (dec i))
        i))))

(defn- greedy-lines [items measure opts previous-plan dirty]
  (let [old-lines (:lines previous-plan [])
        old-items (get-in previous-plan [:shape :items])
        frozen (if (some? dirty) (reusable-prefix-count old-lines items old-items dirty) 0)
        prefix (if (pos? frozen) (subvec old-lines 0 frozen) [])
        from (:next (or (peek prefix) root))
        common-start (when (and (:resync? opts) (some? dirty))
                       (common-suffix-start items old-items from))]
    (loop [lines prefix, visits 0]
      (let [previous (or (peek lines) root)
            i (count lines)
            done? (and (>= (:next previous) (count items))
                       (completed-at-end? items previous))
            width (when-not done? (line-width measure i))]
        (cond
          done? {:lines lines :frozen frozen :visits visits :reflowed (- i frozen)}
          (nil? width)
          {:lines lines :error {:type ::invalid-line-width :line-index i}
           :frozen frozen :visits visits :reflowed (- i frozen)}
          :else
          (let [{break :break scan-visits :visits error :error}
                (greedy-break items (:next previous) width (:align opts))
                visits (+ visits scan-visits)]
            (if-not break
              {:lines lines :error error :frozen frozen :visits visits :reflowed (- i frozen)}
              (let [line (materialize-line items (:next previous) previous break opts)
                    old (nth old-lines i nil)
                    lines (conj lines line)
                    reuse? (and common-start old (< (inc i) (count old-lines))
                                (<= common-start (:next line))
                                (= (select-keys line [:next :next-offset :fitness :flagged?
                                                      :total-demerits :diagnostics-through-line])
                                   (select-keys old [:next :next-offset :fitness :flagged?
                                                     :total-demerits :diagnostics-through-line]))
                                (= (terminal-line? items (:next line))
                                   (terminal-line? old-items (:next old))))]
                (cond
                  reuse? {:lines (into lines (subvec old-lines (inc i))) :frozen frozen
                          :visits visits :reflowed (- (inc i) frozen)
                          :resynced (- (count old-lines) (inc i))}
                  (:final? break) {:lines lines :frozen frozen :visits visits :reflowed (- (inc i) frozen)}
                  :else (recur lines visits))))))))))

(defn- plan [shape mode dependencies {:keys [lines error frozen visits reflowed resynced]}
             fallback steps]
  (let [last-line (peek lines)]
    {:shape shape :mode mode :dependencies dependencies :lines lines :complete? (nil? error)
     :diagnostics (cond-> (:diagnostics-through-line last-line [])
                    fallback (conj {:type fallback})
                    error (conj error))
     :demerits (:total-demerits last-line 0.0)
     :frozen-prefix-lines (or frozen 0)
     :resynced-suffix-lines (or resynced 0)
     :work {:dp-steps (or steps 0) :greedy-item-visits (or visits 0)
            :reflowed-lines (or reflowed 0)}}))

(defn- budget? [x]
  (and (integer? x) (<= 0 x 9007199254740991)))

(defn- invalid-option [options opts]
  (cond
    (not (map? options)) :options
    (not (contains? #{:knuth-plass :greedy :incremental-greedy} (:mode opts))) :mode
    (not (contains? #{:justify :left :ragged-right :right :ragged-left :center} (:align opts))) :align
    :else
    (or (some #(when-not (budget? (get opts %)) %)
              [:max-active-nodes :max-steps :max-items])
        (some #(when (and (contains? options %) (not (budget? (get options %)))) %)
              [:max-active :max-transitions])
        (some #(when-not (dimension? (get opts %)) %)
              [:line-penalty :flagged-demerit :fitness-demerit :tolerance])
        (when-not (and (integer? (:looseness opts)) (<= -1e9 (:looseness opts) 1e9))
          :looseness))))

(defn break-lines
  "Derive a Stage 3 paragraph plan from shape-text facts or an item vector.
  Items are maps tagged with :kind (:box, :glue, :penalty), with ordered
  :start/:end scalar offsets. Glue orders default to 0. Penalty width only
  contributes when selected. A consuming forced penalty represents a newline.

  Measure is a positive number, a vector (last entry repeats), or a pure
  zero-based line-index function. Function measures need an explicit
  :width-key to reuse a prior plan. Set :align or :mode (:knuth-plass, :greedy,
  :incremental-greedy). DP accepts :max-active-nodes, :max-steps, :max-items,
  :tolerance (badness) and :looseness (relative line count).

  For incremental use, pass :previous-plan and :invalidated-from (alias
  :dirty-offset). The offset must include the earliest changed shaping
  dependency, and items before the affected line must retain their indices.
  Change :shaping-key when the shaping snapshot changes. With :resync? true,
  equal-index, equal-content suffixes can reuse lines once the breaking state
  and cumulative diagnostics and demerits agree."
  ([shape measure] (break-lines shape measure {}))
  ([shape measure options]
   (let [overrides (when (map? options)
                     (cond-> options
                       (and (contains? options :max-active) (not (contains? options :max-active-nodes)))
                       (assoc :max-active-nodes (:max-active options))
                       (and (contains? options :max-transitions) (not (contains? options :max-steps)))
                       (assoc :max-steps (:max-transitions options))))
         opts (merge defaults overrides)
         invalid (invalid-option options opts)
         mode (if invalid (:mode defaults) (:mode opts))
         previous-plan (:previous-plan opts)
         shape (if (vector? shape) {:items shape} shape)
         items (:items shape)
         dependencies {:measure (if (fn? measure) [:function (:width-key opts)] measure)
                       :shaping-key (get opts :shaping-key (:shaping-key shape))
                       :policy (select-keys opts [:align :line-penalty :flagged-demerit :fitness-demerit])}
         offset (or (:invalidated-from opts) (:dirty-offset opts))
         dirty (when (and (:complete? previous-plan)
                          (= :incremental-greedy mode (:mode previous-plan))
                          (or (not (fn? measure)) (some? (:width-key opts)))
                          (= dependencies (:dependencies previous-plan))
                          (integer? offset) (<= 0 offset))
                 offset)
         prepared (when (and (nil? invalid) (= :knuth-plass mode) (vector? items) (seq items)
                             (pos? (:max-active-nodes opts))
                             (<= (count items) (:max-items opts)))
                    (prepare-dp items))
         result (cond
                  invalid {:error {:type ::invalid-options :option invalid}}
                  (= ::unsupported-shaping (get-in shape [:diagnostics 0 :type]))
                  {:error {:type ::unsupported-shaping}}
                  (not (vector? items)) {:error {:type ::invalid-items}}
                  (empty? items) (when-not (line-width measure 0)
                                  {:error {:type ::invalid-line-width :line-index 0}})
                  (not= :knuth-plass mode) (greedy-lines items measure opts previous-plan dirty)
                  (or (:error prepared) (:fallback prepared)) prepared
                  (nil? prepared) {:fallback ::dp-budget-exceeded}
                  :else (optimal items prepared measure opts))
         finish (fn [actual result fallback steps]
                  (plan shape actual dependencies (merge {:lines []} result) fallback steps))]
     (cond
       (:best result) (let [lines (optimal-lines items (:best result) opts)]
                        (finish mode {:lines lines :reflowed (count lines)} nil (:steps result)))
       (:fallback result) (finish :greedy (greedy-lines items measure opts nil nil)
                                  (:fallback result) (:steps result))
       :else (finish mode result nil (:steps result))))))
