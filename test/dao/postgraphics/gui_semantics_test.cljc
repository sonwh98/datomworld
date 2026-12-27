(ns dao.postgraphics.gui-semantics-test
  "P4-R4 (D3) profile-level GUI semantic definitions, fallback policy,
   mandatory isolation, and residual R0 E5 malformed external/atlas sources."
  (:require [clojure.test :refer [deftest is testing]]
            [dao.postgraphics.canvas :as canvas]
            [dao.postgraphics.profile :as profile]))


(defn- near?
  [a b]
  (let [d (- (double a) (double b))]
    (< (if (neg? d) (- d) d) 1.0e-6)))


(deftest gui-semantic-definitions-pass-negative-contract
  (is (empty? (profile/scan-negative profile/gui-semantic-definitions))
      "GUI semantic definitions must carry zero §2.2 excluded implementation keys")
  (is (= :refuse (:fallback-default profile/gui-semantic-definitions))))


(deftest named-space-blend-functions-and-premultiplied-coverage
  (testing "canonical blend modes resolve in declared working spaces"
    (is (= :source-over (profile/canonical-blend-mode :normal)))
    (is (= :source-over (profile/canonical-blend-mode :source-over)))
    (doseq [mode [:normal :source-over :multiply :screen :overlay :darken :lighten]
            space [:linear-srgb :display-p3 :srgb]]
      (let [sem (profile/blend-semantic mode space)]
        (is (some? sem))
        (is (= space (:space sem)))
        (is (= :premultiplied-coverage (:compositing sem)))
        (is (false? (:isolation-disableable? sem)))
        (is (= (not= :source-over (:mode sem)) (:requires-isolation? sem)))))
    (is (nil? (profile/blend-semantic :color-dodge :linear-srgb)))
    (is (nil? (profile/blend-semantic :multiply :unknown-space))))

  (testing "premultiplied coverage math matches W3C/v11 blend equations"
    ;; Opaque multiply: 0.5 * 0.4 = 0.2
    (let [[r g b a] (profile/blend-pixel :multiply [0.5 0.8 1.0 1.0] [0.4 0.5 0.25 1.0])]
      (is (near? 0.2 r))
      (is (near? 0.4 g))
      (is (near? 0.25 b))
      (is (near? 1.0 a)))
    ;; Opaque screen: 0.5 + 0.4 - 0.2 = 0.7
    (let [[r _ _ a] (profile/blend-pixel :screen [0.5 0.0 0.0 1.0] [0.4 0.0 0.0 1.0])]
      (is (near? 0.7 r))
      (is (near? 1.0 a)))
    ;; Overlay: cd <= 0.5 -> 2*cs*cd; cd > 0.5 -> 1 - 2*(1-cs)*(1-cd)
    (let [[r g _ _] (profile/blend-pixel :overlay [0.5 0.5 0.0 1.0] [0.25 0.75 0.0 1.0])]
      (is (near? 0.25 r))
      (is (near? 0.75 g)))
    ;; Darken / Lighten
    (let [[dr dg _ _] (profile/blend-pixel :darken [0.2 0.9 0.5 1.0] [0.6 0.3 0.5 1.0])
          [lr lg _ _] (profile/blend-pixel :lighten [0.2 0.9 0.5 1.0] [0.6 0.3 0.5 1.0])]
      (is (near? 0.2 dr))
      (is (near? 0.3 dg))
      (is (near? 0.6 lr))
      (is (near? 0.9 lg)))
    ;; Partial alpha premultiplied coverage for :multiply
    ;; src=[1, 0, 0, 0.5] over dst=[0, 1, 0, 0.5]:
    ;; oa = 0.75; C_r = (1-0.5)*0.5 + (1-0.5)*0 + 0.25*0 = 0.25 -> r = 1/3
    (let [[r g b a] (profile/blend-pixel :multiply [1.0 0.0 0.0 0.5] [0.0 1.0 0.0 0.5])]
      (is (near? 0.75 a))
      (is (near? (/ 1.0 3.0) r))
      (is (near? (/ 1.0 3.0) g))
      (is (near? 0.0 b))))

  (testing "validate-blend reports unsupported modes and spaces"
    (is (empty? (profile/validate-blend :multiply :linear-srgb)))
    (is (= [:blend-mode-unsupported] (mapv :reason (profile/validate-blend :hard-light :linear-srgb))))
    (is (= [:color-space-unsupported] (mapv :reason (profile/validate-blend :multiply :lab)))))

  (testing "color-space conversion converts encoded sRGB and Display P3 explicitly"
    (let [res (profile/resolve-color [:encoded :srgb [0.5 0.5 0.5 0.8]] :linear-srgb)]
      (is (some? res))
      (is (= :srgb (:source-space res)))
      (is (= :linear-srgb (:space res)))
      ;; sRGB 0.5 -> ((0.5 + 0.055)/1.055)^2.4 ~= 0.21404114
      (is (near? 0.21404114 (nth (:rgba res) 0)))
      (is (near? 0.21404114 (nth (:rgba res) 1)))
      (is (near? 0.21404114 (nth (:rgba res) 2)))
      (is (near? 0.8 (nth (:rgba res) 3))))
    (let [lin (profile/convert-color [0.6 0.3 0.8 0.9] :srgb :linear-srgb)
          back (profile/convert-color lin :linear-srgb :srgb)]
      (is (every? true? (map near? [0.6 0.3 0.8 0.9] back))))
    (let [p3 (profile/convert-color [0.4 0.5 0.2 1.0] :linear-srgb :display-p3)
          back (profile/convert-color p3 :display-p3 :linear-srgb)]
      (is (every? true? (map near? [0.4 0.5 0.2 1.0] back))))
    (is (nil? (profile/resolve-color [:encoded :cmyk [1 0 0 1]] :linear-srgb)))))


