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


#?(:jolt
   (def ^:private scheme-f32-bits
     (scheme/eval-string
       "(lambda (x)
          (let ([v (inexact x)])
            (if (flnan? v)
              #x7fc00000
              (let ([b (make-bytevector 4)])
                (bytevector-ieee-single-set! b 0 v (endianness little))
                (bytevector-u32-ref b 0 (endianness little))))))")))


#?(:jolt
   (def ^:private scheme-bits->f32
     (scheme/eval-string
       "(lambda (bits)
          (let ([b (make-bytevector 4)])
            (bytevector-u32-set! b 0 bits (endianness little))
            (bytevector-ieee-single-ref b 0 (endianness little))))")))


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
     :jolt (scheme-f32-bits x)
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
       :jolt (scheme-bits->f32 u)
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


(def default-history-budget
  "Finite default for :max-retained-ticks and :max-published so ordinary stages
   are bounded even when the descriptor declares no explicit history budget."
  1024)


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
    (and (contains? stage :max-retained-ticks)
         (not (positive-int? (:max-retained-ticks stage))))
    {:status :refused :reason :invalid-max-retained-ticks
     :observed (:max-retained-ticks stage)}
    (and (contains? stage :max-published)
         (not (and (integer? (:max-published stage)) (<= 2 (:max-published stage)))))
    {:status :refused :reason :invalid-max-published
     :observed (:max-published stage)}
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
  "Initial A/B custody. :buf/a is GPU-resident only when the host opens a :wgpu
   stage and seeds the initial field onto the device; a CPU-only open establishes
   no GPU residency, so GPU readers and dispatch require an explicit restore.
   Each buffer carries two revisions. :revision is the LOGICAL content revision:
   every commit advances it, CPU or WGPU, and it is what leases and submitted
   readers match against. :gpu-revision is the PHYSICAL WGPU boundary revision and
   advances only when an operation actually reaches the device (a WGPU commit, a
   confirmed WGPU submission or a confirmed restore); compiled passes name it,
   never :revision, so CPU execution between same-epoch backend switches can never
   desynchronize custody from the device. nil means the engine has not observed
   the buffer on the device in this epoch: the first boundary command that
   materializes it does so at [1 0]."
  [epoch budget gpu?]
  {:epoch epoch
   :budget (max 2 (or budget 2))
   :active-read :buf/a
   :next-alloc-idx 2
   :buffers {:buf/a {:id :buf/a :state :readable :revision word/one :tick 0
                     :gpu-revision (when gpu? word/one)
                     :gpu-resident? (boolean gpu?) :pins #{} :submitted-readers #{}}
             :buf/b {:id :buf/b :state :free :revision word/one :tick nil
                     :gpu-revision nil
                     :gpu-resident? false :pins #{} :submitted-readers #{}}}})


(defn- gpu-revision-written
  "The physical boundary revision after the device wrote buf-id. A buffer the
   engine has not yet observed is materialized fresh at [1 0] and the write lands
   on that, so nil -> [2 0]; an observed buffer at r advances to r + 1."
  [custody buf-id]
  (update-in custody [:buffers buf-id :gpu-revision]
             (fn [r] (word/add (or r word/one) word/one))))


(defn can-reuse-buffer?
  "True only when buffer is free: not active-read, not writing, not quarantined,
   and all reader lease pins and submitted readers have retired."
  [state buf-id]
  (let [custody (:custody state)
        buf (get-in custody [:buffers buf-id])]
    (boolean
      (and buf
           (= :free (:state buf))
           (not= buf-id (:active-read custody))
           (empty? (:pins buf))
           (empty? (:submitted-readers buf))))))


(defn- maybe-free-buffer
  [custody buf-id]
  (let [buf (get-in custody [:buffers buf-id])]
    (if (and buf
             (#{:readable :needs-restore} (:state buf))
             (not= buf-id (:active-read custody))
             (empty? (:pins buf))
             (empty? (:submitted-readers buf)))
      (assoc-in custody [:buffers buf-id :state] :free)
      custody)))


(defn- acquire-write-buffer
  [custody]
  (let [active (:active-read custody)
        free-id (first (keep (fn [[id buf]]
                               (when (and (not= id active)
                                          (= :free (:state buf))
                                          (empty? (:pins buf))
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
                                    :tick nil :gpu-revision nil :gpu-resident? false :pins #{} :submitted-readers #{}}))]
        [custody' new-id])

      :else
      [custody nil])))


(defn- commit-write-buffer
  "Publish write-id as the active read buffer at tick. The logical :revision
   always advances (every commit is new content). The physical :gpu-revision
   advances only for a WGPU commit: a CPU write never reaches the device."
  [custody write-id tick gpu?]
  (let [old-read (:active-read custody)
        next-rev (word/add (get-in custody [:buffers write-id :revision] word/one) word/one)
        custody' (-> custody
                     (assoc :active-read write-id)
                     (assoc-in [:buffers write-id :state] :readable)
                     (assoc-in [:buffers write-id :tick] tick)
                     (assoc-in [:buffers write-id :revision] next-rev)
                     (assoc-in [:buffers write-id :gpu-resident?] (boolean gpu?))
                     (assoc-in [:buffers write-id :unreadable?] false)
                     (cond-> gpu? (gpu-revision-written write-id)))]
    (maybe-free-buffer custody' old-read)))


(defn- release-write-buffer
  "Free the in-flight write buffer after a RESOLVED terminal failure or publication
   rejection. compute-submitted? advances the custody revision to match the
   boundary's physical revision (a confirmed submission advances it whether or not
   the result qualifies for publication); a pre-submission refusal leaves it. Both
   revisions advance together here: a device write is new content as well as a new
   physical revision. The in-flight :unreadable? mark is cleared. :cpu writes have
   no physical GPU revision to reconcile. Failed-write and ambiguous-failure
   quarantine are handled by the caller via quarantine-write-buffer, never by
   freeing the target here."
  [custody write-id backend compute-submitted?]
  (cond-> (-> custody
              (assoc-in [:buffers write-id :state] :free)
              (assoc-in [:buffers write-id :unreadable?] false))
    (and (= :wgpu backend) compute-submitted?)
    (-> (update-in [:buffers write-id :revision] word/add word/one)
        (gpu-revision-written write-id))))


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
    (or (some #(or (seq (:pins %)) (seq (:submitted-readers %)))
              (vals (get-in state [:custody :buffers])))
        (some #(or (seq (:leases %)) (seq (:submitted-readers %)))
              (vals (:published state))))))


(defn- buffer-matches-revision?
  ([state entry] (buffer-matches-revision? state entry false))
  ([state entry require-residency?]
   (let [custody (:custody state)
         buf-id (:buffer entry)
         buf (get-in custody [:buffers buf-id])]
     (boolean
       (and buf
            (= (:epoch custody) (:buffer-epoch entry))
            (= (:revision buf) (:buffer-revision entry))
            (= (:tick buf) (:tick entry))
            (= :readable (:state buf))
            (or (not require-residency?) (:gpu-resident? buf)))))))


(defn acquire-reader-lease
  "Pin revision [field-id tick] under lease-id.
   If the physical buffer still holds this exact [epoch revision tick], pins
   the buffer under the [revision lease-id] pair so it cannot be reused until
   this exact lease is released; the same lease-id held on another revision
   naming the same buffer keeps its own pin. If the physical buffer has already
   been reused or fenced to a new epoch, resolves the immutable retained
   revision without returning or pinning the reused physical buffer."
  [state revision lease-id]
  (if-let [entry (get-in state [:published revision])]
    ;; A lease may promise physical GPU backing only when the buffer is GPU-resident;
    ;; a :wgpu stage therefore requires residency, while :cpu buffer access and the
    ;; immutable retained fallback never depend on it.
    (if (buffer-matches-revision? state entry (= :wgpu (:backend state)))
      (let [buf-id (:buffer entry)]
        [(-> state
             (update-in [:published revision :leases] (fnil conj #{}) lease-id)
             (update-in [:custody :buffers buf-id :pins] conj [revision lease-id]))
         {:status :ok
          :revision revision
          :backing :buffer
          :buffer buf-id
          :buffer-epoch (:buffer-epoch entry)
          :buffer-revision (:buffer-revision entry)
          :gpu-resident? (boolean (get-in state [:custody :buffers buf-id :gpu-resident?]))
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
  "Release lease-id on revision. Removes only the [revision lease-id] custody
   pin, so releasing an older revision never unpins a newer revision held under
   the same lease-id on the same buffer. Retires physical buffer to :free if the
   lease was pinned to it, no readers remain, and it is no longer active-read."
  [state revision lease-id]
  (if-let [entry (get-in state [:published revision])]
    (let [buf-id (:buffer entry)
          pin [revision lease-id]
          pinned-buf? (contains? (get-in state [:custody :buffers buf-id :pins]) pin)
          state' (-> state
                     (update-in [:published revision :leases] disj lease-id)
                     (cond-> pinned-buf?
                       (-> (update-in [:custody :buffers buf-id :pins] disj pin)
                           (update :custody maybe-free-buffer buf-id))))]
      [state' {:status :ok
               :revision revision
               :buffer (when pinned-buf? buf-id)
               :lease lease-id}])
    [state {:status :refused :reason :unknown-revision :revision revision}]))


(defn- reader-registration
  "The [revision-key published-entry] holding the live GPU reader registration, or
   nil when the token names no live registration."
  [state registration]
  (reduce (fn [found [rev-key entry]]
            (if (contains? (:submitted-readers entry) registration)
              (reduced [rev-key entry])
              found))
          nil
          (:published state)))


(defn register-submitted-reader
  "Record a submitted GPU reader on revision's physical buffer until completion
   retires it. Returns a unique :registration token that the completion MUST
   present to retire-submitted-reader. Tokens are drawn from a stage counter that
   survives epoch recovery, so a token identifies exactly one registration for the
   lifetime of the stage: neither a late completion from a fenced epoch nor a
   duplicate delivery nor a same-epoch re-registration under the same reader-id
   can ever match another registration, even when recovery reuses the checkpoint
   key. Custody and the published entry both record the token. Refuses (leaving
   custody unchanged) if the physical buffer no longer holds this revision or is
   not GPU-resident: a GPU reader must never bind a CPU-only buffer whose bytes
   were never physically uploaded."
  [state revision reader-id]
  (if-let [entry (get-in state [:published revision])]
    (if (buffer-matches-revision? state entry true)
      (let [buf-id (:buffer entry)
            registration (get state :next-reader-registration word/one)]
        [(-> state
             (assoc :next-reader-registration (word/add registration word/one))
             (update-in [:published revision :submitted-readers] assoc registration reader-id)
             (update-in [:custody :buffers buf-id :submitted-readers] conj registration))
         {:status :ok
          :revision revision
          :buffer buf-id
          :buffer-epoch (:buffer-epoch entry)
          :buffer-revision (:buffer-revision entry)
          :reader reader-id
          :registration registration}])
      [state {:status :refused
              :reason :buffer-reused
              :revision revision
              :buffer (:buffer entry)
              :expected-buffer-epoch (:buffer-epoch entry)
              :expected-buffer-revision (:buffer-revision entry)
              :observed-buffer-epoch (get-in state [:custody :epoch])
              :observed-buffer-revision (get-in state [:custody :buffers (:buffer entry) :revision])
              :observed-gpu-resident? (boolean (get-in state [:custody :buffers (:buffer entry) :gpu-resident?]))}])
    [state {:status :refused :reason :unknown-revision :revision revision}]))


(defn retire-submitted-reader
  "Retire a submitted GPU reader by the :registration token returned when it was
   registered. Nothing is touched unless the token names a live registration: a
   token from a fenced epoch, a duplicate delivery, or any value that was never
   registered is refused (:unknown-registration) with the state returned unchanged.
   Removes exactly that one registration from the published entry and from the
   buffer's custody, then frees the buffer when eligible."
  [state registration]
  (if-let [[rev-key entry] (reader-registration state registration)]
    (let [buf-id (:buffer entry)
          pinned-buf? (contains? (get-in state [:custody :buffers buf-id :submitted-readers]) registration)
          state' (-> state
                     (update-in [:published rev-key :submitted-readers] dissoc registration)
                     (cond-> pinned-buf?
                       (-> (update-in [:custody :buffers buf-id :submitted-readers] disj registration)
                           (update :custody maybe-free-buffer buf-id))))]
      [state' {:status :ok
               :revision rev-key
               :buffer (when pinned-buf? buf-id)
               :reader (get (:submitted-readers entry) registration)
               :registration registration}])
    [state {:status :refused :reason :unknown-registration :registration registration}]))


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
                           :submitted-readers {}}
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
                      ;; GPU reader registration tokens: unique for the life of the
                      ;; stage and never reset by epoch recovery.
                      :next-reader-registration word/one
                      :pending-step nil
                      :verified-checkpoint checkpoint
                      :retained-ticks {}
                      :max-retained-ticks (get stage :max-retained-ticks default-history-budget)
                      :max-published (get stage :max-published default-history-budget)
                      :history-pruned-before 0
                      :published {[field-id 0] init-rev}
                      :custody (make-custody epoch (:buffer-budget stage) (= :wgpu backend))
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
   ticks if all buffers are pinned or a declared history budget
   (:max-retained-ticks / :max-published) is exhausted before a successor
   checkpoint is verified. Replaying a retained tick requires identical
   :inputs regardless of field generation."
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

      (and (= tick (:next-expected-tick state))
           retained
           (not= (:generation state) (:generation retained))
           (not= (or inputs {}) (:inputs retained)))
      [state [{:event :dao.engine/refused
               :reason :replay-inputs-mismatch
               :tick tick
               :expected-inputs (:inputs retained)
               :observed-inputs (or inputs {})}]]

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

      (and (nil? retained)
           (or (and (:max-retained-ticks state)
                    (>= (count (:retained-ticks state)) (:max-retained-ticks state)))
               (and (:max-published state)
                    (>= (count (:published state)) (:max-published state)))))
      [state [{:event :dao.engine/backpressured
               :reason :history-budget-exhausted
               :tick tick
               :next-expected-tick (:next-expected-tick state)
               :retained-count (count (:retained-ticks state))
               :published-count (count (:published state))
               :max-retained-ticks (:max-retained-ticks state)
               :max-published (:max-published state)}]]

      (and (= :wgpu (:backend state))
           (let [read-buf (get-in state [:custody :buffers (get-in state [:custody :active-read])])]
             (or (not= :readable (:state read-buf))
                 (not (:gpu-resident? read-buf)))))
      [state [{:event :dao.engine/refused :reason :buffer-needs-restore
               :tick tick
               :buffer (get-in state [:custody :active-read])
               :buffer-state (get-in state [:custody :buffers (get-in state [:custody :active-read]) :state])}]]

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
                           (cond-> (= :wgpu (:backend state))
                             (assoc-in [:custody :buffers write-buf :unreadable?] true))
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
   completion :status (:ok, :completed or :dao.nao.wgpu/completed; never defaulted).
   - :acceptance-unknown (bare or :dao.nao.wgpu/ namespaced) -> quarantines write
     buffer and halts stage without publishing.
   - :lost (bare or :dao.nao.wgpu/ namespaced, in :status or :acceptance) ->
     device loss: quarantines the write buffer (:device-lost), clears the
     in-flight step and halts the stage without publishing, so a lost device
     never leaves a step wedged in flight; only epoch recovery resumes it.
   - A :wgpu refusal with :reason or :dao.nao.wgpu/reason set to :stale
     quarantines even on definite non-submission. The device and custody
     disagree on a revision, so retry requires epoch recovery.
   - definite failure (:execution-failed, :failed, :error, :refused, :readback-failed
     and their :dao.nao.wgpu/ namespaced terminal forms) -> terminal :execution-failed
     path: clears the in-flight step without publishing, so a refused step never
     stays wedged in flight. A :cpu failure frees the write buffer unchanged
     (retryable). A :wgpu failure is resolved only with BOTH correlated compute
     flags (:compute-submitted? and :write-failed?) present as BOOLEANS: a
     confirmed submission reconciles the custody revision and frees the buffer; a
     failed write (:write-failed? true) quarantines it. With omitted, nil or any
     other non-boolean evidence the :wgpu target is QUARANTINED (:failed-write)
     and the stage halts (:halted-quarantine) until epoch recovery replaces it —
     never freed for a possibly-stale or unreadable reuse.
   - progress facts (:pending, :dao.nao.wgpu/dispatched, :dao.nao.wgpu/submitted,
     :dao.nao.wgpu/readback-ready, ...) are non-terminal: refused with
     :invalid-completion-status while the step stays in flight.
   - :status :ok/:completed/:dao.nao.wgpu/completed -> validates finiteness, expected
     field length, parity against independently computed stage reference, and
     D6 retained digest continuity before publishing and swapping custody.
   The correlated compute evidence is independent of the readback outcome:
   :compute-submitted? (the compute pass advanced the physical revision) and
   :write-failed? (the boundary marked the write unreadable). The terminal keyword
   alone cannot establish either, so ambiguous :wgpu failures quarantine."
  [state {:keys [tick field-id generation request-id status acceptance result
                 compute-submitted? write-failed?] :as fact}]
  (let [pending (:pending-step state)
        stale-refusal? (and (= :wgpu (:backend pending))
                            (or (#{:refused :dao.nao.wgpu/refused} status)
                                (#{:refused :dao.nao.wgpu/refused} acceptance))
                            (or (= :stale (:reason fact))
                                (= :stale (:dao.nao.wgpu/reason fact))))
        lost? (boolean (or (#{:lost :dao.nao.wgpu/lost} acceptance)
                           (#{:lost :dao.nao.wgpu/lost} status)))
        acceptance-unknown? (boolean (or (#{:acceptance-unknown :dao.nao.wgpu/acceptance-unknown} acceptance)
                                         (#{:acceptance-unknown :dao.nao.wgpu/acceptance-unknown} status)))]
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

      ;; A stale read remains unsafe even when the write never reached the device.
      (or lost? acceptance-unknown? stale-refusal?)
      (let [write-buf (:write-buffer pending)
            reason (cond
                     lost? :device-lost
                     acceptance-unknown? :acceptance-unknown
                     :else :stale-revision)
            custody' (quarantine-write-buffer (:custody state) write-buf reason)
            state' (-> state
                       (assoc :custody custody')
                       (assoc :pending-step nil)
                       (assoc :status :halted-quarantine))]
        [state' [{:event :dao.engine/buffer-quarantined
                  :buffer write-buf
                  :tick tick
                  :generation generation
                  :reason reason}]])

      (or (#{:execution-failed :refused :readback-failed
             :dao.nao.wgpu/execution-failed :dao.nao.wgpu/refused
             :dao.nao.wgpu/readback-failed} acceptance)
          (boolean (#{:execution-failed :failed :error :refused :readback-failed
                      :dao.nao.wgpu/execution-failed :dao.nao.wgpu/refused
                      :dao.nao.wgpu/readback-failed} status)))
      (let [write-buf (:write-buffer pending)
            gpu? (= :wgpu (:backend pending))
            ;; Compute submission and failed-write validity are independent of the
            ;; readback outcome and cannot be inferred from the terminal keyword:
            ;; both compute and readback validation failures emit :refused, and a
            ;; readback :execution-failed leaves a valid write. A :wgpu failure is
            ;; only resolved when BOTH correlated compute flags are present AND
            ;; booleans: a missing key, a present-but-nil key and every other
            ;; non-boolean value are unknown evidence, never a definite negative
            ;; or positive. Unresolved or failed-write targets are quarantined in
            ;; a safe state until epoch recovery, never freed for a
            ;; possibly-stale/unreadable reuse. Definite :cpu failures stay
            ;; retryable (freed unchanged; no physical revision to reconcile).
            resolved? (or (not gpu?)
                          (and (boolean? compute-submitted?)
                               (boolean? write-failed?)))
            quarantine? (and gpu? (or (not resolved?) write-failed?))
            custody' (if quarantine?
                       (quarantine-write-buffer (:custody state) write-buf :failed-write)
                       (release-write-buffer (:custody state) write-buf
                                             (:backend pending) (and gpu? compute-submitted?)))
            state' (cond-> (-> state
                               (assoc :custody custody')
                               (assoc :pending-step nil))
                     quarantine? (assoc :status :halted-quarantine))]
        [state' [(cond-> {:event :dao.engine/step-failed
                          :tick tick
                          :generation generation
                          :reason :execution-failed}
                   quarantine?
                   (assoc :buffer write-buf :quarantined? true))]])

      (nil? status)
      [state [{:event :dao.engine/refused :reason :missing-completion-status
               :tick tick :request-id request-id}]]

      (not (#{:ok :completed :dao.nao.wgpu/completed} status))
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
                custody' (release-write-buffer (:custody state) write-buf (:backend pending) true)
                state' (-> state
                           (assoc :custody custody')
                           (assoc :pending-step nil))]
            [state' [(assoc fin :event :dao.engine/step-rejected :tick tick)]])

          (not= (count values) (:field-length state))
          (let [write-buf (:write-buffer pending)
                custody' (release-write-buffer (:custody state) write-buf (:backend pending) true)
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
                    custody' (release-write-buffer (:custody state) write-buf (:backend pending) true)
                    state' (-> state
                               (assoc :custody custody')
                               (assoc :pending-step nil))]
                [state' [(assoc parity :event :dao.engine/step-rejected :tick tick)]])
              (let [digest (field-digest field-id tick generation values)
                    rev-key [field-id tick]
                    published (get-in state [:published rev-key])
                    retained (get-in state [:retained-ticks tick])
                    same-gen-retained? (and retained (= generation (:generation retained)))
                    replay-rejection (cond
                                       ;; The digest covers generation and exact f32 bits.
                                       (and (seq (:leases published)) (not= digest (:digest published)))
                                       {:reason :revision-in-use :revision rev-key}

                                       (and same-gen-retained? (not= digest (:digest retained)))
                                       {:reason :replay-digest-mismatch
                                        :expected-digest (:digest retained)
                                        :observed-digest digest}

                                       (and same-gen-retained? (not= (:inputs pending) (:inputs retained)))
                                       {:reason :replay-inputs-mismatch
                                        :expected-inputs (:inputs retained)
                                        :observed-inputs (:inputs pending)})]
                (if replay-rejection
                  (let [write-buf (:write-buffer pending)
                        custody' (release-write-buffer (:custody state) write-buf (:backend pending) true)
                        state' (-> state
                                   (assoc :custody custody')
                                   (assoc :pending-step nil))]
                    [state' [(merge {:event :dao.engine/step-rejected :tick tick} replay-rejection)]])
                  (let [write-buf (:write-buffer pending)
                        custody' (commit-write-buffer (:custody state) write-buf tick
                                                      (= :wgpu (:backend pending)))
                        buf-epoch (:epoch custody')
                        buf-rev (get-in custody' [:buffers write-buf :revision])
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
                                  :leases (get published :leases #{})
                                  :submitted-readers {}}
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
     quarantine, and retires every published :submitted-readers registration
     (GPU readers are epoch-scoped). :leases are not epoch-scoped and survive
     on the retained immutable content.
   - Marks :buf/a :needs-restore, never :readable: no write has produced the
     checkpoint bytes on the physical buffer yet. Leases resolve to retained
     immutable content and submitted GPU readers are refused until the host
     physically uploads the checkpoint and calls confirm-restore.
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
                        (-> (make-custody new-epoch (get-in state [:custody :budget]) false)
                            (assoc-in [:buffers :buf/a :tick] cp-tick)
                            (assoc-in [:buffers :buf/a :state] :needs-restore)
                            (assoc-in [:buffers :buf/a :gpu-resident?] false))
                        (let [c (:custody state)
                              next-rev (word/add (get-in c [:buffers :buf/a :revision] word/one) word/one)
                              reset-bufs (into {}
                                               (map (fn [[id buf]]
                                                      (if (= id :buf/a)
                                                        [id (assoc buf
                                                                   :state :needs-restore
                                                                   :tick cp-tick
                                                                   :revision next-rev
                                                                   :gpu-resident? false
                                                                   :unreadable? false
                                                                   :pins #{}
                                                                   :submitted-readers #{})]
                                                        [id (assoc buf
                                                                   :state :free
                                                                   :tick nil
                                                                   :gpu-resident? false
                                                                   :unreadable? false
                                                                   :pins #{}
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
                                :submitted-readers {}})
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
                        (assoc :custody custody')
                        (cond-> (> new-epoch old-epoch)
                          ;; GPU readers are strictly epoch-scoped: the fresh custody
                          ;; has fenced them out, so their published registrations
                          ;; must go too or they block every later same-epoch reset,
                          ;; backend switch and checkpoint prune. Applied last so it
                          ;; also covers the rebuilt checkpoint revision. :leases stay.
                          (update :published
                                  (fn [published]
                                    (into {} (map (fn [[k rev]]
                                                    [k (assoc rev :submitted-readers {})]))
                                          published)))))]
         [state' [{:event :dao.engine/checkpoint-restored
                   :tick cp-tick
                   :generation (:generation state)
                   :epoch new-epoch
                   :needs-restore true
                   :digest (:digest cp)}]])))))


(defn confirm-restore
  "Confirm the host has physically uploaded bytes into the active read buffer,
   clearing its :needs-restore custody state to :readable and establishing GPU
   residency. Covers reset-to-checkpoint / recover-device (which restore into
   :buf/a) and an exact-mode switch to :wgpu over a CPU-written buffer. Refuses
   while a step is in flight or when no restore is pending. Until confirmed,
   leases on the checkpoint revision resolve to retained immutable content and
   submitted GPU readers are refused.
   Physical revision contract: the engine cannot see host-side uploads, so it
   records the revision the restore left on the device and reports it as
   :gpu-revision. The one-argument form assumes the simple protocol: a buffer the
   engine has not observed on the device in this epoch (:gpu-revision nil) is
   (re)materialized fresh at [1 0] — always the case after epoch recovery or a
   CPU-only open, when the device truly holds nothing — while an observed buffer
   at r is patched or replaced exactly once, to r + 1. A host that restored
   differently, for example by patching a buffer it had allocated without the
   engine observing it, passes {:restored-revision r} so custody matches the
   device. A custody/device mismatch fails closed: the boundary refuses the next
   dispatch :stale, which quarantines."
  ([state] (confirm-restore state {}))
  ([state {:keys [restored-revision] :as report}]
   (let [reported? (contains? report :restored-revision)
         read-id (get-in state [:custody :active-read])
         buf (get-in state [:custody :buffers read-id])]
     (cond
       (some? (:pending-step state))
       [state [{:event :dao.engine/refused :reason :step-in-flight
                :tick (get-in state [:pending-step :tick])}]]

       (not= :needs-restore (:state buf))
       [state [{:event :dao.engine/refused :reason :no-restore-pending
                :buffer-state (:state buf)}]]

       (and reported?
            (not (and (word/pair? restored-revision) (not (word/zero? restored-revision)))))
       [state [{:event :dao.engine/refused :reason :invalid-restored-revision
                :buffer read-id :restored-revision restored-revision}]]

       :else
       (let [observed (:gpu-revision buf)
             gpu-rev (cond
                       reported? restored-revision
                       (nil? observed) word/one
                       :else (word/add observed word/one))
             custody' (-> (:custody state)
                          (assoc-in [:buffers read-id :state] :readable)
                          (assoc-in [:buffers read-id :gpu-resident?] true)
                          (assoc-in [:buffers read-id :gpu-revision] gpu-rev))]
         [(assoc state :custody custody')
          [{:event :dao.engine/restore-confirmed
            :buffer read-id
            :tick (:tick buf)
            :buffer-epoch (get-in state [:custody :epoch])
            :buffer-revision (:revision buf)
            :gpu-revision gpu-rev}]])))))


(defn replay-from-checkpoint
  "Deterministically replay ordered tick inputs from the latest verified checkpoint.
   Validates replayed outputs against the stage's independently computed reference
   and preserved D6 retained digests; aborts cleanly on refusal or mismatch,
   discarding any provisional publication events from earlier rolled-back steps.
   Preserves the reset's :needs-restore obligation until an explicit host
   confirm-restore. :cpu replay recomputes every value from published checkpoint
   content and never physically reads :buf/a; :wgpu replay refuses dispatch until
   the host confirms the restore.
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
   - Refuses :wgpu in either mode unless capabilities declare :wgpu-available?
     (an omitted capability means unavailable, exactly as in open-stage).
   - In :exact mode, refuses :wgpu unless capabilities prove :exact-f32-parity?
     and stage descriptor is GPU-supported, and refuses every switch while a
     buffer is quarantined (:quarantine-requires-epoch-recovery), as the
     :visual reset path already does.
   - Outside :exact mode (:visual), starts a new field generation from the latest
     verified checkpoint (V:212) with reconstructed checkpoint identity & digest
     so different bytes are never silently substituted under an existing
     generation/revision and interpolation across the checkpoint succeeds.
     The reset's :needs-restore obligation is preserved until an explicit host
     confirm-restore; the new generation restarts from authoritative published
     checkpoint content, and :wgpu dispatch refuses until the restore is confirmed."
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

    (and (= :wgpu new-backend) (not (boolean (:wgpu-available? capabilities))))
    [state [{:event :dao.engine/refused :reason :gpu-unavailable :backend new-backend}]]

    (and (= :exact (:mode state)) (= :wgpu new-backend)
         (not (:exact-f32-parity? capabilities)))
    [state [{:event :dao.engine/refused :reason :exact-mode-gpu-unsupported}]]

    (and (= :exact (:mode state)) (has-quarantined-buffer? state))
    ;; A same-epoch exact switch preserves custody, so it cannot leave a
    ;; quarantined buffer behind the way a fenced reset would; only epoch
    ;; recovery replaces custody.
    [state [{:event :dao.engine/refused :reason :quarantine-requires-epoch-recovery
             :epoch (get-in state [:custody :epoch])}]]

    (= :exact (:mode state))
    ;; Exact mode preserves generation and custody, but a buffer last written by
    ;; the CPU has no physical GPU residency. Switching to :wgpu must not dispatch
    ;; against it until the host physically uploads and confirms the restore.
    (let [read-id (get-in state [:custody :active-read])
          resident? (get-in state [:custody :buffers read-id :gpu-resident?])
          state' (cond-> (assoc state :backend new-backend)
                   (and (= :wgpu new-backend) (not resident?))
                   (assoc-in [:custody :buffers read-id :state] :needs-restore))]
      [state' [{:event :dao.engine/backend-switched :backend new-backend
                :generation (:generation state) :mode :exact}]])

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
          [s2 (into restore-ev
                    [{:event :dao.engine/generation-started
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
   Restores from the latest verified checkpoint with fresh A/B buffer custody.
   :buf/a starts :needs-restore; the host must physically upload the checkpoint
   and call confirm-restore before it is :readable for GPU readers."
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
