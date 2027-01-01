(ns dao.postgraphics.gate4-portal-shaders-test
  "Gate 4 (Slice 0D) Tier 4, the p1 pattern: the frozen artifacts of
   `test/fixtures/postgraphics/gate4/` (the program hashes, the two shader
   sources, the WebGPU wire of the five frames and the goldens a real adapter
   answered) against the live lowering, and the goldens against the CPU
   compositor oracle within 2/255. The goldens lock the Risk-1 offscreen
   format decision: a lit textured pixel agrees with the oracle only if the
   mesh shader's `:linear` target and `:linear` image pairing is what the
   device really ran, and neither a shader-decoded nor a shader-encoded image
   could land within tolerance. `live-browser-readback` re-runs the harness
   on the JVM when POSTGRAPHICS_GATE4_LIVE=1."
  (:require
    #?(:cljd ["dart:io" :as io]
       :cljs ["fs" :as fs])
    #?(:cljd nil :clj [clojure.data.json :as json])
    #?(:cljs [cljs.reader :as edn]
       :default [clojure.edn :as edn])
    [clojure.test :refer [deftest is testing]]
    [dao.postgraphics.gate4-fixture :as fixture]
    [yang.postgraphics.wgpu.portal :as portal]
    [yang.postgraphics.wgpu.scene :as scene]
    [yang.postgraphics.wgpu.scene-world :as scene-world]
    [yang.postgraphics.wgpu.shaders.mesh :as mesh]))


(def ^:private tolerance
  "SDR channel tolerance, as the p1 harness allows."
  2)


(def ^:private boundary-probes
  "Probes deliberately on a region boundary, where the 3x3 neighbourhood is
   not flat by construction."
  #{[:a-sentinel [36 20]] [:a-sentinel [20 3]] [:c-hud-over-portal [39 12]]
    [:d-two-portals [19 40]]})


(def ^:private sentinel-frame
  "The one-portal frame with the sentinel probes and the lit Earth."
  (first fixture/tier4-frames))


(defn- read-file
  [path]
  #?(:cljd (.readAsStringSync (io/File. path))
     :cljs (fs/readFileSync path "utf8")
     :clj (slurp path)))


(defn- file
  [name]
  (str fixture/directory "/" name))


(defn- frozen-goldens
  []
  (edn/read-string (read-file (file "goldens.edn"))))


(defn- golden
  [label probe]
  (get-in (frozen-goldens) [:frames label probe]))


(defn- channel-diffs
  [expected actual]
  (mapv (fn [a b] (scene/mabs (- (double a) (double b)))) expected actual))


