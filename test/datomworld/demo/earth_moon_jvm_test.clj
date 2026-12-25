(ns datomworld.demo.earth-moon-jvm-test
  (:require [clojure.test :refer [deftest is testing]]
            [dao.host.bytes :as bytes]
            [datomworld.demo.earth-moon-jvm :as demo]
            [datomworld.demo.earth-moon-jvm-swing :as swing]))


(deftest parse-args-test
  (testing "defaults"
    (is (= {:headless? false
            :frames nil
            :auto-close? false
            :drag-action :orbit
            :output-dir nil}
           (demo/parse-args []))))
  (testing "all flags"
    (is (= {:headless? true
            :frames 60
            :auto-close? true
            :drag-action :orbit
            :output-dir "/tmp/em-out"}
           (demo/parse-args ["--headless" "--frames" "60" "--auto-close"
                             "--orbit" "--output-dir" "/tmp/em-out"])))
    (is (= :scrub (:drag-action (demo/parse-args ["--scrub"]))))
    (is (= :orbit (:drag-action (demo/parse-args ["--scrub" "--orbit"])))))
  (testing "validation errors"
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"positive"
          (demo/parse-args ["--frames" "0"])))
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"positive"
          (demo/parse-args ["--frames" "-5"])))
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"Invalid --frames"
          (demo/parse-args ["--frames" "abc"])))
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"requires an integer"
          (demo/parse-args ["--frames"])))
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"requires a directory"
          (demo/parse-args ["--output-dir"])))
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"Unknown argument"
          (demo/parse-args ["--bogus"])))))


(deftest rgba->argb-ints-test
  (testing "packs R/G/B/A into endianness-independent 0xAARRGGBB ints"
    (let [px (bytes/alloc (* 2 2 4))
          samples [[255 0 0 255]
                   [0 255 0 128]
                   [0 0 255 64]
                   [0x12 0x34 0x56 0xAB]]]
      (doseq [[idx [r g b a]] (map-indexed vector samples)]
        (let [o (* 4 idx)]
          (bytes/set! px o r)
          (bytes/set! px (+ o 1) g)
          (bytes/set! px (+ o 2) b)
          (bytes/set! px (+ o 3) a)))
      (let [packed (demo/rgba->argb-ints px 2 2)]
        (is (= 4 (alength packed)))
        (is (= (unchecked-int 0xFFFF0000) (aget packed 0)))
        (is (= (unchecked-int 0x8000FF00) (aget packed 1)))
        (is (= (unchecked-int 0x400000FF) (aget packed 2)))
        (is (= (unchecked-int 0xAB123456) (aget packed 3)))))))


(deftest swing-key->code-test
  (is (= :space (swing/swing-key->code 32)))
  (is (= :arrow-left (swing/swing-key->code 37)))
  (is (= :arrow-up (swing/swing-key->code 38)))
  (is (= :arrow-right (swing/swing-key->code 39)))
  (is (= :arrow-down (swing/swing-key->code 40)))
  (is (= :key-r (swing/swing-key->code 82)))
  (is (= :escape (swing/swing-key->code 27)))
  (is (nil? (swing/swing-key->code 65))))


(deftest swing-mouse-buttons-test
  (is (= 0 (swing/swing-mouse-buttons 0)))
  (is (= 1 (swing/swing-mouse-buttons 1024)))
  (is (= 2 (swing/swing-mouse-buttons 4096)))
  (is (= 4 (swing/swing-mouse-buttons 2048)))
  (is (= 7 (swing/swing-mouse-buttons (bit-or 1024 2048 4096)))))


(deftest ring-texture-bytes-test
  (let [w 4
        h 256
        data (demo/ring-texture-bytes w h)]
    (is (= (* w h 4) (bytes/length data)))
    (dotimes [i (* w h)]
      (let [o (* 4 i)]
        (is (<= 0 (bytes/get data o) 255))
        (is (<= 0 (bytes/get data (+ o 1)) 255))
        (is (<= 0 (bytes/get data (+ o 2)) 255))
        (is (= 255 (bytes/get data (+ o 3))))))))


(deftest headless-entry-has-no-desktop-references
  (let [src (slurp "src/clj/datomworld/demo/earth_moon_jvm.clj")]
    (is (not (re-find #"javax\.swing|java\.awt" src))
        "earth_moon_jvm.clj must not reference javax.swing or java.awt")))
