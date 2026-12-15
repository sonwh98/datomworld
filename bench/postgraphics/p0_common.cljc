(ns bench.postgraphics.p0-common
  (:require
    #?(:cljs [cljs.reader :as reader]
       :jolt [jolt.scheme :as scheme]
       :clj [clojure.edn :as reader])
    #?(:cljs ["fs" :as fs])
    #?(:cljs ["perf_hooks" :refer [PerformanceObserver]])
    #?(:cljs ["v8" :as v8])))


(def runtime #?(:cljs :cljs :jolt :jolt :clj :clj))
(def results-dir #?(:cljs "results/" :default "bench/postgraphics/results/"))


#?(:jolt
   (do
     (def clock
       (scheme/eval-string
         "(lambda () (let ([t (current-time 'time-monotonic)])
                     (+ (* (time-second t) 1000.0) (/ (time-nanosecond t) 1e6))))"))
     (def sleep-ms
       (scheme/eval-string
         "(lambda (ms) (sleep (make-time 'time-duration
                                     (exact (floor (* ms 1e6))) 0)))"))
     (def live (scheme/eval-string "(lambda () (collect (collect-maximum-generation)) (bytes-allocated))"))
     (def allocated (scheme/eval-string "(lambda () (sstats-bytes (statistics)))"))
     (def collections (scheme/eval-string "(lambda () (sstats-gc-count (statistics)))"))
     (def pauses
       (scheme/eval-string
         "(lambda () (let ([t (sstats-gc-real (statistics))])
                      (+ (* (time-second t) 1000.0) (/ (time-nanosecond t) 1e6))))"))))


(defn now
  []
  #?(:cljs (.now js/performance)
     :jolt (clock)
     :clj (/ (System/nanoTime) 1e6)))


#?(:cljs (def sleeper (js/Int32Array. (js/SharedArrayBuffer. 4))))


(defn env
  [k]
  #?(:cljs (aget (.-env js/process) k)
     :jolt ((scheme/proc "getenv") k)
     :clj (System/getenv k)))


(defn pacing
  []
  (case (or (env "P0_PACING") "spin")
    "spin" :spin
    "sleep" :sleep
    (throw (ex-info "Invalid P0_PACING" {}))))


(defn measured-at
  []
  #?(:cljs (.toISOString (js/Date.))
     :jolt ((scheme/eval-string
              "(lambda () (let ([d (current-date 0)])
                 (format \"~4,'0d-~2,'0d-~2,'0dT~2,'0d:~2,'0d:~2,'0dZ\"
                         (date-year d) (date-month d) (date-day d)
                         (date-hour d) (date-minute d) (date-second d))))"))
     :clj (str (java.time.Instant/now))))


(def frame-ms (/ 1000.0 120))


(defn deadline-misses
  [rows]
  (count (filter #(> (+ (first %) (peek %)) frame-ms) rows)))


(defn wait-ms!
  [ms]
  #?(:cljs (.wait js/Atomics sleeper 0 0 ms)
     :jolt (sleep-ms ms)
     :clj (Thread/sleep (long ms) (int (* 1e6 (mod ms 1))))))


(defn pace!
  [mode deadline]
  (let [ms (- deadline (now))]
    (when (pos? ms)
      (case mode
        :sleep (wait-ms! ms)
        :spin (do
                ;; Finish the final 4 ms outside timed work.
                (when (> ms 4) (wait-ms! (- ms 4)))
                (loop [] (when (< (now) deadline) (recur))))))))


(defn stats
  [samples]
  (let [xs (vec (sort samples))
        n (count xs)
        rank #(nth xs (quot (dec (* n %)) 100))]
    {:min (first xs) :max (peek xs) :mean (/ (reduce + xs) (double n))
     :p50 (rank 50) :p95 (rank 95) :p99 (rank 99)}))


(defn force-live!
  []
  #?(:cljs (do
             (js/global.gc)
             (let [heap (.-used_heap_size (v8/getHeapStatistics))
                   buffers (.-arrayBuffers (.memoryUsage js/process))]
               {:heap-bytes heap :array-buffers-bytes buffers
                :total-bytes (+ heap buffers)}))
     :jolt (live)
     :clj (do (System/gc)
              (let [r (Runtime/getRuntime)] (- (.totalMemory r) (.freeMemory r))))))


(defn observe!
  []
  #?(:cljs
     (let [events (atom [])
           observer (PerformanceObserver.
                      (fn [entries _]
                        (doseq [e (.getEntries entries)]
                          (swap! events conj [(.-startTime e) (.-duration e)]))))
           heap #(.-heapUsed (.memoryUsage js/process))
           initial (heap)]
       (.observe observer #js {:entryTypes #js ["gc"]})
       (fn [done]
         (let [delta (- (heap) initial)]
           ;; V8 queues GC entries, then Node schedules observer delivery.
           (js/setImmediate
             (fn []
               (js/setImmediate
                 (fn []
                   (.disconnect observer)
                   (done {:heap-used-delta delta :events-ms @events
                          :collections (count @events)
                          :pause-ms (reduce + 0 (map second @events))}))))))))
     :jolt
     (let [a (allocated) c (collections) p (pauses)]
       (fn [done]
         (done {:allocated-bytes (- (allocated) a)
                :collections (- (collections) c) :pause-ms (- (pauses) p)})))
     :clj (fn [done] (done :unmeasured))))


(defn write-results!
  [bench data]
  (let [path (str results-dir bench "-" (name runtime)
                  (when-let [mode (:pacing data)] (str "-" (name mode))) ".edn")
        env (str results-dir #?(:jolt "env-jolt.edn" :default "env.edn"))
        record (assoc data :runtime runtime :cache-misses :unmeasurable
                      :environment #?(:cljs (reader/read-string (fs/readFileSync env "utf8"))
                                      :jolt (read-string (slurp env))
                                      :clj (reader/read-string (slurp env))))]
    #?(:cljs (fs/writeFileSync path (pr-str record))
       :default (spit path (pr-str record)))
    (println (pr-str (-> record (dissoc :samples) (update :gc dissoc :events-ms))))))
