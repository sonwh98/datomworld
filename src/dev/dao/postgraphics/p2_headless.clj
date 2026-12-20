(ns dao.postgraphics.p2-headless
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [dao.jing :as jing]
            [dao.postgraphics.p2-fox :as fox]
            [dao.postgraphics.p2-media :as media]
            [dao.postgraphics.p2-trace :as demo]
            [dao.postgraphics.p2-stencil :as stencil]
            [dao.postgraphics.p2-stage :as stage]
            [dao.stream.base64 :as base64])
  (:import [java.awt.image BufferedImage]
           [java.nio.file Files]
           [java.util Arrays]
           [javax.imageio ImageIO]))


(def ^:private root "test/fixtures/postgraphics/v11/p3/video")


(defn plane-input
  "One fixture sample as the headless harness inputs it: both plane uploads,
   the YUV conversion program and the sample's golden. dao.postgraphics.p3-replay
   builds the composed workload from the same inputs."
  [path]
  (let [read-bytes #(Files/readAllBytes (.toPath (io/file root %)))
        schema (edn/read-string (slurp (io/file root "media/colour-facts.edn")))
        {:keys [id descriptor planes golden]} (edn/read-string (slurp (io/file root path)))
        ten? (= :r16uint (:format (first planes)))
        {:keys [file byte-offset byte-length]} (:encoded golden)
        range-data (get-in schema [:ranges (:range descriptor) (if ten? 10 8)])
        fixture {:id id :ten? ten? :siting (get-in schema [:chroma-siting (:chroma-siting descriptor) :offset])
                 :levels ((juxt :y :c) range-data)
                 :matrix (get-in schema [:ycbcr (:matrix descriptor) :decode])
                 :golden (base64/encode (Arrays/copyOfRange ^bytes (read-bytes file)
                                                            (int byte-offset) (int (+ byte-offset byte-length))))
                 :planes (mapv (fn [plane] (assoc plane :payload (base64/encode (read-bytes (:file plane))))) planes)}]
    {:fixture (dissoc fixture :planes) :commands (media/trace fixture)}))


(defn- write-png!
  [path w h ^bytes pixels]
  (let [img (BufferedImage. w h BufferedImage/TYPE_INT_ARGB)]
    (doseq [y (range h) x (range w)
            :let [i (* 4 (+ x (* w y)))
                  r (bit-and 255 (aget pixels i))
                  g (bit-and 255 (aget pixels (+ i 1)))
                  b (bit-and 255 (aget pixels (+ i 2)))
                  a (bit-and 255 (aget pixels (+ i 3)))]]
      (.setRGB img x y (unchecked-int (bit-or (bit-shift-left a 24) (bit-shift-left r 16)
                                              (bit-shift-left g 8) b))))
    (ImageIO/write img "png" (io/file path))))


(defn- run-probe
  [{:keys [fixture commands] :as input}]
  (let [replay-fn (cond (= "fox-body" (namespace (:id fixture))) fox/replay
                        (contains? fixture :ten?) media/replay
                        (:planes fixture) stage/replay
                        :else stencil/replay)
        {:keys [pixels accounting]} (replay-fn fixture commands)
        delta (media/compare! fixture pixels)
        address (demo/history-address commands)
        [_ _ w h] (get-in (peek commands) [:dao.nao.wgpu/source :rect])]
    (write-png! (str "build/p2-headless/" (demo/artifact-name (:id fixture)) ".png") w h pixels)
    {:input (assoc input :history address :fixture (assoc (select-keys fixture [:id :golden :sample-mask :samples]) :peer (base64/encode pixels)))
     :result {:sample (:id fixture) :history address
              :pixel-digest (jing/blake3-bytes pixels) :max-delta delta :accounting accounting
              :samples (or (:samples fixture) (* w h))}}))


(defn -main
  [& _]
  (let [history (demo/trace)
        commands (demo/command-log history)
        facts (demo/facts-log)
        planes [(plane-input "sets/nv12-bt709-sdr-full/f0.sample.edn")
                (plane-input "sets/p010-bt709-sdr-padded/f0.sample.edn")]
        inputs (conj planes (stencil/input) (stage/input planes)
                     (fox/input :walk-tick-7) (fox/input :walk-tick-9))
        out (io/file "build/p2-headless/smoke.edn")]
    (demo/consume commands (demo/mock-peer facts))
    (io/make-parents out)
    (let [probes (mapv run-probe inputs)
          report {:gate :stream-smoke-and-fixture-probes :history (demo/history-address history)
                  :presentation (demo/observe facts :mock (demo/presentation-command history))
                  :facts (mapv #(dissoc % :dao.nao.wgpu/data) (demo/all-facts facts))
                  :fixture-probes (mapv :result probes)}]
      (spit out (pr-str report))
      (spit "build/p2-headless/media-inputs.edn" (pr-str (mapv :input probes)))
      (println (.getPath out) (:history report)))))
