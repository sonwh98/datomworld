(ns dao.postgraphics.web.p1-mesh-test
  (:require
    ["child_process" :as process]
    [cljs.test :refer-macros [deftest is]]
    [dao.postgraphics.p1-fixture :as fixture]))


(deftest candidate-mesh-browser-readback
  (let [shaders (fixture/corpus)
        input {:shaders shaders :frames fixture/frames :pixels fixture/pixels}
        result (process/spawnSync
                 js/process.execPath #js ["test/fixtures/postgraphics/p1/browser.mjs"]
                 #js {:input (js/JSON.stringify (clj->js input)) :encoding "utf8" :timeout 35000})]
    (is (zero? (or (.-status result) -1))
        (str (.-error result) "\n" (.-stderr result)))
    (when (zero? (or (.-status result) -1))
      (let [{:keys [adapter validated samples]} (js->clj (js/JSON.parse (.-stdout result))
                                                         :keywordize-keys true)]
        (is (= (count shaders) validated))
        (is (= (count fixture/frames) (count samples)))
        (println "P1 browser" adapter)
        (doseq [[frame sample] (map vector fixture/frames samples)]
          (is (= (select-keys frame [:shader :format :compare]) (select-keys sample [:shader :format :compare])))
          (let [hdr? (= "rgba16float" (:format frame))
                expected (:expected frame)
                diffs (mapv #(js/Math.abs (- %1 %2))
                            (flatten expected) (flatten (:pixels sample)))]
            (is (every? js/Number.isFinite (flatten (:pixels sample))))
            (is (= (mapv count expected) (mapv count (:pixels sample))))
            (println "P1 browser" sample "max channel diff" (apply max diffs))
            (if hdr?
              (is (every? true? (map #(<= %1 (max 0.002 (* 0.002 %2))) diffs (flatten expected))))
              (is (every? #(<= % 2) diffs)))))))))
