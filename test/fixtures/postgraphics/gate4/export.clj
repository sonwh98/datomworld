(ns export
  (:require [clojure.data.json :as json]
            [dao.postgraphics.gate4-fixture :as fixture]))


;; Run from the worktree root with
;;   clojure -Sdeps '{:aliases {:gate4 {:extra-paths ["test"]}}}' -M:gate4 test/fixtures/postgraphics/gate4/export.clj
;; to rewrite hashes.edn, the .wgsl sources and wire.json from the live
;; lowering; and with the path of a browser.mjs stdout capture as the extra
;; argument to freeze it as goldens.edn (every frame and probe must be
;; present; nothing is invented).
(let [directory fixture/directory]
  (spit (str directory "/hashes.edn") (str (pr-str (fixture/hashes)) "\n"))
  (doseq [[name wgsl] fixture/shader-files]
    (spit (str directory "/" name) wgsl))
  (spit (str directory "/wire.json") (fixture/tier4-wire-json))
  (when-let [captured (first *command-line-args*)]
    (let [{:keys [adapter samples]} (json/read-str (slurp captured) :key-fn keyword)
          expected (into {} (map (fn [frame] [(name (:label frame)) (:probes frame)])) fixture/tier4-frames)
          read (into {} (map (fn [sample] [(:label sample) (mapv vec (:pixels sample))])) samples)]
      (doseq [[label probes] expected]
        (let [pixels (get read label)]
          (when-not (and (= (count probes) (count (or pixels [])))
                         (every? some? pixels))
            (throw (ex-info "Capture is incomplete" {:label label :captured pixels})))))
      (spit (str directory "/goldens.edn")
            (str (pr-str {:adapter adapter
                          :source "node test/fixtures/postgraphics/gate4/browser.mjs < test/fixtures/postgraphics/gate4/wire.json"
                          :frames (into {} (map (fn [[label probes]]
                                                  [label (into {} (map (fn [probe pixel] [probe pixel])
                                                                       probes (get read label)))]))
                                        expected)})
                 "\n"))))
  (println :wrote directory (count (fixture/hashes)) "program hashes"))