(defn- within?
  [expected actual]
  (and (= (count expected) (count actual))
       (every? #(<= % tolerance) (channel-diffs expected actual))))


(defn- program-by-id
  [id]
  (first (filter #(= id (:dao.nao.wgpu/id %)) fixture/programs)))


(deftest frozen-shader-content
  (let [live (fixture/hashes)]
    (is (= (edn/read-string (read-file (file "hashes.edn"))) live))
    (doseq [[name wgsl] fixture/shader-files]
      (is (= (read-file (file name)) wgsl) name))
    (doseq [[id digest] live
            :let [program (program-by-id (keyword id))]]
      (is (= [id digest] [(fixture/id-text (:dao.nao.wgpu/id program))
                          (:dao.nao.wgpu/digest program)])))
    (testing "the mesh source is the emitter's default, byte-identical to p1's frozen mesh-linear"
      (let [frozen (get fixture/shader-files "mesh.wgsl")]
        (is (= (mesh/emit {}) frozen))
        (is (= (mesh/emit {:target :linear :image :linear}) frozen))
        (is (= (read-file "test/fixtures/postgraphics/p1/mesh-linear.wgsl") frozen)
            "no P1 hash moves")))))


(deftest frozen-wire-matches-the-live-lowering
  (let [frozen (fixture/parse-json (read-file (file "wire.json")))
        live (fixture/wire-json-data {:frames (mapv fixture/tier4-wire fixture/tier4-frames)})]
    (is (= live frozen) "the frozen wire is the live lowering, byte for byte")
    (doseq [[a b] (map vector (get live "frames") (get frozen "frames"))]
      (is (= a b) (get a "label")))))


(deftest offscreen-color-is-a-linear-sampled-attachment
  (testing "the mesh program is the :linear/:linear emission and fs_image samples through a filtering sampler"
    (is (= (:dao.nao.wgpu/digest (program-by-id :scene-world/mesh))
           (:dao.nao.wgpu/digest (first (filter #(= :scene-world/mesh (:dao.nao.wgpu/id %))
                                                (scene-world/scene-programs))))))
    (is (= [[1 1] :sampler #{:fragment} {:kind :filtering}]
           (first (filter #(= :sampler (second %)) (:dao.nao.wgpu/bindings (program-by-id :draw2d/image)))))))
  (doseq [frame fixture/tier4-frames
          :let [wire (fixture/tier4-wire frame)
                textures (into {} (map (juxt :id identity))
                               (filter #(= "texture" (:kind %)) (:resources wire)))
                offscreen (vec (keep (fn [step]
                                       (when (:depth-stencil step)
                                         (get-in step [:colors 0 :target])))
                                     (:steps wire)))]]
    (testing (:label wire)
      (doseq [target offscreen
              :let [color (get textures target)]]
        (is (some? color) (pr-str target))
        (is (= "rgba8unorm-srgb" (:format color)))
        (is (every? (set (:usage color)) ["render-attachment" "sampled"])))
      (is (= offscreen
             (mapv (fn [op] (first (keep #(when (= [1 0] (first %)) (get-in % [1 :resource])) (:bind op))))
                   (filter #(= "draw2d/image" (:program %)) (:ops (last (:steps wire))))))
          "the root composite samples exactly the offscreen colors, in painter order"))))


(deftest goldens-match-the-cpu-oracle
  (let [frozen (frozen-goldens)]
    (is (seq (:adapter frozen)) "the goldens name the adapter that answered")
    (doseq [frame fixture/tier4-frames
            :let [label (name (:label frame))
                  expected (fixture/tier4-expected frame)]]
      (testing label
        (doseq [probe (:probes frame)
                :let [captured (get-in frozen [:frames label probe])]]
          (is (some? captured) (pr-str probe))
          (is (within? (get expected probe) captured)
              (str probe " golden " captured " cpu " (get expected probe)
                   " diff " (channel-diffs (get expected probe) captured))))))))


(deftest goldens-encode-the-criteria
  (testing "(a) the sentinel survives outside the portal and the HUD, exactly"
    (is (every? #(= fixture/sentinel (golden "a-sentinel" %)) [[0 0] [63 47] [36 20] [20 3]]))
    (is (= fixture/sentinel (golden "c-hud-over-portal" [39 12])))
    (is (= fixture/sentinel (golden "d-two-portals" [60 46]))))
  (testing "(b) the coplanar frames: B wins under less-equal, A wins under less"
    (is (every? #{[0 255 0 255]} (map #(golden "b-coplanar-less-equal" %) [[0 0] [8 8] [15 15] [3 12]])))
    (is (every? #{[255 0 0 255]} (map #(golden "b-coplanar-less" %) [[0 0] [8 8] [15 15] [3 12]]))))
  (testing "(c) the environment clear, the lit Earth and the HUD"
    (is (= fixture/background-bytes (golden "a-sentinel" [5 5])) "the clear between the meshes")
    (is (= [255 255 255 255] (golden "c-hud-over-portal" [44 12])) "the opaque HUD outside")
    (is (not= (golden "a-sentinel" [19 23]) (golden "c-hud-over-portal" [20 16]))
        "a HUD-blended Earth pixel differs from an unblended one"))
  (testing "(d) the second portal wins the overlap with its own camera's pixels"
    (is (not= (golden "d-two-portals" [17 23]) (golden "d-two-portals" [34 27]))
        "portal 1's Earth and portal 2's Earth under the HUD differ")
    (is (= fixture/background-bytes (golden "d-two-portals" [16 30]))
        "portal 2's clear leaves portal 1's exclusive region untouched")))


(deftest goldens-lock-the-offscreen-format-decision
  (let [probe [19 23]
        captured (golden "a-sentinel" probe)
        linear (fixture/cpu-decode-bytes captured)
        ;; A shader-encoded image (:target :srgb-unorm) would be encoded once
        ;; more by the attachment.
        twice-encoded (mapv fixture/cpu-quant (scene/linear->srgb (scene/linear->srgb linear)))
        ;; A shader-decoded image (:image :srgb-unorm) would decode the
        ;; hardware-decoded texel again; the oracle answers that through the
        ;; texture the device would have to store to produce that texel.
        twice-decoded (fn [byte]
                        (-> [(double (/ (double byte) 255.0)) 0.0 0.0 1.0]
                            scene/srgb->linear scene/srgb->linear scene/linear->srgb first fixture/cpu-quant))
        alt-textures (update-in fixture/textures [:gate4/earth :rgba]
                                (fn [rgba]
                                  (vec (map-indexed (fn [i b] (if (= 3 (mod i 4)) 255 (twice-decoded b)))
                                                    rgba))))
        alt-res (portal/lower-portal-fragment (:ui-world sentinel-frame)
                                              (assoc fixture/lower-opts :programs fixture/programs
                                                     :textures alt-textures))
        alt-pixel (get (fixture/cpu-composite-root alt-res (:hud sentinel-frame)) probe)]
    (is (= :ok (:status alt-res)))
    (is (within? (get (fixture/tier4-expected sentinel-frame) probe) captured) "the oracle itself agrees")
    (is (not (within? twice-encoded captured))
        (str "a shader-encoded image would answer " twice-encoded))
    (is (not (within? alt-pixel captured))
        (str "a shader-decoded image would answer " alt-pixel))))


(deftest probes-sit-away-from-region-boundaries
  (doseq [frame fixture/tier4-frames
          probe (:probes frame)
          :when (not (boundary-probes [(:label frame) probe]))]
    (is (fixture/tier4-interior? frame probe)
        (str (:label frame) " " (pr-str probe) " sits on a region boundary"))))


#?(:cljd nil :clj
   (defn- live-readback
     "Spawn the harness with the live wire on stdin; answer the parsed capture.
      Chrome's stderr is inherited, never piped."
     []
     (let [node (or (System/getenv "POSTGRAPHICS_NODE") "node")
           process (-> (ProcessBuilder. [node "test/fixtures/postgraphics/gate4/browser.mjs"])
                       (.redirectError java.lang.ProcessBuilder$Redirect/INHERIT)
                       .start)
           _ (with-open [out (.getOutputStream process)]
               (spit out (fixture/tier4-wire-json)))
           stdout (slurp (.getInputStream process))
           done (.waitFor process 120 java.util.concurrent.TimeUnit/SECONDS)]
       (when-not done
         (.destroyForcibly process)
         (throw (ex-info "browser.mjs timed out" {})))
       (if (zero? (.exitValue process))
         (json/read-str stdout :key-fn keyword)
         (throw (ex-info "browser.mjs failed" {:exit (.exitValue process) :stdout stdout}))))))


(deftest live-browser-readback
  #?(:cljd nil :clj
     (if (= "1" (System/getenv "POSTGRAPHICS_GATE4_LIVE"))
       (let [{:keys [adapter samples]} (live-readback)
             frozen (:frames (frozen-goldens))]
         (println "Gate 4 browser" adapter)
         (is (= (count fixture/tier4-frames) (count samples)))
         (doseq [frame fixture/tier4-frames
                 :let [label (name (:label frame))
                       sample (first (filter #(= label (:label %)) samples))
                       expected (fixture/tier4-expected frame)]]
           (is (some? sample) label)
           (is (= (count (:probes frame)) (count (:pixels sample))) label)
           (doseq [[probe pixel] (map vector (:probes frame) (:pixels sample))]
             (is (within? (get expected probe) pixel)
                 (str label " " (pr-str probe) " gpu " pixel " cpu " (get expected probe)))
             (is (within? (get-in frozen [label probe]) pixel)
                 (str label " " (pr-str probe) " gpu " pixel " golden")))))
       (is true "Gate 4 live browser readback skipped (set POSTGRAPHICS_GATE4_LIVE=1 to run)"))
     :default
     (is true "Gate 4 live browser readback runs on JVM with POSTGRAPHICS_GATE4_LIVE=1")))
