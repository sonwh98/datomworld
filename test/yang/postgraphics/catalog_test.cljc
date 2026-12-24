(ns yang.postgraphics.catalog-test
  (:require [clojure.test :refer [deftest is]]
            [yang.frontend :as frontend]
            [dao.stream :as stream]
            [dao.stream.memory-log :as log]
            [yang.postgraphics.catalog :as catalog]
            [yang.postgraphics.wgpu.compute :as compute]
            [yang.postgraphics.wgpu.media :as media]
            [yang.postgraphics.wgpu.xr :as xr]))


(def world
  {:dao.postgraphics/world :root/menu :frame 71 :dao.postgraphics/profile :profile/menu
   :clocks {:master :clock/app :anchor-us 0 :clock/app {:tick 10 :hz 120}}
   :space {:id :space/main :units :dp :origin :top-left :extent [800 600]}
   :roots [:card] :definitions [] :source :src/menu
   :nodes {:card {:id :card :op/kind :ui/group :transform [:translate 10 20]
                  :children [[:root/menu :panel] [:root/menu :action]]}
           :panel {:id :panel :op/kind :vector/shape :shape [:rect [0 0 80 40]] :fill [1 0 0 1]}
           :action {:id :action :op/kind :meta/region :rect [0 0 80 40]
                    :op/meta {:node-id :menu/save :a11y/role :button :a11y/label "Save"}}}})


(def selection
  {:attempt-id [2 0] :epoch 4 :world-addr :root/menu :effective-view {:pose :head/pinned}
   :profile :profile/menu :generation 7 :coordinate-space-id :space/main})


(def catalog (catalog/install))
(def gpu :yang.postgraphics/wgpu)
(def request {:yang.frontend/id gpu})
(def manifest (catalog/manifest gpu))


(deftest pinned-catalog
  (is (= 4 (count (:yang.frontend/entries catalog))))
  (doseq [id (keys catalog/bindings)]
    (let [m (catalog/manifest id)]
      (is (frontend/valid-target-manifest? m))
      (is (= :ok (:status (catalog/select catalog m))))))
  (is (not (frontend/valid-target-manifest? (assoc manifest :yang.frontend/revision ""))))
  (is (not (frontend/valid-target-manifest? (dissoc manifest :yang.frontend/support-profile))))
  (is (identical? catalog (catalog/install catalog manifest (catalog/bindings gpu))))
  (is (= :yang.frontend/revision-conflict (:reason (catalog/install catalog manifest identity))))
  (is (= :yang.frontend/unknown (:reason (catalog/select catalog {:yang.frontend/id :unknown/target}))))
  (is (= :yang.frontend/incompatible (:reason (catalog/select catalog (assoc request :yang.frontend/spi 2)))))
  (let [more (catalog/install catalog (assoc manifest :yang.frontend/revision "2") identity)]
    (is (= :yang.frontend/ambiguous (:reason (catalog/select more request))))
    (is (= manifest (:manifest (catalog/select catalog request))))))


(deftest live-coverage
  (let [closure {:address :hash/closure
                 :profiles {:hash/nao-wgpu-support {:required #{:storage} :limits {:side 256}}
                            :hash/yang-postgraphics-wgpu-lowering
                            {:contributors [{:module :hash/ui :export :ui/lower :signature :sig/ui :dependencies []}]}}
                 :modules {:hash/ui {:exports {:ui/lower {:signature :sig/ui :role :lower :dependencies []}}}}}
        facts {:address :hash/adapter :features #{:storage} :limits {:side 512}}]
    (is (= :ok (:status (catalog/select catalog request closure facts))))
    (is (= :unsupported (:reason (catalog/select catalog request closure (assoc facts :features #{})))))
    (is (= :unsupported (:reason (catalog/select catalog request closure (assoc-in facts [:limits :side] 1)))))
    (is (= :missing-export (:reason (catalog/select catalog request (dissoc closure :modules) facts))))))


(deftest separate-cursors
  (let [handle (:dao.stream/handle (log/create! {:dao.stream/type log/transport-type}))
        id (:dao.stream/identity (stream/descriptor handle))
        attach #(catalog/attach (catalog/select catalog {:yang.frontend/id %}) handle id)
        a (attach gpu) b (attach :yang.postgraphics/software)]
    (stream/append! handle world)
    (let [[read-a value] (catalog/read-frame a)
          closed (catalog/detach read-a)]
      (is (= world value))
      (is (= 71 (:fence closed)))
      (is (nil? (second (catalog/read-frame closed))))
      (is (= world (second (catalog/read-frame b))))
      (is (= :refused (:status (catalog/attach (:selected b) handle :other)))))))


(defn replay
  [id context]
  (catalog/replay (catalog/select catalog {:yang.frontend/id id}) world (merge {:selection selection} context)))


(deftest same-root
  (let [lower (fn [o _ _] {:segments [(:occurrence o)] :dependencies [] :fragments []})
        display (replay gpu {:lowerers (zipmap [:ui/group :vector/shape :meta/region] (repeat lower))})
        candidate (replay :yang.postgraphics/interaction {})
        report (assoc (dissoc candidate :derivation) :message/kind :dao.terminal/presented-geometry
                      :generation-id 7 :frame-id 0)
        accessibility (replay :yang.postgraphics/a11y {:confirmed report})
        support {:kinds #{:ui/group :vector/shape :rect :meta/region} :max-ops 2 :output-space :linear-srgb}
        paint (replay :yang.postgraphics/software support)]
    (doseq [result [display candidate accessibility paint]]
      (is (= :ok (:status result)))
      (is (= :root/menu (get-in result [:derivation :source]))))
    (is (identical? (:selection display) (:selection candidate)))
    (is (= [10 540 80 40] (get-in candidate [:nodes 0 :regions 0 :bounds])))
    (is (= "Save" (get-in accessibility [:nodes 0 :a11y/label])))
    (doseq [attribute [{:a11y/label "Save"} {:a11y/value "Saved"}]]
      (let [w (assoc-in world [:nodes :action :op/meta] (assoc attribute :node-id :menu/save))
            result (catalog/replay (catalog/select catalog {:yang.frontend/id :yang.postgraphics/a11y})
                                   w {:selection selection :confirmed report})]
        (is (= attribute (select-keys (first (:nodes result)) (keys attribute))))))
    (is (= :refused (:status (replay :yang.postgraphics/a11y {:confirmed (assoc report :attempt-id [1 0])}))))
    (is (= :refused (:status (replay :yang.postgraphics/interaction {:selection (assoc selection :world-addr :other)}))))
    (is (= 1 (count (:paint paint))))
    (is (= :refused (:status (replay :yang.postgraphics/software (assoc support :max-ops 0)))))))


(deftest deferred-domains
  (let [view {:views [:left :right] :required [:camera] :clocks {:predicted-display-us [10 0]}}
        pose {:valid? true :pose :head/a}
        frame {:address :frame/a :lease [2 0] :generation 1 :start-us [0 0] :end-us [11 0]}
        job {:id :job/a :published-inputs [:field] :deadline-us [10 0]}]
    (is (= :ok (:status (xr/cadence view pose #{:camera}))))
    (is (= :refused (:status (xr/cadence view pose #{}))))
    (is (= :ok (:status (media/cadence frame (assoc frame :expires-us [11 0]) [10 0]))))
    (is (= :refused (:status (media/cadence frame nil [10 0]))))
    (is (= :ok (:status (compute/cadence job [10 0] true))))
    (is (= :refused (:status (compute/cadence job [11 0] true))))))
