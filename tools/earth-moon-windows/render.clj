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


(doseq [tick [0 120]]
  (let [pixels (Files/readAllBytes (.toPath (io/file out (str "earth-moon-gpu-tick" tick ".rgba"))))]
    (b/check! (= (* width height 4) (alength pixels)) "Short capture")
    (save! tick pixels)))
