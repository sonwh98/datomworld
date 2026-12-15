(ns yin.vm.debruijn.stack
  "B3 + B4 (docs/design/yin.vm.debruijn.stack.md, 'B3: de Bruijn VM kernel'
   and 'B4: effects and continuations'): the sibling stack VM that
   interprets RAW positional instruction vectors --
   `[:closure arity body-pc]`, `[:load-bound depth position]`,
   `[:load-free name]`, `[:const value]`, `[:call argc tail?]`, `[:return]`,
   `[:jump target]`, `[:branch-false target]`, `[:halt]`, `[:store-get key]`,
   `[:store-put key value]`, `[:gensym prefix]`, `[:stream-make buffer]`,
   `[:stream-put]`, `[:stream-cursor]`, `[:stream-next]`, `[:stream-close]`,
   `[:current-continuation]`, `[:park]`, `[:resume parked-id]`,
   `[:ffi-call op argc]`, `[:define name]` (Rule R's definition
   transition) -- whose shapes come from
   `yin.vm.debruijn-code/opcode-table` and section 2 of the design doc.

   B3 implemented the pure kernel: frames, closures, loads, calls, returns,
   branches, `:const`, and the store operations. B4 puts this machine on
   the shared scheduler seam `yin.vm.engine.md` states and section 4.1 of
   the design decides: the engine's bookkeeping keys replace `:status`;
   `run` is `engine/run-loop`; every blocking instruction parks a pure-data
   entry carrying this machine's register payload; one restore function,
   `stack-restore`, puts an entry back into the registers; and the FFI
   two-step lives in that restore, keyed on the entry keys `:request-sent`
   and `:call-id`, as the semantic VM places it.

   The register payload of every parked record, wait entry, and reified
   continuation is

       {:segment :pc :frames :stack :continuation :format :hash :image}

   plus `:store-of` while a linked module's closure runs (yin.vm.linker.md
   section 7.3): its module store is the active store, a return frame
   saves the caller's, and a halt clears it. `:format` is
   `:yin.debruijn.code`, `:hash` is the held code space's H
   (`yin.vm.debruijn-code/image-hash`), and `:image` is the identity of
   the offset-table row the payload's pc falls in. `attach-image` extends
   the code space and the table (yin.vm.linker.md section 7.3, r6), so a
   continuation is never interpreted by a VM or against an image other
   than one it holds: `stack-restore` refuses any entry whose model
   differs, or whose `:image` is no row of the table, with a qualified
   `:continuation-format` outcome. Cross-model transport is not a lift
   here and is deliberately unsupported (design section 4.1, item 4).

   Every program used in this namespace's own tests is a hand-built
   instruction vector, the same technique B1's standalone validator tests
   use; `yin.vm.semantic.derive/stack-image` produces images against this
   kernel from its own test namespace. This namespace requires
   `yin.vm.debruijn-code` for one thing only: computing H at load time.

   B3's one accumulator-free obligation carries into every B4 opcode: there
   is no `val` register, so every value-producing instruction conjes its
   result straight onto `:stack`, and a `:push` is a pc advance."
  (:refer-clojure :exclude [eval])
  (:require [dao.stream.apply :as apply2]
            [yin.vm :as vm]
            [yin.vm.debruijn-code :as dcode]
            [yin.vm.engine :as engine]
            [yin.vm.ffi :as ffi]
            [yin.vm.module :as module]
            [yin.vm.values :as values]))


;; =============================================================================
;; State
;; =============================================================================
;; The record carries the design's explicit VM state (:segment :pc :frames
;; :free-env :stack :continuation :store), the engine's bookkeeping keys
;; (:blocked? :halted? :wait-set :ready-queue :parked :id-counter :value
;; :make-stream -- `yin.vm.engine.md` section 1), and the fixed composition
;; values :primitives and :modules that `:load-free` resolves through in
;; the same `env -> store -> primitives -> module registry` order
;; `yin.vm.engine/resolve-var` implements for the named VM. :hash is the
;; held code space's H and :images its offset table, which only the
;; loaders and `attach-image` write; :bridge is the explicit host-side FFI
;; bridge state `yin.vm.ffi` attaches.

(defrecord DebruijnVM
  [segment      ; vector of instructions, pc-indexed; the whole program
   hash         ; H of `segment` (yin.vm.debruijn-code/image-hash)
   images       ; offset table: [[identity offset length] ...], base first
   pc           ; program counter into segment
   frames       ; positional frame stack, outermost first, innermost last
   free-env     ; initial free-name environment map, fixed for this instance
   stack        ; operand stack, a vector
   continuation ; vector of return frames (innermost last); see step-call
   store        ; heap map, keyed by whatever :store-get/:store-put use
   blocked?     ; engine: true while parked in the wait set
   halted?      ; engine: true when the active continuation has completed
   wait-set     ; engine: vector of pure-data entries waiting on a transport
   ready-queue  ; engine: vector of woken entries
   parked       ; engine: parked continuations map
   id-counter   ; engine: counter for gensym, stream, cursor and park ids
   value        ; engine: last computed value
   make-stream  ; host-supplied stream constructor, or nil
   bridge       ; explicit host-side FFI bridge state, or nil
   primitives   ; primitive registry, for :load-free
   modules      ; module registry, for :load-free and effect dispatch
   store-of     ; the running body's module store address, or nil
   resources    ; private engine resources: the link pair
   origin       ; this task's origin tag for link ids
   ancestry     ; the modules installing on this task's install chain
   gc])         ; {:since :base :threshold :pinned}: heap reclamation


(def format-tag
  "The model tag every register payload carries as `:format`."
  :yin.debruijn.code)


(defn- install-image
  "Install an admitted (or empty) `segment` as the one image, unchecked.
   The offset table restarts at the base row `[H 0 n]`."
  [vm segment]
  (let [h (dcode/image-hash segment)]
    (assoc vm
           :segment segment
           :hash h
           :images [[h 0 (count segment)]]
           :pc 0
           :frames []
           :stack []
           :continuation []
           :halted? (empty? segment)
           :blocked? false
           :value nil)))


(defn- admit!
  "Admit a non-empty `segment` under `contract`: the stamp, then
   `yin.vm.debruijn-code/image-defect`, Rule R included."
  [segment contract]
  (when (seq segment)
    (vm/check-contract! vm/stack-contract contract)
    (when-let [defect (dcode/image-defect segment)]
      (throw (ex-info (str "Invalid stack image: " (:rule defect))
                      defect)))))


