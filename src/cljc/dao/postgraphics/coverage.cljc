(ns dao.postgraphics.coverage
  (:require [dao.postgraphics.font :as font]))


(def ^:private draw-2d-kinds
  #{:draw/fill-rect :draw/stroke-rect :draw/fill-circle :draw/stroke-circle
    :draw/path :draw/image :draw/text :draw/mesh-2d})


(def ^:private draw-3d-kinds
  #{:draw3d/mesh :draw3d/triangles :draw3d/lines})


(defn- draw-font-atlas
  [draw]
  (or (:font/atlas draw) (get-in draw [:op :font/atlas])))


(defn- shadow-material-unsupported?
  [draw]
  (and (= :draw3d/mesh (:op/kind draw))
       (get-in draw [:op :shadow/source])
       (or (:texture draw) (:lighting-enabled draw))))


(defn frame-supported?
  "Whole-frame capability predicate (v10 §2.5). Evaluated before minting any
   resource effects or executing any pass so unsupported frames fail atomically
   with :wgpu/unsupported and zero side effects."
  [caps lowered]
  (cond
    (and (not (true? (:stencil-clip-post caps)))
         (some #(and (= :draw/post (:op/kind %))
                     (or (:stencil-clip %) (seq (:stencil-clips %))))
               (mapcat :draws (:passes lowered))))
    {:supported? false :capability :stencil-clip-post
     :reason "Backend does not support stencil-clipped post-processing"}

    (nil? caps)
    {:supported? true}

    :else
    (let [cap? #(true? (get caps %))
          passes (:passes lowered)
          draws (into [] (mapcat :draws) passes)
          has-offscreen? (boolean (some #(not= :default (:target % :default)) passes))
          has-2d-before-3d? (loop [seen-2d? false ds draws]
                              (if-let [d (first ds)]
                                (let [k (:op/kind d)]
                                  (cond
                                    (and seen-2d? (contains? draw-3d-kinds k)) true
                                    (contains? draw-2d-kinds k) (recur true (next ds))
                                    :else (recur seen-2d? (next ds))))
                                false))
          has-stencil? (boolean (some #(or (:stencil-clip %) (seq (:stencil-clips %))) draws))
          has-instanced? (boolean (some #(seq (get-in % [:op :instances])) draws))
          has-mesh-2d? (boolean (some #(= :draw/mesh-2d (:op/kind %)) draws))
          has-msdf? (boolean (some #(and (= :draw/text (:op/kind %))
                                         (or (= :msdf (or (get-in % [:font/atlas :atlas/kind])
                                                          (get-in % [:op :font/atlas :atlas/kind])))
                                             (pos? (or (:halo-width %)
                                                       (get-in % [:op :halo-width])
                                                       0))))
                                   draws))
          has-lit-3d? (boolean (some #(and (= :draw3d/mesh (:op/kind %)) (:lighting-enabled %)) draws))
          has-shadowed-3d? (boolean (some #(and (= :draw3d/mesh (:op/kind %))
                                                (some? (get-in % [:op :shadow/source])))
                                          draws))
          has-post? (boolean (some #(= :draw/post (:op/kind %)) draws))
          has-region-write? (boolean (or (:write-texture-region? lowered) (seq (:atlas-updates lowered))))
          has-lru? (boolean (:lru-eviction? lowered))]
      (cond
        (some shadow-material-unsupported? draws)
        {:supported? false :capability :mesh-3d-shadowed
         :reason :shadowed-mesh-requires-untextured-unlit}
        (and (:mesh-3d-light-limit caps)
             (some #(and (= :draw3d/mesh (:op/kind %)) (:lighting-enabled %)
                         (> (count (:lights %)) (:mesh-3d-light-limit caps))) draws))
        {:supported? false :capability :mesh-3d-lit :reason :mesh-light-limit-exceeded}
        (and has-offscreen? (not (cap? :offscreen-target-transitions)))
        {:supported? false :capability :offscreen-target-transitions
         :reason "Backend does not support offscreen target transitions"}
        (and has-2d-before-3d? (not (cap? :mixed-2d-3d-order)))
        {:supported? false :capability :mixed-2d-3d-order
         :reason "Backend does not support mixed 2D/3D draw ordering"}
        (and has-stencil? (not (cap? :stencil-clip)))
        {:supported? false :capability :stencil-clip
         :reason "Backend does not support stencil clipping"}
        (and has-instanced? (not (cap? :instanced-2d)))
        {:supported? false :capability :instanced-2d
         :reason "Backend does not support instanced 2D rendering"}
        (and has-mesh-2d? (not (cap? :mesh-2d)))
        {:supported? false :capability :mesh-2d
         :reason "Backend does not support 2D mesh rendering"}
        (and has-msdf? (not (cap? :msdf-glyph)))
        {:supported? false :capability :msdf-glyph
         :reason "Backend does not support MSDF glyph rendering"}
        (and (false? (:custom-font-atlas caps (not= 1 (:version caps))))
             (some #(and (= :draw/text (:op/kind %))
                         (not (font/embedded-atlas? (draw-font-atlas %))))
                   draws))
        {:supported? false :capability :custom-font-atlas
         :reason "Backend supports only default font text"}

        (and (false? (:gpu-font-atlas caps))
             (some #(and (= :draw/text (:op/kind %))
                         (vector? (:atlas/texture (draw-font-atlas %))))
                   draws))
        {:supported? false :capability :gpu-font-atlas
         :reason "Browser WebGPU requires a static map for :font/atlas :atlas/texture"}

        (and has-lit-3d? (not (cap? :mesh-3d-lit)))
        {:supported? false :capability :mesh-3d-lit
         :reason "Backend does not support lit 3D meshes"}
        (and has-shadowed-3d? (not (cap? :mesh-3d-shadowed)))
        {:supported? false :capability :mesh-3d-shadowed
         :reason "Backend does not support shadowed 3D meshes"}
        (and has-post? (not (cap? :layout-2-post)))
        {:supported? false :capability :layout-2-post
         :reason "Backend does not support layout-2 post-processing"}
        (and has-region-write? (not (cap? :write-texture-region)))
        {:supported? false :capability :write-texture-region
         :reason "Backend does not support partial texture region writes"}
        (and has-lru? (not (cap? :lru-eviction)))
        {:supported? false :capability :lru-eviction
         :reason "Backend does not support LRU texture eviction"}
        :else {:supported? true}))))
