(ns dao.postgraphics.derive-test
  "dao.postgraphics.derive against v11 §4 (:240-264) and the downgrade path
   of stage 3 (:87, :104).

   Gate rows (dao.postgraphics.v11.md:523-524, :529): an optional feature
   downgrades only through an authorized derivation, which yields a distinct
   root and a diagnostic; pins are verified at the frame boundary; a
   snapshot of another identity publishes nothing; a gap adopts the next
   complete snapshot; detach releases only the attachments it owns; the
   shared World is never mutated or republished."
  (:require [clojure.test :refer [are deftest is]]
            [dao.postgraphics.derive :as d]
            [dao.postgraphics.profile :as profile]
            [dao.postgraphics.profile-test :as ft]
            [dao.postgraphics.world :as w]))


(defn menu
  "The §3.1 menu root, scoped."
  []
  (w/scoped (ft/read-fixture "world/menu.edn")))


(def menu-context
  {:profile (ft/fixture-profile "menu")
   :profile-registry (ft/fixture-registry "base")})


(defn contrast
  "The §4 contrast observer: every text fill is set to black, unless the
   required ratio is beyond what a fill can reach."
  []
  (fn [snapshot context]
    (let [text? (fn [node] (= :text/paragraph (:op/kind node)))]
      (if (> (get-in context [:parameters :minimum-ratio] 4.5) 19)
        {:status :refused :reason :contrast-impossible
         :affected-nodes (vec (sort-by str (keys (filter (comp text? val)
                                                         (:nodes snapshot)))))}
        {:root (update snapshot :nodes
                       (fn [nodes]
                         (into {} (map (fn [[id node]]
                                         [id (cond-> node (text? node) (assoc :fill [0 0 0 1]))]))
                               nodes)))}))))


(def pins
  "The derivation the §4 example records, as pins."
  {:interpreter :hash/contrast-v2
   :profile :profile/contrast
   :capabilities :hash/display7
   :output :root/menu-hc
   :input-position [:menu/session7 71]
   :parameters {:minimum-ratio 7}
   :closure :hash/fonts-and-theme})


(defn refusal-reason
  [result]
  (:reason (:diagnostic result)))


