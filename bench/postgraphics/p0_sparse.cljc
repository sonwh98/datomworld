(ns bench.postgraphics.p0-sparse
  (:require
    [bench.postgraphics.p0-common :as common]
    [dao.jing :as jing]
    [dao.postgraphics.validation :as validation]))


(def parent-ids (mapv #(when (pos? %) (quot (dec %) 10)) (range 10000)))


(defn leaf
  [i f]
  (let [d (* 0.01 f)]
    {:id i :op/kind :ui/leaf :transform {:tx (+ i d) :ty (+ (mod i 100) d) :s (+ 1 d)}}))


(defn node
  [i]
  (if (< i 1000)
    (let [start (inc (* 10 i))]
      {:id i :op/kind :ui/group :children (vec (range start (min 10000 (+ start 10))))})
    (leaf i -1)))


(defn rehash
  [nodes calls cache i]
  (let [value (nth nodes i)]
    (when calls (swap! calls inc))
    (assoc cache i (jing/content-hash
                     {:local (dissoc value :children)
                      :children (mapv #(get cache %) (:children value))}))))


(defn rebuild
  [nodes]
  (reduce (partial rehash nodes nil) {} (range 9999 -1 -1)))


(defn affected
  [ids]
  (reduce (fn [seen id]
            (loop [s seen i id]
              (if (or (nil? i) (contains? s i))
                s
                (recur (conj s i) (nth parent-ids i)))))
          #{} ids))


(defn frame!
  [published f]
  (let [start (common/now)
        {:keys [nodes cache]} @published
        ids (mapv #(+ 1000 (mod (+ (* 3 f) %) 9000)) [0 1 2])
        changed (persistent! (reduce #(assoc! %1 %2 (leaf %2 f)) (transient nodes) ids))
        assembled (common/now)
        _ (doseq [id ids
                  x (vals (:transform (nth changed id)))]
            (when-not (and (validation/finite-number? x) (<= -10100 x 10100))
              (throw (ex-info "Invalid transform" {:frame f :id id :value x}))))
        validated (common/now)
        calls (atom 0)
        updated (reduce (partial rehash changed calls) cache (sort > (affected ids)))
        hashed (common/now)]
    (when (> @calls 15)
      (throw (ex-info "Digest cap exceeded" {:frame f :calls @calls})))
    (reset! published {:nodes changed :cache updated :root (get updated 0)})
    (let [end (common/now)]
      [(- end start) (- assembled start) (- validated assembled)
       (- hashed validated) (- end hashed) @calls])))


(defn verify!
  [state n]
  (let [{:keys [nodes root]} @state
        full (get (rebuild nodes) 0)]
    (when-not (= full root)
      (throw (ex-info "Root mismatch" {:frame n :full full :incremental root})))
    {:after n :equal true :root root}))


(defn measure
  [state mode]
  (loop [f 0 deadline (common/now) samples [] checks [] live {}]
    (if (= f 10000)
      {:samples samples :checks checks :post-gc-live-bytes live :root (:root @state)}
      (do
        (common/pace! mode deadline)
        (let [start (common/now)
              row (conj (frame! state f) (- start deadline))
              n (inc f)
              check? (zero? (mod n 500))
              checks' (if check? (conj checks (verify! state n)) checks)
              live' (if (contains? #{1000 5000 10000} n)
                      (assoc live n (common/force-live!)) live)]
          ;; Avoid catch-up bursts after untimed audits or overruns.
          (recur n (+ start common/frame-ms)
                 (conj samples row) checks' live'))))))


(defn report
  [run gc]
  (let [rows (:samples run)
        column (fn [i] (mapv #(nth % i) rows))
        work (common/stats (column 0))
        calls (column 5)]
    (common/write-results!
      "sparse"
      (assoc run
             :command (common/env "P0_COMMAND")
             :deadline-misses (common/deadline-misses rows)
             :build #?(:cljs {:shadow-cljs "3.3.5" :transit-cljs "0.8.280"
                              :command "clj -M:cljs -m shadow.cljs.devtools.cli release sparse"}
                       :default nil)
             :warmup 200 :frames (count rows) :hz 120
             :columns [:work-ms :assembly-ms :validation-ms :hash-ms :publish-ms :calls :jitter-ms]
             :work-ms work :jitter-ms (common/stats (column 6))
             :phase-total-ms (zipmap [:assembly :validation :hash :publish]
                                     (map #(reduce + (column %)) [1 2 3 4]))
             :digest-calls {:max (apply max calls) :total (reduce + calls) :cap 15 :passed true}
             :full-checks-passed (count (:checks run))
             :gc-scope :includes-checks-and-forced-collections :gc gc
             :p95-limit-ms 1.5 :falsified (>= (:p95 work) 1.5)))))


(defn -main
  []
  (let [nodes (mapv node (range 10000))
        cache (rebuild nodes)
        state (atom {:nodes nodes :cache cache :root (get cache 0)})]
    (doseq [f (range 10000 10200)] (frame! state f))
    (let [finish (common/observe!)
          mode (common/pacing)
          started (common/measured-at)
          run (assoc (measure state mode) :pacing mode :measured-at started)]
      (finish #(report run %)))))
