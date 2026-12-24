(ns yang.postgraphics.catalog
  "Structured SPI fixtures, independent attachment cursors and pinned replay."
  (:require [dao.nao.wgpu.ledger :as ledger]
            [dao.stream :as stream]
            [yang.frontend :as frontend]
            [yang.postgraphics.a11y :as a11y]
            [yang.postgraphics.interaction :as interaction]
            [yang.postgraphics.software :as software]
            [yang.postgraphics.wgpu-terminal :as wgpu]))


(def bindings
  {:yang.postgraphics/wgpu wgpu/project
   :yang.postgraphics/interaction interaction/candidate
   :yang.postgraphics/a11y a11y/project
   :yang.postgraphics/software software/project})


(defn manifest
  [id]
  (let [n (name id) runtime (if (= n "wgpu") "nao-wgpu" n)]
    {:yang.frontend/id id :yang.frontend/spi 1 :yang.frontend/revision "1"
     :yang.frontend/language :dao.postgraphics/visual
     :yang.frontend/grammar {:yang.grammar/package :hash/visual-schema
                             :yang.grammar/entries {:world :dao.postgraphics/world :view :dao.postgraphics.view/viewer}
                             :yang.grammar/export-profile :dao.postgraphics/visual}
     :yang.frontend/options-schema :hash/compiler-options
     :yang.frontend/lowering-profile (keyword "hash" (str "yang-postgraphics-" n "-lowering"))
     :yang.frontend/runtime-profile (keyword "hash" (str runtime "-stream-v1"))
     :yang.frontend/support-profile (keyword "hash" (str runtime "-support"))}))


(defn install
  ([] (reduce-kv (fn [catalog id f] (frontend/install catalog (manifest id) f))
                 frontend/empty-catalog bindings))
  ([catalog m f] (frontend/install catalog m f)))


(defn select
  ([catalog request] (frontend/select catalog request))
  ([catalog request {:keys [profiles modules] :as closure} facts]
   (let [{:keys [manifest] :as selected} (select catalog request)
         support (get profiles (:yang.frontend/support-profile manifest))
         lowering (get profiles (:yang.frontend/lowering-profile manifest))
         export? (fn [{:keys [module export signature dependencies]}]
                   (let [entry (get-in modules [module :exports export])]
                     (and signature (= :lower (:role entry)) (= signature (:signature entry))
                          (= dependencies (:dependencies entry)) (every? modules dependencies))))]
     (cond
       (= :refused (:status selected)) selected
       (not (and (:address closure) lowering (vector? (:contributors lowering)) (every? export? (:contributors lowering))))
       {:status :refused :reason :missing-export}
       (not (and support (:address facts)
                 (every? #(contains? (:features facts) %) (:required support))
                 (every? (fn [[k v]] (<= v (get-in facts [:limits k] 0))) (:limits support))))
       {:status :refused :reason :unsupported}
       :else (assoc selected :closure (:address closure) :capabilities (:address facts)
                    :budgets (:budgets (ledger/open (:budgets facts {}))))))))


(defn- occurrences
  [world]
  (let [root (:dao.postgraphics/world world) [w h] (get-in world [:space :extent])]
    (letfn [(visit
              [id [x y] clips ancestors]
              (let [node (get-in world [:nodes id])
                    [op a b] (:transform node [:translate 0 0])
                    [dx dy :as offset] (if (= op :translate) [(+ x a) (+ y b)] [x y])
                    [tag [l t width height]] (:clip node)
                    clips (cond-> clips (= tag :rect) (conj [(+ dx l) (+ dy t) width height]))]
                (when (or (not= id (:id node)) (contains? ancestors id))
                  (throw (ex-info "Invalid scoped reference" {:reason :scope})))
                (into [{:node node :occurrence [root [] id] :offset offset :clips clips
                        :unsupported (or (not= op :translate) (:mask node) (and tag (not= tag :rect)))}]
                      (mapcat (fn [[scope child]]
                                (when-not (= root scope) (throw (ex-info "Foreign reference" {:reason :scope})))
                                (visit child offset clips (conj ancestors id))))
                      (:children node))))]
      (into [] (mapcat #(visit % [0 0] [[0 0 w h]] #{})) (:roots world)))))


(defn replay
  [{:keys [binding manifest capabilities closure] :as selected} world context]
  (if-not (= :ok (:status selected))
    selected
    (let [result (try
                   (binding world (assoc context :occurrences (or (:occurrences context) (occurrences world))))
                   (catch #?(:cljd Object :cljs :default :default Exception) e
                     {:status :refused :reason (get (ex-data e) :reason :invalid-input)}))]
      (assoc result :derivation
             {:source (:dao.postgraphics/world world) :profile (:dao.postgraphics/profile world)
              :interpreter (:yang.frontend/lowering-profile manifest) :manifest (wgpu/address manifest)
              :revision (:yang.frontend/revision manifest) :capabilities capabilities :closure closure
              :input-position (:input-position context) :parameters (:parameters context {})
              :output (wgpu/address result)}))))


(defn attach
  [selected handle identity]
  (let [cursor (stream/cursor handle stream/anchor-oldest)]
    (if (and (= :ok (:status selected)) (= :dao.stream/ok (:dao.stream/outcome cursor))
             (= identity (:dao.stream/identity (stream/descriptor handle))))
      {:selected selected :handle handle :identity identity :cursor (:dao.stream/cursor cursor)}
      {:status :refused :reason :attachment})))


(defn read-frame
  [{:keys [handle cursor detached?] :as branch}]
  (if detached? [branch nil]
      (let [result (stream/next handle cursor)]
        (case (:dao.stream/outcome result)
          :dao.stream/ok [(assoc branch :cursor (:dao.stream/cursor result)
                                 :frame (:frame (:dao.stream/value result))) (:dao.stream/value result)]
          (:dao.stream/end :dao.stream/blocked) [branch nil]
          [(assoc branch :status :fault) nil]))))


(defn detach
  [branch]
  (-> branch (assoc :detached? true :fence (:frame branch)) (dissoc :handle)))
