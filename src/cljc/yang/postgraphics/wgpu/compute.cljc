(ns yang.postgraphics.wgpu.compute
  "Independent WGPU compute compiler bypassing yang.postgraphics.wgpu.composer.

   Lowers field-step descriptors onto the existing closed dao.nao.wgpu.command
   vocabulary (zero host ABI additions) and provides fair compute/display
   scheduling under a single device writer with reserved simulation capacity."
  (:require [dao.host.integer :as integer]
            [dao.host.text :as text]
            [dao.jing :as jing]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.word :as word]
            [yang.wgsl :as wgsl]))


(defn cadence
  "Admit a surface-free compute job when credit is available and within deadline."
  [job now-us credit?]
  (if (and credit? (nil? (:surface job)) (:published-inputs job)
           (word/<=? now-us (:deadline-us job)))
    {:status :ok :queue 0 :job (:id job)}
    {:status :refused :reason :compute-unavailable}))


;; =============================================================================
;; Portable WGSL generation & command lowering (zero host ABI additions)
;; =============================================================================

(def default-workgroup-size 64)
(def max-workgroup-size 256)


(defn- check-workgroup-size!
  [workgroup-size]
  (when-not (and (integer/exact-integer? workgroup-size)
                 (<= 1 workgroup-size max-workgroup-size))
    (throw (ex-info "Invalid compute workgroup size"
                    {:reason :invalid-workgroup-size
                     :workgroup-size workgroup-size
                     :min 1
                     :max max-workgroup-size}))))


(defn workgroup-dispatch
  "Compute 1D workgroup dispatch triple [x 1 1] for element-count and workgroup-size."
  ([element-count] (workgroup-dispatch element-count default-workgroup-size))
  ([element-count workgroup-size]
   (when-not (and (integer? element-count) (pos? element-count)
                  (integer? workgroup-size) (pos? workgroup-size))
     (throw (ex-info "Invalid compute dispatch dimensions"
                     {:reason :invalid :element-count element-count
                      :workgroup-size workgroup-size})))
   [(quot (+ element-count (dec workgroup-size)) workgroup-size) 1 1]))


(defn advect-wgsl-module
  "Pure closed v1 `yang.wgsl` EDN module for the canonical 1D particle
   advection compute kernel with fixed operation order, wrap/open boundary
   semantics, optional per-particle wind field, and disjoint per-index writes
   matching `dao.engine/advect-step-cpu`:
   - [0 0] read-only storage `src_field`: `array<vec2<f32>>`
   - [0 1] read-write storage `dst_field`: `array<vec2<f32>>`
   - [0 2] uniform `params`: `Params` (32 bytes, 8 fields, 16-byte aligned)
   - [0 3] read-only storage `wind_field`: `array<f32>`"
  ([] (advect-wgsl-module default-workgroup-size))
  ([workgroup-size]
   (check-workgroup-size! workgroup-size)
   [:wgsl/module
    [:struct :Params
     [[:dt :f32]
      [:drag :f32]
      [:wind :f32]
      [:count :u32]
      [:boundary_mode :u32]
      [:wind_mode :u32]
      [:bound_lo :f32]
      [:bound_hi :f32]]]
    [:var {:group 0 :binding 0 :space :storage :access :read}
     :src_field [:array [:vec2 :f32]]]
    [:var {:group 0 :binding 1 :space :storage :access :read-write}
     :dst_field [:array [:vec2 :f32]]]
    [:var {:group 0 :binding 2 :space :uniform}
     :params :Params]
    [:var {:group 0 :binding 3 :space :storage :access :read}
     :wind_field [:array :f32]]
    [:fn :wrap_f32 [[:x :f32] [:lo :f32] [:hi :f32]] :f32
     [:let :span [:- :hi :lo]]
     [:if [:<= :span 0.0]
      [[:return :x]]]
     [:var :v :x]
     [:for [:var :guard :u32 [:u32 0]]
      [:< :guard [:u32 64]]
      [:set! :guard [:+ :guard [:u32 1]]]
      [:if [:< :v :lo]
       [[:set! :v [:+ :v :span]]]
       [:if [:>= :v :hi]
        [[:set! :v [:- :v :span]]]
        [[:break]]]]]
     [:return :v]]
    [:fn :main [[:gid [:vec3 :u32] {:builtin :global_invocation_id}]] :void
     {:stage :compute :workgroup-size [workgroup-size 1 1]}
     [:let :i [:. :gid :x]]
     [:if [:>= :i [:. :params :count]]
      [[:return]]]
     [:let :pv [:nth :src_field :i]]
     [:var :w [:. :params :wind]]
     [:if [:!= [:. :params :wind_mode] [:u32 0]]
      [[:set! :w [:nth :wind_field :i]]]]
     [:let :drag_factor [:- 1.0 [:* [:. :params :drag] [:. :params :dt]]]]
     [:let :v_damped [:* [:. :pv :y] :drag_factor]]
     [:let :v_next [:+ :v_damped [:* :w [:. :params :dt]]]]
     [:let :p_raw [:+ [:. :pv :x] [:* :v_next [:. :params :dt]]]]
     [:var :p_next :p_raw]
     [:if [:== [:. :params :boundary_mode] [:u32 1]]
      [[:set! :p_next [:call :wrap_f32 :p_raw [:. :params :bound_lo] [:. :params :bound_hi]]]]]
     [:set! [:nth :dst_field :i] [:call [:vec2 :f32] :p_next :v_next]]]]))


