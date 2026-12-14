(ns dao.postgraphics.wgpu-renderer-test
  (:require [clojure.test :refer [deftest is testing]]
            #?(:jolt [jolt.scheme :as scheme])
            [dao.host.bytes :as bytes]
            [dao.postgraphics.binary :as b]
            [dao.postgraphics.lowering :as lower]
            [dao.postgraphics.math :as m]
            #?@(:cljd [] :default [[dao.postgraphics.path :as path]])
            [dao.postgraphics.wgpu-renderer :as renderer]
            [dao.postgraphics.mock-wgpu :as mock]
            [dao.postgraphics.terminal :as terminal]
            [dao.stream :as stream] [dao.stream.ringbuffer :as rb]
            #?(:cljd ["dart:typed_data" :as td])))


(def config
  {:f32-bits #?(:cljd (fn [x]
                        (if (.-isNaN ^double x) 0x7fc00000
                            (let [bd (td/ByteData. 4)]
                              (.setFloat32 bd 0 x)
                              (.getUint32 bd 0))))
                :jolt (scheme/eval-string "(lambda (x) (let ([v (inexact x)]) (if (flnan? v) #x7fc00000 (let ([b (make-bytevector 4)]) (bytevector-ieee-single-set! b 0 v (endianness little)) (bytevector-u32-ref b 0 (endianness little))))))")
                :clj (fn [x] (if (Double/isNaN (double x)) 0x7fc00000 (Float/floatToIntBits (float x))))
                :cljs (fn [x]
                        (if (js/isNaN x) 0x7fc00000
                            (let [f (js/Float32Array. 1) u (js/Uint32Array. (.-buffer f))]
                              (aset f 0 x) (aget u 0)))))
   :viewport-size [64 64] :supports-render-targets? true :supports-image? true
   :generation-id "g" :generation-id-fn (constantly "recovered")})


(def clear-frame [{:op/kind :frame/clear :color [0 0 0 1]}])
(def rect {:op/kind :draw/fill-rect :rect [0 0 16 8] :color [1 0 0 1]})
(def rect-frame (into clear-frame [{:op/kind :clip/push-rect :rect [2 3 10 11]} rect {:op/kind :clip/pop}]))


