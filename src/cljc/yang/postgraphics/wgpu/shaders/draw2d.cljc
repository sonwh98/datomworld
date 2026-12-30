(ns yang.postgraphics.wgpu.shaders.draw2d
  (:require
    [yang.postgraphics.wgpu.shaders.source :as source]
    [yang.wgsl :as wgsl]))


(def ^:private paint-entry
  [:nth [:. :paints :entries] :paint])


(def ^:private draw2d-decls
  "Pure `yang.wgsl` EDN declarations shared across all draw2d shader variants."
  [[:struct :Parameters
    [[:transform :mat4x4f]
     [:rect :vec4f]
     [:radii :vec4f]
     [:fill :vec4f]
     [:stroke :vec4f]
     [:effects :vec4f]
     [:shadow :vec4f]
     [:clip_rect :vec4f]
     [:clip_radii :vec4f]]]
   [:struct :Stop
    [[:color :vec4f]
     [:offset :vec4f]]]
   [:struct :Paint
    [[:geometry :vec4f]
     [:mode :vec4u]
     [:padding :vec4f]
     [:stops [:array :Stop 16]]]]
   [:var {:group 0 :binding 0 :space :uniform} :p :Parameters]
   [:var {:group 1 :binding 0} :atlas [:texture-2d :f32]]
   [:var {:group 1 :binding 1} :atlas_sampler :sampler]
   [:struct :Paints
    [[:entries [:array :Paint 2]]]]
   [:var {:group 2 :binding 0 :space :storage :access :read} :paints :Paints]
   [:struct :Vertex
    [[:position :vec3f {:location 0}]
     [:uv :vec2f {:location 1}]
     [:color :vec4f {:location 3}]]]
   [:struct :Fragment
    [[:position :vec4f {:builtin :position}]
     [:uv :vec2f {:location 0}]
     [:local :vec2f {:location 1}]
     [:color :vec4f {:location 2}]]]

   [:fn :vs_main [[:v :Vertex]] :Fragment {:stage :vertex}
    [:return [:call :Fragment
              [:* [:. :p :transform] [:call :vec4 [:. :v :position] 1.0]]
              [:. :v :uv]
              [:. [:. :v :position] :xy]
              [:. :v :color]]]]

   [:fn :rounded_distance [[:point :vec2f] [:rect :vec4f] [:radii :vec4f]] :f32
    [:let :size [:call :max [:. :rect :zw] [:call :vec2 0.0]]]
    [:let :denominators
     [:call :max
      [:call :vec4
       [:+ [:. :radii :x] [:. :radii :y]]
       [:+ [:. :radii :z] [:. :radii :w]]
       [:+ [:. :radii :x] [:. :radii :w]]
       [:+ [:. :radii :y] [:. :radii :z]]]
      [:call :vec4 0.000001]]]
    [:let :scales [:/ [:call :vec4 [:. :size :xx] [:. :size :yy]] :denominators]]
    [:let :scale [:call :min 1.0
                  [:call :min
                   [:call :min [:. :scales :x] [:. :scales :y]]
                   [:call :min [:. :scales :z] [:. :scales :w]]]]]
    [:let :local [:- [:- :point [:. :rect :xy]] [:* :size 0.5]]]
    [:let :upper [:call :select [:. :radii :x] [:. :radii :y] [:>= [:. :local :x] 0.0]]]
    [:let :lower [:call :select [:. :radii :w] [:. :radii :z] [:>= [:. :local :x] 0.0]]]
    [:let :radius [:* :scale [:call :select :lower :upper [:>= [:. :local :y] 0.0]]]]
    [:let :q [:+ [:- [:call :abs :local] [:* :size 0.5]] :radius]]
    [:return [:- [:+ [:call :length [:call :max :q [:call :vec2 0.0]]]
                  [:call :min [:call :max [:. :q :x] [:. :q :y]] 0.0]]
              :radius]]]

   [:fn :coverage [[:distance :f32]] :f32
    [:return [:call :clamp
              [:- 0.5
               [:/ :distance
                [:call :max
                 [:call :length [:call [:vec2 :f32] [:call :dpdx :distance] [:call :dpdy :distance]]]
                 0.000001]]]
              0.0 1.0]]]

   [:fn :clipped [[:f :Fragment]] :f32
    [:let :mask [:call :coverage [:call :rounded_distance [:. :f :local] [:. :p :clip_rect] [:. :p :clip_radii]]]]
    [:return [:call :select 1.0 :mask [:!= [:. [:. :p :effects] :z] 0.0]]]]

   [:fn :gradient [[:point :vec2f] [:paint :u32] [:solid :vec4f]] :vec4f
    [:let :delta [:- :point [:. [:. paint-entry :geometry] :xy]]]
    [:let :axis [:- [:. [:. paint-entry :geometry] :zw] [:. [:. paint-entry :geometry] :xy]]]
    [:var :t [:/ [:call :dot :delta :axis] [:call :max [:call :dot :axis :axis] 0.000001]]]
    [:if [:== [:. [:. paint-entry :mode] :x] [:u32 1]]
     [[:set! :t [:/ [:call :length :delta] [:call :max [:. [:. paint-entry :geometry] :z] 0.000001]]]]]
    [:if [:== [:. [:. paint-entry :mode] :x] [:u32 2]]
     [[:set! :t [:call :fract
                 [:/ [:- [:call :atan2 [:. :delta :y] [:. :delta :x]]
                      [:. [:. paint-entry :geometry] :z]]
                  6.283185307]]]]]
    [:if [:== [:. [:. paint-entry :mode] :y] [:u32 1]]
     [[:set! :t [:call :fract :t]]]
     [:if [:== [:. [:. paint-entry :mode] :y] [:u32 2]]
      [[:set! :t [:- 1.0 [:call :abs [:- [:* 2.0 [:call :fract [:* :t 0.5]]] 1.0]]]]]]]
    [:let :count [:call :min [:. [:. paint-entry :mode] :w] [:u32 16]]]
    [:if [:< :count [:u32 2]]
     [[:return :solid]]]
    [:var :previous [:nth [:. paint-entry :stops] [:u32 0]]]
    [:for [:var :i [:u32 1]] [:< :i :count] [:++ :i]
     [:let :next [:nth [:. paint-entry :stops] :i]]
     [:if [:< :t [:. [:. :next :offset] :x]]
      [[:let :amount
        [:call :clamp
         [:/ [:- :t [:. [:. :previous :offset] :x]]
          [:call :max [:- [:. [:. :next :offset] :x] [:. [:. :previous :offset] :x]] 0.000001]]
         0.0 1.0]]
       [:let :color [:call :mix [:. :previous :color] [:. :next :color] :amount]]
       [:if [:== [:. [:. paint-entry :mode] :z] [:u32 1]]
        [[:return :color]]]
       [:return [:call :vec4
                 [:call :srgb_decode
                  [:call :mix
                   [:call :srgb_encode [:. [:. :previous :color] :rgb]]
                   [:call :srgb_encode [:. [:. :next :color] :rgb]]
                   :amount]]
                 [:. :color :a]]]]]
     [:set! :previous :next]]
    [:return [:. :previous :color]]]

   [:fn :output_color [[:color :vec4f]] :vec4f
    [:if :UI_PREMULTIPLY
     [[:return [:call :vec4 [:call :output_rgb [:* [:. :color :rgb] [:. :color :a]]] [:. :color :a]]]]]
    [:return [:call :vec4 [:call :output_rgb [:. :color :rgb]] [:. :color :a]]]]

   [:fn :rectangle [[:f :Fragment] [:fill :vec4f] [:stroke :vec4f]] :vec4f
    [:let :distance [:call :rounded_distance [:. :f :local] [:. :p :rect] [:. :p :radii]]]
    [:let :pixel [:call :max
                  [:call :length [:call [:vec2 :f32] [:call :dpdx :distance] [:call :dpdy :distance]]]
                  0.000001]]
    [:let :outer [:call :coverage :distance]]
    [:let :inner [:call :clamp
                  [:- [:- 0.5 [:/ :distance :pixel]] [:call :max [:. [:. :p :effects] :x] 0.0]]
                  0.0 :outer]]
    [:let :a [:* [:. :fill :a] :inner]]
    [:let :b [:* [:. :stroke :a] [:- :outer :inner]]]
    [:return [:call :vec4
              [:/ [:+ [:* [:. :fill :rgb] :a] [:* [:. :stroke :rgb] :b]]
               [:call :max [:+ :a :b] 0.000001]]
              [:* [:+ :a :b] [:call :clipped :f]]]]]

   [:fn :fs_rrect [[:f :Fragment]] [:vec4f {:location 0}] {:stage :fragment}
    [:return [:call :output_color [:call :rectangle :f [:. :p :fill] [:. :p :stroke]]]]]

   [:fn :fs_gradient [[:f :Fragment]] [:vec4f {:location 0}] {:stage :fragment}
    [:return [:call :output_color
              [:call :rectangle :f
               [:call :gradient [:. :f :local] [:u32 0] [:. :p :fill]]
               [:call :gradient [:. :f :local] [:u32 1] [:. :p :stroke]]]]]]

   [:fn :fs_paint [[:f :Fragment]] [:vec4f {:location 0}] {:stage :fragment}
    [:let :color [:call :gradient [:. :f :local] [:u32 0] [:. :p :fill]]]
    [:return [:call :output_color
              [:call :vec4 [:. :color :rgb] [:* [:. :color :a] [:call :clipped :f]]]]]]

   [:fn :fs_glyph [[:f :Fragment]] [:vec4f {:location 0}] {:stage :fragment}
    [:return [:call :glyph :f [:. [:. :p :effects] :x]]]]

   [:fn :fs_msdf [[:f :Fragment]] [:vec4f {:location 0}] {:stage :fragment}
    [:return [:call :glyph :f 1.0]]]

   [:fn :glyph [[:f :Fragment] [:technique :f32]] :vec4f
    [:let :texel [:call :textureSample :atlas :atlas_sampler [:. :f :uv]]]
    [:let :median [:call :max
                   [:call :min [:. :texel :r] [:. :texel :g]]
                   [:call :min [:call :max [:. :texel :r] [:. :texel :g]] [:. :texel :b]]]]
    [:let :unit_range [:/ [:. [:. :p :effects] :y] [:call [:vec2 :f32] [:call :textureDimensions :atlas]]]]
    [:let :pixel_range [:call :max
                        [:* 0.5 [:call :dot :unit_range
                                 [:/ 1.0 [:call :max [:call :fwidth [:. :f :uv]] [:call :vec2 0.000001]]]]]
                        1.0]]
    [:let :sd [:* [:- :median 0.5] :pixel_range]]
    [:let :fill_a [:call :clamp [:+ :sd 0.5] 0.0 1.0]]
    [:let :clip [:call :clipped :f]]
    [:if [:>= :technique 1.5]
     [[:return [:call :output_color [:* :texel [:. :f :color] [:call :vec4 1.0 1.0 1.0 :clip]]]]]]
    [:if [:< :technique 0.5]
     [[:return [:call :output_color
                [:call :vec4 [:. [:. :f :color] :rgb] [:* [:. [:. :f :color] :a] [:. :texel :a] :clip]]]]]]
    [:if [:|| [:<= [:. [:. :p :effects] :w] 0.0] [:<= [:. [:. :p :stroke] :a] 0.0]]
     [[:return [:call :output_color
                [:call :vec4 [:. [:. :f :color] :rgb] [:* [:. [:. :f :color] :a] :fill_a :clip]]]]]]
    [:let :halo_cov [:call :clamp [:+ :sd [:. [:. :p :effects] :w] 0.5] 0.0 1.0]]
    [:let :eff_fill_a [:* [:. [:. :f :color] :a] :fill_a]]
    [:let :eff_halo_a [:* [:. [:. :p :stroke] :a] :halo_cov]]
    [:let :out_pm [:* [:+ [:* [:. [:. :f :color] :rgb] :eff_fill_a]
                       [:* [:. [:. :p :stroke] :rgb] :eff_halo_a [:- 1.0 :eff_fill_a]]]
                   :clip]]
    [:let :out_a [:* [:+ :eff_fill_a [:* :eff_halo_a [:- 1.0 :eff_fill_a]]] :clip]]
    [:return [:call :output_color [:call :vec4 [:/ :out_pm [:call :max :out_a 1e-6]] :out_a]]]]

   [:fn :normal_cdf [[:x :f32]] :f32
    [:let :t [:/ 1.0 [:+ 1.0 [:* 0.2316419 [:call :abs :x]]]]]
    [:let :polynomial
     [:* :t [:+ 0.31938153
             [:* :t [:+ -0.356563782
                     [:* :t [:+ 1.781477937
                             [:* :t [:+ -1.821255978
                                     [:* :t 1.330274429]]]]]]]]]]
    [:let :upper [:- 1.0 [:* 0.39894228 [:call :exp [:* -0.5 :x :x]] :polynomial]]]
    [:return [:call :select [:- 1.0 :upper] :upper [:>= :x 0.0]]]]

   [:fn :fs_shadow [[:f :Fragment]] [:vec4f {:location 0}] {:stage :fragment}
    [:let :spread [:call :select [:. [:. :p :shadow] :z] [:neg [:. [:. :p :shadow] :z]] [:!= [:. [:. :p :effects] :w] 0.0]]]
    [:let :shifted [:call :vec4
                    [:- [:+ [:. [:. :p :rect] :xy] [:. [:. :p :shadow] :xy]] :spread]
                    [:+ [:. [:. :p :rect] :zw] [:* 2.0 :spread]]]]
    [:let :distance [:call :rounded_distance [:. :f :local] :shifted [:call :max [:+ [:. :p :radii] :spread] [:call :vec4 0.0]]]]
    [:let :sigma [:* [:. [:. :p :shadow] :w] 0.5
                  [:call :max
                   [:call :length [:call [:vec2 :f32] [:call :dpdx :distance] [:call :dpdy :distance]]]
                   0.000001]]]
    [:let :alpha [:call :select
                  [:call :coverage :distance]
                  [:call :normal_cdf [:/ [:neg :distance] [:call :max :sigma 0.000001]]]
                  [:> :sigma 0.0]]]
    [:let :inside [:call :coverage [:call :rounded_distance [:. :f :local] [:. :p :rect] [:. :p :radii]]]]
    [:let :mask [:call :select :alpha [:* [:- 1.0 :alpha] :inside] [:!= [:. [:. :p :effects] :w] 0.0]]]
    [:return [:call :output_color
              [:call :vec4 [:. [:. :p :fill] :rgb] [:* [:. [:. :p :fill] :a] :mask [:call :clipped :f]]]]]]

   [:fn :fs_stencil [] [:vec4f {:location 0}] {:stage :fragment}
    [:return [:call :vec4 0.0]]]

   [:fn :fs_fill [[:f :Fragment]] [:vec4f {:location 0}] {:stage :fragment}
    [:return [:call :output_color
              [:call :vec4 [:. [:. :f :color] :rgb] [:* [:. [:. :f :color] :a] [:call :clipped :f]]]]]]

   [:fn :fs_image [[:f :Fragment]] [:vec4f {:location 0}] {:stage :fragment}
    [:let :color [:* [:call :textureSample :atlas :atlas_sampler [:. :f :uv]] [:. :f :color]]]
    [:return [:call :output_color
              [:call :vec4 [:. :color :rgb] [:* [:. :color :a] [:call :clipped :f]]]]]]

   [:struct :Instance
    [[:position_scale :vec4f]
     [:uv_rect :vec4f]
     [:rotation :f32]
     [:color :u32]
     [:padding :vec2u]]]
   [:struct :Instances
    [[:count :vec4u]
     [:padding [:array :vec4u 2]]
     [:entries [:array :Instance]]]]
   [:var {:group 3 :binding 0 :space :storage :access :read} :instances :Instances]

   [:fn :vs_instanced [[:v :Vertex] [:i :u32 {:builtin :instance_index}]] :Fragment {:stage :vertex}
    [:if [:>= :i [:call :min [:. [:. :instances :count] :x] [:call :arrayLength [:& [:. :instances :entries]]]]]
     [[:return [:call :Fragment
                [:call :vec4 0.0 0.0 2.0 1.0]
                [:call :vec2 0.0]
                [:call :vec2 0.0]
                [:call :vec4 0.0]]]]]
    [:let :item [:nth [:. :instances :entries] :i]]
    [:let :point [:* [:. [:. :v :position] :xy] [:. [:. :item :position_scale] :zw]]]
    [:let :c [:call :cos [:. :item :rotation]]]
    [:let :s [:call :sin [:. :item :rotation]]]
    [:let :local [:+ [:call :vec2
                      [:- [:* :c [:. :point :x]] [:* :s [:. :point :y]]]
                      [:+ [:* :s [:. :point :x]] [:* :c [:. :point :y]]]]
                  [:. [:. :item :position_scale] :xy]]]
    [:return [:call :Fragment
              [:* [:. :p :transform] [:call :vec4 :local [:. [:. :v :position] :z] 1.0]]
              [:+ [:. [:. :item :uv_rect] :xy] [:* [:. :v :uv] [:. [:. :item :uv_rect] :zw]]]
              :local
              [:* [:. :v :color] [:call :unpack4x8unorm [:. :item :color]]]]]]

   [:fn :fs_blur [[:f :Fragment]] [:vec4f {:location 0}] {:stage :fragment}
    [:let :sigma [:call :max [:* [:. [:. :p :effects] :y] 0.5] 0.000001]]
    [:let :radius [:call :clamp [:call :i32 [:call :ceil [:* 3.0 :sigma]]] [:i32 0] [:i32 32]]]
    [:let :axis [:. [:. :p :shadow] :xy]]
    [:var :sum [:call :vec4 0.0]]
    [:var :weights 0.0]
    [:for [:var :i [:neg :radius]] [:<= :i :radius] [:++ :i]
     [:let :x [:/ [:call :f32 :i] :sigma]]
     [:let :weight [:call :exp [:* -0.5 :x :x]]]
     [:let :tap [:call :textureSampleLevel :atlas :atlas_sampler [:+ [:. :f :uv] [:* [:call :f32 :i] :axis]] 0.0]]
     [:+= :sum [:* :weight [:call :vec4 [:* [:. :tap :rgb] [:. :tap :a]] [:. :tap :a]]]]
     [:+= :weights :weight]]
    [:let :blurred [:/ :sum :weights]]
    [:let :a [:+ [:. [:. :p :fill] :a] [:* [:. :blurred :a] [:- 1.0 [:. [:. :p :fill] :a]]]]]
    [:let :rgb [:/ [:+ [:* [:. [:. :p :fill] :rgb] [:. [:. :p :fill] :a]]
                    [:* [:. :blurred :rgb] [:- 1.0 [:. [:. :p :fill] :a]]]]
                [:call :max :a 0.000001]]]
    [:return [:call :output_color [:call :vec4 :rgb [:* :a [:call :clipped :f]]]]]]])


