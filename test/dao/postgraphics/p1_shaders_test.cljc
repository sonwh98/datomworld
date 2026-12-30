(ns dao.postgraphics.p1-shaders-test
  (:require
    #?(:cljd ["dart:io" :as io]
       :cljs ["fs" :as fs])
    #?(:cljs [cljs.reader :as edn]
       :default [clojure.edn :as edn])
    [clojure.string :as str]
    [clojure.test :refer [deftest is]]
    [dao.postgraphics.math :as math]
    [dao.postgraphics.p1-fixture :as fixture]
    [dao.postgraphics.raster :as raster]
    [yang.postgraphics.wgpu.shaders.depth :as depth]))


(defn- close?
  [a b]
  (< (math/mabs (- a b)) 1e-8))


(deftest raw-webgpu-depth
  (let [near fixture/near
        far fixture/far
        std (depth/perspective 1 1 near far :standard)
        rev (depth/perspective 1 1 near far :reverse)
        old (math/build-camera {:camera3d/projection :perspective :camera3d/fov 90
                                :camera3d/near near :camera3d/far far} 8 8)]
    (is (every? true? (map close? old std)))
    (doseq [[distance expected] [[near 0] [far 1]]]
      (let [[_ _ z w] (math/clip-coords std [0 0 (- distance)])
            [_ _ rz rw] (math/clip-coords rev [0 0 (- distance)])]
        (is (close? expected (/ z w)))
        (is (close? (- 1 expected) (/ rz rw)))))
    (let [large-ratio (depth/perspective 1 1 0.001 1e9 :reverse)]
      (is (< 0 (nth large-ratio 10) 1e-11)))))


(deftest cpu-mesh-color-reference
  (let [sdr (raster/shade-mesh-fragment
              {:lighting-enabled true :camera-pos [0 0 0]
               :lights [{:kind :ambient :color [1 1 1] :intensity fixture/ambient}]}
              [0 0] [0 0 1] [0 0 -0.25] fixture/vertex-color)]
    (is (= (first fixture/sdr) (mapv #(int (+ 0.5 (* 255 %))) sdr)))
    (let [linear (raster/srgb->linear fixture/vertex-color)
          hdr (conj (mapv #(* fixture/hdr-ambient %) (take 3 linear)) 1)]
      (is (every? true? (map close? (first fixture/hdr) hdr))))))


(deftest frozen-shader-content
  (let [read-file #?(:cljd #(.readAsStringSync (io/File. %))
                     :cljs #(fs/readFileSync % "utf8")
                     :clj slurp)
        file #(str fixture/directory "/" %)
        rows (fn [txt] (mapv #(edn/read-string (str "[" % "]")) (str/split-lines txt)))]
    (is (= (edn/read-string (read-file (file "hashes.edn"))) (fixture/hashes)))
    (is (= (rows (read-file (file "mesh.txt"))) (rows (fixture/wire-fixture))))
    (doseq [[id wgsl] (take 6 (fixture/corpus))]
      (is (= (read-file (file (str id ".wgsl"))) wgsl)))))


(deftest depth-contract
  (is (= {:compare :less :clear 1.0} (depth/convention :standard)))
  (is (= {:compare :greater :clear 0.0} (depth/convention :reverse)))
  (doseq [[near far] [[0 1] [-1 1] [1 1] [2 1]]]
    (is (try (depth/perspective 1 1 near far :standard)
             false
             (catch #?(:cljd Object :cljs :default :clj Exception) _ true)))))


(defn- linear
  [rgb]
  (vec (take 3 (raster/srgb->linear (conj rgb 1)))))


(defn- reference
  "Analytic inverse of the fixture's screen mapping. The GPU receives local
   coordinates, a sheared matrix and a packed lighting buffer. The oracle
   uses world coordinates, the transformed normal and semantic lights."
  [{:keys [shader format]} [x y]]
  (let [world [(- (/ (+ x 0.5) 4) 1) (- 1 (/ (+ y 0.5) 4)) -1]
        texel (if (str/ends-with? shader "depth")
                [0.375 0 0]
                (linear (mapv #(/ % 255.0) (if (< x 4) [128 128 128] [192 64 144]))))
        diffuse (mapv * texel (linear [0.5 0.5 0.5]))
        rgb (if (str/includes? shader "unlit")
              diffuse
              (raster/blinn-phong
                {:diffuse diffuse :specular [0.18 0.12 0.09]
                 :shininess 8 :emissive (linear [0.13 0.18 0.07])}
                [{:kind :directional :color [1 0.8 0.6] :direction [1 -1 2] :intensity 1.2}
                 {:kind :point :color [0.4 0.8 1] :position [0.5 -0.5 0] :range 3 :intensity 3}]
                [0 0 0] (math/vec3-normalize [0.5 -0.5 1]) world))]
    (if (= format "rgba16float")
      (conj rgb 1)
      (mapv #(int (+ 0.5 (* % 255))) (raster/linear->srgb (conj rgb 1))))))


(deftest linear-texture-modulation
  (doseq [frame (drop 4 fixture/frames)
          [pixel expected] (map vector fixture/pixels (:expected frame))]
    (is (every? true? (map close? expected (reference frame pixel)))))
  ;; A mid-gray pair distinguishes v10 encoded multiplication from P1.
  (let [gray (/ 128.0 255)
        product (* (first (linear [gray gray gray])) (first (linear [0.5 0.5 0.5])))
        encoded (first (raster/linear->srgb [product product product 1]))]
    (is (> (* 255 (- (* gray 0.5) encoded)) 2))))


(deftest ui-binding-contract
  (let [wgsl (get (into {} (fixture/corpus)) "ui")]
    (doseq [token ["@group(0) @binding(0) var<uniform> p: Parameters"
                   "@group(3) @binding(0) var<storage, read> instances: Instances"
                   "min(instances.count.x, arrayLength(&instances.entries))"
                   "if (paints.entries[paint].mode.z == 1u) {\n                return color;"
                   "srgb_decode(mix(srgb_encode(previous.color.rgb)"
                   "output_rgb(color.rgb * color.a)"
                   "fn fs_fill(" "fn fs_image(" "fn vs_instanced(" "fn fs_msdf(" "fn fs_stencil("]]
      (is (str/includes? wgsl token) token))))


(deftest bilateral-grid-contract
  (let [wgsl (get (into {} (fixture/corpus)) "post")
        tap (fn [uv offset width depth-width]
              (let [x (max 0 (min (dec width) (+ (int (* uv width)) offset)))]
                (int (* depth-width (/ (+ x 0.5) width)))))]
    (is (str/includes? wgsl "(vec2<f32>(color_xy) + 0.5) / vec2<f32>(size)"))
    (is (str/includes? wgsl "view_at(texel(depth_uv, depth_size), extent)"))
    (is (= [0 1 2 3 4] (mapv #(tap 0.3125 % 8 8) (range -2 3))))
    (is (= [1 1 3 5 7] (mapv #(tap 0.3125 % 4 8) (range -2 3))))
    (is (= 3 (tap 0.4375 0 4 8)))))
