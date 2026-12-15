(ns bench.postgraphics.p0-w2
  (:require [bench.postgraphics.p0-common :as common]
            [dao.host.bytes :as bytes]
            [dao.postgraphics.binary :as b]
            [dao.postgraphics.lowering :as lower]
            [dao.postgraphics.mock-wgpu :as mock]
            [dao.postgraphics.wgpu-renderer :as renderer]
            [dao.stream.ringbuffer :as rb]
            #?(:jolt [jolt.scheme :as scheme])))


#?(:jolt (def compile-writer scheme/eval-string)
   :default (declare compile-writer))


(def config
  {:f32-bits (compile-writer
               "(lambda (x) (let ([b (make-bytevector 4)])
                  (bytevector-ieee-single-set! b 0 (inexact x) (endianness little))
                  (bytevector-u32-ref b 0 (endianness little))))")
   :viewport-size [64 64] :supports-render-targets? true :supports-image? true
   :generation-id "g" :generation-id-fn (constantly "recovered")})


(defn ring
  []
  (:dao.stream/handle (rb/create! {:dao.stream/type rb/transport-type rb/capacity-key 256})))


(defn ready
  []
  (let [events (ring) effects (ring)
        r (renderer/bind (ring) events effects (assoc config :signal-handle (ring)))
        host (mock/step-until-blocked (mock/bootstrap (mock/bind effects events {:layout 2})))
        attached (-> (renderer/step-until-blocked r)
                     (renderer/handle-effect {:effect :wgpu/attach-surface :surface/id :primary
                                              :device-epoch 1 :width 64 :height 64})
                     renderer/step-until-blocked)]
    (mock/step-until-blocked host)
    (renderer/step-until-blocked attached)))


(defn plan
  []
  (let [quad {:op/kind :draw3d/mesh :fill [1 1 1 1]
              :vertices [[0 0 0] [1 0 0] [1 1 0] [0 1 0]]
              :indices [[0 1 2] [0 2 3]] :uvs [[0 0] [1 0] [1 1] [0 1]]
              :texture/source {:width 1 :height 1 :rgba (b/frozen [128 64 32 255])
                               :cache-key :sprite}}
        mesh {:op/kind :draw3d/mesh :vertices [[0 0 0] [1 0 0] [0 1 0]]
              :indices [[0 1 2]] :fill [1 0 0 1]}
        camera {:op/kind :camera3d/set :camera3d/projection :perspective
                :camera3d/fov 45.0 :camera3d/near 0.1 :camera3d/far 10.0
                :camera3d/position [0 0 2]}
        frame (vec (concat
                     [camera] (repeat 400 quad) (repeat 400 mesh)
                     [{:op/kind :state/lighting-enable :enabled true}
                      {:op/kind :light/ambient :color [1 1 1]}]
                     (repeat 200 (assoc mesh :normals (vec (repeat 3 [0 0 1]))))))]
    (lower/lower-frame frame config)))


(def metadata {:generation-id "g" :submission-id 0})


(def integer-bounds
  {:u8 [0 255] :i32 [-2147483648 2147483647] :u32 [0 4294967295]
   :attachment [-1 b/max-id] :id [1 b/max-id] :id0 [0 b/max-id]
   :u64 [0 b/max-id]})


