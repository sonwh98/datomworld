(ns yang.postgraphics.surface-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [dao.host.bytes :as bytes]
            [dao.nao.wgpu.command :as command]
            [dao.postgraphics.math :as math]
            [dao.postgraphics.uast :as uast]
            [dao.stream.base64 :as base64]
            #?@(:cljd [] :jolt [] :cljs []
                :clj [[dao.nao.wgpu :as gpu] [dao.stream :as stream]])
            [yang.gui :as gui]
            [yang.html :as html]
            [yang.postgraphics.surface :as surface]))


(def tree
  [:gui/surface {:node-id :heatmap :surface/kind :app/heatmap
                 :width 200 :height 100 :on-tap true
                 :surface/data {:heat/blue 0.5}
                 :fallback [:gui/text {:value "Heatmap summary"}]}])


(defn- slot-from
  [compiled]
  (first (filter #(= :app/heatmap (get-in % [:op/meta :surface/kind]))
                 (vals (get-in compiled [:world :nodes])))))


(defn slot
  []
  (slot-from (gui/compile tree nil nil {})))


(def forbidden
  #{:pixels :rgba :pixel-buffer :encoding :filter :dirty-rects
    :wgsl :wgsl-source :shader :shader-source :resource/id :gpu/resource
    :html :css :css-selector :dom/node :foreign/id :foreign/surface :attachment/generation})


(defn- reason
  [result]
  (get-in result [:diagnostics 0 :reason]))


