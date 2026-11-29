#!/usr/bin/env bash
# Offline only: sips decodes JPEG to uncompressed BMP; bb strips the BMP header.
# Output: tightly packed RGBA8, R G B A bytes, alpha=255 (straight/opaque),
# left-to-right pixels, TOP row first, no padding/header/color conversion after
# sips. This matches web/gpu.cljs canvas getImageData -> queue.writeTexture:
# row zero is sampled at v=0. BMP signed height controls source row order.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build/assets
task_tmp=$(mktemp -d)
trap 'rm -rf "$task_tmp"' EXIT
cat > "$task_tmp/unpack.clj" <<'CLJ'
(require '[clojure.java.io :as io])
(defn unpack [path]
  (let [data (java.nio.file.Files/readAllBytes (.toPath (io/file path)))
        b (doto (java.nio.ByteBuffer/wrap data) (.order java.nio.ByteOrder/LITTLE_ENDIAN))
        offset (.getInt b 10) w (.getInt b 18) h (.getInt b 22)
        bits (.getShort b 28) compression (.getInt b 30)
        stride (* 4 (quot (+ (* w 3) 3) 4))
        out (byte-array (* w (abs h) 4))]
    (assert (and (= 66 (aget data 0)) (= 77 (aget data 1))
                 (= 24 bits) (= 0 compression) (pos? w) (not= 0 h))
            "Expected uncompressed 24-bit sips BMP")
    (dotimes [y (abs h)]
      (dotimes [x w]
        (let [src (+ offset (* (if (neg? h) y (- (abs h) 1 y)) stride) (* x 3))
              dst (* 4 (+ x (* y w)))]
          (dotimes [c 3] (aset-byte out (+ dst c) (aget data (+ src (- 2 c)))))
          (aset-byte out (+ dst 3) (unchecked-byte 255)))))
    [w (abs h) out]))
(let [[mode path output width height] *command-line-args*
      [w h data] (unpack path)]
  (if (= mode "probe")
    (do (assert (= [2 2] [w h]))
        (assert (= [255 0 0 255 0 255 0 255 0 0 255 255 255 255 255 255]
                   (mapv #(bit-and 255 %) data)))
        (println "RGBA orientation/channel probe PASS: top red/green, bottom blue/white; opaque alpha"))
    (do (assert (= [(parse-long width) (parse-long height)] [w h]))
        (java.nio.file.Files/write (.toPath (io/file output)) data
                                  (make-array java.nio.file.OpenOption 0))
        (println output (alength data) "bytes; top-first RGBA8 alpha=255"))))
CLJ
# Lossless known-color source, deliberately different top and bottom rows.
printf 'P6\n2 2\n255\n\377\000\000\000\377\000\000\000\377\377\377\377' > "$task_tmp/probe.ppm"
sips -s format bmp "$task_tmp/probe.ppm" --out "$task_tmp/probe.bmp" >/dev/null
bb "$task_tmp/unpack.clj" probe "$task_tmp/probe.bmp"
sips -s format bmp assets/images/earth_land_ocean_ice_1024.jpg --out "$task_tmp/earth.bmp" >/dev/null
bb "$task_tmp/unpack.clj" asset "$task_tmp/earth.bmp" build/assets/earth_1024.rgba 1024 512
sips -s format bmp assets/images/moon_texture_512.jpg --out "$task_tmp/moon.bmp" >/dev/null
bb "$task_tmp/unpack.clj" asset "$task_tmp/moon.bmp" build/assets/moon_512.rgba 512 256
