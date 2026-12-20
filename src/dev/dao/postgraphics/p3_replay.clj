(ns dao.postgraphics.p3-replay
  "Emit the U5 workload streams once, before opening any GPU handler."
  (:require [clojure.data.json :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.flat-codec :as flat]
            [dao.postgraphics.p2-fox :as fox]
            [dao.postgraphics.p2-stencil :as stencil]
            [dao.postgraphics.p2-trace :as trace]
            [dao.stream.base64 :as base64]
            [yang.postgraphics.wgpu.shaders.media :as media])
  (:import [java.nio.file Files]
           [java.util Arrays]))


(defn- file-bytes
  [file]
  (Files/readAllBytes (.toPath (io/file file))))


(defn- nv12
  []
  (let [root "test/fixtures/postgraphics/v11/p3/video"
        {:keys [descriptor planes golden]}
        (edn/read-string (slurp (io/file root "sets/nv12-bt709-sdr/f0.sample.edn")))
        [w h] (:extent descriptor)
        puts (mapv (fn [{:keys [role stride file]}]
                     (command/plane-resource
                       {:dao.nao.wgpu/id role :dao.nao.wgpu/next-revision [1 0]}
                       {:storage :nv12 :extent [w h] :role role :stride stride
                        :data (file-bytes (io/file root file))}))
                   planes)
        bind (into {} (map-indexed (fn [i put]
                                     [[0 i] {:resource (:dao.nao.wgpu/id put)
                                             :generation (inc i) :revision [1 0]}])
                                   puts))
        target {:resource :video/rgba :generation 3}
        {:keys [file byte-offset byte-length]} (:encoded golden)
        oracle (file-bytes (io/file root file))]
    {:fixture {:golden (base64/encode (Arrays/copyOfRange oracle (int byte-offset)
                                                         (int (+ byte-offset byte-length))))}
     :commands (trace/envelope
                 (into puts
                       [{:dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/action :put
                         :dao.nao.wgpu/kind :texture :dao.nao.wgpu/id :video/rgba
                         :dao.nao.wgpu/extent [w h 1] :dao.nao.wgpu/format :rgba8unorm
                         :dao.nao.wgpu/usage #{:render-attachment :copy-src}
                         :dao.nao.wgpu/next-revision [1 0]}
                        (trace/program :video/nv12 (media/sdr-wgsl :nv12 descriptor)
                                       (media/bindings :nv12 :fragment false) [])
                        {:dao.nao.wgpu/op :dao.nao.wgpu/pass
                         :dao.nao.wgpu/steps
                         [{:kind :render
                           :colors [{:target (assoc target :dao.nao.wgpu/expected-revision [1 0]
                                                           :dao.nao.wgpu/next-revision [2 0])
                                     :load :clear :store :store :clear [0 0 0 1]}]
                           :ops [{:program :video/nv12 :entry {:vertex "fullscreen" :fragment "fragment_main"}
                                  :dao.nao.wgpu/stencil-reference 0 :draw {:count 3} :bind bind}]}]}
                        {:dao.nao.wgpu/op :dao.nao.wgpu/readback :dao.nao.wgpu/format :rgba8unorm
                         :dao.nao.wgpu/source (assoc target :revision [2 0] :rect [0 0 w h])}]))}))


(defn- emit!
  [dir [id {:keys [fixture commands]}]]
  (let [{:keys [bytes refusal]} (flat/encode commands)
        [_ _ w h] (get-in (peek commands) [:dao.nao.wgpu/source :rect])]
    (when refusal
      (throw (ex-info "U1 codec refused a replay workload" {:id id :refusal refusal})))
    (with-open [out (io/output-stream (io/file dir (str id ".dwgb")))]
      (.write out ^bytes bytes))
    {:id id :extent [w h] :readback-request (first (:dao.nao.wgpu/request (peek commands)))
     :oracle (:golden fixture) :oracle-mask (:sample-mask fixture)}))


(defn -main
  [& [output]]
  (let [dir (io/file (or output "build/p3-replay"))]
    (.mkdirs dir)
    (spit (io/file dir "manifest.json")
          (json/write-str (mapv #(emit! dir %)
                                [["a" (fox/input :walk-tick-7)]
                                 ["b" (stencil/input)]
                                 ["c" (nv12)]])))))