(deftest gaussian-sigma-blur-and-shadow-semantics
  (testing "Gaussian weights are normalized, symmetric, bounded, and reject negative/non-finite/oversized sigma"
    (let [k0 (profile/gaussian-weights 0)
          k2 (profile/gaussian-weights 2.0)]
      (is (= {:sigma 0.0 :radius 0 :weights [1.0]} k0))
      (is (= 6 (:radius k2)))
      (is (= 13 (count (:weights k2))))
      (is (near? 1.0 (reduce + 0.0 (:weights k2))))
      (is (near? (first (:weights k2)) (last (:weights k2)))))
    (is (nil? (profile/gaussian-weights -1.0)))
    (is (nil? (profile/gaussian-weights ##NaN)))
    (is (nil? (profile/gaussian-weights ##Inf)))
    (is (nil? (profile/gaussian-weights 1.0e9)))
    (is (nil? (profile/blur-semantic {:blur 1000.0})))
    (is (= [:blur-sigma-exceeds-limit] (mapv :reason (profile/validate-blur {:blur 1000.0}))))
    (let [sem (profile/blur-semantic {:blur 4.0})]
      (is (= :transparent-exterior (:edge-policy sem)))
      (is (= :mandatory (:isolation sem)))
      (is (false? (:isolation-disableable? sem))))
    (is (= [:blur-invalid] (mapv :reason (profile/validate-blur {:blur -0.5})))))

  (testing "drop and inner shadows enforce placement, finite/bounded params, and mandatory isolation"
    (let [drop-sem (profile/shadow-semantic {:kind :drop :offset [0 4] :blur 12 :spread 2 :color [0 0 0 0.28]})
          inner-sem (profile/shadow-semantic {:kind :inner :offset [1 2] :blur 6 :color [0 0 0 0.5]})]
      (is (= :behind-source (:placement drop-sem)))
      (is (= :transparent-exterior (:edge-policy drop-sem)))
      (is (= :mandatory (:isolation drop-sem)))
      (is (false? (:isolation-disableable? drop-sem)))
      (is (= 2.0 (:spread drop-sem)))
      (is (= :inside-source (:placement inner-sem)))
      (is (= :inverted-shape-clipped (:edge-policy inner-sem)))
      (is (= 0.0 (:spread inner-sem))))
    (is (nil? (profile/shadow-semantic {:kind :outer :offset [0 4] :blur 12 :color [0 0 0 0.28]})))
    (is (nil? (profile/shadow-semantic {:kind :drop :offset [0 4] :blur -1 :color [0 0 0 0.28]})))
    (is (nil? (profile/shadow-semantic {:kind :drop :offset [0 4] :blur 1.0e7 :color [0 0 0 0.28]})))
    (is (= [:blur-sigma-exceeds-limit]
           (mapv :reason (profile/validate-shadow {:kind :drop :offset [0 4] :blur 1.0e7 :color [0 0 0 0.28]}))))
    (is (seq (profile/validate-shadow {:kind :drop :offset [##NaN 0] :blur 4 :color [0 0 0 1]})))))


(deftest styled-run-and-rounded-shape-semantics
  (testing "styled runs validate required and optional fields"
    (is (empty? (profile/validate-styled-runs
                  [{:text "Lưu " :font :font/ui :size 22 :weight 600}
                   {:text "hồ sơ" :font :font/ui :size 22 :italic? true :color [1 1 1 1]}])))
    (is (seq (profile/validate-styled-runs [])))
    (is (seq (profile/validate-styled-runs [{:text "hi" :font :unqualified :size 12}])))
    (is (seq (profile/validate-styled-runs [{:text "hi" :font :font/ui :size 0}]))))

  (testing "rounded-rect proportional corner-radius clamping"
    (is (= [8.0 8.0 8.0 8.0] (profile/normalize-corner-radii [0 0 100 40] 8)))
    ;; Radii [30 30 30 30] on 40x20 rect -> min(1, 40/60, 20/60) = 1/3 -> [10 10 10 10]
    (let [clamped (profile/normalize-corner-radii [0 0 40 20] [30 30 30 30])]
      (is (every? #(near? 10.0 %) clamped)))
    (is (nil? (profile/normalize-corner-radii [0 0 0 20] 4)))
    (is (nil? (profile/normalize-corner-radii [0 0 20 20] -2)))
    (is (some? (profile/rounded-shape-semantic [:rounded-rect [0 0 240 96] 16])))))


(deftest mandatory-isolation-and-fallback-policy
  (testing "mandatory isolation cannot be disabled"
    (doseq [node [{:id :a :opacity 0.5 :isolated? false}
                  {:id :b :blend :multiply :isolated? false}
                  {:id :c :mask [:rect [0 0 10 10]] :isolated? false}
                  {:id :d :shadow {:kind :drop :offset [0 2] :blur 4 :color [0 0 0 0.3]} :isolated? false}
                  {:id :e :backdrop {:blur 8} :isolated? false}
                  {:id :f :backdrop-root? true :isolated? false}]]
      (is (true? (profile/mandatory-isolation? (dissoc node :isolated?))))
      (let [diags (profile/validate-isolation node)]
        (is (= [:mandatory-isolation-cannot-be-disabled] (mapv :reason diags)))))
    ;; Plain opaque source-over node does not require mandatory isolation
    (is (false? (profile/mandatory-isolation? {:id :plain :blend :source-over :opacity 1.0})))
    (is (empty? (profile/validate-isolation {:id :plain :isolated? false}))))

  (testing "fallback policy defaults to :refuse unless an explicitly authorized derivation exists"
    (let [view {:fallback {:default :refuse
                           :ui/shadow [:derive :hash/drop-shadow-flat]}}
          sink-missing {:sink :display/min
                        :features #{:ui/isolation}
                        :output-spaces #{:linear-srgb}}
          sink-authorized {:sink :display/min
                           :features #{:ui/isolation}
                           :output-spaces #{:linear-srgb}
                           :derivations #{:hash/drop-shadow-flat}}
          sink-no-iso {:sink :display/broken
                       :features #{:ui/shadow}
                       :output-spaces #{:linear-srgb}
                       :derivations #{:hash/no-isolation}}]
      ;; Default :refuse for effect without derivation rule
      (let [res (profile/gui-effect-coverage view sink-missing #{:ui/backdrop :ui/isolation})]
        (is (= :refused (:status res)))
        (is (= :effect-unsupported (get-in res [:diagnostic :reason]))))
      ;; Derivation declared in profile but NOT authorized by sink -> refuse
      (let [res (profile/gui-effect-coverage view sink-missing #{:ui/shadow :ui/isolation})]
        (is (= :refused (:status res)))
        (is (= :derivation-unauthorized (get-in res [:diagnostic :reason]))))
      ;; Authorized derivation -> approximate with diagnostic
      (let [res (profile/gui-effect-coverage view sink-authorized #{:ui/shadow :ui/isolation})]
        (is (= :approximate (:status res)))
        (is (= [{:effect :ui/shadow :derive :hash/drop-shadow-flat}] (:downgrade res)))
        (is (= :effect-downgraded (get-in res [:diagnostic :reason]))))
      ;; Mandatory isolation can NEVER be disabled or downgraded even with a derivation
      (let [view-iso {:fallback {:default :refuse :ui/isolation [:derive :hash/no-isolation]}}
            res (profile/gui-effect-coverage view-iso sink-no-iso #{:ui/isolation})]
        (is (= :refused (:status res)))
        (is (= :mandatory-isolation-cannot-be-disabled (get-in res [:diagnostic :reason]))))))

  (testing "fail-closed admission refuses missing sink, missing required profile features, and unsupported output spaces"
    (let [view {:default-color-space :display-p3
                :features {:ui/masks :required}
                :fallback {:default :refuse}}]
      ;; Missing sink evidence (including explicit :features nil, non-collection, or missing/empty :output-spaces)
      (doseq [bad-sink [nil {} {:sink :x}
                        {:sink :x :features nil :output-spaces #{:display-p3}}
                        {:sink :x :features :all :output-spaces #{:display-p3}}
                        {:features #{}}
                        {:sink :x :features #{} :output-spaces nil}
                        {:sink :x :features #{} :output-spaces #{}}]]
        (let [res (profile/gui-effect-coverage view bad-sink #{})]
          (is (= :refused (:status res)))
          (is (= :missing-sink-evidence (:reason res)))))
      ;; Missing/empty :output-spaces is refused even when view omits target space
      (doseq [bad-sink [{:features #{}}
                        {:sink :display/a :features #{:ui/isolation} :output-spaces #{}}
                        {:sink :display/a :features #{:ui/isolation} :output-spaces nil}]]
        (let [res (profile/gui-effect-coverage {} bad-sink #{})]
          (is (= :refused (:status res)))
          (is (= :missing-sink-evidence (:reason res)))))
      ;; Missing required profile feature
      (let [res (profile/gui-effect-coverage view
                                             {:sink :display/a
                                              :features #{:ui/isolation}
                                              :output-spaces #{:display-p3}}
                                             #{})]
        (is (= :refused (:status res)))
        (is (= :missing-required-support (:reason res))))
      ;; Unsupported output space
      (let [res (profile/gui-effect-coverage view
                                             {:sink :display/a
                                              :features #{:ui/masks :ui/isolation}
                                              :output-spaces #{:linear-srgb}}
                                             #{})]
        (is (= :refused (:status res)))
        (is (= :output-space-unsupported (:reason res))))
      ;; All requirements satisfied
      (let [res (profile/gui-effect-coverage view
                                             {:sink :display/a
                                              :features #{:ui/masks :ui/isolation}
                                              :output-spaces #{:linear-srgb :display-p3}}
                                             #{:ui/isolation})]
        (is (= :covered (:status res)))))))


(deftest r0-e5-malformed-external-and-atlas-sources-rejected
  (let [validate-one (fn [op]
                       (try
                         (canvas/validate-frame! {:width 64 :height 64 :ops [op]})
                         :accepted
                         (catch #?(:cljd Object :cljs :default :clj Exception) e
                           (ex-message e))))]
    (testing "draw/image rejects malformed :external and :atlas sources"
      (doseq [bad-src [[:external]
                       [:external 123]
                       [:external ""]
                       [:external :a :b]
                       [:atlas]
                       [:atlas :font/a 0]
                       [:atlas :font/a -1]
                       [:atlas 42 1]]]
        (let [res (validate-one {:op/kind :draw/image
                                 :rect [0 0 16 16]
                                 :image/source bad-src})]
          (is (string? res) (str "Expected rejection for image source " bad-src)))))

    (testing "draw3d/mesh rejects malformed :external and :atlas texture sources"
      (doseq [bad-src [[:external]
                       [:external 99]
                       [:external ""]
                       [:external :x :y]
                       [:atlas]
                       [:atlas :tex/a 0]
                       [:atlas :tex/a -3]
                       [:atlas 7 1]]]
        (let [res (validate-one {:op/kind :draw3d/mesh
                                 :vertices [[0 0 0] [1 0 0] [0 1 0]]
                                 :indices [0 1 2]
                                 :uvs [[0 0] [1 0] [0 1]]
                                 :texture/source bad-src})]
          (is (string? res) (str "Expected rejection for mesh texture source " bad-src)))))))


(deftest gui-effect-coverage-layer1-projection-bridge
  (let [view {:default-color-space :linear-srgb
              :fallback {:default :refuse}}
        layer1-sink {:sink :display/a
                     :features #{:text/shaping :text/path-placement}
                     :capabilities #{:vector/rich-styling :text/outlined}
                     :combinations #{:shadow :backdrop}
                     :ordering #{:painter}
                     :output-spaces #{:linear-srgb}}]
    (testing "Layer 1 projection evidence covers the whole §3.1 card effect set"
      (let [res (profile/gui-effect-coverage
                  view layer1-sink
                  #{:ui/rounded-rect :ui/isolation :ui/shadow :ui/backdrop
                    :vector/rich-styling :text/outlined
                    :text/shaping :text/path-placement})]
        (is (= :covered (:status res)))))

    (testing "semantic descriptors are requestable effects covered by :capabilities"
      (is (= :covered (:status (profile/gui-effect-coverage
                                 view layer1-sink #{:vector/rich-styling}))))
      (is (= :covered (:status (profile/gui-effect-coverage
                                 view layer1-sink #{:text/outlined})))))

    (testing "isolation is covered only by the exact combination the node relies on"
      (is (= :covered (:status (profile/gui-effect-coverage
                                 view (assoc layer1-sink :combinations #{:opacity-group})
                                 #{:ui/isolation :opacity-group}))))
      (is (= :covered (:status (profile/gui-effect-coverage
                                 view (assoc layer1-sink :combinations #{:multiply})
                                 #{:ui/isolation :multiply}))))
      ;; :ui/shadow implies the :shadow isolation combination
      (is (= :covered (:status (profile/gui-effect-coverage
                                 view layer1-sink #{:ui/isolation :ui/shadow}))))
      ;; an unrelated combination never covers isolation (no interchangeability)
      (let [shadow-only (assoc layer1-sink :combinations #{:shadow})
            res (profile/gui-effect-coverage view shadow-only #{:ui/isolation :opacity-group})]
        (is (= :refused (:status res)))
        (is (= :mandatory-isolation-cannot-be-disabled (:reason res))))
      (let [no-iso (assoc layer1-sink :combinations #{:clip-rect})
            res (profile/gui-effect-coverage view no-iso #{:ui/isolation :opacity-group})]
        (is (= :refused (:status res)))
        (is (= :mandatory-isolation-cannot-be-disabled (:reason res))))
      ;; bare :ui/isolation without the node's specific combination is not provable
      (let [res (profile/gui-effect-coverage view layer1-sink #{:ui/isolation})]
        (is (= :refused (:status res)))
        (is (= :mandatory-isolation-cannot-be-disabled (:reason res)))))

    (testing "a shadow combination does not cover backdrop, and vice versa"
      (let [shadow-only (assoc layer1-sink :combinations #{:shadow})
            res (profile/gui-effect-coverage view shadow-only #{:ui/backdrop})]
        (is (= :refused (:status res)))
        (is (= :effect-unsupported (:reason res)))))

    (testing "rounded-rect is the closed shape grammar proven by descriptor evidence"
      (is (= :covered (:status (profile/gui-effect-coverage
                                 view (assoc layer1-sink :capabilities #{})
                                 #{:ui/rounded-rect}))))
      (let [no-caps (dissoc layer1-sink :capabilities)
            res (profile/gui-effect-coverage view no-caps #{:ui/rounded-rect})]
        (is (= :refused (:status res)))
        (is (= :effect-unsupported (:reason res)))))

    (testing "a sink without Layer 1 evidence keeps the features-only refuse policy"
      (let [features-only {:sink :display/min
                           :features #{:ui/isolation}
                           :output-spaces #{:linear-srgb}}
            res (profile/gui-effect-coverage view features-only #{:ui/backdrop :ui/isolation})]
        (is (= :refused (:status res)))
        (is (= :effect-unsupported (:reason res)))))

    (testing "an authorized derivation takes a fresh coverage check: carried items are released, the rest re-evaluated"
      (let [derive-view {:fallback {:default :refuse
                                    :ui/shadow [:derive :hash/no-shadow]}}
            ;; a bare sink: nothing but the derivation is covered
            bare {:sink :display/bare
                  :features #{}
                  :capabilities #{}
                  :combinations #{}
                  :output-spaces #{:linear-srgb}
                  :derivations #{:hash/no-shadow}}
            request #{:ui/isolation :ui/shadow :vector/rich-styling}
            ;; the shadow attribute alone causes the descriptor, and is the
            ;; node's only cause of isolation
            shadow-caused {:vector/rich-styling #{:ui/shadow}
                           :ui/isolation #{:ui/shadow}}
            downgrade [{:effect :ui/shadow :derive :hash/no-shadow}]]
        ;; without the node facts nothing is known to be released: fail closed
        (let [res (profile/gui-effect-coverage derive-view bare request)]
          (is (= :refused (:status res)))
          (is (= :mandatory-isolation-cannot-be-disabled (:reason res))))
        (let [res (profile/gui-effect-coverage derive-view bare request shadow-caused)]
          (is (= :approximate (:status res)))
          (is (= downgrade (:downgrade res))))
        ;; a carrier that is not derived by the sink releases nothing
        (let [res (profile/gui-effect-coverage derive-view
                                               (dissoc bare :derivations)
                                               request
                                               shadow-caused)]
          (is (= :refused (:status res)))
          (is (= :mandatory-isolation-cannot-be-disabled (:reason res))))
        ;; while another cause remains, isolation is judged against it alone:
        ;; the derived shadow no longer contributes its combination
        (let [with-opacity (conj request :opacity-group)
              covered (profile/gui-effect-coverage derive-view
                                                   (assoc bare :combinations #{:opacity-group})
                                                   with-opacity
                                                   {:vector/rich-styling #{:ui/shadow}})
              absent (profile/gui-effect-coverage derive-view
                                                  bare
                                                  with-opacity
                                                  {:vector/rich-styling #{:ui/shadow}})]
          (is (= :approximate (:status covered)))
          (is (= downgrade (:downgrade covered)))
          (is (= :refused (:status absent)))
          (is (= :mandatory-isolation-cannot-be-disabled (:reason absent))))
        ;; a Layer 2 vocabulary sink proving :ui/isolation: the descriptor is the
        ;; only item the shadow carried
        (let [l2 {:sink :wgpu/min
                  :features #{:ui/isolation}
                  :output-spaces #{:linear-srgb}
                  :derivations #{:hash/no-shadow}}]
          (is (= :refused (:status (profile/gui-effect-coverage derive-view l2 request))))
          (let [res (profile/gui-effect-coverage derive-view l2 request
                                                 {:vector/rich-styling #{:ui/shadow}})]
            (is (= :approximate (:status res)))
            (is (= downgrade (:downgrade res)))))))

    (testing "explicit :combinations evidence (including #{}) cannot be bypassed by :features"
      (let [bypassed {:sink :display/l1
                      :features #{:ui/isolation}
                      :capabilities #{}
                      :combinations #{:shadow}
                      :ordering #{:painter}
                      :output-spaces #{:linear-srgb}}
            exact (assoc bypassed :combinations #{:shadow :opacity-group})
            legacy {:sink :display/legacy
                    :features #{:ui/isolation}
                    :output-spaces #{:linear-srgb}}]
        ;; :ui/isolation in :features cannot satisfy :opacity-group when :combinations is supplied
        (let [res (profile/gui-effect-coverage view bypassed #{:ui/isolation :opacity-group})]
          (is (= :refused (:status res)))
          (is (= :mandatory-isolation-cannot-be-disabled (:reason res))))
        (let [res (profile/gui-effect-coverage view bypassed #{:opacity-group})]
          (is (= :refused (:status res)))
          (is (= :mandatory-isolation-cannot-be-disabled (:reason res))))
        ;; even a profile derivation rule cannot disable an isolation combination
        (let [rogue-view {:default-color-space :linear-srgb
                          :fallback {:default :refuse
                                     :opacity-group [:derive :hash/no-iso]}}
              rogue-sink (assoc bypassed :derivations #{:hash/no-iso})
              res (profile/gui-effect-coverage rogue-view rogue-sink #{:opacity-group})]
          (is (= :refused (:status res)))
          (is (= :mandatory-isolation-cannot-be-disabled (:reason res))))
        ;; exact combination membership covers it
        (is (= :covered (:status (profile/gui-effect-coverage
                                   view exact #{:ui/isolation :opacity-group}))))
        ;; legacy features-only sink (omitting :combinations) keeps the features path
        (is (= :covered (:status (profile/gui-effect-coverage
                                   view legacy #{:ui/isolation :opacity-group}))))
        ;; explicitly empty :combinations #{} refuses every combination-backed effect
        (let [empty-combs (assoc bypassed :features #{:ui/isolation :ui/shadow :ui/backdrop
                                                      :ui/blend :ui/masks}
                                 :combinations #{})]
          (doseq [req [#{:ui/isolation :opacity-group}
                       #{:ui/isolation :multiply}
                       #{:ui/isolation :isolation-root}
                       #{:ui/shadow}
                       #{:ui/backdrop}
                       #{:ui/masks}
                       #{:ui/blend :multiply}]]
            (is (= :refused (:status (profile/gui-effect-coverage view empty-combs req)))
                (str "explicit empty :combinations must refuse " req))))))

    (testing "clip combinations require exact membership independently of isolation"
      (let [empty-sink {:sink :display/empty
                        :features #{}
                        :capabilities #{}
                        :combinations #{}
                        :ordering #{:painter}
                        :output-spaces #{:linear-srgb}}
            iso-empty (assoc empty-sink :features #{:ui/isolation})
            clip-rect-sink (assoc empty-sink :combinations #{:clip-rect})
            clip-path-sink (assoc empty-sink :combinations #{:clip-path})
            legacy {:sink :display/legacy
                    :features #{:ui/isolation}
                    :output-spaces #{:linear-srgb}}]
        ;; empty combinations and isolation-only features both refuse :clip-rect
        (doseq [s [empty-sink iso-empty clip-path-sink]]
          (let [res (profile/gui-effect-coverage view s #{:clip-rect})]
            (is (= :refused (:status res)))
            (is (= :effect-unsupported (:reason res)))))
        ;; exact :clip-rect covers it even with empty :features and :capabilities
        (is (= :covered (:status (profile/gui-effect-coverage view clip-rect-sink #{:clip-rect}))))
        (is (= :covered (:status (profile/gui-effect-coverage view clip-path-sink #{:clip-path}))))
        ;; combined isolation + clip checks each combination independently
        (let [op-only (assoc empty-sink :combinations #{:opacity-group})
              both (assoc empty-sink :combinations #{:opacity-group :clip-rect})]
          (let [res (profile/gui-effect-coverage view op-only #{:ui/isolation :opacity-group :clip-rect})]
            (is (= :refused (:status res)))
            (is (= :effect-unsupported (:reason res))))
          (let [res (profile/gui-effect-coverage view clip-rect-sink #{:ui/isolation :opacity-group :clip-rect})]
            (is (= :refused (:status res)))
            (is (= :mandatory-isolation-cannot-be-disabled (:reason res))))
          (is (= :covered (:status (profile/gui-effect-coverage
                                     view both #{:ui/isolation :opacity-group :clip-rect})))))
        ;; legacy features-only sink omitting :combinations preserves baseline clip support
        (is (= :covered (:status (profile/gui-effect-coverage view legacy #{:clip-rect}))))))

    (testing "misplaced :capabilities entries cannot substitute for explicit :combinations (and vice versa)"
      (let [base {:sink :display/l1
                  :features #{:ui/isolation}
                  :capabilities #{}
                  :combinations #{}
                  :ordering #{:painter}
                  :output-spaces #{:linear-srgb}}]
        (doseq [combs [#{} #{:shadow}]]
          (let [misplaced-clip (assoc base :capabilities #{:clip-rect} :combinations combs)
                res (profile/gui-effect-coverage view misplaced-clip #{:clip-rect})]
            (is (= :refused (:status res)) (str "misplaced :clip-rect in :capabilities with combs " combs))
            (is (= :effect-unsupported (:reason res))))
          (let [misplaced-op (assoc base :capabilities #{:opacity-group :ui/isolation} :combinations combs)
                res (profile/gui-effect-coverage view misplaced-op #{:ui/isolation :opacity-group})]
            (is (= :refused (:status res)) (str "misplaced :opacity-group/:ui/isolation in :capabilities with combs " combs))
            (is (= :mandatory-isolation-cannot-be-disabled (:reason res)))))
        ;; reverse: semantic descriptor placed in :combinations cannot satisfy :vector/rich-styling
        (let [misplaced-desc (assoc base :features #{} :combinations #{:vector/rich-styling :shadow})
              res (profile/gui-effect-coverage view misplaced-desc #{:vector/rich-styling :ui/shadow})]
          (is (= :refused (:status res)))
          (is (= :effect-unsupported (:reason res))))))

    (testing "isolation with no Layer 1 combination cause (blur alone) honors :ui/isolation feature while actual combinations stay mandatory"
      (let [blur-sink {:sink :display/blur
                       :features #{:ui/blur :ui/isolation}
                       :capabilities #{}
                       :combinations #{}
                       :ordering #{:painter}
                       :output-spaces #{:linear-srgb}}
            no-iso-sink (update blur-sink :features disj :ui/isolation)
            op-blur-sink (assoc blur-sink :combinations #{:opacity-group})]
        (is (= :covered (:status (profile/gui-effect-coverage view blur-sink #{:ui/blur :ui/isolation}))))
        (let [res (profile/gui-effect-coverage view no-iso-sink #{:ui/blur :ui/isolation})]
          (is (= :refused (:status res)))
          (is (= :mandatory-isolation-cannot-be-disabled (:reason res))))
        ;; blur + opacity missing :opacity-group must still refuse despite :ui/isolation feature
        (let [res (profile/gui-effect-coverage view blur-sink #{:ui/blur :opacity-group :ui/isolation})]
          (is (= :refused (:status res)))
          (is (= :mandatory-isolation-cannot-be-disabled (:reason res))))
        (is (= :covered (:status (profile/gui-effect-coverage
                                   view op-blur-sink #{:ui/blur :opacity-group :ui/isolation}))))))

    (testing "legacy features-only shadow coverage works when shadow alone carries :vector/rich-styling, refusing explicit empty :capabilities or independent rich styling"
      (let [legacy-shadow {:sink :display/legacy-shadow
                           :features #{:ui/shadow :ui/isolation}
                           :output-spaces #{:linear-srgb}}
            req #{:vector/rich-styling :shadow :ui/isolation :ui/shadow}]
        (is (= :covered (:status (profile/gui-effect-coverage
                                   view legacy-shadow req {:vector/rich-styling #{:ui/shadow}}))))
        (is (= :refused (:status (profile/gui-effect-coverage
                                   view (assoc legacy-shadow :capabilities #{}) req {:vector/rich-styling #{:ui/shadow}}))))
        ;; malformed supplied :capabilities must never activate the legacy shadow exception
        (doseq [bad-caps [42 false {} nil :all]]
          (let [res (profile/gui-effect-coverage
                      view (assoc legacy-shadow :capabilities bad-caps) req {:vector/rich-styling #{:ui/shadow}})]
            (is (= :refused (:status res)) (str "malformed :capabilities " (pr-str bad-caps)))
            (is (= :effect-unsupported (:reason res)))))
        ;; malformed supplied :combinations must never activate the legacy shadow exception either
        (doseq [bad-combs [42 false {} nil :all]]
          (let [res (profile/gui-effect-coverage
                      view (assoc legacy-shadow :combinations bad-combs) req {:vector/rich-styling #{:ui/shadow}})]
            (is (= :refused (:status res)) (str "malformed :combinations " (pr-str bad-combs)))
            (is (= :mandatory-isolation-cannot-be-disabled (:reason res)))
            (is (= :refused (:status (profile/gui-effect-coverage
                                       view (assoc legacy-shadow :combinations bad-combs) #{:vector/rich-styling}))))))
        (is (= :refused (:status (profile/gui-effect-coverage
                                   view legacy-shadow req {}))))))

    (testing "descriptor and feature evidence stay distinct in both coverage paths while preserving :text/outlined dual role"
      (let [misplaced-desc (assoc layer1-sink
                                  :features #{:vector/rich-styling}
                                  :capabilities #{}
                                  :combinations #{})
            absent-desc (assoc layer1-sink
                               :features #{}
                               :capabilities #{}
                               :combinations #{})
            exact-desc (assoc layer1-sink
                              :features #{}
                              :capabilities #{:vector/rich-styling}
                              :combinations #{})
            misplaced-blur (assoc layer1-sink
                                  :features #{:ui/isolation}
                                  :capabilities #{:ui/blur}
                                  :combinations #{})
            exact-blur (assoc layer1-sink
                              :features #{:ui/isolation :ui/blur}
                              :capabilities #{}
                              :combinations #{})]
        ;; pure descriptors cannot be satisfied by :features (with or without :combinations)
        (doseq [s [misplaced-desc
                   absent-desc
                   {:sink :display/legacy-bad
                    :features #{:vector/rich-styling}
                    :output-spaces #{:linear-srgb}}]]
          (let [res (profile/gui-effect-coverage view s #{:vector/rich-styling})]
            (is (= :refused (:status res)))
            (is (= :effect-unsupported (:reason res)))))
        (is (= :covered (:status (profile/gui-effect-coverage view exact-desc #{:vector/rich-styling}))))
        ;; profile features (:ui/blur) cannot be satisfied by :capabilities (with or without :combinations)
        (doseq [s [misplaced-blur
                   (dissoc misplaced-blur :combinations)]]
          (let [res (profile/gui-effect-coverage view s #{:ui/isolation :ui/blur})]
            (is (= :refused (:status res)))
            (is (= :effect-unsupported (:reason res)))))
        (is (= :covered (:status (profile/gui-effect-coverage view exact-blur #{:ui/isolation :ui/blur}))))
        (doseq [combinations [{} {:combinations #{}} {:combinations nil}]]
          (testing (str "outlined text with " (pr-str combinations))
            (let [sink (merge (dissoc absent-desc :combinations) combinations)
                  coverage (fn [s] (profile/gui-effect-coverage view s #{:text/outlined}))]
              (doseq [field [:features :capabilities]]
                (is (= :covered (:status (coverage (assoc sink field #{:text/outlined}))))
                    (name field)))
              (let [missing (coverage sink)]
                (is (= :refused (:status missing)))
                (is (= :effect-unsupported (:reason missing)))))))))))
