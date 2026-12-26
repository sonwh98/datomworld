(ns dao.engine
  "Simulation field stage interpreter and A/B ping-pong custody (v11 §3.2.1, V:196-212).

   Pure transition continuations advancing only on correlated result facts.
   Consumes each ordered tick once from :complete generations, halts on stream
   gaps and replays deterministically from the latest verified checkpoint.
   Retains the latest verified checkpoint plus all subsequent ticks until its
   successor checkpoint is verified, then prunes older history cleanly.
   Display deadlines, dropped frames and stalled media have zero vote on
   simulation advancement."
  (:require [dao.jing :as jing]
            [dao.nao.wgpu.word :as word]
            #?(:jolt [jolt.scheme :as scheme]))
  #?(:cljd (:import ["dart:typed_data" ByteData])))


;; =============================================================================
;; Portable IEEE-754 binary32 arithmetic and ULP comparison
;; =============================================================================

(defn finite-f32?
  "True when x is a finite number representable within IEEE-754 binary32 range."
  [x]
  (and (number? x)
       #?(:cljd (.-isFinite (double x))
          :jolt (zero? (- (double x) (double x)))
          :clj (Double/isFinite (double x))
          :cljs (js/isFinite x))
       (<= -3.4028234663852886e38 (double x) 3.4028234663852886e38)))


(defn f32-bits
  "Unsigned 32-bit IEEE-754 binary32 representation of x (0..4294967295).
   Canonicalizes any NaN to 0x7fc00000."
  [x]
  #?(:cljd (let [d (double x)]
             (if (.-isNaN d)
               0x7fc00000
               (let [bd (ByteData. 4)]
                 (.setFloat32 bd 0 d)
                 (.getUint32 bd 0))))
     :jolt ((scheme/eval-string
              "(lambda (x)
                 (let ([v (inexact x)])
                   (if (flnan? v)
                     #x7fc00000
                     (let ([b (make-bytevector 4)])
                       (bytevector-ieee-single-set! b 0 v (endianness little))
                       (bytevector-u32-ref b 0 (endianness little))))))")
            x)
     :clj (let [v (float x)]
            (if (Float/isNaN v)
              0x7fc00000
              (bit-and (long (Float/floatToRawIntBits v)) 0xffffffff)))
     :cljs (if (js/isNaN x)
             0x7fc00000
             (let [buf (js/ArrayBuffer. 4)]
               (aset (js/Float32Array. buf) 0 x)
               (aget (js/Uint32Array. buf) 0)))))


(defn bits->f32
  "Host double holding the exact value of unsigned 32-bit IEEE-754 binary32 bits."
  [bits]
  (let [u (bit-and (long bits) 0xffffffff)]
    #?(:cljd (let [bd (ByteData. 4)]
               (.setUint32 bd 0 u)
               (.getFloat32 bd 0))
       :jolt ((scheme/eval-string
                "(lambda (bits)
                   (let ([b (make-bytevector 4)])
                     (bytevector-u32-set! b 0 bits (endianness little))
                     (bytevector-ieee-single-ref b 0 (endianness little))))")
              u)
       :clj (double (Float/intBitsToFloat (unchecked-int u)))
       :cljs (let [buf (js/ArrayBuffer. 4)]
               (aset (js/Uint32Array. buf) 0 u)
               (aget (js/Float32Array. buf) 0)))))


(defn f32
  "Round x to IEEE-754 binary32."
  [x]
  #?(:cljd (let [bd (ByteData. 4)]
             (.setFloat32 bd 0 (double x))
             (.getFloat32 bd 0))
     :jolt (bits->f32 (f32-bits x))
     :clj (double (float x))
     :cljs (js/Math.fround x)))


(defn f32+
  "Binary32 addition with rounding after the operation (no contraction)."
  [a b]
  (f32 (+ (f32 a) (f32 b))))


(defn f32-
  "Binary32 subtraction with rounding after the operation (no contraction)."
  [a b]
  (f32 (- (f32 a) (f32 b))))


(defn f32*
  "Binary32 multiplication with rounding after the operation (no contraction)."
  [a b]
  (f32 (* (f32 a) (f32 b))))


(defn f32div
  "Binary32 division with rounding after the operation."
  [a b]
  (f32 (/ (f32 a) (f32 b))))


(defn- f32-ordered-int
  "Map finite f32 bits to a monotone signed integer where +0.0 and -0.0 both map to 0."
  [bits]
  (if (>= bits 0x80000000)
    (- (bit-and bits 0x7fffffff))
    bits))


(defn ulp-distance
  "IEEE-754 binary32 ULP distance between two finite numbers, or nil if nonfinite."
  [a b]
  (when (and (finite-f32? a) (finite-f32? b))
    (let [da (f32-ordered-int (f32-bits a))
          db (f32-ordered-int (f32-bits b))
          diff (- da db)]
      (if (neg? diff) (- diff) diff))))


(defn check-finite-field
  "Verify every element in values is finite in binary32 range."
  [values]
  (if-not (vector? values)
    {:status :refused :reason :invalid-field-values}
    (loop [i 0
           n (count values)]
      (if (= i n)
        {:status :ok :count n}
        (let [v (nth values i)]
          (if (finite-f32? v)
            (recur (inc i) n)
            {:status :refused :reason :nonfinite-output :index i :value v}))))))


(def visual-max-ulp 2)
(def visual-near-zero-threshold 1.0e-5)
(def visual-near-zero-abs-tol 1.0e-6)


