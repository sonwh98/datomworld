(ns dao.star.cart
  "Mode 2 cart program compiled off dao.await onto linearized kernels
   (yin.vm.debruijn.register default, yin.vm.debruijn.stack, yin.vm.semantic)."
  (:require [clojure.walk :as walk]
            [dao.jing :as jing]
            [dao.stream :as stream]
            [yang.clojure :as clj]
            [yin.vm :as vm]
            [yin.vm.debruijn.register :as register]
            [yin.vm.debruijn.stack :as stack]
            [yin.vm.engine :as engine]
            [yin.vm.semantic :as semantic]
            [yin.vm.semantic.code :as code]
            [yin.vm.semantic.layout :as layout]
            [yin.vm.semantic.linearize :as linearize]))


(def cart-forms
  "Pure linearized Mode 2 cart AST: reads `{:act .. :qty ..}` from `in` stream
   cursor and emits updated cart quantity to `out` stream."
  '(let [ic (stream/cursor in)]
     (loop [qty 0]
       (let [v (stream/next! ic)
             next-qty (if (= "remove" (get v :act))
                        (- qty (or (get v :qty) 1))
                        (+ qty (or (get v :qty) 1)))]
         (stream/put! out {:qty next-qty})
         (recur next-qty)))))


(defn- lower-stream-ops
  "Lower `stream/cursor`, `stream/next!`, and `stream/put!` application nodes
   into canonical `:stream/cursor`, `:stream/next`, and `:stream/put` AST nodes."
  [ast]
  (walk/postwalk
    (fn [node]
      (if (and (map? node)
               (= :application (:type node))
               (= :variable (get-in node [:operator :type])))
        (let [op (get-in node [:operator :name])
              args (:operands node)]
          (case op
            stream/cursor {:type :stream/cursor :source (first args)}
            stream/next! {:type :stream/next :source (first args)}
            stream/put! {:type :stream/put :target (first args) :val (second args)}
            node))
        node))
    ast))


(defn compile-cart-source
  "Compile `cart-forms` into `{:vector v :source-index {A #{tree-addr}}}`."
  []
  (let [ast (lower-stream-ops (clj/compile cart-forms))
        v (:vector (linearize/project ast))]
    {:vector v
     :source-index {(jing/segment-key v) #{(jing/segment-key [:yin/tree ast])}}}))


(defn compile-cart-vector
  "Compile `cart-forms` into a canonical semantic program vector."
  []
  (:vector (compile-cart-source)))


(defn make-cart-vm
  "Create a parked Mode 2 cart VM on `:register` (default), `:stack`, or
   `:semantic`, wired with local `in` and `out` stream handles."
  [{:keys [kernel in out] :or {kernel :register}}]
  (let [{:keys [vector source-index]} (compile-cart-source)
        vm0 (assoc (semantic/create-vm {:primitives vm/primitives})
                   :capability-secret (str (random-uuid)))
        in-ref (engine/issue-ref vm0 :stream-ref :cart/in)
        out-ref (engine/issue-ref vm0 :stream-ref :cart/out)
        vm1 (-> vm0
                (assoc-in [:resources :cart/in] in)
                (assoc-in [:resources :cart/out] out)
                (assoc :env {'in in-ref 'out out-ref}
                       :free-env {'in in-ref 'out out-ref}))
        parked (vm/run (semantic/load-vector vm1 vector code/contract))]
    (case kernel
      :semantic {:machine parked :kernel :semantic :semantic-template parked :source-index source-index}
      :register (let [r (register/create-vm {:bodies [] :instructions []}
                                            {:primitives vm/primitives})
                      [space] (layout/machine-space parked)]
                  {:machine (layout/kernel-task parked r)
                   :kernel :register
                   :kernel-space space
                   :semantic-template parked
                   :source-index source-index
                   :receiver r})
      :stack (let [s (stack/create-vm [] {:primitives vm/primitives})
                   [space] (layout/machine-space parked)]
               {:machine (layout/kernel-task parked s)
                :kernel :stack
                :kernel-space space
                :semantic-template parked
                :source-index source-index
                :receiver s}))))


(defn step-cart-gesture
  "Pure/stepped local cart transition for Slice 0 / browser controller:
   given current state `{:qty n}` and gesture `{:act \"add\"|\"remove\" :qty k}`,
   returns updated state `{:qty n'}`."
  [state gesture]
  (let [qty (or (:qty state) 0)
        delta (or (:qty gesture) 1)
        next-qty (case (:act gesture)
                   "remove" (max 0 (- qty delta))
                   (+ qty delta))]
    {:qty next-qty}))


(defn render-cart-sse
  "Render a Datastar-compatible SSE patch-elements frame for `#cart-qty`
   and `#custody-mode`."
  [occurrence {:keys [qty mode] :or {mode :fat}}]
  (str "event: datastar-patch-elements\n"
       "data: elements <div id=\"cart-app\" data-occurrence=\"" occurrence "\">"
       "<span id=\"cart-qty\">" qty "</span>"
       "<span id=\"custody-mode\">" (name mode) "</span>"
       "</div>\n\n"))


(defn project-cart-effect
  "Project cart state into an `:http/chunk` effect map matching `dao.stream.http.md`."
  [exchange occurrence model]
  {:http/effect :http/chunk
   :http/exchange exchange
   :http/body (render-cart-sse occurrence model)})


(defn append-target-admit!
  "Append a consequential cart write through an enrolled server target's fenced
   writer via `:yin.k/admit`."
  [fenced-writer target-id op-id intent value]
  (stream/append! fenced-writer
                  {:yin.k/admit true
                   :yin.k/target target-id
                   :yin.k/op-id op-id
                   :yin.k/intent intent
                   :yin.k/value value}))
