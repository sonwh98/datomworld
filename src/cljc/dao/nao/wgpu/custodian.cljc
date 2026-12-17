(ns dao.nao.wgpu.custodian
  "Single-writer admission and evidence transitions for one device stream."
  (:require [clojure.set :as set]
            [dao.host.bytes :as bytes]
            [dao.host.hash :as hash]
            [dao.nao.wgpu.ledger :as ledger]
            [dao.nao.wgpu.schema :as schema]
            [dao.nao.wgpu.word :as word]))


(defn- check!
  [condition message]
  (word/check! condition :validation message))


(defn- capacity!
  [condition message]
  (word/check! condition :capacity message))


(defn- stale!
  [condition message]
  (word/check! condition :stale message))


(defn open
  "Start a ready epoch using explicit, lower negotiated limits. Surface binding
   tokens map to a trusted backing count and actual presentation milestone."
  ([epoch] (open epoch {}))
  ([epoch options]
   (check! (and (word/u32? epoch) (pos? epoch)) "Invalid epoch")
   {:epoch epoch :phase :ready :options options :ledger (ledger/open (:budgets options))
    :metadata-bytes 0
    :last-request word/zero :last-id word/zero :frame word/zero :prefix word/zero
    :sequence-floor word/zero :seen-sequences #{}
    :surfaces {} :surface-generations {} :objects {} :revisions {} :pending {}
    :atlases {} :readbacks {} :leases {} :isolated {} :append nil}))


(defn reply
  [batch facts]
  (assoc (select-keys batch [schema/version-key :epoch :queue :request :surface :generation])
         :facts facts :blobs []))


