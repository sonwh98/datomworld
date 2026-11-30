(require (quote [dao.host.bytes :as bytes]) (quote [dao.postgraphics.binary :as b]) (quote [dao.postgraphics.wgpu :as gpu]))
(println "W5E_LOAD ok")


(let [ctx (gpu/create-context!)]
  (try
    (println "W5E_CTX" ctx)
    (gpu/attach! ctx 2 64 64 (b/frozen []))
    (println "W5E_FACTS" (pr-str (gpu/poll! ctx false)))
    (println "W5E_CAPS" (pr-str (gpu/capabilities ctx)))
    (let [px (gpu/readback! ctx 0 64 64)]
      (println "W5E_READBACK bytes=" (bytes/length px)))
    (finally (gpu/c-destroy-context ctx))))
