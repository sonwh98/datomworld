(ns dao.postgraphics.world-test
  "dao.postgraphics.world against v11 §2.1: canonical values and identity,
   clocks, scoped nodes, the Merkle DAG, local publication, single-owner
   assembly and the four-stage admission pipeline.

   Gate rows (dao.postgraphics.v11.md:520, :525-526): the same EDN answers
   the same canonical Jing vectors on every host (1 = 1.0, -0.0 = 0, 0.28,
   the safe-integer limit and rejection above it); digest hits verify
   canonical equality and fail closed; dirty-subtree revalidation reuses
   child digests to exactly the root of a full rebuild; a revision reference
   is never a content hash; no transient or writable handle escapes
   publication; cycles, singular shapes and §2.2 leaks are rejected."
  (:refer-clojure :exclude [ancestors])
  (:require [clojure.set :as set]
            [clojure.test :refer [are deftest is testing]]
            [dao.host.bytes :as bytes]
            [dao.jing :as jing]
            [dao.jing.cbor :as cbor]
            [dao.postgraphics.profile :as profile]
            [dao.postgraphics.profile-test :as ft]
            [dao.postgraphics.world :as w]
            #?@(:cljd [["dart:typed_data" :as typed]])))


(defn menu
  "The §3.1 UI root, authored (inline children)."
  []
  (ft/read-fixture "world/menu.edn"))


(defn hangar
  "The §3.2 scene root, authored."
  []
  (ft/read-fixture "world/hangar.edn"))


(def menu-context
  "The profile the menu root is pinned to."
  {:profile (ft/fixture-profile "menu")
   :profile-registry (ft/fixture-registry "base")})


(def hangar-closure
  "What evaluating the hangar needs beyond its own nodes: the shapes of the
   two physics revisions it pins."
  {[:field/dust 240] {:shape [240 4]}
   [:field/dust 239] {:shape [240 4]}})


(def hangar-context
  {:profile (ft/fixture-profile "stage")
   :profile-registry (ft/fixture-registry "base" "scene" "stage")
   :closure hangar-closure})


(def hangar-features
  "Every feature the hangar uses."
  #{:scene/skin :scene/morphs :material/coat :material/transmission :material/sheen
    :material/emissive :material/normal-map :material/occlusion-map :material/double-sided
    :light/shadows :scene/bulk-instances :scene/panels :camera/depth-of-field
    :camera/tonemapping :camera/exposure :scene/fog :scene/bloom :scene/ambient-occlusion
    :scene/grading :scene/image-based-lighting})


(defn hangar-sink
  []
  {:sink :display/stage
   :features hangar-features
   :capabilities #{:scene/multilayer-pbr}
   :resolved (conj (set (:definitions (hangar))) :hash/pbr)})


(defn menu-sink
  []
  {:sink :display/a
   :features #{:text/shaping :text/path-placement}
   :capabilities #{:vector/rich-styling :text/outlined}
   :combinations #{:backdrop :shadow}
   :resolved #{:font/ui}})


(defn reason-of
  "The refusal class thunk throws with, or nil when it answers."
  [thunk]
  (w/refusal-reason (ft/refusal-of thunk)))


(defn admission-for
  "The admission of world under context (and an optional sink)."
  ([world context]
   (w/admission world context))
  ([world context sink]
   (w/admission world (assoc context :sink sink))))


(defn menu-clocks
  []
  (:clocks (menu)))


(defn reasons
  "The distinct [reason node-path] pairs of a refusal, as a set."
  [result]
  (set (map (juxt :reason :node-path) (:diagnostics result))))


(defn some-reason
  "True when at least one diagnostic of result carries reason."
  [result reason]
  (boolean (some #(= reason (:reason %)) (:diagnostics result))))


;; -----------------------------------------------------------------------------
;; Canonical values and identity (v11:73)
;; -----------------------------------------------------------------------------


(deftest canonical-vectors-agree-with-the-fixture-on-every-host
  (doseq [{:keys [id digest alike bytes value]} (ft/read-fixture "world/canonical.edn")]
    (testing (str id)
      (is (= digest (w/digest value)) "the BLAKE3-256 digest")
      (is (= bytes (ft/bytes-hex (w/canonical-bytes value))) "the canonical Jing bytes")
      (is (= digest (w/digest (w/normalize value))) "normalization is idempotent")
      (doseq [other alike]
        (is (= digest (w/digest other)) (str "alike spelling " (pr-str other)))))))


(deftest one-is-one-point-zero-and-negative-zero-is-zero
  (is (= (w/digest 1) (w/digest 1.0)))
  (is (= (w/digest 0) (w/digest -0.0)))
  (is (= (w/digest 0) (w/digest (cbor/float64 -0.0))))
  (is (= "00" (ft/bytes-hex (w/canonical-bytes -0.0))))
  (is (= "01" (ft/bytes-hex (w/canonical-bytes 1.0))))
  (is (integer? (w/normalize 1.0)))
  (is (not (integer? (w/normalize 0.28))))
  (is (= (w/digest 0.28) (w/digest (cbor/float64 0.28))))
  #?(:clj (do
            (is (= (w/digest 1) (w/digest (float 1))))
            (is (= (w/digest 22/7) (w/digest 3.142857142857143)))
            (is (= (w/digest 2.50M) (w/digest 2.5)))
            (is (= (w/digest 4/2) (w/digest 2)))
            (is (= (w/digest 3M) (w/digest 3)))
            (is (= (w/digest 22/7) (w/digest (cbor/ratio 22 7)))))
     :default (is (= (w/digest (cbor/ratio 22 7)) (w/digest 3.142857142857143)))))


(deftest scaled-integral-decimals-have-the-digest-of-their-integer-value
  (doseq [[exponent mantissa value] [[-1 10 1] [-1 20 2] [-2 100 1]
                                     [-1 100 10] [-1 -20 -2] [-2 250 2.5]]]
    (is (= (w/digest (cbor/decimal exponent mantissa)) (w/digest value))))
  #?(:cljd nil
     :clj (doseq [[decimal value] [[1.0M 1] [2.0M 2] [1.00M 1] [10.0M 10] [-2.0M -2]]]
            (is (= (w/digest decimal) (w/digest value))))))


(deftest a-vector-normalizes-numbers-inside-collections-and-keys
  (is (= (w/digest {:a [1.0 2.0 -0.0]}) (w/digest {:a [1 2 0]})))
  (is (= (w/digest {1.0 :x}) (w/digest {1 :x})))
  (is (= (w/digest #{0.0 1.0}) (w/digest #{0 1})))
  (is (= (w/digest [:translate 36.0 24.0]) (w/digest [:translate 36 24]))))


(deftest normalization-refuses-magnitudes-beyond-the-safe-integer-limit
  (is (= :unsafe-integer (reason-of (fn [] (w/normalize 9007199254740992)))))
  (is (= :unsafe-integer (reason-of (fn [] (w/normalize -9007199254740992)))))
  (is (= :unsafe-integer (reason-of (fn [] (w/normalize 9007199254740992.0)))))
  (is (= :unsafe-integer (reason-of (fn [] (w/normalize 1e16)))))
  (is (= :unsafe-integer (reason-of (fn [] (w/normalize (cbor/float64 9007199254740992.0))))))
  (is (nil? (ft/refusal-of (fn [] (w/normalize [9007199254740991 -9007199254740991]))))))


(deftest normalization-refuses-nonfinite-values
  (is (= :nonfinite (reason-of (fn [] (w/normalize (/ 1.0 0.0))))))
  (is (= :nonfinite (reason-of (fn [] (w/normalize (/ 0.0 0.0))))))
  (is (= :nonfinite (reason-of (fn [] (w/normalize (cbor/float64 (/ 1.0 0.0)))))))
  #?(:clj (is (= :unsafe-integer (reason-of (fn [] (w/normalize 1E400M))))
              "an exact decimal beyond the safe magnitude is an unsafe integer, never a nonfinite one"))
  (is (= :nonfinite (reason-of (fn [] (w/normalize (/ -1.0 0.0)))))))


(deftest normalization-refuses-duplicate-normalized-keys
  (let [spelled (into {} [[1 :a] [(cbor/float64 1.0) :b]])]
    (is (= 2 (count spelled)) "two keys before normalization on every host")
    (let [e (ft/refusal-of (fn [] (w/normalize spelled)))]
      (is (= :duplicate-key (:dao.postgraphics/refusal (ex-data e))))
      (is (= [] (:path (ex-data e))))))
  (let [e (ft/refusal-of (fn [] (w/normalize {:card {:rect [0 (into {} [[1 :x] [(cbor/float64 1.0) :y]])]}})))]
    (is (= :duplicate-key (:dao.postgraphics/refusal (ex-data e))))
    (is (= [:card :rect 1] (:path (ex-data e)))))
  (is (= :duplicate-element
         (reason-of (fn [] (w/normalize (into #{} [0 (cbor/ratio 0 1)]))))))
  (is (= 1 (count (w/normalize (into {} [[(cbor/float64 1.0) :only]]))))))


(deftest normalization-refuses-values-that-cannot-be-content
  (is (= :unsupported-value (reason-of (fn [] (w/normalize 'sym)))))
  (is (= :unsupported-value (reason-of (fn [] (w/normalize identity)))))
  (is (= :unsupported-value (reason-of (fn [] (w/normalize {:node {:op/kind :ui/group :f identity}})))))
  (is (= :writable-value
         (reason-of (fn [] (w/normalize {:data (bytes/from-vector [1 2 3])}))))))


(deftest normalization-rebuilds-collections-and-refuses-tunnelled-metadata
  (is (vector? (w/normalize '(1 2 3))))
  (is (= [1 2] (w/normalize (list 1.0 2.0))))
  (is (= {:a [0 1]} (w/normalize (with-meta {:a [(- 0.0) 1.0]} {:line 3 :column 2}))))
  (let [e (ft/refusal-of (fn [] (w/normalize {:card (with-meta {:opacity 1} {:target/push {:id 3}})})))]
    (is (= :metadata (:dao.postgraphics/refusal (ex-data e))))
    (is (= [:card] (:path (ex-data e))))))


(deftest identity-is-canonical-bytes-and-blake3-only
  (let [address (w/address [:translate 36 24])]
    (is (w/content-address? address))
    (is (= :blake3 (jing/segment-algorithm address)))
    (is (= address (jing/segment-key (w/normalize [:translate 36.0 24.0]))))
    (is (= 71 (count (name address))) "blake3- plus 64 hex digits")
    (is (not (w/content-address? (jing/segment-key [:translate 36 24] {:algorithm :sha256})))
        "a SHA-256 address names content, but Layer 1 mints BLAKE3 only")
    (is (not (w/content-address? :root/menu)))
    (is (not (w/content-address? nil)))
    (is (= (w/address 1) (w/address 1.0)))
    (is (not= (w/address 0.28) (w/address 28)))))


;; -----------------------------------------------------------------------------
;; Clocks (v11:60-69)
;; -----------------------------------------------------------------------------


(deftest clocks-advance-by-elapsed-master-seconds-times-hz-times-rate
  (let [clocks (:clocks (menu))
        advanced (w/advance clocks 2012000)]
    (is (= 2012000 (:anchor-us advanced)))
    (is (= 96576 (:tick (:clock/audio advanced))) "10 ms at 48 kHz")
    (is (= 120720 (:tick (:clock/app advanced))) "10 ms at 60 kHz")
    (is (= 241 (:tick (:clock/physics advanced))) "10 ms at 120 Hz is 1.2 ticks")
    (is (= 181080 (:tick (:clock/media advanced))) "10 ms at 90 kHz, rate 1")
    (is (= 0.24 (:alpha (:clock/physics advanced))) "a reading's alpha is carried, not recomputed")
    (is (= clocks (menu-clocks)) "advance leaves its argument alone"))
  (testing "a rational rate scales the advance exactly"
    (let [base {:master :c :anchor-us 0 :c {:tick 0 :hz 90}}]
      (is (= 45 (:tick (:c (w/advance (assoc-in base [:c :rate] [1 2]) 1000000)))))
      (is (= 135 (:tick (:c (w/advance (assoc-in base [:c :rate] [3 2]) 1000000)))))
      (is (= 90 (:tick (:c (w/advance base 1000000))))))))


(deftest clock-arithmetic-is-exact-beyond-binary64
  (let [three-hours-us 10800000000
        clocks {:master :c :anchor-us 0 :c {:tick 0 :hz 90000 :rate [1001 1000]}}
        tick (:tick (:c (w/advance clocks three-hours-us)))]
    (is (= 972972000 tick) "(3 h x 90000 x 1001/1000) as an integer, where a double would already have rounded")
    (is (= 972972000 (:tick (:c (w/advance clocks (* 3 3600000000))))))
    (is (= 0 (:tick (:c (w/advance clocks 11)))) "11 us at 90 kHz is below one tick")))


(deftest clocks-re-anchor-on-seek-pause-and-rate-change
  (let [clocks (menu-clocks)
        sought (w/re-anchor clocks 2002000 {:clock/audio 0 :clock/physics 0})]
    (is (= 0 (:tick (:clock/audio sought))))
    (is (= 120120 (:tick (:clock/app sought))) "a reading left out keeps its tick")
    (is (= 2002000 (:anchor-us sought)))
    (is (= 120130 (:tick (:clock/app (w/advance sought 2002167))))
        "the anchor, not the old time, is the origin: 167 us at 60 kHz is 10 ticks"))
  (let [rated (w/set-rate (menu-clocks) :clock/media [2 1] 2012000)]
    (is (= [2 1] (:rate (:clock/media rated))))
    (is (= 10 (:generation (:clock/media rated))) "a rate change is a new generation")
    (is (= 181080 (:tick (:clock/media rated))) "advanced to now before the change")
    (is (= 182880 (:tick (:clock/media (w/advance rated 2022000))))
        "10 ms at double rate is 1800 more ticks")))


(deftest clocks-never-move-backwards-through-advance
  (is (= :clock-went-backwards
         (reason-of (fn [] (w/advance (menu-clocks) 2001999))))))


(deftest physics-alpha-blends-adjacent-samples-with-one-tick-of-display-lag
  (let [clocks {:master :c :anchor-us 0 :c {:tick 239 :hz 120}}
        {:keys [status previous next alpha]} (w/physics-samples clocks :c 12000 :field/x)]
    (is (= :ok status))
    (is (= [:field/x 239] previous) "the display lags one tick behind the clock")
    (is (= [:field/x 240] next))
    (is (<= 0 alpha 1))
    (is (> 0.45 alpha 0.43)))
  (is (= :warming (:status (w/physics-samples {:master :c :anchor-us 0 :c {:tick 0 :hz 120}}
                                              :c 5000 :field/x)))
      "inside the first lagging tick there is no earlier sample to blend")
  (is (= :warming (:status (w/physics-samples {:master :c :anchor-us 0 :c {:tick 0 :hz 120}}
                                              :c 8333 :field/x))))
  (let [{:keys [previous next alpha]} (w/physics-samples {:master :c :anchor-us 0 :c {:tick 240 :hz 120}}
                                                         :c 5000 :field/x)]
    (is (= [:field/x 239] previous))
    (is (= [:field/x 240] next))
    (is (= 0.6 alpha))))


(deftest clocks-are-validated
  (are [clocks reason] (some #{reason} (mapv :reason (w/validate-clocks clocks)))
    {:anchor-us 0} :master-unknown
    {:master :c :anchor-us -1 :c {:tick 0 :hz 1}} :tick-required
    {:master :c :anchor-us 0 :c {:tick -1 :hz 1}} :tick-required
    {:master :c :anchor-us 0 :c {:tick 0 :hz 0}} :hz-required
    {:master :c :anchor-us 0 :c {:tick 0 :hz 1 :alpha 1}} :alpha-required
    {:master :c :anchor-us 0 :c {:tick 0 :hz 1 :rate [1 0]}} :rate-required
    {:master :c :anchor-us 0 :c {:tick 0 :hz 1 :rate 2}} :rate-required
    {:master :c :anchor-us 0 :c {:tick 0 :hz 1 :generation -1}} :generation-required
    {:master :c :anchor-us 0 :c {:tick 0 :hz 1 :extra 1}} :clock-key-unknown
    {:master :c :anchor-us 0 :c []} :clock-required)
  (is (= [] (w/validate-clocks (menu-clocks)))))


;; -----------------------------------------------------------------------------
;; Scoped nodes, occurrences and cycles (v11:56, :71)
;; -----------------------------------------------------------------------------


(defn menu-scoped
  []
  (w/scoped (menu)))


(deftest scoped-places-inline-children-under-scoped-references
  (let [world (menu-scoped)]
    (is (= [:card] (:roots world)))
    (is (= #{:card :panel :label :action} (set (keys (:nodes world)))))
    (is (= [[:root/menu :panel] [:root/menu :label] [:root/menu :action]]
           (:children (get-in world [:nodes :card]))))
    (is (not (contains? (get-in world [:nodes :panel]) :children))
        "a leaf carries no empty children vector")
    (is (= (:frame world) (:frame (menu))))
    (is (w/scoped world) "scoping an already scoped world is harmless")
    (are [node reason] (= reason (reason-of (fn [] (w/scoped (assoc (menu) :roots [node])))))
      {:op/kind :ui/group} :node-id-required
      {:id :a :op/kind :ui/group :children [:b]} :child-ref-required
      {:id :a :op/kind :ui/group :children "b"} :children-not-vector
      {:id :a :op/kind :ui/group :children [{:id :a :op/kind :ui/group}]} :duplicate-node-id)))


(deftest occurrence-identity-is-root-instance-path-and-node-id
  (let [found (w/occurrences (menu-scoped))
        ids (mapv w/occurrence-id found)]
    (is (= [[:root/menu [] :card]
            [:root/menu [] :panel]
            [:root/menu [] :label]
            [:root/menu [] :action]]
           ids))
    (is (= [nil [:root/menu [] :card] [:root/menu [] :card] [:root/menu [] :card]]
           (mapv :parent found)))
    (is (= {:root :root/menu :path [] :node-id :card}
           (select-keys (first found) [:root :path :node-id])))
    (is (= [:root/menu [] :card] (w/occurrence-id (w/occurrence :root/menu [] :card))))
    (is (not= (w/occurrence-id (w/occurrence :root/menu [] :card))
              (w/occurrence-id (w/occurrence :root/hangar [] :card)))
        "the same node id under another root is another occurrence")))


(deftest instances-expand-their-prototypes-under-the-instance-path
  (let [closure {:asset/fox {:roots [:mesh]
                             :nodes {:mesh {:id :mesh :op/kind :scene/group
                                            :children [[:asset/fox :part]]}
                                     :part {:id :part :op/kind :scene/instance
                                            :prototype :asset/eye}}}
                 :asset/eye {:roots [:eye] :nodes {:eye {:id :eye :op/kind :scene/group}}}
                 :asset/mote {:roots [:mote] :nodes {:mote {:id :mote :op/kind :scene/group}}}}
        world (assoc-in (w/scoped (hangar)) [:nodes :swarm :count] 2)
        ids (mapv w/occurrence-id (w/occurrences world closure))]
    (is (= [:root/hangar [] :hangar] (nth ids 0)))
    (is (= [:root/hangar [[:pilot 0]] :mesh] (nth ids 2)))
    (is (= [:root/hangar [[:pilot 0]] :part] (nth ids 3)))
    (is (= [:root/hangar [[:pilot 0] [:part 0]] :eye] (nth ids 4)))
    (is (some #(= [:root/hangar [[:swarm 1]] :mote] %) ids))
    (is (= 2 (count (filter #(= :mote (:node-id %)) (w/occurrences world closure)))))
    (is (= 2 (w/instance-count world closure (get-in world [:nodes :swarm]))))
    (is (nil? (w/instance-count (w/scoped (hangar)) {} (get-in (w/scoped (hangar)) [:nodes :swarm])))
        "without :count, an inline field or a closure shape nothing states the count")
    (is (= 240 (w/instance-count (w/scoped (hangar)) hangar-closure
                                 (get-in (w/scoped (hangar)) [:nodes :swarm]))))))


(deftest occurrences-keep-the-instance-node-when-the-closure-lacks-its-prototype
  (let [found (w/occurrences (menu-scoped) {})]
    (is (= 4 (count found))))
  (let [world (w/scoped (hangar))
        found (w/occurrences world {})]
    (is (= 7 (count found)) "hangar, pilot, key, swarm, lens, air, console")
    (is (every? #(= [] (:path %)) found))))


(deftest a-prototype-the-closure-supplies-expands-but-one-it-lacks-does-not
  (let [world (w/scoped (hangar))
        with-fox (w/occurrences world {:asset/fox {:roots [:mesh]
                                                   :nodes {:mesh {:id :mesh :op/kind :scene/group}}}})]
    (is (= 8 (count with-fox)))
    (is (= [:root/hangar [[:pilot 0]] :mesh] (w/occurrence-id (nth with-fox 2))))))


;; -----------------------------------------------------------------------------
;; The Merkle DAG (v11:75-77)
;; -----------------------------------------------------------------------------


(def skeleton
  "The smallest well-formed World envelope, for trees built in tests."
  {:dao.postgraphics/world :root/tree
   :frame 0
   :dao.postgraphics/profile :profile/menu
   :clocks {:master :c :anchor-us 0 :c {:tick 0 :hz 60}}
   :space {:id :space/tree :units :dp :origin :top-left :extent [1 1]}
   :roots []
   :nodes {}
   :definitions []
   :source :src/tree})


(defn node-id-of
  [i]
  (keyword (str "n" i)))


(defn heap-tree
  "A complete binary tree of n nodes in heap order (node i has children
   2i+1 and 2i+2), as a scoped World."
  [n]
  (let [nodes (into {}
                    (for [i (range n)]
                      (let [children (filter #(< % n) [(inc (* 2 i)) (+ 2 (* 2 i))])]
                        [(node-id-of i)
                         (cond-> {:id (node-id-of i) :op/kind :ui/group}
                           (seq children)
                           (assoc :children (mapv (fn [c] [:root/tree (node-id-of c)])
                                                  children)))])))]
    (assoc skeleton :roots [(node-id-of 0)] :nodes nodes)))


(defn ancestors
  "Node i of a heap tree and every node above it, up to the root."
  [i]
  (loop [at i
         above #{i}]
    (if (zero? at)
      (conj above at)
      (recur (quot (dec at) 2) (conj above (quot (dec at) 2))))))


(defn full-address
  "The address of a full canonical rebuild of world over an empty state."
  [world]
  (:address (w/merkleize (w/merkle-open) world :all)))


(deftest merkleize-interns-every-node-bottom-up-on-a-full-rebuild
  (let [world (heap-tree 7)
        {:keys [address merkle rehashed reused hit]} (w/merkleize (w/merkle-open) world :all)
        again (w/merkleize (assoc (w/merkle-open) :store (:store merkle)) world :all)]
    (is (w/content-address? address))
    (is (false? hit))
    (is (= [:n3 :n4 :n1 :n5 :n6 :n2 :n0] (:nodes rehashed))
        "post-order: each node after the children it covers")
    (is (= 0 (:nodes reused)))
    (is (= 7 (count (:nodes merkle))))
    (is (every? w/content-address? (map :address (vals (:nodes merkle)))))
    (is (= 7 (count (set (map :address (vals (:nodes merkle))))))
        "distinct nodes have distinct addresses")
    (is (= address (:address again)))
    (is (true? (:hit again)) "the same root over the warm store is a digest hit")
    (is (not= address (get-in merkle [:nodes :n0 :address]))
        "the World's address covers its root record, not only the root node")))


(deftest a-node-address-covers-identity-kind-profile-local-facts-and-children
  (let [base (heap-tree 3)
        address-of (fn [world id]
                     (get-in (w/merkleize (w/merkle-open) world :all)
                             [:merkle :nodes id :address]))
        a (address-of base :n0)]
    (is (not= a (address-of (assoc-in base [:nodes :n0 :opacity] 0.5) :n0))
        "a local fact")
    (is (not= a (address-of (assoc-in base [:nodes :n1 :opacity] 0.5) :n0))
        "a child's address, through the parent")
    (is (not= a (address-of (assoc-in base [:nodes :n0 :op/kind] :ui/layer) :n0))
        "the kind")
    (is (not= a (address-of (assoc base :dao.postgraphics/profile :profile/other) :n0))
        "the resolved profile")
    (is (= (address-of base :n2) (address-of (assoc-in base [:nodes :n1 :opacity] 0.5) :n2))
        "a sibling is untouched")
    (is (= a (address-of (update base :frame inc) :n0))
        "the frame is part of the World's address, not of a node's")
    (is (= (address-of (assoc-in base [:nodes :n0 :opacity] 1.0) :n0)
           (address-of (assoc-in base [:nodes :n0 :opacity] 1) :n0))
        "1.0 and 1 are one local fact")))


(deftest a-digest-hit-with-unequal-bytes-fails-closed
  (let [x {:op/kind :ui/group :a 1}
        y {:op/kind :ui/group :a 2}
        first-intern (w/intern-value (w/intern-store) x)
        again (w/intern-value (:store first-intern) x)]
    (is (false? (:hit first-intern)))
    (is (true? (:hit again)))
    (is (= (:address first-intern) (:address again)))
    (is (not= (:address first-intern)
              (:address (w/intern-value (:store first-intern) y)))))
  (let [world (assoc skeleton :roots [:x]
                     :nodes {:x {:id :x :op/kind :ui/group :a 1}})
        x-address (get-in (w/merkleize (w/merkle-open) world :all) [:merkle :nodes :x :address])
        other-bytes (w/canonical-bytes {:op/kind :ui/group :a 2})
        forged (assoc-in (w/intern-store) [::w/entries x-address] {::w/bytes other-bytes})
        error (ft/refusal-of (fn []
                               (w/merkleize (assoc (w/merkle-open) :store forged)
                                            world :all)))]
    (is (= :digest-collision (:dao.postgraphics/refusal (ex-data error))))
    (is (= x-address (get (ex-data error) :address)))
    (is (nil? (ft/refusal-of (fn [] (w/merkleize (w/merkle-open) world :all))))
        "the same World over an honest store interns")))


(deftest given-a-change-set-only-dirty-subtrees-and-their-ancestors-are-rehashed
  (let [world (heap-tree 127)
        warm (w/merkleize (w/merkle-open) world :all)
        leaves [64 126 100]
        moved (reduce (fn [world' i]
                        (assoc-in world' [:nodes (node-id-of i) :transform] [:translate 1 i]))
                      world
                      leaves)
        {:keys [address rehashed reused undeclared]}
        (w/merkleize (:merkle warm) moved {:nodes (set (map node-id-of leaves))})
        expected (set (map node-id-of (apply set/union (map ancestors leaves))))]
    (is (= expected (set (:nodes rehashed)))
        "the three leaves and nothing above them but their ancestor paths")
    (is (= 18 (count expected)))
    (is (= (- 127 (count expected)) (:nodes reused)))
    (is (= [] (:nodes undeclared)))
    (is (= address (full-address moved)))
    (is (not= address (:address warm)))
    (is (true? (:hit (w/merkleize (:merkle warm) world {:nodes #{}})))
        "an empty change set over an unchanged World is a digest hit")))


(deftest an-undeclared-change-is-still-rehashed-never-hidden
  (let [world (heap-tree 15)
        warm (w/merkleize (w/merkle-open) world :all)
        moved (assoc-in world [:nodes (node-id-of 14) :transform] [:translate 2 2])
        declared-none (w/merkleize (:merkle warm) moved {:nodes #{}})
        derived (w/merkleize (:merkle warm) moved nil)
        expected (set (map node-id-of (ancestors 14)))]
    (is (= [(node-id-of 14)] (get-in declared-none [:undeclared :nodes])))
    (is (= expected (set (get-in declared-none [:rehashed :nodes]))))
    (is (= (full-address moved) (:address declared-none))
        "a change set can limit work, never hide it")
    (is (= [(node-id-of 14)] (get-in derived [:undeclared :nodes])))
    (is (= expected (set (get-in derived [:rehashed :nodes]))))
    (is (= (full-address moved) (:address derived)))
    (is (= [] (get-in (w/merkleize (:merkle warm) moved {:nodes #{(node-id-of 14)}})
                      [:undeclared :nodes])))
    "a declared change is not undeclared"))


(deftest reused-child-digests-yield-exactly-the-root-of-a-full-canonical-rebuild
  (loop [world (heap-tree 63)
         merkle (w/merkle-open)
         tick 0]
    (if (= tick 40)
      (is (= (:address merkle) (full-address world)) "the last increment")
      (let [leaf (node-id-of (+ 31 (mod (* 7 tick) 32)))
            moved (assoc-in world [:nodes leaf :transform] [:translate tick 1])
            result (w/merkleize merkle moved {:nodes #{leaf}})]
        (is (= (:address result) (full-address moved)) (str "tick " tick))
        (when (pos? tick)
          (is (<= (count (get-in result [:rehashed :nodes])) 12)
              (str "tick " tick ": the leaf and its at most five ancestors")))
        (recur moved (:merkle result) (inc tick))))))


(deftest wide-fields-chunk-into-a-bounded-branching-tree
  (let [rows (mapv (fn [r] [r 1 2 3]) (range 200))
        store (w/intern-store)
        whole (w/chunk-address store rows)
        moved (assoc rows 7 [7 9 9 9])]
    (is (= 4 (count (:leaves whole))) "ceil(200 / 64) leaves")
    (is (= 5 (:rehashed whole)) "four leaves and the node above them")
    (is (= (:address whole) (:address (w/chunk-address store rows))))
    (is (not= (:address whole) (:address (w/chunk-address store moved))))
    (let [incremental (w/chunk-address (:store whole) moved
                                       {:rows rows :leaves (:leaves whole)})]
      (is (= (:address (w/chunk-address store moved)) (:address incremental)))
      (is (= 2 (:rehashed incremental)) "one leaf and the node above")
      (is (= (subvec (:leaves whole) 1) (subvec (:leaves incremental) 1))
          "the untouched leaves keep their addresses")))
  (let [one (w/chunk-address (w/intern-store) [[1 2]])]
    (is (= 1 (count (:leaves one))))
    (is (= 1 (:rehashed one)))
    (is (= (:address one) (first (:leaves one)))
        "a field of one leaf is its own leaf")))


;; -----------------------------------------------------------------------------
;; Ephemeral local publication (v11:79)
;; -----------------------------------------------------------------------------


(deftest a-revision-reference-is-never-a-content-hash
  (let [world (menu-scoped)
        published (w/publish world :producer/game)
        reference (get published :dao.postgraphics/revision)]
    (is (= [:local/revision :producer/game 0 0] reference))
    (is (w/ephemeral? reference))
    (is (w/identity? reference))
    (is (not (w/content-address? reference)))
    (is (not (jing/segment-address? reference)))
    (is (= reference (w/published-identity published)))
    (is (nil? (w/published-identity world)))
    (is (= [:local/revision :producer/game 3 17]
           (:dao.postgraphics/revision (w/publish world :producer/game 3 17))))
    (is (not= (w/publish world :p 0 1) (w/publish world :p 1 1))
        "a generation is part of the reference")
    (is (= :unresolved-revision (reason-of (fn [] (w/require-address reference)))))
    (is (= world (dissoc published :dao.postgraphics/revision))
        "publishing adds a reference and touches nothing else")
    (is (= :revision-required (reason-of (fn [] (w/publish world :p -1 0)))))
    (is (= :revision-required (reason-of (fn [] (w/publish world :p 0 1.5)))))))


(deftest publishing-defers-the-digest-and-materialization-computes-it-on-demand
  (let [world (menu-scoped)
        published (w/publish world :producer/game 4 1200)
        materialized (w/materialize (w/intern-store) published)
        address (:address materialized)]
    (is (w/content-address? address))
    (is (= address (full-address world))
        "the lazy digest is the one an independent full recomputation yields")
    (is (= address (:address (w/materialize (:store materialized) world))))
    (is (= address (w/require-address address)))
    (is (some? (:store materialized)))
    (is (nil? (w/published-identity (dissoc published :dao.postgraphics/revision))))))


(deftest pins-are-bounded-and-released-on-settlement
  (let [reference (w/revision-ref :producer/game 1 9)
        other (w/revision-ref :producer/game 1 10)
        address (w/address [:a])
        ledger (w/pin-ledger 3)]
    (is (= 0 (w/pinned ledger)))
    (let [one (w/pin ledger reference :attempt-1)
          two (w/pin one reference :attempt-2)
          three (w/pin two other :digest-work)]
      (is (= 3 (w/pinned three)))
      (is (= #{:attempt-1 :attempt-2} (w/holders three reference)))
      (is (= :pins-exhausted (reason-of (fn [] (w/pin three address :lease)))))
      (is (= :pins-exhausted (reason-of (fn [] (w/pin three reference :attempt-3)))))
      (is (= 3 (w/pinned three)) "a refused pin adds nothing")
      (is (= 3 (w/pinned (w/pin three reference :attempt-2))) "the same holder is one pin")
      (let [settled (w/settle three reference)]
        (is (= 1 (w/pinned settled)))
        (is (= #{} (w/holders settled reference)))
        (is (some? (w/pin settled address :lease)))))
    (let [released (w/release (-> ledger
                                  (w/pin reference :a)
                                  (w/pin reference :b))
                              reference :a)]
      (is (= #{:b} (w/holders released reference)))
      (is (= 1 (w/pinned released)))
      (is (= 0 (w/pinned (w/release released reference :b))))
      (is (= {} (:pins (w/release released reference :b)))
          "the entry is gone once its last holder is gone"))
    (is (= 0 (w/pinned (w/pin-ledger 0))))
    (is (= :pins-exhausted (reason-of (fn [] (w/pin (w/pin-ledger 0) reference :a)))))
    (is (= :not-an-identity (reason-of (fn [] (w/pin ledger [:local/revision :p] :a)))))
    (is (= :not-an-identity (reason-of (fn [] (w/pin ledger :root/menu :a)))))
    (is (= :limit-required (reason-of (fn [] (w/pin-ledger -1))))
        "the bound is explicit and nonnegative")))


;; -----------------------------------------------------------------------------
;; Single-owner assembly (v11:81)
;; -----------------------------------------------------------------------------


(defn with-field
  "skeleton with one inline field of rows x 4 values, placed by one bulk
   instance node."
  [rows]
  (assoc skeleton
         :roots [:holder]
         :nodes {:holder {:id :holder
                          :op/kind :scene/instances
                          :prototype :asset/mote
                          :placements [:field/poses 1]}}
         :fields {[:field/poses 1] {:shape [rows 4]
                                    :precision :f32
                                    :rows (vec (repeat rows [0 0 0 0]))}}))


(defn seal-tick
  "One producer tick over base: open an assembly, apply f to the builder,
   seal, answer the seal result `{:world w :change-set c}`."
  [base producer revision f]
  (let [builder (w/open-assembly base {:producer producer :generation 1 :revision revision})]
    (f builder)
    (w/seal builder)))


(defn tick
  "The sealed World of one producer tick (`seal-tick`)."
  [base producer revision f]
  (:world (seal-tick base producer revision f)))


(defn- host-buffer
  "A writable host buffer on this host."
  []
  #?(:clj (float-array 2)
     :cljs (js/Float32Array. 2)
     :cljd (typed/Float32List. 2)))


(deftest seal-finalizes-transients-and-copies-scratch-into-immutable-storage
  (let [base (w/scoped (menu))
        builder (w/open-assembly base {:producer :gui :generation 7 :revision 3})
        spawned (w/spawn! builder
                          {:id :tooltip
                           :op/kind :ui/group
                           :children [{:id :tip-text
                                       :op/kind :text/paragraph
                                       :runs [{:text "hi" :font :font/ui :size 12}]
                                       :fill [0 0 0 1]}]}
                          :card)
        _ (w/despawn! builder :label)
        _ (w/place! builder :panel [:translate 1.0 2.0])
        sealed (w/seal builder)
        world (:world sealed)]
    (is (= :tooltip spawned))
    (is (= [[:root/menu :panel] [:root/menu :action] [:root/menu :tooltip]]
           (get-in world [:nodes :card :children])))
    (is (= [[:root/menu :tip-text]] (get-in world [:nodes :tooltip :children])))
    (is (not (contains? (:nodes world) :label)))
    (is (= [:translate 1.0 2.0] (get-in world [:nodes :panel :transform])))
    (is (identical? (get-in base [:nodes :action]) (get-in world [:nodes :action]))
        "an untouched node is the very same value")
    (is (= 72 (:frame world)) "one past the base frame")
    (is (= [:local/revision :gui 7 3] (get world :dao.postgraphics/revision)))
    (is (= #{:tooltip :tip-text :label :panel :card} (get-in sealed [:change-set :nodes])))
    (is (w/publication-safe? world))
    (is (= [] (w/structural-diagnostics world)) "the sealed World is structurally sound")
    (is (= :assembly-sealed (reason-of (fn [] (w/seal builder)))))
    (is (= :assembly-sealed
           (reason-of (fn [] (w/place! builder :panel [:translate 0 0])))))
    (is (= :assembly-sealed
           (reason-of (fn [] (w/spawn! builder {:id :again :op/kind :ui/group})))))
    (is (= :assembly-sealed (reason-of (fn [] (w/despawn! builder :panel)))))
    (is (= :assembly-sealed
           (reason-of (fn [] (w/write-row! builder [:field/none 1] 0 [1])))))
    "the builder is closed for good"))


(deftest roots-are-added-and-removed-and-unknown-targets-are-refused
  (let [world (tick (heap-tree 7) :tree 1
                    (fn [builder]
                      (doto builder
                        (w/despawn! :n1)
                        (w/spawn! {:id :fresh :op/kind :ui/group} :n2)
                        (w/spawn! {:id :lonely :op/kind :ui/group}))))]
    (is (= [:n0 :lonely] (:roots world)))
    (is (= #{:n0 :n2 :n5 :n6 :fresh :lonely} (set (keys (:nodes world)))))
    (is (= [[:root/tree :n2]] (get-in world [:nodes :n0 :children])))
    (is (= [[:root/tree :n5] [:root/tree :n6] [:root/tree :fresh]]
           (get-in world [:nodes :n2 :children]))))
  (are [reason f] (= reason (reason-of f))
    :duplicate-node-id
    (fn [] (tick (heap-tree 3) :tree 1 #(w/spawn! % {:id :n1 :op/kind :ui/group})))

    :node-unresolved
    (fn [] (tick (heap-tree 3) :tree 1 #(w/spawn! % {:id :new :op/kind :ui/group} :ghost)))

    :node-unresolved (fn [] (tick (heap-tree 3) :tree 1 #(w/despawn! % :ghost)))
    :node-unresolved (fn [] (tick (heap-tree 3) :tree 1 #(w/edit! % :ghost assoc :opacity 1)))
    :world-required (fn [] (w/open-assembly {:frame 0} {}))))


(deftest no-writable-handle-crosses-the-publication-boundary
  (is (not (w/publication-safe? (w/open-assembly (w/scoped (menu)) {:producer :gui})))
      "the builder holds transients and volatiles, and is never published")
  (are [value] (= :writable-alias
                  (reason-of (fn []
                               (tick (w/scoped (menu)) :gui 1
                                     #(w/spawn! % {:id :bad :op/kind :ui/group :value value})))))
    (volatile! 1)
    (atom 1)
    identity
    (host-buffer))
  (are [value] (not (w/publication-safe? {:a value}))
    (volatile! 1)
    (atom 1)
    identity
    (host-buffer)
    {:b [(volatile! 1)]})
  (is (w/publication-safe? (w/scoped (menu))))
  (is (w/publication-safe? (w/publish (w/scoped (menu)) :gui)))
  (is (w/publication-safe? (w/scoped (hangar))))
  (is (= [:a :b 0] (:path (w/writable-in {:a {:b [(volatile! 1)]}})))))


(deftest field-rows-are-written-to-owner-local-scratch-and-copied-at-seal
  (let [base (with-field 4)
        sealed (seal-tick base :game 1 #(w/write-row! % [:field/poses 1] 1 [1.5 2.25 3 0]))
        idle (seal-tick base :game 2 identity)]
    (is (= [[0 0 0 0] [1.5 2.25 3 0] [0 0 0 0] [0 0 0 0]]
           (w/normalize (get-in sealed [:world :fields [:field/poses 1] :rows]))))
    (is (= {[:field/poses 1] #{1}} (get-in sealed [:change-set :rows])))
    (is (= #{[:field/poses 1]} (get-in sealed [:change-set :fields])))
    (is (= #{} (get-in sealed [:change-set :nodes])))
    (is (= {} (get-in idle [:change-set :rows])) "a tick that writes nothing changes no rows")
    (is (= #{} (get-in idle [:change-set :nodes])))
    (is (= #{} (get-in idle [:change-set :fields])))
    (are [reason f] (= reason (reason-of f))
      :row-out-of-range
      (fn [] (tick base :game 1 #(w/write-row! % [:field/poses 1] 4 [1 2 3 4])))

      :row-out-of-range
      (fn [] (tick base :game 1 #(w/write-row! % [:field/poses 1] -1 [1 2 3 4])))

      :row-values-required
      (fn [] (tick base :game 1 #(w/write-row! % [:field/poses 1] 0 [1 2 3])))

      :row-values-required
      (fn [] (tick base :game 1 #(w/write-row! % [:field/poses 1] 0 [1 2 3 (/ 0.0 0.0)])))

      :field-unresolved
      (fn [] (tick base :game 1 #(w/write-row! % [:field/none 1] 0 [1 2 3 4]))))))


(deftest scratch-rounds-to-binary32-and-the-sealed-rows-are-plain-numbers
  (let [world (tick (with-field 1) :game 1
                    #(w/write-row! % [:field/poses 1] 0 [0.28 16777217 1 2]))]
    (is (= [0.2800000011920929 16777216 1 2]
           (w/normalize (get-in world [:fields [:field/poses 1] :rows 0])))
        "binary32 keeps 24 significant bits")))


(deftest a-field-added-this-tick-is-wholly-copied-from-zeroed-scratch
  (let [world (-> (w/scoped (menu))
                  (w/open-assembly {:producer :gui
                                    :fields {[:field/new 1] {:shape [2 2]}}})
                  (w/write-row! [:field/new 1] 1 [4 5])
                  w/seal
                  :world)]
    (is (= {:shape [2 2] :precision :f32 :rows [[0 0] [4 5]]}
           (w/normalize (get-in world [:fields [:field/new 1]]))))))


(deftest retained-snapshots-stay-stable-across-scratch-reuse
  (let [base (with-field 8)
        first-world (tick base :game 1 #(w/write-row! % [:field/poses 1] 0 [1 2 3 4]))
        first-address (full-address first-world)
        second-world (tick first-world :game 2 #(w/write-row! % [:field/poses 1] 0 [9 9 9 9]))]
    (is (= [1 2 3 4] (w/normalize (get-in first-world [:fields [:field/poses 1] :rows 0]))))
    (is (= [9 9 9 9] (w/normalize (get-in second-world [:fields [:field/poses 1] :rows 0]))))
    (is (= first-address (full-address first-world))
        "the retained snapshot's digest does not drift")
    (is (identical? (get-in first-world [:fields [:field/poses 1] :rows 1])
                    (get-in second-world [:fields [:field/poses 1] :rows 1]))
        "untouched rows are shared, not copied")
    (is (= 1 (:frame first-world)))
    (is (= 2 (:frame second-world)))))


(deftest motion-alone-changes-a-bounded-number-of-merkle-entries
  (let [leaves (mapv node-id-of [5003 5800 9999])
        bound (+ 3 (* 3 13))
        counts (loop [world (heap-tree 10000)
                      merkle (w/merkle-open)
                      frame 0
                      counts []]
                 (if (= frame 120)
                   counts
                   (let [sealed (seal-tick world
                                           :tree
                                           frame
                                           (fn [builder]
                                             (doseq [leaf leaves]
                                               (w/place! builder leaf [:translate frame 1]))))
                         result (w/merkleize merkle (:world sealed) (:change-set sealed))]
                     (recur (:world sealed)
                            (:merkle result)
                            (inc frame)
                            (conj counts
                                  {:frame frame
                                   :rehashed (count (get-in result [:rehashed :nodes]))
                                   :reused (:nodes (:reused result))
                                   :fields (get-in sealed [:change-set :fields])
                                   :agrees (= (:address result)
                                              (full-address (:world sealed)))})))))
        first (first counts)
        later (rest counts)
        largest (reduce max 0 (map :rehashed later))]
    (is (= 10000 (:rehashed first)) "the first frame is the full rebuild")
    (is (= 120 (count counts)))
    (is (every? #(<= (:rehashed %) bound) later)
        (str "later frames rehash at most the three leaves and their ancestor paths; the largest was "
             largest))
    (is (every? #(= (- 10000 (:rehashed %)) (:reused %)) later)
        "everything else keeps its verified address")
    (is (every? #(= #{} (:fields %)) counts) "motion touches no field")
    (is (every? :agrees counts)
        "every frame's incremental address equals its full rebuild")))


(deftest a-field-change-rehashes-only-its-own-leaves
  (let [rows 2000
        base (assoc-in (with-field rows)
                       [:fields [:field/rest 1]]
                       {:shape [rows 4] :precision :f32 :rows (vec (repeat rows [0 0 0 0]))})
        warm (w/merkleize (w/merkle-open) base :all)
        sealed (seal-tick base
                          :game
                          1
                          (fn [builder]
                            (dotimes [row rows]
                              (w/write-row! builder [:field/poses 1] row [row 1 1 1]))))
        result (w/merkleize (:merkle warm) (:world sealed) (:change-set sealed))]
    (is (= 33 (get-in result [:rehashed :leaves]))
        "the 32 leaves of the changed field and the node above them")
    (is (= 32 (:leaves (:reused result))) "the untouched field keeps every leaf")
    (is (= 0 (count (:nodes (:rehashed result)))) "no node changed")
    (is (= 1 (:nodes (:reused result))) "the one node is reused")
    (is (= [[:field/poses 1]] (get-in result [:rehashed :fields])))
    (is (= (:address result) (full-address (:world sealed))))
    (is (not= (:address result) (:address warm)))))


;; -----------------------------------------------------------------------------
;; Admission (v11:83-88)
;; -----------------------------------------------------------------------------


(deftest the-menu-fixture-is-admitted-under-its-profile
  (let [result (admission-for (menu) menu-context (menu-sink))
        world (:world result)
        projection (:projection result)]
    (is (= :admitted (:status result)))
    (is (= [:structural :semantic :sink-coverage] (:stages result)))
    (is (= :covered (:sink-coverage result)))
    (is (= [:card] (:roots world)) "authored inline roots were scoped")
    (is (= [[:root/menu :panel] [:root/menu :label] [:root/menu :action]]
           (get-in world [:nodes :card :children])))
    (is (= 71 (:frame world)))
    (is (= 96096 (get-in world [:clocks :clock/audio :tick])))
    (is (= #{:vector/rich-styling :text/outlined} (:descriptors projection)))
    (is (= #{:text/shaping :text/path-placement} (set (keys (:features projection)))))
    (is (every? #(= [:label] %) (vals (:features projection))))
    (is (= #{:font/ui} (:references projection)))
    (is (= #{:backdrop :shadow} (:combinations projection)))
    (is (= #{:painter} (:ordering projection)))
    (is (= #{:ui/group :vector/shape :text/paragraph :meta/region} (:kinds projection)))
    (is (= #{:ui :vector :text :meta} (:domains projection)))
    (is (= {:nodes 4 :children 3 :depth 1} (:limits projection)))
    (is (= :linear-srgb (:color-space projection)))
    (is (= [] (:opaque projection)))
    (is (= :not-requested (:sink-coverage (admission-for (menu) menu-context))))))


(deftest the-hangar-fixture-is-admitted-under-its-profile-and-not-under-the-bare-scene
  (let [result (admission-for (hangar) hangar-context (hangar-sink))
        projection (:projection result)]
    (is (= :admitted (:status result)))
    (is (= :covered (:sink-coverage result)))
    (is (= #{:scene/multilayer-pbr} (:descriptors projection)))
    (is (= hangar-features (set (keys (:features projection)))))
    (is (= (conj (set (:definitions (hangar))) :hash/pbr) (:references projection))
        "every definition the scene names, and its material model's address")
    (is (= {:nodes 7 :children 6 :depth 1} (:limits projection)))
    (is (= #{} (:combinations projection)))
    (is (= #{:scene :light} (:domains projection))))
  (let [bare (assoc hangar-context
                    :profile (ft/fixture-profile "scene")
                    :profile-registry (ft/fixture-registry "base" "scene"))
        result (admission-for (hangar) bare (hangar-sink))]
    (is (= :refused (:status result)))
    (is (= :semantic (:stage result)))
    (is (some-reason result :feature-undeclared)
        "the §2.1.1 scene profile declares skin and coat only")
    (is (not (some-reason result :definition-undeclared)))))


(deftest admission-normalizes-the-world-and-scopes-authored-roots
  (let [spelled (-> (menu)
                    (assoc-in [:roots 0 :transform] [:translate 36.0 24])
                    (assoc-in [:roots 0 :children 0 :opacity] 1.0))
        world (:world (admission-for spelled menu-context (menu-sink)))]
    (is (= [:translate 36 24] (get-in world [:nodes :card :transform])))
    (is (= 1 (get-in world [:nodes :panel :opacity])))
    (is (= "Lưu hồ sơ" (get-in world [:nodes :action :op/meta :a11y/label]))))
  (let [sealed (tick (w/scoped (menu)) :gui 1 #(w/place! % :panel [:translate 1.0 2.0]))
        result (admission-for sealed menu-context (menu-sink))]
    (is (= :admitted (:status result)))
    (is (= [:local/revision :gui 1 1]
           (get-in result [:world :dao.postgraphics/revision]))
        "a published World travels under its revision reference through admission")))


(deftest a-complexity-budget-refuses-what-exceeds-it
  (are [limit] (some-reason (admission-for (menu) (assoc menu-context :limits limit))
                            :complexity-budget)
    {:nodes 3}
    {:children 2}
    {:depth 0})
  (is (= :admitted (:status (admission-for (menu)
                                           (assoc menu-context :limits
                                                  {:nodes 4 :children 3 :depth 1}))))))


(deftest stage-1-refuses-realized-geometry-and-atlas-fields
  (doseq [[field value excluded] [[:m :local :local] [:atlas/width 1024 :atlas/width]]]
    (let [result (admission-for (assoc-in (menu-scoped) [:nodes :card field] value)
                                menu-context)]
      (is (= :structural (:stage result)))
      (is (= :negative-contract (get-in result [:diagnostic :requirement])))
      (is (= excluded (get-in result [:diagnostic :evidence :key]))))))


(deftest stage-1-refuses-structural-defects
  (are [reason mutate] (some-reason (admission-for (mutate (menu-scoped)) menu-context) reason)
    :field-required (fn [w] (dissoc w :space))
    :unknown-field (fn [w] (assoc w :extra 1))
    :frame-required (fn [w] (assoc w :frame -1))
    :frame-required (fn [w] (assoc w :frame 1.5))
    :map-required (fn [w] (assoc w :clocks []))
    :master-unknown (fn [w] (assoc-in w [:clocks :master] :clock/none))
    :hz-required (fn [w] (assoc-in w [:clocks :clock/app :hz] 0))
    :alpha-required (fn [w] (assoc-in w [:clocks :clock/physics :alpha] 1))
    :rate-required (fn [w] (assoc-in w [:clocks :clock/media :rate] [1 0]))
    :space-key-unknown (fn [w] (assoc-in w [:space :extra] 1))
    :origin-required (fn [w] (assoc-in w [:space :origin] :middle))
    :extent-required (fn [w] (assoc-in w [:space :extent] [0 600]))
    :definition-duplicate (fn [w] (update w :definitions conj :font/ui))
    :address-required (fn [w] (update w :definitions conj :ui))
    :kind-required (fn [w] (assoc-in w [:nodes :panel :op/kind] :shape))
    :node-id-required (fn [w] (assoc-in w [:nodes :label :id] :other))
    :child-ref-required (fn [w] (assoc-in w [:nodes :card :children 0] :panel))
    :child-root-mismatch (fn [w] (assoc-in w [:nodes :card :children 0] [:root/other :panel]))
    :child-unresolved (fn [w] (assoc-in w [:nodes :card :children 2] [:root/menu :ghost]))
    :node-unreachable (fn [w] (assoc-in w [:nodes :ghost] {:id :ghost :op/kind :ui/group}))
    :multiple-parents (fn [w]
                        (update-in w [:nodes :panel :children] conj
                                   [:root/menu :action]))
    :root-is-child (fn [w] (update-in w [:nodes :panel] assoc :children [[:root/menu :card]]))
    :composition-cycle
    (fn [w]
      (-> w
          (update-in [:nodes :panel] assoc :children [[:root/menu :card]])
          (assoc-in [:nodes :card :children] [[:root/menu :panel]])
          (assoc :roots [:panel])))

    :root-unresolved (fn [w] (assoc w :roots [:ghost]))
    :revision-unpinned (fn [w] (assoc-in w [:nodes :card :inputs] {:a [:field/x 3]}))
    :revision-ref-required (fn [w] (assoc-in w [:fields :bad] {:address (w/address [:x])}))
    :shape-required (fn [w]
                      (assoc-in w [:fields [:field/x 1]]
                                {:shape [0 2] :precision :f32 :rows []}))
    :rows-required (fn [w]
                     (assoc-in w [:fields [:field/x 1]]
                               {:shape [2 2] :precision :f32 :rows [[0 0]]}))
    :field-address-invalid (fn [w] (assoc-in w [:fields [:field/x 1]] {:address :hash/x}))
    :revision-required (fn [w] (assoc w :dao.postgraphics/revision [:local/revision :p]))
    :map-required (fn [w] (assoc w :dao.postgraphics/derivation []))
    :unsafe-integer
    (fn [w] (update-in w [:nodes :panel :shape 1 2] (constantly 9007199254740992)))
    :nonfinite (fn [w] (assoc-in w [:nodes :panel :opacity] (/ 1.0 0.0)))
    :duplicate-key
    (fn [w]
      (assoc-in w [:nodes :panel :op/meta]
                (into {} [[1 :a] [(cbor/float64 1.0) :b]])))
    :metadata
    (fn [w] (assoc-in w [:nodes :panel :data] (with-meta {:a 1} {:target/push {:id 1}})))
    :writable-value (fn [w] (assoc-in w [:nodes :panel :data] (bytes/from-vector [1 2])))
    :unsupported-value (fn [w] (assoc-in w [:nodes :panel :data] identity))))


(deftest a-structural-refusal-names-the-offending-value-and-its-node-path
  (let [unsafe (admission-for (update-in (menu-scoped) [:nodes :panel :shape 1 2]
                                         (constantly 9007199254740992))
                              menu-context)
        diagnostic (:diagnostic unsafe)]
    (is (= :structural (:stage unsafe)))
    (is (= :unsafe-integer (:reason diagnostic)))
    (is (= [[:root/menu :card] [:root/menu :panel] :shape 1 2] (:node-path diagnostic)))
    (is (= 9007199254740992 (get-in diagnostic [:evidence :value])))
    (is (= :root/menu (:source diagnostic)))
    (is (nil? (:world unsafe))))
  (let [refused (admission-for (assoc-in (menu-scoped) [:nodes :card :children 2]
                                         [:root/menu :ghost])
                               menu-context)
        diagnostic (:diagnostic refused)]
    (is (= :child-unresolved (:reason diagnostic)))
    (is (= [[:root/menu :card] :children 2 1] (:node-path diagnostic)))
    (is (= :ghost (get-in diagnostic [:evidence :value])))
    (is (= :children (:requirement diagnostic))))
  (is (= [] (w/structural-diagnostics (menu-scoped))))
  (is (= [] (w/structural-diagnostics (w/scoped (hangar))))))


;; -----------------------------------------------------------------------------
;; Stage 2: the profile contract
;; -----------------------------------------------------------------------------


(deftest stage-2-refuses-malformed-meaning-independently-of-any-device
  (are [reason mutate] (some-reason (admission-for (mutate (menu-scoped)) menu-context) reason)
    :shape-invalid (fn [w] (assoc-in w [:nodes :panel :shape] [:rounded-rect [0 0 0 96] 16]))
    :shape-invalid (fn [w] (assoc-in w [:nodes :panel :shape] [:circle [0 0 0]]))
    :shape-invalid (fn [w] (assoc-in w [:nodes :panel :shape] [:path []]))
    :shape-invalid (fn [w] (assoc-in w [:nodes :panel :shape] [:rect [0 0 10 10] :extra]))
    :node-key-unknown (fn [w] (assoc-in w [:nodes :panel :bogus] 1))
    :node-key-unknown (fn [w] (assoc-in w [:nodes :panel :runs] []))
    :transform-invalid (fn [w] (assoc-in w [:nodes :card :transform] [:translate 36]))
    :transform-invalid (fn [w] (assoc-in w [:nodes :card :transform] [:skew 1 2]))
    :paint-invalid (fn [w]
                     (assoc-in w [:nodes :panel :fill :stops]
                               [[1 [0 0 0 1]] [0 [1 1 1 1]]]))
    :paint-invalid (fn [w] (assoc-in w [:nodes :label :fill] [1 1 1 2]))
    :paint-invalid (fn [w] (assoc-in w [:nodes :label :fill] [:encoded [1 1 1 1]]))
    :runs-invalid (fn [w] (update-in w [:nodes :label :runs 0] assoc :size 0))
    :runs-invalid (fn [w] (update-in w [:nodes :label :runs 0] assoc :font :ui))
    :runs-invalid (fn [w] (update-in w [:nodes :label :runs 0] dissoc :text))
    :field-required (fn [w] (update-in w [:nodes :label] dissoc :runs))
    :field-required (fn [w] (update-in w [:nodes :label] dissoc :fill))
    :opacity-required (fn [w] (assoc-in w [:nodes :card :opacity] 2))
    :opacity-required (fn [w] (assoc-in w [:nodes :card :opacity] :half))
    :path-invalid (fn [w] (assoc-in w [:nodes :label :path :segments] [[:move 1]]))
    :outline-invalid (fn [w] (assoc-in w [:nodes :label :outline :width] -1))
    :shadow-invalid (fn [w] (assoc-in w [:nodes :panel :shadow :blur] -1))
    :backdrop-invalid (fn [w] (assoc-in w [:nodes :panel :backdrop :blur] -8))
    :align-invalid (fn [w] (assoc-in w [:nodes :label :align] :middle))
    :boolean-required (fn [w] (assoc-in w [:nodes :label :wrap?] 1))
    :clip-invalid (fn [w] (assoc-in w [:nodes :card :clip] [:circle [0 0 1]]))
    :stroke-invalid (fn [w]
                      (assoc-in w [:nodes :panel :stroke]
                                {:color [0 0 0 1] :dash [0 0]}))
    :input-ref-required (fn [w] (assoc-in w [:nodes :card :inputs] {:a 3}))
    :input-unresolved (fn [w] (assoc-in w [:nodes :card :inputs] {:a [:node :ghost :out]}))
    :feature-undeclared (fn [w] (assoc-in w [:nodes :card :mask] [:rect [0 0 1 1]]))
    :definition-undeclared (fn [w] (update w :definitions (fn [d] (vec (remove #{:font/ui} d)))))
    :definition-undeclared (fn [w] (assoc w :definitions []))))


(deftest stage-2-checks-the-scene-kinds
  (let [scoped (w/scoped (hangar))]
    (are [reason mutate] (some-reason (admission-for (mutate scoped) hangar-context) reason)
      :far-before-near (fn [w] (assoc-in w [:nodes :lens :near] 600))
      :pose-invalid (fn [w]
                      (assoc-in w [:nodes :key :pose]
                                {:position [0 0 0] :orientation [0 0 0 2]}))
      :fov-invalid (fn [w] (assoc-in w [:nodes :lens :vertical-fov-deg] 180))
      :cone-deg-invalid (fn [w] (assoc-in w [:nodes :key :cone-deg] [32 18]))
      :lumens-required (fn [w] (assoc-in w [:nodes :key :lumens] 0))
      :field-required (fn [w] (update-in w [:nodes :console] dissoc :pose))
      :panel-shape-invalid (fn [w] (assoc-in w [:nodes :console :shape] :sphere))
      :anchor-required (fn [w] (assoc-in w [:nodes :console :anchor] "stage"))
      :material-invalid (fn [w] (assoc-in w [:nodes :pilot :material :alpha-mode] :cutout))
      :material-invalid (fn [w] (update-in w [:nodes :pilot :material] dissoc :model))
      :skin-invalid (fn [w] (assoc-in w [:nodes :pilot :skin :joints] []))
      :attributes-invalid (fn [w]
                            (assoc-in w [:nodes :pilot :attributes :sim/heat]
                                      :temperature))
      :field-required (fn [w] (update-in w [:nodes :swarm] dissoc :placements))))
  (let [result (admission-for (w/scoped (hangar)) (assoc hangar-context :closure {}))]
    (is (some-reason result :count-required)
        "nothing states how many placements the pinned revision holds"))
  (let [result (admission-for (w/scoped (hangar))
                              (assoc-in hangar-context
                                        [:closure :rig/fox]
                                        {:joints {:hip {:parent nil} :knee {:parent :hip}}}))
        joint (first (filter #(= :joint-unresolved (:reason %)) (:diagnostics result)))]
    (is (some? joint) "the rig names no foot")
    (is (= :foot (get-in joint [:evidence :value])))
    (is (= [[:root/hangar :hangar] [:root/hangar :pilot] :skin :joints]
           (:node-path joint)))
    (is (not (some-reason result :skin-cycle)))))


(deftest a-descriptor-or-feature-the-profile-does-not-declare-is-refused
  (let [base {:profile (ft/fixture-profile "base")
              :profile-registry (ft/fixture-registry "base")}
        result (admission-for (menu) base)
        named (fn [reason]
                (into #{} (map (comp :value :evidence))
                      (filter #(= reason (:reason %)) (:diagnostics result))))]
    (is (= :refused (:status result)))
    (is (= :semantic (:stage result)))
    (is (= #{:vector/rich-styling :text/outlined} (named :capability-undeclared)))
    (is (= #{:text/shaping :text/path-placement} (named :feature-undeclared)))))


;; -----------------------------------------------------------------------------
;; The profile of an admission
;; -----------------------------------------------------------------------------


(deftest admission-needs-a-resolved-profile
  (let [none (admission-for (menu) {})]
    (is (= :refused (:status none)))
    (is (some-reason none :profile-required)))
  (let [unresolved (admission-for (menu)
                                  {:profile (ft/fixture-profile "menu")
                                   :profile-registry {}})
        diagnostic (:diagnostic unresolved)]
    (is (some-reason unresolved :profile-unresolved))
    (is (= :semantic (:stage unresolved)))
    (is (some #(and (= :requirement-unresolved (:reason %))
                    (= :hash/base (get-in % [:evidence :address])))
              (get-in diagnostic [:evidence :diagnostics]))
        "the profile's own diagnostics ride along as evidence"))
  (let [view (:view (profile/resolve-profile (ft/fixture-profile "menu")
                                             (ft/fixture-registry "base")))
        refused (admission-for (assoc (menu) :frame -1)
                               (assoc menu-context :source :interpreter/x))]
    (is (= :admitted (:status (admission-for (menu) {:profile-view view}))))
    (is (= :root/menu (:source (:diagnostic refused)))
        "a structural diagnostic's source is the World it diagnoses")))


;; -----------------------------------------------------------------------------
;; Stage 3: sink coverage
;; -----------------------------------------------------------------------------


(deftest stage-3-proves-sink-coverage-of-the-whole-requested-projection
  (let [covered (admission-for (menu) menu-context (menu-sink))]
    (is (= :admitted (:status covered)))
    (is (= :covered (:sink-coverage covered))))
  (are [reason mutate] (some-reason (admission-for (menu) menu-context
                                                   (mutate (menu-sink)))
                                    reason)
    :descriptor-unsupported (fn [s] (update s :capabilities disj :text/outlined))
    :combination-unsupported (fn [s] (assoc s :combinations #{}))
    :ordering-unsupported (fn [s] (assoc s :ordering #{}))
    :missing-required-support (fn [s] (dissoc s :features))
    :definition-unresolved (fn [s] (dissoc s :resolved))
    :output-space-unsupported (fn [s] (assoc s :output-spaces #{:srgb})))
  (let [refused (admission-for (menu) menu-context (dissoc (menu-sink) :capabilities))
        diagnostic (:diagnostic refused)]
    (is (= :refused (:status refused)))
    (is (= :sink-coverage (:stage refused)))
    (is (= :display/a (:source diagnostic)))
    (is (= :descriptor-unsupported (:reason diagnostic)))
    (is (= {:descriptors [:text/outlined :vector/rich-styling]} (:evidence diagnostic)))
    (is (= :preserve-last-presented-geometry (:effect refused)))
    (is (nil? (:world refused)))))


(deftest a-coverage-refusal-preserves-the-last-presented-geometry
  (let [last-presented {:frame 70 :nodes #{:card :panel :label :action}}
        refused (admission-for (menu) menu-context (dissoc (menu-sink) :capabilities))]
    (is (= :refused (:status refused)))
    (is (nil? (:world refused)) "nothing of the refused frame is admitted to present")
    (is (= :preserve-last-presented-geometry (:effect refused)))
    (is (= last-presented {:frame 70 :nodes #{:card :panel :label :action}})
        "admission is a pure function: it cannot touch what the driver holds")))


(deftest an-observer-declares-exactly-what-it-observes
  (let [observer {:sink :a11y/tree :observes #{:meta} :features #{} :capabilities #{}
                  :resolved #{}}
        result (admission-for (menu) menu-context observer)]
    (is (= :admitted (:status result)))
    (is (= :covered (:sink-coverage result)))
    (is (= #{} (get-in result [:projection :descriptors])))
    (is (= #{} (get-in result [:projection :combinations])))
    (is (= #{} (get-in result [:projection :references])))
    (is (= #{:meta} (get-in result [:projection :domains])))
    (is (= #{:meta/region} (get-in result [:projection :kinds])))
    (is (= {:nodes 4 :children 3 :depth 1} (get-in result [:projection :limits]))
        "the measured complexity is the World's, whoever observes it"))
  (is (some-reason (admission-for (menu) menu-context
                                  {:sink :display/a :observes #{:text :ui} :features #{}
                                   :capabilities #{} :resolved #{}})
                   :missing-required-support)
      "a sink that observes text must honor the text it observes"))


(deftest image-nodes-use-a-closed-semantic-schema
  (let [context (update-in menu-context [:profile profile/profile-key :capabilities] conj :ui/image)
        image {:id :image :op/kind :ui/image :content :image/icon
               :orientation :identity :crop :full :fit :fill :destination [0 0 30 20]}
        world-with-image (fn [node]
                           (-> (menu-scoped)
                               (assoc-in [:nodes :image] node)
                               (update-in [:nodes :card :children] conj [:root/menu :image])
                               (update :definitions conj :image/icon)))]
    (is (= :admitted (:status (admission-for (world-with-image image) context))))
    (are [reason node] (some-reason (admission-for (world-with-image node) context) reason)
      :field-required (dissoc image :content)
      :node-key-unknown (assoc image :source :image/other)
      :orientation-invalid (assoc image :orientation :upside-down)
      :crop-invalid (assoc image :crop [0 0 0 2])
      :fit-invalid (assoc image :fit :unknown)
      :destination-invalid (assoc image :destination [0 0 10 -1]))))


(deftest an-opaque-node-round-trips-structurally-and-is-never-proven-covered
  (let [with-raw (-> (menu-scoped)
                     (assoc-in [:nodes :raw] {:id :raw :op/kind :gui/raw-op})
                     (update-in [:nodes :card :children] conj [:root/menu :raw]))]
    (is (= [] (w/structural-diagnostics with-raw)))
    (is (= [:raw] (get-in (admission-for with-raw menu-context) [:projection :opaque])))
    (is (= :admitted (:status (admission-for with-raw menu-context)))
        "without a sink nothing must be proven")
    (let [refused (admission-for with-raw menu-context (menu-sink))]
      (is (some-reason refused :opaque-uncovered))
      (is (= [:raw] (get-in refused [:diagnostic :evidence :nodes]))))
    (is (some-reason (admission-for with-raw menu-context
                                    {:sink :a11y/tree :observes #{:meta}
                                     :features #{:text/shaping :text/path-placement}})
                     :opaque-uncovered)
        "no sink can declare that it observes a kind no schema knows")))


(defn re-root
  "The same World under another root address: a derived root keeps its node
   IDs and rewrites every scoped reference to the new address."
  [world address]
  (-> world
      (assoc w/world-key address)
      (update :nodes
              (fn [nodes]
                (into {}
                      (map (fn [[id node]]
                             [id (cond-> node
                                   (:children node)
                                   (update :children
                                           (fn [references]
                                             (mapv (fn [[_ child]] [address child])
                                                   references))))]))
                      nodes)))))


(deftest an-optional-feature-downgrades-only-through-an-authorized-derivation
  (let [lacking (update (hangar-sink) :features disj :material/coat :material/transmission)
        refused (admission-for (hangar) hangar-context lacking)
        one (admission-for (hangar) hangar-context
                           (assoc lacking :derivations #{:hash/no-coat}))
        both (assoc lacking :derivations #{:hash/no-coat :hash/no-transmission})
        result (admission-for (hangar) hangar-context both)
        source (:world result)
        derived (-> source
                    (update-in [:nodes :pilot :material] dissoc :clearcoat :transmission)
                    (re-root :root/hangar-approximated))
        rechecked (admission-for derived hangar-context both)]
    (is (= :refused (:status refused)))
    (is (some-reason refused :derivation-unauthorized))
    (is (= :refused (:status one))
        "authorizing one derivation authorizes nothing else")
    (is (= :approximate (:status result)))
    (is (= :approximate (:sink-coverage result)))
    (is (= [:structural :semantic :sink-coverage] (:stages result)))
    (is (= [{:feature :material/coat :derive :hash/no-coat}
            {:feature :material/transmission :derive :hash/no-transmission}]
           (:downgrade result)))
    (is (= :optional-downgraded (get-in result [:diagnostic :reason])))
    (is (= :sink-coverage (get-in result [:diagnostic :stage])))
    (is (= :display/stage (get-in result [:diagnostic :source])))
    (is (not= (full-address source) (full-address derived))
        "an approximation is a distinct root")
    (is (not= (:dao.postgraphics/world source) (:dao.postgraphics/world derived)))
    (is (contains? (get-in source [:nodes :pilot :material]) :clearcoat)
        "the admitted World is never rewritten")
    (is (= (set (keys (:nodes source))) (set (keys (:nodes derived))))
        "node IDs are retained")
    (is (= :admitted (:status rechecked))
        "the derived root passes a fresh coverage check")
    (is (= :covered (:sink-coverage rechecked)))
    (is (not (contains? (set (keys (:features (:projection rechecked))))
                        :material/coat)))))


;; -----------------------------------------------------------------------------
;; Stage 4: physical feasibility
;; -----------------------------------------------------------------------------


(deftest stage-4-never-changes-semantic-validity
  (let [admitted (admission-for (menu) menu-context (menu-sink))
        request (w/physical-request admitted)
        able {:terminal :gpu/a
              :limits {:nodes 100000 :children 100 :depth 10}
              :descriptors #{:vector/rich-styling :text/outlined}
              :features #{:text/shaping :text/path-placement}}
        weak {:terminal :gpu/b :limits {:nodes 1} :descriptors #{} :features #{}}
        diagnostics (w/check-physical admitted weak)]
    (is (= {:nodes 4 :children 3 :depth 1} (:limits request)))
    (is (= #{:vector/rich-styling :text/outlined} (:descriptors request)))
    (is (= #{:text/shaping :text/path-placement} (set (keys (:features request)))))
    (is (= [] (w/check-physical admitted able)))
    (is (seq diagnostics))
    (is (every? #(= :physical (:stage %)) diagnostics))
    (is (every? #(= :gpu/b (:source %)) diagnostics))
    (is (set/superset? (set (mapv :reason diagnostics))
                       #{:limit-exceeded :descriptor-unsupported :feature-unsupported}))
    (is (some #(and (= :limit-exceeded (:reason %))
                    (= :nodes (:requirement %))
                    (= {:needed 4 :capacity 1} (:evidence %)))
              diagnostics))
    (is (not (some #(= :terminal-unavailable (:reason %)) diagnostics)))
    (is (some #(= :terminal-unavailable (:reason %))
              (w/check-physical admitted (assoc weak :available? false))))
    (is (= admitted (admission-for (menu) menu-context (menu-sink)))
        "the same World under the same profile and sink admits to the same value")
    (is (nil? (:physical admitted)))
    (is (= request (w/physical-request (admission-for (menu) menu-context (menu-sink)))))))


(deftest admit-answers-the-value-or-the-first-diagnostic
  (let [admitted (w/admit (menu) (assoc menu-context :sink (menu-sink)))]
    (is (false? (profile/diagnostic? admitted)))
    (is (= :root/menu (get admitted w/world-key)))
    (is (= [:card] (:roots admitted)))
    (is (= :menu/save (get-in admitted [:nodes :action :op/meta :node-id]))))
  (let [diagnostic (w/admit (assoc (menu) :frame -1) menu-context)]
    (is (profile/diagnostic? diagnostic))
    (is (= :structural (:stage diagnostic)))
    (is (= :frame-required (:reason diagnostic))))
  (let [result (admission-for (menu) menu-context (dissoc (menu-sink) :capabilities))]
    (is (= (:diagnostic result) (first (:diagnostics result))))
    (is (= :sink-coverage (:stage result)))))


(deftest every-diagnostic-carries-stage-source-node-path-requirement-reason-and-evidence
  (let [lacking (update (hangar-sink) :features disj :material/coat)
        broken (-> (menu-scoped)
                   (assoc-in [:nodes :panel :shape] [:rect [0 0 0 1]])
                   (assoc-in [:nodes :label :runs] [{:text "x"}])
                   (update-in [:nodes :action] dissoc :rect))
        bare {:profile (ft/fixture-profile "base")
              :profile-registry (ft/fixture-registry "base")}
        results [(admission-for (assoc (menu) :frame -1) menu-context)
                 (admission-for broken menu-context)
                 (admission-for (assoc-in (menu-scoped) [:nodes :panel :bogus] 1)
                                menu-context)
                 (admission-for (-> (menu-scoped) (dissoc :space) (assoc :extra 1))
                                menu-context)
                 (admission-for (assoc-in (menu-scoped) [:nodes :panel :transform]
                                          [:skew 1 1])
                                menu-context)
                 (admission-for (menu) menu-context (dissoc (menu-sink) :capabilities))
                 (admission-for (menu) {})
                 (admission-for (menu) {:profile (ft/fixture-profile "menu")})
                 (admission-for (menu) bare)
                 (admission-for (hangar) hangar-context lacking)
                 (admission-for (hangar) (assoc hangar-context :limits {:nodes 1}))
                 {:diagnostics (w/check-physical (admission-for (menu) menu-context)
                                                 {:terminal :t :limits {:nodes 1}})}]
        diagnostics (mapcat :diagnostics results)]
    (is (<= 20 (count diagnostics)) "the battery exercises every stage")
    (doseq [diagnostic diagnostics]
      (is (profile/diagnostic? diagnostic))
      (is (contains? (set w/stages) (:stage diagnostic)))
      (is (some? (:source diagnostic)))
      (is (vector? (:node-path diagnostic)))
      (is (some? (:requirement diagnostic)))
      (is (keyword? (:reason diagnostic)))
      (is (map? (:evidence diagnostic))))
    (is (= #{:structural :semantic :sink-coverage :physical}
           (into #{} (map :stage diagnostics)))
        "all four stages are represented")
    (is (= #{:root/menu :root/hangar :display/a :display/stage :t}
           (into #{} (map :source diagnostics)))
        "a diagnostic's source is the World, the sink or the terminal it names"))
  (is (= #{[[:root/menu :card] [:root/menu :panel] :shape]
           [[:root/menu :card] [:root/menu :label] :runs]
           [[:root/menu :card] [:root/menu :action] :rect]}
         (set (mapv :node-path
                    (:diagnostics (admission-for
                                    (-> (menu-scoped)
                                        (assoc-in [:nodes :panel :shape] [:rect [0 0 0 1]])
                                        (assoc-in [:nodes :label :runs] [{:text "x"}])
                                        (update-in [:nodes :action] dissoc :rect))
                                    menu-context)))))
      "a node's path runs from its root through the scoped references above it"))


;; -----------------------------------------------------------------------------
;; Cycles a closure reveals, and the negative contract
;; -----------------------------------------------------------------------------


(deftest a-same-tick-evaluation-cycle-is-rejected
  (let [world (-> (menu-scoped)
                  (assoc-in [:nodes :card :inputs] {:a [:node :panel :fill]})
                  (assoc-in [:nodes :panel :inputs] {:b [:node :card :opacity]}))
        result (admission-for world menu-context)
        chain (get-in result [:diagnostic :evidence :chain])]
    (is (= :structural (:stage result)))
    (is (= :evaluation-cycle (get-in result [:diagnostic :reason])))
    (is (= 3 (count chain)))
    (is (= (first chain) (peek chain)))
    (is (= #{:card :panel} (set chain))))
  (is (= [] (w/structural-diagnostics
              (assoc-in (menu-scoped) [:nodes :card :inputs] {:a [:node :panel :fill]})))
      "a one-way same-tick input is an evaluation order, not a cycle"))


(deftest a-composition-cycle-through-prototypes-is-rejected
  (let [world (-> skeleton
                  (assoc :roots [:a]
                         :nodes {:a {:id :a :op/kind :scene/instance
                                     :prototype :asset/a}}
                         :definitions [:asset/a :asset/b]))
        closure {:asset/a {:roots [:i]
                           :nodes {:i {:id :i :op/kind :scene/instance
                                       :prototype :asset/b}}}
                 :asset/b {:roots [:j]
                           :nodes {:j {:id :j :op/kind :scene/instance
                                       :prototype :asset/a}}}}
        result (admission-for world (assoc menu-context :closure closure))]
    (is (= :refused (:status result)))
    (is (= :semantic (:stage result)))
    (is (= :composition-cycle (get-in result [:diagnostic :reason])))
    (is (= [:root/tree :asset/a :asset/b :asset/a]
           (get-in result [:diagnostic :evidence :chain]))
        "the cycle is reported from the World that instantiates the first prototype"))
  (is (= :admitted
         (:status (admission-for (w/scoped (hangar))
                                 (assoc hangar-context
                                        :closure (assoc hangar-closure
                                                        :asset/mote
                                                        {:roots [:mote]
                                                         :nodes {:mote {:id :mote
                                                                        :op/kind :scene/group}}})))))
      "a prototype that instantiates nothing back is no cycle"))


(deftest a-skin-ancestry-cycle-is-rejected
  (let [world (-> skeleton
                  (assoc :roots [:p]
                         :nodes {:p {:id :p
                                     :op/kind :scene/instance
                                     :prototype :asset/fox
                                     :skin {:skeleton :rig/fox
                                            :joints [:hip :foot]
                                            :inverse-bind :field/bind
                                            :indices :field/j
                                            :weights :field/w
                                            :pose :animation/walk}}}
                         :definitions [:asset/fox :rig/fox :field/bind :field/j
                                       :field/w :animation/walk]))
        cyclic (assoc hangar-context
                      :closure {:rig/fox {:joints {:hip {:parent :foot}
                                                   :foot {:parent :hip}}}})
        result (admission-for world cyclic)
        straight (assoc hangar-context
                        :closure {:rig/fox {:joints {:hip {:parent nil}
                                                     :foot {:parent :hip}}}})]
    (is (= :refused (:status result)))
    (is (= :semantic (:stage result)))
    (is (= :skin-cycle (get-in result [:diagnostic :reason])))
    (is (= [:hip :foot :hip] (get-in result [:diagnostic :evidence :chain])))
    (is (= [[:root/tree :p] :skin] (get-in result [:diagnostic :node-path])))
    (is (= :admitted (:status (admission-for world straight)))
        "a joint chain that ends is no cycle")))


(deftest an-embedded-root-that-embeds-this-one-in-the-same-frame-is-rejected
  (let [menu-root (-> (menu-scoped)
                      (update-in [:nodes :card :children] conj [:root/menu :map])
                      (assoc-in [:nodes :map] {:id :map
                                               :op/kind :view/portal
                                               :root :root/hangar
                                               :camera :lens
                                               :extent [240 160]})
                      (update :definitions conj :root/hangar))
        result (admission-for (hangar)
                              (assoc hangar-context
                                     :closure (assoc hangar-closure :root/menu menu-root)))]
    (is (= :refused (:status result)))
    (is (= :semantic (:stage result)))
    (is (= :portal-cycle (get-in result [:diagnostic :reason])))
    (is (= [:root/hangar :root/menu :root/hangar]
           (get-in result [:diagnostic :evidence :chain])))
    (is (= :admitted
           (:status (admission-for (hangar) hangar-context (hangar-sink))))
        "a panel of a UI that embeds nothing back is no cycle")))


(deftest every-excluded-key-is-refused-at-the-world-boundary-wherever-it-hides
  (doseq [[excluded owner] profile/excluded-keys]
    (testing (str excluded " inside a nested extension payload")
      (let [result (admission-for (assoc-in (menu-scoped)
                                            [:nodes :panel :extension]
                                            {:payload {excluded {:opacity 1}}})
                                  menu-context)
            diagnostic (first (filter #(= :excluded-key (:reason %))
                                      (:diagnostics result)))]
        (is (some? diagnostic) (str excluded " was not refused"))
        (is (= :structural (:stage result)))
        (is (= {:key excluded :owner owner} (:evidence diagnostic)))
        (is (= [[:root/menu :card] [:root/menu :panel] :extension :payload excluded]
               (:node-path diagnostic)))))
    (testing (str excluded " inside :op/meta")
      (is (some-reason (admission-for (assoc-in (menu-scoped)
                                                [:nodes :action :op/meta excluded] {:v 1})
                                      menu-context)
                       :excluded-key)))
    (testing (str excluded " as an :op/kind")
      (is (some-reason (admission-for (assoc-in (menu-scoped)
                                                [:nodes :panel :op/kind] excluded)
                                      menu-context)
                       :excluded-key))))
  (doseq [[value owner] profile/excluded-values]
    (let [result (admission-for (assoc-in (menu-scoped)
                                          [:nodes :panel :extension] {:strategy value})
                                menu-context)
          diagnostic (first (filter #(= :excluded-key (:reason %))
                                    (:diagnostics result)))]
      (is (= owner (:owner (:evidence diagnostic)))
          (str value " as a strategy value is refused with its owner"))))
  (is (some-reason (admission-for (assoc-in (menu-scoped)
                                            [:nodes :panel :extension]
                                            {:texture [:atlas :ui 3]})
                                  menu-context)
                   :excluded-key)
      "the atlas handle form")
  (doseq [excluded (keys profile/excluded-keys)]
    (is (= :metadata
           (get-in (admission-for (assoc-in (menu-scoped)
                                            [:nodes :panel :fill]
                                            (with-meta {:kind :linear} {excluded 2}))
                                  menu-context)
                   [:diagnostic :reason]))
        (str excluded " cannot be tunnelled through collection metadata")))
  (is (= [] (w/structural-diagnostics (menu-scoped)))
      "the semantic fixture itself carries no excluded fields or values"))


(def inline-world
  (assoc skeleton :roots [:root]
         :nodes {:root {:id :root :op/kind :view/portal :extent [100 50]
                        :root [:root/tree :scene] :camera :lens
                        :children [[:root/tree :scene]]}
                 :scene {:id :scene :op/kind :scene/group :units :metres
                         :children [[:root/tree :lens] [:root/tree :line]]}
                 :lens {:id :lens :op/kind :scene/camera :projection :perspective
                        :vertical-fov-deg 60 :near 1 :far 10}
                 :line {:id :line :op/kind :scene/geometry :topology :lines
                        :vertices [[0 0 -2] [1 0 -2]] :indices [[0 1]] :color [1 0 0 1]}}))


(defn inline-reasons
  [world]
  (mapv :reason (w/semantic world {:features #{:view/portals}} {})))


(deftest inline-geometry-has-topology-specific-indices
  (is (= [] (w/structural-diagnostics inline-world)))
  (is (= [] (inline-reasons inline-world)))
  (is (= [] (inline-reasons (update-in inline-world [:nodes :line] dissoc :indices :color))))
  (let [tri (update-in inline-world [:nodes :line] merge
                       {:topology :triangles :indices [[0 1 2]]
                        :vertices [[0 0 0] [0 1 0] [1 0 0]]})]
    (is (= [] (inline-reasons tri)))
    (is (= [:indices-invalid] (inline-reasons (assoc-in tri [:nodes :line :indices] [[0 1]])))))
  (doseq [[k value reason] [[:topology :points :topology-invalid]
                            [:vertices [[0 1] [1 2]] :vertices-invalid]
                            [:indices [[0 1 0]] :indices-invalid]
                            [:indices [[-1 0]] :indices-invalid]
                            [:indices [[0 2]] :indices-invalid]
                            [:indices [[0 0.5]] :indices-invalid]
                            [:color [1 0 0] :color-invalid]]]
    (is (some #{reason} (inline-reasons (assoc-in inline-world [:nodes :line k] value))))))


(deftest local-portal-resolves-only-its-own-embedded-scene
  (is (empty? (w/node-references (get-in inline-world [:nodes :root]))))
  (doseq [[path value reason]
          [[[:root :root] :scene :address-required]
           [[:root :root] [:root/other :scene] :portal-root-mismatch]
           [[:root :root] [:root/tree :missing] :portal-root-unresolved]
           [[:scene :op/kind] :ui/group :portal-root-kind]
           [[:root :camera] :line :portal-camera-unresolved]
           [[:root :camera] :missing :portal-camera-unresolved]]]
    (is (some #{reason} (inline-reasons (assoc-in inline-world (into [:nodes] path) value)))))
  (let [sibling (-> inline-world
                    (assoc-in [:nodes :scene :children] [[:root/tree :line]])
                    (update-in [:nodes :root :children] conj [:root/tree :lens]))]
    (is (= [:portal-camera-unresolved] (inline-reasons sibling)))
    (is (some #{:portal-root-mismatch}
              (inline-reasons (update-in sibling [:nodes :root :children] #(vec (reverse %)))))))
  (testing "a scoped reference is never followed through the external closure"
    (is (= [] (w/semantic inline-world {:features #{:view/portals}}
                          {[:root/tree :scene] {:nodes {:back {:content :root/tree}}}})))))


(deftest embedded-geometry-participates-in-the-ordinary-merkle-tree
  (let [warm (w/merkleize (w/merkle-open) inline-world :all)
        moved (assoc-in inline-world [:nodes :line :vertices 1 0] 2)
        rebuilt (w/merkleize (:merkle warm) moved {:nodes #{:line}})]
    (is (not= (:address warm) (:address rebuilt)))
    (is (= (full-address moved) (:address rebuilt)))
    (is (= (:address warm)
           (full-address (assoc-in inline-world [:nodes :line :vertices 1 0] 1.0))))))


(deftest blinn-phong-material-and-scene-environment-ambient-background-admission
  (let [em-profile {:dao.postgraphics/profile
                    {:version 1
                     :requires []
                     :default-color-space :linear-srgb
                     :capabilities #{}
                     :limits {:nodes 256 :children 32 :depth 16}
                     :features {:material/blinn-phong :required
                                :scene/ambient :required
                                :scene/background :required}
                     :models {:material/blinn-phong :hash/blinn-phong}
                     :contributors []
                     :fallback {:default :refuse}}}
        em-world {:dao.postgraphics/world :datomworld.earth-moon/scene
                  :frame 0
                  :dao.postgraphics/profile :profile/earth-moon
                  :clocks {:master :c :anchor-us 0 :c {:tick 0 :hz 60}}
                  :space {:id :space/earth-moon :units :metres :origin :center :extent [800 600]}
                  :roots [:scene]
                  :nodes {:scene {:id :scene
                                  :op/kind :scene/group
                                  :units :metres
                                  :children [[:datomworld.earth-moon/scene :env]
                                             [:datomworld.earth-moon/scene :sun]
                                             [:datomworld.earth-moon/scene :camera]
                                             [:datomworld.earth-moon/scene :earth]]}
                          :env {:id :env
                                :op/kind :scene/environment
                                :ambient [0.08 0.1 0.14]
                                :background [0.015 0.018 0.04 1.0]}
                          :sun {:id :sun
                                :op/kind :light/directional
                                :pose {:position [0 0 0]
                                       :orientation [0.868243 0.496139 0.0 0.0]}
                                :color [1.0 0.96 0.86]
                                :illuminance 1.55}
                          :camera {:id :camera
                                   :op/kind :scene/camera
                                   :pose {:position [0.0 2.8 11.0]
                                          :orientation [-0.119712 0.0 0.0 0.992809]}
                                   :projection :perspective
                                   :vertical-fov-deg 48.0
                                   :near 0.1
                                   :far 80.0}
                          :earth {:id :earth
                                  :op/kind :scene/instance
                                  :prototype :em/mesh-unit-sphere
                                  :transform [:compose
                                              [:translate 0.0 0.0 0.0]
                                              [:rotate-z 0.0]
                                              [:rotate-y 0.0]
                                              [:rotate-x 0.0]
                                              [:scale 2.0 2.0 2.0]]
                                  :material {:model :material/blinn-phong
                                             :base-color :earth-moon/earth
                                             :base-color-factor [1.0 1.0 1.0 1.0]
                                             :specular [0.35 0.35 0.35]
                                             :shininess 32.0}}}
                  :definitions [:em/mesh-unit-sphere :earth-moon/earth]
                  :source :src/earth-moon}
        em-ctx {:profile em-profile}
        em-sink {:sink :display/wgpu
                 :features #{:material/blinn-phong :scene/ambient :scene/background}
                 :capabilities #{}
                 :resolved #{:em/mesh-unit-sphere :earth-moon/earth :hash/blinn-phong}}
        admitted (admission-for em-world em-ctx em-sink)]
    (is (= :admitted (:status admitted)) (pr-str (:diagnostics admitted)))
    (is (= :covered (:sink-coverage admitted)))
    (is (= #{:material/blinn-phong :scene/ambient :scene/background}
           (set (keys (get-in admitted [:projection :features])))))
    (is (= #{:em/mesh-unit-sphere :earth-moon/earth :material/blinn-phong}
           (w/node-references (get-in em-world [:nodes :earth])))
        "numeric :base-color-factor, :specular, and :shininess are excluded from node-references")
    (testing "Stage 2 rejects malformed Blinn-Phong material and environment fields"
      (are [reason mutate] (some-reason (admission-for (mutate em-world) em-ctx) reason)
        :material-invalid (fn [x] (assoc-in x [:nodes :earth :material :base-color-factor] [1.0 1.0 1.0]))
        :material-invalid (fn [x] (assoc-in x [:nodes :earth :material :base-color-factor] [1.5 0.0 0.0 1.0]))
        :material-invalid (fn [x] (assoc-in x [:nodes :earth :material :base-color-factor] [-0.1 0.0 0.0 1.0]))
        :material-invalid (fn [x] (assoc-in x [:nodes :earth :material :specular] [0.5 0.5]))
        :material-invalid (fn [x] (assoc-in x [:nodes :earth :material :specular] [1.2 0.0 0.0]))
        :material-invalid (fn [x] (assoc-in x [:nodes :earth :material :shininess] 0.5))
        :material-invalid (fn [x] (assoc-in x [:nodes :earth :material :shininess] :shiny))
        :material-invalid (fn [x] (assoc-in x [:nodes :earth :material :base-color] [1.0 1.0 1.0 1.0]))
        :ambient-invalid  (fn [x] (assoc-in x [:nodes :env :ambient] [-0.01 0.1 0.1]))
        :ambient-invalid  (fn [x] (assoc-in x [:nodes :env :ambient] [0.1 0.1]))
        :background-invalid (fn [x] (assoc-in x [:nodes :env :background] [0.1 0.1 0.1]))
        :background-invalid (fn [x] (assoc-in x [:nodes :env :background] [1.5 0.0 0.0 1.0]))))
    (testing "Stage 3 refuses sinks missing required Blinn-Phong or environment features"
      (doseq [feat [:material/blinn-phong :scene/ambient :scene/background]]
        (let [refused (admission-for em-world em-ctx (update em-sink :features disj feat))]
          (is (= :refused (:status refused)))
          (is (= :sink-coverage (:stage refused))))))
    (testing "Cross-model negative checks: Blinn-Phong fields are refused on non-Blinn-Phong models"
      (doseq [[field val] [[:base-color-factor [1.0 1.0 1.0 1.0]]
                           [:specular [0.35 0.35 0.35]]
                           [:shininess 32.0]]]
        (let [bad-pbr (assoc-in (hangar) [:roots 0 :children 0 :material field] val)
              res (admission-for bad-pbr hangar-context)]
          (is (= :refused (:status res)) (str "expected refusal for PBR + " field))
          (is (some-reason res :material-invalid) (str "expected :material-invalid for PBR + " field)))))
    (testing "Changing numeric appearance fields changes canonical World/Merkle address without generating resource references"
      (let [base-addr (full-address em-world)
            tweaked-factor (assoc-in em-world [:nodes :earth :material :base-color-factor] [0.8 0.9 1.0 1.0])
            tweaked-spec (assoc-in em-world [:nodes :earth :material :specular] [0.5 0.5 0.5])
            tweaked-shine (assoc-in em-world [:nodes :earth :material :shininess] 64.0)
            tweaked-amb (assoc-in em-world [:nodes :env :ambient] [0.12 0.12 0.16])
            tweaked-bg (assoc-in em-world [:nodes :env :background] [0.02 0.03 0.05 1.0])]
        (doseq [w' [tweaked-factor tweaked-spec tweaked-shine tweaked-amb tweaked-bg]]
          (is (not= base-addr (full-address w')))
          (is (= #{:em/mesh-unit-sphere :earth-moon/earth :material/blinn-phong}
                 (w/node-references (get-in w' [:nodes :earth])))))))
    (testing "Existing :material/pbr hangar World admission remains unaffected"
      (let [pbr (admission-for (hangar) hangar-context (hangar-sink))]
        (is (= :admitted (:status pbr)))
        (is (= :covered (:sink-coverage pbr)))
        (is (not (contains? (get-in pbr [:projection :features]) :material/blinn-phong)))))))