(defn record-writer
  [[code [op fields]]]
  (let [offsets (reductions + 2 (map #(b/widths (second %)) fields))
        emit (fn [[k t] offset]
               (let [setter (case t :u8 "u8" :i32 "s32" :u32 "u32" :f32 "ieee-single"
                                  :u64 "u64" "s64")
                     [lo hi] (integer-bounds t)
                     valid (if (= t :f32) "(real? v)"
                               (str "(and (integer? v) (exact? v) (<= " lo " v " hi "))"))]
                 (str "(let ([v (lookup r (keyword #f \"" (name k) "\"))]) "
                      "(unless " valid " (error 'flat-packer \"Invalid field " (name k) "\" v)) "
                      "(bytevector-" setter "-set! buf (+ pos " offset ") "
                      (if (= t :f32) "(inexact v)" "v")
                      (when-not (= t :u8) " (endianness little)") ")) ")))
        width (last offsets)]
    [op {:width width
         :write (compile-writer
                  (str "(lambda (buf pos r lookup) "
                       "(bytevector-u16-set! buf pos " code " (endianness little)) "
                       (apply str (map emit fields offsets)) "(+ pos " width "))"))}]))


(def writers
  (into {} (map record-writer (merge (dissoc b/command-layouts 13)
                                     b/layout-2-command-layouts))))


(def header
  (compile-writer "(lambda (array req) (let ([buf (jolt-array-vec array)])
                              (bytevector-u32-set! buf 0 2 (endianness little))
                              (bytevector-s64-set! buf 4 req (endianness little)) buf))"))


(def compare-bytes
  (compile-writer "(lambda (a b)
                    (if (bytevector=? (jolt-array-vec a) (jolt-array-vec b)) 0 1))"))


(defn packer
  [cfg rs]
  (let [size (reduce + 12 (map #(get-in writers [(:op %) :width]) rs))]
    (fn [pack-config req records profile]
      (b/check! (= profile :layout-2) "Unexpected layout")
      (b/check! (b/id? req) "Invalid request ID")
      (b/check! (and (fn? (:f32-bits cfg))
                     (identical? (:f32-bits cfg) (:f32-bits pack-config)))
                "Unexpected f32 converter")
      (let [array (bytes/alloc size)
            buf (header array req)
            end (reduce (fn [pos r]
                          (let [writer (writers (:op r))]
                            (b/check! writer "Unknown opcode")
                            ((:write writer) buf pos r get)))
                        12 records)]
        (when-not (= end size) (throw (ex-info "Width drift" {:end end :size size})))
        ;; Publish the array once. No writer retains its backing.
        array))))


(defn encode
  [s p]
  (let [submit (last (second (renderer/encode-frame s p metadata)))]
    (when-not (= :wgpu/submit-frame (:effect submit)) (throw (ex-info "Missing submission" {})))
    (:cmd-bytes submit)))


(def order [:baseline :flat :baseline :flat :baseline :flat])


(defn measure
  [frame reference arm run n]
  (let [stop (common/observe!)
        samples (loop [i 0 out []]
                  (if (= i n)
                    out
                    (let [start (common/now)
                          actual (frame)
                          ms (- (common/now) start)]
                      (when-not (zero? (compare-bytes reference actual))
                        (throw (ex-info "Command parity failed"
                                        {:arm arm :run run :frame i
                                         :expected (alength reference) :actual (alength actual)})))
                      (recur (inc i) (conj out ms)))))
        gc (stop identity)
        stats (common/stats samples)]
    (println arm run stats gc)
    (flush)
    {:stats stats :gc gc :samples samples}))


(defn ratio
  [flat baseline]
  (/ (:p95 flat) (:p95 baseline)))


(defn -main
  []
  (let [p (plan)
        _ (when-not (= [1000] (mapv #(count (:draws %)) (:passes p)))
            (throw (ex-info "Unexpected pass sizes" {:sizes (mapv #(count (:draws %)) (:passes p))})))
        ;; Prime caches once. Every invocation starts from the same immutable state.
        s (first (renderer/encode-frame (ready) p metadata))
        baseline b/encode-commands
        captured (atom nil)
        reference (with-redefs [b/encode-commands
                                (fn [cfg req rs profile]
                                  (let [counts (frequencies (map :op rs))]
                                    (println :records counts)
                                    (when-not (= [1 1000 200] (mapv counts [:begin-pass :draw :lights]))
                                      (throw (ex-info "Wrong mix" counts))))
                                  (reset! captured [cfg req rs profile])
                                  (baseline cfg req rs profile))]
                    (encode s p))
        [cfg req rs profile] @captured
        flat (packer cfg rs)
        arms {:baseline #(baseline cfg req rs profile)
              :flat #(flat cfg req rs profile)}
        run-arm (fn [arm run n] (measure (arms arm) reference arm run n))]
    (doseq [arm [:baseline :flat]] (run-arm arm :warm 200))
    (let [started (common/measured-at)
          runs (reduce (fn [acc arm]
                         (update acc arm conj (run-arm arm (inc (count (acc arm))) 2000)))
                       {:baseline [] :flat []} order)
          extract (fn [k] (into {} (map (fn [[arm xs]] [arm (mapv k xs)]) runs)))
          samples (extract :samples)
          stats (extract :stats)
          pooled (into {} (map (fn [[arm xs]] [arm (common/stats (mapcat identity xs))]) samples))
          ratios (mapv ratio (:flat stats) (:baseline stats))
          r (ratio (:flat pooled) (:baseline pooled))]
      (common/write-results!
        "w2-packing" {:command (common/env "P0_COMMAND")
                      :measured-at started
                      :scope "Packing only on the same prebuilt record vector"
                      :flat-validation "Layout, request ID, opcodes, field types and domains, configured IEEE float converter and final width"
                      :widths "12 byte header, u16 opcode plus binary/widths for command-layouts and layout-2-command-layouts. Size computed once for the admitted records."
                      :passes 1 :draws 1000 :cmd-bytes (alength reference)
                      :mix {:textured-quads 400 :solid-triangles 400 :lit-triangles 200}
                      :payload "1x1 RGBA8 texture. Quad 4 vertices/6 indices, triangles 3/3. Expanded Packed12F 288/144 bytes per draw, no index buffer. 192 byte uniforms per draw before alignment."
                      :warm-per-arm 200 :order order :cadence :back-to-back
                      :parity "Chez bytevector=? outside timing against the same production reference"
                      :parity-checks (into {} (map (fn [[arm xs]] [arm (reduce + (map count xs))]) samples))
                      :samples samples :gc (extract :gc) :runs-ms stats :pooled-ms pooled
                      :p95-ratios ratios :p95-ratio r
                      :gc-scope :whole-run-including-parity-and-sample-bookkeeping
                      :gates {:p95-limit-ms 2.0 :matched-ratio-limit 1.10
                              :falsified (boolean (or (some #(> (:p95 %) 2.0) (:flat stats))
                                                      (some #(> % 1.10) ratios)
                                                      (> (:p95 (:flat pooled)) 2.0)
                                                      (> r 1.10)))}}))))
