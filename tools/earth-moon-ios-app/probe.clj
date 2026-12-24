;; Headless probe of the stack the iOS launcher app depends on, run inside the
;; iOS simulator on the tpb64l Chez by tools/earth-moon-ios-app/probe.sh.
;;
;; It answers one question that tools/chez-ios.md's 2026-12-01 gates left open:
;; does the Jolt SOURCE runtime boot on the simulator's Chez, and does
;; dao.nao.wgpu then bind the statically linked batch ABI through the
;; archive-link shape? Everything here is offscreen. It proves loading,
;; binding, context creation and a headless surface; it proves nothing about
;; UIKit presentation, which is the app's own gate.

;; Interpreter wall time since process start, read BEFORE any require: this is
;; the Jolt runtime's own boot cost on the target Chez, in milliseconds.
(def runtime-up-ms (scheme/eval-string "(real-time)"))


(require '[dao.nao.wgpu :as gpu]
         '[dao.nao.wgpu.library :as library]
         '[dao.nao.wgpu.native :as native]
         '[dao.stream :as stream]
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
(println "PROBE_LIBRARY" (pr-str library/library))
(println "PROBE_LAYOUT" (native/c-version))


(doseq [name ["jolt_wgpu_open" "jolt_wgpu_submit_batch" "jolt_wgpu_poll_facts"
              "dao_ios_now_ms" "dao_ios_pointer_pop"]]
  (println "PROBE_FOREIGN" name
           (scheme/eval-string (str "(foreign-entry? \"" name "\")"))))


(let [seen (atom [])
      facts (reify stream/IDaoStreamWriter
              (append! [_ event]
                (swap! seen conj event)
                (stream/outcome-result :dao.stream/ok)))
      device (gpu/open-stream {:identity :probe :facts facts :surfaces {:main nil}})]
  (try
    (assert (some #(= :dao.nao.wgpu/ready (:dao.nao.wgpu/event %)) @seen))
    (println "PROBE_HEADLESS_ATTACH" (pr-str @seen))
    (finally (stream/close! device))))


(println "PROBE_ELAPSED_MS" (- (scheme/eval-string "(real-time)") started-at))
(println "PROBE_PASS")
