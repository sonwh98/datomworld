(ns dao.postgraphics.wgsl-test
  (:require [clojure.test :refer [deftest is]]
            [clojure.string :as str]
            [dao.postgraphics.wgsl :as wgsl]))


(deftest canonical-pipeline-selection
  (is (= wgsl/FILL_2D (wgsl/shader-for-cfg {:kind 0})))
  (is (= wgsl/IMAGE_2D (wgsl/shader-for-cfg {:kind 1})))
  (is (= wgsl/INSTANCED_2D (wgsl/shader-for-cfg {:kind 4})))
  (is (= "" (wgsl/shader-for-cfg {:kind 16})))
  (is (str/includes? wgsl/IMAGE_2D "@group(1) @binding(0)"))
  (is (str/includes? wgsl/IMAGE_2D "texColor * input.color"))
  (is (str/includes? wgsl/FILL_2D "u.mvp * vec4<f32>(input.position, 1.0)"))
  (is (str/includes? wgsl/INSTANCED_2D "InstanceHeader"))
  (is (str/includes? wgsl/INSTANCED_2D "unpack4x8unorm(item.color_rgba8)"))
  (is (= :unsupported-op
         (try (wgsl/shader-for-cfg {:kind 2}) nil
              (catch #?(:cljd Object :clj Exception :cljs :default) e
                (:dao.postgraphics/reason (ex-data e)))))))
