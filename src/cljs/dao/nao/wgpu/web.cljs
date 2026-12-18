(ns dao.nao.wgpu.web
  "Browser-local GPU writer. Device callbacks supply evidence to one boundary
   owner, which deposits facts on the composition's writer."
  (:require [dao.nao.wgpu.boundary :as boundary]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.web.encode :as encode]
            [dao.nao.wgpu.word :as word]
            [dao.stream :as stream]
            [dao.stream.base64 :as base64]))


(defn- reply
  [outcome]
  {:dao.stream/outcome outcome})


(defn- correlated
  [{:keys [^js device epoch]} request sequence]
  (cond-> {:dao.nao.wgpu/device device :dao.nao.wgpu/epoch epoch}
    request (assoc :dao.nao.wgpu/request request)
    sequence (assoc :dao.nao.wgpu/sequence sequence)))


(defn- surface-evidence
  [c evidence result]
  (let [{:keys [slot generation]} (:dao.nao.wgpu/surface c)]
    (assoc evidence
           :dao.nao.wgpu/event :dao.nao.wgpu/presented
           :dao.nao.wgpu/surface slot :dao.nao.wgpu/generation generation
           :dao.nao.wgpu/attempt (:dao.nao.wgpu/attempt c)
           :dao.nao.wgpu/result result :dao.nao.wgpu/milestone :browser-handoff)))


(defn- surface-context
  [surfaces slot]
  (some-> (get surfaces slot) (.getContext "webgpu")))


(defn- stale-canvas?
  [^js context {:keys [extent]}]
  (let [^js canvas (.-canvas context)]
    (or (nil? (.getConfiguration context))
        (not= extent [(.-width canvas) (.-height canvas)]))))


(defn- current-view!
  [^js context config]
  (when (or (nil? context) (stale-canvas? context config))
    (throw (ex-info "Canvas configuration has expired" {:outdated? true})))
  (try
    (.createView ^js (.getCurrentTexture context))
    (catch :default e
      (if (= "InvalidStateError" (.-name e))
        (throw (ex-info "Canvas configuration has expired" {:outdated? true}))
        (throw e)))))


