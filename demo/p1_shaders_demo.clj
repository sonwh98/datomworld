(ns p1-shaders-demo
  (:require
    [clojure.data.json :as json]
    [clojure.edn :as edn]
    [dao.postgraphics.math :as math]
    [dao.postgraphics.p1-fixture :as fixture]
    [yang.postgraphics.wgpu.shaders.depth :as depth]))


(defn- camera
  [mode]
  (let [projection (depth/perspective 1.5 2.4 1 30 mode)]
    (assoc (depth/convention mode)
           :projection projection
           :inverse (math/mat4-invert projection))))


(println (json/write-str
           {:shaders (fixture/corpus)
            :live (fixture/hashes)
            :frozen (edn/read-string (slurp (str fixture/directory "/hashes.edn")))
            :depth (mapv camera [:standard :reverse])}))