(defn load-image
  "Load `segment` (a vector of instructions) into `vm` as its one image:
   H is recomputed, the registers are reset to pc 0 with empty frames,
   stack, and continuation, and the machine is running unless the segment
   is empty. The store, the parked map, the wait set, the ready queue,
   the id counter, and the composition values survive, exactly as they
   survive a `yin.vm.semantic/load-vector`. The offset table restarts at
   `[H 0 n]`, so a continuation parked under an earlier image names no row
   of it and `stack-restore` refuses it.

   `contract` is required and compared with `vm/stack-contract` first
   (`:contract-missing`, `:contract-mismatch`); the image must then pass
   `yin.vm.debruijn-code/image-defect`, Rule R included. An empty segment
   admits no code and needs neither."
  [vm segment contract]
  (admit! segment contract)
  (install-image vm segment))


(defn relocate
  "Shift every `:pc`-kind operand of `inst` by `offset`."
  [offset inst]
  (reduce (fn [inst [i [_ kind]]]
            (if (= :pc kind) (update inst (inc i) + offset) inst))
          inst
          (map-indexed vector (get dcode/opcode-table (nth inst 0)))))


(defn attach-image
  "Extend the code space of `vm` with `image`, non-destructively
   (yin.vm.linker.md section 7.3, act 3): `image` is admitted alone as
   `load-image` admits it, relocated by the held length, and appended to
   `:segment`; one `[identity offset length]` row, identity H of `image`,
   is appended to the offset table; `:hash` becomes H of the
   concatenation. `:pc`, `:stack`, `:frames`, `:continuation`, and every
   other register are unchanged: appending moves no instruction already
   held. An image whose identity is already a row is not attached twice,
   and an empty image, which adds no code, is not attached at all."
  [vm image contract]
  (admit! image contract)
  (let [ident (dcode/image-hash image)]
    (if (or (empty? image) (some #(= ident (nth % 0)) (:images vm)))
      vm
      (let [held (:segment vm)
            offset (count held)
            combined (into held (map #(relocate offset %)) image)]
        (assoc vm
               :segment combined
               :hash (dcode/image-hash combined)
               :images (conj (:images vm)
                             [ident offset (count image)]))))))


(defn row-at
  "The offset-table row whose range holds `pc`; a pc one past the end of
   the last row (the pc after a final instruction) falls in that row."
  [images pc]
  (let [n (count images)]
    (or (loop [i 0]
          (when (< i n)
            (let [row (nth images i)
                  off (nth row 1)
                  len (nth row 2)]
              (if (and (<= off pc) (< pc (+ off len)))
                row
                (recur (inc i))))))
        (let [[_ off len :as row] (peek images)]
          (when (and row (= pc (+ off len))) row)))))


;; =============================================================================
;; Layouts: the ordered image list a code space is built from (UCF v2, 4.1)
;; =============================================================================

(def max-layout-length
  "2^52-1: the largest length sum a layout may name."
  4503599627370495)


(defn unrelocate
  "The inverse of `relocate`: shift every `:pc`-kind operand of `inst`
   down by `offset`."
  [offset inst]
  (relocate (- offset) inst))


(defn layout
  "The ordered identities of `vm`'s offset table: its current layout."
  [vm]
  (mapv #(nth % 0) (:images vm)))


(defn compose
  "The code space `images`, the component images in layout order,
   build: `{:segment :hash :images}` where `:segment` is the relocated
   concatenation, `:images` the offset table derived by prefix sums, and
   `:hash` the concatenation's H.  A length sum beyond 2^52-1 refuses
   with `:layout-overflow`; nothing here validates an image."
  [images]
  (let [{:keys [segment rows]}
        (reduce (fn [{:keys [segment rows]} image]
                  (let [offset (count segment)
                        total (+ offset (count image))]
                    (when (> total max-layout-length)
                      (throw (ex-info "Layout length overflow"
                                      {:rule :layout-overflow})))
                    {:segment (into segment (map #(relocate offset %)) image)
                     :rows (conj rows [(dcode/image-hash image) offset
                                       (count image)])}))
                {:segment [] :rows []}
                images)]
    {:segment segment :hash (dcode/image-hash segment) :images rows}))


(defn layout-images
  "The component image of each row of the offset table `images` over
   `segment`, unrelocated, in table order; nil unless the table is
   contiguous from zero, covers the whole segment, and every slice
   rehashes to its row's identity."
  [segment images]
  (loop [rows (seq images), expected 0, out []]
    (if-let [[ident off len] (first rows)]
      (let [slice (when (and (= off expected) (<= (+ off len) (count segment)))
                    (mapv #(unrelocate off %) (subvec segment off (+ off len))))]
        (when (and slice (= ident (dcode/image-hash slice)))
          (recur (next rows) (+ off len) (conj out slice))))
      (when (= expected (count segment)) out))))


(defn rebuild
  "`vm` over the code space `images` (the component images in layout
   order) build, as `load-image` would admit them: each non-empty image
   is admitted alone under the stack contract; the registers are reset
   and the machine stays whatever the caller makes it.  The store, the
   parked map, the queues and the composition values survive."
  [vm images]
  (doseq [image images]
    (admit! image vm/stack-contract))
  (let [{:keys [segment hash images]} (compose images)]
    (assoc vm
           :segment segment
           :hash hash
           :images images
           :pc 0
           :frames []
           :stack []
           :continuation []
           :store-of nil)))


(def boundary-ops
  "The mnemonics whose successor may be a resume pc: `:call`,
   `:stream-put`, `:stream-next`, `:ffi-call`, `:current-continuation`
   and `:park`."
  #{:call :stream-put :stream-next :ffi-call :current-continuation :park})


(defn continuation-defect
  "The first defect of a native stack payload, or nil: the format, the
   code space (an unrelocated slice per row, each rehashing to its
   identity and image-valid, the concatenation rehashing to `:hash`),
   `:image` equal to the row of the resume pc in its own table, a resume
   pc strictly inside the captured code space whose site (the pc before)
   is one of `sites`, and every return frame resuming strictly inside
   after a non-tail `:call`, with stack bases nondecreasing and no
   deeper than the saved operand stack.  Pure data: nothing runs."
  [payload sites]
  (let [{:keys [segment images pc stack frames continuation]} payload
        n (count segment)
        defect (fn [rule & kvs] (apply hash-map :rule rule kvs))]
    (cond
      (not= format-tag (:format payload)) (defect :continuation-format)
      (not (and (vector? segment) (vector? images)))
      (defect :continuation-segment)

      :else
      (let [slices (layout-images segment images)]
        (cond
          (nil? slices) (defect :continuation-segment)
          (some (fn [slice]
                  (and (seq slice) (dcode/image-defect slice)))
                slices)
          (defect :continuation-segment)
          (not= (dcode/image-hash segment) (:hash payload))
          (defect :continuation-hash)
          (not (and (nat-int? pc) (< 0 pc n)))
          (defect :continuation-pc :pc pc)
          (not (contains? sites (nth (nth segment (dec pc)) 0)))
          (defect :continuation-site :pc pc)
          (not= (:image payload) (nth (row-at images pc) 0 nil))
          (defect :continuation-image)
          (not (and (vector? stack) (vector? frames)
                    (every? vector? frames) (vector? continuation)))
          (defect :continuation-shape)
          :else
          (let [r (reduce
                    (fn [base frame]
                      (let [rp (:return-pc frame)
                            b (:stack-base frame)
                            site (when (and (nat-int? rp) (< 0 rp n))
                                   (nth segment (dec rp)))]
                        (if (and (map? frame)
                                 (= :call (first site))
                                 (false? (nth site 2))
                                 (vector? (:frames frame))
                                 (every? vector? (:frames frame))
                                 (nat-int? b)
                                 (<= base b (count stack)))
                          b
                          (reduced (defect :return-frame :return-pc rp)))))
                    0
                    continuation)]
            (when (map? r) r)))))))


(defn image-pc
  "Lift an absolute `pc` of `vm` to `[identity rel-pc]` by its offset
   table, or nil when no row holds it."
  [vm pc]
  (when-let [[ident off] (row-at (:images vm) pc)]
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
                       (= row (row-at images (+ off rel-pc))))
              (+ off rel-pc)))
          images)))


(defn create-vm
  "Build a fresh `DebruijnVM` over `segment` (a vector of instructions).

   Options: `:free-env`, `:store`, `:primitives`, `:modules` (all default to
   `{}`, matching the named VM's empty defaults except that `:primitives`
   defaults to `{}` here whereas `yin.vm/empty-state` populates the full
   primitive table; callers pass `yin.vm/primitives` when they want the
   standard registry), `:make-stream` (the host's stream constructor; no
   for every v2 VM), `:call-in`/`:call-out`/`:call-out-cursor`/
   `:ffi-caller-id`/`:call-capacity` (the FFI pair,
   built by `yin.vm/empty-state` exactly as the semantic VM's is), and
   `:bridge` (host FFI handlers, attached by `yin.vm.ffi/attach`), and
   `:contract`, the segment's stamp, required when `segment` is non-empty
   (`load-image`). A `:free-env`, `:store`, or `:primitives` binding a
   reserved name is refused (Rule R). `:link-request`/`:link-response`
   (the link pair `require` lowers to), `:origin`, and `:ancestry` are
   `yin.vm/empty-state`'s.

   An empty segment starts halted with an empty program, as the semantic
   VM's `create-vm` does; `load-image` loads work into it.

   Always fresh: never resume or mutate a VM that has already run, per the
   design's D4 fixture restriction (the named VM's environment-leak defect
   is out of scope here and must not be reproduced by accident)."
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
     (-> (map->DebruijnVM
           {:segment [],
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
            :stack [],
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
;; Frame addressing
;; =============================================================================

(defn- frame-value
  "Section 4: frame 0 for `:load-bound` is the INNERMOST frame, read from
   the END of `:frames` -- the opposite of a naive front-of-vector reading,
   and deliberate per the design. `frames` is outermost-first, so depth `d`
   is `(count frames) - 1 - d`."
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
  "The positional equivalent of the named `bind-params`
   (`yin.vm.engine/bind-params`, which zips params with args and nil-fills):
   `(vec (take arity (concat args (repeat nil))))`. Missing arguments are
   nil-filled; extra arguments are dropped. Not `bind-params` itself, which
   is name-keyed -- this is positional."
  [arity args]
  (vec (take arity (concat args (repeat nil)))))


;; =============================================================================
;; The engine seam: register payload, restore, builders
;; =============================================================================

(defn- registers
  "The register payload of the continuation after the current instruction
   (design section 4.1, item 3): `pc'` is the advanced pc and `stack'` the
   operand stack with the instruction's operands popped. Frames and the
   return-frame continuation are the running ones. `:format` stamps the
   model and `:image` the offset-table row `pc'` falls in, the identity its
   positions are relative to and the one `stack-restore` checks; `:hash`
   is the concatenation's H at the time, informative only. Free
   environment, store, primitives, and modules are not registers and stay
   on the state."
  [vm pc' stack']
  (cond-> {:segment (:segment vm),
           :pc pc',
           :frames (:frames vm),
           :stack stack',
           :continuation (:continuation vm),
           :format format-tag,
           :hash (:hash vm),
           :image (nth (row-at (:images vm) pc') 0 nil)}
    (:store-of vm) (assoc :store-of (:store-of vm))))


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


(defn- return-transition
  "Deliver a result through the caller's frame, or halt when K is empty."
  [vm val]
  (if-let [frame (peek (:continuation vm))]
    (assoc vm
           :pc (:return-pc frame)
           :frames (:frames frame)
           :stack (conj (subvec (:stack vm) 0 (:stack-base frame)) val)
           :continuation (pop (:continuation vm))
           :store-of (:store-of frame))
    (assoc vm :halted? true :stack [val] :value val :store-of nil)))


(defn- editable-vec?
  [v]
  #?(:cljd (satisfies? cljd.core/IEditableCollection v)
     :cljs (or (instance? PersistentVector v)
               (satisfies? IEditableCollection v))
     :clj (instance? clojure.lang.IEditableCollection v)))


(defn- editable-transient
  [v]
  (if (editable-vec? v)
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


(defn- hot-truncate!
  [s n]
  (if (= n (count s)) s (recur (hot-pop! s) n)))


(defn stack-restore
  "This machine's one restore function, `base entry val -> state`
   (`yin.vm.engine.md` section 2.1; design section 4.1, item 4). `base` is
   the state after the engine has done its part; `entry` is the wait, ready,
   or parked record; `val` is the value the parked instruction receives.

   It first refuses with a qualified `:continuation-format` outcome unless
   the entry's `:format` is `:yin.debruijn.code` and its `:image` is a row
   of the offset table (yin.vm.linker.md section 7.3, r6): a continuation
   from the named VM, from the register kernel, or from an image this
   kernel does not hold is never interpreted here. `:hash` is never a
   restore key: it changes at every `attach-image`, while the table only
   grows, so an entry parked before an attach still names its row.

   Then the FFI two-step, on the entry keys the `yin.vm.ffi` convention
   owns, in the semantic VM's placement:

   - A `:request-sent` entry is a writer whose retained request has now been
     appended. It must not resume: its registers are re-parked as the
     call-out reader (`ffi/response-wait-entry`) and the machine stays
     blocked.
   - A `:call-id` entry is a response reader. The woken value is a response
     envelope, so `ffi/call-result` unwraps it and checks correlation, and
     the parked call leaves `:parked` rather than accumulating.

   A `:return-result` entry delivers through the return transition (producing
   an `IEditableCollection` vector rather than a `SubVec`). Otherwise the
   registers are written from the entry and `val` is conjed onto the restored
   `:stack` -- the B3 obligation that every value-producing opcode lands on
   the stack, since there is no accumulator. `:segment` is never written from
   the entry: the code space is kernel state, and since appending moves
   nothing, the entry's absolute pcs and stack bases still name what they
   named."
  [base entry val]
  (when-not (and (= format-tag (:format entry))
                 (some #(= (:image entry) (nth % 0)) (:images base)))
    (refuse-continuation! base entry))
  (if (:request-sent entry)
    (-> base
        (update :wait-set (fnil conj [])
                (ffi/response-wait-entry entry (:call-id entry)))
        (assoc :value :yin/blocked
               :blocked? true
               :halted? false))
    (let [call-id (:call-id entry)
          base (if call-id (update base :parked dissoc call-id) base)
          val (if call-id (ffi/call-result val call-id) val)
          entry-stack (:stack entry)]
      (if (= :return-result (:resume-mode entry))
        (let [ck (:continuation entry)]
          (if (seq ck)
            (let [frame (peek ck)
                  s' (conj! (hot-truncate! (editable-transient entry-stack)
                                           (:stack-base frame))
                            val)]
              (assoc base
                     :pc (:return-pc frame)
                     :frames (:frames frame)
                     :continuation (pop ck)
                     :stack (persistent! s')
                     :store-of (:store-of frame)
                     :value val
                     :halted? false))
            (assoc base
                   :pc (:pc entry)
                   :frames (:frames entry)
                   :continuation ck
                   :stack [val]
                   :store-of nil
                   :value val
                   :halted? true)))
        (let [pstack (if (editable-vec? entry-stack)
                       (conj entry-stack val)
                       (persistent!
                         (conj! (reduce conj! (transient []) entry-stack) val)))]
          (assoc base
                 :pc (:pc entry)
                 :frames (:frames entry)
                 :continuation (:continuation entry)
                 :stack pstack
                 :store-of (:store-of entry)
                 :value val
                 :halted? false))))))


(defn- park-entry-fns
  "Wait-entry builders for an instruction whose effect may block (design
   section 4.1, item 5): each closes over the post-instruction registers
   and returns them merged with `:reason` and the resource ids from the
   handler's result. Nothing else is attached: no handle, no closure, no
   restore function."
  [vm pc' stack']
  (let [site (nth (:segment vm) (:pc vm))
        regs (cond-> (registers vm pc' stack')
               (and (= :call (first site)) (true? (nth site 2)))
               (assoc :resume-mode :return-result))]
    {:stream/put (fn [_state _effect result]
                   (assoc regs
                          :reason :put
                          :stream-id (:stream-id result))),
     :stream/next (fn [_state _effect result]
                    (assoc regs
                           :reason :next
                           :cursor-ref (:cursor-ref result)
                           :stream-id (:stream-id result))),
     :module/require (fn [_state _effect _result] regs)}))


(defn- run-effect
  "Dispatch one effect through the engine from the instruction at `(:pc vm)`
   with `stack'` its operand stack after popping the instruction's operands.
   On a value the machine continues at pc+1 with the value on the stack; on
   a park the engine has already placed the pure-data entry in the wait set
   and marked the machine blocked, and the registers mirror that entry."
  [vm effect stack']
  (let [pc' (inc (:pc vm))
        {:keys [state value blocked?]}
        (engine/handle-effect vm
                              effect
                              {:park-entry-fns (park-entry-fns vm pc' stack')})]
    (if blocked?
      (assoc state :pc pc' :stack stack')
      (assoc state :pc pc' :stack (conj stack' value)))))


(defn- ffi-call
  "`[:ffi-call op argc]`: park-and-call over the FFI pair (the two-step of
   `yin.vm.engine.md` section 4). The continuation after the call is parked,
   its id is the call's correlation id, and the request is appended to the
   call-in stream. An `ok` append waits on the call-out cursor for the
   correlated response; a `full` append waits as a writer retrying the
   identical request, and `stack-restore` turns that writer into the
   response reader when it wakes."
  [vm op argc]
  (let [{:keys [pc stack resources]} vm
        total (count stack)
        args (subvec stack (- total argc))
        stack' (subvec stack 0 (- total argc))
        ;; The pair is checked before parking: an error raised after
        ;; park-continuation would strand a continuation in :parked and
        ;; consume an id counter.
        {:keys [call-in]} (ffi/require-call-pair! resources op)
        regs (registers vm (inc pc) stack')
        call-id (ffi/call-id vm (engine/park-id vm))
        ;; the request carries `args` out of the VM's view
        parked (engine/park-continuation (assoc (engine/pin-refs vm args)
                                                :pc (inc pc)
                                                :stack stack')
                                         regs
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
      :dao.stream/ok (blocked (ffi/response-wait-entry regs call-id))
      :dao.stream/full (blocked (assoc regs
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
;; The step function
;; =============================================================================

(defn- step1
  "Execute exactly one instruction and return the resulting VM. Assumes the
   VM's continuation is active; callers (`step`, `run`) check that first."
  [vm]
  (let [{:keys [segment pc frames free-env stack continuation
                primitives modules store-of]}
        vm
        inst (nth segment pc)
        op (nth inst 0)]
    (case op
      :const
      (assoc vm :pc (inc pc) :stack (conj stack (nth inst 1)))

      :load-bound
      (let [depth (nth inst 1), position (nth inst 2)]
        (assoc vm
               :pc (inc pc)
               :stack (conj stack (frame-value frames depth position))))

      :load-free
      (let [name (nth inst 1)
            value (engine/resolve-var free-env
                                      (engine/active-store vm store-of)
                                      primitives modules name)]
        (assoc vm :pc (inc pc) :stack (conj stack value)))

      ;; This positional dimension has no `:macro?` flag on `:closure` (it
      ;; is named-datom-only, section 4): the instruction carries only
      ;; arity and a body pc, so there is nothing here to ignore.
      :closure
      (let [arity (nth inst 1), body-pc (nth inst 2)]
        (assoc vm
               :pc (inc pc)
               :stack (conj stack
                            (values/closure
                              (:owner vm)
                              (cond-> {:type :closure, :arity arity,
                                       :body-pc body-pc, :frames frames}
                                store-of (assoc :store-of store-of))))))

      ;; Every value-producing opcode puts its result directly onto :stack.
      ;; The retained :push instruction therefore only advances pc: its value
      ;; is already present, with no separate accumulator to copy from.
      :push
      (assoc vm :pc (inc pc))

      :call
      (let [argc (nth inst 1), tail? (nth inst 2)
            total (count stack)
            f-pos (- total argc 1)
            f (nth stack f-pos)
            args (subvec stack (inc f-pos) total)
            stack' (subvec stack 0 f-pos)]
        (case (engine/operator-kind vm f)
          :closure
          (let [c (values/payload f)
                locals (bind-positional (:arity c) args)
                body-frames (conj (:frames c) locals)
                continuation' (if tail?
                                continuation
                                (conj continuation
                                      (cond-> {:return-pc (inc pc),
                                               :frames frames,
                                               :stack-base (count stack')}
                                        store-of (assoc :store-of store-of))))]
            (assoc vm
                   :pc (:body-pc c)
                   :frames body-frames
                   :stack stack'
                   :continuation continuation'
                   :store-of (:store-of c)))

          ;; A primitive host function, resolved by :load-free. The same
          ;; path the named engine's `apply-call` uses for a `fn?` callee:
          ;; a plain result lands on the stack; an effect descriptor (a
          ;; `require`, a `stream` module call) is dispatched
          ;; through the engine and may park with the continuation after
          ;; the call site.
          :host-fn
          (let [result (apply f args)]
            (if (module/effect? result)
              (run-effect (engine/check-callee-effect! vm f result [:stack pc])
                          result
                          stack')
              (assoc vm :pc (inc pc) :stack (conj stack' result))))

          ;; A captured continuation: abortive, so the call site's stack,
          ;; frames and return frames are dropped and the captured
          ;; registers are restored with the argument on the stack, as a
          ;; resume would deliver it. The store is not a register.
          :continuation
          (stack-restore vm
                         (values/payload f)
                         (engine/continuation-argument args))))

      :return
      (return-transition vm (peek stack))

      :jump
      (assoc vm :pc (nth inst 1))

      :branch-false
      (let [val (peek stack), stack' (pop stack)]
        (if val
          (assoc vm :pc (inc pc) :stack stack')
          (assoc vm :pc (nth inst 1) :stack stack')))

      :halt
      (assoc vm :halted? true, :value (peek stack), :store-of nil)

      ;; A module closure's store instructions route to its module store,
      ;; with no ambient fallback (yin.vm.linker.md section 7.3, r7).
      :store-get
      (let [key (nth inst 1)]
        (assoc vm
               :pc (inc pc)
               :stack (conj stack (get (engine/active-store vm store-of)
                                       key))))

      :store-put
      (let [key (nth inst 1), value (nth inst 2)]
        (assoc (engine/put-active vm store-of key value)
               :pc (inc pc)
               :stack (conj stack value)))

      ;; :define -- the definition transition: pop the value, write it
      ;; under the literal name, and leave it as the expression's value.
      ;; The operator is never resolved (Rule R).
      :define
      (let [value (peek stack)]
        (assoc (engine/put-active vm store-of (nth inst 1) value)
               :pc (inc pc)
               :stack (conj (pop stack) value)))

      ;; :gensym -- a fresh id; the engine's counter advances
      :gensym
      (let [[id vm'] (engine/gensym vm (nth inst 1))]
        (assoc vm' :pc (inc pc) :stack (conj stack id)))

      ;; :stream-make -- the composition's :make-stream, through the engine
      :stream-make
      (run-effect vm
                  (module/make-effect :stream/make {:capacity (or (nth inst 1) vm/default-stream-capacity)})
                  stack)

      ;; :stream-put -- the value on top, its target stream ref beneath
      ;; (`lower-stack` emits target, push, value, stream-put)
      :stream-put
      (let [val (peek stack), stack' (pop stack), target (peek stack')]
        (run-effect vm
                    (module/make-effect :stream/put {:stream target, :val val})
                    (pop stack')))

      ;; :stream-cursor -- the source stream ref on top
      :stream-cursor
      (run-effect vm (module/make-effect :stream/cursor {:stream (peek stack)}) (pop stack))

      ;; :stream-next -- the cursor ref on top; may park as a reader
      :stream-next
      (run-effect vm (module/make-effect :stream/next {:cursor (peek stack)}) (pop stack))

      ;; :stream-close -- the source stream ref on top; yields nil
      :stream-close
      (run-effect vm (module/make-effect :stream/close {:stream (peek stack)}) (pop stack))

      ;; :current-continuation -- the continuation after this instruction,
      ;; as a value: the register payload under the shared tag the B0
      ;; normalizer compares by type
      :current-continuation
      (assoc vm
             :pc (inc pc)
             :stack (conj stack
                          (values/continuation
                            (:owner vm)
                            (merge {:type :reified-continuation}
                                   (registers vm (inc pc) stack)))))

      ;; :park -- the engine records the payload under a fresh parked id,
      ;; writes the record into :value, and halts the machine
      :park
      (engine/park-continuation (assoc vm :pc (inc pc))
                                (registers vm (inc pc) stack))

      ;; :resume -- the value on top is delivered to the parked
      ;; continuation named by the operand, through this machine's restore
      :resume
      (let [val (peek stack)]
        (engine/resume-continuation (assoc vm :stack (pop stack))
                                    (nth inst 1)
                                    val
                                    stack-restore))

      :ffi-call
      (ffi-call vm (nth inst 1) (nth inst 2))

      (throw (ex-info (str "Unknown opcode in segment: " op)
                      {:rule :unknown-opcode, :op op, :pc pc})))))


;; =============================================================================
;; Scheduling
;; =============================================================================

;; Internal non-escaping step carrier returned only by cold/boundary opcode
;; helpers so `run-active-continuation` stays small enough for HotSpot C2 JIT
;; (`< 8000` bytecodes) while hot compute/call/return arms `recur` directly
;; with zero carrier allocation.
(deftype StackStep
  [state pc frames s k store value])


(defn- hot-top
  [v]
  (let [n (count v)]
    (when (pos? n) (nth v (dec n)))))


(defn- collect-stack-args
  [s base argc]
  (case argc
    0 []
    1 [(nth s base)]
    2 [(nth s base) (nth s (+ base 1))]
    3 [(nth s base) (nth s (+ base 1)) (nth s (+ base 2))]
    4 [(nth s base)
       (nth s (+ base 1))
       (nth s (+ base 2))
       (nth s (+ base 3))]
    (loop [i 0, acc (transient [])]
      (if (< i argc)
        (recur (inc i) (conj! acc (nth s (+ base i))))
        (persistent! acc)))))


(defn- bind-stack-locals
  [s arg-base argc arity]
  (case arity
    0 []
    1 [(if (pos? argc) (nth s arg-base) nil)]
    2 [(if (pos? argc) (nth s arg-base) nil)
       (if (< 1 argc) (nth s (+ arg-base 1)) nil)]
    3 [(if (pos? argc) (nth s arg-base) nil)
       (if (< 1 argc) (nth s (+ arg-base 1)) nil)
       (if (< 2 argc) (nth s (+ arg-base 2)) nil)]
    4 [(if (pos? argc) (nth s arg-base) nil)
       (if (< 1 argc) (nth s (+ arg-base 1)) nil)
       (if (< 2 argc) (nth s (+ arg-base 2)) nil)
       (if (< 3 argc) (nth s (+ arg-base 3)) nil)]
    (loop [i 0, r (transient [])]
      (if (< i arity)
        (recur (inc i)
               (conj! r (if (< i argc) (nth s (+ arg-base i)) nil)))
        (persistent! r)))))


(defn- make-stack-closure
  [state inst frames store-of]
  (values/closure
    (:owner state)
    (cond-> {:type :closure,
             :arity (nth inst 1),
             :body-pc (nth inst 2),
             :frames frames}
      store-of (assoc :store-of store-of))))


(defn- push-stack-frame!
  [k pc frames f-pos store-of]
  (conj! k (cond-> {:return-pc (inc pc),
                    :frames frames,
                    :stack-base f-pos}
             store-of (assoc :store-of store-of))))


(defn- invoke-stack-host-fn
  [f s arg-base argc]
  (case argc
    0 (f)
    1 (f (nth s arg-base))
    2 (f (nth s arg-base) (nth s (+ arg-base 1)))
    3 (f (nth s arg-base)
         (nth s (+ arg-base 1))
         (nth s (+ arg-base 2)))
    4 (f (nth s arg-base)
         (nth s (+ arg-base 1))
         (nth s (+ arg-base 2))
         (nth s (+ arg-base 3)))
    (apply f (collect-stack-args s arg-base argc))))


(defn- hot-snapshot
  [base pc frames stack continuation store-of value]
  (assoc base
         :pc pc
         :frames frames
         :stack (persistent! stack)
         :continuation (persistent! continuation)
         :store-of store-of
         :value value))


(defn- halt-stack-return
  [state pc frames ret-val]
  (assoc state
         :pc pc
         :frames frames
         :stack [ret-val]
         :continuation []
         :store-of nil
         :value ret-val
         :halted? true))


(defn- hot-registers
  [state pc' frames ps pk store-of]
  (cond-> {:segment (:segment state),
           :pc pc',
           :frames frames,
           :stack ps,
           :continuation pk,
           :format format-tag,
           :hash (:hash state),
           :image (nth (row-at (:images state) pc') 0 nil)}
    store-of (assoc :store-of store-of)))


(defn- hot-run-effect
  [state pc frames s' k store-of effect tail-call?]
  (let [pc' (inc pc)
        parked-vecs (volatile! nil)
        freeze-regs!
        (fn []
          (let [[ps pk] (or @parked-vecs
                            (let [pair [(persistent! s') (persistent! k)]]
                              (vreset! parked-vecs pair)
                              pair))]
            (cond-> (hot-registers state pc' frames ps pk store-of)
              tail-call? (assoc :resume-mode :return-result))))
        lazy-builders
        {:stream/put (fn [_state _eff res]
                       (assoc (freeze-regs!)
                              :reason :put
                              :stream-id (:stream-id res))),
         :stream/next (fn [_state _eff res]
                        (assoc (freeze-regs!)
                               :reason :next
                               :cursor-ref (:cursor-ref res)
                               :stream-id (:stream-id res))),
         :module/require (fn [_state _eff _res]
                           (freeze-regs!))}
        s0 (if (= store-of (:store-of state))
             state
             (assoc state :store-of store-of))
        {:keys [state value blocked?]}
        (engine/handle-effect s0 effect {:park-entry-fns lazy-builders})]
    (if blocked?
      (let [[ps pk] (or @parked-vecs [(persistent! s') (persistent! k)])]
        {:blocked (assoc state
                         :pc pc'
                         :frames frames
                         :stack ps
                         :continuation pk
                         :store-of store-of)})
      (if-some [[ps pk] @parked-vecs]
        {:state state,
         :value value,
         :s (conj! (transient ps) value),
         :k (transient pk)}
        {:state state,
         :value value,
         :s (conj! s' value),
         :k k}))))


(defn- step-stack-call-effect
  [state pc frames s' k store-of value f result tail?]
  (if (engine/allocation-collects? state result)
    (let [ready (hot-snapshot state pc frames s' k store-of value)
          next-state (run-effect
                       (engine/check-callee-effect! ready f result [:stack pc])
                       result
                       (:stack ready))]
      (if (engine/active-continuation? next-state)
        (StackStep. next-state
                    (:pc next-state)
                    (:frames next-state)
                    (editable-transient (:stack next-state))
                    (editable-transient (:continuation next-state))
                    (:store-of next-state)
                    (:value next-state))
        next-state))
    (let [s0 (if (= store-of (:store-of state))
               state
               (assoc state :store-of store-of))
          checked (engine/check-callee-effect! s0 f result [:stack pc])
          eff-res (hot-run-effect
                    checked pc frames s' k store-of result (true? tail?))]
      (if-let [blocked (:blocked eff-res)]
        blocked
        (StackStep. (:state eff-res)
                    (inc pc)
                    frames
                    (:s eff-res)
                    (:k eff-res)
                    store-of
                    (:value eff-res))))))


(defn- step-stack-call-continuation
  [state pc frames s k store-of value f arg-base argc]
  (when-not (= 1 argc)
    (throw (ex-info "Continuation expects exactly one argument"
                    {:reason :continuation-arity, :argc argc})))
  (let [arg (nth s arg-base)
        entry (values/payload f)]
    (when-not (and (= format-tag (:format entry))
                   (some #(= (:image entry) (nth % 0)) (:images state)))
      (refuse-continuation! state entry))
    (if (:request-sent entry)
      (-> (hot-snapshot state pc frames s k store-of value)
          (update :wait-set (fnil conj [])
                  (ffi/response-wait-entry entry (:call-id entry)))
          (assoc :value :yin/blocked
                 :blocked? true
                 :halted? false))
      (let [call-id (:call-id entry)
            state' (if call-id (update state :parked dissoc call-id) state)
            val (if call-id (ffi/call-result arg call-id) arg)]
        (if (= :return-result (:resume-mode entry))
          (let [ck (:continuation entry)]
            (if (seq ck)
              (let [frame (peek ck)]
                (StackStep. state'
                            (:return-pc frame)
                            (:frames frame)
                            (conj! (hot-truncate!
                                     (editable-transient (:stack entry))
                                     (:stack-base frame))
                                   val)
                            (hot-pop! (editable-transient ck))
                            (:store-of frame)
                            val))
              (assoc state'
                     :pc (:pc entry)
                     :frames (:frames entry)
                     :continuation ck
                     :stack [val]
                     :store-of nil
                     :value val
                     :halted? true)))
          (StackStep. state'
                      (:pc entry)
                      (:frames entry)
                      (conj! (editable-transient (:stack entry)) val)
                      (editable-transient (:continuation entry))
                      (:store-of entry)
                      val))))))


(defn- hot-ffi-call
  [state pc frames s k store-of value op argc]
  (let [total (count s)
        base (- total argc)
        args (collect-stack-args s base argc)
        {:keys [call-in]} (ffi/require-call-pair! (:resources state) op)
        ps (persistent! (hot-truncate! s base))
        pk (persistent! k)
        pc' (inc pc)
        regs (hot-registers state pc' frames ps pk store-of)
        vm1 (assoc state
                   :pc pc'
                   :frames frames
                   :stack ps
                   :continuation pk
                   :store-of store-of
                   :value value)
        call-id (ffi/call-id vm1 (engine/park-id vm1))
        parked (engine/park-continuation (engine/pin-refs vm1 args)
                                         regs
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
      :dao.stream/ok (blocked (ffi/response-wait-entry regs call-id))
      :dao.stream/full (blocked (assoc regs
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


(defn- step-stack-stream-op
  [op inst state pc frames s k store-of]
  (case op
    :stream-make
    (let [cap (or (nth inst 1) vm/default-stream-capacity)
          {:keys [state value]}
          (engine/handle-effect
            state
            (module/make-effect :stream/make {:capacity cap})
            nil)]
      (StackStep. state (inc pc) frames (conj! s value) k store-of value))

    :stream-put
    (let [val (hot-top s)
          s1 (hot-pop! s)
          target (hot-top s1)
          s' (hot-pop! s1)
          eff (module/make-effect :stream/put {:stream target, :val val})
          eff-res (hot-run-effect state pc frames s' k store-of eff false)]
      (if-let [blocked (:blocked eff-res)]
        blocked
        (StackStep. (:state eff-res) (inc pc) frames
                    (:s eff-res) (:k eff-res) store-of (:value eff-res))))

    :stream-cursor
    (let [sr (hot-top s)
          s' (hot-pop! s)
          {:keys [state value]}
          (engine/handle-effect
            state
            (module/make-effect :stream/cursor {:stream sr})
            nil)]
      (StackStep. state (inc pc) frames (conj! s' value) k store-of value))

    :stream-next
    (let [cr (hot-top s)
          s' (hot-pop! s)
          eff (module/make-effect :stream/next {:cursor cr})
          eff-res (hot-run-effect state pc frames s' k store-of eff false)]
      (if-let [blocked (:blocked eff-res)]
        blocked
        (StackStep. (:state eff-res) (inc pc) frames
                    (:s eff-res) (:k eff-res) store-of (:value eff-res))))

    :stream-close
    (let [sr (hot-top s)
          s' (hot-pop! s)
          {:keys [state value]}
          (engine/handle-effect
            state
            (module/make-effect :stream/close {:stream sr})
            nil)]
      (StackStep. state (inc pc) frames (conj! s' value) k store-of value))))


(defn- step-stack-control-op
  [op inst state pc frames s k store-of value]
  (case op
    :halt
    (let [res (hot-top s)]
      (assoc (hot-snapshot state pc frames s k nil res) :halted? true))

    :current-continuation
    (let [s-empty? (zero? (count s))
          k-empty? (zero? (count k))
          ps (if s-empty? [] (persistent! s))
          pk (if k-empty? [] (persistent! k))
          pc' (inc pc)
          reified (values/continuation
                    (:owner state)
                    (assoc (hot-registers state pc' frames ps pk store-of)
                           :type :reified-continuation))
          s' (conj! (if s-empty? s (transient ps)) reified)
          k' (if k-empty? k (transient pk))]
      (StackStep. state pc' frames s' k' store-of value))

    :park
    (let [pc' (inc pc)
          ps (persistent! s)
          pk (persistent! k)
          payload (hot-registers state pc' frames ps pk store-of)]
      (engine/park-continuation
        (assoc state
               :pc pc'
               :frames frames
               :stack ps
               :continuation pk
               :store-of store-of
               :value value)
        payload))

    :resume
    (let [val (hot-top s)
          s' (hot-pop! s)
          ready (hot-snapshot state pc frames s' k store-of value)
          next-state (engine/resume-continuation
                       ready (nth inst 1) val stack-restore)]
      (if (engine/active-continuation? next-state)
        (StackStep. next-state
                    (:pc next-state)
                    (:frames next-state)
                    (editable-transient (:stack next-state))
                    (editable-transient (:continuation next-state))
                    (:store-of next-state)
                    (:value next-state))
        next-state))

    :ffi-call
    (hot-ffi-call state pc frames s k store-of value
                  (nth inst 1) (nth inst 2))

    (throw (ex-info (str "Unknown opcode in segment: " op)
                    {:rule :unknown-opcode, :op op, :pc pc}))))


(defn- step-stack-boundary
  [op inst state pc frames s k store-of value]
  (case op
    (:stream-make :stream-put :stream-cursor :stream-next :stream-close)
    (step-stack-stream-op op inst state pc frames s k store-of)
    (step-stack-control-op op inst state pc frames s k store-of value)))


(defn- run-active-continuation
  [vm fuel]
  ;; Stale-field contract: while an activation runs in this loop, `:pc`,
  ;; `:frames`, `:stack`, `:continuation`, `:store-of`, and `:value` live in
  ;; loop locals (with `s` and `k` as owner-local transients), so those keys
  ;; on `state` are stale until `hot-snapshot` or a boundary exit writes them
  ;; back. Any engine operation that traces `module/gc-roots` (guarded by the
  ;; shared `engine/allocation-collects?` predicate) or inspects full VM
  ;; registers must materialize `state` via `hot-snapshot` first; non-parking
  ;; `engine/handle-effect` paths touch only `:store`, `:module-stores`,
  ;; `:resources`, `:heap`, `:gc`, `:id-counter`, and `:yin.k/*`.
  (let [segment (:segment vm)]
    (loop [state vm
           pc (:pc vm)
           frames (:frames vm)
           s (editable-transient (:stack vm))
           k (editable-transient (:continuation vm))
           store-of (:store-of vm)
           value (:value vm)
           fuel fuel]
      (if (and fuel (zero? fuel))
        (hot-snapshot state pc frames s k store-of value)
        (let [inst (nth segment pc)
              op (nth inst 0)
              remaining (when fuel (dec fuel))]
          (case op
            :const
            (recur state (inc pc) frames (conj! s (nth inst 1))
                   k store-of value remaining)

            :load-bound
            (recur state (inc pc) frames
                   (conj! s (frame-value frames (nth inst 1) (nth inst 2)))
                   k store-of value remaining)

            :load-free
            (recur state (inc pc) frames
                   (conj! s (engine/resolve-var
                              (:free-env state)
                              (engine/active-store state store-of)
                              (:primitives state) (:modules state) (nth inst 1)))
                   k store-of value remaining)

            :closure
            (recur state (inc pc) frames
                   (conj! s (make-stack-closure state inst frames store-of))
                   k store-of value remaining)

            :push
            (recur state (inc pc) frames s k store-of value remaining)

            :call
            (let [argc (nth inst 1)
                  tail? (nth inst 2)
                  total (count s)
                  f-pos (- total argc 1)
                  f (nth s f-pos)
                  arg-base (inc f-pos)]
              (case (engine/operator-kind state f)
                :closure
                (let [c (values/payload f)
                      locals (bind-stack-locals s arg-base argc (:arity c))
                      k' (if tail?
                           k
                           (push-stack-frame! k pc frames f-pos store-of))]
                  (recur state (:body-pc c) (conj (:frames c) locals)
                         (hot-truncate! s f-pos) k' (:store-of c) value remaining))

                :host-fn
                (let [result (invoke-stack-host-fn f s arg-base argc)
                      s' (hot-truncate! s f-pos)]
                  (if (module/effect? result)
                    (let [res (step-stack-call-effect
                                state pc frames s' k store-of value f result tail?)]
                      (if (instance? StackStep res)
                        (let [^StackStep step res]
                          (recur (.-state step) (.-pc step) (.-frames step)
                                 (.-s step) (.-k step) (.-store step)
                                 (.-value step) remaining))
                        res))
                    (recur state (inc pc) frames (conj! s' result)
                           k store-of value remaining)))

                :continuation
                (let [res (step-stack-call-continuation
                            state pc frames s k store-of value f arg-base argc)]
                  (if (instance? StackStep res)
                    (let [^StackStep step res]
                      (recur (.-state step) (.-pc step) (.-frames step)
                             (.-s step) (.-k step) (.-store step)
                             (.-value step) remaining))
                    res))))

            :return
            (let [ret-val (hot-top s)]
              (if-let [frame (hot-top k)]
                (recur state (:return-pc frame) (:frames frame)
                       (conj! (hot-truncate! s (:stack-base frame)) ret-val)
                       (hot-pop! k) (:store-of frame) value remaining)
                (halt-stack-return state pc frames ret-val)))

            :jump
            (recur state (nth inst 1) frames s k store-of value remaining)

            :branch-false
            (let [val (hot-top s)]
              (recur state (if val (inc pc) (nth inst 1)) frames
                     (hot-pop! s) k store-of value remaining))

            :store-get
            (recur state (inc pc) frames
                   (conj! s (get (engine/active-store state store-of) (nth inst 1)))
                   k store-of value remaining)

            :store-put
            (let [v (nth inst 2)
                  next-state (engine/put-active state store-of (nth inst 1) v)]
              (recur next-state (inc pc) frames (conj! s v)
                     k store-of value remaining))

            :define
            (let [v (hot-top s)
                  next-state (engine/put-active state store-of (nth inst 1) v)
                  s' (conj! (hot-pop! s) v)]
              (recur next-state (inc pc) frames s' k store-of value remaining))

            :gensym
            (let [[id next-state] (engine/gensym state (nth inst 1))]
              (recur next-state (inc pc) frames (conj! s id)
                     k store-of value remaining))

            (let [res (step-stack-boundary
                        op inst state pc frames s k store-of value)]
              (if (instance? StackStep res)
                (let [^StackStep step res]
                  (recur (.-state step) (.-pc step) (.-frames step)
                         (.-s step) (.-k step) (.-store step)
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
    (let [vm' (engine/scheduler-round vm stack-restore)]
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
                   #(engine/resume-from-run-queue % stack-restore)))


;; =============================================================================
;; IVM / IVMState
;; =============================================================================
;; No new protocol methods (section 4, point 7). `environment` is not
;; implemented at all (point 8): the design defers it until a
;; frame-to-named lift exists, and returning the raw positional frame
;; vector from it would be wrong once the method does exist.

(extend-type DebruijnVM
  vm/IVM
  (step [this]
    (cond (engine/active-continuation? this) (step1 this)
          ;; Between continuations: one scheduler round, as the semantic
          ;; VM's `step` runs when it has no control left.
          (or (:blocked? this) (seq (:ready-queue this)))
          (engine/scheduler-round this stack-restore)
          :else this))
  (run [this] (ffi/maybe-run this run-scheduler))
  (eval [_ ast]
    (throw (ex-info
             "The de Bruijn kernel executes raw instruction vectors, not AST: lower and adapt it first (yin.vm.semantic.derive/stack-image over the projected semantic vector), then load and run the resulting image"
             {:ast ast})))
  (reset [this]
    (assoc this
           :pc 0, :frames [], :stack [], :continuation []
           :halted? (empty? (:segment this)), :blocked? false, :value nil))
  (halted? [this] (engine/halted-with-empty-queue? this))
  (blocked? [this] (engine/vm-blocked? this))
  (value [this] (engine/vm-value this))

  vm/IVMState
  (control [this] {:pc (:pc this)})
  (environment [_this]
    (throw (ex-info
             "environment is not implemented: the design defers it until a frame-to-named lift exists"
             {:rule :not-yet-supported})))
  (store [this] (:store this))
  (continuation [this] (:continuation this)))


;; =============================================================================
;; Module kernel (yin.vm.linker.md section 7.3)
;; =============================================================================
;; A positional closure lifts by the offset table: the row holding its body
;; pc gives the origin identity and the image-relative entry, and its frames
;; encode value by value, outermost first. It lowers by the receiving
;; table's row for that identity, which act 3 attached.

(defn- binding-mismatch!
  [marker]
  (throw (ex-info "Closure marker of another binding discipline or format"
                  {:reason :binding-mismatch,
                   :binding (:yin.k/binding marker),
                   :format (:yin.k/format marker),
                   :expected-format format-tag})))


(extend-type DebruijnVM
  module/IModuleKernel
  (link-format [_] {:format format-tag, :contract vm/stack-contract})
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
                :contract vm/stack-contract}))
  (image-identity [_ image] (dcode/image-hash image))
  (image-holds? [_ image segment] (= segment (dcode/image-hash image)))
  (attach-module [vm image] (attach-image vm image vm/stack-contract))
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
      (when-not (some #(= [:closure (:yin.k/arity marker) pc] %)
                      (:segment vm))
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
     :values [(:frames vm) (:stack vm) (:value vm)]})
  ;; A register payload (a wait, ready or parked entry, or a reified
  ;; continuation) names the code space as `:segment`; that is code, so
  ;; every other key is traced. Closures and return frames hold no code.
  (gc-children [_ x]
    (when (and (map? x) (= format-tag (:format x)))
      {:values (into [] (vals (dissoc x :segment)))})))
