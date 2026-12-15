(ns export
  (:require [dao.postgraphics.p1-fixture :as fixture]))


;; Run from the worktree root with clojure -Sdeps '{:aliases {:p1 {:extra-paths ["test"]}}}' -M:p1 test/fixtures/postgraphics/p1/export.clj.
(spit (str fixture/directory "/hashes.edn") (str (pr-str (fixture/hashes)) "\n"))
(spit (str fixture/directory "/mesh.txt") (fixture/wire-fixture))


(doseq [[id wgsl] (take 6 (fixture/corpus))]
  (spit (str fixture/directory "/" id ".wgsl") wgsl))
