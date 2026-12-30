(ns yang.postgraphics.wgpu
  "Portable material specialization and finite compilation stages."
  (:require [clojure.string :as str]
            [dao.host.bytes :as bytes]
            [dao.host.float :as float]
            [dao.host.hash :as hash]
            [dao.host.integer :as integer]
            [dao.jing :as jing]
            [dao.nao.wgpu.command :as command]
            [yang.postgraphics.wgpu.shaders.source :as source]
            [yang.postgraphics.wgpu.draw2d :as ui]
            [yang.postgraphics.wgpu.text :as text]
            [yang.postgraphics.wgpu.packing :as packing]
            [dao.stream.flow :as flow]
            [dao.stream.pipe :as pipe]))


(defn- check
  [ok reason]
  (when-not ok (throw (ex-info (name reason) {:reason reason}))))


(defn- normalized
  [v]
  (cond
    (number? v)
    (do (check (and (float/finite? (double v)) (<= -9007199254740991 v 9007199254740991)) :number)
        (if (float/integral? (double v)) (integer/trunc-native (double v)) v))
    (vector? v) (mapv normalized v)
    (or (set? v) (map? v))
    (let [result (if (map? v)
                   (into {} (map (fn [[k value]] [(normalized k) (normalized value)])) v)
                   (into #{} (map normalized) v))]
      (check (= (count result) (count v)) :duplicate-key)
      result)
    :else v))


(defn address
  [value]
  (jing/segment-key (normalized value)))


(defn- program
  [id wgsl bindings]
  (check (<= 1 (count (command/utf8 wgsl)) command/wgsl-max) :module-size)
  {:dao.nao.wgpu/op :dao.nao.wgpu/program
   :dao.nao.wgpu/id id
   :dao.nao.wgpu/wgsl wgsl
   :dao.nao.wgpu/digest (jing/blake3 wgsl)
   :dao.nao.wgpu/bindings bindings
   :dao.nao.wgpu/vertex []})


(defn- type-name
  [t]
  (cond
    (#{:f32 :i32 :u32 :bool} t) (name t)
    (and (vector? t) (= 3 (count t)) (= :f32 (second t)) (#{2 3 4} (last t)))
    (case (first t)
      :vec (str "vec" (last t) "<f32>")
      :mat (str "mat" (last t) "x" (last t) "<f32>")
      (check false :type))
    :else (check false :type)))


(defn- literal
  [t x]
  (case t
    :f32 (do (check (and (number? x) (<= -3.40282346e38 x 3.40282346e38)) :literal)
             (if (zero? x) "0.0f"
                 (let [[digits exp] (float/float-digits (double x))]
                   (str (when (neg? x) "-") digits "e" (- (inc exp) (count digits)) "f"))))
    :bool (do (check (boolean? x) :literal) (str x))
    (:i32 :u32) (do (check (and (integer? x) (if (= t :i32) (<= -2147483648 x 2147483647)
                                                 (<= 0 x 4294967295))) :literal)
                    (str x (if (= t :i32) "i" "u")))
    (let [ty (type-name t)]
      (check (and (vector? x) (= (count x) (if (= :mat (first t)) (* (last t) (last t)) (last t)))) :literal)
      (str ty "(" (str/join ", " (map #(literal :f32 %) x)) ")"))))


(defn specialization-key
  "Use normalized admission data. Runtime field and parameter values are absent."
  [{:keys [key graph status]} {:keys [manifest entry attribute-signature precision features]}]
  (check (and (= status :admitted) (= (:graph key) (address graph))
              (= (:stage graph) (:stage key)) (:uniformity key)
              (= (:constants key) (into {} (map (fn [c] [(:name c) (select-keys c [:type :value])])) (:constants graph)))
              manifest entry (= :f32 precision) (set? features)
              (= attribute-signature (mapv (juxt :name :type :uniform) (:inputs graph))))
         :specialization-pins)
  (let [basis (normalized (-> key (dissoc :constants)
                              (assoc :manifest manifest :entry entry :attribute-signature attribute-signature
                                     :precision precision :features features :typed-constants (:constants key))))]
    {:address (jing/segment-key basis) :basis basis
     :digest (bytes/to-vector (hash/blake3-bytes (jing/canonical-bytes basis)))}))


(def ^:private binary
  {:add "+" :sub "-" :mul "*" :div "/" :less "<" :greater ">" :equal "==" :less-equal "<=" :greater-equal ">="})


(defn- primitive
  [op args]
  (let [[a b c] (map first args)
        [x y] (map second args)
        n (count args)
        same? (and (= 2 n) (= a b))
        scalar? (#{:f32 :i32 :u32} a)
        vector? (and (vector? a) (= :vec (first a)))
        builtin #(vector % (str (name op) "(" (str/join ", " (map second args)) ")"))]
    (cond
      (binary op)
      (let [cmp? (not (#{:add :sub :mul :div} op))]
        (check (and same? (or scalar? (and (not cmp?) vector?))) :operand-types)
        [(if cmp? :bool a) (str "(" x " " (binary op) " " y ")")])
      (and (= :neg op) (= 1 n) (or vector? (#{:i32 :f32} a))) [a (str "(-" x ")")]
      (and (= :f32 op) scalar? (= 1 n)) (builtin :f32)
      (and (#{:min :max :pow} op) same? (or (= a :f32) vector?)) (builtin a)
      (and (#{:clamp :mix} op) (= 3 n) (= a b) (or vector? (= a :f32))
           (or (= a c) (and (= op :mix) (= c :f32)))) (builtin a)
      (and (= :dot op) same? vector?) (builtin :f32)
      (and (#{:abs :normalize} op) (= 1 n) (or vector? (and (= :abs op) (= :f32 a)))) (builtin a)
      :else (check false :unsupported-primitive))))


(defn- emit-expression
  "Inline named calls. Specialization-time unrolling keeps field indices literal.
   Bound expansion even when a caller supplies a malformed admission proof."
  [graph params]
  (let [constants (into {} (map (juxt :name identity)) (:constants graph))
        fields (into {} (map-indexed (fn [i f] [(:name f) (assoc f :id (str "field" i))]) (:fields graph)))
        work (atom 0)
        lines (atom [])
        scalar (fn [node]
                 (if (= :constant (:type node)) (constants (:name node))
                     (when (= :literal (:type node)) node)))]
    (letfn [(read-at
              [field i]
              (let [{:keys [id type length]} (fields field)]
                (check (and id (integer? i) (<= 0 i) (< i length)) :field-bounds)
                [type (str id "[" i "]")]))
            (emit
              [{:keys [type args op] :as node} env depth]
              (check (and (< depth 96) (<= (swap! work inc) 4096)) :work-limit)
              (let [child #(emit % env (inc depth))
                    k (:name node)
                    [t expr]
                    (case type
                      :param (get-in env [:params k])
                      :constant (let [{:keys [type value]} (constants k)] [type (literal type value)])
                      :literal [(:value-type node) (literal (:value-type node) (:value node))]
                      :call (primitive op (mapv child args))
                      :read (read-at (:field node) (:value (scalar (:index node))))
                      :component (let [[vt v] (child (:of node)) i (:index node)]
                                   (check (and (vector? vt) (= :vec (first vt)) (integer? i) (<= 0 i) (< i (last vt))) :component)
                                   [:f32 (str v "[" i "]")])
                      :combine (let [xs (mapv child (:of node)) vt [:vec :f32 (count xs)]]
                                 (check (every? #(= :f32 (first %)) xs) :component)
                                 [vt (str (type-name vt) "(" (str/join ", " (map second xs)) ")")])
                      :if (let [[test pred] (child (:test node))
                                [a x] (child (:then node)) [b y] (child (:else node))]
                            (check (and (= :bool test) (= a b)) :branch-type)
                            [a (str "select(" y ", " x ", " pred ")")])
                      :invoke (let [{:keys [params body]} (get-in graph [:functions k])]
                                (check (and body (= (count args) (count params)) (not (contains? (:stack env) k))) :call)
                                (emit body (-> env (assoc :params (zipmap params (mapv child args)))
                                               (update :stack conj k)) (inc depth)))
                      :fold (let [n (:value (scalar (:count node))) field (:over node)]
                              (check (and (integer? n) (fields field) (<= 0 n (min 64 (:length (fields field))))) :loop-bound)
                              (reduce (fn [acc i]
                                        (let [result (emit (:body node)
                                                           (assoc env :fold/acc acc :fold/index [:i32 (literal :i32 i)]
                                                                  :fold/element (read-at field i)) (inc depth))]
                                          (check (= (first acc) (first result)) :fold-type)
                                          result))
                                      (child (:init node)) (range n)))
                      (:fold/acc :fold/element :fold/index) (env type)
                      (check false :unsupported-node))]
                (check (and t expr) :unbound)
                (let [id (str "v" (count @lines))]
                  (swap! lines conj (str "  let " id ": " (type-name t) " = " expr ";\n"))
                  [t id])))]
      (let [output (first (:outputs graph))
            [t id] (emit (get-in graph [:bodies (:name output)]) {:params params :stack #{}} 0)]
        (check (= t (:type output)) :output)
        [(apply str @lines) id]))))


(defn specialize
  "Compile an admitted single-output fragment closure. An explicit group
   zero supplies uniform parameters and read-only fields. Other inputs are
   location arguments. The approval pins come from the local generator."
  [{:keys [graph] :as admitted} {:keys [entry layout approved] :as options}]
  (let [key (specialization-key admitted options)
        {:keys [inputs fields outputs stage]} graph
        params (mapv (fn [i input] (assoc input :id (str "arg" i))) (range) inputs)
        attrs (vec (remove :uniform params))
        uniforms (filterv :uniform params)
        bindings (into uniforms (map-indexed (fn [i f] (assoc f :id (str "field" i))) fields))
        result (:type (first outputs))]
    (check (and (= approved [(:graph (:key admitted)) (:manifest options)])
                (= :fragment stage) (= 1 (count outputs)) (empty? (:textures graph))
                (= entry :material) (vector? layout) (= layout (mapv :name bindings))
                (<= (count bindings) 32) (<= (count attrs) 16)
                (every? #(or (= :f32 %) (and (vector? %) (= :vec (first %))))
                        (conj (mapv :type attrs) result))) :interface)
    (let [[body id] (emit-expression graph (into {} (map (juxt :name (juxt :type :id))) params))
          decls (map-indexed (fn [i {:keys [id type length]}]
                               (when length (check (and (integer? length) (<= 1 length 65536)) :field-bounds))
                               (str "@group(0) @binding(" i ") var"
                                    (if length "<storage, read>" "<uniform>") " " id ": "
                                    (if length (str "array<" (type-name type) ", " length ">") (type-name type)) ";\n"))
                             bindings)
          args (map-indexed (fn [i {:keys [id type]}] (str "@location(" i ") " id ": " (type-name type))) attrs)
          wgsl (str (apply str decls) "@fragment fn material(" (str/join ", " args)
                    ") -> @location(0) " (type-name result) " {\n" body "  return " id ";\n}\n")]
      {:key key
       :freeze (source/content-hash wgsl)
       :program (program (jing/segment-key key) wgsl
                         (mapv (fn [i b]
                                 [[0 i] (if (:length b) :read-only-storage :uniform) #{:fragment} {}])
                               (range) bindings))})))


(defn- compile-member
  [pins {:keys [id dependencies kind value options]}]
  (check (and id (vector? dependencies)) :membership)
  [id (case kind
        :material (specialize value (assoc options :approved (get-in pins [:approvals id])))
        :template (do (check (and (vector? (:steps value)) (vector? (:setup value))) :template) value)
        :path (ui/draw-vertices (assoc value :op/kind :draw/path))
        :indices (packing/index-upload value)
        :glyphs (text/layout-text-runs value)
        :draw2d-programs (do (check (and (nil? value) (nil? options)) :draw2d-programs)
                             (ui/slice-programs))
        :asset value
        (check false :member-kind))])


(defn- compile-set
  [pins members]
  (let [ids (set (map :id members))]
    (check (and (= (count ids) (count members)) (every? pins [:source :profile :interpreter :capabilities])) :membership)
    (loop [todo members artifacts {}]
      (if (seq todo)
        (let [ready? #(every? (partial contains? artifacts) (:dependencies %))
              ready (filterv ready? todo)]
          (check (seq ready) :closure)
          (recur (filterv (complement ready?) todo) (into artifacts (map (partial compile-member pins)) ready)))
        (let [record (assoc pins :artifacts artifacts)]
          (check (<= (bytes/length (jing/canonical-bytes record)) 67108864) :artifact-size)
          [[:artifact (assoc record :output (address record))]
           [:diagnostic {:status :ok :source (:source pins)}]])))))


(defn transform
  "Emit both provisional records at seal or complete. Keep reading so any
   trailing item faults the generation. Consumers commit only a complete
   artifact/diagnostic pair; a complete stream without an artifact means
   premature end."
  [{:keys [pins generation members sealed bytes-used] :as state} item]
  (check (not sealed) :after-seal)
  (check (= generation (:generation item)) :generation)
  (let [total (+ bytes-used (bytes/length (jing/canonical-bytes item)))
        state (assoc state :bytes-used total)]
    (check (<= total 67108864) :generation-size)
    (case (:kind item)
      :complete (do (check (and (empty? members) (vector? (:members item))
                                (<= (count (:members item)) 4096)) :membership)
                    {::flow/state (assoc state :sealed true)
                     ::flow/emit (compile-set pins (:members item))})
      :seal (do (check (= (count members) (:count item)) :seal-count)
                {::flow/state (assoc state :sealed true :members [])
                 ::flow/emit (compile-set pins members)})
      (do (check (< (count members) 4096) :generation-size)
          {::flow/state (update state :members conj item)}))))


(defn stage
  [generation pins]
  (pipe/stateful transform {:pins pins :generation generation :members [] :bytes-used 0}))


(defn lower-ui-fragment
  "Lower a Layer 1 UI World (or `{:world w :physical-placements pp}` compile
   result) into a `dao.nao.wgpu` composer fragment, optionally consuming
   `:physical-placements` for axis-aligned pixel-grid snapping while keeping
   Layer 1 World strictly logical."
  [world-or-compiled opts]
  (ui/lower-ui-fragment world-or-compiled opts))


(defn project
  "Contributor bindings are selected locally. Pass only semantic inputs and
   the pinned view to a contributor. The composer owns the device cursor.
   Optional `:physical-placements` (when valid) is forwarded to contributors
   without mutating the Layer 1 World; malformed placements degrade safely."
  [world {:keys [selection occurrences lowerers resolved-profile physical-placements]}]
  (let [raw-pp (or physical-placements (:physical-placements selection))
        valid-pp (when (ui/valid-physical-placements? raw-pp) raw-pp)
        view (cond-> (select-keys selection [:effective-view :profile :artifacts])
               valid-pp (assoc :physical-placements valid-pp))]
    (if (and (= (:world-addr selection) (:dao.postgraphics/world world))
             (= (:profile selection) (:dao.postgraphics/profile world))
             (every? #(contains? lowerers (get-in % [:node :op/kind])) occurrences))
      (let [parts (mapv (fn [o]
                          ((get lowerers (get-in o [:node :op/kind]))
                           o resolved-profile view))
                        occurrences)]
        (if (every? #(and (vector? (:segments %)) (vector? (:dependencies %)) (vector? (:fragments %))) parts)
          {:status :ok :selection selection :contributions parts}
          {:status :refused :reason :incomplete-contributor}))
      {:status :refused :reason :missing-lowerer})))