(defn verify-parity
  "Verify candidate field values against reference values under mode (:exact or :visual).
   - :exact  -> bitwise binary32 equality for every component
   - :visual -> <= 2 f32 ULP per component, or <= 1e-6 abs error when |ref| < 1e-5
   Always rejects nonfinite outputs."
  [mode reference candidate]
  (let [ref-check (check-finite-field reference)
        cand-check (check-finite-field candidate)]
    (cond
      (not= :ok (:status ref-check)) ref-check
      (not= :ok (:status cand-check)) cand-check
      (not= (count reference) (count candidate))
      {:status :refused :reason :length-mismatch
       :reference-count (count reference) :candidate-count (count candidate)}
      (not (#{:exact :visual} mode))
      {:status :refused :reason :invalid-mode :mode mode}
      :else
      (loop [i 0
             n (count reference)
             max-ulp 0
             max-near-zero 0.0]
        (if (= i n)
          {:status :ok :mode mode :count n :max-ulp max-ulp :max-near-zero-abs max-near-zero}
          (let [r (f32 (nth reference i))
                c (f32 (nth candidate i))]
            (if (= :exact mode)
              (let [rb (f32-bits r)
                    cb (f32-bits c)]
                (if (= rb cb)
                  (recur (inc i) n max-ulp max-near-zero)
                  {:status :refused :reason :parity-violation :mode :exact :index i
                   :reference r :candidate c :reference-bits rb :candidate-bits cb}))
              (let [abs-r (if (neg? r) (- r) r)
                    err (let [d (- c r)] (if (neg? d) (- d) d))
                    u (ulp-distance r c)]
                (if (< abs-r visual-near-zero-threshold)
                  (if (<= err visual-near-zero-abs-tol)
                    (recur (inc i) n max-ulp (max max-near-zero err))
                    {:status :refused :reason :parity-violation :mode :visual :index i
                     :reference r :candidate c :abs-error err :tolerance visual-near-zero-abs-tol})
                  (if (<= u visual-max-ulp)
                    (recur (inc i) n (max max-ulp u) max-near-zero)
                    {:status :refused :reason :parity-violation :mode :visual :index i
                     :reference r :candidate c :ulp u :max-ulp visual-max-ulp}))))))))))


;; =============================================================================
;; Deterministic CPU kernels (disjoint writes & fixed reduction tree)
;; =============================================================================

(defn fixed-reduction-sum
  "Deterministic pairwise binary reduction tree in binary32.
   Eliminates parallel floating-point reassociation."
  [values]
  (let [n (count values)]
    (cond
      (zero? n) (f32 0.0)
      (= 1 n) (f32 (nth values 0))
      :else
      (loop [level (mapv f32 values)]
        (let [cnt (count level)]
          (if (= 1 cnt)
            (nth level 0)
            (recur
              (loop [i 0
                     acc (transient [])]
                (cond
                  (>= i cnt) (persistent! acc)
                  (= (inc i) cnt) (persistent! (conj! acc (nth level i)))
                  :else (recur (+ i 2)
                               (conj! acc (f32+ (nth level i) (nth level (inc i))))))))))))))


(defn- wrap-f32
  [x lo hi]
  (let [span (f32- hi lo)]
    (if (<= span 0.0)
      (f32 x)
      (loop [v (f32 x)
             guard 0]
        (cond
          (>= guard 64) v
          (< v lo) (recur (f32+ v span) (inc guard))
          (>= v hi) (recur (f32- v span) (inc guard))
          :else v)))))


(defn advect-step-cpu
  "Reference exact binary32 advection step over interleaved [pos vel ...] pairs.
   Disjoint writes per particle, fixed operation order, binary32 rounding per op,
   no contraction or reassociation.
   Parameters:
     :step     [num den] rational step (default [1 120])
     :drag     scalar drag coefficient (default 0.03)
     :wind     scalar or per-particle wind vector (default 0.0)
     :boundary :wrap or :open (default :wrap)
     :bounds   [lo hi] wrap domain (default [0.0 100.0])"
  [prev-values {:keys [step drag wind boundary bounds]
                :or {step [1 120] drag 0.03 wind 0.0 boundary :wrap bounds [0.0 100.0]}}]
  (let [[num den] step
        dt (f32div (f32 num) (f32 den))
        drag-f (f32 drag)
        drag-factor (f32- (f32 1.0) (f32* drag-f dt))
        [lo hi] (mapv f32 bounds)
        n (quot (count prev-values) 2)
        wind-vec? (vector? wind)]
    (loop [i 0
           out (transient [])]
      (if (= i n)
        (persistent! out)
        (let [idx (* i 2)
              p (f32 (nth prev-values idx))
              v (f32 (nth prev-values (inc idx)))
              w (f32 (if wind-vec? (nth wind i 0.0) wind))
              v-damped (f32* v drag-factor)
              v-next (f32+ v-damped (f32* w dt))
              p-raw (f32+ p (f32* v-next dt))
              p-next (if (= :wrap boundary) (wrap-f32 p-raw lo hi) p-raw)]
          (recur (inc i) (-> out (conj! p-next) (conj! v-next))))))))


(defn field-digest
  "Canonical BLAKE3-256 digest of a sealed immutable [field-id tick] revision."
  [field-id tick generation values]
  (jing/content-hash {:field-id field-id
                      :tick tick
                      :generation generation
                      :bits (mapv f32-bits values)}))


;; =============================================================================
;; Stage descriptor validation & upfront backend selection (D6)
;; =============================================================================

(defn- positive-int?
  [x]
  (and (integer? x) (pos? x)))


(defn- step-rational?
  [x]
  (and (vector? x) (= 2 (count x)) (every? positive-int? x)))


(defn validate-stage
  "Validate a dao.engine simulation stage descriptor per v11 §3.2.1."
  [stage]
  (cond
    (not (map? stage))
    {:status :refused :reason :invalid-stage :detail :not-a-map}
    (not (keyword? (:dao.engine.simulation/stage stage)))
    {:status :refused :reason :invalid-stage :field :dao.engine.simulation/stage}
    (not (keyword? (:output stage)))
    {:status :refused :reason :invalid-stage :field :output}
    (not= :complete (:retention stage))
    {:status :refused :reason :invalid-retention
     :expected :complete :observed (:retention stage)}
    (not (step-rational? (:step stage)))
    {:status :refused :reason :invalid-step :observed (:step stage)}
    (not= :f32 (:precision stage))
    {:status :refused :reason :unsupported-precision :observed (:precision stage)}
    (not (#{:exact :visual} (get stage :mode :exact)))
    {:status :refused :reason :invalid-mode :observed (:mode stage)}
    (not (#{:disjoint :fixed-reduction-tree} (get stage :write-policy :disjoint)))
    {:status :refused :reason :invalid-write-policy :observed (:write-policy stage)}
    (not (#{:cpu :wgpu} (get stage :backend :cpu)))
    {:status :refused :reason :invalid-backend :observed (:backend stage)}
    (and (contains? stage :buffer-budget)
         (not (and (integer? (:buffer-budget stage)) (<= 2 (:buffer-budget stage)))))
    {:status :refused :reason :invalid-buffer-budget :observed (:buffer-budget stage)}
    :else
    {:status :ok}))


(defn- gpu-descriptor-supported?
  "True when the stage descriptor's boundary and kernel are supported by the
   portable WGSL compute kernel."
  [stage]
  (let [boundary (get stage :boundary :wrap)
        kernel-def (get-in stage [:kernel :definition])]
    (and (boolean (#{:wrap :open} boundary))
         (or (nil? kernel-def) (= :hash/advect kernel-def)))))


(defn select-backend
  "Select execution backend upfront per D6 / V:212.
   In :exact mode, if GPU cannot guarantee bitwise binary32 CPU parity,
   selects :cpu upfront before starting. Also selects :cpu upfront when
   the stage descriptor uses a boundary or kernel unsupported by WGSL."
  [stage capabilities]
  (let [mode (get stage :mode :exact)
        requested (get stage :backend :cpu)
        gpu-ok? (boolean (:wgpu-available? capabilities))
        descriptor-ok? (gpu-descriptor-supported? stage)
        exact-gpu? (boolean (and gpu-ok? descriptor-ok? (:exact-f32-parity? capabilities)))]
    (cond
      (and (= :wgpu requested) (not descriptor-ok?))
      {:backend :cpu :reason :unsupported-gpu-descriptor-cpu-upfront}

      (= :exact mode)
      (if (and (= :wgpu requested) exact-gpu?)
        {:backend :wgpu :reason :exact-gpu-verified}
        {:backend :cpu
         :reason (if (= :wgpu requested)
                   :exact-mode-cpu-upfront
                   :requested-cpu)})

      (= :visual mode)
      (if (and (= :wgpu requested) gpu-ok?)
        {:backend :wgpu :reason :visual-gpu-selected}
        {:backend :cpu
         :reason (if (= :wgpu requested)
                   :gpu-unavailable-cpu-fallback
                   :requested-cpu)})

      :else
      {:backend :cpu :reason :default-cpu})))


;; =============================================================================
;; A/B Ping-Pong Buffer Custody (§6.2 revision rules, V:207-208)
;; =============================================================================

(defn- make-custody
  [epoch budget]
  {:epoch epoch
   :budget (max 2 (or budget 2))
   :active-read :buf/a
   :next-alloc-idx 2
   :buffers {:buf/a {:id :buf/a :state :readable :revision word/one :tick 0
                     :leases #{} :submitted-readers #{}}
             :buf/b {:id :buf/b :state :free :revision word/one :tick nil
                     :leases #{} :submitted-readers #{}}}})


(defn can-reuse-buffer?
  "True only when buffer is free: not active-read, not writing, not quarantined,
   and all reader leases and submitted readers have retired."
  [state buf-id]
  (let [custody (:custody state)
        buf (get-in custody [:buffers buf-id])]
    (boolean
      (and buf
           (= :free (:state buf))
           (not= buf-id (:active-read custody))
           (empty? (:leases buf))
           (empty? (:submitted-readers buf))))))


(defn- maybe-free-buffer
  [custody buf-id]
  (let [buf (get-in custody [:buffers buf-id])]
    (if (and buf
             (= :readable (:state buf))
             (not= buf-id (:active-read custody))
             (empty? (:leases buf))
             (empty? (:submitted-readers buf)))
      (assoc-in custody [:buffers buf-id :state] :free)
      custody)))


(defn- acquire-write-buffer
  [custody]
  (let [active (:active-read custody)
        free-id (first (keep (fn [[id buf]]
                               (when (and (not= id active)
                                          (= :free (:state buf))
                                          (empty? (:leases buf))
                                          (empty? (:submitted-readers buf)))
                                 id))
                             (sort-by key (:buffers custody))))]
    (cond
      free-id
      [(assoc-in custody [:buffers free-id :state] :writing) free-id]

      (< (count (:buffers custody)) (:budget custody))
      (let [idx (:next-alloc-idx custody)
            new-id (keyword "buf" (str "extra-" idx))
            custody' (-> custody
                         (update :next-alloc-idx inc)
                         (assoc-in [:buffers new-id]
                                   {:id new-id :state :writing :revision word/one
                                    :tick nil :leases #{} :submitted-readers #{}}))]
        [custody' new-id])

      :else
      [custody nil])))


(defn- commit-write-buffer
  [custody write-id tick]
  (let [old-read (:active-read custody)
        next-rev (word/add (get-in custody [:buffers write-id :revision] word/one) word/one)
        custody' (-> custody
                     (assoc :active-read write-id)
                     (assoc-in [:buffers write-id :state] :readable)
                     (assoc-in [:buffers write-id :tick] tick)
                     (assoc-in [:buffers write-id :revision] next-rev))]
    (maybe-free-buffer custody' old-read)))


(defn- quarantine-write-buffer
  [custody write-id reason]
  (-> custody
      (assoc-in [:buffers write-id :state] :quarantined)
      (assoc-in [:buffers write-id :quarantine-reason] reason)))


(defn- has-quarantined-buffer?
  [state]
  (boolean
    (or (= :halted-quarantine (:status state))
        (some #(= :quarantined (:state %))
              (vals (get-in state [:custody :buffers]))))))


(defn- has-active-readers?
  [state]
  (boolean
    (or (some #(or (seq (:leases %)) (seq (:submitted-readers %)))
              (vals (get-in state [:custody :buffers])))
        (some #(or (seq (:leases %)) (seq (:submitted-readers %)))
              (vals (:published state))))))


(defn- buffer-matches-revision?
  [state entry]
  (let [custody (:custody state)
        buf-id (:buffer entry)
        buf (get-in custody [:buffers buf-id])]
    (boolean
      (and buf
           (= (:epoch custody) (:buffer-epoch entry))
           (= (:revision buf) (:buffer-revision entry))
           (= (:tick buf) (:tick entry))
           (= :readable (:state buf))))))


(defn acquire-reader-lease
  "Pin revision [field-id tick] under lease-id.
   If the physical buffer still holds this exact [epoch revision tick], pins
   the buffer so it cannot be reused. If the physical buffer has already been
   reused or fenced to a new epoch, resolves the immutable retained revision
   without returning or pinning the reused physical buffer."
  [state revision lease-id]
  (if-let [entry (get-in state [:published revision])]
    (if (buffer-matches-revision? state entry)
      (let [buf-id (:buffer entry)]
        [(-> state
             (update-in [:published revision :leases] (fnil conj #{}) lease-id)
             (update-in [:custody :buffers buf-id :leases] conj lease-id))
         {:status :ok
          :revision revision
          :backing :buffer
          :buffer buf-id
          :buffer-epoch (:buffer-epoch entry)
          :buffer-revision (:buffer-revision entry)
          :values (:values entry)
          :digest (:digest entry)
          :lease lease-id}])
      [(update-in state [:published revision :leases] (fnil conj #{}) lease-id)
       {:status :ok
        :revision revision
        :backing :retained-immutable
        :buffer nil
        :values (:values entry)
        :digest (:digest entry)
        :lease lease-id}])
    [state {:status :refused :reason :unknown-revision :revision revision}]))


(defn release-reader-lease
  "Release lease-id on revision. Retires physical buffer to :free if the lease
   was pinned to it, no readers remain, and it is no longer active-read."
  [state revision lease-id]
  (if-let [entry (get-in state [:published revision])]
    (let [buf-id (:buffer entry)
          pinned-buf? (contains? (get-in state [:custody :buffers buf-id :leases]) lease-id)
          state' (-> state
                     (update-in [:published revision :leases] disj lease-id)
                     (cond-> pinned-buf?
                       (-> (update-in [:custody :buffers buf-id :leases] disj lease-id)
                           (update :custody maybe-free-buffer buf-id))))]
      [state' {:status :ok
               :revision revision
               :buffer (when pinned-buf? buf-id)
               :lease lease-id}])
    [state {:status :refused :reason :unknown-revision :revision revision}]))


(defn register-submitted-reader
  "Record a submitted GPU reader on revision's physical buffer until completion
   retires it. Refuses if the physical buffer no longer holds this revision."
  [state revision reader-id]
  (if-let [entry (get-in state [:published revision])]
    (if (buffer-matches-revision? state entry)
      (let [buf-id (:buffer entry)]
        [(-> state
             (update-in [:published revision :submitted-readers] (fnil conj #{}) reader-id)
             (update-in [:custody :buffers buf-id :submitted-readers] conj reader-id))
         {:status :ok
          :revision revision
          :buffer buf-id
          :buffer-epoch (:buffer-epoch entry)
          :buffer-revision (:buffer-revision entry)
          :reader reader-id}])
      [state {:status :refused
              :reason :buffer-reused
              :revision revision
              :buffer (:buffer entry)
              :expected-buffer-epoch (:buffer-epoch entry)
              :expected-buffer-revision (:buffer-revision entry)
              :observed-buffer-epoch (get-in state [:custody :epoch])
              :observed-buffer-revision (get-in state [:custody :buffers (:buffer entry) :revision])}])
    [state {:status :refused :reason :unknown-revision :revision revision}]))


(defn retire-submitted-reader
  "Retire a submitted GPU reader on completion. Frees buffer when eligible."
  [state revision reader-id]
  (if-let [entry (get-in state [:published revision])]
    (let [buf-id (:buffer entry)
          pinned-buf? (contains? (get-in state [:custody :buffers buf-id :submitted-readers]) reader-id)
          state' (-> state
                     (update-in [:published revision :submitted-readers] disj reader-id)
                     (cond-> pinned-buf?
                       (-> (update-in [:custody :buffers buf-id :submitted-readers] disj reader-id)
                           (update :custody maybe-free-buffer buf-id))))]
      [state' {:status :ok
               :revision revision
               :buffer (when pinned-buf? buf-id)
               :reader reader-id}])
    [state {:status :refused :reason :unknown-revision :revision revision}]))


;; =============================================================================
;; Pure Simulation Stage Continuation
;; =============================================================================

(defn open-stage
  "Initialize a simulation stage continuation from a validated stage descriptor,
   initial finite f32 values, and host capabilities."
  ([stage initial-values] (open-stage stage initial-values {}))
  ([stage initial-values capabilities]
   (let [valid (validate-stage stage)
         ref-fn (:reference-fn capabilities)]
     (cond
       (not= :ok (:status valid))
       valid

       (and (contains? capabilities :reference-fn)
            (some? ref-fn)
            (not (fn? ref-fn)))
       {:status :refused :reason :invalid-reference-fn}

       :else
       (let [vals-vec (mapv f32 initial-values)
             fin (check-finite-field vals-vec)]
         (if (not= :ok (:status fin))
           fin
           (let [{:keys [backend reason]} (select-backend stage capabilities)
                 field-id (:output stage)
                 mode (get stage :mode :exact)
                 epoch (get capabilities :epoch 1)
                 generation 1
                 digest (field-digest field-id 0 generation vals-vec)
                 init-rev {:revision [field-id 0]
                           :field-id field-id
                           :tick 0
                           :generation generation
                           :source-generation (:source-generation stage)
                           :backend backend
                           :values vals-vec
                           :digest digest
                           :buffer :buf/a
                           :buffer-epoch epoch
                           :buffer-revision word/one
                           :leases #{}
                           :submitted-readers #{}}
                 checkpoint {:tick 0
                             :generation generation
                             :source-generation (:source-generation stage)
                             :backend backend
                             :values vals-vec
                             :digest digest
                             :verified? true}]
             {:status :ok
              :state {:stage stage
                      :reference-fn ref-fn
                      :field-id field-id
                      :field-length (count vals-vec)
                      :mode mode
                      :backend backend
                      :backend-selection-reason reason
                      :generation generation
                      :source-generation (:source-generation stage)
                      :seen-source-generations (if (some? (:source-generation stage))
                                                 #{(:source-generation stage)}
                                                 #{})
                      :status :running
                      :last-tick 0
                      :next-expected-tick 1
                      :next-request-id word/one
                      :pending-step nil
                      :verified-checkpoint checkpoint
                      :retained-ticks {}
                      :history-pruned-before 0
                      :published {[field-id 0] init-rev}
                      :custody (make-custody epoch (:buffer-budget stage))
                      :external-events-ignored 0}})))))))


(defn current-values
  "Return the latest committed field values."
  [state]
  (get-in state [:published [(:field-id state) (:last-tick state)] :values]))


(defn- default-reference-step
  [prev stage inputs]
  (let [params (merge {:step (:step stage)
                       :boundary (get stage :boundary :wrap)}
                      (when (:bounds stage) {:bounds (:bounds stage)})
                      (get-in stage [:kernel :parameters])
                      inputs)]
    (advect-step-cpu prev params)))


(defn- compute-reference-values
  [state pending]
  (let [ref-fn (or (:reference-fn state) default-reference-step)]
    (ref-fn (current-values state) (:stage state) (:inputs pending))))


(defn submit-tick
  "Submit one ordered tick from an explicit :complete source generation to the
   stage continuation (§4.2). Does NOT advance :last-tick until a correlated
   result fact arrives. Halts on stream gaps; backpressures without skipping
   ticks if all buffers are pinned."
  [state {:keys [tick inputs source-retention
                 source-generation prev-source-generation rotation-handoff-tick]}]
  (let [current-src-gen (:source-generation state)
        retained (get-in state [:retained-ticks tick])
        provenance-matches? (or (nil? retained)
                                (and (= source-generation (:source-generation retained))
                                     (= prev-source-generation (:prev-source-generation retained))
                                     (= rotation-handoff-tick (:rotation-handoff-tick retained))))
        rotation? (and (some? current-src-gen)
                       (some? source-generation)
                       (not= source-generation current-src-gen))
        retained-rotation? (boolean (and retained provenance-matches?))
        valid-rotation? (and rotation?
                             (= prev-source-generation current-src-gen)
                             (= rotation-handoff-tick (:last-tick state))
                             (or (not (contains? (:seen-source-generations state) source-generation))
                                 retained-rotation?)
                             (if (and (integer? source-generation)
                                      (integer? prev-source-generation))
                               (> source-generation prev-source-generation)
                               true))]
    (cond
      (not= :running (:status state))
      [state [{:event :dao.engine/refused :reason :stage-not-running
               :stage-status (:status state) :tick tick}]]

      (some? (:pending-step state))
      [state [{:event :dao.engine/refused :reason :step-in-flight
               :pending-tick (get-in state [:pending-step :tick]) :tick tick}]]

      (nil? source-retention)
      [state [{:event :dao.engine/refused :reason :missing-source-retention
               :tick tick}]]

      (not= :complete source-retention)
      [state [{:event :dao.engine/refused :reason :non-complete-retention
               :observed source-retention :tick tick}]]

      (nil? source-generation)
      [state [{:event :dao.engine/refused :reason :missing-source-generation
               :tick tick}]]

      (and (= tick (:next-expected-tick state)) (not provenance-matches?))
      [state [{:event :dao.engine/refused
               :reason :replay-provenance-mismatch
               :tick tick
               :expected-source-generation (:source-generation retained)
               :observed-source-generation source-generation
               :expected-prev-source-generation (:prev-source-generation retained)
               :observed-prev-source-generation prev-source-generation
               :expected-rotation-handoff-tick (:rotation-handoff-tick retained)
               :observed-rotation-handoff-tick rotation-handoff-tick}]]

      (and rotation? (not valid-rotation?))
      [state [{:event :dao.engine/refused :reason :source-generation-discontinuity
               :expected current-src-gen
               :observed source-generation
               :prev-source-generation prev-source-generation
               :rotation-handoff-tick rotation-handoff-tick
               :last-tick (:last-tick state)
               :tick tick}]]

      (not (and (integer? tick) (pos? tick)))
      [state [{:event :dao.engine/refused :reason :invalid-tick :tick tick}]]

      (< tick (:next-expected-tick state))
      [state [{:event :dao.engine/refused :reason :duplicate-tick
               :tick tick :expected (:next-expected-tick state)}]]

      (> tick (:next-expected-tick state))
      (let [cp-tick (get-in state [:verified-checkpoint :tick])
            state' (-> state
                       (assoc :status :halted-gap)
                       (assoc :gap {:expected (:next-expected-tick state) :observed tick}))]
        [state' [{:event :dao.engine/gap-halted
                  :expected (:next-expected-tick state)
                  :observed tick
                  :checkpoint-tick cp-tick}]])

      :else
      (let [[custody' write-buf] (acquire-write-buffer (:custody state))]
        (if (nil? write-buf)
          [state [{:event :dao.engine/backpressured
                   :reason :buffers-pinned
                   :tick tick
                   :next-expected-tick (:next-expected-tick state)}]]
          (let [req-id (:next-request-id state)
                read-buf (:active-read custody')
                pending (cond-> {:tick tick
                                 :field-id (:field-id state)
                                 :generation (:generation state)
                                 :source-generation source-generation
                                 :backend (:backend state)
                                 :read-buffer read-buf
                                 :write-buffer write-buf
                                 :inputs (or inputs {})
                                 :request-id req-id}
                          rotation? (assoc :prev-source-generation prev-source-generation
                                           :rotation-handoff-tick rotation-handoff-tick))
                state' (-> state
                           (assoc :custody custody')
                           (assoc :pending-step pending)
                           (update :next-request-id word/add word/one))]
            [state' [{:event :dao.engine/step-dispatched
                      :tick tick
                      :field-id (:field-id state)
                      :generation (:generation state)
                      :source-generation source-generation
                      :backend (:backend state)
                      :read-buffer read-buf
                      :write-buffer write-buf
                      :request-id req-id}]]))))))


(defn apply-result-fact
  "Advance the stage continuation on a correlated result fact.
   Requires explicit :request-id matching the in-flight attempt and explicit
   completion :status (:ok or :completed; never defaulted).
   - :acceptance-unknown -> quarantines write buffer and halts stage without publishing.
   - :execution-failed   -> refuses without publishing or advancing.
   - :status :ok/:completed -> validates finiteness, expected field length, parity
                               against independently computed stage reference, and
                               D6 retained digest continuity before publishing and
                               swapping custody."
  [state {:keys [tick field-id generation request-id status acceptance result]}]
  (let [pending (:pending-step state)]
    (cond
      (nil? pending)
      [state [{:event :dao.engine/uncorrelated-fact :reason :no-pending-step
               :tick tick :field-id field-id :generation generation}]]

      (nil? request-id)
      [state [{:event :dao.engine/uncorrelated-fact :reason :missing-request-id
               :expected (select-keys pending [:tick :field-id :generation :request-id])
               :observed {:tick tick :field-id field-id :generation generation}}]]

      (or (not= tick (:tick pending))
          (not= field-id (:field-id pending))
          (not= generation (:generation pending))
          (not= request-id (:request-id pending)))
      [state [{:event :dao.engine/uncorrelated-fact :reason :correlation-mismatch
               :expected (select-keys pending [:tick :field-id :generation :request-id])
               :observed {:tick tick :field-id field-id :generation generation :request-id request-id}}]]

      (or (= :acceptance-unknown acceptance) (= :acceptance-unknown status))
      (let [write-buf (:write-buffer pending)
            custody' (quarantine-write-buffer (:custody state) write-buf :acceptance-unknown)
            state' (-> state
                       (assoc :custody custody')
                       (assoc :pending-step nil)
                       (assoc :status :halted-quarantine))]
        [state' [{:event :dao.engine/buffer-quarantined
                  :buffer write-buf
                  :tick tick
                  :generation generation
                  :reason :acceptance-unknown}]])

      (or (= :execution-failed acceptance)
          (boolean (#{:execution-failed :failed :error} status)))
      (let [write-buf (:write-buffer pending)
            custody' (assoc-in (:custody state) [:buffers write-buf :state] :free)
            state' (-> state
                       (assoc :custody custody')
                       (assoc :pending-step nil))]
        [state' [{:event :dao.engine/step-failed
                  :tick tick
                  :generation generation
                  :reason :execution-failed}]])

      (nil? status)
      [state [{:event :dao.engine/refused :reason :missing-completion-status
               :tick tick :request-id request-id}]]

      (not (#{:ok :completed} status))
      [state [{:event :dao.engine/refused :reason :invalid-completion-status
               :status status :tick tick :request-id request-id}]]

      (and (some? acceptance) (not= :accepted acceptance))
      [state [{:event :dao.engine/refused :reason :unknown-acceptance
               :acceptance acceptance :tick tick :request-id request-id}]]

      :else
      (let [values (if (vector? result) (mapv f32 result) nil)
            fin (check-finite-field values)]
        (cond
          (not= :ok (:status fin))
          (let [write-buf (:write-buffer pending)
                custody' (assoc-in (:custody state) [:buffers write-buf :state] :free)
                state' (-> state
                           (assoc :custody custody')
                           (assoc :pending-step nil))]
            [state' [(assoc fin :event :dao.engine/step-rejected :tick tick)]])

          (not= (count values) (:field-length state))
          (let [write-buf (:write-buffer pending)
                custody' (assoc-in (:custody state) [:buffers write-buf :state] :free)
                state' (-> state
                           (assoc :custody custody')
                           (assoc :pending-step nil))]
            [state' [{:event :dao.engine/step-rejected
                      :reason :length-mismatch
                      :expected-length (:field-length state)
                      :observed-length (count values)
                      :tick tick}]])

          :else
          (let [ref (compute-reference-values state pending)
                parity (verify-parity (:mode state) ref values)]
            (if (not= :ok (:status parity))
              (let [write-buf (:write-buffer pending)
                    custody' (assoc-in (:custody state) [:buffers write-buf :state] :free)
                    state' (-> state
                               (assoc :custody custody')
                               (assoc :pending-step nil))]
                [state' [(assoc parity :event :dao.engine/step-rejected :tick tick)]])
              (let [digest (field-digest field-id tick generation values)
                    retained (get-in state [:retained-ticks tick])]
                (if (and retained
                         (= generation (:generation retained))
                         (not= digest (:digest retained)))
                  (let [write-buf (:write-buffer pending)
                        custody' (assoc-in (:custody state) [:buffers write-buf :state] :free)
                        state' (-> state
                                   (assoc :custody custody')
                                   (assoc :pending-step nil))]
                    [state' [{:event :dao.engine/step-rejected
                              :reason :replay-digest-mismatch
                              :tick tick
                              :expected-digest (:digest retained)
                              :observed-digest digest}]])
                  (let [write-buf (:write-buffer pending)
                        custody' (commit-write-buffer (:custody state) write-buf tick)
                        buf-epoch (:epoch custody')
                        buf-rev (get-in custody' [:buffers write-buf :revision])
                        rev-key [field-id tick]
                        revision {:revision rev-key
                                  :field-id field-id
                                  :tick tick
                                  :generation generation
                                  :source-generation (:source-generation pending)
                                  :backend (:backend pending)
                                  :values values
                                  :digest digest
                                  :buffer write-buf
                                  :buffer-epoch buf-epoch
                                  :buffer-revision buf-rev
                                  :leases #{}
                                  :submitted-readers #{}}
                        retained-entry (cond-> {:tick tick
                                                :generation generation
                                                :source-retention :complete
                                                :source-generation (:source-generation pending)
                                                :inputs (:inputs pending)
                                                :revision rev-key
                                                :digest digest}
                                         (some? (:prev-source-generation pending))
                                         (assoc :prev-source-generation (:prev-source-generation pending)
                                                :rotation-handoff-tick (:rotation-handoff-tick pending)))
                        state' (-> state
                                   (assoc :custody custody')
                                   (assoc :pending-step nil)
                                   (assoc :last-tick tick)
                                   (assoc :next-expected-tick (inc tick))
                                   (assoc :source-generation (:source-generation pending))
                                   (update :seen-source-generations (fnil conj #{}) (:source-generation pending))
                                   (assoc-in [:published rev-key] revision)
                                   (assoc-in [:retained-ticks tick] retained-entry))]
                    [state' [{:event :dao.engine/revision-published
                              :revision rev-key
                              :field-id field-id
                              :tick tick
                              :generation generation
                              :source-generation (:source-generation pending)
                              :backend (:backend pending)
                              :buffer write-buf
                              :buffer-epoch buf-epoch
                              :buffer-revision buf-rev
                              :digest digest}]]))))))))))


(defn verify-checkpoint
  "Verify and promote a committed tick as the latest verified checkpoint (D6).
   Requires the target tick to belong to the current field generation and not
   exceed the committed execution cursor (:last-tick).
   Retains the new verified checkpoint plus all subsequent ticks (> tick),
   and cleanly prunes older retained tick history (<= tick) and unpinned
   published revisions strictly older than the new checkpoint."
  [state tick]
  (let [field-id (:field-id state)
        cp-tick (get-in state [:verified-checkpoint :tick])
        last-tick (:last-tick state)
        current-gen (:generation state)
        entry (get-in state [:published [field-id tick]])]
    (cond
      (nil? entry)
      [state [{:event :dao.engine/refused :reason :unknown-tick :tick tick}]]

      (not= current-gen (:generation entry))
      [state [{:event :dao.engine/refused :reason :checkpoint-generation-mismatch
               :tick tick
               :expected-generation current-gen
               :observed-generation (:generation entry)}]]

      (> tick last-tick)
      [state [{:event :dao.engine/refused :reason :tick-beyond-committed-cursor
               :tick tick :last-tick last-tick}]]

      (< tick cp-tick)
      [state [{:event :dao.engine/refused :reason :checkpoint-regression
               :tick tick :verified-tick cp-tick}]]

      :else
      (let [expected-digest (field-digest field-id tick (:generation entry) (:values entry))]
        (if (not= expected-digest (:digest entry))
          [state [{:event :dao.engine/refused :reason :checkpoint-digest-mismatch :tick tick}]]
          (let [pruned-ticks (vec (sort (filter #(<= % tick) (keys (:retained-ticks state)))))
                kept-retained (into {} (filter (fn [[t _]] (> t tick)) (:retained-ticks state)))
                kept-published (into {}
                                     (filter (fn [[[_ t] rev]]
                                               (or (>= t tick)
                                                   (seq (:leases rev))
                                                   (seq (:submitted-readers rev)))))
                                     (:published state))
                new-cp {:tick tick
                        :generation (:generation entry)
                        :source-generation (:source-generation entry)
                        :backend (:backend entry)
                        :values (:values entry)
                        :digest expected-digest
                        :verified? true}
                state' (-> state
                           (assoc :verified-checkpoint new-cp)
                           (assoc :retained-ticks kept-retained)
                           (assoc :published kept-published)
                           (assoc :history-pruned-before tick))]
            [state' [{:event :dao.engine/checkpoint-verified
                      :tick tick
                      :generation (:generation entry)
                      :digest expected-digest
                      :pruned-ticks pruned-ticks}]]))))))


(defn reset-to-checkpoint
  "Reset execution cursor to the latest verified checkpoint (used for gap
   recovery, backend generation switch, or fenced device recovery).
   - Same-epoch reset refuses if any buffer is quarantined or any active
     readers remain unretired, and preserves monotonic buffer revisions.
   - Strictly newer epoch recovery fences out prior epoch custody and clears
     quarantine.
   - Preserves D6 authoritative :retained-ticks and :published history until
     a successor checkpoint is verified."
  ([state] (reset-to-checkpoint state (get-in state [:custody :epoch])))
  ([state new-epoch]
   (let [old-epoch (get-in state [:custody :epoch])]
     (cond
       (not (and (integer? new-epoch) (>= new-epoch old-epoch)))
       [state [{:event :dao.engine/refused :reason :stale-recovery-epoch
                :old-epoch old-epoch :new-epoch new-epoch}]]

       (and (= new-epoch old-epoch) (has-quarantined-buffer? state))
       [state [{:event :dao.engine/refused :reason :quarantine-requires-epoch-recovery
                :epoch old-epoch}]]

       (and (= new-epoch old-epoch) (has-active-readers? state))
       [state [{:event :dao.engine/refused :reason :active-readers-present
                :epoch old-epoch}]]

       (and (= new-epoch old-epoch) (some? (:pending-step state)))
       [state [{:event :dao.engine/refused :reason :step-in-flight
                :epoch old-epoch}]]

       :else
       (let [cp (:verified-checkpoint state)
             cp-tick (:tick cp)
             field-id (:field-id state)
             cp-rev-key [field-id cp-tick]
             custody' (if (> new-epoch old-epoch)
                        (-> (make-custody new-epoch (get-in state [:custody :budget]))
                            (assoc-in [:buffers :buf/a :tick] cp-tick))
                        (let [c (:custody state)
                              next-rev (word/add (get-in c [:buffers :buf/a :revision] word/one) word/one)
                              reset-bufs (into {}
                                               (map (fn [[id buf]]
                                                      (if (= id :buf/a)
                                                        [id (assoc buf
                                                                   :state :readable
                                                                   :tick cp-tick
                                                                   :revision next-rev
                                                                   :leases #{}
                                                                   :submitted-readers #{})]
                                                        [id (assoc buf
                                                                   :state :free
                                                                   :tick nil
                                                                   :leases #{}
                                                                   :submitted-readers #{})])))
                                               (:buffers c))]
                          (-> c
                              (assoc :active-read :buf/a)
                              (assoc :buffers reset-bufs))))
             buf-rev (get-in custody' [:buffers :buf/a :revision])
             existing-cp-rev (get-in state [:published cp-rev-key])
             cp-rev (assoc (or existing-cp-rev
                               {:revision cp-rev-key
                                :field-id field-id
                                :tick cp-tick
                                :generation (:generation cp)
                                :source-generation (:source-generation cp)
                                :backend (:backend cp)
                                :values (:values cp)
                                :digest (:digest cp)
                                :leases #{}
                                :submitted-readers #{}})
                           :buffer :buf/a
                           :buffer-epoch new-epoch
                           :buffer-revision buf-rev)
             state' (-> state
                        (assoc :status :running)
                        (assoc :gap nil)
                        (assoc :pending-step nil)
                        (assoc :last-tick cp-tick)
                        (assoc :next-expected-tick (inc cp-tick))
                        (assoc :source-generation (:source-generation cp))
                        (update :seen-source-generations
                                (fn [seen]
                                  (cond-> (or seen #{})
                                    (some? (:source-generation cp))
                                    (conj (:source-generation cp)))))
                        (assoc-in [:published cp-rev-key] cp-rev)
                        (assoc :custody custody'))]
         [state' [{:event :dao.engine/checkpoint-restored
                   :tick cp-tick
                   :generation (:generation state)
                   :epoch new-epoch
                   :digest (:digest cp)}]])))))


(defn replay-from-checkpoint
  "Deterministically replay ordered tick inputs from the latest verified checkpoint.
   Validates replayed outputs against the stage's independently computed reference
   and preserved D6 retained digests; aborts cleanly on refusal or mismatch,
   discarding any provisional publication events from earlier rolled-back steps.
   `step-fn` is (fn [prev-values stage inputs] -> next-values); defaults to the
   stage's trusted reference function (or exact CPU advection)."
  ([state tick-inputs]
   (replay-from-checkpoint
     state
     tick-inputs
     (or (:reference-fn state) default-reference-step)))
  ([state tick-inputs step-fn]
   (let [[s0 restore-events] (reset-to-checkpoint state)]
     (if (not= :dao.engine/checkpoint-restored (:event (first restore-events)))
       [s0 restore-events]
       (loop [s s0
              remaining (seq tick-inputs)
              events restore-events]
         (if-let [item (first remaining)]
           (let [[s1 dispatch-ev] (submit-tick s item)]
             (if (nil? (:pending-step s1))
               [state dispatch-ev]
               (let [prev (current-values s1)
                     next-vals (step-fn prev (:stage s1) (:inputs item))
                     pending (:pending-step s1)
                     fact {:tick (:tick pending)
                           :field-id (:field-id pending)
                           :generation (:generation pending)
                           :request-id (:request-id pending)
                           :status :completed
                           :acceptance :accepted
                           :result next-vals}
                     [s2 fact-ev] (apply-result-fact s1 fact)]
                 (if (not= :dao.engine/revision-published (:event (first fact-ev)))
                   [state fact-ev]
                   (recur s2 (next remaining) (-> events (into dispatch-ev) (into fact-ev)))))))
           [s events]))))))


(defn switch-backend
  "Switch execution backend.
   - In :exact mode, refuses :wgpu unless capabilities prove :exact-f32-parity?
     and stage descriptor is GPU-supported.
   - Outside :exact mode (:visual), starts a new field generation from the latest
     verified checkpoint (V:212) with reconstructed checkpoint identity & digest
     so different bytes are never silently substituted under an existing
     generation/revision and interpolation across the checkpoint succeeds."
  [state new-backend capabilities]
  (cond
    (not (#{:cpu :wgpu} new-backend))
    [state [{:event :dao.engine/refused :reason :invalid-backend :backend new-backend}]]

    (some? (:pending-step state))
    [state [{:event :dao.engine/refused :reason :step-in-flight}]]

    (= new-backend (:backend state))
    [state [{:event :dao.engine/backend-unchanged :backend new-backend}]]

    (and (= :wgpu new-backend) (not (gpu-descriptor-supported? (:stage state))))
    [state [{:event :dao.engine/refused :reason :unsupported-gpu-descriptor}]]

    (and (= :exact (:mode state)) (= :wgpu new-backend)
         (not (and (:wgpu-available? capabilities) (:exact-f32-parity? capabilities))))
    [state [{:event :dao.engine/refused :reason :exact-mode-gpu-unsupported}]]

    (= :exact (:mode state))
    [(assoc state :backend new-backend)
     [{:event :dao.engine/backend-switched :backend new-backend
       :generation (:generation state) :mode :exact}]]

    :else
    ;; Outside :exact mode: require fenced reset before starting new generation
    (let [[s1 restore-ev] (reset-to-checkpoint state)]
      (if (not= :dao.engine/checkpoint-restored (:event (first restore-ev)))
        [s1 restore-ev]
        (let [new-gen (inc (:generation state))
              cp (:verified-checkpoint s1)
              cp-tick (:tick cp)
              field-id (:field-id s1)
              cp-rev-key [field-id cp-tick]
              new-digest (field-digest field-id cp-tick new-gen (:values cp))
              new-cp (assoc cp
                            :generation new-gen
                            :backend new-backend
                            :digest new-digest)
              s2 (-> s1
                     (assoc :generation new-gen)
                     (assoc :backend new-backend)
                     (assoc :verified-checkpoint new-cp)
                     (update-in [:published cp-rev-key]
                                assoc
                                :generation new-gen
                                :backend new-backend
                                :digest new-digest))]
          [s2 (into restore-ev [{:event :dao.engine/generation-started
                                 :generation new-gen
                                 :backend new-backend
                                 :checkpoint-tick cp-tick
                                 :digest new-digest}])])))))


(defn handle-external-event
  "Display deadlines, dropped display frames and stalled media have zero vote
   on simulation tick advancement (V:204)."
  [state {:keys [kind] :as event}]
  [(update state :external-events-ignored inc)
   [{:event :dao.engine/external-event-ignored
     :kind kind
     :tick (:last-tick state)
     :detail event}]])


(defn recover-device
  "Recover from device loss or quarantined buffer state under a new fenced epoch.
   Restores from the latest verified checkpoint with fresh A/B buffer custody."
  [state new-epoch]
  (let [old-epoch (get-in state [:custody :epoch])]
    (if (not (and (integer? new-epoch) (> new-epoch old-epoch)))
      [state [{:event :dao.engine/refused :reason :stale-recovery-epoch
               :old-epoch old-epoch :new-epoch new-epoch}]]
      (reset-to-checkpoint state new-epoch))))


(defn bind-interpolation-samples
  "Bind adjacent pinned revisions [field-id t0] and [field-id t1] for display
   interpolation with alpha in [0, 1). Fails closed if either sample is missing."
  [state tick-a tick-b alpha]
  (let [field-id (:field-id state)
        rev-a (get-in state [:published [field-id tick-a]])
        rev-b (get-in state [:published [field-id tick-b]])]
    (cond
      (or (nil? rev-a) (nil? rev-b))
      {:status :refused :reason :missing-sample
       :ticks [tick-a tick-b]}
      (not= (:generation rev-a) (:generation rev-b))
      {:status :refused :reason :generation-mismatch
       :generations [(:generation rev-a) (:generation rev-b)]}
      (not (and (number? alpha) (<= 0.0 alpha) (< alpha 1.0)))
      {:status :refused :reason :invalid-alpha :alpha alpha}
      :else
      {:status :ok
       :prior (:revision rev-a)
       :current (:revision rev-b)
       :generation (:generation rev-a)
       :alpha (double alpha)})))
