(ns dao.gui.layout.pixel-grid
  "Fractional DPI ties-to-even physical pixel-grid snapping (device
   coordinates). Only the canonical composition entry points are public;
   single-coordinate and span snapping remain internal helpers that
   snap-device-geometry executes on every axis-aligned entry."
  (:require [dao.gui.layout.units :as units]))


(defn- valid-dpi-scale?
  [dpi-scale]
  (and (units/finite-number? dpi-scale) (pos? (double dpi-scale))))


(defn- exact-micro-ticks
  "Return integer micro-unit ticks when x is an exact 1e-6 canonical layout
  coordinate (within 1e-6 micro-unit tolerance), or nil for arbitrary fractions."
  [x]
  (when (units/finite-number? x)
    (let [v (double x)
          abs-v (if (neg? v) (- v) v)]
      (when (<= abs-v units/max-layout-units)
        (let [scaled (* v units/micro-scale)
              ticks (units/round-even scaled)
              diff (- scaled (double ticks))]
          (when (<= (if (neg? diff) (- diff) diff) 1e-6)
            ticks))))))


(defn add-coord
  "Add two logical coordinates without IEEE-754 decimal drift when both are
  canonical 1e-6 layout units (e.g. 0.1 + 4.3 -> exact 4.4)."
  [a b]
  (let [ta (exact-micro-ticks a)
        tb (exact-micro-ticks b)]
    (if (and (some? ta) (some? tb))
      (let [sum (+ ta tb)
            abs-sum (if (neg? sum) (- sum) sum)]
        (if (<= abs-sum units/max-micro-units)
          (units/layout-units sum)
          (+ (double a) (double b))))
      (+ (double a) (double b)))))


(defn- canonical-coord
  [x]
  (if-let [t (exact-micro-ticks x)]
    (units/layout-units t)
    (let [v (double x)]
      (if (zero? v) 0.0 v))))


(defn- snap-pixels
  "Round a device-space coordinate to an exact physical pixel integer using
  canonical ties-to-even rounding: round-to-even(coord * dpi-scale)."
  [coord dpi-scale]
  (when-not (and (units/finite-number? coord) (valid-dpi-scale? dpi-scale))
    (throw (ex-info "Invalid coordinate or dpi-scale for pixel snapping"
                    {:coord coord :dpi-scale dpi-scale})))
  (units/round-even (* (canonical-coord coord) (double dpi-scale))))


(defn- snap-coord
  "Snap a composed canonical device-space coordinate to the physical pixel
  grid: boundary pixel / dpi-scale (0.0 for pixel 0). boundary-px is the
  one-snap-per-distinct-boundary table snap-device-geometry builds; it must
  cover coord."
  [coord dpi-scale boundary-px]
  (let [px (get boundary-px coord)]
    (if (zero? px) 0.0 (/ (double px) (double dpi-scale)))))


(defn- snap-edge-span
  "Snap a 1D device-space interval [start, start + extent] by composing the
  canonical shared end boundary first and reading both boundaries from the
  boundary-px table (which must cover them) with ties-to-even so adjacent
  elements share exact physical edges. Both logical offsets map through
  snap-coord."
  [start extent dpi-scale boundary-px]
  (let [s (double dpi-scale)
        c0 (canonical-coord start)
        c1 (add-coord c0 extent)
        p0 (get boundary-px c0)
        p1 (get boundary-px c1)
        start' (snap-coord c0 s boundary-px)
        end' (snap-coord c1 s boundary-px)
        span-px (- p1 p0)
        extent' (if (zero? span-px) 0.0 (/ (double span-px) s))]
    {:offset start' :extent extent' :end end' :px-start p0 :px-end p1}))


(defn- snap-rect
  "Snap an axis-aligned device-space rect [x y w h] to the physical pixel grid
  using canonical shared-edge ties-to-even snapping. Adjacent rects sharing an
  edge x1 = x0 + w0 receive identical snapped boundaries with zero seam.
  Returns [x y width height px-x0 px-y0 px-x1 px-y1] in device units and
  physical pixels; boundary-px (which must cover the composed boundaries) is
  consulted through snap-edge-span."
  [[x y w h] dpi-scale boundary-px]
  (let [hx (snap-edge-span x w dpi-scale boundary-px)
        vy (snap-edge-span y h dpi-scale boundary-px)]
    [(:offset hx) (:offset vy) (:extent hx) (:extent vy)
     (:px-start hx) (:px-start vy) (:px-end hx) (:px-end vy)]))


(defn snap-device-geometry
  "Final physical-placement snapping derivation over composed device-space
  entries {:x :y :width :height ...}. Skips entries marked :axis-aligned? false.
  Composes canonical shared edges first and snaps each distinct boundary exactly
  once into a boundary table that snap-coord, snap-edge-span, and snap-rect
  consult, so adjacent elements share exact physical pixel boundaries without
  mutating logical measurements."
  [entries dpi-scale]
  (when-not (valid-dpi-scale? dpi-scale)
    (throw (ex-info "Invalid dpi-scale for pixel snapping" {:dpi-scale dpi-scale})))
  (let [s (double dpi-scale)
        ;; Compose canonical coordinates for every axis-aligned entry first.
        composed (mapv (fn [entry]
                         (if (false? (:axis-aligned? entry))
                           {:entry entry :aligned? false}
                           (let [x0 (canonical-coord (or (:x entry) 0.0))
                                 y0 (canonical-coord (or (:y entry) 0.0))
                                 x1 (add-coord x0 (or (:width entry) 0.0))
                                 y1 (add-coord y0 (or (:height entry) 0.0))
                                 base-offset (or (:ascent entry) (:baseline entry))
                                 by (when (number? base-offset)
                                      (add-coord y0 base-offset))]
                             {:entry entry :aligned? true
                              :x0 x0 :y0 y0 :x1 x1 :y1 y1 :by by})))
                       entries)
        ;; Snap each unique canonical boundary coordinate exactly once.
        boundary-px
        (reduce (fn [tbl {:keys [aligned? x0 y0 x1 y1 by]}]
                  (if-not aligned?
                    tbl
                    (let [put (fn [m c]
                                (if (or (nil? c) (contains? m c))
                                  m
                                  (assoc m c (snap-pixels c s))))]
                      (-> tbl (put x0) (put y0) (put x1) (put y1) (put by)))))
                {} composed)]
    (mapv (fn [{:keys [entry aligned? x0 y0 by]}]
            (if-not aligned?
              entry
              (let [[x y width height px0 py0 px1 py1]
                    (snap-rect [x0 y0 (or (:width entry) 0.0) (or (:height entry) 0.0)]
                               s boundary-px)
                    base-px (when (some? by) (get boundary-px by))]
                (cond-> (assoc entry
                               :x x
                               :y y
                               :width width
                               :height height
                               :px-bounds [px0 py0 px1 py1])
                  (some? base-px)
                  (assoc :baseline-y (snap-coord by s boundary-px)
                         :px-baseline base-px)))))
          composed)))
