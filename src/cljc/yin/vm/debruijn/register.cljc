(ns yin.vm.debruijn.register
  "R4 (docs/design/yin.vm.debruijn.register.md S5, S6 R4): the register
   execution kernel that interprets positional register images
   `{:bodies [...], :instructions [...]}` under contract version 4
   (the \"r2\" contract).

   The register kernel is a sibling to `yin.vm.debruijn.stack` (B3/B4) and
   `yin.vm.semantic`. It preserves B3's frame direction, closure capture,
   nil-fill and extra-argument rules, and B0 normalization. It executes
   only validator-approved images.

   State: `{:segment :hash :images :pc :frames :free-env :registers
            :continuation :store :blocked? :halted? :wait-set :ready-queue
            :parked :id-counter :value :make-stream :bridge :primitives
            :modules}`.

   Continuation transport: register continuations and stack continuations
   are not interchangeable (section 5.1). Payloads carry `:format
   :yin.debruijn.register`, `:hash R` of the code space at the time, and
   `:image`, the offset-table row their pc falls in (yin.vm.linker.md
   section 7.3, r6). A foreign format or an `:image` the table does not
   hold is refused with qualified `:continuation-format` diagnostics.
   Resume values must be plain data, refusing host exceptions with
   `:resume-value`.

   The kernel implements all 23 opcodes, Rule R's `:define` included,
   across the pure-program tier and the
   effects tier, connecting to `yin.vm.engine` via `register-restore` and
   per-site wait-entry builders."
  (:require [dao.stream.apply :as apply2]
            [yin.vm :as vm]
            [yin.vm.debruijn-register-code :as rcode]
            [yin.vm.debruijn-register-effects :as effects]
            [yin.vm.engine :as engine]
            [yin.vm.ffi :as ffi]
            [yin.vm.module :as module]
            [yin.vm.values :as values]))


;; =============================================================================
;; State
;; =============================================================================

(defrecord DebruijnRegisterVM
  [segment      ; {:bodies [...], :instructions [...]}
   hash         ; R of segment (yin.vm.debruijn-register-code/register-hash)
   images       ; offset table: [[identity offset length] ...], base first
   pc           ; program counter into :instructions
   frames       ; positional lexical frame stack, outermost first
   free-env     ; initial free-name environment map
   registers    ; persistent vector for current body's register file
   continuation ; vector of return frames (innermost last)
   store        ; heap map
   blocked?     ; engine: boolean
   halted?      ; engine: boolean
   wait-set     ; engine: vector of wait entries
   ready-queue  ; engine: vector of woken entries
   parked       ; engine: map of parked continuations
   id-counter   ; engine: counter for gensym, stream, and park ids
   value        ; engine: last computed value
   make-stream  ; host stream constructor or nil
   bridge       ; host FFI bridge or nil
   primitives   ; primitive registry for :load-free
   modules      ; module registry for :load-free and effect dispatch
   store-of     ; the running body's module store address, or nil
   resources    ; private engine resources: the link pair
   origin       ; this task's origin tag for link ids
   ancestry     ; the modules installing on this task's install chain
   gc])         ; {:since :base :threshold :pinned}: heap reclamation


(def format-tag
  "The model tag every register payload carries as `:format`."
  effects/format-tag)


;; =============================================================================
;; Body & frame addressing
;; =============================================================================

(defn- body-of-bodies
  [bodies pc]
  (let [n (count bodies)]
    (loop [i 0]
      (when (< i n)
        (let [body (nth bodies i)]
          (if (and (<= (:start body) pc) (<= pc (:end body)))
            body
            (recur (inc i))))))))


(defn- body-of-pc
  "Return the declared body map covering instruction `pc` in `segment`."
  [{:keys [bodies]} pc]
  (body-of-bodies bodies pc))


(defn- frame-value
  "Frame 0 for `:load-bound` is the INNERMOST frame, read from the END of
   `:frames`. `frames` is outermost-first, so depth `d` is
   `(count frames) - 1 - d`."
  [frames depth position]
  (let [n (count frames)
        idx (- n 1 depth)]
    (when (or (neg? idx) (>= idx n))
      (throw (ex-info "load-bound: depth out of range"
                      {:rule :load-bound-depth, :depth depth,
                       :frame-count n})))
    (let [frame (nth frames idx)]
      (when (or (neg? position) (>= position (count frame)))
        (throw (ex-info "load-bound: position out of range"
                        {:rule :load-bound-position, :depth depth,
                         :position position, :frame-arity (count frame)})))
      (nth frame position))))


(defn- bind-positional
  "Positional parameter binding: missing arguments are nil-filled,
   extra arguments dropped."
  [arity args]
  (vec (take arity (concat args (repeat nil)))))


;; =============================================================================
;; Image loading & VM construction
;; =============================================================================

(defn- empty-segment?
  [segment]
  (or (nil? segment)
      (empty? segment)
      (and (map? segment) (empty? (:instructions segment)))))


(def ^:private empty-image {:bodies [], :instructions []})


(defn- install-image
  "Install `segment` as the one image. A non-empty image must pass the
   register validator. The offset table restarts at the base row
   `[R 0 n]`."
  [vm segment]
  (let [empty-seg? (empty-segment? segment)]
    (if empty-seg?
      (assoc vm
             :segment empty-image
             :hash nil
             :images [[(rcode/register-hash empty-image) 0 0]]
             :pc 0
             :frames []
             :registers []
             :continuation []
             :halted? true
             :blocked? false
             :value nil)
      (if-let [defect (rcode/register-image-defect segment)]
        (throw (ex-info (str "Invalid register image: " (:rule defect))
                        defect))
        (let [body0 (first (:bodies segment))
              reg-count (or (:registers body0) 0)
              r (rcode/register-hash segment)]
          (assoc vm
                 :segment segment
                 :hash r
                 :images [[r 0 (count (:instructions segment))]]
                 :pc 0
                 :frames []
                 :registers (vec (repeat reg-count nil))
                 :continuation []
                 :halted? false
                 :blocked? false
                 :value nil))))))


(defn load-image
  "Load `segment` (a register image `{:bodies [...], :instructions [...]}`)
   into `vm` as its one image: R is computed, the registers are reset to
   pc 0 with empty frames and continuation, and the machine is running
   unless the segment is empty. The offset table restarts at `[R 0 n]`, so
   a continuation parked under an earlier image names no row of it and
   `register-restore` refuses it.

   `contract` is required and compared with `vm/register-contract` first
   (`:contract-missing`, `:contract-mismatch`); a non-empty image must then
   pass the register validator, Rule R included. An empty segment admits
   no code and needs neither."
  [vm segment contract]
  (when-not (empty-segment? segment)
    (vm/check-contract! vm/register-contract contract))
  (install-image vm segment))


(defn relocate
  "Shift every `:pc`-kind operand of `inst` by `offset`."
  [offset inst]
  (reduce (fn [inst [i [_ kind]]]
            (if (= :pc kind) (update inst (inc i) + offset) inst))
          inst
          (map-indexed vector (get rcode/opcode-table (nth inst 0)))))


(defn attach-image
  "Extend the code space of `vm` with `image`, non-destructively
   (yin.vm.linker.md section 7.3, act 3): `image` is admitted alone as
   `load-image` admits it, relocated by the held instruction count, and
   appended, `:bodies` shifted likewise; one `[identity offset length]`
   row, identity R of `image`, is appended to the offset table; `:hash`
   becomes R of the concatenation. `:pc`, `:registers`, `:frames`,
   `:continuation`, and every other register are unchanged: appending
   moves no instruction already held. An image whose identity is already
   a row is not attached twice, and an empty image, which adds no code,
   is not attached at all."
  [vm image contract]
  (when-not (empty-segment? image)
    (vm/check-contract! vm/register-contract contract)
    (when-let [defect (rcode/register-image-defect image)]
      (throw (ex-info (str "Invalid register image: " (:rule defect))
                      defect))))
  (let [ident (when-not (empty-segment? image) (rcode/register-hash image))]
    (if (or (nil? ident) (some #(= ident (nth % 0)) (:images vm)))
      vm
      (let [held (:segment vm)
            offset (count (:instructions held))
            shift-body #(-> % (update :start + offset) (update :end + offset))
            combined {:bodies (into (:bodies held)
                                    (map shift-body)
                                    (:bodies image)),
                      :instructions (into (:instructions held)
                                          (map #(relocate offset %))
                                          (:instructions image))}]
        (assoc vm
               :segment combined
               :hash (rcode/register-hash combined)
               :images (conj (:images vm)
                             [ident offset
                              (count (:instructions image))]))))))


;; =============================================================================
;; Layouts: the ordered image list a code space is built from (UCF v2, 4.1)
;; =============================================================================

(def max-layout-length
  "2^52-1: the largest instruction-count sum a layout may name."
  4503599627370495)


(defn layout
  "The ordered identities of `vm`'s offset table: its current layout."
  [vm]
  (mapv #(nth % 0) (:images vm)))


(defn compose
  "The code space `images`, the component register images in layout
   order, build: `{:segment :hash :images}` where `:segment` is the
   relocated concatenation (bodies shifted likewise), `:images` the
   offset table derived by prefix sums, and `:hash` its R -- nil while
   no instruction is held, the empty base's convention.  A length sum
   beyond 2^52-1 refuses with `:layout-overflow`; nothing here validates
   an image."
  [images]
  (let [{:keys [bodies instructions rows]}
        (reduce (fn [{:keys [bodies instructions rows]} image]
                  (let [offset (count instructions)
                        n (count (:instructions image))]
                    (when (> (+ offset n) max-layout-length)
                      (throw (ex-info "Layout length overflow"
                                      {:rule :layout-overflow})))
                    {:bodies (into bodies
                                   (map #(-> %
                                             (update :start + offset)
                                             (update :end + offset)))
                                   (:bodies image))
                     :instructions (into instructions
                                         (map #(relocate offset %))
                                         (:instructions image))
                     :rows (conj rows [(rcode/register-hash image) offset n])}))
                {:bodies [] :instructions [] :rows []}
                images)
        segment {:bodies bodies :instructions instructions}]
    {:segment segment
     :hash (when (seq instructions) (rcode/register-hash segment))
     :images rows}))


(defn layout-images
  "The component image of each row of the offset table `images` over
   `segment`, relocated back to its own pc 0, in table order; nil
   unless the table covers the segment exactly and every slice rehashes
   to its row's identity."
  [segment images]
  (when (and (map? segment) (nil? (effects/table-defect
                                    (count (:instructions segment)) images)))
    (let [slices (mapv #(effects/image-slice segment %) images)]
      (when (every? true?
                    (map (fn [[ident _ _] slice]
                           (= ident (rcode/register-hash slice)))
                         images slices))
        slices))))


(defn rebuild
  "`vm` over the code space `images` (the component images in layout
   order) build, each non-empty one admitted alone under the register
   contract; the registers are reset.  The store, the parked map, the
   queues and the composition values survive."
  [vm images]
  (doseq [image images
          :when (not (empty-segment? image))]
    (when-let [defect (rcode/register-image-defect image)]
      (throw (ex-info (str "Invalid register image: " (:rule defect))
                      defect))))
  (let [{:keys [segment hash images]} (compose images)
        body0 (first (:bodies segment))]
    (assoc vm
           :segment segment
           :hash hash
           :images images
           :pc 0
           :frames []
           :registers (vec (repeat (or (:registers body0) 0) nil))
           :continuation []
           :store-of nil)))


(defn image-pc
  "Lift an absolute `pc` of `vm` to `[identity rel-pc]` by its offset
   table, or nil when no row holds it."
  [vm pc]
  (when-let [[ident off] (effects/image-row (:images vm) pc)]
    [ident (- pc off)]))


(defn absolute-pc
  "Lower `[identity rel-pc]` to an absolute pc of `vm` by its offset
   table, or nil when the identity is no row of it or `rel-pc` is no pc
   `image-pc` lifts into that row."
  [vm [ident rel-pc]]
  (let [images (:images vm)]
    (some (fn [[id off :as row]]
            (when (and (= id ident)
                       (nat-int? rel-pc)
                       (= row (effects/image-row images (+ off rel-pc))))
              (+ off rel-pc)))
          images)))


(defn create-vm
  "Build a fresh `DebruijnRegisterVM` over `segment`.
   Options: `:free-env`, `:store`, `:primitives`, `:modules`, `:make-stream`,
   `:call-in`/`:call-out`/`:call-out-cursor`/`:ffi-caller-id`/
   `:call-capacity`, `:bridge`, and `:contract`, the
   segment's stamp, required when `segment` is non-empty (`load-image`). A
   `:free-env`, `:store`, or `:primitives` binding a reserved name is
   refused (Rule R). `:link-request`/`:link-response` (the link pair
   `require` lowers to), `:origin`, and `:ancestry` are
   `yin.vm/empty-state`'s."
  ([segment] (create-vm segment {}))
  ([segment opts]
   (let [base (vm/empty-state
                (assoc (select-keys opts [:modules :make-stream :call-in
                                          :call-out :call-out-cursor
                                          :ffi-caller-id :call-capacity
                                          :link-request :link-response
                                          :origin :ancestry
                                          :capability-secret :secret-source
                                          :attach-stream :gc-threshold])
                       :primitives (or (:primitives opts) {})))]
     (-> (map->DebruijnRegisterVM
           {:segment {:bodies [], :instructions []},
            :store-of nil,
            :resources (:resources base),
            :origin (:origin base),
            :ancestry (:ancestry base),
            :capability-secret (:capability-secret base),
            :owner (:owner base),
            :secret-source (:secret-source base),
            :attach-stream (:attach-stream base),
            :hash nil,
            :images [],
            :pc 0,
            :frames [],
            :free-env (vm/check-bindings! :env (or (:free-env opts) {})),
            :registers [],
            :continuation [],
            :store (merge (:store base)
                          (vm/check-bindings! :store (:store opts))),
            :blocked? false,
            :halted? true,
            :wait-set [],
            :ready-queue [],
            :parked {},
            :heap (:heap base),
            :gc (:gc base),
            :id-counter 0,
            :ffi-caller-id (:ffi-caller-id base),
            :value nil,
            :make-stream (:make-stream base),
            :bridge nil,
            :primitives (:primitives base),
            :callable-effects (:callable-effects base),
            :modules (or (:modules opts) {})})
         (load-image segment (:contract opts))
         (ffi/attach (:bridge opts))))))


;; =============================================================================
;; Return transitions & restore
;; =============================================================================

(defn- fresh-transient-regs
  [n]
  (loop [i 0, r (transient [])]
    (if (< i n)
      (recur (inc i) (conj! r nil))
      r)))


(defn- hot-restore-registers
  [n saved dest value]
  (let [cnt (count saved)
        regs (loop [i 0, r (fresh-transient-regs n)]
               (if (< i cnt)
                 (let [pair (nth saved i)]
                   (recur (inc i) (assoc! r (nth pair 0) (nth pair 1))))
                 r))]
    (if (some? dest) (assoc! regs dest value) regs)))


(defn- hot-return-registers
  [bodies frame value]
  (let [n (:registers (body-of-bodies bodies (:return-pc frame)))]
    (hot-restore-registers n (:regs frame) (:dest frame) value)))


(defn- return-transition
  "Unified return transition: restores caller frame from continuation if
   pending, otherwise halts the VM with `val`. Only pc, frames, registers,
   and continuation are restored (yin.vm.linker.md section 7.3, r7): a
   frame carries no code space, so an image attached while the call was
   in flight stays attached, and the absolute `:return-pc` still names
   the caller's instruction in the grown code space."
  [vm val]
  (let [continuation (:continuation vm)]
    (if (seq continuation)
      (let [frame (peek continuation)
            final-regs (persistent!
                         (hot-return-registers (:bodies (:segment vm))
                                               frame val))]
        (assoc vm
               :pc (:return-pc frame)
               :frames (:frames frame)
               :registers final-regs
               :continuation (pop continuation)
               :store-of (:store-of frame)
               :value val
               :halted? false))
      (assoc vm :halted? true, :value val, :store-of nil))))


(defn- refuse-continuation!
  [base entry]
  (throw (ex-info "Cannot restore a continuation of another model or image"
                  {:reason :foreign-format,
                   :rule :continuation-format,
                   :format (:format entry),
                   :hash (:hash entry),
                   :image (:image entry),
                   :expected-format format-tag,
                   :expected-hash (:hash base),
                   :images (:images base)})))


(defn- check-format!
  "Refuse `entry` unless it is this model's payload for a row of the offset
   table (r6)."
  [base entry]
  (when-not (and (= format-tag (:format entry))
                 (some #(= (:image entry) (nth % 0)) (:images base)))
    (refuse-continuation! base entry)))


(defn- write-back
  "Write `entry`'s registers back and deliver `val` via `:write-result` or
   `:return-result`. Registers only: `:segment` is kernel state."
  [base entry val]
  (if (= :return-result (:resume-mode entry))
    (return-transition (assoc base
                              :pc (:pc entry)
                              :frames (:frames entry)
                              :continuation (:continuation entry)
                              :store-of (:store-of entry)
                              :halted? false)
                       val)
    (let [pc (:pc entry)
          body (body-of-pc (:segment base) pc)
          final-regs (persistent!
                       (hot-restore-registers (:registers body)
                                              (:regs entry)
                                              (:dest entry)
                                              val))]
      (assoc base
             :pc pc
             :frames (:frames entry)
             :registers final-regs
             :continuation (:continuation entry)
             :store-of (:store-of entry)
             :value val
             :halted? false))))


(defn register-restore
  "The register VM's restore function, `base entry val -> state`
   (design section 5.2.3). Validates format identity and that the entry's
   `:image` is a row of the offset table (yin.vm.linker.md section 7.3,
   r6; `:hash` is never a restore key, since it changes at every
   `attach-image`), checks that the payload is defect-free via
   effects/continuation-defect, checks that `val` is plain data, handles
   the FFI two-step, and delivers `val` via `:write-result` or
   `:return-result`. The entry restores registers only and never assigns
   `:segment`: the code space is kernel state."
  [base entry val]
  (check-format! base entry)
  (when-let [defect (effects/continuation-defect entry)]
    (throw (ex-info "Corrupt or tampered continuation payload"
                    defect)))
  (when-not (vm/machine-data? val)
    (throw (ex-info "Resume value must be plain data"
                    {:rule :resume-value, :val val})))
  (if (:request-sent entry)
    (-> base
        (update :wait-set (fnil conj [])
                (ffi/response-wait-entry entry (:call-id entry)))
        (assoc :value :yin/blocked
               :blocked? true
               :halted? false))
    (let [call-id (:call-id entry)
          base (if call-id (update base :parked dissoc call-id) base)
          val (if call-id (ffi/call-result val call-id) val)]
      (write-back base entry val))))


;; =============================================================================
;; Effects & FFI dispatch
;; =============================================================================

(defn- payload-of
  "The continuation payload of `inst` (`effects/continuation-payload`),
   carrying the running body's module store when there is one."
  [vm inst]
  (cond-> (effects/continuation-payload vm inst)
    (:store-of vm) (assoc :store-of (:store-of vm))))


(defn- park-entry-fns
  [payload]
  {:stream/put (fn [_state effect result]
                 (assoc payload
                        :reason :put
                        :stream-id (:stream-id result)
                        :datom (:val effect))),
   :stream/next (fn [_state _effect result]
                  (assoc payload
                         :reason :next
                         :cursor-ref (:cursor-ref result)
                         :stream-id (:stream-id result))),
   :module/require (fn [_state _effect _result] payload)})


(defn- run-effect
  [vm effect inst]
  (let [opts (when (rcode/boundary-opcodes (first inst))
               {:park-entry-fns
                (park-entry-fns (payload-of vm inst))})
        pc' (inc (:pc vm))
        {:keys [state value blocked?]}
        (engine/handle-effect vm effect opts)]
    (if blocked?
      (assoc state :pc pc')
      (let [rd (nth inst 1)]
        (assoc state
               :pc pc'
               :registers (assoc (:registers state) rd value))))))


(defn- run-call-effect
  [vm effect inst]
  (let [payload (payload-of vm inst)
        tail? (true? (nth inst 4))
        pc' (inc (:pc vm))
        {:keys [state value blocked?]}
        (engine/handle-effect vm
                              effect
                              {:park-entry-fns (park-entry-fns payload)})]
    (if blocked?
      (assoc state :pc pc')
      (if tail?
        (return-transition state value)
        (let [rd (nth inst 1)]
          (assoc state
                 :pc pc'
                 :registers (assoc (:registers state) rd value)))))))


(defn- ffi-call
  [vm inst]
  (let [{:keys [pc registers resources]} vm
        op (nth inst 2)
        arg-regs (nth inst 3)
        args (mapv #(nth registers %) arg-regs)
        {:keys [call-in]} (ffi/require-call-pair! resources op)
        payload (payload-of vm inst)
        call-id (ffi/call-id vm (engine/park-id vm))
        ;; the request carries `args` out of the VM's view
        parked (engine/park-continuation (assoc (engine/pin-refs vm args)
                                                :pc (inc pc))
                                         payload
                                         call-id)
        request (apply2/request call-id op args)
        result (ffi/put-request vm call-in request)
        blocked (fn [entry]
                  (-> parked
                      (update :wait-set (fnil conj []) entry)
                      (assoc :value :yin/blocked
                             :blocked? true
                             :halted? false)))]
    (case (:dao.stream/outcome result)
      :dao.stream/ok (blocked (ffi/response-wait-entry payload call-id))
      :dao.stream/full (blocked (assoc payload
                                       :request-sent true
                                       :call-id call-id
                                       :op op
                                       :reason :put
                                       :stream-id vm/call-in-stream-key
                                       :datom request))
      (throw (ex-info "FFI request could not be appended"
                      {:op op,
                       :outcome (or (:dao.stream/outcome result)
                                    (:dao.stream.apply/outcome result))})))))


;; =============================================================================
;; Instruction step function
;; =============================================================================

(defn- step1
  "Execute exactly one instruction and return the resulting VM."
  [vm]
  (let [{:keys [segment pc frames free-env registers continuation
                primitives modules store-of]} vm
        inst (nth (:instructions segment) pc)
        op (nth inst 0)]
    (case op
      :const
      (assoc vm
             :pc (inc pc)
             :registers (assoc registers (nth inst 1) (nth inst 2)))

      :load-bound
      (let [val (frame-value frames (nth inst 2) (nth inst 3))]
        (assoc vm
               :pc (inc pc)
               :registers (assoc registers (nth inst 1) val)))

      :load-free
      (let [val (engine/resolve-var free-env
                                    (engine/active-store vm store-of)
                                    primitives modules (nth inst 2))]
        (assoc vm
               :pc (inc pc)
               :registers (assoc registers (nth inst 1) val)))

      :closure
      (let [clos (values/closure (:owner vm)
                                 (cond-> {:type :closure,
                                          :arity (nth inst 2),
                                          :body-pc (nth inst 3),
                                          :frames frames}
                                   store-of (assoc :store-of store-of)))]
        (assoc vm
               :pc (inc pc)
               :registers (assoc registers (nth inst 1) clos)))

      :move
      (let [val (nth registers (nth inst 2))]
        (assoc vm
               :pc (inc pc)
               :registers (assoc registers (nth inst 1) val)))

      :call
      (let [rd (nth inst 1)
            fn-reg (nth inst 2)
            arg-regs (nth inst 3)
            tail? (nth inst 4)
            live (nth inst 5)
            f (nth registers fn-reg)
            args (mapv #(nth registers %) arg-regs)]
        (case (engine/operator-kind vm f)
          :closure
          (let [c (values/payload f)
                callee-pc (:body-pc c)
                callee-body (body-of-pc segment callee-pc)
                callee-arity (:arity c)
                callee-reg-count (:registers callee-body)
                locals (bind-positional callee-arity args)
                body-frames (conj (:frames c) locals)
                callee-regs (into locals
                                  (repeat (- callee-reg-count callee-arity)
                                          nil))
                ;; The frame carries no code space (r7): its absolute
                ;; :return-pc survives every later append.
                continuation'
                (if tail?
                  continuation
                  (conj continuation
                        (cond-> {:site-pc pc,
                                 :return-pc (inc pc),
                                 :frames frames,
                                 :regs (mapv (fn [r] [r (nth registers r)])
                                             live),
                                 :live live,
                                 :dest rd}
                          store-of (assoc :store-of store-of))))]
            (assoc vm
                   :pc callee-pc
                   :frames body-frames
                   :registers callee-regs
                   :continuation continuation'
                   :store-of (:store-of c)))

          :host-fn
          (let [result (apply f args)]
            (if (module/effect? result)
              (run-call-effect (engine/check-callee-effect! vm f result [:register pc])
                               result
                               inst)
              (if tail?
                (return-transition vm result)
                (assoc vm
                       :pc (inc pc)
                       :registers (assoc registers rd result)))))

          ;; A captured continuation: abortive, so the call site's
          ;; registers, frames and return frames are dropped and the
          ;; captured ones restored with the argument in the capture's
          ;; destination register. The store is not a register. An
          ;; in-machine value, so only its identity is checked: the
          ;; payload-defect and plain-data gates are for a continuation
          ;; or value crossing into the machine, and a capture's live
          ;; registers may hold closures and primitives.
          :continuation
          (let [v (engine/continuation-argument args)
                c (values/payload f)]
            (check-format! vm c)
            (write-back vm c v))))

      :branch-false
      (let [c (nth registers (nth inst 1))]
        (assoc vm :pc (if c (inc pc) (nth inst 2))))

      :jump
      (assoc vm :pc (nth inst 1))

      :return
      (return-transition vm (nth registers (nth inst 1)))

      :halt
      (assoc vm
             :halted? true, :value (nth registers (nth inst 1)), :store-of nil)

      ;; A module closure's store instructions route to its module store,
      ;; with no ambient fallback (yin.vm.linker.md section 7.3, r7).
      :store-get
      (assoc vm
             :pc (inc pc)
             :registers (assoc registers
                               (nth inst 1)
                               (get (engine/active-store vm store-of)
                                    (nth inst 2))))

      :store-put
      (let [key (nth inst 2)
            val (nth inst 3)]
        (assoc (engine/put-active vm store-of key val)
               :pc (inc pc)
               :registers (assoc registers (nth inst 1) val)))

      ;; :define -- the definition transition: register `rs` is written
      ;; under the literal name and into `rd`. The operator is never
      ;; resolved (Rule R).
      :define
      (let [val (nth registers (nth inst 3))]
        (assoc (engine/put-active vm store-of (nth inst 2) val)
               :pc (inc pc)
               :registers (assoc registers (nth inst 1) val)))

      :gensym
      (let [[id vm'] (engine/gensym vm (nth inst 2))]
        (assoc vm'
               :pc (inc pc)
               :registers (assoc (:registers vm') (nth inst 1) id)))

      :stream-make
      (let [cap (or (nth inst 2) vm/default-stream-capacity)]
        (run-effect vm (module/make-effect :stream/make {:capacity cap}) inst))

      :stream-put
      (let [sr (nth registers (nth inst 2))
            vr (nth registers (nth inst 3))]
        (run-effect vm (module/make-effect :stream/put {:stream sr, :val vr}) inst))

      :stream-cursor
      (let [sr (nth registers (nth inst 2))]
        (run-effect vm (module/make-effect :stream/cursor {:stream sr}) inst))

      :stream-next
      (let [cr (nth registers (nth inst 2))]
        (run-effect vm (module/make-effect :stream/next {:cursor cr}) inst))

      :stream-close
      (let [sr (nth registers (nth inst 2))]
        (run-effect vm (module/make-effect :stream/close {:stream sr}) inst))

      :current-continuation
      (let [payload (payload-of vm inst)
            reified (values/continuation
                      (:owner vm)
                      (merge {:type :reified-continuation} payload))]
        (assoc vm
               :pc (inc pc)
               :registers (assoc registers (nth inst 1) reified)))

      :park
      (let [payload (payload-of vm inst)]
        (engine/park-continuation (assoc vm :pc (inc pc)) payload))

      :resume
      (let [val (nth registers (nth inst 2))]
        (engine/resume-continuation vm (nth inst 1) val register-restore))

      :ffi-call
      (ffi-call vm inst)

      (throw (ex-info (str "Unknown opcode in segment: " op)
                      {:rule :unknown-opcode, :op op, :pc pc})))))


;; =============================================================================
;; Scheduling & Protocol Implementations
;; =============================================================================

;; Internal non-escaping step carrier returned only by cold/boundary opcode
;; helpers so `run-active-continuation` stays small enough for HotSpot C2 JIT
;; (`< 8000` bytecodes) while hot compute/call/return arms `recur` directly
;; with zero carrier allocation.
(deftype RegStep
  [state pc frames regs k store value])


(defn- editable-transient
  [v]
  (if #?(:cljd (satisfies? cljd.core/IEditableCollection v)
         :cljs (or (instance? PersistentVector v)
                   (satisfies? IEditableCollection v))
         :clj (instance? clojure.lang.IEditableCollection v))
    (transient v)
    (reduce conj! (transient []) v)))


(defn- hot-pop!
  "Pop one element from transient vector `tv`. On ClojureDart, works around
   `TransientVector.-pop!` passing `cnt - 1` instead of `cnt - 2` to
   `tv-editable-array-for` at multiple-of-32 tail boundaries (`cnt = 32*m + 1`
   for `m >= 1`, which indexes a nil `VectorNode` slot in `tv-ensure-editable`)
   and produces a fresh empty transient when `cnt <= 1`, keeping every pop O(1)."
  #?(:clj {:inline (fn [tv] `(pop! ~tv))})
  [tv]
  #?(:cljd (let [n (count tv)]
             (cond
               (zero? n) (pop! tv)
               (== n 1) (transient [])
               (zero? (bit-and (dec n) 31)) (transient (pop (persistent! tv)))
               :else (pop! tv)))
     :default (pop! tv)))


(defn- hot-frame
  [continuation]
  (let [n (count continuation)]
    (when (pos? n) (nth continuation (dec n)))))


(defn- collect-reg-args
  [regs arg-regs]
  (let [n (count arg-regs)]
    (case n
      0 []
      1 [(nth regs (nth arg-regs 0))]
      2 [(nth regs (nth arg-regs 0)) (nth regs (nth arg-regs 1))]
      3 [(nth regs (nth arg-regs 0))
         (nth regs (nth arg-regs 1))
         (nth regs (nth arg-regs 2))]
      4 [(nth regs (nth arg-regs 0))
         (nth regs (nth arg-regs 1))
         (nth regs (nth arg-regs 2))
         (nth regs (nth arg-regs 3))]
      (loop [i 0, acc (transient [])]
        (if (< i n)
          (recur (inc i) (conj! acc (nth regs (nth arg-regs i))))
          (persistent! acc))))))


(defn- hot-bind-positional
  [arity regs arg-regs]
  (let [argc (count arg-regs)]
    (case arity
      0 []
      1 [(if (pos? argc) (nth regs (nth arg-regs 0)) nil)]
      2 [(if (pos? argc) (nth regs (nth arg-regs 0)) nil)
         (if (< 1 argc) (nth regs (nth arg-regs 1)) nil)]
      3 [(if (pos? argc) (nth regs (nth arg-regs 0)) nil)
         (if (< 1 argc) (nth regs (nth arg-regs 1)) nil)
         (if (< 2 argc) (nth regs (nth arg-regs 2)) nil)]
      4 [(if (pos? argc) (nth regs (nth arg-regs 0)) nil)
         (if (< 1 argc) (nth regs (nth arg-regs 1)) nil)
         (if (< 2 argc) (nth regs (nth arg-regs 2)) nil)
         (if (< 3 argc) (nth regs (nth arg-regs 3)) nil)]
      (loop [i 0, acc (transient [])]
        (if (< i arity)
          (recur (inc i)
                 (conj! acc (if (< i argc) (nth regs (nth arg-regs i)) nil)))
          (persistent! acc))))))


(defn- save-live-regs
  [regs live]
  (let [n (count live)]
    (case n
      0 []
      1 (let [r0 (nth live 0)] [[r0 (nth regs r0)]])
      2 (let [r0 (nth live 0)
              r1 (nth live 1)]
          [[r0 (nth regs r0)] [r1 (nth regs r1)]])
      3 (let [r0 (nth live 0)
              r1 (nth live 1)
              r2 (nth live 2)]
          [[r0 (nth regs r0)] [r1 (nth regs r1)] [r2 (nth regs r2)]])
      (loop [i 0, acc (transient [])]
        (if (< i n)
          (let [r (nth live i)]
            (recur (inc i) (conj! acc [r (nth regs r)])))
          (persistent! acc))))))


(defn- make-reg-closure
  [state inst frames store-of]
  (values/closure
    (:owner state)
    (cond-> {:type :closure,
             :arity (nth inst 2),
             :body-pc (nth inst 3),
             :frames frames}
      store-of (assoc :store-of store-of))))


(defn- push-reg-frame!
  [k pc rd frames regs live store-of]
  (conj! k (cond-> {:site-pc pc,
                    :return-pc (inc pc),
                    :frames frames,
                    :regs (save-live-regs regs live),
                    :live live,
                    :dest rd}
             store-of (assoc :store-of store-of))))


(defn- init-callee-regs
  [locals arity n]
  (loop [i arity, r (transient locals)]
    (if (< i n)
      (recur (inc i) (conj! r nil))
      r)))


(defn- invoke-reg-host-fn
  [f regs arg-regs]
  (case (count arg-regs)
    0 (f)
    1 (f (nth regs (nth arg-regs 0)))
    2 (f (nth regs (nth arg-regs 0))
         (nth regs (nth arg-regs 1)))
    3 (f (nth regs (nth arg-regs 0))
         (nth regs (nth arg-regs 1))
         (nth regs (nth arg-regs 2)))
    4 (f (nth regs (nth arg-regs 0))
         (nth regs (nth arg-regs 1))
         (nth regs (nth arg-regs 2))
         (nth regs (nth arg-regs 3)))
    (apply f (collect-reg-args regs arg-regs))))


(defn- hot-snapshot
  [base pc frames regs continuation store-of value]
  (assoc base
         :pc pc
         :frames frames
         :registers (persistent! regs)
         :continuation (persistent! continuation)
         :store-of store-of
         :value value))


(defn- halt-reg-snapshot
  [base pc frames regs continuation result]
  (assoc (hot-snapshot base pc frames regs continuation nil result)
         :halted? true))


(defn- hot-payload
  [state site-pc frames regs pk store-of inst]
  (let [op (nth inst 0)
        _ (when-not (rcode/boundary-opcodes op)
            (throw (ex-info "Instruction is not a continuation boundary"
                            {:rule :continuation-site, :pc site-pc})))
        live (nth inst (rcode/live-slot-index op))
        tail? (and (= :call op) (true? (nth inst 4)))
        pc' (inc site-pc)
        images (:images state)]
    (cond-> {:segment (:segment state),
             :site-pc site-pc,
             :pc pc',
             :frames frames,
             :regs (save-live-regs regs live),
             :live live,
             :continuation pk,
             :dest (if tail? nil (nth inst 1)),
             :resume-mode (if tail? :return-result :write-result),
             :format format-tag,
             :hash (:hash state),
             :image (nth (effects/image-row images pc') 0 nil)}
      (< 1 (count images)) (assoc :images images)
      store-of (assoc :store-of store-of))))


(defn- hot-run-effect
  [state pc frames regs k store-of effect inst]
  (let [parked-k (volatile! nil)
        freeze-payload!
        (fn []
          (let [pk (or @parked-k
                       (let [v (persistent! k)]
                         (vreset! parked-k v)
                         v))]
            (hot-payload state pc frames regs pk store-of inst)))
        lazy-builders
        {:stream/put (fn [_state eff res]
                       (assoc (freeze-payload!)
                              :reason :put
                              :stream-id (:stream-id res)
                              :datom (:val eff))),
         :stream/next (fn [_state _eff res]
                        (assoc (freeze-payload!)
                               :reason :next
                               :cursor-ref (:cursor-ref res)
                               :stream-id (:stream-id res))),
         :module/require (fn [_state _eff _res]
                           (freeze-payload!))}
        s0 (if (= store-of (:store-of state))
             state
             (assoc state :store-of store-of))
        {:keys [state value blocked?]}
        (engine/handle-effect s0 effect {:park-entry-fns lazy-builders})]
    (if blocked?
      {:blocked (assoc state
                       :pc (inc pc)
                       :frames frames
                       :registers (persistent! regs)
                       :continuation (or @parked-k (persistent! k))
                       :store-of store-of)}
      {:state state,
       :value value,
       :k (if-some [pk @parked-k] (transient pk) k)})))


(defn- step-reg-call-effect
  [state bodies pc frames regs k store-of value f result inst]
  (if (engine/allocation-collects? state result)
    (let [ready (hot-snapshot state pc frames regs k store-of value)
          next-state (run-call-effect
                       (engine/check-callee-effect!
                         ready f result [:register pc])
                       result inst)]
      (if (engine/active-continuation? next-state)
        (RegStep. next-state
                  (:pc next-state)
                  (:frames next-state)
                  (editable-transient (:registers next-state))
                  (editable-transient (:continuation next-state))
                  (:store-of next-state)
                  (:value next-state))
        next-state))
    (let [s0 (if (= store-of (:store-of state))
               state
               (assoc state :store-of store-of))
          checked (engine/check-callee-effect! s0 f result [:register pc])
          eff-res (hot-run-effect checked pc frames regs k store-of result inst)]
      (if-let [blocked (:blocked eff-res)]
        blocked
        (let [next-state (:state eff-res)
              eff-val (:value eff-res)
              k1 (:k eff-res)
              tail? (nth inst 4)]
          (if tail?
            (if-let [frame (hot-frame k1)]
              (RegStep. next-state
                        (:return-pc frame)
                        (:frames frame)
                        (hot-return-registers bodies frame eff-val)
                        (hot-pop! k1)
                        (:store-of frame)
                        eff-val)
              (halt-reg-snapshot next-state pc frames regs k1 eff-val))
            (RegStep. next-state
                      (inc pc)
                      frames
                      (assoc! regs (nth inst 1) eff-val)
                      k1
                      store-of
                      eff-val)))))))


(defn- step-reg-call-continuation
  [state bodies regs f arg-regs]
  (let [argc (count arg-regs)
        _ (when-not (= 1 argc)
            (throw (ex-info "Continuation expects exactly one argument"
                            {:reason :continuation-arity, :argc argc})))
        result (nth regs (nth arg-regs 0))
        c (values/payload f)]
    (check-format! state c)
    (if (= :return-result (:resume-mode c))
      (let [ck (:continuation c)]
        (if (seq ck)
          (let [frame (peek ck)]
            (RegStep. state
                      (:return-pc frame)
                      (:frames frame)
                      (hot-return-registers bodies frame result)
                      (hot-pop! (editable-transient ck))
                      (:store-of frame)
                      result))
          (assoc state
                 :pc (:pc c)
                 :frames (:frames c)
                 :registers (persistent! regs)
                 :continuation ck
                 :store-of nil
                 :value result
                 :halted? true)))
      (let [target-pc (:pc c)
            n (:registers (body-of-bodies bodies target-pc))]
        (RegStep. state
                  target-pc
                  (:frames c)
                  (hot-restore-registers n (:regs c) (:dest c) result)
                  (editable-transient (:continuation c))
                  (:store-of c)
                  result)))))


(defn- hot-ffi-call
  [state pc frames regs k store-of value inst]
  (let [op (nth inst 2)
        args (collect-reg-args regs (nth inst 3))
        {:keys [call-in]} (ffi/require-call-pair! (:resources state) op)
        pk (persistent! k)
        pregs (persistent! regs)
        payload (hot-payload state pc frames pregs pk store-of inst)
        vm1 (assoc state
                   :pc (inc pc)
                   :frames frames
                   :registers pregs
                   :continuation pk
                   :store-of store-of
                   :value value)
        call-id (ffi/call-id vm1 (engine/park-id vm1))
        parked (engine/park-continuation (engine/pin-refs vm1 args)
                                         payload
                                         call-id)
        request (apply2/request call-id op args)
        result (ffi/put-request vm1 call-in request)
        blocked (fn [entry]
                  (-> parked
                      (update :wait-set (fnil conj []) entry)
                      (assoc :value :yin/blocked
                             :blocked? true
                             :halted? false)))]
    (case (:dao.stream/outcome result)
      :dao.stream/ok (blocked (ffi/response-wait-entry payload call-id))
      :dao.stream/full (blocked (assoc payload
                                       :request-sent true
                                       :call-id call-id
                                       :op op
                                       :reason :put
                                       :stream-id vm/call-in-stream-key
                                       :datom request))
      (throw (ex-info "FFI request could not be appended"
                      {:op op,
                       :outcome (or (:dao.stream/outcome result)
                                    (:dao.stream.apply/outcome result))})))))


(defn- step-reg-stream-op
  [op inst state pc frames regs k store-of]
  (case op
    :stream-make
    (let [cap (or (nth inst 2) vm/default-stream-capacity)
          {:keys [state value]}
          (engine/handle-effect
            state
            (module/make-effect :stream/make {:capacity cap})
            nil)]
      (RegStep. state (inc pc) frames (assoc! regs (nth inst 1) value)
                k store-of value))

    :stream-put
    (let [eff (module/make-effect :stream/put
                                  {:stream (nth regs (nth inst 2)),
                                   :val (nth regs (nth inst 3))})
          eff-res (hot-run-effect state pc frames regs k store-of eff inst)]
      (if-let [blocked (:blocked eff-res)]
        blocked
        (let [eff-val (:value eff-res)]
          (RegStep. (:state eff-res) (inc pc) frames
                    (assoc! regs (nth inst 1) eff-val)
                    (:k eff-res) store-of eff-val))))

    :stream-cursor
    (let [{:keys [state value]}
          (engine/handle-effect
            state
            (module/make-effect :stream/cursor
                                {:stream (nth regs (nth inst 2))})
            nil)]
      (RegStep. state (inc pc) frames (assoc! regs (nth inst 1) value)
                k store-of value))

    :stream-next
    (let [eff (module/make-effect :stream/next
                                  {:cursor (nth regs (nth inst 2))})
          eff-res (hot-run-effect state pc frames regs k store-of eff inst)]
      (if-let [blocked (:blocked eff-res)]
        blocked
        (let [eff-val (:value eff-res)]
          (RegStep. (:state eff-res) (inc pc) frames
                    (assoc! regs (nth inst 1) eff-val)
                    (:k eff-res) store-of eff-val))))

    :stream-close
    (let [{:keys [state value]}
          (engine/handle-effect
            state
            (module/make-effect :stream/close
                                {:stream (nth regs (nth inst 2))})
            nil)]
      (RegStep. state (inc pc) frames (assoc! regs (nth inst 1) value)
                k store-of value))))


(defn- step-reg-control-op
  [op inst state pc frames regs k store-of value]
  (case op
    :halt
    (halt-reg-snapshot state pc frames regs k (nth regs (nth inst 1)))

    :current-continuation
    (let [k-empty? (zero? (count k))
          pk (if k-empty? [] (persistent! k))
          payload (hot-payload state pc frames regs pk store-of inst)
          reified (values/continuation
                    (:owner state)
                    (assoc payload :type :reified-continuation))
          k' (if k-empty? k (transient pk))]
      (RegStep. state (inc pc) frames (assoc! regs (nth inst 1) reified)
                k' store-of value))

    :park
    (let [pk (persistent! k)
          pregs (persistent! regs)
          payload (hot-payload state pc frames pregs pk store-of inst)]
      (engine/park-continuation
        (assoc state
               :pc (inc pc)
               :frames frames
               :registers pregs
               :continuation pk
               :store-of store-of
               :value value)
        payload))

    :resume
    (let [val (nth regs (nth inst 2))
          ready (hot-snapshot state pc frames regs k store-of value)
          next-state (engine/resume-continuation
                       ready (nth inst 1) val register-restore)]
      (if (engine/active-continuation? next-state)
        (RegStep. next-state
                  (:pc next-state)
                  (:frames next-state)
                  (editable-transient (:registers next-state))
                  (editable-transient (:continuation next-state))
                  (:store-of next-state)
                  (:value next-state))
        next-state))

    :ffi-call
    (hot-ffi-call state pc frames regs k store-of value inst)

    (throw (ex-info (str "Unknown opcode in segment: " op)
                    {:rule :unknown-opcode, :op op, :pc pc}))))


(defn- step-reg-boundary
  [op inst state pc frames regs k store-of value]
  (case op
    (:stream-make :stream-put :stream-cursor :stream-next :stream-close)
    (step-reg-stream-op op inst state pc frames regs k store-of)
    (step-reg-control-op op inst state pc frames regs k store-of value)))


(defn- run-active-continuation
  [vm fuel]
  ;; Stale-field contract: while an activation runs in this loop, `:pc`,
  ;; `:frames`, `:registers`, `:continuation`, `:store-of`, and `:value` live
  ;; in loop locals (with `regs` and `k` as owner-local transients), so those
  ;; keys on `state` are stale until `hot-snapshot` or a boundary exit writes
  ;; them back. Any engine operation that traces `module/gc-roots` (guarded by
  ;; the shared `engine/allocation-collects?` predicate) or inspects full VM
  ;; registers must materialize `state` via `hot-snapshot` first; non-parking
  ;; `engine/handle-effect` paths touch only `:store`, `:module-stores`,
  ;; `:resources`, `:heap`, `:gc`, `:id-counter`, and `:yin.k/*`.
  (let [segment (:segment vm)
        bodies (:bodies segment)
        instructions (:instructions segment)]
    (loop [state vm
           pc (:pc vm)
           frames (:frames vm)
           regs (editable-transient (:registers vm))
           k (editable-transient (:continuation vm))
           store-of (:store-of vm)
           value (:value vm)
           fuel fuel]
      (if (and fuel (zero? fuel))
        (hot-snapshot state pc frames regs k store-of value)
        (let [inst (nth instructions pc)
              op (nth inst 0)
              remaining (when fuel (dec fuel))]
          (case op
            :const
            (recur state (inc pc) frames (assoc! regs (nth inst 1) (nth inst 2))
                   k store-of value remaining)

            :load-bound
            (recur state (inc pc) frames
                   (assoc! regs (nth inst 1)
                           (frame-value frames (nth inst 2) (nth inst 3)))
                   k store-of value remaining)

            :load-free
            (recur state (inc pc) frames
                   (assoc! regs (nth inst 1)
                           (engine/resolve-var
                             (:free-env state)
                             (engine/active-store state store-of)
                             (:primitives state) (:modules state) (nth inst 2)))
                   k store-of value remaining)

            :closure
            (recur state (inc pc) frames
                   (assoc! regs (nth inst 1)
                           (make-reg-closure state inst frames store-of))
                   k store-of value remaining)

            :move
            (recur state (inc pc) frames
                   (assoc! regs (nth inst 1) (nth regs (nth inst 2)))
                   k store-of value remaining)

            :call
            (let [rd (nth inst 1)
                  f (nth regs (nth inst 2))
                  arg-regs (nth inst 3)
                  tail? (nth inst 4)]
              (case (engine/operator-kind state f)
                :closure
                (let [c (values/payload f)
                      entry (:body-pc c)
                      arity (:arity c)
                      locals (hot-bind-positional arity regs arg-regs)
                      n (:registers (body-of-bodies bodies entry))
                      k' (if tail?
                           k
                           (push-reg-frame!
                             k pc rd frames regs (nth inst 5) store-of))]
                  (recur state entry (conj (:frames c) locals)
                         (init-callee-regs locals arity n)
                         k' (:store-of c) value remaining))

                :host-fn
                (let [result (invoke-reg-host-fn f regs arg-regs)]
                  (cond
                    (module/effect? result)
                    (let [res (step-reg-call-effect
                                state bodies pc frames regs k store-of value
                                f result inst)]
                      (if (instance? RegStep res)
                        (let [^RegStep step res]
                          (recur (.-state step) (.-pc step) (.-frames step)
                                 (.-regs step) (.-k step) (.-store step)
                                 (.-value step) remaining))
                        res))

                    tail?
                    (if-let [frame (hot-frame k)]
                      (recur state (:return-pc frame) (:frames frame)
                             (hot-return-registers bodies frame result)
                             (hot-pop! k) (:store-of frame) result remaining)
                      (halt-reg-snapshot state pc frames regs k result))

                    :else
                    (recur state (inc pc) frames (assoc! regs rd result)
                           k store-of value remaining)))

                :continuation
                (let [res (step-reg-call-continuation
                            state bodies regs f arg-regs)]
                  (if (instance? RegStep res)
                    (let [^RegStep step res]
                      (recur (.-state step) (.-pc step) (.-frames step)
                             (.-regs step) (.-k step) (.-store step)
                             (.-value step) remaining))
                    res))))

            :branch-false
            (recur state (if (nth regs (nth inst 1)) (inc pc) (nth inst 2))
                   frames regs k store-of value remaining)

            :jump
            (recur state (nth inst 1) frames regs k store-of value remaining)

            :return
            (let [result (nth regs (nth inst 1))]
              (if-let [frame (hot-frame k)]
                (recur state (:return-pc frame) (:frames frame)
                       (hot-return-registers bodies frame result)
                       (hot-pop! k) (:store-of frame) result remaining)
                (halt-reg-snapshot state pc frames regs k result)))

            :store-get
            (recur state (inc pc) frames
                   (assoc! regs (nth inst 1)
                           (get (engine/active-store state store-of) (nth inst 2)))
                   k store-of value remaining)

            :store-put
            (let [val (nth inst 3)
                  next-state (engine/put-active state store-of (nth inst 2) val)]
              (recur next-state (inc pc) frames (assoc! regs (nth inst 1) val)
                     k store-of value remaining))

            :define
            (let [val (nth regs (nth inst 3))
                  next-state (engine/put-active state store-of (nth inst 2) val)]
              (recur next-state (inc pc) frames (assoc! regs (nth inst 1) val)
                     k store-of value remaining))

            :gensym
            (let [[id next-state] (engine/gensym state (nth inst 2))]
              (recur next-state (inc pc) frames (assoc! regs (nth inst 1) id)
                     k store-of value remaining))

            (let [res (step-reg-boundary
                        op inst state pc frames regs k store-of value)]
              (if (instance? RegStep res)
                (let [^RegStep step res]
                  (recur (.-state step) (.-pc step) (.-frames step)
                         (.-regs step) (.-k step) (.-store step)
                         (.-value step) remaining))
                res))))))))


(defn run-fuel
  "Run at most fuel instructions of the current activation."
  [vm fuel]
  (when-not (and (integer? fuel) (pos? fuel))
    (throw (ex-info "Fuel must be a positive exact integer"
                    {:rule :fuel, :fuel fuel})))
  (cond
    (engine/active-continuation? vm)
    (run-active-continuation vm fuel)

    (or (:blocked? vm) (seq (:ready-queue vm)))
    (let [vm' (engine/scheduler-round vm register-restore)]
      (if (and (> fuel 1) (engine/active-continuation? vm'))
        (run-active-continuation vm' (dec fuel))
        vm'))

    :else vm))


(defn- run-scheduler
  "The raw runner: already-loaded work only, through the shared scheduler
   loop with this machine's hot activation runner and its restore bound
   into the engine's run-queue resumption. `ffi/maybe-run` wraps this for
   bridge dispatch."
  [vm]
  (engine/run-loop vm
                   engine/active-continuation?
                   #(run-active-continuation % nil)
                   #(engine/resume-from-run-queue % register-restore)))


(extend-type DebruijnRegisterVM
  vm/IVM
  (step [this]
    (cond (engine/active-continuation? this) (step1 this)
          (or (:blocked? this) (seq (:ready-queue this)))
          (engine/scheduler-round this register-restore)
          :else this))
  (run [this] (ffi/maybe-run this run-scheduler))
  (eval [_ ast]
    (throw
      (ex-info
        (str "The de Bruijn register kernel executes raw instruction vectors, "
             "not AST: lower and adapt it first "
             "(yin.vm.semantic.derive/register-image over the projected semantic vector), then load and run the "
             "resulting image")
        {:ast ast})))
  ;; A reset is a fresh run over the held code space, not a load: the
  ;; offset table is kernel state only the loaders and `attach-image`
  ;; write (yin.vm.linker.md section 7.3, r7), so it survives.
  (reset [this]
    (assoc (install-image this (:segment this)) :images (:images this)))
  (halted? [this] (engine/halted-with-empty-queue? this))
  (blocked? [this] (engine/vm-blocked? this))
  (value [this] (engine/vm-value this))

  vm/IVMState
  (control [this] {:pc (:pc this)})
  (environment [_this]
    (throw
      (ex-info
        (str "environment is not implemented: the design defers it until a "
             "frame-to-named lift exists")
        {:rule :not-yet-supported})))
  (store [this] (:store this))
  (continuation [this] (:continuation this)))


;; =============================================================================
;; Module kernel (yin.vm.linker.md section 7.3)
;; =============================================================================
;; As the stack kernel: a positional closure lifts by the offset table row
;; holding its body pc and lowers by the receiving table's row.

(defn- binding-mismatch!
  [marker]
  (throw (ex-info "Closure marker of another binding discipline or format"
                  {:reason :binding-mismatch,
                   :binding (:yin.k/binding marker),
                   :format (:yin.k/format marker),
                   :expected-format format-tag})))


(extend-type DebruijnRegisterVM
  module/IModuleKernel
  (link-format [_] {:format format-tag, :contract vm/register-contract})
  (spawn-module
    [vm image {:keys [modules origin ancestry capability-secret]}]
    (create-vm image
               {:free-env (:free-env vm),
                :primitives (:primitives vm),
                :modules modules,
                :make-stream (:make-stream vm),
                :link-request (get (:resources vm)
                                   module/link-request-resource),
                :link-response (get (:resources vm)
                                    module/link-response-resource),
                :origin origin,
                :ancestry ancestry,
                :capability-secret capability-secret,
                :secret-source (:secret-source vm),
                :attach-stream (:attach-stream vm),
                :gc-threshold (:base (:gc vm)),
                :contract vm/register-contract}))
  (image-identity [_ image] (rcode/register-hash image))
  (image-holds? [_ image segment] (= segment (rcode/register-hash image)))
  (attach-module [vm image] (attach-image vm image vm/register-contract))
  (lift-closure [vm closure encode]
    (let [[ident rel] (or (image-pc vm (:body-pc closure))
                          (throw (ex-info "Closure body in no held image"
                                          {:yin.k/status :yin.k/non-portable,
                                           :yin.k/kind :unrooted-body})))]
      (cond-> {:yin.k/tag :yin.k/closure,
               :yin.k/binding :positional,
               :yin.k/format format-tag,
               :yin.k/segment ident,
               :yin.k/entry rel,
               :yin.k/arity (:arity closure),
               :yin.k/frames (mapv #(mapv encode %) (:frames closure))}
        (:store-of closure) (assoc :yin.k/store-of (:store-of closure)))))
  (lower-closure [vm marker decode]
    (when-not (and (= :positional (:yin.k/binding marker))
                   (= format-tag (:yin.k/format marker)))
      (binding-mismatch! marker))
    (let [pc (absolute-pc vm [(:yin.k/segment marker) (:yin.k/entry marker)])]
      (when (nil? pc)
        (throw (ex-info "Closure origin image is not attached"
                        {:reason :origin-not-attached,
                         :segment (:yin.k/segment marker)})))
      ;; the arity is that of a `:closure` of the attached code whose body
      ;; this is, never the wire's
      (when-not (some #(and (= :closure (nth % 0))
                            (= (:yin.k/arity marker) (nth % 2))
                            (= pc (nth % 3)))
                      (:instructions (:segment vm)))
        (engine/marker-mismatch! marker))
      (values/closure
        (:owner vm)
        (cond-> {:type :closure,
                 :arity (:yin.k/arity marker),
                 :body-pc pc,
                 :frames (mapv #(mapv decode %) (:yin.k/frames marker))}
          (:yin.k/store-of marker)
          (assoc :store-of (:yin.k/store-of marker))))))
  (gc-roots [vm]
    {:kernel [(:continuation vm)],
     :values [(:frames vm) (:registers vm) (:value vm)]})
  ;; A register payload (a wait, ready or parked entry, or a reified
  ;; continuation) names the code space as `:segment`; that is code, so
  ;; every other key is traced. Closures and return frames hold no code.
  (gc-children [_ x]
    (when (and (map? x) (= format-tag (:format x)))
      {:values (into [] (vals (dissoc x :segment)))})))