(defn draw2d-module
  "Build the `yang.wgsl` EDN module for the 2D/UI draw2d shader suite
   (Packed12F position/UV/color at 0/12/32, stride 48; group 0 parameters
   uniform 192 B; group 1 atlas + sampler; group 2 paints storage 2 × 560 B;
   group 3 instanced storage 48 B header + 48 B records)."
  [{:keys [target premultiply?] :or {target :linear premultiply? true}}]
  [:wgsl/module
   (source/output-transfer-edn target)
   [:const :UI_PREMULTIPLY (boolean premultiply?)]
   draw2d-decls])


(defn emit
  "Packed12F position/UV/color at 0/12/32 (stride 48). Group 0 has a
   192-byte parameter uniform. Group 1 has atlas and sampler (raw linear
   view for MSDF). Group 2 has two 560-byte paints. Group 3 is an
   instance buffer at binding 0 with a 48-byte header and 48-byte records.
   vs_instanced bounds the header count by the bound storage length.
   Parameters holds transform then rect/radii, fill/stroke, effects/shadow
   and clip rect/radii. A three-matrix block has incompatible contents.
   Supply linear stops and instance RGBA8. Paint.mode.z = 1 interpolates
   directly in linear space, 0 interpolates encoded sRGB then decodes.
   UI colors
   and color texture samples are linear. Use a linear or sRGB attachment
   for blending. Stencil passes use fs_stencil with color/depth writes masked."
  [{:keys [target premultiply?] :or {target :linear premultiply? true}}]
  (let [{:keys [status wgsl diagnostics]}
        (wgsl/emit (draw2d-module {:target target :premultiply? premultiply?})
                   {:library source/srgb-library})]
    (when-not (= :ok status)
      (throw (ex-info "Failed to emit draw2d WGSL"
                      {:target target :premultiply? premultiply? :diagnostics diagnostics})))
    wgsl))
