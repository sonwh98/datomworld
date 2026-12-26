(ns dao.stream.flow
  "Portable lowering and process-local execution of DaoStream flows."
  (:require
    [clojure.set :as set]
    [dao.host.bytes :as bytes]
    [dao.host.text :as text]
    [dao.stream :as stream]
    [dao.stream.literal :as literal]
    [dao.stream.memory-log :as log]
    [dao.stream.seq :as streams])
  #?(:cljs (:require-macros [dao.stream.flow :refer [pipe]])))


(defn- reject!
  [code path]
  (throw (ex-info (str code) {:code code :path path})))


(defn- check!
  [condition code path]
  (when-not condition (reject! code path)))


(defn- inert!
  [value path live?]
  (when (coll? value)
    (check! (nil? (meta value)) ::metadata path))
  (cond
    (record? value) (check! live? ::non-inert path)
    (map? value) (doseq [[k v] value]
                   (inert! k (conj path k) live?)
                   (inert! v (conj path k) live?))
    (or (list? value) (vector? value) (set? value))
    (doseq [[i v] (map-indexed vector value)]
      (inert! v (conj path i) live?))
    :else (check! (or live? (nil? value) (boolean? value) (number? value)
                      (string? value) (keyword? value) (symbol? value))
                  ::non-inert path)))


(defn- fields!
  [m allowed path]
  (check! (map? m) ::expected-map path)
  (doseq [k (keys m)]
    (check! (contains? allowed k) ::unknown-option (conj path k))))


(def ^:private retention-policy
  {:complete :halt :evicting-snapshot :adopt
   :evicting-command-with-reconcile :reconcile})


(defn- reserved?
  [id]
  (contains? #{"dao.stream.flow" "dao.stream.flow.local"} (namespace id)))


(defn- stream-declaration
  [id payload path]
  (let [{:keys [envelope stripped]}
        (literal/partition-keys payload {:strip-namespaces #{"dao.stream.flow"}
                                         :strip-keys #{:dao.stream/anchor}})
        attachment? (contains? envelope :dao.stream/identity)
        mode (get stripped ::mode (if attachment? :attach :create))
        type (:dao.stream/type envelope)]
    (fields! stripped #{::mode ::retention ::boundary ::single-writer?} path)
    (when (contains? stripped ::single-writer?)
      (check! (boolean? (::single-writer? stripped)) ::invalid-stream (conj path ::single-writer?)))
    (check! (and (stream/valid-envelope? envelope)
                 (= attachment? (= :attach mode))
                 (case mode
                   :open (and (= :dao.stream/journal type)
                              (some? (:dao.stream.journal/backend-id envelope)))
                   (:attach :create) true
                   false))
            ::invalid-stream path)
    (cond-> {:id id :aliases #{id} :mode mode :envelope envelope
             :retention (get stripped ::retention
                             (when (#{:dao.stream/memory-log :dao.stream/journal} type)
                               :complete))}
      (contains? stripped ::boundary) (assoc :boundary (::boundary stripped))
      (true? (::single-writer? stripped)) (assoc :single-writer? true))))


(defn- payload
  [value path]
  (check! (literal/stream-literal? value) ::invalid-literal path)
  (:dao.stream.literal/value value))


(defn- stream-position
  [acc value path]
  (reduce
    (fn [[state ports] [index item]]
      (let [at (conj path index)
            declaration (payload item at)
            ref (if (keyword? declaration) declaration (::ref declaration))
            _ (when (or (keyword? declaration) (and (map? declaration) (contains? declaration ::ref)))
                (check! (and (keyword? ref) (not (reserved? ref))) ::invalid-reference at))
            id (or ref (keyword "dao.stream.flow" (str "anon-" (:anonymous state))))
            port (if (map? declaration)
                   (select-keys declaration [::port ::feedback ::gap-policy
                                             ::on-partial-upstream :dao.stream/anchor])
                   {})
            state (if ref
                    (do (when (map? declaration)
                          (fields! declaration (conj (set (keys port)) ::ref) at))
                        state)
                    (-> state
                        (update :anonymous inc)
                        (assoc-in [:streams id]
                                  (stream-declaration id (apply dissoc declaration (keys port)) at))))]
        [state (conj ports (reduce-kv (fn [p k v] (assoc p (keyword (name k)) v))
                                      {:stream id} port))]))
    [acc []] (map-indexed vector (if (vector? value) value [value]))))


(def ^:private stage-defaults
  {:reducer false :input :value :result :value :replay-policy :process-local})


(def ^:private stage-options
  #{:id :fn :args :reducer :init :input :result :replay-policy :fan-in-order
    :gap-policy :on-partial-upstream :max-events-per-tick :max-appends-per-tick})


(defn- callable?
  [value]
  (and (ifn? value)
       (not (or (coll? value) (keyword? value) (symbol? value)))))


(defn- bounds!
  [m path ks]
  (doseq [k ks :when (contains? m k)]
    (let [n (get m k)]
      (check! (and (integer? n) (pos? n)) ::invalid-bound (conj path k)))))


(defn- parse-stage
  [value live? p h path]
  (let [stage (cond
                (map? value) value
                (list? value) {:fn (first value) :args (vec (rest value))}
                :else {:fn value})
        f (:fn stage)
        direct? (and live? (callable? f))
        sym (if direct? (symbol "dao.stream.flow.local" (str "pipe-" p "-hop-" h)) f)
        defaults (when direct?
                   (let [m (merge #?(:cljd nil :default (when (var? f) (meta @f))) (meta f))]
                     (cond-> {}
                       (contains? m ::reducer) (assoc :reducer (::reducer m))
                       (and (get stage :reducer (::reducer m)) (contains? m ::init))
                       (assoc :init (::init m)))))]
    (fields! stage stage-options path)
    (check! (and (symbol? sym) (namespace sym) (or direct? (not (reserved? sym))))
            ::invalid-callable path)
    (when (contains? stage :id)
      (check! (and (keyword? (:id stage)) (not (reserved? (:id stage))))
              ::invalid-id path))
    (doseq [[k allowed] [[:gap-policy #{:halt :adopt :reconcile}]
                         [:on-partial-upstream #{:fault-downstream :end-with-warning}]]
            :when (contains? stage k)]
      (check! (contains? allowed (get stage k)) ::invalid-policy (conj path k)))
    [(merge stage-defaults defaults stage
            {:fn sym :pipeline-index p :hop-index h
             :id (get stage :id (keyword "dao.stream.flow" (str "pipe-" p "-hop-" h)))})
     (when direct? {sym f})]))


(defn- lower-pipeline
  [acc live? p pipeline]
  (let [path [:interpreters p]]
    (check! (and (list? pipeline) (= '-> (first pipeline))
                 (even? (count pipeline)) (<= 4 (count pipeline)))
            ::invalid-pipeline path)
    (let [[state initial] (stream-position acc (second pipeline) (conj path 1))]
      (first
        (reduce (fn [[state inputs] [h [value target]]]
                  (let [position (+ 2 (* 2 h))
                        [stage fns] (parse-stage value live? p h (conj path position))
                        [state outputs] (stream-position state target (conj path (inc position)))
                        id (:id stage)]
                    (check! (not (contains? (:interpreters state) id)) ::duplicate-id path)
                    [(-> state
                         (assoc-in [:interpreters id] (assoc stage :in inputs :out outputs))
                         (update :fns merge fns))
                     outputs]))
                [state initial] (map-indexed vector (partition 2 (drop 2 pipeline))))))))


(defn- alias-key
  [{:keys [mode id envelope]}]
  (case mode
    :attach [mode (:dao.stream/identity envelope)]
    :open [mode (:dao.stream/type envelope) (:dao.stream.journal/backend-id envelope)]
    [mode id]))


(defn- alias-order
  [a b]
  (loop [left (seq (bytes/to-vector (text/utf8-encode (str a))))
         right (seq (bytes/to-vector (text/utf8-encode (str b))))]
    (cond
      (nil? left) (if right -1 0)
      (nil? right) 1
      (= (first left) (first right)) (recur (next left) (next right))
      :else (compare (first left) (first right)))))


(defn- canonicalize
  [streams]
  (reduce
    (fn [[canonical ids errors] group]
      (let [aliases (set (map :id group))
            id (first (sort alias-order aliases))
            chosen (get streams id)
            types (set (map #(get-in % [:envelope :dao.stream/type]) group))
            signatures (set (map #(dissoc % :id :aliases) group))
            code (cond
                   (> (count types) 1) ::cross-transport-alias
                   (> (count signatures) 1) ::alias-conflict)]
        [(assoc canonical id (assoc chosen :aliases aliases))
         (into ids (map #(vector % id) aliases))
         (cond-> errors code (conj {:code code :path [:streams id]}))]))
    [{} {} []] (vals (group-by alias-key (vals streams)))))


(defn- lower-ports
  [stage direction ids streams]
  (mapv
    (fn [i port]
      (let [id (get ids (:stream port) (:stream port))
            retention (get-in streams [id :retention])
            defaults (when (= direction :in)
                       {:anchor :dao.stream/oldest
                        :gap-policy (get stage :gap-policy (retention-policy retention))})]
        (merge defaults
               (select-keys stage (if (= direction :in) [:on-partial-upstream] []))
               {:port (keyword (str (name direction) "-" i))}
               port {:stream id})))
    (range (count (get stage direction))) (get stage direction)))


(defn- graph
  [interpreters feedback?]
  (into {}
        (for [[id stage] interpreters]
          [id (set (for [[producer source] interpreters
                         out (:out source)
                         in (:in stage)
                         :when (and (= (:stream out) (:stream in))
                                    (or feedback? (not (:feedback in))))]
                     producer))])))


(defn- forward-order
  [interpreters]
  (loop [remaining (graph interpreters false) order []]
    (if (empty? remaining)
      order
      (when-let [id (first (sort-by (fn [id]
                                      (let [{:keys [pipeline-index hop-index]} (get interpreters id)]
                                        [pipeline-index hop-index]))
                                    (keep (fn [[id deps]] (when (empty? deps) id)) remaining)))]
        (recur (into {} (map (fn [[k deps]] [k (disj deps id)]) (dissoc remaining id)))
               (conj order id))))))


(defn- reachable
  [edges start]
  (loop [todo (seq (get edges start)) seen #{}]
    (if-let [id (first todo)]
      (if (contains? seen id)
        (recur (next todo) seen)
        (recur (concat (next todo) (get edges id)) (conj seen id)))
      seen)))


(defn- components
  [interpreters]
  (let [edges (graph interpreters true)]
    (set (keep (fn [id]
                 (let [reach (reachable edges id)]
                   (when (contains? reach id)
                     (set (filter #(contains? (reachable edges %) id) reach)))))
               (keys edges)))))


(defn- stream-ids
  [interpreters direction]
  (set (map :stream (mapcat direction interpreters))))


(defn- output-writer-counts
  [interpreters]
  (frequencies (map :stream (mapcat :out interpreters))))


(defn- validate-topology!
  [{:keys [streams interpreters interpreter-order]}]
  (let [order (forward-order interpreters)
        ins (stream-ids (vals interpreters) :in)
        outs (stream-ids (vals interpreters) :out)
        out-counts (output-writer-counts (vals interpreters))
        edges (reduce (fn [edges {:keys [in out]}]
                        (reduce (fn [e p] (update e (:stream p) (fnil into #{}) (map :stream out)))
                                edges in))
                      {} (vals interpreters))]
    (check! order ::cycle-detected [:interpreter-order])
    (check! (= order interpreter-order) ::invalid-order [:interpreter-order])
    (doseq [[id {:keys [mode boundary single-writer?]}] streams]
      (check! (if (= mode :create)
                (and (or (contains? ins id) (= boundary :egress))
                     (or (contains? outs id) (= boundary :ingress)))
                (or (contains? ins id) (contains? outs id)))
              ::unused-stream [:streams id])
      (when single-writer?
        (let [writer-count (+ (if (= boundary :ingress) 1 0)
                              (get out-counts id 0))]
          (check! (<= writer-count 1) ::multiple-writers [:streams id])))
      (when (= boundary :egress)
        (check! (not-any? #(= :ingress (get-in streams [% :boundary])) (reachable edges id))
                ::boundary-feedback-cycle [:streams id])))
    (doseq [component (components interpreters)]
      (let [members (map interpreters component)
            outputs (stream-ids members :out)]
        (check! (some #(or (not (contains? outputs %))
                           (= :ingress (get-in streams [% :boundary]))
                           (not= :create (get-in streams [% :mode]))
                           (contains? (stream-ids (vals (apply dissoc interpreters component)) :out) %))
                      (stream-ids members :in))
                ::unseeded-feedback [:interpreters])))))


(defn- validate-stage!
  [streams id stage]
  (let [path [:interpreters id]
        inputs (:in stage)
        expected-fan (if (= 1 (count inputs)) #{:single} #{:round-robin :declaration-order})]
    (fields! stage (into (disj stage-options :gap-policy :on-partial-upstream)
                         [:in :out :pipeline-index :hop-index]) path)
    (check! (and (= id (:id stage)) (keyword? id)
                 (symbol? (:fn stage)) (namespace (:fn stage))
                 (every? #(and (integer? %) (<= 0 %)) ((juxt :pipeline-index :hop-index) stage))
                 (boolean? (:reducer stage))
                 (or (:reducer stage) (not (contains? stage :init)))
                 (#{:value :event} (:input stage))
                 (#{:value :control} (:result stage))
                 (= :process-local (:replay-policy stage))
                 (contains? expected-fan (:fan-in-order stage))
                 (or (not (contains? stage :args)) (vector? (:args stage))))
            ::invalid-stage path)
    (bounds! stage path [:max-events-per-tick :max-appends-per-tick])
    (doseq [direction [:in :out]]
      (let [ports (get stage direction)]
        (check! (and (vector? ports) (seq ports)) ::invalid-ports (conj path direction))
        (check! (= (count ports) (count (set (map :port ports))))
                ::duplicate-port (conj path direction))
        (doseq [[i port] (map-indexed vector ports)]
          (let [at (conj path direction i)
                {:keys [retention]} (get streams (:stream port))]
            (fields! port (if (= :in direction)
                            #{:port :stream :anchor :feedback :gap-policy :on-partial-upstream}
                            #{:port :stream}) at)
            (check! (and (keyword? (:port port)) (contains? streams (:stream port)))
                    ::invalid-port at)
            (when (= direction :in)
              (check! (and (keyword? (:anchor port))
                           (boolean? (get port :feedback false))
                           (contains? retention-policy retention)
                           (= (retention-policy retention) (:gap-policy port))
                           (contains? #{nil :fault-downstream :end-with-warning}
                                      (:on-partial-upstream port)))
                      ::invalid-input-policy at))))))))


(defn validate-ir
  "Validate canonical process-local flow IR."
  [ir]
  (try
    (inert! ir [] false)
    (fields! ir #{:version :streams :interpreters :interpreter-order} [])
    (check! (and (= 1 (:version ir)) (map? (:streams ir)) (map? (:interpreters ir))
                 (vector? (:interpreter-order ir))) ::invalid-root [])
    (doseq [[id {:keys [aliases envelope retention boundary mode single-writer?] :as declaration}] (:streams ir)]
      (let [path [:streams id]]
        (fields! declaration #{:id :aliases :mode :envelope :retention :boundary :single-writer?} path)
        (check! (and (keyword? id) (= id (:id declaration))
                     (set? aliases) (every? keyword? aliases)
                     (= id (first (sort alias-order aliases)))
                     (contains? #{nil :ingress :egress} boundary)
                     (or (nil? single-writer?) (boolean? single-writer?))
                     (or (nil? retention) (contains? retention-policy retention))
                     (not (and (= retention :complete)
                               (= :dao.stream/ringbuffer (:dao.stream/type envelope)))))
                ::invalid-stream path)
        (stream-declaration id (assoc envelope ::mode mode) path)
        (check! (not-any? #(or (= % :dao.stream/anchor)
                               (= "dao.stream.flow" (namespace %))) (keys envelope))
                ::invalid-envelope path)))
    (let [[canonical _ errors] (canonicalize (:streams ir))
          aliases (mapcat :aliases (vals (:streams ir)))
          coordinates (map (juxt :pipeline-index :hop-index) (vals (:interpreters ir)))]
      (check! (= (count coordinates) (count (set coordinates))) ::duplicate-hop [:interpreters])
      (check! (= (count aliases) (count (set aliases))) ::duplicate-id [:streams])
      (doseq [[id stage] (:interpreters ir)] (validate-stage! (:streams ir) id stage))
      (if (seq errors)
        {::outcome ::invalid-ir :errors errors}
        (do
          (check! (= (count canonical) (count (:streams ir))) ::noncanonical-alias [:streams])
          (validate-topology! ir)
          {::outcome ::ok})))
    (catch #?(:cljd Object :clj Exception :default :default) e
      {::outcome ::invalid-ir :errors [(or (ex-data e) {:code ::invalid-ir :path []})]})))


(defn- normalize*
  [surface live?]
  (try
    (inert! surface [] live?)
    (fields! surface #{::version :streams :interpreters} [])
    (check! (and (= 1 (::version surface)) (map? (:streams surface))
                 (vector? (:interpreters surface))) ::invalid-root [])
    (let [declared (into {}
                         (for [[id spec] (:streams surface)
                               :let [path [:streams id]]]
                           (do (check! (and (keyword? id) (not (reserved? id))) ::invalid-id path)
                               [id (stream-declaration id (payload spec path) path)])))
          lowered (reduce (fn [acc [p pipeline]] (lower-pipeline acc live? p pipeline))
                          {:anonymous 0 :streams declared :interpreters {} :fns {}}
                          (map-indexed vector (:interpreters surface)))
          [streams ids errors] (canonicalize (:streams lowered))
          interpreters (into {}
                             (for [[id stage] (:interpreters lowered)]
                               [id (-> stage
                                       (assoc :in (lower-ports stage :in ids streams)
                                              :out (lower-ports stage :out ids streams)
                                              :fan-in-order (get stage :fan-in-order
                                                                 (if (= 1 (count (:in stage)))
                                                                   :single :round-robin)))
                                       (dissoc :gap-policy :on-partial-upstream))]))
          ir {:version 1 :streams streams :interpreters interpreters
              :interpreter-order (or (forward-order interpreters) [])}
          validation (validate-ir ir)
          errors (into errors (:errors validation))]
      (if (seq errors)
        {::outcome ::invalid-surface :errors errors}
        (cond-> {::outcome ::ok :ir ir} live? (assoc :fns (:fns lowered)))))
    (catch #?(:cljd Object :clj Exception :default :default) e
      {::outcome ::invalid-surface :errors [(merge {:code (if (:dao.stream.literal/error (ex-data e)) ::invalid-literal ::invalid-surface)
                                                    :path (or (:dao.stream.literal/path (ex-data e)) [])}
                                                   (ex-data e))]})))


(defn normalize
  "Lower an inert surface document to canonical IR."
  [surface-doc]
  (normalize* surface-doc false))


(defn normalize-live
  "Lower a surface document and collect its host callables."
  [surface-doc]
  (normalize* surface-doc true))


(def ^:private budgets
  {:max-events-per-tick 64 :max-appends-per-tick 64 :max-control-events-per-tick 16})


(defn- stream-ok?
  [r]
  (= :dao.stream/ok (:dao.stream/outcome r)))


(defn- attempt
  [f]
  (try (f)
       (catch #?(:cljd Object :clj Exception :default :default) _
         {:dao.stream/outcome :dao.stream/transport-error})))


(defn- cursor!
  [handle anchor path]
  (let [r (stream/cursor handle anchor)]
    (check! (and (stream-ok? r) (some? (:dao.stream/cursor r))) ::cursor-failed path)
    (:dao.stream/cursor r)))


(defn- boundary-writer
  [descriptor-handle writer-handle fenced]
  (reify

    stream/IDaoStreamDescriptor

    (descriptor [_] (stream/descriptor descriptor-handle))


    stream/IDaoStreamWriter

    (append!
      [_ value]
      (if @fenced
        {:dao.stream/outcome :dao.stream/closed}
        (stream/append! writer-handle value)))))


(defn- boundary-reader
  [handle released]
  (reify

    stream/IDaoStreamDescriptor

    (descriptor [_] (stream/descriptor handle))


    stream/IDaoStreamReader

    (cursor
      [_ anchor]
      (if @released {:dao.stream/outcome :dao.stream/closed} (stream/cursor handle anchor)))

    (next
      [_ cursor]
      (if @released {:dao.stream/outcome :dao.stream/end} (stream/next handle cursor)))


    stream/IDaoStreamClosable

    (close!
      [_]
      (reset! released true)
      {:dao.stream/outcome :dao.stream/ok})))


(def ^:private mode-op
  {:create :dao.stream/create :attach :dao.stream/attach :open :dao.stream/open})


(defn- transport
  [opts declaration]
  (get-in opts [:transports (get-in declaration [:envelope :dao.stream/type])]))


(defn- internal-streams
  [interpreters component]
  (let [members (map interpreters component)]
    (set/intersection (stream-ids members :in) (stream-ids members :out))))


(defn- validate-host!
  [{:keys [streams interpreters]} opts]
  (fields! opts (into (set (keys budgets))
                      [:fns :transports :backends :boundary-writers :lifecycle :run-id :code-versions]) [])
  (bounds! opts [] (keys budgets))
  (doseq [k [:fns :transports :backends :boundary-writers :code-versions]
          :when (contains? opts k)]
    (check! (map? (get opts k)) ::invalid-host [k]))
  (doseq [[sym f] (:fns opts)]
    (check! (and (symbol? sym) (namespace sym) (callable? f)) ::invalid-host [:fns sym]))
  (doseq [[sym version] (:code-versions opts)]
    (check! (and (symbol? sym) (namespace sym) (some? version)) ::invalid-host [:code-versions sym])
    (inert! version [:code-versions sym] false))
  (let [lifecycle (:lifecycle opts)]
    (check! (and (stream/reader? lifecycle) (stream/writer? lifecycle)
                 (stream/descriptor? lifecycle)) ::invalid-lifecycle [:lifecycle]))
  (let [inputs (stream-ids (vals interpreters) :in)
        outputs (stream-ids (vals interpreters) :out)]
    (doseq [[sid binding] (:boundary-writers opts)]
      (let [path [:boundary-writers sid]]
        (fields! binding #{:finite :settlement-stream} path)
        (check! (and (contains? streams sid)
                     (stream/reader? (:settlement-stream binding))
                     (or (not (contains? binding :finite))
                         (and (true? (:finite binding)) (= :open (get-in streams [sid :mode]))
                              (contains? inputs sid) (not (contains? outputs sid))
                              (nil? (get-in streams [sid :boundary])))))
                ::invalid-boundary-writer path)))
    (doseq [[sid {:keys [mode retention envelope boundary single-writer?] :as declaration}] streams]
      (let [t (transport opts declaration)
            path [:streams sid]
            writer? (or (contains? outputs sid) (= :ingress boundary))
            writers-map (:writers t)]
        (check! (and (callable? (get t (mode-op mode)))
                     (set? (:retention-classes t))
                     (or (nil? writers-map) (map? writers-map))
                     (every? #(boolean? (get t %))
                             [:clean-failure? :durable-identity? :immediately-readable?
                              :requires-remote-evidence?])
                     (or (nil? retention) (contains? (:retention-classes t) retention)))
                ::invalid-transport path)
        (when (and single-writer? writer?)
          (check! (contains? writers-map sid) ::missing-writer-authority path))
        (when (and (map? writers-map) (contains? writers-map sid))
          (let [injected (get writers-map sid)]
            (check! (stream/writer? injected) ::invalid-handle path)
            (when (stream/descriptor? injected)
              (let [d (stream/descriptor injected)]
                (check! (and (stream-ok? d)
                             (some? (:dao.stream/identity d))
                             (or (not= :attach mode)
                                 (= (:dao.stream/identity envelope) (:dao.stream/identity d))))
                        ::identity-mismatch path)))))
        (when (= :open mode)
          (check! (callable? (get-in opts [:backends (:dao.stream.journal/backend-id envelope)]))
                  ::missing-backend path))
        (when (or (= :ingress boundary)
                  (:requires-remote-evidence? t)
                  (and (contains? inputs sid)
                       (or (= :open mode) (not (contains? outputs sid)))))
          (check! (contains? (:boundary-writers opts) sid) ::missing-boundary-writer path)))))
  (doseq [component (components interpreters)
          sid (internal-streams interpreters component)]
    (check! (true? (:immediately-readable? (transport opts (get streams sid))))
            ::feedback-not-immediately-readable [:streams sid])))


(defn- resolve-stage
  [opts stage]
  (let [f (get-in opts [:fns (:fn stage)])
        path [:interpreters (:id stage)]]
    (check! (callable? f) ::missing-callable path)
    (let [resolved (if (contains? stage :args) (apply f (:args stage)) f)]
      (check! (callable? resolved) ::invalid-factory path)
      (assoc stage :call resolved :state (:init stage) :scan 0 :quantum-used 0 :status :active))))


(defn- acquire!
  [opts acquired sid {:keys [mode envelope] :as declaration}]
  (let [operation (get (transport opts declaration) (mode-op mode))
        path [:streams sid]
        opened? (= :open mode)
        backend (when opened?
                  ((get-in opts [:backends (:dao.stream.journal/backend-id envelope)])))
        backend (if-let [wrapped (:dao.stream.journal.file/backend backend)] wrapped backend)
        release (or (:dao.stream.journal/release! backend) (:dao.stream.journal.file/close! backend))
        _ (when release (swap! acquired conj release))
        result (operation (if opened? backend envelope))
        handle (:dao.stream/handle result)]
    (check! (and (stream-ok? result) (some? handle)) ::acquisition-failed path)
    (when (and (not opened?) (stream/closable? handle))
      (swap! acquired conj #(stream/close! handle)))
    (let [d (stream/descriptor handle)
          identity (:dao.stream/identity d)]
      (check! (and (stream-ok? d) (some? identity)
                   (or (not= :attach mode) (= (:dao.stream/identity envelope) identity)))
              ::identity-mismatch path)
      {:handle handle :identity identity :release release
       :capabilities (transport opts declaration)})))


(defn- bind-stream
  [opts readers writers sid declaration entry]
  (let [{:keys [handle identity capabilities]} entry
        {:keys [boundary]} declaration
        {:keys [settlement-stream finite]} (get-in opts [:boundary-writers sid])
        path [:streams sid]
        reader? (or (contains? readers sid) (= :egress boundary))
        writer? (or (contains? writers sid) (= :ingress boundary))
        injected-writer (get-in capabilities [:writers sid])
        writer-handle (or injected-writer handle)
        fenced (when (= :ingress boundary) (atom false))
        released (when (= :egress boundary) (atom false))
        tail (when finite (cursor! handle :dao.stream/newest path))]
    (check! (and (or (not reader?) (stream/reader? handle))
                 (or (not writer?) (stream/writer? writer-handle))) ::invalid-handle path)
    (when (and injected-writer (stream/descriptor? injected-writer))
      (let [d (stream/descriptor injected-writer)]
        (check! (and (stream-ok? d) (= identity (:dao.stream/identity d)))
                ::identity-mismatch path)))
    (cond-> (merge declaration entry {:writer-handle writer-handle})
      fenced (assoc :fenced fenced :boundary-binding {:writer (boundary-writer handle writer-handle fenced)})
      released (assoc :reader-released released
                      :boundary-binding {:reader (boundary-reader handle released)
                                         :cursor (cursor! handle :dao.stream/oldest path)})
      settlement-stream (assoc :settlement-stream settlement-stream
                               :settlement-cursor (cursor! settlement-stream :dao.stream/oldest path))
      finite (assoc :finite {:dao.stream/identity identity ::tail-cursor tail}))))


(defn boot!
  "Bind a validated flow to host transports and callables."
  [ir host-opts]
  (let [validation (validate-ir ir)
        acquired (atom [])]
    (if (not= ::ok (::outcome validation))
      validation
      (try
        (validate-host! ir host-opts)
        (let [{:keys [streams interpreters interpreter-order]} ir
              lifecycle (:lifecycle host-opts)
              descriptor (stream/descriptor lifecycle)
              lifecycle-identity (:dao.stream/identity descriptor)
              lifecycle-type (get-in descriptor [:dao.stream/descriptor :dao.stream/type])
              _ (check! (and (stream-ok? descriptor) (some? lifecycle-identity)
                             (or (#{:dao.stream/memory-log :dao.stream/journal} lifecycle-type)
                                 (contains? (get-in host-opts [:transports lifecycle-type :retention-classes])
                                            :complete)))
                        ::invalid-lifecycle [:lifecycle])
              _ (doseq [stage (vals interpreters)]
                  (check! (contains? (:fns host-opts) (:fn stage))
                          ::missing-callable [:interpreters (:id stage)]))
              stages (into {} (map (fn [id] [id (resolve-stage host-opts (get interpreters id))])
                                   interpreter-order))
              readers (stream-ids (vals stages) :in)
              writers (stream-ids (vals stages) :out)
              handles (into {}
                            (for [[id declaration] streams]
                              (let [entry (acquire! host-opts acquired id declaration)
                                    _ (check! (not= lifecycle-identity (:identity entry))
                                              ::lifecycle-alias [:streams id])]
                                [id (bind-stream host-opts readers writers id declaration entry)])))
              bound (into {}
                          (for [[id stage] stages]
                            [id (update stage :in
                                        (fn [ports]
                                          (mapv (fn [{:keys [stream anchor] :as port}]
                                                  (assoc port :status :active
                                                         :cursor (cursor! (get-in handles [stream :handle])
                                                                          anchor [:interpreters id :in])))
                                                ports)))]))
              finite (into {} (keep (fn [[id entry]] (when-let [f (:finite entry)] [id f])) handles))]
          (cond-> {::outcome ::ok
                   :runtime {:streams handles :interpreters bound :interpreter-order interpreter-order
                             :components (components interpreters) :lifecycle lifecycle
                             :budgets (merge budgets (select-keys host-opts (keys budgets)))
                             :control-order (vec (sort alias-order (keys handles))) :control-scan 0}
                   :boundary (into {} (keep (fn [[id entry]]
                                              (when-let [binding (:boundary-binding entry)] [id binding]))
                                            handles))}
            (seq finite) (assoc :finite finite)))
        (catch #?(:cljd Object :clj Exception :default :default) e
          (doseq [release (reverse @acquired)] (attempt release))
          (let [error (ex-data e)]
            {::outcome (get error :code ::boot-failed) :error error}))))))


(defn- publication
  [{:keys [reducer result state out]} value]
  (if (= :value result)
    {:state (if reducer value state)
     :items (if reducer [] (mapv #(vector (:stream %) value) out))}
    (let [emits (::emit value)
          ports (set (map :port out))]
      (check! (and (map? value) (every? #{::state ::emit ::halt} (keys value)) (= reducer (contains? value ::state))
                   (contains? #{true false nil} (::halt value))
                   (or (nil? emits) (vector? emits)
                       (and (map? emits)
                            (every? (fn [[port values]]
                                      (and (contains? ports port) (vector? values))) emits))))
              ::invalid-control [])
      {:state (if reducer (::state value) state)
       :halt (::halt value)
       :items (vec (for [{:keys [port stream]} out
                         item (if (map? emits) (get emits port) emits)]
                     [stream item]))})))


(defn- invoke
  [{:keys [call input reducer state] :as stage} port result]
  (let [value (:dao.stream/value result)
        v (if (= :event input) (assoc (select-keys port [:port :stream]) :value value) value)
        called (try {:value (if reducer (call state v) (call v))}
                    (catch #?(:cljd Object :clj Exception :default :default) _
                      {:fault ::callable-exception}))]
    (if (:fault called)
      called
      (try {:publication (publication stage (:value called))}
           (catch #?(:cljd Object :clj Exception :default :default) _
             {:fault ::invalid-control})))))


(defn- fault-stage
  [stage fault]
  (assoc stage :status :faulted :reason :producer-fault
         :fault (assoc fault ::producer (:id stage))))


(defn- terminal?
  [stage]
  (contains? #{:ended :faulted} (:status stage)))


(defn- append-class
  [r clean?]
  (let [outcome (:dao.stream/outcome r)]
    (cond
      (= outcome :dao.stream/ok) :accepted
      (or (not (contains? stream/outcomes-append outcome))
          (and (= outcome :dao.stream/transport-error) (not clean?))) :uncertain
      (and (#{:dao.stream/full :dao.stream/refused :dao.stream/transport-error} outcome)
           (true? (:dao.stream/retry? r))) :retry
      :else :terminal)))


(defn- finish-port
  [stage i retention disposition]
  (let [port (get-in stage [:in i])
        reason (::reason disposition)
        partial? (= :partial (::disposition disposition))]
    (if (and partial?
             (= :fault-downstream
                (get port :on-partial-upstream
                     (if (or (= :upstream-warning reason) (not= :complete retention))
                       :end-with-warning :fault-downstream))))
      (-> stage
          (assoc-in [:in i :status] :faulted)
          (fault-stage {::outcome ::partial-upstream ::reason reason :cursor (:cursor port)}))
      (cond-> (assoc-in stage [:in i :status] :ended)
        (and partial? (nil? (:reason stage))) (assoc :reason :upstream-warning)))))


(defn- fault-port
  [stage i fault]
  (-> stage
      (assoc-in [:in i :status] :faulted)
      (fault-stage {::outcome fault :cursor (get-in stage [:in i :cursor])})))


(defn- reattach
  [stage i {:keys [capabilities envelope identity]}]
  (let [tries (get-in stage [:in i :reattach-attempts] 0)]
    (if (>= tries 16)
      (fault-port stage i ::reattach-exhausted)
      (let [stage (update-in stage [:in i :reattach-attempts] (fnil inc 0))
            r (attempt #((:dao.stream/attach capabilities) envelope))
            handle (:dao.stream/handle r)]
        (if (and (stream-ok? r) (stream/reader? handle))
          (if (= identity (:dao.stream/identity (attempt #(stream/descriptor handle))))
            (do (when-let [previous (get-in stage [:in i :attachment])]
                  (when (stream/closable? previous) (attempt #(stream/close! previous))))
                (-> stage
                    (assoc-in [:in i :attachment] handle)
                    (assoc-in [:in i :status] :reattaching)))
            (do (when (stream/closable? handle) (attempt #(stream/close! handle)))
                (fault-port stage i ::identity-mismatch)))
          (if (true? (:dao.stream/retry? r))
            (assoc-in stage [:in i :status] :reattaching)
            (fault-port stage i ::reattach-failed)))))))


(defn- probe
  [stage i entry]
  (let [{:keys [handle disposition mode retention]} entry
        {:keys [cursor gap-policy attachment] :as port} (get-in stage [:in i])
        tail (::tail-cursor disposition)]
    (if (and (some? tail) (= cursor tail)
             (or (not= mode :attach) attachment (not= :awaiting-settlement (:status port))))
      [(finish-port stage i retention disposition) :progress nil]
      (let [r (attempt #(stream/next (or attachment handle) cursor))
            successor (:dao.stream/cursor r)
            outcome (:dao.stream/outcome r)]
        (cond
          (and (= :dao.stream/ok outcome) (stream/valid-outcome? :next r))
          (let [{:keys [publication fault]} (invoke stage port r)]
            [(if fault
               (fault-port stage i fault)
               (-> stage
                   (assoc-in [:in i :status] :publishing)
                   (assoc :pending (assoc publication :input i :cursor successor :accepted 0))))
             :progress nil])

          (and (= :dao.stream/gap outcome) (some? successor) (#{:adopt :reconcile} gap-policy))
          [(-> stage (assoc-in [:in i :cursor] successor) (assoc-in [:in i :status] :active))
           :progress (cond-> {::stream (:stream port) ::reason :evicted}
                       (= :reconcile gap-policy)
                       (assoc ::pre-gap-cursor cursor ::recovery-cursor successor))]

          (= :dao.stream/blocked outcome)
          (if (and disposition (>= (get port :drain-polls 0) 64))
            [(fault-port stage i ::drain-exhausted) :progress nil]
            [(cond-> (assoc-in stage [:in i :status] :blocked)
               disposition (update-in [:in i :drain-polls] (fnil inc 0)))
             :blocked nil])

          (= :dao.stream/end outcome)
          (cond
            (and (nil? disposition) (:missing-settlement? entry))
            [(fault-port stage i ::missing-settlement) :progress nil]
            (nil? disposition) [(assoc-in stage [:in i :status] :awaiting-settlement) :idle nil]
            (and (= mode :attach) (nil? attachment))
            [(reattach stage i entry) :progress nil]
            (and (some? tail) (not= cursor tail))
            [(fault-port stage i ::tail-mismatch) :progress nil]
            :else [(finish-port stage i retention disposition) :progress nil])

          (and (#{:dao.stream/refused :dao.stream/transport-error} outcome) (true? (:dao.stream/retry? r)))
          [(assoc-in stage [:in i :status] :read-stalled) :idle nil]

          :else [(-> stage
                     (assoc-in [:in i :status] :faulted)
                     (fault-stage {::outcome (if (or (nil? outcome) (= :dao.stream/ok outcome)) ::malformed-outcome outcome) :cursor cursor}))
                 :progress nil])))))


(defn- advance-scan
  [stage quantum force?]
  (let [used (inc (:quantum-used stage))]
    (if (or force? (>= used quantum))
      (assoc stage :scan (mod (inc (:scan stage)) (count (:in stage))) :quantum-used 0)
      (assoc stage :quantum-used used))))


(defn- run-stage
  [{:keys [streams budgets]} stage]
  (let [read-limit (get stage :max-events-per-tick (:max-events-per-tick budgets))
        write-limit (get stage :max-appends-per-tick (:max-appends-per-tick budgets))
        n (count (:in stage))
        quantum (if (= :declaration-order (:fan-in-order stage)) (max 1 (quot read-limit n)) 1)]
    (loop [stage stage reads read-limit writes write-limit idle 0 stalled #{} changed? false diagnostics []]
      (let [{:keys [pending scan]} stage]
        (cond
          (terminal? stage) [stage false changed? diagnostics]

          pending
          (let [{:keys [accepted items input cursor state halt]} pending]
            (cond
              (= accepted (count items))
              (recur (-> stage
                         (dissoc :pending)
                         (assoc :state state :status (if halt :ended :active))
                         (assoc-in [:in input :cursor] cursor)
                         (assoc-in [:in input :status] :active))
                     reads writes 0 stalled true diagnostics)

              (zero? writes) [stage true changed? diagnostics]

              :else
              (let [[sid value :as item] (nth items accepted)
                    {:keys [handle writer-handle capabilities]} (get streams sid)
                    r (attempt #(stream/append! (or writer-handle handle) value))]
                (case (append-class r (:clean-failure? capabilities))
                  :accepted (recur (-> stage (update-in [:pending :accepted] inc) (update :pending dissoc :retrying?))
                                   reads (dec writes) 0 stalled true diagnostics)
                  :retry [(assoc-in stage [:pending :retrying?] true) true changed? diagnostics]
                  (let [class (append-class r (:clean-failure? capabilities))
                        fault (cond-> {::producer (:id stage) ::outcome (:dao.stream/outcome r)
                                       :cursor (get-in stage [:in input :cursor])
                                       :accepted-prefix (subvec items 0 accepted)}
                                (= :uncertain class) (assoc :uncertain-item item))]
                    [(fault-stage (assoc-in stage [:in input :status] :faulted) fault)
                     false true (conj diagnostics fault)])))))

          (every? #(= :ended (:status %)) (:in stage))
          [(assoc stage :status :ended) false true diagnostics]

          (>= idle n) [stage false changed? diagnostics]
          (zero? reads) [stage true changed? diagnostics]

          (or (contains? stalled scan) (= :ended (get-in stage [:in scan :status])))
          (recur (advance-scan stage quantum true) reads writes (inc idle) stalled changed? diagnostics)

          :else
          (let [port (get-in stage [:in scan])
                [updated activity diagnostic] (probe stage scan (get streams (:stream port)))
                progress? (= :progress activity)
                fault (:fault updated)]
            (recur (advance-scan updated quantum (not progress?)) (dec reads) writes
                   (if progress? 0 (inc idle))
                   (cond-> stalled (= :read-stalled (get-in updated [:in scan :status])) (conj scan))
                   (or changed? progress?)
                   (cond-> diagnostics diagnostic (conj diagnostic) fault (conj fault)))))))))


(defn- producers
  [runtime sid]
  (filter #(some (fn [port] (= sid (:stream port))) (:out %))
          (vals (:interpreters runtime))))


(defn- poll-writer
  [sid entry]
  (let [{:keys [settlement-stream settlement-cursor identity finite signal]} entry]
    (if (or (nil? settlement-stream) signal (:missing-settlement? entry))
      [entry nil]
      (let [r (attempt #(stream/next settlement-stream settlement-cursor))
            v (:dao.stream/value r)
            tail (::tail-cursor v)]
        (case (:dao.stream/outcome r)
          :dao.stream/ok
          (let [entry (assoc entry :settlement-cursor (:dao.stream/cursor r))]
            (if (and (map? v) (= sid (::stream v)) (= identity (:dao.stream/identity v))
                     (true? (::writer-settled? v))
                     (or (nil? (::fault v)) (map? (::fault v)))
                     (or (stream/closable? (:handle entry)) (some? tail))
                     (or (nil? finite) (= tail (::tail-cursor finite))))
              (do (when-let [fence (:fenced entry)] (reset! fence true))
                  [(assoc entry :signal v) nil])
              [entry {::stream sid ::outcome ::invalid-settlement}]))
          :dao.stream/blocked [entry nil]
          [(assoc entry :missing-settlement? true)
           {::stream sid ::outcome ::missing-settlement}])))))


(defn- partial-reason
  [stages {:keys [signal evicted? disposition]}]
  (let [reasons (cond-> (set (keep :reason stages))
                  (= :partial (::disposition disposition)) (conj (::reason disposition)))]
    (cond
      (or (some #(= :faulted (:status %)) stages)
          (some? (::fault signal))
          (contains? reasons :producer-fault)) :producer-fault
      (or evicted? (contains? reasons :evicted)) :evicted
      (contains? reasons :interrupted) :interrupted
      (contains? reasons :upstream-warning) :upstream-warning)))


(defn- ready-to-settle?
  [stages {:keys [signal settlement-stream]}]
  (and (every? terminal? stages) (or (nil? settlement-stream) signal)))


(defn- owner-close-pending?
  [{:keys [disposition mode owner-closed?]}]
  (and disposition (= :create mode) (::closable? disposition) (not owner-closed?)))


(defn- terminal-record
  [runtime sid entry]
  (let [stages (producers runtime sid)
        {:keys [handle identity mode signal settlement-stream]} entry]
    (when (ready-to-settle? stages entry)
      (let [stage-faults (keep (fn [stage]
                                 (when-let [fault (:fault stage)]
                                   (assoc fault ::producer (:id stage)))) stages)
            external-fault (::fault signal)
            faults (cond-> (vec stage-faults) external-fault (conj external-fault))
            reason (partial-reason stages entry)
            local-attachment? (and (= mode :attach) (nil? settlement-stream))
            closable? (and (not local-attachment?) (stream/closable? handle))
            tail (cond
                   (and (= mode :attach) (not local-attachment?)) (::tail-cursor signal)
                   (not closable?) (or (when (:finite entry) (::tail-cursor signal))
                                       (:dao.stream/cursor
                                         (attempt #(stream/cursor handle :dao.stream/newest)))))]
        (when (or closable? tail)
          (cond-> {::stream sid :dao.stream/identity identity ::disposition (if reason :partial :complete)
                   ::closable? closable? ::tail-cursor tail ::faults faults}
            reason (assoc ::reason reason)))))))


(defn- settle-stream
  [runtime sid entry]
  (cond
    (owner-close-pending? entry)
    (let [result (attempt #(stream/close! (:handle entry)))]
      (if (stream-ok? result)
        [(assoc entry :owner-closed? true) nil]
        [entry {::stream sid ::outcome ::close-failed}]))

    (or (:disposition entry) (:settlement-fault entry)) [entry nil]

    :else
    (if-let [disposition (or (:candidate-disposition entry) (terminal-record runtime sid entry))]
      (let [r (attempt #(stream/append! (:lifecycle runtime) disposition))
            class (append-class r false)]
        (case class
          :accepted (settle-stream runtime sid (assoc entry :disposition disposition))
          :retry [(assoc entry :candidate-disposition disposition) nil]
          [(assoc entry :settlement-fault r) {::stream sid ::outcome ::settlement-failed}]))
      [entry nil])))


(defn- control-pass
  [{:keys [control-order control-scan budgets] :as runtime}]
  (let [n (count control-order)]
    (loop [rt runtime i control-scan left (min n (:max-control-events-per-tick budgets))
           diagnostics [] visited #{}]
      (if (zero? left)
        [(assoc rt :control-scan i) diagnostics visited]
        (let [sid (nth control-order i)
              entry (get-in rt [:streams sid])
              [entry poll-diagnostic] (poll-writer sid entry)
              [entry settle-diagnostic] (settle-stream rt sid entry)]
          (recur (assoc-in rt [:streams sid] entry) (mod (inc i) n) (dec left)
                 (cond-> diagnostics
                   poll-diagnostic (conj poll-diagnostic)
                   settle-diagnostic (conj settle-diagnostic))
                 (conj visited sid)))))))


(defn- settle-component
  [runtime internal live]
  (loop [rt runtime]
    (let [reasons (into {} (map (fn [sid]
                                  [sid (partial-reason (producers rt sid) (get-in rt [:streams sid]))])
                                internal))
          updated (reduce
                    (fn [r id]
                      (update-in r [:interpreters id]
                                 (fn [stage]
                                   (reduce-kv
                                     (fn [st i port]
                                       (let [sid (:stream port)
                                             reason (get reasons sid)]
                                         (if (and reason (not (terminal? st))
                                                  (not= :faulted (:status port)))
                                           (finish-port st i (get-in rt [:streams sid :retention])
                                                        {::disposition :partial ::reason reason})
                                           st)))
                                     stage (:in stage)))))
                    rt (map :id live))]
      (if (= (:interpreters updated) (:interpreters rt))
        (reduce (fn [r id]
                  (update-in r [:interpreters id]
                             (fn [stage]
                               (if (terminal? stage)
                                 stage
                                 (-> stage
                                     (assoc :status :ended)
                                     (update :in (fn [ports]
                                                   (mapv #(if (= :blocked (:status %))
                                                            (assoc % :status :ended) %)
                                                         ports))))))))
                rt (map :id live))
        (recur updated)))))


(defn- settle-components
  [runtime changed]
  (reduce
    (fn [rt component]
      (let [stages (:interpreters rt)
            internal (internal-streams stages component)
            live (remove terminal? (map stages component))]
        (if (and (seq live) (not-any? changed component)
                 (every? (fn [sid]
                           (and (every? #(or (contains? component (:id %)) (terminal? %))
                                        (producers rt sid))
                                (let [entry (get-in rt [:streams sid])]
                                  (or (nil? (:settlement-stream entry)) (:signal entry)))))
                         internal)
                 (every? (fn [stage]
                           (and (nil? (:pending stage))
                                (every? (fn [port]
                                          (if (and (contains? internal (:stream port))
                                                   (some #(and (contains? component (:id %))
                                                               (not (terminal? %)))
                                                         (producers rt (:stream port))))
                                            (or (= :ended (:status port))
                                                (and (= :blocked (:status port))
                                                     (nil? (get-in rt [:streams (:stream port) :disposition]))))
                                            (and (= :ended (:status port))
                                                 (some? (get-in rt [:streams (:stream port) :disposition])))))
                                        (:in stage))))
                         live))
          (settle-component rt internal live)
          rt)))
    runtime (:components runtime)))


(defn step!
  "Run one bounded scheduling turn."
  [runtime]
  (let [[rt busy? changed diagnostics]
        (reduce
          (fn [[rt busy? changed diagnostics] id]
            (let [[stage runnable? progress? notes] (run-stage rt (get-in rt [:interpreters id]))
                  rt (reduce (fn [r note]
                               (if (= :evicted (::reason note))
                                 (assoc-in r [:streams (::stream note) :evicted?] true)
                                 r))
                             (assoc-in rt [:interpreters id] stage) notes)]
              [rt (or busy? runnable?) (cond-> changed progress? (conj id)) (into diagnostics notes)]))
          [runtime false #{} []] (:interpreter-order runtime))
        [controlled control-notes visited] (control-pass rt)
        changed-streams (into (stream-ids (map (:interpreters rt) changed) :out)
                              (keep (fn [[sid entry]]
                                      (when (not= (select-keys entry [:signal :disposition])
                                                  (select-keys (get-in rt [:streams sid]) [:signal :disposition]))
                                        sid))
                                    (:streams controlled)))
        changed (into changed (keep (fn [[id stage]]
                                      (when (some #(contains? changed-streams (:stream %)) (:in stage))
                                        id))
                                    (:interpreters controlled)))
        settled (settle-components controlled changed)
        component-notes (keep (fn [id]
                                (let [fault (get-in settled [:interpreters id :fault])]
                                  (when (and (map? fault)
                                             (nil? (get-in controlled [:interpreters id :fault])))
                                    fault)))
                              (:interpreter-order settled))
        pending-control-work?
        (and (< (count visited) (count (:control-order settled)))
             (some (fn [sid]
                     (let [entry (get-in settled [:streams sid])]
                       (or (owner-close-pending? entry)
                           (and (nil? (:disposition entry))
                                (nil? (:settlement-fault entry))
                                (ready-to-settle? (producers settled sid) entry)))))
                   (remove visited (:control-order settled))))
        component-progress? (not= (:interpreters settled) (:interpreters rt))
        ;; An append, read or transition invalidates earlier probes in its component.
        restart (into #{} (mapcat identity (filter #(some changed %) (:components rt))))
        settled (reduce (fn [runtime id]
                          (update-in runtime [:interpreters id :in]
                                     (fn [ports]
                                       (mapv #(if (= :blocked (:status %))
                                                (assoc % :status :active) %) ports))))
                        settled restart)
        control-progress? (or (not= (:streams controlled) (:streams rt))
                              (some (fn [entry]
                                      (and (:candidate-disposition entry)
                                           (nil? (:disposition entry))
                                           (nil? (:settlement-fault entry))))
                                    (vals (:streams controlled))))]
    {:runtime settled :busy? (boolean (or busy? (seq changed) control-progress?
                                          component-progress? pending-control-work?))
     :diagnostics (into (into diagnostics control-notes) component-notes)}))


(defn- release-entry
  [entry]
  (let [{:keys [mode handle release released?]} entry
        action (case mode
                 :attach (when (stream/closable? handle) #(stream/close! handle))
                 :open release
                 nil)]
    (if (or released? (nil? action))
      (assoc entry :released? true)
      (let [r (attempt action)]
        (if (or (nil? r) (stream-ok? r))
          (assoc entry :released? true)
          entry)))))


(defn- release-ports
  [runtime]
  (reduce
    (fn [rt id]
      (update-in rt [:interpreters id :in]
                 (fn [ports]
                   (mapv (fn [{:keys [attachment] :as port}]
                           (if (or (nil? attachment) (not (stream/closable? attachment))
                                   (stream-ok? (attempt #(stream/close! attachment))))
                             (dissoc port :attachment)
                             port))
                         ports))))
    runtime (:interpreter-order runtime)))


(defn close!
  "Fence, drain, settle, and release a flow."
  [runtime]
  (doseq [entry (vals (:streams runtime)) :when (:fenced entry)]
    (reset! (:fenced entry) true))
  (let [[rt diagnostics drained?]
        (loop [rt runtime steps 64 diagnostics []]
          (if (zero? steps)
            [rt diagnostics false]
            (let [result (step! rt)
                  diagnostics (into diagnostics (:diagnostics result))]
              (if (:busy? result)
                (recur (:runtime result) (dec steps) diagnostics)
                [(:runtime result) diagnostics true]))))
        evidence? (every? #(or (nil? (:settlement-stream %)) (:signal %)) (vals (:streams rt)))
        rt (if evidence?
             (reduce (fn [r id]
                       (let [stage (get-in r [:interpreters id])]
                         (if (or (terminal? stage)
                                 (and (not (get-in stage [:pending :retrying?]))
                                      (or (not drained?) (:pending stage)))
                                 (some #(= :awaiting-settlement (:status %)) (:in stage)))
                           r
                           (assoc-in r [:interpreters id]
                                     (cond-> (assoc stage :status :ended :reason :interrupted)
                                       (:pending stage)
                                       (assoc :fault {:accepted-prefix
                                                      (subvec (get-in stage [:pending :items]) 0
                                                              (get-in stage [:pending :accepted]))})
                                       true (dissoc :pending))))))
                     rt (:interpreter-order rt))
             rt)
        [rt notes] (control-pass rt)
        diagnostics (into diagnostics notes)
        readers? (every? (fn [entry]
                           (or (nil? (:reader-released entry)) @(:reader-released entry)))
                         (vals (:streams rt)))
        settled? (every? (fn [entry]
                           (and (:disposition entry)
                                (or (not= :create (:mode entry))
                                    (not (::closable? (:disposition entry)))
                                    (:owner-closed? entry))))
                         (vals (:streams rt)))
        ready? (and evidence? readers? settled?)
        rt (if ready? (release-ports rt) rt)
        ready? (and ready? (not-any? :attachment (mapcat :in (vals (:interpreters rt)))))
        rt (if ready? (update rt :streams #(into {} (map (fn [[sid s]] [sid (release-entry s)]) %))) rt)]
    (if (and ready? (every? :released? (vals (:streams rt))))
      {::outcome ::ok :diagnostics diagnostics}
      {::outcome ::pending :runtime rt :diagnostics diagnostics})))


;; A11 linear batch pipes

(def ^:private max-drain-reads
  "Bound on owned-readable input draining; exhaustion refuses the evaluation."
  1024)


(def ^:private max-blocked-polls
  "Bound on consecutive blocked reads while draining an owned readable."
  64)


(def ^:private max-pump-steps
  "Bound on the internal step! pump; exhaustion folds into :partial."
  1024)


(def ^:private max-close-attempts
  "Bound on resuming close! from ::pending."
  16)


(defn- reject-pipe!
  [code data]
  (throw (ex-info (str code) (assoc data :code code))))


(defn- memory-handle
  []
  (:dao.stream/handle (log/create! {:dao.stream/type :dao.stream/memory-log})))


#?(:clj
   (defmacro pipe
     "Capture positions once in caller order. Only evaluate runs the stages."
     [& positions]
     `(list '~'-> ~@positions)))


(defn stateful
  "Build an explicit control reducer with per-evaluation initial state."
  [reducer init]
  (when-not (callable? reducer) (reject-pipe! ::invalid-pipe {}))
  {:fn reducer :reducer true :result :control :init init})


(defn- lower-stage
  "A9: consume control markers here, outside the unary function."
  [stage]
  (if (and (callable? stage) (not (::reducer (meta stage))))
    {:reducer true :result :control
     :fn (fn [state item]
           (let [v (when-not (contains? #{:seal :complete} item) (stage item))]
             {::state state ::emit (if (some? v) [v] [])}))}
    stage))


(defn- anonymous-id
  []
  (keyword "dao.stream.flow.internal" (str (gensym "stream"))))


(defn- wire
  "Insert exactly one shared log between adjacent interpreters. Adjacent
   streams copy all values, including reducer control items."
  [source positions]
  (loop [path [source] xs (seq positions)]
    (if xs
      (let [x (first xs)
            stream? (keyword? (peek path))]
        (when-not (or (keyword? x) (callable? x) (map? x))
          (reject-pipe! ::invalid-pipe {:position x}))
        (recur (cond-> path
                 (and stream? (keyword? x)) (conj {:fn identity})
                 (and (not stream?) (not (keyword? x))) (conj (anonymous-id))
                 true (conj (lower-stage x)))
               (next xs)))
      path)))


(defn- handle?
  [x]
  (or (stream/reader? x) (stream/writer? x)
      (stream/descriptor? x) (stream/closable? x)))


(defn- creation-spec
  [value]
  (when (and (map? value) (= 1 (count value)) (contains? value ::literal/value))
    (let [spec (::literal/value value)]
      (when-not (and (literal/stream-literal? value)
                     (= :creation-spec (literal/classify value))
                     (= log/transport-type (:dao.stream/type spec))
                     (= :complete (get spec ::retention :complete)))
        (reject-pipe! ::invalid-pipe {}))
      spec)))


(defn- declaration
  [id binding boundary]
  (let [spec (or binding {:dao.stream/type log/transport-type})]
    (when (and (contains? spec ::boundary) (not= boundary (::boundary spec)))
      (reject-pipe! ::invalid-boundary {:stream id}))
    (literal/stream-literal (cond-> spec boundary (assoc ::boundary boundary)))))


(defn- surface
  [path bindings]
  {::version 1
   :streams (into {} (for [id (take-nth 2 path)]
                       [id (declaration id (get bindings id)
                                        (cond (= id (first path)) :ingress
                                              (= id (peek path)) :egress))]))
   :interpreters [(apply list '-> (map #(if (keyword? %) (literal/stream-literal %) %) path))]})


(def ^:private pipe-transports
  {log/transport-type
   {:clean-failure? true :durable-identity? false
    :immediately-readable? true :requires-remote-evidence? false
    :retention-classes #{:complete} :dao.stream/create log/create!}})


(defn- deliver!
  [sink records]
  (every? (fn [item]
            (loop [remaining 64]
              (case (append-class (attempt #(stream/append! sink item)) false)
                :accepted true
                :retry (if (> remaining 1) (recur (dec remaining)) false)
                false)))
          records))


(defn- publish-input!
  [settlement source writer values]
  (let [fault (cond
                (not (vector? values)) {:code ::input-exhausted}
                (not (every? #(stream-ok? (attempt (fn [] (stream/append! writer %)))) values))
                {:code ::input-write-failed})]
    (streams/signal! settlement source writer fault)))


(defn- drain-input!
  "Return the buffered input only on end. The bound counts values, not EOF."
  [reader limit]
  (let [minted (stream/cursor reader :dao.stream/oldest)]
    (when (and (stream/valid-outcome? :cursor minted)
               (= :dao.stream/ok (:dao.stream/outcome minted)))
      (loop [cursor (:dao.stream/cursor minted) values [] polls 0]
        (let [r (stream/next reader cursor)]
          (when (stream/valid-outcome? :next r)
            (case (:dao.stream/outcome r)
              :dao.stream/ok
              (when (or (nil? limit) (< (count values) limit))
                (recur (:dao.stream/cursor r) (conj values (:dao.stream/value r)) 0))
              :dao.stream/end values
              :dao.stream/gap ::gap
              :dao.stream/blocked
              (when (< (inc polls) max-blocked-polls)
                (recur cursor values (inc polls)))
              nil)))))))


(defn- read-input!
  "Realize caller input before publishing any prefix, including lazy
   collections. From-seq A10 type refusals (::string-input, ::not-seqable)
   propagate as explicit refusals — invalid ingress must not silently become
   a :partial :interrupted run (A10)."
  [input]
  (try
    (if (stream/reader? input)
      (drain-input! input max-drain-reads)
      (drain-input! (streams/from-seq input) nil))
    (catch #?(:cljd Object :clj Exception :default :default) e
      (let [code (some-> (ex-data e) :code)]
        (if (#{::streams/string-input ::streams/not-seqable} code)
          (throw e)
          nil)))))


(defn- terminal-stage?
  [stage]
  (contains? #{:ended :faulted} (:status stage)))


(defn- settled?
  "A4 termination predicate: every interpreter terminal and every topology
   stream carrying a disposition. Idle alone never proves settlement."
  [rt]
  (and (every? terminal-stage? (vals (:interpreters rt)))
       (every? :disposition (vals (:streams rt)))))


(defn- pump
  [runtime step-fn]
  (loop [rt runtime steps max-pump-steps]
    (let [result (attempt #(step-fn rt))]
      (cond
        (nil? (:runtime result)) [rt false]

        (and (settled? (:runtime result)) (not (:busy? result)))
        [(:runtime result) true]

        (<= steps 1) [(:runtime result) false]

        :else (recur (:runtime result) (dec steps))))))


(defn- close-flow!
  [runtime]
  (loop [rt runtime attempts max-close-attempts notes []]
    (let [result (close! rt)
          notes (into notes (:diagnostics result))]
      (if (and (= ::pending (::outcome result)) (> attempts 1))
        (recur (:runtime result) (dec attempts) notes)
        (assoc result :diagnostics notes)))))


(defn- observe
  "Owned memory logs retain their complete history through close. A pending
   close can leave an open tail, so stop at blocked as well as end."
  [handle]
  (let [minted (attempt #(stream/cursor handle :dao.stream/oldest))]
    (loop [cursor (:dao.stream/cursor minted) out []]
      (if (nil? cursor)
        {:records out :failed? true}
        (let [r (attempt #(stream/next handle cursor))]
          (case (:dao.stream/outcome r)
            :dao.stream/ok (recur (:dao.stream/cursor r) (conj out (:dao.stream/value r)))
            :dao.stream/end {:records out}
            :dao.stream/blocked {:records out :open? true}
            {:records out :failed? true}))))))


(defn- batch-result
  [rt closed pumped? values ids target sink]
  (let [pending? (= ::pending (::outcome closed))
        runtime (:runtime closed rt)
        observations (into {} (for [[name id] ids]
                                [name (observe (get-in runtime [:streams id :handle]))]))
        records (into {} (for [[name observation] observations]
                           [name (:records observation)]))
        ;; Lifecycle includes dispositions published during the last close!
        ;; turn, even when v1 returns ::ok without a successor runtime.
        lifecycle (observe (:lifecycle runtime))
        reasons (concat (map ::reason (:records lifecycle))
                        (map #(get-in % [:disposition ::reason]) (vals (:streams runtime))))
        fault (partial-reason (map #(hash-map :reason %) reasons) {})
        failed? (or (:failed? lifecycle) (some :failed? (vals observations)))
        reason (cond
                 (= ::gap values) :producer-fault
                 (not (vector? values)) :interrupted
                 (or failed? (seq (:diagnostics closed)) (= fault :producer-fault)) :producer-fault
                 (= fault :evicted) :evicted
                 (or pending? (not pumped?) (some :open? (vals observations))) :interrupted
                 :else fault)
        sink-failed? (and sink (not pending?) (not failed?)
                          (not (:open? (observations target)))
                          (not (deliver! sink (records target))))
        reason (if sink-failed? :sink-fault reason)]
    (cond-> (assoc records :runtime runtime ::disposition (if reason :partial :complete))
      reason (assoc ::reason reason)
      pending? (assoc ::outcome ::pending))))


(defn- run-booted!
  [booted settlement source ids target sink input step-fn]
  (let [runtime (:runtime booted)
        writer (get-in booted [:boundary source :writer])
        reader (get-in booted [:boundary (ids target) :reader])
        values (read-input! input)
        [rt pumped?] (try
                       (publish-input! settlement source writer values)
                       (pump runtime step-fn)
                       (catch #?(:cljd Object :clj Exception :default :default) _
                         [runtime false])
                       (finally (stream/close! reader)))
        closed (close-flow! rt)]
    (batch-result rt closed pumped? values ids target sink)))


(defn- same-stream?
  [reader writer]
  (or (identical? reader writer)
      (and (stream/descriptor? reader) (stream/descriptor? writer)
           (let [id (:dao.stream/identity (stream/descriptor reader))]
             (and (some? id) (= id (:dao.stream/identity (stream/descriptor writer))))))))


(defn- pipe-plan
  [streams [_ head & positions]]
  (let [last-pos (last positions)
        direct? (stream/writer? last-pos)
        target (if (keyword? last-pos) last-pos :results)
        positions (cond
                    direct? (conj (pop (vec positions)) target)
                    (keyword? last-pos) positions
                    :else (conj (vec positions) target))
        names (filterv keyword? (cons head positions))
        ids (zipmap names (repeatedly anonymous-id))
        source (if (keyword? head) (ids head) (anonymous-id))]
    (when (or (not= (count names) (count ids))
              (some #(or (= :runtime %) (reserved? %)
                         (#{"dao.stream.flow.internal" "dao.stream.pipe"} (namespace %))) names)
              (and direct? (contains? streams target))
              (some handle? positions))
      (reject-pipe! ::invalid-pipe {}))
    (let [streams (if direct? (assoc streams target last-pos) streams)
          bindings (into {}
                         (for [[name value] (select-keys streams names)
                               :let [id (ids name)
                                     spec (when-not (handle? value) (creation-spec value))]]
                           (do
                             (when-not (or spec (= id source)
                                           (and (= name target) (stream/writer? value)))
                               (reject-pipe! ::invalid-pipe {:stream name}))
                             [id spec])))
          input (if (keyword? head) (when-not (bindings source) (get streams head)) head)
          sink (when (stream/writer? (get streams target)) (get streams target))
          path (wire source (map #(if (keyword? %) (ids %) %) positions))]
      (cond
        (stream/reader? input)
        (when (and sink (same-stream? input sink))
          (reject-pipe! ::invalid-pipe {}))
        (handle? input) (reject-pipe! ::invalid-handle {})
        :else (streams/validate-input! input))
      (let [normalized (normalize-live (surface path bindings))]
        (when-not (= ::ok (::outcome normalized))
          (reject-pipe! ::invalid-pipe {:errors (:errors normalized)}))
        (assoc normalized :source source :ids ids :input input :target target :sink sink)))))


(defn evaluate
  "Evaluate finite data or an ended reader. Named vectors retain observed
   prefixes on partial. Final writers receive a provisional copy after settlement.
   On ::pending resume close! with :runtime and release ::controls after ::ok."
  ([expr] (evaluate {} expr))
  ([{:keys [streams boot-fn step-fn] :as opts} expr]
   (when-not (and (map? opts) (every? #{:streams :boot-fn :step-fn} (keys opts))
                  (or (nil? streams) (map? streams))
                  (list? expr) (= '-> (first expr)) (<= 3 (count expr)))
     (reject-pipe! ::invalid-pipe {}))
   (let [{:keys [ir fns source ids input target sink]} (pipe-plan streams expr)
         settlement (memory-handle)
         lifecycle (memory-handle)
         controls [lifecycle settlement]
         pending? (atom false)]
     (try
       (let [booted ((or boot-fn boot!) ir {:fns fns :lifecycle lifecycle
                                            :transports pipe-transports
                                            :boundary-writers {source {:settlement-stream settlement}}})]
         (when-not (= ::ok (::outcome booted))
           (reject-pipe! ::boot-failed {:result booted}))
         (let [result (run-booted! booted settlement source ids target sink input (or step-fn step!))]
           (if (= ::pending (::outcome result))
             (do (reset! pending? true) (assoc result ::controls controls))
             result)))
       (finally
         (when-not @pending?
           (doseq [control controls] (stream/close! control))))))))
