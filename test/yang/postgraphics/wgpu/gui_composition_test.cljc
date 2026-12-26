(ns yang.postgraphics.wgpu.gui-composition-test
  "P4-R4 (D3) WGPU UI-branch semantic effects lowering, CPU-oracle parity,
   software coverage parity, and v11 §9 Composition fixtures."
  (:require [clojure.test :refer [deftest is testing]]
            [dao.postgraphics.profile :as profile]
            [yang.postgraphics.software :as software]
            [yang.postgraphics.wgpu.scene :as m]
            [yang.postgraphics.wgpu.ui :as ui]))


(defn- near?
  [a b]
  (< (m/mabs (- (double a) (double b))) 1.0e-5))


(def ^:private full-sink
  {:sink :wgpu/ui
   :features #{:ui/rounded-rect :ui/shadow :ui/blend :ui/backdrop :ui/blur
               :ui/isolation :ui/masks :text/shaping :text/outlined
               :text/path-placement}
   :output-spaces #{:linear-srgb :display-p3 :srgb}})


(def ^:private base-prefix
  {:root :root/main
   :revision 1
   :view :view/left
   :generation 10
   :extent [240 160]
   :format :rgba8unorm
   :space :linear-srgb
   :samples 4
   :invertible? true})


;; Independent W3C Compositing & Blending Level 1 reference evaluator used to
;; verify lowered pass output without sharing profile/blend-pixel.
(defn- ref-blend-separable
  [mode cs cd]
  (case mode
    :source-over cs
    :multiply (* cs cd)
    :screen (+ cs cd (- (* cs cd)))
    :overlay (if (<= cd 0.5)
               (* 2.0 cs cd)
               (- 1.0 (* 2.0 (- 1.0 cs) (- 1.0 cd))))
    :darken (if (< cs cd) cs cd)
    :lighten (if (> cs cd) cs cd)))


(defn- ref-composite-straight
  [mode [sr sg sb sa] [dr dg db da]]
  (let [sa (double sa)
        da (double da)
        oa (+ sa (* da (- 1.0 sa)))]
    (if (<= oa 0.0)
      [0.0 0.0 0.0 0.0]
      (let [ch (fn [cs cd]
                 (let [b (ref-blend-separable mode (double cs) (double cd))
                       pre (+ (* (- 1.0 da) sa (double cs))
                              (* (- 1.0 sa) da (double cd))
                              (* sa da b))]
                   (/ pre oa)))]
        [(ch sr dr) (ch sg dg) (ch sb db) oa]))))


(defn- ref-point-in-rect?
  [[x y w h] [px py]]
  (and (<= (double x) (double px) (+ (double x) (double w)))
       (<= (double y) (double py) (+ (double y) (double h)))))


(defn- ref-unproject-2d
  [inv-m [sx sy]]
  (let [sx (double sx)
        sy (double sy)
        i2 (double (nth inv-m 2))
        i6 (double (nth inv-m 6))
        i10 (double (nth inv-m 10))
        i14 (double (nth inv-m 14))]
    (when (> (m/mabs i10) 1.0e-12)
      (let [sz (/ (- (+ (* i2 sx) (* i6 sy) i14)) i10)
            lx (+ (* (double (nth inv-m 0)) sx)
                  (* (double (nth inv-m 4)) sy)
                  (* (double (nth inv-m 8)) sz)
                  (double (nth inv-m 12)))
            ly (+ (* (double (nth inv-m 1)) sx)
                  (* (double (nth inv-m 5)) sy)
                  (* (double (nth inv-m 9)) sz)
                  (double (nth inv-m 13)))
            lw (+ (* (double (nth inv-m 3)) sx)
                  (* (double (nth inv-m 7)) sy)
                  (* (double (nth inv-m 11)) sz)
                  (double (nth inv-m 15)))]
        (when (> lw 1.0e-12)
          [(/ lx lw) (/ ly lw)])))))


(defn- ref-point-in-rounded-rect?
  [[x y w h] [tl tr br bl] [px py]]
  (let [x0 (double x)
        y0 (double y)
        x1 (+ x0 (double w))
        y1 (+ y0 (double h))
        px (double px)
        py (double py)
        tl (double tl)
        tr (double tr)
        br (double br)
        bl (double bl)
        outside-corner? (fn [cx cy r]
                          (and (pos? r)
                               (let [dx (- px cx)
                                     dy (- py cy)]
                                 (> (+ (* dx dx) (* dy dy))
                                    (* r r)))))]
    (and (ref-point-in-rect? [x y w h] [px py])
         (not (or (and (< px (+ x0 tl)) (< py (+ y0 tl))
                       (outside-corner? (+ x0 tl) (+ y0 tl) tl))
                  (and (> px (- x1 tr)) (< py (+ y0 tr))
                       (outside-corner? (- x1 tr) (+ y0 tr) tr))
                  (and (> px (- x1 br)) (> py (- y1 br))
                       (outside-corner? (- x1 br) (- y1 br) br))
                  (and (< px (+ x0 bl)) (> py (- y1 bl))
                       (outside-corner? (+ x0 bl) (- y1 bl) bl)))))))


(defn- ref-point-in-clip?
  [clip clip-bounds [px py]]
  (let [scissor (or (:scissor-bounds clip)
                    (when (= :rect (:kind clip)) (:bounds clip))
                    clip-bounds)
        in-bounds? (if scissor
                     (ref-point-in-rect? scissor [px py])
                     true)]
    (if-not in-bounds?
      false
      (let [in-self?
            (case (:kind clip)
              :rounded-rect
              (if (and (:inv-transform clip) (:local-rect clip) (:local-radii clip))
                (if-let [local-pt (ref-unproject-2d (:inv-transform clip) [px py])]
                  (ref-point-in-rounded-rect? (:local-rect clip) (:local-radii clip) local-pt)
                  false)
                (ref-point-in-rounded-rect? (:bounds clip) (:radii clip) [px py]))

              :rect
              (if (and (:inv-transform clip) (:local-rect clip))
                (if-let [local-pt (ref-unproject-2d (:inv-transform clip) [px py])]
                  (ref-point-in-rect? (:local-rect clip) local-pt)
                  false)
                (ref-point-in-rect? (:bounds clip) [px py]))

              true)]
        (and in-self?
             (if-let [parent (:parent-clip clip)]
               (ref-point-in-clip? parent nil [px py])
               true))))))


(defn- ref-solve-radial-t
  [[fx fy] [cx cy] radius px py]
  (let [r (double radius)]
    (if (<= r 1.0e-12)
      1.0
      (let [vx (- (double px) (double fx))
            vy (- (double py) (double fy))
            c (+ (* vx vx) (* vy vy))]
        (if (<= c 1.0e-24)
          0.0
          (let [dx (- (double cx) (double fx))
                dy (- (double cy) (double fy))
                a (- (+ (* dx dx) (* dy dy)) (* r r))
                b (+ (* vx dx) (* vy dy))]
            (cond
              (<= (m/mabs a) 1.0e-12)
              (if (> b 1.0e-12) (/ c (* 2.0 b)) 1.0)

              (neg? a)
              (let [disc (max 0.0 (- (* b b) (* a c)))]
                (/ (- b (m/msqrt disc)) a))

              :else
              (let [disc (- (* b b) (* a c))]
                (if (neg? disc)
                  1.0
                  (let [s (m/msqrt disc)
                        t1 (/ (+ b s) a)
                        t2 (/ (- b s) a)]
                    (cond
                      (>= t1 0.0) t1
                      (>= t2 0.0) t2
                      :else 1.0)))))))))))


(defn- ref-sample-gradient-plan
  [{:keys [kind from to local-from local-to center local-center focal local-focal
           radius local-radius inv-transform stops interpolation-space source-space
           space premultiplied?]} [px py]]
  (let [local-pt (when inv-transform
                   (ref-unproject-2d inv-transform [px py]))
        [sx sy] (if inv-transform
                  (or local-pt [0.0 0.0])
                  [(double px) (double py)])
        t (if (and inv-transform (nil? local-pt))
            0.0
            (case kind
              :linear
              (let [[x0 y0] (if inv-transform (or local-from from) from)
                    [x1 y1] (if inv-transform (or local-to to) to)
                    dx (- (double x1) (double x0))
                    dy (- (double y1) (double y0))
                    len2 (+ (* dx dx) (* dy dy))]
                (if (<= len2 1.0e-12)
                  0.0
                  (/ (+ (* (- sx (double x0)) dx) (* (- sy (double y0)) dy)) len2)))
              :radial
              (let [c (if inv-transform (or local-center center) center)
                    f (if inv-transform (or local-focal local-center focal center) (or focal center))
                    r (if inv-transform (or local-radius radius) radius)]
                (ref-solve-radial-t f c r sx sy))))
        tc (max 0.0 (min 1.0 t))
        n (count stops)
        raw (cond
              (= 1 n) (second (first stops))
              (<= tc (double (first (first stops)))) (second (first stops))
              (>= tc (double (first (peek stops)))) (second (peek stops))
              :else
              (loop [i 0]
                (let [[t0 c0] (nth stops i)
                      [t1 c1] (nth stops (inc i))]
                  (if (or (<= tc (double t1)) (= (inc i) (dec n)))
                    (let [span (- (double t1) (double t0))
                          f (if (<= span 1.0e-12) 1.0 (/ (- tc (double t0)) span))
                          omf (- 1.0 f)
                          [r0 g0 b0 a0] c0
                          [r1 g1 b1 a1] c1]
                      (if premultiplied?
                        (let [pa (+ (* (double a0) omf) (* (double a1) f))]
                          (if (<= pa 1.0e-12)
                            [0.0 0.0 0.0 0.0]
                            [(/ (+ (* (double r0) (double a0) omf) (* (double r1) (double a1) f)) pa)
                             (/ (+ (* (double g0) (double a0) omf) (* (double g1) (double a1) f)) pa)
                             (/ (+ (* (double b0) (double a0) omf) (* (double b1) (double a1) f)) pa)
                             pa]))
                        [(+ (* (double r0) omf) (* (double r1) f))
                         (+ (* (double g0) omf) (* (double g1) f))
                         (+ (* (double b0) omf) (* (double b1) f))
                         (+ (* (double a0) omf) (* (double a1) f))]))
                    (recur (inc i))))))
        interp-space (or interpolation-space source-space space :linear-srgb)
        target-space (or space interp-space)]
    (if (= interp-space target-space)
      raw
      (or (profile/convert-color raw interp-space target-space) raw))))


(defn- ref-vertices-bbox
  [vs]
  (when (seq vs)
    (let [xs (map #(double (nth % 0)) vs)
          ys (map #(double (nth % 1)) vs)
          x0 (apply min xs)
          y0 (apply min ys)
          x1 (apply max xs)
          y1 (apply max ys)]
      [x0 y0 (- x1 x0) (- y1 y0)])))


(defn- ref-core-triangles
  [vs]
  (let [n (count vs)]
    (loop [i 0
           out []]
      (if (> (+ i 3) n)
        out
        (let [a (nth vs i)
              b (nth vs (+ i 1))
              c (nth vs (+ i 2))]
          (if (and (pos? (double (nth a 11)))
                   (pos? (double (nth b 11)))
                   (pos? (double (nth c 11))))
            (recur (+ i 3)
                   (conj out [(double (nth a 0)) (double (nth a 1))
                              (double (nth b 0)) (double (nth b 1))
                              (double (nth c 0)) (double (nth c 1))]))
            (recur (+ i 3) out)))))))


(defn- ref-point-in-triangles?
  [tris [px py]]
  (let [px (double px)
        py (double py)
        eps 1.0e-9]
    (boolean
      (some (fn [[ax ay bx by cx cy]]
              (let [d1 (- (* (- px bx) (- ay by)) (* (- ax bx) (- py by)))
                    d2 (- (* (- px cx) (- by cy)) (* (- bx cx) (- py cy)))
                    d3 (- (* (- px ax) (- cy ay)) (* (- cx ax) (- py ay)))
                    has-neg (or (< d1 (- eps)) (< d2 (- eps)) (< d3 (- eps)))
                    has-pos (or (> d1 eps) (> d2 eps) (> d3 eps))]
                (not (and has-neg has-pos))))
            tris))))


(defn- ref-convolve-indicator
  "2D separable discrete convolution of `indicator-fn` (`[x y] -> 0.0|1.0`) with
   the lowered 1D Gaussian kernel `{:weights :radius}` at `[px py]`."
  [blur indicator-fn [px py]]
  (let [ws (:weights blur)
        r (long (or (:radius blur) (quot (dec (count ws)) 2)))
        px (double px)
        py (double py)]
    (loop [dy (- r)
           acc 0.0]
      (if (> dy r)
        acc
        (let [wy (double (nth ws (+ dy r)))
              row-sum (loop [dx (- r)
                             racc 0.0]
                        (if (> dx r)
                          racc
                          (let [wx (double (nth ws (+ dx r)))]
                            (recur (inc dx)
                                   (+ racc (* wx (double (indicator-fn [(+ px dx) (+ py dy)]))))))))]
          (recur (inc dy) (+ acc (* wy row-sum))))))))


(defn- ref-convolve-backdrop
  "2D separable discrete Gaussian convolution of `bg-field` (`[x y] -> rgba`)
   using the lowered 1D kernel `{:weights :radius}` in premultiplied RGBA."
  [blur bg-field [px py]]
  (let [ws (:weights blur)
        r (long (or (:radius blur) (quot (dec (count ws)) 2)))
        px (double px)
        py (double py)]
    (loop [dy (- r)
           pr 0.0 pg 0.0 pb 0.0 pa 0.0]
      (if (> dy r)
        (if (<= pa 1.0e-12)
          [0.0 0.0 0.0 0.0]
          [(/ pr pa) (/ pg pa) (/ pb pa) pa])
        (let [wy (double (nth ws (+ dy r)))
              [rr rg rb ra]
              (loop [dx (- r)
                     xr 0.0 xg 0.0 xb 0.0 xa 0.0]
                (if (> dx r)
                  [xr xg xb xa]
                  (let [wx (double (nth ws (+ dx r)))
                        [sr sg sb sa] (bg-field [(+ px dx) (+ py dy)])
                        sa (double sa)]
                    (recur (inc dx)
                           (+ xr (* wx (double sr) sa))
                           (+ xg (* wx (double sg) sa))
                           (+ xb (* wx (double sb) sa))
                           (+ xa (* wx sa))))))]
          (recur (inc dy)
                 (+ pr (* wy rr))
                 (+ pg (* wy rg))
                 (+ pb (* wy rb))
                 (+ pa (* wy ra))))))))


(defn- ref-mask-alpha
  [mask group-m pt]
  (cond
    (nil? mask) 1.0
    (and (map? mask) (number? (:alpha mask))) (double (:alpha mask))
    (and (vector? mask) (= :rect (first mask)))
    (let [[x y w h] (second mask)
          aff (m/matrix4->affine (or group-m (m/identity-mat4)))
          [tx0 ty0] (m/transform-point aff [(double x) (double y)])
          [tx1 ty1] (m/transform-point aff [(+ (double x) (double w))
                                            (+ (double y) (double h))])]
      (if (ref-point-in-rect? [(min tx0 tx1) (min ty0 ty1)
                               (m/mabs (- tx1 tx0)) (m/mabs (- ty1 ty0))]
                              pt)
        1.0
        0.0))
    :else 1.0))


(defn- eval-lowered-tree
  "Evaluate actual lowered pass commands produced by `ui/lower-ui-node` at a
   pixel `pt` (default `[5.0 5.0]`) using the independent W3C reference
   compositor. `bg` may be a constant straight RGBA `[r g b a]` or a spatially
   varying field `(fn [[x y]] [r g b a])`. Evaluates clips (rect and
   rounded-rect with separate scissor/geometry bounds), masks, focal radial and
   linear gradient plans, true 2D Gaussian convolution for backdrop and shadows,
   inner-shadow inverted-shape + interior clip geometry, and blend modes."
  ([lowered bg]
   (eval-lowered-tree lowered bg [5.0 5.0]))
  ([lowered bg pt]
   (let [bg-field (if (fn? bg) bg (constantly bg))
         bg-rgba (bg-field pt)]
     (if-not (ref-point-in-clip? (:clip lowered) (:clip-bounds lowered) pt)
       bg-rgba
       (case (:op/kind lowered)
         :vector/shape
         (let [mode (get-in lowered [:blend :mode] :source-over)]
           (reduce
             (fn [acc pass]
               (case (:phase pass)
                 :backdrop
                 (let [bnds (get-in pass [:plan :prefix-plan :bounds])
                       blur (get-in pass [:plan :blur])]
                   (if (and bnds (ref-point-in-rect? bnds pt))
                     (ref-convolve-backdrop blur bg-field pt)
                     acc))

                 :drop-shadow
                 (let [plan (:plan pass)
                       vs (:vertices plan)
                       sbbox (ref-vertices-bbox vs)
                       blur (:blur plan)
                       rad (double (or (:radius blur) 0))]
                   (if (and sbbox
                            (let [[bx by bw bh] sbbox]
                              (ref-point-in-rect? [(- bx rad) (- by rad)
                                                   (+ bw (* 2.0 rad)) (+ bh (* 2.0 rad))]
                                                  pt)))
                     (let [tris (ref-core-triangles vs)
                           cov (ref-convolve-indicator
                                 blur
                                 (fn [p] (if (ref-point-in-triangles? tris p) 1.0 0.0))
                                 pt)]
                       (if (pos? cov)
                         (let [[sr sg sb sa] (:color plan)]
                           (ref-composite-straight :source-over [sr sg sb (* (double sa) cov)] acc))
                         acc))
                     acc))

                 (:fill :stroke)
                 (let [vs (:vertices pass)
                       fbbox (ref-vertices-bbox vs)]
                   (if (and fbbox (ref-point-in-rect? fbbox pt)
                            (or (empty? (ref-core-triangles vs))
                                (ref-point-in-triangles? (ref-core-triangles vs) pt)))
                     (let [rgba (if-let [gp (:gradient-plan pass)]
                                  (ref-sample-gradient-plan gp pt)
                                  (or (:color pass)
                                      (let [v (first vs)]
                                        [(nth v 8) (nth v 9) (nth v 10) (nth v 11)])))]
                       (ref-composite-straight mode rgba acc))
                     acc))

                 :inner-shadow
                 (let [plan (:plan pass)
                       clip-tris (ref-core-triangles (:clip-vertices plan))]
                   (if (and (seq clip-tris) (ref-point-in-triangles? clip-tris pt))
                     (let [shadow-tris (ref-core-triangles (:vertices plan))
                           blur (:blur plan)
                           ;; Inner shadow blurs the INVERTED offset/spread shape
                           ;; and clips the result to the source interior.
                           cov (ref-convolve-indicator
                                 blur
                                 (fn [p] (if (ref-point-in-triangles? shadow-tris p) 0.0 1.0))
                                 pt)]
                       (if (pos? cov)
                         (let [[sr sg sb sa] (:color plan)]
                           (ref-composite-straight :source-over [sr sg sb (* (double sa) cov)] acc))
                         acc))
                     acc))

                 acc))
             bg-rgba
             (:passes lowered)))

         :ui/group
         (let [isolated? (:isolated? lowered)
               opacity (double (get lowered :opacity 1.0))
               mask-a (ref-mask-alpha (:mask lowered) (:transform-matrix lowered) pt)
               mode (get-in lowered [:blend :mode] :source-over)
               step-field (fn [acc-field child]
                            (fn [p] (eval-lowered-tree child acc-field p)))]
           (if isolated?
             (let [group-field (reduce step-field
                                       (constantly [0.0 0.0 0.0 0.0])
                                       (:children lowered))
                   [gr gg gb ga] (group-field pt)]
               (ref-composite-straight mode [gr gg gb (* ga opacity mask-a)] bg-rgba))
             (let [out-field (reduce step-field bg-field (:children lowered))]
               (out-field pt))))

         bg-rgba)))))


(deftest fail-closed-capability-admission
  (let [rect-node {:id :r :op/kind :vector/shape :shape [:rect [0 0 10 10]] :fill [1 0 0 1]}
        group-node {:id :g :op/kind :ui/group :children [rect-node]}
        portal-node {:id :p :op/kind :view/portal :root :root/a :camera :cam/a :extent [64 64]}
        meta-node {:id :m :op/kind :meta/region :rect [0 0 10 10]}]
    (testing "missing sink evidence is refused across all lowering entry points"
      (doseq [node [rect-node group-node portal-node meta-node]]
        (let [res (ui/lower-ui-node node {})]
          (is (= :refused (:status res)))
          (is (= :missing-sink-evidence (:reason res)))))
      (is (= :missing-sink-evidence (:reason (ui/lower-blend rect-node {}))))
      (is (= :missing-sink-evidence
             (:reason (ui/lower-shadow (assoc rect-node :shadow {:kind :drop :offset [0 2] :blur 4 :color [0 0 0 0.5]}) {}))))
      (is (= :missing-sink-evidence
             (:reason (ui/lower-backdrop (assoc rect-node :backdrop {:blur 4}) {:prefix base-prefix})))))

    (testing "required profile features, non-nil :features, and profile output-space compatibility cannot be bypassed"
      (let [nil-features (ui/lower-ui-node rect-node
                                           {:sink {:sink :wgpu/min
                                                   :features nil
                                                   :output-spaces #{:linear-srgb}}})
            nil-features-meta (ui/lower-ui-node meta-node
                                                {:sink {:sink :wgpu/min
                                                        :features nil
                                                        :output-spaces #{:linear-srgb}}})
            missing-req (ui/lower-ui-node rect-node
                                          {:sink {:sink :wgpu/min
                                                  :features #{:ui/isolation}
                                                  :output-spaces #{:linear-srgb}}
                                           :profile-view {:features {:ui/masks :required}
                                                          :default-color-space :linear-srgb
                                                          :fallback {:default :refuse}}})
            profile-space-bypass (ui/lower-ui-node rect-node
                                                   {:sink {:sink :wgpu/min
                                                           :features #{:ui/isolation}
                                                           :output-spaces #{:linear-srgb}}
                                                    :profile-view {:default-color-space :display-p3
                                                                   :fallback {:default :refuse}}
                                                    :space :linear-srgb})
            bad-space (ui/lower-ui-node rect-node
                                        {:sink {:sink :wgpu/min
                                                :features #{:ui/isolation}
                                                :output-spaces #{:linear-srgb}}
                                         :space :display-p3})
            no-spaces (ui/lower-ui-node rect-node
                                        {:sink {:sink :wgpu/min
                                                :features #{:ui/isolation}}})]
        (is (= :refused (:status nil-features)))
        (is (= :missing-sink-evidence (:reason nil-features)))
        (is (= :refused (:status nil-features-meta)))
        (is (= :missing-sink-evidence (:reason nil-features-meta)))
        (is (= :refused (:status missing-req)))
        (is (= :missing-required-support (:reason missing-req)))
        (is (= :refused (:status profile-space-bypass)))
        (is (= :output-space-unsupported (:reason profile-space-bypass)))
        (is (= :refused (:status bad-space)))
        (is (= :output-space-unsupported (:reason bad-space)))
        (is (= :refused (:status no-spaces)))
        (is (= :missing-sink-evidence (:reason no-spaces)))))))


(deftest rounded-rect-lowering-and-coverage
  (let [vs (ui/rounded-rect-vertices [10 10 80 40] 12 (m/identity-mat4)
                                     {:fill [1 1 1 1]})]
    (is (seq vs))
    (is (zero? (mod (count vs) 3)))
    ;; Zero-radius falls back cleanly to plain rect triangulation
    (let [sharp (ui/rounded-rect-vertices [10 10 80 40] 0 (m/identity-mat4) {:fill [1 1 1 1]})]
      (is (seq sharp)))
    ;; Oversized radii proportionally clamp instead of producing self-intersections
    (let [pill (ui/rounded-rect-vertices [0 0 40 20] [50 50 50 50] (m/identity-mat4)
                                         {:fill [1 0 0 1] :stroke {:width 2 :color [0 0 0 1]}})]
      (is (seq pill)))
    ;; Degenerate rect rejected
    (is (thrown? #?(:cljd Object :cljs :default :clj Exception)
          (ui/rounded-rect-subpath [0 0 0 20] 4 (m/identity-mat4))))))


(deftest drop-and-inner-shadow-lowering-and-refusal
  (let [drop-node {:id :card-drop
                   :op/kind :vector/shape
                   :shape [:rounded-rect [20 20 120 60] 12]
                   :fill [0.2 0.3 0.8 1.0]
                   :shadow {:kind :drop :offset [0 4] :blur 8 :spread 2 :color [0 0 0 0.35]}}
        inner-node {:id :card-inner
                    :op/kind :vector/shape
                    :shape [:rounded-rect [20 20 120 60] 12]
                    :fill [0.2 0.3 0.8 1.0]
                    :shadow {:kind :inner :offset [2 2] :blur 6 :spread 1 :color [0 0 0 0.4]}}
        ctx {:sink full-sink :space :linear-srgb :isolation-root :root/main}]
    (testing "drop shadow lowers behind source with Gaussian kernel and mandatory isolation"
      (let [res (ui/lower-ui-node drop-node ctx)]
        (is (= :ok (:status res)))
        (is (= [:drop-shadow :fill] (mapv :phase (:passes res))))
        (let [plan (:plan (first (:passes res)))]
          (is (= :drop (:shadow-kind plan)))
          (is (= :behind-source (:placement plan)))
          (is (true? (:mandatory-isolation? plan)))
          (is (= :transparent-exterior (:edge-policy plan)))
          (is (seq (:vertices plan)))
          (is (near? 1.0 (reduce + 0.0 (get-in plan [:blur :weights])))))))

    (testing "inner shadow lowers inside source with interior clip vertices"
      (let [res (ui/lower-ui-node inner-node ctx)]
        (is (= :ok (:status res)))
        (is (= [:fill :inner-shadow] (mapv :phase (:passes res))))
        (let [plan (:plan (second (:passes res)))]
          (is (= :inner (:shadow-kind plan)))
          (is (= :inside-source (:placement plan)))
          (is (seq (:clip-vertices plan))))))

    (testing "refuses unsupported shadow by default; approximates only with authorized derivation"
      (let [min-sink {:sink :wgpu/min
                      :features #{:ui/rounded-rect :ui/isolation}
                      :output-spaces #{:linear-srgb}}
            refused (ui/lower-ui-node drop-node {:sink min-sink})
            auth-ctx {:sink (assoc min-sink :derivations #{:hash/no-shadow})
                      :profile-view {:fallback {:default :refuse
                                                :ui/shadow [:derive :hash/no-shadow]}}}
            approx (ui/lower-ui-node drop-node auth-ctx)]
        (is (= :refused (:status refused)))
        (is (= :approximate (:status approx)))
        (is (= [{:effect :ui/shadow :derive :hash/no-shadow}] (:downgrade approx)))))

    (testing "mandatory isolation cannot be disabled on shadowed node"
      (let [bad (assoc drop-node :isolated? false)
            res (ui/lower-ui-node bad ctx)]
        (is (= :refused (:status res)))
        (is (= :mandatory-isolation-cannot-be-disabled (:reason res)))))

    (testing "oversized finite blur sigma is refused with typed error without allocation"
      (let [huge (assoc-in drop-node [:shadow :blur] 1.0e8)
            res (ui/lower-ui-node huge ctx)]
        (is (= :refused (:status res)))
        (is (= :blur-sigma-exceeds-limit (:reason res)))))))


(deftest paint-completeness-and-color-space-conversion
  (let [ctx {:sink full-sink :space :linear-srgb :isolation-root :root/main}]
    (testing "v11 §3.1 linear gradient fill produces a lowered fill pass with interpolated vertices"
      (let [panel {:id :panel
                   :op/kind :vector/shape
                   :shape [:rounded-rect [0 0 240 96] 16]
                   :fill {:kind :linear
                          :from [0 0]
                          :to [240 96]
                          :space :linear-srgb
                          :stops [[0 [0.1 0.2 0.5 0.8]] [1 [0.2 0.5 0.7 0.9]]]}}
            res (ui/lower-ui-node panel ctx)
            fill-pass (first (filter #(= :fill (:phase %)) (:passes res)))]
        (is (= :ok (:status res)))
        (is (some? fill-pass))
        (is (= :linear (:paint-kind fill-pass)))
        (is (= :linear-srgb (:space fill-pass)))
        (is (= 2 (count (get-in fill-pass [:gradient :stops]))))
        (is (= :per-fragment (get-in fill-pass [:gradient-plan :evaluation])))
        (is (seq (:vertices fill-pass)))))

    (testing "centered red-to-blue radial gradient evaluates interior colors accurately and preserves AA vertex coverage"
      (let [radial-rect {:id :rad
                         :op/kind :vector/shape
                         :shape [:rect [0 0 100 100]]
                         :fill {:kind :radial
                                :center [50 50]
                                :radius 50
                                :space :linear-srgb
                                :stops [[0.0 [1.0 0.0 0.0 1.0]]
                                        [1.0 [0.0 0.0 1.0 1.0]]]}}
            res (ui/lower-ui-node radial-rect ctx)
            fill-pass (first (filter #(= :fill (:phase %)) (:passes res)))
            center-px (eval-lowered-tree res [0.0 0.0 0.0 0.0] [50.0 50.0])
            mid-px (eval-lowered-tree res [0.0 0.0 0.0 0.0] [75.0 50.0])
            edge-px (eval-lowered-tree res [0.0 0.0 0.0 0.0] [99.0 50.0])
            fringe-alphas (filterv #(zero? (double (nth % 11))) (:vertices fill-pass))
            core-alphas (filterv #(pos? (double (nth % 11))) (:vertices fill-pass))]
        (is (= :ok (:status res)))
        (is (= :per-fragment (get-in fill-pass [:gradient-plan :evaluation])))
        (is (= [50.0 50.0] (get-in fill-pass [:gradient-plan :center])))
        (is (= [50.0 50.0] (get-in fill-pass [:gradient-plan :focal])))
        (is (near? 50.0 (get-in fill-pass [:gradient-plan :radius])))
        ;; Interior center is pure red, midpoint is purple, outer edge is nearly pure blue
        (is (every? true? (map near? [1.0 0.0 0.0 1.0] center-px)))
        (is (every? true? (map near? [0.5 0.0 0.5 1.0] mid-px)))
        (is (< (nth edge-px 0) 0.05))
        (is (> (nth edge-px 2) 0.95))
        ;; AA fringe vertices keep 0.0 coverage alpha (never overwritten to 1.0)
        (is (seq fringe-alphas))
        (is (seq core-alphas))))

    (testing "off-center focal radial gradient evaluates exact start stop at focal point"
      (let [focal-rect {:id :focal-rad
                        :op/kind :vector/shape
                        :shape [:rect [-10 -10 120 120]]
                        :fill {:kind :radial
                               :center [50 50]
                               :focal [25 50]
                               :radius 50
                               :space :linear-srgb
                               :stops [[0.0 [1.0 0.0 0.0 1.0]]
                                       [1.0 [0.0 0.0 1.0 1.0]]]}}
            res (ui/lower-ui-node focal-rect ctx)
            focal-px (eval-lowered-tree res [0.0 0.0 0.0 0.0] [25.0 50.0])
            center-px (eval-lowered-tree res [0.0 0.0 0.0 0.0] [50.0 50.0])
            left-edge-px (eval-lowered-tree res [0.0 0.0 0.0 0.0] [0.0 50.0])
            right-edge-px (eval-lowered-tree res [0.0 0.0 0.0 0.0] [100.0 50.0])
            ;; Also check ui/lower-ui-node vertex sampling directly at focal point
            focal-corner-rect {:id :focal-vtx
                               :op/kind :vector/shape
                               :shape [:rect [25 50 50 50]]
                               :fill {:kind :radial
                                      :center [50 50]
                                      :focal [25 50]
                                      :radius 50
                                      :space :linear-srgb
                                      :stops [[0.0 [1.0 0.0 0.0 1.0]]
                                              [1.0 [0.0 0.0 1.0 1.0]]]}}
            vtx-res (ui/lower-ui-node focal-corner-rect ctx)
            focal-vtx (first (filter (fn [v]
                                       (and (near? 25.0 (nth v 0))
                                            (near? 50.0 (nth v 1))
                                            (pos? (double (nth v 11)))))
                                     (:vertices (first (:passes vtx-res)))))]
        (is (= :ok (:status res)))
        ;; At focal point (25, 50), t = 0.0 -> exact start-stop red [1 0 0 1]
        (is (every? true? (map near? [1.0 0.0 0.0 1.0] focal-px)))
        ;; At center (50, 50), t = 1/3 -> [2/3 0 1/3 1]
        (is (every? true? (map near? [(/ 2.0 3.0) 0.0 (/ 1.0 3.0) 1.0] center-px)))
        ;; At outer circle edges (0, 50) and (100, 50), t = 1.0 -> pure blue [0 0 1 1]
        (is (every? true? (map near? [0.0 0.0 1.0 1.0] left-edge-px)))
        (is (every? true? (map near? [0.0 0.0 1.0 1.0] right-edge-px)))
        ;; Lowered vertex at focal point (25, 50) also samples exact red [1 0 0 1]
        (is (some? focal-vtx))
        (is (near? 1.0 (nth focal-vtx 8)))
        (is (near? 0.0 (nth focal-vtx 9)))
        (is (near? 0.0 (nth focal-vtx 10)))))

    (testing "encoded sRGB colors convert explicitly into linear-srgb working space"
      (let [srgb-shape {:id :srgb-card
                        :op/kind :vector/shape
                        :shape [:rect [0 0 20 20]]
                        :fill [:encoded :srgb [0.5 0.5 0.5 0.75]]}
            res (ui/lower-ui-node srgb-shape ctx)
            fill-pass (first (:passes res))
            v0 (first (:vertices fill-pass))]
        (is (= :ok (:status res)))
        (is (= :srgb (:source-space fill-pass)))
        (is (= :linear-srgb (:space fill-pass)))
        (is (near? 0.21404114 (nth (:color fill-pass) 0)))
        (is (near? 0.21404114 (nth v0 8)))
        (is (near? 0.75 (nth v0 11)))))

    (testing "untagged colors resolve against profile default color space before converting to override :space"
      (let [override-ctx {:sink full-sink
                          :profile-view {:default-color-space :srgb
                                         :fallback {:default :refuse}}
                          :space :linear-srgb
                          :isolation-root :root/main}
            untagged-shape {:id :untagged-srgb
                            :op/kind :vector/shape
                            :shape [:rect [0 0 20 20]]
                            :fill [0.5 0.5 0.5 1.0]
                            :stroke {:width 2.0 :color [0.5 0.5 0.5 1.0]}
                            :shadow {:kind :drop :offset [0 2] :blur 2 :color [0.5 0.5 0.5 0.5]}}
            res (ui/lower-ui-node untagged-shape override-ctx)
            shadow-pass (first (filter #(= :drop-shadow (:phase %)) (:passes res)))
            fill-pass (first (filter #(= :fill (:phase %)) (:passes res)))
            stroke-pass (first (filter #(= :stroke (:phase %)) (:passes res)))]
        (is (= :ok (:status res)))
        (is (= :srgb (:source-space fill-pass)))
        (is (= :linear-srgb (:space fill-pass)))
        (is (near? 0.21404114 (nth (:color fill-pass) 0)))
        (is (= :srgb (:source-space stroke-pass)))
        (is (near? 0.21404114 (nth (:color stroke-pass) 0)))
        (is (= :srgb (get-in shadow-pass [:plan :source-space])))
        (is (near? 0.21404114 (nth (get-in shadow-pass [:plan :color]) 0)))))

    (testing "gradient interpolation occurs in declared interpolation color space before converting to working space"
      (let [srgb-grad-shape {:id :srgb-bw-grad
                             :op/kind :vector/shape
                             :shape [:rect [0 0 100 20]]
                             :fill {:kind :linear
                                    :from [0 0]
                                    :to [100 0]
                                    :space :srgb
                                    :stops [[0.0 [0.0 0.0 0.0 1.0]]
                                            [1.0 [1.0 1.0 1.0 1.0]]]}}
            explicit-interp-shape (assoc-in srgb-grad-shape [:fill :interpolation-space] :srgb)
            linear-grad-shape (assoc-in srgb-grad-shape [:fill :space] :linear-srgb)
            ;; Shape whose left edge is at x=50 (t=0.5) so vertex sampling also hits exact midpoint
            srgb-mid-vtx-shape {:id :srgb-mid-vtx
                                :op/kind :vector/shape
                                :shape [:rect [50 0 50 20]]
                                :fill {:kind :linear
                                       :from [0 0]
                                       :to [100 0]
                                       :interpolation-space :srgb
                                       :stops [[0.0 [0.0 0.0 0.0 1.0]]
                                               [1.0 [1.0 1.0 1.0 1.0]]]}}
            srgb-res (ui/lower-ui-node srgb-grad-shape ctx)
            explicit-res (ui/lower-ui-node explicit-interp-shape ctx)
            linear-res (ui/lower-ui-node linear-grad-shape ctx)
            vtx-res (ui/lower-ui-node srgb-mid-vtx-shape ctx)
            srgb-mid (eval-lowered-tree srgb-res [0.0 0.0 0.0 0.0] [50.0 10.0])
            explicit-mid (eval-lowered-tree explicit-res [0.0 0.0 0.0 0.0] [50.0 10.0])
            linear-mid (eval-lowered-tree linear-res [0.0 0.0 0.0 0.0] [50.0 10.0])
            mid-vtx (first (filter (fn [v]
                                     (and (near? 50.0 (nth v 0))
                                          (near? 0.0 (nth v 1))
                                          (pos? (double (nth v 11)))))
                                   (:vertices (first (:passes vtx-res)))))]
        (is (= :ok (:status srgb-res)))
        (is (= :srgb (get-in srgb-res [:passes 0 :gradient :interpolation-space])))
        (is (= :linear-srgb (get-in srgb-res [:passes 0 :gradient :space])))
        ;; sRGB midpoint 0.5 converted to linear-srgb is 0.21404114 (NOT 0.5)
        (is (near? 0.21404114 (nth srgb-mid 0)))
        (is (near? 0.21404114 (nth srgb-mid 1)))
        (is (near? 0.21404114 (nth srgb-mid 2)))
        (is (near? 0.21404114 (nth explicit-mid 0)))
        ;; Linear-sRGB gradient midpoint remains 0.5
        (is (near? 0.5 (nth linear-mid 0)))
        ;; Vertex-sampled gradient midpoint also matches srgb->linear(0.5)
        (is (some? mid-vtx))
        (is (near? 0.21404114 (nth mid-vtx 8)))))

    (testing "unsupported paint is refused rather than silently dropped"
      (let [bad-fill {:id :conic
                      :op/kind :vector/shape
                      :shape [:rect [0 0 20 20]]
                      :fill {:kind :conic :center [10 10] :stops [[0 [1 0 0 1]] [1 [0 0 1 1]]]}}
            res (ui/lower-ui-node bad-fill ctx)]
        (is (= :refused (:status res)))
        (is (= :unsupported-paint (:reason res)))))))


(deftest named-space-blends-and-cpu-oracle-parity
  (let [ctx {:sink full-sink :space :linear-srgb :isolation-root :root/main}]
    (doseq [mode [:normal :source-over :multiply :screen :overlay :darken :lighten]]
      (let [node {:id :b :op/kind :vector/shape :shape [:rect [0 0 20 20]]
                  :fill [0.5 0.5 0.5 1.0] :blend mode}
            res (ui/lower-ui-node node ctx)]
        (is (= :ok (:status res)))
        (is (= (profile/canonical-blend-mode mode) (get-in res [:blend :mode])))
        (is (= :linear-srgb (get-in res [:blend :space])))
        (is (= (not= :source-over (profile/canonical-blend-mode mode))
               (get-in res [:blend :requires-isolation?])))))

    (testing "unsupported blend mode refuses when no authorized derivation exists"
      (let [bad-node {:id :bad :op/kind :vector/shape :shape [:rect [0 0 10 10]]
                      :fill [1 1 1 1] :blend :color-burn}
            res (ui/lower-ui-node bad-node ctx)]
        (is (= :refused (:status res)))))

    (testing "non-isolated group does not double-composite destination (transparent child over alpha 0.5 stays 0.5)"
      (let [bg [0.2 0.4 0.6 0.5]
            oracle-out (ui/composite-oracle [{:isolated? false
                                              :children [{:rgba [0.0 0.0 0.0 0.0]}]}]
                                            bg)
            lowered (ui/lower-ui-node {:id :pass-through
                                       :op/kind :ui/group
                                       :children [{:id :clear
                                                   :op/kind :vector/shape
                                                   :shape [:rect [0 0 10 10]]
                                                   :fill [0.0 0.0 0.0 0.0]}]}
                                      ctx)
            ref-out (eval-lowered-tree lowered bg)]
        (is (= :ok (:status lowered)))
        (is (false? (:isolated? lowered)))
        (is (every? true? (map near? bg oracle-out)))
        (is (every? true? (map near? bg ref-out)))))

    (testing "actual lowered pass output matches independent W3C reference and composite-oracle"
      (let [bg [0.4 0.5 0.6 0.8]
            scene {:id :root-g
                   :op/kind :ui/group
                   :opacity 0.6
                   :blend :multiply
                   :children [{:id :c1
                               :op/kind :vector/shape
                               :shape [:rect [0 0 20 20]]
                               :fill [0.5 0.8 0.2 0.5]
                               :blend :source-over}
                              {:id :c2
                               :op/kind :vector/shape
                               :shape [:rect [0 0 20 20]]
                               :fill [0.9 0.2 0.4 0.4]
                               :blend :screen}]}
            lowered (ui/lower-ui-node scene ctx)
            lowered-eval (eval-lowered-tree lowered bg)
            oracle-eval (ui/composite-oracle
                          [{:isolated? true
                            :opacity 0.6
                            :blend :multiply
                            :children [{:rgba [0.5 0.8 0.2 0.5] :blend :source-over}
                                       {:rgba [0.9 0.2 0.4 0.4] :blend :screen}]}]
                          bg)]
        (is (= :ok (:status lowered)))
        (is (every? true? (map near? lowered-eval oracle-eval)))))))


(deftest styled-runs-lowering-and-shaper-refusal
  (let [para {:id :label
              :op/kind :text/paragraph
              :path {:segments [[:move 20 64] [:quad 120 4 220 64]] :offset 0}
              :runs [{:text "Lưu " :font :font/ui :size 22 :weight 600 :features {:liga true}}
                     {:text "hồ sơ" :font :font/ui :size 22 :italic? true :color [0.9 0.9 1.0 1.0]}]
              :language "vi"
              :fill [1 1 1 1]
              :outline {:width 1.25 :color [0 0 0 1]}}
        pinned-shaped {:shaper-id :harfbuzz/pinned-8.3
                       :bidi {:base-direction :ltr :runs [{:start 0 :end 9 :level 0}]}
                       :features {:liga true :kern true}
                       :ligatures [{:logical-start 4 :logical-end 6 :glyph-id 412}]
                       :glyphs [{:glyph-id 101 :cluster 0 :run-index 0 :x-advance 12.0}
                                {:glyph-id 102 :cluster 1 :run-index 0 :x-advance 11.5}
                                {:glyph-id 103 :cluster 2 :run-index 0 :x-advance 11.0}
                                {:glyph-id 32 :cluster 3 :run-index 0 :x-advance 6.0}
                                {:glyph-id 412 :cluster 4 :run-index 1 :x-advance 18.0}
                                {:glyph-id 32 :cluster 6 :run-index 1 :x-advance 6.0}
                                {:glyph-id 201 :cluster 7 :run-index 1 :x-advance 10.0}
                                {:glyph-id 202 :cluster 8 :run-index 1 :x-advance 11.0}]
                       :clusters [{:logical-start 0 :logical-end 1 :x 0.0 :advance 12.0}
                                  {:logical-start 1 :logical-end 2 :x 12.0 :advance 11.5}
                                  {:logical-start 2 :logical-end 3 :x 23.5 :advance 11.0}
                                  {:logical-start 3 :logical-end 4 :x 34.5 :advance 6.0}
                                  {:logical-start 4 :logical-end 6 :x 40.5 :advance 18.0}
                                  {:logical-start 6 :logical-end 7 :x 58.5 :advance 6.0}
                                  {:logical-start 7 :logical-end 8 :x 64.5 :advance 10.0}
                                  {:logical-start 8 :logical-end 9 :x 74.5 :advance 11.0}]
                       :caret-stops [{:logical-index 0 :x 0.0 :y 64.0}
                                     {:logical-index 1 :x 12.0 :y 64.0}
                                     {:logical-index 4 :x 40.5 :y 64.0}
                                     {:logical-index 6 :x 58.5 :y 64.0}
                                     {:logical-index 9 :x 85.5 :y 64.0}]}]
    (testing "missing shaping evidence refuses rather than fabricating advances"
      (let [res (ui/lower-ui-node para {:sink full-sink :origin [20 64]})]
        (is (= :refused (:status res)))
        (is (= :missing-shaper (:reason res))))
      (let [no-shaper (ui/lower-ui-node para {:sink full-sink :shaper :missing})]
        (is (= :refused (:status no-shaper)))
        (is (= :missing-shaper (:reason no-shaper)))))

    (testing "malformed shaping evidence and callback shapers are refused without throwing"
      (let [bad (ui/lower-ui-node para {:sink full-sink
                                        :shaped {:glyphs (:glyphs pinned-shaped)}})
            called? (atom false)
            cb-res (ui/lower-ui-node para {:sink full-sink
                                           :shaper (fn [_ _]
                                                     (reset! called? true)
                                                     pinned-shaped)})
            one-char {:id :one
                      :op/kind :text/paragraph
                      :runs [{:text "A" :font :font/ui :size 16}]}
            bad-cluster (ui/lower-ui-node one-char
                                          {:sink full-sink
                                           :shaped {:shaper-id :hb/v8
                                                    :glyphs [{:glyph-id 1 :cluster 99 :run-index 0 :x-advance 8.0}]
                                                    :clusters [{:logical-start 0 :logical-end 1 :x 0.0 :advance 8.0}]
                                                    :caret-stops [{:logical-index 0 :x 0.0 :y 0.0}]}})
            bad-run-hi (ui/lower-ui-node one-char
                                         {:sink full-sink
                                          :shaped {:shaper-id :hb/v8
                                                   :glyphs [{:glyph-id 1 :cluster 0 :run-index 99 :x-advance 8.0}]
                                                   :clusters [{:logical-start 0 :logical-end 1 :x 0.0 :advance 8.0}]
                                                   :caret-stops [{:logical-index 0 :x 0.0 :y 0.0}]}})
            bad-run-neg (ui/lower-ui-node one-char
                                          {:sink full-sink
                                           :shaped {:shaper-id :hb/v8
                                                    :glyphs [{:glyph-id 1 :cluster 0 :run-index -1 :x-advance 8.0}]
                                                    :clusters [{:logical-start 0 :logical-end 1 :x 0.0 :advance 8.0}]
                                                    :caret-stops [{:logical-index 0 :x 0.0 :y 0.0}]}})
            bad-run-key (ui/lower-ui-node one-char
                                          {:sink full-sink
                                           :shaped {:shaper-id :hb/v8
                                                    :glyphs [{:glyph-id 1 :cluster 0 :run -1 :x-advance 8.0}]
                                                    :clusters [{:logical-start 0 :logical-end 1 :x 0.0 :advance 8.0}]
                                                    :caret-stops [{:logical-index 0 :x 0.0 :y 0.0}]}})
            bad-caret (ui/lower-ui-node one-char
                                        {:sink full-sink
                                         :shaped {:shaper-id :hb/v8
                                                  :glyphs [{:glyph-id 1 :cluster 0 :run-index 0 :x-advance 8.0}]
                                                  :clusters [{:logical-start 0 :logical-end 1 :x 0.0 :advance 8.0}]
                                                  :caret-stops [{:logical-index 100 :x 0.0 :y 0.0}]}})
            no-shaper-id (ui/lower-ui-node one-char
                                           {:sink full-sink
                                            :shaped {:glyphs [{:glyph-id 1 :cluster 0 :run-index 0 :x-advance 8.0}]
                                                     :clusters [{:logical-start 0 :logical-end 1 :x 0.0 :advance 8.0}]
                                                     :caret-stops [{:logical-index 0 :x 0.0 :y 0.0}]}})
            non-map-glyph (ui/lower-ui-node one-char
                                            {:sink full-sink
                                             :shaped {:shaper-id :hb/v8
                                                      :glyphs [42]
                                                      :clusters [{:logical-start 0 :logical-end 1 :x 0.0 :advance 8.0}]
                                                      :caret-stops [{:logical-index 0 :x 0.0 :y 0.0}]}})
            non-map-cluster (ui/lower-ui-node one-char
                                              {:sink full-sink
                                               :shaped {:shaper-id :hb/v8
                                                        :glyphs [{:glyph-id 1 :cluster 0 :run-index 0 :x-advance 8.0}]
                                                        :clusters [42]
                                                        :caret-stops [{:logical-index 0 :x 0.0 :y 0.0}]}})
            non-map-caret (ui/lower-ui-node one-char
                                            {:sink full-sink
                                             :shaped {:shaper-id :hb/v8
                                                      :glyphs [{:glyph-id 1 :cluster 0 :run-index 0 :x-advance 8.0}]
                                                      :clusters [{:logical-start 0 :logical-end 1 :x 0.0 :advance 8.0}]
                                                      :caret-stops [42]}})
            non-map-lig (ui/lower-ui-node one-char
                                          {:sink full-sink
                                           :shaped {:shaper-id :hb/v8
                                                    :glyphs [{:glyph-id 1 :cluster 0 :run-index 0 :x-advance 8.0}]
                                                    :clusters [{:logical-start 0 :logical-end 1 :x 0.0 :advance 8.0}]
                                                    :caret-stops [{:logical-index 0 :x 0.0 :y 0.0}]
                                                    :ligatures [42]}})]
        (is (= :refused (:status bad)))
        (is (= :invalid-shaping-evidence (:reason bad)))
        (is (false? @called?))
        (is (= :refused (:status cb-res)))
        (is (= :invalid-shaping-evidence (:reason cb-res)))
        (doseq [r [bad-cluster bad-run-hi bad-run-neg bad-run-key bad-caret no-shaper-id
                   non-map-glyph non-map-cluster non-map-caret non-map-lig]]
          (is (= :refused (:status r)))
          (is (= :invalid-shaping-evidence (:reason r))))))

    (testing "pinned shaping result preserves bidi, ligatures, features, clusters, caret-stops, and path placement"
      (let [res (ui/lower-ui-node para {:sink full-sink :origin [20 64] :shaped pinned-shaped})]
        (is (= :ok (:status res)))
        (is (= :styled-runs (:kind res)))
        (is (= 2 (count (:runs res))))
        (is (= 9 (:logical-length res)))
        (is (= (:glyphs pinned-shaped) (:glyphs res)))
        (is (= (:clusters pinned-shaped) (:clusters res)))
        (is (= (:caret-stops pinned-shaped) (:caret-stops res)))
        (is (= (:bidi pinned-shaped) (:bidi res)))
        (is (= (:features pinned-shaped) (:features res)))
        (is (= (:ligatures pinned-shaped) (:ligatures res)))
        (is (some? (:path-placement res)))
        (is (= (count (:glyphs pinned-shaped))
               (count (get-in res [:path-placement :placements]))))
        (is (seq (:vertices res)))))))


(deftest backdrop-prefix-reuse-and-stale-prefix-negative-tests
  (let [node {:id :glass
              :op/kind :vector/shape
              :shape [:rounded-rect [10 10 100 80] 16]
              :backdrop {:blur 8}}
        ctx {:sink full-sink :prefix base-prefix :isolation-root :root/main :surface-extent [240 160]}
        first-res (ui/lower-backdrop node ctx)
        plan (:prefix-plan first-res)]
    (is (= :ok (:status first-res)))
    (is (false? (:reused? first-res)))
    (is (= [:resolve :snapshot :blur] (:steps plan)))
    (is (false? (:outside-root-bleed? first-res)))

    (testing "exact matching prefix reuses cached plan"
      (let [res (ui/lower-backdrop node (assoc ctx :cached-prefix-plan plan))]
        (is (= :ok (:status res)))
        (is (true? (:reused? res)))
        (is (= (:key plan) (:key (:prefix-plan res))))))

    (testing "prefix belonging to a different isolation root is refused as outside-root bleed"
      (let [bleed (ui/lower-backdrop node (assoc ctx :isolation-root :root/inner))]
        (is (= :refused (:status bleed)))
        (is (= :outside-root-bleed (:reason bleed)))))

    (testing "oversized backdrop blur sigma refuses with typed error"
      (let [huge (assoc node :backdrop {:blur 1.0e6})
            res (ui/lower-backdrop huge ctx)]
        (is (= :refused (:status res)))
        (is (= :blur-sigma-exceeds-limit (:reason res)))))

    (testing "projective backdrop capture uses near-plane clipped homogeneous projection and refuses singular matrices"
      (let [persp-mat (m/mat4 1.0 0.0 0.0 0.0
                              0.0 1.0 0.0 0.005
                              0.0 0.0 1.0 0.0
                              10.0 20.0 0.0 1.0)
            singular-mat [0 0 0 0, 0 0 0 0, 0 0 0 0, 0 0 0 1]
            persp-res (ui/lower-backdrop node (assoc ctx :model-m persp-mat))
            singular-res (ui/lower-backdrop node (assoc ctx :model-m singular-mat))]
        (is (= :ok (:status persp-res)))
        (let [[l t w h] (get-in persp-res [:prefix-plan :bounds])]
          (is (<= 0 l))
          (is (<= 0 t))
          (is (pos? w))
          (is (pos? h))
          (is (<= (+ l w) 240))
          (is (<= (+ t h) 160)))
        (is (= :refused (:status singular-res)))
        (is (= :singular-projective-clip (:reason singular-res)))))

    (testing "valid projective matrices lower cleanly through lower-ui-node for both backdrop shapes and rounded clips"
      (let [persp-mat (m/mat4 1.0 0.0 0.0 0.0
                              0.0 1.0 0.0 0.005
                              0.0 0.0 1.0 0.0
                              10.0 20.0 0.0 1.0)
            singular-mat [0 0 0 0, 0 0 0 0, 0 0 0 0, 0 0 0 1]
            backdrop-node-res (ui/lower-ui-node (assoc node :fill [1.0 1.0 1.0 0.25])
                                                (assoc ctx :model-m persp-mat))
            rounded-clip-group {:id :proj-rounded-group
                                :op/kind :ui/group
                                :transform [:matrix persp-mat]
                                :clip [:rounded-rect [0 0 100 80] 16]
                                :children [{:id :proj-child
                                            :op/kind :vector/shape
                                            :shape [:rounded-rect [10 10 80 60] 12]
                                            :backdrop {:blur 4}
                                            :fill [0.2 0.4 0.8 0.5]}]}
            rounded-clip-res (ui/lower-ui-node rounded-clip-group ctx)
            singular-shape-res (ui/lower-ui-node {:id :sing-shape
                                                  :op/kind :vector/shape
                                                  :shape [:rect [0 0 40 40]]
                                                  :fill [1 0 0 1]}
                                                 (assoc ctx :model-m singular-mat))
            singular-clip-res (ui/lower-ui-node (assoc rounded-clip-group :transform [:matrix singular-mat])
                                                ctx)]
        (is (= :ok (:status backdrop-node-res)))
        (is (= [:backdrop :fill] (mapv :phase (:passes backdrop-node-res))))
        (is (seq (get-in backdrop-node-res [:passes 1 :vertices])))
        (is (= :ok (:status rounded-clip-res)))
        (is (= :rounded-rect (get-in rounded-clip-res [:clip :kind])))
        (is (every? pos? (get-in rounded-clip-res [:clip :radii])))
        (is (= :ok (:status (first (:children rounded-clip-res)))))
        (is (= :refused (:status singular-shape-res)))
        (is (= :singular-projective-transform (:reason singular-shape-res)))
        (is (= :refused (:status singular-clip-res)))
        (is (= :singular-projective-clip (:reason singular-clip-res)))))

    (testing "stale revision, generation, root, view, or bounds invalidates and rejects when strict"
      (doseq [mutated [(assoc-in ctx [:prefix :revision] 2)
                       (assoc-in ctx [:prefix :generation] 11)
                       (-> ctx
                           (assoc-in [:prefix :root] :root/other)
                           (assoc :isolation-root :root/other))
                       (assoc-in ctx [:prefix :view] :view/right)
                       (assoc ctx :bounds [12 10 100 80])]]
        (let [invalidated (ui/lower-backdrop node (assoc mutated :cached-prefix-plan plan))
              rejected (ui/lower-backdrop node (assoc mutated
                                                      :cached-prefix-plan plan
                                                      :reject-stale-prefix? true))]
          (is (= :ok (:status invalidated)))
          (is (false? (:reused? invalidated)))
          (is (true? (:invalidated-stale? invalidated)))
          (is (not= (:key plan) (:key (:prefix-plan invalidated))))
          (is (= :refused (:status rejected)))
          (is (= :stale-prefix-snapshot (:reason rejected))))))))


(deftest group-composition-transforms-clips-blur-and-nested-prefix-revision
  (let [ctx {:sink full-sink :prefix base-prefix :surface-extent [240 160]}]
    (testing "group transform, clip bounds propagation, and layer blur plan are applied"
      (let [group {:id :card
                   :op/kind :ui/group
                   :transform [:translate 36 24]
                   :clip [:rect [0 0 100 80]]
                   :blur 6.0
                   :children [{:id :inner-panel
                               :op/kind :vector/shape
                               :shape [:rect [0 0 50 40]]
                               :fill [0.2 0.4 0.8 1.0]}]}
            res (ui/lower-ui-node group ctx)
            child (first (:children res))
            v0 (first (:vertices (first (:passes child))))]
        (is (= :ok (:status res)))
        (is (true? (:isolated? res)))
        (is (= [36 24 100 80] (:clip-bounds res)))
        (is (= [36 24 100 80] (:clip-bounds child)))
        (is (= :layer-blur (get-in res [:blur-plan :kind])))
        (is (true? (get-in res [:blur-plan :mandatory-isolation?])))
        (is (near? 1.0 (reduce + 0.0 (get-in res [:blur-plan :kernel :weights]))))
        ;; Child vertices are translated by (36, 24)
        (is (<= 36.0 (nth v0 0)))
        (is (<= 24.0 (nth v0 1)))))

    (testing "translated group transforms backdrop capture bounds into device space before intersecting clip"
      (let [group {:id :translated-glass
                   :op/kind :ui/group
                   :transform [:translate 50 20]
                   :clip [:rect [0 0 10 10]]
                   :children [{:id :pane
                               :op/kind :vector/shape
                               :shape [:rect [0 0 10 10]]
                               :backdrop {:blur 4}
                               :fill [1.0 1.0 1.0 0.25]}]}
            res (ui/lower-ui-node group (assoc ctx :isolation-root :root/main))
            child (first (:children res))
            capture-bounds (get-in child [:passes 0 :plan :prefix-plan :bounds])
            inside-px (eval-lowered-tree res [0.2 0.4 0.6 1.0] [55.0 25.0])
            outside-px (eval-lowered-tree res [0.2 0.4 0.6 1.0] [5.0 5.0])]
        (is (= :ok (:status res)))
        (is (= [50 20 10 10] capture-bounds))
        ;; Inside translated clip [50 20 10 10], translucent white fill blends over backdrop
        (is (near? 0.4 (nth inside-px 0)))
        ;; Outside translated clip, background is untouched
        (is (every? true? (map near? [0.2 0.4 0.6 1.0] outside-px)))))

    (testing "clips are preserved without :surface-extent and rounded clips retain their radii"
      (let [rect-group {:id :no-extent-rect
                        :op/kind :ui/group
                        :clip [:rect [10 15 40 30]]
                        :children [{:id :fill-child
                                    :op/kind :vector/shape
                                    :shape [:rect [0 0 100 100]]
                                    :fill [1.0 0.0 0.0 1.0]}]}
            rounded-group {:id :rounded-clip
                           :op/kind :ui/group
                           :clip [:rounded-rect [0 0 100 100] 20]
                           :children [{:id :fill-child
                                       :op/kind :vector/shape
                                       :shape [:rect [0 0 100 100]]
                                       :fill [0.0 1.0 0.0 1.0]}]}
            bad-clip {:id :bad-clip
                      :op/kind :ui/group
                      :clip [:circle [10 10] 5]
                      :children []}
            r-res (ui/lower-ui-node rect-group {:sink full-sink})
            rr-res (ui/lower-ui-node rounded-group {:sink full-sink})
            bad-res (ui/lower-ui-node bad-clip {:sink full-sink})]
        (is (= :ok (:status r-res)))
        (is (= [10 15 40 30] (:clip-bounds r-res)))
        (is (= :rect (get-in r-res [:clip :kind])))
        (is (= [10 15 40 30] (get-in r-res [:clip :bounds])))
        (is (= [10 15 40 30] (get-in r-res [:clip :scissor-bounds])))
        (is (= [10.0 15.0 40.0 30.0] (get-in r-res [:clip :local-rect])))
        (is (= (m/identity-mat4) (get-in r-res [:clip :inv-transform])))
        (is (= :ok (:status rr-res)))
        (is (= [0 0 100 100] (:clip-bounds rr-res)))
        (is (= :rounded-rect (get-in rr-res [:clip :kind])))
        (is (= [20.0 20.0 20.0 20.0] (get-in rr-res [:clip :radii])))
        ;; Independent evaluator clips corner pixel (1, 1) outside r=20 arc but covers center (50, 50)
        (is (every? true? (map near? [0.0 0.0 0.0 1.0]
                               (eval-lowered-tree rr-res [0.0 0.0 0.0 1.0] [1.0 1.0]))))
        (is (every? true? (map near? [0.0 1.0 0.0 1.0]
                               (eval-lowered-tree rr-res [0.0 0.0 0.0 1.0] [50.0 50.0]))))
        (is (= :refused (:status bad-res)))
        (is (= :unsupported-clip (:reason bad-res)))))

    (testing "rounded-rect clip preserves original geometry separately from surface-clamped scissor bounds"
      (let [shifted-rounded {:id :shifted-rr
                             :op/kind :ui/group
                             :clip [:rounded-rect [-20 0 100 100] 20]
                             :children [{:id :fill-child
                                         :op/kind :vector/shape
                                         :shape [:rect [0 0 100 100]]
                                         :fill [0.0 1.0 0.0 1.0]}]}
            res (ui/lower-ui-node shifted-rounded {:sink full-sink :surface-extent [240 160]})]
        (is (= :ok (:status res)))
        ;; Scissor bounds are clamped to surface [0 0 80 100], while geometry stays [-20 0 100 100]
        (is (= [0 0 80 100] (:clip-bounds res)))
        (is (= [0 0 80 100] (get-in res [:clip :scissor-bounds])))
        (is (= [-20 0 100 100] (get-in res [:clip :bounds])))
        ;; Pixel [1 1] is 21px right of the true left edge (-20), so it MUST remain covered (green)
        (is (every? true? (map near? [0.0 1.0 0.0 1.0]
                               (eval-lowered-tree res [0.0 0.0 0.0 0.0] [1.0 1.0]))))
        ;; Pixel [79 1] is inside the true top-right corner cutout (right edge = 80, r = 20) -> clipped
        (is (every? true? (map near? [0.0 0.0 0.0 0.0]
                               (eval-lowered-tree res [0.0 0.0 0.0 0.0] [79.0 1.0]))))))

    (testing "nested non-isolated groups propagate final prefix revision to following siblings"
      (let [scene {:id :iso-root
                   :op/kind :ui/group
                   :backdrop-root? true
                   :children [{:id :nested-pass-through
                               :op/kind :ui/group
                               :children [{:id :b1 :op/kind :vector/shape
                                           :shape [:rounded-rect [0 0 60 60] 4]
                                           :backdrop {:blur 4}
                                           :fill [1 1 1 0.2]}
                                          {:id :b2 :op/kind :vector/shape
                                           :shape [:rounded-rect [10 10 60 60] 4]
                                           :backdrop {:blur 4}
                                           :fill [1 1 1 0.2]}]}
                              {:id :b3-sibling :op/kind :vector/shape
                               :shape [:rounded-rect [20 20 60 60] 4]
                               :backdrop {:blur 4}
                               :fill [1 1 1 0.2]}]}
            res (ui/lower-ui-node scene ctx)
            [nested b3] (:children res)
            [b1 b2] (:children nested)
            k1 (get-in b1 [:passes 0 :plan :prefix-plan :key])
            k2 (get-in b2 [:passes 0 :plan :prefix-plan :key])
            k3 (get-in b3 [:passes 0 :plan :prefix-plan :key])]
        (is (= :ok (:status res)))
        (is (false? (:isolated? nested)))
        (is (= 0 (second k1)))
        (is (= 1 (second k2)))
        (is (= 2 (second k3)))
        (is (= 3 (count (set [k1 k2 k3]))))))))


(deftest composition-fixtures-v11-section-9
  (testing "nested masked opacity group over contrasting background (no outside-root bleed)"
    (let [isolated-out (ui/composite-oracle
                         [{:isolated? true
                           :opacity 0.5
                           :mask-alpha 0.5
                           :blend :source-over
                           :children [{:rgba [0.0 0.0 1.0 1.0]}
                                      {:rgba [0.0 1.0 0.0 1.0]}]}]
                         [1.0 0.0 0.0 1.0])
          group-node {:id :masked-group
                      :op/kind :ui/group
                      :opacity 0.5
                      :mask [:rect [0 0 100 100]]
                      :children [{:id :c1 :op/kind :vector/shape :shape [:rect [0 0 50 50]] :fill [0 0 1 1]}
                                 {:id :c2 :op/kind :vector/shape :shape [:rect [0 0 50 50]] :fill [0 1 0 1]}]}
          lowered (ui/lower-ui-node group-node {:sink full-sink :prefix base-prefix :surface-extent [240 160]})]
      (is (near? 0.75 (nth isolated-out 0)))
      (is (near? 0.25 (nth isolated-out 1)))
      (is (near? 0.0 (nth isolated-out 2)))
      (is (near? 1.0 (nth isolated-out 3)))
      (is (= :ok (:status lowered)))
      (is (true? (:isolated? lowered)))
      (is (= :masked-group (:isolation-root lowered)))
      (is (= [:c1 :c2] (mapv :id (:children lowered))))
      ;; Independent evaluator evaluates mask bounds: inside [0 0 100 100] blends green@0.5 over red;
      ;; outside mask leaves red background unchanged.
      (let [inside-px (eval-lowered-tree lowered [1.0 0.0 0.0 1.0] [25.0 25.0])
            outside-px (eval-lowered-tree lowered [1.0 0.0 0.0 1.0] [120.0 120.0])]
        (is (every? true? (map near? [0.5 0.5 0.0 1.0] inside-px)))
        (is (every? true? (map near? [1.0 0.0 0.0 1.0] outside-px))))))

  (testing "independent evaluator verifies Gaussian blur falloff and inner-shadow interior clip geometry"
    (let [ctx {:sink full-sink :space :linear-srgb :isolation-root :root/main}
          drop-card {:id :drop-card
                     :op/kind :vector/shape
                     :shape [:rect [10 10 40 40]]
                     :fill [0.0 0.0 1.0 1.0]
                     :shadow {:kind :drop :offset [20 0] :blur 4 :spread 0 :color [0.0 0.0 0.0 0.5]}}
          inner-card {:id :inner-card
                      :op/kind :vector/shape
                      :shape [:rect [10 10 40 40]]
                      :fill [1.0 1.0 1.0 1.0]
                      :shadow {:kind :inner :offset [0 0] :blur 4 :spread 0 :color [0.0 0.0 0.0 0.5]}}
          drop-res (ui/lower-ui-node drop-card ctx)
          inner-res (ui/lower-ui-node inner-card ctx)
          ;; Drop shadow rect is [30 10 40 40] with sigma=4 (radius=12):
          ;; At (55, 30) deep inside shadow-only region -> full shadow coverage (~0.5 gray)
          shadow-interior-px (eval-lowered-tree drop-res [1.0 1.0 1.0 1.0] [55.0 30.0])
          ;; At (70, 30) right on shadow right edge -> ~0.5 coverage -> gray ~0.75
          shadow-edge-px (eval-lowered-tree drop-res [1.0 1.0 1.0 1.0] [70.0 30.0])
          ;; At (74, 30) 1 sigma outside shadow rect -> partial Gaussian falloff (between edge and white)
          shadow-1sigma-px (eval-lowered-tree drop-res [1.0 1.0 1.0 1.0] [74.0 30.0])
          ;; At (90, 30) beyond 3*sigma -> pure white background
          shadow-far-px (eval-lowered-tree drop-res [1.0 1.0 1.0 1.0] [90.0 30.0])
          ;; Corrupting lowered Gaussian weights to uniform box weights produces measurably different falloff
          flat-weights (let [n (count (get-in drop-res [:passes 0 :plan :blur :weights]))]
                         (vec (repeat n (/ 1.0 (double n)))))
          drop-res-flat (assoc-in drop-res [:passes 0 :plan :blur :weights] flat-weights)
          shadow-1sigma-flat (eval-lowered-tree drop-res-flat [1.0 1.0 1.0 1.0] [74.0 30.0])
          ;; At (25, 25), opaque blue fill paints on top of drop shadow -> pure blue
          fill-over-shadow-px (eval-lowered-tree drop-res [1.0 1.0 1.0 1.0] [25.0 25.0])
          ;; Inner shadow on [10 10 40 40] with blur=4:
          ;; Deep center (30, 30) is >3*sigma from all edges -> pure white (no inner shadow)
          inner-center-px (eval-lowered-tree inner-res [0.0 0.0 0.0 1.0] [30.0 30.0])
          ;; Near inner left edge (11, 30) -> darkened by Gaussian bleed from inverted exterior
          inner-edge-px (eval-lowered-tree inner-res [0.0 0.0 0.0 1.0] [11.0 30.0])
          ;; Outside shape clip (5, 30) -> untouched black background
          inner-outside-px (eval-lowered-tree inner-res [0.0 0.0 0.0 1.0] [5.0 30.0])
          ;; Spatially varying backdrop blur verifies Gaussian kernel distribution vs uniform box
          step-bg (fn [[x _]] (if (< (double x) 50.0) [1.0 0.0 0.0 1.0] [0.0 0.0 1.0 1.0]))
          glass-node {:id :step-glass
                      :op/kind :vector/shape
                      :shape [:rect [20 20 60 60]]
                      :backdrop {:blur 4}}
          glass-res (ui/lower-ui-node glass-node {:sink full-sink
                                                  :prefix base-prefix
                                                  :isolation-root :root/main
                                                  :surface-extent [240 160]})
          glass-group-res (ui/lower-ui-node {:id :pass-through-wrap
                                             :op/kind :ui/group
                                             :children [glass-node]}
                                            {:sink full-sink
                                             :prefix base-prefix
                                             :isolation-root :root/main
                                             :surface-extent [240 160]})
          glass-gauss-px (eval-lowered-tree glass-res step-bg [46.0 50.0])
          glass-group-px (eval-lowered-tree glass-group-res step-bg [46.0 50.0])
          glass-flat-res (assoc-in glass-res [:passes 0 :plan :blur :weights] flat-weights)
          glass-flat-px (eval-lowered-tree glass-flat-res step-bg [46.0 50.0])]
      (is (< (nth shadow-interior-px 0) 0.52))
      (is (< (nth shadow-interior-px 0) (nth shadow-edge-px 0)))
      (is (< (nth shadow-edge-px 0) (nth shadow-1sigma-px 0)))
      (is (< (nth shadow-1sigma-px 0) 0.98))
      (is (every? true? (map near? [1.0 1.0 1.0 1.0] shadow-far-px)))
      (is (> (m/mabs (- (nth shadow-1sigma-px 0) (nth shadow-1sigma-flat 0))) 0.02))
      (is (every? true? (map near? [0.0 0.0 1.0 1.0] fill-over-shadow-px)))
      (is (every? true? (map near? [1.0 1.0 1.0 1.0] inner-center-px)))
      (is (< 0.5 (nth inner-edge-px 0) 0.9))
      (is (every? true? (map near? [0.0 0.0 0.0 1.0] inner-outside-px)))
      ;; Backdrop Gaussian blur at 1 sigma left of step edge is more red than flat box blur
      (is (> (nth glass-gauss-px 0) (+ (nth glass-flat-px 0) 0.1)))
      ;; Non-isolated pass-through group preserves spatial prefix information identically
      (is (false? (:isolated? glass-group-res)))
      (is (every? true? (map near? glass-gauss-px glass-group-px)))))

  (testing "moving projective clip clips against homogeneous near plane before dividing"
    (let [shifted (m/mat4-translation [15.0 20.0 0.0])
          ok-clip (ui/projective-clip-bounds [0 0 40 30] shifted [240 160])
          ;; Invertible projective matrix where w(x, y) = 0.01*y + 0.5:
          ;; y = -100 -> w = -0.5 (behind near plane); y = 100 -> w = 1.5 (in front).
          persp-mat (m/mat4 1.0 0.0 0.0 0.0
                            0.0 1.0 0.0 0.01
                            0.0 0.0 1.0 0.0
                            20.0 40.0 0.0 0.5)
          persp-clip (ui/projective-clip-bounds [0 -100 50 200] persp-mat [240 160])
          all-behind (ui/projective-clip-bounds [0 -200 50 50] persp-mat [240 160])
          singular-mat [0 0 0 0, 0 0 0 0, 0 0 0 0, 0 0 0 1]
          singular-res (ui/projective-clip-bounds [0 0 40 30] singular-mat [240 160])
          offscreen-res (ui/projective-clip-bounds [500 500 40 30] (m/identity-mat4) [240 160])]
      (is (= :ok (:status ok-clip)))
      (is (= [15 20 40 30] (:bounds ok-clip)))
      (is (= :ok (:status persp-clip)))
      (let [[l t w h] (:bounds persp-clip)]
        (is (<= 0 l))
        (is (<= 0 t))
        (is (pos? w))
        (is (pos? h))
        (is (<= (+ l w) 240))
        (is (<= (+ t h) 160)))
      (is (= :refused (:status all-behind)))
      (is (= :wrong-clip-extent (:reason all-behind)))
      (is (= :refused (:status singular-res)))
      (is (= :singular-projective-clip (:reason singular-res)))
      (is (= :refused (:status offscreen-res)))
      (is (= :wrong-clip-extent (:reason offscreen-res)))))

  (testing "overlapping transmission/backdrop advances prefix revision in paint order"
    (let [group {:id :stack
                 :op/kind :ui/group
                 :backdrop-root? true
                 :children [{:id :b1 :op/kind :vector/shape
                             :shape [:rounded-rect [0 0 80 80] 8]
                             :backdrop {:blur 4}
                             :fill [1 1 1 0.2]}
                            {:id :b2 :op/kind :vector/shape
                             :shape [:rounded-rect [20 20 80 80] 8]
                             :backdrop {:blur 6}
                             :fill [0.8 0.9 1.0 0.3]}]}
          res (ui/lower-ui-node group {:sink full-sink :prefix base-prefix :surface-extent [240 160]})
          [c1 c2] (:children res)
          k1 (get-in c1 [:passes 0 :plan :prefix-plan :key])
          k2 (get-in c2 [:passes 0 :plan :prefix-plan :key])]
      (is (= :ok (:status res)))
      (is (= :stack (first k1) (first k2)))
      ;; Revision strictly advances between overlapping siblings (0 -> 1)
      (is (= 0 (second k1)))
      (is (= 1 (second k2)))
      (is (not= k1 k2))))

  (testing "two portals + HUD prevent view aliasing and include content/prefix dependencies in isolation keys"
    (let [scene {:id :hud-root
                 :op/kind :ui/group
                 :children [{:id :portal-left :op/kind :view/portal
                             :root :root/hangar :camera :cam/left :extent [120 120] :content-revision 1}
                            {:id :portal-right :op/kind :view/portal
                             :root :root/hangar :camera :cam/right :extent [120 120] :content-revision 1}
                            {:id :hud-card :op/kind :vector/shape
                             :shape [:rounded-rect [10 10 100 30] 6]
                             :fill [0 0 0 0.7]}]}
          res1 (ui/lower-ui-node scene {:sink full-sink :prefix base-prefix :surface-extent [240 160]})
          res2 (ui/lower-ui-node (assoc-in scene [:children 0 :content-revision] 2)
                                 {:sink full-sink :prefix base-prefix :surface-extent [240 160]})
          res3 (ui/lower-ui-node scene {:sink full-sink
                                        :prefix (assoc base-prefix :revision 5)
                                        :surface-extent [240 160]})
          res4 (ui/lower-ui-node scene {:sink full-sink
                                        :prefix (assoc base-prefix :view :view/right)
                                        :surface-extent [240 160]})
          res5 (ui/lower-ui-node scene {:sink full-sink
                                        :prefix (assoc base-prefix :generation 99)
                                        :surface-extent [240 160]})
          [p1 p2 hud] (:children res1)
          p1-updated (first (:children res2))
          p1-shifted-prefix (first (:children res3))
          p1-shifted-view (first (:children res4))
          p1-shifted-gen (first (:children res5))]
      (is (= :ok (:status res1)))
      (is (= [:portal-left :portal-right :hud-card] (mapv :id (:children res1))))
      (is (= :vector/shape (:op/kind hud)))
      (is (not= (:isolation-key p1) (:isolation-key p2)))
      (is (not= (:isolation-key p1) (:isolation-key p1-updated)))
      (is (not= (:isolation-key p1) (:isolation-key p1-shifted-prefix)))
      (is (not= (:isolation-key p1) (:isolation-key p1-shifted-view)))
      (is (not= (:isolation-key p1) (:isolation-key p1-shifted-gen)))))

  (testing "software coverage parity: both software/project and wgpu/ui refuse unsupported effects"
    (let [world {:space {:color-space :linear-srgb}}
          shape-node {:id :s1 :op/kind :vector/shape
                      :shape [:rounded-rect [0 0 50 50] 8]
                      :shadow {:kind :drop :offset [0 4] :blur 6 :color [0 0 0 0.4]}
                      :fill [1 1 1 1]}
          sw-refused (software/project world {:occurrences [{:occurrence [:root :s1] :node shape-node}]
                                              :output-space :linear-srgb
                                              :max-ops 16
                                              :kinds #{:vector/shape :rounded-rect}
                                              :effects #{}})
          wgpu-refused (ui/lower-ui-node shape-node {:sink {:sink :wgpu/min
                                                            :features #{:ui/rounded-rect :ui/isolation}
                                                            :output-spaces #{:linear-srgb}}})]
      (is (= :refused (:status sw-refused)))
      (is (= :refused (:status wgpu-refused))))))


(deftest round-5-projective-and-gradient-regressions
  (testing "projective rounded-rect clip unprojects screen coordinates to local SDF without AABB bleed"
    (let [persp-mat (m/mat4 1.0 0.0 0.0 0.0
                            0.0 1.0 0.0 0.01
                            0.0 0.0 1.0 0.0
                            0.0 0.0 0.0 1.0)
          group {:id :proj-clip-group
                 :op/kind :ui/group
                 :transform [:matrix persp-mat]
                 :clip [:rounded-rect [0 0 100 80] 16]
                 :children [{:id :oversized-red
                             :op/kind :vector/shape
                             :shape [:rect [0 0 200 200]]
                             :fill [1.0 0.0 0.0 1.0]}]}
          res (ui/lower-ui-node group {:sink full-sink :space :linear-srgb :surface-extent [240 160]})
          clip (:clip res)]
      (is (= :ok (:status res)))
      (is (= :rounded-rect (:kind clip)))
      (is (= [0.0 0.0 100.0 80.0] (:local-rect clip)))
      (is (= [16.0 16.0 16.0 16.0] (:local-radii clip)))
      (is (vector? (:inv-transform clip)))
      (is (= 16 (count (:inv-transform clip))))
      ;; Pixel [85 30] is inside projected screen AABB [0 0 100 45], but unprojects
      ;; under w = 1 + 0.01y to local (121.43, 42.86), outside [0 0 100 80] -> clipped out!
      (is (every? true? (map near? [0.0 0.0 0.0 1.0]
                             (eval-lowered-tree res [0.0 0.0 0.0 1.0] [85.0 30.0]))))
      ;; Corner cutout: local (2, 2) -> screen (2/1.02, 2/1.02) is inside bbox but outside r=16 corner arc
      (is (every? true? (map near? [0.0 0.0 0.0 1.0]
                             (eval-lowered-tree res [0.0 0.0 0.0 1.0] [(/ 2.0 1.02) (/ 2.0 1.02)]))))
      ;; Interior pixel [50 20] -> local (62.5, 25.0), strictly inside rounded clip -> red
      (is (every? true? (map near? [1.0 0.0 0.0 1.0]
                             (eval-lowered-tree res [0.0 0.0 0.0 1.0] [50.0 20.0]))))))

  (testing "projective linear and radial gradients interpolate perspective-correctly in local space"
    (let [persp-mat (m/mat4 1.0 0.0 0.0 0.0
                            0.0 1.0 0.0 0.01
                            0.0 0.0 1.0 0.0
                            0.0 0.0 0.0 1.0)
          ctx {:sink full-sink :space :linear-srgb :model-m persp-mat}
          lin-node {:id :proj-lin-grad
                    :op/kind :vector/shape
                    :shape [:rect [0 0 100 100]]
                    :fill {:kind :linear
                           :from [0 0]
                           :to [0 100]
                           :space :linear-srgb
                           :stops [[0.0 [0.0 0.0 0.0 1.0]]
                                   [1.0 [1.0 1.0 1.0 1.0]]]}}
          rad-node {:id :proj-rad-grad
                    :op/kind :vector/shape
                    :shape [:rect [0 0 100 100]]
                    :fill {:kind :radial
                           :center [50 50]
                           :radius 50
                           :space :linear-srgb
                           :stops [[0.0 [1.0 0.0 0.0 1.0]]
                                   [1.0 [0.0 0.0 1.0 1.0]]]}}
          lin-res (ui/lower-ui-node lin-node ctx)
          rad-res (ui/lower-ui-node rad-node ctx)
          lin-gp (get-in lin-res [:passes 0 :gradient-plan])
          ;; Local midpoint (30, 50) projects under w=1+0.01y to screen (20, 33.333333)
          mid-px (eval-lowered-tree lin-res [0.0 0.0 0.0 0.0] [20.0 (/ 50.0 1.5)])
          core-vs (filterv #(pos? (double (nth % 11)))
                           (get-in lin-res [:passes 0 :vertices]))
          ;; Radial local center (50, 50) -> screen (33.333333, 33.333333) => pure red
          rad-center-px (eval-lowered-tree rad-res [0.0 0.0 0.0 0.0] [(/ 50.0 1.5) (/ 50.0 1.5)])
          ;; Radial local midpoint (50, 75) -> screen (50/1.75, 75/1.75) => [0.5 0 0.5 1]
          rad-mid-px (eval-lowered-tree rad-res [0.0 0.0 0.0 0.0] [(/ 50.0 1.75) (/ 75.0 1.75)])]
      (is (= :ok (:status lin-res)))
      (is (vector? (:inv-transform lin-gp)))
      (is (= [0.0 0.0] (:local-from lin-gp)))
      (is (= [0.0 100.0] (:local-to lin-gp)))
      ;; Projected local midpoint must evaluate to 0.5 (not 0.666667)
      (is (every? true? (map near? [0.5 0.5 0.5 1.0] mid-px)))
      ;; Every lowered core vertex color matches perspective-correct unprojected local t
      (is (seq core-vs))
      (doseq [v core-vs]
        (let [[_ ly] (ref-unproject-2d (:inv-transform lin-gp) [(nth v 0) (nth v 1)])
              expected-t (max 0.0 (min 1.0 (/ ly 100.0)))]
          (is (near? expected-t (nth v 8)))))
      (is (= :ok (:status rad-res)))
      (is (every? true? (map near? [1.0 0.0 0.0 1.0] rad-center-px)))
      (is (every? true? (map near? [0.5 0.0 0.5 1.0] rad-mid-px)))))

  (testing "untagged gradient stops resolve in profile/fill source space before converting to :interpolation-space"
    (let [ctx {:sink full-sink
               :profile-view {:default-color-space :linear-srgb
                              :fallback {:default :refuse}}
               :space :linear-srgb}
          const-gray-srgb-interp {:id :const-gray
                                  :op/kind :vector/shape
                                  :shape [:rect [0 0 100 20]]
                                  :fill {:kind :linear
                                         :from [0 0]
                                         :to [100 0]
                                         :interpolation-space :srgb
                                         :stops [[0.0 [0.5 0.5 0.5 1.0]]
                                                 [1.0 [0.5 0.5 0.5 1.0]]]}}
          res (ui/lower-ui-node const-gray-srgb-interp ctx)
          mid-px (eval-lowered-tree res [0.0 0.0 0.0 0.0] [50.0 10.0])
          vtx (first (filter #(pos? (double (nth % 11)))
                             (get-in res [:passes 0 :vertices])))]
      (is (= :ok (:status res)))
      (is (= :linear-srgb (get-in res [:passes 0 :gradient :source-space])))
      (is (= :srgb (get-in res [:passes 0 :gradient :interpolation-space])))
      (is (= :linear-srgb (get-in res [:passes 0 :gradient :space])))
      ;; Constant linear-sRGB gray [0.5 0.5 0.5 1.0] stays 0.5 (not 0.214041)
      (is (every? true? (map near? [0.5 0.5 0.5 1.0] mid-px)))
      (is (some? vtx))
      (is (near? 0.5 (nth vtx 8)))))

  (testing "fully behind-plane shapes and behind-plane glyphs return structured refusals"
    (let [persp-mat (m/mat4 1.0 0.0 0.0 0.0
                            0.0 1.0 0.0 0.01
                            0.0 0.0 1.0 0.0
                            0.0 0.0 0.0 1.0)
          ctx {:sink full-sink :space :linear-srgb :model-m persp-mat}
          behind-rect {:id :behind-rect
                       :op/kind :vector/shape
                       :shape [:rect [0 -200 50 50]]
                       :fill [1.0 0.0 0.0 1.0]}
          behind-rr {:id :behind-rr
                     :op/kind :vector/shape
                     :shape [:rounded-rect [0 -200 50 50] 8]
                     :fill [1.0 0.0 0.0 1.0]}
          behind-circle {:id :behind-circle
                         :op/kind :vector/shape
                         :shape [:circle [25 -200] 20]
                         :fill [1.0 0.0 0.0 1.0]}
          behind-path {:id :behind-path
                       :op/kind :vector/shape
                       :shape [:path [[:move-to 0 -200] [:line-to 50 -200] [:line-to 50 -150] [:close]]]
                       :fill [1.0 0.0 0.0 1.0]}
          behind-text {:id :behind-text
                       :op/kind :text/paragraph
                       :runs [{:text "A" :font :font/ui :size 16}]
                       :shaped {:shaper-id :hb/v8
                                :glyphs [{:glyph-id 1 :cluster 0 :run-index 0 :x-advance 10.0}]
                                :clusters [{:logical-start 0 :logical-end 1 :x 0.0 :advance 10.0}]
                                :caret-stops [{:logical-index 0 :x 0.0 :y 0.0}]}}]
      (doseq [node [behind-rect behind-rr behind-circle behind-path]]
        (let [res (ui/lower-ui-node node ctx)]
          (is (= :refused (:status res)))
          (is (= :clipped-behind-near-plane (:reason res)))))
      (let [text-res (ui/lower-ui-node behind-text (assoc ctx :origin [0 -200]))]
        (is (= :refused (:status text-res)))
        (is (= :clipped-behind-near-plane (:reason text-res)))))))


(deftest round-6-affine-shear-and-open-path-regressions
  (testing "affine shear and rotation clips match equivalent homogeneous matrices without AABB bleed"
    (let [shear-mat (m/mat4 1.0 0.0 0.0 0.0
                            1.0 1.0 0.0 0.0
                            0.0 0.0 1.0 0.0
                            0.0 0.0 0.0 1.0)
          equiv-shear (mapv #(* 2.0 %) shear-mat)
          rot-mat (m/mat4-rotation-z (/ m/PI 4.0))
          equiv-rot (mapv #(* 2.0 %) rot-mat)
          mk-group (fn [mat clip-desc]
                     {:id :shear-clip-group
                      :op/kind :ui/group
                      :transform [:matrix mat]
                      :clip clip-desc
                      :children [{:id :oversized-red
                                  :op/kind :vector/shape
                                  :shape [:rect [-200 -200 400 400]]
                                  :fill [1.0 0.0 0.0 1.0]}]})
          ctx {:sink full-sink :space :linear-srgb :surface-extent [240 160]}
          shear-rect-res (ui/lower-ui-node (mk-group shear-mat [:rect [0 0 100 80]]) ctx)
          homog-rect-res (ui/lower-ui-node (mk-group equiv-shear [:rect [0 0 100 80]]) ctx)
          shear-rr-res (ui/lower-ui-node (mk-group shear-mat [:rounded-rect [0 0 100 80] 16]) ctx)
          homog-rr-res (ui/lower-ui-node (mk-group equiv-shear [:rounded-rect [0 0 100 80] 16]) ctx)
          rot-rect-res (ui/lower-ui-node (mk-group rot-mat [:rect [0 0 100 80]]) ctx)
          homog-rot-res (ui/lower-ui-node (mk-group equiv-rot [:rect [0 0 100 80]]) ctx)]
      (is (true? (m/matrix4-affine? shear-mat)))
      (is (false? (m/matrix4-affine? equiv-shear)))
      (is (= :ok (:status shear-rect-res)))
      (is (= :ok (:status homog-rect-res)))
      (is (vector? (get-in shear-rect-res [:clip :inv-transform])))
      (is (= [0.0 0.0 100.0 80.0] (get-in shear-rect-res [:clip :local-rect])))
      ;; Pixel [150 20] is inside sheared screen AABB [0 0 180 80], but unprojects to
      ;; local (130, 20) outside [0 0 100 80] -> clipped out identically in both!
      (is (every? true? (map near? [0.0 0.0 0.0 1.0]
                             (eval-lowered-tree shear-rect-res [0.0 0.0 0.0 1.0] [150.0 20.0]))))
      (is (every? true? (map near? [0.0 0.0 0.0 1.0]
                             (eval-lowered-tree homog-rect-res [0.0 0.0 0.0 1.0] [150.0 20.0]))))
      (is (every? true? (map near? [0.0 0.0 0.0 1.0]
                             (eval-lowered-tree shear-rr-res [0.0 0.0 0.0 1.0] [150.0 20.0]))))
      (is (every? true? (map near? [0.0 0.0 0.0 1.0]
                             (eval-lowered-tree homog-rr-res [0.0 0.0 0.0 1.0] [150.0 20.0]))))
      ;; Interior pixel [60 20] -> local (40, 20) inside clip -> red identically in both
      (is (every? true? (map near? [1.0 0.0 0.0 1.0]
                             (eval-lowered-tree shear-rect-res [0.0 0.0 0.0 1.0] [60.0 20.0]))))
      (is (every? true? (map near? [1.0 0.0 0.0 1.0]
                             (eval-lowered-tree homog-rect-res [0.0 0.0 0.0 1.0] [60.0 20.0]))))
      ;; Rotated rect: pixel [60 10] is inside screen AABB but outside rotated rect -> clipped in both
      (is (every? true? (map near? [0.0 0.0 0.0 1.0]
                             (eval-lowered-tree rot-rect-res [0.0 0.0 0.0 1.0] [60.0 10.0]))))
      (is (every? true? (map near? [0.0 0.0 0.0 1.0]
                             (eval-lowered-tree homog-rot-res [0.0 0.0 0.0 1.0] [60.0 10.0]))))))

  (testing "affine shear gradients evaluate identically to equivalent homogeneous matrices"
    (let [shear-mat (m/mat4 1.0 0.5 0.0 0.0
                            0.0 1.0 0.0 0.0
                            0.0 0.0 1.0 0.0
                            0.0 0.0 0.0 1.0)
          equiv-shear (mapv #(* 2.0 %) shear-mat)
          lin-node {:id :shear-lin-grad
                    :op/kind :vector/shape
                    :shape [:rect [0 0 100 100]]
                    :fill {:kind :linear
                           :from [0 0]
                           :to [0 100]
                           :space :linear-srgb
                           :stops [[0.0 [0.0 0.0 0.0 1.0]]
                                   [1.0 [1.0 1.0 1.0 1.0]]]}}
          rad-node {:id :shear-rad-grad
                    :op/kind :vector/shape
                    :shape [:rect [0 0 100 100]]
                    :fill {:kind :radial
                           :center [50 50]
                           :radius 50
                           :space :linear-srgb
                           :stops [[0.0 [1.0 0.0 0.0 1.0]]
                                   [1.0 [0.0 0.0 1.0 1.0]]]}}
          shear-lin (ui/lower-ui-node lin-node {:sink full-sink :space :linear-srgb :model-m shear-mat})
          homog-lin (ui/lower-ui-node lin-node {:sink full-sink :space :linear-srgb :model-m equiv-shear})
          shear-rad (ui/lower-ui-node rad-node {:sink full-sink :space :linear-srgb :model-m shear-mat})
          homog-rad (ui/lower-ui-node rad-node {:sink full-sink :space :linear-srgb :model-m equiv-shear})
          shear-gp (get-in shear-lin [:passes 0 :gradient-plan])]
      (is (= :ok (:status shear-lin)))
      (is (= :ok (:status homog-lin)))
      (is (vector? (:inv-transform shear-gp)))
      (is (= [0.0 0.0] (:local-from shear-gp)))
      (is (= [0.0 100.0] (:local-to shear-gp)))
      ;; Local midpoint (40, 50) -> screen (40, 70) under y' = y + 0.5x.
      ;; Must evaluate to 0.5 (not 0.7), matching equivalent homogeneous matrix.
      (is (every? true? (map near? [0.5 0.5 0.5 1.0]
                             (eval-lowered-tree shear-lin [0.0 0.0 0.0 0.0] [40.0 70.0]))))
      (is (every? true? (map near? [0.5 0.5 0.5 1.0]
                             (eval-lowered-tree homog-lin [0.0 0.0 0.0 0.0] [40.0 70.0]))))
      ;; Radial local (50, 75) -> screen (50, 100) evaluates to [0.5 0 0.5 1] in both
      (is (every? true? (map near? [0.5 0.0 0.5 1.0]
                             (eval-lowered-tree shear-rad [0.0 0.0 0.0 0.0] [50.0 100.0]))))
      (is (every? true? (map near? [0.5 0.0 0.5 1.0]
                             (eval-lowered-tree homog-rad [0.0 0.0 0.0 0.0] [50.0 100.0]))))))

  (testing "partially visible open paths clip segments against near plane while fully behind-plane paths refuse"
    (let [persp-mat (m/mat4 1.0 0.0 0.0 0.0
                            0.0 1.0 0.0 0.01
                            0.0 0.0 1.0 0.0
                            0.0 0.0 0.0 1.0)
          ctx {:sink full-sink :space :linear-srgb :model-m persp-mat}
          crossing-path {:id :crossing-open-path
                         :op/kind :vector/shape
                         :shape [:path [[:move-to 10 10] [:line-to 10 -200]]]
                         :stroke {:width 2.0 :color [1.0 0.0 0.0 1.0]}}
          reentering-path {:id :reentering-open-path
                           :op/kind :vector/shape
                           :shape [:path [[:move-to 10 10]
                                          [:line-to 10 -200]
                                          [:line-to 30 -200]
                                          [:line-to 30 10]]]
                           :stroke {:width 2.0 :color [0.0 1.0 0.0 1.0]}}
          behind-open-path {:id :behind-open-path
                            :op/kind :vector/shape
                            :shape [:path [[:move-to 10 -200] [:line-to 10 -300]]]
                            :stroke {:width 2.0 :color [1.0 0.0 0.0 1.0]}}
          crossing-res (ui/lower-ui-node crossing-path ctx)
          reentering-res (ui/lower-ui-node reentering-path ctx)
          behind-res (ui/lower-ui-node behind-open-path ctx)
          crossing-vs (get-in crossing-res [:passes 0 :vertices])]
      (is (= :ok (:status crossing-res)))
      (is (seq crossing-vs))
      (is (every? #(every? m/finite-number? %) crossing-vs))
      ;; Visible point along segment [10 10] -> [10 -200]: local (10, 0) -> screen [10 0]
      (is (every? true? (map near? [1.0 0.0 0.0 1.0]
                             (eval-lowered-tree crossing-res [0.0 0.0 0.0 1.0] [10.0 0.0]))))
      ;; Re-entering path clips into two separate visible segments without bridging behind-plane gap
      (is (= :ok (:status reentering-res)))
      (is (every? true? (map near? [0.0 1.0 0.0 1.0]
                             (eval-lowered-tree reentering-res [0.0 0.0 0.0 1.0] [10.0 0.0]))))
      (is (every? true? (map near? [0.0 1.0 0.0 1.0]
                             (eval-lowered-tree reentering-res [0.0 0.0 0.0 1.0] [30.0 0.0]))))
      (is (every? true? (map near? [0.0 0.0 0.0 1.0]
                             (eval-lowered-tree reentering-res [0.0 0.0 0.0 1.0] [20.0 0.0]))))
      ;; Fully behind-plane open path still refuses
      (is (= :refused (:status behind-res)))
      (is (= :clipped-behind-near-plane (:reason behind-res)))))

  (testing "implicitly closed re-entering paths match explicit [:close] fills while open strokes keep behind-plane gaps"
    (let [persp-mat (m/mat4 1.0 0.0 0.0 0.0
                            0.0 1.0 0.0 0.01
                            0.0 0.0 1.0 0.0
                            0.0 0.0 0.0 1.0)
          ctx {:sink full-sink :space :linear-srgb :model-m persp-mat}
          open-segs [[:move-to 10 10]
                     [:line-to 10 -200]
                     [:line-to 30 -200]
                     [:line-to 30 10]]
          closed-segs (conj open-segs [:close])
          implicit-fill {:id :reentering-implicit-fill
                         :op/kind :vector/shape
                         :shape [:path open-segs]
                         :fill [1.0 0.0 0.0 1.0]}
          explicit-fill {:id :reentering-explicit-fill
                         :op/kind :vector/shape
                         :shape [:path closed-segs]
                         :fill [1.0 0.0 0.0 1.0]}
          implicit-both {:id :reentering-implicit-fill-and-stroke
                         :op/kind :vector/shape
                         :shape [:path open-segs]
                         :fill [1.0 0.0 0.0 1.0]
                         :stroke {:width 2.0 :color [0.0 1.0 0.0 1.0]}}
          implicit-res (ui/lower-ui-node implicit-fill ctx)
          explicit-res (ui/lower-ui-node explicit-fill ctx)
          both-res (ui/lower-ui-node implicit-both ctx)
          implicit-fill-pass (first (:passes implicit-res))
          explicit-fill-pass (first (:passes explicit-res))
          both-fill-pass (first (filter #(= :fill (:phase %)) (:passes both-res)))
          both-stroke-pass (first (filter #(= :stroke (:phase %)) (:passes both-res)))]
      (is (= :ok (:status implicit-res)))
      (is (= :ok (:status explicit-res)))
      (is (= :ok (:status both-res)))
      (is (seq (:vertices implicit-fill-pass)))
      (is (= (:vertices explicit-fill-pass) (:vertices implicit-fill-pass)))
      (is (= (:vertices explicit-fill-pass) (:vertices both-fill-pass)))
      (is (every? true? (map near? [1.0 0.0 0.0 1.0]
                             (eval-lowered-tree implicit-res [0.0 0.0 0.0 0.0] [20.0 2.0]))))
      (is (every? true? (map near? [1.0 0.0 0.0 1.0]
                             (eval-lowered-tree explicit-res [0.0 0.0 0.0 0.0] [20.0 2.0]))))
      ;; Open stroke on the same node still splits across the behind-plane gap without bridging [20 0]
      (is (some? both-stroke-pass))
      (is (every? true? (map near? [0.0 1.0 0.0 1.0]
                             (eval-lowered-tree (assoc both-res :passes [both-stroke-pass])
                                                [0.0 0.0 0.0 1.0] [10.0 0.0]))))
      (is (every? true? (map near? [0.0 1.0 0.0 1.0]
                             (eval-lowered-tree (assoc both-res :passes [both-stroke-pass])
                                                [0.0 0.0 0.0 1.0] [30.0 0.0]))))
      (is (every? true? (map near? [0.0 0.0 0.0 1.0]
                             (eval-lowered-tree (assoc both-res :passes [both-stroke-pass])
                                                [0.0 0.0 0.0 1.0] [20.0 0.0])))))))


(deftest p4-r4-review-fixes-regressions
  (let [ctx {:sink full-sink :space :linear-srgb :isolation-root :root/main :surface-extent [240 160]}]
    (testing "node-local :transform and :opacity are applied on :vector/shape and :text/paragraph"
      (let [shape-node {:id :xf-shape
                        :op/kind :vector/shape
                        :shape [:rect [0 0 20 20]]
                        :transform [:compose [:translate 40 30] [:scale 2 1]]
                        :opacity 0.5
                        :fill [1.0 0.0 0.0 1.0]
                        :stroke {:width 2.0 :color [0.0 1.0 0.0 1.0]}}
            shape-res (ui/lower-ui-node shape-node ctx)
            fill-pass (first (filter #(= :fill (:phase %)) (:passes shape-res)))
            stroke-pass (first (filter #(= :stroke (:phase %)) (:passes shape-res)))
            inside-px (eval-lowered-tree shape-res [0.0 0.0 0.0 0.0] [55.0 40.0])
            unmoved-px (eval-lowered-tree shape-res [0.0 0.0 0.0 0.0] [10.0 10.0])
            shaped {:shaper-id :hb/v8
                    :glyphs [{:glyph-id 1 :cluster 0 :run-index 0 :x-advance 10.0}]
                    :clusters [{:logical-start 0 :logical-end 1 :x 0.0 :advance 10.0}]
                    :caret-stops [{:logical-index 0 :x 0.0 :y 0.0}]}
            para-base {:id :xf-para
                       :op/kind :text/paragraph
                       :runs [{:text "A" :font :font/ui :size 16}]
                       :fill [1.0 1.0 1.0 1.0]}
            para-xf (assoc para-base
                           :transform [:compose [:translate 40 30] [:rotate-z 0.25]]
                           :opacity 0.5)
            para-base-res (ui/lower-ui-node para-base (assoc ctx :shaped shaped))
            para-xf-res (ui/lower-ui-node para-xf (assoc ctx :shaped shaped))
            v0-base (first (:vertices para-base-res))
            v0-xf (first (:vertices para-xf-res))]
        (is (= :ok (:status shape-res)))
        (is (near? 0.5 (:opacity shape-res)))
        (is (near? 0.5 (nth (:color fill-pass) 3)))
        (is (near? 0.5 (nth (:color stroke-pass) 3)))
        (is (every? true? (map near? [1.0 0.0 0.0 0.5] inside-px)))
        (is (every? true? (map near? [0.0 0.0 0.0 0.0] unmoved-px)))
        (is (= :ok (:status para-xf-res)))
        (is (near? 0.5 (:opacity para-xf-res)))
        (is (near? 0.0 (nth v0-base 0)))
        (is (near? 0.0 (nth v0-base 1)))
        (is (near? 40.0 (nth v0-xf 0)))
        (is (near? 30.0 (nth v0-xf 1)))
        (is (near? 0.5 (nth v0-xf 11)))
        (is (not= (:vertices para-base-res) (:vertices para-xf-res)))))

    (testing "radial gradient :focus and stroke :phase are wired alongside :focal and :dash-offset"
      (let [focus-node {:id :rad-focus
                        :op/kind :vector/shape
                        :shape [:rect [0 0 100 100]]
                        :fill {:kind :radial
                               :center [50 50]
                               :focus [25 50]
                               :radius 50
                               :space :linear-srgb
                               :stops [[0.0 [1.0 0.0 0.0 1.0]]
                                       [1.0 [0.0 0.0 1.0 1.0]]]}}
            focus-res (ui/lower-ui-node focus-node ctx)
            focal-px (eval-lowered-tree focus-res [0.0 0.0 0.0 0.0] [25.0 50.0])
            stroke-p0 {:id :s0
                       :op/kind :vector/shape
                       :shape [:path [[:move 0 10] [:line 40 10]]]
                       :stroke {:width 4.0 :color [1 0 0 1] :dash [6 4] :phase 0}}
            stroke-p3 (assoc-in stroke-p0 [:stroke :phase] 3)
            res-p0 (ui/lower-ui-node stroke-p0 ctx)
            res-p3 (ui/lower-ui-node stroke-p3 ctx)]
        (is (= :ok (:status focus-res)))
        (is (= [25.0 50.0] (get-in focus-res [:passes 0 :gradient-plan :focal])))
        (is (every? true? (map near? [1.0 0.0 0.0 1.0] focal-px)))
        (is (= :ok (:status res-p0) (:status res-p3)))
        (is (not= (get-in res-p0 [:passes 0 :vertices])
                  (get-in res-p3 [:passes 0 :vertices])))))

    (testing "Layer 1 transform forms (:affine, :matrix16, :compose) and path commands (:move, :line, :quad, :cubic, :close)"
      (let [aff-node {:id :aff
                      :op/kind :vector/shape
                      :shape [:rect [0 0 10 10]]
                      :transform [:affine 2 0 0 2 10 20]
                      :fill [0 1 0 1]}
            m16-node {:id :m16
                      :op/kind :vector/shape
                      :shape [:rect [0 0 10 10]]
                      :transform (into [:matrix16] (m/mat4-translation [5.0 6.0 0.0]))
                      :fill [0 0 1 1]}
            l1-path-node {:id :l1-path
                          :op/kind :vector/shape
                          :shape [:path [[:move 10 10] [:line 50 10] [:quad 50 50 10 50] [:close]]]
                          :fill [1 1 0 1]
                          :backdrop {:blur 4}}
            aff-res (ui/lower-ui-node aff-node ctx)
            m16-res (ui/lower-ui-node m16-node ctx)
            path-res (ui/lower-ui-node l1-path-node (assoc ctx :prefix base-prefix))]
        (is (= :ok (:status aff-res)))
        (is (every? true? (map near? [0.0 1.0 0.0 1.0]
                               (eval-lowered-tree aff-res [0 0 0 0] [20.0 30.0]))))
        (is (every? true? (map near? [0.0 0.0 0.0 0.0]
                               (eval-lowered-tree aff-res [0 0 0 0] [5.0 5.0]))))
        (is (= :ok (:status m16-res)))
        (is (every? true? (map near? [0.0 0.0 1.0 1.0]
                               (eval-lowered-tree m16-res [0 0 0 0] [10.0 10.0]))))
        (is (= :ok (:status path-res)))
        (is (= [:backdrop :fill] (mapv :phase (:passes path-res))))
        (is (= [10 10 40 40] (get-in path-res [:passes 0 :plan :prefix-plan :bounds])))))

    (testing "unsupported node-field combinations refuse instead of silently ignoring"
      (doseq [bad-node [{:id :g-bd :op/kind :ui/group :backdrop {:blur 4} :children []}
                        {:id :s-ch :op/kind :vector/shape :shape [:rect [0 0 10 10]] :children [{:id :c}]}
                        {:id :s-mk :op/kind :vector/shape :shape [:rect [0 0 10 10]] :mask [:rect [0 0 5 5]]}
                        {:id :s-pt :op/kind :vector/shape :shape [:rect [0 0 10 10]] :portal :p}
                        {:id :t-ch :op/kind :text/paragraph :runs [{:text "a" :font :font/ui :size 12}] :children []}
                        {:id :t-mk :op/kind :text/paragraph :runs [{:text "a" :font :font/ui :size 12}] :mask [:rect [0 0 5 5]]}]]
        (let [res (ui/lower-ui-node bad-node (assoc ctx :prefix base-prefix))]
          (is (= :refused (:status res)) (pr-str (:id bad-node)))
          (is (= :unsupported-node-field (:reason res)) (pr-str (:id bad-node))))))

    (testing "malformed inputs return structured :refused without throwing uncaught exceptions"
      (let [persp-mat (m/mat4 1.0 0.0 0.0 0.0
                              0.0 1.0 0.0 0.01
                              0.0 0.0 1.0 0.0
                              0.0 0.0 0.0 1.0)
            shaped {:shaper-id :hb/v8
                    :glyphs [{:glyph-id 1 :cluster 0 :run-index 0 :x-advance 10.0}]
                    :clusters [{:logical-start 0 :logical-end 1 :x 0.0 :advance 10.0}]
                    :caret-stops [{:logical-index 0 :x 0.0 :y 0.0}]}
            malformed-cases
            [[{:id :bd-circle :op/kind :vector/shape :shape [:circle] :backdrop {:blur 4}}
              (assoc ctx :prefix base-prefix)]
             [{:id :proj-rect :op/kind :vector/shape :shape [:rect 5] :fill [1 0 0 1]}
              (assoc ctx :model-m persp-mat)]
             [{:id :bad-stroke-w :op/kind :vector/shape :shape [:rect [0 0 10 10]]
               :stroke {:width "x" :color [1 0 0 1]}}
              ctx]
             [{:id :bad-stroke-d :op/kind :vector/shape :shape [:rect [0 0 10 10]]
               :stroke {:width 2 :dash [0 0] :color [1 0 0 1]}}
              ctx]
             [{:id :bad-stroke-p :op/kind :vector/shape :shape [:rect [0 0 10 10]]
               :stroke {:width 2 :dash [4 4] :phase "x" :color [1 0 0 1]}}
              ctx]
             [{:id :bad-outline :op/kind :text/paragraph
               :runs [{:text "A" :font :font/ui :size 16}]
               :outline 1.5}
              (assoc ctx :shaped shaped)]
             [{:id :bad-opacity-str :op/kind :ui/group :opacity "50%" :children []}
              ctx]
             [{:id :bad-opacity-hi :op/kind :ui/group :opacity 1.5 :children []}
              ctx]
             [{:id :bad-shape-opacity :op/kind :vector/shape :shape [:rect [0 0 10 10]]
               :opacity "50%" :fill [1 0 0 1]}
              ctx]
             [{:id :bad-children :op/kind :ui/group :children 5}
              ctx]
             [{:id :bad-origin :op/kind :text/paragraph :runs [{:text "A" :font :font/ui :size 16}]}
              (assoc ctx :shaped shaped :origin 5)]
             [{:id :bad-path-off :op/kind :text/paragraph
               :runs [{:text "A" :font :font/ui :size 16}]
               :path {:points [[0 0] [20 0]] :offset "x"}}
              (assoc ctx :shaped shaped)]
             [{:id :bad-path-pts :op/kind :text/paragraph
               :runs [{:text "A" :font :font/ui :size 16}]
               :path {:points [["a" 0] [20 0]]}}
              (assoc ctx :shaped shaped)]
             [{:id :huge-clip :op/kind :ui/group :clip [:rect [0 0 1.0e20 100]] :children []}
              ctx]
             [{:id :huge-extent :op/kind :ui/group :clip [:rect [0 0 100 100]] :children []}
              (assoc ctx :surface-extent [1.0e20 100])]
             [{:id :huge-shape :op/kind :vector/shape :shape [:rect [0 0 1.0e20 100]] :fill [1 0 0 1]}
              ctx]
             [42 ctx]
             [{:id :ok :op/kind :vector/shape :shape [:rect [0 0 10 10]]} 42]]]
        (doseq [[node case-ctx] malformed-cases]
          (let [res (ui/lower-ui-node node case-ctx)]
            (is (= :refused (:status res)) (pr-str [node case-ctx]))
            (is (keyword? (:reason res)) (pr-str [node case-ctx]))))
        (let [direct-shadow (ui/lower-shadow {:id :sh :shape [:rect 5]
                                              :shadow {:kind :drop :offset [0 2] :blur 4 :color [0 0 0 0.5]}}
                                             ctx)]
          (is (= :refused (:status direct-shadow)))
          (is (keyword? (:reason direct-shadow))))))

    (testing "nested :approximate child propagates to parent :ui/group instead of returning :ok"
      (let [min-sink {:sink :wgpu/min
                      :features #{:ui/rounded-rect :ui/isolation}
                      :derivations #{:hash/no-shadow}
                      :output-spaces #{:linear-srgb}}
            auth-ctx {:sink min-sink
                      :profile-view {:fallback {:default :refuse
                                                :ui/shadow [:derive :hash/no-shadow]}}}
            group {:id :outer
                   :op/kind :ui/group
                   :children [{:id :inner-wrap
                               :op/kind :ui/group
                               :children [{:id :plain :op/kind :vector/shape
                                           :shape [:rect [0 0 20 20]] :fill [1 0 0 1]}
                                          {:id :shadowed :op/kind :vector/shape
                                           :shape [:rounded-rect [10 10 40 40] 8]
                                           :shadow {:kind :drop :offset [0 4] :blur 4 :color [0 0 0 0.5]}
                                           :fill [0 1 0 1]}]}]}
            res (ui/lower-ui-node group auth-ctx)]
        (is (= :approximate (:status res)))
        (is (= [{:effect :ui/shadow :derive :hash/no-shadow}] (:downgrade res)))
        (is (seq (:diagnostics res)))
        (is (= :approximate (get-in res [:children 0 :status])))))

    (testing "outside-root bleed is detected when :isolation-root is absent in context"
      (let [glass {:id :glass
                   :op/kind :vector/shape
                   :shape [:rounded-rect [10 10 60 60] 8]
                   :backdrop {:blur 4}
                   :fill [1 1 1 0.2]}
            other-ctx {:sink full-sink
                       :prefix (assoc base-prefix :root :root/OTHER)
                       :surface-extent [240 160]}
            direct-res (ui/lower-backdrop glass other-ctx)
            group-res (ui/lower-ui-node {:id :non-iso-root
                                         :op/kind :ui/group
                                         :children [glass]}
                                        other-ctx)]
        (is (= :refused (:status direct-res)))
        (is (= :outside-root-bleed (:reason direct-res)))
        (is (= :refused (:status group-res)))
        (is (= :outside-root-bleed (:reason group-res)))))

    (testing "backdrop prefix reuse key is content-stable across passes (red vs blue sibling and caller revision)"
      (let [mk-scene (fn [sibling-color]
                       {:id :iso-scene
                        :op/kind :ui/group
                        :backdrop-root? true
                        :children [{:id :sibling
                                    :op/kind :vector/shape
                                    :shape [:rect [0 0 80 80]]
                                    :fill sibling-color}
                                   {:id :glass
                                    :op/kind :vector/shape
                                    :shape [:rect [10 10 60 60]]
                                    :backdrop {:blur 4}
                                    :fill [1 1 1 0.2]}]})
            red-res (ui/lower-ui-node (mk-scene [1.0 0.0 0.0 1.0])
                                      {:sink full-sink :prefix base-prefix :surface-extent [240 160]})
            red-glass-plan (get-in red-res [:children 1 :passes 0 :plan :prefix-plan])
            red-again (ui/lower-ui-node (mk-scene [1.0 0.0 0.0 1.0])
                                        {:sink full-sink
                                         :prefix base-prefix
                                         :cached-prefix-plan red-glass-plan
                                         :surface-extent [240 160]})
            blue-res (ui/lower-ui-node (mk-scene [0.0 0.0 1.0 1.0])
                                       {:sink full-sink
                                        :prefix base-prefix
                                        :cached-prefix-plan red-glass-plan
                                        :surface-extent [240 160]})
            rev99-res (ui/lower-ui-node (mk-scene [1.0 0.0 0.0 1.0])
                                        {:sink full-sink
                                         :prefix (assoc base-prefix :revision 99)
                                         :cached-prefix-plan red-glass-plan
                                         :surface-extent [240 160]})
            blue-strict (ui/lower-ui-node (mk-scene [0.0 0.0 1.0 1.0])
                                          {:sink full-sink
                                           :prefix base-prefix
                                           :cached-prefix-plan red-glass-plan
                                           :reject-stale-prefix? true
                                           :surface-extent [240 160]})]
        (is (= :ok (:status red-res) (:status red-again) (:status blue-res) (:status rev99-res)))
        (is (true? (get-in red-again [:children 1 :passes 0 :plan :reused?])))
        (is (false? (get-in blue-res [:children 1 :passes 0 :plan :reused?])))
        (is (true? (get-in blue-res [:children 1 :passes 0 :plan :invalidated-stale?])))
        (is (not= (:key red-glass-plan)
                  (get-in blue-res [:children 1 :passes 0 :plan :prefix-plan :key])))
        (is (false? (get-in rev99-res [:children 1 :passes 0 :plan :reused?])))
        (is (= :refused (:status blue-strict)))
        (is (= :stale-prefix-snapshot (:reason blue-strict)))))))
