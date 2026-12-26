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
