(ns bench.postgraphics.p2-w2
  "W2 comparison through the final contiguous bytes. Both arms start with
   the same warmed, admitted 1,000-draw plan. The canonical arm translates
   the actual ordered records at the packing seam. Both arms use the same
   descriptor and payload mix."
  (:require [bench.postgraphics.p0-common :as common]
            [bench.postgraphics.p0-w2 :as frozen]
            [dao.host.bytes :as bytes]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.word :as word]
            [dao.postgraphics.binary :as binary]
            [dao.postgraphics.wgpu-renderer :as renderer]
            [dao.stream.base64 :as base64]))


(defn- reference
  [category id]
  {:resource [category id] :generation 1 :revision word/one})


(defn- uv-state
  [{:keys [x y w h min-depth max-depth]}]
  [x y w h min-depth max-depth])


(defn- draw-command
  [{:keys [pipeline uniforms vertex texture viewport scissor lights draw]}]
  (let [{:keys [vertex-count instance-count first-vertex]} draw
        uniform (assoc (reference :w2/buffer (:buffer-id uniforms)) :size 192
                       :dynamic-offset (:arena-offset uniforms))
        sampled (reference :w2/texture (:view-id texture))
        sample {:sampler {:min :linear :mag :linear :address :clamp-to-edge}}]
    {:program [:w2/program (:pipeline-id pipeline)]
     :entry {:vertex "vs_main" :fragment "fs_main"}
     :state {:targets [{:format :bgra8unorm}]
             :depth-stencil {:format :depth32float :compare :less :write? true}}
     :bind (cond-> {[0 0] uniform [1 0] sampled [1 1] sample}
             lights (assoc [2 0] (assoc (reference :w2/buffer (:buffer-id lights))
                                        :offset (word/from-number (:offset lights))
                                        :size (+ 48 (* 48 (:count lights))))))
     :vertices {0 (assoc (reference :w2/buffer (:buffer-id vertex))
                         :offset (word/from-number (:offset vertex)) :size (* 48 vertex-count))}
     :dao.nao.wgpu/stencil-reference 0
     :viewport (uv-state viewport) :scissor ((juxt :x :y :w :h) scissor)
     :draw {:count vertex-count :first first-vertex :instances instance-count}}))


(defn- record-draws
  [records]
  (first
    (reduce (fn [[draws pending] {:keys [op] :as record}]
              (case op
                (:begin-pass :end-pass) [draws pending]
                :draw [(conj draws (draw-command (assoc pending :draw record))) {}]
                [draws (assoc pending op record)]))
            [[] {}] records)))


(defn- canonical-pack
  [_ request records _]
  (let [draws (record-draws records)]
    (when-not (= 1000 (count draws))
      (throw (ex-info "Unexpected W2 record count" {:draws (count draws)})))
    (command/canonical-bytes
      {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/epoch 1
       :dao.nao.wgpu/request (word/from-number request)
       :dao.nao.wgpu/attempt :w2/frame :dao.nao.wgpu/present? true
       :dao.nao.wgpu/surface {:slot :main :generation 1}
       :dao.nao.wgpu/steps
       [{:kind :render
         :colors [{:target :surface :load :clear :store :store :clear [0 0 0 1]}]
         :depth-stencil {:target {:resource :w2/depth :generation 1
                                  :dao.nao.wgpu/expected-revision word/one
                                  :dao.nao.wgpu/next-revision [2 0]}
                         :depth-load :clear :depth-store :store :depth-clear 1}
         :ops draws}]})))


(defn- run-arm
  [pack state plan reference arm run frames]
  (with-redefs [binary/encode-commands pack]
    (frozen/measure #(frozen/encode state plan) reference arm run frames)))


(defn run-benchmark!
  []
  (let [pilot? (= "1" (common/env "W2_PILOT"))
        warm (if pilot? 2 200)
        frames (if pilot? 5 2000)
        runs (if pilot? 1 3)
        plan (frozen/plan)
        state (first (renderer/encode-frame (frozen/ready) plan frozen/metadata))
        packs {:baseline binary/encode-commands :canonical canonical-pack}
        reference (into {} (map (fn [[arm pack]]
                                  [arm (with-redefs [binary/encode-commands pack]
                                         (frozen/encode state plan))])) packs)
        started (common/measured-at)]
    (spit "build/p2-w2/canonical.b64" (base64/encode (:canonical reference)))
    (spit "build/p2-w2/baseline.b64" (base64/encode (:baseline reference)))
    (doseq [arm [:baseline :canonical]]
      (run-arm (packs arm) state plan (reference arm) arm :warm warm))
    (let [run (fn [n arm] (run-arm (packs arm) state plan (reference arm) arm n frames))
          results (mapv (fn [n] (into {} (map #(vector % (run n %))) [:baseline :canonical]))
                        (range 1 (inc runs)))
          checks (mapv (fn [{baseline :baseline canonical :canonical}]
                         (let [candidate (get-in canonical [:stats :p95])
                               matched (get-in baseline [:stats :p95])
                               ratio (/ candidate matched)]
                           {:p95-ms candidate :baseline-p95-ms matched :ratio ratio
                            :within-bounds? (and (<= candidate 500.0) (<= ratio 2.50))}))
                       results)
          report {:measured-at started :pilot? pilot? :warm warm :frames frames :runs results
                  :draws 1000 :mix {:textured-quads 400 :plain-triangles 400 :lit-triangles 200}
                  :bytes (update-vals reference bytes/length)
                  :bounds {:p95-limit-ms 500.0 :matched-ratio-limit 2.50}
                  :declared-cost-anchor {:canonical-p95-ms 415.703 :ratio 2.2004 :capture "338e8d577"}
                  :seam-report {:gated? false :directional? true
                                :renderer-to-stub-p95-ms 132.517
                                :canonical-pack-at-record-seam-p95-ms 257.264
                                :layout2-pack-at-record-seam-p95-ms 55.924
                                :packing-seam-ratio 4.60}
                  :gate-checks checks :within-bounds? (every? :within-bounds? checks)
                  :gc-scope :includes-byte-parity :ffi-gpu-wait :absent :end-to-end :unmeasured}]
      (spit "build/p2-w2/results.edn" (pr-str report))
      (prn (dissoc report :runs)))))