(defn reasons
  "The distinct reasons of a refusal, as a set."
  [result]
  (into #{} (map :reason) (:diagnostics result)))


(defn change
  "control with one key of its record replaced."
  [control key value]
  (update control :control assoc key value))


(defn- rechild
  "The card's children with each node renamed, split or dropped by ID."
  [children rewrite]
  (vec (mapcat (fn [[root id]]
                 (mapv (fn [new-id] [root new-id]) (or (rewrite id) [id])))
               children)))


(def base-mapping
  "A one-to-one mapping of the menu's four nodes."
  [{:derived :card :source [:card]}
   {:derived :panel :source [:panel]}
   {:derived :label :source [:label]}
   {:derived :action :source [:action]}])


(defn mapping-refusal
  "The interpretation of the unchanged menu under an explicit mapping."
  [mapping]
  (d/interpret (menu) (fn [s _] {:root s :mapping mapping}) pins))


;; -----------------------------------------------------------------------------
;; Interpreting one snapshot (v11:258)
;; -----------------------------------------------------------------------------


(deftest interpreting-one-snapshot-publishes-a-distinct-root-with-its-derivation
  (let [snapshot (menu)
        derived (d/interpret snapshot (contrast) pins)
        root (:root derived)]
    (is (= :derived (:status derived)))
    (is (= :root/menu-hc (get root w/world-key)))
    (is (not= (get root w/world-key) (get snapshot w/world-key))))
  (let [snapshot (menu)
        before (w/digest snapshot)
        root (:root (d/interpret snapshot (contrast) pins))
        record (get root w/derivation-key)]
    (is (= {:source :root/menu :interpreter :hash/contrast-v2 :profile :profile/contrast
            :capabilities :hash/display7 :output :root/menu-hc
            :input-position [:menu/session7 71] :parameters {:minimum-ratio 7}
            :closure :hash/fonts-and-theme :inputs {} :kind :derivation}
           (dissoc record :mapping :omitted)))
    (is (d/derivation? record))
    (is (= {:card [:card] :panel [:panel] :label [:label] :action [:action]}
           (into {} (map (juxt :derived :source)) (:mapping record)))
        "node IDs are retained, one to one")
    (is (= [] (:omitted record)))
    (is (= [0 0 0 1] (get-in root [:nodes :label :fill])))
    (is (= [1 1 1 1] (get-in snapshot [:nodes :label :fill])))
    (is (= before (w/digest (menu))) "the snapshot is left as it was")
    (is (= [:root/menu-hc :panel] (first (get-in root [:nodes :card :children])))
        "children scoped into the old root follow the new one")
    (is (= (:roots root) (:roots snapshot)))
    (is (= :admitted (:status (w/admission root menu-context)))
        "the derived root is a World stages 1 and 2 admit")
    (is (= (w/digest (-> snapshot
                         (dissoc w/world-key)
                         (assoc-in [:nodes :label :fill] [0 0 0 1])
                         (update-in [:nodes :card :children]
                                    (fn [children]
                                      (mapv (fn [[_ id]] [:root/menu-hc id]) children)))))
           (w/digest (dissoc root w/derivation-key w/world-key)))
        "beyond the interpreter's own change, the address and the record, the
        root is the snapshot")))


(deftest a-derivation-record-is-closed-and-its-output-is-distinct
  (let [record (get-in (d/interpret (menu) (contrast) pins) [:root w/derivation-key])]
    (are [mutate path reason] (some (fn [diagnostic]
                                      (and (= path (:node-path diagnostic))
                                           (= reason (:reason diagnostic))))
                                    (d/validate-derivation (mutate record)))
      #(assoc % :tint 3) [:tint] :unknown-field
      #(dissoc % :closure) [:closure] :field-required
      #(dissoc % :input-position) [:input-position] :field-required
      #(assoc % :interpreter "contrast") [:interpreter] :address-required
      #(assoc % :source :profile) [:source] :address-required
      #(assoc % :output :root/menu) [:output] :output-is-source
      #(assoc % :input-position 71) [:input-position] :position-required
      #(assoc % :input-position [:menu/session7 -1]) [:input-position] :position-required
      #(assoc % :input-position [:menu/session7]) [:input-position] :position-required
      #(assoc % :parameters []) [:parameters] :map-required
      #(assoc % :inputs [:a]) [:inputs] :map-required
      #(assoc % :kind :other) [:kind] :kind-invalid)
    (is (= [] (d/validate-derivation (-> record
                                         (dissoc :inputs :kind :mapping :omitted)
                                         (assoc :kind :approximation)))))
    (is (= [] (d/validate-derivation (assoc record :inputs {:theme :hash/dark}))))
    (is (= [:kind] (:node-path (first (d/validate-derivation (assoc record :kind 7))))))
    (is (= :root/menu-hc (:source (first (d/validate-derivation (assoc record :kind 7))))))
    (is (not (d/derivation? 7)))
    (is (= 1 (count (d/validate-derivation 7))))))


(deftest the-shared-world-is-never-mutated-or-republished
  (let [snapshot (menu)]
    (is (= :output-is-source
           (refusal-reason (d/interpret snapshot (contrast) (assoc pins :output :root/menu)))))
    (is (= :output-mismatch
           (refusal-reason (d/interpret snapshot
                                        (fn [s _] {:root (assoc s w/world-key :root/other)})
                                        pins)))
        "a root that names an address of its own")
    (is (= :root/menu-hc
           (get-in (d/interpret snapshot
                                (fn [s _] {:root (assoc s w/world-key :root/menu-hc)}) pins)
                   [:root w/world-key]))
        "the output address itself is honored")
    (is (= :root-required (refusal-reason (d/interpret snapshot (fn [_ _] {}) pins)))))
  (let [ephemeral (assoc (menu) w/revision-key [:producer/a 9])
        root (:root (d/interpret ephemeral (contrast) pins))]
    (is (contains? ephemeral w/revision-key))
    (is (not (contains? root w/revision-key))
        "a derived root never carries the producer's revision reference")))


(deftest node-ids-are-retained-unless-a-mapping-accounts-for-every-occurrence
  (let [lost (d/interpret (menu) (fn [s _] {:root (update s :nodes dissoc :label)}) pins)]
    (is (= :node-ids-not-retained (refusal-reason lost)))
    (is (= {:lost [:label] :added []} (:evidence (:diagnostic lost))))
    (is (= [:label] (:affected-nodes lost))))
  (is (= :node-ids-not-retained
         (refusal-reason
           (d/interpret (menu)
                        (fn [s _]
                          {:root (update s :nodes assoc :extra
                                         {:id :extra :op/kind :ui/group})})
                        pins)))))


(deftest a-mapping-covers-split-merged-and-omitted-occurrences
  (let [split (fn [s _]
                (let [label (:label (:nodes s))]
                  {:root (-> s
                             (update :nodes (fn [nodes]
                                              (-> nodes
                                                  (dissoc :label :action)
                                                  (assoc :label-a (assoc label :id :label-a)
                                                         :label-b (assoc label :id :label-b)))))
                             (update-in [:nodes :card :children]
                                        (fn [children]
                                          (rechild children {:label [:label-a :label-b]
                                                             :action []}))))
                   :mapping [{:derived :card :source [:card]}
                             {:derived :panel :source [:panel]}
                             {:derived :label-a :source [:label]}
                             {:derived :label-b :source [:label]}
                             {:omitted :action :reason :not-observable}]}))
        derived (d/interpret (menu) split pins)
        record (:derivation derived)]
    (is (= :derived (:status derived)))
    (is (= [{:derived :card :source [:card]} {:derived :panel :source [:panel]}
            {:derived :label-a :source [:label]} {:derived :label-b :source [:label]}]
           (:mapping record)))
    (is (= [{:omitted :action :reason :not-observable}] (:omitted record)))
    (is (= :admitted (:status (w/admission (:root derived) menu-context)))))
  (let [merged (fn [s _]
                 {:root (-> s
                            (update :nodes dissoc :label)
                            (update-in [:nodes :card :children]
                                       (fn [children] (rechild children {:label []}))))
                  :mapping [{:derived :card :source [:card]}
                            {:derived :panel :source [:panel :label]}
                            {:derived :action :source [:action]}]})
        record (:derivation (d/interpret (menu) merged pins))]
    (is (= :derived (:status (d/interpret (menu) merged pins))))
    (is (= {:derived :panel :source [:panel :label]} (second (:mapping record)))
        "one derived occurrence carries both of its sources"))
  (is (= :derived (:status (mapping-refusal base-mapping))))
  (is (= #{:derived-node-unmapped :source-node-unmapped}
         (reasons (mapping-refusal []))))
  (is (= #{:derived-node-unmapped :source-node-unmapped}
         (reasons (mapping-refusal (pop base-mapping))))
      "a source node left out of the mapping leaves its derived twin unaccounted for")
  (is (= #{:derived-node-duplicate}
         (reasons (mapping-refusal (conj base-mapping
                                         {:derived :card :source [:action]
                                          :focus-owner? true}))))
      "a derived node declared twice")
  (is (= #{:mapping-entry-invalid :derived-node-unmapped}
         (reasons (mapping-refusal (assoc base-mapping 0 {:derived :nope :source [:card]}))))
      "an entry naming a node the root does not have covers nothing")
  (is (= #{:mapping-entry-invalid :source-node-unmapped}
         (reasons (mapping-refusal (assoc base-mapping 0 {:derived :card :source [:ghost]})))))
  (is (= #{:focus-owner-required :source-node-unmapped}
         (reasons (mapping-refusal (assoc base-mapping 0 {:derived :card :source [:action]}))))
      "the card no longer accounts for itself, and the action splits without an owner"))


(deftest a-split-interactive-node-keeps-exactly-one-logical-focus-owner
  (let [split (fn [owners]
                (fn [s _]
                  (let [action (:action (:nodes s))]
                    {:root (-> s
                               (update :nodes (fn [nodes]
                                                (-> nodes
                                                    (dissoc :action)
                                                    (assoc :action-a (assoc action :id :action-a)
                                                           :action-b (assoc action :id :action-b)))))
                               (update-in [:nodes :card :children]
                                          (fn [children]
                                            (rechild children {:action [:action-a :action-b]}))))
                     :mapping (concat (take 3 base-mapping)
                                      (map (fn [id]
                                             (cond-> {:derived id :source [:action]}
                                               (contains? owners id)
                                               (assoc :focus-owner? true)))
                                           [:action-a :action-b]))})))
        none (d/interpret (menu) (split #{}) pins)
        both (d/interpret (menu) (split #{:action-a :action-b}) pins)
        one (d/interpret (menu) (split #{:action-a}) pins)]
    (is (= #{:focus-owner-required} (reasons none)))
    (is (= [:action] (:affected-nodes none)))
    (is (= #{:focus-owner-not-unique} (reasons both)))
    (is (= :derived (:status one)))
    (is (= [{:derived :action-a :source [:action] :focus-owner? true}
            {:derived :action-b :source [:action]}]
           (take-last 2 (:mapping (:derivation one))))))
  (let [silent (fn [s _]
                 {:root (-> s
                            (update :nodes dissoc :action)
                            (update-in [:nodes :card :children]
                                       (fn [children] (rechild children {:action []}))))
                  :mapping (conj (vec (take 3 base-mapping))
                                 {:omitted :action :reason :silent})})]
    (is (= :derived (:status (d/interpret (menu) silent pins)))
        "an omitted interactive node is accounted for by its omission")))


(deftest an-impossible-target-reports-the-affected-nodes
  (let [refused (d/interpret (menu) (contrast) (assoc-in pins [:parameters :minimum-ratio] 21))]
    (is (= :refused (:status refused)))
    (is (= :contrast-impossible (refusal-reason refused)))
    (is (= [:label] (:affected-nodes refused)))
    (is (nil? (:root refused)))
    (is (= :semantic (:stage refused))))
  (let [faulted (d/interpret (menu) (fn [_ _] (throw (ex-info "boom" {}))) pins)]
    (is (= :interpreter-fault (refusal-reason faulted)))
    (is (= "boom"
           (get-in faulted [:diagnostic :evidence :evidence :dao.postgraphics/ex-message]))))
  (is (= :admitted
         (:status (w/admission (:root (d/interpret (menu) (contrast) (dissoc pins :parameters)))
                               menu-context)))
      "a missing parameter is the interpreter's default, not a refusal"))


(deftest data-referencing-code-confers-no-execution-authority
  (let [ran (volatile! 0)
        counting (fn [s _] (vswap! ran inc) {:root s})]
    (is (= :interpreter-unbound (refusal-reason (d/interpret (menu) nil pins))))
    (is (= :interpreter-unbound (refusal-reason (d/interpret (menu) :hash/contrast-v2 pins)))
        "an address is not its function")
    (is (= :field-required
           (refusal-reason (d/interpret (menu) counting (dissoc pins :closure))))
        "nothing runs before the record's shape admits")
    (is (zero? @ran))
    (is (= :nonfinite
           (refusal-reason (d/interpret (assoc-in (menu) [:space :extent 0]
                                                  (* 1.0E308 10.0))
                                        counting pins))))
    (is (zero? @ran))
    (is (= :derived (:status (d/interpret (menu) counting pins))))
    (is (= 1 @ran))))


(deftest an-approximation-needs-an-authorized-derivation
  (let [approximating (assoc pins :kind :approximation)
        refused (d/interpret (menu) (contrast) approximating)
        derived (d/interpret (menu) (contrast)
                             (assoc approximating :authorized #{:hash/contrast-v2}))]
    (is (= :derivation-unauthorized (refusal-reason refused)))
    (is (= :sink-coverage (:stage refused)))
    (is (= :derivation-unauthorized
           (refusal-reason (d/interpret (menu) (contrast)
                                        (assoc approximating :authorized #{:hash/other})))))
    (is (= :derived (:status derived)))
    (is (= :approximation (get-in derived [:derivation :kind]))))
  (is (= :derived (:status (d/interpret (menu) (contrast) pins)))
      "a plain derivation needs no authorization"))


(deftest without-an-output-pin-the-root-is-named-by-its-content
  (let [derived (d/interpret (menu) (contrast) (dissoc pins :output))
        root (:root derived)]
    (is (= :derived (:status derived)))
    (is (w/content-address? (get root w/world-key)))
    (is (= (get root w/world-key) (get-in derived [:derivation :output])))
    (is (not= (get root w/world-key) (get-in (d/interpret (menu) identity pins)
                                             [:root w/world-key])))
    (is (= (get root w/world-key)
           (get-in (d/interpret (menu) (contrast) (dissoc pins :output))
                   [:root w/world-key]))
        "one snapshot, one interpretation: one address; another reading, another")))


;; -----------------------------------------------------------------------------
;; The downgrade path of stage 3 (v11:87, :104)
;; -----------------------------------------------------------------------------


(def hangar-context
  {:profile (ft/fixture-profile "stage")
   :profile-registry (ft/fixture-registry "base" "scene" "stage")
   :closure {[:field/dust 240] {:shape [240 4]}
             [:field/dust 239] {:shape [240 4]}}})


(def hangar-features
  "Every feature the hangar uses."
  #{:scene/skin :scene/morphs :material/coat :material/transmission :material/sheen
    :material/emissive :material/normal-map :material/occlusion-map :material/double-sided
    :light/shadows :scene/bulk-instances :scene/panels :camera/depth-of-field
    :camera/tonemapping :camera/exposure :scene/fog :scene/bloom :scene/ambient-occlusion
    :scene/grading :scene/image-based-lighting})


(defn hangar-sink
  "A stage display with features, authorized for derivations."
  [features derivations]
  {:sink :display/stage
   :features features
   :capabilities #{:scene/multilayer-pbr}
   :resolved (conj (set (:definitions (ft/read-fixture "world/hangar.edn"))) :hash/pbr)
   :derivations derivations})


(defn full-context
  []
  (assoc hangar-context :sink (hangar-sink hangar-features #{})))


(defn no-coat-context
  "The hangar before a display without clearcoat, authorizing the no-coat
   derivation and pinning the capability evidence."
  []
  (assoc hangar-context
         :capabilities :hash/display7
         :sink (hangar-sink (disj hangar-features :material/coat) #{:hash/no-coat})))


(def no-coat
  "The local binding of the profile's no-coat fallback."
  {:hash/no-coat (d/without-feature :material/coat)})


(deftest the-stage-3-downgrade-yields-a-distinct-derived-root-and-a-diagnostic
  (let [hangar (ft/read-fixture "world/hangar.edn")
        admitted (w/admission hangar (full-context))
        approximated (w/admission hangar (no-coat-context))
        final (d/approximate approximated no-coat (no-coat-context))]
    (is (= :admitted (:status admitted)))
    (is (= :approximate (:status approximated)))
    (is (= [{:feature :material/coat :derive :hash/no-coat}] (:downgrade approximated)))
    (is (= :admitted (:status final)))
    (is (true? (:approximated? final)))
    (is (= :covered (:sink-coverage final)))
    (is (nil? (get-in final [:world :nodes :pilot :material :clearcoat]))
        "the derived root drops the coat")
    (is (= 0.2 (get-in hangar [:roots 0 :children 0 :material :clearcoat]))
        "the shared World is left as it was")
    (is (= :optional-downgraded (:reason (:diagnostic final)))
        "the approximation's diagnostic travels beside the admitted root")
    (is (= :approximation (get-in final [:derivation :kind])))
    (is (= :hash/no-coat (get-in final [:derivation :interpreter])))
    (is (= :material/coat (get-in final [:derivation :parameters :feature])))
    (is (= :hash/display7 (get-in final [:derivation :capabilities])))
    (is (w/content-address? (get-in final [:world w/world-key])))
    (is (not= (get-in final [:world w/world-key]) (get hangar w/world-key)))
    (is (= 1 (count (:derivations final))))
    (is (= (get-in final [:world w/derivation-key]) (:derivation final)))
    (is (= :admitted (:status (w/admission (:world final) (full-context))))
        "the derived root still admits before a display that has the coat")))


(deftest an-unauthorized-unbound-or-unpinned-downgrade-refuses
  (let [hangar (ft/read-fixture "world/hangar.edn")
        context (no-coat-context)
        approximated (w/admission hangar context)
        unauthorized (w/admission hangar
                                  (assoc hangar-context
                                         :sink (hangar-sink
                                                 (disj hangar-features :material/coat) #{})))]
    (is (= :approximate (:status approximated)))
    (is (= :refused (:status unauthorized)))
    (is (= :derivation-unauthorized (refusal-reason unauthorized)))
    (is (= unauthorized (d/approximate unauthorized no-coat context))
        "a refusal is not an approximation to derive from")
    (is (= :interpreter-unbound
           (refusal-reason (d/approximate approximated {} context)))
        "an authorized address without a local binding")
    (is (= :capabilities-unpinned
           (refusal-reason (d/approximate approximated no-coat (dissoc context :capabilities))))
        "nothing is derived without pinned capabilities")))


(deftest a-result-that-is-not-an-approximation-is-answered-unchanged
  (let [hangar (ft/read-fixture "world/hangar.edn")
        admitted (w/admission hangar (full-context))
        refused (w/admission hangar (assoc hangar-context :sink (hangar-sink #{} #{})))]
    (is (= admitted (d/approximate admitted no-coat {})))
    (is (= refused (d/approximate refused no-coat {})))
    (is (= 7 (d/approximate 7 no-coat {})))))


(deftest without-feature-drops-only-what-exercises-the-feature
  (let [hangar (ft/read-fixture "world/hangar.edn")
        coat (get-in (d/interpret hangar (d/without-feature :material/coat) pins)
                     [:root :nodes :pilot :material])
        normal (get-in (d/interpret hangar (d/without-feature :material/normal-map) pins)
                       [:root :nodes :pilot :material])
        pilot (get-in (d/interpret hangar (d/without-feature :material/normal-map) pins)
                      [:root :nodes :pilot])]
    (is (= 0.42 (:roughness coat)))
    (is (= 0.3 (:sheen coat)))
    (is (nil? (:clearcoat coat)))
    (is (= :image/weave (:normal coat)))
    (is (= 0.2 (:clearcoat normal)))
    (is (nil? (:normal normal)))
    (is (= [:hip :knee :foot] (get-in pilot [:skin :joints])))
    (is (= :field/temperature (get-in pilot [:attributes :sim/heat])))))


;; -----------------------------------------------------------------------------
;; Attach control data and one attachment (v11:247-262)
;; -----------------------------------------------------------------------------


(def control
  "The §4 attach control record."
  {:control {:action :attach
             :instance :observer/contrast
             :input :stream/menu
             :identity :menu/session7
             :anchor :dao.stream/oldest
             :output :stream/accessible
             :interpreter :hash/contrast-v2
             :profile :profile/contrast
             :capabilities :hash/display7
             :parameters {:minimum-ratio 7}
             :closure :hash/fonts-and-theme}})


(defn opts
  "The local facts the control record's addresses resolve to."
  []
  {:bindings {:hash/contrast-v2 (contrast)}
   :closures {:hash/fonts-and-theme {:theme :dark :fonts #{:font/ui}}}
   :profile (profile/resolve-profile (ft/fixture-profile "contrast")
                                     (ft/fixture-registry "base" "contrast"))
   :capabilities {:display 7 :revision 3}
   :authorized #{}
   :attachments #{:att/contrast}})


(def snapshot
  "One snapshot of the menu stream."
  (ft/read-fixture "world/menu.edn"))


(defn tags
  "The tags of an attachment step's outputs."
  [step]
  (mapv first (second step)))


(defn output-reason
  "The reason of a step's first refused output."
  [step]
  (get-in step [1 0 1 :diagnostic :reason]))


(defn read-at
  "The attachment after one snapshot read at offset."
  [attachment offset]
  (first (d/step attachment {:event :snapshot :position [:menu/session7 offset]
                             :world snapshot})))


(defn attached
  "The contrast attachment with its cursor placed."
  []
  (first (d/step (d/open control (opts)) {:event :cursor :position [:menu/session7 0]})))


(deftest the-section-4-control-record-is-valid-and-its-schema-is-closed
  (is (= [] (d/validate-control control)))
  (are [mutate path reason] (some (fn [diagnostic]
                                    (and (= path (:node-path diagnostic))
                                         (= reason (:reason diagnostic))))
                                  (d/validate-control (mutate control)))
    #(assoc % :extra 1) [:extra] :unknown-field
    #(dissoc % :control) [:control] :map-required
    #(change % :action :detach) [:control :action] :action-invalid
    #(update % :control dissoc :anchor) [:control :anchor] :field-required
    #(change % :anchor :dao.stream/middle) [:control :anchor] :anchor-invalid
    #(change % :output :stream/menu) [:control :output] :input-output-distinct
    #(change % :identity 7) [:control :identity] :identity-required
    #(change % :instance "observer") [:control :instance] :instance-required
    #(change % :parameters []) [:control :parameters] :map-required
    #(change % :interpreter "contrast") [:control :interpreter] :address-required
    #(change % :profile :profile) [:control :profile] :address-required
    #(change % :closure "fonts") [:control :closure] :address-required
    #(change % :kind :other) [:control :kind] :kind-invalid
    #(change % :eye 1) [:control :eye] :unknown-field)
  (is (= [] (d/validate-control (update control :control dissoc :closure)))
      "a control record need not name a closure; opening pins one anyway")
  (is (= :dao.postgraphics.derive/control (:source (first (d/validate-control {:control 7}))))))


(deftest opening-an-attachment-pins-interpreter-closure-profile-and-capabilities
  (let [opened (d/open control (opts))]
    (is (= :open (:status opened)))
    (is (= 0 (:generation opened)))
    (is (fn? (:binding opened)))
    (is (= {:theme :dark :fonts #{:font/ui}} (:closure opened)))
    (is (= :resolved (get-in opened [:profile :status])))
    (is (= {:display 7 :revision 3} (:capabilities opened)))
    (is (= #{:att/contrast} (:attachments opened)))
    (is (nil? (:cursor opened)))
    (is (false? (:adopting? opened))))
  (are [mutate reason] (= reason (refusal-reason (d/open control (mutate (opts)))))
    #(dissoc % :bindings) :interpreter-unbound
    #(assoc % :bindings {:hash/contrast-v2 :not-a-function}) :interpreter-unbound
    #(dissoc % :closures) :closure-unresolved
    #(assoc % :profile {:status :refused}) :profile-unresolved
    #(dissoc % :capabilities) :capabilities-unpinned)
  (let [unpinned (d/open control (dissoc (opts) :closures))]
    (is (= :structural (:stage unpinned)))
    (is (= :attachment-not-opened (:effect unpinned)))
    (is (= [:closure] (:node-path (:diagnostic unpinned))))
    (is (= :observer/contrast (:source (:diagnostic unpinned)))))
  (is (= :interpreter-unbound
         (refusal-reason (d/open control (assoc (opts) :bindings {})))))
  (is (= :closure-unresolved
         (refusal-reason (d/open (update control :control dissoc :closure) (opts))))
      "a record that names no closure still has to pin one to open")
  (is (profile/diagnostic? (:diagnostic (d/open 7 (opts)))))
  (is (profile/diagnostic? (:diagnostic (d/open control {})))))


(deftest a-passive-attachment-starts-at-the-oldest-retained-value
  (let [newest (d/open (change control :anchor :dao.stream/newest) (opts))]
    (is (= :anchor-cannot-bootstrap (refusal-reason newest)))
    (is (= [:anchor] (:node-path (:diagnostic newest))))))


(deftest an-approximating-attachment-must-be-authorized-to-open
  (let [approximating (change control :kind :approximation)]
    (is (= :derivation-unauthorized (refusal-reason (d/open approximating (opts)))))
    (let [opened (d/open approximating (assoc (opts) :authorized #{:hash/contrast-v2}))]
      (is (= :open (:status opened)))
      (is (= #{:hash/contrast-v2} (:authorized opened)))
      (let [[_ outputs] (d/step (first (d/step opened {:event :cursor
                                                       :position [:menu/session7 0]}))
                                {:event :snapshot :position [:menu/session7 71]
                                 :world snapshot})]
        (is (= [:publish] (mapv first outputs)))
        (is (= :approximation (get-in outputs [0 1 :derivation :kind])))))))


(deftest an-attachment-reads-one-snapshot-on-its-own-cursor
  (let [opened (d/open control (opts))
        [unread o1] (d/step opened {:event :snapshot :position [:menu/session7 71]
                                    :world snapshot})]
    (is (= [:refused] (mapv first o1)))
    (is (= :cursor-required (get-in o1 [0 1 :diagnostic :reason])))
    (is (= opened unread) "a refusal changes nothing"))
  (let [a (attached)
        [other o2] (d/step a {:event :snapshot :position [:menu/other 71] :world snapshot})]
    (is (= :identity-mismatch (get-in o2 [0 1 :diagnostic :reason])))
    (is (= {:expected :menu/session7 :stated :menu/other}
           (:evidence (get-in o2 [0 1 :diagnostic]))))
    (is (= a other)))
  (is (= :snapshot-required
         (output-reason (d/step (attached) {:event :snapshot :position [:menu/session7 71]
                                            :world :not-a-world})))
      "an orphan delta is never applied")
  (let [[a outputs] (d/step (attached) {:event :snapshot :position [:menu/session7 71]
                                        :world snapshot})
        value (second (first outputs))]
    (is (= [:publish] (mapv first outputs)))
    (is (= :stream/accessible (:sink value)))
    (is (= [:menu/session7 71] (:position value)))
    (is (w/content-address? (get-in value [:root w/world-key])))
    (is (= [:menu/session7 71] (get-in value [:derivation :input-position])))
    (is (= :root/menu (get-in value [:derivation :source]))
        "the record names the World it derived from, never the instance")
    (is (= {:position [:menu/session7 71] :root (get-in value [:root w/world-key])
            :generation 0}
           (first (:pending a))))
    (is (= [:menu/session7 71] (:position (:last-admitted a))))
    (is (= 1 (count (:history a))))))


(deftest a-publication-stays-pending-until-its-disposition-is-known
  (let [a (read-at (attached) 71)
        entry (first (:pending a))
        confirmed (d/step a {:event :appended :position [:menu/session7 71]
                             :disposition :confirmed})
        rejected (d/step a {:event :appended :position [:menu/session7 71]
                            :disposition :rejected})
        unknown (d/step a {:event :appended :position [:menu/session7 71]
                           :disposition :unknown})
        orphan (d/step a {:event :appended :position [:menu/session7 9]
                          :disposition :confirmed})]
    (is (= [[:settled {:position [:menu/session7 71] :root (:root entry)}]]
           (second confirmed)))
    (is (empty? (:pending (first confirmed))))
    (is (= [[:menu/session7 71]] (:published (first confirmed))))
    (is (= [:faulted] (tags rejected)))
    (is (= :rejected (get-in rejected [1 0 1 :reason])))
    (is (empty? (:pending (first rejected))))
    (is (= [:faulted] (tags unknown)))
    (is (= :unknown (get-in unknown [1 0 1 :reason])))
    (is (= :publication-unknown (get-in orphan [1 0 1 :reason])))
    (is (= (:pending a) (:pending (first orphan)))
        "an unknown publication leaves what is pending alone")))


(deftest an-attachment-that-cannot-meet-its-target-reports-the-nodes
  (let [strict (first (d/step (d/open (change control :parameters {:minimum-ratio 21})
                                      (opts))
                              {:event :cursor :position [:menu/session7 0]}))
        step (d/step strict {:event :snapshot :position [:menu/session7 71]
                             :world snapshot})]
    (is (= [:refused] (tags step)))
    (is (= :contrast-impossible (output-reason step)))
    (is (= [:label] (get-in step [1 0 1 :affected-nodes])))
    (is (empty? (:pending (first step))))
    (is (empty? (:history (first step))))))


(deftest a-gap-adopts-the-next-complete-snapshot
  (let [gapped (d/step (attached) {:event :gap :position [:menu/session7 72]})
        partial (d/step (first gapped) {:event :snapshot :position [:menu/session7 73]
                                        :world snapshot})
        adopted (d/step (first gapped) {:event :snapshot :position [:menu/session7 73]
                                        :world snapshot :complete? true})
        plain (d/step (attached) {:event :snapshot :position [:menu/session7 71]
                                  :world snapshot :complete? true})]
    (is (= [[:gap {:position [:menu/session7 72]}]] (second gapped)))
    (is (true? (:adopting? (first gapped))))
    (is (= 1 (:generation (first gapped))))
    (is (= :snapshot-incomplete (output-reason partial))
        "after a gap only a complete snapshot is read")
    (is (true? (:adopting? (first partial))))
    (is (= [:publish] (tags adopted)))
    (is (false? (:adopting? (first adopted))))
    (is (= [:menu/session7 73] (get-in adopted [1 0 1 :position])))
    (is (= [:publish] (tags plain))
        "without a gap a complete snapshot is just a snapshot")))


(deftest detach-fences-settles-or-faults-and-releases-only-owned-attachments
  (let [a (-> (attached) (read-at 71) (read-at 72) (read-at 73))
        step (d/step a {:event :detach :fence [:menu/session7 72]})
        outputs (second step)
        detached (first step)
        settled (second (first outputs))
        fault (second (nth outputs 2))
        out (second (nth outputs 3))]
    (is (= [:settle :settle :fault :detached] (mapv first outputs)))
    (is (= [:menu/session7 71] (:position settled)))
    (is (= [:menu/session7 73] (:position fault)))
    (is (= [:menu/session7 72] (:fence out)))
    (is (= [[:menu/session7 71] [:menu/session7 72]] (:settled out)))
    (is (= [[:menu/session7 73]] (:faulted out)))
    (is (= [:att/contrast] (:release out)))
    (is (= :detached (:status detached)))
    (is (empty? (:pending detached)))
    (is (= 1 (:generation detached)))
    (is (= :attachment-closed
           (get-in (d/step detached {:event :snapshot :position [:menu/session7 74]
                                     :world snapshot})
                   [1 0 1 :reason]))
        "a detached attachment reads nothing")
    (is (= :attachment-closed
           (get-in (d/step detached {:event :detach :fence [:menu/session7 74]})
                   [1 0 1 :reason])))))


(deftest a-detach-with-nothing-pending-fences-at-the-last-admitted-frame
  (let [idle (d/step (attached) {:event :detach :fence [:menu/session7 5]})
        unfenced (d/step (attached) {:event :detach})
        admitted (d/step (read-at (attached) 71) {:event :detach})]
    (is (= [:detached] (tags idle))
        "nothing pending, nothing to settle or fault")
    (is (= [:menu/session7 5] (get-in idle [1 0 1 :fence])))
    (is (nil? (get-in unfenced [1 0 1 :fence]))
        "with no last admitted frame there is no fence")
    (is (= [:settle :detached] (tags admitted)))
    (let [out (second (last (second admitted)))]
      (is (= [:menu/session7 71] (:fence out))
          "the last admitted frame is the default fence")
      (is (= [[:menu/session7 71]] (:settled out)))
      (is (= [] (:faulted out))))))


(deftest reattach-from-a-verified-checkpoint-or-adopt-a-new-complete-snapshot
  (let [read (read-at (attached) 74)
        derivation (last (:history read))
        bad (d/step read {:event :checkpoint :position [:menu/session7 74]
                          :derivation (assoc derivation :interpreter :hash/other)})
        checked (first (d/step read {:event :checkpoint :position [:menu/session7 74]
                                     :derivation derivation}))
        detached (first (d/step checked {:event :detach :fence [:menu/session7 74]}))
        back (d/step detached {:event :reattach :from :checkpoint})
        adopting (d/step detached {:event :reattach :adopt true})
        resumed (d/step (first back) {:event :snapshot :position [:menu/session7 75]
                                      :world snapshot})]
    (is (nil? (:checkpoint (first bad))) "a checkpoint of another interpreter is not verified")
    (is (= :checkpoint-mismatch (get-in bad [1 0 1 :reason])))
    (is (= [:menu/session7 74] (get-in checked [:checkpoint :position])))
    (is (= :open (:status (first back))))
    (is (= [:menu/session7 74] (:cursor (first back))))
    (is (= 2 (:generation (first back))))
    (is (= [[:reattached {:from :checkpoint :position [:menu/session7 74]}]]
           (second back)))
    (is (= [:publish] (tags resumed)) "a verified checkpoint resumes reading")
    (is (= :open (:status (first adopting))))
    (is (true? (:adopting? (first adopting))))
    (is (nil? (:cursor (first adopting))))
    (is (= [[:reattached {:from :adopt}]] (second adopting))))
  (let [bare (first (d/step (attached) {:event :detach :fence [:menu/session7 1]}))
        none (d/step bare {:event :reattach :from :checkpoint})
        opened (d/step (attached) {:event :reattach :from :checkpoint})]
    (is (= :checkpoint-required (get-in none [1 0 1 :reason]))
        "nothing to reattach from")
    (is (= :attachment-open (get-in opened [1 0 1 :reason])))))


(deftest an-attachments-history-is-bounded-and-its-events-are-its-own
  (let [fed (reduce read-at (attached) (range 1 25))
        unknown (d/step (attached) {:event :teleport})]
    (is (= d/history-limit (count (:history fed))))
    (is (= [:menu/session7 24] (get-in (last (:history fed)) [:input-position])))
    (is (= [:refused] (tags unknown)))
    (is (= :event-unknown (get-in unknown [1 0 1 :reason])))
    (is (= :teleport (get-in unknown [1 0 1 :event])))))


(deftest outstanding-publications-are-bounded
  (let [full (reduce (fn [a n] (read-at a n)) (attached) (range 1 (inc d/pending-limit)))
        blocked (d/step full {:event :snapshot :position [:menu/session7 999]
                              :world snapshot})
        confirmed (first (d/step full {:event :appended :position [:menu/session7 1]
                                       :disposition :confirmed}))
        resumed (d/step confirmed {:event :snapshot :position [:menu/session7 999]
                                   :world snapshot})]
    (is (= d/pending-limit (count (:pending full))))
    (is (= :backpressure (output-reason blocked)))
    (is (= full (first blocked)) "the exact pending outputs stay, cursor unmoved")
    (is (= [:publish] (tags resumed)))))


(deftest two-attachments-do-not-disturb-each-other
  (let [mine (attached)
        other-control (-> control
                          (change :instance :observer/large-text)
                          (change :output :stream/large))
        other (d/open other-control (opts))]
    (is (= :open (:status other)))
    (let [stepped (read-at mine 71)]
      (is (not= mine stepped))
      (is (= (dissoc mine :pending :history :last-admitted)
             (dissoc stepped :pending :history :last-admitted))
          "one snapshot moves only what the one attachment read")
      (is (= other (read-at other 71)) "the other attachment is a value: untouched")
      (is (nil? (:cursor other)))
      (is (= :cursor-required
             (output-reason (d/step other {:event :snapshot :position [:menu/session7 71]
                                           :world snapshot})))))))