(defn advect-wgsl
  "Canonical WGSL compute kernel for 1D particle advection emitted via
   `yang.wgsl/emit` from `advect-wgsl-module` (zero raw string templates)."
  ([] (advect-wgsl default-workgroup-size))
  ([workgroup-size]
   (let [res (wgsl/emit (advect-wgsl-module workgroup-size))]
     (when-not (= :ok (:status res))
       (throw (ex-info "Failed to emit advect WGSL module"
                       {:reason :wgsl-emit-error
                        :workgroup-size workgroup-size
                        :diagnostics (:diagnostics res)})))
     (:wgsl res))))


(def advect-bindings
  "Standard explicit binding layout matching `advect-wgsl`:
   [0 0] read-only storage A, [0 1] read-write storage B,
   [0 2] uniform params, [0 3] read-only storage wind_field."
  [[[0 0] :read-only-storage #{:compute} {}]
   [[0 1] :storage #{:compute} {}]
   [[0 2] :uniform #{:compute} {}]
   [[0 3] :read-only-storage #{:compute} {}]])


(defn compile-program
  "Lower a compute shader descriptor into a normalized :dao.nao.wgpu/program command."
  [{:keys [epoch request id wgsl bindings]
    :or {epoch 1 request word/one bindings advect-bindings}}]
  (let [digest (jing/blake3-bytes (text/utf8-encode wgsl))]
    (command/normalize
      {:dao.nao.wgpu/op :dao.nao.wgpu/program
       :dao.nao.wgpu/epoch epoch
       :dao.nao.wgpu/request request
       :dao.nao.wgpu/id id
       :dao.nao.wgpu/digest digest
       :dao.nao.wgpu/wgsl wgsl
       :dao.nao.wgpu/bindings bindings
       :dao.nao.wgpu/vertex []})))


(defn compile-buffer
  "Lower a compute storage/uniform buffer descriptor into a normalized
   :dao.nao.wgpu/resource (:put :buffer) command."
  [{:keys [epoch request id size usage next-revision data generation expected-revision]
    :or {epoch 1 request word/one next-revision word/one}}]
  (command/normalize
    (cond-> {:dao.nao.wgpu/op :dao.nao.wgpu/resource
             :dao.nao.wgpu/epoch epoch
             :dao.nao.wgpu/request request
             :dao.nao.wgpu/id id
             :dao.nao.wgpu/action :put
             :dao.nao.wgpu/kind :buffer
             :dao.nao.wgpu/size size
             :dao.nao.wgpu/usage usage
             :dao.nao.wgpu/next-revision next-revision}
      (some? data) (assoc :dao.nao.wgpu/data data)
      (some? generation) (assoc :dao.nao.wgpu/generation generation)
      (some? expected-revision) (assoc :dao.nao.wgpu/expected-revision expected-revision))))


(defn compile-field-step
  "Lower a field-step descriptor directly to a normalized :dao.nao.wgpu/pass
   compute command, bypassing the display composer.

   Descriptor keys:
     :epoch, :request, :program, :entry (default \"main\"),
     :domain-count, :workgroup-size (default 64),
     :read-buffer  {:resource :generation :revision ...}
     :write-buffer {:resource :generation :dao.nao.wgpu/expected-revision :dao.nao.wgpu/next-revision ...}
     :uniform-buffer (optional) {:resource :generation :revision ...}
     :wind-buffer (optional) {:resource :generation :revision ...}
     :extra-bindings (optional) {[group binding] resource-ref}
     :constants (optional), :uploads (optional)"
  [{:keys [epoch request program entry domain-count workgroup-size
           read-buffer write-buffer uniform-buffer wind-buffer extra-bindings
           constants uploads]
    :or {epoch 1 request word/one entry "main" workgroup-size default-workgroup-size}}]
  (let [dispatch (workgroup-dispatch domain-count workgroup-size)
        base-bind (cond-> {[0 0] read-buffer
                           [0 1] write-buffer}
                    (some? uniform-buffer) (assoc [0 2] uniform-buffer)
                    (some? wind-buffer) (assoc [0 3] wind-buffer))
        bind (merge base-bind extra-bindings)
        op (cond-> {:program program
                    :entry entry
                    :dispatch dispatch
                    :bind bind}
             (seq constants) (assoc :constants constants))]
    (command/normalize
      (cond-> {:dao.nao.wgpu/op :dao.nao.wgpu/pass
               :dao.nao.wgpu/epoch epoch
               :dao.nao.wgpu/request request
               :dao.nao.wgpu/present? false
               :dao.nao.wgpu/steps [{:kind :compute :ops [op]}]}
        (seq uploads) (assoc :dao.nao.wgpu/uploads uploads)))))


(defn compile-readback
  "Lower a field buffer readback descriptor into a normalized :dao.nao.wgpu/readback command."
  [{:keys [epoch request source format]
    :or {epoch 1 request word/one}}]
  (command/normalize
    (cond-> {:dao.nao.wgpu/op :dao.nao.wgpu/readback
             :dao.nao.wgpu/epoch epoch
             :dao.nao.wgpu/request request
             :dao.nao.wgpu/source source}
      (some? format) (assoc :dao.nao.wgpu/format format))))


;; =============================================================================
;; Fair Compute + Display Scheduling under a Single Device Writer
;; =============================================================================

(defn open-scheduler
  "Create a pure fair scheduler sharing one device writer between independent
   compute plans and display plans, with reserved simulation progress capacity
   and strict protection against display starvation (compute-reserve < total-budget).
   Assigns monotone request IDs under the writer's fencing epoch."
  [{:keys [epoch total-budget compute-reserve next-request]
    :or {epoch 1 total-budget 4 compute-reserve 1 next-request word/one}}]
  (when-not (and (word/u32? epoch)
                 (integer? total-budget) (pos? total-budget)
                 (integer? compute-reserve) (<= 0 compute-reserve) (< compute-reserve total-budget)
                 (word/pair? next-request))
    (throw (ex-info "Invalid compute scheduler configuration"
                    {:reason :invalid :epoch epoch :total-budget total-budget
                     :compute-reserve compute-reserve})))
  {:epoch epoch
   :total-budget total-budget
   :compute-reserve compute-reserve
   :next-request next-request
   :turn-cursor :compute
   :queues {:compute [] :display []}})


(defn enqueue
  "Enqueue a command plan onto :compute or :display lane.
   Refuses non-map entries at admission so a malformed entry can never stall
   every later schedule-turn. Refuses a command whose :dao.nao.wgpu/epoch
   disagrees with the scheduler's fencing epoch: a command compiled under an
   older epoch must be recompiled, never silently re-tagged onto a new fence."
  [scheduler lane command]
  (when-not (#{:compute :display} lane)
    (throw (ex-info "Unknown scheduler lane" {:reason :invalid :lane lane})))
  (when-not (map? command)
    (throw (ex-info "Invalid scheduler command" {:reason :invalid :command command})))
  (let [cmd-epoch (:dao.nao.wgpu/epoch command)]
    (when (and (some? cmd-epoch) (not= cmd-epoch (:epoch scheduler)))
      (throw (ex-info "Command epoch does not match scheduler fencing epoch"
                      {:reason :epoch-mismatch
                       :epoch (:epoch scheduler)
                       :command-epoch cmd-epoch}))))
  (update-in scheduler [:queues lane] conj command))


(defn advance-epoch
  "Fence the scheduler to a strictly newer epoch, dropping all stale queued
   commands compiled under the prior epoch. Refuses non-u32 or non-increasing
   epochs. Request IDs continue monotonically under the single device writer."
  [scheduler new-epoch]
  (when-not (and (word/u32? new-epoch) (> new-epoch (:epoch scheduler)))
    (throw (ex-info "Invalid scheduler epoch advance"
                    {:reason :stale-epoch
                     :epoch (:epoch scheduler)
                     :new-epoch new-epoch})))
  (assoc scheduler
         :epoch new-epoch
         :queues {:compute [] :display []}))


(defn- pop-lane
  [scheduler lane]
  (let [q (get-in scheduler [:queues lane])]
    (when (seq q)
      (let [req (:next-request scheduler)
            head (first q)
            cmd-epoch (:dao.nao.wgpu/epoch head)]
        (when (and (some? cmd-epoch) (not= cmd-epoch (:epoch scheduler)))
          (throw (ex-info "Queued command epoch does not match scheduler fencing epoch"
                          {:reason :epoch-mismatch
                           :epoch (:epoch scheduler)
                           :command-epoch cmd-epoch})))
        (let [cmd (assoc head
                         :dao.nao.wgpu/epoch (:epoch scheduler)
                         :dao.nao.wgpu/request req)
              sched' (-> scheduler
                         (assoc-in [:queues lane] (vec (rest q)))
                         (assoc :next-request (word/add req word/one)))]
          [sched' {:lane lane :command cmd}])))))


(defn schedule-turn
  "Emit up to :total-budget commands for one single-writer device turn.
   Guarantees at least :compute-reserve slots for queued compute work so
   display bursts cannot starve physics, then alternates fairly across lanes."
  [scheduler]
  (let [total (:total-budget scheduler)
        reserve (:compute-reserve scheduler)
        ;; Phase 1: honor reserved simulation progress capacity first
        [s1 emitted1]
        (loop [s scheduler
               emitted []
               k 0]
          (if (>= k reserve)
            [s emitted]
            (if-let [[s' item] (pop-lane s :compute)]
              (recur s' (conj emitted item) (inc k))
              [s emitted])))]
    ;; Phase 2: fair round-robin alternation for remaining turn budget.
    ;; When Phase 1 already served reserved compute work, start Phase 2 with
    ;; :display so display is guaranteed progress every turn whenever queued.
    (loop [s s1
           emitted emitted1
           cursor (if (pos? (count emitted1)) :display (:turn-cursor s1))]
      (if (>= (count emitted) total)
        [(assoc s :turn-cursor cursor) emitted]
        (let [other (if (= :compute cursor) :display :compute)]
          (if-let [[s' item] (pop-lane s cursor)]
            (recur s' (conj emitted item) other)
            (if-let [[s' item] (pop-lane s other)]
              (recur s' (conj emitted item) cursor)
              [(assoc s :turn-cursor cursor) emitted])))))))