(defn hex
  [b]
  (let [digits "0123456789abcdef"]
    (apply str (mapcat #(vector (nth digits (quot % 16)) (nth digits (mod % 16))) (bytes/to-vector b)))))


(defn ready-state
  []
  (renderer/handle-event (renderer/initial-state config) (mock/ready (mock/initial-state))))


(defn encode
  [s frame]
  (renderer/encode-frame s (lower/lower-frame frame config) {:generation-id "g" :submission-id 0}))


(defn normalized
  [x]
  (cond (bytes/bytes? x) (bytes/to-vector x)
        (map? x) (into {} (map (fn [[k v]] [k (normalized v)]) x))
        (sequential? x) (mapv normalized x)
        :else x))


(defn ring
  []
  (:dao.stream/handle (rb/create! {:dao.stream/type rb/transport-type rb/capacity-key 256})))


(defn values
  [h]
  (loop [c (:dao.stream/cursor (stream/cursor h :dao.stream/oldest)) out []]
    (let [r (stream/next h c)]
      (if (= :dao.stream/ok (:dao.stream/outcome r))
        (recur (:dao.stream/cursor r) (conj out (:dao.stream/value r))) out))))


(defn rig
  [options]
  (let [frames (ring) events (ring) effects (ring) signals (ring)
        r (renderer/bind frames events effects (assoc config :signal-handle signals))
        h (mock/bind effects events options)
        h (mock/step-until-blocked (mock/bootstrap h))]
    {:frames frames :events events :effects effects :signals signals
     :r (renderer/step-until-blocked r) :h h}))


(defn cycle-rig
  [{:keys [r h] :as rig}]
  (let [r (renderer/step-until-blocked r) h (mock/step-until-blocked h)]
    (assoc rig :h h :r (renderer/step-until-blocked r))))


(deftest golden-wire
  (let [[_ clear-effects] (encode (ready-state) clear-frame)
        [_ rect-effects] (encode (ready-state) rect-frame)]
    (is (= "01000000000000000001000000000000" (hex (b/encode-cfg {}))))
    (is (= "010000000100000000000000010000000000000000000000000000000000010001000000000000000000000000000000803f0000803f0200" (hex (:cmd-bytes (last clear-effects)))))
    (is (= "010000000600000000000000010000000000000000000000000000000000010001000000000000000000000000000000803f0000803f05000100000000000000030000000000000000000000804200008042000000000000803f040002000000320000000a0000000b00000006000200000000000000000000000000000008000300000000000000000000000b009e01000000000000010000000200" (hex (:cmd-bytes (last rect-effects)))))
    (is (= 56 (bytes/length (:cmd-bytes (last clear-effects)))))
    (is (= [:begin-pass :pipeline :viewport :scissor :vertex :uniforms :draw :end-pass]
           (mapv :op (:records (b/decode-commands (:cmd-bytes (last rect-effects)))))))
    (is (= [2 50 10 11] (mapv (nth (:records (b/decode-commands (:cmd-bytes (last rect-effects)))) 3) [:x :y :w :h])))))


(deftest nested-segments
  (let [frame [rect {:op/kind :target/push :target/id :a :target/width 32 :target/height 24}
               rect {:op/kind :target/push :target/id :b :target/width 8 :target/height 8}
               rect {:op/kind :target/pop} rect {:op/kind :target/pop} rect]
        lowered (lower/lower-frame frame config)
        [_ effects] (encode (ready-state) frame)
        cmd (b/decode-commands (:cmd-bytes (last effects)))
        passes (filterv #(= :begin-pass (:op %)) (:records cmd))
        [_ outcomes] (reduce (fn [[s out] e] (let [[s events] (mock/handle-effect s e)] [s (into out events)])) [(mock/initial-state) []] effects)]
    (is (= [:default :a :b :a :default] (mapv :target (:passes lowered))))
    (is (= [[1 1 0 0] [1 1 0 0] [1 1 0 0] [0 0 0 0] [0 0 0 0]]
           (mapv #(mapv % [:color-load :depth-load :color-store :depth-store]) passes)))
    (is (= 5 (count (filter #(= :end-pass (:op %)) (:records cmd)))))
    (is (= (mapv :color-id passes) [0 4 9 4 0]))
    (is (= :wgpu/frame-presented (:event (last outcomes))))))


(deftest asynchronous-round-trip-and-delayed-ack
  (let [rig (rig {:delay #{:wgpu/submit-frame}})
        _ (terminal/put-frame! (:frames rig) rect-frame)
        rig (cycle-rig rig)]
    (is (nil? (get-in rig [:r :terminal :presented-frame-id])))
    (is (some? (get-in rig [:r :terminal :pending-submission])))
    (is (empty? (filter #(= :dao.terminal/presented-geometry (:message/kind %)) (values (:signals rig)))))
    (let [[h events] (mock/release-delayed (:h rig))
          _ (doseq [e events] (stream/append! (:events rig) e))
          done (cycle-rig (assoc rig :h h))]
      (is (= 0 (get-in done [:r :terminal :presented-frame-id])))
      (is (nil? (get-in done [:r :terminal :pending-submission])))
      (doseq [e events] (stream/append! (:events done) e))
      (is (= 0 (get-in (cycle-rig done) [:r :terminal :presented-frame-id])))
      (is (= 1 (count (filter #(= :dao.terminal/presented-geometry (:message/kind %)) (values (:signals done)))))))))


(deftest immediate-terminal-ack
  (let [frames (ring) t (terminal/bind frames {:generation-id "g" :present-frame! (constantly {:geometry-report []})})]
    (terminal/put-frame! frames clear-frame)
    (let [result (terminal/step-until-blocked t)]
      (is (= 0 (get-in result [:binding :presented-frame-id])))
      (is (nil? (get-in result [:binding :pending-submission]))))))


(deftest caching-and-determinism
  (let [[s first-effects] (encode (ready-state) rect-frame)
        [_ second-effects] (encode s rect-frame)
        [_ repeated] (encode (ready-state) rect-frame)
        strip-req (fn [fx] (-> (:cmd-bytes (last fx)) b/decode-commands (dissoc :req/id)))]
    (is (= [:wgpu/submit-frame] (mapv :effect second-effects)))
    (is (= (strip-req first-effects) (strip-req second-effects)))
    (is (= (normalized first-effects) (normalized repeated)))
    (is (= 2 (count (filter #(= :wgpu/create-buffer (:effect %)) first-effects))))
    (is (= 2 (count (filter #(= :wgpu/write-buffer (:effect %)) first-effects))))))


(deftest canonical-rejection-and-failed-outcome
  (let [rig (rig {}) _ (terminal/put-frame! (:frames rig) [{:op/kind :unknown}]) rig (cycle-rig rig)]
    (is (= 1 (count (filter #(= :dao.terminal/rejection (:message/kind %)) (values (:signals rig)))))))
  (let [rig (rig {:fail {:wgpu/write-buffer -7}})
        _ (terminal/put-frame! (:frames rig) rect-frame)
        rig (cycle-rig rig) rig (cycle-rig rig)]
    (is (nil? (get-in rig [:r :terminal :presented-frame-id])))
    (is (= 1 (count (filter #(= :dao.terminal/frame-skipped (:message/kind %)) (values (:signals rig))))))
    (is (= -2 (:code (last (values (:events rig))))))))


(deftest loss-recovery-retains-frozen-data
  (let [rig (rig {}) _ (terminal/put-frame! (:frames rig) rect-frame) rig (cycle-rig rig)
        old-cache (get-in rig [:r :static-buffers])
        _ (stream/append! (:events rig) {:event :wgpu/device-lost :device-epoch 1})
        rig (cycle-rig rig)]
    (is (false? (get-in rig [:r :ready?])))
    (is (= (mapv (comp bytes/to-vector :bytes val) old-cache)
           (mapv (comp bytes/to-vector :bytes val) (get-in rig [:r :static-buffers]))))
    (stream/append! (:events rig) (mock/ready (mock/initial-state {:device-epoch 2})))
    (let [r (renderer/step-until-blocked (:r rig))
          h (assoc (:h rig) :device-epoch 2 :resources {})
          _ (terminal/put-frame! (:frames rig) rect-frame)
          done (cycle-rig (assoc rig :r r :h h))]
      (is (= "recovered" (get-in done [:r :terminal :generation-id])))
      (is (= 0 (get-in done [:r :terminal :presented-frame-id])))
      (is (= 2 (count (filter #(= :dao.terminal/reset (:message/kind %)) (values (:signals done))))))
      (is (= 4 (count (filter #(= :wgpu/write-buffer (:kind %)) (get-in done [:h :records]))))))))


(deftest descriptors-caps-poll-and-f32
  (doseq [[kind n] [[:context 24] [:texture 24] [:view 16] [:sampler 14]]]
    (let [data (b/encode-descriptor kind {})]
      (is (= n (bytes/length data))) (is (= 1 (:version (b/decode-descriptor kind data))))))
  (is (= "0000c07f" (hex (b/floats config [##NaN]))))
  (is (= [0.0 1.0 -2.5] (mapv #(b/read-f32 (b/floats config [0 1 -2.5]) %) [0 4 8])))
  (let [caps (b/frozen (concat (b/u32 1) (b/u32 3) (b/u32 0) [7 7 3 1 1]
                               (mapcat b/u32 [256 256 8192 65536 4])))
        decoded (b/decode-capabilities caps)]
    (is (= 37 (bytes/length caps))) (is (= [3 0] (:enabled-features decoded)))
    (is (= 256 (:min_uniform_buffer_offset_alignment decoded)))
    (is (true? (get-in decoded [:formats 1 :filterable?]))))
  (let [data (b/frozen (concat (b/u16 1) (b/i64 7) (b/u32 2)
                               (b/u16 3) (b/i64 0) (b/u32 2) (b/u32 9)))]
    (is (= [{:event :wgpu/frame-presented :req/id 7 :device-epoch 2}
            {:event :wgpu/device-lost :reason 9 :req/id 0 :device-epoch 2}] (b/decode-poll data)))))


(deftest malformed-wire-and-poisoning
  (let [[_ effects] (encode (ready-state) rect-frame) data (:cmd-bytes (last effects))
        n (bytes/length data)]
    ;; All byte truncations except the valid empty header and full stream.
    (doseq [i (range n) :when (not= i 12)]
      (is (= -7 (try (b/decode-commands (bytes/slice data 0 i)) nil
                     (catch #?(:cljd Object :clj Exception :cljs :default) e (:code (ex-data e)))))))
    (let [invalid (bytes/slice data 0 n)]
      (bytes/set! invalid 12 255)
      (is (= -7 (try (b/decode-commands invalid) nil (catch #?(:cljd Object :clj Exception :cljs :default) e (:code (ex-data e))))))))
  (let [cfg (b/encode-cfg {})] (bytes/set! cfg 15 1)
       (is (= -7 (try (b/decode-cfg cfg) nil (catch #?(:cljd Object :clj Exception :cljs :default) e (:code (ex-data e))))))))


(deftest no-production-before-ready-and-repeatable-ready
  (let [rig (rig {}) r (:r rig)]
    (is (= r (renderer/handle-event r (mock/ready (:h rig)))))
    (is (empty? (values (:effects rig)))))
  (let [frames (ring) events (ring) effects (ring)
        r (renderer/bind frames events effects config)]
    (terminal/put-frame! frames rect-frame)
    (renderer/step-until-blocked r)
    (is (empty? (values effects)))))


(deftest uniform-arena-snapshots
  (let [scene [rect {:op/kind :transform/push :translate [4 0]} rect {:op/kind :transform/pop}]
        [_ fx] (encode (ready-state) scene)
        uniforms (filterv #(= :uniforms (:op %)) (:records (b/decode-commands (:cmd-bytes (last fx)))))
        upload (last (filter #(= :wgpu/write-buffer (:effect %)) fx))
        data (:data-bytes upload)]
    (is (= [0 256] (mapv :arena-offset uniforms)))
    (is (= 1 (count (set (map :buffer-id uniforms)))))
    (is (= 512 (bytes/length data)))
    (is (every? zero? (map #(bytes/get data %) (concat (range 192 256) (range 448 512)))))
    (is (= (b/read-f32 data 48) (b/read-f32 data 304))) ; screen-space vertices; model = I
    ))


(deftest failed-later-chunk-poisons-submit-and-deduplicates
  (let [[_ effects] (encode (ready-state) rect-frame)
        before-submit (butlast effects)
        s (reduce (fn [s e] (first (mock/handle-effect s e))) (mock/initial-state) before-submit)
        vertex (first (filter #(= :wgpu/create-buffer (:effect %)) effects))
        write {:effect :wgpu/write-buffer :req/id 100 :device-epoch 1 :res/id (:res/id vertex)
               :offset 4 :data-bytes (b/frozen [0 0 0 0])}
        [s accepted] (mock/handle-effect s write)
        [s failed] (mock/handle-effect (assoc-in s [:fail 101] -7) (assoc write :req/id 101))
        [s rejected] (mock/handle-effect s (last effects))
        [duplicate repeated] (mock/handle-effect s (last effects))]
    (is (= :wgpu/ok (:event (first accepted))))
    (is (= -7 (:code (first failed))))
    (is (= -2 (:code (first rejected))))
    (is (not-any? #(= :wgpu/frame-presented (:event %)) rejected))
    (is (= rejected repeated))
    (is (:duplicate? (last (:records duplicate))))))


(deftest append-pressure-retains-identical-effects-and-one-in-flight
  (let [frames (ring) events (ring) signals (ring)
        accepted (atom []) attempts (atom []) open? (atom false)
        writer (reify stream/IDaoStreamWriter
                 (append!
                   [_ e]
                   (swap! attempts conj e)
                   (when @open? (swap! accepted conj e))
                   {:dao.stream/outcome (if @open? :dao.stream/ok :dao.stream/full)}))
        r (renderer/bind frames events writer (assoc config :signal-handle signals))
        _ (stream/append! events (mock/ready (mock/initial-state)))
        _ (terminal/put-frame! frames rect-frame)
        pending (renderer/step-until-blocked r)
        again (renderer/step-until-blocked pending)]
    (is (seq (:outbound-pending pending)))
    (is (= (:outbound-pending pending) (:outbound-pending again)))
    (is (nil? (get-in again [:terminal :presented-frame-id])))
    (is (apply identical? @attempts))
    (reset! open? true)
    (let [sent (renderer/step-until-blocked again)]
      (is (empty? (:outbound-pending sent)))
      (is (= 6 (count @accepted)))
      (terminal/put-frame! frames rect-frame)
      (renderer/step-until-blocked sent)
      (is (= 6 (count @accepted))))))


(deftest mid-frame-clear-and-resolved-format-cache
  (let [[s fx] (encode (ready-state) [rect {:op/kind :frame/clear :color [0 1 0 1]} rect])
        rs (:records (b/decode-commands (:cmd-bytes (last fx))))
        changed (renderer/handle-event s {:event :wgpu/surface-reconfigured :device-epoch 1 :surface-format 1})
        [_ next-fx] (encode changed [rect {:op/kind :frame/clear :color [0 1 0 1]} rect])]
    (is (= 2 (count (filter #(= :begin-pass (:op %)) rs))))
    (is (= 2 (count (filter #(= :end-pass (:op %)) rs))))
    (is (= 1 (count (filter #(= :wgpu/create-pipeline (:effect %)) next-fx))))
    (is (= 0 (count (filter #(= :wgpu/create-buffer (:effect %)) next-fx))))))


(deftest cfg-kinds-and-integer-domains
  (doseq [kind (range 7)]
    (let [fmt (if (= kind 5) 255 0) cfg (b/encode-cfg {:kind kind :color-format fmt})]
      (is (= kind (:kind (b/decode-cfg cfg))))
      (is (= fmt (:color-format (b/decode-cfg cfg))))))
  (is (= b/max-id (b/read-id (b/frozen (b/i64 b/max-id)) 0 false)))
  (is (= -1 (b/read-id (b/frozen (b/i64 -1)) 0 true)))
  (is (= [255 255 255 255] (b/i32 -1)))
  (is (= -7 (try (b/i64 (inc b/max-id)) nil (catch #?(:cljd Object :clj Exception :cljs :default) e (:code (ex-data e)))))))


(deftest resource-ids-increase-across-device-recovery
  (let [[before first-effects] (encode (ready-state) rect-frame)
        lost (renderer/handle-event before {:event :wgpu/device-lost :device-epoch 1})
        ready (renderer/handle-event lost (mock/ready (mock/initial-state {:device-epoch 2})))
        [after recovered-effects] (encode ready rect-frame)
        creates #{:wgpu/create-pipeline :wgpu/create-buffer :wgpu/create-texture
                  :wgpu/create-texture-view :wgpu/create-sampler}
        ids (fn [effects] (mapv :res/id (filter #(contains? creates (:effect %)) effects)))
        first-ids (ids first-effects)
        recovered-ids (ids recovered-effects)]
    (is (= (:next-res before) (:next-res lost) (:next-res ready)))
    (is (seq first-ids))
    (is (seq recovered-ids))
    (is (< (apply max first-ids) (apply min recovered-ids)))
    (is (apply < (concat first-ids recovered-ids)))
    (is (> (:next-res after) (:next-res before)))))


(deftest duplicate-active-resource-is-minus-two
  (doseq [kind [:wgpu/create-buffer :wgpu/create-pipeline :wgpu/create-texture
                :wgpu/create-texture-view :wgpu/create-sampler]]
    (let [s (assoc-in (mock/initial-state) [:resources 1] {:kind :buffer :size 16 :usage 3})
          [after events] (mock/handle-effect s {:effect kind :req/id 2 :device-epoch 1 :res/id 1})]
      (is (= :wgpu/error (:event (first events))))
      (is (= -2 (:code (first events))))
      (is (= (:resources s) (:resources after)))))
  (let [create {:effect :wgpu/create-buffer :req/id 1 :device-epoch 1 :res/id 1 :size 16 :usage 3}
        [s original] (mock/handle-effect (mock/initial-state) create)
        [after retried] (mock/handle-effect s create)]
    (is (= :wgpu/ok (:event (first original))))
    (is (= original retried))
    (is (= (:resources s) (:resources after)))))


(deftest destroy-unknown-or-destroyed-resource-is-minus-two
  (let [s (assoc-in (mock/initial-state) [:resources 1] {:kind :buffer :size 16 :usage 3})
        destroy {:effect :wgpu/destroy-resource :req/id 1 :device-epoch 1 :res/id 1}
        [s unknown] (mock/handle-effect s (assoc destroy :res/id 2))
        [s destroyed] (mock/handle-effect s (assoc destroy :req/id 2))
        [s retried] (mock/handle-effect s (assoc destroy :req/id 2))
        [s repeated] (mock/handle-effect s (assoc destroy :req/id 3))
        [_ obsolete] (mock/handle-effect (assoc s :device-epoch 2) (assoc destroy :req/id 4))]
    (is (= -2 (:code (first unknown))))
    (is (= :wgpu/ok (:event (first destroyed))))
    (is (not (contains? (:resources s) 1)))
    (is (= destroyed retried))
    (is (= -2 (:code (first repeated))))
    (is (= -2 (:code (first obsolete))))))


(def persistent-id :cache/sidebar)


(defn lifecycle-request
  [s kind]
  {:effect kind :device-epoch (:device-epoch s) :target/id persistent-id
   :width 32 :height 24})


(defn create-persistent
  [s]
  (renderer/handle-effect s (lifecycle-request s :wgpu/create-persistent-target)))


(defn persistent-frame
  [load-op revision guard draws]
  (into [(merge {:op/kind :target/push :target/id persistent-id :target/persistent? true
                 :target/load load-op :target/next-revision revision} guard)]
        (conj draws {:op/kind :target/pop})))


(def persistent-sample
  [{:op/kind :draw/image :image/source persistent-id :rect [0 0 32 24]}])


(defn rejection-data
  [f]
  (try (f) nil
       (catch #?(:clj Exception :cljs :default :cljd Object :jolt Exception) e
         (ex-data e))))


(defn submit-records
  [rig]
  (->> (values (:effects rig))
       (filter #(= :wgpu/submit-frame (:effect %)))
       last :cmd-bytes b/decode-commands :records))


(deftest persistent-target-lifecycle-and-dirty-rect
  (let [rig (update (rig {}) :r create-persistent)
        rig (cycle-rig rig)
        target (get-in rig [:r :persistent-targets persistent-id])
        allocation (:allocation target)
        color-id (:color-id allocation)
        submit (fn [rig frame]
                 (terminal/put-frame! (:frames rig) frame)
                 (cycle-rig rig))]
    (is (= 4 (count (:resource-ids allocation))))
    (is (every? #(contains? (get-in rig [:h :resources]) %) (:resource-ids allocation)))
    (let [uninitialized (submit rig persistent-sample)]
      (is (= {:reason :validation-failure :target/id persistent-id :target/uninitialized? true}
             (select-keys (last (values (:signals uninitialized)))
                          [:reason :target/id :target/uninitialized?])))
      (is (nil? (get-in uninitialized [:r :persistent-targets persistent-id :revision])))
      (is (empty? (filter #(= :wgpu/submit-frame (:effect %)) (values (:effects uninitialized)))))
      (let [written (submit uninitialized (persistent-frame :clear 1 {} [rect]))
            sampled (reduce (fn [rig _]
                              (let [rig (submit rig persistent-sample)
                                    records (submit-records rig)]
                                (is (= [0] (mapv :color-id (filter #(= :begin-pass (:op %)) records))))
                                (is (= [color-id] (mapv :view-id (filter #(= :texture (:op %)) records))))
                                rig))
                            written (range 99))
            dirty (submit sampled (persistent-frame :load 2 {:target/expected-revision 1}
                                                    [{:op/kind :clip/push-rect :rect [2 3 10 11]}
                                                     rect {:op/kind :clip/pop}]))
            records (submit-records dirty)]
        (is (= (get-in written [:r :persistent-targets]) (get-in sampled [:r :persistent-targets])))
        (is (= [[color-id 0 0]] (mapv (juxt :color-id :color-load :depth-load)
                                      (filter #(= :begin-pass (:op %)) records))))
        (is (= [[2 10 10 11]] (mapv (juxt :x :y :w :h) (filter #(= :scissor (:op %)) records))))
        (is (= 2 (get-in dirty [:r :persistent-targets persistent-id :revision])))
        (doseq [guard [{} {:target/expected-revision 1}]]
          (let [before (count (values (:effects dirty)))
                rejected (submit dirty (persistent-frame :load 3 guard [rect]))]
            (is (= before (count (values (:effects rejected)))))
            (is (= (get-in dirty [:r :persistent-targets]) (get-in rejected [:r :persistent-targets])))
            (is (= {:message/kind :dao.terminal/rejection :reason :target-revision-mismatch
                    :target/id persistent-id :expected-revision (:target/expected-revision guard)
                    :actual-revision 2}
                   (dissoc (last (values (:signals rejected))) :submission-id)))))
        (let [destroyed (cycle-rig (update dirty :r #(renderer/handle-effect
                                                       % (lifecycle-request % :wgpu/destroy-persistent-target))))]
          (is (empty? (get-in destroyed [:r :persistent-targets])))
          (is (not-any? #(contains? (get-in destroyed [:h :resources]) %) (:resource-ids allocation)))
          (is (= :validation-failure
                 (:reason (last (values (:signals (submit destroyed persistent-sample))))))))))))


(deftest persistent-target-epoch-invalidation
  (let [s (create-persistent (ready-state))
        epoch (:device-epoch s)
        lowered (lower/lower-frame (persistent-frame :clear "initial" {} [rect])
                                   (assoc config :persistent-targets (:persistent-targets s)))
        [s _] (renderer/encode-frame s lowered {:generation-id "g" :submission-id 1})]
    (doseq [event [{:event :wgpu/device-lost :device-epoch epoch}
                   {:message/kind :dao.terminal/reset}]]
      (let [lost (renderer/handle-event s event)
            ready (renderer/handle-event lost {:event :wgpu/ready :device-epoch (inc epoch)})]
        (is (empty? (:persistent-targets lost)))
        (is (= :validation-failure
               (:dao.postgraphics/reason
                 (rejection-data #(renderer/handle-effect ready (lifecycle-request s :wgpu/create-persistent-target))))))
        (is (= :validation-failure
               (:dao.postgraphics/reason (rejection-data #(lower/lower-frame persistent-sample config)))))
        (is (nil? (get-in (create-persistent ready) [:persistent-targets persistent-id :revision])))))))


(deftest persistent-target-revision-publishes-on-ack
  (let [rig (cycle-rig (update (rig {:delay #{:wgpu/submit-frame}}) :r create-persistent))
        _ (terminal/put-frame! (:frames rig) (persistent-frame :clear 1 {} [rect]))
        waiting (cycle-rig rig)
        [h events] (mock/release-delayed (:h waiting))]
    (is (nil? (get-in waiting [:r :persistent-targets persistent-id :revision])))
    (doseq [event events] (stream/append! (:events waiting) event))
    (is (= 1 (get-in (cycle-rig (assoc waiting :h h))
                     [:r :persistent-targets persistent-id :revision])))))


(deftest persistent-target-frame-validation
  (let [targets (:persistent-targets (create-persistent (ready-state)))
        opts (assoc config :persistent-targets targets)
        local {:op/kind :target/push :target/id :local :target/width 8 :target/height 8}
        pop-target {:op/kind :target/pop}
        sample (first persistent-sample)
        rejection #(rejection-data (fn [] (lower/lower-frame % opts)))]
    (doseq [draws [[sample] [local sample pop-target]]]
      (is (= :validation-failure
             (:dao.postgraphics/reason (rejection (persistent-frame :clear 1 {} draws))))))
    (is (= {:dao.postgraphics/reason :target-revision-mismatch :target/id persistent-id
            :expected-revision 1 :actual-revision nil}
           (rejection (persistent-frame :load 2 {:target/expected-revision 1} [rect]))))
    (doseq [push [(assoc local :target/id persistent-id)
                  (assoc local :target/persistent? :yes)]]
      (is (= :validation-failure (:dao.postgraphics/reason (rejection [push pop-target])))))
    (doseq [descriptor [{:target/width 32} {:target/height 24}
                        {:target/format :rgba8} {:target/mipmap false}]]
      (is (= :validation-failure
             (:dao.postgraphics/reason (rejection (persistent-frame :clear 1 descriptor [rect]))))))
    (let [written (persistent-frame :clear 1 {} [rect])]
      (is (nil? (rejection (conj written (assoc sample :target/expected-revision 1)))))
      (doseq [expected [nil 2]]
        (is (= {:dao.postgraphics/reason :target-revision-mismatch :target/id persistent-id
                :expected-revision expected :actual-revision 1}
               (rejection (conj written (assoc sample :target/expected-revision expected)))))))))


(deftest persistent-target-stream-reset
  (let [{:keys [r events] :as rig} (cycle-rig (update (rig {}) :r create-persistent))]
    (is (contains? (:persistent-targets r) persistent-id))
    (stream/append! events {:message/kind :dao.terminal/reset :device-epoch (:device-epoch r)})
    (let [reset-state (renderer/step-until-blocked (:r rig))]
      (is (false? (:ready? reset-state)))
      (is (empty? (:persistent-targets reset-state)))
      (is (empty? (:pending-lifecycle reset-state))))))


(deftest persistent-target-failed-frame-preserves-revision
  (let [rig (cycle-rig (update (rig {}) :r create-persistent))
        _ (terminal/put-frame! (:frames rig) (persistent-frame :clear 1 {} [rect]))
        written (cycle-rig rig)
        _ (terminal/put-frame! (:frames written)
                               (persistent-frame :load 2 {:target/expected-revision 1} [rect]))
        failed (cycle-rig (assoc-in written [:h :fail :wgpu/submit-frame] -7))]
    (is (= 1 (get-in written [:r :persistent-targets persistent-id :revision])))
    (is (some #(= :wgpu/error (:event %)) (values (:events failed))))
    (is (nil? (get-in failed [:r :terminal :pending-submission])))
    (is (= (get-in written [:r :persistent-targets]) (get-in failed [:r :persistent-targets])))))


(deftest persistent-target-lifecycle-outcomes
  (let [created (update (rig {}) :r create-persistent)
        accepted (cycle-rig created)
        failed (cycle-rig (assoc-in (update (rig {}) :r create-persistent)
                                    [:h :fail :wgpu/create-texture] -7))
        limited (assoc-in (:r (rig {})) [:capabilities :max_texture_dimension_2d] 16)
        ready-without-caps (renderer/handle-event (renderer/initial-state config)
                                                  {:event :wgpu/ready :device-epoch 1})]
    (is (seq (get-in created [:r :pending-lifecycle])))
    (is (empty? (get-in accepted [:r :pending-lifecycle])))
    (is (contains? (get-in accepted [:r :persistent-targets]) persistent-id))
    (is (some #(= :wgpu/error (:event %)) (values (:events failed))))
    (is (empty? (get-in failed [:r :persistent-targets])))
    (is (empty? (get-in failed [:r :pending-lifecycle])))
    (is (= :unsupported-op (:dao.postgraphics/reason (rejection-data #(create-persistent limited)))))
    (is (empty? (:pending-lifecycle (renderer/step-until-blocked limited))))
    (is (contains? (:persistent-targets (create-persistent ready-without-caps)) persistent-id))))


(deftest stale-lifecycle-error-preserves-recreated-target
  (let [{:keys [r events]} (update (rig {}) :r create-persistent)
        old-request (first (keys (:pending-lifecycle r)))
        recreated (-> r
                      (renderer/handle-effect (lifecycle-request r :wgpu/destroy-persistent-target))
                      create-persistent)]
    (stream/append! events {:event :wgpu/error :device-epoch (:device-epoch r)
                            :req/id old-request :code -7})
    (let [settled (renderer/step-until-blocked recreated)]
      (is (= (:persistent-targets recreated) (:persistent-targets settled)))
      (is (= (dissoc (:pending-lifecycle recreated) old-request) (:pending-lifecycle settled))))))


(defn surface-request
  [kind id options]
  (merge {:effect kind :surface/id id :device-epoch 1} options))


(deftest independent-surface-submissions
  (let [{:keys [frames events effects] :as setup}
        (rig {:surface/alpha-modes {:secondary #{:opaque :premultiplied}}})
        attach (surface-request :wgpu/attach-surface :secondary
                                {:width 120 :height 80 :alpha-mode :premultiplied})
        attached (cycle-rig (update setup :r renderer/handle-effect attach))
        _ (terminal/put-frame! frames {:surface/id :secondary :frame rect-frame})
        stalled (cycle-rig (assoc-in attached [:h :delay] #{:wgpu/submit-frame}))
        _ (terminal/put-frame! frames {:surface/id :secondary :frame rect-frame})
        busy (cycle-rig stalled)
        _ (terminal/put-frame! frames rect-frame)
        primary (cycle-rig (assoc-in busy [:h :delay] #{}))
        submits (filter #(= :wgpu/submit-frame (:effect %)) (values effects))
        detached (cycle-rig (update primary :r renderer/handle-effect
                                    (surface-request :wgpu/detach-surface :secondary {})))
        [host delayed] (mock/release-delayed (:h detached))
        _ (doseq [event delayed] (stream/append! events event))
        _ (terminal/put-frame! frames {:surface/id :secondary :frame clear-frame})
        rejected (cycle-rig (assoc detached :h host))
        _ (terminal/put-frame! frames rect-frame)
        final (cycle-rig rejected)]
    (is (= :premultiplied (get-in attached [:r :surfaces :secondary :alpha-mode])))
    (is (= [:secondary :primary] (mapv :surface/id submits)))
    (is (= [2 1] (mapv :surface-epoch submits)))
    (is (= [:wgpu/frame-presented] (mapv :event delayed)))
    (is (= [[120 80] [64 64]]
           (mapv (fn [effect]
                   (let [records (:records (b/decode-commands (:cmd-bytes effect)))
                         viewport (first (filter #(= :viewport (:op %)) records))]
                     (mapv (comp int viewport) [:w :h])))
                 submits)))
    (is (= 1 (count (filter #(= :wgpu/create-pipeline (:effect %)) (values effects)))))
    (is (some? (get-in primary [:r :surfaces :secondary :terminal :pending-submission])))
    (is (= 0 (get-in primary [:r :terminal :presented-frame-id])))
    (is (nil? (get-in detached [:r :surfaces :secondary])))
    (is (= [{:message/kind :dao.terminal/frame-skipped :submission-id 1}]
           (filterv #(= :dao.terminal/frame-skipped (:message/kind %)) (values (:signals detached)))))
    (is (some #(= {:event :wgpu/error :code -11 :surface/id :secondary}
                  (select-keys % [:event :code :surface/id]))
              (values (:signals rejected))))
    (is (= 1 (get-in final [:r :terminal :presented-frame-id])))))


(deftest surface-alpha-mode-refusal
  (let [request (surface-request :wgpu/attach-surface :secondary {:width 12 :height 8})
        setup (rig {:surface/alpha-modes {:secondary #{:opaque}}})
        refuse (fn [state mode]
                 (try
                   (renderer/handle-effect state (assoc request :alpha-mode mode))
                   nil
                   (catch #?(:clj Exception :cljs :default :cljd Object) e
                     (ex-data e))))]
    (doseq [mode [:premultiplied :postmultiplied :unknown]]
      (is (= {:event :wgpu/unsupported :code -8 :surface/id :secondary}
             (refuse (:r setup) mode))))
    (let [attached (cycle-rig (update setup :r renderer/handle-effect request))]
      (is (= :opaque (get-in attached [:r :surfaces :secondary :alpha-mode]))))
    (let [setup (rig {})
          refused (cycle-rig (update setup :r renderer/handle-effect
                                     (assoc request :alpha-mode :premultiplied)))]
      (is (nil? (get-in refused [:r :surfaces :secondary])))
      (is (some #(and (= :wgpu/unsupported (:event %)) (= -8 (:code %)))
                (values (:events refused)))))))


(deftest detached-or-unattached-frame-rejected-while-primary-is-busy
  (let [{:keys [frames signals] :as setup}
        (rig {:delay #{:wgpu/submit-frame}})
        attached (cycle-rig (update setup :r renderer/handle-effect
                                    (surface-request :wgpu/attach-surface :secondary {})))
        detached (cycle-rig (update attached :r renderer/handle-effect
                                    (surface-request :wgpu/detach-surface :secondary {})))
        _ (terminal/put-frame! frames clear-frame)
        busy (cycle-rig detached)
        pending (get-in busy [:r :terminal :pending-submission])
        _ (doseq [id [:secondary :unattached]]
            (terminal/put-frame! frames {:surface/id id :frame clear-frame}))
        rejected (cycle-rig busy)]
    (is (some? pending))
    (is (= pending (get-in rejected [:r :terminal :pending-submission])))
    (is (= [:secondary :unattached]
           (mapv :surface/id (filter #(= -11 (:code %)) (values signals)))))))


(deftest device-loss-and-reset-abort-all-submissions
  (doseq [tag [:wgpu/device-lost :dao.terminal/reset]
          primary-active? [false true]]
    (let [{:keys [frames events signals] :as setup} (rig {:delay #{:wgpu/submit-frame}})
          attached (cycle-rig (update setup :r renderer/handle-effect
                                      (surface-request :wgpu/attach-surface :secondary {})))
          _ (terminal/put-frame! frames {:surface/id :secondary :frame clear-frame})
          _ (when primary-active? (terminal/put-frame! frames clear-frame))
          waiting (cycle-rig attached)
          _ (stream/append! events {(if (= tag :dao.terminal/reset) :message/kind :event) tag
                                    :device-epoch 1 :surface/id :secondary})
          lost (cycle-rig waiting)]
      (is (some? (get-in waiting [:r :surfaces :secondary :terminal :pending-submission])))
      (is (= primary-active? (some? (get-in waiting [:r :terminal :pending-submission]))))
      (is (false? (get-in lost [:r :ready?])))
      (is (empty? (get-in lost [:r :surfaces])))
      (is (nil? (get-in lost [:r :terminal :pending-submission])))
      (is (= (if primary-active? #{1 2} #{1})
             (into #{} (keep #(when (= :dao.terminal/frame-skipped (:message/kind %))
                                (:submission-id %))) (values signals))))
      (stream/append! events (mock/ready (mock/initial-state {:device-epoch 2})))
      (terminal/put-frame! frames clear-frame)
      (let [recovered (cycle-rig (assoc lost :h (mock/bind (:effects setup) events {:device-epoch 2})))]
        (is (= 0 (get-in recovered [:r :terminal :presented-frame-id])))))))


(deftest surface-resize-preserves-each-attachment-epoch
  (let [{:keys [events] :as setup}
        (rig {:surface/alpha-modes {:secondary [:opaque :postmultiplied]}})
        attached (cycle-rig (update setup :r renderer/handle-effect
                                    (surface-request :wgpu/attach-surface :secondary
                                                     {:alpha-mode :postmultiplied})))
        _ (doseq [[id width] [[:primary 140] [:secondary 70]]]
            (stream/append! events {:event :surface/resize :surface/id id :width width :height 80}))
        resized (cycle-rig attached)]
    (is (= :postmultiplied (get-in resized [:r :surfaces :secondary :alpha-mode])))
    (doseq [[id width epoch] [[:primary 140 1] [:secondary 70 2]]]
      (is (= [width 80 epoch]
             (mapv (get-in resized [:r :surfaces id]) [:width :height :surface-epoch]))))
    (is (= [2 1 2] (mapv :surface-epoch (filter #(= :wgpu/ok (:event %)) (values events)))))))


(deftest global-ticks-expire-each-surface-on-its-own-deadline
  (let [{:keys [frames events signals] :as setup} (rig {:delay #{:wgpu/submit-frame}})
        attached (cycle-rig (update setup :r renderer/handle-effect
                                    (surface-request :wgpu/attach-surface :secondary {})))
        tick (fn [rig timestamp]
               (stream/append! events {:event :surface/tick :timestamp-ms timestamp})
               (cycle-rig rig))
        _ (terminal/put-frame! frames {:surface/id :secondary :frame clear-frame})
        secondary (tick (cycle-rig attached) 10)
        _ (stream/append! events {:event :surface/tick :surface/id :primary :timestamp-ms 20})
        _ (terminal/put-frame! frames clear-frame)
        waiting (tick (cycle-rig secondary) 20)
        expired (tick waiting 1010)
        lost (tick expired 1020)]
    (is (= 1010 (get-in waiting [:r :surfaces :secondary :terminal :ack-deadline-ms])))
    (is (= 1020 (get-in waiting [:r :terminal :ack-deadline-ms])))
    (is (get-in expired [:r :ready?]))
    (is (nil? (get-in expired [:r :surfaces :secondary])))
    (is (nil? (get-in expired [:h :surfaces :secondary])))
    (is (some? (get-in expired [:r :terminal :pending-submission])))
    (is (false? (get-in lost [:r :ready?])))
    (is (= [1 2] (into [] (keep #(when (= :dao.terminal/frame-skipped (:message/kind %))
                                   (:submission-id %))) (values signals))))))


(deftest mock-surface-requests-default-to-primary
  (let [initial (mock/initial-state {:primary-surface-id :main})
        [attached attach-events] (mock/handle-effect initial {:effect :wgpu/attach-surface
                                                              :req/id 1 :device-epoch 1})
        [detached detach-events] (mock/handle-effect attached {:effect :wgpu/detach-surface
                                                               :req/id 2 :device-epoch 1})]
    (is (= 2 (get-in attached [:surfaces :main :surface-epoch])))
    (is (= [2 2] (mapv :surface-epoch attach-events)))
    (is (nil? (get-in detached [:surfaces :main])))
    (is (= [2] (mapv :surface-epoch detach-events)))))


(def external-import
  {:effect :wgpu/import-external-texture :device-epoch 1
   :foreign/id :foreign/id :attachment/gen 1 :width 32 :height 16
   :frame/payload {:local/token :frame/first}})


(def external-image
  {:op/kind :draw/image :image/source [:external :foreign/id] :rect [0 0 32 16]})


(def external-mesh
  {:op/kind :draw3d/mesh :texture/source [:external :foreign/id]
   :vertices [[0 0 0] [1 0 0] [0 1 0]] :indices [[0 1 2]]
   :uvs [[0 0] [1 0] [0 1]] :fill [1 1 1 1]})


(def external-camera
  {:op/kind :camera3d/set :camera3d/projection :perspective
   :camera3d/fov 45.0 :camera3d/near 0.1 :camera3d/far 10.0
   :camera3d/position [0 0 2]})


(deftest external-texture-import-and-sampling
  (let [rig (rig {})
        pending (update rig :r renderer/handle-effect (assoc external-import :native/handle 1234))
        imported (cycle-rig pending)
        effect (first (values (:effects imported)))
        id (:res/id effect)]
    (is (= (assoc external-import :req/id 1 :res/id id) effect))
    (is (= :external-texture (get-in imported [:h :resources id :kind])))
    (doseq [draw [external-image external-mesh]]
      (is (= :validation-failure
             (:dao.postgraphics/reason (rejection-data #(encode (:r pending) [external-camera draw])))))
      (is (= :validation-failure
             (:dao.postgraphics/reason (rejection-data #(encode (:r rig) [external-camera draw]))))))
    (stream/append! (:frames imported) [external-image external-camera external-mesh])
    (let [rendered (cycle-rig imported)
          records (submit-records rendered)]
      (is (= [id id] (mapv :view-id (filter #(= :texture (:op %)) records))))
      (is (= 3 (:vertex-count (last (filter #(= :draw (:op %)) records)))))
      (is (some #(= :wgpu/frame-presented (:event %)) (values (:events rendered))))
      (is (not-any? #(= :wgpu/write-texture (:effect %)) (values (:effects rendered)))))))


(deftest external-texture-validation-and-lifetime
  (doseq [payload [{:native/pointer 1234} {:local/token 1234}
                   {:local/token :frame/first :native/pointer 1234}]]
    (is (= :validation-failure
           (:dao.postgraphics/reason
             (rejection-data #(renderer/handle-effect (ready-state)
                                                      (assoc external-import :frame/payload payload)))))))
  (doseq [payload [{:cbor/bytes (b/frozen [0])}
                   {:hash/algorithm :blake3 :hash/hex (apply str (repeat 64 "0"))}]]
    (let [s (renderer/handle-effect (ready-state) (assoc external-import :frame/payload payload))
          [_ events] (mock/handle-effect (mock/initial-state) (first (:outbound-pending s)))]
      (is (= :wgpu/ok (:event (first events))))))
  (let [imported (cycle-rig (update (rig {}) :r renderer/handle-effect external-import))
        id (get-in imported [:r :external-textures :foreign/id :res/id])
        detach (assoc (select-keys external-import [:foreign/id :attachment/gen])
                      :effect/kind :foreign-surface/detach)
        stale (cycle-rig (update imported :r renderer/handle-effect (assoc detach :attachment/gen 2)))]
    (is (contains? (get-in stale [:h :resources]) id))
    (doseq [request [detach {:effect :wgpu/destroy-resource :device-epoch 1 :res/id id}]]
      (let [imported (cycle-rig (update (rig {}) :r renderer/handle-effect external-import))
            released (cycle-rig (update imported :r renderer/handle-effect request))]
        (is (not (contains? (get-in released [:h :resources]) id)))
        (is (= :validation-failure
               (:dao.postgraphics/reason (rejection-data #(encode (:r released) [external-image])))))))
    (doseq [tag [:wgpu/device-lost :dao.terminal/reset]]
      (let [event {:event tag :device-epoch 1}
            lost (renderer/handle-event (:r imported) event)
            h (mock/handle-event (:h imported) event)
            recovered (renderer/handle-event lost (mock/ready h))]
        (is (empty? (:external-textures lost)))
        (is (empty? (:resources h)))
        (is (= 2 (:device-epoch recovered)))
        (is (= :validation-failure
               (:dao.postgraphics/reason (rejection-data #(encode recovered [external-camera external-mesh]))))))))
  (let [failed (cycle-rig (update (rig {:fail {:wgpu/import-external-texture -7}})
                                  :r renderer/handle-effect external-import))]
    (is (= :validation-failure
           (:dao.postgraphics/reason (rejection-data #(encode (:r failed) [external-image])))))))


(deftest local-token-requires-local-transport
  (doseq [transport [:dao.stream/ws :dao.stream/remote]]
    (let [writer (reify stream/IDaoStreamDescriptor
                   (descriptor
                     [_]
                     {:dao.stream/outcome :dao.stream/ok
                      :dao.stream/descriptor {:dao.stream/type transport}}))]
      (is (= :validation-failure
             (:dao.postgraphics/reason
               (rejection-data #(renderer/handle-effect
                                  (assoc (ready-state) :effect-writer writer)
                                  external-import))))))))


(deftest legacy-profile-refuses-lit-meshes
  (is (= :wgpu/unsupported
         (:dao.postgraphics/reason
           (rejection-data #(encode (ready-state)
                                    [external-camera
                                     {:op/kind :state/lighting-enable :enabled true}
                                     (assoc external-mesh :normals (vec (repeat 3 [0 0 1])))]))))))


(deftest validate-frame-rejects-malformed-external-sources
  (doseq [source [[:external] [:external 123] [:external ""] [:external :id :extra]]
          [draw source-key] [[external-image :image/source] [external-mesh :texture/source]]]
    (is (= :validation-failure
           (:dao.postgraphics/reason
             (rejection-data #(lower/validate-frame!
                                [external-camera (assoc draw source-key source)] config)))))))


(def pv-meta {:foreign/id ::pv :foreign/surface {:mode :platform-view}})


(def pv-region
  {:op/kind :meta/region :rect [8 16 40 25] :op/meta pv-meta})


(def pv-overlay
  {:op/kind :draw/fill-rect :rect [4 6 12 10] :color [0 1 0 1]})


(def pv-world-3d
  {:op/kind :meta/region :region/space :world-3d
   :local-size {:width 40 :height 25}
   :quad3d [[0 0 -2] [2 0 -2] [2 1 -2] [0 1 -2]] :op/meta pv-meta})


(deftest platform-view-over-layer-split
  (let [frame [rect pv-region pv-overlay]
        lowered (lower/lower-frame frame config)
        [_ effects] (encode (ready-state) frame)
        submit (last effects)
        begins (filterv #(= :begin-pass (:op %))
                        (:records (b/decode-commands (:cmd-bytes submit))))]
    (is (= [:under-layer :over-layer] (mapv :layer (:passes lowered))))
    (is (= [:clear :clear] (mapv #(get-in % [:color :load]) (:passes lowered))))
    (is (= [nil [0 0 0 0]]
           (mapv #(get-in % [:color :clear-value]) (:passes lowered))))
    (is (= [[[0 0 16 8]] [[4 6 12 10]]]
           (mapv (fn [pass] (mapv (comp :rect :op) (:draws pass))) (:passes lowered))))
    (is (= [{:foreign/id ::pv :rect [8.0 23.0 40.0 25.0]}]
           (:platform-view/splits lowered)))
    (is (= {:foreign/id ::pv :rect [8.0 23.0 40.0 25.0]}
           (get-in lowered [:passes 1 :platform-view/split])))
    (is (= 2 (count begins)))
    (is (= [1.0 0.0] (mapv :clear-a begins)))
    (is (= (:platform-view/splits lowered) (:platform-view/splits submit)))))


(deftest platform-view-without-later-draws-keeps-single-pass
  (let [lowered (lower/lower-frame [rect pv-region] config)
        [_ effects] (encode (ready-state) [rect pv-region])
        submit (last effects)]
    (is (= [] (:platform-view/splits lowered)))
    (is (= [nil] (mapv :layer (:passes lowered))))
    (is (= 1 (count (filter #(= :begin-pass (:op %))
                            (:records (b/decode-commands (:cmd-bytes submit)))))))
    (is (not (contains? submit :platform-view/splits)))))


(deftest platform-view-split-rect-follows-transform-and-clips
  (let [v6 (assoc config :postgraphics/version 6)
        translated [{:op/kind :transform/push :translate [4 6]}
                    pv-region {:op/kind :transform/pop} pv-overlay]
        clipped [{:op/kind :clip/push-rect :rect [0 8 64 32]}
                 pv-region {:op/kind :clip/pop} pv-overlay]
        scaled [{:op/kind :transform/push :scale [2 1]}
                pv-region {:op/kind :transform/pop} pv-overlay]]
    (is (= [{:foreign/id ::pv :rect [12.0 17.0 40.0 25.0]}]
           (:platform-view/splits (lower/lower-frame translated config))))
    (is (= [{:foreign/id ::pv :rect [8.0 24.0 40.0 24.0]}]
           (:platform-view/splits (lower/lower-frame clipped config))))
    ;; Scaled placement stays axis-aligned; the split rect is the scaled,
    ;; viewport-clipped screen bounds.
    (is (= [{:foreign/id ::pv :rect [16.0 23.0 48.0 25.0]}]
           (:platform-view/splits (lower/lower-frame scaled v6))))))


(deftest platform-view-unsupported-placements-reject-explicitly
  (let [v6 (assoc config :postgraphics/version 6)
        rotated [{:op/kind :transform/push :rotate 0.5}
                 pv-region {:op/kind :transform/pop} pv-overlay]
        rotated-clip [{:op/kind :transform/push :rotate 0.5}
                      {:op/kind :clip/push-rect :rect [0 0 64 64]}
                      {:op/kind :transform/pop}
                      pv-region pv-overlay {:op/kind :clip/pop}]
        reason (fn [frame opts]
                 (when-let [data (rejection-data #(lower/lower-frame frame opts))]
                   (select-keys data [:dao.postgraphics/reason :foreign/id])))]
    (is (= {:dao.postgraphics/reason :foreign-surface/unsupported :foreign/id ::pv}
           (reason [pv-world-3d] config)))
    (is (= {:dao.postgraphics/reason :foreign-surface/unsupported :foreign/id ::pv}
           (reason rotated config)))
    (is (= {:dao.postgraphics/reason :foreign-surface/unsupported :foreign/id ::pv}
           (reason rotated-clip v6)))
    ;; Axis-aligned scale stays realizable; only rotated/sheared ancestry refuses.
    (is (nil? (reason [{:op/kind :transform/push :scale [2 1]}
                       pv-region {:op/kind :transform/pop} pv-overlay] v6)))))


(deftest platform-view-unsupported-is-explicit-in-signals
  (let [rig (rig {})
        _ (terminal/put-frame! (:frames rig) [pv-world-3d])
        rejected (cycle-rig rig)]
    (is (= {:message/kind :dao.terminal/rejection :reason :foreign-surface/unsupported
            :foreign/id ::pv}
           (select-keys (last (values (:signals rejected)))
                        [:message/kind :reason :foreign/id])))
    (is (empty? (filter #(= :wgpu/submit-frame (:effect %)) (values (:effects rejected)))))))


(deftest platform-view-preserves-clear-multiple-splits-and-offscreen-guards
  (let [v6 (assoc config :postgraphics/version 6)
        pv2 (assoc-in pv-region [:op/meta :foreign/id] ::pv-2)
        cleared (lower/lower-frame
                  [{:op/kind :frame/clear :color [0.2 0.3 0.4 1.0]}
                   pv-region pv-overlay]
                  config)
        no-under (lower/lower-frame [pv-region pv-overlay] config)
        multi (lower/lower-frame [rect pv-region pv-overlay pv2 pv-overlay] config)
        offscreen-only (lower/lower-frame
                         [rect pv-region
                          {:op/kind :target/push :target/id :off :target/width 16 :target/height 16}
                          rect
                          {:op/kind :target/pop}]
                         config)
        in-offscreen [{:op/kind :target/push :target/id :off :target/width 16 :target/height 16}
                      pv-region rect {:op/kind :target/pop}]
        rot-180 [{:op/kind :transform/push :rotate 3.141592653589793}
                 pv-region {:op/kind :transform/pop} pv-overlay]
        neg-scale [{:op/kind :transform/push :scale [-1 1]}
                   pv-region {:op/kind :transform/pop} pv-overlay]
        reason (fn [frame opts]
                 (when-let [data (rejection-data #(lower/lower-frame frame opts))]
                   (select-keys data [:dao.postgraphics/reason :foreign/id])))
        rig (rig {})
        _ (terminal/put-frame! (:frames rig) [rect pv-region pv-overlay])
        submitted (cycle-rig rig)
        submit-ef (last (filter #(= :wgpu/submit-frame (:effect %))
                                (values (:effects submitted))))]
    (is (= [:under-layer :over-layer] (mapv :layer (:passes cleared))))
    (is (= [[0.2 0.3 0.4 1.0] [0 0 0 0]]
           (mapv #(get-in % [:color :clear-value]) (:passes cleared))))
    (is (= [:under-layer :over-layer] (mapv :layer (:passes no-under))))
    (is (= [:under-layer :over-layer] (mapv :layer (:passes multi))))
    (is (= 2 (count (:platform-view/splits multi))))
    (is (= 2 (count (get-in multi [:passes 1 :draws]))))
    (is (= [] (:platform-view/splits offscreen-only)))
    (is (= {:dao.postgraphics/reason :foreign-surface/unsupported :foreign/id ::pv}
           (reason in-offscreen config)))
    (is (= {:dao.postgraphics/reason :foreign-surface/unsupported :foreign/id ::pv}
           (reason rot-180 v6)))
    (is (= {:dao.postgraphics/reason :foreign-surface/unsupported :foreign/id ::pv}
           (reason neg-scale v6)))
    (is (= [{:foreign/id ::pv :rect [8.0 23.0 40.0 25.0]}]
           (:platform-view/splits submit-ef)))))


;; ---------------------------------------------------------------------------
;; v8-1 block-compressed textures & residency accounting
;; ---------------------------------------------------------------------------

(defn pow2
  [e]
  (loop [i e n 1]
    (if (pos? i) (recur (dec i) (* 2 n)) n)))


(defn chain-total
  [fmt width height]
  (reduce + (map #(b/compressed-mip-byte-length fmt width height %)
                 (range (b/expected-mip-count width height)))))


(defn rgba8-chain-total
  [width height]
  (reduce + (map (fn [i] (* 4 (max 1 (quot width (pow2 i))) (max 1 (quot height (pow2 i)))))
                 (range (b/expected-mip-count width height)))))


(defn mip-chain
  "Frozen one-filled mip bytevectors of the exact v8-1 lengths for fmt at
   width×height."
  [fmt width height]
  (mapv (fn [i] (b/frozen (vec (repeat (b/compressed-mip-byte-length fmt width height i) 1))))
        (range (b/expected-mip-count width height))))


(defn compressed-image
  ([fmt width height] (compressed-image fmt width height {}))
  ([fmt width height overrides]
   (merge {:format fmt :width width :height height :mips (mip-chain fmt width height)} overrides)))


(defn image-frame
  [source]
  [{:op/kind :draw/image :image/source source :rect [0 0 32 32]}])


(defn wire-code
  [e]
  (:code (ex-data e)))


(deftest compressed-format-table-and-descriptors
  (let [table {10 [:bc7-rgba-unorm 4 4 16 :texture-compression-bc]
               11 [:bc7-rgba-srgb 4 4 16 :texture-compression-bc]
               12 [:bc5-rg-unorm 4 4 16 :texture-compression-bc]
               13 [:bc4-r-unorm 4 4 8 :texture-compression-bc]
               14 [:astc-4x4-unorm 4 4 16 :texture-compression-astc]
               15 [:astc-4x4-srgb 4 4 16 :texture-compression-astc]
               16 [:astc-6x6-unorm 6 6 16 :texture-compression-astc]
               17 [:astc-6x6-srgb 6 6 16 :texture-compression-astc]
               18 [:etc2-rgba8-unorm 4 4 16 :texture-compression-etc2]
               19 [:etc2-rgba8-srgb 4 4 16 :texture-compression-etc2]}]
    (doseq [[code [fmt block-w block-h bytes-per-block feature]] table]
      (is (= {:code code :block-w block-w :block-h block-h
              :bytes-per-block bytes-per-block :feature feature}
             (get b/compressed-texture-formats fmt)))
      (is (= fmt (:format (get b/format-code->compressed code))))
      (is (= feature (:feature (b/compressed-format code))))
      (is (= {:version 1 :width 64 :height 48 :format code :usage 4 :mip-count 3 :sample-count 1}
             (b/decode-descriptor :texture
                                  (b/encode-descriptor :texture
                                                       {:width 64 :height 48 :format code :usage 4 :mip-count 3})))))
    (doseq [code [0 6 9 20 65535]]
      (is (= -7 (try (b/decode-descriptor :texture (b/encode-descriptor :texture {:format code})) nil
                     (catch #?(:cljd Object :clj Exception :cljs :default) e (wire-code e))))))))


(deftest compressed-mip-byte-length-and-pbr-scene-math
  (is (= 4096 (b/compressed-mip-byte-length :bc7-rgba-unorm 64 64 0)))
  (is (= 1024 (b/compressed-mip-byte-length :bc7-rgba-unorm 64 64 1)))
  (is (= 16 (b/compressed-mip-byte-length :bc7-rgba-unorm 64 64 6)))
  (is (= 2048 (b/compressed-mip-byte-length :bc4-r-unorm 64 64 0)))
  (is (= 1600 (b/compressed-mip-byte-length :astc-6x6-unorm 60 60 0)))
  (is (= 400 (b/compressed-mip-byte-length :astc-6x6-unorm 60 60 1)))
  ;; A 15×15 mip of a 6×6-block format still pads to whole blocks.
  (is (= 144 (b/compressed-mip-byte-length :astc-6x6-unorm 60 60 2)))
  (is (= 16 (b/compressed-mip-byte-length :bc7-rgba-unorm 2 2 0)))
  ;; Wire codes resolve like keywords.
  (is (= 1024 (b/compressed-mip-byte-length 18 32 32 0)))
  (is (= [1 2 2 3 12 9] (mapv b/expected-mip-count [1 2 3 4 2048 256] [1 2 3 4 2048 8])))
  (is (= -7 (try (b/compressed-mip-byte-length :rgba8 64 64 0) nil
                 (catch #?(:cljd Object :clj Exception :cljs :default) e (wire-code e)))))
  (is (= -7 (try (b/compressed-mip-byte-length :bc7-rgba-unorm 64 64 64) nil
                 (catch #?(:cljd Object :clj Exception :cljs :default) e (wire-code e)))))
  (is (= -7 (try (b/compressed-mip-byte-length :bc7-rgba-unorm 0 64 0) nil
                 (catch #?(:cljd Object :clj Exception :cljs :default) e (wire-code e)))))
  (is (= 1 (b/features->compression-bits [:texture-compression-bc :texture-compression-bc])))
  (is (= #{:texture-compression-bc}
         (b/capabilities-compression-features {:compression/features [:texture-compression-bc]})))
  ;; v8-1 gate: ten 2048² five-map PBR materials on the desktop BC profile.
  (let [maps [:bc7-rgba-unorm :bc7-rgba-srgb :bc5-rg-unorm :bc4-r-unorm :bc4-r-unorm]
        per-material (reduce + (map #(chain-total % 2048 2048) maps))
        material-rgba8 (* 5 (rgba8-chain-total 2048 2048))]
    (is (= 5592432 (chain-total :bc7-rgba-unorm 2048 2048)))
    (is (= 2796216 (chain-total :bc4-r-unorm 2048 2048)))
    (is (= 223697280 (* 10 per-material)))
    (is (<= (* 10 per-material) (* 260 1024 1024)))
    (is (< (* 1024 1024 1024) (* 10 material-rgba8)))
    (is (<= (* 4 (* 10 per-material)) (* 10 material-rgba8)))))


(deftest compressed-capability-gating
  (let [astc-host (renderer/handle-event
                    (renderer/initial-state config)
                    (mock/ready (mock/initial-state {:compression/features #{:texture-compression-astc}})))
        bc-host (ready-state)]
    (is (= #{:texture-compression-bc} (get-in bc-host [:capabilities :compression/features])))
    (is (= [1 0] (get-in bc-host [:capabilities :enabled-features])))
    (is (= #{:texture-compression-astc} (get-in astc-host [:capabilities :compression/features])))
    (is (= [2 0] (get-in astc-host [:capabilities :enabled-features])))
    ;; BC7 on an ASTC-only host and ASTC on a BC-only host refuse with -8 —
    ;; never a silent RGBA8 decode.
    (doseq [[host image] [[astc-host (compressed-image :bc7-rgba-unorm 64 64)]
                          [bc-host (compressed-image :astc-4x4-unorm 64 64)]]]
      (let [data (rejection-data #(encode host (image-frame image)))]
        (is (some? data))
        (is (= {:dao.postgraphics/reason :wgpu/unsupported :code -8 :event :wgpu/unsupported}
               (select-keys data [:dao.postgraphics/reason :code :event])))))
    ;; Matching format uploads the compressed code untouched.
    (let [[_ fx] (encode astc-host (image-frame (compressed-image :astc-4x4-unorm 64 64)))]
      (is (= 14 (:format (b/decode-descriptor :texture
                                              (:desc-bytes (first (filter #(= :wgpu/create-texture (:effect %)) fx))))))
          "ASTC image must stay ASTC on an ASTC host"))
    ;; Capabilities carrying only enabled-features bits derive the feature set.
    (let [bits-host (assoc (ready-state) :capabilities {:enabled-features [2 0]})]
      (is (= #{:texture-compression-astc} (b/capabilities-compression-features (:capabilities bits-host))))
      (is (= :wgpu/unsupported
             (:dao.postgraphics/reason
               (rejection-data #(encode bits-host (image-frame (compressed-image :bc7-rgba-unorm 64 64)))))))
      (is (seq (filter #(= :wgpu/write-texture (:effect %))
                       (second (encode bits-host (image-frame (compressed-image :astc-6x6-unorm 60 60))))))))
    ;; The mock device itself refuses -8 without the feature.
    (let [[_ events] (mock/handle-effect
                       (mock/initial-state {:compression/features #{:texture-compression-astc}})
                       {:effect :wgpu/create-texture :req/id 1 :device-epoch 1 :res/id 1
                        :desc-bytes (b/encode-descriptor :texture
                                                         {:width 64 :height 64 :format 10 :usage 4 :mip-count 1})})]
      (is (= :wgpu/unsupported (:event (first events))))
      (is (= -8 (:code (first events)))))))


(deftest compressed-block-alignment-and-mip-poisoning
  ;; Renderer: misaligned or non-positive base dimensions reject.
  (doseq [image [{:format :bc7-rgba-unorm :width 10 :height 10 :mips (mip-chain :bc7-rgba-unorm 12 12)}
                 {:format :astc-6x6-unorm :width 10 :height 10 :mips (mip-chain :astc-6x6-unorm 12 12)}
                 {:format :bc4-r-unorm :width 0 :height 64 :mips []}
                 {:format :bc5-rg-unorm :width 64.5 :height 64 :mips []}
                 {:format :bc7-rgba-unorm :width 66 :height 64 :mips (mip-chain :bc7-rgba-unorm 64 64)}]]
    (is (= :validation-failure
           (:dao.postgraphics/reason (rejection-data #(encode (ready-state) (image-frame image)))))))
  ;; Renderer: truncated mip bytes reject before any effect is minted.
  (is (= :validation-failure
         (:dao.postgraphics/reason
           (rejection-data #(encode (ready-state)
                                    (image-frame {:format :etc2-rgba8-unorm :width 32 :height 32
                                                  :mips [(b/frozen (vec (repeat 1023 0)))]}))))))
  ;; Mock: block-misaligned create rejects with -7.
  (let [[_ events] (mock/handle-effect (mock/initial-state)
                                       {:effect :wgpu/create-texture :req/id 1 :device-epoch 1 :res/id 1
                                        :desc-bytes (b/encode-descriptor :texture
                                                                         {:width 10 :height 10 :format 10 :usage 4 :mip-count 1})})]
    (is (= :wgpu/error (:event (first events))))
    (is (= -7 (:code (first events)))))
  ;; Mock: truncated mip bytes and out-of-range mip indices reject with -7 and
  ;; poison the texture resource.
  (let [create {:effect :wgpu/create-texture :req/id 1 :device-epoch 1 :res/id 7
                :desc-bytes (b/encode-descriptor :texture
                                                 {:width 64 :height 64 :format 10 :usage 4 :mip-count 7})}
        [created ok] (mock/handle-effect (mock/initial-state) create)
        [created2 _] (mock/handle-effect created (assoc create :req/id 5 :res/id 8))
        [_ ranged] (mock/handle-effect created2 {:effect :wgpu/write-texture :req/id 6 :device-epoch 1 :res/id 8
                                                 :mip 7 :data-bytes (b/frozen (vec (repeat 16 0)))})
        [poisoned failed] (mock/handle-effect created {:effect :wgpu/write-texture :req/id 2 :device-epoch 1 :res/id 7
                                                       :mip 0 :data-bytes (b/frozen (vec (repeat 4095 0)))})
        [_ rejected] (mock/handle-effect poisoned {:effect :wgpu/write-texture :req/id 3 :device-epoch 1 :res/id 7
                                                   :mip 1 :data-bytes (b/frozen (vec (repeat 1024 0)))})]
    (is (= :wgpu/ok (:event (first ok))))
    (is (= -7 (:code (first ranged))))
    (is (= -7 (:code (first failed))))
    (is (true? (get-in poisoned [:resources 7 :poisoned?])))
    (is (= -2 (:code (first rejected))))))


(deftest compressed-mip-chain-upload-and-caching
  (let [image (compressed-image :bc7-rgba-unorm 64 64 {:texture/mipmap true :cache-key :mat/base})
        [s effects] (encode (ready-state) (image-frame image))
        creates (filterv #(= :wgpu/create-texture (:effect %)) effects)
        views (filterv #(= :wgpu/create-texture-view (:effect %)) effects)
        writes (filterv #(= :wgpu/write-texture (:effect %)) effects)]
    (is (= {:version 1 :width 64 :height 64 :format 10 :usage 4 :mip-count 7 :sample-count 1}
           (b/decode-descriptor :texture (:desc-bytes (first creates)))))
    (is (= {:version 1 :base-mip 0 :mip-count 7 :aspect 0 :dimension 0}
           (b/decode-descriptor :view (:desc-bytes (first views)))))
    (is (= (range 7) (mapv :mip writes)))
    (is (= [4096 1024 256 64 16 16 16] (mapv #(bytes/length (:data-bytes %)) writes)))
    (is (= {:gpu-texture-bytes 5488 :cpu-recovery-bytes 5488} (:residency s)))
    (is (= 5488 (get-in s [:static-textures :mat/base :residency-bytes])))
    ;; Cached re-encode: no texture effects, no double accounting.
    (let [[s2 effects2] (encode s (image-frame image))]
      (is (empty? (filterv #(#{:wgpu/create-texture :wgpu/write-texture} (:effect %)) effects2)))
      (is (= (:residency s) (:residency s2))))
    ;; Incomplete chain under :texture/mipmap rejects.
    (is (= :validation-failure
           (:dao.postgraphics/reason
             (rejection-data #(encode (ready-state)
                                      (image-frame {:format :bc7-rgba-unorm :width 64 :height 64 :texture/mipmap true
                                                    :mips (subvec (mip-chain :bc7-rgba-unorm 64 64) 0 3)}))))))
    (is (= :validation-failure
           (:dao.postgraphics/reason
             (rejection-data #(encode (ready-state)
                                      (image-frame {:format :etc2-rgba8-unorm :width 32 :height 32 :texture/mipmap true
                                                    :bytes (b/frozen (vec (repeat 1024 2)))}))))))
    ;; Partial chain without the flag uploads exactly those levels.
    (let [[_ fx] (encode (ready-state) (image-frame {:format :bc7-rgba-unorm :width 64 :height 64 :cache-key :mat/partial
                                                     :mips (subvec (mip-chain :bc7-rgba-unorm 64 64) 0 3)}))
          w (filterv #(= :wgpu/write-texture (:effect %)) fx)]
      (is (= [0 1 2] (mapv :mip w)))
      (is (= 3 (:mip-count (b/decode-descriptor :texture
                                                (:desc-bytes (first (filterv #(= :wgpu/create-texture (:effect %)) fx))))))))
    ;; Single-mip :bytes form on an ETC2-capable host.
    (let [etc2-host (renderer/handle-event (renderer/initial-state config)
                                           (mock/ready (mock/initial-state
                                                         {:compression/features #{:texture-compression-etc2}})))
          [s3 fx] (encode etc2-host (image-frame {:format :etc2-rgba8-unorm :width 32 :height 32 :cache-key :mat/single
                                                  :bytes (b/frozen (vec (repeat 1024 2)))}))
          w (filterv #(= :wgpu/write-texture (:effect %)) fx)]
      (is (= [0] (mapv :mip w)))
      (is (= 1024 (bytes/length (:data-bytes (first w)))))
      (is (= {:gpu-texture-bytes 1024 :cpu-recovery-bytes 1024} (:residency s3))))))


(deftest residency-accounting-budgets-and-lifecycle
  (let [total 2744 ; bc4 64×64 full chain: 2048+512+128+32+8+8+8
        image (compressed-image :bc4-r-unorm 64 64 {:cache-key :mat/rough})]
    ;; Exact fit passes the caps; one byte under either cap rejects.
    (let [[s fx] (encode (assoc-in (ready-state) [:config :gpu-texture-budget-bytes] total)
                         (image-frame image))]
      (is (= {:gpu-texture-bytes total :cpu-recovery-bytes total} (:residency s)))
      (is (= 7 (count (filter #(= :wgpu/write-texture (:effect %)) fx)))))
    (doseq [cap [:gpu-texture-budget-bytes :cpu-recovery-budget-bytes]]
      (let [data (rejection-data #(encode (assoc-in (ready-state) [:config cap] (dec total))
                                          (image-frame image)))]
        (is (= :wgpu/resource-budget-exceeded (:dao.postgraphics/reason data)))
        (is (= -7 (:code data)))))
    ;; destroy-resource decrements both ledgers.
    (let [[s fx] (encode (ready-state) (image-frame image))
          tex-id (:res/id (first (filter #(= :wgpu/create-texture (:effect %)) fx)))
          destroyed (renderer/destroy-resource s tex-id)]
      (is (= {:gpu-texture-bytes 0 :cpu-recovery-bytes 0} (:residency destroyed)))
      (is (= [:wgpu/destroy-resource] (mapv :effect (:outbound-pending destroyed)))))
    ;; Destroying only the view releases the retained CPU copy; the GPU
    ;; texture itself stays resident until its own destroy.
    (let [[s fx] (encode (ready-state) (image-frame image))
          view-id (:res/id (first (filter #(= :wgpu/create-texture-view (:effect %)) fx)))
          view-destroyed (renderer/destroy-resource s view-id)]
      (is (= {:gpu-texture-bytes total :cpu-recovery-bytes 0} (:residency view-destroyed))))
    ;; Device loss zeroes GPU residency, keeps CPU recovery, and re-upload
    ;; restores GPU without double-counting the retained CPU bytes.
    (let [[s _] (encode (ready-state) (image-frame image))
          lost (renderer/handle-event s {:event :wgpu/device-lost :device-epoch 1})
          recovered (renderer/handle-event lost (mock/ready (mock/initial-state {:device-epoch 2})))
          [s2 _] (encode recovered (image-frame image))]
      (is (= {:gpu-texture-bytes 0 :cpu-recovery-bytes total} (:residency lost)))
      (is (= {:gpu-texture-bytes total :cpu-recovery-bytes total} (:residency s2))))
    ;; RGBA8 uploads count toward residency too (placeholder is 1×1×4).
    (let [[s _] (encode (ready-state) [{:op/kind :draw/image :image/source :image/placeholder
                                        :rect [0 0 8 8]}])]
      (is (= {:gpu-texture-bytes 4 :cpu-recovery-bytes 4} (:residency s))))
    ;; End-to-end through the mock device.
    (let [rig (rig {})
          _ (terminal/put-frame! (:frames rig) (image-frame image))
          rendered (cycle-rig rig)]
      (is (some #(= :wgpu/frame-presented (:event %)) (values (:events rendered))))
      (is (= {:gpu-texture-bytes total :cpu-recovery-bytes total} (get-in rendered [:r :residency])))
      (is (= 7 (count (filter #(= :wgpu/write-texture (:kind %)) (get-in rendered [:h :records]))))))
    ;; Budget refusal at frame time emits no submit and no texture residency.
    (let [rig (rig {})
          _ (terminal/put-frame! (:frames rig) (image-frame image))
          rejected (cycle-rig (assoc-in rig [:r :config :gpu-texture-budget-bytes] 100))]
      (is (= [:wgpu/resource-budget-exceeded]
             (mapv :reason (filter #(= :dao.terminal/rejection (:message/kind %))
                                   (values (:signals rejected))))))
      (is (empty? (filter #(= :wgpu/submit-frame (:effect %)) (values (:effects rejected)))))
      (is (= 0 (:gpu-texture-bytes (:residency (:r rejected))))))))


(deftest ten-material-pbr-residency-accounting
  ;; The v8-1 acceptance scene at toy scale: ten materials × five BC maps,
  ;; accounted from real uploaded bytes, ≥4× under the RGBA8 equivalent.
  (let [maps [:bc7-rgba-unorm :bc7-rgba-srgb :bc5-rg-unorm :bc4-r-unorm :bc4-r-unorm]
        frame (vec (mapcat (fn [material]
                             (map-indexed (fn [slot fmt]
                                            {:op/kind :draw/image
                                             :image/source (compressed-image fmt 64 64
                                                                             {:cache-key [:material material :map slot]})
                                             :rect [(* slot 4) (* material 2) 4 4]})
                                          maps))
                           (range 10)))
        expected-compressed (* 10 (+ (* 2 (chain-total :bc7-rgba-unorm 64 64))
                                     (chain-total :bc5-rg-unorm 64 64)
                                     (* 2 (chain-total :bc4-r-unorm 64 64))))
        expected-rgba8 (* 10 5 (rgba8-chain-total 64 64))
        [s fx] (encode (ready-state) frame)]
    (is (= 50 (count (filter #(= :wgpu/create-texture (:effect %)) fx))))
    (is (= 219520 expected-compressed))
    (is (= {:gpu-texture-bytes expected-compressed :cpu-recovery-bytes expected-compressed}
           (:residency s)))
    (is (< (* 4 expected-compressed) expected-rgba8))))


(deftest compressed-texture-edge-cases-and-async-failure-cleanup
  ;; Excessive mip-count on create-texture is rejected with -7 in mock_wgpu.
  (let [m (mock/initial-state)
        [_ over-mip-ev] (mock/handle-effect
                          m {:effect :wgpu/create-texture :req/id 1 :device-epoch 1 :res/id 5
                             :desc-bytes (b/encode-descriptor :texture
                                                              {:width 64 :height 64 :format 10 :usage 4 :mip-count 99})})]
    (is (= -7 (:code (first over-mip-ev)))))
  ;; Creating a view on a poisoned compressed texture fails with -2.
  (let [m (mock/initial-state)
        [m _] (mock/handle-effect
                m {:effect :wgpu/create-texture :req/id 1 :device-epoch 1 :res/id 7
                   :desc-bytes (b/encode-descriptor :texture
                                                    {:width 8 :height 8 :format 10 :usage 4 :mip-count 1})})
        [m _] (mock/handle-effect
                m {:effect :wgpu/write-texture :req/id 2 :device-epoch 1 :res/id 7 :mip 0
                   :data-bytes (b/frozen [1 2 3])})
        [_ view-ev] (mock/handle-effect
                      m {:effect :wgpu/create-texture-view :req/id 3 :device-epoch 1 :res/id 8 :texture-id 7
                         :desc-bytes (b/encode-descriptor :view {})})]
    (is (= -2 (:code (first view-ev)))))
  ;; ETC2 on BC/ASTC host and nil capabilities both reject with -8 / :wgpu/unsupported;
  ;; invalid :mips alongside :bytes and unknown :format alongside :rgba reject cleanly.
  (let [bc-astc (renderer/handle-event (renderer/initial-state config)
                                       (mock/ready (mock/initial-state
                                                     {:compression/features #{:texture-compression-bc :texture-compression-astc}})))
        no-caps (assoc (ready-state) :capabilities nil)
        etc2-img (compressed-image :etc2-rgba8-unorm 32 32 {:cache-key :mat/etc2})]
    (is (= -8 (:code (rejection-data #(encode bc-astc (image-frame etc2-img))))))
    (is (= -8 (:code (rejection-data #(encode no-caps (image-frame (compressed-image :bc7-rgba-unorm 32 32)))))))
    (is (= :validation-failure
           (:dao.postgraphics/reason
             (rejection-data #(encode (ready-state)
                                      (image-frame {:format :bc7-rgba-unorm :width 8 :height 8
                                                    :mips :invalid :bytes (b/frozen (vec (repeat 64 1)))}))))))
    (is (= :validation-failure
           (:dao.postgraphics/reason
             (rejection-data #(encode (ready-state)
                                      (image-frame {:format :unknown-fmt :width 2 :height 2
                                                    :rgba (b/frozen (vec (repeat 16 1)))})))))))
  ;; Multi-texture frame budget refusal (Draw 1 fits, Draw 2 exceeds) emits no effects and zero residency change.
  (let [img1 (compressed-image :bc4-r-unorm 64 64 {:cache-key :mat/b1})
        img2 (compressed-image :bc4-r-unorm 64 64 {:cache-key :mat/b2})
        one-size 2744
        rig (rig {})
        _ (terminal/put-frame! (:frames rig)
                               [{:op/kind :draw/image :image/source img1 :rect [0 0 8 8]}
                                {:op/kind :draw/image :image/source img2 :rect [8 0 8 8]}])
        rejected (cycle-rig (assoc-in rig [:r :config :gpu-texture-budget-bytes] one-size))]
    (is (= [:wgpu/resource-budget-exceeded]
           (mapv :reason (filter #(= :dao.terminal/rejection (:message/kind %))
                                 (values (:signals rejected))))))
    (is (= 0 (get-in rejected [:r :residency :gpu-texture-bytes])))
    (is (empty? (filter #(= :wgpu/create-texture (:effect %)) (values (:effects rejected))))))
  ;; Async :wgpu/create-texture failure (-7 or -8) releases :gpu-texture-bytes back to 0.
  (doseq [code [-7 -8]]
    (let [img (compressed-image :bc4-r-unorm 64 64 {:cache-key (keyword (str "mat/fail-" code))})
          rig (rig {:fail {:wgpu/create-texture code}})
          _ (terminal/put-frame! (:frames rig) (image-frame img))
          failed (cycle-rig rig)]
      (is (= 0 (get-in failed [:r :residency :gpu-texture-bytes])))
      (is (= 0 (get-in failed [:r :residency :cpu-recovery-bytes])))
      (is (empty? (get-in failed [:r :texture-bytes]))))))


;; ---------------------------------------------------------------------------
;; v8-2 4x MSAA attachments + hardware resolve
;; ---------------------------------------------------------------------------

(def msaa-resolve-id :msaa/hdr)


(def msaa-init-frame
  "One persistent write to initialize the resolve target at revision 1."
  [{:op/kind :target/push :target/id msaa-resolve-id :target/persistent? true
    :target/load :clear :target/next-revision 1}
   rect
   {:op/kind :target/pop}])


(def msaa-frame
  "Frame-local 4x MSAA target resolving into the persistent single-sample
   target on pop; the default-pass draw then samples the resolved content."
  [{:op/kind :target/push :target/id :scene-msaa :target/width 32 :target/height 24
    :target/format :rgba8 :target/sample-count 4 :target/resolve-to msaa-resolve-id}
   rect
   {:op/kind :target/pop}
   {:op/kind :draw/image :image/source msaa-resolve-id :rect [0 0 32 24]
    :target/expected-revision 1}])


(defn msaa-local-frame
  "MSAA frame with a frame-local resolve target (encode-level fixture)."
  ([]
   (msaa-local-frame :rgba8 :rgba8))
  ([hdr-format msaa-format]
   [{:op/kind :target/push :target/id :hdr :target/width 32 :target/height 24
     :target/format hdr-format}
    {:op/kind :target/pop}
    {:op/kind :target/push :target/id :scene-msaa :target/width 32 :target/height 24
     :target/format msaa-format :target/sample-count 4 :target/resolve-to :hdr}
    rect
    {:op/kind :target/pop}]))


(defn msaa-create
  [m id effect desc]
  (first (mock/handle-effect m (assoc desc :effect effect :req/id id :device-epoch 1 :res/id id))))


(deftest msaa-hardware-resolve-round-trip
  (let [rig (update (rig {}) :r #(renderer/handle-effect %
                                                         {:effect :wgpu/create-persistent-target
                                                          :device-epoch (:device-epoch %)
                                                          :target/id msaa-resolve-id
                                                          :width 32 :height 24}))
        setup (cycle-rig rig)
        resolve-color-id (get-in setup [:r :persistent-targets msaa-resolve-id :allocation :color-id])
        ;; the persistent resolve target allocates single-sample textures
        setup-descs (mapv #(b/decode-descriptor :texture (:desc-bytes %))
                          (filter #(= :wgpu/create-texture (:effect %)) (values (:effects setup))))
        _ (terminal/put-frame! (:frames setup) msaa-init-frame)
        written (cycle-rig setup)
        _ (terminal/put-frame! (:frames written) msaa-frame)
        rendered (cycle-rig written)
        effects (values (:effects rendered))
        records (submit-records rendered)
        begins (filterv #(= :begin-pass-msaa (:op %)) records)
        tex-descs (mapv #(b/decode-descriptor :texture (:desc-bytes %))
                        (filter #(= :wgpu/create-texture (:effect %)) effects))
        cfgs (mapv #(b/decode-cfg (:cfg-bytes %))
                   (filter #(= :wgpu/create-pipeline (:effect %)) effects))]
    (is (= {1 2} (frequencies (mapv :sample-count setup-descs))))
    (is (some #(= :wgpu/frame-presented (:event %)) (values (:events rendered))))
    (is (not-any? #(contains? #{:wgpu/error :wgpu/unsupported} (:event %)) (values (:events rendered))))
    ;; 4x color + 4x depth attachments for the MSAA target; resolve stays 1x
    (is (= {1 2, 4 2} (frequencies (mapv :sample-count tex-descs))))
    (is (= [[4 1] [4 5]] (mapv (juxt :sample-count :format)
                               (filter #(= 4 (:sample-count %)) tex-descs))))
    ;; pipelines are cached per sample-count
    (is (= {1 2, 4 1} (frequencies (mapv :sample-count cfgs))))
    (is (= 1 (count begins)))
    (is (= resolve-color-id (:resolve-id (first begins))))
    (is (not= (:color-id (first begins)) (:resolve-id (first begins))))
    ;; downstream sampling reads the resolve target
    (is (= [resolve-color-id] (mapv :view-id (filter #(= :texture (:op %)) records))))
    (is (= 1 (get-in rendered [:r :persistent-targets msaa-resolve-id :revision])))))


(deftest msaa-pipeline-attachment-mismatch-rejects-with-minus-seven
  ;; Renderer-encoded stream with the 4x pipeline cfg doctored down to 1x: the
  ;; device refuses the mismatch with -7 and presents nothing.
  (let [[_ effects] (encode (ready-state) (msaa-local-frame))
        doctored (mapv (fn [e]
                         (if (and (= :wgpu/create-pipeline (:effect e))
                                  (= 4 (:sample-count (b/decode-cfg (:cfg-bytes e)))))
                           (assoc e :cfg-bytes (b/encode-cfg
                                                 (assoc (b/decode-cfg (:cfg-bytes e)) :sample-count 1)))
                           e))
                       effects)
        [_ outcomes] (reduce (fn [[s out] e]
                               (let [[s ev] (mock/handle-effect s e)]
                                 [s (into out ev)]))
                             [(mock/initial-state) []] doctored)]
    (is (= [-7] (mapv :code (filter #(= :wgpu/error (:event %)) outcomes))))
    (is (not-any? #(= :wgpu/frame-presented (:event %)) outcomes))))


(deftest msaa-mock-validates-pipeline-and-resolve-attachments
  (let [begin (fn [color resolve]
                {:op :begin-pass-msaa :color-id color :depth-id -1 :resolve-id resolve
                 :color-load 1 :depth-load 1 :color-store 0 :depth-store 0
                 :clear-r 0.0 :clear-g 0.0 :clear-b 0.0 :clear-a 1.0 :clear-depth 1.0})
        m0 (mock/initial-state)
        m0 (msaa-create m0 1 :wgpu/create-texture
                        {:desc-bytes (b/encode-descriptor :texture
                                                          {:width 32 :height 24 :format 1 :usage 6 :sample-count 4})})
        m0 (msaa-create m0 2 :wgpu/create-texture-view {:texture-id 1 :desc-bytes (b/encode-descriptor :view {})})
        m0 (msaa-create m0 3 :wgpu/create-texture
                        {:desc-bytes (b/encode-descriptor :texture
                                                          {:width 32 :height 24 :format 1 :usage 6 :sample-count 1})})
        m0 (msaa-create m0 4 :wgpu/create-texture-view {:texture-id 3 :desc-bytes (b/encode-descriptor :view {})})
        m0 (msaa-create m0 5 :wgpu/create-texture
                        {:desc-bytes (b/encode-descriptor :texture
                                                          {:width 32 :height 24 :format 3 :usage 6 :sample-count 1})})
        m0 (msaa-create m0 6 :wgpu/create-texture-view {:texture-id 5 :desc-bytes (b/encode-descriptor :view {})})
        m0 (msaa-create m0 7 :wgpu/create-texture
                        {:desc-bytes (b/encode-descriptor :texture
                                                          {:width 32 :height 24 :format 1 :usage 6 :sample-count 4})})
        m0 (msaa-create m0 8 :wgpu/create-texture-view {:texture-id 7 :desc-bytes (b/encode-descriptor :view {})})
        m0 (msaa-create m0 9 :wgpu/create-pipeline
                        {:cfg-bytes (b/encode-cfg {:kind 0 :color-format 1 :depth-attachment 0 :sample-count 4})})
        m0 (msaa-create m0 10 :wgpu/create-pipeline
                        {:cfg-bytes (b/encode-cfg {:kind 0 :color-format 1 :depth-attachment 0 :sample-count 1})})
        submit (fn [records]
                 (second (mock/handle-effect
                           m0 {:effect :wgpu/submit-frame :req/id 90 :device-epoch 1
                               :cmd-bytes (b/encode-commands config 90 records)})))]
    ;; matching pipeline + single-sample matching resolve presents
    (is (some #(= :wgpu/frame-presented (:event %))
              (submit [(begin 2 4) {:op :pipeline :pipeline-id 9} {:op :end-pass}])))
    (doseq [[records label] [[[(begin 2 4) {:op :pipeline :pipeline-id 10} {:op :end-pass}]
                              "pipeline sample-count mismatch"]
                             [[(begin 2 6) {:op :pipeline :pipeline-id 9} {:op :end-pass}]
                              "resolve format mismatch"]
                             [[(begin 2 8) {:op :pipeline :pipeline-id 9} {:op :end-pass}]
                              "multisampled resolve target"]]]
      (let [events (submit records)
            errors (filter #(= :wgpu/error (:event %)) events)]
        (is (= [-7] (mapv :code errors)) label)
        (is (not-any? #(= :wgpu/frame-presented (:event %)) events) label)))))


(deftest msaa-unsupported-format-rejects-with-minus-eight
  ;; rgba32f (wire 4) is outside the default 4x-advertising format set
  (let [data (rejection-data #(encode (ready-state) (msaa-local-frame :rgba32f :rgba32f)))]
    (is (= {:dao.postgraphics/reason :wgpu/unsupported :code -8 :event :wgpu/unsupported}
           (select-keys data [:dao.postgraphics/reason :code :event]))))
  ;; a host advertising 4x only for rgba8 refuses rgba16f
  (let [host (renderer/handle-event (renderer/initial-state config)
                                    (mock/ready (mock/initial-state {:msaa-4x-formats #{1}})))]
    (is (= -8 (:code (rejection-data #(encode host (msaa-local-frame :rgba16f :rgba16f)))))))
  ;; the mock device itself refuses -8 without the format
  (let [[_ events] (mock/handle-effect
                     (mock/initial-state)
                     {:effect :wgpu/create-texture :req/id 1 :device-epoch 1 :res/id 1
                      :desc-bytes (b/encode-descriptor :texture
                                                       {:width 32 :height 24 :format 4 :usage 6 :sample-count 4})})]
    (is (= :wgpu/unsupported (:event (first events))))
    (is (= -8 (:code (first events)))))
  ;; end-to-end: the frame rejects with :wgpu/unsupported and zero submits
  (let [rig (rig {})
        _ (terminal/put-frame! (:frames rig) (msaa-local-frame :rgba32f :rgba32f))
        rejected (cycle-rig rig)]
    (is (= [:wgpu/unsupported]
           (mapv :reason (filter #(= :dao.terminal/rejection (:message/kind %))
                                 (values (:signals rejected))))))
    (is (empty? (filter #(= :wgpu/submit-frame (:effect %)) (values (:effects rejected)))))))


(deftest msaa-wire-cfg-and-command-domains
  ;; cfg byte 12 keeps the default sixteen-byte form byte-identical
  (is (= "01000000000000000001000000000000" (hex (b/encode-cfg {}))))
  (is (zero? (bytes/get (b/encode-cfg {}) 12)))
  (is (= 4 (bytes/get (b/encode-cfg {:sample-count 4}) 12)))
  (is (= 1 (:sample-count (b/decode-cfg (b/encode-cfg {})))))
  (is (= 4 (:sample-count (b/decode-cfg (b/encode-cfg {:sample-count 4})))))
  (let [cfg (b/encode-cfg {})]
    (bytes/set! cfg 12 2)
    (is (= -7 (try (b/decode-cfg cfg) nil
                   (catch #?(:cljd Object :clj Exception :cljs :default) e (wire-code e))))))
  (is (= -7 (try (b/encode-cfg {:sample-count 3}) nil
                 (catch #?(:cljd Object :clj Exception :cljs :default) e (wire-code e)))))
  (is (= 4 (:sample-count (b/decode-descriptor :texture
                                               (b/encode-descriptor :texture {:sample-count 4})))))
  (is (= -7 (try (b/decode-descriptor :texture (b/encode-descriptor :texture {:sample-count 2})) nil
                 (catch #?(:cljd Object :clj Exception :cljs :default) e (wire-code e)))))
  ;; :begin-pass-msaa round-trips and requires a real resolve attachment
  (let [begin {:op :begin-pass-msaa :color-id 1 :depth-id -1 :resolve-id 2
               :color-load 1 :depth-load 1 :color-store 0 :depth-store 0
               :clear-r 0.0 :clear-g 0.0 :clear-b 0.0 :clear-a 1.0 :clear-depth 1.0}
        decoded (b/decode-commands (b/encode-commands config 9 [begin {:op :end-pass}]))]
    (is (= [:begin-pass-msaa :end-pass] (mapv :op (:records decoded))))
    (is (= 2 (:resolve-id (first (:records decoded))))))
  (is (= -7 (try (b/decode-commands
                   (b/encode-commands config 9
                                      [{:op :begin-pass-msaa :color-id 1 :depth-id -1 :resolve-id -1
                                        :color-load 1 :depth-load 1 :color-store 0 :depth-store 0
                                        :clear-r 0.0 :clear-g 0.0 :clear-b 0.0 :clear-a 1.0
                                        :clear-depth 1.0}
                                       {:op :end-pass}])) nil
                 (catch #?(:cljd Object :clj Exception :cljs :default) e (wire-code e)))))
  ;; the opcode table grew additively; :begin-pass keeps its layout
  (is (= :begin-pass (get-in b/command-layouts [1 0])))
  (is (= :begin-pass-msaa (get-in b/command-layouts [13 0])))
  ;; 4x MSAA descriptor rejects mip-count > 1, compressed formats, and non-render-attachment usage
  (is (= -7 (try (b/decode-descriptor :texture (b/encode-descriptor :texture {:sample-count 4 :mip-count 2})) nil
                 (catch #?(:cljd Object :clj Exception :cljs :default) e (wire-code e)))))
  (is (= -7 (try (b/decode-descriptor :texture (b/encode-descriptor :texture {:sample-count 4 :usage 4})) nil
                 (catch #?(:cljd Object :clj Exception :cljs :default) e (wire-code e)))))
  ;; :begin-pass-msaa rejects non-positive :color-id and unsupported paired depth 4x MSAA
  (is (= -7 (try (b/decode-commands
                   (b/encode-commands config 9
                                      [{:op :begin-pass-msaa :color-id 0 :depth-id -1 :resolve-id 2
                                        :color-load 1 :depth-load 1 :color-store 0 :depth-store 0
                                        :clear-r 0.0 :clear-g 0.0 :clear-b 0.0 :clear-a 1.0
                                        :clear-depth 1.0}
                                       {:op :end-pass}])) nil
                 (catch #?(:cljd Object :clj Exception :cljs :default) e (wire-code e)))))
  (let [no-depth-msaa (rig {:msaa-4x-formats #{1 2 3}})
        _ (terminal/put-frame! (:frames no-depth-msaa) (msaa-local-frame :rgba8 :rgba8))
        rejected (cycle-rig no-depth-msaa)]
    (is (= [:wgpu/unsupported]
           (mapv :reason (filter #(= :dao.terminal/rejection (:message/kind %))
                                 (values (:signals rejected))))))
    (is (empty? (filter #(= :wgpu/submit-frame (:effect %)) (values (:effects rejected))))))
  ;; persistent 4x :depth target creation rejects
  (is (= :validation-failure
         (:dao.postgraphics/reason
           (rejection-data #(renderer/handle-effect (ready-state)
                                                    {:effect :wgpu/create-persistent-target
                                                     :target/id :d4 :target/width 32 :target/height 24
                                                     :target/format :depth :target/sample-count 4}))))))


(deftest v8-3-legacy-ssao-post-encode-and-cycle-rig
  (let [mat16 (m/identity-mat4)
        frame [{:op/kind :target/push :target/id :c0 :target/width 32 :target/height 32 :target/format :depth}
               {:op/kind :target/pop}
               {:op/kind :target/push :target/id :ao :target/width 32 :target/height 32 :target/format :rgba8}
               {:op/kind :draw/post :post/kernel :ssao-r1
                :post/inputs {:depth :c0}
                :post/params {:inv-projection mat16 :radius 0.5 :bias 0.02}}
               {:op/kind :target/pop}
               {:op/kind :draw/post :post/kernel :ssao-bilateral-blur-r1
                :post/inputs {:color :ao :depth :c0}
                :post/params {:spatial-sigma 1.2 :depth-sigma 0.02}}]
        setup (rig {})
        _ (terminal/put-frame! (:frames setup) frame)
        rendered (cycle-rig setup)
        records (submit-records rendered)]
    (is (some #(= :wgpu/frame-presented (:event %)) (values (:events rendered))))
    (is (empty? (filter #(= :wgpu/error (:event %)) (values (:events rendered)))))
    (is (= [0 0 1] (mapv :slot (filter #(= :texture (:op %)) records))))
    ;; Wire cfg domains for kinds 7 & 8 and invalid kind 9 / texture-sample-kind 1
    (is (= {:version 1 :kind 7 :color-format 2 :depth-attachment 1 :depth-state 1 :texture-sample-kind 0 :sample-count 1}
           (b/decode-cfg (b/encode-cfg {:kind 7 :color-format 2 :depth-attachment 1 :depth-state 1 :texture-sample-kind 0}))))
    (is (= {:version 1 :kind 8 :color-format 2 :depth-attachment 0 :depth-state 0 :texture-sample-kind 0 :sample-count 1}
           (b/decode-cfg (b/encode-cfg {:kind 8 :color-format 2 :depth-attachment 0 :depth-state 0 :texture-sample-kind 0}))))
    (is (= -7 (try (b/decode-cfg (b/encode-cfg {:kind 9})) nil
                   (catch #?(:cljd Object :clj Exception :cljs :default) e (wire-code e)))))
    (is (= -7 (try (b/decode-cfg (b/encode-cfg {:kind 7 :texture-sample-kind 1})) nil
                   (catch #?(:cljd Object :clj Exception :cljs :default) e (wire-code e)))))
    ;; Drawing the same :draw/post op to two differing viewport sizes re-generates vertex buffers
    (let [post-op {:op/kind :draw/post :post/kernel :blur5-x-r1 :post/inputs {:color :src}}
          [_ fx1] (encode (ready-state) [{:op/kind :target/push :target/id :src :target/width 32 :target/height 32 :target/format :rgba8}
                                         {:op/kind :target/pop}
                                         {:op/kind :target/push :target/id :half :target/width 16 :target/height 16 :target/format :rgba8}
                                         post-op
                                         {:op/kind :target/pop}
                                         post-op])
          creates1 (count (filter #(= :wgpu/create-buffer (:effect %)) fx1))]
      (is (>= creates1 3)))))


(deftest v8-4-taa-persistent-ping-pong-and-recovery
  (let [rig (rig {})
        create-a {:effect :wgpu/create-persistent-target :device-epoch 1 :target/id :taa/hist-a
                  :width 32 :height 32 :format :rgba8}
        create-b {:effect :wgpu/create-persistent-target :device-epoch 1 :target/id :taa/hist-b
                  :width 32 :height 32 :format :rgba8}
        rig (-> rig
                (update :r renderer/handle-effect create-a)
                (update :r renderer/handle-effect create-b)
                cycle-rig)
        base [{:op/kind :target/push :target/id :color :target/width 32 :target/height 32 :target/format :rgba8}
              {:op/kind :target/pop}
              {:op/kind :target/push :target/id :vel :target/width 32 :target/height 32 :target/format :rgba8}
              {:op/kind :target/pop}]
        frame-1 (into base
                      [{:op/kind :camera3d/set :camera3d/projection :perspective
                        :camera3d/fov 45.0 :camera3d/near 0.1 :camera3d/far 50.0
                        :camera3d/jitter [0.004 -0.003]}
                       {:op/kind :target/push :target/id :taa/hist-a :target/persistent? true
                        :target/load :clear :target/next-revision 1}
                       {:op/kind :draw/post :post/kernel :taa-resolve-r1
                        :post/inputs {:color :color :velocity :vel}
                        :post/params {:taa/history :none}}
                       {:op/kind :target/pop}])
        _ (terminal/put-frame! (:frames rig) frame-1)
        after-1 (cycle-rig rig)
        frame-2 (into base
                      [{:op/kind :target/push :target/id :taa/hist-b :target/persistent? true
                        :target/load :clear :target/next-revision 1}
                       {:op/kind :draw/post :post/kernel :taa-resolve-r1
                        :post/inputs {:color :color :velocity :vel :history :taa/hist-a}
                        :post/params {:taa/history :taa/hist-a :blend-factor 0.1}
                        :target/expected-revision 1}
                       {:op/kind :target/pop}])
        _ (terminal/put-frame! (:frames after-1) frame-2)
        after-2 (cycle-rig after-1)
        records-2 (submit-records after-2)
        tex-slots-2 (mapv :slot (filter #(= :texture (:op %)) records-2))
        _ (is (= 1 (get-in after-1 [:r :persistent-targets :taa/hist-a :revision])))
        _ (is (= 1 (get-in after-2 [:r :persistent-targets :taa/hist-b :revision])))
        _ (is (empty? (filter #(= :wgpu/error (:event %)) (values (:events after-2)))))
        _ (is (= [0 1 2] tex-slots-2))
        ;; Device loss wipes persistent history; uninitialized/stale history rejects cleanly until re-init
        lost (update after-2 :r renderer/handle-event {:event :wgpu/device-lost :device-epoch 1})
        recovered (-> lost
                      (assoc :h (assoc (:h lost) :device-epoch 2 :resources {}))
                      (update :r renderer/handle-event (mock/ready (mock/initial-state {:device-epoch 2})))
                      (update :r renderer/handle-effect (assoc create-a :device-epoch 2))
                      (update :r renderer/handle-effect (assoc create-b :device-epoch 2))
                      cycle-rig)
        _ (terminal/put-frame! (:frames recovered) frame-2)
        stale-after-loss (cycle-rig recovered)
        _ (terminal/put-frame! (:frames stale-after-loss) frame-1)
        reinit-after-loss (cycle-rig stale-after-loss)]
    (is (nil? (get-in recovered [:r :persistent-targets :taa/hist-a :revision])))
    (is (= [:validation-failure]
           (mapv :reason (filter #(= :dao.terminal/rejection (:message/kind %))
                                 (values (:signals stale-after-loss))))))
    (is (= 1 (get-in reinit-after-loss [:r :persistent-targets :taa/hist-a :revision])))))


(def xr-attach
  (surface-request :xr/attach-session :stereo
                   {:xr/mode :immersive-ar :xr/environment-blend :alpha-blend
                    :xr/foveation :none :xr/multiview? false}))


(deftest xr-stereo-session-and-frame-causality
  (let [{:keys [h events effects frames signals] :as attached}
        (cycle-rig (update (rig {}) :r renderer/handle-effect xr-attach))
        eyes {:left {:viewport [0 0 1280 1440]} :right {:viewport [0 0 1280 1440]}}
        begin (mock/xr-frame-begin h :stereo {:xr/frame-seq 5 :xr/predicted-display-time-us 1000
                                              :xr/should-render? true :xr/head-pose {:position [0 0 0]}
                                              :xr/eyes eyes})
        session (:xr/session-epoch begin)
        ops (into [] (mapcat (fn [eye]
                               [{:op/kind :xr/eye-begin :xr/eye eye}
                                rect {:op/kind :xr/eye-end}])) [:left :right])
        frame {:surface/id :stereo :xr/session-epoch session :xr/frame-seq 5 :frame ops}
        _ (stream/append! events begin)
        _ (terminal/put-frame! frames (assoc frame :xr/frame-seq 4))
        stale (cycle-rig attached)
        _ (terminal/put-frame! frames (assoc frame :xr/session-epoch (inc session)))
        wrong-session (cycle-rig stale)
        submits #(filterv (fn [e] (= :wgpu/submit-frame (:effect e))) (values effects))]
    (is (= :xr-stereo (get-in attached [:r :surfaces :stereo :surface/kind])))
    (is (= eyes (get-in wrong-session [:r :surfaces :stereo :xr/eyes])))
    (is (empty? (submits)))
    (is (= [{:reason :stale-xr-frame :xr/session-epoch session :xr/frame-seq 4}
            {:reason :stale-xr-frame :xr/session-epoch (inc session) :xr/frame-seq 5}]
           (mapv #(select-keys % [:reason :xr/session-epoch :xr/frame-seq])
                 (filter #(= :dao.terminal/rejection (:message/kind %)) (values signals)))))
    (terminal/put-frame! frames frame)
    (let [submitted (cycle-rig wrong-session)
          [submit] (submits)
          passes (filter #(= :begin-pass (:op %))
                         (:records (b/decode-commands (:cmd-bytes submit))))
          lost-event (assoc begin :event :xr/session-state :state :lost)]
      (is (= 1 (count (submits))))
      (is (= {:xr/session-epoch session :xr/frame-seq 5 :xr/submitted-eyes eyes
              :alpha-mode :premultiplied :xr/pass-eyes [:left :right]}
             (select-keys submit [:xr/session-epoch :xr/frame-seq :xr/submitted-eyes
                                  :alpha-mode :xr/pass-eyes])))
      (is (= [0 0] (mapv (comp int :clear-a) passes)))
      (is (some #(= :wgpu/frame-presented (:event %)) (values events)))
      (is (nil? (get-in (mock/handle-event (:h submitted) lost-event) [:surfaces :stereo])))
      (let [detach (surface-request :xr/detach-session :stereo {:xr/session-epoch session})
            detached (cycle-rig (update submitted :r renderer/handle-effect detach))]
        (is (nil? (get-in detached [:r :surfaces :stereo])))
        (is (nil? (get-in detached [:h :surfaces :stereo]))))
      (stream/append! events lost-event)
      (stream/append! events begin)
      (let [pre-loss-gen (get-in submitted [:r :terminal :generation-id])
            lost (renderer/step-until-blocked (:r submitted))
            resets (filterv #(= :dao.terminal/reset (:message/kind %)) (values signals))]
        (is (empty? (:surfaces lost)))
        (is (nil? (get-in lost [:terminal :presented-frame-id])))
        (is (not= pre-loss-gen (get-in lost [:terminal :generation-id])))
        (is (= 2 (count resets)))
        (is (= (get-in lost [:terminal :generation-id]) (:generation-id (last resets))))
        ;; Submitting before any :xr/frame-begin after re-attach rejects with :stale-xr-frame
        (let [h2 (assoc (:h submitted) :device-epoch 2 :resources {})
              _ (stream/append! events (mock/ready (mock/initial-state {:device-epoch 2})))
              r2 (-> lost
                     renderer/step-until-blocked
                     (renderer/handle-effect (assoc xr-attach :device-epoch 2)))
              reattached (cycle-rig {:r r2 :h h2 :frames frames :events events :effects effects :signals signals})
              _ (terminal/put-frame! frames {:surface/id :stereo :xr/session-epoch 1 :xr/frame-seq 1 :frame ops})
              no-begin (cycle-rig reattached)]
          (is (= :xr-stereo (get-in reattached [:r :surfaces :stereo :surface/kind])))
          (is (= :stale-xr-frame (:reason (last (values signals)))))
          (is (not (nil? no-begin))))))))


(deftest xr-stereo-ack-deadline-timeout-detaches-session
  (let [eyes {:left {:viewport [0 0 1280 1440]} :right {:viewport [0 0 1280 1440]}}
        ops (into [] (mapcat (fn [eye]
                               [{:op/kind :xr/eye-begin :xr/eye eye}
                                rect {:op/kind :xr/eye-end}])) [:left :right])
        {:keys [h frames events effects signals] :as setup}
        (cycle-rig (update (rig {:delay #{:wgpu/submit-frame}}) :r renderer/handle-effect xr-attach))
        begin (mock/xr-frame-begin h :stereo {:xr/frame-seq 1 :xr/predicted-display-time-us 1000
                                              :xr/should-render? true :xr/head-pose {:position [0 0 0]}
                                              :xr/eyes eyes})
        session (:xr/session-epoch begin)
        _ (stream/append! events begin)
        _ (terminal/put-frame! frames {:surface/id :stereo :xr/session-epoch session :xr/frame-seq 1 :frame ops})
        waiting (cycle-rig setup)
        _ (stream/append! events {:event :surface/tick :surface/id :stereo :timestamp-ms 10})
        armed (cycle-rig waiting)
        deadline (get-in armed [:r :surfaces :stereo :terminal :ack-deadline-ms])
        _ (stream/append! events {:event :surface/tick :surface/id :stereo :timestamp-ms deadline})
        timed-out (cycle-rig armed)]
    (is (some? deadline))
    (is (nil? (get-in timed-out [:r :surfaces :stereo])))
    (is (nil? (get-in timed-out [:h :surfaces :stereo])))
    (is (= [{:effect :xr/detach-session :xr/session-epoch session :surface/id :stereo}]
           (mapv #(select-keys % [:effect :xr/session-epoch :surface/id])
                 (filter #(= :xr/detach-session (:effect %)) (values effects)))))
    (is (= 1 (count (filter #(= :dao.terminal/frame-skipped (:message/kind %)) (values signals)))))))


(deftest xr-refuses-unsupported-session-options
  (doseq [option [{:xr/mode :inline} {:xr/environment-blend :additive}
                  {:xr/foveation :fixed-high} {:xr/multiview? true}]]
    (let [{:keys [r h events]} (cycle-rig (update (rig {}) :r renderer/handle-effect
                                                  (merge xr-attach option)))]
      (is (= {:event :wgpu/unsupported :code -8}
             (select-keys (last (values events)) [:event :code])))
      (is (nil? (get-in r [:surfaces :stereo])))
      (is (nil? (get-in h [:surfaces :stereo]))))))


(deftest xr-compositor-layer-submission
  (let [{:keys [frames events effects h] :as attached}
        (cycle-rig (update (rig {}) :r #(-> %
                                            (renderer/handle-effect xr-attach)
                                            (renderer/handle-effect external-import))))
        pose {:position [1 2 -3] :orientation [0 0 0 1]}
        begin (mock/xr-frame-begin h :stereo {:xr/frame-seq 1 :xr/should-render? true
                                              :xr/head-pose pose})
        layer {:op/kind :xr/layer-quad :layer/pose pose :layer/size [2 1]
               :layer/space :world :layer/alpha-mode :premultiplied :layer/order 5}
        ops [{:op/kind :target/push :target/id :panel :target/width 32 :target/height 16}
             rect {:op/kind :target/pop}
             (assoc layer :layer/id :target-quad :layer/source :panel)
             (assoc layer :layer/id :external-quad :layer/source [:external :foreign/id])
             (assoc layer :op/kind :xr/layer-cylinder :layer/id :external-cylinder
                    :layer/source [:external :foreign/id] :layer/radius-m 2
                    :layer/space :head-locked)]
        _ (stream/append! events begin)
        _ (terminal/put-frame! frames (assoc (select-keys begin [:surface/id :xr/session-epoch :xr/frame-seq])
                                             :frame ops))
        rendered (cycle-rig attached)
        submit (last (filter #(= :wgpu/submit-frame (:effect %)) (values effects)))
        layers (:xr/layers submit)
        resources (get-in rendered [:h :resources])
        decoded (:decoded (last (filter #(= :wgpu/submit-frame (:kind %)) (get-in rendered [:h :records]))))]
    (is (= layers (:xr/layers decoded)))
    (is (= [:target-quad :external-quad :external-cylinder] (mapv :layer/id layers)))
    (is (= [0 1 2] (mapv :layer/submission-index layers)))
    (is (= [:view :external-texture :external-texture]
           (mapv #(get-in resources [(:view-id %) :kind]) layers)))
    (is (= (mapv #(select-keys % [:layer/pose :layer/size :layer/order :layer/alpha-mode :layer/radius-m])
                 (drop 3 ops))
           (mapv #(select-keys % [:layer/pose :layer/size :layer/order :layer/alpha-mode :layer/radius-m])
                 layers)))
    (is (some #(= :wgpu/frame-presented (:event %)) (values events)))
    (let [restricted (assoc-in (:h rendered) [:surfaces :stereo :xr/capabilities :max-quad-layers] 2)
          [_ rejected] (mock/handle-effect restricted (update submit :req/id + 1000))
          [_ missing] (mock/handle-effect (:h rendered)
                                          (-> submit
                                              (update :req/id + 1001)
                                              (assoc-in [:xr/layers 0 :view-id] 999999)))]
      (is (= {:event :wgpu/unsupported :code -8}
             (select-keys (last rejected) [:event :code])))
      (is (= -2 (:code (first missing)))))
    ;; Verify :dao.terminal/presented-geometry carries :xr/layer? nodes with stage-resolved shapes
    (let [geom (last (filter #(= :dao.terminal/presented-geometry (:message/kind %))
                             (values (:signals rendered))))
          xr-regions (filterv :xr/layer? (:nodes geom))]
      (is (= [:target-quad :external-quad :external-cylinder] (mapv :layer/id xr-regions)))
      (is (= [:quad3d :quad3d :xr/cylinder]
             (mapv #(if (:quad3d %) :quad3d :xr/cylinder) xr-regions))))
    ;; End-to-end renderer refusal when exceeding :max-quad-layers (-8 / :wgpu/unsupported, zero submits)
    (let [over-limit (mapv #(assoc layer :layer/id (keyword (str "l" %)) :layer/source [:external :foreign/id]) (range 5))
          begin2 (mock/xr-frame-begin (:h rendered) :stereo {:xr/frame-seq 2 :xr/should-render? true :xr/head-pose pose})
          _ (stream/append! events begin2)
          _ (terminal/put-frame! frames (assoc (select-keys begin2 [:surface/id :xr/session-epoch :xr/frame-seq])
                                               :frame over-limit))
          before-submits (count (filter #(= :wgpu/submit-frame (:effect %)) (values effects)))
          rejected-e2e (cycle-rig rendered)
          after-submits (count (filter #(= :wgpu/submit-frame (:effect %)) (values effects)))
          last-sig (last (filter #(= :dao.terminal/rejection (:message/kind %)) (values (:signals rejected-e2e))))]
      (is (= :wgpu/unsupported (:reason last-sig)))
      (is (= -8 (:code last-sig)))
      (is (= before-submits after-submits)))
    ;; mock_wgpu rejects -7 on non-view resource ID (buffer) and non-XR primary surface
    (let [buf-id (some (fn [[k v]] (when (= :buffer (:kind v)) k)) resources)
          [_ bad-view] (mock/handle-effect (:h rendered)
                                           (-> submit (update :req/id + 1002)
                                               (assoc-in [:xr/layers 0 :view-id] buf-id)))
          [_ non-xr] (mock/handle-effect (mock/initial-state {})
                                         (-> submit (assoc :surface/id :primary :req/id 1003)))]
      (is (= -7 (:code (first bad-view))))
      (is (= -7 (:code (first non-xr)))))
    ;; Same-frame persistent target init (:target/next-revision 2) -> :xr/layer-quad (:target/expected-revision 2)
    (let [create-p {:effect :wgpu/create-persistent-target :device-epoch 1 :target/id :p-panel
                    :width 32 :height 16 :format :rgba8}
          rig-p (-> rendered
                    (update :r renderer/handle-effect create-p)
                    cycle-rig)
          begin3 (mock/xr-frame-begin (:h rig-p) :stereo {:xr/frame-seq 3 :xr/should-render? true :xr/head-pose pose})
          _ (stream/append! events begin3)
          p-ops [{:op/kind :target/push :target/id :p-panel :target/persistent? true
                  :target/load :clear :target/next-revision 2}
                 rect
                 {:op/kind :target/pop}
                 (assoc layer :layer/id :p-quad :layer/source :p-panel :target/expected-revision 2)]
          _ (terminal/put-frame! frames (assoc (select-keys begin3 [:surface/id :xr/session-epoch :xr/frame-seq])
                                               :frame p-ops))
          done-p (cycle-rig rig-p)]
      (is (= 2 (get-in done-p [:r :persistent-targets :p-panel :revision])))
      (is (= [:p-quad] (mapv :layer/id (:xr/layers (last (filter #(= :wgpu/submit-frame (:effect %)) (values effects))))))))))


(def xr-view
  {:view-matrix [1 0 0 0, 0 1 0 0, 0 0 1 0, 0 0 0 1]
   :projection-matrix [1 0 0 0, 0 1 0 0, 0 0 1 0, 0 0 0 1]
   :position [0 0 0]})


(def xr-views
  {:left xr-view
   :right (assoc xr-view :projection-matrix (assoc (:projection-matrix xr-view) 8 0.125))})


(def xr-multiview-ops
  [{:op/kind :xr/multiview-begin :xr/eyes xr-views}
   rect {:op/kind :xr/multiview-end}])


(deftest xr-multiview-validation
  (let [[begin _ end] xr-multiview-ops
        xr {:surface/kind :xr-stereo :xr/multiview? true :xr/capabilities {:multiview? true}}
        error (fn [ops opts]
                (try (lower/validate-frame! ops opts) nil
                     (catch #?(:cljd Object :cljs :default :clj Exception :jolt Exception) e
                       (ex-data e))))]
    (doseq [[ops opts] [[[begin end] {}]
                        [[begin begin end end] xr]
                        [[begin] xr]
                        [[end] xr]
                        [[begin {:op/kind :xr/eye-end}] xr]
                        [[(update begin :xr/eyes dissoc :right) end] xr]
                        [[(assoc-in begin [:xr/eyes :right :view-index] 0) end] xr]
                        [[begin {:op/kind :target/push :target/id :panel} end] xr]]]
      (is (= :validation-failure (:dao.postgraphics/reason (error ops opts)))))
    (doseq [opts [(dissoc xr :xr/multiview?) (dissoc xr :xr/capabilities)]]
      (is (= -8 (:code (error xr-multiview-ops opts)))))))


(deftest xr-multiview-uses-the-same-clip-transforms-as-dual-pass
  (let [opts (assoc config :surface/kind :xr-stereo :xr/multiview? true
                    :xr/capabilities {:multiview? true})
        [begin _ end] xr-multiview-ops
        triangle {:op/kind :draw3d/triangles :vertices [[0 0 1] [1 0 1] [0 1 1]]
                  :indices [[0 1 2]] :fill [1 0 0 1]}
        push {:op/kind :transform/push :translate [2 3 4]}
        draw-ops [push triangle {:op/kind :transform/pop}]
        camera (fn [view]
                 {:op/kind :camera3d/set-v5
                  :camera3d/view-matrix (:view-matrix view)
                  :camera3d/projection-matrix (:projection-matrix view)
                  :camera3d/position (:position view)})
        dual (into [] (mapcat (fn [eye]
                                (concat [{:op/kind :xr/eye-begin :xr/eye eye}
                                         (camera (get xr-views eye))]
                                        draw-ops [{:op/kind :xr/eye-end}])))
                   [:left :right])
        single (lower/lower-frame (into [begin] (conj draw-ops end)) opts)
        passes (:passes single)
        model (get-in passes [0 :draws 0 :mvp])
        views (get-in passes [0 :xr/multiview-eyes])
        per-view (mapv (fn [eye]
                         (m/mat4-mul (m/build-camera (camera (get views eye)) 64 64)
                                     model))
                       [:left :right])
        dual-mvp (mapv :mvp (mapcat :draws (:passes (lower/lower-frame dual opts))))]
    (is (= 1 (count passes)))
    (is (= dual-mvp per-view))
    (is (apply not= per-view))))


(defn- xr-soak-retained
  [{:keys [r h]}]
  [(mapv #(count (get r %)) [:target-pool :persistent-targets :static-buffers :transient-buffers
                             :static-textures :geometry-cache :pipeline-ids :surfaces
                             :attaching-surfaces :external-textures])
   (frequencies (map :kind (vals (:resources h))))
   (count (:surfaces h))])


(deftest xr-10000-frame-lifecycle-soak
  (let [caps (assoc (:xr/capabilities (mock/initial-state)) :multiview? true)
        attach (assoc xr-attach :xr/multiview? true :xr/foveation :fixed-low)
        initial (rig {:xr/capabilities caps})
        pose {:position [0 0 -1] :orientation [0 0 0 1]}
        quad {:op/kind :xr/layer-quad :layer/id :quad :layer/source :panel
              :layer/pose pose :layer/size [2 1] :layer/space :head-locked
              :layer/alpha-mode :premultiplied :layer/order 0}
        panel [{:op/kind :target/push :target/id :panel :target/width 32 :target/height 16}
               rect {:op/kind :target/pop} quad
               (assoc quad :op/kind :xr/layer-cylinder :layer/id :cylinder :layer/radius-m 2)]
        dual (into [] (mapcat (fn [eye]
                                [{:op/kind :xr/eye-begin :xr/eye eye}
                                 rect {:op/kind :xr/eye-end}])) [:left :right])]
    (loop [setup initial epoch-index 0]
      (let [{:keys [frames events signals] :as attached}
            (cycle-rig (update setup :r renderer/handle-effect attach))
            session (get-in attached [:h :surfaces :stereo :xr/session-epoch])
            _ (is (= :fixed-low (get-in attached [:r :surfaces :stereo :xr/foveation])))
            _ (is (= :fixed-low (get-in attached [:h :surfaces :stereo :xr/foveation])))
            [rendered last-begin last-frame]
            (loop [setup attached frame-no 1 baseline nil]
              (let [begin (mock/xr-frame-begin (:h setup) :stereo
                                               {:xr/frame-seq frame-no :xr/eyes xr-views
                                                :xr/head-pose pose :xr/should-render? true
                                                :xr/predicted-display-time-us (* 11111 frame-no)})
                    multi? (even? frame-no)
                    frame (assoc (select-keys begin [:surface/id :xr/session-epoch :xr/frame-seq])
                                 :frame (into panel (if multi? xr-multiview-ops dual)))
                    setup (if (= 2501 frame-no)
                            (let [stale (update frame :xr/frame-seq dec)
                                  state (assoc begin :event :xr/session-state)]
                              (stream/append! events (assoc state :state :paused))
                              (stream/append! events begin)
                              (terminal/put-frame! frames stale)
                              (let [paused (cycle-rig setup)]
                                (is (= :stale-xr-frame (:reason (last (values signals)))))
                                (stream/append! events (assoc state :state :resumed))
                                (terminal/put-frame! frames stale)
                                (let [resumed (cycle-rig paused)]
                                  (is (= :stale-xr-frame (:reason (last (values signals)))))
                                  resumed)))
                            setup)
                    _ (stream/append! events begin)
                    _ (terminal/put-frame! frames frame)
                    next (cycle-rig setup)
                    decoded (:decoded (peek (get-in next [:h :records])))
                    retained (xr-soak-retained next)]
                (is (= [session frame-no xr-views]
                       ((juxt :xr/session-epoch :xr/frame-seq :xr/submitted-eyes) decoded)))
                (is (= [:quad :cylinder] (mapv :layer/id (:xr/layers decoded))))
                (is (= (if multi? [{:view-mask 3 :eyes (mapv xr-views [:left :right])}] [])
                       (filterv some? (:xr/multiview-passes decoded))))
                (is (nil? (get-in next [:r :surfaces :stereo :terminal :pending-submission])))
                (when baseline (is (= baseline retained)))
                (if (= 5000 frame-no)
                  [next begin frame]
                  (recur next (inc frame-no) (or baseline (when (= 2 frame-no) retained))))))]
        (if (zero? epoch-index)
          (let [detached (cycle-rig
                           (update rendered :r renderer/handle-effect
                                   (surface-request :xr/detach-session :stereo
                                                    {:xr/session-epoch session})))]
            (is (empty? (get-in detached [:r :target-pool])))
            (is (empty? (get-in detached [:h :surfaces])))
            (is (empty? (filter #{:texture :view} (map :kind (vals (get-in detached [:h :resources]))))))
            (is (= 3 (count (filter #(= :buffer (:kind %)) (vals (get-in detached [:h :resources]))))))
            (recur detached 1))
          (let [lost-event (assoc last-begin :event :xr/session-state :state :lost)
                _ (stream/append! events lost-event)
                lost (cycle-rig (update rendered :h mock/handle-event lost-event))
                _ (stream/append! events (mock/ready (:h lost)))
                recovered (cycle-rig lost)
                reattached (cycle-rig
                             (update recovered :r renderer/handle-effect
                                     (assoc attach :device-epoch (get-in recovered [:h :device-epoch]))))]
            (is (empty? (get-in lost [:r :target-pool])))
            (is (empty? (get-in lost [:r :surfaces])))
            (is (empty? (get-in lost [:h :resources])))
            (is (empty? (get-in lost [:h :surfaces])))
            (terminal/put-frame! frames last-frame)
            (cycle-rig reattached)
            (is (= :stale-xr-frame (:reason (last (values signals)))))))))))


(deftest xr-multiview-refusal-does-not-submit
  (let [caps (assoc (:xr/capabilities (mock/initial-state)) :multiview? true)
        {:keys [h events frames signals effects] :as rig}
        (cycle-rig (update (rig {:xr/capabilities caps}) :r renderer/handle-effect xr-attach))
        begin (mock/xr-frame-begin h :stereo {:xr/frame-seq 1 :xr/eyes xr-views
                                              :xr/should-render? true})
        frame (assoc (select-keys begin [:surface/id :xr/session-epoch :xr/frame-seq])
                     :frame xr-multiview-ops)]
    (stream/append! events begin)
    (terminal/put-frame! frames frame)
    (cycle-rig rig)
    (is (= {:reason :wgpu/unsupported :code -8}
           (select-keys (last (values signals)) [:reason :code])))
    (is (empty? (filter #(= :wgpu/submit-frame (:effect %)) (values effects))))))


(deftest xr-multiview-mesh-submission
  (let [caps (assoc (:xr/capabilities (mock/initial-state)) :multiview? true)
        attach (assoc xr-attach :xr/multiview? true)
        {:keys [h events frames] :as setup}
        (cycle-rig (update (rig {:xr/capabilities caps}) :r renderer/handle-effect attach))
        imported (cycle-rig (update setup :r renderer/handle-effect
                                    (assoc external-import :native/handle 1234)))
        begin (mock/xr-frame-begin h :stereo {:xr/frame-seq 1 :xr/eyes xr-views
                                              :xr/should-render? true})
        [multi-begin _ multi-end] xr-multiview-ops
        ops [{:op/kind :target/push :target/id :panel :target/width 32 :target/height 16}
             external-camera rect {:op/kind :target/pop}
             multi-begin external-mesh multi-end]
        opts (merge config (get-in imported [:r :surfaces :stereo]))
        lowered (lower/lower-frame ops (assoc opts :viewport-size [64 64]))
        mesh (first (filter #(= :draw3d/mesh (:op/kind %)) (mapcat :draws (:passes lowered))))
        metadata (select-keys begin [:surface/id :xr/session-epoch :xr/frame-seq])
        active (renderer/handle-event (:r imported) begin)
        mismatched (update-in lowered [:passes]
                              (fn [passes]
                                (mapv (fn [pass]
                                        (cond-> pass
                                          (:xr/multiview-eyes pass)
                                          (assoc-in [:xr/multiview-eyes :left :position] [1 0 0])))
                                      passes)))]
    (is (= :mesh-3d (:pipeline mesh)))
    (is (every? nil? [(:camera mesh) (:camera-pos mesh)
                      (get-in mesh [:lighting-state :camera-pos])]))
    (is (thrown-with-msg? #?(:clj Exception :cljs js/Error :cljd Object :jolt Exception)
                          #"Multiview cameras must match the active XR frame"
          (renderer/encode-frame active mismatched metadata)))
    (stream/append! events begin)
    (terminal/put-frame! frames (assoc metadata :frame ops))
    (let [rendered (cycle-rig imported)
          decoded (:decoded (peek (get-in rendered [:h :records])))]
      (is (= [{:view-mask 3 :eyes (mapv xr-views [:left :right])}]
             (filterv some? (:xr/multiview-passes decoded))))
      (is (= 3 (:vertex-count (last (filter #(= :draw (:op %)) (:records decoded))))))
      (is (= [(get-in imported [:r :external-textures :foreign/id :res/id])]
             (mapv :view-id (filter #(= :texture (:op %)) (:records decoded))))))))


(deftest mock-rejects-direct-multiview-submission-on-non-multiview-surface
  (let [setup (rig {})
        [_ effects] (encode (:r setup) clear-frame)
        submit (assoc (last effects) :xr/multiview-passes
                      [{:view-mask 3 :eyes (mapv xr-views [:left :right])}])
        [_ events] (mock/handle-effect (:h setup) submit)]
    (is (= [{:event :wgpu/unsupported :code -8}]
           (mapv #(select-keys % [:event :code]) events)))))


;; ---------------------------------------------------------------------------
;; v10 Phase 1 — Layout-2 lifecycle, irrevocable submit acceptance, retirement,
;; persistent-target revision linearization, and whole-frame capability gating
;; ---------------------------------------------------------------------------

(defn- layout2-rig
  ([] (layout2-rig {}))
  ([options]
   (rig (merge {:layout 2} options))))


(deftest v10-phase1-layout-2-ready-zero-surfaces-and-detach
  (let [setup (layout2-rig)]
    ;; v10 §2.1: :wgpu/ready under layout-2 creates zero surfaces.
    (is (true? (get-in setup [:r :ready?])))
    (is (empty? (get-in setup [:r :surfaces])))
    ;; Frame submission before attach fails with -11 (surface not attached).
    (terminal/put-frame! (:frames setup) clear-frame)
    (let [unattached (cycle-rig setup)]
      (is (some #(= {:event :wgpu/error :code -11 :surface/id :primary}
                    (select-keys % [:event :code :surface/id]))
                (values (:signals unattached))))
      ;; Attach primary surface -> now ready to present.
      (let [attached (cycle-rig (update unattached :r renderer/handle-effect
                                        (surface-request :wgpu/attach-surface :primary {:width 64 :height 64})))]
        (is (contains? (get-in attached [:r :surfaces]) :primary))
        (terminal/put-frame! (:frames attached) clear-frame)
        (let [presented (cycle-rig attached)]
          (is (= 0 (get-in presented [:r :terminal :presented-frame-id])))
          ;; Detach under layout-2 emits :wgpu/surface-detached and removes surface.
          (let [detached (cycle-rig (update presented :r renderer/handle-effect
                                            (surface-request :wgpu/detach-surface :primary {})))]
            (is (not (contains? (get-in detached [:r :surfaces]) :primary)))
            (is (some #(= :wgpu/surface-detached (:event %)) (values (:events detached))))))))))


(deftest v10-phase1-layout-2-pass-translation
  (let [setup (-> (layout2-rig)
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  cycle-rig
                  (update :r create-persistent)
                  cycle-rig)
        _ (terminal/put-frame! (:frames setup) (persistent-frame :clear 1 {} [rect]))
        written (cycle-rig setup)
        submit-1 (last (filter #(= :wgpu/submit-frame (:effect %)) (values (:effects written))))
        recs-1 (:records (b/decode-commands (:cmd-bytes submit-1) :layout-2))]
    ;; Layout-2 persistent write emits 0x17 :revision record after :begin-pass.
    (is (= 1 (get-in written [:r :persistent-targets persistent-id :revision])))
    (is (some #(and (= :revision (:op %)) (= 1 (:next %))) recs-1))
    ;; Sampling with :target/expected-revision emits 0x1e :check-revision.
    (terminal/put-frame! (:frames written)
                         [(assoc (first persistent-sample) :target/expected-revision 1)])
    (let [sampled (cycle-rig written)
          submit-2 (last (filter #(= :wgpu/submit-frame (:effect %)) (values (:effects sampled))))
          recs-2 (:records (b/decode-commands (:cmd-bytes submit-2) :layout-2))]
      (is (some #(and (= :check-revision (:op %)) (= 1 (:expected %))) recs-2)))
    ;; 4x MSAA pass under layout-2 translates to :begin-pass + 0x16 :resolve (not :begin-pass-msaa).
    (terminal/put-frame! (:frames written) (msaa-local-frame))
    (let [msaa (cycle-rig written)
          submit-3 (last (filter #(= :wgpu/submit-frame (:effect %)) (values (:effects msaa))))
          recs-3 (:records (b/decode-commands (:cmd-bytes submit-3) :layout-2))]
      (is (some #(= :resolve (:op %)) recs-3))
      (is (not-any? #(= :begin-pass-msaa (:op %)) recs-3)))))


(deftest v10-phase1-irrevocable-submit-acceptance
  ;; Revised profile: :wgpu/frame-submitted commits persistent revision and pins
  ;; resources even when presentation subsequently fails (:fail-present).
  (let [setup (-> (layout2-rig {:fail-present {:wgpu/submit-frame -12}})
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  cycle-rig
                  (update :r create-persistent)
                  cycle-rig)
        _ (terminal/put-frame! (:frames setup) (persistent-frame :clear 1 {} [rect]))
        after (cycle-rig setup)]
    ;; Persistent revision committed irrevocably on :wgpu/frame-submitted despite present error.
    (is (= 1 (get-in after [:r :persistent-targets persistent-id :revision])))
    (is (not (get-in after [:r :persistent-targets persistent-id :revision-unknown?])))
    ;; Pending submission cleared, but GPU resources remain pinned in :in-flight-fenced.
    (is (nil? (get-in after [:r :terminal :pending-submission])))
    (is (= 1 (count (get-in after [:r :in-flight-fenced]))))
    (is (some #(= :wgpu/frame-submitted (:event %)) (values (:events after))))
    (is (some #(and (= :wgpu/error (:event %)) (= -12 (:code %))) (values (:events after))))))


(deftest v10-phase1-legacy-acceptance-unknown-and-drain
  ;; Legacy profile (:irrevocable-submit-acceptance false): negative submit return
  ;; carries :disposition :acceptance-unknown -> pins stay in :in-flight-unfenced
  ;; until drain, and written persistent target becomes :revision-unknown? (remaining
  ;; unreadable and unwritable even after a successful drain).
  (let [setup (-> (layout2-rig {:irrevocable-submit-acceptance false
                                :gpu-completion-events false
                                :emit-submitted? false
                                :fail-present {:wgpu/submit-frame -12}})
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  cycle-rig
                  (update :r create-persistent)
                  cycle-rig)
        _ (terminal/put-frame! (:frames setup) (persistent-frame :clear 1 {} [rect]))
        failed (cycle-rig setup)]
    (is (true? (get-in failed [:r :persistent-targets persistent-id :revision-unknown?])))
    (is (nil? (get-in failed [:r :persistent-targets persistent-id :revision])))
    (is (= 1 (count (get-in failed [:r :in-flight-unfenced]))))
    ;; Drain succeeds and retires unfenced pins...
    (let [drained (cycle-rig (update failed :r renderer/request-drain))]
      (is (empty? (get-in drained [:r :in-flight-unfenced])))
      (is (nil? (get-in drained [:r :awaiting-drain])))
      ;; ...yet the persistent target remains :revision-unknown? and rejects reads/writes.
      (is (true? (get-in drained [:r :persistent-targets persistent-id :revision-unknown?])))
      (terminal/put-frame! (:frames drained) persistent-sample)
      (let [read-rejected (cycle-rig drained)]
        (is (= :target-revision-unknown (:reason (last (values (:signals read-rejected)))))))
      (terminal/put-frame! (:frames drained) (persistent-frame :clear 2 {} [rect]))
      (let [write-rejected (cycle-rig drained)]
        (is (= :target-revision-unknown (:reason (last (values (:signals write-rejected))))))))))


(deftest v10-phase1-fenced-watermark-retirement
  (let [setup (-> (layout2-rig)
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  cycle-rig)
        ;; Submit two frames -> submission-seq 1 and 2 pinned in :in-flight-fenced.
        _ (terminal/put-frame! (:frames setup) clear-frame)
        f1 (cycle-rig setup)
        _ (terminal/put-frame! (:frames f1) rect-frame)
        f2 (cycle-rig f1)]
    (is (= #{1 2} (set (keys (get-in f2 [:r :in-flight-fenced])))))
    (is (= 0 (get-in f2 [:r :completed-watermark])))
    ;; Retire watermark 2 -> retires monotonic prefix {1, 2}.
    (let [[_ ev2] (mock/retire-submission (:h f2) 2)
          _ (stream/append! (:events f2) ev2)
          r2 (cycle-rig f2)]
      (is (= 2 (get-in r2 [:r :completed-watermark])))
      (is (empty? (get-in r2 [:r :in-flight-fenced])))
      ;; Stale/duplicate/reordered watermark (1, 2) is a no-op.
      (let [[_ ev1] (mock/retire-submission (:h r2) 1)
            _ (stream/append! (:events r2) ev1)
            _ (stream/append! (:events r2) ev2)
            r3 (cycle-rig r2)]
        (is (= 2 (get-in r3 [:r :completed-watermark])))
        ;; Device loss clears pins and resets watermark to 0 (does not advance it).
        (stream/append! (:events r3) {:event :wgpu/device-lost :device-epoch 1})
        (let [lost (cycle-rig r3)]
          (is (= 0 (get-in lost [:r :completed-watermark])))
          (is (empty? (get-in lost [:r :in-flight-fenced]))))))))


(deftest v10-phase1-unfenced-blocking-drain
  (let [setup (-> (layout2-rig {:gpu-completion-events false :blocking-drain true})
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  cycle-rig)
        _ (terminal/put-frame! (:frames setup) clear-frame)
        f1 (cycle-rig setup)]
    (is (= 1 (count (get-in f1 [:r :in-flight-unfenced]))))
    ;; Failed drain (e.g. timeout) keeps work pinned.
    (let [failed-drain (cycle-rig (assoc-in (update f1 :r renderer/request-drain)
                                            [:h :fail :wgpu/poll] -13))]
      (is (= 1 (count (get-in failed-drain [:r :in-flight-unfenced]))))
      (is (nil? (get-in failed-drain [:r :awaiting-drain])))
      ;; Successful drain retires the snapshotted barrier requests.
      (let [ok-drain (cycle-rig (assoc-in (update failed-drain :r renderer/request-drain)
                                          [:h :fail] {}))]
        (is (empty? (get-in ok-drain [:r :in-flight-unfenced])))
        (is (nil? (get-in ok-drain [:r :awaiting-drain])))))))


(deftest v10-phase1-whole-frame-capability-gate
  (let [flutter-caps {:gpu-completion-events false :blocking-drain false
                      :mixed-2d-3d-order false :offscreen-target-transitions false
                      :stencil-clip false :instanced-2d false :msdf-glyph false
                      :write-texture-region false :lru-eviction false}
        mixed-frame [rect external-camera
                     {:op/kind :draw3d/triangles :vertices [[0 0 1] [1 0 1] [0 1 1]]
                      :indices [[0 1 2]] :fill [1 0 0 1]}]
        offscreen-frame [{:op/kind :target/push :target/id :off :target/width 16 :target/height 16}
                         rect {:op/kind :target/pop}]
        lowered-mixed (lower/lower-frame mixed-frame config)
        lowered-offscreen (lower/lower-frame offscreen-frame config)]
    ;; Direct predicate checks.
    (is (= {:supported? false :capability :mixed-2d-3d-order}
           (select-keys (renderer/frame-supported? flutter-caps lowered-mixed)
                        [:supported? :capability])))
    (is (= {:supported? false :capability :offscreen-target-transitions}
           (select-keys (renderer/frame-supported? flutter-caps lowered-offscreen)
                        [:supported? :capability])))
    (is (= {:supported? true}
           (renderer/frame-supported? flutter-caps (lower/lower-frame clear-frame config))))
    ;; End-to-end renderer gate rejects atomically with :wgpu/unsupported and zero effects.
    (let [setup (assoc-in (rig {}) [:r :capabilities] (merge (get-in (rig {}) [:r :capabilities]) flutter-caps))
          before-fx (count (values (:effects setup)))
          _ (terminal/put-frame! (:frames setup) offscreen-frame)
          rejected (cycle-rig setup)
          sig (last (filter #(= :dao.terminal/rejection (:message/kind %)) (values (:signals rejected))))]
      (is (= :wgpu/unsupported (:reason sig)))
      (is (= -8 (:code sig)))
      (is (= before-fx (count (values (:effects rejected))))))))


;; =============================================================================
;; v10 Phase 2 Verification Matrix
;; =============================================================================

(defn- make-rgba-image
  [w h byte-val & {:as extra}]
  (merge {:width w :height h :rgba (b/frozen (repeat (* w h 4) byte-val))} extra))


(defn- layout2-rig-cfg
  [host-opts renderer-opts]
  (-> (layout2-rig host-opts)
      (update-in [:r :config] merge renderer-opts)))


(defn- settle-rig
  [rg]
  (nth (iterate cycle-rig rg) 5))


(deftest v10-phase2-transform-decoupled-image-and-singular-noop
  (let [img (make-rgba-image 4 4 200 :cache-key :sprite-1)
        frame-at (fn [tx ty sx sy]
                   [{:op/kind :transform/push :translate [tx ty]}
                    {:op/kind :transform/push :scale [sx sy]}
                    {:op/kind :draw/image :rect [0 0 10 10] :image/source img}
                    {:op/kind :transform/pop}
                    {:op/kind :transform/pop}])
        setup (-> (layout2-rig)
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  cycle-rig)
        _ (terminal/put-frame! (:frames setup) (frame-at 5 7 1 1))
        s1 (cycle-rig setup)
        vbufs-1 (filter #(and (= :wgpu/create-buffer (:effect %)) (= 3 (:usage %))) (values (:effects s1)))
        _ (terminal/put-frame! (:frames s1) (frame-at 20 30 2 3))
        s2 (cycle-rig s1)
        vbufs-2 (filter #(and (= :wgpu/create-buffer (:effect %)) (= 3 (:usage %))) (values (:effects s2)))
        ;; Singular 2D transform (scale x=0) emits 0 draws.
        _ (terminal/put-frame! (:frames s2) (frame-at 10 10 0 1))
        s3 (cycle-rig s2)
        last-submit (last (filter #(= :wgpu/submit-frame (:effect %)) (values (:effects s3))))
        decoded (b/decode-commands (:cmd-bytes last-submit) :layout-2)]
    (is (= 1 (count vbufs-1)))
    (is (= 1 (count vbufs-2)) "Varying transforms reuse the single local vertex buffer")
    (is (empty? (filter #(= :draw (:op %)) (:records decoded)))
        "Singular 2D transform is a clean no-op with zero draw commands")))


(deftest v10-phase2-logical-identity-and-zero-cpu-retention
  (let [setup (-> (layout2-rig-cfg {} {:resource/retain-cpu? false})
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  cycle-rig)
        img-v1 (make-rgba-image 2 2 10 :resource/id :hero :resource/revision 1)
        img-v1-mismatch (make-rgba-image 4 4 10 :resource/id :hero :resource/revision 1)
        img-v2 (make-rgba-image 2 2 99 :resource/id :hero :resource/revision 2)
        _ (terminal/put-frame! (:frames setup) [{:op/kind :draw/image :rect [0 0 8 8] :image/source img-v1}])
        s1 (cycle-rig setup)
        tex1 (get-in s1 [:r :static-textures [:id :hero 1] :texture-id])]
    (is (pos? tex1))
    (is (= 0 (get-in s1 [:r :residency :cpu-recovery-bytes]))
        "Zero-CPU-retention mode charges 0 CPU recovery bytes")
    (is (nil? (get-in s1 [:r :static-textures [:id :hero 1] :bytes]))
        "Zero-CPU-retention mode does not retain texture bytes")
    (is (every? #(nil? (:bytes %)) (vals (get-in s1 [:r :static-buffers])))
        "Zero-CPU-retention mode drops buffer :bytes after :wgpu/write-buffer :wgpu/ok")
    ;; Mismatched descriptor under the same [:id :hero 1] rejects cleanly.
    (terminal/put-frame! (:frames s1) [{:op/kind :draw/image :rect [0 0 8 8] :image/source img-v1-mismatch}])
    (let [s-bad (cycle-rig s1)
          sig (last (filter #(= :dao.terminal/rejection (:message/kind %)) (values (:signals s-bad))))]
      (is (= :validation-failure (:reason sig)))
      ;; Revision 2 retires revision 1's texture into :retired-textures.
      (terminal/put-frame! (:frames s-bad) [{:op/kind :draw/image :rect [0 0 8 8] :image/source img-v2}])
      (let [s2 (cycle-rig s-bad)]
        (is (contains? (get-in s2 [:r :retired-textures]) tex1))
        (is (= 2 (get-in s2 [:r :logical-resources :hero :revision])))))))


(deftest v10-phase2-disjoint-buckets-and-child-view-first-quarantine
  ;; 2x2 RGBA8 = 16 bytes. Budget = 32 bytes.
  ;; Upload T1 (16B) and T2 (16B), retire submission 1 & 2, then frame 3 requests T3 (16B).
  ;; Verify: child views of T1 are destroyed BEFORE T1 parent texture, and
  ;; :quarantined-destroy-bytes is held until parent :wgpu/ok.
  (let [setup (-> (layout2-rig-cfg {} {:gpu-texture-budget-bytes 32 :resource/retain-cpu? false})
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  cycle-rig)
        t1 (make-rgba-image 2 2 1 :resource/id :t1 :resource/revision 1)
        t2 (make-rgba-image 2 2 2 :resource/id :t2 :resource/revision 1)
        t3 (make-rgba-image 2 2 3 :resource/id :t3 :resource/revision 1)
        _ (terminal/put-frame! (:frames setup) [{:op/kind :draw/image :rect [0 0 4 4] :image/source t1}])
        s1 (cycle-rig setup)
        _ (terminal/put-frame! (:frames s1) [{:op/kind :draw/image :rect [0 0 4 4] :image/source t2}])
        s2 (cycle-rig s1)
        t1-id (get-in s2 [:r :static-textures [:id :t1 1] :texture-id])
        t1-view (get-in s2 [:r :static-textures [:id :t1 1] :view-id])]
    (is (= {:live-bytes 32 :pending-create-bytes 0 :quarantined-destroy-bytes 0 :reserved-bytes 0}
           (get-in s2 [:r :residency-buckets])))
    ;; Retire submissions 1 & 2 so T1 is unpinned.
    (let [[_ ev] (mock/retire-submission (:h s2) 2)
          _ (stream/append! (:events s2) ev)
          s2 (cycle-rig s2)
          _ (terminal/put-frame! (:frames s2) [{:op/kind :draw/image :rect [0 0 4 4] :image/source t3}])
          ;; Step renderer once (without stepping mock yet): should suspend in :awaiting-eviction
          ;; and emit ONLY child-view destroy for t1-view (NOT t1-id parent yet!).
          r-susp (renderer/step-until-blocked (:r s2))
          fx-after-susp (values (:effects s2))
          destroys-1 (filter #(= :wgpu/destroy-resource (:effect %)) fx-after-susp)]
      (is (some? (:awaiting-eviction r-susp)))
      (is (= 16 (get-in r-susp [:residency-buckets :quarantined-destroy-bytes])))
      (is (= 16 (get-in r-susp [:residency-buckets :reserved-bytes])))
      (is (= [t1-view] (mapv :res/id destroys-1))
          "Child view destroy is emitted strictly before parent texture destroy")
      ;; Now let mock process view destroy -> renderer emits parent destroy -> mock acks -> frame 3 submits!
      (let [s3 (settle-rig (assoc s2 :r r-susp))
            destroys-2 (filter #(= :wgpu/destroy-resource (:effect %)) (values (:effects s3)))]
        (is (= [t1-view t1-id] (mapv :res/id destroys-2))
            "Parent texture destroy follows child view destroy")
        (is (nil? (get-in s3 [:r :awaiting-eviction])))
        (is (= {:live-bytes 32 :pending-create-bytes 0 :quarantined-destroy-bytes 0 :reserved-bytes 0}
               (get-in s3 [:r :residency-buckets])))
        (is (nil? (get-in s3 [:r :static-textures [:id :t1 1]])))
        (is (some? (get-in s3 [:r :static-textures [:id :t3 1]])))))))


(deftest v10-phase2-pinned-lru-eviction-waits-for-retirement
  ;; Same 32B budget, but submission 1 (reading T1) is STILL IN FLIGHT when Frame 3 arrives.
  ;; Renderer must suspend without destroying T1 until :wgpu/submission-completed arrives.
  (let [setup (-> (layout2-rig-cfg {} {:gpu-texture-budget-bytes 32 :resource/retain-cpu? false})
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  cycle-rig)
        t1 (make-rgba-image 2 2 11 :resource/id :p1 :resource/revision 1)
        t2 (make-rgba-image 2 2 22 :resource/id :p2 :resource/revision 1)
        t3 (make-rgba-image 2 2 33 :resource/id :p3 :resource/revision 1)
        _ (terminal/put-frame! (:frames setup) [{:op/kind :draw/image :rect [0 0 4 4] :image/source t1}])
        s1 (cycle-rig setup)
        _ (terminal/put-frame! (:frames s1) [{:op/kind :draw/image :rect [0 0 4 4] :image/source t2}])
        s2 (cycle-rig s1)
        ;; Do NOT retire submission 1 or 2 yet!
        _ (terminal/put-frame! (:frames s2) [{:op/kind :draw/image :rect [0 0 4 4] :image/source t3}])
        s-wait (cycle-rig s2)
        destroys-while-pinned (filter #(= :wgpu/destroy-resource (:effect %)) (values (:effects s-wait)))]
    (is (some? (get-in s-wait [:r :awaiting-eviction])))
    (is (empty? destroys-while-pinned) "Pinned textures must not be destroyed before GPU retirement")
    (is (nil? (get-in s-wait [:r :static-textures [:id :p3 1]])))
    ;; Now retire submission 1 -> T1 unpins -> settle-rig evicts T1 and submits Frame 3!
    (let [[_ ev] (mock/retire-submission (:h s-wait) 1)
          _ (stream/append! (:events s-wait) ev)
          s3 (settle-rig s-wait)]
      (is (nil? (get-in s3 [:r :awaiting-eviction])))
      (is (some? (get-in s3 [:r :static-textures [:id :p3 1]])))
      (is (nil? (get-in s3 [:r :static-textures [:id :p1 1]]))))))


(deftest v10-phase2-per-draw-samplers-and-one-mip-view-clamping
  (let [bc7-mips [(b/frozen (repeat 16 0)) (b/frozen (repeat 16 0)) (b/frozen (repeat 16 0))]
        bc7-img {:format :bc7-rgba-unorm :width 4 :height 4 :mips bc7-mips :resource/id :bc7-tex :resource/revision 1}
        setup (-> (layout2-rig {:compression-features #{:texture-compression-bc}})
                  (assoc-in [:r :capabilities :compression/features] #{:texture-compression-bc})
                  (assoc-in [:h :capabilities :compression/features] #{:texture-compression-bc})
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  cycle-rig)
        frame [{:op/kind :draw/image :rect [0 0 16 16] :image/source bc7-img
                :texture/filter :nearest :texture/wrap :repeat :texture/mipmap false}
               {:op/kind :draw/image :rect [16 0 16 16] :image/source bc7-img
                :texture/filter :linear :texture/wrap :clamp :texture/mipmap true}]
        _ (terminal/put-frame! (:frames setup) frame)
        s1 (cycle-rig setup)
        tex-id (get-in s1 [:r :static-textures [:id :bc7-tex 1] :texture-id])
        full-view (get-in s1 [:r :texture-views [tex-id 0 3]])
        clamped-view (get-in s1 [:r :texture-views [tex-id 0 1]])
        samplers (get-in s1 [:r :sampler-ids])
        child-views (get-in s1 [:r :texture-ledger tex-id :child-views])]
    (is (pos? full-view))
    (is (pos? clamped-view))
    (is (not= full-view clamped-view) ":texture/mipmap false creates a distinct 1-mip clamped view")
    (is (contains? child-views full-view))
    (is (contains? child-views clamped-view))
    (is (= 2 (count samplers)) "Distinct filter/wrap/mipmap draws create distinct samplers")
    (is (contains? samplers [0 0 0 1]))
    (is (contains? samplers [1 1 1 0]))))


(deftest v10-phase2-atlas-lifecycle-and-write-texture-region
  ;; 1. Direct mock validation of :wgpu/write-texture-region
  (let [h0 (mock/initial-state {:write-texture-region false})
        [h1 evs1] (mock/handle-effect h0 {:effect :wgpu/write-texture-region :req/id 1 :device-epoch 1
                                          :res/id 1 :mip 0 :x 0 :y 0 :w 2 :h 2 :data-bytes (b/frozen (repeat 16 0))})
        ev1 (first evs1)]
    (is (= :wgpu/unsupported (:event ev1)))
    (is (= -8 (:code ev1)))
    (is (not (:poisoned? h1)) "Unsupported write-texture-region does not poison the device"))

  ;; 2. Full logical atlas lifecycle with arrival-time reader/writer ordering & FIFO patches
  (let [setup (-> (layout2-rig)
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  cycle-rig
                  (update :r renderer/handle-effect
                          {:effect :wgpu/create-atlas :device-epoch 1
                           :atlas/id :glyphs :atlas/generation 1
                           :width 8 :height 8 :format :rgba8 :mip-count 1})
                  cycle-rig)
        atlas-frame [{:op/kind :draw/image :rect [0 0 8 8] :image/source [:atlas :glyphs 1]}]]
    (is (= :ready (get-in setup [:r :atlases [:glyphs 1] :status])))
    (is (= :live (get-in setup [:r :texture-ledger (get-in setup [:r :atlases [:glyphs 1] :texture-id]) :bucket])))
    ;; Frame 1 reads [:atlas :glyphs 1] -> pins fenced reader seq 1.
    (terminal/put-frame! (:frames setup) atlas-frame)
    (let [s1 (cycle-rig setup)
          ;; Queue two region patches while reader seq 1 is still in flight.
          patch1 {:effect :wgpu/update-atlas-region :device-epoch 1
                  :atlas/id :glyphs :atlas/generation 1
                  :mip 0 :x 0 :y 0 :w 2 :h 2 :data-bytes (b/frozen (repeat 16 1))
                  :atlas/expected-revision 0}
          patch2 {:effect :wgpu/update-atlas-region :device-epoch 1
                  :atlas/id :glyphs :atlas/generation 1
                  :mip 0 :x 2 :y 0 :w 2 :h 2 :data-bytes (b/frozen (repeat 16 2))
                  :atlas/expected-revision 1}
          s2 (-> s1
                 (update :r renderer/handle-effect patch1)
                 (update :r renderer/handle-effect patch2)
                 cycle-rig)]
      (is (= :waiting-for-readers (get-in s2 [:r :atlases [:glyphs 1] :write-state]))
          "Patch 1 waits while fenced reader is in flight")
      (is (= 1 (count (get-in s2 [:r :atlases [:glyphs 1] :queued-patches])))
          "Patch 2 queues FIFO behind patch 1")
      (is (= :target-revision-mismatch
             (try (renderer/handle-effect (:r s2) patch1)
                  (catch #?(:cljd Object :clj Exception :cljs :default) ex
                    (:dao.postgraphics/reason (ex-data ex))))))
      (let [writing (renderer/handle-event (:r s2)
                                           {:event :wgpu/submission-completed
                                            :device-epoch 1 :submission-seq 1})]
        (is (= :write-in-flight (get-in writing [:atlases [:glyphs 1] :write-state])))
        (is (= :target-revision-mismatch
               (try (renderer/handle-effect writing patch2)
                    (catch #?(:cljd Object :clj Exception :cljs :default) ex
                      (:dao.postgraphics/reason (ex-data ex)))))))
      ;; Frame 2 arrives while writer holds claim -> suspends in :awaiting-atlas-write!
      (terminal/put-frame! (:frames s2) atlas-frame)
      (let [s-wait (cycle-rig s2)]
        (is (some? (get-in s-wait [:r :awaiting-atlas-write])))
        (is (empty? (filter #(= :wgpu/write-texture-region (:effect %)) (values (:effects s-wait)))))
        ;; Retire fenced reader seq 1 -> patch 1 writes -> patch 2 writes -> Frame 2 resumes & presents!
        (let [[_ ev] (mock/retire-submission (:h s-wait) 1)
              _ (stream/append! (:events s-wait) ev)
              s3 (settle-rig s-wait)
              writes (filter #(= :wgpu/write-texture-region (:effect %)) (values (:effects s3)))]
          (is (= 2 (count writes)) "Both FIFO patches execute in order after reader retires")
          (is (= [0 2] (mapv :x writes)))
          (is (= 2 (get-in s3 [:r :atlases [:glyphs 1] :committed-rev])))
          (is (= :idle (get-in s3 [:r :atlases [:glyphs 1] :write-state])))
          (is (nil? (get-in s3 [:r :awaiting-atlas-write])))
          ;; Device loss emits :wgpu/atlas-lost for active atlases.
          (stream/append! (:events s3) {:event :wgpu/device-lost :device-epoch 1})
          (let [lost (cycle-rig s3)]
            (is (some #(and (= :wgpu/atlas-lost (:event %))
                            (= :glyphs (:atlas/id %))
                            (= 1 (:atlas/generation %)))
                      (get-in lost [:r :atlas-events]))))))
      ;; Bad atlas patch params and out-of-range generation fail cleanly without losing atlas.
      (doseq [bad-req [(assoc patch1 :atlas/generation (inc b/max-id))
                       (assoc patch1 :mip 1)
                       (assoc patch1 :x 8 :w 2)
                       (assoc patch1 :w 0)
                       (assoc patch1 :data-bytes (b/frozen [1 2 3]))]]
        (is (= :validation-failure
               (:dao.postgraphics/reason (rejection-data #(renderer/handle-effect (:r s1) bad-req))))))
      (is (= :ready (get-in s1 [:r :atlases [:glyphs 1] :status])))
      (is (= 0 (get-in s1 [:r :atlases [:glyphs 1] :committed-rev]))))))


(deftest v10-transform-workload-reuses-sixteen-image-geometries
  (let [images (mapv (fn [i] (make-rgba-image 2 2 i :cache-key [:pan-zoom i])) (range 16))
        draws (mapv (fn [i image]
                      {:op/kind :draw/image :rect [i i (+ 8 i) 8]
                       :image/source image}) (range) images)
        frame (fn [i]
                (into [{:op/kind :transform/push :translate [(mod i 11) (mod i 17)]
                        :scale [(+ 1 (/ (mod i 13) 16)) (+ 1 (/ (mod i 19) 16))]}]
                      (conj draws {:op/kind :transform/pop})))
        initial (-> (layout2-rig)
                    (update :r renderer/handle-effect
                            (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                    cycle-rig)
        encode (fn [s i]
                 (renderer/encode-frame s (lower/lower-frame (frame i) config)
                                        {:surface/id :primary}))
        vertex-count (fn [effects]
                       (count (filter #(and (= :wgpu/create-buffer (:effect %)) (= 3 (:usage %))) effects)))
        [warm warm-effects] (encode (:r initial) 0)
        added (second (reduce (fn [[s n] i]
                                (let [[s effects] (encode s i)]
                                  [s (+ n (vertex-count effects))]))
                              [warm 0] (range 1 1001)))]
    (is (= 16 (vertex-count warm-effects)))
    (is (zero? added))))


(deftest v10-atlas-view-failure-keeps-parent-charged-until-destroy-ack
  (let [s (renderer/handle-effect (:r (layout2-rig))
                                  {:effect :wgpu/create-atlas :device-epoch 1
                                   :atlas/id :glyphs :atlas/generation 1
                                   :width 2 :height 2 :format :rgba8})
        [parent view] (:outbound-pending s)
        ack (fn [s e tag] (renderer/handle-event s {:event tag :device-epoch 1 :req/id (:req/id e)}))
        s (ack (assoc s :outbound-pending []) parent :wgpu/ok)
        failed (ack s view :wgpu/error)
        [destroy] (:outbound-pending failed)]
    (is (= 16 (get-in s [:residency-buckets :pending-create-bytes])))
    (is (= :lost (get-in failed [:atlases [:glyphs 1] :status])))
    (is (= [:wgpu/destroy-resource (:res/id parent)] ((juxt :effect :res/id) destroy)))
    (is (= 16 (get-in failed [:residency-buckets :quarantined-destroy-bytes])))
    (is (= 0 (get-in (ack failed destroy :wgpu/ok) [:residency-buckets :quarantined-destroy-bytes])))))


(deftest v10-eviction-suspended-frame-keeps-atlas-revision
  (let [setup (-> (layout2-rig-cfg {} {:gpu-texture-budget-bytes 32})
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  cycle-rig
                  (update :r renderer/handle-effect
                          {:effect :wgpu/create-atlas :device-epoch 1 :atlas/id :glyphs
                           :atlas/generation 1 :width 2 :height 2 :format :rgba8})
                  cycle-rig)
        draw (fn [source] {:op/kind :draw/image :rect [0 0 8 8] :image/source source})
        _ (terminal/put-frame! (:frames setup) [(draw (make-rgba-image 2 2 1))])
        first-frame (cycle-rig setup)
        [_ retired] (mock/retire-submission (:h first-frame) 1)
        _ (stream/append! (:events first-frame) retired)
        _ (terminal/put-frame! (:frames first-frame)
                               [(draw (make-rgba-image 2 2 2)) (draw [:atlas :glyphs 1])])
        suspended (renderer/step-until-blocked (:r first-frame))
        waiting (renderer/handle-effect suspended
                                        {:effect :wgpu/update-atlas-region :device-epoch 1
                                         :atlas/id :glyphs :atlas/generation 1
                                         :atlas/expected-revision 0 :x 0 :y 0 :w 2 :h 1
                                         :data-bytes (b/frozen (repeat 8 27))})
        resumed (settle-rig (assoc first-frame :r waiting))]
    (is (some? (:awaiting-eviction suspended)))
    (is (= :waiting-for-readers (get-in waiting [:atlases [:glyphs 1] :write-state])))
    (is (= 1 (get-in resumed [:r :terminal :presented-frame-id])))
    (is (= :waiting-for-readers (get-in resumed [:r :atlases [:glyphs 1] :write-state])))
    (let [[_ retired] (mock/retire-submission (:h resumed) 2)
          _ (stream/append! (:events resumed) retired)
          completed (settle-rig resumed)]
      (is (= 1 (get-in completed [:r :atlases [:glyphs 1] :committed-rev]))))))


(deftest v10-anonymous-texture-cache-keys-retain-only-digests
  (let [setup (-> (layout2-rig-cfg {} {:resource/retain-cpu? false})
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  cycle-rig)
        rgba (make-rgba-image 8 8 219)
        bc (compressed-image :bc7-rgba-unorm 16 16)
        _ (terminal/put-frame! (:frames setup)
                               (into (image-frame rgba) (image-frame bc)))
        state (:r (cycle-rig setup))
        entries (:static-textures state)
        cache-keys (set (keys entries))]
    (is (= 2 (count cache-keys)))
    (is (= cache-keys (into #{} (keep :cache-key) (vals (:texture-ledger state)))))
    (doseq [[k entry] entries]
      (is (every? #(= 32 (count %)) (if (= :compressed (first k)) (peek k) [(peek k)])))
      (is (empty? (select-keys entry [:bytes :mips]))))
    (is (zero? (get-in state [:residency :cpu-recovery-bytes])))))


(deftest v10-texture-acknowledgments-follow-their-own-surface
  (let [setup (-> (layout2-rig)
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :other {:width 64 :height 64}))
                  cycle-rig)
        events (:events setup)
        ack (fn [s effect tag]
              (stream/append! events (merge (select-keys effect [:req/id :surface/id])
                                            {:event tag :device-epoch 1
                                             :submission-seq 1 :disposition :rejected}))
              (renderer/step-until-blocked s))
        _ (terminal/put-frame! (:frames setup)
                               (image-frame (make-rgba-image 2 2 1 :cache-key :a)))
        _ (terminal/put-frame! (:frames setup)
                               {:surface/id :other
                                :frame (image-frame (make-rgba-image 2 2 2 :cache-key :b))})
        pending (nth (iterate renderer/step-until-blocked (:r setup)) 2)
        fx (values (:effects setup))
        [a b] (filter #(= :wgpu/create-texture (:effect %)) fx)
        [submit-a] (filter #(= :wgpu/submit-frame (:effect %)) fx)
        upload-effects (fn [e]
                         (filter #(and (#{:wgpu/create-texture :wgpu/write-texture :wgpu/create-texture-view}
                                        (:effect %))
                                       (= (:res/id e) (or (:texture-id %) (:res/id %)))) fx))
        bucket (fn [s e] (get-in s [:texture-ledger (:res/id e) :bucket]))
        a-created (ack pending a :wgpu/ok)
        submitted (ack a-created submit-a :wgpu/frame-submitted)
        a-final (reduce #(ack %1 %2 :wgpu/ok) submitted (rest (upload-effects a)))
        b-final (reduce #(ack %1 %2 :wgpu/error) a-final (upload-effects b))]
    (is (= [:pending-create :pending-create] (mapv #(bucket pending %) [a b])))
    (is (= [:pending-create :pending-create] (mapv #(bucket a-created %) [a b])))
    (is (= [:pending-create :pending-create] (mapv #(bucket submitted %) [a b])))
    (is (= [:live :pending-create] (mapv #(bucket a-final %) [a b])))
    (is (= [:live nil] (mapv #(bucket b-final %) [a b])))
    (is (empty? (:pending-texture-reqs b-final)))))


(deftest v10-pre-submit-rollback-order-independent-recovery
  ;; Texture-write failure followed by sampler failure in the same frame must
  ;; still wipe non-texture caches so the next frame presents cleanly.
  (let [setup (-> (layout2-rig)
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  cycle-rig)
        img (make-rgba-image 2 2 55 :resource/id :rb-img :resource/revision 1)
        frame [{:op/kind :draw/image :rect [0 0 8 8] :image/source img
                :texture/filter :nearest :texture/wrap :repeat}]
        _ (terminal/put-frame! (:frames setup) frame)
        r-pending (renderer/step-until-blocked (:r setup))
        fx (values (:effects setup))
        write-req (:req/id (first (filter #(= :wgpu/write-texture (:effect %)) fx)))
        samp-req (:req/id (first (filter #(= :wgpu/create-sampler (:effect %)) fx)))
        failed (settle-rig (assoc setup :r r-pending :h (assoc (:h setup) :fail {write-req -7 samp-req -7})))]
    (is (nil? (get-in failed [:r :terminal :presented-frame-id])))
    (is (= 1 (count (filter #(= :dao.terminal/frame-skipped (:message/kind %)) (values (:signals failed))))))
    (is (empty? (get-in failed [:r :sampler-ids])))
    (is (empty? (get-in failed [:r :pipeline-ids])))
    (is (empty? (get-in failed [:r :static-buffers])))
    (is (empty? (get-in failed [:r :geometry-cache])))
    (is (empty? (get-in failed [:r :texture-views])))
    (is (empty? (get-in failed [:r :failed-frames])))
    (is (= {:live-bytes 0 :pending-create-bytes 0 :quarantined-destroy-bytes 0 :reserved-bytes 0}
           (get-in failed [:r :residency-buckets])))
    (terminal/put-frame! (:frames failed) frame)
    (let [recovered (cycle-rig (assoc-in failed [:h :fail] {}))]
      (is (= 0 (get-in recovered [:r :terminal :presented-frame-id])))
      (is (some #(= :wgpu/frame-presented (:event %)) (values (:events recovered)))))))


(deftest v10-clamp-view-failure-and-recovery
  ;; 1-mip clamp view creation failure must not pollute :texture-views or
  ;; ledger :child-views, and the next frame requesting the clamp view presents cleanly.
  (let [bc7-mips [(b/frozen (repeat 16 0)) (b/frozen (repeat 16 0)) (b/frozen (repeat 16 0))]
        bc7-img {:format :bc7-rgba-unorm :width 4 :height 4 :mips bc7-mips
                 :resource/id :clamp-bc7 :resource/revision 1}
        setup (-> (layout2-rig {:compression-features #{:texture-compression-bc}})
                  (assoc-in [:r :capabilities :compression/features] #{:texture-compression-bc})
                  (assoc-in [:h :capabilities :compression/features] #{:texture-compression-bc})
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  cycle-rig)
        full-frame [{:op/kind :draw/image :rect [0 0 16 16] :image/source bc7-img
                     :texture/mipmap true}]
        clamped-frame [{:op/kind :draw/image :rect [0 0 16 16] :image/source bc7-img
                        :texture/mipmap false}]
        _ (terminal/put-frame! (:frames setup) full-frame)
        warm (cycle-rig setup)
        tex-id (get-in warm [:r :static-textures [:id :clamp-bc7 1] :texture-id])
        full-view (get-in warm [:r :static-textures [:id :clamp-bc7 1] :view-id])]
    (is (= 0 (get-in warm [:r :terminal :presented-frame-id])))
    (is (= #{full-view} (get-in warm [:r :texture-ledger tex-id :child-views])))
    (terminal/put-frame! (:frames warm) clamped-frame)
    (let [failed (cycle-rig (assoc-in warm [:h :fail] {:wgpu/create-texture-view -7}))]
      (is (= 0 (get-in failed [:r :terminal :presented-frame-id])))
      (is (nil? (get-in failed [:r :texture-views [tex-id 0 1]])))
      (is (= #{full-view} (get-in failed [:r :texture-ledger tex-id :child-views])))
      (is (empty? (get-in failed [:r :pending-view-creates])))
      (is (empty? (get-in failed [:r :failed-frames])))
      (terminal/put-frame! (:frames failed) clamped-frame)
      (let [recovered (cycle-rig (assoc-in failed [:h :fail] {}))
            clamped-view (get-in recovered [:r :texture-views [tex-id 0 1]])]
        (is (= 1 (get-in recovered [:r :terminal :presented-frame-id])))
        (is (pos? clamped-view))
        (is (not= full-view clamped-view))
        (is (= #{full-view clamped-view}
               (get-in recovered [:r :texture-ledger tex-id :child-views])))))))


(deftest v10-target-class-ledger-debits-and-budget-recovery
  ;; Persistent target create -> destroy -> budget ledger assertion, plus
  ;; lifecycle create failure, :target-pool rollback, and XR detach debits.
  (let [setup (-> (layout2-rig-cfg {} {:gpu-texture-budget-bytes 48 :resource/retain-cpu? false})
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  cycle-rig)
        pt-req {:effect :wgpu/create-persistent-target :device-epoch 1
                :target/id :cache/rt :width 2 :height 2 :format :rgba8}
        pt-destroy {:effect :wgpu/destroy-persistent-target :device-epoch 1 :target/id :cache/rt}
        created (cycle-rig (update setup :r renderer/handle-effect pt-req))
        t1 (make-rgba-image 2 2 1 :resource/id :pt-t1 :resource/revision 1)
        t2 (make-rgba-image 4 2 2 :resource/id :pt-t2 :resource/revision 1)]
    ;; 2x2 RGBA8 persistent target = 16B color + 16B depth = 32B :live-bytes.
    (is (= 32 (get-in created [:r :residency-buckets :live-bytes])))
    (terminal/put-frame! (:frames created) (image-frame t1))
    (let [with-t1 (cycle-rig created)
          destroying (update with-t1 :r renderer/handle-effect pt-destroy)
          destroyed (cycle-rig destroying)]
      (is (= 48 (get-in with-t1 [:r :residency-buckets :live-bytes])))
      (is (= 16 (get-in destroying [:r :residency-buckets :live-bytes])))
      (is (= 32 (get-in destroying [:r :residency-buckets :quarantined-destroy-bytes])))
      (is (= {:live-bytes 16 :pending-create-bytes 0 :quarantined-destroy-bytes 0 :reserved-bytes 0}
             (get-in destroyed [:r :residency-buckets])))
      ;; Freed 32B allows uploading 32B T2 within the 48B budget.
      (terminal/put-frame! (:frames destroyed) (image-frame t2))
      (let [after-t2 (cycle-rig destroyed)]
        (is (= 1 (get-in after-t2 [:r :terminal :presented-frame-id])))
        (is (= 48 (get-in after-t2 [:r :residency-buckets :live-bytes])))
        ;; Lifecycle create failure debits target-class bytes completely.
        (let [bad-pt (cycle-rig (assoc-in (update after-t2 :r renderer/handle-effect
                                                  (assoc pt-req :target/id :cache/bad))
                                          [:h :fail] {:wgpu/create-texture -7}))]
          (is (nil? (get-in bad-pt [:r :persistent-targets :cache/bad])))
          (is (empty? (get-in bad-pt [:r :pending-target-creates])))
          (is (= 48 (get-in bad-pt [:r :residency-buckets :live-bytes])))))))

  ;; :target-pool entries dropped by pre-submit rollback debit ledger and destroy GPU resources.
  (let [setup (-> (layout2-rig)
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  cycle-rig)
        off-empty [{:op/kind :target/push :target/id :off :target/width 2 :target/height 2}
                   {:op/kind :target/pop}]
        off-rect [{:op/kind :target/push :target/id :off :target/width 2 :target/height 2}
                  rect {:op/kind :target/pop}]
        _ (terminal/put-frame! (:frames setup) off-empty)
        warm (cycle-rig setup)
        _ (is (= 32 (get-in warm [:r :residency-buckets :live-bytes])))
        _ (terminal/put-frame! (:frames warm) off-rect)
        failed (settle-rig (assoc-in warm [:h :fail] {:wgpu/create-pipeline -7}))]
    (is (empty? (get-in failed [:r :target-pool])))
    (is (= 0 (get-in failed [:r :residency-buckets :live-bytes])))
    (is (= 0 (get-in failed [:r :residency-buckets :quarantined-destroy-bytes])))
    (is (empty? (filter #{:texture :view} (map :kind (vals (get-in failed [:h :resources])))))))

  ;; detach-xr-surface debits XR-owned :target-pool textures.
  (let [attached (cycle-rig (update (layout2-rig) :r renderer/handle-effect xr-attach))
        session (get-in attached [:h :surfaces :stereo :xr/session-epoch])
        begin (mock/xr-frame-begin (:h attached) :stereo
                                   {:xr/frame-seq 1 :xr/eyes xr-views :xr/should-render? true})
        _ (stream/append! (:events attached) begin)
        _ (terminal/put-frame! (:frames attached)
                               {:surface/id :stereo :xr/session-epoch session :xr/frame-seq 1
                                :frame [{:op/kind :target/push :target/id :xr-panel
                                         :target/width 2 :target/height 2}
                                        rect {:op/kind :target/pop}
                                        {:op/kind :xr/eye-begin :xr/eye :left} rect {:op/kind :xr/eye-end}
                                        {:op/kind :xr/eye-begin :xr/eye :right} rect {:op/kind :xr/eye-end}]})
        rendered (cycle-rig attached)
        _ (is (= 32 (get-in rendered [:r :residency-buckets :live-bytes])))
        detached (cycle-rig (update rendered :r renderer/handle-effect
                                    (surface-request :xr/detach-session :stereo
                                                     {:xr/session-epoch session})))]
    (is (empty? (get-in detached [:r :target-pool])))
    (is (= {:live-bytes 0 :pending-create-bytes 0 :quarantined-destroy-bytes 0 :reserved-bytes 0}
           (get-in detached [:r :residency-buckets])))
    (is (empty? (filter #{:texture :view} (map :kind (vals (get-in detached [:h :resources]))))))))


(deftest v10-phase2-writer-initiated-unfenced-drain
  (let [setup (-> (layout2-rig {:gpu-completion-events false :blocking-drain true})
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  cycle-rig
                  (update :r renderer/handle-effect
                          {:effect :wgpu/create-atlas :device-epoch 1
                           :atlas/id :glyphs :atlas/generation 1
                           :width 8 :height 8 :format :rgba8 :mip-count 1})
                  cycle-rig)
        atlas-frame [{:op/kind :draw/image :rect [0 0 8 8] :image/source [:atlas :glyphs 1]}]
        patch1 {:effect :wgpu/update-atlas-region :device-epoch 1
                :atlas/id :glyphs :atlas/generation 1
                :mip 0 :x 0 :y 0 :w 2 :h 2 :data-bytes (b/frozen (repeat 16 1))
                :atlas/expected-revision 0}
        patch2 {:effect :wgpu/update-atlas-region :device-epoch 1
                :atlas/id :glyphs :atlas/generation 1
                :mip 0 :x 2 :y 0 :w 2 :h 2 :data-bytes (b/frozen (repeat 16 2))
                :atlas/expected-revision 1}]
    ;; 1. Unfenced frame reads atlas -> patch arrives -> dispatch-atlas-write-if-ready initiates drain.
    (terminal/put-frame! (:frames setup) atlas-frame)
    (let [s1 (cycle-rig setup)
          _ (is (= 1 (count (get-in s1 [:r :in-flight-unfenced]))))
          _ (is (seq (get-in s1 [:r :atlas-readers [:glyphs 1 :unfenced]])))
          r-draining (renderer/handle-effect (:r s1) patch1)]
      (is (some? (:awaiting-drain r-draining)))
      (is (= :waiting-for-readers (get-in r-draining [:atlases [:glyphs 1] :write-state])))
      (is (some #(= :wgpu/poll (:effect %)) (:outbound-pending r-draining)))
      (is (not-any? #(= :wgpu/write-texture-region (:effect %)) (:outbound-pending r-draining)))
      (let [s2 (settle-rig (assoc s1 :r r-draining))]
        (is (nil? (get-in s2 [:r :awaiting-drain])))
        (is (empty? (get-in s2 [:r :in-flight-unfenced])))
        (is (= 1 (get-in s2 [:r :atlases [:glyphs 1] :committed-rev])))
        (is (= :idle (get-in s2 [:r :atlases [:glyphs 1] :write-state])))
        ;; 2. Pending reader + patch -> :wgpu/frame-submitted promotes to :unfenced -> drain -> write.
        (terminal/put-frame! (:frames s2) atlas-frame)
        (let [r-pending (renderer/step-until-blocked (:r s2))
              r-patched (renderer/handle-effect r-pending patch2)
              _ (is (nil? (:awaiting-drain r-patched)))
              h-submitted (mock/step-until-blocked (:h s2))
              r-draining-2 (renderer/step-until-blocked r-patched)]
          (is (some? (:awaiting-drain r-draining-2)))
          (is (= :waiting-for-readers (get-in r-draining-2 [:atlases [:glyphs 1] :write-state])))
          (let [s3 (settle-rig (assoc s2 :r r-draining-2 :h h-submitted))]
            (is (= 2 (get-in s3 [:r :atlases [:glyphs 1] :committed-rev])))
            (is (= :idle (get-in s3 [:r :atlases [:glyphs 1] :write-state])))))))))


(deftest v10-phase2-destroy-failure-orders-and-buckets
  (let [prepare (fn []
                  (let [setup (-> (layout2-rig-cfg {} {:gpu-texture-budget-bytes 32 :resource/retain-cpu? false})
                                  (update :r renderer/handle-effect
                                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                                  cycle-rig)
                        t1 (make-rgba-image 2 2 1 :resource/id :df-1 :resource/revision 1)
                        t2 (make-rgba-image 2 2 2 :resource/id :df-2 :resource/revision 1)
                        t3 (make-rgba-image 2 2 3 :resource/id :df-3 :resource/revision 1)]
                    (terminal/put-frame! (:frames setup) (image-frame t1))
                    (let [r-p1 (renderer/step-until-blocked (:r setup))]
                      ;; Pending create bucket check before mock ack.
                      (is (= {:live-bytes 0 :pending-create-bytes 16 :quarantined-destroy-bytes 0 :reserved-bytes 0}
                             (:residency-buckets r-p1)))
                      (let [s1 (cycle-rig (assoc setup :r r-p1))
                            _ (terminal/put-frame! (:frames s1) (image-frame t2))
                            s2 (cycle-rig s1)
                            [_ ev] (mock/retire-submission (:h s2) 2)
                            _ (stream/append! (:events s2) ev)
                            s2 (cycle-rig s2)]
                        (is (= {:live-bytes 32 :pending-create-bytes 0 :quarantined-destroy-bytes 0 :reserved-bytes 0}
                               (get-in s2 [:r :residency-buckets])))
                        (terminal/put-frame! (:frames s2) (image-frame t3))
                        (let [r-susp (renderer/step-until-blocked (:r s2))
                              view-destroy (last (filter #(= :wgpu/destroy-resource (:effect %))
                                                         (values (:effects s2))))]
                          {:rig s2 :r-susp r-susp :view-destroy view-destroy})))))
        ;; Order 1: child-view-fail
        {:keys [rig r-susp view-destroy]} (prepare)
        _ (is (= {:live-bytes 16 :pending-create-bytes 0 :quarantined-destroy-bytes 16 :reserved-bytes 16}
                 (:residency-buckets r-susp)))
        r-view-err (renderer/handle-event r-susp {:event :wgpu/error :device-epoch 1
                                                  :req/id (:req/id view-destroy) :code -7})
        _ (is (true? (get-in r-view-err [:awaiting-eviction :failed?])))
        s-child-fail (cycle-rig (assoc rig :r r-view-err))]
    (is (nil? (get-in s-child-fail [:r :awaiting-eviction])))
    (is (= {:live-bytes 16 :pending-create-bytes 0 :quarantined-destroy-bytes 16 :reserved-bytes 0}
           (get-in s-child-fail [:r :residency-buckets])))
    (is (= :wgpu/error (:reason (last (values (:signals s-child-fail))))))
    ;; Order 2: parent-destroy-fail
    (let [{:keys [rig r-susp]} (prepare)
          h-view-ok (mock/step-until-blocked (:h rig))
          r-parent-pending (renderer/step-until-blocked r-susp)
          parent-destroy (last (filter #(= :wgpu/destroy-resource (:effect %))
                                       (values (:effects rig))))
          r-parent-err (renderer/handle-event r-parent-pending
                                              {:event :wgpu/error :device-epoch 1
                                               :req/id (:req/id parent-destroy) :code -7})]
      (is (= {:live-bytes 16 :pending-create-bytes 0 :quarantined-destroy-bytes 16 :reserved-bytes 16}
             (:residency-buckets r-parent-pending)))
      (is (true? (get-in r-parent-err [:awaiting-eviction :failed?])))
      (let [s-parent-fail (cycle-rig (assoc rig :r r-parent-err :h h-view-ok))]
        (is (nil? (get-in s-parent-fail [:r :awaiting-eviction])))
        (is (= {:live-bytes 16 :pending-create-bytes 0 :quarantined-destroy-bytes 16 :reserved-bytes 0}
               (get-in s-parent-fail [:r :residency-buckets])))
        (is (= :wgpu/error (:reason (last (values (:signals s-parent-fail))))))))))


(deftest v10-phase2-detach-during-eviction-and-duplicate-atlas-patch
  ;; 1. Surface detach during :awaiting-eviction releases reservation & admission reader.
  (let [setup (-> (layout2-rig-cfg {} {:gpu-texture-budget-bytes 48 :resource/retain-cpu? false})
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :secondary {:width 64 :height 64}))
                  cycle-rig
                  (update :r renderer/handle-effect
                          {:effect :wgpu/create-atlas :device-epoch 1 :atlas/id :glyphs
                           :atlas/generation 1 :width 2 :height 2 :format :rgba8})
                  cycle-rig)
        t1 (make-rgba-image 2 2 1 :resource/id :det-1 :resource/revision 1)
        t2 (make-rgba-image 2 2 2 :resource/id :det-2 :resource/revision 1)
        t3 (make-rgba-image 2 2 3 :resource/id :det-3 :resource/revision 1)]
    (terminal/put-frame! (:frames setup) (image-frame t1))
    (let [s1 (cycle-rig setup)
          _ (terminal/put-frame! (:frames s1) (image-frame t2))
          s2 (cycle-rig s1)
          [_ ev] (mock/retire-submission (:h s2) 2)
          _ (stream/append! (:events s2) ev)
          s2 (cycle-rig s2)]
      (terminal/put-frame! (:frames s2)
                           {:surface/id :secondary
                            :frame (into (image-frame t3) (image-frame [:atlas :glyphs 1]))})
      (let [r-susp (renderer/step-until-blocked (:r s2))
            _ (is (some? (:awaiting-eviction r-susp)))
            _ (is (= 16 (get-in r-susp [:residency-buckets :reserved-bytes])))
            _ (is (contains? (get-in r-susp [:atlas-readers [:glyphs 1 :admission]]) :eviction))
            r-detached (renderer/handle-effect r-susp (surface-request :wgpu/detach-surface :secondary {}))]
        (is (nil? (:awaiting-eviction r-detached)))
        (is (= 0 (get-in r-detached [:residency-buckets :reserved-bytes])))
        (is (empty? (get-in r-detached [:atlas-readers [:glyphs 1 :admission]]))))))

  ;; 2. Already-committed duplicate atlas patch is a no-op.
  (let [setup (-> (layout2-rig)
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  cycle-rig
                  (update :r renderer/handle-effect
                          {:effect :wgpu/create-atlas :device-epoch 1 :atlas/id :dup
                           :atlas/generation 1 :width 4 :height 4 :format :rgba8})
                  cycle-rig)
        patch {:effect :wgpu/update-atlas-region :device-epoch 1
               :atlas/id :dup :atlas/generation 1 :mip 0 :x 0 :y 0 :w 2 :h 2
               :data-bytes (b/frozen (repeat 16 7)) :atlas/expected-revision 0}
        committed (settle-rig (update setup :r renderer/handle-effect patch))
        after-dup (renderer/handle-effect (:r committed) patch)]
    (is (= 1 (get-in committed [:r :atlases [:dup 1] :committed-rev])))
    (is (= (:r committed) after-dup))))


(deftest v10-phase2-two-surface-pinning-competition-and-non-evictable-target
  (let [setup (-> (layout2-rig-cfg {} {:gpu-texture-budget-bytes 64 :resource/retain-cpu? false})
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :secondary {:width 64 :height 64}))
                  cycle-rig
                  (update :r renderer/handle-effect
                          {:effect :wgpu/create-persistent-target :device-epoch 1
                           :target/id :cache/rt :width 2 :height 2 :format :rgba8})
                  cycle-rig)
        t1 (make-rgba-image 2 2 1 :resource/id :ts-1 :resource/revision 1)
        t2 (make-rgba-image 2 2 2 :resource/id :ts-2 :resource/revision 1)
        t3 (make-rgba-image 2 2 3 :resource/id :ts-3 :resource/revision 1)
        t4 (make-rgba-image 2 2 4 :resource/id :ts-4 :resource/revision 1)
        t5 (make-rgba-image 4 3 5 :resource/id :ts-5 :resource/revision 1)]
    ;; 32B non-evictable target + 16B T1 (pinned by :primary seq 1) + 16B T2 (pinned by :secondary seq 2) = 64B.
    (terminal/put-frame! (:frames setup) (image-frame t1))
    (let [s1 (cycle-rig setup)
          _ (terminal/put-frame! (:frames s1) {:surface/id :secondary :frame (image-frame t2)})
          s2 (cycle-rig s1)]
      (is (= 64 (get-in s2 [:r :residency-buckets :live-bytes])))
      ;; Both :primary (T3) and :secondary (T4) queue behind eviction while T1 and T2 are pinned.
      (terminal/put-frame! (:frames s2) (image-frame t3))
      (terminal/put-frame! (:frames s2) {:surface/id :secondary :frame (image-frame t4)})
      (let [waiting (cycle-rig s2)]
        (is (= :primary (get-in waiting [:r :awaiting-eviction :surface/id])))
        (is (empty? (filter #(= :wgpu/destroy-resource (:effect %)) (values (:effects waiting)))))
        ;; Retire seq 1 (:primary): T1 unpins while T2 remains pinned by :secondary.
        ;; :primary's reservation guarantees T3 wins T1's freed 16B ahead of :secondary's T4.
        (let [[_ ev1] (mock/retire-submission (:h waiting) 1)
              _ (stream/append! (:events waiting) ev1)
              s3 (settle-rig waiting)]
          (is (some? (get-in s3 [:r :static-textures [:id :ts-3 1]])))
          (is (nil? (get-in s3 [:r :static-textures [:id :ts-1 1]])))
          (is (some? (get-in s3 [:r :static-textures [:id :ts-2 1]])))
          (is (= :secondary (get-in s3 [:r :awaiting-eviction :surface/id])))
          ;; Retire seq 2 (:secondary): T2 unpins & evicts, T4 admits; :cache/rt stays untouched.
          (let [[_ ev2] (mock/retire-submission (:h s3) 2)
                _ (stream/append! (:events s3) ev2)
                s4 (settle-rig s3)]
            (is (nil? (get-in s4 [:r :awaiting-eviction])))
            (is (some? (get-in s4 [:r :static-textures [:id :ts-4 1]])))
            (is (contains? (get-in s4 [:r :persistent-targets]) :cache/rt))
            ;; Frame needing 48B refuses with :wgpu/resource-budget-exceeded because 32B target is non-evictable.
            (terminal/put-frame! (:frames s4) (image-frame t5))
            (let [rejected (cycle-rig s4)
                  sig (last (filter #(= :dao.terminal/rejection (:message/kind %)) (values (:signals rejected))))]
              (is (= :wgpu/resource-budget-exceeded (:reason sig)))
              (is (contains? (get-in rejected [:r :persistent-targets]) :cache/rt)))))))))


(deftest v10-phase3-draw-mesh-2d-u16-padding-u32-and-empty-noop
  (let [setup (-> (layout2-rig-cfg {} {:resource/retain-cpu? false})
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  cycle-rig)
        single-tri [{:op/kind :draw/mesh-2d
                     :vertices [[0 0] [20 0] [0 20]]
                     :indices [[0 1 2]]
                     :color [1 0 0 1]
                     :resource/id :tri-2d
                     :resource/revision 1}]
        _ (terminal/put-frame! (:frames setup) single-tri)
        s1 (cycle-rig setup)
        fx1 (values (:effects s1))
        recs1 (submit-records s1)
        idx-rec (first (filter #(= :index (:op %)) recs1))
        draw-rec (first (filter #(= :draw-indexed (:op %)) recs1))
        idx-write (first (filter #(and (= :wgpu/write-buffer (:effect %))
                                       (= (:buffer-id idx-rec) (:res/id %)))
                                 fx1))]
    (is (= 0 (get-in s1 [:r :terminal :presented-frame-id])))
    (is (= 0 (:fmt idx-rec)) "Single triangle (3 vertices <= 65535) uses Uint16")
    (is (= 3 (:index-count draw-rec)) "Logical index count stays 3")
    (is (= 8 (bytes/length (:data-bytes idx-write)))
        "Odd Uint16 index upload pads 6 bytes with 2 trailing zero bytes to 8 bytes")
    (is (= [0 0 1 0 2 0 0 0] (bytes/to-vector (:data-bytes idx-write))))
    (is (every? #(nil? (:bytes %)) (vals (get-in s1 [:r :static-buffers]))))
    (is (some #(and (vector? %) (= :vertex (first %)) (= :packed12f (nth % 2)))
              (keys (get-in s1 [:r :static-buffers]))))
    (is (some #(and (vector? %) (= :index (first %)) (= :u16 (nth % 2)))
              (keys (get-in s1 [:r :static-buffers]))))
    ;; Empty vertices / indices are clean no-ops with zero GPU allocations or draws.
    (let [before-fx (count fx1)
          _ (terminal/put-frame! (:frames s1) [{:op/kind :draw/mesh-2d :vertices [] :indices []}
                                               {:op/kind :draw/mesh-2d :vertices [[0 0] [1 0] [0 1]] :indices []}])
          s2 (cycle-rig s1)
          recs2 (submit-records s2)
          new-fx (drop before-fx (values (:effects s2)))]
      (is (= 1 (get-in s2 [:r :terminal :presented-frame-id])))
      (is (empty? (filter #(#{:draw :draw-indexed} (:op %)) recs2)))
      (is (not-any? #(= :wgpu/create-buffer (:effect %)) new-fx)))
    ;; 65535 (Uint16 max boundary) stays Uint16 while 65536 switches to Uint32 (format = 1).
    (let [verts-65535 (vec (repeat 65535 [0.0 0.0]))
          _ (terminal/put-frame! (:frames s1) [{:op/kind :draw/mesh-2d
                                                :vertices verts-65535
                                                :indices [[0 1 65534]]
                                                :color [1 1 0 1]
                                                :resource/id :boundary-u16
                                                :resource/revision 1}])
          s-u16 (cycle-rig s1)
          recs-u16 (submit-records s-u16)
          idx-u16 (first (filter #(= :index (:op %)) recs-u16))
          verts-65536 (vec (repeat 65536 [0.0 0.0]))
          _ (terminal/put-frame! (:frames s-u16) [{:op/kind :draw/mesh-2d
                                                   :vertices verts-65536
                                                   :indices [[0 1 65535]]
                                                   :color [0 1 0 1]
                                                   :resource/id :big-2d
                                                   :resource/revision 1}])
          s3 (cycle-rig s-u16)
          recs3 (submit-records s3)
          idx3 (first (filter #(= :index (:op %)) recs3))]
      (is (= 0 (:fmt idx-u16)) "65535 vertices still fit in Uint16 (format = 0)")
      (is (= 1 (:fmt idx3)) "65536 vertices switch to Uint32 (format = 1)")
      (is (= 3 (:index-count (first (filter #(= :draw-indexed (:op %)) recs3)))))
      (is (some #(and (vector? %) (= :index (first %)) (= :u16 (nth % 2)))
                (keys (get-in s-u16 [:r :static-buffers]))))
      (is (some #(and (vector? %) (= :index (first %)) (= :u32 (nth % 2)))
                (keys (get-in s3 [:r :static-buffers])))))))


(deftest v10-phase3-gpu-instancing-quantization-and-chunking
  ;; Negotiate small storage binding limit: max_storage_buffer_binding_size = 144 -> capacity = 2/chunk.
  ;; Alignment = 256 -> chunk 0 at offset 0 (count 2), chunk 1 at offset 256 (count 1).
  (let [setup (-> (layout2-rig {:max_storage_buffer_binding_size 144
                                :min_storage_buffer_offset_alignment 256})
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  cycle-rig)
        img (make-rgba-image 2 2 255 :resource/id :inst-tex :resource/revision 1)
        instances [{:pos-scale [1 2 1 1] :uv-rect [0 0 1 1] :rotation 0.0 :color [0.5 0.0 1.0 0.5]}
                   {:pos-scale [10 20 2 2] :uv-rect [0 0 1 1] :rotation 0.25 :color [0.0 1.0 0.0 1.0]}
                   {:pos-scale [33 44 1.5 2.5] :uv-rect [0.25 0.5 0.5 0.5] :rotation 0.5 :color [0.25 0.5 0.75 1.0]}]
        _ (terminal/put-frame! (:frames setup)
                               [{:op/kind :draw/image :rect [0 0 8 8] :image/source img
                                 :instances instances}])
        s1 (cycle-rig setup)
        fx1 (values (:effects s1))
        recs1 (submit-records s1)
        lights-recs (filterv #(= :lights (:op %)) recs1)
        draw-recs (filterv #(= :draw (:op %)) recs1)
        inst-buf-id (:buffer-id (first lights-recs))
        inst-write (first (filter #(and (= :wgpu/write-buffer (:effect %))
                                        (= inst-buf-id (:res/id %)))
                                  fx1))
        raw (bytes/to-vector (:data-bytes inst-write))
        chunk0-hdr-count (b/read-uint (:data-bytes inst-write) 0 4)
        ;; In chunk 0, instance 0 starts at offset 48, color_rgba8 at offset 48 + 36 = 84.
        q0-rgba (subvec raw 84 88)
        ;; Chunk 1 starts at offset 256: 48B header (count=1) + 48B instance 2 (color at 256+48+36 = 340).
        chunk1-hdr-count (b/read-uint (:data-bytes inst-write) 256 4)
        q2-rgba (subvec raw 340 344)]
    (is (= 0 (get-in s1 [:r :terminal :presented-frame-id])))
    (is (= #{4} (set (for [e fx1 :when (= :wgpu/create-pipeline (:effect e))]
                       (:kind (b/decode-cfg (:cfg-bytes e) :layout-2))))))
    (is (= [{:offset 0 :count 2} {:offset 256 :count 1}]
           (mapv #(select-keys % [:offset :count]) lights-recs)))
    (is (= [2 1] (mapv :instance-count draw-recs)))
    (is (= 2 chunk0-hdr-count))
    (is (= 1 chunk1-hdr-count))
    (is (= [128 0 255 128] q0-rgba) "Round-half-up 0.5 -> 128 packed LE into u32 color_rgba8")
    (is (= [64 128 191 255] q2-rgba))
    (is (some #(= [:instances 17] (subvec % 0 2))
              (keys (get-in s1 [:r :transient-buffers]))))
    (is (not-any? #(= :storage (first %)) (keys (get-in s1 [:r :static-buffers]))))
    ;; Untextured instanced :draw/mesh-2d binds placeholder + op 10 + draw-indexed.
    (terminal/put-frame! (:frames s1)
                         [{:op/kind :draw/mesh-2d
                           :vertices [[0 0] [4 0] [0 4]]
                           :indices [[0 1 2]]
                           :instances instances}])
    (let [s2 (cycle-rig s1)
          recs2 (submit-records s2)
          di (filterv #(= :draw-indexed (:op %)) recs2)
          l2 (filterv #(= :lights (:op %)) recs2)]
      (is (= 1 (get-in s2 [:r :terminal :presented-frame-id])))
      (is (= [2 1] (mapv :instance-count di)))
      (is (= [0 256] (mapv :offset l2))))
    ;; Empty :instances [] is a valid no-op.
    (terminal/put-frame! (:frames s1) [{:op/kind :draw/image :rect [0 0 8 8] :image/source img :instances []}])
    (let [s3 (cycle-rig s1)
          recs3 (submit-records s3)]
      (is (empty? (filter #(#{:draw :draw-indexed} (:op %)) recs3))))))


(deftest v10-phase3-sequence-planned-stencil-clipping-and-minor-retire-fix
  ;; 1. Depth-preserving 3D -> offscreen -> nested stencil-clipped 2D -> 3D on :default & :secondary & 4x MSAA.
  (let [setup (-> (layout2-rig)
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
                  (update :r renderer/handle-effect
                          (surface-request :wgpu/attach-surface :secondary {:width 64 :height 64}))
                  (update :r renderer/handle-effect (assoc external-import :native/handle 1234))
                  (update :r renderer/handle-effect
                          {:effect :wgpu/create-persistent-target :device-epoch 1
                           :target/id :msaa/resolve :width 32 :height 32 :format :rgba8})
                  cycle-rig)
        _ (terminal/put-frame! (:frames setup)
                               [{:op/kind :target/push :target/id :msaa/resolve :target/persistent? true
                                 :target/load :clear :target/next-revision 1}
                                {:op/kind :target/pop}])
        setup (cycle-rig setup)
        mixed-ops [external-camera
                   {:op/kind :state/depth-test :enabled true}
                   {:op/kind :state/depth-write :enabled true}
                   external-mesh
                   ;; Intervening offscreen pass isolates target while keeping :default's depth chain intact.
                   {:op/kind :target/push :target/id :off :target/width 16 :target/height 16 :target/format :rgba8}
                   {:op/kind :draw/fill-rect :rect [0 0 8 8] :color [0 1 0 1]}
                   {:op/kind :target/pop}
                   ;; Scissor clip under translate-only ancestry, then stencil-clipped 2D nested mix (oriented-rect + path).
                   {:op/kind :clip/push-rect :rect [0 0 40 40]}
                   {:op/kind :transform/push :rotate 0.25}
                   {:op/kind :clip/push-oriented-rect :rect [4 4 30 30]}
                   {:op/kind :transform/push :translate [2 3]}
                   {:op/kind :clip/push-path :segments [[:move-to 0 0] [:line-to 20 0] [:line-to 10 20] [:close]]
                    :fill-rule :evenodd}
                   {:op/kind :draw/fill-rect :rect [0 0 16 16] :color [1 0 0 1]}
                   {:op/kind :clip/pop}
                   {:op/kind :transform/pop}
                   ;; Transform changes after inner pop; outer clip 1's pop still replays saved push-time transform/scissor!
                   {:op/kind :transform/push :scale [2 2]}
                   {:op/kind :draw/fill-rect :rect [5 5 10 10] :color [0 0 1 1]}
                   {:op/kind :transform/pop}
                   {:op/kind :clip/pop}
                   {:op/kind :transform/pop}
                   {:op/kind :clip/pop}
                   ;; Follow-up 3D mesh after stencil pop must still use depth_attachment = 2 & depth_state = 3.
                   external-mesh]
        _ (terminal/put-frame! (:frames setup) mixed-ops)
        s1 (cycle-rig setup)
        fx1 (values (:effects s1))
        recs1 (submit-records s1)
        begins1 (filterv #(= :begin-pass (:op %)) recs1)
        default-pass0 (first begins1)
        offscreen-pass1 (second begins1)
        default-pass2 (nth begins1 2)
        tex-descs1 (mapv #(b/decode-descriptor :texture (:desc-bytes %) :layout-2)
                         (filter #(= :wgpu/create-texture (:effect %)) fx1))
        pipes1 (into {} (for [e fx1 :when (= :wgpu/create-pipeline (:effect e))]
                          [(:res/id e) (b/decode-cfg (:cfg-bytes e) :layout-2)]))
        draws-in-pass2 (take-while #(not= :end-pass (:op %))
                                   (drop 1 (drop-while #(not= default-pass2 %) recs1)))
        kind16-cmds (partition-by #(= :stencil-ref (:op %)) draws-in-pass2)
        stencil-pushes (filterv #(and (= :pipeline (:op %))
                                      (= 16 (:kind (get pipes1 (:pipeline-id %))))
                                      (= 2 (:stencil-mode (get pipes1 (:pipeline-id %)))))
                                draws-in-pass2)
        stencil-pops (filterv #(and (= :pipeline (:op %))
                                    (= 16 (:kind (get pipes1 (:pipeline-id %))))
                                    (= 3 (:stencil-mode (get pipes1 (:pipeline-id %)))))
                              draws-in-pass2)
        stencil-refs (mapv :ref (filter #(= :stencil-ref (:op %)) draws-in-pass2))
        kind16-has-tex-or-lights?
        (some (fn [[_ pipe-id]]
                (= 16 (:kind (get pipes1 pipe-id))))
              (keep-indexed (fn [idx r]
                              (when (and (= :pipeline (:op r))
                                         (= 16 (:kind (get pipes1 (:pipeline-id r)))))
                                ;; Scan up to next :draw for op 9 or op 10
                                (let [tail (take-while #(not= :draw (:op %))
                                                       (drop idx (vec draws-in-pass2)))]
                                  (when (some #(#{:texture :lights} (:op %)) tail)
                                    [idx (:pipeline-id r)]))))
                            draws-in-pass2))
        unclipped-3d-pipes (filter #(and (= 3 (:kind %)) (= 0 (:stencil-mode %))) (vals pipes1))]
    (is (some? kind16-cmds))
    (is (= 1 (get-in s1 [:r :terminal :presented-frame-id])))
    (is (pos? (:depth-id default-pass0)) "Chain planner allocates Depth24PlusStencil8 from Pass 0")
    (is (= (:depth-id default-pass0) (:depth-id default-pass2))
        "Pass 2 inherits the exact same Depth24PlusStencil8 view from Pass 0")
    (is (= 1 (:depth-load default-pass0)) "Pass 0 clears depth+stencil")
    (is (= 0 (:depth-load default-pass2)) "Pass 2 loads Pass 0's preserved depth + stencil")
    (is (some #(= 6 (:format %)) tex-descs1))
    (is (not= (:depth-id offscreen-pass1) (:depth-id default-pass0)))
    (is (= 2 (count stencil-pushes)))
    (is (= 2 (count stencil-pops)))
    ;; Refs: push0(0), push1(1), draw2(2), pop1(2), draw1(1), pop0(1)
    (is (= [0 1 2 2 1 1] stencil-refs))
    (is (nil? kind16-has-tex-or-lights?) "kind 16 stencil draws never bind op 9 or op 10")
    (is (every? #(and (= 2 (:depth-attachment %)) (= 3 (:depth-state %))) unclipped-3d-pipes)
        "3D mesh depth state remains enabled for depth_attachment == 2")
    ;; Verify secondary surface chain planning & 4x MSAA stencil clipping.
    (let [before-fx2 (count (values (:effects s1)))
          _ (terminal/put-frame! (:frames s1) {:surface/id :secondary :frame mixed-ops})
          s2 (cycle-rig s1)
          fx2 (drop before-fx2 (values (:effects s2)))
          sec-tex-descs (mapv #(b/decode-descriptor :texture (:desc-bytes %) :layout-2)
                              (filter #(= :wgpu/create-texture (:effect %)) fx2))
          msaa-ops [{:op/kind :target/push :target/id :msaa :target/width 32 :target/height 32
                     :target/sample-count 4 :target/resolve-to :msaa/resolve}
                    {:op/kind :clip/push-oriented-rect :rect [2 2 20 20]}
                    {:op/kind :draw/fill-rect :rect [0 0 16 16] :color [1 1 0 1]}
                    {:op/kind :clip/pop}
                    {:op/kind :target/pop}]
          before-fx3 (count (values (:effects s2)))
          _ (terminal/put-frame! (:frames s2) msaa-ops)
          s3 (cycle-rig s2)
          fx3 (drop before-fx3 (values (:effects s3)))
          msaa-texs (mapv #(b/decode-descriptor :texture (:desc-bytes %) :layout-2)
                          (filter #(= :wgpu/create-texture (:effect %)) fx3))
          msaa-pipes (mapv #(b/decode-cfg (:cfg-bytes %) :layout-2)
                           (filter #(= :wgpu/create-pipeline (:effect %)) fx3))]
      (is (= 2 (get-in s2 [:r :terminal :presented-frame-id])))
      (is (some #(= 6 (:format %)) sec-tex-descs)
          "Secondary surface chain allocates its own Depth24PlusStencil8 attachment")
      (is (some #(and (= :wgpu/submit-frame (:effect %)) (= :secondary (:surface/id %))) fx2))
      (is (= 3 (get-in s3 [:r :terminal :presented-frame-id])))
      (is (some #(and (= 4 (:sample-count %)) (= 6 (:format %))) msaa-texs)
          "4x MSAA stencil-clipped target allocates 4x Depth24PlusStencil8")
      (is (some #(and (= 16 (:kind %)) (= 4 (:sample-count %)) (= 2 (:stencil-mode %))) msaa-pipes))
      (is (some #(and (= 0 (:kind %)) (= 4 (:sample-count %)) (= 1 (:stencil-mode %))) msaa-pipes)))
    ;; Carried Phase 2 MINOR fix: destroying an in-flight persistent target waits via :drop-on-settle?.
    (let [s-minor (-> (layout2-rig)
                      (update :r renderer/handle-effect
                              (surface-request :wgpu/attach-surface :primary {:width 32 :height 32}))
                      cycle-rig)
          r0 (:r s-minor)
          r-creating (renderer/handle-effect r0 {:effect :wgpu/create-persistent-target
                                                 :device-epoch 1 :target/id :p-fly
                                                 :width 4 :height 4 :format :rgba8})
          create-fx (:outbound-pending r-creating)
          r-destroyed (renderer/handle-effect r-creating {:effect :wgpu/destroy-persistent-target
                                                          :device-epoch 1 :target/id :p-fly})
          imm-destroys (filter #(= :wgpu/destroy-resource (:effect %))
                               (drop (count create-fx)
                                     (:outbound-pending r-destroyed)))]
      (is (empty? imm-destroys)
          "In-flight target textures route through :drop-on-settle? instead of premature destroy")
      (is (every? :drop-on-settle? (vals (select-keys (:pending-target-creates r-destroyed)
                                                      (keys (:pending-target-creates r-destroyed))))))
      (let [s-inflight (assoc s-minor :r r-destroyed)
            s-settled (settle-rig s-inflight)]
        (is (nil? (get-in s-settled [:r :persistent-targets :p-fly])))
        (is (empty? (get-in s-settled [:r :pending-target-creates])))
        (is (= 0 (get-in s-settled [:r :residency-buckets :quarantined-destroy-bytes])))))))


(deftest v10-phase3-destroying-batch-failure-orders
  (let [prepare-batch
        (fn []
          (let [s (-> (layout2-rig)
                      (update :r renderer/handle-effect
                              (surface-request :wgpu/attach-surface :primary {:width 32 :height 32}))
                      cycle-rig)
                s-created (-> s
                              (update :r renderer/handle-effect
                                      {:effect :wgpu/create-persistent-target
                                       :device-epoch 1 :target/id :p-batch
                                       :width 4 :height 4 :format :rgba8})
                              settle-rig)
                color-id (get-in s-created [:r :persistent-targets :p-batch :allocation :texture-ids 0])
                before-fx (count (:outbound-pending (:r s-created)))
                r-dest (renderer/handle-effect (:r s-created)
                                               {:effect :wgpu/destroy-persistent-target
                                                :device-epoch 1 :target/id :p-batch})
                batch-ev (get-in r-dest [:evicting-resources color-id])
                batch-fx (vec (drop before-fx (:outbound-pending r-dest)))]
            {:r-dest r-dest :color-id color-id :batch-ev batch-ev :batch-fx batch-fx}))]
    ;; Order 1: child view destroy fails while parent destroy succeeds later.
    (let [{:keys [r-dest color-id batch-ev]} (prepare-batch)
          view-req (first (:pending-view-reqs batch-ev))
          parent-req (:parent-req batch-ev)]
      (is (= :destroying-batch (:phase batch-ev)))
      (is (= :quarantined (get-in r-dest [:texture-ledger color-id :bucket])))
      (let [r-view-fail (renderer/handle-event r-dest {:event :wgpu/error :device-epoch 1
                                                       :req/id view-req :code -7})
            r-parent-ok (renderer/handle-event r-view-fail {:event :wgpu/ok :device-epoch 1
                                                            :req/id parent-req})]
        (is (nil? (get-in r-view-fail [:evicting-resources color-id])))
        (is (= :quarantined (get-in r-parent-ok [:texture-ledger color-id :bucket])))
        (is (pos? (get-in r-parent-ok [:residency-buckets :quarantined-destroy-bytes])))))
    ;; Order 2: child view destroy succeeds, then parent destroy fails.
    (let [{:keys [r-dest color-id batch-ev]} (prepare-batch)
          view-reqs (vec (:pending-view-reqs batch-ev))
          parent-req (:parent-req batch-ev)
          r-after-views (reduce (fn [st rid]
                                  (renderer/handle-event st {:event :wgpu/ok :device-epoch 1 :req/id rid}))
                                r-dest view-reqs)
          r-parent-fail (renderer/handle-event r-after-views {:event :wgpu/error :device-epoch 1
                                                              :req/id parent-req})]
      (is (= :destroying-batch (get-in r-after-views [:evicting-resources color-id :phase])))
      (is (nil? (get-in r-parent-fail [:evicting-resources color-id])))
      (is (= :quarantined (get-in r-parent-fail [:texture-ledger color-id :bucket])))
      (is (pos? (get-in r-parent-fail [:residency-buckets :quarantined-destroy-bytes]))))))


(deftest stencil-clipped-post-requires-explicit-capability
  (let [source [{:op/kind :target/push :target/id :src :target/width 16 :target/height 16}
                {:op/kind :target/pop}]
        post {:op/kind :draw/post :post/kernel :blur5-x-r1 :post/inputs {:color :src}}
        unclipped (lower/lower-frame (conj source post) config)
        clipped (lower/lower-frame (into source [{:op/kind :clip/push-oriented-rect :rect [0 0 8 8]}
                                                 post {:op/kind :clip/pop}])
                                   config)
        caps {:version 2 :stencil-clip true :layout-2-post true}]
    (doseq [host [nil caps (assoc caps :stencil-clip-post false)]]
      (is (= [false :stencil-clip-post]
             ((juxt :supported? :capability) (renderer/frame-supported? host clipped))))
      (is (:supported? (renderer/frame-supported? host unclipped))))
    (is (:supported? (renderer/frame-supported? (assoc caps :stencil-clip-post true) clipped)))))


(deftest v10-phase3-layout1-refuses-phase3-ops-with-wgpu-unsupported
  ;; Both layout-1 mocks (:legacy-mock) and decoded raw native layout-1 capabilities
  ;; (omitting layout-2 keys) must reject Phase 3 ops atomically with :wgpu/unsupported.
  (let [raw-l1-caps {:version 1
                     :enabled-features [0 0]
                     :compression/features #{}
                     :formats {1 {:renderable? true :blendable? true :filterable? true}}
                     :min_uniform_buffer_offset_alignment 256
                     :min_storage_buffer_offset_alignment 256
                     :max_texture_dimension_2d 8192
                     :max_storage_buffer_binding_size 134217728
                     :max_bind_groups 4}
        stencil-frame [{:op/kind :clip/push-oriented-rect :rect [2 2 10 10]}
                       {:op/kind :draw/fill-rect :rect [0 0 8 8] :color [1 0 0 1]}
                       {:op/kind :clip/pop}]
        instanced-frame [{:op/kind :draw/image
                          :image/source (make-rgba-image 2 2 255 :resource/id :inst-l1 :resource/revision 1)
                          :rect [0 0 8 8]
                          :instances [{:pos-scale [0 0 1 1] :color [1 0 0 1]}]}]
        mesh2d-frame [{:op/kind :draw/mesh-2d
                       :vertices [[0 0] [10 0] [10 10]]
                       :indices [[0 1 2]]
                       :color [1 0 0 1]}]]
    (doseq [[frame expected-cap] [[stencil-frame :stencil-clip]
                                  [instanced-frame :instanced-2d]
                                  [mesh2d-frame :mesh-2d]]]
      (let [res (renderer/frame-supported? raw-l1-caps (lower/lower-frame frame config))]
        (is (false? (:supported? res)))
        (is (= expected-cap (:capability res))))
      (let [setup (rig {})
            before-fx (count (values (:effects setup)))
            _ (terminal/put-frame! (:frames setup) frame)
            s1 (cycle-rig setup)
            sig (last (values (:signals s1)))]
        (is (= :dao.terminal/rejection (:message/kind sig)))
        (is (= :wgpu/unsupported (:reason sig)))
        (is (= before-fx (count (values (:effects s1))))
            "Refusal emits zero GPU resource effects")))))


(defn- msdf-bytes-rgba
  [w h]
  (bytes/from-vector
    (vec (mapcat (fn [[_ _]] [200 180 160 255])
                 (for [y (range h) x (range w)] [x y])))))


(defn- make-phase4-msdf-atlas
  [{:keys [atlas-id generation width height pad-px px-range texture]
    :or {atlas-id :p4/msdf generation 1 width 64 height 64 pad-px 4.0 px-range 8.0}}]
  {:atlas/id atlas-id
   :atlas/generation generation
   :atlas/kind :msdf
   :atlas/width width
   :atlas/height height
   :atlas/px-range px-range
   :atlas/em-size 20.0
   :atlas/line-height 24.0
   :atlas/pad-px pad-px
   :atlas/texture (or texture {:width width :height height :rgba (msdf-bytes-rgba width height)})
   :atlas/fallback 0xFFFD
   :atlas/glyphs {0x41 {:advance 12.0 :bearing-x 0.0 :bearing-y 16.0 :qw 12.0 :qh 20.0
                        :u0 (/ 8.0 width) :v0 (/ 8.0 height)
                        :u1 (/ 20.0 width) :v1 (/ 28.0 height)}
                  0x42 {:advance 12.0 :bearing-x 0.0 :bearing-y 16.0 :qw 12.0 :qh 20.0
                        :u0 (/ 28.0 width) :v0 (/ 8.0 height)
                        :u1 (/ 40.0 width) :v1 (/ 28.0 height)}
                  0x03A9 {:advance 12.0 :bearing-x 0.0 :bearing-y 16.0 :qw 12.0 :qh 20.0
                          :u0 (/ 8.0 width) :v0 (/ 34.0 height)
                          :u1 (/ 20.0 width) :v1 (/ 54.0 height)}
                  0xFFFD {:advance 12.0 :bearing-x 0.0 :bearing-y 16.0 :qw 12.0 :qh 20.0
                          :u0 (/ 28.0 width) :v0 (/ 34.0 height)
                          :u1 (/ 40.0 width) :v1 (/ 54.0 height)}}})


(defn- uniform-floats-for-records
  [rig recs]
  (let [fx (values (:effects rig))
        writes (into {} (keep (fn [e]
                                (when (= :wgpu/write-buffer (:effect e))
                                  [(:res/id e) (:data-bytes e)]))
                              fx))]
    (mapv (fn [u]
            (let [buf (get writes (:buffer-id u))
                  off (:arena-offset u)]
              (mapv #(b/read-f32 buf (+ off (* 4 %))) (range 48))))
          (filter #(= :uniforms (:op %)) recs))))


(deftest v10-phase4-layout2-msdf-routing-cache-keys-and-legacy-refusal
  (let [msdf (make-phase4-msdf-atlas {})
        new-l2-setup (fn []
                       (-> (layout2-rig)
                           (update :r renderer/handle-effect
                                   (surface-request :wgpu/attach-surface :primary {:width 128 :height 128}))
                           cycle-rig))
        submit-l2 (fn [r-st frame]
                    (terminal/put-frame! (:frames r-st) frame)
                    (let [nxt (cycle-rig r-st)
                          sub (last (filter #(= :wgpu/submit-frame (:effect %)) (values (:effects nxt))))
                          recs (:records (b/decode-commands (:cmd-bytes sub) :layout-2))]
                      [nxt recs (values (:effects nxt))]))]
    ;; 1. Layout-2 routes :draw/text (including alpha & MSDF) through builtin kind 12 (fs_glyph).
    (let [[s1 recs1 fx1] (submit-l2 (new-l2-setup)
                                    [{:op/kind :draw/text :text "AB" :position [10 20] :font-size 20.0}])
          pipe-cfgs (keep (fn [e]
                            (when (= :wgpu/create-pipeline (:effect e))
                              (b/decode-cfg (:cfg-bytes e) :layout-2)))
                          fx1)
          ufloats1 (uniform-floats-for-records s1 recs1)]
      (is (some #(= 12 (:kind %)) pipe-cfgs) "layout-2 :draw/text compiles builtin kind 12 fs_glyph")
      (is (= 0.0 (nth (first ufloats1) 32)) "Embedded :alpha atlas emits effects.x = 0.0")
      (is (= 0.0 (nth (first ufloats1) 35)) "No halo emits effects.w = 0.0"))

    ;; 2. 0.006 px -> 0.00 px boundary verification in shader Parameters.effects.w vs 0.015 px -> 0.01 px.
    (let [[s-below recs-b _] (submit-l2 (new-l2-setup)
                                        [{:op/kind :draw/text :text "A" :position [10 20] :font-size 20.0
                                          :font/atlas msdf :halo-width 0.006 :halo-color [1 0 0 1]}])
          [s-above recs-a _] (submit-l2 s-below [{:op/kind :draw/text :text "A" :position [10 20] :font-size 20.0
                                                  :font/atlas msdf :halo-width 0.015 :halo-color [1 0 0 1]}])
          ub (first (uniform-floats-for-records s-below recs-b))
          ua (first (uniform-floats-for-records s-above recs-a))]
      (is (= 1.0 (nth ub 32)))
      (is (= 8.0 (nth ub 33)))
      (is (= 0.0 (nth ub 35)) "0.006 px floors to 0.00 px in Parameters.effects.w")
      (is (< (m/mabs (- (nth ua 35) 0.01)) 1.0e-5) "0.015 px floors to 0.01 px in Parameters.effects.w")
      (is (= [1.0 0.0 0.0 1.0] (subvec ua 28 32)) "Parameters.stroke encodes halo color"))

    ;; 3. Curved multi-glyph :path under nonuniform scale emits distinct contiguous equal-q_g draws.
    (let [aniso-msdf (assoc (make-phase4-msdf-atlas {:pad-px 2.0 :px-range 4.0})
                            :atlas/glyphs
                            {0x41 {:advance 12.0 :bearing-x 0.0 :bearing-y 16.0 :qw 12.0 :qh 20.0
                                   :u0 (/ 4.0 64.0) :v0 (/ 2.0 64.0) :u1 (/ 28.0 64.0) :v1 (/ 62.0 64.0)}
                             0x42 {:advance 12.0 :bearing-x 0.0 :bearing-y 16.0 :qw 12.0 :qh 20.0
                                   :u0 (/ 32.0 64.0) :v0 (/ 2.0 64.0) :u1 (/ 56.0 64.0) :v1 (/ 62.0 64.0)}
                             0xFFFD {:advance 12.0 :bearing-x 0.0 :bearing-y 16.0 :qw 12.0 :qh 20.0
                                     :u0 (/ 4.0 64.0) :v0 (/ 2.0 64.0) :u1 (/ 28.0 64.0) :v1 (/ 62.0 64.0)}})
          frame [{:op/kind :transform/push :scale [1.0 4.0]}
                 {:op/kind :draw/text :text "AABB" :position [0 0] :font-size 20.0
                  :font/atlas aniso-msdf :halo-width 0.8 :halo-color [1 0 0 1]
                  :path [[0 0] [24 0] [24 48]] :glyphs-transform? true}
                 {:op/kind :transform/pop}]
          [s-curved recs-c _] (submit-l2 (new-l2-setup) frame)
          draws (filterv #(= :draw (:op %)) recs-c)
          ufloats-c (uniform-floats-for-records s-curved recs-c)]
      (is (= 2 (count draws)) "Contiguous equal-q_g runs partition AA and BB into 2 draws")
      (is (= [12 12] (mapv :vertex-count draws)))
      (is (= [0 12] (mapv :first-vertex draws)))
      (is (< (m/mabs (- (nth (first ufloats-c) 35) 0.8)) 1.0e-5))
      (is (< (m/mabs (- (nth (second ufloats-c) 35) 0.66)) 1.0e-5)))

    ;; 4. Cache-key distinctness: distinct anchors, colors, scales in both screen & transformed modes.
    (let [[s1 _ _] (submit-l2 (new-l2-setup)
                              [{:op/kind :draw/text :text "A" :position [10 10] :font-size 20.0
                                :font/atlas msdf :halo-width 1.0 :halo-color [1 0 0 1] :color [1 1 1 1]}])
          vbuf-count (fn [st] (count (filter #(= :vertex (first %)) (keys (get-in st [:r :static-buffers])))))
          c1 (vbuf-count s1)
          ;; Distinct anchor -> new buffer
          [s2 _ _] (submit-l2 s1 [{:op/kind :draw/text :text "A" :position [20 10] :font-size 20.0
                                   :font/atlas msdf :halo-width 1.0 :halo-color [1 0 0 1] :color [1 1 1 1]}])
          c2 (vbuf-count s2)
          ;; Distinct color -> new buffer
          [s3 _ _] (submit-l2 s2 [{:op/kind :draw/text :text "A" :position [20 10] :font-size 20.0
                                   :font/atlas msdf :halo-width 1.0 :halo-color [1 0 0 1] :color [0 1 0 1]}])
          c3 (vbuf-count s3)
          ;; :glyphs-transform? true at scale 1 vs scale 2 -> distinct buffers because per-glyph-halo-expansions differ!
          [s4 _ _] (submit-l2 s3 [{:op/kind :transform/push :scale [1 1]}
                                  {:op/kind :draw/text :text "A" :position [5 5] :font-size 20.0
                                   :font/atlas msdf :halo-width 1.0 :halo-color [1 0 0 1] :glyphs-transform? true}
                                  {:op/kind :transform/pop}])
          c4 (vbuf-count s4)
          ;; Pan (translate only, identical scale [1 1]) -> reuses cached buffer!
          [s5 _ _] (submit-l2 s4 [{:op/kind :transform/push :translate [30 40]}
                                  {:op/kind :draw/text :text "A" :position [5 5] :font-size 20.0
                                   :font/atlas msdf :halo-width 1.0 :halo-color [1 0 0 1] :glyphs-transform? true}
                                  {:op/kind :transform/pop}])
          c5 (vbuf-count s5)
          ;; Scale [2 2] -> different local halo expansion -> new buffer!
          [s6 _ _] (submit-l2 s5 [{:op/kind :transform/push :scale [2 2]}
                                  {:op/kind :draw/text :text "A" :position [5 5] :font-size 20.0
                                   :font/atlas msdf :halo-width 1.0 :halo-color [1 0 0 1] :glyphs-transform? true}
                                  {:op/kind :transform/pop}])
          c6 (vbuf-count s6)]
      (is (> c2 c1))
      (is (> c3 c2))
      (is (> c4 c3))
      (is (= c5 c4) "Translation-only change in :glyphs-transform? reuses vertex buffer")
      (is (> c6 c5) "Scale change altering per-glyph halo expansion creates distinct buffer"))

    ;; 5. Non-ASCII Unicode MSDF + GPU [:atlas id gen] reader tracking parity.
    (let [gpu-msdf (make-phase4-msdf-atlas {:texture [:atlas :glyph-atlas 1]})
          setup-atlas (-> (new-l2-setup)
                          (update :r renderer/handle-effect
                                  {:effect :wgpu/create-atlas :device-epoch 1
                                   :atlas/id :glyph-atlas :atlas/generation 1
                                   :width 64 :height 64 :format :rgba8})
                          cycle-rig)
          omega-str (apply str (map char [0x03A9]))
          [s-gpu recs-g _] (submit-l2 setup-atlas
                                      [{:op/kind :draw/text :text omega-str :position [10 20] :font-size 20.0
                                        :font/atlas gpu-msdf :halo-width 1.0 :halo-color [1 1 0 1]}])
          vid (get-in s-gpu [:r :atlases [:glyph-atlas 1] :view-id])]
      (is (some #(and (= :texture (:op %)) (= vid (:view-id %))) recs-g))
      (is (contains? (get-in s-gpu [:r :atlas-readers]) [:glyph-atlas 1 :fenced])))

    ;; 6. Legacy accepts embedded alpha and refuses custom fonts atomically.
    (testing "Layout-1 refuses a custom alpha atlas with dark RGB"
      (let [alpha (assoc msdf :atlas/kind :alpha
                         :atlas/id :default/ascii-alpha :atlas/generation 0
                         :atlas/texture {:width 64 :height 64
                                         :rgba (b/frozen (mapcat identity (repeat (* 64 64) [0 0 0 255])))})
            frame [{:op/kind :draw/text :text "A" :position [10 20] :font/atlas alpha}]
            legacy (rig {})
            before-fx (count (values (:effects legacy)))
            _ (terminal/put-frame! (:frames legacy) frame)
            rejected (cycle-rig legacy)
            sig (last (values (:signals rejected)))]
        (is (= :custom-font-atlas
               (:capability (renderer/frame-supported? {:version 1} (lower/lower-frame frame config)))))
        (is (= :dao.terminal/rejection (:message/kind sig)))
        (is (= :wgpu/unsupported (:reason sig)))
        (is (= before-fx (count (values (:effects rejected)))))))
    (let [raw-l1-caps {:version 1
                       :enabled-features [0 0]
                       :compression/features #{}
                       :formats {1 {:renderable? true :blendable? true :filterable? true}}
                       :min_uniform_buffer_offset_alignment 256
                       :min_storage_buffer_offset_alignment 256
                       :max_texture_dimension_2d 8192
                       :max_storage_buffer_binding_size 134217728
                       :max_bind_groups 4}
          l1-alpha-res (renderer/frame-supported? raw-l1-caps
                                                  (lower/lower-frame [{:op/kind :draw/text :text "A" :position [10 20]}]
                                                                     config))
          l1-msdf-res (renderer/frame-supported? raw-l1-caps
                                                 (lower/lower-frame [{:op/kind :draw/text :text "A" :position [10 20]
                                                                      :font/atlas msdf}]
                                                                    config))
          l1-rig (rig {})
          before-fx (count (values (:effects l1-rig)))
          _ (terminal/put-frame! (:frames l1-rig)
                                 [{:op/kind :draw/text :text "A" :position [10 20] :font-size 20.0
                                   :font/atlas msdf :halo-width 1.0 :halo-color [1 0 0 1]}])
          rejected (cycle-rig l1-rig)
          sig (last (values (:signals rejected)))]
      (is (true? (:supported? l1-alpha-res)))
      (is (false? (:supported? l1-msdf-res)))
      (is (= :msdf-glyph (:capability l1-msdf-res)))
      (is (= :dao.terminal/rejection (:message/kind sig)))
      (is (= :wgpu/unsupported (:reason sig)))
      (is (= before-fx (count (values (:effects rejected))))))))


(defn- phase5-rig
  [limits]
  (-> (layout2-rig limits)
      (update :r renderer/handle-effect
              (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
      cycle-rig))


(deftest phase5-general-mesh-materials-and-storage-limits
  (let [setup (phase5-rig {:min_storage_buffer_offset_alignment 128
                           :max_storage_buffer_binding_size 144})
        mesh (-> external-mesh
                 (dissoc :texture/source :uvs)
                 (assoc :normals [[0 0 1] [0 0 1] [0 0 1]]))
        tex {:width 1 :height 1 :rgba (b/frozen [128 64 32 255])}
        textured (assoc mesh :texture/source tex :uvs [[0 0] [1 0] [0 1]])
        enable {:op/kind :state/lighting-enable :enabled true}
        ambient {:op/kind :light/ambient :color [1 1 1]}
        frame [external-camera mesh textured enable mesh ambient ambient textured rect]
        [_ effects] (encode (:r setup) frame)
        submit (last effects)
        records (:records (b/decode-commands (:cmd-bytes submit) :layout-2))
        lights (filterv #(= :lights (:op %)) records)
        data (:data-bytes (some #(when (and (= :wgpu/write-buffer (:effect %))
                                            (= (:buffer-id (first lights)) (:res/id %))) %) effects))
        primed (reduce (fn [host effect] (first (mock/handle-effect host effect)))
                       (:h setup) (butlast effects))]
    (is (= [3 2 0] (into [] (comp (filter #(= :wgpu/create-pipeline (:effect %)))
                                  (map #(-> % :cfg-bytes b/decode-cfg :kind))) effects)))
    (is (= [[255 255 255 255] [128 64 32 255]]
           (mapv (comp bytes/to-vector :data-bytes)
                 (filter #(= :wgpu/write-texture (:effect %)) effects))))
    (is (= [[0 1] [128 2]] (mapv (juxt :offset :count) lights)))
    (is (zero? (b/read-f32 data 12)))
    (is (every? zero? (map #(bytes/get data %) (range 48 96))))
    (is (= 2.0 (b/read-f32 data 140)))
    (is (some #(= :wgpu/frame-submitted (:event %)) (second (mock/handle-effect primed submit))))
    (let [misaligned (mapv #(if (= % (second lights)) (assoc % :offset 64) %) records)
          bad-submit (assoc submit :cmd-bytes (b/encode-commands config (:req/id submit) misaligned :layout-2))]
      (is (= [[:wgpu/error -7]]
             (mapv (juxt :event :code) (second (mock/handle-effect primed bad-submit)))))
      (is (= [[:wgpu/error -7]]
             (mapv (juxt :event :code)
                   (second (mock/handle-effect (assoc primed :max_storage_buffer_binding_size 143)
                                               submit))))))
    (is (= :mesh-light-limit-exceeded
           (:reason (rejection-data #(encode (:r setup)
                                             [external-camera enable ambient ambient ambient mesh])))))))


(deftest phase5-shadowed-mesh-cascade-bindings-and-refusal
  (let [setup (phase5-rig {})
        mat (m/identity-mat4)
        shadow {:cascades [{:target/id :c0 :world-to-shadow mat :split-depth 2.0 :bias 0.125}
                           {:target/id :c1 :world-to-shadow mat :split-depth 8.0 :bias 0.25}]}
        mesh (-> external-mesh
                 (dissoc :texture/source :uvs)
                 (assoc :shadow/source shadow :normals [[0 0 1] [0 0 1] [0 0 1]]))
        camera (assoc external-camera :camera3d/position [0 0 3])
        base [{:op/kind :target/push :target/id :c0 :target/width 8 :target/height 8 :target/format :depth}
              {:op/kind :target/pop}
              {:op/kind :target/push :target/id :c1 :target/width 8 :target/height 8 :target/format :depth}
              {:op/kind :target/pop}
              camera]
        _ (terminal/put-frame! (:frames setup) (conj base mesh))
        rendered (cycle-rig setup)
        effects (values (:effects rendered))
        records (submit-records rendered)
        entries (:entries (first (filter #(= :cascades (:op %)) records)))]
    (is (some #(= :wgpu/frame-presented (:event %)) (values (:events rendered))))
    (is (= [22] (mapv #(-> % :cfg-bytes b/decode-cfg :kind)
                      (filter #(= :wgpu/create-pipeline (:effect %)) effects))))
    (is (= [[2.0 0.125 mat] [8.0 0.25 mat]] (mapv (juxt :split :bias :matrix) entries)))
    (is (= (m/mat4-translation [0 0 -3])
           (subvec (first (uniform-floats-for-records rendered records)) 32)))
    (is (not-any? #{:texture :lights} (map :op records)))
    (doseq [draws [[(assoc external-mesh :shadow/source shadow)]
                   [{:op/kind :state/lighting-enable :enabled true} mesh]]]
      (is (= {:event :wgpu/unsupported :reason :shadowed-mesh-requires-untextured-unlit}
             (select-keys (rejection-data #(encode (:r setup) (into base draws))) [:event :reason]))))))


(deftest phase5-render-target-mesh-albedo
  (let [setup (phase5-rig {})
        frame (fn [format]
                [{:op/kind :target/push :target/id :albedo :target/width 8 :target/height 8
                  :target/format format}
                 {:op/kind :target/pop}
                 external-camera
                 (assoc external-mesh :texture/source :albedo)])
        _ (terminal/put-frame! (:frames setup) (frame :rgba8))
        rendered (cycle-rig setup)
        records (submit-records rendered)]
    (is (some #(= :wgpu/frame-presented (:event %)) (values (:events rendered))))
    (is (= (:color-id (first records))
           (:view-id (first (filter #(= :texture (:op %)) records)))))
    (is (= {:event :wgpu/unsupported :reason :mesh-albedo-requires-color-texture}
           (select-keys (rejection-data #(encode (:r setup) (frame :depth))) [:event :reason])))))


(defn- transient-rig
  ([] (transient-rig {} {}))
  ([host-opts renderer-opts]
   (-> (layout2-rig-cfg host-opts renderer-opts)
       (update :r renderer/handle-effect (surface-request :wgpu/attach-surface :primary {:width 64 :height 64}))
       cycle-rig)))


(defn- moving-rect
  [n]
  [{:op/kind :transform/push :translate [n 0]}
   (assoc rect :transform-mode :local)
   {:op/kind :transform/pop}])


(defn- transient-frame
  [rg frame]
  (terminal/put-frame! (:frames rg) frame)
  (cycle-rig rg))


(defn- retire-through
  [rg seq-no]
  (let [[h event] (mock/retire-submission (:h rg) seq-no)]
    (stream/append! (:events rg) event)
    (cycle-rig (assoc rg :h h))))


(defn- effects-since
  [before after]
  (filterv #(<= (get-in before [:r :next-req]) (:req/id %) (dec (get-in after [:r :next-req])))
           (values (:effects after))))


(defn- transient-entries
  [rg role]
  (keep (fn [[key entry]] (when (and (vector? key) (= role (first key))) entry))
        (get-in rg [:r :transient-buffers])))


(defn- destroyed-ids
  [effects]
  (mapv :res/id (filter #(= :wgpu/destroy-resource (:effect %)) effects)))


(deftest v10-transient-arena-bounded-across-frames
  (loop [rg (transient-rig) n 1]
    (let [presented (transient-frame rg (moving-rect n))
          retired (retire-through presented n)
          entries (transient-entries retired :arena)]
      (is (= (dec n) (get-in presented [:r :terminal :presented-frame-id])))
      (is (= (min 4 n) (count entries)))
      (is (every? #(integer? (:bytes %)) entries))
      (if (< n 256)
        (recur retired (inc n))
        (is (= #{:vertex} (set (map first (keys (get-in retired [:r :static-buffers]))))))))))


(deftest v10-transient-arena-pinned-until-retired
  (let [initial (transient-rig)
        five (reduce (fn [rg n] (transient-frame rg (moving-rect n))) initial (range 1 6))
        delayed (transient-frame (assoc-in five [:h :delay] #{:wgpu/submit-frame}) (moving-rect 6))
        entries (sort-by :last-used-frame (transient-entries delayed :arena))
        ids (mapv :res/id entries)
        pending (get-in delayed [:r :terminal :pending-submission])]
    (is (= 6 (count ids)))
    (is (contains? (:res-ids pending) (last ids)))
    (is (empty? (destroyed-ids (effects-since initial delayed))))
    (let [retired (retire-through delayed 4)
          [h acks] (mock/release-delayed (:h retired))]
      (is (= (subvec ids 0 2) (destroyed-ids (effects-since delayed retired))))
      (is (contains? (get-in retired [:r :terminal :pending-submission :res-ids]) (last ids)))
      (doseq [event acks] (stream/append! (:events retired) event))
      (let [seventh (transient-frame (assoc retired :h (assoc h :delay #{})) (moving-rect 7))]
        (is (= (subvec ids 0 3) (destroyed-ids (effects-since delayed seventh))))
        (is (= 6 (get-in seventh [:r :terminal :presented-frame-id])))))))


(deftest v10-transient-secondary-timeout-releases-pending-slot
  (let [initial (transient-rig {:gpu-completion-events false :blocking-drain false}
                               {:transient-inflight-frames 1})
        attached (cycle-rig (update initial :r renderer/handle-effect
                                    (surface-request :wgpu/attach-surface :secondary {:width 64 :height 64})))
        waiting (transient-frame (assoc-in attached [:h :delay] #{:wgpu/submit-frame})
                                 {:surface/id :secondary :frame (moving-rect 1)})
        pending (get-in waiting [:r :surfaces :secondary :terminal :pending-submission])
        tick (fn [rg timestamp]
               (stream/append! (:events rg) {:event :surface/tick :surface/id :secondary
                                             :timestamp-ms timestamp})
               (cycle-rig rg))
        armed (tick waiting 10)
        detached (tick armed (get-in armed [:r :surfaces :secondary :terminal :ack-deadline-ms]))
        next-frame (transient-frame (assoc-in detached [:h :delay] #{}) (moving-rect 2))]
    (is (= :secondary (get-in waiting [:r :transient-pending (:req-id pending) :surface/id])))
    (is (nil? (get-in detached [:r :surfaces :secondary])))
    (is (empty? (get-in detached [:r :transient-pending])))
    (is (empty? (destroyed-ids (effects-since waiting detached))))
    (is (= 0 (get-in next-frame [:r :terminal :presented-frame-id])))))


(deftest v10-transient-write-once
  (let [initial (transient-rig)
        final (reduce (fn [rg n] (transient-frame rg (moving-rect n))) initial [1 2 1 3 1 2])
        effects (effects-since initial final)
        binds (for [submit effects :when (= :wgpu/submit-frame (:effect submit))
                    record (:records (b/decode-commands (:cmd-bytes submit) :layout-2))
                    :when (= :uniforms (:op record))]
                [(:buffer-id record) (:req/id submit)])]
    (is (= 6 (count binds)))
    (is (= 3 (count (set (map first binds)))))
    (doseq [[id submit-req] binds]
      (let [uploads (filter #(= id (:res/id %)) effects)]
        (is (= [:wgpu/create-buffer :wgpu/write-buffer] (mapv :effect uploads)))
        (is (every? #(< (:req/id %) submit-req) uploads))))))


(deftest v10-transient-digest-hit-repins-without-upload
  (let [first-frame (transient-frame (transient-rig) (moving-rect 1))
        id (:res/id (first (transient-entries first-frame :arena)))
        second-frame (transient-frame first-frame (moving-rect 1))
        retired (retire-through second-frame 1)
        aged (reduce (fn [rg _] (transient-frame rg clear-frame)) retired (range 4))
        done (retire-through aged 2)]
    (is (= [:wgpu/submit-frame] (mapv :effect (effects-since first-frame second-frame))))
    (is (contains? (get-in second-frame [:r :in-flight-fenced 2 :res-ids]) id))
    (is (empty? (destroyed-ids (effects-since first-frame aged))))
    (is (= [id] (destroyed-ids (effects-since aged done))))
    (is (empty? (destroyed-ids (effects-since done (retire-through done 2)))))))


(deftest v10-transient-unfenced-drains-at-inflight-cap
  (let [rg (transient-rig {:gpu-completion-events false} {:transient-inflight-frames 3})]
    (loop [before rg n 1]
      (let [after (transient-frame before (moving-rect n))
            effects (effects-since before after)]
        (is (= (dec n) (get-in after [:r :terminal :presented-frame-id])))
        (is (<= (count (transient-entries after :arena)) 7))
        (when (= n 4)
          (is (= [:wgpu/submit-frame :wgpu/poll] (mapv :effect (take-last 2 effects))))
          (is (true? (:wait? (last effects)))))
        (when (< n 10)
          (recur after (inc n)))))))


(deftest v10-transient-neither-fence-nor-drain-refuses
  (let [rg (transient-rig {:gpu-completion-events false :blocking-drain false}
                          {:transient-inflight-frames 3})
        ready (reduce (fn [rg n]
                        (let [after (transient-frame rg (moving-rect n))]
                          (is (= (dec n) (get-in after [:r :terminal :presented-frame-id])))
                          after))
                      rg (range 1 4))
        refused (transient-frame ready (moving-rect 4))
        rejection (last (values (:signals refused)))
        retry (transient-frame refused (moving-rect 1))]
    (is (= {:reason :wgpu/resource-budget-exceeded :budget :transient-buffers}
           (select-keys rejection [:reason :budget])))
    (is (empty? (effects-since ready refused)))
    (is (= [:wgpu/submit-frame] (mapv :effect (effects-since refused retry))))
    (is (= 3 (get-in retry [:r :terminal :presented-frame-id])))))


(deftest v10-instance-storage-is-transient
  (let [mesh {:op/kind :draw/mesh-2d :vertices [[0 0] [4 0] [0 4]] :indices [[0 1 2]]}]
    (loop [rg (transient-rig) n 1]
      (let [presented (transient-frame rg [(assoc mesh :instances [{:pos-scale [n 0 1 1]}])])
            id (:buffer-id (first (filter #(= :lights (:op %)) (submit-records presented))))
            retired (retire-through presented n)]
        (is (= (dec n) (get-in presented [:r :terminal :presented-frame-id])))
        (is (contains? (get-in presented [:r :in-flight-fenced n :res-ids]) id))
        (is (not-any? #{id} (destroyed-ids (effects-since rg presented))))
        (is (= (min 4 n) (count (transient-entries retired :instances))))
        (when (< n 32)
          (recur retired (inc n)))))))


(deftest v10-transient-destroy-error-stays-charged
  (let [initial (transient-rig)
        fourth (reduce (fn [rg n] (retire-through (transient-frame rg (moving-rect n)) n))
                       initial (range 1 5))
        id (:res/id (first (sort-by :last-used-frame (transient-entries fourth :arena))))
        failed (transient-frame (assoc-in fourth [:h :fail :wgpu/destroy-resource] -7) (moving-rect 5))
        failed-entry (get-in failed [:r :transient-buffers id])
        retry (transient-frame (assoc-in failed [:h :fail] {}) (moving-rect 1))]
    (is (= [id] (destroyed-ids (effects-since fourth failed))))
    (is (= :destroy-failed (:state failed-entry)))
    (is (pos? (:bytes failed-entry)))
    (is (= 5 (count (get-in failed [:r :transient-buffers]))))
    (is (= 4 (get-in failed [:r :terminal :presented-frame-id])))
    (is (= (get-in fourth [:r :static-buffers]) (get-in failed [:r :static-buffers])))
    (is (= 5 (get-in retry [:r :terminal :presented-frame-id])))
    (is (= failed-entry (get-in retry [:r :transient-buffers id])))
    (is (not-any? #{id} (destroyed-ids (effects-since failed retry))))))


(deftest v10-transient-upload-error-drops-entry
  (let [initial (transient-frame (transient-rig) (moving-rect 1))
        write-req (inc (get-in initial [:r :next-req]))
        failed (transient-frame (assoc-in initial [:h :fail write-req] -7) (moving-rect 2))
        write (first (filter #(= write-req (:req/id %)) (effects-since initial failed)))
        retry (transient-frame failed (moving-rect 2))]
    (is (= :wgpu/write-buffer (:effect write)))
    (is (= 1 (count (transient-entries failed :arena))))
    (is (= 0 (get-in failed [:r :terminal :presented-frame-id])))
    (is (empty? (destroyed-ids (effects-since initial failed))))
    (is (= 2 (count (transient-entries retry :arena))))
    (is (not-any? #(= (:res/id write) (:res/id %)) (transient-entries retry :arena)))))


(deftest v10-transient-device-lost-clears-without-destroy
  (let [initial (transient-frame (transient-rig) (moving-rect 1))
        old (:res/id (first (transient-entries initial :arena)))
        lost-event {:event :wgpu/device-lost :device-epoch 1}
        _ (stream/append! (:events initial) lost-event)
        lost (cycle-rig (update initial :h mock/handle-event lost-event))
        _ (is (empty? (effects-since initial lost)))
        _ (stream/append! (:events lost) (mock/ready (:h lost)))
        ready (cycle-rig lost)
        _ (stream/append! (:events lost) {:event :wgpu/ok :device-epoch 1 :res/id old :req/id 3})
        late (cycle-rig ready)
        attached (cycle-rig (update late :r renderer/handle-effect
                                    (assoc (surface-request :wgpu/attach-surface :primary {:width 64 :height 64})
                                           :device-epoch 2)))
        recovered (transient-frame attached (moving-rect 1))
        new (:res/id (first (transient-entries recovered :arena)))]
    (is (empty? (get-in lost [:r :transient-buffers])))
    (is (= (dissoc (:r ready) :event-cursor) (dissoc (:r late) :event-cursor)))
    (is (= 2 (get-in recovered [:r :device-epoch])))
    (is (some? new))
    (is (not= old new))))


(deftest v10-mesh-geometry-key-ignores-model-matrix
  (let [mesh (dissoc external-mesh :texture/source)
        [final effects] (reduce (fn [[rg effects] n]
                                  (let [frame [external-camera {:op/kind :transform/push :translate [(/ n 100.0) 0 0]}
                                               mesh {:op/kind :transform/pop}]
                                        next (retire-through (transient-frame rg frame) n)]
                                    [next (into effects (effects-since rg next))]))
                                [(transient-rig) []] (range 1 65))
        creates (filter #(= :wgpu/create-buffer (:effect %)) effects)
        vertex (filter #(= 3 (:usage %)) creates)
        id (:res/id (first vertex))]
    (is (= 63 (get-in final [:r :terminal :presented-frame-id])))
    (is (= 64 (count (filter #(= 9 (:usage %)) creates))))
    (is (= 1 (count vertex)))
    (is (= 1 (count (filter #(and (= id (:res/id %)) (= :wgpu/write-buffer (:effect %))) effects))))))


(deftest xr-uniform-arena-is-transient
  (let [caps (assoc (:xr/capabilities (mock/initial-state)) :multiview? true)
        initial (cycle-rig (update (rig {:xr/capabilities caps :gpu-completion-events true :emit-submitted? true})
                                   :r renderer/handle-effect (assoc xr-attach :xr/multiview? true)))
        final (reduce (fn [rg n]
                        (let [pose {:position [n 0 0] :orientation [0 0 0 1]}
                              eyes (update-vals xr-views #(-> %
                                                              (assoc :position [n 0 0])
                                                              (assoc-in [:view-matrix 12] (- n))))
                              begin (mock/xr-frame-begin (:h rg) :stereo
                                                         {:xr/frame-seq n :xr/eyes eyes :xr/head-pose pose
                                                          :xr/should-render? true})
                              ops (into [] (mapcat (fn [eye]
                                                     (let [view (get eyes eye)]
                                                       [{:op/kind :xr/eye-begin :xr/eye eye}
                                                        {:op/kind :camera3d/set-v5
                                                         :camera3d/view-matrix (:view-matrix view)
                                                         :camera3d/projection-matrix (:projection-matrix view)
                                                         :camera3d/position (:position view)}
                                                        (dissoc external-mesh :texture/source)
                                                        {:op/kind :xr/eye-end}])))
                                        [:left :right])]
                          (stream/append! (:events rg) begin)
                          (transient-frame rg (assoc (select-keys begin [:surface/id :xr/session-epoch :xr/frame-seq])
                                                     :frame ops))))
                      initial (range 1 7))
        effects (effects-since initial final)
        ids (map :res/id (transient-entries final :arena))]
    (is (= 6 (count ids)))
    (is (= 6 (count (get-in final [:r :in-flight-fenced]))))
    (is (empty? (destroyed-ids effects)))
    (doseq [id ids]
      (is (= [:wgpu/create-buffer :wgpu/write-buffer]
             (mapv :effect (filter #(= id (:res/id %)) effects)))))))


(deftest destroy-of-in-flight-buffer-is-rejected
  (doseq [fenced? [true false]]
    (let [rg (transient-frame (transient-rig {:gpu-completion-events fenced?} {}) (moving-rect 1))
          id (:res/id (first (transient-entries rg :arena)))
          base {:device-epoch 1 :req/id 10000 :res/id id}
          destroy (assoc base :effect :wgpu/destroy-resource)
          write (assoc base :effect :wgpu/write-buffer :req/id 10001 :offset 0 :data-bytes (b/frozen [0]))
          [h [destroy-reply]] (mock/handle-effect (:h rg) destroy)
          [h [write-reply]] (mock/handle-effect h write)
          h (if fenced?
              (first (mock/retire-submission h 1))
              (first (mock/handle-effect h (assoc base :effect :wgpu/poll :req/id 10002 :wait? true))))
          [h [retired-write]] (mock/handle-effect h (assoc write :req/id 10003))
          [h [retired-destroy]] (mock/handle-effect h (assoc destroy :req/id 10004))]
      (is (= [-7 -7 -7] (mapv :code [destroy-reply write-reply retired-write])))
      (is (= :wgpu/ok (:event retired-destroy)))
      (is (nil? (get-in h [:resources id]))))))


#?(:cljd nil
   :default
   (deftest malformed-geometry-fails-before-packing
  (let [row [0 0 0 0.25 0.75 0 0 1 1 1 1 1]]
    (doseq [[bad location] [[(conj row {}) "row 0"] [(assoc row 4 {}) "component 4"]]]
      (let [error (try
                    (with-redefs [path/draw-vertices (fn [_] [bad])]
                      (encode (ready-state) [rect]))
                    nil
                    (catch #?(:cljd Object :cljs :default :clj Exception) e e))]
        (is (= :validation-failure (:dao.postgraphics/reason (ex-data error))))
        (is (re-find (re-pattern location) (ex-message error))))))))
