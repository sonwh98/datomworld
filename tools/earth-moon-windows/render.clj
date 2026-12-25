(require '[clojure.java.io :as io]
         '[datomworld.demo.payload :as b])
(import '[java.awt.image BufferedImage] '[javax.imageio ImageIO] '[java.nio.file Files])

(def width 800)
(def height 600)
(def out (io/file "build/earth-moon-windows"))


(defn save!
  [tick ^bytes pixels]
  (let [image (BufferedImage. width height BufferedImage/TYPE_4BYTE_ABGR)
        file (io/file out (str "tick" tick ".png"))]
    ;; setDataElements takes logical RGBA bands, independent of backing order.
    (.setDataElements (.getRaster image) 0 0 width height pixels)
    (b/check! (ImageIO/write image "png" file) "Missing PNG writer")))


(defn capture
  [tick]
  (let [pixels (Files/readAllBytes (.toPath (io/file out (str "earth-moon-gpu-tick" tick ".rgba"))))]
    (b/check! (= (* width height 4) (alength pixels)) (str "Invalid capture size at tick " tick))
    pixels))


;; The shared Jolt driver checks each frame against the pixel oracle.
;; Compare the raw readbacks before publishing either PNG.
(let [start (capture 0)
      end (capture 120)]
  (b/check! (not (java.util.Arrays/equals ^bytes start ^bytes end)) "Identical frames")
  (save! 0 start)
  (save! 120 end)
  (println "EARTH_MOON_WINDOWS motion=PASS frames=2 readback=offscreen textures=procedural"))
