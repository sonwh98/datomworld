(ns yang.postgraphics.wgpu.shaders.depth
  "WebGPU camera depth convention for mesh and post-processing.")


(defn convention
  [mode]
  (case mode
    :standard {:clear 1.0 :compare :less}
    :reverse {:clear 0.0 :compare :greater}
    (throw (ex-info "Unknown depth convention" {:mode mode}))))


(defn perspective
  "Column-major right-handed finite perspective matrix. sx/sy are the
   focal scales. Standard matches math/build-camera. Reverse computes
   the small z coefficient directly, avoiding cancellation at large far/near.
   Both modes use the homogeneous 0 <= z <= w clip volume."
  [sx sy near far mode]
  (when-not (< 0 near far ##Inf)
    (throw (ex-info "Expected finite 0 < near < far" {:near near :far far})))
  (let [span (- (double far) near)
        [a b] (case mode
                :standard [(- (/ far span)) (- (* near (/ far span)))]
                :reverse [(/ near span) (* near (/ far span))]
                (throw (ex-info "Unknown depth convention" {:mode mode})))]
    [sx 0 0 0
     0 sy 0 0
     0 0 a -1
     0 0 b 0]))