(deftest semantic-slot-and-html-peers
  (let [compiled (gui/compile tree nil nil {})
        world (:world compiled)
        region (slot-from compiled)
        options {:surface-contributors {:app/heatmap {:mode :hiccup
                                                      :hiccup [:gui/text {:value "Declarative heatmap"}]}}}
        fallback (html/render tree options)
        mounted (html/render tree (assoc options :mounted-slots #{:heatmap}))]
    (is (empty? (:diagnostics compiled)))
    (is (= :meta/region (:op/kind region)))
    (is (= [0 0 200 100] (:rect region)))
    (is (= :heatmap (get-in region [:op/meta :node-id])))
    (is (= {:heat/blue 0.5} (get-in region [:op/meta :surface/data])))
    (is (not-any? #(= :view/surface (:op/kind %)) (vals (:nodes world))))
    (is (empty? (filter forbidden (tree-seq coll? seq world))))
    (is (empty? (:diagnostics fallback)))
    (is (empty? (:diagnostics mounted)))
    (is (str/includes? (:html fallback) "Declarative heatmap"))
    (is (str/includes? (:html mounted) "Heatmap summary"))
    (is (str/includes? (:html mounted) "data-dao-slot=\"k:heatmap\""))
    (is (str/includes? (:html mounted) "data-dao-surface-mounted=\"true\""))
    (is (not-any? #(= :yang.html/unsupported-gpu-node (:code %))
                  (concat (:diagnostics fallback) (:diagnostics mounted))))))


(deftest negative-contract
  (doseq [k (sort-by str forbidden)
          bad [(assoc-in tree [1 k] nil) (assoc-in tree [1 :surface/data :nested] [{k nil}])]]
    (let [result (gui/compile bad nil nil {})
          d (first (:diagnostics result))]
      (is (= :dao.gui/invalid-surface-slot (:diagnostic/kind d)))
      (is (= :realization-keys (:reason d)))
      (is (= [k] (:keys d)))
      (is (nil? (slot-from result)))))
  (doseq [bad [(assoc-in tree [1 :surface/data :nested] [identity])
               (assoc-in tree [1 :on-tap] identity)
               (conj tree [identity])]]
    (is (= :host-function (reason (gui/compile bad nil nil {})))))
  #?(:cljd nil :jolt nil :cljs nil
     :clj (is (= :host-function
                 (reason (gui/compile (assoc-in tree [1 :surface/data :nested] #'identity) nil nil {})))))
  (let [bad (update tree 1 assoc :pixels nil :css nil)
        d (:diagnostics (gui/compile bad nil nil {}))]
    (is (= [:css :pixels] (get-in d [0 :keys])))
    (is (= d (:diagnostics (gui/compile bad nil nil {}))))))


(def definition
  {:dao.postgraphics.model/definition :hash/heatmap-pixel
   :version 1 :stage :fragment
   :inputs [{:name :heat/uv :type [:vec :f32 2] :range [0 1]
             :domain :surface/uv :units :unitless :uniform false}
            {:name :heat/blue :type :f32 :range [0 1]
             :domain :heat/intensity :units :unitless :uniform true}]
   :outputs [{:name :heat/rgba :type [:vec :f32 4] :range [0 1]
              :domain :linear-srgb :units :unitless}]
   :bodies {:heat/rgba {:type :combine
                        :of [{:type :component :of {:type :param :name :heat/uv} :index 0}
                             {:type :component :of {:type :param :name :heat/uv} :index 1}
                             {:type :param :name :heat/blue}
                             {:type :literal :value-type :f32 :value 0.75}]}}})


(def gpu-context {:batch-id :heatmap-frame :epoch 1 :request-start 2})


(defn seal-request
  [request]
  (let [revision (:revision (surface/seal-uast-revision request nil 7))]
    (-> request (assoc :revision revision) (assoc-in [:pins :revision] (:id revision)))))


(defn uast-request
  [role color-space]
  (let [semantic {:role :semantic :surface/kind :app/heatmap :meaning "UV heat ramp"
                  :input-schema (:inputs definition) :output-color-space color-space
                  :alpha-mode :straight :revision 1}
        semantic-id (surface/manifest-id semantic)
        lowering {:role role :semantic-id semantic-id :revision 2
                  :coverage #{(get-in (uast/admit definition) [:key :graph])}}]
    (seal-request
      {:slot (slot) :definition definition :pixel-size [2 2] :gpu gpu-context
       :semantic-manifest semantic :lowering-manifest lowering
       :pins {:semantic semantic-id role (surface/manifest-id lowering)}})))


(defn- commands-valid?
  [commands]
  (and (seq commands) (every? command/valid? commands)
       (= commands (mapv command/normalize commands))))


(deftest uast-pixel-contributor
  (let [request (uast-request :wgpu :linear-srgb)
        gpu (surface/lower-uast-wgpu request)
        software (surface/evaluate-uast-software (uast-request :software :linear-srgb))
        expected [[0.25 0.25 0.5 0.75] [0.75 0.25 0.5 0.75]
                  [0.25 0.75 0.5 0.75] [0.75 0.75 0.5 0.75]]
        [uniform target program pass] (:commands gpu)]
    (is (= :ok (:status gpu)) (pr-str (:diagnostics gpu)))
    (is (= :ok (:status software)) (pr-str (:diagnostics software)))
    (is (= (:revision request) (:revision gpu) (:revision software)))
    (is (not= (:manifest-id gpu) (:manifest-id software)))
    (is (= expected (:pixels software)))
    (is (= :ok (:status (surface/verify-sdr-parity expected (:pixels software)))))
    (is (and (string? (:wgsl gpu)) (str/includes? (:wgsl gpu) "@fragment")))
    (is (command/hex? (:content-hash gpu)))
    (is (command/hex? (get-in gpu [:specialization-key :digest])))
    (is (= :heat/blue (get-in gpu [:layout :uniforms :members 0 :name])))
    (is (= :uniform (get-in gpu [:bindings 0 :kind])))
    (is (commands-valid? (:commands gpu)))
    (is (= [0 0 0 63] (when-let [data (:dao.nao.wgpu/data uniform)]
                        (subvec (bytes/to-vector (base64/decode data)) 0 4))))
    (is (= [2 2 1] (:dao.nao.wgpu/extent target)))
    (is (= 2 (get-in gpu [:output :generation])))
    (is (= :dao.nao.wgpu/program (:dao.nao.wgpu/op program)))
    (is (= 3 (get-in pass [:dao.nao.wgpu/steps 0 :ops 0 :draw :count])))
    (let [from-admitted (surface/lower-uast-wgpu (seal-request (assoc request :definition (uast/admit definition))))]
      (is (= :ok (:status from-admitted)))
      (is (= (:content-hash gpu) (:content-hash from-admitted)))))
  (let [encoded (:pixels (surface/evaluate-uast-software (uast-request :software :srgb)))]
    (is (< 0.53 (ffirst encoded) 0.54))
    (is (= 0.75 (get-in encoded [0 3])))))


(deftest contributor-refusals
  (let [request (uast-request :wgpu :linear-srgb)
        lower surface/lower-uast-wgpu
        repin (fn [m]
                (-> request (assoc :lowering-manifest m)
                    (assoc-in [:pins :wgpu] (surface/manifest-id m))))
        bad-definition (assoc-in definition [:bodies :heat/rgba :type] :unknown)]
    (is (= :manifest-role (reason (lower (dissoc request :lowering-manifest)))))
    (is (= :manifest-role (reason (surface/evaluate-uast-software request))))
    (is (= :unverified-manifest (reason (lower (assoc-in request [:lowering-manifest :revision] 3)))))
    (is (= :unverified-manifest (reason (lower (assoc-in request [:semantic-manifest :meaning] "Different meaning")))))
    (is (= :manifest-mismatch
           (reason (lower (repin (assoc (:lowering-manifest request) :semantic-id :hash/other))))))
    (is (= :uncovered-graph (reason (lower (repin (assoc (:lowering-manifest request) :coverage #{}))))))
    (is (= :unverified-revision (reason (lower (assoc-in request [:revision :tick] 8)))))
    (is (= :unverified-revision (reason (lower (assoc-in request [:pins :revision] :hash/stale)))))
    (is (= :unverified-revision (reason (lower (assoc request :pixel-size [1 1])))))
    (is (= :non-monotonic-revision (reason (surface/seal-uast-revision request (:revision request) 7))))
    (is (= :ok (:status (surface/seal-uast-revision request (:revision request) 8))))
    (is (= :uast-refused
           (reason (lower (seal-request (assoc request :definition bad-definition :admitted? true))))))
    (is (= :uast-refused
           (reason (lower (seal-request (assoc-in request [:definition]
                                                  {:status :admitted :graph bad-definition}))))))
    (is (= :uniforms-refused
           (reason (lower (seal-request (assoc-in request [:slot :op/meta :surface/data :heat/blue] 2))))))
    (is (= :software-evaluation-refused
           (reason (surface/evaluate-uast-software
                     (seal-request (assoc-in (uast-request :software :linear-srgb)
                                             [:slot :op/meta :surface/data :heat/blue] 2))))))))


(deftest strict-sdr-parity
  (let [reference [[0.0 0.0 0.0 1.0]]
        parity #(surface/verify-sdr-parity reference %)]
    (is (= {:status :ok :tier :sdr-strict :max-channel-delta (/ 2.0 255.0)
            :max-rgb-8bit-delta 2.0 :max-alpha-8bit-delta 0.0}
           (parity [[(/ 2.0 255.0) 0 0 1]])))
    (is (= :sdr-parity (reason (parity [[(/ 3.0 255.0) 0 0 1]]))))
    (is (= :sdr-parity (reason (parity [[0 0 0 (/ 254.0 255.0)]]))))
    (doseq [bad [[] [[0 0 0]] [[0 -0.01 0 1]] [[0 0 ##NaN 1]] [[##Inf 0 0 1]]]]
      (is (= :invalid-sdr-samples (reason (parity bad)))))))


(def pixel-spec
  {:field-id :field/heatmap :owner-id :app/heatmap :tick 7
   :pixel-size [2 2] :encoding :rgba8unorm
   :pixels [255 0 0 255   0 255 0 255
            0 0 255 255   255 255 255 255]})


(defn pixel-buffer
  []
  (:buffer (surface/create-pixel-buffer pixel-spec)))


(deftest single-owner-pixel-frame
  (let [buffer (pixel-buffer)
        update {:owner-id :app/heatmap :tick 9 :expected-id (:id buffer)
                :dirty-rects [{:rect [1 0 1 2] :pixels [0 0 0 255 64 128 192 255]}
                              {:rect [1 1 1 1] :pixels [0 0 0 0]}]}
        result (surface/seal-pixel-buffer-tick buffer update)
        next-buffer (:buffer result)
        frame-options {:slot (slot) :expected-id (:id next-buffer) :gpu gpu-context}
        frame (surface/assemble-pixel-buffer-frame next-buffer frame-options)
        upload (first (:commands frame))]
    (is (= :ok (:status result)))
    (is (= [:field/heatmap 9] (:revision next-buffer) (:revision frame)))
    (is (= :heatmap (:node-id frame)))
    (is (= (:id buffer) (:previous-id next-buffer)))
    (is (= (:pixels pixel-spec) (:pixels buffer)))
    (is (= [255 0 0 255  0 0 0 255  0 0 255 255  0 0 0 0] (:pixels next-buffer)))
    (is (= [[1.0 0.0 0.0 1.0] [0.0 0.0 0.0 1.0] [0.0 0.0 1.0 1.0] [0.0 0.0 0.0 0.0]]
           (:software-pixels frame)))
    (is (commands-valid? (:commands frame)))
    (is (= [1 0] (:dao.nao.wgpu/next-revision upload)))
    (is (= 2 (get-in frame [:output :generation])))
    (is (= (:pixels next-buffer) (bytes/to-vector (base64/decode (:dao.nao.wgpu/data upload)))))
    (is (= :wrong-owner (reason (surface/seal-pixel-buffer-tick buffer (assoc update :owner-id :other)))))
    (is (= :stale-revision (reason (surface/seal-pixel-buffer-tick next-buffer update))))
    (is (= :invalid-pixel-update (reason (surface/seal-pixel-buffer-tick buffer (assoc update :pixels [])))))
    (is (= :non-monotonic-revision
           (reason (surface/seal-pixel-buffer-tick buffer (assoc update :tick 7)))))
    (is (= :non-monotonic-revision
           (reason (surface/seal-pixel-buffer-tick buffer (assoc update :tick 6)))))
    (is (= :ok (:status (surface/seal-pixel-buffer-tick
                          buffer (assoc (dissoc update :dirty-rects) :pixels (:pixels buffer))))))
    (doseq [rect [[-1 0 1 1] [2 0 1 1] [0 0 3 1] [1 1 1 2] [0 0 0 1] [0.5 0 1 1]]]
      (is (= :invalid-dirty-rects
             (reason (surface/seal-pixel-buffer-tick buffer (assoc-in update [:dirty-rects 0 :rect] rect))))))
    (is (= :invalid-dirty-rects
           (reason (surface/seal-pixel-buffer-tick buffer (assoc-in update [:dirty-rects 0 :pixels] [])))))
    (is (= :stale-revision
           (reason (surface/assemble-pixel-buffer-frame next-buffer (assoc frame-options :expected-id (:id buffer))))))
    (is (= :unverified-pixel-buffer
           (reason (surface/assemble-pixel-buffer-frame (assoc next-buffer :pixels (:pixels buffer)) frame-options)))))
  (is (= :invalid-pixel-buffer (reason (surface/create-pixel-buffer (assoc pixel-spec :encoding :unknown)))))
  (is (= :invalid-pixel-bytes (reason (surface/create-pixel-buffer (assoc pixel-spec :pixels [0])))))
  (is (= :invalid-pixel-bytes (reason (surface/create-pixel-buffer (assoc-in pixel-spec [:pixels 0] 256)))))
  (let [encoded (:buffer (surface/create-pixel-buffer (-> pixel-spec (assoc :encoding :rgba8unorm-srgb)
                                                          (assoc-in [:pixels 0] 128))))
        frame (surface/assemble-pixel-buffer-frame encoded {:slot (slot) :expected-id (:id encoded) :gpu gpu-context})]
    (is (commands-valid? (:commands frame)))
    (is (= :rgba8unorm-srgb (:format frame)))
    (is (< 0.215 (get-in frame [:software-pixels 0 0]) 0.217))))


(def geometry
  {:logical-size [200 100] :pixel-size [2 2] :local-position [0 0]
   :presented-revision :test/frame :expected-revision :test/frame})


(deftest exact-texel-hit-geometry
  (let [hit #(surface/local-position->texel (merge geometry %))]
    (is (= [0 0] (:texel (hit {}))))
    (is (= [1 1] (:texel (hit {:local-position [199.999 99.999]}))))
    (doseq [position [[-0.001 0] [0 -0.001] [200 0] [0 100] [200 100]]]
      (is (= :out-of-bounds (:status (hit {:local-position position})))))
    (is (= [0 1] (:texel (hit {:origin :bottom-left}))))
    (is (= [0.0 1.0] (:uv (hit {:origin :bottom-left}))))
    (is (= [0 0] (:texel (hit {:origin :bottom-left :local-position [0 50]}))))
    (is (= :out-of-bounds (:status (hit {:fit :contain :local-position [49.99 25]}))))
    (is (= :out-of-bounds (:status (hit {:fit :contain :local-position [150 25]}))))
    (is (= [50.0 0.0 100.0 100.0] (:viewport (hit {:fit :contain :local-position [50 0] :dpi-scale 2}))))
    (is (= [0.0 -50.0 200.0 200.0] (:viewport (hit {:fit :cover}))))
    (is (= [0.0 0.25] (:uv (hit {:fit :cover}))))
    (is (= [1 0] (:texel (hit {:crop-rect [1 0 1 2]}))))
    (is (= [99.5 49.5 1.0 1.0] (:viewport (hit {:fit :crop :local-position [99.5 49.5] :dpi-scale 2}))))
    (is (= :out-of-bounds (:status (hit {:fit :crop :local-position [100.5 50.0] :dpi-scale 2}))))
    (is (= [1 0] (:texel (hit {:transform [0 2 -2 0 10 20] :local-position [-40 320]}))))
    (is (= :degenerate-transform (reason (hit {:transform [1 1 2 2 0 0]}))))
    (is (= :invalid-transform (reason (hit {:transform [1 0 0 ##Inf 0 0]}))))
    (is (= :invalid-crop (reason (hit {:crop-rect [0 1 2 2]}))))
    (is (= :stale-revision (reason (hit {:presented-revision :test/old}))))
    (is (= :stale-revision (reason (hit {:presented-revision nil :expected-revision nil}))))
    (doseq [bad [{:dpi-scale 0} {:dpi-scale ##Inf} {:logical-size [0 100]}
                 {:logical-size [##NaN 100]} {:pixel-size [1.5 2]}
                 {:local-position [0 ##Inf]} {:origin :unknown} {:sampling :unknown} {:fit :unknown}]]
      (is (= :invalid-geometry (reason (hit bad)))))))


(deftest linear-texel-neighborhood
  (let [buffer (pixel-buffer)
        options (merge geometry {:sampling :linear :local-position [100 50] :buffer buffer
                                 :presented-revision (:id buffer) :expected-revision (:id buffer)})
        hit (surface/local-position->texel options)
        corner (surface/local-position->texel (assoc options :local-position [0 0] :origin :bottom-left))
        cropped (surface/local-position->texel (assoc options :crop-rect [1 0 1 2]))]
    (is (= [0.5 0.5] (:uv hit) (:texel-position hit)))
    (is (= [[0 0 0.25] [1 0 0.25] [0 1 0.25] [1 1 0.25]] (:taps hit)))
    (is (< (math/mabs (- 1.0 (reduce + (map last (:taps hit))))) 1.0e-6))
    (is (= [0.5 0.5 0.5 1.0] (:rgba hit)))
    (is (= [-0.5 1.5] (:texel-position corner)))
    (is (= [0.0 0.0 1.0 1.0] (:rgba corner)))
    (is (every? #(= 1 (first %)) (:taps cropped)))
    (is (= [0.5 1.0 0.5 1.0] (:rgba cropped)))
    (is (= [1.0 0.0 0.0 1.0]
           (:rgba (surface/local-position->texel (assoc options :sampling :nearest :local-position [0 0])))))
    (is (= :unverified-pixel-buffer
           (reason (surface/local-position->texel (assoc options :pixel-size [1 1])))))
    (is (= :unverified-pixel-buffer
           (reason (surface/local-position->texel (assoc options :presented-revision :old :expected-revision :old)))))))


#?(:cljd nil :jolt nil :cljs nil
   :clj
   (do
     (defn- native-readback
       [assemble]
       (let [{:keys [reader writer admission]} (gpu/create-default-facts!)
             cursor (:dao.stream/cursor (stream/cursor reader :dao.stream/oldest))
             device (gpu/open-stream {:identity :surface-native-test :backend :headless
                                      :facts {:writer writer :admission admission} :admission admission})]
         (try
           (let [ready (stream/next reader cursor)
                 fact (:dao.stream/value ready)]
             (is (= :dao.nao.wgpu/ready (:dao.nao.wgpu/event fact)) (pr-str fact))
             (when (= :dao.nao.wgpu/ready (:dao.nao.wgpu/event fact))
               (let [epoch (:dao.nao.wgpu/epoch fact)
                     frame (assemble (assoc gpu-context :epoch epoch))
                     readback {:dao.nao.wgpu/op :dao.nao.wgpu/readback :dao.nao.wgpu/epoch epoch
                               :dao.nao.wgpu/request [100 0] :dao.nao.wgpu/format :rgba8unorm
                               :dao.nao.wgpu/source (assoc (:output frame) :rect [0 0 2 2])}
                     deadline (+ (System/nanoTime) 5000000000)]
                 (doseq [c (conj (:commands frame) readback)]
                   (is (= :dao.stream/ok (:dao.stream/outcome (stream/append! device c)))))
                 (loop [cursor (:dao.stream/cursor ready)]
                   (gpu/poll! device)
                   (let [{:dao.stream/keys [outcome value] next-cursor :dao.stream/cursor}
                         (stream/next reader cursor)]
                     (cond
                       (>= (System/nanoTime) deadline)
                       (throw (ex-info "Timed out waiting for native readback" {}))

                       (= :dao.stream/blocked outcome)
                       (do (Thread/sleep 1) (recur cursor))

                       (= :dao.nao.wgpu/readback-ready (:dao.nao.wgpu/event value))
                       (let [raw (bytes/to-vector (base64/decode (:dao.nao.wgpu/data value)))
                             stride (:dao.nao.wgpu/stride value)]
                         (into (subvec raw 0 8) (subvec raw stride (+ stride 8))))

                       (or (not= :dao.stream/ok outcome)
                           (#{:dao.nao.wgpu/refused :dao.nao.wgpu/execution-failed
                              :dao.nao.wgpu/lost :dao.nao.wgpu/readback-failed}
                            (:dao.nao.wgpu/event value)))
                       (throw (ex-info "Native surface command failed" {:outcome outcome :fact value}))

                       :else (recur next-cursor)))))))
           (finally
             (stream/close! device)
             (stream/close! writer)))))

     ;; This fixture requires a configured native terminal and a usable adapter.
     (when (= "1" (System/getenv "DATOM_SURFACE_NATIVE_TEST"))
       (deftest actual-wgpu-surface-readback
         (doseq [color-space [:linear-srgb :srgb]]
           (let [request (uast-request :wgpu color-space)
                 actual (native-readback #(surface/lower-uast-wgpu (assoc request :gpu %)))
                 encoded (mapv (fn [rgba] (mapv #(/ % 255.0) rgba)) (partition 4 actual))
                 oracle (:pixels (surface/evaluate-uast-software (uast-request :software color-space)))
                 report (surface/verify-sdr-parity encoded oracle)]
             (is (= :ok (:status report)) (pr-str report))))
         (let [buffer (pixel-buffer)
               actual (native-readback #(surface/assemble-pixel-buffer-frame
                                          buffer {:slot (slot) :gpu % :expected-id (:id buffer)}))]
           (is (= (:pixels buffer) actual)))))))
