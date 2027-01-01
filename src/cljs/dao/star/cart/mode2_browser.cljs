(ns dao.star.cart.mode2-browser
  "Cart-owned browser entrypoint composing dao.star.cart onto generic
   dao.star.mode2-browser."
  (:require [dao.star.cart :as cart]
            [dao.star.mode2-browser :as mode2-browser]))


(defn init
  "Initialize Mode 2 browser cart runtime on page load."
  []
  (mode2-browser/init-host!
    {:make-vm cart/make-cart-vm
     :render-sse cart/render-cart-sse
     :stream-identities {:in :cart/in :out :cart/out}
     :dom-id "cart-app"
     :add-btn-id "add-btn"
     :handback-btn-id "hand-back-btn"
     :initial-model {:qty 0 :mode :fat}
     :click-input {:act "add" :qty 1}}))
