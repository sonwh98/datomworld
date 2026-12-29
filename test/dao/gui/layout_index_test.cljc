(ns dao.gui.layout-index-test
  (:require [dao.gui.layout.index :as index]
            #?(:cljd [clojure.test :refer [deftest is testing]]
               :jolt [clojure.test :refer [deftest is testing]]
               :cljs [cljs.test :refer-macros [deftest is testing]]
               :clj [clojure.test :refer [deftest is testing]])))

(deftest extent-and-window-contract
  (let [idx (index/build-index '(3 5 7) {:row-spacing 2})
        empty-index (index/build-index [])]
    (is (= 19.0 (index/total-extent idx)))
    (is (= {:total-extent 19.0 :estimated? true}
           (index/total-extent (index/build-index [3 5 7] {:row-spacing 2 :estimated? true}))))
    (is (= [0.0 5.0 12.0 19.0] (mapv #(index/row->offset idx %) (range 4))))
    (is (= {:row 0 :row-offset 0.0 :intra-offset 4.0} (index/offset->row idx 4)))
    (is (= {:row 1 :row-offset 5.0 :intra-offset 0.0} (index/offset->row idx 5)))
    (is (= {:row 2 :row-offset 12.0 :intra-offset 7.0} (index/offset->row idx 50)))
    (is (= {:first 0 :last 2 :total-extent 19.0 :estimated? false
            :rows [{:index 0 :offset 0.0 :extent 3.0}
                   {:index 1 :offset 5.0 :extent 5.0}
                   {:index 2 :offset 12.0 :extent 7.0}]}
           (index/window idx 5 7 1)))
    (is (= [1] (mapv :index (:rows (index/window idx 5 7 0)))))
    (is (empty? (:rows (index/window idx 19 5 2))))
    (is (empty? (:rows (index/window idx 0 0 2))))
    (is (= 0.0 (index/row->offset empty-index 0)))
    (is (nil? (index/offset->row empty-index 0)))
    (is (= {:first nil :last nil :rows [] :total-extent 0.0 :estimated? false}
           (index/window empty-index 0 5 2)))))

(deftest canonical-rounding
  (let [idx (index/build-index [0.0000015 0.0000025 0.0000035] {:row-spacing -0.0})]
    (is (= [0.0 0.000002 0.000004 0.000008]
           (mapv #(index/row->offset idx %) (range 4))))
    (is (= {:row 0 :row-offset 0.0 :intra-offset 0.0} (index/offset->row idx -0.0)))
    (is (= 0.00001 (index/total-extent (index/update-extent idx 2 0.0000055))))))

(deftest fixed-and-sparse-replacement
  (let [opts {:row-spacing 1 :estimated? true}
        fixed (index/fixed-index 1667 4 opts)
        dense (index/build-index (repeat 1667 4) opts)
        replacements [[0 1] [511 8] [512 2] [1666 7] [511 3]]
        updated (index/update-extents fixed replacements)
        expected (index/update-extents dense replacements)]
    (is (= (index/total-extent dense) (index/total-extent fixed)))
    (is (= (index/total-extent expected) (index/total-extent updated)))
    (doseq [row [0 31 500 511 512 513 1024 1650 1667]]
      (is (= (index/row->offset expected row) (index/row->offset updated row))))
    (doseq [offset [-5 25 2499 2558 2562 5000 8310 10000]]
      (is (= (index/offset->row expected offset) (index/offset->row updated offset)))
      (is (= (index/window expected offset 170 6) (index/window updated offset 170 6)))
      (is (= (index/window dense offset 170 6) (index/window fixed offset 170 6))))
    (is (= 2555.0 (index/row->offset fixed 511)))
    (is (= 0.0 (index/total-extent (index/fixed-index 0 4 {:row-spacing 1}))))))

(deftest large-uniform-index
  (let [n 1000000000000
        fixed (index/fixed-index n 0.000001 {})
        updated (index/update-extent fixed (dec n) 0.000003)]
    (is (= 1000000.0 (index/total-extent fixed)))
    (is (= 1000000.000002 (index/total-extent updated)))
    (is (= {:row (dec n) :row-offset 999999.999999 :intra-offset 0.000002}
           (index/offset->row updated 1000000.000001)))
    (is (= [(- n 3) (- n 2) (dec n)]
           (mapv :index (:rows (index/window updated 1000000.0 0.000001 2)))))))

(deftest preserve-stable-anchor
  (let [old (index/build-index [10 20 30 40])
        grown (index/update-extent old 0 18)
        shrunk (index/update-extent old 0 3)
        ids {:a 0 :b 1 :c 2 :d 3}]
    (is (= 43.0 (index/preserve-anchor old grown 35 :c ids)))
    (is (= 28.0 (index/preserve-anchor old shrunk 35 :c ids)))
    (is (= 15.0 (index/preserve-anchor old old 35 :c (assoc ids :c 1))))
    (is (= 38.0 (index/preserve-anchor old grown -900 :a (assoc ids :a 2))))
    (is (= 100.0 (index/preserve-anchor old old 900 :d ids)))
    (is (= 6.0 (index/preserve-anchor old (index/build-index [2 4]) 35 :c {})))
    (is (= 0.0 (index/preserve-anchor old (index/build-index []) 35 :c {})))
    (is (= 31.999999 (index/preserve-anchor old (index/update-extent old 2 2) 35 :c ids)))))

(defn- next-seed [seed]
  (mod (* seed 48271) 2147483647))

(defn- units [ticks]
  (/ ticks 1e6))

(deftest replacements-match-prefix-oracle
  (let [initial (mapv #(+ 1 (mod (* % 93041) 27000000)) (range 1037))
        spacing 167777
        base (index/build-index (mapv units initial) {:row-spacing (units spacing)})]
    (loop [i 0, seed 8871, extents initial, idx base]
      (if (= i 150)
        (is (= (units (+ (reduce + initial) (* spacing (dec (count initial)))))
               (index/total-extent base)))
        (let [new-seed (next-seed seed)
              row (mod seed (count extents))
              ticks (inc (mod new-seed 52000000))
              extents (assoc extents row ticks)
              idx (index/update-extent idx row (units ticks))
              padded-prefix (vec (reductions + 0 (map #(+ % spacing) extents)))
              total (- (peek padded-prefix) spacing)
              prefix (assoc padded-prefix (count extents) total)
              offset (mod (next-seed new-seed) total)
              visible (dec (count (take-while #(<= % offset) prefix)))
              height (+ 1 (mod new-seed 150000000))
              end (count (take-while #(< % (+ offset height)) (pop prefix)))
              overscan (mod seed 36)
              expected (mapv (fn [row] {:index row :offset (units (nth prefix row))
                                        :extent (units (nth extents row))})
                             (range (max 0 (- visible overscan))
                                    (min (count extents) (+ end overscan))))]
          (is (= (units total) (index/total-extent idx)))
          (is (= (mapv units prefix) (mapv #(index/row->offset idx %) (range (count prefix)))))
          (is (= {:row visible :row-offset (units (nth prefix visible))
                  :intra-offset (units (- offset (nth prefix visible)))}
                 (index/offset->row idx (units offset))))
          (is (= expected (:rows (index/window idx (units offset) (units height) overscan))))
          (recur (inc i) new-seed extents idx))))))

(defn- fixture-extent [row]
  (+ 16 (mod (* 37 row) 16)))

#?(:cljd nil
   :jolt nil
   :cljs nil
   :clj
   (do
     (defn- work-counts [query]
       (let [child-at @#'index/child-at
             row-stride @#'index/row-stride
             seek @#'index/seek]
         (frequencies
           (with-out-str
             (with-redefs-fn {#'index/child-at (fn [children slot]
                                                 (print "n") (child-at children slot))
                              #'index/row-stride (fn [node slot]
                                                   (print "r") (row-stride node slot))
                              #'index/seek (fn [node target by-row?]
                                             (print "s") (seek node target by-row?))
                              #'index/build-index (fn [& _]
                                                    (throw (ex-info "Unexpected warm rebuild" {})))}
               query)))))

     (defn- counted-build [n]
       (let [out (java.io.StringWriter.)
             idx (binding [*out* out]
                   (index/build-index (map (fn [row] (print "e") (fixture-extent row)) (range n))))]
         (is (= n (count (str out))))
         idx))

     (deftest logarithmic-lookup-and-warm-window
       (let [sizes [1000 10000 100000]
             indexes (mapv counted-build sizes)
             lookups (mapv (fn [n idx]
                             (let [row (dec (* 512 (quot n 512)))
                                   offset (index/row->offset idx row)]
                               [(work-counts #(index/offset->row idx offset))
                                (work-counts #(index/row->offset idx row))
                                (work-counts #(index/update-extent idx row 41))]))
                           sizes indexes)
             idx (peek indexes)
             queries (mapv #(* % 17051) (range 120))
             windows (mapv #(index/window idx % 480 4) queries)
             work (mapv (fn [offset] (work-counts #(index/window idx offset 480 4))) queries)]
         (doseq [[levels operations] (map vector [2 3 3] lookups)
                 [operation counts] (map vector [:offset-to-row :row-to-offset :replacement] operations)]
           (testing (str operation " at " levels " branch levels " counts)
             (is (<= levels (get counts \n 0) (* 16 levels)))
             (is (<= 1 (get counts \r 0) (if (= operation :replacement) 1 32)))
             (is (= (if (= operation :replacement) 0 1) (get counts \s 0)))))
         (doseq [[result counts] (map vector windows work)]
           (let [rows (:rows result)]
             (is (<= 20 (count rows) 40))
             (is (= 1 (get counts \s 0)))
             (is (<= (get counts \r 0) (+ 32 4 (* 2 (count rows)))))
             (is (<= (get counts \n 0) (+ 48 (count rows))))))
         (let [result (index/window idx 1888888 67200 1000)
               rows (count (:rows result))
               counts (work-counts #(index/window idx 1888888 67200 1000))]
           (is (< 4700 rows 5000))
           (is (= 1 (get counts \s 0)))
           (is (<= (get counts \n 0) (+ 48 (* 2 (inc (quot rows 32))))))
           (is (<= (get counts \r 0) (+ 32 1000 (* 2 rows)))))
         (println "G6 child reads for offset lookup, row lookup, replacement by size"
                  (mapv (fn [n operations] [n (mapv #(get % \n 0) operations)]) sizes lookups))
         (println "G6 maximum warm window child and row reads across 120 queries"
                  [(reduce max (map #(get % \n 0) work))
                   (reduce max (map #(get % \r 0) work))])))

     (defn- percentile-ms [sorted-nanos p]
       (/ (nth sorted-nanos (dec (long (Math/ceil (* p (count sorted-nanos)))))) 1e6))

     ;; Run with test on the classpath. Timings are outside correctness tests.
     (defn benchmark-jvm []
       (let [n 100000, viewport 480, overscan 4, warmup 20000, samples 10000
             extents (mapv fixture-extent (range n))
             start (System/nanoTime)
             idx (index/build-index extents)
             cold-ms (/ (- (System/nanoTime) start) 1e6)
             offset #(mod (* % 17051) 2349000)
             scroll #(index/window idx (offset %) viewport overscan)
             checksum (reduce (fn [sum i] (+ sum (:first (scroll i)))) 0 (range warmup))
             [times minimum maximum checksum]
             (loop [i 0, times [], minimum n, maximum 0, checksum checksum]
               (if (= i samples)
                 [(vec (sort times)) minimum maximum checksum]
                 (let [start (System/nanoTime)
                       result (scroll (+ i warmup))
                       elapsed (- (System/nanoTime) start)
                       rows (count (:rows result))]
                   (recur (inc i) (conj times elapsed) (min minimum rows) (max maximum rows)
                          (+ checksum (:first result))))))
             visible-counts (mapv #(count (:rows (index/window idx (offset %) viewport 0)))
                                  (range warmup (+ warmup samples)))
             replace-at #(index/update-extent idx (mod (* % 17051) n) 41)
             update-warmup (reduce (fn [sum i] (+ sum (index/total-extent (replace-at i))))
                                   0 (range warmup))
             update-times (sort (mapv (fn [i]
                                       (let [start (System/nanoTime)
                                             result (replace-at i)
                                             elapsed (- (System/nanoTime) start)]
                                         (assert (> (index/total-extent result) (index/total-extent idx)))
                                         elapsed)) (range samples)))]
         {:runtime (System/getProperty "java.runtime.version")
          :vm (System/getProperty "java.vm.name") :clojure (clojure-version)
          :os (System/getProperty "os.name") :arch (System/getProperty "os.arch")
          :rows n :viewport viewport :overscan-per-side overscan :warmup warmup :samples samples
          :visible-min (reduce min visible-counts) :visible-max (reduce max visible-counts)
          :realized-min minimum :realized-max maximum :checksum checksum
          :update-warmup-checksum update-warmup
          :cold-build-ms cold-ms
          :window-p50-ms (percentile-ms times 0.50) :window-p95-ms (percentile-ms times 0.95)
          :update-p50-ms (percentile-ms update-times 0.50) :update-p95-ms (percentile-ms update-times 0.95)}))))
