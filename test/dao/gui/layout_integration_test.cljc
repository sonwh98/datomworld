(ns dao.gui.layout-integration-test
  "Gate G7 integration, cross-runtime parity, GPU :physical-placements
   consumption, deterministic replay, dual-peer HTML parity, and
   negative-contract tests for star3-2f."
  (:require #?(:cljd [clojure.test :refer [deftest is testing]]
               :jolt [clojure.test :refer [deftest is testing]]
               :cljs [cljs.test :refer-macros [deftest is testing]]
               :clj [clojure.test :refer [deftest is testing]])
            [clojure.string :as str]
            [dao.host.bytes :as bytes]
            [dao.stream.base64 :as base64]
            [dao.gui.layout :as layout]
            [dao.gui.layout.index :as index]
            [dao.gui.layout.viewport :as viewport]
            [yang.gui :as gui]
            [yang.html :as html]
            [yang.postgraphics.wgpu :as wgpu]
            [yang.postgraphics.wgpu.draw2d :as draw2d]
            [yang.postgraphics.wgpu.scene :as scene]
            [yang.postgraphics.wgpu.text :as text]))


(def ^:private dpi-scales [1.0 1.25 1.5 1.75 2.0 2.25 2.5])


(defn- approx=
  ([a b] (approx= a b 1.0e-5))
  ([a b eps]
   (<= (let [d (- (double a) (double b))] (if (neg? d) (- d) d)) eps)))


(defn- pow2
  [e]
  (cond
    (zero? e) 1.0
    (pos? e) (loop [i e, acc 1.0] (if (zero? i) acc (recur (dec i) (* acc 2.0))))
    :else (loop [i (- e), acc 1.0] (if (zero? i) acc (recur (dec i) (* acc 0.5))))))


