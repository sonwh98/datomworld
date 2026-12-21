;; Headless probe of the stack the iOS launcher app depends on, run inside the
;; iOS simulator on the tpb64l Chez by tools/earth-moon-ios-app/probe.sh.
;;
;; It answers one question that tools/chez-ios.md's 2026-12-01 gates left open:
;; does the Jolt SOURCE runtime boot on the simulator's Chez, and does
;; dao.postgraphics.wgpu then bind the statically linked batch ABI through the
;; archive-link shape? Everything here is offscreen. It proves loading,
;; binding, context creation and a headless surface; it proves nothing about
;; UIKit presentation, which is the app's own gate.

;; Interpreter wall time since process start, read BEFORE any require: this is
;; the Jolt runtime's own boot cost on the target Chez, in milliseconds.
(def runtime-up-ms (scheme/eval-string "(real-time)"))


(require '[dao.postgraphics.wgpu :as gpu]
         '[dao.postgraphics.binary :as b]
         '[jolt.scheme :as scheme])


(def started-at (scheme/eval-string "(real-time)"))


;; Compound Scheme values cross eval-string as opaque objects, so text is
;; fetched one character code at a time; the interpreter reports its own type.
(defn scheme-text
  [code]
  (let [n (scheme/eval-string (str "(string-length " code ")"))]
    (apply str (map (fn [i]
                      (char (scheme/eval-string
                              (str "(char->integer (string-ref " code " " i "))"))))
                    (range n)))))


(println "PROBE_RUNTIME_UP_MS" runtime-up-ms)
(println "PROBE_REQUIRES_MS" (- started-at runtime-up-ms))
(println "PROBE_MACHINE" (scheme-text "(format #f \"~s ~s\" (machine-type) (threaded?))"))
(println "PROBE_LIBRARY" (pr-str gpu/library))
(println "PROBE_LAYOUT" (gpu/layout-version))


;; The three resolution routes in play: a production ABI symbol, the gated
;; readback symbol, and one of this app's own host-boundary entries.
(doseq [name ["jolt_wgpu_create_context" "jolt_wgpu_submit_frame" "jolt_wgpu_test_readback"
              "dao_ios_now_ms" "dao_ios_pointer_pop"]]
  (println "PROBE_FOREIGN" name
           (scheme/eval-string (str "(foreign-entry? \"" name "\")"))))


(let [ctx (gpu/create-context! {:raw? true})]
  (try
    (println "PROBE_CONTEXT" (pr-str ctx))
    (println "PROBE_CAPS" (pr-str (gpu/capabilities ctx)))
    (gpu/attach! ctx 2 64 64 (b/frozen []))
    (println "PROBE_HEADLESS_ATTACH" (pr-str (gpu/poll! ctx true)))
    (finally
      (gpu/checked (gpu/c-destroy-context ctx)))))


(println "PROBE_ELAPSED_MS" (- (scheme/eval-string "(real-time)") started-at))
(println "PROBE_PASS")
