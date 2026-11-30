(require (quote [dao.postgraphics.binary :as b]) (quote [dao.postgraphics.wgpu :as gpu]))


(def frame
  (b/encode-commands {:f32-bits gpu/f32-bits} 1
                     [{:op :begin-pass :color-id 0 :depth-id -1 :color-load 1 :color-store 1 :depth-load 0 :depth-store 0
                       :clear-r 0.1 :clear-g 0.2 :clear-b 0.3 :clear-a 1.0 :clear-depth 1.0}
                      {:op :end-pass}]))


(let [ctx (gpu/create-context!)]
  (try
    (gpu/attach! ctx 2 64 64 (b/frozen []))
    (println "PROD_ATTACH" (pr-str (gpu/poll! ctx false)))
    (gpu/submit! ctx frame)
    (println "PROD_SUBMIT" (pr-str (gpu/poll! ctx true)))
    (finally (gpu/checked (gpu/c-destroy-context ctx)))))
