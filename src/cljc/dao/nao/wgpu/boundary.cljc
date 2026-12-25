(ns dao.nao.wgpu.boundary
  "Device ingress, evidence reduction, and shared facts stream composition."
  (:require [dao.host.bytes :as bytes]
            [dao.jing :as jing]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.ledger :as ledger]
            [dao.nao.wgpu.word :as word]
            [dao.stream :as stream]
            [dao.stream.base64 :as base64]))


;; Fixed fields in a boundary fact fit within this reserve. The remaining bytes
;; cover either padded Base64 or the variable correlation fields.
(def ^:private envelope-bytes 512)


(defn- payload-bytes
  [value]
  (try
    (bytes/length (jing/canonical-bytes value))
    (catch #?(:cljd Object :cljs :default :default Exception) _ nil)))


(defn valid-admission?
  "Whether a facts destination declares supported canonical byte ceilings."
  [{:keys [max-fact-bytes max-diagnostic-bytes] :as admission}]
  (and (map? admission)
       (integer? max-fact-bytes)
       (integer? max-diagnostic-bytes)
       (<= envelope-bytes max-fact-bytes 9007199254740991)
       (<= 1 max-diagnostic-bytes max-fact-bytes)))


(defn- limit-readback
  [budgets {:keys [max-fact-bytes] :as admission}]
  (if (valid-admission? admission)
    ;; Staging is charged in rounded blocks. Bound the raw payload before
    ;; dispatch, leaving room for padded Base64 and the fact envelope.
    (let [limit (word/from-number (* 3 (quot (- max-fact-bytes envelope-bytes) 4)))
          requested (:readback budgets)]
      (if (and requested (word/<=? requested limit))
        budgets
        (assoc budgets :readback limit)))
    budgets))


(defn open
  ([device epoch] (open device epoch {}))
  ([device epoch {:keys [admission budgets max-in-flight max-resources dedup-count] :as options}]
   (word/check! (word/u32? epoch) :invalid "Invalid epoch")
   {:device device :epoch epoch :options options :status :ready
    :ledger (ledger/open (limit-readback (or budgets {}) admission))
    :max-in-flight (or max-in-flight ledger/transient-cap)
    :max-resources (or max-resources 4096)
    :dedup-count (or dedup-count 1024)
    :last-request word/zero :last-sequence word/zero :last-generation 0
    :prefix word/zero :certified-prefix word/zero :encode-count word/zero
    :resources {} :backings {} :programs {} :surfaces {} :surface-generations {}
    :pending {} :queue {} :requests {} :request-order []}))


(defn correlation
  [{:keys [device epoch]} request sequence]
  (cond-> {:dao.nao.wgpu/device device :dao.nao.wgpu/epoch epoch}
    request (assoc :dao.nao.wgpu/request request)
    sequence (assoc :dao.nao.wgpu/sequence sequence)))


(defn presentation-evidence
  [{:keys [slot generation attempt milestone]} evidence result]
  (assoc evidence
         :dao.nao.wgpu/event :dao.nao.wgpu/presented
         :dao.nao.wgpu/surface slot :dao.nao.wgpu/generation generation
         :dao.nao.wgpu/attempt attempt
         :dao.nao.wgpu/result result :dao.nao.wgpu/milestone milestone))


(defn- ingress-command
  [state command]
  (cond-> command
    (not (contains? command :dao.nao.wgpu/epoch))
    (assoc :dao.nao.wgpu/epoch (:epoch state))
    (not (contains? command :dao.nao.wgpu/request))
    (assoc :dao.nao.wgpu/request (word/add (:last-request state) word/one))))


(defn- fact
  [s event request fields]
  (cond-> (assoc fields :dao.nao.wgpu/device (:device s) :dao.nao.wgpu/epoch (:epoch s) :dao.nao.wgpu/event event)
    request (assoc :dao.nao.wgpu/request request)))


(defn fact-size
  "Return a fact's canonical byte size if it fits the declared event ceiling."
  [admission fact]
  (let [limit (if (= :dao.nao.wgpu/diagnostic (:dao.nao.wgpu/event fact))
                (:max-diagnostic-bytes admission)
                (:max-fact-bytes admission))
        size (payload-bytes fact)]
    (when (and size (integer? limit) (<= size limit)) size)))


(defn- write-fact!
  [writer fact]
  (try
    (= :dao.stream/ok (:dao.stream/outcome (stream/append! writer fact)))
    (catch #?(:cljd Object :cljs :default :default Exception) _ false)))


(defn deposit!
  "Deposit a fact within the destination's declared admission limits."
  [{:keys [writer admission]} fact]
  (if (fact-size admission fact)
    (write-fact! writer fact)
    (when (= :dao.nao.wgpu/diagnostic (:dao.nao.wgpu/event fact))
      (let [bounded (assoc fact :dao.nao.wgpu/detail :dao.nao.wgpu/detail-omitted)]
        (and (fact-size admission bounded) (write-fact! writer bounded))))))


(defn- finish!
  [connection]
  (let [{:keys [gpu facts]} @connection
        {:keys [writer owned?]} facts
        result (stream/close! gpu)]
    (doseq [fact (:facts result)] (deposit! facts fact))
    (reset! connection nil)
    (when owned? (stream/close! writer))))


(defn- release-append!
  [phase connection failed?]
  (if (and (not failed?) (compare-and-set! phase :appending :open))
    nil
    (do
      (reset! phase :closed)
      (finish! connection))))


(defn- adapter-handle
  [gpu facts]
  (let [phase (atom :open)
        connection (atom {:gpu gpu :facts facts})
        descriptor (stream/descriptor gpu)]
    (reify
      stream/IDaoStreamDescriptor
      (descriptor [_] descriptor)


      stream/IDaoStreamWriter

      (append!
        [_ command]
        (loop []
          (case @phase
            :open
            (if (compare-and-set! phase :open :appending)
              (let [failed? (volatile! true)]
                (try
                  (let [{:keys [gpu facts]} @connection
                        result (stream/append! gpu command)]
                    (vreset! failed? (not (every? #(deposit! facts %) (:facts result))))
                    (if @failed?
                      (stream/outcome-result :dao.stream/transport-error)
                      (dissoc result :facts)))
                  (catch #?(:cljd Object :cljs :default :default Exception) _
                    (stream/outcome-result :dao.stream/transport-error))
                  (finally (release-append! phase connection @failed?))))
              (recur))
            :appending (stream/outcome-result :dao.stream/full {:dao.stream/retry? true})
            (stream/outcome-result :dao.stream/closed))))


      stream/IDaoStreamClosable

      (close!
        [_]
        (loop []
          (case @phase
            :open (if (compare-and-set! phase :open :closed)
                    (finish! connection)
                    (recur))
            :appending (when-not (compare-and-set! phase :appending :closing) (recur))
            nil))
        (stream/ok-result)))))


(defn connect!
  "Deposit ready for initialized state and expose the shared device writer.
   The supplied ingress returns owed :facts on append and close and handles
   its own host effects. Its boundary state uses the destination admission.
   Closing the adapter settles ingress and deposits owed facts before closing
   an owned facts writer. The caller closes that writer if construction fails."
  [s {:keys [limits features] :or {limits {} features #{}}} gpu {:keys [admission writer] :as facts}]
  (let [ready (fact s :dao.nao.wgpu/ready nil
                    {:dao.nao.wgpu/limits limits
                     :dao.nao.wgpu/features features
                     :dao.nao.wgpu/budget-bytes (get-in (ledger/summary (:ledger s)) [:budgets :device])
                     :dao.nao.wgpu/milestone :none})]
    (cond
      (not (and (valid-admission? admission) (fact-size admission ready)))
      (stream/outcome-result :dao.stream/invalid-spec)

      (write-fact! writer ready)
      (stream/ok-result {:dao.stream/handle (adapter-handle gpu facts)})

      :else (do
              (finish! (atom {:gpu gpu :facts (dissoc facts :owned?)}))
              (stream/outcome-result :dao.stream/transport-error)))))


(defn- output
  [outcome facts effects]
  {:dao.stream/outcome outcome :facts facts :effects effects})


(defn- check!
  [ok reason]
  (word/check! ok reason (name reason)))


(defn- as-pair
  [value]
  (if (word/pair? value) value (word/from-number value)))


(defn- data-length
  [value]
  (let [n (count value)]
    (- (* 3 (quot n 4))
       (cond
         (and (>= n 2) (= \= (nth value (- n 2)))) 2
         (and (pos? n) (= \= (nth value (dec n)))) 1
         :else 0))))


(defn- buffer-range
  [{:keys [size]} {:keys [offset] n :size} alignment]
  (let [start (or offset word/zero)
        amount (if n (as-pair n) (word/sub size start))]
    (check! (and (not (word/zero? amount))
                 (zero? (mod (first start) alignment))
                 (zero? (mod (first amount) alignment))
                 (word/<=? (word/add start amount) size)) :validation)
    [start amount]))


(defn- mip-extent
  [[width height layers] mip]
  (loop [w width h height n mip]
    (if (zero? n) [w h layers]
        (recur (max 1 (quot w 2)) (max 1 (quot h 2)) (dec n)))))


(defn- image-range
  [{:keys [extent mips format view-formats] creation-dimension :dimension}
   {:keys [mip layer origin aspect dimension]
    size :extent mip-count :mips layer-count :layers view-format :format}]
  (let [mip (or mip 0)
        _ (check! (<= (+ mip (or mip-count 1)) mips) :validation)
        [width height layers] (mip-extent extent mip)
        [x y z] (or origin [0 0 (or layer 0)])
        [w h d] (or size [width height (or layer-count 1)])
        [bw bh bp] (ledger/block format)]
    (check! (and (pos? w) (pos? h) (pos? d)
                 (<= (+ x w) width) (<= (+ y h) height) (<= (+ z d) layers)
                 (zero? (mod x bw)) (zero? (mod y bh))
                 (or (= (+ x w) width) (zero? (mod w bw)))
                 (or (= (+ y h) height) (zero? (mod h bh)))
                 (or (nil? view-format) (= view-format format) (contains? view-formats view-format))
                 (case creation-dimension
                   :2d (or (nil? dimension) (= :2d dimension))
                   :2d-array (or (nil? dimension) (#{:2d :2d-array} dimension))
                   :cube (or (nil? dimension) (#{:2d :2d-array :cube} dimension))
                   true)
                 (case dimension
                   :2d (= 1 d)
                   :cube (and (= w h) (= 6 d))
                   :cube-array (and (= w h) (zero? (mod d 6)))
                   true)
                 (case aspect
                   :stencil-only (= :depth24plus-stencil8 format)
                   :depth-only (#{:depth32float :depth24plus-stencil8} format)
                   true)) :validation)
    {:origin [x y z] :extent [w h d] :mip mip :aspect (or aspect :all)
     :row-bytes (* (ledger/ceil-div w bw) bp)
     :rows (ledger/ceil-div h bh)}))


(defn- pitched-size
  [{:keys [row-bytes rows extent]} {:keys [bytes-per-row rows-per-image offset]} alignment]
  (check! (and (>= bytes-per-row row-bytes) (>= rows-per-image rows)
               (zero? (mod bytes-per-row alignment))) :validation)
  (let [images (nth extent 2)
        n (word/add (word/mul (word/from-number bytes-per-row)
                              (word/from-number (+ rows (* (dec images) rows-per-image))))
                    (or offset word/zero))]
    (word/sub n (word/from-number (- bytes-per-row row-bytes)))))


(defn- pin
  [plan backing]
  (update plan :pins conj backing))


(declare subresources-overlap?)


(defn- reference
  [s plan {:keys [resource generation revision]
           expected :dao.nao.wgpu/expected-revision next :dao.nao.wgpu/next-revision :as ref}
   usage]
  (let [backing (get-in s [:resources resource])
        desc (get-in s [:backings backing])
        committed (get (get plan :step-versions (:writes plan)) backing (:revision desc))
        scoped? (contains? plan :step-access)
        access-path [:step-access backing]]
    (check! (not (contains? (:evicted s) resource)) :needs-upload)
    (check! (and desc (= generation (:generation desc))) :stale)
    (check! (not (:unreadable? desc)) :stale)
    (check! (not (contains? (:writer-claims s) backing)) :busy)
    (check! (or (nil? usage) (contains? (:usage desc) usage)) :validation)
    (when scoped?
      (let [{:keys [reads write]} (get-in plan access-path)
            overlaps? (fn [prior]
                        (or (not= :texture (:kind desc))
                            (subresources-overlap? (assoc prior :resource resource) ref)))]
        (check! (if next
                  (and (nil? write) (not-any? overlaps? reads))
                  (or (nil? write) (not (overlaps? write))))
                :validation)))
    (if next
      (check! (and (= expected committed) (= next (word/add committed word/one))) :stale)
      (check! (= revision committed) :stale))
    [(cond-> (pin plan backing)
       (and scoped? next) (assoc-in (conj access-path :write) ref)
       (and scoped? (not next)) (update-in (conj access-path :reads) (fnil conj #{}) ref)
       next (assoc-in [:writes backing] next))
     desc]))


(defn aligned-upload
  "Physical layout for browser staging. Image rows use WebGPU's copy-buffer
   alignment, independently of the producer's packed source pitch."
  [desc {:keys [data] :as ref}]
  (if (= :buffer (:kind desc))
    (let [length (data-length data)]
      {:length length :charge (* 16 (ledger/ceil-div length 16))})
    (let [{:keys [row-bytes rows extent origin]} (image-range desc ref)
          pitch (* 256 (ledger/ceil-div row-bytes 256))]
      {:charge (* pitch rows (nth extent 2)) :pitch pitch :row-bytes row-bytes
       :rows rows :extent extent :origin origin})))


(defn- upload
  [s plan {:keys [data layout] :as ref}]
  (let [[plan desc] (reference s plan ref :copy-dst)
        size (data-length data)]
    (case (:kind desc)
      :buffer (buffer-range desc (assoc ref :size size) 4)
      :texture (check! (and (= 1 (:samples desc)) layout (word/<=? (pitched-size (image-range desc ref) layout 1)
                                                                   (word/from-number size))) :validation)
      (check! false :validation))
    (let [physical (when (get-in s [:options :aligned-upload-staging?])
                     (dissoc (aligned-upload desc ref) :origin))]
      (-> plan (update :upload-bytes word/add (word/from-number (get physical :charge size)))
          (update :upload-layouts conj (cond-> [(:kind desc) (:usage desc) layout size data] physical (conj physical)))))))


(defn- next-generation
  [s]
  (let [n (inc (:last-generation s))]
    (check! (word/u32? n) :capacity)
    n))


(defn- resource-plan
  [s plan {id :dao.nao.wgpu/id action :dao.nao.wgpu/action kind :dao.nao.wgpu/kind size :dao.nao.wgpu/size usage :dao.nao.wgpu/usage
           extent :dao.nao.wgpu/extent format :dao.nao.wgpu/format mips :dao.nao.wgpu/mips samples :dao.nao.wgpu/samples lease :dao.nao.wgpu/lease
           data :dao.nao.wgpu/data layout :dao.nao.wgpu/layout revision :dao.nao.wgpu/next-revision generation :dao.nao.wgpu/generation
           expected :dao.nao.wgpu/expected-revision digest :dao.nao.wgpu/digest reconstructible? :dao.nao.wgpu/reconstructible?
           offset :dao.nao.wgpu/offset mip :dao.nao.wgpu/mip origin :dao.nao.wgpu/origin aspect :dao.nao.wgpu/aspect
           view-formats :dao.nao.wgpu/view-formats dimension :dao.nao.wgpu/dimension}]
  (let [prior (get-in s [:resources id])
        old (get-in s [:backings prior])
        owned-version? (and old (= expected (:revision old)) (= generation (:generation old)))]
    (case action
      :release (do
                 (check! (and old (or (and (nil? expected) (nil? generation)) owned-version?)) :stale)
                 (check! (not (contains? (:writer-claims s) prior)) :busy)
                 (assoc plan :release id :retire prior))
      :patch (let [atlas? (contains? (get-in s [:options :atlas-ids]) id)
                   predecessor (and atlas? (get-in s [:writer-claims prior]))
                   prior-write (when predecessor (get-in s [:pending predecessor]))
                   _ (check! old :stale)
                   _ (check! (= kind (:kind old)) :validation)
                   _ (when predecessor (check! (and (= prior (:atlas prior-write))
                                                    (= :waiting-atlas (:status prior-write))) :busy))
                   projected (cond-> s
                               predecessor (-> (update :writer-claims dissoc prior)
                                               (assoc-in [:backings prior :revision] (get-in prior-write [:writes prior]))))]
               (upload projected (cond-> plan atlas? (assoc :atlas prior))
                       (cond-> {:resource id :generation generation :dao.nao.wgpu/expected-revision expected
                                :dao.nao.wgpu/next-revision revision :data data}
                         (= kind :buffer) (assoc :offset offset)
                         (= kind :texture) (assoc :layout layout :mip mip :origin origin
                                                  :aspect aspect :extent extent))))
      :put (let [restore (get-in s [:evicted id])
                 g (if restore (:generation restore) (next-generation s))
                 backing [(:epoch s) g]
                 provider (get-in s [:options :imports lease])
                 active (get-in s [:leases lease])
                 plane? (and lease (= kind :texture))
                 provider-backing (when plane? [:lease lease])
                 [width height layers] extent
                 dimension (when (= :texture kind)
                             (or dimension (if (= 1 layers) :2d :2d-array)))
                 desc {:id id :kind kind :dimension dimension :size (when size (as-pair size)) :format format
                       :extent extent :mips (or mips 1) :samples (or samples 1)
                       :usage usage :revision revision :generation g :lease lease :digest digest :view-formats view-formats}
                 est (case kind
                       :buffer (:size desc)
                       :texture (apply ledger/texture-bytes (concat extent [mips samples format]))
                       :import (:bytes provider))]
             (check! (if restore
                       (= [generation revision digest] ((juxt :generation :revision :digest) restore))
                       (if old owned-version? (and (nil? expected) (nil? generation)))) :stale)
             (when-not restore
               (check! (= revision (if old (word/add expected word/one) word/one)) :stale))
             (check! (not (contains? (:writer-claims s) prior)) :busy)
             (check! (and (word/pair? est) (not (word/zero? est))) :validation)
             (check! (case dimension
                       :2d (= 1 layers)
                       :cube (and (= width height) (= 6 layers))
                       :cube-array (and (= width height) (zero? (mod layers 6)))
                       true) :validation)
             (when lease
               (check! (and (:valid? provider)
                            (word/pair? (:bytes provider))
                            (not (word/zero? (:bytes provider)))) :provider)
               (if plane?
                 (let [plane (get-in provider [:planes id])]
                   (check! (and (= [format extent] ((juxt :format :extent) plane))
                                (= 1 mips samples) (not old) (not reconstructible?)
                                (or (and active (= provider-backing (:provider-backing active))
                                         (not (contains? (:planes active) id)))
                                    (and (nil? active) (not (contains? (:leases-used s) lease)))))
                           :provider))
                 (check! (not (contains? (:leases-used s) lease)) :provider))
               (when-not active
                 (check! (< (count (:leases s)) (get-in s [:options :max-leases] 32)) :capacity)))
             (when restore
               (check! (and data (= digest (jing/blake3-bytes (base64/decode data)))
                            (= (select-keys desc [:kind :size :extent :format :mips :samples :usage :view-formats :dimension])
                               (select-keys restore [:kind :size :extent :format :mips :samples :usage :view-formats :dimension]))) :validation))
             (when reconstructible? (check! (and digest (not= kind :import)) :validation))
             (when data
               (check! (contains? usage :copy-dst) :validation)
               (if (= :buffer kind)
                 (buffer-range desc {:size (data-length data)} 4)
                 (check! (and (= 1 samples) layout
                              (word/<=? (pitched-size (image-range desc {:extent extent}) layout 1)
                                        (word/from-number (data-length data)))) :validation)))
             (cond-> (-> plan
                         (assoc :put [id backing desc] :retire prior :generation (when-not restore g)
                                :lease lease :provider-backing provider-backing :upload-bytes (if data (word/from-number (data-length data)) word/zero)
                                :upload-layouts (if data [[kind usage layout (data-length data) data]] []))
                         (update :rows conj [backing (assoc (ledger/charge est (if (= kind :import) #{:import} #{}))
                                                            :evictable? (boolean reconstructible?))]))
               (and plane? (nil? active))
               (update :rows conj [provider-backing (ledger/charge (:bytes provider) #{:import})]))))))


(def ^:private portable-max-bind-groups 4)


(defn- program-plan
  [s plan {id :dao.nao.wgpu/id digest :dao.nao.wgpu/digest wgsl :dao.nao.wgpu/wgsl bindings :dao.nao.wgpu/bindings vertex :dao.nao.wgpu/vertex}]
  (let [module [:module digest]
        descriptor {:module module :digest digest :bindings (vec (sort-by first bindings)) :vertex vertex
                    :source-size (word/from-number (count (command/utf8 wgsl)))}]
    (check! (every? (fn [[[group]]] (< group portable-max-bind-groups)) bindings) :validation)
    (check! (and (not (contains? (:retirement s) module))
                 (not= :quarantined-destroy (get-in s [:ledger :entries module :phase]))) :busy)
    (check! (or (nil? (get-in s [:programs id])) (= descriptor (get-in s [:programs id]))) :stale)
    (cond-> (assoc plan :program [id descriptor])
      (nil? (get-in s [:ledger :entries module]))
      (update :rows conj [module (ledger/charge (ledger/pipeline-bytes :shader-module (:source-size descriptor))
                                                #{:pipeline})]))))


(declare add-view)


(defn- bind-resource
  [s plan [_ kind _ params] v]
  (if (= kind :sampler)
    (do
      (check! (and (:sampler v)
                   (= (= :comparison (:kind params)) (contains? (:sampler v) :compare))) :validation)
      plan)
    (let [usage (case kind :uniform :uniform (:storage :read-only-storage) :storage
                      :texture :sampled :storage-texture :storage-binding :external nil)
          [plan desc] (reference s plan v usage)
          change? (contains? v :dao.nao.wgpu/next-revision)]
      (check! (= change? (boolean (or (= kind :storage)
                                      (and (= kind :storage-texture) (not= :read-only (:access params)))))) :validation)
      (case kind
        (:uniform :storage :read-only-storage)
        (let [dynamic-offset (get v :dynamic-offset 0)
              [start amount] (buffer-range desc v 4)]
          (check! (and (= :buffer (:kind desc))
                       (word/<=? (as-pair (get params :min-size 0)) amount)
                       (if (:dynamic? params)
                         (and (zero? (mod dynamic-offset 256))
                              (word/<=? (word/add (word/add start amount) (word/from-number dynamic-offset))
                                        (:size desc)))
                         (zero? dynamic-offset))) :validation))
        :external (check! (= :import (:kind desc)) :validation)
        :texture (do
                   (check! (= (:dim params) (get v :dimension (:dim params))) :validation)
                   (image-range desc (assoc v :dimension (:dim params)))
                   (check! (and (= (boolean (:multisampled? params)) (> (:samples desc) 1))
                                (= (:sample params)
                                   (case (:format desc)
                                     (:r16uint :r32uint) :uint
                                     (:depth24plus-stencil8 :depth32float) :depth
                                     :rgba16float (if (contains? (get-in s [:options :features]) :float16-filterable)
                                                    :float :unfilterable-float)
                                     :float))) :validation))
        :storage-texture
        (do (check! (= (:dim params) (get v :dimension (:dim params))) :validation)
            (image-range desc (assoc v :dimension (:dim params)))
            (check! (and (= (get v :format (:format desc)) (:format params))
                         (or (= :write-only (:access params))
                             (contains? (get-in s [:options :features]) :storage-read-write))) :unsupported)))
      (if (#{:texture :storage-texture} kind) (add-view plan desc v) plan))))


(defn pipeline-key
  "The ledger identity of a physical pipeline, shared with device adapters."
  [{:keys [digest bindings vertex]} {:keys [kind formats]}
   {:keys [entry constants specialization-digest state]}]
  [:pipeline (jing/segment-key [digest bindings vertex kind entry constants
                                specialization-digest state formats])])


(defn- add-pipeline
  [s plan step {:keys [program] :as op}]
  (let [{:keys [module bindings source-size] :as spec} (get-in s [:programs program])
        key (pipeline-key spec step op)
        decls (map first bindings)
        bound (:bind op)
        _ (check! spec :stale)
        _ (check! (and (not (contains? (:retirement s) key))
                       (not= :quarantined-destroy (get-in s [:ledger :entries key :phase]))) :busy)
        _ (check! (= (set decls) (set (keys bound))) :validation)
        plan (reduce (fn [plan [slot :as declaration]] (bind-resource s plan declaration (get bound slot)))
                     plan bindings)
        plan (reduce (fn [plan [_ v]]
                       (let [[plan desc] (reference s plan v :vertex)]
                         (buffer-range desc v 4)
                         plan))
                     plan (:vertices op))
        plan (if-let [v (:index op)]
               (let [[plan desc] (reference s plan v :index)]
                 (buffer-range desc v (if (= :uint16 (:format v)) 2 4))
                 plan)
               plan)]
    (check! (= (boolean (get-in op [:draw :indexed?])) (boolean (:index op))) :validation)
    (let [entries (into {} (map (fn [[slot binding]]
                                  [slot (if-let [id (:resource binding)]
                                          (-> binding
                                              (dissoc :resource :generation :revision :dynamic-offset
                                                      :dao.nao.wgpu/expected-revision :dao.nao.wgpu/next-revision)
                                              (assoc :backing (get-in s [:resources id])))
                                          binding)])) bound)
          group [:bind-group (jing/segment-key [key entries])]]
      (cond-> (-> (reduce (fn [p [_ entry]]
                            (if-let [backing (get-in s [:resources (:resource entry)])]
                              (update-in p [:children backing] (fnil conj #{}) group)
                              p))
                          plan bound)
                  (pin module) (pin key))
        (and (nil? (get-in s [:ledger :entries key])) (not (contains? (:new-pipelines plan) key)))
        (-> (update :new-pipelines conj key)
            (update :rows conj [key (assoc (ledger/charge (ledger/pipeline-bytes
                                                            (if (= :compute (:kind step))
                                                              :compute-pipeline :render-pipeline)
                                                            source-size) #{:pipeline})
                                           :evictable? true :parents #{module})]))))))


(defn- add-view
  [plan desc spec]
  (let [backing [(:dao.nao.wgpu/epoch (:command plan)) (:generation desc)]
        view [:view (select-keys spec [:mip :mips :layer :layers :dimension :format :aspect])]]
    (update-in plan [:children backing] (fnil conj #{}) view)))


(defn- attachment
  [s plan surface target write?]
  (if (= :surface target)
    (do (check! (and surface write?) :validation) [plan [(:format surface) 1]])
    (let [[plan desc] (reference s plan target :render-attachment)]
      (check! (= write? (contains? target :dao.nao.wgpu/next-revision)) :validation)
      (image-range desc target)
      [(add-view plan desc target) [(get target :format (:format desc)) (:samples desc)]])))


(defn- copy-step
  [s plan {:keys [op source destination extent layout size]}]
  (let [[plan src] (reference s plan source :copy-src)
        [plan dst] (reference s plan destination :copy-dst)
        buffer-src? (#{:buffer-to-buffer :buffer-to-texture} op)
        buffer-dst? (#{:buffer-to-buffer :texture-to-buffer} op)
        _ (check! (and (contains? source :revision)
                       (contains? destination :dao.nao.wgpu/next-revision)
                       (= (boolean buffer-src?) (= :buffer (:kind src)))
                       (= (boolean buffer-dst?) (= :buffer (:kind dst)))
                       (= 1 (:samples src) (:samples dst))) :validation)
        image-src (when-not buffer-src? (image-range src (assoc source :extent extent)))
        image-dst (when-not buffer-dst? (image-range dst (assoc destination :extent extent)))
        image (or image-src image-dst)
        pitch (select-keys layout [:bytes-per-row :rows-per-image])
        _ (when (and image (or buffer-src? buffer-dst?)) (check! layout :validation))
        linear? (= :buffer-to-buffer op)
        amount (if linear? (as-pair size)
                   (when (or buffer-src? buffer-dst?) (pitched-size image pitch 256)))
        layout-offset (if linear? word/zero (:offset layout word/zero))
        buffer-offset (fn [desc ref]
                        (first (buffer-range desc
                                             {:offset (word/add (:offset ref word/zero) layout-offset)
                                              :size amount} 4)))
        source-offset (when buffer-src? (buffer-offset src source))
        destination-offset (when buffer-dst? (buffer-offset dst destination))
        coords (fn [ref image offset]
                 (assoc (if image (select-keys image [:origin :mip :aspect]) {:offset offset})
                        :backing (get-in s [:resources (:resource ref)])))]
    (when (and image-src image-dst)
      (check! (and (= (:format src) (:format dst)) (= (:extent image-src) (:extent image-dst))) :validation))
    (when (= (:resource source) (:resource destination))
      (if linear?
        (check! (or (word/<=? (word/add source-offset amount) destination-offset)
                    (word/<=? (word/add destination-offset amount) source-offset)) :validation)
        (check! (or (not= (:mip image-src) (:mip image-dst))
                    (some true? (map (fn [a an b bn]
                                       (or (<= (+ a an) b) (<= (+ b bn) a)))
                                     (:origin image-src) (:extent image-src)
                                     (:origin image-dst) (:extent image-dst)))) :validation)))
    (update plan :steps conj
            (cond-> {:kind :copy :op op :source (coords source image-src source-offset)
                     :destination (coords destination image-dst destination-offset)}
              image (assoc :extent (:extent image))
              linear? (assoc :size amount)
              (and image (or buffer-src? buffer-dst?)) (assoc :layout pitch)))))


(defn- subresources-overlap?
  [a b]
  (and (map? a) (map? b) (= (:resource a) (:resource b))
       (every? (fn [[k span]]
                 (let [x (get a k 0) y (get b k 0)]
                   (and (< x (+ y (get b span 1))) (< y (+ x (get a span 1))))))
               [[:mip :mips] [:layer :layers]])))


(defn- render-step
  [s plan config {:keys [ops colors depth-stencil] :as step}]
  (let [targets (cond-> (into [] (mapcat #(keep % [:target :resolve])) colors)
                  depth-stencil (conj (:target depth-stencil)))
        sampled (mapcat (comp vals :bind) ops)
        _ (doseq [target targets, binding sampled]
            (check! (not (subresources-overlap? target binding)) :validation))
        _ (doseq [[i target] (map-indexed vector targets), other (drop (inc i) targets)]
            (check! (and (not (and (= :surface target) (= :surface other)))
                         (not (subresources-overlap? target other))) :validation))
        [plan attachments] (reduce (fn [[p signatures] {:keys [target resolve]}]
                                     (let [[p [format samples :as signature]] (attachment s p config target true)
                                           [p [resolved resolved-samples]]
                                           (if resolve (attachment s p config resolve true) [p signature])]
                                       (check! (and (= format resolved)
                                                    (or (nil? resolve) (= [4 1] [samples resolved-samples])))
                                               :validation)
                                       [p (conj signatures signature)]))
                                   [plan []] colors)
        depth-writes? (boolean (and depth-stencil
                                    (or (not (:depth-read-only? depth-stencil))
                                        (and (:stencil-store depth-stencil)
                                             (not (:stencil-read-only? depth-stencil))))))
        [plan depth] (if depth-stencil
                       (attachment s plan config (:target depth-stencil) depth-writes?)
                       [plan nil])
        [depth-format] depth
        formats (mapv first attachments)
        samples (map second (cond-> attachments depth (conj depth)))
        sample-count (or (first samples) 1)]
    (check! (every? #(= sample-count %) samples) :validation)
    (when depth-format (check! (#{:depth24plus-stencil8 :depth32float} depth-format) :validation))
    (when (some #(contains? depth-stencil %)
                [:stencil-load :stencil-store :stencil-clear :stencil-read-only?])
      (check! (= :depth24plus-stencil8 depth-format) :validation))
    (reduce (fn [plan {:keys [state] :as op}]
              (when-let [targets (:targets state)]
                (check! (= formats (mapv :format targets)) :validation))
              (when-let [descriptor (:depth-stencil state)]
                (check! (and (= depth-format (:format descriptor))
                             (or depth-writes? (not (:write? descriptor)))) :validation)
                (when (or (:stencil-front descriptor) (:stencil-back descriptor))
                  (check! (= :depth24plus-stencil8 depth-format) :validation)))
              (check! (= sample-count (get-in state [:multisample :count] 1)) :validation)
              (add-pipeline s plan (assoc step :formats [formats depth-format sample-count]) op))
            plan ops)))


(defn- pass-plan
  [s plan {steps :dao.nao.wgpu/steps uploads :dao.nao.wgpu/uploads
           surface :dao.nao.wgpu/surface presenting? :dao.nao.wgpu/present?
           attempt :dao.nao.wgpu/attempt}]
  (let [{:keys [slot generation]} surface
        config (get-in s [:surfaces slot])]
    (when surface (check! (and config (= generation (:generation config))) :stale))
    (when presenting? (check! (not (contains? (:surface-credits s) slot)) :busy))
    (reduce
      (fn [plan {:keys [kind ops] :as step}]
        (let [plan (cond-> (assoc plan :step-versions (:writes plan))
                     (not= :copy kind) (assoc :step-access {}))]
          (dissoc (case kind
                    :copy (copy-step s plan step)
                    :compute (reduce #(add-pipeline s %1 step %2) (update plan :steps conj step) ops)
                    :render (render-step s (update plan :steps conj step) config step))
                  :step-versions :step-access)))
      (reduce (partial upload s)
              (cond-> (assoc plan :steps [])
                config (-> (pin (:backing config))
                           (assoc :surface-use (assoc surface :backing (:backing config)
                                                      :attempt attempt :extent (:extent config)
                                                      :format (:format config) :milestone (:milestone config))))
                presenting? (assoc :presentation surface))
              uploads)
      steps)))


(defn- readback-plan
  [s plan {src :dao.nao.wgpu/source format :dao.nao.wgpu/format request :dao.nao.wgpu/request}]
  (let [[plan desc] (reference s plan src :copy-src)
        [result coordinates]
        (if (= :buffer (:kind desc))
          (let [[offset n] (buffer-range desc src 4)]
            (check! (and (nil? format) (contains? src :size)) :validation)
            [{:dao.nao.wgpu/offset offset :dao.nao.wgpu/size n :length n} {:offset offset}])
          (let [[x y w h] (:rect src)
                _ (check! (and (= format (:format desc)) (some? format)
                               (= 1 (:samples desc)) (pos? (or w 0)) (pos? (or h 0))) :validation)
                image (image-range desc (assoc src :origin [x y (get src :layer 0)] :extent [w h 1]))
                stride (* 256 (ledger/ceil-div (:row-bytes image) 256))]
            [{:dao.nao.wgpu/format format :dao.nao.wgpu/extent [w h] :dao.nao.wgpu/stride stride
              :length (word/mul (word/from-number stride) (word/from-number h))}
             (select-keys image [:mip :origin :aspect :extent])]))]
    (check! (word/<=? (:length result) (word/from-number command/blob-max)) :capacity)
    (assoc plan :readback result
           :readback-copy {:source (assoc coordinates :backing (get-in s [:resources (:resource src)]))
                           :staging [:readback request]})))


(defn- surface-plan
  [s plan {slot :dao.nao.wgpu/slot action :dao.nao.wgpu/action generation :dao.nao.wgpu/generation
           extent :dao.nao.wgpu/extent format :dao.nao.wgpu/format alpha :dao.nao.wgpu/alpha transfer :dao.nao.wgpu/transfer}]
  (let [old (get-in s [:surfaces slot])
        config (get-in s [:options :surfaces slot])]
    (check! (and config (> generation (get-in s [:surface-generations slot] 0))) :stale)
    (check! (not (contains? (:surface-credits s) slot)) :busy)
    (if (= :detach action)
      (assoc plan :surface [slot generation nil] :retire (:backing old))
      (let [backing [:surface slot generation]
            count (:backings config)]
        (check! (and (word/u32? count) (pos? count)) :validation)
        (check! (or old (< (clojure.core/count (:surfaces s)) ledger/surface-cap)) :capacity)
        (-> plan
            (assoc :surface [slot generation {:backing backing :generation generation :format format
                                              :extent extent :alpha alpha :transfer transfer
                                              :milestone (:milestone config)}]
                   :retire (:backing old))
            (update :rows conj [backing (ledger/charge
                                          (word/mul (ledger/texture-bytes (first extent) (second extent) 1 1 1 format)
                                                    (word/from-number count)) #{})]))))))


(defn- plan
  [s {op :dao.nao.wgpu/op request :dao.nao.wgpu/request :as c}]
  (let [base {:command c :status :reserved :pins #{} :writes {} :rows []
              :new-pipelines #{} :upload-bytes word/zero :upload-layouts []}
        p (case op
            :dao.nao.wgpu/resource (resource-plan s base c)
            :dao.nao.wgpu/program (program-plan s base c)
            :dao.nao.wgpu/pass (pass-plan s base c)
            :dao.nao.wgpu/readback (readback-plan s base c)
            :dao.nao.wgpu/surface (surface-plan s base c))
        upload-key (when-not (word/zero? (:upload-bytes p))
                     [:upload (jing/segment-key [(:epoch s) (:upload-layouts p)
                                                 (:dao.nao.wgpu/data c)])])
        phase (get-in s [:ledger :entries upload-key :phase])]
    (check! (not= phase :quarantined-destroy) :busy)
    (cond-> (dissoc p :upload-layouts)
      upload-key (-> (assoc :upload-key upload-key) (pin upload-key))
      (and upload-key (nil? phase))
      (update :rows conj [upload-key (assoc (ledger/charge (:upload-bytes p) #{:transient})
                                            :transient? true)])
      (:readback p)
      (update :rows conj [[:readback request] (ledger/charge (get-in p [:readback :length]) #{:readback})]))))


(defn- protected-backings
  [s]
  (into #{} (mapcat (fn [{:keys [pins rows retire]}]
                      (cond-> (into pins (map first) rows) retire (conj retire))))
        (vals (:pending s))))


(defn- remember
  [s request digest]
  (let [s (-> s (assoc :last-request request)
              (assoc-in [:requests request] {:digest digest})
              (update :request-order conj request))
        excess (- (count (:request-order s)) (:dedup-count s))]
    (if (pos? excess)
      (let [[old] (:request-order s)]
        (-> s (update :requests dissoc old) (update :request-order subvec 1)))
      s)))


(defn- atlas-wait?
  [s request backing]
  (and backing
       (some (fn [[prior {:keys [pins]}]]
               (and (neg? (word/compare prior request)) (contains? pins backing)))
             (:pending s))))


(defn- dispatch-effect
  [s request plan]
  {:effect :dispatch
   :plan plan
   :correlation (correlation s request (word/add (:last-sequence s) word/one))})


(defn- settle-atlas
  [s]
  (if (or (not= :ready (:status s))
          (some #(#{:reserved :dispatched :unknown :reclaiming :waiting-budget} (:status %)) (vals (:pending s))))
    [s []]
    (let [[[request p]] (sort-by (fn [[[lo hi]]] [hi lo])
                                 (filter (fn [[_ p]] (= :waiting-atlas (:status p))) (:pending s)))]
      (if (and p (not (atlas-wait? s request (:atlas p))))
        [(assoc-in s [:pending request :status] :reserved)
         [(dispatch-effect s request p)]]
        [s []]))))


(defn- acquire-lease
  [s lease provider-backing [id backing]]
  (let [entry (get-in s [:leases lease]
                      {:backings #{} :planes #{} :provider-backing provider-backing
                       :fenced? (not (get-in s [:options :imports lease :fence-required?]))})]
    (-> s (update :leases-used (fnil conj #{}) lease)
        (assoc-in [:leases lease] (-> entry (update :backings conj backing)
                                      (update :planes conj id))))))


(defn- release-lease-backing
  [s lease backing]
  (let [{:keys [backings provider-backing]} (get-in s [:leases lease])]
    (if-not (contains? backings backing)
      [s []]
      (let [remaining (disj backings backing)]
        (if (seq remaining)
          [(assoc-in s [:leases lease :backings] remaining) []]
          [(cond-> (update s :leases dissoc lease)
             (= :live (get-in s [:ledger :entries provider-backing :phase]))
             (update :ledger #(-> % (ledger/quarantine provider-backing)
                                  (ledger/destroyed provider-backing))))
           [{:effect :return-lease :lease lease}]])))))


(defn- reserve-dispatch
  [s request digest {:keys [pins rows generation lease provider-backing put writes presentation atlas] :as p}]
  (let [wait? (atlas-wait? s request atlas)]
    [(cond-> (-> (if digest (remember s request digest) s)
                 (assoc-in [:pending request] (assoc p :status (if wait? :waiting-atlas :reserved)))
                 (update :ledger ledger/reserve rows)
                 (update :encode-count word/add word/one)
                 (update :ledger ledger/touch pins (word/add (:encode-count s) word/one))
                 (update :writer-claims merge (zipmap (keys writes) (repeat request))))
       generation (assoc :last-generation generation)
       lease (acquire-lease lease provider-backing put)
       presentation (assoc-in [:surface-credits (:slot presentation)] request))
     (output :dao.stream/ok [] (if wait? [] [(dispatch-effect s request p)]))]))


(declare schedule-destruction)


(defn- start-reclaim
  [s request p victims]
  (let [reclaim (reduce (fn [state backing]
                          (let [{:keys [id] :as version} (get-in state [:backings backing])]
                            (cond-> (-> state (update :ledger ledger/quarantine backing)
                                        (assoc-in [:destroy-work backing] request))
                              version (-> (update :resources dissoc id)
                                          (assoc-in [:evicted id] version)))))
                        (assoc-in s [:pending request] (assoc p :status :reclaiming :victims (set victims)))
                        victims)
        [scheduled effects] (schedule-destruction reclaim)]
    [scheduled
     (output :dao.stream/ok
             (into [] (keep (fn [backing]
                              (when-let [{:keys [id revision generation digest]} (get-in s [:backings backing])]
                                (fact s :dao.nao.wgpu/evicted request
                                      {:dao.nao.wgpu/id id :dao.nao.wgpu/revision revision
                                       :dao.nao.wgpu/generation generation :dao.nao.wgpu/digest digest
                                       :dao.nao.wgpu/reason :needs-upload})))) victims)
             effects)]))


(defn- protected-for-plan
  [s {:keys [pins retire]}]
  (cond-> (into (protected-backings s) pins) retire (conj retire)))


(defn- after-certified-retirement
  [s p]
  (let [outstanding (into {} (remove (fn [[_ command]] (= :submitted (:status command)))) (:pending s))]
    (and (< (count outstanding) (count (:pending s)))
         (ledger/reclamation (:ledger s) (map second (:rows p))
                             (protected-for-plan (assoc s :pending outstanding) p)))))


(defn- settle-admission
  [s]
  (if-let [[request p] (when (= :ready (:status s))
                         (first (filter (fn [[_ p]] (= :waiting-budget (:status p))) (:pending s))))]
    (let [protected (protected-for-plan (update s :pending dissoc request) p)
          victims (ledger/reclamation (:ledger s) (map second (:rows p)) protected)]
      (cond
        (seq victims) (start-reclaim s request p victims)
        (some? victims) (reserve-dispatch s request nil p)
        :else [s {:facts [] :effects []}]))
    [s {:facts [] :effects []}]))


(defn- fits-correlation?
  [admission c]
  (when-let [size (payload-bytes (select-keys c [:dao.nao.wgpu/id :dao.nao.wgpu/attempt
                                                 :dao.nao.wgpu/slot :dao.nao.wgpu/surface]))]
    (<= size (- (:max-fact-bytes admission) envelope-bytes))))


(defn- admit-command
  [s c request digest held]
  (check! (and (< (count (:pending s)) (:max-in-flight s))
               (not-any? #(#{:reserved :reclaiming :waiting-budget :dispatched :unknown} (:status %)) (vals (:pending s)))) :busy)
  (let [{:keys [rows children program] :as p} (assoc (plan s c) :command-bytes held)
        pending-bytes (reduce word/add held (keep :command-bytes (vals (:pending s))))
        current-children (into {} (map (fn [[id xs]] [id (set xs)])) (:backing-children s))
        next-children (merge-with into current-children children)
        metadata (if (or (not= current-children next-children)
                         (and program (not= (get (:programs s) (first program)) (second program))))
                   (let [next-programs (cond-> (:programs s) program (assoc (first program) (second program)))]
                     (bytes/length (jing/canonical-bytes [next-programs next-children])))
                   0)]
    (check! (word/<=? pending-bytes (word/from-number
                                      (get-in s [:options :max-held-command-bytes] (* 128 ledger/mib)))) :capacity)
    (check! (<= metadata (get-in s [:options :max-metadata-bytes] (* 32 ledger/mib))) :capacity)
    (check! (<= (+ (count (get-in s [:ledger :entries])) (count rows)) (:max-resources s)) :capacity)
    (check! (word/<=? (:upload-bytes p) (word/from-number command/blob-max)) :capacity)
    (when (:upload-key p)
      (check! (< (count (filter :upload-key (vals (:pending s)))) ledger/transient-cap) :busy))
    (let [victims (ledger/reclamation (:ledger s) (map second rows) (protected-for-plan s p))]
      (cond
        (seq victims) (start-reclaim (remember s request digest) request p victims)
        (some? victims) (reserve-dispatch s request digest p)
        (after-certified-retirement s p)
        (if (and (:presentation p) (:synchronous-presentation? (:options s)))
          (check! false :busy)
          [(assoc-in (remember s request digest) [:pending request] (assoc p :status :waiting-budget))
           (output :dao.stream/ok [] [])])
        :else (check! false :capacity)))))


(defn- refusal
  [s request reason]
  (output :dao.stream/ok [(fact s :dao.nao.wgpu/refused request {:dao.nao.wgpu/reason reason})] []))


(defn- remember-refusals
  [s facts]
  (reduce (fn [s f]
            (let [request (:dao.nao.wgpu/request f)]
              (if (and (= :dao.nao.wgpu/refused (:dao.nao.wgpu/event f))
                       (contains? (:requests s) request))
                (assoc-in s [:requests request :refusals] [f])
                s)))
          s facts))


(defn append!
  "Return [state outcome]. Refused valid requests consume their ingress identity
   and retain only the digest and refusal. Resource state stays untouched."
  [s c]
  (let [request (:dao.nao.wgpu/request c)]
    (cond
      (= :closed (:status s)) [s (output :dao.stream/closed [] [])]
      (not= :ready (:status s)) [s (assoc (output :dao.stream/full [] []) :dao.stream/retry? true)]
      ;; Gate before normalization, stale handling, and deduplication: no
      ;; ingress path may produce facts whose correlation cannot fit.
      (and (contains? (:options s) :admission)
           (let [admission (get-in s [:options :admission])]
             (not (and (valid-admission? admission) (map? c) (fits-correlation? admission c)))))
      [s (output :dao.stream/invalid-value [] [])]

      :else
      (try
        (let [c (command/normalize c)
              encoded (command/canonical-bytes c)
              digest (jing/blake3-bytes encoded)
              recorded (get-in s [:requests request])]
          (cond
            (not= (:epoch s) (:dao.nao.wgpu/epoch c)) [s (refusal s request :stale)]
            recorded (if (= digest (:digest recorded))
                       [s (assoc (output :dao.stream/ok (get recorded :refusals []) []) :duplicate? true)]
                       [s (refusal s request :validation)])
            (not (pos? (word/compare request (:last-request s)))) [s (refusal s request :stale)]
            :else
            (try
              (admit-command s c request digest (word/from-number (bytes/length encoded)))
              (catch #?(:cljd Object :cljs :default :default Exception) e
                (case (get (ex-data e) :reason :invalid)
                  :invalid [s (output :dao.stream/invalid-value [] [])]
                  :busy [s (assoc (output :dao.stream/full [] []) :dao.stream/retry? true)]
                  (let [out (refusal s request (:reason (ex-data e)))]
                    [(remember-refusals (remember s request digest) (:facts out)) out]))))))
        (catch #?(:cljd Object :cljs :default :default Exception) _
          [s (output :dao.stream/invalid-value [] [])])))))


(defn append-command!
  "Shared stream ingress while a host device is opening or available."
  [s available? value]
  (cond
    (= :closed (:status s)) [s (output :dao.stream/closed [] [])]
    (not (map? value)) [s (output :dao.stream/invalid-value [] [])]
    :else (let [c (ingress-command s value)]
            (cond
              available? (append! s c)
              (command/valid? c) [s (assoc (output :dao.stream/full [] []) :dao.stream/retry? true)]
              :else [s (output :dao.stream/invalid-value [] [])]))))


(defn destruction-evidence
  [state {:keys [request scope backing child]} result]
  (assoc (correlation state request nil) :dao.nao.wgpu/epoch (:epoch scope)
         :dao.nao.wgpu/event result :backing backing :child child))


(defn teardown-evidence
  [state {:keys [epoch scope]} result]
  (assoc (correlation state nil nil) :dao.nao.wgpu/epoch epoch
         :dao.nao.wgpu/event :teardown-result :scope scope :result result))


(defn- release-claims
  [claims request writes]
  (reduce (fn [claims backing]
            (if (= request (get claims backing)) (dissoc claims backing) claims))
          claims (keys writes)))


(defn- publish
  [s request {:keys [put release program surface writes retire children]}]
  (let [[id backing desc] put
        [program-id specification] program
        [slot generation config] surface]
    (cond-> (reduce-kv (fn [s backing revision]
                         (assoc-in s [:backings backing :revision] revision))
                       (update s :writer-claims release-claims request writes) writes)
      (seq children) (update :backing-children
                             (fn [prior]
                               (reduce-kv (fn [prior backing views]
                                            (update prior backing (fn [existing]
                                                                    (vec (sort-by (juxt first pr-str) (into (set existing) views))))))
                                          prior children)))
      put (-> (assoc-in [:resources id] backing)
              (assoc-in [:backings backing] desc)
              (update :evicted dissoc id))
      release (update :resources dissoc release)
      retire (update :retirement (fnil conj #{}) retire)
      program (assoc-in [:programs program-id] specification)
      surface (assoc-in [:surface-generations slot] generation)
      config (assoc-in [:surfaces slot] config)
      (and surface (nil? config)) (update :surfaces dissoc slot))))


(defn- allocation-order
  [s id]
  (let [[lo hi] (get-in s [:ledger :entries id :alloc-seq])] [hi lo]))


(defn- schedule-destruction
  [s]
  (if (not= :ready (:status s))
    [s []]
    (reduce (fn [[state effects] backing]
              (let [child (first (get-in state [:backing-children backing]))
                    request (get-in state [:destroy-work backing])]
                (if (or (contains? (:destroy-inflight state) backing)
                        (and child (or (contains? (:child-destruction state) child)
                                       (contains? (:failed-children state) child))))
                  [state effects]
                  [(cond-> (assoc-in state [:destroy-inflight backing] child)
                     child (assoc-in [:child-destruction child] backing))
                   (conj effects {:effect :destroy :backing backing :request request :child child
                                  :scope {:epoch (:epoch s)
                                          :kind (cond child :child
                                                      (= :surface (first backing)) :surface
                                                      :else :backing)}})])))
            [s []] (sort-by #(allocation-order s %) (keys (:destroy-work s))))))


(defn- reap
  [s]
  (let [pinned (protected-backings s)
        eligible? (fn [backing]
                    (let [lease (get-in s [:backings backing :lease])]
                      (and (not (contains? pinned backing))
                           (or (nil? lease) (get-in s [:leases lease :fenced?])))))
        transient (into #{} (keep (fn [[id {:keys [transient? last-used-frame phase]}]]
                                    (when (and transient? (= phase :live)
                                               (word/<=? [4 0] (word/sub (:encode-count s) last-used-frame)))
                                      id)))
                        (get-in s [:ledger :entries]))]
    (reduce (fn [state id]
              (cond-> (-> state (update :retirement disj id)
                          (assoc-in [:destroy-work id] nil))
                (= :live (get-in state [:ledger :entries id :phase]))
                (update :ledger ledger/quarantine id)))
            s (filter eligible? (into transient (:retirement s))))))


(defn- retire-readback-staging
  [s request]
  (let [backing [:readback request]]
    (-> s (update :ledger ledger/quarantine backing)
        (assoc-in [:destroy-work backing] nil)
        (update :pending dissoc request))))


(defn- settle-readback
  [s request]
  (let [{:keys [readback readback-evidence readback-blockers status retired? cancelled? delivered?]}
        (get-in s [:pending request])
        ready? (= :dao.nao.wgpu/readback-ready (:dao.nao.wgpu/event readback-evidence))
        deliver? (and retired? readback-evidence (not cancelled?) (not delivered?)
                      (not (contains? readback-blockers :delivery))
                      (or (not ready?) (and (= :submitted status) (empty? readback-blockers))))]
    [(cond
       (and readback retired? (empty? readback-blockers)
            (or deliver? delivered? cancelled? (= :failed status)))
       (retire-readback-staging s request)
       deliver? (assoc-in s [:pending request :delivered?] true)
       :else s)
     (if deliver? [(merge readback-evidence (dissoc readback :length))] [])]))


(defn- settle-prefix
  [s]
  (loop [s s readbacks []]
    (if (= (:prefix s) (:certified-prefix s))
      [s readbacks]
      (let [sequence (word/add (:prefix s) word/one)
            request (get-in s [:queue sequence])
            p (get-in s [:pending request])]
        (if (and p (#{:submitted :failed} (:status p)))
          (let [s (-> s (assoc :prefix sequence)
                      (update :queue dissoc sequence)
                      (update :pending dissoc request))]
            (recur (if (or (:readback p) (contains? (set (vals (:surface-credits s))) request))
                     (assoc-in s [:pending request] (assoc (dissoc p :upload-key :command :command-bytes)
                                                           :attempt (get-in p [:command :dao.nao.wgpu/attempt])
                                                           :pins #{} :rows [] :retired? true))
                     s)
                   (cond-> readbacks (:readback p) (conj request))))
          [s readbacks])))))


(defn- failed-writes
  [s request {:keys [writes put upload-key atlas rows readback provider-backing status]}]
  (let [unpublished (when (not= :submitted status)
                      (into #{} (keep (fn [[id]]
                                        (when (and (not= provider-backing id)
                                                   (not (and readback (= [:readback request] id))))
                                          id))) rows))
        s (reduce (fn [s backing]
                    (assoc-in s [:backings backing :unreadable?] true)) s (keys writes))]
    (cond-> (-> s (update :writer-claims release-claims request writes)
                (update :retirement (fnil into #{}) unpublished)
                (update :ledger (fn [l] (reduce ledger/quarantine l unpublished)))
                (update :surface-credits #(into {} (remove (fn [[_ r]] (= r request))) %)))
      put (-> (assoc-in [:backings (second put)] (assoc (nth put 2) :unreadable? true))
              (update :retirement (fnil conj #{}) (second put))
              (update :resources (fn [resources]
                                   (if (= (second put) (get resources (first put)))
                                     (dissoc resources (first put)) resources))))
      upload-key (update :retirement (fnil conj #{}) upload-key)
      atlas (assoc :status :lost))))


(defn- cancel-reservation
  [s request p realized]
  (-> (reduce (fn [state [id]]
                (let [state (update state :ledger ledger/issue id)]
                  (if (contains? realized id)
                    (-> state (update :ledger ledger/quarantine-create id)
                        (assoc-in [:destroy-work id] nil))
                    (update state :ledger ledger/cancel-create id))))
              s (:rows p))

      (update :pending dissoc request)
      (update :writer-claims release-claims request (:writes p))
      (update :surface-credits dissoc (get-in p [:presentation :slot]))))


(defn- rejected-reservation
  [s request p refusal realized]
  (let [atlas (:atlas p)
        successors (when atlas
                     (->> (:pending s)
                          (filter (fn [[_ other]]
                                    (and (= atlas (:atlas other))
                                         (= :waiting-atlas (:status other)))))
                          (sort-by (fn [[[lo hi]]] [hi lo]))))
        released (reduce (fn [state [r plan]] (cancel-reservation state r plan #{}))
                         (cancel-reservation s request p realized) successors)
        [released effects] (release-lease-backing released (:lease p) (second (:put p)))]
    [released (into [refusal] (map (fn [[r _]]
                                     (fact s :dao.nao.wgpu/refused r
                                           {:dao.nao.wgpu/reason :stale}))) successors) effects]))


(defn- settle-isolated-leases
  [s epoch]
  (let [leases (get-in s [:isolated epoch :leases])
        ready (sort-by pr-str (keep (fn [[lease entry]] (when (:fenced? entry) lease)) leases))
        waiting (apply dissoc leases ready)]
    [(if (seq waiting)
       (assoc-in s [:isolated epoch] {:torn-down? true :leases waiting})
       (update s :isolated dissoc epoch))
     {:facts [] :effects (mapv (fn [lease] {:effect :return-lease :lease lease :epoch epoch}) ready)}]))


(defn- teardown-step
  [s]
  (when-let [scope (first (get-in s [:cleanup :remaining]))]
    {:effect :teardown :epoch (:epoch s) :scope scope}))


(defn- begin-teardown
  [s]
  (let [slots (into #{} (keep (fn [[kind slot]] (when (= :surface kind) slot)))
                    (keys (get-in s [:ledger :entries])))
        scopes (mapv (fn [slot] [:canvas slot]) (sort-by pr-str slots))]
    (assoc s :cleanup {:remaining (conj scopes [:device]) :results {}})))


(defn event
  "Apply explicitly supplied evidence. Duplicate/stale evidence is inert.
   :destroyed is local proof, separate from the stream's public fact family."
  [s {device :dao.nao.wgpu/device epoch :dao.nao.wgpu/epoch request :dao.nao.wgpu/request sequence :dao.nao.wgpu/sequence
      kind :dao.nao.wgpu/event :as f}]
  (let [p (get-in s [:pending request])
        correlated? (and p (some? sequence) (= sequence (:sequence p)))
        accepted? (= :submitted (:status p))]
    (cond
      (not= device (:device s)) [s {:facts [] :effects []}]
      (and (= :dao.nao.wgpu/ready kind) (= :lost (:status s))
           (word/u32? epoch) (> epoch (:epoch s)))
      [(assoc (open device epoch (:options s)) :isolated
              (cond-> (:isolated s {}) (not (:torn-down? s)) (assoc (:epoch s) (dissoc s :isolated))))
       {:facts [f] :effects []}]
      (and (= :teardown-result kind) (get-in s [:isolated epoch :cleanup]))
      (let [[owner out] (event (get-in s [:isolated epoch]) f)
            remaining (if (:torn-down? owner) (get-in owner [:isolated epoch]) owner)]
        [(if remaining
           (assoc-in s [:isolated epoch] remaining)
           (update s :isolated dissoc epoch))
         out])
      (and (= :teardown-proven kind) (contains? (:isolated s) epoch))
      (settle-isolated-leases s epoch)
      (and (= :teardown-proven kind) (= epoch (:epoch s))
           (#{:lost :closed} (:status s)) (not (:torn-down? s)))
      (settle-isolated-leases
        (assoc (open device epoch (:options s)) :status (:status s) :torn-down? true
               :isolated (assoc (:isolated s {}) epoch (dissoc s :isolated)))
        epoch)
      (and (= :provider-fence kind) (get-in s [:isolated epoch :leases (:lease f)]))
      (let [settled (assoc-in s [:isolated epoch :leases (:lease f) :fenced?] true)]
        (if (get-in s [:isolated epoch :torn-down?])
          (settle-isolated-leases settled epoch)
          [settled {:facts [] :effects []}]))
      (not= epoch (:epoch s)) [s {:facts [] :effects []}]
      (and (not= :ready (:status s))
           (not (#{:teardown-result :provider-fence :dao.nao.wgpu/closed} kind)))
      [s {:facts [] :effects []}]
      :else
      (let [[next facts effects]
            (case kind
              :dao.nao.wgpu/refused
              (if (= :reserved (:status p))
                (rejected-reservation s request p (dissoc f :realized) (:realized f))
                [s [] []])
              :surface-outdated
              (let [{:keys [slot backing generation attempt milestone] :as use} (:surface-use p)]
                (if (and (= :reserved (:status p)) use (= use (:surface-use f))
                         (= backing (get-in s [:surfaces slot :backing])))
                  (let [outdated (if (:presentation p)
                                   (fact s :dao.nao.wgpu/presented request
                                         {:dao.nao.wgpu/surface slot :dao.nao.wgpu/generation generation
                                          :dao.nao.wgpu/attempt attempt :dao.nao.wgpu/result :outdated
                                          :dao.nao.wgpu/milestone milestone})
                                   (fact s :dao.nao.wgpu/refused request
                                         {:dao.nao.wgpu/reason :stale :dao.nao.wgpu/detail :outdated}))
                        [released facts effects] (rejected-reservation s request p outdated (:realized f))]
                    [(-> released
                         (update :retirement (fnil conj #{}) backing)
                         (update :surfaces dissoc slot))
                     facts effects])
                  [s [] []]))
              :drain-failed
              (if (= :waiting-budget (:status p))
                [(update s :pending dissoc request)
                 [(fact s :dao.nao.wgpu/refused request {:dao.nao.wgpu/reason :capacity})] []]
                [s [] []])
              :dao.nao.wgpu/dispatched
              (if (and (= :reserved (:status p)) (word/pair? sequence)
                       (= sequence (word/add (:last-sequence s) word/one)))
                [(-> s (assoc :last-sequence sequence)
                     (assoc-in [:pending request] (assoc p :sequence sequence :status :dispatched))
                     (assoc-in [:queue sequence] request)
                     (update :ledger #(reduce (fn [l [id]] (ledger/issue l id)) % (:rows p)))) [f] []]
                [s [] []])
              (:dao.nao.wgpu/acceptance-unknown :transport-error)
              (if (and correlated? (= :dispatched (:status p)))
                [(assoc-in s [:pending request :status] :unknown)
                 [(assoc f :dao.nao.wgpu/event :dao.nao.wgpu/acceptance-unknown)] []] [s [] []])
              :dao.nao.wgpu/submitted
              (if (and correlated? (#{:dispatched :unknown} (:status p)))
                [(-> s (update :ledger #(reduce (fn [l [id]] (ledger/realize l id)) % (:rows p)))
                     (assoc-in [:pending request :status] :submitted)
                     (cond-> (:readback p)
                       (update-in [:pending request :readback-blockers] (fnil conj #{}) :unmap))
                     (publish request p)) [f] []] [s [] []])
              :dao.nao.wgpu/diagnostic
              (if (and correlated? (= :dispatched (:status p)))
                [s [f] []]
                [s [] []])
              :dao.nao.wgpu/execution-failed
              (if (and correlated? (#{:dispatched :unknown :submitted} (:status p)))
                [(-> s
                     (update :ledger #(reduce (fn [l [id]]
                                                (if (= :pending-create (get-in l [:entries id :phase]))
                                                  (ledger/realize l id) l)) % (:rows p)))
                     (assoc-in [:pending request :status] :failed)
                     (failed-writes request p))
                 (cond-> [f] (:atlas p)
                         (conj (fact s :dao.nao.wgpu/lost request {:dao.nao.wgpu/reason :validation})))
                 []]
                [s [] []])
              :dao.nao.wgpu/completed
              (if (and (word/pair? sequence)
                       (pos? (word/compare sequence (:certified-prefix s)))
                       (or (word/<=? sequence (:last-sequence s))
                           (and (some #(= :reserved (:status %)) (vals (:pending s)))
                                (= sequence (word/add (:last-sequence s) word/one)))))
                [(assoc s :certified-prefix sequence) [f] []] [s [] []])
              (:dao.nao.wgpu/readback-ready :dao.nao.wgpu/readback-failed)
              (let [descriptor (:readback p)
                    data (:dao.nao.wgpu/data f)
                    success? (= kind :dao.nao.wgpu/readback-ready)]
                (if (and correlated? descriptor (not (:readback-evidence p))
                         (or (not success?)
                             (and (not= :failed (:status p))
                                  (string? data) (<= (count data) (* 2 command/blob-max))
                                  (= (:length descriptor) (word/from-number (data-length data)))
                                  #?(:cljd
                                     ;; Dart's repeated four-character group overflows
                                     ;; the regexp stack on full-frame readbacks.
                                     (and (zero? (rem (count data) 4))
                                          (boolean (re-matches #"^[A-Za-z0-9+/]*={0,2}$" data)))
                                     :default (base64/text? data)))))
                  [(assoc-in s [:pending request :readback-evidence] f) [] []]
                  [s [] []]))
              :dao.nao.wgpu/presented
              (let [{:keys [slot generation]} (:presentation p)
                    attempt (if (:retired? p) (:attempt p) (get-in p [:command :dao.nao.wgpu/attempt]))]
                (cond
                  (not (and correlated? slot
                            (= request (get-in s [:surface-credits slot]))
                            (= attempt (:dao.nao.wgpu/attempt f)) (= slot (:dao.nao.wgpu/surface f))
                            (= generation (:dao.nao.wgpu/generation f))))
                  [s [] []]
                  (not accepted?)
                  (if (:presentation-evidence p) [s [] []]
                      [(assoc-in s [:pending request :presentation-evidence] f) [] []])
                  :else
                  [(cond-> (update s :surface-credits dissoc slot)
                     (:retired? p) (update :pending dissoc request)
                     (= :outdated (:dao.nao.wgpu/result f))
                     (-> (update :retirement (fnil conj #{}) (get-in s [:surfaces slot :backing]))
                         (update :surfaces dissoc slot)))
                   [f] []]))
              :facts-gap (if (= :ready (:status s))
                           [(assoc s :status :lost)
                            [(fact s :dao.nao.wgpu/lost nil {:dao.nao.wgpu/reason :gap})]
                            []]
                           [s [] []])
              :dao.nao.wgpu/lost (if (= :ready (:status s))
                                   [(assoc s :status :lost) [f] []]
                                   [s [] []])
              :dao.nao.wgpu/closed (if (not= :closed (:status s))
                                     [(assoc s :status :closed) [f] []]
                                     [s [] []])
              :teardown-result
              (let [{:keys [scope result]} f]
                (if (and scope (= scope (first (get-in s [:cleanup :remaining])))
                         (#{:ok :failed} result))
                  [(-> s (update-in [:cleanup :remaining] subvec 1)
                       (assoc-in [:cleanup :results scope] result)) [] []]
                  [s [] []]))
              :provider-fence
              (if-let [lease (:lease f)]
                (if (get-in s [:leases lease])
                  [(assoc-in s [:leases lease :fenced?] true) [] []]
                  [s [] []])
                [s [] []])
              (:readback-unmap-failed :readback-delivery-failed)
              (if (and correlated? (:readback p))
                (let [blocker (if (= :readback-unmap-failed kind) :unmap :delivery)]
                  [(update-in s [:pending request :readback-blockers] (fnil conj #{}) blocker) [] []])
                [s [] []])
              (:readback-unmapped :readback-delivery-settled)
              (if (and correlated? (:readback p))
                (let [blocker (if (= :readback-unmapped kind) :unmap :delivery)]
                  [(update-in s [:pending request :readback-blockers] disj blocker) [] []])
                [s [] []])
              :readback-cancel
              (if (and p (:readback p) (not (:cancelled? p)))
                [(assoc-in s [:pending request :cancelled?] true)
                 [(fact s :dao.nao.wgpu/readback-failed request {:dao.nao.wgpu/reason :timeout})] []]
                [s [] []])
              :destroyed
              (let [id (:backing f)
                    child (:child f)
                    lease (get-in s [:backings id :lease])]
                (if (and (contains? (:destroy-inflight s) id)
                         (= child (get-in s [:destroy-inflight id]))
                         (= request (get-in s [:destroy-work id])))
                  (let [s (update s :destroy-inflight dissoc id)]
                    (if child
                      [(-> s (update :child-destruction dissoc child)
                           (update :backing-children
                                   (fn [children]
                                     (reduce-kv (fn [out backing entries]
                                                  (assoc out backing (filterv #(not= child %) entries)))
                                                {} children)))) [] []]
                      (let [s (-> s (update :ledger ledger/destroyed id)
                                  (update :backings dissoc id)
                                  (update :backing-children dissoc id)
                                  (update :destroy-work dissoc id))
                            [s effects] (release-lease-backing s lease id)
                            victims (disj (:victims p) id)]
                        (cond
                          (not (contains? (:victims p) id)) [s [] effects]
                          (seq victims) [(assoc-in s [:pending request :victims] victims) [] effects]
                          :else (let [[s out] (reserve-dispatch s request nil (dissoc p :victims))]
                                  [s [] (into effects (:effects out))])))))
                  [s [] []]))
              :destroy-failed
              (let [id (:backing f)
                    child (:child f)]
                (if (and (contains? (:destroy-inflight s) id)
                         (= child (get-in s [:destroy-inflight id]))
                         (= request (get-in s [:destroy-work id])))
                  [(cond-> (-> s (update :destroy-inflight dissoc id) (update :destroy-work dissoc id))
                     child (-> (update :child-destruction dissoc child)
                               (update :failed-children (fnil conj #{}) child))
                     request (update :pending dissoc request))
                   (cond-> [] request (conj (fact s :dao.nao.wgpu/execution-failed request
                                                  {:dao.nao.wgpu/reason :internal}))) []]
                  [s [] []]))
              [s [] []])
            closing? (and (= :ready (:status s)) (#{:lost :closed} (:status next)))
            next (cond-> next closing? begin-teardown)
            cleanup-progress? (or closing? (and (= :teardown-result kind) (not (identical? s next))))
            cleanup-proof? (and cleanup-progress? (empty? (get-in next [:cleanup :remaining]))
                                (every? #{:ok} (vals (get-in next [:cleanup :results]))))
            cleanup-effect (when cleanup-progress? (teardown-step next))
            effects (cond-> effects cleanup-effect (conj cleanup-effect))
            next (remember-refusals next facts)
            active-change? (and (not (identical? s next)) (= :ready (:status next)))
            [next retired-readbacks] (if active-change? (settle-prefix next) [next []])
            readbacks (cond-> retired-readbacks
                        (and active-change? (:readback p) (:retired? p)) (conj request))
            [next readback-facts] (reduce (fn [[state facts] request]
                                            (let [[state delivered] (settle-readback state request)]
                                              [state (into facts delivered)]))
                                          [next []] readbacks)
            [next retire-effects] (schedule-destruction (cond-> next active-change? reap))
            [next admission] (settle-admission next)
            [next dispatch-effects] (settle-atlas next)
            deferred (cond
                       cleanup-proof? [(fact next :teardown-proven nil {})]
                       (#{:dao.nao.wgpu/submitted :dao.nao.wgpu/completed :dao.nao.wgpu/execution-failed} kind)
                       (keep (fn [[_ p]]
                               (when (= :submitted (:status p)) (:presentation-evidence p)))
                             (sort-by (fn [[[lo hi]]] [hi lo]) (:pending next))))]
        (reduce (fn [[s out] f]
                  (let [[s reply] (event s f)]
                    [s (-> out (update :facts into (:facts reply))
                           (update :effects into (:effects reply)))]))
                [next {:facts (into (into facts readback-facts) (:facts admission))
                       :effects (into (into (into effects retire-effects) (:effects admission))
                                      dispatch-effects)}]
                deferred)))))