(defn- configure!
  [{:keys [^js device surfaces contexts]} {slot :dao.nao.wgpu/slot action :dao.nao.wgpu/action
                                           extent :dao.nao.wgpu/extent format :dao.nao.wgpu/format
                                           alpha :dao.nao.wgpu/alpha transfer :dao.nao.wgpu/transfer} issue!]
  (let [^js context (surface-context surfaces slot)]
    (when-not (and context
                   (or (= :detach action)
                       (and (= :srgb transfer) (#{:rgba8unorm :bgra8unorm} format))))
      (throw (ex-info "Unsupported WebGPU canvas configuration" {:reason :unsupported})))
    (issue!)
    (if (= :detach action)
      (do (.unconfigure context) (swap! contexts dissoc slot))
      (let [[w h] extent
            ^js canvas (.-canvas context)]
        (swap! contexts assoc slot context)
        (when (not= w (.-width canvas)) (set! (.-width canvas) w))
        (when (not= h (.-height canvas)) (set! (.-height canvas) h))
        (.configure context #js {:device device :format (name format)
                                 :alphaMode (name alpha) :colorSpace "srgb"})))))


(defn- resource!
  [{:keys [^js device objects boundary]} {:keys [put]}
   {id :dao.nao.wgpu/id action :dao.nao.wgpu/action kind :dao.nao.wgpu/kind
    data :dao.nao.wgpu/data layout :dao.nao.wgpu/layout offset :dao.nao.wgpu/offset
    mip :dao.nao.wgpu/mip origin :dao.nao.wgpu/origin extent :dao.nao.wgpu/extent
    aspect :dao.nao.wgpu/aspect} issue!]
  (let [^js queue (.-queue device)]
    (case action
      :put
      (let [[_ backing {:keys [size usage] :as desc}] put
            _ (when (:lease desc)
                (throw (ex-info "External provider unavailable" {:reason :unsupported})))
            gpu (do (issue!)
                    (case kind
                      :buffer (encode/buffer device size usage)
                      :texture (encode/texture device desc)))]
        (swap! objects assoc backing gpu)
        (when data (encode/write! queue gpu desc {:data data :layout layout})))
      :patch
      (let [backing (get-in boundary [:resources id])]
        (issue!)
        (encode/write! queue (get @objects backing) (get-in boundary [:backings backing])
                       {:data data :layout layout :offset offset :mip mip :origin origin
                        :extent extent :aspect aspect}))
      :release (issue!))))


(defn- execute!
  [{:keys [^js device contexts boundary objects] :as env} plan
   {op :dao.nao.wgpu/op request :dao.nao.wgpu/request :as c} issue!]
  (let [^js queue (.-queue device)]
    (case op
      :dao.nao.wgpu/resource (resource! env plan c issue!)
      :dao.nao.wgpu/surface (configure! env c issue!)
      :dao.nao.wgpu/program
      (let [key (get-in plan [:program 1 :module])]
        (issue!)
        (when-not (contains? @objects key)
          (swap! objects assoc key (.createShaderModule device #js {:code (:dao.nao.wgpu/wgsl c)}))))
      :dao.nao.wgpu/pass
      (let [slot (get-in c [:dao.nao.wgpu/surface :slot])
            ^js context (get @contexts slot)
            config (get-in boundary [:surfaces slot])
            steps (encode/prepare-pass env config (:dao.nao.wgpu/steps c))
            uploads (encode/prepare-uploads env (:dao.nao.wgpu/uploads c) (:upload-key plan))
            commands (encode/encode-pass! env (when slot (current-view! context config)) steps uploads)]
        (issue!)
        (.submit queue #js [commands])
        nil)
      :dao.nao.wgpu/readback
      (let [readback (:readback plan)
            _ (issue!)
            backing [:readback request]
            staging (encode/buffer device (:length readback) #{:copy-dst :map-read})]
        (swap! objects assoc backing staging)
        (.submit queue #js [(encode/encode-readback! env (:dao.nao.wgpu/source c) staging readback)])
        staging))))


(defn- scopes!
  [^js device f]
  (doseq [filter ["internal" "out-of-memory" "validation"]]
    (.pushErrorScope device filter))
  (let [result (try {:value (f)}
                    (catch :default e {:error e}))]
    (assoc result :validation
           (js/Promise.all #js [(.popErrorScope device) (.popErrorScope device) (.popErrorScope device)]))))


(defn- readback!
  [^js staging emit! evidence]
  (let [fail! (fn [_]
                (emit! (assoc evidence :dao.nao.wgpu/event :dao.nao.wgpu/readback-failed
                              :dao.nao.wgpu/reason :internal)))]
    (-> (.mapAsync staging 1)
        (.then (fn []
                 (let [data (try (base64/encode (js/Uint8Array. (.getMappedRange staging)))
                                 (finally (.unmap staging)))]
                   (emit! (assoc evidence :dao.nao.wgpu/event :dao.nao.wgpu/readback-ready
                                 :dao.nao.wgpu/data data)))))
        (.catch fail!))))


(defn- dispatch!
  [{:keys [^js device boundary objects] :as env} c emit!]
  (let [request (:dao.nao.wgpu/request c)
        plan (get-in boundary [:pending request])
        sequence (word/add (:last-sequence boundary) word/one)
        base (correlated boundary request nil)
        evidence (assoc base :dao.nao.wgpu/sequence sequence)
        event! (fn [event data] (emit! (assoc data :dao.nao.wgpu/event event)))
        issued? (volatile! false)
        existing (set (keys @objects))
        {:keys [error validation value]}
        (scopes! device #(execute! env plan c (fn [] (vreset! issued? true))))
        reject! (fn [reason detail]
                  (event! :dao.nao.wgpu/refused
                          (assoc base :dao.nao.wgpu/reason reason :dao.nao.wgpu/detail detail)))
        completion! (fn []
                      (-> (.onSubmittedWorkDone ^js (.-queue device))
                          (.then (fn []
                                   (event! :dao.nao.wgpu/completed (dissoc evidence :dao.nao.wgpu/request))))
                          (.catch (fn [_]
                                    (event! :dao.nao.wgpu/lost
                                            (assoc (correlated boundary nil nil) :dao.nao.wgpu/reason :internal))))))]
    (if-not @issued?
      (do
        ;; The encoder can cache provisional pipelines before it acquires a canvas.
        ;; Drop those entries when the reservation is cancelled.
        (doseq [[key ^js gpu] @objects
                :when (and (not (contains? existing key)) (fn? (.-destroy gpu)))]
          (.destroy gpu))
        (swap! objects select-keys existing)
        (.catch validation (fn [_] nil))
        (if (:outdated? (ex-data error))
          (event! :surface-outdated (dissoc (surface-evidence c base :outdated) :dao.nao.wgpu/event))
          (reject! (get (ex-data error) :reason :validation) :dao.nao.wgpu/validation-failed))
        (reply :dao.stream/ok))
      (do
        (event! :dao.nao.wgpu/dispatched evidence)
        (if error
          (do
            (event! :dao.nao.wgpu/acceptance-unknown (assoc evidence :dao.nao.wgpu/reason :internal))
            (.finally (.catch validation (fn [_] nil))
                      #(event! :dao.nao.wgpu/lost
                               (assoc (correlated boundary nil nil) :dao.nao.wgpu/reason :internal)))
            (reply :dao.stream/transport-error))
          (do
            (-> validation
                (.then (fn [errors]
                         (let [[validation-error memory-error internal-error] (array-seq errors)]
                           (if (or validation-error memory-error internal-error)
                             (let [reason (cond validation-error :validation memory-error :capacity :else :internal)
                                   ^js error (or validation-error memory-error internal-error)
                                   message (.-message error)]
                               (when (string? message)
                                 (event! :dao.nao.wgpu/diagnostic
                                         (assoc evidence :dao.nao.wgpu/reason reason
                                                :dao.nao.wgpu/detail (subs message 0 (min 512 (count message))))))
                               (event! :dao.nao.wgpu/execution-failed
                                       (cond-> (assoc evidence :dao.nao.wgpu/reason reason
                                                      :dao.nao.wgpu/affected-revisions (:writes plan))
                                         validation-error (assoc :dao.nao.wgpu/detail :dao.nao.wgpu/validation-failed)))
                               (when (= :dao.nao.wgpu/readback (:dao.nao.wgpu/op c))
                                 (event! :dao.nao.wgpu/readback-failed (assoc evidence :dao.nao.wgpu/reason reason))))
                             (do
                               (event! :dao.nao.wgpu/submitted evidence)
                               (when (:presentation plan)
                                 (emit! (surface-evidence c evidence :ok)))
                               (when (= :dao.nao.wgpu/readback (:dao.nao.wgpu/op c))
                                 (readback! value emit! evidence))))
                           (completion!))))
                (.catch (fn [_]
                          (event! :dao.nao.wgpu/acceptance-unknown
                                  (assoc evidence :dao.nao.wgpu/reason :internal))
                          (event! :dao.nao.wgpu/lost
                                  (assoc (correlated boundary nil nil) :dao.nao.wgpu/reason :internal)))))
            (reply :dao.stream/ok)))))))


(defn open-stream
  "Return a WebGPU writer immediately. The host supplies a facts writer and
   canvases keyed by slot. Adapter/device acquisition and validation report
   progress exclusively by appending facts."
  [{:keys [identity epoch facts surfaces gpu device-options budgets] :as options
    :or {epoch 1 surfaces {}}}]
  (let [initial (boundary/open identity epoch
                               (assoc options :budgets budgets :synchronous-presentation? true :aligned-upload-staging? true
                                      :surfaces (update-vals surfaces (constantly {:backings 2 :milestone :browser-handoff}))))
        state (volatile! initial)
        device (volatile! nil)
        objects (atom {})
        contexts (atom {})
        facts-open? (volatile! true)
        descriptor {:dao.stream/type :dao.stream/wgpu :dao.stream/identity identity
                    :dao.nao.wgpu/backend :webgpu}]
    (letfn [(deposit!
              [fact]
              (when @facts-open?
                (when-not (try (= :dao.stream/ok (:dao.stream/outcome (stream/append! facts fact)))
                               (catch :default _ false))
                  (vreset! facts-open? false)
                  (event! (assoc (correlated @state nil nil) :dao.nao.wgpu/event :dao.nao.wgpu/closed)))))
            (effect!
              [{:keys [effect command backing child request]}]
              (case effect
                :dispatch (when (= :ready (:status @state))
                            (dispatch! {:device @device :surfaces surfaces :contexts contexts :boundary @state :objects objects}
                                       command event!))
                :destroy (let [^js gpu (get @objects backing)
                               result (try
                                        (when-not child
                                          (when (and gpu (fn? (.-destroy gpu))) (.destroy gpu))
                                          (swap! objects dissoc backing))
                                        :destroyed
                                        (catch :default _ :destroy-failed))]
                           (event! (assoc (correlated @state request nil)
                                          :dao.nao.wgpu/event result :backing backing :child child)))
                :teardown (do
                            (doseq [^js context (vals @contexts)]
                              (.unconfigure context))
                            (reset! contexts {})
                            (when-let [^js gpu-device @device] (.destroy gpu-device))
                            (vreset! device nil)
                            (reset! objects {}))
                nil))
            (apply-output!
              [next {:keys [facts effects]}]
              (vreset! state next)
              (doseq [fact facts] (deposit! fact))
              (reduce (fn [out effect]
                        (let [result (effect! effect)]
                          (if (= :dao.stream/transport-error (:dao.stream/outcome result))
                            result
                            out)))
                      nil effects))
            (event!
              [e]
              (when (or (= :ready (:status @state))
                        (#{:teardown-proven :dao.nao.wgpu/closed} (:dao.nao.wgpu/event e)))
                (let [[next out] (boundary/event @state e)]
                  (apply-output! next out))))
            (lost!
              [detail]
              (event! (assoc (correlated @state nil nil)
                             :dao.nao.wgpu/event :dao.nao.wgpu/lost
                             :dao.nao.wgpu/reason :internal :dao.nao.wgpu/detail detail)))]
      (-> (js/Promise.resolve nil)
          (.then (fn []
                   (if-let [^js navigator-gpu (or gpu (when (exists? js/navigator) (aget js/navigator "gpu")))]
                     (.requestAdapter navigator-gpu)
                     (throw (js/Error. "WebGPU is unavailable")))))
          (.then (fn [^js adapter]
                   (if adapter
                     (.then (.requestDevice adapter (clj->js (or device-options {})))
                            (fn [gpu-device] [(.-info adapter) gpu-device]))
                     (throw (js/Error. "No WebGPU adapter")))))
          (.then (fn [[^js info ^js gpu-device]]
                   (if (not= :ready (:status @state))
                     (.destroy gpu-device)
                     (do
                       (vreset! device gpu-device)
                       (.then (.-lost gpu-device)
                              (fn [^js info]
                                (lost! (.-message info))
                                (event! (assoc (correlated initial nil nil)
                                               :dao.nao.wgpu/event :teardown-proven))))
                       (deposit! (assoc (correlated @state nil nil)
                                        :dao.nao.wgpu/event :dao.nao.wgpu/ready
                                        :dao.nao.wgpu/milestone :browser-handoff
                                        :dao.nao.wgpu/budget-bytes (get-in @state [:ledger :budgets :device])
                                        :dao.nao.wgpu/adapter {:vendor (.-vendor info) :architecture (.-architecture info)}
                                        :dao.nao.wgpu/features (vec (js/Array.from (.-features gpu-device)))
                                        :dao.nao.wgpu/limits {:max-texture-dimension-2d (.-maxTextureDimension2D ^js (.-limits gpu-device))
                                                              :max-buffer-size (.-maxBufferSize ^js (.-limits gpu-device))}))))))
          (.catch (fn [^js e]
                    (lost! (.-message e))
                    (event! (assoc (correlated @state nil nil) :dao.nao.wgpu/event :dao.nao.wgpu/closed)))))
      (reify
        stream/IDaoStreamDescriptor
        (descriptor
          [_]
          {:dao.stream/outcome :dao.stream/ok :dao.stream/identity identity :dao.stream/descriptor descriptor})


        stream/IDaoStreamWriter

        (append!
          [_ command]
          (let [before @state]
            (cond
              (= :closed (:status before)) (reply :dao.stream/closed)
              (not (map? command)) (reply :dao.stream/invalid-value)
              :else (let [command (cond-> command
                                    (not (contains? command :dao.nao.wgpu/epoch))
                                    (assoc :dao.nao.wgpu/epoch (:epoch before))
                                    (not (contains? command :dao.nao.wgpu/request))
                                    (assoc :dao.nao.wgpu/request (word/add (:last-request before) word/one)))
                          [next out] (if @device
                                       (boundary/append! before command)
                                       [before (if (command/valid? command)
                                                 {:dao.stream/outcome :dao.stream/full :dao.stream/retry? true}
                                                 (reply :dao.stream/invalid-value))])]
                      (or (apply-output! next out) (dissoc out :effects :facts))))))


        stream/IDaoStreamClosable

        (close!
          [_]
          (event! (assoc (correlated @state nil nil) :dao.nao.wgpu/event :dao.nao.wgpu/closed))
          (reply :dao.stream/ok))))))


(defn create!
  "Create a logical browser device for a host-dispatch entry. The facts
   writer and the local canvases come from the host, outside the descriptor."
  [options spec]
  (if (and (stream/valid-creation-spec? spec) (= :dao.stream/wgpu (:dao.stream/type spec))
           (stream/writer? (:facts options)))
    (stream/ok-result {:dao.stream/handle
                       (open-stream (assoc options :identity (str (random-uuid))))})
    (stream/outcome-result :dao.stream/invalid-spec)))
