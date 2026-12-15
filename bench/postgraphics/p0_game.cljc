(ns bench.postgraphics.p0-game
  (:require
    [bench.postgraphics.p0-common :as common]
    [dao.jing :as jing]
    [dao.postgraphics.validation :as validation]
    #?(:jolt [jolt.scheme :as scheme])))


(defn build-topology
  []
  {:root [:entities :rigs :static]
   :entities (vec (range 2000))
   :rigs (mapv #(vec (range % (+ % 32))) (range 2000 5200 32))
   :static (vec (range 5200 10000))})


#?(:clj (declare copy-bytes aliases? assemble! valid? host-bytes same? scratch))


;; Column-major matrices. Keep joint angles for independent limit checks.
#?(:cljs
   (do
     (defn scratch
       [n]
       (js/Float32Array. n))
     (defn assemble!
       [ts ps angles f]
       (dotimes [i 5200]
         (let [joint? (>= i 2000)
               j (if joint? (- i 2000) i)
               a (if joint? ps ts)
               k (* 16 j)
               angle (js/Math.sin (+ (* 0.01 f) (* 0.02 j)))
               c (js/Math.cos angle)
               s (js/Math.sin angle)]
           (when joint? (aset angles j angle))
           (aset a k c) (aset a (+ k 1) s)
           (aset a (+ k 2) 0) (aset a (+ k 3) 0)
           (aset a (+ k 4) (- s)) (aset a (+ k 5) c)
           (aset a (+ k 6) 0) (aset a (+ k 7) 0)
           (aset a (+ k 8) 0) (aset a (+ k 9) 0)
           (aset a (+ k 10) 1) (aset a (+ k 11) 0)
           (aset a (+ k 12) (if joint? 0 (+ j (* 0.01 f))))
           (aset a (+ k 13) 0) (aset a (+ k 14) 0) (aset a (+ k 15) 1))))
     (defn valid?
       [a limit finite?]
       (loop [i 0]
         (or (= i (.-length a))
             (let [x (aget a i)]
               (and (finite? x) (<= (- limit) x limit) (recur (inc i)))))))
     (defn copy-bytes
       [a]
       (js/Uint8Array. (js/Uint8Array. (.-buffer a))))
     (defn aliases?
       [a b]
       (identical? (.-buffer a) (.-buffer b)))
     (defn same?
       [a b]
       (and (= (.-length a) (.-length b))
            (loop [i 0]
              (or (= i (.-length a))
                  (and (= (aget a i) (aget b i)) (recur (inc i)))))))
     (def host-bytes identity))
   :jolt
   (do
     (def scratch (scheme/eval-string "(lambda (n) (make-bytevector (* 4 n)))"))
     (def assemble!
       (scheme/eval-string
         "(lambda (ts ps angles f)
            (define (put a k x)
              (bytevector-ieee-single-set! a k x (endianness little)))
            (do ([i 0 (+ i 1)]) ((= i 5200))
              (let* ([joint (>= i 2000)] [j (if joint (- i 2000) i)]
                     [a (if joint ps ts)] [k (* 64 j)]
                     [angle (sin (+ (* 0.01 f) (* 0.02 j)))]
                     [c (cos angle)] [s (sin angle)])
                (when joint (put angles (* 4 j) angle))
                (put a k c) (put a (+ k 4) s)
                (put a (+ k 8) 0.0) (put a (+ k 12) 0.0)
                (put a (+ k 16) (- s)) (put a (+ k 20) c)
                (put a (+ k 24) 0.0) (put a (+ k 28) 0.0)
                (put a (+ k 32) 0.0) (put a (+ k 36) 0.0)
                (put a (+ k 40) 1.0) (put a (+ k 44) 0.0)
                (put a (+ k 48) (if joint 0.0 (+ j (* 0.01 f))))
                (put a (+ k 52) 0.0) (put a (+ k 56) 0.0) (put a (+ k 60) 1.0))))"))
     (def valid?
       (scheme/eval-string
         "(lambda (a limit finite)
            (let loop ([k 0])
              (or (= k (bytevector-length a))
                  (let ([x (bytevector-ieee-single-ref a k (endianness little))])
                    (and (finite x) (<= (- limit) x limit) (loop (+ k 4)))))))"))
     (def copy-bytes (scheme/proc "bytevector-copy"))
     (def aliases? (scheme/proc "eq?"))
     (def same? (scheme/proc "bytevector=?"))
     (def bv-size (scheme/proc "bytevector-length"))
     (def bv-get (scheme/proc "bytevector-u8-ref"))
     ;; Jing accepts Jolt byte arrays. Convert only during audits.
     (defn host-bytes
       [a]
       (let [n (bv-size a) out (byte-array n)]
         (dotimes [i n] (aset out i (unchecked-byte (bv-get a i))))
         out))))


(defn seal
  [a]
  (let [b (copy-bytes a)]
    (when (or (identical? a b) (aliases? a b))
      (throw (ex-info "Writable alias" {})))
    b))


(defn frame!
  [[ts ps angles] published g f]
  (let [start (common/now)
        topology (:topology @published)
        _ (assemble! ts ps angles f)
        rev (persistent! (-> (transient []) (conj! g) (conj! f)))
        assembled (common/now)
        _ (when-not (and (valid? ts 2200 validation/finite-number?)
                         (valid? ps 1 validation/finite-number?)
                         (valid? angles 6.283185307179586 validation/finite-number?))
            (throw (ex-info "Invalid motion" {:frame f})))
        validated (common/now)
        transforms (seal ts)
        poses (seal ps)
        sealed (common/now)]
    (reset! published {:frame f :gen g :topology topology
                       :transforms transforms :poses poses :rev rev})
    (let [end (common/now)]
      [(- end start) (- assembled start) (- validated assembled)
       (- sealed validated) (- end sealed)])))


(defn retain!
  [{:keys [transforms poses] :as published} digest?]
  (let [snapshot [(seal transforms) (seal poses)]
        start (common/now)
        ;; First demand for the digest, outside the motion path.
        digest (when digest?
                 (jing/content-hash [(host-bytes transforms) (host-bytes poses)]))]
    {:published published :snapshot snapshot :digest digest
     :digest-ms (when digest? (- (common/now) start))}))


(defn audit!
  [{:keys [published snapshot digest]}]
  (let [[t p] snapshot
        start (common/now)
        full (jing/content-hash (mapv host-bytes [t p]))]
    (when-not (= digest full)
      (throw (ex-info "Lazy digest mismatch" {:frame (:frame published)})))
    (- (common/now) start)))


(defn verify-topology!
  [topology published]
  (when-not (identical? topology (:topology published))
    (throw (ex-info "Published topology replaced" {:frame (:frame published)}))))


(defn measure
  [owner published topology mode]
  (loop [f 1 deadline (common/now) samples [] retained [] live {} audits []]
    (if (> f 10000)
      (do
        ;; Publish a final untimed motion frame before auditing frame 10000.
        (frame! owner published 1 f)
        (verify-topology! topology @published)
        (doseq [{:keys [published snapshot]} retained
                :let [[t p] snapshot]]
          (when-not (and (same? (:transforms published) t) (same? (:poses published) p))
            (throw (ex-info "Retained bytes changed" {:frame (:frame published)}))))
        (let [audits (conj audits (audit! (peek retained)))]
          {:samples samples :post-gc-live-bytes live :topology (jing/content-hash topology)
           :snapshots (count retained) :retention-checks-passed (count retained)
           :topology-checks-passed f :lazy-vs-full-checks-passed (count audits)
           :digest-ms {:retention (common/stats (keep :digest-ms retained))
                       :deferred (common/stats audits)}
           :retained-payload-bytes (* 2 5200 64 (count retained))}))
      (do
        (common/pace! mode deadline)
        (let [start (common/now)
              row (conj (frame! owner published 1 f) (- start deadline))
              current @published
              _ (verify-topology! topology current)
              audits' (if (and (> f 1) (= 1 (mod f 500)))
                        (conj audits (audit! (peek retained)))
                        audits)
              pins (if (zero? (mod f 100))
                     (conj retained (retain! current (zero? (mod f 500))))
                     retained)
              live' (if (contains? #{1000 5000 10000} f)
                      (assoc live f (common/force-live!)) live)]
          (recur (inc f) (+ start common/frame-ms) (conj samples row)
                 pins live' audits'))))))


(defn report
  [run gc]
  (let [rows (:samples run)
        columns [:work-ms :assembly-ms :validation-ms :seal-ms :publish-ms :jitter-ms]
        column (fn [i] (mapv #(nth % i) rows))
        stats (zipmap columns (map #(common/stats (column %)) (range 6)))]
    (common/write-results!
      "game"
      (merge run stats
             {:command (common/env "P0_COMMAND")
              :deadline-misses (common/deadline-misses rows)
              :build #?(:cljs {:shadow-cljs "3.3.5" :transit-cljs "0.8.280"
                               :command "clj -M:cljs -m shadow.cljs.devtools.cli release game"}
                        :default nil)
              :scratch #?(:cljs :float32array :default :bytevector)
              :writes #?(:cljs "Direct typed array stores"
                         :default "One Chez writer per frame avoids per-float seam calls")
              :warmup 200 :frames (count rows) :hz 120 :columns columns
              :phase-total-ms (zipmap [:assembly :validation :seal :publish]
                                      (map #(reduce + (column %)) [1 2 3 4]))
              :gc-scope :includes-checks-and-forced-collections :gc gc
              :p95-limit-ms 2.0 :falsified (>= (:p95 (:work-ms stats)) 2.0)}))))


(defn -main
  []
  (let [topology (build-topology)
        owner [(scratch 32000) (scratch 51200) (scratch 3200)]
        published (atom {:topology topology})]
    (doseq [f (range 200)] (frame! owner published 0 f))
    (let [finish (common/observe!)
          mode (common/pacing)
          started (common/measured-at)
          run (assoc (measure owner published topology mode)
                     :pacing mode :measured-at started)]
      (finish #(report run %)))))
