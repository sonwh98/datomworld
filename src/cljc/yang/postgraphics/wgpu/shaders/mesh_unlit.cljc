(ns yang.postgraphics.wgpu.shaders.mesh-unlit
  (:require
    [yang.postgraphics.wgpu.shaders.source :as source]
    [yang.wgsl :as wgsl]))


(defn mesh-unlit-module
  "Build the `yang.wgsl` EDN module for unlit mesh and depth-image
   visualization. Shares the mesh matrix, vertex and texture bindings and omits
   the lighting storage binding."
  [{:keys [target image] :or {target :linear image :linear}}]
  [:wgsl/module
   source/mesh-bindings-edn
   (source/mesh-image-edn image)
   (source/output-transfer-edn target)
   [:struct :Fragment
    [[:position :vec4f {:builtin :position}]
     [:uv :vec2f {:location 0}]
     [:color :vec4f {:location 3}]]]
   [:fn :vs_main [[:v :Vertex]] :Fragment {:stage :vertex}
    [:return [:call :Fragment
              [:* [:. :matrices :mvp] [:call :vec4 [:. :v :position] 1.0]]
              [:. :v :uv]
              [:. :v :color]]]]
   [:fn :fs_main [[:f :Fragment]] [:vec4f {:location 0}] {:stage :fragment}
    [:let :texel [:call :sample_image [:. :f :uv]]]
    [:return [:call :vec4
              [:call :output_rgb [:* [:. :texel :rgb] [:call :linear_rgb [:. [:. :f :color] :rgb]]]]
              [:* [:. :texel :a] [:. [:. :f :color] :a]]]]]])


(defn emit
  "Unlit mesh and depth-image visualization. Shares the mesh matrix,
   vertex and texture bindings and omits the lighting storage binding."
  [{:keys [target image] :or {target :linear image :linear}}]
  (let [{:keys [status wgsl diagnostics]}
        (wgsl/emit (mesh-unlit-module {:target target :image image})
                   {:library source/srgb-library})]
    (when-not (= :ok status)
      (throw (ex-info "Failed to emit mesh-unlit WGSL"
                      {:target target :image image :diagnostics diagnostics})))
    wgsl))
