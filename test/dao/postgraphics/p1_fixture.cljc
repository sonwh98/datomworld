(ns dao.postgraphics.p1-fixture
  (:require
    [clojure.string :as str]
    [yang.postgraphics.wgpu.shaders.cascades :as cascades]
    [yang.postgraphics.wgpu.shaders.depth :as depth]
    [yang.postgraphics.wgpu.shaders.mesh :as mesh]
    [yang.postgraphics.wgpu.shaders.mesh-unlit :as unlit]
    [yang.postgraphics.wgpu.shaders.post :as post]
    [yang.postgraphics.wgpu.shaders.source :as source]
    [yang.postgraphics.wgpu.shaders.draw2d :as ui]))


(def directory "test/fixtures/postgraphics/p1")
(def vertex-color [0.25 0.5 0.75 1])
(def ambient 0.5)
(def near 0.125)
(def far 1024)
(def identity-matrix [1 0 0 0 0 1 0 0 0 0 1 0 0 0 0 1])


(defn- triangle
  [distance color]
  (mapcat (fn [[x y]]
            (concat [(* distance x) (* distance y) (- distance) 0 0 0 0 1] color))
          [[-0.75 -0.75] [0.75 -0.75] [0 0.75]]))


(def vertices
  (vec (concat (triangle 0.25 vertex-color)
               (triangle 0.5 [1 0 0 1])
               (triangle 0.0625 [1 0 0 1]))))


(def lighting
  [0 0 0 1
   0 0 0 16
   0 0 0 1
   1 1 1 ambient
   0 0 0 0
   0 0 0 0])


(defn matrices
  [mode]
  (vec (concat (depth/perspective 1 1 near far mode)
               identity-matrix identity-matrix)))


(def pixels [[4 4] [0 0] [3 5]])
(def sdr [[44 92 140 255] [0 0 0 255] [44 92 140 255]])
(def hdr-ambient 4)
(def hdr-lighting (assoc lighting 15 hdr-ambient))


(def hdr
  [[0.20350435268622716 0.856164561928929 2.0900862158735682 1]
   [0 0 0 1]
   [0.20350435268622716 0.856164561928929 2.0900862158735682 1]])


(defn corpus
  []
  [["mesh-manual" (mesh/emit {:target :srgb-unorm :image :srgb-unorm})]
   ["mesh-attachment" (mesh/emit {:target :srgb-target})]
   ["mesh-linear" (mesh/emit {})]
   ["mesh-depth" (mesh/emit {:image :depth})]
   ["mesh-unlit" (unlit/emit {:image :srgb-unorm})]
   ["mesh-unlit-depth" (unlit/emit {:image :depth})]
   ["ui" (ui/emit {})]
   ["ui-straight" (ui/emit {:target :srgb-target :premultiply? false})]
   ["cascades" (cascades/emit {})]
   ["cascades-reverse" (cascades/emit {:depth-mode :reverse})]
   ["post" (post/emit {})]
   ["post-reverse" (post/emit {:depth-mode :reverse :target :srgb-unorm})]])


(defn hashes
  []
  (mapv (fn [[id wgsl]] [id (source/content-hash wgsl)]) (corpus)))


(def texture-rgba [128 128 128 255 192 64 144 255])
(def tint [0.5 0.5 0.5 1])


;; Shear x by y after scaling x by two. Local normal (1,0,1) becomes
;; (0.5,-0.5,1). The triangle covers the viewport with UV = pixel center / 8.
(def shaded-vertices
  (vec (mapcat (fn [[x y]]
                 (concat [(* 0.5 (- x y)) y -1 (* 0.5 (inc x)) (* 0.5 (- 1 y))
                          1 0 1] tint))
               [[-1 -1] [3 -1] [-1 3]])))


(def shaded-matrices
  (let [model [2 0 0 0  1 1 0 0  0 0 1 0  0 0 0 1]
        inverse [0.5 0 0 0  -0.5 1 0 0  0 0 1 0  0 0 0 1]
        projection (depth/perspective 1 1 near far :standard)]
    (vec (concat (into (subvec model 0 8) (subvec projection 8)) model inverse))))


;; Deliberately overstate the count to exercise the physical array bound.
(def shaded-lights
  [0 0 0 3
   0.18 0.12 0.09 8
   0.13 0.18 0.07 1
   1 0.8 0.6 1.2
   1 -1 2 0
   1 0 0 0
   0.4 0.8 1 3
   0.5 -0.5 0 3
   2 0 0 0])


(defn- frame
  [mode shader format expected]
  (let [{:keys [compare clear]} (depth/convention mode)]
    {:shader shader :format format :compare (name compare) :clear clear
     :matrices (matrices mode) :vertices vertices :texture [255 255 255 255]
     :lighting (if (= format "rgba16float") hdr-lighting lighting)
     :expected expected}))


(defn- textured
  [shader format expected]
  (assoc (frame :standard shader format expected)
         :vertices shaded-vertices :matrices shaded-matrices
         :texture texture-rgba :lighting shaded-lights))


(def frames
  [(frame :standard "mesh-manual" "rgba8unorm" sdr)
   (frame :reverse "mesh-manual" "rgba8unorm" sdr)
   (frame :standard "mesh-attachment" "rgba8unorm-srgb" sdr)
   (frame :standard "mesh-linear" "rgba16float" hdr)
   (textured "mesh-manual" "rgba8unorm" [[147 99 111 255]
                                         [143 110 78 255]
                                         [120 109 95 255]])
   (textured "mesh-linear" "rgba16float" [[0.2933023247 0.123721532 0.1594348082 1]
                                          [0.2750541361 0.1556133405 0.0756076577 1]
                                          [0.1877045633 0.1524463575 0.1143067666 1]])
   (textured "mesh-depth" "rgba16float" [[0.2492405141 0.1081250214 0.0677436909 1]
                                         [0.3168141799 0.1166785098 0.0489098276 1]
                                         [0.2332799606 0.0899923941 0.0486588406 1]])
   (textured "mesh-unlit" "rgba16float" [[0.1128243227 0.0109737733 0.0596948462 1]
                                         [0.0462030276 0.0462030276 0.0462030276 1]
                                         [0.0462030276 0.0462030276 0.0462030276 1]])
   (textured "mesh-unlit-depth" "rgba16float" [[0.0802654277 0.0 0.0 1]
                                               [0.0802654277 0.0 0.0 1]
                                               [0.0802654277 0.0 0.0 1]])])


(defn wire-fixture
  "Pixel coordinates then six rows per frame. Only the JVM writes this file.
   Other runtimes compare numeric values independently of printer spelling."
  []
  (let [rows (mapcat (fn [{:keys [shader format compare clear vertices matrices
                                  lighting texture expected]}]
                       [[(pr-str shader) (pr-str format) (pr-str compare) clear]
                        vertices matrices lighting texture (flatten expected)])
                     frames)]
    (str (str/join "\n" (map #(str/join " " %) (cons (flatten pixels) rows))) "\n")))