(defn- u32-le->f32
  "Pure portable IEEE-754 binary32 decoder from 4 little-endian unsigned bytes."
  [b0 b1 b2 b3]
  (let [bits (+ b0 (* b1 256) (* b2 65536) (* b3 16777216))
        sign (if (>= bits 2147483648) -1.0 1.0)
        mag (if (>= bits 2147483648) (- bits 2147483648) bits)
        exp (quot mag 8388608)
        frac (mod mag 8388608)]
    (cond
      (and (zero? exp) (zero? frac)) (if (neg? sign) -0.0 0.0)
      (zero? exp) (* sign (pow2 -149) (double frac))
      (= exp 255) (if (zero? frac) (* sign ##Inf) ##NaN)
      :else (* sign (pow2 (- exp 127)) (+ 1.0 (/ (double frac) 8388608.0))))))


(defn- decode-f32-buffer
  [b64]
  (let [raw (bytes/to-vector (base64/decode b64))
        n-floats (quot (count raw) 4)]
    (mapv (fn [i]
            (let [o (* i 4)]
              (u32-le->f32 (nth raw o) (nth raw (+ o 1))
                           (nth raw (+ o 2)) (nth raw (+ o 3)))))
          (range n-floats))))


(defn- decode-packed12f-vertices
  "Decode base64-encoded little-endian Packed12F vertex buffer into vectors of
   12 doubles `[x y z u v nx ny nz r g b a]`."
  [b64]
  (mapv vec (partition 12 (decode-f32-buffer b64))))


(defn- fragment-draw-buffers
  "Extract decoded Packed12F vertices, transform mat4, and clip rect in draw
   order from a lowered UI fragment."
  [frag-res]
  (let [setup (get-in frag-res [:fragment :setup])
        by-id (into {} (map (juxt :dao.nao.wgpu/id identity)) setup)
        ops (get-in frag-res [:fragment :steps 0 :ops])]
    (mapv (fn [op]
            (let [vid (get-in op [:vertices 0 :resource])
                  pid (get-in op [:bind [0 0] :resource])
                  vbuf (get by-id vid)
                  pbuf (get by-id pid)
                  pfloats (decode-f32-buffer (:dao.nao.wgpu/data pbuf))]
              {:program (:program op)
               :count (get-in op [:draw :count])
               :vertices (decode-packed12f-vertices (:dao.nao.wgpu/data vbuf))
               :transform (subvec pfloats 0 16)
               :clip (subvec pfloats 40 44)}))
          ops)))


(defn- project-vertices-to-framebuffer
  "Apply the GPU uniform projection `mat4` followed by the `[fb-w fb-h]`
   top-left viewport transform to every Packed12F vertex."
  [verts mat4 [fb-w fb-h]]
  (mapv (fn [v]
          (let [x (nth v 0)
                y (nth v 1)
                ndc-x (+ (* (nth mat4 0) x) (* (nth mat4 4) y) (nth mat4 12))
                ndc-y (+ (* (nth mat4 1) x) (* (nth mat4 5) y) (nth mat4 13))
                fb-x (* (* 0.5 (+ ndc-x 1.0)) (double fb-w))
                fb-y (* (* 0.5 (- 1.0 ndc-y)) (double fb-h))]
            (-> v (assoc 0 fb-x) (assoc 1 fb-y))))
        verts))


(defn- cross2
  [[ax ay] [bx by]]
  (- (* ax by) (* ay bx)))


(defn- triangle-coverage-at
  "Portable half-open triangle-list source-over coverage oracle at `[px py]`."
  [verts [px py]]
  (reduce (fn [dst [a b c]]
            (let [ax (nth a 0) ay (nth a 1)
                  bx (nth b 0) by (nth b 1)
                  cx (nth c 0) cy (nth c 1)]
              (if-not (and (<= (min ax bx cx) px (max ax bx cx))
                           (<= (min ay by cy) py (max ay by cy)))
                dst
                (let [edges [[[ax ay] [bx by]] [[bx by] [cx cy]] [[cx cy] [ax ay]]]
                      owned? (every? (fn [[[p0x p0y] [p1x p1y]]]
                                       (let [dx (- p1x p0x)
                                             dy (- p1y p0y)
                                             d (cross2 [dx dy] [(- px p0x) (- py p0y)])]
                                         (or (> d 1.0e-9)
                                             (and (>= d -1.0e-9)
                                                  (or (pos? dy) (and (zero? dy) (neg? dx)))))))
                                     edges)
                      den (cross2 [(- bx ax) (- by ay)] [(- cx ax) (- cy ay)])]
                  (if (and owned? (pos? den))
                    (let [u (/ (cross2 [(- bx px) (- by py)] [(- cx px) (- cy py)]) den)
                          v (/ (cross2 [(- cx px) (- cy py)] [(- ax px) (- ay py)]) den)
                          w (- 1.0 u v)
                          alpha (+ (* u (nth a 11)) (* v (nth b 11)) (* w (nth c 11)))]
                      (+ alpha (* dst (- 1.0 alpha))))
                    dst)))))
          0.0
          (partition 3 verts)))


(defn- vertex-xs
  [verts]
  (mapv #(nth % 0) verts))


(defn- vertex-ys
  [verts]
  (mapv #(nth % 1) verts))


(defn- solid-core-x-bounds
  "For a triangulated axis-aligned solid rect, derive its exact geometric
   [x0 x1] from the outer fringe vertices (`x0 - 0.5`, `x1 + 0.5`) and inner
   solid core vertices."
  [verts]
  (let [xs (vertex-xs verts)
        solid-xs (mapv #(nth % 0) (filter #(>= (nth % 11) 0.999) verts))]
    (if (seq solid-xs)
      [(/ (+ (apply min xs) (apply min solid-xs)) 2.0)
       (/ (+ (apply max xs) (apply max solid-xs)) 2.0)]
      [(apply min xs) (apply max xs)])))


;; =============================================================================
;; 1. Layout Index Wiring Parity (N = 1,000 & N = 10,000) + Canonical :start
;; =============================================================================


(defn- row-extent
  [i]
  (+ 18.0 (double (mod (* 37 i) 23))))


(deftest layout-index-wiring-parity
  (doseq [n [1000 10000]]
    (testing (str "build-index -> update-extent -> preserve-anchor -> window parity for N=" n)
      (let [extents (mapv row-extent (range n))
            opts {:row-spacing 2.0}
            l-idx (layout/build-index extents opts)
            i-idx (index/build-index extents opts)]
        (is (viewport/extent-index? l-idx))
        (is (= i-idx l-idx))
        (is (= (index/total-extent i-idx) (viewport/total-extent l-idx)))

        (doseq [row [0 1 31 32 511 512 (quot n 2) (- n 2) (dec n) n]]
          (is (= (index/row->offset i-idx row) (viewport/offset-of l-idx row))))

        (let [l-upd (-> l-idx
                        (layout/update-extent 3 72.5)
                        (layout/update-extent (quot n 4) 11.25)
                        (layout/update-extent (- n 5) 95.0))
              i-upd (-> i-idx
                        (index/update-extent 3 72.5)
                        (index/update-extent (quot n 4) 11.25)
                        (index/update-extent (- n 5) 95.0))
              anchor-row (quot n 2)
              old-scroll (+ (viewport/offset-of l-idx anchor-row) 6.5)
              row-ids {:anchor anchor-row}]
          (is (= i-upd l-upd))
          (is (= (index/total-extent i-upd) (viewport/total-extent l-upd)))
          (is (= (index/preserve-anchor i-idx i-upd old-scroll :anchor row-ids)
                 (viewport/preserve-anchor l-idx l-upd old-scroll :anchor row-ids)))

          (let [corrected (viewport/preserve-anchor l-idx l-upd old-scroll :anchor row-ids)
                at-new (viewport/index-at-offset l-upd corrected)]
            (is (= anchor-row (:row at-new)))
            (is (approx= 6.5 (:intra-offset at-new) 1.0e-6)))

          (doseq [scroll-off [0.0 250.0 (viewport/offset-of l-upd (quot n 2))
                              (- (viewport/total-extent l-upd) 300.0)]]
            (let [expected (index/window i-upd scroll-off 480.0 4)
                  w4 (layout/window l-upd scroll-off 480.0 4)
                  w5 (layout/window n l-upd scroll-off 480.0 4)]
              (is (= expected w4))
              (is (= (:first expected) (:first w5)))
              (is (= (:last expected) (:last w5)))
              (is (= (:rows expected) (:rows w5)))
              (is (= (:total-extent expected) (:total-extent w5)))
              (is (= (mapv :index (:rows expected)) (:indices w5)))
              (is (= (:offset (first (:rows expected)))
                     ((:position w5) (:first expected))))))))))

  (testing "5-arity indexed window derives canonical :start (Finding #7)"
    (let [idx (layout/build-index [1 1])
          ;; 0.9999998 rounds canonically to 1.0 -> row 1
          w-rounded (layout/window 2 idx 0.9999998 1.0 1)
          ;; Zero-height viewport at offset 0 -> :start 0 (never row count)
          w-zero-h (layout/window 2 idx 0.0 0.0 1)
          ;; Offset at total extent -> :start 2 (row count)
          w-at-end (layout/window 2 idx 2.0 1.0 1)]
      (is (= 1 (:row (viewport/index-at-offset idx 0.9999998))))
      (is (= 1 (:start w-rounded)))
      (is (= 0 (:start w-zero-h)))
      (is (empty? (:indices w-zero-h)))
      (is (= 2 (:start w-at-end)))))

  (testing "5-arity backward compatibility for fixed numeric and function extents"
    (let [fixed (layout/window 100 20 55 40 1)
          func (layout/window 5 (fn [i] (* 10 (inc i))) 15 25 1)]
      (is (= 2 (:start fixed)))
      (is (= [1 2 3 4 5] (vec (:indices fixed))))
      (is (= 1 (:start func)))
      (is (= [0 1 2 3] (vec (:indices func)))))))


#?(:cljd nil
   :jolt nil
   :cljs nil
   :clj
   (deftest layout-window-zero-rebuild-and-logarithmic-seeks
     (testing "dao.gui.layout/window delegates in O(log N + k) with zero O(N) rebuild"
       (let [idx (layout/build-index (mapv row-extent (range 10000)))
             orig-seek @#'index/seek
             count-seeks
             (fn [f]
               (count
                 (with-out-str
                   (with-redefs-fn {#'index/build-index
                                    (fn [& _] (throw (ex-info "Unexpected O(N) rebuild during warm window" {})))
                                    #'index/seek
                                    (fn [node target by-row?]
                                      (print "s")
                                      (orig-seek node target by-row?))}
                     f))))]
         (is (= 1 (count-seeks #(is (pos? (count (:rows (layout/window idx 140000.0 480.0 4))))))))
         (is (<= 1 (count-seeks #(is (pos? (count (:indices (layout/window 10000 idx 140000.0 480.0 4)))))) 2))))))


;; =============================================================================
;; 2. GPU :physical-placements Consumption (7 DPI Scales + Fractional Target)
;; =============================================================================


(defn- collect-map-keys
  [x]
  (cond
    (map? x) (reduce-kv (fn [acc k v]
                          (into (conj acc k) (collect-map-keys v)))
                        #{} x)
    (sequential? x) (reduce (fn [acc v] (into acc (collect-map-keys v))) #{} x)
    :else #{}))


(def ^:private forbidden-layer1-keys
  #{:px-bounds :px-baseline :snapped-rect :physical-rect
    :box :glue :penalty :paragraph-plan :line-plan})


(deftest wgpu-physical-placements-zero-seam-across-all-dpi-scales
  (let [caps {:viewport-size [80 40]
              :measure-text text/measure-text}
        tree [:gui/column {}
              [:transform {:translate [0.1 0.2]}
               [:gui/row {:cross-align :baseline}
                [:rect {:width 4.3 :height 16.0 :color [1.0 0.0 0.0 1.0]}]
                [:rect {:width 2.0 :height 16.0 :color [0.0 1.0 0.0 1.0]}]
                [:text {:value "Hi" :font-family "monospace" :font-size 14 :color [1.0 1.0 1.0 1.0]}]]]]
        logical-compiled (gui/compile tree nil {} caps nil {})
        programs (draw2d/slice-programs)
        base-opts {:segment :display :attempt-id [1 0] :format :rgba8unorm-srgb :programs programs}
        logical-frag (draw2d/lower-ui-fragment (:world logical-compiled) base-opts)]
    (is (= :ok (:status logical-frag)))
    (is (empty? (filter forbidden-layer1-keys (collect-map-keys (:world logical-compiled)))))

    (doseq [s dpi-scales]
      (testing (str "GPU fragment & vertex emission at dpi-scale " s)
        (let [compiled (gui/compile tree nil {} caps nil {:dpi-scale s})
              phys (:physical-placements compiled)
              [r0-p r1-p txt-p] (:flow phys)
              frag-via-opts (draw2d/lower-ui-fragment (:world compiled)
                                                      (assoc base-opts :physical-placements phys))
              frag-via-bundle (wgpu/lower-ui-fragment compiled base-opts)]
          (is (= (:world logical-compiled) (:world compiled)))
          (is (empty? (filter forbidden-layer1-keys (collect-map-keys (:world compiled)))))
          (is (= :ok (:status frag-via-opts)))
          (is (= frag-via-opts frag-via-bundle))

          (let [[b0 b1 b-txt] (fragment-draw-buffers frag-via-opts)
                [r0-x0 r0-x1] (solid-core-x-bounds (:vertices b0))
                [r1-x0 r1-x1] (solid-core-x-bounds (:vertices b1))
                [px0-0 _ px1-0 _] (:px-bounds r0-p)
                [px0-1 _ px1-1 _] (:px-bounds r1-p)
                shared-px (double px1-0)]
            (is (= :draw2d/solid (:program b0) (:program b1)))
            (is (= :draw2d/glyph (:program b-txt)))
            (is (= px1-0 px0-1))
            (is (approx= (double px0-0) r0-x0 1.0e-4))
            (is (approx= shared-px r0-x1 1.0e-4))
            (is (approx= shared-px r1-x0 1.0e-4))
            (is (approx= (double px1-1) r1-x1 1.0e-4))
            (is (approx= r0-x1 r1-x0 1.0e-6) "adjacent spans share exact vertex edge")

            (let [sample-y (+ (double (nth (:px-bounds r0-p) 1)) 4.5)
                  left-cov (+ (triangle-coverage-at (:vertices b0) [(- shared-px 0.5) sample-y])
                              (triangle-coverage-at (:vertices b1) [(- shared-px 0.5) sample-y]))
                  right-cov (+ (triangle-coverage-at (:vertices b0) [(+ shared-px 0.5) sample-y])
                               (triangle-coverage-at (:vertices b1) [(+ shared-px 0.5) sample-y]))]
              (is (approx= 1.0 left-cov 1.0e-4) (str "left pixel center coverage at scale " s))
              (is (approx= 1.0 right-cov 1.0e-4) (str "right pixel center coverage at scale " s)))

            (let [ys (vertex-ys (:vertices b-txt))
                  min-y (apply min ys)
                  max-y (apply max ys)
                  derived-baseline (+ (* 0.2 min-y) (* 0.8 max-y))]
              (is (integer? (:px-baseline txt-p)))
              (is (approx= (double (:px-baseline txt-p)) derived-baseline 1.0e-3)
                  (str "text baseline snapped at scale " s)))))))))


(deftest fractional-product-framebuffer-projection-and-coverage
  (testing "[81 41] surface at 1.25x projects onto exact integer [101 51] framebuffer (Finding #5)"
    (let [caps {:viewport-size [81 41] :measure-text text/measure-text}
          tree [:transform {:translate [0.1 0.2]}
                [:gui/row {}
                 [:rect {:width 4.3 :height 16.0 :color [1.0 0.0 0.0 1.0]}]
                 [:rect {:width 2.0 :height 16.0 :color [0.0 1.0 0.0 1.0]}]]]
          compiled (gui/compile tree nil {} caps nil {:dpi-scale 1.25})
          [r0-p r1-p] (:flow (:physical-placements compiled))
          frag (wgpu/lower-ui-fragment compiled
                                       {:segment :display :attempt-id [5 0]
                                        :format :rgba8unorm-srgb
                                        :programs (draw2d/slice-programs)})
          [b0 b1] (fragment-draw-buffers frag)
          fb-extent [101 51]]
      (is (= :ok (:status frag)))
      ;; Projection and root clip BOTH use integer framebuffer extent [101 51], never 101.25 / 51.25
      (is (approx= (/ 2.0 101.0) (nth (:transform b0) 0) 1.0e-6))
      (is (approx= (/ -2.0 51.0) (nth (:transform b0) 5) 1.0e-6))
      (is (= [0.0 0.0 101.0 51.0] (:clip b0)))
      ;; Project decoded GPU vertices through the emitted transform into [101 51] framebuffer space
      (let [p-v0 (project-vertices-to-framebuffer (:vertices b0) (:transform b0) fb-extent)
            p-v1 (project-vertices-to-framebuffer (:vertices b1) (:transform b1) fb-extent)
            [fb-x0a fb-x1a] (solid-core-x-bounds p-v0)
            [fb-x0b fb-x1b] (solid-core-x-bounds p-v1)
            shared-px (double (nth (:px-bounds r0-p) 2))
            sample-y (+ (double (nth (:px-bounds r0-p) 1)) 4.5)]
        (is (= (nth (:px-bounds r0-p) 2) (nth (:px-bounds r1-p) 0)))
        (is (approx= (double (nth (:px-bounds r0-p) 0)) fb-x0a 1.0e-4))
        (is (approx= shared-px fb-x1a 1.0e-4))
        (is (approx= shared-px fb-x0b 1.0e-4))
        (is (approx= (double (nth (:px-bounds r1-p) 2)) fb-x1b 1.0e-4))
        (is (approx= 1.0 (+ (triangle-coverage-at p-v0 [(- shared-px 0.5) sample-y])
                            (triangle-coverage-at p-v1 [(- shared-px 0.5) sample-y])) 1.0e-4))
        (is (approx= 1.0 (+ (triangle-coverage-at p-v0 [(+ shared-px 0.5) sample-y])
                            (triangle-coverage-at p-v1 [(+ shared-px 0.5) sample-y])) 1.0e-4))))))


(defn- collect-lowered-nodes
  [lowered]
  (if (= :ui/group (:op/kind lowered))
    (into [] (mapcat collect-lowered-nodes) (:children lowered))
    [lowered]))


(defn- mock-shaped
  [s]
  (let [n (count s)]
    {:shaper-id :shaper/test
     :glyphs (mapv (fn [i]
                     {:glyph-id (+ 10 i) :cluster i :run-index 0
                      :x-advance 8.0 :y-advance 0.0 :x-offset 0.0 :y-offset 0.0})
                   (range n))
     :clusters (mapv (fn [i]
                       {:logical-start i :logical-end (inc i)
                        :x (* 8.0 i) :advance 8.0})
                     (range n))
     :caret-stops (mapv (fn [i] {:logical-index i :x (* 8.0 i) :y 0.0}) (range (inc n)))}))


(defn- shaper-for-world
  [w]
  (into {}
        (keep (fn [[id node]]
                (when (= :text/paragraph (:op/kind node))
                  [id (mock-shaped (apply str (map :text (:runs node))))])))
        (:nodes w)))


(def ^:private full-draw2d-sink
  {:sink :wgpu/draw2d
   :features #{:ui/rounded-rect :text/shaping :text/path-placement}
   :output-spaces #{:linear-srgb}})


(deftest draw2d-lower-ui-node-snaps-axis-aligned-and-leaves-rotated-or-path-unsnapped
  (let [caps {:viewport-size [120 80]
              :measure-text (fn [{:keys [text/value]}]
                              {:width (* (count value) 8.0) :ascent 12.3 :descent 3.1})}
        tree [:gui/column {}
              [:transform {:translate [0.1 0.2]}
               [:gui/row {:cross-align :baseline}
                [:rect {:width 4.3 :height 16.0 :color [1.0 0.0 0.0 1.0]}]
                [:rect {:width 2.0 :height 16.0 :color [0.0 1.0 0.0 1.0]}]
                [:text {:value "Hi" :font-family "monospace" :font-size 14 :color [1.0 1.0 1.0 1.0]}]]]
              [:text {:value "Rot" :rotation 0.25 :font-family "monospace" :font-size 14 :color [1.0 1.0 1.0 1.0]}]
              [:text {:value "Path" :path [[0 0] [40 0]] :font-family "monospace" :font-size 14 :color [1.0 1.0 1.0 1.0]}]
              [:transform {:rotate 0.5}
               [:rect {:width 10.5 :height 5.5 :color [0.0 0.0 1.0 1.0]}]]]
        compiled (gui/compile tree nil {} caps nil {:dpi-scale 1.5})
        w (:world compiled)
        phys (:physical-placements compiled)
        lowered (draw2d/lower-ui-node w {:sink full-draw2d-sink
                                         :shaper (shaper-for-world w)
                                         :physical-placements phys})
        leaves (collect-lowered-nodes lowered)]
    (is (= :ok (:status lowered)))
    (is (= 6 (count leaves)))
    (let [[r0 r1 txt-hi txt-rot txt-path rot-rect] leaves]
      (is (true? (:snapped? r0)))
      (is (true? (:snapped? r1)))
      (is (= (nth (:px-bounds r0) 2) (nth (:px-bounds r1) 0)))
      (let [[x0a x1a] (solid-core-x-bounds (get-in r0 [:passes 0 :vertices]))
            [x0b x1b] (solid-core-x-bounds (get-in r1 [:passes 0 :vertices]))]
        (is (approx= x1a x0b 1.0e-6))
        (is (approx= (double (nth (:px-bounds r0) 0)) x0a 1.0e-4))
        (is (approx= (double (nth (:px-bounds r1) 2)) x1b 1.0e-4)))

      (is (true? (:snapped? txt-hi)))
      (is (integer? (:px-baseline txt-hi)))
      (is (approx= (double (:px-baseline txt-hi)) (apply min (vertex-ys (:vertices txt-hi))) 1.0e-6))

      (is (false? (:snapped? txt-rot)))
      (is (nil? (:px-bounds txt-rot)))
      (is (nil? (:px-baseline txt-rot)))

      (is (false? (:snapped? txt-path)))
      (is (nil? (:px-bounds txt-path)))
      (is (nil? (:px-baseline txt-path)))
      (is (some? (:path-placement txt-path)))

      (is (false? (:snapped? rot-rect)))
      (is (nil? (:px-bounds rot-rect))))))


;; =============================================================================
;; 3. R2 Regressions: Occurrence Matching, Physical Clips, Path Scaling (Findings 2, 3, 4)
;; =============================================================================


(deftest placement-matching-occurrence-binding-and-ambiguity
  (testing "rejects non-canonical snapped left edge (x = 0.500005 at 1x != 0) (Finding #2)"
    (let [node {:id :r0 :op/kind :vector/shape
                :transform [:translate 0.500005 0.0]
                :shape [:rect [0 0 4 4]] :fill [1 0 0 1]}
          wrong-pp {:dpi-scale 1.0
                    :flow [{:kind :draw/fill-rect :axis-aligned? true
                            :x 0.0 :y 0.0 :width 4.0 :height 4.0
                            :px-bounds [0 0 4 4]}]
                    :overlay []}
          res (draw2d/lower-ui-node node {:sink full-draw2d-sink :physical-placements wrong-pp})]
      (is (= :ok (:status res)))
      (is (false? (:snapped? res)))
      (is (nil? (:px-bounds res)))))

  (testing "rejects stale text :px-baseline 9000 when origin and text match (Finding #2)"
    (let [node {:id :t0 :op/kind :text/paragraph
                :runs [{:text "Hi" :font :font/monospace :size 14}]
                :fill [1 1 1 1]}
          stale-pp {:dpi-scale 1.0
                    :flow [{:kind :draw/text :axis-aligned? true :text "Hi"
                            :x 0.0 :y 0.0 :width 16.0 :height 16.0 :ascent 12.0
                            :px-bounds [0 0 16 16] :px-baseline 9000}]
                    :overlay []}
          res (draw2d/lower-ui-node node {:sink full-draw2d-sink
                                          :shaper {:t0 (mock-shaped "Hi")}
                                          :physical-placements stale-pp})]
      (is (= :ok (:status res)))
      ;; Sidecar is rejected by strict validation -> degrades cleanly to logical baseline
      (is (nil? (:px-baseline res)))))

  (testing "missing middle placement does not discard later draw's placement (Finding #2)"
    (let [w {:dao.postgraphics/world :root/skip :frame 0 :dao.postgraphics/profile :profile/gui
             :space {:id :space/gui :units :dp :origin :top-left :extent [40 20]}
             :roots [:root]
             :nodes {:root {:id :root :op/kind :ui/group
                            :children [[:root/skip :r0] [:root/skip :r1] [:root/skip :r2]]}
                     :r0 {:id :r0 :op/kind :vector/shape :transform [:translate 0.0 0.0]
                          :shape [:rect [0 0 4 4]] :fill [1 0 0 1]}
                     :r1 {:id :r1 :op/kind :vector/shape :transform [:translate 10.0 0.0]
                          :shape [:rect [0 0 4 4]] :fill [0 1 0 1]}
                     :r2 {:id :r2 :op/kind :vector/shape :transform [:translate 20.0 0.0]
                          :shape [:rect [0 0 4 4]] :fill [0 0 1 1]}}}
          ;; Only r0 and r2 placements supplied (r1 missing)
          pp {:dpi-scale 2.0
              :flow [{:kind :draw/fill-rect :axis-aligned? true :px-bounds [0 0 8 8]}
                     {:kind :draw/fill-rect :axis-aligned? true :px-bounds [40 0 48 8]}]
              :overlay []}
          leaves (collect-lowered-nodes (draw2d/lower-ui-node w {:sink full-draw2d-sink
                                                                 :physical-placements pp}))]
      (is (= [true false true] (mapv :snapped? leaves)))
      (is (= [[0 0 8 8] nil [40 0 48 8]] (mapv :px-bounds leaves)))))

  (testing "reordered placements do not discard earlier entries; ambiguous duplicates fall back (Finding #2)"
    (let [w {:dao.postgraphics/world :root/reord :frame 0 :dao.postgraphics/profile :profile/gui
             :space {:id :space/gui :units :dp :origin :top-left :extent [40 20]}
             :roots [:root]
             :nodes {:root {:id :root :op/kind :ui/group
                            :children [[:root/reord :r0] [:root/reord :r1]]}
                     :r0 {:id :r0 :op/kind :vector/shape :transform [:translate 0.0 0.0]
                          :shape [:rect [0 0 4 4]] :fill [1 0 0 1]}
                     :r1 {:id :r1 :op/kind :vector/shape :transform [:translate 10.0 0.0]
                          :shape [:rect [0 0 4 4]] :fill [0 1 0 1]}}}
          reordered-pp {:dpi-scale 2.0
                        :flow [{:kind :draw/fill-rect :axis-aligned? true :px-bounds [20 0 28 8]}
                               {:kind :draw/fill-rect :axis-aligned? true :px-bounds [0 0 8 8]}]
                        :overlay []}
          reord-leaves (collect-lowered-nodes
                         (draw2d/lower-ui-node w {:sink full-draw2d-sink
                                                  :physical-placements reordered-pp}))
          ;; Out-of-order ambiguous duplicates: leading non-matching entry + 2 identical entries for r0
          ambig-pp {:dpi-scale 2.0
                    :flow [{:kind :draw/fill-rect :axis-aligned? true :px-bounds [90 0 98 8]}
                           {:kind :draw/fill-rect :axis-aligned? true :px-bounds [0 0 8 8]}
                           {:kind :draw/fill-rect :axis-aligned? true :px-bounds [0 0 8 8]}]
                    :overlay []}
          ambig-leaves (collect-lowered-nodes
                         (draw2d/lower-ui-node w {:sink full-draw2d-sink
                                                  :physical-placements ambig-pp}))]
      ;; Reordered distinct placements match both draws without discarding entry 0
      (is (= [true true] (mapv :snapped? reord-leaves)))
      (is (= [[0 0 8 8] [20 0 28 8]] (mapv :px-bounds reord-leaves)))
      ;; Ambiguous out-of-order duplicates fall back cleanly to unsnapped
      (is (false? (:snapped? (first ambig-leaves))))
      (is (nil? (:px-bounds (first ambig-leaves))))))

  (testing "repeated text with different styles binds strictly by occurrence order (Finding #2)"
    (let [caps {:viewport-size [100 60]
                :measure-text (fn [{:keys [text/value text/font-size]}]
                                (let [fs (double (or font-size 14.0))]
                                  {:width (* (count value) (* 0.6 fs))
                                   :ascent (* 0.8 fs) :descent (* 0.2 fs)}))}
          tree [:gui/column {}
                [:text {:value "Tag" :font-family "monospace" :font-size 12 :color [1 0 0 1]}]
                [:text {:value "Tag" :font-family "monospace" :font-size 20 :color [0 0 1 1]}]]
          compiled (gui/compile tree nil {} caps nil {:dpi-scale 1.5})
          w (:world compiled)
          phys (:physical-placements compiled)
          [p0 p1] (:flow phys)
          lowered (draw2d/lower-ui-node w {:sink full-draw2d-sink
                                           :shaper (shaper-for-world w)
                                           :physical-placements phys})
          [t0 t1] (collect-lowered-nodes lowered)]
      (is (= :ok (:status lowered)))
      (is (true? (:snapped? t0)))
      (is (true? (:snapped? t1)))
      (is (= (:px-bounds p0) (:px-bounds t0)))
      (is (= (:px-bounds p1) (:px-bounds t1)))
      (is (= (:px-baseline p0) (:px-baseline t0)))
      (is (= (:px-baseline p1) (:px-baseline t1)))
      (is (not= (:px-baseline t0) (:px-baseline t1)))))

  (testing "ambiguous same-origin text with reversed entries falls back order-independently (R3 Item 2)"
    (let [node {:id :t-dup :op/kind :text/paragraph
                :runs [{:text "Hi" :font :font/monospace :size 14}]
                :fill [1 1 1 1]}
          e24 {:kind :draw/text :axis-aligned? true :text "Hi"
               :x 0.0 :y 0.0 :width 16.0 :height 16.0 :ascent 12.0
               :px-bounds [0 0 32 32] :px-baseline 24 :baseline-y 12.0}
          e12 {:kind :draw/text :axis-aligned? true :text "Hi"
               :x 0.0 :y 0.0 :width 16.0 :height 16.0 :ascent 6.0
               :px-bounds [0 0 32 32] :px-baseline 12 :baseline-y 6.0}
          pp-fwd {:dpi-scale 2.0 :flow [e24 e12] :overlay []}
          pp-rev {:dpi-scale 2.0 :flow [e12 e24] :overlay []}
          shaper {:t-dup (mock-shaped "Hi")}
          r-fwd (draw2d/lower-ui-node node {:sink full-draw2d-sink :shaper shaper :physical-placements pp-fwd})
          r-rev (draw2d/lower-ui-node node {:sink full-draw2d-sink :shaper shaper :physical-placements pp-rev})]
      (is (= :ok (:status r-fwd) (:status r-rev)))
      ;; Ambiguous same-origin entries must NOT pick the first entry; both orders fall back identically
      (is (false? (:snapped? r-fwd)))
      (is (false? (:snapped? r-rev)))
      (is (nil? (:px-baseline r-fwd)))
      (is (nil? (:px-baseline r-rev)))
      (is (= r-fwd r-rev))))

  (testing "wildcard (:text nil) placement matches cleanly and participates in ambiguity detection (R4)"
    (let [node {:id :t-wild :op/kind :text/paragraph
                :runs [{:text "Hi" :font :font/monospace :size 14}]
                :fill [1 1 1 1]}
          wild-e {:kind :draw/text :axis-aligned? true
                  :x 0.0 :y 0.0 :width 16.0 :height 16.0 :ascent 12.0
                  :px-bounds [0 0 32 32] :px-baseline 24 :baseline-y 12.0}
          conflict-e {:kind :draw/text :axis-aligned? true :text "Hi"
                      :x 0.0 :y 0.0 :width 16.0 :height 16.0 :ascent 6.0
                      :px-bounds [0 0 32 32] :px-baseline 12 :baseline-y 6.0}
          shaper {:t-wild (mock-shaped "Hi")}
          r-wild (draw2d/lower-ui-node node {:sink full-draw2d-sink :shaper shaper
                                             :physical-placements {:dpi-scale 2.0 :flow [wild-e] :overlay []}})
          r-ambig (draw2d/lower-ui-node node {:sink full-draw2d-sink :shaper shaper
                                              :physical-placements {:dpi-scale 2.0 :flow [wild-e conflict-e] :overlay []}})]
      (is (= :ok (:status r-wild) (:status r-ambig)))
      (is (true? (:snapped? r-wild)))
      (is (= 24 (:px-baseline r-wild)))
      (is (false? (:snapped? r-ambig)))
      (is (nil? (:px-baseline r-ambig)))))

  (testing "exact-text entry is claimed before wildcard when geometry agrees, keeping two-draw ambiguity order-independent (R5)"
    (let [w {:dao.postgraphics/world :root/wild-order :frame 0 :dao.postgraphics/profile :profile/gui
             :space {:id :space/gui :units :dp :origin :top-left :extent [40 40]}
             :roots [:root]
             :nodes {:root {:id :root :op/kind :ui/group
                            :children [[:root/wild-order :ta] [:root/wild-order :tb]]}
                     :ta {:id :ta :op/kind :text/paragraph
                          :runs [{:text "A" :font :font/monospace :size 14}] :fill [1 1 1 1]}
                     :tb {:id :tb :op/kind :text/paragraph
                          :runs [{:text "B" :font :font/monospace :size 14}] :fill [1 1 1 1]}}}
          wild-12 {:kind :draw/text :axis-aligned? true
                   :x 0.0 :y 0.0 :width 8.0 :height 16.0 :ascent 12.0
                   :px-bounds [0 0 8 16] :px-baseline 12 :baseline-y 12.0}
          exact-a-12 {:kind :draw/text :axis-aligned? true :text "A"
                      :x 0.0 :y 0.0 :width 8.0 :height 16.0 :ascent 12.0
                      :px-bounds [0 0 8 16] :px-baseline 12 :baseline-y 12.0}
          exact-b-14 {:kind :draw/text :axis-aligned? true :text "B"
                      :x 0.0 :y 0.0 :width 8.0 :height 16.0 :ascent 14.0
                      :px-bounds [0 0 8 16] :px-baseline 14 :baseline-y 14.0}
          shaper {:ta (mock-shaped "A") :tb (mock-shaped "B")}
          r-wild-first (draw2d/lower-ui-node w {:sink full-draw2d-sink :shaper shaper
                                                :physical-placements {:dpi-scale 1.0
                                                                      :flow [wild-12 exact-a-12 exact-b-14]
                                                                      :overlay []}})
          r-exact-first (draw2d/lower-ui-node w {:sink full-draw2d-sink :shaper shaper
                                                 :physical-placements {:dpi-scale 1.0
                                                                       :flow [exact-a-12 wild-12 exact-b-14]
                                                                       :overlay []}})
          [a1 b1] (collect-lowered-nodes r-wild-first)
          [a2 b2] (collect-lowered-nodes r-exact-first)]
      (is (= :ok (:status r-wild-first) (:status r-exact-first)))
      ;; Both orders claim exact-a-12 for A (snapped to 12) and leave wild-12 + exact-b-14 conflicting for B (unsnapped)
      (is (true? (:snapped? a1)))
      (is (true? (:snapped? a2)))
      (is (= 12 (:px-baseline a1) (:px-baseline a2)))
      (is (false? (:snapped? b1)))
      (is (false? (:snapped? b2)))
      (is (nil? (:px-baseline b1)))
      (is (nil? (:px-baseline b2)))
      (is (= r-wild-first r-exact-first)))))


#?(:cljd nil
   :jolt nil
   :cljs nil
   :clj
   (deftest text-placement-matching-is-linear-not-quadratic
     (testing "pre-indexed text placement lookup performs O(1) amortized checks per draw (R4)"
       (let [orig-match @#'draw2d/text-entry-matches?
             measure-checks
             (fn [n]
               (let [tree (into [:gui/column {}]
                                (map (fn [i]
                                       [:text {:value (str "Line-" i)
                                               :font-family "monospace"
                                               :font-size 14
                                               :color [1 1 1 1]}])
                                     (range n)))
                     caps {:viewport-size [200 (* 20 n)] :measure-text text/measure-text}
                     compiled (gui/compile tree nil {} caps nil {:dpi-scale 1.5})
                     w (:world compiled)
                     phys (:physical-placements compiled)
                     shaper (shaper-for-world w)
                     out (java.io.StringWriter.)
                     res (binding [*out* out]
                           (with-redefs-fn {#'draw2d/text-entry-matches?
                                            (fn [e node model-m s]
                                              (print "c")
                                              (orig-match e node model-m s))}
                             #(draw2d/lower-ui-node w {:sink full-draw2d-sink
                                                       :shaper shaper
                                                       :physical-placements phys})))]
                 (is (= :ok (:status res)))
                 (let [leaves (collect-lowered-nodes res)]
                   (is (= n (count leaves)))
                   (is (every? #(true? (:snapped? %)) leaves)))
                 (count (str out))))
             checks-100 (measure-checks 100)
             checks-200 (measure-checks 200)]
         (is (<= checks-100 200) (str "expected O(N) <= 200 checks for 100 draws, got " checks-100))
         (is (<= checks-200 400) (str "expected O(N) <= 400 checks for 200 draws, got " checks-200))
         (is (<= (/ (double checks-200) (double (max 1 checks-100))) 2.1)
             (str "expected linear scaling, got " checks-100 " -> " checks-200))))))


(deftest lower-ui-node-physical-clip-bounds-and-nested-clip
  (testing "direct lower-ui-node converts caller-supplied logical :clip-bounds and :clip to physical once at 2x (R3 Item 3)"
    (let [rect-node {:id :box :op/kind :vector/shape
                     :transform [:translate 3 3]
                     :shape [:rect [0 0 2 2]]
                     :fill [1 0 0 1]}
          pp {:dpi-scale 2.0
              :flow [{:kind :draw/fill-rect :axis-aligned? true
                      :x 3.0 :y 3.0 :width 2.0 :height 2.0
                      :px-bounds [6 6 10 10]}]
              :overlay []}
          parent-clip {:kind :rect
                       :bounds [0.0 0.0 5.0 5.0]
                       :scissor-bounds [0.0 0.0 5.0 5.0]
                       :local-rect [0.0 0.0 5.0 5.0]
                       :inv-transform (scene/identity-mat4)}
          direct (draw2d/lower-ui-node rect-node {:sink full-draw2d-sink
                                                  :clip-bounds [0 0 5 5]
                                                  :clip parent-clip
                                                  :physical-placements pp})
          group-node {:id :g :op/kind :ui/group
                      :clip [:rect [1 1 4 4]]
                      :children [rect-node]}
          grouped (draw2d/lower-ui-node group-node {:sink full-draw2d-sink
                                                    :clip-bounds [0 0 5 5]
                                                    :clip parent-clip
                                                    :physical-placements pp})]
      (is (= :ok (:status direct) (:status grouped)))
      (is (true? (:snapped? direct)))
      (is (= [6 6 10 10] (:px-bounds direct)))
      ;; Caller-supplied logical [0 0 5 5] converted once to physical [0.0 0.0 10.0 10.0]
      (is (= [0.0 0.0 10.0 10.0] (mapv double (:clip-bounds direct))))
      (is (= [0.0 0.0 10.0 10.0] (mapv double (get-in direct [:clip :bounds]))))
      (is (= [0.0 0.0 10.0 10.0] (mapv double (get-in direct [:clip :scissor-bounds]))))
      (let [inv-pt (scene/transform-point
                     (scene/matrix4->affine (get-in direct [:clip :inv-transform]))
                     [6.0 6.0])]
        (is (approx= 3.0 (first inv-pt) 1.0e-6))
        (is (approx= 3.0 (second inv-pt) 1.0e-6)))
      ;; Inherited physical clip intersects group's own physical [2 2 8 8] without double scaling
      (is (= [2.0 2.0 8.0 8.0] (mapv double (:clip-bounds grouped))))
      (is (= [2.0 2.0 8.0 8.0] (mapv double (:clip-bounds (first (:children grouped))))))))

  (testing "single and nested clips realize in the same physical coordinate system as vertices at 2x (Finding #3)"
    (let [w {:dao.postgraphics/world :root/clip :frame 0 :dao.postgraphics/profile :profile/gui
             :space {:id :space/gui :units :dp :origin :top-left :extent [20 20]}
             :roots [:outer]
             :nodes {:outer {:id :outer :op/kind :ui/group
                             :clip [:rect [0 0 10 10]]
                             :children [[:root/clip :inner]]}
                     :inner {:id :inner :op/kind :ui/group
                             :transform [:translate 2 2]
                             :clip [:rect [0 0 5 5]]
                             :children [[:root/clip :box]]}
                     :box {:id :box :op/kind :vector/shape
                           :transform [:translate 1 1]
                           :shape [:rect [0 0 2 2]]
                           :fill [1 0 0 1]}}}
          ;; Logical composed box is [3 3 2 2] -> at 2x physical [6 6 10 10]
          pp {:dpi-scale 2.0
              :flow [{:kind :draw/fill-rect :axis-aligned? true
                      :x 3.0 :y 3.0 :width 2.0 :height 2.0
                      :px-bounds [6 6 10 10]}]
              :overlay []}
          lowered (draw2d/lower-ui-node w {:sink full-draw2d-sink
                                           :surface-extent [12 12]
                                           :physical-placements pp})
          outer-res (first (:children lowered))
          inner-res (first (:children outer-res))
          box-res (first (:children inner-res))]
      (is (= :ok (:status lowered)))
      ;; Outer clip [0 0 10 10] at 2x -> [0 0 20 20] physical (clamped by surface [24 24])
      (is (= [0.0 0.0 20.0 20.0] (mapv double (:clip-bounds outer-res))))
      ;; Inner clip translated by [2 2] with [0 0 5 5] at 2x -> [4 4 10 10] physical (covering x in [4..14], y in [4..14])
      (is (= [4.0 4.0 10.0 10.0] (mapv double (:clip-bounds inner-res))))
      (is (= [4.0 4.0 10.0 10.0] (mapv double (:clip-bounds box-res))))
      (is (true? (:snapped? box-res)))
      (is (= [6 6 10 10] (:px-bounds box-res)))
      ;; Inverse transform maps physical point [6.0 6.0] back into inner local-rect [0 0 5 5] at [1.0 1.0]
      (let [inv-m (get-in box-res [:clip :inv-transform])
            local-pt (scene/transform-point (scene/matrix4->affine inv-m) [6.0 6.0])]
        (is (approx= 1.0 (first local-pt) 1.0e-6))
        (is (approx= 1.0 (second local-pt) 1.0e-6))))))


(deftest path-glyphs-uniform-dpi-scaling
  (testing "path glyphs place in logical coordinates then scale uniformly at 2x (Finding #4)"
    (let [node {:id :path-txt :op/kind :text/paragraph
                :runs [{:text "ABCD" :font :font/monospace :size 14}]
                :path {:points [[0 0] [40 0]] :offset 0.0}
                :fill [1 1 1 1]}
          shaper {:path-txt (mock-shaped "ABCD")}
          r1 (draw2d/lower-ui-node node {:sink full-draw2d-sink :shaper shaper})
          r2 (draw2d/lower-ui-node node {:sink full-draw2d-sink :shaper shaper
                                         :physical-placements {:dpi-scale 2.0 :flow [] :overlay []}})
          p1 (get-in r1 [:path-placement :placements])
          p2 (get-in r2 [:path-placement :placements])]
      (is (= :ok (:status r1) (:status r2)))
      (is (false? (:snapped? r2)))
      (is (= 4 (count p1) (count p2)))
      (is (approx= 40.0 (get-in r1 [:path-placement :total-length]) 1.0e-6))
      (is (approx= 80.0 (get-in r2 [:path-placement :total-length]) 1.0e-6))
      ;; Logical anchors [4, 12, 20, 28] scale uniformly to [8, 24, 40, 56]
      (is (= [4.0 12.0 20.0 28.0] (mapv :x p1)))
      (is (= [8.0 24.0 40.0 56.0] (mapv :x p2)))
      ;; Advances scale uniformly 8.0 -> 16.0 alongside glyph height 14.0 -> 28.0
      (is (= [8.0 8.0 8.0 8.0] (mapv :advance p1)))
      (is (= [16.0 16.0 16.0 16.0] (mapv :advance p2)))
      (let [h1 (- (apply max (vertex-ys (:vertices r1))) (apply min (vertex-ys (:vertices r1))))
            h2 (- (apply max (vertex-ys (:vertices r2))) (apply min (vertex-ys (:vertices r2))))]
        (is (approx= 14.0 h1 1.0e-5))
        (is (approx= 28.0 h2 1.0e-5))
        (is (approx= (/ (:advance (first p1)) h1) (/ (:advance (first p2)) h2) 1.0e-6))))))


;; =============================================================================
;; 4. Pinned Golden Replay & Gate G7 Dual-Peer Visual/HTML Parity (Finding #8)
;; =============================================================================


;; Golden digests re-pinned after the wgsl-5 draw2d shader emission migration.
(def ^:private pinned-golden-replay
  {:scroll 15287.75
   :first 497
   :last 515
   :total-extent 30504.75
   :row-count 19
   :by-scale
   {1.0  {:digest :segment/blake3-964c5dc33614e3358f6dbceb47b4b92c093fa74d5a13037ae210152fb76d9ccd
          :placements [[[0 0 4 16] nil] [[4 0 6 16] nil] [[6 5 57 22] 16]]}
    1.25 {:digest :segment/blake3-bd43e270f71aef08e69a6ef795ad67de142bc6b3a612501598bdb97e3c2baaa8
          :placements [[[0 0 6 20] nil] [[6 0 8 20] nil] [[8 6 71 27] 20]]}
    1.5  {:digest :segment/blake3-bce3b76c77dc78551533001c2c5ef4e9c2bd5838c322a6365e217b3b368016ed
          :placements [[[0 0 7 24] nil] [[7 0 10 24] nil] [[10 8 85 33] 24]]}
    1.75 {:digest :segment/blake3-c1fcff02ff03fcc0048c364e9425be7ad1e8610f81aa656b4ed9322944d0c0a6
          :placements [[[0 0 8 28] nil] [[8 0 11 28] nil] [[11 9 99 38] 28]]}
    2.0  {:digest :segment/blake3-bbc25e43e0367b8bdfc90296ab12bc4593209a7c9971d2c3b719a2e7f75001a8
          :placements [[[0 0 9 32] nil] [[9 0 13 32] nil] [[13 10 114 44] 32]]}
    2.25 {:digest :segment/blake3-94b2769c2b352a6c169cdeb5dd29ef05f3b382a8ca444b61a6df1915b40d53bf
          :placements [[[0 0 10 36] nil] [[10 0 14 36] nil] [[14 11 128 49] 36]]}
    2.5  {:digest :segment/blake3-d86c5272da4a1ab39fb1837ae14042db8d30e636b0406a02b235d03ebe65b7d4
          :placements [[[0 0 11 40] nil] [[11 0 16 40] nil] [[16 12 142 54] 40]]}}})


(deftest deterministic-replay-and-golden-hash-parity
  (let [caps {:viewport-size [96 48] :measure-text text/measure-text}
        tree [:gui/column {}
              [:transform {:translate [0.1 0.2]}
               [:gui/row {:cross-align :baseline}
                [:rect {:width 4.3 :height 16.0 :color [0.2 0.4 0.8 1.0]}]
                [:rect {:width 2.0 :height 16.0 :color [0.8 0.4 0.2 1.0]}]
                [:text {:value "Replay" :font-family "monospace" :font-size 14 :color [1.0 1.0 1.0 1.0]}]]]]
        programs (draw2d/slice-programs)
        frag-opts {:segment :display :attempt-id [7 0] :format :rgba8unorm-srgb :programs programs}
        run-once
        (fn [s]
          (let [extents (mapv row-extent (range 1000))
                idx0 (layout/build-index extents {:row-spacing 1.5})
                idx1 (layout/update-extent idx0 42 55.25)
                scroll (viewport/preserve-anchor idx0 idx1 12000.0 :row-500 {:row-500 500})
                win (layout/window idx1 scroll 360.0 3)
                compiled (gui/compile tree nil {} caps nil {:dpi-scale s})
                frag (wgpu/lower-ui-fragment compiled frag-opts)]
            {:window win
             :scroll scroll
             :world (:world compiled)
             :physical-placements (:physical-placements compiled)
             :fragment frag
             :digest (wgpu/address {:window win :scroll scroll :fragment frag})}))]
    (doseq [s dpi-scales]
      (let [r1 (run-once s)
            r2 (run-once s)
            golden (get-in pinned-golden-replay [:by-scale s])]
        ;; Must succeed, never match on a consistent refusal!
        (is (= :ok (get-in r1 [:fragment :status])) (str "fragment :ok at scale " s))
        (is (= 3 (count (get-in r1 [:fragment :fragment :steps 0 :ops]))))
        (is (= r1 r2) (str "exact EDN equality across repeated runs at scale " s))
        ;; Compare against pinned cross-runtime golden expectations
        (is (= (:scroll pinned-golden-replay) (:scroll r1)))
        (is (= (:first pinned-golden-replay) (get-in r1 [:window :first])))
        (is (= (:last pinned-golden-replay) (get-in r1 [:window :last])))
        (is (= (:total-extent pinned-golden-replay) (get-in r1 [:window :total-extent])))
        (is (= (:row-count pinned-golden-replay) (count (get-in r1 [:window :rows]))))
        (is (= (:placements golden)
               (mapv (juxt :px-bounds :px-baseline)
                     (get-in r1 [:physical-placements :flow]))))
        (is (= (:digest golden) (:digest r1))
            (str "pinned golden BLAKE3 digest mismatch at scale " s))))))


(deftest stage2-dual-peer-visual-and-html-parity
  (testing "same Stage 2 semantic input lowers independently to WGPU and HTML peers (Gate G7)"
    (let [stage2-tree [:gui/column {:gap 8}
                       [:text {:value "Status Ready" :font-family "monospace" :font-size 14 :color [1 1 1 1]}]
                       [:gui/row {:gap 4}
                        [:gui/button {:gui/id :btn/save-state :node-id :btn/save
                                      :on-tap true :gui/focusable true
                                      :a11y/role :button :a11y/label "Save changes"
                                      :width 100 :height 32
                                      :gui/style {:fill [0.1 0.3 0.7 1.0] :radii 4}}
                         [:text {:value "Save" :font-family "monospace" :font-size 14 :color [1 1 1 1]}]]]]
          ;; Stage 2 input carries zero TeX or physical-placement keys
          _ (is (empty? (filter forbidden-layer1-keys (collect-map-keys stage2-tree))))
          ;; Peer View A: yang.gui -> Layer 1 World -> yang.postgraphics.wgpu
          caps {:viewport-size [240 120] :measure-text text/measure-text}
          visual (gui/compile stage2-tree nil {} caps nil {:dpi-scale 1.5})
          frag (wgpu/lower-ui-fragment visual
                                       {:segment :display :attempt-id [9 0]
                                        :format :rgba8unorm-srgb
                                        :programs (draw2d/slice-programs)})
          regions (filter #(= :meta/region (:op/kind %)) (vals (get-in visual [:world :nodes])))
          save-region (first (filter #(= :btn/save (get-in % [:op/meta :node-id])) regions))
          ;; Peer View B: yang.html/render directly from the identical Stage 2 form
          web (html/render stage2-tree {:occurrence "occ-g7"})]
      ;; Visual peer succeeded with pure logical World
      (is (empty? (filter #(= :error (:severity %)) (:diagnostics visual))))
      (is (= :ok (:status frag)))
      (is (empty? (filter forbidden-layer1-keys (collect-map-keys (:world visual)))))
      (is (some? save-region))
      (is (= :button (get-in save-region [:op/meta :a11y/role])))
      (is (= "Save changes" (get-in save-region [:op/meta :a11y/label])))
      ;; HTML peer succeeded independently with matching semantics and focus order
      (is (empty? (filter #(= :error (:severity %)) (:diagnostics web))))
      (is (string? (:html web)))
      (is (str/includes? (:html web) "Status Ready"))
      (is (str/includes? (:html web) "Save"))
      (is (str/includes? (:html web) "Save changes"))
      (is (some #(= :btn/save (:node-id %)) (:focus-order web))))))


;; =============================================================================
;; 5. Negative Contracts: Malformed Indexes, Extreme/Bad Sidecars, Legacy Pre-Cull
;; =============================================================================


(deftest wgpu-project-forwards-valid-physical-placements-and-rejects-malformed
  (let [caps {:viewport-size [80 40] :measure-text text/measure-text}
        compiled (gui/compile [:rect {:width 4.3 :height 16.0 :color [1 0 0 1]}]
                              nil {} caps nil {:dpi-scale 1.5})
        w (:world compiled)
        phys (:physical-placements compiled)
        selection {:world-addr (:dao.postgraphics/world w)
                   :profile (:dao.postgraphics/profile w)
                   :effective-view {:pose :default}
                   :artifacts {}}
        shape-node (first (filter #(= :vector/shape (:op/kind %)) (vals (:nodes w))))
        occurrences [{:node shape-node :occurrence [(:dao.postgraphics/world w) [] (:id shape-node)]}]
        lowerers {:vector/shape (fn [_ _ view]
                                  {:segments [:display]
                                   :dependencies []
                                   :fragments [{:seen-pp (:physical-placements view)}]})}
        ok-res (wgpu/project w {:selection selection :occurrences occurrences
                                :lowerers lowerers :physical-placements phys})]
    (is (= :ok (:status ok-res)))
    (is (= phys (get-in ok-res [:contributions 0 :fragments 0 :seen-pp])))
    (doseq [bad [{:dpi-scale -1}
                 {:dpi-scale 1.0e300 :flow [] :overlay []}
                 {:dpi-scale 1.0e-300 :flow [] :overlay []}
                 {:dpi-scale 1.5 :flow [{:kind :draw/fill-rect :axis-aligned? true :px-bounds [10 0 5 10]}]}
                 {:dpi-scale 1.5 :flow [{:kind :draw/fill-rect :axis-aligned? true :px-bounds [:bad 0 7 24]}]}]]
      (let [res (wgpu/project w {:selection selection :occurrences occurrences
                                 :lowerers lowerers :physical-placements bad})]
        (is (= :ok (:status res)))
        (is (nil? (get-in res [:contributions 0 :fragments 0 :seen-pp])))))))


(deftest negative-contract-invalid-index-inputs-degrade-safely
  (testing "build-index degrades safely on invalid inputs without throwing"
    (doseq [[extents opts] [[nil {}]
                            [:not-a-seq {}]
                            [[10 -5] {}]
                            [[0] {}]
                            [[##NaN] {}]
                            [[10 20] :not-a-map]
                            [[10 20] {:row-spacing -1}]]]
      (let [res (layout/build-index extents opts)]
        (is (viewport/extent-index? res))
        (is (= 0.0 (viewport/total-extent res)))
        (is (seq (:diagnostics res))))))

  (testing "malformed uniform :capacity 0, non-integer :rows, negative totals, and corrupt deep nodes never OOM/loop/throw (Finding #1 / R3 Item 1)"
    (let [cap-zero {:root {:rows 2 :ticks 20000000 :stride 10000000}
                    :capacity 0 :spacing 0 :estimated? false}
          bad-rows {:root {:rows :bad :ticks 1 :stride 1}
                    :capacity 32 :spacing 0 :estimated? false}
          neg-total {:root {:rows 2 :ticks 5 :stride 2}
                     :capacity nil :spacing 10 :estimated? false}
          bad-branch {:root {:rows 33 :ticks 33000000
                             :children [{:rows 32 :ticks 32000000 :stride 0}
                                        {:rows 1 :ticks 1000000 :strides [1000000]}]}
                      :capacity 512 :spacing 0 :estimated? false}
          bad-map {:root :corrupt}]
      ;; Header-invalid indexes rejected immediately by extent-index? without ClassCastException
      (is (not (viewport/extent-index? cap-zero)))
      (is (not (viewport/extent-index? bad-rows)))
      (is (not (viewport/extent-index? neg-total)))
      (is (not (viewport/extent-index? bad-map)))
      ;; Never enters infinite loop in uniform-children on :capacity 0 or throws on :rows :bad
      (is (seq (:diagnostics (layout/update-extent cap-zero 0 25.0))))
      (is (seq (:diagnostics (layout/update-extent bad-rows 0 25.0))))
      ;; Never reports negative total
      (is (= 0.0 (viewport/total-extent neg-total)))
      (is (= 0.0 (viewport/total-extent bad-rows)))
      (is (nil? (viewport/offset-of bad-rows 0)))
      (is (nil? (viewport/index-at-offset bad-rows 0.0)))
      ;; Both 4-arity and 5-arity window route malformed maps to documented fallback without throwing
      (doseq [malformed [cap-zero bad-rows neg-total bad-map]]
        (let [w4 (layout/window malformed 0 100 2)
              w5 (layout/window 2 malformed 0 100 2)]
          (is (empty? (:rows w4)))
          (is (seq (:diagnostics w4)))
          (is (empty? (:rows w5)))
          (is (empty? (:indices w5)))
          (is (seq (:diagnostics w5)))))
      ;; Corrupt deep branch child caught by path validation before index delegation
      (is (= bad-branch (layout/update-extent bad-branch 0 25.0)))
      (is (nil? (viewport/offset-of bad-branch 0)))
      (is (nil? (viewport/index-at-offset bad-branch 1.0)))
      (let [w-deep (layout/window bad-branch 0 10 1)]
        (is (empty? (:rows w-deep)))
        (is (seq (:diagnostics w-deep))))))

  (testing "query and update functions degrade safely on invalid args"
    (let [valid (layout/build-index [10 20 30])
          bad-idx {:root :corrupt}]
      (is (= 0.0 (viewport/total-extent nil)))
      (is (= 0.0 (viewport/total-extent bad-idx)))
      (is (nil? (viewport/offset-of nil 0)))
      (is (nil? (viewport/offset-of valid -1)))
      (is (nil? (viewport/offset-of valid 99)))
      (is (nil? (viewport/index-at-offset nil 5)))
      (is (nil? (viewport/index-at-offset valid ##NaN)))
      (is (= valid (layout/update-extent valid -1 15)))
      (is (= valid (layout/update-extent valid 99 15)))
      (is (= valid (layout/update-extent valid 0 -5)))
      (is (= valid (layout/update-extent valid 0 ##NaN)))
      (is (= 0.0 (viewport/preserve-anchor bad-idx valid 10 :a {:a 0})))
      (is (= 0.0 (viewport/preserve-anchor valid valid ##NaN :a {:a 0})))
      (let [w-bad-overscan (layout/window valid 0 100 -1)
            w-bad-offset (layout/window valid ##NaN 100 2)]
        (is (empty? (:rows w-bad-overscan)))
        (is (seq (:diagnostics w-bad-overscan)))
        (is (empty? (:rows w-bad-offset)))
        (is (seq (:diagnostics w-bad-offset)))))))


(deftest negative-contract-malformed-or-mismatched-physical-placements-degrade-safely
  (let [caps {:viewport-size [80 40] :measure-text text/measure-text}
        tree [:transform {:translate [0.1 0.2]}
              [:gui/row {}
               [:rect {:width 4.3 :height 16.0 :color [1 0 0 1]}]
               [:text {:value "Ok" :font-family "monospace" :font-size 14 :color [1 1 1 1]}]]]
        compiled (gui/compile tree nil {} caps nil {})
        w (:world compiled)
        programs (draw2d/slice-programs)
        base-opts {:segment :display :attempt-id [2 0] :format :rgba8unorm-srgb :programs programs}
        baseline-frag (draw2d/lower-ui-fragment w base-opts)
        shaper-map (shaper-for-world w)
        baseline-node (draw2d/lower-ui-node w {:sink full-draw2d-sink :shaper shaper-map})]
    (testing "malformed, extreme-DPI, and bad-entry :physical-placements degrade cleanly to logical baseline (Finding #6)"
      (doseq [bad [:not-a-map
                   {}
                   {:dpi-scale 0}
                   {:dpi-scale -1.5}
                   {:dpi-scale ##NaN}
                   {:dpi-scale ##Inf}
                   {:dpi-scale 1.0e300 :flow [] :overlay []}
                   {:dpi-scale 1.0e-300 :flow [] :overlay []}
                   {:dpi-scale 1.5 :flow :not-a-seq}
                   {:dpi-scale 1.5 :flow [:not-a-map]}
                   {:dpi-scale 1.5 :overlay "bad"}
                   {:dpi-scale 1.5
                    :flow [{:kind :draw/fill-rect :axis-aligned? true :px-bounds [:bad 0 7 24]}
                           {:kind :draw/text :axis-aligned? true :text "Ok" :px-bounds [1 2] :px-baseline :nan}]}]]
        (let [frag (draw2d/lower-ui-fragment w (assoc base-opts :physical-placements bad))
              node (draw2d/lower-ui-node w {:sink full-draw2d-sink :shaper shaper-map :physical-placements bad})]
          (is (= :ok (:status frag)) (str "fragment ok for bad pp " (pr-str bad)))
          (is (= baseline-frag frag) (str "fragment degrades to baseline for " (pr-str bad)))
          (is (= :ok (:status node)) (str "node ok for bad pp " (pr-str bad)))
          (is (= baseline-node node) (str "node degrades to baseline for " (pr-str bad))))))

    (testing "mismatched :physical-placements from an unrelated tree never snap unrelated geometry"
      (let [other-compiled (gui/compile [:transform {:translate [50.0 20.0]}
                                         [:gui/row {}
                                          [:rect {:width 12.0 :height 12.0 :color [0 0 1 1]}]
                                          [:text {:value "Other" :font-family "monospace" :font-size 14}]]]
                                        nil {} caps nil {:dpi-scale 1.5})
            mismatched-pp (:physical-placements other-compiled)
            frag (draw2d/lower-ui-fragment w (assoc base-opts :physical-placements mismatched-pp))
            node (draw2d/lower-ui-node w {:sink full-draw2d-sink :shaper shaper-map :physical-placements mismatched-pp})
            leaves (collect-lowered-nodes node)]
        (is (= :ok (:status frag)))
        (is (= :ok (:status node)))
        (is (every? #(false? (:snapped? %)) leaves))
        (is (every? #(nil? (:px-bounds %)) leaves))))))


(deftest legacy-fragment-validates-fully-clipped-invalid-rect
  (testing "fully clipped invalid-dimension rectangle still refuses on legacy fragment path (Finding #6)"
    (let [w {:dao.postgraphics/world :root/bad-clipped :frame 0 :dao.postgraphics/profile :profile/gui
             :space {:id :space/gui :units :dp :origin :top-left :extent [20 20]}
             :roots [:root]
             :nodes {:root {:id :root :op/kind :ui/group
                            :clip [:rect [0 0 5 5]]
                            :children [[:root/bad-clipped :offscreen]]}
                     :offscreen {:id :offscreen :op/kind :ui/group
                                 :clip [:rect [10 10 5 5]]
                                 :children [[:root/bad-clipped :bad-rect]]}
                     :bad-rect {:id :bad-rect :op/kind :vector/shape
                                :shape [:rect [0 0 -4 10]]
                                :fill [1 0 0 1]}}}
          res (draw2d/lower-ui-fragment w {:segment :display :attempt-id [3 0]
                                           :format :rgba8unorm-srgb
                                           :programs (draw2d/slice-programs)})]
      (is (= :refused (:status res)))
      (is (= :unsupported-shape (:reason res))))))