(defn- initiating-code
  [batch]
  (let [cmds (:commands batch)
        tag (if (some #(= [:submit] %) cmds)
              :submit (or (ffirst cmds) (ffirst (:definitions batch))))]
    (get schema/opcodes tag 80)))


(defn- rejection
  [batch reason detail]
  (reply batch [[:rejected (initiating-code batch) reason] [:diagnostic reason detail]]))


(defn- resource
  [objects id kinds]
  (let [entry (get objects id)]
    (check! (and (= :live (:status entry)) (or (nil? kinds) (contains? kinds (:kind entry))))
            "Unknown, unavailable or mistyped resource")
    entry))


(defn- closure
  [objects roots]
  (loop [pending (seq roots) visited #{}]
    (if-let [id (first pending)]
      (if (contains? visited id)
        (recur (next pending) visited)
        (recur (concat (next pending) (:deps (resource objects id nil))) (conj visited id)))
      visited)))


(defn- dependencies
  [[op _ a b c d e]]
  (case op
    :view [a]
    :pipeline-layout a
    :bind-group (into [a] (map (comp second second) b))
    :render-pipeline (into [a (first c)] (concat d (when e [(ffirst e)])))
    :compute-pipeline [a (first c)]
    []))


(defn- digest
  [octets]
  (bytes/to-vector (hash/blake3-bytes (bytes/from-vector octets))))


(defn- module-entry!
  [s objects stage [id entry constants]]
  (let [module (resource objects id #{:shader-module})
        digest (get-in module [:record 2])]
    (when (contains? (:options s) :shader-interfaces)
      (let [interface (get-in s [:options :shader-interfaces digest stage entry])]
        (check! (and interface (every? (:constants interface #{}) (map first constants)))
                "Shader entry or specialization disagrees with pinned reflection")))
    module))


(defn- feature?
  [s feature]
  (contains? (get-in s [:options :features] #{:prefix}) feature))


(defn- check-texture!
  [s w h layers mips samples format usage]
  (let [dimension (min 8192 (get-in s [:options :dimension-max] 8192))
        layers-max (min 256 (get-in s [:options :layers-max] 256))
        compressed? (contains? #{:bc1-rgba-unorm :bc3-rgba-unorm} format)]
    (check! (and (<= 1 w dimension) (<= 1 h dimension) (<= 1 layers layers-max)
                 (<= 1 mips (ledger/mip-count w h)) (pos? usage)) "Invalid texture limits or usage")
    (when compressed?
      (word/check! (feature? s :bc) :unsupported "BC feature unavailable")
      (check! (and (= samples 1) (< usage 8)) "Invalid compressed texture usage"))
    (when (= 4 samples)
      (check! (and (= 1 mips layers) (= usage 16)) "Invalid multisampled texture usage"))))


(defn- dependencies!
  [objects ids kinds]
  (doseq [id ids] (resource objects id kinds)))


(defn- binding-entries!
  [s objects layout-id entries]
  (let [declared (get-in (resource objects layout-id #{:bind-group-layout}) [:record 2])]
    (check! (= (mapv first declared) (mapv first entries)) "Bind group does not cover layout")
    (doseq [[[binding _ [kind parameter min-size]] [_ [actual id offset size]]]
            (map vector declared entries)]
      (check! (= kind actual) (str "Mismatched binding " binding))
      (case kind
        (:uniform :storage :read-only-storage)
        (let [[_ _ capacity usage] (:record (resource objects id #{:buffer}))
              use (if (= kind :uniform) :uniform :storage)
              align (get-in s [:options (if (= kind :uniform) :uniform-align :storage-align)] 256)]
          (check! (and (schema/includes? :buffer-use usage use)
                       (zero? (mod (first offset) align)) (not (word/zero? size))
                       (word/<=? min-size size) (word/<=? (word/add offset size) capacity))
                  "Invalid binding range or usage"))
        :sampler
        (let [compare-fn (peek (:record (resource objects id #{:sampler})))]
          (check! (= (= parameter :comparison) (some? compare-fn)) "Sampler comparison mismatch"))
        (:texture :storage-texture) (resource objects id #{:view})
        :externalTexture (resource objects id #{:import})))))


(defn- descriptor-record
  [[op :as record]]
  (case op
    :compute-pipeline (conj (subvec record 0 4) (subvec record 4 7))
    :render-pipeline
    (let [fragment (get record 8)]
      (into (conj (subvec record 0 4) (subvec record 4 7) (get record 7)
                  (when fragment [(subvec fragment 0 3) (get fragment 3)]))
            (subvec record 9)))
    :bind-group-layout (update record 2 #(mapv (fn [row] (conj (subvec row 0 2) (subvec row 2))) %))
    :bind-group (update record 3 #(mapv (fn [row] [(first row) (subvec row 1)]) %))
    record))


(defn- define-object
  [s objects wire-record]
  (let [[op id a b c d e f g h :as record] (descriptor-record wire-record)
        deps (dependencies record)
        estimate
        (case op
          :buffer (do (check! (and (not (word/zero? a)) (pos? b)
                                   (word/<=? a [268435456 0])
                                   (word/<=? a (get-in s [:options :buffer-max] [268435456 0])))
                              "Invalid buffer capacity or usage")
                      a)
          :texture (do (check-texture! s a b c d e f g) (ledger/texture-bytes a b c d e f))
          :view (let [[_ _ _ _ layers mips _ format] (:record (resource objects a #{:texture}))]
                  (check! (and (pos? e) (pos? g) (<= (+ d e) mips) (<= (+ f g) layers)
                               (if (= b :2d) (= 1 g) true)
                               (if (contains? #{:cube :cube-array} b) (zero? (mod g 6)) true)
                               (or (= :all c) (= format :depth24plus-stencil8)
                                   (and (= c :depth-only) (= format :depth32float))))
                          "View range, dimension or aspect is incompatible")
                  nil)
          :sampler (do (check! (<= 0 g h) "Invalid sampler LOD range") nil)
          :shader-module (let [octets (schema/utf8 b)]
                           (check! (= a (digest octets)) "WGSL digest mismatch")
                           (when-let [trusted (get-in s [:options :trusted-modules])]
                             (word/check! (contains? trusted a) :unsupported "Untrusted shader module"))
                           (ledger/pipeline-bytes op (word/from-number (count octets))))
          :pipeline-layout (do (dependencies! objects a #{:bind-group-layout}) nil)
          :bind-group (do (binding-entries! s objects a b) nil)
          (:compute-pipeline :render-pipeline)
          (do
            (resource objects a #{:pipeline-layout})
            (module-entry! s objects (if (= op :render-pipeline) :vertex :compute) c)
            (when (= op :render-pipeline)
              (dependencies! objects d #{:vertex-layout})
              (let [attrs (mapcat #(get-in objects [% :record 4]) d)]
                (check! (and (<= (count attrs) 16)
                             (= (count attrs) (count (set (map first attrs)))))
                        "Pipeline vertex attribute limit or duplicate location"))
              (when e (module-entry! s objects :fragment (first e)))
              (check! (or (nil? g) (contains? #{:triangle-strip :line-strip} f)) "Index format on non-strip primitive"))
            (let [modules (distinct (cond-> [(first c)] (and (= op :render-pipeline) e) (conj (ffirst e))))
                  ;; Distinct content aliases can name the same module.
                  sources (set (map #(get-in objects [% :record 3]) modules))]
              (ledger/pipeline-bytes op (word/from-number (reduce + (map #(count (schema/utf8 %)) sources))))))
          :import (do (word/check! (feature? s :external-texture) :unsupported "Import feature unavailable")
                      (check! (and (not (word/zero? c)) (pos? d) (pos? e)) "Unknown import footprint or size")
                      c)
          nil)
        structural? (contains? #{:view :sampler :shader-module :bind-group-layout :pipeline-layout
                                 :bind-group :vertex-layout :render-pipeline :compute-pipeline} op)
        dependency-key (fn [dep] (or (get-in objects [dep :key]) [:allocation (:epoch s) dep]))
        key (when structural?
              ;; A structural key is compared by full value, including canonical
              ;; dependencies and shader bytes, before sharing a charge.
              (case op
                :view [op (dependency-key a) b c d e f g]
                :pipeline-layout [op (mapv dependency-key a)]
                :bind-group [op (dependency-key a)
                             (mapv (fn [[binding [kind dep & args]]]
                                     [binding (into [kind (dependency-key dep)] args)]) b)]
                :compute-pipeline [op (dependency-key a) b (assoc c 0 (dependency-key (first c)))]
                :render-pipeline (into [op (dependency-key a) b
                                        (assoc c 0 (dependency-key (first c)))
                                        (mapv dependency-key d)
                                        (when e (assoc-in e [0 0] (dependency-key (ffirst e))))]
                                       (subvec record 7))
                (into [op] (subvec record 2))))
        descriptor-key (digest (schema/descriptor-bytes wire-record #(get-in objects [% :descriptor-digest])))
        descriptor-digest (if structural? descriptor-key (digest (schema/allocation-bytes op (:epoch s) id)))
        backing (when estimate (if structural? [descriptor-digest key] id))
        classes (case op (:shader-module :render-pipeline :compute-pipeline) #{:pipeline}
                      :import #{:import} #{})]
    (check! (every? #(resource objects % nil) deps) "Missing dependency")
    {:id id :kind op :record record :deps deps :key key :descriptor-key descriptor-key :descriptor-digest descriptor-digest :backing backing :status :live
     :metadata-bytes (reduce (fn [n value] (+ n 32 (if (string? value) (* 2 (count value)) 0)))
                             0 (tree-seq vector? seq record))
     :charge (when estimate
               (assoc (ledger/charge estimate classes
                                     (get-in s [:options :footprints (if structural? descriptor-digest id)] word/zero))
                      :evictable? (not= :import op)))}))


(defn- buffer!
  [objects id offset size use alignment]
  (let [[_ _ capacity usage] (:record (resource objects id #{:buffer}))]
    (check! (and (schema/includes? :buffer-use usage use) (not (word/zero? size))
                 (zero? (mod (first offset) alignment)) (zero? (mod (first size) alignment))
                 (word/<=? (word/add offset size) capacity))
            "Invalid buffer range, usage or alignment")
    id))


(defn- intersects?
  [a a-size b b-size]
  (and (neg? (word/compare a (word/add b b-size))) (neg? (word/compare b (word/add a a-size)))))


(defn- mip-side
  [n mip]
  (max 1 (quot n (bit-shift-left 1 mip))))


(defn- texture-region!
  [objects [id mip x y layer aspect] [w h layers] use]
  (let [[_ _ width height depth mips samples format usage] (:record (resource objects id #{:texture}))]
    (check! (and (= 1 samples) (< mip mips) (schema/includes? :texture-use usage use)
                 (or (= :all aspect) (and (= :depth-only aspect) (= format :depth32float))))
            "Invalid texture copy source/destination")
    (let [width (mip-side width mip) height (mip-side height mip)
          [bw bh _] (ledger/block format)]
      (check! (and (pos? w) (pos? h) (pos? layers)
                   (<= (+ x w) width) (<= (+ y h) height) (<= (+ layer layers) depth)
                   (zero? (mod x bw)) (zero? (mod y bh))
                   (or (zero? (mod w bw)) (= (+ x w) width))
                   (or (zero? (mod h bh)) (= (+ y h) height)))
              "Invalid texture copy rectangle or block alignment"))
    format))


(defn- image-bytes
  [format [w h depth] pitch rows]
  (let [[bw bh size] (ledger/block format)
        row-size (* (ledger/ceil-div w bw) size)
        block-rows (ledger/ceil-div h bh)]
    (check! (and (<= row-size pitch) (zero? (mod pitch 256)) (<= block-rows rows))
            "Invalid buffer-image layout")
    (word/add (word/mul (word/from-number pitch)
                        (word/from-number (+ (* (dec depth) rows) (dec block-rows))))
              (word/from-number row-size))))


(defn- box-overlap?
  [a b extent]
  (every? true? (map (fn [x y n] (and (< x (+ y n)) (< y (+ x n))))
                     (subvec a 2 5) (subvec b 2 5) extent)))


(defn- transfer!
  [objects [op a b c d e :as cmd]]
  (case op
    :write-buffer [(buffer! objects a b (word/from-number (second c)) :copy-dst 4)]
    :copy-buffer (do
                   (check! (or (not= a c) (not (intersects? b e d e))) "Overlapping buffer copy")
                   [(buffer! objects a b e :copy-src 4) (buffer! objects c d e :copy-dst 4)])
    :write-texture
    (let [extent (subvec cmd 7 10) [_ _ _ _ _ _ _ _ _ _ pitch rows [_ n]] cmd
          format (texture-region! objects (subvec cmd 1 7) extent :copy-dst)]
      (check! (word/<=? (image-bytes format extent pitch rows) (word/from-number n)) "Texture upload exceeds blob")
      [a])
    :copy-texture
    (let [src (subvec cmd 1 7) dst (subvec cmd 7 13) extent (subvec cmd 13)
          sf (texture-region! objects src extent :copy-src) df (texture-region! objects dst extent :copy-dst)]
      (check! (and (= sf df) (not (and (= (subvec src 0 2) (subvec dst 0 2)) (box-overlap? src dst extent))))
              "Incompatible or overlapping texture copy")
      [a (first dst)])
    (:buffer-to-texture :texture-to-buffer)
    (let [to-texture? (= :buffer-to-texture op)
          image (if to-texture? (subvec cmd 5 11) (subvec cmd 1 7))
          [buffer offset pitch rows] (if to-texture? (subvec cmd 1 5) (subvec cmd 7 11))
          extent (subvec cmd 11)
          format (texture-region! objects image extent (if to-texture? :copy-dst :copy-src))]
      (check! (zero? (mod (first offset) (last (ledger/block format)))) "Invalid buffer-image offset")
      [(first image) (buffer! objects buffer offset (image-bytes format extent pitch rows)
                              (if to-texture? :copy-src :copy-dst) 1)])
    nil))


(defn- attachment
  [objects surface [tag id]]
  (if (= :surface tag)
    (do (check! surface "No configured current target")
        {:shape [(:width surface) (:height surface) 1 (:format surface)]})
    (let [[_ _ parent _ aspect mip mips _ layers] (:record (resource objects id #{:view}))
          [_ _ width height _ _ samples format usage] (:record (resource objects parent #{:texture}))]
      (check! (and (= 1 mips layers) (= :all aspect)
                   (schema/includes? :texture-use usage :render-attachment))
              "Invalid attachment view or usage")
      {:id id :parent parent :shape [(mip-side width mip) (mip-side height mip) samples format]})))


(defn- pass-state
  [objects surface [_ _ colors depth]]
  (let [colors* (mapv #(attachment objects surface (first %)) colors)
        resolves (mapv #(when-let [selector (peek %)] (attachment objects surface selector)) colors)
        depth* (when depth (attachment objects surface [:view (first depth)]))
        targets (cond-> colors* depth* (conj depth*))
        shapes (mapv :shape targets)
        [w h samples] (first shapes)]
    (check! (and (seq shapes) (every? #(= [w h samples] (subvec % 0 3)) shapes)) "Attachment extent or sample mismatch")
    (doseq [[source dest] (map vector colors* resolves) :when dest]
      (check! (and (= samples 4) (= [w h 1 (peek (:shape source))] (:shape dest))) "Resolve mismatch"))
    (let [parents (map #(or (:parent %) :surface) (concat targets (remove nil? resolves)))]
      (check! (= (count parents) (count (set parents))) "Aliased attachments"))
    (when depth
      (let [format (peek (:shape depth*))]
        (check! (contains? #{:depth32float :depth24plus-stencil8} format) "Non-depth attachment")
        (when (= :depth32float format)
          (check! (= [:load :store 0] (subvec depth 4)) "Stencil operands on depth-only attachment"))))
    (doseq [color colors*]
      (check! (not (contains? #{:depth32float :depth24plus-stencil8} (peek (:shape color)))) "Depth format in color slot"))
    {:kind :render :width w :height h :samples samples :formats (mapv (comp peek :shape) colors*)
     :depth-format (some-> depth* :shape peek)
     :ids (into #{} (keep :id) (concat targets resolves))}))


(defn- pipeline!
  [objects pass id]
  (let [{:keys [record]} (resource objects id (if (= :render (:kind pass)) #{:render-pipeline} #{:compute-pipeline}))]
    (when (= :render (:kind pass))
      (let [fragment (nth record 6) depth (nth record 11) samples (nth record 12)]
        (check! (and (= (:formats pass) (mapv first (second fragment)))
                     (= (:depth-format pass) (first depth))
                     (= (:samples pass) samples)) "Pipeline/attachment mismatch")))
    record))


(defn- group!
  [s objects id offsets]
  (let [[_ _ layout entries] (:record (resource objects id #{:bind-group}))
        declared (get-in objects [layout :record 2])
        dynamic (filter (fn [[_ _ [kind enabled?]]]
                          (and (contains? #{:uniform :storage :read-only-storage} kind) enabled?))
                        declared)
        entries (into {} entries)]
    (check! (= (count offsets) (count dynamic)) "Wrong dynamic offset count")
    (doseq [[offset [binding _ [kind]]] (map vector offsets dynamic)]
      (let [[_ id base size] (entries binding)
            alignment (get-in s [:options (if (= kind :uniform) :uniform-align :storage-align)] 256)
            capacity (get-in objects [id :record 2])]
        (check! (and (zero? (mod offset alignment))
                     (word/<=? (word/add (word/add base (word/from-number offset)) size) capacity))
                "Dynamic binding exceeds buffer")))
    layout))


(def ^:private attribute-size
  {:float32 4 :float32x2 8 :float32x3 12 :float32x4 16 :uint32 4
   :uint32x2 8 :uint32x4 16 :unorm8x4 4 :uint16x4 8 :sint32 4})


(defn- draw!
  [objects {:keys [pipeline groups vertices index]} [op count instances first-item base-or-instance first-instance]]
  (check! pipeline "Draw requires a pipeline")
  (let [layouts (get-in objects [(nth pipeline 2) :record 2])
        indexed? (= :draw-indexed op)]
    (check! (every? (fn [[slot layout]] (= layout (get groups slot))) (map-indexed vector layouts))
            "Missing or incompatible bind groups")
    (when indexed?
      (let [[fmt size] index
            width (if (= fmt :uint16) 2 4)
            strip? (contains? #{:triangle-strip :line-strip} (nth pipeline 7))]
        (check! (and index (or (not strip?) (= fmt (nth pipeline 8)))
                     (word/<=? (word/from-number (* width (+ first-item count))) size))
                "Index fetch exceeds binding or strip format disagrees")))
    (doseq [[slot layout] (map-indexed vector (nth pipeline 5))]
      (let [[_ _ stride mode attrs] (get-in objects [layout :record])
            size (get vertices slot)
            elements (if (= mode :instance)
                       (+ (if indexed? first-instance base-or-instance) instances)
                       (if indexed? 1 (+ first-item count)))
            limit (reduce (fn [end [_ offset fmt]]
                            (let [next (word/add offset (word/from-number (attribute-size fmt)))]
                              (if (word/<=? end next) next end)))
                          word/zero attrs)]
        (check! (and size (word/<=? (word/add (word/mul (word/from-number (max 0 (dec elements))) stride) limit) size))
                "Vertex fetch exceeds binding")))))


(defn- advance-command
  [s objects surface passes {:keys [pass] :as ctx} [op a b c d e f :as cmd]]
  (if-let [ids (transfer! objects cmd)]
    (update ctx :ids into ids)
    (case op
      :begin-render-pass (let [pass (pass-state objects surface (passes a))]
                           (-> ctx (assoc :pass pass) (update :ids into (:ids pass))))
      :begin-compute-pass (assoc ctx :pass {:kind :compute})
      :end-pass (assoc ctx :pass nil)
      :set-pipeline (-> ctx (assoc-in [:pass :pipeline] (pipeline! objects pass a))
                        (assoc-in [:pass :pipeline-id] a) (update :ids conj a))
      :set-bind-group (do (check! (< a 4) "Group slot limit")
                          (-> ctx (assoc-in [:pass :groups a] (group! s objects b c))
                              (assoc-in [:pass :group-ids a] b) (update :ids conj b)))
      :set-vertex-buffer (do (check! (< a 8) "Vertex slot limit")
                             (buffer! objects b c d :vertex 4)
                             (-> ctx (assoc-in [:pass :vertices a] d)
                                 (assoc-in [:pass :vertex-ids a] b) (update :ids conj b)))
      :set-index-buffer (do (buffer! objects a c d :index (if (= b :uint16) 2 4))
                            (-> ctx (assoc-in [:pass :index] [b d])
                                (assoc-in [:pass :index-id] a) (update :ids conj a)))
      :set-viewport (do (check! (and (<= 0 a) (<= 0 b) (pos? c) (pos? d)
                                     (<= (+ a c) (:width pass)) (<= (+ b d) (:height pass))
                                     (<= 0 e f 1)) "Invalid viewport")
                        ctx)
      :set-scissor (do (check! (and (<= (+ a c) (:width pass)) (<= (+ b d) (:height pass))) "Invalid scissor") ctx)
      (:draw :draw-indexed) (do (draw! objects pass cmd) ctx)
      :dispatch (do (check! (and (:pipeline pass) (every? #(<= 1 % 65535) [a b c])
                                 (every? (fn [[slot layout]] (= layout (get (:groups pass) slot)))
                                         (map-indexed vector (get-in objects [(nth (:pipeline pass) 2) :record 2]))))
                            "Invalid dispatch or missing compute state")
                    ctx)
      :readback
      (let [[_ source staging mip layer x y width height fmt stride] cmd
            format (texture-region! objects [source mip x y layer :all] [width height 1] :copy-src)
            [_ _ _ usage] (:record (resource objects staging #{:buffer}))]
        (check! (and (= fmt format) (schema/includes? :buffer-use usage :map-read)) "Readback format or staging usage mismatch")
        (buffer! objects staging word/zero (word/from-number (* height stride)) :copy-dst 4)
        (update ctx :ids into [source staging]))
      ctx)))


(defn- writable-binding-ids
  [objects group-id]
  (let [[_ _ layout-id entries] (get-in objects [group-id :record])
        layout (get-in objects [layout-id :record 2])]
    (keep (fn [[[_ [kind id]] [_ _ [_ access]]]]
            (case kind
              :storage id
              :storage-texture (when (contains? #{:write-only :read-write} access)
                                 (get-in objects [id :record 2]))
              nil))
          (map vector entries layout))))


(defn- command-accesses
  [objects before after subject [op a b c :as cmd]]
  (let [pass (if (= op :begin-render-pass) (:pass after) (:pass before))
        roots (:ids after)
        draw? (contains? #{:draw :draw-indexed} op)
        execute? (or draw? (= op :dispatch))
        group-ids (when execute?
                    (let [pipeline-layout (get-in pass [:pipeline 2])
                          group-count (count (get-in objects [pipeline-layout :record 2]))]
                      (mapv #(get-in pass [:group-ids %]) (range group-count))))
        attachment-ids (when (or draw? (contains? #{:begin-render-pass :end-pass} op)) (:ids pass))
        roots (into roots attachment-ids)
        roots (if execute?
                (cond-> (into (conj roots (:pipeline-id pass)) group-ids)
                  draw? (into (map #(get-in pass [:vertex-ids %]) (range (count (get-in pass [:pipeline 5])))))
                  (= op :draw-indexed) (conj (:index-id pass)))
                roots)
        roots (case op
                (:destroy :release) (conj roots subject)
                :import (conj roots a)
                roots)
        writes (case op
                 (:write-buffer :write-texture) [a]
                 :copy-buffer [c]
                 (:copy-texture :texture-to-buffer) [(nth cmd 7)]
                 :buffer-to-texture [(nth cmd 5)]
                 :readback [b]
                 [])
        writes (into (into writes (map #(get-in objects [% :record 2])) attachment-ids)
                     (mapcat #(writable-binding-ids objects %)) group-ids)]
    (reduce (fn [access id] (assoc access id true))
            (zipmap (closure objects roots) (repeat false)) writes)))


(defn- command-refs
  [s batch objects subject prove?]
  (let [passes (into {} (map (juxt second identity) (:passes batch)))
        surface (get-in s [:surfaces (:surface batch)])]
    (reduce-kv (fn [{:keys [pins uses use-count] :as ctx} index cmd]
                 (let [after (advance-command s objects surface passes (assoc ctx :ids #{}) cmd)
                       access (when prove? (command-accesses objects ctx after subject cmd))
                       expanded (+ use-count (count access))]
                   (capacity! (<= expanded 262144) "Expanded plan reference limit exceeded")
                   (assoc after :pins (into pins (if prove? (keys access) (:ids after)))
                          :use-count expanded
                          :uses (reduce-kv (fn [uses id write?] (update uses id (fnil conj []) [index write?]))
                                           uses (or access {})))))
               {:pins #{} :uses {} :use-count 0} (:commands batch))))


(defn- pinned-ids
  [s]
  (into (into (into #{} (keep :staging) (vals (:readbacks s))) (map :id) (vals (:atlases s)))
        (mapcat :pins) (vals (:pending s))))


(defn- surface-pending
  [s slot]
  (filter #(= slot (get-in % [:batch :surface])) (vals (:pending s))))


(defn- surface-busy?
  [s slot]
  (seq (surface-pending s slot)))


(defn- children
  [objects id]
  (keep (fn [[other e]] (when (some #{id} (:deps e)) other)) objects))


(defn- revision-writes
  [s pins commands claims]
  (let [required (into #{} (filter (:revisions s)) pins)
        active (into #{} (mapcat (comp keys :revision-writes)) (vals (:pending s)))]
    (check! (and (vector? claims) (<= (count claims) 65536)
                 (= required (into #{} (map first) claims))) "Missing or extraneous revision claims")
    (let [result (reduce (fn [{:keys [writes ends] :as result} [id expected next from to]]
                           (check! (and (word/u32? from) (word/u32? to) (<= from to) (< to (count commands))
                                        (<= (get ends id 0) from)) "Invalid revision interval")
                           (stale! (and (not (contains? active id)) (word/pair? expected)
                                        (= expected (get writes id (get-in s [:revisions id]))))
                                   "Revision is stale or has an unsettled writer")
                           (when next
                             (check! (= next (word/add expected word/one)) "Revision successor must be consecutive")
                             (capacity! (not-any? #(contains? (:pins %) id) (vals (:pending s)))
                                        "Revision still has accepted or pending readers"))
                           (cond-> (assoc-in result [:ends id] to)
                             next (assoc-in [:writes id] next)))
                         {:ends {} :writes {}} claims)]
      (:writes result))))


(defn- local-symbol?
  [value]
  (or (symbol? value) (keyword? value)))


(defn- descriptor-key?
  [value]
  (and (vector? value) (= 32 (count value))
       (every? #(and (integer? %) (<= 0 % 255)) value)))


(defn- positive-pair?
  [value]
  (and (word/pair? value) (not (word/zero? value))))


(defn- interval-uses
  [uses offset first-command last-command]
  (check! (= first-command (first (get uses offset))) "Requirement does not start at the next actual use")
  (loop [index offset seen-write? false]
    (let [[command write?] (get uses index)]
      (check! (and (some? command) (<= command last-command)) "Requirement does not end at an actual use")
      (let [seen-write? (or seen-write? write?)]
        (if (= command last-command)
          [(inc index) seen-write?]
          (recur (inc index) seen-write?))))))


(defn- requirement-writes
  [s objects entities commands uses {:keys [requirements bindings] :or {bindings {}} :as context}]
  (check! (and (vector? requirements) (<= (count requirements) 65536)
               (not (contains? context :claims))) "Expected ordered requirements without legacy claims")
  (check! (and (map? bindings) (<= (count bindings) 65536)
               (every? local-symbol? (keys bindings)) (every? positive-pair? (vals bindings))
               (= (count bindings) (count uses)) (= (set (vals bindings)) (set (keys uses))))
          "Bindings must identify each referenced object once")
  (let [fresh (into #{} (map :id) entities)
        active (into #{} (mapcat (comp keys :revision-writes)) (vals (:pending s)))
        {:keys [writes cursors]}
        (reduce (fn [{:keys [writes cursors previous-start] :as result} tuple]
                  (check! (and (vector? tuple) (= 7 (count tuple))) "Expected seven requirement operands")
                  (let [[symbol descriptor expected next first-command last-command lease] tuple
                        id (get bindings symbol)
                        {:keys [kind record descriptor-key]} (get objects id)
                        imported? (= :import kind)]
                    (check! (and (local-symbol? symbol) id) "Unresolved requirement symbol")
                    (check! (and (descriptor-key? descriptor) (= descriptor descriptor-key)) "Requirement descriptor key mismatches")
                    (check! (or (nil? expected) (word/pair? expected)) "Invalid expected revision")
                    (check! (or (nil? next) (positive-pair? next)) "Invalid next revision")
                    (check! (and (word/u32? first-command) (word/u32? last-command)
                                 (<= previous-start first-command last-command) (< last-command (count commands)))
                            "Requirement interval is unordered or out of range")
                    (check! (if imported?
                              (and (positive-pair? lease) (= lease (nth record 3))
                                   (or (contains? fresh id) (= id (get-in s [:leases lease :id]))))
                              (nil? lease))
                            "Requirement lease mismatches the object")
                    (let [[cursor write?] (interval-uses (get uses id) (get cursors id 0) first-command last-command)
                          versioned? (contains? #{:buffer :texture} kind)
                          committed (get writes id (get-in s [:revisions id]))
                          new? (and (contains? fresh id) (not (contains? writes id)))]
                      (stale! (and (not (contains? active id))
                                   (if (and versioned? (not new?))
                                     (and (word/pair? expected) (= committed expected))
                                     (nil? expected)))
                              "Requirement revision is stale or has an unsettled writer")
                      (check! (= (some? next) (and versioned? write?)) "Requirement write disagrees with actual access")
                      (when next
                        (check! (= next (word/add (or expected word/zero) word/one)) "Requirement revision must advance by one")
                        (capacity! (not-any? #(contains? (:pins %) id) (vals (:pending s)))
                                   "Requirement still has accepted or pending readers"))
                      (cond-> (-> result (assoc :previous-start first-command) (assoc-in [:cursors id] cursor))
                        next (assoc-in [:writes id] next)))))
                {:writes {} :cursors {} :previous-start 0} requirements)]
    (check! (every? (fn [[id positions]] (= (count positions) (get cursors id 0))) uses)
            "Actual command references are missing a requirement")
    writes))


(defn- request-plan
  [s {:keys [definitions commands surface generation request] :as batch} context]
  (let [[op a b c d e f :as command] (first commands)
        current (get-in s [:surfaces surface])
        surface-key [:surface surface generation]
        resource-control? (= :import op)
        definitions (cond-> definitions resource-control? (conj command))
        new-objs
        (reduce (fn [{:keys [objects last-id entities]} [_ id :as r]]
                  (check! (neg? (word/compare last-id id)) "Physical ID is reused or goes backwards")
                  (let [entry (define-object s objects r)]
                    {:objects (assoc objects id entry) :last-id id :entities (conj entities entry)}))
                {:objects (:objects s) :last-id (:last-id s) :entities []} definitions)
        {:keys [objects last-id entities]} new-objs
        subject (case op :release (get-in s [:leases a :id]) :destroy a nil)
        prove? (contains? context :requirements)
        {roots :pins uses :uses} (command-refs s batch objects subject prove?)
        pins (closure objects (into roots (mapcat :deps) entities))
        old-key (:backing current)
        prospective-surface
        (case op
          :attach-surface
          (let [{:keys [backings milestone]} (get-in s [:options :surface-bindings a])]
            (check! (and (integer? backings) (<= 1 backings 16) (some #{milestone} (schema/enums :milestone)))
                    "Unknown surface binding or footprint")
            (stale! (and (nil? current) (> generation (get-in s [:surface-generations surface] 0))) "Stale or attached surface")
            (capacity! (< (count (:surfaces s)) ledger/surface-cap) "Two-surface cap exceeded")
            {:generation generation :backings backings :milestone milestone :binding a :configured? false})
          :configure
          (do
            (stale! (and current
                         (if (:ever-configured? current) (> generation (:generation current)) (= generation (:generation current))))
                    "Stale surface configure")
            (capacity! (not (surface-busy? s surface)) "Surface still in use")
            (check-texture! s a b 1 1 1 c d)
            (check! (schema/includes? :texture-use d :render-attachment) "Surface lacks render usage")
            (assoc current :generation generation :configured? true :ever-configured? true :width a :height b
                   :format c :usage d :alpha e :transfer f :backing surface-key))
          nil)
        parent (get objects subject)
        backing (:backing parent)
        exclusive? (and backing (= 1 (count (filter #(= backing (:backing %)) (vals objects)))))
        queue? (or (some #{[:submit]} commands) (contains? #{:write-buffer :write-texture :readback} op))
        rows (reduce (fn [rows {:keys [backing charge]}]
                       (if (and charge (not (contains? (get-in s [:ledger :entries]) backing))
                                (not (some #(= backing (first %)) rows)))
                         (conj rows [backing charge]) rows))
                     [] entities)
        rows (case op
               :configure (conj rows [surface-key (ledger/charge
                                                    (word/mul (ledger/texture-bytes a b 1 1 1 c)
                                                              (word/from-number (:backings current))) #{})])
               :readback (let [[_ _ _ _ _ _ _ _ height _ stride] command]
                           ;; The staging buffer's device charge is already live.
                           (conj rows [[:readback request]
                                       (assoc (ledger/charge (word/from-number (* height stride)) #{:readback})
                                              :classes #{:readback})]))
               rows)]
    (when (and prove? (seq commands))
      (check! (every? #(contains? uses (:id %)) entities)
              "Inline definition is absent from the command reference closure"))
    (capacity! (<= (count objects) 65536) "Live object cap exceeded")
    (capacity! (<= (+ (:metadata-bytes s) (reduce + (map :metadata-bytes entities))) (* 32 ledger/mib))
               "Device descriptor metadata cap exceeded")
    (doseq [[_ atlas] (:atlases s) :when (contains? pins (:id atlas))]
      (stale! (contains? (:readers atlas) request) "Atlas read requires a current pinned revision"))
    (doseq [{:keys [backing]} entities :when backing
            :let [phase (get-in s [:ledger :entries backing :phase])]
            :when phase]
      (check! (= :live phase) "Shared backing is unavailable"))
    (check! (not-any? #(and (= :unknown (:append-state %))
                            (seq (set/intersection pins (:pins %)))) (vals (:pending s)))
            "References have unknown queue disposition")
    (when (pos? surface)
      (capacity! (not-any? #(contains? #{:configure :attach-surface :detach} (:op %)) (surface-pending s surface))
                 "Surface control acknowledgement pending")
      (when-not (contains? #{:attach-surface :configure} op)
        (stale! (= generation (:generation current)) "Stale surface generation"))
      (when queue?
        (stale! (:configured? current) "Surface is not configured")
        (capacity! (< (count (remove :outcome (surface-pending s surface))) 2) "Surface presentation credits exhausted")))
    (case op
      :detach (capacity! (not (surface-busy? s surface)) "Surface still in use")
      (:destroy :release)
      (do
        (resource objects subject (when (= op :release) #{:import}))
        (check! (if (= op :release) (get-in s [:leases a :fenced?]) (not= :import (:kind parent)))
                "Import requires provider fence and lease release")
        (capacity! (not (contains? (pinned-ids s) subject)) "Object is pinned")
        (capacity! (empty? (children objects subject)) "Destroy children before parent"))
      :import (let [pending-leases (into #{} (keep :import-lease) (vals (:pending s)))]
                (capacity! (not (or (contains? (:leases s) c) (contains? pending-leases c)))
                           "Lease already active or pending")
                (capacity! (< (+ (count (:leases s)) (count pending-leases)) 32) "Import limit exceeded"))
      :readback (do (capacity! (< (count (:readbacks s)) 4) "Readback lease limit exceeded")
                    (capacity! (not (some #(= b (:staging %)) (vals (:readbacks s)))) "Staging is already leased"))
      :drain (do (word/check! (feature? s :blocking-drain) :unsupported "Blocking drain unavailable")
                 (capacity! (not-any? #(= :drain (:op %)) (vals (:pending s))) "Drain already pending"))
      nil)
    {:op op :batch (dissoc batch :blobs)
     :revision-writes (if prove?
                        (requirement-writes s objects entities commands uses context)
                        (revision-writes s pins commands (get context :claims [])))
     :import-lease (when resource-control? c)
     :attempt (:attempt context) :packet-bytes (:packet-bytes context) :last-id last-id :queue? (boolean queue?) :entities entities
     :pins pins :new-rows rows :surface-change prospective-surface :old-surface-key old-key
     :subject subject :quarantine (when exclusive? backing)
     :drain-set (when (= op :drain) (set (keys (:pending s))))}))


(defn- remove-object
  [s id]
  (-> s
      (update :metadata-bytes - (get-in s [:objects id :metadata-bytes] 0))
      (update :objects dissoc id)
      (update :revisions dissoc id)))


(defn- activate
  [s batch {:keys [entities last-id pins new-rows subject quarantine op] :as plan}]
  (let [request (:request batch)
        ledger (reduce (fn [l [id]] (ledger/issue l id))
                       (ledger/reserve (:ledger s) new-rows) new-rows)
        frame (word/add (:frame s) word/one)
        touched (keep #(get-in s [:objects % :backing]) pins)
        s (-> s
              (assoc :last-request request :last-id last-id :frame frame
                     :ledger (ledger/touch ledger touched frame))
              (assoc-in [:pending request] (assoc plan :acknowledged #{} :append-state :queued
                                                  :transient? (contains? (:transient-requests s) request)))
              (assoc :append batch))
        s (reduce (fn [s {:keys [id metadata-bytes] :as entry}]
                    (-> s (assoc-in [:objects id] (assoc entry :status :pending-create))
                        (update :metadata-bytes + metadata-bytes))) s entities)]
    (cond-> s
      (contains? (:transient-requests s) request) (update :issued-transients (fnil conj #{}) request)
      subject (assoc-in [:objects subject :status] :destroying)
      quarantine (update :ledger ledger/quarantine quarantine)
      (= :readback op) (assoc-in [:readbacks request] {:staging (get-in batch [:commands 0 2])
                                                       :layout (subvec (get-in batch [:commands 0]) 7 11)})
      (= :attach-surface op) (assoc-in [:surfaces (:surface batch)] (:surface-change plan)))))


(defn- reclaim-order
  [objects backing-ids]
  (let [roots (keep (fn [[id entry]] (when (contains? backing-ids (:backing entry)) id)) objects)]
    (letfn [(visit
              [order id]
              (if (some #{id} order) order
                  (conj (reduce visit order (sort word/compare (children objects id))) id)))]
      (reduce visit [] (sort word/compare roots)))))


(defn- reclaim-next
  [s]
  (let [{:keys [order waiting batch context]} (:reclaim s)]
    (if waiting
      [s {:kind :destroy-for-reclaim :epoch (:epoch s) :request (:request batch) :id waiting}]
      (if-let [id (first order)]
        (let [entry (get-in s [:objects id])
              backing (:backing entry)
              exclusive? (and backing (= 1 (count (filter #(= backing (:backing %)) (vals (:objects s))))))]
          (check! (empty? (children (:objects s) id)) "Children must settle before parent")
          [(cond-> (-> s
                       (assoc-in [:reclaim :waiting] id)
                       (assoc-in [:reclaim :backing] (when exclusive? backing))
                       (assoc-in [:objects id :status] :destroying))
             exclusive? (update :ledger ledger/quarantine backing))
           {:kind :destroy-for-reclaim :epoch (:epoch s) :request (:request batch) :id id}])
        (let [s (dissoc s :reclaim)
              plan (request-plan s batch context)]
          (if (ledger/fits? (:ledger s) (map second (:new-rows plan)))
            [(activate s batch plan) batch]
            [s (rejection batch :capacity "Reclaimed residency is insufficient")]))))))


(defn- reclaim-result
  [s epoch id success?]
  (let [{:keys [waiting backing batch context order demand]} (:reclaim s)]
    (if (and (= epoch (:epoch s)) (= waiting id) (some? id))
      (if success?
        (reclaim-next
          (cond-> (-> s (remove-object id)
                      (assoc :reclaim {:order (subvec order 1) :batch batch :context context :demand demand}))
            backing (update :ledger ledger/destroyed backing)))
        [(dissoc s :reclaim) (rejection batch :capacity "Eviction destroy failed; charge retained")])
      [s nil])))


(defn- eviction-order
  [s plan]
  (let [objects (:objects s)
        protected (into (pinned-ids s) (:pins plan))
        protected (into protected (map :id) (:entities plan))
        protected (into protected (mapcat :deps) (:entities plan))
        protected (into protected (mapcat #(closure objects [%]))
                        (filter #(= :live (get-in objects [% :status])) protected))
        backings (into (set (keys (:transient-cache s))) (keep #(get-in objects [% :backing])) protected)
        backings (into backings (keep (fn [entry] (when (not= :live (:status entry)) (:backing entry)))) (vals objects))
        victims (ledger/reclamation (:ledger s) (map second (:new-rows plan)) backings)
        order (when (seq victims) (reclaim-order objects (set victims)))]
    (when (and (seq order) (not-any? protected order)) order)))


(defn- admit
  [s batch context]
  (let [wire (schema/encode batch)
        request (:request batch)]
    (check! (not (contains? batch :facts)) "Expected commands")
    (stale! (and (= :ready (:phase s)) (= (:epoch batch) (:epoch s))) "Stale or unavailable epoch")
    (stale! (neg? (word/compare (:last-request s) request)) "Request must increase")
    (capacity! (and (nil? (:append s)) (nil? (:reclaim s)) (< (count (:pending s)) 256)) "Command credit unavailable")
    (when (> (count (:transient-requests s)) ledger/transient-cap)
      (capacity! (or (= :drain (ffirst (:commands batch)))
                     (and (contains? (:transient-requests s) request) (not (contains? (:issued-transients s) request))))
                 "Blocking drain required before another admission"))
    (capacity! (<= (bytes/length wire) (get-in s [:options :frame-max] schema/packet-max)) "Negotiated packet limit exceeded")
    (capacity! (<= (+ (bytes/length wire) (reduce + (keep :packet-bytes (vals (:pending s))))) (* 128 ledger/mib))
               "Held packet and payload cap exceeded")
    (capacity! (every? #(<= (count %) (get-in s [:options :blob-max] schema/blob-max)) (:blobs batch)) "Negotiated blob limit exceeded")
    (let [context (assoc context :packet-bytes (bytes/length wire))
          plan (request-plan s batch context)]
      (if (ledger/fits? (:ledger s) (map second (:new-rows plan)))
        [(activate s batch plan) batch]
        (let [reclaim {:batch batch :context context :demand (:new-rows plan)}
              blocking? (feature? s :blocking-drain)
              order (when (or (feature? s :prefix) blocking?) (eviction-order s plan))
              accepted (when blocking? (into #{} (keep (fn [[req p]] (when (:sequence p) req))) (:pending s)))]
          (cond
            order (reclaim-next (assoc s :reclaim (assoc reclaim :order order)))
            (and (seq accepted) (eviction-order (update s :pending #(apply dissoc % accepted)) plan))
            [(assoc s :reclaim (assoc reclaim :draining accepted))
             {:kind :drain-for-reclaim :epoch (:epoch s) :request request :timeout-ms 2000}]
            :else [s (rejection batch :capacity "Device residency budget exceeded")]))))))


(defn- on-ack
  [s req code id]
  (let [{:keys [batch op entities quarantine subject surface-change old-surface-key acknowledged]} (get-in s [:pending req])
        slot (:surface batch)
        entity (some #(when (= id (:id %)) %) entities)]
    (cond
      (contains? acknowledged [code id]) s
      (and entity (= code (schema/opcodes (:kind entity))))
      (let [{:keys [backing record]} entity
            s (-> s
                  (assoc-in [:objects id :status] :live)
                  (update-in [:pending req :acknowledged] conj [code id]))
            s (if (= :pending-create (get-in s [:ledger :entries backing :phase]))
                (update s :ledger ledger/realize backing) s)
            s (if (= :import op)
                (assoc-in s [:leases (nth record 3)] {:id id :fenced? true}) s)]
        (if (nil? op) (update s :pending dissoc req)
            (if (= :import op) (update s :pending dissoc req) s)))
      (not= code (schema/opcodes op))
      (throw (ex-info "Acknowledgement disagrees with issued command" {:reason :validation}))
      :else
      (case op
        (:destroy :release)
        (do
          (check! (= id (if (= :release op) (get-in batch [:commands 0 1]) subject)) "Wrong destroy or release subject")
          (cond-> (-> s (remove-object subject) (update :pending dissoc req))
            quarantine (update :ledger ledger/destroyed quarantine)
            (= :release op) (update :leases dissoc id)))
        (:attach-surface :configure :detach)
        (do
          (check! (word/zero? id) "Surface acknowledgement has an object subject")
          (let [s (cond-> s
                    surface-change (assoc-in [:surfaces slot] surface-change)
                    (= :detach op) (update :surfaces dissoc slot)
                    (= :configure op) (update :ledger ledger/realize (:backing surface-change))
                    (and old-surface-key (contains? #{:configure :detach} op))
                    (update :ledger #(-> % (ledger/quarantine old-surface-key) (ledger/destroyed old-surface-key))))]
            (-> s
                (assoc-in [:surface-generations slot] (:generation batch))
                (update :pending dissoc req))))
        (throw (ex-info "Unexpected acknowledgement" {:reason :validation}))))))


(defn- release-atlas-readers
  [s request]
  (update s :atlases
          (fn [atlases] (reduce-kv (fn [out key atlas] (assoc out key (update atlas :readers disj request))) {} atlases))))


(defn- forget-pending
  [s req]
  (let [{:keys [batch op entities new-rows]} (get-in s [:pending req])
        unrealized (filter #(= :pending-create (get-in s [:objects (:id %) :status])) entities)
        pending-rows (filter #(= :pending-create (get-in s [:ledger :entries (first %) :phase])) new-rows)]
    (cond-> (-> (reduce remove-object s (map :id unrealized))
                (update :ledger #(reduce (fn [l [id]] (ledger/cancel-create l id)) % pending-rows))
                (update :pending dissoc req)
                (release-atlas-readers req))
      (= :attach-surface op) (update :surfaces dissoc (:surface batch))
      (= :readback op) (update :readbacks dissoc req)
      (and (:transient? (get-in s [:pending req])) (nil? (:sequence (get-in s [:pending req]))))
      (update :transient-requests disj req))))


(defn- retire
  [s req]
  (let [{:keys [batch op outcome] :as pending} (get-in s [:pending req])
        s (cond-> (release-atlas-readers s req)
            (:transient? pending) (update :transient-requests disj req)
            (= :readback op) (assoc-in [:readbacks req :retired?] true))]
    (if (or (zero? (:surface batch)) outcome)
      (update s :pending dissoc req)
      (-> s (assoc-in [:pending req :retired?] true) (assoc-in [:pending req :pins] #{})))))


(defn- reclaim-drained
  [s epoch request success?]
  (let [{:keys [draining batch context]} (:reclaim s)]
    (if (and (= epoch (:epoch s)) (= request (:request batch)) (seq draining))
      (let [s (dissoc s :reclaim)]
        (if success?
          (let [safe (reduce (fn [s req] (if (get-in s [:pending req]) (retire s req) s)) s draining)]
            (admit safe batch context))
          [s (rejection batch :capacity "Reclamation drain failed; pins retained")]))
      [s nil])))


(defn- note-sequence
  [s sequence]
  (check! (and (neg? (word/compare (:sequence-floor s) sequence))
               (not (contains? (:seen-sequences s) sequence))
               (word/<=? sequence (word/add (:sequence-floor s) [256 0])))
          "Duplicate or nonconsecutive queue sequence")
  (loop [floor (:sequence-floor s) seen (conj (:seen-sequences s) sequence)]
    (let [next (word/add floor word/one)]
      (if (contains? seen next)
        (recur next (disj seen next))
        (assoc s :sequence-floor floor :seen-sequences seen)))))


(defn- accept
  [s req sequence]
  (let [{:keys [queue? entities op outcome] previous :sequence :as p} (get-in s [:pending req])]
    (if (= sequence previous) s
        (do
          (check! (and queue? (nil? previous)
                       (every? #(= :live (get-in s [:objects (:id %) :status])) entities))
                  "Unexpected submission acceptance or missing realization")
          (let [s (-> s (note-sequence sequence)
                      (assoc-in [:pending req :sequence] sequence)
                      (update :revisions merge (:revision-writes p))
                      (assoc-in [:pending req :append-state] :confirmed))
                s (cond-> s
                    (= :readback op) (update :ledger ledger/realize [:readback req])
                    (and outcome (= :outdated (peek outcome)))
                    (assoc-in [:surfaces (get-in p [:batch :surface]) :configured?] false))]
            (if (word/<=? sequence (:prefix s)) (retire s req) s))))))


(defn- prefix
  [s sequence]
  (if (word/<=? sequence (:prefix s)) s
      (reduce-kv (fn [s req p]
                   (if (and (:sequence p) (not (:retired? p)) (word/<=? (:sequence p) sequence))
                     (retire s req) s))
                 (assoc s :prefix sequence) (:pending s))))


(defn- drain
  [s req]
  (let [captured (get-in s [:pending req :drain-set])]
    (check! (some? captured) "Unexpected drain")
    (reduce (fn [s previous]
              (if-let [p (get-in s [:pending previous])]
                (if (:sequence p)
                  (retire s previous)
                  (if (= :unknown (:append-state p))
                    ;; Ownership is safe. Indeterminate state remains isolated
                    ;; until ready/teardown rather than reissuing this request.
                    (-> s
                        (update :revisions #(reduce (fn [revs id] (assoc revs id :indeterminate))
                                                    % (keys (:revision-writes p))))
                        (assoc-in [:pending previous :pins] #{})
                        (assoc-in [:pending previous :retired?] true)
                        (update :transient-requests disj previous))
                    s))
                s))
            (update s :pending dissoc req) captured)))


(defn- outcome
  [s req fact]
  (let [{:keys [batch outcome sequence retired?] :as entry} (get-in s [:pending req])
        slot (:surface batch)
        generation (:generation batch)]
    (check! (and entry (pos? slot) (or (nil? outcome) (= outcome fact))) "Unexpected or contradictory presentation")
    (if (= outcome fact) s
        (let [s (assoc-in s [:pending req :outcome] fact)
              s (if (and sequence (= :outdated (peek fact)) (= generation (get-in s [:surfaces slot :generation])))
                  (assoc-in s [:surfaces slot :configured?] false) s)]
          (if retired? (update s :pending dissoc req) s)))))


(defn- isolate
  [s]
  (assoc s :phase :isolated :append nil :reclaim nil))


(defn- on-fact
  [s envelope fact]
  (let [[op a b] fact req (:request envelope)
        p (get-in s [:pending req])]
    (case op
      :completed-prefix (prefix s a)
      :job-complete s
      :lost (isolate s)
      :external-released (if (and p (= :release (:op p)) (= a (get-in p [:batch :commands 0 1])))
                           (on-ack s req 98 a) s)
      :surface-ready (let [slot (:surface envelope)]
                       (if (and (pos? slot) (= (:generation envelope) (get-in s [:surfaces slot :generation])))
                         (assoc-in s [:surfaces slot :milestone] a) s))
      (:readback-ready :readback-error)
      (if-let [readback (get-in s [:readbacks req])]
        (if (:delivered? readback) s
            (do
              (check! (and (zero? (:surface envelope))
                           (or (= op :readback-error) (= (:layout readback) (subvec fact 2))))
                      "Readback delivery disagrees with reserved layout")
              (assoc-in s [:readbacks req :delivered?] true)))
        s)
      (if (and p (= (select-keys (:batch p) [:surface :generation])
                    (select-keys envelope [:surface :generation])))
        (case op
          :acknowledged (on-ack s req a b)
          :rejected (do (check! (= a (initiating-code (:batch p))) "Rejection opcode disagrees with request")
                        (if (:sequence p) (isolate s) (forget-pending s req)))
          :acceptance-unknown (do
                                (check! (= a (initiating-code (:batch p))) "Unknown acceptance opcode disagrees with request")
                                (if (:sequence p) s (assoc-in s [:pending req :append-state] :unknown)))
          :wgpu/frame-submitted (accept s req a)
          :presentation-outcome (outcome s req fact)
          :drained (drain s req)
          s)
        s))))


(defn- readback-release
  [s request]
  (let [readback (get-in s [:readbacks request])]
    (check! (and (:retired? readback) (:delivered? readback)) "Readback requires retirement and delivery or cancellation")
    (-> s
        (update :ledger #(-> % (ledger/quarantine [:readback request]) (ledger/destroyed [:readback request])))
        (update :readbacks dissoc request))))


(defn- start-atlas
  [s key generation id revision]
  (resource (:objects s) id #{:texture})
  (check! (and (word/pair? revision) (word/u32? generation) (pos? generation)
               (not (get-in s [:atlases key]))) "Invalid atlas registration")
  (assoc-in s [:atlases key] {:generation generation :id id :revision revision :readers #{} :patches []}))


(defn- atlas-reader
  [s key generation revision token]
  (let [atlas (get-in s [:atlases key])]
    (stale! (and atlas (= generation (:generation atlas)) (= revision (:revision atlas))
                 (empty? (:patches atlas))) "Atlas revision closed to new readers")
    (capacity! (< (count (:readers atlas)) 256) "Atlas reader limit exceeded")
    (update-in s [:atlases key :readers] conj token)))


(defn- atlas-patch
  [s key generation expected next patch]
  (let [{:keys [revision patches id] :as atlas} (get-in s [:atlases key])
        [x y w h pitch rows data] patch
        [_ _ _ _ _ _ _ format] (get-in s [:objects id :record])]
    (stale! (and atlas (= generation (:generation atlas)) (= expected (or (:next (peek patches)) revision))
                 (word/pair? expected) (= next (word/add expected word/one))) "Atlas patch is stale or nonconsecutive")
    (check! (and (vector? patch) (= 7 (count patch)) (every? word/u32? (take 6 patch))
                 (vector? data) (<= (count data) schema/blob-max)
                 (every? #(and (integer? %) (<= 0 % 255)) data))
            "Invalid atlas patch operands")
    (texture-region! (:objects s) [id 0 x y 0 :all] [w h 1] :copy-dst)
    (check! (word/<=? (image-bytes format [w h 1] pitch rows) (word/from-number (count data)))
            "Atlas patch data is short")
    (capacity! (< (count patches) 2) "Atlas patch queue full")
    (update-in s [:atlases key :patches] conj {:expected expected :next next :data patch :issued? false})))


(defn- atlas-write
  [s key]
  (let [{:keys [readers patches id generation]} (get-in s [:atlases key])
        patch (first patches)]
    (if (and patch (empty? readers) (not (:issued? patch)))
      [(assoc-in s [:atlases key :patches 0 :issued?] true)
       {:kind :atlas-write :key key :generation generation :object id :patch patch}]
      [s nil])))


(defn- atlas-written
  [s key generation revision disposition]
  (let [{:keys [patches] :as atlas} (get-in s [:atlases key])
        {:keys [issued? next]} (first patches)]
    (if (and issued? (= generation (:generation atlas)) (= revision next))
      (case disposition
        :success [(-> s (assoc-in [:atlases key :revision] revision)
                      (assoc-in [:atlases key :patches] (subvec patches 1))) nil]
        :rejected [(assoc-in s [:atlases key :patches] []) nil]
        (:partial :unknown) [(-> s (update :atlases dissoc key) isolate)
                             {:kind :atlas-lost :epoch (:epoch s) :key key :generation generation :revision revision}]
        [s nil])
      [s nil])))


(defn- transient-acquire
  [s request cache-key size alignment]
  (let [{:keys [transient-requests transient-cache frame epoch]} s
        ids (or transient-requests #{})
        cache-key [epoch cache-key size alignment]
        cached (get transient-cache cache-key)
        cap (if (and (feature? s :blocking-drain) (not (feature? s :prefix))) 17 ledger/transient-cap)]
    (check! (and (word/pair? request) (not (word/zero? request)) (word/pair? size)
                 (not (word/zero? size)) (integer? alignment) (pos? alignment)
                 (<= alignment 65536) (zero? (mod 65536 alignment))) "Invalid transient descriptor")
    (capacity! (or (contains? ids request) (< (count ids) cap)) "Transient arena submission cap exceeded")
    (capacity! (nil? (:reclaim s)) "Reclamation has the admission reservation")
    (capacity! (or cached (< (count transient-cache) 65536)) "Transient cache metadata cap exceeded")
    (let [l (:ledger s)
          l (if cached l
                (-> l
                    (ledger/reserve [[cache-key (assoc (ledger/charge size #{:transient}) :evictable? true)]])
                    (ledger/issue cache-key) (ledger/realize cache-key)))]
      [(-> s
           (assoc :ledger l)
           (update :transient-requests (fnil conj #{}) request)
           (assoc-in [:transient-cache cache-key] {:last-encode frame})
           (update-in [:transient-uses request] (fnil conj #{}) cache-key))
       {:kind :transient-acquired :request request :key cache-key :hit? (boolean cached)
        :drain-required? (and (= cap 17) (= 16 (count ids)) (not (contains? ids request)))}])))


(defn- reap-transients
  [s]
  (if-not (or (feature? s :prefix) (feature? s :blocking-drain)) s
          (let [uses (select-keys (:transient-uses s) (:transient-requests s))
                pinned (into #{} cat (vals uses))
                expired (keep (fn [[k {:keys [last-encode]}]]
                                (when (and (not (contains? pinned k)) (word/<=? [4 0] (word/sub (:frame s) last-encode)))
                                  k)) (:transient-cache s))]
            (reduce (fn [s k] (-> s (update :transient-cache dissoc k) (update :ledger ledger/quarantine k)))
                    (assoc s :transient-uses uses :issued-transients (set/intersection (get s :issued-transients #{})
                                                                                       (get s :transient-requests #{}))) expired))))


(defn- renew
  [s epoch options]
  (stale! (and (word/u32? epoch) (> epoch (:epoch s))) "Ready requires a fresh epoch")
  (capacity! (< (count (:isolated s)) 16) "Prior owners require teardown")
  (assoc (open epoch options) :isolated
         (assoc (:isolated s) (:epoch s) (select-keys s [:ledger :leases :pending]))))


(defn- ready-options
  [s [_ _ mask milestone budget frame-max blob-max buffer-max dimension-max layers-max uniform-align storage-align]]
  (check! (and (pos? frame-max) (pos? blob-max) (not (word/zero? buffer-max))
               (pos? dimension-max) (pos? layers-max)
               (pos? uniform-align) (pos? storage-align)
               (zero? (mod word/base uniform-align)) (zero? (mod word/base storage-align)))
          "Invalid ready limits")
  (-> (:options s)
      (assoc :features (into #{} (filter #(schema/includes? :features mask %)) (schema/masks :features))
             :milestone milestone :frame-max frame-max :blob-max blob-max
             :buffer-max buffer-max :dimension-max dimension-max :layers-max layers-max
             :uniform-align uniform-align :storage-align storage-align)
      (assoc-in [:budgets :device] budget)))


(defn- fold-evidence
  [s envelope]
  (let [req (:request envelope)
        [next published]
        (reduce (fn [[current out] [op :as fact]]
                  (let [pending (get-in current [:pending req])
                        updated (on-fact current envelope fact)
                        append-confirmed? (and pending (= req (get-in current [:append :request]))
                                               (contains? #{:acknowledged :rejected :wgpu/frame-submitted
                                                            :acceptance-unknown :drained} op))
                        updated (if append-confirmed? (assoc updated :append nil) updated)
                        emit? (case op
                                :diagnostic true
                                :presentation-outcome (and (:sequence pending) (not= updated current))
                                :acceptance-unknown (and (nil? (:sequence pending)) (not= updated current))
                                :job-complete false
                                (not= updated current))
                        out (cond-> out
                              emit? (conj fact)
                              (and emit? (= :wgpu/frame-submitted op) (:outcome pending))
                              (conj (:outcome pending)))]
                    [updated out]))
                [s []] (:facts envelope))]
    [(reap-transients next)
     (when (seq published)
       (if (some #(= :readback-ready (first %)) published)
         envelope
         (assoc envelope :facts published :blobs [])))]))


(defn- local-error
  [s event reason message]
  [s {:kind :rejected :epoch (:epoch s) :event (first event) :reason reason :detail message}])


(defn- step-event
  [s [tag arg a b c d :as event]]
  (case tag
    (:batch :plan)
    (do
      (when (= tag :plan)
        (check! (and (map? a) (contains? a :requirements)) "Plan requirements are missing"))
      (admit s arg a))
    :track-revision (do (resource (:objects s) arg #{:buffer :texture})
                        (check! (and (word/pair? a) (not (contains? (:revisions s) arg))
                                     (not (contains? (pinned-ids s) arg))) "Invalid revision registration")
                        [(assoc-in s [:revisions arg] a) nil])
    :reclaim-result (reclaim-result s arg a b)
    :reclaim-drained (reclaim-drained s arg a b)
    :facts (let [epoch (:epoch arg)
                 ready (first (:facts arg))]
             (cond
               (and (word/u32? epoch) (> epoch (:epoch s)) (= :ready (first ready)))
               (do (schema/encode arg)
                   (check! (and (= [ready] (:facts arg)) (word/zero? (:request arg))) "Ready must be unsolicited")
                   [(renew s epoch (ready-options s ready)) arg])
               (and (= (:epoch s) epoch) (= :ready (:phase s)))
               (do (schema/encode arg)
                   (check! (contains? arg :facts) "Expected fact envelope")
                   (fold-evidence s arg))
               :else [s nil]))
    :append (let [batch (:append s) req (:request batch)]
              (stale! (and batch (= arg req)) "No matching append pending")
              (case a
                :full [s batch]
                :confirmed [(-> s (assoc :append nil) (assoc-in [:pending req :append-state] :confirmed)) nil]
                :unknown [(-> s (assoc :append nil) (assoc-in [:pending req :append-state] :unknown))
                          (reply batch [[:acceptance-unknown (initiating-code batch) :gap]])]
                :rejected [(cond-> (forget-pending (assoc s :append nil) req)
                             (get-in s [:pending req :subject]) (assoc-in [:objects (get-in s [:pending req :subject]) :status] :live)
                             (get-in s [:pending req :quarantine])
                             (assoc-in [:ledger :entries (get-in s [:pending req :quarantine]) :phase] :live))
                           (rejection batch :invalid "Append refused")]
                (local-error s event :invalid "Invalid append disposition")))
    :timeout (let [{:keys [sequence batch]} (get-in s [:pending arg])]
               (cond
                 (nil? batch) [s nil]
                 sequence (if (contains? (:readbacks s) arg)
                            [(assoc-in s [:readbacks arg :delivered?] true) (reply batch [[:readback-error :timeout]])]
                            [s nil])
                 :else [(assoc-in s [:pending arg :append-state] :unknown)
                        (reply batch [[:acceptance-unknown (initiating-code batch) :timeout]])]))
    (:gap :loss) [(isolate s) {:kind :lost :epoch (:epoch s) :reason tag}]
    :ready [(renew s arg a) nil]
    :teardown [(update s :isolated dissoc arg) nil]
    (:provider-wait :provider-fence)
    (do (check! (contains? (:leases s) arg) "Unknown lease")
        [(assoc-in s [:leases arg :fenced?] (= tag :provider-fence)) nil])
    :readback-cancel (if (contains? (:readbacks s) arg) [(assoc-in s [:readbacks arg :delivered?] true) nil] [s nil])
    :readback-release [(readback-release s arg) nil]
    :atlas-register [(start-atlas s arg a b c) nil]
    :atlas-read [(atlas-reader s arg a b c) nil]
    :atlas-retire (do (capacity! (not (contains? (:pending s) a)) "Atlas reader is pending retirement")
                      (if (contains? (:atlases s) arg) [(update-in s [:atlases arg :readers] disj a) nil] [s nil]))
    :atlas-patch [(atlas-patch s arg a b c d) nil]
    :atlas-next (atlas-write s arg)
    :atlas-result (atlas-written s arg a b c)
    :transient-acquire (transient-acquire s arg a b c)
    :transient-cancel (do (capacity! (not (contains? (:pending s) arg)) "Transient work may be accepted")
                          [(reap-transients (update s :transient-requests disj arg)) nil])
    :transient-destroyed (do
                           (check! (and (vector? arg) (not (contains? (:transient-cache s) arg))
                                        (contains? (get-in s [:ledger :entries]) arg)) "Unknown transient awaiting destroy")
                           [(update s :ledger ledger/destroyed arg) nil])
    (local-error s event :invalid "Unknown custody event")))


(defn- replyable?
  [{:keys [epoch queue request surface generation] :as batch}]
  (and (= schema/version (get batch schema/version-key))
       (= 0 queue) (word/u32? epoch) (pos? epoch)
       (word/u32? surface) (word/u32? generation) (= (zero? surface) (zero? generation))
       (word/pair? request) (not (word/zero? request))))


(defn step
  "Interpret one explicit event and return [state output]. A command output is
   held verbatim until append disposition. Reply envelopes contain wire facts.
   Use [:plan batch {:bindings {symbol id} :requirements [tuple ...]}] to
   prove the resolved batch against plan-local symbols before issue. The
   descriptor key is the resource's 32-byte :descriptor-key. Register
   revisions for existing buffers and textures before proving their use.
   Bindings are epoch-local and stay outside the wire envelope. Local lifecycle
   actions use :kind and stay within the owning terminal."
  [s event]
  (try
    (step-event s event)
    (catch #?(:cljd Object :cljs :default :default Exception) err
      (let [reason (get (ex-data err) :reason :invalid)
            message (or (ex-message err) "Invalid event")
            batch (second event)]
        (if (and (contains? #{:batch :plan} (first event)) (map? batch) (replyable? batch))
          [s (rejection batch reason message)]
          (local-error s event reason message))))))
