(ns dao.sdl3.events-test
  (:require [clojure.test :refer [deftest is]]
            [dao.host.bytes :as bytes]
            [dao.sdl3.events :as events]))


(deftest little-endian-input
  (let [metrics {:dpi-scale 2.0}
        ;; SDL_MOUSEMOTION, 123456000 ns, device 7, button mask 1,
        ;; coordinates -123.5 and 45.25 in logical pixels.
        motion (bytes/from-vector
                 [0 4 0 0 0 0 0 0 0 202 91 7 0 0 0 0
                  0 0 0 0 7 0 0 0 1 0 0 0 0 0 247 194 0 0 53 66])
        event (events/decode-input motion metrics 3 0)]
    (is (= 123456 (:time-us event)))
    (is (= [7 1 3] ((juxt :id :buttons :keymods) event)))
    (is (= {:x -247.0 :y 90.5} (:position event))))
  (let [resize (bytes/from-vector
                 [7 2 0 0 0 0 0 0 0 0 0 0 0 0 0 0
                  7 0 0 0 255 255 255 255 0 0 0 128])
        event (events/decode-input resize {} 0 0)]
    (is (= [-1 -2147483648] [(:width event) (:height event)]))))
