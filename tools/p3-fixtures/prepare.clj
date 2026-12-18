;; Regenerates every dao.postgraphics v11 P3 offline fixture and both
;; manifests (docs/design/dao.postgraphics.v11.md §9 "P3 offline fixtures").
;;
;; Run from the worktree root; nothing else is needed:
;;
;;   clojure -M -e '(load-file "tools/p3-fixtures/prepare.clj")'
;;
;; The tool is pure output. Nothing is fetched, no clock or git state is
;; read, and the data is synthesized, so two runs write the same bytes.
;; tools/p3-fixtures is not on the classpath: this entry loads the tool's
;; own libraries from its directory, in dependency order.
(ns tools.p3-fixtures.prepare
  "Entry of the preparation tool: rewrites the two fixture directories.")


(let [directory (.getParent (java.io.File. *file*))]
  (doseq [library ["common" "binw" "binr" "fox" "gltf" "semantic" "golden" "video" "build" "build_video"]]
    (load-file (str directory "/lib/" library ".clj"))))


(tools.p3-fixtures.build/run)
